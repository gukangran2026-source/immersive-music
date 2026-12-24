// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
package com.immersive.music.ui;

import android.content.Context;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import static com.immersive.music.ui.LegacyLayout.*;
import static com.immersive.music.ui.LayoutKit.*;

final class PlayerPanels {
    private PlayerPanels() {}

    static PanelView build(Context ctx, FormState.Form form, UiState state) {
        if (form == null) return null;
        switch (form) {
            case Bar:
                return buildBar(ctx, state);
            case Medium:
                return buildMedium(ctx, state);
            case Large:
                return buildLarge(ctx, state);
            case Circle:
                return buildCircle(ctx, state);
            case CircleNotify:
                return buildCircleNotify(ctx, state);
            default:
                return null;
        }
    }

    private static PanelView buildBar(Context ctx, UiState state) {
        final FormState.Form form = FormState.Form.Bar;
        final int pw = UiShell.panelWidthFor(form);
        final int ph = UiShell.panelHeightFor(form);
        final HotFrame root = new HotFrame(ctx);
        final boolean miniCover = state != null && state.miniCover
                && !UiShell.smallCapsuleMode() && !UiShell.pillNotifyBar();
        if (miniCover) {
            root.setBackground(null);
        } else {
            root.setBackground(bgStroke(panelColor(state),
                    D(ctx, Math.max(12f, UiShell.barHeightDp() / 2f)),
                    C_LINE, D(ctx, 0.8f)));
        }
        final PanelView out = new PanelView(root);

        if (miniCover) {
            // 极简小面板：只见封面；点击按正常展开逻辑，尊重「关闭中面板」。
            final int side = Math.max(1, Math.min(pw, ph));
            final View cover = ComponentFactory.cover(ctx, Tokens.MINI_COVER);
            place(root, cover, (pw - side) / 2, (ph - side) / 2, side, side);
            clickRun(cover, new Runnable() {
                @Override
                public void run() {
                    UiShell.requestForm(FormState.Form.Medium);
                }
            });
            cover.setContentDescription(Lang.t("展开播放机台"));
            out.register(PanelView.ROLE_COVER, cover);
            return out;
        }

        final int coverSize = D(ctx, 32f);
        final View cover = ComponentFactory.cover(ctx, 32f);
        place(root, cover, D(ctx, 10f), (ph - coverSize) / 2, coverSize, coverSize);
        out.register(PanelView.ROLE_COVER, cover);

        if (UiShell.pillNotifyBar()) {
            // 切歌提示：只展开封面 + 歌名，不带控制键/进度条；宽度按歌名收缩。
            final TextView titleOnly = label(ctx, "", 13f, C_TEXT, true);
            titleOnly.setGravity(Gravity.CENTER_VERTICAL);
            place(root, titleOnly, D(ctx, 48f), 0,
                    Math.max(D(ctx, 20f), pw - D(ctx, 48f) - D(ctx, 12f)), ph);
            out.register(PanelView.ROLE_TITLE, titleOnly);
            return out;
        }

        final int btn = D(ctx, pw < D(ctx, 300f) ? 40f : 44f);
        final int right = pw - D(ctx, 8f);
        final int expX = right - btn;
        final int nextX = expX - btn;
        final int playX = nextX - btn;
        final int prevX = playX - btn;

        final TextView title = label(ctx, "", 13f, C_TEXT, true);
        title.setGravity(Gravity.CENTER_VERTICAL);
        place(root, title, D(ctx, 48f), 0, Math.max(D(ctx, 20f), prevX - D(ctx, 48f) - D(ctx, 4f)), ph);
        out.register(PanelView.ROLE_TITLE, title);

        final IconView prev = icon(ctx, "previous", C_TEXT_DIM, 0, 20f, 20f, "prev", "上一首");
        place(root, prev, prevX, (ph - btn) / 2, btn, btn);
        out.register(PanelView.ROLE_PREV, prev);

        final IconView play = new IconView(ctx, state != null && state.playing ? "pause" : "play",
                C_ACCENT, 0, D(ctx, 20f));
        click(play, "play");
        play.setContentDescription(Lang.t("播放/暂停"));
        place(root, play, playX, (ph - btn) / 2, btn, btn);
        out.register(PanelView.ROLE_PLAY, play);

        final IconView next = icon(ctx, "next", C_TEXT_DIM, 0, 20f, 20f, "next", "下一首");
        place(root, next, nextX, (ph - btn) / 2, btn, btn);
        out.register(PanelView.ROLE_NEXT, next);

        final IconView expand = new IconView(ctx, "window-fullscreen", C_TEXT_DIM, 0, D(ctx, 20f));
        final FormState.Form target = (state != null && state.miniOff)
                ? FormState.Form.Large : FormState.Form.Medium;
        clickRun(expand, new Runnable() {
            @Override
            public void run() {
                UiShell.requestForm(target);
            }
        });
        expand.setContentDescription(Lang.t("展开播放机台"));
        place(root, expand, expX, (ph - btn) / 2, btn, btn);

        final ComponentFactory.CanvasProgress prog =
                new ComponentFactory.CanvasProgress(ctx, false, 0);
        prog.setBarHeightPx(D(ctx, 2f));
        prog.setShowThumb(false);
        prog.setTicks(false);
        place(root, prog, D(ctx, 22f), ph - D(ctx, 10f), Math.max(D(ctx, 20f), pw - D(ctx, 44f)), D(ctx, 10f));
        out.register(PanelView.ROLE_PROGRESS, prog);

        return out;
    }

    /** 小胶囊（圆）：封面填满圆 + 贴内沿环形进度；点一下展开回收起前的形态。 */
    private static PanelView buildCircle(Context ctx, UiState state) {
        final int d = UiShell.panelWidthFor(FormState.Form.Circle);
        final HotFrame root = new HotFrame(ctx);
        root.setBackground(null);
        final PanelView out = new PanelView(root);
        final ComponentFactory.CirclePillView pill =
                (ComponentFactory.CirclePillView) ComponentFactory.circlePill(ctx);
        place(root, pill, 0, 0, d, d);
        out.register(PanelView.ROLE_COVER, pill);
        click(pill, "pill.expand");
        pill.setContentDescription(Lang.t("展开小面板"));
        return out;
    }

    /** 胶囊切歌提示：圆胶囊保持不动，右侧延伸出一块只显示歌名的新部分。 */
    private static PanelView buildCircleNotify(Context ctx, UiState state) {
        final FormState.Form form = FormState.Form.CircleNotify;
        final int pw = UiShell.panelWidthFor(form);
        final int ph = UiShell.panelHeightFor(form);
        final HotFrame root = new HotFrame(ctx);
        final int d = Math.min(pw, ph);
        // 整个展开层就是一个与胶囊同高、同圆角的药丸；圆胶囊画在最上层。
        // 不用「左边直角、右边圆角」的拼接块，展开/收起过程也不会露出方形边。
        root.setBackground(bg(C_CARD, D(ctx, ph / 2f)));
        final PanelView out = new PanelView(root);
        final TextView title = labelRaw(ctx,
                state.title == null ? "" : state.title, 13f, C_TEXT, true);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setBackground(null);
        title.setPadding(d + D(ctx, 10f), 0, D(ctx, 10f), 0);
        title.setClickable(true);
        click(title, "pill.expand");
        place(root, title, 0, 0, Math.max(1, pw), ph);
        out.register(PanelView.ROLE_TITLE, title);
        final ComponentFactory.CirclePillView pill =
                (ComponentFactory.CirclePillView) ComponentFactory.circlePill(ctx);
        place(root, pill, 0, 0, d, d);
        out.register(PanelView.ROLE_COVER, pill);
        click(pill, "pill.expand");
        pill.setContentDescription(Lang.t("展开小面板"));
        return out;
    }

    private static PanelView buildMedium(Context ctx, UiState state) {
        final FormState.Form form = FormState.Form.Medium;
        final int pw = UiShell.panelWidthFor(form);
        final int ph = UiShell.panelHeightFor(form);
        final HotFrame root = new HotFrame(ctx);
        root.setBackground(bgStroke(panelColor(state), D(ctx, 20f), C_LINE, D(ctx, 0.8f)));
        final PanelView out = new PanelView(root);
        buildChrome(ctx, root, out, form, state, pw);
        buildDeckPlayer(ctx, root, out, form, state, pw, ph);
        SheetHost.addSheets(ctx, root, out, form, state, pw, ph);
        return out;
    }

    private static void buildChrome(final Context ctx, final FrameLayout root, final PanelView out,
                                    final FormState.Form form, UiState state, int pw) {
        final int x = D(ctx, 16f);
        final int cy = D(ctx, 27f);
        final int h44 = D(ctx, 44f);

        final LinearLayout left = new LinearLayout(ctx);
        left.setOrientation(LinearLayout.HORIZONTAL);
        left.setGravity(Gravity.CENTER_VERTICAL);

        final IconView grip = new IconView(ctx, "drag-handle", C_TEXT_MUTED, 0, D(ctx, 16f));
        grip.setClickable(false);
        left.addView(grip, new LinearLayout.LayoutParams(D(ctx, 16f), D(ctx, 16f)));
        final View gap0 = new View(ctx);
        left.addView(gap0, new LinearLayout.LayoutParams(D(ctx, 4f), 1));

        final LinearLayout lib = new LinearLayout(ctx);
        lib.setOrientation(LinearLayout.HORIZONTAL);
        lib.setGravity(Gravity.CENTER_VERTICAL);
        lib.setPadding(D(ctx, 6f), 0, D(ctx, 6f), 0);
        final IconView libIcon = new IconView(ctx, "library", C_TEXT_DIM, 0, D(ctx, 15f));
        libIcon.setClickable(false);
        lib.addView(libIcon, new LinearLayout.LayoutParams(D(ctx, 15f), D(ctx, 15f)));
        final TextView libText = label(ctx, form == FormState.Form.Large ? "中面板" : "大面板",
                11.5f, C_TEXT_DIM, false);
        final LinearLayout.LayoutParams ltlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ltlp.leftMargin = D(ctx, 5f);
        lib.addView(libText, ltlp);
        clickRun(lib, new Runnable() {
            @Override
            public void run() {
                if (form == FormState.Form.Large) {
                    UiShell.requestForm(state != null && state.miniOff
                            ? FormState.Form.Bar : FormState.Form.Medium);
                } else {
                    UiShell.requestForm(FormState.Form.Large);
                }
            }
        });
        lib.setContentDescription(Lang.t(form == FormState.Form.Large ? "中面板" : "大面板"));
        left.addView(lib, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, h44));

        final FrameLayout chipBox = new FrameLayout(ctx);
        final LinearLayout chip = new LinearLayout(ctx);
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setPadding(D(ctx, 8f), 0, D(ctx, 8f), 0);
        final int chipIdx = srcIndex(state);
        final int chipPrimary = SourceLogos.primary(chipIdx);
        chip.setBackground(bgStroke(mix(C_RAISE, chipPrimary, 0.12f), D(ctx, 14f),
                mix(C_LINE, chipPrimary, 0.55f), D(ctx, 0.8f)));
        final android.widget.ImageView chipIcon = new android.widget.ImageView(ctx);
        final android.graphics.Bitmap chipLogo = SourceLogos.get(chipIdx);
        if (chipLogo != null) {
            chipIcon.setImageBitmap(chipLogo);
            chipIcon.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        } else {
            chipIcon.setBackground(circleBg(chipPrimary));
        }
        chip.addView(chipIcon, new LinearLayout.LayoutParams(D(ctx, 18f), D(ctx, 18f)));
        final TextView src = label(ctx, srcName(chipIdx), 11f, C_TEXT_DIM, false);
        final LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.leftMargin = D(ctx, 6f);
        chip.addView(src, slp);
        chipBox.addView(chip, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, D(ctx, 28f), Gravity.CENTER_VERTICAL));
        click(chipBox, "source.open");
        chipBox.setContentDescription(Lang.t("当前音源"));
        left.addView(chipBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, h44));

        placeWrap(root, left, x, cy - D(ctx, 22f), h44);

        final int minX = pw - D(ctx, 16f) - h44;
        final int pinX = minX - h44;

        final IconView min = new IconView(ctx, "window-minimize", C_TEXT_MUTED, 0, D(ctx, 16f));
        click(min, "form.collapse");
        min.setContentDescription(Lang.t("收起"));
        place(root, min, minX, cy - D(ctx, 22f), h44, h44);

        final IconView pin = new IconView(ctx, "window-pin",
                UiShell.isPinned() ? C_ACCENT : C_TEXT_MUTED, 0, D(ctx, 16f));
        pin.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View ignored) {
                UiShell.togglePin();
                pin.setInk(UiShell.isPinned() ? C_ACCENT : C_TEXT_MUTED);
            }
        });
        pin.setClickable(true);
        pressAnim(pin);
        pin.setContentDescription(Lang.t("固定窗口"));
        place(root, pin, pinX, cy - D(ctx, 22f), h44, h44);
    }

    private static void buildDeckPlayer(Context ctx, FrameLayout root, PanelView out,
                                        FormState.Form form, UiState state, int pw, int ph) {
        final int bodyTop = D(ctx, 50f);
        final int bodyH = Math.max(1, ph - D(ctx, 64f));
        final int coverSize = D(ctx, 128f);
        final View cover = ComponentFactory.cover(ctx, 128f);
        place(root, cover, D(ctx, 16f), bodyTop + (bodyH - coverSize) / 2, coverSize, coverSize);
        out.register(PanelView.ROLE_COVER, cover);

        final int nowX = D(ctx, 160f);
        final int nowW = Math.max(D(ctx, 140f), pw - D(ctx, 310f));

        final TextView title = label(ctx, "", 22f, C_TEXT, true);
        title.setGravity(Gravity.CENTER_VERTICAL);
        place(root, title, nowX, bodyTop, Math.max(D(ctx, 20f), nowW - D(ctx, 48f)), D(ctx, 30f));
        out.register(PanelView.ROLE_TITLE, title);

        final IconView fav = new IconView(ctx, "heart", C_TEXT_DIM, 0, D(ctx, 18f));
        click(fav, "fav");
        fav.setContentDescription(Lang.t("收藏"));
        place(root, fav, nowX + nowW - D(ctx, 44f), bodyTop - D(ctx, 7f), D(ctx, 44f), D(ctx, 44f));
        out.register(PanelView.ROLE_FAV, fav);

        final int metaY = bodyTop + D(ctx, 36f);
        final TextView subtitle = label(ctx, "", 13f, C_TEXT_DIM, false);
        subtitle.setGravity(Gravity.CENTER_VERTICAL);
        place(root, subtitle, nowX, metaY, Math.max(D(ctx, 20f), nowW - D(ctx, 50f)), D(ctx, 18f));
        out.register(PanelView.ROLE_SUBTITLE, subtitle);

        final TextView srcTag = label(ctx, "", 9f, C_ACCENT, true);
        srcTag.setGravity(Gravity.CENTER);
        srcTag.setBackground(bg(C_RAISE, D(ctx, 4f)));
        place(root, srcTag, nowX + nowW - D(ctx, 44f), metaY, D(ctx, 44f), D(ctx, 18f));
        out.register(PanelView.ROLE_SRC_TAG, srcTag);

        final int seekY = bodyTop + D(ctx, 60f);
        final int timeW = D(ctx, 34f);
        final TextView elapsed = label(ctx, "", 11f, C_TEXT_MUTED, false);
        elapsed.setGravity(Gravity.CENTER_VERTICAL);
        place(root, elapsed, nowX, seekY, timeW, D(ctx, 30f));
        out.register(PanelView.ROLE_ELAPSED, elapsed);

        final TextView duration = label(ctx, "", 11f, C_TEXT_MUTED, false);
        duration.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        place(root, duration, nowX + nowW - timeW, seekY, timeW, D(ctx, 30f));
        out.register(PanelView.ROLE_DURATION, duration);

        final ComponentFactory.CanvasProgress prog =
                new ComponentFactory.CanvasProgress(ctx, false, 0);
        prog.setBarHeightPx(D(ctx, 4f));
        prog.setTicks(true);
        prog.setShowThumb(true);
        place(root, prog, nowX + timeW + D(ctx, 8f), seekY,
                Math.max(D(ctx, 30f), nowW - 2 * timeW - D(ctx, 16f)), D(ctx, 30f));
        out.register(PanelView.ROLE_PROGRESS, prog);

        final int transY = bodyTop + D(ctx, 96f);
        final int transH = D(ctx, 52f);
        final ModePillView mode = new ModePillView(ctx, false);
        final String modeText = Lang.t(state == null ? "顺序" : state.playModeLabel());
        mode.setText(modeText);
        click(mode, "playmode");
        mode.setContentDescription(Lang.t("播放模式"));
        final int modeW = Math.max(D(ctx, 78f), mode.desiredWidthPx());
        place(root, mode, nowX, transY + (transH - D(ctx, 32f)) / 2,
                modeW, D(ctx, 32f));
        out.register(PanelView.ROLE_PLAY_MODE, mode);

        final int groupW = D(ctx, 156f);
        final int start = nowX + Math.max(0, (nowW - groupW) / 2);
        final int iconBtn = D(ctx, 44f);
        final int playBtn = D(ctx, 52f);
        final int prevX = start;
        final int playX = prevX + iconBtn + D(ctx, 8f);
        final int nextX = playX + playBtn + D(ctx, 8f);

        final IconView prev = icon(ctx, "previous", C_TEXT, 0, 20f, 20f, "prev", "上一首");
        place(root, prev, prevX, transY + (transH - iconBtn) / 2, iconBtn, iconBtn);
        out.register(PanelView.ROLE_PREV, prev);

        final IconView play = new IconView(ctx, state != null && state.playing ? "pause" : "play",
                C_ACCENT_INK, C_ACCENT, D(ctx, 22f));
        click(play, "play");
        play.setContentDescription(Lang.t("播放/暂停"));
        place(root, play, playX, transY, playBtn, playBtn);
        out.register(PanelView.ROLE_PLAY, play);

        final IconView next = icon(ctx, "next", C_TEXT, 0, 20f, 20f, "next", "下一首");
        place(root, next, nextX, transY + (transH - iconBtn) / 2, iconBtn, iconBtn);
        out.register(PanelView.ROLE_NEXT, next);

        final int railW = D(ctx, 118f);
        final int railX = pw - D(ctx, 16f) - railW;
        final VolumeBar vol = new VolumeBar(ctx);
        vol.setCompact(false);
        vol.setPercent(state == null ? 80 : state.volume);
        place(root, vol, railX, bodyTop, railW, D(ctx, 50f));
        out.register(PanelView.ROLE_VOLUME, vol);

        final int toolsY = bodyTop + bodyH - D(ctx, 52f);
        final int cellW = Math.max(D(ctx, 36f), railW / 3);
        final boolean en = Lang.isEnglish();
        final LinearLayout t1 = toolButton(ctx, "queue-bars", en ? "Queue" : "队列",
                "queue.open", "播放队列");
        place(root, t1, railX, toolsY, cellW, D(ctx, 52f));
        final LinearLayout t2 = toolButton(ctx, "music-note", en ? "Lyrics" : "歌词",
                "lyric", "歌词");
        place(root, t2, railX + cellW, toolsY, cellW, D(ctx, 52f));
        final LinearLayout t3 = toolButton(ctx, "settings", en ? "Setup" : "设置",
                "settings.open", "设置");
        place(root, t3, railX + cellW * 2, toolsY, Math.max(D(ctx, 36f), railW - cellW * 2), D(ctx, 52f));
    }

    private static PanelView buildLarge(Context ctx, UiState state) {
        final FormState.Form form = FormState.Form.Large;
        final int pw = UiShell.panelWidthFor(form);
        final int ph = UiShell.panelHeightFor(form);
        final HotFrame root = new HotFrame(ctx);
        root.setBackground(bgStroke(panelColor(state), D(ctx, 20f), C_LINE, D(ctx, 0.8f)));
        final PanelView out = new PanelView(root);
        buildChrome(ctx, root, out, form, state, pw);

        final int[] lr = libraryRectPx(ctx, pw, ph);
        final FrameLayout lib = new FrameLayout(ctx);
        lib.setBackground(bgStroke(C_CARD, D(ctx, 16f), C_LINE, D(ctx, 0.8f)));
        lib.setClipChildren(true);
        place(root, lib, lr[0], lr[1], lr[2], lr[3]);
        LibraryPanel.buildLibrary(ctx, root, lib, out, form, state, lr[2], lr[3]);

        final int rx = lr[0] + lr[2] + D(ctx, 14f);
        final int rw = Math.max(D(ctx, 160f), pw - D(ctx, 16f) - rx);
        final int bodyTop = D(ctx, 50f);
        final int bodyH = Math.max(1, ph - bodyTop - D(ctx, STATION_BOTTOM_DP));
        buildStationPlayer(ctx, root, out, form, state, rx, bodyTop, rw, bodyH);

        SheetHost.addSheets(ctx, root, out, form, state, pw, ph);
        return out;
    }

    private static void buildStationPlayer(Context ctx, FrameLayout root, PanelView out,
                                           FormState.Form form, UiState state,
                                           int rx, int ry, int rw, int rh) {
        final int coverSize = D(ctx, 84f);
        final View cover = ComponentFactory.cover(ctx, 84f);
        place(root, cover, rx, ry + D(ctx, 30f), coverSize, coverSize);
        out.register(PanelView.ROLE_COVER, cover);

        final int nowX = rx + coverSize + D(ctx, 12f);
        final int nowW = Math.max(D(ctx, 120f), rw - coverSize - D(ctx, 12f));

        final TextView title = label(ctx, "", 18f, C_TEXT, true);
        title.setGravity(Gravity.CENTER_VERTICAL);
        place(root, title, nowX, ry, Math.max(D(ctx, 20f), nowW - D(ctx, 48f)), D(ctx, 30f));
        out.register(PanelView.ROLE_TITLE, title);

        final IconView fav = new IconView(ctx, "heart", C_TEXT_DIM, 0, D(ctx, 16f));
        click(fav, "fav");
        fav.setContentDescription(Lang.t("收藏"));
        place(root, fav, nowX + nowW - D(ctx, 44f), ry - D(ctx, 7f), D(ctx, 44f), D(ctx, 44f));
        out.register(PanelView.ROLE_FAV, fav);

        final int metaY = ry + D(ctx, 36f);
        final TextView subtitle = label(ctx, "", 13f, C_TEXT_DIM, false);
        subtitle.setGravity(Gravity.CENTER_VERTICAL);
        place(root, subtitle, nowX, metaY, Math.max(D(ctx, 20f), nowW - D(ctx, 50f)), D(ctx, 18f));
        out.register(PanelView.ROLE_SUBTITLE, subtitle);

        final TextView srcTag = label(ctx, "", 9f, C_ACCENT, true);
        srcTag.setGravity(Gravity.CENTER);
        srcTag.setBackground(bg(C_RAISE, D(ctx, 4f)));
        place(root, srcTag, nowX + nowW - D(ctx, 44f), metaY, D(ctx, 44f), D(ctx, 18f));
        out.register(PanelView.ROLE_SRC_TAG, srcTag);

        final int seekY = ry + D(ctx, 60f);
        final int timeW = D(ctx, 34f);
        final TextView elapsed = label(ctx, "", 11f, C_TEXT_MUTED, false);
        elapsed.setGravity(Gravity.CENTER_VERTICAL);
        place(root, elapsed, nowX, seekY, timeW, D(ctx, 30f));
        out.register(PanelView.ROLE_ELAPSED, elapsed);

        final TextView duration = label(ctx, "", 11f, C_TEXT_MUTED, false);
        duration.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        place(root, duration, nowX + nowW - timeW, seekY, timeW, D(ctx, 30f));
        out.register(PanelView.ROLE_DURATION, duration);

        final ComponentFactory.CanvasProgress prog =
                new ComponentFactory.CanvasProgress(ctx, false, 0);
        prog.setBarHeightPx(D(ctx, 4f));
        prog.setTicks(true);
        prog.setShowThumb(true);
        place(root, prog, nowX + timeW + D(ctx, 8f), seekY,
                Math.max(D(ctx, 30f), nowW - 2 * timeW - D(ctx, 16f)), D(ctx, 30f));
        out.register(PanelView.ROLE_PROGRESS, prog);

        final int transY = ry + D(ctx, 96f);
        final int transH = D(ctx, 48f);
        final int groupW = D(ctx, 180f);
        final int start = nowX + Math.max(0, (nowW - groupW) / 2);

        final ModePillView mode = new ModePillView(ctx, true);
        mode.setText(Lang.t(state == null ? "顺序" : state.playModeLabel()));
        click(mode, "playmode");
        mode.setContentDescription(Lang.t("播放模式"));
        place(root, mode, start, transY + (transH - D(ctx, 32f)) / 2, D(ctx, 32f), D(ctx, 32f));
        out.register(PanelView.ROLE_PLAY_MODE, mode);

        final int iconBtn = D(ctx, 44f);
        final int playBtn = D(ctx, 48f);
        final int prevX = start + D(ctx, 36f);
        final int playX = prevX + iconBtn + D(ctx, 4f);
        final int nextX = playX + playBtn + D(ctx, 4f);

        final IconView prev = icon(ctx, "previous", C_TEXT, 0, 20f, 20f, "prev", "上一首");
        place(root, prev, prevX, transY + (transH - iconBtn) / 2, iconBtn, iconBtn);
        out.register(PanelView.ROLE_PREV, prev);

        final IconView play = new IconView(ctx, state != null && state.playing ? "pause" : "play",
                C_ACCENT_INK, C_ACCENT, D(ctx, 20f));
        click(play, "play");
        play.setContentDescription(Lang.t("播放/暂停"));
        place(root, play, playX, transY + (transH - playBtn) / 2, playBtn, playBtn);
        out.register(PanelView.ROLE_PLAY, play);

        final IconView next = icon(ctx, "next", C_TEXT, 0, 20f, 20f, "next", "下一首");
        place(root, next, nextX, transY + (transH - iconBtn) / 2, iconBtn, iconBtn);
        out.register(PanelView.ROLE_NEXT, next);

        // 紧凑工具行：音量压到 32dp 高（与工具图标视觉中心对齐），省下的高度给歌词。
        final int railY = ry + D(ctx, 150f);
        final int toolsW = D(ctx, 132f);
        final int volW = Math.max(D(ctx, 80f), rw - toolsW - D(ctx, 8f));
        final VolumeBar vol = new VolumeBar(ctx);
        vol.setCompact(true);
        vol.setPercent(state == null ? 80 : state.volume);
        place(root, vol, rx, railY, volW, D(ctx, 32f));
        out.register(PanelView.ROLE_VOLUME, vol);

        final int toolX = rx + Math.max(0, rw - toolsW);
        final int tY = railY - D(ctx, 6f);
        final int tH = D(ctx, 44f);
        final IconView tq = icon(ctx, "queue-bars", C_TEXT_DIM, 0, 18f, 18f, "queue.open", "播放队列");
        place(root, tq, toolX, tY, tH, tH);
        final IconView tl = icon(ctx, "music-note", C_TEXT_DIM, 0, 18f, 18f, "lyric", "歌词");
        place(root, tl, toolX + tH, tY, tH, tH);
        final IconView ts = icon(ctx, "settings", C_TEXT_DIM, 0, 18f, 18f, "settings.open", "设置");
        place(root, ts, toolX + tH * 2, tY, tH, tH);

        // 歌词区：音量条省下的高度 + 去掉额外"歌词"标题行，预算从 3 行提高到约 4 行
        // （28dp/行）；只在没有打开歌词滑层时构建（ROLE_LYRIC_BODY 只能有一个）。
        final int lyricsTop = ry + D(ctx, 192f);
        final int listBottom = ry + rh;
        final boolean showBaseLyrics = state == null || !state.lyricPageOpen;
        if (showBaseLyrics && listBottom - lyricsTop > D(ctx, 40f)) {
            final ComponentFactory.LyricView lv = new ComponentFactory.LyricView(ctx, state);
            lv.setShowStamps(true);
            place(root, lv, rx, lyricsTop, rw,
                    Math.max(D(ctx, 20f), listBottom - lyricsTop));
            out.register(PanelView.ROLE_LYRIC_BODY, lv);
        }
    }

    // ------------------------------------------------------------------
    // 音乐库（Station 左栏）
    // ------------------------------------------------------------------
}
