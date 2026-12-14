#include "KugouWebProvider.hpp"
#include "HttpClient.hpp"
#include <android/log.h>
#include <nlohmann/json.hpp>
#include <algorithm>
#include <cctype>
#include <cstdio>
#include <string>

namespace musicmod {
namespace {

constexpr const char *kTag = "MusicMod.KugouWeb";

// 移动站 UA。PC UA 也能通，但 m 站接口对移动 UA 更稳定。
constexpr const char *kUa =
    "Mozilla/5.0 (Linux; Android 13; SM-G991B) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";

constexpr const char *kReferer = "https://m.kugou.com/";

// 安全取子节点。value() 在类型不匹配时会抛 type_error，
// 而这里的调用点外层没有 try —— 服务端返回 {"data": null} 就会崩游戏。
const nlohmann::json &jsonObj(const nlohmann::json &j, const char *key) {
  static const nlohmann::json kEmpty = nlohmann::json::object();
  if (j.is_object() && j.contains(key) && j[key].is_object()) {
    return j[key];
  }
  return kEmpty;
}

const nlohmann::json &jsonArr(const nlohmann::json &j, const char *key) {
  static const nlohmann::json kEmpty = nlohmann::json::array();
  if (j.is_object() && j.contains(key) && j[key].is_array()) {
    return j[key];
  }
  return kEmpty;
}

// 标准 base64 解码。歌词接口把 LRC 文本整段 base64 放在 content 里。
std::string base64Decode(const std::string &in) {
  static const char *tbl =
      "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
  int rev[256];
  for (int i = 0; i < 256; i++) {
    rev[i] = -1;
  }
  for (int i = 0; i < 64; i++) {
    rev[static_cast<unsigned char>(tbl[i])] = i;
  }
  std::string out;
  out.reserve(in.size() * 3 / 4 + 3);
  int buf = 0;
  int bits = 0;
  for (char c : in) {
    if (c == '=' || c == '\n' || c == '\r' || c == ' ') {
      continue;
    }
    const int d = rev[static_cast<unsigned char>(c)];
    if (d < 0) {
      continue;
    }
    buf = (buf << 6) | d;
    bits += 6;
    if (bits >= 8) {
      bits -= 8;
      out.push_back(static_cast<char>((buf >> bits) & 0xFF));
    }
  }
  return out;
}

std::string jsonStr(const nlohmann::json &j, const char *key) {
  if (!j.is_object() || !j.contains(key)) {
    return {};
  }
  const auto &v = j[key];
  if (v.is_string()) {
    return v.get<std::string>();
  }
  if (v.is_number_integer()) {
    return std::to_string(v.get<long long>());
  }
  if (v.is_number_unsigned()) {
    return std::to_string(v.get<unsigned long long>());
  }
  if (v.is_number_float()) {
    return std::to_string(static_cast<long long>(v.get<double>()));
  }
  return {};
}

long long jsonInt(const nlohmann::json &j, const char *key, long long dflt = 0) {
  if (!j.is_object() || !j.contains(key)) {
    return dflt;
  }
  const auto &v = j[key];
  if (v.is_number_integer()) {
    return v.get<long long>();
  }
  if (v.is_number_unsigned()) {
    return static_cast<long long>(v.get<unsigned long long>());
  }
  if (v.is_number_float()) {
    return static_cast<long long>(v.get<double>());
  }
  if (v.is_string()) {
    try {
      return std::stoll(v.get<std::string>());
    } catch (...) {
      return dflt;
    }
  }
  return dflt;
}

std::string toLower(std::string s) {
  for (auto &c : s) {
    c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
  }
  return s;
}

// 把封面模板里的 {size} 换成给定像素，并统一成 https。
std::string coverUrlFrom(std::string tpl, int size) {
  if (tpl.empty()) {
    return {};
  }
  const std::string tag = "{size}";
  const std::size_t pos = tpl.find(tag);
  if (pos != std::string::npos) {
    tpl.replace(pos, tag.size(), std::to_string(size));
  }
  if (tpl.rfind("http://", 0) == 0) {
    tpl = "https://" + tpl.substr(7);
  }
  return tpl;
}

}  // namespace

bool KugouWebProvider::available() {
  const std::string url =
      "https://mobiles.kugou.com/api/v3/rank/song?rankid=23784&page=1&pagesize=1"
      "&plat=0&version=8000";
  const HttpResult r = httpGetUrl(
      url, {{"User-Agent", kUa}, {"Referer", kReferer}}, 8000);
  return r.ok && r.status == 200;
}

std::vector<Track> KugouWebProvider::tracks() {
  std::lock_guard<std::mutex> lock(mMutex);
  // 酷狗网页版对付费曲不给直链（接口直接返回「需要付费」、url 为空）。
  // 把 fee=0 的免费曲稳定排在前面，玩家点到的第一屏基本都能播；
  // 付费曲仍然保留在列表里，只是不再一上来就撞「没有版权」。
  std::vector<Track> out = mTracks;
  std::stable_sort(out.begin(), out.end(),
                   [](const Track &a, const Track &b) { return a.fee < b.fee; });
  return out;
}

Track KugouWebProvider::makeTrack(const std::string &hash,
                                  const std::string &title,
                                  const std::string &artist, long long durationMs,
                                  const std::string &albumId,
                                  const std::string &audioId, int payType) {
  Track t;
  t.id = hash;
  t.title = title;
  t.artist = artist;
  t.durationMs = durationMs;
  t.albumId = albumId;
  t.audioId = audioId;
  t.source = "kugou";
  // pay_type==3 视为付费曲。真实能否播仍以接口给的 url 为准，
  // 这里只给 UI 一个初值，避免首帧没有权限标记。
  t.fee = (payType == 3) ? 1 : 0;
  return t;
}

bool KugouWebProvider::search(const std::string &keyword, int limit) {
  const std::string url =
      "https://mobiles.kugou.com/api/v3/search/song?keyword=" +
      urlEncode(keyword) + "&page=1&pagesize=" + std::to_string(limit) +
      "&plat=0&version=8000&showtype=1";
  const HttpResult r = httpGetUrl(
      url, {{"User-Agent", kUa}, {"Referer", kReferer}}, 12000);
  if (!r.ok || r.status != 200) {
    mLastError = "网络失败 HTTP " + std::to_string(r.status);
    __android_log_print(ANDROID_LOG_WARN, kTag, "搜索失败: %s", mLastError.c_str());
    return false;
  }
  const nlohmann::json root = nlohmann::json::parse(r.body, nullptr, false);
  if (root.is_discarded()) {
    mLastError = "返回不是 JSON";
    return false;
  }
  const long long status = jsonInt(root, "status", 0);
  if (status != 1) {
    mLastError = "服务端拒绝 status=" + std::to_string(status);
    return false;
  }
  const nlohmann::json &data = jsonObj(root, "data");
  const nlohmann::json &info = jsonArr(data, "info");

  std::vector<Track> out;
  std::map<std::string, std::string> covTpl;
  for (const auto &it : info) {
    const std::string hash = jsonStr(it, "hash");
    if (hash.empty()) {
      continue;
    }
    std::string title = jsonStr(it, "songname");
    if (title.empty()) {
      title = jsonStr(it, "filename");
    }
    std::string artist = jsonStr(it, "singername");
    if (artist.empty()) {
      const std::string fn = jsonStr(it, "filename");
      const std::size_t dash = fn.find(" - ");
      if (dash != std::string::npos) {
        artist = fn.substr(0, dash);
      }
    }
    const long long durSec = jsonInt(it, "duration", 0);
    const std::string covOne = jsonStr(it, "album_sizable_cover");
    if (!covOne.empty()) {
      covTpl[hash] = covOne;
    }
    out.push_back(makeTrack(hash, title, artist, durSec * 1000,
                            jsonStr(it, "album_id"), jsonStr(it, "album_audio_id"),
                            static_cast<int>(jsonInt(it, "pay_type", 0))));
  }
  {
    std::lock_guard<std::mutex> lock(mMutex);
    mTracks = out;
    mCoverTpl = covTpl;
  }
  __android_log_print(ANDROID_LOG_INFO, kTag, "搜索 %s -> %zu 首",
                      keyword.c_str(), out.size());
  return !out.empty();
}

bool KugouWebProvider::loadRank(int rankId, int limit) {
  const std::string url =
      "https://mobiles.kugou.com/api/v3/rank/song?rankid=" +
      std::to_string(rankId) + "&page=1&pagesize=" + std::to_string(limit) +
      "&plat=0&version=8000";
  const HttpResult r = httpGetUrl(
      url, {{"User-Agent", kUa}, {"Referer", kReferer}}, 15000);
  if (!r.ok || r.status != 200) {
    mLastError = "网络失败 HTTP " + std::to_string(r.status);
    __android_log_print(ANDROID_LOG_WARN, kTag, "榜单 %d 失败: %s", rankId,
                        mLastError.c_str());
    return false;
  }
  const nlohmann::json root = nlohmann::json::parse(r.body, nullptr, false);
  if (root.is_discarded()) {
    mLastError = "返回不是 JSON";
    return false;
  }
  const nlohmann::json &data = jsonObj(root, "data");
  const nlohmann::json &info = jsonArr(data, "info");

  std::vector<Track> out;
  std::map<std::string, std::string> covTpl;
  for (const auto &it : info) {
    std::string hash = jsonStr(it, "hash");
    if (hash.empty()) {
      continue;
    }
    hash = toLower(hash);
    std::string title = jsonStr(it, "songname");
    if (title.empty()) {
      title = jsonStr(it, "filename");
    }
    std::string artist;
    if (it.contains("authors") && it["authors"].is_array() &&
        !it["authors"].empty()) {
      artist = jsonStr(it["authors"][0], "author_name");
    }
    if (artist.empty()) {
      const std::string fn = jsonStr(it, "filename");
      const std::size_t dash = fn.find(" - ");
      if (dash != std::string::npos) {
        artist = fn.substr(0, dash);
      }
    }
    const long long durSec = jsonInt(it, "duration", 0);
    const std::string covOne = jsonStr(it, "album_sizable_cover");
    if (!covOne.empty()) {
      covTpl[hash] = covOne;
    }
    out.push_back(makeTrack(hash, title, artist, durSec * 1000,
                            jsonStr(it, "album_id"), jsonStr(it, "album_audio_id"),
                            static_cast<int>(jsonInt(it, "pay_type", 0))));
  }
  {
    std::lock_guard<std::mutex> lock(mMutex);
    mTracks = out;
    mCoverTpl = covTpl;
  }
  __android_log_print(ANDROID_LOG_INFO, kTag, "榜单 %d -> %zu 首", rankId,
                      out.size());
  return !out.empty();
}

bool KugouWebProvider::loadSpecialTracks(const std::string &specialId,
                                         int limit) {
  if (specialId.empty()) {
    mLastError = "歌单 id 为空";
    return false;
  }
  const std::string url =
      "https://mobiles.kugou.com/api/v3/special/song?specialid=" + specialId +
      "&page=1&pagesize=" + std::to_string(limit) +
      "&plat=0&version=8000&area_code=1";
  const HttpResult r = httpGetUrl(
      url, {{"User-Agent", kUa}, {"Referer", kReferer}}, 15000);
  if (!r.ok || r.status != 200) {
    mLastError = "网络失败 HTTP " + std::to_string(r.status);
    return false;
  }
  const nlohmann::json root = nlohmann::json::parse(r.body, nullptr, false);
  if (root.is_discarded()) {
    mLastError = "返回不是 JSON";
    return false;
  }
  const nlohmann::json &data = jsonObj(root, "data");
  const nlohmann::json &info = jsonArr(data, "info");
  std::vector<Track> out;
  std::map<std::string, std::string> covTpl;
  for (const auto &it : info) {
    std::string hash = jsonStr(it, "hash");
    if (hash.empty()) {
      continue;
    }
    hash = toLower(hash);
    std::string title = jsonStr(it, "songname");
    std::string artist;
    if (title.empty()) {
      const std::string fn = jsonStr(it, "filename");
      const std::size_t dash = fn.find(" - ");
      if (dash != std::string::npos) {
        artist = fn.substr(0, dash);
        title = fn.substr(dash + 3);
      } else {
        title = fn;
      }
    }
    if (artist.empty() && it.contains("authors") && it["authors"].is_array() &&
        !it["authors"].empty()) {
      artist = jsonStr(it["authors"][0], "author_name");
    }
    if (artist.empty()) {
      const std::string fn = jsonStr(it, "filename");
      const std::size_t dash = fn.find(" - ");
      if (dash != std::string::npos) {
        artist = fn.substr(0, dash);
      }
    }
    const long long durSec = jsonInt(it, "duration", 0);
    const std::string covOne = jsonStr(it, "album_sizable_cover");
    if (!covOne.empty()) {
      covTpl[hash] = covOne;
    }
    out.push_back(makeTrack(hash, title, artist, durSec * 1000,
                            jsonStr(it, "album_id"), jsonStr(it, "album_audio_id"),
                            static_cast<int>(jsonInt(it, "pay_type", 0))));
  }
  {
    std::lock_guard<std::mutex> lock(mMutex);
    mTracks = out;
    for (const auto &kv : covTpl) {
      mCoverTpl[kv.first] = kv.second;
    }
  }
  __android_log_print(ANDROID_LOG_INFO, kTag, "歌单 %s -> %zu 首",
                      specialId.c_str(), out.size());
  return !out.empty();
}

bool KugouWebProvider::loadRecommend(int want) {
  // 1) 歌单广场，拿热门歌单 id。
  const HttpResult pr = httpGetUrl(
      "https://m.kugou.com/plist/index&json=true",
      {{"User-Agent", kUa}, {"Referer", kReferer}}, 15000);
  if (!pr.ok || pr.status != 200) {
    mLastError = "歌单广场 HTTP " + std::to_string(pr.status);
    return false;
  }
  const nlohmann::json pj = nlohmann::json::parse(pr.body, nullptr, false);
  if (pj.is_discarded()) {
    mLastError = "歌单广场返回不是 JSON";
    return false;
  }
  std::vector<std::string> ids;
  const nlohmann::json &plist = jsonObj(pj, "plist");
  const nlohmann::json &list = jsonObj(plist, "list");
  const nlohmann::json &info = jsonArr(list, "info");
  for (const auto &it : info) {
    const std::string sid = jsonStr(it, "specialid");
    if (!sid.empty()) {
      ids.push_back(sid);
    }
    if (ids.size() >= 4) {
      break;
    }
  }
  if (ids.empty()) {
    mLastError = "没有拿到歌单";
    return false;
  }

  // 2) 每个歌单抽一批，去重后凑 want 首。
  std::vector<Track> merged;
  std::map<std::string, std::string> covTpl;
  std::map<std::string, bool> seen;
  const int perList = std::max(8, want / static_cast<int>(ids.size()) + 4);
  for (const auto &sid : ids) {
    const std::string url =
        "https://mobiles.kugou.com/api/v3/special/song?specialid=" + sid +
        "&page=1&pagesize=" + std::to_string(perList) +
        "&plat=0&version=8000&area_code=1";
    const HttpResult r = httpGetUrl(
        url, {{"User-Agent", kUa}, {"Referer", kReferer}}, 15000);
    if (!r.ok || r.status != 200) {
      continue;
    }
    const nlohmann::json root = nlohmann::json::parse(r.body, nullptr, false);
    if (root.is_discarded()) {
      continue;
    }
    const nlohmann::json &data = jsonObj(root, "data");
    const nlohmann::json &arr = jsonArr(data, "info");
    for (const auto &it : arr) {
      if (static_cast<int>(merged.size()) >= want) {
        break;
      }
      std::string hash = jsonStr(it, "hash");
      if (hash.empty()) {
        continue;
      }
      hash = toLower(hash);
      if (seen.find(hash) != seen.end()) {
        continue;
      }
      seen[hash] = true;
      std::string title = jsonStr(it, "songname");
      std::string artist;
      const std::string fn = jsonStr(it, "filename");
      const std::size_t dash = fn.find(" - ");
      if (dash != std::string::npos) {
        artist = fn.substr(0, dash);
        if (title.empty()) {
          title = fn.substr(dash + 3);
        }
      }
      if (title.empty()) {
        title = fn;
      }
      const long long durSec = jsonInt(it, "duration", 0);
      const std::string covOne = jsonStr(it, "album_sizable_cover");
      if (!covOne.empty()) {
        covTpl[hash] = covOne;
      }
      merged.push_back(makeTrack(hash, title, artist, durSec * 1000,
                                 jsonStr(it, "album_id"),
                                 jsonStr(it, "album_audio_id"),
                                 static_cast<int>(jsonInt(it, "pay_type", 0))));
    }
    if (static_cast<int>(merged.size()) >= want) {
      break;
    }
  }
  if (merged.empty()) {
    mLastError = "推荐为空";
    return false;
  }
  {
    std::lock_guard<std::mutex> lock(mMutex);
    mTracks = merged;
    for (const auto &kv : covTpl) {
      mCoverTpl[kv.first] = kv.second;
    }
  }
  __android_log_print(ANDROID_LOG_INFO, kTag, "推荐 -> %zu 首（%zu 个歌单）",
                      merged.size(), ids.size());
  return true;
}

bool KugouWebProvider::loadPlaylistSquare(int perPlaylist, int maxPlaylists) {
  const int per = std::max(3, perPlaylist);
  const int maxPl = std::max(1, maxPlaylists);
  const HttpResult pr = httpGetUrl(
      "https://m.kugou.com/plist/index&json=true",
      {{"User-Agent", kUa}, {"Referer", kReferer}}, 15000);
  if (!pr.ok || pr.status != 200) {
    mLastError = "歌单广场 HTTP " + std::to_string(pr.status);
    return false;
  }
  const nlohmann::json pj = nlohmann::json::parse(pr.body, nullptr, false);
  if (pj.is_discarded()) {
    mLastError = "歌单广场返回不是 JSON";
    return false;
  }
  std::vector<std::string> ids;
  const nlohmann::json &plist = jsonObj(pj, "plist");
  const nlohmann::json &list = jsonObj(plist, "list");
  const nlohmann::json &info = jsonArr(list, "info");
  for (const auto &it : info) {
    const std::string sid = jsonStr(it, "specialid");
    if (sid.empty()) {
      continue;
    }
    ids.push_back(sid);
    if (static_cast<int>(ids.size()) >= maxPl) {
      break;
    }
  }
  if (ids.empty()) {
    mLastError = "没有拿到歌单";
    return false;
  }
  std::vector<Track> merged;
  std::map<std::string, std::string> covTpl;
  std::map<std::string, bool> seen;
  const int maxPage = 3;
  for (std::size_t pi = 0; pi < ids.size(); ++pi) {
    int got = 0;
    for (int page = 1; page <= maxPage && got < per; ++page) {
      const std::string url =
          "https://mobiles.kugou.com/api/v3/special/song?specialid=" + ids[pi] +
          "&page=" + std::to_string(page) + "&pagesize=" + std::to_string(per) +
          "&plat=0&version=8000&area_code=1";
      const HttpResult r = httpGetUrl(
          url, {{"User-Agent", kUa}, {"Referer", kReferer}}, 15000);
      if (!r.ok || r.status != 200) {
        break;
      }
      const nlohmann::json root = nlohmann::json::parse(r.body, nullptr, false);
      if (root.is_discarded()) {
        break;
      }
      const nlohmann::json &data = jsonObj(root, "data");
      const nlohmann::json &arr = jsonArr(data, "info");
      if (arr.empty()) {
        break;
      }
      bool added = false;
      for (const auto &it : arr) {
        if (got >= per) {
          break;
        }
        std::string hash = jsonStr(it, "hash");
        if (hash.empty()) {
          continue;
        }
        hash = toLower(hash);
        if (seen.find(hash) != seen.end()) {
          continue;
        }
        seen[hash] = true;
        std::string title = jsonStr(it, "songname");
        std::string artist;
        const std::string fn = jsonStr(it, "filename");
        const std::size_t dash = fn.find(" - ");
        if (dash != std::string::npos) {
          artist = fn.substr(0, dash);
          if (title.empty()) {
            title = fn.substr(dash + 3);
          }
        }
        if (title.empty()) {
          title = fn;
        }
        const long long durSec = jsonInt(it, "duration", 0);
        const std::string covOne = jsonStr(it, "album_sizable_cover");
        if (!covOne.empty()) {
          covTpl[hash] = covOne;
        }
        merged.push_back(makeTrack(
            hash, title, artist, durSec * 1000, jsonStr(it, "album_id"),
            jsonStr(it, "album_audio_id"),
            static_cast<int>(jsonInt(it, "pay_type", 0))));
        ++got;
        added = true;
      }
      if (!added) {
        break;
      }
    }
  }
  if (merged.empty()) {
    mLastError = "歌单为空";
    return false;
  }
  {
    std::lock_guard<std::mutex> lock(mMutex);
    mTracks = merged;
    for (const auto &kv : covTpl) {
      mCoverTpl[kv.first] = kv.second;
    }
  }
  __android_log_print(ANDROID_LOG_INFO, kTag, "歌单广场 -> %zu 首（%zu 个歌单）",
                      merged.size(), ids.size());
  return true;
}

bool KugouWebProvider::fetchSongInfo(const std::string &hash, std::string &outUrl,
                                     std::string &outError, Access &acc) {
  outUrl.clear();
  outError.clear();
  acc = Access{};
  const std::string url =
      "https://m.kugou.com/app/i/getSongInfo.php?cmd=playInfo&hash=" + hash +
      "&from=mkugou";
  const HttpResult r = httpGetUrl(
      url, {{"User-Agent", kUa}, {"Referer", kReferer}}, 12000);
  if (!r.ok || r.status != 200) {
    outError = "网络失败 HTTP " + std::to_string(r.status);
    return false;
  }
  const nlohmann::json j = nlohmann::json::parse(r.body, nullptr, false);
  if (j.is_discarded()) {
    outError = "返回不是 JSON";
    return false;
  }
  outUrl = jsonStr(j, "url");
  outError = jsonStr(j, "error");

  // 付费标记：pay_type 3 视为 VIP 曲。
  acc.fee = (jsonInt(j, "pay_type", 0) == 3) ? 1 : 0;
  acc.valid = true;
  if (!outUrl.empty()) {
    // 拿到直链 = 整首可听。
    acc.startMs = 0;
    acc.endMs = 0;
  } else if (j.contains("climax_info") && j["climax_info"].is_object()) {
    // 只有副歌片段可试听。climax_info 单位是毫秒的字符串。
    const nlohmann::json &c = j["climax_info"];
    acc.startMs = jsonInt(c, "start_time", 0);
    acc.endMs = jsonInt(c, "end_time", 0);
  }
  return true;
}

std::string KugouWebProvider::streamUrl(const Track &track) {
  Access acc;
  std::string url;
  std::string err;
  const bool ok = fetchSongInfo(track.id, url, err, acc);
  {
    std::lock_guard<std::mutex> lock(mMutex);
    if (ok) {
      mAccess[track.id] = acc;
    }
  }
  if (!ok) {
    __android_log_print(ANDROID_LOG_WARN, kTag, "取流失败 %s: %s",
                        track.title.c_str(), err.c_str());
    return {};
  }
  if (url.empty() && mFallback != nullptr) {
    // web 拿不到直链（付费曲）：用同一个酷狗账号走服务库再取一次。
    // 账号是同一个，这里不是「换源」，只是同一账号的另一条播放通道。
    const std::string fb = mFallback->streamUrl(track);
    if (!fb.empty()) {
      __android_log_print(ANDROID_LOG_INFO, kTag,
                          "web 无直链，服务库取到地址: %s",
                          track.title.c_str());
      return fb;
    }
  }
  if (url.empty()) {
    // 把服务端原因写进 lastError：付费曲/无版权时播放器只会说「没有版权」，
    // 界面需要能区分「需要付费」和「网络失败」。
    mLastError = err.empty() ? "无版权（酷狗音乐网页版）" : err;
    __android_log_print(ANDROID_LOG_INFO, kTag, "无直链 %s: %s（试听 %lld-%lld）",
                        track.title.c_str(), mLastError.c_str(), acc.startMs,
                        acc.endMs);
  }
  return url;
}

void KugouWebProvider::accessInfo(const Track &track, long long &startMs,
                                  long long &endMs, int &fee) {
  startMs = 0;
  endMs = 0;
  fee = track.fee;
  std::lock_guard<std::mutex> lock(mMutex);
  const auto it = mAccess.find(track.id);
  if (it != mAccess.end() && it->second.valid) {
    startMs = it->second.startMs;
    endMs = it->second.endMs;
    fee = it->second.fee;
  }
}

std::string KugouWebProvider::lyricFromKrcs(const std::string &hash,
                                            const std::string &title,
                                            const std::string &artist) {
  std::string kw = title;
  if (!artist.empty()) {
    kw += " " + artist;
  }
  const std::string searchUrl =
      "https://krcs.kugou.com/search?ver=1&man=yes&client=mobi&keyword=" +
      urlEncode(kw) + "&duration=&hash=" + hash;
  const HttpResult sr = httpGetUrl(
      searchUrl, {{"User-Agent", kUa}, {"Referer", kReferer}}, 12000);
  if (!sr.ok || sr.status != 200) {
    return {};
  }
  const nlohmann::json sj = nlohmann::json::parse(sr.body, nullptr, false);
  if (sj.is_discarded() || !sj.contains("candidates") ||
      !sj["candidates"].is_array() || sj["candidates"].empty()) {
    return {};
  }
  const nlohmann::json &c0 = sj["candidates"][0];
  const std::string id = jsonStr(c0, "id");
  const std::string key = jsonStr(c0, "accesskey");
  if (id.empty() || key.empty()) {
    return {};
  }
  const std::string dlUrl =
      "https://lyrics.kugou.com/download?ver=1&client=pc&id=" + id +
      "&accesskey=" + key + "&fmt=lrc&charset=utf8";
  const HttpResult dr = httpGetUrl(
      dlUrl, {{"User-Agent", kUa}, {"Referer", kReferer}}, 12000);
  if (!dr.ok || dr.status != 200) {
    return {};
  }
  const nlohmann::json dj = nlohmann::json::parse(dr.body, nullptr, false);
  if (dj.is_discarded()) {
    return {};
  }
  const std::string content = jsonStr(dj, "content");
  if (content.empty()) {
    return {};
  }
  return base64Decode(content);
}

std::string KugouWebProvider::lyric(const Track &track) {
  const std::string text = lyricFromKrcs(track.id, track.title, track.artist);
  if (text.empty()) {
    __android_log_print(ANDROID_LOG_INFO, kTag, "歌词为空 %s",
                        track.title.c_str());
  }
  return text;
}

bool KugouWebProvider::fetchCover(const Track &track, const std::string &path) {
  // 1) 先查搜索/榜单时登记过的模板。
  std::string tpl;
  {
    std::lock_guard<std::mutex> lock(mMutex);
    const auto it = mCoverTpl.find(track.id);
    if (it != mCoverTpl.end()) {
      tpl = it->second;
    }
  }
  // 2) 表里没有（例如从队列里播一首很久以前搜到的歌），现取一次曲目信息。
  if (tpl.empty()) {
    const std::string infoUrl =
        "https://m.kugou.com/app/i/getSongInfo.php?cmd=playInfo&hash=" +
        track.id + "&from=mkugou";
    const HttpResult r = httpGetUrl(
        infoUrl, {{"User-Agent", kUa}, {"Referer", kReferer}}, 12000);
    if (r.ok && r.status == 200) {
      const nlohmann::json j = nlohmann::json::parse(r.body, nullptr, false);
      if (!j.is_discarded()) {
        tpl = jsonStr(j, "album_img");
        if (tpl.empty()) {
          tpl = jsonStr(j, "imgUrl");
        }
      }
    }
  }
  if (tpl.empty()) {
    __android_log_print(ANDROID_LOG_WARN, kTag, "封面无模板 %s",
                        track.title.c_str());
    return false;
  }

  // 3) 下载。先 https，不通再退回原始 http（部分 CDN 节点只认一边）。
  std::string url = coverUrlFrom(tpl, 300);
  if (url.empty()) {
    return false;
  }
  HttpResult img = httpGetUrl(
      url, {{"User-Agent", kUa}, {"Referer", kReferer}}, 12000);
  if ((!img.ok || img.status != 200 || img.body.size() < 512) &&
      url.rfind("https://", 0) == 0) {
    const std::string plain = "http://" + url.substr(8);
    img = httpGetUrl(plain, {{"User-Agent", kUa}, {"Referer", kReferer}}, 12000);
  }
  if (!img.ok || img.status != 200 || img.body.size() < 512) {
    __android_log_print(ANDROID_LOG_WARN, kTag, "封面下载失败 %s HTTP %d size=%zu",
                        track.title.c_str(), img.status, img.body.size());
    return false;
  }
  // 4) 校验真的是图片，避免把错误页写进缓存。
  const auto *p = reinterpret_cast<const unsigned char *>(img.body.data());
  const bool jpeg = img.body.size() > 2 && p[0] == 0xFF && p[1] == 0xD8;
  const bool png = img.body.size() > 4 && p[0] == 0x89 && p[1] == 0x50 &&
                   p[2] == 0x4E && p[3] == 0x47;
  if (!jpeg && !png) {
    __android_log_print(ANDROID_LOG_WARN, kTag, "封面不是图片 %s 首字节=%02X %02X",
                        track.title.c_str(), p[0], p[1]);
    return false;
  }
  FILE *fp = std::fopen(path.c_str(), "wb");
  if (fp == nullptr) {
    __android_log_print(ANDROID_LOG_WARN, kTag, "封面写盘失败 %s",
                        path.c_str());
    return false;
  }
  const std::size_t wrote = std::fwrite(img.body.data(), 1, img.body.size(), fp);
  std::fclose(fp);
  const bool ok = (wrote == img.body.size());
  __android_log_print(ok ? ANDROID_LOG_INFO : ANDROID_LOG_WARN, kTag,
                      "封面%s %s %zu 字节", ok ? "已保存" : "写入不完整",
                      track.title.c_str(), wrote);
  return ok;
}

}  // namespace musicmod