# -*- coding: utf-8 -*-
"""patch301：服务器兜底加诊断输出 + tick 活性二级兜底。

背景（设备日志实证，pid 24052）：
  12-13 10:35:31.281 I/MusicMod: UI 世界状态=0
  12-13 10:35:31.281 I/MusicMod: 世界状态切换: 退出
  → 进服务器那一刻 worldLoaded() 判成「不在世界」，
    HudUi 的 draw / handleTouch 全部早退，整层 UI 消失。

4.2.3 已经加了 isShowingMenu 兜底，但有两个问题：
  1) 兜底分支没有打日志，正式版 logLine 又不写文件，导致无法验证走没走到。
  2) 只依赖 isShowingMenu 一个接口；它在服务器里如果返回 true 或拿不到，
     兜底就失效。

本补丁：
  A. 兜底分支直接用 __android_log_print 输出（不经过 logLine，正式版也可见）。
  B. isShowingMenu 拿不到（-1）时，用 tick 活性做二级兜底：
     WorldMesh 的 tickHook 每 50ms 无条件更新 gLastTickMs
     （注释原文：「即使 player 校验不过，也要记录游戏还在 tick」），
     所以「最近 3 秒有 tick」= 游戏进程正在运行 = 不该让整层消失。
  C. 状态变化才打日志，避免每 1.6 秒刷一次。
"""
import io
import sys

P = '/storage/emulated/0/沉静式音乐模组开发/musicmod/src/main.cpp'
s = io.open(P, encoding='utf-8').read()

ok = True


def sub(old, new, note):
    global ok, s
    n = s.count(old)
    if n != 1:
        print('[FAIL] %s 命中 %d 次（需 1）' % (note, n))
        ok = False
        return
    s = s.replace(old, new, 1)
    print('[OK] %s' % note)


# ---------- 1. include WorldDraw.hpp（lastTickMs 声明） ----------
sub(
    '#include "Gfx2D.hpp"',
    '#include "Gfx2D.hpp"\n#include "WorldDraw.hpp"',
    '1-include WorldDraw.hpp')

# ---------- 2. 兜底逻辑重写 ----------
old2 = """  if (hostMenuState() == 0) {
    sWorldGate.store(3, std::memory_order_relaxed);
    return true;
  }
  return false;
}"""

new2 = """  {
    const int ms = hostMenuState();
    int gate = 0;
    if (ms == 0) {
      gate = 3;   // 宿主明确说「主菜单没显示」⇒ 在游戏内（含服务器）
    } else if (ms < 0) {
      // 接口拿不到。用 tick 活性兜底：
      // WorldMesh 的 tickHook 每 50ms 无条件更新 gLastTickMs，
      // 最近 3 秒内有 tick 说明游戏进程正在运行。
      // 此时宁可让模组出现，也不要在服务器里整层消失。
      const long long lt = musicmod::lastTickMs();
      const long long nowT =
          std::chrono::duration_cast<std::chrono::milliseconds>(
              std::chrono::steady_clock::now().time_since_epoch())
              .count();
      if (lt > 0 && nowT - lt < 3000) {
        gate = 4;
      }
    }
    if (gate != 0) {
      sWorldGate.store(gate, std::memory_order_relaxed);
      // 直接走 logcat，不经过 logLine —— 正式版 logLine 不写文件也不发 INFO，
      // 这段必须有输出，否则服务器问题无法定位。
      static int sLastGateLog = -1;
      if (gate != sLastGateLog) {
        sLastGateLog = gate;
        __android_log_print(ANDROID_LOG_INFO, kTag,
                            "世界门控命中 判据=%d (%s)", gate,
                            (gate == 3) ? "菜单未显示"
                                        : "接口不可用+tick活跃");
      }
      return true;
    }
    // 明确判定为不在世界。状态变化时打一次，便于确认门控正常。
    static int sLastMiss = -1;
    if (ms != sLastMiss) {
      sLastMiss = ms;
      __android_log_print(ANDROID_LOG_INFO, kTag,
                          "世界门控未命中 主菜单状态=%d", ms);
    }
  }
  return false;
}"""

sub(old2, new2, '2-兜底加日志与tick二级判据')

if not ok:
    print('未写入')
    sys.exit(1)

io.open(P, 'w', encoding='utf-8').write(s)
print('[DONE] main.cpp 已写入')

mp = '/storage/emulated/0/沉静式音乐模组开发/musicmod/mod/manifest.json'
m = io.open(mp, encoding='utf-8').read()
if '"version": "4.2.3"' in m:
    m = m.replace('"version": "4.2.3"', '"version": "4.2.4"', 1)
    io.open(mp, 'w', encoding='utf-8').write(m)
    print('[DONE] manifest 4.2.3 -> 4.2.4')
else:
    print('[WARN] manifest 锚点未命中')