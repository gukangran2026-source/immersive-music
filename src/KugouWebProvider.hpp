#pragma once
#include <map>
#include <mutex>
#include <string>
#include <vector>
#include "MusicTypes.hpp"

namespace musicmod {

// 酷狗音乐（非概念版）的独立实现。
//
// 与 KugouProvider 的区别：KugouProvider 是「酷狗概念版」，靠 dlopen 一个
// 本地服务库 libkugou_server.so 再打 127.0.0.1 回环 HTTP；本类全程走
// m 站公开 web 接口，不加载任何 so、不需要登录、不需要签名。
// 两个源的数据、账号、收藏、设置全部互不相通。
//
// 接口清单（2026-12 实测，均为免鉴权）：
//   搜索      https://mobiles.kugou.com/api/v3/search/song
//   榜单      https://mobiles.kugou.com/api/v3/rank/song
//   曲目信息  https://m.kugou.com/app/i/getSongInfo.php?cmd=playInfo&hash=
//   歌词搜索  https://krcs.kugou.com/search
//   歌词下载  https://lyrics.kugou.com/download        （content 为 base64）
//   封面      https://imge.kugou.com/stdmusic/{size}/...
//
// 曲目可播性只由接口自身决定：url 非空即可播；url 为空且 error 为
// 「需要付费」时，用 climax_info 的副歌起止当试听区间。
class KugouWebProvider : public IMusicProvider {
public:
  std::string name() const override { return "酷狗音乐"; }
  bool available() override;
  std::vector<Track> tracks() override;
  std::string streamUrl(const Track &track) override;
  std::string lyric(const Track &track) override;
  bool fetchCover(const Track &track, const std::string &path) override;
  void accessInfo(const Track &track, long long &startMs, long long &endMs,
                  int &fee) override;

  // 关键词搜索，成功时替换内部曲目列表。
  bool search(const std::string &keyword, int limit = 30);
  // 榜单。实测可用 rankid：8888(TOP500, total 500)、
  // 23784(热歌, 570)、24971(新歌, 100)、6666(100)。
  // limit：一次取多少条。酷狗榜单接口实测 total 可达 570，
  // 一次取 100 能覆盖一屏并留出滚动余量（原来写死 30 没有依据）。
  bool loadRank(int rankId, int limit = 100);
  // 默认首页：热歌榜。
  bool loadDefault(int limit = 100) { return loadRank(23784, limit); }
  // 推荐：从歌单广场取几个热门歌单，各抽一批去重后凑 want 首。
  // 「每日推荐 / 猜你喜欢」两个官方接口都要签名（Access Deny），
  // 所以推荐用歌单广场这条路，数据是真的，不是占位。
  bool loadRecommend(int want = 100);
  // 歌单广场：把广场里每个歌单抽 perPlaylist 首拼成一个列表。
  bool loadPlaylistSquare(int perPlaylist = 12, int maxPlaylists = 30);
  // 按歌单 specialid 取曲目。
  bool loadSpecialTracks(const std::string &specialId, int limit = 100);

  // 播放回退：web 接口拿不到直链（付费曲 / VIP）时，交给同一个酷狗账号的
  // 服务库去取。列表仍由 web 提供，只是播放通道兜底。
  void setFallbackProvider(IMusicProvider *fallback) {
    mFallback = fallback;
  }

  const std::string &lastError() const { return mLastError; }
  // 本源不需要登录；保留这个接口让上层判断逻辑统一。
  bool loggedIn() const { return false; }

private:
  // 一首歌在当前身份下的可听区间。
  struct Access {
    long long startMs{0};   // 0 表示从曲首开始
    long long endMs{0};     // 0 表示到曲尾
    int fee{0};             // 0 免费 / 1 付费
    bool valid{false};
  };

  // 取曲目直链。成功时 outUrl 非空，并把权限写进 acc。
  bool fetchSongInfo(const std::string &hash, std::string &outUrl,
                     std::string &outError, Access &acc);
  // krcs 搜索 → lyrics 下载 → base64 解码成 LRC 文本。
  std::string lyricFromKrcs(const std::string &hash, const std::string &title,
                            const std::string &artist);
  // 把一条搜索结果/榜单条目转成 Track。
  Track makeTrack(const std::string &hash, const std::string &title,
                  const std::string &artist, long long durationMs,
                  const std::string &albumId, const std::string &audioId,
                  int payType);

  mutable std::mutex mMutex;
  std::vector<Track> mTracks;
  std::map<std::string, Access> mAccess;  // hash -> 可听区间
  // hash -> 封面模板（含 {size}）。搜索结果里带，榜单里也带，
  // 但 Track 结构没有多余字段放它，所以单独存一张表。
  std::map<std::string, std::string> mCoverTpl;
  // 播放兜底（酷狗服务库，同一账号）。
  IMusicProvider *mFallback{nullptr};
  std::string mLastError;
};

} // namespace musicmod