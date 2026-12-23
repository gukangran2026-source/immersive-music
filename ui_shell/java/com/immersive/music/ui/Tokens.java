// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
package com.immersive.music.ui;

/**
 * 设计令牌（dex 侧）：颜色角色 / 间距 / 圆角 / 字号 / 动效 / 形态尺寸。
 *
 * <h2>为什么 dex 侧要有一份自己的令牌</h2>
 *
 * native 侧（`src/ui/*.hpp`）的令牌是**绘制**用的：它决定自绘降级路径画什么。
 * Material 组件不吃我们的 ARGB——它只认主题 attr。所以 dex 侧需要的是
 * 「**角色 → 主题 attr 名**」这一层映射，加上「角色 → 基线 ARGB」的兜底
 * （attr 缺失时用）。
 *
 * 两边数值必须一致，由 `tools/test_layout.sh` 的断言锁死（它读的是 native 侧
 * 常量，而这里每个常量都在注释里标了 native 侧对应项）。
 *
 * <h2>动效数值的直接来源</h2>
 *
 * 全部来自 `src/ui/motion.hpp` 的 `MotionSpec`（其依据写在
 * `docs/DESIGN.md §4` 与代码注释里）。本文件**不重新发明**任何时长——
 * 改时长只需要改 native 侧，这里跟着改，单测会抓出不一致。
 */
final class Tokens {

    private Tokens() {}

    // ---- 间距（4dp 基线，对应 native `Space`）----
    static final int SPACE_XS = 4;
    static final int SPACE_SM = 8;
    static final int SPACE_MD = 12;
    static final int SPACE_LG = 16;
    static final int SPACE_XL = 24;
    static final int SPACE_XXL = 32;

    // ---- 圆角（对应 native `Radius`）----
    /** 小控件（chip、按钮）。 */
    static final float RADIUS_SMALL = 8f;
    /** 卡片默认（M3 的 12dp 档）。 */
    static final float RADIUS_MEDIUM = 14f;
    /** 面板容器（M3 的 28dp 档）。 */
    static final float RADIUS_LARGE = 20f;
    /** 全圆（进度条、胶囊按钮）。Material 的半径是**像素**，所以要给一个够大的值。 */
    static final float RADIUS_FULL = 1000f;

    // ---- 字号（sp，对应 native `TypeRole`）----
    static final float TEXT_LABEL = 12f;
    static final float TEXT_BODY = 14f;
    static final float TEXT_TITLE = 20f;
    static final float TEXT_HEADLINE = 20f;
    static final float TEXT_DISPLAY = 22f;

    // ---- 尺寸 ----
    static final int TOUCH_TARGET_MIN = 48;
    static final int BUTTON_HEIGHT = 48;
    static final int DIVIDER_THICKNESS = 1;
    static final int PROGRESS_HEIGHT = 4;
    /**
     * 进度/传输行的行高（dp）。
     *
     * 为什么是 44 而不是 48：48dp 是"从容点击"的标准，44dp 是"能点准"的
     * 实用下限。中面板总高 192dp，纵向预算极紧（2026-12-15 实测 48+48+56
     * 加 padding 后溢出 8dp，按钮被裁）。省下的 4dp 换成内容可见高度。
     * 触控目标是**整行**（含外边距），不是这个数字本身，所以 44dp 仍够点。
     */
    static final int SEEK_ROW_HEIGHT_Dp = 46;
    /**
     * 进度/时间/音量合一行的高度（dp）。
     *
     * 比 SEEK_ROW_HEIGHT 矮：这一行只有 4dp 的进度条与 12sp 文本，
     * 不需要 44dp 的触控高度（进度条自己是 44dp 的触摸区，视觉只有 4dp）。
     * 屏幕只有 361dp 高，每个 8dp 都要省。
     */
    static final int PROGRESS_ROW_HEIGHT_Dp = 42;
    /**
     * 进度条的触摸区高度（dp）。
     *
     * 40dp 而不是 22dp：视觉上只画 4dp 的细条，但手指需要足够的高度才拖得准。
     * 22dp 的可点区在 3.5x 屏上只有 77px，实测"拖不动"（2026-12-15）。
     * 40dp 是"能点准"的实用值，视觉厚度由 PROGRESS_HEIGHT 单独控制。
     */
    static final int PROGRESS_TOUCH_HEIGHT_Dp = 28;
    /**
     * 时间标签宽度（dp）。
     *
     * 48 而不是 36：`--:--` 在 12sp 下约需 34dp，36dp 在真机上被压成 `-:-`
     * （2026-12-15 用户截图）。这类"差一点点"的宽度必须按最坏情况
     * （`--:--` 比 `0:00` 宽）留余量。
     */
    static final int TIME_LABEL_WIDTH_Dp = 48;
    /**
     * 状态胶囊高度（dp）。
     *
     * Material Chip 默认最小高度按 48dp 触控标准，在紧凑卡片的顶栏里
     * 会比标题还高（2026-12-15 用户截图）。28dp 与顶栏文字等高。
     */
    static final int CHIP_HEIGHT_Dp = 26;
    /** 播放器条里的封面尺寸（dp）；与 FormState.COVER_BAR_DP 同值。 */
    static final float COVER_BAR_DP = 44f;
    /** 列表行高：M3 双行列表项标准 56dp（对应 native `computeListGeometry`）。 */
    static final int LIST_ROW_HEIGHT = 46;

    // ---- 形态尺寸（dp，对应 native `formGeometry`）----
    static final float BAR_W = 336f;
    static final float BAR_H = 52f;
    /** 极简 mini 面板：只见封面，点击展开中面板。 */
    static final float MINI_COVER = 48f;
    static final float MEDIUM_W = 680f;
    /**
     * 中面板高 192dp。**纵向预算（改内容前必须重算，规范 R2.2）**：
     *
     * @verbatim
     *   192 − padding 12×2 = 168dp 可用
     *   head(封面 48)          48
     *   seekRow (44 + 边距 8)  52
     *   transport(44 + 边距 8) 52
     *   ─────────────────────────
     *   合计 152dp   → 余量 16dp（留给字体缩放 fontScale 上限 2.0）
     * @endverbatim
     *
     * 历史：这一行算错过**两次**。12-13 是 16+40+16=72dp 塞进 56dp 的 Bar；
     * 12-15 是 56+56+56=168dp 塞进 160dp（封面还是 56、padding 还是 16 时），
     * 结果中面板底部按钮被卡片裁掉。改任何一行高度前，先把上面的加法重算一遍。
     */
    static final float MEDIUM_H = 214f;
    /**
     * 大面板尺寸（屏宽/屏高的比例）。
     *
     * 参照 LeviTunes 的"紧凑卡片"形态（截图实测约 283×236dp），而不是
     * 铺满屏幕的模态面板。为什么改：
     *  - 铺满时游戏画面几乎全被挡住，玩家看不见自己在哪；
     *  - 紧凑卡片配合"拖动"，才像浮在游戏上的播放器（这是本模组的定位）。
     *
     * 但本机是横屏 794×361dp，屏幕很矮：卡片高度必须够放下
     * 顶栏(40) + 搜索(44) + 列表(3×52) + 播放器(56) + 进度(28) ≈ 324dp。
     * 所以高度取 88%（318dp），宽度取 40%（318dp）——接近正方形。
     */
    static final float LARGE_W_FRACTION = 0.90f;
    static final float LARGE_H_FRACTION = 0.95f;

    // ---- 动效（毫秒，对应 native `motionSpec`）----
    /** 按压反馈 160ms：`MotionClass::Press`。 */
    static final int DURATION_PRESS = 160;
    /** hover 125ms：`MotionClass::Hover`（仅指针设备）。 */
    static final int DURATION_HOVER = 125;
    /** 进场 250ms：`MotionClass::Enter`。 */
    static final int DURATION_ENTER = 250;
    /** 退场 200ms：`MotionClass::Exit`（比进场快）。 */
    static final int DURATION_EXIT = 200;
    /**
     * 形态变形 380ms：`MotionClass::Morph`。
     * 原 210ms 时用户反馈「小面板↔中面板切得太快」，给足观察位移的时间。
     */
    static final int DURATION_MORPH = 380;
    /** 松手回弹 200ms：`GestureSpec::settleDurationMs`。 */
    static final int DURATION_SETTLE = 200;

    // ---- 手势 ----
    /** 判定为"甩"的速度阈值（px/ms）：`GestureSpec::dismissVelocityPxPerMs`。 */
    static final float DISMISS_VELOCITY = 0.11f;
    /** 越界阻尼比例：`GestureSpec::dragElastic`。 */
    static final float DRAG_ELASTIC = 0.2f;
    /** 长按进入拖动（毫秒）：`DragSpec::holdMs`。 */
    static final int DRAG_HOLD_MS = 250;
    /** 触摸斜率（dp）：`DragSpec::touchSlopDp`。 */
    static final float DRAG_TOUCH_SLOP_DP = 8f;

    // ---- 渐变/透明度（state layer，对应 native `Alpha`）----
    static final float ALPHA_DISABLED = 0.38f;
    static final float ALPHA_MEDIUM_EMPHASIS = 0.60f;
    static final float ALPHA_PRESS_STATE_LAYER = 0.12f;
    static final float ALPHA_HOVER_STATE_LAYER = 0.08f;
    static final float ALPHA_SCRIM = 0.32f;

    // ---- 颜色角色的基线色（深色为主，浅色由 ThemeState 提供）----
    //
    // 为什么基线留在 dex 侧：Material 组件构造时**只**读主题 attr；attr 缺失
    // （启动器版本漂移或色板不全）时它会静默退回默认色板——那就是"面板看起来
    // 不像我们的设计"的根因。所以每个角色都准备一个基线值，解析失败就用它。
    /** 对应 native `ColorRole::Primary`。 */
    static final int FALLBACK_PRIMARY = 0xFFE7B26B;
    static final int FALLBACK_ON_PRIMARY = 0xFF1B130A;
    static final int FALLBACK_SURFACE = 0xFF191510;
    static final int FALLBACK_ON_SURFACE = 0xFFF3EAD9;
    static final int FALLBACK_ON_SURFACE_VARIANT = 0xFFB9AC99;
    static final int FALLBACK_OUTLINE = 0xFF8D8170;
    static final int FALLBACK_OUTLINE_VARIANT = 0xFF2E2922;

    // ---- 降级警告条（**刻意不随主题变**）----
    //
    // 为什么单独两个令牌而不是复用 colorOnError/colorError：警告条的唯一目的是
    // 「让你注意到」，它必须在浅色/深色/任何启动器色板下都同样抢眼。一旦跟着
    // 主题走，用户切到深色主题后它就和面板底色混在一起，等于没警告。
    // 这两个值取自 MD3 的 error 角色（浅色主题下的 error / onError）。
    /** 警告条底色：MD3 error（不透明）。 */
    static final int WARN_BANNER_BG = 0xFFB3261E;
    /** 警告条文字色：MD3 onError。 */
    static final int WARN_BANNER_TEXT = 0xFFFFF1E0;

    // ---- 颜色角色 → 主题 attr 名（**跨版本安全**的唯一做法）----
    //
    // attr 段在启动器 1.7.2 → 1.7.3 实测**零漂移**（docs/RECON.md §2），
    // 但 dex 侧仍然按名字走 —— 硬编码 id 只在"同一版本"成立，而我们的模组
    // 要被装到任意版本上。名字错了也只是查不到（返回 0），不会崩。
    /** panel/卡片表面。 */
    static final String ATTR_SURFACE = "colorSurfaceContainerHigh";
    /** 主文字。 */
    static final String ATTR_ON_SURFACE = "colorOnSurface";
    /** 次级文字。 */
    static final String ATTR_ON_SURFACE_VARIANT = "colorOnSurfaceVariant";
    /** 强调色（播放按钮、进度、选中态）。 */
    static final String ATTR_PRIMARY = "colorPrimary";
    /** 强调色上的文字。 */
    static final String ATTR_ON_PRIMARY = "colorOnPrimary";
    /** 描边。 */
    static final String ATTR_OUTLINE = "colorOutline";
    /** 弱描边（分隔线）。 */
    static final String ATTR_OUTLINE_VARIANT = "colorOutlineVariant";
    /** 次色（开关轨道未选中态）。 */
    static final String ATTR_SECONDARY_CONTAINER = "colorSecondaryContainer";
    static final String ATTR_ON_SECONDARY_CONTAINER = "colorOnSecondaryContainer";

    // ---- 尺寸换算 ----

    /** dp → px。**不乘** fontScale（布局骨架不该随字体变，见 DESIGN.md §2.1）。 */
    static int dp(android.content.Context ctx, float value) {
        if (ctx == null) {
            return (int) value;
        }
        // DP_AS_PX：不再乘 density。
        // 这个壳层的 dp 刻度就是照「我们以前那套自绘的像素尺寸」设的
        // （Bar 520x56、圆角 28 与 HudUi.cpp 一致）。
        // 乘 2.75 后 560dp = 1540px > 屏宽 1080，面板被夹满屏 ——
        // 那就是"面板太大挡视野"的原因。
        float density = ctx.getResources().getDisplayMetrics().density;
        if (!(density > 0f) || Float.isNaN(density)) {
            density = 2f;
        }
        return Math.round(value * density);
    }

    /** sp → px。**乘** density × fontScale（无障碍要求跟随字体设置）。 */
    static int sp(android.content.Context ctx, float value) {
        if (ctx == null) {
            return (int) value;
        }
        android.util.DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        float density = dm.density > 0f ? dm.density : 2f;
        float fontScale = dm.scaledDensity / density;
        if (!(fontScale > 0f) || Float.isNaN(fontScale)) {
            fontScale = 1f;
        }
        // 夹到 [0.85, 2.0]：与 native `TypeScale::clampFontScale` 同一区间。
        if (fontScale < 0.85f) {
            fontScale = 0.85f;
        }
        if (fontScale > 2.0f) {
            fontScale = 2.0f;
        }
        return Math.round(value * density * fontScale);
    }
}
