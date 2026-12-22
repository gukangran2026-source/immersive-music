#pragma once

#include <cstdint>
#include <string>
#include <vector>

// 自研 2D 渲染器：用有符号距离场（SDF）在 GL 上直接绘制圆角矩形。
//
// 为什么不用宿主的 HUD 绘制：
//   宿主只能提供「硬边矩形 + 圆角 + 圆 + 文字 + 贴图」，没有抗锯齿、渐变、
//   模糊、投影，因此做不到现代 UI 的层次感。
//
// 为什么不用 Skia：
//   官方的 skija-android-arm64 是 Java JNI 包，C++ 里无法链接；自己用 gn
//   构建 Skia 产出 15~30MB，手机环境编译耗时且有 OOM 风险。而现代 UI 里
//   绝大多数形状可以用一个 SDF 片元着色器覆盖，代价只有几百行。
//
// 本模块只做「画形状」，不含业务逻辑：
//   UI 侧把 RectCmd 提交进队列，GL 线程在每帧交换缓冲前消费并绘制。
//   UI 线程与 GL 线程之间只通过这个队列交互，不共享 GL 对象。

namespace musicmod {
namespace gfx2d {

// 一条圆角矩形绘制指令。颜色为 0xAARRGGBB。
struct RectCmd {
  float x = 0.0f;        // 左上角屏幕坐标（像素），y 向下
  float y = 0.0f;
  float w = 0.0f;
  float h = 0.0f;
  float radius = 0.0f;   // 圆角半径（像素），超过短边一半时自动钳住
  float shadow = 0.0f;   // 投影扩散半径（像素），0 表示不画
  std::uint32_t top = 0xFF000000;     // 竖直渐变起点色
  std::uint32_t bottom = 0xFF000000;  // 竖直渐变终点色
};

// 安装 eglSwapBuffers 钩子并在其中绘制。
// logPath：诊断日志路径。
// flagPath：开关文件路径。文件存在才真正绘制，便于随时停用而不重编。
// 返回是否成功挂上钩子。真正的 GL 资源创建在第一次绘制时进行（必须在 GL 线程）。
bool install(const std::string &logPath, const std::string &flagPath);

void shutdown();

// 钩子是否已生效（不代表 GL 资源已就绪）。
bool hooked();

// GL 资源是否已经成功创建。
bool ready();

// 提交一帧的绘制指令。UI 线程调用，线程安全。
void submit(const std::vector<RectCmd> &cmds);

// 清空待绘制队列。
void clear();

// 最近一帧的实际绘制统计，用于诊断。
struct FrameStats {
  int frameIndex = 0;
  int cmdsSubmitted = 0;
  int cmdsDrawn = 0;
  int viewportW = 0;
  int viewportH = 0;
  bool resourcesOk = false;
  bool flagOn = false;
};
FrameStats stats();

} // namespace gfx2d
} // namespace musicmod
