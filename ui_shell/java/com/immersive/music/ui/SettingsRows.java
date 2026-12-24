// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
package com.immersive.music.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.HashMap;
import static com.immersive.music.ui.LegacyLayout.*;
import static com.immersive.music.ui.LayoutKit.*;

final class SettingsRows {
    private SettingsRows() {}

    // 设置分组折叠状态在本次进程内记住；重建面板后不丢。
    private static final HashMap<String, Boolean> sCollapsedGroups = new HashMap<>();
    private static final HashMap<View, ValueAnimator> sGroupAnimators = new HashMap<>();
    /** 可折叠分组：返回内容容器，标题行负责展开/收起。 */
    static LinearLayout addCollapsibleGroup(LinearLayout parent, final Context ctx,
                                                    final String key, String title,
                                                    boolean defaultCollapsed) {
        final boolean collapsed = sCollapsedGroups.containsKey(key)
                ? sCollapsedGroups.get(key) : defaultCollapsed;
        final LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        final TextView tv = label(ctx, title, 11f, C_TEXT_MUTED, true);
        header.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        final IconView chev = new IconView(ctx,
                collapsed ? "chevron-right" : "chevron-down",
                C_TEXT_MUTED, 0, D(ctx, 14f));
        chev.setClickable(false);
        header.addView(chev, new LinearLayout.LayoutParams(D(ctx, 16f), D(ctx, 16f)));
        header.setPadding(D(ctx, 2f), 0, D(ctx, 2f), 0);
        final LinearLayout content = new LinearLayout(ctx);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(D(ctx, 8f), D(ctx, 6f), D(ctx, 8f), D(ctx, 6f));
        // 展开内容的淡描边：把一组设置收进同一个视觉容器，避免归属不清。
        content.setBackground(bgStroke(0x00000000, D(ctx, 10f), C_LINE, D(ctx, 0.8f)));
        content.setVisibility(collapsed ? View.GONE : View.VISIBLE);
        final LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 30f));
        hlp.topMargin = D(ctx, 10f);
        parent.addView(header, hlp);
        parent.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        clickRun(header, new Runnable() {
            @Override public void run() {
                final ValueAnimator old = sGroupAnimators.remove(content);
                if (old != null) old.cancel();
                final boolean expanded = content.getVisibility() == View.VISIBLE;
                final boolean nowCollapsed = expanded;
                sCollapsedGroups.put(key, nowCollapsed);
                chev.setIcon(expanded ? "chevron-right" : "chevron-down");
                final int start = expanded ? content.getHeight() : 0;
                final int target;
                if (expanded) {
                    target = 0;
                } else {
                    final int width = content.getWidth() > 0 ? content.getWidth()
                            : Math.max(0, parent.getWidth() - parent.getPaddingLeft()
                                    - parent.getPaddingRight());
                    content.measure(
                            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                    target = content.getMeasuredHeight();
                    content.getLayoutParams().height = 0;
                    content.setVisibility(View.VISIBLE);
                    content.requestLayout();
                }
                final ValueAnimator anim = ValueAnimator.ofInt(start, target);
                anim.setDuration(190L);
                anim.setInterpolator(new android.view.animation.DecelerateInterpolator());
                anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                    @Override public void onAnimationUpdate(ValueAnimator a) {
                        content.getLayoutParams().height = (Integer) a.getAnimatedValue();
                        content.requestLayout();
                    }
                });
                anim.addListener(new android.animation.AnimatorListenerAdapter() {
                    @Override public void onAnimationEnd(android.animation.Animator a) {
                        sGroupAnimators.remove(content);
                        final ViewGroup.LayoutParams lp = content.getLayoutParams();
                        lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                        content.setLayoutParams(lp);
                        content.setVisibility(nowCollapsed ? View.GONE : View.VISIBLE);
                        content.requestLayout();
                    }
                });
                sGroupAnimators.put(content, anim);
                anim.start();
            }
        });
        return content;
    }

    static void addGroupTitle(LinearLayout parent, Context ctx, String text) {
        final TextView tv = label(ctx, text, 11f, C_TEXT_MUTED, true);
        final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = D(ctx, 10f);
        lp.bottomMargin = D(ctx, 2f);
        parent.addView(tv, lp);
    }

    static void addSwitchRow(LinearLayout parent, Context ctx, String title,
                                     String action, boolean on) {
        final LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        final TextView tv = label(ctx, title, 13f, C_TEXT, false);
        row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final ToggleSwitch sw = new ToggleSwitch(ctx, action, on);
        row.addView(sw, new LinearLayout.LayoutParams(D(ctx, 48f), D(ctx, 44f)));
        parent.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 48f)));
    }

    static View colorSwatch(Context ctx, int color, boolean selected,
                                    final String action) {
        final FrameLayout box = new FrameLayout(ctx);
        if (selected) {
            box.setBackground(bgStroke(mix(C_RAISE, color, 0.16f), D(ctx, 16f),
                    C_ACCENT, D(ctx, 1.2f)));
        }
        final View dot = new View(ctx);
        dot.setBackground(circleBg(color));
        box.addView(dot, new FrameLayout.LayoutParams(
                D(ctx, 28f), D(ctx, 28f), Gravity.CENTER));
        click(box, action);
        return box;
    }

    static void updateColorPreview(View preview, int hue, int sat) {
        try {
            final int seed = android.graphics.Color.HSVToColor(new float[]{
                    Math.max(0, Math.min(359, hue)),
                    Math.max(MonetPalette.MANUAL_MIN_SAT, Math.min(100, sat)) / 100f,
                    0.90f});
            preview.setBackground(bg(MonetPalette.accentForSeed(seed),
                    D(preview.getContext(), 14f)));
        } catch (Throwable ignored) {
        }
    }

    static String choiceGroup(String action) {
        if (action.startsWith("font.")) return "font";
        if (action.startsWith("float.font")) return "float.font";
        final int eq = action == null ? -1 : action.indexOf('=');
        return eq > 0 ? action.substring(0, eq) : (action == null ? "" : action);
    }

    /** 选择行原地刷新：避免设置页整页重建造成文字闪一下。 */
    static void refreshChoiceGroup(View root, String group, String selectedAction) {
        if (root == null) return;
        final Object tag = root.getTag();
        if (tag instanceof String && ((String) tag).startsWith("choice|")) {
            final String[] p = ((String) tag).split("\\|", 3);
            if (p.length == 3 && p[1].equals(group) && root instanceof ViewGroup) {
                final ViewGroup row = (ViewGroup) root;
                final boolean sel = p[2].equals(selectedAction);
                if (row.getChildCount() > 0 && row.getChildAt(0) instanceof TextView) {
                    final TextView tv = (TextView) row.getChildAt(0);
                    tv.setTextColor(sel ? C_ACCENT : C_TEXT);
                    tv.setTypeface(android.graphics.Typeface.DEFAULT,
                            sel ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
                }
                if (row.getChildCount() > 1 && row.getChildAt(1) instanceof IconView) {
                    ((IconView) row.getChildAt(1)).setInk(sel ? C_ACCENT : C_TEXT_MUTED);
                    row.getChildAt(1).setAlpha(sel ? 1f : 0f);
                }
            }
        }
        if (root instanceof ViewGroup) {
            final ViewGroup g = (ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) refreshChoiceGroup(g.getChildAt(i), group, selectedAction);
        }
    }

    static void updateSmallModeVisibility(View root, boolean capsule) {
        if (root == null) return;
        final Object tag = root.getTag();
        if ("mode:small".equals(tag)) root.setVisibility(capsule ? View.GONE : View.VISIBLE);
        if ("mode:capsule".equals(tag)) root.setVisibility(capsule ? View.VISIBLE : View.GONE);
        if ("mode:medtime".equals(tag)) root.setVisibility(UiShell.medCollapseOn() ? View.VISIBLE : View.GONE);
        if (root instanceof ViewGroup) {
            final ViewGroup g = (ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) updateSmallModeVisibility(g.getChildAt(i), capsule);
        }
    }

    static void addChoiceRow(LinearLayout parent, final Context ctx, String title,
                                     final String action, boolean selected) {
        final LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        final TextView tv = label(ctx, title, 13f, selected ? C_ACCENT : C_TEXT, selected);
        tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final IconView check = new IconView(ctx, "check",
                selected ? C_ACCENT : C_TEXT_MUTED, 0, D(ctx, 15f));
        check.setAlpha(selected ? 1f : 0f);
        check.setClickable(false);
        row.addView(check, new LinearLayout.LayoutParams(D(ctx, 18f), D(ctx, 18f)));
        row.setPadding(D(ctx, 2f), 0, D(ctx, 2f), 0);
        final String group = choiceGroup(action);
        row.setTag("choice|" + group + "|" + action);
        clickRun(row, new Runnable() {
            @Override public void run() {
                refreshChoiceGroup(row.getRootView(), group, action);
                UiShell.dispatchAction(action);
            }
        });
        parent.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 44f)));
    }

    static void addActionRow(final LinearLayout parent, final Context ctx, String title,
                                     final String action) {
        final LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        final TextView tv = label(ctx, title, 13f, C_TEXT, false);
        row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final IconView chev = new IconView(ctx, "chevron-right", C_TEXT_MUTED, 0, D(ctx, 16f));
        chev.setClickable(false);
        row.addView(chev, new LinearLayout.LayoutParams(D(ctx, 16f), D(ctx, 16f)));
        row.setPadding(D(ctx, 2f), 0, D(ctx, 2f), 0);
        click(row, action);
        parent.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 48f)));
    }

    interface OpacitySetter {
        void onOpacity(int pct, boolean committed);
    }

    interface IntSetter {
        void onValue(int v, boolean committed);
    }

    static void addIntSlider(Context ctx, LinearLayout body, final String title,
                                     final int cur, final int min, final int max,
                                     final String suffix, final IntSetter setter) {
        final LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        final LinearLayout head = new LinearLayout(ctx);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        final TextView name = label(ctx, title, 13f, C_TEXT, false);
        head.addView(name, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView value = label(ctx, cur + suffix, 12f, C_TEXT_DIM, true);
        value.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        head.addView(value, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(head, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 24f)));
        final int init = Math.round((cur - min) * 100f / Math.max(1, max - min));
        final ComponentFactory.CanvasProgress bar =
                new ComponentFactory.CanvasProgress(ctx, false, init);
        bar.setBarHeightPx(D(ctx, 4f));
        bar.setTicks(false);
        bar.setShowThumb(true);
        bar.setSeekListener(new ComponentFactory.CanvasProgress.SeekListener() {
            @Override public void onSeek(int percent, boolean committed) {
                final int v = min + Math.round(percent * (max - min) / 100f);
                value.setText(v + suffix);
                setter.onValue(v, committed);
            }
        });
        box.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 36f)));
        final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = D(ctx, 2f);
        lp.bottomMargin = D(ctx, 2f);
        body.addView(box, lp);
    }

    static void addSliderRow(LinearLayout parent, final Context ctx, final String key, int value) {
        final LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        final TextView tv = label(ctx, UiShell.worldLabelText(key, value), 12f, C_TEXT_DIM, false);
        box.addView(tv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        final ComponentFactory.CanvasProgress sl =
                new ComponentFactory.CanvasProgress(ctx, false, value);
        sl.setBarHeightPx(D(ctx, 4f));
        sl.setTicks(false);
        sl.setShowThumb(true);
        sl.setSeekListener(new ComponentFactory.CanvasProgress.SeekListener() {
            @Override
            public void onSeek(int percent, boolean committed) {
                tv.setText(Lang.t(UiShell.worldLabelText(key, percent)));
                UiShell.worldSliderChanged(key, percent, committed);
            }
        });
        box.addView(sl, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 44f)));
        final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = D(ctx, 4f);
        lp.bottomMargin = D(ctx, 2f);
        parent.addView(box, lp);
    }

    static void addLayerOpacity(Context ctx, LinearLayout body, String title, int pct, OpacitySetter setter) {
        addIntSlider(ctx, body, title, pct, 35, 100, "%", setter::onOpacity);
    }
}
