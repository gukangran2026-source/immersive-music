#pragma once
#include <string>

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
void setWorldLayout(float dist, float lift, float spreadH, float spreadV,
                    float pxSize);

// 打开/关闭。
void setWorldAdaptive(bool on);
void setMeshEnabled(bool enabled);

// 状态查询（用于日志与界面判断）。
bool worldMeshActive();

} // namespace musicmod
