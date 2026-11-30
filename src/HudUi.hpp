#pragma once

#include <atomic>
#include <functional>
#include <mutex>
#include <set>
#include <string>
#include <thread>
#include <unordered_map>
#include <vector>

#include "MusicTypes.hpp"

namespace musicmod {

class AudioEngine;

// 游戏内音乐面板，两种形态：
// Mini 是贴在角落的小条，Expanded 是占约四分之一屏的大面板。
// 图形全部用宿主提供的矩形与线段自己画，不依赖字体里的符号。
class HudUi {
public:
  // 真实屏幕像素：把系统触摸坐标换算到宿主绘制面坐标系。
  void setRealScreen(float w, float h);
  ~HudUi();
  void setEngine(AudioEngine *engine);
  void setSearchHandler(std::function<void(const std::string &)> handler);
  // 收藏切换回调。参数是当前曲目的 hash；由 main 去调酷狗接口。
  // 走回调而不是在 HudUi 里直接调 KugouProvider：
  // HudUi 只认引擎，不认具体音源，这条边界不能破。
  void setFavoriteToggleHandler(std::function<void(const std::string &)> handler);
  // 收藏结果回填：成功与否、是否已收藏、提示文字。
  void setFavoriteState(bool favorited, const std::string &trackId);
  // 取出一次「查询收藏状态」请求，返回要查的 hash，空表示没有请求。
  std::string takeFavoriteQuery();
  // 取出一次「重新拉收藏列表」请求。非 0 表示要拉。
  int takeFavoriteListRequest() { return mFavoriteListRequest.exchange(0); }
  // 歌单列表滑到底时的「加载下一批」请求。
  int takeMoreTracksRequest() { return mMoreTracksRequest.exchange(0); }
  void setNoMoreTracks(bool v) {
    std::lock_guard<std::mutex> lock(mMutex);
    mNoMoreTracks = v;
    if (!v) {
      mMoreTracksAtMs = 0;
    }
  }
  // 填入收藏页第一层的歌单列表（由 main 调用）。
  void setFavoritePlaylists(const std::vector<PlaylistInfo> &list);
  // 取出一次「打开某个歌单」的请求，返回 listid，空表示没有。
  std::string takeOpenPlaylistRequest();
  // 进入某个歌单的第二层（main 拉到曲目后调用，同时把曲目塞进列表）。
  void enterFavoritePlaylist(const std::string &id, const std::string &name);
  // 退回歌单列表（第一层）。
  void exitFavoritePlaylist();
  // 已持锁版本：调用方必须已持有 mMutex（触摸路径专用）。
  void exitFavoritePlaylistLocked();
  // ---- 搜索分类 ----
  void setSearchAlbums(const std::vector<AlbumInfo> &list);
  void setSearchArtists(const std::vector<ArtistInfo> &list);
  int searchKind() const { return mSearchKind; }
  // ---- 歌手主页 ----
  // 进入歌手页（main 拉到资料后调用，同时把歌曲塞进列表）。
  void enterArtist(const ArtistInfo &artist);
  // 退出歌手页。
  void exitArtist();
  // 已持锁版本：调用方必须已持有 mMutex（触摸路径专用）。
  void exitArtistLocked();
  bool inArtistView() const { return mArtistView != 0; }
  void setArtistAlbums(const std::vector<AlbumInfo> &list);
  // 取出一次歌手页加载请求：1=歌曲 2=专辑，0=无。
  int takeArtistLoadRequest() { return mArtistLoadRequest.exchange(0); }
  // 取出一次「打开专辑」请求。
  std::string takeOpenAlbumRequest();
  // main 成功拉到专辑歌曲后调用，把界面切到「专辑歌曲」这一层。
  // 只有成功才切：失败了停在原列表，不会出现空白层。
  void enterAlbumView();
  // 从专辑歌曲返回上一层（歌手页专辑列表 或 搜索专辑列表）。
  void exitAlbumView();
  // 取走「下一首播放」请求的行号；-1 表示没有请求。
  int takePendingPlayNext();
  // 行内收藏：取走一次请求的行号；-1 表示没有请求。
  int takePendingFavTrack() { return mPendingFavTrack.exchange(-1); }
  // main 拉完「我的收藏」后把歌曲 id 集合灌进来，绘制侧据此画实心/空心。
  void setFavoriteIds(const std::set<std::string> &ids);
  // 单条收藏状态变更：main 收藏/取消成功之后回填。
  void setTrackFavoritedById(const std::string &id, bool favorited);
  // 某首歌是否已收藏（带锁，供 main 判断该加还是该删）。
  bool isTrackFavorited(const std::string &id);
  // 绘制用：某一行是否已收藏。调用方已持界面锁，这里不再加锁。
  bool rowFavoritedLocked(std::size_t index) const;
  // 播放队列侧栏：0=关 1=开。点大面板的三条杠按钮切换。
  void toggleQueueView();
  bool queueView() const { return mQueueView == 1; }
  // main 把引擎队列同步进来（切换视图时拉一次）。
  void setQueueTracks(const std::vector<Track> &tracks);
  // 取走同步请求；非 0 表示 main 需要调一次 setQueueTracks。
  int takeQueueSyncRequest();
  // 当前列表对应的曲目数据。队列视图下是队列，否则是浏览列表。
  // main 取「下一首播放」的目标时要用它，否则会取错列表。
  const std::vector<Track> &activeTracks() const {
    return (mQueueView == 1) ? mQueueTracks : mShownTracks;
  }

  // 把视图归位成「正在看歌曲列表」。
  // 插队后列表会同步成播放队列，此时必须确保绘制分支也走歌曲行，
  // 否则会出现「页头写着专辑、画的却是专辑卡片、数据却是歌曲」的错乱。
  void showPlayQueue();
  // 待加载的歌手 id（不消费，只读）。
  const std::string &pendingArtistId() const { return mPendingArtistId; }
  // 是否还需要拉歌手资料：名字为空或头像为空时算需要。
  bool needArtistDetail() const {
    return mArtistInfo.name.empty() || mArtistInfo.avatar.empty();
  }
  // 资料拉回来后回填（只更新名字/头像/计数，不动 id）。
  void updateArtistInfo(const ArtistInfo &info);
  bool artistSortByTime() const { return mArtistSortByTime; }
  // 开关当前曲目的收藏。内部走 mFavoriteToggleHandler，联网在锁外。
  void toggleFavoriteOnCurrent();
  bool currentFavorited() const { return mTrackFavorited; }
  void setLoginHandler(std::function<void()> handler);
  void setLoginSendHandler(std::function<void()> handler);
  void setLoginSubmitHandler(std::function<void()> handler);
  // 宿主暂停菜单/设置状态，由 main 通过 JNI 提供。
  void setPauseChecker(std::function<bool()> checker);
  void setMenuChecker(std::function<bool()> checker);
  // 供外部读取登录输入内容。
  std::string loginPhone();
  std::string loginCode();
  // 供外部（工作线程）推送提示文字。
  void notify(const std::string &text, long long durationMs) {
    setNotice(text, durationMs);
  }
  // 面板与圆球位置持久化：路径由外部给出，通常在模组数据目录下。
  void setStatePath(const std::string &path);
  // 设定本模组在宿主里的 lifecycle mod 名（= 模组目录名）。
  // 宿主校验 registerModule 时要求 info.modId 与「owining lifecycle mod」
  // 完全一致，而这个名字就是 mods/ 下的**目录名**，不是 manifest 的 name。
  // 目录名各实例并不统一（例如 MusicMod / 沉浸播放 并存），
  // 所以不能在代码里写死，必须由调用方把真实目录名传进来。
  void setModId(const std::string &id) { mModId = id; }
  void loadState();
  void saveState();
  void setTabHandler(std::function<void(int tab)> handler);
  bool install();
  void uninstall();

  void refresh(bool syncEngine);
  void processPending(AudioEngine &engine);

  void applyConfig(const std::string &key, const std::string &value,
                   bool immediate = false);
  bool autoPlayEnabled();
  bool uploadCover(const std::vector<unsigned char> &rgba, int width, int height);
  bool uploadCoverFrames(
      const std::vector<std::vector<unsigned char>> &frames, int width,
      int height);
  const std::string &coverId() const;
  void setLyric(const std::string &trackId, const std::string &text);
  void clearCover();
  // 换歌时必须立刻清空旧歌词。
  // 歌词是异步拉回来的（网络最长十几秒），不清的话新歌在唱、
  // 界面还在滚上一首的词，看起来就是「歌和词对不上」。
  void clearLyric();
  // 封面现场记录。写文件而不是只打 logcat —— logcat 会被别的进程刷掉。
  // 排查「有些歌封面不换」时全靠这份记录。
  void setCoverLogPath(const std::string &path);
  // 追加一行记录。线程安全，可以从中控线程和渲染线程同时调用。
  void coverLog(const char *fmt, ...);
  // 右上角圆形头像。走独立的图片 id，与封面互不覆盖。
  bool uploadAvatar(const std::vector<unsigned char> &rgba, int width,
                    int height);
  const std::string &avatarId() const;
  // 退出登录后清掉头像，下次登录重新拉取。
  void clearAvatar();
  // 清掉二维码，界面显示“通道不可用”。
  void clearQr();
  // 扫码登录用的二维码图片与提示文字。
  bool uploadQr(const std::vector<unsigned char> &rgba, int width, int height);
  // 按登录 URL 自己生成二维码。酷狗服务器返回的图片里带 appid 参数，
  // 概念版扫到会不认，所以和 md3music 一样只用 key 拼标准链接。
  bool uploadQrUrl(const std::string &url);
  void setQrStatus(const std::string &text);
  // 取出一次「刷新二维码」请求，返回非 0 表示有请求。
  int takeQrRequest();
  // 登录成功后收起登录页。
  void closeLogin();
  // 请求刷新二维码（过期自动换一张时用）。
  void requestQrRefresh();
  // 短信登录页的状态提示，例如键盘是否弹出。
  void setSmsHint(const std::string &text);
  // 同步登录状态：已登录时右上角显示头像，而不是「登录」。
  void setAccountState(bool loggedIn, const std::string &label);
  // 切换菜单时只替换列表显示，不动播放队列。
  void setListTracks(const std::vector<Track> &tracks);
  // 当前正在显示的列表。点歌时必须以它为准，
  // 否则从红心/探索/小众点歌会取到别的子页的缓存。
  const std::vector<Track> &shownTracks() const { return mShownTracks; }
  // 当前推荐子页：0 红心，1 探索，2 小众。
  int currentRecTab() const { return mRecTab; }
  // 某个偏好的强度：0 少推，1 适中，2 多推。可同时给多个偏好设权重。
  int prefWeight(int index) const {
    if (index < 0 || index >= 12) {
      return 0;
    }
    return mPrefWeights[index].load();
  }
  // 当前一级菜单：0 搜索，1 推荐，2 我的。
  int currentTab() const;
  // 进入新世界时复位页签/子页状态，避免把上次的页面带进新存档。
  void resetForNewWorld();
  // 点击列表行时回调 index 与当前菜单。
  void setTrackSelectHandler(std::function<void(int, int)> handler);
  // 一级菜单切换回调。
  void setTabChangeHandler(std::function<void(int)> handler);
  // 取出一次退出登录请求，返回非 0 表示有请求。
  int takeLogoutRequest();
  // 退出登录的确认框：两个入口都先走到这里，确认后才真正下发退出。
  void requestLogout();
  void confirmLogout();
  void cancelLogout();
  // 取出一次领取会员请求，返回非 0 表示有请求。
  int takeVipRequest();
  bool uploadListen() const { return mUploadListen.load(); }
  const char *tr(const char *zh, const char *en) const {
    return mEnglish.load() ? en : zh;
  }
  int prefLevel() const { return mPrefLevel.load(); }
  // 发码状态：0 未发 1 发送中 2 已发送 3 失败。hint 为空时沿用原提示。
  void setSmsSendState(int state, const std::string &hint);

private:
// Mini    = 660x192 带封面小面板（中窗口）
  // Expanded = 1560x760 大面板
  // Ball    = 已废弃的圆球形态，仅保留枚举值避免旧存档 mode 读错；
  //           读到时会被迁移为 Bar，不再产生。
  // Bar     = 620x64 单行迷你条（最小形态，替代圆球）
  enum class Mode { Mini, Expanded, Ball, Bar };
  // 底部三个一级入口：搜索、推荐、我的。
  // Favorites 追加在末尾（索引 3），显示顺序由底部菜单单独排：
  // 搜索、推荐、收藏、我的。这样不动 Mine 的索引，风险最小。
  enum class Tab { Search, Recommend, Mine, Favorites };
  enum class Drag {
    None,
    Panel,
    Progress,
    List,
    ScrollThumb,
    Volume,
    AlphaSlider,
    WorldSlider,  // 面板里 3D 歌词的五根滑块
    MineScroll,   // 「我的」页左栏上下滚动
  };

  enum PendingAction : int {
    ActionNone = 0,
    ActionToggle = 1,
    ActionNext = 2,
    ActionPrevious = 3,
    ActionExpand = 4,
    ActionCollapse = 5,
    ActionPlayIndex = 100,
  };

  bool resolveHostApi();
  bool installCjkFont();
  void registerTouch();
  // 提交一次绘制；返回 false 表示这次没提交成功，调用方要保留脏标记。
  bool submit();
  void startSubmitThread();
  void stopSubmitThread();
  bool handleTouch(int action, float x, float y, long long timeMs);
  // 锁内版本：所有会调用宿主的动作（弹键盘、发码、登录）都塞进 deferred，
  // 由 handleTouch 在解锁之后执行，避免宿主回调或网络请求在持锁时进行。
  bool handleTouchLocked(int action, float x, float y, long long timeMs,
                         std::function<void()> &deferred);
  bool handleTextInput(const std::string &text);
  bool handleKey(int keyCode, unsigned int unicodeChar, bool isDown);
  void setNotice(const std::string &text, long long durationMs);
  // 锁内版本。调用方已持 mMutex，避免自锁。
  void setNoticeLocked(const std::string &text, long long durationMs);

  void resolveSurface();
  void placePanel();
  void updateAnim(long long now);
  // 展开面板只有落在控件上才消费触摸，空白要放给游戏。
  bool hitControl(float x, float y) const;

  AudioEngine *mEngine{nullptr};

  void *mRegisterModule{nullptr};
  void *mSubmitDraw{nullptr};
  void *mUnregisterModule{nullptr};
  void *mRegisterTouch{nullptr};
  void *mRegisterImage{nullptr};
  void *mGetSurfaceSize{nullptr};
  void *mRegisterText{nullptr};
  void *mShowKeyboard{nullptr};
  void *mRegisterFont{nullptr};
  bool mCjkReady{false};
  bool mBallPending{false};
  long long mBallDownMs{0};
  // 圆球独立坐标：与迷你条位置解耦，才拖得动。
  float mBallX{0.0f};
  float mBallY{0.0f};
  bool mHasBallPos{false};
  // 拖动时只画虚影，松手才让圆球落位。
  bool mBallGhostActive{false};
  float mBallGhostX{0.0f};
  float mBallGhostY{0.0f};
  long long mLastBallTapMs{0};
  void *mRegisterKey{nullptr};

  std::function<void(const std::string &)> mSearchHandler;
  std::function<void(int)> mTabHandler;
  std::function<void(int, int)> mTrackSelectHandler;
  std::function<void(int)> mTabChangeHandler;
  std::function<void()> mLoginHandler;
  std::function<void()> mLoginSendHandler;
  std::function<void()> mLoginSubmitHandler;
  std::function<bool()> mPauseChecker;
  std::function<bool()> mMenuChecker;
  // 登录页状态：0 未开启，1 手机号，2 验证码。
  bool mLoginPage{false};
  int mLoginField{0};
  // 绘制侧的状态快照，用于定位「状态改了但界面没变」这类问题。
  bool mLastDrawLogin{false};
  bool mLastDrawSms{false};
  bool mLastDrawQr{false};
  // 登录页两态：默认扫码，切到短信才显示手机号输入。
  bool mSmsMode{false};
  bool mQrReady{false};
  bool mQrZoom{false};
  std::string mQrMsg{"正在获取二维码"};
  // 短信登录页顶部状态提示。
  std::string mSmsHint{"点输入框弹键盘"};
  // 发码状态与冷却结束时间，按钮会显示「发送中」「已发送 58s」。
  int mSmsSendState{0};
  long long mSmsSendUntil{0};
  long long mSmsTickMs{0};
  // 登录态：已登录时右上角显示头像与账号首字。
  bool mLoggedIn{false};
  std::string mUserLabel;
  std::atomic<int> mPendingLogout{0};
  // 退出登录确认框是否显示中。
  bool mLogoutConfirm{false};
  // 透明度：三个形态各自独立。0 表示「未单独设置」，此时回落到 mPanelAlpha。
  float mAlphaMini{-1.0f};
  float mAlphaBar{-1.0f};

 public:
  // 列表区上沿。绘制与触摸必须共用这一个函数，否则必然错位。
  // 历史坑：歌手页绘制用 y+104、触摸用 y+140，差 36px，表现为「点哪都不对」。
  // 面板矩形（含 16 像素容差）。触摸命中判断统一用它：
  // 面板之外一律不消费事件，把触摸还给游戏。
  // 历史坑：handleTouchLocked 末尾无条件 return true，按下时又无条件
  // 置 mTracking = true，导致面板外的按下和随后的移动都被吞掉，
  // 玩家反馈的「听歌中途摇杆失灵、视角转不动」就是这个。
  bool inPanelArea(float x, float y) const {
    constexpr float kPad = 16.0f;
    // 必须用「实际画出来的位置」mPanelX/Y，而不是目标位置 mTargetX/Y。
    // 两者在动画期间不一致：面板还在路上时，目标位置那块区域屏幕上是空的，
    // 用目标位置判定就会「看不见却吃触摸」——玩家看到的是隐形面板。
    // 非动画期间 mPanel 每帧被直接赋成 mTarget，两者相同，行为不变。
    return x >= mPanelX - kPad && x <= mPanelX + mPanelW + kPad &&
           y >= mPanelY - kPad && y <= mPanelY + mPanelH + kPad;
  }
  // 列表区高度。绘制与触摸必须共用这一个函数，否则滚动行数会算错。
  // 队列视图没有底部 tab 栏，列表可以一直铺到面板下沿。
  float listHeightFor() const {
    if (mQueueView == 1) {
      return mTargetH - 56.0f - 12.0f;
    }
    return mTargetH - 168.0f;
  }
  float listTopFor() const {
    if (mQueueView == 1) {
      // 队列侧栏独占左半边：没有搜索框、没有分类标签，
      // 列表直接顶到标题下方。绘制与触摸共用这里，不会错位。
      return mTargetY + 56.0f;
    }
    if (mArtistView == 1) {
      // 歌手页：返回键 y+70~98，子标签 y+100~130，列表从 y+140 起。
      return mTargetY + 140.0f;
    }
    if (mTab == Tab::Search) {
      return mTargetY + (searchHasQuery() ? 134.0f : 104.0f);
    }
    return mTargetY + 104.0f;
  }
  // 搜索页是否已经搜过东西（输入框非空，或有任一分类的结果）。
  bool searchHasQuery() const {
    if (!mInputText.empty()) {
      return true;
    }
    return mTrackCount > 0 || !mSearchAlbums.empty() || !mSearchArtists.empty();
  }
  // 取实际生效的透明度：未单独设置时回落到 mPanelAlpha。
  float effMiniAlpha() const {
    return mAlphaMini >= 0.0f ? mAlphaMini : mPanelAlpha;
  }
  float effBarAlpha() const {
    return mAlphaBar >= 0.0f ? mAlphaBar : mPanelAlpha;
  }

  std::atomic<int> mPendingVip{0};
  std::atomic<bool> mUploadListen{true};
  std::atomic<bool> mEnglish{false};
  std::atomic<int> mPrefLevel{1};
  // 12 个偏好各自的权重，默认全部「适中」。
  std::atomic<int> mPrefWeights[12];
  // 推荐子页切换动画起点。
  long long mRecTabAnimStartMs{0};
  // 换曲时封面滑入的动画起点。
  long long mTrackAnimStartMs{0};
  std::atomic<int> mLyricDelay{0};
  // 上次把播放位置从引擎同步过来的时刻。
  // 引擎位置每 kEngineTickTicks 次循环才取一次（约 166ms），
  // 3D 逐字歌词需要连续的位置，所以用「同步值 + 经过时间」外推。
  long long mPosSyncedAtMs{0};
  // 平滑后的播放位置与它的时间戳。
  // 直接使用「同步值 + 外推」会出现锯齿：同步时硬跳一次，
  // 逐词出现的速度就忽快忽慢。这里用连续推算 + 缓慢收敛误差。
  long long mSmoothPlayPos{0};
  long long mSmoothAtMs{0};
  std::atomic<int> mPendingQr{0};
  // 当前显示列表的完整副本。
  std::vector<Track> mShownTracks;
  std::string mLoginPhone;
  std::string mLoginCode;
  std::string mStatePath;
  Tab mTab{Tab::Recommend};
  // 推荐页顶部三个子分类：0 红心 1 探索 2 小众。
  int mRecTab{1};
  // 我的页里选择的推荐偏好，只影响推荐关键词。
  std::string mInputText;
  bool mInputActive{false};
  int mPressedAction{0};
  long long mPressedUntil{0};
  bool mSearchActive{false};
  std::string mNotice;
  long long mNoticeUntil{0};

  std::mutex mMutex;
  Mode mMode{Mode::Mini};
  // 是否已进入过播放状态。初次进游戏时没有歌，迷你条虽然画着，
  // 但触摸不应被它吞掉——否则会挡住游戏主界面的开始按钮。
  bool mHudArmed{false};
  // 是否已经提交过绘制。用于在「无歌」时清掉上一帧残留。
  bool mSubmittedOnce{false};
  // 歌词平滑滚动状态：记录上一步的行下标与插值，
  // 让切句时连续上移而不是瞬间跳一行。
  int mSmoothLyricIndex{-1};
  float mSmoothLyricFrom{0.0f};
  // 上一帧实际画到的行位置（支持小数），切句时以它为动画起点。
  float mSmoothLyricPos{0.0f};
  long long mSmoothLyricStartMs{0};
  bool mInstalled{false};

  float mScreenW{1920.0f};
  float mScreenH{1080.0f};
  // 真实屏幕像素，为 0 表示未知，此时不做坐标换算。
  float mRealW{0.0f};
  float mRealH{0.0f};

  // Mini 形态的固定位置，展开后再收起要回到原处。
  float mMiniX{36.0f};
  float mMiniY{180.0f};

  // 宿主 lifecycle mod 名（= 模组目录名），由 setModId 注入。
  std::string mModId{"MusicMod"};

  // 歌词滚动动画进行中标志。
  // 原来动画期间直接 mDirty = true，会绕过 forceInterval 节流，
  // 导致大面板每帧全量重建、掉帧。改成标志位由统一节拍控制。
  std::atomic<bool> mLyricAnimating{false};

  // 面板位置与尺寸（当前绘制值）
  float mPanelX{36.0f};
  float mPanelY{180.0f};
  float mPanelW{560.0f};
  float mPanelH{176.0f};

  // 动画目标与起点，用于展开、收起的过渡。
  float mTargetX{36.0f};
  float mTargetY{180.0f};
  float mTargetW{560.0f};
  float mTargetH{176.0f};
  float mAnimFromX{36.0f};
  float mAnimFromY{180.0f};
  float mAnimFromW{560.0f};
  float mAnimFromH{176.0f};
  long long mAnimStartMs{0};
  bool mAnimating{false};
  bool mDirty{true};
  // 强制重提交的时间戳，防宿主丢清单导致界面停更。
  long long mLastForceMs{0};
  // 自适应提交节拍：按上一次实际提交耗时决定下一拍间隔，
  // 渲染跟不上时自动放宽，避免越卡越频繁提交。
  long long mSubmitCostMs{0};
  // 分页切换滑动：记录切换起点与时间，用 200ms ease 过渡。
  long long mTabAnimStartMs{0};
  int mTabAnimFrom{0};
  // 选中行淡入：当前行变化时记录时间，透明度从 0 过渡到 1。
  long long mRowAnimStartMs{0};
  std::size_t mRowAnimIndex{static_cast<std::size_t>(-1)};
  // 跑马灯的刷新节拍，避免每拍都重绘。
  long long mMarqueeTickMs{0};

  // 内容状态
  std::string mTitle{"沉浸播放"};
  std::string mArtist{"还没有开始播放"};
  long long mPositionMs{0};
  long long mDurationMs{0};
  // 当前可播放到的毫秒位置；小于总时长时说明只能试听这一段。
  long long mPlayableMs{0};
  // 当前进度条对应的曲目 id，用于切歌时重置旧进度。
  std::string mDisplayedId;
  bool mPaused{false};
  bool mHasTrack{false};
  // 引擎的播放中标志。播完后引擎是 playing=false 且 paused=false，
  // 只看 paused 会让按钮停在暂停图标上，必须同时参考 playing。
  bool mPlaying{false};
  std::size_t mCurrentIndex{0};
  std::size_t mTrackCount{0};
  std::vector<std::string> mTrackTitles;
  std::vector<std::string> mTrackArtists;
  std::vector<std::string> mTrackIds;
  // true 时列表由菜单缓存提供，refresh 不再从播放队列覆盖。
  bool mManualList{false};

  // 配置
  // 配置项是否已从 ui.json 载入。
  // 宿主在注册/打开菜单时会用「默认值」回调 onConfigChanged，
  // 如果无条件接受，磁盘里的设置会被默认值冲掉。
  std::atomic<bool> mConfigLoadedFromDisk{false};
  // 已经用磁盘值压过一次的开关键，后续玩家再改要放行。
  // 开关类回调的暂存队列：宿主回放是批量来的，玩家点击是单条的，
  // 靠批量大小区分。见 applyConfig 里的说明。
  std::unordered_map<std::string, std::string> mCfgPending;
  long long mCfgPendingMs{0};
  // 标题是否需要滚动：决定重绘节拍用 50ms 还是 250ms。
  std::atomic<bool> mTitleScrolling{false};
  // 进世界后第一次展开大面板时，强制回到「推荐」页。
  std::atomic<bool> mFirstExpandPending{false};
  bool mShowCover{false};
  bool mShowProgress{true};
  float mFontScale{1.35f};

  // 3D 世界歌词排版（模组设置里可调，落盘到 ui.json）
  float mWorldDist{3.0f};      // 距离（格）
  float mWorldLift{0.42f};     // 抬高（格）
  float mWorldSpreadH{1.25f};  // 水平随机散布（格）
  float mWorldSpreadV{0.45f};  // 垂直随机散布（格）
  float mWorldPxSize{0.0075f}; // 字号（每像素格数）
  bool mWorldAdaptive{false};  // 3D 歌词自适应（跑动时后移）
  // 自适应强度 0..1：0 等于关。原来只有开关、固定后移 1.6 格，
  // 玩家反馈「几乎看不出来」，所以改成滑块，拉满可退 4 格。
  float mWorldAdaptiveStrength{0.4f};
  // 3D 歌词单独的时间偏移（毫秒，可正可负）。
  // 正数 = 字更晚出来，负数 = 字提前。和模组菜单里那个总延迟分开算。
  float mWorldLyricDelayMs{0.0f};
  // 穿墙可见：换成不测深度的材质，字不会被方块挡住。
  bool mWorldThroughWall{false};

  // ── 面板内的「3D 歌词设置」卡片 ──
  // 这些设置原来放在模组菜单里，但宿主没有「写回配置当前值」的接口，
  // 而且它回放旧值会把面板里的改动冲掉，所以整套搬进面板，
  // 以 ui.json 作为唯一真相。
  bool m3DSettingsOpen{false};
  float mMineWorld3DY{0.0f};  // 世界内 3D 歌词开关
  float mMineScreenY{0.0f};   // 屏幕悬浮歌词开关
  float mMine3DBtnY{0.0f};    // 打开设置卡片的按钮
  float m3DCardX{0.0f};
  float m3DCardY{0.0f};
  float m3DCardW{0.0f};
  float m3DCardH{0.0f};
  int m3DDragIdx{-1};         // 正在拖第几根滑块
  float m3DSliderX{0.0f};
  float m3DSliderW{0.0f};
  float m3DSliderH{0.0f};
  float m3DRowY[7]{0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f};
  float m3DWallY{0.0f};       // 穿墙开关
  float m3DResetY{0.0f};      // 恢复默认按钮
  float m3DCloseY{0.0f};      // 关闭按钮

  // 暂停页左下角的「沉浸播放」入口。
  // 宿主没有往原生暂停菜单插按钮的接口，所以用我们自己的图元
  // 在原版按钮区画一个同风格的入口：只有暂停时才画、才能点。
  float mPauseBtnX{0.0f};
  float mPauseBtnY{0.0f};
  float mPauseBtnW{0.0f};
  float mPauseBtnH{0.0f};
  bool mPauseBtnShown{false};
  // 3D 歌词逐字显示：唱到哪个字才出现哪个字。
  bool mRevealWords{false};
  // 面板当前是否被「仅暂停页模式」隐藏。
  // 不再靠检测游戏暂停（实测 tick 不停，判不出来），
  // 改成：开了这个模式默认隐藏，点左下角按钮显示/隐藏。
  bool mPanelHidden{false};
  float mMineRevealY{0.0f};
  float mMinePopY{0.0f};
  // 「我的」页左栏滚动。宿主图元没有裁剪区，所以只能「不可见就不画、Y 置 0」，
  // 触摸判定本来就有 `mMineXxxY > 0.0f` 的前置条件，置 0 等于自动点不到。
  float mMineScroll{0.0f};
  float mMineMaxScroll{0.0f};
  float mMineListTop{0.0f};
  float mMineListBottom{0.0f};
  float mLastMineContentH{0.0f};
  float mMineGrabY{0.0f};  // 滚动拖动时上一帧的手指位置
  // 启动时为 false：只有真正播放过才允许显示 3D 歌词，
  // 避免「上次退出时是暂停，启动后歌词闪一下就消失」。
  bool mLyricArmed{false};
  // 「我的」页头像热区（绘制时记录，坐标与画面同源）。
  float mMineAvatarX{0.0f};
  float mMineAvatarY{0.0f};
  float mMineAvatarS{0.0f};
  // 头像放大动画：目标开关 + 当前进度 + 起始值 + 起始时刻。
  bool mAvatarZoomOn{false};
  float mAvatarZoomT{0.0f};
  float mAvatarZoomFrom{0.0f};
  long long mAvatarZoomAtMs{0};
  float mMineWiggleY{0.0f};
  float mMineMergeY{0.0f};
  // 3D 歌词观感三件套，都独立开关，互不影响。
  bool mWordPop{false};     // 逐字弹出（Q 弹）
  bool mCharWiggle{false};  // 逐字抖动
  bool mMergeChars{false};  // 相邻字时间太近就一起出

  // ── 触摸防误触 ──
  long long mPressDownMs{0};   // 当前按键按下的时刻，用于丢事件时强制解锁

  // ── 仅暂停页显示 ──
  bool mPauseOnly{false};

  // ── 屏幕悬浮歌词（2D，居中，可拖动）──
  bool mFloatLyric{false};
  float mFloatX{-1.0f};   // <0 表示还没定过位置，用屏幕中心
  float mFloatY{-1.0f};
  bool mFloatDragging{false};
  float mFloatGrabDx{0.0f};
  float mFloatGrabDy{0.0f};
  long long mFloatShowMs{0};  // 当前这句开始显示的时刻，做出现动画
  std::string mFloatShown;    // 当前显示的句子，用于判断换句
  // 上一句留下来做消失动画：620ms 内逐字炸开，和 3D 那边同一套节奏。
  std::string mFloatPrevText;
  long long mFloatPrevMs{0};
  void applyWorldLayout();
  // 面板滑块比例 → 3D 参数；以及卡片里的「恢复默认」。
  void setWorldParamByRatio(int idx, float t);
  // 游戏是否停在暂停界面。tick 停了才算暂停。
  bool gamePausedNow() const;
  // 暂停检测诊断：把 tick 间隔写进 data/pause_probe.log，
  // 用来确认「游戏暂停时 tick 到底停不停」。
  void probePauseState();
  void resetWorldDefaults();
  bool mAutoPlayOnWorld{true};
  float mVolume{0.7f};

public:
  // 音乐音量（0..1），由 UI 音量条修改，主循环同步给播放器。
  // 不加锁：mMutex 声明在本段之后，且这是一次 4 字节对齐读，
  // 最坏情况读到上一次的旧值，下一拍就追上了，无副作用。
  float volume() const { return mVolume; }

private:
  // 右下方竖向音量条的命中区（绘制时记录，触摸时复用）。
  float mVolBarX{0.0f};
  float mVolBarY{0.0f};
  float mVolBarW{0.0f};
  float mVolBarH{0.0f};

  // 交互
  Drag mDrag{Drag::None};
  // 透明度滑块：拖动时记录是哪一形态（0 大面板 / 1 中面板 / 2 单行条）。
  int mAlphaDragIdx{-1};
  // 滑块几何缓存（绘制侧写入，触摸侧读取），避免两边坐标写死不一致。
  float mAlphaSliderX{0.0f};
  float mAlphaSliderY{0.0f};
  float mAlphaSliderW{0.0f};
  float mAlphaSliderH{0.0f};
  float mAlphaRowY[3]{0.0f, 0.0f, 0.0f};
  // 「我的」页按钮的 y 坐标由绘制侧写入，触摸侧直接读，
  // 避免删改布局后两边硬编码坐标对不上（历史上多次出现「看得见点不到」）。
  float mMineLogoutY{0.0f};
  float mMineVipY{0.0f};
  float mMineUploadY{0.0f};
  // 「关闭中面板」开关：开启后跳过中面板，单行条直接展开成大面板。
  bool mDisableMini{false};
  // 悬浮字幕：在面板之外单独显示当前歌词一行。
  // 位置固定在屏幕下方，不跟视角、不随手指移动。
  bool mShowFloatingLyric{true};
  // 绘制侧写入、触摸侧读取的开关纵坐标。
  float mMineFloatingY{-1.0f};
  // 该开关在「我的」页的纵向位置，由绘制侧写入、触摸侧读取。
  float mMineDisableMiniY{0.0f};
  float mDownX{0.0f};
  float mDownY{0.0f};
  float mPressRectX{0.0f};
  float mPressRectY{0.0f};
  float mPressRectW{0.0f};
  float mPressRectH{0.0f};
  // 水波纹：记录按下点与时间，绘制时限制在按钮矩形内扩散。
  float mRippleX{0.0f};
  float mRippleY{0.0f};
  long long mRippleStartMs{0};
  // 触摸标定：记录最后一次按下点，叠加刻度与十字用于量测偏移。
  float mCalibX{-1.0f};
  float mCalibY{-1.0f};
  long long mCalibMs{0};
  float mGrabX{0.0f};
  float mGrabY{0.0f};
  bool mTracking{false};
  // 按下点是否落在控件上。只用于反馈，不再用来拦截事件。
  bool mDownOnControl{false};
  bool mMoved{false};
  long long mDownTimeMs{0};
  // 单行迷你条上「轻点歌名」的候选标志：
  // 轻点（未移动、短按）放大到中窗口；长按并拖动则是移动整条。
  // 两者共用歌名区域，靠这个标志在抬手时区分。
  bool mBarTapCandidate{false};

  long long mDragSeekMs{-1};
  float mListScroll{0.0f};

  std::atomic<int> mPendingAction{ActionNone};
  std::atomic<int> mPendingIndex{-1};
  std::atomic<long long> mPendingSeek{-1};
  std::atomic<int> mSearchSubmit{0};
  // 弹键盘不能在宿主触摸回调栈里直接调，交给工作线程下一拍执行。
  std::atomic<int> mWantKeyboard{0};
  std::string mPendingSearchText;

  // 绘制提交线程与其状态。
  std::thread mSubmitThread;
  std::atomic<bool> mSubmitStop{false};
  std::atomic<bool> mSubmitWanted{true};
  // 工作线程当前阶段，卡住时靠它判断卡在哪一步。
  std::atomic<int> mStage{0};

  bool mCoverReady{false};
  int mCoverW{0};
  int mCoverH{0};
  // 图片内容哈希与二维码尺寸，用于跳过重复注册。
  std::size_t mCoverHash{0};
  std::string mCoverId{"musicmod.cover"};
  std::vector<std::string> mCoverIds;
  // 已经成功注册进游戏层的图片 id。
  // 游戏层不接受重复注册同名 id（第二次必返回 false），但图还在里面。
  // 有这份记录才能分辨「已存在」和「真的失败」。
  std::set<std::string> mRegisteredImages;
  long long mCoverRotationMs{0};
  long long mLastCoverTickMs{0};
  // 右上角圆形头像的状态，与封面完全独立。
  bool mAvatarReady{false};
  int mAvatarW{0};
  int mAvatarH{0};
  std::size_t mAvatarHash{0};
  std::string mAvatarImg{"musicmod.avatar"};
  struct LyricLine {
    long long timeMs{0};
    long long durationMs{0};
    std::string text;
    std::vector<std::string> chars;
    std::vector<long long> charStarts;
    std::vector<long long> charEnds;
    // 预计算：每个字的像素宽度与累计右端位置，避免每帧重算。
    std::vector<float> charWidths;
    std::vector<float> charEndsPx;
    float totalWidth{0.0f};
  };
  std::vector<LyricLine> mLyrics;
  std::string mLyricTrackId;
  // 封面现场记录的目标文件与保护锁。
  std::string mCoverLogPath;
  std::mutex mCoverLogMutex;
  std::size_t mCurrentLyric{0};
  // 当前曲目是否已收藏，以及它对应的 hash。
  // 带上 hash 是为了防止「切歌时旧结果晚到」把新歌错误标成已收藏。
  bool mTrackFavorited{false};
  std::string mFavoriteTrackId;
  std::function<void(const std::string &)> mFavoriteToggleHandler;
  // 有非 0 表示需要向音源查询当前曲目的收藏状态。
  std::atomic<int> mFavoriteQueryPending{0};
  // 有非 0 表示需要重新拉取「收藏」页列表。
  std::atomic<int> mFavoriteListRequest{0};
  std::atomic<int> mMoreTracksRequest{0};
  bool mNoMoreTracks{false};
  long long mMoreTracksAtMs{0};
  // 收藏页当前层级：0=歌单列表，1=某歌单的歌曲列表。
  int mFavView{0};
  // 收藏页第一层的数据（歌单摘要）。
  std::vector<PlaylistInfo> mFavPlaylists;
  // 当前打开的歌单 id 与名字，供第二层页头显示。
  std::string mFavOpenId;
  std::string mFavOpenName;
  // 点击歌单时写这里，由 main 去拉曲目。
  std::string mPendingOpenPlaylist;
  // ---- 搜索分类 ----
  // 0=单曲 1=专辑 2=歌手。默认单曲。
  int mSearchKind{0};
  // 队列视图上一次请求同步的时刻：打开期间每 600ms 拉一次引擎队列，
  // 否则自动切歌、插播都不会反映到列表里。
  long long mQueueSyncAtMs{0};
  // 搜索结果缓存（专辑/歌手）。歌曲走 mTrackTitles 那一套。
  std::vector<AlbumInfo> mSearchAlbums;
  std::vector<ArtistInfo> mSearchArtists;
  // ---- 歌手主页 ----
  // 0=不在歌手页 1=歌手页
  int mArtistView{0};
  // 歌手页当前子标签：0=单曲 1=专辑。
  int mArtistTab{0};
  // 排序：false=按热度 true=按时间。
  bool mArtistSortByTime{false};
  // 当前歌手。
  // 注意：不能叫 mArtist —— 那个名字已经被「当前歌曲的歌手名」占用。
  ArtistInfo mArtistInfo;
  // 歌手页的专辑缓存。
  std::vector<AlbumInfo> mArtistAlbums;
  // 待加载请求（由 main 消费）。
  std::string mPendingArtistId;
  // 1=要拉歌手歌曲 2=要拉歌手专辑
  std::atomic<int> mArtistLoadRequest{0};
  // 待打开的专辑 id（从歌手页点专辑进去）。
  std::string mPendingAlbumId;
  // 专辑歌曲页：0=不在这一层 1=正在看某张专辑的歌曲。
  // 有了这一层，点专辑后才能把「专辑卡片列表」让开，
  // 否则卡片和歌曲会同时画出来（穿模），点击也会被卡片分支吃掉。
  int mAlbumView{0};
  // 当前打开的专辑名，用于页头显示。
  std::string mAlbumOpenName;
  // 点击时记下的专辑名，main 加载成功后由 enterAlbumView 采用。
  std::string mPendingAlbumName;
  // 「下一首播放」请求的行号，-1 表示无。
  std::atomic<int> mPendingPlayNext{-1};
  // 行内收藏请求的行号。
  std::atomic<int> mPendingFavTrack{-1};
  // 已收藏歌曲的 id 集合。来自「我的收藏」列表，供行内心形显示实心/空心。
  std::set<std::string> mFavTrackIds;
  // 触摸路径已持锁，用这个不加锁的版本，避免死锁。
  void toggleQueueViewLocked();
  // 播放队列侧栏状态与数据。
  int mQueueView{0};
  std::vector<Track> mQueueTracks;
  std::atomic<int> mQueueSyncRequest{0};
  // 当前列表显示的确实是「歌曲行」吗。
  // 专辑卡片、歌手卡片、歌单卡片都返回 false —— 它们不该有
  // 「下一首播放」这个键，也不该按歌曲行的方式处理点击。
  bool listShowsTracksLocked() const;
  // 切句时间戳：供歌词滚动做补间，避免切句瞬间跳一行。
  long long mLyricSwitchMs{0};
  // 面板透明度，0.0–1.0；可在「我的」页调节，写入 ui.json。
  float mPanelAlpha{0.85f};
  // 主题模式：0=跟随时间，1=强制日间，2=强制夜间。写入 ui.json 记忆。
  // 0=跟随时间 1=强制日间 2=强制夜间（深色）
  // 默认深色：玩家反馈浅色面板在亮场景里看不清，深色更稳。
  int mThemeMode{2};
  // 当前生效的夜间状态，避免每帧重复套用配色。
  int mAppliedNight{-1};
  std::size_t mQrHash{0};
  int mQrW{0};
  int mQrH{0};
  // 二维码原始像素，直接按模块画方块，不依赖宿主图片接口。
  std::vector<unsigned char> mQrPixels;
  // 直接由 URL 生成时的模块点阵，大小 mQrModules × mQrModules。
  std::vector<unsigned char> mQrCells;
  // 取某个模块是否为黑，点阵优先，没有点阵才回退到图片采样。
  bool qrDarkAt(int row, int col) const;
  int mQrModules{0};
  int mQrMinX{0};
  int mQrMinY{0};
  float mQrPitch{0.0f};
};

} // namespace musicmod