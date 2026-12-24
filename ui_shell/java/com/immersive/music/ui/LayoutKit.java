// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
package com.immersive.music.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import static com.immersive.music.ui.LegacyLayout.*;

final class LayoutKit {
    private LayoutKit() {}

    static String b64Name(String s) {
        try {
            return android.util.Base64.encodeToString((s == null ? "" : s).getBytes("UTF-8"),
                    android.util.Base64.NO_WRAP);
        } catch (Throwable t) {
            return "";
        }
    }

    static int D(Context ctx, float dp) {
        return Tokens.dp(ctx, dp);
    }

    static int SP(Context ctx, float sp) {
        return Tokens.sp(ctx, sp);
    }

    static int panelColor(UiState st) {
        // 整块面板透明度由 UiShell 的 panel.setAlpha() 统一施加；这里背景保持不透明，
        // 避免"背景 85% × 整块 85% = 72%"的双重变淡和定义混乱。
        return C_PANEL;
    }

    static GradientDrawable bg(int color, int radiusPx) {
        final GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radiusPx);
        return g;
    }

    static GradientDrawable bgRightRounded(int color, int radiusPx) {
        final GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadii(new float[]{0f, 0f, radiusPx, radiusPx,
                radiusPx, radiusPx, 0f, 0f});
        return g;
    }

    static GradientDrawable bgStroke(int color, int radiusPx, int strokeColor, int strokePx) {
        final GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radiusPx);
        g.setStroke(Math.max(1, strokePx), strokeColor);
        return g;
    }

    static GradientDrawable circleBg(int color) {
        final GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        return g;
    }

    static TextView label(Context ctx, String text, float spSize, int color, boolean bold) {
        final TextView tv = new TextView(ctx);
        tv.setText(Lang.t(text == null ? "" : text));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, SP(ctx, spSize));
        tv.setTextColor(color);
        tv.setIncludeFontPadding(false);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    /** 用户数据（队列名、歌名）不做语言替换，避免英文界面把歌名里的中文词典词改掉。 */
    static TextView labelRaw(Context ctx, String text, float spSize, int color, boolean bold) {
        final TextView tv = label(ctx, "", spSize, color, bold);
        tv.setText(text == null ? "" : text);
        return tv;
    }

    static void place(ViewGroup parent, View v, int x, int y, int w, int h) {
        final FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Math.max(1, w), Math.max(1, h));
        lp.leftMargin = x;
        lp.topMargin = y;
        lp.gravity = Gravity.TOP | Gravity.START;
        parent.addView(v, lp);
        if (parent instanceof HotFrame) ((HotFrame) parent).register(v, x, y, w, h);
    }

    static void placeWrap(ViewGroup parent, View v, int x, int y, int h) {
        final FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, h);
        lp.leftMargin = x;
        lp.topMargin = y;
        lp.gravity = Gravity.TOP | Gravity.START;
        parent.addView(v, lp);
    }

    static void addChild(ViewGroup parent, View v, int x, int y, int w, int h) {
        final FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Math.max(1, w), Math.max(1, h));
        lp.leftMargin = x;
        lp.topMargin = y;
        lp.gravity = Gravity.TOP | Gravity.START;
        parent.addView(v, lp);
    }

    static void pressAnim(View v) { nightdeck.animation.UiMotion.press(v); }

    static void click(View v, String action) {
        clickRun(v, () -> UiShell.dispatchAction(action));
    }

    static void clickRun(View v, Runnable task) {
        v.setClickable(true);
        v.setOnClickListener(ignored -> task.run());
        pressAnim(v);
    }

    static IconView icon(Context ctx, String name, int ink, int disc,
                                 float viewDp, float iconDp, String action, String desc) {
        final IconView v = new IconView(ctx, name, ink, disc, D(ctx, iconDp));
        if (action != null) {
            click(v, action);
            if (desc != null) v.setContentDescription(Lang.t(desc));
        }
        return v;
    }

    /** 工具按钮：图标 + 可选文字，整体可点。 */
    static LinearLayout toolButton(final Context ctx, String iconName, String text,
                                           final String action, String desc) {
        final LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        final IconView iv = new IconView(ctx, iconName, C_TEXT_DIM, 0, D(ctx, 18f));
        iv.setClickable(false);
        box.addView(iv, new LinearLayout.LayoutParams(D(ctx, 18f), D(ctx, 18f)));
        if (text != null && text.length() > 0) {
            final TextView tv = label(ctx, text, 10.5f, C_TEXT_DIM, false);
            tv.setGravity(Gravity.CENTER);
            final LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.topMargin = D(ctx, 3f);
            box.addView(tv, tlp);
        }
        click(box, action);
        if (desc != null) box.setContentDescription(Lang.t(desc));
        return box;
    }

    static View textButton(final Context ctx, String text, final String action,
                                   boolean primary) {
        final TextView tv = label(ctx, text, 12f, primary ? C_ACCENT_INK : C_TEXT, primary);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(D(ctx, 12f), 0, D(ctx, 12f), 0);
        tv.setBackground(bg(primary ? C_ACCENT : C_RAISE, D(ctx, 10f)));
        click(tv, action);
        return tv;
    }
}
