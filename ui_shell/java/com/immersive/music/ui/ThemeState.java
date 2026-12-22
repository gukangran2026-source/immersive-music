// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
package com.immersive.music.ui;

import android.content.Context;
import android.content.res.Configuration;
import android.os.SystemClock;

/**
 * 深浅主题状态机：显式 Light / 显式 Dark / Auto（跟随本地时间）。
 *
 * <h2>为什么不直接读 `uiMode`</h2>
 *
 * 启动器 `configChanges` 全接管（docs/RECON.md §6），配置变更**不重建** Activity，
 * 所以我们在游戏进程里拿到的 `Configuration` 可能是挂载那一刻的快照。用本地
 * 小时做判据不依赖任何 Activity 状态，而且**可注入假时间**（离线单测能喂
 * 6:59 / 7:00 / 18:59 / 19:00 与时间回跳）。
 *
 * 系统 `uiMode` 仍然被尊重，但**只在 Auto 下**、并且**优先于时间**：用户把系统
 * 调成深色是明确的意图，不该被"现在是下午 3 点"推翻。这条与 native 侧
 * `ThemeClock::setSystemDark()` 的语义一致。
 *
 * <h2>驻留（防抖）</h2>
 *
 * 设备时间被 NTP 校正、用户手动改时间时，小时会在边界附近来回跳。没有驻留
 * 会出现"面板一开一关主题闪两下"。规则：候选方案必须**连续稳定 5 分钟**才生效
 * （与 native `AutoThemeRule::minDwellMinutes` 同值）。
 *
 * <h2>切换怎么做才"实时"</h2>
 *
 * 深色/浅色不是一个可以"改属性"的对象：Material 组件的颜色来自主题，而
 * Context 的主题在创建时固定。所以切换的唯一可靠做法是**换一个 ContextThemeWrapper
 * 重建视图树**。重建代价是一次 measure+layout（几百微秒级），完全可以接受；
 * 关键是重建过程**不能让屏幕闪白**：
 *
 * <ol>
 *   <li>新树先在**不可见**状态下 measure/attach；
 *   <li>新树 ready 后再把旧树摘掉（顺序必须是 add → remove，不能先 remove）；
 *   <li>整个过程在一帧内完成（同一 runnable），中间没有绘制机会。
 * </ol>
 */
final class ThemeState {

    /** 主题模式。 */
    enum Mode {
        Light(0),
        Dark(1),
        Auto(2);

        final int code;

        Mode(int code) {
            this.code = code;
        }

        static Mode fromCode(int code) {
            if (code == 0) {
                return Light;
            }
            if (code == 1) {
                return Dark;
            }
            return Auto;
        }
    }

    /** 浅色时段起点（含），24 小时制。 */
    static final int LIGHT_START_HOUR = 7;
    /** 浅色时段终点（不含）。 */
    static final int LIGHT_END_HOUR = 19;
    /** 候选方案必须稳定持续的毫秒数（5 分钟）。 */
    static final long MIN_DWELL_MS = 5L * 60L * 1000L;
    /** 判据重排的最小间隔（30 秒）：Auto 下不需要每秒重算。 */
    static final long RECHECK_INTERVAL_MS = 30L * 1000L;

    private Mode mode = Mode.Auto;
    /** 当前**生效**的方案（永远是 Light 或 Dark）。 */
    private boolean effectiveDark = true;
    /** 候选值 + 起始时刻（驻留过滤用）。 */
    private boolean pendingDark = true;
    private long pendingSinceMs = 0L;
    private boolean hasPending = false;
    /** 系统深色提示（Auto 下优先）。 */
    private boolean systemDarkKnown = false;
    private boolean systemDark = false;
    /** 上次判据重排的时刻。 */
    private long lastRecheckMs = Long.MIN_VALUE;
    /** 代：每次生效方案变化 +1（视图重建的判据）。 */
    private int generation = 0;

    /** @return 当前模式。 */
    Mode mode() {
        return mode;
    }

    /** @return 当前生效的是否深色。 */
    boolean isDark() {
        return effectiveDark;
    }

    /** @return 代（方案每变一次 +1）。 */
    int generation() {
        return generation;
    }

    /** @return 是否处于 Auto。 */
    boolean isAuto() {
        return mode == Mode.Auto;
    }

    /**
     * 显式设置模式。
     *
     * @param newMode    新模色
     * @param nowMs      当前时刻（`SystemClock.uptimeMillis()` 或测试假时间）
     * @param hourOfDay  本地小时 0..23（只在 Auto 下用）
     * @return 生效方案是否变化（true = 调用方必须重建视图）
     */
    boolean setMode(Mode newMode, long nowMs, int hourOfDay) {
        mode = newMode;
        if (mode == Mode.Light) {
            hasPending = false;
            return applyEffective(false);
        }
        if (mode == Mode.Dark) {
            hasPending = false;
            return applyEffective(true);
        }
        // Auto：立刻按当前条件判一次，**不**等驻留（用户刚切到 Auto 时要立刻正确）。
        hasPending = false;
        final boolean want = autoResolve(hourOfDay);
        lastRecheckMs = nowMs;
        return applyEffective(want);
    }

    /** 系统深色提示（可选）。Auto 下优先于时间。 */
    void setSystemDark(boolean dark) {
        systemDarkKnown = true;
        systemDark = dark;
    }

    /** 本地小时是否属于浅色时段（纯函数语义，便于测试）。 */
    static boolean isLightHour(int hourOfDay) {
        int h = hourOfDay % 24;
        if (h < 0) {
            h += 24;
        }
        return h >= LIGHT_START_HOUR && h < LIGHT_END_HOUR;
    }

    /**
     * 推进时间（只对 Auto 有效）。
     *
     * @param nowMs    单调时钟（`SystemClock.uptimeMillis()`；测试可喂任意值）
     * @param hourOfDay 本地小时 0..23
     * @return 生效方案是否变化（true = 重建视图）
     */
    boolean tick(long nowMs, int hourOfDay) {
        if (mode != Mode.Auto) {
            return false;
        }
        // 重排节流：不是每次调用都要走完判据（调用点可能每帧都来）。
        if (lastRecheckMs != Long.MIN_VALUE && nowMs >= lastRecheckMs
                && nowMs - lastRecheckMs < RECHECK_INTERVAL_MS) {
            // 即使不重排，也要把已在驻留期的候选落定（否则驻留永远差一点）。
            return settlePending(nowMs);
        }
        lastRecheckMs = nowMs;

        final boolean want = autoResolve(hourOfDay);
        if (want == effectiveDark) {
            // 回到当前方案：候选作废（防抖的目的就是过滤这种来回）。
            hasPending = false;
            return false;
        }
        if (!hasPending || pendingDark != want) {
            // 新的候选：开始计时，**不**立刻切换。
            hasPending = true;
            pendingDark = want;
            pendingSinceMs = nowMs;
            return false;
        }
        return settlePending(nowMs);
    }

    /** 候选是否已驻留够久；够久则落定。 */
    private boolean settlePending(long nowMs) {
        if (!hasPending) {
            return false;
        }
        if (nowMs - pendingSinceMs < MIN_DWELL_MS) {
            return false;
        }
        hasPending = false;
        return applyEffective(pendingDark);
    }

    /** Auto 下的目标方案：系统提示优先，其次时间。 */
    private boolean autoResolve(int hourOfDay) {
        if (systemDarkKnown) {
            return systemDark;
        }
        return !isLightHour(hourOfDay);
    }

    private boolean applyEffective(boolean dark) {
        if (dark == effectiveDark) {
            return false;
        }
        effectiveDark = dark;
        generation++;
        return true;
    }

    /**
     * 从 Context 读当前本地小时。
     *
     * 为什么不用 `Calendar`：`java.util.Calendar` 在 Android 上会拖进整个 ICU
     * 时区库（dex 体积 + 启动开销）。`System.currentTimeMillis()` 加时区偏移
     * 在这台设备上足够——我们只需要"大概几点"，不需要到秒级精确。
     */
    static int localHourOfDay() {
        long millis = System.currentTimeMillis();
        int offsetMinutes;
        try {
            offsetMinutes = java.util.TimeZone.getDefault().getOffset(millis) / 60000;
        } catch (Throwable t) {
            offsetMinutes = 0;
        }
        long localSeconds = millis / 1000L + offsetMinutes * 60L;
        long daySeconds = 24L * 3600L;
        long secOfDay = localSeconds % daySeconds;
        if (secOfDay < 0) {
            secOfDay += daySeconds;
        }
        return (int) (secOfDay / 3600L);
    }

    /** 从 `Configuration` 读"系统是否要求深色"；读不到返回 null（未知）。 */
    static Boolean systemDarkFrom(Configuration config) {
        if (config == null) {
            return null;
        }
        try {
            final int mode = config.uiMode & Configuration.UI_MODE_NIGHT_MASK;
            if (mode == Configuration.UI_MODE_NIGHT_YES) {
                return Boolean.TRUE;
            }
            if (mode == Configuration.UI_MODE_NIGHT_NO) {
                return Boolean.FALSE;
            }
        } catch (Throwable t) {
            Native.log("ThemeState: 读 uiMode 失败: " + t);
        }
        return null;
    }

    /**
     * 选一个能用的 Material 3 主题 id。
     *
     * 顺序（依据 docs/RECON.md §3）：
     * <ol>
     *   <li>`Base.Theme.FullScreen` —— 启动器自己的 M3 全屏主题，色板最全；
     *   <li>`Base.Theme.App` —— 备选；
     *   <li>`Theme.Material3.DayNight.NoActionBar` —— 上游默认；
     *   <li>以上都没有 → 返回 0，由 {@link ThemeBridge} 用硬编码兜底。
     * </ol>
     *
     * 名字可能因启动器版本变化（style 段漂移 74%），所以**不写死 id**。
     */
    static int resolveThemeRes(Context ctx, boolean dark) {
        if (ctx == null) {
            return 0;
        }
        final String pkg = ctx.getPackageName();
        final String[] names = {
            "Base.Theme.FullScreen",
            "Base.Theme.App",
            "Theme.Material3.DayNight.NoActionBar",
        };
        for (int i = 0; i < names.length; i++) {
            int id = AttrTable.styleId(ctx.getResources(), pkg, names[i]);
            if (id != 0) {
                Native.log("ThemeState: 主题 " + names[i] + " = 0x" + Integer.toHexString(id)
                        + "（" + (dark ? "dark" : "light") + "）");
                return id;
            }
        }
        Native.log("ThemeState: 按名字没解析到 M3 主题，交给 ThemeBridge 兜底");
        return 0;
    }

    /** 诊断快照。 */
    String describe() {
        return "mode=" + mode + " dark=" + effectiveDark + " gen=" + generation
                + " pending=" + (hasPending ? (pendingDark ? "dark" : "light") : "-")
                + " sysDark=" + (systemDarkKnown ? (systemDark ? "1" : "0") : "?");
    }

    /** 当前单调时刻（生产用）。 */
    static long now() {
        return SystemClock.uptimeMillis();
    }
}
