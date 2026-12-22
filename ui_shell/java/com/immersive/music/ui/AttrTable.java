// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
package com.immersive.music.ui;

import android.content.Context;
import android.content.res.Resources;
import android.util.TypedValue;

import java.util.HashMap;
import java.util.Map;

/**
 * 主题 attr / style 名字 → id 的解析与颜色取值。
 *
 * <h2>为什么不硬编码 id</h2>
 *
 * 取证结论（docs/RECON.md §2）：attr 段跨版本**零漂移**，但 id 段漂移 86%、
 * style 段漂移 74%。所以：
 *
 * <ul>
 *   <li>attr id 理论上可以硬编码 —— 但**没有理由**硬编码：`getIdentifier` 按名字
 *       查一次的代价是微秒级，而挂载只发生一次，换来的是「换任何启动器版本都能
 *       工作」。启动器的包名也可以从 `getPackageName()` 动态拿到；
 *   <li>style / view id **绝对不能**硬编码（漂移 74%/86%）。
 * </ul>
 *
 * 于是本类只有一条路径：**按名字解析**，失败返回 0，调用方走基线色兜底。
 *
 * <h2>为什么 attr 还不止"取 id"这一步</h2>
 *
 * 同一个 attr 在不同主题里可能是三种东西：字面色值（`TYPE_INT_COLOR_*`）、
 * 指向 color 资源的引用（`TYPE_REFERENCE`）、或者根本没有。三种都要处理，
 * 否则会出现"某个版本上文字变透明"。
 */
final class AttrTable {

    private AttrTable() {}

    /** attr 名 → id 的缓存（每进程一份；解析结果与包名无关）。 */
    private static final Map<String, Integer> ATTR_CACHE = new HashMap<String, Integer>();
    /** style 名 → id 的缓存。 */
    private static final Map<String, Integer> STYLE_CACHE = new HashMap<String, Integer>();
    /** 解析失败的 attr 也缓存，避免每次都走 getIdentifier。 */
    private static final int NOT_FOUND = -1;

    /** @return attr id；解析不到返回 0。 */
    static int attrId(Resources res, String packageName, String attrName) {
        if (res == null || attrName == null || attrName.length() == 0) {
            return 0;
        }
        Integer cached = ATTR_CACHE.get(attrName);
        if (cached != null) {
            return cached.intValue() == NOT_FOUND ? 0 : cached.intValue();
        }
        int id = 0;
        try {
            id = res.getIdentifier(attrName, "attr", packageName);
        } catch (Throwable t) {
            Native.log("AttrTable: 解析 attr '" + attrName + "' 失败: " + t);
        }
        ATTR_CACHE.put(attrName, Integer.valueOf(id == 0 ? NOT_FOUND : id));
        if (id == 0) {
            Native.log("AttrTable: attr '" + attrName + "' 在 " + packageName + " 里不存在");
        }
        return id;
    }

    /** @return style id；解析不到返回 0。 */
    static int styleId(Resources res, String packageName, String styleName) {
        if (res == null || styleName == null || styleName.length() == 0) {
            return 0;
        }
        Integer cached = STYLE_CACHE.get(styleName);
        if (cached != null) {
            return cached.intValue() == NOT_FOUND ? 0 : cached.intValue();
        }
        int id = 0;
        try {
            id = res.getIdentifier(styleName, "style", packageName);
        } catch (Throwable t) {
            Native.log("AttrTable: 解析 style '" + styleName + "' 失败: " + t);
        }
        STYLE_CACHE.put(styleName, Integer.valueOf(id == 0 ? NOT_FOUND : id));
        return id;
    }

    /**
     * 解析一个颜色角色。**三级兜底**，任一级成功就用它：
     *
     * <ol>
     *   <li>主题 attr（`resolveAttribute(..., true)` 会解析 `?attr` 引用链）；
     *   <li>若拿到的是资源引用，再 `getColor` 一次；
     *   <li>都失败 → `fallback`（来自 {@link Tokens} 的基线色）。
     * </ol>
     *
     * @param ctx      已套 M3 主题的 Context
     * @param attrName 角色对应的 attr 名（见 {@link Tokens} 的 `ATTR_*`）
     * @param fallback 基线 ARGB
     * @return 永远返回一个**不透明或半透明**的有效 ARGB（不会返回 0）
     */
    static int resolveColor(Context ctx, String attrName, int fallback) {
        // [绿黑强制] 本工程的主题色由 Tokens.FALLBACK_* 唯一给出（绿黑色板）。
        // 启动器的 M3 主题是紫色系，不切过来的话整层 UI 还是紫的。
        if (true) {
            return fallback;
        }
        if (ctx == null || attrName == null) {
            return fallback;
        }
        int attr = attrId(ctx.getResources(), ctx.getPackageName(), attrName);
        if (attr == 0) {
            return fallback;
        }
        TypedValue value = new TypedValue();
        try {
            if (!ctx.getTheme().resolveAttribute(attr, value, true)) {
                return fallback;
            }
        } catch (Throwable t) {
            Native.log("AttrTable: resolveAttribute('" + attrName + "') 抛异常: " + t);
            return fallback;
        }
        if (value.type >= TypedValue.TYPE_FIRST_COLOR_INT
                && value.type <= TypedValue.TYPE_LAST_COLOR_INT) {
            return value.data;
        }
        if (value.type == TypedValue.TYPE_STRING && value.resourceId != 0) {
            try {
                // API 23 起有 getColor(int, Theme)，此处只要求 21+ 的 getColor(int)：
                // 颜色资源本身不带主题变量，用不带主题的重载行为等价。
                return ctx.getResources().getColor(value.resourceId);
            } catch (Throwable t) {
                Native.log("AttrTable: getColor(0x" + Integer.toHexString(value.resourceId)
                        + ") 失败: " + t);
                return fallback;
            }
        }
        // 解析到一个非颜色、非引用的值：说明 attr 被定义成了别的东西（少见但存在）。
        Native.log("AttrTable: attr '" + attrName + "' 的类型是 " + value.type + "，不是颜色");
        return fallback;
    }

    /** 诊断：把若干关键角色的最终取值打成一行（日志里能直接对比深浅主题）。 */
    static String describe(Context ctx) {
        if (ctx == null) {
            return "context=null";
        }
        StringBuilder sb = new StringBuilder();
        append(sb, "surface", resolveColor(ctx, Tokens.ATTR_SURFACE, Tokens.FALLBACK_SURFACE));
        append(sb, "onSurface", resolveColor(ctx, Tokens.ATTR_ON_SURFACE, Tokens.FALLBACK_ON_SURFACE));
        append(sb, "variant", resolveColor(ctx, Tokens.ATTR_ON_SURFACE_VARIANT,
                Tokens.FALLBACK_ON_SURFACE_VARIANT));
        append(sb, "primary", resolveColor(ctx, Tokens.ATTR_PRIMARY, Tokens.FALLBACK_PRIMARY));
        append(sb, "outline", resolveColor(ctx, Tokens.ATTR_OUTLINE, Tokens.FALLBACK_OUTLINE));
        return sb.toString().trim();
    }

    private static void append(StringBuilder sb, String name, int argb) {
        sb.append(' ').append(name).append("=#").append(Integer.toHexString(argb));
    }

    /** @return 已缓存的条目数，供自检打印。 */
    static int cachedAttrs() {
        return ATTR_CACHE.size();
    }
}
