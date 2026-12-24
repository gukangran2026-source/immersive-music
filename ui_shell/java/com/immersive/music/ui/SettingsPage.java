// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
package com.immersive.music.ui;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import static com.immersive.music.ui.LegacyLayout.*;
import static com.immersive.music.ui.LayoutKit.*;
import static com.immersive.music.ui.SettingsRows.*;

final class SettingsPage {
    private SettingsPage() {}

    static void fillSettingsSheet(Context ctx, LinearLayout body, final UiState state) {
        // 按常用度排序：歌词/面板/播放在前；取色、透明度、界面语言默认折叠。
        final LinearLayout lyrics = addCollapsibleGroup(body, ctx, "g.lyrics", "歌词", false);
        final LinearLayout panel = addCollapsibleGroup(body, ctx, "g.panel", "面板", false);
        final LinearLayout play = addCollapsibleGroup(body, ctx, "g.play", "播放", false);
        final LinearLayout color = addCollapsibleGroup(body, ctx, "g.color", "取色", true);
        final LinearLayout opacity = addCollapsibleGroup(body, ctx, "g.opacity", "透明度", true);
        final LinearLayout ui = addCollapsibleGroup(body, ctx, "g.ui", "界面", true);
        final View preview = new View(ctx);
        preview.setBackground(bg(C_ACCENT, D(ctx, 14f)));
        final LinearLayout prefRow = new LinearLayout(ctx);
        prefRow.setOrientation(LinearLayout.HORIZONTAL);
        prefRow.setGravity(Gravity.CENTER_VERTICAL);
        prefRow.addView(preview, new LinearLayout.LayoutParams(D(ctx, 28f), D(ctx, 28f)));
        final TextView curLabel = label(ctx, "当前主色", 12f, C_TEXT_DIM, false);
        final LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        clp.leftMargin = D(ctx, 10f);
        prefRow.addView(curLabel, clp);
        final int curMode = MonetPalette.mode();
        final TextView curModeTv = label(ctx,
                curMode == MonetPalette.MODE_MONET ? "莫奈"
                        : (curMode == MonetPalette.MODE_MANUAL ? "手动" : "预设"),
                12f, C_ACCENT, true);
        prefRow.addView(curModeTv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        color.addView(prefRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 36f)));

        final LinearLayout modeRow = new LinearLayout(ctx);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        final String[] modeLabels = {"莫奈", "手动", "预设"};
        final String[] modeActions = {"color.mode=monet", "color.mode=manual", "color.mode=preset"};
        for (int i = 0; i < 3; i++) {
            final boolean sel = curMode == i;
            final TextView mb = label(ctx, modeLabels[i], 12f,
                    sel ? C_ACCENT_INK : C_TEXT_DIM, sel);
            mb.setGravity(Gravity.CENTER);
            mb.setBackground(bg(sel ? C_ACCENT : C_FIELD, D(ctx, 10f)));
            click(mb, modeActions[i]);
            final LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, D(ctx, 44f), 1f);
            mlp.leftMargin = i == 0 ? 0 : D(ctx, 4f);
            modeRow.addView(mb, mlp);
        }
        final LinearLayout.LayoutParams modeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 48f));
        modeLp.bottomMargin = D(ctx, 4f);
        color.addView(modeRow, modeLp);

        if (curMode == MonetPalette.MODE_PRESET) {
            final LinearLayout swRow = new LinearLayout(ctx);
            swRow.setOrientation(LinearLayout.HORIZONTAL);
            swRow.setGravity(Gravity.CENTER_VERTICAL);
            for (int i = 0; i < MonetPalette.PRESET_SEEDS.length; i++) {
                final int accent = MonetPalette.accentForSeed(MonetPalette.PRESET_SEEDS[i]);
                final View sw = colorSwatch(ctx, accent,
                        i == MonetPalette.presetIndex(), "color.preset=" + i);
                sw.setContentDescription(Lang.t(MonetPalette.PRESET_NAMES[i]));
                swRow.addView(sw, new LinearLayout.LayoutParams(0, D(ctx, 44f), 1f));
            }
            color.addView(swRow, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 48f)));
        } else if (curMode == MonetPalette.MODE_MANUAL) {
            // 手动：色相 0..359 + 饱和度 15..100；拖动只更新预览，松手才重建整块界面。
            final int[] hueBox = {MonetPalette.manualHue()};
            final int[] satBox = {MonetPalette.manualSat()};
            final LinearLayout hueHead = new LinearLayout(ctx);
            hueHead.setOrientation(LinearLayout.HORIZONTAL);
            hueHead.setGravity(Gravity.CENTER_VERTICAL);
            final TextView hl = label(ctx, "色相", 12f, C_TEXT_DIM, false);
            hueHead.addView(hl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            final TextView hv = label(ctx, hueBox[0] + "°", 12f, C_TEXT_DIM, true);
            hueHead.addView(hv, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            color.addView(hueHead, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 22f)));
            final ComponentFactory.CanvasProgress hueBar =
                    new ComponentFactory.CanvasProgress(ctx, false,
                            Math.round(hueBox[0] * 100f / 359f));
            hueBar.setBarHeightPx(D(ctx, 4f));
            hueBar.setTicks(false);
            hueBar.setShowThumb(true);
            hueBar.setSeekListener(new ComponentFactory.CanvasProgress.SeekListener() {
                @Override
                public void onSeek(int percent, boolean committed) {
                    hueBox[0] = Math.round(percent * 359f / 100f);
                    hv.setText(hueBox[0] + "°");
                    updateColorPreview(preview, hueBox[0], satBox[0]);
                    if (committed) {
                        UiShell.dispatchAction("color.manual=" + hueBox[0] + "," + satBox[0]);
                    }
                }
            });
            color.addView(hueBar, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 40f)));

            final LinearLayout satHead = new LinearLayout(ctx);
            satHead.setOrientation(LinearLayout.HORIZONTAL);
            satHead.setGravity(Gravity.CENTER_VERTICAL);
            final TextView sl = label(ctx, "饱和度", 12f, C_TEXT_DIM, false);
            satHead.addView(sl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            final TextView sv = label(ctx, satBox[0] + "%", 12f, C_TEXT_DIM, true);
            satHead.addView(sv, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            color.addView(satHead, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 22f)));
            final ComponentFactory.CanvasProgress satBar =
                    new ComponentFactory.CanvasProgress(ctx, false,
                            Math.round((satBox[0] - MonetPalette.MANUAL_MIN_SAT) * 100f
                                    / (100f - MonetPalette.MANUAL_MIN_SAT)));
            satBar.setBarHeightPx(D(ctx, 4f));
            satBar.setTicks(false);
            satBar.setShowThumb(true);
            satBar.setSeekListener(new ComponentFactory.CanvasProgress.SeekListener() {
                @Override
                public void onSeek(int percent, boolean committed) {
                    satBox[0] = MonetPalette.MANUAL_MIN_SAT
                            + Math.round(percent * (100 - MonetPalette.MANUAL_MIN_SAT) / 100f);
                    sv.setText(satBox[0] + "%");
                    updateColorPreview(preview, hueBox[0], satBox[0]);
                    if (committed) {
                        UiShell.dispatchAction("color.manual=" + hueBox[0] + "," + satBox[0]);
                    }
                }
            });
            color.addView(satBar, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 40f)));
        }

        // 透明度拆成三个独立区域：背景 / 控件内容 / 滑层。背景仍存到 Backend 的
        // sAlpha（与旧配置兼容），内容与滑层存 UI 自己的 nightdeck_layers。
        addLayerOpacity(ctx, opacity, "面板背景", Math.max(35, Math.min(100, UiShell.panelOpacity())),
                new OpacitySetter() {
                    @Override public void onOpacity(int pct, boolean committed) {
                        UiShell.panelOpacityChanged(pct, committed);
                    }
                });
        addLayerOpacity(ctx, opacity, "控件区域", Math.max(35, Math.min(100, UiShell.contentOpacity())),
                new OpacitySetter() {
                    @Override public void onOpacity(int pct, boolean committed) {
                        UiShell.contentOpacityChanged(pct, committed);
                    }
                });
        addLayerOpacity(ctx, opacity, "滑层区域", Math.max(35, Math.min(100, UiShell.sheetOpacity())),
                new OpacitySetter() {
                    @Override public void onOpacity(int pct, boolean committed) {
                        UiShell.sheetOpacityChanged(pct, committed);
                    }
                });

        addActionRow(play, ctx, "音效与混音", "audiopage.open");
        addActionRow(play, ctx, "清理旧封面缓存", "cache.clear");
        addSwitchRow(play, ctx, "进入世界自动播放", "autoPlay.toggle", state.autoPlay);
        addSwitchRow(play, ctx, "离开世界继续播放", "continueOutsideWorld.toggle",
                state.continueOutsideWorld);

        final boolean capsuleMode = UiShell.smallCapsuleMode();
        addGroupTitle(panel, ctx, "小面板形态（二选一）");
        addChoiceRow(panel, ctx, "小面板", "smallmode=0", !capsuleMode);
        addChoiceRow(panel, ctx, "胶囊", "smallmode=1", capsuleMode);

        addSwitchRow(panel, ctx, "关闭中面板（精简）", "mini.toggle", state.miniOff);
        addSwitchRow(panel, ctx, "打开容器/暂停页隐藏面板", "guiGate.toggle",
                state.hideOnContainer);
        final LinearLayout smallModeBox = new LinearLayout(ctx);
        smallModeBox.setOrientation(LinearLayout.VERTICAL);
        smallModeBox.setTag("mode:small");
        addSwitchRow(smallModeBox, ctx, "极简小面板（仅封面，点击展开）", "minicover.toggle",
                state.miniCover);
        smallModeBox.setVisibility(capsuleMode ? View.GONE : View.VISIBLE);
        panel.addView(smallModeBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        addIntSlider(ctx, panel, "小面板长度", UiShell.barWidthDp(), 240, 560, " dp",
                new IntSetter() {
                    @Override public void onValue(int v, boolean committed) {
                        UiShell.barSizeChanged(v, UiShell.barHeightDp(), committed);
                    }
                });
        addIntSlider(ctx, panel, "小面板高度", UiShell.barHeightDp(), 48, 96, " dp",
                new IntSetter() {
                    @Override public void onValue(int v, boolean committed) {
                        UiShell.barSizeChanged(UiShell.barWidthDp(), v, committed);
                    }
                });
        addSwitchRow(panel, ctx, "中面板闲置自动收起", "medcollapse.toggle",
                UiShell.medCollapseOn());
        final LinearLayout medTimeBox = new LinearLayout(ctx);
        medTimeBox.setOrientation(LinearLayout.VERTICAL);
        medTimeBox.setTag("mode:medtime");
        addIntSlider(ctx, medTimeBox, "中面板自动收起时间", UiShell.medCollapseSec(),
                1, 60, " 秒",
                new IntSetter() {
                    @Override public void onValue(int v, boolean committed) {
                        UiShell.medCollapseSecChanged(v, committed);
                    }
                });
        medTimeBox.setVisibility(UiShell.medCollapseOn() ? View.VISIBLE : View.GONE);
        panel.addView(medTimeBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        final LinearLayout capsuleBox = new LinearLayout(ctx);
        capsuleBox.setOrientation(LinearLayout.VERTICAL);
        capsuleBox.setTag("mode:capsule");
        addGroupTitle(capsuleBox, ctx, "胶囊");
        addIntSlider(ctx, capsuleBox, "小胶囊透明度", UiShell.pillAlphaPct(), 0, 100, "%",
                new IntSetter() {
                    @Override public void onValue(int v, boolean committed) {
                        UiShell.pillAlphaChanged(v, committed);
                    }
                });
        addIntSlider(ctx, capsuleBox, "自动收成小胶囊（0=关闭）", UiShell.pillCollapseSec(),
                0, 60, " 秒",
                new IntSetter() {
                    @Override public void onValue(int v, boolean committed) {
                        UiShell.pillCollapseSecChanged(v, committed);
                    }
                });
        addSwitchRow(capsuleBox, ctx, "切歌时延伸歌名条", "pill.notify.toggle",
                UiShell.pillNotifyOn());
        addIntSlider(ctx, capsuleBox, "切歌提示停留", UiShell.pillNotifySec(), 0, 10, " 秒",
                new IntSetter() {
                    @Override public void onValue(int v, boolean committed) {
                        UiShell.pillNotifySecChanged(v, committed);
                    }
                });
        capsuleBox.setVisibility(capsuleMode ? View.VISIBLE : View.GONE);
        panel.addView(capsuleBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        addActionRow(lyrics, ctx, "3D 歌词设置", "worldpage.open");
        addSwitchRow(lyrics, ctx, "屏幕悬浮歌词", "floatlyric.toggle", state.floatLyricOn);
        addActionRow(lyrics, ctx, "悬浮歌词外观", "floatpage.open");

        final TextView lang = label(ctx,
                "界面语言：" + (state.english ? "English" : "中文"), 13f, C_TEXT, false);
        lang.setGravity(Gravity.CENTER_VERTICAL);
        lang.setPadding(D(ctx, 2f), 0, D(ctx, 2f), 0);
        click(lang, "lang.toggle");
        ui.addView(lang, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 48f)));

        SheetRoutes.addExtensions(ctx, ui);
    }
}
