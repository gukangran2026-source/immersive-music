# -*- coding: utf-8 -*-
"""patch308：恢复 patch298 删掉的「准星挤开」段。

=== 事实链（全部有原文依据）===
1) patch298（4.2.1）用 cut() 删掉了 WorldMesh.cpp 里
   「// ==== 准星保护：整块面板被挤开，线性速度 ====」
   到
   「// ==== 环带硬约束：整块不允许碰内圈（每帧保证）====」
   之间的全部代码。原文已从 ring-tracer-snap/WorldMesh.cpp（01:58 快照）
   第 2679-2744 行完整取回。

2) 原文里这一段是包在 if (keepInView) 里的，注释写明了理由：
   「只在「超出视野自动拉回」开启时才挤开。
     只开「跟随玩家」时，字应该老实跟着相机走：玩家主动把准星
     移到字上，字却被弹开，看着像不受控。」
   => 所以「跟随 + 拉回 都开才挤开」是当初刻意设计，不是我引入的。

3) 当前代码（4.3.5）在这段位置上只剩一行注释墓碑：
   「// 关掉「超出视野自动拉回」时只跳过弹簧，不能跳过准星挤开。」
   它指向的代码已不存在。而整段又位于 if (!followOn) continue; 之后，
   所以实际效果是：任何开关组合都没有真正的准星挤开。

4) 用户看到的位移是 needSpring 产生的「屏幕边界拉回」
   （eYaw/ePitch 基准是 hLim/vLim，不是 14 度保护区），
   这就是「像被挤开」的来源。

=== 本次改动 ===
把 2679-2744 的原文按原样插回，位置在 needSpring 的赋值之后、
p.anchor 重算之前。保留原文的 if (keepInView) 条件、14 度保护区、
45 度/秒 恒定角速度、一次推到位、以及每 500ms 的节流诊断。

不动其他任何逻辑。

版本 4.3.5 -> 4.3.6
"""
import io
import json
import sys

R = '/storage/emulated/0/沉静式音乐模组开发/musicmod/'

BLOCK = '''      // ==== 准星保护：整块面板被挤开，线性速度 ====
      //
      // 面板在视线坐标下不是点，而是一个角矩形：
      //   水平 [dy-hw, dy+hw]，垂直 [dp-hp, dp+hp]
      // 只要矩形离准星最近的距离小于保护半径，就说明有内容压进圈内
      // —— 多行或长句都会这样，所以必须按整块判断，不能只看中心。
      //
      // 挤出用恒定角速度，不是弹簧：这是「被顶开」，不该冲过头。
      //
      // 只在「超出视野自动拉回」开启时才挤开。
      // 只开「跟随玩家」时，字应该老实跟着相机走：玩家主动把准星
      // 移到字上，字却被弹开，看着像不受控。
      // 这两件事本来就分开：跟随管「字跟着人走」，拉回管「字不出屏
      // 也别压准星」。原来挤开是无条件执行，所以只开跟随也会被顶。
      if (keepInView) {
        constexpr float kGuardDeg = 14.0f;
        constexpr float kPushDegPerSec = 45.0f;
        const float hw =
            std::atan2(p.halfWWorld, std::max(0.001f, len)) * kRad2Deg;
        const float hp =
            std::atan2(p.halfHWorld, std::max(0.001f, len)) * kRad2Deg;
        const float dy = newYaw - pose.yaw;
        float dp = newPitch - pose.pitch;
        // 矩形到原点（准星）的最近距离：把区间内的点取 0
        const float ny =
            (dy > hw) ? (dy - hw) : ((dy < -hw) ? (dy + hw) : 0.0f);
        const float np =
            (dp > hp) ? (dp - hp) : ((dp < -hp) ? (dp + hp) : 0.0f);
        const float nd = std::sqrt(ny * ny + np * np);
        // 节流诊断：每 500ms 落一行，用来确认到底走没走到这里、
        // 以及 hw/hp 是否算对（重建后可能为 0，那就会判不出冲突）。
        {
          static thread_local long long sLastPushLogMs = 0;
          const long long tNow = nowMs();
          if (tNow - sLastPushLogMs > 500) {
            sLastPushLogMs = tNow;
            char pdbg[384];
            std::snprintf(
                pdbg, sizeof(pdbg),
                "挤开诊断 hw=%.2f hp=%.2f dy=%.2f dp=%.2f nd=%.2f "
                "halfW=%.3f halfH=%.3f len=%.2f keep=%d",
                hw, hp, dy, dp, nd, p.halfWWorld, p.halfHWorld, len,
                keepInView ? 1 : 0);
            logLine(pdbg);
          }
        }
        if (nd < kGuardDeg) {
          // 沿「准星 -> 面板中心」的方向推出去
          const float r = std::sqrt(dy * dy + dp * dp);
          float uy;
          float up;
          if (r > 1e-4f) {
            uy = dy / r;
            up = dp / r;
          } else {
            // 中心正对准星：没有方向，默认往下推
            uy = 0.0f;
            up = 1.0f;
          }
          // 一次推到位，不留过渡：跟随要硬，挤开也不能拖。
          const float step = (kGuardDeg - nd) + 0.25f;
          newYaw += uy * step;
          dp += up * step;
          newPitch = std::max(-89.0f, std::min(89.0f, pose.pitch + dp));
        }
      }
'''

OLD = '''      const float yr = newYaw * kPi2Eq;
      const float pr = newPitch * kPi2Eq;'''

NEW = BLOCK + OLD

p = R + 'src/WorldMesh.cpp'
s = io.open(p, encoding='utf-8').read()

n = s.count(OLD)
if n != 1:
    print('[FAIL] 锚点命中 %d 次（需 1）' % n)
    sys.exit(1)
if '准星保护：整块面板被挤开' in s:
    print('[ABORT] 挤开段已存在，不重复插入')
    sys.exit(1)

s = s.replace(OLD, NEW, 1)
io.open(p, 'w', encoding='utf-8').write(s)
print('[OK] 挤开段已插回（%d 字节）' % len(BLOCK))

mp = R + 'mod/manifest.json'
m = json.load(io.open(mp, encoding='utf-8'))
m['version'] = '4.3.6'
io.open(mp, 'w', encoding='utf-8').write(
    json.dumps(m, ensure_ascii=False, indent=2) + '\n')
print('[DONE] 版本 -> 4.3.6')