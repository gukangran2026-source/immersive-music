# -*- coding: utf-8 -*-
"""patch295：内圈加视觉余量 + 三处求解改成二分 + 屏内无解时允许出屏。

实测依据（设备 world_mesh.log）：
  圆环定位: 内=0.150 ... R内=0.825 屏内=0.878
  圆环自校验: 内=0.150 ... 最近=0.177 合格=1
  -> 最近 0.177 对 内 0.150，只差 0.027（≈15px）就判「合格」，
     屏幕上就是贴着蓝圈甚至压上去。

  每帧环带: 内=0.150 ... 最近=0.150 需修=0
  -> 正好等于内圈半径，判定为不需要修。

根因两条：
  1) 判定用原始 rIn，没有视觉余量 -> 修：rInEff = rIn + max(0.04, rIn*0.35)
  2) 自校验/上屏前用线性外推 Rnew = Rcur + (rIn - ndC)，
     但 d(ndC)/dR = |u| < 1，方向偏离轴时推的量按比例缩水
     -> 修：改成二分求最小可行 R，一次推够。
"""
import io
import sys

P = '/storage/emulated/0/沉静式音乐模组开发/musicmod/src/WorldMesh.cpp'
s = io.open(P, encoding='utf-8').read()

subs = []

# ============ 1. 生成段：② 内圈约束改 rInEff + 出屏兜底 ============
old1 = """      // ② 内圈硬约束：nearAt(R) >= rIn 的最小 R
      float rInMin = 0.0f;
      bool innerOk = true;
      if (rIn > 0.0f) {
        if (nearAt(rScreen) < rIn) {
          // 字比屏幕还宽/直到屏幕边界都出不了内圈，只能放到最外
          rInMin = rScreen;
          innerOk = false;
        } else {
          float lo = 0.0f;
          float hi = rScreen;
          for (int i = 0; i < 26; ++i) {
            const float mid = (lo + hi) * 0.5f;
            if (nearAt(mid) >= rIn) {
              hi = mid;
            } else {
              lo = mid;
            }
          }
          rInMin = hi;
        }
      }"""
new1 = """      // ② 内圈硬约束：nearAt(R) >= rInEff 的最小 R
      //
      // rInEff 在 rIn 之上再加视觉余量。实测日志里出现过
      // 「内=0.150 最近=0.177 合格=1」，两者只差 15px，
      // 屏幕上就是贴着蓝圈；判定必须比画出来的圈更严。
      const float rInEff =
          (rIn > 0.0f) ? (rIn + std::max(0.04f, rIn * 0.35f)) : 0.0f;
      float rInMin = 0.0f;
      bool innerOk = true;
      bool outOfScreen = false;
      if (rInEff > 0.0f) {
        if (nearAt(rScreen) >= rInEff) {
          float lo = 0.0f;
          float hi = rScreen;
          for (int i = 0; i < 26; ++i) {
            const float mid = (lo + hi) * 0.5f;
            if (nearAt(mid) >= rInEff) {
              hi = mid;
            } else {
              lo = mid;
            }
          }
          rInMin = hi;
        } else {
          // 屏内放不下：蓝圈优先于不出屏，继续往外推到可行点。
          // 这条只在整句宽到「屏宽减两倍 rInEff」都塞不进时触发。
          innerOk = false;
          outOfScreen = true;
          float lo = rScreen;
          float hi = rScreen + 6.0f;
          for (int i = 0; i < 30; ++i) {
            const float mid = (lo + hi) * 0.5f;
            if (nearAt(mid) >= rInEff) {
              hi = mid;
            } else {
              lo = mid;
            }
          }
          rInMin = hi;
        }
      }"""
subs.append(('1-生成段内圈', old1, new1))

# ============ 2. 生成段日志：加出屏标记，放宽限流 ============
old2 = """      static std::atomic<int> sDiag{0};
      if (sDiag.fetch_add(1, std::memory_order_relaxed) < 60) {
        char db[256];
        std::snprintf(db, sizeof(db),
                      "圆环定位: 内=%.3f 外=%.3f R=%.3f 半宽=%.3f+%.3f "
                      "半高=%.3f+%.3f R内=%.3f 屏内=%.3f 超红圈=%.3f "
                      "内圈可行=%d 方向=%.2f,%.2f",
                      static_cast<double>(rIn), static_cast<double>(rOut),
                      static_cast<double>(R), static_cast<double>(Xw),
                      static_cast<double>(XwU - Xw),
                      static_cast<double>(Yh),
                      static_cast<double>(YhU - Yh),
                      static_cast<double>(rInMin),
                      static_cast<double>(rScreen),
                      static_cast<double>(overOuter), innerOk ? 1 : 0,
                      static_cast<double>(dirX), static_cast<double>(dirY));
        logLine(db);
      }"""
new2 = """      static std::atomic<int> sDiag{0};
      if (sDiag.fetch_add(1, std::memory_order_relaxed) < 400) {
        char db[288];
        std::snprintf(db, sizeof(db),
                      "圆环定位: 内=%.3f 有效内=%.3f 外=%.3f R=%.3f "
                      "半宽=%.3f+%.3f 半高=%.3f+%.3f R内=%.3f 屏内=%.3f "
                      "超红圈=%.3f 内圈可行=%d 出屏=%d 方向=%.2f,%.2f",
                      static_cast<double>(rIn), static_cast<double>(rInEff),
                      static_cast<double>(rOut),
                      static_cast<double>(R), static_cast<double>(Xw),
                      static_cast<double>(XwU - Xw),
                      static_cast<double>(Yh),
                      static_cast<double>(YhU - Yh),
                      static_cast<double>(rInMin),
                      static_cast<double>(rScreen),
                      static_cast<double>(overOuter), innerOk ? 1 : 0,
                      outOfScreen ? 1 : 0,
                      static_cast<double>(dirX), static_cast<double>(dirY));
        logLine(db);
      }"""
subs.append(('2-生成段日志', old2, new2))

# ============ 3. 自校验段：定义 rInEffC ============
old3 = """      const float rInC = gRingInner.load(std::memory_order_relaxed);
      if (rInC > 0.0f) {"""
new3 = """      const float rInC = gRingInner.load(std::memory_order_relaxed);
      // 有效内圈：与生成段同一套余量，保证两处判定口径一致。
      const float rInEffC =
          (rInC > 0.0f) ? (rInC + std::max(0.04f, rInC * 0.35f)) : 0.0f;
      if (rInEffC > 0.0f) {"""
subs.append(('3-自校验余量', old3, new3))

# ============ 4. 自校验判定改 rInEffC ============
old4 = """          if (ndC >= rInC - 1e-4f) {
            break;  // 已经不碰内圈，收工
          }"""
new4 = """          if (ndC >= rInEffC - 1e-4f) {
            break;  // 已经不碰内圈（含余量），收工
          }"""
subs.append(('4-自校验判定', old4, new4))

# ============ 5. 自校验：线性外推 -> 二分 ============
old5 = """          const float Rnew = Rcur + (rInC - ndC) + 0.02f;
          const float capX = (aspC - Xwc) / std::max(1e-3f, std::fabs(uxC));
          const float capY = (kyC - Yhc) / std::max(1e-3f, std::fabs(uyC));
          const float cap = std::max(0.0f, std::min(capX, capY));
          const float Ruse = std::min(Rnew, cap);"""
new5 = """          // 二分求「整块最近点 >= rInEffC」的最小中心半径。
          // 原来 Rnew = Rcur + (rIn - ndC) 是线性外推，但 d(ndC)/dR = |u| < 1，
          // 方向偏离轴时推的量按比例缩水 —— 这就是「移了但没移够」。
          const float capX = (aspC - Xwc) / std::max(1e-3f, std::fabs(uxC));
          const float capY = (kyC - Yhc) / std::max(1e-3f, std::fabs(uyC));
          float cap = std::max(0.0f, std::min(capX, capY));
          auto nearOfC = [&](float Rp) -> float {
            const float tx = std::fabs(uxC * Rp);
            const float ty = std::fabs(uyC * Rp);
            if (tx <= Xwc && ty <= Yhc) {
              return 0.0f;
            }
            return std::hypot(std::max(0.0f, tx - Xwc),
                              std::max(0.0f, ty - Yhc));
          };
          // 屏内无解时放宽上限（蓝圈优先于不出屏）
          if (nearOfC(cap) < rInEffC) {
            float negLo = cap;
            float negHi = cap + 6.0f;
            for (int i = 0; i < 30; ++i) {
              const float mid = (negLo + negHi) * 0.5f;
              if (nearOfC(mid) >= rInEffC) {
                negHi = mid;
              } else {
                negLo = mid;
              }
            }
            cap = negHi;
          }
          float loC = std::min(Rcur, cap);
          float hiC = cap;
          for (int i = 0; i < 26; ++i) {
            const float mid = (loC + hiC) * 0.5f;
            if (nearOfC(mid) >= rInEffC) {
              hiC = mid;
            } else {
              loC = mid;
            }
          }
          const float Ruse = hiC;"""
subs.append(('5-自校验二分', old5, new5))

# ============ 6. 自校验：去掉「被屏幕卡住就 break」 ============
old6 = """          if (Ruse < Rnew - 1e-4f) {
            break;  // 已被屏幕边界卡住，再推也出屏
          }"""
new6 = """          // 不再因「被屏幕边界卡住」提前退出：二分已经一步到位，
          // 并且允许在极端情况下突破屏幕，优先保证不压蓝圈。"""
subs.append(('6-自校验break', old6, new6))

# ============ 7. 每帧段：定义 rInEff2 ============
old7 = """        const float rIn = gRingInner.load(std::memory_order_relaxed);
        const float rOut = gRingOuter.load(std::memory_order_relaxed);
        if (rIn > 0.0f || rOut > 0.0f) {"""
new7 = """        const float rIn = gRingInner.load(std::memory_order_relaxed);
        const float rOut = gRingOuter.load(std::memory_order_relaxed);
        // 与会话生成/自校验同一套余量
        const float rInEff2 =
            (rIn > 0.0f) ? (rIn + std::max(0.04f, rIn * 0.35f)) : 0.0f;
        if (rIn > 0.0f || rOut > 0.0f) {"""
subs.append(('7-每帧余量', old7, new7))

# ============ 8. 每帧段：needFix 用 rInEff2 ============
old8 = """          const bool needFix = (nearD < rIn - 1e-4f);"""
new8 = """          const bool needFix =
              (rInEff2 > 0.0f) && (nearD < rInEff2 - 1e-4f);"""
subs.append(('8-每帧needFix', old8, new8))

# ============ 9. 每帧段：二分用 rInEff2 ============
old9 = """            if (rIn > 0.0f) {
              if (nearOf(rScreen2) < rIn) {
                rNeed = rScreen2;
              } else {
                float lo = 0.0f;
                float hi = rScreen2;
                for (int i = 0; i < 18; ++i) {
                  const float mid = (lo + hi) * 0.5f;
                  if (nearOf(mid) >= rIn) {
                    hi = mid;
                  } else {
                    lo = mid;
                  }
                }
                rNeed = hi;
              }
            }"""
new9 = """            if (rInEff2 > 0.0f) {
              if (nearOf(rScreen2) < rInEff2) {
                // 屏内放不下：往外推，蓝圈优先
                float blo = rScreen2;
                float bhi = rScreen2 + 6.0f;
                for (int i = 0; i < 30; ++i) {
                  const float mid = (blo + bhi) * 0.5f;
                  if (nearOf(mid) >= rInEff2) {
                    bhi = mid;
                  } else {
                    blo = mid;
                  }
                }
                rNeed = bhi;
              } else {
                float lo = 0.0f;
                float hi = rScreen2;
                for (int i = 0; i < 24; ++i) {
                  const float mid = (lo + hi) * 0.5f;
                  if (nearOf(mid) >= rInEff2) {
                    hi = mid;
                  } else {
                    lo = mid;
                  }
                }
                rNeed = hi;
              }
            }"""
subs.append(('9-每帧二分', old9, new9))

# ============ 10. 每帧段：去掉「Ruse 被屏幕卡住」的限制 ============
old10 = """            const float Ruse = std::min(rNeed, rScreen2);"""
new10 = """            // 不再受 rScreen2 封顶：屏内无解时 rNeed 已经算出屏外的可行值，
            // 这里若再 min 一次会把字按回蓝圈里。
            const float Ruse = rNeed;"""
subs.append(('10-每帧封顶', old10, new10))

# ============ 11. 上屏前段：定义 rInEffF ============
old11 = """      const float rInF = gRingInner.load(std::memory_order_relaxed);
      const float rOutF = gRingOuter.load(std::memory_order_relaxed);
      if (rInF > 0.0f) {"""
new11 = """      const float rInF = gRingInner.load(std::memory_order_relaxed);
      const float rOutF = gRingOuter.load(std::memory_order_relaxed);
      const float rInEffF =
          (rInF > 0.0f) ? (rInF + std::max(0.04f, rInF * 0.35f)) : 0.0f;
      if (rInEffF > 0.0f) {"""
subs.append(('11-上屏前余量', old11, new11))

# ============ 12. 上屏前段：判定改 rInEffF ============
old12 = """            if (ndF >= rInF - 1e-4f) {
              break;
            }"""
new12 = """            if (ndF >= rInEffF - 1e-4f) {
              break;
            }"""
subs.append(('12-上屏前判定', old12, new12))

# ============ 13. 上屏前段：线性外推 -> 二分 ============
old13 = """            const float RnewF = RcurF + (rInF - ndF) + 0.02f;
            const float capXF = (aspF - XwF) / std::max(1e-3f, std::fabs(uxF));
            const float capYF = (kyF - YhF) / std::max(1e-3f, std::fabs(uyF));
            const float capF = std::max(0.0f, std::min(capXF, capYF));
            const float RuseF = std::min(RnewF, capF);"""
new13 = """            // 二分求最小可行半径（同自校验，取代线性外推）
            const float capXF = (aspF - XwF) / std::max(1e-3f, std::fabs(uxF));
            const float capYF = (kyF - YhF) / std::max(1e-3f, std::fabs(uyF));
            float capF = std::max(0.0f, std::min(capXF, capYF));
            auto nearOfF = [&](float Rp) -> float {
              const float tx = std::fabs(uxF * Rp);
              const float ty = std::fabs(uyF * Rp);
              if (tx <= XwF && ty <= YhF) {
                return 0.0f;
              }
              return std::hypot(std::max(0.0f, tx - XwF),
                                std::max(0.0f, ty - YhF));
            };
            if (nearOfF(capF) < rInEffF) {
              float nlo = capF;
              float nhi = capF + 6.0f;
              for (int i = 0; i < 30; ++i) {
                const float mid = (nlo + nhi) * 0.5f;
                if (nearOfF(mid) >= rInEffF) {
                  nhi = mid;
                } else {
                  nlo = mid;
                }
              }
              capF = nhi;
            }
            float loF = std::min(RcurF, capF);
            float hiF = capF;
            for (int i = 0; i < 26; ++i) {
              const float mid = (loF + hiF) * 0.5f;
              if (nearOfF(mid) >= rInEffF) {
                hiF = mid;
              } else {
                loF = mid;
              }
            }
            const float RuseF = hiF;"""
subs.append(('13-上屏前二分', old13, new13))

# ============ 14. 上屏前段：去掉屏幕卡住 break ============
old14 = """            if (RuseF < RnewF - 1e-4f) {
              break;  // 被屏幕边界卡住
            }"""
new14 = """            // 二分已一步到位；极端情况允许突破屏幕，优先不压蓝圈。"""
subs.append(('14-上屏前break', old14, new14))

ok = True
for tag, old, new in subs:
    n = s.count(old)
    if n != 1:
        print('[FAIL] %s 命中 %d 次（需恰好 1）' % (tag, n))
        ok = False
    else:
        s = s.replace(old, new, 1)
        print('[OK] %s' % tag)

if not ok:
    print('未写入')
    sys.exit(1)

io.open(P, 'w', encoding='utf-8').write(s)
print('[DONE] WorldMesh.cpp 已写入')

mp = '/storage/emulated/0/沉静式音乐模组开发/musicmod/mod/manifest.json'
m = io.open(mp, encoding='utf-8').read()
if '"version": "4.1.1"' in m:
    m = m.replace('"version": "4.1.1"', '"version": "4.1.2"', 1)
    io.open(mp, 'w', encoding='utf-8').write(m)
    print('[DONE] manifest 4.1.1 -> 4.1.2')
else:
    print('[WARN] manifest 锚点未命中')