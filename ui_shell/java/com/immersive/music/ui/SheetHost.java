// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
package com.immersive.music.ui;

import android.content.Context;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import static com.immersive.music.ui.LegacyLayout.*;
import static com.immersive.music.ui.LayoutKit.*;

final class SheetHost {
    private SheetHost() {}

    /** 上一次构建时的滑层类型：同一滑层因设置项/取色/语言重建时不重播展开动画。 */
    private static String sLastSheetKind = null;
    private static int sQueueSheetLastView = -2;
    static void resetSheetTracking() {
        sLastSheetKind = null;
        sQueueSheetLastView = -2;
        SheetRoutes.clear();
    }

    static void addSheets(final Context ctx, final FrameLayout root, final PanelView out,
                                  final FormState.Form form, final UiState state,
                                  int pw, int ph) {
        String kind = SheetRoutes.current(state);
        if (kind == null) {
            resetSheetTracking();
            sQueueSheetLastView = -2;
            return;
        }
        if (!"queue".equals(kind)) {
            sQueueSheetLastView = -2;
        }
        // 同一滑层因语言/取色/数值更新重建时不重播「从右侧滑入」；真正从关闭到打开
        // 或切换到另一个滑层时才做展开动画。
        final String prevKind = sLastSheetKind;
        final boolean animateIn = !kind.equals(sLastSheetKind);
        sLastSheetKind = kind;
        addSheet(ctx, root, out, form, state, pw, ph, kind, animateIn, prevKind);
    }

    /** 滑层遮罩：单独记录卡片，用于滑层区域透明度（与主内容区分开）。 */
    static final class SheetOverlay extends FrameLayout {
        View card;
        SheetOverlay(Context c) { super(c); }
    }

    static boolean isSheetOverlay(View v) { return v instanceof SheetOverlay; }

    /** 滑层区域只调卡片内容 alpha；遮罩仍负责把底下内容压暗。 */
    static void applySheetAlpha(View v, float alpha) {
        if (!(v instanceof SheetOverlay)) return;
        final SheetOverlay o = (SheetOverlay) v;
        final float a = Math.max(0f, Math.min(1f, alpha));
        // 只动滑层卡片本身；遮罩/面板外区域绝不跟随滑层透明度变化。
        if (o.card != null) o.card.setAlpha(a);
    }

    private static void addSheet(final Context ctx, final FrameLayout root, final PanelView out,
                                 final FormState.Form form, final UiState state,
                                 int pw, int ph, final String kind, final boolean animateIn,
                                 final String prevKind) {
        final nightdeck.navigation.Pages.Page<SheetRoutes.Scope> page = SheetRoutes.pages.get(kind);
        final nightdeck.animation.UiMotion motion = new nightdeck.animation.UiMotion();
        final boolean settingsFlow = prevKind != null && animateIn
                && SheetRoutes.inSettings(prevKind) && SheetRoutes.inSettings(kind);
        final boolean returnToSettings = state.settingsPageOpen && page.settingsChild;
        final SheetOverlay overlay = new SheetOverlay(ctx);
        overlay.setBackground(bg(0x99000000, D(ctx, form == FormState.Form.Bar ? 26f : 20f)));
        overlay.setClickable(true);

        final int cardW = Math.min(D(ctx, 360f), Math.max(D(ctx, 200f), pw - D(ctx, 24f)));
        final int cardH = Math.max(D(ctx, 120f), ph - D(ctx, 16f));
        final LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(bgStroke(0xFF1B1611, D(ctx, 16f), C_LINE, D(ctx, 0.8f)));
        card.setClickable(true);
        final FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(cardW, cardH,
                Gravity.END | Gravity.TOP);
        clp.rightMargin = D(ctx, 8f);
        clp.topMargin = D(ctx, 8f);
        overlay.addView(card, clp);
        overlay.card = card;

        final String title = page.title;
        final String closeIcon = page.icon;
        final View.OnClickListener dismiss = ignored -> {
            if (returnToSettings) UiShell.dispatchAction(page.close);
            else motion.exit(overlay, card, page.style, () -> UiShell.dispatchAction(page.close));
        };
        final LinearLayout head = new LinearLayout(ctx);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(D(ctx, 16f), D(ctx, 6f), D(ctx, 4f), 0);
        final TextView htv = label(ctx, title, 15f, C_TEXT, true);
        if ("queue".equals(kind) && state != null && state.queueViewIdx >= 0
                && state.queueViewIdx < state.queueNames.length) {
            htv.setText(state.queueNames[state.queueViewIdx]);
        }
        htv.setSingleLine(true);
        htv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        head.addView(htv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        if ("lyrics".equals(kind)) {
            final IconView tr = new IconView(ctx, "translate",
                    state != null && state.lyricTransOn ? C_ACCENT : C_TEXT_DIM, 0, D(ctx, 18f));
            tr.setClickable(true);
            tr.setContentDescription(Lang.t("翻译"));
            click(tr, "lyric.trans.toggle");

            head.addView(tr, new LinearLayout.LayoutParams(D(ctx, 44f), D(ctx, 44f)));
            final IconView ro = new IconView(ctx, "romanization",
                    state != null && state.lyricRomaOn ? C_ACCENT : C_TEXT_DIM, 0, D(ctx, 18f));
            ro.setClickable(true);
            ro.setContentDescription(Lang.t("罗马音"));
            click(ro, "lyric.roma.toggle");

            head.addView(ro, new LinearLayout.LayoutParams(D(ctx, 44f), D(ctx, 44f)));
        }
        final IconView close = new IconView(ctx, closeIcon, C_TEXT_DIM, 0, D(ctx, 18f));
        close.setOnClickListener(dismiss);
        close.setClickable(true);
        pressAnim(close);
        close.setContentDescription(Lang.t("关闭"));
        head.addView(close, new LinearLayout.LayoutParams(D(ctx, 44f), D(ctx, 44f)));
        card.addView(head, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 48f)));

        if ("lyrics".equals(kind)) {
            page.content.render(new SheetRoutes.Scope(ctx, card, state, out));
        } else {
            final PositionScroll sv = new PositionScroll(ctx);
            sv.showPage("sheet:" + kind + ("queue".equals(kind) ? ":" + state.queueViewIdx : ""));
            sv.setVerticalScrollBarEnabled(false);
            sv.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
            sv.setFillViewport(true);
            final LinearLayout body = new LinearLayout(ctx);
            body.setOrientation(LinearLayout.VERTICAL);
            body.setPadding(D(ctx, 14f), D(ctx, 4f), D(ctx, 14f), D(ctx, 14f));
            sv.addView(body, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            card.addView(sv, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            page.content.render(new SheetRoutes.Scope(ctx, body, state, out));
            if ("queue".equals(kind)) {
                final int qv = state.queueViewIdx;
                final boolean animateView = sQueueSheetLastView != -2 && sQueueSheetLastView != qv;
                sQueueSheetLastView = qv;
                if (animateView) {
                    // 队列列表 ↔ 队列歌曲列表：内容视口轻滑+淡入（标题、返回行和页签不跟着动）。
                    nightdeck.animation.UiMotion.content(sv, qv >= 0);
                }
            }
            if (settingsFlow) {
                // 与队列面板点 Default 进入子页相同：标题/卡片不动，只让内容视口轻滑+淡入。
                nightdeck.animation.UiMotion.content(sv, page.settingsChild && !SheetRoutes.returning);
            }
        }

        overlay.setOnClickListener(dismiss);
        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View ignored) {
                // 吸收卡片内部空白处的点击，避免误关滑层
            }
        });
        root.addView(overlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (animateIn && !settingsFlow) motion.enter(overlay, card, cardW, page.style);
        SheetRoutes.returning = false;
    }
}
