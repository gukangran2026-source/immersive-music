// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
package com.immersive.music.ui;

/**
 * 形态切换（bar ↔ medium ↔ large）的容器变换动效。
 *
 * <h2>为什么是"容器变换"而不是"旧面板消失 + 新面板出现"</h2>
 *
 * ui-design-kit 决策链：变形（morph）的正当理由是**状态指示**——"同一个东西
 * 变大，不是两个东西切换"。两个面板交叉淡入淡出会让用户以为打开了新窗口，
 * 空间连续性丢失；而同一块容器改尺寸，用户天然理解"它展开了"。
 *
 * <h2>只动四件事</h2>
 *
 * `x` / `y` / `width` / `height`（加上圆角、高程的插值）。**不动**内容：
 * 子控件由各自布局重算位置，不参与插值——给每个子控件做单独的关键帧动画
 * 会让 60fps 预算里塞进几十个动画器，而且在低端机上必然掉帧。
 *
 * <h2>曲线与时长</h2>
 *
 * `MotionClass::Morph`：300ms，ease-in-out（`cubic-bezier(0.77, 0, 0.175, 1)`）。
 * 依据见 `src/ui/motion.hpp` 的注释与 `docs/DESIGN.md §4.2`：屏幕内移动/变形
 * 用 ease-in-out（起点终点都在视野内，两端都该稳），300ms 是"下拉/选择器
 * 150–250ms"上界的放宽——迷你条→面板同时改尺寸与位置，比单纯下拉复杂。
 *
 * <h2>可被打断</h2>
 *
 * 用户在动画途中又点了一次（bar → medium → large），必须从**当前几何**接着走，
 * 而不是从 bar 重新开始。`retarget()` 就是这个语义：保留进度、换目标。
 */
final class TransformAnimator {

    /** 缓动：与 native `kEaseInOut` 同一条曲线。用二分法求 t，不做近似。 */
    static final float EASE_X1 = 0.77f;
    static final float EASE_Y1 = 0.0f;
    static final float EASE_X2 = 0.175f;
    static final float EASE_Y2 = 1.0f;

    private boolean running;
    private long startAt;
    private int durationMs;
    private float fromX;
    private float fromY;
    private float fromW;
    private float fromH;
    private float fromRadius;
    private float fromElevation;
    private float toX;
    private float toY;
    private float toW;
    private float toH;
    private float toRadius;
    private float toElevation;
    private float currentX;
    private float currentY;
    private float currentW;
    private float currentH;
    private float currentRadius;
    private float currentElevation;
    private int generation;

    /** 几何快照。 */
    static final class Box {
        float x;
        float y;
        float w;
        float h;
        float radius;
        float elevation;

        Box set(float x, float y, float w, float h, float radius, float elevation) {
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
            this.radius = radius;
            this.elevation = elevation;
            return this;
        }

        Box copy() {
            return new Box().set(x, y, w, h, radius, elevation);
        }
    }

    boolean isRunning() {
        return running;
    }

    int generation() {
        return generation;
    }

    /** 当前插值结果（动画中可直接用于 setLayoutParams / 圆角 / 高程）。 */
    Box current() {
        return new Box().set(currentX, currentY, currentW, currentH, currentRadius,
                currentElevation);
    }

    /** 直接从 `from` 跳到 `to`（无动画）：首次挂载与"关掉动效"时用。 */
    void jump(Box to) {
        running = false;
        toX = to.x;
        toY = to.y;
        toW = to.w;
        toH = to.h;
        toRadius = to.radius;
        toElevation = to.elevation;
        currentX = toX;
        currentY = toY;
        currentW = toW;
        currentH = toH;
        currentRadius = toRadius;
        currentElevation = toElevation;
        generation++;
    }

    /**
     * 开始一段动画。
     *
     * @param from     起始几何（通常取 {@link #current()}）
     * @param to       目标几何
     * @param nowMs    当前时刻
     * @param durationMs 时长；<=0 表示直接跳到目标（系统要求移除动画）
     */
    void start(Box from, Box to, long nowMs, int durationMs) {
        if (durationMs <= 0 || sameBox(from, to)) {
            jump(to);
            return;
        }
        fromX = from.x;
        fromY = from.y;
        fromW = from.w;
        fromH = from.h;
        fromRadius = from.radius;
        fromElevation = from.elevation;
        toX = to.x;
        toY = to.y;
        toW = to.w;
        toH = to.h;
        toRadius = to.radius;
        toElevation = to.elevation;
        startAt = nowMs;
        this.durationMs = durationMs;
        running = true;
        generation++;
    }

    /**
     * 中途换目标：从**当前插值结果**开始，向新目标走满一整段时长。
     *
     * 为什么不缩短时长：打断时剩余距离通常远小于原距离，用满时长会让末段
     * 极慢（像卡住）；但缩短又会让"最后一下"特别急。M3 的做法是保持时长、
     * 用 ease-in-out 的形状吃掉速度差——这里照做。
     */
    void retarget(Box to, long nowMs) {
        if (!running) {
            jump(to);
            return;
        }
        Box from = current();
        start(from, to, nowMs, durationMs);
    }

    /**
     * 推进。
     *
     * @return 是否仍在动（true = 需要下一帧）
     */
    boolean tick(long nowMs) {
        if (!running) {
            return false;
        }
        final float p = (nowMs - startAt) / (float) durationMs;
        if (p >= 1f) {
            running = false;
            currentX = toX;
            currentY = toY;
            currentW = toW;
            currentH = toH;
            currentRadius = toRadius;
            currentElevation = toElevation;
            return false;
        }
        final float t = clamp01(p);
        final float e = easeInOut(t);
        currentX = lerp(fromX, toX, e);
        currentY = lerp(fromY, toY, e);
        currentW = lerp(fromW, toW, e);
        currentH = lerp(fromH, toH, e);
        currentRadius = lerp(fromRadius, toRadius, e);
        currentElevation = lerp(fromElevation, toElevation, e);
        return true;
    }

    /** 取消：直接落终态（面板隐藏 / Activity 销毁）。 */
    void finish() {
        running = false;
        currentX = toX;
        currentY = toY;
        currentW = toW;
        currentH = toH;
        currentRadius = toRadius;
        currentElevation = toElevation;
    }

    // ------------------------------------------------------------------

    private static boolean sameBox(Box a, Box b) {
        return a.x == b.x && a.y == b.y && a.w == b.w && a.h == b.h;
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }

    private static float clamp01(float v) {
        if (v < 0f) {
            return 0f;
        }
        return v > 1f ? 1f : v;
    }

    /**
     * `cubic-bezier(0.77, 0, 0.175, 1)` 求值。
     *
     * 先二分求参数 t 使 x(t) == x（牛顿迭代在这条曲线的陡峭段会越过区间，
     * 二分 24 次足够到 1e-7 —— native 侧的独立求解器给出 x=0.5 → 0.5960，
     * 本实现的断言就锁在这个值上）。
     */
    static float easeInOut(float x) {
        if (x <= 0f) {
            return 0f;
        }
        if (x >= 1f) {
            return 1f;
        }
        float lo = 0f;
        float hi = 1f;
        float param = 0.5f;
        for (int i = 0; i < 24; i++) {
            param = (lo + hi) / 2f;
            final float cx = bezier(param, EASE_X1, EASE_X2);
            if (cx < x) {
                lo = param;
            } else {
                hi = param;
            }
        }
        return bezier((lo + hi) / 2f, EASE_Y1, EASE_Y2);
    }

    private static float bezier(float t, float p1, float p2) {
        final float u = 1f - t;
        return 3f * u * u * t * p1 + 3f * u * t * t * p2 + t * t * t;
    }
}
