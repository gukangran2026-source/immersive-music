// 世界内 3D 歌词（游戏渲染管线版）
//
// 技术路径由 test3d 验证通过，要点必须原样保留：
//   1. hook 的是 RenderLevel，不是 RenderMesh
//   2. 先执行完游戏原函数，之后才插入我们的几何
//   3. tessellator 从 [ctx+0xB0] 取，ctx 是 RenderLevel 的第 2 个参数
//   4. colors 从 [ctx+0x30] 取，绘制期间必须临时置 1.0，结束后还原
//   5. 顶点提交值是【世界坐标 − 相机位置】
//   6. 材质用 name_tag_depth_tested（无纹理、写深度的纯色材质）
//
// 歌词行为：一句歌词只在“生成的那一刻”锚定到世界坐标并面向当时的玩家，
// 之后就是世界里的一块牌子，不跟随镜头。新的一句出现时，旧的淡出消失。

#include "WorldMesh.hpp"

#include <android/log.h>
#include <dlfcn.h>

#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <deque>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

#define STB_TRUETYPE_IMPLEMENTATION
#include "stb_truetype.h"

namespace musicmod {
namespace {

constexpr const char *kTag = "MusicMod";

// ───────── 签名（Minecraft 1.26.62.x / Build ID c60fa329…）─────────
constexpr const char *kSigRender =
    "FF 83 07 D1 EE AB 00 FD ED 33 16 6D EB 2B 17 6D E9 23 18 6D FD 7B 19 A9 "
    "FC 67 1A A9 F8 5F 1B A9";
constexpr const char *kSigTick =
    "E8 0F 19 FC FD 7B 01 A9 FC 6F 02 A9 FA 67 03 A9 F8 5F 04 A9 F6 57 05 A9 "
    "F4 4F 06 A9 FD 43 00 91 FF C3 09 D1 54 D0 3B D5 F3 03 00 AA 88 16 40 F9";
constexpr const char *kSigBegin =
    "FD 7B BC A9 F8 5F 01 A9 F6 57 02 A9 F4 4F 03 A9 FD 03 00 91 08 60 4A 39 "
    "09 54 49 39 08 01 09 2A";
constexpr const char *kSigColor =
    "E8 6F A8 52 0C 50 49 39 04 01 27 1E 00 08 24 1E 21 08 24 1E 42 08 24 1E "
    "63 08 24 1E";
constexpr const char *kSigVertex =
    "FF C3 02 D1 EA 1B 00 FD E9 23 04 6D FD 7B 05 A9 FC 6F 06 A9 FA 67 07 A9 "
    "F8 5F 08 A9 F6 57 09 A9 F4 4F 0A A9 "
    "FD 43 01 91 "
    "5B D0 3B D5 68 17 40 F9 E8 17 00 F9 08 90 42 B9 09 94 42 B9 1F 01 09 6B "
    "C0 7A 00 54 08 05 00 11 09 40 48 39 FA 03 00 AA 08 90 02 B9";
constexpr const char *kSigMesh =
    "FD 7B BC A9 FC 5F 01 A9 F6 57 02 A9 F4 4F 03 A9 FD 03 00 91 FF C3 09 D1 "
    "57 D0 3B D5 F6 03 00 AA";
constexpr const char *kSigMaterial =
    "A0 1B 05 F0 00 80 38 91 A1 83 00 D1 A2 43 01 D1 E4 83 01 91 E3 03 14 AA "
    "25 00 80 52";

// 26.60.4 的同一个调用点：adrp/add 的目标改成了 #0x7e0（62 上是 #0xe20），
// 说明那个类里 MaterialGroup 成员的位置变了，所以签名也必须单独一套。
constexpr const char *kSigMaterial60 =
    "A0 1B 05 F0 00 80 1F 91 A1 83 00 D1 A2 43 01 D1 E4 83 01 91 E3 03 14 AA "
    "25 00 80 52";

// 玩家字段偏移（1.26.62.x）
constexpr std::size_t kOffRotation = 0x238;
constexpr std::size_t kOffWorld = 0x1F0;
// RenderLevel 里的对象偏移（参考项目验证过）
constexpr std::size_t kOffRendererPlayer = 0x430;
constexpr std::size_t kOffCamera = 0x614;
constexpr std::size_t kOffCtxTess = 0xB0;
constexpr std::size_t kOffCtxColors = 0x30;

// ───────── 排版与动画参数 ─────────
constexpr float kDist = 3.0f;        // 文字离相机的水平距离（格）
constexpr float kLift = 0.42f;       // 相对视线抬高（格）：屏幕中部偏上
// 字号固定：每像素对应多少格。任一字数下字形大小都一样，
// 不再用「整行宽度 / 像素数」反算，否则字数越多字越小。
constexpr float kPxSize = 0.0075f;
constexpr float kMaxW = 5.2f;        // 单行最大宽度，超出的部分不画（避免铺满屏幕）
constexpr float kThick = 0.012f;     // 每个像素盒子的厚度（格）
constexpr int kMaxPanels = 3;        // 同时最多保留几块（当前 + 正在消失的）
constexpr long long kEnterMs = 420;  // 出场时长
constexpr long long kExitMs = 620;   // 消失时长（比出场短，减少新旧重叠时间）

struct Vec3 {
  float x = 0;
  float y = 0;
  float z = 0;
};

inline Vec3 add(Vec3 a, Vec3 b) { return {a.x + b.x, a.y + b.y, a.z + b.z}; }
inline Vec3 sub(Vec3 a, Vec3 b) { return {a.x - b.x, a.y - b.y, a.z - b.z}; }
inline Vec3 scale(Vec3 a, float s) { return {a.x * s, a.y * s, a.z * s}; }
inline float mag2(Vec3 a) { return a.x * a.x + a.y * a.y + a.z * a.z; }
inline Vec3 norm(Vec3 a) {
  const float d = std::sqrt(mag2(a));
  return d > 1e-5f ? scale(a, 1.0f / d) : Vec3{0, 0, -1};
}
inline Vec3 cross(Vec3 a, Vec3 b) {
  return {a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x};
}
inline bool validPtr(const void *p) {
  const auto n = reinterpret_cast<std::uintptr_t>(p);
  return n > 0x10000 && (n % 8) == 0;
}
template <class T> inline T peek(void *base, std::size_t off) {
  T v{};
  std::memcpy(&v, static_cast<char *>(base) + off, sizeof(T));
  return v;
}

// ───────── 游戏函数指针 ─────────
using RenderFn = void (*)(void *, void *, void *);
using TessBeginFn = void (*)(void *, void *, int, int, int);
using TessColorFn = void (*)(void *, float, float, float, float);
using TessVertexFn = void (*)(void *, float, float, float);
using RenderMeshFn = void (*)(void *, void *, void *, char *);
using TickFn = void (*)(void *);

TessBeginFn gTessBegin = nullptr;
TessColorFn gTessColor = nullptr;
TessVertexFn gTessVertex = nullptr;
RenderMeshFn gRenderMesh = nullptr;
RenderFn gOrigRender = nullptr;
TickFn gOrigTick = nullptr;
// InGamePlayScreen::render 的原始函数。
// 它有 4 个参数（x0~x3），具体类型没确认，所以只做原样转发。
using UiRenderFn = void (*)(void *, void *, void *, void *);
UiRenderFn gOrigUiRender = nullptr;
std::atomic<std::uint64_t> gUiRenderCalls{0};

// ───────── 运行时状态 ─────────
struct Pose {
  Vec3 position{};
  float pitch = 0.0f;
  float yaw = 0.0f;
  std::uintptr_t world = 0;
  long long time = 0;
};
std::mutex gPoseMutex;
Pose gPose;
std::atomic<std::uintptr_t> gPoseWorld{0};
std::atomic<long long> gPoseTime{0};

std::atomic<bool> gEnabled{false};
std::atomic<bool> gReady{false};
std::atomic<long long> gLastDrawMs{0};
std::atomic<int> gDiag{0};
std::atomic<int> gFrame{0};
void *gMaterialGroup = nullptr;

// 材质
struct HashedString {
  std::uint64_t hash = 0;
  std::string value;
  mutable const HashedString *lastMatch = nullptr;
  explicit HashedString(const char *s) : value(s) {
    std::uint64_t h = 0xCBF29CE484222325ULL;
    for (const unsigned char *p = reinterpret_cast<const unsigned char *>(s);
         *p != 0; ++p) {
      h = static_cast<std::uint64_t>(*p) ^ (h * 0x100000001B3ULL);
    }
    hash = h;
  }
};
using MaterialPtr = std::shared_ptr<void>;
using GetMaterialFn = MaterialPtr (*)(void *, const HashedString *);
std::mutex gMatMutex;
MaterialPtr gMaterial;
std::atomic<long long> gMatRetryAt{0};
// 歌词要不要被方块遮挡。true 时换成不测深度的 name_tag，穿墙可见。
std::atomic<bool> gThroughWall{false};
// 最后一次游戏 tick 的时刻（毫秒）。单机暂停时 NormalTick 会停，
// UI 侧据此判断「玩家是不是正停在暂停界面」。
std::atomic<long long> gLastTickMs{0};

// 日志
std::mutex gLogMutex;
FILE *gLog = nullptr;

// 待显示的文字（HudUi 每帧送进来）
std::mutex gWantMutex;
std::string gWantText;
long long gWantStartMs = 0;
long long gWantEndMs = 0;
std::atomic<bool> gWantDirty{false};

// 当前播放位置（已扣除歌词延迟），用于卡拉 OK 逐字高亮
std::atomic<long long> gPlayPosMs{-1};
// 自适应：跑动时把歌词推远
// 自适应强度：0 = 关，1 = 最大（最多后移 4 格）。
// 原来只有开关、固定后移 1.6 格，玩家反馈「几乎看不出来」。
std::atomic<float> gAdaptive{0.0f};
// 逐字显示：唱到第几个字就只画到第几个字。
// 像素位置在生成时已按整句排好，所以后半句是「在原地冒出来」，
// 不会因为字数变化而重排。
std::atomic<bool> gRevealWords{false};
// 逐字弹出（Q 弹）：字出现瞬间放大再收回。
std::atomic<bool> gWordPop{false};
// 逐字抖动：每个字小幅随机位移。
std::atomic<bool> gWiggle{false};
// 相邻字时间太近就合并成一批放出。
std::atomic<bool> gMergeChars{false};
// 每个字的开始时间（毫秒，音频时间轴）。来自增强型 LRC 的 
// <offset,duration> 标签，和大面板逐字高亮用的是同一套数据。
// 空表示这首歌词没有逐字时间，回退到按字数均分。
std::mutex gCharTimeMutex;
std::vector<long long> gCharStarts;
std::atomic<float> gSpeed{0.0f};  // 玩家速度（格/秒）
std::atomic<int> gDiagLyric{0};   // 卡拉 OK 诊断日志计数
float gBuiltPx = 0.0f;            // 上次重建点阵时用的字号

// 可运行时调整的排版参数（设置面板会改这些）
struct Layout {
  float dist = kDist;      // 距离
  float lift = kLift;      // 高度
  float spreadH = 1.25f;   // 水平随机范围（格）
  float spreadV = 0.45f;   // 垂直随机范围（格）
  float pxSize = kPxSize;  // 字号（每像素多少格）
};
std::mutex gLayoutMutex;
Layout gLayout;

long long nowMs() {
  using namespace std::chrono;
  return duration_cast<milliseconds>(steady_clock::now().time_since_epoch())
      .count();
}

void logLine(const std::string &text) {
  std::lock_guard<std::mutex> lock(gLogMutex);
  __android_log_print(ANDROID_LOG_INFO, kTag, "%s", text.c_str());
  if (gLog == nullptr) {
    return;
  }
  std::fwrite(text.data(), 1, text.size(), gLog);
  std::fflush(gLog);
}

std::string num(double v) {
  char buf[32];
  std::snprintf(buf, sizeof(buf), "%.3f", v);
  return std::string(buf);
}

std::string hexPtr(const void *p) {
  char buf[24];
  std::snprintf(buf, sizeof(buf), "0x%llx",
                static_cast<unsigned long long>(reinterpret_cast<std::uintptr_t>(p)));
  return std::string(buf);
}

// ───────── 材质解析 ─────────
void resolveMaterial() {
  if (gMaterial) {
    return;
  }
  std::unique_lock<std::mutex> lock(gMatMutex, std::try_to_lock);
  if (!lock.owns_lock()) {
    return;
  }
  if (gMaterial || !validPtr(gMaterialGroup)) {
    return;
  }
  if (nowMs() < gMatRetryAt.load(std::memory_order_relaxed)) {
    return;
  }
  auto **table = reinterpret_cast<void **>(*reinterpret_cast<void **>(gMaterialGroup));
  if (!validPtr(table) || !validPtr(table[2])) {
    gMatRetryAt.store(nowMs() + 1000, std::memory_order_relaxed);
    return;
  }
  auto fn = reinterpret_cast<GetMaterialFn>(table[2]);
  // 顺序决定用哪个材质：带 _depth_tested 的会被方块正确遮挡，
  // 不带的那份不测深度，永远画在景物前面。
  static const char *kDepthFirst[] = {"name_tag_depth_tested", "name_tag",
                                      "selection_box"};
  static const char *kThroughFirst[] = {"name_tag", "name_tag_depth_tested",
                                        "selection_box"};
  const char **names = gThroughWall.load() ? kThroughFirst : kDepthFirst;
  // names 现在是「指向两个静态数组之一的指针」，不能再做范围 for，
  // 改成按下标遍历，三个候选都试一遍。
  for (int ni = 0; ni < 3; ++ni) {
    HashedString key(names[ni]);
    MaterialPtr m = fn(gMaterialGroup, &key);
    if (m) {
      gMaterial = m;
      logLine(std::string("材质已获取: ") + names[ni] + "\n");
      return;
    }
  }
  logLine("材质获取失败，1 秒后重试\n");
  gMatRetryAt.store(nowMs() + 1000, std::memory_order_relaxed);
}

// ───────── 字体 → 点阵 ─────────
std::vector<unsigned char> gFontData;
stbtt_fontinfo gFont{};
bool gFontReady = false;

bool loadFont() {
  if (gFontReady) {
    return true;
  }
  const char *paths[] = {"/system/fonts/NotoSansCJK-Regular.ttc",
                         "/system/fonts/NotoSansSC-Regular.ttf",
                         "/system/fonts/DroidSans.ttf"};
  for (const char *path : paths) {
    FILE *f = std::fopen(path, "rb");
    if (f == nullptr) {
      continue;
    }
    std::fseek(f, 0, SEEK_END);
    const long size = std::ftell(f);
    std::fseek(f, 0, SEEK_SET);
    if (size <= 0) {
      std::fclose(f);
      continue;
    }
    std::vector<unsigned char> data(static_cast<std::size_t>(size));
    const std::size_t got = std::fread(data.data(), 1, data.size(), f);
    std::fclose(f);
    if (got != data.size()) {
      continue;
    }
    int chosen = -1;
    for (int idx = 0; idx < 12; ++idx) {
      const int off = stbtt_GetFontOffsetForIndex(data.data(), idx);
      if (off < 0) {
        break;
      }
      stbtt_fontinfo probe;
      if (!stbtt_InitFont(&probe, data.data(), off)) {
        continue;
      }
      if (chosen < 0) {
        chosen = off;
      }
      if (stbtt_FindGlyphIndex(&probe, 0x4E2D) != 0) {
        chosen = off;
        break;
      }
    }
    if (chosen < 0) {
      continue;
    }
    if (!stbtt_InitFont(&gFont, data.data(), chosen)) {
      continue;
    }
    gFontData.swap(data);
    gFontReady = true;
    logLine("字体已加载: " + std::string(path) + "\n");
    return true;
  }
  logLine("字体加载失败\n");
  return false;
}

struct Pixel {
  float x = 0;
  float y = 0;
  int charIdx = 0;  // 属于第几个字符，卡拉 OK 逐字高亮用
  // 字形覆盖度 0..255。stb_truetype 光栅化出来本来就是这张 8 位灰度图，
  // 原来只用阈值二值化，等于把抗锯齿信息整个扔掉，
  // 每个像素画成实心方块，边缘必然是台阶。
  unsigned char a = 255;
};

// UTF-8 → 码点序列
std::vector<unsigned int> utf8ToCps(const std::string &text) {
  std::vector<unsigned int> cps;
  for (std::size_t i = 0; i < text.size();) {
    const unsigned char c = static_cast<unsigned char>(text[i]);
    unsigned int cp = c;
    int len = 1;
    if ((c & 0x80) == 0) {
      cp = c;
    } else if ((c & 0xE0) == 0xC0) {
      cp = c & 0x1F;
      len = 2;
    } else if ((c & 0xF0) == 0xE0) {
      cp = c & 0x0F;
      len = 3;
    } else {
      cp = c & 0x07;
      len = 4;
    }
    for (int k = 1; k < len && i + static_cast<std::size_t>(k) < text.size();
         ++k) {
      cp = (cp << 6) |
           (static_cast<unsigned char>(text[i + static_cast<std::size_t>(k)]) &
            0x3F);
    }
    cps.push_back(cp);
    i += static_cast<std::size_t>(len);
  }
  return cps;
}

// 把码点切成「词」：中文每字一词，连续 ASCII 字母/数字算一个词。
// out 里存每个码点所属的词序号，返回词总数。
// 空格不单独成词，挂在前一个词上，避免「一个空格占掉一个显示单位」。
int wordIndexOfCps(const std::vector<unsigned int> &cps,
                   std::vector<int> &out) {
  out.clear();
  out.reserve(cps.size());
  int word = -1;
  bool prevAsciiWord = false;
  for (unsigned int cp : cps) {
    const bool isSpace = (cp == ' ' || cp == 0x09 || cp == 0x3000);
    if (isSpace) {
      out.push_back(word < 0 ? 0 : word);
      prevAsciiWord = false;
      continue;
    }
    const bool isAsciiWord = (cp >= '0' && cp <= '9') ||
                             (cp >= 'a' && cp <= 'z') ||
                             (cp >= 'A' && cp <= 'Z') || cp == 0x27;
    if (!(isAsciiWord && prevAsciiWord)) {
      ++word;  // 新词
    }
    out.push_back(word < 0 ? 0 : word);
    prevAsciiWord = isAsciiWord;
  }
  return (word < 0) ? 0 : (word + 1);
}

// 一行文字 → 点阵（相对文字中心的偏移，单位格）
// 某个 3D 距离下，屏幕水平方向还能容纳多宽的文字（世界单位）。
// 水平视野按 70 度估算，0.92 留边距，避免字贴着屏幕边缘。
// 用于「放不下就换行」的每行宽度上限。
float maxWidthFromDist(float dist) {
  const float d = (dist > 0.1f) ? dist : 0.1f;
  return 2.0f * d * 0.7002f * 0.92f;
}

bool buildMesh(const std::string &text, std::vector<Pixel> &out, float &stepOut,
               int &charCountOut, float pxSize, float maxWidthUnits) {
  if (!loadFont() || text.empty()) {
    return false;
  }
  // 原来固定 30：一个中文字只光栅化到 30 像素高，再二值化成方块，
  // 笔画细节基本丢光，看着就是一团糊。
  // 提到 44 后笔画能分得开；配合下面把 stepPerPx 同比折回，
  // 字在世界的总大小保持不变，只是格子变细。
  constexpr float kRasterSize = 44.0f;
  constexpr float kLegacyRaster = 30.0f;
  const float size = kRasterSize;
  const float scale = stbtt_ScaleForPixelHeight(&gFont, size);
  const std::vector<unsigned int> cps = utf8ToCps(text);
  // 逐词显示：先把码点归成词。词序号贯穿所有行，换行不重排。
  std::vector<int> wordOf;
  const int wordCount = wordIndexOfCps(cps, wordOf);

  int ascent = 0, descent = 0, lineGap = 0;
  stbtt_GetFontVMetrics(&gFont, &ascent, &descent, &lineGap);
  const int lineH = static_cast<int>((ascent - descent) * scale) + 2;
  std::vector<float> adv;
  adv.reserve(cps.size());
  for (unsigned int cp : cps) {
    int a = 0, lsb = 0;
    stbtt_GetCodepointHMetrics(&gFont, static_cast<int>(cp), &a, &lsb);
    adv.push_back(a * scale);
  }
  // 光栅化像素变多，每像素对应的世界尺寸要同比缩小，
  // 否则整行字会被放大 kRasterSize/kLegacyRaster 倍。
  const float stepPerPx = ((pxSize > 0.0001f) ? pxSize : kPxSize) *
                          (kLegacyRaster / kRasterSize);
  // 每行允许的最大像素宽度。maxWidthUnits<=0 时退回旧上限。
  int maxPx = 0;
  if (maxWidthUnits > 0.01f) {
    maxPx = static_cast<int>(maxWidthUnits / stepPerPx);
  }
  if (maxPx <= 0) {
    maxPx = static_cast<int>(kMaxW / stepPerPx);
  }
  if (maxPx < 8) {
    maxPx = 8;
  }

  // 分行：按词累加宽度，放不下就换到下一行。
  std::vector<int> lineBegin;
  lineBegin.push_back(0);
  {
    const int n = static_cast<int>(cps.size());
    int a2 = 0;
    float lineW = 0.0f;
    while (a2 < n) {
      const int w = wordOf[static_cast<std::size_t>(a2)];
      int b2 = a2;
      float wordW = 0.0f;
      while (b2 < n && wordOf[static_cast<std::size_t>(b2)] == w) {
        wordW += adv[static_cast<std::size_t>(b2)];
        ++b2;
      }
      // 行首不换行：单词本身比整行还宽时强制放在本行，
      // 否则会无限换行、行行只有一个词。
      if (lineW > 0.0f && (lineW + wordW) > static_cast<float>(maxPx)) {
        lineBegin.push_back(a2);
        lineW = 0.0f;
      }
      lineW += wordW;
      a2 = b2;
    }
  }
  const int lineCount = static_cast<int>(lineBegin.size());
  // 行距略大于字高，两行之间不至于粘连。
  const float lineStepPx = lineH * 1.10f;

  out.clear();
  // 预留一个上界，避免长句逐行 push 时反复扩容（扩容会整块拷贝）。
  out.reserve(static_cast<std::size_t>(maxPx) *
              static_cast<std::size_t>(lineH) *
              static_cast<std::size_t>(lineCount) / 6 +
              64);
  for (int li = 0; li < lineCount; ++li) {
    const int cBegin = lineBegin[static_cast<std::size_t>(li)];
    const int cEnd = (li + 1 < lineCount)
                         ? lineBegin[static_cast<std::size_t>(li + 1)]
                         : static_cast<int>(cps.size());
    float lineW = 0.0f;
    for (int q = cBegin; q < cEnd; ++q) {
      lineW += adv[static_cast<std::size_t>(q)];
    }
    const int rowW = static_cast<int>(lineW) + 4;
    if (rowW <= 1) {
      continue;
    }
    std::vector<unsigned char> alpha(
        static_cast<std::size_t>(rowW) * static_cast<std::size_t>(lineH), 0);
    // 词序号图：多行时不同行的 x 会重叠，用一张 x 表分不清是哪一行的哪个词，
    // 所以光栅化时直接把词号写进像素。
    // 用 unsigned short 而不是 int：这张图和 alpha 图一样大，
    // 每行都新分配，int 会让长句的分配/清零开销翻倍，直接拖慢生成。
    // 词数不可能超过 65535，short 足够。
    std::vector<unsigned short> owner(
        static_cast<std::size_t>(rowW) * static_cast<std::size_t>(lineH), 0xFFFF);
    float penX = 2.0f;
    for (int q = cBegin; q < cEnd; ++q) {
      const unsigned int cp = cps[static_cast<std::size_t>(q)];
      const int ownerIdx = wordOf[static_cast<std::size_t>(q)];
      int gw = 0, gh = 0, gx = 0, gy = 0;
      unsigned char *bmp = stbtt_GetCodepointBitmap(
          &gFont, scale, scale, static_cast<int>(cp), &gw, &gh, &gx, &gy);
      if (bmp != nullptr) {
        const int ox = static_cast<int>(penX) + gx;
        const int oy = static_cast<int>(ascent * scale) + gy;
        for (int py = 0; py < gh; ++py) {
          for (int px = 0; px < gw; ++px) {
            const int dx = ox + px;
            const int dy = oy + py;
            if (dx < 0 || dx >= rowW || dy < 0 || dy >= lineH) {
              continue;
            }
            const std::size_t off =
                static_cast<std::size_t>(dy) * static_cast<std::size_t>(rowW) +
                static_cast<std::size_t>(dx);
            const unsigned char a = bmp[py * gw + px];
            if (a > alpha[off]) {
              alpha[off] = a;
              owner[off] = static_cast<unsigned short>(ownerIdx);
            }
          }
        }
        stbtt_FreeBitmap(bmp, nullptr);
      }
      penX += adv[static_cast<std::size_t>(q)];
    }
    // 垂直方向整体居中：第 li 行相对中线偏移。
    // 世界 y 向上为正，而 li 越大表示越靠下的一行，
    // 所以偏移要取反，否则第 2 行会排到第 1 行上面去。
    const float lineOffsetPx =
        ((static_cast<float>(lineCount) - 1.0f) * 0.5f - static_cast<float>(li)) *
        lineStepPx;
    const float cx = static_cast<float>(rowW) * 0.5f;
    const float cy = static_cast<float>(lineH) * 0.5f;
    for (int y = 0; y < lineH; ++y) {
      for (int x = 0; x < rowW; ++x) {
        // 不再二值化：只要覆盖度不是几乎为 0 就保留，把值带进去。
        // 门槛取 32（约 12%）—— 再低的像素画出来也看不见，只会白增几何。
        const std::size_t off =
            static_cast<std::size_t>(y) * static_cast<std::size_t>(rowW) +
            static_cast<std::size_t>(x);
        const unsigned char cov = alpha[off];
        if (cov < 32) {
          continue;
        }
        Pixel p;
        p.a = cov;
        p.x = (static_cast<float>(x) - cx) * stepPerPx;
        // 屏幕 y 向下、世界 y 向上，所以要取反。
        p.y = (cy - static_cast<float>(y) + lineOffsetPx) * stepPerPx;
        p.charIdx = (owner[off] == 0xFFFF) ? 0 : static_cast<int>(owner[off]);
        out.push_back(p);
      }
    }
  }
  stepOut = stepPerPx;
  charCountOut = wordCount;
  return !out.empty();
}

// 给每个像素算一个稳定的伪随机数（0..1）。
// 用像素自身坐标做种子，同一块面板每一帧都得到同样的方向，
// 所以炸开时是「四散」而不是「乱跳」。
float hashUnit(float a, float b, int salt) {
  std::uint32_t h =
      static_cast<std::uint32_t>(static_cast<std::int32_t>(a * 1000.0f)) *
      73856093u;
  h ^= static_cast<std::uint32_t>(static_cast<std::int32_t>(b * 1000.0f)) *
       19349663u;
  h ^= static_cast<std::uint32_t>(salt) * 83492791u;
  h ^= h >> 13;
  h *= 0x5bd1e995u;
  h ^= h >> 15;
  return static_cast<float>(h & 0xFFFFu) / 65535.0f;
}

// ───────── 歌词面板 ─────────
struct Panel {
  std::string text;
  std::vector<Pixel> pixels;
  float step = 0.0f;
  int charCount = 0;          // 这句共几个字符（卡拉 OK 均分时间用）
  long long lineStartMs = 0;  // 这句在音频时间轴上的起点
  long long lineEndMs = 0;    // 这句的终点（其实是「下一行的开始」）
  // 这句「真正唱完」的时刻。消失判定必须用它，不能用 lineEndMs：
  // lineEndMs 是下一行的开始，中间可能夹着几十秒间奏，
  // 拿它做基准会让「唱完 5 秒消失」永远等不到。
  long long sungEndMs = 0;
  // 这句专属的逐字时间戳。必须存在面板里而不是用全局那份：
  // 新旧两句会同时存在（旧的正在消失），用全局的会被新句覆盖，
  // 旧面板拿新句的时间戳去比，只会匹配到一个字，表现为
  // 「消失时只有第一个字的位置有粒子」。
  std::vector<long long> charStarts;
  // 哪些词的时间是真实锚点（1=真实，0=插值/外推补出来的）。
  // 合并逻辑必须只看真实锚点：插值出来的间隔往往很小，
  // 拿它判断「唱得快」会把整段尾部一次吃掉。
  std::vector<char> charReal;
  // 每个字「第一次被画出来」的时间。弹出动画必须用它而不是 charStarts：
  // 开相邻字合并时几个字同帧放出，它们各自的时间戳早就过去了，
  // 用时间戳算动画会瞬间结束，看起来就是「没有特效」。
  std::vector<long long> charShownAt;
  bool builtReveal = false;   // 生成时是否开着逐字模式
  // 已经揭示到第几个词。只增不减：位置校正会让 sung 往回跳，
  // 不钉住的话刚出来的词会又消失，表现为闪烁。
  int revealed = 0;
  Vec3 anchor{};   // 世界坐标锚点（文字中心）
  Vec3 right{};
  Vec3 up{};
  Vec3 normal{};
  long long bornAt = 0;
  long long dieAt = 0;  // 0 表示还活着
  float builtPxSize = 0.0f;  // 生成时的字号（已含距离补偿，用于检测重建）
  // 自适应把字推远后，为了让屏幕上大小不变，点阵按同比例放大。
  // 这个倍率必须单独记住：字号滑块变化会重建点阵，
  // 重建时要乘回同一个倍率，否则字会突然缩小到 1/N。
  float pxRatio = 1.0f;
  // 注意这里存的是生成时的「滑块值」，不是含自适应位移的实际距离。
  // 锚点已经把自适应位移算进去了，绘制时的 distDelta 只该反映滑块变化。
  float builtDist = 0.0f;
};

std::mutex gPanelMutex;
std::deque<Panel> gPanels;

// 生成一块新面板，位置由“当时”的相机与朝向决定，之后固定不动
void spawnPanel(const std::string &text, const Vec3 &cam, const Vec3 &fwd,
                long long now, long long lineStartMs, long long lineEndMs) {
  Layout layout;
  {
    std::unique_lock<std::mutex> lk(gLayoutMutex, std::try_to_lock);
    if (lk.owns_lock()) {
      layout = gLayout;
    }
  }

  Panel p;
  p.text = text;
  p.lineStartMs = lineStartMs;
  p.lineEndMs = lineEndMs;
  // 逐字时间戳随面板一起固化，并记下生成时是否开着逐字模式：
  // 开关中途切换不会让已经在飞的旧面板错乱。
  {
    std::lock_guard<std::mutex> lk(gCharTimeMutex);
    // 时间戳按词聚合：每个词取它第一个字的时间。
    // 3D 侧按词判定「唱到哪」，所以这里必须先换成词级，
    // 否则词序号会和字符序号错位，出现「字跳着出」。
    {
      const std::vector<unsigned int> cps = utf8ToCps(text);
      std::vector<int> wordOf;
      const int nw = wordIndexOfCps(cps, wordOf);
      const int total = std::max(1, nw);
      std::vector<long long> words(static_cast<std::size_t>(total), 0);
      std::vector<char> seen(static_cast<std::size_t>(total), 0);
      int got = 0;
      for (std::size_t i = 0; i < wordOf.size() && i < gCharStarts.size();
           ++i) {
        const int w = wordOf[i];
        if (w >= 0 && w < total && !seen[static_cast<std::size_t>(w)]) {
          words[static_cast<std::size_t>(w)] = gCharStarts[i];
          seen[static_cast<std::size_t>(w)] = 1;
          ++got;
        }
      }
      // 必须每个词都拿到真实时间才采用。
      // 普通 LRC 没有增强标签，gCharStarts 是空的；
      // 如果这时还按词数填一张全 0 的表，3D 侧会认为「所有词到 0 毫秒就该出现」，
      // 整句会一次性全放出来 —— 看着像开了合并，其实是时间戳缺失。
      // 这时宁可清空，让 3D 侧退回「按整句时长均分」，至少还能逐词推进。
      // 还要校验时间戳是不是属于这一句。
      // P: 文本和时间戳是两次独立加锁送过来的，绘制线程可能正好在两次
      // 调用之间生成面板 —— 那样拿到的是上一句的时间戳。上一句的时间都
      // 早于当前播放位置，所有词会被判定成「已到时间」，整句一次性放出来，
      // 看着就像根本没做逐词。
      // 正常情况下第一个词的时间 = 句首 + 偏移（偏移 >= 0），
      // 所以允许的下界是「句首稍微往前一点」，上界给足前奏的余量。
      bool sane = true;
      long long firstAnchor = -1;
      int firstI2 = -1;
      int lastI2 = -1;
      long long lastT2 = 0;
      for (int i = 0; i < total; ++i) {
        if (!seen[static_cast<std::size_t>(i)]) {
          continue;
        }
        const long long t = words[static_cast<std::size_t>(i)];
        if (firstI2 < 0) {
          firstI2 = i;
          firstAnchor = t;
        }
        if (lastI2 >= 0 && t < lastT2) {
          sane = false;   // 时间倒序，整句不可信
        }
        lastT2 = t;
        lastI2 = i;
      }
      if (firstAnchor >= 0 &&
          (firstAnchor < lineStartMs - 50 || firstAnchor > lineStartMs + 3000)) {
        sane = false;
      }
      // 采纳门槛。1.53 只要求 got > 0，结果稀疏锚点也走时间戳路径：
      // 平均步长被压到 80ms，尾部整段按 80ms 排，
      // 再被「间隔 < 120ms 就合并」的循环一次吃完，后半句瞬间全出。
      // 现在要求：至少两个锚点、时间单调、首锚点最多缺两个词、
      // 末锚点覆盖到 3/4 之后；否则整句退回均分。
      if (got < 2 || firstI2 > 2 || lastI2 < (total * 3) / 4) {
        sane = false;
      }
      if (got > 0 && sane) {
        // 缺的词用相邻锚点线性插值补上，不再整体退回均分。
        // 均分不知道句尾后面还夹着多长的间奏，唱快的段落会被摊慢。
        int prevI = -1;
        long long prevT = 0;
        for (int i = 0; i < total; ++i) {
          if (!seen[static_cast<std::size_t>(i)]) {
            continue;
          }
          const long long cur = words[static_cast<std::size_t>(i)];
          if (prevI >= 0 && i - prevI > 1) {
            const long long step = (cur - prevT) / (i - prevI);
            for (int k = prevI + 1; k < i; ++k) {
              words[static_cast<std::size_t>(k)] = prevT + step * (k - prevI);
            }
          }
          prevI = i;
          prevT = cur;
        }
        // 平均步长（用于首尾外推）
        long long avgStep = 300;
        if (prevI > 0) {
          avgStep = (prevT - firstAnchor) / prevI;
        }
        if (avgStep < 80) {
          avgStep = 80;
        }
        if (prevI >= 0 && prevI < total - 1) {
          for (int k = prevI + 1; k < total; ++k) {
            words[static_cast<std::size_t>(k)] = prevT + avgStep * (k - prevI);
          }
        }
        if (firstAnchor >= 0) {
          int firstI = 0;
          while (firstI < total && !seen[static_cast<std::size_t>(firstI)]) {
            ++firstI;
          }
          if (firstI > 0) {
            for (int k = 0; k < firstI; ++k) {
              const long long v = firstAnchor - avgStep * (firstI - k);
              words[static_cast<std::size_t>(k)] =
                  std::max(lineStartMs, v);
            }
          }
        }
        p.charStarts = std::move(words);
        p.charReal.assign(static_cast<std::size_t>(total), 0);
        for (int i = 0; i < total; ++i) {
          if (seen[static_cast<std::size_t>(i)]) {
            p.charReal[static_cast<std::size_t>(i)] = 1;
          }
        }
      } else {
        // 锚点不足或时间不可信：整句退回均分。
        p.charStarts.clear();
        p.charReal.clear();
      }
      // 本句唱完的时刻。消失判定用它，逐字高亮仍用 lineEndMs。
      if (!p.charStarts.empty()) {
        const long long last = p.charStarts.back();
        long long wordLen = 300;
        if (p.charStarts.size() >= 2) {
          const long long gap =
              last - p.charStarts[p.charStarts.size() - 2];
          if (gap > 80 && gap < 2000) {
            wordLen = gap;
          }
        }
        p.sungEndMs = last + wordLen;
      } else {
        // 普通 LRC 没有逐字时间：按词数估。取 400ms/词偏慢一侧，
        // 宁可晚一点消失，也不要正在唱就被判死。
        const long long est =
            lineStartMs + static_cast<long long>(total) * 400;
        const long long floor3s = lineStartMs + 3000;
        long long v = std::max(est, floor3s);
        if (lineEndMs > lineStartMs && v > lineEndMs) {
          v = lineEndMs;
        }
        p.sungEndMs = v;
      }
      if (p.sungEndMs < lineStartMs) {
        p.sungEndMs = lineStartMs;
      }
      logLine("词时间戳: 词=" + std::to_string(total) +
              " 有效=" + std::to_string(got) +
              (p.charStarts.empty()
                   ? " 采用=均分"
                   : (got == total ? " 采用=时间戳" : " 采用=插值")) +
              " 句首=" + std::to_string(lineStartMs) +
              " 句尾=" + std::to_string(lineEndMs) +
              " 唱完=" + std::to_string(p.sungEndMs) + "\n");
    }
  }
  p.builtReveal = gRevealWords.load(std::memory_order_relaxed);
  // 每行宽度上限依赖「生成这一刻」的实际距离：自适应后移会让可用视野变宽，
  // 不先算出来就会误判要分几行。所以距离计算提到 buildMesh 之前。
  float extraDist = 0.0f;
  const float adapt = gAdaptive.load(std::memory_order_relaxed);
  if (adapt > 0.001f) {
    const float sp = gSpeed.load(std::memory_order_relaxed);
    // 4.6 格/秒起算（普通走路 4.317，刚好不触发），6.6 拉满。
    // 后移量 = 速度比 × 强度 × 8 格。
    const float t = std::min(1.0f, std::max(0.0f, (sp - 4.6f) / 2.0f));
    extraDist = t * adapt * 8.0f;
  }
  const float liveDist = layout.dist + extraDist;
  const float basePx = (layout.pxSize > 0.0005f) ? layout.pxSize : kPxSize;
  const float maxWidthUnits = maxWidthFromDist(liveDist);
  if (!buildMesh(text, p.pixels, p.step, p.charCount, basePx,
                 maxWidthUnits)) {
    logLine("点阵生成失败: " + text + "\n");
    return;
  }

  const Vec3 worldUp{0.0f, 1.0f, 0.0f};
  Vec3 f = fwd;
  // 视线接近垂直时叉乘会退化，夹一下
  if (f.y > 0.99f) {
    f.y = 0.99f;
  } else if (f.y < -0.99f) {
    f.y = -0.99f;
  }
  f = norm(f);
  p.normal = f;
  p.right = norm(cross(f, worldUp));
  p.up = cross(p.right, f);
  // 准星避让：面板底部要离开准星一段角度，否则正对着准星，
  // 瞄准的时候正好被自己的歌词挡住。
  // 最低抬高量 = 面板半高 + 8 度角在 dist 距离上的高度。
  float halfH = 0.0f;
  {
    float minY = 0.0f;
    float maxY = 0.0f;
    bool firstPx = true;
    for (const auto &px : p.pixels) {
      if (firstPx) {
        minY = maxY = px.y;
        firstPx = false;
      } else {
        minY = std::min(minY, px.y);
        maxY = std::max(maxY, px.y);
      }
    }
    halfH = (maxY - minY) * 0.5f;
  }
  // 原来 8 度：dist=6 时光这一项就要抬 0.84 格，再加上字号半高，
  // 字被推得永远贴在屏幕上半部分。收到 5 度，既躲开准星又不至于顶太高。
  // 自适应会把字往后推最多 8 格，所以抬高量必须按「实际距离」算。
  // 原来两处都用 layout.dist（基础距离），距离被推到 11 格时
  // 抬高量还是按 3 格算的，仰角从 20 度掉到 5 度，字直接沉到准星附近，
  // 甚至掉出视野下缘 —— 表现就是「歌词被吃掉了」。
  constexpr float kClearDeg = 5.0f;    // 准星上下这块区域不放字
  constexpr float kTopDeg = 20.0f;     // 再往上就贴屏幕顶部，视感很差
  constexpr float kPi2 = 3.14159265f / 180.0f;
  const float clearLift = std::tan(kClearDeg * kPi2) * liveDist + halfH;
  const float topLift = std::tan(kTopDeg * kPi2) * liveDist + halfH;
  const float useLift =
      std::min(std::max(layout.lift, clearLift), topLift);
  p.anchor = add(add(cam, scale(f, liveDist)), scale(worldUp, useLift));
  p.bornAt = now;
  // 透视投影下，字在屏幕上的大小与距离成反比。
  // 自适应把字推到 11 格时，如果字号不变，屏幕上只有 3 格时的 27%，
  // 看着就像「没了」。这里按距离同比放大，保证屏幕上的观感一致。
  const float distRatio =
      (layout.dist > 0.1f) ? (liveDist / layout.dist) : 1.0f;
  p.pxRatio = std::min(4.0f, std::max(1.0f, distRatio));
  p.builtPxSize = basePx * p.pxRatio;
  // 必须存滑块值而不是 liveDist。锚点 p.anchor 已经按 liveDist
  // （含自适应位移）算好了，distDelta 只该反映玩家拖滑块造成的距离变化。
  // 存 liveDist 会让 distDelta = 滑块值 - liveDist 成为负数，
  // 把已经退远的面板又拉回相机跟前，而字号还是放大的，
  // 结果就是贴着相机一块巨大文字，边缘全出视野 —— 看着像「歌词消失」。
  p.builtDist = layout.dist;

  // 位置在设定范围内随机，避免每句都长在同一个点上
  static thread_local std::uint32_t sSeed = 0x9E3779B9u;
  auto rnd01 = [&]() -> float {
    sSeed = sSeed * 1664525u + 1013904223u;
    return static_cast<float>((sSeed >> 9) & 0xFFFFu) / 65535.0f;
  };
  // 自适应开启时把随机散布收紧到 55%：
  // 强度拉满时字本来就退到 8 格外，再左右乱飘会跑到视野边上，读起来费劲。
  // 收紧以后字集中在正前方，跑动时也看得清。
  const float tight = (adapt > 0.001f) ? 0.55f : 1.0f;
  if (layout.spreadH > 0.001f) {
    p.anchor = add(p.anchor,
                   scale(p.right,
                         (rnd01() * 2.0f - 1.0f) * layout.spreadH * tight));
  }
  if (layout.spreadV > 0.001f) {
    // 原来是 0 ~ spreadV 的单向随机：平均会把这句整体抬高半个 spreadV。
    // 玩家把上下范围调大以后，字就全堆到屏幕上半部分了。
    // 改成以中心对称的随机，最后再整体夹进 [clearLift, topLift]，
    // 这样是「围绕设定高度散开」，而不是「从设定高度往上跑」。
    const float extra =
        (rnd01() * 2.0f - 1.0f) * layout.spreadV * 0.5f * tight;
    const float liftNow = p.anchor.y - cam.y - scale(f, liveDist).y;
    const float wanted =
        std::min(topLift, std::max(clearLift, liftNow + extra));
    p.anchor.y += wanted - liftNow;
  }

  // 和还活着的面板位置太近就抬高错开，避免站着不动时新旧两句完全叠在一起
  for (const auto &old : gPanels) {
    if (old.dieAt != 0) {
      continue;
    }
    // 1.2 格太近：实测新旧句间距会落到 40 像素（几乎重叠）。
    // 阈值提到 1.8 格，并把错开量加到 0.75 格。
    if (mag2(sub(p.anchor, old.anchor)) < 1.8f) {
      p.anchor.y += 0.75f;
      break;
    }
  }

  // 旧的全部标记为消失
  for (auto &old : gPanels) {
    if (old.dieAt == 0) {
      old.dieAt = now;
    }
  }
  gPanels.push_back(std::move(p));
  while (static_cast<int>(gPanels.size()) > kMaxPanels) {
    gPanels.pop_front();
  }
  logLine("新歌词面板: " + text + " 点数=" +
          std::to_string(gPanels.back().pixels.size()) + "\n");
}

// 计算某块面板当前的 alpha / 缩放 / 升降
float panelAnim(const Panel &p, long long now, float &scaleOut, float &liftOut,
                float &dieOut) {
  const long long age = now - p.bornAt;
  float a = 1.0f;
  float sc = 1.0f;
  float lift = 0.0f;
  dieOut = 0.0f;

  // 出场：淡入 + 从略小放大 + 自下而上浮起
  if (age < kEnterMs) {
    const float t = static_cast<float>(age) / static_cast<float>(kEnterMs);
    const float e = 1.0f - (1.0f - t) * (1.0f - t);  // ease-out
    a = e;
    sc = 0.88f + 0.12f * e;
    lift = (1.0f - e) * 0.18f;
  } else if (p.dieAt == 0) {
    // 活着且有轻微呼吸，避免死板
    const float t = static_cast<float>(age - kEnterMs) * 0.001f;
    lift = 0.012f * std::sin(t * 1.1f);
  }

  // 消失：炸成像素方块。
  // 这里只把进度交出去，具体每个像素往哪儿飞、缩小多少，
  // 在绘制循环里按像素坐标算，整块面搬动会有整体下拉的假感。
  if (p.dieAt > 0) {
    const long long d = now - p.dieAt;
    if (d >= kExitMs) {
      a = 0.0f;
    } else {
      const float t = static_cast<float>(d) / static_cast<float>(kExitMs);
      dieOut = t;
      const float e = t * t;  // ease-in：先慢后快，炸开更有力
      a *= (1.0f - e);
    }
  }

  scaleOut = sc;
  liftOut = lift;
  return a;
}

// 收集所有可见面板在“当前相机”下的绘制数据并提交
void drawPanels(void *ctx, void *cam3, void *renderer) {
  (void)renderer;
  if (!gEnabled.load(std::memory_order_relaxed) || !gReady.load()) {
    return;
  }
  if (gTessBegin == nullptr || gTessColor == nullptr || gTessVertex == nullptr ||
      gRenderMesh == nullptr) {
    return;
  }
  if (!validPtr(ctx)) {
    return;
  }

  // 世界门控：真的在世界里才画
  const auto world = gPoseWorld.load(std::memory_order_relaxed);
  const long long tickTime = gPoseTime.load(std::memory_order_relaxed);
  const long long now = nowMs();
  if (world == 0 || tickTime == 0 || (now - tickTime) > 1500) {
    return;
  }

  resolveMaterial();
  if (!gMaterial) {
    return;
  }

  void *tess = peek<void *>(ctx, kOffCtxTess);
  auto *colors = peek<float *>(ctx, kOffCtxColors);
  if (!validPtr(tess) || !validPtr(colors)) {
    if (gDiag.load() < 5 && gDiag.fetch_add(1) < 5) {
      logLine("E 取指针失败 tess=" + hexPtr(tess) + " colors=" + hexPtr(colors) +
              "\n");
    }
    return;
  }
  // 注意：rp + 0x614 直接就是相机坐标（3 个 float），不是指针。
  // 之前多解了一层，把 float 位模式当地址用，直接 SIGSEGV。
  const Vec3 cam = peek<Vec3>(cam3, kOffCamera);
  if (!std::isfinite(cam.x) || !std::isfinite(cam.y) || !std::isfinite(cam.z)) {
    if (gDiag.load() < 5 && gDiag.fetch_add(1) < 5) {
      logLine("E 相机值非法\n");
    }
    return;
  }

  Pose pose;
  {
    std::unique_lock<std::mutex> lock(gPoseMutex, std::try_to_lock);
    if (!lock.owns_lock()) {
      return;  // 抢不到就跳过这一帧，绝不阻塞渲染
    }
    pose = gPose;
  }

  constexpr float kPi = 3.14159265358979f;
  const float yawRad = pose.yaw * kPi / 180.0f;
  const float pitchRad = pose.pitch * kPi / 180.0f;
  const float cpd = std::cos(pitchRad);
  const Vec3 fwd{-std::sin(yawRad) * cpd, -std::sin(pitchRad), std::cos(yawRad) * cpd};

  // 新歌词到达 → 生成面板
  std::unique_lock<std::mutex> panelLock(gPanelMutex, std::try_to_lock);
  if (!panelLock.owns_lock()) {
    return;
  }
  if (gWantDirty.exchange(false)) {
    std::string want;
    long long wantStart = 0;
    long long wantEnd = 0;
    {
      std::lock_guard<std::mutex> wl(gWantMutex);
      want = gWantText;
      wantStart = gWantStartMs;
      wantEnd = gWantEndMs;
    }
    if (want.empty()) {
      for (auto &p : gPanels) {
        if (p.dieAt == 0) {
          p.dieAt = now;
        }
      }
    } else {
      spawnPanel(want, cam, fwd, now, wantStart, wantEnd);
    }
  }

  // 唱完 5 秒自动消失。
  // 间奏、尾奏时旧歌词不该永远挂在世界里；用播放进度比较，
  // 因为 lineEndMs 在音频时间轴上，不是墙钟。
  {
    const long long pp = gPlayPosMs.load(std::memory_order_relaxed);
    if (pp >= 0) {
      for (auto &p : gPanels) {
        if (p.dieAt == 0 && p.sungEndMs > 0 && pp > p.sungEndMs + 5000) {
          p.dieAt = now;
        }
      }
    }
  }

  // 暂停检测：播放进度连续 5 秒没变化就当作暂停，字幕全部消失。
  // 恢复播放（进度再次变化）时再把当前这句放回来，
  // 否则清空之后就再也长不出来了，因为文本没变不会再触发。
  {
    const long long pp = gPlayPosMs.load(std::memory_order_relaxed);
    static long long sLastPp = -2;
    static long long sLastMoveMs = 0;
    static bool sPausedOut = false;
    if (pp != sLastPp) {
      sLastPp = pp;
      sLastMoveMs = now;
      if (sPausedOut && gPanels.empty()) {
        std::string wt;
        long long ws = 0;
        long long we = 0;
        {
          std::lock_guard<std::mutex> wl(gWantMutex);
          wt = gWantText;
          ws = gWantStartMs;
          we = gWantEndMs;
        }
        if (!wt.empty()) {
          spawnPanel(wt, cam, fwd, now, ws, we);
        }
        sPausedOut = false;
      }
    } else if (pp > 0 && sLastMoveMs > 0 && (now - sLastMoveMs) > 5000) {
      bool any = false;
      for (auto &p2 : gPanels) {
        if (p2.dieAt == 0) {
          p2.dieAt = now;
          any = true;
        }
      }
      if (any) {
        sPausedOut = true;
      }
    }
  }

  // 当前设置：字号和距离都要「立刻生效」，但实现方式必须不同。
  // 字号只能重建成点阵：缩放几何会把每个像素放大成大方块，
  // 看起来就是屏幕上突然出现一块东西。
  // 距离是整块面板沿法线平移，改完所有面板一起远近变化。
  float livePx = kPxSize;
  float liveDist = 3.0f;
  {
    std::unique_lock<std::mutex> lk(gLayoutMutex, std::try_to_lock);
    if (lk.owns_lock()) {
      if (gLayout.pxSize > 0.0005f) {
        livePx = gLayout.pxSize;
      }
      liveDist = gLayout.dist;
    }
  }
  if (std::fabs(livePx - gBuiltPx) > 1e-6f) {
    gBuiltPx = livePx;
    for (auto &pp : gPanels) {
      std::vector<Pixel> np;
      float st = 0.0f;
      int cc = 0;
      if (buildMesh(pp.text, np, st, cc, livePx,
                  maxWidthFromDist(liveDist)) &&
        !np.empty()) {
        pp.pixels.swap(np);
        pp.step = st;
        pp.charCount = cc;
        // 重建用的是基础字号，必须乘回这块面板自己的距离补偿倍率，
        // 否则退到远处的面板会因为一次重建而突然缩小到 1/4。
        pp.builtPxSize = livePx * pp.pxRatio;
      }
    }
  }

  // 统计要画的顶点数
  struct Item {
    const Panel *panel;
    float alpha;
    float scale;
    float lift;
    float dieT;      // 消失进度 0..1，用于炸散
    int sungChars;   // >=0 表示逐字模式，只画前 N 个字；-1 表示整句都画
  };
  std::vector<Item> items;
  items.reserve(gPanels.size());
  std::size_t totalQuads = 0;
  for (auto &p : gPanels) {
    float sc = 1.0f;
    float lf = 0.0f;
    float dt = 0.0f;
    const float a = panelAnim(p, now, sc, lf, dt);
    if (a <= 0.02f) {
      continue;
    }
    // 逐字出现：按播放进度算出这句唱到第几个字。
    // 位置不动，只是没唱到的像素不提交，视觉上就是「一个个冒出来」。
    int sung = -1;
    // 用面板生成时记录的开关状态：已经在消失的旧面板不受后续切换影响。
    if (p.builtReveal && p.charCount > 0) {
      const long long pp = gPlayPosMs.load(std::memory_order_relaxed);
      // 优先用这句自己的逐字时间戳：一个字一个时间，
      // 而不是按整句长度把时间平均切开。
      int byStamp = -1;
      if (!p.charStarts.empty()) {
        int n = 0;
        const int total = static_cast<int>(p.charStarts.size());
        const int lim = std::min(total, p.charCount);
        while (n < lim && pp >= p.charStarts[static_cast<std::size_t>(n)]) {
          ++n;
        }
        // 相邻字的时间间隔很小时，视觉上应该一起蹦出来。
        // 不合并的话快速连唱会一个字一个字闪，很碎。
        if (gMergeChars.load(std::memory_order_relaxed)) {
          constexpr long long kMergeGapMs = 120;
          const std::size_t realN = p.charReal.size();
          while (n < lim && n > 0 &&
                 (realN == 0 ||
                  (static_cast<std::size_t>(n) < realN &&
                   static_cast<std::size_t>(n - 1) < realN &&
                   p.charReal[static_cast<std::size_t>(n)] != 0 &&
                   p.charReal[static_cast<std::size_t>(n - 1)] != 0)) &&
                 p.charStarts[static_cast<std::size_t>(n)] -
                         p.charStarts[static_cast<std::size_t>(n - 1)] <
                     kMergeGapMs) {
            ++n;
          }
        }
        // 时间戳没覆盖到整句（增强歌词只标了前几个字）时，
        // 只要已经过了最后一个时间戳，就把剩下的字一起放出来，
        // 否则这半句会永远缺尾。
        if (n >= lim && lim < p.charCount && pp >= p.charStarts.back()) {
          byStamp = p.charCount;
        } else {
          byStamp = n;
        }
      }
      if (byStamp >= 0) {
        sung = byStamp;
      } else if (p.lineEndMs > p.lineStartMs) {
        // 没有逐字时间（普通 LRC）才退回均分。
        // 但 lineEnd 是「下一行的开始」，中间可能夹着整段间奏：
        // 一句 1.5 秒就唱完的词，会被摊到 3 秒里慢慢吐出来，听感就是慢一两拍。
        // 按词数估一个「实际唱完的时长」封顶：中文每字一词约 300ms，
        // 英文一个词约 300~400ms，取 300 偏快一点，宁可早不可晚。
        long long span = p.lineEndMs - p.lineStartMs;
        const long long estimate =
            static_cast<long long>(p.charCount) * 300;
        if (estimate > 400 && estimate < span) {
          span = estimate;
        }
        const long long d = pp - p.lineStartMs;
        if (d <= 0) {
          sung = 0;
        } else if (d >= span) {
          sung = p.charCount;
        } else {
          int base = static_cast<int>(static_cast<long long>(p.charCount) * d /
                                      span) +
                     1;
          if (base > p.charCount) {
            base = p.charCount;
          }
          // 合并按「分组边界」揭示，而不是给当前进度加固定跳数。
          // 加跳数的写法在 d <= 0 时也会把字放出来（句还没开始就显示词），
          // 而且进组后每帧都可能多跳一次，进度不均匀。
          if (gMergeChars.load(std::memory_order_relaxed)) {
            const long long step =
                std::max(1LL, span / static_cast<long long>(
                                           std::max(1, p.charCount)));
            const int group =
                static_cast<int>((120 + step - 1) / step);  // ceil(120/step)
            if (group > 1) {
              const int i = base - 1;
              const int gs = (i / group) * group;
              base = std::min(p.charCount, gs + group);
            }
          }
          sung = base;
        }
      }
    }
    // 已揭示词数只增不减。
    // 位置是「外推 + 每约 83ms 用真实值校正」，校正时可能往回跳几十毫秒，
    // sung 随之变小 —— 刚出来的词会消失、下一帧再出现，看起来就是一闪一闪；
    // 弹出动画也会因为 charShownAt 被重置而重播。
    // 开相邻字合并时一次跨好几个词，回退幅度更大，所以那种情况特别明显。
    // 只有落差超过 2 个词（跳到别的段落/seek）才允许整体回退。
    if (sung >= 0) {
      if (sung + 2 < p.revealed) {
        p.revealed = sung;
      } else if (sung < p.revealed) {
        sung = p.revealed;
      } else {
        p.revealed = sung;
      }
    }
    // 记下每个字第一次可见的时刻，供弹出动画计时。
    if (sung > 0 && p.charCount > 0) {
      if (static_cast<int>(p.charShownAt.size()) < p.charCount) {
        p.charShownAt.resize(static_cast<std::size_t>(p.charCount), 0);
      }
      const int lim2 = std::min(sung, p.charCount);
      for (int ci = 0; ci < lim2; ++ci) {
        if (p.charShownAt[static_cast<std::size_t>(ci)] == 0) {
          p.charShownAt[static_cast<std::size_t>(ci)] = now;
        }
      }
    }
    items.push_back({&p, a, sc, lf, dt, sung});
    totalQuads += p.pixels.size() * 6;  // 每像素六个面
  }

  // 清理彻底消失的
  while (!gPanels.empty()) {
    const auto &f = gPanels.front();
    if (f.dieAt > 0 && now - f.dieAt > kExitMs) {
      gPanels.pop_front();
    } else {
      break;
    }
  }

  if (items.empty() || totalQuads == 0) {
    return;
  }

  // ColorGuard：绘制期间强制 1.0，结束后还原。
  // 不做这一步顶点颜色会被外部颜色因子乘成 0，画面什么都不出现。
  float saved[4];
  std::memcpy(saved, colors, sizeof(saved));
  for (int i = 0; i < 4; ++i) {
    colors[i] = 1.0f;
  }

  // 覆盖度分 4 档。宿主一次 tess 只有一个颜色，
  // 所以同一块面板里不同透明度的像素必须各自 begin/render 一次。
  auto bandOf = [](unsigned char a) -> int {
    if (a < 96) {
      return 0;
    }
    if (a < 160) {
      return 1;
    }
    if (a < 224) {
      return 2;
    }
    return 3;
  };
  // 各档的透明度：大致对应 4 级抗锯齿。
  static const float kCoverAlpha[4] = {0.30f, 0.55f, 0.80f, 1.0f};
  alignas(8) char tex[0x58]{};

  for (const auto &it : items) {
    const Panel &p = *it.panel;
    // 防御：步长超出合理范围（正常 0.004~0.014）说明这块面板的数据坏了，
    // 画出来就是一个巨大方块，宁可不画。
    if (!(p.step > 0.0015f && p.step < 0.05f)) {
      continue;
    }
    const Vec3 right = scale(p.right, it.scale);
    const Vec3 up = scale(p.up, it.scale);
    const float q = p.step * 1.35f;
    const float dieE = it.dieT * it.dieT;
    // 距离实时生效：当前距离减生成时距离，整块面板沿法线平移。
    const float distDelta = liveDist - p.builtDist;
    Vec3 anchor = add(p.anchor, scale(p.normal, distDelta));
    anchor = add(anchor, scale(Vec3{0.0f, 1.0f, 0.0f}, it.lift));

    // 逐字模式：这个字还没唱到就不画。
    const int sungChars = it.sungChars;

    // 逐字弹出 / 抖动：先按字符聚合出每个字的中心，再算缩放与偏移。
    // 变换必须是「围绕字中心」的，否则整句会一起缩放，不像字在蹦。
    struct CharXform {
      float cx = 0.0f;
      float cy = 0.0f;
      float scale = 1.0f;
      float dx = 0.0f;
      float dy = 0.0f;
    };
    std::vector<CharXform> xf;
    const bool wantPop = gWordPop.load(std::memory_order_relaxed);
    const bool wantWig = gWiggle.load(std::memory_order_relaxed);
    if ((wantPop || wantWig) && p.charCount > 0 && !p.pixels.empty()) {
      const std::size_t nCh = static_cast<std::size_t>(p.charCount);
      xf.resize(nCh);
      std::vector<int> cnt(nCh, 0);
      for (const Pixel &px : p.pixels) {
        std::size_t ci = (px.charIdx < 0)
                             ? 0u
                             : static_cast<std::size_t>(px.charIdx);
        if (ci >= nCh) {
          ci = nCh - 1;
        }
        xf[ci].cx += px.x;
        xf[ci].cy += px.y;
        ++cnt[ci];
      }
      const long long pp2 = gPlayPosMs.load(std::memory_order_relaxed);
      (void)pp2;
      const std::uint32_t seed = static_cast<std::uint32_t>(p.bornAt);
      // 抖动按约 11Hz 换位置：每帧都换会抖成雪花
      const long long wigFrame = now / 90;
      for (std::size_t i = 0; i < nCh; ++i) {
        if (cnt[i] > 0) {
          xf[i].cx /= static_cast<float>(cnt[i]);
          xf[i].cy /= static_cast<float>(cnt[i]);
        }
        if (wantPop && i < p.charShownAt.size() &&
            p.charShownAt[i] != 0) {
          // Q 弹：这个字第一次露头之后 170ms 内从 1.55 倍收回。
          // 起点用它自己的出现时间，所以合并放出、跳进度、慢帧都不会失效。
          const float t =
              static_cast<float>(now - p.charShownAt[i]) / 170.0f;
          if (t >= 0.0f && t < 1.0f) {
            const float u = 1.0f - t;
            xf[i].scale = 1.0f + 0.55f * u * u;
          }
        }
        if (wantWig) {
          auto rndAt = [&](int salt) -> float {
            std::uint32_t h = seed +
                              static_cast<std::uint32_t>(i) * 2654435761u +
                              static_cast<std::uint32_t>(salt) * 40503u +
                              static_cast<std::uint32_t>(wigFrame) * 7919u;
            h ^= h >> 13;
            h *= 0x5bd1e995u;
            h ^= h >> 15;
            return static_cast<float>(h & 0xFFFFu) / 65535.0f * 2.0f - 1.0f;
          };
          const float amp = p.step * 0.9f;  // 幅度跟着字号走
          xf[i].dx = rndAt(1) * amp;
          xf[i].dy = rndAt(2) * amp * 1.2f;
        }
      }
    }

    // 先数一遍每档要多少四边形：TessBegin 需要预先知道顶点数，
    // 这一步只判断档位、不做几何运算，开销很小。
    std::size_t bandQuads[4] = {};
    for (const Pixel &px : p.pixels) {
      if (sungChars >= 0 && px.charIdx >= sungChars) {
        continue;
      }
      bandQuads[bandOf(px.a)] += 6;
    }
    for (int band = 0; band < 4; ++band) {
      if (bandQuads[band] == 0) {
        continue;
      }
      // 面板整体的淡入/炸散透明度要乘进每一档
      const float bandAlpha = kCoverAlpha[band] * it.alpha;
      if (bandAlpha <= 0.012f) {
        continue;
      }
      gTessBegin(tess, nullptr, 1, static_cast<int>(bandQuads[band]) * 4, 0);
      gTessColor(tess, 1.0f, 1.0f, 1.0f, bandAlpha);
      for (const Pixel &px : p.pixels) {
        if (sungChars >= 0 && px.charIdx >= sungChars) {
          continue;
        }
        if (bandOf(px.a) != band) {
          continue;
        }

      // 逐字变换：围绕字中心缩放，再叠加抖动位移
      float lx = px.x;
      float ly = px.y;
      if (!xf.empty()) {
        std::size_t ci = (px.charIdx < 0)
                             ? 0u
                             : static_cast<std::size_t>(px.charIdx);
        if (ci >= xf.size()) {
          ci = xf.size() - 1;
        }
        const CharXform &c = xf[ci];
        lx = c.cx + (px.x - c.cx) * c.scale + c.dx;
        ly = c.cy + (px.y - c.cy) * c.scale + c.dy;
      }
      Vec3 world = add(add(anchor, scale(right, lx)), scale(up, ly));
      float qs = 1.0f;
      if (dieE > 0.0f) {
        // 炸散：每个像素按自身坐标得到一个固定的随机方向，四散飞开。
        // 用坐标做种子而不是随机数，才能保证每一帧方向一致，
        // 否则看起来是「乱跳」而不是「炸开」。
        const float hx = hashUnit(px.x, px.y, 1) * 2.0f - 1.0f;
        const float hy = hashUnit(px.x, px.y, 2) * 2.0f - 1.0f;
        const float hz = hashUnit(px.x, px.y, 3) * 2.0f - 1.0f;
        const float mag = 0.35f + hashUnit(px.x, px.y, 4) * 0.95f;
        const Vec3 dir = add(add(scale(right, hx), scale(up, hy)),
                             scale(p.normal, hz));
        world = add(world, scale(dir, dieE * 1.6f * mag));
        qs = 1.0f - 0.85f * dieE;  // 边飞边缩成小碎块
      }
      const Vec3 c = sub(world, cam);
      const Vec3 exN = scale(right, q * 0.5f * qs);
      const Vec3 eyN = scale(up, q * 0.5f * qs);
      const Vec3 ezN = scale(p.normal, kThick * 0.5f * qs);

      const Vec3 x0 = sub(c, exN), x1 = add(c, exN);
      const Vec3 y0 = scale(eyN, -1.0f), y1 = eyN;
      const Vec3 z0 = scale(ezN, -1.0f), z1 = ezN;

      const Vec3 p000 = add(add(x0, y0), z0);
      const Vec3 p001 = add(add(x0, y0), z1);
      const Vec3 p010 = add(add(x0, y1), z0);
      const Vec3 p011 = add(add(x0, y1), z1);
      const Vec3 p100 = add(add(x1, y0), z0);
      const Vec3 p101 = add(add(x1, y0), z1);
      const Vec3 p110 = add(add(x1, y1), z0);
      const Vec3 p111 = add(add(x1, y1), z1);

      // 六面：正反都画，背面也能看见，侧看有厚度
      const Vec3 faces[6][4] = {
          {p001, p101, p111, p011},  // +Z
          {p100, p000, p010, p110},  // -Z
          {p100, p101, p111, p110},  // +X
          {p001, p000, p010, p011},  // -X
          {p011, p111, p110, p010},  // +Y
          {p001, p101, p100, p000},  // -Y
      };
      for (int f = 0; f < 6; ++f) {
        for (int v = 0; v < 4; ++v) {
          gTessVertex(tess, faces[f][v].x, faces[f][v].y, faces[f][v].z);
        }
      }
    }
      gRenderMesh(ctx, tess, &gMaterial, tex);
    }
  }

  std::memcpy(colors, saved, sizeof(saved));

  gLastDrawMs.store(now, std::memory_order_relaxed);
  const int n = gDiag.fetch_add(1);
  if (n < 3 || n % 600 == 0) {
    logLine("已绘制 #" + std::to_string(n) + " 面板=" + std::to_string(items.size()) +
            " 四边形=" + std::to_string(totalQuads) + " 相机=" + num(cam.x) + "," +
            num(cam.y) + "," + num(cam.z) + "\n");
  }
}

// ───────── 钩子 ─────────
void tickHook(void *player) {
  // 放在最前面：即使 player 校验不过，也要记录「游戏还在 tick」。
  gLastTickMs.store(nowMs(), std::memory_order_relaxed);
  if (gOrigTick != nullptr) {
    gOrigTick(player);
  }
  if (!validPtr(player)) {
    return;
  }
  auto *rot = peek<void *>(player, kOffRotation);
  if (!validPtr(rot)) {
    return;
  }
  const float pitch = peek<float>(rot, 0);
  const float yaw = peek<float>(rot, 4);
  if (!std::isfinite(pitch) || !std::isfinite(yaw)) {
    return;
  }
  auto *vec = peek<void *>(player, kOffRotation - 0x10);
  if (!validPtr(vec)) {
    return;
  }
  const Vec3 pos = peek<Vec3>(vec, 0);
  if (!std::isfinite(pos.x) || !std::isfinite(pos.y) || !std::isfinite(pos.z)) {
    return;
  }
  const auto world =
      reinterpret_cast<std::uintptr_t>(peek<void *>(player, kOffWorld));
  gPoseWorld.store(world, std::memory_order_relaxed);
  gPoseTime.store(nowMs(), std::memory_order_relaxed);
  std::unique_lock<std::mutex> lock(gPoseMutex, std::try_to_lock);
  if (lock.owns_lock()) {
    gPose.position = pos;
    gPose.pitch = pitch;
    gPose.yaw = yaw;
    gPose.world = world;
    gPose.time = nowMs();
  }

  // 玩家速度（格/秒），自适应排版用。
  // 用位置差除时间差，再做低通，避免单帧抖动把歌词推得一晃一晃。
  {
    static thread_local Vec3 sLastPos{};
    static thread_local long long sLastMs = 0;
    const long long t = nowMs();
    if (sLastMs > 0) {
      const long long dt = t - sLastMs;
      if (dt >= 20 && dt <= 500) {
        const Vec3 d = sub(pos, sLastPos);
        const float moved = std::sqrt(d.x * d.x + d.y * d.y + d.z * d.z);
        const float sp = moved / (static_cast<float>(dt) / 1000.0f);
        const float prev = gSpeed.load(std::memory_order_relaxed);
        gSpeed.store(prev * 0.6f + sp * 0.4f, std::memory_order_relaxed);
      }
    }
    sLastPos = pos;
    sLastMs = t;
  }
}

// 判断一个地址像不像函数入口。
// 这个钩子的地址是用调用关系逆推出来的，没有机器码签名可核对，
// 换版本时可能落到别的函数上。先在入口处验证一下指令形态，
// 不像就放弃安装，而不是把别人的代码半路截断导致崩溃。
bool looksLikePrologue(const void *p) {
  // 这里不能用 validPtr：它要求 8 字节对齐（那是给堆上的对象指针用的），
  // 而函数地址只保证 4 字节对齐。0x9F14DEC 末位是 C，
  // 用 validPtr 会被判成非法指针，钩子直接被自己的校验挡掉。
  if (reinterpret_cast<std::uintptr_t>(p) < 0x10000) {
    return false;
  }
  std::uint32_t w = 0;
  std::memcpy(&w, p, sizeof(w));
  if ((w & 0xFFC003FFu) == 0xD10003FFu) {
    return true;  // sub sp, sp, #imm
  }
  if ((w & 0xFFC07FFFu) == 0xA9807BFDu) {
    return true;  // stp x29, x30, [sp, #-N]!
  }
  return false;
}

void uiRenderHook(void *a, void *b, void *c, void *d) {
  if (gOrigUiRender != nullptr) {
    gOrigUiRender(a, b, c, d);
  }
  const std::uint64_t n =
      gUiRenderCalls.fetch_add(1, std::memory_order_relaxed) + 1;
  if (n == 1 || (n % 600) == 0) {
    logLine("uiRender 第" + std::to_string(n) + " 次 a=" + hexPtr(a) +
            " b=" + hexPtr(b) + " c=" + hexPtr(c) + " d=" + hexPtr(d) + "\n");
  }
}

void renderHook(void *renderer, void *ctx, void *arg) {
  gFrame.fetch_add(1, std::memory_order_relaxed);
  // 先让游戏把整个世界画完，再插入我们的几何
  if (gOrigRender != nullptr) {
    gOrigRender(renderer, ctx, arg);
  }
  void *rp = validPtr(renderer) ? peek<void *>(renderer, kOffRendererPlayer) : nullptr;
  if (!validPtr(rp)) {
    return;
  }
  drawPanels(ctx, rp, renderer);
}

// ───────── 符号解析 ─────────
void *resolvePl(const char *symbol) {
  void *preloader = dlopen("libpreloader.so", RTLD_NOW | RTLD_NOLOAD);
  if (preloader == nullptr) {
    preloader = dlopen("libpreloader.so", RTLD_NOW);
  }
  return preloader != nullptr ? dlsym(preloader, symbol) : nullptr;
}

using ResolveSigFn = std::uintptr_t (*)(const char *, std::size_t, const char *,
                                        std::size_t);

std::uintptr_t scanSignature(ResolveSigFn fn, const char *sig) {
  if (fn == nullptr || sig == nullptr) {
    return 0;
  }
  const char *module = "libminecraftpe.so";
  return fn(sig, std::strlen(sig), module, std::strlen(module));
}

bool matchesSig(std::uintptr_t addr, const char *sig, std::uintptr_t base) {
  if (addr == 0 || sig == nullptr) {
    return false;
  }
  Dl_info info{};
  if (dladdr(reinterpret_cast<void *>(addr), &info) == 0 ||
      info.dli_fbase == nullptr) {
    return false;
  }
  if (reinterpret_cast<std::uintptr_t>(info.dli_fbase) != base) {
    return false;
  }
  const auto *p = reinterpret_cast<const unsigned char *>(addr);
  auto hexv = [](char c) -> int {
    if (c >= '0' && c <= '9') return c - '0';
    if (c >= 'A' && c <= 'F') return c - 'A' + 10;
    if (c >= 'a' && c <= 'f') return c - 'a' + 10;
    return -1;
  };
  int count = 0;
  const char *sptr = sig;
  while (*sptr != 0) {
    while (*sptr == ' ') {
      ++sptr;
    }
    if (*sptr == 0) {
      break;
    }
    const int hi = hexv(sptr[0]);
    const int lo = (sptr[1] != 0) ? hexv(sptr[1]) : -1;
    if (hi < 0 || lo < 0) {
      return false;
    }
    if (p[count] != static_cast<unsigned char>(hi * 16 + lo)) {
      return false;
    }
    ++count;
    sptr += 2;
  }
  return count > 0;
}

} // namespace

void startWorldMesh(const std::string &logPath) {
  if (gReady.load()) {
    return;
  }
  gLog = std::fopen(logPath.c_str(), "w");
  logLine("=== 世界内 3D 歌词（RenderLevel 版）===\n");

  auto resolveFn = reinterpret_cast<ResolveSigFn>(resolvePl(
      "_ZN2pl6memory16resolveSignatureENSt6__ndk117basic_string_viewIcNS1_11char_"
      "traitsIcEEEES5_"));
  using HookFn = int (*)(void *, void *, void **, int);
  auto hookFn = reinterpret_cast<HookFn>(
      resolvePl("_ZN2pl6memory4hookEPvS1_PS1_NS0_12HookPriorityE"));
  logLine(std::string("符号: resolve=") + std::to_string(resolveFn != nullptr) +
          " hook=" + std::to_string(hookFn != nullptr) + "\n");
  if (resolveFn == nullptr || hookFn == nullptr) {
    return;
  }

  // 每套版本对应一组「函数文件地址 + 该版的 MatGroup 签名」。
  // 新增游戏版本时：用 tools 里那个脚本在这版的 libminecraftpe.so 里搜同一批
  // 机器码，把命中的虚拟地址填进来即可，不需要改其它逻辑。
  struct SigProfile {
    const char *name;
    std::uintptr_t va[8];
    const char *sigMat;
  };
  static const SigProfile kProfiles[] = {
      {"1.26.62.x",
       {0xAF5E7A0, 0xB7A38A0, 0xAC2A748, 0xAC2ACFC, 0xAC2AF98, 0xB769FEC,
        0x9D21A3C,
        // InGamePlayScreen::render 候选，实测会让游戏一进世界就崩溃。
        // 1.18 之前因为 validPtr 要求 8 字节对齐，钩子被误拦没装上；
        // 1.20 修好校验后真的装上了（rc=0），随即崩溃，crash 目录有转储。
        // 所以这个地址不能做 inline hook。要恢复暂停菜单那条线，
        // 得换思路：优先换 vtable 槽位，或者 hook PauseScreenController::onOpen。
        // 这里置 0 表示跳过，不影响其它功能。
        0},
       kSigMaterial},
      {"1.26.60.x",
       {0xAF5E460, 0xB7A35D8, 0xAC2A408, 0xAC2A9BC, 0xAC2AC58, 0xB769D24,
        0x9D21798,
        // 60 版尚未推导，先填 0：为 0 时跳过这个钩子。
        0}, 
       kSigMaterial60},
  };
  const char *kNames[8] = {"NormalTick", "RenderLevel",   "TessBegin",
                           "TessColor",  "TessVertex",    "RenderMesh",
                           "MatGroup",   "InGamePlayRender"};
  const char *kCommon[6] = {kSigTick, kSigRender, kSigBegin,
                            kSigColor, kSigVertex, kSigMesh};

  // 前六个签名各版本完全一致，先扫一次内存。
  std::uintptr_t scanned[6] = {};
  for (int i = 0; i < 6; ++i) {
    scanned[i] = scanSignature(resolveFn, kCommon[i]);
  }

  std::uintptr_t base = 0;
  std::uintptr_t addr[8] = {};
  const char *pickedName = nullptr;
  for (const auto &prof : kProfiles) {
    std::uintptr_t candBase = 0;
    int best = 0;
    for (int i = 0; i < 6; ++i) {
      if (scanned[i] == 0) {
        continue;
      }
      const std::uintptr_t cand = scanned[i] - prof.va[i];
      int c = 0;
      for (int j = 0; j < 6; ++j) {
        if (scanned[j] != 0 && scanned[j] - prof.va[j] == cand) {
          ++c;
        }
      }
      if (c > best) {
        best = c;
        candBase = cand;
      }
    }
    if (candBase == 0 || best < 5) {
      logLine(std::string("  ") + prof.name + " 偏移不符（一致 " +
              std::to_string(best) + "/6）\n");
      continue;
    }
    // 这版的 MatGroup 签名单独扫：它的 adrp 目标随版本变。
    const std::uintptr_t m = scanSignature(resolveFn, prof.sigMat);
    if (m == 0) {
      logLine(std::string("  ") + prof.name + " MatGroup 未找到\n");
      continue;
    }
    bool ok = true;
    for (int i = 0; i < 6; ++i) {
      addr[i] = candBase + prof.va[i];
      if (!matchesSig(addr[i], kCommon[i], candBase)) {
        ok = false;
      }
    }
    addr[6] = m;
    // 第 8 个地址没有机器码签名（它是用调用关系逆推出来的）：
    // LevelRenderer::renderLevel 的两个调用点都在 InGamePlayScreen::_renderLevel 里，
    // 而 _renderLevel 只有一个调用者，就是 InGamePlayScreen::render。
    // 换版本时这个偏移不保证成立，所以下面安装前会先校验它像个函数序言。
    addr[7] = (prof.va[7] != 0) ? (candBase + prof.va[7]) : 0;
    if (!ok) {
      logLine(std::string("  ") + prof.name + " 机器码不符\n");
      continue;
    }
    base = candBase;
    pickedName = prof.name;
    break;
  }
  if (base == 0 || pickedName == nullptr) {
    logLine("没有匹配的版本偏移表，禁用世界歌词（不猜地址）\n");
    return;
  }
  logLine(std::string("版本表=") + pickedName + " 基址=" + std::to_string(base) +
          "\n");
  for (int i = 0; i < 8; ++i) {
    logLine(std::string("  ") + kNames[i] + "=" + std::to_string(addr[i]) + "\n");
  }

  gTessBegin = reinterpret_cast<TessBeginFn>(addr[2]);
  gTessColor = reinterpret_cast<TessColorFn>(addr[3]);
  gTessVertex = reinterpret_cast<TessVertexFn>(addr[4]);
  gRenderMesh = reinterpret_cast<RenderMeshFn>(addr[5]);

  // 材质组静态对象地址：ADRP + ADD，跳过 32 字节
  const std::uintptr_t materialAddr = addr[6];
  std::uint32_t a = 0;
  std::uint32_t b = 0;
  std::memcpy(&a, reinterpret_cast<void *>(materialAddr), 4);
  std::memcpy(&b, reinterpret_cast<void *>(materialAddr + 4), 4);
  if ((a & 0x9F00001F) != 0x90000000 || (b & 0xFF8003FF) != 0x91000000) {
    logLine("材质组指令形态不符，禁用世界歌词\n");
    return;
  }
  std::int64_t imm =
      static_cast<std::int64_t>(((a >> 5) & 0x7FFFF) * 4 + ((a >> 29) & 3));
  if (imm & (1 << 20)) {
    imm -= (1 << 21);
  }
  const std::uintptr_t group = static_cast<std::uintptr_t>(
                                   static_cast<std::int64_t>(materialAddr &
                                                             ~std::uintptr_t(0xFFF)) +
                                   imm * 4096) +
                               (static_cast<std::uintptr_t>((b >> 10) & 0xFFF)
                                << ((b & 0x400000) ? 12 : 0)) +
                               32;
  gMaterialGroup = reinterpret_cast<void *>(group);
  logLine("材质组=" + std::to_string(group) + "\n");

  const int rcTick = hookFn(reinterpret_cast<void *>(addr[0]),
                            reinterpret_cast<void *>(&tickHook),
                            reinterpret_cast<void **>(&gOrigTick), 200);
  logLine("hook NormalTick rc=" + std::to_string(rcTick) + "\n");
  if (rcTick != 0 || gOrigTick == nullptr) {
    return;
  }

  const int rcRender = hookFn(reinterpret_cast<void *>(addr[1]),
                              reinterpret_cast<void *>(&renderHook),
                              reinterpret_cast<void **>(&gOrigRender), 200);
  logLine("hook RenderLevel rc=" + std::to_string(rcRender) + "\n");
  if (rcRender != 0 || gOrigRender == nullptr) {
    return;
  }

  // UI 层的绘制入口：先只挂上去看调用情况，确认稳定再往里画东西。
  if (addr[7] != 0) {
    const auto *pro = reinterpret_cast<const void *>(addr[7]);
    if (looksLikePrologue(pro)) {
      const int rcUi = hookFn(reinterpret_cast<void *>(addr[7]),
                              reinterpret_cast<void *>(&uiRenderHook),
                              reinterpret_cast<void **>(&gOrigUiRender), 200);
      logLine("hook InGamePlayRender rc=" + std::to_string(rcUi) + "\n");
    } else {
      logLine("InGamePlayRender 入口不像函数序言，跳过（避免截断别的函数）\n");
    }
  } else {
    logLine("InGamePlayRender 地址未提供，跳过\n");
  }

  gReady.store(true);
  gEnabled.store(true);
  logLine("世界内 3D 歌词就绪\n");
}

void stopWorldMesh() {
  gEnabled.store(false);
}

// 歌词文件里夹带的制作信息行，不应出现在世界上。
// 只列明确的制作术语，避免误伤歌词正文。
bool isMetaLine(const std::string &text) {
  static const char *keys[] = {
      "作词", "作曲", "编曲", "混音", "母带", "出品", "监制",
      "制作人", "录音室", "录音师", "词：", "曲：", "词:", "曲:",
      "Lyrics by", "Composed by", "Arranged by", "Produced by", "Mixed by"};
  for (const char *k : keys) {
    if (text.find(k) != std::string::npos) {
      return true;
    }
  }
  return false;
}

void setWorldTextTimed(const std::string &text, long long lineStartMs,
                       long long lineEndMs) {
  if (isMetaLine(text)) {
    return;  // 当作没变化：上一句继续显示，不生成制作信息面板
  }
  {
    std::lock_guard<std::mutex> lock(gWantMutex);
    if (text == gWantText && lineStartMs == gWantStartMs) {
      return;
    }
    gWantText = text;
    gWantStartMs = lineStartMs;
    gWantEndMs = lineEndMs;
  }
  gWantDirty.store(true, std::memory_order_relaxed);
}

void setMeshLine(const std::string &text) { setWorldTextTimed(text, 0, 0); }

void setWorldAdaptive(bool on) {
  // 保留旧接口：开就是 40% 强度，够看出效果又不太夸张。
  gAdaptive.store(on ? 0.4f : 0.0f, std::memory_order_relaxed);
}

void setWorldPlayPos(long long posMs) {
  gPlayPosMs.store(posMs, std::memory_order_relaxed);
}

void setWorldLayout(float dist, float lift, float spreadH, float spreadV,
                    float pxSize) {
  std::lock_guard<std::mutex> lock(gLayoutMutex);
  if (dist > 0.05f) {
    gLayout.dist = dist;
  }
  gLayout.lift = lift;
  gLayout.spreadH = spreadH;
  gLayout.spreadV = spreadV;
  if (pxSize > 0.0005f) {
    gLayout.pxSize = pxSize;
  }
}

void setMeshEnabled(bool enabled) { gEnabled.store(enabled); }

// HudUi 每帧送来当前歌词
void setWorldText(const std::string &text) { setMeshLine(text); }

void setWorldWordPop(bool on) {
  gWordPop.store(on, std::memory_order_relaxed);
}

void setWorldWiggle(bool on) {
  gWiggle.store(on, std::memory_order_relaxed);
}

void setWorldMergeChars(bool on) {
  gMergeChars.store(on, std::memory_order_relaxed);
}

void setWorldRevealWords(bool on) {
  gRevealWords.store(on, std::memory_order_relaxed);
}

// 每个字的开始时间。传空 vector 表示这首没有逐字时间。
void setWorldCharStarts(const std::vector<long long> &starts) {
  std::lock_guard<std::mutex> lk(gCharTimeMutex);
  gCharStarts = starts;
}

// 最后一次 tick 的时刻，0 表示还没 tick 过（加载界面等）。
long long lastTickMs() {
  return gLastTickMs.load(std::memory_order_relaxed);
}

// 自适应强度 0..1。0 等于关闭。
void setWorldAdaptiveStrength(float v) {
  gAdaptive.store(std::min(1.0f, std::max(0.0f, v)),
                  std::memory_order_relaxed);
}

void setWorldScreenSize(int, int) {}

// 切换遮挡模式。材质是按名字只取一次并缓存的，
// 所以这里必须清掉缓存，否则开关点了没反应。
void setWorldThroughWall(bool on) {
  if (gThroughWall.load() == on) {
    return;
  }
  gThroughWall.store(on);
  {
    std::lock_guard<std::mutex> lock(gMatMutex);
    gMaterial = nullptr;
  }
  gMatRetryAt.store(0, std::memory_order_relaxed);
  logLine(std::string("遮挡模式: ") + (on ? "穿墙可见" : "被方块遮挡") +
          "\n");
}

// 只有真的在画世界歌词、且最近一秒画过，才让屏幕版让位
bool worldDrawReady() {
  if (!gEnabled.load(std::memory_order_relaxed) || !gReady.load()) {
    return false;
  }
  const long long last = gLastDrawMs.load(std::memory_order_relaxed);
  return last > 0 && (nowMs() - last) < 1000;
}

bool worldMeshActive() {
  const long long last = gLastDrawMs.load(std::memory_order_relaxed);
  return gEnabled.load() && last > 0 && (nowMs() - last) < 500;
}

} // namespace musicmod
