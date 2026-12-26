#pragma once
#include <string>
#include <vector>

namespace musicmod {

// 世界内 3D 歌词（真·世界渲染）。
//
// hook 游戏的 RenderLevel，在它渲染完世界之后，用游戏自己的 Tessellator
// 把几何提交进同一个渲染批次。于是顶点走游戏的管线：正确的投影、深度、
// 雾、光照，而且真正钉在世界坐标上。
void startWorldMesh(const std::string &logPath);
void stopWorldMesh();

// 设置要显示的一句歌词（无时间信息，不做卡拉 OK 逐字效果）。
void setMeshLine(const std::string &text);

// 带时间信息的歌词：
//   lineStartMs / lineEndMs 是这句在音频时间轴上的起止毫秒。
//   字数按字符均分这段时间，用来估算每个字的开始时刻。
void setWorldTextTimed(const std::string &text, long long lineStartMs,
                       long long lineEndMs);

// 当前播放位置（毫秒，已扣除歌词延迟）。每帧更新，用于逐字高亮。
void setWorldPlayPos(long long posMs);

// 运行时调整排版。任何一个参数传 <=0 表示保持原值。
//   dist     距离（格）
//   lift     抬高（格）
//   spreadH  水平随机范围（格）
//   spreadV  垂直随机范围（格）
//   pxSize   字号（每像素多少格）
// 屏幕圆环范围：半径单位 = 屏幕短边的一半（1.0 = 内切上下边）。
// 整块歌词被约束在 [inner, outer] 之间，且不出屏。
void setWorldRing(float inner, float outer);

void setWorldLayout(float dist, float lift, float spreadH, float spreadV,
                    float pxSize);

// 跟随模式：世界内歌词是否随玩家移动（每帧重建锚点）。
void setWorldFollow(bool on);
// 上下跟随：只控制纵向。关掉时字的高度完全不动，只做左右范围跟随。
void setWorldFollowV(bool on);
// 超出视野自动拉回。关掉时字固定在世界方位，转头会出屏。
void setWorldKeepInView(bool on);
// 打开/关闭。
void setWorldAdaptive(bool on);
void setMeshEnabled(bool enabled);
void setWorldCharStarts(const std::vector<long long> &starts);
void setWorldRevealWords(bool on);
void setWorldWordPop(bool on);
void setWorldPopPreset(int v);
void setWorldExitPreset(int v);
void setWorldScheme(int v);
void setWorldGlow(bool on);
void setWorldGlowStrength(float strength);
void setWorldColor(unsigned int argb);
void setWorldGroundGlow(bool on);
void setWorldMergeChars(bool on);
void setWorldThroughWall(bool on);
void setWorldFaceLock(bool on);
void setWorldWiggle(bool on);
// 随视角转动而移动：歌词锚点跟着相机 yaw/pitch 旋转并保持相对视线方位。
void setWorldViewFollow(bool on);
// 跟随惯性：实际绘制位置用一阶平滑追随物理锚点，转头/移动时有轻微拖尾。
void setWorldInertia(bool on);
// UI 选择的 3D 歌词字体：0 内置 / 2 系统 / 3 玩家导入文件。
// 切换后清掉字体缓存并强制重建当前歌词点阵。
void setWorldFontMode(int mode, const std::string &userFile);
void setWorldAdaptiveStrength(float strength);

// 状态查询（用于日志与界面判断）。
bool worldMeshActive();
bool worldPresent();
// 空间封闭度估计（0~1；-1 表示样本不足或探针未启用）。
// 来自顶点流探针：近距顶点占比 + 六轴「撞墙」方向数。
// 每调用一次会清空统计窗口，所以只应由一个线程按固定节奏调用。
float worldClosedness();

// 游戏主线程 tick 回调（进入世界后由 NormalTick 触发）。
// 用途：有些操作必须在主线程做（例如往 Activity 加 View），
// 而纯 JNI 造不出 Runnable，没法自行 post 到主线程。
// 注意：只在世界内触发，主菜单没有 NormalTick。
void setGameTickCallback(void (*cb)());
} // namespace musicmod
