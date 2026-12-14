#include "NeteaseProvider.hpp"

#include "CryptoBridge.hpp"
#include "HttpClient.hpp"

#include <android/log.h>
#include <nlohmann/json.hpp>

#include <algorithm>
#include <cctype>
#include <cstdio>
#include <random>
#include <string>

namespace musicmod {
namespace {

constexpr const char *kTag = "MusicMod.Netease";

// web 端固定的四个公开常量。改任何一个都会让服务端拒绝。
constexpr const char *kNonce = "0CoJUm6Qyw8W8jud";
constexpr const char *kIv = "0102030405060708";
constexpr const char *kPubKey = "010001";
constexpr const char *kModulus =
    "e0b509f6259df8642dbc35662901477df22677ec152b5ff68ace615bb7b72515"
    "2b3ab17a876aea8a5aa76d2e417629ec4ee341f56135fccf695280104e0312ec"
    "bda92557c93870114af6c9d05c4f7f0c3685b7a46bee255932575cce10b424d8"
    "13cfe4875d3e82047b97ddef52741d546b8e289dc6935b3ece0462db0a22b8e7";

constexpr const char *kApiBase = "https://music.163.com/weapi";

// 同 KugouWebProvider：value() 类型不符会抛异常，这里改为先判类型。
static std::string jstr(const nlohmann::json &j, const char *key) {
  if (j.is_object() && j.contains(key) && j[key].is_string()) {
    return j[key].get<std::string>();
  }
  return {};
}

static long long jint(const nlohmann::json &j, const char *key, long long dflt) {
  if (j.is_object() && j.contains(key) && j[key].is_number_integer()) {
    return j[key].get<long long>();
  }
  return dflt;
}
constexpr const char *kWebBase = "https://music.163.com";

// 拼好的 cookie 里同名项只保留最后一个，顺序按首次出现。
static std::string dedupCookie(const std::string &raw) {
  std::vector<std::string> parts;
  std::string cur;
  for (char c : raw) {
    if (c == ';') {
      if (!cur.empty()) {
        parts.push_back(cur);
      }
      cur.clear();
    } else {
      cur.push_back(c);
    }
  }
  if (!cur.empty()) {
    parts.push_back(cur);
  }
  std::vector<std::pair<std::string, std::string>> items;  // name -> item
  for (const auto &p : parts) {
    const std::size_t b = p.find_first_not_of(" \t");
    if (b == std::string::npos) {
      continue;
    }
    const std::size_t e = p.find_last_not_of(" \t");
    const std::string item = p.substr(b, e - b + 1);
    const std::size_t eq = item.find('=');
    if (eq == std::string::npos || eq == 0) {
      continue;
    }
    const std::string name = item.substr(0, eq);
    bool found = false;
    for (auto &it : items) {
      if (it.first == name) {
        it.second = item;
        found = true;
        break;
      }
    }
    if (!found) {
      items.emplace_back(name, item);
    }
  }
  std::string out;
  for (const auto &it : items) {
    if (!out.empty()) {
      out += "; ";
    }
    out += it.second;
  }
  return out;
}

std::vector<std::pair<std::string, std::string>> webHeaders() {
  return {
      {"Referer", "https://music.163.com/"},
      {"User-Agent",
       "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
       "(KHTML, like Gecko) Chrome/120.0 Safari/537.36"},
      // 实测结论：不带这组匿名 cookie 时，播放地址接口对任何曲目都返回
      // 空 data（看起来像「没版权」）；带上之后免费曲与 VIP 曲都能拿到
      // 128kbps 流（HTTP 200 audio/mpeg，ID3 头完整）。
      {"Cookie",
       "os=pc; appver=8.9.70; osver=Microsoft-Windows-10; "
       "deviceId=musicmod"},
  };
}

// 带 cookie 的头。没有登录态时也给一个稳定的匿名标识：
// 二维码 key 在 unikey 会话里生成，轮询必须落在同一会话，
// 否则手机确认了服务端也可能一直回 802。
std::vector<std::pair<std::string, std::string>> webHeadersAuth(
    const std::string &cookie) {
  auto headers = webHeaders();
  // 有真实登录 cookie 时替换匿名标识，不能同时发两个 Cookie 头。
  if (!cookie.empty()) {
    bool replaced = false;
    for (auto &kv : headers) {
      if (kv.first == "Cookie") {
        kv.second = cookie;
        replaced = true;
        break;
      }
    }
    if (!replaced) {
      headers.emplace_back("Cookie", cookie);
    }
  }
  return headers;
}

// 16 位随机密钥，只用字母数字，避免某些服务端对特殊字符的额外处理。
std::string randomSecretKey() {
  static const char kChars[] =
      "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
  std::random_device rd;
  std::mt19937 gen(rd());
  std::uniform_int_distribution<int> dist(0, 61);
  std::string key;
  key.reserve(16);
  for (int i = 0; i < 16; ++i) {
    key.push_back(kChars[dist(gen)]);
  }
  return key;
}

} // namespace

bool NeteaseProvider::available() {
  // 不需要登录就能搜；真正的失败会在具体请求里报出来。
  return true;
}

std::vector<Track> NeteaseProvider::tracks() {
  std::lock_guard<std::mutex> lock(mMutex);
  return mTracks;
}

std::string NeteaseProvider::buildWeapiBody(const std::string &json) {
  const std::string secret = randomSecretKey();
  // 第一层用固定 nonce 加密明文 JSON
  const std::string params1 = aesCbcBase64(json, kNonce, kIv);
  if (params1.empty()) {
    mLastError = "AES 第一层失败";
    return {};
  }
  // 第二层用随机密钥加密第一层结果
  const std::string params2 = aesCbcBase64(params1, secret, kIv);
  if (params2.empty()) {
    mLastError = "AES 第二层失败";
    return {};
  }
  // RSA 加密的是随机密钥的逆序，不是密钥本身
  std::string reversed = secret;
  std::reverse(reversed.begin(), reversed.end());
  const std::string secKey = rsaEncryptHex(reversed, kModulus, kPubKey);
  if (secKey.empty()) {
    mLastError = "RSA 加密失败";
    return {};
  }
  return "params=" + urlEncode(params2) + "&encSecKey=" + secKey;
}

bool NeteaseProvider::weapiPost(const std::string &apiPath,
                                const std::string &json,
                                std::string &outBody) {
  const std::string body = buildWeapiBody(json);
  if (body.empty()) {
    return false;
  }
  std::vector<std::pair<std::string, std::string>> headers = {
      {"Referer", "https://music.163.com/"},
      {"Origin", "https://music.163.com"},
      {"User-Agent",
       "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 "
       "(KHTML, like Gecko) Chrome/120.0 Safari/537.36"},
      {"Cookie", mCookie},
  };
  const std::string url = std::string(kApiBase) + apiPath;
  const HttpResult res =
      httpPostUrl(url, headers, body, "application/x-www-form-urlencoded", 12000);
  if (!res.ok || res.body.empty()) {
    mLastError = "HTTP " + std::to_string(res.status);
    __android_log_print(ANDROID_LOG_WARN, kTag, "请求失败 %s status=%d",
                        apiPath.c_str(), res.status);
    return false;
  }
  outBody = res.body;
  return true;
}

void NeteaseProvider::setCookie(const std::string &cookie) {
  const std::string cleaned = dedupCookie(cookie);
  std::lock_guard<std::mutex> lock(mMutex);
  if (cleaned == mCookie) {
    return;
  }
  mCookie = cleaned;
  __android_log_print(ANDROID_LOG_INFO, kTag, "cookie 已更新 %zu 字符",
                      mCookie.size());
}

bool NeteaseProvider::checkLogin() {
  std::string ck;
  {
    std::lock_guard<std::mutex> lock(mMutex);
    ck = mCookie;
  }
  if (ck.empty()) {
    return false;
  }
  // 实测：带有效 cookie 时这个接口返回 200 并给出「我喜欢的音乐」；
  // 没有登录态时返回 301。uid=0 表示「当前登录用户」。
  const HttpResult res = httpGetUrl(
      std::string(kWebBase) + "/api/user/playlist?uid=0&limit=1",
      webHeadersAuth(ck), 10000);
  if (!res.ok || res.body.empty()) {
    __android_log_print(ANDROID_LOG_WARN, kTag,
                        "登录自检失败 HTTP %d（保留登录态）", res.status);
    return true;  // 网络问题不当成掉登录
  }
  try {
    const auto root = nlohmann::json::parse(res.body);
    const int code = root.value("code", -1);
    if (code == 301) {
      __android_log_print(ANDROID_LOG_WARN, kTag, "登录态已失效(code=301)");
      std::lock_guard<std::mutex> lock(mMutex);
      mCookie.clear();
      return false;
    }
    __android_log_print(ANDROID_LOG_INFO, kTag,
                        "登录自检通过 code=%d 歌单数=%zu", code,
                        root.contains("playlist") && root["playlist"].is_array()
                            ? root["playlist"].size()
                            : 0);
    return true;
  } catch (const std::exception &) {
    return true;
  }
}

bool NeteaseProvider::requestQrLogin(std::string &qrContent) {
  std::string curCookie;
  {
    std::lock_guard<std::mutex> lock(mMutex);
    curCookie = mCookie;
  }
  const std::string url =
      std::string(kWebBase) + "/api/login/qrcode/unikey?type=1";
  const HttpResult res = httpGetUrl(url, webHeadersAuth(curCookie), 12000);
  if (!res.ok || res.body.empty()) {
    mLastError = "unikey 请求失败 HTTP " + std::to_string(res.status);
    __android_log_print(ANDROID_LOG_WARN, kTag, "unikey 失败 status=%d",
                        res.status);
    return false;
  }
  try {
    const auto root = nlohmann::json::parse(res.body);
    const std::string key = root.value("unikey", std::string());
    if (key.empty()) {
      mLastError = "unikey 为空";
      return false;
    }
    {
      std::lock_guard<std::mutex> lock(mMutex);
      mQrKey = key;
    }
    qrContent = "https://music.163.com/login?codekey=" + key;
    __android_log_print(ANDROID_LOG_INFO, kTag, "二维码已获取 key=%.20s",
                        key.c_str());
    return true;
  } catch (const std::exception &e) {
    mLastError = std::string("unikey 解析失败: ") + e.what();
    return false;
  }
}

int NeteaseProvider::pollQrLogin(std::string &outCookie, std::string &msg) {
  std::string key;
  {
    std::lock_guard<std::mutex> lock(mMutex);
    key = mQrKey;
  }
  if (key.empty()) {
    msg = "没有进行中的二维码";
    return 800;
  }
  std::string curCookie;
  {
    std::lock_guard<std::mutex> lock(mMutex);
    curCookie = mCookie;
  }
  const std::string url = std::string(kWebBase) +
                          "/api/login/qrcode/client/login?key=" +
                          urlEncode(key) + "&type=1";
  const HttpResult res = httpGetUrl(url, webHeadersAuth(curCookie), 12000);
  if (!res.ok || res.body.empty()) {
    msg = "网络无响应";
    __android_log_print(ANDROID_LOG_WARN, kTag, "扫码轮询无响应 status=%d",
                        res.status);
    return -1;
  }
  try {
    const auto root = nlohmann::json::parse(res.body);
    const int code = root.value("code", -1);
    msg = root.value("message", std::string());
    // 每次轮询都留痕：800 过期 / 801 待扫 / 802 待确认 / 803 成功
    __android_log_print(ANDROID_LOG_INFO, kTag, "扫码轮询 code=%d msg=%s",
                        code, msg.c_str());
    if (code == 803) {
      std::string ck = root.value("cookie", std::string());
      // 803 表示这个 key 已经被消费，必须立刻作废。
      // 否则下一轮轮询会拿到 800，把界面的「登录成功」覆盖成「已过期」。
      {
        std::lock_guard<std::mutex> lock(mMutex);
        mQrKey.clear();
      }
      // 本次响应的 Set-Cookie：网易云常把 MUSIC_U 放在响应头，
      // body 的 cookie 字段为空——这就是「已确认但未取到凭证」的原因。
      if (ck.empty() && !res.setCookie.empty()) {
        ck = res.setCookie;
        __android_log_print(ANDROID_LOG_INFO, kTag,
                            "803 从 Set-Cookie 取到凭证，长度=%zu",
                            ck.size());
      }
      // 仍然没有就再请求一次，body 与 Set-Cookie 两条路都试。
      if (ck.empty()) {
        const HttpResult again =
            httpGetUrl(url, webHeadersAuth(curCookie), 12000);
        if (again.ok && !again.body.empty()) {
          try {
            const auto r2 = nlohmann::json::parse(again.body);
            ck = r2.value("cookie", std::string());
          } catch (const std::exception &) {
          }
        }
        if (ck.empty() && !again.setCookie.empty()) {
          ck = again.setCookie;
        }
        __android_log_print(ANDROID_LOG_INFO, kTag,
                            "803 补充取 cookie 长度=%zu", ck.size());
      }
      if (!ck.empty()) {
        setCookie(ck);
        outCookie = ck;
        __android_log_print(ANDROID_LOG_INFO, kTag,
                            "网易云登录成功 cookie 长度=%zu", ck.size());
      } else {
        msg = "登录成功但未拿到 cookie";
        __android_log_print(ANDROID_LOG_WARN, kTag,
                            "803 但 cookie 为空，未写入登录态");
      }
    } else if (code == 800) {
      // 过期：清 key，避免每 1.2 秒反复打这个死 key。
      std::lock_guard<std::mutex> lock(mMutex);
      mQrKey.clear();
      __android_log_print(ANDROID_LOG_INFO, kTag, "二维码已过期，停止轮询");
    }
    return code;
  } catch (const std::exception &) {
    msg = "响应解析失败";
    return -1;
  }
}

bool NeteaseProvider::loadPlaylists() {
  std::string ck;
  {
    std::lock_guard<std::mutex> lock(mMutex);
    ck = mCookie;
    mPlaylists.clear();
    mFavListId.clear();
  }
  if (ck.empty()) {
    mLastError = "未登录";
    return false;
  }
  const std::string url =
      "https://music.163.com/api/user/playlist?uid=0&limit=100&offset=0";
  const HttpResult res = httpGetUrl(url, webHeadersAuth(ck), 12000);
  if (!res.ok || res.status != 200) {
    mLastError = "HTTP " + std::to_string(res.status);
    __android_log_print(ANDROID_LOG_WARN, kTag, "歌单列表失败: %s",
                        mLastError.c_str());
    return false;
  }
  const nlohmann::json root = nlohmann::json::parse(res.body, nullptr, false);
  if (root.is_discarded()) {
    mLastError = "返回不是 JSON";
    return false;
  }
  std::vector<PlaylistInfo> out;
  std::string favId;
  if (root.contains("playlist") && root["playlist"].is_array()) {
    for (const auto &it : root["playlist"]) {
      PlaylistInfo p;
      if (it.contains("id") && it["id"].is_number_integer()) {
        p.id = std::to_string(it["id"].get<long long>());
      }
      if (p.id.empty()) {
        continue;
      }
      if (it.contains("name") && it["name"].is_string()) {
        p.name = it["name"].get<std::string>();
      }
      if (p.name.empty()) {
        p.name = "歌单 " + p.id;
      }
      if (it.contains("coverImgUrl") && it["coverImgUrl"].is_string()) {
        p.cover = it["coverImgUrl"].get<std::string>();
      }
      if (it.contains("trackCount") && it["trackCount"].is_number_integer()) {
        p.count = static_cast<int>(it["trackCount"].get<long long>());
      }
      // specialType == 5 就是「我喜欢的音乐」。
      if (it.contains("specialType") && it["specialType"].is_number_integer() &&
          it["specialType"].get<long long>() == 5) {
        p.isDefault = true;
        if (favId.empty()) {
          favId = p.id;
        }
      }
      p.type = 0;
      out.push_back(p);
    }
  }
  {
    std::lock_guard<std::mutex> lock(mMutex);
    mPlaylists = out;
    mFavListId = favId;
  }
  __android_log_print(ANDROID_LOG_INFO, kTag, "歌单列表 %zu 个 我喜欢=%s",
                      out.size(), favId.empty() ? "(无)" : favId.c_str());
  if (out.empty()) {
    mLastError = "没有歌单";
    return false;
  }
  return true;
}

std::string NeteaseProvider::favoritesListId() {
  {
    std::lock_guard<std::mutex> lock(mMutex);
    if (!mFavListId.empty()) {
      return mFavListId;
    }
  }
  // 还没拉过就拉一次。
  loadPlaylists();
  std::lock_guard<std::mutex> lock(mMutex);
  return mFavListId;
}

bool NeteaseProvider::loadPlaylistTracks(const std::string &id) {
  if (id.empty()) {
    mLastError = "歌单 id 为空";
    return false;
  }
  std::string ck;
  {
    std::lock_guard<std::mutex> lock(mMutex);
    ck = mCookie;
  }
  const std::string url = "https://music.163.com/api/v6/playlist/detail?id=" +
                          id + "&n=1000&s=0";
  const HttpResult res = httpGetUrl(url, webHeadersAuth(ck), 15000);
  if (!res.ok || res.status != 200) {
    mLastError = "HTTP " + std::to_string(res.status);
    return false;
  }
  const nlohmann::json root = nlohmann::json::parse(res.body, nullptr, false);
  if (root.is_discarded() || !root.contains("playlist")) {
    mLastError = "返回结构异常";
    return false;
  }
  const nlohmann::json &pl = root["playlist"];
  std::vector<Track> out;
  if (pl.contains("tracks") && pl["tracks"].is_array()) {
    for (const auto &it : pl["tracks"]) {
      if (!it.contains("id") || !it["id"].is_number_integer()) {
        continue;
      }
      Track t;
      t.id = std::to_string(it["id"].get<long long>());
      t.title = jstr(it, "name");
      if (it.contains("ar") && it["ar"].is_array() && !it["ar"].empty()) {
        std::string ar;
        for (const auto &a : it["ar"]) {
          const std::string one = jstr(a, "name");
          if (!one.empty()) {
            if (!ar.empty()) {
              ar += "/";
            }
            ar += one;
          }
        }
        t.artist = ar;
      }
      if (it.contains("al") && it["al"].is_object()) {
        t.albumId = std::to_string(jint(it["al"], "id", 0));
        // 原来只取 id 不取 picUrl，这条路（歌单/我喜欢）进来的曲目
        // coverPath 全空，fetchCover 直接判「没有封面地址」。
        t.coverPath = jstr(it["al"], "picUrl");
      }
      if (it.contains("dt") && it["dt"].is_number_integer()) {
        t.durationMs = it["dt"].get<long long>();
      }
      if (it.contains("fee") && it["fee"].is_number_integer()) {
        t.fee = static_cast<int>(it["fee"].get<long long>());
      }
      t.source = "netease";
      if (!t.id.empty()) {
        out.push_back(t);
      }
    }
  }
  {
    std::lock_guard<std::mutex> lock(mMutex);
    mTracks = out;
  }
  __android_log_print(ANDROID_LOG_INFO, kTag, "歌单 %s -> %zu 首", id.c_str(),
                      out.size());
  if (out.empty()) {
    mLastError = "歌单是空的";
    return false;
  }
  return true;
}

bool NeteaseProvider::loadFavorites() {
  const std::string favId = favoritesListId();
  if (favId.empty()) {
    mLastError = "没有「我喜欢的音乐」歌单";
    return false;
  }
  return loadPlaylistTracks(favId);
}

std::string NeteaseProvider::selfTest() {
  nlohmann::json j;
  j["s"] = "test";
  j["type"] = 1;
  const std::string body = buildWeapiBody(j.dump());
  if (body.empty()) {
    return "加密失败: " + mLastError;
  }
  // 只回长度，不打印内容，避免日志里出现大段 base64。
  const std::size_t pos = body.find("&encSecKey=");
  const std::size_t paramsLen = (pos == std::string::npos) ? 0 : pos;
  const std::size_t keyLen =
      (pos == std::string::npos) ? 0 : body.size() - pos - 10;
  char buf[128];
  std::snprintf(buf, sizeof(buf), "params=%zu 字节 encSecKey=%zu 字符",
                paramsLen, keyLen);
  return buf;
}

bool NeteaseProvider::search(const std::string &keyword, int limit) {
  if (keyword.empty()) {
    return false;
  }
  // 走 GET 明文接口：weapi 当前对未登录客户端回空体（已用标准实现对照确认）。
  const std::string url =
      std::string(kWebBase) + "/api/cloudsearch/pc?s=" + urlEncode(keyword) +
      "&type=1&limit=" + std::to_string(limit) + "&offset=0";
  const HttpResult res = httpGetUrl(url, webHeaders(), 12000);
  if (!res.ok || res.body.empty()) {
    mLastError = "HTTP " + std::to_string(res.status);
    __android_log_print(ANDROID_LOG_WARN, kTag, "搜索请求失败 status=%d",
                        res.status);
    return false;
  }

  std::vector<Track> out;
  try {
    const auto root = nlohmann::json::parse(res.body);
    const auto &result = root["result"];
    if (result.is_object() && result.contains("songs") &&
        result["songs"].is_array()) {
      for (const auto &song : result["songs"]) {
        Track t;
        if (song.contains("id") && song["id"].is_number()) {
          t.id = std::to_string(song["id"].get<long long>());
        }
        if (t.id.empty()) {
          continue;
        }
        t.title = song.value("name", std::string());
        // 两套字段名都兼容：新接口 ar/al/dt，老接口 artists/album/duration。
        if (song.contains("ar") && song["ar"].is_array() &&
            !song["ar"].empty()) {
          t.artist = song["ar"][0].value("name", std::string());
        } else if (song.contains("artists") && song["artists"].is_array() &&
                   !song["artists"].empty()) {
          t.artist = song["artists"][0].value("name", std::string());
        }
        const nlohmann::json *albumNode = nullptr;
        if (song.contains("al") && song["al"].is_object()) {
          albumNode = &song["al"];
        } else if (song.contains("album") && song["album"].is_object()) {
          albumNode = &song["album"];
        }
        if (albumNode != nullptr) {
          if (albumNode->contains("id") && (*albumNode)["id"].is_number()) {
            t.albumId = std::to_string((*albumNode)["id"].get<long long>());
          }
          t.coverPath = albumNode->value("picUrl", std::string());
        }
        if (song.contains("dt") && song["dt"].is_number()) {
          t.durationMs = song["dt"].get<long long>();
        } else if (song.contains("duration") && song["duration"].is_number()) {
          t.durationMs = song["duration"].get<long long>();
        }
        t.source = "netease";
        out.push_back(std::move(t));
      }
    }
  } catch (const std::exception &e) {
    mLastError = std::string("解析失败: ") + e.what();
    __android_log_print(ANDROID_LOG_ERROR, kTag, "搜索解析异常: %s", e.what());
    return false;
  }

  {
    std::lock_guard<std::mutex> lock(mMutex);
    mTracks = out;
  }
  __android_log_print(ANDROID_LOG_INFO, kTag, "搜索 \"%s\" -> %zu 首",
                      keyword.c_str(), out.size());
  return !out.empty();
}

bool NeteaseProvider::loadRanking() {
  const std::string url =
      std::string(kWebBase) + "/api/playlist/detail?id=3778678";
  const HttpResult res = httpGetUrl(url, webHeaders(), 12000);
  if (!res.ok || res.body.empty()) {
    mLastError = "榜单请求失败 HTTP " + std::to_string(res.status);
    return false;
  }
  std::vector<Track> out;
  try {
    const auto root = nlohmann::json::parse(res.body);
    const auto &result = root["result"];
    if (!result.is_object() || !result.contains("tracks") ||
        !result["tracks"].is_array()) {
      mLastError = "榜单结构异常";
      return false;
    }
    for (const auto &song : result["tracks"]) {
      Track t;
      if (song.contains("id") && song["id"].is_number()) {
        t.id = std::to_string(song["id"].get<long long>());
      }
      if (t.id.empty()) {
        continue;
      }
      t.title = song.value("name", std::string());
      if (song.contains("ar") && song["ar"].is_array() && !song["ar"].empty()) {
        t.artist = song["ar"][0].value("name", std::string());
      } else if (song.contains("artists") && song["artists"].is_array() &&
                 !song["artists"].empty()) {
        t.artist = song["artists"][0].value("name", std::string());
      }
      if (song.contains("al") && song["al"].is_object()) {
        t.albumId = std::to_string(song["al"].value("id", 0LL));
        t.coverPath = song["al"].value("picUrl", std::string());
      } else if (song.contains("album") && song["album"].is_object()) {
        t.albumId = std::to_string(song["album"].value("id", 0LL));
        t.coverPath = song["album"].value("picUrl", std::string());
      }
      t.fee = song.value("fee", 0);
      t.source = "netease";
      out.push_back(std::move(t));
    }
  } catch (const std::exception &e) {
    mLastError = std::string("榜单解析失败: ") + e.what();
    return false;
  }
  {
    std::lock_guard<std::mutex> lock(mMutex);
    mTracks = out;
  }
  __android_log_print(ANDROID_LOG_INFO, kTag, "热歌榜 %zu 首", out.size());
  return !out.empty();
}

bool NeteaseProvider::loadDailyRecommend() {
  const std::string url =
      std::string(kWebBase) + "/api/v3/discovery/recommend/songs";
  const HttpResult res = httpGetUrl(url, webHeaders(), 12000);
  if (!res.ok || res.body.empty()) {
    mLastError = "每日推荐请求失败 HTTP " + std::to_string(res.status);
    return false;
  }
  std::vector<Track> out;
  try {
    const auto root = nlohmann::json::parse(res.body);
    // 实测结构：{"code":200,"data":{"dailySongs":[...],"orderSongs":[...]}}
    if (!root.contains("data") || !root["data"].is_object()) {
      mLastError = "每日推荐结构异常";
      return false;
    }
    const auto &songs = root["data"]["dailySongs"];
    if (!songs.is_array()) {
      mLastError = "每日推荐缺少 dailySongs";
      return false;
    }
    for (const auto &song : songs) {
      Track t;
      if (song.contains("id") && song["id"].is_number()) {
        t.id = std::to_string(song["id"].get<long long>());
      }
      if (t.id.empty()) {
        continue;
      }
      t.title = song.value("name", std::string());
      if (song.contains("ar") && song["ar"].is_array() && !song["ar"].empty()) {
        t.artist = song["ar"][0].value("name", std::string());
      } else if (song.contains("artists") && song["artists"].is_array() &&
                 !song["artists"].empty()) {
        t.artist = song["artists"][0].value("name", std::string());
      }
      if (song.contains("al") && song["al"].is_object()) {
        t.albumId = std::to_string(song["al"].value("id", 0LL));
        t.coverPath = song["al"].value("picUrl", std::string());
      } else if (song.contains("album") && song["album"].is_object()) {
        t.albumId = std::to_string(song["album"].value("id", 0LL));
        t.coverPath = song["album"].value("picUrl", std::string());
      }
      t.fee = song.value("fee", 0);
      t.source = "netease";
      out.push_back(std::move(t));
    }
  } catch (const std::exception &e) {
    mLastError = std::string("每日推荐解析失败: ") + e.what();
    return false;
  }
  {
    std::lock_guard<std::mutex> lock(mMutex);
    mTracks = out;
  }
  __android_log_print(ANDROID_LOG_INFO, kTag, "每日推荐 %zu 首", out.size());
  return !out.empty();
}

bool NeteaseProvider::loadRadio(int want) {
  if (want <= 0) {
    want = 10;
  }
  std::vector<Track> out;
  int attempts = 0;
  // 每次 1 首，留出 3 倍余量用于去重；上限 40 次防止极端情况打太久。
  const int maxAttempts = std::min(40, want * 3);
  while (static_cast<int>(out.size()) < want && attempts < maxAttempts) {
    ++attempts;
    const std::string url = std::string(kWebBase) + "/api/v1/radio/get";
    const HttpResult res = httpGetUrl(url, webHeaders(), 12000);
    if (!res.ok || res.body.empty()) {
      mLastError = "漫游请求失败 HTTP " + std::to_string(res.status);
      break;
    }
    try {
      const auto root = nlohmann::json::parse(res.body);
      if (!root.contains("data") || !root["data"].is_array()) {
        mLastError = "漫游结构异常";
        break;
      }
      for (const auto &song : root["data"]) {
        Track t;
        if (song.contains("id") && song["id"].is_number()) {
          t.id = std::to_string(song["id"].get<long long>());
        }
        if (t.id.empty()) {
          continue;
        }
        bool dup = false;
        for (const auto &e : out) {
          if (e.id == t.id) {
            dup = true;
            break;
          }
        }
        if (dup) {
          continue;
        }
        t.title = song.value("name", std::string());
        // 漫游的字段名与搜索不同：artists / album / duration。
        if (song.contains("artists") && song["artists"].is_array() &&
            !song["artists"].empty()) {
          t.artist = song["artists"][0].value("name", std::string());
        } else if (song.contains("ar") && song["ar"].is_array() &&
                   !song["ar"].empty()) {
          t.artist = song["ar"][0].value("name", std::string());
        }
        if (song.contains("album") && song["album"].is_object()) {
          t.albumId = std::to_string(song["album"].value("id", 0LL));
          t.coverPath = song["album"].value("picUrl", std::string());
        } else if (song.contains("al") && song["al"].is_object()) {
          t.albumId = std::to_string(song["al"].value("id", 0LL));
          t.coverPath = song["al"].value("picUrl", std::string());
        }
        t.fee = song.value("fee", 0);
        t.source = "netease";
        out.push_back(std::move(t));
        if (static_cast<int>(out.size()) >= want) {
          break;
        }
      }
    } catch (const std::exception &e) {
      mLastError = std::string("漫游解析失败: ") + e.what();
      break;
    }
  }
  if (out.empty()) {
    if (mLastError.empty()) {
      mLastError = "漫游没有可用曲目";
    }
    return false;
  }
  {
    std::lock_guard<std::mutex> lock(mMutex);
    mTracks = out;
  }
  __android_log_print(ANDROID_LOG_INFO, kTag, "漫游 %zu 首（请求 %d 次）",
                      out.size(), attempts);
  return true;
}

std::string NeteaseProvider::streamUrl(const Track &track) {
  if (track.id.empty()) {
    return {};
  }
  // 先试 GET 地址接口。实测：未登录时该接口对任何歌都返回空 data，
  // 因此这里返回空串是「如实反映」，由上层提示无版权/需登录。
  const std::string url = std::string(kWebBase) +
                          "/api/song/enhance/player/url/v1?ids=[" +
                          track.id + "]&level=standard&encodeType=aac";
  const HttpResult res = httpGetUrl(url, webHeaders(), 12000);
  if (!res.ok || res.body.empty()) {
    mLastError = "取地址失败 HTTP " + std::to_string(res.status);
    return {};
  }
  try {
    const auto root = nlohmann::json::parse(res.body);
    if (root.contains("data") && root["data"].is_array() &&
        !root["data"].empty()) {
      const auto &item = root["data"][0];
      if (item.contains("url") && item["url"].is_string()) {
        const std::string u = item["url"].get<std::string>();
        // 记录权限：fee 与具体可听区间，供进度条显示「能听到哪一段」。
        {
          std::lock_guard<std::mutex> lock(mMutex);
          mTrialId = track.id;
          mTrialFee = item.value("fee", track.fee);
          mTrialStartMs = 0;
          mTrialEndMs = 0;
          if (item.contains("freeTrialInfo") &&
              item["freeTrialInfo"].is_object()) {
            const auto &ft = item["freeTrialInfo"];
            const double s = ft.value("start", 0.0);
            const double e = ft.value("end", 0.0);
            mTrialStartMs = static_cast<long long>(s * 1000.0);
            mTrialEndMs = static_cast<long long>(e * 1000.0);
            __android_log_print(ANDROID_LOG_INFO, kTag,
                                "试听区间 %lld-%lld ms fee=%d",
                                mTrialStartMs, mTrialEndMs, mTrialFee);
          }
        }
        if (!u.empty()) {
          return u;
        }
      }
      __android_log_print(ANDROID_LOG_WARN, kTag,
                          "无可用地址 id=%s code=%d（未登录或需会员）",
                          track.id.c_str(), item.value("code", 0));
      mLastError = "需要登录网易云或该曲无版权";
    }
  } catch (const std::exception &) {
  }
  return {};
}

std::string NeteaseProvider::lyric(const Track &track) {
  if (track.id.empty()) {
    return {};
  }
  const std::string url = std::string(kWebBase) + "/api/song/lyric?id=" +
                          track.id + "&lv=-1&kv=-1&tv=-1";
  const HttpResult res = httpGetUrl(url, webHeaders(), 12000);
  if (!res.ok || res.body.empty()) {
    return {};
  }
  try {
    const auto root = nlohmann::json::parse(res.body);
    // 逐字歌词在 yrc，其次 lrc。
    if (root.contains("yrc") && root["yrc"].is_object()) {
      const std::string yrc = root["yrc"].value("lyric", std::string());
      if (!yrc.empty()) {
        return yrc;
      }
    }
    if (root.contains("lrc") && root["lrc"].is_object()) {
      return root["lrc"].value("lyric", std::string());
    }
  } catch (const std::exception &) {
  }
  return {};
}

void NeteaseProvider::accessInfo(const Track &track, long long &startMs,
                                 long long &endMs, int &fee) {
  std::lock_guard<std::mutex> lock(mMutex);
  // 只有「上一次解析的正是这首歌」时才用缓存区间，
  // 否则会把上一首的试听段套到新歌上。
  if (!mTrialId.empty() && mTrialId == track.id) {
    startMs = mTrialStartMs;
    endMs = mTrialEndMs;
    fee = mTrialFee;
    return;
  }
  startMs = 0;
  endMs = 0;
  fee = track.fee;
}

std::string NeteaseProvider::fetchPicUrlById(const std::string &id) {
  if (id.empty()) {
    return {};
  }
  // v3 版本实测返回 {"msg":"参数错误","code":400}，songs 恒为空；
  // 非 v3 的 /api/song/detail 才可用（返回 songs[].album.picUrl）。
  const std::string url =
      "https://music.163.com/api/song/detail?ids=[" + id + "]";
  std::string ck;
  {
    std::lock_guard<std::mutex> lock(mMutex);
    ck = mCookie;
  }
  const HttpResult res = httpGetUrl(url, webHeadersAuth(ck), 10000);
  if (!res.ok || res.status != 200) {
    __android_log_print(ANDROID_LOG_WARN, kTag, "反查封面失败 id=%s HTTP %d",
                        id.c_str(), res.status);
    return {};
  }
  const nlohmann::json root = nlohmann::json::parse(res.body, nullptr, false);
  if (root.is_discarded() || !root.is_object() || !root.contains("songs") ||
      !root["songs"].is_array() || root["songs"].empty()) {
    return {};
  }
  const nlohmann::json &song = root["songs"][0];
  std::string pic;
  if (song.contains("al") && song["al"].is_object()) {
    pic = jstr(song["al"], "picUrl");
  }
  if (pic.empty() && song.contains("album") && song["album"].is_object()) {
    pic = jstr(song["album"], "picUrl");
  }
  __android_log_print(ANDROID_LOG_INFO, kTag, "反查封面 id=%s -> %s", id.c_str(),
                      pic.empty() ? "(空)" : pic.c_str());
  return pic;
}

bool NeteaseProvider::fetchCover(const Track &track, const std::string &path) {
  // 兜底：任何路径进来的曲目若没带封面地址，按 id 现查一次。
  std::string pic = track.coverPath;
  if (pic.empty()) {
    pic = fetchPicUrlById(track.id);
  }
  if (pic.empty()) {
    mLastError = "该曲目没有封面地址";
    __android_log_print(ANDROID_LOG_WARN, kTag, "无封面地址 id=%s title=%s",
                        track.id.c_str(), track.title.c_str());
    return false;
  }
  // picUrl 支持 ?param=WxH 直接取指定尺寸，省带宽也省纹理内存。
  std::string url = pic;
  // picUrl 给的是 http://。Android 对外网明文流量更严格，
  // 本地 127.0.0.1（酷狗服务库）一直放行，外网不一定，统一走 https。
  if (url.rfind("http://", 0) == 0) {
    url = "https://" + url.substr(7);
  }
  if (url.find("param=") == std::string::npos) {
    url += (url.find('?') == std::string::npos) ? "?" : "&";
    url += "param=300y300";
  }
  // httpGetUrl 内部用 ByteArrayOutputStream 原样保存字节，不走 GetStringUTF，
  // 因此 JPEG 不会被破坏（旧注释说会破坏，是上一版实现的情况，已不成立）。
  HttpResult res = httpGetUrl(url, webHeaders(), 12000);
  if ((!res.ok || res.body.size() < 512) && url.rfind("https://", 0) == 0) {
    // https 不通就换明文再试一次：部分 CDN 节点只对其中一种放行。
    const std::string alt = "http://" + url.substr(8);
    const HttpResult res2 = httpGetUrl(alt, webHeaders(), 12000);
    if (res2.ok && res2.body.size() >= 512) {
      res = res2;
      __android_log_print(ANDROID_LOG_INFO, kTag, "封面改用 http 成功 %zu 字节",
                          res.body.size());
    }
  }
  if (!res.ok || res.body.size() < 512) {
    mLastError = "封面下载失败 HTTP " + std::to_string(res.status) +
                 " 长度=" + std::to_string(res.body.size());
    __android_log_print(ANDROID_LOG_WARN, kTag, "封面下载失败 url=%.120s %s",
                        url.c_str(), mLastError.c_str());
    return false;
  }
  // JPEG 头 FF D8：挡掉「返回 HTML 错误页也当成功」的情况。
  const auto *b = reinterpret_cast<const unsigned char *>(res.body.data());
  if (b[0] != 0xFF || b[1] != 0xD8) {
    mLastError = "封面不是 JPEG（前两字节 " + std::to_string(b[0]) + "," +
                 std::to_string(b[1]) + "）";
    return false;
  }
  std::FILE *fp = std::fopen(path.c_str(), "wb");
  if (fp == nullptr) {
    mLastError = "封面落盘失败: " + path;
    return false;
  }
  const std::size_t written =
      std::fwrite(res.body.data(), 1, res.body.size(), fp);
  std::fclose(fp);
  if (written != res.body.size()) {
    mLastError = "封面写入不完整 " + std::to_string(written) + "/" +
                 std::to_string(res.body.size());
    return false;
  }
  __android_log_print(ANDROID_LOG_INFO, kTag, "封面已保存 %zu 字节 -> %s",
                      written, path.c_str());
  return true;
}

} // namespace musicmod