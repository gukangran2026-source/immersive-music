#pragma once
#include <atomic>
#include <map>
#include <mutex>
#include <string>
#include <vector>
#include "MusicTypes.hpp"

namespace musicmod {

// QQ 音乐（未登录可用部分）。
//
// 实测（2026-12-08）：
//   榜单  https://c.y.qq.com/v8/fcg-bin/fcg_v8_toplist_cp.fcg
//         ?topid=4&format=json&page=detail&type=top&song_begin=0&song_num=30
//         → 200，songlist[].data 含 songmid/songname/singer/albummid/interval/
//           pay.payplay/preview.trybegin,tryend
//   歌词  https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg
//         ?songmid=&format=json&nobase64=1&g_tk=5381
//         → 200，lyric 字段是标准 LRC（nobase64 时明文）
//   封面  https://y.gtimg.cn/music/photo_new/T002R300x300M000<albummid>.jpg
//   搜索  smartbox_new 只回 4 条且无 albummid；
//         client_search_cp 目前稳定 500，不可用。
//   播放  vkey.GetVkeyServer 未登录 purl 恒为空 —— 必须登录。
//
// 因此本 Provider 现在能：拉榜单、取歌词、取封面、展示列表；
// 不能：搜索（接口 500）、播放（需要 QQ 登录）。
// 登录（QQ 互联扫码 → 换 QQ 音乐 cookie）在下一步接入。
class QqProvider : public IMusicProvider {
public:
  std::string name() const override { return "qq"; }
  bool available() override;
  std::vector<Track> tracks() override;
  std::string streamUrl(const Track &track) override;
  std::string lyric(const Track &track) override;
  bool fetchCover(const Track &track, const std::string &path) override;
  void accessInfo(const Track &track, long long &startMs, long long &endMs,
                  int &fee) override;

  // 榜单。实测可用 topid：4=流行指数，26=热歌，27=新歌，62=飙升。
  bool loadRanking(int topId = 4, int limit = 30);
  // 关键词搜索：先试 client_search_cp，失败退回 smartbox（条数少）。
  bool search(const std::string &keyword, int limit = 30);

  // ---- QQ 扫码登录 ----
  // 拉二维码并落盘（PNG），成功返回 true。qrPath 为图片绝对路径。
  bool requestQrLogin(std::string &qrPath, std::string &err);
  // 轮询扫码状态。返回：
  //   66 未扫码 / 67 已扫码待确认 / 65 已失效 / 0 成功（此时 cookie 已写入）
  //  -1 网络或解析失败
  int pollQrLogin(std::string &outCookie, std::string &msg);
  // 本次二维码是否已失效（需要重新拉）
  bool qrExpired() const { return mQrExpired; }
  const std::string &qrSig() const { return mQrSig; }

  const std::string &lastError() const { return mLastError; }
  // 未登录：恒为 false。登录接入后改为按 cookie 判断。
  bool loggedIn() const {
    std::lock_guard<std::mutex> lock(mMutex);
    return !mCookie.empty();
  }
  // 扫码成功后换票据的进度文案（由独立线程写，主线程读）。
  std::string exchangeMsg() const {
    std::lock_guard<std::mutex> lock(mMutex);
    return mExchangeMsg;
  }
  bool exchanging() const { return mExchanging.load(); }
  // 当前 cookie（换票据线程写入后供主线程落盘）
  std::string cookie() const {
    std::lock_guard<std::mutex> lock(mMutex);
    return mCookie;
  }
  void setCookie(const std::string &ck);

  // ---- 登录态自检（过期自动退出登录）----
  // 非阻塞：满足条件时起一个后台线程校验一次，立即返回。
  // force=true 时限频从 20 分钟降到 60 秒（播放取流失败时用）。
  void requestSessionCheck(bool force = false);
  // 主线程取走「会话已失效」标志，取走即清零。
  bool takeSessionExpired() { return mSessionExpired.exchange(false); }
  // 清空登录态（cookie + 过期时间），不动已加载的列表。
  void clearCookie();

private:
  struct Access {
    long long startMs{0};
    long long endMs{0};
    int fee{0};
    bool valid{false};
  };
  // 取 vkey。返回 purl（可能为空）。
  std::string fetchVkey(const std::string &songMid, const std::string &guid);
  Track makeTrack(const std::string &songMid, const std::string &title,
                  const std::string &artist, long long durationMs,
                  const std::string &albumMid, int payPlay,
                  long long tryBeginMs, long long tryEndMs);

  mutable std::mutex mMutex;
  std::vector<Track> mTracks;
  std::map<std::string, Access> mAccess;
  std::string mLastError;
  std::string mCookie;
  // QQ 扫码登录状态
  std::string mQrSig;      // ptqrshow 的 Set-Cookie: qrsig
  std::string mQrToken;    // hash33(qrsig)
  bool mQrExpired{false};
  long long mQrAtMs{0};
  // 换票据独立线程：它跑十几个 HTTP 请求，绝不能占轮询线程。
  std::atomic<bool> mExchanging{false};
  std::string mExchangeMsg;
  // 登录态自检：校验中标志、上次校验时刻、失效标志、本地兜底到期时间
  std::atomic<bool> mCheckingSession{false};
  std::atomic<long long> mSessionCheckedAtMs{0};
  std::atomic<bool> mSessionExpired{false};
  long long mCookieExpireAtMs{0};
  // 后台线程入口：真正发请求判登录态。
  void doSessionCheck();
  // 从 cookie 里的 psrf_musickey_createtime 推算本地兜底到期时间（ms）。
  long long cookieExpireAtMs(const std::string &ck) const;
  // 扫码成功后的换票据全过程（在独立线程里执行）。
  void doExchange(const std::string &jump, const std::string &sig);
};

} // namespace musicmod