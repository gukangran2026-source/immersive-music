#pragma once

#include <jni.h>

#include <string>

// 用 WebView 承载 UI。
//
// 前提（已验证）：模组初始化运行在游戏主线程，且能通过
// ActivityThread.mActivities 反射拿到 MinecraftActivity。这两点是硬条件，
// 缺一个这套方案就不成立。
//
// 一条必须记住的限制：WebView 是独立渲染图层，它内部的 backdrop-filter
// 只模糊自己的内容树，看不到下面游戏渲染的画面。也就是说 CSS 毛玻璃
// 无法"透过玻璃看到糊掉的世界"。真玻璃要么靠 GL 层先画好模糊块再叠
// WebView，要么接受纯半透明色板。
//
// 现在这一版只验证一件事：HTML 能不能显示在游戏画面上。

namespace musicmod {
namespace webui {

// 在 Activity 上挂透明 WebView 并加载 HTML。
// html：页面内容（UTF-8）。
// heightRatio：占屏幕高度的比例，从底部开始算，避免挡住整块屏幕。
// 必须在主线程调用。返回是否成功。
bool install(JNIEnv *env, jobject activity, const std::string &html, float heightRatio,
             const std::string &logPath);

void setVisible(bool visible);
void shutdown();

// 是否已经成功挂上。
bool installed();

// ---- 数据通道 ----
// WebView 的方法默认只能由创建它的线程调用（checkThread）。
// 而音频引擎/游戏 tick 都在别的线程，所以 install 时会把内部字段
// mWebViewThread 置空，解除这个绑定，之后任何线程都能调。
// 失败时调用会抛异常，这里统一捕获，不影响游戏。

// 记下 JavaVM，供后续跨线程调用使用。
void setJavaVm(JavaVM *vm);

// 在页面里执行一段 JS。单向，不取返回值。
// 主线程调用会当场执行；其他线程只入队，等 flushPending 发出。
void evalJs(const std::string &js);

// 把排队中的 JS 在主线程真正发出去。
// 必须在主线程周期性调用 —— 目前接在 onGameTick 上（WorldMesh 的
// NormalTick 钩子，已确认跑在游戏主线程）。
// 不调它的话，工作线程的推送（状态、面板几何）一条都不会生效。
void flushPending();

// 主线程投递是否真的成功过。
// false 表示 WebView 装上了但一条 JS 都没发出去（HTML 层是黑的），
// 这时必须让 C++ 恢复绘制，否则屏幕上什么都没有。
bool mainThreadAlive();

// 读取页面当前 URL（用来接收 JS 发出的动作指令，如 #act=next）。
std::string currentUrl();

// 便捷：推送播放状态。
void pushPlayer(bool hasTrack, const std::string &title, const std::string &artist,
                const std::string &quality, int index, int total, long long curMs,
                long long durMs, bool playing);

// 推送面板矩形（真实屏幕物理像素）与形态代码。
// HTML 侧据此把自己画到和 C++ 触摸区完全重合的位置——
// 这是「C++ 接触摸、HTML 负责画面」这两层能对上的唯一办法。
// 坐标必须是真实屏幕像素；HTML 内部再除以 devicePixelRatio 换成 CSS px。
// mode: 0=Mini（中） 1=Expanded（大） 2=Bar（单行条）
void pushPanel(float x, float y, float w, float h, int mode);

} // namespace webui
} // namespace musicmod