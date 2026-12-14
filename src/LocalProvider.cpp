#include "LocalProvider.hpp"
#include <android/log.h>
#include <algorithm>
#include <cstdio>
#include <filesystem>
#include <string>
#include <vector>

namespace musicmod {
namespace {

constexpr const char *kTag = "MusicMod.Local";

// 单次扫描的护栏，防止误指到大目录时把工作线程卡死。
constexpr int kMaxDepth = 6;
constexpr std::size_t kMaxFiles = 5000;

std::string lowerExt(const std::string &path) {
  const std::size_t dot = path.find_last_of('.');
  const std::size_t slash = path.find_last_of('/');
  if (dot == std::string::npos) {
    return {};
  }
  if (slash != std::string::npos && dot < slash) {
    return {};
  }
  std::string ext = path.substr(dot);
  for (auto &c : ext) {
    c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
  }
  return ext;
}

// 文件名去掉扩展名，作为曲名。
std::string stemOf(const std::string &path) {
  const std::size_t slash = path.find_last_of('/');
  const std::string name =
      (slash == std::string::npos) ? path : path.substr(slash + 1);
  const std::size_t dot = name.find_last_of('.');
  return (dot == std::string::npos) ? name : name.substr(0, dot);
}

// 从文件名猜歌手与曲名，支持「歌手 - 曲名」写法。
void splitName(const std::string &stem, std::string &title, std::string &artist) {
  const std::size_t dash = stem.find(" - ");
  if (dash == std::string::npos) {
    title = stem;
    artist = "本地";
    return;
  }
  artist = stem.substr(0, dash);
  title = stem.substr(dash + 3);
  if (artist.empty()) {
    artist = "本地";
  }
  if (title.empty()) {
    title = stem;
  }
}

}  // namespace

bool LocalProvider::isSupported(const std::string &path) {
  const std::string ext = lowerExt(path);
  static const char *kOk[] = {".mp3", ".mp4", ".m4a", ".flac",
                              ".wav", ".ogg", ".aac", ".opus"};
  for (const char *e : kOk) {
    if (ext == e) {
      return true;
    }
  }
  return false;
}

void LocalProvider::setDir(const std::string &dir) {
  std::lock_guard<std::mutex> lock(mMutex);
  mDir = dir;
}

std::string LocalProvider::dir() const {
  std::lock_guard<std::mutex> lock(mMutex);
  return mDir;
}

std::vector<Track> LocalProvider::tracks() {
  std::lock_guard<std::mutex> lock(mMutex);
  return mTracks;
}

bool LocalProvider::available() {
  std::string dir;
  {
    std::lock_guard<std::mutex> lock(mMutex);
    dir = mDir;
  }
  if (dir.empty()) {
    return false;
  }
  std::error_code ec;
  return std::filesystem::is_directory(dir, ec);
}

bool LocalProvider::scan() {
  std::string dir;
  {
    std::lock_guard<std::mutex> lock(mMutex);
    dir = mDir;
  }
  if (dir.empty()) {
    mLastError = "还没有设置目录";
    __android_log_print(ANDROID_LOG_WARN, kTag, "扫描失败: %s",
                        mLastError.c_str());
    return false;
  }
  std::error_code ec;
  if (!std::filesystem::is_directory(dir, ec)) {
    mLastError = "目录不存在或不可读: " + dir;
    __android_log_print(ANDROID_LOG_WARN, kTag, "扫描失败: %s",
                        mLastError.c_str());
    return false;
  }

  std::vector<Track> out;
  std::size_t skipped = 0;
  std::filesystem::recursive_directory_iterator it(
      dir, std::filesystem::directory_options::skip_permission_denied, ec);
  std::filesystem::recursive_directory_iterator end;
  while (it != end) {
    if (ec) {
      ec.clear();
      it.increment(ec);
      continue;
    }
    if (out.size() >= kMaxFiles) {
      __android_log_print(ANDROID_LOG_WARN, kTag,
                          "扫描到 %zu 首上限，剩余不再读取", out.size());
      break;
    }
    // 深度裁剪：太深的子目录直接不递归进去。
    std::error_code dec;
    if (it.depth() >= kMaxDepth && it->is_directory(dec)) {
      it.disable_recursion_pending();
    }
    std::error_code fec;
    if (it->is_regular_file(fec)) {
      const std::string path = it->path().string();
      if (isSupported(path)) {
        Track t;
        t.id = path;
        t.uri = path;
        t.source = "local";
        t.durationMs = 0;  // 时长由播放器 prepared 之后回填
        std::string title;
        std::string artist;
        splitName(stemOf(path), title, artist);
        t.title = title;
        t.artist = artist;
        t.fee = 0;
        out.push_back(t);
      } else {
        skipped++;
      }
    }
    it.increment(ec);
  }

  // 按曲名排序，让列表稳定：同一次扫描顺序固定，不同次也一致。
  std::sort(out.begin(), out.end(), [](const Track &a, const Track &b) {
    if (a.title != b.title) {
      return a.title < b.title;
    }
    return a.id < b.id;
  });

  {
    std::lock_guard<std::mutex> lock(mMutex);
    mTracks = out;
  }
  __android_log_print(ANDROID_LOG_INFO, kTag,
                      "扫描 %s -> %zu 首（跳过 %zu 个非音频）", dir.c_str(),
                      out.size(), skipped);
  if (out.empty()) {
    mLastError = "目录里没有可播放的音频文件";
    return false;
  }
  mLastError.clear();
  return true;
}

std::string LocalProvider::lyric(const Track &track) {
  const std::size_t dot = track.id.find_last_of('.');
  if (dot == std::string::npos) {
    return {};
  }
  const std::string base = track.id.substr(0, dot);
  for (const char *ext : {".lrc", ".LRC", ".txt"}) {
    const std::string path = base + ext;
    FILE *fp = std::fopen(path.c_str(), "rb");
    if (fp == nullptr) {
      continue;
    }
    std::string text;
    char buf[4096];
    std::size_t n = 0;
    while ((n = std::fread(buf, 1, sizeof(buf), fp)) > 0) {
      text.append(buf, n);
    }
    std::fclose(fp);
    if (text.empty()) {
      continue;
    }
    // UTF-8 BOM 去掉，否则第一行的时间标签解析不到。
    if (text.size() >= 3 && static_cast<unsigned char>(text[0]) == 0xEF &&
        static_cast<unsigned char>(text[1]) == 0xBB &&
        static_cast<unsigned char>(text[2]) == 0xBF) {
      text.erase(0, 3);
    }
    return text;
  }
  return {};
}

bool LocalProvider::fetchCover(const Track &track, const std::string &path) {
  // 同目录下找常见封面名，找不到就交给上层退避，不联网。
  const std::size_t slash = track.id.find_last_of('/');
  if (slash == std::string::npos) {
    return false;
  }
  const std::string dir = track.id.substr(0, slash);
  for (const char *name : {"cover.jpg", "cover.png", "folder.jpg", "folder.png",
                           "album.jpg", "album.png", "Cover.jpg"}) {
    const std::string src = dir + "/" + name;
    FILE *in = std::fopen(src.c_str(), "rb");
    if (in == nullptr) {
      continue;
    }
    FILE *out = std::fopen(path.c_str(), "wb");
    if (out == nullptr) {
      std::fclose(in);
      return false;
    }
    char buf[8192];
    std::size_t n = 0;
    std::size_t total = 0;
    while ((n = std::fread(buf, 1, sizeof(buf), in)) > 0) {
      std::fwrite(buf, 1, n, out);
      total += n;
    }
    std::fclose(in);
    std::fclose(out);
    if (total > 512) {
      __android_log_print(ANDROID_LOG_INFO, kTag, "封面用同目录 %s (%zu 字节)",
                          name, total);
      return true;
    }
    std::remove(path.c_str());
  }
  return false;
}

void LocalProvider::accessInfo(const Track &track, long long &startMs,
                               long long &endMs, int &fee) {
  // 本地文件没有版权限制，整首可听。
  startMs = 0;
  endMs = 0;
  fee = 0;
  (void)track;
}

}  // namespace musicmod