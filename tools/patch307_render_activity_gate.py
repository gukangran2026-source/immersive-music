# -*- coding: utf-8 -*-
"""patch307：用「世界渲染活性」替换 tick 兜底，同时保留退出世界暂停。

=== 事实（用户实测）===
  上一版（4.2.4 / 4.3.3）：服务器内功能完全正常
  这一版（4.3.4）：服务器内用不了

结论：上一版靠的是判据 4（tick 兜底）——
说明 hostMenuState() 在服务器里返回 -1（isShowingMenu 拿不到），
判据 3 从未命中。删掉判据 4 后服务器就失去放行条件。

但把判据 4 原样加回去，「退出世界不暂停」会复发：
主菜单同样在 tick，gLastTickMs 一直在更新。

=== 需要的是一个能区分「主菜单」与「服务器」的信号 ===

可选信号里唯一可靠的是「世界渲染是否在进行」：
  WorldMesh.cpp renderHook 是 RenderLevel 的 hook，
  主菜单不调用 RenderLevel；
  即使调用，renderer->player 也拿不到有效指针，
  会在 if (!validPtr(rp)) return; 处退出。

  renderHook 现有结构：
      gFrame.fetch_add(1, ...);
      if (gOrigRender) gOrigRender(renderer, ctx, arg);
      void *rp = validPtr(renderer) ? peek(renderer, gOffRendererPlayer) : nullptr;
      if (!validPtr(rp)) { reportRenderCost(...); return; }
      drawPanels(ctx, rp, renderer);      // ← 能走到这里 = 真的在世界里
  所以在 drawPanels 之前打时间戳，就是「世界渲染的确证」。

=== 判据改为 ===
  判据 1/2：/proc/self/fd 有 minecraftWorlds 句柄      -> true  （单人 / 缓存世界）
  判据 3  ：hostMenuState() == 0（主菜单明确未显示）  -> true
  判据 5  ：最近 2 秒内 RenderLevel 渲染过且 player 有效 -> true（服务器主路径）
  其余     ：false

  主菜单  ：不渲染世界 -> 判据 5 恒假，判据 3 若命中 ms=1 也假 -> false
            => 离开世界检测可以正常攒够两次，暂停生效
  服务器  ：每帧渲染世界 -> 判据 5 恒真 -> true
            => UI 与触摸正常，与 4.3.3 行为一致

版本 4.3.4 -> 4.3.5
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


# ============ 1. WorldMesh：新增世界渲染时间戳 ============
sub('src/WorldMesh.cpp',
    'std::atomic<long long> gLastTickMs{0};',
    """std::atomic<long long> gLastTickMs{0};
// 最后一次「确认在世界内渲染」的时刻。
// 更新点在 renderHook 里通过 validPtr(renderer->player) 检查之后、
// drawPanels 之前 —— 主菜单不调用 RenderLevel，即使调用也拿不到有效 player，
// 所以这个时间戳只在真的渲染世界时推进。
// 用途：worldLoaded() 的服务器兜底判据（替代原来会在主菜单误判的 tick 兜底）。
std::atomic<long long> gLastWorldRenderMs{0};""",
    '1-gLastWorldRenderMs 定义')

# ============ 2. renderHook 里打时间戳 ============
sub('src/WorldMesh.cpp',
    """  drawPanels(ctx, rp, renderer);
  reportRenderCost(t0, t1, Clk::now());""",
    """  // 能走到这里说明三件事同时成立：
  //   ① RenderLevel 被调用（主菜单不调用它）
  //   ② renderer 指针有效
  //   ③ renderer->player 有效（主菜单没有 player）
  // 这就是「确实在世界里渲染」的确证，记下来给 worldLoaded() 用。
  gLastWorldRenderMs.store(nowMs(), std::memory_order_relaxed);
  drawPanels(ctx, rp, renderer);
  reportRenderCost(t0, t1, Clk::now());""",
    '2-renderHook 打时间戳')

# ============ 3. 暴露读取接口 ============
sub('src/WorldMesh.cpp',
    """// 最后一次 tick 的时刻，0 表示还没 tick 过（加载界面等）。
long long lastTickMs() {
  return gLastTickMs.load(std::memory_order_relaxed);
}""",
    """// 最后一次 tick 的时刻，0 表示还没 tick 过（加载界面等）。
long long lastTickMs() {
  return gLastTickMs.load(std::memory_order_relaxed);
}

// 最后一次「确认在世界内渲染」的时刻，0 表示从未渲染过世界。
long long lastWorldRenderMs() {
  return gLastWorldRenderMs.load(std::memory_order_relaxed);
}""",
    '3-暴露 lastWorldRenderMs')

sub('src/WorldDraw.hpp',
    'long long lastTickMs();',
    'long long lastTickMs();\n// 最后一次确认在世界内渲染的时刻（主菜单不会推进）。\nlong long lastWorldRenderMs();',
    '4-头文件声明')

# ============ 5. worldLoaded 加判据 5 ============
sub('src/main.cpp',
    """    if (ms == 0) {
      gate = 3;
    }""",
    """    if (ms == 0) {
      gate = 3;   // 宿主明确说主菜单没显示 ⇒ 在游戏内
    }
    if (gate == 0) {
      // 判据 5：世界渲染活性。
      //
      // 这是唯一能同时满足两件事的信号：
      //   服务器里能用   —— 服务器每帧渲染世界，本判据恒真
      //   主菜单能退出   —— 主菜单不调用 RenderLevel，本判据恒假
      //
      // 时间戳的更新点在 WorldMesh 的 renderHook 里，位置在
      // validPtr(renderer->player) 检查之后、drawPanels 之前，
      // 所以主菜单即使触发 RenderLevel 也拿不到有效 player，不会推进。
      //
      // 之前这里用的是「tick 活性」兜底，那个在主菜单也成立，
      // 导致离开世界检测永远攒不够两次命中 -> 退出世界不暂停。
      const long long wf = musicmod::lastWorldRenderMs();
      const long long nowT =
          std::chrono::duration_cast<std::chrono::milliseconds>(
              std::chrono::steady_clock::now().time_since_epoch())
              .count();
      if (wf > 0 && nowT - wf < 2000) {
        gate = 5;
      }
    }""",
    '5-worldLoaded 判据5')

if not ok:
    print('有失败项，未写入')
    sys.exit(1)

mp = R + 'mod/manifest.json'
m = json.load(io.open(mp, encoding='utf-8'))
m['version'] = '4.3.5'
io.open(mp, 'w', encoding='utf-8').write(
    json.dumps(m, ensure_ascii=False, indent=2) + '\n')
print('[DONE] 版本 -> 4.3.5')