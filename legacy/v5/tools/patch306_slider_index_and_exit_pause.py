# -*- coding: utf-8 -*-
"""patch306：修「字号滑块拖不动」+「退出世界不暂停」。只改这两处，不动其他。

=== 问题 1：字号拖不动（根因是索引错位）===
绘制侧 rows3 在 4.2.0 删掉「内圈半径」「外圈半径」后变成 5 行：
    0 距离 / 1 离准星高度 / 2 字号 / 3 自适应强度 / 4 3D歌词延迟
但 setWorldParamByRatio 的 switch 还是旧的 7 行映射：
    case 2 = 内圈半径（UI 已删）
    case 3 = 外圈半径（UI 已删）
    case 4 = 字号
于是：
    拖「字号」      -> 改 mRingInner（已删除的项，画面无变化）
    拖「自适应强度」 -> 改 mRingOuter
    拖「3D歌词延迟」 -> 改 mWorldPxSize（字号）
表现为「字号拖不动」，实际是整段映射整体右移了两格。

修法：把 switch 改成与 rows3 一致的 5 行映射，去掉内外圈两个 case。

=== 问题 2：退出世界不暂停（4.2.4 引入的回归）===
4.2.4 为了修「服务器里整层 UI 消失」，在 worldLoaded() 末尾加了二级兜底：
    } else if (ms < 0) {          // isShowingMenu 拿不到
      if (lt > 0 && nowT - lt < 3000) { gate = 4; }   // 最近 3 秒有 tick
    }
退出世界回到主菜单后，游戏主循环仍在 tick，gLastTickMs 一直在更新，
这个兜底就把「在主菜单」也判成「在世界里」。

而 main.cpp:1512 的离开世界检测用的是：
    if (worldSeen && !worldGone && mEngine->playing()) {
      if (++worldGoneTick >= 10) {
        if (worldLoaded()) { worldGoneHits = 0; } else { ++worldGoneHits; }
        if (worldGoneHits >= 2) { 暂停并保存进度 }
      }
    }
worldLoaded() 恒为 true -> worldGoneHits 永远是 0 -> 永不暂停。

修法：删除判据 4（tick 兜底）。保留判据 3（isShowingMenu==0）：
    主菜单  : fd 判据 false + isShowingMenu=1 -> 返回 false -> 正常暂停
    服务器  : fd 判据 false + isShowingMenu=0 -> 返回 true  -> UI 可用
    接口不可用: 返回 false（宁可服务器不显示，也不要主菜单不暂停/不退出）
"""
import io
import json
import sys

R = '/storage/emulated/0/沉静式音乐模组开发/musicmod/'
ok = True


def sub(path, old, new, note):
    global ok
    p = R + path
    s = io.open(p, encoding='utf-8').read()
    n = s.count(old)
    if n != 1:
        print('[FAIL] %s 命中 %d 次（需 1）' % (note, n))
        ok = False
        return
    s = s.replace(old, new, 1)
    io.open(p, 'w', encoding='utf-8').write(s)
    print('[OK] %s' % note)


# ============ 1. 滑块参数映射重排（5 行对齐） ============
sub('src/HudUi.cpp',
    """  case 2:
    // 内圈半径：0 ~ 1.5（单位 = 屏幕短边的一半）。
    // 内外圈不能交叉，内圈推到外圈上时把外圈一起顶出去。
    mRingInner = t * 1.5f;
    if (mRingOuter < mRingInner + 0.02f) {
      mRingOuter = std::min(1.5f, mRingInner + 0.02f);
    }
    break;
  case 3:
    // 外圈半径：0 ~ 1.5。小于内圈时把内圈一起压回来。
    mRingOuter = t * 1.5f;
    if (mRingInner > mRingOuter - 0.02f) {
      mRingInner = std::max(0.0f, mRingOuter - 0.02f);
    }
    break;
  case 4:
    // 必须与绘制侧滑块定义的范围完全一致（0.0020 ~ 0.0300）。
    // 原来这里还是旧的 0.004 + t*0.010，上限只到 0.014，
    // 而滑块按 0.002~0.030 换算位置，所以拖到最右只停在 43%。
    mWorldPxSize = 0.0020f + t * 0.0280f;
    break;
  case 5:
    // 自适应强度：0 等于关，由玩家自己决定跑起来退多远。
    mWorldAdaptiveStrength = t;
    mWorldAdaptive = (t > 0.01f);
    musicmod::setWorldAdaptiveStrength(mWorldAdaptiveStrength);
    break;
  default:
    // 3D 延迟：-500ms（提前）~ +500ms（更晚）
    mWorldLyricDelayMs = -500.0f + t * 1000.0f;
    break;
  }""",
    """  case 2:
    // 字号。索引必须与绘制侧 rows3 的排列严格一致。
    // rows3（4.2.0 删掉内外圈后）：
    //   0 距离 / 1 离准星高度 / 2 字号 / 3 自适应强度 / 4 3D歌词延迟
    // 这里以前还是旧的 7 行映射（case2=内圈 case3=外圈 case4=字号），
    // 于是拖「字号」改的是已删除的内圈半径，表现为「拖不动」。
    // 范围必须与滑块定义一致（0.0020 ~ 0.0300）。
    mWorldPxSize = 0.0020f + t * 0.0280f;
    break;
  case 3:
    // 自适应强度：0 等于关，由玩家自己决定跑起来退多远。
    mWorldAdaptiveStrength = t;
    mWorldAdaptive = (t > 0.01f);
    musicmod::setWorldAdaptiveStrength(mWorldAdaptiveStrength);
    break;
  default:
    // 索引 4（以及任何越界值）：3D 延迟 -500ms（提前）~ +500ms（更晚）
    mWorldLyricDelayMs = -500.0f + t * 1000.0f;
    break;
  }""",
    '1-滑块参数映射重排')

# ============ 2. 滑块命中循环上界与绘制一致 ============
sub('src/HudUi.cpp',
    """        if (m3DSliderW > 0.0f) {
          for (int i = 0; i < 7; ++i) {
            const float ry = m3DRowY[i];""",
    """        if (m3DSliderW > 0.0f) {
          // 上界必须是 5：绘制侧 rows3 只有 5 行，只写 m3DRowY[0..4]，
          // 读到 5/6 是残留值（靠 ry<=0 跳过，但没必要留这个坑）。
          for (int i = 0; i < 5; ++i) {
            const float ry = m3DRowY[i];""",
    '2-命中循环上界')

# ============ 3. 删除 worldLoaded 的 tick 兜底 ============
sub('src/main.cpp',
    """  {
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
    }""",
    """  {
    const int ms = hostMenuState();
    int gate = 0;
    // 只保留「宿主明确说主菜单没显示」这一条兜底。
    //
    // 曾经还有一条「isShowingMenu 拿不到时用 tick 活性兜底」，
    // 已于 4.3.4 删除：主菜单同样在 tick，gLastTickMs 一直在更新，
    // 那条兜底会把「在主菜单」判成「在世界里」，导致
    // main.cpp 的离开世界检测永远攒不够两次命中 -> 退出世界不暂停。
    //
    // 现在的语义：
    //   ms == 0  -> 在游戏内（含服务器）           -> true
    //   ms == 1  -> 明确在主菜单                   -> false
    //   ms == -1 -> 接口不可用，按「不在世界」处理 -> false
    //              （宁可服务器里不显示，也不要主菜单不暂停、
    //                更不要回主菜单后音乐还在响）
    if (ms == 0) {
      gate = 3;
    }""",
    '3-删除 tick 兜底')

if not ok:
    print('有失败项，未写入')
    sys.exit(1)

mp = R + 'mod/manifest.json'
m = json.load(io.open(mp, encoding='utf-8'))
m['version'] = '4.3.4'
io.open(mp, 'w', encoding='utf-8').write(
    json.dumps(m, ensure_ascii=False, indent=2) + '\n')
print('[DONE] 版本 -> 4.3.4')