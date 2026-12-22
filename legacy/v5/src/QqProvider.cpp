#include "QqProvider.hpp"
#include "HttpClient.hpp"
#include <android/log.h>
#include <nlohmann/json.hpp>
#include <algorithm>
#include <chrono>
#include <thread>
#include <cstdio>
#include <cstdlib>
#include <string>

namespace musicmod {
namespace {

constexpr const char *kTag = "MusicMod.QQ";

constexpr const char *kUa =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";

// QQ 音乐 web 端固定的 referer。缺了它多数 c.y.qq.com 接口直接 403/500。
constexpr const char *kReferer = "https://y.qq.com/";

long long wallClockMs() {
  return static_cast<long long>(
      std::chrono::duration_cast<std::chrono::milliseconds>(
          std::chrono::system_clock::now().time_since_epoch())
          .count());
}

std::string jstr(const nlohmann::json &j, const char *key) {
  if (j.is_object() && j.contains(key) && j[key].is_string()) {
    return j[key].get<std::string>();
  }
  return {};
}

long long jint(const nlohmann::json &j, const char *key, long long dflt) {
  if (j.is_object() && j.contains(key) && j[key].is_number_integer()) {
    return j[key].get<long long>();
  }
  return dflt;
}

// 安全取子对象/子数组：value() 类型不符会抛异常。
const nlohmann::json &jobj(const nlohmann::json &j, const char *key) {
  static const nlohmann::json kEmpty = nlohmann::json::object();
  if (j.is_object() && j.contains(key) && j[key].is_object()) {
    return j[key];
  }
  return kEmpty;
}

const nlohmann::json &jarr(const nlohmann::json &j, const char *key) {
  static const nlohmann::json kEmpty = nlohmann::json::array();
  if (j.is_object() && j.contains(key) && j[key].is_array()) {
    return j[key];
  }
  return kEmpty;
}

// QQ 音乐封面模板：T002R300x300M000<albummid>.jpg
std::string coverFromAlbumMid(const std::string &albumMid) {
  if (albumMid.empty()) {
    return {};
  }
  return "https://y.gtimg.cn/music/photo_new/T002R300x300M000" + albumMid +
         ".jpg";
}

}  // namespace

void QqProvider::setCookie(const std::string &ck) {
  std::lock_guard<std::mutex> lock(mMutex);
  mCookie = ck;
  mCookieExpireAtMs = cookieExpireAtMs(ck);
}

bool QqProvider::available() {
  const std::string url =
      "https://c.y.qq.com/v8/fcg-bin/fcg_v8_toplist_cp.fcg"
      "?topid=4&format=json&page=detail&type=top&song_begin=0&song_num=1";
  const HttpResult r = httpGetUrl(
      url, {{"User-Agent", kUa}, {"Referer", kReferer}}, 8000);
  return r.ok && r.status == 200;
}

std::vector<Track> QqProvider::tracks() {
  std::lock_guard<std::mutex> lock(mMutex);
  return mTracks;
}

Track QqProvider::makeTrack(const std::string &songMid, const std::string &title,
                            const std::string &artist, long long durationMs,
                            const std::string &albumMid, int payPlay,
                            long long tryBeginMs, long long tryEndMs) {
  Track t;
  t.id = songMid;
  t.title = title;
  t.artist = artist;
  t.durationMs = durationMs;
  t.albumId = albumMid;
  t.source = "qq";
  // payplay=0 免费可听；非 0 视为付费（需要 VIP 或购买）。
  t.fee = (payPlay == 0) ? 0 : 1;
  t.coverPath = coverFromAlbumMid(albumMid);
  Access acc;
  acc.fee = t.fee;
  acc.valid = true;
  if (t.fee == 0) {
    acc.startMs = 0;
    acc.endMs = 0;
  } else {
    // 付费曲：用 preview 的试听窗口（毫秒）。
    acc.startMs = tryBeginMs;
    acc.endMs = tryEndMs;
  }
  {
    std::lock_guard<std::mutex> lock(mMutex);
    mAccess[songMid] = acc;
  }
  return t;
}

bool QqProvider::loadRanking(int topId, int limit) {
  const std::string url =
      "https://c.y.qq.com/v8/fcg-bin/fcg_v8_toplist_cp.fcg?topid=" +
      std::to_string(topId) +
      "&format=json&page=detail&type=top&song_begin=0&song_num=" +
      std::to_string(limit);
  const HttpResult r = httpGetUrl(
      url, {{"User-Agent", kUa}, {"Referer", kReferer}}, 15000);
  if (!r.ok || r.status != 200) {
    mLastError = "网络失败 HTTP " + std::to_string(r.status);
    __android_log_print(ANDROID_LOG_WARN, kTag, "榜单失败: %s", mLastError.c_str());
    return false;
  }
  const nlohmann::json root = nlohmann::json::parse(r.body, nullptr, false);
  if (root.is_discarded()) {
    mLastError = "返回不是 JSON";
    return false;
  }
  const nlohmann::json &list = jarr(root, "songlist");

  std::vector<Track> out;
  for (const auto &item : list) {
    const nlohmann::json &d = jobj(item, "data");
    const std::string mid = jstr(d, "songmid");
    if (mid.empty()) {
      continue;
    }
    std::string title = jstr(d, "songname");
    if (title.empty()) {
      title = jstr(d, "title");
    }
    std::string artist;
    const nlohmann::json &singers = jarr(d, "singer");
    if (!singers.empty()) {
      artist = jstr(singers[0], "name");
    }
    const long long intervalSec = jint(d, "interval", 0);
    const nlohmann::json &pay = jobj(d, "pay");
    const int payPlay = static_cast<int>(jint(pay, "payplay", 0));
    const nlohmann::json &preview = jobj(d, "preview");
    const long long tryBegin = jint(preview, "trybegin", 0);
    const long long tryEnd = jint(preview, "tryend", 0);
    out.push_back(makeTrack(mid, title, artist, intervalSec * 1000,
                            jstr(d, "albummid"), payPlay, tryBegin, tryEnd));
  }
  {
    std::lock_guard<std::mutex> lock(mMutex);
    mTracks = out;
  }
  __android_log_print(ANDROID_LOG_INFO, kTag, "榜单 %d -> %zu 首", topId,
                      out.size());
  return !out.empty();
}

bool QqProvider::search(const std::string &keyword, int limit) {
  // 先按常规搜索接口试一次；它目前常回 500，失败再退回 smartbox。
  const std::string url =
      "https://c.y.qq.com/soso/fcgi-bin/client_search_cp?p=1&n=" +
      std::to_string(limit) + "&w=" + urlEncode(keyword) + "&format=json";
  const HttpResult r = httpGetUrl(
      url, {{"User-Agent", kUa}, {"Referer", kReferer}}, 12000);
  std::vector<Track> out;
  if (r.ok && r.status == 200) {
    const nlohmann::json root = nlohmann::json::parse(r.body, nullptr, false);
    if (!root.is_discarded()) {
      const nlohmann::json &data = jobj(root, "data");
      const nlohmann::json &songBlock = jobj(data, "song");
      const nlohmann::json &list = jarr(songBlock, "list");
      for (const auto &it : list) {
        const std::string mid = jstr(it, "songmid");
        if (mid.empty()) {
          continue;
        }
        std::string artist;
        const nlohmann::json &singers = jarr(it, "singer");
        if (!singers.empty()) {
          artist = jstr(singers[0], "name");
        }
        const long long intervalSec = jint(it, "interval", 0);
        const nlohmann::json &pay = jobj(it, "pay");
        const int payPlay = static_cast<int>(jint(pay, "payplay", 0));
        out.push_back(makeTrack(mid, jstr(it, "songname"), artist,
                                intervalSec * 1000, jstr(it, "albummid"),
                                payPlay, 0, 0));
      }
    }
  }
  if (out.empty()) {
    // 退回 smartbox：只有 4 条，且不含 albummid（封面要现查，这里先不给）。
    const std::string sb =
        "https://c.y.qq.com/splcloud/fcgi-bin/smartbox_new.fcg?key=" +
        urlEncode(keyword) + "&format=json&g_tk=5381";
    const HttpResult r2 = httpGetUrl(
        sb, {{"User-Agent", kUa},
             {"Referer", "https://y.qq.com/portal/search.html"}},
        12000);
    if (r2.ok && r2.status == 200) {
      const nlohmann::json root = nlohmann::json::parse(r2.body, nullptr, false);
      if (!root.is_discarded()) {
        const nlohmann::json &data = jobj(root, "data");
        const nlohmann::json &songBlock = jobj(data, "song");
        const nlohmann::json &list = jarr(songBlock, "itemlist");
        for (const auto &it : list) {
          const std::string mid = jstr(it, "mid");
          if (mid.empty()) {
            continue;
          }
          out.push_back(makeTrack(mid, jstr(it, "name"), jstr(it, "singer"), 0,
                                  std::string(), 0, 0, 0));
        }
        __android_log_print(ANDROID_LOG_INFO, kTag,
                            "搜索退回 smartbox: %zu 条", out.size());
      }
    }
  }
  if (out.empty()) {
    mLastError = "搜索接口不可用（client_search_cp 500，smartbox 无结果）";
    __android_log_print(ANDROID_LOG_WARN, kTag, "搜索失败: %s",
                        mLastError.c_str());
    return false;
  }
  {
    std::lock_guard<std::mutex> lock(mMutex);
    mTracks = out;
  }
  __android_log_print(ANDROID_LOG_INFO, kTag, "搜索 %s -> %zu 首",
                      keyword.c_str(), out.size());
  return true;
}

namespace {
// QQ 登录的 ptqrtoken 算法：hash33(qrsig)
int hash33(const std::string &s) {
  int e = 0;
  for (unsigned char c : s) {
    e += (e << 5) + static_cast<int>(c);
  }
  return 2147483647 & e;
}
// 从 ptuiCB('0','0','url','0','登录成功','nick') 里取第 idx 个字段
std::string ptuiField(const std::string &s, int idx) {
  int cur = -1;
  std::size_t i = 0;
  while (i < s.size()) {
    if (static_cast<unsigned char>(s[i]) == 39) {
      ++cur;
      const std::size_t end = s.find(s[i], i + 1);
      if (end == std::string::npos) {
        return {};
      }
      if (cur == idx) {
        return s.substr(i + 1, end - i - 1);
      }
      i = end + 1;
      continue;
    }
    ++i;
  }
  return {};
}
}  // namespace

namespace {
// 从 "a=1; b=2" 形式的 cookie 串里取指定键。
std::string cookieValue(const std::string &ck, const std::string &key) {
  const std::string pat = key + "=";
  std::size_t at = 0;
  while ((at = ck.find(pat, at)) != std::string::npos) {
    // 必须是键的起点：开头或紧跟 "; " 之后
    if (at == 0 || ck[at - 1] == ' ' || ck[at - 1] == ';') {
      const std::size_t e = ck.find(';', at);
      return ck.substr(at + pat.size(),
                       (e == std::string::npos) ? std::string::npos
                                                : e - at - pat.size());
    }
    at += pat.size();
  }
  return {};
}
// 极简 json 取值："key":"value"
std::string jsonStr(const std::string &js, const std::string &key) {
  const std::string pat = "\"" + key + "\":\"";
  const std::size_t at = js.find(pat);
  if (at == std::string::npos) {
    return {};
  }
  const std::size_t b = at + pat.size();
  const std::size_t e = js.find('"', b);
  if (e == std::string::npos) {
    return {};
  }
  return js.substr(b, e - b);
}
}  // namespace

bool QqProvider::requestQrLogin(std::string &qrPath, std::string &err) {
  err.clear();
  mQrExpired = false;
  const long long ts = wallClockMs();
  mQrAtMs = ts;
  const std::string url =
      "https://ssl.ptlogin2.qq.com/ptqrshow?appid=716027609&e=2&l=M&s=3&d=72"
      "&v=4&t=" + std::to_string(ts) + "&daid=383&pt_3rd_aid=100497308";
  const HttpResult r = httpGetUrl(
      url, {{"User-Agent", kUa}, {"Referer", "https://xui.ptlogin2.qq.com/"}},
      12000);
  if (!r.ok || r.status != 200 || r.body.size() < 200) {
    err = "取二维码失败";
    __android_log_print(ANDROID_LOG_WARN, kTag, "ptqrshow 失败 HTTP %d len=%zu",
                        r.status, r.body.size());
    return false;
  }
  std::string sig;
  {
    const std::string &ck = r.setCookie;
    const std::size_t at = ck.find("qrsig=");
    if (at != std::string::npos) {
      const std::size_t end = ck.find(';', at);
      sig = ck.substr(at + 6, (end == std::string::npos) ? std::string::npos
                                                        : end - at - 6);
    }
  }
  if (sig.empty()) {
    err = "没拿到 qrsig";
    __android_log_print(ANDROID_LOG_WARN, kTag,
                        "ptqrshow 无 qrsig setCookie=%.140s", r.setCookie.c_str());
    return false;
  }
  {
    std::lock_guard<std::mutex> lock(mMutex);
    mQrSig = sig;
    mQrToken = std::to_string(hash33(sig));
  }
  // 原来写 /storage/emulated/0/Download/qq_qr.png：公共目录，
  // 新设备上大概率无写权限，而且写失败会直接 return false 阻断整个登录。
  // 现在二维码只保留在内存里（r.body），落盘改为可选，失败不再阻断。
  qrPath.clear();
  {
    FILE *fp = std::fopen("/data/local/tmp/musicmod_qq_qr.png", "wb");
    if (fp != nullptr) {
      std::fwrite(r.body.data(), 1, r.body.size(), fp);
      std::fclose(fp);
      qrPath = "/data/local/tmp/musicmod_qq_qr.png";
    }
  }
  __android_log_print(ANDROID_LOG_INFO, kTag,
                      "QQ 二维码已保存 %zu 字节 qrsig=%zu token=%s",
                      r.body.size(), sig.size(), mQrToken.c_str());
  return true;
}

int QqProvider::pollQrLogin(std::string &outCookie, std::string &msg) {
  std::string sig;
  std::string token;
  long long at = 0;
  {
    std::lock_guard<std::mutex> lock(mMutex);
    sig = mQrSig;
    token = mQrToken;
    at = mQrAtMs;
  }
  if (sig.empty() || token.empty()) {
    msg = "还没取二维码";
    return -1;
  }
  const std::string url =
      "https://ssl.ptlogin2.qq.com/ptqrlogin?u1=" +
      // u1 只接受白名单值：实测改成 y.qq.com 直接 403，
      // 只有 login_jump 能拿到 200 + ptuiCB。必须保持原值。
      urlEncode("https://graph.qq.com/oauth2.0/login_jump") +
      "&ptqrtoken=" + token +
      "&ptredirect=0&h=1&t=1&g=1&from_ui=1&ptlang=2052&action=0-0-" +
      std::to_string(at) +
      "&js_ver=21031117&js_type=1&login_sig=&pt_uistyle=40"
      "&aid=716027609&daid=383&pt_3rd_aid=100497308&has_onekey=1";
  const HttpResult r = httpGetUrl(
      url, {{"User-Agent", kUa},
            {"Referer", "https://xui.ptlogin2.qq.com/"},
            {"Cookie", "qrsig=" + sig}},
      3000);
  if (!r.ok || r.status != 200) {
    msg = "轮询失败";
    // 这里原来不记任何信息，403 也看不出原因。
    __android_log_print(ANDROID_LOG_WARN, kTag,
                        "ptqrlogin 失败 HTTP %d ok=%d body=%.240s",
                        r.status, r.ok ? 1 : 0, r.body.c_str());
    return -1;
  }
  const std::string code0 = ptuiField(r.body, 0);
  if (code0.empty()) {
    msg = "返回格式异常";
    __android_log_print(ANDROID_LOG_WARN, kTag, "ptqrlogin 返回: %.160s",
                        r.body.c_str());
    return -1;
  }
  const int st = std::atoi(code0.c_str());
  if (st == 65) {
    mQrExpired = true;
    msg = "二维码已失效";
    return 65;
  }
  if (st == 66) {
    msg = "等待扫码";
    return 66;
  }
  if (st == 67) {
    msg = "已扫码，请在手机上确认";
    return 67;
  }
  if (st != 0) {
    msg = "状态 " + code0;
    return st;
  }
  const std::string jump = ptuiField(r.body, 2);
  const std::string nick = ptuiField(r.body, 5);
  __android_log_print(ANDROID_LOG_INFO, kTag, "QQ 扫码成功 nick=%s jump=%.400s",
                      nick.c_str(), jump.c_str());
  // 换票据要跑十几个 HTTP 请求（换域、跟链、三条 y.qq.com、四条 LoginService）。
  // 本函数与被阻塞就会 ANR 的那个线程同栈，实测 5 秒就触发
  // "Waited 5000ms for MotionEvent"，所以必须甩到独立线程。
  if (!mExchanging.exchange(true)) {
    std::thread([this, jump, sig]() {
      doExchange(jump, sig);
      mExchanging.store(false);
    }).detach();
  }
  // 这个二维码已经被消费，必须立刻作废。
  // 否则 main 会继续每 1.5s 轮询同一个码，服务端回 403，
  // 把「正在换取凭证」覆盖成「轮询失败」。
  {
    std::lock_guard<std::mutex> lock(mMutex);
    mQrSig.clear();
  }
  msg = "扫码成功，正在换取凭证";
  return 0;
}

std::string QqProvider::fetchVkey(const std::string &songMid,
                                  const std::string &guid) {
  if (songMid.empty()) {
    return {};
  }
  std::string ck;
  {
    std::lock_guard<std::mutex> lock(mMutex);
    ck = mCookie;
  }
  // uin 从 cookie 里取（登录后形如 uin=o0123456789）。
  std::string uin = "0";
  {
    // 只认串首或 ';' / ' ' 之后的 uin=，否则会命中 cookie 里的 euin=。
    std::size_t at = std::string::npos;
    for (std::size_t q = 0; q < ck.size();) {
      const std::size_t hit = ck.find("uin=", q);
      if (hit == std::string::npos) {
        break;
      }
      if (hit == 0 || ck[hit - 1] == ';' || ck[hit - 1] == ' ') {
        at = hit;
        break;
      }
      q = hit + 4;
    }
    if (at != std::string::npos) {
      const std::size_t end = ck.find(';', at);
      std::string v = ck.substr(at + 4, (end == std::string::npos)
                                          ? std::string::npos
                                          : end - at - 4);
      // QQ 音乐 cookie 里的 uin 常带 o 前缀，接口要纯数字。
      if (!v.empty() && (v[0] == 'o' || v[0] == 'O')) {
        v = v.substr(1);
      }
      if (!v.empty()) {
        uin = v;
      }
    }
  }
  nlohmann::json payload;
  payload["req"] = {
      {"module", "vkey.GetVkeyServer"},
      {"method", "CgiGetVkey"},
      {"param",
       {{"guid", guid},
        {"songmid", nlohmann::json::array({songMid})},
        {"songtype", nlohmann::json::array({0})},
        {"uin", uin},
        {"loginflag", 1},
        {"platform", "20"}}},
  };
  payload["comm"] = {
      {"uin", uin}, {"format", "json"}, {"ct", 24}, {"cv", 0}};
  const std::string url =
      "https://u.y.qq.com/cgi-bin/musicu.fcg?format=json&data=" +
      urlEncode(payload.dump());
  std::vector<std::pair<std::string, std::string>> headers = {
      {"User-Agent", kUa}, {"Referer", kReferer}};
  if (!ck.empty()) {
    headers.push_back({"Cookie", ck});
  }
  const HttpResult r = httpGetUrl(url, headers, 12000);
  if (!r.ok || r.status != 200) {
    __android_log_print(ANDROID_LOG_WARN, kTag, "vkey 失败 HTTP %d", r.status);
    return {};
  }
  const nlohmann::json root = nlohmann::json::parse(r.body, nullptr, false);
  if (root.is_discarded()) {
    return {};
  }
  const nlohmann::json &req = jobj(root, "req");
  const nlohmann::json &data = jobj(req, "data");
  const nlohmann::json &mids = jarr(data, "midurlinfo");
  if (mids.empty()) {
    __android_log_print(ANDROID_LOG_WARN, kTag, "vkey 空结果 body=%s",
                        r.body.substr(0, 220).c_str());
    return {};
  }
  const std::string purl = jstr(mids[0], "purl");
  if (purl.empty()) {
    // 有 cookie 却拿不到地址：可能只是版权限制，也可能 cookie 已过期。
    // 交给后台线程去问一次，不在这里阻塞播放线程。
    if (!ck.empty()) {
      requestSessionCheck(true);
    }
    return {};
  }
  // purl 是相对路径，要拼上 sip 里的域名。
  std::string base;
  const nlohmann::json &sip = jarr(data, "sip");
  if (!sip.empty() && sip[0].is_string()) {
    base = sip[0].get<std::string>();
  }
  if (base.empty()) {
    base = "https://ws.stream.qqmusic.qq.com/";
  }
  if (!base.empty() && base.back() != '/') {
    base.push_back('/');
  }
  return base + purl;
}

std::string QqProvider::streamUrl(const Track &track) {
  static const std::string kGuid = "10000";
  const std::string url = fetchVkey(track.id, kGuid);
  if (url.empty()) {
    mLastError = mCookie.empty() ? "需要登录 QQ 音乐（未登录拿不到播放地址）"
                                 : "该曲需要 VIP 或购买后才能播放";
    __android_log_print(ANDROID_LOG_INFO, kTag, "无直链 %s: %s",
                        track.title.c_str(), mLastError.c_str());
  }
  return url;
}

std::string QqProvider::lyric(const Track &track) {
  const std::string url =
      "https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?songmid=" +
      track.id + "&format=json&nobase64=1&g_tk=5381";
  const HttpResult r = httpGetUrl(
      url, {{"User-Agent", kUa},
            {"Referer", "https://y.qq.com/portal/player.html"}},
      12000);
  if (!r.ok || r.status != 200) {
    return {};
  }
  const nlohmann::json root = nlohmann::json::parse(r.body, nullptr, false);
  if (root.is_discarded()) {
    return {};
  }
  // nobase64=1 时 lyric 是明文 LRC。
  std::string text = jstr(root, "lyric");
  if (text.empty()) {
    __android_log_print(ANDROID_LOG_INFO, kTag, "歌词为空 %s",
                        track.title.c_str());
  }
  return text;
}

bool QqProvider::fetchCover(const Track &track, const std::string &path) {
  std::string url = track.coverPath;
  if (url.empty()) {
    url = coverFromAlbumMid(track.albumId);
  }
  if (url.empty()) {
    mLastError = "该曲目没有封面地址";
    return false;
  }
  HttpResult img = httpGetUrl(
      url, {{"User-Agent", kUa}, {"Referer", kReferer}}, 12000);
  if (!img.ok || img.status != 200 || img.body.size() < 512) {
    // 换 gtimg 的另一个域名再试一次。
    std::string alt = url;
    const std::string from = "https://y.gtimg.cn/";
    if (alt.rfind(from, 0) == 0) {
      alt = "https://y.qq.com/" + alt.substr(from.size());
      img = httpGetUrl(alt, {{"User-Agent", kUa}, {"Referer", kReferer}},
                       12000);
    }
  }
  if (!img.ok || img.status != 200 || img.body.size() < 512) {
    mLastError = "封面下载失败 HTTP " + std::to_string(img.status);
    __android_log_print(ANDROID_LOG_WARN, kTag, "封面失败 %s: %s",
                        track.title.c_str(), mLastError.c_str());
    return false;
  }
  const auto *p = reinterpret_cast<const unsigned char *>(img.body.data());
  const bool jpeg = img.body.size() > 2 && p[0] == 0xFF && p[1] == 0xD8;
  const bool png = img.body.size() > 4 && p[0] == 0x89 && p[1] == 0x50 &&
                   p[2] == 0x4E && p[3] == 0x47;
  if (!jpeg && !png) {
    mLastError = "封面不是图片";
    return false;
  }
  std::FILE *fp = std::fopen(path.c_str(), "wb");
  if (fp == nullptr) {
    return false;
  }
  const std::size_t wrote = std::fwrite(img.body.data(), 1, img.body.size(), fp);
  std::fclose(fp);
  __android_log_print(ANDROID_LOG_INFO, kTag, "封面已保存 %zu 字节 %s", wrote,
                      track.title.c_str());
  return wrote == img.body.size();
}

void QqProvider::accessInfo(const Track &track, long long &startMs,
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

void QqProvider::doExchange(const std::string &jump,
                            const std::string &sig) {
  // ptqrlogin 成功后返回的是 check_sig（uin + ptsigx），没有 code。
  // 不能在这里找 code=，必须走 check_sig 拿 cookie 再换 musickey。
  std::string uinStr;
  {
    const std::size_t p = jump.find("uin=");
    if (p != std::string::npos) {
      const std::size_t e = jump.find('&', p);
      uinStr = jump.substr(p + 4,
                           (e == std::string::npos) ? std::string::npos
                                                    : e - p - 4);
    }
  }
  std::string pSkey;
  std::string pUin;
  std::string skey;
  std::string pt4;
  // 手动跟 check_sig 的 302 链：p_skey 在中间某一跳下发，
  // 自动跟随重定向会把它丢掉，所以这里一跳一跳自己走。
  std::string ckAcc;
  std::string dbg;
  if (!jump.empty()) {
    // s_url 与 u1 一样受白名单约束，必须原样使用服务端返回的值。
    std::string cur = jump;
    // skey 只在 ptlogin2.qq.com 域下发，graph 域只给 p_skey，
    // 而 authorize 认的是 skey。先用同一个 ptsigx 换域打一次。
    {
      std::string alt = jump;
      const std::string gh = "ssl.ptlogin2.graph.qq.com";
      const std::size_t gp = alt.find(gh);
      if (gp != std::string::npos) {
        alt.replace(gp, gh.size(), "ptlogin2.qq.com");
        const HttpResult ra = httpGetUrl(
            alt,
            {{"User-Agent", kUa},
             {"Referer", "https://xui.ptlogin2.qq.com/"},
             {"Cookie", "qrsig=" + sig}},
            12000, false);
        dbg += "altHost url=" + alt + "\n  status=" +
               std::to_string(ra.status) + "\n  loc=" + ra.location +
               "\n  raw=" + ra.rawSetCookie + "\n  ck=" + ra.setCookie +
               "\n  body=" + ra.body.substr(0, 400) + "\n";
        if (!ra.setCookie.empty()) {
          if (!ckAcc.empty()) {
            ckAcc += "; ";
          }
          ckAcc += ra.setCookie;
        }
        __android_log_print(
            ANDROID_LOG_INFO, kTag,
            "check_sig 换域(ptlogin2.qq.com) HTTP %d loc=%.160s CK=%.240s",
            ra.status, ra.location.c_str(), ra.setCookie.c_str());
        if (!ra.location.empty() && ra.location.rfind("http", 0) == 0) {
          cur = ra.location;
        }
      }
    }
    for (int hop = 0; hop < 8 && !cur.empty(); ++hop) {
      std::string ck = "qrsig=" + sig;
      if (!ckAcc.empty()) {
        ck += "; " + ckAcc;
      }
      const HttpResult rh = httpGetUrl(
          cur,
          {{"User-Agent", kUa},
           {"Referer", "https://xui.ptlogin2.qq.com/"},
           {"Cookie", ck}},
          12000, false);
      if (!rh.setCookie.empty()) {
        if (!ckAcc.empty()) {
          ckAcc += "; ";
        }
        ckAcc += rh.setCookie;
      }
      dbg += "hop" + std::to_string(hop + 1) + " url=" + cur +
             "\n  status=" + std::to_string(rh.status) +
             "\n  loc=" + rh.location + "\n  raw=" + rh.rawSetCookie +
             "\n  ck=" + rh.setCookie +
             "\n  body=" + rh.body + "\n";
      __android_log_print(ANDROID_LOG_INFO, kTag,
                          "check_sig 第%d跳 HTTP %d len=%zu loc=%.200s "
                          "CK=%.200s",
                          hop + 1, rh.status, rh.body.size(),
                          rh.location.c_str(), rh.setCookie.c_str());
      if (!rh.location.empty() && rh.location.rfind("http", 0) == 0) {
        cur = rh.location;
        continue;
      }
      break;
    }
    pSkey = cookieValue(ckAcc, "p_skey");
    pUin = cookieValue(ckAcc, "p_uin");
    skey = cookieValue(ckAcc, "skey");
    pt4 = cookieValue(ckAcc, "pt4_token");
    __android_log_print(
        ANDROID_LOG_INFO, kTag,
        "check_sig 汇总 p_skey=%zu p_uin=%.24s skey=%zu pt4=%zu",
        pSkey.size(), pUin.c_str(), skey.size(), pt4.size());
  }
  // 拿 p_skey 回 y.qq.com 自己域换 qm_keyst。
  // p_skey 的域是 .qq.com，y.qq.com 读得到；qm_keyst 由 y.qq.com
  // 服务端下发（它持 client_secret），不在 graph.qq.com 的 check_sig 里。
  if (!pSkey.empty()) {
    const std::string uinCookie =
        "uin=o" + (pUin.rfind("o", 0) == 0 ? pUin.substr(1) : pUin) +
        "; p_uin=o" + (pUin.rfind("o", 0) == 0 ? pUin.substr(1) : pUin) +
        "; p_skey=" + pSkey + "; skey=" + skey + "; pt4_token=" + pt4;
    const char *yurls[3] = {
        "https://y.qq.com/portal/music/music_login.html",
        "https://y.qq.com/",
        "https://c.y.qq.com/naruto/fcgi-bin/fcg_user_login_status.fcg?format=json"};
    for (int yi = 0; yi < 3; ++yi) {
      const HttpResult rh = httpGetUrl(
          yurls[yi],
          {{"User-Agent", kUa},
           {"Referer", "https://y.qq.com/"},
           {"Cookie", uinCookie}},
          12000, false);
      dbg += std::string("yqq") + std::to_string(yi) + " url=" + yurls[yi] +
             "\n  status=" + std::to_string(rh.status) + "\n  loc=" +
             rh.location + "\n  ck=" + rh.setCookie + "\n  body=" +
             rh.body.substr(0, 800) + "\n";
      __android_log_print(ANDROID_LOG_INFO, kTag,
                          "y.qq.com[%d] HTTP %d loc=%.120s CK=%.200s",
                          yi, rh.status, rh.location.c_str(),
                          rh.setCookie.c_str());
      std::string mk = cookieValue(rh.setCookie, "qm_keyst");
      if (mk.empty()) {
        mk = cookieValue(rh.setCookie, "qqmusic_key");
      }
      if (mk.empty()) {
        mk = cookieValue(rh.setCookie, "musickey");
      }
      if (mk.size() > 8) {
        const std::string u =
            (pUin.rfind("o", 0) == 0) ? pUin.substr(1) : pUin;
        const std::string ck = "uin=o" + u + "; qm_keyst=" + mk +
                               "; qqmusic_key=" + mk + "; musickey=" + mk;
        
        { std::lock_guard<std::mutex> g(mMutex); mCookie = ck; mExchangeMsg = "登录成功"; }
        __android_log_print(ANDROID_LOG_INFO, kTag,
                            "QQ cookie 来自 y.qq.com[%d] %zu 字节", yi,
                            ck.size());
        return;
      }
    }
  }
  // 落到 y.qq.com 后若直接下发了 qm_keyst，就不必再换票据。
  {
    std::string direct = cookieValue(ckAcc, "qm_keyst");
    if (direct.empty()) {
      direct = cookieValue(ckAcc, "qqmusic_key");
    }
    if (direct.size() > 8) {
      const std::string t = cookieValue(ckAcc, "p_uin");
      const std::string u = (t.rfind("o", 0) == 0) ? t.substr(1) : t;
      const std::string ck = "uin=o" + u + "; qm_keyst=" + direct +
                             "; qqmusic_key=" + direct + "; musickey=" + direct;
      {
        std::lock_guard<std::mutex> lock(mMutex);
        mCookie = ck;
      }
      
      { std::lock_guard<std::mutex> g(mMutex); mCookie = ck; mExchangeMsg = "登录成功"; }
      __android_log_print(ANDROID_LOG_INFO, kTag,
                          "QQ cookie 来自跳转链 %zu 字节", ck.size());
      return;
    }
  }
  if (pUin.rfind("o", 0) == 0) {
    pUin = pUin.substr(1);
  }
  const std::string uinNum = !pUin.empty() ? pUin : uinStr;
  __android_log_print(ANDROID_LOG_INFO, kTag, "QQ uin=%s", uinNum.c_str());

  // 有些链路在第 2 跳 body 里直接带 code，先捞出来备用。
  auto pickCode = [](const std::string &t) {
    std::size_t p = t.find("code=");
    if (p == std::string::npos) {
      return std::string();
    }
    p += 5;
    std::size_t e = p;
    while (e < t.size() && t[e] != '&' && t[e] != '"' && t[e] != 39 &&
           t[e] != ' ' && t[e] != '<') {
      ++e;
    }
    return t.substr(p, e - p);
  };
  const std::string code = !pickCode(dbg).empty() ? pickCode(dbg) : pickCode(jump);
  const std::string tok = !pSkey.empty() ? pSkey : (!pt4.empty() ? pt4 : skey);
  // QQ 音乐的 g_tk 必须用 p_skey 算 hash33，固定 5381 只在未登录时成立。
  int gtk = 5381;
  for (unsigned char c : tok) {
    gtk += (gtk << 5) + static_cast<int>(c);
  }
  gtk &= 0x7fffffff;

  // 原来这里把 uin / gtk / p_skey / pt4 / ck_link 明文写进
  // /sdcard/Download/qq_debug.txt —— 那是登录凭据，落公共目录等于泄露给
  // 任何有存储权限的应用。已删除，仅保留长度与是否取到 code 的诊断。
  __android_log_print(ANDROID_LOG_INFO, kTag,
                      "QQ 回调解析: body=%zu 字节 code=%s 有token=%d",
                      dbg.size(), code.empty() ? "(空)" : "(有)",
                      tok.empty() ? 0 : 1);

  if (!uinNum.empty()) {
    const std::string comm =
        "{\"g_tk\":" + std::to_string(gtk) +
        ",\"platform\":\"yqq.json\",\"ct\":24,\"cv\":0}";
    struct Variant {
      const char *tag;
      std::string param;
    };
    std::vector<Variant> vs;
    vs.push_back({"tmeLoginType",
                  "{\"uin\":\"" + uinNum + "\",\"token\":\"" + tok +
                      "\",\"tmeLoginType\":\"1\"}"});
    vs.push_back({"uin-token", "{\"uin\":\"" + uinNum + "\",\"token\":\"" + tok +
                                   "\"}"});
    vs.push_back({"uin-skey", "{\"uin\":\"" + uinNum + "\",\"skey\":\"" + tok +
                                  "\"}"});
    if (!code.empty()) {
      vs.push_back({"code", "{\"code\":\"" + code + "\"}"});
    }
    for (const auto &v : vs) {
      const std::string body = "{\"comm\":" + comm +
                               ",\"req_0\":{\"module\":\"music.login.LoginService\","
                               "\"method\":\"Login\",\"param\":" +
                               v.param + "}}";
      const HttpResult r = httpPostUrl(
          "https://u.y.qq.com/cgi-bin/musicu.fcg",
          {{"User-Agent", kUa},
           {"Referer", "https://y.qq.com/"},
           {"Cookie", "uin=o" + uinNum + "; qm_keyst=" + tok + "; p_skey=" +
                          pSkey + "; skey=" + skey}},
          body, "application/json", 12000);
      __android_log_print(ANDROID_LOG_INFO, kTag,
                          "LoginService[%s] HTTP %d CK=%.200s BODY=%.400s",
                          v.tag, r.status, r.setCookie.c_str(), r.body.c_str());
      std::string musik = jsonStr(r.body, "musickey");
      if (musik.empty()) {
        musik = jsonStr(r.body, "qqmusic_key");
      }
      if (musik.empty()) {
        musik = jsonStr(r.body, "musicid");
      }
      if (musik.empty()) {
        musik = jsonStr(r.body, "skey");
      }
      if (!musik.empty() && musik != tok) {
        const std::string ck = "uin=o" + uinNum + "; qm_keyst=" + musik +
                               "; qqmusic_key=" + musik + "; musickey=" + musik;
        
        { std::lock_guard<std::mutex> g(mMutex); mCookie = ck; mExchangeMsg = "登录成功"; }
        __android_log_print(ANDROID_LOG_INFO, kTag,
                            "QQ cookie 已拼好[%s] %zu 字节", v.tag, ck.size());
        return;
      }
    }
  }
  
  {
    std::lock_guard<std::mutex> lock(mMutex);
    mQrSig.clear();
  }
  { std::lock_guard<std::mutex> g(mMutex); mQrSig.clear(); mExchangeMsg = "扫码完成，但换取凭证失败"; }
  return;
}

// ---------- 登录态自检 ----------
// 签发时间在 psrf_musickey_createtime（秒）。按 30 天有效期 + 5 天宽限算兜底到期。
// 说明：30 天是默认值，不是官方承诺；真正的判据是服务端 code。
long long QqProvider::cookieExpireAtMs(const std::string &ck) const {
  const std::string sec = cookieValue(ck, "psrf_musickey_createtime");
  if (sec.empty()) {
    return 0;
  }
  const long long t = std::atoll(sec.c_str());
  if (t <= 0) {
    return 0;
  }
  return t * 1000LL + 35LL * 24 * 3600 * 1000;
}

void QqProvider::requestSessionCheck(bool force) {
  std::string ck;
  {
    std::lock_guard<std::mutex> lock(mMutex);
    ck = mCookie;
  }
  if (ck.empty() || mExchanging.load()) {
    return;
  }
  // exchange 占位，保证同一时刻只有一个校验线程。
  if (mCheckingSession.exchange(true)) {
    return;
  }
  const long long now = wallClockMs();
  const long long last = mSessionCheckedAtMs.load();
  const long long gap = force ? 60LL * 1000 : 20LL * 60 * 1000;
  if (last != 0 && now - last < gap) {
    mCheckingSession.store(false);
    return;
  }
  mSessionCheckedAtMs.store(now);
  std::thread([this]() {
    doSessionCheck();
    mCheckingSession.store(false);
  }).detach();
}

void QqProvider::doSessionCheck() {
  std::string ck;
  long long expireAt = 0;
  {
    std::lock_guard<std::mutex> lock(mMutex);
    ck = mCookie;
    expireAt = mCookieExpireAtMs;
  }
  if (ck.empty()) {
    return;
  }
  // 兜底：签发时间 + 宽限已过，直接判失效。断网时也能退出登录，
  // 免得永远停在「显示已登录、一首也放不出来」。
  const long long now = wallClockMs();
  if (expireAt > 0 && now > expireAt) {
    __android_log_print(ANDROID_LOG_INFO, kTag,
                        "QQ 会话按签发时间已过期，本地判定失效");
    mSessionExpired.store(true);
    return;
  }
  std::string uin = cookieValue(ck, "uin");
  if (!uin.empty() && (uin[0] == 'o' || uin[0] == 'O')) {
    uin = uin.substr(1);
  }
  nlohmann::json payload;
  payload["comm"] = {{"uin", uin}, {"format", "json"}, {"ct", 24}, {"cv", 0}};
  payload["req_0"] = {{"module", "music.UserInfo.userInfoServer"},
                      {"method", "GetLoginUserInfo"},
                      {"param", nlohmann::json::object()}};
  const HttpResult r = httpPostUrl(
      "https://u.y.qq.com/cgi-bin/musicu.fcg",
      {{"User-Agent", kUa}, {"Referer", kReferer}, {"Cookie", ck}},
      payload.dump(), "application/json", 8000);
  // 网络问题不判失效：宁可多显示一次已登录，也不冤枉一次正常登录。
  if (!r.ok || r.status != 200) {
    __android_log_print(ANDROID_LOG_WARN, kTag,
                        "QQ 会话校验网络失败 HTTP %d，本次不判定", r.status);
    return;
  }
  const nlohmann::json root = nlohmann::json::parse(r.body, nullptr, false);
  if (root.is_discarded()) {
    return;
  }
  const nlohmann::json &req = jobj(root, "req_0");
  const long long code = jint(req, "code", -1);
  if (code == 0) {
    __android_log_print(ANDROID_LOG_INFO, kTag, "QQ 会话校验通过 code=0");
    return;
  }
  __android_log_print(ANDROID_LOG_INFO, kTag,
                      "QQ 会话校验失效 code=%lld body=%s", code,
                      r.body.substr(0, 160).c_str());
  mSessionExpired.store(true);
}

void QqProvider::clearCookie() {
  std::lock_guard<std::mutex> lock(mMutex);
  mCookie.clear();
  mCookieExpireAtMs = 0;
  mExchangeMsg.clear();
}

}  // namespace musicmod
