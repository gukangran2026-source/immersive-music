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
    static final class CoverView extends CoverViewWidget {
        CoverView(Context ctx) {
            super(ctx);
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
    static View list(Context ctx) {
        final CanvasList canvas = new CanvasList(ctx);
        PositionScroll scroller = new PositionScroll(ctx);
        scroller.setVerticalScrollBarEnabled(false); // 面板里不显示滚动条（M3 默认无）
        scroller.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        scroller.setFillViewport(true);
        scroller.addView(canvas, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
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
    static final class ScrollThumb extends ScrollThumbWidget {
        ScrollThumb(Context ctx, android.widget.ScrollView sv) {
            super(ctx, sv);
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
    static final class CanvasProgress extends CanvasProgressWidget {
        CanvasProgress(Context ctx, boolean indet, int initial) {
            super(ctx, indet, initial);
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
    static final class QrView extends QrViewWidget {
        QrView(Context ctx) {
            super(ctx);
        }
    }

    static View qrView(Context ctx) {
        return new QrView(ctx);
    }

    static View circlePill(Context ctx) {
        return new CirclePillView(ctx);
    }

    static final class CirclePillView extends CirclePillViewWidget {
        CirclePillView(Context ctx) {
            super(ctx);
        }
    }

    static final class CanvasList extends CanvasListWidget {
        CanvasList(Context ctx) {
            super(ctx);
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
    static final class FloatingLyricView extends FloatingLyricViewWidget {
        FloatingLyricView(Context ctx, UiState st) {
            super(ctx, st);
        }
    }

    static final class LyricView extends LyricViewWidget {
        LyricView(Context ctx, UiState st) {
            super(ctx, st);
        }
    }

    // ------------------------------------------------------------------
    // 切歌源转场：从按钮位置扩散主题色圆覆盖整块面板，停一会再从最远处收缩削去
    // ------------------------------------------------------------------
    static final class RippleReveal extends RippleRevealWidget {
        RippleReveal(Context ctx, float cx, float cy, int color, long hold, Runnable onCovered, float cornerRadius, String badge, String label) {
            super(ctx, cx, cy, color, hold, onCovered, cornerRadius, badge, label);
        }
    }
}
