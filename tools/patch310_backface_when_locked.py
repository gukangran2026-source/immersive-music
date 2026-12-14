# -*- coding: utf-8 -*-
"""patch310：方向锁定开启时补反面顶点，让「绕到背面」能看到字。

=== 问题 ===
用户反馈「歌词背面看不到」。

=== 几何原因（确定）===
WorldMesh.cpp drawPanels 里，面板朝向由 faceYawDeg / facePitchDeg 构造：
    right = (-cos(bYaw), 0, -sin(bYaw)) * scale
    up    = (-sin(bPitch)sin(bYaw), cos(bPitch), sin(bPitch)cos(bYaw)) * scale

- 跟随开、方向锁定关：yaw/pitch 取 pose（相机姿态）=> billboard 永远正对相机，
  几何上不可能看到背面。
- 方向锁定开：yaw 固定成生成时的 p.faceYawDeg、pitch 强制 0
  => 面板是一块朝向固定的竖直牌子，玩家绕到背面就是看它的反面。

而提交侧是 `const bool frontOnly = true;`，只交正面 4 个顶点
（`gTessBegin(..., submitQuads * 4 * (frontOnly ? 1 : 2), 0)`）。
所以方向锁定 + 走到背面 = 完全空白。

=== 原文里本来就预留了反面路径 ===
    if (!frontOnly) {
      // 反向面：世界锚定时从背后也能看见字。
      gTessVertex(tess, v3.x, v3.y, v3.z);
      gTessVertex(tess, v2.x, v2.y, v2.z);
      gTessVertex(tess, v1.x, v1.y, v1.z);
      gTessVertex(tess, v0.x, v0.y, v0.z);
    }
只是被 frontOnly=true 恒关着。

=== 为什么不能无条件改 false ===
旁边注释记着代价：双向提交等于白灌一倍顶点，单帧能到 1.5 万个，
把游戏的 Tessellator 顶到高水位并反复扩容，连游戏自身渲染都被拖慢。
而 billboard 模式（方向锁定关）本来就永远正对相机，背面根本看不到，
补反面纯属浪费。

=== 本次改动（一处）===
const bool frontOnly = true;
  -> 只在「方向锁定」开启时才允许反面。

已知局限（必须在说明里写清）：
补的是同一组顶点、反序提交，所以从背面看到的字是左右镜像的。
要显示正字需要按「相机在背侧」翻转 right 基向量，那会改动正面渲染路径，
风险更高，这次不动。
"""
import io
import json
import sys

R = '/storage/emulated/0/沉静式音乐模组开发/musicmod/'

OLD = '    const bool frontOnly = true;'
NEW = '''    // 方向锁定开启时，面板朝向被钉在生成那一刻（yaw 用 p.faceYawDeg、
    // pitch 强制 0），玩家绕到背面看到的就是它的反面 —— 只有正面顶点
    // 的话就是一片空白。所以锁定时补反面。
    //
    // 平时（方向锁定关）保持单面：billboard 永远正对相机，背面不可能被看到，
    // 补反面只是把顶点数翻倍（单帧能到 1.5 万），会把游戏的 Tessellator
    // 顶到高水位并反复扩容，连游戏自身渲染都被拖慢。
    const bool faceLockedNow = gFaceLock.load(std::memory_order_relaxed);
    const bool frontOnly = !faceLockedNow;'''

p = R + 'src/WorldMesh.cpp'
s = io.open(p, encoding='utf-8').read()

n = s.count(OLD)
if n != 1:
    print('[FAIL] 锚点命中 %d 次（需 1）' % n)
    sys.exit(1)
if 'faceLockedNow' in s:
    print('[ABORT] 已改过，不重复应用')
    sys.exit(1)

s = s.replace(OLD, NEW, 1)
io.open(p, 'w', encoding='utf-8').write(s)
print('[OK] frontOnly 改为「方向锁定时双面」')

mp = R + 'mod/manifest.json'
m = json.load(io.open(mp, encoding='utf-8'))
m['version'] = '4.3.7'
io.open(mp, 'w', encoding='utf-8').write(
    json.dumps(m, ensure_ascii=False, indent=2) + '\n')
print('[DONE] 版本 -> 4.3.7')