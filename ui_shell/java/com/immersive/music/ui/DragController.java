// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
package com.immersive.music.ui;

import android.os.SystemClock;

/**
 * 拖动控制器：单行条与中面板 1:1 跟手，松手**接速度**。
 *
 * <h2>三段：TRACK（跟手）/ RELEASE（衰减）/ SETTLE（回弹/吸附）</h2>
 *
 * @verbatim
 *   按下 ──holding──▶ TRACK ──抬手──▶ RELEASE ──速度耗尽──▶ 停 / 吸附到边
 *                        │
 *                        └ 位移从未超过 slop 且未到 hold → 交给点击
 * @endverbatim
 *
 * <h2>为什么跟手阶段**不能**有插值</h2>
 *
 * ui-design-kit 的「手势两阶段」硬规则第一条：指针按着的时候，元素就是手指。
 * 任何"平滑"（lerp 到目标）都会产生落后感——手指走 100px，面板走 70px，用户
 * 立刻觉得"黏"。所以 TRACK 阶段的位移**逐像素等于**指针位移（见
 * {@link #track}）。这条在 `tools/test_shell.py` 里有断言：整条轨迹上
 * `panel.x - panel.x0 == pointer.x - pointer.x0`。
 *
 * <h2>松手接速度</h2>
 *
 * 松手时用的是**最近两点**的瞬时速度（不是全程平均）。全程平均会让"先慢后快
 * 的甩动"被平均掉，用户会觉得"我明明甩了它却没飞出去"。速度按 Android 的
 * `Scroller` 同款一阶衰减：`v(t) = v0 * exp(-t / tau)`，`tau = 0.18s`
 * （Flutter 的 `ClampingScrollSimulation` 与 Android `Scroller` 的衰减常数同量级）。
 *
 * <h2>为什么松手之后还要"停"而不是无限滑</h2>
 *
 * 面板是浮在游戏画面上的常驻元素，滑出屏幕外等于"功能消失"。所以：
 * <ul>
 *   <li>衰减到速度阈值以下就停（阈值 0.11 px/ms，与 `shouldDismiss` 同一常量）；
 *   <li>停下时若露出面积不足 56dp，把它**吸附**回屏幕内（带 200ms 的 ease-out，
 *       这不是弹性动画，而是"别让面板半埋在屏幕边缘"）。
 * </ul>
 */
final class DragController {

    /** 松手后的阶段。 */
    enum Phase {
        Idle,
        Tracking,
        Coasting,
        Settling
    }

    /** 速度衰减时间常数（秒）。 */
    static final float TAU = 0.18f;
    /** 吸附动画时长（毫秒）：与 `GestureSpec::settleDurationMs` 同值。 */
    static final int SETTLE_MS = Tokens.DURATION_SETTLE;

    /** 面板矩形（px）。可变，拖动直接改它。 */
    static final class Rect {
        int x;
        int y;
        int w;
        int h;

        Rect(int x, int y, int w, int h) {
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
        }

        Rect copy() {
            return new Rect(x, y, w, h);
        }
    }

    private Phase phase = Phase.Idle;
    private final Rect rect = new Rect(0, 0, 0, 0);
    /** 按下那一刻的面板位置。 */
    private final Rect origin = new Rect(0, 0, 0, 0);
    private int downX;
    private int downY;
    private long downAt;
    private int lastX;
    private int lastY;
    private long lastAt;
    private int slopPx;
    /** 松手瞬间速度（px/ms，按轴分开：滑行要按轴衰减）。 */
    private float vx;
    private float vy;
    /** 滑行开始时刻与起点（解析衰减的基准）。 */
    private long coastStartAt;
    private int coastOrigX;
    private int coastOrigY;
    /** 吸附目标（null 表示不需要吸附）。 */
    private Rect settleFrom;
    private Rect settleTo;
    private long settleStartAt;
    /** 屏幕尺寸（夹取用）。 */
    private int screenW;
    private int screenH;
    /** px per dp；SetScreen 时由调用方给出（见 UiShell.attachNow）。 */
    private float density = 2f;
    /** true = 整块必须留在屏内（条子/小胶囊）；false = 允许只露 56dp。 */
    private boolean fullKeep;

    /** 本次手势是否已经被判为"拖动"（用于区分点击）。 */
    boolean isDrag() {
        return phase == Phase.Tracking || phase == Phase.Coasting || phase == Phase.Settling;
    }

    Phase phase() {
        return phase;
    }

    Rect rect() {
        return rect;
    }

    /** 松手速度（px/ms，向量长度）。 */
    float releaseSpeed() {
        return (float) Math.sqrt(vx * vx + vy * vy);
    }

    int screenWidth() {
        return screenW;
    }

    int screenHeight() {
        return screenH;
    }

    /** 设备密度（供形态几何换算 dp→px；与 Rect 的像素单位保持一致）。 */
    float density() {
        return density;
    }

    void setFullKeep(boolean b) {
        fullKeep = b;
    }

    /** 设定屏幕尺寸并保证当前矩形在屏内。 */
    void setScreen(int w, int h) {
        screenW = w;
        screenH = h;
        clampInto(rect);
    }

    /** 设置密度（形态几何要用同一份密度，否则在不同 DPI 设备上尺寸会错）。 */
    void setDensity(float d) {
        density = d > 0f ? d : 2f;
    }

    void setRect(int x, int y, int w, int h) {
        rect.x = x;
        rect.y = y;
        rect.w = w;
        rect.h = h;
        clampInto(rect);
    }

    /** 按下：开始一次手势（还不算拖动）。 */
    void down(int x, int y, float slopDp, float density) {
        phase = Phase.Tracking; // 直接进入 Tracking，_slop_ 判定放在 move 里做是否开始
        downX = x;
        downY = y;
        lastX = x;
        lastY = y;
        downAt = SystemClock.uptimeMillis();
        lastAt = downAt;
        slopPx = Math.max(1, Math.round(slopDp * (density > 0f ? density : 2f)));
        origin.x = rect.x;
        origin.y = rect.y;
        origin.w = rect.w;
        origin.h = rect.h;
        vx = 0f;
        vy = 0f;
        settleFrom = null;
        settleTo = null;
    }

    /**
     * 移动。
     *
     * @return true 表示本次移动被面板消费（调用方应吞掉事件，不给游戏）
     */
    boolean track(int x, int y) {
        final long now = SystemClock.uptimeMillis();
        final int dx = x - downX;
        final int dy = y - downY;
        final boolean beyondSlop = dx * dx + dy * dy >= slopPx * slopPx;
        final boolean heldLongEnough = now - downAt >= Tokens.DRAG_HOLD_MS;
        if (!beyondSlop && !heldLongEnough) {
            // 还没判定成拖动：不动面板，也不消费事件（用户可能只是点了一下）。
            lastX = x;
            lastY = y;
            lastAt = now;
            return false;
        }

        phase = Phase.Tracking;
        // **逐像素跟手**：面板位移 == 指针位移。不做 lerp、不做 slop 补偿。
        rect.x = origin.x + dx;
        rect.y = origin.y + dy;

        // 越界阻尼：只在越界那一侧打折，不回弹（硬墙会让手指"突然停住"）。
        final int beforeX = rect.x;
        final int beforeY = rect.y;
        clampInto(rect);
        if (rect.x != beforeX) {
            rect.x += Math.round((origin.x + dx - rect.x) * Tokens.DRAG_ELASTIC);
        }
        if (rect.y != beforeY) {
            final int over = origin.y + dy - rect.y;
            // 顶部（over < 0，越过了上边界）是**硬边界**：状态栏下拉手势在那里，
            // 让面板跟手往上冲会误触。底部允许阻尼（手感不硬）。
            //
            // 注意这里必须写成三元表达式而不是 `if (over > 0) rect.y += ...`：
            // 后者只处理了"弹性"分支，非弹性分支**不夹回边界**，面板会被拖出屏幕。
            rect.y = over > 0 ? rect.y + Math.round(over * Tokens.DRAG_ELASTIC) : rect.y;
        }

        final long dt = now - lastAt;
        if (dt > 0) {
            vx = (x - lastX) / (float) dt;
            vy = (y - lastY) / (float) dt;
        }
        lastX = x;
        lastY = y;
        lastAt = now;
        return true;
    }

    /**
     * 抬手：进入滑行（Coasting）。
     *
     * @return 是否需要后续帧（调用方据此决定要不要 post 下一帧）
     */
    boolean release() {
        if (phase != Phase.Tracking) {
            return false;
        }
        if (releaseSpeed() < Tokens.DISMISS_VELOCITY) {
            // 慢抬：不是甩，直接判定"就地停"并做一次吸附检查。
            phase = Phase.Idle;
            startSettleIfNeeded();
            return phase == Phase.Settling;
        }
        coastStartAt = SystemClock.uptimeMillis();
        coastOrigX = rect.x;
        coastOrigY = rect.y;
        phase = Phase.Coasting;
        return true;
    }

    /**
     * 每帧推进（滑行 / 吸附）。
     *
     * @return 是否仍在动（true = 调用方需要下一帧）
     */
    boolean tick() {
        final long now = SystemClock.uptimeMillis();
        if (phase == Phase.Coasting) {
            final float t = (now - coastStartAt) / 1000f;
            final float decay = (float) Math.exp(-t / TAU);
            // 用**解析位移**而不是逐帧积分：帧率变化时落点一致（60Hz 与 120Hz 手感相同）。
            // 解析衰减位移：剩余量为 v*TAU*decay，已走的是 v*TAU*(1-decay)。
            // 用解析式而不是逐帧积分，帧率变化（60/90/120Hz）时落点完全一致。
            final float totalX = vx * TAU;
            final float totalY = vy * TAU;
            final int targetX = coastOrigX + Math.round(totalX * (1f - decay));
            final int targetY = coastOrigY + Math.round(totalY * (1f - decay));
            rect.x = targetX;
            rect.y = targetY;
            final int beforeX = rect.x;
            final int beforeY = rect.y;
            clampInto(rect);
            if (rect.x != beforeX) {
                vx = 0f; // 撞到边界：该轴速度归零，不再继续推（弹簧感来自吸附，不是撞墙）
            }
            if (rect.y != beforeY) {
                vy = 0f;
            }
            // 必须用「衰减后的速度」判定：vx/vy 本身不随时间变（位移走的是
            // 解析式 v*TAU*(1-decay)），拿原速判就永远 >= 阈值 → Coasting 永不
            // 结束 → 帧循环每帧把 rect 写回滑行落点，连 morph 都被它盖掉
            //（= 「大面板展开后位置没固定 / 还停在拖过的位置」的根因）。
            // 再兜一个 2 秒硬上限：万一 vx/vy 是 NaN，也一定能退出。
            if (releaseSpeed() * decay < Tokens.DISMISS_VELOCITY
                    || (vx == 0f && vy == 0f)
                    || now - coastStartAt > 2000L) {
                phase = Phase.Idle;
                startSettleIfNeeded();
            }
            return phase != Phase.Idle;
        }
        if (phase == Phase.Settling) {
            final float p = (now - settleStartAt) / (float) SETTLE_MS;
            final float eased = easeOutCubic(clamp01(p));
            rect.x = settleFrom.x + Math.round((settleTo.x - settleFrom.x) * eased);
            rect.y = settleFrom.y + Math.round((settleTo.y - settleFrom.y) * eased);
            if (p >= 1f) {
                rect.x = settleTo.x;
                rect.y = settleTo.y;
                phase = Phase.Idle;
                settleFrom = null;
                settleTo = null;
                return false;
            }
            return true;
        }
        return false;
    }

    /** 取消（Activity 销毁 / 面板隐藏）。 */
    void cancel() {
        phase = Phase.Idle;
        vx = 0f;
        vy = 0f;
        settleFrom = null;
        settleTo = null;
    }

    // ------------------------------------------------------------------

    private void startSettleIfNeeded() {
        final Rect target = rect.copy();
        final boolean changed = clampWithMinimumVisible(target);
        if (!changed) {
            return;
        }
        settleFrom = rect.copy();
        settleTo = target;
        settleStartAt = SystemClock.uptimeMillis();
        phase = Phase.Settling;
    }

    /** 保证至少有 56dp 露在屏幕里。返回是否做了调整。 */
    private boolean clampWithMinimumVisible(Rect r) {
        if (screenW <= 0 || screenH <= 0) {
            return false;
        }
        if (fullKeep) {
            final int nx0 = clampInt(r.x, 0, Math.max(0, screenW - r.w));
            final int ny0 = clampInt(r.y, 0, Math.max(0, screenH - r.h));
            if (nx0 == r.x && ny0 == r.y) return false;
            r.x = nx0;
            r.y = ny0;
            return true;
        }
        final int keep = Math.min(56, Math.min(r.w, r.h));
        final int loX = -(r.w - keep);
        final int hiX = screenW - keep;
        final int loY = 0;
        final int hiY = screenH - keep;
        final int nx = clampInt(r.x, loX, Math.max(loX, hiX));
        final int ny = clampInt(r.y, loY, Math.max(loY, hiY));
        if (nx == r.x && ny == r.y) {
            return false;
        }
        r.x = nx;
        r.y = ny;
        return true;
    }

    private void clampInto(Rect r) {
        if (screenW <= 0 || screenH <= 0) {
            return;
        }
        if (fullKeep) {
            r.x = clampInt(r.x, 0, Math.max(0, screenW - r.w));
            r.y = clampInt(r.y, 0, Math.max(0, screenH - r.h));
            return;
        }
        // TRACK 阶段的越界**允许**（阻尼处理），只在整块完全出去时拉回来。
        final int keep = Math.min(56, Math.min(r.w, r.h));
        r.x = clampInt(r.x, -(r.w - keep), screenW - keep);
        r.y = clampInt(r.y, 0, Math.max(0, screenH - keep));
    }

    private static int clampInt(int v, int lo, int hi) {
        if (v < lo) {
            return lo;
        }
        return v > hi ? hi : v;
    }

    private static float clamp01(float v) {
        if (v < 0f) {
            return 0f;
        }
        return v > 1f ? 1f : v;
    }

    /** cubic-bezier(0.23, 1, 0.32, 1) 的近似；吸附只要"不突兀"，不需要精确控制点。 */
    private static float easeOutCubic(float t) {
        final float u = 1f - t;
        return 1f - u * u * u;
    }
}
