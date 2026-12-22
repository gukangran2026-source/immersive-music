#include "WebUi.hpp"

#include "JavaBridge.hpp"

#include <android/log.h>
#include <unistd.h>

#include <atomic>
#include <cstdio>
#include <cstring>
#include <mutex>
#include <string>
#include <vector>

// 用 WebView 承载 UI，挂成一个系统窗口。
//
// 三次尝试的教训，都记在这里，免得以后重走：
//
//   1. addContentView：View 确实加上了（无异常），但屏幕上什么都没有。
//      原因是 Minecraft 的画面走 SurfaceView——它有自己的 Surface，
//      Z 序高于同一窗口里的普通 View，加进去的东西被整个盖住。
//
//   2. PopupWindow：层级够高，但需要有效的窗口 token。
//      而模组初始化发生在 Activity.onCreate 期间，decorView 还没 attach，
//      showAtLocation 直接抛 BadTokenException（token null is not valid）。
//      等 1.5 秒也没等到，说明游戏窗口 attach 得比这更晚。
//      而纯 JNI 造不出 Java 的 Runnable，没法把任务推迟到"稍后的主线程"。
//
//   3. TYPE_APPLICATION_OVERLAY 系统窗口：不需要 token，只要悬浮窗权限。
//      权限已用 root 授予（appops set org.levimc.launcher SYSTEM_ALERT_WINDOW allow）。
//      WindowManager.addView 本身仍须在主线程调用——初始化恰好就在主线程。
//
// 线程约束：ViewRootImpl.checkThread() 会比对创建时的线程，
// 所以必须主线程。主线程 TID 恒等于 PID，用它判断。

namespace musicmod {
namespace webui {
namespace {

constexpr const char *kTag = "MusicMod";

// Android 常量
constexpr int kMatchParent = -1;
// Gravity.BOTTOM(80) | Gravity.CENTER_HORIZONTAL(1)
// 宽度不再是 MATCH_PARENT，必须显式水平居中，否则窗口会贴左。
constexpr int kGravityBottomCenter = 81;
constexpr int kTypeApplicationOverlay = 2038; // API 26+
constexpr int kFormatTranslucent = -3;        // PixelFormat.TRANSLUCENT
constexpr int kFlagNotFocusable = 8;          // FLAG_NOT_FOCUSABLE
constexpr int kFlagNotTouchModal = 32;        // FLAG_NOT_TOUCH_MODAL
// 关键：这个窗口永远不接收触摸事件，一切触摸直接穿到下面的游戏窗口。
// 有了它，窗口尺寸多大都不影响游戏操作，可以放心铺满全屏。
// 代价是 WebView 内部也收不到触摸（:active、滚动、输入都失效），
// 所以交互必须由 C++ 侧的 HudUi 触摸层处理。
constexpr int kFlagNotTouchable = 16;         // FLAG_NOT_TOUCHABLE

// 两把独立的锁：logLine 会在持状态锁的代码里被调用，
// 共用一把 std::mutex（不可重入）会直接死锁、主线程卡死。
std::mutex gStateMutex;
std::mutex gLogMutex;
std::FILE *gLog = nullptr;

jobject gActivity = nullptr; // global ref
jobject gWebView = nullptr;  // global ref
jobject gWindowManager = nullptr;
jobject gLayoutParams = nullptr;
bool gInstalled = false;
JavaVM *gVm = nullptr;   // 供工作线程跨线程调用 WebView

void logLine(const std::string &text) {
  __android_log_print(ANDROID_LOG_INFO, kTag, "%s", text.c_str());
  std::lock_guard<std::mutex> lock(gLogMutex);
  if (gLog != nullptr) {
    std::fputs(text.c_str(), gLog);
    std::fputc('\n', gLog);
    std::fflush(gLog);
  }
}

// 清掉挂起异常并记录类名与 message。
// 异常不清，后续所有 JNI 调用都会静默失败——之前踩过这个坑。
bool takeException(JNIEnv *env, const char *where) {
  if (!env->ExceptionCheck()) {
    return false;
  }
  jthrowable ex = env->ExceptionOccurred();
  env->ExceptionClear();
  std::string desc = "<no-object>";
  if (ex != nullptr) {
    desc = describeObject(env, ex);
    jclass exClass = env->GetObjectClass(ex);
    if (exClass != nullptr) {
      jmethodID getMessage =
          env->GetMethodID(exClass, "getMessage", "()Ljava/lang/String;");
      if (getMessage != nullptr) {
        auto msg = static_cast<jstring>(env->CallObjectMethod(ex, getMessage));
        if (msg != nullptr) {
          const char *chars = env->GetStringUTFChars(msg, nullptr);
          if (chars != nullptr) {
            desc += ": ";
            desc += chars;
            env->ReleaseStringUTFChars(msg, chars);
          }
          env->DeleteLocalRef(msg);
        }
      }
      if (env->ExceptionCheck()) {
        env->ExceptionClear();
      }
      env->DeleteLocalRef(exClass);
    }
    env->DeleteLocalRef(ex);
  }
  logLine(std::string("JNI 异常 @") + where + " → " + desc);
  return true;
}

void deleteLocal(JNIEnv *env, jobject obj) {
  if (obj != nullptr) {
    env->DeleteLocalRef(obj);
  }
}

// 解除 WebView 的「创建线程」绑定。
//
// checkThread() 的逻辑是：mWebViewThread 非空且当前线程不是它 → 抛异常。
// 字段置空后这个检查就被跳过，于是任何线程都能调 evaluateJavascript。
//
// 不能直接按名字取：不同 ROM / WebView 版本里这个字段可能改名或挪位置。
// 实测在本机上取 "mWebViewThread" 返回 null（字段不存在）。
// 所以改成枚举：把类和所有父类里、类型为 java.lang.Thread 的字段全部置空。
// 命中的字段名都记进日志，方便以后核对。
int unbindWebViewThread(JNIEnv *env, jobject webView) {
  if (env == nullptr || webView == nullptr) {
    return 0;
  }
  jclass classCls = env->FindClass("java/lang/Class");
  if (classCls == nullptr || takeException(env, "FindClass Class")) {
    return 0;
  }
  jmethodID getDeclaredFields = env->GetMethodID(
      classCls, "getDeclaredFields", "()[Ljava/lang/reflect/Field;");
  jmethodID getSuperclass =
      env->GetMethodID(classCls, "getSuperclass", "()Ljava/lang/Class;");
  jmethodID getName = env->GetMethodID(classCls, "getName", "()Ljava/lang/String;");
  if (getDeclaredFields == nullptr || getSuperclass == nullptr || getName == nullptr) {
    takeException(env, "Class 反射方法");
    deleteLocal(env, classCls);
    return 0;
  }

  jclass fieldCls = env->FindClass("java/lang/reflect/Field");
  if (fieldCls == nullptr || takeException(env, "FindClass Field")) {
    deleteLocal(env, classCls);
    return 0;
  }
  jmethodID fieldGetName = env->GetMethodID(fieldCls, "getName", "()Ljava/lang/String;");
  jmethodID fieldGetType =
      env->GetMethodID(fieldCls, "getType", "()Ljava/lang/Class;");
  if (fieldGetName == nullptr || fieldGetType == nullptr) {
    takeException(env, "Field 反射方法");
    deleteLocal(env, fieldCls);
    deleteLocal(env, classCls);
    return 0;
  }

  int cleared = 0;
  jclass cur = env->GetObjectClass(webView);
  // 最多向上走 6 层，避免异常链路导致的死循环。
  for (int depth = 0; depth < 6 && cur != nullptr; depth++) {
    jobjectArray fields =
        static_cast<jobjectArray>(env->CallObjectMethod(cur, getDeclaredFields));
    if (takeException(env, "getDeclaredFields")) {
      fields = nullptr;
    }
    if (fields != nullptr) {
      const jsize n = env->GetArrayLength(fields);
      for (jsize i = 0; i < n; i++) {
        jobject field = env->GetObjectArrayElement(fields, i);
        if (field == nullptr) {
          continue;
        }
        auto fname = static_cast<jstring>(
            env->CallObjectMethod(field, fieldGetName));
        auto ftype = static_cast<jclass>(
            env->CallObjectMethod(field, fieldGetType));
        if (fname != nullptr && ftype != nullptr && !env->ExceptionCheck()) {
          auto typeName = static_cast<jstring>(
              env->CallObjectMethod(ftype, getName));
          if (typeName != nullptr) {
            const char *tn = env->GetStringUTFChars(typeName, nullptr);
            const bool isThread =
                (tn != nullptr) && (std::strcmp(tn, "java.lang.Thread") == 0);
            if (tn != nullptr) {
              env->ReleaseStringUTFChars(typeName, tn);
            }
            if (isThread) {
              const char *fn = env->GetStringUTFChars(fname, nullptr);
              if (fn != nullptr) {
                jfieldID fid = env->GetFieldID(cur, fn, "Ljava/lang/Thread;");
                if (fid != nullptr) {
                  env->SetObjectField(webView, fid, nullptr);
                  cleared++;
                  logLine(std::string("已清空 WebView 线程字段: ") + fn);
                } else {
                  env->ExceptionClear();
                }
                env->ReleaseStringUTFChars(fname, fn);
              }
            }
            deleteLocal(env, typeName);
          }
        }
        if (env->ExceptionCheck()) {
          env->ExceptionClear();
        }
        deleteLocal(env, fname);
        deleteLocal(env, ftype);
        deleteLocal(env, field);
      }
      deleteLocal(env, fields);
    }
    jclass super = static_cast<jclass>(env->CallObjectMethod(cur, getSuperclass));
    if (env->ExceptionCheck()) {
      env->ExceptionClear();
      super = nullptr;
    }
    deleteLocal(env, cur);
    cur = super;
  }

  deleteLocal(env, fieldCls);
  deleteLocal(env, classCls);
  return cleared;
}

} // namespace

bool install(JNIEnv *env, jobject activity, const std::string &html, float heightRatio,
             const std::string &logPath) {
  if (env == nullptr || activity == nullptr) {
    return false;
  }
  std::lock_guard<std::mutex> lock(gStateMutex);
  if (gInstalled) {
    return true;
  }
  if (gLog == nullptr) {
    gLog = std::fopen(logPath.c_str(), "w");
  }
  logLine("=== WebView UI 挂载（系统窗口）===");

  // View 只能在主线程创建与添加。主线程 TID 恒等于 PID。
  {
    const bool onMain = (::gettid() == ::getpid());
    char buf[96];
    std::snprintf(buf, sizeof(buf), "线程: tid=%d pid=%d %s", static_cast<int>(::gettid()),
                  static_cast<int>(::getpid()), onMain ? "主线程" : "非主线程");
    logLine(buf);
    if (!onMain) {
      logLine("非主线程不能建 View，本次跳过（不创建任何对象）");
      return false;
    }
  }

  // 只挂主界面。加载页会随启动流程销毁，而且 WebView 首次初始化很重。
  {
    const std::string actName = describeObject(env, activity);
    logLine("Activity 类型: " + actName);
    if (actName.find("MinecraftActivity") == std::string::npos ||
        actName.find("Loading") != std::string::npos) {
      logLine("不是主界面，跳过挂载");
      return false;
    }
  }

  // 1) 屏幕尺寸
  int screenW = 1080;
  int screenH = 2320;
  {
    jclass resourcesClass = env->FindClass("android/content/res/Resources");
    if (resourcesClass != nullptr && !takeException(env, "FindClass Resources")) {
      jmethodID getSystem = env->GetStaticMethodID(
          resourcesClass, "getSystem", "()Landroid/content/res/Resources;");
      if (getSystem != nullptr) {
        jobject res = env->CallStaticObjectMethod(resourcesClass, getSystem);
        if (res != nullptr) {
          jmethodID getMetrics = env->GetMethodID(
              resourcesClass, "getDisplayMetrics", "()Landroid/util/DisplayMetrics;");
          if (getMetrics != nullptr) {
            jobject metrics = env->CallObjectMethod(res, getMetrics);
            if (metrics != nullptr) {
              jclass metricsClass = env->FindClass("android/util/DisplayMetrics");
              if (metricsClass != nullptr) {
                jfieldID wf = env->GetFieldID(metricsClass, "widthPixels", "I");
                jfieldID hf = env->GetFieldID(metricsClass, "heightPixels", "I");
                if (wf != nullptr && hf != nullptr) {
                  jint w = env->GetIntField(metrics, wf);
                  jint h = env->GetIntField(metrics, hf);
                  if (w > 0 && h > 0) {
                    screenW = w;
                    screenH = h;
                  }
                }
                deleteLocal(env, metricsClass);
              }
              deleteLocal(env, metrics);
            }
          }
          deleteLocal(env, res);
        }
      }
      deleteLocal(env, resourcesClass);
    }
  }
  logLine("屏幕: " + std::to_string(screenW) + "x" + std::to_string(screenH));

  // 2) WebView
  jclass webViewClass = env->FindClass("android/webkit/WebView");
  if (webViewClass == nullptr || takeException(env, "FindClass WebView")) {
    logLine("找不到 WebView 类，中止");
    return false;
  }
  jmethodID ctor = env->GetMethodID(webViewClass, "<init>", "(Landroid/content/Context;)V");
  if (ctor == nullptr || takeException(env, "WebView ctor id")) {
    logLine("拿不到 WebView 构造器，中止");
    deleteLocal(env, webViewClass);
    return false;
  }
  jobject webView = env->NewObject(webViewClass, ctor, activity);
  if (webView == nullptr || takeException(env, "new WebView")) {
    logLine("WebView 创建失败，中止");
    deleteLocal(env, webViewClass);
    return false;
  }
  logLine("WebView 已创建");

  // 解除 WebView 的线程绑定。checkThread() 只在 mWebViewThread 非空时校验，
  // 置空后任意线程都能调 evaluateJavascript / getUrl。
  // 我们的推送发生在工作线程，不是主线程，不这么做就永远调不动。
  {
    const int cleared = unbindWebViewThread(env, webView);
    if (cleared > 0) {
      logLine("已解除 WebView 线程绑定，清空 " + std::to_string(cleared) + " 个字段");
    } else {
      logLine("WebView 里没有 Thread 类型字段，跨线程调用不可用");
    }
  }

  // 透明背景
  jmethodID setBackgroundColor =
      env->GetMethodID(webViewClass, "setBackgroundColor", "(I)V");
  if (setBackgroundColor != nullptr) {
    env->CallVoidMethod(webView, setBackgroundColor, static_cast<jint>(0));
    takeException(env, "setBackgroundColor");
  }

  // 允许 JS
  jmethodID getSettings =
      env->GetMethodID(webViewClass, "getSettings", "()Landroid/webkit/WebSettings;");
  if (getSettings != nullptr) {
    jobject settings = env->CallObjectMethod(webView, getSettings);
    if (settings != nullptr) {
      jclass settingsClass = env->FindClass("android/webkit/WebSettings");
      if (settingsClass != nullptr) {
        jmethodID setJs = env->GetMethodID(settingsClass, "setJavaScriptEnabled", "(Z)V");
        if (setJs != nullptr) {
          env->CallVoidMethod(settings, setJs, static_cast<jboolean>(1));
          takeException(env, "setJavaScriptEnabled");
        }
        deleteLocal(env, settingsClass);
      }
      deleteLocal(env, settings);
    }
  }

  // 3) WindowManager + LayoutParams(TYPE_APPLICATION_OVERLAY)
  //
  // 尺寸直接决定「面板之外的触摸还能不能到游戏」。
  // 系统窗口是实心的矩形：窗口覆盖到哪，哪一块的触摸就被 WebView 吃掉，
  // 视觉透明不等于触摸穿透。之前用 MATCH_PARENT + 95% 高度，
  // 等于整块屏幕都被这个窗口占着，游戏里什么都点不了。
  //
  // 现在：
  //   宽度 = 屏幕 79%（对应面板 max-width 660 CSS px，两侧本来就是空的）
  //   高度 = 由调用方给的比例决定（full 形态约 197 CSS px）
  // 这样左右各留出一条、上方留出一块，游戏按键可以正常点。
  // 窗口铺满全屏。因为挂了 FLAG_NOT_TOUCHABLE，覆盖面积已经不影响游戏操作，
  // 而铺满之后 HTML 视口就等于整块屏幕，面板坐标可以直接对应，
  // 不用再算「窗口在屏幕上的偏移」这一层。
  int widthPx = kMatchParent;
  int heightPx = kMatchParent;
  (void)heightRatio; // 参数保留：以后若要回退成受限小窗口，开关还在

  jobject wm = nullptr;
  {
    jclass contextClass = env->FindClass("android/content/Context");
    if (contextClass != nullptr) {
      jmethodID getService = env->GetMethodID(
          contextClass, "getSystemService", "(Ljava/lang/String;)Ljava/lang/Object;");
      if (getService != nullptr) {
        jstring name = env->NewStringUTF("window");
        wm = env->CallObjectMethod(activity, getService, name);
        takeException(env, "getSystemService");
        deleteLocal(env, name);
      }
      deleteLocal(env, contextClass);
    }
  }
  if (wm == nullptr) {
    logLine("拿不到 WindowManager，中止");
    deleteLocal(env, webView);
    deleteLocal(env, webViewClass);
    return false;
  }
  logLine("WindowManager 已取得");

  jobject lp = nullptr;
  {
    jclass lpClass = env->FindClass("android/view/WindowManager$LayoutParams");
    if (lpClass == nullptr || takeException(env, "FindClass LayoutParams")) {
      logLine("找不到 WindowManager.LayoutParams，中止");
      deleteLocal(env, wm);
      deleteLocal(env, webView);
      deleteLocal(env, webViewClass);
      return false;
    }
    // WindowManager.LayoutParams 只有 5 参构造 (w,h,type,flags,format)，
  // gravity 是独立字段，必须事后 SetIntField。
    jmethodID lpCtor = env->GetMethodID(lpClass, "<init>", "(IIIII)V");
    if (lpCtor == nullptr || takeException(env, "LayoutParams ctor id")) {
      logLine("拿不到 LayoutParams 构造器(5参)，中止");
      deleteLocal(env, lpClass);
      deleteLocal(env, wm);
      deleteLocal(env, webView);
      deleteLocal(env, webViewClass);
      return false;
    }
    lp = env->NewObject(lpClass, lpCtor, static_cast<jint>(widthPx),
                        static_cast<jint>(heightPx),
                        static_cast<jint>(kTypeApplicationOverlay),
                        static_cast<jint>(kFlagNotFocusable | kFlagNotTouchModal |
                                          kFlagNotTouchable),
                        static_cast<jint>(kFormatTranslucent));
    if (lp == nullptr || takeException(env, "new LayoutParams")) {
      logLine("LayoutParams 创建失败，中止");
      deleteLocal(env, lpClass);
      deleteLocal(env, wm);
      deleteLocal(env, webView);
      deleteLocal(env, webViewClass);
      return false;
    }
    {
      jfieldID gravityField = env->GetFieldID(lpClass, "gravity", "I");
      if (gravityField != nullptr) {
        env->SetIntField(lp, gravityField, static_cast<jint>(kGravityBottomCenter));
      } else {
        takeException(env, "gravity field");
        logLine("拿不到 gravity 字段，位置可能不对");
      }
    }
    deleteLocal(env, lpClass);
  }
  logLine("LayoutParams 已创建：全屏 + FLAG_NOT_TOUCHABLE（触摸全部穿透到游戏）");

  // 4) addView
  {
    jclass wmClass = env->FindClass("android/view/WindowManager");
    jmethodID addView =
        wmClass != nullptr ? env->GetMethodID(
                                 wmClass, "addView",
                                 "(Landroid/view/View;Landroid/view/ViewGroup$LayoutParams;)V")
                           : nullptr;
    if (addView == nullptr || takeException(env, "addView id")) {
      logLine("拿不到 addView，中止");
      deleteLocal(env, wmClass);
      deleteLocal(env, lp);
      deleteLocal(env, wm);
      deleteLocal(env, webView);
      deleteLocal(env, webViewClass);
      return false;
    }
    env->CallVoidMethod(wm, addView, webView, lp);
    if (takeException(env, "call addView")) {
      logLine("addView 失败，中止（检查悬浮窗权限）");
      deleteLocal(env, wmClass);
      deleteLocal(env, lp);
      deleteLocal(env, wm);
      deleteLocal(env, webView);
      deleteLocal(env, webViewClass);
      return false;
    }
    deleteLocal(env, wmClass);
    logLine("系统窗口已添加");
  }

  // 5) 载入页面
  {
    jmethodID loadData = env->GetMethodID(
        webViewClass, "loadDataWithBaseURL",
        "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;"
        "Ljava/lang/String;)V");
    if (loadData == nullptr || takeException(env, "loadDataWithBaseURL id")) {
      logLine("拿不到 loadDataWithBaseURL");
    } else {
      jstring data = env->NewStringUTF(html.c_str());
      jstring mime = env->NewStringUTF("text/html");
      jstring encoding = env->NewStringUTF("utf-8");
      env->CallVoidMethod(webView, loadData, nullptr, data, mime, encoding, nullptr);
      takeException(env, "call loadDataWithBaseURL");
      deleteLocal(env, encoding);
      deleteLocal(env, mime);
      deleteLocal(env, data);
      logLine("HTML 已提交，长度=" + std::to_string(html.size()));
    }
  }

  gActivity = env->NewGlobalRef(activity);
  gWebView = env->NewGlobalRef(webView);
  gWindowManager = env->NewGlobalRef(wm);
  gLayoutParams = env->NewGlobalRef(lp);
  gInstalled = (gWebView != nullptr && gWindowManager != nullptr);

  deleteLocal(env, lp);
  deleteLocal(env, wm);
  deleteLocal(env, webView);
  deleteLocal(env, webViewClass);

  logLine(gInstalled ? "挂载完成" : "挂载失败：全局引用创建失败");
  return gInstalled;
}

void setVisible(bool visible) {
  // 原实现是空函数，退出世界后 HTML 层会一直挂在屏幕上。
  // 用 JS 控制根节点显隐：evalJs 内部走队列，主线程 flushPending
  // 时执行，跨线程调用是安全的，不需要碰 JNI View。
  static std::atomic<int> last{-1};
  const int want = visible ? 1 : 0;
  if (last.exchange(want) == want) {
    return;
  }
  if (!installed()) {
    return;
  }
  evalJs(visible ? "document.documentElement.style.display=''"
                 : "document.documentElement.style.display='none'");
}

void shutdown() {
  std::lock_guard<std::mutex> lock(gStateMutex);
  gInstalled = false;
  if (gLog != nullptr) {
    std::fclose(gLog);
    gLog = nullptr;
  }
}

bool installed() {
  std::lock_guard<std::mutex> lock(gStateMutex);
  return gInstalled;
}

void setJavaVm(JavaVM *vm) { gVm = vm; }

// ── 跨线程投递 ──────────────────────────────────────────────
// WebView 的 evaluateJavascript 内部有 checkThread()，只能在主线程调用。
// 原本靠把内部字段 mWebViewThread 置空来绕过，但新版 WebView 实现里
// 这个字段可能根本不存在（实测 GetFieldID 返回 null），绕不过去。
// 于是改成：主线程直接执行，非主线程入队，由 onGameTick 在主线程取出。
namespace {
std::mutex gJsMutex;
std::vector<std::string> gJsQueue;
// 主线程投递是否成功过。false 表示 WebView 装上了但一条 JS 都没发出去，
// 此时 HTML 层是黑的，必须让 C++ 恢复绘制，否则用户什么也看不到。
std::atomic<bool> gFlushAlive{false};
} // namespace

static void evalJsDirect(const std::string &js) {
  if (gVm == nullptr || gWebView == nullptr || js.empty()) {
    return;
  }
  JNIEnv *env = nullptr;
  bool attached = false;
  if (gVm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK) {
    if (gVm->AttachCurrentThread(&env, nullptr) != JNI_OK) {
      return;
    }
    attached = true;
  }
  if (env != nullptr) {
    jclass wvCls = env->FindClass("android/webkit/WebView");
    if (wvCls != nullptr) {
      jmethodID eval = env->GetMethodID(
          wvCls, "evaluateJavascript",
          "(Ljava/lang/String;Landroid/webkit/ValueCallback;)V");
      if (eval != nullptr) {
        jstring s = env->NewStringUTF(js.c_str());
        if (s != nullptr) {
          env->CallVoidMethod(gWebView, eval, s, nullptr);
          if (env->ExceptionCheck()) { env->ExceptionClear(); }
          env->DeleteLocalRef(s);
        }
      } else if (env->ExceptionCheck()) {
        env->ExceptionClear();
      }
      env->DeleteLocalRef(wvCls);
    } else if (env->ExceptionCheck()) {
      env->ExceptionClear();
    }
  }
  if (attached) {
    gVm->DetachCurrentThread();
  }
}

void evalJs(const std::string &js) {
  if (js.empty()) {
    return;
  }
  // 主线程的 TID 恒等于进程 PID。用这个判断，不依赖任何 Java 字段。
  if (::gettid() == ::getpid()) {
    evalJsDirect(js);
    return;
  }
  std::lock_guard<std::mutex> lock(gJsMutex);
  // 限长：游戏卡顿时队列不能无限涨。
  // 满了覆盖末尾那条 —— 后来的状态比旧的更该显示。
  if (gJsQueue.size() >= 24) {
    gJsQueue.back() = js;
  } else {
    gJsQueue.push_back(js);
  }
}

void flushPending() {
  // 只有主线程能真正发出去，别的线程进来直接退。
  if (::gettid() != ::getpid()) {
    return;
  }
  std::vector<std::string> local;
  {
    std::lock_guard<std::mutex> lock(gJsMutex);
    if (gJsQueue.empty()) {
      return;
    }
    local.swap(gJsQueue);
  }
  // 首次成功投递记一笔，用来确认主线程通道真的打通了。
  gFlushAlive.store(true);
  static bool logged = false;
  if (!logged) {
    logged = true;
    logLine("主线程投递已打通，本次发出 " + std::to_string(local.size()) + " 条");
  }
  for (const auto &one : local) {
    evalJsDirect(one);
  }
}

bool mainThreadAlive() { return gFlushAlive.load(); }

std::string currentUrl() {
  if (gVm == nullptr || gWebView == nullptr) {
    return {};
  }
  JNIEnv *env = nullptr;
  bool attached = false;
  if (gVm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK) {
    if (gVm->AttachCurrentThread(&env, nullptr) != JNI_OK) {
      return {};
    }
    attached = true;
  }
  std::string out;
  if (env != nullptr) {
    jclass wvCls = env->FindClass("android/webkit/WebView");
    if (wvCls != nullptr) {
      jmethodID getUrl = env->GetMethodID(wvCls, "getUrl", "()Ljava/lang/String;");
      if (getUrl != nullptr) {
        auto u = static_cast<jstring>(env->CallObjectMethod(gWebView, getUrl));
        if (env->ExceptionCheck()) { env->ExceptionClear(); }
        if (u != nullptr) {
          const char *c = env->GetStringUTFChars(u, nullptr);
          if (c != nullptr) {
            out = c;
            env->ReleaseStringUTFChars(u, c);
          }
          env->DeleteLocalRef(u);
        }
      } else if (env->ExceptionCheck()) {
        env->ExceptionClear();
      }
      env->DeleteLocalRef(wvCls);
    } else if (env->ExceptionCheck()) {
      env->ExceptionClear();
    }
  }
  if (attached) {
    gVm->DetachCurrentThread();
  }
  return out;
}

void pushPlayer(bool hasTrack, const std::string &title, const std::string &artist,
                const std::string &quality, int index, int total, long long curMs,
                long long durMs, bool playing) {
  if (!hasTrack) {
    evalJs("window.updatePlayer({empty:true})");
    return;
  }
  auto esc = [](const std::string &v) {
    std::string o;
    o.reserve(v.size() + 8);
    for (char c : v) {
      if (c == '\'' || c == '\"' || c == '\\') { o += '\\'; o += c; }
      else if (c == '\n') { o += "\\n"; }
      else { o += c; }
    }
    return o;
  };
  auto fmt = [](long long ms) {
    if (ms < 0) { ms = 0; }
    const long long sec = ms / 1000;
    char buf[16];
    std::snprintf(buf, sizeof(buf), "%02lld:%02lld", sec / 60, sec % 60);
    return std::string(buf);
  };
  const double prog = durMs > 0 ? static_cast<double>(curMs) / static_cast<double>(durMs) : 0.0;
  char progBuf[32];
  std::snprintf(progBuf, sizeof(progBuf), "%.4f", prog);
  const std::string js = "window.updatePlayer({title:'" + esc(title) + "',artist:'" +
                         esc(artist) + "',quality:'" + esc(quality) +
                         "',index:" + std::to_string(index) + ",total:" +
                         std::to_string(total) + ",cur:'" + fmt(curMs) + "',dur:'" +
                         fmt(durMs) + "',progress:" + std::string(progBuf) +
                         ",playing:" + (playing ? "true" : "false") + "})";
  evalJs(js);
}

// 把面板矩形推给 HTML。调用方给的是真实屏幕物理像素。
// HTML 除以 devicePixelRatio 换成 CSS px 后绝对定位，
// 于是两层（C++ 触摸判定 / HTML 画面）用的是同一个矩形。
void pushPanel(float x, float y, float w, float h, int mode) {
  char buf[192];
  std::snprintf(buf, sizeof(buf),
                "window.setPanel({x:%.1f,y:%.1f,w:%.1f,h:%.1f,m:%d})",
                static_cast<double>(x), static_cast<double>(y),
                static_cast<double>(w), static_cast<double>(h), mode);
  evalJs(buf);
}

} // namespace webui
} // namespace musicmod