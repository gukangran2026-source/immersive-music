// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
package com.immersive.music.ui;

import android.content.Context;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import static com.immersive.music.ui.LegacyLayout.*;
import static com.immersive.music.ui.LayoutKit.*;
import static com.immersive.music.ui.SettingsRows.*;

final class LyricsPreferences {
    private LyricsPreferences() {}

    static void fillAudioSheet(Context ctx, LinearLayout body, final UiState state) {
        // 音效与混音：实际处理已删除，仅保留设置入口和空页面占位。
    }

    static void fillWorldSheet(Context ctx, LinearLayout body, UiState state) {
        // 常用/核心在前展开；字体、特效、数值作为子集默认折叠。
        final LinearLayout scheme = addCollapsibleGroup(body, ctx, "w.scheme", "3D歌词方案", false);
        addChoiceRow(scheme, ctx, "本项目方案（16 档）", "world.scheme=0", state.wScheme == 0);
        addChoiceRow(scheme, ctx, "上游方案（5 层柔光）", "world.scheme=1", state.wScheme == 1);
        final LinearLayout display = addCollapsibleGroup(body, ctx, "w.display", "显示", false);
        final LinearLayout follow = addCollapsibleGroup(body, ctx, "w.follow", "位置与跟随", false);
        final LinearLayout font = addCollapsibleGroup(body, ctx, "w.font", "字体", true);
        final LinearLayout effects = addCollapsibleGroup(body, ctx, "w.effects", "特效", true);
        final LinearLayout values = addCollapsibleGroup(body, ctx, "w.values", "数值", true);

        addSwitchRow(display, ctx, "世界内 3D 歌词", "world.3d", state.w3dOn);
        addSwitchRow(display, ctx, "逐词显示", "world.reveal", state.wReveal);
        addSwitchRow(display, ctx, "字体发光", "world.glow", state.wGlow);
        addSwitchRow(display, ctx, "穿墙可见", "world.wall", state.wWall);
        addSwitchRow(display, ctx, "显示翻译", "world.trans", state.wTrans);
        addSwitchRow(display, ctx, "显示罗马音", "world.roma", state.wRoma);

        addSwitchRow(follow, ctx, "跟随玩家", "world.follow", state.wFollow);
        addSwitchRow(follow, ctx, "随视角转动而移动", "world.viewfollow", state.wViewFollow);
        addSwitchRow(follow, ctx, "视野拉回", "world.keep", state.wKeep);
        addSwitchRow(follow, ctx, "跟随惯性", "world.inertia", state.wInertia);
        addSwitchRow(follow, ctx, "方向锁定", "world.facelock", state.wFaceLock);
        addSwitchRow(follow, ctx, "跑动后退", "world.adaptive", state.wAdaptive);

        addChoiceRow(font, ctx, "内置 霞鹜文楷（默认）", "font.mode=0",
                state.worldFontMode == 0);
        addChoiceRow(font, ctx, "系统字体", "font.mode=2", state.worldFontMode == 2);
        final String[] importedFonts = state.fontNames == null ? new String[0] : state.fontNames;
        for (int fi = 0; fi < importedFonts.length; fi++) {
            final String fn = importedFonts[fi];
            final boolean sel = state.worldFontMode == 3 && fn.equals(state.worldFontFile);
            addChoiceRow(font, ctx, fn, "font.pick=" + b64Name(fn), sel);
        }
        addActionRow(font, ctx, "导入字体文件…", "font.import");
        final TextView fhint = label(ctx,
                "默认只加载内置字体；导入的字体需手动选择才会启用", 10.5f, C_TEXT_MUTED, false);
        fhint.setPadding(D(ctx, 2f), 0, D(ctx, 2f), D(ctx, 6f));
        font.addView(fhint, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        addSwitchRow(effects, ctx, "逐字抖动", "world.wiggle", state.wWiggle);
        addSwitchRow(effects, ctx, "相邻字合并", "world.merge", state.wMerge);
        addSwitchRow(effects, ctx, "弹出特效", "world.pop", state.wPop);
        addChoiceRow(effects, ctx, "弹出：弹跳", "world.poppreset=0", state.wPopPreset == 0);
        addChoiceRow(effects, ctx, "弹出：放大", "world.poppreset=1", state.wPopPreset == 1);
        addChoiceRow(effects, ctx, "弹出：上浮", "world.poppreset=2", state.wPopPreset == 2);
        addChoiceRow(effects, ctx, "消失：炸散", "world.exitpreset=0", state.wExitPreset == 0);
        addChoiceRow(effects, ctx, "消失：上浮", "world.exitpreset=1", state.wExitPreset == 1);
        addChoiceRow(effects, ctx, "消失：下坠", "world.exitpreset=2", state.wExitPreset == 2);
        addChoiceRow(effects, ctx, "消失：收缩", "world.exitpreset=3", state.wExitPreset == 3);
        addChoiceRow(effects, ctx, "消失：淡出", "world.exitpreset=4", state.wExitPreset == 4);
        addSwitchRow(effects, ctx, "照亮地面", "world.groundglow", state.wGroundGlow);

        addSliderRow(values, ctx, "dist", state.wDistPct);
        addSliderRow(values, ctx, "lift", state.wLiftPct);
        addSliderRow(values, ctx, "px", state.wPxPct);
        addSliderRow(values, ctx, "adaptstr", state.wAdaptPct);
        addSliderRow(values, ctx, "delay", state.wDelayPct);
        addSliderRow(values, ctx, "glowstr", state.wGlowPct);

        final TextView reset = label(ctx, "恢复默认", 13f, C_TEXT, true);
        reset.setGravity(Gravity.CENTER);
        reset.setBackground(bg(C_RAISE, D(ctx, 12f)));
        click(reset, "world.reset");
        final LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 44f));
        rlp.topMargin = D(ctx, 10f);
        body.addView(reset, rlp);
    }

    static void fillFloatSheet(Context ctx, LinearLayout body, final UiState state) {
        addGroupTitle(body, ctx, "显示");
        addSwitchRow(body, ctx, "屏幕悬浮歌词", "floatlyric.toggle", state.floatLyricOn);

        addGroupTitle(body, ctx, "字号");
        float sp = UiShell.floatFontSizeSp();
        final TextView sizeLabel = label(ctx,
                String.format(java.util.Locale.US, "字号 %.0fsp", sp),
                12f, C_TEXT_DIM, false);
        body.addView(sizeLabel, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        int pct = Math.round((sp - 16f) / 24f * 100f);
        pct = Math.max(0, Math.min(100, pct));
        final ComponentFactory.CanvasProgress sizeBar =
                new ComponentFactory.CanvasProgress(ctx, false, pct);
        sizeBar.setBarHeightPx(D(ctx, 4f));
        sizeBar.setTicks(false);
        sizeBar.setShowThumb(true);
        sizeBar.setSeekListener(new ComponentFactory.CanvasProgress.SeekListener() {
            @Override public void onSeek(int percent, boolean committed) {
                final float nsp = 16f + percent * (40f - 16f) / 100f;
                sizeLabel.setText(String.format(java.util.Locale.US, "字号 %.0fsp", nsp));
                UiShell.floatFontSizeChanged(nsp, committed);
            }
        });
        final LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 44f));
        slp.topMargin = D(ctx, 2f);
        slp.bottomMargin = D(ctx, 4f);
        body.addView(sizeBar, slp);

        addGroupTitle(body, ctx, "字体");
        final String choice = UiShell.floatFontChoice();
        addChoiceRow(body, ctx, "默认粗体", "float.font=default", "default".equals(choice));
        addChoiceRow(body, ctx, "衬线", "float.font=serif", "serif".equals(choice));
        addChoiceRow(body, ctx, "等宽", "float.font=mono", "mono".equals(choice));
        final String[] fonts = state.fontNames == null ? new String[0] : state.fontNames;
        for (int i = 0; i < fonts.length; i++) {
            final String fn = fonts[i];
            addChoiceRow(body, ctx, fn, "float.font=file:" + b64Name(fn),
                    ("file:" + fn).equals(choice));
        }
        addActionRow(body, ctx, "导入字体文件…", "font.import");
        final TextView hint = label(ctx,
                "自定义字体来自「3D 歌词 → 字体」的导入列表；默认不加载自定义字体",
                10.5f, C_TEXT_MUTED, false);
        hint.setPadding(D(ctx, 2f), 0, D(ctx, 2f), D(ctx, 6f));
        body.addView(hint, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }
}
