#pragma once

#include <jni.h>

#include <string>

// 登录网页承载层。
//
// 和 WebUi 的区别（不能复用它的原因）：
//   WebUi 用 WindowManager + TYPE_APPLICATION_OVERLAY + FLAG_NOT_TOUCHABLE，
//   目的是「只负责画面、触摸全部穿透给 C++」。登录页需要真正接收输入，
//   这两点正好相反。
//
// 这里改成 Activity.addContentView：把自己当普通子 View 加到内容层，
// 不需要悬浮窗权限（TYPE_APPLICATION_OVERLAY 要 SYSTEM_ALERT_WINDOW，
// Minecraft 的 APK 没有），触摸由 WebView 正常处理。

namespace musicmod {
namespace loginweb {

// 叠加 WebView 并加载 url。必须在主线程调用（主线程 tid == pid）。
// 已经挂过时只做 loadUrl，不重复建对象。返回是否处于可用状态。
bool open(JNIEnv *env, jobject activity, const std::string &url,
          const std::string &logPath);

// 摘掉并销毁 WebView。必须在主线程调用。
void close(JNIEnv *env);

// 当前是否挂着。
bool visible();

// 读指定 URL 的 cookie，形如 "a=1; b=2"。任意线程可调。
std::string cookies(JNIEnv *env, const std::string &url);

// 读 WebView 当前页面标题。页内按钮靠改 title 给我们发信号。
std::string title(JNIEnv *env);

// 在页面里执行一段 JS，单向不取返回值。幂等脚本可以反复调。
void evalScript(JNIEnv *env, const std::string &js);

// 把 cookie 串里某个键的值取出来（不区分位置，要求键在串首或 ; 之后）。
std::string cookieValue(const std::string &ck, const std::string &key);

}  // namespace loginweb
}  // namespace musicmod