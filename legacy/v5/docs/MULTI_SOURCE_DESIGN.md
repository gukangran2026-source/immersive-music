# 多歌源切换 · 架构预案

版本基线：v1.72（`b9c26ad0`）
编写目的：下一版实施的施工图。本文所有坐标与接口均基于当前源码实测，未实测的部分明确标注。

---

## 一、现状盘点：能复用什么

改造前先确认边界，避免重复造轮子。

| 已有能力 | 位置 | 能否直接支撑多源 |
|---|---|---|
| `IMusicProvider` 抽象 | `MusicTypes.hpp:63` | **部分可用**，接口太薄（只有 name/available/tracks/streamUrl/lyric） |
| `AudioEngine::setProvider()` | `AudioEngine.hpp:23` | **单例语义**，只能挂一个 provider，必须改成注册表 |
| `AudioPlayer` 非单例类 | `AudioPlayer.hpp:11` | **可多实例**，这是无缝衔接的关键前提 |
| `beginPrepare` / `startPlayback` 异步				 | `AudioPlayer.hpp:22-24` | **已具备**，预取下一首不需要新写底层 |
| `Track` 结构 | `MusicTypes.hpp:9` | **缺 `sourceId`**，跨源队列无法解析 |

结论：**骨架在，缺的是「Track 记住自己来自哪个源」和「引擎按源分发」这两件事。**

---

## 二、数据结构改造

### 2.1 Track 增加源标识

```cpp
struct Track {
  std::string id;
  std::string title;
  std::string artist;
  std::string uri;
  std::string lyricPath;
  std::string coverPath;
  std::string albumId;
  std::string audioId;
  long long durationMs{0};
  std::string fileId;

  // 新增：这条曲目来自哪个音源。
  // 队列跨源播放时必须靠它反查 provider 拿流地址，
  // 不能靠「当前选中的源」——那会在切源瞬间让队列里旧源的歌全部失效。
  std::string sourceId;
};
```

**这一条是整个多源方案的地基。** 少了它，「A 源加入下一首、播完切回 B 源」这个需求无法实现。

### 2.2 音源接口扩展

现有 `IMusicProvider` 只有 5 个方法，不足以支撑登录、搜索、歌单。新增一层完整接口，**不破坏已有的 `KugouProvider`**（让它多重继承即可）：

```cpp
class IMusicSource {
public:
  virtual ~IMusicSource() = default;

  // ── 身份 ──
  virtual const char *id() const = 0;            // "kugou_concept"
  virtual const char *displayName() const = 0;   // "酷狗概念版"

  // ── 登录 ──
  // 0 = 不支持二维码；1 = 生成成功；false = 失败
  virtual bool beginQrLogin(std::string &qrPayload) { return false; }
  // 返回 0 等待、1 成功、2 过期、3 失败
  virtual int pollQrLogin(std::string &hint) { return 3; }
  virtual bool loggedIn() const = 0;
  virtual void logout() = 0;

  // ── 内容 ──
  virtual std::vector<Track> search(const std::string &kw, SearchKind kind) = 0;
  virtual std::vector<Playlist> playlists() = 0;
  virtual std::vector<Track> playlistTracks(const std::string &id) = 0;
  virtual std::vector<Track> feed(int tabIndex) = 0;   // 推荐栏目

  // ── 播放 ──
  virtual std::string streamUrl(const Track &t, int quality) = 0;
  virtual std::string lyric(const Track &t) = 0;

  // ── 附加 ──
  virtual bool favorite(const Track &t, bool on) { return false; }
  virtual bool reportListen(const Track &t, long long ms) { return false; }
};
```

### 2.3 注册表

```cpp
class SourceRegistry {
public:
  void add(std::unique_ptr<IMusicSource> src) {
    mById[src->id()] = src.get();
    mOrder.push_back(src.get());
    mOwned.push_back(std::move(src));
  }

  IMusicSource *byId(const std::string &id) const {
    auto it = mById.find(id);
    return it == mById.end() ? nullptr : it->second;
  }

  IMusicSource *byIndex(int i) const {
    if (i < 0 || i >= static_cast<int>(mOrder.size())) return nullptr;
    return mOrder[static_cast<std::size_t>(i)];
  }

  int indexOf(const std::string &id) const {
    for (std::size_t i = 0; i < mOrder.size(); ++i)
      if (id == mOrder[i]->id()) return static_cast<int>(i);
    return -1;
  }

  int size() const { return static_cast<int>(mOrder.size()); }

private:
  std::vector<std::unique_ptr<IMusicSource>> mOwned;
  std::map<std::string, IMusicSource *> mById;
  std::vector<IMusicSource *> mOrder;   // 箭头切换的顺序
};
```

### 2.4 引擎改造：按源解析，不按当前选项解析

`AudioEngine.cpp:40` 现在是：

```cpp
const std::string uri = mProvider->streamUrl(track);
```

改成：

```cpp
IMusicSource *src = mRegistry->byId(track.sourceId);
if (src == nullptr) {
  // 老队列没有 sourceId：当成当前选中的源，保证向后兼容。
  src = mRegistry->byId(mActiveSourceId);
}
if (src == nullptr) {
  logLine("播放失败: 找不到音源 sourceId=%s", track.sourceId.c_str());
  return false;
}
const std::string uri = src->streamUrl(track, mQuality);
```

**这一步做完，「跨源队列」在逻辑上就成立了**：队列是 `vector<Track>`，每首自带 sourceId，播哪首找哪个源。

---

## 三、UI 规范

### 3.1 布局常量（实测）

大面板几何：

```cpp
mTargetW = std::min(mScreenW * 0.90f, 1720.0f);
mTargetH = std::min(mScreenH * 0.86f, 900.0f);
```

推荐页分类栏（现状，`HudUi.cpp:7219` 起）：

```cpp
rect(out, x + 24.0f, y + 46.0f, 540.0f, 56.0f, kSheetSoft);   // 栏目条底
const char *recNames[3] = {"红心", "探索", "小众"};
const float rx = x + 24.0f + i * 180.0f;                       // 每格 180 宽
```

### 3.2 切源箭头（大面板右侧中间）

```cpp
// 竖直居中，两个箭头上下间隔 56。
const float ax = mTargetX + mTargetW - 52.0f;   // 距右边缘 52
const float ay = mTargetY + mTargetH * 0.5f;
const float kArrowBoxW = 44.0f;
const float kArrowBoxH = 44.0f;

// 上箭头热区
const float upX = ax - kArrowBoxW * 0.5f;
const float upY = ay - 56.0f - kArrowBoxH * 0.5f;
// 下箭头热区
const float dnY = ay + 56.0f - kArrowBoxH * 0.5f;
```

透明度联动（跟随「我的 → 透明度」里的大面板值 `mPanelAlpha`）：

```cpp
// 箭头本身没有底板，只用描边+填充，颜色透明度跟着面板走。
// 面板越透，箭头越淡，不会在大透明白面板上突兀地挂两个实心块。
const float kArrowBase = 0.55f;                   // 基准浓度
const auto alphaOf = [&](std::uint32_t rgb) {
  const int a = static_cast<int>(255.0f * kArrowBase * mPanelAlpha);
  return (rgb & 0x00FFFFFFu) | (static_cast<std::uint32_t>(a) << 24);
};

const std::uint32_t kArrowColor      = alphaOf(0x00101518);  // 深色
const std::uint32_t kArrowColorHover = alphaOf(0x004FE3C1);  // 按下/可用时用强调色
```

**深色箭头绘制（只用三角，不用圆底）**：

```cpp
// 向上三角：三个顶点，顶点在上。
// 坐标顺序按屏幕 y 向下增长的习惯：顶、左下、右下。
auto triUp = [&](float cx, float cy, float s, std::uint32_t c) {
  // 这里必须用现有的 fillTri 或三次 rect 近似；
  // 若没有三角图元，用 3 条递减宽度的横线画，视觉上等价。
};

// 向下三角：把 upY 的符号反过来。
```

> 说明：当前 `Out` 只有 `rect` / `roundRect` / `circleFill` / `text`，**没有三角图元**。两个选择：
> 1. 用 5 条逐级收窄的 `rect` 拼三角形（无需改绘制层，推荐）
> 2. 给 `Out` 增加 `tri()`，走 `DrawCommandType::Path`（需确认宿主是否支持）
>
> **建议选 1**，零风险。

### 3.3 当前源名（大面板顶部中间）

分类栏占 `y+46 ~ y+102`，源名放在它上方：

```cpp
const float titleX = mTargetX + mTargetW * 0.5f;
const float titleY = mTargetY + 16.0f;
// 居中绘制：先用 utf8 宽度估算，再左移半个宽度。
const std::string label = activeSource->displayName();
text(out, titleX - measureText(label, 16.0f * mFontScale) * 0.5f,
     titleY, 16.0f * mFontScale, kTextDim, label);
```

**必须在 `mTab == Tab::Recommend && mQueueView == 0 && mMode == Expanded` 条件下绘制**，否则会和播放页的标题撞在一起。

### 3.4 「我的」页新增项

放在账号信息之后、3D 歌词设置之前，作为独立一节：

| 控件 | 类型 | 落盘键 | 说明 |
|---|---|---|---|
| 当前音源 | 左右切换行（`◀ 酷狗概念版 ▶`） | `activeSource` | 与右侧箭头双向同步 |
| 音质 | 四档滑块（标准/较高/极高/无损） | `quality` | 各源能力不同，不支持时置灰 |
| 跨源续播 | 开关 | `crossSourceQueue` | 关掉后队列遇到别的源就停 |

实现方式复用现有 `mMineXxxY` 模式：绘制时记录行 y，触摸时用同一 y 判定。

---

## 四、跨源无缝衔接

### 4.1 需求拆解

> 「在 A 源加歌到下一首 → 播完这首 → 切回 B 源继续，无缝衔接」

三件事：
1. **队列项自带源**（第二节已解决）
2. **切歌瞬间不能有一段空白**（要预取）
3. **不能因为切源把队列冲掉**（切源只换「浏览内容」，不动队列）

### 4.2 预取方案

`AudioPlayer` 已经是可实例化的类，且有 `beginPrepare` / `startPlayback` 分离，所以：

```cpp
// 引擎内新增：第二播放器专门做预取。
AudioPlayer mPreload;          // 成员，非指针，随引擎构造

// 播放循环里，当剩余时间 < 12 秒时触发一次预取。
const long long kPreloadAheadMs = 12000;
if (mDurationMs > 0 && mPositionMs > 0 &&
    mDurationMs - mPositionMs < kPreloadAheadMs && !mPreloadArmed) {
  const Track *next = peekNextTrack();       // 不改索引，只预览
  if (next != nullptr) {
    IMusicSource *src = mRegistry->byId(next->sourceId);
    if (src != nullptr) {
      const std::string uri = src->streamUrl(*next, mQuality);
      mPreloadArmed = mPreload.beginPrepare(uri);   // 后台线程里做
    }
  }
}

// 切歌时优先用已预取的那一轨。
if (mPreloadArmed && mPreload.isPrepared() && nextId == mPreloadedId) {
  mPlayer.stop();
  std::swap(mPlayer, mPreload);       // 需要 AudioPlayer 支持 move
  mPlayer.startPlayback();
  mPreloadArmed = false;
} else {
  playIndexWithFreshPrepare(index);   // 原路径
}
```

**关键约束**：`AudioPlayer` 目前禁止拷贝（`= delete`），要支持 `swap` 必须补一个 `AudioPlayer(AudioPlayer&&)` 和 `operator=(AudioPlayer&&)`。这是唯一需要动底层的地方，改动量约 30 行。

### 4.3 无缝的真实边界（必须说清楚）

| 情况 | 能否真正无缝 | 原因 |
|---|---|---|
| 同源连续两首 | **能**，间隙 < 100ms | 预取命中，URL 已备好 |
| 跨源，两边都已登录 | **能**，间隙 < 150ms | 预取已解析，播放器已 prepare |
| 跨源，目标源 URL 解析失败或超时 | **不能** | 退回「现场解析」，会有 0.3~1.2s 空白 |
| 目标源需要重新鉴权（token 过期） | **不能** | 必须先走登录，此时应跳过该曲并提示 |

**所以「无缝」的准确承诺是：预取成功就无缝，预取失败就有一个可感知的空档。** 我不会声称任何情况下都绝对无缝。

---

## 五、各音源可行性（据实评估）

| 音源 | 登录方式 | 接口可得性 | 风险 |
|---|---|---|---|
| 酷狗概念版 | 扫码（已实现） | 已有 24 个接口 | 无，现状 |
| 网易云音乐 | 二维码 / 手机号 | 社区有成熟逆向实现（weapi/eapi），公开资料多 | 加密参数（`params`/`encSecKey`）需实现 AES+RSA，约 400 行；接口有风控 |
| QQ 音乐 | 二维码 / Cookie 导入 | 公开资料较多，`uin`+`qqmusic_key` cookie 即可 | 签名参数复杂，音质与 VIP 绑定 |
| 汽水音乐 | 未公开 | **无公开资料**，只能抓包 | **风险最高**，你朋友手上的 API 是唯一来源 |
| 酷狗音乐（非概念版） | 扫码 | 与概念版域名/接口不同，需重新探测 | 中，可参考概念版结构 |

**结论：网易云和 QQ 音乐可以自己啃下来，汽水音乐必须等你朋友的 API，酷狗音乐是工作量问题不是难度问题。**

---

## 六、施工顺序（建议）

| 阶段 | 内容 | 预估 |
|---|---|---|
| P0 | **前置**：分类栏改可横向滑动 + 「新版推送」开关 | 上一轮欠的，必须先做完 |
| P1 | `Track.sourceId` + `SourceRegistry` + 引擎按源解析 | 半天，不动 UI，可独立验证 |
| P2 | UI：右侧箭头 + 顶部源名 + 我的页音源行 | 一天 |
| P3 | 第二个源（建议先做网易云）跑通登录/搜索/播放 | 两天 |
| P4 | 预取 + `AudioPlayer` move 语义 + 跨源队列 | 一天 |
| P5 | QQ 音乐 | 两天 |
| P6 | 酷狗音乐 | 一天 |
| P7 | 汽水音乐 | 等 API |

**P1 是关键路径**：它不改任何 UI，只改数据与引擎，做完就能用「队列里混两个源的歌」来验证，风险最低。

---

## 七、我不会替你做的决定

1. **音质档位怎么映射**：各源命名不同（标准/较高/极高/无损 vs 128/320/flac），需要一个统一枚举，具体数值得你定。
2. **切源时队列是否清空**：我建议保留（你的需求是跨源），但要在「我的」里给开关。
3. **未登录的源是否显示在箭头列表里**：建议显示但置灰，点了引导登录。

---

## 八、前置依赖提醒

上一轮的「红心/探索/小众 改可滑动 + 新版推送开关」**还没实现**。本方案第三节的 UI 布局（源名压在分类栏上方）依赖分类栏最终高度，所以 **P0 必须先落地**，否则箭头和源名的垂直位置还要再调一次。
