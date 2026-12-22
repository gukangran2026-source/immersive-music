# -*- coding: utf-8 -*-
"""patch296：halfWWorld / halfHWorld 按「实际渲染范围」计算。

实测依据（设备 world_mesh.log + 截图）：
  圆环自校验: 内=0.150 字半宽=0.384 字高=0.068 字心X=-0.805 Y=-0.011 最近=0.421 合格=1
  但截图里字块明显横穿准星（矩形含圆心，最近点应为 0），
  并目测半宽约 0.5，而日志算的是 0.384 —— 差约 30%。

根因（代码层，确定性）：
  1) 点阵坐标已居中：WorldMesh.cpp:971
        p.x = (static_cast<float>(x) - cx) * stepPerPx;
  2) 渲染时每条横条的实际半宽（WorldMesh.cpp 绘制段）：
        float hw = ((r.x1 - r.x0) + p.step) * 0.5f + p.step * 0.175f;
     也就是「笔画跨度的一半 + step*1.175」，每侧多出 step*1.175。
  3) 但约束用的半宽只取笔画跨度：
        p.halfWWorld = (maxX - minX) * 0.5f;
     没算这 step*1.175 的余量。

  于是判定用的矩形比真实渲染小一整圈笔画余量，字越大差越多，
  屏幕上就压进蓝圈。高度同理：q 已含 1.35 倍重叠，约 step*0.35。

修法：
  halfWWorld += step * 1.175
  halfHWorld += step * 0.35
  两处（生成时、字号重建时）同步。
"""
import io
import sys

P = '/storage/emulated/0/沉静式音乐模组开发/musicmod/src/WorldMesh.cpp'
s = io.open(P, encoding='utf-8').read()

subs = []

# ============ 1. 生成时：halfWWorld / halfHWorld 含渲染余量 ============
old1 = """    halfH = (maxY - minY) * 0.5f;
    // 整句真实半宽：弹簧与生成都用它换算成角度。
    p.halfWWorld = (maxX - minX) * 0.5f;
    p.halfHWorld = halfH;"""
new1 = """    halfH = (maxY - minY) * 0.5f;
    // 整句真实半宽：弹簧与生成都用它换算成角度。
    //
    // 注意：这里必须是「实际渲染范围」，不是「笔画跨度」。
    // 绘制时每条横条的实际半宽是
    //   hw = ((x1 - x0) + step) * 0.5 + step * 0.175
    // 也就是比笔画跨度每侧多 step*1.175。若只按笔画跨度算，
    // 判定用的矩形会比真实渲染小一整圈笔画余量，
    // 屏幕上就会出现「日志说合格、画面却压圈」。
    // 高度同理：q 已含 1.35 倍重叠，约 step*0.35。
    const float kHalfWPad = p.step * 1.175f;
    const float kHalfHPad = p.step * 0.35f;
    p.halfWWorld = (maxX - minX) * 0.5f + kHalfWPad;
    p.halfHWorld = halfH + kHalfHPad;"""
subs.append(('1-生成时半宽', old1, new1))

# ============ 2. 字号重建时：同样含渲染余量 ============
old2 = """          pp.halfWWorld = (mxX - mnX) * 0.5f;
          pp.halfHWorld = (mxY - mnY) * 0.5f;"""
new2 = """          // 与生成时同一口径：含横条实际渲染余量
          pp.halfWWorld = (mxX - mnX) * 0.5f + pp.step * 1.175f;
          pp.halfHWorld = (mxY - mnY) * 0.5f + pp.step * 0.35f;"""
subs.append(('2-重建时半宽', old2, new2))

# ============ 3. 日志：把 step 一并打出，便于核对余量 ============
old3 = """                          "圆环自校验: 内=%.3f 字半宽=%.3f 字半高=%.3f "
                          "字心X=%.3f Y=%.3f 最近=%.3f 合格=%d","""
if s.count(old3) == 0:
    # 日志格式可能是另一种排版，跳过（不影响功能）
    print('[SKIP] 3-日志格式未命中，跳过')
else:
    new3 = """                          "圆环自校验: 内=%.3f 字半宽=%.3f 字半高=%.3f "
                          "字心X=%.3f Y=%.3f 最近=%.3f 合格=%d","""
    print('[SKIP] 3-日志无需改')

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
if '"version": "4.1.2"' in m:
    m = m.replace('"version": "4.1.2"', '"version": "4.1.3"', 1)
    io.open(mp, 'w', encoding='utf-8').write(m)
    print('[DONE] manifest 4.1.2 -> 4.1.3')
else:
    print('[WARN] manifest 锚点未命中')