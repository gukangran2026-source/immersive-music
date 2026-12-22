#include "LoginWeb.hpp"

#include <android/log.h>
#include <unistd.h>

#include <cstdio>
#include <mutex>
#include <string>

namespace musicmod {
namespace loginweb {
namespace {

constexpr const char *kTag = "MusicMod.LoginWeb";
constexpr int kMatchParent = -1;  // ViewGroup.LayoutParams.MATCH_PARENT
// 桌面版 UA：y.qq.com 见到移动 UA 会跳 i2.y.qq.com，那版没有登录入口。
constexpr const char *kDesktopUa =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";

std::mutex gMutex;
jobject gWebView = nullptr;  // global ref
std::FILE *gLog = nullptr;

void logLine(const std::string &text) {
  __android_log_print(ANDROID_LOG_INFO, kTag, "%s", text.c_str());
  if (gLog != nullptr) {
    std::fprintf(gLog, "%s\n", text.c_str());
    std::fflush(gLog);
  }
}

bool takeException(JNIEnv *env, const char *where) {
  if (env->ExceptionCheck()) {
    env->ExceptionDescribe();
    env->ExceptionClear();
    logLine(std::string("JNI 异常: ") + where);
    return true;
  }
  return false;
}

void del(JNIEnv *env, jobject obj) {
  if (obj != nullptr) {
    env->DeleteLocalRef(obj);
  }
}

std::string toStr(JNIEnv *env, jstring s) {
  if (s == nullptr) {
    return {};
  }
  const char *c = env->GetStringUTFChars(s, nullptr);
  std::string out = (c != nullptr) ? c : "";
  if (c != nullptr) {
    env->ReleaseStringUTFChars(s, c);
  }
  return out;
}

}  // namespace

std::string cookieValue(const std::string &ck, const std::string &key) {
  const std::string pat = key + "=";
  std::size_t at = 0;
  while ((at = ck.find(pat, at)) != std::string::npos) {
    if (at == 0 || ck[at - 1] == ';' || ck[at - 1] == ' ') {
      const std::size_t e = ck.find(';', at);
      return ck.substr(at + pat.size(),
                       (e == std::string::npos) ? std::string::npos
                                                : e - at - pat.size());
    }
    at += pat.size();
  }
  return {};
}

bool visible() {
  std::lock_guard<std::mutex> lock(gMutex);
  return gWebView != nullptr;
}

bool open(JNIEnv *env, jobject activity, const std::string &url,
          const std::string &logPath) {
  if (env == nullptr || activity == nullptr) {
    return false;
  }
  std::lock_guard<std::mutex> lock(gMutex);
  if (gLog == nullptr) {
    gLog = std::fopen(logPath.c_str(), "w");
  }
  // 已经挂着：只换地址，不重复建 View。
  if (gWebView != nullptr) {
    jclass wvClass = env->FindClass("android/webkit/WebView");
    if (wvClass == nullptr || takeException(env, "FindClass WebView(reload)")) {
      return false;
    }
    jmethodID loadUrl =
        env->GetMethodID(wvClass, "loadUrl", "(Ljava/lang/String;)V");
    if (loadUrl != nullptr) {
      jstring ju = env->NewStringUTF(url.c_str());
      env->CallVoidMethod(gWebView, loadUrl, ju);
      takeException(env, "loadUrl(reload)");
      del(env, ju);
    }
    del(env, wvClass);
    logLine("已挂载，改为 loadUrl: " + url);
    return true;
  }
  // View 只能在主线程创建与添加。主线程 tid 恒等于 pid。
  if (::gettid() != ::getpid()) {
    logLine("非主线程，不能建 View，本次放弃");
    return false;
  }
  logLine("=== 登录网页挂载 ===");
  logLine("url: " + url);

  jclass wvClass = env->FindClass("android/webkit/WebView");
  if (wvClass == nullptr || takeException(env, "FindClass WebView")) {
    logLine("找不到 WebView 类");
    return false;
  }
  jmethodID ctor =
      env->GetMethodID(wvClass, "<init>", "(Landroid/content/Context;)V");
  if (ctor == nullptr || takeException(env, "WebView ctor")) {
    del(env, wvClass);
    return false;
  }
  jobject webView = env->NewObject(wvClass, ctor, activity);
  if (webView == nullptr || takeException(env, "new WebView")) {
    del(env, wvClass);
    return false;
  }
  logLine("WebView 已创建");

  // 白底：网页页脚是浅色的，透明底会和游戏画面糊在一起。
  jmethodID setBg = env->GetMethodID(wvClass, "setBackgroundColor", "(I)V");
  if (setBg != nullptr) {
    env->CallVoidMethod(webView, setBg, static_cast<jint>(0xFFFFFFFF));
    takeException(env, "setBackgroundColor");
  }

  // ---- WebSettings ----
  jmethodID getSettings =
      env->GetMethodID(wvClass, "getSettings", "()Landroid/webkit/WebSettings;");
  jobject settings =
      (getSettings != nullptr) ? env->CallObjectMethod(webView, getSettings)
                               : nullptr;
  jclass stClass = env->FindClass("android/webkit/WebSettings");
  if (settings != nullptr && stClass != nullptr) {
    jmethodID setJs =
        env->GetMethodID(stClass, "setJavaScriptEnabled", "(Z)V");
    if (setJs != nullptr) {
      env->CallVoidMethod(settings, setJs, static_cast<jboolean>(JNI_TRUE));
      takeException(env, "setJavaScriptEnabled");
    }
    jmethodID setDom =
        env->GetMethodID(stClass, "setDomStorageEnabled", "(Z)V");
    if (setDom != nullptr) {
      env->CallVoidMethod(settings, setDom, static_cast<jboolean>(JNI_TRUE));
      takeException(env, "setDomStorageEnabled");
    }
    jmethodID setDb = env->GetMethodID(stClass, "setDatabaseEnabled", "(Z)V");
    if (setDb != nullptr) {
      env->CallVoidMethod(settings, setDb, static_cast<jboolean>(JNI_TRUE));
      takeException(env, "setDatabaseEnabled");
    }
    jmethodID setUa =
        env->GetMethodID(stClass, "setUserAgentString", "(Ljava/lang/String;)V");
    if (setUa != nullptr) {
      jstring ua = env->NewStringUTF(kDesktopUa);
      env->CallVoidMethod(settings, setUa, ua);
      takeException(env, "setUserAgentString");
      del(env, ua);
    }
    jmethodID setWide = env->GetMethodID(stClass, "setUseWideViewPort", "(Z)V");
    if (setWide != nullptr) {
      env->CallVoidMethod(settings, setWide, static_cast<jboolean>(JNI_TRUE));
      takeException(env, "setUseWideViewPort");
    }
    jmethodID setOverview =
        env->GetMethodID(stClass, "setLoadWithOverviewMode", "(Z)V");
    if (setOverview != nullptr) {
      env->CallVoidMethod(settings, setOverview,
                          static_cast<jboolean>(JNI_TRUE));
      takeException(env, "setLoadWithOverviewMode");
    }
    jmethodID setZoom =
        env->GetMethodID(stClass, "setBuiltInZoomControls", "(Z)V");
    if (setZoom != nullptr) {
      env->CallVoidMethod(settings, setZoom, static_cast<jboolean>(JNI_TRUE));
      takeException(env, "setBuiltInZoomControls");
    }
    del(env, settings);
  }
  if (stClass != nullptr) {
    del(env, stClass);
  }

  // ---- CookieManager：第三方 cookie 必须收，y.qq.com 的登录态靠它 ----
  {
    jclass cmClass = env->FindClass("android/webkit/CookieManager");
    if (cmClass != nullptr) {
      jmethodID getInstance = env->GetStaticMethodID(
          cmClass, "getInstance", "()Landroid/webkit/CookieManager;");
      jobject cm =
          (getInstance != nullptr) ? env->CallStaticObjectMethod(cmClass,
                                                                getInstance)
                                   : nullptr;
      if (cm != nullptr) {
        jmethodID setAccept =
            env->GetMethodID(cmClass, "setAcceptCookie", "(Z)V");
        if (setAccept != nullptr) {
          env->CallVoidMethod(cm, setAccept, static_cast<jboolean>(JNI_TRUE));
          takeException(env, "setAcceptCookie");
        }
        jmethodID setThird = env->GetMethodID(
            cmClass, "setAcceptThirdPartyCookies",
            "(Landroid/webkit/WebView;Z)V");
        if (setThird != nullptr) {
          env->CallVoidMethod(cm, setThird, webView,
                              static_cast<jboolean>(JNI_TRUE));
          takeException(env, "setAcceptThirdPartyCookies");
        }
        del(env, cm);
      }
      del(env, cmClass);
    }
  }

  // ---- 挂到 Activity 内容层 ----
  {
    jclass actClass = env->GetObjectClass(activity);
    jmethodID addContent = env->GetMethodID(
        actClass, "addContentView",
        "(Landroid/view/View;Landroid/view/ViewGroup$LayoutParams;)V");
    if (addContent == nullptr || takeException(env, "GetMethodID addContentView")) {
      logLine("拿不到 addContentView");
      del(env, actClass);
      del(env, webView);
      del(env, wvClass);
      return false;
    }
    jclass flpClass = env->FindClass("android/widget/FrameLayout$LayoutParams");
    jmethodID flpCtor =
        (flpClass != nullptr) ? env->GetMethodID(flpClass, "<init>", "(II)V")
                              : nullptr;
    jobject lp = nullptr;
    if (flpCtor != nullptr) {
      lp = env->NewObject(flpClass, flpCtor, static_cast<jint>(kMatchParent),
                          static_cast<jint>(kMatchParent));
    }
    if (lp == nullptr) {
      logLine("LayoutParams 创建失败");
      if (flpClass != nullptr) {
        del(env, flpClass);
      }
      del(env, actClass);
      del(env, webView);
      del(env, wvClass);
      return false;
    }
    env->CallVoidMethod(activity, addContent, webView, lp);
    const bool failed = takeException(env, "addContentView");
    del(env, lp);
    if (flpClass != nullptr) {
      del(env, flpClass);
    }
    del(env, actClass);
    if (failed) {
      logLine("addContentView 失败");
      del(env, webView);
      del(env, wvClass);
      return false;
    }
  }
  logLine("已加到 Activity 内容层");

  // ---- loadUrl ----
  {
    jmethodID loadUrl =
        env->GetMethodID(wvClass, "loadUrl", "(Ljava/lang/String;)V");
    if (loadUrl == nullptr) {
      logLine("拿不到 loadUrl");
      del(env, webView);
      del(env, wvClass);
      return false;
    }
    jstring ju = env->NewStringUTF(url.c_str());
    env->CallVoidMethod(webView, loadUrl, ju);
    takeException(env, "loadUrl");
    del(env, ju);
  }

  gWebView = env->NewGlobalRef(webView);
  del(env, webView);
  del(env, wvClass);
  logLine("挂载完成");
  return gWebView != nullptr;
}

void close(JNIEnv *env) {
  if (env == nullptr) {
    return;
  }
  std::lock_guard<std::mutex> lock(gMutex);
  if (gWebView == nullptr) {
    return;
  }
  if (::gettid() != ::getpid()) {
    logLine("非主线程，不能摘 View，跳过");
    return;
  }
  jobject wv = gWebView;
  jclass wvClass = env->FindClass("android/webkit/WebView");
  jobject parent = nullptr;
  if (wvClass != nullptr) {
    jmethodID getParent =
        env->GetMethodID(wvClass, "getParent", "()Landroid/view/ViewParent;");
    if (getParent != nullptr) {
      parent = env->CallObjectMethod(wv, getParent);
      takeException(env, "getParent");
    }
  }
  if (parent != nullptr) {
    jclass vgClass = env->FindClass("android/view/ViewGroup");
    if (vgClass != nullptr) {
      jmethodID removeView =
          env->GetMethodID(vgClass, "removeView", "(Landroid/view/View;)V");
      if (removeView != nullptr) {
        env->CallVoidMethod(parent, removeView, wv);
        takeException(env, "removeView");
      }
      del(env, vgClass);
    }
    del(env, parent);
  }
  if (wvClass != nullptr) {
    jmethodID destroy = env->GetMethodID(wvClass, "destroy", "()V");
    if (destroy != nullptr) {
      env->CallVoidMethod(wv, destroy);
      takeException(env, "destroy");
    }
    del(env, wvClass);
  }
  env->DeleteGlobalRef(gWebView);
  gWebView = nullptr;
  logLine("WebView 已摘除");
}

std::string cookies(JNIEnv *env, const std::string &url) {
  if (env == nullptr) {
    return {};
  }
  jclass cmClass = env->FindClass("android/webkit/CookieManager");
  if (cmClass == nullptr || takeException(env, "FindClass CookieManager")) {
    return {};
  }
  jmethodID getInstance = env->GetStaticMethodID(
      cmClass, "getInstance", "()Landroid/webkit/CookieManager;");
  jobject cm = (getInstance != nullptr)
                   ? env->CallStaticObjectMethod(cmClass, getInstance)
                   : nullptr;
  std::string out;
  if (cm != nullptr) {
    jmethodID getCookie = env->GetMethodID(
        cmClass, "getCookie", "(Ljava/lang/String;)Ljava/lang/String;");
    if (getCookie != nullptr) {
      jstring ju = env->NewStringUTF(url.c_str());
      jobject res = env->CallObjectMethod(cm, getCookie, ju);
      out = toStr(env, static_cast<jstring>(res));
      del(env, res);
      del(env, ju);
      takeException(env, "getCookie");
    }
    del(env, cm);
  }
  del(env, cmClass);
  return out;
}

std::string title(JNIEnv *env) {
  if (env == nullptr) {
    return {};
  }
  std::lock_guard<std::mutex> lock(gMutex);
  if (gWebView == nullptr) {
    return {};
  }
  jclass wvClass = env->FindClass("android/webkit/WebView");
  if (wvClass == nullptr) {
    takeException(env, "FindClass WebView(title)");
    return {};
  }
  std::string out;
  jmethodID getTitle =
      env->GetMethodID(wvClass, "getTitle", "()Ljava/lang/String;");
  if (getTitle != nullptr) {
    jobject res = env->CallObjectMethod(gWebView, getTitle);
    out = toStr(env, static_cast<jstring>(res));
    del(env, res);
    takeException(env, "getTitle");
  }
  del(env, wvClass);
  return out;
}

void evalScript(JNIEnv *env, const std::string &js) {
  if (env == nullptr || js.empty()) {
    return;
  }
  std::lock_guard<std::mutex> lock(gMutex);
  if (gWebView == nullptr) {
    return;
  }
  jclass wvClass = env->FindClass("android/webkit/WebView");
  if (wvClass == nullptr) {
    takeException(env, "FindClass WebView(eval)");
    return;
  }
  // evaluateJavascript(String, ValueCallback)：回调传 null 即可，只要单向执行。
  jmethodID eval = env->GetMethodID(
      wvClass, "evaluateJavascript",
      "(Ljava/lang/String;Landroid/webkit/ValueCallback;)V");
  if (eval != nullptr) {
    jstring jjs = env->NewStringUTF(js.c_str());
    env->CallVoidMethod(gWebView, eval, jjs, nullptr);
    takeException(env, "evaluateJavascript");
    del(env, jjs);
  }
  del(env, wvClass);
}

}  // namespace loginweb
}  // namespace musicmod