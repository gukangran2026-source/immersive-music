# -*- coding: utf-8 -*-
"""patch299：永久关闭 touch.log（触摸回调路径上的同步写盘）。

铁证（设备实测，4.2.1 已部署）：
  data/touch.log 在 10:02 仍有写入，内容：
    进度条未命中 x=1788 y=183 | 条 1266,94 宽624 时长=238000 允许=1 距条y=89
  (1788,183) 是游戏区域，玩家在点游戏按钮，模组却进了 handleTouchLocked，
  走到进度条判定分支，然后 fprintf + fflush 到 /sdcard。

代码层：HudUi.cpp 共有 8 个 gTouchLog 写点，全部带 fflush，全部在触摸路径上：
  5599-5606  进度条未命中
  5609-5616  进度条命中
  6026-6030  丢弃(漂移过大)
  6036-6039  丢弃(按压过久)
  6201-6203  命中 播放模式
  6222-6224  命中 播放队列
  6232-6234  命中 收藏
  6732-6739  未命中(面板内)
其中 5599 那处只要 mMode==Mode::Mini && mShowProgress 就触发，
也就是「迷你条形态下点任何非进度条位置」都会写一行 + fflush。
玩家点跳跃键等游戏按钮时正好命中这条路径。

FUSE 上一次 fflush 几十毫秒。快速连点 → 触摸回调耗时累积 →
系统侧输入事件队列积压后被合并 → 「按太快合成一个」。

修法：不再 fopen touch.log。gTouchLog 恒为 nullptr，8 个写点全部自动失效。
不改任何判定逻辑、不改任何返回值，纯消除同步写盘。
"""
import io
import sys

P = '/storage/emulated/0/沉静式音乐模组开发/musicmod/src/HudUi.cpp'
s = io.open(P, encoding='utf-8').read()

old = """    gMarqueeLog = std::fopen((dir + "/marquee.log").c_str(), "w");
    if (gTouchLog == nullptr) {
      gTouchLog = std::fopen((dir + "/touch.log").c_str(), "w");
    }"""
new = """    gMarqueeLog = std::fopen((dir + "/marquee.log").c_str(), "w");
    // touch.log 永久关闭（4.2.2）。
    //
    // 全工程有 8 个 gTouchLog 写点，全部带 fflush，全部在全局触摸回调
    // handleTouchLocked 的路径上。其中「进度条未命中」那条只要
    // mMode == Mode::Mini && mShowProgress 就会触发——也就是玩家在迷你条
    // 形态下点任何非进度条位置（包括跳跃键、攻击键等游戏按钮）都会
    // 写一行并 fflush 到 /sdcard。
    //
    // FUSE 上一次 fflush 几十毫秒，快速连点时触摸回调耗时累积，
    // 系统侧输入事件队列积压后被合并，表现就是「按太快合成一个」。
    //
    // 保持 gTouchLog == nullptr，8 个写点自动全部失效。
    // 判定逻辑、返回值一律不动，纯消除同步写盘。"""

n = s.count(old)
if n != 1:
    print('[FAIL] 锚点命中 %d 次（需 1）' % n)
    sys.exit(1)

s = s.replace(old, new, 1)
io.open(P, 'w', encoding='utf-8').write(s)
print('[OK] touch.log 打开点已移除')

# 版本号
mp = '/storage/emulated/0/沉静式音乐模组开发/musicmod/mod/manifest.json'
m = io.open(mp, encoding='utf-8').read()
if '"version": "4.2.1"' in m:
    m = m.replace('"version": "4.2.1"', '"version": "4.2.2"', 1)
    io.open(mp, 'w', encoding='utf-8').write(m)
    print('[DONE] manifest 4.2.1 -> 4.2.2')
else:
    print('[WARN] manifest 锚点未命中')