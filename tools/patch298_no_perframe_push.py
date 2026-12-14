# -*- coding: utf-8 -*-
"""patch298：删每帧挤开（只保留生成时避让）+ 彻底掐掉触摸路径写盘。

用户要求：
  1) 不要每帧把字从准星挤开，生成时避开一次就够了。
  2) 按键快速连点仍会被合并，按钮问题未解决。

改动：
  A. WorldMesh：删除「准星保护：整块面板被挤开」每帧段（2756-2822）。
  B. WorldMesh：删除「环带硬约束：每帧保证」段。
  C. WorldMesh：删除「上屏前最后一次环带校验」段。
     —— 生成时的避让（spawnPanel 里的 kCrosshairGuardDeg + 环带求解）全部保留。
  D. HudUi：删除 handleTouchLocked 开头的 touch.log 写盘（含 fflush，在锁内）。
  E. HudUi：删除「每次按下都 mDirty = true」，改为只在真的消费了点击时置脏。
"""
import io
import sys

R = '/storage/emulated/0/沉静式音乐模组开发/musicmod/'
ok = True


def cut(path, start_marker, end_marker, note):
    global ok
    p = R + path
    s = io.open(p, encoding='utf-8').read()
    if start_marker not in s:
        print('[FAIL] %s 起点未命中' % note)
        ok = False
        return
    a = s.index(start_marker)
    if end_marker not in s[a:]:
        print('[FAIL] %s 终点未命中' % note)
        ok = False
        return
    b = s.index(end_marker, a)
    s = s[:a] + s[b:]
    io.open(p, 'w', encoding='utf-8').write(s)
    print('[OK] %s（删除 %d 字节）' % (note, b - a))


def sub(path, old, new, note):
    global ok
    p = R + path
    s = io.open(p, encoding='utf-8').read()
    n = s.count(old)
    if n != 1:
        print('[FAIL] %s 命中 %d 次' % (note, n))
        ok = False
        return
    s = s.replace(old, new, 1)
    io.open(p, 'w', encoding='utf-8').write(s)
    print('[OK] %s' % note)


# ============ A. 删除每帧「准星保护把面板挤开」============
cut('src/WorldMesh.cpp',
    '      // ==== 准星保护：整块面板被挤开，线性速度 ====',
    '      // ==== 环带硬约束：整块不允许碰内圈（每帧保证）====',
    'A-删除每帧挤开')

# ============ B. 删除每帧环带约束 ============
cut('src/WorldMesh.cpp',
    '      // ==== 环带硬约束：整块不允许碰内圈（每帧保证）====',
    '      const float yr = newYaw * kPi2Eq;',
    'B-删除每帧环带约束')

# ============ C. 删除上屏前校验 ============
cut('src/WorldMesh.cpp',
    '    // ==== 上屏前最后一次环带校验 ====',
    '    // 逐字模式：这个字还没唱到就不画。',
    'C-删除上屏前校验')

# ============ D. 删除触摸日志写盘（锁内 fprintf + fflush）============
cut('src/HudUi.cpp',
    '  if (action == 0 && gTouchLog != nullptr) {',
    '  // 收藏夹弹层独占：本函数的第一优先级。',
    'D-删除 touch.log 写盘')

# ============ E. 每次按下不再无条件置脏 ============
sub('src/HudUi.cpp',
    """    // 标定点：无论是否命中都记录，用来量测「点上半格无效」的偏移量。
    if (action == 0) {
      mCalibX = tx;
      mCalibY = ty;
      mCalibMs = timeMs;
      mDirty = true;
    }""",
    """    // 标定点：无论是否命中都记录，用来量测「点上半格无效」的偏移量。
    // 注意：这里不置 mDirty。
    // 原来每次按下都 mDirty = true，等于每一次触摸都触发一次整屏 HUD 重绘
    // （几百个 roundRect / text 图元）。快速连点时重绘排满主线程，
    // 触摸事件被系统合并，表现就是「按太快合成一个」。
    if (action == 0) {
      mCalibX = tx;
      mCalibY = ty;
      mCalibMs = timeMs;
    }""",
    'E-按下不置脏')

# ============ 版本号 ============
mp = R + 'mod/manifest.json'
m = io.open(mp, encoding='utf-8').read()
if '"version": "4.2.0"' in m:
    m = m.replace('"version": "4.2.0"', '"version": "4.2.1"', 1)
    io.open(mp, 'w', encoding='utf-8').write(m)
    print('[DONE] manifest 4.2.0 -> 4.2.1')
else:
    print('[WARN] manifest 锚点未命中')

if not ok:
    print('!!! 有失败项')
    sys.exit(1)
print('[DONE] 全部完成')