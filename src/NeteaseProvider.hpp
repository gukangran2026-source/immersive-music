#pragma once

#include "MusicTypes.hpp"

#include <mutex>
#include <string>
#include <vector>

namespace musicmod {

// 网易云音乐 Provider（weapi 通道，无需客户端 SDK）。
//
// 协议要点（三段）：
//   1) text = JSON 参数
//   2) params1 = AES-128-CBC(text, key=nonce, iv=iv)
//      params  = AES-128-CBC(params1, key=secretKey, iv=iv)
//   3) encSecKey = RSA(secretKey 逆序, pubKey, modulus)，十六进制大写
// 其中 nonce / iv / pubKey / modulus 都是 web 端固定的公开常量。
//
// 登录态：未登录也能搜索与取试听地址；要收藏/听高码率需带 cookie。
class NeteaseProvider : public IMusicProvider {
public:
  std::string name() const override { return "netease"; }
  bool available() override;
  std::vector<Track> tracks() override;

  // 关键词搜索，成功填 mTracks。
  bool search(const std::string &keyword, int limit = 30);
  // 热歌榜（榜单 id 3778678），匿名可用，填 mTracks。
  bool loadRanking();
  // 每日推荐：GET /api/v3/discovery/recommend/songs（匿名可用，32 首）。
  bool loadDailyRecommend();
  // 可听区间查询（覆盖基类）：返回上一次 streamUrl 解析出的试听段。
  void accessInfo(const Track &track, long long &startMs, long long &endMs,
                  int &fee) override;
  // 漫游：GET /api/v1/radio/get 每次 1 首，循环取到 want 条并去重。
  bool loadRadio(int want);

  std::string streamUrl(const Track &track) override;
  std::string lyric(const Track &track) override;
  bool fetchCover(const Track &track, const std::string &path) override;
  // 按曲目 id 反查封面地址。coverPath 为空时的兜底。
  std::string fetchPicUrlById(const std::string &id);

  // ---- 收藏 / 歌单 ----
  // 拉当前账号的歌单列表，成功时填 playlists()。
  bool loadPlaylists();
  const std::vector<PlaylistInfo> &playlists() const { return mPlaylists; }
  // 按歌单 id 拉曲目，成功时替换 tracks()。
  bool loadPlaylistTracks(const std::string &id);
  // 「我喜欢的音乐」：从歌单列表里找 specialType==5 那张，拉它的曲目。
  bool loadFavorites();
  // 当前账号「我喜欢的音乐」的歌单 id，没有时返回空串。
  std::string favoritesListId();

  const std::string &lastError() const { return mLastError; }
  // 会做同名去重：服务端多次 Set-Cookie 会把同一个名字重复塞进来，
  // 累积几十段之后请求头变得极长，个别接口会直接拒绝。
  void setCookie(const std::string &cookie);
  // 用真实接口确认 cookie 是否还有效（/api/user/playlist 匿名返回 301）。
  bool checkLogin();
  bool loggedIn() const { return !mCookie.empty(); }

  // 扫码登录：拿 unikey 并给出二维码内容。
  bool requestQrLogin(std::string &qrContent);
  // 轮询扫码状态。返回服务端 code：800/801/802/803，-1 表示网络或解析失败。
  // 803 时把 cookie 回填到 outCookie 并自动 setCookie。
  int pollQrLogin(std::string &outCookie, std::string &msg);
  const std::string &qrKey() const { return mQrKey; }

  // 自检：把一组固定输入跑一遍加密，返回 encSecKey 长度与 params 长度，
  // 用来在没有网络时确认 AES/RSA 链路是否正常。
  std::string selfTest();

private:
  // 组装 weapi 表单体：params=...&encSecKey=...
  std::string buildWeapiBody(const std::string &json);
  // POST 到 https://music.163.com/weapi<path>，返回响应体。
  bool weapiPost(const std::string &apiPath, const std::string &json,
                 std::string &outBody);

  std::mutex mMutex;
  std::vector<Track> mTracks;
  std::vector<PlaylistInfo> mPlaylists;
  std::string mFavListId;
  std::string mLastError;
  std::string mCookie;
  std::string mQrKey;
  // 上一次 streamUrl 解析出的权限信息（按曲目 id 匹配，避免串到别的歌）。
  long long mTrialStartMs{0};
  long long mTrialEndMs{0};
  int mTrialFee{0};
  std::string mTrialId;
};

} // namespace musicmod