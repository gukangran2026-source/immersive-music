#include "GLProbe.hpp"

#include <atomic>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <dlfcn.h>
#include <mutex>
#include <string>
#include <unordered_map>
#include <unordered_set>
#include <vector>

namespace musicmod {
namespace {

using GetIntegervFn = void (*)(unsigned, int *);
using GetProgramivFn = void (*)(unsigned, unsigned, int *);
using GetActiveUniformFn = void (*)(unsigned, unsigned, int, int *, int *,
                                    unsigned *, char *);
using GetUniformfvFn = void (*)(unsigned, int, float *);
using GetUniformLocationFn = int (*)(unsigned, const char *);
using UseProgramFn = void (*)(unsigned);
using GetActiveUniformBlockNameFn = void (*)(unsigned, unsigned, int, int *,
                                             char *);

constexpr unsigned kCurrentProgram = 0x8B8D;
constexpr unsigned kActiveUniforms = 0x8B86;
constexpr unsigned kActiveUniformMaxLength = 0x8B87;
constexpr unsigned kActiveUniformBlocks = 0x8A36;
constexpr unsigned kFloat = 0x1406;
constexpr unsigned kFloatVec2 = 0x8B50;
constexpr unsigned kFloatVec3 = 0x8B51;
constexpr unsigned kFloatVec4 = 0x8B52;
constexpr unsigned kFloatMat3 = 0x8B5B;
constexpr unsigned kFloatMat4 = 0x8B5C;

GetIntegervFn gGetIntegerv = nullptr;
GetProgramivFn gGetProgramiv = nullptr;
GetActiveUniformFn gGetActiveUniform = nullptr;
GetUniformfvFn gGetUniformfv = nullptr;
GetUniformLocationFn gGetUniformLocation = nullptr;
GetActiveUniformBlockNameFn gGetBlockName = nullptr;
UseProgramFn gOrigUseProgram = nullptr;

std::mutex gLogMutex;
FILE *gLog = nullptr;
std::mutex gRegistryMutex;
std::unordered_set<unsigned> gSeen;
std::atomic<int> gFrame{0};
std::atomic<bool> gEnabled{false};
std::atomic<bool> gDone{false};

void logLine(const std::string &text) {
  std::lock_guard<std::mutex> lock(gLogMutex);
  if (gLog == nullptr) {
    return;
  }
  std::fwrite(text.data(), 1, text.size(), gLog);
  std::fflush(gLog);
}

std::string lowerCopy(const std::string &s) {
  std::string out = s;
  for (char &c : out) {
    if (c >= 'A' && c <= 'Z') {
      c = static_cast<char>(c - 'A' + 'a');
    }
  }
  return out;
}

std::string vecText(const float *v, int n) {
  char buf[256];
  std::string out = "[";
  for (int i = 0; i < n; ++i) {
    std::snprintf(buf, sizeof(buf), i == 0 ? "%.4f" : ", %.4f", v[i]);
    out += buf;
  }
  out += "]";
  return out;
}

std::string matText(const float *m) {
  char buf[512];
  std::snprintf(buf, sizeof(buf),
                "[%.4f %.4f %.4f %.4f | %.4f %.4f %.4f %.4f | %.4f %.4f %.4f "
                "%.4f | %.4f %.4f %.4f %.4f]",
                m[0], m[1], m[2], m[3], m[4], m[5], m[6], m[7], m[8], m[9],
                m[10], m[11], m[12], m[13], m[14], m[15]);
  return std::string(buf);
}

// 把一个程序的全部 uniform 连同值写入日志（每个程序只做一次）。
void registerProgram(unsigned prog) {
  {
    std::lock_guard<std::mutex> lock(gRegistryMutex);
    if (gSeen.count(prog) != 0) {
      return;
    }
    gSeen.insert(prog);
  }
  int count = 0;
  int maxLen = 0;
  gGetProgramiv(prog, kActiveUniforms, &count);
  gGetProgramiv(prog, kActiveUniformMaxLength, &maxLen);
  if (maxLen <= 0 || maxLen > 255) {
    maxLen = 255;
  }
  int blocks = 0;
  gGetProgramiv(prog, kActiveUniformBlocks, &blocks);
  if (blocks < 0) {
    blocks = 0;
  }

  std::string out = "=== 程序 " + std::to_string(prog) + " uniform=" +
                    std::to_string(count) + " 块=" + std::to_string(blocks) +
                    " ===\n";
  // 若有 uniform block，把块名也写出来（判断是否走 UBO）。
  if (blocks > 0 && gGetBlockName != nullptr) {
    char blockName[260];
    for (int i = 0; i < blocks && i < 8; ++i) {
      int len = 0;
      std::memset(blockName, 0, sizeof(blockName));
      gGetBlockName(prog, static_cast<unsigned>(i), sizeof(blockName) - 1, &len,
                    blockName);
      out += "  块[" + std::to_string(i) + "] " + std::string(blockName) + "\n";
    }
  }

  char name[260];
  for (int i = 0; i < count && i < 64; ++i) {
    int size = 0;
    int len = 0;
    unsigned type = 0;
    std::memset(name, 0, sizeof(name));
    gGetActiveUniform(prog, static_cast<unsigned>(i), maxLen, &len, &size,
                      &type, name);
    const int loc = gGetUniformLocation(prog, name);
    if (loc < 0) {
      continue;
    }
    const std::string low = lowerCopy(name);
    const bool focus = low.find("cam") != std::string::npos ||
                       low.find("pos") != std::string::npos ||
                       low.find("origin") != std::string::npos ||
                       low.find("eye") != std::string::npos ||
                       low.find("view") != std::string::npos ||
                       low.find("chunk") != std::string::npos;
    float v[16];
    std::memset(v, 0, sizeof(v));
    std::string value;
    if (type == kFloatMat4) {
      gGetUniformfv(prog, loc, v);
      value = "mat4 " + matText(v);
    } else if (type == kFloatMat3) {
      value = "mat3";
    } else if (type == kFloatVec4) {
      gGetUniformfv(prog, loc, v);
      value = "vec4 " + vecText(v, 4);
    } else if (type == kFloatVec3) {
      gGetUniformfv(prog, loc, v);
      value = "vec3 " + vecText(v, 3);
    } else if (type == kFloatVec2) {
      gGetUniformfv(prog, loc, v);
      value = "vec2 " + vecText(v, 2);
    } else if (type == kFloat) {
      gGetUniformfv(prog, loc, v);
      value = "float " + vecText(v, 1);
    } else {
      char buf[64];
      std::snprintf(buf, sizeof(buf), "type=0x%x size=%d", type, size);
      value = buf;
    }
    out += "  " + std::string(focus ? "*" : "") + name + " " + value + "\n";
  }
  logLine(out);
}

void useProgramDetour(unsigned prog) {
  if (gOrigUseProgram == nullptr) {
    return;
  }
  if (gEnabled.load(std::memory_order_relaxed) &&
      !gDone.load(std::memory_order_relaxed) && prog != 0) {
    registerProgram(prog);
  }
  gOrigUseProgram(prog);
}

// 用一个独立的假 swap 计时：靠 eglSwapBuffers 推进帧数。
using EglSwapBuffersFn = int (*)(void *, void *);
EglSwapBuffersFn gOrigSwap = nullptr;

int swapDetour(void *dpy, void *surface) {
  if (gOrigSwap == nullptr) {
    return 1;
  }
  if (gEnabled.load(std::memory_order_relaxed)) {
    const int frame = gFrame.fetch_add(1);
    if (frame >= 600) {
      gDone.store(true);
      logLine("采样结束（已覆盖 600 帧内出现的全部着色器）\n");
    }
  }
  return gOrigSwap(dpy, surface);
}

} // namespace

void startGlProbe(const std::string &logPath) {
  if (gEnabled.load()) {
    return;
  }
  gLog = std::fopen(logPath.c_str(), "w");
  logLine("=== GL 探测开始（v3：枚举全部着色器 uniform）===\n");

  void *egl = dlopen("libEGL.so", RTLD_NOW);
  void *gles = dlopen("libGLESv2.so", RTLD_NOW);
  void *swap = egl != nullptr ? dlsym(egl, "eglSwapBuffers") : nullptr;
  void *useProgram = gles != nullptr ? dlsym(gles, "glUseProgram") : nullptr;
  if (gles != nullptr) {
    gGetIntegerv =
        reinterpret_cast<GetIntegervFn>(dlsym(gles, "glGetIntegerv"));
    gGetProgramiv =
        reinterpret_cast<GetProgramivFn>(dlsym(gles, "glGetProgramiv"));
    gGetActiveUniform =
        reinterpret_cast<GetActiveUniformFn>(dlsym(gles, "glGetActiveUniform"));
    gGetUniformfv =
        reinterpret_cast<GetUniformfvFn>(dlsym(gles, "glGetUniformfv"));
    gGetUniformLocation = reinterpret_cast<GetUniformLocationFn>(
        dlsym(gles, "glGetUniformLocation"));
    gGetBlockName = reinterpret_cast<GetActiveUniformBlockNameFn>(
        dlsym(gles, "glGetActiveUniformBlockName"));
  }
  logLine("函数: swap=" + std::to_string(swap != nullptr ? 1 : 0) +
          " useProgram=" + std::to_string(useProgram != nullptr ? 1 : 0) +
          " getProgramiv=" + std::to_string(gGetProgramiv != nullptr ? 1 : 0) +
          " getActiveUniform=" +
          std::to_string(gGetActiveUniform != nullptr ? 1 : 0) +
          " getUniformfv=" + std::to_string(gGetUniformfv != nullptr ? 1 : 0) +
          " getUniformLocation=" +
          std::to_string(gGetUniformLocation != nullptr ? 1 : 0) +
          " blockName=" + std::to_string(gGetBlockName != nullptr ? 1 : 0) +
          "\n");

  if (swap == nullptr || useProgram == nullptr || gGetProgramiv == nullptr ||
      gGetActiveUniform == nullptr || gGetUniformLocation == nullptr) {
    logLine("缺少必要 GL 函数，放弃探测\n");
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
    logLine("pl::memory::hook 不可用，放弃探测\n");
    return;
  }

  const int rc1 = hookFn(swap, reinterpret_cast<void *>(&swapDetour),
                         reinterpret_cast<void **>(&gOrigSwap), 200);
  const int rc2 = hookFn(useProgram, reinterpret_cast<void *>(&useProgramDetour),
                         reinterpret_cast<void **>(&gOrigUseProgram), 200);
  logLine("hook: swap rc=" + std::to_string(rc1) +
          " orig=" + std::to_string(gOrigSwap != nullptr ? 1 : 0) +
          " / useProgram rc=" + std::to_string(rc2) +
          " orig=" + std::to_string(gOrigUseProgram != nullptr ? 1 : 0) + "\n");
  if (gOrigSwap != nullptr && gOrigUseProgram != nullptr) {
    gEnabled.store(true);
    logLine("探测已启动，开始登记着色器\n");
  } else {
    logLine("未拿到原函数指针，不启用（避免黑屏）\n");
  }
}

void stopGlProbe() {
  if (!gEnabled.exchange(false)) {
    return;
  }
  void *egl = dlopen("libEGL.so", RTLD_NOW | RTLD_NOLOAD);
  void *gles = dlopen("libGLESv2.so", RTLD_NOW | RTLD_NOLOAD);
  void *swap = egl != nullptr ? dlsym(egl, "eglSwapBuffers") : nullptr;
  void *useProgram = gles != nullptr ? dlsym(gles, "glUseProgram") : nullptr;
  void *preloader = dlopen("libpreloader.so", RTLD_NOW | RTLD_NOLOAD);
  using UnhookFn = bool (*)(void *, void *);
  UnhookFn unhookFn =
      preloader != nullptr
          ? reinterpret_cast<UnhookFn>(
                dlsym(preloader, "_ZN2pl6memory6unhookEPvS1_"))
          : nullptr;
  if (unhookFn != nullptr) {
    if (swap != nullptr) {
      unhookFn(swap, reinterpret_cast<void *>(&swapDetour));
    }
    if (useProgram != nullptr) {
      unhookFn(useProgram, reinterpret_cast<void *>(&useProgramDetour));
    }
  }
  std::lock_guard<std::mutex> lock(gLogMutex);
  if (gLog != nullptr) {
    std::fclose(gLog);
    gLog = nullptr;
  }
}

} // namespace musicmod