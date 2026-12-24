// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
package com.immersive.music.ui;

import android.content.Context;

/**
 * 三形态的**静态定义**：尺寸、命名、可拖性、内容构造。
 *
 * <h2>为什么形态定义放在 dex 侧而不是全部听 native 的</h2>
 *
 * native 的 `src/ui/form.*` 是**绘制与命中**的唯一事实来源（同一份 frame）。
 * 但 constructor 这一层不能由 native 决定：Material 组件必须在 Java 里 new。
 * 所以分工是：
 *
 * <ul>
 *   <li>native：几何（像素矩形）+ 布局树 + 判定（可拖/居中）+ 规格文本；
 *   <li>dex（本类）：**按程序集建真组件**，尺寸用同一套 dp 常量（{@link Tokens}）。
 * </ul>
 *
 * 两边常量在 `tools/test_shell.py` 里逐条比对：任何一边改了另一半没改，测试直接失败。
 *
 * <h2>为什么内容构造是"命令式代码"而不是又一层规格语言</h2>
 *
 * 三种形态的控件集合差异很大（大面板有标签页/开关/列表，单行条只有一行）。
 * 用代码写出来是 3 个短函数、每处都能打断点；用规格语言写则要先扩一个解析器，
 * 再调试"为什么这一行没生效"。规格语言真正有用的地方是**native → dex 传递
 * native 算出来的坐标**，那部分仍然由 {@link SpecModel} 承担。
 */
final class FormState {

    /** 三种形态。 */
    enum Form {
        Bar,
        Medium,
        Large,
        Circle,
        CircleNotify
    }

    private FormState() {}

    /** 小面板是否只画封面（极简 mini）。 */
    private static boolean sBarCoverOnly;

    static void setBarCoverOnly(boolean on) {
        sBarCoverOnly = on;
    }

    /** 上次 buildPanel 中降级的控件个数（诊断用）。 */
    private static int sLastDegraded;

    static int lastDegradedCount() {
        return sLastDegraded;
    }

    /** 规格/日志里的名字 → 形态。 */
    static Form formFromName(String name) {
        if (name == null) {
            return Form.Bar;
        }
        if (name.startsWith("circlenotify") || name.equals("小胶囊提示")) {
            return Form.CircleNotify;
        }
        if (name.startsWith("circle") || name.equals("小胶囊")) {
            return Form.Circle;
        }
        if (name.startsWith("large") || name.equals("大面板")) {
            return Form.Large;
        }
        if (name.startsWith("medium") || name.equals("中面板")) {
            return Form.Medium;
        }
        return Form.Bar;
    }

    /** 形态名（日志/诊断）。 */
    static String nameOf(Form form) {
        switch (form) {
            case Large:
                return "large";
            case Medium:
                return "medium";
            case Circle:
                return "circle";
            case CircleNotify:
                return "circlenotify";
            default:
                return "bar";
        }
    }

    /** 是否可拖：单行条与中面板可拖，大面板固定居中。 */
    static boolean isDraggable(Form form) {
        return form == Form.Bar || form == Form.Medium || form == Form.Circle
                || form == Form.CircleNotify;
    }

    /** 面板圆角：Pill 26dp，Deck/Station 20dp。 */
    static float radiusFor(Form form) {
        if (form == Form.Circle || form == Form.CircleNotify) {
            return circleDiameterDp() / 2f;
        }
        if (form == Form.Bar) {
            return sBarCoverOnly && !UiShell.smallCapsuleMode()
                    ? 12f : Math.max(8f, UiShell.barHeightDp() / 2f);
        }
        return Tokens.RADIUS_LARGE;
    }

    /** 小胶囊直径 = 小面板高度；改小面板高度时胶囊一起变。 */
    static float circleDiameterDp() {
        return Math.max(8f, UiShell.barHeightDp());
    }

    /** 高程（dp）：大面板浮得更高（它是模态级），小窗低一档。 */
    static float elevationFor(Form form) {
        return form == Form.Large ? 6f : 3f;
    }

    /**
     * 算某形态在允许范围内的目标矩形（px）。
     *
     * - 大面板：固定居中，**不**接受拖动后的位置；
     * - 单行条/中面板：优先沿用用户拖到的位置（`drag.rect()`），
     *   首次（`firstLayout`）则用形态的默认位置（顶部 18%）。
     */
    static DragController.Rect rectFor(Form form, DragController drag, boolean firstLayout) {
        final int screenW = screenW(drag);
        final int screenH = screenH(drag);
        final float d = densityOf(drag);
        if (form == Form.CircleNotify) {
            final int size = Math.max(1, Math.round(dp(d, circleDiameterDp())));
            final int ext = Math.max(1, Math.round(dp(d, UiShell.pillNotifyWidthDp())));
            final int w = size + ext;
            final int h = size;
            int x, y;
            if (!firstLayout) {
                x = drag.rect().x;
                y = drag.rect().y;
            } else {
                x = (screenW - w) / 2;
                y = (screenH - h) / 2;
            }
            x = Math.max(0, Math.min(Math.max(0, screenW - w), x));
            y = Math.max(0, Math.min(Math.max(0, screenH - h), y));
            return new DragController.Rect(x, y, w, h);
        }
        if (form == Form.Circle) {
            final int size = Math.max(1, Math.round(dp(d, circleDiameterDp())));
            int x, y;
            if (!firstLayout) {
                x = drag.rect().x;
                y = drag.rect().y;
            } else {
                // 胶囊和单行条共用位置；有保存位置时不要每次回正中央。
                final int bx = UiShell.barHomeX();
                final int by = UiShell.barHomeY();
                if (bx >= 0 && by >= 0) {
                    x = bx;
                    y = by;
                } else {
                    x = (screenW - size) / 2;
                    y = (screenH - size) / 2;
                }
            }
            x = Math.max(0, Math.min(Math.max(0, screenW - size), x));
            y = Math.max(0, Math.min(Math.max(0, screenH - size), y));
            return new DragController.Rect(x, y, size, size);
        }
        if (form == Form.Large) {
            // Station: min(90% 屏宽, 860dp) × min(95% 屏高, 380dp)，固定居中；
            // 高度预算优先给 3 行歌词 + 4 首列表可见。
            final int w = Math.min(Math.round(screenW * Tokens.LARGE_W_FRACTION),
                    Math.round(dp(d, 860f)));
            final int h = Math.min(Math.round(screenH * Tokens.LARGE_H_FRACTION),
                    Math.round(dp(d, 380f)));
            final int cx = (screenW - w) / 2;
            final int cy = (screenH - h) / 2;
            final int keep = Math.min(Math.round(dp(d, 56f)), Math.min(w, h));
            final int loX = -(w - keep);
            final int hiX = Math.max(loX, screenW - keep);
            final int hiY = Math.max(0, screenH - keep);
            int lx = Math.max(loX, Math.min(hiX, cx));
            int ly = Math.max(0, Math.min(hiY, cy));
            return new DragController.Rect(lx, ly, w, h);
        }
        final boolean miniCover = form == Form.Bar && sBarCoverOnly
                && !UiShell.smallCapsuleMode();
        final float wDp = form == Form.Bar
                ? (miniCover ? Tokens.MINI_COVER
                : (UiShell.pillNotifyBar() ? UiShell.pillNotifyWidthDp() : UiShell.barWidthDp()))
                : Tokens.MEDIUM_W;
        final float hDp = form == Form.Bar
                ? (miniCover ? Tokens.MINI_COVER : UiShell.barHeightDp()) : Tokens.MEDIUM_H;
        final float maxW = form == Form.Bar ? 0.68f : 0.78f;
        final int w = Math.min(Math.round(dp(d, wDp)), Math.round(screenW * maxW));
        final int h = Math.min(Math.round(dp(d, hDp)), Math.max(1, screenH));
        int x;
        int y;
        if (!firstLayout) {
            x = drag.rect().x;
            y = drag.rect().y;
        } else if (form == Form.Bar) {
            x = Math.round(dp(d, 16f));
            y = Math.round(dp(d, 14f));
        } else {
            x = (screenW - w) / 2;
            y = (screenH - h) / 2;
        }
        final int keep = Math.min(Math.round(dp(d, 56f)), Math.min(w, h));
        final int loX = -(w - keep);
        final int hiX = Math.max(loX, screenW - keep);
        final int hiY = Math.max(0, screenH - keep);
        x = Math.max(loX, Math.min(hiX, x));
        y = Math.max(0, Math.min(hiY, y));
        return new DragController.Rect(x, y, w, h);
    }

    private static int dp(float density, float value) {
        return Math.round(value * density);
    }

    private static float densityOf(DragController drag) {
        return drag.density() > 0f ? drag.density() : 2f;
    }

    private static int screenW(DragController drag) {
        return drag.screenWidth() > 0 ? drag.screenWidth() : 1080;
    }

    private static int screenH(DragController drag) {
        return drag.screenHeight() > 0 ? drag.screenHeight() : 2400;
    }

    // ------------------------------------------------------------------
    // 内容构造
    // ------------------------------------------------------------------

    /**
     * 按形态建面板内容。
     *
     * 每个控件都经 {@link ComponentFactory}（反射构造 + 失败降级），
     * 所以这里**不会**因为某个组件不存在而抛异常；最差情况是整块面板变成
     * 自绘的，并且顶部有一条可见的降级提示。
     */    /**
     * 按形态建面板：**结构**由本函数决定，**数据**由 {@link UiState} 决定。
     *
     * 返回 {@link PanelView}，里面登记了那几个"会被数据改"的控件角色。
     * 调用方拿到后可以反复 {@code bind}，而不必重建视图树（理由见 PanelView）。
     */
    static PanelView buildPanel(Context ctx, Form form, UiState state) {
        ComponentFactory.resetCounters();
        sLastDegraded = 0;

        // 旧 C++ 自绘排版的 Android View 重写（LegacyLayout）：先试它；
        // 出异常/不支持就退回下面那套朋友壳层的旧布局，保证永远有界面。
        try {
            final PanelView legacy = LegacyLayout.build(ctx, form, state);
            if (legacy != null) {
                return legacy;
            }
        } catch (Throwable t) {
            Native.log("LegacyLayout.build 失败，回退旧布局: " + t);
        }

        final PanelView fallback = FallbackPanelLayout.build(ctx, form, state);
        sLastDegraded = ComponentFactory.failureCount();
        return fallback;
    }

    static void bind(PanelView view, UiState state) {
        PanelBinder.bind(view, state);
    }
}
