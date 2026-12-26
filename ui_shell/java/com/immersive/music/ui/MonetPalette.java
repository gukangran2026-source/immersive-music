// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
package com.immersive.music.ui;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;

/**
 * 「莫奈」式单种子取色 / 色调（tonal）调色板。
 *
 * <p>不是把种子色直接当主色：种子先经过 HSL 色调约束，再派生一组同色相的
 * 深色表面（panel/card/raise/field）、文字墨色、主色与主色墨色；和 Material You
 * 的 tonal palette 思路一致，但只保留本 UI 实际用到的几个角色，避免引入整套
 * material-color-utilities。支持三种种子来源：封面（MONET）、手动 HSV（MANUAL）、
 * 预设（PRESET）。配置写入 SharedPreferences，下次启动沿用。</p>
 */
final class MonetPalette {
    private MonetPalette() {}

    static final int DEFAULT_SEED = 0xFFE7B26B; // 夜航默认琥珀
    static final int MODE_MONET = 0, MODE_MANUAL = 1, MODE_PRESET = 2;

    static final int[] PRESET_SEEDS = {
            0xFFE7B26B, // 琥珀
            0xFF72B8E8, // 海盐
            0xFF8FC98A, // 苔绿
            0xFFB39AE8, // 暮紫
            0xFFEA8D78, // 珊瑚
            0xFFE89AB8, // 樱粉
    };
    static final String[] PRESET_NAMES = {"琥珀", "海盐", "苔绿", "暮紫", "珊瑚", "樱粉"};
    /** 手动选色的取值范围（不透明度固定为 0.9 的明亮种子）。 */
    static final int MANUAL_MIN_SAT = 15;

    private static final String PREF = "nightdeck_theme";
    private static SharedPreferences sPrefs;

    private static int sMode = MODE_MONET;
    private static int sPreset = 0;
    private static int sManualHue = 36;
    private static int sManualSat = 60;
    private static int sMonetSeed = DEFAULT_SEED;
    private static int sSeed = DEFAULT_SEED;

    // 派生角色（LegacyLayout.syncFromMonet() 会同步到它的动态颜色字段）
    static int accent;
    static int accentInk;
    static int panel;
    static int card;
    static int raise;
    static int field;
    static int ink;
    static int inkDim;
    static int inkMuted;
    static int line;
    static int warm;
    static int cool;
    static int error;

    static {
        recompute();
    }

    static void init(Context ctx) {
        if (ctx == null) return;
        try {
            sPrefs = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            sMode = clamp(sPrefs.getInt("mode", MODE_MONET), 0, 2);
            sPreset = clamp(sPrefs.getInt("preset", 0), 0, PRESET_SEEDS.length - 1);
            sManualHue = clamp(sPrefs.getInt("hue", 36), 0, 359);
            sManualSat = clamp(sPrefs.getInt("sat", 60), MANUAL_MIN_SAT, 100);
            sMonetSeed = sPrefs.getInt("monet_seed", DEFAULT_SEED);
        } catch (Throwable ignored) {
        }
        applyToLegacy();
    }

    static int mode() { return sMode; }
    static int seed() { return sSeed; }
    static int presetIndex() { return sPreset; }
    static int manualHue() { return sManualHue; }
    static int manualSat() { return sManualSat; }
    static int monetSeed() { return sMonetSeed; }

    static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    static int paletteFromSeed(int seed) {
        seed |= 0xFF000000;
        final float[] hsv = new float[3];
        Color.colorToHSV(seed, hsv);
        final float h = hsv[0];
        final float s = hsv[1];
        final float v = hsv[2];
        accent = hsvToColor(h, clampF(s * 0.9f + 0.05f, 0.30f, 0.72f),
                clampF(Math.max(v, 0.80f), 0.82f, 0.93f));
        accentInk = hsvToColor(h, clampF(s * 0.9f + 0.04f, 0.25f, 0.60f), 0.105f);
        final float neutralSat = s * 0.68f;
        panel = hsvToColor(h, clampF(neutralSat, 0.08f, 0.36f), 0.098f);
        card = hsvToColor(h, clampF(neutralSat * 1.03f, 0.08f, 0.36f), 0.114f);
        raise = hsvToColor(h, clampF(neutralSat * 1.06f, 0.08f, 0.36f), 0.133f);
        field = hsvToColor(h, clampF(neutralSat * 1.09f, 0.08f, 0.36f), 0.165f);
        ink = hsvToColor(h, 0.10f, 0.953f);
        inkDim = hsvToColor(h, 0.16f, 0.725f);
        inkMuted = hsvToColor(h, 0.19f, 0.553f);
        line = (ink & 0x00FFFFFF) | 0x22000000;
        warm = accent;
        cool = hsvToColor((h + 150f) % 360f, 0.40f, 0.82f);
        error = 0xFFFFB4AB;
        return accent;
    }

    private static void recompute() {
        switch (sMode) {
            case MODE_PRESET:
                sSeed = PRESET_SEEDS[clamp(sPreset, 0, PRESET_SEEDS.length - 1)];
                break;
            case MODE_MANUAL:
                sSeed = hsvToColor(clamp(sManualHue, 0, 359),
                        clamp(sManualSat, MANUAL_MIN_SAT, 100) / 100f, 0.90f);
                break;
            case MODE_MONET:
            default:
                sSeed = sMonetSeed == 0 ? DEFAULT_SEED : sMonetSeed;
                break;
        }
        paletteFromSeed(sSeed);
    }

    private static float clampF(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static int hsvToColor(float h, float s, float v) {
        return Color.HSVToColor(new float[]{((h % 360f) + 360f) % 360f,
                clampF(s, 0f, 1f), clampF(v, 0f, 1f)});
    }

    private static void save() {
        if (sPrefs == null) return;
        try {
            sPrefs.edit().putInt("mode", sMode).putInt("preset", sPreset)
                    .putInt("hue", sManualHue).putInt("sat", sManualSat)
                    .putInt("monet_seed", sMonetSeed).apply();
        } catch (Throwable ignored) {
        }
    }

    private static void applyToLegacy() {
        try { LegacyLayout.syncFromMonet(); } catch (Throwable ignored) {}
    }

    static void setMode(int m) {
        sMode = clamp(m, 0, 2);
        recompute();
        save();
        applyToLegacy();
    }

    static void setPreset(int idx) {
        sPreset = clamp(idx, 0, PRESET_SEEDS.length - 1);
        sMode = MODE_PRESET;
        recompute();
        save();
        applyToLegacy();
    }

    static void setManual(int hue, int sat) {
        sManualHue = clamp(hue, 0, 359);
        sManualSat = clamp(sat, MANUAL_MIN_SAT, 100);
        sMode = MODE_MANUAL;
        recompute();
        save();
        applyToLegacy();
    }

    /** 封面（或外部）提取出的种子；只在 MONET 模式下立刻生效。 */
    static void setMonetSeed(int argb) {
        if ((argb >>> 24) == 0) return;
        sMonetSeed = argb | 0xFF000000;
        recompute();
        save();
        applyToLegacy();
    }

    static int accentForSeed(int seed) {
        final float[] hsv = new float[3];
        Color.colorToHSV(seed | 0xFF000000, hsv);
        return hsvToColor(hsv[0], clampF(hsv[1] * 0.9f + 0.05f, 0.30f, 0.72f),
                clampF(Math.max(hsv[2], 0.80f), 0.82f, 0.93f));
    }
}
