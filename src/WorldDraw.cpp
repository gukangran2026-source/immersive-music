#include "WorldDraw.hpp"

#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <dlfcn.h>
#include <mutex>
#include <string>
#include <thread>
#include <unordered_map>
#include <vector>

#define STB_TRUETYPE_IMPLEMENTATION
#include "stb_truetype.h"

namespace musicmod {
namespace {

// ───────────────────────── GL 类型与函数指针 ─────────────────────────
using GlEnum = unsigned;
using GlUint = unsigned;
using GlInt = int;
using GlSizei = int;
using GlFloat = float;
using GlBoolean = unsigned char;
using GlBitfield = unsigned;

using GetIntegervFn = void (*)(GlEnum, GlInt *);
using GetProgramivFn = void (*)(GlUint, GlEnum, GlInt *);
using GetActiveUniformFn = void (*)(GlUint, GlUint, GlSizei, GlSizei *,
                                    GlInt *, GlEnum *, char *);
using GetUniformLocationFn = GlInt (*)(GlUint, const char *);
using UniformMatrix4fvFn = void (*)(GlInt, GlSizei, GlBoolean, const GlFloat *);
using Uniform1fFn = void (*)(GlInt, GlFloat);
using Uniform1iFn = void (*)(GlInt, GlInt);
using CreateShaderFn = GlUint (*)(GlEnum);
using ShaderSourceFn = void (*)(GlUint, GlSizei, const char *const *,
                                const GlInt *);
using CompileShaderFn = void (*)(GlUint);
using GetShaderivFn = void (*)(GlUint, GlEnum, GlInt *);
using GetShaderInfoLogFn = void (*)(GlUint, GlSizei, GlSizei *, char *);
using CreateProgramFn = GlUint (*)();
using AttachShaderFn = void (*)(GlUint, GlUint);
using LinkProgramFn = void (*)(GlUint);
using GetProgramInfoLogFn = void (*)(GlUint, GlSizei, GlSizei *, char *);
using UseProgramFn = void (*)(GlUint);
using DeleteShaderFn = void (*)(GlUint);
using GenBuffersFn = void (*)(GlSizei, GlUint *);
using BindBufferFn = void (*)(GlEnum, GlUint);
using BufferDataFn = void (*)(GlEnum, long, const void *, GlEnum);
using GenTexturesFn = void (*)(GlSizei, GlUint *);
using BindTextureFn = void (*)(GlEnum, GlUint);
using TexImage2DFn = void (*)(GlEnum, GlInt, GlInt, GlSizei, GlSizei, GlInt,
                              GlEnum, GlEnum, const void *);
using TexParameteriFn = void (*)(GlEnum, GlEnum, GlInt);
using ActiveTextureFn = void (*)(GlEnum);
using EnableFn = void (*)(GlEnum);
using DisableFn = void (*)(GlEnum);
using BlendFuncFn = void (*)(GlEnum, GlEnum);
using DrawArraysFn = void (*)(GlEnum, GlInt, GlSizei);
using GetAttribLocationFn = GlInt (*)(GlUint, const char *);
using EnableVertexAttribArrayFn = void (*)(GlUint);
using DisableVertexAttribArrayFn = void (*)(GlUint);
using ViewportFn = void (*)(GlInt, GlInt, GlSizei, GlSizei);
using GetErrorFn = GlEnum (*)();
using BindFramebufferFn = void (*)(GlEnum, GlUint);
using VertexAttribPointerFn = void (*)(GlUint, GlInt, GlEnum, GlBoolean,
                                       GlSizei, const void *);
using EglSwapBuffersFn = GlInt (*)(void *, void *);

GetIntegervFn glGetIntegerv = nullptr;
GetProgramivFn glGetProgramiv = nullptr;
GetActiveUniformFn glGetActiveUniform = nullptr;
GetUniformLocationFn glGetUniformLocation = nullptr;
UniformMatrix4fvFn glUniformMatrix4fvReal = nullptr;
Uniform1fFn glUniform1f = nullptr;
Uniform1iFn glUniform1i = nullptr;
CreateShaderFn glCreateShader = nullptr;
ShaderSourceFn glShaderSource = nullptr;
CompileShaderFn glCompileShader = nullptr;
GetShaderivFn glGetShaderiv = nullptr;
GetShaderInfoLogFn glGetShaderInfoLog = nullptr;
CreateProgramFn glCreateProgram = nullptr;
AttachShaderFn glAttachShader = nullptr;
LinkProgramFn glLinkProgram = nullptr;
GetProgramInfoLogFn glGetProgramInfoLog = nullptr;
UseProgramFn glUseProgram = nullptr;
DeleteShaderFn glDeleteShader = nullptr;
GenBuffersFn glGenBuffers = nullptr;
BindBufferFn glBindBuffer = nullptr;
BufferDataFn glBufferData = nullptr;
GenTexturesFn glGenTextures = nullptr;
BindTextureFn glBindTexture = nullptr;
TexImage2DFn glTexImage2D = nullptr;
TexParameteriFn glTexParameteri = nullptr;
ActiveTextureFn glActiveTexture = nullptr;
EnableFn glEnable = nullptr;
DisableFn glDisable = nullptr;
BlendFuncFn glBlendFunc = nullptr;
DrawArraysFn glDrawArrays = nullptr;
GetAttribLocationFn glGetAttribLocation = nullptr;
EnableVertexAttribArrayFn glEnableVertexAttribArray = nullptr;
DisableVertexAttribArrayFn glDisableVertexAttribArray = nullptr;
ViewportFn glViewportFn = nullptr;
GetErrorFn glGetErrorFn = nullptr;
BindFramebufferFn glBindFramebufferFn = nullptr;
// 见过的最大视口尺寸（游戏渲染世界时一定是全屏视口）
int gMaxVpW = 0;
int gMaxVpH = 0;
// 真实屏幕像素尺寸，由外部设置
std::atomic<int> gScreenW{0};
std::atomic<int> gScreenH{0};
VertexAttribPointerFn glVertexAttribPointer = nullptr;
EglSwapBuffersFn gOrigSwap = nullptr;
UseProgramFn gOrigUseProgram = nullptr;

// GL 常量
constexpr GlEnum kCurrentProgram = 0x8B8D;
constexpr GlEnum kActiveUniforms = 0x8B86;
constexpr GlEnum kActiveUniformMaxLength = 0x8B87;
constexpr GlEnum kVertexShader = 0x8B31;
constexpr GlEnum kFragmentShader = 0x8B30;
constexpr GlEnum kCompileStatus = 0x8B81;
constexpr GlEnum kLinkStatus = 0x8B82;
constexpr GlEnum kArrayBuffer = 0x8892;
constexpr GlEnum kStaticDraw = 0x88E4;
constexpr GlEnum kTexture2D = 0x0DE1;
constexpr GlEnum kRgba = 0x1908;
constexpr GlEnum kUnsignedByte = 0x1401;
constexpr GlEnum kFloat = 0x1406;
constexpr GlEnum kTexture0 = 0x84C0;
constexpr GlEnum kTextureMinFilter = 0x2801;
constexpr GlEnum kTextureMagFilter = 0x2800;
constexpr GlEnum kTextureWrapS = 0x2802;
constexpr GlEnum kTextureWrapT = 0x2803;
constexpr GlEnum kLinear = 0x2601;
constexpr GlEnum kClampToEdge = 0x812F;
constexpr GlEnum kBlend = 0x0BE2;
constexpr GlEnum kDepthTest = 0x0B71;
constexpr GlEnum kCullFace = 0x0B44;
constexpr GlEnum kScissorTest = 0x0C11;
constexpr GlEnum kStencilTest = 0x0B90;
constexpr GlEnum kViewport = 0x0BA2;
constexpr GlEnum kFramebuffer = 0x8D40;
constexpr GlEnum kFramebufferBinding = 0x8CA6;
constexpr GlEnum kSrcAlpha = 0x0302;
constexpr GlEnum kOneMinusSrcAlpha = 0x0303;
constexpr GlEnum kBlendSrcAlpha = 0x80CB;
constexpr GlEnum kBlendDstAlpha = 0x80C8;
constexpr GlEnum kTriangles = 0x0004;
constexpr GlEnum kTriangleStrip = 0x0005;

// 前置声明（下面几个函数互相引用）
GlBoolean glIsEnabledWrap(GlEnum cap);
void *resolveGl(const char *name);

// ───────────────────────── 状态 ─────────────────────────
std::mutex gLogMutex;
FILE *gLog = nullptr;

std::atomic<bool> gEnabled{false};
std::atomic<bool> gReady{false};

std::mutex gTextMutex;
std::string gWantText;
std::string gShownText;
bool gTextDirty = true;

std::atomic<bool> gRenderBusy{false};

// 世界矩阵（由鱼的渲染上传捕获）
// 每个着色器程序各存自己的 u_proj / u_view / u_model。
// 旧做法是「见到第一个 u_view 就把程序号锁死」，但程序号每次启动都不同，
// 于是经常把界面程序当成世界程序，真正的世界矩阵反而被挡在门外
// （日志里 proj=0 view=1 model=1 prog=51 就是这个毛病）。
struct ProgramMats {
  float proj[16] = {0};
  float view[16] = {0};
  float model[16] = {0};
  bool hasProj = false;
  bool hasView = false;
  bool hasModel = false;
};
std::mutex gMatMutex;
std::unordered_map<GlUint, ProgramMats> gProgMats;
// 选中的世界程序，以及从它镜像出来的当前矩阵
float gProj[16] = {0};
float gView[16] = {0};
float gModel[16] = {0};
bool gHasProj = false;
bool gHasView = false;
bool gHasModel = false;
GlUint gWorldProgram = 0;
std::string gNoWorldReason;

// 名字缓存：(program<<32)|location -> uniform 名字
std::mutex gNameMutex;
std::unordered_map<std::uint64_t, std::string> gNameCache;

// 自绘资源
GlUint gProgram = 0;
GlUint gVbo = 0;
GlUint gTex = 0;
GlInt gLocMvp = -1;
GlInt gLocTex = -1;
GlInt gLocAlpha = -1;
GlInt gAttrPos = -1;
GlInt gAttrUv = -1;
int gTexW = 0;
int gTexH = 0;
bool gGlResourcesOk = false;

// 字体
std::vector<unsigned char> gFontData;
stbtt_fontinfo gFont{};
bool gFontReady = false;

// 标定：为了让文字「钉在世界里」，第一次画的时候记下当时的视线旋转 R0
// 和当时的模型平移 T0。之后每帧顶点固定为 R0ᵀ·camOffset − T0，
// 这样即使相机移动，算出来的世界位置也不变。
float gBaseView[16] = {0};
float gBaseModel[16] = {0};
bool gCalibrated = false;

void logLine(const std::string &text) {
  std::lock_guard<std::mutex> lock(gLogMutex);
  if (gLog == nullptr) {
    return;
  }
  std::fwrite(text.data(), 1, text.size(), gLog);
  std::fflush(gLog);
}

// ───────────────────────── 矩阵工具（列主序） ─────────────────────────
void mulMat4(const float *a, const float *b, float *out) {
  float tmp[16];
  for (int col = 0; col < 4; ++col) {
    for (int row = 0; row < 4; ++row) {
      float sum = 0.0f;
      for (int k = 0; k < 4; ++k) {
        sum += a[k * 4 + row] * b[col * 4 + k];
      }
      tmp[col * 4 + row] = sum;
    }
  }
  std::memcpy(out, tmp, sizeof(tmp));
}

// Rᵀ·v，R 取 m 的左上 3×3。
void rotTransposeMul(const float *m, const float v[3], float out[3]) {
  out[0] = m[0] * v[0] + m[1] * v[1] + m[2] * v[2];
  out[1] = m[4] * v[0] + m[5] * v[1] + m[6] * v[2];
  out[2] = m[8] * v[0] + m[9] * v[1] + m[10] * v[2];
}

// ───────────────────────── UTF-8 ─────────────────────────
std::vector<std::uint32_t> decodeUtf8(const std::string &s) {
  std::vector<std::uint32_t> out;
  std::size_t i = 0;
  while (i < s.size()) {
    const unsigned char c = static_cast<unsigned char>(s[i]);
    std::uint32_t cp = '?';
    std::size_t extra = 0;
    if (c < 0x80) {
      cp = c;
      extra = 0;
    } else if ((c & 0xE0) == 0xC0) {
      cp = c & 0x1F;
      extra = 1;
    } else if ((c & 0xF0) == 0xE0) {
      cp = c & 0x0F;
      extra = 2;
    } else if ((c & 0xF8) == 0xF0) {
      cp = c & 0x07;
      extra = 3;
    } else {
      ++i;
      continue;
    }
    if (i + extra >= s.size() + 0 && extra > 0) {
      break;
    }
    bool ok = true;
    for (std::size_t k = 1; k <= extra; ++k) {
      if (i + k >= s.size()) {
        ok = false;
        break;
      }
      const unsigned char cc = static_cast<unsigned char>(s[i + k]);
      if ((cc & 0xC0) != 0x80) {
        ok = false;
        break;
      }
      cp = (cp << 6) | (cc & 0x3F);
    }
    if (!ok) {
      break;
    }
    out.push_back(cp);
    i += extra + 1;
  }
  return out;
}

// ───────────────────────── 字体 ─────────────────────────
bool loadFont() {
  if (gFontReady) {
    return true;
  }
  const char *candidates[] = {"/system/fonts/NotoSansCJK-Regular.ttc",
                              "/system/fonts/NotoSansSC-Regular.ttf",
                              "/system/fonts/DroidSans.ttf"};
  for (const char *path : candidates) {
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
    bool hasCjk = false;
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
        hasCjk = true;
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
    logLine("字体已加载: " + std::string(path) +
            " 含中文=" + std::to_string(hasCjk ? 1 : 0) + "\n");
    return true;
  }
  logLine("字体加载失败\n");
  return false;
}

struct Bitmap {
  int w = 0;
  int h = 0;
  std::vector<unsigned char> rgba;
};

// 把一行文字渲染成位图：半透明黑底 + 白字。
bool renderText(const std::string &text, Bitmap &out) {
  if (!loadFont()) {
    return false;
  }
  const auto cps = decodeUtf8(text);
  if (cps.empty()) {
    return false;
  }
  const float fontSize = 44.0f;
  const int pad = 14;
  const float scale = stbtt_ScaleForPixelHeight(&gFont, fontSize);

  int ascent = 0;
  int descent = 0;
  int lineGap = 0;
  stbtt_GetFontVMetrics(&gFont, &ascent, &descent, &lineGap);
  const float ascentPx = ascent * scale;
  const float lineH = (ascent - descent + lineGap) * scale;

  // 先量宽度
  float totalW = 0.0f;
  for (std::uint32_t cp : cps) {
    int adv = 0;
    int lsb = 0;
    stbtt_GetCodepointHMetrics(&gFont, static_cast<int>(cp), &adv, &lsb);
    totalW += adv * scale;
  }

  int w = static_cast<int>(std::ceil(totalW)) + pad * 2;
  int h = static_cast<int>(std::ceil(lineH)) + pad * 2;
  if (w < 8) {
    w = 8;
  }
  if (h < 8) {
    h = 8;
  }
  if (w > 2048) {
    w = 2048;
  }
  if (h > 256) {
    h = 256;
  }

  // 浮点累积缓冲，背景是半透明黑
  std::vector<float> buf(static_cast<std::size_t>(w) * h * 4);
  for (std::size_t i = 0; i < buf.size(); i += 4) {
    buf[i + 0] = 0.0f;
    buf[i + 1] = 0.0f;
    buf[i + 2] = 0.0f;
    buf[i + 3] = 0.62f;
  }

  float penX = static_cast<float>(pad);
  const float baseY = pad + ascentPx;
  std::vector<unsigned char> glyph;
  for (std::uint32_t cp : cps) {
    int adv = 0;
    int lsb = 0;
    stbtt_GetCodepointHMetrics(&gFont, static_cast<int>(cp), &adv, &lsb);
    int gx0 = 0;
    int gy0 = 0;
    int gx1 = 0;
    int gy1 = 0;
    stbtt_GetCodepointBitmapBox(&gFont, static_cast<int>(cp), scale, scale,
                                &gx0, &gy0, &gx1, &gy1);
    const int gw = gx1 - gx0;
    const int gh = gy1 - gy0;
    if (gw > 0 && gh > 0) {
      glyph.assign(static_cast<std::size_t>(gw) * gh, 0);
      stbtt_MakeCodepointBitmap(&gFont, glyph.data(), gw, gh, gw, scale, scale,
                                static_cast<int>(cp));
      const int dx = static_cast<int>(penX + gx0);
      const int dy = static_cast<int>(baseY + gy0);
      for (int yy = 0; yy < gh; ++yy) {
        const int py = dy + yy;
        if (py < 0 || py >= h) {
          continue;
        }
        for (int xx = 0; xx < gw; ++xx) {
          const int px = dx + xx;
          if (px < 0 || px >= w) {
            continue;
          }
          const float a = glyph[static_cast<std::size_t>(yy) * gw + xx] / 255.0f;
          if (a <= 0.0f) {
            continue;
          }
          // over 合成：白色 src(1,1,1,a) 叠到 dst 上
          const std::size_t idx = (static_cast<std::size_t>(py) * w + px) * 4;
          const float sa = a;
          const float da = buf[idx + 3];
          const float oa = sa + da * (1.0f - sa);
          if (oa <= 0.0001f) {
            continue;
          }
          buf[idx + 0] = (sa * 1.0f + da * (1.0f - sa) * buf[idx + 0]) / oa;
          buf[idx + 1] = (sa * 1.0f + da * (1.0f - sa) * buf[idx + 1]) / oa;
          buf[idx + 2] = (sa * 1.0f + da * (1.0f - sa) * buf[idx + 2]) / oa;
          buf[idx + 3] = oa;
        }
      }
    }
    penX += adv * scale;
  }

  out.w = w;
  out.h = h;
  out.rgba.assign(static_cast<std::size_t>(w) * h * 4, 0);
  for (std::size_t i = 0; i < buf.size(); i += 4) {
    for (int k = 0; k < 3; ++k) {
      float v = buf[i + k];
      if (v < 0.0f) {
        v = 0.0f;
      }
      if (v > 1.0f) {
        v = 1.0f;
      }
      out.rgba[i + k] = static_cast<unsigned char>(v * 255.0f + 0.5f);
    }
    float a = buf[i + 3];
    if (a < 0.0f) {
      a = 0.0f;
    }
    if (a > 1.0f) {
      a = 1.0f;
    }
    out.rgba[i + 3] = static_cast<unsigned char>(a * 255.0f + 0.5f);
  }
  return true;
}

// ───────────────────────── 后台文字渲染 ─────────────────────────
std::mutex gBmpMutex;
std::vector<unsigned char> gPendingRgba;
int gPendingW = 0;
int gPendingH = 0;
std::string gPendingText;
bool gPendingReady = false;
std::mutex gRenderMutex;

void renderTextWorker(std::string text) {
  std::lock_guard<std::mutex> lock(gRenderMutex);
  Bitmap bmp;
  if (!renderText(text, bmp)) {
    gRenderBusy.store(false);
    return;
  }
  {
    std::lock_guard<std::mutex> lock2(gBmpMutex);
    gPendingRgba = std::move(bmp.rgba);
    gPendingW = bmp.w;
    gPendingH = bmp.h;
    gPendingText = std::move(text);
    gPendingReady = true;
  }
  gRenderBusy.store(false);
}

// ───────────────────────── 着色器 ─────────────────────────
const char *kVertexSrc =
    "attribute vec3 a_pos;\n"
    "attribute vec2 a_uv;\n"
    "uniform mat4 u_mvp;\n"
    "varying vec2 v_uv;\n"
    "void main() {\n"
    "  v_uv = a_uv;\n"
    "  gl_Position = u_mvp * vec4(a_pos, 1.0);\n"
    "}\n";

const char *kFragmentSrc =
    "precision mediump float;\n"
    "varying vec2 v_uv;\n"
    "uniform sampler2D u_tex;\n"
    "uniform float u_alpha;\n"
    "void main() {\n"
    "  vec4 c = texture2D(u_tex, v_uv);\n"
    "  gl_FragColor = vec4(c.rgb, c.a * u_alpha);\n"
    "}\n";

bool buildGlResources() {
  if (gGlResourcesOk) {
    return true;
  }
  if (glCreateShader == nullptr || glCreateProgram == nullptr) {
    return false;
  }
  const GlUint vs = glCreateShader(kVertexShader);
  glShaderSource(vs, 1, &kVertexSrc, nullptr);
  glCompileShader(vs);
  GlInt ok = 0;
  glGetShaderiv(vs, kCompileStatus, &ok);
  if (ok == 0) {
    char info[256];
    glGetShaderInfoLog(vs, sizeof(info), nullptr, info);
    logLine(std::string("顶点着色器编译失败: ") + info + "\n");
    return false;
  }
  const GlUint fs = glCreateShader(kFragmentShader);
  glShaderSource(fs, 1, &kFragmentSrc, nullptr);
  glCompileShader(fs);
  glGetShaderiv(fs, kCompileStatus, &ok);
  if (ok == 0) {
    char info[256];
    glGetShaderInfoLog(fs, sizeof(info), nullptr, info);
    logLine(std::string("片元着色器编译失败: ") + info + "\n");
    return false;
  }
  gProgram = glCreateProgram();
  glAttachShader(gProgram, vs);
  glAttachShader(gProgram, fs);
  glLinkProgram(gProgram);
  glGetProgramiv(gProgram, kLinkStatus, &ok);
  if (ok == 0) {
    char info[256];
    glGetProgramInfoLog(gProgram, sizeof(info), nullptr, info);
    logLine(std::string("着色器链接失败: ") + info + "\n");
    return false;
  }
  if (glDeleteShader != nullptr) {
    glDeleteShader(vs);
    glDeleteShader(fs);
  }
  gLocMvp = glGetUniformLocation(gProgram, "u_mvp");
  gLocTex = glGetUniformLocation(gProgram, "u_tex");
  gLocAlpha = glGetUniformLocation(gProgram, "u_alpha");
  gAttrPos = glGetAttribLocation(gProgram, "a_pos");
  gAttrUv = glGetAttribLocation(gProgram, "a_uv");
  if (gLocMvp < 0 || gLocTex < 0 || gAttrPos < 0 || gAttrUv < 0) {
    logLine("着色器变量定位失败\n");
    return false;
  }
  glGenBuffers(1, &gVbo);
  glGenTextures(1, &gTex);
  if (gVbo == 0 || gTex == 0) {
    logLine("缓冲/纹理创建失败\n");
    return false;
  }
  gGlResourcesOk = true;
  logLine("自绘着色器就绪\n");
  return true;
}

void uploadTexture(const Bitmap &bmp) {
  if (!gGlResourcesOk || glTexImage2D == nullptr) {
    return;
  }
  glBindTexture(kTexture2D, gTex);
  glTexParameteri(kTexture2D, kTextureMinFilter, kLinear);
  glTexParameteri(kTexture2D, kTextureMagFilter, kLinear);
  glTexParameteri(kTexture2D, kTextureWrapS, kClampToEdge);
  glTexParameteri(kTexture2D, kTextureWrapT, kClampToEdge);
  glTexImage2D(kTexture2D, 0, static_cast<GlInt>(kRgba), bmp.w, bmp.h, 0,
               kRgba, kUnsignedByte, bmp.rgba.data());
  gTexW = bmp.w;
  gTexH = bmp.h;
}

// ───────────────────────── 矩阵捕获 ─────────────────────────
std::string lookupName(GlUint prog, GlInt want) {
  GlInt count = 0;
  GlInt maxLen = 0;
  glGetProgramiv(prog, kActiveUniforms, &count);
  glGetProgramiv(prog, kActiveUniformMaxLength, &maxLen);
  if (maxLen <= 0 || maxLen > 255) {
    maxLen = 255;
  }
  char name[260];
  for (GlInt i = 0; i < count && i < 96; ++i) {
    GlSizei len = 0;
    GlInt size = 0;
    GlEnum type = 0;
    std::memset(name, 0, sizeof(name));
    glGetActiveUniform(prog, static_cast<GlUint>(i), maxLen, &len, &size, &type,
                       name);
    if (glGetUniformLocation(prog, name) == want) {
      return std::string(name);
    }
  }
  return std::string();
}

std::string cachedName(GlUint prog, GlInt loc) {
  const std::uint64_t key =
      (static_cast<std::uint64_t>(prog) << 32) | static_cast<unsigned>(loc);
  {
    std::lock_guard<std::mutex> lock(gNameMutex);
    const auto it = gNameCache.find(key);
    if (it != gNameCache.end()) {
      return it->second;
    }
  }
  std::string name = lookupName(prog, loc);
  if (!name.empty()) {
    std::lock_guard<std::mutex> lock(gNameMutex);
    if (gNameCache.size() < 2048) {
      gNameCache.emplace(key, name);
    }
  }
  return name;
}

void mat4fvDetour(GlInt location, GlSizei count, GlBoolean transpose,
                  const GlFloat *value) {
  if (glUniformMatrix4fvReal == nullptr) {
    return;
  }
  if (gReady.load() && value != nullptr && count == 1 &&
      glGetIntegerv != nullptr) {
    GlInt prog = 0;
    glGetIntegerv(kCurrentProgram, &prog);
    if (prog > 0) {
      const std::string name = cachedName(static_cast<GlUint>(prog), location);
      const bool isProj = (name == "u_proj");
      const bool isView = (name == "u_view");
      const bool isModel = (name == "u_model[0]" || name == "u_model");
      if (isProj || isView || isModel) {
        std::lock_guard<std::mutex> lock(gMatMutex);
        ProgramMats &pm = gProgMats[static_cast<GlUint>(prog)];
        if (isProj) {
          std::memcpy(pm.proj, value, sizeof(pm.proj));
          pm.hasProj = true;
        } else if (isView) {
          std::memcpy(pm.view, value, sizeof(pm.view));
          pm.hasView = true;
        } else {
          std::memcpy(pm.model, value, sizeof(pm.model));
          pm.hasModel = true;
        }
      }
    }
  }
  glUniformMatrix4fvReal(location, count, transpose, value);
}

// 从所有程序里挑一个「三件套齐全 + 投影是透视投影」的当作世界着色器。
// 世界投影的 x 缩放约 0.3；界面用屏幕像素做正交投影，约 0.0008，靠这个区分。
// 已经选中过的程序不再重复挑，避免画面在几个候选之间跳。
bool pickWorldMats() {
  std::lock_guard<std::mutex> lock(gMatMutex);
  if (gWorldProgram != 0) {
    const auto it = gProgMats.find(gWorldProgram);
    if (it != gProgMats.end() && it->second.hasProj &&
        it->second.hasView && it->second.hasModel) {
      std::memcpy(gProj, it->second.proj, sizeof(gProj));
      std::memcpy(gView, it->second.view, sizeof(gView));
      std::memcpy(gModel, it->second.model, sizeof(gModel));
      gHasProj = true;
      gHasView = true;
      gHasModel = true;
      return true;
    }
    gWorldProgram = 0;
  }
  GlUint best = 0;
  for (const auto &kv : gProgMats) {
    const ProgramMats &pm = kv.second;
    if (!pm.hasProj || !pm.hasView || !pm.hasModel) {
      continue;
    }
    if (!(pm.proj[0] > 0.05f && pm.proj[0] < 8.0f)) {
      continue;
    }
    best = kv.first;
    break;
  }
  if (best == 0) {
    gNoWorldReason.clear();
    for (const auto &kv : gProgMats) {
      const ProgramMats &pm = kv.second;
      char buf[160];
      std::snprintf(buf, sizeof(buf), "p%u[%d%d%d %.4f] ", kv.first,
                    pm.hasProj ? 1 : 0, pm.hasView ? 1 : 0,
                    pm.hasModel ? 1 : 0, static_cast<double>(pm.proj[0]));
      gNoWorldReason += buf;
      if (gNoWorldReason.size() > 900) {
        break;
      }
    }
    gHasProj = false;
    gHasView = false;
    gHasModel = false;
    return false;
  }
  gWorldProgram = best;
  const ProgramMats &pm = gProgMats[best];
  std::memcpy(gProj, pm.proj, sizeof(gProj));
  std::memcpy(gView, pm.view, sizeof(gView));
  std::memcpy(gModel, pm.model, sizeof(gModel));
  gHasProj = true;
  gHasView = true;
  gHasModel = true;
  logLine("已锁定世界着色器 prog=" + std::to_string(best) + " proj0=" +
          std::to_string(static_cast<double>(pm.proj[0])) + "\n");
  return true;
}

// ───────────────────────── 绘制 ─────────────────────────
void drawOverlay() {
  static std::atomic<int> diagCounter{0};
  const int diagN = diagCounter.fetch_add(1);
  // 每 200 次画一帧打一次诊断，避免刷爆日志
  const bool say = (diagN % 200 == 0);
  if (!gEnabled.load()) {
    return;
  }
  if (glBindBuffer == nullptr || glBufferData == nullptr ||
      glVertexAttribPointer == nullptr || glDrawArrays == nullptr ||
      glUseProgram == nullptr || glBindTexture == nullptr) {
    if (say) {
      logLine(std::string("诊断: GL 函数缺失 bind=") +
              std::to_string(glBindBuffer != nullptr ? 1 : 0) + " data=" +
              std::to_string(glBufferData != nullptr ? 1 : 0) + " ptr=" +
              std::to_string(glVertexAttribPointer != nullptr ? 1 : 0) +
              " draw=" + std::to_string(glDrawArrays != nullptr ? 1 : 0) +
              " use=" + std::to_string(glUseProgram != nullptr ? 1 : 0) +
              " tex=" + std::to_string(glBindTexture != nullptr ? 1 : 0) + "\n");
    }
    return;
  }
  if (!gGlResourcesOk) {
    // GL 资源必须在 GL 线程创建。这个函数由 eglSwapBuffers 钩子调用，
    // 正是 GL 线程，所以在这里做延迟初始化。
    if (!buildGlResources()) {
      if (say) {
        logLine("诊断: 着色器资源创建失败\n");
      }
      return;
    }
  }
  float proj[16];
  float view[16];
  float model[16];
  // 注意：这里不能提前 return。取文字纹理的动作必须照常执行，
  // 否则矩阵没捕获到时纹理会一直传不上去，永远画不出来。
  const bool hasMats = pickWorldMats();
  if (hasMats) {
    std::lock_guard<std::mutex> lock(gMatMutex);
    std::memcpy(proj, gProj, sizeof(proj));
    std::memcpy(view, gView, sizeof(view));
    std::memcpy(model, gModel, sizeof(model));
  }

  // 取后台线程渲染好的位图上传。GL 线程只做上传，不做光栅化。
  {
    std::vector<unsigned char> rgba;
    int w = 0;
    int h = 0;
    bool have = false;
    {
      std::lock_guard<std::mutex> lock(gBmpMutex);
      if (gPendingReady) {
        gPendingReady = false;
        rgba.swap(gPendingRgba);
        w = gPendingW;
        h = gPendingH;
        gShownText = gPendingText;
        have = true;
      }
    }
    if (have && w > 0 && h > 0 && !rgba.empty()) {
      Bitmap bmp;
      bmp.w = w;
      bmp.h = h;
      bmp.rgba.swap(rgba);
      uploadTexture(bmp);
    }
  }
  if (!hasMats) {
    if (say) {
      std::string reason;
      {
        std::lock_guard<std::mutex> lock(gMatMutex);
        reason = gNoWorldReason;
      }
      logLine("诊断: 未找到世界着色器 候选=" + reason + "\n");
    }
    return;
  }
  if (gTexW <= 0 || gTexH <= 0) {
    if (say) {
      logLine("诊断: 文字纹理还没就绪\n");
    }
    return;
  }
  if (diagN < 600) {
    logLine(std::string("绘制: tex=") + std::to_string(gTexW) + "x" +
            std::to_string(gTexH) + " 距上次诊断=" + std::to_string(diagN) +
            "\n");
  }

  const float dist = 3.0f;      // 距离相机 3 格
  const float height = 0.42f;   // 文字高度（格）
  const float aspect = static_cast<float>(gTexW) / static_cast<float>(gTexH);
  const float width = height * aspect;

  // 顶点直接在相机空间定义：正前方 dist 格、水平居中。
  // 投影只用 P（见下面 mvp 的说明），所以顶点不需要再转到任何局部坐标系。
  const float baseT[3] = {0.0f, 0.0f, 0.0f};
  (void)baseT;
  (void)model;
  const float corners[4][2] = {{-0.5f, 0.5f}, {0.5f, 0.5f},
                               {-0.5f, -0.5f}, {0.5f, -0.5f}};
  const float uvs[4][2] = {{0.0f, 1.0f}, {1.0f, 1.0f}, {0.0f, 0.0f}, {1.0f, 0.0f}};
  float verts[4 * 5];
  for (int i = 0; i < 4; ++i) {
    verts[i * 5 + 0] = corners[i][0] * width;
    verts[i * 5 + 1] = corners[i][1] * height;
    verts[i * 5 + 2] = -dist;
    verts[i * 5 + 3] = uvs[i][0];
    verts[i * 5 + 4] = uvs[i][1];
  }

  // 只用投影矩阵。理论上 P·V·M·(Rᵀ·cam − T) 恒等于 P·cam，
  // 但上一版实测 V·M 没抵消干净（mvp0 只有投影值的 1/38），坐标被推出画面。
  // 这里直接把 V、M 去掉，顶点已经是相机空间坐标，不再有任何抵消误差。
  float mvp[16];
  std::memcpy(mvp, proj, sizeof(mvp));
  (void)view;

  // 保存状态
  GlInt prevProg = 0;
  GlInt prevBuf = 0;
  GlInt prevTex = 0;
  glGetIntegerv(kCurrentProgram, &prevProg);
  glGetIntegerv(0x8894 /*ARRAY_BUFFER_BINDING*/, &prevBuf);
  glGetIntegerv(0x8069 /*TEXTURE_BINDING_2D*/, &prevTex);
  const GlBoolean blendOn = glIsEnabledWrap(kBlend);
  const GlBoolean depthOn = glIsEnabledWrap(kDepthTest);
  const GlBoolean cullOn = glIsEnabledWrap(kCullFace);
  const GlBoolean scissorOn = glIsEnabledWrap(kScissorTest);
  const GlBoolean stencilOn = glIsEnabledWrap(kStencilTest);
  GlInt vp[4] = {0, 0, 0, 0};
  glGetIntegerv(kViewport, vp);
  // 日志显示 viewport 是 1024x512 而屏幕是 2400x1080，说明游戏把世界渲染在
  // 离屏帧缓冲里、之后才合成到屏幕。直接画在离屏缓冲上会随它一起被丢弃，
  // 所以这里强制切回默认帧缓冲（0）。
  GlInt prevFbo = 0;
  glGetIntegerv(kFramebufferBinding, &prevFbo);
  const bool needFboFix = (prevFbo != 0) && (glBindFramebufferFn != nullptr);
  if (needFboFix) {
    glBindFramebufferFn(kFramebuffer, 0);
  }
  if (vp[2] > gMaxVpW) {
    gMaxVpW = vp[2];
  }
  if (vp[3] > gMaxVpH) {
    gMaxVpH = vp[3];
  }
  // 游戏用 1024x512 之类的内部分辨率渲染、再放大到真机屏幕。
  // 沿用它的视口，我们画的东西会被塞进左下角那一小块里，必须换成真实屏幕尺寸。
  const int screenW = gScreenW.load();
  const int screenH = gScreenH.load();
  const bool needVpFix =
      glViewportFn != nullptr && screenW > 0 && screenH > 0 &&
      (vp[0] != 0 || vp[1] != 0 || vp[2] != screenW || vp[3] != screenH);
  if (needVpFix) {
    glViewportFn(0, 0, screenW, screenH);
  }
  if (glGetErrorFn != nullptr) {
    while (glGetErrorFn() != 0) {
    }
  }

  glUseProgram(gProgram);
  glBindBuffer(kArrayBuffer, gVbo);
  glBufferData(kArrayBuffer, sizeof(verts), verts, kStaticDraw);
  // 必须先选纹理单元再绑定，否则纹理绑到了别的单元上，
  // 采样器读 unit 0 会拿到空纹理，画出来什么都看不见。
  if (glActiveTexture != nullptr) {
    glActiveTexture(kTexture0);
  }
  glBindTexture(kTexture2D, gTex);
  glEnableVertexAttribArray(static_cast<GlUint>(gAttrPos));
  glEnableVertexAttribArray(static_cast<GlUint>(gAttrUv));
  glVertexAttribPointer(static_cast<GlUint>(gAttrPos), 3, kFloat, 0,
                        5 * sizeof(float), reinterpret_cast<const void *>(0));
  glVertexAttribPointer(static_cast<GlUint>(gAttrUv), 2, kFloat, 0,
                        5 * sizeof(float),
                        reinterpret_cast<const void *>(3 * sizeof(float)));
  glUniformMatrix4fvReal(gLocMvp, 1, 0, mvp);
  glUniform1i(gLocTex, 0);
  glUniform1f(gLocAlpha, 1.0f);
  glDisable(kDepthTest);
  // 必须关掉背面剔除：我们的四边形绕序是顺时针，开着剔除会被整块丢掉。
  glDisable(kCullFace);
  // 游戏画界面时经常开着裁剪框，不关掉我们的四边形会被整块裁掉。
  glDisable(kScissorTest);
  glDisable(kStencilTest);
  glEnable(kBlend);
  glBlendFunc(kSrcAlpha, kOneMinusSrcAlpha);
  glDrawArrays(kTriangleStrip, 0, 4);
  {
    static std::atomic<int> drawLogs{0};
    if (drawLogs.fetch_add(1) < 6) {
      logLine(std::string("投影 proj = [") +
              std::to_string(static_cast<double>(proj[0])) + " " +
              std::to_string(static_cast<double>(proj[1])) + " " +
              std::to_string(static_cast<double>(proj[2])) + " " +
              std::to_string(static_cast<double>(proj[3])) + " | " +
              std::to_string(static_cast<double>(proj[4])) + " " +
              std::to_string(static_cast<double>(proj[5])) + " " +
              std::to_string(static_cast<double>(proj[6])) + " " +
              std::to_string(static_cast<double>(proj[7])) + " | " +
              std::to_string(static_cast<double>(proj[8])) + " " +
              std::to_string(static_cast<double>(proj[9])) + " " +
              std::to_string(static_cast<double>(proj[10])) + " " +
              std::to_string(static_cast<double>(proj[11])) + " | " +
              std::to_string(static_cast<double>(proj[12])) + " " +
              std::to_string(static_cast<double>(proj[13])) + " " +
              std::to_string(static_cast<double>(proj[14])) + " " +
              std::to_string(static_cast<double>(proj[15])) + "]\n");
      {
        const GlEnum err =
            (glGetErrorFn != nullptr) ? glGetErrorFn() : static_cast<GlEnum>(0);
        logLine(std::string("状态: glError=") + std::to_string(err) +
                " viewport=" + std::to_string(vp[0]) + "," +
                std::to_string(vp[1]) + "," + std::to_string(vp[2]) + "," +
                std::to_string(vp[3]) + " 最大=" + std::to_string(gMaxVpW) +
                "x" + std::to_string(gMaxVpH) + " fbo=" +
                std::to_string(prevFbo) + " 视口修正=" +
                std::to_string(needVpFix ? 1 : 0) + " 帧缓修正=" +
                std::to_string(needFboFix ? 1 : 0) + "\n");
      }
      logLine(std::string("已绘制: tex=") + std::to_string(gTexW) + "x" +
              std::to_string(gTexH) + " mvp0=" +
              std::to_string(static_cast<double>(mvp[0])) + " mvp5=" +
              std::to_string(static_cast<double>(mvp[5])) + " mvp12=" +
              std::to_string(static_cast<double>(mvp[12])) + " mvp13=" +
              std::to_string(static_cast<double>(mvp[13])) + " v0=" +
              std::to_string(static_cast<double>(verts[0])) + "," +
              std::to_string(static_cast<double>(verts[1])) + "," +
              std::to_string(static_cast<double>(verts[2])) + "\n");
    }
  }

  // 恢复
  glDisableVertexAttribArray(static_cast<GlUint>(gAttrPos));
  glDisableVertexAttribArray(static_cast<GlUint>(gAttrUv));
  glBindBuffer(kArrayBuffer, static_cast<GlUint>(prevBuf));
  glBindTexture(kTexture2D, static_cast<GlUint>(prevTex));
  glUseProgram(static_cast<GlUint>(prevProg));
  if (!depthOn) {
    glDisable(kDepthTest);
  } else {
    glEnable(kDepthTest);
  }
  if (!blendOn) {
    glDisable(kBlend);
  } else {
    glEnable(kBlend);
  }
  if (cullOn) {
    glEnable(kCullFace);
  } else {
    glDisable(kCullFace);
  }
  if (scissorOn) {
    glEnable(kScissorTest);
  } else {
    glDisable(kScissorTest);
  }
  if (stencilOn) {
    glEnable(kStencilTest);
  } else {
    glDisable(kStencilTest);
  }
  if (needVpFix) {
    glViewportFn(vp[0], vp[1], vp[2], vp[3]);
  }
  if (needFboFix) {
    glBindFramebufferFn(kFramebuffer, static_cast<GlUint>(prevFbo));
  }
}

int swapDetour(void *dpy, void *surface) {
  if (gOrigSwap == nullptr) {
    return 1;
  }
  if (gReady.load() && gEnabled.load()) {
    drawOverlay();
  }
  return gOrigSwap(dpy, surface);
}

// 全局变量声明顺序修正：glIsEnabled 包装
GlBoolean glIsEnabledWrap(GlEnum cap) {
  using IsEnabledFn = GlBoolean (*)(GlEnum);
  static IsEnabledFn fn = nullptr;
  if (fn == nullptr) {
    void *gles = dlopen("libGLESv2.so", RTLD_NOW | RTLD_NOLOAD);
    if (gles != nullptr) {
      fn = reinterpret_cast<IsEnabledFn>(dlsym(gles, "glIsEnabled"));
    }
  }
  if (fn == nullptr) {
    return 1;
  }
  return fn(cap);
}

void *resolveGl(const char *name) {
  void *gles = dlopen("libGLESv2.so", RTLD_NOW | RTLD_NOLOAD);
  if (gles == nullptr) {
    gles = dlopen("libGLESv2.so", RTLD_NOW);
  }
  return gles != nullptr ? dlsym(gles, name) : nullptr;
}

} // namespace

// ───────────────────────── 对外接口 ─────────────────────────
void startWorldDraw(const std::string &logPath) {
  if (gReady.load()) {
    return;
  }
  gLog = std::fopen(logPath.c_str(), "w");
  logLine("=== 世界内文字 ===\n");

  glGetIntegerv = reinterpret_cast<GetIntegervFn>(resolveGl("glGetIntegerv"));
  glGetProgramiv = reinterpret_cast<GetProgramivFn>(resolveGl("glGetProgramiv"));
  glGetActiveUniform =
      reinterpret_cast<GetActiveUniformFn>(resolveGl("glGetActiveUniform"));
  glGetUniformLocation = reinterpret_cast<GetUniformLocationFn>(
      resolveGl("glGetUniformLocation"));
  glUniformMatrix4fvReal =
      reinterpret_cast<UniformMatrix4fvFn>(resolveGl("glUniformMatrix4fv"));
  glUniform1f = reinterpret_cast<Uniform1fFn>(resolveGl("glUniform1f"));
  glUniform1i = reinterpret_cast<Uniform1iFn>(resolveGl("glUniform1i"));
  glCreateShader = reinterpret_cast<CreateShaderFn>(resolveGl("glCreateShader"));
  glShaderSource = reinterpret_cast<ShaderSourceFn>(resolveGl("glShaderSource"));
  glCompileShader =
      reinterpret_cast<CompileShaderFn>(resolveGl("glCompileShader"));
  glGetShaderiv = reinterpret_cast<GetShaderivFn>(resolveGl("glGetShaderiv"));
  glGetShaderInfoLog =
      reinterpret_cast<GetShaderInfoLogFn>(resolveGl("glGetShaderInfoLog"));
  glCreateProgram = reinterpret_cast<CreateProgramFn>(resolveGl("glCreateProgram"));
  glAttachShader = reinterpret_cast<AttachShaderFn>(resolveGl("glAttachShader"));
  glLinkProgram = reinterpret_cast<LinkProgramFn>(resolveGl("glLinkProgram"));
  glGetProgramInfoLog =
      reinterpret_cast<GetProgramInfoLogFn>(resolveGl("glGetProgramInfoLog"));
  glUseProgram = reinterpret_cast<UseProgramFn>(resolveGl("glUseProgram"));
  glDeleteShader = reinterpret_cast<DeleteShaderFn>(resolveGl("glDeleteShader"));
  glGenBuffers = reinterpret_cast<GenBuffersFn>(resolveGl("glGenBuffers"));
  glBindBuffer = reinterpret_cast<BindBufferFn>(resolveGl("glBindBuffer"));
  glBufferData = reinterpret_cast<BufferDataFn>(resolveGl("glBufferData"));
  glGenTextures = reinterpret_cast<GenTexturesFn>(resolveGl("glGenTextures"));
  glBindTexture = reinterpret_cast<BindTextureFn>(resolveGl("glBindTexture"));
  glTexImage2D = reinterpret_cast<TexImage2DFn>(resolveGl("glTexImage2D"));
  glTexParameteri = reinterpret_cast<TexParameteriFn>(resolveGl("glTexParameteri"));
  glActiveTexture = reinterpret_cast<ActiveTextureFn>(resolveGl("glActiveTexture"));
  glEnable = reinterpret_cast<EnableFn>(resolveGl("glEnable"));
  glDisable = reinterpret_cast<DisableFn>(resolveGl("glDisable"));
  glBlendFunc = reinterpret_cast<BlendFuncFn>(resolveGl("glBlendFunc"));
  glDrawArrays = reinterpret_cast<DrawArraysFn>(resolveGl("glDrawArrays"));
  glGetAttribLocation =
      reinterpret_cast<GetAttribLocationFn>(resolveGl("glGetAttribLocation"));
  glEnableVertexAttribArray = reinterpret_cast<EnableVertexAttribArrayFn>(
      resolveGl("glEnableVertexAttribArray"));
  glDisableVertexAttribArray = reinterpret_cast<DisableVertexAttribArrayFn>(
      resolveGl("glDisableVertexAttribArray"));
  glViewportFn = reinterpret_cast<ViewportFn>(resolveGl("glViewport"));
  glGetErrorFn = reinterpret_cast<GetErrorFn>(resolveGl("glGetError"));
  glBindFramebufferFn =
      reinterpret_cast<BindFramebufferFn>(resolveGl("glBindFramebuffer"));
  glVertexAttribPointer = reinterpret_cast<VertexAttribPointerFn>(
      resolveGl("glVertexAttribPointer"));

  void *egl = dlopen("libEGL.so", RTLD_NOW);
  void *swap = egl != nullptr ? dlsym(egl, "eglSwapBuffers") : nullptr;
  void *useProgram = resolveGl("glUseProgram");
  void *mat4fv = resolveGl("glUniformMatrix4fv");

  logLine("函数: swap=" + std::to_string(swap != nullptr ? 1 : 0) +
          " mat4fv=" + std::to_string(mat4fv != nullptr ? 1 : 0) +
          " createProgram=" + std::to_string(glCreateProgram != nullptr ? 1 : 0) +
          " drawArrays=" + std::to_string(glDrawArrays != nullptr ? 1 : 0) + "\n");

  if (swap == nullptr || mat4fv == nullptr || glCreateProgram == nullptr ||
      glDrawArrays == nullptr || glGetProgramiv == nullptr ||
      glGetActiveUniform == nullptr || glGetUniformLocation == nullptr) {
    logLine("缺少必要 GL 函数，放弃\n");
    return;
  }

  void *preloader = dlopen("libpreloader.so", RTLD_NOW | RTLD_NOLOAD);
  using HookFn = int (*)(void *, void *, void **, int);
  HookFn hookFn =
      preloader != nullptr
          ? reinterpret_cast<HookFn>(dlsym(
                preloader, "_ZN2pl6memory4hookEPvS1_PS1_NS0_12HookPriorityE"))
          : nullptr;
  if (hookFn == nullptr) {
    logLine("pl::memory::hook 不可用，放弃\n");
    return;
  }

  const int rc1 = hookFn(swap, reinterpret_cast<void *>(&swapDetour),
                         reinterpret_cast<void **>(&gOrigSwap), 200);
  void *origMat4 = nullptr;
  const int rc2 = hookFn(mat4fv, reinterpret_cast<void *>(&mat4fvDetour),
                         &origMat4, 200);
  // 必须用 hook 返回的跳板地址，不能再用 dlsym 的原始地址（已被改写）。
  if (origMat4 != nullptr) {
    glUniformMatrix4fvReal = reinterpret_cast<UniformMatrix4fvFn>(origMat4);
  }
  (void)useProgram;
  (void)rc2;
  logLine("hook: swap rc=" + std::to_string(rc1) +
          " orig=" + std::to_string(gOrigSwap != nullptr ? 1 : 0) + "\n");
  if (gOrigSwap == nullptr || glUniformMatrix4fvReal == nullptr) {
    logLine("未拿到原函数指针，不启用\n");
    return;
  }
  gReady.store(true);
  gEnabled.store(true);
  logLine("世界内文字已启动\n");
}

void stopWorldDraw() {
  if (!gEnabled.exchange(false)) {
    return;
  }
  std::lock_guard<std::mutex> lock(gLogMutex);
  if (gLog != nullptr) {
    std::fclose(gLog);
    gLog = nullptr;
  }
}

void setWorldText(const std::string &text) {
  if (text.empty()) {
    return;
  }
  {
    std::lock_guard<std::mutex> lock(gTextMutex);
    if (text == gWantText) {
      return;
    }
    gWantText = text;
  }
  // 光栅化放到后台线程：字体 19MB，首次加载在渲染线程做会明显卡顿。
  if (gRenderBusy.exchange(true)) {
    return; // 上一行还没渲染完，丢掉这次，下一次会再来
  }
  std::string copy = text;
  std::thread([copy]() { renderTextWorker(copy); }).detach();
}

void setWorldScreenSize(int width, int height) {
  if (width > 0 && height > 0) {
    gScreenW.store(width);
    gScreenH.store(height);
  }
}

void setWorldDrawEnabled(bool enabled) { gEnabled.store(enabled); }

bool worldDrawReady() { return gReady.load(); }

} // namespace musicmod