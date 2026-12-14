#include <android/log.h>
#include <dirent.h>
#include <dlfcn.h>
#include <unistd.h>
#include <atomic>
#include <algorithm>
#include <cmath>
#include <cstdlib>
#include <cstdio>
#include <cstring>
#include <chrono>
#include <condition_variable>
#include <filesystem>
#include <fstream>
#include <iterator>
#include <memory>
#include <mutex>
#include <set>
#include <string>
#include <system_error>
#include <thread>
#include <vector>

#include "AudioEngine.hpp"
#include "AudioPlayer.hpp"
#include "Gfx2D.hpp"
#include "WorldDraw.hpp"
#include "JavaBridge.hpp"
#include "WebUi.hpp"
#include "LoginWeb.hpp"
#include "WorldDraw.hpp"
#include "WorldMesh.hpp"
#include "FontPick.hpp"
#include "HudUi.hpp"
#include "CryptoBridge.hpp"
#include "HttpClient.hpp"
#include "PlaylistProvider.hpp"
#include "KugouProvider.hpp"
#include "KugouWebProvider.hpp"
#include "LocalProvider.hpp"
#include "QqProvider.hpp"
#include "NeteaseProvider.hpp"
#include "RenderHook.hpp"
#include "pl/Mod.hpp"

namespace {
constexpr const char *kTag = "MusicMod";
constexpr const char *kVersion = "0.4.0";

// ---- WebView 主线程挂载重试 ----
// 主菜单阶段拿到的往往只有加载页 Activity，那里不能建 WebView：
// 加载页会随启动流程销毁，而且 WebView 首次初始化要加载整个 provider，
// 压在这条路径上会卡住加载画面。
// 进入世界后 NormalTick 在主线程触发，那是唯一能安全执行 addContentView
// 的时机（纯 JNI 造不出 Runnable，没法自行 post 到主线程）。
JavaVM *gTickJvm = nullptr;
std::string gTickHtml;
std::string gTickLogPath;
bool gTickArmed = false;

void onGameTick() {
  // 每个 tick 都把排队中的 JS 发出去。
  // 这是唯一确认跑在游戏主线程的周期性入口 —— WebView 的
  // evaluateJavascript 只能在主线程调，工作线程推过来的东西全在队列里等它。
  musicmod::webui::flushPending();

  // 前几帧确认线程身份。这条一旦显示「非主线程」，
  // 说明 WorldMesh 的 NormalTick 并不在 UI 线程上，
  // 队列投递这条路就不成立，得换方案。
  {
    static int probe = 0;
    if (probe < 3) {
      probe++;
      __android_log_print(
          ANDROID_LOG_INFO, kTag, "游戏 tick 线程 tid=%d pid=%d %s",
          static_cast<int>(::gettid()), static_cast<int>(::getpid()),
          (::gettid() == ::getpid()) ? "主线程" : "非主线程");
    }
  }

  if (!gTickArmed) {
    return;
  }
  // 每 40 tick（约 2 秒）试一次，避免每次 tick 都做反射查询。
  static int counter = 0;
  if ((counter++ % 40) != 0) {
    return;
  }
  if (musicmod::webui::installed() || gTickJvm == nullptr || gTickHtml.empty()) {
    gTickArmed = false;
    return;
  }
  JNIEnv *env = nullptr;
  if (gTickJvm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK) {
    return;
  }
  jobject activity = musicmod::findCurrentActivity(env);
  if (activity == nullptr) {
    return;
  }
  const bool ok =
      musicmod::webui::install(env, activity, gTickHtml, 0.53f, gTickLogPath);
  if (ok) {
    __android_log_print(ANDROID_LOG_INFO, kTag, "tick 重试: HTML UI 挂载成功");
    gTickArmed = false;
  }
  env->DeleteGlobalRef(activity);
}

// 启动后等待游戏进入稳定状态的延时，单位秒。
constexpr int kStartDelaySeconds = 10;
// 主菜单阶段不播放。世界是否已加载不能靠计时猜，改用下面 worldLoaded() 判断。
// 世界加载后最多再等这么久仍未检测到，就放弃自动播放，避免误在菜单里发声。
constexpr int kWorldWaitSeconds = 600;
// 主循环节拍，界面刷新用它保证跟手。50 毫秒在手机上明显发涩，改成 16 毫秒。
constexpr int kTickMs = 16;
// 每几拍轮询一次播放器状态。节拍变快后同步间隔也缩短，状态跟得更紧。
// 引擎位置同步间隔。原来是 10（约 166ms），逐词歌词在变速、密集段落
// 里会明显落后；降到 5（约 83ms）让外推的起点更近。
// 每次同步是一次 getCurrentPosition 的 JNI 调用，频率翻倍的代价可接受。
constexpr int kEngineTickTicks = 5;

// base64 解码：忽略换行与非法字符，遇到 '=' 结束。
int base64Value(char c) {
  if (c >= 'A' && c <= 'Z') {
    return c - 'A';
  }
  if (c >= 'a' && c <= 'z') {
    return c - 'a' + 26;
  }
  if (c >= '0' && c <= '9') {
    return c - '0' + 52;
  }
  if (c == '+') {
    return 62;
  }
  if (c == '/') {
    return 63;
  }
  return -1;
}

std::vector<unsigned char> base64Decode(const std::string &text) {
  std::vector<unsigned char> out;
  out.reserve(text.size() * 3 / 4 + 4);
  int buffer = 0;
  int bits = 0;
  for (char c : text) {
    if (c == '=') {
      break;
    }
    const int value = base64Value(c);
    if (value < 0) {
      continue;
    }
    buffer = (buffer << 6) | value;
    bits += 6;
    if (bits >= 8) {
      bits -= 8;
      out.push_back(static_cast<unsigned char>((buffer >> bits) & 0xFF));
    }
  }
  return out;
}

// 世界存档的 LevelDB 文件只在真正加载世界时才会被游戏打开。
// 主菜单不碰这些句柄，因此用它判断是否已进入世界，比按时间猜可靠。
// 记录最后一次命中的判据：1=单人的 db 句柄，2=联机的普通文件。
// 只用于日志，便于下次一眼看出走的是哪条路。
std::atomic<int> sWorldGate{0};

// 宿主主菜单状态。返回 1=主菜单显示 0=没显示 -1=接口不可用。
//
// 为什么要单独实现一份：worldLoaded() 是自由函数，拿不到 main 里的 mUi，
// 而 mUi 的 menuChecker 是私有成员。这里用全局 gTickJvm 直接调同一个
// Java 接口（org.levimc.launcher.preloader.PreloaderInput.isShowingMenu）。
//
// 返回 -1 而不是 false 是为了区分「接口说没显示菜单」和「接口根本拿不到」：
// 前者可以当作「在游戏内」的证据，后者不能，否则主菜单会误显示整个模组。
int hostMenuState() {
  if (gTickJvm == nullptr) {
    return -1;
  }
  JNIEnv *env = nullptr;
  bool attached = false;
  if (gTickJvm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) !=
      JNI_OK) {
    if (gTickJvm->AttachCurrentThread(&env, nullptr) != JNI_OK) {
      return -1;
    }
    attached = true;
  }
  int state = -1;
  jclass cls = env->FindClass("org/levimc/launcher/preloader/PreloaderInput");
  if (cls != nullptr) {
    jmethodID method = env->GetStaticMethodID(cls, "isShowingMenu", "()Z");
    if (method != nullptr) {
      state = (env->CallStaticBooleanMethod(cls, method) == JNI_TRUE) ? 1 : 0;
    }
    env->DeleteLocalRef(cls);
  }
  if (env->ExceptionCheck()) {
    env->ExceptionClear();
  }
  if (attached) {
    gTickJvm->DetachCurrentThread();
  }
  return state;
}

bool worldLoaded() {
  DIR *dir = opendir("/proc/self/fd");
  if (dir == nullptr) {
    return false;
  }
  bool found = false;
  char link[64];
  char target[512];
  while (dirent *ent = readdir(dir)) {
    if (ent->d_name[0] == '.') {
      continue;
    }
    std::snprintf(link, sizeof(link), "/proc/self/fd/%s", ent->d_name);
    const ssize_t n = readlink(link, target, sizeof(target) - 1);
    if (n <= 0) {
      continue;
    }
    target[n] = '\0';
    if (std::strstr(target, "minecraftWorlds/") == nullptr) {
      continue;
    }
    // 单人存档：LevelDB 的 db/.ldb/MANIFEST/CURRENT 句柄常开。
    // 联机/服务器：世界数据在服务端，本地只会打开缓存世界的普通文件
    // （level.dat、levelname.txt 等），没有 db 句柄。
    // 只认 db 句柄的话，服务器里会一直判成「不在世界」，整个模组都不显示。
    // 所以这里放宽：打开了 minecraftWorlds 下任何文件，就算在世界里。
    if (std::strstr(target, "/db/") != nullptr ||
        std::strstr(target, ".ldb") != nullptr ||
        std::strstr(target, "MANIFEST") != nullptr ||
        std::strstr(target, "/CURRENT") != nullptr) {
      sWorldGate.store(1, std::memory_order_relaxed);
      found = true;
      break;
    }
    // 次级判据：minecraftWorlds 下有普通文件被打开（联机模式的缓存世界）。
    if (std::strstr(target, "minecraftWorlds/") != nullptr) {
      sWorldGate.store(2, std::memory_order_relaxed);
      found = true;
      break;
    }
  }
  closedir(dir);
  if (found) {
    // 判据只用于诊断：1=单人 db 句柄，2=联机普通文件。
    // 之前只写不读，等于死变量；这里接到 logcat，服务器模式一眼可查。
    static int sLastGate = -1;
    const int g = sWorldGate.load(std::memory_order_relaxed);
    if (g != sLastGate) {
      sLastGate = g;
      __android_log_print(ANDROID_LOG_INFO, kTag, "世界门控命中 判据=%d", g);
    }
  }
  if (found) {
    return true;
  }
  // ── 服务器兜底（4.2.3）──
  //
  // 纯远程服务器（Realms / 第三方 / BDS）的世界数据在服务端，客户端不会在
  // 本地打开 minecraftWorlds/ 下的任何文件，上面两条判据全部落空，
  // worldLoaded() 恒为 false。
  //
  // 而 HudUi 的绘制（HudUi.cpp:6844）与触摸（HudUi.cpp:4349）都在最前面
  // 判 if (!mWorldActive) return，于是整个模组在服务器里既不画也不响应，
  // 表现就是「服务器内没有这个菜单」。
  //
  // 兜底：用宿主主菜单状态反推。isShowingMenu() 由启动器提供，
  // 单人 / 服务器 / Realms 通用；返回 0（没显示主菜单）说明已在游戏内。
  // 暂停菜单走的是 IsPauseMenuOpen，另一个接口，所以暂停时不受影响。
  // hostMenuState() == -1 表示接口拿不到，此时不兜底，保持原行为，
  // 避免 JNI 异常把主菜单误判成游戏内、导致模组出现在主菜单上。
  {
    const int ms = hostMenuState();
    int gate = 0;
    // 只保留「宿主明确说主菜单没显示」这一条兜底。
    //
    // 曾经还有一条「isShowingMenu 拿不到时用 tick 活性兜底」，
    // 已于 4.3.4 删除：主菜单同样在 tick，gLastTickMs 一直在更新，
    // 那条兜底会把「在主菜单」判成「在世界里」，导致
    // main.cpp 的离开世界检测永远攒不够两次命中 -> 退出世界不暂停。
    //
    // 现在的语义：
    //   ms == 0  -> 在游戏内（含服务器）           -> true
    //   ms == 1  -> 明确在主菜单                   -> false
    //   ms == -1 -> 接口不可用，按「不在世界」处理 -> false
    //              （宁可服务器里不显示，也不要主菜单不暂停、
    //                更不要回主菜单后音乐还在响）
    if (ms == 0) {
      gate = 3;   // 宿主明确说主菜单没显示 ⇒ 在游戏内
    }
    if (gate == 0) {
      // 判据 5：世界渲染活性。
      //
      // 这是唯一能同时满足两件事的信号：
      //   服务器里能用   —— 服务器每帧渲染世界，本判据恒真
      //   主菜单能退出   —— 主菜单不调用 RenderLevel，本判据恒假
      //
      // 时间戳的更新点在 WorldMesh 的 renderHook 里，位置在
      // validPtr(renderer->player) 检查之后、drawPanels 之前，
      // 所以主菜单即使触发 RenderLevel 也拿不到有效 player，不会推进。
      //
      // 之前这里用的是「tick 活性」兜底，那个在主菜单也成立，
      // 导致离开世界检测永远攒不够两次命中 -> 退出世界不暂停。
      const long long wf = musicmod::lastWorldRenderMs();
      const long long nowT =
          std::chrono::duration_cast<std::chrono::milliseconds>(
              std::chrono::steady_clock::now().time_since_epoch())
              .count();
      if (wf > 0 && nowT - wf < 2000) {
        gate = 5;
      }
    }
    if (gate != 0) {
      sWorldGate.store(gate, std::memory_order_relaxed);
      // 直接走 logcat，不经过 logLine —— 正式版 logLine 不写文件也不发 INFO，
      // 这段必须有输出，否则服务器问题无法定位。
      static int sLastGateLog = -1;
      if (gate != sLastGateLog) {
        sLastGateLog = gate;
        __android_log_print(ANDROID_LOG_INFO, kTag,
                            "世界门控命中 判据=%d (%s)", gate,
                            (gate == 3) ? "菜单未显示"
                                        : "接口不可用+tick活跃");
      }
      return true;
    }
    // 明确判定为不在世界。状态变化时打一次，便于确认门控正常。
    static int sLastMiss = -1;
    if (ms != sLastMiss) {
      sLastMiss = ms;
      __android_log_print(ANDROID_LOG_INFO, kTag,
                          "世界门控未命中 主菜单状态=%d", ms);
    }
  }
  return false;
}

// 用系统 BitmapFactory 解码封面并转成 RGBA，供 HUD 注册图片使用。
// 取当前线程的 JNIEnv：主线程本来就有，别的线程临时 attach。
// attached 为真时，调用方用完必须 DetachCurrentThread。
JNIEnv *attachEnv(JavaVM *vm, bool &attached) {
  attached = false;
  if (vm == nullptr) {
    return nullptr;
  }
  JNIEnv *env = nullptr;
  if (vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) == JNI_OK) {
    return env;
  }
  if (vm->AttachCurrentThread(&env, nullptr) == JNI_OK) {
    attached = true;
    return env;
  }
  return nullptr;
}

// 登录页里的「关闭」按钮：点一下把 title 改成 MUSICMOD_CLOSE，
// 主循环读到就摘掉 WebView。按 id 判重，反复注入不会叠出多个按钮。
constexpr const char *kLoginCloseJs =
    R"((function(){if(document.getElementById('mmClose')){return;})"
    R"(var b=document.createElement('div');b.id='mmClose';b.textContent='关闭';)"
    R"(b.style.cssText='position:fixed;top:10px;right:10px;z-index:2147483647;)"
    R"(background:#ff4d4f;color:#fff;padding:8px 14px;border-radius:8px;)"
    R"(font:15px sans-serif;box-shadow:0 2px 8px rgba(0,0,0,.3)';)"
    R"(b.onclick=function(){document.title='MUSICMOD_CLOSE';};)"
    R"(document.body.appendChild(b);})();)";

bool decodeCover(JavaVM *vm, const std::string &path,
                 std::vector<unsigned char> &rgba, int &width, int &height) {
  if (vm == nullptr || path.empty()) {
    return false;
  }

  JNIEnv *env = nullptr;
  bool attached = false;
  if (vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK) {
    if (vm->AttachCurrentThread(&env, nullptr) != JNI_OK) {
      return false;
    }
    attached = true;
  }

  bool ok = false;
  jclass factoryClass = nullptr;
  jobject bitmap = nullptr;
  jintArray pixels = nullptr;

  do {
    factoryClass = env->FindClass("android/graphics/BitmapFactory");
    if (factoryClass == nullptr) {
      break;
    }
    jmethodID decodeFile = env->GetStaticMethodID(
        factoryClass, "decodeFile",
        "(Ljava/lang/String;)Landroid/graphics/Bitmap;");
    if (decodeFile == nullptr) {
      break;
    }
    jstring jPath = env->NewStringUTF(path.c_str());
    if (jPath == nullptr) {
      break;
    }
    bitmap = env->CallStaticObjectMethod(factoryClass, decodeFile, jPath);
    env->DeleteLocalRef(jPath);
    if (bitmap == nullptr) {
      env->ExceptionClear();
      break;
    }

    jclass bitmapClass = env->GetObjectClass(bitmap);
    jmethodID getWidth = env->GetMethodID(bitmapClass, "getWidth", "()I");
    jmethodID getHeight = env->GetMethodID(bitmapClass, "getHeight", "()I");
    jmethodID getPixels = env->GetMethodID(bitmapClass, "getPixels",
                                           "([IIIIIII)V");
    if (getWidth == nullptr || getHeight == nullptr || getPixels == nullptr) {
      env->DeleteLocalRef(bitmapClass);
      break;
    }

    const int w = env->CallIntMethod(bitmap, getWidth);
    const int h = env->CallIntMethod(bitmap, getHeight);
    if (w <= 0 || h <= 0 || w > 2048 || h > 2048) {
      env->DeleteLocalRef(bitmapClass);
      break;
    }

    pixels = env->NewIntArray(w * h);
    if (pixels == nullptr) {
      env->DeleteLocalRef(bitmapClass);
      break;
    }
    env->CallVoidMethod(bitmap, getPixels, pixels, 0, w, 0, 0, w, h);

    std::vector<jint> argb(static_cast<std::size_t>(w) * h);
    env->GetIntArrayRegion(pixels, 0, w * h, argb.data());

    rgba.resize(static_cast<std::size_t>(w) * h * 4);
    for (std::size_t i = 0; i < argb.size(); ++i) {
      const jint c = argb[i];
      rgba[i * 4 + 0] = static_cast<unsigned char>((c >> 16) & 0xFF);
      rgba[i * 4 + 1] = static_cast<unsigned char>((c >> 8) & 0xFF);
      rgba[i * 4 + 2] = static_cast<unsigned char>(c & 0xFF);
      rgba[i * 4 + 3] = static_cast<unsigned char>((c >> 24) & 0xFF);
    }
    width = w;
    height = h;
    ok = true;
    env->DeleteLocalRef(bitmapClass);
  } while (false);

  if (pixels != nullptr) {
    env->DeleteLocalRef(pixels);
  }
  if (bitmap != nullptr) {
    env->DeleteLocalRef(bitmap);
  }
  if (factoryClass != nullptr) {
    env->DeleteLocalRef(factoryClass);
}
  if (attached) {
    vm->DetachCurrentThread();
  }
  return ok;
}

// 把方形封面裁成圆形并预生成若干旋转帧。HUD 图片命令不支持旋转，
// 只能在 RGBA 层按角度重采样，后续按时间轮换纹理。
// 生成圆形封面。frameCount 传 1 即静态圆图（不再旋转）。
// 早期用 64 帧做旋转，每 60ms 换一帧只有 16fps，观感是持续闪烁，
// 而且 64 张 128×128 的 RGBA 常驻显存。改为静态单帧后闪烁消失。
// 封面裁切：把方形封面裁成「圆角正方形」并缩放到 outSize。
// 原来这里是裁成圆形 + 旋转动画。用户要求：不转、圆角方形。
// 所以去掉了角度旋转，只保留圆角裁切。
std::vector<std::vector<unsigned char>> makeRoundedCoverFrames(
    const std::vector<unsigned char> &src, int width, int height, int outSize,
    int frameCount, float cornerRatio = 0.28f) {
  std::vector<std::vector<unsigned char>> frames;
  if (src.empty() || width <= 0 || height <= 0 || outSize <= 0 ||
      frameCount <= 0) {
    return frames;
  }
  const int side = std::min(width, height);
  const int offsetX = (width - side) / 2;
  const int offsetY = (height - side) / 2;
  // 圆角半径：边长的 28%。
  // 原来 18% 在 128px 输出上只有 23px 圆角，缩放到 220px 显示后
  // 圆角被插值抹平，看起来接近方块。现在同时加大半径和输出分辨率。
  // 圆角半径比例：封面用 0.28，头像传 0.5（正好是正圆的半径）。
  const float corner = static_cast<float>(outSize) * cornerRatio;
  frames.reserve(frameCount);
  for (int frame = 0; frame < frameCount; ++frame) {
    std::vector<unsigned char> out(
        static_cast<std::size_t>(outSize) * outSize * 4, 0);
    for (int y = 0; y < outSize; ++y) {
      for (int x = 0; x < outSize; ++x) {
        // 圆角矩形判定：到四角圆心的距离决定是否在内部。
        const float fx = static_cast<float>(x) + 0.5f;
        const float fy = static_cast<float>(y) + 0.5f;
        const float cx = std::min(std::max(fx, corner),
                                  static_cast<float>(outSize) - corner);
        const float cy = std::min(std::max(fy, corner),
                                  static_cast<float>(outSize) - corner);
        const float dx = fx - cx;
        const float dy = fy - cy;
        const float dist = std::sqrt(dx * dx + dy * dy);
        float alpha = 1.0f;
        if (dist > corner) {
          continue;  // 圆角外，完全透明
        }
        if (dist > corner - 1.0f) {
          // 边缘 1 像素做反锯齿，避免锯齿状硬边。
          alpha = corner - dist;
        }
        const int sx = offsetX +
                       std::min(side - 1, std::max(0, x * side / outSize));
        const int sy = offsetY +
                       std::min(side - 1, std::max(0, y * side / outSize));
        const std::size_t srcIndex =
            (static_cast<std::size_t>(sy) * width + sx) * 4;
        const std::size_t dstIndex =
            (static_cast<std::size_t>(y) * outSize + x) * 4;
        out[dstIndex + 0] = src[srcIndex + 0];
        out[dstIndex + 1] = src[srcIndex + 1];
        out[dstIndex + 2] = src[srcIndex + 2];
        const float srcAlpha =
            static_cast<float>(src[srcIndex + 3]) / 255.0f;
        out[dstIndex + 3] = static_cast<unsigned char>(
            std::min(255.0f, std::max(0.0f, alpha * srcAlpha)) * 255.0f);
      }
    }
    frames.push_back(std::move(out));
  }
  return frames;
}
// 探测：游戏进程内能否拿到 Android Context / 创建 WebView。
// 只读探测，不改变任何状态；用于判断 HTML 路线是否可行。
void probeWebViewSupport(JavaVM *vm) {
  if (vm == nullptr) {
    __android_log_print(ANDROID_LOG_WARN, kTag, "probe: JavaVM 为空");
    return;
  }
  JNIEnv *env = nullptr;
  bool attached = false;
  if (vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK) {
    if (vm->AttachCurrentThread(&env, nullptr) != JNI_OK) {
      __android_log_print(ANDROID_LOG_WARN, kTag, "probe: attach 失败");
      return;
    }
    attached = true;
  }
  // 1) ActivityThread.currentActivityThread()
  jclass atClass = env->FindClass("android/app/ActivityThread");
  if (atClass == nullptr) {
    __android_log_print(ANDROID_LOG_WARN, kTag, "probe: 找不到 ActivityThread");
    if (env->ExceptionCheck()) env->ExceptionClear();
    if (attached) vm->DetachCurrentThread();
    return;
  }
  jmethodID cur = env->GetStaticMethodID(
      atClass, "currentActivityThread", "()Landroid/app/ActivityThread;");
  jobject at = cur ? env->CallStaticObjectMethod(atClass, cur) : nullptr;
  __android_log_print(ANDROID_LOG_INFO, kTag, "probe: ActivityThread=%p",
                      reinterpret_cast<void *>(at));
  // 2) Application
  jobject app = nullptr;
  if (at != nullptr) {
    jmethodID getApp = env->GetMethodID(
        atClass, "getApplication", "()Landroid/app/Application;");
    if (getApp != nullptr) {
      app = env->CallObjectMethod(at, getApp);
    }
  }
  __android_log_print(ANDROID_LOG_INFO, kTag, "probe: Application=%p",
                      reinterpret_cast<void *>(app));
  // 3) 尝试创建 WebView（需要 UI 线程，先看类能否加载）
  jclass wvClass = env->FindClass("android/webkit/WebView");
  __android_log_print(ANDROID_LOG_INFO, kTag, "probe: WebView 类=%p",
                      reinterpret_cast<void *>(wvClass));
  if (env->ExceptionCheck()) env->ExceptionClear();
  if (attached) vm->DetachCurrentThread();
}
// 读取真实屏幕像素。宿主绘制面的分辨率可能和屏幕不同，触摸坐标要按它换算。
bool queryScreenSize(JavaVM *vm, int &width, int &height) {
  if (vm == nullptr) {
    return false;
  }
  JNIEnv *env = nullptr;
  bool attached = false;
  if (vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK) {
    if (vm->AttachCurrentThread(&env, nullptr) != JNI_OK) {
      return false;
    }
    attached = true;
  }
  bool ok = false;
  do {
    jclass resClass = env->FindClass("android/content/res/Resources");
    if (resClass == nullptr) {
      break;
    }
    jmethodID getSystem = env->GetStaticMethodID(
        resClass, "getSystem", "()Landroid/content/res/Resources;");
    if (getSystem == nullptr) {
      break;
    }
    jobject res = env->CallStaticObjectMethod(resClass, getSystem);
    if (res == nullptr) {
      break;
    }
    jmethodID getMetrics = env->GetMethodID(
        resClass, "getDisplayMetrics", "()Landroid/util/DisplayMetrics;");
    if (getMetrics == nullptr) {
      break;
    }
    jobject metrics = env->CallObjectMethod(res, getMetrics);
    if (metrics == nullptr) {
      break;
    }
    jclass metricsClass = env->FindClass("android/util/DisplayMetrics");
    if (metricsClass == nullptr) {
      break;
    }
    jfieldID wField = env->GetFieldID(metricsClass, "widthPixels", "I");
    jfieldID hField = env->GetFieldID(metricsClass, "heightPixels", "I");
    if (wField == nullptr || hField == nullptr) {
      break;
    }
    width = env->GetIntField(metrics, wField);
    height = env->GetIntField(metrics, hField);
    ok = width > 0 && height > 0;
  } while (false);
  if (attached) {
    vm->DetachCurrentThread();
  }
  return ok;
}

class MusicMod {
public:
  bool load(pl::mod::ModContext &ctx) {
    mJavaVm = ctx.javaVm();
    // 提前就给全局赋值：worldLoaded() 的服务器兜底自 worldLoaded 第一次
    // 被调用就要能用，不能等到 800 多行那个回调里才设。
    gTickJvm = mJavaVm;
    musicmod::setHttpJavaVm(mJavaVm);
    // 网易云 weapi 需要 AES/RSA，走 JNI 调系统 javax.crypto。
    musicmod::setCryptoJavaVm(mJavaVm);
    mDataDir = ctx.dataDir().string();
    // 模组目录名 = 宿主认定的 lifecycle mod 名。
    // registerModule 要求 info.modId 与它完全一致，否则模块注册失败、
    // 游戏内 Mod Menu 里根本看不到这个模组。
    // 各实例目录名不统一（MusicMod / 沉浸播放 并存），必须动态取。
    {
      const std::string root = ctx.modRootPath().string();
      const std::size_t slash = root.find_last_of('/');
      const std::string dirName =
          (slash == std::string::npos) ? root : root.substr(slash + 1);
      if (!dirName.empty()) {
        mModDirName = dirName;
        __android_log_print(ANDROID_LOG_INFO, kTag, "模组目录名(modId)=%s",
                            dirName.c_str());
      } else {
        __android_log_print(ANDROID_LOG_WARN, kTag,
                            "取不到模组目录名，沿用默认 modId");
      }
    }
    // ── 数据/令牌防丢机制 ───────────────────────────────────────
    // 问题：data 目录就在模组目录里，LeviLauncher 更新模组时
    // 会把整个 mods/MusicMod 替换掉，ui.json、session.json 跟着没了，
    // 玩家的面板位置/透明度/主题/推送强度/登录令牌全部丢失。
    // 对策：在【模组目录之外】再存一份镜像，
    //   启动时若主数据缺失或为空，就从镜像恢复。
    //   每次保存都同步写镜像。
    {
      const std::string base = mDataDir;
      // 路径是 <minecraft>/<版本>/mods/<模组名>/data。
      // 原来只退两级，镜像落在 mods/MusicModData —— 跟模组一起躺在 mods 里，
      // 更新模组或重新导入 .levipack 清空 mods 时会被一起删掉，
      // 于是「每次更新都要重配」。
      // 现在退四级退到 <minecraft>，镜像与所有版本目录平级，
      // 既不会被模组更新清掉，也能被多个游戏版本共用同一份配置。
      std::string root = base;
      for (int i = 0; i < 4; ++i) {
        const std::size_t slash = root.find_last_of('/');
        if (slash == std::string::npos) {
          break;
        }
        root = root.substr(0, slash);
      }
      mBackupDir = root + "/MusicModData";
      std::error_code ec;
      std::filesystem::create_directories(mBackupDir, ec);
      // 保存后把主数据镜像到 mBackupDir。
      // 这样即使下一次更新把 mods/MusicMod 整个替换掉，
      // 镜像仍然在 mods 同级目录里，启动时能被恢复。
      auto mirrorOut = [this]() {
        std::error_code ec2;
        const char *items[] = {"ui.json", "session.json", "progress.json",
                              "device_info.json"};
        for (const char *name : items) {
          const std::string src = mDataDir + "/" + name;
          const std::string dst = mBackupDir + "/" + name;
          if (std::filesystem::exists(src, ec2)) {
            std::filesystem::copy_file(
                src, dst,
                std::filesystem::copy_options::overwrite_existing, ec2);
          }
        }
      };
      mMirrorOut = mirrorOut;
      // 主数据缺失时从镜像恢复。
      const char *keep[] = {"ui.json", "session.json", "progress.json",
                            "device_info.json"};
      // 双向同步：谁的时间戳新用谁。
      // 原来一律「镜像覆盖主文件」，而镜像每 5 拍才同步一次。
      // 登录成功写进 ui.json 后，如果马上杀进程或换版本启动，
      // 镜像里还没有这份新凭证，下次启动就被旧镜像冲掉，
      // 表现就是「每次测试都要重新登录」，还白白多扫几次码。
      auto stampOf = [](const std::string &path) -> long long {
        std::ifstream in(path);
        if (!in.is_open()) {
          return -1;
        }
        std::string line;
        while (std::getline(in, line)) {
          if (line.rfind("saveStamp=", 0) == 0) {
            try {
              return std::stoll(line.substr(10));
            } catch (...) {
              return -1;
            }
          }
        }
        return -1;
      };
      for (const char *name : keep) {
        const std::string mainPath = base + "/" + name;
        const std::string bakPath = mBackupDir + "/" + name;
        const bool mainOk = std::filesystem::exists(mainPath, ec);
        const bool bakOk = std::filesystem::exists(bakPath, ec);
        if (bakOk && mainOk) {
          const long long ms = stampOf(mainPath);
          const long long bs = stampOf(bakPath);
          // 主文件有 stamp 且不旧于镜像 → 主为准。
          // 相等也必须主赢：镜像只是备份，玩家最后一次写下的在主文件里。
          const bool mainWins = (ms >= 0) && (bs < 0 || ms >= bs);
          if (mainWins) {
            // 主文件更新（例如刚写入登录凭证）：主 -> 镜像。
            std::filesystem::copy_file(
                mainPath, bakPath,
                std::filesystem::copy_options::overwrite_existing, ec);
            __android_log_print(ANDROID_LOG_INFO, "MusicMod",
                                "数据同步: %s 主文件较新 -> 镜像", name);
          } else {
            // 镜像更新，或老文件没有时间戳：沿用镜像优先。
            std::filesystem::copy_file(
                bakPath, mainPath,
                std::filesystem::copy_options::overwrite_existing, ec);
            __android_log_print(ANDROID_LOG_INFO, "MusicMod",
                                "数据恢复: %s <- 镜像", name);
          }
        } else if (bakOk) {
          std::filesystem::copy_file(
              bakPath, mainPath,
              std::filesystem::copy_options::overwrite_existing, ec);
          __android_log_print(ANDROID_LOG_INFO, "MusicMod", "数据恢复: %s <- 镜像",
                              name);
        } else if (mainOk) {
          std::filesystem::copy_file(
              mainPath, bakPath,
              std::filesystem::copy_options::overwrite_existing, ec);
          __android_log_print(ANDROID_LOG_INFO, "MusicMod", "数据备份: %s -> 镜像",
                              name);
        }
      }
    }
    {
      // 版本戳：每次启动写一次，用于确认当前加载的是哪一版模组。
      // 每次启动覆盖：把真实编译时刻写进数据目录，用于核对加载的是哪一版。
      {
        std::ofstream rs(mDataDir + "/run_stamp.txt");
        if (rs) {
          rs << "built=" << __DATE__ << " " << __TIME__ << "\n";
          rs << "pid=" << static_cast<long long>(getpid()) << "\n";
          rs.close();
        }
      }
      std::ofstream stamp(mDataDir + "/build_stamp.txt");
      if (stamp) {
        stamp << "ui_version=177\nbuild=2026-11-28 23:15\n"
                 "fix=modid_from_dirname,dark_theme_default,cover_toggle_batch,"
                 "cover_switch_saved,marquee_slow_smooth,ascii_width_062,"
                 "bar_3btn_shift,expanded_fixed_no_drag,modmenu_pos_removed,"
                 "expanded_fps_cap,bar_compact,avatar_circle_real,"
                 "logout_gate_relaxed,dup_avatar_removed,confirm_escape,"
                 "avatar_thread_nonblock,playmode_shuffle_repeat,"
                 "favorite_kugou_cloud,favorites_tab,tabs4,"
                 "lyric_two_segment_front,playlist_picker,search_kinds,"
                 "artist_page,sort_toggle,list_top_unified,"
                 "search_kind_gated,bar_btns_right40,queue_empty_guard,"
                 "skip_jitter_guard,empty_playlist_ok,isdef_default,"
                 "fav_fileids_del,playlist_pagesize_fix,exp_btn_order,fix_back_deadlock,fav_status_data,no_playlist_drift,cover_lyric_guard,restore_mini,bar_no_mode_btn,lyric_engine_guard,lyric_thread_clear,remove_fav_status,mixsongid_field,mini_heart_btn,cover_thread_retry,cover_img_validate,mode_btn_flat,cover_debug_log,mode_btn_align,cover_id_reuse,album_layer_fix,play_next_btn,album_api_fix,plus_icon,queue_panel,album_back_fix\n";
      }
    }

    std::error_code ec;
    std::filesystem::create_directories(mDataDir, ec);
    // 旧版本留下的本地测试歌单不再使用，避免登录后列表里混进测试曲目。
    mProvider = std::make_unique<musicmod::PlaylistProvider>(mDataDir +
                                                             "/playlist.disabled.json");
    // 酷狗音源是首选，初始化放到工作线程里做，避免阻塞游戏启动。
    mKugou = std::make_unique<musicmod::KugouProvider>();
    // 酷狗音乐走 m 站公开 web 接口；本地源只扫目录，两者都不依赖服务库。
    mKugouWeb = std::make_unique<musicmod::KugouWebProvider>();
    mLocal = std::make_unique<musicmod::LocalProvider>();
    mQq = std::make_unique<musicmod::QqProvider>();
    {
      // 上次登录留下的 QQ cookie：启动直接灌进去。
      std::ifstream qin(mDataDir + "/qq_cookie.txt");
      std::string qline;
      if (qin.is_open() && std::getline(qin, qline) && !qline.empty()) {
        mQq->setCookie(qline);
        __android_log_print(ANDROID_LOG_INFO, kTag,
                            "QQ cookie 已恢复 %zu 字节", qline.size());
      }
    }
    // 网易云：weapi 通道，不依赖任何本地服务库。
    mNetease = std::make_unique<musicmod::NeteaseProvider>();
    {
      // 上次登录留下的 cookie：启动直接灌进去，不用重扫。
      std::string savedCookie = mUi.neteaseCookie();
      // ui.json 里没有（例如上一次被旧镜像冲掉）就从独立备份读回来。
      if (savedCookie.empty()) {
        std::ifstream cback(mBackupDir + "/netease_cookie.txt");
        if (cback.is_open()) {
          std::string line;
          if (std::getline(cback, line) && !line.empty()) {
            savedCookie = line;
            mUi.setNeteaseCookie(savedCookie);
            __android_log_print(ANDROID_LOG_INFO, kTag,
                                "网易云 cookie 从独立备份恢复 %zu 字节",
                                savedCookie.size());
          }
        }
      }
      if (!savedCookie.empty()) {
        mNetease->setCookie(savedCookie);
        __android_log_print(ANDROID_LOG_INFO, kTag,
                            "网易云 cookie 已恢复 长度=%zu",
                            savedCookie.size());
      }
    }
    {
      // 加密自检：这里不联网，只验证 AES 两层 + RSA 是否产出正确长度。
      // params 是 base64 后 urlencode 前的长度，encSecKey 为 256 字符
      // （2048 位密钥 → 256 字节 → 512 个十六进制字符的一半，实测输出 256）。
      const std::string selfInfo = mNetease->selfTest();
      __android_log_print(ANDROID_LOG_INFO, kTag, "网易云加密自检: %s",
                          selfInfo.c_str());
      // 多源解析器登记不在这里做：load() 运行时 mEngine 还是 nullptr
      // （enable() 才 new），这一整块 if 恒为假，历史上从未执行过一次，
      // 于是 mProviders 始终是空表 —— 这是「跨源播放报没有版权」的
      // 最深层原因。真正的登记已移到 enable() 建引擎之后，
      // 见那里的「多源解析器登记（必须在这里，不能在 load()）」段。
      // 留这段注释是为了防止有人再把登记搬回 load()。
      // 上次填过的本地目录：启动就读回来，切到本地源不用再输一次。
      const std::string savedDir = mUi.localDir();
      if (!savedDir.empty() && mLocal != nullptr) {
        mLocal->setDir(savedDir);
        __android_log_print(ANDROID_LOG_INFO, kTag, "本地目录已恢复: %s",
                            savedDir.c_str());
      }
    }

    __android_log_print(ANDROID_LOG_INFO, kTag, "load: v%s 数据目录=%s", kVersion,
                        mDataDir.c_str());
    __android_log_print(ANDROID_LOG_INFO, kTag, "镜像目录=%s",
                        mBackupDir.c_str());
    // 注：启动恢复歌源不在这里做。
    // HudUi 的 loadState 是在工作线程里跑的，比这里晚（实测晚约 200ms）。
    // 在这里读 mUi.musicSource() 拿到的是默认值，再 setMusicSource 会把
    // 文件里的真实设置覆盖成默认值，等于每次启动都把歌源重置。
    return true;
  }

  bool enable() {
    __android_log_print(ANDROID_LOG_INFO, kTag, "enable: 进入");
    if (mRunning.exchange(true)) {
      return true;
    }

    // 渲染入口只做探测，不改写函数头。
    mRenderHook.install();
    __android_log_print(ANDROID_LOG_INFO, kTag, "步骤: 渲染探测完成");
    probeWebViewSupport(mJavaVm);
    // 界面由宿主绘制，注册失败不影响播放。
    if (!mModDirName.empty()) {
      mUi.setModId(mModDirName);
    }
    mUi.setStatePath(mDataDir + "/ui.json");
    // QQ 已有 cookie（浏览器登录留下的）：启动即认作已登录，
    // 否则界面一直显示「未登录」，看起来像没登录。
    if (mQq != nullptr && mQq->loggedIn()) {
      mUi.setAccountStateFor("qq", true, "QQ 用户");
      // 启动就有 cookie：不需要再走一次「登录成功」流程，
      // 否则每次进游戏都弹一条「QQ 音乐登录成功」，像刚登录一样。
      mQqSaved = true;
      __android_log_print(ANDROID_LOG_INFO, kTag,
                          "QQ cookie 存在，界面置为已登录");
    }
    __android_log_print(ANDROID_LOG_INFO, kTag, "步骤: 开始注册界面");
    const bool uiOk = mUi.install();
    __android_log_print(ANDROID_LOG_INFO, kTag, "步骤: 界面注册结果=%d",
                        uiOk ? 1 : 0);
    // GL 探测（临时）：只读当前着色器的 uniform 矩阵，用于判断能否不依赖
    // 游戏内部偏移拿到视图投影矩阵。采样 6000 帧后自动停止。
    // 回滚：世界内绘制已停用（0.90）。这条路线会往渲染管线里插钩子，
    // 实测会污染 tessellator 批次状态，导致 UI 隐形和卡死。
    // 世界内 3D 歌词：hook RenderLevel，用游戏自己的 Tessellator 提交几何。
    // 玩家字体搜索目录：共享目录在前（更新模组不丢，三实例共用一份）。
    musicmod::setUserFontDirs({mBackupDir + "/fonts/user",
                               mDataDir + "/fonts/user"});
    musicmod::reloadFontMode();
    musicmod::setFontDataDir(mDataDir);
    musicmod::startWorldMesh(mDataDir + "/world_mesh.log");
    __android_log_print(ANDROID_LOG_INFO, kTag, "步骤: 世界内文字已启动");

    // 自研 2D 渲染器：hook eglSwapBuffers，用 SDF 着色器直接画圆角/渐变/抗锯齿。
    // 与上面的 Tessellator 路线互不相干，不碰游戏的批次状态。
    // 只有 <数据目录>/enable_gfx2d 文件存在时才真正绘制，便于随时停用。
    {
      const bool gfxOk =
          musicmod::gfx2d::install(mDataDir + "/gfx2d.log",
                                   mDataDir + "/enable_gfx2d");
      __android_log_print(ANDROID_LOG_INFO, kTag, "步骤: 2D 渲染器安装=%d",
                          gfxOk ? 1 : 0);
    }

    // Activity 探测：HTML UI 需要 Activity 才能往窗口挂 WebView。
    // 这里只验证能不能拿到，不改变任何行为。拿不到就走别的路。
    {
      JNIEnv *probeEnv = nullptr;
      bool probeAttached = false;
      if (mJavaVm != nullptr) {
        if (mJavaVm->GetEnv(reinterpret_cast<void **>(&probeEnv), JNI_VERSION_1_6) !=
            JNI_OK) {
          if (mJavaVm->AttachCurrentThread(&probeEnv, nullptr) == JNI_OK) {
            probeAttached = true;
          }
        }
        if (probeEnv != nullptr) {
          jobject activity = musicmod::findCurrentActivity(probeEnv);
          if (activity != nullptr) {
            __android_log_print(ANDROID_LOG_INFO, kTag, "步骤: Activity 可用 %s",
                                musicmod::describeObject(probeEnv, activity).c_str());
            // 开关文件存在才挂 WebView，出问题删文件即可完全绕过。
            {
              const std::string flagPath = mDataDir + "/enable_webui";
              const std::string htmlPath = mDataDir + "/ui/index.html";
              std::error_code ec;
              if (std::filesystem::exists(flagPath, ec)) {
                std::string html;
                if (std::filesystem::exists(htmlPath, ec)) {
                  std::ifstream in(htmlPath, std::ios::binary);
                  if (in) {
                    html.assign(std::istreambuf_iterator<char>(in),
                                std::istreambuf_iterator<char>());
                  }
                }
                if (!html.empty()) {
                  gTickJvm = mJavaVm;
                  musicmod::webui::setJavaVm(mJavaVm);
                  gTickHtml = html;
                  gTickLogPath = mDataDir + "/webui.log";
                  gTickArmed = true;
                  // 若此刻已是主界面就当场挂上；否则留着 gTickArmed，
                  // 等进入世界后由 NormalTick 在主线程重试。
                  const bool webOk = musicmod::webui::install(
                      probeEnv, activity, html, 0.53f, gTickLogPath);
                  __android_log_print(
                      ANDROID_LOG_INFO, kTag,
                      "步骤: HTML UI 立即挂载=%d（失败则进世界后重试）",
                      webOk ? 1 : 0);
                  // 挂上之后 C++ 面板停止绘制，画面交给 HTML；
                  // 触摸判定和全部状态仍由 HudUi 负责。
                  // 只有真正挂上才停画——否则会出现两边都不画的黑屏。
                  mUi.setSkipDraw(webOk);
                  musicmod::setGameTickCallback(&onGameTick);
                } else {
                  __android_log_print(ANDROID_LOG_WARN, kTag,
                                      "步骤: HTML 页面未找到 %s", htmlPath.c_str());
                }
              }
            }
            probeEnv->DeleteGlobalRef(activity);
          } else {
            __android_log_print(ANDROID_LOG_WARN, kTag, "步骤: Activity 不可用");
          }
        }
        if (probeAttached) {
          mJavaVm->DetachCurrentThread();
        }
      }
    }
    // 记录真实屏幕尺寸，触摸坐标要按它换算到绘制面，否则面板会「看得见点不中」。
    {
      int realW = 0;
      int realH = 0;
      const bool sizeOk = queryScreenSize(mJavaVm, realW, realH);
      __android_log_print(ANDROID_LOG_INFO, kTag, "步骤: 屏幕=%dx%d ok=%d",
                          realW, realH, sizeOk ? 1 : 0);
      if (sizeOk) {
        mUi.setRealScreen(static_cast<float>(realW),
                          static_cast<float>(realH));
        // 世界绘制要知道真实屏幕尺寸：游戏内部可能只渲染 1024x512。
        musicmod::setWorldScreenSize(realW, realH);
      }
    }

    __android_log_print(ANDROID_LOG_INFO, kTag, "步骤: 创建音频引擎");
    mEngine = std::make_unique<musicmod::AudioEngine>(mJavaVm);
    __android_log_print(ANDROID_LOG_INFO, kTag, "步骤: 音频引擎已建");
    mEngine->setProvider(mProvider.get());
    // ===== 多源解析器登记（必须在这里，不能在 load()）=====
    // 必须在 AudioEngine 构造之后登记：load() 阶段 mEngine 还是 nullptr，
    // 那里原先那整块 if (mEngine != nullptr) 恒为假、从未执行过一次。
    // 键必须与各 Provider 真正写进 Track.source 的值逐字一致：
    //   KugouProvider(概念版) -> "kugoucon"
    //   KugouWebProvider       -> "kugou"
    //   NeteaseProvider        -> "netease"
    //   LocalProvider          -> "local"
    //   QqProvider             -> "qq"
    // 少登记一个键的后果：跨源队列播到该源曲目时，resolveUri/providerFor
    // 查不到就静默回落到「当前前台源」，拿别人的 id 去请求，取流必然为空，
    // 界面只会说「当前曲目没有播放版权」—— 这就是本 bug 的真实成因。
    mEngine->setProviderFor("kugoucon", mKugou.get());
    mEngine->setProviderFor("kugou", mKugouWeb.get());
    mEngine->setProviderFor("netease", mNetease.get());
    mEngine->setProviderFor("local", mLocal.get());
    mEngine->setProviderFor("qq", mQq.get());
    // 酷狗音乐源的播放兜底：同一个酷狗账号走服务库取 VIP 直链。
    // 这段也必须在引擎创建后执行，否则 mFallback 永远是空指针。
    if (mKugouWeb != nullptr && mKugou != nullptr) {
      mKugouWeb->setFallbackProvider(mKugou.get());
    }
    mEngine->setStatePath(mDataDir + "/progress.json");
    // 播放降级缓存目录：CDN 抖动时把音频取到本地再播。
    mEngine->setCacheDir(mDataDir + "/cache");
    // 播放链路持久日志：logcat 会被刷掉，「播不了」必须落盘。
    musicmod::setAudioLogPath(mDataDir + "/audio.log");
    mUi.setEngine(mEngine.get());
    mUi.setSearchHandler([this](const std::string &keyword) {
      std::lock_guard<std::mutex> lock(mSearchMutex);
      mSearchKeyword = keyword;
      mLastKeyword = keyword;
      mSearchTarget = 0;
      mSearchPending = true;
    });
    // 登录页的两个动作交给工作线程执行，避免卡住渲染。
    mUi.setLoginSendHandler([this] {
      std::lock_guard<std::mutex> lock(mLoginMutex);
      mLoginAction = 1;
    });
    mUi.setLoginSubmitHandler([this] {
      std::lock_guard<std::mutex> lock(mLoginMutex);
      mLoginAction = 2;
    });
    // 暂停菜单/设置打开时屏蔽 HUD 触摸，避免点到后面的面板。
    mUi.setPauseChecker([this] {
      if (mJavaVm == nullptr) {
        return false;
      }
      JNIEnv *env = nullptr;
      bool attached = false;
      if (mJavaVm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) !=
          JNI_OK) {
        if (mJavaVm->AttachCurrentThread(&env, nullptr) != JNI_OK) {
          return false;
        }
        attached = true;
      }
      bool open = false;
      jclass cls = env->FindClass("org/levimc/launcher/preloader/PreloaderInput");
      if (cls != nullptr) {
        jmethodID method = env->GetStaticMethodID(
            cls, "isPauseMenuOpen", "()Z");
        if (method != nullptr) {
          open = env->CallStaticBooleanMethod(cls, method) == JNI_TRUE;
        }
        env->DeleteLocalRef(cls);
      }
      if (env->ExceptionCheck()) {
        env->ExceptionClear();
      }
      if (attached) {
        mJavaVm->DetachCurrentThread();
      }
      return open;
    });
    mUi.setMenuChecker([this] {
      if (mJavaVm == nullptr) {
        return false;
      }
      JNIEnv *env = nullptr;
      bool attached = false;
      if (mJavaVm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) !=
          JNI_OK) {
        if (mJavaVm->AttachCurrentThread(&env, nullptr) != JNI_OK) {
          return false;
        }
        attached = true;
      }
      bool open = false;
      jclass cls = env->FindClass("org/levimc/launcher/preloader/PreloaderInput");
      if (cls != nullptr) {
        jmethodID method = env->GetStaticMethodID(cls, "isShowingMenu", "()Z");
        if (method != nullptr) {
          open = env->CallStaticBooleanMethod(cls, method) == JNI_TRUE;
        }
        env->DeleteLocalRef(cls);
      }
      if (env->ExceptionCheck()) {
        env->ExceptionClear();
      }
      if (attached) {
        mJavaVm->DetachCurrentThread();
      }
      return open;
    });
    // 分页先用不同关键词喂数据，真实频道接口留到登录接入后替换。
    mUi.setTabHandler([this](int tab) {
      // 10..12 推荐子分类红心/探索/小众；20..31 我的页推荐偏好。
      static const char *kPrefKeywords[12] = {
          "华语流行", "欧美流行", "日韩流行", "粤语歌曲",
          "电子音乐", "摇滚音乐", "民谣",     "说唱",
          "轻音乐",   "古典音乐", "爵士音乐", "二次元音乐"};
      std::string keyword;
      // 网易云的子页签跟酷狗不同：推荐 / 热歌榜。
      if (mUi.musicSource() == "netease") {
        if (tab == 10) {
          return;  // 推荐：列表在切源时已拉好
        }
        if (tab == 11) {
          mNeteaseDailyPending.store(true);
          return;
        }
        if (tab == 12) {
          mNeteaseRankPending.store(true);
          return;
        }
        if (tab == 13) {
          mNeteaseRadioPending.store(true);
          return;
        }
      }
      // 酷狗音乐（web 源）：三个子页签对应三个真实榜单。
      if (mUi.musicSource() == "kugou") {
        // 10=推荐 11=歌单（-2） 12=热歌榜 13=TOP500 14=新歌榜
        static const int kRanks[5] = {0, -2, 23784, 8888, 24971};
        if (tab >= 10 && tab <= 14) {
          mKugouRankPending.store(kRanks[tab - 10]);
          return;
        }
      }
      if (tab == 0) {
        keyword = mLastKeyword;
        if (keyword.empty()) {
          return;
        }
      } else if (tab == 10) {
        // 红心不显示缓存：缓存可能来自上一次会话或别的路径，
        // 显示错内容比短暂空白更糟。先清空，等现拉结果。
        mUi.setListTracks({});
        mFavoritesPending.store(true);
        return;
      } else if (tab >= 11 && tab <= 12) {
        const int sub = tab - 10;
        mUi.setListTracks(mRecCache[sub]);
        std::lock_guard<std::mutex> lock(mSearchMutex);
        mSearchKeyword.clear();
        mSearchTarget = 2 + (tab - 11);
        mSearchPending = true;
        return;
      } else if (tab >= 20 && tab <= 31) {
        keyword = kPrefKeywords[tab - 20];
        const int level = mUi.prefLevel();
        if (level <= 0) {
          keyword += " 经典";
        } else if (level >= 2) {
          keyword += " 热门";
        }
      } else {
        return;
      }
      std::lock_guard<std::mutex> lock(mSearchMutex);
      mSearchKeyword = keyword;
      mSearchTarget = 1;
      mSearchPending = true;
    });

    // 切菜单只换显示列表，播放队列和当前歌曲保持不变。
    mUi.setTabChangeHandler([this](int tab) {
      const musicmod::Track *cur = mEngine->currentTrack();
      const std::string currentId = cur != nullptr ? cur->id : std::string();
      // 列表为空时只换显示，不动播放队列。
      // 没搜过的搜索页、还没拉到的推荐子页都属于这种，拿空列表去替换
      // 会把正在播的歌弄没（历史上就是这样把队列清空的）。
      if (tab == 0) {
        mUi.setListTracks(mSearchList);
        // 不预置待切队列：原来这里会把搜索列表设成「下一首要切换到的队列」，
        // 于是点「下一首」时整个播放队列被换成搜索结果、从第 0 首重放，
        // 刚点「下一首播放」插入的那首歌被直接覆盖。
      } else if (tab == 1) {
        const int sub = std::max(0, std::min(2, mUi.currentRecTab()));
        if (sub == 0) {
          // 红心缓存不可信，等 setTabHandler 现拉，这里先清空。
          mUi.setListTracks({});
        } else {
          mUi.setListTracks(mRecCache[sub]);
        }
        // 同上：只换显示列表，不碰播放队列。
      }
    });
    // 点列表行才真正替换播放队列并播放。
    // 收藏切换：点爱心时调用，联网在 main 线程里做（玩家主动操作，
    // 一次性等待可接受），结果回填给 UI。
    // 收藏目标变更 -> 通知音源；重启后由 HudUi 从 ui.json 读回并再次应用。
    mUi.onFavTargetChanged([this](const std::string &id,
                                  const std::string &name) {
      if (mKugou != nullptr) {
        mKugou->setActivePlaylist(id, name);
      }
    });
    {
      const std::string ftid = mUi.favTargetId();
      if (!ftid.empty() && mKugou != nullptr) {
        mKugou->setActivePlaylist(ftid, mUi.favTargetName());
      }
    }
    // 歌源切换不在 UI 线程处理：界面只登记 mPendingSource，
    // 由下方主循环 takePendingSource() 取走再执行（见「歌源切换」块）。
    mUi.setFavoriteToggleHandler([this](const std::string &trackId) {
      if (mKugou == nullptr || trackId.empty()) {
        return;
      }
      if (!mKugou->loggedIn()) {
        mUi.notify("请先登录", 3000);
        return;
      }
      // 找到当前曲目，收藏接口要 title/albumId/audioId。
      const musicmod::Track *cur = mEngine ? mEngine->currentTrack() : nullptr;
      if (cur == nullptr || cur->id != trackId) {
        mUi.notify("曲目已切换, 请重试", 3000);
        return;
      }
      const bool wasFav = mUi.currentFavorited();
      const bool ok = wasFav ? mKugou->removeFromFavorites(*cur)
                             : mKugou->addToFavorites(*cur);
      if (ok) {
        mUi.setFavoriteState(!wasFav, trackId);
        mUi.notify(wasFav ? "已取消收藏" : "已收藏到我喜欢", 2600);
        __android_log_print(ANDROID_LOG_INFO, kTag, "收藏切换成功 新状态=%d",
                            wasFav ? 0 : 1);
        // 收藏变化会影响收藏页内容，标记一下，切过去时会重新拉。
        mFavListDirty = true;
      } else {
        mUi.notify("操作失败: " + mKugou->lastError(), 4000);
        __android_log_print(ANDROID_LOG_WARN, kTag, "收藏切换失败: %s",
                            mKugou->lastError().c_str());
      }
    });

    mUi.setTrackSelectHandler([this](int index, int tab) {
      (void)tab;
      const std::vector<musicmod::Track> &list = mUi.shownTracks();
      if (index < 0 || static_cast<std::size_t>(index) >= list.size()) {
        return;
      }
      mEngine->setQueue(list);
      // 取流失败要如实反馈：原来不看返回值，界面以为已经切歌，
      // 实际上一首还在响，封面和标题却已经是新曲。
      if (!mEngine->playIndex(static_cast<std::size_t>(index))) {
        mUi.notify(mEngine->lastError().empty()
                       ? std::string("该曲当前无法播放，保持原曲")
                       : mEngine->lastError(),
                   3200);
        __android_log_print(ANDROID_LOG_WARN, kTag,
                            "切歌被拒绝 index=%d 原因=%s，当前仍是 [%zu] %s",
                            index, mEngine->lastError().c_str(),
                            mEngine->currentIndex(),
                            mEngine->currentTrack() != nullptr
                                ? mEngine->currentTrack()->title.c_str()
                                : "");
      }
    });

    try {
      mWorker = std::thread([this] { run(); });
      __android_log_print(ANDROID_LOG_INFO, kTag, "步骤: 工作线程已启动");
      // 头像抓取独立成线程：网络阻塞只影响它自己，主循环始终 16ms 稳定。
      mAvatarStop.store(false);
      mAvatarWorker = std::thread([this] { avatarLoop(); });
      __android_log_print(ANDROID_LOG_INFO, kTag, "步骤: 头像线程已启动");
      // 歌词也独立成线程。lyric() 内部是阻塞 httpGet（超时 12 秒，
      // 失败还会再去掉 keywords 重试一次），绝不能再放主循环里。
      mLyricStop.store(false);
      mLyricWorker = std::thread([this] { lyricLoop(); });
      __android_log_print(ANDROID_LOG_INFO, kTag, "步骤: 歌词线程已启动");
      // 封面下载同样独立成线程。fetchCover 内部是 8s + 10s 两次阻塞请求，
      // 放主循环里最坏卡 18 秒，且失败后旧代码不重试，封面就永久不换。
      // 封面现场记录落到数据目录，不受 logcat 环形缓冲影响。
      mUi.setCoverLogPath(mDataDir + "/cover_debug.log");
      __android_log_print(ANDROID_LOG_INFO, kTag, "封面记录文件: %s",
                          (mDataDir + "/cover_debug.log").c_str());
      mCoverStop.store(false);
      mCoverWorker = std::thread([this] { coverLoop(); });
      __android_log_print(ANDROID_LOG_INFO, kTag, "步骤: 封面线程已启动");
      // 收藏集合也独立成线程：fetchFavoriteHashes 是两次阻塞 httpGet
      // （各 12 秒超时），放主循环里切列表就会卡住界面与音乐。
      mFavIdsStop.store(false);
      mFavIdsWorker = std::thread([this] { favIdsLoop(); });
      __android_log_print(ANDROID_LOG_INFO, kTag, "步骤: 收藏集合线程已启动");
    } catch (const std::system_error &e) {
      mRunning.store(false);
      __android_log_print(ANDROID_LOG_ERROR, kTag, "线程创建失败: %s", e.what());
      teardown();
      return false;
    }
    return true;
  }

  bool disable() {
    __android_log_print(ANDROID_LOG_INFO, kTag, "disable");
    stopWorker();
    teardown();
    return true;
  }

  bool unload() {
    stopWorker();
    teardown();
    __android_log_print(ANDROID_LOG_INFO, kTag, "unload");
    return true;
  }

private:
  void teardown() {
    if (mEngine) {
      mEngine->stop();
      mEngine.reset();
    }
    if (mKugou) {
      mKugou->shutdown();
    }
    mUi.uninstall();
    mRenderHook.remove();
  }

  void stopWorker() {
    {
      std::lock_guard<std::mutex> lock(mExitMutex);
      mRunning.store(false);
    }
    mExitCv.notify_all();
    if (mWorker.joinable()) {
      mWorker.join();
    }
    // 头像线程必须在卸载前收掉，否则它会持有已销毁的 mKugou。
    mAvatarStop.store(true);
    if (mAvatarWorker.joinable()) {
      mAvatarWorker.join();
    }
    // 歌词线程同样要在 mKugou 被销毁前收掉。
    mLyricStop.store(true);
    if (mLyricWorker.joinable()) {
      mLyricWorker.join();
    }
    mCoverStop.store(true);
    if (mCoverWorker.joinable()) {
      mCoverWorker.join();
    }
    // 收藏集合线程也要在 mKugou 销毁前收掉。
    mFavIdsStop.store(true);
    if (mFavIdsWorker.joinable()) {
      mFavIdsWorker.join();
    }
  }

  void run() {
    {
      std::unique_lock<std::mutex> lock(mExitMutex);
      if (mExitCv.wait_for(lock, std::chrono::seconds(kStartDelaySeconds),
                           [this] { return !mRunning.load(); })) {
        return;
      }
    }
    if (!mRunning.load() || !mEngine) {
      return;
    }

    __android_log_print(ANDROID_LOG_INFO, kTag, "游戏库已映射=%d",
                        isGameLibraryMapped() ? 1 : 0);

    // 优先接酷狗：拉起本地服务并搜一批热门歌曲，失败再退回本地歌单。
    bool kugouReady = false;
    if (mKugou != nullptr &&
        mKugou->init(mDataDir + "/libkugou_server.so", mDataDir)) {
      kugouReady = mKugou->search("热门歌曲");
      if (!kugouReady) {
        // 本地服务库是「写出 .so → dlopen → 起监听」三步，
        // 首帧搜索可能抢在它内部就绪之前，status=0 只是「还没通」。
        // 等 2 秒再试一次，避免因为一次抢跑就整局没有曲目。
        __android_log_print(ANDROID_LOG_WARN, kTag,
                            "首次搜索失败，2 秒后重试一次");
        std::this_thread::sleep_for(std::chrono::seconds(2));
        kugouReady = mKugou->search("热门歌曲");
        __android_log_print(ANDROID_LOG_INFO, kTag, "重试结果=%d",
                            kugouReady ? 1 : 0);
      }
    }
    if (kugouReady) {
      mEngine->setProvider(mKugou.get());
      // 解析器登记已在 enable() 统一完成（kugoucon -> 概念版服务库、
      // kugou -> 网页版，并挂好网页版到概念版的 fallback）。
      // 这里原来还有一行 setProviderFor("kugou", mKugou)：
      // 它会把"kugou"键从网页版顶成概念版，让 KugouWebProvider 的
      // 网页直链路径和 fallback 链永远走不到，故删除。
      // 启动时 mKugou->tracks() 还留着上一次搜索的结果（下面 target=2 是
      // 「探索」，所以多半就是探索/每日推荐那批），直接 setListTracks
      // 等于把探索的内容摆进红心页 —— 这就是「刚进游戏红心是探索歌单」。
      //
      // 正确做法：三个缓存清空、显示列表清空，然后并发拉两条：
      //   红心（写 mRecCache[0]）+ 探索（写 mRecCache[1]），互不覆盖。
      for (auto &slot : mRecCache) {
        slot.clear();
      }
      mRecommendList.clear();
      mFavoriteList.clear();
      mUi.setListTracks({});
      if (mKugou->loggedIn()) {
        // 预取红心是安全的：收藏分支现在只 setListTracks，
        // 不再用 setQueueKeepCurrent 覆盖播放队列（那是旧版的行为，
        // 也是上面那条「绝不能预取」注释的来历）。
        mFavoritesPending.store(true);
        std::lock_guard<std::mutex> lock(mSearchMutex);
        mSearchKeyword.clear();
        mSearchTarget = 2;
        mSearchPending = true;
      }
      __android_log_print(ANDROID_LOG_INFO, kTag, "音源切换为酷狗概念版");
    } else {
      mEngine->setProvider(mProvider.get());
      __android_log_print(ANDROID_LOG_WARN, kTag, "酷狗不可用, 回退本地歌单");
    }
    // 启动时同步一次账号状态，右上角据此决定显示登录还是头像。
    mUi.setAccountState(mKugou != nullptr && mKugou->loggedIn(),
                        mKugou != nullptr ? mKugou->userId() : std::string());

    if (!mEngine->loadQueue()) {
      __android_log_print(ANDROID_LOG_WARN, kTag, "没有可播放曲目");
      mUi.refresh(true);
    return;
  }

  // 读取上次进度与暂停状态，但先不播：等进入世界后再恢复。
  std::size_t resumeIndex = 0;
  long long resumePos = 0;
  bool resumePaused = false;
  const bool hasResume = mEngine->loadProgress(resumeIndex, resumePos, &resumePaused) &&
                         resumeIndex < mEngine->trackCount();
  if (hasResume) {
    __android_log_print(ANDROID_LOG_INFO, kTag,
                        "待续播: 第 %zu 首, %lld 毫秒, 上次%s", resumeIndex + 1,
                        resumePos, resumePaused ? "暂停" : "播放");
  }

    // 进游戏时保持安静，世界真正加载完成后再开始播放。
    bool autoStarted = false;
    int worldHits = 0;
    bool worldSeen = false;
    int worldTick = 0;
    // 离开世界检测：和进入用同一判据，连续两次读不到世界存档句柄
    // 就认定已经退回主菜单，暂停播放并记住进度。
    int worldGoneHits = 0;
    int worldGoneTick = 0;
    bool worldGone = false;
    // 只有「因为离开世界而被我们暂停」的情况，回到世界才自动续播。
    // 用户自己按的暂停不能被这里覆盖。
    bool pausedByLeaving = false;
    int worldBackHits = 0;
    const auto bootAt = std::chrono::steady_clock::now();
    int tickCounter = 0;
    int beatTicks = 0;
    auto lastBeat = std::chrono::steady_clock::now();
    while (mRunning.load()) {
      {
        std::unique_lock<std::mutex> lock(mExitMutex);
        mExitCv.wait_for(lock, std::chrono::milliseconds(kTickMs));
      }
      if (!mRunning.load() || !mEngine) {
        break;
      }

      // 用户已经手动开始过就不再自动接管。
      if (!autoStarted && mUi.autoPlayEnabled()) {
        if (mEngine->playing()) {
          autoStarted = true;
        } else {
          // 每 500 毫秒查一次世界存档句柄，连续两次命中才认定真的进了世界。
          if (++worldTick >= 10) {
            worldTick = 0;
            if (worldLoaded()) {
              ++worldHits;
            } else {
              worldHits = 0;
            }
            if (!worldSeen && worldHits >= 2) {
              worldSeen = true;
              __android_log_print(ANDROID_LOG_INFO, kTag, "检测到世界已加载");
              // 新存档：把界面复位到「推荐」页，避免带上次的页签进来。
              mUi.resetForNewWorld();
            }
          }
          if (worldSeen) {
            autoStarted = true;
            __android_log_print(ANDROID_LOG_INFO, kTag, "世界内自动播放");
            if (hasResume) {
              mEngine->prepareResume(resumePos);
              if (resumePaused) {
                mEngine->playIndexPaused(resumeIndex);
              } else {
                mEngine->playIndex(resumeIndex);
              }
            } else {
              mEngine->playIndex(0);
            }
          } else if (std::chrono::steady_clock::now() - bootAt >=
                     std::chrono::seconds(kWorldWaitSeconds)) {
            autoStarted = true;
            __android_log_print(ANDROID_LOG_INFO, kTag, "未检测到世界, 不自动播放");
          }
        }
      }

      // 离开世界：世界内的存档句柄消失，说明已退回主菜单。
      // 此时必须暂停播放并保存进度，否则音乐会在主菜单继续响。
      // 只在「曾经进过世界」之后才检测，避免启动阶段误判。
      if (worldSeen && !worldGone && mEngine->playing()) {
        if (++worldGoneTick >= 10) {
          worldGoneTick = 0;
          if (worldLoaded()) {
            worldGoneHits = 0;
          } else {
            ++worldGoneHits;
          }
          if (worldGoneHits >= 2) {
            worldGone = true;
            if (!mEngine->paused()) {
              mEngine->togglePause();
              // 只有确实是我们暂停的，才允许回世界时自动续播。
              pausedByLeaving = true;
            }
            mEngine->saveProgress();
            __android_log_print(ANDROID_LOG_INFO, kTag,
                                "已离开世界, 暂停播放并保存进度");
          }
        }
      }
      // 回到世界：再次检测到存档句柄，且上次是我们暂停的，就接着放。
      if (worldGone && pausedByLeaving && mEngine->paused()) {
        if (++worldGoneTick >= 10) {
          worldGoneTick = 0;
          if (worldLoaded()) {
            ++worldBackHits;
          } else {
            worldBackHits = 0;
          }
          if (worldBackHits >= 2) {
            worldBackHits = 0;
            worldGone = false;
            worldGoneHits = 0;
            pausedByLeaving = false;
            mEngine->togglePause();
            __android_log_print(ANDROID_LOG_INFO, kTag, "回到世界, 继续播放");
          }
        }
      }

      // 播放器状态每 5 拍同步一次，其余拍只刷新绘制，保证点击与拖动跟手。
      const bool syncEngine = (++tickCounter >= kEngineTickTicks);
      if (syncEngine) {
        tickCounter = 0;
        // 把 UI 音量条的值同步给播放器（音乐音量，不是系统音量）。
        // 每 5 拍同步一次足够，避免每帧都调底层。
        {
          const float uiVol = mUi.volume();
          // 无条件同步，不能只判「值变了」：
          // 播放器未创建时 AudioPlayer::setVolume 会直接 return（值也不存），
          // 启动阶段那次被丢弃后就没有第二次机会，表现为进世界默认 100%、
          // 必须手动拖一下滑块才生效。
          mLastAppliedVolume = uiVol;
          mEngine->setVolume(uiVol);
        }
        mEngine->tick();
        // 每 5 拍把主数据镜像一次。
        // 覆盖玩家所有设置与登录令牌，下次更新后能直接恢复。
        if (mMirrorOut) {
          mMirrorOut();
        }
        const std::string playError = mEngine->takeError();
        if (!playError.empty()) {
          mUi.notify(playError, 4000);
        }
        // 歌词：主循环只负责「告诉线程该拉哪首」和「把结果放到界面上」，
        // 真正的网络请求在 lyricLoop() 线程里做。
        // 原来这里直接调 mKugou->lyric()，那是阻塞调用（超时 12 秒，
        // 失败还会再试一次），阻塞期间 mPositionMs 不推进，歌词行号就卡住不动。
        const musicmod::Track *lyricTrack = mEngine->currentTrack();
        if (lyricTrack != nullptr && lyricTrack->id != mLastLyricId) {
          mLastLyricId = lyricTrack->id;
          if (std::FILE *lf =
                  std::fopen((mDataDir + "/lyric.log").c_str(), "a")) {
            std::fprintf(lf, "换歌 id=%.32s title=%s audioId=%.32s dur=%lld\n",
                         lyricTrack->id.c_str(), lyricTrack->title.c_str(),
                         lyricTrack->audioId.c_str(),
                         static_cast<long long>(lyricTrack->durationMs));
            std::fclose(lf);
          }
          // 先清掉旧词：宁可空白，也不能拿上一首的词配这一首。
          mUi.clearLyric();
          {
            std::lock_guard<std::mutex> lock(mLyricMutex);
            mLyricReqTrack = *lyricTrack;
            mLyricReqId = lyricTrack->id;
          }
          __android_log_print(ANDROID_LOG_INFO, kTag, "换歌 请求歌词 %.16s",
                              lyricTrack->id.c_str());
        }
        {
          std::string readyId;
          std::string readyText;
          {
            std::lock_guard<std::mutex> lock(mLyricMutex);
            if (mLyricHasResult) {
              readyId = mLyricReadyId;
              readyText = mLyricReadyText;
              mLyricHasResult = false;
            }
          }
          if (!readyText.empty()) {
            if (std::FILE *lf =
                    std::fopen((mDataDir + "/lyric.log").c_str(), "a")) {
              std::fprintf(lf, "交付 id=%.32s 字节=%zu\n", readyId.c_str(),
                           readyText.size());
              std::fclose(lf);
            }
            // setLyric 内部还会用引擎当前曲目再校验一次，双保险。
            mUi.setLyric(readyId, readyText);
          }
        }

        if (mEngine->takeNeedMore()) {
          const musicmod::Track *seed = mEngine->currentTrack();
          bool appended = false;
          if (seed != nullptr && mKugou != nullptr &&
              mKugou->loadSimilar(*seed)) {
            const std::size_t start = mEngine->appendQueue(mKugou->tracks());
            const auto &full = mEngine->tracks();
            if (start < full.size()) {
              if (mUi.currentTab() == 0) {
                mSearchList = full;
              } else {
                mRecommendList = full;
              }
              mUi.setListTracks(full);
              mEngine->playIndex(start);
              appended = true;
            }
          }
          if (!appended) {
            mUi.notify("没有更多推荐", 3000);
          }
        }
        // 上报开关语义（这段原本就是对的，不要改动）：
        //   开启 -> 切歌时先给上一首补 end，再给新歌发 start；
        //   关闭 -> 若还有「已发 start 未结账」的歌，补一个 end 收尾后清空，
        //           之后不再发任何事件。
        // 关闭时补发 end 是必要的：不补的话服务端会留下永不完结的记录。
        if (!mUi.uploadListen()) {
          if (!mReportedId.empty()) {
            const long long nowMs =
                std::chrono::duration_cast<std::chrono::milliseconds>(
                    std::chrono::steady_clock::now().time_since_epoch())
                    .count();
            mKugou->reportListen(mReportedTrack, "end",
                                 nowMs - mReportStartedMs);
            mReportedId.clear();
          }
        } else if (mKugou != nullptr && mEngine->playing()) {
          const musicmod::Track *cur = mEngine->currentTrack();
          if (cur != nullptr && cur->id != mReportedId) {
            const long long nowMs =
                std::chrono::duration_cast<std::chrono::milliseconds>(
                    std::chrono::steady_clock::now().time_since_epoch())
                    .count();
            if (!mReportedId.empty()) {
              mKugou->reportListen(mReportedTrack, "end",
                                   nowMs - mReportStartedMs);
            }
            mKugou->reportListen(*cur, "start", 0);
            mReportedId = cur->id;
            mReportedTrack = *cur;
            mReportStartedMs = nowMs;
          }
        }
        refreshCover();
        refreshAvatar();
        // 切歌后查一次收藏状态。只在曲目真的换了时才发起（UI 侧置的标志），
        // 不是每拍都查。
        const std::string favQuery = mUi.takeFavoriteQuery();
        if (!favQuery.empty() && mUi.musicSource() == "kugoucon" &&
            mKugou != nullptr && mKugou->loggedIn()) {
          const musicmod::Track *cur = mEngine->currentTrack();
          if (cur != nullptr && cur->id == favQuery) {
            const bool fav = mKugou->isFavorite(*cur);
            mUi.setFavoriteState(fav, favQuery);
          }
        }
        // 进收藏页时重新拉歌单列表（第一层）。
        // 收藏页不做缓存：玩家刚点过爱心，切过来必须看到最新结果。
        // 歌单列表滑到底：追加下一批。
        // 先把标志取出来（exchange 会清零），再做条件判断：
        // 条件不满足时也要把标志清掉，否则它会一直挂着，
        // 下次进收藏歌单时立刻误触发一次。
        const int moreTracksReq = mUi.takeMoreTracksRequest();
        if (moreTracksReq != 0 && mKugou != nullptr && mKugou->loggedIn() &&
            mUi.musicSource() == "kugoucon" &&
            mUi.currentTab() == 3) {  // Tab::Favorites
          
          if (mKugou->loadPlaylistTracksMore()) {
            mFavoriteList = mKugou->tracks();
            mUi.setListTracks(mFavoriteList);
            mUi.setNoMoreTracks(false);
          } else {
            // 没有更多了：告诉界面别再请求。
            mUi.setNoMoreTracks(true);
          }
        }
        if (mUi.takeFavoriteListRequest() != 0) {
          const std::string fsrc = mUi.musicSource();
          if (fsrc == "netease" && mNetease != nullptr) {
            // 网易云：拉自己账号的歌单列表。
            if (mNetease->loadPlaylists()) {
              mUi.setFavoritePlaylists(mNetease->playlists());
              __android_log_print(ANDROID_LOG_INFO, kTag, "网易云歌单 %zu 个",
                                  mNetease->playlists().size());
            } else {
              mUi.setFavoritePlaylists({});
              __android_log_print(ANDROID_LOG_WARN, kTag,
                                  "网易云歌单列表失败: %s",
                                  mNetease->lastError().c_str());
            }
          } else if ((fsrc == "kugoucon" || fsrc == "kugou") &&
                     mKugou != nullptr && mKugou->loggedIn()) {
            if (mKugou->loadPlaylists()) {
              mUi.setFavoritePlaylists(mKugou->playlists());
              __android_log_print(ANDROID_LOG_INFO, kTag, "收藏页歌单 %zu 个",
                                  mKugou->playlists().size());
            } else {
              mUi.setFavoritePlaylists({});
              __android_log_print(ANDROID_LOG_INFO, kTag, "歌单列表为空: %s",
                                  mKugou->lastError().c_str());
            }
          } else {
            // 其余源没有歌单概念：清空，不要留上一个源的数据在屏幕上。
            mUi.setFavoritePlaylists({});
            mUi.notify(fsrc == "local" ? "本地音乐没有歌单"
                                       : "酷狗音乐网页版不支持歌单，请用酷狗概念版",
                       3000);
          }
        }
        // ---- 歌手页加载 ----
        const int artistReq = mUi.takeArtistLoadRequest();
        if (artistReq != 0 && mKugou != nullptr && mKugou->loggedIn()) {
          const std::string aid = mUi.pendingArtistId();
          if (!aid.empty()) {
            // 资料只在第一次进歌手页时拉；切排序不重复拉资料。
            if (mUi.needArtistDetail()) {
              mKugou->loadArtistDetail(aid);
              mUi.updateArtistInfo(mKugou->currentArtist());
            }
            const std::string sortBy = mUi.artistSortByTime() ? "new" : "hot";
            if (artistReq == 2) {
              if (mKugou->loadArtistAlbums(aid, sortBy)) {
                mUi.setArtistAlbums(mKugou->albums());
              } else {
                mUi.notify("歌手专辑加载失败", 3000);
                __android_log_print(ANDROID_LOG_WARN, kTag,
                                    "歌手专辑加载失败: %s",
                                    mKugou->lastError().c_str());
              }
            } else {
              if (mKugou->loadArtistSongs(aid, sortBy)) {
                const std::vector<musicmod::Track> songs = mKugou->tracks();
                mUi.setListTracks(songs);
                __android_log_print(ANDROID_LOG_INFO, kTag,
                                    "歌手歌曲已加载 %zu 首", songs.size());
              } else {
                mUi.notify("歌手歌曲加载失败", 3000);
                __android_log_print(ANDROID_LOG_WARN, kTag,
                                    "歌手歌曲加载失败: %s",
                                    mKugou->lastError().c_str());
              }
            }
          }
        }
        // ---- 打开专辑 ----
        const std::string openAlbum = mUi.takeOpenAlbumRequest();
        if (!openAlbum.empty() && mKugou != nullptr && mKugou->loggedIn()) {
          if (mKugou->loadAlbumSongs(openAlbum)) {
            const std::vector<musicmod::Track> songs = mKugou->tracks();
            mUi.setListTracks(songs);
            // 这里绝对不能 setQueue：打开专辑只是「看」，不是「播」。
            // 原来这一行会把正在播放的队列整个替换掉，
            // 玩家只是想浏览专辑，结果当前正在放的歌被顶掉。
            mUi.enterAlbumView();
            mUi.notify("专辑已载入",
                       2600);
            __android_log_print(ANDROID_LOG_INFO, kTag, "专辑已载入 %zu 首",
                                songs.size());
          } else {
            mUi.notify("专辑加载失败: " + mKugou->lastError(), 4000);
          }
        }
        // ---- 收藏集合刷新：列表变了就请求一次（后台线程做，不阻塞）----
        // 这样「搜索出来的歌是否已收藏」不依赖玩家先去过红心页。
        {
          const std::vector<musicmod::Track> &act = mUi.activeTracks();
          const std::string head =
              act.empty() ? std::string() : act.front().id;
          if (!head.empty() && (head != mFavIdsLastHead ||
                                act.size() != mFavIdsLastCount)) {
            const long long nowMs = static_cast<long long>(
                std::chrono::duration_cast<std::chrono::milliseconds>(
                    std::chrono::steady_clock::now().time_since_epoch())
                    .count());
            if (mFavIdsLastSentMs == 0 || nowMs - mFavIdsLastSentMs > 1500) {
              mFavIdsLastHead = head;
              mFavIdsLastCount = act.size();
              mFavIdsLastSentMs = nowMs;
              mFavIdsRequest.store(1);
            }
          }
        }
        // ---- 播放队列侧栏：切换视图时拉一次最新队列 ----
        if (mUi.takeQueueSyncRequest() != 0 && mEngine) {
          const std::vector<musicmod::Track> &queue = mEngine->tracks();
          mUi.setQueueTracks(queue);
          __android_log_print(ANDROID_LOG_INFO, kTag, "队列同步: %zu 首",
                              queue.size());
        }
        // ---- 下一首播放：把选中的歌插到当前曲目之后 ----
        const int playNext = mUi.takePendingPlayNext();
        if (playNext >= 0 && mEngine) {
          // 队列视图下要取 mQueueTracks，否则会插错歌。
          const std::vector<musicmod::Track> &shown = mUi.activeTracks();
          if (static_cast<std::size_t>(playNext) < shown.size()) {
            const musicmod::Track track = shown[playNext];
            if (mEngine->insertNext(track)) {
              // 这里绝对不能再把浏览列表换成播放队列。
              // 原来调 setListTracks + showPlayQueue，点一次加号，
              // 搜索页/推荐页的列表就被整个替换成播放队列，
              // 玩家会以为「按钮坏了」，而且之后每次点击都在另一个列表上，
              // 行号全错，看起来就是彻底失灵。
              // 队列内容在「打开队列侧栏」时同步，界面保持原样。
              const std::vector<musicmod::Track> &full = mEngine->tracks();
              // 插播后立刻把新队列回写给界面：
              // 原来只打日志，队列视图里看不到刚加的歌，
              // 用户会以为「添加到下一首没生效」。
              mUi.setQueueTracks(full);
              mUi.notify("已加入下一首播放", 1800);
              __android_log_print(ANDROID_LOG_INFO, kTag,
                                  "下一首播放: %s（队列 %zu 首）",
                                  track.title.c_str(), full.size());
            }
          }
        }
        // ---- 网易云漫游 ----
        if (mNeteaseRadioPending.exchange(false) && mNetease != nullptr) {
          mUi.notify("正在生成漫游列表", 1500);
          if (mNetease->loadRadio(10)) {
            mUi.setListTracks(mNetease->tracks());
            mUi.notify("漫游已更新", 1500);
          } else {
            mUi.notify("漫游失败: " + mNetease->lastError(), 2500);
            __android_log_print(ANDROID_LOG_WARN, kTag, "漫游失败: %s",
                                mNetease->lastError().c_str());
          }
        }
        // ---- 网易云每日推荐 ----
        {
          const int rankId = mKugouRankPending.exchange(-1);
          if (rankId >= 0 && mKugouWeb != nullptr) {
            // rankId == 0 走精选推荐；-2 走歌单广场全量；其余是榜单。
            const bool loaded =
                (rankId == 0)
                    ? mKugouWeb->loadRecommend(100)
                    : ((rankId == -2) ? mKugouWeb->loadPlaylistSquare(12, 30)
                                      : mKugouWeb->loadRank(rankId, 100));
            if (loaded) {
              const std::vector<musicmod::Track> list = mKugouWeb->tracks();
              mUi.setListTracks(list);
              mUi.notify(rankId == 0
                             ? std::string("推荐已更新")
                             : ((rankId == -2) ? std::string("歌单已载入")
                                               : std::string("榜单已更新")),
                         1500);
              __android_log_print(ANDROID_LOG_INFO, kTag,
                                  "酷狗 web %s(%d) -> %zu 首",
                                  rankId == 0 ? "推荐" : "榜单", rankId,
                                  list.size());
            } else {
              mUi.notify("榜单失败: " + mKugouWeb->lastError(), 3000);
              __android_log_print(ANDROID_LOG_WARN, kTag,
                                  "酷狗 web 榜单 %d 失败: %s", rankId,
                                  mKugouWeb->lastError().c_str());
            }
          }
        }
        if (mNeteaseDailyPending.exchange(false) && mNetease != nullptr) {
          if (mNetease->loadDailyRecommend()) {
            mUi.setListTracks(mNetease->tracks());
            mUi.notify("每日推荐已更新", 1500);
          } else {
            mUi.notify("每日推荐失败: " + mNetease->lastError(), 2500);
            __android_log_print(ANDROID_LOG_WARN, kTag, "每日推荐失败: %s",
                                mNetease->lastError().c_str());
          }
        }
        // ---- 网易云热歌榜 ----
        if (mNeteaseRankPending.exchange(false) && mNetease != nullptr) {
          if (mNetease->loadRanking()) {
            mUi.setListTracks(mNetease->tracks());
            mUi.notify("热歌榜已更新", 1500);
          } else {
            mUi.notify("热歌榜失败: " + mNetease->lastError(), 2500);
            __android_log_print(ANDROID_LOG_WARN, kTag, "热歌榜失败: %s",
                                mNetease->lastError().c_str());
          }
        }
        // ---- QQ 登录：把网页放出来，用户在页面里自己登录 ----
        // 不用 ptqrshow/ptqrlogin 了：那条通道只发 graph.qq.com 域的 p_skey，
        // 而播放要的是 y.qq.com 域的 qm_keyst，域对不上，扫多少次都换不到。
        // 现在直接加载 y.qq.com，登录态落在 WebView 的 CookieManager 里，
        // 从那里读出来就行，用户不需要导出任何东西。
        if (mUi.takePendingQqLogin() != 0 && mQq != nullptr) {
          // 先把现有面板收掉。下面任何一条失败路径都不允许把用户留在
          // 一个「看不见但吃触摸」的空白登录页上。
          mUi.closeLogin();
          mQqLoginOpenAt = static_cast<long long>(
              std::chrono::duration_cast<std::chrono::milliseconds>(
                  std::chrono::steady_clock::now().time_since_epoch())
                  .count());
          bool qAttached = false;
          JNIEnv *qEnv = attachEnv(mJavaVm, qAttached);
          if (qEnv == nullptr) {
            mQqLoginOpenAt = 0;
            mUi.closeLogin();
            mUi.notify("登录页打开失败：JNI 不可用", 2500);
          } else if (musicmod::loginweb::visible()) {
            // 已经开着：再点一次登录就当关闭按钮用。
            musicmod::loginweb::close(qEnv);
            mUi.closeLogin();
            mQqLoginOpenAt = 0;
            mUi.notify("已关闭登录页", 1600);
          } else {
            jobject qAct = musicmod::findCurrentActivity(qEnv);
            const bool qOk =
                (qAct != nullptr) &&
                musicmod::loginweb::open(qEnv, qAct,
                                         "https://y.qq.com/portal/profile.html",
                                         mDataDir + "/loginweb.log");
            if (qAct != nullptr) {
              // findCurrentActivity 返的是 NewGlobalRef，必须按全局引用删，
              // DeleteLocalRef 删不动它，会永久泄漏。
              qEnv->DeleteGlobalRef(qAct);
            }
            if (qOk) {
              mUi.closeLogin();
              mQqLoginOpenAt = 0;
              mUi.notify("请在网页里登录，成功后自动返回", 3000);
              mQqWebPollAt = 0;
              __android_log_print(ANDROID_LOG_INFO, kTag, "QQ 登录网页已打开");
            } else {
              mQqLoginOpenAt = 0;
              mUi.closeLogin();
              mUi.notify("登录页打开失败，已取消", 2500);
              __android_log_print(ANDROID_LOG_WARN, kTag, "QQ 登录网页打开失败");
            }
          }
          if (qAttached && mJavaVm != nullptr) {
            mJavaVm->DetachCurrentThread();
          }
        }
        // ---- 登录页兜底：5 秒还没挂起来就取消 ----
        // 防「空白面板卡住操作」的最后一层保险：不管前面哪一步静默失败，
        // 这里都会把面板收掉，用户不至于被一个看不见的东西挡住。
        if (mQqLoginOpenAt != 0 && !musicmod::loginweb::visible()) {
          const long long qlNow = static_cast<long long>(
              std::chrono::duration_cast<std::chrono::milliseconds>(
                  std::chrono::steady_clock::now().time_since_epoch())
                  .count());
          if (qlNow - mQqLoginOpenAt > 5000) {
            mQqLoginOpenAt = 0;
            mUi.closeLogin();
            mUi.notify("登录页打开失败，已取消", 2500);
            __android_log_print(ANDROID_LOG_WARN, kTag,
                                "登录页 5 秒未挂起，已自动取消");
          }
        } else if (musicmod::loginweb::visible()) {
          mQqLoginOpenAt = 0;
        }
        // ---- QQ 登录网页：每秒读一次 y.qq.com 的 cookie ----
        if (mQq != nullptr && musicmod::loginweb::visible()) {
          const long long qwNow = static_cast<long long>(
              std::chrono::duration_cast<std::chrono::milliseconds>(
                  std::chrono::steady_clock::now().time_since_epoch())
                  .count());
          if (mQqWebPollAt == 0 || qwNow - mQqWebPollAt > 1000) {
            mQqWebPollAt = qwNow;
            bool qwAttached = false;
            JNIEnv *qwEnv = attachEnv(mJavaVm, qwAttached);
            if (qwEnv != nullptr) {
              // 页内「关闭」按钮：点了会把 title 改掉，这里收信号。
              const std::string wtitle = musicmod::loginweb::title(qwEnv);
              if (wtitle == "MUSICMOD_CLOSE") {
                musicmod::loginweb::close(qwEnv);
                mUi.notify("已关闭登录页", 1600);
                __android_log_print(ANDROID_LOG_INFO, kTag,
                                    "登录页由页内按钮关闭");
              } else {
                // 幂等注入：页面自己按 id 判重，反复调不会叠按钮。
                musicmod::loginweb::evalScript(qwEnv, kLoginCloseJs);
                const std::string wck =
                    musicmod::loginweb::cookies(qwEnv, "https://y.qq.com");
                const std::string wkey =
                    musicmod::loginweb::cookieValue(wck, "qm_keyst");
                if (!wkey.empty()) {
                  // 只灌 cookie。落盘、界面状态、提示统一交给下面那段逻辑，
                  // 免得同一件事写两份。
                  mQq->setCookie(wck);
                  mQqSaved = false;
                  musicmod::loginweb::close(qwEnv);
                  __android_log_print(ANDROID_LOG_INFO, kTag,
                                      "登录网页取到 qm_keyst %zu 字节，cookie 共 %zu",
                                      wkey.size(), wck.size());
                }
              }
            }
            if (qwAttached && mJavaVm != nullptr) {
              mJavaVm->DetachCurrentThread();
            }
          }
        }
        // ---- QQ 扫码登录：轮询 ----
        // 换票据期间不再轮询：那个二维码已经作废。
        if (mQq != nullptr && !mQq->qrSig().empty() && !mQq->loggedIn() &&
            !mQq->exchanging()) {
          const long long qNow = static_cast<long long>(
              std::chrono::duration_cast<std::chrono::milliseconds>(
                  std::chrono::steady_clock::now().time_since_epoch())
                  .count());
          if (mQqPollAt == 0 || qNow - mQqPollAt > 1500) {
            mQqPollAt = qNow;
            std::string ck;
            std::string qmsg;
            const int qst = mQq->pollQrLogin(ck, qmsg);
            mUi.setQrStatus(qmsg);
            if (qst == 0) {
              // 换票据已经在独立线程里跑，这里只更新进度，不落盘。
              mUi.setQrStatus("扫码成功，正在换取凭证");
            } else if (qst == 65) {
              mUi.setQrStatus("二维码已失效，点刷新");
            }
          }
        }
        // 换票据线程还在跑：把它的进度同步到二维码下方。
        if (mQq != nullptr && mQq->exchanging()) {
          const std::string qm = mQq->exchangeMsg();
          if (!qm.empty()) {
            mUi.setQrStatus(qm);
          }
        }
        // 换票据成功（mCookie 已由后台线程写入）：统一落盘并置登录态。
        if (mQq != nullptr && mQq->loggedIn() && !mQqSaved) {
          mQqSaved = true;
          const std::string qck = mQq->cookie();
          if (!qck.empty()) {
            std::ofstream qout(mDataDir + "/qq_cookie.txt", std::ios::trunc);
            if (qout.is_open()) {
              qout << qck << "\n";
            }
            mQq->setCookie(qck);
          }
          mUi.setAccountStateFor("qq", true, "QQ 用户");
          mUi.closeLogin();
          mUi.notify("QQ 音乐登录成功", 2500);
          __android_log_print(ANDROID_LOG_INFO, kTag,
                              "QQ 登录成功 cookie=%zu 字节", qck.size());
        }
        // ---- QQ 登录态过期自检：过期就自动退出登录 ----
        if (mQq != nullptr && mQq->loggedIn()) {
          mQq->requestSessionCheck(false);
          if (mQq->takeSessionExpired()) {
            mQqSaved = false;
            std::error_code qec;
            std::filesystem::remove(mDataDir + "/qq_cookie.txt", qec);
            mQq->clearCookie();
            mUi.setAccountStateFor("qq", false, "");
            mUi.notify("QQ 音乐登录已过期，请重新登录", 3000);
            __android_log_print(ANDROID_LOG_INFO, kTag,
                                "QQ 登录已过期，已自动退出登录");
          }
        }
        // ---- 网易云扫码登录 ----
        if (mUi.takePendingNeteaseLogin() != 0 && mNetease != nullptr) {
          std::string qrContent;
          if (mNetease->requestQrLogin(qrContent)) {
            mUi.uploadQrUrl(qrContent);
            mUi.setQrStatus("用网易云 App 扫码登录");
            mNeteasePollAt = 0;
            // 玩家主动取码，重置自动刷新限频。
            mNeteaseQrAt = 0;
          } else {
            mUi.setQrStatus("取二维码失败: " + mNetease->lastError());
            __android_log_print(ANDROID_LOG_WARN, kTag, "网易云取码失败: %s",
                                mNetease->lastError().c_str());
          }
        }
        if (mNetease != nullptr && !mNetease->qrKey().empty() &&
            !mNetease->loggedIn()) {
          const long long neNow = static_cast<long long>(
              std::chrono::duration_cast<std::chrono::milliseconds>(
                  std::chrono::steady_clock::now().time_since_epoch())
                  .count());
          if (mNeteasePollAt == 0 || neNow - mNeteasePollAt > 1200) {
            mNeteasePollAt = neNow;
            std::string ck;
            std::string msg;
            const int code = mNetease->pollQrLogin(ck, msg);
            if (code == 803) {
              if (!ck.empty()) {
                // 凭证落盘：下次启动直接可用。
                mUi.setNeteaseCookie(ck);
                mUi.persistState();
                // 再写一份独立文件。ui.json 会参与镜像覆盖，
                // 这份不参与，只作为「被旧镜像冲掉时」的兜底。
                {
                  std::error_code cec;
                  std::ofstream co(mBackupDir + "/netease_cookie.txt",
                                   std::ios::trunc);
                  if (co.is_open()) {
                    co << ck << "\n";
                    co.close();
                    __android_log_print(ANDROID_LOG_INFO, kTag,
                                        "网易云 cookie 已写独立备份 %zu 字节",
                                        ck.size());
                  }
                }
                mUi.setNeteaseLogged(true);
                mUi.setQrStatus("登录成功");
                mUi.notify("网易云登录成功", 2500);
                __android_log_print(ANDROID_LOG_INFO, kTag,
                                    "网易云登录成功，cookie=%zu 字节",
                                    ck.size());
                // 登录成功后自动收起登录页：否则玩家停在二维码页，
                // 看到「登录成功」却还要自己找返回，像是没登上。
                mUi.closeLogin();
                // 带 MUSIC_U 的每日推荐是个性化的，与匿名内容不同，
                // 拉一次既能填满列表，也能确认凭证真的生效。
                mNeteaseDailyPending.store(true);
              } else {
                // 服务端确认了，但凭证没带回来：不能假装登录成功。
                // 否则下次启动仍是未登录，用户会以为「白授权了」。
                mUi.setQrStatus("已确认但未取到凭证，请重新扫码");
                mUi.notify("登录凭证未取到，请重新扫码", 3000);
                __android_log_print(ANDROID_LOG_WARN, kTag,
                                    "803 但 ck 为空，不落盘");
              }
              mNeteasePollAt = 0;
            } else if (code == 802) {
              mUi.setQrStatus("已扫码，请在手机上确认");
            } else if (code == 800) {
              // 已经登录成功就不要再覆盖成过期。
              if (!mNetease->loggedIn()) {
                // 过期就自动换一张。原来只提示「请退出重开」，
                // 玩家真得关游戏重进，等于把登录流程做断了。
                // 30 秒限频：服务端连续回 800 时不会疯狂取码。
                if (mNeteaseQrAt == 0 || neNow - mNeteaseQrAt > 30000) {
                  mNeteaseQrAt = neNow;
                  std::string fresh;
                  if (mNetease->requestQrLogin(fresh)) {
                    mUi.uploadQrUrl(fresh);
                    mUi.setQrStatus("二维码已刷新，请用网易云 App 扫");
                    mNeteasePollAt = 0;
                    __android_log_print(ANDROID_LOG_INFO, kTag,
                                        "网易云二维码过期，已自动刷新");
                  } else {
                    mUi.setQrStatus("二维码已过期，点刷新重试");
                  }
                } else {
                  mUi.setQrStatus("二维码已过期，点刷新重试");
                }
              }
            }
          }
        }
        // ---- 歌源切换：界面登记了意愿就在这里执行（锁外） ----
        {
          const int wantSrc = mUi.takePendingSource();
          if (wantSrc >= 0) {
            // 顺序必须与 HudUi 里的 kSources 完全一致。
            static const char *kSrcKeys[4] = {"kugoucon", "kugou", "netease",
                                              "local"};
            const std::string key = (wantSrc < 4)
                                        ? kSrcKeys[wantSrc]
                                        : std::string("kugoucon");
            if (key == "kugoucon") {
              // 概念版：dlopen 本地服务库，与「酷狗音乐」是两套东西。
              if (mEngine != nullptr && mKugou != nullptr) {
                mEngine->setProvider(mKugou.get());
              }
              mUi.markSourceSwitch();
              mUi.setMusicSource(key);
              mUi.resetToRecommendTab();
              // 切源必须立刻落盘，否则重启又回到上一个源。
              mUi.persistState();
              {
                std::ofstream srcOut(mDataDir + "/source.txt", std::ios::trunc);
                if (srcOut.is_open()) {
                  srcOut << key << "\n";
                }
              }
              // 概念版的首屏子页签是「红心」（上面的 resetToRecommendTab
              // 已把 mRecTab 置 0）。必须立刻把它拉起来：
              //
              // 原来这个分支什么都不加载，而其他四个源切进来都会立刻
              // setListTracks，于是页签写着「红心」、列表却停在上一个源的
              // 残留上 —— 上一源若是酷狗音乐的「歌单」，看着就像探索的歌单。
              //
              // 三个缓存一起清：mRecCache 被 kugoucon / kugou / netease
              // 共用，不清就会跨源串数据。
              for (auto &slot : mRecCache) {
                slot.clear();
              }
              mRecommendList.clear();
              mUi.setListTracks({});
              mFavoritesPending.store(true);
              // 切源后也按该源的记忆子页签加载一次，避免停在空列表。
              mUi.requestRecReload();
              mUi.notify("已切到酷狗概念版", 1500);
              __android_log_print(ANDROID_LOG_INFO, kTag, "歌源切换 -> %s",
                                  key.c_str());
            } else if (key == "kugou") {
              // 酷狗音乐：独立 web 源，全程 m 站公开接口，
              // 与概念版不共用一个 Provider、不共用登录态与收藏。
              if (mEngine != nullptr && mKugouWeb != nullptr) {
                mEngine->setProvider(mKugouWeb.get());
              }
              mUi.markSourceSwitch();
              mUi.setMusicSource(key);
              mUi.resetToRecommendTab();
              mUi.persistState();
              {
                std::ofstream srcOut(mDataDir + "/source.txt", std::ios::trunc);
                if (srcOut.is_open()) {
                  srcOut << key << "\n";
                }
              }
              // 第一个子页签是「推荐」，切进来就该加载推荐，
              // 否则页签写着推荐、列表却是热歌榜，点推荐还不会重载。
              const bool kwOk =
                  (mKugouWeb != nullptr) && mKugouWeb->loadRecommend(100);
              if (kwOk) {
                const std::vector<musicmod::Track> list = mKugouWeb->tracks();
                mUi.setListTracks(list);
                mUi.notify("已切到酷狗音乐", 1800);
                __android_log_print(ANDROID_LOG_INFO, kTag,
                                    "歌源切换 -> kugou(web) %zu 首",
                                    list.size());
              } else {
                mUi.notify(mKugouWeb == nullptr
                               ? std::string("酷狗音乐初始化失败")
                               : ("酷狗音乐: " + mKugouWeb->lastError()),
                           3000);
                __android_log_print(ANDROID_LOG_WARN, kTag,
                                    "歌源切换 -> kugou(web) 失败");
              }
            } else if (key == "local" && mLocal != nullptr) {
              if (mEngine != nullptr) {
                mEngine->setProvider(mLocal.get());
              }
              mUi.markSourceSwitch();
              mUi.setMusicSource("local");
              mUi.resetToRecommendTab();
              mUi.persistState();
              {
                std::ofstream srcOut(mDataDir + "/source.txt", std::ios::trunc);
                if (srcOut.is_open()) {
                  srcOut << "local\n";
                }
              }
              // 搜索页在本地源下就是目录输入框，直接带玩家过去。
              mUi.focusSearchTab();
              if (mLocal->dir().empty()) {
                mUi.notify("在下方输入框填本地音乐目录，再点确定", 3500);
              } else if (mLocal->scan()) {
                const std::vector<musicmod::Track> list = mLocal->tracks();
                mUi.setListTracks(list);
                mUi.notify("本地音乐已载入", 1800);
              } else {
                mUi.notify("本地: " + mLocal->lastError(), 3000);
              }
              __android_log_print(ANDROID_LOG_INFO, kTag,
                                  "歌源切换 -> local dir=%s",
                                  mLocal->dir().c_str());
            } else if (key == "qq" && mQq != nullptr) {
              if (mEngine != nullptr) {
                mEngine->setProvider(mQq.get());
              }
              mUi.markSourceSwitch();
              mUi.setMusicSource("qq");
              mUi.resetToRecommendTab();
              mUi.persistState();
              {
                std::ofstream srcOut(mDataDir + "/source.txt", std::ios::trunc);
                if (srcOut.is_open()) {
                  srcOut << "qq\n";
                }
              }
              // 未登录也能拉榜单，先把列表填上；播放会在 AudioEngine 预检处
              // 被拦下并给出「需要登录 QQ 音乐」。
              if (mQq->loadRanking(4, 30)) {
                const std::vector<musicmod::Track> list = mQq->tracks();
                mUi.setListTracks(list);
                mUi.notify("QQ 音乐 · 流行指数 " +
                               std::to_string(list.size()) +
                               " 首（播放需登录）",
                           2200);
                __android_log_print(ANDROID_LOG_INFO, kTag,
                                    "歌源切换 -> qq 榜单 %zu 首", list.size());
              } else {
                mUi.notify("QQ 音乐: " + mQq->lastError(), 3000);
                __android_log_print(ANDROID_LOG_WARN, kTag,
                                    "歌源切换 -> qq 失败: %s",
                                    mQq->lastError().c_str());
              }
            } else if (key == "netease" && mNetease != nullptr) {
              if (mEngine != nullptr) {
                mEngine->setProvider(mNetease.get());
              }
              mUi.markSourceSwitch();
              mUi.setMusicSource("netease");
              mUi.resetToRecommendTab();
              mUi.persistState();
              {
                std::ofstream srcOut(mDataDir + "/source.txt", std::ios::trunc);
                if (srcOut.is_open()) {
                  srcOut << "netease\n";
                }
              }
              // 这里在工作线程，阻塞不影响绘制。
              // 只换列表，不换播放队列：正在播的歌继续播，
              // 玩家点了新列表里的歌才走网易云解析。
              //
              // 首屏用「每日推荐」而不是拿「热门」两个字去搜索：
              // 原来那句「已切到网易云 30 首」其实是搜索分页条数，
              // 既不是推荐也不是榜单，看着莫名其妙。
              bool okInit = mNetease->loadDailyRecommend();
              std::string initLabel = "每日推荐";
              if (!okInit) {
                okInit = mNetease->loadRanking();
                initLabel = "热歌榜";
              }
              if (okInit) {
                const std::vector<musicmod::Track> list = mNetease->tracks();
                mUi.setListTracks(list);
                mUi.notify("网易云 · " + initLabel, 1800);
                __android_log_print(ANDROID_LOG_INFO, kTag,
                                    "歌源切换 -> netease %s %zu 首",
                                    initLabel.c_str(), list.size());
              } else {
                mUi.notify("网易云失败: " + mNetease->lastError(), 3000);
                __android_log_print(ANDROID_LOG_WARN, kTag,
                                    "歌源切换 -> netease 失败: %s",
                                    mNetease->lastError().c_str());
              }
            } else {
              // 其余源还没实现，明确告知，不做假切换。
              __android_log_print(ANDROID_LOG_WARN, kTag,
                                  "音源 %s 尚未接入，保持当前源",
                                  key.c_str());
              mUi.notify("该歌源还没接入", 1800);
            }
          }
        }
        // ---- 按当前子页签重载：进世界 / 切源后自动拉一次 ----
        // 原来只有点页签才发请求，首次进世界列表是空的。
        if (mUi.takeRecReload() != 0) {
          const int sub = std::max(0, std::min(2, mUi.currentRecTab()));
          if (sub == 0) {
            mFavoritesPending.store(true);
          } else {
            std::lock_guard<std::mutex> lock(mSearchMutex);
            mSearchKeyword.clear();
            // sub 1 → target 2（探索）；sub 2 → target 3（小众）
            mSearchTarget = 1 + sub;
            mSearchPending = true;
          }
          __android_log_print(ANDROID_LOG_INFO, kTag, "重载子页签 sub=%d", sub);
        }
        // ---- 本地目录：界面交了新路径就在这里扫（锁外，可能很慢） ----
        {
          const std::string newDir = mUi.takeLocalDirRequest();
          if (!newDir.empty() && mLocal != nullptr) {
            mLocal->setDir(newDir);
            if (mEngine != nullptr) {
              mEngine->setProvider(mLocal.get());
            }
            if (mLocal->scan()) {
              const std::vector<musicmod::Track> list = mLocal->tracks();
              mUi.setListTracks(list);
              mUi.notify("本地音乐已载入", 2000);
            } else {
              mUi.notify("本地: " + mLocal->lastError(), 3000);
            }
            __android_log_print(ANDROID_LOG_INFO, kTag,
                                "本地目录扫描完成 dir=%s", newDir.c_str());
          }
        }
        // ---- 行内收藏：点歌曲行右端的心形 ----
        const int favRow = mUi.takePendingFavTrack();
        if (favRow >= 0) {
          const std::string favSrc = mUi.musicSource();
          // 只有概念版支持收藏：酷狗音乐走网页接口（没有登录态），
          // 网易云的「喜欢」需要 csrf 令牌，本地文件没有收藏概念。
          // 这里必须按源说清楚，绝不能拿别的源的数据顶上去。
          if (favSrc != "kugoucon") {
            if (favSrc == "netease") {
              mUi.notify("网易云暂不支持在模组内收藏，请到 App 里操作", 3000);
            } else if (favSrc == "local") {
              mUi.notify("本地音乐没有收藏", 2500);
            } else {
              mUi.notify("酷狗音乐网页版不支持收藏，请用酷狗概念版", 3000);
            }
          } else if (mKugou == nullptr || !mKugou->loggedIn()) {
            mUi.notify("请先登录", 2000);
          } else {
            const std::vector<musicmod::Track> &shown = mUi.activeTracks();
            if (static_cast<std::size_t>(favRow) < shown.size()) {
              const musicmod::Track track = shown[favRow];
              const bool wasFav = mUi.isTrackFavorited(track.id);
              const bool ok = wasFav ? mKugou->removeFromFavorites(track)
                                     : mKugou->addToFavorites(track);
              if (ok) {
                // 先做本地乐观更新：手指松开的瞬间爱心就要变，
                // 不能等一次网络往返。
                mUi.setTrackFavoritedById(track.id, !wasFav);
                // 然后用服务端真值校正：
                //   1) 重置限频，强制下一次循环发出 fetchFavoriteHashes
                //   2) 让收藏列表失效，进收藏页时会重新 loadFavorites
                // 少这一步，任何一次「用旧数据重建集合」都会把爱心翻回去。
                mFavIdsLastSentMs = 0;
                mFavIdsRequest.store(1);
                mFavoritesPending.store(true);
                mUi.notify(wasFav ? "已取消收藏" : "已收藏", 1600);
                __android_log_print(ANDROID_LOG_INFO, kTag,
                                    "行内收藏: %s -> %s", track.title.c_str(),
                                    wasFav ? "取消" : "收藏");
              } else {
                mUi.notify("收藏失败: " + mKugou->lastError(), 3000);
                __android_log_print(ANDROID_LOG_WARN, kTag, "行内收藏失败: %s",
                                    mKugou->lastError().c_str());
              }
            }
          }
        }
        // 点了某个歌单：拉它的曲目，然后进第二层。
        std::string openId = mUi.takeOpenPlaylistRequest();
        // local / kugou 没有可打开的在线歌单。这里必须接住并说明，
        // 否则 openId 被取走后无人处理，玩家点了完全没反应。
        if (!openId.empty() && mUi.musicSource() != "netease" &&
            mUi.musicSource() != "kugoucon") {
          mUi.notify(mUi.musicSource() == "local"
                         ? "本地音乐没有在线歌单"
                         : "酷狗音乐网页版不支持打开歌单，请用酷狗概念版",
                     3000);
          openId.clear();
        }
        // 网易云：按歌单 id 直接拉曲目，没有 gid 那一套。
        if (!openId.empty() && mUi.musicSource() == "netease" &&
            mNetease != nullptr) {
          std::string openName = openId;
          bool neDefault = false;
          for (const auto &pl : mNetease->playlists()) {
            if (pl.id == openId) {
              openName = pl.name;
              neDefault = pl.isDefault;
              break;
            }
          }
          if (mNetease->loadPlaylistTracks(openId)) {
            const std::vector<musicmod::Track> songs = mNetease->tracks();
            mFavoriteList = songs;
            mUi.setListTracks(songs);
            if (neDefault) {
              std::set<std::string> favIds;
              for (const auto &t : songs) {
                if (!t.id.empty()) {
                  favIds.insert(t.id);
                }
              }
              mUi.setFavoriteIds(favIds);
            }
            mUi.enterFavoritePlaylist(openId, openName);
            __android_log_print(ANDROID_LOG_INFO, kTag,
                                "网易云歌单已打开 %s 共 %zu 首", openName.c_str(),
                                songs.size());
          } else {
            mUi.notify("打开歌单失败[" + openName + "]: " + mNetease->lastError(),
                       4000);
            __android_log_print(ANDROID_LOG_WARN, kTag, "网易云歌单失败: %s",
                                mNetease->lastError().c_str());
          }
        }
        if (!openId.empty() && mUi.musicSource() == "kugoucon" &&
            mKugou != nullptr && mKugou->loggedIn()) {
          // 歌单名先查出来：打开失败的提示里也要用它，
          // 所以不能声明在成功分支里。
          std::string openName = openId;
          std::string openGid;
          bool isDefaultList = false;
          for (const auto &pl : mKugou->playlists()) {
            if (pl.id == openId) {
              openName = pl.name;
              openGid = pl.gid;
              isDefaultList = pl.isDefault;
              break;
            }
          }
          // gid 必须传：收藏来的别人的歌单只能靠它查到歌曲。
          if (mKugou->loadPlaylistTracks(openId, openGid)) {
            const std::vector<musicmod::Track> songs = mKugou->tracks();
            mFavoriteList = songs;
            mUi.setListTracks(songs);
            // 不要用「正在浏览的歌单」当收藏目标。
            // 玩家打开某个歌单只是看看，不代表他要往那儿收藏；
            // 之前这一行会让爱心加到你正在浏览的歌单，
            // 然后你去「默认收藏」里找当然找不到。
            // 收藏目标固定由 is_def==1 决定，见 favoritesListId()。
            // 「默认收藏」这一层的歌曲本身就是收藏内容：把 id 灌进集合，
            // 行内心形才会显示实心。这条路径原来从不灌集合，
            // 所以收藏页第二层整列都是空心，看起来像「收藏了却没收藏」。
            if (isDefaultList) {
              std::set<std::string> favIds;
              for (const auto &t : songs) {
                if (!t.id.empty()) {
                  favIds.insert(t.id);
                }
              }
              mUi.setFavoriteIds(favIds);
            }
            mUi.enterFavoritePlaylist(openId, openName);
            __android_log_print(ANDROID_LOG_INFO, kTag,
                                "歌单已打开 %s 共 %zu 首", openName.c_str(),
                                songs.size());
          } else {
            mUi.notify("打开歌单失败[" + openName + "]: " +
                           mKugou->lastError(),
                       4000);
            __android_log_print(ANDROID_LOG_WARN, kTag, "打开歌单失败: %s",
                                mKugou->lastError().c_str());
          }
        }
      }

      // 处理界面提交的搜索请求。
      bool doSearch = false;
      std::string keyword;
      int target = 0;
      // 搜索分类：0=单曲 1=专辑 2=歌手。
      const int searchKind = mUi.searchKind();
      if (mFavoritesPending.exchange(false)) {
        const std::string fsrcFav = mUi.musicSource();
        if (fsrcFav == "netease" && mNetease != nullptr) {
          // 网易云：拉「我喜欢的音乐」那张歌单。
          if (mNetease->loadFavorites()) {
            mFavoriteList = mNetease->tracks();
            mRecCache[0] = mFavoriteList;
            std::set<std::string> favIds;
            for (const auto &t : mFavoriteList) {
              if (!t.id.empty()) {
                favIds.insert(t.id);
              }
            }
            mUi.setFavoriteIds(favIds);
            if (mUi.currentTab() == 1 && mUi.currentRecTab() == 0) {
              mUi.setListTracks(mRecCache[0]);
            }
            __android_log_print(ANDROID_LOG_INFO, kTag, "网易云我喜欢 %zu 首",
                                mFavoriteList.size());
          } else {
            __android_log_print(ANDROID_LOG_WARN, kTag, "网易云我喜欢失败: %s",
                                mNetease->lastError().c_str());
          }
        } else if ((fsrcFav == "kugoucon" || fsrcFav == "kugou") &&
                   mKugou != nullptr) {
          // 同一个酷狗账号：酷狗音乐的收藏直接读服务库。
          // 原来 kugou 落到 else 被清空，等于这个源根本没有收藏。
          if (mKugou->loadFavorites()) {
            // 只有拉取成功才覆盖缓存。失败时 tracks() 里仍是上一次搜索
            // 的结果，直接赋值会让红心列表变成搜索列表。
            mFavoriteList = mKugou->tracks();
            mRecCache[0] = mFavoriteList;
            {
              std::set<std::string> favIds;
              for (const auto &t : mFavoriteList) {
                if (!t.id.empty()) {
                  favIds.insert(t.id);
                }
              }
              mUi.setFavoriteIds(favIds);
            }
            if (mUi.currentTab() == 1 && mUi.currentRecTab() == 0) {
              mUi.setListTracks(mRecCache[0]);
            }
          } else {
            // 失败必须清缓存 + 清显示：
            // 原来失败什么都不做，下次进红心会看到上一次的旧数据。
            mRecCache[0].clear();
            mFavoriteList.clear();
            if (mUi.currentTab() == 1 && mUi.currentRecTab() == 0) {
              mUi.setListTracks({});
            }
            __android_log_print(ANDROID_LOG_WARN, kTag, "红心加载失败: %s",
                                mKugou->lastError().c_str());
          }
        } else {
          // 不支持收藏的源：清空，避免把上一个源的收藏留在屏幕上。
          mUi.setFavoriteIds({});
          mUi.notify(fsrcFav == "local"
                         ? "本地音乐没有收藏，列表就是目录里的歌"
                         : "酷狗音乐网页版不支持收藏，请用酷狗概念版",
                     3000);
        }
        mUi.refresh(true);
      }
      {
        std::lock_guard<std::mutex> lock(mSearchMutex);
        if (mSearchPending) {
          mSearchPending = false;
          doSearch = true;
          keyword = mSearchKeyword;
          target = mSearchTarget;
        }
      }
      // 酷狗音乐（web 源）：搜索走 m 站接口，不碰概念版服务库。
      if (doSearch && mUi.musicSource() == "kugou" && mKugouWeb != nullptr) {
        // 搜索一页 30：酷狗 mobilesearch 的 pagesize 在 30 稳定，
        // 再大返回值会被服务端截断且偶发空列表，不是随手拍的数。
        if (mKugouWeb->search(keyword, 30)) {
          mUi.exitAlbumView();
          mSearchList = mKugouWeb->tracks();
          if (mUi.currentTab() == 0) {
            mUi.setListTracks(mSearchList);
          }
          mUi.notify("搜索完成", 1500);
          __android_log_print(ANDROID_LOG_INFO, kTag,
                              "酷狗 web 搜索 %s -> %zu 首", keyword.c_str(),
                              mSearchList.size());
        } else {
          mUi.notify("搜索失败: " + mKugouWeb->lastError(), 3000);
          __android_log_print(ANDROID_LOG_WARN, kTag,
                              "酷狗 web 搜索失败: %s",
                              mKugouWeb->lastError().c_str());
        }
        mUi.refresh(true);
        doSearch = false;
      }
      if (doSearch && mKugou != nullptr) {
        const bool daily = (target >= 2);
        // 搜索页的非单曲分类：走 searchByKind，结果不进歌曲列表。
        if (!daily && target == 0 && searchKind != 0) {
          const musicmod::SearchKind kind =
              (searchKind == 1) ? musicmod::SearchKind::Album
                                : musicmod::SearchKind::Artist;
          const bool kOk = mKugou->searchByKind(kind, keyword);
          if (kOk) {
            // 新一轮搜索开始，之前的专辑层不再成立。
            mUi.exitAlbumView();
            if (kind == musicmod::SearchKind::Album) {
              mUi.setSearchAlbums(mKugou->albums());
              __android_log_print(ANDROID_LOG_INFO, kTag,
                                  "搜索分类=专辑 命中 %zu",
                                  mKugou->albums().size());
            } else {
              mUi.setSearchArtists(mKugou->artists());
              __android_log_print(ANDROID_LOG_INFO, kTag,
                                  "搜索分类=歌手 命中 %zu",
                                  mKugou->artists().size());
            }
          } else {
            // 失败时清空对应缓存，避免旧结果留在屏幕上误导玩家。
            if (kind == musicmod::SearchKind::Album) {
              mUi.setSearchAlbums({});
            } else {
              mUi.setSearchArtists({});
            }
            mUi.notify("搜索失败: " + mKugou->lastError(), 3000);
            __android_log_print(ANDROID_LOG_WARN, kTag,
                                "分类搜索失败 kind=%d err=%s", searchKind,
                                mKugou->lastError().c_str());
          }
        } else {
        const bool ok =
            daily ? mKugou->loadDailyRecommend(target - 2)
                  : mKugou->search(keyword);
        if (ok) {
          mUi.exitAlbumView();
          auto list = mKugou->tracks();
          if (target <= 1) {
            // 0 和 1 都是搜索：0 是默认/单曲，1 是搜索页提交。
            //
            // 原来只有 0 走这里，1 落进 else，被算成 sub = 1 - 1 = 0，
            // 也就是把搜索结果写进了「红心」缓存槽。之后点红心，
            // setListTracks(mRecCache[0]) 显示的就是搜索/探索的歌 ——
            // 这就是「红心页里是探索歌单」的根因。
            mSearchList = std::move(list);
            if (mUi.currentTab() == 0) {
              mUi.setListTracks(mSearchList);
            }
          } else {
            mRecommendList = std::move(list);
            // 按目标子页写入对应缓存，切页时不再互相污染。
            // target 2 是「探索」、3 是「小众」，对应缓存槽 1 和 2。
            const int sub = std::max(0, std::min(2, target - 1));
            mRecCache[sub] = mRecommendList;
            if (mUi.currentTab() == 1 && mUi.currentRecTab() == sub) {
              mUi.setListTracks(mRecCache[sub]);
            }
          }
        } else {
          __android_log_print(ANDROID_LOG_WARN, kTag, "加载失败: %s",
                              daily ? "每日推荐" : keyword.c_str());
        }
        }
        mUi.refresh(true);
      }

      // 登录页动作：发码或提交登录，都在工作线程里执行。
      int loginAction = 0;
      {
        std::lock_guard<std::mutex> lock(mLoginMutex);
        loginAction = mLoginAction;
        mLoginAction = 0;
      }
      if (loginAction != 0 && mKugou != nullptr) {
        const std::string phone = mUi.loginPhone();
        const std::string code = mUi.loginCode();
        __android_log_print(ANDROID_LOG_INFO, kTag,
                            "登录动作=%d 手机号=%zu位 验证码=%zu位", loginAction,
                            phone.size(), code.size());
        if (phone.size() != 11 || phone[0] != '1') {
          mUi.setSmsHint("手机号需 11 位");
          mUi.notify("手机号格式不对", 3000);
        } else if (loginAction == 1) {
          mUi.setSmsSendState(1, "发送中");
          const bool ok = mKugou->loginSmsSend(phone);
          if (ok) {
            mUi.setSmsSendState(2, "验证码已发送");
            mUi.notify("验证码已发送", 3000);
          } else {
            mUi.setSmsSendState(3, "发送失败: " + mKugou->lastError());
            mUi.notify("发送失败: " + mKugou->lastError(), 4000);
          }
        } else if (code.empty()) {
          mUi.setSmsHint("验证码未填写");
          mUi.notify("验证码未填写", 3000);
        } else {
          const bool ok = mKugou->loginSmsSubmit(phone, code);
          if (ok) {
            mUi.setSmsHint("登录成功");
            mUi.notify("登录成功", 3000);
            mKugouLoginSynced = true;
            mUi.setAccountState(true, mKugou->userId());
            mUi.closeLogin();
            // 同样不要在这里预取收藏：登录后页面往往停在推荐页红心，
            // 预取会把列表和播放队列一起换成收藏列表。
          } else {
            // 失败原因直接贴在登录页标题旁，不用等提示条消失。
            mUi.setSmsHint("登录失败: " + mKugou->lastError());
            mUi.notify("登录失败: " + mKugou->lastError(), 4000);
          }
        }
      }
      // 退出登录请求。
      if (mUi.takeLogoutRequest() != 0) {
        const std::string logoutSrc = mUi.musicSource();
        if (logoutSrc == "netease") {
          // 网易云要清它自己的 cookie，同时删掉独立备份文件，
          // 否则下次启动又会从备份里恢复回来，等于退不掉。
          if (mNetease != nullptr) {
            mNetease->setCookie(std::string());
          }
          mUi.setNeteaseCookie(std::string());
          mUi.setNeteaseLogged(false);
          mUi.persistState();
          std::error_code lec;
          std::filesystem::remove(mBackupDir + "/netease_cookie.txt", lec);
          __android_log_print(ANDROID_LOG_INFO, kTag, "网易云已退出，凭证已清除");
        } else if (mKugou != nullptr) {
          mKugou->logout();
        }
        mUi.setAccountState(false, std::string());
        mUi.clearAvatar();
        mUi.closeLogin();
        mUi.notify(logoutSrc == "netease" ? "已退出网易云" : "已退出登录", 3000);
      }
      // 每次启动模组检查一次当日会员有没有领。
      // 只在已登录时做，且每个进程只尝试一次，避免反复打接口。
      // 接口本身幂等：当天已领过会返回「今日已签到」，不会重复发放。
      static bool vipAutoChecked = false;
      if (!vipAutoChecked && mUi.musicSource() == "kugoucon" &&
          mKugou != nullptr && mKugou->loggedIn()) {
        vipAutoChecked = true;
        std::string message;
        const bool ok = mKugou->claimVip(message);
        __android_log_print(ANDROID_LOG_INFO, kTag,
                            "启动自检会员: ok=%d %s", ok ? 1 : 0,
                            message.c_str());
        // 只有确实领到了才提示，已领过不打扰玩家。
        if (ok && message.find("签到成功") != std::string::npos) {
          mUi.notify("今日会员已自动领取", 3000);
        }
      }
      // 看广告领会员：模组里没有广告 SDK，也没有对应的服务端接口，
      // 这里只做入口提示，绝不伪造奖励。
      if (mUi.takeAdVipRequest() != 0) {
        mUi.notify("看广告领会员需要在酷狗概念版 App 内完成", 3500);
        __android_log_print(ANDROID_LOG_INFO, kTag,
                            "看广告领会员: 提示用户到概念版 App");
      }
      // 领取一天会员。这是酷狗概念版专属接口，其他源绝不能走到这里，
      // 否则网易云/酷狗音乐的账号会被拿去领概念版的会员。
      if (mUi.takeVipRequest() != 0) {
        if (mUi.musicSource() != "kugoucon") {
          mUi.notify("每日会员只有酷狗概念版有", 3000);
          __android_log_print(ANDROID_LOG_INFO, kTag,
                              "领取会员: 当前源[%s]没有该权益，已拒绝",
                              mUi.musicSource().c_str());
        } else if (mKugou != nullptr) {
          std::string message;
          const bool ok = mKugou->claimVip(message);
          mUi.notify(ok ? "领取成功: " + message : "领取失败: " + message,
                     4000);
          __android_log_print(ANDROID_LOG_INFO, kTag, "领取会员: ok=%d %s",
                              ok ? 1 : 0, message.c_str());
        }
      }
      // 可听区间：切歌后查一次当前曲目在当前账号下的权限，
      // 交给 UI 画在进度条上（会员/试听只放一段）。
      if (mEngine != nullptr) {
        const musicmod::Track *curA = mEngine->currentTrack();
        if (curA != nullptr && !curA->id.empty() &&
            curA->id != mAccessSyncId) {
          mAccessSyncId = curA->id;
          long long aS = 0;
          long long aE = 0;
          int fee = 0;
          musicmod::IMusicProvider *prov =
              mEngine->providerFor(curA->source);
          if (prov != nullptr) {
            prov->accessInfo(*curA, aS, aE, fee);
          }
          mUi.setTrackAccess(fee, aS, aE);
        }
      }
      // 启动后自检一次网易云登录态：cookie 可能过期，
      // 但界面不该凭「文件里有字符串」就显示已登录。
      if (mNetease != nullptr && !mNeteaseChecked) {
        mNeteaseChecked = true;
        if (mNetease->loggedIn()) {
          const bool ok = mNetease->checkLogin();
          mUi.setNeteaseLogged(ok);
          __android_log_print(ANDROID_LOG_INFO, kTag, "网易云登录自检结果=%d",
                              ok ? 1 : 0);
        }
      }
      // 酷狗 token 是异步从 session.json 载入的（KugouProvider::init 在工作线程）。
      // 启动早期 setAccountState 读到的是 false，之后没有第二次同步，
      // 界面就一直显示未登录 —— 看起来就是「登录状态没保存」。
      if (!mKugouLoginSynced && mKugou != nullptr && mKugou->loggedIn()) {
        mKugouLoginSynced = true;
        mUi.setAccountStateFor("kugoucon", true, mKugou->userId());
        // 酷狗音乐与酷狗概念版共用同一账号：登录一次，两边都算已登录。
        mUi.setAccountStateFor("kugou", true, mKugou->userId());
        mFavIdsRequest.store(1);
        __android_log_print(ANDROID_LOG_INFO, kTag,
                            "酷狗登录态补齐(异步): 用户=%s",
                            mKugou->userId().c_str());
      }
      // 启动恢复歌源：等 HudUi 的 loadState 跑完再做一次。
      // 放在这里而不是 load()，是因为 loadState 在工作线程、更晚执行；
      // 提前读会拿到默认值并把文件覆盖掉（这正是歌源每次重启都回退的原因）。
      if (!mBootSourceApplied) {
        mBootSourceApplied = true;
        // 优先读独立文件：ui.json 的 musicSource 行在实机上读不到
        // （同文件的 mode 行却正常），独立文件逻辑最短，最可靠。
        std::string bootSrc;
        {
          std::ifstream srcIn(mDataDir + "/source.txt");
          std::string line;
          if (srcIn.is_open() && std::getline(srcIn, line)) {
            while (!line.empty() &&
                   (line.back() == '\r' || line.back() == '\n' ||
                    line.back() == ' ')) {
              line.pop_back();
            }
            bootSrc = line;
          }
        }
        // QQ 音乐暂时下架：源面板里已经没有这一项，历史记录要踢回去，
        // 否则启动后会停在一个切不回来、也播不了的源上。
        if (bootSrc == "qq") {
          bootSrc = "kugoucon";
        }
        if (bootSrc != "kugoucon" && bootSrc != "kugou" &&
            bootSrc != "netease" && bootSrc != "local") {
          bootSrc = mUi.musicSource();
        }
        if (bootSrc == "qq") {
          bootSrc = "kugoucon";
        }
        mUi.setMusicSource(bootSrc);
        __android_log_print(ANDROID_LOG_INFO, kTag, "歌源独立文件: [%s]",
                            bootSrc.c_str());
        if (mEngine != nullptr) {
          if (bootSrc == "netease" && mNetease != nullptr) {
            mEngine->setProvider(mNetease.get());
          } else if (bootSrc == "kugou" && mKugouWeb != nullptr) {
            mEngine->setProvider(mKugouWeb.get());
          } else if (bootSrc == "local" && mLocal != nullptr) {
            mEngine->setProvider(mLocal.get());
          } else if (mKugou != nullptr) {
            mEngine->setProvider(mKugou.get());
          }
        }
        if (bootSrc == "netease") {
          mUi.setAccountState(mNetease != nullptr && mNetease->loggedIn(),
                              std::string());
        } else if (bootSrc == "kugoucon") {
          mUi.setAccountState(
              mKugou != nullptr && mKugou->loggedIn(),
              mKugou != nullptr ? mKugou->userId() : std::string());
        } else {
          mUi.setAccountState(false, std::string());
        }
        __android_log_print(ANDROID_LOG_INFO, kTag, "启动恢复歌源(延后): %s",
                            bootSrc.c_str());
      }
      mUi.processPending(*mEngine);
      // ---- 世界状态：决定整层 UI 是否显示、是否吃触摸 ----
      // worldLoaded() 靠世界存档句柄判断，退出时句柄可能延迟释放，
      // 所以连续两次采样一致才切换，避免进出世界时界面闪烁。
      // 10 拍 ≈ 160ms 采样一次，确认需要 2 次，最坏 320ms 生效。
      {
        static int wsTick = 0;
        static int wsHits = 0;
        static bool wsState = true;
        if (++wsTick >= 10) {
          wsTick = 0;
          const bool nowIn = worldLoaded();
          if (nowIn == wsState) {
            wsHits = 0;
          } else if (++wsHits >= 2) {
            wsHits = 0;
            wsState = nowIn;
            mUi.setWorldActive(nowIn);
            musicmod::webui::setVisible(nowIn);
            __android_log_print(ANDROID_LOG_INFO, kTag,
                                "世界状态切换: %s", nowIn ? "进入" : "退出");
          }
        }
      }
      // 扫码登录：界面点「登录」或「刷新二维码」时开始，之后每两秒查一次状态。
      const int qrReq = mUi.takeQrRequest();
      if (qrReq != 0) {
        // 2 = 用户手动点刷新；1 = 过期自动刷新。
        startQrLogin(qrReq == 2);
      }
      pollQrLogin(std::chrono::duration_cast<std::chrono::milliseconds>(
                      std::chrono::steady_clock::now().time_since_epoch())
                      .count());
      const auto refreshStart = std::chrono::steady_clock::now();
      mUi.refresh(syncEngine);

      // ---- WebView 数据通道 ----
      // install 时已把 WebView 内部的线程绑定解除，因此这里（工作线程）可以直接调。
      // 两个频率：状态 500ms 推一次（人眼对进度条更新的容忍度约半秒），
      // 动作 250ms 拉一次（按钮反馈要快）。
      {
        static auto lastPush = std::chrono::steady_clock::now();
        static auto lastPoll = std::chrono::steady_clock::now();
        const auto nowT = std::chrono::steady_clock::now();

        if (musicmod::webui::installed() && mEngine) {
          // 面板几何 100ms 推一次。拖动和形态动画期间必须跟得上，
          // 慢了会让「HTML 画的位置」和「C++ 判定触摸的位置」脱节。
          {
            static auto lastPanel = std::chrono::steady_clock::now();
            if (nowT - lastPanel >= std::chrono::milliseconds(100)) {
              lastPanel = nowT;
              float px = 0.0f, py = 0.0f, pw = 0.0f, ph = 0.0f;
              float sx = 1.0f, sy = 1.0f;
              mUi.panelRect(px, py, pw, ph);
              mUi.coordScale(sx, sy);
              musicmod::webui::pushPanel(px * sx, py * sy, pw * sx, ph * sy,
                                         mUi.modeCode());
              // 大面板（列表、搜索框、登录页）仍由 C++ 自己绘制，
              // 只有 Bar 和 Mini 交给 HTML。所以每拍按当前形态切一次。
              // setSkipDraw 内部会在值未变时直接返回，不会反复置脏。
              //
              // 兜底：WebView 装上了、但主线程投递一条都没打通的话，
              // HTML 层永远是空白，这时候必须让 C++ 恢复绘制。
              // 给 3 秒宽限，等第一个 tick 到位再判定。
              {
                static const auto htmlStartAt = std::chrono::steady_clock::now();
                const bool alive = musicmod::webui::mainThreadAlive();
                const bool gaveUp =
                    !alive && (nowT - htmlStartAt) > std::chrono::milliseconds(3000);
                mUi.setSkipDraw(!gaveUp && (mUi.modeCode() != 1));
              }
            }
          }
          if (nowT - lastPush >= std::chrono::milliseconds(500)) {
            lastPush = nowT;
            const auto *wt = mEngine->currentTrack();
            if (wt != nullptr) {
              long long dur = mEngine->durationMs();
              if (dur <= 0) {
                dur = wt->durationMs;
              }
              musicmod::webui::pushPlayer(
                  true, wt->title, wt->artist, "SQ",
                  static_cast<int>(mEngine->currentIndex()) + 1,
                  static_cast<int>(mEngine->trackCount()), mEngine->positionMs(), dur,
                  mEngine->playing());
            } else {
              musicmod::webui::pushPlayer(false, "", "", "", 0, 0, 0, 0, false);
            }
          }

          if (nowT - lastPoll >= std::chrono::milliseconds(250)) {
            lastPoll = nowT;
            const std::string pageUrl = musicmod::webui::currentUrl();
            const auto hashAt = pageUrl.find('#');
            if (hashAt != std::string::npos) {
              const std::string hash = pageUrl.substr(hashAt + 1);
              if (hash.rfind("act=", 0) == 0) {
                // 指令形如 act=next 或 act=seek&p=0.4231，先拆出动作名和参数
                std::string act = hash.substr(4);
                std::string param;
                const auto amp = act.find('&');
                if (amp != std::string::npos) {
                  param = act.substr(amp + 1);
                  act = act.substr(0, amp);
                }

                if (act == "next") {
                  mEngine->next();
                } else if (act == "prev") {
                  mEngine->previous();
                } else if (act == "toggle") {
                  mEngine->togglePause();
                } else if (act == "seek" && param.rfind("p=", 0) == 0) {
                  const double frac = std::atof(param.c_str() + 2);
                  long long seekDur = mEngine->durationMs();
                  if (seekDur <= 0) {
                    const auto *seekTrack = mEngine->currentTrack();
                    if (seekTrack != nullptr) {
                      seekDur = seekTrack->durationMs;
                    }
                  }
                  if (seekDur > 0 && frac >= 0.0 && frac <= 1.0) {
                    const long long targetMs =
                        static_cast<long long>(frac * static_cast<double>(seekDur));
                    mEngine->seek(targetMs);
                    __android_log_print(ANDROID_LOG_INFO, kTag,
                                        "WebView seek %.3f -> %lldms", frac, targetMs);
                  }
                }
                // 清掉指令，避免重复触发
                musicmod::webui::evalJs("location.hash=''");
              }
            }
          }
        }
      }
      const auto refreshCost =
          std::chrono::duration_cast<std::chrono::milliseconds>(
              std::chrono::steady_clock::now() - refreshStart).count();
      if (refreshCost > 100) {
        __android_log_print(ANDROID_LOG_WARN, kTag, "刷新耗时 %lld 毫秒",
                            static_cast<long long>(refreshCost));
      }
      // 每 5 秒打一次心跳。卡住时心跳停在哪个区间，就能判断是工作线程停了，
      // 还是已经进入循环但卡在刷新里。
      ++beatTicks;
      const auto beatNow = std::chrono::steady_clock::now();
      if (beatNow - lastBeat >= std::chrono::seconds(5)) {
        // 这里的第二个数字是「单次 refresh() 耗时毫秒数」，不是次数。
        // 显示 0 表示刷新很快（<1ms），属正常。原标签「刷新」容易误读成次数。
        __android_log_print(ANDROID_LOG_INFO, kTag,
                            "心跳 ticks=%d 刷新耗时=%lldms", beatTicks,
                            static_cast<long long>(refreshCost));
        beatTicks = 0;
        lastBeat = beatNow;
      }
    }

    if (mEngine) {
      mEngine->stop();
    }
    __android_log_print(ANDROID_LOG_INFO, kTag, "播放已停止");
  }

// 二维码图片存成本地文件，再走系统解码，和封面同一条路径。
  static bool writeQrImage(const std::string &image, const std::string &path) {
    std::vector<unsigned char> bytes;
    const std::string marker = "base64,";
    const auto at = image.find(marker);
    if (at != std::string::npos) {
      bytes = base64Decode(image.substr(at + marker.size()));
    } else if (image.rfind("http", 0) == 0) {
      __android_log_print(ANDROID_LOG_WARN, kTag, "二维码返回的是链接: %.80s",
                          image.c_str());
      return false;
    } else {
      bytes = base64Decode(image);
    }
    if (bytes.empty()) {
      return false;
    }
    std::FILE *file = std::fopen(path.c_str(), "wb");
    if (file == nullptr) {
      return false;
    }
    std::fwrite(bytes.data(), 1, bytes.size(), file);
    std::fclose(file);
    __android_log_print(ANDROID_LOG_INFO, kTag, "二维码图片已写入 %zu 字节",
                        bytes.size());
    return true;
  }

  // 二维码图片降到 200 像素以内再交给宿主，避免大图占用过多显存。
  static void shrinkRgba(std::vector<unsigned char> &rgba, int &width, int &height,
                         int limit) {
    if (width <= limit && height <= limit) {
      return;
    }
    const int dw = width < limit ? width : limit;
    const int dh = height < limit ? height : limit;
    std::vector<unsigned char> out(static_cast<std::size_t>(dw) * dh * 4);
    for (int y = 0; y < dh; ++y) {
      const int sy = y * height / dh;
      for (int x = 0; x < dw; ++x) {
        const int sx = x * width / dw;
        const std::size_t si =
            (static_cast<std::size_t>(sy) * width + sx) * 4;
        const std::size_t di = (static_cast<std::size_t>(y) * dw + x) * 4;
        out[di] = rgba[si];
        out[di + 1] = rgba[si + 1];
        out[di + 2] = rgba[si + 2];
        out[di + 3] = rgba[si + 3];
      }
    }
    rgba.swap(out);
    width = dw;
    height = dh;
  }

  // 把「端口 + 当前 key + 状态」落盘。日志会滚动，端口一丢就没法独立验证，
  // 落一份到数据目录后，任何时刻都能读到当前登录卡在哪一步。
  void writeQrState(const char *stage, int status) {
    if (mDataDir.empty()) {
      return;
    }
    std::ofstream out(mDataDir + "/qr_state.json");
    if (!out) {
      return;
    }
    const int port = (mKugou != nullptr) ? mKugou->port() : 0;
    const long long ts = static_cast<long long>(std::time(nullptr));
    out << "{\n";
    out << "  \"port\": " << port << ",\n";
    out << "  \"key\": \"" << mQrKey << "\",\n";
    out << "  \"url\": \"https://h5.kugou.com/apps/loginQRCode/html/index.html"
           "?appid=3116&qrcode="
        << mQrKey << "\",\n";
    out << "  \"status\": " << status << ",\n";
    out << "  \"stage\": \"" << stage << "\",\n";
    out << "  \"fail\": " << mQrFailCount << ",\n";
    out << "  \"ts\": " << ts << "\n";
    out << "}\n";
  }

  // manual=true 表示用户主动点了「刷新二维码」，此时不受防抖限制，
  // 否则会出现「点了刷新但界面没反应」的假死。
  void startQrLogin(bool manual = false) {
    // 酷狗音乐与酷狗概念版是同一个酷狗账号，共用同一条扫码通道。
    // 之前只放行 kugoucon：在「酷狗音乐」源下点登录，码画得出来，
    // 但 pollQrLogin 把轮询挡掉，扫完永远没有任何反馈。
    // 其它源（网易云 / QQ / 本地）仍然不许把酷狗码画上去。
    const std::string qrSrc = mUi.musicSource();
    if (qrSrc != "kugoucon" && qrSrc != "kugou") {
      __android_log_print(ANDROID_LOG_INFO, kTag,
                          "忽略酷狗二维码请求（当前源=%s）",
                          mUi.musicSource().c_str());
      return;
    }
    if (!mKugou) {
      mUi.setQrStatus("音源未就绪");
      return;
    }
    const long long nowMs = std::chrono::duration_cast<std::chrono::milliseconds>(
                                std::chrono::steady_clock::now().time_since_epoch())
                                .count();
    // 自动刷新（过期重试）才做四秒防抖：避免刚生成就被换掉，
    // 扫到旧 key 导致页面空白。用户手动点击一律放行。
    if (!manual && !mQrKey.empty() && nowMs - mQrLastStartMs < 4000) {
      __android_log_print(ANDROID_LOG_INFO, kTag,
                          "忽略重复刷新 距上次 %lld 毫秒",
                          static_cast<long long>(nowMs - mQrLastStartMs));
      return;
    }
    mQrLastStartMs = nowMs;
    mQrKey.clear();
    mQrNextMs = 0;
    mQrStartMs = std::chrono::duration_cast<std::chrono::milliseconds>(
                     std::chrono::steady_clock::now().time_since_epoch())
                     .count();
    mUi.clearQr();
    mUi.setQrStatus("正在获取官方二维码");
    const std::string path = mDataDir + "/qr.png";
    for (int attempt = 0; attempt < 2; ++attempt) {
      std::string key;
      std::string image;
      if (!mKugou->loginQrStart(key, image)) {
        __android_log_print(ANDROID_LOG_WARN, kTag, "官方二维码第 %d 次获取失败",
                            attempt + 1);
        continue;
      }
      // 原图落盘只为了排查；服务只给 key 时就不落盘。
      std::vector<unsigned char> rgba;
      int width = 0;
      int height = 0;
      bool shown = false;
      if (!image.empty() && writeQrImage(image, path) &&
          decodeCover(mJavaVm, path, rgba, width, height)) {
        shown = mUi.uploadQr(rgba, width, height);
      }
      if (!shown) {
        // 服务没给图，或者图解不开时，用 key 自己拼标准登录链接生成。
        const std::string loginUrl =
            "https://h5.kugou.com/apps/loginQRCode/html/index.html?appid=3116"
            "&qrcode=" +
            key;
        shown = mUi.uploadQrUrl(loginUrl);
      }
      if (!shown) {
        continue;
      }
      mQrKey = key;
      mQrNextMs = 0;
      writeQrState("created", 0);
      static int qrSeq = 0;
      ++qrSeq;
      mUi.setQrStatus("官方二维码已生成 第 " + std::to_string(qrSeq) + " 次");
      return;
    }
    mUi.setQrStatus("二维码获取失败, 点刷新重试");
  }

  void pollQrLogin(long long now) {
    // 酷狗音乐与概念版同一账号：两个源都要轮询。否则「酷狗音乐」源
    // 下扫完码也拿不到 token，界面永远停在等待扫码。
    // 其它源不应打酷狗接口。
    const std::string pollSrc = mUi.musicSource();
    if (pollSrc != "kugoucon" && pollSrc != "kugou") {
      return;
    }
    if (mQrKey.empty() || !mKugou || now < mQrNextMs) {
      return;
    }
    // 轮询最多三分钟，避免登录页长时间停在后台反复请求。
    if (now - mQrStartMs > 180000) {
      mQrKey.clear();
      mUi.setQrStatus("二维码已超时, 点刷新");
      return;
    }
    mQrNextMs = now + 2000;
    std::string token;
    std::string userId;
    const int status = mKugou->loginQrCheck(mQrKey, token, userId);
    // -1 表示请求或解析失败，之前会被当成“等待扫码”一直挂着，
    // 看起来像登录没反应。连续失败就明确提示，不再装作在等。
    if (status < 0) {
      ++mQrFailCount;
      writeQrState("poll_fail", -1);
      if (mQrFailCount >= 3) {
        mUi.setQrStatus("登录服务无响应, 点刷新重试");
      }
      return;
    }
    mQrFailCount = 0;
    writeQrState("status", status);
    // 酷狗扫码状态：1 等待扫描，2 已扫描待确认，4 确认成功，0 过期。
    if (status == 4) {
      mQrKey.clear();
      mQrRefreshCount = 0;
      mUi.setQrStatus("登录成功");
      mUi.notify("登录成功", 3000);
      // 登录成功后自动收起登录页，回到音乐库。
      mUi.setAccountState(true, mKugou->userId());
      mUi.closeLogin();
    } else if (status == 0) {
      mQrKey.clear();
      // 过期自动换一张，但最多换三次，避免无限循环。
      if (mQrRefreshCount < 3) {
        ++mQrRefreshCount;
        mUi.setQrStatus("二维码已过期, 自动刷新");
        mUi.requestQrRefresh();
      } else {
        mUi.setQrStatus("二维码已过期, 点刷新");
      }
    } else if (status == 2) {
      mUi.setQrStatus("已扫码, 请在手机上确认");
    } else if (status == 1) {
      mUi.setQrStatus("等待扫码");
    }
  }

  // 主线程侧：只做两件事——按需唤起后台线程、取出后台准备好的结果。
  // 这里绝不能有网络调用，一次 12 秒阻塞就能让歌词、世界检测全部失真。
  void refreshAvatar() {
    // 头像只有概念版拿得到；其它源直接返回，避免把酷狗头像贴到网易云上。
    if (mUi.musicSource() != "kugoucon" || mKugou == nullptr ||
        !mKugou->loggedIn()) {
      return;
    }
    // 还没有结果时唤起后台；已有结果就直接消费。
    if (!mAvatarBusy.load()) {
      bool hasResult = false;
      {
        std::lock_guard<std::mutex> lock(mAvatarMutex);
        hasResult = mAvatarHasNick || mAvatarHasFile;
      }
      if (hasResult) {
        std::string nickname;
        std::string path;
        {
          std::lock_guard<std::mutex> lock(mAvatarMutex);
          if (mAvatarHasNick) {
            nickname = mAvatarReadyNick;
            mAvatarHasNick = false;
          }
          if (mAvatarHasFile) {
            path = mAvatarReadyPath;
            mAvatarHasFile = false;
          }
        }
        if (!nickname.empty()) {
          mUi.setAccountState(true, nickname);
        }
        if (!path.empty()) {
          // 解码在本机做，不涉及网络，耗时约几毫秒。
          std::vector<unsigned char> rgba;
          int width = 0;
          int height = 0;
          if (decodeCover(mJavaVm, path, rgba, width, height)) {
            // 比例 0.5 = 正圆。输出 192 再缩到 48 显示，边缘足够干净。
            auto frames =
                makeRoundedCoverFrames(rgba, width, height, 192, 1, 0.5f);
            if (!frames.empty()) {
              mUi.uploadAvatar(frames.front(), 192, 192);
            }
          } else {
            __android_log_print(ANDROID_LOG_WARN, kTag, "头像解码失败: %s",
                                path.c_str());
          }
        }
        return;
      }
      // 没结果就排一次后台任务，不等待。
      mAvatarWanted.store(true);
    }
  }

  // 后台线程：缓慢重试，绝不占用主循环。
  void avatarLoop() {
    long long nextTryMs = 0;
    while (!mAvatarStop.load()) {
      // 每 200ms 醒一次，够快也够省。
      std::this_thread::sleep_for(std::chrono::milliseconds(200));
      if (mAvatarStop.load()) {
        break;
      }
      if (!mAvatarWanted.exchange(false)) {
        continue;
      }
      const long long now =
          std::chrono::duration_cast<std::chrono::milliseconds>(
              std::chrono::steady_clock::now().time_since_epoch())
              .count();
      if (nextTryMs != 0 && now < nextTryMs) {
        // 还没到时间，放回去下次再试。
        mAvatarWanted.store(true);
        continue;
      }
      if (mUi.musicSource() != "kugoucon" || mKugou == nullptr ||
          !mKugou->loggedIn()) {
        nextTryMs = now + 5000;
        mAvatarWanted.store(true);
        continue;
      }
      mAvatarBusy.store(true);
      std::string nickname;
      std::string avatarUrl;
      const bool got = mKugou->fetchUserInfo(nickname, avatarUrl);
      std::string path;
      if (got && !avatarUrl.empty() && avatarUrl != mAvatarAppliedUrl) {
        const std::string candidate = mDataDir + "/avatar.jpg";
        if (mKugou->fetchAvatar(avatarUrl, candidate)) {
          mAvatarAppliedUrl = avatarUrl;
          path = candidate;
        }
      }
      mAvatarBusy.store(false);
      if (!got) {
        // 失败退避 30 秒，避免频繁打接口。
        nextTryMs = now + 30000;
        mAvatarWanted.store(true);
        __android_log_print(ANDROID_LOG_WARN, kTag,
                            "账号资料未取到, 30s 后重试");
        continue;
      }
      // 成功：10 分钟后再查一次，昵称改动能跟上。
      nextTryMs = now + 600000;
      {
        std::lock_guard<std::mutex> lock(mAvatarMutex);
        if (!nickname.empty()) {
          mAvatarReadyNick = nickname;
          mAvatarHasNick = true;
        }
        if (!path.empty()) {
          mAvatarReadyPath = path;
          mAvatarHasFile = true;
        }
      }
    }
  }

  // 歌词线程：慢一次只影响它自己，主循环始终稳定。
  // 失败按 3s / 8s / 20s 退避，最多 3 次；拿到非空歌词就不再试。
  // 换歌时目标 id 变了，计数清零重新开始。
  void lyricLoop() {
    long long nextTryMs = 0;
    int attempts = 0;
    std::string curId;
    while (!mLyricStop.load()) {
      std::this_thread::sleep_for(std::chrono::milliseconds(150));
      if (mLyricStop.load()) {
        break;
      }
      musicmod::Track target;
      bool hasTarget = false;
      {
        std::lock_guard<std::mutex> lock(mLyricMutex);
        if (!mLyricReqId.empty()) {
          target = mLyricReqTrack;
          hasTarget = true;
        }
      }
      if (!hasTarget) {
        attempts = 0;
        curId.clear();
        nextTryMs = 0;
        continue;
      }
      if (target.id != curId) {
        curId = target.id;
        attempts = 0;
        nextTryMs = 0;
      }
      if (attempts >= 3) {
        continue;
      }
      const long long now =
          std::chrono::duration_cast<std::chrono::milliseconds>(
              std::chrono::steady_clock::now().time_since_epoch())
              .count();
      if (nextTryMs != 0 && now < nextTryMs) {
        continue;
      }
      // 这里原来有一道 `if (mKugou == nullptr) continue;`：
      // 酷狗未初始化时整条歌词线程停摆，网易云永远取不到歌词。
      // Provider 由 providerFor(target.source) 决定，与 mKugou 无关。
      const int attemptNo = ++attempts;
      std::string text;
      {
        // 与封面线程共用一把网络锁：Provider 的成员不是线程安全的。
        std::lock_guard<std::mutex> netLock(mNetMutex);
        // 按条目自己的音源取歌词：跨源混排的队列里，
        // 用当前源去取会拿到同 id 的另一首歌的歌词。
        musicmod::IMusicProvider *lyricProv =
            mEngine ? mEngine->providerFor(target.source) : nullptr;
        if (lyricProv != nullptr) {
          text = lyricProv->lyric(target);
        }
      }
      if (!text.empty()) {
        {
          std::lock_guard<std::mutex> lock(mLyricMutex);
          // 目标已经被换掉就直接扔，不交付。
          if (mLyricReqId == target.id) {
            mLyricReadyId = target.id;
            mLyricReadyText = text;
            mLyricHasResult = true;
          }
        }
        attempts = 3;
        if (std::FILE *lf = std::fopen((mDataDir + "/lyric.log").c_str(), "a")) {
          std::fprintf(lf, "成功 id=%.32s 第%d次 字节=%zu\n", target.id.c_str(),
                       attemptNo, text.size());
          std::fclose(lf);
        }
        __android_log_print(ANDROID_LOG_INFO, kTag,
                            "歌词已获取 第%d次 %.16s", attemptNo,
                            target.id.c_str());
      } else {
        const long long backoffMs =
            (attemptNo == 1) ? 3000 : (attemptNo == 2 ? 8000 : 20000);
        nextTryMs = now + backoffMs;
        if (std::FILE *lf = std::fopen((mDataDir + "/lyric.log").c_str(), "a")) {
          std::fprintf(lf, "为空 id=%.32s title=%s audioId=%.32s 第%d次\n",
                       target.id.c_str(), target.title.c_str(),
                       target.audioId.c_str(), attemptNo);
          std::fclose(lf);
        }
        __android_log_print(ANDROID_LOG_WARN, kTag,
                            "歌词为空 第%d次 %.16s 下次重试 %lldms后", attemptNo,
                            target.id.c_str(), backoffMs);
      }
    }
  }

  // 缓存文件能不能直接复用。只看大小不够：HTML 错误页也可能上千字节。
  // 必须验文件头，否则坏缓存会被永久复用，封面再也不换。
  static bool coverFileUsable(const std::string &path) {
    std::ifstream in(path, std::ios::binary);
    if (!in) {
      return false;
    }
    unsigned char head[12] = {0};
    in.read(reinterpret_cast<char *>(head), static_cast<std::streamsize>(sizeof(head)));
    if (in.gcount() < static_cast<std::streamsize>(sizeof(head))) {
      return false;
    }
    if (head[0] == 0xFF && head[1] == 0xD8 && head[2] == 0xFF) {
      return true;
    }
    if (head[0] == 0x89 && head[1] == 'P' && head[2] == 'N' && head[3] == 'G') {
      return true;
    }
    if (head[0] == 'G' && head[1] == 'I' && head[2] == 'F') {
      return true;
    }
    if (head[0] == 'R' && head[1] == 'I' && head[2] == 'F' && head[3] == 'F' &&
        head[8] == 'W' && head[9] == 'E' && head[10] == 'B' && head[11] == 'P') {
      return true;
    }
    return false;
  }

  // 封面线程：只负责下载文件，不碰 UI。
  // 失败按 2s / 5s / 12s 退避，最多 3 次；成功即止。
  // 换歌时目标变了，计数清零重新开始。
  void favIdsLoop() {
    while (!mFavIdsStop.load()) {
      if (mFavIdsRequest.exchange(0) == 0) {
        std::this_thread::sleep_for(std::chrono::milliseconds(150));
        continue;
      }
      // 只有概念版的收藏集合走这里。其它源若也跑，会把界面上的
      // 心形状态覆盖成酷狗的结果（网易云源下表现为「乱收藏」）。
      if (mUi.musicSource() != "kugoucon" || mKugou == nullptr ||
          !mKugou->loggedIn()) {
        continue;
      }
      std::set<std::string> ids;
      bool ok = false;
      {
        // 与歌词、封面线程共用同一把网络锁，串行打服务库。
        std::lock_guard<std::mutex> netLock(mNetMutex);
        ok = mKugou->fetchFavoriteHashes(ids);
      }
      if (!ok || ids.empty()) {
        // 失败保留旧集合：清空会让整列心形突然全变空心，更容易误导。
        __android_log_print(ANDROID_LOG_WARN, kTag,
                            "收藏集合刷新失败，保留旧集合");
        continue;
      }
      mUi.setFavoriteIds(ids);
      __android_log_print(ANDROID_LOG_INFO, kTag, "收藏集合刷新: %zu 首",
                          ids.size());
    }
  }

  void coverLoop() {
    std::string curId;
    int attempts = 0;
    long long nextTryMs = 0;
    while (!mCoverStop.load()) {
      std::this_thread::sleep_for(std::chrono::milliseconds(150));
      if (mCoverStop.load()) {
        break;
      }
      musicmod::Track target;
      std::string path;
      bool hasTarget = false;
      {
        std::lock_guard<std::mutex> lock(mCoverMutex);
        if (!mCoverReqId.empty()) {
          target = mCoverReqTrack;
          path = mCoverReqPath;
          hasTarget = true;
        }
      }
      if (!hasTarget) {
        curId.clear();
        attempts = 0;
        nextTryMs = 0;
        continue;
      }
      if (target.id != curId) {
        curId = target.id;
        attempts = 0;
        nextTryMs = 0;
      }
      if (attempts >= 3) {
        continue;
      }
      // 本地已经有【有效图片】才复用。只判断大小会把 HTML 错误页当成封面。
      {
        if (coverFileUsable(path)) {
          {
            std::lock_guard<std::mutex> lock(mCoverMutex);
            if (mCoverReqId == target.id) {
              mCoverDoneId = target.id;
              mCoverDonePath = path;
            }
          }
          attempts = 3;
          mUi.coverLog("线程: 复用本地缓存 %.16s", target.id.c_str());
          __android_log_print(ANDROID_LOG_INFO, kTag, "封面复用本地缓存 %.16s",
                              target.id.c_str());
          continue;
        }
      }
      const long long now =
          std::chrono::duration_cast<std::chrono::milliseconds>(
              std::chrono::steady_clock::now().time_since_epoch())
              .count();
      if (nextTryMs != 0 && now < nextTryMs) {
        continue;
      }
      // 同上：封面线程不该依赖酷狗是否初始化。
      // 原来这道判断会让网易云的封面永远下不下来。
      const int attemptNo = ++attempts;
      bool ok = false;
      {
        std::lock_guard<std::mutex> netLock(mNetMutex);
        musicmod::IMusicProvider *coverProv =
            mEngine ? mEngine->providerFor(target.source) : nullptr;
        if (coverProv != nullptr) {
          ok = coverProv->fetchCover(target, path);
        }
      }
      if (ok) {
        {
          std::lock_guard<std::mutex> lock(mCoverMutex);
          // 目标已被换掉就丢弃，不交付。
          if (mCoverReqId == target.id) {
            mCoverDoneId = target.id;
            mCoverDonePath = path;
          }
        }
        attempts = 3;
        mUi.coverLog("线程: 下载成功 第%d次 %.16s", attemptNo,
                     target.id.c_str());
        __android_log_print(ANDROID_LOG_INFO, kTag, "封面已下载 第%d次 %.16s",
                            attemptNo, target.id.c_str());
      } else {
        const long long backoffMs =
            (attemptNo == 1) ? 2000 : (attemptNo == 2 ? 5000 : 12000);
        nextTryMs = now + backoffMs;
        mUi.coverLog("线程: 下载失败 第%d次 %.16s 退避%lldms", attemptNo,
                     target.id.c_str(), backoffMs);
        __android_log_print(ANDROID_LOG_WARN, kTag,
                            "封面下载失败 第%d次 %.16s 下次重试 %lldms后",
                            attemptNo, target.id.c_str(), backoffMs);
      }
    }
  }

  void refreshCover() {
    if (!mEngine) {
      return;
    }
    // 第一步：把封面线程下载好的图贴上去。
    // decode 和上传都要碰 JNI / 游戏线程，只能在这里做。
    std::string doneId;
    std::string donePath;
    {
      std::lock_guard<std::mutex> lock(mCoverMutex);
      if (!mCoverDoneId.empty()) {
        doneId = mCoverDoneId;
        donePath = mCoverDonePath;
        mCoverDoneId.clear();
        mCoverDonePath.clear();
      }
    }
    if (!doneId.empty()) {
      const musicmod::Track *nowTrack = mEngine->currentTrack();
      mUi.coverLog("落地: doneId=%.16s 当前=%.16s %s", doneId.c_str(),
                   nowTrack != nullptr ? nowTrack->id.c_str() : "(空)",
                   (nowTrack != nullptr && nowTrack->id == doneId) ? "匹配"
                                                                   : "不匹配");
      if (nowTrack != nullptr && nowTrack->id == doneId) {
        std::vector<unsigned char> rgba;
        int width = 0;
        int height = 0;
        if (decodeCover(mJavaVm, donePath, rgba, width, height)) {
          auto frames = makeRoundedCoverFrames(rgba, width, height, 256, 1);
          __android_log_print(ANDROID_LOG_INFO, kTag, "封面上传 帧=%zu 源=%dx%d",
                              frames.size(), width, height);
          if (!mUi.uploadCoverFrames(frames, 256, 256)) {
            mUi.coverLog("落地: 上传返回失败 %.16s", doneId.c_str());
          }
        } else {
          mUi.coverLog("落地: 解码失败, 删缓存 %.16s", doneId.c_str());
          __android_log_print(ANDROID_LOG_WARN, kTag,
                              "封面解码失败, 保留旧图: %s", donePath.c_str());
          // 文件坏了立刻删掉。留着的话下次切回来又会被当成可用缓存，
          // 于是这首歌的封面永远不换 —— 就是这个 bug 最隐蔽的一环。
          std::remove(donePath.c_str());
        }
      } else {
        __android_log_print(ANDROID_LOG_INFO, kTag,
                            "封面丢弃(期间切歌): %.16s -> %.16s", doneId.c_str(),
                            nowTrack != nullptr
                                ? nowTrack->id.substr(0, 16).c_str()
                                : "(空)");
      }
    }

    // 第二步：检测换歌，给封面线程下发下载任务。
    const musicmod::Track *track = mEngine->currentTrack();
    if (track == nullptr) {
      if (!mLastCoverKey.empty()) {
        mLastCoverKey.clear();
        mUi.clearCover();
      }
      return;
    }
    if (track->id == mLastCoverKey) {
      return;
    }
    mLastCoverKey = track->id;
    mUi.coverLog("换歌: %.16s 本地图=%d", track->id.c_str(),
                 track->coverPath.empty() ? 0 : 1);
    __android_log_print(ANDROID_LOG_INFO, kTag, "封面切换 id=%.40s 有本地图=%d",
                        track->id.c_str(), track->coverPath.empty() ? 0 : 1);
    // coverPath 有两种含义：
    //   1) 本地图片路径（酷狗概念版返回的是落盘后的缓存路径）
    //   2) 远程图片地址（网易云返回的是 http://p*.music.126.net/....jpg）
    // 原来一律当本地文件解码：网易云那边 open 一个 http 地址必然失败，
    // 失败后又 clearCover() 并 return，永远走不到下面的下载分支 ——
    // 这就是「网易云怎么弄都没封面」的真正原因。
    const bool remotePic = (track->coverPath.rfind("http://", 0) == 0 ||
                            track->coverPath.rfind("https://", 0) == 0);
    if (!track->coverPath.empty() && !remotePic) {
      // 曲目自带本地图：直接解码上传，不联网。
      std::vector<unsigned char> rgba;
      int width = 0;
      int height = 0;
      if (decodeCover(mJavaVm, track->coverPath, rgba, width, height)) {
        auto frames = makeRoundedCoverFrames(rgba, width, height, 256, 1);
        mUi.uploadCoverFrames(frames, 256, 256);
      } else {
        __android_log_print(ANDROID_LOG_WARN, kTag,
                            "封面解码失败, 清掉旧图避免串图: %s",
                            track->coverPath.c_str());
        // 原来这里是「保留旧图」，结果上一首的封面继续显示，
        // 看起来就是「这首歌唱的是别人的封面」。
        // 解码失败就该清掉：宁可显示占位图，也不能串到别的歌。
        mUi.coverLog("解码失败清图: %.16s", track->id.c_str());
        mUi.clearCover();
      }
      return;
    }
    // 交给封面线程下载。主循环绝不能再碰这个网络请求。
    {
      std::lock_guard<std::mutex> lock(mCoverMutex);
      // 缓存名带源前缀：不同平台的 id 都是短数字，撞车就会串图
      // （表现为「这首歌在放，封面还是上一首的」）。
      // source 为空时保持旧命名，不动玩家已有的缓存。
      const std::string coverName =
          track->id.empty() ? std::string("unknown") : track->id;
      if (track->source.empty()) {
        mCoverReqPath = mDataDir + "/cover_" + coverName + ".jpg";
      } else {
        mCoverReqPath =
            mDataDir + "/cover_" + track->source + "_" + coverName + ".jpg";
      }
      mCoverReqTrack = *track;
      mCoverReqId = track->id;
    }
  }

  static bool isGameLibraryMapped() {
    // dlopen 成功会持有引用计数，必须成对 dlclose。
    void *handle = dlopen("libminecraftpe.so", RTLD_NOW | RTLD_NOLOAD);
    if (handle == nullptr) {
      return false;
    }
    dlclose(handle);
    return true;
  }

  JavaVM *mJavaVm{};
  std::string mDataDir;
  std::string mModDirName;
  // 模组目录之外的镜像目录，用于防更新覆盖。
  std::string mBackupDir;
  // 上一次同步给引擎的音量，避免每拍重复设置。
  float mLastAppliedVolume{-1.0f};
  // 保存后同步镜像，防止更新覆盖丢数据。
  std::function<void()> mMirrorOut;
  std::string mLastCoverKey;
  // 封面线程状态。下载在后台做，主循环只负责解码和上传。
  std::thread mCoverWorker;
  std::atomic<bool> mCoverStop{false};
  std::mutex mCoverMutex;
  musicmod::Track mCoverReqTrack;  // 要下封面的曲目副本
  std::string mCoverReqPath;       // 下载到哪个本地文件
  std::string mCoverReqId;         // 对应曲目 id
  std::string mCoverDoneId;        // 下载完成的曲目 id
  std::string mCoverDonePath;      // 完成后的本地文件
  // 歌词线程和封面线程都要打服务库，串行化避免并发写 KugouProvider。
  std::mutex mNetMutex;
  // 收藏集合刷新线程：只拉「我喜欢」的 hash 集合，供界面判断心形状态。
  // 绝不修改列表与播放队列——v62 那次把预取塞进列表流程，直接
  // 把浏览列表和播放队列换成了收藏，玩家看到「歌单全乱」。
  std::thread mFavIdsWorker;
  std::atomic<bool> mFavIdsStop{false};
  std::atomic<int> mFavIdsRequest{0};
  // 触发节流：记住上次发请求时的列表特征。
  std::string mFavIdsLastHead;
  std::size_t mFavIdsLastCount{0};
  long long mFavIdsLastSentMs{0};
  // 头像拉取全部在后台线程做。
  // 原因：httpGet 是阻塞 socket，超时 12 秒。v39 把它放在主循环里同步调用，
  // 一次失败就让主循环停摆十几秒——歌词行号不推进、世界检测失准、
  // 退出世界不暂停，全都由此而来。主线程碰网络是根因，必须搬走。
  std::thread mAvatarWorker;
  std::atomic<bool> mAvatarStop{false};
  std::atomic<bool> mAvatarBusy{false};
  std::atomic<bool> mAvatarWanted{false};
  // 后台线程写、主线程读，用互斥锁保护。
  std::mutex mAvatarMutex;
  std::string mAvatarReadyNick;
  std::string mAvatarReadyPath;
  bool mAvatarHasNick{false};
  bool mAvatarHasFile{false};
  // 上次已经处理过的地址，避免同一张图反复解码上传。
  std::string mAvatarAppliedUrl;
  std::string mLastLyricId;
  // 歌词重试状态。
  // 原来只有「id 变了才拉一次，拉失败也记成已拉过」，
  // 于是网络抖一下、或者接口偶发返回空，那首歌就永久显示「暂无歌词」，
  // 而实际上它有歌词 —— 这就是「绝对是歌词问题」的那个现象。
  // 现在：失败后按 3s / 8s / 20s 退避重试，最多 3 次；
  // 成功（拿到非空歌词）后不再重试。
  // 歌词线程状态。歌词的网络请求一律在这个线程里做，主循环只交换数据。
  // 复用头像线程的模式：stop 标志 + 互斥保护的交接区。
  std::thread mLyricWorker;
  std::atomic<bool> mLyricStop{false};
  std::mutex mLyricMutex;
  musicmod::Track mLyricReqTrack;   // 当前要拉的曲目副本
  std::string mLyricReqId;          // 对应曲目 id，换歌就改它
  std::string mLyricReadyId;        // 线程拉回来的曲目 id
  std::string mLyricReadyText;      // 线程拉回来的歌词正文
  bool mLyricHasResult{false};
  // 扫码登录状态：当前二维码 key 与下次轮询时间。
  std::string mQrKey;
  long long mQrNextMs{0};
  // 二维码会话开始时间与自动刷新次数，用来限制轮询时长，避免长时间占用。
  long long mQrStartMs{0};
  int mQrRefreshCount{0};
  int mQrFailCount{0};
  // 上一次真正生成二维码的时间，用来挡住重复的刷新请求。
  long long mQrLastStartMs{0};
  std::unique_ptr<musicmod::PlaylistProvider> mProvider;
  std::unique_ptr<musicmod::KugouProvider> mKugou;
  // 酷狗音乐（web 源）：与上面的概念版完全独立，不加载任何 so。
  std::unique_ptr<musicmod::KugouWebProvider> mKugouWeb;
  // 本地音乐源：扫玩家指定的目录。
  std::unique_ptr<musicmod::LocalProvider> mLocal;
  // QQ 音乐源。未登录可拉榜单/歌词/封面；播放需要 QQ 登录。
  std::unique_ptr<musicmod::QqProvider> mQq;
  std::unique_ptr<musicmod::NeteaseProvider> mNetease;
  // 网易云扫码轮询节流（毫秒时间戳，0 表示立即轮询一次）
  long long mNeteasePollAt{0};
  // QQ 登录网页的 cookie 轮询节流（毫秒时间戳）
  long long mQqWebPollAt{0};
  // 点了登录、等网页挂起来的时刻（毫秒，steady_clock）。0 = 没在等。
  long long mQqLoginOpenAt{0};
  // 启动恢复歌源只做一次（等 loadState 完成后）。
  bool mBootSourceApplied{false};
  // 酷狗登录态异步补齐只做一次。
  bool mKugouLoginSynced{false};
  // QQ 登录轮询时间戳
  long long mQqPollAt{0};
  // 换票据成功后只落盘一次
  bool mQqSaved{false};
  // 上一次自动刷新网易云二维码的时间，用于 30 秒限频。
  long long mNeteaseQrAt{0};
  // 酷狗音乐待加载的榜单 id（0 表示没有请求）。
  // -1 = 没有请求；0 = 推荐；>0 = 榜单 id。
  std::atomic<int> mKugouRankPending{-1};
  std::atomic<bool> mNeteaseRankPending{false};
  std::atomic<bool> mNeteaseDailyPending{false};
  std::atomic<bool> mNeteaseRadioPending{false};
  // 上次查过权限的曲目 id：只在切歌时查一次，不每拍加锁。
  std::string mAccessSyncId;
  // 网易云登录自检只跑一次：避免每拍发请求。
  bool mNeteaseChecked{false};
  std::unique_ptr<musicmod::AudioEngine> mEngine;
  musicmod::HudUi mUi;
  musicmod::RenderHook mRenderHook;

  std::atomic<bool> mRunning{false};
  std::mutex mExitMutex;
  std::mutex mLoginMutex;
  int mLoginAction{0};
  std::condition_variable mExitCv;
  std::thread mWorker;
  std::mutex mSearchMutex;
  std::string mSearchKeyword;
  std::string mLastKeyword;
  int mSearchTarget{0};
  std::vector<musicmod::Track> mSearchList;
  std::vector<musicmod::Track> mRecommendList;
  std::vector<musicmod::Track> mFavoriteList;
  // 收藏内容变过，下次进收藏页要硬刷。
  bool mFavListDirty{false};
  // 推荐三个子页各自缓存，避免切页时互相覆盖。
  // 索引：0 红心，1 探索，2 小众。
  std::vector<musicmod::Track> mRecCache[3];
  std::string mReportedId;
  musicmod::Track mReportedTrack;
  long long mReportStartedMs{0};
  bool mSearchPending{false};
  std::atomic<bool> mFavoritesPending{false};
};

MusicMod &sharedMod() {
  static MusicMod mod;
  return mod;
}

} // namespace

PL_REGISTER_MOD(MusicMod, sharedMod())