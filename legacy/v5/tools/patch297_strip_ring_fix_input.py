# -*- coding: utf-8 -*-
"""patch297：删范围圈 + 修死机 + 修按键合并。

用户要求：
  1) 圆环约束不再精确做，只要「保证不在中间」。
  2) 把两个圈删掉，那个按钮也删了。
  3) 修：面板间歇性死机。
  4) 修：关闭大面板后跳跃键等按太快会「合成一个」。

死机与按键合并的共同根因（代码层，确定性）：
  HudUi::handleTouch 是 pl::input::registerTouchCallback 注册的全局触摸回调，
  游戏每次触摸都会进这里。函数内部在 mMutex 锁里执行 __android_log_print：
      std::unique_lock<std::mutex> lock(mMutex);
      ...
      __android_log_print(..., "触摸返回 action=%d 消费=%d ...", ...);
  logcat 是同步 IPC 到 logd，单次 1~10ms。快速连点时：
    - 触摸处理路径被拖慢 → 系统侧事件积压 → 合并/丢弃 → 「按太快合成一个」
    - 持锁期间渲染线程拿不到 mMutex → 掉帧甚至卡死

  另外 WorldMesh::logLine 每次调用都 fwrite + fflush 到 /sdcard（FUSE），
  而它被渲染线程每帧调用（圆环定位/每帧环带/圆环自校验都在白名单里）。

修法：
  A. 删除范围圈绘制、范围圈按钮、内圈/外圈两个滑块。
  B. 删除 handleTouch 内全部逐次触摸日志。
  C. logLine 在正式版（kReleaseBuild）完全不写文件，只保留 E 级到 logcat。
  D. 约束半径改为固定常量 0.18（≈短边一半的 18%），不再依赖 UI。
"""
import io
import sys

R = '/storage/emulated/0/沉静式音乐模组开发/musicmod/'
ok = True


def cut(path, start_marker, end_marker, note):
    """删除 [start_marker, end_marker) 之间的内容（保留 end_marker）。"""
    global ok
    p = R + path
    s = io.open(p, encoding='utf-8').read()
    if start_marker not in s:
        print('[FAIL] %s 起点未命中' % note)
        ok = False
        return
    if end_marker not in s:
        print('[FAIL] %s 终点未命中' % note)
        ok = False
        return
    a = s.index(start_marker)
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


# ============ A1. 删除范围圈绘制 ============
cut('src/HudUi.cpp',
    '  // ── 3D 歌词范围圈：内圈蓝、外圈红 ──',
    '  // ── 3D 歌词设置卡片 ──',
    'A1-删除圈绘制')

# ============ A2. 删除两个滑块行 ============
sub('src/HudUi.cpp',
    """        // 原来的「左右范围 / 上下范围」是矩形散布，已由屏幕圆环取代。
        // 半径单位 = 屏幕短边的一半，1.5 表示允许圈画到屏幕外
        // （超出部分按屏幕裁剪，范围就落在裁剪后的边界上）。
        {"内圈半径", mRingInner, 0.0f, 1.5f, -1},
        {"外圈半径", mRingOuter, 0.0f, 1.5f, -1},
""",
    "",
    'A2-删除两个滑块行')

# ============ A3. 滑块数组 7 -> 5 ============
sub('src/HudUi.cpp',
    '    const Row3 rows3[7] = {',
    '    const Row3 rows3[5] = {',
    'A3-数组尺寸')

sub('src/HudUi.cpp',
    """    float ry3 = py3 + 116.0f;
    for (int i = 0; i < 7; ++i) {""",
    """    float ry3 = py3 + 116.0f;
    for (int i = 0; i < 5; ++i) {""",
    'A4-循环次数')

# ============ A5. 删除范围圈按钮绘制 ============
cut('src/HudUi.cpp',
    '    // 右侧并排「范围圈」开关：内圈蓝、外圈红，实时反映当前半径。',
    '    m3DResetY = py3 + 624.0f;',
    'A5-删除按钮绘制')

# ============ A6. 删除按钮点击处理 ============
cut('src/HudUi.cpp',
    '        if (m3DRingY > 0.0f &&',
    '        if (m3DWallY > 0.0f &&',
    'A6-删除按钮点击')

# ============ B1. 删除触摸路径逐次日志（锁内，死机主因）============
sub('src/HudUi.cpp',
    """  if (mMenuChecker && mMenuChecker()) {
    __android_log_print(ANDROID_LOG_INFO, kTag, "触摸被忽略: 菜单打开 action=%d",
                        action);
    return false;
  }
  if (mPauseChecker && mPauseChecker()) {
    __android_log_print(ANDROID_LOG_INFO, kTag, "触摸被忽略: 暂停检查 action=%d",
                        action);
    return false;
  }
  if (pl::runtime::IsPauseMenuOpen != nullptr &&
      pl::runtime::IsPauseMenuOpen()) {
    __android_log_print(ANDROID_LOG_INFO, kTag, "触摸被忽略: 暂停菜单 action=%d",
                        action);
    return false;
  }""",
    """  // 注意：这里绝对不能打日志。这是全局触摸回调，每次触摸都会进来，
  // logcat 是同步 IPC，在触摸路径上打日志会让事件积压、被系统合并，
  // 表现就是「按太快合成一个」；同时拖慢主线程造成卡死。
  if (mMenuChecker && mMenuChecker()) {
    return false;
  }
  if (mPauseChecker && mPauseChecker()) {
    return false;
  }
  if (pl::runtime::IsPauseMenuOpen != nullptr &&
      pl::runtime::IsPauseMenuOpen()) {
    return false;
  }""",
    'B1-删除忽略日志')

# ============ B2. 删除坐标换算日志 ============
sub('src/HudUi.cpp',
    """    // 换算前后都打进日志，便于定位「按钮要按下半截」这类系统性错位。
    static int touchLogCount = 0;
    if (action == 0 && touchLogCount < 40) {
      ++touchLogCount;
      __android_log_print(ANDROID_LOG_INFO, kTag,
                          "坐标换算 原始=%.0f,%.0f 结果=%.0f,%.0f 真实=%.0fx%.0f 绘制=%.0fx%.0f",
                          x, y, tx, ty, mRealW, mRealH, mScreenW, mScreenH);
    }
""",
    "",
    'B2-删除坐标日志')

# ============ B3. 删除「触摸返回」日志（锁内，每帧触摸必打）============
sub('src/HudUi.cpp',
    """    __android_log_print(ANDROID_LOG_INFO, kTag,
                        "触摸返回 action=%d 消费=%d 动画=%d 跟踪=%d 形态=%d",
                        action, ret ? 1 : 0, mAnimating ? 1 : 0,
                        mTracking ? 1 : 0, static_cast<int>(mMode));
""",
    "",
    'B3-删除触摸返回日志')

# ============ C. logLine 正式版不写文件 ============
sub('src/WorldMesh.cpp',
    """void logLine(const std::string &text) {
  if (kReleaseBuild && !keepInRelease(text)) {
    return;
  }
  std::lock_guard<std::mutex> lock(gLogMutex);
  __android_log_print(ANDROID_LOG_INFO, kTag, "%s", text.c_str());
  if (gLog == nullptr) {
    return;
  }
  std::fwrite(text.data(), 1, text.size(), gLog);
  std::fflush(gLog);
}""",
    """void logLine(const std::string &text) {
  // 正式版完全不写世界日志文件。
  //
  // 原因：这个函数会被渲染线程每帧调用（圆环定位/每帧环带/圆环自校验），
  // 而原实现每次都是 fwrite + fflush 到 /sdcard —— FUSE 上一次刷盘
  // 几十毫秒，还全程持有 gLogMutex。渲染线程一卡，主线程抢锁也跟着卡，
  // 表现就是「面板间歇性死机」。
  //
  // 正式版只把 E 级错误送到 logcat，不刷盘、不写文件。
  // 需要完整诊断时把 kReleaseBuild 改成 false 重编。
  if (kReleaseBuild) {
    if (text.size() > 1 && text[0] == 'E') {
      __android_log_print(ANDROID_LOG_ERROR, kTag, "%s", text.c_str());
    }
    return;
  }
  if (!keepInRelease(text)) {
    return;
  }
  std::lock_guard<std::mutex> lock(gLogMutex);
  __android_log_print(ANDROID_LOG_INFO, kTag, "%s", text.c_str());
  if (gLog == nullptr) {
    return;
  }
  std::fwrite(text.data(), 1, text.size(), gLog);
  std::fflush(gLog);
}""",
    'C-logLine 正式版不写文件')

# ============ D. 约束半径固定 0.18（不依赖 UI）============
sub('src/HudUi.cpp',
    '  musicmod::setWorldRing(mRingInner, mRingOuter);',
    """  // 范围圈 UI 已删除。约束保留一个固定的小半径，只负责「歌词不压在准星/屏幕正中」。
  // 0.18 = 屏幕短边一半的 18%（1080 短边时约 97px）。
  musicmod::setWorldRing(0.18f, 1.30f);""",
    'D-约束半径固定')

# ============ 版本号 ============
mp = R + 'mod/manifest.json'
m = io.open(mp, encoding='utf-8').read()
if '"version": "4.1.3"' in m:
    m = m.replace('"version": "4.1.3"', '"version": "4.2.0"', 1)
    io.open(mp, 'w', encoding='utf-8').write(m)
    print('[DONE] manifest 4.1.3 -> 4.2.0')
else:
    print('[WARN] manifest 锚点未命中')

if not ok:
    print('!!! 有失败项，需检查')
    sys.exit(1)
print('[DONE] 全部完成')