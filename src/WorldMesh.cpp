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
#include "FontPick.hpp"

#include <android/log.h>
#include <cerrno>
#include <dirent.h>
#include <sys/mman.h>
#include <unistd.h>
#include <dlfcn.h>

#include <algorithm>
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

constexpr const char *kSigMaterial60 =
    "A0 1B 05 F0 00 80 1F 91 A1 83 00 D1 A2 43 01 D1 E4 83 01 91 E3 03 14 AA "
    "25 00 80 52";
constexpr const char *kSigMaterial66 =
    "C0 1B 05 90 00 80 0D 91 A1 83 00 D1 A2 43 01 D1 E4 83 01 91 E3 03 14 AA "
    "25 00 80 52";
constexpr const char *kSigMaterial70 =
    "80 8C 05 B0 00 20 2C 91 A1 83 00 D1 A2 43 01 D1 E4 83 01 91 E3 03 14 AA "
    "25 00 80 52";
constexpr const char *kSigRender70 =
    "FF 83 07 D1 EE AB 00 FD ED B3 15 6D EB AB 16 6D E9 A3 17 6D "
    "FD FB 18 A9 FC CF 00 F9 FA 67 1A A9";
constexpr const char *kSigMaterial7026 =
    "00 CE 05 F0 00 E0 29 91 A1 83 00 D1 A2 43 01 D1 E4 83 01 91 E3 03 14 AA "
    "25 00 80 52";
constexpr const char *kSigMaterial71 =
    "80 8C 05 F0 00 20 33 91 A1 83 00 D1 A2 43 01 D1 E4 83 01 91 E3 03 14 AA "
    "25 00 80 52";
constexpr const char *kSigRender7026 =
    "EE 0F 16 FC ED 33 01 6D EB 2B 02 6D E9 23 03 6D FD 7B 04 A9 FC 6F 05 A9 "
    "FA 67 06 A9 F8 5F 07 A9 F6 57 08 A9 F4 4F 09 A9 FD 03 01 91 FF 03 06 D1 "
    "57 D0 3B D5";
constexpr const char *kSigBegin7026 =
    "FF 43 02 D1 FD 7B 04 A9 F9 2B 00 F9 F8 5F 06 A9 F6 57 07 A9 F4 4F 08 A9 "
    "FD 03 01 91 58 D0 3B D5 F6 03 04 2A";
constexpr const char *kSigVertex7026 =
    "FF C3 02 D1 EA 1B 00 FD E9 23 04 6D FD 7B 05 A9 FC 6F 06 A9 FA 67 07 A9 "
    "F8 5F 08 A9 F6 57 09 A9 F4 4F 0A A9 FD 43 01 91 5B D0 3B D5 68 17 40 F9 "
    "E8 17 00 F9";

constexpr std::size_t kOffCtxTess = 0xB0;
constexpr std::size_t kOffCtxColors = 0x30;

std::size_t gOffRotation = 0x238;
std::size_t gOffWorld = 0x1F0;
std::size_t gOffRendererPlayer = 0x430;
std::size_t gOffCamera = 0x614;
std::atomic<bool> gVersionKnown{false};
std::atomic<bool> gVersionIs70{false};
void initWorldOffsets();

constexpr float kDist = 3.0f;        // 文字离相机的水平距离（格）
constexpr float kLift = 0.42f;       // 相对视线抬高（格）：屏幕中部偏上
constexpr float kPxSize = 0.0075f;
constexpr float kMaxW = 5.2f;        // 单行最大宽度，超出的部分不画（避免铺满屏幕）
constexpr float kThick = 0.012f;     // 每个像素盒子的厚度（格）
constexpr int kMaxPanels = 2;        // 当前 + 正在消失的，多一块就是多 2.8 万顶点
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
// 覆盖度分 16 档；每档用顶点颜色表示，所有档一次 TessBegin/RenderMesh 提交。
// 之前只有 2 档（0.60 / 1.00）且一次 tess 只设一种颜色，字形边缘只能是硬边；
// 现在 TessVertex 逐顶点取当前颜色（游戏里 TessColor 写当前色，TessVertex 读取），
// 所以可在同一次绘制里给每档不同 alpha，得到真正的灰阶覆盖率抗锯齿。
constexpr int kAlphaBands = 16;
constexpr int kGlowMinBand = (160 * kAlphaBands) / 256;  // 等价旧 1 档阈值 160
constexpr int kGlowLayers5 = 5;  // 上游方案的 5 层距离场柔光

inline int bandIndex(unsigned char a) {
  int b = (static_cast<int>(a) * kAlphaBands) / 256;
  return (b >= kAlphaBands) ? (kAlphaBands - 1) : b;
}

inline float coverageAlpha(int band) {
  if (band >= kAlphaBands - 1) {
    return 1.0f;
  }
  return (static_cast<float>(band) + 0.5f) / static_cast<float>(kAlphaBands);
}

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

using RenderFn = void (*)(void *, void *, void *);
using TessBeginFn = void (*)(void *, void *, int, int, int);
using TessColorFn = void (*)(void *, float, float, float, float);
using TessVertexFn = void (*)(void *, float, float, float);
using RenderMeshFn = void (*)(void *, void *, void *, char *);
using TickFn = void (*)(void *);

TessBeginFn gTessBegin = nullptr;
TessColorFn gTessColor = nullptr;
TessVertexFn gTessVertex = nullptr;

constexpr int kProbeBudgetPerFrame = 40000;
std::atomic<int> gProbeTotal{0};
std::atomic<int> gProbeNear{0};     // 距离 < 8 格
std::atomic<int> gProbeVeryNear{0}; // 距离 < 3 格
std::atomic<int> gProbeFar{0};      // 距离 > 24 格
std::atomic<int> gProbeDirMin[6];
std::atomic<bool> gProbeOn{false};
std::atomic<float> gProbeCamX{0.0f};
std::atomic<float> gProbeCamY{0.0f};
std::atomic<float> gProbeCamZ{0.0f};
thread_local bool tInOwnDraw = false;
thread_local int tProbeBudget = 0;
TessVertexFn gTessVertexOrig = nullptr;

struct ProbeAcc {
  int total = 0;
  int near = 0;
  int veryNear = 0;
  int far = 0;
  int dirMin[6] = {0, 0, 0, 0, 0, 0};
};
thread_local ProbeAcc tProbe;

void tessVertexDetour(void *tess, float x, float y, float z) {
  if (gProbeOn.load(std::memory_order_relaxed) && !tInOwnDraw) {
    if (tProbeBudget > 0) {
      --tProbeBudget;
      const float cx = gProbeCamX.load(std::memory_order_relaxed);
      const float cy = gProbeCamY.load(std::memory_order_relaxed);
      const float cz = gProbeCamZ.load(std::memory_order_relaxed);
      const float dx = x - cx;
      const float dy = y - cy;
      const float dz = z - cz;
      const float d2 = dx * dx + dy * dy + dz * dz;
      if (d2 > 0.36f) {
        const float dist = std::sqrt(d2);
        ++tProbe.total;
        if (dist < 8.0f) {
          ++tProbe.near;
        }
        if (dist < 3.0f) {
          ++tProbe.veryNear;
        }
        if (dist > 24.0f) {
          ++tProbe.far;
        }
        const float ax = std::fabs(dx);
        const float ay = std::fabs(dy);
        const float az = std::fabs(dz);
        int axis = 0;
        float along = ax;
        if (ay > along) {
          axis = 1;
          along = ay;
        }
        if (az > along) {
          axis = 2;
          along = az;
        }
        if (along > dist * 0.78f) {
          const float s = (axis == 0) ? dx : ((axis == 1) ? dy : dz);
          const int idx = axis * 2 + (s >= 0.0f ? 0 : 1);
          const int cm = static_cast<int>(dist * 100.0f);
          int &slot = tProbe.dirMin[idx];
          if (slot == 0 || cm < slot) {
            slot = cm;
          }
        }
      }
    }
  }
  if (gTessVertexOrig != nullptr) {
    gTessVertexOrig(tess, x, y, z);
  }
}

RenderMeshFn gRenderMesh = nullptr;
RenderFn gOrigRender = nullptr;
TickFn gOrigTick = nullptr;
using UiRenderFn = void (*)(void *, void *, void *, void *);
UiRenderFn gOrigUiRender = nullptr;
std::atomic<std::uint64_t> gUiRenderCalls{0};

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

std::atomic<int> gLastQuads{0};
std::atomic<float> gLyricCostEma{0.0f};
std::atomic<int> gRebuildCount{0};
std::atomic<bool> gFollow{false};
std::atomic<bool> gViewFollow{false};
std::atomic<bool> gInertia{false};
std::atomic<bool> gFaceLock{false};
std::atomic<bool> gKeepInView{false};
std::atomic<void *> gPlayerAddr{nullptr};
std::atomic<bool> gEnabled{false};
std::atomic<bool> gReady{false};
std::atomic<long long> gLastDrawMs{0};
std::atomic<int> gDiag{0};
std::atomic<int> gFrame{0};
void *gMaterialGroup = nullptr;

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
std::atomic<bool> gThroughWall{false};
std::atomic<long long> gLastTickMs{0};
std::atomic<long long> gLastWorldRenderMs{0};

std::mutex gLogMutex;
FILE *gLog = nullptr;

std::mutex gWantMutex;
std::string gWantText;
long long gWantStartMs = 0;
long long gWantEndMs = 0;
std::atomic<bool> gWantDirty{false};

std::atomic<long long> gPlayPosMs{-1};
std::atomic<float> gAdaptive{0.0f};
std::atomic<bool> gRevealWords{false};
std::atomic<bool> gWordPop{false};
std::atomic<int> gPopPreset{0};  // 0 弹跳 / 1 放大 / 2 上浮（单字出现是常驻的基础动画）
std::atomic<int> gExitPreset{0}; // 0 炸散 / 1 上浮 / 2 下坠 / 3 收缩 / 4 淡出
std::atomic<bool> gGlow{false}; // 3D 字幕发光（外圈光晕）
// 0 = 本项目 3D 方案；1 = 上游 6.4.2 方案（5 层距离场柔光 / 2 档字形）。
std::atomic<int> gScheme{0};
// 3D 歌词颜色（ARGB），默认白；由 setWorldColor 写入。
std::atomic<unsigned int> gTextColor{0xFFFFFFFFu};
std::atomic<float> gGlowStrength{0.2f}; // 0..1 发光强度
std::atomic<bool> gGroundGlow{false};   // 照亮地面
std::atomic<bool> gWiggle{false};
std::atomic<bool> gMergeChars{false};
std::mutex gCharTimeMutex;
std::vector<long long> gCharStarts;
std::atomic<float> gSpeed{0.0f};  // 玩家速度（格/秒）
std::atomic<int> gDiagLyric{0};   // 卡拉 OK 诊断日志计数
float gBuiltPx = 0.0f;            // 上次重建点阵时用的字号
float gBuiltRaster = 0.0f;        // 上次重建点阵时用的栅格（屏幕像素需求）

struct Layout {
  float dist = kDist;      // 距离
  float lift = kLift;      // 高度
  float spreadH = 1.25f;   // 水平随机范围（格）—— 已被圆环范围取代，仅存档兼容
  float spreadV = 0.45f;   // 垂直随机范围（格）—— 同上
  float pxSize = kPxSize;  // 字号（每像素多少格）
  float ringInner = 0.15f;
  float ringOuter = 1.30f;
};
std::mutex gLayoutMutex;
Layout gLayout;
std::atomic<float> gRingInner{0.15f};
std::atomic<float> gRingOuter{1.30f};

long long nowMs() {
  using namespace std::chrono;
  return duration_cast<milliseconds>(steady_clock::now().time_since_epoch())
      .count();
}

constexpr bool kReleaseBuild = true;

bool keepInRelease(const std::string &t) {
  static const char *kKeep[] = {
      "E ",                  // 错误
      "=== ",                // 启动分段标题
      "符号:",                // hook 链路
      "材质",                // 材质获取
      "字体",                // 字体门禁
      "点阵生成失败",
      "门控",                // 世界门控
      "版本表",              // 偏移表命中
      "自动推导",            // 签名自动推导
      "没有匹配的版本偏移表",
      "hook ",
      "材质组",
      "世界内 3D 歌词",       // 就绪标记
      "InGamePlayRender",
      "渲染入口无效",
      "3D文本",              // 换句
      "遮挡模式",            // 穿墙开关
      "圆环自校验",          // 生成后按真实 anchor 反算的结果
      "每帧环带",            // 每 500ms 一行：渲染时的真实坐标
      "圆环定位",            // 每句一行：R / R内 / Xw / Yh / 方向
  };
  for (const char *k : kKeep) {
    if (t.rfind(k, 0) == 0) {
      return true;
    }
  }
  return false;
}

// 正式版只落盘“低频启动/错误”诊断行；高频逐帧行仍然完全关闭，避免 FUSE 写入拖慢渲染。
bool keepReleaseFile(const std::string &t) {
  static const char *kKeep[] = {
      "E ", "=== ", "符号:", "字体", "版本表", "自动推导",
      "没有匹配的版本偏移表", "hook ", "材质", "材质组",
      "世界内 3D 歌词", "渲染入口无效",
  };
  for (const char *k : kKeep) {
    if (t.rfind(k, 0) == 0) return true;
  }
  return false;
}

void logLine(const std::string &text) {
  if (kReleaseBuild) {
    if (text.size() > 1 && text[0] == 'E') {
      __android_log_print(ANDROID_LOG_ERROR, kTag, "%s", text.c_str());
    }
    if (!keepReleaseFile(text)) return;
    std::lock_guard<std::mutex> lock(gLogMutex);
    if (gLog == nullptr) return;
    std::fwrite(text.data(), 1, text.size(), gLog);
    std::fflush(gLog);
    return;
  }
  if (!keepInRelease(text)) {
    return;
  }
  std::lock_guard<std::mutex> lock(gLogMutex);
  __android_log_print(ANDROID_LOG_INFO, kTag, "%s", text.c_str());
  if (gLog == nullptr) {
    return;
  }
  std::fwrite(text.data(), 1, text.size(), gLog);
  std::fflush(gLog);
}

std::size_t minecraftSoSize() {
  std::FILE *fm = std::fopen("/proc/self/maps", "r");
  if (fm == nullptr) {
    return 0;
  }
  char line[1024];
  std::string path;
  while (std::fgets(line, sizeof(line), fm) != nullptr) {
    const char *hit = std::strstr(line, "/libminecraftpe.so");
    if (hit == nullptr) {
      continue;
    }
    path = hit;
    const std::size_t nl = path.find('\n');
    if (nl != std::string::npos) {
      path.resize(nl);
    }
  }
  std::fclose(fm);
  if (path.empty()) {
    return 0;
  }
  std::FILE *f = std::fopen(path.c_str(), "rb");
  if (f == nullptr) {
    return 0;
  }
  std::fseek(f, 0, SEEK_END);
  const long sz = std::ftell(f);
  std::fclose(f);
  return sz > 0 ? static_cast<std::size_t>(sz) : 0;
}

void initWorldOffsets() {
  static std::atomic<int> sStage{0};
  const int stage = sStage.load(std::memory_order_relaxed);
  const bool known = gVersionKnown.load(std::memory_order_relaxed);
  if (known) {
    if (stage == 2) {
      return;
    }
  } else if (stage != 0) {
    return;
  }
  bool v70 = false;
  const char *why = "";
  std::size_t sz = 0;
  if (known) {
    v70 = gVersionIs70.load(std::memory_order_relaxed);
    why = "版本表";
  } else {
    sz = minecraftSoSize();
    v70 = (sz >= 343000000);
    why = (sz == 0) ? "so探测失败-兜底" : "so大小";
  }
  if (v70) {
    gOffRendererPlayer = 0x440;
    gOffCamera = 0x61C;
    gOffRotation = 0x240;
    gOffWorld = 0x1F8;
  } else {
    gOffRendererPlayer = 0x430;
    gOffCamera = 0x614;
    gOffRotation = 0x238;
    gOffWorld = 0x1F0;
  }
  sStage.store(known ? 2 : 1, std::memory_order_relaxed);
  char buf[256];
  std::snprintf(buf, sizeof(buf),
                "偏移表 依据=%s so=%zu 版本=%s player=0x%zX cam=0x%zX "
                "rot=0x%zX world=0x%zX\n",
                why, sz, v70 ? "70.x" : "62-66.x",
                gOffRendererPlayer, gOffCamera, gOffRotation, gOffWorld);
  logLine(buf);
}

bool worldHandlesOpen() {
  DIR *dir = ::opendir("/proc/self/fd");
  if (dir == nullptr) {
    return false;
  }
  bool found = false;
  char link[64];
  char target[512];
  while (dirent *ent = ::readdir(dir)) {
    if (ent->d_name[0] == '.') {
      continue;
    }
    std::snprintf(link, sizeof(link), "/proc/self/fd/%s", ent->d_name);
    const ssize_t n = ::readlink(link, target, sizeof(target) - 1);
    if (n <= 0) {
      continue;
    }
    target[n] = '\0';
    if (std::strstr(target, "minecraftWorlds/") == nullptr) {
      continue;
    }
    if (std::strstr(target, "/db/") != nullptr ||
        std::strstr(target, ".ldb") != nullptr ||
        std::strstr(target, "MANIFEST") != nullptr ||
        std::strstr(target, "/CURRENT") != nullptr) {
      found = true;
      break;
    }
  }
  ::closedir(dir);
  return found;
}

bool worldHandlesOpenCached() {
  static std::atomic<long long> sNextMs{0};
  static std::atomic<bool> sValue{false};
  const long long now = nowMs();
  if (now < sNextMs.load(std::memory_order_relaxed)) {
    return sValue.load(std::memory_order_relaxed);
  }
  sNextMs.store(now + 200, std::memory_order_relaxed);
  const bool v = worldHandlesOpen();
  sValue.store(v, std::memory_order_relaxed);
  return v;
}
bool pageMapped(const void *p) {
  if (p == nullptr) {
    return false;
  }
  const auto a = reinterpret_cast<std::uintptr_t>(p);
  if (a < 0x10000) {
    return false;
  }
  const long ps = ::sysconf(_SC_PAGESIZE);
  if (ps <= 0) {
    return false;
  }
  const std::uintptr_t base = a & ~(static_cast<std::uintptr_t>(ps) - 1);
  unsigned char vec = 0;
  if (::mincore(reinterpret_cast<void *>(base),
                static_cast<std::size_t>(ps), &vec) != 0) {
    return false;
  }
  return (vec & 1) != 0;
}

std::atomic<bool> gRotResolved{false};

std::string gLogPathHint;

void ensureLogOpen() {
  if (gLog != nullptr || gLogPathHint.empty()) {
    return;
  }
  gLog = std::fopen(gLogPathHint.c_str(), "w");
  if (gLog == nullptr) {
    const std::size_t slash = gLogPathHint.find_last_of('/');
    if (slash != std::string::npos) {
      const std::string alt =
          gLogPathHint.substr(0, slash) + "/world_mesh2.log";
      gLog = std::fopen(alt.c_str(), "w");
    }
  }
  if (gLog == nullptr) {
    __android_log_print(ANDROID_LOG_WARN, kTag,
                        "world mesh log reopen failed path=%s errno=%d",
                        gLogPathHint.c_str(), errno);
    return;
  }
  logLine(std::string("=== 日志已重开 ===\n路径=") + gLogPathHint + "\n");
}

std::size_t detectRotationOffset(void *player) {
  static const std::size_t kCands[] = {0x238, 0x240, 0x248, 0x230,
                                       0x250, 0x258, 0x228, 0x260};
  for (std::size_t off : kCands) {
    void *rot = peek<void *>(player, off);
    if (!validPtr(rot) || !pageMapped(rot)) {
      continue;
    }
    const float pitch = peek<float>(rot, 0);
    const float yaw = peek<float>(rot, 4);
    if (!std::isfinite(pitch) || !std::isfinite(yaw)) {
      continue;
    }
    if (pitch < -91.0f || pitch > 91.0f) {
      continue;
    }
    if (yaw < -720.0f || yaw > 720.0f) {
      continue;
    }
    char buf[192];
    std::snprintf(buf, sizeof(buf),
                  "rotation 偏移探测命中 0x%zX (pitch=%.2f yaw=%.2f)\n", off,
                  pitch, yaw);
    logLine(buf);
    return off;
  }
  return 0;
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
  static const char *kDepthFirst[] = {"name_tag_depth_tested", "name_tag",
                                      "selection_box"};
  static const char *kThroughFirst[] = {"name_tag", "name_tag_depth_tested",
                                        "selection_box"};
  const char **names = gThroughWall.load() ? kThroughFirst : kDepthFirst;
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

std::vector<unsigned char> gFontData;
stbtt_fontinfo gFont{};
bool gFontReady = false;
std::atomic<int> gFontRequestSeq{0};

bool loadFont() {
  if (gFontReady) {
    return true;
  }
  std::string userFile;
  const musicmod::FontMode mode = musicmod::currentFontMode(userFile);
  musicmod::PickedFont pick;
  if (!musicmod::pickCjkFont(musicmod::fontDataDir(), mode, userFile,
                                  pick)) {
    logLine("字体不可用：候选全部低于覆盖率门槛，3D 歌词停用\n");
    return false;
  }
  if (!stbtt_InitFont(&gFont, pick.data.data(), pick.faceOffset)) {
    logLine("字体初始化失败: " + pick.path + "\n");
    return false;
  }
  gFontData.swap(pick.data);
  gFontReady = true;
  char buf[384];
  std::snprintf(buf, sizeof(buf), "字体已加载: %s face=%d 覆盖率=%d/%d mode=%d\n",
                pick.path.c_str(), pick.faceOffset, pick.score, 12,
                static_cast<int>(mode));
  logLine(buf);
  return true;
}


struct PixelRun {
  float x0 = 0.0f;    // 左端点（世界单位，与 Pixel::x 同尺度）
  float x1 = 0.0f;    // 右端点
  float y = 0.0f;     // 该行的中心（竖直合并后 = 最后合并进来的那一行）
  float yLow = 0.0f;
  float yHigh = 0.0f;
  int charIdx = 0;
};

struct Pixel {
  float x = 0;
  float y = 0;
  int charIdx = 0;  // 属于第几个字符，卡拉 OK 逐字高亮用
  unsigned char a = 255;
};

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

int wordIndexOfCps(const std::vector<unsigned int> &cps,
                   std::vector<int> &out) {
  out.clear();
  out.reserve(cps.size());
  int word = -1;
  bool prevAsciiWord = false;
  for (unsigned int cp : cps) {
    const bool isSpace = (cp == ' ' || cp == 0x09 || cp == 0x3000 || cp == '\n');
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

std::atomic<int> gScreenW{2400};
std::atomic<int> gScreenH{1080};

float maxWidthFromDist(float dist) {
  const float d = (dist > 0.1f) ? dist : 0.1f;
  return 2.0f * d * 0.7002f * 0.92f;
}

// 点阵分辨率按“屏幕像素需求”走：同样字号在距离镜头 1 格时比 10 格时
// 需要大得多的栅格；之前只按字号算，默认距离 3 格下 34px 点阵实际占了
// 约 1.7 屏幕像素，16 档覆盖率也补不回放大后的阶梯。
// 这里用屏幕高度 / 纵向 FOV / 当前距离算出屏幕上 1 个世界单位多少像素，
// 令每个点阵像素不超过约 1 屏幕像素。栅格上限取当前屏幕高度：最极端
// （最大字号 0.03、距离 1.0、竖直 FOV 70°）需要约 0.64×屏高，因此该上限
// 能覆盖 UI 允许的所有字号/距离组合。返回按 4px 量化，距离拖动不会每帧重建。
// 6.7.32：屏幕像素需求（未量化、未封顶）—— 只给诊断用，能直接看出「需求 vs 实际光栅」。
float rasterNeedPx(float pxSize, float dist) {
  const float px = (pxSize > 0.0001f) ? pxSize : kPxSize;
  const float d = (dist > 0.1f) ? dist : 3.0f;
  const int screenH = gScreenH.load(std::memory_order_relaxed);
  const float h = screenH > 0 ? static_cast<float>(screenH) : 1080.0f;
  const float ppu = h / (2.0f * d * 0.7002f);  // 纵向 FOV 70°
  return px * 30.0f * ppu;
}

// 6.7.32：耗时高时只降「柔光层数」，绝不砍文字的 16 档覆盖率（档 0..9 是抗锯齿
// 边缘，一砍字边就发硬、观感「糊」 —— 这正是 6.2.8 修过、后来又被改回砍档那个退化）。
int glowLayerBudget() {
  const float e = gLyricCostEma.load(std::memory_order_relaxed);
  if (e > 3.0f) return 1;
  if (e > 2.0f) return 2;
  if (e > 1.2f) return 3;
  return 4;
}

float rasterForPx(float pxSize, float dist) {
  const float px = (pxSize > 0.0001f) ? pxSize : kPxSize;
  const float d = (dist > 0.1f) ? dist : 3.0f;
  const int screenH = gScreenH.load(std::memory_order_relaxed);
  const float h = screenH > 0 ? static_cast<float>(screenH) : 1080.0f;
  float r = rasterNeedPx(pxSize, dist);
  // 旧 16 档逐像素几何的顶点数随 raster 近似平方增长；屏幕高度封顶在
  // 极端近距/大字号时会直接变成几万条四边形。这里统一封顶 160px。
  const float maxR = std::max(34.0f, std::min(h, 160.0f));
  r = std::max(34.0f, std::min(maxR, r));
  // 距离/窗口尺寸连续变化时，4px 一档足以避免每帧重建，又不改变视觉。
  r = 34.0f + std::ceil((r - 34.0f) / 4.0f) * 4.0f;
  return std::min(maxR, r);
}

bool buildMesh(const std::string &text, std::vector<Pixel> &out, float &stepOut,
               int &charCountOut, float pxSize, float maxWidthUnits,
               float rasterPx) {
  if (!loadFont() || text.empty()) {
    return false;
  }
  constexpr float kLegacyRaster = 30.0f;
  const float raster = rasterForPx(pxSize, 3.0f);
  const float rasterUsed = (rasterPx > 0.0f) ? rasterPx : raster;
  const float size = rasterUsed;
  const float scale = stbtt_ScaleForPixelHeight(&gFont, size);
  const std::vector<unsigned int> cps = utf8ToCps(text);
  std::vector<int> wordOf;
  const int wordCount = wordIndexOfCps(cps, wordOf);
  int firstNl = -1;
  for (int qi = 0; qi < static_cast<int>(cps.size()); ++qi) {
    if (cps[static_cast<std::size_t>(qi)] == '\n') { firstNl = qi; break; }
  }
  int mainWordCount = wordCount;
  if (firstNl >= 0) {
    mainWordCount = 0;
    for (int qi = 0; qi < firstNl; ++qi) {
      mainWordCount = std::max(mainWordCount,
          wordOf[static_cast<std::size_t>(qi)] + 1);
    }
  }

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
  const float stepPerPx = ((pxSize > 0.0001f) ? pxSize : kPxSize) *
                          (kLegacyRaster / rasterUsed);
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

  std::vector<int> lineBegin;
  lineBegin.push_back(0);
  {
    const int n = static_cast<int>(cps.size());
    int a2 = 0;
    float lineW = 0.0f;
    while (a2 < n) {
      if (cps[static_cast<std::size_t>(a2)] == '\n') {
        ++a2;
        lineBegin.push_back(a2);
        lineW = 0.0f;
        continue;
      }
      const int w = wordOf[static_cast<std::size_t>(a2)];
      int b2 = a2;
      float wordW = 0.0f;
      while (b2 < n && cps[static_cast<std::size_t>(b2)] != '\n'
             && wordOf[static_cast<std::size_t>(b2)] == w) {
        wordW += adv[static_cast<std::size_t>(b2)];
        ++b2;
      }
      if (lineW > 0.0f && (lineW + wordW) > static_cast<float>(maxPx)) {
        lineBegin.push_back(a2);
        lineW = 0.0f;
      }
      lineW += wordW;
      a2 = b2;
    }
  }
  const int lineCount = static_cast<int>(lineBegin.size());
  const float lineStepPx = lineH * 1.10f;

  out.clear();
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
      if (cps[static_cast<std::size_t>(q)] == '\n') continue;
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
      if (cp == '\n') continue;
      const int ownerIdx = (firstNl >= 0 && q > firstNl)
                               ? 0xFFFF : wordOf[static_cast<std::size_t>(q)];
      // 字体里没有这个字形时不要拿 .notdef 画方框。
      // .notdef 在 Noto / MiSans 里就是个空心矩形（实测 12x20、alpha 总量 17783），
      // 正是玩家看到的那一排 □。这里直接跳过，宽度照常推进，
      // 视觉上是一个透明缺口，比一屏方框好判断得多。
      if (stbtt_FindGlyphIndex(&gFont, static_cast<int>(cp)) == 0) {
        penX += adv[static_cast<std::size_t>(q)];
        continue;
      }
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
        // 覆盖度直接带入，不再二值化。门槛取 16（约 6%）：
        // 16 档覆盖率 + 逐顶点颜色能把最外圈的半透明边缘也保住。
        const std::size_t off =
            static_cast<std::size_t>(y) * static_cast<std::size_t>(rowW) +
            static_cast<std::size_t>(x);
        const unsigned char cov = alpha[off];
        if (cov < 16) {
          continue;
        }
        Pixel p;
        p.a = cov;
        p.x = (static_cast<float>(x) - cx) * stepPerPx;
        // 屏幕 y 向下、世界 y 向上，所以要取反。
        p.y = (cy - static_cast<float>(y) + lineOffsetPx) * stepPerPx;
        p.charIdx = (owner[off] == 0xFFFF) ? -1 : static_cast<int>(owner[off]);
        out.push_back(p);
      }
    }
  }
  stepOut = stepPerPx;
  charCountOut = mainWordCount;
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
// 准星避让角：屏幕中心这块区域绝对不允许出现字。
// 5 度实测不够——竖直 FOV 约 70 度，5 度只覆盖屏幕中心上下 7%，
// 玩家的准星周围一圈仍然会有字压进来。14 度覆盖中心上下约 20%，
// 是measure 出来的红圈范围。
constexpr float kClearDegEq = 14.0f;
// 上界：再往上就顶到屏幕边缘。28 度配合「高度」滑块 0~1.5 格，
// 让滑块全程都有实际效果（20 度时 1.5 格会被提前夹死）。
constexpr float kTopDegEq = 28.0f;
constexpr float kPi2Eq = 3.14159265f / 180.0f;
// 实时视口尺寸：main.cpp 每帧调 setWorldScreenSize 写进来。
// 水平半视场必须跟着宽高比走，不能用固定 57.3 度
// —— 20:9 实际约 65 度、4:3 只有约 47 度，写死会把字推出屏幕。
// 纵向 FOV 假设 70 度（游戏默认）；横向按宽高比推。
constexpr float kVFovHalfDeg = 35.0f;

float hHalfDegNow() {
  const int w = gScreenW.load(std::memory_order_relaxed);
  const int h = gScreenH.load(std::memory_order_relaxed);
  if (w <= 0 || h <= 0) {
    return 57.3f;
  }
  const float aspect = static_cast<float>(w) / static_cast<float>(h);
  return std::atan(std::tan(kVFovHalfDeg * kPi2Eq) * aspect) * 57.2957795f;
}

struct Panel {
  std::string text;
  std::vector<Pixel> pixels;
  float step = 0.0f;
  float rasterPx = 0.0f;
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
  // 跟随模式：生成时把锚点相对相机的偏移拆成「右方向标量 + 世界Y标量」，
  // 之后每帧用当前相机与朝向重建，面板就会一直贴在玩家眼前。
  // 用标量而不是整向量，是为了让水平散布在转向时保持相对关系。
  bool follow = false;
  float relR = 0.0f;   // 沿面板右方向的偏移（水平散布）
  float relU = 0.0f;   // 相对相机的高度偏移（含抬升 + 垂直散布）
  // 距离跟随的基准：生成时的锚点与相机位置。
  // 每帧用「当前相机 − 生成时相机」得到玩家位移，整块加到锚点上，
  // 字与玩家的相对位置就永远等于生成那一刻：距离不变，朝向也不变。
  Vec3 baseAnchor{};
  Vec3 baseCam{};
  // 跟随用的水平方向（世界坐标，已归一化，y 恒为 0）。
  // 生成那一刻从相机指向字的水面投影，之后永不改变 ——
  // 这就是「角度不跟随」：方向锁死，只有距离跟着滑块走。
  Vec3 baseDir{};
  // 生成时锁定的「方向相对视线的水平偏角」（弧度，有符号）。
  // 跟随模式每帧用它把方向贴到当前视线上：
  // 字永远落在正前方 ±该偏角的范围内，不会再跑到视野外。
  float spreadAngle = 0.0f;
  // 玩家在「3D歌词设置 → 高度」里设的值（世界单位，1 = 一格）。
  // 单独存一份是因为跟随模式每帧都要拿它和避让线重新夹紧：
  // relU 是生成时已夹紧的结果，直接复用会二次叠加避让量。
  float baseLift = 0.42f;
  // 生成那一刻的「总仰角」（视线仰角 + 抬升角，弧度）。
  // 位置从此完全静止：不再每帧按当前俯仰重算，也不跟玩家上下看。
  float baseElev = 0.0f;
  // 面板半高（世界单位）。避让量 = tan(角度) × 距离 + 半高，
  // 所以半高必须跟着面板走，不能用一个固定常数。
  float halfH = 0.0f;
  // ==== Muonium 式跟随（逆向自 MuoniumPlayer WorldLyricsState）====
  // 生成时相对视线的方位角 / 仰角（弧度），仅作诊断与扩展用。
  float baseYawRad = 0.0f;
  float basePitchRad = 0.0f;
  // 生成时相对视线的方位角 / 仰角（度）。
  // 当前不参与定位：跟随只做平移，角度不跟随视线。
  // 留着是因为「某句生成时相对相机的方向」在诊断与重投影时有用，
  // 且以后若要加「锁定视线」选项可以直接用。
  float relYawDeg = 0.0f;
  float relPitchDeg = 0.0f;
  // 方位弹簧的角速度（度/秒）。弹簧把超出视锥的方位拉回边界。
  float vYaw = 0.0f;
  float vPitch = 0.0f;
  // 上一帧眼睛位置：平移跟随靠它算位移。
  Vec3 lastEye{};
  bool eyeValid = false;
  // 生成时的自适应推远量（格）。跟随循环的 target 必须加上它，
  // 否则每帧把距离滑回滑块值，跑动时的推远会被立刻抵消。
  float extraDistSpawn = 0.0f;
  // 整句的真实世界半宽 / 半高（格）。必须用点阵实际范围，
  // 不能用固定角度：4 字句半宽约 8 度，20 字句能到 25 度，
  // 按 12 度算长句会在弹簧边界处被裁出屏幕。
  float halfWWorld = 0.0f;
  float halfHWorld = 0.0f;
  // 随视角转动：上一帧相机 yaw/pitch（度）；生成时视为有效。
  float viewLastYawDeg = 0.0f;
  float viewLastPitchDeg = 0.0f;
  bool viewValid = false;
  // 视觉惯性：绘制用的平滑锚点。物理 anchor 仍由跟随/拉回逻辑管理，
  // drawAnchor 用一阶低通追它，镜头/玩家移动时产生轻微拖尾。
  Vec3 drawAnchor{};
  // 生成那一刻的相机 yaw / pitch（度）。
  // 「3D歌词跟随玩家」关掉后，绘制侧用它们构造 billboard，
  // 字就固定成世界里的牌子，不再每帧转向玩家。
  float faceYawDeg = 0.0f;
  float facePitchDeg = 0.0f;
  // 按 alpha 档预分组。原来绘制时每个档位都把 pixels 整表扫一遍，
  // 16 档若逐档扫描会是 16N 次判断；预分组之后每档只碰自己的元素，合计仍是 N。
  std::vector<PixelRun> byBand[kAlphaBands];
  // 细粒度副本：每像素一条、不合并，只在消失动画期间用。
  // 炸散是逐像素的，用合并后的横条会变成条状碎片，粗糙 5~6 倍。
  // 消失只持续 kExitMs（620ms），这期间顶点数临时回到约 1.6 万/句。
  std::vector<PixelRun> byBandFine[kAlphaBands];
  // 光晕不区分覆盖率档位（同一层所有像素 alpha 相同），把 alpha>=160 的
  // 所有像素按一个 union mask 合并，跨档边界的相邻像素也能并成一条，
  // 减少 4 层光晕的四边形数。
  std::vector<PixelRun> glowRuns;
  std::vector<PixelRun> glowRunsFine;
  std::vector<PixelRun> glowRuns5[kGlowLayers5];
};

// 把一组像素按 (字, 行, x) 排好，合并同字同行的连续像素；需要光晕时
// 传入的集合就是所有 alpha>=160 的像素 union。输出合并条和逐像素副本。
void mergeRunsFromPixels(std::vector<const Pixel *> &src, float step,
                         std::vector<PixelRun> &out,
                         std::vector<PixelRun> &fine) {
  out.clear();
  fine.clear();
  if (src.empty()) {
    return;
  }
  const float gap = (step > 1e-5f) ? (step * 1.2f) : 0.02f;
  std::sort(src.begin(), src.end(), [](const Pixel *u, const Pixel *v) {
    if (u->charIdx != v->charIdx) {
      return u->charIdx < v->charIdx;
    }
    if (u->y != v->y) {
      return u->y < v->y;
    }
    return u->x < v->x;
  });
  out.reserve(src.size() / 4 + 8);
  for (const Pixel *px : src) {
    if (!out.empty()) {
      PixelRun &last = out.back();
      // 同一字、同一行、x 间隔不超过一个半格子 -> 接上
      if (last.charIdx == px->charIdx &&
          std::fabs(last.y - px->y) < gap * 0.5f &&
          px->x <= last.x1 + gap) {
        if (px->x > last.x1) {
          last.x1 = px->x;
        }
        continue;
      }
    }
    PixelRun r;
    r.x0 = px->x;
    r.x1 = px->x;
    r.y = px->y;
    r.charIdx = px->charIdx;
    out.push_back(r);
  }
  // ── 竖直合并 ──
  // 同字、x 边界几乎一致、y 相邻的横条合并；只在 x 边界差 < 0.35 个
  // 格子时合并，横笔画不会误合，视觉上没有变化。
  const float halfH =
      ((step > 1e-5f) ? (step * 1.35f) : 0.02f) * 0.5f;
  const float kDx = (step > 1e-5f) ? (step * 0.35f) : 0.006f;
  const float kDy = (step > 1e-5f) ? (step * 1.6f) : 0.03f;
  for (auto &r : out) {
    r.yLow = r.y - halfH;
    r.yHigh = r.y + halfH;
  }
  std::sort(out.begin(), out.end(), [](const PixelRun &u, const PixelRun &v) {
    if (u.charIdx != v.charIdx) {
      return u.charIdx < v.charIdx;
    }
    if (u.x0 != v.x0) {
      return u.x0 < v.x0;
    }
    if (u.x1 != v.x1) {
      return u.x1 < v.x1;
    }
    return u.y < v.y;
  });
  {
    std::size_t w = 0;
    for (std::size_t ri = 0; ri < out.size(); ++ri) {
      const PixelRun &cur = out[ri];
      if (w > 0) {
        PixelRun &last = out[w - 1];
        const float dy = cur.y - last.y;
        if (last.charIdx == cur.charIdx &&
            std::fabs(last.x0 - cur.x0) <= kDx &&
            std::fabs(last.x1 - cur.x1) <= kDx && dy > 0.0f &&
            dy <= kDy) {
          last.yHigh = cur.y + halfH;
          last.y = cur.y;  // 记最新一行，供下一次相邻判断
          continue;
        }
      }
      out[w++] = cur;
    }
    out.resize(w);
  }
  // 细粒度副本：一个像素一条，不合并；只在消失炸散时使用。
  fine.reserve(src.size());
  for (const Pixel *px : src) {
    PixelRun r;
    r.x0 = px->x;
    r.x1 = px->x;
    r.y = px->y;
    r.yLow = px->y - halfH;
    r.yHigh = px->y + halfH;
    r.charIdx = px->charIdx;
    fine.push_back(r);
  }
}

// 用字形距离场生成柔光轮廓。每个词单独计算（受逐字弹出/揭示控制），
// 以像素格为单位做两遍倒角距离变换，再按阈值切成 5 层由外到内叠加。
// 这样光晕边界沿字形平滑衰减，不再是逐像素方块向外扩。
void buildGlowLayers5(Panel &p) {
  for (int l = 0; l < kGlowLayers5; ++l) {
    p.glowRuns5[l].clear();
  }
  if (p.pixels.empty() || p.charCount <= 0 || !(p.step > 1e-5f)) {
    return;
  }
  const float step = p.step;
  constexpr int kPad = 8;
  static const float kThresh[kGlowLayers5] = {0.10f, 0.19f, 0.30f, 0.44f, 0.62f};
  constexpr float kSigma = 3.4f;
  float radius[kGlowLayers5];
  for (int l = 0; l < kGlowLayers5; ++l) {
    radius[l] = kSigma * std::sqrt(-2.0f * std::log(kThresh[l]));
  }
  std::vector<std::vector<const Pixel *>> groups(
      static_cast<std::size_t>(p.charCount));
  for (const Pixel &px : p.pixels) {
    int ci = px.charIdx;
    if (ci < 0) ci = 0;
    if (ci >= p.charCount) ci = p.charCount - 1;
    groups[static_cast<std::size_t>(ci)].push_back(&px);
  }
  constexpr float kInf = 1.0e9f;
  constexpr float kDiag = 1.41421356f;
  struct Active {
    float x0 = 0.0f;
    float x1 = 0.0f;
    std::size_t idx = 0;
  };
  for (int ci = 0; ci < p.charCount; ++ci) {
    const auto &g = groups[static_cast<std::size_t>(ci)];
    if (g.empty()) continue;
    float minX = g[0]->x, maxX = g[0]->x;
    float minY = g[0]->y, maxY = g[0]->y;
    for (const Pixel *px : g) {
      minX = std::min(minX, px->x);
      maxX = std::max(maxX, px->x);
      minY = std::min(minY, px->y);
      maxY = std::max(maxY, px->y);
    }
    const int gw = static_cast<int>(std::lround((maxX - minX) / step)) + 1;
    const int gh = static_cast<int>(std::lround((maxY - minY) / step)) + 1;
    if (gw <= 0 || gh <= 0 || gw > 128 || gh > 128) continue;
    const int W = gw + 2 * kPad;
    const int H = gh + 2 * kPad;
    std::vector<float> dist(static_cast<std::size_t>(W) *
                                static_cast<std::size_t>(H),
                            kInf);
    for (const Pixel *px : g) {
      const int ix =
          static_cast<int>(std::lround((px->x - minX) / step)) + kPad;
      const int iy =
          static_cast<int>(std::lround((px->y - minY) / step)) + kPad;
      if (ix >= 0 && ix < W && iy >= 0 && iy < H) {
        dist[static_cast<std::size_t>(iy) * W + ix] = 0.0f;
      }
    }
    for (int y = 0; y < H; ++y) {
      for (int x = 0; x < W; ++x) {
        const std::size_t i = static_cast<std::size_t>(y) * W + x;
        float d = dist[i];
        if (x > 0) d = std::min(d, dist[i - 1] + 1.0f);
        if (y > 0) {
          d = std::min(d, dist[i - W] + 1.0f);
          if (x > 0) d = std::min(d, dist[i - W - 1] + kDiag);
          if (x + 1 < W) d = std::min(d, dist[i - W + 1] + kDiag);
        }
        dist[i] = d;
      }
    }
    for (int y = H - 1; y >= 0; --y) {
      for (int x = W - 1; x >= 0; --x) {
        const std::size_t i = static_cast<std::size_t>(y) * W + x;
        float d = dist[i];
        if (x + 1 < W) d = std::min(d, dist[i + 1] + 1.0f);
        if (y + 1 < H) {
          d = std::min(d, dist[i + W] + 1.0f);
          if (x > 0) d = std::min(d, dist[i + W - 1] + kDiag);
          if (x + 1 < W) d = std::min(d, dist[i + W + 1] + kDiag);
        }
        dist[i] = d;
      }
    }
    const float ox = minX - static_cast<float>(kPad) * step;
    const float oy = minY - static_cast<float>(kPad) * step;
    const float half = step * 0.675f;
    for (int l = 0; l < kGlowLayers5; ++l) {
      const float rad = radius[l];
      auto &out = p.glowRuns5[l];
      std::vector<Active> prev;
      for (int y = 0; y < H; ++y) {
        std::vector<Active> cur;
        int x = 0;
        while (x < W) {
          while (x < W && dist[static_cast<std::size_t>(y) * W + x] > rad) {
            ++x;
          }
          if (x >= W) break;
          const int x0 = x;
          while (x < W && dist[static_cast<std::size_t>(y) * W + x] <= rad) {
            ++x;
          }
          const int x1 = x - 1;
          const float wx0 = ox + static_cast<float>(x0) * step;
          const float wx1 = ox + static_cast<float>(x1) * step;
          const float wy = oy + static_cast<float>(y) * step;
          bool merged = false;
          for (const Active &a : prev) {
            if (std::fabs(a.x0 - wx0) < step * 0.05f &&
                std::fabs(a.x1 - wx1) < step * 0.05f) {
              PixelRun &r = out[a.idx];
              r.yHigh = wy + half;
              r.y = wy;
              cur.push_back({a.x0, a.x1, a.idx});
              merged = true;
              break;
            }
          }
          if (!merged) {
            PixelRun r;
            r.x0 = wx0;
            r.x1 = wx1;
            r.y = wy;
            r.yLow = wy - half;
            r.yHigh = wy + half;
            r.charIdx = ci;
            out.push_back(r);
            cur.push_back({wx0, wx1, out.size() - 1});
          }
        }
        prev.swap(cur);
      }
    }
  }
}

// 把像素按 alpha 档分组，再把同字同行的连续像素合并成横条；
// 同时生成 alpha>=160 的光晕 union mask（跨档合并，减少光晕顶点）。
void splitBands(Panel &p) {
  for (int b = 0; b < kAlphaBands; ++b) {
    p.byBand[b].clear();
    p.byBandFine[b].clear();
  }
  p.glowRuns.clear();
  p.glowRunsFine.clear();
  std::vector<const Pixel *> tmp[kAlphaBands];
  std::vector<const Pixel *> glow;
  for (const Pixel &px : p.pixels) {
    const int b = bandIndex(px.a);
    tmp[b].push_back(&px);
    if (b >= kGlowMinBand) {
      glow.push_back(&px);
    }
  }
  for (int b = 0; b < kAlphaBands; ++b) {
    mergeRunsFromPixels(tmp[b], p.step, p.byBand[b], p.byBandFine[b]);
  }
  mergeRunsFromPixels(glow, p.step, p.glowRuns, p.glowRunsFine);
  buildGlowLayers5(p);
}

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
      std::string timingText = text;
      const std::size_t nl = timingText.find('\n');
      if (nl != std::string::npos) timingText.resize(nl);
      const std::vector<unsigned int> cps = utf8ToCps(timingText);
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
  const float baseRaster = rasterForPx(basePx, layout.dist);
  p.rasterPx = baseRaster;
  // 6.7.32：点阵诊断（"E " 前缀在正式版也会落盘 + 进 logcat）——「字糊」靠这行自查：
  // 需求(未封顶)/实际光栅/每 texel 占几个屏幕像素/发光/方案/柔光层数/当前耗时。
  {
    char dbgp[360];
    const float need = rasterNeedPx(basePx, layout.dist);
    const int sh = gScreenH.load(std::memory_order_relaxed);
    const bool gl = gGlow.load(std::memory_order_relaxed);
    std::snprintf(dbgp, sizeof(dbgp),
                  "E 点阵: 字号=%.5f 距离=%.2f 屏高=%d 需求=%.1f 光栅=%.0f "
                  "每texel=%.2fpx 发光=%d 强度=%.2f 方案=%d 柔光层=%d "
                  "耗时=%.2fms\n",
                  basePx, layout.dist, sh, need, baseRaster,
                  baseRaster > 0.01f ? need / baseRaster : 0.0f, gl ? 1 : 0,
                  gGlowStrength.load(std::memory_order_relaxed),
                  gScheme.load(std::memory_order_relaxed),
                  gl ? glowLayerBudget() : 0,
                  gLyricCostEma.load(std::memory_order_relaxed));
    logLine(dbgp);
  }
  if (!buildMesh(text, p.pixels, p.step, p.charCount, basePx,
                 maxWidthUnits, baseRaster)) {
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
    float minX = 0.0f;
    float maxX = 0.0f;
    bool firstPx = true;
    for (const auto &px : p.pixels) {
      if (firstPx) {
        minY = maxY = px.y;
        minX = maxX = px.x;
        firstPx = false;
      } else {
        minY = std::min(minY, px.y);
        maxY = std::max(maxY, px.y);
        minX = std::min(minX, px.x);
        maxX = std::max(maxX, px.x);
      }
    }
    halfH = (maxY - minY) * 0.5f;
    // 整句真实半宽：弹簧与生成都用它换算成角度。
    //
    // 注意：这里必须是「实际渲染范围」，不是「笔画跨度」。
    // 绘制时每条横条的实际半宽是
    //   hw = ((x1 - x0) + step) * 0.5 + step * 0.175
    // 也就是比笔画跨度每侧多 step*1.175。若只按笔画跨度算，
    // 判定用的矩形会比真实渲染小一整圈笔画余量，
    // 屏幕上就会出现「日志说合格、画面却压圈」。
    // 高度同理：q 已含 1.35 倍重叠，约 step*0.35。
    const float kHalfWPad = p.step * 1.175f;
    const float kHalfHPad = p.step * 0.35f;
    p.halfWWorld = (maxX - minX) * 0.5f + kHalfWPad;
    p.halfHWorld = halfH + kHalfHPad;
  }
  // 原来 8 度：dist=6 时光这一项就要抬 0.84 格，再加上字号半高，
  // 字被推得永远贴在屏幕上半部分。收到 5 度，既躲开准星又不至于顶太高。
  // 自适应会把字往后推最多 8 格，所以抬高量必须按「实际距离」算。
  // 原来两处都用 layout.dist（基础距离），距离被推到 11 格时
  // 抬高量还是按 3 格算的，仰角从 20 度掉到 5 度，字直接沉到准星附近，
  // 甚至掉出视野下缘 —— 表现就是「歌词被吃掉了」。
  // 锚点在下面的水平散布块里统一计算（要先拿到 spreadDeg）。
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
  p.extraDistSpawn = extraDist;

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
  // 水平方位：全向 360 度覆盖。
  //
  // 旧的「视线 ±36 度 + 左右交替」只会落在正前方那一片，永远到不了背后。
  // 现在改成绕玩家一整圈的均匀随机：字可以出现在任何方位，
  // 转头找得到就是「世界里的字」，这正是 360 度覆盖的意思。
  // 滑块 0 时仍然钉正前方（=0 度），给需要「只在前方」的场合留后路。
  // 水平方位：只在「当前视线前方」的扇区内随机。
  //
  // 「360 度覆盖」的正确含义是：随着玩家转身、歌词不断生成，
  // 长期能覆盖世界各个方向 —— 不是「同一时刻铺满整个圆周」。
  // 后者会让 50% 的字落在身后（玩家根本看不见，只能转身去找），
  // 而转身后看到的还是按旧朝向算的面板，正好镜像。
  //
  // 扇区半角 38 度：水平半视场约 57 度，给整句字的宽度留 19 度余量，
  // 保证生成瞬间整句都在屏幕内。
  float spreadDeg = 0.0f;
  if (layout.spreadH > 0.001f) {
    constexpr float kSectorDeg = 38.0f;
    spreadDeg = (rnd01() * 2.0f - 1.0f) * kSectorDeg;
  }
  // 锚点：水平方向按「生成时的视线」旋转 spreadDeg，垂直按仰角走。
  //
  // 关键点是「旋转」而不是「加偏移」。
  // 加偏移时 amp 按 liveDist 算，但字的水平投影只有 cos(总仰角)×liveDist；
  // 抬到 60 度投影只剩 0.25 倍，4.09 格的偏移被放大成 68 度，
  // 越过 57.3 度半视场角，字就跑到屏幕左右两侧去了。
  // 旋转之后无论仰角多少，字相对视线的水平角恒等于 spreadDeg。
  {
    const float fh0 = std::sqrt(f.x * f.x + f.z * f.z);
    const Vec3 hdir0 = (fh0 > 1e-4f)
                           ? Vec3{f.x / fh0, 0.0f, f.z / fh0}
                           : Vec3{0.0f, 0.0f, 1.0f};
    const float pitch0 = std::atan2(f.y, std::max(1e-4f, fh0));
    // 垂直：以生成时的视线为基准，向上或向下各覆盖到 60 度。
    // 绝对值下限是 14 度 —— 准星红圈里绝不能有字。
    // 「离准星高度」滑块控制上限：0 → 只在 14 度，1.5 → 随机到 60 度。
    const float maxDeg =
        kClearDegEq + (60.0f - kClearDegEq) *
                          std::min(1.0f, std::max(0.0f, layout.lift / 1.5f));
    const float magDeg = kClearDegEq + rnd01() * (maxDeg - kClearDegEq);
    const float signDeg = (rnd01() < 0.5f) ? 1.0f : -1.0f;
    const float elev0 =
        signDeg * magDeg * kPi2Eq +
        std::atan2(halfH, std::max(0.001f, liveDist));
    const float tp0 =
        std::min(1.4835f, std::max(-1.4835f, pitch0 + elev0));
    // 绕 Y 轴旋转。与后面 p.spreadAngle 的 atan2 反推严格互逆，
    // 符号写反会让左右整个镜像过去。
    const float sr = spreadDeg * kPi2Eq;
    const float ca = std::cos(sr);
    const float sa = std::sin(sr);
    const Vec3 hdirF{hdir0.x * ca + hdir0.z * sa, 0.0f,
                     -hdir0.x * sa + hdir0.z * ca};
    p.anchor = add(cam, scale(hdirF, std::cos(tp0) * liveDist));
    p.anchor.y = cam.y + std::sin(tp0) * liveDist;
    // 总仰角存进面板：之后位置完全静止，不再按当前俯仰重算。
    p.baseElev = tp0;
  }
  // 朝向：法线指向相机（字→相机），生成这一刻算一次，之后永不更新。
  //
  // test3d 直接把 normal 设成生成时的视线方向，因为它的字就在视线正中；
  // 我们的字抬到视线上方 14~28 度，必须真的指向相机，
  // 否则字面是斜的，从玩家角度看会被压窄、读不清。
  // 朝向用「可判定」的方式构造，不再依赖 cross() 顺序的猜测：
  //
  //   1. camRight = normalize(cross(视线, 世界上方))
  //      MC 坐标（+X 东 / +Y 上 / +Z 南，玩家朝 +Z 时右手是 -X）下，
  //      这个叉乘正好给出「屏幕右方向」。
  //   2. right = camRight 去掉法线分量后归一化（投影到字体平面）
  //      —— 保证 right 一定指向屏幕右，文字就不会左右镜像。
  //   3. up = cross(normal, right)，再强制 up.y > 0
  //      —— 保证 up 一定朝上，文字就不会上下颠倒。
  //
  // 文字方向只由 right/up 决定，这两条被强制以后，「反不反」不再是概率问题。
  {
    Vec3 nn = sub(cam, p.anchor);
    const float nl = std::sqrt(nn.x * nn.x + nn.y * nn.y + nn.z * nn.z);
    if (nl > 1e-4f) {
      nn = Vec3{nn.x / nl, nn.y / nl, nn.z / nl};
      p.normal = nn;

      Vec3 camRight = cross(f, worldUp);
      const float cl = std::sqrt(camRight.x * camRight.x +
                                 camRight.y * camRight.y +
                                 camRight.z * camRight.z);
      if (cl > 1e-4f) {
        camRight = Vec3{camRight.x / cl, camRight.y / cl, camRight.z / cl};
        // 去掉沿法线方向的分量，得到字体平面内的「屏幕右」
        const float dn =
            camRight.x * nn.x + camRight.y * nn.y + camRight.z * nn.z;
        Vec3 r = Vec3{camRight.x - nn.x * dn, camRight.y - nn.y * dn,
                      camRight.z - nn.z * dn};
        const float rl = std::sqrt(r.x * r.x + r.y * r.y + r.z * r.z);
        if (rl > 1e-4f) {
          r = Vec3{r.x / rl, r.y / rl, r.z / rl};
          p.right = r;
          Vec3 u = cross(nn, r);
          // up 必须朝上（世界 +Y），反了就翻转
          if (u.y < 0.0f) {
            u = Vec3{-u.x, -u.y, -u.z};
          }
          p.up = u;
        }
      }
    }
  }
  if (layout.spreadV > 0.001f) {
    // 原来是 0 ~ spreadV 的单向随机：平均会把这句整体抬高半个 spreadV。
    // 玩家把上下范围调大以后，字就全堆到屏幕上半部分了。
    // 改成以中心对称的随机，最后再整体夹进 [clearLift, topLift]，
    // 这样是「围绕设定高度散开」，而不是「从设定高度往上跑」。
    // 垂直同样改按角度：0.45 格在 6.5 格距离上只有 ±2 度，等于没散。
    // 滑块 0~1.5 映射成 0~14 度，拉满给 ±7 度，
    // 正好走满避让线 14 度到上限 28 度这一段。
    constexpr float kVMaxDeg = 14.0f;
    constexpr float kVDegToRad = 3.14159265f / 180.0f;
    // 额外 +2.5 度固定抖动：滑块为 0 时也给一点，
    // 让同一侧的句子不会钉在同一条水平线上。
    const float vDeg =
        kVMaxDeg * std::min(1.0f, layout.spreadV / 1.5f) + 2.5f;
    // 垂直偏移直接作用在「仰角」上，不再改世界 y：
    // 锚点已经是 cam.y + sin(总仰角)×距离，单纯加 y 会被跟随循环覆盖，
    // 表现为上下范围滑块完全不起作用。
    const float extraDeg = (rnd01() * 2.0f - 1.0f) * vDeg * 0.5f * tight;
    {
      const float dx = p.anchor.x - cam.x;
      const float dz = p.anchor.z - cam.z;
      const float dh = std::sqrt(dx * dx + dz * dz);
      const float elevCur =
          std::atan2(p.anchor.y - cam.y, std::max(1e-4f, dh));
      const float elevNew =
          std::min(kTopDegEq * kPi2Eq,
                   std::max(kClearDegEq * kPi2Eq,
                            elevCur + extraDeg * kVDegToRad));
      const float dhNew = std::cos(elevNew) * liveDist;
      const float k2 = (dh > 1e-4f) ? (dhNew / dh) : 1.0f;
      p.anchor.x = cam.x + dx * k2;
      p.anchor.z = cam.z + dz * k2;
      p.anchor.y = cam.y + std::sin(elevNew) * liveDist;
    }
  }

  // ==== Muonium 式定位（覆盖上面几轮散布的结果）====
  //
  // 权威实现：MuoniumPlayer `WorldLyricsState.spawn()`
  //   hHalf       = atan(tan(vHalf) * aspect)
  //   halfW       = atan2(整句半宽, 距离)
  //   spreadLimit = max(2, min(hHalf - halfW - 2, spreadDeg))
  //   yaw         = 相机yaw + (±1) * spreadLimit
  //   pitch       = 相机pitch - (3 + rnd*10)
  //   位置        = 眼睛 + yawPitchDirection(yaw, pitch) * 距离
  //
  // 要点：方位记在 (yaw, pitch) 上，之后每帧只做平移跟随与弹簧回中，
  // 既不跟着视线转，也不会被转出屏幕。
  {
    const float camYawDeg = std::atan2(-fwd.x, fwd.z) * 57.2957795f;
    const float camPitchDeg =
        std::asin(std::max(-1.0f, std::min(1.0f, -fwd.y))) * 57.2957795f;
    const float kHHalfDeg = hHalfDegNow();   // 水平半视场（跟随宽高比）
    constexpr float kVHalfDeg = 35.0f;       // 垂直半视场
    // 整句占的水平半角：用点阵真实半宽换算，不再固定 12 度。
    const float kHalfW = std::atan2(p.halfWWorld,
                                    std::max(0.001f, liveDist)) * 57.2957795f;
    // 水平散布：滑块 0~1.4 映射到 0~30 度（Muonium 默认 spreadDeg=30）
    const float spread =
        30.0f * std::min(1.0f, std::max(0.0f, layout.spreadH / 1.4f));
    // 不再 max(2, ...)：空间不足时强制 ±2 度会直接越过可视范围。
    const float availDeg = kHHalfDeg - kHalfW - 2.0f;
    const float spreadLimit =
        (availDeg <= 1.0f) ? 0.0f : std::min(availDeg, spread);
    const float yawDeg = camYawDeg + (rnd01() * 2.0f - 1.0f) * spreadLimit;
    // 纵向：以「摄像机俯仰」为中心上下随机，纵向也在摄像机朝向上。
    //
    // 但不能贴着准星：准星保护区 kCrosshairGuardDeg 内一个字都不放，
    // 否则瞄准时会被自己的歌词挡住。
    //
    // 符号：本项目 pitch 增大 = 视线向下（fwd.y = -sin(pitch)），
    // 所以 sign=-1 表示把字放在视线上方（屏幕上半部分），
    // sign=+1 在视线下方（屏幕下半部分）。
    //
    // 概率：kUpBias 是「落在上半个屏幕」的概率。
    // 从 0.30 提到 0.72 —— 上方是主要落点，下方作补充。
    // 想改比例只动这一个常量：0.5 是各半，0.85 几乎全在上方。
    constexpr float kCrosshairGuardDeg = 14.0f;
    constexpr float kUpBias = 0.72f;
    // pitch 的绝对上限。留 5 度余量给 ±90 的奇点：
    // cos(±90°)=0 会让 dir0 的水平分量消失，字会跳到正上/正下方。
    constexpr float kPitchLimitDeg = 85.0f;
    const float liftNorm =
        std::min(1.0f, std::max(0.0f, layout.lift / 1.5f));
    // 滑块 0 → 只在保护区边缘 14 度；滑块 1.5 → 最远 34 度
    const float maxOffDeg = kCrosshairGuardDeg + 20.0f * liftNorm;
    const float vLimSpawn = std::max(kCrosshairGuardDeg + 1.0f,
                                     kVHalfDeg - 2.0f);
    const float magDeg = kCrosshairGuardDeg +
                         rnd01() * (maxOffDeg - kCrosshairGuardDeg);
    const float offDeg = std::min(magDeg, vLimSpawn);
    float signDeg = (rnd01() < kUpBias) ? -1.0f : 1.0f;
    // 越界保护：极端抬头/低头时，所选方向可能把 pitch 推出 ±85。
    // 先尝试翻到另一侧（偏移量不变，仍在屏内），
    // 只有两侧都越界才夹紧到边界。
    if (camPitchDeg + signDeg * offDeg > kPitchLimitDeg ||
        camPitchDeg + signDeg * offDeg < -kPitchLimitDeg) {
      signDeg = -signDeg;
    }
    float pitchDeg = camPitchDeg + signDeg * offDeg;
    pitchDeg = std::max(-kPitchLimitDeg, std::min(kPitchLimitDeg, pitchDeg));
    // ==== 屏幕圆环范围（内圈 / 外圈）====
    //
    // 把候选位置换算到「屏幕短边一半 = 1」的归一化坐标系：
    //   X = 水平偏角 / 水平半视场 * aspect      (横屏时 X 到左右边 = aspect)
    //   Y = 垂直偏角 / 垂直半视场
    // 面板自身在屏幕上的半尺寸由 halfWWorld / halfHWorld 换算，
    // 取对角长度 Rp 作保守半径 —— 只要中心到圆心的距离在
    // [ringInner + Rp, ringOuter - Rp] 内，整块一定在环带里。
    //
    // 优先级：不出屏 > 环带。屏幕内放不下该环带时（环太窄或半径过大），
    // 范围自动落在裁剪后的屏幕边界上。
    float yawAdj = yawDeg;
    float pitchAdj = pitchDeg;
    // ==== 屏幕圆环范围（内圈 / 外圈）====
    //
    // 坐标：屏幕短边一半 = 1。横屏时 kx = aspect（到左右边），ky = 1（到上下边）。
    // 面板按轴对齐矩形处理：半宽 Xw、半高 Yh，Yh 来自点阵实际高度（含换行）。
    //
    // 约束优先级（用户原话：宁愿超过红圈，也不要碰到蓝圈）：
    //   1) 整块不碰内圈   —— 硬约束
    //   2) 整块不出屏幕   —— 硬约束
    //   3) 整块尽量不进外圈 —— 软约束
    //
    // nearAt(R) 与 farAt(R) 对 R 单调不减，所以每条约束对应一个半径端点，
    // 用二分求端点，不做随机采样 —— 采样在「环带装不下整句」时会退化成钉在中心。
    {
      const float sw = static_cast<float>(
          std::max(1, gScreenW.load(std::memory_order_relaxed)));
      const float sh = static_cast<float>(
          std::max(1, gScreenH.load(std::memory_order_relaxed)));
      const float aspect = sw / sh;
      const bool wide = (sw >= sh);
      const float kx = wide ? aspect : 1.0f;
      const float ky = wide ? 1.0f : (sh / sw);
      const float halfWDeg =
          std::atan2(p.halfWWorld, std::max(0.001f, liveDist)) * 57.2957795f;
      const float halfHDeg =
          std::atan2(p.halfHWorld, std::max(0.001f, liveDist)) * 57.2957795f;
      // 透视投影：tan(角) / tan(半视场)。
      // 线性角度比（角/半视场）在小角度下近似，大角度会高估约 1.5 倍，
      // 判定于是误以为「已经很外」，字实际落在蓝圈里。
      const float tanH = std::max(1e-4f, std::tan(kHHalfDeg * kPi2Eq));
      const float tanV = std::max(1e-4f, std::tan(kVHalfDeg * kPi2Eq));
      const float Xw = (std::tan(halfWDeg * kPi2Eq) / tanH) * kx;
      const float Yh = (std::tan(halfHDeg * kPi2Eq) / tanV) * ky;
      float rIn = gRingInner.load(std::memory_order_relaxed);
      float rOut = gRingOuter.load(std::memory_order_relaxed);
      if (rOut < rIn) {
        const float t = rIn;
        rIn = rOut;
        rOut = t;
      }
      // 方向：均匀随机方位。
      // 不再沿用候选位置的方向 —— 候选方向来自「视线 + spreadLimit」，
      // 整句很宽时 spreadLimit 会被判成 0，方向恒等于视线中心，
      // 这就是「位置几乎从不改变」的直接原因。
      float dirX = 0.0f;
      float dirY = 0.0f;
      {
        const float th = rnd01() * 6.2831853f;
        dirX = std::cos(th);
        dirY = std::sin(th);
      }
      // 整块安全裕量：吸收透视边缘放大、字号取整、标点外伸。
      // 「整块不进蓝圈」按 pad 之后的矩形判最近点，宁大勿小。
      const float XwU = Xw + std::max(0.02f, Xw * 0.06f);
      const float YhU = Yh + std::max(0.02f, Yh * 0.06f);
      // 最近点距离：矩形含圆心时为 0（这正是内圈必须挡住的情形）
      auto nearAt = [&](float R) -> float {
        const float ax = std::fabs(dirX * R);
        const float ay = std::fabs(dirY * R);
        if (ax <= XwU && ay <= YhU) {
          return 0.0f;
        }
        const float nx = std::max(0.0f, ax - XwU);
        const float ny = std::max(0.0f, ay - YhU);
        return std::sqrt(nx * nx + ny * ny);
      };
      // 最远角距离（决定会不会顶出外圈）
      auto farAt = [&](float R) -> float {
        const float ax = std::fabs(dirX * R) + Xw;
        const float ay = std::fabs(dirY * R) + Yh;
        return std::sqrt(ax * ax + ay * ay);
      };
      // 夹紧折进求解：水平余量与俯仰上下限本质上就是屏幕边界的一部分。
      // 原来它们放在解之后单独夹，会把已经合法的位置往圆心拉
      // （code-auditor 复核项 ④，设备日志里出现过「夹紧=1.3度」）。
      const float yawMaxDeg = std::max(0.0f, kHHalfDeg - halfWDeg - 1.0f);
      auto screenOk = [&](float R) -> bool {
        const float ax = std::fabs(dirX * R) + Xw;
        const float ay = std::fabs(dirY * R) + Yh;
        if (ax > aspect || ay > ky) {
          return false;
        }
        // 该半径对应的实际偏角（透视反解），再和两个限制比
        const float yawOffDeg =
            std::atan(((dirX * R) / kx) * tanH) * 57.2957795f;
        if (std::fabs(yawOffDeg) > yawMaxDeg) {
          return false;
        }
        const float pitchDeg2 =
            camPitchDeg + std::atan(((dirY * R) / ky) * tanV) * 57.2957795f;
        if (pitchDeg2 > kPitchLimitDeg || pitchDeg2 < -kPitchLimitDeg) {
          return false;
        }
        return true;
      };
      // ① 屏内允许的最大半径
      float rsLo = 0.0f;
      float rsHi = aspect + ky;
      for (int i = 0; i < 26; ++i) {
        const float mid = (rsLo + rsHi) * 0.5f;
        if (screenOk(mid)) {
          rsLo = mid;
        } else {
          rsHi = mid;
        }
      }
      const float rScreen = rsLo;
      // ② 内圈硬约束：nearAt(R) >= rInEff 的最小 R
      //
      // rInEff 在 rIn 之上再加视觉余量。实测日志里出现过
      // 「内=0.150 最近=0.177 合格=1」，两者只差 15px，
      // 屏幕上就是贴着蓝圈；判定必须比画出来的圈更严。
      const float rInEff =
          (rIn > 0.0f) ? (rIn + std::max(0.04f, rIn * 0.35f)) : 0.0f;
      float rInMin = 0.0f;
      bool innerOk = true;
      bool outOfScreen = false;
      if (rInEff > 0.0f) {
        if (nearAt(rScreen) >= rInEff) {
          float lo = 0.0f;
          float hi = rScreen;
          for (int i = 0; i < 26; ++i) {
            const float mid = (lo + hi) * 0.5f;
            if (nearAt(mid) >= rInEff) {
              hi = mid;
            } else {
              lo = mid;
            }
          }
          rInMin = hi;
        } else {
          // 屏内放不下：蓝圈优先于不出屏，继续往外推到可行点。
          // 这条只在整句宽到「屏宽减两倍 rInEff」都塞不进时触发。
          innerOk = false;
          outOfScreen = true;
          float lo = rScreen;
          float hi = rScreen + 6.0f;
          for (int i = 0; i < 30; ++i) {
            const float mid = (lo + hi) * 0.5f;
            if (nearAt(mid) >= rInEff) {
              hi = mid;
            } else {
              lo = mid;
            }
          }
          rInMin = hi;
        }
      }
      // ③ 外圈：只记录，不约束。
      // 用户原话「超出红圈的不要拉回，不用管他」——外圈半径只进日志，
      // 不参与选点，也不做任何回拉。
      const float overOuter = std::max(0.0f, farAt(rScreen) - rOut);
      // 取半径：内圈可行点到屏内最大半径之间均匀随机，外圈不设上限。
      float R = rInMin;
      if (rScreen > rInMin + 1e-4f) {
        R = rInMin + rnd01() * (rScreen - rInMin);
      }
      // 装不下外圈（rOutMax < rInMin）时 R 就停在 rInMin：
      // 这是「不进内圈」前提下的最小半径，也就是离红圈最近、超出最少的点。
      // 原来这里随机取 [rInMin, rScreen]，会抽到大半径、远远冲出红圈。
      // 方向仍然随机，所以位置不会固定成一处。
      yawAdj = camYawDeg +
               std::atan(((dirX * R) / kx) * tanH) * 57.2957795f;
      pitchAdj = camPitchDeg +
                 std::atan(((dirY * R) / ky) * tanV) * 57.2957795f;
      // 诊断：内圈可行解、屏内上限、超出红圈多少。
      // 半宽/半高的「+x」就是实际生效的安全裕量。
      static std::atomic<int> sDiag{0};
      if (sDiag.fetch_add(1, std::memory_order_relaxed) < 400) {
        char db[288];
        std::snprintf(db, sizeof(db),
                      "圆环定位: 内=%.3f 有效内=%.3f 外=%.3f R=%.3f "
                      "半宽=%.3f+%.3f 半高=%.3f+%.3f R内=%.3f 屏内=%.3f "
                      "超红圈=%.3f 内圈可行=%d 出屏=%d 方向=%.2f,%.2f",
                      static_cast<double>(rIn), static_cast<double>(rInEff),
                      static_cast<double>(rOut),
                      static_cast<double>(R), static_cast<double>(Xw),
                      static_cast<double>(XwU - Xw),
                      static_cast<double>(Yh),
                      static_cast<double>(YhU - Yh),
                      static_cast<double>(rInMin),
                      static_cast<double>(rScreen),
                      static_cast<double>(overOuter), innerOk ? 1 : 0,
                      outOfScreen ? 1 : 0,
                      static_cast<double>(dirX), static_cast<double>(dirY));
        logLine(db);
      }
    }
    const float yr0 = yawAdj * kPi2Eq;
    const float pr0 = pitchAdj * kPi2Eq;
    const Vec3 dir0{-std::sin(yr0) * std::cos(pr0), -std::sin(pr0),
                    std::cos(yr0) * std::cos(pr0)};
    p.anchor = add(cam, scale(dir0, liveDist));
    // ==== 生成后自校验：用真实 anchor 反算，仍压内圈就继续外推 ====
    //
    // 前面的求解若因投影口径、夹紧或任何后续改写没落到 anchor 上，
    // 这一步直接用 anchor 复核并纠正 —— 保证「生成那一刻」就不碰蓝圈，
    // 不需要等每帧修正去追（那会看到字先出现在圈里再跳出去）。
    {
      const float rInC = gRingInner.load(std::memory_order_relaxed);
      // 有效内圈：与生成段同一套余量，保证两处判定口径一致。
      const float rInEffC =
          (rInC > 0.0f) ? (rInC + std::max(0.04f, rInC * 0.35f)) : 0.0f;
      if (rInEffC > 0.0f) {
        const float swC = static_cast<float>(
            std::max(1, gScreenW.load(std::memory_order_relaxed)));
        const float shC = static_cast<float>(
            std::max(1, gScreenH.load(std::memory_order_relaxed)));
        const float aspC = swC / shC;
        const bool wideC = (swC >= shC);
        const float kxC = wideC ? aspC : 1.0f;
        const float kyC = wideC ? 1.0f : (shC / swC);
        const float kHHc = hHalfDegNow();
        const float tanHc = std::max(1e-4f, std::tan(kHHc * kPi2Eq));
        const float tanVc = std::max(1e-4f, std::tan(kVHalfDeg * kPi2Eq));
        const float hwDegC =
            std::atan2(p.halfWWorld, std::max(0.001f, liveDist)) * 57.2957795f;
        const float hhDegC =
            std::atan2(p.halfHWorld, std::max(0.001f, liveDist)) * 57.2957795f;
        const float Xwc0 = (std::tan(hwDegC * kPi2Eq) / tanHc) * kxC;
        const float Yhc0 = (std::tan(hhDegC * kPi2Eq) / tanVc) * kyC;
        const float Xwc = Xwc0 + std::max(0.02f, Xwc0 * 0.06f);
        const float Yhc = Yhc0 + std::max(0.02f, Yhc0 * 0.06f);
        for (int guard = 0; guard < 6; ++guard) {
          const Vec3 relC = sub(p.anchor, cam);
          const float rlC =
              std::sqrt(relC.x * relC.x + relC.y * relC.y + relC.z * relC.z);
          if (rlC < 1e-3f) {
            break;
          }
          float dYc = std::atan2(-relC.x, relC.z) * 57.2957795f - camYawDeg;
          if (dYc > 180.0f) {
            dYc -= 360.0f;
          }
          if (dYc < -180.0f) {
            dYc += 360.0f;
          }
          const float dPc =
              std::asin(std::max(-1.0f, std::min(1.0f, -relC.y / rlC))) *
                  57.2957795f -
              camPitchDeg;
          const float Xc = (std::tan(dYc * kPi2Eq) / tanHc) * kxC;
          const float Yc = (std::tan(dPc * kPi2Eq) / tanVc) * kyC;
          const float axc = std::fabs(Xc);
          const float ayc = std::fabs(Yc);
          float ndC;
          if (axc <= Xwc && ayc <= Yhc) {
            ndC = 0.0f;
          } else {
            const float nx = std::max(0.0f, axc - Xwc);
            const float ny = std::max(0.0f, ayc - Yhc);
            ndC = std::sqrt(nx * nx + ny * ny);
          }
          if (ndC >= rInEffC - 1e-4f) {
            break;  // 已经不碰内圈（含余量），收工
          }
          const float Rcur = std::sqrt(Xc * Xc + Yc * Yc);
          float uxC = 1.0f;
          float uyC = 0.0f;
          if (Rcur > 1e-4f) {
            uxC = Xc / Rcur;
            uyC = Yc / Rcur;
          }
          // 二分求「整块最近点 >= rInEffC」的最小中心半径。
          // 原来 Rnew = Rcur + (rIn - ndC) 是线性外推，但 d(ndC)/dR = |u| < 1，
          // 方向偏离轴时推的量按比例缩水 —— 这就是「移了但没移够」。
          const float capX = (aspC - Xwc) / std::max(1e-3f, std::fabs(uxC));
          const float capY = (kyC - Yhc) / std::max(1e-3f, std::fabs(uyC));
          float cap = std::max(0.0f, std::min(capX, capY));
          auto nearOfC = [&](float Rp) -> float {
            const float tx = std::fabs(uxC * Rp);
            const float ty = std::fabs(uyC * Rp);
            if (tx <= Xwc && ty <= Yhc) {
              return 0.0f;
            }
            return std::hypot(std::max(0.0f, tx - Xwc),
                              std::max(0.0f, ty - Yhc));
          };
          // 屏内无解时放宽上限（蓝圈优先于不出屏）
          if (nearOfC(cap) < rInEffC) {
            float negLo = cap;
            float negHi = cap + 6.0f;
            for (int i = 0; i < 30; ++i) {
              const float mid = (negLo + negHi) * 0.5f;
              if (nearOfC(mid) >= rInEffC) {
                negHi = mid;
              } else {
                negLo = mid;
              }
            }
            cap = negHi;
          }
          float loC = std::min(Rcur, cap);
          float hiC = cap;
          for (int i = 0; i < 26; ++i) {
            const float mid = (loC + hiC) * 0.5f;
            if (nearOfC(mid) >= rInEffC) {
              hiC = mid;
            } else {
              loC = mid;
            }
          }
          const float Ruse = hiC;
          const float nyawC =
              camYawDeg + std::atan((uxC * Ruse / kxC) * tanHc) * 57.2957795f;
          float npitchC =
              camPitchDeg + std::atan((uyC * Ruse / kyC) * tanVc) * 57.2957795f;
          npitchC = std::max(-89.0f, std::min(89.0f, npitchC));
          const float yrC = nyawC * kPi2Eq;
          const float prC = npitchC * kPi2Eq;
          p.anchor = Vec3{
              cam.x - std::sin(yrC) * std::cos(prC) * liveDist,
              cam.y - std::sin(prC) * liveDist,
              cam.z + std::cos(yrC) * std::cos(prC) * liveDist};
          p.baseYawRad = yrC;
          p.basePitchRad = prC;
          // 不再因「被屏幕边界卡住」提前退出：二分已经一步到位，
          // 并且允许在极端情况下突破屏幕，优先保证不压蓝圈。
        }
        // 自校验结果落盘：这行能直接看出「算出来的 R」与「需要的最小 R」。
        {
          const Vec3 relC = sub(p.anchor, cam);
          const float rlC =
              std::sqrt(relC.x * relC.x + relC.y * relC.y + relC.z * relC.z);
          float dYc = 0.0f;
          float dPc = 0.0f;
          if (rlC > 1e-3f) {
            dYc = std::atan2(-relC.x, relC.z) * 57.2957795f - camYawDeg;
            if (dYc > 180.0f) {
              dYc -= 360.0f;
            }
            if (dYc < -180.0f) {
              dYc += 360.0f;
            }
            dPc = std::asin(std::max(-1.0f, std::min(1.0f, -relC.y / rlC))) *
                      57.2957795f -
                  camPitchDeg;
          }
          const float Xf = (std::tan(dYc * kPi2Eq) / tanHc) * kxC;
          const float Yf = (std::tan(dPc * kPi2Eq) / tanVc) * kyC;
          const float axf = std::fabs(Xf);
          const float ayf = std::fabs(Yf);
          float ndF;
          if (axf <= Xwc && ayf <= Yhc) {
            ndF = 0.0f;
          } else {
            ndF = std::hypot(std::max(0.0f, axf - Xwc),
                             std::max(0.0f, ayf - Yhc));
          }
          char cdbg[256];
          std::snprintf(cdbg, sizeof(cdbg),
                        "圆环自校验: 内=%.3f 字半宽=%.3f 字半高=%.3f "
                        "字心X=%.3f Y=%.3f 最近=%.3f 合格=%d",
                        static_cast<double>(rInC), static_cast<double>(Xwc),
                        static_cast<double>(Yhc), static_cast<double>(Xf),
                        static_cast<double>(Yf), static_cast<double>(ndF),
                        (ndF >= rInC - 1e-4f) ? 1 : 0);
          logLine(cdbg);
        }
      }
    }
    p.baseYawRad = yr0;
    p.basePitchRad = pr0;
    // 冻结朝向用：记下生成时的相机朝向
    p.faceYawDeg = camYawDeg;
    p.facePitchDeg = camPitchDeg;
    p.eyeValid = false;
    p.vYaw = 0.0f;
    p.vPitch = 0.0f;
  }

  // 原来这里「和还活着的面板太近就 p.anchor.y += 0.75」抬高错开。
  // 抬高发生在环带约束之后，会把已经合法的位置强行往上推，
  // 并且直接破坏「不进内圈 / 不出屏」的判定 —— 玩家看到的
  // 「字永远出现在屏幕中心上方同一个地方」就是它造成的。
  // 位置分散现在由「随机方位 + 随机半径」负责，这里不再抬高。

  // 旧的全部标记为消失
  for (auto &old : gPanels) {
    if (old.dieAt == 0) {
      old.dieAt = now;
    }
  }
  splitBands(p);
  // 记录跟随基准。必须在散布、错开之后做，
  // 这样跟随模式能原样保留生成时的相对布局。
  // 3D 歌词一律静止（参考 test3d）。
  // 距离与方位都交给跟随循环（p.follow = true，绘制侧 distDelta 恒为 0）。
  p.follow = true;   // 位置由跟随循环管理，绘制侧不再叠 distDelta
  {
    const Vec3 d = sub(p.anchor, cam);
    p.relR = d.x * p.right.x + d.y * p.right.y + d.z * p.right.z;
    p.relU = d.y;
  }
  p.baseLift = layout.lift;
  p.halfH = halfH;
  p.baseAnchor = p.anchor;
  p.baseCam = cam;
  // 记录相对视线的方位角 / 仰角（度）。必须在错开（anchor.y += 0.75）
  // 之后算，否则锁定后那句的抬升量会丢。
  {
    const float ddx = p.anchor.x - cam.x;
    const float ddy = p.anchor.y - cam.y;
    const float ddz = p.anchor.z - cam.z;
    const float dd = std::sqrt(ddx * ddx + ddy * ddy + ddz * ddz);
    const float camYawDeg2 = std::atan2(-fwd.x, fwd.z) * 57.2957795f;
    const float camPitchDeg2 =
        std::asin(std::max(-1.0f, std::min(1.0f, -fwd.y))) * 57.2957795f;
    if (dd > 1e-3f) {
      const float absYaw = std::atan2(-ddx, ddz) * 57.2957795f;
      const float absPitch =
          std::asin(std::max(-1.0f, std::min(1.0f, -ddy / dd))) *
          57.2957795f;
      float dyaw = absYaw - camYawDeg2;
      if (dyaw > 180.0f) {
        dyaw -= 360.0f;
      }
      if (dyaw < -180.0f) {
        dyaw += 360.0f;
      }
      p.relYawDeg = dyaw;
      p.relPitchDeg = absPitch - camPitchDeg2;
    } else {
      p.relYawDeg = 0.0f;
      p.relPitchDeg = 0.0f;
    }
  }
  {
    const Vec3 d0 = sub(p.anchor, cam);
    const float hlen = std::sqrt(d0.x * d0.x + d0.z * d0.z);
    if (hlen > 1e-4f) {
      p.baseDir = Vec3{d0.x / hlen, 0.0f, d0.z / hlen};
    } else {
      // 退化（字正好在相机头顶/脚下）时朝正前方兜底
      p.baseDir = Vec3{0.0f, 0.0f, 1.0f};
    }
  }
  // 记录方向相对视线的水平偏角。
  // fwd 的水平分量是「正前方」，baseDir 是本句实际方向，
  // 两者夹角就是这句被散布推开的量，含左右符号。
  {
    const float fh = std::sqrt(fwd.x * fwd.x + fwd.z * fwd.z);
    if (fh > 1e-4f) {
      const float fx = fwd.x / fh;
      const float fz = fwd.z / fh;
      const float crossY = fz * p.baseDir.x - fx * p.baseDir.z;
      const float dot = fx * p.baseDir.x + fz * p.baseDir.z;
      p.spreadAngle = std::atan2(crossY, dot);
    } else {
      p.spreadAngle = 0.0f;
    }
  }
  p.viewLastYawDeg = std::atan2(-fwd.x, fwd.z) * 57.2957795f;
  p.viewLastPitchDeg =
      std::asin(std::max(-1.0f, std::min(1.0f, -fwd.y))) * 57.2957795f;
  p.viewValid = true;
  p.drawAnchor = p.anchor;
  gPanels.push_back(std::move(p));
  while (static_cast<int>(gPanels.size()) > kMaxPanels) {
    gPanels.pop_front();
  }
  // ── 定位诊断 ──
  // 只靠读代码推断不出「整块偏出屏幕」是哪一环，把真实数值落盘：
  //   baseDir 与视线水平方向的夹角 = 水平偏了多少度
  //   lift 与距离的比值 = 垂直抬了多少度
  {
    const float fhLen = std::sqrt(fwd.x * fwd.x + fwd.z * fwd.z);
    float hDeg = -1.0f;
    if (fhLen > 1e-5f) {
      const float d =
          p.baseDir.x * (fwd.x / fhLen) + p.baseDir.z * (fwd.z / fhLen);
      hDeg = std::acos(std::min(1.0f, std::max(-1.0f, d))) * 180.0f /
             3.14159265f;
    }
    const float dyWorld = p.anchor.y - cam.y;
    const float vDeg =
        std::atan2(dyWorld, std::max(0.001f, liveDist)) * 180.0f / 3.14159265f;
    char dbg[1024];
    float dr = 0.0f;
    // 朝向基向量：right/up 决定文字正不正，必须落盘才能凭数据判断。
    {
      Vec3 cr = cross(fwd, Vec3{0.0f, 1.0f, 0.0f});
      const float cl2 = std::sqrt(cr.x * cr.x + cr.y * cr.y + cr.z * cr.z);
      if (cl2 > 1e-4f) {
        cr = Vec3{cr.x / cl2, cr.y / cl2, cr.z / cl2};
      }
      dr = p.right.x * cr.x + p.right.y * cr.y + p.right.z * cr.z;
    }
    std::snprintf(
        dbg, sizeof(dbg),
        "定位诊断 cam=%.2f,%.2f,%.2f fwd=%.3f,%.3f,%.3f dist=%.2f "
        "anchor=%.2f,%.2f,%.2f baseDir=%.3f,%.3f,%.3f "
        "水平偏角=%.1f度 垂直偏角=%.1f度 spreadH=%.2f halfH=%.2f "
        "normal=%.3f,%.3f,%.3f right=%.3f,%.3f,%.3f up=%.3f,%.3f,%.3f "
        "right点屏幕右=%+.3f upY=%+.3f\n",
        cam.x, cam.y, cam.z, fwd.x, fwd.y, fwd.z, liveDist, p.anchor.x,
        p.anchor.y, p.anchor.z, p.baseDir.x, p.baseDir.y, p.baseDir.z, hDeg,
        vDeg, layout.spreadH, p.halfH, p.normal.x, p.normal.y, p.normal.z,
        p.right.x, p.right.y, p.right.z, p.up.x, p.up.y, p.up.z, dr, p.up.y);
    logLine(dbg);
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
      const int exitStyle = gExitPreset.load(std::memory_order_relaxed);
      if (exitStyle == 1) {
        lift += e * p.step * 35.0f; // 上浮（约 1.5 个字高）
      } else if (exitStyle == 2) {
        lift -= e * p.step * 35.0f; // 下坠
      } else if (exitStyle == 3) {
        sc *= (1.0f - 0.85f * e);   // 收缩
      }
      a *= (exitStyle == 4) ? (1.0f - t) : (1.0f - e);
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

  // UI 改了 3D 字体选择：在渲染线程清字体缓存并强制重建点阵，
  // 避免 UI 线程直接碰 stbtt 状态造成竞态。
  {
    static int sAppliedFontSeq = 0;
    const int seq = gFontRequestSeq.load(std::memory_order_relaxed);
    if (seq != sAppliedFontSeq) {
      sAppliedFontSeq = seq;
      gFontReady = false;
      gFontData.clear();
      gBuiltPx = -1.0f;
      gBuiltRaster = -1.0f;
    }
  }

  // 世界门控：真的在世界里才画
  ensureLogOpen();
  const long long tickTime = gPoseTime.load(std::memory_order_relaxed);
  const long long now = nowMs();
  if (tickTime == 0 || (now - tickTime) > 1500) {
    return;
  }
  // 世界门控不再看 Player::world 偏移（70.x 上无法静态确认，读错即不画）。
  // 改成看进程是否持有世界存档句柄，与 so 版本无关。
  // 联机/服务器：世界数据在服务端，本地没有 minecraftWorlds 的 db 句柄。
  // 这里不能拿句柄当硬门控，否则「服务器里一个字都不显示」。
  // 进入本函数时已经通过了 tick 新鲜、renderer->player 有效、
  // 相机坐标有限这三项，同时成立只可能是在世界里，所以无句柄时放行。
  if (!worldHandlesOpenCached()) {
    static std::atomic<int> sNoHandle{0};
    if (sNoHandle.fetch_add(1, std::memory_order_relaxed) < 3) {
      logLine("门控: 无存档句柄，按联机模式放行\n");
    }
  }

  initWorldOffsets();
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
  const Vec3 cam = peek<Vec3>(cam3, gOffCamera);
  // 空间探针：每帧缓存相机位置，顶点回调里用它算距离。
  // 这里与 3D 歌词共用同一份相机坐标，不额外读结构体。
  gProbeCamX.store(cam.x, std::memory_order_relaxed);
  gProbeCamY.store(cam.y, std::memory_order_relaxed);
  gProbeCamZ.store(cam.z, std::memory_order_relaxed);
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
  // 60fps 姿态：直接从玩家对象读 Rotation，绕开 20Hz 的 tick。
  // tick 每 50ms 才写一次 gPose，渲染 60fps 时 3 帧里有 2 帧是旧值，
  // 表现就是朝向和位置以 20fps 跳动。这里每帧现读，失败才退回 gPose。
  {
    void *pl = gPlayerAddr.load(std::memory_order_relaxed);
    if (validPtr(pl)) {
      void *rot = peek<void *>(pl, gOffRotation);
      if (validPtr(rot)) {
        const float pv = peek<float>(rot, 0);
        const float yv = peek<float>(rot, 4);
        if (std::isfinite(pv) && std::isfinite(yv)) {
          pose.pitch = pv;
          pose.yaw = yv;
        }
      }
    }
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
  // 跟随模式：只跟「距离」，不跟「朝向」。
  //
  //   anchor = 相机 + 生成时水平方向 × 当前距离 + 生成时高度偏移
  //
  // 方向和高度在生成时锁定：
  //   - 方向锁死 → 转头时字不会转过来正对你（角度不跟随）
  //   - 高度锁死 → 不随视角俯仰上下跳
  // 距离取 liveDist，也就是「我的 → 3D歌词设置」里那个距离滑块，
  // 拖一下立刻前后移动，不用等下一句歌词。
  //
  // 注意：朝向仍然是固定值（normal / right / up 不更新），
  // 所以从侧面、背面看会是斜的甚至背对，这是刻意的。
  // ==== 每帧跟随（照 MuoniumPlayer applyAnchorFollow + springTowardView）====
  //
  // 三件事，顺序固定：
  //   1) 平移跟随：眼睛移动多少，字就移动多少。方位与距离都不变，
  //      所以字是「挂在玩家身上的牌子」，不是贴在镜头上的字幕。
  //   2) 距离滑移：|字-眼| 用指数平滑滑到距离滑块的值（tau=0.2s）。
  //   3) 弹簧回中：方位超出「视锥减字半宽」的边界时，用临界阻尼弹簧
  //      拉回边界。这样字永远不会被转出屏幕，但仍可停在视野内任意角度。
  {
    static auto sLastTp = std::chrono::steady_clock::now();
    static bool sClockValid = false;
    const auto nowTp = std::chrono::steady_clock::now();
    const float rawDt =
        std::chrono::duration<float>(nowTp - sLastTp).count();
    sLastTp = nowTp;
    // 时钟生命周期：切换世界、后台恢复、调试暂停之后 rawDt 会非常大。
    // 这时候不能追时间（否则弹簧按几秒的量猛冲），直接 dt=0 一帧。
    float dtFrame = 0.0f;
    const bool clockReset = (!sClockValid || rawDt < 0.0f || rawDt > 0.25f);
    if (clockReset) {
      sClockValid = true;
    } else {
      dtFrame = std::min(rawDt, 0.1f);
    }
    constexpr float kRad2Deg = 57.2957795f;
    constexpr float kVHalfDeg = 35.0f;
    // 「3D歌词跟随玩家」开关。关掉时位置完全不动，
    // 字就留在世界坐标上，等于「放在那里」。
    const bool viewFollowOn = gViewFollow.load(std::memory_order_relaxed);
    const bool inertiaOn = gInertia.load(std::memory_order_relaxed);
    // 随视角转动是一种”锁定在视野里“的跟随；开启它隐式需要位置跟随，
    // 否则玩家走动后字会被落在原地。
    const bool followOn = gFollow.load(std::memory_order_relaxed) || viewFollowOn;
    // 垂直与水平统一由「超出拉回」控制（上下跟随开关已合并进来）。
    const bool keepInView = gKeepInView.load(std::memory_order_relaxed);
    for (auto &p : gPanels) {
      p.follow = true;   // 位置由本循环管理（distDelta 恒 0）
      // 消失中的面板冻结跟随：
      // 否则整片炸散云会被镜头一起拖着走，看着不像世界里的碎片。
      if (p.dieAt != 0) {
        p.vYaw = 0.0f;
        p.vPitch = 0.0f;
        continue;
      }
      if (!followOn) {
        // 关闭跟随：位置、距离、方位全部不动。
        // eyeValid 清掉，下次重新开启时以当时的眼睛位置为基准，
        // 避免把「关掉期间玩家走了多远」当成一次位移补上。
        p.eyeValid = false;
        p.vYaw = 0.0f;
        p.vPitch = 0.0f;
        p.viewLastYawDeg = pose.yaw;
        p.viewLastPitchDeg = pose.pitch;
        p.viewValid = true;
        p.drawAnchor = p.anchor;
        continue;
      }
      bool snapVisual = clockReset;
      if (clockReset) {
        p.vYaw = 0.0f;
        p.vPitch = 0.0f;
        p.viewLastYawDeg = pose.yaw;
        p.viewLastPitchDeg = pose.pitch;
        p.viewValid = true;
      }
      // 1) 平移跟随
      if (!p.eyeValid) {
        p.lastEye = cam;
        p.eyeValid = true;
        snapVisual = true;
      }
      // 传送前先保存「相机相对方位」，否则下面会把方位丢掉：
      // 只跳过一帧的话 anchor 留在旧世界，rel 变成几十格，
      // 距离滑移会沿着任意方向把字拖回来，方位被传送差值污染。
      const Vec3 oldRel = sub(p.anchor, p.lastEye);
      const Vec3 dEye = sub(cam, p.lastEye);
      p.lastEye = cam;
      const float dSq =
          dEye.x * dEye.x + dEye.y * dEye.y + dEye.z * dEye.z;
      if (dSq <= 256.0f) {
        // 三轴同步平移。走到这里 followOn 必为真（上面已 continue）。
        //
        // 纵向原来绑在 keepInView 上：只开「跟随玩家」时 dEye.y 被丢弃，
        // 字的高度锁死在世界里，跳跃、上下楼、爬梯子都不跟 —— 这就是
        // 「开了跟随但上下不跟」的原因。跟随本来就该三轴一起动。
        p.anchor = Vec3{p.anchor.x + dEye.x,
                        p.anchor.y + dEye.y,
                        p.anchor.z + dEye.z};
      } else {
        // 传送：保留原相机相对偏移重投影，并清掉弹簧动量。
        // 纵向同样三轴一起重投影，否则传送后高度会残留旧值。
        snapVisual = true;
        if (mag2(oldRel) > 1e-6f) {
          p.anchor = Vec3{cam.x + oldRel.x,
                          cam.y + oldRel.y,
                          cam.z + oldRel.z};
        } else {
          p.anchor = add(cam, scale(fwd, std::max(0.5f, liveDist)));
        }
        p.vYaw = 0.0f;
        p.vPitch = 0.0f;
      }
      // 1.5) 随视角转动而移动：把相机本帧的 yaw/pitch 增量同步到锚点，
      //      让歌词保持在相同的视线方位。关闭时只更新 last，避免下次开启跳变。
      if (viewFollowOn && !clockReset) {
        if (!p.viewValid) {
          p.viewLastYawDeg = pose.yaw;
          p.viewLastPitchDeg = pose.pitch;
          p.viewValid = true;
        } else {
          float dYaw = pose.yaw - p.viewLastYawDeg;
          while (dYaw > 180.0f) dYaw -= 360.0f;
          while (dYaw < -180.0f) dYaw += 360.0f;
          const float dPitch = pose.pitch - p.viewLastPitchDeg;
          if (std::fabs(dYaw) > 1e-4f || std::fabs(dPitch) > 1e-4f) {
            Vec3 rv = sub(p.anchor, cam);
            const float rl = std::sqrt(rv.x * rv.x + rv.y * rv.y + rv.z * rv.z);
            if (rl > 1e-3f) {
              const float cy = std::atan2(-rv.x, rv.z) + dYaw * kPi2Eq;
              const float cp0 = std::asin(std::max(-1.0f, std::min(1.0f, -rv.y / rl)));
              const float cp = std::max(-1.5533f, std::min(1.5533f, cp0 + dPitch * kPi2Eq));
              p.anchor = Vec3{cam.x - std::sin(cy) * std::cos(cp) * rl,
                              cam.y - std::sin(cp) * rl,
                              cam.z + std::cos(cy) * std::cos(cp) * rl};
            }
          }
          p.viewLastYawDeg = pose.yaw;
          p.viewLastPitchDeg = pose.pitch;
        }
      } else if (!viewFollowOn) {
        p.viewLastYawDeg = pose.yaw;
        p.viewLastPitchDeg = pose.pitch;
        p.viewValid = true;
      }
      // 2) 距离滑移
      Vec3 rel = sub(p.anchor, cam);
      float len = std::sqrt(rel.x * rel.x + rel.y * rel.y + rel.z * rel.z);
      // 阈值不能取 1e-4：世界坐标上万的 float 在相减时 ULP 已有约 1e-3，
      // 距离接近这个量级时方向全是噪声，缩放比值还会被放大成万倍。
      if (len < 1e-2f) {
        continue;
      }
      {
        // 目标距离 = 当前滑块值 + 生成时的自适应推远量。
        // 少加后一项，跑动时的推远会被每帧滑回去，等于自适应失效。
        float target = std::max(0.5f, liveDist + p.extraDistSpawn);
        // 长句保护：半宽/半高接近视场时自动推远。
        // 否则 hLim 退化到 0，弹簧目标被夹成 0，字被死死按在正前方
        // —— 又回到「永远在正前方」那个用户最反感的行为。
        {
          const float hNow = hHalfDegNow();
          const float safeH = std::max(8.0f, hNow - 14.0f);
          const float needH =
              p.halfWWorld / std::tan(safeH * kPi2Eq);
          const float safeV = std::max(4.0f, kVHalfDeg - 10.0f);
          const float needV =
              p.halfHWorld / std::tan(safeV * kPi2Eq);
          // 硬跟随下 target 直接进 anchor，异常值会立刻把 anchor 变成
          // inf/nan（后续几何全坏，渲染层可能崩）。这里挡掉非有限值。
          if (std::isfinite(needH) && std::isfinite(needV)) {
            target = std::max(target, std::max(needH, needV));
          }
        }
        // 硬跟随：距离直接取目标值，不做指数平滑。
        // 原来 τ=0.2s 的平滑会让字在跑动、变速、换句时「追」上来，
        // 观感拖沓；跟随要的是硬。
        //
        // 但硬跟随没有缓冲：target 一旦是 inf/nan 会直接进 anchor。
        // 这里做最后一道夹紧，把距离锁在 [0.5, 64] 格。
        float safeTarget = target;
        if (!std::isfinite(safeTarget)) {
          safeTarget = std::max(0.5f, liveDist + p.extraDistSpawn);
          if (!std::isfinite(safeTarget)) {
            safeTarget = 3.0f;
          }
        }
        safeTarget = std::max(0.5f, std::min(64.0f, safeTarget));
        const float newLen = safeTarget;
        if (std::fabs(newLen - len) > 1e-4f) {
          rel = scale(rel, newLen / len);
          p.anchor = add(cam, rel);
          len = newLen;
        }
      }
      // 3) 弹簧回中
      const float curYaw = std::atan2(-rel.x, rel.z) * kRad2Deg;
      const float curPitch = std::asin(std::max(
          -1.0f, std::min(1.0f, -rel.y / len))) * kRad2Deg;
      float dYaw = curYaw - pose.yaw;
      if (dYaw > 180.0f) {
        dYaw -= 360.0f;
      }
      if (dYaw < -180.0f) {
        dYaw += 360.0f;
      }
      const float dPitch = curPitch - pose.pitch;
      // 边界用「当前距离下的实际张角」，不是固定 12/8 度：
      // 长句半宽能到 25 度，按 12 度算会让字边缘被裁出屏幕。
      const float kHHalfDeg = hHalfDegNow();
      const float halfWNow =
          std::atan2(p.halfWWorld, std::max(0.001f, len)) * kRad2Deg;
      const float halfHNow =
          std::atan2(p.halfHWorld, std::max(0.001f, len)) * kRad2Deg;
      const float hLim = std::max(0.0f, kHHalfDeg - halfWNow - 2.0f);
      const float vLim = std::max(0.0f, kVHalfDeg - halfHNow - 2.0f);
      const float innerH = std::max(0.0f, hLim - 4.0f);
      const float innerV = std::max(0.0f, vLim - 4.0f);
      float tYaw = std::max(-innerH, std::min(innerH, dYaw));
      float tPitch = std::max(-innerV, std::min(innerV, dPitch));
      // 准星保护不在这里做。
      // 这里只保证「不超出屏幕」；保护区要连整块面板的角点一起判断，
      // 统一放到下面 newYaw/newPitch 算完之后按线性速度挤出。
      const float eYaw = dYaw - tYaw;
      const float ePitch = dPitch - tPitch;
      // 这里原来有一个「没有偏差且速度为零就 continue」的早退，
      // 会把后面的准星挤开一起跳过 —— 导致「只有回弹过之后字才会被挤开」
      // （回弹期间 vYaw/vPitch 有残值，绕过了这个早退）。
      // 现在整块删掉：要不要跑弹簧由下面的 needSpring 统一判断，
      // 挤开则必须每次执行。
      // 关掉「超出视野自动拉回」时只跳过弹簧，不能跳过准星挤开。
      //
      // 「字不能挡住准星」是硬要求，和「要不要把出屏的字拉回来」是两件事。
      // 原来这里直接 continue，导致关掉拉回后挤开完全失效 ——
      // 玩家主动把准星移到字上时，字纹丝不动，就是这个原因。
      if (!keepInView) {
        p.vYaw = 0.0f;
        p.vPitch = 0.0f;
      }
      // 拉回用欠阻尼弹簧，不是线性匀速。
      //
      // 线性匀速的问题是「到点就停」，观感很硬。要求是「拉过头再慢慢回去」，
      // 那就必须是欠阻尼二阶系统（ζ < 1）：
      //   m'' + 2ζω m' + ω² (m - e) = 0
      //   ω = 8 rad/s, ζ = 0.4
      //   理论超调 = exp(-πζ/√(1-ζ²)) = 25.4%
      //   回稳时间 ≈ 5/(ζω) = 1.56 秒
      //
      // 积分器必须用显式欧拉（move 用更新前的速度）：
      // 半隐式在本系统谱半径恒 > 1，缩步长也救不回来（前面已经踩过）。
      // 显式欧拉 ω=8、h=1/240 时 |λ| = sqrt(det) = 0.9872 < 1，稳定。
      //
      // eYaw/ePitch 是「超出边界的角度」，正的表示需要减小当前角。
      // w=10, zeta=0.50：峰时约 0.335 秒，超调约 16%。
      // 之前是 w=20（峰时 0.167 秒），实测拉回太快、像被硬拽，
      // 所以降回中速并稍微加阻尼，保留「冲过头再回来」但不突兀。
      // 稳定性：w=10、h=1/240 时
      //   det = (1-2*zeta*w*h) + w^2*h^2 = 0.9583 + 0.00174 = 0.9601
      //   |lambda| = sqrt(det) = 0.9798 < 1
      constexpr float kOmega = 10.0f;
      constexpr float kZeta = 0.50f;
      const float kK = kOmega * kOmega;          // 100
      const float kC = 2.0f * kZeta * kOmega;    // 10
      // 注意：这里不能直接 continue。字在视野内时 eYaw/ePitch 为 0，
      // 原来一 continue 就跳过了后面的准星挤开，
      // 结果「字压在准星上却不会被顶开」—— 就是这个原因。
      // 角度不跟随视线。
      //
      // newYaw/newPitch 取「锚点相对相机的当前方位」（curYaw/curPitch），
      // 所以字留在世界里的原方位：玩家转头、抬头时字在屏幕上会移动，
      // 因为它就在那个方向。这是「角度不跟随」的定义。
      //
      // 位置跟随只有平移：三轴同步（见上面 dEye 的处理），
      // 跳跃、上下楼、坐船升降都跟。
      const bool needSpring =
          keepInView &&
          !(std::fabs(eYaw) < 1e-4f && std::fabs(ePitch) < 1e-4f &&
            std::fabs(p.vYaw) < 0.02f && std::fabs(p.vPitch) < 0.02f);
      float newYaw = curYaw;
      float newPitch = curPitch;
      if (!needSpring) {
        p.vYaw = 0.0f;
        p.vPitch = 0.0f;
      }
      float moveYaw = 0.0f;
      float movePitch = 0.0f;
      float vY = p.vYaw;
      float vP = p.vPitch;
      float left = needSpring ? dtFrame : 0.0f;
      while (left > 1e-6f) {
        const float hh = std::min(left, 0.0041666667f);
        left -= hh;
        // 受力项必须是 +kK*(目标 - 当前位置)：
        // 写成负号会变成正反馈，指数发散（已用阶跃响应仿真确认）。
        const float vYNext = vY + (kK * (eYaw - moveYaw) - kC * vY) * hh;
        const float vPNext = vP + (kK * (ePitch - movePitch) - kC * vP) * hh;
        moveYaw += vY * hh;
        movePitch += vP * hh;
        vY = vYNext;
        vP = vPNext;
      }
      p.vYaw = std::max(-600.0f, std::min(600.0f, vY));
      p.vPitch = std::max(-600.0f, std::min(600.0f, vP));
      if (needSpring) {
        newYaw = curYaw - moveYaw;
        newPitch =
            std::max(-89.0f, std::min(89.0f, curPitch - movePitch));
      }
      // ==== 准星保护：整块面板被挤开，线性速度 ====
      //
      // 面板在视线坐标下不是点，而是一个角矩形：
      //   水平 [dy-hw, dy+hw]，垂直 [dp-hp, dp+hp]
      // 只要矩形离准星最近的距离小于保护半径，就说明有内容压进圈内
      // —— 多行或长句都会这样，所以必须按整块判断，不能只看中心。
      //
      // 挤出用恒定角速度，不是弹簧：这是「被顶开」，不该冲过头。
      //
      // 只在「超出视野自动拉回」开启时才挤开。
      // 只开「跟随玩家」时，字应该老实跟着相机走：玩家主动把准星
      // 移到字上，字却被弹开，看着像不受控。
      // 这两件事本来就分开：跟随管「字跟着人走」，拉回管「字不出屏
      // 也别压准星」。原来挤开是无条件执行，所以只开跟随也会被顶。
      if (keepInView) {
        constexpr float kGuardDeg = 14.0f;
        constexpr float kPushDegPerSec = 45.0f;
        const float hw =
            std::atan2(p.halfWWorld, std::max(0.001f, len)) * kRad2Deg;
        const float hp =
            std::atan2(p.halfHWorld, std::max(0.001f, len)) * kRad2Deg;
        const float dy = newYaw - pose.yaw;
        float dp = newPitch - pose.pitch;
        // 矩形到原点（准星）的最近距离：把区间内的点取 0
        const float ny =
            (dy > hw) ? (dy - hw) : ((dy < -hw) ? (dy + hw) : 0.0f);
        const float np =
            (dp > hp) ? (dp - hp) : ((dp < -hp) ? (dp + hp) : 0.0f);
        const float nd = std::sqrt(ny * ny + np * np);
        // 节流诊断：每 500ms 落一行，用来确认到底走没走到这里、
        // 以及 hw/hp 是否算对（重建后可能为 0，那就会判不出冲突）。
        {
          static thread_local long long sLastPushLogMs = 0;
          const long long tNow = nowMs();
          if (tNow - sLastPushLogMs > 500) {
            sLastPushLogMs = tNow;
            char pdbg[384];
            std::snprintf(
                pdbg, sizeof(pdbg),
                "挤开诊断 hw=%.2f hp=%.2f dy=%.2f dp=%.2f nd=%.2f "
                "halfW=%.3f halfH=%.3f len=%.2f keep=%d",
                hw, hp, dy, dp, nd, p.halfWWorld, p.halfHWorld, len,
                keepInView ? 1 : 0);
            logLine(pdbg);
          }
        }
        if (nd < kGuardDeg) {
          // 沿「准星 -> 面板中心」的方向推出去
          const float r = std::sqrt(dy * dy + dp * dp);
          float uy;
          float up;
          if (r > 1e-4f) {
            uy = dy / r;
            up = dp / r;
          } else {
            // 中心正对准星：没有方向，默认往下推
            uy = 0.0f;
            up = 1.0f;
          }
          // 一次推到位，不留过渡：跟随要硬，挤开也不能拖。
          const float step = (kGuardDeg - nd) + 0.25f;
          newYaw += uy * step;
          dp += up * step;
          newPitch = std::max(-89.0f, std::min(89.0f, pose.pitch + dp));
        }
      }
      const float yr = newYaw * kPi2Eq;
      const float pr = newPitch * kPi2Eq;
      p.anchor = Vec3{cam.x - std::sin(yr) * std::cos(pr) * len,
                      cam.y - std::sin(pr) * len,
                      cam.z + std::cos(yr) * std::cos(pr) * len};
      // 视觉惯性：绘制位置用一阶低通追物理锚点。关闭时直接对齐。
      if (inertiaOn && !snapVisual && dtFrame > 0.0f) {
        const float k = 1.0f - std::exp(-dtFrame / 0.12f);
        const Vec3 d = sub(p.anchor, p.drawAnchor);
        if (mag2(d) > 256.0f) {
          p.drawAnchor = p.anchor;
        } else {
          p.drawAnchor = add(p.drawAnchor, scale(d, k));
        }
      } else {
        p.drawAnchor = p.anchor;
      }
    }
  }
  const float liveRaster = rasterForPx(livePx, liveDist);
  if (std::fabs(livePx - gBuiltPx) > 1e-6f ||
      std::fabs(liveRaster - gBuiltRaster) > 2.0f) {
    gBuiltPx = livePx;
    gBuiltRaster = liveRaster;
    for (auto &pp : gPanels) {
      std::vector<Pixel> np;
      float st = 0.0f;
      int cc = 0;
      if (buildMesh(pp.text, np, st, cc, livePx,
                  maxWidthFromDist(liveDist), liveRaster) &&
        !np.empty()) {
        pp.pixels.swap(np);
        pp.step = st;
        pp.rasterPx = liveRaster;
        pp.charCount = cc;
        gRebuildCount.fetch_add(1, std::memory_order_relaxed);
        // 重建用的是基础字号，必须乘回这块面板自己的距离补偿倍率，
        // 否则退到远处的面板会因为一次重建而突然缩小到 1/4。
        splitBands(pp);
        // 重建点阵后必须同步角尺寸。
        // 原来只在 spawnPanel 里算一次，改字号重建后 hw/hp 还是旧值（甚至 0），
        // 长句的矩形判定就会失效：字边缘压住准星但中心离得远，
        // 判不出冲突，表现为「怎么对准都不弹开」。
        {
          float mnX = 0.0f;
          float mxX = 0.0f;
          float mnY = 0.0f;
          float mxY = 0.0f;
          bool first = true;
          for (const auto &px : pp.pixels) {
            if (first) {
              mnX = mxX = px.x;
              mnY = mxY = px.y;
              first = false;
            } else {
              mnX = std::min(mnX, px.x);
              mxX = std::max(mxX, px.x);
              mnY = std::min(mnY, px.y);
              mxY = std::max(mxY, px.y);
            }
          }
          // 与生成时同一口径：含横条实际渲染余量
          pp.halfWWorld = (mxX - mnX) * 0.5f + pp.step * 1.175f;
          pp.halfHWorld = (mxY - mnY) * 0.5f + pp.step * 0.35f;
        }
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
    // 是否处于消失动画。true 时绘制改用逐像素数据，炸散才够细。
    bool fine;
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
    items.push_back({&p, a, sc, lf, dt, sung, dt > 0.0f});
    totalQuads += p.pixels.size() * 6;  // 每像素六个面
    gLastQuads.store(static_cast<int>(totalQuads), std::memory_order_relaxed);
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
    static std::atomic<int> d{0};
    if (d.fetch_add(1, std::memory_order_relaxed) < 3) {
      logLine("跳过绘制: 面板队列空 items=" + std::to_string(items.size()) +
              " quads=" + std::to_string(totalQuads) + "\n");
    }
    return;
  }

  // ColorGuard：绘制期间强制 1.0，结束后还原。
  // 不做这一步顶点颜色会被外部颜色因子乘成 0，画面什么都不出现。
  float saved[4];
  std::memcpy(saved, colors, sizeof(saved));
  for (int i = 0; i < 4; ++i) {
    colors[i] = 1.0f;
  }

  // 覆盖度分 16 档；所有档放在同一次 TessBegin/RenderMesh 里。
  // TessColor 只写当前色，TessVertex 在提交每个顶点时读取它，因此同一次
  // 绘制内可以逐档切换顶点 alpha，得到 16 级灰阶覆盖率抗锯齿。
  // 旧版一次 tess 只有一种颜色，只能做 0.60/1.00 两档，这正是大字号
  // 仍显锯齿的主因；不再靠简单地加大点阵来掩盖硬边。
  std::size_t submittedQuads = 0;
  alignas(8) char tex[0x58]{};

  for (const auto &it : items) {
    const Panel &p = *it.panel;
    // 防御：步长超出合理范围（正常 0.004~0.014）说明这块面板的数据坏了，
    // 画出来就是一个巨大方块，宁可不画。
    if (!(p.step > 0.0004f && p.step < 0.05f)) {
      continue;
    }
    // 看不见就不提交：省下的就是整块面板的全部顶点。
    // 阈值取 78 度半角、24 格，留足余量，斜着看也不会突然消失。
    {
      const Vec3 toP = sub(p.drawAnchor, cam);
      const float dd = toP.x * toP.x + toP.y * toP.y + toP.z * toP.z;
      if (dd > 24.0f * 24.0f) {
        continue;
      }
      if (dd > 0.0001f) {
        const float inv = 1.0f / std::sqrt(dd);
        const float cosA =
            (toP.x * fwd.x + toP.y * fwd.y + toP.z * fwd.z) * inv;
        if (cosA < 0.20f) {
          continue;
        }
      }
    }
    // ==== 朝向：照 Muonium 的 pushBillboard 矩阵 ====
    //
    // 权威实现（WorldBillboard.pushBillboard）：
    //   mat.translate(字-相机); mat.rotateY(-yaw); mat.rotateX(pitch);
    //   mat.scale(-s, -s, s);
    // 这是「按 yaw/pitch 直接构造旋转」，不靠叉乘推基向量，
    // 所以不存在手性假设错误导致的镜像。
    // 展开后（Muonium 的像素 y 向下）：
    //   right = (-cos(yaw), 0, -sin(yaw)) * s
    //   up    = ( sin(pitch)sin(yaw), -cos(pitch), -sin(pitch)cos(yaw) ) * s
    // 本项目的 Pixel::y 向上为正，所以 up 要整体取反（见下方代码）。
    // 朝向的数据源：
    //   跟随玩家开 -> billboard 每帧面向玩家
    //   跟随玩家关 -> 冻结在生成时的相机朝向，字就是世界里的一块牌子。
    // 位置由跟随循环管，朝向由这里管，两个自由度互不牵连。
    //
    // 原来这里多与了一个 gKeepInView：只开跟随不开拉回时字不转向，
    // 玩家绕到侧面看到的是薄片。跟随的语义就是「字跟着人走」，
    // 朝向属于跟随的一部分，不该由拉回决定。
    const bool faceFollowOn = gFollow.load(std::memory_order_relaxed) ||
        gViewFollow.load(std::memory_order_relaxed);
    // 方向锁定：开启后朝向固定在生成那一刻，不再随玩家转头。
    //
    // 关键点：锁定时 pitch 必须强制 0。
    // 早期版本锁的是「含 pitch 的完整朝向」（p.faceYawDeg + p.facePitchDeg），
    // 生成时若玩家低头 30 度，面板就被钉成永久前倾 30 度的平面，
    // 玩家平视时看它就是上下斜的 —— 这不是渲染 bug，是几何必然。
    // 现在只锁水平朝向、让面板竖直站立，上下不会歪。
    const bool faceLockOn =
        gFaceLock.load(std::memory_order_relaxed) && faceFollowOn;
    const float faceYawDeg =
        faceLockOn ? p.faceYawDeg : (faceFollowOn ? pose.yaw : p.faceYawDeg);
    const float facePitchDeg =
        faceLockOn ? 0.0f : (faceFollowOn ? pose.pitch : p.facePitchDeg);
    const float bYaw = faceYawDeg * kPi2Eq;
    const float bPitch = facePitchDeg * kPi2Eq;
    const float cby = std::cos(bYaw);
    const float sby = std::sin(bYaw);
    const float cbp = std::cos(bPitch);
    const float sbp = std::sin(bPitch);
    const Vec3 right = scale(Vec3{-cby, 0.0f, -sby}, it.scale);
    // up 取 Muonium 展开式后整体取反：
    // Muonium 的像素 y 向下（up 朝屏幕下），本项目 Pixel::y 向上为正
    // （见 buildMesh 里 p.y = (cy - y) * step），所以这里必须翻过来。
    const Vec3 up = scale(Vec3{-sbp * sby, cbp, sbp * cby}, it.scale);
    const float q = p.step * 1.35f;
    const float dieE = it.dieT * it.dieT;
    // 距离实时生效：当前距离减生成时距离，整块面板沿法线平移。
    // 跟随模式：锚点每帧已按当前 liveDist 重建，这里不能再叠位移，
    // 否则距离滑块会被算两遍，字会飞出去。
    const float distDelta = p.follow ? 0.0f : (liveDist - p.builtDist);
    Vec3 anchor = add(p.drawAnchor, scale(p.normal, distDelta));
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
    const int popStyle = gPopPreset.load(std::memory_order_relaxed);
    const bool wantWig = gWiggle.load(std::memory_order_relaxed);
    if (p.charCount > 0 && !p.pixels.empty()) {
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
          // 弹出预设：起点都用该字第一次出现的时间，合并/跳进度/慢帧不失效。
          const float age = static_cast<float>(now - p.charShownAt[i]);
          if (popStyle == 0) {
            const float t = age / 170.0f;
            if (t >= 0.0f && t < 1.0f) {
              const float u = 1.0f - t;
              xf[i].scale = 1.0f + 0.55f * u * u;
            }
          } else if (popStyle == 1) {
            const float t = age / 240.0f;
            if (t >= 0.0f && t < 1.0f) {
              const float u = 1.0f - t;
              xf[i].scale = 0.35f + 0.65f * (1.0f - u * u);
            }
          } else if (popStyle == 2) {
            const float t = age / 260.0f;
            if (t >= 0.0f && t < 1.0f) {
              const float u = 1.0f - t;
              xf[i].dy = -8.0f * p.step * u * u;
            }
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
        // 每个字第一次出现都带基础出场：缩小+上移，再由上面的弹出/抖动叠加。
        if (i < p.charShownAt.size() && p.charShownAt[i] != 0) {
          const float age = static_cast<float>(now - p.charShownAt[i]);
          if (age >= 0.0f && age < 200.0f) {
            const float u = 1.0f - age / 200.0f;
            xf[i].scale *= 0.72f + 0.28f * (1.0f - u * u);
            xf[i].dy -= 1.8f * p.step * u * u;
          }
        }
      }
    }

    // 先数一遍每档要多少四边形：TessBegin 需要预先知道顶点数，
    // 这一步只判断档位、不做几何运算，开销很小。
    // 只提交正面：这套几何是 billboard，right/up 始终与屏幕对齐，
    // 字永远正对相机，背面不可能被看到。原来正反两面都交，
    // 等于白灌一倍顶点，单帧能到 1.5 万个，把游戏的 Tessellator
    // 顶到高水位并反复扩容，连游戏自身渲染都被拖慢。
    // 方向锁定开启时，面板朝向被钉在生成那一刻（yaw 用 p.faceYawDeg、
    // pitch 强制 0），玩家绕到背面看到的就是它的反面 —— 只有正面顶点
    // 的话就是一片空白。所以锁定时补反面。
    //
    // 平时（方向锁定关）保持单面：billboard 永远正对相机，背面不可能被看到，
    // 补反面只是把顶点数翻倍（单帧能到 1.5 万），会把游戏的 Tessellator
    // 顶到高水位并反复扩容，连游戏自身渲染都被拖慢。
    const bool faceLockedNow = gFaceLock.load(std::memory_order_relaxed);
    const bool frontOnly = !faceLockedNow;
    std::size_t bandQuads[kAlphaBands] = {};
    for (int band = 0; band < kAlphaBands; ++band) {
      const std::vector<PixelRun> &cntRuns =
          it.fine ? p.byBandFine[band] : p.byBand[band];
      for (const PixelRun &r : cntRuns) {
        if (sungChars >= 0 && r.charIdx >= sungChars) {
          continue;
        }
        bandQuads[band] += 1;
      }
    }
    const bool glowOn = gGlow.load(std::memory_order_relaxed);
    // 光晕用跨档 union mask：原先按 6 个高覆盖档分别提交，档位边界会把
    // 相邻像素拆成更多条；合并后一层光晕的条数明显更少，视觉形状不变。
    const std::vector<PixelRun> &glowCntRuns =
        it.fine ? p.glowRunsFine : p.glowRuns;
    std::size_t glowQuads = 0;
    for (const PixelRun &r : glowCntRuns) {
      if (sungChars >= 0 && r.charIdx >= sungChars) {
        continue;
      }
      glowQuads += 1;
    }
    // glowOn 时先画多层向外扩散的光晕（4 层，逐层外扩、逐层变淡），再画正常全档。
    const int glowLayers = glowOn ? glowLayerBudget() : 0;   // 6.7.32：耗时高只减层数
    // 耗时高时只保留较高覆盖度档（仍比旧的 0.60/1.00 两档细腻）；
    // 正常帧率下全部 16 档都提交，16 档共用一次 TessBegin/RenderMesh。
    // 6.7.32：以前耗时一超 0.6ms 就把 band 0..9（全部抗锯齿边缘）整档砍掉
    // → 字边发硬、观感糊。现在文字 16 档恒不砍，耗时只用来降柔光层数。
    const int normalMinBand = 0;
    const float panelRaster = (p.rasterPx > 1.0f) ? p.rasterPx
                                                  : rasterForPx(livePx, liveDist);
    const std::size_t kQuadBudget = static_cast<std::size_t>(
        2400.0f * panelRaster / 34.0f);
    const std::vector<PixelRun> &silRuns =
        it.fine ? p.glowRunsFine : p.glowRuns;
    const int exitStyle = gExitPreset.load(std::memory_order_relaxed);

    auto emitRun = [&](const PixelRun &r, float gpad,
                       int stride, std::size_t &emitIdx) {
      if (sungChars >= 0 && r.charIdx >= sungChars) {
        return;
      }
      if (stride > 1 &&
          (emitIdx % static_cast<std::size_t>(stride)) != 0) {
        ++emitIdx;
        return;
      }
      ++emitIdx;
      float lx = (r.x0 + r.x1) * 0.5f;
      float ly = (r.yLow + r.yHigh) * 0.5f;
      float hw = ((r.x1 - r.x0) + p.step) * 0.5f + p.step * 0.175f;
      float hh = (r.yHigh - r.yLow) * 0.5f;
      if (!xf.empty() && r.charIdx >= 0) {
        std::size_t ci = static_cast<std::size_t>(r.charIdx);
        if (ci >= xf.size()) ci = xf.size() - 1;
        const CharXform &c = xf[ci];
        lx = c.cx + (lx - c.cx) * c.scale + c.dx;
        ly = c.cy + (ly - c.cy) * c.scale + c.dy;
        hw *= c.scale;
        hh *= c.scale;
      }
      Vec3 world = add(add(anchor, scale(right, lx)), scale(up, ly));
      float qs = 1.0f;
      if (dieE > 0.0f && exitStyle == 0) {
        const float hx = hashUnit(lx, ly, 1) * 2.0f - 1.0f;
        const float hy = hashUnit(lx, ly, 2) * 2.0f - 1.0f;
        const float hz = hashUnit(lx, ly, 3) * 2.0f - 1.0f;
        const float mag = 0.35f + hashUnit(lx, ly, 4) * 0.95f;
        const Vec3 bnorm = norm(cross(right, up));
        const Vec3 dir = add(add(scale(right, hx), scale(up, hy)),
                             scale(bnorm, hz));
        world = add(world, scale(dir, dieE * 1.6f * mag));
        qs = 1.0f - 0.85f * dieE;
      }
      const Vec3 cc = sub(world, cam);
      const Vec3 exN = scale(right, hw * qs + gpad);
      const Vec3 eyN = scale(up, hh * qs + gpad);
      const Vec3 x0 = sub(cc, exN), x1 = add(cc, exN);
      const Vec3 y0 = scale(eyN, -1.0f), y1 = eyN;
      const Vec3 v0 = add(x0, y0);
      const Vec3 v1 = add(x1, y0);
      const Vec3 v2 = add(x1, y1);
      const Vec3 v3 = add(x0, y1);
      tInOwnDraw = true;
      gTessVertex(tess, v0.x, v0.y, v0.z);
      gTessVertex(tess, v1.x, v1.y, v1.z);
      gTessVertex(tess, v2.x, v2.y, v2.z);
      gTessVertex(tess, v3.x, v3.y, v3.z);
      if (!frontOnly) {
        gTessVertex(tess, v3.x, v3.y, v3.z);
        gTessVertex(tess, v2.x, v2.y, v2.z);
        gTessVertex(tess, v1.x, v1.y, v1.z);
        gTessVertex(tess, v0.x, v0.y, v0.z);
      }
      tInOwnDraw = false;
    };

    auto drawRuns = [&](const std::vector<PixelRun> &runs, std::size_t count,
                        float gpad, float cr, float cg, float cb, float ca) {
      if (count == 0 || ca <= 0.01f) return;
      int stride = 1;
      if (count > kQuadBudget) {
        stride = static_cast<int>((count + kQuadBudget - 1) / kQuadBudget);
      }
      const std::size_t submitQuads =
          (count + static_cast<std::size_t>(stride) - 1) /
          static_cast<std::size_t>(stride);
      gTessBegin(tess, nullptr, 1,
                 static_cast<int>(submitQuads) * 4 * (frontOnly ? 1 : 2),
                 0);
      gTessColor(tess, cr, cg, cb, ca);
      std::size_t emitIdx = 0;
      for (const PixelRun &r : runs) {
        emitRun(r, gpad, stride, emitIdx);
      }
      gRenderMesh(ctx, tess, &gMaterial, tex);
      submittedQuads += submitQuads;
    };
    auto drawSilhouette = [&](float gpad,
                              float cr, float cg, float cb, float ca) {
      drawRuns(silRuns, glowQuads, gpad, cr, cg, cb, ca);
    };
    auto countVisibleRuns = [&](const std::vector<PixelRun> &runs) {
      std::size_t n = 0;
      for (const PixelRun &r : runs) {
        if (sungChars >= 0 && r.charIdx >= sungChars) continue;
        ++n;
      }
      return n;
    };

    const float gsNow = gGlowStrength.load(std::memory_order_relaxed);
    const unsigned int tcv = gTextColor.load(std::memory_order_relaxed);
    const float tr = ((tcv >> 16) & 0xFF) / 255.0f;
    const float tg = ((tcv >> 8) & 0xFF) / 255.0f;
    const float tb = (tcv & 0xFF) / 255.0f;

    // 1) 光晕：本项目 4 层 union 外扩 / 上游 5 层距离场柔光。
    const bool upstreamScheme = gScheme.load(std::memory_order_relaxed) == 1;
    if (upstreamScheme) {
      static const float kGlowAlpha5[kGlowLayers5] =
          {0.040f, 0.050f, 0.065f, 0.080f, 0.105f};
      for (int layer = 0; layer < kGlowLayers5; ++layer) {
        const std::vector<PixelRun> &runs = p.glowRuns5[layer];
        const std::size_t n = countVisibleRuns(runs);
        if (n == 0) continue;
        const float passAlpha = it.alpha * kGlowAlpha5[layer] *
                                (0.55f + 0.85f * gsNow);
        if (passAlpha <= 0.012f) continue;
        drawRuns(runs, n, 0.0f, tr, tg, tb, passAlpha);
      }
    } else {
      for (int pass = 0; pass < glowLayers; ++pass) {
        if (glowQuads == 0) continue;
        const float passAlpha = it.alpha *
            (0.24f * (0.35f + 0.85f * gsNow) /
             (1.0f + 0.85f * static_cast<float>(pass)));
        if (passAlpha <= 0.012f) continue;
        const float gpad = p.step * (1.4f + 1.5f * static_cast<float>(pass)) *
                           (0.45f + 0.90f * gsNow) * it.scale;
        drawSilhouette(gpad, tr, tg, tb, passAlpha);
      }
    }

    // 2) 正常 16 档正面。
    std::size_t totalRuns = 0;
    for (int band = normalMinBand; band < kAlphaBands; ++band) {
      totalRuns += bandQuads[band];
    }
    if (totalRuns > 0) {
      int stride = 1;
      if (totalRuns > kQuadBudget) {
        stride = static_cast<int>((totalRuns + kQuadBudget - 1) / kQuadBudget);
      }
      const std::size_t submitQuads =
          (totalRuns + static_cast<std::size_t>(stride) - 1) /
          static_cast<std::size_t>(stride);
      gTessBegin(tess, nullptr, 1,
                 static_cast<int>(submitQuads) * 4 * (frontOnly ? 1 : 2),
                 0);
      std::size_t emitIdx = 0;
      for (int band = normalMinBand; band < kAlphaBands; ++band) {
        const std::vector<PixelRun> &runs =
            it.fine ? p.byBandFine[band] : p.byBand[band];
        const float bandAlpha = upstreamScheme
                ? (band < kAlphaBands / 2 ? 0.60f : 1.0f)
                : coverageAlpha(band);
        gTessColor(tess, tr, tg, tb, bandAlpha * it.alpha);
        for (const PixelRun &r : runs) {
          emitRun(r, 0.0f, stride, emitIdx);
        }
      }
      gRenderMesh(ctx, tess, &gMaterial, tex);
      submittedQuads += submitQuads;
    }
    if (gGroundGlow.load(std::memory_order_relaxed)) {
      const float gs = gGlowStrength.load(std::memory_order_relaxed);
      // 地面光斑改成柔和圆形光斑：旧版画同心方块，用户实测像一块大方块、很丑。
      // 现在用 9 圈 x 32 段的环形面片拼成连续衰减的圆形光斑，
      // 中心亮、边缘自然淡出，并带轻微火苗式呼吸抖动。
      // 顶点仍用相机相对坐标（与歌词顶点一致）。
      const float gy = cam.y - 1.62f + 0.045f;
      const float gyRel = gy - cam.y;
      const float cxRel = p.drawAnchor.x - cam.x;
      const float czRel = p.drawAnchor.z - cam.z;
      const float nowF = static_cast<float>(now & 0xFFFFF);
      const float flicker = 1.0f + 0.045f * std::sin(nowF * 0.012f) +
                            0.020f * std::sin(nowF * 0.031f + 1.3f);
      const float rMax = std::min(
          3.8f, std::max(0.9f, p.step * 230.0f * (0.75f + 0.45f * gs)));
      const int kRings = 9;
      const int kSeg = 32;
      const float twoPi = 6.283185307179586f;
      for (int ri = 0; ri < kRings; ++ri) {
        const float t0 = static_cast<float>(ri) / kRings;
        const float t1 = static_cast<float>(ri + 1) / kRings;
        const float tm = (t0 + t1) * 0.5f;
        const float fall = (1.0f - tm) * (1.0f - tm);
        const float ga = it.alpha * (0.20f + 0.38f * gs) * flicker * fall;
        if (ga <= 0.010f) {
          continue;
        }
        const float r0 = rMax * t0;
        const float r1 = rMax * t1;
        gTessBegin(tess, nullptr, 1, kSeg * 8, 0);
        // 偏薄荷的暖色，和歌词强调色一致。
        gTessColor(tess, 0.62f, 0.98f, 0.74f, ga);
        for (int k = 0; k < kSeg; ++k) {
          const float a0 = twoPi * static_cast<float>(k) / kSeg;
          const float a1 = twoPi * static_cast<float>(k + 1) / kSeg;
          const float c0 = std::cos(a0), s0 = std::sin(a0);
          const float c1 = std::cos(a1), s1 = std::sin(a1);
          const float x00 = cxRel + c0 * r0, z00 = czRel + s0 * r0;
          const float x01 = cxRel + c1 * r0, z01 = czRel + s1 * r0;
          const float x10 = cxRel + c0 * r1, z10 = czRel + s0 * r1;
          const float x11 = cxRel + c1 * r1, z11 = czRel + s1 * r1;
          // 正面（法线朝上）
          gTessVertex(tess, x00, gyRel, z00);
          gTessVertex(tess, x01, gyRel, z01);
          gTessVertex(tess, x11, gyRel, z11);
          gTessVertex(tess, x10, gyRel, z10);
          // 反面（双面可见）
          gTessVertex(tess, x10, gyRel, z10);
          gTessVertex(tess, x11, gyRel, z11);
          gTessVertex(tess, x01, gyRel, z01);
          gTessVertex(tess, x00, gyRel, z00);
        }
        gRenderMesh(ctx, tess, &gMaterial, tex);
        submittedQuads += kSeg * 2;
      }
    }
  }
  // 日志口径修正：原来打的是 pixels*6（旧统计），与真正提交的几何无关。
  gLastQuads.store(static_cast<int>(submittedQuads),
                   std::memory_order_relaxed);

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
// 游戏主线程 tick 外部回调。用来给需要主线程执行的任务一个入口。
void (*gGameTickCb)() = nullptr;
void tickHook(void *player) {
  // tick 每 50ms 一次，比绘制更早触发，用它兜住日志打开。
  ensureLogOpen();
  // 偏移表必须在第一次读玩家字段之前就位。
  // tick 可能早于第一次 drawPanels（世界还没加载时 drawPanels 会提前返回），
  // 那时若还用默认偏移，在 70.x 上读的就是错的字段。
  initWorldOffsets();
  // 放在最前面：即使 player 校验不过，也要记录「游戏还在 tick」。
  gLastTickMs.store(nowMs(), std::memory_order_relaxed);
  if (gGameTickCb != nullptr) {
    gGameTickCb();
  }
  if (gOrigTick != nullptr) {
    gOrigTick(player);
  }
  if (!validPtr(player)) {
    return;
  }
  // rotation 偏移首次解析。成功了就不再试；失败每 60 帧重试一次并记日志，
  // 因为玩家刚进世界时对象可能还没填好。
  // rotation 偏移已由 so 静态实测确定（见 initWorldOffsets），不再运行时探测。
  // 依据：rotation 的四个 setter 序列
  //   ldr x8,[x0,#IMM]; str s0,[x8,#0]; ret
  //   ldr x8,[x0,#IMM]; str s0,[x8,#4]; ret
  // 在 66.1 / 70.3 / 70.26 里各自唯一命中，IMM = 0x238 / 0x240 / 0x240。
  if (!gRotResolved.exchange(true)) {
    char buf[160];
    std::snprintf(buf, sizeof(buf),
                  "rotation 偏移=0x%zX（so 实测，非探测） position=0x%zX\n",
                  gOffRotation, gOffRotation - 0x10);
    logLine(buf);
  }
  // 记下地址：渲染侧每帧直接读 Rotation，绕开 20Hz 的 tick。
  gPlayerAddr.store(player, std::memory_order_relaxed);
  // ── 偏移诊断（前 3 次 tick 各打一行）──
  // 66.1 静态分析的结论：RenderLevel 里 kOffRendererPlayer/kOffCamera/
  // kOffCtxTess/kOffCtxColors 四个偏移与 62.x 完全相同；但
  // kOffRotation/kOffWorld 被编译器优化掉了直接位移，查不到。
  // 这里只读指针值本身、不解引用，所以读错偏移也不会崩。
  // 实测一次，日志里带 √ 的那个就是当前版本的真正偏移。
  {
    static int diagLeft = 3;
    if (diagLeft > 0) {
      --diagLeft;
      static const std::size_t kCands[] = {gOffRotation,
                                           gOffRotation - 0x10,
                                           0x228, 0x238, 0x240, 0x2A8,
                                           0x2B8, 0x1F0};
      char buf[64];
      std::string line = "偏移诊断 player=0x";
      std::snprintf(buf, sizeof(buf), "%llX",
                    static_cast<unsigned long long>(
                        reinterpret_cast<std::uintptr_t>(player)));
      line += buf;
      for (std::size_t cand : kCands) {
        const auto v = reinterpret_cast<std::uintptr_t>(
            peek<void *>(player, cand));
        std::snprintf(buf, sizeof(buf), " 0x%llX=%llX%s",
                      static_cast<unsigned long long>(cand),
                      static_cast<unsigned long long>(v),
                      validPtr(reinterpret_cast<void *>(v)) ? "√" : "×");
        line += buf;
      }
      line += "\n";
      logLine(line);
    }
  }
  auto *rot = peek<void *>(player, gOffRotation);
  if (!validPtr(rot)) {
    return;
  }
  const float pitch = peek<float>(rot, 0);
  const float yaw = peek<float>(rot, 4);
  if (!std::isfinite(pitch) || !std::isfinite(yaw)) {
    return;
  }
  auto *vec = peek<void *>(player, gOffRotation - 0x10);
  if (!validPtr(vec)) {
    return;
  }
  const Vec3 pos = peek<Vec3>(vec, 0);
  if (!std::isfinite(pos.x) || !std::isfinite(pos.y) || !std::isfinite(pos.z)) {
    return;
  }
  const auto world =
      reinterpret_cast<std::uintptr_t>(peek<void *>(player, gOffWorld));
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

// 渲染耗时探针。
// 判定规则：
//   歌词耗时很小但游戏掉帧 -> GPU 填充率被我们的半透明面拖垮，要减面积/减层数；
//   歌词耗时本身大         -> CPU 侧顶点生成或提交太重，要减顶点数。
void reportRenderCost(std::chrono::steady_clock::time_point t0,
                      std::chrono::steady_clock::time_point t1,
                      std::chrono::steady_clock::time_point t2) {
  static double accGame = 0.0;
  static double accOurs = 0.0;
  static int n = 0;
  static long long lastReport = 0;
  static double maxGame = 0.0;
  static double maxOurs = 0.0;
  const double thisGame =
      std::chrono::duration<double, std::milli>(t1 - t0).count();
  const double thisOurs =
      std::chrono::duration<double, std::milli>(t2 - t1).count();
  accGame += thisGame;
  accOurs += thisOurs;
  if (thisGame > maxGame) {
    maxGame = thisGame;
  }
  if (thisOurs > maxOurs) {
    maxOurs = thisOurs;
  }
  ++n;
  const long long now = nowMs();
  if (lastReport == 0) {
    lastReport = now;
    return;
  }
  if (now - lastReport < 2000) {
    return;
  }
  // 内存曲线：判断「掉帧是几何量还是内存在涨」的唯一硬指标。
  unsigned long long rssKb = 0;
  if (std::FILE *sf = std::fopen("/proc/self/status", "r")) {
    char ln[256];
    while (std::fgets(ln, sizeof(ln), sf) != nullptr) {
      if (std::strncmp(ln, "VmRSS:", 6) == 0) {
        std::sscanf(ln + 6, "%llu", &rssKb);
        break;
      }
    }
    std::fclose(sf);
  }
  gLyricCostEma.store(static_cast<float>(accOurs / n),
                      std::memory_order_relaxed);
  char buf[420];
  std::snprintf(buf, sizeof(buf),
                "渲染耗时 2s均: 游戏=%.2fms 歌词=%.2fms 帧=%d 四边形=%d "
                "RSS=%lluKB 面板=%zu 重建=%d 最慢歌词=%.2fms 最慢游戏=%.2fms\n",
                accGame / n, accOurs / n, n,
                gLastQuads.load(std::memory_order_relaxed), rssKb,
                gPanels.size(), gRebuildCount.load(std::memory_order_relaxed),
                maxOurs, maxGame);
  maxGame = 0.0;
  maxOurs = 0.0;
  logLine(buf);
  accGame = 0.0;
  accOurs = 0.0;
  n = 0;
  lastReport = now;
}

void renderHook(void *renderer, void *ctx, void *arg) {
  // 只在前几帧打印线程身份：需要确认 RenderLevel 是否跑在主线程。
  // 主线程的 TID 恒等于 PID。这个判断直接决定 WebView 能否挂上去。
  {
    static std::atomic<int> diag{0};
    const int n = diag.fetch_add(1, std::memory_order_relaxed);
    if (n < 2) {
      logLine("RenderLevel 线程: tid=" + std::to_string(::gettid()) +
              " pid=" + std::to_string(::getpid()) +
              (::gettid() == ::getpid() ? " 主线程" : " 非主线程") + "\n");
    }
  }
  gFrame.fetch_add(1, std::memory_order_relaxed);
  // 空间探针：每帧重置统计预算。超出预算的顶点直接透传，
  // 保证「画面里顶点再多」也不会把帧时间拖垮。
  tProbeBudget = kProbeBudgetPerFrame;
  // 本帧统计从零开始（渲染线程本地累加器）。
  tProbe = ProbeAcc{};
  using Clk = std::chrono::steady_clock;
  const Clk::time_point t0 = Clk::now();
  // 先让游戏把整个世界画完，再插入我们的几何
  if (gOrigRender != nullptr) {
    gOrigRender(renderer, ctx, arg);
  }
  const Clk::time_point t1 = Clk::now();
  // 把本帧的空间统计发布到主线程可见的快照（一次 6 个原子操作，忽略不计）。
  if (gProbeOn.load(std::memory_order_relaxed)) {
    if (tProbe.total > 0) {
      gProbeTotal.fetch_add(tProbe.total, std::memory_order_relaxed);
      gProbeNear.fetch_add(tProbe.near, std::memory_order_relaxed);
      gProbeVeryNear.fetch_add(tProbe.veryNear, std::memory_order_relaxed);
      gProbeFar.fetch_add(tProbe.far, std::memory_order_relaxed);
      for (int i = 0; i < 6; ++i) {
        const int cur = tProbe.dirMin[i];
        if (cur <= 0) {
          continue;
        }
        int prev = gProbeDirMin[i].load(std::memory_order_relaxed);
        while ((prev == 0 || cur < prev) &&
               !gProbeDirMin[i].compare_exchange_weak(prev, cur)) {
        }
      }
    }
    tProbe = ProbeAcc{};
  }
  void *rp = validPtr(renderer)
                 ? peek<void *>(renderer, gOffRendererPlayer)
                 : nullptr;
  if (!validPtr(rp)) {
    static std::atomic<int> d{0};
    if (d.fetch_add(1, std::memory_order_relaxed) < 3) {
      logLine("渲染入口无效: renderer=" + hexPtr(renderer) + " rp=" + hexPtr(rp) +
              " off=0x" + hexPtr(reinterpret_cast<void *>(gOffRendererPlayer)) +
              "\n");
    }
    reportRenderCost(t0, t1, t1);
    return;
  }
  // 能走到这里说明三件事同时成立：
  //   ① RenderLevel 被调用（主菜单不调用它）
  //   ② renderer 指针有效
  //   ③ renderer->player 有效（主菜单没有 player）
  // 这就是「确实在世界里渲染」的确证，记下来给 worldLoaded() 用。
  gLastWorldRenderMs.store(nowMs(), std::memory_order_relaxed);
  drawPanels(ctx, rp, renderer);
  reportRenderCost(t0, t1, Clk::now());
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

// 读取最近一个统计周期，算出 0~1 的封闭度；样本不足返回 -1。
// 由 main 工作线程每 5 拍调用一次（不是渲染线程）。
float worldClosedness() {
  if (!gProbeOn.load(std::memory_order_relaxed)) {
    return -1.0f;
  }
  const int total = gProbeTotal.exchange(0, std::memory_order_relaxed);
  const int nearN = gProbeNear.exchange(0, std::memory_order_relaxed);
  const int veryNear = gProbeVeryNear.exchange(0, std::memory_order_relaxed);
  const int farN = gProbeFar.exchange(0, std::memory_order_relaxed);
  int seen = 0;
  int nearDirs = 0;
  for (int i = 0; i < 6; ++i) {
    const int cm = gProbeDirMin[i].exchange(0, std::memory_order_relaxed);
    if (cm > 0) {
      ++seen;
      if (cm < 1200) {
        ++nearDirs; // 12 格内就撞到东西
      }
    }
  }
  if (total < 120) {
    return -1.0f; // 样本太少：加载中或画面里几乎没有几何
  }
  const float inv = 1.0f / static_cast<float>(total);
  const float nearRatio = static_cast<float>(nearN) * inv;
  const float veryNearRatio = static_cast<float>(veryNear) * inv;
  const float farRatio = static_cast<float>(farN) * inv;
  // 近距占比是主信号；六轴里「撞墙」的方向数是辅助信号。
  float closed = nearRatio * 0.50f + veryNearRatio * 0.15f;
  if (seen > 0) {
    closed += (static_cast<float>(nearDirs) / 6.0f) * 0.35f;
  }
  // 大量远景顶点：露天或巨大空间，混响要显著压低。
  if (farRatio > 0.45f) {
    closed *= 0.45f;
  }
  if (closed < 0.0f) {
    closed = 0.0f;
  }
  if (closed > 1.0f) {
    closed = 1.0f;
  }
  return closed;
}


void startWorldMesh(const std::string &logPath) {
  if (gReady.load()) {
    return;
  }
  // 记下路径提示：enable() 可能早于 load()，那时 mDataDir 还是空，
  // 传进来的 logPath 会是 "/world_mesh.log"（根目录不可写）。
  // 这里只保存，真正打开放到绘制/tick 回调里延迟做（那时目录一定就绪）。
  gLogPathHint = logPath;
  gLog = std::fopen(logPath.c_str(), "w");
  if (gLog == nullptr) {
    // 不再退 /sdcard/Download：App 无公共目录写权限，必然失败且误导。
    // 退到同目录的第二个文件名，仅当主名被占用/权限异常时才用到。
    const std::size_t slash = logPath.find_last_of('/');
    if (slash != std::string::npos) {
      const std::string alt = logPath.substr(0, slash) + "/world_mesh2.log";
      gLog = std::fopen(alt.c_str(), "w");
    }
  }
  if (gLog == nullptr) {
    __android_log_print(ANDROID_LOG_WARN, kTag,
                        "world mesh log open failed path=%s errno=%d",
                        logPath.c_str(), errno);
  }
  logLine(std::string("=== 世界内 3D 歌词（RenderLevel 版）===\n") +
          "日志路径=" + logPath +
          (gLog == nullptr ? "（打开失败，稍后重试）" : "") + "\n" +
          "边缘抗锯齿=16档逐顶点alpha/单次提交 栅格=屏幕像素自适应(上限=屏高)\n");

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
    // 逐项签名覆盖，顺序同 kCommon：
    //   0 NormalTick  1 RenderLevel  2 TessBegin
    //   3 TessColor   4 TessVertex   5 RenderMesh
    // nullptr 表示这一项沿用公共签名；换代时哪一项帧布局变了，就在哪一格填专属签名。
    const char *sig[6];
    // 该版至少要有多少个公共签名与 va 表一致，才接受这个候选基址。
    // 另外还要求 best == 可扫描项数（全一致），minHit 只是下限。
    int minHit;
  };
  static const SigProfile kProfiles[] = {
      // 1.26.71.1：与 70.x 同一代（RenderLevel 仍用 kSigRender70，器件偏移同 70.x）。
      {"1.26.71.1",
       {0xA4F8D0C, 0xAD69980, 0xA1ED7D0, 0xA1EDD84, 0xA1EE020, 0xAD31764,
        0x902BCCC, 0},
       kSigMaterial71, {nullptr, kSigRender70}, 5},
      // 1.26.70.3：换了一代，RenderLevel 帧布局与 MatGroup 的 adrp/add 都变。
      // 实测于 .../1.26.70.3/splits/split_config.arm64_v8a.apk.levi
      // 里的 lib/arm64-v8a/libminecraftpe.so（343574896 字节，md5 1269b534…）。
      // 六项公共签名里 Render 在 70.3 命中 0 次，故 minHit=5（其余五项全中）。
      {"1.26.70.3",
       {0xA4D327C, 0xAD43EC4, 0xA1C7D40, 0xA1C82F4, 0xA1C8590, 0xAD0BCA8,
        0x900662C, 0},
       kSigMaterial70, {nullptr, kSigRender70}, 5},
      // 1.26.70.26：公共签名只剩 Tick / Color / Mesh 三项能扫到，
      // RenderLevel、TessBegin、TessVertex 三项都换了帧布局，各自给专属签名。
      {"1.26.70.26",
       {0xBF11480, 0xC7E2118, 0xBBDB324, 0xBBDBDE0, 0xBBDC098, 0xC7A5134,
        0xA8E7FA4, 0},
       kSigMaterial7026,
       {nullptr, kSigRender7026, kSigBegin7026, nullptr, kSigVertex7026}, 3},
      // 1.26.66.1：前六条相对 62.x 整体后移 0x370，MatGroup 换了编码。
      // 实测于 /storage/emulated/0/Download/QQ/我的世界_1.26.66.1.apk
      // 里的 lib/arm64-v8a/libminecraftpe.so（342231392 字节）。
      {"1.26.66.x",
       {0xAF5EB10, 0xB7A3C80, 0xAC2AAB8, 0xAC2B06C, 0xAC2B308, 0xB76A3CC,
        0x9D21B1C,
        // InGamePlayScreen::render 候选，同 62 一样没有可靠签名，置 0 跳过。
        0},
       kSigMaterial66, {nullptr}, 5},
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
       kSigMaterial, {nullptr}, 5},
      {"1.26.60.x",
       {0xAF5E460, 0xB7A35D8, 0xAC2A408, 0xAC2A9BC, 0xAC2AC58, 0xB769D24,
        0x9D21798,
        // 60 版尚未推导，先填 0：为 0 时跳过这个钩子。
        0}, 
       kSigMaterial60, {nullptr}, 5},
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
    int hitCount = 0;
    for (int i = 0; i < 6; ++i) {
      if (scanned[i] != 0) {
        ++hitCount;
      }
    }
    // 要求「所有能扫到的公共签名都指向同一个基址」，而不是「至少 N 个」。
    // minHit 只作为下限，防止某版签名变少时校验强度被悄悄削弱。
    if (candBase == 0 || best < prof.minHit || best != hitCount) {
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
      const char *ps = prof.sig[i];
      if (ps != nullptr) {
        // 这一项该版换了帧布局：用专属签名独立扫一次，再与表里的 va 对齐。
        // 扫不到、或扫到的地址与表里不一致，都判失败 —— 不退回猜测。
        const std::uintptr_t got = scanSignature(resolveFn, ps);
        if (got == 0 || got != addr[i]) {
          ok = false;
        }
      } else if (scanned[i] != 0) {
        if (!matchesSig(addr[i], kCommon[i], candBase)) {
          ok = false;
        }
      } else if (addr[i] == 0) {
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
  // 版本表命中 = 七个函数的机器码逐个对上，比文件大小探测可靠。
  // 立刻据此重算对象偏移，否则 renderer->player 读错字段会让绘制整段跳过。
  if (pickedName != nullptr && std::strcmp(pickedName, "auto") != 0) {
    gVersionIs70.store((std::strstr(pickedName, "70.") != nullptr || std::strstr(pickedName, "71.") != nullptr),
                       std::memory_order_relaxed);
    gVersionKnown.store(true, std::memory_order_relaxed);
    ensureLogOpen();
    initWorldOffsets();
  }
  // ── 自动推导（跨版本） ──
  // 版本表只覆盖已知版本，新版本会走到下面那条 "没有匹配" 分支，
  // 世界歌词被整体禁用。但预填的 va 并不是必需品：
  // 表里算出来的 addr[i] 等于 scanned[i] 本身，va 只用来做
  // 「六个签名是否指向同一个 so」的交叉验证。
  // 这个校验可以换成 dladdr：六个签名各扫一次，看它们的 dli_fbase
  // 有多少个相同。>=5/6 落在同一个 so 就认为扫对了。
  if (base == 0 || pickedName == nullptr) {
    std::uintptr_t autoBase = 0;
    int autoBest = 0;
    for (int i = 0; i < 6; ++i) {
      if (scanned[i] == 0) {
        continue;
      }
      Dl_info info{};
      if (dladdr(reinterpret_cast<void *>(scanned[i]), &info) == 0 ||
          info.dli_fbase == nullptr) {
        continue;
      }
      const std::uintptr_t b =
          reinterpret_cast<std::uintptr_t>(info.dli_fbase);
      int c = 0;
      for (int j = 0; j < 6; ++j) {
        if (scanned[j] == 0) {
          continue;
        }
        Dl_info info2{};
        if (dladdr(reinterpret_cast<void *>(scanned[j]), &info2) != 0 &&
            reinterpret_cast<std::uintptr_t>(info2.dli_fbase) == b) {
          ++c;
        }
      }
      if (c > autoBest) {
        autoBest = c;
        autoBase = b;
      }
    }
    if (autoBest >= 5 && autoBase != 0) {
      bool sigOk = true;
      for (int i = 0; i < 6; ++i) {
        if (scanned[i] != 0 &&
            !matchesSig(scanned[i], kCommon[i], autoBase)) {
          sigOk = false;
        }
      }
      std::uintptr_t m = 0;
      if (sigOk) {
        // MatGroup 的 adrp 目标随版本变，两套已知签名都试。
        m = scanSignature(resolveFn, kSigMaterial70);
        if (m == 0) {
          m = scanSignature(resolveFn, kSigMaterial7026);
        }
        if (m == 0) {
          m = scanSignature(resolveFn, kSigMaterial);
        }
        if (m == 0) {
          m = scanSignature(resolveFn, kSigMaterial60);
        }
        if (m == 0) {
          m = scanSignature(resolveFn, kSigMaterial66);
        }
      }
      // 公共签名在换代时会整批失效，这里按项补扫专属签名。
      // RenderLevel 是绘制入口、TessBegin 与 TessVertex 是烧写路径，
      // 三者缺一就画不出字，必须都扫到才允许放行。
      std::uintptr_t rlAuto = scanned[1];
      if (rlAuto == 0) {
        rlAuto = scanSignature(resolveFn, kSigRender70);
      }
      if (rlAuto == 0) {
        rlAuto = scanSignature(resolveFn, kSigRender7026);
      }
      std::uintptr_t bgAuto = scanned[2];
      if (bgAuto == 0) {
        bgAuto = scanSignature(resolveFn, kSigBegin7026);
      }
      std::uintptr_t vxAuto = scanned[4];
      if (vxAuto == 0) {
        vxAuto = scanSignature(resolveFn, kSigVertex7026);
      }
      if (sigOk && rlAuto != 0 && bgAuto != 0 && vxAuto != 0 && m != 0) {
        for (int i = 0; i < 6; ++i) {
          addr[i] = scanned[i];
        }
        addr[1] = rlAuto;
        addr[2] = bgAuto;
        addr[4] = vxAuto;
        addr[6] = m;
        addr[7] = 0;   // 没有签名可校验的地址一律不猜
        base = autoBase;
        pickedName = "auto";
        logLine(std::string("版本表未覆盖，按签名自动推导成功 ") +
                std::to_string(autoBest) + "/6\n");
      } else {
        logLine(std::string("自动推导失败：基址一致 ") +
                std::to_string(autoBest) + "/6，" +
                (sigOk ? "MatGroup 签名未找到" : "机器码校验未过") + "\n");
      }
    } else {
      logLine(std::string("自动推导失败：签名命中最多 ") +
              std::to_string(autoBest) + "/6 落在同一个 so\n");
    }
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
  // ===== 空间感知：给 Tessellator::vertex 装一层 detour =====
  // 目的：拿到游戏渲染世界的顶点流，统计玩家周围几何的远近分布。
  // 风险控制：hook 失败就什么都不做，探针保持关闭，混响退回固定封闭度，
  // 不影响任何现有功能。
  if (hookFn != nullptr && gTessVertex != nullptr) {
    void *orig = nullptr;
    const int hr = hookFn(reinterpret_cast<void *>(gTessVertex),
                          reinterpret_cast<void *>(&tessVertexDetour), &orig,
                          200); // 200 = HookPriority::Normal
    if (hr == 0 && orig != nullptr) {
      gTessVertexOrig = reinterpret_cast<TessVertexFn>(orig);
      gProbeOn.store(true, std::memory_order_relaxed);
      logLine("空间探针: 顶点流 hook 已装\n");
    } else {
      logLine("空间探针: hook 失败 code=" + std::to_string(hr) + "\n");
    }
  } else {
    logLine("空间探针: 缺少 hook 接口，跳过\n");
  }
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
  // 一次性诊断：确认 2D 侧到底有没有把文本送过来。
  // 只记前 8 次变化，避免刷屏（这句话每帧都可能被调用）。
  static std::atomic<int> sTextDiag{0};
  if (sTextDiag.fetch_add(1, std::memory_order_relaxed) < 8) {
    logLine(std::string("3D文本: ") + (text.empty() ? "清空" : "新句") +
            " 长度=" + std::to_string(text.size()) +
            " 起点=" + std::to_string(lineStartMs) +
            " 终点=" + std::to_string(lineEndMs) + "\n");
  }
}

void setMeshLine(const std::string &text) { setWorldTextTimed(text, 0, 0); }

void setWorldAdaptive(bool on) {
  // 保留旧接口：开就是 40% 强度，够看出效果又不太夸张。
  gAdaptive.store(on ? 0.4f : 0.0f, std::memory_order_relaxed);
}

void setWorldFollow(bool on) {
  gFollow.store(on, std::memory_order_relaxed);
}
void setWorldFollowV(bool on) {
  // 兼容旧配置：上下跟随已并入「3D歌词跟随玩家」本体。
  // 旧版存过 worldFollowV=1 的玩家，只要开着跟随就已经是纵向也跟，
  // 这里不需要再做任何事。
  (void)on;
}
void setWorldKeepInView(bool on) {
  gKeepInView.store(on, std::memory_order_relaxed);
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

// 屏幕圆环范围。半径单位 = 屏幕短边的一半，1.0 = 内切上下边。
void setWorldRing(float inner, float outer) {
  std::lock_guard<std::mutex> lock(gLayoutMutex);
  float a = inner;
  float b = outer;
  if (!(a >= 0.0f) || a > 8.0f) {
    a = 0.15f;
  }
  if (!(b >= 0.0f) || b > 8.0f) {
    b = 1.30f;
  }
  if (b < a) {
    const float t = a;
    a = b;
    b = t;
  }
  gLayout.ringInner = a;
  gLayout.ringOuter = b;
  gRingInner.store(a, std::memory_order_relaxed);
  gRingOuter.store(b, std::memory_order_relaxed);
}

void setMeshEnabled(bool enabled) { gEnabled.store(enabled); }

// HudUi 每帧送来当前歌词
void setWorldText(const std::string &text) { setMeshLine(text); }

void setWorldWordPop(bool on) {
  gWordPop.store(on, std::memory_order_relaxed);
}
void setWorldPopPreset(int v) {
  gPopPreset.store(std::max(0, std::min(2, v)), std::memory_order_relaxed);
}
void setWorldExitPreset(int v) {
  gExitPreset.store(std::max(0, std::min(4, v)), std::memory_order_relaxed);
}
void setWorldScheme(int v) {
  gScheme.store(v == 1 ? 1 : 0, std::memory_order_relaxed);
}

void setWorldGlow(bool on) {
  gGlow.store(on, std::memory_order_relaxed);
}
void setWorldGlowStrength(float s) {
  if (s < 0.0f) s = 0.0f;
  if (s > 1.0f) s = 1.0f;
  gGlowStrength.store(s, std::memory_order_relaxed);
}

void setWorldColor(unsigned int argb) {
  gTextColor.store(argb | 0xFF000000u, std::memory_order_relaxed);
}
void setWorldGroundGlow(bool on) {
  gGroundGlow.store(on, std::memory_order_relaxed);
}

void setWorldWiggle(bool on) {
  gWiggle.store(on, std::memory_order_relaxed);
}

void setWorldViewFollow(bool on) {
  gViewFollow.store(on, std::memory_order_relaxed);
}

void setWorldInertia(bool on) {
  gInertia.store(on, std::memory_order_relaxed);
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

// 最后一次「确认在世界内渲染」的时刻，0 表示从未渲染过世界。
long long lastWorldRenderMs() {
  return gLastWorldRenderMs.load(std::memory_order_relaxed);
}

// 自适应强度 0..1。0 等于关闭。
void setWorldAdaptiveStrength(float v) {
  gAdaptive.store(std::min(1.0f, std::max(0.0f, v)),
                  std::memory_order_relaxed);
}

void setWorldScreenSize(int width, int height) {
  if (width > 0 && height > 0) {
    gScreenW.store(width, std::memory_order_relaxed);
    gScreenH.store(height, std::memory_order_relaxed);
  }
}

// 方向锁定开关。
void setWorldFaceLock(bool on) {
  if (gFaceLock.load(std::memory_order_relaxed) == on) {
    return;
  }
  gFaceLock.store(on, std::memory_order_relaxed);
}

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

// 世界是否仍在渲染（与 3D 歌词开关无关）。用于自动播放/离开世界续播。
bool worldPresent() {
  const long long last = gLastWorldRenderMs.load(std::memory_order_relaxed);
  return last > 0 && (nowMs() - last) < 1000;
}

void setGameTickCallback(void (*cb)()) { gGameTickCb = cb; }

void setWorldFontMode(int mode, const std::string &userFile) {
  FontMode m = FontMode::Builtin;
  if (mode == 2) m = FontMode::System;
  else if (mode == 3) m = FontMode::User;
  musicmod::setFontSelection(m, userFile);
  gFontRequestSeq.fetch_add(1, std::memory_order_relaxed);
}

} // namespace musicmod
