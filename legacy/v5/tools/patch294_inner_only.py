# -*- coding: utf-8 -*-
"""patch294：外圈完全放开 + 内圈按整块矩形加安全裕量硬挡。

用户要求：
  1) 超出红圈不要拉回，不用管他。
  2) 核心问题：还有一些字会落在蓝圈里面，而且指整块，不是起始点。

改动四处，口径统一（屏幕短边一半 = 1）：
  A. 生成段 nearAt：Xw/Yh 各加 pad = max(0.02, 6%)，按整块矩形判最近点。
  B. 生成段删掉外圈约束，R 在 [rInMin, rScreen] 均匀随机，外圈只记录。
  C. 生成后自校验：Xwc/Yhc 同样加 pad。
  D. 每帧约束：Xw2/Yh2 加 pad，needFix 只判内圈（去掉 rOut*1.6 的回拉）。
  E. 上屏前校验：XwF/YhF 加 pad。
"""
import io
import sys

P = '/storage/emulated/0/沉静式音乐模组开发/musicmod/src/WorldMesh.cpp'
s = io.open(P, encoding='utf-8').read()

subs = []

# ---------- A. 生成段 nearAt 加裕量 ----------
old_a = """      // 最近点距离：矩形含圆心时为 0（这正是内圈必须挡住的情形）
      auto nearAt = [&](float R) -> float {
        const float ax = std::fabs(dirX * R);
        const float ay = std::fabs(dirY * R);
        if (ax <= Xw && ay <= Yh) {
          return 0.0f;
        }
        const float nx = std::max(0.0f, ax - Xw);
        const float ny = std::max(0.0f, ay - Yh);
        return std::sqrt(nx * nx + ny * ny);
      };"""
new_a = """      // 整块安全裕量：吸收透视边缘放大、字号取整、标点外伸。
      // 「整块不进蓝圈」按 pad 之后的矩形判最近点，宁大勿小。
      const float XwU = Xw + std::max(0.02f, Xw * 0.06f);
      const float YhU = Yh + std::max(0.02f, Yh * 0.06f);
      // 最近点距离：矩形含圆心时为 0（这正是内圈必须挡住的情形）
      auto nearAt = [&](float R) -> float {
        const float ax = std::fabs(dirX * R);
        const float ay = std::fabs(dirY * R);
        if (ax <= XwU && ay <= YhU) {
          return 0.0f;
        }
        const float nx = std::max(0.0f, ax - XwU);
        const float ny = std::max(0.0f, ay - YhU);
        return std::sqrt(nx * nx + ny * ny);
      };"""
subs.append(('A', old_a, new_a))

# ---------- B. 生成段：删外圈约束，R 取 [rInMin, rScreen] ----------
old_b = """      // ③ 外圈软约束：farAt(R) <= rOut 的最大 R
      float rOutMax = -1.0f;
      if (rOut > 0.0f && farAt(0.0f) <= rOut) {
        if (farAt(rScreen) <= rOut) {
          rOutMax = rScreen;
        } else {
          float lo = 0.0f;
          float hi = rScreen;
          for (int i = 0; i < 26; ++i) {
            const float mid = (lo + hi) * 0.5f;
            if (farAt(mid) <= rOut) {
              lo = mid;
            } else {
              hi = mid;
            }
          }
          rOutMax = lo;
        }
      }
      // 取半径：优先不超外圈；装不下时允许超外圈，但绝不允许回退进内圈
      float R = rInMin;
      bool insideOuter = false;
      if (rOutMax >= rInMin) {
        R = rInMin + rnd01() * (rOutMax - rInMin);
        insideOuter = true;
      }"""
new_b = """      // ③ 外圈：只记录，不约束。
      // 用户原话「超出红圈的不要拉回，不用管他」——外圈半径只进日志，
      // 不参与选点，也不做任何回拉。
      const float overOuter = std::max(0.0f, farAt(rScreen) - rOut);
      // 取半径：内圈可行点到屏内最大半径之间均匀随机，外圈不设上限。
      float R = rInMin;
      if (rScreen > rInMin + 1e-4f) {
        R = rInMin + rnd01() * (rScreen - rInMin);
      }"""
subs.append(('B', old_b, new_b))

# ---------- B2. 生成段日志：去掉 rOutMax/insideOuter/clampedDeg ----------
old_b2 = """      // 夹紧已经折进 screenOk，这里不再事后夹。
      // 保留字段只为日志兼容；它现在必须恒为 0，不为 0 就说明求解漏了约束。
      const float clampedDeg = 0.0f;
      // 诊断：内圈能不能装下、外圈是否放得下、夹紧削掉多少度
      static std::atomic<int> sDiag{0};
      if (sDiag.fetch_add(1, std::memory_order_relaxed) < 60) {
        char db[224];
        std::snprintf(db, sizeof(db),
                      "圆环定位: 内=%.3f 外=%.3f R=%.3f 半宽=%.3f 半高=%.3f "
                      "R内=%0.3f R外=%0.3f 屏内=%0.3f 在环内=%d 内圈可行=%d "
                      "夹紧=%.1f度 方向=%.2f,%.2f",
                      static_cast<double>(rIn), static_cast<double>(rOut),
                      static_cast<double>(R), static_cast<double>(Xw),
                      static_cast<double>(Yh), static_cast<double>(rInMin),
                      static_cast<double>(rOutMax), static_cast<double>(rScreen),
                      insideOuter ? 1 : 0, innerOk ? 1 : 0,
                      static_cast<double>(clampedDeg),
                      static_cast<double>(dirX), static_cast<double>(dirY));
        logLine(db);
      }"""
new_b2 = """      // 诊断：内圈可行解、屏内上限、超出红圈多少。
      // 半宽/半高的「+x」就是实际生效的安全裕量。
      static std::atomic<int> sDiag{0};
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
subs.append(('B2', old_b2, new_b2))

# ---------- C. 生成后自校验加裕量 ----------
old_c = """        const float Xwc = (std::tan(hwDegC * kPi2Eq) / tanHc) * kxC;
        const float Yhc = (std::tan(hhDegC * kPi2Eq) / tanVc) * kyC;"""
new_c = """        const float Xwc0 = (std::tan(hwDegC * kPi2Eq) / tanHc) * kxC;
        const float Yhc0 = (std::tan(hhDegC * kPi2Eq) / tanVc) * kyC;
        const float Xwc = Xwc0 + std::max(0.02f, Xwc0 * 0.06f);
        const float Yhc = Yhc0 + std::max(0.02f, Yhc0 * 0.06f);"""
subs.append(('C', old_c, new_c))

# ---------- D. 每帧约束：Xw2/Yh2 加裕量 ----------
old_d = """          const float Xw2 = (std::tan(halfW2 * kPi2Eq) / tanH2) * kx2;
          const float Yh2 = (std::tan(halfH2 * kPi2Eq) / tanV2) * ky2;"""
new_d = """          const float Xw2r = (std::tan(halfW2 * kPi2Eq) / tanH2) * kx2;
          const float Yh2r = (std::tan(halfH2 * kPi2Eq) / tanV2) * ky2;
          const float Xw2 = Xw2r + std::max(0.02f, Xw2r * 0.06f);
          const float Yh2 = Yh2r + std::max(0.02f, Yh2r * 0.06f);"""
subs.append(('D', old_d, new_d))

# ---------- D2. 每帧约束：只修内圈 ----------
old_d2 = """          // 两个条件任一不满足就重算：进内圈，或者超出外圈太多。
          const bool needFix = (nearD < rIn) || (rOut > 0.0f &&
                                                 nearD > rOut * 1.6f);"""
new_d2 = """          // 只修内圈。外圈不再拉回（用户：超出红圈不用管）。
          const bool needFix = (nearD < rIn - 1e-4f);"""
subs.append(('D2', old_d2, new_d2))

# ---------- E. 上屏前校验加裕量 ----------
old_e = """          const float XwF = (std::tan(hwDegF * kPi2Eq) / tanHF) * kxF;
          const float YhF = (std::tan(hhDegF * kPi2Eq) / tanVF) * kyF;"""
new_e = """          const float XwF0 = (std::tan(hwDegF * kPi2Eq) / tanHF) * kxF;
          const float YhF0 = (std::tan(hhDegF * kPi2Eq) / tanVF) * kyF;
          const float XwF = XwF0 + std::max(0.02f, XwF0 * 0.06f);
          const float YhF = YhF0 + std::max(0.02f, YhF0 * 0.06f);"""
subs.append(('E', old_e, new_e))

ok = True
for tag, old, new in subs:
    n = s.count(old)
    if n != 1:
        print('[FAIL] %s 命中 %d 次（需恰好 1 次）' % (tag, n))
        ok = False
    else:
        s = s.replace(old, new, 1)
        print('[OK] %s' % tag)

if not ok:
    print('未写入任何改动')
    sys.exit(1)

io.open(P, 'w', encoding='utf-8').write(s)
print('[DONE] WorldMesh.cpp 已更新')

# manifest 版本
mp = '/storage/emulated/0/沉静式音乐模组开发/musicmod/mod/manifest.json'
m = io.open(mp, encoding='utf-8').read()
if '"version": "4.1.0"' in m:
    m = m.replace('"version": "4.1.0"', '"version": "4.1.1"', 1)
    io.open(mp, 'w', encoding='utf-8').write(m)
    print('[DONE] manifest 4.1.0 -> 4.1.1')
else:
    print('[WARN] manifest 版本锚点未命中')
