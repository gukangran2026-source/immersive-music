// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
package com.immersive.music.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Space;
import android.widget.TextView;

/**
 * 组件工厂：按 {@link SpecModel} 把每个控件造成**真实 Material 组件**，
 * 造不出来就降级到自绘 Canvas，并且**把降级写在面板上**（不是只写日志）。
 *
 * <h2>为什么一律走反射构造（这是本次最反直觉的约束）</h2>
 *
 * t2 实测结论：启动器 1.7.3 的 dex 是 R8 产物，Material 组件的构造器面被裁过——
 * `MaterialButton` 缺 `(Context)` 单参构造器，`SwitchMaterial`/`LinearProgressIndicator`
 * 的直接 `new X(ctx)` 会在构造期或首次 measure 期抛 NPE/ClassCastException。
 * 而 `(Context, AttributeSet)` + `attrs = null` 这条路实测四个组件全部可用。
 *
 * 所以本类的**唯一**构造路径是 {@link #newMaterial(String, Context)}。
 * 绝不写 `new MaterialButton(ctx)` —— 那会在点击/布局期杀进程，而且崩溃栈
 * 看起来像是我们自己的代码。
 *
 * <h2>正在被 R8 裁掉的类怎么办</h2>
 *
 * `Class.forName` 失败 / 构造器缺失 / 构造抛异常 / 首次 measure 抛异常，
 * 四种情况**全部**降级。降级不是"静默兜底"：
 *
 * <ul>
 *   <li>每个控件记一条带组件名的日志（`ComponentFactory: <kind> 降级 — <原因>`）；
 *   <li>面板顶部会出现一条**可见的**警告条（"真实 M3 组件不可用，已降级为自绘"），
 *       除非 {@link #setDegradationBanner(boolean)} 关掉。
 * </ul>
 *
 * 后者是刻意加的：只写日志的话，出问题的人永远不知道"为什么这个面板看起来
 * 像上个世代"。白屏是最差的结果，静默降级是第二差。
 */
final class ComponentFactory {

    /** 真实组件构造失败的四种原因（日志与诊断快照都要用它）。 */
    enum Failure {
        None("ok"),
        ClassMissing("class-missing"),
        CtorMissing("ctor-missing"),
        CtorThrew("ctor-threw"),
        MeasureThrew("measure-threw");

        final String tag;

        Failure(String tag) {
            this.tag = tag;
        }
    }

    /** Material 类名（只用**实测存在**的那些，见 t1 §1）。 */
    private static final String CLS_CARD = "com.google.android.material.card.MaterialCardView";
    private static final String CLS_BUTTON = "com.google.android.material.button.MaterialButton";
    private static final String CLS_SWITCH = "com.google.android.material.switchmaterial.SwitchMaterial";
    private static final String CLS_PROGRESS =
            "com.google.android.material.progressindicator.LinearProgressIndicator";
    private static final String CLS_TABS = "com.google.android.material.tabs.TabLayout";
    private static final String CLS_CHIP = "com.google.android.material.chip.Chip";

    /**
     * 是否在面板上显示降级警告条。默认 **true**：
     * 一个看起来像 M3 其实不是的面板比一条诚实的警告更糟。
     */
    private static boolean sBanner = true;

    /** 本次进程内各组件成功/失败计数，供诊断快照。 */
    private static final java.util.Map<String, Integer> sOkCounts =
            new java.util.HashMap<String, Integer>();
    private static final java.util.Map<String, Integer> sFailCounts =
            new java.util.HashMap<String, Integer>();

    private ComponentFactory() {}

    static void setDegradationBanner(boolean show) {
        sBanner = show;
    }

    static boolean bannerEnabled() {
        return sBanner;
    }

    /** @return 诊断串，如 `card=ok/0 button=ok/1 switch=class-missing/1`。 */
    static String describe() {
        StringBuilder sb = new StringBuilder();
        for (java.util.Map.Entry<String, Integer> e : sOkCounts.entrySet()) {
            Integer fail = sFailCounts.get(e.getKey());
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(e.getKey()).append("=ok/").append(fail == null ? "0" : fail.toString());
        }
        for (java.util.Map.Entry<String, Integer> e : sFailCounts.entrySet()) {
            if (sOkCounts.containsKey(e.getKey())) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(e.getKey()).append("=fail/").append(e.getValue());
        }
        return sb.length() == 0 ? "-" : sb.toString();
    }

    /** 本批构造里失败（降级）的总次数。 */
    static int failureCount() {
        int n = 0;
        for (java.util.Map.Entry<String, Integer> e : sFailCounts.entrySet()) {
            n += e.getValue().intValue();
        }
        return n;
    }

    static void resetCounters() {
        sOkCounts.clear();
        sFailCounts.clear();
    }

    private static void count(String kind, boolean ok) {
        java.util.Map<String, Integer> map = ok ? sOkCounts : sFailCounts;
        Integer prev = map.get(kind);
        map.put(kind, Integer.valueOf(prev == null ? 1 : prev.intValue() + 1));
    }

    // ------------------------------------------------------------------
    // 反射构造（唯一路径）
    // ------------------------------------------------------------------

    /**
     * 用 `(Context, AttributeSet)` + `attrs = null` 构造一个 Material 组件。
     *
     * @param className 全限定类名
     * @param ctx       已套 M3 主题的 Context
     * @return 组件实例，或 null（失败原因见 {@link #lastFailure()}/日志）
     */
    static View newMaterial(String className, Context ctx) {
        sLastFailure = Failure.None;
        sLastFailureDetail = "";
        try {
            Class<?> cls = Class.forName(className);
            java.lang.reflect.Constructor<?> ctor =
                    cls.getDeclaredConstructor(Context.class, AttributeSet.class);
            ctor.setAccessible(true);
            Object view = ctor.newInstance(ctx, null);
            if (!(view instanceof View)) {
                sLastFailure = Failure.CtorThrew;
                sLastFailureDetail = "返回类型不是 View: " + (view == null ? "null"
                        : view.getClass().getName());
                return null;
            }
            return (View) view;
        } catch (ClassNotFoundException e) {
            sLastFailure = Failure.ClassMissing;
            sLastFailureDetail = e.getClass().getSimpleName();
        } catch (NoSuchMethodException e) {
            sLastFailure = Failure.CtorMissing;
            sLastFailureDetail = e.getClass().getSimpleName();
        } catch (Throwable t) {
            // InvocationTargetException 的真实原因在 cause 里；不剥出来就没法读日志。
            Throwable cause = t.getCause() != null ? t.getCause() : t;
            sLastFailure = Failure.CtorThrew;
            sLastFailureDetail = cause.getClass().getSimpleName()
                    + (cause.getMessage() == null ? "" : ":" + cause.getMessage());
        }
        return null;
    }

    private static Failure sLastFailure = Failure.None;
    private static String sLastFailureDetail = "";

    static Failure lastFailure() {
        return sLastFailure;
    }

    static String lastFailureDetail() {
        return sLastFailureDetail;
    }

    /**
     * 构造后立刻做一次离线 measure：把"构造成功但测量才炸"的组件在挂进树之前
     * 拦下来。t2 实测 `LinearProgressIndicator` 的直接 new 是**测量期**才崩的。
     */
    private static boolean measureProbe(View view) {
        try {
            view.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            return true;
        } catch (Throwable t) {
            sLastFailure = Failure.MeasureThrew;
            sLastFailureDetail = t.getClass().getSimpleName();
            return false;
        }
    }

    // ------------------------------------------------------------------
    // 具体控件
    // ------------------------------------------------------------------

    /** 面板卡片（MaterialCardView：真圆角 + 真阴影 + 真描边）。 */
    /** 面板底色（可调透明度）。默认 85%（0xD9 ≈ 85%），与旧自绘 mPanelAlpha 默认一致。 */
    static int panelBg = 0xD9191510;
    static void setPanelAlpha(int pct) {
        if (pct < 0) {
            pct = 0;
        }
        if (pct > 100) {
            pct = 100;
        }
        panelBg = ((pct * 255 / 100) << 24) | 0x00191510;
    }

    static View card(Context ctx, float radiusDp, float elevationDp, int strokeDp) {
        View card = newMaterial(CLS_CARD, ctx);
        if (card == null) {
            return fallbackCard(ctx, radiusDp, elevationDp, strokeDp);
        }
        try {
            // 真实签名是 setRadius(float)（1.13.0），不是 setRadius(int)。
            // 传 int.class 会抛 NoSuchMethodException——2026-12-13 首装日志里
            // 那条 "setter 失败: NoSuchMethodException ... setRadius [int]" 就是
            // 这个签名写错，不是 R8 裁剪。
            invoke(card, "setRadius", new Class<?>[] {float.class},
                    Float.valueOf(dp(ctx, radiusDp)));
            invoke(card, "setCardElevation", new Class<?>[] {float.class},
                    Float.valueOf(dp(ctx, elevationDp)));
            invoke(card, "setUseCompatPadding", new Class<?>[] {boolean.class}, Boolean.FALSE);
            if (strokeDp > 0) {
                invoke(card, "setStrokeWidth", new Class<?>[] {int.class},
                        Integer.valueOf(dp(ctx, strokeDp)));
            }
            // [绿黑强制] 卡片底色/描边色不跟启动器主题走（那边是紫色 MD3）。
            invoke(card, "setCardBackgroundColor", new Class<?>[] {int.class},
                    Integer.valueOf(panelBg));
            invoke(card, "setStrokeColor", new Class<?>[] {int.class},
                    Integer.valueOf(Tokens.FALLBACK_OUTLINE_VARIANT));
        } catch (Throwable t) {
            // 方法缺失不算致命：卡片本身仍然能用，只是样式退默认。
            Native.log("ComponentFactory: MaterialCardView setter 失败: " + t);
        }
        if (!measureProbe(card)) {
            Native.log("ComponentFactory: card 降级 — 测量期异常 " + lastFailureDetail());
            count("card", false);
            return fallbackCard(ctx, radiusDp, elevationDp, strokeDp);
        }
        count("card", true);
        return card;
    }

    /** 按钮：`tone=filled` 用 MaterialButton，`tone=tonal/outlined/text` 也走同一类（改样式）。 */
    /**
     * 行内按钮：最小高度跟随**行高**，不是写死的 48dp。
     *
     * 为什么必须区分：`setMinHeight(48dp)` 是为「独立按钮」准备的触控下限。
     * 但当按钮放进一个 44dp 高的行里时，48dp 的 minHeight 会把它撑出容器，
     * 表现为**向下偏移 + 底部被裁**（2026-12-15 用户实测音量按钮）。
     *
     * 触控目标并没有变小：整行 44dp 都可点（clickable 是按钮本身，
     * 它的高度此时等于行高）。
     */
    static View rowButton(Context ctx, String text, final String action, String tone) {
        return rowButton(ctx, text, action, tone, Tokens.TEXT_LABEL);
    }

    /**
     * 行内按钮（可指定字号）。
     *
     * 为什么要能指定字号：紧凑卡片里按钮很窄（36–40dp），而 `button()` 用的是
     * 14sp + 左右各 12dp padding，可用宽度只剩十几 dp —— 文字会被挤成**竖排**
     * （2026-12-15 用户截图："上一首"竖着显示）。图标类按钮用 12sp 且把
     * padding 压到 2dp，才能横着放下。
     */
    static View rowButton(Context ctx, String text, final String action, String tone,
                          float textSp) {
        final View v = button(ctx, text, action, tone);
        if (v instanceof TextView) {
            final TextView tv = (TextView) v;
            tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, Tokens.sp(ctx, textSp));
            // 紧凑按钮的左右 padding 必须小：否则窄宽的按钮里没有横排空间。
            tv.setPadding(dp(ctx, 2f), 0, dp(ctx, 2f), 0);
            // 单行 + 不换行：竖排的本质是 TextView 在窄宽度下逐字换行。
            tv.setSingleLine(true);
            tv.setEllipsize(null);
        }
        final int minPx = dp(ctx, Tokens.SEEK_ROW_HEIGHT_Dp);
        if (v instanceof TextView) {
            ((TextView) v).setMinHeight(minPx);
        }
        // MaterialButton 的 minHeight 走反射（它是 View 的子类，但 R8 之后
        // 具体重载可能被裁；setMinimumHeight 是 View 的公开 API，安全）。
        try {
            invoke(v, "setMinimumHeight", new Class<?>[] {int.class}, Integer.valueOf(minPx));
        } catch (Throwable t) {
            Native.log("ComponentFactory: rowButton setMinimumHeight 失败: " + t);
        }
        return v;
    }

    static View button(Context ctx, String text, final String action, String tone) {
        View v = newMaterial(CLS_BUTTON, ctx);
        if (v == null) {
            return fallbackButton(ctx, text, action, tone);
        }
        if (!(v instanceof TextView)) {
            count("button", false);
            return fallbackButton(ctx, text, action, tone);
        }
        final TextView button = (TextView) v;
        try {
            invoke(button, "setAllCaps", new Class<?>[] {boolean.class}, Boolean.FALSE);
            if ("outlined".equals(tone)) {
                invoke(button, "setStrokeWidth", new Class<?>[] {int.class},
                        Integer.valueOf(dp(ctx, 1f)));
            }
            // 圆角：M3 的 filled 按钮是胶囊形。`MaterialButton.setCornerRadius` 在
            // 1.13.0 存在（t1 的类清单里有），但保险起见失败不影响功能。
            invoke(button, "setCornerRadius", new Class<?>[] {int.class},
                    Integer.valueOf(dp(ctx, Tokens.RADIUS_SMALL)));
        } catch (Throwable t) {
            Native.log("ComponentFactory: MaterialButton 样式设置失败: " + t);
        }
        button.setText(text);
        button.setTextSize(TypedValue.COMPLEX_UNIT_PX, Tokens.sp(ctx, Tokens.TEXT_BODY));
        button.setTextColor(AttrTable.resolveColor(ctx, Tokens.ATTR_ON_PRIMARY,
                Tokens.FALLBACK_ON_PRIMARY));
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(ctx, Tokens.SPACE_MD), 0, dp(ctx, Tokens.SPACE_MD), 0);
        if (action != null) {
            button.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View ignored) {
                    // 统一回传到 native；UI 层不做业务（避免与 player 层耦合）。
                    Native.log("ComponentFactory: action=" + action);
                    UiShell.dispatchAction(action);
                }
            });
        }
        // 触控目标：视觉高度 40dp 但可点区域 48dp。MaterialButton 自带 minHeight，
        // 这里显式设一次，避免主题里的 minHeight 被覆盖成更小的值。
        button.setMinHeight(dp(ctx, Tokens.TOUCH_TARGET_MIN));
        addPressFeedback(button);
        if (!measureProbe(button)) {
            Native.log("ComponentFactory: button 降级 — 测量期异常 " + lastFailureDetail());
            count("button", false);
            return fallbackButton(ctx, text, action, tone);
        }
        count("button", true);
        return button;
    }

    /** 开关：`SwitchMaterial`（M3 在 1.13.0 里没有 `MaterialSwitch` 类，见 t1 §1）。 */
    static View switchView(Context ctx, final String action, boolean checked) {
        View v = newMaterial(CLS_SWITCH, ctx);
        if (!(v instanceof TextView)) {
            if (v != null) {
                v = null;
            }
            return fallbackSwitch(ctx, action, checked);
        }
        final TextView sw = (TextView) v;
        try {
            // 开关：不显示"开/关"文字（SwitchMaterial 默认把它画在轨道里，
            // 又挤又难看），用缩略图位置 + 绿黑配色表达状态。
            try {
                invoke(sw, "setShowText", new Class<?>[] {boolean.class}, Boolean.FALSE);
            } catch (Throwable ignored) {
                // 没有 setShowText 就算了，文字留着也不致命
            }
            sw.setText("");
            // 缩略图/轨道颜色：强制我们的绿黑（默认读 M3 theme → 紫色）。
            try {
                final android.content.res.ColorStateList onTint =
                        android.content.res.ColorStateList.valueOf(0xFFE7B26B);
                final android.content.res.ColorStateList offTint =
                        android.content.res.ColorStateList.valueOf(0xFF2A231B);
                invoke(sw, "setThumbTintList",
                        new Class<?>[] {android.content.res.ColorStateList.class}, onTint);
                invoke(sw, "setTrackTintList",
                        new Class<?>[] {android.content.res.ColorStateList.class}, offTint);
            } catch (Throwable ignored) {
                // 不致命
            }
            sw.setTextSize(TypedValue.COMPLEX_UNIT_PX, Tokens.sp(ctx, Tokens.TEXT_BODY));
            sw.setTextColor(AttrTable.resolveColor(ctx, Tokens.ATTR_ON_SURFACE,
                    Tokens.FALLBACK_ON_SURFACE));
            // SwitchMaterial 是 CompoundButton 子类：勾选状态走反射（我们没编译期桩）。
            invoke(sw, "setChecked", new Class<?>[] {boolean.class}, Boolean.valueOf(checked));
            sw.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v2) {
                    boolean now = false;
                    try {
                        Object r = invoke(v2, "isChecked", new Class<?>[] {}, null);
                        now = Boolean.TRUE.equals(r);
                    } catch (Throwable t) {
                        now = !checked;
                    }
                    Native.log("ComponentFactory: switch " + action + "=" + now);
                    UiShell.dispatchAction(action + "=" + (now ? "1" : "0"));
                }
            });
        } catch (Throwable t) {
            Native.log("ComponentFactory: SwitchMaterial 配置失败: " + t);
        }
        if (!measureProbe(sw)) {
            Native.log("ComponentFactory: switch 降级 — 测量期异常 " + lastFailureDetail());
            count("switch", false);
            return fallbackSwitch(ctx, action, checked);
        }
        count("switch", true);
        return sw;
    }

    /** 进度条。 */
    /**
     * 进度条：**视觉细、触摸厚**。
     *
     * @param touchHeightDp View 高度（触摸区）
     * @param barHeightDp   真正画的条厚度
     *
     * 为什么分开：视觉上 4dp 的细条好看，但手指需要 ≥40dp 的可点高度。
     * 让 View 只有 4dp 高的结果就是"拖动完全点不中"。
     */
    static View progress(Context ctx, boolean indeterminate, int value,
                         float touchHeightDp, float barHeightDp) {
        final View v = progress(ctx, indeterminate, value);
        if (v instanceof CanvasProgress) {
            ((CanvasProgress) v).setBarHeightPx(dp(ctx, barHeightDp));
        }
        return v;
    }

    static View progress(Context ctx, boolean indeterminate, int value) {
        View v = newMaterial(CLS_PROGRESS, ctx);
        if (v == null) {
            return fallbackProgress(ctx, indeterminate, value);
        }
        try {
            invoke(v, "setMax", new Class<?>[] {int.class}, Integer.valueOf(100));
            invoke(v, "setIndeterminate", new Class<?>[] {boolean.class},
                    Boolean.valueOf(indeterminate));
            if (!indeterminate) {
                // setProgressCompat 在 1.13.0 存在；不存在就退回 setProgress。
                try {
                    invoke(v, "setProgressCompat", new Class<?>[] {int.class, boolean.class},
                            Integer.valueOf(value), Boolean.TRUE);
                } catch (Throwable t) {
                    invoke(v, "setProgress", new Class<?>[] {int.class}, Integer.valueOf(value));
                }
            }
            // 轨道与指示器颜色：属性名在不同版本里可能被裁；失败只影响配色。
            invoke(v, "setTrackCornerRadius", new Class<?>[] {int.class},
                    Integer.valueOf(dp(ctx, Tokens.PROGRESS_HEIGHT)));
        } catch (Throwable t) {
            Native.log("ComponentFactory: LinearProgressIndicator 配置失败: " + t);
        }
        if (!measureProbe(v)) {
            Native.log("ComponentFactory: progress 降级 — 测量期异常 " + lastFailureDetail());
            count("progress", false);
            return fallbackProgress(ctx, indeterminate, value);
        }
        count("progress", true);
        return v;
    }

    /** 标签页（TabLayout）。没有 Adapter 也能加 Tab，但需要 TabLayout 自己的 API。 */
    static View tabs(Context ctx, String[] labels) {
        View v = newMaterial(CLS_TABS, ctx);
        if (v == null) {
            return fallbackTabs(ctx, labels);
        }
        try {
            for (int i = 0; i < labels.length; i++) {
                // newTab() 返回 TabLayout.Tab，再用 setText + addTab。
                java.lang.reflect.Method newTab = v.getClass().getMethod("newTab");
                Object tab = newTab.invoke(v);
                if (tab != null) {
                    tab.getClass().getMethod("setText", CharSequence.class)
                            .invoke(tab, labels[i]);
                    v.getClass().getMethod("addTab", tab.getClass()).invoke(v, tab);
                }
            }
        } catch (Throwable t) {
            Native.log("ComponentFactory: TabLayout 配置失败，降级: " + t);
            count("tabs", false);
            return fallbackTabs(ctx, labels);
        }
        if (!measureProbe(v)) {
            Native.log("ComponentFactory: tabs 降级 — 测量期异常 " + lastFailureDetail());
            count("tabs", false);
            return fallbackTabs(ctx, labels);
        }
        count("tabs", true);
        return v;
    }

    /** Chip（M3 的筛选标签）。 */
    static View chip(Context ctx, String text, final String action) {
        View v = newMaterial(CLS_CHIP, ctx);
        if (!(v instanceof TextView)) {
            if (v != null) {
                v = null;
            }
            return fallbackChip(ctx, text, action);
        }
        TextView chip = (TextView) v;
        try {
            chip.setText(text);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_PX, Tokens.sp(ctx, Tokens.TEXT_LABEL));
            invoke(chip, "setChipCornerRadius", new Class<?>[] {float.class},
                    Float.valueOf(dp(ctx, Tokens.RADIUS_SMALL)));
            // Chip 默认的 minHeight/padding 很大，放进紧凑卡片里会比标题还显眼
            // （2026-12-15 用户截图："空闲"胶囊尺寸失控）。这里压到与文本相当。
            final int h = dp(ctx, Tokens.CHIP_HEIGHT_Dp);
            chip.setMinHeight(h);
            chip.setMinimumHeight(h);
            chip.setPadding(dp(ctx, Tokens.SPACE_SM), 0,
                    dp(ctx, Tokens.SPACE_SM), 0);
            // Chip 自带 checkable/closeIcon 的默认尺寸，压掉inner padding。
            try {
                invoke(chip, "setEnsureMinTouchTargetSize",
                        new Class<?>[] {float.class}, Float.valueOf(0f));
            } catch (Throwable ignored) {
                // 方法不存在就跳过：不影响功能，只是触控区小一点。
            }
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View ignored) {
                    UiShell.dispatchAction(action);
                }
            });
            // 和按钮同一套按压反馈（缩到 0.97）—— chip 之前没有。
            addPressFeedback(chip);
        } catch (Throwable t) {
            Native.log("ComponentFactory: Chip 配置失败: " + t);
        }
        if (!measureProbe(chip)) {
            Native.log("ComponentFactory: chip 降级 — 测量期异常 " + lastFailureDetail());
            count("chip", false);
            return fallbackChip(ctx, text, action);
        }
        count("chip", true);
        return chip;
    }

    /**
     * 次级文本（副标题 / 时间）。
     *
     * 为什么必须与主文本分开：主流软件的层级靠**颜色对比度**建立，不是靠字号。
     * 曲名用 onSurface（最亮），艺术家与时间用 onSurfaceVariant（暗一档），
     * 这样一眼扫过去先读到曲名。全部同色会让面板"每行都在喊"。
     */
    static View mutedLabel(Context ctx, String text, float spSize) {
        TextView tv = new TextView(ctx);
        tv.setText(Lang.t(text));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, Tokens.sp(ctx, spSize));
        tv.setTextColor(AttrTable.resolveColor(ctx, Tokens.ATTR_ON_SURFACE_VARIANT,
                Tokens.FALLBACK_ON_SURFACE_VARIANT));
        tv.setIncludeFontPadding(false);
        return tv;
    }

    /** 标签文本。 */
    static View label(Context ctx, String text, float spSize, boolean emphasis) {
        TextView tv = new TextView(ctx);
        tv.setText(Lang.t(text));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, Tokens.sp(ctx, spSize));
        tv.setTextColor(AttrTable.resolveColor(ctx, Tokens.ATTR_ON_SURFACE,
                Tokens.FALLBACK_ON_SURFACE));
        if (emphasis) {
            tv.setTypeface(tv.getTypeface(), android.graphics.Typeface.BOLD);
        }
        tv.setIncludeFontPadding(false);
        return tv;
    }

    /**
     * 专辑封面占位。
     *
     * <h2>为什么要有这一块</h2>
     *
     * 主流音乐软件的播放条**几乎都有封面**：它是"当前在放什么"的视觉锚点，
     * 用户扫一眼就知道切歌了没有，而不必读文字。没有封面时用**带首字的色块**
     * 顶上——留白会让整条看起来像加载失败，而灰块加首字至少传达"这是一首歌"。
     *
     * <h2>为什么自绘而不等真实图片</h2>
     *
     * 真实封面要走网络下载 + 解码 + 缓存（R2 的音源轮次才具备条件）。
     * 但布局**现在**就需要占住这块位置：先放占位，将来换成 Bitmap 时
     * 布局一行都不用改——这正是"骨架先行"的价值。
     */
    static View cover(Context ctx, float sizeDp) {
        final int px = dp(ctx, sizeDp);
        final CoverView view = new CoverView(ctx);
        view.setLayoutParams(new android.widget.LinearLayout.LayoutParams(px, px));
        return view;
    }

    /** 自绘封面：圆角方块 + 首字。真实封面到位后换成 Bitmap 版即可。 */
    static final class CoverView extends View {
        private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glyph = new Paint(Paint.ANTI_ALIAS_FLAG);
        private String label = "";
        private float radius;
        private boolean playing = false;

        CoverView(Context ctx) {
            super(ctx);
            radius = Tokens.dp(ctx, Tokens.RADIUS_MEDIUM);
            // 封面底色用 secondaryContainer：它在深浅主题下都有足够对比，
            // 且与 primary 抢眼度区分开——封面是"内容"，不该比播放键更亮。
            bg.setColor(LegacyLayout.C_CARD);
            glyph.setColor(LegacyLayout.C_TEXT);
            glyph.setTextAlign(Paint.Align.CENTER);
            glyph.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        }

        private android.graphics.Bitmap bmp;
        private String loadedCoverPath = "";
        private final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final android.graphics.Rect srcR = new android.graphics.Rect();
        private final android.graphics.RectF dstR = new android.graphics.RectF();
        private final android.graphics.Path clipPath = new android.graphics.Path();

        /** 封面文件到位后换上真实位图（解码失败就退回"首字占位"）。 */
        void setCoverPath(String path) {
            final String p = path == null ? "" : path;
            if (p.equals(loadedCoverPath)) {
                return;
            }
            loadedCoverPath = p;
            bmp = null;
            if (p.length() > 0) {
                // 6.7.34：先查内存缓存（CoverArt）；没命中就后台解码，
                // 不再在 UI 线程 BitmapFactory.decodeFile 全尺寸解码（切歌会卡）。
                final int reqPx = Math.max(96, Math.max(getWidth(), getHeight()));
                final android.graphics.Bitmap hit = CoverArt.peek(p, reqPx);
                if (hit != null) {
                    bmp = hit;
                } else {
                    CoverArt.load(p, reqPx, new CoverArt.Callback() {
                        @Override public void onBitmap(String path, android.graphics.Bitmap b) {
                            if (!p.equals(loadedCoverPath)) return;   // 期间又换歌了
                            bmp = b;
                            invalidate();
                        }
                    });
                }
            }
            invalidate();
        }

        /** 设置首字（取歌名第一个字符；空串时保持空，由 onDraw 画音符图标）。 */
        void setLabel(String text) {
            final String next = text == null || text.length() == 0
                    ? "" : text.substring(0, 1);
            if (!next.equals(label)) {
                label = next;
                invalidate();
            }
        }
        /** 未播放时封面用灰色 music-note 占位（图标来自用户提供图标集）。 */
        void setPlaying(boolean p) {
            if (playing != p) {
                playing = p;
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            final int w = getWidth();
            final int h = getHeight();
            if (w <= 0 || h <= 0) {
                return;
            }
            final android.graphics.RectF box = new android.graphics.RectF(0f, 0f, w, h);
            if (bmp != null && bmp.getWidth() > 0 && bmp.getHeight() > 0) {
                // 圆角裁剪 + center-crop 画真实封面
                clipPath.reset();
                clipPath.addRoundRect(box, radius, radius, android.graphics.Path.Direction.CW);
                canvas.save();
                canvas.clipPath(clipPath);
                final float sc = Math.max(w / (float) bmp.getWidth(),
                        h / (float) bmp.getHeight());
                final float sw = w / sc;
                final float sh = h / sc;
                final float sx = (bmp.getWidth() - sw) / 2f;
                final float sy = (bmp.getHeight() - sh) / 2f;
                srcR.set(Math.round(sx), Math.round(sy),
                        Math.round(sx + sw), Math.round(sy + sh));
                dstR.set(0f, 0f, w, h);
                canvas.drawBitmap(bmp, srcR, dstR, bmpPaint);
                canvas.restore();
                return;
            }
            canvas.drawRoundRect(box, radius, radius, bg);
            if (!playing || label.length() == 0) {
                LegacyLayout.drawIconOn(canvas, "music-note", w / 2f, h / 2f,
                        Math.min(w, h) * 0.44f, 0xFF9A9A9A);
                return;
            }
            glyph.setTextSize(h * 0.42f);
            final float baseline = h / 2f - (glyph.descent() + glyph.ascent()) / 2f;
            canvas.drawText(label, w / 2f, baseline, glyph);
        }
    }

    /** 自绘 Canvas 列表（选型理由见 native `ListRenderer`）。 */
    /**
     * 队列列表：**原生 {@link android.widget.ScrollView} 包一个自绘 CanvasList**。
     *
     * <h2>为什么用 ScrollView 而不是自绘滚动 + fling</h2>
     *
     * 自绘滚动要自己写三样东西：触摸速度追踪、fling 的指数衰减、以及边缘的
     * 过卷回弹。这三样系统已经做了十几年，而且**与用户其他应用的肌肉记忆一致**
     * （甩一下滑多远、到底会不会回弹）。手写的版本总是"差一点"，而这一点
     * 用户说不出哪里不对、只会觉得难用。
     *
     * 用 ScrollView 还有一个实际好处：它自己处理"按下后先不动、越过 touchSlop
     * 才开始滚"，于是**点击与滑动天然分离**——手指没移动时 UP 仍然是一次点击。
     *
     * <h2>为什么里面的 CanvasList 还要自己画</h2>
     *
     * 行高、选中态高亮、分隔线厚度全部走 {@link Tokens}，与 native 的
     * `ListRenderer` 同源；用 RecyclerView 就要再引入 adapter + ViewHolder
     * 两层，而我们的行是纯绘制、没有子 View，属于"用大炮打蚊子"。
     *
     * <h2>为什么 CanvasList 告诉 ScrollView 自己的完整高度</h2>
     *
     * ScrollView 只会滚动**高度大于视口**的子 View。若 CanvasList 的高度
     * 等于视口（默认行为），它永远认为"没有可滚的内容"。所以子 View 的
     * 高度必须报成 `行数 × 行高`，见 {@link CanvasList#onMeasure}。
     */
    /** 6.7.31：列表最近一次的滚动位置。面板整棵重建（「更多」展开/收起）时 scrollY 会丢，
     *  靠这个静态字段记着，收起时再恢复。 */
    public static int listScrollY;

    static View list(Context ctx) {
        final CanvasList canvas = new CanvasList(ctx);
        android.widget.ScrollView scroller = new android.widget.ScrollView(ctx);
        scroller.setVerticalScrollBarEnabled(false); // 面板里不显示滚动条（M3 默认无）
        scroller.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        scroller.setFillViewport(true);
        scroller.addView(canvas, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        // 6.7.31：记下滚动位置（「更多」收起要回到展开前的位置）
        scroller.getViewTreeObserver().addOnScrollChangedListener(
                new android.view.ViewTreeObserver.OnScrollChangedListener() {
                    @Override public void onScrollChanged() {
                        listScrollY = scroller.getScrollY();
                    }
                });
        // 右侧细滚动条（任何长列表都要有）：平时细，按住/拖动变粗，可拖。
        final FrameLayout box = new FrameLayout(ctx);
        box.addView(scroller, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        final ScrollThumb thumb = new ScrollThumb(ctx, scroller);
        box.addView(thumb, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return box;
    }

    /** 列表右侧滚动条：平时 6px 细条，按住变粗到 14px，可拖动改滚动位置。 */
    static final class ScrollThumb extends View {
        private final android.widget.ScrollView target;
        private final Paint th = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean dragging;
        private boolean active;
        private float grabDy;

        ScrollThumb(Context ctx, android.widget.ScrollView sv) {
            super(ctx);
            target = sv;
            th.setColor(LegacyLayout.C_ACCENT);
            setClickable(true);
            sv.getViewTreeObserver().addOnScrollChangedListener(
                    new android.view.ViewTreeObserver.OnScrollChangedListener() {
                        @Override
                        public void onScrollChanged() {
                            invalidate();
                        }
                    });
        }

        private int contentH() {
            return target.getChildCount() > 0 ? target.getChildAt(0).getHeight() : 0;
        }

        private boolean scrollable() {
            return contentH() > target.getHeight() + 1 && target.getHeight() > 0;
        }

        private float thumbLen() {
            final int vh = target.getHeight();
            final int ch = contentH();
            return Math.max(vh * 0.12f, vh * (float) vh / Math.max(1, ch));
        }

        private float thumbTop() {
            final int ch = contentH();
            final int vh = target.getHeight();
            final int range = Math.max(1, ch - vh);
            final float track = Math.max(1f, vh - thumbLen());
            return track * (target.getScrollY() / (float) range);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (!scrollable()) {
                return;
            }
            final float w = getWidth();
            final float h = getHeight();
            final float tw = active ? dp(getContext(), 6f) : dp(getContext(), 3f);
            final float top = thumbTop();
            final float len = thumbLen();
            th.setAlpha(active ? 235 : 120);
            final android.graphics.RectF rr =
                    new android.graphics.RectF(w - tw - dp(getContext(), 3f), top, w - dp(getContext(), 3f), top + len);
            canvas.drawRoundRect(rr, tw / 2f, tw / 2f, th);
        }

        @Override
        public boolean onTouchEvent(android.view.MotionEvent ev) {
            if (!scrollable()) {
                return false;
            }
            final float x = ev.getX();
            final float y = ev.getY();
            final float w = getWidth();
            final float edge = dp(getContext(), 16f);
            switch (ev.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    if (x < w - edge) {
                        return false;
                    }
                    dragging = true;
                    active = true;
                    if (y >= thumbTop() && y <= thumbTop() + thumbLen()) {
                        grabDy = y - thumbTop();
                    } else {
                        grabDy = thumbLen() / 2f;
                        dragTo(y - grabDy);
                    }
                    if (getParent() != null) {
                        getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    invalidate();
                    return true;
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    if (!dragging) {
                        return false;
                    }
                    dragging = false;
                    active = false;
                    invalidate();
                    return true;
                case android.view.MotionEvent.ACTION_MOVE:
                    if (!dragging) {
                        return false;
                    }
                    dragTo(y - grabDy);
                    return true;
                default:
                    return false;
            }
        }

        private void dragTo(float y) {
            final int vh = target.getHeight();
            final float span = Math.max(1f, vh - thumbLen());
            final float p = Math.max(0f, Math.min(1f, y / span));
            target.scrollTo(0, Math.round(p * Math.max(0, contentH() - vh)));
            invalidate();
        }
    }

    // ------------------------------------------------------------------
    // 降级实现（Material 组件不可用时仍可操作）
    // ------------------------------------------------------------------
    static View fallbackCard(Context ctx, float radiusDp, float elevationDp, int strokeDp) {
        FrameLayout frame = new FrameLayout(ctx);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(ctx, radiusDp));
        g.setColor(AttrTable.resolveColor(ctx, "colorSurfaceContainerHigh", 0xFF19221E));
        if (strokeDp > 0) {
            g.setStroke(dp(ctx, strokeDp), AttrTable.resolveColor(ctx, "colorOutlineVariant", 0xFF2E3B34));
        }
        frame.setBackground(g);
        if (elevationDp > 0f) {
            frame.setTag("degraded-card-elev=" + elevationDp);
        }
        return frame;
    }

    static View fallbackButton(Context ctx, String text, final String action, String tone) {
        TextView tv = new TextView(ctx);
        tv.setText(Lang.t(text));
        tv.setTextSize(0, Tokens.sp(ctx, 14f));
        tv.setGravity(Gravity.CENTER);
        tv.setTextColor(AttrTable.resolveColor(ctx, "colorOnPrimary", 0xFF1B130A));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(ctx, 8f));
        g.setColor(AttrTable.resolveColor(ctx, "colorPrimary", 0xFFE8A24A));
        Drawable bg = g;
        if (Build.VERSION.SDK_INT >= 21) {
            try {
                Class<?> ripple = Class.forName("android.graphics.drawable.RippleDrawable");
                Class<?> csl = Class.forName("android.content.res.ColorStateList");
                Object rippleObj = ripple.getConstructor(csl, Drawable.class, Drawable.class)
                        .newInstance(csl.getMethod("valueOf", int.class).invoke(null, 0x34000000),
                                g, null);
                if (rippleObj instanceof Drawable) bg = (Drawable) rippleObj;
            } catch (Throwable th) {
                Native.log("ComponentFactory: RippleDrawable 反射构造失败（退回纯色背景）: " + th);
            }
        }
        tv.setBackground(bg);
        tv.setMinHeight(dp(ctx, 48f));
        tv.setClickable(true);
        addPressFeedback(tv);
        if (action != null) {
            tv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    UiShell.dispatchAction(action);
                }
            });
        }
        return tv;
    }

    static View fallbackSwitch(Context ctx, final String action, boolean checked) {
        TextView tv = new TextView(ctx);
        tv.setText(Lang.t(checked ? "开" : "关"));
        tv.setTextSize(0, Tokens.sp(ctx, 12f));
        tv.setGravity(Gravity.CENTER);
        tv.setMinWidth(dp(ctx, 52f));
        tv.setMinHeight(dp(ctx, 32f));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(ctx, 16f));
        g.setColor(AttrTable.resolveColor(ctx,
                checked ? "colorPrimary" : "colorOutlineVariant",
                checked ? 0xFFE8A24A : 0xFF2E3B34));
        tv.setBackground(g);
        tv.setClickable(true);
        tv.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                UiShell.dispatchAction(action + "=1");
            }
        });
        return tv;
    }

    static View fallbackProgress(Context ctx, boolean indeterminate, int value) {
        return new CanvasProgress(ctx, indeterminate, value);
    }

    static View fallbackTabs(Context ctx, String[] labels) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (String label : labels) {
            TextView tv = new TextView(ctx);
            tv.setText(Lang.t(label));
            tv.setTextSize(0, Tokens.sp(ctx, 12f));
            tv.setTextColor(AttrTable.resolveColor(ctx, "colorOnSurfaceVariant", 0xFFBDC7C0));
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(dp(ctx, 8f), dp(ctx, 4f), dp(ctx, 8f), dp(ctx, 4f));
            row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        return row;
    }

    static View fallbackChip(Context ctx, String text, final String action) {
        TextView tv = new TextView(ctx);
        tv.setText(Lang.t(text));
        tv.setTextSize(0, Tokens.sp(ctx, 12f));
        tv.setPadding(dp(ctx, 12f), dp(ctx, 4f), dp(ctx, 12f), dp(ctx, 4f));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(ctx, 8f));
        g.setColor(AttrTable.resolveColor(ctx, "colorSecondaryContainer", 0xFF19221E));
        tv.setBackground(g);
        tv.setClickable(true);
        if (action != null) {
            tv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    UiShell.dispatchAction(action);
                }
            });
        }
        return tv;
    }

    static View degradationBanner(Context ctx, String reason) {
        TextView tv = new TextView(ctx);
        tv.setText("Material 3 组件不可用，已降级为自绘：" + reason);
        tv.setTextSize(0, Tokens.sp(ctx, 12f));
        tv.setTextColor(0xFFFFEED0);
        tv.setPadding(dp(ctx, 12f), dp(ctx, 4f), dp(ctx, 12f), dp(ctx, 4f));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(ctx, 8f));
        g.setColor(0xFFB3261E);
        tv.setBackground(g);
        tv.setSingleLine(false);
        tv.setMaxLines(2);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        return tv;
    }

    static Object invoke(Object obj, String name, Class<?>[] types, Object... args) throws Exception {
        final java.lang.reflect.Method method = obj.getClass().getMethod(name, types);
        method.setAccessible(true);
        return args == null ? method.invoke(obj) : method.invoke(obj, args);
    }

    static int dp(Context ctx, float value) {
        return Tokens.dp(ctx, value);
    }

    static void addPressFeedback(View view) {
        if (view == null) return;
        view.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, android.view.MotionEvent ev) {
                switch (ev.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        v.animate().cancel();
                        v.animate().scaleX(0.97f).scaleY(0.97f).setDuration(100L)
                                .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
                        break;
                    case android.view.MotionEvent.ACTION_UP:
                    case android.view.MotionEvent.ACTION_CANCEL:
                        v.animate().cancel();
                        v.animate().scaleX(1f).scaleY(1f).setDuration(160L)
                                .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
                        break;
                    default:
                        break;
                }
                return false;
            }
        });
    }

    /** 自绘进度条：固定轨道 + 拇指 + 可选刻度；拖动中实时回调（歌词/进度/亮度等滑条复用）。 */
    static final class CanvasProgress extends View {
        interface SeekListener {
            void onSeek(int percent, boolean committed);
        }
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean showThumb = true;
        private boolean ticks = false;
        private final android.graphics.RectF tmp = new android.graphics.RectF();
        private boolean indeterminate;
        private int value;
        private float phase;
        private int barHeightPx;
        private SeekListener onSeek;
        private boolean scrubbing;
        private boolean pending;
        private int downValue;
        private float downX;
        private float downY;

        CanvasProgress(Context ctx, boolean indet, int initial) {
            super(ctx);
            indeterminate = indet;
            value = initial;
            track.setColor(LegacyLayout.trackColor());
            bar.setColor(LegacyLayout.C_ACCENT);
            tickPaint.setColor((LegacyLayout.C_TEXT_DIM & 0x00FFFFFF) | 0x66000000);
        }

        void setShowThumb(boolean b) {
            showThumb = b;
            invalidate();
        }

        void setTicks(boolean b) {
            ticks = b;
            invalidate();
        }

        void setIndeterminateCompat(boolean b) {
            indeterminate = b;
            invalidate();
        }

        void setProgressCompat(int v) {
            value = v;
            invalidate();
        }

        void setSeekListener(SeekListener l) {
            onSeek = l;
            setClickable(l != null);
        }

        boolean isScrubbing() {
            return scrubbing;
        }

        private float trackInset() {
            return showThumb ? Tokens.dp(getContext(), 6f) + Tokens.dp(getContext(), 1.5f) : 0f;
        }

        private int percentAt(float x) {
            final int w = getWidth();
            if (w <= 0) return value;
            final float inset = trackInset();
            return Math.round(Math.max(0f, Math.min(1f,
                    (x - inset) / Math.max(1f, w - inset * 2f))) * 100f);
        }

        @Override
        public boolean onTouchEvent(android.view.MotionEvent ev) {
            if (onSeek == null) {
                return super.onTouchEvent(ev);
            }
            final int slop = android.view.ViewConfiguration.get(getContext())
                    .getScaledTouchSlop();
            switch (ev.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    // 不立刻改值：先看这一手是横向拖条还是竖向翻页。
                    pending = true;
                    scrubbing = false;
                    downValue = value;
                    downX = ev.getX();
                    downY = ev.getY();
                    final android.view.ViewParent p0 = getParent();
                    if (p0 != null) {
                        // 允许外层 ScrollView 在竖向越过后接管。
                        p0.requestDisallowInterceptTouchEvent(false);
                    }
                    return true;
                case android.view.MotionEvent.ACTION_MOVE:
                    if (pending) {
                        final float dx = Math.abs(ev.getX() - downX);
                        final float dy = Math.abs(ev.getY() - downY);
                        if (dx > slop || dy > slop) {
                            if (dx > dy * 1.15f) {
                                // 横向拖：真正开始调值，锁住滑动。
                                pending = false;
                                scrubbing = true;
                                final android.view.ViewParent p1 = getParent();
                                if (p1 != null) {
                                    p1.requestDisallowInterceptTouchEvent(true);
                                }
                                value = percentAt(ev.getX());
                                invalidate();
                                onSeek.onSeek(value, false);
                            } else {
                                // 竖向翻：不碰滑块，把事件交还给 ScrollView。
                                pending = false;
                                scrubbing = false;
                                final android.view.ViewParent p2 = getParent();
                                if (p2 != null) {
                                    p2.requestDisallowInterceptTouchEvent(false);
                                }
                                return false;
                            }
                        }
                    }
                    if (!scrubbing) {
                        return true;
                    }
                    value = percentAt(ev.getX());
                    invalidate();
                    onSeek.onSeek(value, false);
                    return true;
                case android.view.MotionEvent.ACTION_UP:
                    if (pending) {
                        // 轻点：抬手时才落值，避免一碰就改。
                        pending = false;
                        value = percentAt(ev.getX());
                        invalidate();
                        onSeek.onSeek(value, false);
                        onSeek.onSeek(value, true);
                        return true;
                    }
                    if (scrubbing) {
                        scrubbing = false;
                        value = percentAt(ev.getX());
                        invalidate();
                        onSeek.onSeek(value, false);
                        onSeek.onSeek(value, true);
                        return true;
                    }
                    return true;
                case android.view.MotionEvent.ACTION_CANCEL:
                    pending = false;
                    if (scrubbing) {
                        scrubbing = false;
                        value = downValue;
                        invalidate();
                        onSeek.onSeek(value, false);
                    }
                    return true;
                default:
                    return super.onTouchEvent(ev);
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            final int fullH = getHeight();
            if (fullH <= 0 || getWidth() <= 0) {
                return;
            }
            // **视觉细、触摸厚**：View 的高度是触摸区（可达 48dp），
            // 但真正画的条只有 barHeightPx 那么厚，并垂直居中。
            // 为什么必须分开：进度条视觉上要细（4dp），但手指要有 48dp 的
            // 可点区才能拖准。直接让 View 只有 4dp 高会导致"拖不动"
            //（2026-12-15 用户反馈"进度条显示失败"，其中一半是点不中）。
            final int barH = Math.max(2, Math.min(barHeightPx > 0 ? barHeightPx : fullH, fullH));
            final int top = (fullH - barH) / 2;
            final int h = barH;
            canvas.save();
            canvas.translate(0f, (float) top);
            final float r = h / 2f;
            final float inset = trackInset();
            final float span = Math.max(1f, getWidth() - inset * 2f);
            // 只用 RectF 版本：`drawRoundRect(l,t,r,b,rx,ry,Paint)` 是 API 21 才有的重载，
            // 编译用 android.jar 是 API 16，必须走 RectF。
            tmp.set(inset, 0f, inset + span, h);
            canvas.drawRoundRect(tmp, r, r, track);
            if (indeterminate) {
                // 匀速移动：位置 = phase（0..W），宽度取 1/3。
                final float w = span / 3f;
                final float x = (getWidth() + w) * phase - w;
                tmp.set(Math.max(inset, x), 0f, Math.min(inset + span, x + w), h);
                canvas.drawRoundRect(tmp, r, r, bar);
            } else {
                final float p = Math.max(0f, Math.min(1f, value / 100f));
                final float fx = inset + span * p;
                tmp.set(inset, 0f, Math.max(inset, fx), h);
                canvas.drawRoundRect(tmp, r, r, bar);
                // 拇指圆点：只有一根细线时看不出「可以拖」，加个圆点做视觉提示。
                if (showThumb) {
                    final float tr = Tokens.dp(getContext(), 6f);
                    canvas.drawCircle(fx, h / 2f, tr, bar);
                }
            }
            canvas.restore();
            if (ticks) {
                final float tickW = Math.max(1f, Tokens.dp(getContext(), 1f));
                final float ty = top + h + Tokens.dp(getContext(), 3f);
                if (ty + tickW <= getHeight()) {
                    for (int i = 1; i <= 3; i++) {
                        final float tx = inset + span * i / 4f;
                        canvas.drawRect(tx - tickW / 2f, ty, tx + tickW / 2f,
                                ty + tickW * 3f, tickPaint);
                    }
                }
            }
        }

        /** 设置视觉条厚度（px）。触摸区仍是 View 高度。 */
        void setBarHeightPx(int px) {
            barHeightPx = px;
            invalidate();
        }

        /** 由 UiShell 的 tick 驱动（不自己起动画循环：见上面选择 ProgressBar 的理由）。 */
        void advance(float dtMs) {
            if (!indeterminate) {
                return;
            }
            phase += dtMs / 1200f; // 1.2s 跑完一轮
            if (phase > 1f) {
                phase -= 1f;
            }
            invalidate();
        }
    }

    /**
     * 自绘列表：只画**可见行**。
     *
     * 复用 `ComponentFactory.CanvasList` 而不是 RecyclerView 的完整理由见
     * native `ListRenderer` 的注释（四条：id 依赖、命中同源、容量可测、动画成本）。
     */
    /**
     * 扫码登录的二维码：按模块点阵自绘（黑/白方块）。
     * 数据由 native 从 C++ 那份 QR 矩阵推过来（UiShell.setQr）。
     */
    static final class QrView extends View {
        private byte[] cells;
        private int modules;
        private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint paper = new Paint(Paint.ANTI_ALIAS_FLAG);

        QrView(Context ctx) {
            super(ctx);
            ink.setColor(LegacyLayout.C_PANEL);
            paper.setColor(LegacyLayout.C_TEXT);
            ink.setStyle(Paint.Style.FILL);
            paper.setStyle(Paint.Style.FILL);
        }

        void setCells(byte[] c, int m) {
            if (c == null || m <= 0) {
                if (cells == null && modules == 0) {
                    return;
                }
                cells = null;
                modules = 0;
            } else {
                cells = c;
                modules = m;
            }
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (cells == null || modules <= 0) {
                return;
            }
            final int w = getWidth();
            final int h = getHeight();
            final float side = Math.min(w, h);
            final float ox = (w - side) / 2f;
            final float oy = (h - side) / 2f;
            // 白底整块铺满（quiet zone = 四周各 4 个模块宽的白边）。
            // 之前是白底只铺「码区」、黑块一直画到边，贴在深色面板上时扫码器经常认不出
            // （用户实拍：二维码没有白边，很难扫）。
            canvas.drawRect(ox, oy, ox + side, oy + side, paper);
            final float cell = side / (modules + 8f);
            final float gx = ox + 4f * cell;
            final float gy = oy + 4f * cell;
            for (int r = 0; r < modules; r++) {
                for (int c = 0; c < modules; c++) {
                    final int idx = r * modules + c;
                    if (idx < cells.length && cells[idx] != 0) {
                        canvas.drawRect(gx + c * cell, gy + r * cell,
                                gx + (c + 1) * cell, gy + (r + 1) * cell, ink);
                    }
                }
            }
        }
    }

    static View qrView(Context ctx) {
        return new QrView(ctx);
    }

    static View circlePill(Context ctx) {
        return new CirclePillView(ctx);
    }

    static final class CirclePillView extends View {
        private final Paint ringTrack = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ringArc = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glyph = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final android.graphics.Path clip = new android.graphics.Path();
        private final android.graphics.Rect srcR = new android.graphics.Rect();
        private final android.graphics.RectF dstR = new android.graphics.RectF();
        private final android.graphics.RectF ringBox = new android.graphics.RectF();
        private android.graphics.Bitmap bmp;
        private String loadedCoverPath = "";
        private String label = "";
        private boolean playing;
        private int percent;
        private float angle;
        private long lastMs;
        private long enterStartMs;
        private final float ringW;

        CirclePillView(Context ctx) {
            super(ctx);
            ringW = Tokens.dp(ctx, 3f);
            ringTrack.setStyle(Paint.Style.STROKE);
            ringTrack.setStrokeCap(Paint.Cap.ROUND);
            ringTrack.setStrokeWidth(ringW);
            ringArc.setStyle(Paint.Style.STROKE);
            ringArc.setStrokeCap(Paint.Cap.ROUND);
            ringArc.setStrokeWidth(ringW);
            bgPaint.setColor(LegacyLayout.C_CARD);
            glyph.setColor(LegacyLayout.C_TEXT);
            glyph.setTextAlign(Paint.Align.CENTER);
            glyph.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        }

        void setCoverPath(String path) {
            final String p = path == null ? "" : path;
            if (p.equals(loadedCoverPath)) return;
            loadedCoverPath = p;
            bmp = null;
            if (p.length() > 0) {
                try {
                    bmp = android.graphics.BitmapFactory.decodeFile(p);
                } catch (Throwable ignored) {
                    bmp = null;
                }
            }
            invalidate();
        }

        void setLabel(String text) {
            final String next = text == null || text.length() == 0
                    ? "" : text.substring(0, 1);
            if (!next.equals(label)) {
                label = next;
                invalidate();
            }
        }

        void setPlaying(boolean p) {
            if (playing != p) {
                playing = p;
                lastMs = android.os.SystemClock.uptimeMillis();
                invalidate();
            }
        }

        void setPercent(int p) {
            final int n = Math.max(0, Math.min(100, p));
            if (percent != n) {
                percent = n;
                invalidate();
            }
        }

        /** 收起完成后：封面从 0.55 放大到满圆（带一点回弹感）。 */
        void playEnter() {
            enterStartMs = android.os.SystemClock.uptimeMillis();
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            final int w = getWidth();
            final int h = getHeight();
            if (w <= 0 || h <= 0) return;
            final float cx = w / 2f;
            final float cy = h / 2f;
            final float R = Math.min(w, h) / 2f;
            final float ri = Math.max(1f, R - ringW);
            final long now = android.os.SystemClock.uptimeMillis();
            if (playing) {
                if (lastMs > 0L) {
                    angle = (angle + (now - lastMs) * 360f / 8000f) % 360f;
                }
                lastMs = now;
                postInvalidateOnAnimation();
            } else {
                lastMs = now;
            }
            float sc = 1f;
            if (enterStartMs > 0L) {
                final float p = Math.min(1f, (now - enterStartMs) / 320f);
                final float e = 1f - (float) Math.pow(1f - p, 3);
                sc = 0.55f + 0.45f * e;
                if (p >= 1f) {
                    enterStartMs = 0L;
                    sc = 1f;
                } else {
                    postInvalidateOnAnimation();
                }
            }
            clip.reset();
            clip.addCircle(cx, cy, ri, android.graphics.Path.Direction.CW);
            canvas.save();
            canvas.clipPath(clip);
            canvas.translate(cx, cy);
            canvas.rotate(angle);
            canvas.scale(sc, sc);
            if (bmp != null && bmp.getWidth() > 0 && bmp.getHeight() > 0) {
                final float d = ri * 2f;
                final float k = Math.max(d / bmp.getWidth(), d / bmp.getHeight());
                final float sw = d / k;
                final float sh = d / k;
                final float sx = (bmp.getWidth() - sw) / 2f;
                final float sy = (bmp.getHeight() - sh) / 2f;
                srcR.set(Math.round(sx), Math.round(sy), Math.round(sx + sw), Math.round(sy + sh));
                dstR.set(-ri, -ri, ri, ri);
                canvas.drawBitmap(bmp, srcR, dstR, bmpPaint);
            } else {
                canvas.drawCircle(0f, 0f, ri, bgPaint);
                if (!playing || label.length() == 0) {
                    // 与 CoverView 大面板同款占位图标/比例/颜色；未播放时不要显示歌名首字。
                    LegacyLayout.drawIconOn(canvas, "music-note", 0f, 0f, ri * 0.88f, 0xFF9A9A9A);
                } else {
                    glyph.setTextSize(ri * 0.95f);
                    final float baseline = -(glyph.descent() + glyph.ascent()) / 2f;
                    canvas.drawText(label, 0f, baseline, glyph);
                }
            }
            canvas.restore();
            // 环形进度：贴着内沿画，不把小胶囊变大。
            final float rr = ri - ringW / 2f;
            ringBox.set(cx - rr, cy - rr, cx + rr, cy + rr);
            ringTrack.setColor((LegacyLayout.C_ACCENT & 0x00FFFFFF) | 0x40000000);
            canvas.drawArc(ringBox, -90f, 360f, false, ringTrack);
            if (percent > 0) {
                ringArc.setColor(LegacyLayout.C_ACCENT);
                canvas.drawArc(ringBox, -90f, 360f * percent / 100f, false, ringArc);
            }
        }
    }

    static final class CanvasList extends View {
        private final Paint rowBg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rowText = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rowTextSelected = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rowSub = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rowSubSelected = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rowSelected = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint divider = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rowSourcePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private String[] items = new String[0];
        private String[] itemSources = new String[0];
        private String[] itemStatuses = new String[0];
        private final Paint rowStatusBg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rowStatusText = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF statusTmp = new android.graphics.RectF();
        private boolean loading;
        private final Paint skelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF skelTmp = new android.graphics.RectF();

        void setLoading(boolean on) {
            if (loading == on) return;
            loading = on;
            pressedRow = -1;
            requestLayout();
            invalidate();
        }

        /** 与 items 对齐的音源缩写（空串 = 不画）；FormState 每轮 bind 都会同步。 */
        void setItemSources(String[] sources) {
            itemSources = sources == null ? new String[0] : sources;
            invalidate();
        }

        /** 曲目状态：VIP / 付费 / 无版权（空串 = 不画）。 */
        void setItemStatuses(String[] statuses) {
            itemStatuses = statuses == null ? new String[0] : statuses;
            invalidate();
        }

        private int statusColor(String st) {
            if ("无版权".equals(st)) return LegacyLayout.C_ERROR;
            if ("付费".equals(st)) return LegacyLayout.C_WARM;
            return LegacyLayout.C_ACCENT;
        }

        CanvasList(Context ctx) {
            super(ctx);
            rowBg.setColor(Color.TRANSPARENT);
            rowText.setColor(LegacyLayout.C_TEXT);
            // 夜航电台：曲目行两行（标题 / 艺术家 · 专辑），正文 13sp，副行 10.5sp。
            rowText.setTextSize(Tokens.sp(ctx, 13f));
            rowText.clearShadowLayer();
            rowSub.setTextSize(Tokens.sp(ctx, 10.5f));
            rowSub.setColor(LegacyLayout.C_TEXT_DIM);
            rowSub.clearShadowLayer();
            rowSubSelected.set(rowSub);
            rowTextSelected.set(rowText);
            rowTextSelected.setColor(LegacyLayout.C_ACCENT);
            rowTextSelected.clearShadowLayer();
            rowTextSelected.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            // 选中底色：primary 的 12% 状态层。用 ALPHA_PRESS_STATE_LAYER 而不是
            // 写死数值 —— 选中态的强度必须和按压态同一套标度，否则两者叠在一起
            // 会出现"点一下比选中还深"的错觉。
            rowSelected.setColor(LegacyLayout.C_ACCENT);
            rowSelected.setAlpha(Math.round(255 * Tokens.ALPHA_PRESS_STATE_LAYER));
            divider.setColor((LegacyLayout.C_TEXT_MUTED & 0x00FFFFFF) | 0x33000000);
            // 分隔线厚度走令牌（Tokens.DIVIDER_THICKNESS），不写字面量 ——
            // 这条是 t6 设计门禁 E5 抓出来的：原代码写死 1f，换到高密度屏上
            // 分隔线会变成「1px 还是 2px」的不确定状态。
            divider.setStrokeWidth(Tokens.dp(ctx, Tokens.DIVIDER_THICKNESS));
            rowPressed.setColor(LegacyLayout.C_ACCENT);
            rowPressed.setAlpha(Math.round(255 * Tokens.ALPHA_PRESS_STATE_LAYER));
            rowStatusText.setTextSize(Tokens.sp(ctx, 8.5f));
            rowStatusText.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            rowStatusText.setTextAlign(Paint.Align.LEFT);
            pressedInit = true;
        }

        /** 有放不下的行 → 每帧重绘推进跑马灯。 */
        private boolean marqueeActive = false;
        private long marqueeStartMs = android.os.SystemClock.uptimeMillis();

        void setItems(String[] newItems) {
            final String[] arr = newItems == null ? new String[0] : newItems;
            final boolean same = java.util.Arrays.equals(items, arr);
            items = arr;
            if (same) {
                // 内容没变（bind 被反复调用时）：不能重置跑马灯起点，
                // 否则列表变窄后循环滚动每来一次 bind 就被拉回开头（「直接跳回头部」）。
                return;
            }
            marqueeStartMs = android.os.SystemClock.uptimeMillis();
            // 内容变了高度可能变（行数变了）：必须 requestLayout，
            // 只 invalidate 的话 ScrollView 还以为内容高不变，滚不到新增的行。
            requestLayout();
            invalidate();
            // 6.5.19：列表内容换了（切源/换页签/加载完），高亮行位置也变了，
            // 重新把当前高亮行滚进可视区。
            if (selected >= 0) {
                pendingScrollRow = selected;
                pendingScrollTries = 0;
                scheduleScrollToSelected();
            }
        }

        /** 当前选中行（-1 = 无）。绘制时高亮，点击时由触摸处理更新。 */
        private int selected = -1;
        /** 手指按住的行（-1 = 无）：按下整行高亮（MD3 状态层 12%）。 */
        private int pressedRow = -1;
        private final Paint rowPressed = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean pressedInit = false;
        /** 行点击回调（下标；越界不回调）。 */
        private RowTapListener onRowTap;

        /** 行点击监听。用自定义接口而不是 OnClickListener：需要行下标。 */
        interface RowTapListener {
            void onRowTap(int index);
        }

        /** 待滚入可视区的高亮行（-1 = 无）。6.5.19：面板刚重建时 ScrollView 还没
         *  布局（getHeight()==0），当时的 setSelected 直接放弃而且不会再来一次，
         *  所以“高亮了但不自动定位”。现在改成 post 出去、拿不到高度就下一帧重试。 */
        private int pendingScrollRow = -1;
        private int pendingScrollTries = 0;
        /** 6.7.31：这个时间之前不要自动「滚到正在播放行」（「更多」展开/收起要自己定位）。 */
        private long autoScrollOffUntil = 0L;

        void suppressAutoScroll(long ms) {
            autoScrollOffUntil = android.os.SystemClock.uptimeMillis() + Math.max(0L, ms);
            pendingScrollRow = -1;
        }

        /** 6.7.41：强制滚到当前选中行（即便选中下标没变，也用于进游戏/切回页签时主动定位）。 */
        void scrollToSelectedNow() {
            if (selected < 0) return;
            autoScrollOffUntil = 0L;
            pendingScrollRow = selected;
            pendingScrollTries = 0;
            scheduleScrollToSelected();
        }

        void setSelected(int index) {
            final boolean changed = (selected != index);
            if (changed) {
                selected = index;
                invalidate();
            }
            if (index < 0) {
                pendingScrollRow = -1;
                return;
            }
            // 6.7.31：被抑制期间就不自动定位（否则会把刚设好的滚动位置又滚走）
            if (android.os.SystemClock.uptimeMillis() < autoScrollOffUntil) {
                pendingScrollRow = -1;
                return;
            }
            // 换了高亮行 → 一定要跟着滚；没换但上次没滚成功 → 接着试。
            if (changed || pendingScrollRow == index) {
                pendingScrollRow = index;
                pendingScrollTries = 0;
                scheduleScrollToSelected();
            }
        }

        /** 把高亮行滚进可视区；布局未就绪时下一帧重试（最多等 20 帧）。 */
        private void scheduleScrollToSelected() {
            post(new Runnable() {
                @Override public void run() {
                    final int idx = pendingScrollRow;
                    if (idx < 0) return;
                    if (android.os.SystemClock.uptimeMillis() < autoScrollOffUntil) {
                        pendingScrollRow = -1;   // 6.7.31
                        return;
                    }
                    final int rowH = Tokens.dp(getContext(), Tokens.LIST_ROW_HEIGHT);
                    final ViewParent parent = getParent();
                    if (!(parent instanceof android.widget.ScrollView)) {
                        pendingScrollRow = -1;
                        return;
                    }
                    final android.widget.ScrollView sv = (android.widget.ScrollView) parent;
                    final int viewH = sv.getHeight();
                    if (viewH <= 0) {
                        if (pendingScrollTries++ < 20) {
                            scheduleScrollToSelected();
                        } else {
                            pendingScrollRow = -1;
                        }
                        return;
                    }
                    pendingScrollRow = -1;
                    // 已经被用户手动划过 / 不在可视区才对：只滚到“能看见”为止，不抢镜头。
                    final int rowTop = idx * rowH;
                    final int rowBottom = rowTop + rowH;
                    final int sy = sv.getScrollY();
                    if (rowTop < sy) {
                        sv.smoothScrollTo(0, Math.max(0, rowTop - rowH));
                    } else if (rowBottom > sy + viewH) {
                        sv.smoothScrollTo(0, Math.max(0, rowBottom - viewH + rowH));
                    }
                }
            });
        }

        void setOnRowTapListener(RowTapListener listener) {
            onRowTap = listener;
            setClickable(listener != null);
        }
        /** 行右侧「＋」：加到下一首播放。 */
        interface RowNextListener {
            void onRowAddNext(int index);
        }
        private RowNextListener onRowNext;
        void setOnRowNextListener(RowNextListener listener) {
            onRowNext = listener;
            invalidate();
        }
        /** 「＋」热区：右移并收窄到 48dp，图标贴近右缘，不再留一大片空白可点区。 */
        private float nextZonePx() {
            return Tokens.dp(getContext(), 48f);
        }

        /** 「＋」专用画笔：比正文大 1.5 倍、主色、居中。 */
        private final Paint rowNextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean rowNextInit;
        /** 行右端「♡ 收藏」：紧挨在「＋」左侧。 */
        interface RowFavListener {
            void onRowFav(int index);
        }
        private RowFavListener onRowFav;
        void setOnRowFavListener(RowFavListener listener) {
            onRowFav = listener;
            invalidate();
        }
        private float favZonePx() {
            return Tokens.dp(getContext(), 48f);
        }
        private final Paint rowFavPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rowFavFill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean rowFavInit;
        /** 行内收藏的本地乐观状态（key=行文本）：之前每行都画成亮色像「全部已收藏」，
         *  现在默认灰描边（未收藏），点一下翻成填充红（已收藏），真正结果由 native 回推。 */
        private final java.util.HashMap<String, Boolean> favLocal = new java.util.HashMap<String, Boolean>();
        private boolean[] favStates;
        void setFavStates(boolean[] arr) {
            favStates = arr;
            // 服务端/后端回推后清除乐观状态，避免「实际取消成功但爱心仍亮」。
            favLocal.clear();
            invalidate();
        }
        private static boolean isBackRow(String s) {
            return s != null && s.startsWith("← 返回");
        }

        /**
         * 把触摸的 y 换算成行下标。
         *
         * 注意这里**不再加 scroll**：滚动由外层 {@link android.widget.ScrollView}
         * 负责，本 View 的坐标已经是"内容坐标"——ScrollView 会整体平移本 View，
         * 传进来的 `getY()` 就是相对本 View 顶部的量。再自己加一次 scroll 会
         * 双重计算，滚到中间之后点哪行都错（这正是把滚动交给系统后必须同步删掉的旧逻辑）。
         */
        private int indexAt(float y) {
            final int rowH = Tokens.dp(getContext(), Tokens.LIST_ROW_HEIGHT);
            if (rowH <= 0) {
                return -1;
            }
            final int i = (int) (y / rowH);
            return i >= 0 && i < items.length ? i : -1;
        }

        /**
         * 行点击。
         *
         * **只处理 DOWN 与 UP 且未移动**的情形：滚动由 ScrollView 处理，
         * 它在越过 touchSlop 后会调 `requestDisallowInterceptTouchEvent` 抢走手势，
         * 那种情况下我们收不到 UP，自然也不会误触发点击。
         */
        @Override
        public boolean onTouchEvent(android.view.MotionEvent event) {
            if (onRowTap == null) {
                return super.onTouchEvent(event);
            }
            final int action = event.getActionMasked();
            if (action == android.view.MotionEvent.ACTION_DOWN) {
                pressedRow = indexAt(event.getY());
                if (pressedRow >= 0) {
                    // 按下有手感反馈（轻震一下）
                    performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                }
                invalidate();
            } else if (action == android.view.MotionEvent.ACTION_UP) {
                final int i = indexAt(event.getY());
                pressedRow = -1;
                invalidate();
                if (i >= 0) {
                    if (onRowNext != null && !isBackRow(items[i])
                            && event.getX() >= getWidth() - nextZonePx()) {
                        onRowNext.onRowAddNext(i);
                    } else if (onRowFav != null && !isBackRow(items[i])
                            && event.getX() >= getWidth() - nextZonePx() - favZonePx()
                            && event.getX() < getWidth() - nextZonePx()) {
                        // 先本地翻转（立刻看到爱心变红/变灰），再通知 native
                        final String fk = items[i] == null ? "" : items[i];
                        final Boolean fo = favLocal.get(fk);
                        final boolean cur = fo != null ? fo.booleanValue()
                                : (favStates != null && i < favStates.length && favStates[i]);
                        favLocal.put(fk, !cur);
                        invalidate();
                        onRowFav.onRowFav(i);
                    } else if (onRowTap != null) {
                        onRowTap.onRowTap(i);
                    }
                }
            } else if (action == android.view.MotionEvent.ACTION_CANCEL) {
                pressedRow = -1;
                invalidate();
            }
            // 返回 true 让按压态成立（否则 DOWN 会被父级拿走，UP 也收不到）。
            return true;
        }

        /**
         * 上报**完整内容高度**。
         *
         * ScrollView 只在子 View 比视口高时才可滚动，而默认的
         * `WRAP_CONTENT` 对纯自绘 View 会测量成 0（没有子 View 撑开）。
         * 所以必须自己算：`行数 × 行高`；空态时至少给一行高，
         * 否则"暂无条目"会被测量成 0 高、一个字都看不见。
         */
        /** 6.5.21 行标题跑马灯（把 6.2.1 的这个函数搬回来）：放得下直接画，超宽就滞动。 */
        private void drawRowTitle(Canvas canvas, String text, float x, float y,
                                  float maxW, Paint paint) {
            if (text == null || text.length() == 0) return;
            final float tw = paint.measureText(text);
            if (tw <= maxW) {
                canvas.drawText(text, x, y, paint);
                return;
            }
            if (getWindowVisibility() != VISIBLE || !isShown()) {
                drawFittedText(canvas, text, x, y, maxW, paint);
                return;
            }
            final float gap = Tokens.dp(getContext(), 40f);
            final float speed = Tokens.dp(getContext(), 30f);
            final float cycle = tw + gap;
            final float off = ((android.os.SystemClock.uptimeMillis() - marqueeStartMs)
                    / 1000f * speed) % cycle;
            canvas.drawText(text, x - off, y, paint);
            canvas.drawText(text, x - off + cycle, y, paint);
            marqueeActive = true;
        }

        /** 单行放不下时用省略号截断（不移动文字）。 */
        private static void drawFittedText(Canvas canvas, String text, float x, float y,
                                           float maxW, Paint paint) {
            if (text == null || text.length() == 0) return;
            if (paint.measureText(text) <= maxW) {
                canvas.drawText(text, x, y, paint);
                return;
            }
            String cut = text;
            while (cut.length() > 1 && paint.measureText(cut + "…") > maxW) {
                cut = cut.substring(0, cut.length() - 1);
            }
            canvas.drawText(cut + "…", x, y, paint);
        }

        private void drawLoading(Canvas canvas, int rowH) {
            final float left = Tokens.dp(getContext(), Tokens.SPACE_LG);
            final long now = android.os.SystemClock.uptimeMillis();
            final float phase = (now % 1200L) / 1200f;
            final float pulse = 0.5f - 0.5f * (float) Math.cos(phase * Math.PI * 2.0);
            skelPaint.setColor(LegacyLayout.C_TEXT_MUTED);
            skelPaint.setAlpha(20 + Math.round(34f * pulse));
            final float right = Math.max(left + Tokens.dp(getContext(), 80f),
                    getWidth() - Tokens.dp(getContext(), Tokens.SPACE_LG));
            final int loadingRows = Math.max(4, items.length);
            for (int i = 0; i < loadingRows; i++) {
                final float top = i * rowH;
                final float cy = top + rowH / 2f;
                final float titleH = Tokens.dp(getContext(), 8f);
                final float subH = Tokens.dp(getContext(), 6f);
                final float titleW = Math.min(right - left,
                        (right - left) * 0.58f);
                skelTmp.set(left, cy - titleH - Tokens.dp(getContext(), 3f),
                        left + titleW, cy - Tokens.dp(getContext(), 3f));
                canvas.drawRoundRect(skelTmp, titleH / 2f, titleH / 2f, skelPaint);
                final float subW = Math.min(right - left,
                        (right - left) * 0.36f);
                skelTmp.set(left, cy + Tokens.dp(getContext(), 3f),
                        left + subW, cy + Tokens.dp(getContext(), 3f) + subH);
                canvas.drawRoundRect(skelTmp, subH / 2f, subH / 2f, skelPaint);
                canvas.drawLine(0, top + rowH, getWidth(), top + rowH, divider);
            }
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            final int rowH = Tokens.dp(getContext(), Tokens.LIST_ROW_HEIGHT);
            // 加载态保留原列表高度（至少 4 行），否则 ScrollView 会把滚动位置夹回顶部。
            final int rows = loading ? Math.max(4, items.length) : Math.max(1, items.length);
            final int contentH = rows * rowH;
            final int w = resolveSize(getSuggestedMinimumWidth(), widthSpec);
            setMeasuredDimension(w, resolveSize(contentH, heightSpec));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            final int rowH = Tokens.dp(getContext(), Tokens.LIST_ROW_HEIGHT);
            if (rowH <= 0) {
                return;
            }
            if (loading) {
                drawLoading(canvas, rowH);
                postInvalidateOnAnimation();
                return;
            }
            // 全量绘制：视口裁剪由 ScrollView 的 clipChildren 完成，
            // 我们只画自己这块内容（行数通常是个位数到几十，全画没有性能问题）。
            marqueeActive = false;
            final float leftPx = Tokens.dp(getContext(), Tokens.SPACE_LG);
            final float rightZone = ((onRowNext != null) ? nextZonePx() : 0f)
                    + ((onRowFav != null) ? favZonePx() : 0f)
                    + (((onRowNext == null) && (onRowFav == null))
                            ? Tokens.dp(getContext(), Tokens.SPACE_LG) : 0f);
            final float availW = Math.max(20f, getWidth() - leftPx - rightZone
                    - Tokens.dp(getContext(), Tokens.SPACE_SM));
            final float marqueeGap = Tokens.dp(getContext(), 40f);
            final float marqueeSpeed = Tokens.dp(getContext(), 30f);  // 每秒 30dp
            final long nowMs = android.os.SystemClock.uptimeMillis();
            for (int i = 0; i < items.length; i++) {
                final float top = i * rowH;
                canvas.drawRect(0, top, getWidth(), top + rowH, rowBg);
                if (i == selected) {
                    // 选中行：用 primary 的低透明度填充，不用纯色块——
                    // 纯色块会盖住文字对比度，而列表在深色主题下最容易"糊成一片"。
                    canvas.drawRect(0, top, getWidth(), top + rowH, rowSelected);
                }
                if (i == pressedRow) {
                    // 按住的行：再叠一层状态层（比选中态稍亮，手指抬起来就消失）
                    canvas.drawRect(0, top, getWidth(), top + rowH, rowPressed);
                }
                // 行首音源示意：用该行所属音源图标的主色小圆点（跨源/播放队列混合时逐行不同）。
                final int srcColor = i < itemSources.length
                        ? SourceLogos.primaryForCode(itemSources[i]) : 0;
                if (srcColor != 0) {
                    rowSourcePaint.setColor(srcColor);
                    canvas.drawCircle(Tokens.dp(getContext(), 5f),
                            top + rowH / 2f, Tokens.dp(getContext(), 2.2f), rowSourcePaint);
                }
                final float singleBaseline = top + rowH / 2f + rowText.getTextSize() / 3f;
                final Paint tp = (i == selected) ? rowTextSelected : rowText;
                final Paint sp = (i == selected) ? rowSubSelected : rowSub;
                final String raw = items[i] == null ? "" : items[i];
                final String label = Lang.t(raw);
                // 旧后端把曲目压成「标题 — 艺术家 · 专辑」；保留可读的副行，不丢信息。
                // 没有分隔符的行（返回行 / 歌单名）仍单行居中。
                String title = label;
                String sub = "";
                if (!isBackRow(raw)) {
                    final int sep = label.indexOf(" — ");
                    if (sep > 0) {
                        title = label.substring(0, sep);
                        sub = label.substring(sep + 3);
                    }
                }
                // 状态徽标：VIP / 付费 / 无版权。占用行首一小段，标题相应右移。
                float rowLeft = leftPx;
                float rowAvail = availW;
                final String rawStatus = i < itemStatuses.length && itemStatuses[i] != null
                        ? itemStatuses[i] : "";
                if (!rawStatus.isEmpty() && !isBackRow(raw)) {
                    final String st = Lang.t(rawStatus);
                    final int sc = statusColor(rawStatus);
                    rowStatusText.setTextSize(Tokens.sp(getContext(), 8.5f));
                    final float tw = rowStatusText.measureText(st);
                    final float bw = tw + Tokens.dp(getContext(), 12f);
                    final float bh = Tokens.dp(getContext(), 17f);
                    final float bx = leftPx;
                    final float by = top + rowH / 2f;
                    rowStatusBg.setColor(sc);
                    rowStatusBg.setAlpha(Math.round(255 * 0.16f));
                    statusTmp.set(bx, by - bh / 2f, bx + bw, by + bh / 2f);
                    canvas.drawRoundRect(statusTmp, bh / 2f, bh / 2f, rowStatusBg);
                    rowStatusText.setColor(sc);
                    final Paint.FontMetrics sfm = rowStatusText.getFontMetrics();
                    canvas.drawText(st, bx + (bw - tw) / 2f,
                            by - (sfm.ascent + sfm.descent) / 2f, rowStatusText);
                    rowLeft += bw + Tokens.dp(getContext(), 6f);
                    rowAvail = Math.max(20f, rowAvail - (bw + Tokens.dp(getContext(), 6f)));
                }
                // 文字只在行内自己的宽度里画；不放跑马灯（持续运动抢注意力）。
                canvas.save();
                canvas.clipRect(rowLeft, top, rowLeft + rowAvail, top + rowH);
                if (sub.length() > 0) {
                    final float tBase = top + rowH * 0.36f + tp.getTextSize() * 0.36f;
                    final float sBase = top + rowH * 0.70f + sp.getTextSize() * 0.36f;
                    drawRowTitle(canvas, title, rowLeft, tBase, rowAvail, tp);
                    drawFittedText(canvas, sub, rowLeft, sBase, rowAvail, sp);
                } else {
                    drawRowTitle(canvas, title, rowLeft, singleBaseline, rowAvail, tp);
                }
                canvas.restore();
                if (onRowNext != null && !isBackRow(items[i])) {
                    // 「＋ 加至队列」：直接用用户图标集的 plus，不再用「＋」文本字形。
                    final float zone = nextZonePx();
                    final float cx = getWidth() - zone / 2f;
                    LegacyLayout.drawIconOn(canvas, "plus", cx, top + rowH / 2f,
                            rowText.getTextSize() * 1.15f, LegacyLayout.C_ACCENT);
                }
                if (onRowFav != null && !isBackRow(items[i])) {
                    final String fkey = items[i] == null ? "" : items[i];
                    final Boolean flo = favLocal.get(fkey);
                    final boolean freal = favStates != null && i < favStates.length && favStates[i];
                    final boolean favOn = flo != null ? flo.booleanValue() : freal;
                    final float hx = getWidth() - nextZonePx() - favZonePx() / 2f;
                    final float hy = top + rowH / 2f;
                    // 与播放器爱心统一：用户图标集 heart / heart-filled。
                    LegacyLayout.drawIconOn(canvas, favOn ? "heart-filled" : "heart",
                            hx, hy, rowText.getTextSize() * 1.15f, LegacyLayout.C_ACCENT);
                }
                canvas.drawLine(0, top + rowH, getWidth(), top + rowH, divider);
            }
            if (items.length == 0) {
                // 空态也要有东西：否则用户会以为列表没加载出来。
                canvas.drawText(Lang.t("暂无条目"), Tokens.dp(getContext(), Tokens.SPACE_LG),
                        rowH / 2f + rowText.getTextSize() / 3f, rowText);
            }
            if (marqueeActive) {
                // 有行在滚动：让下一帧继续画（约 60fps）。
                postInvalidateOnAnimation();
            }
        }
    }

    // ------------------------------------------------------------------
    // 自绘歌词视图：多行 + 当前行逐字高亮 + 拖动滚动 + 松手自动滑回当前行
    // ------------------------------------------------------------------
    // ------------------------------------------------------------------
    // 屏幕悬浮歌词（2D）：重写自上游老版本 HudUi 的屏幕版
    // 无底板、白字深色描边、默认屏幕上方居中；直接拖动改位置。
    // 用了当前 UiState 的同步歌词与播放位置，不另维护一套歌词状态。
    // ------------------------------------------------------------------
    static final class FloatingLyricView extends View {
        private final UiState state;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint measure = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean enabled;
        private float fontSizeSp = 26f;
        private android.graphics.Typeface typeface = android.graphics.Typeface.DEFAULT_BOLD;
        private float xFrac = 0.5f, yFrac = 0.14f;
        private String shown = "", previous = "";
        private long shownAt = 0L, previousAt = 0L;
        private int lastVersion = -1;
        private float hitL, hitR, hitT, hitB;
        private boolean hasHit;
        private boolean dragging;
        private float downX, downY, startXFrac, startYFrac;
        private Runnable onPositionChanged;

        FloatingLyricView(Context ctx, UiState st) {
            super(ctx);
            state = st;
            fill.setTextAlign(Paint.Align.LEFT);
            fill.setColor(0xFFFFFFFF);
            fill.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            edge.setTextAlign(Paint.Align.LEFT);
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeJoin(Paint.Join.ROUND);
            edge.setColor(0xFF000000);
            edge.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            measure.setTextAlign(Paint.Align.LEFT);
            measure.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            setClickable(false);
            setFocusable(false);
        }

        void setFontSizeSp(float sp) {
            fontSizeSp = Math.max(12f, Math.min(56f, sp));
            invalidate();
        }

        void setTypeface(android.graphics.Typeface tf) {
            typeface = tf == null ? android.graphics.Typeface.DEFAULT_BOLD : tf;
            fill.setTypeface(typeface);
            edge.setTypeface(typeface);
            measure.setTypeface(typeface);
            invalidate();
        }

        void setLyricEnabled(boolean on) {
            enabled = on;
            setVisibility(on ? View.VISIBLE : View.GONE);
            if (!on) {
                shown = "";
                previous = "";
                hasHit = false;
                dragging = false;
            }
            invalidate();
        }

        boolean isEnabledNow() { return enabled; }

        void setPosition(float x, float y) {
            xFrac = clampFrac(x);
            yFrac = clampFrac(y);
            invalidate();
        }

        float xFraction() { return xFrac; }
        float yFraction() { return yFrac; }
        void setOnPositionChanged(Runnable r) { onPositionChanged = r; }
        private static float clampFrac(float v) {
            return Math.max(0.06f, Math.min(0.94f, v));
        }

        /** 6.6.0：当前行的翻译（悬浮歌词也要显示翻译）。 */
        private String currentTrans() {
            if (!enabled || state == null || !state.floatTransOn || !state.lyricTransOn) return "";
            final int n = state.lyricTexts.length;
            if (n <= 0) return "";
            int idx = state.activeLyricAt(state.positionMs);
            if (idx < 0) idx = 0;
            if (idx >= n) idx = n - 1;
            if (idx >= state.lyricTrans.length) return "";
            final String t = state.lyricTrans[idx];
            return t == null ? "" : t;
        }

        private String currentLine() {
            if (!enabled || state == null) return "";
            final int n = state.lyricTexts.length;
            if (n <= 0) return "";
            int idx = state.activeLyricAt(state.positionMs);
            if (idx < 0) idx = 0;
            if (idx >= n) idx = n - 1;
            final String t = state.lyricTexts[idx];
            return t == null ? "" : t;
        }

        private static float smooth(float t) {
            t = Math.max(0f, Math.min(1f, t));
            return t * t * (3f - 2f * t);
        }

        private float fitSize(String txt, float basePx, float maxW) {
            if (txt == null || txt.isEmpty()) return basePx;
            measure.setTextSize(basePx);
            final float w = measure.measureText(txt);
            return w > maxW && w > 1f ? basePx * maxW / w : basePx;
        }

        private float baselineFor(float textSize, float cy) {
            fill.setTextSize(textSize);
            final Paint.FontMetrics fm = fill.getFontMetrics();
            return cy - (fm.ascent + fm.descent) * 0.5f;
        }

        private void drawOutlined(Canvas c, String txt, float x, float baseline, int alpha) {
            if (txt == null || txt.isEmpty() || alpha <= 0) return;
            edge.setStrokeWidth(Math.max(Tokens.dp(getContext(), 1.2f),
                    fill.getTextSize() * 0.075f));
            fill.setAlpha(Math.max(0, Math.min(255, alpha)));
            edge.setAlpha(Math.max(0, Math.min(255, (int) (alpha * 0.78f))));
            c.drawText(txt, x, baseline, edge);
            c.drawText(txt, x, baseline, fill);
        }

        private void drawExplosion(Canvas c, String txt, float basePx, float maxW,
                                   float cx, float cy, long age) {
            final float e = Math.max(0f, Math.min(1f, age / 620f));
            final float die = e * e;
            final float size = fitSize(txt, basePx, maxW);
            final float scale = 1f - 0.85f * die;
            final int alpha = Math.round((1f - e) * 255f);
            measure.setTextSize(size);
            final float total = measure.measureText(txt);
            float pen = cx - total * 0.5f;
            final float base = baselineFor(size, cy);
            int i = 0;
            int seq = 0;
            while (i < txt.length()) {
                int cp = txt.codePointAt(i);
                int n = Character.charCount(cp);
                String one = txt.substring(i, i + n);
                float cw = measure.measureText(one);
                int h = (seq + 1) * 0x9E3779B9;
                h ^= h >>> 15; h *= 0x85EBCA6B; h ^= h >>> 13;
                float hx = ((h & 0xFF) / 255f - 0.5f) * 2f;
                float hy = (((h >>> 8) & 0xFF) / 255f - 0.5f) * 2f;
                float dx = hx * size * 1.6f * die;
                float dy = hy * size * 1.6f * die;
                fill.setTextSize(size * scale);
                edge.setTextSize(size * scale);
                drawOutlined(c, one, pen + dx, base + dy, alpha);
                pen += cw;
                i += n;
                seq++;
            }
        }

        private void drawCurrent(Canvas c, String txt, float size, float cx, float cy,
                                 int alpha) {
            fill.setTextSize(size);
            edge.setTextSize(size);
            final Paint.FontMetrics fm = fill.getFontMetrics();
            final float tw = fill.measureText(txt);
            final float baseline = cy - (fm.ascent + fm.descent) * 0.5f;
            drawOutlined(c, txt, cx - tw * 0.5f, baseline, alpha);
        }

        @Override
        protected void onDraw(Canvas c) {
            if (!enabled || getWidth() <= 0 || getHeight() <= 0) return;
            final String line = currentLine();
            final long now = android.os.SystemClock.uptimeMillis();
            if (line.isEmpty()) {
                shown = "";
                previous = "";
                hasHit = false;
                return;
            }
            if (state.lyricVersion != lastVersion) {
                lastVersion = state.lyricVersion;
                shown = "";
                previous = "";
            }
            if (!line.equals(shown)) {
                if (!shown.isEmpty()) {
                    previous = shown;
                    previousAt = now;
                }
                shown = line;
                shownAt = now;
            }
            final float maxW = getWidth() * 0.90f;
            final float basePx = Tokens.sp(getContext(), fontSizeSp);
            final float cx = xFrac * getWidth();
            final float cy = yFrac * getHeight();
            boolean animating = false;
            if (!previous.isEmpty()) {
                final long age = now - previousAt;
                if (age >= 0 && age < 620L) {
                    drawExplosion(c, previous, basePx, maxW, cx, cy, age);
                    animating = true;
                } else {
                    previous = "";
                }
            }
            final long age = Math.max(0L, now - shownAt);
            final float appear = age < 420L ? smooth(age / 420f) : 1f;
            final float pulse = state.playing
                    ? 0.94f + 0.06f * (float) Math.sin((now % 4200L) / 4200.0 * Math.PI * 2.0)
                    : 1f;
            final float alpha = appear * pulse;
            final float scale = 0.95f + 0.05f * appear;
            final float size = fitSize(line, basePx, maxW) * scale;
            drawCurrent(c, line, size, cx, cy, Math.round(alpha * 255f));
            // 6.6.0：主行下方画翻译行（稍小、稍淡）
            final String trans = currentTrans();
            if (!trans.isEmpty()) {
                final float trPx = Math.max(Tokens.sp(getContext(), 12f), size * 0.58f);
                final float trSize = fitSize(trans, trPx, maxW);
                fill.setTextSize(size);
                final Paint.FontMetrics mfm = fill.getFontMetrics();
                final float mainBottom = cy + (mfm.descent - mfm.ascent) * 0.5f;   // 主行下沿
                fill.setTextSize(trSize);
                edge.setTextSize(trSize);
                final Paint.FontMetrics tfm = fill.getFontMetrics();
                // 6.6.1：翻译行整体放在主行下沿之下（+6dp），不再压在主行上
                final float trBase = mainBottom + Tokens.dp(getContext(), 6f) - tfm.ascent;
                final float tw2 = fill.measureText(trans);
                drawOutlined(c, trans, cx - tw2 * 0.5f, trBase, Math.round(alpha * 235f));
            }
            // 命中区按正文基础字号算，拖动/点击时好按。
            final float hitSize = fitSize(line, basePx, maxW);
            measure.setTextSize(hitSize);
            final float hw = measure.measureText(line);
            hitL = cx - hw * 0.5f - Tokens.dp(getContext(), 10f);
            hitR = cx + hw * 0.5f + Tokens.dp(getContext(), 10f);
            hitT = cy - hitSize * 0.60f - Tokens.dp(getContext(), 10f);
            hitB = cy + hitSize * 0.60f + Tokens.dp(getContext(), 10f);
            hasHit = true;
            if (state.playing || animating || appear < 1f) {
                postInvalidateOnAnimation();
            }
        }

        @Override
        public boolean onTouchEvent(android.view.MotionEvent ev) {
            if (!enabled || !hasHit) return false;
            final float x = ev.getX(), y = ev.getY();
            switch (ev.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    if (x < hitL || x > hitR || y < hitT || y > hitB) return false;
                    dragging = true;
                    downX = x;
                    downY = y;
                    startXFrac = xFrac;
                    startYFrac = yFrac;
                    final android.view.ViewParent p = getParent();
                    if (p != null) p.requestDisallowInterceptTouchEvent(true);
                    return true;
                case android.view.MotionEvent.ACTION_MOVE:
                    if (!dragging) return false;
                    xFrac = clampFrac(startXFrac + (x - downX) / Math.max(1f, getWidth()));
                    yFrac = clampFrac(startYFrac + (y - downY) / Math.max(1f, getHeight()));
                    invalidate();
                    return true;
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    if (!dragging) return false;
                    dragging = false;
                    if (onPositionChanged != null) onPositionChanged.run();
                    return true;
                default:
                    return false;
            }
        }
    }

    static final class LyricView extends View {
        private final UiState state;
        private final Paint dimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint actPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint hiPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint trPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint roPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint timePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint selPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint selBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint iconBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint iconFgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float rowH = 46f;
        private float scroll = 0f;
        private float target = 0f;
        private float animFrom = 0f;
        private long animStart = 0L;
        private boolean animating = false;
        private boolean dragging = false;
        private float lastTouchY = 0f;
        private long returnAt = 0L;
        private int lastActive = -1;
        private int lastVersion = -1;
        /** 简略歌词（机台内）显示低对比时间戳；整页歌词不显示，避免挤占。 */
        private boolean showStamps = false;
        /** 歌词页：拖动选行 + 右侧播放图标，点图标跳到该行开头并播放。 */
        private boolean seekMode = false;
        private int selectedLine = -1;
        private boolean iconTouch = false;
        private float iconX = 0f, iconY = 0f;
        private final android.widget.Scroller scroller;
        private android.view.VelocityTracker vt;
        private boolean flinging = false;
        private final Runnable tick = new Runnable() {
            @Override
            public void run() {
                invalidate();
            }
        };
        LyricView(Context ctx, UiState st) {
            super(ctx);
            state = st;
            setClickable(true);
            dimPaint.setTextAlign(Paint.Align.LEFT);
            rowH = Tokens.dp(ctx, 28f);
            dimPaint.setTextSize(Tokens.sp(ctx, 13f));
            dimPaint.setColor(LegacyLayout.C_TEXT_DIM);
            dimPaint.clearShadowLayer();
            actPaint.setTextAlign(Paint.Align.LEFT);
            actPaint.setTextSize(Tokens.sp(ctx, 15f));
            actPaint.setFakeBoldText(true);
            actPaint.setColor(LegacyLayout.C_TEXT);
            actPaint.clearShadowLayer();
            hiPaint.setTextAlign(Paint.Align.LEFT);
            hiPaint.setTextSize(Tokens.sp(ctx, 15f));
            hiPaint.setFakeBoldText(true);
            hiPaint.setColor(LegacyLayout.C_ACCENT);
            hiPaint.clearShadowLayer();
            trPaint.setTextAlign(Paint.Align.LEFT);
            trPaint.setTextSize(Tokens.sp(ctx, 10.5f));
            trPaint.setColor(LegacyLayout.C_TEXT_DIM);
            trPaint.clearShadowLayer();
            roPaint.setTextAlign(Paint.Align.LEFT);
            roPaint.setTextSize(Tokens.sp(ctx, 9.5f));
            roPaint.setColor(LegacyLayout.C_TEXT_MUTED);
            roPaint.clearShadowLayer();
            timePaint.setTextAlign(Paint.Align.LEFT);
            timePaint.setTextSize(Tokens.sp(ctx, 10.5f));
            timePaint.setColor((LegacyLayout.C_TEXT_MUTED & 0x00FFFFFF) | 0x8C000000);
            timePaint.clearShadowLayer();
            selPaint.setTextAlign(Paint.Align.LEFT);
            selPaint.setTextSize(Tokens.sp(ctx, 15f));
            selPaint.setFakeBoldText(true);
            selPaint.setColor(LegacyLayout.C_ACCENT);
            selPaint.clearShadowLayer();
            selBgPaint.setStyle(Paint.Style.FILL);
            selBgPaint.setColor(LegacyLayout.C_ACCENT);
            selBgPaint.setAlpha(40);
            iconBgPaint.setStyle(Paint.Style.FILL);
            iconBgPaint.setColor(LegacyLayout.C_ACCENT);
            iconFgPaint.setStyle(Paint.Style.FILL);
            iconFgPaint.setColor(LegacyLayout.C_ACCENT_INK);
            scroller = new android.widget.Scroller(ctx);
        }
        private float desiredRowHeight() {
            // 按实际开启且存在的副行数加高：0 行 28、1 行 43、2 行 58；
            // 关闭翻译/罗马音或平台没有数据时不会留下 60dp 的空行。
            return Tokens.dp(getContext(), 28f + 15f * state.shownExtraCount());
        }

        void onStateChanged() {
            final float desired = desiredRowHeight();
            if (Math.abs(rowH - desired) > 0.5f) {
                rowH = desired;
                lastVersion = -1;
            }
            // 不在这里把 scroll 归零：重建/刷新后的第一帧由 onDraw 按 lyricVersion
            // 直接对齐到当前行（否则每次刷新都会从第一行快速下翻到当前行）。
            invalidate();
        }
        void setShowStamps(boolean v) {
            if (showStamps != v) {
                showStamps = v;
                invalidate();
            }
        }
        void setSeekMode(boolean v) {
            if (seekMode != v) {
                seekMode = v;
                selectedLine = -1;
                iconTouch = false;
                invalidate();
            }
        }
        private static String formatStamp(long ms) {
            final long sec = Math.max(0L, ms) / 1000L;
            final long m = sec / 60L;
            final long s = sec % 60L;
            return m + ":" + (s < 10L ? "0" : "") + s;
        }
        private float centerTarget(int active, int n) {
            final float mid = Math.max(0f, (getHeight() - rowH) / 2f);
            float t = active * rowH - mid;
            if (seekMode) {
                // 歌词页要让首行/末行也能拖到中心，选中态才准确。
                return t;
            }
            final float max = Math.max(0f, n * rowH - getHeight() + rowH * 0.4f);
            if (t < 0f) {
                t = 0f;
            }
            if (t > max) {
                t = max;
            }
            return t;
        }
        private void clampScroll() {
            final int n = state.lyricTexts.length;
            if (seekMode) {
                final float mid = Math.max(0f, (getHeight() - rowH) / 2f);
                final float min = -mid;
                final float max = Math.max(min, (n - 1) * rowH - mid);
                if (scroll < min) scroll = min;
                if (scroll > max) scroll = max;
                return;
            }
            final float max = Math.max(0f, n * rowH - getHeight());
            if (scroll < 0f) {
                scroll = 0f;
            }
            if (scroll > max) {
                scroll = max;
            }
        }
        private int lineAtCenter() {
            final int n = state.lyricTexts.length;
            if (n <= 0) return -1;
            final float mid = Math.max(0f, (getHeight() - rowH) / 2f);
            int idx = Math.round((scroll + mid) / rowH);
            if (idx < 0) idx = 0;
            if (idx >= n) idx = n - 1;
            return idx;
        }
        private boolean hitSeekIcon(float x, float y) {
            if (!seekMode || selectedLine < 0) return false;
            final float hit = Tokens.dp(getContext(), 24f);
            final float dx = x - iconX, dy = y - iconY;
            return dx * dx + dy * dy <= hit * hit;
        }
        private void seekSelected() {
            if (selectedLine < 0 || selectedLine >= state.lyricTexts.length) return;
            final long ms = selectedLine < state.lyricTimes.length
                    ? Math.max(0L, state.lyricTimes[selectedLine]) : 0L;
            selectedLine = -1;
            iconTouch = false;
            lastActive = -1;
            animating = false;
            returnAt = 0L;
            invalidate();
            UiShell.seekToLyricMs(ms);
        }
        private int scrollMinY() {
            if (state.lyricTexts.length <= 0) return 0;
            if (!seekMode) return 0;
            return -Math.round(Math.max(0f, (getHeight() - rowH) / 2f));
        }
        private int scrollMaxY() {
            final int n = state.lyricTexts.length;
            if (n <= 0) return 0;
            if (!seekMode) return Math.round(Math.max(0f, n * rowH - getHeight()));
            final float mid = Math.max(0f, (getHeight() - rowH) / 2f);
            return Math.round(Math.max(-mid, (n - 1) * rowH - mid));
        }
        private void recycleVt() {
            if (vt != null) {
                try { vt.recycle(); } catch (Throwable ignored) {}
                vt = null;
            }
        }
        private void stopFling() {
            if (flinging) {
                flinging = false;
                try { scroller.forceFinished(true); } catch (Throwable ignored) {}
            }
        }
        private void startAnim(long now) {
            animFrom = scroll;
            animStart = now;
            animating = true;
        }
        @Override
        public boolean onTouchEvent(android.view.MotionEvent ev) {
            switch (ev.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    if (hitSeekIcon(ev.getX(), ev.getY())) {
                        stopFling();
                        iconTouch = true;
                        return true;
                    }
                    iconTouch = false;
                    stopFling();
                    dragging = true;
                    animating = false;
                    lastTouchY = ev.getY();
                    if (vt == null) vt = android.view.VelocityTracker.obtain();
                    else vt.clear();
                    vt.addMovement(ev);
                    final android.view.ViewParent p = getParent();
                    if (p != null) {
                        p.requestDisallowInterceptTouchEvent(true);
                    }
                    return true;
                case android.view.MotionEvent.ACTION_MOVE:
                    if (iconTouch) return true;
                    if (dragging) {
                        if (vt != null) vt.addMovement(ev);
                        final float dy = ev.getY() - lastTouchY;
                        lastTouchY = ev.getY();
                        scroll -= dy;
                        clampScroll();
                        if (seekMode) {
                            final int nl = lineAtCenter();
                            if (nl != selectedLine) {
                                selectedLine = nl;
                            }
                        }
                        returnAt = android.os.SystemClock.uptimeMillis() + 900L;
                        invalidate();
                    }
                    return true;
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    if (iconTouch) {
                        if (ev.getActionMasked() == android.view.MotionEvent.ACTION_UP) {
                            seekSelected();
                        } else {
                            iconTouch = false;
                            invalidate();
                        }
                        return true;
                    }
                    if (dragging) {
                        dragging = false;
                        int vy = 0;
                        if (vt != null) {
                            try {
                                vt.addMovement(ev);
                                if (ev.getActionMasked() == android.view.MotionEvent.ACTION_UP) {
                                    vt.computeCurrentVelocity(1000);
                                    vy = Math.round(vt.getYVelocity());
                                }
                            } catch (Throwable ignored) {}
                            recycleVt();
                        }
                        returnAt = android.os.SystemClock.uptimeMillis() + 700L;
                        final int minY = scrollMinY();
                        final int maxY = scrollMaxY();
                        if (ev.getActionMasked() == android.view.MotionEvent.ACTION_UP
                                && maxY > minY
                                && Math.abs(vy) >= Tokens.dp(getContext(), 90f)) {
                            // 歌词滑动惯性：松手后按手势速度继续滑行，命中边界自然停下。
                            animating = false;
                            flinging = true;
                            scroller.fling(0, Math.round(scroll), 0, -vy, 0, 0, minY, maxY);
                        }
                        postInvalidateOnAnimation();
                    }
                    return true;
                default:
                    return super.onTouchEvent(ev);
            }
        }
        @Override
        protected void onDraw(Canvas canvas) {
            final long now = android.os.SystemClock.uptimeMillis();
            final int n = state.lyricTexts.length;
            if (n == 0) {
                dimPaint.setTextAlign(Paint.Align.CENTER);
                canvas.drawText(Lang.t("暂无歌词"), getWidth() / 2f, getHeight() / 2f, dimPaint);
                dimPaint.setTextAlign(Paint.Align.LEFT);
                return;
            }
            final long posMs = state.positionMs;
            // 6.6.2：纯文本歌词走「整段」——不高亮当前行、不自动滚动（均分时间轴对不上）
            int active = state.lyricPlain ? -1 : state.activeLyricAt(posMs);
            if (active < 0 && !state.lyricPlain) active = 0;
            if (active >= n) active = n - 1;
            final boolean seekSel = seekMode && selectedLine >= 0;
            boolean flingDriving = false;
            if (state.lyricVersion != lastVersion) {
                // 第一帧 / 新歌词 / 界面重建：直接落在当前行，不做从第一行下翻的入场动画。
                lastVersion = state.lyricVersion;
                lastActive = active;
                selectedLine = -1;
                iconTouch = false;
                stopFling();
                target = state.lyricPlain ? 0f : centerTarget(active, n);
                scroll = target;
                animating = false;
                dragging = false;
                returnAt = 0L;
            } else {
                if (flinging) {
                    if (scroller.computeScrollOffset()) {
                        scroll = scroller.getCurrY();
                        if (seekMode) {
                            final int nl = lineAtCenter();
                            if (nl >= 0) selectedLine = nl;
                        }
                        lastActive = active;
                        animating = false;
                        flingDriving = true;
                    } else {
                        flinging = false;
                    }
                }
                if (!flingDriving) {
                    if (!seekSel) {
                        target = state.lyricPlain ? 0f : centerTarget(active, n);
                        if (active != lastActive) {
                            lastActive = active;
                            if (!dragging && now >= returnAt) {
                                startAnim(now);
                            }
                        }
                        if (animating) {
                            final float p = Math.min(1f, (now - animStart) / 260f);
                            final float e = 1f - (1f - p) * (1f - p);
                            scroll = animFrom + (target - animFrom) * e;
                            if (p >= 1f) {
                                scroll = target;
                                animating = false;
                            }
                        } else if (!dragging && now >= returnAt && Math.abs(scroll - target) > 0.5f) {
                            startAnim(now);
                        }
                    } else {
                        // 拖动选行时停止跟随播放行；选中行保持在中心附近，等用户点右侧图标。
                        lastActive = active;
                        animating = false;
                    }
                }
            }
            final float rightReserve = seekMode ? Tokens.dp(getContext(), 40f) : 0f;
            final float contentW = Math.max(1f, getWidth() - rightReserve);
            final float stampColumnW = showStamps
                    ? timePaint.measureText("00:00") + Tokens.dp(getContext(), 6f) : 0f;
            final float lyricLeft = showStamps ? stampColumnW : 0f;
            final float lyricAreaW = Math.max(1f, contentW - lyricLeft);
            final int extraCount = state.shownExtraCount();
            final boolean hasExtras = extraCount > 0;
            final float extraStep = Tokens.dp(getContext(), 15f);
            final int first = Math.max(0, (int) (scroll / rowH) - 1);
            final int last = Math.min(n - 1, (int) ((scroll + getHeight()) / rowH) + 1);
            if (seekMode) {
                // 右侧预留给播放图标，长句只画到图标左边，避免文字压到图标上。
                canvas.save();
                canvas.clipRect(0f, 0f, contentW, getHeight());
            }
            for (int i = first; i <= last; ++i) {
                final float cy = i * rowH - scroll + rowH / 2f;
                final String tr = state.lyricTransOn && i < state.lyricTrans.length
                        ? state.lyricTrans[i] : "";
                final String ro = state.lyricRomaOn && i < state.lyricRoma.length
                        ? state.lyricRoma[i] : "";
                final boolean lineHasTr = tr != null && !tr.isEmpty();
                final boolean lineHasRo = ro != null && !ro.isEmpty();
                final int lineExtras = (lineHasTr ? 1 : 0) + (lineHasRo ? 1 : 0);
                final float origCy = hasExtras ? cy - lineExtras * extraStep / 2f : cy;
                String txt = state.lyricTexts[i];
                if (txt == null) txt = "";
                final boolean selected = seekMode && i == selectedLine;
                final boolean activeLine = i == active && !selected;
                final Paint lp = selected ? selPaint : (activeLine ? actPaint : dimPaint);
                final long stamp = i < state.lyricTimes.length ? state.lyricTimes[i] : 0L;
                final String ts = showStamps ? formatStamp(stamp) : "";
                final float lyricW = lp.measureText(txt);
                final float x = lyricLeft + Math.max(0f, (lyricAreaW - lyricW) / 2f);
                if (selected) {
                    final float left = Tokens.dp(getContext(), 4f);
                    final float right = Math.max(left + 1f, contentW - Tokens.dp(getContext(), 4f));
                    canvas.drawRoundRect(new android.graphics.RectF(left, cy - rowH * 0.42f,
                            right, cy + rowH * 0.42f), Tokens.dp(getContext(), 10f),
                            Tokens.dp(getContext(), 10f), selBgPaint);
                }
                // 时间戳固定在歌词区域最左端，歌词正文仍在剩余区域内居中。
                if (showStamps) {
                    canvas.drawText(ts, 0f, cy + lp.getTextSize() * 0.36f, timePaint);
                    canvas.save();
                    canvas.clipRect(lyricLeft, cy - rowH, contentW, cy + rowH);
                }
                if (selected) {
                    canvas.drawText(txt, x, origCy + selPaint.getTextSize() * 0.36f, selPaint);
                } else if (activeLine) {
                    drawActiveLine(canvas, txt, origCy, i, posMs, x);
                } else {
                    canvas.drawText(txt, x, origCy + dimPaint.getTextSize() * 0.36f, dimPaint);
                }
                if (lineHasTr || lineHasRo) {
                    float ey = origCy + extraStep;
                    if (lineHasTr) {
                        final float tw = trPaint.measureText(tr);
                        final float tx = lyricLeft + Math.max(0f, (lyricAreaW - tw) / 2f);
                        canvas.drawText(tr, tx,
                                ey + trPaint.getTextSize() * 0.36f, trPaint);
                        ey += extraStep;
                    }
                    if (lineHasRo) {
                        final float rw = roPaint.measureText(ro);
                        final float rx = lyricLeft + Math.max(0f, (lyricAreaW - rw) / 2f);
                        canvas.drawText(ro, rx,
                                ey + roPaint.getTextSize() * 0.36f, roPaint);
                    }
                }
                if (showStamps) canvas.restore();
            }
            if (seekMode) {
                canvas.restore();
            }
            if (seekMode && selectedLine >= 0) {
                // 右侧的动作按钮：跟随选中行（拖动时选中行在中心附近），圆形 accent + 播放三角。
                final float sy = selectedLine * rowH - scroll + rowH / 2f;
                iconX = getWidth() - Tokens.dp(getContext(), 20f);
                iconY = Math.max(Tokens.dp(getContext(), 16f),
                        Math.min(getHeight() - Tokens.dp(getContext(), 16f), sy));
                canvas.drawCircle(iconX, iconY, Tokens.dp(getContext(), 14f), iconBgPaint);
                final android.graphics.Path tri = new android.graphics.Path();
                final float r = Tokens.dp(getContext(), 14f);
                tri.moveTo(iconX - r * 0.26f, iconY - r * 0.42f);
                tri.lineTo(iconX + r * 0.48f, iconY);
                tri.lineTo(iconX - r * 0.26f, iconY + r * 0.42f);
                tri.close();
                canvas.drawPath(tri, iconFgPaint);
            }
            if (state.playing || animating || flinging) {
                postInvalidateOnAnimation();
            } else if (!dragging && now < returnAt && !seekSel) {
                removeCallbacks(tick);
                postDelayed(tick, 80L);
            }
        }
        private void drawActiveLine(Canvas canvas, String txt, float cy, int idx, long posMs, float x) {
            final float baseY = cy + actPaint.getTextSize() * 0.36f;
            final float tw = actPaint.measureText(txt);
            canvas.drawText(txt, x, baseY, actPaint);
            float hiW = 0f;
            final long[] cs = idx < state.lyricCharStarts.length ? state.lyricCharStarts[idx] : null;
            final long[] ce = idx < state.lyricCharEnds.length ? state.lyricCharEnds[idx] : null;
            if (cs != null && ce != null && cs.length > 0) {
                final int chars = Math.min(cs.length, txt.length());
                int k = 0;
                while (k < chars && posMs >= ce[k]) {
                    ++k;
                }
                if (k > 0) {
                    hiW = actPaint.measureText(txt.substring(0, k));
                }
                if (k < chars && posMs >= cs[k]) {
                    final float frac = ce[k] > cs[k]
                            ? (float) (posMs - cs[k]) / (ce[k] - cs[k]) : 1f;
                    hiW += actPaint.measureText(txt.substring(k, Math.min(txt.length(), k + 1)))
                            * Math.max(0f, Math.min(1f, frac));
                }
            } else {
                // 没有逐字时间：按「本行 → 下一行」线性推进做卡拉 OK 扫光。
                final long t0 = idx < state.lyricTimes.length ? state.lyricTimes[idx] : 0L;
                long t1 = idx + 1 < state.lyricTimes.length
                        ? state.lyricTimes[idx + 1] : t0 + 4000L;
                if (t1 <= t0) {
                    t1 = t0 + 3000L;
                }
                float f = (posMs - t0) / (float) (t1 - t0);
                hiW = tw * Math.max(0f, Math.min(1f, f));
            }
            if (hiW > 0f) {
                canvas.save();
                canvas.clipRect(x, cy - rowH, x + hiW, cy + rowH);
                canvas.drawText(txt, x, baseY, hiPaint);
                canvas.restore();
            }
        }
    }

    // ------------------------------------------------------------------
    // 切歌源转场：从按钮位置扩散主题色圆覆盖整块面板，停一会再从最远处收缩削去
    // ------------------------------------------------------------------
    static final class RippleReveal extends View {
        private final float cx, cy, cornerRadius;
        private final int color;
        private final long startMs;
        private final long expandMs = 420L;
        private final long holdMs, wipeMs = 440L;
        private final String badge, label;
        private final int surface;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private Runnable onCovered;
        private boolean covered = false, finishing = false;
        private long wipeAt = -1L;
        void finishNow() {
            final long t = android.os.SystemClock.uptimeMillis() - startMs;
            final long at = Math.max(expandMs, t + 60L);
            if (wipeAt < 0 || at < wipeAt) wipeAt = at;
            postInvalidateOnAnimation();
        }
        RippleReveal(Context ctx, float cx, float cy, int color, long hold, Runnable onCovered,
                     float cornerRadius, String badge, String label) {
            super(ctx);
            this.cx = cx; this.cy = cy; this.color = color; this.holdMs = hold;
            this.onCovered = onCovered; this.cornerRadius = cornerRadius;
            this.badge = badge; this.label = label;
            this.startMs = android.os.SystemClock.uptimeMillis();
            // 主色背景不压暗（用户要求保留品牌色亮度）；图标靠径向半透明 halo 与背景
            // 区分，不用实心白/黑圆盘，避免"贴纸感"。
            this.surface = color;
            fill.setColor(surface);
            setClickable(false); setFocusable(false);
            setLayerType(LAYER_TYPE_SOFTWARE, null);
        }
        private static int luminance(int c) {
            return (((c >> 16) & 0xFF) * 299 + ((c >> 8) & 0xFF) * 587
                    + (c & 0xFF) * 114) / 1000;
        }
        private void drawBrand(Canvas c, float w, float h, float alpha) {
            if (badge == null && label == null || alpha <= 0f) return;
            final int a = Math.round(255f * Math.max(0f, Math.min(1f, alpha)));
            final Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
            t.setTextAlign(Paint.Align.CENTER);
            final float ccx = w / 2f, ccy = h / 2f;
            final boolean brightBg = luminance(surface) > 120;
            final int fg = brightBg ? 0xFF1B130A : 0xFFFFFFFF;
            if (badge != null && badge.startsWith("logo:")) {
                int li = -1;
                try { li = Integer.parseInt(badge.substring(5)); } catch (Throwable ignored) {}
                final android.graphics.Bitmap lb = SourceLogos.get(li);
                if (lb != null) {
                    // 原 SVG 图标放大为主体（低分辨率会糊，所以内嵌 192px 源），无白色圆盘。
                    final float sz = Math.min(w, h) * 0.26f;
                    final float lcy = ccy - Math.min(w, h) * 0.065f;
                    // 很淡的径向 halo：亮底偏暗、深底偏亮，只在图标边缘制造一点区分。
                    final int haloCenter = brightBg ? 0x3D000000 : 0x38FFFFFF;
                    final int haloMid = brightBg ? 0x1A000000 : 0x18FFFFFF;
                    final Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
                    halo.setShader(new android.graphics.RadialGradient(ccx, lcy, sz * 0.64f,
                            new int[]{haloCenter, haloMid, 0x00000000},
                            new float[]{0f, 0.62f, 1f}, android.graphics.Shader.TileMode.CLAMP));
                    halo.setAlpha(a);
                    c.drawCircle(ccx, lcy, sz * 0.64f, halo);
                    final Paint bp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
                    bp.setAlpha(a);
                    c.drawBitmap(lb, null, new android.graphics.RectF(
                            ccx - sz * 0.5f, lcy - sz * 0.5f,
                            ccx + sz * 0.5f, lcy + sz * 0.5f), bp);
                }
            } else if (badge != null) {
                final float br = Math.min(w, h) * 0.085f;
                t.setStyle(Paint.Style.FILL); t.setColor(0xEEFFFFFF);
                t.setAlpha(a);
                c.drawCircle(ccx, ccy - br * 0.35f, br, t);
                t.setColor(color); t.setAlpha(a); t.setFakeBoldText(true);
                t.setTextSize(br * 0.85f);
                c.drawText(badge, ccx, ccy - br * 0.35f + br * 0.31f, t);
            }
            if (label != null) {
                t.setColor(fg); t.setAlpha(a); t.setFakeBoldText(true);
                t.setTextSize(Math.min(w, h) * 0.065f);
                // 图标中心在 ccy-0.065*min、半径 0.13*min，文字基线放到 ccy+0.19*min，
                // 中间留出明显间隔，不再叠字。
                c.drawText(label, ccx, ccy + Math.min(w, h) * 0.19f, t);
            }
        }
        @Override protected void onDraw(Canvas c) {
            final long now = android.os.SystemClock.uptimeMillis();
            final long t = now - startMs;
            final float w = getWidth(), h = getHeight();
            if (w <= 0f || h <= 0f) { postInvalidateOnAnimation(); return; }
            final android.graphics.Path clip = new android.graphics.Path();
            clip.addRoundRect(new android.graphics.RectF(0f, 0f, w, h),
                    cornerRadius, cornerRadius, android.graphics.Path.Direction.CW);
            c.save();
            c.clipPath(clip);
            final float maxR = (float) Math.hypot(Math.max(cx, w - cx), Math.max(cy, h - cy)) + 8f;
            if (t < expandMs) {
                final float k = t / (float) expandMs;
                final float e = 1f - (1f - k) * (1f - k) * (1f - k);
                c.drawCircle(cx, cy, maxR * e, fill);
                // 扩散盖住中心后就把源图标/名字淡入（k≈0.35..0.85），不再等 expand 结束。
                final float bk = (k - 0.35f) / 0.50f;
                if (bk > 0f) drawBrand(c, w, h, Math.min(1f, bk));
                c.restore(); postInvalidateOnAnimation(); return;
            }
            if (!covered) {
                covered = true;
                final Runnable r = onCovered;
                onCovered = null;
                if (r != null) post(r);
            }
            final long endCover = (wipeAt > 0) ? wipeAt : (expandMs + holdMs);
            if (t < endCover) {
                c.drawColor(surface);
                drawBrand(c, w, h, 1f);
                c.restore(); postInvalidateOnAnimation(); return;
            }
            if (t < endCover + wipeMs) {
                c.drawColor(surface);
                final float k = (t - endCover) / (float) wipeMs;
                if (k < 0.50f) drawBrand(c, w, h, 1f);
                final float e = 1f - (1f - k) * (1f - k) * (1f - k);
                final Paint clear = new Paint(Paint.ANTI_ALIAS_FLAG);
                clear.setXfermode(new android.graphics.PorterDuffXfermode(
                        android.graphics.PorterDuff.Mode.CLEAR));
                final float r = maxR * e;
                if (r > 0f) c.drawCircle(cx, cy, r, clear);
                c.restore(); postInvalidateOnAnimation(); return;
            }
            c.restore();
            if (!finishing) {
                finishing = true;
                post(new Runnable() { @Override public void run() {
                    try {
                        final android.view.ViewParent p = getParent();
                        if (p instanceof android.view.ViewGroup)
                            ((android.view.ViewGroup) p).removeView(RippleReveal.this);
                    } catch (Throwable ignored) {}
                }});
            }
        }
    }
}