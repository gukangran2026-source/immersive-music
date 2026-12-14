# -*- coding: utf-8 -*-
"""patch302：新增「方向锁定」开关（默认关闭）。

用户需求：
  「仅开启跟随玩家下，那个歌词还是会跟着玩家头转动（单纯方向转动）的问题，
   做一个开关，但是是默认关闭的」

现状（代码层）：
  WorldMesh.cpp:3029-3031
      const bool faceFollowOn = gFollow.load(...);
      const float faceYawDeg = faceFollowOn ? pose.yaw : p.faceYawDeg;
      const float facePitchDeg = faceFollowOn ? pose.pitch : p.facePitchDeg;
  开启「跟随玩家」后 faceFollowOn=true，朝向直接取当前 pose，
  所以字永远正对你（标准 billboard），转头它也跟着转。

  基向量由这两个角算出（3038 / 3042）：
      right = (-cos(bYaw), 0, -sin(bYaw))
      up    = (-sin(bPitch)*sin(bYaw), cos(bPitch), sin(bPitch)*cos(bYaw))

「上下歪」的成因（早期 patch280 失败的原因）：
  那一版锁的是「含 pitch 的完整朝向」= p.faceYawDeg + p.facePitchDeg。
  生成时若玩家低头 30 度，面板就被钉成一个永久前倾 30 度的平面，
  玩家平视时看它自然是上下斜的。
  这不是渲染 bug，是几何必然：平面固定在世界里，角度就是那个角度。

本补丁的解法：
  锁定时 yaw 用生成值，pitch 强制 0 → 面板竖直站立，只绕 Y 轴定死。
  这样无论生成时玩家是抬头还是低头，面板都是"立着的一块屏幕"，
  不会出现上下倾斜。左右方向仍然固定，转头时能看到侧边（正常透视）。

开关语义：
  worldFaceLock = false（默认）：完全保持现状，billboard，字永远正对你。
  worldFaceLock = true：且必须「跟随玩家」也开着才生效
      （跟随管位置、锁定管朝向；不跟随的时候本来就用生成时朝向）。
"""
import io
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


# ================= 1. WorldDraw.hpp 声明 =================
sub('src/WorldDraw.hpp',
    'void setWorldThroughWall(bool on);',
    'void setWorldThroughWall(bool on);\n// 方向锁定：true 时歌词朝向固定在生成那一刻（仅水平），不随玩家转头。\nvoid setWorldFaceLock(bool on);',
    '1-声明 setWorldFaceLock')

# ================= 2. WorldMesh.cpp 原子量 =================
sub('src/WorldMesh.cpp',
    'std::atomic<bool> gFollow{false};',
    'std::atomic<bool> gFollow{false};\n// 方向锁定（默认关）。仅在 gFollow 为真时有意义：\n// 跟随负责位置，本开关负责朝向不再随玩家头部转动。\nstd::atomic<bool> gFaceLock{false};',
    '2-新增 gFaceLock')

# ================= 3. WorldMesh.cpp setter =================
sub('src/WorldMesh.cpp',
    '// 切换遮挡模式。材质是按名字只取一次并缓存的，',
    """// 方向锁定开关。
void setWorldFaceLock(bool on) {
  if (gFaceLock.load(std::memory_order_relaxed) == on) {
    return;
  }
  gFaceLock.store(on, std::memory_order_relaxed);
}

// 切换遮挡模式。材质是按名字只取一次并缓存的，""",
    '3-setWorldFaceLock 实现')

# ================= 4. WorldMesh.cpp 朝向逻辑 =================
sub('src/WorldMesh.cpp',
    """    const bool faceFollowOn = gFollow.load(std::memory_order_relaxed);
    const float faceYawDeg = faceFollowOn ? pose.yaw : p.faceYawDeg;
    const float facePitchDeg = faceFollowOn ? pose.pitch : p.facePitchDeg;""",
    """    const bool faceFollowOn = gFollow.load(std::memory_order_relaxed);
    // 方向锁定：开启后朝向固定在生成那一刻，不再随玩家转头。
    //
    // 关键点：锁定时 pitch 必须强制 0。
    // 早期版本锁的是「含 pitch 的完整朝向」（p.faceYawDeg + p.facePitchDeg），
    // 生成时若玩家低头 30 度，面板就被钉成永久前倾 30 度的平面，
    // 玩家平视时看它就是上下斜的 —— 这不是渲染 bug，是几何必然。
    // 现在只锁水平朝向、让面板竖直站立，上下不会歪。
    const bool faceLockOn =
        gFaceLock.load(std::memory_order_relaxed) && faceFollowOn;
    const float faceYawDeg =
        faceLockOn ? p.faceYawDeg : (faceFollowOn ? pose.yaw : p.faceYawDeg);
    const float facePitchDeg =
        faceLockOn ? 0.0f : (faceFollowOn ? pose.pitch : p.facePitchDeg);""",
    '4-朝向锁定逻辑')

# ================= 5. HudUi.hpp 字段 =================
sub('src/HudUi.hpp',
    'bool mWorldThroughWall{false};',
    'bool mWorldThroughWall{false};\n  // 方向锁定（默认关）：歌词朝向不随转头。\n  bool mWorldFaceLock{false};',
    '5-HudUi 字段')

# ================= 6. HudUi resetWorldDefaults =================
sub('src/HudUi.cpp',
    """  mWorldThroughWall = false;
  applyWorldLayout();
  musicmod::setWorldAdaptive(false);
  musicmod::setWorldThroughWall(false);""",
    """  mWorldThroughWall = false;
  mWorldFaceLock = false;
  applyWorldLayout();
  musicmod::setWorldAdaptive(false);
  musicmod::setWorldThroughWall(false);
  musicmod::setWorldFaceLock(false);""",
    '6-恢复默认')

# ================= 7. HudUi loadState =================
sub('src/HudUi.cpp',
    """      } else if (key == "worldThroughWall") {
        mWorldThroughWall = (value == "1");""",
    """      } else if (key == "worldThroughWall") {
        mWorldThroughWall = (value == "1");
      } else if (key == "faceLock") {
        mWorldFaceLock = (value == "1");""",
    '7-读档')

# ================= 8. HudUi applyWorldLayout =================
sub('src/HudUi.cpp',
    '  musicmod::setWorldThroughWall(mWorldThroughWall);',
    '  musicmod::setWorldThroughWall(mWorldThroughWall);\n  musicmod::setWorldFaceLock(mWorldFaceLock);',
    '8-读档后推送')

# ================= 9. HudUi saveState =================
sub('src/HudUi.cpp',
    '    output << "worldThroughWall=" << (mWorldThroughWall ? 1 : 0) << "\\n";',
    '    output << "worldThroughWall=" << (mWorldThroughWall ? 1 : 0) << "\\n";\n    output << "faceLock=" << (mWorldFaceLock ? 1 : 0) << "\\n";',
    '9-存档')

# ================= 10. HudUi 按钮点击 =================
sub('src/HudUi.cpp',
    """          mWorldThroughWall = !mWorldThroughWall;
          musicmod::setWorldThroughWall(mWorldThroughWall);
          setNoticeLocked(mWorldThroughWall ? "歌词穿墙可见"
                                            : "歌词会被方块遮挡",
                          2000);
          deferred = [this] { saveState(); };
          mDirty = true;
          return true;
        }""",
    """          mWorldThroughWall = !mWorldThroughWall;
          musicmod::setWorldThroughWall(mWorldThroughWall);
          setNoticeLocked(mWorldThroughWall ? "歌词穿墙可见"
                                            : "歌词会被方块遮挡",
                          2000);
          deferred = [this] { saveState(); };
          mDirty = true;
          return true;
        }
        if (m3DRingY > 0.0f &&
            insideButton(x, y, m3DCardX + 356.0f, m3DRingY, 300.0f, 48.0f,
                         4.0f, 8.0f)) {
          mWorldFaceLock = !mWorldFaceLock;
          musicmod::setWorldFaceLock(mWorldFaceLock);
          setNoticeLocked(mWorldFaceLock
                              ? "方向锁定：转头时歌词不再跟着转"
                              : "方向锁定已关：歌词始终正面朝你",
                          2000);
          deferred = [this] { saveState(); };
          mDirty = true;
          return true;
        }""",
    '10-按钮点击')

# ================= 11. HudUi 按钮绘制 =================
sub('src/HudUi.cpp',
    '    m3DResetY = py3 + 624.0f;',
    """    // 方向锁定开关（默认关）。与「穿墙可见」并排。
    // 复用已废弃的 m3DRingY 作为本按钮的 Y 坐标（范围圈 UI 在 4.2.0 已删除）。
    m3DRingY = m3DWallY;
    rect(out, px3 + 356.0f, m3DRingY, 300.0f, 48.0f,
         mWorldFaceLock ? 0xFF2F4C6E : kTrack);
    text(out, px3 + 376.0f, m3DRingY + 13.0f, 16.0f * mFontScale,
         mWorldFaceLock ? kAccent : kTextMain,
         mWorldFaceLock ? std::string("方向锁定  开")
                        : std::string("方向锁定  关"));
    m3DResetY = py3 + 624.0f;""",
    '11-按钮绘制')

if not ok:
    print('有失败项，未完成')
    sys.exit(1)

# ================= 版本号 =================
mp = R + 'mod/manifest.json'
m = io.open(mp, encoding='utf-8').read()
if '"version": "4.2.4"' in m:
    m = m.replace('"version": "4.2.4"', '"version": "4.3.0"', 1)
    io.open(mp, 'w', encoding='utf-8').write(m)
    print('[DONE] manifest 4.2.4 -> 4.3.0')
else:
    print('[WARN] manifest 锚点未命中')

print('[DONE] 全部完成')