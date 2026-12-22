#pragma once

#include <string>

namespace musicmod {

// 世界内文字绘制。
//
// 原理：不依赖任何游戏内部偏移。通过挂 eglSwapBuffers / glUniformMatrix4fv，
// 从 GL 状态里读游戏自己上传到世界着色器的 u_proj / u_view / u_model 三个矩阵，
// 再用它们把「我自己编译的着色器 + 我自己生成的文字纹理」画进世界的三维空间里。
//
// 三条约束：
//   1. 只读取游戏的矩阵值，不写任何游戏状态；
//   2. 绘制发生在 eglSwapBuffers 之前，画完恢复 GL 状态；
//   3. 任何一步失败就整体不工作（不绘制），绝不画半个半成品。
void startWorldDraw(const std::string &logPath);

// 卸载（退出时调用）。
void stopWorldDraw();

// 设置要显示在世界里的文字。可在任意线程调用。
void setWorldText(const std::string &text);

// 告诉世界绘制模块真实的屏幕像素尺寸。
// 游戏可能用较小的内部分辨率（例如 1024x512）渲染再放大到屏幕，
// 直接沿用它的视口会把我们画的东西挤到角落里去。
void setWorldScreenSize(int width, int height);
// 歌词是否穿墙可见（不被方块遮挡）。
void setWorldThroughWall(bool on);
// 方向锁定：true 时歌词朝向固定在生成那一刻（仅水平），不随玩家转头。
void setWorldFaceLock(bool on);
// 3D 歌词自适应强度 0..1，0 等于关闭。
void setWorldAdaptiveStrength(float v);
// 最后一次游戏 tick 的时刻（毫秒），0 表示还没 tick 过。
long long lastTickMs();
// 最后一次确认在世界内渲染的时刻（主菜单不会推进）。
long long lastWorldRenderMs();
// 3D 歌词逐字显示（唱到哪出现哪）。
void setWorldRevealWords(bool on);

// 逐字弹出（Q 弹）：字刚出现时放大再收回
void setWorldWordPop(bool on);

// 逐字抖动：每个字小幅随机位移
void setWorldWiggle(bool on);

// 相邻字时间太近就合并成一批放出
void setWorldMergeChars(bool on);
// 每个字的开始时间（毫秒）。空表示这首没有逐字时间。
void setWorldCharStarts(const std::vector<long long> &starts);

// 打开/关闭世界内文字显示。
void setWorldDrawEnabled(bool enabled);

// 是否已经成功挂上钩子（用于日志判断）。
bool worldDrawReady();

} // namespace musicmod