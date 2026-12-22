#include "Gfx2D.hpp"

#include <android/log.h>
#include <dlfcn.h>
#include <sys/stat.h>

#include <atomic>
#include <cstdio>
#include <cstring>
#include <mutex>
#include <vector>

// 自研 2D 渲染器。设计要点：
//
//  1. 形状用有符号距离场（SDF）画，一个片元着色器同时负责圆角、抗锯齿、
//     边缘高光、外阴影，不依赖 fwidth（各驱动对导数扩展支持不一致）。
//  2. 玻璃的模糊是「拷贝屏幕 → 两趟可分离高斯 → 卡片采样」，
//     只做一次，与卡片数量无关；分辨率降到 1/4 控制开销。
//  3. 折射用边缘法线偏移采样 UV 近似，不是真反射——
//     真反射要把场景重画一遍，手机上代价不划算。
//  4. 每帧改动 GL 状态前全部保存，画完全部还原，避免污染游戏本帧。
//
// 开关：<数据目录>/enable_gfx2d 存在才绘制；
//       <数据目录>/enable_gfx2d_blur 存在才做模糊，删掉即回退成纯色。

namespace musicmod {
namespace gfx2d {
namespace {

constexpr const char *kLogTag = "MusicMod";

// ---------------- GL 常量

constexpr unsigned int GL_TRIANGLE_STRIP = 0x0005;
constexpr unsigned int GL_BLEND = 0x0BE2;
constexpr unsigned int GL_DEPTH_TEST = 0x0B71;
constexpr unsigned int GL_CULL_FACE = 0x0B44;
constexpr unsigned int GL_SCISSOR_TEST = 0x0C11;
constexpr unsigned int GL_SRC_ALPHA = 0x0302;
constexpr unsigned int GL_ONE_MINUS_SRC_ALPHA = 0x0303;
constexpr unsigned int GL_FLOAT = 0x1406;
constexpr unsigned int GL_UNSIGNED_BYTE = 0x1401;
constexpr unsigned int GL_ARRAY_BUFFER = 0x8892;
constexpr unsigned int GL_DYNAMIC_DRAW = 0x88E8;
constexpr unsigned int GL_VERTEX_SHADER = 0x8B31;
constexpr unsigned int GL_FRAGMENT_SHADER = 0x8B30;
constexpr unsigned int GL_COMPILE_STATUS = 0x8B81;
constexpr unsigned int GL_LINK_STATUS = 0x8B82;
constexpr unsigned int GL_INFO_LOG_LENGTH = 0x8B84;
constexpr unsigned int GL_VIEWPORT = 0x0BA2;
constexpr unsigned int GL_CURRENT_PROGRAM = 0x8B8D;
constexpr unsigned int GL_BLEND_SRC_RGB = 0x80C9;
constexpr unsigned int GL_BLEND_DST_RGB = 0x80C8;
constexpr unsigned int GL_FRAMEBUFFER_BINDING = 0x8CA6;
constexpr unsigned int GL_FRAMEBUFFER = 0x8D40;
constexpr unsigned int GL_COLOR_ATTACHMENT0 = 0x8CE0;
constexpr unsigned int GL_FRAMEBUFFER_COMPLETE = 0x8CD5;
constexpr unsigned int GL_TEXTURE_2D = 0x0DE1;
constexpr unsigned int GL_TEXTURE0 = 0x84C0;
constexpr unsigned int GL_RGBA = 0x1908;
constexpr unsigned int GL_TEXTURE_MIN_FILTER = 0x2801;
constexpr unsigned int GL_TEXTURE_MAG_FILTER = 0x2800;
constexpr unsigned int GL_TEXTURE_WRAP_S = 0x2802;
constexpr unsigned int GL_TEXTURE_WRAP_T = 0x2803;
constexpr unsigned int GL_CLAMP_TO_EDGE = 0x812F;
constexpr unsigned int GL_LINEAR = 0x2601;
constexpr unsigned int GL_NO_ERROR = 0;

// ---------------- GL 函数指针

using CreateShaderFn = unsigned int (*)(unsigned int);
using ShaderSourceFn = void (*)(unsigned int, int, const char *const *, const int *);
using CompileShaderFn = void (*)(unsigned int);
using GetShaderivFn = void (*)(unsigned int, unsigned int, int *);
using GetShaderInfoLogFn = void (*)(unsigned int, int, int *, char *);
using CreateProgramFn = unsigned int (*)();
using AttachShaderFn = void (*)(unsigned int, unsigned int);
using LinkProgramFn = void (*)(unsigned int);
using GetProgramivFn = void (*)(unsigned int, unsigned int, int *);
using UseProgramFn = void (*)(unsigned int);
using GetUniformLocationFn = int (*)(unsigned int, const char *);
using Uniform1fFn = void (*)(int, float);
using Uniform1iFn = void (*)(int, int);
using Uniform2fFn = void (*)(int, float, float);
using Uniform4fFn = void (*)(int, float, float, float, float);
using GenBuffersFn = void (*)(int, unsigned int *);
using BindBufferFn = void (*)(unsigned int, unsigned int);
using BufferDataFn = void (*)(unsigned int, long, const void *, unsigned int);
using GetAttribLocationFn = int (*)(unsigned int, const char *);
using EnableVertexAttribArrayFn = void (*)(unsigned int);
using DisableVertexAttribArrayFn = void (*)(unsigned int);
using VertexAttribPointerFn =
    void (*)(unsigned int, int, unsigned int, unsigned char, int, const void *);
using DrawArraysFn = void (*)(unsigned int, int, int);
using EnableFn = void (*)(unsigned int);
using DisableFn = void (*)(unsigned int);
using BlendFuncFn = void (*)(unsigned int, unsigned int);
using ViewportFn = void (*)(int, int, int, int);
using GetIntegervFn = void (*)(unsigned int, int *);
using IsEnabledFn = unsigned char (*)(unsigned int);
using BindFramebufferFn = void (*)(unsigned int, unsigned int);
using GenFramebuffersFn = void (*)(int, unsigned int *);
using FramebufferTexture2DFn = void (*)(unsigned int, unsigned int, unsigned int,
                                         unsigned int, int);
using CheckFramebufferStatusFn = unsigned int (*)(unsigned int);
using DeleteFramebuffersFn = void (*)(int, const unsigned int *);
using GenVertexArraysFn = void (*)(int, unsigned int *);
using BindVertexArrayFn = void (*)(unsigned int);
using GenTexturesFn = void (*)(int, unsigned int *);
using BindTextureFn = void (*)(unsigned int, unsigned int);
using TexImage2DFn = void (*)(unsigned int, int, int, int, int, int, unsigned int,
                              unsigned int, const void *);
using TexParameteriFn = void (*)(unsigned int, unsigned int, int);
using ActiveTextureFn = void (*)(unsigned int);
using DeleteTexturesFn = void (*)(int, const unsigned int *);
using CopyTexImage2DFn = void (*)(unsigned int, int, unsigned int, int, int, int, int, int);
using GetErrorFn = unsigned int (*)();

CreateShaderFn glCreateShader = nullptr;
ShaderSourceFn glShaderSource = nullptr;
CompileShaderFn glCompileShader = nullptr;
GetShaderivFn glGetShaderiv = nullptr;
GetShaderInfoLogFn glGetShaderInfoLog = nullptr;
CreateProgramFn glCreateProgram = nullptr;
AttachShaderFn glAttachShader = nullptr;
LinkProgramFn glLinkProgram = nullptr;
GetProgramivFn glGetProgramiv = nullptr;
UseProgramFn glUseProgram = nullptr;
GetUniformLocationFn glGetUniformLocation = nullptr;
Uniform1fFn glUniform1f = nullptr;
Uniform1iFn glUniform1i = nullptr;
Uniform2fFn glUniform2f = nullptr;
Uniform4fFn glUniform4f = nullptr;
GenBuffersFn glGenBuffers = nullptr;
BindBufferFn glBindBuffer = nullptr;
BufferDataFn glBufferData = nullptr;
GetAttribLocationFn glGetAttribLocation = nullptr;
EnableVertexAttribArrayFn glEnableVertexAttribArray = nullptr;
DisableVertexAttribArrayFn glDisableVertexAttribArray = nullptr;
VertexAttribPointerFn glVertexAttribPointer = nullptr;
DrawArraysFn glDrawArrays = nullptr;
EnableFn glEnable = nullptr;
DisableFn glDisable = nullptr;
BlendFuncFn glBlendFunc = nullptr;
ViewportFn glViewport = nullptr;
GetIntegervFn glGetIntegerv = nullptr;
IsEnabledFn glIsEnabled = nullptr;
BindFramebufferFn glBindFramebuffer = nullptr;
GenFramebuffersFn glGenFramebuffers = nullptr;
FramebufferTexture2DFn glFramebufferTexture2D = nullptr;
CheckFramebufferStatusFn glCheckFramebufferStatus = nullptr;
DeleteFramebuffersFn glDeleteFramebuffers = nullptr;
GenVertexArraysFn glGenVertexArrays = nullptr;
BindVertexArrayFn glBindVertexArray = nullptr;
GenTexturesFn glGenTextures = nullptr;
BindTextureFn glBindTexture = nullptr;
TexImage2DFn glTexImage2D = nullptr;
TexParameteriFn glTexParameteri = nullptr;
ActiveTextureFn glActiveTexture = nullptr;
DeleteTexturesFn glDeleteTextures = nullptr;
CopyTexImage2DFn glCopyTexImage2D = nullptr;
GetErrorFn glGetError = nullptr;

// ---------------- 状态

std::mutex gLogMutex;
std::FILE *gLog = nullptr;

std::atomic<bool> gHooked{false};
std::atomic<bool> gResourcesOk{false};
std::atomic<bool> gShutdown{false};

std::mutex gQueueMutex;
std::vector<RectCmd> gPending;
std::vector<RectCmd> gWorking;

FrameStats gStats;
std::string gFlagPath;
std::string gBlurFlagPath;

unsigned int gGlassProgram = 0;
unsigned int gBlurProgram = 0;
unsigned int gVbo = 0;
unsigned int gQuadVbo = 0;
unsigned int gVao = 0;


// 渲染目标：一张全屏拷贝 + 两张小图做 ping-pong 模糊。
struct Target {
  unsigned int fbo = 0;
  unsigned int tex = 0;
  int w = 0;
  int h = 0;
};

Target gScene;
Target gBlurA;
Target gBlurB;

bool gBlurReady = false;
bool gBlurBroken = false; // 一旦出错就永久停用模糊，避免每帧刷错误

void *gOrigSwap = nullptr;

void logLine(const std::string &text) {
  __android_log_print(ANDROID_LOG_INFO, kLogTag, "%s", text.c_str());
  std::lock_guard<std::mutex> lock(gLogMutex);
  if (gLog != nullptr) {
    std::fputs(text.c_str(), gLog);
    std::fputc('\n', gLog);
    std::fflush(gLog);
  }
}

void *resolveGl(const char *name) {
  void *gles = dlopen("libGLESv2.so", RTLD_NOW | RTLD_NOLOAD);
  if (gles == nullptr) {
    gles = dlopen("libGLESv2.so", RTLD_NOW);
  }
  if (gles == nullptr) {
    return nullptr;
  }
  return dlsym(gles, name);
}

template <typename T> void bindGl(T &slot, const char *name) {
  slot = reinterpret_cast<T>(resolveGl(name));
}

bool checkGl(const char *where) {
  if (glGetError == nullptr) {
    return true;
  }
  const unsigned int err = glGetError();
  if (err != GL_NO_ERROR) {
    logLine(std::string("GL 错误 @") + where + " = 0x" + std::to_string(err));
    return false;
  }
  return true;
}

// ---------------- 着色器

const char *kGlassVs = R"GLSL(
attribute vec2 a_pos;
attribute vec2 a_local;
uniform vec2 u_viewport;
varying vec2 v_local;
varying vec2 v_screen;
void main() {
  v_local = a_local;
  v_screen = a_pos / u_viewport;
  vec2 ndc = (a_pos / u_viewport) * 2.0 - 1.0;
  gl_Position = vec4(ndc.x, -ndc.y, 0.0, 1.0);
}
)GLSL";

// 圆角矩形 SDF：内部为负，边界 0，外部为正。
// 主体、边缘高光、外阴影都由它派生，因此三者天然对齐。
const char *kGlassFs = R"GLSL(
precision mediump float;
varying vec2 v_local;
varying vec2 v_screen;
uniform vec2 u_half;
uniform float u_radius;
uniform float u_shadow;
uniform vec4 u_top;
uniform vec4 u_bottom;
uniform sampler2D u_blur;
uniform float u_useBlur;
uniform vec2 u_viewport;

float sdRoundBox(vec2 p, vec2 b, float r) {
  vec2 q = abs(p) - b + vec2(r);
  return min(max(q.x, q.y), 0.0) + length(max(q, vec2(0.0))) - r;
}

void main() {
  float d = sdRoundBox(v_local, u_half, u_radius);

  // 主体覆盖率：约 1.2 像素羽化，边缘柔但不糊。
  float body = 1.0 - smoothstep(-1.2, 1.2, d);

  // 外阴影：从边界向外指数衰减。
  float shade = 0.0;
  if (u_shadow > 0.5) {
    shade = exp(-max(d, 0.0) / max(u_shadow, 0.001)) * 0.62;
  }

  if (body < 0.002 && shade < 0.004) {
    discard;
  }

  if (body < 0.002) {
    gl_FragColor = vec4(0.0, 0.0, 0.0, shade);
    return;
  }

  float t = clamp((v_local.y + u_half.y) / max(2.0 * u_half.y, 0.0001), 0.0, 1.0);
  vec4 tint = mix(u_top, u_bottom, t);

  vec3 base = tint.rgb;
  if (u_useBlur > 0.5) {
    // 折射只在靠近边缘处明显，幅度压在千分之三以内。
    // 幅度再大就会把背景拉成竖条，看起来是涂抹，不是玻璃。
    vec2 n = v_local / max(u_half, vec2(0.001));
    float outer = smoothstep(0.62, 1.0, max(abs(n.x), abs(n.y)));
    vec2 uv = vec2(v_screen.x, 1.0 - v_screen.y) + n * (0.0032 * outer);
    vec3 bg = texture2D(u_blur, clamp(uv, vec2(0.002), vec2(0.998))).rgb;
    base = mix(bg, tint.rgb, tint.a);
  }

  // 玻璃棱：边界内约 2 像素的一圈亮线。这是"看起来有厚度"的关键，
  // 没有它，半透明块只会像一张塑料贴纸。
  float rim = smoothstep(-2.4, -0.5, d) * (1.0 - smoothstep(-0.5, 0.7, d));
  base += vec3(0.40, 0.46, 0.56) * rim;

  // 顶部受光面：竖向渐变的前 20% 轻微提亮，模拟光从上方来。
  base += vec3(0.045) * (1.0 - smoothstep(0.0, 0.20, t));

  gl_FragColor = vec4(base, body);
}
)GLSL";

const char *kQuadVs = R"GLSL(
attribute vec2 a_ndc;
attribute vec2 a_uv;
varying vec2 v_uv;
void main() {
  v_uv = a_uv;
  gl_Position = vec4(a_ndc, 0.0, 1.0);
}
)GLSL";

// 5 次取样的可分离高斯，等效 9 抽头。方向和步长由外部给，两趟完成二维模糊。
const char *kBlurFs = R"GLSL(
precision mediump float;
varying vec2 v_uv;
uniform sampler2D u_tex;
uniform vec2 u_texel;
uniform vec2 u_dir;
void main() {
  vec2 o1 = u_dir * u_texel * 1.3846153846;
  vec2 o2 = u_dir * u_texel * 3.2307692308;
  vec4 sum = texture2D(u_tex, v_uv) * 0.2270270270;
  sum += (texture2D(u_tex, v_uv + o1) + texture2D(u_tex, v_uv - o1)) * 0.3162162162;
  sum += (texture2D(u_tex, v_uv + o2) + texture2D(u_tex, v_uv - o2)) * 0.0702702703;
  gl_FragColor = sum;
}
)GLSL";

unsigned int compileShader(unsigned int type, const char *source) {
  const unsigned int shader = glCreateShader(type);
  if (shader == 0) {
    return 0;
  }
  glShaderSource(shader, 1, &source, nullptr);
  glCompileShader(shader);
  int ok = 0;
  glGetShaderiv(shader, GL_COMPILE_STATUS, &ok);
  if (ok == 0) {
    int len = 0;
    glGetShaderiv(shader, GL_INFO_LOG_LENGTH, &len);
    if (len > 0 && len < 4096) {
      std::vector<char> buf(static_cast<size_t>(len), '\0');
      glGetShaderInfoLog(shader, len, nullptr, buf.data());
      logLine(std::string("着色器编译失败: ") + buf.data());
    } else {
      logLine("着色器编译失败（无日志）");
    }
    return 0;
  }
  return shader;
}

unsigned int linkProgram(const char *vs, const char *fs, const char *name) {
  const unsigned int v = compileShader(GL_VERTEX_SHADER, vs);
  if (v == 0) {
    return 0;
  }
  const unsigned int f = compileShader(GL_FRAGMENT_SHADER, fs);
  if (f == 0) {
    return 0;
  }
  const unsigned int p = glCreateProgram();
  if (p == 0) {
    return 0;
  }
  glAttachShader(p, v);
  glAttachShader(p, f);
  glLinkProgram(p);
  int linked = 0;
  glGetProgramiv(p, GL_LINK_STATUS, &linked);
  if (linked == 0) {
    logLine(std::string("链接失败: ") + name);
    return 0;
  }
  return p;
}

// ---------------- 资源

bool buildPrograms() {
  gGlassProgram = linkProgram(kGlassVs, kGlassFs, "glass");
  if (gGlassProgram == 0) {
    return false;
  }
  gBlurProgram = linkProgram(kQuadVs, kBlurFs, "blur");
  if (gBlurProgram == 0) {
    return false;
  }

  if (glGenVertexArrays != nullptr && glBindVertexArray != nullptr) {
    glGenVertexArrays(1, &gVao);
  }
  glGenBuffers(1, &gVbo);
  glGenBuffers(1, &gQuadVbo);
  if (gVbo == 0 || gQuadVbo == 0) {
    logLine("创建顶点缓冲失败");
    return false;
  }
  logLine("着色器就绪 glass=" + std::to_string(gGlassProgram) +
          " blur=" + std::to_string(gBlurProgram));
  return true;
}

void destroyTarget(Target &t) {
  if (t.fbo != 0 && glDeleteFramebuffers != nullptr) {
    glDeleteFramebuffers(1, &t.fbo);
  }
  if (t.tex != 0 && glDeleteTextures != nullptr) {
    glDeleteTextures(1, &t.tex);
  }
  t.fbo = 0;
  t.tex = 0;
  t.w = 0;
  t.h = 0;
}

bool createTarget(Target &t, int w, int h, const char *name) {
  if (t.w == w && t.h == h && t.fbo != 0) {
    return true;
  }
  destroyTarget(t);
  if (w <= 0 || h <= 0) {
    return false;
  }
  glGenTextures(1, &t.tex);
  if (t.tex == 0) {
    logLine(std::string("创建纹理失败: ") + name);
    return false;
  }
  glBindTexture(GL_TEXTURE_2D, t.tex);
  glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);
  glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, static_cast<int>(GL_LINEAR));
  glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, static_cast<int>(GL_LINEAR));
  glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, static_cast<int>(GL_CLAMP_TO_EDGE));
  glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, static_cast<int>(GL_CLAMP_TO_EDGE));

  glGenFramebuffers(1, &t.fbo);
  if (t.fbo == 0) {
    logLine(std::string("创建 FBO 失败: ") + name);
    return false;
  }
  glBindFramebuffer(GL_FRAMEBUFFER, t.fbo);
  glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, t.tex, 0);
  const unsigned int status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
  if (status != GL_FRAMEBUFFER_COMPLETE) {
    logLine(std::string("FBO 不完整: ") + name + " status=0x" + std::to_string(status));
    destroyTarget(t);
    return false;
  }
  t.w = w;
  t.h = h;
  return true;
}

bool buildBlurTargets(int vw, int vh) {
  // 场景拷贝保持全尺寸（glCopyTexImage2D 不能缩放），模糊图降到 1/4。
  if (!createTarget(gScene, vw, vh, "scene")) {
    return false;
  }
  // 模糊图用 1/2 分辨率：1/4 时一个输出像素跨 4 个屏幕像素，
  // 采样间距放大后背景会糊成纯色块，看着就不像玻璃了。
  const int bw = vw / 2 > 0 ? vw / 2 : 1;
  const int bh = vh / 2 > 0 ? vh / 2 : 1;
  if (!createTarget(gBlurA, bw, bh, "blurA")) {
    return false;
  }
  if (!createTarget(gBlurB, bw, bh, "blurB")) {
    return false;
  }
  return true;
}

bool flagExists(const std::string &path) {
  if (path.empty()) {
    return false;
  }
  struct stat st {};
  return ::stat(path.c_str(), &st) == 0;
}

void drawFullscreenQuad(unsigned int vbo, unsigned int locNdc, unsigned int locUv) {
  const float verts[16] = {
      -1.0f, -1.0f, 0.0f, 0.0f,
      1.0f,  -1.0f, 1.0f, 0.0f,
      -1.0f, 1.0f,  0.0f, 1.0f,
      1.0f,  1.0f,  1.0f, 1.0f,
  };
  glBindBuffer(GL_ARRAY_BUFFER, vbo);
  glBufferData(GL_ARRAY_BUFFER, static_cast<long>(sizeof(verts)), verts, GL_DYNAMIC_DRAW);
  const int stride = 4 * static_cast<int>(sizeof(float));
  glVertexAttribPointer(locNdc, 2, GL_FLOAT, 0, stride, nullptr);
  glVertexAttribPointer(locUv, 2, GL_FLOAT, 0, stride,
                        reinterpret_cast<const void *>(2 * sizeof(float)));
  glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
}

// 把当前屏幕拷进 gScene，然后做水平 + 垂直两趟模糊，结果留在 gBlurB.tex。
bool prepareBlur(int vw, int vh) {
  if (gBlurBroken) {
    return false;
  }
  if (glCopyTexImage2D == nullptr) {
    gBlurBroken = true;
    logLine("缺少 glCopyTexImage2D，模糊停用");
    return false;
  }
  if (!buildBlurTargets(vw, vh)) {
    gBlurBroken = true;
    return false;
  }

  // 1) 屏幕 → gScene.tex
  // 必须先确保读的是默认帧缓冲：游戏可能正在用离屏 FBO 渲染，
  // 直接在它上面拷贝会拿到中间结果甚至空白。
  if (glBindFramebuffer != nullptr) {
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
  }
  glActiveTexture(GL_TEXTURE0);
  glBindTexture(GL_TEXTURE_2D, gScene.tex);
  glCopyTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, 0, 0, vw, vh, 0);
  if (!checkGl("copyScreen")) {
    gBlurBroken = true;
    logLine("屏幕拷贝失败，模糊停用");
    return false;
  }

  glUseProgram(gBlurProgram);
  glDisable(GL_DEPTH_TEST);
  glDisable(GL_CULL_FACE);
  glDisable(GL_SCISSOR_TEST);
  glDisable(GL_BLEND);

  const int locNdc = glGetAttribLocation(gBlurProgram, "a_ndc");
  const int locUv = glGetAttribLocation(gBlurProgram, "a_uv");
  const int locTex = glGetUniformLocation(gBlurProgram, "u_tex");
  const int locTexel = glGetUniformLocation(gBlurProgram, "u_texel");
  const int locDir = glGetUniformLocation(gBlurProgram, "u_dir");
  if (locNdc < 0 || locUv < 0 || locTex < 0 || locTexel < 0 || locDir < 0) {
    gBlurBroken = true;
    logLine("模糊着色器接口定位失败");
    return false;
  }
  glEnableVertexAttribArray(static_cast<unsigned int>(locNdc));
  glEnableVertexAttribArray(static_cast<unsigned int>(locUv));
  glUniform1i(locTex, 0);

  // 2) 水平：gScene → gBlurA
  glBindFramebuffer(GL_FRAMEBUFFER, gBlurA.fbo);
  glViewport(0, 0, gBlurA.w, gBlurA.h);
  glBindTexture(GL_TEXTURE_2D, gScene.tex);
  // texel 必须按【输出】尺寸给。按输入（全屏）给的话，5 抽头只覆盖
  // ±3.2 个全屏像素，而一个输出像素就是 4 个屏幕像素，等于没糊。
  glUniform2f(locTexel, 1.0f / static_cast<float>(gBlurA.w),
              1.0f / static_cast<float>(gBlurA.h));
  glUniform2f(locDir, 1.0f, 0.0f);
  drawFullscreenQuad(gQuadVbo, static_cast<unsigned int>(locNdc),
                     static_cast<unsigned int>(locUv));

  // 3) 垂直：gBlurA → gBlurB
  glBindFramebuffer(GL_FRAMEBUFFER, gBlurB.fbo);
  glViewport(0, 0, gBlurB.w, gBlurB.h);
  glBindTexture(GL_TEXTURE_2D, gBlurA.tex);
  glUniform2f(locTexel, 1.0f / static_cast<float>(gBlurB.w),
              1.0f / static_cast<float>(gBlurB.h));
  glUniform2f(locDir, 0.0f, 1.0f);
  drawFullscreenQuad(gQuadVbo, static_cast<unsigned int>(locNdc),
                     static_cast<unsigned int>(locUv));

  if (!checkGl("blurPass")) {
    gBlurBroken = true;
    return false;
  }
  return true;
}

void drawOne(const RectCmd &cmd, int vw, int vh, bool useBlur) {
  if (cmd.w <= 0.0f || cmd.h <= 0.0f) {
    return;
  }
  const float hw = cmd.w * 0.5f;
  const float hh = cmd.h * 0.5f;
  float radius = cmd.radius < 0.0f ? 0.0f : cmd.radius;
  const float limit = (hw < hh ? hw : hh);
  if (radius > limit) {
    radius = limit;
  }
  // 有阴影时把四边形向外扩，给阴影留出绘制空间。
  const float pad = cmd.shadow > 0.0f ? cmd.shadow * 3.0f : 0.0f;
  const float cx = cmd.x + hw;
  const float cy = cmd.y + hh;

  const float verts[16] = {
      cmd.x - pad,     cmd.y - pad,     -hw - pad, -hh - pad,
      cmd.x + cmd.w + pad, cmd.y - pad,  hw + pad, -hh - pad,
      cmd.x - pad,     cmd.y + cmd.h + pad, -hw - pad, hh + pad,
      cmd.x + cmd.w + pad, cmd.y + cmd.h + pad, hw + pad, hh + pad,
  };
  (void)cx;
  (void)cy;

  auto lin = [](std::uint32_t c) {
    return static_cast<float>(c & 0xFF) / 255.0f;
  };
  auto ch = [](std::uint32_t c, int shift) {
    return static_cast<float>((c >> shift) & 0xFF) / 255.0f;
  };

  const int locViewport = glGetUniformLocation(gGlassProgram, "u_viewport");
  const int locHalf = glGetUniformLocation(gGlassProgram, "u_half");
  const int locRadius = glGetUniformLocation(gGlassProgram, "u_radius");
  const int locShadow = glGetUniformLocation(gGlassProgram, "u_shadow");
  const int locTop = glGetUniformLocation(gGlassProgram, "u_top");
  const int locBottom = glGetUniformLocation(gGlassProgram, "u_bottom");
  const int locBlur = glGetUniformLocation(gGlassProgram, "u_blur");
  const int locUseBlur = glGetUniformLocation(gGlassProgram, "u_useBlur");

  glUniform2f(locViewport, static_cast<float>(vw), static_cast<float>(vh));
  glUniform2f(locHalf, hw, hh);
  glUniform1f(locRadius, radius);
  glUniform1f(locShadow, cmd.shadow);
  glUniform4f(locTop, ch(cmd.top, 16), ch(cmd.top, 8), lin(cmd.top), ch(cmd.top, 24));
  glUniform4f(locBottom, ch(cmd.bottom, 16), ch(cmd.bottom, 8), lin(cmd.bottom),
              ch(cmd.bottom, 24));
  glUniform1i(locBlur, 0);
  glUniform1f(locUseBlur, useBlur ? 1.0f : 0.0f);

  glBindBuffer(GL_ARRAY_BUFFER, gVbo);
  glBufferData(GL_ARRAY_BUFFER, static_cast<long>(sizeof(verts)), verts, GL_DYNAMIC_DRAW);

  const int locPos = glGetAttribLocation(gGlassProgram, "a_pos");
  const int locLocal = glGetAttribLocation(gGlassProgram, "a_local");
  const int stride = 4 * static_cast<int>(sizeof(float));
  glVertexAttribPointer(static_cast<unsigned int>(locPos), 2, GL_FLOAT, 0, stride, nullptr);
  glVertexAttribPointer(static_cast<unsigned int>(locLocal), 2, GL_FLOAT, 0, stride,
                        reinterpret_cast<const void *>(2 * sizeof(float)));
  glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
}

void drawFrame() {
  if (gShutdown.load()) {
    return;
  }

  static int flagTick = 0;
  static bool flagOn = false;
  static bool blurOn = false;
  if (flagTick++ % 30 == 0) {
    flagOn = flagExists(gFlagPath);
    blurOn = flagExists(gBlurFlagPath);
  }
  if (!flagOn) {
    return;
  }

  if (!gResourcesOk.load()) {
    if (!buildPrograms()) {
      return;
    }
    gResourcesOk.store(true);
  }

  {
    std::lock_guard<std::mutex> lock(gQueueMutex);
    gWorking.swap(gPending);
  }

  int viewport[4] = {0, 0, 0, 0};
  glGetIntegerv(GL_VIEWPORT, viewport);
  const int vw = viewport[2];
  const int vh = viewport[3];
  if (vw <= 0 || vh <= 0) {
    gWorking.clear();
    return;
  }

  bool demo = false;
  if (gWorking.empty()) {
    demo = true;
    RectCmd card;
    card.w = static_cast<float>(vw) * 0.62f;
    card.h = card.w * 0.42f;
    card.x = (static_cast<float>(vw) - card.w) * 0.5f;
    card.y = static_cast<float>(vh) * 0.28f;
    card.radius = 26.0f;
    card.shadow = 18.0f;
    card.top = 0x261E2E42;   // 约 15% 不透明
    card.bottom = 0x33111C2A; // 约 20%
    gWorking.push_back(card);
  }

  // ---- 保存状态
  int prevProgram = 0;
  int prevFbo = 0;
  int prevBlendSrc = 0;
  int prevBlendDst = 0;
  int prevVp[4] = {0, 0, 0, 0};
  glGetIntegerv(GL_CURRENT_PROGRAM, &prevProgram);
  glGetIntegerv(GL_FRAMEBUFFER_BINDING, &prevFbo);
  glGetIntegerv(GL_BLEND_SRC_RGB, &prevBlendSrc);
  glGetIntegerv(GL_BLEND_DST_RGB, &prevBlendDst);
  glGetIntegerv(GL_VIEWPORT, prevVp);
  const unsigned char wasBlend = glIsEnabled(GL_BLEND);
  const unsigned char wasDepth = glIsEnabled(GL_DEPTH_TEST);
  const unsigned char wasCull = glIsEnabled(GL_CULL_FACE);
  const unsigned char wasScissor = glIsEnabled(GL_SCISSOR_TEST);

  bool drewBlur = false;
  if (blurOn && !gBlurBroken) {
    drewBlur = prepareBlur(vw, vh);
    // 模糊把 FBO 和 viewport 都改了，这里统一回到屏幕。
    if (glBindFramebuffer != nullptr) {
      glBindFramebuffer(GL_FRAMEBUFFER, 0);
    }
    glViewport(0, 0, vw, vh);
  } else if (prevFbo != 0 && glBindFramebuffer != nullptr) {
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
  }

  glDisable(GL_DEPTH_TEST);
  glDisable(GL_CULL_FACE);
  glDisable(GL_SCISSOR_TEST);
  glEnable(GL_BLEND);
  glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);

  if (gVao != 0 && glBindVertexArray != nullptr) {
    glBindVertexArray(gVao);
  }
  glUseProgram(gGlassProgram);
  glActiveTexture(GL_TEXTURE0);
  glBindTexture(GL_TEXTURE_2D, drewBlur ? gBlurB.tex : 0);

  const int locPos = glGetAttribLocation(gGlassProgram, "a_pos");
  const int locLocal = glGetAttribLocation(gGlassProgram, "a_local");
  glEnableVertexAttribArray(static_cast<unsigned int>(locPos));
  glEnableVertexAttribArray(static_cast<unsigned int>(locLocal));

  int drawn = 0;
  for (const RectCmd &cmd : gWorking) {
    drawOne(cmd, vw, vh, drewBlur);
    ++drawn;
  }
  gWorking.clear();

  // ---- 还原
  if (glDisableVertexAttribArray != nullptr) {
    glDisableVertexAttribArray(static_cast<unsigned int>(locPos));
    glDisableVertexAttribArray(static_cast<unsigned int>(locLocal));
  }
  glUseProgram(static_cast<unsigned int>(prevProgram));
  glBindTexture(GL_TEXTURE_2D, 0);
  glBlendFunc(static_cast<unsigned int>(prevBlendSrc), static_cast<unsigned int>(prevBlendDst));
  if (wasBlend == 0) {
    glDisable(GL_BLEND);
  } else {
    glEnable(GL_BLEND);
  }
  if (wasDepth != 0) {
    glEnable(GL_DEPTH_TEST);
  }
  if (wasCull != 0) {
    glEnable(GL_CULL_FACE);
  }
  if (wasScissor != 0) {
    glEnable(GL_SCISSOR_TEST);
  }
  glViewport(prevVp[0], prevVp[1], prevVp[2], prevVp[3]);
  if (prevFbo != 0 && glBindFramebuffer != nullptr) {
    glBindFramebuffer(GL_FRAMEBUFFER, static_cast<unsigned int>(prevFbo));
  }
  if (gVao != 0 && glBindVertexArray != nullptr) {
    glBindVertexArray(0);
  }

  gStats.frameIndex++;
  gStats.cmdsDrawn = drawn;
  gStats.viewportW = vw;
  gStats.viewportH = vh;
  gStats.resourcesOk = true;
  gStats.flagOn = true;
  gStats.cmdsSubmitted = demo ? 1 : gStats.cmdsSubmitted;

  if (gStats.frameIndex % 200 == 0) {
    logLine("诊断: 帧=" + std::to_string(gStats.frameIndex) +
            " 绘制=" + std::to_string(drawn) + " 视口=" + std::to_string(vw) + "x" +
            std::to_string(vh) + " 模糊=" + (drewBlur ? "1" : "0") +
            " 禁用=" + (gBlurBroken ? "1" : "0"));
  }
}

using SwapFn = int (*)(void *, void *);

int swapDetour(void *dpy, void *surface) {
  if (gOrigSwap == nullptr) {
    return 1;
  }
  drawFrame();
  return reinterpret_cast<SwapFn>(gOrigSwap)(dpy, surface);
}

} // namespace

bool install(const std::string &logPath, const std::string &flagPath) {
  if (gHooked.load()) {
    return true;
  }
  gFlagPath = flagPath;
  gBlurFlagPath = flagPath + "_blur";
  gLog = std::fopen(logPath.c_str(), "w");
  logLine("=== 自研 2D 渲染器 v2（SDF + 玻璃）===");

  bindGl(glCreateShader, "glCreateShader");
  bindGl(glShaderSource, "glShaderSource");
  bindGl(glCompileShader, "glCompileShader");
  bindGl(glGetShaderiv, "glGetShaderiv");
  bindGl(glGetShaderInfoLog, "glGetShaderInfoLog");
  bindGl(glCreateProgram, "glCreateProgram");
  bindGl(glAttachShader, "glAttachShader");
  bindGl(glLinkProgram, "glLinkProgram");
  bindGl(glGetProgramiv, "glGetProgramiv");
  bindGl(glUseProgram, "glUseProgram");
  bindGl(glGetUniformLocation, "glGetUniformLocation");
  bindGl(glUniform1f, "glUniform1f");
  bindGl(glUniform1i, "glUniform1i");
  bindGl(glUniform2f, "glUniform2f");
  bindGl(glUniform4f, "glUniform4f");
  bindGl(glGenBuffers, "glGenBuffers");
  bindGl(glBindBuffer, "glBindBuffer");
  bindGl(glBufferData, "glBufferData");
  bindGl(glGetAttribLocation, "glGetAttribLocation");
  bindGl(glEnableVertexAttribArray, "glEnableVertexAttribArray");
  bindGl(glDisableVertexAttribArray, "glDisableVertexAttribArray");
  bindGl(glVertexAttribPointer, "glVertexAttribPointer");
  bindGl(glDrawArrays, "glDrawArrays");
  bindGl(glEnable, "glEnable");
  bindGl(glDisable, "glDisable");
  bindGl(glBlendFunc, "glBlendFunc");
  bindGl(glViewport, "glViewport");
  bindGl(glGetIntegerv, "glGetIntegerv");
  bindGl(glIsEnabled, "glIsEnabled");
  bindGl(glBindFramebuffer, "glBindFramebuffer");
  bindGl(glGenFramebuffers, "glGenFramebuffers");
  bindGl(glFramebufferTexture2D, "glFramebufferTexture2D");
  bindGl(glCheckFramebufferStatus, "glCheckFramebufferStatus");
  bindGl(glDeleteFramebuffers, "glDeleteFramebuffers");
  bindGl(glGenVertexArrays, "glGenVertexArrays");
  bindGl(glBindVertexArray, "glBindVertexArray");
  bindGl(glGenTextures, "glGenTextures");
  bindGl(glBindTexture, "glBindTexture");
  bindGl(glTexImage2D, "glTexImage2D");
  bindGl(glTexParameteri, "glTexParameteri");
  bindGl(glActiveTexture, "glActiveTexture");
  bindGl(glDeleteTextures, "glDeleteTextures");
  bindGl(glCopyTexImage2D, "glCopyTexImage2D");
  bindGl(glGetError, "glGetError");

  const bool coreOk = glCreateShader && glShaderSource && glCompileShader && glGetShaderiv &&
                      glCreateProgram && glAttachShader && glLinkProgram && glGetProgramiv &&
                      glUseProgram && glGetUniformLocation && glUniform1f && glUniform1i &&
                      glUniform2f && glUniform4f && glGenBuffers && glBindBuffer &&
                      glBufferData && glGetAttribLocation && glEnableVertexAttribArray &&
                      glVertexAttribPointer && glDrawArrays && glEnable && glDisable &&
                      glBlendFunc && glGetIntegerv && glIsEnabled;
  const bool fboOk = glBindFramebuffer && glGenFramebuffers && glFramebufferTexture2D &&
                     glCheckFramebufferStatus && glGenTextures && glBindTexture &&
                     glTexImage2D && glTexParameteri && glActiveTexture && glCopyTexImage2D;
  logLine(std::string("GL 函数: core=") + (coreOk ? "1" : "0") +
          " fbo=" + (fboOk ? "1" : "0") +
          " vao=" + (glGenVertexArrays != nullptr ? "1" : "0"));
  if (!coreOk) {
    logLine("缺少必要 GL 函数，放弃安装");
    return false;
  }
  if (!fboOk) {
    // 没有 FBO 也能画，只是没有玻璃模糊。
    gBlurBroken = true;
    logLine("缺少 FBO 相关函数，玻璃模糊将不可用");
  }

  void *egl = dlopen("libEGL.so", RTLD_NOW);
  void *swap = egl != nullptr ? dlsym(egl, "eglSwapBuffers") : nullptr;
  if (swap == nullptr) {
    swap = dlsym(RTLD_DEFAULT, "eglSwapBuffers");
  }
  if (swap == nullptr) {
    logLine("找不到 eglSwapBuffers");
    return false;
  }

  void *preloader = dlopen("libpreloader.so", RTLD_NOW | RTLD_NOLOAD);
  using HookFn = int (*)(void *, void *, void **, int);
  HookFn hookFn =
      preloader != nullptr
          ? reinterpret_cast<HookFn>(
                dlsym(preloader, "_ZN2pl6memory4hookEPvS1_PS1_NS0_12HookPriorityE"))
          : nullptr;
  if (hookFn == nullptr) {
    logLine("pl::memory::hook 不可用，放弃");
    return false;
  }

  const int rc = hookFn(swap, reinterpret_cast<void *>(&swapDetour),
                        reinterpret_cast<void **>(&gOrigSwap), 200);
  logLine("hook eglSwapBuffers: rc=" + std::to_string(rc) + " orig=" +
          (gOrigSwap != nullptr ? "1" : "0"));
  if (gOrigSwap == nullptr) {
    logLine("未拿到原函数指针，不启用");
    return false;
  }
  gHooked.store(true);
  logLine("已挂上 eglSwapBuffers 开关=" + gFlagPath + " 模糊开关=" + gBlurFlagPath);
  return true;
}

void shutdown() {
  if (!gHooked.exchange(false)) {
    return;
  }
  gShutdown.store(true);
  std::lock_guard<std::mutex> lock(gLogMutex);
  if (gLog != nullptr) {
    std::fclose(gLog);
    gLog = nullptr;
  }
}

bool hooked() { return gHooked.load(); }

bool ready() { return gResourcesOk.load(); }

void submit(const std::vector<RectCmd> &cmds) {
  std::lock_guard<std::mutex> lock(gQueueMutex);
  gPending = cmds;
}

void clear() {
  std::lock_guard<std::mutex> lock(gQueueMutex);
  gPending.clear();
}

FrameStats stats() { return gStats; }

} // namespace gfx2d
} // namespace musicmod