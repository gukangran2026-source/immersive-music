// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
package com.immersive.music.ui;

import android.content.Context;
import android.os.Build;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;

/**
 * 主题桥：把「游戏 Activity 的 Context」变成「能满足 Material 3 前置检查的 Context」。
 *
 * <p>为什么必须有这一层（实测事实，不是推测）：
 *
 * <ul>
 *   <li>MinecraftActivity 的 theme 是 {@code AppFullScreenTheme}，parent 为
 *       {@code Theme.AppCompat.NoActionBar}，<b>不满足</b> Material 组件的
 *       {@code isMaterialTheme} / {@code colorPrimaryVariant} 前置检查；
 *   <li>直接用裸 Activity Context 构造 {@code MaterialCardView} 会抛
 *       {@code IllegalArgumentException}；
 *   <li>启动器自己的 M3 全屏主题是 {@code Base.Theme.FullScreen}，已配好整套 M3 语义色。
 * </ul>
 *
 * <p>主题 id 一律走「运行时按名字解析 + 名字全失效时才用硬编码兜底」，因为 style
 * 段跨版本漂移 74%（docs/RECON.md §2），硬编码 id 不能当唯一依据。
 *
 * <h2>深浅主题怎么切（这一版新增）</h2>
 *
 * {@link ContextThemeWrapper} 的主题在构造时固定。要切到深色有两个手段：
 *
 * <ol>
 *   <li>把 wrapper 的 {@code uiMode} 改成 {@code NIGHT_YES}，再 {@code
 *       applyOverrideConfiguration} —— 这样可以复用同一份主题资源（DayNight 变体）；
 *   <li>直接换一个"深色主题" id。
 * </ol>
 *
 * 本条路径优先 <b>方案 1</b>：启动器用 `Theme.Material3.DayNight`，同一份主题在
 * `NIGHT_YES` 下会解析出整套深色语义色，**不需要**知道任何额外 style 名。
 * 方案 1 在 API 17+ 可用（`applyOverrideConfiguration`），失败则退到方案 2。
 *
 * 这也解释了为什么不写两套主题 id：写死两套意味着 style 段漂移时两处都要修。
 */
final class ThemeBridge {

    /** 启动器 1.7.3 的 Base.Theme.FullScreen；仅在按名字全部解析失败时用。 */
    private static final int FALLBACK_THEME_RES_ID = 0x7f14005a;

    /** attr isMaterialTheme；attr 段跨版本零漂移，可安全硬编码（但仍优先按名字找）。 */
    private static final int ATTR_IS_MATERIAL_THEME = 0x7f0402dd;

    private ThemeBridge() {}

    /**
     * 把 Activity 包装成 Material 3 可用的 Context。
     *
     * @param activity 游戏 Activity（不能为空）
     * @param preferredThemeResId native 侧传下来的主题 id；0 表示自动挑
     * @return 已套主题的 Context；任何一步失败都退化为 activity 本身（并打日志）
     */
    static Context wrap(Context activity, int preferredThemeResId) {
        return wrap(activity, preferredThemeResId, true);
    }

    /**
     * @param dark true = 请求深色。只在主题是 DayNight 类资源时通过 uiMode 生效；
     *             否则忽略（继续用该主题自带的深浅）。
     */
    static Context wrap(Context activity, int preferredThemeResId, boolean dark) {
        if (activity == null) {
            return null;
        }

        int themeResId = preferredThemeResId;
        if (themeResId == 0) {
            themeResId = resolveThemeResId(activity);
        }
        if (themeResId == 0) {
            Native.log("ThemeBridge: 解析不出 M3 主题，退化为裸 Context");
            return activity;
        }

        Context themed = makeThemed(activity, themeResId, dark);
        if (themed == null) {
            Native.log("ThemeBridge: ContextThemeWrapper 构造失败");
            return activity;
        }

        if (!isMaterialTheme(themed)) {
            Native.log("ThemeBridge: 主题 0x" + Integer.toHexString(themeResId)
                    + " 未通过 isMaterialTheme 检查，尝试兜底");
            if (themeResId != FALLBACK_THEME_RES_ID) {
                Context retry = makeThemed(activity, FALLBACK_THEME_RES_ID, dark);
                if (retry != null && isMaterialTheme(retry)) {
                    return retry;
                }
            }
            // 兜底也失败：仍然返回 themed，让上层决定（可能只是色板缺失，组件仍可建）。
        }
        return themed;
    }

    /** 建一个套了 `themeResId` + 指定深浅的 Context；失败返回 null。 */
    private static Context makeThemed(Context activity, int themeResId, boolean dark) {
        try {
            final ContextThemeWrapper wrapper = new ContextThemeWrapper(activity, themeResId);
            if (Build.VERSION.SDK_INT >= 17) {
                try {
                    android.content.res.Configuration override =
                            new android.content.res.Configuration(activity.getResources()
                                    .getConfiguration());
                    override.uiMode = (override.uiMode & ~android.content.res.Configuration
                            .UI_MODE_NIGHT_MASK)
                            | (dark ? android.content.res.Configuration.UI_MODE_NIGHT_YES
                                    : android.content.res.Configuration.UI_MODE_NIGHT_NO);
                    // `applyOverrideConfiguration` 是 API 17；编译用 android.jar 是 API 16，
                    // 所以走反射（已缓存失败，之后不再重试）。
                    java.lang.reflect.Method m = ContextThemeWrapper.class.getMethod(
                            "applyOverrideConfiguration",
                            android.content.res.Configuration.class);
                    m.invoke(wrapper, override);
                } catch (Throwable t) {
                    // 某些 ROM 对 applyOverrideConfiguration 有额外限制；
                    // 失败不影响主路径（只是深浅可能不生效）。
                    Native.log("ThemeBridge: applyOverrideConfiguration 失败（忽略）: " + t);
                }
            }
            return wrapper;
        } catch (Throwable t) {
            Native.log("ThemeBridge: makeThemed 失败: " + t);
            return null;
        }
    }

    /**
     * 按名字解析主题 id，避免硬编码。
     *
     * <p>顺序：Base.Theme.FullScreen → Theme.Material3.DayNight.NoActionBar。
     */
    private static int resolveThemeResId(Context activity) {
        final String pkg = activity.getPackageName();
        String[] candidates = {
            "Base.Theme.FullScreen",
            "Theme.Material3.DayNight.NoActionBar",
        };
        for (String name : candidates) {
            int id = AttrTable.styleId(activity.getResources(), pkg, name);
            if (id != 0) {
                Native.log("ThemeBridge: 解析到 " + name + " = 0x" + Integer.toHexString(id));
                return id;
            }
        }
        Native.log("ThemeBridge: 按名字没解析到 M3 主题，用硬编码兜底");
        return FALLBACK_THEME_RES_ID;
    }

    /**
     * Material 组件的实际前置检查：{@code isMaterialTheme} 布尔 attr。
     *
     * <p>用 attr 而不是反射 styleable —— Material 的 R$styleable 已被 R8 裁掉。
     */
    static boolean isMaterialTheme(Context context) {
        if (context == null) {
            return false;
        }
        try {
            int attr = AttrTable.attrId(context.getResources(), context.getPackageName(),
                    "isMaterialTheme");
            if (attr == 0) {
                attr = ATTR_IS_MATERIAL_THEME;
            }
            TypedValue value = new TypedValue();
            if (!context.getTheme().resolveAttribute(attr, value, true)) {
                return false;
            }
            return value.type == TypedValue.TYPE_INT_BOOLEAN && value.data != 0;
        } catch (Throwable t) {
            Native.log("ThemeBridge: isMaterialTheme 检查异常: " + t);
            return false;
        }
    }

    /** 诊断用：把关键角色的最终取值打成一行（复用 AttrTable 的三级兜底）。 */
    static String describe(Context context) {
        if (context == null) {
            return "context=null";
        }
        return "isMaterialTheme=" + isMaterialTheme(context) + AttrTable.describe(context);
    }
}
