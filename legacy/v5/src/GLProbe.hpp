#pragma once

#include <string>

namespace musicmod {

// 启动 GL 状态探测：hook eglSwapBuffers，只读取「当前着色器的 uniform 矩阵」
// 并写入日志。不改任何 GL 状态、不改游戏内存。
// 目的：判断能否不依赖游戏内部偏移，仅靠 GL 状态拿到视图投影矩阵。
void startGlProbe(const std::string &logPath);

// 卸载探测（正常退出时调用）。
void stopGlProbe();

} // namespace musicmod