#pragma once

#include <jni.h>

#include <chrono>
#include <map>
#include <string>
#include <vector>

#include "AudioPlayer.hpp"
#include "MusicTypes.hpp"

namespace musicmod {

// 播放队列与状态机。上层只需要给它一个音源和曲目列表，
// 它负责解析地址、串起播放、自动接续下一首。
class AudioEngine {
public:
    // 播放模式：顺序、随机、单曲循环。
  enum class PlayMode { Sequential, Shuffle, RepeatOne };

  explicit AudioEngine(JavaVM *vm) : mPlayer(vm) {}

  void setProvider(IMusicProvider *provider) { mProvider = provider; }
  // 按音源登记解析器：全局队列混装多源时按 Track.source 分流。
  void setProviderFor(const std::string &source, IMusicProvider *provider) {
    if (source.empty() || provider == nullptr) {
      return;
    }
    mProviders[source] = provider;
  }
  // 这条曲目该由谁解析。歌词、封面、流地址三处共用这一个判断，
  // 避免三个地方各写一套回落逻辑，出现「声音是一个源、封面是另一个源」。
  IMusicProvider *providerFor(const std::string &source) const {
    if (!source.empty()) {
      const auto it = mProviders.find(source);
      if (it != mProviders.end() && it->second != nullptr) {
        return it->second;
      }
    }
    return mProvider;
  }

  bool loadQueue();
  // 直接替换播放队列，不触发播放；用于切菜单时只换列表。
  void setQueue(const std::vector<Track> &tracks) {
    mTracks = tracks;
    mIndex = 0;
    mHasPendingQueue = false;
    ++mQueueVersion;
  }
  // 队列内容版本号：任何改写 mTracks 的操作都要 ++。
  // 界面靠它判断「要不要重建标题缓存」，避免每帧全队列比对。
  unsigned long long queueVersion() const { return mQueueVersion; }
  // 切歌单但保持当前歌曲继续播放；下一首从新歌单接续。
  void setQueueKeepCurrent(const std::vector<Track> &tracks,
                           const std::string &currentId);
  // 追加曲目并去重，返回追加前的队列长度。
  std::size_t appendQueue(const std::vector<Track> &tracks);
  // 把一首歌插到「当前播放的下一首」，当前正在播的曲目不受影响。
  // 队列为空时直接作为唯一曲目。
  bool insertNext(const Track &track);
  bool takeNeedMore() {
    const bool value = mNeedMore;
    mNeedMore = false;
    return value;
  }
  const std::vector<Track> &tracks() const { return mTracks; }
  bool playIndex(std::size_t index);
  // 从 start 开始按 step 方向找第一首能拿到地址的曲目。
  // step=1 下一首，step=-1 上一首。整圈都不可播时返回 false 且不改状态。
  bool playNextPlayable(std::size_t start, int step);
  // 把当前曲目准备好但保持暂停，供“记住暂停状态”启动时使用。
  bool playIndexPaused(std::size_t index);
  void setVolume(float volume);
  void togglePause();
  void next();
  void previous();
  // 播放模式。cyclePlayMode() 按 顺序→随机→单曲循环→顺序 轮转。
  PlayMode playMode() const { return mPlayMode; }
  void setPlayMode(PlayMode mode);
  void cyclePlayMode();
  const char *playModeName() const;
  // 自动接续（一首播完）。与手动 next() 的区别只有单曲循环：
  // 自动接续时单曲循环要回到本曲，手动 next() 仍然切下一首。
  void advanceAuto();
  // 换歌单或大幅调整队列时重置随机历史。
  void resetShuffleHistory();
  void stop();
  // 跳到指定毫秒位置。
  void seek(long long positionMs);

  long long positionMs() const;
  long long durationMs() const;

  // 供界面读取队列信息。
  std::size_t trackCount() const { return mTracks.size(); }
  std::size_t currentIndex() const { return mIndex; }
  const Track *trackAt(std::size_t index) const {
    if (index >= mTracks.size()) {
      return nullptr;
    }
    return &mTracks[index];
  }

  // 由工作线程周期调用，负责检测播放结束并自动接续。
  void tick();

  // 播放进度持久化：记住上次是哪首、播到第几毫秒。
  void setStatePath(const std::string &path) { mStatePath = path; }
  // 本地缓存目录。CDN 抖动导致直连 prepare 超时时，
  // 会把整段音频取到这里再用本地文件播放。
  void setCacheDir(const std::string &dir) { mCacheDir = dir; }
  void saveProgress();
  bool loadProgress(std::size_t &index, long long &positionMs,
                    bool *paused = nullptr) const;
  // 续播时先登记目标位置，等真正开始播放后再跳转。
  void prepareResume(long long positionMs) { mPendingSeekMs = positionMs; }

  bool playing() const { return mPlaying; }
  bool paused() const { return mPaused; }
  std::string statusLine() const;
  // 最近一次播放失败原因，读取后清空。
  // 只读查看：切歌失败时 main 需要把原因报给玩家，但不能把它从队列里取走。
  const std::string &lastError() const { return mError; }
  std::string takeError() {
    std::string value = mError;
    mError.clear();
    return value;
  }
  // 形如 "播放中 01:23 / 03:45"，用于界面第三行。
  std::string progressText() const;
  const Track *currentTrack() const;

private:
  std::string resolveUri(const Track &track);
  // 把整段音频下载到 mCacheDir，成功返回本地路径，失败返回空串。
  // 只在直连超时后调用。
  std::string prefetchToLocal(const std::string &uri);
  // 首曲常在世界刚加载时因服务或网络未就绪而失败，
  // 直接跳过会表现为“第一首永远播不了”。改为同曲延时重试。
  void scheduleRetry();

  IMusicProvider *mProvider{nullptr};
  std::map<std::string, IMusicProvider *> mProviders;
  AudioPlayer mPlayer;
  std::vector<Track> mTracks;
  unsigned long long mQueueVersion{1};
  std::vector<Track> mPendingTracks;
  bool mHasPendingQueue{false};
  bool mNeedMore{false};
  std::size_t mIndex{0};
  bool mPlaying{false};
  bool mPaused{false};
  bool mResumePaused{false};
  float mVolume{0.7f};
  // 已发起异步准备但还没真正开始播放。
  bool mPendingStart{false};
  // 同一曲目的剩余重试次数。
  int mRetryLeft{2};
  bool mPendingRetry{false};
  long long mRetryAtMs{0};
  std::string mStatePath;
  // 本地预取缓存目录与「本曲下一轮改走本地」的降级标志。
  std::string mCacheDir;
  bool mWantLocal{false};
  std::string mError;
  long long mPendingSeekMs{0};
  long long mLastSaveMs{0};
  std::chrono::steady_clock::time_point mPrepareDeadline;
  int mSilentTicks{0};
  // 「位置不动」的宽容计数。缓冲抖一下不算播完，
  // 连续 40 拍（约 6.4 秒）位置完全不动才判定卡死。
  int mStallTicks{0};
  // 播放模式，默认顺序播放。
  PlayMode mPlayMode{PlayMode::Sequential};
  // 随机模式用：已经播过的曲目下标。全部播完后清空重来，
  // 避免纯随机在几十首里反复撞同几首。
  std::vector<bool> mShuffleUsed;
  // 随机顺序表：生成一次后按表走，这样「上一首」也能正确回溯。
  std::vector<std::size_t> mShuffleOrder;
  std::size_t mShufflePos{0};
};

} // namespace musicmod