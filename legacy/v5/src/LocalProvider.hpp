#pragma once
#include <mutex>
#include <string>
#include <vector>
#include "MusicTypes.hpp"

namespace musicmod {

// 本地音乐源。
//
// 只做一件事：扫一个玩家自己指定的目录，把里面的音频文件列成曲目。
// 规则：
//   - 支持的扩展名：mp3 / mp4 / m4a / flac / wav / ogg / aac / opus
//   - mp4 只播声音（MediaPlayer 解析 mp4 时自动忽略视频轨，不需要额外处理）
//   - 目录可递归，深度上限 6 层，条目上限 5000 首，避免误指到根目录时卡死
//   - 目录路径由玩家自己填，允许指向外部存储（/storage/emulated/0/...）
//   - 歌词读同目录同名 .lrc
//   - 封面找同目录的 cover / folder / album 图
class LocalProvider : public IMusicProvider {
public:
  std::string name() const override { return "本地"; }
  bool available() override;
  std::vector<Track> tracks() override;
  std::string streamUrl(const Track &track) override { return track.uri; }
  std::string lyric(const Track &track) override;
  bool fetchCover(const Track &track, const std::string &path) override;
  void accessInfo(const Track &track, long long &startMs, long long &endMs,
                  int &fee) override;
  // 本源不需要登录。
  bool loggedIn() const { return false; }

  // 设置目录（不扫描）。
  void setDir(const std::string &dir);
  std::string dir() const;
  // 扫描目录，成功时替换内部曲目列表。目录为空或不存在时返回 false。
  bool scan();
  const std::string &lastError() const { return mLastError; }

  // 扩展名是否受支持（含点，大小写不敏感）。
  static bool isSupported(const std::string &path);

private:
  std::string mDir;
  std::vector<Track> mTracks;
  mutable std::mutex mMutex;
  std::string mLastError;
};

} // namespace musicmod