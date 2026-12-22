#include "HudUi.hpp"
#include "FontPick.hpp"
#include "WorldDraw.hpp"
#include "WorldMesh.hpp"
#include "qrcodegen.hpp"

#include <android/log.h>
#include <filesystem>
#include <fstream>
#include <algorithm>
#include <dlfcn.h>

#include <chrono>
#include <ctime>
#include <cmath>
#include <cctype>
#include <cstdint>
#include <cstdio>
#include <cstdarg>
#include <sys/stat.h>
#include <fcntl.h>
#include <unistd.h>
#include <fstream>
#include <span>
#include <thread>
#include <string_view>
#include <vector>

#include "AudioEngine.hpp"
#include "pl/Input.hpp"
#include "pl/ModMenu.hpp"

// 宿主提供的暂停菜单状态；弱符号，宿主未导出时自动为空。
namespace pl {
namespace runtime {
bool IsPauseMenuOpen() __attribute__((weak));
}
}

namespace musicmod {
namespace {

constexpr const char *kTag = "MusicMod";
constexpr const char *kModuleId = "musicmod.hud";
constexpr const char *kCoverId = "musicmod.cover";
constexpr const char *kQrId = "musicmod.qr";
// 右上角圆形头像的图片 id 前缀，必须与封面分开，否则会互相覆盖。
constexpr const char *kAvatarId = "musicmod.avatar";

using RegisterModuleFn = bool (*)(const pl::modmenu::ModuleInfo &);
using SubmitDrawFn = void (*)(std::string_view,
                              std::span<const pl::modmenu::DrawCommand>);
using UnregisterModuleFn = void (*)(std::string_view);
using RegisterTouchFn = void (*)(pl::input::TouchCallback);
using RegisterImageFn = bool (*)(std::string_view,
                                 std::span<const unsigned char>, int, int);
using GetSurfaceFn = pl::modmenu::HudSurfaceSize (*)();
using RegisterTextFn = void (*)(pl::input::TextInputCallback);
using RegisterKeyFn = void (*)(pl::input::KeyCallback);
using ShowKeyboardFn = void (*)();

// 配色：Material Design 3（Material You）深色 tonal palette。
// 结构与 MD3 一致：surface-dim 打底，surface-container 承载面板，
// surface-container-high / highest 逐级抬升，用色调差表示层次，
// 不靠描边和投影。彩色只出现在 primary（播放键）与 secondary-container
// （选中行 / chip）两处，其余全是中性灰阶。
std::uint32_t kBg = 0xFF14171A;          // surface-dim
std::uint32_t kBgSoft = 0x14FFFFFF;
std::uint32_t kTextMain = 0xFFE2E6EA;    // on-surface
std::uint32_t kTextDim = 0xFFA8B0B8;     // on-surface-variant
std::uint32_t kAccent = 0xFF8FD3E8;      // primary（薄荷青）
std::uint32_t kAccentDeep = 0xFF4C7A88;
std::uint32_t kSecondary = 0xFFA8B0B8;
std::uint32_t kTrack = 0xFF313539;       // surface-container-highest
std::uint32_t kGlassTop = 0x10FFFFFF;
std::uint32_t kGlassEdge = 0xFF3A4046;   // outline-variant（弱化）
std::uint32_t kGlassBottom = 0xFF1B1F23;
std::uint32_t kRowActive = 0x552F4F57;
std::uint32_t kRowActiveSolid = 0xFF2F4F57;  // secondary-container
std::uint32_t kPanelBase = 0xFF1B1F23;   // surface-container
std::uint32_t kSheet = 0xFF1B1F23;
std::uint32_t kSheetSoft = 0xFF20242A;
std::uint32_t kFieldBg = 0xFF262A2E;     // surface-container-high
std::uint32_t kFieldActive = 0xFF313539; // surface-container-highest
std::uint32_t kTopBar = 0xFF1B1F23;
std::uint32_t kRaised = 0xFF262A2E;
std::uint32_t kLine = 0xFF33383E;
bool gNightMode = true;

void applyTheme(bool night) {
  gNightMode = night;
  if (night) {
    // 夜间：MD3 dark tonal palette。
    kBg = 0xFF14171A;
    kBgSoft = 0x14FFFFFF;
    kTextMain = 0xFFE2E6EA;
    kTextDim = 0xFFA8B0B8;
    kAccent = 0xFF8FD3E8;
    kAccentDeep = 0xFF4C7A88;
    kSecondary = 0xFFA8B0B8;
    kTrack = 0xFF313539;
    kGlassTop = 0x10FFFFFF;
    kGlassEdge = 0xFF3A4046;
    kGlassBottom = 0xFF1B1F23;
    kRowActive = 0x552F4F57;
    kRowActiveSolid = 0xFF2F4F57;
    kPanelBase = 0xFF1B1F23;
    kSheet = 0xFF1B1F23;
    kSheetSoft = 0xFF20242A;
    kFieldBg = 0xFF262A2E;
    kFieldActive = 0xFF313539;
    kTopBar = 0xFF1B1F23;
    kRaised = 0xFF262A2E;
    kLine = 0xFF33383E;
  } else {
    // 日间：MD3 light tonal palette，primary 压深保证对比度。
    kBg = 0xFFF7F9FC;
    kBgSoft = 0x14000000;
    kTextMain = 0xFF1A1C1E;
    kTextDim = 0xFF44474A;
    kAccent = 0xFF00667D;
    kAccentDeep = 0xFF004E5E;
    kSecondary = 0xFF44474A;
    kTrack = 0xFFDCE1E7;
    kGlassTop = 0x40FFFFFF;
    kGlassEdge = 0xFFC4CAD0;
    kGlassBottom = 0xFFEDF1F6;
    kRowActive = 0x3300667D;
    kRowActiveSolid = 0xFFCCE8EF;
    kPanelBase = 0xFFEDF1F6;
    kSheet = 0xFFEDF1F6;
    kSheetSoft = 0xFFE3E8EF;
    kFieldBg = 0xFFE3E8EF;
    kFieldActive = 0xFFFFFFFF;
    kTopBar = 0xFFEDF1F6;
    kRaised = 0xFFE3E8EF;
    kLine = 0xFFC4CAD0;
  }
}

// 取当前小时（本地时间）。宿主无游戏内时间接口，只能先按系统时间。
int currentHour() {
  const auto now = std::chrono::system_clock::now();
  const std::time_t t = std::chrono::system_clock::to_time_t(now);
  std::tm tm{};
#if defined(_WIN32)
  localtime_s(&tm, &t);
#else
  localtime_r(&t, &tm);
#endif
  return tm.tm_hour;
}

bool isNightHour(int hour) { return hour >= 18 || hour < 6; }
// LumaUI 的动效统一是 0.2s ease。
constexpr long long kAnimMs = 200;
// 圆角半径：MD3 尺度。按钮 18、卡片 24、面板容器 28。
constexpr float kRadiusBtn = 18.0f;
constexpr float kRadiusCard = 24.0f;
constexpr float kRadiusPanel = 28.0f;
// 大面板右侧信息列宽（A 骨架镜像）。改这一个数，列表宽与按钮中心全体跟随。
constexpr float kExpRightW = 720.0f;
// 宿主文字命令的 y 是基线而不是顶部，按字号比例下移补偿。
constexpr float kTextBaselineRatio = 0.7f;
std::size_t utf8CharCount(const std::string &text) {
  std::size_t count = 0;
  for (std::size_t i = 0; i < text.size();) {
    const unsigned char lead = static_cast<unsigned char>(text[i]);
    std::size_t len = 1;
    if ((lead & 0xE0) == 0xC0) {
      len = 2;
    } else if ((lead & 0xF0) == 0xE0) {
      len = 3;
    } else if ((lead & 0xF8) == 0xF0) {
      len = 4;
    }
    i += len;
    ++count;
  }
  return count;
}

std::uint32_t blendColor(std::uint32_t from, std::uint32_t to, float t) {
  t = std::min(1.0f, std::max(0.0f, t));
  const auto channel = [t](std::uint32_t a, std::uint32_t b) {
    return static_cast<std::uint32_t>(a + (b - a) * t);
  };
  const std::uint32_t a = channel((from >> 24) & 0xFF, (to >> 24) & 0xFF);
  const std::uint32_t r = channel((from >> 16) & 0xFF, (to >> 16) & 0xFF);
  const std::uint32_t g = channel((from >> 8) & 0xFF, (to >> 8) & 0xFF);
  const std::uint32_t b = channel(from & 0xFF, to & 0xFF);
  return (a << 24) | (r << 16) | (g << 8) | b;
}
// 注册成功中文字体后，所有文字都指定该字体，避免生僻字变方块。
bool gUseCjkFont = false;

void *openPreloader() {
  void *handle = dlopen("libpreloader.so", RTLD_NOW | RTLD_NOLOAD);
  if (handle != nullptr) {
    return handle;
  }
  return dlopen("libpreloader.so", RTLD_NOW);
}

// 绝对时间（毫秒）。steady_clock 会随重启归零，不能用来跨进程比较文件新旧。
long long wallMs() {
  return static_cast<long long>(
      std::chrono::duration_cast<std::chrono::milliseconds>(
          std::chrono::system_clock::now().time_since_epoch())
          .count());
}
long long nowMs() {
  return std::chrono::duration_cast<std::chrono::milliseconds>(
             std::chrono::steady_clock::now().time_since_epoch())
      .count();
}

std::string fmtTime(long long ms) {
  if (ms < 0) {
    ms = 0;
  }
  const long long total = ms / 1000;
  char buffer[16];
  std::snprintf(buffer, sizeof(buffer), "%02lld:%02lld", total / 60, total % 60);
  return std::string(buffer);
}

// 估算一串文字的像素宽度：ASCII 按半个字宽，其余按一个字宽。
float estimateTextWidth(const std::string &text, float size) {
  float width = 0.0f;
  for (std::size_t i = 0; i < text.size();) {
    const unsigned char c = static_cast<unsigned char>(text[i]);
    std::size_t step = 1;
    if ((c & 0x80) == 0) {
      step = 1;
    } else if ((c & 0xE0) == 0xC0) {
      step = 2;
    } else if ((c & 0xF0) == 0xE0) {
      step = 3;
    } else {
      step = 4;
    }
    width += (c < 0x80) ? size * 0.62f : size;
    i += step;
  }
  return width;
}

// 跑马灯：放得下就原样返回；放不下就按 260 毫秒一步左移一个字，
// 滚到末尾停顿一轮再从头开始。
std::string marqueeText(const std::string &text, float width, float size) {
  if (text.empty() || width <= 8.0f) {
    return text;
  }
  // 逐个字符累计宽度，先找出能完整显示的字符数。
  std::vector<std::size_t> starts;
  float used = 0.0f;
  std::size_t cursor = 0;
  while (cursor < text.size()) {
    const unsigned char c = static_cast<unsigned char>(text[cursor]);
    std::size_t step = 1;
    if ((c & 0x80) == 0) {
      step = 1;
    } else if ((c & 0xE0) == 0xC0) {
      step = 2;
    } else if ((c & 0xF0) == 0xE0) {
      step = 3;
    } else {
      step = 4;
    }
    const float cw = (c < 0x80) ? size * 0.62f : size;
    if (used + cw > width) {
      break;
    }
    used += cw;
    starts.push_back(cursor);
    cursor += step;
  }
  // 整串都放得下，原样返回。
  if (cursor >= text.size()) {
    return text;
  }
  if (starts.empty()) {
    return text;
  }
  const std::size_t visible = starts.size();
  const std::size_t total = starts.size() + 1;
  const long long cycle = static_cast<long long>(total) + 3;
  const std::size_t start = static_cast<std::size_t>((nowMs() / 260) % cycle);
  if (start >= visible) {
    return text.substr(0, starts[visible - 1] + 1) + "…";
  }
  const std::size_t from = starts[start];
  const std::size_t endChar = start + visible;
  const std::size_t to = (endChar < starts.size()) ? starts[endChar] : text.size();
  return text.substr(from, to - from) + "…";
}


using Cmd = pl::modmenu::DrawCommand;
using Out = std::vector<Cmd>;

// ---- 临时探针：定位一个位置固定、来源不明的方形框 ----
// 只统计面积很大的矩形，最多打 240 行就自动停，不会长期刷日志。
// 定位完成后整段删除。
const char *gDbgSec = "pre";
int gDbgLeft = 240;

void rect(Out &out, float x, float y, float w, float h, std::uint32_t color) {
  if (gDbgLeft > 0 && w > 280.0f && h > 280.0f) {
    --gDbgLeft;
    __android_log_print(ANDROID_LOG_INFO, "MusicMod",
                        "大矩形 [%s] %.0f,%.0f %.0fx%.0f", gDbgSec, x, y, w,
                        h);
  }
  Cmd c;
  c.type = pl::modmenu::DrawCommandType::RectFilled;
  c.x = x;
  c.y = y;
  c.w = w;
  c.h = h;
  c.color = color;
  out.push_back(std::move(c));
}
// 圆角矩形：中间一块整矩形，左右两条竖矩形，四角各一个实心圆。
// 宿主没有圆角与裁剪能力，只能用图元拼。
// 前置声明：roundRect 用 circleFill 画圆角，但它在文件后面才定义。
void circleFill(Out &out, float cx, float cy, float d, std::uint32_t color);

void circleFill(Out &out, float cx, float cy, float d, std::uint32_t color);

void roundRect(Out &out, float x, float y, float w, float h, float r,
               std::uint32_t color) {
  // 宿主 RectFilled 原生支持圆角：把半径填进第三个浮点字段 x3 即可。
  // preloader 的 bridge 每条指令打包 x/y/w/h/x3/y3 六个浮点，
  // 由 Java 侧渲染成带抗锯齿的圆角矩形。
  //
  // 之前一直不知道这个字段，用「三块矩形 + 四个实心圆」硬拼圆角，
  // 拼接处必然出现接缝、深浅不一、角上台阶——这就是长期看到的「色差」。
  // 现在一条指令搞定，没有接缝。
  if (w <= 0.0f || h <= 0.0f) {
    return;
  }
  const float maxR = std::min(w, h) * 0.5f;
  if (r < 0.0f) {
    r = 0.0f;
  }
  if (r > maxR) {
    r = maxR;
  }
  Cmd c;
  c.type = pl::modmenu::DrawCommandType::RectFilled;
  c.x = x;
  c.y = y;
  c.w = w;
  c.h = h;
  c.x3 = r;
  c.color = color;
  out.push_back(std::move(c));
}
// 面板：LeviMemEditor 风格的实色卡片。
// 不用阴影和玻璃高光，改用「实色底 + 1px 外边框 + 4px 小圆角」分层。
// 保留 alpha 参数：宿主支持透明时仍可透出游戏画面。
void glassPanel(Out &out, float x, float y, float w, float h,
                float alpha = 0.85f, float overrideAlpha = -1.0f) {
  // 面板 = 一条圆角填充 + 顶部 1px 高光，不画描边。
  //
  // 为什么不做描边：宿主图元只有实心矩形和实心圆，画不出「环」。
  // 半透明面板想要一圈闭合边框，只能用四条细矩形去拼，
  // 而矩形拼不出圆角处的弧 —— 四个角要么留空（看起来边框断开），
  // 要么出现台阶和深浅不一（看起来色差）。
  // 同宿主的 LeviMusic 模组也是这个做法：填充 + 顶部高光，没有边框。
  const float r = (h <= 72.0f) ? 12.0f : (h <= 240.0f ? 18.0f : 22.0f);
  // 大面板也跟着「面板透明度」走，但设下限：宿主加不了文字描边，
  // 太透时字会糊在亮色场景里看不清。
  // 三形态各自独立：单行条、中面板的透明度由调用方通过 overrideAlpha 传入，
  // 大面板直接用 alpha 并保留可读性下限。传 -1 表示未单独设置、回落默认。
  float effAlpha = (overrideAlpha >= 0.0f) ? overrideAlpha : alpha;
  // 同理：大面板原来卡 0.35，滑块的 10%~35% 区间全部失效。
  constexpr float kBigPanelMinAlpha = 0.10f;
  if (h > 240.0f && effAlpha < kBigPanelMinAlpha) {
    effAlpha = kBigPanelMinAlpha;
  }
  // 单行条也要有下限。原来只有大面板有保护，单行条拖到 30% 就
  // 几乎看不见，玩家会以为「模组没了」。
  constexpr float kBarMinAlpha = 0.55f;
  if (h <= 90.0f && effAlpha < kBarMinAlpha) {
    effAlpha = kBarMinAlpha;
  }
  const std::uint32_t a = static_cast<std::uint32_t>(
      std::min(1.0f, std::max(0.05f, effAlpha)) * 255.0f);
  roundRect(out, x, y, w, h, r, (a << 24) | (kPanelBase & 0x00FFFFFFu));
  // 顶部高光：一条比面板略亮的细线，给出「浮在画面上」的边界感。
  // 只画直边段，圆角处不出头（圆角本身由圆角填充体现）。
  const std::uint32_t hlA =
      static_cast<std::uint32_t>(static_cast<float>(a) * 0.30f);
  if (hlA > 0) {
    rect(out, x + r, y + 1.0f, std::max(0.0f, w - r * 2.0f), 1.0f,
         (hlA << 24) | 0x00FFFFFFu);
  }
}
void glassBall(Out &out, float x, float y, float w, float h) {
  const auto circle = [&out](float cx, float cy, float d, std::uint32_t color) {
    Cmd c;
    c.type = pl::modmenu::DrawCommandType::CircleFilled;
    c.x = cx - d * 0.5f;
    c.y = cy - d * 0.5f;
    c.w = d;
    c.h = d;
    c.color = color;
    out.push_back(std::move(c));
  };
  const float cx = x + w * 0.5f;
  const float cy = y + h * 0.5f;
  const float d = std::min(w, h);
  // 五层：暗边、玻璃体、内部渐亮、主高光、次高光。
  circle(cx, cy, d, 0xFF080C11);
  circle(cx, cy, d - 4.0f, 0xFF1B2A33);
  circle(cx, cy - d * 0.06f, d * 0.72f, 0xFF24343F);
  circle(cx - d * 0.15f, cy - d * 0.18f, d * 0.36f, 0x22FFFFFF);
  circle(cx + d * 0.16f, cy + d * 0.2f, d * 0.22f, 0x12000000);
}

// ───────── 界面英文翻译层 ─────────
// 不改各处调用点：只在文本出口做词组替换。
// 顺序必须长串在前、短串在后（"打开"要在"开"之前），
// 否则短串先命中会把长串拆碎。
std::atomic<bool> gUiEnglish{false};

std::string translateUi(const std::string &zh) {
  if (zh.empty()) {
    return zh;
  }
  struct KV {
    const char *zh;
    const char *en;
  };
  static const KV kDict[] = {
      {"拖动滑块立刻生效，松手自动保存", "Drag to apply instantly, auto-saved on release"},
      {"只跟距离不跟朝向：走远也保持同样远近，转头字不转过来",
       "Follows distance only: same distance while walking, text does not turn with you"},
      {"开启后单行条直接展开为大面板，不再经过中面板",
       "Skips the mini panel and expands straight to the large panel"},
      {"两个字的时间太近就一起蹦出来，不再一个字一个字闪",
       "Words closer than 120ms pop together instead of flickering one by one"},
      {"唱到哪个词才出现哪个词，位置不重排",
       "Each word appears when sung, positions never shift"},
      {"每个字小幅随机位移，看着更活", "Small random offset per word for a livelier look"},
      {"字出现时先放大再收回，有弹性", "Words pop in slightly scaled then settle"},
      {"退出后需要重新扫码登录，听歌记录不会删除。",
       "You will need to scan the QR code again. Listening history is kept."},
      {"关闭后不再向酷狗同步播放记录", "Stops syncing playback history to Kugou"},
      {"距离、高度、字号、穿墙、恢复默认",
       "Distance, height, size, through-wall, reset"},
      {"按住滑块左右拖动，各自独立保存",
       "Drag each slider independently; values are saved per panel"},
      {"开：不会被方块挡住；关：会被正确遮挡",
       "ON: ignores blocks.  OFF: correctly occluded by blocks"},
      {"手机打开酷狗概念版扫一扫", "Open Kugou Concept and scan the code"},
      {"画在游戏世界里的方块字，跟着视角转",
       "Block text drawn inside the world, follows the camera"},
      {"贴在屏幕上不跟视角，长按可拖着走",
       "Pinned to the screen; long-press to drag"},
      {"3D歌词跟随玩家  开", "3D lyrics follow player  ON"},
      {"3D歌词跟随玩家  关", "3D lyrics follow player  OFF"},
      {"逐词显示3D歌词  开", "Word-by-word 3D lyrics  ON"},
      {"逐词显示3D歌词  关", "Word-by-word 3D lyrics  OFF"},
      {"世界内3D歌词  开", "In-world 3D lyrics  ON"},
      {"世界内3D歌词  关", "In-world 3D lyrics  OFF"},
      {"屏幕悬浮歌词  开", "Screen lyrics  ON"},
      {"屏幕悬浮歌词  关", "Screen lyrics  OFF"},
      {"上传听歌数据  开", "Upload listening data  ON"},
      {"上传听歌数据  关", "Upload listening data  OFF"},
      {"关闭中面板  开", "Mini panel disabled  ON"},
      {"关闭中面板  关", "Mini panel disabled  OFF"},
      {"相邻字合并  开", "Merge adjacent words  ON"},
      {"相邻字合并  关", "Merge adjacent words  OFF"},
      {"弹出特效  开", "Pop effect  ON"},
      {"弹出特效  关", "Pop effect  OFF"},
      {"抖动  开", "Wiggle  ON"},
      {"抖动  关", "Wiggle  OFF"},
      {"穿墙可见  开", "Through walls  ON"},
      {"穿墙可见  关", "Through walls  OFF"},
      {"界面: 模块注册失败", "UI: module registration failed"},
      {"界面: 开始注册模块", "UI: registering module"},
      {"3D歌词已恢复默认", "3D lyrics reset to defaults"},
      {"3D歌词设置已恢复默认", "3D lyric settings reset"},
      {"3D歌词跟随玩家", "3D lyrics follow player"},
      {"逐词显示3D歌词", "Word-by-word 3D lyrics"},
      {"世界内3D歌词", "In-world 3D lyrics"},
      {"屏幕悬浮歌词", "Screen lyrics"},
      {"上传听歌数据", "Upload listening data"},
      {"关闭中面板", "Disable mini panel"},
      {"相邻字合并", "Merge adjacent words"},
      {"弹出特效", "Pop effect"},
      {"3D歌词延迟", "3D lyric delay"},
      {"3D歌词设置", "3D lyric settings"},
      {"3D 歌词设置", "3D lyric settings"},
      {"穿墙可见", "Through walls"},
      {"歌词穿墙可见", "Lyrics visible through walls"},
      {"歌词会被方块遮挡", "Lyrics occluded by blocks"},
      {"打开", "Open"},
      {"正在获取二维码", "Fetching QR code"},
      {"正在刷新二维码", "Refreshing QR code"},
      {"二维码准备中", "Preparing QR code"},
      {"刷新二维码", "Refresh QR code"},
      {"扫码登录", "Scan to log in"},
      {"返回扫码", "Back to QR"},
      {"验证码", "Code"},
      {"发送验证码", "Send code"},
      {"输入验证码", "Enter code"},
      {"输入手机号", "Enter phone number"},
      {"手机号登录", "Phone login"},
      {"手机号", "Phone"},
      {"点击登录入口", "Tap to log in"},
      {"请选择登录方式", "Choose a login method"},
      {"正在搜索", "Searching"},
      {"搜索歌曲", "Search songs"},
      {"输入关键词搜索歌曲", "Type a keyword to search"},
      {"还没有播放中的歌曲", "Nothing playing yet"},
      {"暂无歌词", "No lyrics"},
      {"未在播放", "Not playing"},
      {"播放列表", "Playlist"},
      {"播放模式: ", "Play mode: "},
      {"收藏功能未就绪", "Favorites not ready"},
      {"上传失败", "Upload failed"},
      {"保存失败", "Save failed"},
      {"界面主题", "Theme"},
      {"界面语言", "Language"},
      {"跟随时间", "Follow system"},
      {"浅色", "Light"},
      {"深色", "Dark"},
      {"字体接口不可用", "Font API unavailable"},
      {"软键盘接口未解析到", "Soft keyboard API not found"},
      {"键盘接口不可用", "Keyboard API unavailable"},
      {"没有可用的中文字体文件", "No usable CJK font found"},
      {"多指误触", "Multi-touch rejected"},
      {"冷中, 稍后再发", "Cooling down, try again later"},
      {"冷却中, 稍后再发", "Cooling down, try again later"},
      {"已登录", "Logged in"},
      {"未登录", "Not logged in"},
      {"登录中", "Logging in"},
      {"登录", "Log in"},
      {"账号与设置", "Account & settings"},
      {"退出登录", "Log out"},
      {"确认退出", "Confirm logout"},
      {"确定", "OK"},
      {"取消", "Cancel"},
      {"关闭", "Close"},
      {"返回", "Back"},
      {"收藏", "Favorites"},
      {"推荐", "For you"},
      {"搜索", "Search"},
      {"我的", "Mine"},
      {"红心", "Liked"},
      {"探索", "Explore"},
      {"小众", "Niche"},
      {"歌单", "Playlists"},
      {"歌手", "Artists"},
      {"专辑", "Albums"},
      {"单曲", "Songs"},
      {"曲目", "Tracks"},
      {"排序: 按时间", "Sort: by time"},
      {"排序: 按热度", "Sort: by popularity"},
      {"按时间", "By time"},
      {"按热度", "By popularity"},
      {"扮演", "Role"},
      {"封面", "Cover"},
      {"显示歌曲封面", "Show album cover"},
      {"显示进度条", "Show progress bar"},
      {"进入世界后自动播放", "Auto-play on entering world"},
      {"仅暂停页面显示面板", "Show panel only when paused"},
      {"文字大小", "Text size"},
      {"音乐音量", "Music volume"},
      {"音量", "Volume"},
      {"字号", "Font size"},
      {"离准星高度", "Height above crosshair"},
      {"高度", "Height"},
      {"距离", "Distance"},
      {"上下范围", "Vertical range"},
      {"左右范围", "Horizontal range"},
      {"透明度", "Opacity"},
      {"大面板", "Large panel"},
      {"中面板", "Mini panel"},
      {"单行条", "Single bar"},
      {"自适应强度", "Adaptive strength"},
      {"恢复默认", "Reset to defaults"},
      {"拖动滑块立刻生效", "Drag to apply instantly"},
      {"敬请期待", "Coming soon"},
      {"当前音乐源：酷狗概念版", "Source: Kugou Concept"},
      {"酷狗概念版", "Kugou Concept"},
      {"上传听歌数据已开启", "Listening upload enabled"},
      {"上传听歌数据已关闭", "Listening upload disabled"},
      {"已开启3D歌词跟随", "3D follow enabled"},
      {"已关闭3D歌词跟随", "3D follow disabled"},
      {"已开启世界内3D歌词", "In-world 3D lyrics enabled"},
      {"已关闭世界内3D歌词", "In-world 3D lyrics disabled"},
      {"已开启屏幕悬浮歌词", "Screen lyrics enabled"},
      {"已关闭屏幕悬浮歌词", "Screen lyrics disabled"},
      {"已开启逐词显示", "Word-by-word enabled"},
      {"已关闭逐词显示", "Word-by-word disabled"},
      {"已开启相邻字合并", "Merge enabled"},
      {"已关闭相邻字合并", "Merge disabled"},
      {"已开启弹出特效", "Pop effect enabled"},
      {"已关闭弹出特效", "Pop effect disabled"},
      {"已开启抖动", "Wiggle enabled"},
      {"已关闭抖动", "Wiggle disabled"},
      {"已关闭中面板", "Mini panel disabled"},
      {"已恢复中面板", "Mini panel restored"},
      {"已打开中面板", "Mini panel enabled"},
      {"已清空搜索", "Search cleared"},
      {"已加入下一首播放", "Added to play next"},
      {"还没有歌单", "No playlists yet"},
      {"这个歌单还是空的", "This playlist is empty"},
      {"进入新世界: 界面状态复位", "New world: UI state reset"},
      {"界面: 已注销", "UI: logged out"},
      {"模组没加载", "Mod not loaded"},
      {"啪", "Tap"},
      {"确认", "Confirm"},
      {"曲:", "Album: "},
      {"曲：", "Album: "},
      {"词:", "Lyrics: "},
      {"词：", "Lyrics: "},
      {"主题  ", "Theme  "},
      {"主题 ", "Theme "},
      {"重发 ", "Resend "},
      {"发送中 ", "Sending "},
      {"已发送 ", "Sent "},
      {"验证码 ", "Code "},
      {"手机号 ", "Phone "},
      {"正在搜索 ", "Searching "},
  };
  std::string out = zh;
  for (const auto &kv : kDict) {
    const std::string from(kv.zh);
    std::size_t pos = 0;
    while ((pos = out.find(from, pos)) != std::string::npos) {
      out.replace(pos, from.size(), kv.en);
      pos += std::strlen(kv.en);
    }
  }
  return out;
}

void text(Out &out, float x, float y, float size, std::uint32_t color,
          const std::string &value) {
  if (value.empty()) {
    return;
  }
  Cmd c;
  c.type = pl::modmenu::DrawCommandType::Text;
  c.x = x;
  c.y = y + size * kTextBaselineRatio;
  c.size = size;
  c.color = color;
  c.text = gUiEnglish.load(std::memory_order_relaxed) ? translateUi(value)
                                                     : value;
  if (gUseCjkFont) {
    c.fontId = "musicmod.cjk";
  }
  out.push_back(std::move(c));
}

// 像素级平滑滚动：逐字判断是否落在可视区内，区外字符不画，
// 这样既能按像素连续位移，也不会溢出窗口。
void smoothMarquee(Out &out, float x, float y, float size, float width,
                   const std::string &value, std::uint32_t color,
                   std::uint32_t, long long nowMs) {
  if (value.empty() || width <= 8.0f) {
    return;
  }
  const float textW = estimateTextWidth(value, size);
  if (textW <= width) {
    text(out, x, y, size, color, value);
    return;
  }
  const float gap = width * 0.35f;
  const float span = textW + gap;
  const float offset = std::fmod((nowMs % 100000) * 0.045f, span);
  for (int copy = 0; copy < 2; ++copy) {
    float cursor = (copy == 0) ? -offset : (span - offset);
    std::size_t i = 0;
    while (i < value.size()) {
      const unsigned char c = static_cast<unsigned char>(value[i]);
      std::size_t step = 1;
      if ((c & 0x80) == 0) {
        step = 1;
      } else if ((c & 0xE0) == 0xC0) {
        step = 2;
      } else if ((c & 0xF0) == 0xE0) {
        step = 3;
      } else {
        step = 4;
      }
      const float cw = (c < 0x80) ? size * 0.62f : size;
      if (cursor >= 0.0f && cursor + cw <= width) {
        text(out, x + cursor, y, size, color, value.substr(i, step));
      }
      cursor += cw;
      i += step;
    }
  }
}

// 单命令跑马灯：整串文字只压一条绘制命令，超宽时按字符窗口滚动。
// 旧实现把每个字拆成独立命令，列表一屏就产生两三百条，渲染线程扛不住。
namespace {
// 跑马灯诊断输出。logcat 被 Operit 占满，抓不到游戏日志，
// 只能自己写文件。每次启动重写，不会无限增长。
FILE *gMarqueeLog = nullptr;
long long gMarqueeLogAt = 0;
// 触摸诊断：面板内按下但没命中任何控件时，光看画面无法判断是坐标错位
// 还是热区写错。这里把落点和面板几何一起落盘。
FILE *gTouchLog = nullptr;
long long gTouchLogAt = 0;
// 临时调试：画出跑马灯窗口边界，用来核对文字是否真的收在窗口里。
constexpr bool gMarqueeDebug = false;
}  // namespace

void marqueeFit(Out &out, float x, float y, float size, float width,
                std::string value, std::uint32_t color,
                long long phaseMs, float guard = 1.25f,
                bool perGlyph = true) {
  // 按值接收：下面要原地清洗，改引用就得改所有调用点。
  // 歌单名里会带换行（QQ 音乐的多行标题，如 "夜店蹦迪日记》\n《在逃…"），
  // 宿主 text 遇到 \n 会真的换行，把第二行画到下一行的数量文字上，
  // 看起来就是"名字被劈成两半、压住了首数"。统一替换成空格。
  for (char &c : value) {
    if (c == '\n' || c == '\r' || c == '\t') {
      c = ' ';
    }
  }
  // perGlyph 默认 true：列表行以前走「整字符对齐窗口」的旧写法，
  // 每滚过一个字整段起点被拉回左缘，看起来就是整段在往返。
  // 放得下的时候逐字分支内部仍走整段一条命令，命令数不会变多。
  if (value.empty() || width <= 8.0f) {
    return;
  }
  (void)guard;
  // 字宽估算取实测区间：半角约 0.80~0.85×字号，全角约 1.30~1.42×字号。
  // 之前为了防溢出抬到 1.00/2.00，判定「装不下」就提前收笔，
  // 画面只填了窗口六成 —— 就是用户说的「不占满可用空间」。
  // 现在只有 drawSeg 一个绘制出口，结构上不会整串画出去，
  // 系数可以回到实测值，靠右边界余量兜住误差。
  // 逐字定位时这个系数就是字距，取实测值：半角 0.88、全角 1.42。
  // 估小了相邻字会叠在一起，估大了字会散开。
  auto glyphAdvance = [size](unsigned char c) -> float {
    // 必须与 estimateTextWidth() 用同一套系数（半角 0.62 / 全角 1.00）。
    // 原来这里写 0.88 / 1.42，比判定用的值大了 42%，
    // 而逐字绘制每个字的位置完全由这个步进决定 ——
    // 步进偏大就直接表现为「每个字母之间空出一大块」。
    return (c < 0x80) ? size * 0.62f : size * 1.00f;
  };
  // 记录每个字符的字节起点与估算像素起点。
  std::vector<std::size_t> offsets;
  std::vector<float> pixels;
  float cursor = 0.0f;
  for (std::size_t i = 0; i < value.size();) {
    const unsigned char c = static_cast<unsigned char>(value[i]);
    std::size_t step = 1;
    if ((c & 0xE0) == 0xC0) {
      step = 2;
    } else if ((c & 0xF0) == 0xE0) {
      step = 3;
    } else if ((c & 0xF8) == 0xF0) {
      step = 4;
    }
    offsets.push_back(i);
    pixels.push_back(cursor);
    cursor += glyphAdvance(c);
    i += step;
  }
  if (pixels.empty()) {
    return;
  }
  const float textW = cursor;

  // 唯一的绘制出口：起点可以落在窗口左侧之外（负数），
  // 只把「落在 [0, width] 内」的那一段字符发出去。
  // 原来有一条「放得下就整串 text()」的快路径，而 text() 没有右边界，
  // 一旦估算比真实字宽小，整串就直接盖到按钮上。现在这条路没有了。
  auto drawSeg = [&](float sx) {
    if (sx >= width) {
      return;
    }
    std::size_t a = 0;
    while (a + 1 < pixels.size() && sx + pixels[a + 1] <= 0.0f) {
      ++a;
    }
    // 右边界留 6px：估算和真实字宽总有误差，
    // 宁可最后半个字不画，也不让它探到按钮上。
    const float limit = std::max(8.0f, width - 6.0f);
    std::size_t b = a;
    while (b < pixels.size() && sx + pixels[b] < limit) {
      ++b;
    }
    if (b <= a) {
      return;
    }
    const std::size_t bb = offsets[a];
    const std::size_t eb = (b < offsets.size()) ? offsets[b] : value.size();
    if (eb > bb) {
      text(out, x + sx + pixels[a], y, size, color, value.substr(bb, eb - bb));
    }
  };

  // ---- 逐字定位（标题用） ----
  // 每个字单独一条 text 命令，位置由连续位移决定。
  // 只有「完整落在窗口里」的字才画：左边缘整字进入、右边缘整字退出，
  // 不做半个字的裁切，所以不会出现「文字从中间冒出来」。
  constexpr float kLeftPad = 6.0f;
  const float rightLimit = std::max(kLeftPad + 16.0f, width - 6.0f);
  if (perGlyph) {
    if (textW + kLeftPad <= rightLimit) {
      // 放得下：整段画一次，字距按宿主的排版来，和以前一致。
      text(out, x + kLeftPad, y, size, color, value);
      return;
    }
    auto drawGlyphs = [&](float sx) {
      for (std::size_t i = 0; i < pixels.size(); ++i) {
        const float gx = sx + pixels[i];
        const float gw = (i + 1 < pixels.size())
                             ? (pixels[i + 1] - pixels[i])
                             : size * 1.00f;
        if (gx < kLeftPad || gx + gw > rightLimit) {
          continue;
        }
        const std::size_t b = offsets[i];
        const std::size_t e =
            (i + 1 < offsets.size()) ? offsets[i + 1] : value.size();
        if (e > b) {
          text(out, x + gx, y, size, color, value.substr(b, e - b));
        }
      }
    };
    constexpr float kSpeed = 0.14f;
    // 首尾间隔：原来是 1.2 字宽，滚起来首尾之间空出明显一大段，
  // 看着像"字被切成两截"。压到 0.9 字宽（下限 16px），
  // 既能分辨首尾，又不会空一大块。
  const float gap = std::max(size * 0.9f, 16.0f);
    const float band = textW + gap;
    const float phase = static_cast<float>(phaseMs & 0x7FFFFFFFFFFFFFFFLL);
    const float shift = std::fmod(phase * kSpeed, band);
    drawGlyphs(-shift);
    drawGlyphs(band - shift);
    return;
  }

  const float extra = textW - width;
  if (extra <= 2.0f) {
    // 放得下：静止显示，不滚。
    drawSeg(0.0f);
    return;
  }

  // 无缝循环：文字 + 间隔 组成一条周期带，把带子首尾相接连续左移。
  // 原来滚到末尾是「静止 -> 复位」，视觉上就是直接跳回开头。
  constexpr float kSpeedPxPerMs = 0.12f;
  // 与上面逐字分支保持一致：0.9 字宽（下限 16px）。
  // 上一轮的替换只命中了第一处（rep 里写死 replace(...,1)），
  // 这里是漏改的第二处，补上，两段滚动节奏才一致。
  const float gap = std::max(size * 0.9f, 16.0f);
  const float band = textW + gap;
  const float phase = static_cast<float>(phaseMs & 0x7FFFFFFFFFFFFFFFLL);
  const float shift = std::fmod(phase * kSpeedPxPerMs, band);
  drawSeg(-shift);          // 本轮
  drawSeg(band - shift);    // 下一轮，用于和尾部无缝衔接

  if (gMarqueeDebug && size > 20.0f) {
    // 窗口边界（临时调试用）：看文字是否真的收在这条线里。
    rect(out, x, y - 3.0f, width, 1.0f, 0x80FF3030);
    rect(out, x, y + size + 4.0f, width, 1.0f, 0x80FF3030);
    rect(out, x + width, y - 3.0f, 1.0f, size + 8.0f, 0x80FF3030);
  }
}


void image(Out &out, float x, float y, float w, float h,
           const std::string &id) {
  Cmd c;
  c.type = pl::modmenu::DrawCommandType::Image;
  c.x = x;
  c.y = y;
  c.w = w;
  c.h = h;
  // 颜色当透明度用：不填 0 的话宿主按全透明处理，图片画不出来。
  c.color = 0xFFFFFFFF;
  c.imageId = id;
  out.push_back(std::move(c));
}

// 以下图标全部用矩形堆叠绘制。宿主对 Line 图元不渲染，实测暂停图标可见、
// 播放图标消失，所以一律改成实心矩形与扫描线三角形。
void triFill(Out &out, float ax, float ay, float bx, float by, float cx,
             float cy, std::uint32_t color) {
  constexpr int kRows = 9;
  const float minY = std::min(std::min(ay, by), cy);
  const float maxY = std::max(std::max(ay, by), cy);
  const float span = maxY - minY;
  if (span < 1.0f) {
    return;
  }
  const float xs[3] = {ax, bx, cx};
  const float ys[3] = {ay, by, cy};
  const float step = span / kRows;
  for (int i = 0; i < kRows; ++i) {
    const float y = minY + i * step;
    const float mid = y + step * 0.5f;
    float lo = 1.0e9f;
    float hi = -1.0e9f;
    for (int e = 0; e < 3; ++e) {
      const float x0 = xs[e];
      const float y0 = ys[e];
      const float x1 = xs[(e + 1) % 3];
      const float y1 = ys[(e + 1) % 3];
      const bool crosses = (y0 <= mid && mid <= y1) || (y1 <= mid && mid <= y0);
      if (!crosses) {
        continue;
      }
      float sample = x0;
      if (std::fabs(y1 - y0) > 0.001f) {
        sample = x0 + (mid - y0) * (x1 - x0) / (y1 - y0);
      }
      lo = std::min(lo, sample);
      hi = std::max(hi, sample);
    }
    if (hi > lo) {
      rect(out, lo, y, hi - lo, step + 0.8f, color);
    }
  }
}

// 用一串小方块拼出斜线，宿主的 Line 图元不渲染，只能这样画叉号。
void diag(Out &out, float x1, float y1, float x2, float y2, float thick,
          std::uint32_t color) {
  constexpr int kSteps = 16;
  for (int i = 0; i < kSteps; ++i) {
    const float t = (static_cast<float>(i) + 0.5f) / kSteps;
    const float px = x1 + (x2 - x1) * t;
    const float py = y1 + (y2 - y1) * t;
    rect(out, px - thick * 0.5f, py - thick * 0.5f, thick, thick, color);
  }
}

void glyphClose(Out &out, float cx, float cy, float s, std::uint32_t color) {
  const float h = s * 0.5f;
  diag(out, cx - h, cy - h, cx + h, cy + h, s * 0.14f, color);
  diag(out, cx + h, cy - h, cx - h, cy + h, s * 0.14f, color);
}

void glyphPlay(Out &out, float cx, float cy, float s,
               std::uint32_t color) {
  // 三角形的视觉质心在左侧，整体右移一点看起来才居中。
  triFill(out, cx - s * 0.30f, cy - s * 0.52f, cx + s * 0.52f, cy,
          cx - s * 0.30f, cy + s * 0.52f, color);
}

void glyphPause(Out &out, float cx, float cy, float s,
                std::uint32_t color) {
  // 两条竖杠：宽 0.24s，间距 0.20s，整体高 1.04s。
  // 原来宽只有 0.18s，小尺寸下左右两条细得几乎看不见。
  const float barW = s * 0.24f;
  const float gap = s * 0.20f;
  rect(out, cx - gap - barW, cy - s * 0.52f, barW, s * 1.04f, color);
  rect(out, cx + gap, cy - s * 0.52f, barW, s * 1.04f, color);
}

void glyphPrev(Out &out, float cx, float cy, float s,
               std::uint32_t color) {
  // 左侧竖杠 + 左向三角。
  const float barW = s * 0.22f;
  rect(out, cx - s * 0.50f, cy - s * 0.52f, barW, s * 1.04f, color);
  triFill(out, cx + s * 0.44f, cy - s * 0.52f, cx - s * 0.26f, cy,
          cx + s * 0.44f, cy + s * 0.52f, color);
}

void circleFill(Out &out, float cx, float cy, float d,
                std::uint32_t color) {
  // 宿主 CircleFilled 的语义是【x/y 为圆心，size 为半径】。
  // 依据：同宿主的 LeviMusic 模组就是这么用的（disc() 里 c.size = radius）。
  // 以前我们按「左上角 + 宽高」传，导致整圈偏移半个直径。
  // w/h 一并填上，兼容把 w/h 当直径的旧渲染路径。
  Cmd c;
  c.type = pl::modmenu::DrawCommandType::CircleFilled;
  c.x = cx;
  c.y = cy;
  c.w = d;
  c.h = d;
  c.size = d * 0.5f;
  c.color = color;
  out.push_back(c);
}

// 玻璃圆按钮：落影、上亮下暗的球面、左上高光。
// 五个副本足以看出厚度，命令数也可控，不会拖垮帧率。
void glassCircle(Out &out, float cx, float cy, float d, bool primary) {
  const std::uint32_t bodyTop = primary ? 0xFF2E5A54 : 0xFF1E2B33;
  const std::uint32_t bodyLow = primary ? 0xFF22443F : 0xFF161F26;
  circleFill(out, cx, cy + d * 0.05f, d + 6.0f, 0x33000000);
  circleFill(out, cx, cy, d, bodyTop);
  circleFill(out, cx, cy + d * 0.12f, d * 0.86f, bodyLow);
  circleFill(out, cx - d * 0.17f, cy - d * 0.2f, d * 0.34f, 0x24FFFFFF);
  if (primary) {
    circleFill(out, cx, cy - d * 0.34f, d * 0.5f, 0x14FFFFFF);
  }
}

void glyphNext(Out &out, float cx, float cy, float s,
               std::uint32_t color) {
  // 右向三角 + 右侧竖杠。
  const float barW = s * 0.22f;
  rect(out, cx + s * 0.50f - barW, cy - s * 0.52f, barW, s * 1.04f, color);
  triFill(out, cx - s * 0.44f, cy - s * 0.52f, cx + s * 0.26f, cy,
          cx - s * 0.44f, cy + s * 0.52f, color);
}

void glyphExpand(Out &out, float cx, float cy, float s, std::uint32_t color) {
  const float t = std::max(2.0f, s * 0.12f);
  const float h = s * 0.5f;
  const float arm = s * 0.36f;
  // 左上
  rect(out, cx - h, cy - h, arm, t, color);
  rect(out, cx - h, cy - h, t, arm, color);
  // 右上
  rect(out, cx + h - arm, cy - h, arm, t, color);
  rect(out, cx + h - t, cy - h, t, arm, color);
  // 左下
  rect(out, cx - h, cy + h - t, arm, t, color);
  rect(out, cx - h, cy + h - arm, t, arm, color);
  // 右下
  rect(out, cx + h - arm, cy + h - t, arm, t, color);
  rect(out, cx + h - t, cy + h - arm, t, arm, color);
}

void glyphCollapse(Out &out, float cx, float cy, float s, std::uint32_t color) {
  const float t = std::max(2.0f, s * 0.12f);
  const float h = s * 0.5f;
  const float arm = s * 0.36f;
  rect(out, cx - h + arm, cy - h, t, arm, color);
  rect(out, cx - h + arm, cy - h + arm - t, arm - t, t, color);
  rect(out, cx + h - arm - t, cy - h, t, arm, color);
  rect(out, cx + h - arm, cy - h + arm - t, arm - t, t, color);
  rect(out, cx - h + arm, cy + h - arm, t, arm, color);
  rect(out, cx - h + arm, cy + h - arm, arm - t, t, color);
  rect(out, cx + h - arm - t, cy + h - arm, t, arm, color);
  rect(out, cx + h - arm, cy + h - arm, arm - t, t, color);
}

// ═══════════════════ 图标贴图 ═══════════════════
// 宿主的图元只有实心矩形、实心圆、实心三角形，拼斜线和弧必定出锯齿：
// 三角是逐行扫描矩形堆的，边上有台阶；两条竖线之间的缝也压不干净。
// 所以三大按键改成「CPU 生成抗锯齿位图 → registerImage 注册 → Image 整块贴」。
// 路由不依赖外部 png 文件，图在内存里画，随模组一起走。
enum IconKind { kIconPrev = 0, kIconPlay = 1, kIconPause = 2, kIconNext = 3 };

const char *const kIconNames[4] = {"prev", "play", "pause", "next"};
std::string gIconIds[4];
bool gIconsReady = false;

// 归一化坐标下的形状判定：u/v 都在 0..1。
bool iconHit(int kind, float u, float v) {
  const auto inRect = [](float px, float py, float x0, float y0, float x1,
                         float y1) {
    return px >= x0 && px <= x1 && py >= y0 && py <= y1;
  };
  // 点在三角形内：三条边的叉积同号。
  const auto inTri = [](float px, float py, float ax, float ay, float bx,
                        float by, float cx, float cy) {
    const float d1 = (px - bx) * (ay - by) - (ax - bx) * (py - by);
    const float d2 = (px - cx) * (by - cy) - (bx - cx) * (py - cy);
    const float d3 = (px - ax) * (cy - ay) - (cx - ax) * (py - ay);
    const bool neg = (d1 < 0) || (d2 < 0) || (d3 < 0);
    const bool pos = (d1 > 0) || (d2 > 0) || (d3 > 0);
    return !(neg && pos);
  };
  switch (kind) {
  case kIconPrev:
    // 竖条 + 左向三角
    return inRect(u, v, 0.22f, 0.18f, 0.34f, 0.82f) ||
           inTri(u, v, 0.80f, 0.16f, 0.38f, 0.50f, 0.80f, 0.84f);
  case kIconPlay:
    // 右向三角。右侧顶点略收，视觉重心才在正中。
    return inTri(u, v, 0.30f, 0.16f, 0.80f, 0.50f, 0.30f, 0.84f);
  case kIconPause:
    // 两条圆头竖条（用矩形近似，边缘靠超采样磨平）
    return inRect(u, v, 0.32f, 0.18f, 0.44f, 0.82f) ||
           inRect(u, v, 0.56f, 0.18f, 0.68f, 0.82f);
  case kIconNext:
    return inTri(u, v, 0.20f, 0.16f, 0.62f, 0.50f, 0.20f, 0.84f) ||
           inRect(u, v, 0.66f, 0.18f, 0.78f, 0.82f);
  default:
    return false;
  }
}

// 4x4 超采样生成 RGBA 图标，alpha 就是覆盖率。
// tint 是烘焙进去的颜色：播放/暂停用薄荷青，上/下一首用白色，
// 这样切歌键保持中性、播放键有强调色，和按钮底的分层一致。
std::vector<unsigned char> makeIconRgba(int kind, int size,
                                        std::uint32_t tint) {
  std::vector<unsigned char> px(
      static_cast<std::size_t>(size) * size * 4, 0);
  constexpr int kSample = 4;
  constexpr int kTotal = kSample * kSample;
  for (int y = 0; y < size; ++y) {
    for (int x = 0; x < size; ++x) {
      int hits = 0;
      for (int sy = 0; sy < kSample; ++sy) {
        for (int sx = 0; sx < kSample; ++sx) {
          const float u = (static_cast<float>(x) +
                           (static_cast<float>(sx) + 0.5f) / kSample) /
                          static_cast<float>(size);
          const float v = (static_cast<float>(y) +
                           (static_cast<float>(sy) + 0.5f) / kSample) /
                          static_cast<float>(size);
          if (iconHit(kind, u, v)) {
            ++hits;
          }
        }
      }
      const std::size_t o =
          (static_cast<std::size_t>(y) * size + x) * 4;
      px[o + 0] = static_cast<unsigned char>((tint >> 16) & 0xFF);
      px[o + 1] = static_cast<unsigned char>((tint >> 8) & 0xFF);
      px[o + 2] = static_cast<unsigned char>(tint & 0xFF);
      px[o + 3] = static_cast<unsigned char>(255 * hits / kTotal);
    }
  }
  return px;
}

// 贴图版图标：贴图没准备好时退回原来的图元画法，保证不会整块消失。
void iconPrev(Out &out, float cx, float cy, float s,
                std::uint32_t color) {
  // 贴图图标已停用（见下方 glyph* 的说明），统一走矢量图元。
  glyphPrev(out, cx, cy, s, color);
}
void iconPlay(Out &out, float cx, float cy, float s,
                std::uint32_t color) {
  // 贴图图标已停用（见下方 glyph* 的说明），统一走矢量图元。
  glyphPlay(out, cx, cy, s, color);
}
void iconPause(Out &out, float cx, float cy, float s,
                std::uint32_t color) {
  // 贴图图标已停用（见下方 glyph* 的说明），统一走矢量图元。
  glyphPause(out, cx, cy, s, color);
}
void iconNext(Out &out, float cx, float cy, float s,
                std::uint32_t color) {
  // 贴图图标已停用（见下方 glyph* 的说明），统一走矢量图元。
  glyphNext(out, cx, cy, s, color);
}

// 收藏夹弹层几何：绘制与触摸共用，杜绝「画得出点不中」。
struct FavPickGeom {
  float px{0.0f};
  float py{0.0f};
  float pw{560.0f};
  float ph{0.0f};
  float rowH{62.0f};
  float headH{96.0f};
  int cnt{0};
  float rowTop(int i) const {
    return py + headH + rowH * static_cast<float>(i);
  }
  float closeX{0.0f};
  float closeY{0.0f};
  float closeW{160.0f};
  float closeH{44.0f};
};

FavPickGeom favPickGeom(float x, float y, float w, float h, int total) {
  FavPickGeom g;
  g.cnt = total < 0 ? 0 : (total > 8 ? 8 : total);
  const float footH = 76.0f;
  g.ph = g.headH + g.rowH * static_cast<float>(g.cnt) + footH;
  g.px = x + (w - g.pw) * 0.5f;
  g.py = y + (h - g.ph) * 0.5f;
  // 取消按钮：弹层底部居中，离底 16。
  g.closeX = g.px + (g.pw - g.closeW) * 0.5f;
  g.closeY = g.py + g.ph - g.closeH - 16.0f;
  return g;
}

bool insideRect(float px, float py, float x, float y, float w, float h) {
  // 统一给按钮留 10 像素触摸容差，手指略偏也能点中。
  constexpr float kSlop = 10.0f;
  return px >= x - kSlop && px <= x + w + kSlop && py >= y - kSlop &&
         py <= y + h + kSlop;
}

// 按钮命中区按贴图矩形再向外扩一圈，纵向扩得比横向多。
// ===== 大面板几何：唯一真源 =====
// mSideT 0 -> A 纵向（播放器 720 窄）；1 -> B 横向（播放器 1180 宽）。
// 绘制与触摸都调用 expGeom()，不允许各自算坐标。
struct ExpGeom {
  float leftW;                                  // 左侧列表宽
  float cardX, cardY, cardS;                    // 封面卡
  float coverX, coverY, coverS;                 // 封面
  float titleX, titleY, titleW;                 // 标题
  float artistX, artistY;                       // 艺人
  float barX, barY, barW, timeY;                // 进度条
  float btnCx, btnCy, btnR, sideGap, sideR;     // 三大件
  float subX, subY, subR, subGap;               // 副行（模式/收藏/队列）
  float lyrX, lyrY, lyrW, lyrH;                 // 歌词区
  float lyrLineH;                               // 歌词行高
  float lyrRows;                                // 可见行数
  float toggX, toggY;                           // 比例切换按钮
};

inline float expLrp(float a, float b, float t) { return a + (b - a) * t; }

// ===== 歌源表 =====
// key 用于 Provider 注册表；color 是 logo 占位块的颜色。
struct SourceEntry {
  const char *key;
  const char *name;
  // 色块圆里的两字徽标，必须是纯 ASCII：
  // 之前用 name.substr(0, 3) 按字节截 UTF-8，"QQ音乐" 会被切在汉字中间，
  // 末尾半个字节画出来是乱码（看着像混了个 7 进去）。
  const char *badge;
  std::uint32_t color;
};

static const SourceEntry kSources[] = {
    // 「酷狗概念版」与「酷狗」是两个独立产品：
    // 概念版每天能领 24 小时会员，酷狗没有这项权益。
    // 两者接口同源（同一个本地服务库），但登录态、收藏桶、
    // 收藏夹选择、设置项全部按 key 分开存，互不影响。
    {"kugoucon", "酷狗概念版", "KC", 0xFF19C37D},
    {"kugou", "酷狗", "KG", 0xFF2E7DFF},
    {"netease", "网易云", "NE", 0xFFE53B30},
    // QQ 音乐暂时下架：扫码通道换不到 y.qq.com 的 qm_keyst，
    // 留着这一项只会让玩家切过去发现播不了。代码保留，恢复时把这一行加回来，
    // 并把 kSourceCount 和 main.cpp 的 kSrcKeys 一起改回 5 项。
    {"local", "本地", "LC", 0xFF8A8F98},
};
static const int kSourceCount = 4;

// 栏目条格宽：容器窄时按「宽度 / 栏目数」分配，保证每一项完整可见、可点。
// 压到最小宽 96 仍放不下时才启用横向滚动（与列表按「行数 - 可视行数」
// 算滚动范围是同一套思路：滚动范围随容器变化，而不是写死）。
float recItemWidth(float barW, int count) {
  constexpr float kMinW = 96.0f;
  constexpr float kMaxW = 132.0f;
  if (count <= 0 || barW <= 0.0f) {
    return kMaxW;
  }
  const float share = barW / static_cast<float>(count);
  return std::max(kMinW, std::min(kMaxW, share));
}

// 歌源切换的几何：绘制与触摸共用，避免「画得出点不中」。
struct SrcGeom {
  float btnX{0.0f};
  float btnY{0.0f};
  float btnR{30.0f};
  float panelX{0.0f};
  float panelY{0.0f};
  float panelW{0.0f};
  float panelH{0.0f};
  float rowH{76.0f};
  int cnt{0};
  float rowTop(int i) const {
    return panelY + 12.0f + rowH * static_cast<float>(i);
  }
};

SrcGeom srcGeom(float x, float y, float w, float h, float t, int count) {
  SrcGeom g;
  g.cnt = count;
  g.btnX = x + w - 36.0f;
  // 0.575：比 0.62 上移一点，同时把半径从 22 放大到 30（见 btnR），
  // 既好按又不压 A 档进度条（y+396）。命中区同步放大到 76。
  g.btnY = y + h * 0.575f;
  g.btnR = 30.0f;
  g.panelW = 240.0f * t;
  g.panelH = 24.0f + g.rowH * static_cast<float>(count);
  g.panelX = x + w - 4.0f;
  g.panelY = g.btnY - g.panelH * 0.5f;
  return g;
}

ExpGeom expGeom(float x, float y, float w, float h, float t) {
  t = std::min(1.0f, std::max(0.0f, t));
  ExpGeom g;
  const float colA = x + w - 720.0f;    // A 右列左边界
  const float colB = x + w - 1180.0f;   // B 右列左边界
  g.leftW = expLrp(w - 776.0f, w - 1236.0f, t);

  // A：纵向堆叠
  const float aCardS = 220.0f;
  const float aCardX = colA + (720.0f - aCardS) * 0.5f;
  const float aCx = aCardX + aCardS * 0.5f;
  // B：封面左、信息右
  const float bCardS = 300.0f;
  const float bCardX = colB + 24.0f;
  const float bInfoX = bCardX + bCardS + 24.0f;
  const float bRight = colB + 1180.0f - 16.0f;
  const float bCx = bInfoX + (bRight - bInfoX) * 0.5f;

  g.cardS = expLrp(aCardS, bCardS, t);
  g.cardX = expLrp(aCardX, bCardX, t);
  g.cardY = y + 84.0f;
  g.coverS = expLrp(188.0f, 268.0f, t);
  g.coverX = g.cardX + (g.cardS - g.coverS) * 0.5f;
  g.coverY = g.cardY + (g.cardS - g.coverS) * 0.5f;
  // A：标题/艺人/进度/按钮/副行整体上移，把高度让给歌词。
  g.titleX = expLrp(aCardX + 16.0f, bInfoX, t);
  g.titleY = expLrp(y + 320.0f, y + 116.0f, t);
  g.titleW = expLrp(220.0f, 760.0f, t);
  g.artistX = g.titleX;
  g.artistY = expLrp(y + 356.0f, y + 164.0f, t);
  // 进度条：A 改成通栏（右列去掉左右各 28 的边距），比原来 220 长 3 倍。
  g.barX = expLrp(colA + 28.0f, bInfoX, t);
  g.barY = expLrp(y + 396.0f, y + 214.0f, t);
  g.barW = expLrp(720.0f - 56.0f, bRight - bInfoX, t);
  g.timeY = g.barY + 28.0f;
  g.btnCx = expLrp(aCx, bCx, t);
  g.btnCy = expLrp(y + 466.0f, y + 342.0f, t);
  // 三大件放大：播放圆 48→56 / 60→72，左右间距 72→100 / 96→128，
  // 上/下曲圆 22→30 / 28→38。
  //
  // 不穿模的校验（相对 btnCx）：
  //   t=0 上曲右缘 -100+30 = -70，播放左缘 -56  → 间隙 14
  //   t=1 上曲右缘 -128+38 = -90，播放左缘 -72  → 间隙 18
  // 垂直：A 档播放下缘 y+522，副行上缘 y+532 → 间隙 10；
  //       B 档播放下缘 y+414，副行上缘 y+430 → 间隙 16。
  g.btnR = expLrp(56.0f, 72.0f, t);
  g.sideGap = expLrp(100.0f, 128.0f, t);
  g.sideR = expLrp(30.0f, 38.0f, t);
  g.subX = g.btnCx;
  g.subY = expLrp(y + 558.0f, y + 460.0f, t);
  g.subR = expLrp(26.0f, 30.0f, t);
  g.subGap = expLrp(96.0f, 108.0f, t);
  // 歌词：左右各内缩 28，下沉区再外扩 12 -> 正好离右卡边 16px，不越界。
  g.lyrX = expLrp(colA + 28.0f, colB + 28.0f, t);
  // 副行按钮（模式/下一首/收藏）下沿：A 档 y+584，B 档 y+490。
  // 歌词背景卡从 lyrY-12 起，旧值只留 0px 与 -2px 净空，
  // 圆键边缘直接压在卡上，玩家看到的就是「按钮陷进歌词块里」。
  // 下移后 A 档净空 28px、B 档 36px。
  g.lyrY = expLrp(y + 624.0f, y + 538.0f, t);
  g.lyrW = expLrp(720.0f - 56.0f, 1180.0f - 56.0f, t);
  // 底部留 64：右下角「还原」按钮占 y+h-56..y+h-20，
  // 歌词卡底边停在 y+h-64 才不会与按钮叠在一起。
  g.lyrH = std::max(60.0f, (y + h - 64.0f) - g.lyrY);
  g.lyrLineH = expLrp(30.0f, 32.0f, t);
  g.lyrRows = std::max(3.0f, std::floor(g.lyrH / g.lyrLineH));
  g.toggX = x + w - 108.0f;
  g.toggY = y + 40.0f;
  return g;
}
bool insideButton(float px, float py, float x, float y, float w, float h,
                  float padX = 8.0f, float padY = 12.0f) {
  // 旧版 insideRect 的 5px 容差必须保留，否则换成 insideButton 后反而更小。
  constexpr float kBase = 5.0f;
  const float dx = padX + kBase;
  const float dy = padY + kBase;
  return px >= x - dx && px <= x + w + dx && py >= y - dy &&
         py <= y + h + dy;
}
// 面板数字键盘的 12 个键：1-9、删、0、确。
const char *digitLabel(int index) {
  static const char *kLabels[12] = {"1", "2", "3", "4", "5", "6",
                                    "7", "8", "9", "删", "0", "确"};
  return (index >= 0 && index < 12) ? kLabels[index] : kLabels[0];
}

// 取 UTF-8 首字符，用作头像里的一个字。
// 右上角头像改成真实图片后已无人调用，保留是因为短账号名场景可能再用；
// 加 maybe_unused 避免 -Wall 下报未使用警告。
[[maybe_unused]] std::string firstChar(const std::string &text) {
  if (text.empty()) {
    return "我";
  }
  const unsigned char c = static_cast<unsigned char>(text[0]);
  std::size_t len = 1;
  if ((c & 0xE0) == 0xC0) {
    len = 2;
  } else if ((c & 0xF0) == 0xE0) {
    len = 3;
  } else if ((c & 0xF8) == 0xF0) {
    len = 4;
  }
  if (len > text.size()) {
    len = text.size();
  }
  return text.substr(0, len);
}

// FNV-1a 哈希：内容没变就不重复把图片交给宿主，减少纹理替换。
std::size_t hashBytes(const std::vector<unsigned char> &data) {
  std::size_t h = 1469598103934665603ull;
  for (unsigned char b : data) {
    h ^= b;
    h *= 1099511628211ull;
  }
  return h;
}

// 手机号与验证码只用数字。输入法有两种提交方式：逐字追加、整段重发，
// 这里都兼容，避免出现 1381381 这种叠字。

// 播放模式图标：顺序（三条横线 + 向下箭头）、随机（交叉箭头）、
// 单曲循环（圆弧 + 数字 1）。
// 全部用手绘图元堆出来——宿主对 Line 图元不渲染（实测暂停图标可见、
// 播放图标消失），所以一律用实心矩形、三角和多边形。
void glyphModeSequential(Out &out, float cx, float cy, float s,
                         std::uint32_t color) {
  const float w = s * 0.62f;
  const float gap = s * 0.24f;
  // 三条横线，自上而下依次缩短，末端各带一个三角指示向下进行。
  for (int i = 0; i < 3; ++i) {
    const float ly = cy - gap + i * gap;
    const float lw = w * (1.0f - 0.18f * static_cast<float>(i));
    rect(out, cx - w * 0.5f, ly - s * 0.045f, lw, s * 0.09f, color);
  }
  triFill(out, cx + w * 0.5f - s * 0.06f, cy - s * 0.02f,
          cx + w * 0.5f + s * 0.26f, cy + gap * 0.5f,
          cx + w * 0.5f - s * 0.06f, cy + gap + s * 0.04f, color);
}

void glyphModeShuffle(Out &out, float cx, float cy, float s,
                      std::uint32_t color) {
  // 两条交叉的斜线，用一串小方块拼出来。
  // 直接用 diag 会画出很厚的块，缩小后成一坨，所以按固定步长点阵化。
  const int steps = 9;
  const float half = s * 0.42f;
  for (int i = 0; i < steps; ++i) {
    const float t = static_cast<float>(i) / static_cast<float>(steps - 1);
    const float px = cx - half + t * half * 2.0f;
    const float py1 = cy - half + t * half * 2.0f;
    const float py2 = cy + half - t * half * 2.0f;
    rect(out, px - s * 0.05f, py1 - s * 0.05f, s * 0.1f, s * 0.1f, color);
    rect(out, px - s * 0.05f, py2 - s * 0.05f, s * 0.1f, s * 0.1f, color);
  }
  // 右端两个箭头尖，表示两条线各自往右上/右下走。
  triFill(out, cx + half - s * 0.02f, cy - s * 0.02f,
          cx + half + s * 0.3f, cy - s * 0.3f,
          cx + half + s * 0.02f, cy - s * 0.34f, color);
}

void glyphModeRepeatOne(Out &out, float cx, float cy, float s,
                        std::uint32_t color) {
  // 圆弧用点阵拼：半径 r，绕 300 度留一个缺口，缺口处画箭头。
  const float r = s * 0.34f;
  const int steps = 26;
  for (int i = 0; i < steps; ++i) {
    const float a = 0.5f + (6.2831853f * 0.86f) *
                               (static_cast<float>(i) /
                                static_cast<float>(steps - 1));
    const float px = cx + std::cos(a) * r;
    const float py = cy + std::sin(a) * r;
    rect(out, px - s * 0.05f, py - s * 0.05f, s * 0.1f, s * 0.1f, color);
  }
  // 中间一个「1」：竖条 + 顶部斜钩 + 底部横线。
  rect(out, cx - s * 0.035f, cy - s * 0.16f, s * 0.07f, s * 0.34f, color);
  rect(out, cx - s * 0.15f, cy - s * 0.05f, s * 0.11f, s * 0.065f, color);
}

// 爱心：两个圆 + 一个倒三角，标准画法，缩到 18px 仍然认得出。
// hash 统一小写：搜索结果取 FileHash，收藏接口取 hash，
// 两者值可能只差大小写。不归一就会出现「收藏了却没显示收藏」。
std::string lowerHash(const std::string &in) {
  std::string out = in;
  for (auto &ch : out) {
    ch = static_cast<char>(std::tolower(static_cast<unsigned char>(ch)));
  }
  return out;
}

void glyphHeart(Out &out, float cx, float cy, float s, bool filled,
                std::uint32_t color) {
  const float r = s * 0.27f;
  if (filled) {
    circleFill(out, cx - r * 0.82f, cy - r * 0.30f, r * 2.0f, color);
    circleFill(out, cx + r * 0.82f, cy - r * 0.30f, r * 2.0f, color);
    triFill(out, cx - r * 1.70f, cy + r * 0.10f,
            cx + r * 1.70f, cy + r * 0.10f, cx, cy + r * 2.1f, color);
  } else {
    // 空心：沿心形参数方程采样描边。
    //
    // 原来这里是「24 个点沿椭圆排 + 一个大三角」：点太少连不成轮廓，
    // 三角又占了大半个图形，画出来就是个倒三角（用户说的"▽"）。
    // 没有混合模式，做不了真正的挖空，所以用密集采样把轮廓连成线。
    //
    // 经典心形参数方程：
    //   x = 16 sin³t
    //   y = 13 cos t - 5 cos2t - 2 cos3t - cos4t
    // x ∈ [-16,16]，y ∈ [-17,12]，归一化到 ±s/2。
    constexpr int kSteps = 64;
    const float kScale = s / 34.0f;
    const float kDot = std::max(1.2f, s * 0.055f);   // 采样点边长
    for (int i = 0; i < kSteps; ++i) {
      const float t = 6.2831853f * static_cast<float>(i) /
                      static_cast<float>(kSteps);
      const float sn = std::sin(t);
      const float x16 = 16.0f * sn * sn * sn;
      const float y13 = 13.0f * std::cos(t) - 5.0f * std::cos(2.0f * t) -
                        2.0f * std::cos(3.0f * t) - std::cos(4.0f * t);
      const float px = cx + x16 * kScale;
      // y 轴翻转（屏幕向下为正），再往下挪一点让视觉重心居中
      const float py = cy - y13 * kScale + s * 0.05f;
      rect(out, px - kDot * 0.5f, py - kDot * 0.5f, kDot, kDot, color);
    }
  }
}

void appendDigits(std::string &target, const std::string &text,
                  std::size_t limit) {
  std::string digits;
  digits.reserve(text.size());
  for (char c : text) {
    if (c >= '0' && c <= '9') {
      digits.push_back(c);
    }
  }
  if (digits.empty()) {
    return;
  }
  // 整段重发：新串以已有内容开头，直接替换。
  if (digits.size() > target.size() &&
      digits.compare(0, target.size(), target) == 0) {
    target = digits;
  } else if (digits.size() > 1 && target.size() >= digits.size() &&
             target.compare(target.size() - digits.size(), digits.size(),
                            digits) == 0) {
    // 只有多字符整段重复才去重。
    // 单个数字必须允许连续相同，例如 11、10086、1122。
    return;
  } else {
    target += digits;
  }
  if (target.size() > limit) {
    target.resize(limit);
  }
}

} // namespace

void HudUi::setRealScreen(float w, float h) {
  std::lock_guard<std::mutex> lock(mMutex);
  mRealW = w;
  mRealH = h;
  __android_log_print(ANDROID_LOG_INFO, kTag, "真实屏幕 %.0fx%.0f 绘制面 %.0fx%.0f",
                      mRealW, mRealH, mScreenW, mScreenH);
}
void HudUi::setEngine(AudioEngine *engine) {
  std::lock_guard<std::mutex> lock(mMutex);
  mEngine = engine;
  if (mEngine != nullptr) {
    mEngine->setVolume(mVolume);
  }
}

void HudUi::setSearchHandler(std::function<void(const std::string &)> handler) {
  std::lock_guard<std::mutex> lock(mMutex);
  mSearchHandler = std::move(handler);
}

void HudUi::setTabHandler(std::function<void(int)> handler) {
  std::lock_guard<std::mutex> lock(mMutex);
  mTabHandler = std::move(handler);
}

void HudUi::setNotice(const std::string &text, long long durationMs) {
  std::lock_guard<std::mutex> lock(mMutex);
  setNoticeLocked(text, durationMs);
}

void HudUi::setNoticeLocked(const std::string &text, long long durationMs) {
  mNotice = mEnglish.load() ? translateUi(text) : text;
  mNoticeUntil = nowMs() + durationMs;
  mDirty = true;
}

bool HudUi::handleTextInput(const std::string &text) {
  std::function<void(const std::string &)> handler;
  std::string keyword;
  __android_log_print(ANDROID_LOG_INFO, kTag, "文本输入: 长度=%zu",
                      text.size());
  {
    std::lock_guard<std::mutex> lock(mMutex);
    if (mLoginField != 0) {
      // 登录页输入：落到手机号或验证码，不污染搜索框。
      if (mLoginField == 1) {
        appendDigits(mLoginPhone, text, 11);
      } else {
        appendDigits(mLoginCode, text, 6);
      }
      mDirty = true;
      return true;
    }
    if (mInputActive) {
      // 输入框模式：先累积到输入框，等用户点确定再提交。
      mInputText += text;
      if (mInputText.size() > 40) {
        mInputText.resize(40);
      }
      mDirty = true;
      return true;
    }
    if (!mSearchActive) {
      return false;
    }
    mSearchActive = false;
    keyword = text;
    // 去掉首尾空白，空串直接忽略。
    const std::size_t begin = keyword.find_first_not_of(" \t\r\n");
    const std::size_t end = keyword.find_last_not_of(" \t\r\n");
    if (begin == std::string::npos) {
      keyword.clear();
    } else {
      keyword = keyword.substr(begin, end - begin + 1);
    }
    handler = mSearchHandler;
    if (!keyword.empty()) {
      setNoticeLocked("正在搜索 " + keyword, 4000);
    } else {
      setNoticeLocked("没有输入关键词", 2000);
    }
  }
  if (!keyword.empty() && handler) {
    __android_log_print(ANDROID_LOG_INFO, kTag, "搜索请求: %s",
                        keyword.c_str());
    handler(keyword);
  }
  return true;
}

bool HudUi::handleKey(int keyCode, unsigned int unicodeChar, bool isDown) {
  if (!isDown) {
    return false;
  }
  std::lock_guard<std::mutex> lock(mMutex);
  __android_log_print(ANDROID_LOG_INFO, kTag, "按键: %d 输入框=%d 登录位=%d",
                      keyCode, mInputActive ? 1 : 0, mLoginField);
  if (mLoginField != 0) {
    // 退格按 UTF-8 字符边界删，避免把汉字截半个。
    if (keyCode == 67) {
      std::string &target = (mLoginField == 1) ? mLoginPhone : mLoginCode;
      while (!target.empty()) {
        const unsigned char byte = static_cast<unsigned char>(target.back());
        target.pop_back();
        if ((byte & 0xC0) != 0x80) {
          break;
        }
      }
      mDirty = true;
      return true;
    }
    return false;
  }
  if (!mInputActive) {
    return false;
  }
  if (keyCode == 67) { // KEYCODE_DEL
    // 按 UTF-8 字符边界删，避免把汉字截成半个。
    while (!mInputText.empty()) {
      const unsigned char byte = static_cast<unsigned char>(mInputText.back());
      mInputText.pop_back();
      if ((byte & 0xC0) != 0x80) {
        break;
      }
    }
    mDirty = true;
    return true;
  }
  // 可见字符：把 unicodeChar 转成 UTF-8 追加到输入框。
  // 中文输入法在拼音阶段只发 KeyEvent，不触发 TextInputEvent，
  // 所以必须在这里接住，否则字会全部留在输入法浮条上。
  if (unicodeChar >= 0x20 && unicodeChar != 0x7F) {
    if (unicodeChar < 0x80) {
      mInputText.push_back(static_cast<char>(unicodeChar));
    } else if (unicodeChar < 0x800) {
      mInputText.push_back(static_cast<char>(0xC0 | (unicodeChar >> 6)));
      mInputText.push_back(static_cast<char>(0x80 | (unicodeChar & 0x3F)));
    } else if (unicodeChar < 0x10000) {
      mInputText.push_back(static_cast<char>(0xE0 | (unicodeChar >> 12)));
      mInputText.push_back(static_cast<char>(0x80 | ((unicodeChar >> 6) & 0x3F)));
      mInputText.push_back(static_cast<char>(0x80 | (unicodeChar & 0x3F)));
    } else {
      mInputText.push_back(static_cast<char>(0xF0 | (unicodeChar >> 18)));
      mInputText.push_back(static_cast<char>(0x80 | ((unicodeChar >> 12) & 0x3F)));
      mInputText.push_back(static_cast<char>(0x80 | ((unicodeChar >> 6) & 0x3F)));
      mInputText.push_back(static_cast<char>(0x80 | (unicodeChar & 0x3F)));
    }
    if (mInputText.size() > 40) {
      mInputText.resize(40);
    }
    mDirty = true;
    __android_log_print(ANDROID_LOG_INFO, kTag, "按键输入: %s",
                        mInputText.c_str());
    return true;
  }
  return false;
}

bool HudUi::resolveHostApi() {
  void *preloader = openPreloader();
  if (preloader == nullptr) {
    return false;
  }

  mRegisterModule = dlsym(
      preloader, "_ZN2pl7modmenu14registerModuleERKNS0_10ModuleInfoE");
  mSubmitDraw = dlsym(
      preloader,
      "_ZN2pl7modmenu18submitDrawCommandsENSt6__ndk117basic_string_viewIcNS1_11char_"
      "traitsIcEEEENS1_4spanIKNS0_11DrawCommandELm18446744073709551615EEE");
  mUnregisterModule = dlsym(
      preloader,
      "_ZN2pl7modmenu16unregisterModuleENSt6__ndk117basic_string_viewIcNS1_11char_"
      "traitsIcEEEE");
  mRegisterTouch = dlsym(
      preloader,
      "_ZN2pl5input21registerTouchCallbackENSt6__ndk18functionIFbRKNS0_10TouchEventE"
      "EEE");
  mRegisterImage = dlsym(
      preloader,
      "_ZN2pl7modmenu13registerImageENSt6__ndk117basic_string_viewIcNS1_11char_tra"
      "itsIcEEEENS1_4spanIKhLm18446744073709551615EEEii");
  mGetSurfaceSize =
      dlsym(preloader, "_ZN2pl7modmenu17getHudSurfaceSizeEv");
  mRegisterText = dlsym(
      preloader,
      "_ZN2pl5input25registerTextInputCallbackENSt6__ndk18functionIFbRKNS0_"
      "14TextInputEventEEEE");
  mShowKeyboard = dlsym(preloader, "_ZN2pl5input12showKeyboardEv");
  mRegisterFont = dlsym(
      preloader,
      "_ZN2pl7modmenu12registerFontENSt6__ndk117basic_string_viewIcNS1_11char_"
      "traitsIcEEEENS1_4spanIKhLm18446744073709551615EEE");
  mRegisterKey = dlsym(
      preloader,
      "_ZN2pl5input19registerKeyCallbackENSt6__ndk18functionIFbRKNS0_8KeyEvent"
      "EEEE");

  __android_log_print(ANDROID_LOG_INFO, kTag,
                      "界面: module=%d draw=%d touch=%d image=%d surface=%d "
                      "text=%d key=%d kbd=%d",
                      mRegisterModule != nullptr, mSubmitDraw != nullptr,
                      mRegisterTouch != nullptr, mRegisterImage != nullptr,
                      mGetSurfaceSize != nullptr, mRegisterText != nullptr,
                      mRegisterKey != nullptr, mShowKeyboard != nullptr);
  return mRegisterModule != nullptr && mSubmitDraw != nullptr;
}

void HudUi::resolveSurface() {
  if (mGetSurfaceSize == nullptr) {
    return;
  }
  auto fn = reinterpret_cast<GetSurfaceFn>(mGetSurfaceSize);
  const auto size = fn();
  if (size.width > 100.0f && size.height > 100.0f) {
    std::lock_guard<std::mutex> lock(mMutex);
    if (std::fabs(size.width - mScreenW) > 0.5f ||
        std::fabs(size.height - mScreenH) > 0.5f) {
      __android_log_print(ANDROID_LOG_INFO, kTag, "界面: 绘制面变化 %.0fx%.0f",
                          size.width, size.height);
      mScreenW = size.width;
      mScreenH = size.height;
      mDirty = true;
      // 绘制面尺寸变了要重新摆放，否则面板会按旧尺寸偏在一侧。
      placePanel();
    }
  }
}

void HudUi::placePanel() {
  // 开了「仅暂停页面显示面板」就固定用大面板。
  // 调用方已持锁。先算出目标矩形，再从当前值过渡过去。
  //
  // 起点必须是「当前真实显示的位置」。
  // 如果上一次动画还没走完就又切了形态，mPanel* 是插值中间值，
  // 直接拿来当起点是对的；但如果上一次动画已结束，
  // mPanel* 应该就等于 mTarget*（updateAnim 里会归位）。
  // 原来的问题在于：动画被打断时没有把 mPanel* 钳住，
  // 而 updateAnim 的 !mAnimating 分支又会把 mPanel* 直接赋成 mTarget*，
  // 两者交替，导致下一次动画从一个「不该在的位置」起步，
  // 看起来就是反着弹。
  // 这里统一：以 mPanel* 为唯一真实位置，并在打断时立刻定住。
  const float fromX = mPanelX;
  const float fromY = mPanelY;
  const float fromW = mPanelW;
  const float fromH = mPanelH;

  if (mMode == Mode::Mini) {
    mTargetW = (mShowCover ? 660.0f : 560.0f);
    mTargetH = 192.0f;
    if (mMiniX + mTargetW > mScreenW) {
      mMiniX = mScreenW - mTargetW - 12.0f;
    }
    if (mMiniY + mTargetH > mScreenH) {
      mMiniY = mScreenH - mTargetH - 12.0f;
    }
    mMiniX = std::max(0.0f, mMiniX);
    mMiniY = std::max(0.0f, mMiniY);
    mTargetX = mMiniX;
    mTargetY = mMiniY;
  } else if (mMode == Mode::Bar) {
    // 单行迷你条：高度收到 64，宽度固定 620。
    // 位置沿用 ballX / ballY，玩家拖过的位置换形态后依然生效。
    // 玩家反馈最小窗口「还是有一点遮挡」。
    // 原来是 620x64，横跨小半个屏幕、压住底部物品栏上沿。
    // 收到 520x56：按钮和歌名都还放得下，横向占屏明显减小。
    mTargetW = 520.0f;
    mTargetH = 56.0f;
    if (!mHasBallPos) {
      // 首次进迷你条：落在中窗口中心，之后以拖动位置为准。
      const float miniW = mShowCover ? 660.0f : 560.0f;
      constexpr float kMiniH = 192.0f;
      mBallX = mMiniX + (miniW - mTargetW) * 0.5f;
      mBallY = mMiniY + (kMiniH - mTargetH) * 0.5f;
      mHasBallPos = true;
    }
    mBallX = std::min(std::max(mBallX, 0.0f), std::max(0.0f, mScreenW - mTargetW));
    mBallY = std::min(std::max(mBallY, 0.0f), std::max(0.0f, mScreenH - mTargetH));
    mTargetX = mBallX;
    mTargetY = mBallY;
  } else {
    // 大面板：完全固定。始终屏幕居中，不接受拖动，也不记忆位置。
    // 以前这里按记忆坐标摆放，配合 MOVE 阶段的拖动分支，玩家在
    // 列表以外的空白处一划就把整块面板拽偏。拖动分支已删除，
    // 位置也不再读写 ui.json。
    // 用户反馈大面板偏小，放大到接近 3/4 屏幕。
    mTargetW = std::min(mScreenW * 0.90f, 1720.0f);
    mTargetH = std::min(mScreenH * 0.86f, 900.0f);
    mTargetX = std::max(0.0f, (mScreenW - mTargetW) * 0.5f);
    mTargetY = std::max(0.0f, (mScreenH - mTargetH) * 0.5f);
  }

  mAnimFromX = fromX;
  mAnimFromY = fromY;
  mAnimFromW = fromW;
  mAnimFromH = fromH;
  mAnimStartMs = nowMs();
  mAnimating = true;
  saveState();
  mDirty = true;

  __android_log_print(ANDROID_LOG_INFO, kTag,
                      "界面: 目标 %.0f,%.0f %.0fx%.0f 面 %.0fx%.0f mini %.0f,%.0f",
                      mTargetX, mTargetY, mTargetW, mTargetH, mScreenW, mScreenH,
                      mMiniX, mMiniY);
}

void HudUi::updateAnim(long long now) {
  // 调用方已持锁。
  if (!mAnimating) {
    mPanelX = mTargetX;
    mPanelY = mTargetY;
    mPanelW = mTargetW;
    mPanelH = mTargetH;
    return;
  }
  // 动画时长 200ms 偏短，配合 16ms 帧间隔只有 12 帧。
  // 中面板<->大面板跨度很大（660→1560），200ms 太快，观感像「闪一下」。
  // 拉到 280ms，约 17 帧，位移看得清。
  constexpr float kDurationMs = 280.0f;
  float t = static_cast<float>(now - mAnimStartMs) / kDurationMs;
  if (t < 0.0f) {
    t = 0.0f;
  }
  if (t >= 1.0f) {
    t = 1.0f;
    mAnimating = false;
  }
  // 缓动：原来是纯 easeOutCubic（1-inv³），起步速度最陡、末尾急停，
  // 观感像「弹出去然后撞住」，配合反向位移就像倒着走。
  // 改成 easeInOutCubic：起步柔和、中段快、末尾收得稳，
  // 拉大和收起两个方向看起来都自然。
  const float eased =
      (t < 0.5f) ? (4.0f * t * t * t)
                 : (1.0f - std::pow(-2.0f * t + 2.0f, 3.0f) * 0.5f);
  mPanelX = mAnimFromX + (mTargetX - mAnimFromX) * eased;
  mPanelY = mAnimFromY + (mTargetY - mAnimFromY) * eased;
  mPanelW = mAnimFromW + (mTargetW - mAnimFromW) * eased;
  mPanelH = mAnimFromH + (mTargetH - mAnimFromH) * eased;
  mDirty = true;
}

void HudUi::registerTouch() {
  if (mRegisterTouch == nullptr) {
    return;
  }
  auto registerFn = reinterpret_cast<RegisterTouchFn>(mRegisterTouch);
  registerFn([this](const pl::input::TouchEvent &event) {
    return handleTouch(event.action, event.x, event.y, nowMs());
  });
}

bool HudUi::installCjkFont() {
  if (mRegisterFont == nullptr) {
    __android_log_print(ANDROID_LOG_WARN, kTag, "字体接口不可用");
    return false;
  }

  std::vector<unsigned char> data;
  std::string dataDir;
  {
    const std::size_t slash = mStatePath.find_last_of('/');
    if (slash != std::string::npos) {
      dataDir = mStatePath.substr(0, slash);   // <模组目录>/data
    }
  }
  std::string userFile;
  const musicmod::FontMode mode = musicmod::currentFontMode(userFile);
  std::string fontPath;
  int faceOff = -1;
  int score = 0;
  // 与 3D 歌词同一套选择逻辑：玩家字体 → 内置 → 系统。
  // 面板这里不能再自己做一套硬编码路径，否则世界和面板会用两种字，
  // 「面板中文正常、世界一屏方框」那种分裂现象就是这么来的。
  if (!musicmod::pickCjkFontPath(dataDir, mode, userFile, fontPath, faceOff,
                                 score)) {
    __android_log_print(ANDROID_LOG_WARN, kTag,
                        "没有可用的中文字体（覆盖率不足）");
    return false;
  }
  __android_log_print(ANDROID_LOG_INFO, kTag, "面板字体=%s 覆盖率=%d/12",
                      fontPath.c_str(), score);
  {
    std::ifstream in(fontPath, std::ios::binary);
    if (!in) {
      return false;
    }
    data.assign(std::istreambuf_iterator<char>(in),
                std::istreambuf_iterator<char>());
  }
  if (data.empty()) {
    __android_log_print(ANDROID_LOG_WARN, kTag, "没有可用的中文字体文件");
    return false;
  }

  using RegisterFontFn = bool (*)(std::string_view,
                                  std::span<const unsigned char>);
  auto registerFontFn = reinterpret_cast<RegisterFontFn>(mRegisterFont);
  const bool ok = registerFontFn(
      "musicmod.cjk", std::span<const unsigned char>(data.data(), data.size()));
  gUseCjkFont = ok;
  __android_log_print(ANDROID_LOG_INFO, kTag, "中文字体注册=%d 字节=%zu", ok,
                      data.size());
  return ok;
}

bool HudUi::install() {
  // 偏好权重默认「适中」，避免首次进入全部显示为少推。
  //
  // 但这里绝对不能无条件覆盖：loadState() 在 setStatePath() 时就已执行过，
  // mPrefWeights 里装的是玩家上次存的真实值。
  // 原来这里直接 store(1)，等于每次启动都把磁盘读出来的偏好清成「适中」，
  // 所以「粤语设成多推，重启就变回适中」。
  // 正确做法：只有在确实没读到配置（全新的清档）时才写默认值。
  if (!mConfigLoadedFromDisk.load()) {
    for (int i = 0; i < 12; ++i) {
      mPrefWeights[i].store(1);
    }
  }

  if (mInstalled) {
    return true;
  }
  const bool hostOk = resolveHostApi();
  __android_log_print(ANDROID_LOG_INFO, kTag, "界面: 宿主接口=%d", hostOk ? 1 : 0);
  if (!hostOk) {
    return false;
  }
  resolveSurface();
  __android_log_print(ANDROID_LOG_INFO, kTag, "界面: 绘制面=%dx%d",
                      static_cast<int>(mScreenW), static_cast<int>(mScreenH));
  // 图标贴图：一次性生成并注册，之后每帧只是贴图，不再堆图元。
  if (mRegisterImage != nullptr && !gIconsReady) {
    auto regFn = reinterpret_cast<RegisterImageFn>(mRegisterImage);
    constexpr int kIconPx = 96;
    bool allOk = true;
    for (int k = 0; k < 4; ++k) {
      // 播放/暂停用薄荷青（和 kAccent 同色），上/下一首用近白。
      const std::uint32_t tint =
          (k == kIconPlay || k == kIconPause) ? 0xFF9EDCE7u : 0xFFF2F5F7u;
      std::vector<unsigned char> px = makeIconRgba(k, kIconPx, tint);
      const std::string id = std::string("musicmod.icon.") + kIconNames[k];
      if (regFn(id.c_str(),
                std::span<const unsigned char>(px.data(), px.size()),
                kIconPx, kIconPx)) {
        gIconIds[k] = id;
      } else {
        allOk = false;
      }
    }
    gIconsReady = allOk;
    __android_log_print(ANDROID_LOG_INFO, kTag, "图标贴图注册=%d",
                        gIconsReady ? 1 : 0);
  }
  // 中文字体异步注册：19MB 的 ttc 同步读入会阻塞模块注册，
  // 当初因此被注释掉，结果所有文字回落到系统默认衬线体。
  // 改成后台线程注册，不阻塞主流程；成功后下一帧自动生效。
  std::thread([this] {
    if (installCjkFont()) {
      mDirty = true;
    }
  }).detach();

  auto registerFn = reinterpret_cast<RegisterModuleFn>(mRegisterModule);
  __android_log_print(ANDROID_LOG_INFO, kTag, "界面: 开始注册模块");

  pl::modmenu::ModuleInfo info;
  info.moduleId = kModuleId;
  info.displayName = "沉浸播放";
  info.description = "游戏内音乐播放与歌词显示";
  // modId 必须与宿主认定的「owning lifecycle mod」完全一致，
  // 否则 Preloader 直接拒绝注册：
  //   "declared mod_id X does not match owning lifecycle mod Y"
  // 一旦不匹配，游戏内 Mod Menu 里连这个模组都看不到，
  // 但音乐、歌词、日志照常工作，极易误判成"模组没加载"。
  //
  // 关键：这个「lifecycle mod 名」是 mods/ 下的**目录名**，
  // 不是 manifest.json 里的 name。而目录名各实例并不统一
  // （26.62.1 是 MusicMod、1.26.60.4 是沉浸播放），
  // 所以绝不能写死，必须由 setModId() 注入真实目录名。
  info.modId = mModId;
  info.defaultEnabled = true;
  info.hideInHudEditor = false;
  info.configs = {
      pl::modmenu::ConfigEntry{.key = "showCover",
                               .displayName = "显示歌曲封面",
                               .type = pl::modmenu::ConfigType::Toggle,
                               .defaultValue = "false"},
      pl::modmenu::ConfigEntry{.key = "showProgress",
                               .displayName = "显示进度条",
                               .type = pl::modmenu::ConfigType::Toggle,
                               .defaultValue = "true"},
      pl::modmenu::ConfigEntry{.key = "autoPlay",
                               .displayName = "进入世界后自动播放",
                               .type = pl::modmenu::ConfigType::Toggle,
                               .defaultValue = "true"},
      pl::modmenu::ConfigEntry{.key = "uploadListen",
                               .displayName = "上传听歌数据",
                               .type = pl::modmenu::ConfigType::Toggle,
                               .defaultValue = "true"},
      pl::modmenu::ConfigEntry{.key = "lyricDelay",
                               .displayName = "歌词延迟毫秒",
                               .type = pl::modmenu::ConfigType::SliderInt,
                               .defaultValue = "0",
                               .minValue = "-5000",
                               .maxValue = "5000"},
      pl::modmenu::ConfigEntry{.key = "fontScale",
                               .displayName = "文字大小",
                               .type = pl::modmenu::ConfigType::SliderFloat,
                               .defaultValue = "1.0",
                               .minValue = "0.7",
                               .maxValue = "1.6"},
      // 精简原则：大面板「我的」页能改的，这里一律不放。
      // 已删：界面语言（面板有）、音乐音量（面板有音量条）、
      //       音乐源：酷狗概念版 / YouTube Music（两个假按钮，
      //       点了只显示「当前」「敬请期待」，没有任何实际作用）。
      // 保留的都是面板里没有入口的：封面、进度条、自动播放、
      // 仅暂停页显示、上传听歌数据、HUD 歌词延迟与文字大小。
      //
      // 3D 歌词那一整套（距离/高度/左右/上下/字号/自适应/重置）
      // 与两个弹幕开关，已全部移进大面板的「我的 → 3D歌词设置」。
      // 原因：宿主没有写回配置值的接口，而且它回放旧值会把面板里的
      // 改动冲掉，「恢复默认」点了看起来毫无反应。
      // 现在 ui.json 是唯一真相，面板里点一下立刻生效、立刻落盘。
  };
  // 把提交给宿主的配置项全部打出来。宿主菜单里看不到某一项时，
  // 先看这里有没有：没有 = 我们没提交；有 = 宿主没渲染或被缓存。
  __android_log_print(ANDROID_LOG_INFO, kTag, "界面: configs 共 %zu 项",
                      info.configs.size());
  for (const auto &c : info.configs) {
    __android_log_print(ANDROID_LOG_INFO, kTag, "  配置项: %s (%s)",
                        c.key.c_str(), c.displayName.c_str());
  }
  info.onConfigChanged = [this](std::string_view, std::string_view key,
                                std::string_view value) {
    applyConfig(std::string(key), std::string(value));
  };

  if (!registerFn(info)) {
    __android_log_print(ANDROID_LOG_ERROR, kTag, "界面: 模块注册失败");
    return false;
  }

  registerTouch();
  if (mRegisterText != nullptr) {
    auto registerTextFn = reinterpret_cast<RegisterTextFn>(mRegisterText);
    registerTextFn([this](const pl::input::TextInputEvent &event) {
      return handleTextInput(event.text);
    });
  }
  if (mRegisterKey != nullptr) {
    auto registerKeyFn = reinterpret_cast<RegisterKeyFn>(mRegisterKey);
    registerKeyFn([this](const pl::input::KeyEvent &event) {
      return handleKey(event.keyCode, event.unicodeChar, event.isKeyDown);
    });
  }
  {
    std::lock_guard<std::mutex> lock(mMutex);
    mInstalled = true;
    placePanel();
  }
  __android_log_print(ANDROID_LOG_INFO, kTag,
                      "界面: 已注册, 屏幕=%.0fx%.0f, modId=%s",
                      mScreenW, mScreenH, mModId.c_str());
  // 把磁盘里的 3D 歌词排版推给世界渲染模块。
  // WorldMesh 的排版是全局状态，这里写入后 startWorldMesh 自然生效。
  applyWorldLayout();
  musicmod::setWorldAdaptive(mWorldAdaptive);
  // 提交线程暂不启用：宿主只认主循环线程提交的命令。
  mSubmitWanted.store(true);
  return true;
}

void HudUi::applyConfig(const std::string &key, const std::string &value,
                        bool immediate) {
  std::lock_guard<std::mutex> lock(mMutex);
  const bool truthy = (value == "true" || value == "1");
  const bool fromDisk = mConfigLoadedFromDisk.load();
  const bool isSwitch = (key == "showCover" || key == "showProgress" ||
                         key == "autoPlay" || key == "uploadListen" ||
                         key == "worldAdaptive" || key == "worldReset" ||
                         key == "worldFollow" ||
                         key == "floatLyric");
  // 宿主在注册模块、打开菜单时，会把所有配置项按 defaultValue 连续回放一遍。
  // 它和「玩家点了一下开关」走的是同一个回调，值也可能完全相同，单条无法区分。
  //
  // 所以开关类一律先入队，等这一批回调停下来再判定：
  //   一批 3 项以上 → 宿主回放，整批丢弃，保住磁盘里的值
  //   只有 1 项      → 玩家操作，照常应用
  //
  // 旧实现按「该 key 是不是第一次出现」判断，第二次打开菜单时不再拦截，
  // 宿主回放出来的默认值就把玩家设置冲掉了，表现就是「开关不记忆」。
  if (!immediate && isSwitch && fromDisk) {
    mCfgPending[key] = value;
    mCfgPendingMs = nowMs();
    return;
  }
  try {
    if (key == "showCover") {
      mShowCover = truthy;
      saveState();  // 立刻落盘，否则重启后回默认值
    } else if (key == "showProgress") {
      mShowProgress = truthy;
      saveState();
    } else if (key == "autoPlay") {
      mAutoPlayOnWorld = truthy;
      saveState();
    } else if (key == "musicVolume") {
      // 菜单里的「音乐音量」滑块（0..100）。
      // 原来只注册了菜单项，applyConfig 里没有这个分支，
      // 所以拖滑块完全没反应。
      const int pct = std::min(100, std::max(0, std::stoi(value)));
      mVolume = static_cast<float>(pct) / 100.0f;
      saveState();
    } else if (key == "uploadListen") {
      mUploadListen.store(truthy);
      saveState();
    } else if (key == "sourceYoutube") {
      setNoticeLocked("YouTube Music 敬请期待", 3000);
    } else if (key == "sourceKugou") {
      setNoticeLocked("当前音乐源：" + currentSourceName(), 2500);
    } else if (key == "language") {
      mEnglish.store(value == "English");
      gUiEnglish.store(value == "English");
      mDirty = true;
    } else if (key == "lyricDelay") {
      mLyricDelay.store(std::stoi(value));
      mDirty = true;
    } else if (key == "fontScale") {
      mFontScale = std::stof(value);
      mFontScale = std::min(1.6f, std::max(0.7f, mFontScale));
    } else if (key == "musicSource") {
      // 这里已持锁，不能调 setMusicSource（它会二次加锁）。
      // 子页签、登录态显示由 main 启动后调一次 setMusicSource 重刷。
      const bool ok = (value == "kugoucon" || value == "kugou" ||
                       value == "netease" || value == "qq" || value == "local");
      __android_log_print(ANDROID_LOG_INFO, kTag,
                          "loadState 命中 musicSource 值=[%s] 接受=%d",
                          value.c_str(), ok ? 1 : 0);
      if (ok) {
        mMusicSource = value;
      }
    } else if (key == "neteaseCookie") {
      mNeteaseCookie = value;
      mNeteaseLogged.store(!value.empty());
    } else if (key == "localDir") {
      mLocalDir = value;
      __android_log_print(ANDROID_LOG_INFO, kTag, "本地目录: %s", value.c_str());
    } else if (key.rfind("favListId", 0) == 0) {
      // favListId 旧键（无后缀）归到 kugou，保住玩家已有选择。
      const std::string src =
          (key.size() > 9) ? key.substr(10) : std::string("kugou");
      if (!value.empty()) {
        mFavIdBySrc[src] = value;
        // 旧版本只有一个 kugou 键（实际用的就是概念版）：
        // 迁到 kugoucon，免得升级后「收藏到」的选择看起来丢了。
        if (src == "kugou" &&
            mFavIdBySrc.find("kugoucon") == mFavIdBySrc.end()) {
          mFavIdBySrc["kugoucon"] = value;
        }
      }
    } else if (key.rfind("favListName", 0) == 0) {
      const std::string src =
          (key.size() > 11) ? key.substr(12) : std::string("kugou");
      if (!value.empty()) {
        mFavNameBySrc[src] = value;
        if (src == "kugou" &&
            mFavNameBySrc.find("kugoucon") == mFavNameBySrc.end()) {
          mFavNameBySrc["kugoucon"] = value;
        }
      }
    } else if (key == "volume") {
      mVolume = std::min(1.0f, std::max(0.0f, std::stof(value) / 100.0f));
      if (mEngine != nullptr) {
        mEngine->setVolume(mVolume);
      }
    } else if (key == "worldDist") {
      mWorldDist = std::min(10.0f, std::max(1.0f, std::stof(value)));
      applyWorldLayout();
      saveState();
    } else if (key == "worldLift") {
      mWorldLift = std::min(1.5f, std::max(0.0f, std::stof(value)));
      applyWorldLayout();
      saveState();
    } else if (key == "worldSpreadH") {
      mWorldSpreadH = std::min(1.4f, std::max(0.0f, std::stof(value)));
      applyWorldLayout();
      saveState();
    } else if (key == "worldSpreadV") {
      mWorldSpreadV = std::min(1.5f, std::max(0.0f, std::stof(value)));
      applyWorldLayout();
      saveState();
    } else if (key == "worldFollow") {
      mWorldFollow = truthy;
      applyWorldLayout();
      saveState();
    } else if (key == "worldFollowV") {
      mFollowV = truthy;
      applyWorldLayout();
      saveState();
    } else if (key == "worldKeepInView") {
      mKeepInView = truthy;
      applyWorldLayout();
      saveState();
    } else if (key == "worldPxSize") {
      mWorldPxSize = std::min(0.030f, std::max(0.0020f, std::stof(value)));
      applyWorldLayout();
      saveState();
    } else if (key == "floatLyric") {
      mFloatLyric = truthy;
      if (!mFloatLyric) {
        mFloatDragging = false;
      }
      saveState();
    } else if (key == "worldAdaptive") {
      mWorldAdaptive = truthy;
      musicmod::setWorldAdaptive(mWorldAdaptive);
      saveState();
    } else if (key == "worldReset") {
      if (!truthy) {
        return;  // 关掉不做事，等下次点开再重置
      }
      // 恢复默认：只重置 3D 歌词那五个排版参数，不碰其他设置。
      mWorldDist = 3.0f;
      mWorldLift = 0.42f;
      mWorldSpreadH = 1.25f;
      mWorldSpreadV = 0.45f;
      mWorldPxSize = 0.0075f;
      applyWorldLayout();
      saveState();
      setNoticeLocked("3D歌词设置已恢复默认", 2500);
    }
  } catch (...) {
    __android_log_print(ANDROID_LOG_WARN, kTag, "界面配置解析失败: %s=%s",
                        key.c_str(), value.c_str());
    return;
  }
  placePanel();
  __android_log_print(ANDROID_LOG_INFO, kTag, "界面配置: %s=%s", key.c_str(),
                      value.c_str());
}

void HudUi::applyWorldLayout() {
  musicmod::setWorldLayout(mWorldDist, mWorldLift, mWorldSpreadH,
                           mWorldSpreadV, mWorldPxSize);
  // 圆环范围：整块歌词只能落在 [内圈, 外圈] 之间，且不出屏。
  // 范围圈 UI 已删除。约束保留一个固定的小半径，只负责「歌词不压在准星/屏幕正中」。
  // 0.18 = 屏幕短边一半的 18%（1080 短边时约 97px）。
  musicmod::setWorldRing(0.18f, 1.30f);
  // 强度一起推：跑动时按它把字往后推，和距离是联动的。
  musicmod::setWorldAdaptiveStrength(mWorldAdaptiveStrength);
  musicmod::setWorldFollow(mWorldFollow);
  musicmod::setWorldFollowV(mFollowV);
  musicmod::setWorldKeepInView(mKeepInView);
}

// 面板滑块 0..1 → 实际参数。范围和模组菜单里的旧定义保持一致，
// 这样玩家以前存的数值仍然落在同一区间内。
// 游戏是否停在暂停界面。
// 单机暂停时 NormalTick 会停，所以用「距上次 tick 超过 250ms」判断。
// 多人服务器暂停世界不会停 tick，这种情况永远返回 false，
// 那种环境靠左下角的入口按钮手动打开面板。
bool HudUi::gamePausedNow() const {
  const long long t = musicmod::lastTickMs();
  if (t <= 0) {
    return false;  // 还没 tick 过（加载界面），不当作暂停
  }
  return nowMs() - t > 250;
}

// 把 tick 间隔写进文件，用来确认「游戏暂停时 tick 到底停不停」。
// 每隔约 1.5 秒记一行，只在文件不存在时创建，避免无限增长由外部清。
void HudUi::probePauseState() {
  static long long sLastProbe = 0;
  const long long now2 = nowMs();
  if (now2 - sLastProbe < 1500) {
    return;
  }
  sLastProbe = now2;
  if (mStatePath.empty()) {
    return;
  }
  std::string dir = mStatePath;
  const std::size_t slash = dir.find_last_of('/');
  if (slash != std::string::npos) {
    dir = dir.substr(0, slash + 1);
  } else {
    dir.clear();
  }
  std::ofstream out(dir + "pause_probe.log", std::ios::app);
  if (!out.is_open()) {
    return;
  }
  const long long lt = musicmod::lastTickMs();
  out << "now=" << now2 << " lastTick=" << lt
      << " gap=" << (lt > 0 ? (now2 - lt) : -1)
      << " paused=" << (gamePausedNow() ? 1 : 0) << "\n";
}

void HudUi::setWorldParamByRatio(int idx, float t) {
  t = std::min(1.0f, std::max(0.0f, t));
  switch (idx) {
  case 0:
    // 距离原来 1.5~6，玩家说「多调一点」，放宽到 1~10。
    mWorldDist = 1.0f + t * 9.0f;
    break;
  case 1:
    // 与滑块定义一致：0 ~ 1.5 格（相对准星避让线的额外抬高量）。
    mWorldLift = t * 1.5f;
    break;
  case 2:
    // 字号。索引必须与绘制侧 rows3 的排列严格一致。
    // rows3（4.2.0 删掉内外圈后）：
    //   0 距离 / 1 离准星高度 / 2 字号 / 3 自适应强度 / 4 3D歌词延迟
    // 这里以前还是旧的 7 行映射（case2=内圈 case3=外圈 case4=字号），
    // 于是拖「字号」改的是已删除的内圈半径，表现为「拖不动」。
    // 范围必须与滑块定义一致（0.0020 ~ 0.0300）。
    mWorldPxSize = 0.0020f + t * 0.0280f;
    break;
  case 3:
    // 自适应强度：0 等于关，由玩家自己决定跑起来退多远。
    mWorldAdaptiveStrength = t;
    mWorldAdaptive = (t > 0.01f);
    musicmod::setWorldAdaptiveStrength(mWorldAdaptiveStrength);
    break;
  default:
    // 索引 4（以及任何越界值）：3D 延迟 -500ms（提前）~ +500ms（更晚）
    mWorldLyricDelayMs = -500.0f + t * 1000.0f;
    break;
  }
  applyWorldLayout();
}

// 「恢复默认」：直接改内存 + 立刻推给渲染 + 立刻落盘。
// 这是玩家抱怨「点了什么都不会变」的那个按钮，现在走面板内部，
// 不经过宿主配置，所以不会再有回放覆盖的问题。
void HudUi::resetWorldDefaults() {
  mWorldDist = 3.0f;
  mWorldLift = 0.42f;
  mWorldSpreadH = 1.25f;
  mWorldSpreadV = 0.45f;
  mRingInner = 0.15f;
  mRingOuter = 1.30f;
  mWorldPxSize = 0.0075f;
  mWorldAdaptive = false;
  mWorldAdaptiveStrength = 0.4f;
  mWorldLyricDelayMs = 0.0f;
  mRevealWords = false;
  musicmod::setWorldRevealWords(false);
  mWorldThroughWall = false;
  mWorldFaceLock = false;
  applyWorldLayout();
  musicmod::setWorldAdaptive(false);
  musicmod::setWorldThroughWall(false);
  musicmod::setWorldFaceLock(false);
  saveState();
  setNoticeLocked("3D歌词已恢复默认", 2500);
  mDirty = true;
}

bool HudUi::autoPlayEnabled() {
  std::lock_guard<std::mutex> lock(mMutex);
  return mAutoPlayOnWorld;
}

bool HudUi::uploadCoverFrames(
    const std::vector<std::vector<unsigned char>> &frames, int width,
    int height) {
  if (mRegisterImage == nullptr || frames.empty() || width <= 0 ||
      height <= 0) {
    return false;
  }
  const std::size_t hash = hashBytes(frames.front());
  {
    std::lock_guard<std::mutex> lock(mMutex);
    if (mCoverReady && hash == mCoverHash && width == mCoverW &&
        height == mCoverH) {
      // 内容和当前显示的一模一样，跳过。打日志是为了区分两种情况：
      // 一是这张图和上一首真的是同一张（例如服务端给的默认封面），
      // 二是别的地方出了问题导致拿错图。没有日志就只能猜。
      __android_log_print(ANDROID_LOG_INFO, kTag,
                          "封面内容与当前相同, 跳过上传 hash=%zu", hash);
      coverLog("跳过上传: 内容与当前相同 hash=%zu", hash);
      return true;
    }
  }
  auto registerFn = reinterpret_cast<RegisterImageFn>(mRegisterImage);
  std::vector<std::string> ids;
  ids.reserve(frames.size());
  bool reusedExisting = false;
  for (std::size_t i = 0; i < frames.size(); ++i) {
    const std::string imageId = std::string(kCoverId) + "." +
                                std::to_string(hash) + "." +
                                std::to_string(i);
    const bool registered = registerFn(
        imageId.c_str(),
        std::span<const unsigned char>(frames[i].data(), frames[i].size()),
        width, height);
    bool known = false;
    {
      std::lock_guard<std::mutex> lock(mMutex);
      known = mRegisteredImages.count(imageId) > 0;
    }
    if (!registered) {
      // 实测：同一个 id 第二次注册必然返回 false（游戏层不接受重复注册）。
      // 但那张图在第一次成功时就已经在里面了，id 一直有效。
      // 只有我们自己成功注册过的 id 才允许这样复用；
      // 从没成功过的 id 失败就是真失败，不能假装成功。
      if (!known) {
        __android_log_print(
            ANDROID_LOG_WARN, kTag,
            "封面上传失败(registerImage 返回 false) 帧=%zu/%zu id=%s", i,
            frames.size(), imageId.c_str());
        coverLog("上传失败: registerImage=false 帧=%zu/%zu id=%s", i,
                 frames.size(), imageId.c_str());
        return false;
      }
      reusedExisting = true;
    } else if (!known) {
      std::lock_guard<std::mutex> lock(mMutex);
      mRegisteredImages.insert(imageId);
    }
    ids.push_back(imageId);
  }
  if (reusedExisting) {
    coverLog("上传: id 已存在, 直接复用(不重复注册) hash=%zu", hash);
  }
  {
    std::lock_guard<std::mutex> lock(mMutex);
    mCoverReady = true;
    mCoverIds = std::move(ids);
    mCoverId = mCoverIds.empty() ? std::string(kCoverId) : mCoverIds.front();
    mCoverRotationMs = 0;
    mLastCoverTickMs = nowMs();
    mCoverW = width;
    mCoverH = height;
    mCoverHash = hash;
    mDirty = true;
  }
  // 注意：ids 已经被 move 到 mCoverIds，此时 ids.size() 是 0，
  // 直接拿它打日志会写出「帧=0」这种误导信息。用 frames.size()。
  coverLog("上传成功: 帧=%zu 尺寸=%dx%d hash=%zu%s", frames.size(), width,
           height, hash, reusedExisting ? " (复用已存在id)" : "");
  return true;
}

bool HudUi::uploadAvatar(const std::vector<unsigned char> &rgba, int width,
                         int height) {
  if (mRegisterImage == nullptr || rgba.empty() || width <= 0 || height <= 0 ||
      rgba.size() < static_cast<std::size_t>(width) * height * 4) {
    return false;
  }
  const std::size_t hash = hashBytes(rgba);
  {
    std::lock_guard<std::mutex> lock(mMutex);
    if (mAvatarReady && hash == mAvatarHash && width == mAvatarW &&
        height == mAvatarH) {
      return true;
    }
  }
  auto registerFn = reinterpret_cast<RegisterImageFn>(mRegisterImage);
  const std::string imageId =
      std::string(kAvatarId) + "." + std::to_string(hash);
  const bool avatarRegistered =
      registerFn(imageId.c_str(),
                 std::span<const unsigned char>(rgba.data(), rgba.size()),
                 width, height);
  if (!avatarRegistered) {
    // 同封面：重复注册会被拒，但图已在游戏层里，同一个 id 可以直接复用。
    bool known = false;
    {
      std::lock_guard<std::mutex> lock(mMutex);
      known = mRegisteredImages.count(imageId) > 0;
    }
    if (!known) {
      return false;
    }
  } else {
    std::lock_guard<std::mutex> lock(mMutex);
    mRegisteredImages.insert(imageId);
  }
  {
    std::lock_guard<std::mutex> lock(mMutex);
    mAvatarReady = true;
    mAvatarImg = imageId;
    mAvatarW = width;
    mAvatarH = height;
    mAvatarHash = hash;
    mDirty = true;
  }
  __android_log_print(ANDROID_LOG_INFO, kTag, "头像已上传 %dx%d id=%s",
                      width, height, imageId.c_str());
  return true;
}

const std::string &HudUi::avatarId() const { return mAvatarImg; }

void HudUi::clearAvatar() {
  std::lock_guard<std::mutex> lock(mMutex);
  mAvatarReady = false;
  mAvatarImg = std::string(kAvatarId);
  mAvatarHash = 0;
  mDirty = true;
}

const std::string &HudUi::coverId() const {
  if (mCoverIds.empty()) {
    return mCoverId;
  }
  const std::size_t index = (mCoverRotationMs / 60) % mCoverIds.size();
  return mCoverIds[index];
}

bool HudUi::uploadCover(const std::vector<unsigned char> &rgba, int width,
                        int height) {
  return uploadCoverFrames({rgba}, width, height);
}

void HudUi::setLyric(const std::string &trackId, const std::string &text) {
  auto finish = [&](std::vector<LyricLine> lines) {
    // 过滤制作人名单：KRC/LRC 开头常带「作词: xxx」「编曲: xxx」，
    // 不过滤会被当成歌词滚出来。按关键词匹配，不区分大小写。
    static const char *kMetaKeys[] = {
        "作词", "作曲", "编曲", "制作人", "监制", "混音", "母带",
        "录音", "和声", "吉他", "贝斯", "鼓", "键盘", "弦乐",
        "出品", "发行", "统筹", "企划", "策划", "OP", "SP",
        "词：", "曲：", "词:", "曲:", "Lyricist", "Composer",
        "Arranger", "Producer", "Mixed", "Mastered"};
    lines.erase(
        std::remove_if(lines.begin(), lines.end(),
                       [](const LyricLine &line) {
                         if (line.text.empty()) {
                           return true;
                         }
                         for (const char *key : kMetaKeys) {
                           if (line.text.find(key) != std::string::npos) {
                             return true;
                           }
                         }
                         return false;
                       }),
        lines.end());
    std::sort(lines.begin(), lines.end(),
              [](const LyricLine &a, const LyricLine &b) {
                return a.timeMs < b.timeMs;
              });
    // 去掉相邻重复行。KRC 里同一句常被标注多次（分行或补时间戳），
    // 两行文字完全一样，视觉上就是「同一句出现两条」。
    // 保留第一条，把后面重复的起止时间并进去（延长首条的时长）。
    for (std::size_t i = 1; i < lines.size();) {
      if (lines[i].text == lines[i - 1].text) {
        const long long prevEnd =
            lines[i - 1].timeMs + std::max(0LL, lines[i - 1].durationMs);
        const long long curEnd =
            lines[i].timeMs + std::max(0LL, lines[i].durationMs);
        if (curEnd > prevEnd) {
          lines[i - 1].durationMs = curEnd - lines[i - 1].timeMs;
        }
        lines.erase(lines.begin() + static_cast<long>(i));
      } else {
        ++i;
      }
    }
    // 逐字宽度只在这里算一次；绘制时直接查表，不再每帧遍历字符。
    const float size = 20.0f * mFontScale;
    for (auto &line : lines) {
      line.charWidths.clear();
      line.charEndsPx.clear();
      line.totalWidth = 0.0f;
      if (line.chars.empty()) {
        line.totalWidth = estimateTextWidth(line.text, size);
        continue;
      }
      line.charWidths.reserve(line.chars.size());
      line.charEndsPx.reserve(line.chars.size());
      for (const auto &glyph : line.chars) {
        const float w = estimateTextWidth(glyph, size);
        line.charWidths.push_back(w);
        line.totalWidth += w;
        line.charEndsPx.push_back(line.totalWidth);
      }
    }
    // 诊断：打印首句的 glyph 粒度与时间戳，判断推色异常的原因。
    if (!lines.empty()) {
      const LyricLine &first = lines.front();
      std::string sample;
      for (std::size_t g = 0; g < first.chars.size() && g < 6; ++g) {
        sample += first.chars[g];
      }
      __android_log_print(ANDROID_LOG_INFO, kTag,
                          "歌词诊断 行数=%zu 首句glyph=%zu 前6字=[%s] "
                          "宽=%.0f timed=%d",
                          lines.size(), first.chars.size(), sample.c_str(),
                          first.totalWidth,
                          first.charStarts.size() == first.chars.size() ? 1 : 0);
      if (first.charStarts.size() >= 3) {
        __android_log_print(ANDROID_LOG_INFO, kTag,
                            "歌词诊断 时间戳 s0=%lld e0=%lld s1=%lld e1=%lld "
                            "s2=%lld e2=%lld",
                            first.charStarts[0], first.charEnds[0],
                            first.charStarts[1], first.charEnds[1],
                            first.charStarts[2], first.charEnds[2]);
      }
    }
    std::lock_guard<std::mutex> lock(mMutex);
    // 歌词是异步拉回来的，回来时可能已经切歌。
    // 不校验就会「歌和歌词对不上」：晚到的那份把新歌的歌词盖掉。
    //
    // 必须问引擎要当前曲目，不能用 mDisplayedId：
    // mDisplayedId 是在 refresh() 的 syncEngine 分支里更新的（约 160ms 一次），
    // 而 setLyric 是 main 线程拿到歌词后立刻调用，两者不同步，会漏判。
    const Track *curTrack =
        mEngine != nullptr ? mEngine->currentTrack() : nullptr;
    const std::string curId = curTrack != nullptr ? curTrack->id : std::string();
    if (!trackId.empty() && !curId.empty() && trackId != curId) {
      __android_log_print(ANDROID_LOG_INFO, kTag,
                          "歌词丢弃(期间切歌): %.16s 当前=%.16s",
                          trackId.c_str(), curId.c_str());
      return;
    }
    mLyricTrackId = trackId;
    mLyrics = std::move(lines);
    mCurrentLyric = 0;
    mDirty = true;
  };

  bool krc = false;
  for (std::size_t i = 0; i + 3 < text.size(); ++i) {
    if (text[i] == ']' && text[i + 1] == '<') {
      krc = true;
      break;
    }
  }
  if (krc) {
    std::vector<LyricLine> lines;
    std::size_t begin = 0;
    while (begin <= text.size()) {
      std::size_t end = text.find('\n', begin);
      if (end == std::string::npos) {
        end = text.size();
      }
      std::string line = text.substr(begin, end - begin);
      begin = end + 1;
      while (!line.empty() && (line.back() == '\r' || line.back() == ' ')) {
        line.pop_back();
      }
      if (line.size() < 5 || line[0] != '[') {
        continue;
      }
      const std::size_t headerEnd = line.find(']');
      if (headerEnd == std::string::npos) {
        continue;
      }
      const std::string header = line.substr(1, headerEnd - 1);
      const std::size_t comma = header.find(',');
      if (comma == std::string::npos) {
        continue;
      }
      long long lineStart = 0;
      long long lineDuration = 0;
      try {
        lineStart = std::stoll(header.substr(0, comma));
        lineDuration = std::stoll(header.substr(comma + 1));
      } catch (const std::exception &) {
        continue;
      }
      LyricLine parsed;
      parsed.timeMs = lineStart;
      parsed.durationMs = lineDuration;
      std::size_t pos = headerEnd + 1;
      while (pos < line.size()) {
        const std::size_t open = line.find('<', pos);
        if (open == std::string::npos) {
          break;
        }
        const std::size_t close = line.find('>', open + 1);
        if (close == std::string::npos) {
          break;
        }
        const std::string tag = line.substr(open + 1, close - open - 1);
        const std::size_t c1 = tag.find(',');
        const std::size_t c2 =
            c1 == std::string::npos ? std::string::npos : tag.find(',', c1 + 1);
        if (c1 == std::string::npos || c2 == std::string::npos) {
          break;
        }
        long long charOffset = 0;
        long long charDuration = 0;
        try {
          charOffset = std::stoll(tag.substr(0, c1));
          charDuration = std::stoll(tag.substr(c1 + 1, c2 - c1 - 1));
        } catch (const std::exception &) {
          break;
        }
        const std::size_t nextTag = line.find('<', close + 1);
        const std::size_t textEnd =
            nextTag == std::string::npos ? line.size() : nextTag;
        std::string glyph = line.substr(close + 1, textEnd - close - 1);
        pos = textEnd;
        if (glyph.empty()) {
          continue;
        }
        parsed.chars.push_back(glyph);
        parsed.text += glyph;
        parsed.charStarts.push_back(lineStart + charOffset);
        parsed.charEnds.push_back(lineStart + charOffset + charDuration);
      }
      if (!parsed.chars.empty()) {
        lines.push_back(std::move(parsed));
      }
    }
    finish(std::move(lines));
    return;
  }

  std::vector<LyricLine> lines;
  std::size_t begin = 0;
  bool timed = false;
  while (begin <= text.size()) {
    std::size_t end = text.find('\n', begin);
    if (end == std::string::npos) {
      end = text.size();
    }
    std::string line = text.substr(begin, end - begin);
    begin = end + 1;
    std::vector<long long> stamps;
    std::size_t pos = 0;
    while (pos < line.size() && line[pos] == '[') {
      const std::size_t close = line.find(']', pos + 1);
      if (close == std::string::npos) {
        break;
      }
      const std::string tag = line.substr(pos + 1, close - pos - 1);
      const std::size_t colon = tag.find(':');
      if (colon != std::string::npos && colon > 0) {
        try {
          const int minutes = std::stoi(tag.substr(0, colon));
          const std::string rest = tag.substr(colon + 1);
          const std::size_t dot = rest.find('.');
          const std::string secText =
              dot == std::string::npos ? rest : rest.substr(0, dot);
          const int seconds = std::stoi(secText);
          int fraction = 0;
          if (dot != std::string::npos) {
            std::string frac = rest.substr(dot + 1);
            if (frac.size() > 3) {
              frac.resize(3);
            }
            while (frac.size() < 3) {
              frac.push_back('0');
            }
            fraction = std::stoi(frac);
          }
          stamps.push_back(static_cast<long long>(minutes) * 60000 +
                           seconds * 1000 + fraction);
          timed = true;
        } catch (const std::exception &) {
        }
      }
      pos = close + 1;
    }
    std::string content = line.substr(pos);
    const std::size_t first = content.find_first_not_of(" \t\r");
    if (first == std::string::npos) {
      continue;
    }
    content = content.substr(first);
    for (long long stamp : stamps) {
      lines.push_back({stamp, 0, content, {}, {}, {}});
    }
    if (stamps.empty() && !timed) {
      lines.push_back({0, 0, content, {}, {}, {}});
    }
  }
  finish(std::move(lines));
}

void HudUi::clearCover() {
  std::lock_guard<std::mutex> lock(mMutex);
  mCoverReady = false;
}

void HudUi::setCoverLogPath(const std::string &path) {
  std::lock_guard<std::mutex> lock(mCoverLogMutex);
  mCoverLogPath = path;
}

void HudUi::coverLog(const char *fmt, ...) {
  char buf[256];
  va_list args;
  va_start(args, fmt);
  std::vsnprintf(buf, sizeof(buf), fmt, args);
  va_end(args);
  std::lock_guard<std::mutex> lock(mCoverLogMutex);
  // 写两份：一份在数据目录（模组自己用），一份在启动器的 minecraft 镜像目录。
  // 后者是外部可读的固定路径，出问题时能直接把文件捞出来看。
  // 数据目录属于应用私有，命令行没有权限读，只写那里等于白写。
  auto appendTo = [&](const std::string &path) {
    if (path.empty()) {
      return;
    }
    struct stat st {};
    if (::stat(path.c_str(), &st) == 0 && st.st_size > 64 * 1024) {
      ::remove(path.c_str());
    }
    std::ofstream out(path, std::ios::app);
    if (out) {
      out << nowMs() << " " << buf << "\n";
    }
  };
  appendTo(mCoverLogPath);
  static const char *kExternalLog =
      "/storage/emulated/0/Android/media/org.levimc.launcher/minecraft/"
      "MusicModData/cover_debug.log";
  if (mCoverLogPath != kExternalLog) {
    appendTo(kExternalLog);
  }
}

void HudUi::clearLyric() {
  std::lock_guard<std::mutex> lock(mMutex);
  mLyrics.clear();
  mCurrentLyric = 0;
  mLyricTrackId.clear();
  mDirty = true;
}

void HudUi::clearQr() {
  std::lock_guard<std::mutex> lock(mMutex);
  mQrReady = false;
  mQrZoom = false;
  mQrModules = 0;
  mQrPixels.clear();
  mDirty = true;
}

bool HudUi::uploadQr(const std::vector<unsigned char> &rgba, int width,
                     int height) {
  if (rgba.empty() || width <= 0 || height <= 0 ||
      rgba.size() < static_cast<std::size_t>(width) * height * 4) {
    return false;
  }
  const auto isDark = [&](int x, int y) {
    const std::size_t i =
        (static_cast<std::size_t>(y) * width + x) * 4;
    if (rgba[i + 3] < 128) {
      return false;
    }
    return rgba[i] + rgba[i + 1] + rgba[i + 2] < 384;
  };
  int minX = width, minY = height, maxX = -1, maxY = -1;
  for (int y = 0; y < height; ++y) {
    for (int x = 0; x < width; ++x) {
      if (isDark(x, y)) {
        minX = std::min(minX, x);
        minY = std::min(minY, y);
        maxX = std::max(maxX, x);
        maxY = std::max(maxY, y);
      }
    }
  }
  if (maxX < minX || maxY < minY) {
    return false;
  }
  // 左上角定位图案顶边是连续 7 个黑模块，用它推算单模块像素宽。
  int run = 0;
  for (int x = minX; x <= maxX && isDark(x, minY); ++x) {
    ++run;
  }
  if (run < 7) {
    return false;
  }
  const float pitch = static_cast<float>(run) / 7.0f;
  const int side = std::max(maxX - minX + 1, maxY - minY + 1);
  const int modules = static_cast<int>(std::lround(side / pitch));
  if (modules < 21 || modules > 57) {
    return false;
  }
  std::lock_guard<std::mutex> lock(mMutex);
  mQrCells.clear();
  mQrPixels = rgba;
  mQrW = width;
  mQrH = height;
  mQrMinX = minX;
  mQrMinY = minY;
  mQrPitch = pitch;
  mQrModules = modules;
  mQrReady = true;
  mDirty = true;
  return true;
}

bool HudUi::uploadQrUrl(const std::string &url) {
  if (url.empty()) {
    return false;
  }
  try {
    const qrcodegen::QrCode code = qrcodegen::QrCode::encodeText(
        url.c_str(), qrcodegen::QrCode::Ecc::MEDIUM);
    const int modules = code.getSize();
    if (modules < 21 || modules > 177) {
      return false;
    }
    std::vector<unsigned char> cells(
        static_cast<std::size_t>(modules) * modules, 0);
    for (int y = 0; y < modules; ++y) {
      for (int x = 0; x < modules; ++x) {
        cells[static_cast<std::size_t>(y) * modules + x] =
            code.getModule(x, y) ? 1 : 0;
      }
    }
    std::lock_guard<std::mutex> lock(mMutex);
    mQrCells.swap(cells);
    mQrPixels.clear();
    mQrModules = modules;
    mQrPitch = 0.0f;
    mQrReady = true;
    mDirty = true;
    __android_log_print(ANDROID_LOG_INFO, kTag,
                        "二维码按链接生成 模块=%d 链接长度=%zu", modules,
                        url.size());
    return true;
  } catch (const std::exception &error) {
    __android_log_print(ANDROID_LOG_WARN, kTag, "二维码生成失败: %s",
                        error.what());
    return false;
  }
}

bool HudUi::qrDarkAt(int row, int col) const {
  if (row < 0 || col < 0 || row >= mQrModules || col >= mQrModules) {
    return false;
  }
  if (!mQrCells.empty()) {
    return mQrCells[static_cast<std::size_t>(row) * mQrModules + col] != 0;
  }
  if (mQrPixels.empty() || mQrPitch <= 0.0f) {
    return false;
  }
  const int px = mQrMinX + static_cast<int>((col + 0.5f) * mQrPitch);
  const int py = mQrMinY + static_cast<int>((row + 0.5f) * mQrPitch);
  if (px < 0 || py < 0 || px >= mQrW || py >= mQrH) {
    return false;
  }
  const std::size_t pi = (static_cast<std::size_t>(py) * mQrW + px) * 4;
  return mQrPixels[pi + 3] >= 128 &&
         mQrPixels[pi] + mQrPixels[pi + 1] + mQrPixels[pi + 2] < 384;
}

void HudUi::setQrStatus(const std::string &text) {
  std::lock_guard<std::mutex> lock(mMutex);
  if (mQrMsg == text) {
    return;
  }
  mQrMsg = text;
  mDirty = true;
  __android_log_print(ANDROID_LOG_INFO, kTag, "登录状态: %s", text.c_str());
  // 顺手落一份到数据目录，日志被系统清掉也能复盘登录卡在哪一步。
  if (!mStatePath.empty()) {
    const std::size_t slash = mStatePath.find_last_of('/');
    if (slash != std::string::npos) {
      std::ofstream logFile(mStatePath.substr(0, slash) + "/qr_status.txt",
                            std::ios::app);
      if (logFile.is_open()) {
        std::time_t now = std::time(nullptr);
        char stamp[32] = {0};
        std::strftime(stamp, sizeof(stamp), "%m-%d %H:%M:%S",
                      std::localtime(&now));
        logFile << stamp << " " << text << "\n";
      }
    }
  }
}

int HudUi::takeQrRequest() { return mPendingQr.exchange(0); }

void HudUi::closeLogin() {
  std::lock_guard<std::mutex> lock(mMutex);
  mLoginPage = false;
  mSmsMode = false;
  mLoginField = 0;
  // 收起登录页时重置发码冷却，下次进来是干净的。
  mSmsSendState = 0;
  mSmsSendUntil = 0;
  mDirty = true;
}

void HudUi::requestQrRefresh() {
  // 调用方是二维码过期后的自动刷新。只有两个源有扫码流程。
  if (mMusicSource == "netease") {
    mPendingNeteaseLogin.store(1);
    return;
  }
  if (mMusicSource != "kugoucon") {
    // qq / kugou / local 没有扫码流程，这里不能再发酷狗的请求。
    return;
  }
  mPendingQr.store(1);
}

void HudUi::setSmsHint(const std::string &text) {
  std::lock_guard<std::mutex> lock(mMutex);
  if (mSmsHint == text) {
    return;
  }
  mSmsHint = text;
  mDirty = true;
}

void HudUi::setAccountStateFor(const std::string &src, bool loggedIn,
                               const std::string &label) {
  std::lock_guard<std::mutex> lock(mMutex);
  mLoggedInBySrc[src] = loggedIn;
  if (!label.empty()) {
    mUserLabelBySrc[src] = label;
  } else {
    mUserLabelBySrc.erase(src);
  }
  if (src == mMusicSource) {
    mLoggedIn = loggedIn;
    mUserLabel = label;
    mDirty = true;
  }
  __android_log_print(ANDROID_LOG_INFO, kTag,
                      "账号状态[%s](异步同步): 已登录=%d", src.c_str(),
                      loggedIn ? 1 : 0);
}

void HudUi::setAccountState(bool loggedIn, const std::string &label) {
  std::lock_guard<std::mutex> lock(mMutex);
  // 按源存放：账号不互通，酷狗的登录态不能带到网易云。
  // 酷狗音乐与概念版是同一个酷狗账号，统一记在 kugoucon 键上：
  // 否则在「酷狗音乐」源登录成功后写的是 kugou 键，而
  // currentLogged() / currentUserLabel() 读的是 kugoucon 键，
  // 界面会一直显示未登录，收藏页也当没登录处理。
  const std::string accKey =
      (mMusicSource == "kugou") ? std::string("kugoucon") : mMusicSource;
  mLoggedInBySrc[accKey] = loggedIn;
  if (!label.empty()) {
    mUserLabelBySrc[accKey] = label;
  } else {
    mUserLabelBySrc.erase(accKey);
  }
  if (mLoggedIn == loggedIn && mUserLabel == label) {
    return;
  }
  mLoggedIn = loggedIn;
  mUserLabel = label;
  mDirty = true;
  __android_log_print(ANDROID_LOG_INFO, kTag,
                      "账号状态[%s]: 已登录=%d 账号=%s", mMusicSource.c_str(),
                      loggedIn ? 1 : 0, label.c_str());
}

bool HudUi::currentLogged() const {
  if (mMusicSource == "netease") {
    return mNeteaseLogged.load();
  }
  if (mMusicSource == "kugou") {
    const auto it = mLoggedInBySrc.find("kugoucon");
    if (it != mLoggedInBySrc.end()) {
      return it->second;
    }
    return mLoggedIn;
  }
  if (mMusicSource == "qq") {
    const auto it = mLoggedInBySrc.find("qq");
    if (it != mLoggedInBySrc.end()) {
      return it->second;
    }
    return mLoggedIn;
  }
  return mLoggedIn;
}

std::string HudUi::currentUserLabel() const {
  const std::string key = (mMusicSource == "kugou") ? "kugoucon" : mMusicSource;
  const auto it = mUserLabelBySrc.find(key);
  if (it != mUserLabelBySrc.end()) {
    return it->second;
  }
  return mUserLabel;
}

bool HudUi::loggedInCurrent() const {
  // 网易云的登录态独立存在 mNeteaseLogged（扫码登录）。
  // 酷狗与酷狗概念版共用本地服务库，但各自在 mLoggedInBySrc 里有一份，
  // setMusicSource 时已把当前源那份镜像进 mLoggedIn。
  if (mMusicSource == "netease") {
    return mNeteaseLogged.load();
  }
  if (mMusicSource == "kugou") {
    // 酷狗音乐与酷狗概念版是同一个酷狗账号：概念版登录过，这里就算已登录。
    // 不再提示「网页版没有账号，请切概念版」—— 那是把同一账号当成了两个。
    const auto it = mLoggedInBySrc.find("kugoucon");
    if (it != mLoggedInBySrc.end()) {
      return it->second;
    }
    return mLoggedIn;
  }
  return mLoggedIn;
}

void HudUi::resetToRecommendTab() {
  std::lock_guard<std::mutex> lock(mMutex);
  mTab = Tab::Recommend;
  // 不再强置红心（0）：按当前歌源的记忆恢复，没有记忆就是「探索」（1）。
  {
    const auto itTab = mRecTabBySrc.find(mMusicSource);
    mRecTab = (itTab != mRecTabBySrc.end()) ? itTab->second : 1;
    const int maxTab = static_cast<int>(mRecTabNames.size()) - 1;
    if (mRecTab > maxTab || mRecTab < 0) {
      mRecTab = 0;
    }
  }
  mRecTabScroll = 0.0f;
  mListScroll = 0.0f;
  mQueueView = 0;
  mArtistView = 0;
  mAlbumView = 0;
  mFavView = 0;
  mTabAnimStartMs = nowMs();
  mDirty = true;
}

std::string HudUi::currentSourceName() const {
  for (int i = 0; i < kSourceCount; ++i) {
    if (mMusicSource == kSources[i].key) {
      return kSources[i].name;
    }
  }
  return "本地";
}

void HudUi::setMusicSource(const std::string &src) {
  std::lock_guard<std::mutex> lock(mMutex);
  mMusicSource = src;
  // 源面板的高亮读的是索引 mSrcIndex（默认 0 = 酷狗概念版），
  // 这里必须按 key 反查同步。否则启动恢复到网易云后，
  // 打开源面板仍高亮酷狗概念版，玩家照着点就真的切过去了，
  // 付费曲随即报「没有版权」。
  for (int i = 0; i < kSourceCount; ++i) {
    if (mMusicSource == kSources[i].key) {
      mSrcIndex = i;
      break;
    }
  }
  // 子页签按源：网易云没有「探索/小众」，只有推荐。
  // 三处绘制都读 mRecTabNames.size()，所以只换内容即可。
  if (src == "kugoucon") {
    // 概念版：红心来自内置收藏，探索/小众是它的关键词推荐。
    mRecTabNames = {"红心", "探索", "小众"};
  } else if (src == "kugou") {
    // 酷狗音乐（web 源）：推荐是精选 100 首，歌单是广场全部歌单，
    // 后面三个是真实榜单。
    mRecTabNames = {"推荐", "歌单", "热歌榜", "TOP500", "新歌榜"};
  } else if (src == "netease") {
    // 网易云的真实分类：推荐 / 每日推荐 / 热歌榜（3778678）/ 漫游。
    mRecTabNames = {"推荐", "每日推荐", "热歌榜", "漫游"};
  } else if (src == "qq") {
    // QQ 音乐当前只接了榜单（搜索接口 500、播放需登录）。
    mRecTabNames = {"热歌榜"};
  } else if (src == "local") {
    // 本地源没有推荐、没有榜单：这一页就是目录里的播放列表。
    mRecTabNames = {"本地音乐"};
  } else {
    mRecTabNames = {"推荐"};
  }
  // 子页签按歌源记忆：每个源记住自己上次停在哪一页。
  // 没有记忆时默认「探索」（序号 1）；换源各自独立。
  {
    const auto itTab = mRecTabBySrc.find(src);
    mRecTab = (itTab != mRecTabBySrc.end()) ? itTab->second : 1;
    const int maxTab = static_cast<int>(mRecTabNames.size()) - 1;
    if (mRecTab > maxTab || mRecTab < 0) {
      // 记忆值超出当前源的页签数（比如从 5 页签的源切过来）就落到第一页。
      mRecTab = 0;
    }
  }
  mRecTabScroll = 0.0f;
  // 镜像切换到该源自己的登录态；没登录过就是未登录。
  const auto it = mLoggedInBySrc.find(src);
  mLoggedIn = (it != mLoggedInBySrc.end()) ? it->second : false;
  const auto itLabel = mUserLabelBySrc.find(src);
  mUserLabel = (itLabel != mUserLabelBySrc.end()) ? itLabel->second
                                                  : std::string();
  mDirty = true;
  // 切源立刻落盘。放在这里而不是调用点：任何路径改源都会存，
  // 不会再出现「切了又变回去」。
  saveState();
  __android_log_print(ANDROID_LOG_INFO, kTag, "切换音源[%s] 已登录=%d",
                      src.c_str(), mLoggedIn ? 1 : 0);
}

std::string HudUi::musicSource() const {
  std::lock_guard<std::mutex> lock(mMutex);
  return mMusicSource;
}

std::string HudUi::neteaseCookie() const {
  std::lock_guard<std::mutex> lock(mMutex);
  return mNeteaseCookie;
}

std::string HudUi::localDir() const {
  std::lock_guard<std::mutex> lock(mMutex);
  return mLocalDir;
}

void HudUi::setLocalDir(const std::string &dir) {
  std::lock_guard<std::mutex> lock(mMutex);
  mLocalDir = dir;
  mDirty = true;
}

void HudUi::reloadSourceUi() {
  // 先取一次当前值（加锁），再走 setMusicSource（也加锁）。
  // 两次加锁是顺序执行，不会死锁。
  const std::string src = musicSource();
  setMusicSource(src);
}

void HudUi::focusSearchTab() {
  std::lock_guard<std::mutex> lock(mMutex);
  mTab = Tab::Search;
  mTabAnimStartMs = nowMs();
  mQueueView = 0;
  mArtistView = 0;
  mAlbumView = 0;
  mDirty = true;
}

std::string HudUi::takeLocalDirRequest() {
  std::lock_guard<std::mutex> lock(mMutex);
  if (mPendingLocalScan.exchange(0) == 0) {
    return {};
  }
  const std::string out = mLocalDirPending;
  mLocalDirPending.clear();
  return out;
}

void HudUi::setNeteaseCookie(const std::string &ck) {
  std::lock_guard<std::mutex> lock(mMutex);
  mNeteaseCookie = ck;
  mNeteaseLogged.store(!ck.empty());
  mDirty = true;
}

void HudUi::persistState() {
  std::lock_guard<std::mutex> lock(mMutex);
  saveState();
}

int HudUi::takeLogoutRequest() { return mPendingLogout.exchange(0); }

void HudUi::requestLogout() {
  std::lock_guard<std::mutex> lock(mMutex);
  mLogoutConfirm = true;
  mDirty = true;
}

void HudUi::confirmLogout() {
  std::lock_guard<std::mutex> lock(mMutex);
  mLogoutConfirm = false;
  mPendingLogout.store(1);
  mDirty = true;
}

void HudUi::cancelLogout() {
  std::lock_guard<std::mutex> lock(mMutex);
  mLogoutConfirm = false;
  mDirty = true;
}

int HudUi::takeVipRequest() { return mPendingVip.exchange(0); }

void HudUi::setTrackAccess(int fee, long long startMs, long long endMs) {
  std::lock_guard<std::mutex> lock(mMutex);
  if (fee == mTrackFee && startMs == mAccessStartMs && endMs == mAccessEndMs) {
    return;
  }
  mTrackFee = fee;
  mAccessStartMs = startMs;
  mAccessEndMs = endMs;
  mDirty = true;
  __android_log_print(ANDROID_LOG_INFO, kTag, "可听区间 fee=%d start=%lld end=%lld",
                      fee, startMs, endMs);
}

int HudUi::takeAdVipRequest() { return mPendingAdVip.exchange(0); }

void HudUi::setListTracks(const std::vector<Track> &tracks) {
  std::lock_guard<std::mutex> lock(mMutex);
  mShownTracks = tracks;
  mTrackTitles.clear();
  mTrackArtists.clear();
  mTrackIds.clear();
  mTrackTitles.reserve(tracks.size());
  mTrackArtists.reserve(tracks.size());
  mTrackIds.reserve(tracks.size());
  for (const auto &track : tracks) {
    mTrackTitles.push_back(track.title);
    mTrackArtists.push_back(track.artist);
    mTrackIds.push_back(track.id);
  }
  mTrackCount = tracks.size();
  mManualList = true;
  // 诊断：把列表首曲 id 打出来，与「收藏集合样本」对比即可判断
  // 心形显示不准是「id 不匹配」还是「集合不对」。
  __android_log_print(ANDROID_LOG_INFO, kTag, "列表更新: %zu 首 首曲id=%s",
                      mTrackIds.size(),
                      mTrackIds.empty() ? "-" : mTrackIds.front().c_str());
  // 数据真的变了就重放滑入动画。
  // 原来动画只在点击时触发，但子分类数据是异步拉取的：
  // 第一次点「探索」时缓存为空，列表瞬间清空，动画在空列表上播，看不见。
  // 改到这里触发，等数据到达再播，视觉上就对了。
  if (!tracks.empty()) {
    mRecTabAnimStartMs = nowMs();
    mDirty = true;
  }
  mListScroll = 0.0f;
  mDirty = true;
}

int HudUi::currentTab() const { return static_cast<int>(mTab); }

// 进入新世界时把界面状态复位。
// 面板的页签是常驻内存的，退出存档再进新存档时 so 并不会卸载，
// 于是「上次停在哪个页」会被带进新存档，表现为第一次打开大面板
// 总是落在「我的」。这里在检测到进入世界时统一复位。
void HudUi::resetForNewWorld() {
  std::lock_guard<std::mutex> lock(mMutex);
  mFirstExpandPending.store(true);
  // 进新世界也按记忆恢复子页签，不再强置红心。
  const int wantRec = [this] {
    const auto itTab = mRecTabBySrc.find(mMusicSource);
    const int want = (itTab != mRecTabBySrc.end()) ? itTab->second : 1;
    const int maxTab = static_cast<int>(mRecTabNames.size()) - 1;
    return (want > maxTab || want < 0) ? 0 : want;
  }();
  if (mTab != Tab::Recommend || mQueueView != 0 || mFavView != 0 ||
      mRecTab != wantRec || mAlbumView != 0 || mArtistView != 0) {
    mTab = Tab::Recommend;
    mQueueView = 0;
    mFavView = 0;
    mRecTab = wantRec;
    mAlbumView = 0;
    mArtistView = 0;
    mTabAnimFrom = 0;
    mDirty = true;
    __android_log_print(ANDROID_LOG_INFO, kTag, "进入新世界: 界面状态复位");
  }
  // 进世界后必须主动按当前子页签加载一次，否则首次打开是空列表（黑）。
  mRecReloadPending.store(1);
  // 进入世界后恢复记忆的大面板。
  if (mModeWantedExpanded) {
    mModeWantedExpanded = false;
    mMode = Mode::Expanded;
    placePanel();
    __android_log_print(ANDROID_LOG_INFO, kTag, "形态记忆: 进世界, 恢复大面板");
  }
}

void HudUi::setTrackSelectHandler(std::function<void(int, int)> handler) {
  std::lock_guard<std::mutex> lock(mMutex);
  mTrackSelectHandler = std::move(handler);
}

void HudUi::setTabChangeHandler(std::function<void(int)> handler) {
  std::lock_guard<std::mutex> lock(mMutex);
  mTabChangeHandler = std::move(handler);
}

void HudUi::setSmsSendState(int state, const std::string &hint) {
  std::lock_guard<std::mutex> lock(mMutex);
  mSmsSendState = state;
  if (state == 2 && nowMs() >= mSmsSendUntil) {
    // 成功但还没进冷却时补一个 60 秒。
    mSmsSendUntil = nowMs() + 60000;
  }
  if (!hint.empty()) {
    mSmsHint = hint;
  }
  mDirty = true;
}

void HudUi::setLoginSendHandler(std::function<void()> handler) {
  std::lock_guard<std::mutex> lock(mMutex);
  mLoginSendHandler = std::move(handler);
}

void HudUi::setLoginSubmitHandler(std::function<void()> handler) {
  std::lock_guard<std::mutex> lock(mMutex);
  mLoginSubmitHandler = std::move(handler);
}

void HudUi::updateArtistInfo(const ArtistInfo &info) {
  std::lock_guard<std::mutex> lock(mMutex);
  if (!info.name.empty()) {
    mArtistInfo.name = info.name;
  }
  if (!info.avatar.empty()) {
    mArtistInfo.avatar = info.avatar;
  }
  if (info.songCount > 0) {
    mArtistInfo.songCount = info.songCount;
  }
  if (info.albumCount > 0) {
    mArtistInfo.albumCount = info.albumCount;
  }
  mDirty = true;
  __android_log_print(ANDROID_LOG_INFO, kTag, "歌手资料回填 名字=%s",
                      mArtistInfo.name.c_str());
}

void HudUi::setSearchAlbums(const std::vector<AlbumInfo> &list) {
  std::lock_guard<std::mutex> lock(mMutex);
  mSearchAlbums = list;
  mListScroll = 0.0f;
  mDirty = true;
  __android_log_print(ANDROID_LOG_INFO, kTag, "搜索专辑 %zu 张",
                      mSearchAlbums.size());
}

void HudUi::setSearchArtists(const std::vector<ArtistInfo> &list) {
  std::lock_guard<std::mutex> lock(mMutex);
  mSearchArtists = list;
  mListScroll = 0.0f;
  mDirty = true;
  __android_log_print(ANDROID_LOG_INFO, kTag, "搜索歌手 %zu 位",
                      mSearchArtists.size());
}

void HudUi::enterArtist(const ArtistInfo &artist) {
  std::lock_guard<std::mutex> lock(mMutex);
  mArtistInfo = artist;
  mArtistView = 1;
  mArtistTab = 0;
  mArtistAlbums.clear();
  mListScroll = 0.0f;
  mDirty = true;
  __android_log_print(ANDROID_LOG_INFO, kTag, "进入歌手页 %s id=%s",
                      artist.name.c_str(), artist.id.c_str());
}

// 已持锁版本：只做状态变更，不再加锁。
// 触摸路径（handleTouchLocked）必须调这个，否则同一线程二次加锁会死锁。
void HudUi::enterAlbumView() {
  std::lock_guard<std::mutex> lock(mMutex);
  mAlbumView = 1;
  mAlbumOpenName = mPendingAlbumName;
  mListScroll = 0.0f;
  // 这一层没有输入框，别让键盘继续往看不见的地方打字。
  mInputActive = false;
  mDirty = true;
}

void HudUi::exitAlbumView() {
  std::lock_guard<std::mutex> lock(mMutex);
  mAlbumView = 0;
  mAlbumOpenName.clear();
  mListScroll = 0.0f;
  mDirty = true;
}

int HudUi::takePendingPlayNext() { return mPendingPlayNext.exchange(-1); }

void HudUi::setFavoriteIds(const std::set<std::string> &ids) {
  std::lock_guard<std::mutex> lock(mMutex);
  // 写进当前源的桶：酷狗的收藏不能覆盖网易云的。
  std::set<std::string> &bucket = mFavIdsBySrc[mMusicSource];
  bucket.clear();
  for (const auto &raw : ids) {
    if (raw.empty()) {
      continue;
    }
    bucket.insert(lowerHash(raw));
  }
  mDirty = true;
  __android_log_print(ANDROID_LOG_INFO, kTag,
                      "收藏集合[%s] 已更新: %zu 首 样本=%s",
                      mMusicSource.c_str(), bucket.size(),
                      bucket.empty() ? "-" : bucket.begin()->c_str());
}

void HudUi::setTrackFavoritedById(const std::string &id, bool favorited) {
  if (id.empty()) {
    return;
  }
  std::lock_guard<std::mutex> lock(mMutex);
  const std::string key = lowerHash(id);
  std::set<std::string> &bucket = mFavIdsBySrc[mMusicSource];
  if (favorited) {
    bucket.insert(key);
  } else {
    bucket.erase(key);
  }
  mDirty = true;
}

void HudUi::markSourceSwitch() {
  std::lock_guard<std::mutex> lock(mMutex);
  std::string old = "酷狗";
  for (int i = 0; i < kSourceCount; ++i) {
    if (mMusicSource == kSources[i].key) {
      old = kSources[i].name;
      break;
    }
  }
  mPrevSourceName = old;
  mSrcSwitchAtMs = nowMs();
  mDirty = true;
}

float HudUi::listSlideOffset() const {
  if (mSrcSwitchAtMs <= 0) {
    return 0.0f;
  }
  const long long el = nowMs() - mSrcSwitchAtMs;
  if (el < 0 || el >= 300) {
    return 0.0f;
  }
  const float t = static_cast<float>(el) / 300.0f;
  const float inv = 1.0f - t;
  const float e = 1.0f - inv * inv * inv; // easeOutCubic
  return 260.0f * (1.0f - e);
}

bool HudUi::isTrackFavorited(const std::string &id) {
  if (id.empty()) {
    return false;
  }
  std::lock_guard<std::mutex> lock(mMutex);
  const auto it = mFavIdsBySrc.find(mMusicSource);
  return it != mFavIdsBySrc.end() && it->second.count(lowerHash(id)) > 0;
}

bool HudUi::rowFavoritedLocked(std::size_t index) const {
  // 调用方已持界面锁。队列视图查队列，其余查浏览列表。
  std::string id;
  if (mQueueView == 1) {
    if (index < mQueueTracks.size()) {
      id = mQueueTracks[index].id;
    }
  } else if (index < mTrackIds.size()) {
    id = mTrackIds[index];
  }
  // 调用方已持锁：只查当前源那一桶。
  const auto it = mFavIdsBySrc.find(mMusicSource);
  return !id.empty() && it != mFavIdsBySrc.end() &&
         it->second.count(lowerHash(id)) > 0;
}

void HudUi::toggleQueueView() {
  std::lock_guard<std::mutex> lock(mMutex);
  mQueueView = (mQueueView == 1) ? 0 : 1;
  // 切换时要拿一次最新的引擎队列。
  mQueueSyncRequest.store(1);
  mListScroll = 0.0f;
  mDirty = true;
  __android_log_print(ANDROID_LOG_INFO, kTag, "播放队列侧栏: %s",
                      mQueueView == 1 ? "打开" : "关闭");
}

void HudUi::toggleQueueViewLocked() {
  mQueueView = (mQueueView == 1) ? 0 : 1;
  mQueueSyncRequest.store(1);
  mListScroll = 0.0f;
  mDirty = true;
  __android_log_print(ANDROID_LOG_INFO, kTag, "播放队列侧栏: %s",
                      mQueueView == 1 ? "打开" : "关闭");
}

void HudUi::setQueueTracks(const std::vector<Track> &tracks) {
  std::lock_guard<std::mutex> lock(mMutex);
  mQueueTracks = tracks;
  mDirty = true;
}

int HudUi::takeQueueSyncRequest() { return mQueueSyncRequest.exchange(0); }

void HudUi::showPlayQueue() {
  std::lock_guard<std::mutex> lock(mMutex);
  mAlbumView = 0;
  mAlbumOpenName.clear();
  // 退出歌手页与搜索的卡片分类，统一回到「歌曲行」。
  mArtistView = 0;
  mArtistAlbums.clear();
  mSearchKind = 0;
  mListScroll = 0.0f;
  mDirty = true;
}

bool HudUi::listShowsTracksLocked() const {
  if (mQueueView == 1) {
    // 队列视图在「我的」页也要显示播放列表：那页的设置项此时整体让路，
    // 左半边只剩队列。原来这里 return false，导致在我的页开队列是空白。
    return true;
  }
  if (mTab == Tab::Mine) {
    return false;  // 「我的」页是设置项，没有歌曲列表
  }
  // 队列视图必须优先判定：从收藏页打开播放列表时，左栏要显示队列歌曲，
  // 不是歌单卡片。原来这里没排除 mQueueView，于是标题换成「播放列表」、
  // 下面却还是歌单卡片，队列一行都不画 —— 用户看到的就是"坏掉了"。
  if (mTab == Tab::Favorites && mFavView == 0 && mQueueView == 0) {
    return false;  // 收藏页第一层是歌单卡片
  }
  if (mTab == Tab::Search && mAlbumView == 1) {
    return true;  // 专辑歌曲层
  }
  if (mArtistView == 1 && mArtistTab == 1) {
    return false;  // 歌手页的专辑子标签
  }
  if (mTab == Tab::Search && mArtistView == 0 && mSearchKind != 0) {
    return false;  // 搜索页的专辑/歌手分类
  }
  return true;
}

void HudUi::exitArtistLocked() {
  mArtistView = 0;
  mArtistAlbums.clear();
  // 退出歌手页时必须一并退出专辑层，否则下次进来还停在上次的专辑里。
  mAlbumView = 0;
  mAlbumOpenName.clear();
  mListScroll = 0.0f;
  mDirty = true;
}

void HudUi::exitArtist() {
  std::lock_guard<std::mutex> lock(mMutex);
  exitArtistLocked();
}

void HudUi::setArtistAlbums(const std::vector<AlbumInfo> &list) {
  std::lock_guard<std::mutex> lock(mMutex);
  mArtistAlbums = list;
  mArtistTab = 1;
  mListScroll = 0.0f;
  mDirty = true;
  __android_log_print(ANDROID_LOG_INFO, kTag, "歌手专辑 %zu 张",
                      mArtistAlbums.size());
}

std::string HudUi::takeOpenAlbumRequest() {
  std::lock_guard<std::mutex> lock(mMutex);
  const std::string id = mPendingAlbumId;
  mPendingAlbumId.clear();
  return id;
}

void HudUi::setFavoritePlaylists(const std::vector<PlaylistInfo> &list) {
  std::lock_guard<std::mutex> lock(mMutex);
  mFavPlaylists = list;
  // 重新拉到歌单列表时回到第一层，避免停留在已失效的歌单里。
  mFavView = 0;
  mListScroll = 0.0f;
  mDirty = true;
  __android_log_print(ANDROID_LOG_INFO, kTag, "收藏页歌单数=%zu",
                      mFavPlaylists.size());
}

std::string HudUi::takeOpenPlaylistRequest() {
  std::lock_guard<std::mutex> lock(mMutex);
  const std::string id = mPendingOpenPlaylist;
  mPendingOpenPlaylist.clear();
  return id;
}

void HudUi::enterFavoritePlaylist(const std::string &id,
                                  const std::string &name) {
  mNoMoreTracks = false;
  mMoreTracksAtMs = 0;
  std::lock_guard<std::mutex> lock(mMutex);
  mFavOpenId = id;
  mFavOpenName = name;
  mFavView = 1;
  mListScroll = 0.0f;
  mDirty = true;
  __android_log_print(ANDROID_LOG_INFO, kTag, "进入歌单 %s listid=%s",
                      name.c_str(), id.c_str());
}

// 已持锁版本，理由同 exitArtistLocked。
void HudUi::exitFavoritePlaylistLocked() {
  mFavView = 0;
  mFavOpenId.clear();
  mFavOpenName.clear();
  mListScroll = 0.0f;
  mDirty = true;
}

void HudUi::exitFavoritePlaylist() {
  std::lock_guard<std::mutex> lock(mMutex);
  exitFavoritePlaylistLocked();
}

void HudUi::setFavoriteToggleHandler(
    std::function<void(const std::string &)> handler) {
  std::lock_guard<std::mutex> lock(mMutex);
  mFavoriteToggleHandler = std::move(handler);
}

void HudUi::setFavoriteState(bool favorited, const std::string &trackId) {
  std::lock_guard<std::mutex> lock(mMutex);
  // 只接受当前曲目的结果。异步查询晚到时曲目可能已经换了，
  // 直接覆盖会让新歌被标成上一首的收藏状态。
  if (!trackId.empty() && !mFavoriteTrackId.empty() &&
      trackId != mFavoriteTrackId) {
    return;
  }
  if (mTrackFavorited != favorited) {
    mTrackFavorited = favorited;
    mDirty = true;
  }
}

std::string HudUi::takeFavoriteQuery() {
  if (mFavoriteQueryPending.exchange(0) == 0) {
    return {};
  }
  std::lock_guard<std::mutex> lock(mMutex);
  return mFavoriteTrackId;
}

void HudUi::toggleFavoriteOnCurrent() {
  std::string trackId;
  {
    std::lock_guard<std::mutex> lock(mMutex);
    trackId = mFavoriteTrackId;
  }
  if (trackId.empty()) {
    setNotice("还没有播放中的歌曲", 2000);
    return;
  }
  std::function<void(const std::string &)> handler;
  {
    std::lock_guard<std::mutex> lock(mMutex);
    handler = mFavoriteToggleHandler;
  }
  if (!handler) {
    setNotice("收藏功能未就绪", 2000);
    return;
  }
  // 必须锁外调用：它会联网，持锁会卡住绘制线程。
  handler(trackId);
}

void HudUi::setMenuChecker(std::function<bool()> checker) {
  std::lock_guard<std::mutex> lock(mMutex);
  mMenuChecker = std::move(checker);
}
void HudUi::setPauseChecker(std::function<bool()> checker) {
  std::lock_guard<std::mutex> lock(mMutex);
  mPauseChecker = std::move(checker);
}

std::string HudUi::loginPhone() {
  std::lock_guard<std::mutex> lock(mMutex);
  return mLoginPhone;
}

std::string HudUi::loginCode() {
  std::lock_guard<std::mutex> lock(mMutex);
  return mLoginCode;
}

void HudUi::setStatePath(const std::string &path) {
  mStatePath = path;
  // 诊断文件放在状态文件同目录，和 world_mesh.log 一样方便读。
  if (gMarqueeLog == nullptr && !mStatePath.empty()) {
    std::string dir = mStatePath;
    const std::size_t slash = dir.find_last_of('/');
    if (slash != std::string::npos) {
      dir = dir.substr(0, slash);
    }
    gMarqueeLog = std::fopen((dir + "/marquee.log").c_str(), "w");
    // touch.log 永久关闭（4.2.2）。
    //
    // 全工程有 8 个 gTouchLog 写点，全部带 fflush，全部在全局触摸回调
    // handleTouchLocked 的路径上。其中「进度条未命中」那条只要
    // mMode == Mode::Mini && mShowProgress 就会触发——也就是玩家在迷你条
    // 形态下点任何非进度条位置（包括跳跃键、攻击键等游戏按钮）都会
    // 写一行并 fflush 到 /sdcard。
    //
    // FUSE 上一次 fflush 几十毫秒，快速连点时触摸回调耗时累积，
    // 系统侧输入事件队列积压后被合并，表现就是「按太快合成一个」。
    //
    // 保持 gTouchLog == nullptr，8 个写点自动全部失效。
    // 判定逻辑、返回值一律不动，纯消除同步写盘。
  }
  loadState();
  // config.json 是「启动器里的模组配置」，优先级高于 ui.json：
  // 玩家在 LeviLauncher 里把语言改成 English，重开游戏即生效。
  loadLanguageFromModConfig();
}

// 读取 mod 自带的 config/config.json 里的 language。
// 路径由 mStatePath 反推：.../mods/<modId>/data/ui.json
//   -> .../mods/<modId>/config/config.json
// 只做极简解析，够用即可；解析失败就保持中文。
void HudUi::loadLanguageFromModConfig() {
  if (mStatePath.empty()) {
    return;
  }
  std::string dir = mStatePath;
  for (int i = 0; i < 2; ++i) {   // 去掉 ui.json 和 data
    const std::size_t pos = dir.find_last_of('/');
    if (pos == std::string::npos) {
      return;
    }
    dir = dir.substr(0, pos);
  }
  // 多路径候选：正常是 <mod>/config/config.json；
  // 万一宿主给的 dataDir 多/少一层，另外两条也能兜住。
  std::ifstream in;
  bool opened = false;
  for (const char *rel : {"/config/config.json", "/../config/config.json",
                          "/config.json"}) {
    in.clear();
    in.open(dir + rel);
    if (in.is_open()) {
      opened = true;
      __android_log_print(ANDROID_LOG_INFO, kTag, "语言配置: %s",
                          (dir + rel).c_str());
      break;
    }
  }
  if (!opened) {
    __android_log_print(ANDROID_LOG_INFO, kTag,
                        "未找到 config.json，界面保持中文");
    return;
  }
  std::string line;
  bool found = false;
  bool en = false;
  while (std::getline(in, line)) {
    const std::size_t k = line.find("\"language\"");
    if (k == std::string::npos) {
      continue;
    }
    const std::size_t c = line.find(':', k);
    if (c == std::string::npos) {
      continue;
    }
    const std::size_t q1 = line.find('"', c);
    if (q1 == std::string::npos) {
      continue;
    }
    const std::size_t q2 = line.find('"', q1 + 1);
    if (q2 == std::string::npos) {
      continue;
    }
    const std::string v = line.substr(q1 + 1, q2 - q1 - 1);
    en = (v == "en" || v == "English" || v == "english");
    found = true;
  }
  if (!found) {
    return;
  }
  mEnglish.store(en);
  gUiEnglish.store(en);
  __android_log_print(ANDROID_LOG_INFO, kTag, "界面语言: %s (config.json)",
                      en ? "en" : "zh");
}

void HudUi::loadState() {
  if (mStatePath.empty()) {
    return;
  }
  std::ifstream input(mStatePath);
  if (!input.is_open()) {
    return;
  }
  std::string line;
  int lineNo = 0;
  int keyCount = 0;
  __android_log_print(ANDROID_LOG_INFO, kTag, "loadState 开始: %s",
                      mStatePath.c_str());
  while (std::getline(input, line)) {
    ++lineNo;
    const std::size_t eq = line.find('=');
    if (eq == std::string::npos) {
      continue;
    }
    const std::string key = line.substr(0, eq);
    const std::string value = line.substr(eq + 1);
    ++keyCount;
    try {
      if (key == "miniX") {
        mMiniX = std::stof(value);
      } else if (key == "miniY") {
        mMiniY = std::stof(value);
      } else if (key == "ballX") {
        mBallX = std::stof(value);
      } else if (key == "ballY") {
        mBallY = std::stof(value);
      } else if (key == "hasBall") {
        mHasBallPos = (value == "1");
      } else if (key == "mode") {
        int mode = std::stoi(value);
        // 3 = Bar（单行迷你条，新增）。
        // 2 = Ball（圆球）已废弃，旧存档读到就迁移成 Bar，否则玩家
        // 更新后会落进一个不再绘制的形态，面板直接消失。
        if (mode == 2) {
          mode = 3;
        }
        if (mode >= 0 && mode <= 3) {
          mMode = static_cast<Mode>(mode);
        }
      } else if (key == "panelAlpha") {
        mPanelAlpha = std::min(1.0f, std::max(0.1f, std::stof(value)));
      } else if (key == "worldDist") {
        mWorldDist = std::min(10.0f, std::max(1.0f, std::stof(value)));
      } else if (key == "worldLift") {
        mWorldLift = std::min(1.5f, std::max(0.0f, std::stof(value)));
      } else if (key == "worldSpreadH") {
        mWorldSpreadH = std::min(1.4f, std::max(0.0f, std::stof(value)));
      } else if (key == "worldSpreadV") {
        mWorldSpreadV = std::min(1.5f, std::max(0.0f, std::stof(value)));
      } else if (key == "ringInner") {
        mRingInner = std::min(1.5f, std::max(0.0f, std::stof(value)));
      } else if (key == "ringOuter") {
        mRingOuter = std::min(1.5f, std::max(0.0f, std::stof(value)));
      } else if (key == "ringDraw") {
        mRingDraw = (value == "1");
      } else if (key.rfind("recTab_", 0) == 0) {
        // 子页签记忆：recTab_<源key>
        try {
          mRecTabBySrc[key.substr(7)] = std::stoi(value);
        } catch (...) {
        }
      } else if (key == "floatLyric") {
        mFloatLyric = (value == "1");
      } else if (key == "floatX") {
        mFloatX = std::stof(value);
      } else if (key == "floatY") {
        mFloatY = std::stof(value);
      } else if (key == "worldAdaptive") {
        mWorldAdaptive = (value == "1");
      } else if (key == "worldFollow") {
        mWorldFollow = (value == "1");
      } else if (key == "worldFollowV") {
        mFollowV = (value == "1");
      } else if (key == "worldKeepInView") {
        mKeepInView = (value == "1");
      } else if (key == "worldPxSize") {
        mWorldPxSize = std::min(0.030f, std::max(0.0020f, std::stof(value)));
      } else if (key == "showCover") {
        mShowCover = (value == "1");
      } else if (key == "showProgress") {
        mShowProgress = (value == "1");
      } else if (key == "autoPlay") {
        mAutoPlayOnWorld = (value == "1");
      } else if (key == "english") {
        mEnglish.store(value == "1");
      } else if (key == "volume") {
        mVolume = std::min(1.0f, std::max(0.0f, std::stof(value)));
      } else if (key == "themeMode") {
        const int mode = std::stoi(value);
        if (mode >= 0 && mode <= 2) {
          mThemeMode = mode;
          mAppliedNight = -1;  // 强制下一帧重套配色
        }
      } else if (key == "alphaMini") {
        mAlphaMini = std::stof(value);
      } else if (key == "alphaBar") {
        mAlphaBar = std::stof(value);
      } else if (key == "disableMini") {
        mDisableMini = (value == "1");
      } else if (key == "floatingLyric") {
        mShowFloatingLyric = (value == "1");
      } else if (key == "uploadListen") {
        mUploadListen.store(value == "1");
      } else if (key == "prefLevel") {
        // 推送强度：原来只写不读，每次升级都回到默认值。
        const int level = std::stoi(value);
        if (level >= 0 && level <= 2) {
          mPrefLevel.store(level);
        }
      } else if (key == "worldThroughWall") {
        mWorldThroughWall = (value == "1");
      } else if (key == "faceLock") {
        mWorldFaceLock = (value == "1");
      } else if (key == "worldAdaptiveStrength") {
        mWorldAdaptiveStrength =
            std::min(1.0f, std::max(0.0f, std::stof(value)));
      } else if (key == "revealWords") {
        mRevealWords = (value == "1");
      } else if (key == "wordPop") {
        mWordPop = (value == "1");
      } else if (key == "charWiggle") {
        mCharWiggle = (value == "1");
      } else if (key == "mergeChars") {
        mMergeChars = (value == "1");
      } else if (key == "worldLyricDelay") {
        mWorldLyricDelayMs =
            std::min(500.0f, std::max(-500.0f, std::stof(value)));
      } else if (key.rfind("prefW", 0) == 0) {
        const int index = std::stoi(key.substr(5));
        const int weight = std::stoi(value);
        if (index >= 0 && index < 12 && weight >= 0 && weight <= 2) {
          mPrefWeights[index].store(weight);
        }
      }
    } catch (const std::exception &) {
    }
  }
  // 形态记忆：上次是大面板，就记住「想展开」的意图，但启动时先降成小形态。
  // 原因：主菜单上大面板并不绘制，可 hitControl 的拦截区照样存在，
  // 会把「游戏」按钮的点击整块吃掉（实测点不动，只能靠改文件才能进世界）。
  // 这里降级时屏蔽落盘，保证记忆不会被改写成小形态；进世界后自动恢复。
  if (mMode == Mode::Expanded || mModeWantedExpanded) {
    mModeWantedExpanded = true;
    mSuppressSave = true;
    mMode = mDisableMini ? Mode::Bar : Mode::Mini;
    placePanel();
    mSuppressSave = false;
    __android_log_print(ANDROID_LOG_INFO, kTag,
                        "形态记忆: 启动先收起, 进世界后恢复大面板");
  }
  __android_log_print(ANDROID_LOG_INFO, kTag,
                      "界面位置已恢复: mini=%.0f,%.0f ball=%.0f,%.0f 形态=%d",
                      mMiniX, mMiniY, mBallX, mBallY,
                      static_cast<int>(mMode));
  // 读档后要把遮挡模式推给世界渲染模块，否则重启后开关显示是开的、
  // 实际还是被方块挡着。
  musicmod::setWorldThroughWall(mWorldThroughWall);
  musicmod::setWorldFaceLock(mWorldFaceLock);
  musicmod::setWorldAdaptiveStrength(mWorldAdaptiveStrength);
  musicmod::setWorldRevealWords(mRevealWords);
  musicmod::setWorldWordPop(mWordPop);
  musicmod::setWorldWiggle(mCharWiggle);
  musicmod::setWorldMergeChars(mMergeChars);
  // 「仅暂停页显示」已移除：面板常驻，不再有启动即隐藏的分支。
  mPanelHidden = false;
  mConfigLoadedFromDisk.store(true);
}

void HudUi::saveState() {
  if (mSuppressSave) {
    return;
  }
  if (mStatePath.empty()) {
    return;
  }
  // 原子写：先写 .tmp，再 rename 覆盖正式文件。
  // 直接 ofstream 覆盖原文件，写到一半被杀进程会把旧数据也毁掉，
  // 一次崩溃就丢了玩家全部设置。
  const std::string tmpPath = mStatePath + ".tmp";
  const std::string bakPath = mStatePath + ".bak";
  {
    std::ofstream output(tmpPath, std::ios::trunc);
    if (!output.is_open()) {
      __android_log_print(ANDROID_LOG_WARN, kTag, "保存失败: 打不开临时文件");
      return;
    }
    // 子页签按歌源记忆：recTab_<源key>=<序号>
    for (const auto &kv : mRecTabBySrc) {
      output << "recTab_" << kv.first << "=" << kv.second << "\n";
    }
    output << "miniX=" << mMiniX << "\n";
    output << "miniY=" << mMiniY << "\n";
    output << "ballX=" << mBallX << "\n";
    output << "ballY=" << mBallY << "\n";
    output << "hasBall=" << (mHasBallPos ? 1 : 0) << "\n";
    // 启动降级（为了不挡主菜单）不能把记忆改掉：
    // 只要「想展开」还在，就仍然写 Expanded。
    output << "mode="
           << static_cast<int>(mModeWantedExpanded ? Mode::Expanded : mMode)
           << "\n";
    output << "uploadListen=" << (mUploadListen.load() ? 1 : 0) << "\n";
    output << "disableMini=" << (mDisableMini ? 1 : 0) << "\n";
    output << "floatingLyric=" << (mShowFloatingLyric ? 1 : 0) << "\n";
    output << "panelAlpha=" << mPanelAlpha << "\n";
    output << "alphaMini=" << mAlphaMini << "\n";
    output << "alphaBar=" << mAlphaBar << "\n";
    output << "themeMode=" << mThemeMode << "\n";
    // 这些开关原来只存在内存里，重启就回默认值。
    // 玩家在模组设置里打开「显示封面」，进游戏却是关的，就是这里没落盘。
    output << "showCover=" << (mShowCover ? 1 : 0) << "\n";
    output << "worldDist=" << mWorldDist << "\n";
    output << "worldLift=" << mWorldLift << "\n";
    output << "worldSpreadH=" << mWorldSpreadH << "\n";
    output << "worldSpreadV=" << mWorldSpreadV << "\n";
    output << "ringInner=" << mRingInner << "\n";
    output << "ringOuter=" << mRingOuter << "\n";
    output << "ringDraw=" << (mRingDraw ? 1 : 0) << "\n";
    output << "worldPxSize=" << mWorldPxSize << "\n";
    output << "worldFollow=" << (mWorldFollow ? 1 : 0) << "\n";
    output << "worldFollowV=" << (mFollowV ? 1 : 0) << "\n";
    output << "worldKeepInView=" << (mKeepInView ? 1 : 0) << "\n";
    output << "worldAdaptive=" << (mWorldAdaptive ? 1 : 0) << "\n";
    output << "worldThroughWall=" << (mWorldThroughWall ? 1 : 0) << "\n";
    output << "faceLock=" << (mWorldFaceLock ? 1 : 0) << "\n";
    output << "worldAdaptiveStrength=" << mWorldAdaptiveStrength << "\n";
    output << "worldLyricDelay=" << mWorldLyricDelayMs << "\n";
    output << "revealWords=" << (mRevealWords ? 1 : 0) << "\n";
    output << "wordPop=" << (mWordPop ? 1 : 0) << "\n";
    output << "charWiggle=" << (mCharWiggle ? 1 : 0) << "\n";
    output << "mergeChars=" << (mMergeChars ? 1 : 0) << "\n";
    output << "floatLyric=" << (mFloatLyric ? 1 : 0) << "\n";
    output << "floatX=" << mFloatX << "\n";
    output << "floatY=" << mFloatY << "\n";
    output << "showProgress=" << (mShowProgress ? 1 : 0) << "\n";
    output << "autoPlay=" << (mAutoPlayOnWorld ? 1 : 0) << "\n";
    output << "english=" << (mEnglish.load() ? 1 : 0) << "\n";
    // 音乐音量（不是系统音量）：单独存，和面板透明度一样属于玩家设置。
    output << "volume=" << mVolume << "\n";
    // 歌源本身也要记住，否则每次重启都回到默认的酷狗概念版。
    output << "musicSource=" << mMusicSource << "\n";
    if (!mNeteaseCookie.empty()) {
      output << "neteaseCookie=" << mNeteaseCookie << "\n";
    }
    if (!mLocalDir.empty()) {
      output << "localDir=" << mLocalDir << "\n";
    }
    for (const auto &kv : mFavIdBySrc) {
      if (!kv.second.empty()) {
        output << "favListId." << kv.first << "=" << kv.second << "\n";
      }
    }
    for (const auto &kv : mFavNameBySrc) {
      if (!kv.second.empty()) {
        output << "favListName." << kv.first << "=" << kv.second << "\n";
      }
    }
    // 推送强度：原来只写进内存、从不落盘，每次升级都回默认值。
    output << "prefLevel=" << mPrefLevel.load() << "\n";
    for (int i = 0; i < 12; ++i) {
      output << "prefW" << i << "=" << mPrefWeights[i].load() << "\n";
    }
    // 时间戳：启动时用它与镜像比较谁更新，避免旧镜像把新凭证冲掉。
    // 必须用绝对时间：nowMs() 是开机计时，重启归零，比不出新旧。
    output << "saveStamp=" << wallMs() << "\n";
    output.flush();
    if (!output.good()) {
      __android_log_print(ANDROID_LOG_WARN, kTag, "保存失败: 写入异常");
      output.close();
      std::remove(tmpPath.c_str());
      return;
    }
    output.close();
  }
  // 先把旧文件复制一份 .bak。
  std::error_code ec;
  if (std::filesystem::exists(mStatePath, ec)) {
    std::filesystem::copy_file(mStatePath, bakPath,
                              std::filesystem::copy_options::overwrite_existing,
                              ec);
  }
  // 优先 POSIX rename：它换的是 inode，读端一定拿到新内容。
  // std::filesystem::rename 在 /sdcard(FUSE) 上覆盖已存在目标可能失败，
  // 一旦退化成 copy_file 就是原地覆盖同一 inode，旧页缓存会让新进程读到旧值
  // —— 这正是「切了源、重启又变回去」的来源。
  bool moved = (std::rename(tmpPath.c_str(), mStatePath.c_str()) == 0);
  if (!moved) {
    std::filesystem::remove(mStatePath, ec);
    std::filesystem::rename(tmpPath, mStatePath, ec);
    if (!ec) {
      moved = true;
    }
  }
  if (!moved) {
    std::filesystem::copy_file(
        tmpPath, mStatePath,
        std::filesystem::copy_options::overwrite_existing, ec);
    std::remove(tmpPath.c_str());
  }
  // FUSE 写缓存：文件与目录都 fsync 一次，保证别的进程能读到。
  {
    const int fd = ::open(mStatePath.c_str(), O_RDONLY);
    if (fd >= 0) {
      ::fsync(fd);
      ::close(fd);
    }
    const std::size_t slash = mStatePath.find_last_of('/');
    if (slash != std::string::npos) {
      const std::string dir = mStatePath.substr(0, slash);
      const int dfd = ::open(dir.c_str(), O_RDONLY);
      if (dfd >= 0) {
        ::fsync(dfd);
        ::close(dfd);
      }
    }
  }
  __android_log_print(ANDROID_LOG_INFO, kTag,
                      "保存 ui.json alpha=%.2f theme=%d level=%d",
                      mPanelAlpha, mThemeMode, mPrefLevel.load());
}
bool HudUi::hitControl(float x, float y) const {
  // 只有展开面板需要细分命中：面板面积大，若整块吞掉触摸，
  // 游戏自己的按钮就点不到，表现为“点不动、进不了世界”。
  if (mMode != Mode::Expanded) {
    return true;
  }
  const float tx = mTargetX;
  const float ty = mTargetY;
  const float tw = mTargetW;
  const float th = mTargetH;
  // 标题栏的叉号、减号、搜索、登录
  if (insideRect(x, y, tx + tw - 64.0f, ty + 12.0f, 48.0f, 52.0f)) {
    return true;
  }
  if (insideRect(x, y, tx + tw - 72.0f, ty + th - 56.0f, 56.0f, 36.0f)) {
    return true;
  }
  if (insideRect(x, y, tx + tw - 138.0f, ty + 6.0f, 74.0f, 54.0f)) {
    return true;
  }
  // 登录入口：与绘制位置一致，否则点击会被当成空白丢弃。
  if (insideRect(x, y, tx + tw - 292.0f, ty + 6.0f, 108.0f, 54.0f)) {
    return true;
  }
  // 登录页已换成二维码与数字键盘，整块登录面板都要接收触摸。
  // 这里不能再使用旧版手机号输入框的坐标，否则按钮在执行动作前就被忽略。
  if (mLoginPage) {
    return true;
  }
  // 列表、输入框、确定键、分页栏
  const float listLeft = tx + 24.0f;
  const float inputY = ty + 52.0f;
  // 列表可用宽随比例切换变化，这里必须同源，否则变形后吞点击/漏点击。
  const float ovLW = expGeom(tx, ty, tw, th, mSideT).leftW;
  // 推荐页子分类（红心/探索/小众）：画在 y+46 起、高 56，
  // 之前白名单里没有这一块，按下就被当成空白吞掉，表现为
  // 「只有子标签最下面几像素能点」。这里必须与绘制同尺寸。
  if (mTab == Tab::Recommend &&
      insideRect(x, y, listLeft, ty + 46.0f, ovLW, 56.0f)) {
    return true;
  }
  if (mTab == Tab::Search &&
      insideButton(x, y, listLeft, inputY, ovLW - 74.0f, 40.0f, 4.0f, 12.0f)) {
    return true;
  }
  if (mTab == Tab::Search &&
      insideButton(x, y, listLeft + ovLW - 66.0f, inputY, 66.0f, 40.0f, 4.0f, 12.0f)) {
    return true;
  }
  if (insideRect(x, y, listLeft, ty + 84.0f, ovLW, th - 108.0f)) {
    return true;
  }
  if (insideRect(x, y, listLeft, ty + th - 54.0f, tw - 616.0f, 40.0f)) {
    return true;
  }
  // 右侧播放区：进度条与三个控制键
  // 镜像后右侧列：进度条 y+458，按钮行 y+478 起 84 高。
  const float px = tx + tw - (kExpRightW * 0.5f + 110.0f);
  if (insideRect(x, y, px, ty + 458.0f, 220.0f, 34.0f)) {
    return true;
  }
  if (insideRect(x, y, px - 112.0f, ty + 478.0f, 230.0f, 84.0f)) {
    return true;
  }
  // 其余空白一律交给游戏。
  return false;
}
namespace {
// 把系统送进来的触摸坐标换算到绘制面坐标系。
// 系统给的是屏幕物理像素，绘制面可能是另一套尺寸，不换算就会出现「看得见、点不中」。
void mapTouchToSurface(float &x, float &y, float realW, float realH,
                       float surfW, float surfH) {
  if (realW < 100.0f || realH < 100.0f || surfW < 100.0f ||
      surfH < 100.0f) {
    return;
  }
  // 触摸事件来自宿主的绘制面（与 HUD 绘制命令同一坐标系），
  // 实测 wm size = 2400x1080 与 getHudSurfaceSize 一致。
  // 之前用 DisplayMetrics 的 2320 做换算，等于把每次点击向右推 3.4%，
  // 表现就是「所有按钮都要点偏左/偏下才中」。
  // 只有两者差异超过 8% 才认为确实是两套坐标系，才做换算。
  const float dx = std::fabs(surfW - realW) / surfW;
  const float dy = std::fabs(surfH - realH) / surfH;
  if (dx < 0.08f && dy < 0.08f) {
    return;
  }
  float sx = 1.0f;
  float sy = 1.0f;
  const bool realLandscape = realW >= realH;
  const bool surfLandscape = surfW >= surfH;
  if (realLandscape == surfLandscape) {
    sx = surfW / realW;
    sy = surfH / realH;
  } else {
    sx = surfW / realH;
    sy = surfH / realW;
  }
  if (sx < 0.2f || sx > 5.0f || sy < 0.2f || sy > 5.0f) {
    return;
  }
  x *= sx;
  y *= sy;
}
} // namespace

bool HudUi::handleTouch(int action, float x, float y, long long timeMs) {
  // 世界外整层不参与触摸。
  // 这里必须在最前面：后面那些 mMenuChecker 判断依赖宿主反射，
  // 退出世界到主菜单的过渡里可能拿不到，一旦拿不到就会照常吃触摸，
  // 表现就是主菜单上有一块看不见的区域点不动。
  if (!mWorldActive.load()) {
    return false;
  }
  // 任何抬手/取消都复位播放键按下态，避免卡在缩小状态
  if (action == 1 || action == 3) {
    mPlayKeyDown = false;
  }

  // 暂停菜单或模组设置打开时，HUD 不接收触摸，避免点到后面的面板。
  static bool pauseSymbolLogged = false;
  if (!pauseSymbolLogged) {
    pauseSymbolLogged = true;
    __android_log_print(ANDROID_LOG_INFO, kTag, "暂停菜单符号=%d 回调=%d",
                        pl::runtime::IsPauseMenuOpen != nullptr ? 1 : 0,
                        mPauseChecker ? 1 : 0);
  }
  // 注意：这里绝对不能打日志。这是全局触摸回调，每次触摸都会进来，
  // logcat 是同步 IPC，在触摸路径上打日志会让事件积压、被系统合并，
  // 表现就是「按太快合成一个」；同时拖慢主线程造成卡死。
  if (mMenuChecker && mMenuChecker()) {
    return false;
  }
  if (mPauseChecker && mPauseChecker()) {
    return false;
  }
  if (pl::runtime::IsPauseMenuOpen != nullptr &&
      pl::runtime::IsPauseMenuOpen()) {
    return false;
  }
  bool ret = false;
  std::function<void()> deferred;
  {
    std::unique_lock<std::mutex> lock(mMutex);
    // 初次进游戏、还没播过歌时，迷你条虽然存在但不该吃触摸。
    // 否则它占着屏幕右上角，会把游戏主界面的「开始」按钮吞掉。
    //
    // 但门禁不能只看「有没有歌」：播完一首、队列清空之后 mHasTrack 会变假，
    // 而面板此时仍然是可见的。旧实现一律 return false，结果是面板看得见、
    // 却整页点不动——玩家点「退出登录」什么都不发生，看起来就像卡死。
    // 「我的」页的透明度、主题、退出登录、领取会员与有没有歌毫无关系。
    //
    // mHudArmed 现在默认 true，所以这里正常不会拦住任何触摸。
    // 保留条件是为了兼容将来「手动隐藏面板」的语义。
    if (!mHasTrack && !mHudArmed) {
      return false;
    }
    float tx = x;
    float ty = y;
    mapTouchToSurface(tx, ty, mRealW, mRealH, mScreenW, mScreenH);
    ret = handleTouchLocked(action, tx, ty, timeMs, deferred);
    // 标定点：无论是否命中都记录，用来量测「点上半格无效」的偏移量。
    // 注意：这里不置 mDirty。
    // 原来每次按下都 mDirty = true，等于每一次触摸都触发一次整屏 HUD 重绘
    // （几百个 roundRect / text 图元）。快速连点时重绘排满主线程，
    // 触摸事件被系统合并，表现就是「按太快合成一个」。
    if (action == 0) {
      mCalibX = tx;
      mCalibY = ty;
      mCalibMs = timeMs;
    }
    // 记录按下点，供水波纹使用；抬起不覆盖，波纹从按下点继续扩散。
    if (action == 0 && ret) {
      mRippleX = tx;
      mRippleY = ty;
      mRippleStartMs = timeMs;
    }
  }
  // 任何被消费的点击都可能改了界面状态，统一置脏，避免「点了不刷新」。
  if (ret) {
    std::lock_guard<std::mutex> lock(mMutex);
    mDirty = true;
  }
  // 弹键盘、发验证码、登录请求都可能等网络或等宿主，一律在锁外执行。
  if (deferred) {
    const auto start = std::chrono::steady_clock::now();
    deferred();
    const auto cost = std::chrono::duration_cast<std::chrono::milliseconds>(
                          std::chrono::steady_clock::now() - start).count();
    if (cost > 80) {
      __android_log_print(ANDROID_LOG_WARN, kTag, "锁外动作耗时 %lld 毫秒",
                          static_cast<long long>(cost));
    }
  }
  return ret;
}

// 「我的」页按钮命中判定。
// 从 handleTouchLocked 里整段搬出来，内容与原来逐字一致（含 action 判定），
// 目的只有一个：按下时编辑器不再直接执行，而是先让滚动捕获手势，
// 抬手确认没滑动之后再调用本函数补发点击。
//   action 传 0 表示「确认点击」。
//   返回 true 表示命中并已消费。
// 推荐页栏目条命中选择。
// 坐标换算必须与绘制侧的 kRecItemW / mRecTabScroll 一致：
// 屏幕 x -> 视口内偏移 -> 格序号。
bool HudUi::recTabTapLocked(float x, float y,
                            std::function<void()> &deferred) {
  const float kRecBarW = std::min(
      540.0f, expGeom(mTargetX, mTargetY, mTargetW, mTargetH, mSideT).leftW);
  constexpr float kRecBarH = 56.0f;
  const float recBarX = mTargetX + 24.0f;
  const float recBarY = mTargetY + 46.0f;
  const int recCount = static_cast<int>(mRecTabNames.size());
  const float kRecItemW = recItemWidth(kRecBarW, recCount);
  if (y < recBarY || y > recBarY + kRecBarH || x < recBarX ||
      x > recBarX + kRecBarW) {
    return false;
  }
  const float offsetInView = x - recBarX + mRecTabScroll;
  int idx = static_cast<int>(offsetInView / kRecItemW);
  if (idx < 0 || idx >= recCount) {
    return false;
  }
  // 本地源下「目录」这一个子页签就是「设置目录」：点它直接去填路径。
  if (mMusicSource == "local") {
    mTab = Tab::Search;
    mTabAnimStartMs = nowMs();
    mInputActive = true;
    deferred = [this] { mWantKeyboard.store(1); };
    setNoticeLocked("输入音乐目录后点确定", 3000);
    mDirty = true;
    return true;
  }
  if (!loggedInCurrent()) {
    setNoticeLocked("请先登录", 2000);
    return true;
  }
  mRecTabAnimStartMs = nowMs();
  mTabAnimStartMs = nowMs();
  __android_log_print(ANDROID_LOG_INFO, kTag,
                      "子页签点击 序号=%d 落点=%.0f,%.0f 偏移=%.0f", idx, x, y,
                      mRecTabScroll);
  mRecTab = idx;
  // 记住这个源停在哪一页，退出重进 / 换源回来都恢复。
  mRecTabBySrc[mMusicSource] = idx;
  saveState();
  mListScroll = 0.0f;
  mDirty = true;
  deferred = [this, idx] {
    if (mTabHandler) {
      mTabHandler(10 + idx);
    }
  };
  return true;
}

// 收藏夹弹层的全部触摸逻辑集中在这里。
// 只要 mFavPickOpen 为真，handleTouchLocked 一进来就交给它，
// 不再经过「我的」页、列表、tab 等任何分支，从根上断掉穿透。
bool HudUi::favPickHitLocked(int action, float x, float y,
                             std::function<void()> &deferred) {
  // 抬手/取消一律吞掉，否则会落到下层按钮上。
  if (action != 0) {
    return true;
  }
  const FavPickGeom g = favPickGeom(mTargetX, mTargetY, mTargetW, mTargetH,
                                    static_cast<int>(mFavPlaylists.size()));
  // 取消按钮
  if (insideButton(x, y, g.closeX, g.closeY, g.closeW, g.closeH, 4.0f, 6.0f)) {
    mFavPickOpen = false;
    mDirty = true;
    return true;
  }
  // 歌单行
  for (int i = 0; i < g.cnt; ++i) {
    if (insideRect(x, y, g.px + 12.0f, g.rowTop(i), g.pw - 24.0f,
                   g.rowH - 6.0f)) {
      const PlaylistInfo &pl = mFavPlaylists[static_cast<std::size_t>(i)];
      mFavIdBySrc[mMusicSource] = pl.id;
      mFavNameBySrc[mMusicSource] = pl.name;
      mFavPickOpen = false;
      // 落盘和通知音源都放锁外，避免在触摸锁里做文件 IO。
      const std::string id = pl.id;
      const std::string name = pl.name;
      deferred = [this, id, name] {
        saveState();
        if (mFavTargetChanged) {
          mFavTargetChanged(id, name);
        }
      };
      setNoticeLocked("收藏目标：" + name, 1800);
      mDirty = true;
      return true;
    }
  }
  // 点在弹层面板内的空白处：关闭但不穿透。
  // 点在面板外：同样关闭。两种情况都 return true。
  mFavPickOpen = false;
  mDirty = true;
  return true;
}

bool HudUi::mineButtonsHitLocked(int action, float x, float y,
                                 std::function<void()> &deferred) {
      // 3D 歌词设置卡片盖在最上层：先判它的命中，卡片之外的一律吃掉，
      // 否则点空白处会穿透到下面的按钮上。
      if (m3DSettingsOpen) {
        if (m3DSliderW > 0.0f) {
          // 上界必须是 5：绘制侧 rows3 只有 5 行，只写 m3DRowY[0..4]，
          // 读到 5/6 是残留值（靠 ry<=0 跳过，但没必要留这个坑）。
          for (int i = 0; i < 5; ++i) {
            const float ry = m3DRowY[i];
            if (ry <= 0.0f) {
              continue;
            }
            if (y >= ry - 20.0f && y <= ry + 20.0f &&
                x >= m3DSliderX - 24.0f &&
                x <= m3DSliderX + m3DSliderW + 24.0f) {
              const float t =
                  std::min(1.0f, std::max(0.0f, (x - m3DSliderX) / m3DSliderW));
              setWorldParamByRatio(i, t);
              mDrag = Drag::WorldSlider;
              m3DDragIdx = i;
              mTracking = true;
              mMoved = true;  // 吞掉抬手，避免抬手再判别的按钮
              mDirty = true;
              return true;
            }
          }
        }
        if (m3DWallY > 0.0f &&
            insideButton(x, y, m3DCardX + 40.0f, m3DWallY, 300.0f, 48.0f,
                         4.0f, 8.0f)) {
          mWorldThroughWall = !mWorldThroughWall;
          musicmod::setWorldThroughWall(mWorldThroughWall);
          setNoticeLocked(mWorldThroughWall ? "歌词穿墙可见"
                                            : "歌词会被方块遮挡",
                          2000);
          deferred = [this] { saveState(); };
          mDirty = true;
          return true;
        }
        if (m3DRingY > 0.0f &&
            insideButton(x, y, m3DCardX + 356.0f, m3DRingY, 300.0f, 48.0f,
                         4.0f, 8.0f)) {
          mWorldFaceLock = !mWorldFaceLock;
          musicmod::setWorldFaceLock(mWorldFaceLock);
          setNoticeLocked(mWorldFaceLock
                              ? "方向锁定：转头时歌词不再跟着转"
                              : "方向锁定已关：歌词始终正面朝你",
                          2000);
          deferred = [this] { saveState(); };
          mDirty = true;
          return true;
        }
        if (m3DResetY > 0.0f &&
            insideButton(x, y, m3DCardX + 40.0f, m3DResetY, 300.0f, 48.0f,
                         4.0f, 8.0f)) {
          resetWorldDefaults();
          return true;
        }
        if (m3DCloseY > 0.0f &&
            insideButton(x, y, m3DCardX + 40.0f, m3DCloseY, 300.0f, 48.0f,
                         4.0f, 8.0f)) {
          m3DSettingsOpen = false;
          mDirty = true;
          return true;
        }
        return true;  // 卡片外：吃掉，不穿透
      }
      // 三形态独立的透明度：改成滑块，按下即定位、可连续拖动。
      // 坐标全部来自绘制侧写入的 mAlphaRowY / mAlphaSliderX/W，
      // 不再两边各写一套硬编码（历史上因此多次「看得见点不到」）。
      for (int i = 0; i < 3; ++i) {
        const float rowY = mAlphaRowY[i];
        if (mAlphaSliderW <= 0.0f) {
          break;
        }
        // 命中区上下各放宽 4px，滑块细，手指不容易精确压中。
        if (y >= rowY - 4.0f && y <= rowY + mAlphaSliderH + 4.0f &&
            x >= mAlphaSliderX - 12.0f &&
            x <= mAlphaSliderX + mAlphaSliderW + 12.0f) {
          const float ratio =
              std::min(1.0f, std::max(0.0f, (x - mAlphaSliderX) / mAlphaSliderW));
          const float v = 0.10f + ratio * 0.90f;
          if (i == 0) {
            mPanelAlpha = v;
          } else if (i == 1) {
            mAlphaMini = v;
          } else {
            mAlphaBar = v;
          }
          mDrag = Drag::AlphaSlider;
          mAlphaDragIdx = i;
          mTracking = true;
          mMoved = true;  // 吞掉抬手，避免抬手路径再判一次别的按钮
          mDirty = true;
          static const char *kNames[3] = {"大面板", "中面板", "单行条"};
          setNoticeLocked(std::string(kNames[i]) + "透明度 " +
                              std::to_string(static_cast<int>(v * 100.0f + 0.5f)) +
                              "%",
                          1200);
          deferred = [this] { saveState(); };
          return true;
        }
      }
      // 主题切换按钮：三态循环，点一次换一个并立即保存。
      if (insideButton(x, y, mTargetX + 600.0f, mTargetY + 320.0f, 240.0f,
                       48.0f, 4.0f, 10.0f)) {
        mThemeMode = (mThemeMode + 1) % 3;
        mAppliedNight = -1;  // 下一帧按新模式重套配色
        mDirty = true;
        const char *names[3] = {"跟随时间", "浅色", "深色"};
        setNoticeLocked(std::string("主题 ") + names[mThemeMode], 1400);
        deferred = [this] { saveState(); };
        return true;
      }
      // 假偏好已移除：那 12 个 chip 与 3 档「推送强度」从未参与任何
      // 推荐逻辑（prefW0~prefW11 在 main.cpp / KugouProvider 里一次都
      // 没被读取），且酷狗概念版 App 里没有对应界面，属于纯摆设。
      // 收藏目标：点开选择弹层。
      if (mMineFavY > 0.0f && action == 0 &&
          insideButton(x, y, mTargetX + 24.0f, mMineFavY, 420.0f,
                       (mMineFavH > 0.0f ? mMineFavH : 48.0f), 4.0f, 6.0f)) {
        mFavPickOpen = true;
        mPressRectX = mTargetX + 24.0f;
        mPressRectY = mMineFavY;
        mPressRectW = 420.0f;
        mPressRectH = 48.0f;
        mPressedUntil = nowMs() + 140;
        mDirty = true;
        return true;
      }
      // 上传开关：y 来自绘制侧（mMineUploadY），
      // 原来这里写死 mTargetY+482，删掉偏好区后布局上移，会点不到。
      if (mMineUploadY > 0.0f &&
          insideButton(x, y, mTargetX + 24.0f, mMineUploadY, 300.0f, 48.0f,
                       4.0f, 8.0f)) {
        const bool next = !mUploadListen.load();
        mUploadListen.store(next);
        setNoticeLocked(next ? "听歌数据上报已开启" : "听歌数据上报已关闭",
                        3000);
        deferred = [this] { saveState(); };
        mPressRectX = mTargetX + 24.0f;
        mPressRectY = mMineUploadY;
        mPressRectW = 300.0f;
        mPressRectH = 48.0f;
        mPressedUntil = nowMs() + 140;
        mDirty = true;
        return true;
      }
      if (mMineDisableMiniY > 0.0f &&
          insideButton(x, y, mTargetX + 24.0f, mMineDisableMiniY, 300.0f,
                       48.0f, 4.0f, 8.0f)) {
        mDisableMini = !mDisableMini;
        // 开启时若正停在中面板，直接退到单行条，否则这一档再也进不去。
        if (mDisableMini && mMode == Mode::Mini) {
          mMode = Mode::Bar;
          placePanel();
        }
        setNoticeLocked(mDisableMini ? "已关闭中面板" : "已恢复中面板", 2000);
        deferred = [this] { saveState(); };
        mPressRectX = mTargetX + 24.0f;
        mPressRectY = mMineDisableMiniY;
        mPressRectW = 300.0f;
        mPressRectH = 48.0f;
        mPressedUntil = nowMs() + 140;
        mDirty = true;
        return true;
      }
      if (mMineWorld3DY > 0.0f &&
          insideButton(x, y, mTargetX + 24.0f, mMineWorld3DY, 300.0f, 48.0f,
                       4.0f, 8.0f)) {
        mShowFloatingLyric = !mShowFloatingLyric;
        setNoticeLocked(mShowFloatingLyric ? "已开启世界内3D歌词"
                                           : "已关闭世界内3D歌词",
                        2000);
        deferred = [this] { saveState(); };
        mPressRectX = mTargetX + 24.0f;
        mPressRectY = mMineWorld3DY;
        mPressRectW = 300.0f;
        mPressRectH = 48.0f;
        mPressedUntil = nowMs() + 140;
        mDirty = true;
        return true;
      }
      if (mMineKeepY > 0.0f &&
          insideButton(x, y, mTargetX + 24.0f, mMineKeepY, 300.0f, 48.0f,
                       4.0f, 8.0f)) {
        mKeepInView = !mKeepInView;
        musicmod::setWorldKeepInView(mKeepInView);
        setNoticeLocked(mKeepInView ? "已开启超出拉回，字会回到视野"
                                    : "已关闭超出拉回，字固定在世界里",
                        2000);
        __android_log_print(ANDROID_LOG_INFO, kTag,
                            "开关命中: worldKeepInView=%d follow=%d y=%.0f",
                            mKeepInView ? 1 : 0, mWorldFollow ? 1 : 0,
                            mMineKeepY);
        deferred = [this] { saveState(); };
        mPressRectX = mTargetX + 24.0f;
        mPressRectY = mMineKeepY;
        mPressRectW = 300.0f;
        mPressRectH = 48.0f;
        mPressedUntil = nowMs() + 140;
        mDirty = true;
        return true;
      }
      if (mMineFollowY > 0.0f &&
          insideButton(x, y, mTargetX + 24.0f, mMineFollowY, 300.0f, 48.0f,
                       4.0f, 8.0f)) {
        mWorldFollow = !mWorldFollow;
        musicmod::setWorldFollow(mWorldFollow);
        setNoticeLocked(mWorldFollow ? "已开启3D歌词跟随"
                                     : "已关闭3D歌词跟随",
                         2000);
        __android_log_print(ANDROID_LOG_INFO, kTag,
                            "开关命中: worldFollow=%d keepInView=%d y=%.0f",
                            mWorldFollow ? 1 : 0, mKeepInView ? 1 : 0,
                            mMineFollowY);
        deferred = [this] { saveState(); };
        mPressRectX = mTargetX + 24.0f;
        mPressRectY = mMineFollowY;
        mPressRectW = 300.0f;
        mPressRectH = 48.0f;
        mPressedUntil = nowMs() + 140;
        mDirty = true;
        return true;
      }
      if (mMineScreenY > 0.0f &&
          insideButton(x, y, mTargetX + 24.0f, mMineScreenY, 300.0f, 48.0f,
                       4.0f, 8.0f)) {
        mFloatLyric = !mFloatLyric;
        if (!mFloatLyric) {
          mFloatDragging = false;
          mFloatShown.clear();
        }
        setNoticeLocked(mFloatLyric ? "已开启屏幕悬浮歌词"
                                    : "已关闭屏幕悬浮歌词",
                        2000);
        deferred = [this] { saveState(); };
        mPressRectX = mTargetX + 24.0f;
        mPressRectY = mMineScreenY;
        mPressRectW = 300.0f;
        mPressRectH = 48.0f;
        mPressedUntil = nowMs() + 140;
        mDirty = true;
        return true;
      }
      if (mMineRevealY > 0.0f &&
          insideButton(x, y, mTargetX + 24.0f, mMineRevealY, 300.0f, 48.0f,
                       4.0f, 8.0f)) {
        mRevealWords = !mRevealWords;
        musicmod::setWorldRevealWords(mRevealWords);
        setNoticeLocked(mRevealWords ? "已开启逐词显示"
                                     : "已关闭逐词显示",
                        2000);
        deferred = [this] { saveState(); };
        mPressRectX = mTargetX + 24.0f;
        mPressRectY = mMineRevealY;
        mPressRectW = 300.0f;
        mPressRectH = 48.0f;
        mPressedUntil = nowMs() + 140;
        mDirty = true;
        return true;
      }
      if (mMineMergeY > 0.0f &&
          insideButton(x, y, mTargetX + 24.0f, mMineMergeY, 300.0f, 48.0f,
                       4.0f, 8.0f)) {
        mMergeChars = !mMergeChars;
        musicmod::setWorldMergeChars(mMergeChars);
        setNoticeLocked(mMergeChars ? "已开启相邻字合并"
                                    : "已关闭相邻字合并",
                        2000);
        deferred = [this] { saveState(); };
        mPressRectX = mTargetX + 24.0f;
        mPressRectY = mMineMergeY;
        mPressRectW = 300.0f;
        mPressRectH = 48.0f;
        mPressedUntil = nowMs() + 140;
        mDirty = true;
        return true;
      }
      if (mMinePopY > 0.0f &&
          insideButton(x, y, mTargetX + 24.0f, mMinePopY, 300.0f, 48.0f,
                       4.0f, 8.0f)) {
        mWordPop = !mWordPop;
        musicmod::setWorldWordPop(mWordPop);
        setNoticeLocked(mWordPop ? "已开启弹出特效" : "已关闭弹出特效", 2000);
        deferred = [this] { saveState(); };
        mPressRectX = mTargetX + 24.0f;
        mPressRectY = mMinePopY;
        mPressRectW = 300.0f;
        mPressRectH = 48.0f;
        mPressedUntil = nowMs() + 140;
        mDirty = true;
        return true;
      }
      if (mMineWiggleY > 0.0f &&
          insideButton(x, y, mTargetX + 24.0f, mMineWiggleY, 300.0f, 48.0f,
                       4.0f, 8.0f)) {
        mCharWiggle = !mCharWiggle;
        musicmod::setWorldWiggle(mCharWiggle);
        setNoticeLocked(mCharWiggle ? "已开启抖动" : "已关闭抖动", 2000);
        deferred = [this] { saveState(); };
        mPressRectX = mTargetX + 24.0f;
        mPressRectY = mMineWiggleY;
        mPressRectW = 300.0f;
        mPressRectH = 48.0f;
        mPressedUntil = nowMs() + 140;
        mDirty = true;
        return true;
      }
      if (mMine3DBtnY > 0.0f &&
          insideButton(x, y, mTargetX + 24.0f, mMine3DBtnY, 300.0f, 48.0f,
                       4.0f, 8.0f)) {
        m3DSettingsOpen = true;
        setNoticeLocked("拖动滑块立刻生效", 1600);
        mPressRectX = mTargetX + 24.0f;
        mPressRectY = mMine3DBtnY;
        mPressRectW = 300.0f;
        mPressRectH = 48.0f;
        mPressedUntil = nowMs() + 140;
        mDirty = true;
        return true;
      }
      // 网易云登录：打开登录页并登记请求，二维码由工作线程生成。
      if (mMineNeteaseY > 0.0f && action == 0 &&
          insideButton(x, y, mTargetX + 24.0f, mMineNeteaseY, 300.0f,
                       (mMineNeteaseH > 0.0f ? mMineNeteaseH : 48.0f), 4.0f,
                       6.0f)) {
        mLoginPage = true;
        mLoginField = 0;
        mSmsMode = false;
        mQrReady = false;
        mQrMsg = "正在获取二维码";
        // 同样按当前源：酷狗概念版走本地服务库扫码，网易云走 weapi 扫码。
        mNeteaseLoginMode = (mMusicSource == "netease");
        if (mNeteaseLoginMode) {
          mPendingNeteaseLogin.store(1);
        } else {
          mPendingQr.store(1);
        }
        setNoticeLocked("正在获取二维码", 1500);
        mDirty = true;
        return true;
      }
      if (mMineVipY > 0.0f &&
          insideButton(x, y, mTargetX + 240.0f, mMineVipY, 200.0f, 52.0f,
                       6.0f, 8.0f)) {
        mPressRectX = mTargetX + 240.0f;
        mPressRectY = mMineVipY;
        mPressRectW = 200.0f;
        mPressRectH = 52.0f;
        mPressedUntil = nowMs() + 140;
        deferred = [this] { mPendingVip.store(1); };
        return true;
      }
      // 看广告领会员（仅酷狗概念版会画这一行）。
      if (mMineAdVipY > 0.0f && action == 0 &&
          insideButton(x, y, mTargetX + 24.0f, mMineAdVipY, 300.0f, 48.0f,
                       4.0f, 6.0f)) {
        mPressRectX = mTargetX + 24.0f;
        mPressRectY = mMineAdVipY;
        mPressRectW = 300.0f;
        mPressRectH = 48.0f;
        mPressedUntil = nowMs() + 140;
        deferred = [this] { mPendingAdVip.store(1); };
        return true;
      }
      if (mMineLogoutY > 0.0f &&
          insideButton(x, y, mTargetX + 24.0f, mMineLogoutY, 200.0f, 52.0f,
                       6.0f, 8.0f)) {
        mPressRectX = mTargetX + 24.0f;
        mPressRectY = mMineLogoutY;
        mPressRectW = 200.0f;
        mPressRectH = 52.0f;
        mPressedUntil = nowMs() + 140;
        // 退出登录不直接执行，先弹确认。
        deferred = [this] { requestLogout(); };
        return true;
      }
  return false;
}

bool HudUi::handleTouchLocked(int action, float x, float y, long long timeMs,
                              std::function<void()> &deferred) {
  // 收藏夹弹层独占：本函数的第一优先级。
  // 之前它排在「我的」页判定（4711）和列表命中之后，
  // 点弹层里的行会先被下层消费——既选不中，又真的切了下层的歌。
  if (mFavPickOpen) {
    return favPickHitLocked(action, x, y, deferred);
  }
  // 歌源延伸面板画在面板右侧之外，必须先于「点击落在面板外就放行」的判定，
  // 否则面板能看见却永远点不到（外溢逻辑会把它当成点到了游戏）。
  if (mMode == Mode::Expanded && mSrcT > 0.5f) {
    const SrcGeom srcG0 = srcGeom(mTargetX, mTargetY, mTargetW, mTargetH,
                                  mSrcT, kSourceCount);
    for (int i = 0; i < kSourceCount; ++i) {
      if (insideButton(x, y, srcG0.panelX + 4.0f, srcG0.rowTop(i), 232.0f,
                       srcG0.rowH - 12.0f, 4.0f, 6.0f)) {
        mSrcIndex = i;
        mSrcAnimFrom = mSrcT;
        mSrcTarget = 0.0f;
        mSrcAnimAtMs = nowMs();
        // 只登记意愿。这里绝不能调 mUi.notify / setNotice ——
        // 触摸已经持有 mMutex，setNotice 会二次加锁，整屏锁死。
        mPendingSource.store(i);
        setNoticeLocked(std::string("歌源：") + kSources[i].name, 1600);
        mDirty = true;
        return true;
      }
    }
  }
  // 记录「这次手势是不是从底部导航栏按下的」。
  // tab 切换只认按下点，避免从内容区按下、抬手滑到导航栏时误切页。
  if (action == 0) {
    const float tabY0 = mTargetY + mTargetH - 54.0f;
    const float listLeft0 = mTargetX + 24.0f;
    const float tabLW =
        expGeom(mTargetX, mTargetY, mTargetW, mTargetH, mSideT).leftW;
    mTabPressOnBar = (y >= tabY0 - 12.0f && y <= tabY0 + 52.0f &&
                      x >= listLeft0 && x <= listLeft0 + tabLW);
  }
  // 头像放大层优先：显示期间任何一次按下都先缩回，不穿透到下面的控件。
  if (mAvatarZoomOn || mAvatarZoomT > 0.5f) {
    if (action == 0) {
      mAvatarZoomOn = false;
      mAvatarZoomFrom = mAvatarZoomT;
      mAvatarZoomAtMs = nowMs();
      mDirty = true;
      return true;
    }
  }
  // 「我的」页头像：点一下放大。热区由绘制侧记录，坐标与画面完全同源。
  if (action == 0 && mMineAvatarS > 0.0f && x >= mMineAvatarX - 6.0f &&
      x <= mMineAvatarX + mMineAvatarS + 6.0f && y >= mMineAvatarY - 6.0f &&
      y <= mMineAvatarY + mMineAvatarS + 6.0f) {
    mAvatarZoomOn = true;
    mAvatarZoomFrom = mAvatarZoomT;
    mAvatarZoomAtMs = nowMs();
    mDirty = true;
    return true;
  }
  // 左下角显隐按钮：只在「仅暂停页模式」下存在。
  if (mPauseBtnShown && mPauseBtnW > 0.0f && action == 0 &&
      x >= mPauseBtnX && x <= mPauseBtnX + mPauseBtnW && y >= mPauseBtnY &&
      y <= mPauseBtnY + mPauseBtnH) {
    mPanelHidden = !mPanelHidden;
    if (!mPanelHidden) {
      mMode = Mode::Expanded;
      placePanel();
    }
    mDirty = true;
    mPressRectX = mPauseBtnX;
    mPressRectY = mPauseBtnY;
    mPressRectW = mPauseBtnW;
    mPressRectH = mPauseBtnH;
    mPressedUntil = timeMs + 140;
    return true;
  }
  // 退出登录确认框：显示期间独占所有触摸事件（按下/移动/抬起都吃掉），
  // 既避免误点别的控件，也避免事件漏给游戏点到它自己的按钮。
  if (mLogoutConfirm) {
    const float cw = std::min(mScreenW * 0.62f, 760.0f);
    const float ch = 250.0f;
    const float cx0 = (mScreenW - cw) * 0.5f;
    const float cy0 = (mScreenH - ch) * 0.5f;
    const float btnW = (cw - 132.0f) * 0.5f;
    const float btnY = cy0 + ch - 96.0f;
    if (action == 0) {
      if (insideButton(x, y, cx0 + 44.0f, btnY, btnW, 58.0f, 6.0f, 6.0f)) {
        deferred = [this] { cancelLogout(); };
        return true;
      }
      if (insideButton(x, y, cx0 + 88.0f + btnW, btnY, btnW, 58.0f, 6.0f,
                       6.0f)) {
        deferred = [this] { confirmLogout(); };
        return true;
      }
      // 卡片外点一下等于取消。必须留这条逃逸路径：
      // 这一段是无条件 return true 独占所有触摸的，一旦按钮命中因为
      // 缩放或坐标换算出错，玩家就再也关不掉这个框，只能重启游戏。
      const bool insideCard =
          x >= cx0 && x <= cx0 + cw && y >= cy0 && y <= cy0 + ch;
      if (!insideCard) {
        __android_log_print(ANDROID_LOG_INFO, kTag, "退出确认框: 点卡片外取消");
        deferred = [this] { cancelLogout(); };
        return true;
      }
    }
    return true;
  }
  // 悬浮歌词：长按可以拖到任意位置。它浮在最上层，优先于面板判定。
  if (mFloatLyric) {
    const float fx = (mFloatX < 0.0f) ? (mScreenW * 0.5f) : mFloatX;
    const float fy = (mFloatY < 0.0f) ? (mScreenH * 0.14f) : mFloatY;
    const float hitHalfW = std::max(220.0f, mScreenW * 0.42f);
    if (action == 0 && x >= fx - hitHalfW && x <= fx + hitHalfW &&
        y >= fy - 52.0f && y <= fy + 52.0f) {
      mFloatDragging = true;
      mFloatGrabDx = fx - x;
      mFloatGrabDy = fy - y;
      return true;
    }
    // 注意 action 语义：0=按下 2=移动 1=抬手 3=取消。
    // 之前把 1 当移动、2 当抬手，写成反的：拖不动，抬手反而跳一下。
    if (action == 2 && mFloatDragging) {
      mFloatX = std::min(mScreenW - 30.0f, std::max(30.0f, x + mFloatGrabDx));
      mFloatY = std::min(mScreenH - 30.0f, std::max(30.0f, y + mFloatGrabDy));
      mDirty = true;
      return true;
    }
    if ((action == 1 || action == 3) && mFloatDragging) {
      mFloatDragging = false;
      saveState();
      mDirty = true;
      return true;
    }
  }

  // 小面板防误触：一次只认一个按键。
  // 首指按下后，其余手指的按下全部吃掉，不传给游戏也不触发别的按钮。
  // 按键本来就点不到、只是容易误触，所以宁可吃掉也不要放过去。
  if (action == 0) {
    // 上一根手指的按下态还没过期 = 它还没抬手，这一根按下要吃掉。
    // 必须带过期判断：抬手不清零之后，140ms 内的连续点击
    // 否则会被误判成"多指误触"吃掉。
    if (mPressedAction != 0 && nowMs() < mPressedUntil) {
      if (timeMs - mPressDownMs < 2000) {
        return true;
      }
      // 按下超时：认为抬起事件丢了，把这一路的状态整套收干净，
      // 只清 mPressedAction 会留下卡住的高亮和拖动状态。
      mPressedAction = 0;
      mPressedUntil = 0;
      mPressRectW = 0.0f;
      mAlphaDragIdx = -1;
      mDrag = Drag::None;
      mTracking = false;
      mBallGhostActive = false;
      mBarTapCandidate = false;
    }
    mPressDownMs = timeMs;
  }

  if (action == 0) {
    __android_log_print(ANDROID_LOG_INFO, kTag,
                        "触摸按下 %.0f,%.0f 相对面板=%.0f,%.0f 形态=%d "
                        "目标=%.0f,%.0f %.0fx%.0f 绘制=%.0f,%.0f %.0fx%.0f "
                        "屏幕=%.0fx%.0f 阶段=%d 登录页=%d 短信=%d",
                        x, y, x - mTargetX, y - mTargetY,
                        static_cast<int>(mMode), mTargetX, mTargetY,
                        mTargetW, mTargetH, mPanelX, mPanelY, mPanelW, mPanelH,
                        mScreenW, mScreenH, mStage.load(),
                        mLoginPage ? 1 : 0, mSmsMode ? 1 : 0);
    // 动画期间命中区域与画面不一致，这一帧不处理，但要消费掉，
    // 否则事件链会被游戏接走，抬指再也回不来。
    // 面板矩形之外：不消费，直接把事件还给游戏。
    // 原来这里一路走到底 return true，并且下面会无条件置 mTracking = true，
    // 面板外的按下被吞之后，后续的移动也一并被吞——游戏中表现就是
    // 移动摇杆没反应、划屏不转视角。「只触发过一次」是因为它取决于
    // 手指有没有正好落在面板边缘的 16 像素容差内。
    if (!inPanelArea(x, y)) {
      return false;
    }
    // 面板正在移动/缩放：这一刻画面位置才刚变，按钮命中位置还没跟上，
    // 处理任何点击都可能点错东西。所以这一帧不处理。
    // 但不能「吞掉」—— 吞了却不响应，就是玩家说的「有个看不见的面板，
    // 点不了也关不掉」。这里把事件还给游戏：此时 mTracking 还没置位，
    // 整条事件链都归游戏，不会出现抬指丢失、状态卡住。
    if (mAnimating) {
      return false;
    }
    // 每次按下先清掉上一次的阴影矩形，避免没设置矩形的按钮沿用旧位置。
    mPressRectW = 0.0f;

    // 登录页优先处理，避免被通用面板逻辑拦截。
    if (mLoginPage && mMode == Mode::Expanded) {
      const float lx = mTargetX + 24.0f;
      const float btnY = mTargetY + 466.0f;
      // 登录页也保留右上角关闭，避免铺底后无法退出。
      if (insideRect(x, y, mTargetX + mTargetW - 64.0f, mTargetY + 12.0f,
                     48.0f, 52.0f)) {
        mLoginPage = false;
        mDirty = true;
        return true;
      }
      auto press = [&](float bx, float by, float bw, float bh) {
        mPressRectX = bx;
        mPressRectY = by;
        mPressRectW = bw;
        mPressRectH = bh;
        mPressedUntil = nowMs() + 140;
        mDirty = true;
      };
      if (mQrZoom) {
        mQrZoom = false;
        mDirty = true;
        return true;
      }
      if (mLoggedIn && !mNeteaseLoginMode) {
        const float ly0 = mTargetY + 100.0f;
        if (insideRect(x, y, lx, ly0 + 96.0f, 220.0f, 52.0f)) {
          press(lx, ly0 + 96.0f, 220.0f, 52.0f);
          // 退出登录不直接执行，先弹确认。
          deferred = [this] { requestLogout(); };
          return true;
        }
        if (insideRect(x, y, lx, ly0 + 172.0f, 220.0f, 40.0f)) {
          press(lx, ly0 + 172.0f, 220.0f, 40.0f);
          mLoginPage = false;
          return true;
        }
        return true;
      }
      if (!mSmsMode) {
        if (insideRect(x, y, lx, mTargetY + 122.0f, 328.0f, 328.0f)) {
          mQrZoom = true;
          mDirty = true;
          return true;
        }
        if (insideRect(x, y, lx, btnY, 150.0f, 48.0f)) {
          press(lx, btnY, 150.0f, 48.0f);
          mQrMsg = "正在刷新二维码";
          // 按源分派：网易云的码来自 weapi unikey，酷狗概念版走本地服务库。
          // 原来这里无条件走酷狗，结果点一次刷新就把网易云的码换成酷狗码，
          // 用网易云 App 扫永远失败。2 = 手动刷新，跳过四秒防抖。
          if (mMusicSource == "netease") {
            deferred = [this] { mPendingNeteaseLogin.store(1); };
          } else {
            deferred = [this] { mPendingQr.store(2); };
          }
          return true;
        }
        if (!mNeteaseLoginMode &&
            insideRect(x, y, lx + 170.0f, btnY, 160.0f, 48.0f)) {
          press(lx + 170.0f, btnY, 160.0f, 48.0f);
          mSmsMode = true;
          mLoginField = 1;
          mSmsHint = "点数字键输入手机号";
          return true;
        }
        if (insideRect(x, y, lx, mTargetY + 578.0f, 220.0f, 44.0f)) {
          press(lx, mTargetY + 578.0f, 220.0f, 44.0f);
          mLoginPage = false;
          mQrReady = false;
          return true;
        }
        return true;
      }
      // 短信态：输入框、数字键、右侧按钮
      const float ly0 = mTargetY + 100.0f;
      const float boxY = ly0 + 34.0f;
      const float keyY = boxY + 64.0f;
      if (insideRect(x, y, lx, boxY, 346.0f, 52.0f)) {
        press(lx, boxY, 346.0f, 52.0f);
        mLoginField = 1;
        mSmsHint = "输入手机号";
        return true;
      }
      if (insideRect(x, y, lx + 360.0f, boxY, 220.0f, 52.0f)) {
        press(lx + 360.0f, boxY, 220.0f, 52.0f);
        mLoginField = 2;
        mSmsHint = "输入验证码";
        return true;
      }
      for (int i = 0; i < 12; ++i) {
        const int col = i % 3;
        const int row = i / 3;
        const float kx = lx + col * 118.0f;
        const float ky = keyY + row * 64.0f;
        if (!insideRect(x, y, kx, ky, 110.0f, 56.0f)) {
          continue;
        }
        press(kx, ky, 110.0f, 56.0f);
        std::string &target = (mLoginField == 2) ? mLoginCode : mLoginPhone;
        const std::size_t limit = (mLoginField == 2) ? 6 : 11;
        if (i == 9) {
          if (!target.empty()) {
            target.pop_back();
            mSmsHint = "已删除一位";
          }
        } else if (i == 11) {
          mLoginField = (mLoginField == 2) ? 1 : 2;
          mSmsHint = (mLoginField == 2) ? "输入验证码" : "输入手机号";
        } else {
          const char ch = (i == 10) ? '0' : static_cast<char>('1' + i);
          appendDigits(target, std::string(1, ch), limit);
          mSmsHint = (mLoginField == 2)
                         ? "验证码 " + std::to_string(target.size()) + "/6"
                         : "手机号 " + std::to_string(target.size()) + "/11";
        }
        return true;
      }
      const float ax = lx + 380.0f;
      if (insideRect(x, y, ax, keyY, 220.0f, 56.0f)) {
        press(ax, keyY, 220.0f, 56.0f);
        if (nowMs() < mSmsSendUntil) {
          mSmsHint = "冷却中, 稍后再发";
          return true;
        }
        if (mLoginSendHandler) {
          mSmsSendState = 1;
          mSmsSendUntil = nowMs() + 60000;
          mSmsHint = "发送中";
          deferred = [this] { mLoginSendHandler(); };
        }
        return true;
      }
      // 登录键命中区加高，覆盖按钮上下各 12 像素，避免边缘点不中。
      if (insideRect(x, y, ax, keyY + 56.0f, 220.0f, 80.0f)) {
        press(ax, keyY + 68.0f, 220.0f, 56.0f);
        __android_log_print(ANDROID_LOG_INFO, kTag,
                            "点击登录提交 手机号=%zu位 验证码=%zu位",
                            mLoginPhone.size(), mLoginCode.size());
        mSmsHint = "登录中";
        mDirty = true;
        if (mLoginSubmitHandler) {
          deferred = [this] { mLoginSubmitHandler(); };
        }
        return true;
      }
      if (insideRect(x, y, ax, keyY + 136.0f, 220.0f, 48.0f)) {
        press(ax, keyY + 136.0f, 220.0f, 48.0f);
        mLoginField = (mLoginField == 2) ? 1 : 2;
        return true;
      }
      if (insideRect(x, y, ax, keyY + 194.0f, 220.0f, 40.0f)) {
        press(ax, keyY + 194.0f, 220.0f, 40.0f);
        mSmsMode = false;
        mLoginField = 0;
        return true;
      }
      if (insideRect(x, y, ax, keyY + 228.0f, 220.0f, 40.0f)) {
        press(ax, keyY + 228.0f, 220.0f, 40.0f);
        mLoginPage = false;
        mLoginField = 0;
        return true;
      }
      return true;
    }

    // 我的：推荐偏好与退出登录。
    // 注意：这里不能加 mLoggedIn 前置条件。绘制侧（我的页）不要求登录，
    // 若点击侧要求，未登录时控件看得见却点不动，透明度与主题都调不了。
    // 必须限定 Expanded：这一段的所有控件坐标都是按大面板布局硬编码的
    //（mTargetX + 24 那一套）。中面板、单行条进来会命中「看不见的按钮」，
    // 而且命中就 return true，把中面板自己的放大键整块吞掉，
    // 表现就是「换成中面板后打不开大面板」「单行条后连中面板都进不去」。
    if (mMode == Mode::Expanded && mTab == Tab::Mine && mQueueView == 0) {
      // 抬手事件有可能丢（游戏抢焦点、切后台）。标志不清会残留，
      // 导致下一次触摸在别处抬手时误判成点击，所以每次按下先清。
      if (action == 0) {
        mMineTapPending = false;
      }
      // 滚动优先：只要按在【左栏内容区】内，先捕获整条手势链，不立刻派发按钮。
      // 原来的顺序是「先判所有按钮、最后才判滚动」，而按钮在按下那一刻
      // 就 return true，所以手指落点压在任何一行控件上都滑不动——
      // 玩家必须在按钮之间的空白处才能滚，这就是「我的页不能像歌单那样滑」
      // 的根本原因。现在改成按下先滚，抬手没滑动再把点击补发出去。
      //
      // 两条硬性排除，少一条就会把别的控件吞掉：
      //  a) x 必须落在左栏内。右栏（透明度滑块、主题）从 mTargetX+600 起，
      //     它们和左栏在同一高度区间里，只判 y 会把整个右栏当滚动区。
      //  b) 3D 设置卡片打开时整块不捕获。卡片的滑块要在按下那一刻接管拖动
      //     （mDrag = Drag::WorldSlider），被滚动吃掉就再也拖不动了。
      const float mineLeftEdge = mTargetX + 24.0f;
      const float mineRightEdge = mTargetX + 580.0f;
      const bool inMineLeftPane =
          x >= mineLeftEdge && x <= mineRightEdge;
      if (!m3DSettingsOpen && inMineLeftPane && action == 0 &&
          mMineMaxScroll > 0.0f && y > mMineListTop - 8.0f &&
          y < mMineListBottom) {
        mDrag = Drag::MineScroll;
        mTracking = true;
        mMineGrabY = y;
        mMineTapY = y;
        mMineTapPending = true;
        // 这里 return true 会跳过下方统一初始化那一段，
        // 所以这几个状态必须自己补齐，否则移动段拿到的是上一次触摸的旧值。
        mDownX = x;
        mDownY = y;
        mMoved = false;
        mDownTimeMs = timeMs;
        return true;
      }
      if (m3DSettingsOpen || !inMineLeftPane || mMineMaxScroll <= 0.0f ||
          y <= mMineListTop - 8.0f || y >= mMineListBottom) {
        // 内容不足一屏、或落点在列表外：走原来的即时判定。
        if (mineButtonsHitLocked(action, x, y, deferred)) {
          return true;
        }
      }
      // 兜底消费：只在「Mine 列表内容区」内吃事件。
      //
      // 不能覆盖整个面板：右上角的关闭键在 mTargetY + 12，
      // 属于标题栏而不是列表区。之前无条件吃掉按下事件，
      // 导致 mTracking 没被置位，抬手时在 `if (!mTracking) return false;`
      // 就返回了，永远到不了关闭键的判定 —— 这就是「关闭按钮点不动」。
      //
      // 限定在 [mMineListTop, mMineListBottom]：列表区空白吃掉，
      // 标题栏、关闭键、底部导航栏都放行。
      if (action == 0 && x >= mTargetX && x <= mTargetX + mTargetW &&
          y >= mMineListTop && y < mMineListBottom) {
        return true;
      }
    }
    if (mMode == Mode::Bar) {
      // 单行迷你条：[歌名（可拖动）] [上曲] [暂停] [下曲] [放大]
      // 这里的几何必须和 drawFrame 里画单行条时用的完全一致，
      // 否则会出现「看得见点不到」。两处都是 padL=16、
      // expandW=btnW=44、playW=52、gap=4。
      if (!insideRect(x, y, mTargetX, mTargetY, mTargetW, mTargetH)) {
        return false;
      }
      // 只要按在条上，就先占住整个手势链。
      // 否则按在按钮上时 mTracking 没置位，后续 MOVE 会走到
      // 「!mTracking 就 return false」，事件漏给游戏，视角就转了。
      mTracking = true;
      mMoved = false;
      mDrag = Drag::None;
      mBarTapCandidate = false;
      mDownX = x;
      mDownY = y;
      mDownTimeMs = timeMs;
      // 尺寸随 mTargetW/H 一起从 620x64 收到 520x56 后，
      // 这里的内边距和按钮尺寸必须同比缩，否则按钮会叠到歌名上。
      const float padL = 12.0f;
      const float cyMid = mTargetY + mTargetH * 0.5f;
      const float expandW = 40.0f;
      const float btnW = 40.0f;
      const float playW = 46.0f;
      const float gap = 3.0f;
      const float expandX = mTargetX + mTargetW - padL - expandW;
      // 必须与绘制侧完全一致，否则按钮看得见点不中。
      // 单行条只剩一个收藏键（播放顺序键已移到大面板）。
      //   从右往左：放大 → 收藏 → 下曲 → 播放 → 上曲
      const float smallW = 40.0f;
      const float heartX = expandX - gap - smallW;
      const float nextX = heartX - gap - btnW;
      const float playX = nextX - gap - playW;
      const float prevX = playX - gap - btnW;
      // 再留 22px 余量：滚动末字的字形宽度有估算误差，
    // 只留 10px 会探到上曲按钮上，看起来就是字压在按钮底下。
    const float titleW = std::max(60.0f, prevX - padL - 22.0f);

      if (insideButton(x, y, expandX, cyMid - expandW * 0.5f, expandW,
                       expandW, 4.0f, 8.0f)) {
        // 放大键直接在触摸回调里切形态，和中窗口放大键一致。
        // 不走 mPendingAction：ActionExpand 没有对应的 switch 分支，
        // 走 pending 会落进 default 被静默丢弃（之前就踩过这个坑）。
        mPressedAction = 9;
        mPressedUntil = nowMs() + 140;
        mDirty = true;
        mMoved = true;   // 吞掉后面的抬手，避免在新形态上误点
        // 三层阶梯：单行条 -> 中面板 -> 大面板。
        // 玩家在「我的」里关掉中面板时，直接从单行条跳到大面板。
        mMode = mDisableMini ? Mode::Expanded : Mode::Mini;
        placePanel();
        return true;
      }
      // 单行条不响应播放顺序切换：该按钮只在大面板里。
      // 收藏：已收藏则取消，未收藏则加入。
      if (insideButton(x, y, heartX, cyMid - smallW * 0.5f, smallW, smallW,
                       4.0f, 8.0f)) {
        mPressedAction = 12;
        mPressedUntil = nowMs() + 140;
        // 收藏要联网，必须在锁外执行。
        deferred = [this] { toggleFavoriteOnCurrent(); };
        mDirty = true;
        return true;
      }
      if (insideButton(x, y, prevX, cyMid - btnW * 0.5f, btnW, btnW, 4.0f,
                       8.0f)) {
        mPressedAction = 6;
        mPressedUntil = nowMs() + 140;
        mPendingAction.store(ActionPrevious);
        mDirty = true;
        return true;
      }
      if (insideButton(x, y, playX, cyMid - playW * 0.5f, playW, playW, 4.0f,
                       8.0f)) {
        mPressedAction = 7;
        mPressedUntil = nowMs() + 140;
        mPendingAction.store(ActionToggle);
        mDirty = true;
        return true;
      }
      if (insideButton(x, y, nextX, cyMid - btnW * 0.5f, btnW, btnW, 4.0f,
                       8.0f)) {
        mPressedAction = 8;
        mPressedUntil = nowMs() + 140;
        mPendingAction.store(ActionNext);
        mDirty = true;
        return true;
      }
      // 条上剩下的任何位置都当作「按住歌名」处理：
      // 按下即进入拖动候选，长按并移动就是移动整条，轻点则放大到中窗口。
      // 这里绝不能 return false —— 一旦返回 false，宿主会把后续
      // MOVE 事件交给游戏，表现就是「拖不动、视角反而转了」。
      mTracking = true;
      mMoved = false;
      mDrag = Drag::Panel;
      mBarTapCandidate = true;
      mDownX = x;
      mDownY = y;
      mGrabX = x - mBallX;
      mGrabY = y - mBallY;
      mDownTimeMs = timeMs;
      return true;
    }

    // 面板外 18 像素以内也吃掉，避免手指擦边时漏给游戏点到游戏自己的暂停键。
    // 关键：必须排除面板内部。上一版写成「面板 ± 18」，这个范围把面板里面
    // 也包住了，而它排在所有按钮判定之前，结果是把面板上的每一次点击
    // 全部吞掉——表现就是「触摸确实被拦下了，但任何按钮都不响应，
    // 连进度条也不动」。
    {
      constexpr float kGuard = 18.0f;
      const bool insidePanel =
          insideRect(x, y, mPanelX, mPanelY, mPanelW, mPanelH);
      const bool nearPanel =
          x >= mPanelX - kGuard && x <= mPanelX + mPanelW + kGuard &&
          y >= mPanelY - kGuard && y <= mPanelY + mPanelH + kGuard;
      if (!insidePanel && nearPanel) {
        mTracking = true;
        mMoved = true;
        return true;
      }
    }
    if (!insideRect(x, y, mTargetX, mTargetY, mTargetW, mTargetH)) {
      return false;
    }
    // 形态切换按钮改成「按下即触发」。
    // 原来这两个键只在抬手时判定，而抬手处理开头有
    //   if (moved) return true;
    // 手指从按下到抬起漂移超过 8 像素就直接返回，按钮永远不响应。
    // 手机上点击漂移 8 像素很常见，所以实测「照图标点也点不动」。
    // 播放键一直是按下触发，这正是它一点就中的原因。
    if (mMode == Mode::Mini) {
      const float cx = mTargetX + mTargetW - 40.0f;
      // 注意：这个分支只在 Mini 形态下进来，所以按一次就必然切 Expanded。
      // 去掉重复触发的关键是「切完立刻 mMoved = true 吞掉后续事件」，
      // 以及 Expanded 分支里同样的处理，见下面。
      // 命中范围比图标本身大一圈：实测玩家照图标点，落点会偏高 20 像素左右。
      // padX/padY 之外 insideButton 还会再加 5 像素基础容差。
      if (insideButton(x, y, cx - 30.0f, mTargetY + 4.0f, 60.0f, 56.0f,
                       10.0f, 10.0f)) {
        mTracking = true;
        mMoved = true;   // 吞掉后面的抬手，避免在新形态上误点
        __android_log_print(ANDROID_LOG_INFO, kTag,
                            "命中: 中面板放大键→大面板 %.0f,%.0f", x, y);
        // 这里是【中面板】右上角的放大键，必须进大面板。
        // 上一版脚本把这里误改成了 Mode::Mini，等于切到自己，所以点不动。
        if (mMode != Mode::Expanded) {
          mMode = Mode::Expanded;
          if (mFirstExpandPending.exchange(false)) {
            mTab = Tab::Recommend;
            mQueueView = 0;
            mFavView = 0;
            mDirty = true;
          }
          placePanel();
        }
        return true;
      }
      if (insideButton(x, y, mTargetX + mTargetW - 72.0f,
                       mTargetY + mTargetH - 40.0f, 56.0f, 36.0f, 4.0f,
                       20.0f)) {
        mTracking = true;
        mMoved = true;
        __android_log_print(ANDROID_LOG_INFO, kTag, "命中: 收成单行条 %.0f,%.0f",
                            x, y);
        if (mMode != Mode::Bar) {
          mMode = Mode::Bar;
          placePanel();
        }
        return true;
      }
      // 上一首 / 播放暂停 / 下一首：同样改成按下即触发。
      // 原来这三个键只在抬手判定，而抬手开头有 if (moved) return true，
      // 手指漂移超过 8 像素动作就整个丢掉，实测点暂停键歌不停。
      {
        // 必须与绘制侧完全一致：rowY 是 y+146，不是 128。
        const float rowY = mTargetY + 146.0f;
        const float rowBottom = mTargetY + mTargetH;
        // 必须与绘制侧一致：按整个面板宽度居中。
        const float miniCenter = mTargetX + mTargetW * 0.5f;
        // 垂直半高 40 覆盖图标直径（36×2=72，留 8px 余量），
        // 同时夹在面板内，不把面板外的触摸算进来。
        const float hitTop = std::max(mTargetY + 2.0f, rowY - 40.0f);
        const float hitBottom = std::min(rowBottom + 12.0f, rowY + 40.0f);
        if (y >= hitTop && y <= hitBottom) {
          // 上一首中心 -84、半径 36，热区 [-120, -48]
          if (x >= miniCenter - 120.0f && x < miniCenter - 48.0f) {
            __android_log_print(ANDROID_LOG_INFO, kTag, "命中: 上一首 %.0f,%.0f",
                                x, y);
            mPendingAction.store(ActionPrevious);
            mTracking = true;
            mMoved = true;
            return true;
          }
          // 播放圆半径 33，热区 [-33, +33]，与两侧各留 15px 空隙
          if (x >= miniCenter - 33.0f && x < miniCenter + 33.0f) {
            __android_log_print(ANDROID_LOG_INFO, kTag,
                                "命中: 播放暂停 %.0f,%.0f", x, y);
            mPendingAction.store(ActionToggle);
            mTracking = true;
            mMoved = true;
            return true;
          }
          // 下一首中心 +84、半径 36，热区 [+48, +120]
          if (x >= miniCenter + 48.0f && x < miniCenter + 120.0f) {
            __android_log_print(ANDROID_LOG_INFO, kTag, "命中: 下一首 %.0f,%.0f",
                                x, y);
            mPendingAction.store(ActionNext);
            mTracking = true;
            mMoved = true;
            return true;
          }
        }
      }
    }

    // 空白处不做动作，也不收起。刚展开时手指位置常常落在空白上，
// 若在这里收起，用户会看到面板一闪就没了，像打不开。
    // 关键：这里只记录「是否按在控件上」，绝不能再提前 return true。
    // 旧实现遇到白名单外的点会直接消费掉事件但不设 mTracking，
    // 抬手时 !mTracking 立刻返回，点击就静默消失了。
    // 白名单本身也容易漏项（子标签行、我的页按钮都曾漏掉），
    // 表现为「只有按钮下半截能点」。改成一律记录，交给抬手统一判定。
    const bool onControl = hitControl(x, y);
    mDownOnControl = onControl;
    // 按下反馈按动作执行，不再覆盖整块面板。持续时间放到刷新循环处理。
    if (action == 0 && onControl) {
      mPressedAction = 1;
      mPressedUntil = nowMs() + 140;
      mDirty = true;
    }
    mTracking = true;
    mMoved = false;
    mDrag = Drag::None;
    mDownX = x;
    mDownY = y;
    mGrabX = x - mMiniX;
    mGrabY = y - mMiniY;
    mDownTimeMs = timeMs;

    // 音量条优先：它在右下角，和进度条不重叠，但要先判。
    // 竖向，从下往上增长，所以比例是 (底 - y) / 高度。
    // 「我的」页不绘制音量条，这里也必须排除，
    // 否则会出现「看不见但右下角能拖」。
    if (mTab != Tab::Mine && mQueueView == 0 && mVolBarH > 0.0f &&
        insideRect(x, y, mVolBarX, mVolBarY, mVolBarW, mVolBarH)) {
      mDrag = Drag::Volume;
      const float top = mVolBarY + 8.0f;
      const float bottom = mVolBarY + mVolBarH - 8.0f;
      const float span = std::max(1.0f, bottom - top);
      mVolume = std::min(1.0f, std::max(0.0f, (bottom - y) / span));
      mDirty = true;
      return true;
    }

    // 落在进度条上就进入拖动进度模式，按下即给出预览位置。
    const float barY =
        (mMode == Mode::Mini)
        ? mTargetY + 94.0f
        : expGeom(mTargetX, mTargetY, mTargetW, mTargetH, mSideT).barY;
    const float barX =
        (mMode == Mode::Mini)
            ? mTargetX + 18.0f
            : expGeom(mTargetX, mTargetY, mTargetW, mTargetH, mSideT).barX;
    const float barW =
        (mMode == Mode::Mini)
            ? mTargetW - 36.0f
            : expGeom(mTargetX, mTargetY, mTargetW, mTargetH, mSideT).barW;
    // 「我的」页上这块区域属于透明度滑块，不能再当作播放进度条，
    // 否则调透明度会顺带把播放进度拖走。
    const bool progressHitAllowed = !(mTab == Tab::Mine);
    const bool progressHit =
        progressHitAllowed && mShowProgress &&
        insideRect(x, y, barX, barY - 28.0f, barW, 60.0f) && mDurationMs > 0;
    // 中面板显示着进度条却没命中：把断在哪一环写清楚，
    // 点一次就能判断是「没命中」还是「命中了但拖不动」。
    if (!progressHit && mMode == Mode::Mini && mShowProgress &&
        gTouchLog != nullptr) {
      std::fprintf(gTouchLog,
                   "进度条未命中 x=%.0f y=%.0f | 条 %.0f,%.0f 宽%.0f"
                   " 时长=%lld 允许=%d 距条y=%.0f\n",
                   x, y, barX, barY, barW,
                   static_cast<long long>(mDurationMs),
                   progressHitAllowed ? 1 : 0, y - barY);
      std::fflush(gTouchLog);
    }
    if (progressHit) {
      if (gTouchLog != nullptr) {
        std::fprintf(gTouchLog,
                     "进度条命中 x=%.0f y=%.0f | 条 %.0f,%.0f 宽%.0f"
                     " 时长=%lld 形态=%d\n",
                     x, y, barX, barY, barW,
                     static_cast<long long>(mDurationMs),
                     static_cast<int>(mMode));
        std::fflush(gTouchLog);
      }
      mDrag = Drag::Progress;
      // 必须置位：移动事件在分发前面就有一道 `if (!mTracking) return false`，
      // 而进度条的拖动处理在那道门之后。不置位的话每次移动都被挡住，
      // 表现就是「进度条按得下、拖不动」。
      mTracking = true;
      const float ratio = std::min(1.0f, std::max(0.0f, (x - barX) / barW));
      mDragSeekMs = static_cast<long long>(mDurationMs * ratio);
      mPositionMs = mDragSeekMs;
      mDirty = true;
    } else if (mMode == Mode::Expanded && mQueueView == 0 &&
               mTab != Tab::Mine &&
               x >= expGeom(mTargetX, mTargetY, mTargetW, mTargetH, mSideT).lyrX &&
               x <= expGeom(mTargetX, mTargetY, mTargetW, mTargetH, mSideT).lyrX +
                          expGeom(mTargetX, mTargetY, mTargetW, mTargetH, mSideT).lyrW &&
               y >= expGeom(mTargetX, mTargetY, mTargetW, mTargetH, mSideT).lyrY - 24.0f &&
               y <= mTargetY + mTargetH - 20.0f) {
      // 歌词区按下：进入预览拖动，先不改变位置，只记录起点。
      mDrag = Drag::Lyric;
      mTracking = true;
      mLyricDragOn = true;
      mGrabY = y;
      mLyricScrollAtMs = nowMs();
      mDirty = true;
      return true;
    } else if (mMode == Mode::Expanded) {
      const float listH = listHeightFor();
      const float trackX =
          mTargetX + 24.0f +
          expGeom(mTargetX, mTargetY, mTargetW, mTargetH, mSideT).leftW - 10.0f;
      const int visible = std::max(1, static_cast<int>(listH / 54.0f));
      const int maxScroll = std::max(0, static_cast<int>(mTrackCount) - visible);
      // 「我的」页不认这条滚动条：它只服务 mListScroll，
      // 在我的页按下会进 Drag::ScrollThumb，把左栏滚动抢走。
      if (mTab != Tab::Mine && maxScroll > 0 &&
          insideRect(x, y, trackX - 12.0f, mTargetY + 104.0f, 30.0f, listH)) {
        const float trackH = listH - 4.0f;
        float thumbH = trackH * static_cast<float>(visible) /
                       static_cast<float>(std::max(1, static_cast<int>(mTrackCount)));
        thumbH = std::max(36.0f, thumbH);
        const float travel = trackH - thumbH;
        float ratio = static_cast<float>(mListScroll) /
                      static_cast<float>(maxScroll);
        ratio = std::min(1.0f, std::max(0.0f, ratio));
        const float thumbY = mTargetY + 104.0f + 2.0f + travel * ratio;
        if (y >= thumbY && y <= thumbY + thumbH) {
          mGrabY = y - thumbY;
        } else {
          const float nextRatio =
              std::min(1.0f, std::max(0.0f, (y - mTargetY - 104.0f - 2.0f) /
                                                 std::max(1.0f, travel)));
          mListScroll = nextRatio * maxScroll;
          mGrabY = thumbH * 0.5f;
        }
        mDrag = Drag::ScrollThumb;
        mDirty = true;
      } else if (insideRect(
                     x, y, mTargetX + 24.0f, mTargetY + 104.0f,
                     expGeom(mTargetX, mTargetY, mTargetW, mTargetH, mSideT).leftW,
                     listH)) {
        // 列表区域按下即进入滚动模式，抬手没移动才当作选中某一首。
        mDrag = Drag::List;
        mGrabY = y;
      }
    }
    return true;
  }

  if (action == 2) {
    // 透明度滑块拖动：按下已定位，移动时继续跟随，实时预览。
    if (mDrag == Drag::AlphaSlider && mAlphaDragIdx >= 0 &&
        mAlphaSliderW > 0.0f) {
      const float ratio =
          std::min(1.0f, std::max(0.0f, (x - mAlphaSliderX) / mAlphaSliderW));
      const float v = 0.10f + ratio * 0.90f;
      if (mAlphaDragIdx == 0) {
        mPanelAlpha = v;
      } else if (mAlphaDragIdx == 1) {
        mAlphaMini = v;
      } else {
        mAlphaBar = v;
      }
      mDirty = true;
      return true;
    }
    // 3D 歌词滑块拖动：实时改值并立刻推给世界渲染。
    // 落盘交给抬手路径统一做，拖动中每帧写文件没必要。
    if (mDrag == Drag::WorldSlider && m3DDragIdx >= 0 && m3DSliderW > 0.0f) {
      const float ratio =
          std::min(1.0f, std::max(0.0f, (x - m3DSliderX) / m3DSliderW));
      setWorldParamByRatio(m3DDragIdx, ratio);
      mDirty = true;
      return true;
    }
    // 音量拖动：实时跟随手指，不改变其它拖动状态。
    if (mDrag == Drag::Volume) {
      const float top = mVolBarY + 8.0f;
      const float bottom = mVolBarY + mVolBarH - 8.0f;
      const float span = std::max(1.0f, bottom - top);
      mVolume = std::min(1.0f, std::max(0.0f, (bottom - y) / span));
      mDirty = true;
      return true;
    }
    if (!mTracking) {
      return false;
    }
    // 单行迷你条拖动交给下面通用的 Drag::Panel 处理，不需要虚影。
    if (std::fabs(x - mDownX) > 8.0f || std::fabs(y - mDownY) > 8.0f) {
      mMoved = true;
      if (mDrag == Drag::None) {
        mDrag = Drag::Panel;
      }
    }

    if (mDrag == Drag::RecTabScroll) {
      // 栏条是横向的：位移只取 x，纵向差一律忽略。
      const float dX = std::fabs(x - mDownX);
      const float dY = std::fabs(y - mDownY);
      // 横向优先：竖着划超过 24px 且明显大于横向位移时，
      // 说明玩家想拖的是面板，把手势交回 Panel；
      // 否则斜向拖动会被当成横向滚动，面板反而拖不动。
      if (dY > 24.0f && dY > dX * 1.6f) {
        mDrag = Drag::Panel;
      } else {
        // 手指右移 → 内容跟着右移，也就是偏移减小。
        mRecTabScroll -= (x - mRecTabGrabX);
        if (mRecTabScroll < 0.0f) {
          mRecTabScroll = 0.0f;
        }
        if (mRecTabScroll > mRecTabMaxScroll) {
          mRecTabScroll = mRecTabMaxScroll;
        }
        mRecTabGrabX = x;
        mDirty = true;
        return true;
      }
    }
    if (mDrag == Drag::MineScroll) {
      // 只在「我的」页处理：抬手事件可能丢，mDrag 会一直挂着，
      // 不设这个条件的话，回到播放页拖进度条会被这里当成滚动吃掉。
      if (!(mTab == Tab::Mine && mQueueView == 0)) {
        mDrag = Drag::None;
        return false;
      }
      // 手指下移 → 内容跟着下移，也就是 scroll 减小
      mMineScroll -= (y - mMineGrabY);
      if (mMineScroll < 0.0f) {
        mMineScroll = 0.0f;
      }
      if (mMineScroll > mMineMaxScroll) {
        mMineScroll = mMineMaxScroll;
      }
      mMineGrabY = y;
      mDirty = true;
      return true;
    }
    if (mDrag == Drag::Lyric) {
      const float lineH2 =
          expGeom(mTargetX, mTargetY, mTargetW, mTargetH, mSideT).lyrLineH;
      // 手指下移 = 内容跟着下移 = 看到更早的行。
      // 方向修正：手指下移 = 内容下移 = 看到更早的行（偏移量减小）。
      mLyricUserScroll -= (y - mGrabY) / lineH2;
      const float cur = static_cast<float>(mCurrentLyric);
      const float total =
          static_cast<float>(mLyrics.empty() ? 0 : mLyrics.size() - 1);
      const float maxDown = total - cur;
      mLyricUserScroll = std::min(maxDown, std::max(-cur, mLyricUserScroll));
      mGrabY = y;
      mLyricScrollAtMs = nowMs();
      mDirty = true;
      return true;
    }
    if (mDrag == Drag::List) {
      // 行高必须和绘制侧一致：绘制用 max(54, 40*字号)，
      // 这里原来写死 54，字号 >1.35 时两者不同，滚动位移与实际
      // 行位置对不上，表现就是「滑一下卡一下」。
      const float kRowH = std::max(54.0f, 40.0f * mFontScale);
      const float listH = listHeightFor();
      const int maxRows = static_cast<int>(listH / kRowH);
      float maxScroll = static_cast<float>(mTrackCount) -
                        static_cast<float>(maxRows);
      if (maxScroll < 0.0f) {
        maxScroll = 0.0f;
      }
      mListScroll -= (y - mGrabY) / kRowH;
      if (mListScroll < 0.0f) {
        mListScroll = 0.0f;
      }
      // 滑到底部时请求下一批。必须在钳制之前判断，否则永远等于上限。
      //
      // 只对「收藏页 → 某个歌单的第二层」生效。
      // 推荐页（红心/探索/小众）和搜索结果是固定列表，没有下一页；
      // 1.64 漏了这个限制，在这些页面滑到底时也发请求，
      // main 会按「上一次打开的收藏歌单」去拉第 N 页，
      // 把不相干的歌追加到当前列表里 —— 表现为列表越滑越长。
      if (!mNoMoreTracks && mTrackCount > 0 &&
          mListScroll >= maxScroll - 0.5f && mTab == Tab::Favorites &&
          mFavView == 1 && mQueueView == 0) {
        const long long nowT = nowMs();
        if (mMoreTracksAtMs == 0 || nowT - mMoreTracksAtMs > 800) {
          mMoreTracksAtMs = nowT;
          mMoreTracksRequest.store(1);
        }
      }
      if (mListScroll > maxScroll) {
        mListScroll = maxScroll;
      }
      mGrabY = y;
      mDirty = true;
      return true;
    }

    if (mDrag == Drag::ScrollThumb) {
      const float listH = listHeightFor();
      const int visible = std::max(1, static_cast<int>(listH / 54.0f));
      const int total = std::max(1, static_cast<int>(mTrackCount));
      const float maxScroll =
          static_cast<float>(std::max(0, total - visible));
      const float trackH = listH - 4.0f;
      float thumbH = trackH * static_cast<float>(visible) /
                     static_cast<float>(total);
      thumbH = std::max(36.0f, thumbH);
      const float travel = trackH - thumbH;
      float ratio = (y - mGrabY - (mTargetY + 106.0f)) /
                    std::max(1.0f, travel);
      ratio = std::min(1.0f, std::max(0.0f, ratio));
      mListScroll = ratio * maxScroll;
      mDirty = true;
      return true;
    }

    if (mDrag == Drag::Progress) {
      const float barX =
          (mMode == Mode::Mini) ? mTargetX + 18.0f
                                : expGeom(mTargetX, mTargetY, mTargetW, mTargetH, mSideT).barX;
      const float barW =
          (mMode == Mode::Mini)
              ? mTargetW - 36.0f
              : expGeom(mTargetX, mTargetY, mTargetW, mTargetH, mSideT).barW;
      const float ratio = std::min(1.0f, std::max(0.0f, (x - barX) / barW));
      if (mDurationMs > 0) {
        long long target = static_cast<long long>(mDurationMs * ratio);
        if (mPlayableMs > 0 && target > mPlayableMs) {
          target = mPlayableMs;
        }
        mDragSeekMs = target;
        mPositionMs = mDragSeekMs;
        mDirty = true;
      }
    } else if (mDrag == Drag::Panel && mMode == Mode::Bar) {
      // 单行迷你条：位置存到 ballX / ballY，和中窗口的 miniX / miniY 分开，
      // 两种形态各自记住自己的位置。
      // 旧代码这里只判了 Mode::Mini，单行条永远进不来，
      // 表现就是「按住拖不动」。
      mBallX = x - mGrabX;
      mBallY = y - mGrabY;
      mBallX = std::min(std::max(mBallX, 0.0f),
                        std::max(0.0f, mScreenW - mTargetW));
      mBallY = std::min(std::max(mBallY, 0.0f),
                        std::max(0.0f, mScreenH - mTargetH));
      mHasBallPos = true;
      mAnimating = false;
      mTargetX = mBallX;
      mTargetY = mBallY;
      mPanelX = mBallX;
      mPanelY = mBallY;
      // 一旦真的移动过，就不能再当成「轻点放大」。
      mBarTapCandidate = false;
      mDirty = true;
    } else if (mDrag == Drag::Panel && mMode == Mode::Mini) {
      mMiniX = x - mGrabX;
      mMiniY = y - mGrabY;
      if (mMiniX + mTargetW > mScreenW) {
        mMiniX = mScreenW - mTargetW - 12.0f;
      }
      if (mMiniY + mTargetH > mScreenH) {
        mMiniY = mScreenH - mTargetH - 12.0f;
      }
      mMiniX = std::max(0.0f, mMiniX);
      mMiniY = std::max(0.0f, mMiniY);
      mAnimating = false;
      mTargetX = mMiniX;
      mTargetY = mMiniY;
      mPanelX = mMiniX;
      mPanelY = mMiniY;
      mDirty = true;
    }
    return true;
  }

  if (action == 3) {
    // 宿主取消手势：不落位，形态与位置都保持原样。
    mBallGhostActive = false;
    mBallPending = false;
    mTracking = false;
    mDrag = Drag::None;
    mBarTapCandidate = false;
    return false;
  }

  if (action != 1) {
    return false;
  }
  // 推荐页栏目条抬手补判：拖动过就是滚动，没拖就是点选。
  if (mRecTapPending) {
    mRecTapPending = false;
    const bool dragging = (mDrag == Drag::RecTabScroll);
    const float dx = std::fabs(x - mRecTapX);
    bool hit = false;
    // 必须确认此刻还在推荐页。mRecTapPending 是按下时置位的，
    // 抬手之前可能已经切到别的页；不加守卫就会「在别的页抬手 -> 切回推荐」，
    // 这就是「我的页触摸穿透到推荐」的直接来源。
    if (dragging && dx <= 10.0f && mTab == Tab::Recommend &&
        mQueueView == 0) {
      hit = recTabTapLocked(x, y, deferred);
    }
    if (dragging) {
      mDrag = Drag::None;
    }
    if (hit) {
      return true;
    }
  }
  // 「我的」页抬手补判。
  // 按下时如果落在列表区域内，手势已被 Drag::MineScroll 捕获，
  // 按钮判定没有执行；这里在抬手时决定它是「点击」还是「滚动」。
  // 阈值 10px：小于算抖动，大于算滚动，和歌单列表一致。
  // 不能直接 return，要让下面的 saveState 等收尾逻辑照常跑。
  if (mMineTapPending) {
    mMineTapPending = false;
    const bool dragging = (mDrag == Drag::MineScroll);
    const float dy = std::fabs(y - mMineTapY);
    const bool moved = dy > 10.0f;
    bool hit = false;
    if (!moved && dragging) {
      // 没滑动 → 当成点击，补发按钮。命中就吃掉这次抬手。
      hit = mineButtonsHitLocked(0, x, y, deferred);
    }
    __android_log_print(ANDROID_LOG_INFO, kTag,
                        "æçé¡µæ¬æ "
                        "æå¨=%d ä½ç§»=%.0f "
                        "è¡¥å¤=%d",
                        dragging ? 1 : 0, dy, hit ? 1 : 0);
    if (hit) {
      mDrag = Drag::None;
      mTracking = false;
      return true;
    }
    // 无论补发是否命中，滚动到此结束。
    mDrag = Drag::None;
  }
  // 抬手：不清按下态，让它按 140ms 窗口自然过期。
  // 原来这里立刻清零，而手指抬起通常快于 140ms，
  // 结果按下反馈（外扩亮底 / 图标变强调色）一帧都没画出来过，
  // 表现就是"按了没反应"。过期由 submit() 统一收尾。
  mAlphaDragIdx = -1;
  m3DDragIdx = -1;
  mDirty = true;
  saveState();

  if (!mTracking) {
    return false;
  }

  // 单行迷你条没有长按手势：拖动由 Drag::Panel 在移动阶段处理，
  // 抬起阶段只需让下面统一的落位逻辑收尾，不再区分短按/长按。
  mTracking = false;
  const bool moved = mMoved;
  const Drag drag = mDrag;
  mDrag = Drag::None;
  // 单行条上「轻点歌名」= 放大到中窗口。
  // 这样三层之间的路是通的：单行条 -> 中窗口 -> 大面板，
  // 反向也能从大面板 X 回到中窗口、从中窗口右下角回到单行条。
  // 只认「短按且没移动」：长按不放（准备拖动但没拖动）不算放大，
  // 否则玩家按住想挪位置，一松手就跳形态。
  const bool barTap = mBarTapCandidate && !mMoved && (mMode == Mode::Bar) &&
                      (timeMs - mDownTimeMs) < 400;
  mBarTapCandidate = false;

  if (drag == Drag::Lyric) {
    // 抬手：结束拖动，2.5s 后开始自动回位。
    mLyricDragOn = false;
    mLyricScrollAtMs = timeMs;
    return true;
  }
  if (drag == Drag::Progress) {
    if (mDragSeekMs >= 0) {
      mPendingSeek.store(mDragSeekMs);
      mDragSeekMs = -1;
    }
    return true;
  }
  if (drag == Drag::ScrollThumb) {
    return true;
  }
  if (barTap) {
    // 同上：关掉中面板后，点单行条要直接展开成大面板，不能拐回中面板。
    mMode = mDisableMini ? Mode::Expanded : Mode::Mini;
    placePanel();
    return true;
  }
  // 点击容差。这里和「移动阶段 8px 置 mMoved」是两套阈值：
  // 8~20px 之间处于既算移动又算点击的模糊带，超过 20px 这一次点击就丢。
  // 右侧那排图标键只有 44~48px 宽，偏 20px 就出界，所以先坏的是右边；
  // 左侧列表整行 540 宽、行高 54，同样的偏差仍在行内，看起来「左边是好的」。
  // 提到 36px：既覆盖手机横屏伸手按右侧的常见漂移，也远小于真正的拖动位移。
  const bool stableTap = std::fabs(x - mDownX) < 36.0f &&
                         std::fabs(y - mDownY) < 36.0f;
  if (moved && !stableTap) {
    if (gTouchLog != nullptr) {
      std::fprintf(gTouchLog,
                   "丢弃(漂移过大) x=%.0f y=%.0f 按下=%.0f,%.0f 漂移=%.0f,%.0f\n",
                   x, y, mDownX, mDownY, x - mDownX, y - mDownY);
      std::fflush(gTouchLog);
    }
    return true;
  }
  // 700ms 太紧：手机点小图标按 600~800ms 很常见，一超就被整下丢掉。
  if (timeMs - mDownTimeMs > 1600) {
    if (gTouchLog != nullptr) {
      std::fprintf(gTouchLog, "丢弃(按压过久) x=%.0f y=%.0f 按住=%lldms\n", x, y,
                   timeMs - mDownTimeMs);
      std::fflush(gTouchLog);
    }
    return true;
  }

  if (mMode == Mode::Mini) {
    const float cx = mTargetX + mTargetW - 40.0f;
    if (insideButton(x, y, cx - 26.0f, mTargetY + 8.0f, 52.0f, 48.0f, 10.0f, 2.0f)) {
      mMode = Mode::Expanded;
      if (mFirstExpandPending.exchange(false)) {
        mTab = Tab::Recommend;
        mQueueView = 0;
        mFavView = 0;
        mDirty = true;
      }
      placePanel();
      return true;
    }
    if (insideButton(x, y, mTargetX + mTargetW - 72.0f,
                    mTargetY + mTargetH - 40.0f, 56.0f, 36.0f, 4.0f, 14.0f)) {
      mMode = Mode::Bar;
      placePanel();
      return true;
    }
    // 迷你条控制键：绘制圆心在 y+162、最大圆直径 62，
// 实际覆盖 y+131 到 y+193。命中区必须与绘制对齐，
// 否则上半截 25 像素是死区，表现为「只有下半格能点」。
    const float rowY = mTargetY + 128.0f;
    const float rowBottom = mTargetY + mTargetH;
    // 与绘制侧一致：整个面板居中（不能扣掉封面宽度）。
    const float miniCenter = mTargetX + mTargetW * 0.5f;
    if (y >= rowY && y <= rowBottom) {
      if (x >= miniCenter - 100.0f && x < miniCenter - 30.0f) {
        mPressRectX = miniCenter - 100.0f;
        mPressRectY = rowY;
        mPressRectW = 70.0f;
        mPressRectH = rowBottom - rowY;
        mPressedUntil = nowMs() + 140;
        mPendingAction.store(ActionPrevious);
        return true;
      }
      if (x >= miniCenter - 30.0f && x < miniCenter + 30.0f) {
        mPressRectX = miniCenter - 30.0f;
        mPressRectY = rowY;
        mPressRectW = 60.0f;
        mPressRectH = rowBottom - rowY;
        mPressedUntil = nowMs() + 140;
        // 按下即缩小，抬手（action==1/3）统一清除
        mPlayKeyDown = true;
        mPendingAction.store(ActionToggle);
        return true;
      }
      if (x >= miniCenter + 30.0f && x < miniCenter + 100.0f) {
        mPressRectX = miniCenter + 30.0f;
        mPressRectY = rowY;
        mPressRectW = 70.0f;
        mPressRectH = rowBottom - rowY;
        mPressedUntil = nowMs() + 140;
        mPendingAction.store(ActionNext);
        return true;
      }
      // 收藏：三大件右边一格。和单行条、大面板用同一个动作。
      // 收藏要联网，必须在锁外执行，所以走 deferred。
      if (x >= miniCenter + 100.0f && x < miniCenter + 170.0f) {
        mPressRectX = miniCenter + 100.0f;
        mPressRectY = rowY;
        mPressRectW = 70.0f;
        mPressRectH = rowBottom - rowY;
        mPressedUntil = nowMs() + 140;
        mPressedAction = 12;
        deferred = [this] { toggleFavoriteOnCurrent(); };
        mDirty = true;
        return true;
      }
    }
    return true;
  }

  // Expanded 模式：右上角比例切换键（必须在关闭键判定之前）。
  if (mMode == Mode::Expanded) {
    const ExpGeom tg2 = expGeom(mTargetX, mTargetY, mTargetW, mTargetH, mSideT);
    if (insideButton(x, y, tg2.toggX - 20.0f, tg2.toggY - 20.0f, 40.0f, 40.0f,
                     4.0f, 6.0f)) {
      mSideAnimFrom = mSideT;
      mSideTarget = (mSideTarget > 0.5f) ? 0.0f : 1.0f;
      mSideAnimAtMs = nowMs();
      mDirty = true;
      setNoticeLocked(mSideTarget > 0.5f ? "播放器加宽" : "列表加宽", 1200);
      return true;
    }
    // ===== 歌源切换：展开时先判行，再判按钮 =====
    {
      const SrcGeom srcG = srcGeom(mTargetX, mTargetY, mTargetW, mTargetH,
                                   mSrcT, kSourceCount);
      if (insideButton(x, y, srcG.btnX - 38.0f, srcG.btnY - 38.0f, 76.0f, 76.0f,
                       8.0f, 10.0f)) {
        mSrcAnimFrom = mSrcT;
        mSrcTarget = (mSrcTarget > 0.5f) ? 0.0f : 1.0f;
        mSrcAnimAtMs = nowMs();
        mDirty = true;
        return true;
      }
    }
  }
  // 未登录：右上角是「登录」按钮（绘制在 x+w-286 起的 100x44）。
  // 命中必须与绘制同源，否则会出现「看得见点不中」。
  const float loginX = mTargetX + mTargetW - 292.0f;
  // 绘制侧已经不给本地源画登录按钮，命中侧必须同步。
  if (mMusicSource != "local" && !currentLogged() &&
      insideButton(x, y, loginX, mTargetY + 6.0f, 108.0f, 54.0f, 6.0f, 8.0f)) {
    __android_log_print(ANDROID_LOG_INFO, kTag, "点击登录入口");
    mLoginPage = true;
    mLoginField = 0;
    mSmsMode = false;
    mQrReady = false;
    mQrMsg = "正在获取二维码";
    // 登录页形态必须由当前音源决定，绝不能把别的源的扫码流程套过来。
    // 原来只区分 netease 与「其他」，QQ/酷狗/本地全部落到 mPendingQr
    // （酷狗服务库扫码），文案却按 currentSourceName() 拼成
    // 「手机打开 QQ 音乐扫一扫」—— 用户看到的就是错源登录。
    mNeteaseLoginMode = (mMusicSource == "netease");
    mQqLoginMode = (mMusicSource == "qq");
    if (mNeteaseLoginMode) {
      mPendingNeteaseLogin.store(1);
    } else if (mQqLoginMode) {
      // QQ 音乐：走 QQ 互联扫码（ptqrshow / ptqrlogin）。
      mPendingQqLogin.store(1);
    } else if (mMusicSource == "kugoucon" || mMusicSource == "kugou") {
      // 酷狗音乐与酷狗概念版是同一个酷狗账号，走同一条扫码通道。
      // 之前 kugou 落到 else 提示「不支持扫码登录」，是把用户往别的源赶。
      mPendingQr.store(1);
    } else {
      mLoginPage = false;
      if (mMusicSource == "local") {
        setNoticeLocked("本地音乐不需要登录", 2200);
      } else {
        setNoticeLocked("当前音源暂不支持扫码登录", 2400);
      }
      mDirty = true;
      return true;
    }
    mDirty = true;
    setNoticeLocked("请选择登录方式", 2000);
    return true;
  }
  // 右上角头像入口已删除（绘制与触摸一起）。
  // 原热区在 mTargetX + mTargetW - 184 起 56x56，点击只是把 mLoginPage 打开，
  // 与「我的」页重复，用户要求去掉。
// 大面板的播放模式与收藏键。
  // 位置必须与绘制侧一致：infoX = mTargetX + 620 + coverShift。
  // 这两个键在三大件的左右各 62px 处，三大件本身没有独立分支
  // （整块被 hitControl 吞掉后按相对坐标分流），所以必须在这里先判，
  // 否则点击会被三大件抢走。
  {
    const ExpGeom tg = expGeom(mTargetX, mTargetY, mTargetW, mTargetH, mSideT);
    const float colCx2 = tg.subX;
    const float btnY2 = tg.subY;
    // 播放方式键：infoX + 230（三大件右侧第一格），坐标与绘制侧一致。
    // 绘制侧去掉了圆底、图标放大到 30，中心与三大件同高（y+318）。
    // 热区 48x56 以该中心对齐，上下各留 28，不会有点不到的死区。
    if (insideButton(x, y, colCx2 - tg.subGap - tg.subR, btnY2 - 28.0f, 56.0f, 56.0f, 2.0f,
                     4.0f)) {
      if (gTouchLog != nullptr) {
        std::fprintf(gTouchLog, "命中 播放模式 x=%.0f y=%.0f\n", x, y);
        std::fflush(gTouchLog);
      }
      if (mEngine != nullptr) {
        mEngine->cyclePlayMode();
        setNoticeLocked(
            std::string("播放模式: ") +
                (mEngine->playMode() == AudioEngine::PlayMode::Shuffle
                     ? "随机"
                     : (mEngine->playMode() == AudioEngine::PlayMode::RepeatOne
                            ? "单曲循环"
                            : "顺序")),
            1800);
      }
      mDirty = true;
      return true;
    }
    // 三条杠：播放队列侧栏（infoX + 390）。
    if (insideButton(x, y, colCx2 + tg.subGap - tg.subR, btnY2 - 28.0f, 56.0f, 56.0f, 2.0f,
                     4.0f)) {
      if (gTouchLog != nullptr) {
        std::fprintf(gTouchLog, "命中 播放队列 x=%.0f y=%.0f\n", x, y);
        std::fflush(gTouchLog);
      }
      toggleQueueViewLocked();
      return true;
    }
    // 收藏键：infoX + 310（播放方式右边一格）。
    if (insideButton(x, y, colCx2 - tg.subR, btnY2 - tg.subR, 56.0f, 56.0f, 2.0f,
                     4.0f)) {
      if (gTouchLog != nullptr) {
        std::fprintf(gTouchLog, "命中 收藏 x=%.0f y=%.0f\n", x, y);
        std::fflush(gTouchLog);
      }
      deferred = [this] { toggleFavoriteOnCurrent(); };
      mDirty = true;
      return true;
    }
  }

  // 右上角叉号：收回中面板；关掉中面板时直接回单行条。
  if (insideButton(x, y, mTargetX + mTargetW - 64.0f, mTargetY + 12.0f, 48.0f,
                 52.0f, 8.0f, 10.0f)) {
    mMode = mDisableMini ? Mode::Bar : Mode::Mini;
    placePanel();
    return true;
  }

  // 右下角减号：缩成单行迷你条
  if (insideButton(x, y, mTargetX + mTargetW - 72.0f,
                 mTargetY + mTargetH - 40.0f, 56.0f, 36.0f, 4.0f, 14.0f)) {
    mMode = Mode::Bar;
    placePanel();
    return true;
  }

  // 输入框与确定键
  const float inputY = mTargetY + 52.0f;
  // 与 expGeom 同源：变形后所有判定跟着左列宽度走。
  const float panelLW =
      expGeom(mTargetX, mTargetY, mTargetW, mTargetH, mSideT).leftW;
  const float listLeft = mTargetX + 24.0f;
  // 专辑层的返回键必须放在输入框之前判断。
  // 两者位置几乎完全重叠（都是 x+24 起、y+52 起，高度 36 / 40），
  // 输入框在前时永远先命中 —— 表现就是「点返回弹出键盘、返回没反应」。
  if (mTab == Tab::Search && mAlbumView == 1 && mQueueView == 0 &&
      insideButton(x, y, listLeft, inputY, 96.0f, 36.0f, 2.0f, 6.0f)) {
    __android_log_print(ANDROID_LOG_INFO, kTag, "专辑页: 返回");
    mAlbumView = 0;
    mAlbumOpenName.clear();
    mListScroll = 0.0f;
    // 退出这一层必须同时收起输入态，否则键盘还挂在屏幕上。
    mInputActive = false;
    mDirty = true;
    return true;
  }
  // 歌手详情页没有搜索框：输入框热区必须排除，否则它盖住返回键。
  if (mTab == Tab::Search && mAlbumView == 0 && mArtistView == 0 &&
      mQueueView == 0 &&
      insideButton(x, y, listLeft, inputY, panelLW - 74.0f, 40.0f, 4.0f, 12.0f)) {
    __android_log_print(ANDROID_LOG_INFO, kTag,
                        "点击输入框: 键盘回调=%d 文本回调=%d",
                        mShowKeyboard != nullptr ? 1 : 0,
                        mRegisterText != nullptr ? 1 : 0);
    mInputActive = true;
    if (mShowKeyboard != nullptr) {
      deferred = [this] { mWantKeyboard.store(1); };
    } else {
      __android_log_print(ANDROID_LOG_WARN, kTag, "软键盘接口未解析到");
    }
    setNoticeLocked("输入完成后点确定", 2500);
    return true;
  }
  if (mTab == Tab::Search && mQueueView == 0 && mArtistView == 0 &&
      mAlbumView == 0 &&
      insideButton(x, y, listLeft + panelLW - 66.0f, inputY, 66.0f, 40.0f, 4.0f, 12.0f)) {
    if (mInputText.empty()) {
      // 输入框是空的：点确定等于「清空搜索」，回到干净状态。
      // 原来无条件提交空串，main 侧把空串当无效查询直接忽略，
      // 于是界面上还留着上一次的结果，看起来像没反应。
      mSearchSubmit.store(0);
      mPendingSearchText.clear();
      mShownTracks.clear();
      mTrackCount = 0;
      mSearchAlbums.clear();
      mSearchArtists.clear();
      mSearchKind = 0;
      mArtistView = 0;
      mAlbumView = 0;
      mQueueView = 0;
      mListScroll = 0.0f;
      mInputActive = false;
      mWantKeyboard.store(0);
      setNoticeLocked("已清空搜索", 1500);
      mDirty = true;
      return true;
    }
    // 本地源下，搜索框就是「目录输入框」：填的路径直接当扫描目录。
    // 这样玩家自己填、随时改，也不用再造一套输入界面。
    if (mMusicSource == "local") {
      mLocalDir = mInputText;
      mLocalDirPending = mInputText;
      mPendingLocalScan.store(1);
      mInputActive = false;
      mWantKeyboard.store(0);
      setNoticeLocked("正在扫描 " + mInputText, 2500);
      saveState();
      mDirty = true;
      __android_log_print(ANDROID_LOG_INFO, kTag, "提交本地目录: %s",
                          mInputText.c_str());
      return true;
    }
    mPendingSearchText = mInputText;
    mSearchSubmit.store(1);
    return true;
  }

  // 底部四个一级入口：搜索、推荐、收藏、我的。
  const float tabY = mTargetY + mTargetH - 54.0f;
  const bool localNav = (mMusicSource == "local");
  const int navCount = localNav ? 2 : 4;
  const float tabW = panelLW / static_cast<float>(navCount);
  // 必须「按下点也在导航栏内」才切页。
  // 只判抬手位置时，从「我的」页内容区按下、抬手滑到导航栏会误切页
  // —— 这就是「触摸穿透到推荐」的真正路径。
  if (mQueueView == 0 && mTabPressOnBar &&
      insideButton(x, y, listLeft, tabY, panelLW, 40.0f, 0.0f, 12.0f)) {
    const int slot = static_cast<int>((x - listLeft) / tabW);
    // 显示位次 -> Tab 枚举值，必须与绘制侧 tabEnums 一致。
    const int slotToTab[4] = {
        (localNav ? static_cast<int>(Tab::Recommend)
                  : static_cast<int>(Tab::Search)),
        (localNav ? static_cast<int>(Tab::Mine)
                  : static_cast<int>(Tab::Recommend)),
        (localNav ? static_cast<int>(Tab::Mine)
                  : static_cast<int>(Tab::Favorites)),
        static_cast<int>(Tab::Mine)};
    if (slot >= 0 && slot < navCount) {
      const int tab = slotToTab[slot];
      // 搜索、收藏、我的需要登录后才能使用；推荐页的「探索/小众」也要登录，
      // 但推荐页本身默认进红心，未登录时红心也是空的，所以一并拦住更清楚。
      // 本地源不需要登录。搜索页在本地源下兼作「目录输入框」，
      // 一律拦住的话玩家就没有地方填路径了。
      const bool localSource = (mMusicSource == "local");
      if (!localSource && !loggedInCurrent() &&
          tab != static_cast<int>(Tab::Recommend)) {
        // 酷狗音乐是网页接口，本来就没有账号体系，
        // 只弹「请先登录」会让玩家对着一个永远登不上的源发呆。
        setNoticeLocked(mMusicSource == "kugou"
                            ? "请先在酷狗概念版登录（同一个酷狗账号）"
                            : "请先登录",
                        2500);
        return true;
      }
      if (mTab != static_cast<Tab>(tab)) {
        mTabAnimStartMs = nowMs();
      } else {
        // 同一个一级页再点也重放动画，避免「点一次要等一会儿才有反应」的观感。
        mTabAnimStartMs = nowMs();
      }
      mTab = static_cast<Tab>(tab);
      // 进收藏页就重新拉一次：玩家刚点过爱心，切过来必须立刻看到结果。
      if (mTab == Tab::Favorites) {
        mFavoriteListRequest.store(1);
      }
      mListScroll = 0.0f;
      mDirty = true;
      const int subTab = mRecTab;
      // 回调会回头调 setListTracks，而本函数已持界面锁，
      // 锁不可重入，在锁内回调会直接把自己锁死。
      deferred = [this, tab, subTab] {
        if (mTabChangeHandler) {
          mTabChangeHandler(tab);
        }
        if (mTabHandler) {
          mTabHandler(tab == 1 ? 10 + subTab : tab);
        }
      };
    }
    return true;
  }
  // ── 推荐页栏目条：滚动优先，抬手定夺 ──
  // 和「我的」页同一套思路：按下先占手势，拖动就是滚动，
  // 没拖才当成点选。常量必须与绘制侧逐字一致。
  if (mTab == Tab::Recommend && mQueueView == 0) {
    const float kRecBarW = std::min(
        540.0f, expGeom(mTargetX, mTargetY, mTargetW, mTargetH, mSideT).leftW);
    constexpr float kRecBarH = 56.0f;
    const float recBarX = mTargetX + 24.0f;
    const float recBarY = mTargetY + 46.0f;
    const int recCount = static_cast<int>(mRecTabNames.size());
    const float kRecItemW = recItemWidth(kRecBarW, recCount);
    const float recMax =
        std::max(0.0f, kRecItemW * static_cast<float>(recCount) - kRecBarW);

    if (action == 0) {
      mRecTapPending = false;
    }
    if (action == 0 && x >= recBarX && x <= recBarX + kRecBarW &&
        y >= recBarY && y <= recBarY + kRecBarH) {
      mDrag = Drag::RecTabScroll;
      mTracking = true;
      mRecTabGrabX = x;
      mRecTapX = x;
      mRecTapPending = true;
      mRecTabMaxScroll = recMax;
      mDownX = x;
      mDownY = y;
      mMoved = false;
      mDownTimeMs = timeMs;
      return true;
    }
    // 内容不足一屏且不在条内：维持原来的即时点选路径。
    if (recMax <= 0.5f && !mRecTapPending &&
        recTabTapLocked(x, y, deferred)) {
      return true;
    }
  }

const float listX = mTargetX + 40.0f;
  // 与绘制侧共用 listTopFor()，杜绝「画在一处、点另一处」。
  const float listY = listTopFor();
  const float listW =
      expGeom(mTargetX, mTargetY, mTargetW, mTargetH, mSideT).leftW;
  // 必须与绘制侧的行高公式完全一致，否则点击会错行。
  const float rowH = std::max(54.0f, 40.0f * mFontScale);
  // 专辑层的返回键已经在「输入框」之前处理掉了（见上方说明），
  // 这里不再重复判断，避免两处坐标各自演化后再次错位。

  // ============ 歌手页（优先于搜索页与列表行）============
  if (mTab == Tab::Search && mArtistView == 1 && mAlbumView == 0 &&
      mQueueView == 0) {
    // 返回键：与绘制侧同坐标（listLeft, mTargetY+70, 96x28）。
    if (insideButton(x, y, listLeft, mTargetY + 70.0f, 96.0f, 28.0f, 2.0f,
                     6.0f)) {
      __android_log_print(ANDROID_LOG_INFO, kTag, "歌手页: 返回");
      // 本函数调用时已持 mMutex，必须用 Locked 版本，否则死锁。
      exitArtistLocked();
      return true;
    }
    // 子标签：单曲 / 专辑（listX + ai*110, y+100, 104x30）
    for (int ai = 0; ai < 2; ++ai) {
      if (insideButton(x, y, listLeft + ai * 110.0f, mTargetY + 100.0f, 104.0f,
                       30.0f, 2.0f, 4.0f)) {
        if (mArtistTab != ai) {
          mArtistTab = ai;
          mListScroll = 0.0f;
          mDirty = true;
          // 切到专辑且还没数据时，请求 main 去拉。
          if (ai == 1 && mArtistAlbums.empty()) {
            mPendingArtistId = mArtistInfo.id;
            mArtistLoadRequest.store(2);
          }
        }
        return true;
      }
    }
    // 排序胶囊：热度 / 时间 切换，切完重新拉当前子标签。
    if (insideButton(x, y, listLeft + 240.0f, mTargetY + 100.0f, 120.0f, 30.0f,
                     2.0f, 4.0f)) {
      mArtistSortByTime = !mArtistSortByTime;
      mPendingArtistId = mArtistInfo.id;
      mArtistLoadRequest.store(mArtistTab == 1 ? 2 : 1);
      setNoticeLocked(mArtistSortByTime ? "排序: 按时间" : "排序: 按热度",
                      1800);
      mDirty = true;
      return true;
    }
    // 列表行：单曲走播放，专辑进入专辑歌曲。
    // 上沿用 listY（= listTopFor()），不能再写死常量。
    if (insideRect(x, y, mTargetX + 24.0f, listY, panelLW,
                   mTargetH - 204.0f)) {
      const float rowH2 = std::max(54.0f, 40.0f * mFontScale);
      const int startRow3 = std::max(0, static_cast<int>(mListScroll));
      const float shift3 =
          (mListScroll - static_cast<float>(startRow3)) * rowH2;
      // 与绘制同源：视觉 y = 逻辑 y + 偏移，所以命中时要先减掉偏移。
      const int row3 = static_cast<int>(
          (y - listSlideOffset() - listY + shift3) / rowH2);
      const int idx3 = startRow3 + row3;
      if (mArtistTab == 1) {
        // 专辑：记下 album id，交给 main 拉歌曲。
        if (idx3 >= 0 &&
            static_cast<std::size_t>(idx3) < mArtistAlbums.size()) {
          mPendingAlbumId = mArtistAlbums[idx3].id;
          mPendingAlbumName = mArtistAlbums[idx3].name;
          __android_log_print(ANDROID_LOG_INFO, kTag, "歌手页: 打开专辑 %s",
                              mArtistAlbums[idx3].name.c_str());
        }
        return true;
      }
      // 歌手页单曲行同样支持「下一首播放」。
      if (x >= listX + listW - 56.0f && x <= listX + listW - 6.0f) {
        if (idx3 >= 0 &&
            static_cast<std::size_t>(idx3) < mTrackIds.size()) {
          mPendingPlayNext.store(idx3);
          setNoticeLocked("已加入下一首播放", 1600);
          mDirty = true;
          __android_log_print(ANDROID_LOG_INFO, kTag,
                              "下一首播放(歌手页): 行 %d 列表=%zu", idx3,
                              mTrackCount);
        }
        return true;
      }
      if (idx3 >= 0 &&
          static_cast<std::size_t>(idx3) < mTrackIds.size()) {
        mPendingIndex.store(idx3);
      }
      return true;
    }
    return true;
  }

  // ============ 搜索页三分类标签 ============
  // 与绘制侧同条件：没有查询词时不响应，避免点到看不见的东西。
  if (mTab == Tab::Search && mArtistView == 0 && mAlbumView == 0 &&
      mQueueView == 0 && searchHasQuery()) {
    for (int ki = 0; ki < 3; ++ki) {
      if (insideButton(x, y, listLeft + ki * 180.0f, mTargetY + 96.0f, 180.0f,
                       30.0f, 1.0f, 4.0f)) {
        if (mSearchKind != ki) {
          mSearchKind = ki;
          mListScroll = 0.0f;
          mDirty = true;
          __android_log_print(ANDROID_LOG_INFO, kTag, "搜索分类切到 %d", ki);
          // 已经在搜索页且有结果时，切分类要重新搜一次。
          if (!mInputText.empty()) {
            mPendingSearchText = mInputText;
            mSearchSubmit.store(1);
          }
        }
        return true;
      }
    }
  }

  // ============ 收藏页 ============
  // 第二层的返回键：放左半边，坐标必须与绘制侧完全一致。
  if (mTab == Tab::Favorites && mFavView == 1 && mQueueView == 0 &&
      insideButton(x, y, listLeft, mTargetY + 70.0f, 96.0f, 28.0f, 2.0f,
                   6.0f)) {
    __android_log_print(ANDROID_LOG_INFO, kTag, "收藏页: 返回歌单列表");
    // 本函数调用时已持 mMutex，必须用 Locked 版本，否则死锁。
    exitFavoritePlaylistLocked();
    // 退回后列表要恢复成歌单，通知 main 重新拉一次歌单列表。
    mFavoriteListRequest.store(1);
    return true;
  }
  // 第一层：点歌单卡片进入。
  if (mTab == Tab::Favorites && mFavView == 0 && mQueueView == 0 &&
      insideRect(x, y, listX, listY, listW, listHeightFor())) {
    const float listH2 = listHeightFor();
    const int startRow2 = std::max(0, static_cast<int>(mListScroll));
    const float rowShift2 =
        (mListScroll - static_cast<float>(startRow2)) * rowH;
    const int row2 = static_cast<int>((y - listY + rowShift2) / rowH);
    const int idx = startRow2 + row2;
    if (idx >= 0 && static_cast<std::size_t>(idx) < mFavPlaylists.size()) {
      const PlaylistInfo &pl = mFavPlaylists[idx];
      mPendingOpenPlaylist = pl.id;
      // 记住选中的歌单：之后点爱心就往这个歌单里加。
      mFavOpenName = pl.name;
      __android_log_print(ANDROID_LOG_INFO, kTag,
                          "收藏页: 点歌单 %s listid=%s", pl.name.c_str(),
                          pl.id.c_str());
      mPressRectX = listX;
      mPressRectY = listY + static_cast<float>(row2) * rowH - rowShift2;
      mPressRectW = listW;
      mPressRectH = rowH;
      mPressedUntil = nowMs() + 140;
      mDirty = true;
      // 曲目由 main 拉，拉完回调 enterFavoritePlaylist。
      return true;
    }
    return true;
  }

  // 搜索页「专辑」分类：点卡片进入专辑歌曲。
  // 必须排除专辑层与歌手页：否则进了专辑歌曲再点行，
  // 会被这里当成「又点了一次专辑卡片」，行数据被当专辑处理（穿模的根源）。
  if (mTab == Tab::Search && mArtistView == 0 && mAlbumView == 0 &&
      mQueueView == 0 && mSearchKind == 1 &&
      insideRect(x, y, listX, listY, listW, listHeightFor())) {
    const float shiftA = (mListScroll -
                          static_cast<float>(std::max(0, static_cast<int>(mListScroll)))) *
                         rowH;
    const int rowA = static_cast<int>((y - listY + shiftA) / rowH);
    const int idxA = std::max(0, static_cast<int>(mListScroll)) + rowA;
    if (idxA >= 0 && static_cast<std::size_t>(idxA) < mSearchAlbums.size()) {
      mPendingAlbumId = mSearchAlbums[idxA].id;
      mPendingAlbumName = mSearchAlbums[idxA].name;
      __android_log_print(ANDROID_LOG_INFO, kTag, "搜索页: 打开专辑 %s",
                          mSearchAlbums[idxA].name.c_str());
    }
    return true;
  }
  // 搜索页「歌手」分类：点卡片进歌手页。
  if (mTab == Tab::Search && mArtistView == 0 && mAlbumView == 0 &&
      mQueueView == 0 && mSearchKind == 2 &&
      insideRect(x, y, listX, listY, listW, listHeightFor())) {
    const float shiftB = (mListScroll -
                          static_cast<float>(std::max(0, static_cast<int>(mListScroll)))) *
                         rowH;
    const int rowB = static_cast<int>((y - listY + shiftB) / rowH);
    const int idxB = std::max(0, static_cast<int>(mListScroll)) + rowB;
    if (idxB >= 0 && static_cast<std::size_t>(idxB) < mSearchArtists.size()) {
      mArtistInfo = mSearchArtists[idxB];
      mArtistView = 1;
      mArtistTab = 0;
      mListScroll = 0.0f;
      mDirty = true;
      // 请求 main 拉歌手资料与歌曲。
      mPendingArtistId = mArtistInfo.id;
      mArtistLoadRequest.store(1);
      __android_log_print(ANDROID_LOG_INFO, kTag, "搜索页: 进入歌手 %s",
                          mArtistInfo.name.c_str());
    }
    return true;
  }

  // 与绘制侧同一条条件（drawList = (mTab != Tab::Mine) || (mQueueView == 1)）。
  // 原来这里只判 insideRect，「我的」页明明不画列表，点击判定却活着：
  // 点空白会命中隐形的行，直接把推荐页对应曲目设成待播放项。
  // 这就是「在我的页触摸穿透到推荐」的确切根因。
  if (((mTab != Tab::Mine) || (mQueueView == 1)) &&
      insideRect(x, y, listX, listY, listW, listHeightFor())) {
    // 行右端两个按钮：左边「收藏」（心形）、右边「下一首播放」（加号）。
    // 只有真·歌曲行有，专辑/歌手/歌单卡片列表直接跳过。
    // 行号换算必须与绘制同源，否则滚动之后会点错一行。
    if (listShowsTracksLocked() && x >= listX + listW - 148.0f &&
        x <= listX + listW - 28.0f) {
      const int startRowN = std::max(0, static_cast<int>(mListScroll));
      const float shiftN =
          (mListScroll - static_cast<float>(startRowN)) * rowH;
      const int rowN = static_cast<int>((y - listY + shiftN) / rowH);
      const int idxN = startRowN + rowN;
      const std::size_t listTotal =
          (mQueueView == 1) ? mQueueTracks.size() : mTrackCount;
      const bool hitFav = (x < listX + listW - 88.0f);
      if (idxN >= 0 && static_cast<std::size_t>(idxN) < listTotal) {
        if (hitFav) {
          // 收藏：只切状态，不播放、不插队。
          mPendingFavTrack.store(idxN);
          mDirty = true;
          __android_log_print(ANDROID_LOG_INFO, kTag,
                              "行内收藏(点击): 行 %d tab=%d 队列=%d 总数=%zu",
                              idxN, static_cast<int>(mTab), mQueueView,
                              listTotal);
        } else {
          mPendingPlayNext.store(idxN);
          setNoticeLocked("已加入下一首播放", 1600);
          mDirty = true;
          __android_log_print(ANDROID_LOG_INFO, kTag,
                              "下一首播放(点击): 行 %d tab=%d 子页=%d 列表=%zu",
                              idxN, static_cast<int>(mTab), mRecTab,
                              mTrackCount);
        }
      }
      return true;
    }
    // 必须和绘制用同一套小数偏移：绘制是
    //   ry = listY + k*rowH - rowShift
    // 所以反过来求行号要加回 rowShift，否则列表滚动过之后整体错一行。
    int startRow = static_cast<int>(mListScroll);
    if (startRow < 0) {
      startRow = 0;
    }
    const float rowShift = (mListScroll - static_cast<float>(startRow)) * rowH;
    int row = static_cast<int>((y - listY + rowShift) / rowH);
    if (row < 0) {
      row = 0;
    }
    const int index = startRow + row;
    __android_log_print(ANDROID_LOG_INFO, kTag,
                        "列表点击 y=%.0f 行内=%.0f 行高=%.0f 起始行=%d "
                        "偏移=%.1f 行=%d 曲目=%d 总数=%zu",
                        y, y - listY, rowH, startRow, rowShift, row, index,
                        mTrackCount);
    // 队列视图下点击的是播放队列，索引与引擎队列一致。
    const std::size_t rowTotal =
        (mQueueView == 1) ? mQueueTracks.size() : mTrackCount;
    if (index >= 0 && static_cast<std::size_t>(index) < rowTotal) {
      mPendingIndex.store(index);
    }
    return true;
  }

  const ExpGeom cg = expGeom(mTargetX, mTargetY, mTargetW, mTargetH, mSideT);
  const float ctrlX = cg.btnCx;
  // 命中区必须与绘制对齐：圆钮中心在 y+318、直径 74，覆盖 y+281…y+355。
  // 旧值 270…350 让按钮上半截点不到、下半截点得到，就是「点下半部分才有用」。
  const float ctrlY = cg.btnCy - cg.btnR;
  // 高度必须跟着 btnR 走：写死 84 只能覆盖上半截，
  // 播放圆放大到直径 144 之后下半截会点不到。
  if (y >= ctrlY && y <= ctrlY + cg.btnR * 2.0f) {
    if (x >= ctrlX - cg.sideGap - cg.sideR && x < ctrlX - cg.sideGap + cg.sideR) {
      mPendingAction.store(ActionPrevious);
      return true;
    }
    if (x >= ctrlX - cg.btnR && x < ctrlX + cg.btnR) {
      mPendingAction.store(ActionToggle);
      return true;
    }
    if (x >= ctrlX + cg.sideGap - cg.sideR && x < ctrlX + cg.sideGap + cg.sideR) {
      mPendingAction.store(ActionNext);
      return true;
    }
  }
  // 落到这里说明按在面板里的某个位置，但下面所有控件都没认领。
  // 这正是「看着有按钮、点了没反应」的样子，把落点记下来。
  if (action == 0 && gTouchLog != nullptr && inPanelArea(x, y)) {
    std::fprintf(gTouchLog,
                 "未命中 x=%.0f y=%.0f | 面板 %.0f,%.0f %.0fx%.0f | tab=%d"
                 " 模式=%d 队列=%d 歌手=%d 专辑=%d\n",
                 x, y, mTargetX, mTargetY, mTargetW, mTargetH,
                 static_cast<int>(mTab), static_cast<int>(mMode), mQueueView,
                 mArtistView, mAlbumView);
    std::fflush(gTouchLog);
  }
  // 面板内的空白处仍然消费：否则点在面板上的空白会漏给游戏，视角跟着转。
  return inPanelArea(x, y);
}

HudUi::~HudUi() {
  // 对象析构时若提交线程还 joinable，std::thread 会直接 terminate。
  stopSubmitThread();
}

void HudUi::startSubmitThread() {
  if (mSubmitThread.joinable()) {
    return;
  }
  mSubmitStop.store(false);
  mSubmitThread = std::thread([this] {
    while (!mSubmitStop.load()) {
      if (mSubmitWanted.exchange(false)) {
        submit();
      }
      std::this_thread::sleep_for(std::chrono::milliseconds(16));
    }
  });
}

void HudUi::stopSubmitThread() {
  mSubmitStop.store(true);
  if (mSubmitThread.joinable()) {
    mSubmitThread.join();
  }
}
void HudUi::setSkipDraw(bool v) {
  std::lock_guard<std::mutex> lock(mMutex);
  if (mSkipDraw == v) {
    return;
  }
  mSkipDraw = v;
  // 切回来时立刻重画一帧，否则画面会停在最后一帧上。
  mDirty = true;
  mSubmittedOnce = false;
}
void HudUi::setWorldActive(bool active) {
  std::lock_guard<std::mutex> lock(mMutex);
  if (mWorldActive.load() == active) {
    return;
  }
  mWorldActive.store(active);
  // 离开世界：立刻把已经提交的图元清掉。
  // 只把 mDirty 置真是不够的——退出世界后游戏会重画整个屏幕，
  // 我们的图元如果留着，就是那层「看不见却挡按钮」的东西。
  if (!active && mSubmitDraw != nullptr) {
    auto clearFn = reinterpret_cast<SubmitDrawFn>(mSubmitDraw);
    clearFn(kModuleId, std::span<const Cmd>());
    mSubmittedOnce = false;
  }
  // 进入世界：置脏重画，否则会停在世界外那一帧（空白）。
  mDirty = true;
  __android_log_print(ANDROID_LOG_INFO, kTag, "UI 世界状态=%d",
                      active ? 1 : 0);
}

bool HudUi::submit() {
  if (mSubmitDraw == nullptr) {
    return false;
  }
// 拿锁也计时：若工作线程正卡在提交或网络里，这里能看出主线程在等锁。
  mStage.store(6);
  std::unique_lock<std::mutex> lock(mMutex, std::defer_lock);
  if (!lock.try_lock()) {
    const auto waitStart = std::chrono::steady_clock::now();
    lock.lock();
    const auto waited = std::chrono::duration_cast<std::chrono::milliseconds>(
                            std::chrono::steady_clock::now() - waitStart).count();
    if (waited > 30) {
      __android_log_print(ANDROID_LOG_WARN, kTag, "提交等锁 %lld 毫秒",
                          static_cast<long long>(waited));
    }
  }
  if (!mInstalled) {
    return false;
  }
  // 按下态过期收尾。抬手不再清零（那样手指抬起快于 140ms 时，
  // 按下反馈一帧都画不出来），改由这里按时间窗口统一清掉，
  // 所以绘制侧的 mPressedAction == N 不需要知道时间。
  if (mPressedAction != 0 && mPressedUntil > 0 && nowMs() >= mPressedUntil) {
    mPressedAction = 0;
    mPressRectW = 0.0f;
  }
  // 外部渲染层（HTML）接管画面时只清脏标记、不提交任何图元。
  // 返回 true 而不是 false：返回 false 会让调用方保留脏标记并立刻重试，
  // 结果是每个节拍都白跑一趟完整的提交准备。
  // 世界外：不提交任何图元，并清掉上一次留下的。
  // 放在 mSkipDraw 之前，因为世界外时 HTML 层也已经被隐藏了，
  // 两个开关都指向「什么都不该出现」。
  if (!mWorldActive.load()) {
    if (mSubmittedOnce) {
      auto clearFn = reinterpret_cast<SubmitDrawFn>(mSubmitDraw);
      clearFn(kModuleId, std::span<const Cmd>());
      mSubmittedOnce = false;
    }
    mDirty = false;
    return true;
  }
  if (mSkipDraw) {
    mDirty = false;
    return true;
  }
  if (mMenuChecker && mMenuChecker()) {
    auto clearFn = reinterpret_cast<SubmitDrawFn>(mSubmitDraw);
    clearFn(kModuleId, std::span<const Cmd>());
    return true;
  }

  Out out;
  out.reserve(48);

  // 主题：每帧根据当前模式算一次，只有变化时才重套配色。
  // 0=跟随时间，1=强制日间，2=强制夜间。
  {
    const int hour = currentHour();
    const bool night = (mThemeMode == 2) ? true
                      : (mThemeMode == 1) ? false
                                          : isNightHour(hour);
    const int nightFlag = night ? 1 : 0;
    if (nightFlag != mAppliedNight) {
      applyTheme(night);
      mAppliedNight = nightFlag;
      mDirty = true;
      __android_log_print(ANDROID_LOG_INFO, kTag,
                          "主题切换 模式=%d 小时=%d 夜间=%d", mThemeMode, hour,
                          nightFlag);
    }
  }

  // 深度兜底：只有在「玩家显式关闭过面板」且「没有曲目」时才完全清空。
  // mHudArmed 现在是默认 true，正常路径不会走到这里。
  // 保留这段是为了防止将来引入「手动隐藏面板」后再次出现隐形遮挡。
  if (!mHasTrack && !mHudArmed) {
    if (mSubmittedOnce) {
      auto clearFn = reinterpret_cast<SubmitDrawFn>(mSubmitDraw);
      clearFn(kModuleId, std::span<const Cmd>());
      mSubmittedOnce = false;
    }
    return true;
  }
  mSubmittedOnce = true;
  const float x = mPanelX;
  const float y = mPanelY;
  const float w = mPanelW;
  const float h = mPanelH;

  // 只有圆球形态不铺矩形底（否则四角会把圆切成方块）。
  // 迷你条必须铺底：否则白字直接压在天空上，白天看不清歌名。
  {
    gDbgSec = "panel";
    // 单行条 / 中面板各有独立透明度；大面板走 mPanelAlpha。
    float alphaOverride = -1.0f;
    if (mMode == Mode::Bar && mAlphaBar >= 0.0f) {
      alphaOverride = mAlphaBar;
    } else if (mMode == Mode::Mini && mAlphaMini >= 0.0f) {
      alphaOverride = mAlphaMini;
    }
    // 下限只留 0.10，跟滑块最小值对齐。
    // 原来这里卡 0.85，滑块能拖但只有 85%~100% 这一段有变化，
    // 玩家拖到一半毫无反应，看起来就是「透明度调了没用」。
    if (alphaOverride < 0.0f) {
      alphaOverride = mPanelAlpha;
    }
    alphaOverride = std::max(alphaOverride, 0.10f);
    glassPanel(out, x, y, w, h, mPanelAlpha, alphaOverride);
    // 顶部分隔线交给 glassPanel 内部的高光，这里不再额外画。
    // 原来这里画一条通长 1px 线，方形时看不出问题，
    // 面板改圆角后这条线会从四个圆角处伸出去。
  }
  // 底之后的所有图元都属于「内容」，切页时只对内容做淡入与滑入，
  // 避免连底板一起淡出，看上去像闪一下。
  // 头像热区每帧重置：不在「我的」页时不能被点到。
  mMineAvatarS = 0.0f;
  // 比例切换动画：300ms easeOutCubic，所有元素随 mSideT 连续移动。
  // 切源名动画窗口内必须持续重绘，否则只会画出第一帧。
  if (mSrcSwitchAtMs > 0 && nowMs() - mSrcSwitchAtMs < 320) {
    mDirty = true;
  }
  // 歌源面板动画：240ms easeOutCubic。
  if (mSrcT != mSrcTarget) {
    float sst = static_cast<float>(nowMs() - mSrcAnimAtMs) / 240.0f;
    sst = std::min(1.0f, std::max(0.0f, sst));
    const float snv = 1.0f - sst;
    const float sse = 1.0f - snv * snv * snv;
    mSrcT = mSrcAnimFrom + (mSrcTarget - mSrcAnimFrom) * sse;
    if (sst >= 1.0f) {
      mSrcT = mSrcTarget;
    }
    mDirty = true;
  }
  if (mSideT != mSideTarget) {
    float st = static_cast<float>(nowMs() - mSideAnimAtMs) / 300.0f;
    st = std::min(1.0f, std::max(0.0f, st));
    const float sinv = 1.0f - st;
    const float se = 1.0f - sinv * sinv * sinv;
    mSideT = mSideAnimFrom + (mSideTarget - mSideAnimFrom) * se;
    if (st >= 1.0f) {
      mSideT = mSideTarget;
    }
    mDirty = true;
  }
  // ===== 大面板整体形状：分区卡片 =====
  // 一整块矩形拆成三块：
  //   左 列表卡 (w-736) | 8px 间隙 | 右 信息卡 (696)
  // 右信息卡内部再下沉一块歌词区，形成第四层色调。
  // 层次全部靠色调差：#1B1F23 → #20242A → #262A2E → #171A1E
  if (mMode == Mode::Expanded) {
    const ExpGeom sg = expGeom(x, y, w, h, mSideT);
    // 左：列表卡（宽度跟 leftW 走）
    roundRect(out, x + 16.0f, y + 8.0f, sg.leftW + 48.0f, h - 24.0f, 24.0f,
              0xFF20242A);
    // 右：信息卡
    const float rcX = x + sg.leftW + 72.0f;
    roundRect(out, rcX, y + 8.0f, x + w - 16.0f - rcX, h - 24.0f, 24.0f,
              0xFF20242A);
    // 歌词下沉区（跟着 lyrX/lyrY 走）
    roundRect(out, sg.lyrX - 12.0f, sg.lyrY - 12.0f, sg.lyrW + 24.0f,
              sg.lyrH + 12.0f, 20.0f, 0xFF171A1E);
    // 比例切换键：右上角，圆底 40，两条对向箭头。
    circleFill(out, sg.toggX, sg.toggY, 40.0f,
               (mSideTarget > 0.5f) ? kAccent : 0xFF313539);
    {
      const std::uint32_t tc = (mSideTarget > 0.5f) ? 0xFF003541 : kTextMain;
      rect(out, sg.toggX - 14.0f, sg.toggY - 2.0f, 11.0f, 4.0f, tc);
      rect(out, sg.toggX + 3.0f, sg.toggY - 2.0f, 11.0f, 4.0f, tc);
      rect(out, sg.toggX - 15.0f, sg.toggY - 6.0f, 3.0f, 12.0f, tc);
      rect(out, sg.toggX + 12.0f, sg.toggY - 6.0f, 3.0f, 12.0f, tc);
    }
    // ===== 歌源切换：右缘按钮 + 向右延伸的面板 =====
    {
      const SrcGeom srcG = srcGeom(x, y, w, h, mSrcT, kSourceCount);
      // 按钮：圆底 + 三条横线（列表图标），与比例键区分开
      circleFill(out, srcG.btnX, srcG.btnY, srcG.btnR,
                 (mSrcTarget > 0.5f) ? kAccent : 0xFF313539);
      const std::uint32_t ic =
          (mSrcTarget > 0.5f) ? 0xFF003541 : kTextMain;
      for (int i = -1; i <= 1; ++i) {
        rect(out, srcG.btnX - 12.0f,
             srcG.btnY + static_cast<float>(i) * 7.0f - 2.0f, 24.0f, 4.0f, ic);
      }
      // 延伸面板：宽度随 mSrcT 生长，天然形成「从右缘推出来」的效果
      if (mSrcT > 0.01f) {
        roundRect(out, srcG.panelX, srcG.panelY, srcG.panelW, srcG.panelH,
                  20.0f, 0xFF20242A);
        const float t0 = mSrcT;
        for (int i = 0; i < kSourceCount; ++i) {
          // 每行延后 40ms 淡入：整体 t 之外再叠一层局部进度
          const float lt = std::min(1.0f, std::max(0.0f, t0 * 1.6f - i * 0.15f));
          if (lt <= 0.01f) {
            continue;
          }
          const float rowY = srcG.rowTop(i);
          const bool cur = (i == mSrcIndex);
          if (cur) {
            roundRect(out, srcG.panelX + 10.0f, rowY, 220.0f, srcG.rowH - 12.0f,
                      16.0f, 0xFF2F4F57);
          }
          // logo 占位：色块圆 + 首字
          circleFill(out, srcG.panelX + 44.0f, rowY + 32.0f, 16.0f,
                     kSources[i].color);
          text(out, srcG.panelX + 31.0f, rowY + 25.0f, 13.0f * mFontScale,
               0xFFFFFFFF, kSources[i].badge);
          text(out, srcG.panelX + 72.0f, rowY + 24.0f, 16.0f * mFontScale,
               cur ? kAccent : kTextMain, std::string(kSources[i].name));
          if (cur) {
            text(out, srcG.panelX + 170.0f, rowY + 26.0f, 13.0f * mFontScale,
                 kAccent, "当前");
          }
        }
      }
    }
  }
  const std::size_t contentFrom = out.size();
  if (mMode == Mode::Bar) {
    gDbgSec = "bar";
    // 单行迷你条：[歌名（长名滚动）] [上曲] [暂停] [下曲] [放大]
    // 只有一行，没有封面、没有进度条、没有次要信息。
    // 几何必须与按下阶段的命中区完全一致。
    // 必须与按下阶段的命中区完全一致，改一处就要改两处。
    const float padL = 12.0f;
    const float cyMid = y + h * 0.5f;
    const float expandW = 40.0f;
    const float btnW = 40.0f;
    const float playW = 46.0f;
    const float gap = 3.0f;
    const float expandX = x + w - padL - expandW;
    // 新增两个小按钮，宽 34（比三大件小一号）：
    //   小模式键放在「上曲」左边，爱心放在「下曲」右边。
    // 与触摸侧完全一致：单行条只有收藏一个键。
    //   从右往左：放大 → 收藏 → 下曲 → 播放 → 上曲
    const float smallW = 40.0f;
    const float heartX = expandX - gap - smallW;
    const float nextX = heartX - gap - btnW;
    const float playX = nextX - gap - playW;
    const float prevX = playX - gap - btnW;
    // 宽度必须用相对量。原来写的是 prevX - padL - 22，
    // 而 prevX 是绝对坐标（x + w - 230），减出来等于把面板的 x
    // 也当成了宽度的一部分：x=977、w=520 时算得 1233，面板才 520 宽。
    // 后果有两个：文字一路压到按钮上；窗口大到永远装得下，等于不滚。
    const float titleW = std::max(60.0f, w - 264.0f);
    const float titleSize = 19.0f * mFontScale;

    // 歌名：超出宽度自动滚动。
    // 单行条可用宽度小、字号小，估算误差占比更大，余量单独放大到 35%，
    // 否则日文/符号标题会被判定成「放得下」而直接截断、永不滚动。
    // 单行条可用宽度小，而 estimateTextWidth 对日文/符号估得偏小，
    // 靠"估算是否溢出"永远判不准。这里改成按字符数判断：
    // 超过 12 个字符就当长标题走滚动路径（路径内部会逐字裁剪，不会越界）。
    {
      const std::string tref = mTitle.empty() ? std::string("未在播放") : mTitle;
      std::size_t glyphs = 0;
      for (std::size_t k = 0; k < tref.size();) {
        const unsigned char cc = static_cast<unsigned char>(tref[k]);
        std::size_t st = 1;
        if ((cc & 0xE0) == 0xC0) {
          st = 2;
        } else if ((cc & 0xF0) == 0xE0) {
          st = 3;
        } else if ((cc & 0xF8) == 0xF0) {
          st = 4;
        }
        ++glyphs;
        k += st;
      }
      // 以前这里写的是「字符数 > 12 就强制滚动」：
      // guard=999 会让 marqueeFit 跳过「放得下就不动」的判断，
      // 于是短标题也被当成溢出，两遍文字并排画出来，
      // 屏幕上就成了同一句歌名出现两次（甚至和上面的大标题一起四次）。
      // 改成正常的溢出判断，放得下就不滚。
      (void)glyphs;
      // 注意：这个值会作为实参覆盖 marqueeFit 的默认 guard，
      // 所以改默认参数是没用的，必须改这里。
      // 1.15 实测挡不住日文字宽的低估（实际比估算宽 35%），提到 1.5。
      const float barGuard = 1.5f;
      // 每 3 秒记一次：可用宽度小于 6 说明布局把标题挤没了，
      // 字符数很少说明本来就放得下、不滚是正常的。
      // 日志走文件：logcat 抓不到游戏进程输出，之前几版写的都是空话。
      static long long sLastBarLog = 0;
      const long long barLogNow = nowMs();
      if (barLogNow - sLastBarLog > 2000) {
        sLastBarLog = barLogNow;
        if (gMarqueeLog != nullptr) {
          std::fprintf(gMarqueeLog,
                       "bar-title size=%.1f width=%.0f n=%zu w=%.0f mode=%d\n",
                       titleSize, titleW, glyphs, mPanelW,
                       static_cast<int>(mMode));
          std::fflush(gMarqueeLog);
        }
      }
      marqueeFit(out, x + padL, cyMid - titleSize * 0.5f, titleSize, titleW,
                 tref, kTextMain, nowMs(), barGuard, true);
    }

    // 底部进度条：只表示「播到哪了」。
    // 不可拖动 —— 触摸侧完全没有为它写判定，点它只会落到
    // 「按住歌名」的拖动候选上，不会改变播放位置。
    // 也不画「已播 / 总时长」文字。
    if (mShowProgress && mDurationMs > 0) {
      const float pbX = x + padL;
      const float pbW = std::max(40.0f, w - padL * 2.0f);
      const float pbY = y + h - 6.0f;
      roundRect(out, pbX, pbY, pbW, 4.0f, 2.0f, kTrack);
      const float pr = std::min(
          1.0f, std::max(0.0f, static_cast<float>(mPositionMs) /
                                  static_cast<float>(mDurationMs)));
      if (pr > 0.001f) {
        roundRect(out, pbX, pbY, pbW * pr, 4.0f, 2.0f, kAccent);
      }
    }

    // 单行条不放播放顺序按钮：它只在大面板里出现。
    // 上曲
    // 按下反馈：图标本身换强调色，同时外扩一圈亮底。
    // 原来只有一圈 kRowActive，深色面板上几乎看不见，等于没有反馈。
    if (mPressedAction == 6) {
      roundRect(out, prevX - 4.0f, cyMid - 26.0f, btnW + 8.0f, 52.0f, 12.0f,
                kRowActive);
    }
    // MD3 tonal 圆底：不透明，即使底板只有 10% 也能看见按钮本体。
    circleFill(out, prevX + btnW * 0.5f, cyMid, 34.0f,
               (mPressedAction == 6) ? kAccent : 0xFF313539);
    iconPrev(out, prevX + btnW * 0.5f, cyMid, 23.0f,
             mPressedAction == 6 ? 0xFF12151A : kTextMain);

    // 播放 / 暂停：实心圆底主按钮，播放中用强调色，暂停用轨道色。
    {
      const bool playing = (mPlaying && !mPaused && mHasTrack);
      const float pcx = playX + playW * 0.5f;
      // 主键恒为 primary 实心圆：暂停态不再退成 kTrack（那样看起来像禁用）。
      circleFill(out, pcx, cyMid, playW, kAccent);
      if (mPressedAction == 7) {
        // 按下：外扩 9px 光环，产生"鼓起来"的按压感。
        circleFill(out, pcx, cyMid, playW + 9.0f, 0x55FFFFFF);
        circleFill(out, pcx, cyMid, playW + 3.0f, kAccent);
      }
      // 图标用 on_primary 深青，与 primary 底形成 MD3 规定的对比对。
      if (playing) {
        iconPause(out, pcx, cyMid, 20.0f, 0xFF003541);
      } else {
        iconPlay(out, pcx, cyMid, 21.0f, 0xFF003541);
      }
    }

    // 下曲
    if (mPressedAction == 8) {
      roundRect(out, nextX - 4.0f, cyMid - 26.0f, btnW + 8.0f, 52.0f, 12.0f,
                kRowActive);
    }
    circleFill(out, nextX + btnW * 0.5f, cyMid, 34.0f,
               (mPressedAction == 8) ? kAccent : 0xFF313539);
    iconNext(out, nextX + btnW * 0.5f, cyMid, 23.0f,
             mPressedAction == 8 ? 0xFF12151A : kTextMain);

    // 收藏（爱心）：已收藏为实心强调色，未收藏为空心文字色。
    {
      circleFill(out, heartX + smallW * 0.5f, cyMid, 34.0f,
                 (mPressedAction == 12) ? kAccent : 0xFF313539);
      glyphHeart(out, heartX + smallW * 0.5f, cyMid, 18.0f, mTrackFavorited,
                 (mPressedAction == 12) ? 0xFF12151A
                                        : (mTrackFavorited ? kAccent
                                                           : kTextDim));
    }

    // 放大：展开为完整面板
    if (mPressedAction == 9) {
      roundRect(out, expandX - 4.0f, cyMid - 24.0f, expandW + 8.0f, 48.0f,
                12.0f, kRowActive);
    }
    // 原来用 kTextDim（很暗）画 22px，加上四条断开的外框，
    // 视觉上就像只画出半个图标。改成主文字色、24px。
    // 「打开」是这条上唯一的出口，必须最显眼：
    // 恒为 primary 实心圆（直径 40），图标用 on_primary 深青。
    circleFill(out, expandX + expandW * 0.5f, cyMid + 1.0f, 40.0f, kAccent);
    glyphExpand(out, expandX + expandW * 0.5f, cyMid, 20.0f, 0xFF003541);
  } else if (mMode == Mode::Mini) {
    gDbgSec = "mini";


    // 这里原来手绘了四条 2px 边当边框，和 glassPanel 的边框叠在一起，
    // 是「边边角角色差」的来源之一。现在边框统一由 glassPanel 处理，删掉。
    const float coverW = mShowCover ? 100.0f : 0.0f;

    if (mShowCover && mCoverReady) {
      const float cx0 = x + w - coverW - 10.0f;
      const float cy0 = y + 52.0f;
      image(out, cx0, cy0, 88.0f, 88.0f, coverId().c_str());
      // 封面不加任何描边／边框／高光块。
      // 原来这里画了 1px 白边 + 4 条暗边 + 2 个高光块，
      // 在半透明面板上会和封面边缘叠成脏边，看着像一圈毛。
    }

    const float miniTitleSize = 27.0f * mFontScale;
    // 标题可用宽度必须扣掉右侧封面，不能写死 78：
    // 开封面时封面占 x+w-coverW-10 起共 coverW 宽，
    // 只扣 78 会让长标题直接压到封面上。
    const float miniTitleW = std::max(60.0f, w - coverW - 40.0f);
    marqueeFit(out, x + 18.0f, y + 16.0f, miniTitleSize, miniTitleW, mTitle,
               kTextMain, nowMs(), 1.25f, true);
    // 艺人名同样走窗口裁剪：多位歌手的名串很长，裸 text() 会压到封面上。
    marqueeFit(out, x + 18.0f, y + 50.0f, 18.0f * mFontScale, miniTitleW,
               mArtist, kTextDim, nowMs());

    if (mShowProgress) {
      const float barX = x + 18.0f;
      const float barW = w - coverW - 36.0f;
      const float barY = y + 94.0f;
      // 拖拽时轨道 8→14、滑块 9→14、光晕 16→24，中心线不动。
      // 逐帧逼近目标（每帧 25%，约 8 帧≈130ms），松手自动收回去。
      {
        const float growTarget = (mDrag == Drag::Progress) ? 1.0f : 0.0f;
        mProgGrow += (growTarget - mProgGrow) * 0.25f;
        if (mProgGrow < 0.002f) {
          mProgGrow = 0.0f;
        }
      }
      const float trackH = 8.0f + 6.0f * mProgGrow;
      const float trackY = barY + 3.0f - trackH * 0.5f;
      roundRect(out, barX, trackY, barW, trackH, trackH * 0.5f, kTrack);
      if (mDurationMs > 0) {
        // 可听区间：与大面板同一套判断，两处显示必须一致。
        {
          long long aS = mAccessStartMs;
          long long aE = (mAccessEndMs > 0) ? mAccessEndMs : mDurationMs;
          if (aE > mDurationMs) {
            aE = mDurationMs;
          }
          if (aS < 0) {
            aS = 0;
          }
          if (aS > aE) {
            aS = aE;
          }
          const bool partial = (aS > 0 || aE < mDurationMs);
          if (partial) {
            const float sR =
                static_cast<float>(aS) / static_cast<float>(mDurationMs);
            const float eR =
                static_cast<float>(aE) / static_cast<float>(mDurationMs);
            roundRect(out, barX, trackY, barW, trackH, trackH * 0.5f,
                      0xFF1B2024);
            roundRect(out, barX + barW * sR, trackY,
                      std::max(2.0f, barW * (eR - sR)), trackH,
                      trackH * 0.5f, 0xFF2F6E66);
          } else if (mPlayableMs > 0 && mPlayableMs < mDurationMs) {
            const float playRatio = static_cast<float>(mPlayableMs) /
                                    static_cast<float>(mDurationMs);
            roundRect(out, barX, trackY, barW * playRatio, trackH,
                      trackH * 0.5f, 0xFF2F6E66);
          }
        }
        const float ratio = std::min(
            1.0f, std::max(0.0f, static_cast<float>(mPositionMs) /
                                    static_cast<float>(mDurationMs)));
        roundRect(out, barX, trackY, barW * ratio, trackH, trackH * 0.5f,
                  kAccent);
        const float knobX = barX + barW * ratio;
        const float knobD = 9.0f + 5.0f * mProgGrow;
        const float haloD = 16.0f + 8.0f * mProgGrow;
        circleFill(out, knobX, barY + 3.0f, haloD, 0x334FE3C1);
        circleFill(out, knobX, barY + 3.0f, knobD, kTextMain);
      }
      {
        std::string timeLine =
            fmtTime(mPositionMs) + " / " + fmtTime(mDurationMs);
        if (mTrackFee >= 1) {
          long long aE = (mAccessEndMs > 0) ? mAccessEndMs : mDurationMs;
          if (aE > mDurationMs) {
            aE = mDurationMs;
          }
          const bool partial =
              (mDurationMs > 0 && (mAccessStartMs > 0 || aE < mDurationMs));
          timeLine += partial
                          ? ("  " + fmtTime(aE - mAccessStartMs) + " 试听")
                          : std::string("  VIP");
        }
        text(out, barX, y + 114.0f, 13.0f * mFontScale, kTextDim, timeLine);
      }
    }

    // 上移到 146：图标半径提到 36 之后，原来的 162 会让下沿顶出
    // 面板底边（面板高 192）。
    const float rowY = y + 146.0f;
    // 三大件必须按【整个面板】居中，不能按内容区居中。
    // 原来用 controlsX + controlsW*0.5（扣掉了封面 100 宽），
    // 开封面时面板从 560 变 660，算出来的中心却仍是 x+280，
    // 比真实中心 x+330 偏左 50 像素 —— 这就是"字数一多就偏"的原因。
    // 封面在 x+550 起，三大件最远到中心+62=392，不会撞上，安全。
    const float miniCenter = x + w * 0.5f;
    // 间距 62 → 84、图标半径 30 → 36：整体放大约 27%。
    // 84 - 36 - 33 = 15，与播放圆之间留 15px 空隙，不重叠。
    constexpr float kMiniKeyGap = 84.0f;
    iconPrev(out, miniCenter - kMiniKeyGap, rowY, 36.0f, kTextMain);
    // 播放/暂停：套一个实心圆，图标用面板底色做反差。
    // 上一首/下一首保持纯图标（你说过玻璃圆底丑，只给主键加圈）。
    {
      // 按下程度逐帧插值：120ms easeOutCubic 压下去，
      // 180ms easeOutBack 弹回来（过冲产生回弹感），不是两帧切换。
      const float goal = mPlayKeyDown ? 1.0f : 0.0f;
      const long long now2 = nowMs();
      if (mPlayAnimGoal != goal) {
        mPlayAnimGoal = goal;
        mPlayAnimFrom = mPlayAnimV;
        mPlayAnimAtMs = now2;
      }
      const float dur = (goal > 0.5f) ? 120.0f : 180.0f;
      float pt = static_cast<float>(now2 - mPlayAnimAtMs) / dur;
      pt = std::min(1.0f, std::max(0.0f, pt));
      float pe;
      if (goal > 0.5f) {
        const float inv = 1.0f - pt;
        pe = 1.0f - inv * inv * inv;  // easeOutCubic
      } else {
        const float u = pt - 1.0f;
        pe = 1.0f + 2.70158f * u * u * u + 1.70158f * u * u;  // easeOutBack
      }
      mPlayAnimV = mPlayAnimFrom + (goal - mPlayAnimFrom) * pe;
      if (pt >= 1.0f) {
        mPlayAnimV = goal;
      }
      if (mPlayAnimV != goal) {
        mDirty = true;
      }
      // 半径 27→23、下沉 0→2px；回弹时 mPlayAnimV 为负，半径略超 27。
      // 播放圆半径 27 → 33（随图标一起放大），按下位移同步放大到 2.5px。
      const float r = 33.0f - 5.0f * mPlayAnimV;
      const float ky = rowY + 2.5f * mPlayAnimV;
      circleFill(out, miniCenter, ky, r * 2.0f, kAccent);
      if (mPaused || !mPlaying || !mHasTrack) {
        glyphPlay(out, miniCenter + r * 0.06f, ky, 36.0f * (r / 33.0f),
                  0xFF12151A);
      } else {
        glyphPause(out, miniCenter, ky, 31.0f * (r / 33.0f), 0xFF12151A);
      }
    }
    iconNext(out, miniCenter + kMiniKeyGap, rowY, 36.0f, kTextMain);
    // 收藏爱心：中面板三大件右边一格，间距与三大件相同。
    // 单行条太窄放不下这个键，大面板本来就有，所以只在中面板补。
    // 已收藏时用强调色实心，未收藏是暗色空心，一眼能分辨状态。
    {
      const float hcx = miniCenter + kMiniKeyGap * 2.0f;
      circleFill(out, hcx, rowY, 40.0f, 0x1A000000);
      glyphHeart(out, hcx, rowY, 20.0f, mTrackFavorited,
                 mTrackFavorited ? kAccent : kTextDim);
    }
    if (nowMs() < mPressedUntil && mPressRectW > 0.0f) {
      // 按下时先向外弹出一圈淡光，再叠主色填充，形成弹一下的手感。
      const float left = static_cast<float>(mPressedUntil - nowMs()) / 140.0f;
      const float k = std::max(0.0f, std::min(1.0f, left));
      roundRect(out, mPressRectX - 3.0f * k, mPressRectY - 3.0f * k,
                mPressRectW + 6.0f * k, mPressRectH + 6.0f * k,
                kRadiusBtn + 3.0f * k, 0x228DBDA2);
      roundRect(out, mPressRectX, mPressRectY, mPressRectW, mPressRectH,
                kRadiusBtn, 0x2E8DBDA2);
      rect(out, mPressRectX + kRadiusBtn, mPressRectY,
           mPressRectW - kRadiusBtn * 2.0f, 2.0f, 0x998DBDA2);
      rect(out, mPressRectX + kRadiusBtn, mPressRectY + mPressRectH - 2.0f,
           mPressRectW - kRadiusBtn * 2.0f, 2.0f, 0x998DBDA2);
    }

    // 放大图标原来是 kTextDim（很暗），实测玩家要凑近才认得出是按钮。
    // 改成主文字色，和单行条那边的放大图标保持一致。
    glyphExpand(out, x + w - 40.0f, y + 28.0f, 26.0f, kTextMain);
    // 右下角「收成单行条」按钮。
    // 原来只是一条 30x4 的横线，实测玩家根本找不到这个入口。
    // 改成有底的圆角按钮 + 减号图标，尺寸与命中区 56x36 对齐，
    // 位置是 x+w-72 / y+h-40，界面上看到的那块就是可点区域。
    {
      const float mbX = x + w - 72.0f;
      const float mbY = y + h - 56.0f;
      const bool pressedMb = (mPressedAction == 9);
      roundRect(out, mbX, mbY, 56.0f, 36.0f, 10.0f,
                pressedMb ? 0x558DBDA2 : 0x33000000);
      rect(out, mbX + 17.0f, mbY + 16.0f, 22.0f, 4.0f,
           pressedMb ? kAccent : kTextMain);
    }
  } else {
    gDbgSec = "big";
    // 推荐页有三个子分类（红心/探索/小众），标题要跟着子分类变，
    // 否则切到探索时标题还写「推荐」，与内容不符。
    // 标题跟着当前源的子页签走：网易云只有一个「推荐」。
    const std::string pageName =
        (mTab == Tab::Search)
            ? std::string(tr("搜索", "Search"))
            : (mTab == Tab::Mine)
                  ? ((mMusicSource == "local")
                         ? std::string(tr("设置", "Settings"))
                         : std::string(tr("我的", "Mine")))
                  : (mTab == Tab::Favorites)
                        ? std::string(tr("收藏", "Favorites"))
                        : mRecTabNames[static_cast<std::size_t>(std::min(
                              static_cast<int>(mRecTabNames.size()) - 1,
                              std::max(0, mRecTab)))];
    // 专辑歌曲层：标题换成专辑名，让玩家知道自己停在哪一层。
    // 用 marqueeFit 而不是 text，专辑名过长时会滚动，不会溢出面板。
    if (mQueueView == 1) {
      text(out, x + 24.0f, y + 14.0f, 26.0f * mFontScale, kTextMain,
           tr("播放列表", "Playlist"));
      // 队列视图下副标题单独显示首数，下面那段通用副标题会跳过。
      text(out, x + 24.0f, y + 46.0f, 14.0f * mFontScale, kTextDim,
           std::to_string(mQueueTracks.size()) + tr(" 首", " tracks"));
    } else if (mTab == Tab::Search && mAlbumView == 1 &&
               !mAlbumOpenName.empty()) {
      marqueeFit(out, x + 24.0f, y + 14.0f, 26.0f * mFontScale,
                 w - 300.0f, mAlbumOpenName, kTextMain, nowMs());
    } else {
      text(out, x + 24.0f, y + 14.0f, 26.0f * mFontScale, kTextMain, pageName);
    }
    // 当前音源名：大面板顶部正中。
    // 标题在左（x+24），关闭键在右（x+w-64），中间这块一直是空的，
    // 正好用来标识当前音源。多源接入后这里跟着当前源切换，
    // 绘制方式不用改，只换文本。
    if (mMode == Mode::Expanded) {
      // 音源名跟着 mMusicSource 走：表 kSources 是唯一真源，
      // 以后加源只改表，这里不用动。
      std::string srcName = "酷狗";
      for (int si = 0; si < kSourceCount; ++si) {
        if (mMusicSource == kSources[si].key) {
          srcName = kSources[si].name;
          break;
        }
      }
      // 切源动画：旧名向右上飘散淡出，新名放大浮现。
      const long long swEl = nowMs() - mSrcSwitchAtMs;
      const bool animating = (mSrcSwitchAtMs > 0 && swEl >= 0 && swEl < 300);
      const std::string shown =
          (animating && swEl < 140 && !mPrevSourceName.empty())
              ? mPrevSourceName
              : srcName;
      float swAlpha = 1.0f;
      float swScale = 1.0f;
      float swDx = 0.0f;
      float swDy = 0.0f;
      if (animating) {
        if (swEl < 140) {
          const float t1 = static_cast<float>(swEl) / 140.0f;
          swAlpha = 1.0f - t1;
          swDx = 24.0f * t1;
          swDy = -16.0f * t1;
        } else {
          const float t2 = static_cast<float>(swEl - 140) / 160.0f;
          swAlpha = t2;
          swScale = 0.6f + 0.4f * t2;
        }
      }
      const float srcSize = 14.0f * mFontScale * swScale;
      const float srcW = estimateTextWidth(shown, srcSize);
      const std::uint32_t swA8 =
          static_cast<std::uint32_t>(swAlpha * 255.0f) & 0xFFu;
      const std::uint32_t srcColor =
          (kTextDim & 0x00FFFFFFu) | (swA8 << 24);
      text(out, x + (w - srcW) * 0.5f + swDx, y + 16.0f + swDy, srcSize,
           srcColor, shown);
    }
    // 搜索页的副标题会与下方输入框（y+52）重叠，这一页不画。
    if (mTab != Tab::Search && mQueueView == 0) {
      text(out, x + 24.0f, y + 46.0f, 14.0f * mFontScale, kTextDim,
           (mTab == Tab::Mine)
               ? ((mMusicSource == "local") ? std::string("播放与显示设置")
                                            : std::string("账号与设置"))
           : (mTab == Tab::Favorites)
               // 第一层列的是歌单，副标题必须说歌单数。
               // 之前这里用了 mTrackCount，显示成上一页遗留的「30 首收藏」。
               ? ((mFavView == 0)
                      ? (mFavPlaylists.empty()
                             ? std::string("还没有歌单")
                             : std::to_string(mFavPlaylists.size()) +
                                   " 个歌单")
                      : (mTrackCount == 0
                             ? std::string("这个歌单还是空的")
                             : std::to_string(mTrackCount) + " 首收藏"))
               : std::to_string(mTrackCount) + " 首曲目");
    }
    // 按当前源判断：网易云扫码成功后 mNeteaseLogged 为真，
    // 只判 mLoggedIn 会让按钮一直挂在右上角。
    // 本地源没有账号体系：不画登录按钮，也不该出现「点了告诉你不用登录」
    // 这种先给入口再拒绝的做法。
    if (mMusicSource != "local" && !loggedInCurrent()) {
      // 未登录才画登录按钮。
      // 已登录时右上角留白：头像已移到「我的」页标题右侧，
      // 原来那个头像点击只是打开账号页，等于重复入口，用户要求删掉。
      // 旧位置右边缘在 x+w-114，宿主自己的「比例切换」圆键在 x+w-90 附近，
      // 只隔 6px，视觉上贴在一起像重叠。左移 86px，宽度扩到 100。
      rect(out, x + w - 286.0f, y + 10.0f, 100.0f, 44.0f, 0xFF2E3B4E);
      rect(out, x + w - 286.0f, y + 10.0f, 100.0f, 2.0f, kAccent);
      text(out, x + w - 258.0f, y + 22.0f, 18.0f * mFontScale, kAccent,
           "登录");
    }
    glyphClose(out, x + w - 40.0f, y + 38.0f, 22.0f, kTextDim);
    // 右下角「还原」按钮。
    // 原来只画一条 30x4 的细线、位置贴到 y+h-30，既小又靠下，
    // 点起来要精确压在那条线上。现在与中面板统一成 56x36 圆角块，
    // 整体上移到 y+h-56，内部减号放大到 22x4。
    {
      const float mbX = x + w - 72.0f;
      const float mbY = y + h - 56.0f;
      const bool pressedMb = (mPressedAction == 9);
      roundRect(out, mbX, mbY, 56.0f, 36.0f, 10.0f,
                pressedMb ? 0x558DBDA2 : 0x33000000);
      rect(out, mbX + 17.0f, mbY + 16.0f, 22.0f, 4.0f,
           pressedMb ? kAccent : kTextMain);
    }

    // 登录页：默认扫码。扫码不依赖软键盘，稳定性最好。
    // 登录页独占整块面板，要铺一层不透明底色，避免下层列表与分类透出来。
    // 关键：这一层必须只在登录页画。原来它写在 if (mLoginPage) 之前，
    // 等于每帧都给大面板盖一层不透明底，把「面板透明度」设置完全作废。
    // 圆角是必须的，否则直角矩形会把 glassPanel 的四个圆角盖平。
    if (mLoginPage) {
      roundRect(out, x, y, w, h, (h < 84.0f) ? (h * 0.5f) : kRadiusPanel,
                kSheet);
      rect(out, x, y, w, 2.0f, 0x4DFFFFFF);
      glyphClose(out, x + w - 40.0f, y + 38.0f, 22.0f, kTextDim);
    }
    if (!mLoginPage) {
      mNeteaseLoginMode = false;
    }
    if (mLoginPage != mLastDrawLogin || mSmsMode != mLastDrawSms ||
        mQrReady != mLastDrawQr) {
      mLastDrawLogin = mLoginPage;
      mLastDrawSms = mSmsMode;
      mLastDrawQr = mQrReady;
      __android_log_print(ANDROID_LOG_INFO, kTag,
                          "绘制: 登录页=%d 短信=%d 二维码=%d 形态=%d",
                          mLoginPage ? 1 : 0, mSmsMode ? 1 : 0,
                          mQrReady ? 1 : 0, static_cast<int>(mMode));
    }
    if (mLoginPage) {
      const float lx = x + 24.0f;
      float ly = y + 100.0f;
      // 点击二维码后全屏放大，任意处点击关闭。
      if (mQrZoom && mQrReady && mQrModules > 0 &&
          (!mQrCells.empty() || !mQrPixels.empty())) {
        const float big = std::min(w, h) - 90.0f;
        const float ox = x + (w - big) * 0.5f;
        const float oy = y + (h - big) * 0.5f - 20.0f;
        constexpr float bigPad = 36.0f;
        roundRect(out, x, y, w, h, (h < 84.0f) ? (h * 0.5f) : kRadiusPanel,
                kSheet);
        rect(out, ox - bigPad, oy - bigPad, big + bigPad * 2.0f,
             big + bigPad * 2.0f, 0xFFFFFFFF);
        const float cell = big / static_cast<float>(mQrModules);
        for (int row = 0; row < mQrModules; ++row) {
          int runStart = -1;
          for (int col = 0; col <= mQrModules; ++col) {
            const bool dark = col < mQrModules && qrDarkAt(row, col);
            if (dark && runStart < 0) {
              runStart = col;
            } else if (!dark && runStart >= 0) {
              const int len = col - runStart;
              rect(out, ox + runStart * cell, oy + row * cell, len * cell + 0.1f,
                   cell + 0.1f, 0xFF000000);
              runStart = -1;
            }
          }
        }
        text(out, x + 24.0f, y + h - 44.0f, 17.0f * mFontScale, kTextDim,
             "点击任意处关闭");
        auto zoomSubmit = reinterpret_cast<SubmitDrawFn>(mSubmitDraw);
        lock.unlock();
        zoomSubmit(kModuleId, std::span<const Cmd>(out.data(), out.size()));
        return true;
      }
      if (mLoggedIn && !mNeteaseLoginMode) {
        // 已登录：点头像进来看到账号页，而不是登录页。
        // 例外：网易云登录模式下即使酷狗已登录也要显示扫码区。
        text(out, lx, ly, 20.0f * mFontScale, kTextMain, "账号");
        text(out, lx, ly + 44.0f, 16.0f * mFontScale, kTextDim,
             mUserLabel.empty() ? std::string("已登录")
                                : "已登录  " + mUserLabel);
        rect(out, lx, ly + 96.0f, 220.0f, 52.0f, kTrack);
        text(out, lx + 30.0f, ly + 106.0f, 17.0f * mFontScale, kTextMain,
             "退出登录");
        text(out, lx, ly + 180.0f, 15.0f * mFontScale, kAccent, "返回音乐库");
        auto accSubmit = reinterpret_cast<SubmitDrawFn>(mSubmitDraw);
        lock.unlock();
        accSubmit(kModuleId, std::span<const Cmd>(out.data(), out.size()));
        return true;
      }
      if (!mSmsMode) {
        text(out, lx, ly, 20.0f * mFontScale, kTextMain, "扫码登录");
        ly += 22.0f;
        const float qrSize = 280.0f;
        constexpr float qrPad = 24.0f;
        rect(out, lx, ly, qrSize + qrPad * 2.0f, qrSize + qrPad * 2.0f,
             0xFFFFFFFF);
        if (mQrReady && mQrModules > 0 &&
            (!mQrCells.empty() || (!mQrPixels.empty() && mQrPitch > 0.0f))) {
          const float cell = qrSize / static_cast<float>(mQrModules);
          for (int row = 0; row < mQrModules; ++row) {
            int runStart = -1;
            for (int col = 0; col <= mQrModules; ++col) {
              const bool dark = col < mQrModules && qrDarkAt(row, col);
              if (dark && runStart < 0) {
                runStart = col;
              } else if (!dark && runStart >= 0) {
                const int len = col - runStart;
                rect(out, lx + qrPad + runStart * cell,
                     ly + qrPad + row * cell, len * cell + 0.1f, cell + 0.1f,
                     0xFF000000);
                runStart = -1;
              }
            }
          }
        } else {
          text(out, lx + 20.0f, ly + 96.0f, 15.0f * mFontScale, kTextDim,
               "二维码准备中");
        }
        text(out, lx + qrSize + qrPad * 2.0f + 40.0f, ly + 26.0f, 17.0f * mFontScale,
             kTextMain, mQrMsg);
        text(out, lx + qrSize + qrPad * 2.0f + 40.0f, ly + 62.0f,
             14.0f * mFontScale, kTextDim,
             mNeteaseLoginMode
                 ? std::string("手机打开网易云 App 扫一扫")
                 : (mQqLoginMode
                        ? std::string("手机 QQ 扫一扫登录 QQ 音乐")
                        : ((mMusicSource == "kugoucon" ||
                            mMusicSource == "kugou")
                               ? std::string("手机打开酷狗概念版扫一扫（同一个酷狗账号）")
                               : std::string("当前音源不支持扫码登录"))));
        ly += qrSize + qrPad * 2.0f + 16.0f;
        rect(out, lx, ly, 150.0f, 48.0f, kTrack);
        text(out, lx + 22.0f, ly + 10.0f, 16.0f * mFontScale, kTextMain,
             "刷新二维码");
        // 网易云只做扫码登录，这一格在网易云模式下不画也不可点。
        if (!mNeteaseLoginMode) {
          rect(out, lx + 170.0f, ly, 160.0f, 48.0f, kTrack);
          text(out, lx + 192.0f, ly + 10.0f, 16.0f * mFontScale, kTextMain,
               "手机号登录");
        }
        text(out, lx, ly + 72.0f, 15.0f * mFontScale, kAccent, "返回音乐库");
    // 按钮按下只覆盖按钮自身，屏幕、空白和其他按钮都不变暗。
    if (nowMs() < mPressedUntil && mPressRectW > 0.0f) {
      // 按下时先向外弹出一圈淡光，再叠主色填充，形成弹一下的手感。
      const float left = static_cast<float>(mPressedUntil - nowMs()) / 140.0f;
      const float k = std::max(0.0f, std::min(1.0f, left));
      roundRect(out, mPressRectX - 3.0f * k, mPressRectY - 3.0f * k,
                mPressRectW + 6.0f * k, mPressRectH + 6.0f * k,
                kRadiusBtn + 3.0f * k, 0x228DBDA2);
      roundRect(out, mPressRectX, mPressRectY, mPressRectW, mPressRectH,
                kRadiusBtn, 0x2E8DBDA2);
      rect(out, mPressRectX + kRadiusBtn, mPressRectY,
           mPressRectW - kRadiusBtn * 2.0f, 2.0f, 0x998DBDA2);
      rect(out, mPressRectX + kRadiusBtn, mPressRectY + mPressRectH - 2.0f,
           mPressRectW - kRadiusBtn * 2.0f, 2.0f, 0x998DBDA2);
    }
    {
      auto loginSubmit = reinterpret_cast<SubmitDrawFn>(mSubmitDraw);
      // 登录页画完必须提交，否则界面会停在上一帧的列表。
        lock.unlock();
        loginSubmit(kModuleId, std::span<const Cmd>(out.data(), out.size()));
        return true;
      }
      }
      // 短信登录：面板内自带数字键盘，不弹系统键盘，避免游戏暂停遮挡界面。
      text(out, lx, ly, 20.0f * mFontScale, kTextMain, "手机号登录");
      text(out, lx + 170.0f, ly, 15.0f * mFontScale, kAccent, mSmsHint);
      ly += 34.0f;
      rect(out, lx, ly, 346.0f, 52.0f,
           mLoginField == 1 ? 0x40304A62 : kTrack);
      text(out, lx + 12.0f, ly + 10.0f, 18.0f * mFontScale,
           mLoginField == 1 ? kAccent : kTextMain,
           mLoginPhone.empty() ? std::string("手机号") : mLoginPhone);
      rect(out, lx + 360.0f, ly, 220.0f, 52.0f,
           mLoginField == 2 ? 0x40304A62 : kTrack);
      text(out, lx + 372.0f, ly + 10.0f, 18.0f * mFontScale,
           mLoginField == 2 ? kAccent : kTextMain,
           mLoginCode.empty() ? std::string("验证码") : mLoginCode);
      ly += 64.0f;
      for (int i = 0; i < 12; ++i) {
        const int col = i % 3;
        const int row = i / 3;
        const float kx = lx + col * 118.0f;
        const float ky = ly + row * 64.0f;
        rect(out, kx, ky, 110.0f, 56.0f, kFieldActive);
        text(out, kx + 42.0f, ky + 10.0f, 18.0f * mFontScale, kTextMain,
             digitLabel(i));
      }
      const float ax = lx + 380.0f;
      std::string sendLabel = "发送验证码";
      std::uint32_t sendColor = kAccent;
      const long long sendNow = nowMs();
      if (sendNow < mSmsSendUntil) {
        const long long left = (mSmsSendUntil - sendNow + 999) / 1000;
        if (mSmsSendState == 1) {
          sendLabel = "发送中 " + std::to_string(left) + "s";
        } else if (mSmsSendState == 3) {
          sendLabel = "重发 " + std::to_string(left) + "s";
        } else {
          sendLabel = "已发送 " + std::to_string(left) + "s";
        }
        sendColor = 0xFF233238;
      }
      rect(out, ax, ly, 220.0f, 56.0f, sendColor);
      text(out, ax + 26.0f, ly + 10.0f, 17.0f * mFontScale, 0xFFFFFFFF,
           sendLabel);
      rect(out, ax, ly + 68.0f, 220.0f, 56.0f, kTrack);
      text(out, ax + 82.0f, ly + 78.0f, 17.0f * mFontScale, kTextMain, "登录");
      rect(out, ax, ly + 136.0f, 220.0f, 48.0f, kTrack);
      text(out, ax + 62.0f, ly + 146.0f, 16.0f * mFontScale, kTextMain,
           "切换输入");
      text(out, ax, ly + 200.0f, 15.0f * mFontScale, kAccent, "返回扫码");
      text(out, ax, ly + 234.0f, 15.0f * mFontScale, kAccent, "返回音乐库");
    // 按钮按下只覆盖按钮自身，屏幕、空白和其他按钮都不变暗。
    if (nowMs() < mPressedUntil && mPressRectW > 0.0f) {
      // 按下时先向外弹出一圈淡光，再叠主色填充，形成弹一下的手感。
      const float left = static_cast<float>(mPressedUntil - nowMs()) / 140.0f;
      const float k = std::max(0.0f, std::min(1.0f, left));
      roundRect(out, mPressRectX - 3.0f * k, mPressRectY - 3.0f * k,
                mPressRectW + 6.0f * k, mPressRectH + 6.0f * k,
                kRadiusBtn + 3.0f * k, 0x228DBDA2);
      roundRect(out, mPressRectX, mPressRectY, mPressRectW, mPressRectH,
                kRadiusBtn, 0x2E8DBDA2);
      rect(out, mPressRectX + kRadiusBtn, mPressRectY,
           mPressRectW - kRadiusBtn * 2.0f, 2.0f, 0x998DBDA2);
      rect(out, mPressRectX + kRadiusBtn, mPressRectY + mPressRectH - 2.0f,
           mPressRectW - kRadiusBtn * 2.0f, 2.0f, 0x998DBDA2);
    }
    {
      auto loginSubmit = reinterpret_cast<SubmitDrawFn>(mSubmitDraw);
      // 登录页画完必须提交，否则界面会停在上一帧的列表。
        lock.unlock();
        loginSubmit(kModuleId, std::span<const Cmd>(out.data(), out.size()));
        return true;
      }
    }

    // 分页切换动效：内容区在 200ms 内从旧页方向滑入。
    float pageSlide = 0.0f;
    if (mTabAnimStartMs > 0) {
      const float t01 = std::min(
          1.0f, static_cast<float>(nowMs() - mTabAnimStartMs) / 200.0f);
      if (t01 >= 1.0f) {
        mTabAnimStartMs = 0;
      } else {
        const float inv = 1.0f - t01;
        pageSlide = inv * inv * inv * 26.0f;
      }
    }
    float recSlide = 0.0f;
    if (mRecTabAnimStartMs > 0) {
      const float t01 = std::min(
          1.0f, static_cast<float>(nowMs() - mRecTabAnimStartMs) / 200.0f);
      if (t01 >= 1.0f) {
        mRecTabAnimStartMs = 0;
      } else {
        const float inv = 1.0f - t01;
        recSlide = inv * inv * inv * 34.0f;
      }
    }
    const float listShift = pageSlide + recSlide;
    // 列表：上方留给输入框，下方留给分页栏
    const float listX = x + 40.0f + listShift;
    // 列表区上沿统一由 listTopFor() 决定，绘制与触摸共用同一套坐标。
    const float listY = listTopFor();
    const float listW = expGeom(x, y, w, h, mSideT).leftW;
    // 列表只在搜索页和推荐页绘制。「我的」页没有列表，
    // 原来无条件绘制，导致切到我的页时歌单和偏好按钮叠在一起。
    const bool drawList = (mTab != Tab::Mine) || (mQueueView == 1);
    // 行高按字号缩放：原来固定 54px，字号放大到 1.35 倍时
    // 标题(24px)+歌手(18px) 会挤在一起甚至重叠。
    const float rowH = std::max(54.0f, 40.0f * mFontScale);
    const float listH = listHeightFor();
    // 行数向上取整，让最后一行能画出来，背景高度也对齐到整数行，
    // 否则最后一行下方会固定露出一条空白（原来是 588-540=48px）。
    const int maxRows = drawList ? static_cast<int>(listH / rowH) : 0;
    const float listBgH = std::min(listH, maxRows * rowH);
    if (drawList) {
    rect(out, listX, listY, listW, listBgH, 0x1E000000);
    rect(out, listX, listY, listW, 1.0f, 0x18FFFFFF);
    rect(out, listX, listY, 1.0f, listBgH, 0x0EFFFFFF);
    }
    // 平滑滚动：mListScroll 是浮点行偏移，必须用小数部分做像素级位移。
    // 旧实现直接 (int)mListScroll 截断成整数行，每滚一行整块跳一个行高，
    // 表现就是「一弹一弹」。
    int startRow = static_cast<int>(mListScroll);
    if (startRow < 0) {
      startRow = 0;
    }
    const float rowShift = (mListScroll - static_cast<float>(startRow)) * rowH;
    // 多迭代一行：小数偏移会让底部空出 rowShift 像素，需要下一行补上。
    // 上界用 drawList 兜底：maxRows 在「我的」页是 0，
    // 直接写 k <= maxRows 会多跑一轮，把列表画到不该画的页面上。
    for (int k = 0; k <= (drawList ? maxRows : -1); ++k) {
      const int i = startRow + k;
      if (i < 0) {
        continue;
      }
      // 行数按当前页取：各页的数据源不同，不能一律用 mTrackCount。
      std::size_t rowLimit = mTrackCount;
      if (mQueueView == 1) {
        rowLimit = mQueueTracks.size();  // 播放队列侧栏
      } else if (mTab == Tab::Favorites && mFavView == 0) {
        rowLimit = mFavPlaylists.size();
      } else if (mTab == Tab::Search && mArtistView == 1 &&
                 mArtistTab == 1 && mAlbumView == 0) {
        rowLimit = mArtistAlbums.size();
      } else if (mTab == Tab::Search && mArtistView == 0 && mAlbumView == 0 &&
                 mSearchKind == 1) {
        rowLimit = mSearchAlbums.size();
      } else if (mTab == Tab::Search && mArtistView == 0 && mAlbumView == 0 &&
                 mSearchKind == 2) {
        rowLimit = mSearchArtists.size();
      }
      if (static_cast<std::size_t>(i) >= rowLimit) {
        break;
      }
      // 切源时整块列表从下方滑入；越界的行由下面的裁剪判定自动跳过。
      const float ry =
          listY + static_cast<float>(k) * rowH - rowShift + listSlideOffset();
      // 宿主没有裁剪能力：整行落在列表区外就整行不画，
      // 否则会压到输入框、分页栏或右侧播放区（穿模）。
      if (ry >= listY + listBgH - 0.5f || ry + rowH <= listY + 0.5f) {
        continue;
      }
      // 歌手页「专辑」子标签：画专辑卡片。
      // 专辑歌曲层下必须让路，否则卡片会和歌曲列表叠在一起（穿模）。
      if (mTab == Tab::Search && mArtistView == 1 && mArtistTab == 1 &&
          mAlbumView == 0) {
        const int ai = startRow + k;
        if (ai < 0 ||
            static_cast<std::size_t>(ai) >= mArtistAlbums.size()) {
          continue;
        }
        const bool whole2 =
            (ry >= listY - 0.5f) && (ry + rowH <= listY + listBgH + 0.5f);
        if (!whole2) {
          continue;
        }
        const AlbumInfo &al = mArtistAlbums[ai];
        // 卡片底：原来用 0x22000000（纯黑半透明），压在深灰面板上
        // 几乎看不出边界。改成浅白半透明，靠"比面板亮一点"来分层。
        roundRect(out, listX + 6.0f, ry + 4.0f, listW - 12.0f, rowH - 8.0f,
                  kRadiusBtn, 0x1CFFFFFF);
        rect(out, listX + 16.0f, ry + 10.0f, 3.0f, rowH - 20.0f, kAccent);
        marqueeFit(out, listX + 30.0f, ry + 6.0f * mFontScale,
                   17.0f * mFontScale, listW - 120.0f, al.name, kTextMain,
                   nowMs() + ai * 350);
        text(out, listX + 30.0f, ry + rowH - 16.0f * mFontScale,
             13.0f * mFontScale, kTextDim, tr("专辑", "Album"));
        triFill(out, listX + listW - 34.0f, ry + rowH * 0.5f - 7.0f,
                listX + listW - 34.0f, ry + rowH * 0.5f + 7.0f,
                listX + listW - 24.0f, ry + rowH * 0.5f, kTextDim);
        continue;
      }
      // 搜索页「专辑」分类：同样画专辑卡片，数据来自 mSearchAlbums。
      if (mTab == Tab::Search && mArtistView == 0 && mAlbumView == 0 &&
          mSearchKind == 1) {
        const int ai = startRow + k;
        if (ai < 0 ||
            static_cast<std::size_t>(ai) >= mSearchAlbums.size()) {
          continue;
        }
        const bool whole3 =
            (ry >= listY - 0.5f) && (ry + rowH <= listY + listBgH + 0.5f);
        if (!whole3) {
          continue;
        }
        const AlbumInfo &al = mSearchAlbums[ai];
        roundRect(out, listX + 6.0f, ry + 4.0f, listW - 12.0f, rowH - 8.0f,
                  kRadiusBtn, 0x22000000);
        rect(out, listX + 16.0f, ry + 10.0f, 3.0f, rowH - 20.0f, 0x668DBDA2);
        marqueeFit(out, listX + 30.0f, ry + 5.0f * mFontScale,
                   17.0f * mFontScale, listW - 120.0f, al.name, kTextMain,
                   nowMs() + ai * 350);
        if (!al.artist.empty()) {
          marqueeFit(out, listX + 30.0f, ry + rowH - 17.0f * mFontScale,
                     13.0f * mFontScale, listW - 120.0f, al.artist, kTextDim,
                     nowMs() + ai * 350);
        }
        triFill(out, listX + listW - 34.0f, ry + rowH * 0.5f - 7.0f,
                listX + listW - 34.0f, ry + rowH * 0.5f + 7.0f,
                listX + listW - 24.0f, ry + rowH * 0.5f, kTextDim);
        continue;
      }
      // 搜索页「歌手」分类：画歌手卡片。
      if (mTab == Tab::Search && mArtistView == 0 && mAlbumView == 0 &&
          mSearchKind == 2) {
        const int ai = startRow + k;
        if (ai < 0 ||
            static_cast<std::size_t>(ai) >= mSearchArtists.size()) {
          continue;
        }
        const bool whole4 =
            (ry >= listY - 0.5f) && (ry + rowH <= listY + listBgH + 0.5f);
        if (!whole4) {
          continue;
        }
        const ArtistInfo &ar = mSearchArtists[ai];
        roundRect(out, listX + 6.0f, ry + 4.0f, listW - 12.0f, rowH - 8.0f,
                  kRadiusBtn, 0x22000000);
        // 头像位：没做图片加载，用圆形色块 + 名字首字之外的纯色块，
        // 避免又出现「显示一个莫名其妙的字」那种情况。
        circleFill(out, listX + 40.0f, ry + rowH * 0.5f, rowH - 22.0f,
                   0xFF3C5170);
        marqueeFit(out, listX + 72.0f, ry + 6.0f * mFontScale,
                   17.0f * mFontScale, listW - 140.0f, ar.name, kTextMain,
                   nowMs() + ai * 350);
        if (ar.songCount > 0) {
          text(out, listX + 72.0f, ry + rowH - 16.0f * mFontScale,
               13.0f * mFontScale, kTextDim,
               std::to_string(ar.songCount) + " 首");
        }
        triFill(out, listX + listW - 34.0f, ry + rowH * 0.5f - 7.0f,
                listX + listW - 34.0f, ry + rowH * 0.5f + 7.0f,
                listX + listW - 24.0f, ry + rowH * 0.5f, kTextDim);
        continue;
      }
      // 收藏页第一层：这里画的是「歌单卡片」而不是歌曲行。
      // 数据来自 mFavPlaylists，行数与 mTrackCount 无关，所以单独成块。
      if (mTab == Tab::Favorites && mFavView == 0 && mQueueView == 0) {
        const int pi = startRow + k;
        if (pi < 0 || static_cast<std::size_t>(pi) >= mFavPlaylists.size()) {
          continue;
        }
        const bool whole =
            (ry >= listY - 0.5f) && (ry + rowH <= listY + listBgH + 0.5f);
        // 分隔线照旧，卡片本身有底，所以只在未整行时跳过
        if (!whole) {
          continue;
        }
        const PlaylistInfo &pl = mFavPlaylists[pi];
        // 卡片：整行玻璃底 + 左侧方形占位（歌单封面还没做，先用主色块）。
        roundRect(out, listX + 6.0f, ry + 4.0f, listW - 12.0f, rowH - 8.0f,
                  kRadiusBtn, 0x22000000);
        rect(out, listX + 16.0f, ry + 10.0f, 4.0f, rowH - 20.0f, kAccent);
        // 歌单名
        marqueeFit(out, listX + 30.0f, ry + 6.0f * mFontScale,
                   17.0f * mFontScale, listW - 120.0f, pl.name, kTextMain,
                   nowMs() + pi * 350);
        // 曲目数 + 类型
        const std::string meta =
            std::to_string(pl.count) + " 首" +
            (pl.isDefault ? std::string("  · 默认收藏") : std::string());
        text(out, listX + 30.0f, ry + rowH - 16.0f * mFontScale,
             13.0f * mFontScale, kTextDim, meta);
        // 右侧进入箭头
        triFill(out, listX + listW - 34.0f, ry + rowH * 0.5f - 7.0f,
                listX + listW - 34.0f, ry + rowH * 0.5f + 7.0f,
                listX + listW - 24.0f, ry + rowH * 0.5f, kTextDim);
        continue;
      }
      // 文字无法裁剪，只有整行都在列表区内才画；
      // 半行在外时只画能完整落下的分隔线，避免文字溢出。
      const bool rowWhole =
          (ry >= listY - 0.5f) && (ry + rowH <= listY + listBgH + 0.5f);
      const bool active = (static_cast<std::size_t>(i) == mCurrentIndex);
      float rowAlpha = 1.0f;
      if (active) {
        if (mRowAnimIndex != mCurrentIndex) {
          mRowAnimIndex = mCurrentIndex;
          mRowAnimStartMs = nowMs();
        }
        const float t01 = std::min(
            1.0f, static_cast<float>(nowMs() - mRowAnimStartMs) / 200.0f);
        rowAlpha = 0.35f + 0.65f * t01;
      }
      // 未选中行之间用极淡分隔线区分，选中行给整块玻璃底与左侧亮条。
      if (!active) {
        const float sepY = ry + rowH - 1.0f;
        if (sepY >= listY && sepY + 1.0f <= listY + listBgH) {
          rect(out, listX + 14.0f, sepY, listW - 28.0f, 1.0f, 0x0CFFFFFF);
        }
      } else if (rowWhole) {
        // 半行在外时不画选中底：圆角矩形被截断比缺一块更难看。
        // 选中项：实色底 + 圆角，左侧一条主色竖条。
        // 原来靠 alpha 做淡底，但宿主对矩形忽略 alpha，
        // 画出来是实心深墨绿，深色文字压上去看不见。改用实色变量。
        // 淡入：底色从面板底过渡到选中色，用实色插值代替 alpha。
        const std::uint32_t rowBg =
            blendColor(kPanelBase, kRowActiveSolid, rowAlpha);
        roundRect(out, listX + 6.0f, ry + 4.0f, listW - 12.0f, rowH - 8.0f,
                  kRadiusBtn, rowBg);
        rect(out, listX + 6.0f, ry + 10.0f, 3.0f, rowH - 20.0f, kAccent);
      }
      if (!rowWhole) {
        continue;
      }
      // 队列视图的数据来自 mQueueTracks，其余视图来自 mTrackTitles。
      std::string title;
      std::string rowArtist;
      if (mQueueView == 1) {
        if (static_cast<std::size_t>(i) < mQueueTracks.size()) {
          title = mQueueTracks[i].title;
          rowArtist = mQueueTracks[i].artist;
        }
      } else {
        if (static_cast<std::size_t>(i) < mTrackTitles.size()) {
          title = mTrackTitles[i];
        }
        if (static_cast<std::size_t>(i) < mTrackArtists.size()) {
          rowArtist = mTrackArtists[i];
        }
      }
      if (title.empty()) {
        title = "曲目";
      }
      // 每行都画歌手，行高不再因选中而增减；标题上移 2 像素给副标题留位。
      // 纵向位置按字号算：字号 1.6 倍时 6/31 这两个固定偏移会挤在一起。
      const float titleY = ry + 5.0f * mFontScale;
      const float artistY = ry + rowH - 15.0f * mFontScale;
      // 右侧留出 34px 给「下一首播放」图标，文字宽度相应收窄，
      // 否则长标题会压到图标上。
      const float textW =
          listShowsTracksLocked() ? (listW - 156.0f) : (listW - 44.0f);
      marqueeFit(out, listX + 22.0f, titleY, 18.0f * mFontScale, textW, title,
                 kTextMain, nowMs() + i * 350);
      if (!rowArtist.empty()) {
        // 原来用裸 text()，长歌手名会直接溢出列表区、盖到右侧播放区。
        // 改成 marqueeFit：放得下原样显示，放不下自动滚动，绝不越界。
        marqueeFit(out, listX + 22.0f, artistY, 13.0f * mFontScale, textW,
                   rowArtist, kTextDim, nowMs() + i * 350);
      }
      // 行右端「下一首播放」：一个加号，不写文字。
      // 加号比「三角+竖线」更直观地表达「加入队列」。
      // 只在真·歌曲行画；专辑/歌手/歌单卡片列表没有这个键。
      if (listShowsTracksLocked()) {
        const float ncX = listX + listW - 54.0f;   // 下一首播放（加号）
        const float favX = listX + listW - 104.0f;  // 收藏（心形）
        const float ncY = ry + rowH * 0.5f;
        // 收藏状态用实心/空心区分：实心 = 已在「我的收藏」里。
        const bool fav = rowFavoritedLocked(static_cast<std::size_t>(i));
        glyphHeart(out, favX, ncY, 20.0f, fav, fav ? kAccent : kTextDim);
        // 十字两条：横 16x3，竖 3x16，中心对齐。
        rect(out, ncX - 11.0f, ncY - 1.75f, 22.0f, 3.5f, kTextDim);
        rect(out, ncX - 1.75f, ncY - 11.0f, 3.5f, 22.0f, kTextDim);
      }
    }

    // 搜索页刚打开时还没有结果，列表区是一片空白，
    // 看起来像「没加载出来」。给一句提示，说明需要先搜。
    if (drawList && mTab == Tab::Search && mTrackCount == 0) {
      const std::string hint = tr("输入关键词搜索歌曲", "Search songs");
      const float hintSize = 16.0f * mFontScale;
      const float hintW = estimateTextWidth(hint, hintSize);
      text(out, listX + (listW - hintW) * 0.5f,
           listY + listBgH * 0.5f - hintSize * 0.5f, hintSize, kTextDim,
           hint);
    }

    // 竖向滚动条：列表页（推荐/搜索/收藏）专用。
    // 「我的」页有自己的滚动量（mMineScroll），这条用 mListScroll，
    // 在我的页既不会动、也拖不了，必须排除，
    // 否则左栏右缘会留一条永远不动的死条。
    if (drawList && mTab != Tab::Mine) {
      const float trackX = listX + listW - 10.0f;
      const float trackW = 6.0f;
      const float trackH = listH - 4.0f;
      rect(out, trackX, listY + 2.0f, trackW, trackH, 0x33000000);
      const int total = static_cast<int>(mTrackCount);
      const int visible = static_cast<int>(listH / rowH);
      if (total > visible && visible > 0) {
        const float maxScroll = static_cast<float>(total - visible);
        const float minThumb = 36.0f;
        float thumbH = trackH * static_cast<float>(visible) /
                       static_cast<float>(total);
        if (thumbH < minThumb) {
          thumbH = minThumb;
        }
        const float travel = trackH - thumbH;
        float ratio = maxScroll > 0.0f ? mListScroll / maxScroll : 0.0f;
        ratio = std::min(1.0f, std::max(0.0f, ratio));
        rect(out, trackX - 1.0f, listY + 2.0f + travel * ratio, trackW + 2.0f,
             thumbH, kAccent);
      }
    }

    // 专辑歌曲层：这一层没有搜索框，位置改画「返回 + 专辑名」。
    // 不画搜索框是刻意的 —— 留着会让人以为还能在这里搜，
    // 而实际搜索会跳出当前专辑。
    const float inputY = y + 52.0f;
    if (mTab == Tab::Search && mAlbumView == 1 && mQueueView == 0) {
      roundRect(out, listX, inputY, 96.0f, 36.0f, kRadiusBtn, 0x33000000);
      text(out, listX + 16.0f, inputY + 10.0f, 15.0f * mFontScale, kTextMain,
           tr("返回", "Back"));
      marqueeFit(out, listX + 110.0f, inputY + 10.0f, 16.0f * mFontScale,
                 listW - 122.0f, mAlbumOpenName, kTextDim, nowMs());
    }
    // 搜索输入框与确定键只在搜索页、且不在专辑层/队列侧栏时绘制。
    // 歌手详情页不画搜索框：它会和返回键重叠，也会让人误以为能在这里搜。
    if (mTab == Tab::Search && mAlbumView == 0 && mArtistView == 0 &&
        mQueueView == 0) {
    // 输入槽做成内凹：上面一条暗线、下面一条亮线，配上不透明的深色底。
    rect(out, listX, inputY, listW - 74.0f, 40.0f,
         mInputActive ? kFieldActive : kFieldBg);
    rect(out, listX, inputY, listW - 74.0f, 1.0f,
         mInputActive ? 0x404FE3C1 : 0x40000000);
    rect(out, listX, inputY + 39.0f, listW - 74.0f, 1.0f, 0x1AFFFFFF);
    if (mInputActive && mInputText.empty()) {
      rect(out, listX + 14.0f, inputY + 9.0f, 2.0f, 22.0f, kAccent);
    }
    text(out, listX + 14.0f, inputY + 10.0f, 16.0f * mFontScale,
         mInputText.empty() ? kTextDim : kTextMain,
         mInputText.empty() ? std::string(tr("搜索歌曲", "Search")) : mInputText);

    // 原来用深底 0xFF233238 + kTextMain，日间 kTextMain 是深色，
    // 深字压深底完全看不见，看上去就是个纯黑方块。
    // 改为强调色实底 + 与底色反差足够的文字。
    {
      const bool okPressed = (mPressedAction == 10);
      rect(out, listX + listW - 66.0f, inputY, 66.0f, 40.0f,
           okPressed ? kAccentDeep : kAccent);
      // 强调色偏深，用白字；日间强调色加深过，白字对比度够。
      const std::uint32_t okTextColor = 0xFFFFFFFF;
      const float okW = estimateTextWidth(tr("确定", "OK"), 16.0f * mFontScale);
      text(out, listX + listW - 66.0f + (66.0f - okW) * 0.5f,
           inputY + (40.0f - 16.0f * mFontScale) * 0.5f, 16.0f * mFontScale,
           okTextColor, tr("确定", "OK"));
    }
    }

    // 搜索页三分类标签：单曲 / 专辑 / 歌手。默认单曲。
    // 搜索框是空的时候不显示——什么都没搜，摆一排分类没有意义，
    // 而且会把列表区往下挤，看起来像「面板自己展开了一堆东西」。
    if (mTab == Tab::Search && mArtistView == 0 && mAlbumView == 0 &&
        mQueueView == 0 && searchHasQuery()) {
      const char *kinds[3] = {tr("单曲", "Songs"), tr("专辑", "Albums"),
                              tr("歌手", "Artists")};
      const float kindY = y + 96.0f;
      const float kindW = listW / 3.0f;
      for (int ki = 0; ki < 3; ++ki) {
        const float kx = listX + ki * kindW;
        const bool active = (mSearchKind == ki);
        if (active) {
          roundRect(out, kx + 4.0f, kindY, kindW - 8.0f, 30.0f, kRadiusBtn,
                    0x4206644B);
          rect(out, kx + 12.0f, kindY + 30.0f, kindW - 24.0f, 2.0f, kAccent);
        }
        const float kw = estimateTextWidth(kinds[ki], 16.0f * mFontScale);
        text(out, kx + (kindW - kw) * 0.5f, kindY + 6.0f, 16.0f * mFontScale,
             active ? kTextMain : kTextDim, kinds[ki]);
      }
    }

    // 歌手页页头。左侧返回键用和收藏页第二层相同的位置语言。
    // 队列视图必须整块接管这块区域：原来这里只判断 mArtistView，
    // 于是在歌手页打开播放列表时，返回键、歌手名、子标签、
    // 排序胶囊全都还画着，看起来就是「播放列表没盖全、返回还在上面」。
    if (mArtistView == 1 && mQueueView == 0) {
      const float backX = listX;
      const float backY = y + 70.0f;
      rect(out, backX, backY, 96.0f, 28.0f, 0x33FFFFFF);
      triFill(out, backX + 12.0f, backY + 9.0f, backX + 12.0f, backY + 19.0f,
              backX + 6.0f, backY + 14.0f, kTextMain);
      text(out, backX + 22.0f, backY + 5.0f, 15.0f * mFontScale, kTextMain,
           tr("返回", "Back"));
      // 歌手名
      marqueeFit(out, backX + 108.0f, backY + 4.0f, 17.0f * mFontScale,
                 260.0f,
                 mArtistInfo.name.empty() ? std::string("歌手")
                                          : mArtistInfo.name,
                 kAccent, nowMs());
      // 子标签：单曲 / 专辑
      const char *tabs2[2] = {tr("单曲", "Songs"), tr("专辑", "Albums")};
      const float atY = y + 100.0f;
      for (int ai = 0; ai < 2; ++ai) {
        const float ax = listX + ai * 110.0f;
        const bool act = (mArtistTab == ai);
        if (act) {
          roundRect(out, ax, atY, 104.0f, 30.0f, kRadiusBtn, 0x4206644B);
          rect(out, ax + 12.0f, atY + 30.0f, 80.0f, 2.0f, kAccent);
        }
        text(out, ax + 16.0f, atY + 6.0f, 16.0f * mFontScale,
             act ? kTextMain : kTextDim, tabs2[ai]);
      }
      // 排序切换：右侧一个胶囊，点一下在「热度/时间」之间切
      {
        const float sortX = listX + 240.0f;
        roundRect(out, sortX, atY, 120.0f, 30.0f, 15.0f, 0x2A000000);
        text(out, sortX + 14.0f, atY + 6.0f, 15.0f * mFontScale, kTextMain,
             mArtistSortByTime ? tr("按时间", "By time")
                               : tr("按热度", "By hot"));
      }
    }

    // 收藏页第二层的返回按钮。放左半边：
    // 位置在副标题下方、列表区上沿之上，不会和标题、头像、关闭键冲突。
    // 只在第二层（歌曲列表）出现；第一层是根层级，没有上级可返回。
    if (mTab == Tab::Favorites && mFavView == 1 && mQueueView == 0) {
      const float backX = listX;
      const float backY = y + 70.0f;
      rect(out, backX, backY, 96.0f, 28.0f, 0x33FFFFFF);
      triFill(out, backX + 12.0f, backY + 9.0f, backX + 12.0f, backY + 19.0f,
              backX + 6.0f, backY + 14.0f, kTextMain);
      text(out, backX + 22.0f, backY + 5.0f, 15.0f * mFontScale, kTextMain,
           tr("返回", "Back"));
      // 当前歌单名，跟在返回键右边，让玩家知道自己在哪一层。
      marqueeFit(out, backX + 108.0f, backY + 5.0f, 15.0f * mFontScale,
                 360.0f, mFavOpenName, kAccent, nowMs());
    }

    // 分页栏：4 项。显示顺序 搜索、推荐、收藏、我的。
    // 本地源下第二项不是「推荐」，内容就是目录里的歌。
    // 本地源只有「本地」和「设置」两项：本地音乐就是目录里的一个列表，
    // 没有收藏、没有搜索、没有专辑，也没有账号可登。
    const bool localSrc = (mMusicSource == "local");
    // 本地源整体左移：只剩「本地」和「设置」。
    // 搜索、收藏、专辑在本地源下都不该存在，所以第一项就是列表本身。
    const char *tabNames[4] = {
        (localSrc ? tr("本地", "Local") : tr("搜索", "Search")),
        (localSrc ? tr("设置", "Settings") : tr("推荐", "Recommend")),
        (localSrc ? "" : tr("收藏", "Favorites")),
        (localSrc ? "" : tr("我的", "Mine"))};
    const int tabEnums[4] = {
        (localSrc ? static_cast<int>(Tab::Recommend)
                  : static_cast<int>(Tab::Search)),
        (localSrc ? static_cast<int>(Tab::Mine)
                  : static_cast<int>(Tab::Recommend)),
        (localSrc ? static_cast<int>(Tab::Mine)
                  : static_cast<int>(Tab::Favorites)),
        static_cast<int>(Tab::Mine)};
    const int tabCount = localSrc ? 2 : 4;
    const float tabY = y + h - 54.0f;
    if (mQueueView == 0) {  // 队列视图独占左半边，这排入口整体不画
    const float tabW = listW / static_cast<float>(tabCount);
    rect(out, listX, tabY - 4.0f, listW, 52.0f, 0x1C000000);
    rect(out, listX, tabY - 4.0f, listW, 1.0f, 0x16FFFFFF);
    for (int ti = 0; ti < tabCount; ++ti) {
      const float tx = listX + ti * tabW;
      const bool activeTab = (static_cast<int>(mTab) == tabEnums[ti]);
      if (activeTab) {
        roundRect(out, tx + 4.0f, tabY, tabW - 8.0f, 38.0f, kRadiusBtn,
                  0x4206644B);
        rect(out, tx + 10.0f, tabY + 40.0f, tabW - 20.0f, 3.0f, kAccent);
      }
      // 4 列比 3 列窄，文字改成居中，靠 26px 固定左边距会被截断。
      const float labelW =
          estimateTextWidth(tabNames[ti], 17.0f * mFontScale);
      text(out, tx + (tabW - labelW) * 0.5f, tabY + 10.0f,
           17.0f * mFontScale, activeTab ? kTextMain : kTextDim, tabNames[ti]);
    }
    }

    if (drawList) {  // 播放区与歌词只在搜索/推荐页绘制
    // 右侧播放区
    const ExpGeom eg = expGeom(x, y, w, h, mSideT);
    const float cardX = eg.cardX;
    const float colCx = eg.btnCx;
    const float px = eg.coverX;
    const float infoX = eg.titleX;
    if (mShowCover && mCoverReady) {
      float coverOff = 0.0f;
      if (mTrackAnimStartMs > 0) {
        const float p01 = std::min(
            1.0f, static_cast<float>(nowMs() - mTrackAnimStartMs) / 220.0f);
        if (p01 >= 1.0f) {
          mTrackAnimStartMs = 0;
        } else {
          const float inv = 1.0f - p01;
          coverOff = inv * inv * inv * 16.0f;
        }
      }
      // MD3 封面卡片：外扩 16px 的 surface-container-high 圆角卡，
      // 内留白 16px，封面本身仍是 220x220 不变。
      // 卡尺寸 252 = 220 + 16*2，圆角 28。
      roundRect(out, cardX, eg.cardY + coverOff, eg.cardS, eg.cardS,
                28.0f, 0xFF262A2E);
      // 卡内再加一层更亮的 1px 内描边，做出"卡片有厚度"的观感。
      roundRect(out, cardX + 1.0f, eg.cardY + 1.0f + coverOff, eg.cardS - 2.0f,
                eg.cardS - 2.0f,
                27.0f, 0xFF30353A);
      image(out, px, eg.coverY + coverOff, eg.coverS, eg.coverS,
            coverId().c_str());
      // 封面不加任何装饰块。
      // 原来在四个角各画了两条 12x2 的白色半透明块，
      // 在半透明面板上会叠成明显的脏边，玩家反馈"封面有描边"。
      const float expTitleSize = 30.0f * mFontScale;
      marqueeFit(out, eg.titleX, eg.titleY, expTitleSize,
                 eg.titleW, mTitle, kTextMain, nowMs(), 1.25f,
                 true);
      marqueeFit(out, eg.artistX, eg.artistY, 19.0f * mFontScale,
                 eg.titleW, mArtist, kTextDim, nowMs());
    } else {
      const float expTitleSize2 = 32.0f * mFontScale;
      marqueeFit(out, eg.titleX, eg.titleY, expTitleSize2,
                 eg.titleW, mTitle, kTextMain, nowMs(), 1.25f,
                 true);
      marqueeFit(out, eg.artistX, eg.artistY, 20.0f * mFontScale,
                 eg.titleW, mArtist, kTextDim, nowMs());
    }

    if (mShowProgress) {
      const float barX = eg.barX;
      const float barW = eg.barW;
      const float barY = eg.barY;
      // 拖动时轨道与滑块同步放大（与大面板/中面板同一套 mProgGrow）。
      {
        const float growTarget2 = (mDrag == Drag::Progress) ? 1.0f : 0.0f;
        mProgGrow += (growTarget2 - mProgGrow) * 0.25f;
        if (mProgGrow < 0.002f) {
          mProgGrow = 0.0f;
        }
        mDirty = true;
      }
      const float expTrackH = 8.0f + 6.0f * mProgGrow;
      const float expTrackY = barY + 4.0f - expTrackH * 0.5f;
      roundRect(out, barX, expTrackY, barW, expTrackH, expTrackH * 0.5f,
                kTrack);
      if (mDurationMs > 0) {
        // 可听区间：会员/试听曲只放出其中一段。
        // start>0 或 end<整首都说明不是全曲可用，先把可用段标出来。
        {
          long long aS = mAccessStartMs;
          long long aE = (mAccessEndMs > 0) ? mAccessEndMs : mDurationMs;
          if (aE > mDurationMs) {
            aE = mDurationMs;
          }
          if (aS < 0) {
            aS = 0;
          }
          if (aS > aE) {
            aS = aE;
          }
          const bool partial = (aS > 0 || aE < mDurationMs);
          if (partial) {
            const float sR =
                static_cast<float>(aS) / static_cast<float>(mDurationMs);
            const float eR =
                static_cast<float>(aE) / static_cast<float>(mDurationMs);
            // 不可听段压暗，盖掉原来的底色，避免两层颜色叠浊。
            roundRect(out, barX, expTrackY, barW, expTrackH,
                      expTrackH * 0.5f, 0xFF1B2024);
            roundRect(out, barX + barW * sR, expTrackY,
                      std::max(2.0f, barW * (eR - sR)), expTrackH,
                      expTrackH * 0.5f, 0xFF2F6E66);
          } else if (mPlayableMs > 0 && mPlayableMs < mDurationMs) {
            // 酷狗试听：只有「从 0 到 playable」这一段。
            const float playRatio = static_cast<float>(mPlayableMs) /
                                    static_cast<float>(mDurationMs);
            roundRect(out, barX, expTrackY, barW * playRatio, expTrackH,
                      expTrackH * 0.5f, 0xFF2F6E66);
          }
        }
        const float ratio = std::min(
            1.0f, std::max(0.0f, static_cast<float>(mPositionMs) /
                                    static_cast<float>(mDurationMs)));
        roundRect(out, barX, expTrackY, barW * ratio, expTrackH,
                  expTrackH * 0.5f, kAccent);
        const float knobX = barX + barW * ratio;
        const float expKnob = 12.0f + 6.0f * mProgGrow;
        circleFill(out, knobX, barY + 4.0f, expKnob + 8.0f * mProgGrow,
                   0x334FE3C1);
        circleFill(out, knobX, barY + 4.0f, expKnob, kTextMain);
      }
      {
        std::string timeLine =
            fmtTime(mPositionMs) + " / " + fmtTime(mDurationMs);
        // 权限标记：整首可用只标 VIP；只有一段可听时标出可试听时长。
        if (mTrackFee >= 1) {
          long long aE = (mAccessEndMs > 0) ? mAccessEndMs : mDurationMs;
          if (aE > mDurationMs) {
            aE = mDurationMs;
          }
          const bool partial =
              (mDurationMs > 0 && (mAccessStartMs > 0 || aE < mDurationMs));
          if (partial) {
            timeLine += "  " + fmtTime(aE - mAccessStartMs) + " 试听";
          } else {
            timeLine += "  VIP";
          }
        }
        text(out, barX, eg.timeY, 14.0f * mFontScale, kTextDim, timeLine);
      }
    }

    // 播放模式键：去掉圆底、图标放大到 30。
    // 纵向中心保持 y+318，和三大件在同一条水平线上 —— 上一版上移到 y+306
    // 看起来是歪的，已按反馈调回。
    {
      const int mode =
          mEngine != nullptr ? static_cast<int>(mEngine->playMode()) : 0;
      // 三大键右边依次是：播放方式 → 收藏（用户指定的顺序）。
      const float mcx = eg.subX - eg.subGap;
      const float mcy = eg.subY;
      // 顺序播放是「默认态」，用主文字色；随机和单曲循环用强调色，
      // 这样一眼能看出「现在的模式和默认不一样」。
      const std::uint32_t modeColor = (mode == 0) ? kTextMain : kAccent;
      circleFill(out, mcx, mcy, eg.subR * 2.0f, 0xFF313539);
      if (mode == 1) {
        glyphModeShuffle(out, mcx, mcy, 36.0f, modeColor);
      } else if (mode == 2) {
        glyphModeRepeatOne(out, mcx, mcy, 36.0f, modeColor);
      } else {
        glyphModeSequential(out, mcx, mcy, 36.0f, modeColor);
      }
    }
    // 播放队列按钮：三条杠，位于爱心右侧一格（infoX+390）。
    // 打开时整块变成强调色，一眼能看出侧栏正在显示队列。
    {
      const float qx = eg.subX + eg.subGap;
      const float qy = eg.subY;
      const std::uint32_t qc = (mQueueView == 1) ? kAccent : kTextMain;
      circleFill(out, qx, qy, eg.subR * 2.0f, 0xFF313539);
      for (int li = -1; li <= 1; ++li) {
        rect(out, qx - 15.0f, qy + static_cast<float>(li) * 9.5f - 1.5f,
             30.0f, 3.5f, qc);
      }
    }
    circleFill(out, eg.btnCx - eg.sideGap, eg.btnCy, eg.sideR * 2.0f,
               (mPressedAction == 6) ? kAccent : 0xFF313539);
    iconPrev(out, eg.btnCx - eg.sideGap, eg.btnCy, eg.sideR * 1.1f,
             (mPressedAction == 6) ? 0xFF12151A : kTextMain);
    // 播放/暂停：实心强调色圆 + 深色图标，和中面板保持同一套语言。
    // 上一首/下一首仍是纯图标，不加底。
    {
      // 与大面板/中面板共用同一个 mPlayAnimV，两处手感一致。
      const float goal2 = mPlayKeyDown ? 1.0f : 0.0f;
      const long long now3 = nowMs();
      if (mPlayAnimGoal != goal2) {
        mPlayAnimGoal = goal2;
        mPlayAnimFrom = mPlayAnimV;
        mPlayAnimAtMs = now3;
      }
      const float dur2 = (goal2 > 0.5f) ? 120.0f : 180.0f;
      float pt2 = static_cast<float>(now3 - mPlayAnimAtMs) / dur2;
      pt2 = std::min(1.0f, std::max(0.0f, pt2));
      float pe2;
      if (goal2 > 0.5f) {
        const float inv2 = 1.0f - pt2;
        pe2 = 1.0f - inv2 * inv2 * inv2;
      } else {
        const float u2 = pt2 - 1.0f;
        pe2 = 1.0f + 2.70158f * u2 * u2 * u2 + 1.70158f * u2 * u2;
      }
      mPlayAnimV = mPlayAnimFrom + (goal2 - mPlayAnimFrom) * pe2;
      if (pt2 >= 1.0f) {
        mPlayAnimV = goal2;
      }
      if (mPlayAnimV != goal2) {
        mDirty = true;
      }
      const float pcy = eg.btnCy + 3.0f * mPlayAnimV;
      const float pcx = eg.btnCx;
      const float r = eg.btnR - 7.0f * mPlayAnimV;
      circleFill(out, pcx, pcy, r * 2.0f, kAccent);
      if (mPaused || !mPlaying || !mHasTrack) {
        glyphPlay(out, pcx + r * 0.06f, pcy, 52.0f * (r / eg.btnR), 0xFF12151A);
      } else {
        glyphPause(out, pcx, pcy, 45.0f * (r / eg.btnR), 0xFF12151A);
      }
    }
    circleFill(out, eg.btnCx + eg.sideGap, eg.btnCy, eg.sideR * 2.0f,
               (mPressedAction == 8) ? kAccent : 0xFF313539);
    iconNext(out, eg.btnCx + eg.sideGap, eg.btnCy, eg.sideR * 1.1f,
             (mPressedAction == 8) ? 0xFF12151A : kTextMain);

    // 收藏爱心：三大件右侧 62px，与左侧模式键对称。
    {
      // 收藏在播放方式右边一格。
      const float hcx = eg.subX;
      const float hcy = eg.subY;
      circleFill(out, hcx, hcy, eg.subR * 2.0f, 0xFF313539);
      glyphHeart(out, hcx, hcy, 28.0f, mTrackFavorited,
                 (mPressedAction == 12 || mTrackFavorited) ? kAccent
                                                           : kTextDim);
    }

    // 歌词几何：if/else 两个分支都要用，声明放在分支外。
    const ExpGeom lg = expGeom(x, y, w, h, mSideT);
    if (!mLyrics.empty()) {
      const std::size_t index =
          std::min(mCurrentLyric, mLyrics.size() - 1);
      // 滚动歌词：当前行固定在中间基准线，整体随当前行平滑上移。
      const float lineH = lg.lyrLineH;
      const float baseY = lg.lyrY;
      // 当前行固定在板块的垂直中心（用户要求：歌词居中，不贴顶）。
      // 当前行基准线略高于正中：正中时下方行贴近面板底缘，看着像穿模。
      const float midY = lg.lyrY + lg.lyrH * 0.42f;
      const LyricLine &curLine = mLyrics[index];
      const long long lineStart = curLine.timeMs;
      const long long nextStart =
          (index + 1 < mLyrics.size()) ? mLyrics[index + 1].timeMs : 0;
      long long lineEnd = 0;
      if (curLine.durationMs > 0) {
        lineEnd = lineStart + curLine.durationMs;
      } else {
        const long long chars =
            static_cast<long long>(utf8CharCount(curLine.text));
        lineEnd = lineStart + chars * 160 + 700;
        lineEnd = std::min(5000LL, std::max(1200LL, lineEnd - lineStart)) +
                  lineStart;
      }
      if (nextStart > lineStart &&
          (curLine.durationMs <= 0 || nextStart < lineEnd)) {
        lineEnd = nextStart;
      }
      const long long lyricPos = mPositionMs - mLyricDelay.load();
      // 切句补间已移除：原实现把整块歌词上推最多一个行高（lineH），
      // 当前行会被推到上一行的位置。当相邻两句文本相同时，视觉上就是
      // 「同一句出现两条」。改为不动位置，只让当前行做极短的亮度过渡。
      // 平滑滚动：歌词位置用「当前已经走到的行号」表示，
      // 切句时从已走到的位置缓动到新行号，不会先瞬移再回弹。
      const float lineTarget = static_cast<float>(index);
      if (mSmoothLyricIndex < 0) {
        // 首次：直接对齐，不做动画。
        mSmoothLyricIndex = static_cast<int>(index);
        mSmoothLyricPos = lineTarget;
      } else if (mSmoothLyricIndex != static_cast<int>(index)) {
        // 切句：起点是「上一帧真实画到的位置」，不是上一句的行号。
        mSmoothLyricFrom = mSmoothLyricPos;
        mSmoothLyricIndex = static_cast<int>(index);
        mSmoothLyricStartMs = nowMs();
      }
      // 420ms 缓入缓出（ease-in-out），比之前的三次缓出更柔。
      // 260ms 太快、起步太猛，看起来像「弹一下」。
      float scrollRows = 0.0f;
      {
        const long long dt = nowMs() - mSmoothLyricStartMs;
        float t01 = 1.0f;
        if (mSmoothLyricStartMs > 0 && dt >= 0) {
          t01 = std::min(1.0f, static_cast<float>(dt) / 620.0f);
        }
        // ease-in-out（smoothstep）：两头慢、中间快。
        // 原来用 ease-out（1-inv^3），起步瞬间就把大部分位移跑完，
        // 看起来像先把字甩上去再停下，所以方向感是反的。
        const float eased = t01 * t01 * (3.0f - 2.0f * t01);
        mSmoothLyricPos =
            mSmoothLyricFrom + (lineTarget - mSmoothLyricFrom) * eased;
        // 符号必须是 target - pos，不能写成 pos - target。
        // pos 从「上一句行号」涨到「当前句行号」，target - pos 从 +1 落到 0，
        // 新句就从下方一个行高的位置平滑升到中线；
        // 写成 pos - target 会从 -1 涨到 0，新句先出现在上方再落下来。
        scrollRows = lineTarget - mSmoothLyricPos;
        // 这里原来写的是 mDirty = true，等于「620ms 内每一帧都重绘」。
        // refresh() 里的 needSubmit = mDirty 会绕过 forceInterval 节流，
        // 于是大面板（列表 + 歌词 + 封面，几百条绘制命令）每帧全量重建，
        // 表现就是玩家说的「大窗口运行得很不流畅」。
        // 现在改成只置一个「动画中」标志，由 forceInterval 统一控节奏：
        // 提交耗时高时自动降到 33/50ms，画面依然连续，但主线程不再被占满。
        mLyricAnimating.store(t01 < 1.0f);
      }
      // 歌词专用左边界：从面板左内边起，通栏绘制。
      // 封面只挤压歌名/进度条/三大件，不挤压歌词——
      // 歌词是本模组的主角，被封面挤到右边没有意义。
      // 松手 2.5s 后自动回位：每帧乘 0.88，约 12 帧归零。
      if (!mLyricDragOn && mLyricUserScroll != 0.0f &&
          nowMs() - mLyricScrollAtMs > 2500) {
        mLyricUserScroll *= 0.88f;
        if (std::fabs(mLyricUserScroll) < 0.02f) {
          mLyricUserScroll = 0.0f;
        }
        mDirty = true;
      }
      const float uscroll = mLyricUserScroll;
      const float lyricX = lg.lyrX;
      // 起始行跟手：把预览偏移算进起始行，否则往下看时只剩 1 行缓冲。
      // 当前行放在板块正中：上方与下方各留一半可见行，
      // 否则上方只画 1 行、下方画满，视觉重心会被拉到下半区。
      const int halfRows = static_cast<int>(lg.lyrRows * 0.5f);
      const int visTop =
          static_cast<int>(index + uscroll) - (halfRows > 0 ? halfRows : 0);
      const std::size_t first = visTop > 0 ? static_cast<std::size_t>(visTop) : 0;
      const int visN = static_cast<int>(lg.lyrRows) + 1;
      for (std::size_t i = first;
           i < mLyrics.size() && i < first + static_cast<std::size_t>(visN);
           ++i) {
        // 下一句在下方（加号）。原来用减号，下一句画在上面，
        // 所以整块是「从上往下滚」，方向反了。
        const float ly =
            midY + (static_cast<float>(i) -
                    (static_cast<float>(index) + uscroll)) *
                       lineH +
            scrollRows * lineH;
        // 严格裁剪：允许「半行高」的外溢会让最后一行画到背景卡外面
        // （截图里那句「呜呜」压在卡下缘之外就是这个）。
        // 这里用行框的上下沿与卡片边界比较。
        const float rowTop = ly - lineH * 0.35f;
        const float rowBottom = ly + lineH * 0.75f;
        if (rowBottom < lg.lyrY || rowTop > lg.lyrY + lg.lyrH) {
          continue;
        }
        const LyricLine &line = mLyrics[i];
        if (i == index) {
          // 当前行放大：随切句动画进度从 1.00 平滑涨到 1.14。
          // 原来字号是固定值，轮到时只有一个"啪"地变色，没有推上来的分量感。
          // 现在位移和放大共用同一条缓动曲线，视觉上是一起抬起来。
          float growT = 1.0f;
          if (mSmoothLyricStartMs > 0) {
            const long long gdt = nowMs() - mSmoothLyricStartMs;
            if (gdt >= 0 && gdt < 620) {
              const float gt = static_cast<float>(gdt) / 620.0f;
              growT = gt * gt * (3.0f - 2.0f * gt);
            }
          }
          const float grow = 1.0f + 0.14f * growT;
          const float lyricSize = 20.0f * mFontScale * grow;
          const float maxTextW = lg.lyrW;
          // 前沿附近这段宽度内做颜色过渡。
          // 原来固定 96px，不跟字号缩放：20px 字号下英文单字约 11px，
          // 96px 会盖住近 9 个字，整句都算成半亮，推色看起来断裂。
          // 改为跟字号挂钩，约 1.6 个字号宽。
          const float fadeW = lyricSize * 1.6f;
          const bool timed = !line.chars.empty() &&
                             line.charStarts.size() == line.chars.size() &&
                             line.charEnds.size() == line.chars.size();
          // 先求颜色前沿：由当前字的真实时间轴决定，字慢就推得慢。
          //
          // 旧实现是「顺序扫，遇到第一个还没开始唱的字就 break」。
          // 一句歌词分成两段（KRC 里同一行有多个 <offset,duration,0> 标签，
          // 或多行时间戳衔接）时，第二段首字的 cs 明显晚于第一段末字的 ce，
          // 于是遍历到它就不满足任何条件、直接 break。跨段拼接的时间戳还
          // 常常不是严格单调，导致 front 卡在第一段末尾不再前进——这正是
          // 「一句两段只铺到第一段」的现象。
          //
          // 现在改成两遍扫描：
          //   第一遍找「最后一个已经唱完的字」，用它的右边界作已唱前沿；
          //   第二遍找「当前正在唱的那个字」，对它做插值。
          // 这样时间戳非单调也不会卡住（取的是最大右边界，不是遍历终点）。
          float front = 0.0f;
          if (timed) {
            const std::size_t n = line.chars.size();
            std::size_t sungEnd = 0;   // 已唱完的字有几个
            for (std::size_t g = 0; g < n; ++g) {
              const long long cs = line.charStarts[g];
              const long long ce = line.charEnds[g];
              // ce <= cs 是异常时间戳（时长为 0 或负），按「未知」跳过判断，
              // 但仍计入已唱，避免整句卡死。
              if (lyricPos >= ce || (ce <= cs && lyricPos >= cs)) {
                sungEnd = g + 1;
              }
            }
            if (sungEnd > 0) {
              front = line.charEndsPx[sungEnd - 1];
            }
            // 正在唱的那个字：优先取下标 sungEnd（紧随已唱之后）。
            // 若它因时间戳异常而无法插值，就再往后找一个「正在区间内」的字。
            for (std::size_t g = sungEnd; g < n; ++g) {
              const long long cs = line.charStarts[g];
              const long long ce = line.charEnds[g];
              if (ce <= cs) {
                continue;   // 时长为 0 或负，跳过
              }
              if (lyricPos < cs) {
                break;      // 还没到它，后续更晚（按正常排序）
              }
              if (lyricPos < ce) {
                const float left = (g == 0) ? 0.0f : line.charEndsPx[g - 1];
                const float right = line.charEndsPx[g];
                front = left + (right - left) *
                                   static_cast<float>(lyricPos - cs) /
                                   static_cast<float>(ce - cs);
              }
              break;
            }
          } else {
            const long long span = std::max(400LL, lineEnd - lineStart);
            float ratio = static_cast<float>(lyricPos - lineStart) /
                          static_cast<float>(span);
            ratio = std::min(1.0f, std::max(0.0f, ratio));
            front = std::min(line.totalWidth, maxTextW) * ratio;
          }
          // 整行绘制：按前沿位置把行切成「已唱」和「未唱」两段。
          // 原来逐字发 Text 命令，宿主的字距会逐字累积，
          // 整行看上去断成两截、字间有空洞。
          {
            const float spanW = std::min(line.totalWidth, maxTextW);
            const float frontClamped =
                std::min(spanW, std::max(0.0f, front));
            // 找到切分点：累计宽度第一次超过前沿的字符下标。
            std::size_t splitByte = line.text.size();
            if (!line.chars.empty() && line.charWidths.size() == line.chars.size()) {
              float acc = 0.0f;
              std::size_t bytePos = 0;
              for (std::size_t g = 0; g < line.chars.size(); ++g) {
                if (acc >= frontClamped) {
                  splitByte = bytePos;
                  break;
                }
                acc += line.charWidths[g];
                bytePos += line.chars[g].size();
              }
            } else {
              // 无逐字时间轴：按字宽比例粗略切分。
              if (line.totalWidth > 0.01f) {
                const float ratio = frontClamped / line.totalWidth;
                std::size_t bytePos = 0;
                float acc = 0.0f;
                for (std::size_t k = 0; k < line.text.size();) {
                  const unsigned char c =
                      static_cast<unsigned char>(line.text[k]);
                  std::size_t step = 1;
                  if ((c & 0xE0) == 0xC0) step = 2;
                  else if ((c & 0xF0) == 0xE0) step = 3;
                  else if ((c & 0xF8) == 0xF0) step = 4;
                  const float w =
                      estimateTextWidth(line.text.substr(k, step), lyricSize);
                  acc += w;
                  bytePos += step;
                  if (acc >= line.totalWidth * ratio) {
                    break;
                  }
                  k += step;
                }
                splitByte = bytePos;
              }
            }
            // 诊断：一句被拆成多段时（KRC 同段标签数 > 1），
            // 打一次真实时间轴，用来核对「两段只铺第一段」是否真的修好。
            // 只在纵向位置落在中线那一行打，避免每帧刷屏。
            if (i == index && std::fabs(ly - midY) < 4.0f) {
              static long long lastDiagMs = 0;
              const long long diagNow = nowMs();
              if (diagNow - lastDiagMs > 900) {
                lastDiagMs = diagNow;
                __android_log_print(
                    ANDROID_LOG_INFO, kTag,
                    "歌词推色 行=%zu 字=%zu 已唱=%zu 前沿=%.0f 总宽=%.0f 位置=%lld",
                    index, line.chars.size(), splitByte, frontClamped,
                    line.totalWidth, lyricPos);
              }
            }
            const std::string sung = line.text.substr(0, splitByte);
            // 整行先画主色，再把已唱部分覆盖成强调色。
            // 这样两段都从 infoX 起画，不靠估算宽度拼接，
            // 英文单词之间不会出现被挤出的缝隙。
            text(out, lyricX, ly, lyricSize, kTextMain, line.text);
            if (!sung.empty()) {
              text(out, lyricX, ly, lyricSize, kAccent, sung);
            }
          }
          // 左侧竖条标记当前行。
          rect(out, lyricX - 14.0f, ly - 4.0f, 3.0f, lyricSize * 1.4f,
               kAccent);
        } else {
          // 非当前行统一用实色 kTextDim，不再用 alpha 做远近层次。
          // 原因：日间白底上 alpha 会把深灰稀释成浅灰，读不清。
          // 层次改由字号和位置体现（当前行更大、左侧有竖条）。
          text(out, lyricX, ly, 17.0f * mFontScale, kTextDim, line.text);
        }
      }
    } else {
      text(out, lg.lyrX, lg.lyrY + 10.0f, 15.0f * mFontScale, kTextDim,
           "暂无歌词");
    }
  }
  }  // if (drawList)

  // 右下角竖向音量条（音乐音量，不是系统音量）。
  // 只在大面板的搜索/推荐页显示：
  // 「我的」页是设置页，且其铺底（y..y+h-64）会把音量条上半截盖住，
  // 只剩底部露出来，观感是「只露半截」。
  if (mMode == Mode::Expanded && !mLoginPage && mTab != Tab::Mine) {
    const float barW2 = 8.0f;
    const float barH2 = std::min(190.0f, h * 0.36f);
    const float barX2 = x + w - 26.0f;
    // 底端比原来高 44：右下角那个「缩成单行条」的减号按钮占
    // y+h-40…y+h-4，音量条原来底端在 y+h-34，两者直接叠在一起，
    // 视觉上糊成一坨、触摸也会打架。抬高后两者彻底分开。
    const float barY2 = y + h - 78.0f - barH2;
    mVolBarX = barX2 - 16.0f;
    mVolBarY = barY2 - 8.0f;
    mVolBarW = barW2 + 32.0f;
    mVolBarH = barH2 + 16.0f;
    roundRect(out, barX2, barY2, barW2, barH2, barW2 * 0.5f, kTrack);
    const float filled = barH2 * std::min(1.0f, std::max(0.0f, mVolume));
    if (filled > 1.0f) {
      roundRect(out, barX2, barY2 + barH2 - filled, barW2, filled,
                barW2 * 0.5f, kAccent);
    }
    const float knobY = barY2 + barH2 - filled;
    circleFill(out, barX2 + barW2 * 0.5f, knobY, 16.0f, kAccent);
    circleFill(out, barX2 + barW2 * 0.5f, knobY, 8.0f, 0xFF12151A);
    const int pct = static_cast<int>(mVolume * 100.0f + 0.5f);
    text(out, barX2 - 44.0f, knobY - 8.0f, 13.0f * mFontScale, kTextDim,
         std::to_string(pct));
    text(out, barX2 - 10.0f, barY2 - 24.0f, 13.0f * mFontScale, kTextDim,
         tr("音量", "Vol"));
  } else {
    mVolBarW = 0.0f;
    mVolBarH = 0.0f;
  }


  if (!mNotice.empty() && nowMs() < mNoticeUntil) {
      text(out, x + 24.0f, y + h - 32.0f, 15.0f * mFontScale, 0xFFFFC46B,
           mNotice);
    }

    // 推荐页顶部子分类只在展开页绘制。
    // 本地源只有一个列表，没有子分类，整条栏目条不画。
    if (mMode == Mode::Expanded && mTab == Tab::Recommend &&
        mQueueView == 0 && mMusicSource != "local") {
      // 栏目条改成「固定格宽 + 横向滚动」的视口模型。
      // 原来每格 180、三格正好塞满 540，加第四个栏目就必然挤爆。
      // 现在格宽固定 132，可视区固定 540，栏目数随意增减，多了就滑。
      // 下面四个常量是绘制与触摸的唯一真源，两处必须完全一致。
      const float kRecBarW =
          std::min(540.0f, expGeom(x, y, w, h, mSideT).leftW);
      constexpr float kRecBarH = 56.0f;
      const float recBarX = x + 24.0f;
      const float recBarY = y + 46.0f;
      const int recCount = static_cast<int>(mRecTabNames.size());
      // 格宽随容器分配：B 档 484px 放 4 项时自动收成 121，
      // 每项都完整可见，避免「溢出 44px 滑不动、最后一项点不到」。
      const float kRecItemW = recItemWidth(kRecBarW, recCount);
      mRecTabMaxScroll =
          std::max(0.0f, kRecItemW * static_cast<float>(recCount) - kRecBarW);
      mRecTabScroll =
          std::min(mRecTabMaxScroll, std::max(0.0f, mRecTabScroll));

      rect(out, recBarX, recBarY, kRecBarW, kRecBarH, kSheetSoft);
      // 栏目条：允许部分可见 + 逐字 alpha 淡出。
      // 旧实现 `if (越界) continue;` 是整项跳过，面板缩窄后直接少一个栏目；
      // 10px 的硬遮罩也只会让标签整块消失。现在按字中心到视口边缘的距离
      // 线性衰减，效果是一字一字褪掉。
      const float fadeW = 32.0f;
      for (int i = 0; i < recCount; ++i) {
        const float rx =
            recBarX + kRecItemW * static_cast<float>(i) - mRecTabScroll;
        if (rx + kRecItemW < recBarX - fadeW ||
            rx > recBarX + kRecBarW + fadeW) {
          continue;  // 连淡出带都在视口外，才整项跳过
        }
        const bool on = (mRecTab == i);
        if (on) {
          // 选中底色只在项中心可见时画，避免色块悬在视口外。
          const float cxItem = rx + kRecItemW * 0.5f;
          if (cxItem > recBarX + 8.0f &&
              cxItem < recBarX + kRecBarW - 8.0f) {
            rect(out, rx + 4.0f, recBarY + 6.0f, kRecItemW - 8.0f, 40.0f,
                 0x2A4FE3C1);
            rect(out, rx + 4.0f, recBarY + 42.0f, kRecItemW - 8.0f, 4.0f,
                 kAccent);
          }
        }
        const std::string &label =
            mRecTabNames[static_cast<std::size_t>(i)];
        // 字宽要按字符类型区分：中文接近 1.0em，ASCII 约 0.55em。
        // 统一用 0.62em 时中文逐字步进偏小，四个字会挤在一起
        // （截图里「每日推荐」压成「每日荐」就是这个原因）。
        const float fs = 17.0f * mFontScale;
        auto charAdvance = [fs](unsigned char c0) -> float {
          return ((c0 & 0x80) == 0) ? (fs * 0.55f) : (fs * 1.0f);
        };
        auto charLen = [](unsigned char c0) -> std::size_t {
          if ((c0 & 0xE0) == 0xC0) return 2;
          if ((c0 & 0xF0) == 0xE0) return 3;
          if ((c0 & 0xF8) == 0xF0) return 4;
          return 1;
        };
        float lw = 0.0f;
        for (std::size_t k = 0; k < label.size();) {
          std::size_t l = charLen(static_cast<unsigned char>(label[k]));
          if (k + l > label.size()) {
            l = label.size() - k;
          }
          lw += charAdvance(static_cast<unsigned char>(label[k]));
          k += l;
        }
        float px = rx + (kRecItemW - lw) * 0.5f;
        const std::uint32_t baseColor = on ? kTextMain : kTextDim;
        const float leftEdge = recBarX;
        const float rightEdge = recBarX + kRecBarW;
        std::size_t off = 0;
        while (off < label.size()) {
          std::size_t len =
              charLen(static_cast<unsigned char>(label[off]));
          if (off + len > label.size()) {
            len = label.size() - off;
          }
          const float adv =
              charAdvance(static_cast<unsigned char>(label[off]));
          const float cxChar = px + adv * 0.5f;
          float a = 1.0f;
          if (cxChar < leftEdge + fadeW) {
            a = std::min(a, (cxChar - leftEdge) / fadeW);
          }
          if (cxChar > rightEdge - fadeW) {
            a = std::min(a, (rightEdge - cxChar) / fadeW);
          }
          a = std::max(0.0f, std::min(1.0f, a));
          if (a > 0.02f) {
            const std::uint32_t col =
                (baseColor & 0x00FFFFFFu) |
                ((static_cast<std::uint32_t>(a * 255.0f) & 0xFFu) << 24);
            text(out, px, recBarY + 16.0f, 17.0f * mFontScale, col,
                 label.substr(off, len));
          }
          px += adv;
          off += len;
        }
      }
      rect(out, recBarX, y + 100.0f, kRecBarW, 2.0f, 0x55FFFFFF);
    }
    // 我的：账号信息与推荐偏好。
    if (mMode == Mode::Expanded && mTab == Tab::Mine && mQueueView == 0) {
      // 这层铺底原来用不透明的 kSheet，把 glassPanel 的半透明底完全盖住，
      // 导致「我的」页调透明度毫无变化。改为跟随 mPanelAlpha。
      {
        const std::uint32_t a = static_cast<std::uint32_t>(
            std::min(1.0f, std::max(0.05f, mPanelAlpha)) * 255.0f);
        // 同样必须走圆角：这块铺底覆盖了面板上部，
        // 用直角画就等于把上边两个圆角抹平。
        roundRect(out, x, y, w, h - 64.0f, (h < 84.0f) ? 14.0f : 20.0f,
                  (a << 24) | (kSheet & 0x00FFFFFFu));
      }
      // 统一行距系统：所有纵向位置由 cursor 累加，不再写死固定偏移。
      // 原实现写死 y+14/y+46/y+96...，字号乘 1.35 后标题底部到 y+49，
      // 副标题在 y+46，必然重叠。
      const float padX = x + 24.0f;
      float cursor = y + 14.0f;

      // 标题
      text(out, padX, cursor, 26.0f * mFontScale, kTextMain,
           tr("我的", "Mine"));
      // 头像：从大面板右上角挪到这里，紧跟在「我的」右侧。
      // 点一下放大，点别处缩回，动画在绘制侧按时间推进。
      {
        const float mineTitleW =
            estimateTextWidth(tr("我的", "Mine"), 26.0f * mFontScale);
        const float avS = 40.0f;
        const float avx = padX + mineTitleW + 14.0f;
        const float avy = cursor - 4.0f;
        mMineAvatarX = avx;
        mMineAvatarY = avy;
        mMineAvatarS = avS;
        circleFill(out, avx + avS * 0.5f, avy + avS * 0.5f, avS * 0.5f + 3.0f,
                   kAccent);
        circleFill(out, avx + avS * 0.5f, avy + avS * 0.5f, avS * 0.5f,
                   0xFF3C5170);
        if (mAvatarReady) {
          image(out, avx, avy, avS, avS, avatarId().c_str());
        } else {
          circleFill(out, avx + avS * 0.5f, avy + avS * 0.32f, 7.0f,
                     0xFFDCE6F2);
          roundRect(out, avx + avS * 0.26f, avy + avS * 0.56f, avS * 0.48f,
                    avS * 0.26f, 6.0f, 0xFFDCE6F2);
        }
      }
      cursor += 26.0f * mFontScale + 8.0f;
      // 副标题
      text(out, padX, cursor, 14.0f * mFontScale, kTextDim,
           tr("账号与设置", "Account & settings"));
      cursor += 14.0f * mFontScale + 22.0f;
      // 账号行：本地源没有账号，这一行整个不画。
      if (mMusicSource != "local") {
        const bool curLogged = currentLogged();
        const std::string curLabel = currentUserLabel();
        text(out, padX, cursor, 20.0f * mFontScale, kTextMain,
             curLogged ? (curLabel.empty() ? std::string("已登录")
                                           : "已登录  " + curLabel)
                       : std::string("未登录"));
        cursor += 20.0f * mFontScale + 20.0f;
      }

      // 从这里开始是按钮列表，可以滚动；标题和账号那几行保持固定。
      mMineListTop = cursor;
      mMineListBottom = y + h - 64.0f;  // 底部导航栏占位
      {
        const float listH = std::max(80.0f, mMineListBottom - mMineListTop);
        mMineMaxScroll = std::max(0.0f, mLastMineContentH - listH);
        mMineScroll = std::min(mMineMaxScroll, std::max(0.0f, mMineScroll));
      }
      cursor -= mMineScroll;

      // 假偏好区已整块删除（12 个 chip + 3 档推送强度）。
      // 原因：prefW0~prefW11 只写不读，从未影响任何推荐结果；
      // 且「酷狗概念版」App 内并无该界面，本模组不该自造功能。
      // ---- 退出登录 / 领取会员 ----
      // 退出登录 / 领取会员
      const float btnH = std::max(52.0f, 17.0f * mFontScale + 26.0f);
      const bool okAcc = (cursor >= mMineListTop && cursor + btnH <= mMineListBottom);
      // 每日会员是酷狗概念版专属权益。酷狗音乐、网易云、QQ、本地
      // 都没有这项东西，入口一律不画，避免玩家照着点去领一个不存在的会员。
      const bool isConcept = (mMusicSource == "kugoucon");
      mMineLogoutY = okAcc ? cursor : 0.0f;
      mMineVipY = 0.0f;
      // 本地源没有账号，退出登录这一整行不画。
      if (okAcc && mMusicSource != "local") {
      mMineLogoutY = cursor;
      rect(out, padX, cursor, 200.0f, btnH, kTrack);
      text(out, padX + 38.0f, cursor + (btnH - 17.0f * mFontScale) * 0.5f,
           17.0f * mFontScale, kTextMain, "退出登录");
      if (isConcept) {
      mMineVipY = cursor;
      rect(out, padX + 216.0f, cursor, 200.0f, btnH, 0xFF3A2E18);
      rect(out, padX + 216.0f, cursor, 200.0f, 2.0f, 0xFFFFC46B);
      text(out, padX + 232.0f, cursor + (btnH - 17.0f * mFontScale) * 0.5f,
           17.0f * mFontScale, 0xFFFFC46B, "领取会员 24h");
      }
      }
      cursor += btnH + 20.0f;
      // 看广告领会员：只有酷狗概念版有这项权益，其他源不显示。
      {
        const float adH = std::max(48.0f, 16.0f * mFontScale + 24.0f);
        const bool okAd = isConcept &&
                          (cursor >= mMineListTop &&
                           cursor + adH <= mMineListBottom);
        mMineAdVipY = okAd ? cursor : 0.0f;
        if (okAd) {
          rect(out, padX, cursor, 300.0f, adH, 0xFF2F4C6E);
          text(out, padX + 20.0f, cursor + (adH - 16.0f * mFontScale) * 0.5f,
               16.0f * mFontScale, kAccent, "看广告领会员 +30 分钟");
        }
        if (isConcept) {
          cursor += adH + 10.0f;
        }
      }
      // 网易云登录：点开后复用现有二维码页（登录页自带扫码区）。
      // 本地源没有账号，这一块整个不画（含命中）。
      if (mMusicSource != "local") {
        const float netH = std::max(48.0f, 16.0f * mFontScale + 24.0f);
        const bool okNet =
            (cursor >= mMineListTop && cursor + netH <= mMineListBottom);
        mMineNeteaseY = okNet ? cursor : 0.0f;
        mMineNeteaseH = netH;
        if (okNet) {
          // 登录入口跟随当前源：酷狗概念版 / 网易云。
          const bool isNe = (mMusicSource == "netease");
          const bool netLogged = isNe ? mNeteaseLogged.load() : mLoggedIn;
          // 文案直接取源名，源表一变这里自动跟着变。
          const std::string srcName = currentSourceName();
          const std::string netLabel = netLogged
                                           ? (srcName + "  已登录")
                                           : ("登录" + srcName);
          rect(out, padX, cursor, 300.0f, netH,
               netLogged ? 0xFF2F4C6E : kTrack);
          text(out, padX + 20.0f, cursor + (netH - 16.0f * mFontScale) * 0.5f,
               16.0f * mFontScale, netLogged ? kAccent : kTextMain, netLabel);
        }
        cursor += netH + 10.0f;
      }

      // 收藏到哪个歌单：显示当前目标，点一下弹选择层。
      // 本地源没有收藏，这一块整个不画。
      if (mMusicSource != "local") {
        const float fvH = std::max(48.0f, 16.0f * mFontScale + 24.0f);
        mMineFavH = fvH;
        const bool okFv =
            (cursor >= mMineListTop && cursor + fvH <= mMineListBottom);
        mMineFavY = okFv ? cursor : 0.0f;
        if (okFv) {
          rect(out, padX, cursor, 420.0f, fvH, 0xFF2F4C6E);
          const std::string curName = favTargetNameOf(mMusicSource);
          const std::string shown =
              curName.empty() ? std::string("自动（我喜欢）") : curName;
          text(out, padX + 20.0f, cursor + (fvH - 16.0f * mFontScale) * 0.5f,
               16.0f * mFontScale, kAccent, "收藏到：" + shown);
          text(out, padX + 300.0f, cursor + (fvH - 15.0f * mFontScale) * 0.5f,
               15.0f * mFontScale, kTextDim, "点击选择");
        }
        cursor += fvH + 8.0f;
        if (okFv) {
          text(out, padX, cursor, 15.0f * mFontScale, kTextDim,
               "点「下一首播放」右侧的爱心时，写入这个歌单");
        }
        cursor += 26.0f;
      }
      // 上传听歌数据
      const bool uploadOn = mUploadListen.load();
      const float upH = std::max(48.0f, 16.0f * mFontScale + 24.0f);
      const bool okUp = (cursor >= mMineListTop && cursor + upH <= mMineListBottom);
      mMineUploadY = okUp ? cursor : 0.0f;
      if (okUp) {
        mMineUploadY = cursor;
      rect(out, padX, cursor, 300.0f, upH, uploadOn ? 0xFF2F4C6E : kTrack);
      text(out, padX + 20.0f, cursor + (upH - 16.0f * mFontScale) * 0.5f,
           16.0f * mFontScale, uploadOn ? kAccent : kTextMain,
           uploadOn ? std::string("上传听歌数据  开")
                    : std::string("上传听歌数据  关"));
      }
      cursor += upH + 10.0f;
      if (okUp) {
        text(out, padX, cursor, 15.0f * mFontScale, kTextDim,
             "关闭后不再向" + currentSourceName() + "同步播放记录");
      }

      // 关闭中面板：开启后单行条直接展开成大面板，跳过中间那一层。
      cursor += 26.0f;
      const float dmH = std::max(48.0f, 16.0f * mFontScale + 24.0f);
      const bool okDm = (cursor >= mMineListTop && cursor + dmH <= mMineListBottom);
      mMineDisableMiniY = okDm ? cursor : 0.0f;
      if (okDm) {
        mMineDisableMiniY = cursor;
      rect(out, padX, cursor, 300.0f, dmH,
           mDisableMini ? 0xFF2F4C6E : kTrack);
      text(out, padX + 20.0f, cursor + (dmH - 16.0f * mFontScale) * 0.5f,
           16.0f * mFontScale, mDisableMini ? kAccent : kTextMain,
           mDisableMini ? std::string("关闭中面板  开")
                        : std::string("关闭中面板  关"));
      }
      cursor += dmH + 8.0f;
      if (okDm) {
        text(out, padX, cursor, 15.0f * mFontScale, kTextDim,
             "开启后单行条直接展开为大面板，不再经过中面板");
      }

      // 两种歌词各一个开关，都从模组菜单搬到这里。
      // 搬家的原因：宿主没有写回配置值的接口，它回放旧值还会把面板里
      // 的改动冲回去，玩家看到的就是「开关点了不记事」。
      const float w3H = std::max(48.0f, 16.0f * mFontScale + 24.0f);

      // 世界内 3D 歌词
      cursor += 30.0f;
      const bool okW3 = (cursor >= mMineListTop && cursor + w3H <= mMineListBottom);
      mMineWorld3DY = okW3 ? cursor : 0.0f;
      if (okW3) {
        mMineWorld3DY = cursor;
      rect(out, padX, cursor, 300.0f, w3H,
           mShowFloatingLyric ? 0xFF2F4C6E : kTrack);
      text(out, padX + 20.0f, cursor + (w3H - 16.0f * mFontScale) * 0.5f,
           16.0f * mFontScale,
           mShowFloatingLyric ? kAccent : kTextMain,
           mShowFloatingLyric ? std::string("世界内3D歌词  开")
                              : std::string("世界内3D歌词  关"));
      }
      cursor += w3H + 8.0f;
      if (okW3) {
        text(out, padX, cursor, 15.0f * mFontScale, kTextDim,
             "画在游戏世界里的方块字，跟着视角转");
      }

      // 3D 歌词跟随玩家：三轴平移跟随 + billboard 面向玩家。
      // 放在这里而不是宿主模组菜单：宿主的 configs 通道对本模组不可见
      // （模组详情页显示「没有可编辑配置」），开关只能自己画。
      cursor += 30.0f;
      const bool ok_flw =
          (cursor >= mMineListTop && cursor + w3H <= mMineListBottom);
      mMineFollowY = ok_flw ? cursor : 0.0f;
      if (ok_flw) {
        rect(out, padX, cursor, 300.0f, w3H,
             mWorldFollow ? 0xFF2F4C6E : kTrack);
        text(out, padX + 20.0f, cursor + (w3H - 16.0f * mFontScale) * 0.5f,
             16.0f * mFontScale, mWorldFollow ? kAccent : kTextMain,
             mWorldFollow ? std::string("3D歌词跟随玩家  开")
                          : std::string("3D歌词跟随玩家  关"));
      }
      cursor += w3H + 8.0f;
      if (ok_flw && cursor < mMineListBottom) {
        text(out, padX, cursor, 15.0f * mFontScale, kTextDim,
             "开：水平、上下、远近都跟着走，字始终面向你；关：字留在原地");
      }
      // 超出拉回：只负责「字出屏时拉回 + 不压准星」。
      cursor += 30.0f;
      const bool ok_keep =
          (cursor >= mMineListTop && cursor + w3H <= mMineListBottom);
      mMineKeepY = ok_keep ? cursor : 0.0f;
      if (ok_keep) {
        rect(out, padX, cursor, 300.0f, w3H,
             mKeepInView ? 0xFF2F4C6E : kTrack);
        text(out, padX + 20.0f, cursor + (w3H - 16.0f * mFontScale) * 0.5f,
             16.0f * mFontScale, mKeepInView ? kAccent : kTextMain,
             mKeepInView ? std::string("3D歌词超出拉回  开")
                         : std::string("3D歌词超出拉回  关"));
      }
      cursor += w3H + 8.0f;
      if (ok_keep && cursor < mMineListBottom) {
        text(out, padX, cursor, 15.0f * mFontScale, kTextDim,
             "开：字超出视野时柔和拉回，并避开准星；关：转头会把字转出屏幕");
      }

      // 屏幕悬浮歌词
      cursor += 30.0f;
      const bool ok_scr = (cursor >= mMineListTop && cursor + w3H <= mMineListBottom);
      mMineScreenY = ok_scr ? cursor : 0.0f;
      if (ok_scr) {
      rect(out, padX, cursor, 300.0f, w3H, mFloatLyric ? 0xFF2F4C6E : kTrack);
      text(out, padX + 20.0f, cursor + (w3H - 16.0f * mFontScale) * 0.5f,
           16.0f * mFontScale, mFloatLyric ? kAccent : kTextMain,
           mFloatLyric ? std::string("屏幕悬浮歌词  开")
                       : std::string("屏幕悬浮歌词  关"));
      }
      cursor += w3H + 8.0f;
      if (ok_scr && cursor < mMineListBottom) {
        text(out, padX, cursor, 15.0f * mFontScale, kTextDim,
             "贴在屏幕上不跟视角，长按可拖着走");
      }

      // 逐词显示（中文每字一词，英文一个单词一词）
      cursor += 30.0f;
      const bool ok_rev = (cursor >= mMineListTop && cursor + w3H <= mMineListBottom);
      mMineRevealY = ok_rev ? cursor : 0.0f;
      if (ok_rev) {
      rect(out, padX, cursor, 300.0f, w3H, mRevealWords ? 0xFF2F4C6E : kTrack);
      text(out, padX + 20.0f, cursor + (w3H - 16.0f * mFontScale) * 0.5f,
           16.0f * mFontScale, mRevealWords ? kAccent : kTextMain,
           mRevealWords ? std::string("逐词显示3D歌词  开")
                        : std::string("逐词显示3D歌词  关"));
      }
      cursor += w3H + 8.0f;
      if (ok_rev && cursor < mMineListBottom) {
        text(out, padX, cursor, 15.0f * mFontScale, kTextDim,
             "唱到哪个词才出现哪个词，位置不重排");
      }

      // 相邻字合并：两个字的时间戳挨得很近时一起放出
      cursor += 30.0f;
      const bool ok_mrg = (cursor >= mMineListTop && cursor + w3H <= mMineListBottom);
      mMineMergeY = ok_mrg ? cursor : 0.0f;
      if (ok_mrg) {
      rect(out, padX, cursor, 300.0f, w3H, mMergeChars ? 0xFF2F4C6E : kTrack);
      text(out, padX + 20.0f, cursor + (w3H - 16.0f * mFontScale) * 0.5f,
           16.0f * mFontScale, mMergeChars ? kAccent : kTextMain,
           mMergeChars ? std::string("相邻字合并  开")
                       : std::string("相邻字合并  关"));
      }
      cursor += w3H + 8.0f;
      if (ok_mrg && cursor < mMineListBottom) {
        text(out, padX, cursor, 15.0f * mFontScale, kTextDim,
             "两个字的时间太近就一起蹦出来，不再一个字一个字闪");
      }

      // 逐字弹出
      cursor += 30.0f;
      const bool ok_pop = (cursor >= mMineListTop && cursor + w3H <= mMineListBottom);
      mMinePopY = ok_pop ? cursor : 0.0f;
      if (ok_pop) {
      rect(out, padX, cursor, 300.0f, w3H, mWordPop ? 0xFF2F4C6E : kTrack);
      text(out, padX + 20.0f, cursor + (w3H - 16.0f * mFontScale) * 0.5f,
           16.0f * mFontScale, mWordPop ? kAccent : kTextMain,
           mWordPop ? std::string("弹出特效  开")
                    : std::string("弹出特效  关"));
      }
      cursor += w3H + 8.0f;
      if (ok_pop && cursor < mMineListBottom) {
        text(out, padX, cursor, 15.0f * mFontScale, kTextDim,
             "字出现时先放大再收回，有弹性");
      }

      // 逐字抖动
      cursor += 30.0f;
      const bool ok_wig = (cursor >= mMineListTop && cursor + w3H <= mMineListBottom);
      mMineWiggleY = ok_wig ? cursor : 0.0f;
      if (ok_wig) {
      rect(out, padX, cursor, 300.0f, w3H, mCharWiggle ? 0xFF2F4C6E : kTrack);
      text(out, padX + 20.0f, cursor + (w3H - 16.0f * mFontScale) * 0.5f,
           16.0f * mFontScale, mCharWiggle ? kAccent : kTextMain,
           mCharWiggle ? std::string("抖动  开") : std::string("抖动  关"));
      }
      cursor += w3H + 8.0f;
      if (ok_wig && cursor < mMineListBottom) {
        text(out, padX, cursor, 15.0f * mFontScale, kTextDim,
             "每个字小幅随机位移，看着更活");
      }

      // 打开 3D 设置卡片
      cursor += 30.0f;
      const bool ok3d = (cursor >= mMineListTop && cursor + w3H <= mMineListBottom);
      mMine3DBtnY = ok3d ? cursor : 0.0f;
      if (ok3d) {
        mMine3DBtnY = cursor;
      rect(out, padX, cursor, 300.0f, w3H, kRowActive);
      rect(out, padX, cursor, 300.0f, 2.0f, kAccent);
      text(out, padX + 20.0f, cursor + (w3H - 16.0f * mFontScale) * 0.5f,
           16.0f * mFontScale, kAccent, "3D歌词设置");
      text(out, padX + 262.0f, cursor + (w3H - 16.0f * mFontScale) * 0.5f,
           16.0f * mFontScale, kAccent, ">");
      }
      cursor += w3H + 8.0f;
      if (ok3d) {
        text(out, padX, cursor, 15.0f * mFontScale, kTextDim,
             "距离、高度、字号、穿墙、恢复默认");
      }
      // 记下整列内容总高：cursor 已经被减过 mMineScroll，加回来才是真实高度。
      mLastMineContentH = cursor + mMineScroll - mMineListTop + 46.0f;
      // 「我的」页滚动指示条。
      // 数据源是 mMineScroll / mMineMaxScroll —— 这两个量由左栏滚动驱动，
      // 所以滑块位置永远和实际内容对得上。
      // 注意它和列表页那条（mListScroll）不是一回事，两者不能共用：
      // 用错数据源就会出现「条在那儿，但滑不动也不动」的死条。
      // 左栏宽 540，右栏从 x+600 起，滑块贴左栏右缘画，不会压到右栏。
      if (mMineMaxScroll > 1.0f) {
        const float listH = std::max(80.0f, mMineListBottom - mMineListTop);
        const float trackX = std::min(x + 552.0f, x + w - 12.0f);
        const float trackW = 5.0f;
        float thumbH = listH * listH / (listH + mMineMaxScroll);
        if (thumbH < 36.0f) {
          thumbH = 36.0f;
        }
        if (thumbH > listH) {
          thumbH = listH;
        }
        const float travel = listH - thumbH;
        float ratio = mMineScroll / mMineMaxScroll;
        ratio = std::min(1.0f, std::max(0.0f, ratio));
        rect(out, trackX - 1.0f, mMineListTop + travel * ratio, trackW + 2.0f,
             thumbH, kAccent);
      }

      // ---- 右栏：三形态独立透明度 + 主题 ----
      // 三个形态分开设置，因为大小面板对透明度的接受度完全不同：
      // 小面板面积小、字少，可以压得很透；大面板有歌词，太透就读不清。
      const float rx = x + 600.0f;
      float rc = y + 84.0f;
      const char *alphaNames[3] = {"大面板", "中面板", "单行条"};
      const float alphaVals[3] = {mPanelAlpha, effMiniAlpha(), effBarAlpha()};
      // 滑块几何写入成员，触摸侧直接读，两边不再各写一份坐标。
      mAlphaSliderX = rx + 100.0f;
      mAlphaSliderW = 220.0f;
      mAlphaSliderH = 10.0f;
      for (int i = 0; i < 3; ++i) {
        const int pct = static_cast<int>(alphaVals[i] * 100.0f + 0.5f);
        const float rowY = rc + 12.0f;
        mAlphaRowY[i] = rowY;
        mAlphaSliderY = rowY;
        text(out, rx, rc + 7.0f, 16.0f * mFontScale, kTextMain,
             alphaNames[i]);
        // 轨道
        roundRect(out, mAlphaSliderX, rowY, mAlphaSliderW, mAlphaSliderH,
                  mAlphaSliderH * 0.5f, kTrack);
        // 已填充段：把 0.10~1.00 线性映射到 0~全长
        const float t = std::min(
            1.0f, std::max(0.0f, (alphaVals[i] - 0.10f) / 0.90f));
        const float fillW = mAlphaSliderW * t;
        if (fillW > 1.0f) {
          roundRect(out, mAlphaSliderX, rowY, fillW, mAlphaSliderH,
                    mAlphaSliderH * 0.5f, kAccent);
        }
        // 圆钮
        const float knobX = mAlphaSliderX + fillW;
        circleFill(out, knobX, rowY + mAlphaSliderH * 0.5f, 20.0f, kAccent);
        circleFill(out, knobX, rowY + mAlphaSliderH * 0.5f, 9.0f, 0xFF12151A);
        text(out, mAlphaSliderX + mAlphaSliderW + 20.0f, rc + 6.0f,
             17.0f * mFontScale, kAccent, std::to_string(pct) + "%");
        rc += 44.0f;
      }
      text(out, rx, rc + 2.0f, 14.0f * mFontScale, kTextDim,
           "按住滑块左右拖动，各自独立保存");
      rc = y + 320.0f;

      // 主题
      text(out, rx, rc, 16.0f * mFontScale, kTextDim, "界面主题");
      rc += 16.0f * mFontScale + 12.0f;
      const char *themeNames[3] = {"跟随时间", "浅色", "深色"};
      const float thH = std::max(48.0f, 17.0f * mFontScale + 24.0f);
      rect(out, rx, rc, 240.0f, thH, mThemeMode == 0 ? kRowActive : kTrack);
      rect(out, rx, rc, 240.0f, 2.0f, kAccent);
      text(out, rx + 28.0f, rc + (thH - 17.0f * mFontScale) * 0.5f,
           17.0f * mFontScale, kTextMain,
           std::string("主题  ") + themeNames[mThemeMode]);
      rc += thH + 10.0f;
      text(out, rx, rc, 14.0f * mFontScale, kTextDim,
           "点一下切换，自动记住选择");
    }
    // 页头只由前面的统一入口绘制一次。
    // 这里原本又画了一遍标题与副标题，坐标与前面完全相同，
    // 两次叠字会让笔画变粗发糊（截图上像重影）。
    // 这里原本又画了一遍右上角的头像与「登录」按钮，坐标与页头统一入口
    // 完全相同。第二遍用不透明底色把第一遍盖掉，再在中间写一个昵称首字符，
    // 账号 id 是数字时就显示成「二」。已整块删除，右上角只由页头画一次。
    // 切页动画：内容淡入 + 轻微横向滑入，缓出曲线，不是匀速。
  {
    const long long tNow = nowMs();
    long long start = mTabAnimStartMs;
    if (mRecTabAnimStartMs > start) {
      start = mRecTabAnimStartMs;
    }
    // 这里原本还有一套「整块内容从 alpha 0.2 淡入 + 横移 24px」的动画，
    // 与列表区的滑入叠加后，画面会先变暗再恢复，观感就是闪一下。
    // 切页动效统一交给列表区的滑入处理，此处只负责在动画结束后清状态。
    if (start > 0) {
      const float raw = static_cast<float>(tNow - start) / 220.0f;
      if (raw >= 1.0f) {
        mTabAnimStartMs = 0;
        mRecTabAnimStartMs = 0;
      }
    }
  }
  // 水波纹：按下后 320 毫秒内从触点向外扩散。宿主没有裁剪能力，
  // 所以半径上限取「触点到按钮四边的最短距离」，保证圆不溢出按钮。
  if (mRippleStartMs > 0) {
    const long long elapsed = nowMs() - mRippleStartMs;
    if (elapsed >= 0 && elapsed < 320 && mPressRectW > 1.0f &&
        mPressRectH > 1.0f) {
      const float t = static_cast<float>(elapsed) / 320.0f;
      const float inv = 1.0f - t;
      const float e = 1.0f - inv * inv;  // ease-out quad
      const float left = mRippleX - mPressRectX;
      const float right = mPressRectX + mPressRectW - mRippleX;
      const float top = mRippleY - mPressRectY;
      const float bottom = mPressRectY + mPressRectH - mRippleY;
      const float limit =
          std::min(std::min(left, right), std::min(top, bottom));
      const float radius = std::max(2.0f, limit * e);
      const std::uint32_t alpha = static_cast<std::uint32_t>(0x60 * inv);
      circleFill(out, mRippleX, mRippleY, radius * 2.0f,
                 (alpha << 24) | 0xFFFFFFu);
    } else if (elapsed >= 320) {
      mRippleStartMs = 0;
    }
  }
  // ---- 悬浮字幕：画在面板之外，位置固定在屏幕下方 ----
  // 它是 2D HUD 图元，坐标就是屏幕像素，本身不会随玩家视角旋转；
  // 位置也不跟手指、不跟面板形态变化，生成后就是定在那里的。
  // 把当前歌词行送给「世界内 3D 绘制」模块。它在游戏世界的三维空间里画，
  // 和这里的屏幕图元是两套东西：这里只负责送文字，失败也不影响屏幕版。
  // 「悬浮字幕」开关同时控制世界内 3D 歌词。
  // 之前这里的调用无条件执行，开关关掉了 3D 歌词照样在画。
  // 真正开始播放过才允许显示 3D 歌词。
  // 启动时从状态恢复出 mLyrics，紧接着播放位置还是 0 被清空，
  // 表现为「歌词闪一下就没」，很丑。
  if (mPlaying && !mPaused) {
    mLyricArmed = true;
  }
  if (mShowFloatingLyric && mHasTrack && mLyricArmed &&
      !mLyrics.empty()) {
    // 3D 歌词「选哪一句」必须用自己的延迟算，不能复用面板的 mCurrentLyric。
    //
    // 原来 wi 直接取 mCurrentLyric（由面板延迟 mLyricDelay 决定），
    // 而 mWorldLyricDelayMs 只是被塞进 setWorldPlayPos 影响逐字高亮进度。
    // 结果：3D 延迟拖到 ±500ms，整句切换一点不动，只有逐字高亮在变 ——
    // 玩家看到的就是「这个滑块没有用」。
    //
    // 现在 wi 由 mWorldLyricDelayMs 单独求出，后面的 text / lineStart /
    // lineEnd / charStarts 全部跟着这份走，逐字进度又用同一个延迟值，
    // 整句与逐字就一致了。
    std::size_t wi = 0;
    {
      const long long pos3dMs =
          mPositionMs - static_cast<long long>(mWorldLyricDelayMs);
      for (std::size_t k = 0; k < mLyrics.size(); ++k) {
        if (mLyrics[k].timeMs <= pos3dMs) {
          wi = k;
        } else {
          break;
        }
      }
    }
    const long long lineStart = mLyrics[wi].timeMs;
    const long long lineEnd = (wi + 1 < mLyrics.size()) ? mLyrics[wi + 1].timeMs
                                                        : (lineStart + 6000);
    // 带时间信息：世界内歌词据此做卡拉 OK 逐字高亮
    musicmod::setWorldTextTimed(mLyrics[wi].text, lineStart, lineEnd);
    // 逐字时间一起送过去：增强型 LRC 才有，没有就送空，
    // 3D 那边会自动退回按字数均分。
    musicmod::setWorldCharStarts(mLyrics[wi].charStarts);
    // 再叠加一个 3D 专用偏移：玩家常觉得字比声音慢半拍，
    // 这里可以单独把 3D 提前，不影响面板里别的时间显示。
    // 不能直接用 mPositionMs：它每约 166ms 才从引擎同步一次，
    // 逐字判定会以这个为基准跳格，字就明显落后于声音。
    // 用「上次同步值 + 同步后经过的时间」外推，两次同步之间也是连续的，
    // 每次同步再用真实值校正回来。暂停时不能外推，否则暂停了字还在往前跑。
    // 提前量：音频从解码位置到真正出声还有一段链路延迟
    //（播放缓冲 + 系统混音），这段时间里画面已经该动了。
    // 60ms 是保守估计，够补掉「慢半拍」又不至于明显超前。
    constexpr long long kLeadMs = 60;
    // 目标位置：引擎同步值 + 外推（窗口 300ms，防止刷新被卡住时越跑越偏）。
    const long long nowPos = nowMs();
    long long targetPos = mPositionMs + kLeadMs;
    if (!mPaused && mPosSyncedAtMs > 0) {
      const long long since = nowPos - mPosSyncedAtMs;
      if (since > 0 && since < 300) {
        targetPos += since;
      }
    }
    // 平滑：不能每帧直接用 targetPos。
    // 同步点硬赋值会让位置来回跳几十毫秒，逐词出现就会忽快忽慢。
    // 这里以上一帧的推算值为基准按 1x 前进，再向 targetPos 收敛四分之一，
    // 误差在几百毫秒内吸收掉；跳得太远（seek/切歌）才直接对齐。
    const long long posDiff = targetPos - mSmoothPlayPos;
    if (mSmoothAtMs == 0 || posDiff > 200 || posDiff < -200) {
      mSmoothPlayPos = targetPos;
    } else {
      const long long adv = nowPos - mSmoothAtMs;
      long long predicted = mSmoothPlayPos + (mPaused ? 0 : adv);
      predicted += (targetPos - predicted) / 4;
      mSmoothPlayPos = predicted;
    }
    mSmoothAtMs = nowPos;
    musicmod::setWorldPlayPos(mSmoothPlayPos - mLyricDelay.load() -
                              static_cast<long long>(mWorldLyricDelayMs));
  } else {
    // 空字符串 = 让世界里的歌词面板播完消失动画后清空
    musicmod::setWorldTextTimed("", 0, 0);
  }
  // 屏幕版悬浮歌词已移除：歌词只在世界内以 3D 形式显示。
  // 加载界面、主菜单里也不会再出现那条黑底小字。

  // 记住面板命令的结尾位置：开了「仅暂停页显示」时，
  // 非暂停状态下要把这部分命令全丢掉（不是画透明——透明照样会误点）。
  const std::size_t kLyricMark = out.size();

  // 暂停页左下角的「沉浸播放」入口。
  // 原版暂停菜单按钮是深色半透明底 + 上沿高光 + 白字、小圆角，
  // 这里照同样样式画一个，视觉上并进原版那一列；
  // 但它只在 tick 停下来（游戏暂停）时才画，平时既看不见也点不到。
  // 按钮只在「仅暂停页模式」下出现，用来显隐面板。
  // 画在左下角、尺寸收小，不挡原版按钮。
  // 「仅暂停页显示」已移除，暂停页入口按钮不再出现（面板常驻）。
  mPauseBtnShown = false;
  if (mPauseBtnShown) {
    mPauseBtnW = 208.0f;
    mPauseBtnH = 56.0f;
    mPauseBtnX = 28.0f;
    mPauseBtnY = mScreenH - 28.0f - mPauseBtnH;
    roundRect(out, mPauseBtnX, mPauseBtnY, mPauseBtnW, mPauseBtnH, 4.0f,
              0xC4141414);
    rect(out, mPauseBtnX + 1.0f, mPauseBtnY + 1.0f, mPauseBtnW - 2.0f, 1.0f,
         0x33FFFFFF);
    rect(out, mPauseBtnX + 1.0f, mPauseBtnY + 1.0f, 1.0f, mPauseBtnH - 2.0f,
         0x22FFFFFF);
    const float btw = estimateTextWidth("沉浸播放", 20.0f * mFontScale);
    text(out, mPauseBtnX + (mPauseBtnW - btw) * 0.5f,
         mPauseBtnY + (mPauseBtnH - 20.0f * mFontScale) * 0.5f,
         20.0f * mFontScale, 0xFFFFFFFF, "沉浸播放");
  } else {
    mPauseBtnW = 0.0f;
    mPauseBtnH = 0.0f;
  }

  // ---- 屏幕悬浮歌词（2D）：无底板、居中、可拖动 ----
  // 上一句的消失动画：620ms 内逐字向外炸开并淡出。
  // 这一层是屏幕图元，做不到 3D 那样按像素炸，所以退化到「逐字炸」，
  // 但时间曲线、位移倍率、收缩比例都和 3D 端保持一致（e=t²、1.6 倍字号、
  // 尺寸收到 15%），看起来是同一个动效。
  if (mFloatLyric && !mFloatPrevText.empty()) {
    const long long pdt = nowMs() - mFloatPrevMs;
    if (pdt >= 0 && pdt < 620) {
      const float pe = static_cast<float>(pdt) / 620.0f;
      const float pdie = pe * pe;
      const float pfs = 26.0f * mFontScale;
      const float pcx = (mFloatX < 0.0f) ? (mScreenW * 0.5f) : mFloatX;
      const float pcy = (mFloatY < 0.0f) ? (mScreenH * 0.14f) : mFloatY;
      const float ptotal = estimateTextWidth(mFloatPrevText, pfs);
      float ppen = pcx - ptotal * 0.5f;
      const float palpha = std::max(0.0f, 1.0f - pe) * 255.0f;
      const std::uint32_t pcol =
          (static_cast<std::uint32_t>(palpha) << 24) | 0xFFFFFFu;
      const float pscale = 1.0f - 0.85f * pdie;
      for (std::size_t i = 0; i < mFloatPrevText.size();) {
        const unsigned char cc = static_cast<unsigned char>(mFloatPrevText[i]);
        std::size_t st = 1;
        if ((cc & 0xE0) == 0xC0) {
          st = 2;
        } else if ((cc & 0xF0) == 0xE0) {
          st = 3;
        } else if ((cc & 0xF8) == 0xF0) {
          st = 4;
        }
        const float cw = (cc < 0x80) ? pfs * 0.80f : pfs * 1.05f;
        // 用字符下标做种子：同一个字每帧方向固定，才是「炸开」不是「乱跳」。
        std::uint32_t hh = static_cast<std::uint32_t>(i) * 2654435761u;
        hh ^= hh >> 13;
        hh *= 0x5bd1e995u;
        hh ^= hh >> 15;
        const float hx =
            (static_cast<float>(hh & 0xFFu) / 255.0f - 0.5f) * 2.0f;
        const float hy =
            (static_cast<float>((hh >> 8) & 0xFFu) / 255.0f - 0.5f) * 2.0f;
        const float dx = hx * pfs * 1.6f * pdie;
        const float dy = hy * pfs * 1.6f * pdie;
        const std::string one = mFloatPrevText.substr(i, st);
        text(out, ppen + dx, pcy - pfs * 0.5f + dy, pfs * pscale, pcol, one);
        ppen += cw;
        i += st;
      }
    } else {
      mFloatPrevText.clear();
    }
  }
  // 居中而不是左对齐：句子长的时候向两边同时生长，不会只往右跑。
  if (mFloatLyric && mHasTrack && !mLyrics.empty()) {
    const std::size_t fi2 = std::min(mCurrentLyric, mLyrics.size() - 1);
    const std::string ftext2 = mLyrics[fi2].text;
    if (!ftext2.empty()) {
      if (ftext2 != mFloatShown) {
        // 换句：先把上一句交给消失动画，再接受新句。
        if (!mFloatShown.empty()) {
          mFloatPrevText = mFloatShown;
          mFloatPrevMs = nowMs();
        }
        mFloatShown = ftext2;
        mFloatShowMs = nowMs();
      }
      const long long age = nowMs() - mFloatShowMs;
      const float fs = 26.0f * mFontScale;
      const float tw = estimateTextWidth(ftext2, fs);
      const float cx = (mFloatX < 0.0f) ? (mScreenW * 0.5f) : mFloatX;
      const float cy = (mFloatY < 0.0f) ? (mScreenH * 0.14f) : mFloatY;
      float appear = 1.0f;
      if (age < 420) {
        const float t = static_cast<float>(age < 0 ? 0 : age) / 420.0f;
        appear = t * t * (3.0f - 2.0f * t);  // smoothstep
      }
      // 原来是 0.78 + 0.22*sin(周期 2.6 秒)：白字在 56%~100% 之间来回摆，
      // 每秒摆近 0.4 次，眼睛看到的是「闪」而不是「明灭」。
      // 现在幅度收到 0.06、周期放到 4.2 秒，成了缓慢的呼吸。
      const float pulse =
          0.94f + 0.06f *
                      std::sin(static_cast<float>(nowMs() % 4200) / 4200.0f *
                               6.2831853f);
      const float fade = appear * pulse;
      const std::uint32_t col =
          (static_cast<std::uint32_t>(fade * 255.0f) << 24) | 0xFFFFFFu;
      // 出现动画原来从 0.86 倍放大到 1.0，字符会明显「弹」一下；
      // 收到 0.95 倍，只留一点生长感。
      const float k = 0.95f + 0.05f * appear;
      const float useFs = fs * k;
      const float drawX = cx - tw * k * 0.5f;
      const float drawY = cy - useFs * 0.5f;
      // 只给一圈暗边，不做底板：任何背景上都读得清，又不挡画面
      const std::uint32_t edge =
          (static_cast<std::uint32_t>(fade * 150.0f) << 24) | 0x000000u;
      text(out, drawX - 1.7f, drawY, useFs, edge, ftext2);
      text(out, drawX + 1.7f, drawY, useFs, edge, ftext2);
      text(out, drawX, drawY - 1.7f, useFs, edge, ftext2);
      text(out, drawX, drawY + 1.7f, useFs, edge, ftext2);
      text(out, drawX, drawY, useFs, col, ftext2);
    }
  } else if (!mFloatLyric) {
    mFloatShown.clear();
    mFloatPrevText.clear();
  }

  // 退出登录确认框：整屏压暗 + 居中卡片 + 取消/退出两个按钮。
  // 画在所有内容之后，保证盖在最上层。
  if (mLogoutConfirm) {
    rect(out, 0.0f, 0.0f, mScreenW, mScreenH, 0xB0000000);
    const float cw = std::min(mScreenW * 0.62f, 760.0f);
    const float ch = 250.0f;
    const float cx0 = (mScreenW - cw) * 0.5f;
    const float cy0 = (mScreenH - ch) * 0.5f;
    roundRect(out, cx0, cy0, cw, ch, 18.0f, 0xF21D2026);
    rect(out, cx0 + 18.0f, cy0 + 1.0f, cw - 36.0f, 1.0f, 0x33FFFFFF);
    text(out, cx0 + 40.0f, cy0 + 36.0f, 24.0f * mFontScale, kTextMain,
         "退出登录");
    text(out, cx0 + 40.0f, cy0 + 86.0f, 17.0f * mFontScale, kTextDim,
         "退出后需要重新扫码登录，听歌记录不会删除。");
    const float btnW = (cw - 132.0f) * 0.5f;
    const float btnY = cy0 + ch - 96.0f;
    roundRect(out, cx0 + 44.0f, btnY, btnW, 58.0f, 10.0f, kTrack);
    text(out, cx0 + 44.0f + (btnW - 34.0f) * 0.5f, btnY + 18.0f,
         18.0f * mFontScale, kTextMain, "取消");
    roundRect(out, cx0 + 88.0f + btnW, btnY, btnW, 58.0f, 10.0f, 0xFF7A2E2E);
    text(out, cx0 + 88.0f + btnW + (btnW - 68.0f) * 0.5f, btnY + 18.0f,
         18.0f * mFontScale, 0xFFFFE2E2, "确认退出");
  }

  // ── 3D 歌词设置卡片 ──
  // 全部直接改内存里的值：立刻推给世界渲染、松手立刻落盘。
  // 不走模组菜单，因为宿主没有写回配置当前值的接口，
  // 而且它回放旧值会把这里改掉的值再冲回去（「恢复默认点了没用」的根源）。
  if (m3DSettingsOpen) {
    rect(out, 0.0f, 0.0f, mScreenW, mScreenH, 0xC0000000);
    const float c3w = std::min(mScreenW * 0.72f, 900.0f);
    const float c3h = 784.0f;
    m3DCardX = (mScreenW - c3w) * 0.5f;
    m3DCardY = (mScreenH - c3h) * 0.5f;
    m3DCardW = c3w;
    m3DCardH = c3h;
    const float px3 = m3DCardX;
    const float py3 = m3DCardY;
    roundRect(out, px3, py3, c3w, c3h, 18.0f, 0xF21D2026);
    rect(out, px3 + 18.0f, py3 + 1.0f, c3w - 36.0f, 1.0f, 0x33FFFFFF);
    text(out, px3 + 40.0f, py3 + 28.0f, 24.0f * mFontScale, kTextMain,
         "3D 歌词设置");
    text(out, px3 + 40.0f, py3 + 62.0f, 15.0f * mFontScale, kTextDim,
         "拖动滑块立刻生效，松手自动保存");

    struct Row3 {
      const char *name;
      float v;
      float lo;
      float hi;
      int dec;
    };
    const Row3 rows3[5] = {
        {"距离", mWorldDist, 1.0f, 10.0f, 2},
        // 「高度」的实际语义：字在【准星避让线之上】再抬高多少格。
        // 原来写 -0.5~1.5，但负值会被避让线整段夹掉，滑到负半段毫无变化，
        // 玩家自然看不懂这个滑块是干什么的。改成 0~1.5，全程有效。
        {"离准星高度", mWorldLift, 0.0f, 1.5f, 2},
        {"字号", mWorldPxSize, 0.0020f, 0.0300f, 4},
        // dec 传 -1 表示按百分比显示
        {"自适应强度", mWorldAdaptiveStrength, 0.0f, 1.0f, -1},
        // dec 传 -2 表示按毫秒显示
        {"3D歌词延迟", mWorldLyricDelayMs, -500.0f, 500.0f, -2},
    };
    m3DSliderX = px3 + 240.0f;
    m3DSliderW = std::max(160.0f, c3w - 400.0f);
    m3DSliderH = 10.0f;
    float ry3 = py3 + 116.0f;
    for (int i = 0; i < 5; ++i) {
      m3DRowY[i] = ry3;
      text(out, px3 + 44.0f, ry3 - 5.0f, 17.0f * mFontScale, kTextMain,
           rows3[i].name);
      roundRect(out, m3DSliderX, ry3, m3DSliderW, m3DSliderH,
                m3DSliderH * 0.5f, kTrack);
      const float span3 = rows3[i].hi - rows3[i].lo;
      const float t3 =
          std::min(1.0f, std::max(0.0f, (rows3[i].v - rows3[i].lo) / span3));
      const float fill3 = m3DSliderW * t3;
      if (fill3 > 1.0f) {
        roundRect(out, m3DSliderX, ry3, fill3, m3DSliderH,
                  m3DSliderH * 0.5f, kAccent);
      }
      const float kx3 = m3DSliderX + fill3;
      circleFill(out, kx3, ry3 + m3DSliderH * 0.5f, 18.0f, kAccent);
      circleFill(out, kx3, ry3 + m3DSliderH * 0.5f, 8.0f, 0xFF12151A);
      char vb3[32];
      if (rows3[i].dec == -2) {
        std::snprintf(vb3, sizeof(vb3), "%+.0fms",
                      static_cast<double>(rows3[i].v));
      } else if (rows3[i].dec < 0) {
        std::snprintf(vb3, sizeof(vb3), "%.0f%%",
                      static_cast<double>(rows3[i].v) * 100.0);
      } else {
        std::snprintf(vb3, sizeof(vb3), "%.*f", rows3[i].dec,
                      static_cast<double>(rows3[i].v));
      }
      text(out, m3DSliderX + m3DSliderW + 18.0f, ry3 - 6.0f,
           16.0f * mFontScale, kAccent, vb3);
      ry3 += 62.0f;
    }

    m3DWallY = py3 + 566.0f;
    rect(out, px3 + 40.0f, m3DWallY, 300.0f, 48.0f,
         mWorldThroughWall ? 0xFF2F4C6E : kTrack);
    text(out, px3 + 60.0f, m3DWallY + 13.0f, 16.0f * mFontScale,
         mWorldThroughWall ? kAccent : kTextMain,
         mWorldThroughWall ? std::string("穿墙可见  开")
                           : std::string("穿墙可见  关"));
    // 方向锁定开关（默认关）。与「穿墙可见」并排。
    // 复用已废弃的 m3DRingY 作为本按钮的 Y 坐标（范围圈 UI 在 4.2.0 已删除）。
    m3DRingY = m3DWallY;
    rect(out, px3 + 356.0f, m3DRingY, 300.0f, 48.0f,
         mWorldFaceLock ? 0xFF2F4C6E : kTrack);
    text(out, px3 + 376.0f, m3DRingY + 13.0f, 16.0f * mFontScale,
         mWorldFaceLock ? kAccent : kTextMain,
         mWorldFaceLock ? std::string("方向锁定  开")
                        : std::string("方向锁定  关"));
    m3DResetY = py3 + 624.0f;
    rect(out, px3 + 40.0f, m3DResetY, 300.0f, 48.0f, 0xFF3A2E18);
    rect(out, px3 + 40.0f, m3DResetY, 300.0f, 2.0f, 0xFFFFC46B);
    text(out, px3 + 60.0f, m3DResetY + 13.0f, 16.0f * mFontScale,
         0xFFFFC46B, "恢复默认");

    m3DCloseY = py3 + 684.0f;
    rect(out, px3 + 40.0f, m3DCloseY, 300.0f, 48.0f, kRowActive);
    text(out, px3 + 60.0f, m3DCloseY + 13.0f, 16.0f * mFontScale,
         kTextMain, "关闭");
  }

  // 头像放大层：画在所有内容之上。
  // 动画在绘制侧按时间推进（180ms），不用每帧累加，避免掉帧时变形。
  {
    const long long avatarNow = nowMs();
    if (mAvatarZoomOn || mAvatarZoomT > 0.001f) {
      float t = static_cast<float>(avatarNow - mAvatarZoomAtMs) / 180.0f;
      t = std::min(1.0f, std::max(0.0f, t));
      const float goal = mAvatarZoomOn ? 1.0f : 0.0f;
      mAvatarZoomT = mAvatarZoomFrom + (goal - mAvatarZoomFrom) * t;
      if (t >= 1.0f) {
        mAvatarZoomT = goal;
      }
      mDirty = true;
    }
    if (mAvatarZoomT > 0.001f) {
      const float ease =
          mAvatarZoomT * mAvatarZoomT * (3.0f - 2.0f * mAvatarZoomT);
      const float px = mPanelX;
      const float py = mPanelY;
      const float pw = mPanelW;
      const float ph = mPanelH;
      const float maxS = std::min(pw, ph) * 0.62f;
      const float sz = 40.0f + (maxS - 40.0f) * ease;
      const float cx = px + pw * 0.5f;
      const float cy = py + ph * 0.5f;
      const std::uint32_t veil =
          (static_cast<std::uint32_t>(170.0f * ease) << 24) | 0x00101418u;
      roundRect(out, px, py, pw, ph, 20.0f, veil);
      circleFill(out, cx, cy, sz * 0.5f + 8.0f, kAccent);
      circleFill(out, cx, cy, sz * 0.5f + 4.0f, 0xFF3C5170);
      if (mAvatarReady) {
        image(out, cx - sz * 0.5f, cy - sz * 0.5f, sz, sz,
              avatarId().c_str());
      } else {
        circleFill(out, cx, cy - sz * 0.18f, sz * 0.16f, 0xFFDCE6F2);
        roundRect(out, cx - sz * 0.22f, cy + sz * 0.04f, sz * 0.44f,
                  sz * 0.24f, sz * 0.12f, 0xFFDCE6F2);
      }
    }
  }
  // 版本水印：只在「我的」页底部，用于核对真机加载的是哪一份 .so。
  // 编译期常量 __DATE__ / __TIME__ 每版唯一，热替换不生效时这一行不会变。
  if (mTab == Tab::Mine && mTargetW > 0.0f && mMusicSource == "local") {
    // 本地源下把当前目录显示出来，玩家改完能立刻确认改的是哪条路径。
    const std::string shown =
        mLocalDir.empty()
            ? std::string("本地目录：未设置（到搜索框输入路径后点确定）")
            : ("本地目录：" + mLocalDir);
    text(out, mTargetX + 24.0f, mTargetY + mTargetH - 30.0f,
         12.0f * mFontScale, kTextDim, shown);
  }
  if (mTab == Tab::Mine && mTargetW > 0.0f) {
    const std::string stamp =
        std::string("v2.09  ") + __DATE__ + " " + __TIME__;
    text(out, mTargetX + 24.0f, mTargetY + mTargetH - 12.0f,
         11.0f * mFontScale, kTextDim, stamp);
  }
  // ===== 收藏夹选择弹层 =====
  if (mFavPickOpen && mMode == Mode::Expanded) {
    const FavPickGeom g =
        favPickGeom(x, y, w, h, static_cast<int>(mFavPlaylists.size()));
    const std::string curName = favTargetNameOf(mMusicSource);
    roundRect(out, x, y, w, h, 0.0f, 0xCC000000);
    roundRect(out, g.px, g.py, g.pw, g.ph, 24.0f, 0xFF20242A);
    text(out, g.px + 24.0f, g.py + 18.0f, 20.0f * mFontScale, kTextMain,
         "选择收藏到哪个歌单");
    text(out, g.px + 24.0f, g.py + 52.0f, 14.0f * mFontScale, kTextDim,
         curName.empty() ? std::string("当前：自动（我喜欢）")
                         : std::string("当前：") + curName);
    if (g.cnt == 0) {
      text(out, g.px + 24.0f, g.py + g.headH + 8.0f, 16.0f * mFontScale,
           kTextDim, "还没拿到歌单，请先登录并刷新一次");
    }
    for (int i = 0; i < g.cnt; ++i) {
      const float ry = g.rowTop(i);
      const PlaylistInfo &pl = mFavPlaylists[static_cast<std::size_t>(i)];
      const bool cur = (pl.id == favTargetIdOf(mMusicSource));
      if (cur) {
        roundRect(out, g.px + 12.0f, ry, g.pw - 24.0f, g.rowH - 6.0f, 16.0f,
                  0xFF2F4F57);
      }
      marqueeFit(out, g.px + 28.0f, ry + 8.0f, 17.0f * mFontScale,
                 g.pw - 150.0f, pl.name, kTextMain, nowMs() + i * 120);
      char cntBuf[32];
      std::snprintf(cntBuf, sizeof(cntBuf), "%d 首", pl.count);
      text(out, g.px + g.pw - 96.0f, ry + 10.0f, 15.0f * mFontScale, kTextDim,
           cntBuf);
      if (cur) {
        text(out, g.px + g.pw - 46.0f, ry + 10.0f, 15.0f * mFontScale, kAccent,
             "当前");
      }
    }
    // 取消：必须给玩家一条明确退路，别指望「点空白」这种隐形操作。
    roundRect(out, g.closeX, g.closeY, g.closeW, g.closeH, 22.0f, 0xFF313539);
    text(out, g.closeX + 58.0f, g.closeY + 12.0f, 16.0f * mFontScale,
         kTextMain, "取消");
  }
  auto submitFn = reinterpret_cast<SubmitDrawFn>(mSubmitDraw);
  if (mLoginPage) {
    __android_log_print(ANDROID_LOG_INFO, kTag, "登录页命令=%zu", out.size());
  }
  // 同上：先解锁再提交，避免宿主回调时死锁。
  lock.unlock();
  mStage.store(7);
  const auto submitStart = std::chrono::steady_clock::now();
  {
    static int submitLogCount = 0;
    if (submitLogCount < 6) {
      ++submitLogCount;
      __android_log_print(ANDROID_LOG_INFO, kTag, "提交命令=%zu 面板=%.0f,%.0f %.0fx%.0f 形态=%d", out.size(), mPanelX, mPanelY, mPanelW, mPanelH, static_cast<int>(mMode));
    }
  }
  submitFn(kModuleId, std::span<const Cmd>(out.data(), out.size()));
  mStage.store(8);
  const auto submitCost = std::chrono::duration_cast<std::chrono::milliseconds>(
                              std::chrono::steady_clock::now() - submitStart).count();
  mSubmitCostMs = submitCost;
  if (submitCost > 50) {
    __android_log_print(ANDROID_LOG_WARN, kTag, "提交耗时 %lld 毫秒 命令=%zu",
                        static_cast<long long>(submitCost), out.size());
  }
  return true;
}

void HudUi::refresh(bool syncEngine) {
  bool needSubmit = false;
  mStage.store(1);
  if (syncEngine) {
    resolveSurface();
  }
  mStage.store(2);
  {
    mStage.store(3);
    std::lock_guard<std::mutex> lock(mMutex);
    if (!mInstalled) {
      return;
    }
    if (mEngine != nullptr) {
      if (!mManualList) {
        mTrackCount = mEngine->trackCount();
        mCurrentIndex = mEngine->currentIndex();
        // 只在队列版本号变化时重建标题缓存。
        // 原来这里每帧对整条队列逐首构造两个 std::string 做比对：
        // 300 首就是一帧 600 次堆分配，而且整段在 UI 锁里跑，
        // submit() 抢不到锁就卡住——这就是「游戏 100 帧、UI 卡一会好一会」。
        const unsigned long long qVer = mEngine->queueVersion();
        const bool listChanged = (mTrackCount != mTrackTitles.size()) ||
                                 (qVer != mQueueVersionSeen);
        if (listChanged) {
          mQueueVersionSeen = qVer;
          mTrackTitles.clear();
          mTrackArtists.clear();
          mListScroll = 0.0f;
          for (std::size_t i = 0; i < mTrackCount; ++i) {
            const Track *t = mEngine->trackAt(i);
            mTrackTitles.push_back(t ? t->title : std::string());
            mTrackArtists.push_back(t ? t->artist : std::string());
          }
          mDirty = true;
        }
      } else {
        // 队列视图打开期间定期同步。
        // 原来只在「打开的那一瞬间」同步一次，之后自动切歌、插播、
        // 换标签页都不会更新，表现就是「不同页面看到的播放列表不一样」。
        if (mQueueView == 1) {
          const long long nowQ = nowMs();
          if (mQueueSyncAtMs == 0 || nowQ - mQueueSyncAtMs > 600) {
            mQueueSyncAtMs = nowQ;
            mQueueSyncRequest.store(1);
          }
        }
        // 列表由菜单缓存提供：只按曲目 id 找当前播放项，不用队列下标覆盖。
        mCurrentIndex = static_cast<std::size_t>(-1);
        const Track *cur = mEngine->currentTrack();
        if (mQueueView == 1) {
          // 队列视图的数据源是 mQueueTracks，行数也必须用它。
          // 原来这里统一用 mTrackIds（浏览列表的 id），队列里的歌一个都
          // 匹配不上，mCurrentIndex 恒为 -1，表现就是「播放队列里正在
          // 播放的那一行没有高亮」；同时行数被设成浏览列表长度，
          // 队列比浏览列表长时，超出部分滚不出来。
          mTrackCount = mQueueTracks.size();
          if (cur != nullptr && !cur->id.empty()) {
            for (std::size_t i = 0; i < mQueueTracks.size(); ++i) {
              if (mQueueTracks[i].id == cur->id) {
                mCurrentIndex = i;
                break;
              }
            }
          }
        } else {
          mTrackCount = mTrackIds.size();
          if (cur != nullptr && !cur->id.empty()) {
            for (std::size_t i = 0; i < mTrackIds.size(); ++i) {
              if (mTrackIds[i] == cur->id) {
                mCurrentIndex = i;
                break;
              }
            }
          }
        }
      }
      // 曲目身份必须每拍都校验：切歌后如果等 syncEngine（约 500ms）
      // 才更新标题，面板会短暂显示上一首的歌名，看起来像串台。
      {
        const Track *cur = mEngine->currentTrack();
        const bool hasNow = cur != nullptr;
        if (hasNow != mHasTrack) {
          mHasTrack = hasNow;
          mDirty = true;
        }
        // 有过歌就正式激活 HUD，之后迷你条才开始吃触摸。
        if (hasNow) {
          mHudArmed = true;
        }
        if (cur != nullptr &&
            (mTitle != cur->title || mArtist != cur->artist)) {
          mTitle = cur->title;
          mArtist = cur->artist;
          mDirty = true;
        }
        // 收藏状态跟着当前曲目走。曲目一换就先把标记清掉，
        // 等 main 查询结果回来再点亮，避免旧状态套到新歌上。
        if (cur != nullptr && mFavoriteTrackId != cur->id) {
          mFavoriteTrackId = cur->id;
          mTrackFavorited = false;
          mDirty = true;
          // 记一个待查询标记，由 main 在下一拍发起查询。
          mFavoriteQueryPending.store(true);
        }
      }
      if (syncEngine) {
        const Track *cur = mEngine->currentTrack();
        if (cur != nullptr && mDisplayedId != cur->id) {
          mDisplayedId = cur->id;
          mTrackAnimStartMs = nowMs();
          mPositionMs = 0;
          mPlayableMs = 0;
          mDurationMs = cur->durationMs > 0 ? cur->durationMs : 0;
        }
        // 拖动进度时以手指位置为准，不要被播放器回读覆盖。
        const long long newPos = mEngine->positionMs();
        const long long newDur = mEngine->durationMs();
        const long long fullDur = (cur != nullptr && cur->durationMs > 0)
                                      ? cur->durationMs
                                      : newDur;
        const long long playable =
            (newDur > 0 && (fullDur <= 0 || newDur < fullDur)) ? newDur
                                                               : fullDur;
        const bool newPaused = mEngine->paused();
        // 播放位置必须按毫秒跟随：歌词扫色依赖它做连续插值。
        // 之前只按整秒更新，歌词看起来就是一秒跳一格。
        if (mDrag != Drag::Progress && newPos != mPositionMs) {
          mPositionMs = newPos;
          mPosSyncedAtMs = nowMs();
          mDirty = true;
        }
        if (fullDur != mDurationMs || playable != mPlayableMs) {
          mDurationMs = fullDur;
          mPlayableMs = playable;
          mDirty = true;
        }
        if (newPaused != mPaused) {
          mPaused = newPaused;
          mDirty = true;
        }
        // 播完后引擎 playing=false 且 paused=false，必须同步 playing，
        // 否则按钮会停在暂停图标上不回来。
        const bool newPlaying = mEngine->playing();
        if (newPlaying != mPlaying) {
          mPlaying = newPlaying;
          mDirty = true;
        }
        if (!mLyrics.empty()) {
          const long long lyricPos = mPositionMs - mLyricDelay.load();
          std::size_t index = mCurrentLyric;
          if (index >= mLyrics.size()) {
            index = mLyrics.size() - 1;
          }
          while (index + 1 < mLyrics.size() &&
                 lyricPos >= mLyrics[index + 1].timeMs) {
            ++index;
          }
          while (index > 0 && lyricPos < mLyrics[index].timeMs) {
            --index;
          }
          if (index != mCurrentLyric) {
            mCurrentLyric = index;
            mLyricSwitchMs = nowMs();
            mDirty = true;
          }
        }
      }
    }
    const long long rotNow = nowMs();
    if (!mPaused && mPlaying && mHasTrack) {
      mCoverRotationMs += std::max(0LL, rotNow - mLastCoverTickMs);
    }
    mLastCoverTickMs = rotNow;
    updateAnim(rotNow);
    // 标题超出显示宽度时按 260 毫秒的节奏重绘一次，跑马灯才会动。
    if (mHasTrack) {
      // 单行迷你条的歌名可用宽度与中窗口不同，按形态分别估算，
      // 否则长歌名在迷你条上不会触发滚动刷新。
      const bool bar = (mMode == Mode::Bar);
      const bool mini = (mMode == Mode::Mini);
      // 单行条标题可用宽必须与绘制侧完全一致，否则会出现
      // 「绘制认为该滚动、刷新判定认为不用滚动」，结果画面根本不重建，
      // 表现为长歌名一动不动地卡在开头。
      //
      // 绘制侧（Bar 分支）的实际算式：
      //   expandX = w - 12 - 40
      //   heartX  = expandX - 3 - 40
      //   nextX   = heartX  - 3 - 40
      //   playX   = nextX   - 3 - 46
      //   prevX   = playX   - 3 - 40        → w - 230
      //   titleW  = prevX - 12 - 10         → w - 252
      // 所以这里是 mPanelW - 252，别再改回 285。
      const float titleSize = (bar ? 19.0f : (mini ? 27.0f : 30.0f)) * mFontScale;
      const float avail = bar ? (mPanelW - 252.0f)
                              : (mini ? (mPanelW - 78.0f) : (mPanelW - 500.0f));
      // 单行条一律高频刷新：估算宽度不可靠，宁可按 60fps 重画，
      // 也不要出现"该滚但不刷新"的静止画面。单行条命令数很少，开销可接受。
      const bool barForce = bar && !mTitle.empty();
      const float guard = bar ? 1.15f : 1.15f;
      const bool overflow = barForce ||
                            estimateTextWidth(mTitle, titleSize) * guard > avail;
      mTitleScrolling.store(overflow);
      if (overflow) {
        // 像素级滚动需要每拍重绘，不能按字符节拍跳。
        mDirty = true;
      }
    }
    // 按下遮罩期间保持刷新，让「变暗」持续到 140 毫秒结束。
    if (nowMs() < mPressedUntil) {
      mDirty = true;
    }
    // 发码倒计时每秒刷新一次按钮文字。
    if (nowMs() < mSmsSendUntil) {
      const long long stamp = nowMs();
      if (stamp - mSmsTickMs >= 1000) {
        mSmsTickMs = stamp;
        mDirty = true;
      }
    }
    // 歌词扫色或封面旋转时按 33 毫秒提交，暂停和无动画时降到 500 毫秒。
    // 形态切换动画期间必须走最高帧率。
    // 原来没有这一条：200ms 的动画只被 16ms 的歌词节拍顺带推几下，
    // 一旦那次提交耗时偏高（>12ms），间隔被拉到 33~50ms，
    // 整段动画就只剩 4~6 帧，看起来一格一格跳。
    // 标题超宽需要滚动时，250ms 一拍会让文字一顿一顿地跳。
    long long forceInterval = mTitleScrolling.load() ? 16 : 250;
    // 头像放大/缩回动画期间按最高帧率提交，否则 180ms 只有几帧。
    if (mAvatarZoomOn || mAvatarZoomT > 0.001f) {
      forceInterval = 16;
    }
    if (mAnimating) {
      forceInterval = 16;
    } else if (mDrag == Drag::List || mDrag == Drag::ScrollThumb ||
               mDrag == Drag::Panel || mDrag == Drag::Volume ||
               mDrag == Drag::AlphaSlider) {
      // 手指正在拖动时无条件按最高帧率提交。
      // 原来拖动只置 mDirty，但这一拍不到 forceInterval 的 250ms 门限
      // 就不提交，手指动得越快越跟不上，看起来一格一格跳。
      forceInterval = 16;
    } else if (!mPaused && mPlaying && mHasTrack &&
        (!mLyrics.empty() || mCoverIds.size() > 1 || mLyricAnimating.load())) {
      // 按「上一次提交实际耗时」自适应。
      // 大面板绘制命令多（列表几十行 + 歌词 + 封面），耗时天然更高，
      // 这里会自动降到 33/50ms；小面板耗时低，仍然是 16ms，不受影响。
      const long long cost = mSubmitCostMs;
      if (cost <= 6) {
        forceInterval = 16;
      } else if (cost <= 12) {
        forceInterval = 33;
      } else {
        forceInterval = 50;
      }
      // 大面板额外给一个 33ms 下限：它的命令数比中面板多一个量级，
      // 即便某次提交很快，也没必要每帧重建整个面板。
      if (mMode == Mode::Expanded && forceInterval < 33) {
        forceInterval = 33;
      }
            // 标题正在滚动时位移要连续，任何形态都提到 60fps。
      //
      // 原来只放开了中小面板，大面板被上面那条 33ms 下限压着。实测结论：
      // 拖音量条时（Drag::Volume 分支）同样是大面板全量重绘、同样 16ms，
      // 并没有掉帧，跑马灯明显更顺 —— 说明 33ms 这个下限对大面板是纯损失。
      // 而跑马灯位移是 fmod(phase * kSpeed, band)，按时间算、与帧率无关，
      // 所以帧率一高，每帧位移从 33*0.14≈4.6px 降到 16*0.14≈2.2px，
      // 视觉上就是"变慢且平滑"。这就是用户观察到的现象。
      // 注意只在标题真的超宽时才走到这里（mTitleScrolling 由 overflow 决定），
      // 平时大面板仍是 250/33ms，不会常态拉高开销。
      if (mTitleScrolling.load() && forceInterval > 16) {
        forceInterval = 16;
      }
    }
    const long long beat = nowMs();
    if (mInstalled && beat - mLastForceMs >= forceInterval) {
      mLastForceMs = beat;
      mDirty = true;
    }
    needSubmit = mDirty;
  }
  if (!needSubmit) {
    return;
  }
  // 提交仍在主循环线程里做：实测把提交搬到独立线程后，宿主不再刷新画面，
  // 面板会冻在最后一帧，所以这里保持原路径。
  // 只有提交成功才清脏，失败就留着下一拍重试。
  if (submit()) {
    std::lock_guard<std::mutex> lock(mMutex);
    mDirty = false;
  }

}

void HudUi::processPending(AudioEngine &engine) {
  // 结算 applyConfig 里入队的开关回调：见那里的说明。
  {
    std::unordered_map<std::string, std::string> pending;
    bool burst = false;
    {
      std::lock_guard<std::mutex> lock(mMutex);
      if (!mCfgPending.empty() && nowMs() - mCfgPendingMs > 200) {
        pending.swap(mCfgPending);
        burst = pending.size() >= 3;
      }
    }
    if (!pending.empty()) {
      if (burst) {
        __android_log_print(ANDROID_LOG_INFO, kTag,
                            "配置: 判定为宿主回放 %zu 项, 整批忽略",
                            pending.size());
      } else {
        for (const auto &kv : pending) {
          __android_log_print(ANDROID_LOG_INFO, kTag, "配置: 玩家操作 %s=%s",
                              kv.first.c_str(), kv.second.c_str());
          applyConfig(kv.first, kv.second, true);
        }
      }
    }
  }
  // 弹键盘放在这里执行：工作线程，不在宿主触摸回调栈里。
  if (mWantKeyboard.exchange(0) != 0) {
    if (mShowKeyboard != nullptr) {
      __android_log_print(ANDROID_LOG_INFO, kTag, "弹出键盘");
      auto showFn = reinterpret_cast<ShowKeyboardFn>(mShowKeyboard);
      showFn();
      __android_log_print(ANDROID_LOG_INFO, kTag, "弹出键盘返回");
      setSmsHint("键盘已弹出");
    } else {
      __android_log_print(ANDROID_LOG_WARN, kTag, "软键盘接口未解析到");
      setSmsHint("键盘接口不可用");
    }
  }
  const int action = mPendingAction.exchange(ActionNone);
  switch (action) {
  case ActionToggle:
    // 还没开播时点播放键应当是开始播放，而不是无动作。
    if (!engine.playing()) {
      engine.playIndex(engine.currentIndex());
    } else {
      engine.togglePause();
    }
    break;
  case ActionNext:
    engine.next();
    break;
  case ActionPrevious:
    engine.previous();
    break;
  default:
    break;
  }

  const int index = mPendingIndex.exchange(-1);
  if (index >= 0) {
    if (mTrackSelectHandler) {
      mTrackSelectHandler(index, static_cast<int>(mTab));
    } else {
      engine.playIndex(static_cast<std::size_t>(index));
    }
  }

  const long long seek = mPendingSeek.exchange(-1);
  if (seek >= 0) {
    engine.seek(seek);
  }

  if (mSearchSubmit.exchange(0) != 0) {
    std::function<void(const std::string &)> handler;
    std::string keyword;
    {
      std::lock_guard<std::mutex> lock(mMutex);
      keyword = mPendingSearchText;
      const std::size_t begin = keyword.find_first_not_of(" \t\r\n");
      const std::size_t end = keyword.find_last_not_of(" \t\r\n");
      if (begin == std::string::npos) {
        keyword.clear();
      } else {
        keyword = keyword.substr(begin, end - begin + 1);
      }
      mInputActive = false;
      mInputText = keyword;
      handler = mSearchHandler;
    }
    if (!keyword.empty() && handler) {
      __android_log_print(ANDROID_LOG_INFO, kTag, "提交搜索: %s",
                          keyword.c_str());
      handler(keyword);
    }
  }
}

void HudUi::uninstall() {
  if (!mInstalled) {
    return;
  }
  {
    std::lock_guard<std::mutex> lock(mMutex);
    mInstalled = false;
  }
  // 先停提交线程，避免它在模组卸载后还调用宿主接口。
  stopSubmitThread();
  if (mRegisterTouch != nullptr) {
    auto registerFn = reinterpret_cast<RegisterTouchFn>(mRegisterTouch);
    registerFn(nullptr);
  }
  if (mUnregisterModule != nullptr) {
    auto unregisterFn = reinterpret_cast<UnregisterModuleFn>(mUnregisterModule);
    unregisterFn(kModuleId);
  }
  __android_log_print(ANDROID_LOG_INFO, kTag, "界面: 已注销");
}

} // namespace musicmod