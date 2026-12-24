// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
package com.immersive.music.ui;

import android.content.Context;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import static com.immersive.music.ui.LegacyLayout.*;
import static com.immersive.music.ui.LayoutKit.*;

final class LibraryPanel {
    private LibraryPanel() {}

    /** 左栏页签上次高亮的下标（0 搜索 / 1 发现 / 2 收藏 / 3 我的）；用于下划线滑动。 */
    private static int sPrevLibSel = -1;
    private static View libraryTab(final Context ctx, String text, boolean selected,
                                   final String action, int w, int h) {
        final FrameLayout tab = new FrameLayout(ctx);
        final TextView tv = label(ctx, text, 11.5f, selected ? C_TEXT : C_TEXT_MUTED, selected);
        tv.setGravity(Gravity.CENTER);
        tab.addView(tv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        click(tab, action);
        return tab;
    }

    static void buildLibrary(final Context ctx, final FrameLayout root,
                                     final FrameLayout lib, final PanelView out,
                                     final FormState.Form form, final UiState state,
                                     int libW, int libH) {
        final int pad = D(ctx, 10f);
        final int innerW = Math.max(1, libW - pad * 2);
        final boolean queue = state != null && state.queueView;
        final boolean mine = state != null && state.minePageOpen && !queue;
        final int tabW = Math.max(D(ctx, 40f), innerW / 4);
        final int tabH = D(ctx, 44f);
        final int curTab = UiShell.sCurTab;
        final String[] labels = {"搜索", "发现", "收藏", "我的"};
        final String[] actions = {"tab=0", "tab=1", "tab=3", "mine.open"};

        // 四个页签永驻左栏顶部：搜索/发现/收藏/我的不参与任何内容翻转，
        // 队列与「我的」也在同一排页签下显示内容（队列时无页签高亮）。
        int selIdx = -1;
        for (int i = 0; i < 4; i++) {
            final boolean sel = !queue && (mine ? (i == 3)
                    : (i == 0 && curTab == 0) || (i == 1 && curTab == 1)
                    || (i == 2 && curTab == 3));
            if (sel) selIdx = i;
            final View tab = libraryTab(ctx, labels[i], sel, actions[i], tabW, tabH);
            addChild(lib, tab, pad + i * tabW, pad, tabW, tabH);
        }
        if (selIdx >= 0) {
            // 单一指示条：切换时从旧页签滑到新页签；页签本身原地不动。
            final int lineW = D(ctx, 26f);
            final int lineH = D(ctx, 2f);
            final View line = new View(ctx);
            line.setBackground(bg(C_ACCENT, D(ctx, 1f)));
            final int lineX = pad + selIdx * tabW + (tabW - lineW) / 2;
            final int lineY = pad + tabH - D(ctx, 6f);
            if (sPrevLibSel >= 0 && sPrevLibSel != selIdx) {
                line.setTranslationX((sPrevLibSel - selIdx) * (float) tabW);
                line.post(new Runnable() {
                    @Override
                    public void run() {
                        line.animate().translationX(0f).setDuration(220L)
                                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.4f))
                                .start();
                    }
                });
            }
            addChild(lib, line, lineX, lineY, lineW, lineH);
            sPrevLibSel = selIdx;
        }
        int contentTop = pad + tabH + D(ctx, 6f);

        if (queue) {
            // 队列内容也在常驻页签下方：保留 44dp 返回行 + 标题，列表仍留够 4 行。
            final IconView back = new IconView(ctx, "chevron-left", C_TEXT_DIM, 0, D(ctx, 16f));
            click(back, "queue");
            back.setContentDescription(Lang.t("返回"));
            addChild(lib, back, pad, contentTop, D(ctx, 44f), D(ctx, 44f));
            final TextView head = label(ctx, "播放队列", 15f, C_TEXT, true);
            head.setGravity(Gravity.CENTER_VERTICAL);
            addChild(lib, head, pad + D(ctx, 50f), contentTop,
                    Math.max(D(ctx, 40f), innerW - D(ctx, 50f)), D(ctx, 44f));
            contentTop += D(ctx, 44f) + D(ctx, 4f);
        }

        if (mine) {
            buildMineContent(ctx, out, lib, state, pad, contentTop,
                    innerW, Math.max(D(ctx, 80f), libH - contentTop - pad));
            return;
        }

        if (!queue) {
            if (state != null && !state.warningAt(state.sourceIndex).isEmpty()) {
                TextView warning = label(ctx, state.warningAt(state.sourceIndex), 11.5f, C_ERROR, true);
                warning.setGravity(Gravity.CENTER);
                warning.setSingleLine(true);
                warning.setBackground(bg(mix(C_FIELD, C_ERROR, 0.10f), D(ctx, 10f)));
                click(warning, "account.login=" + state.sourceIndex);
                addChild(lib, warning, pad, contentTop, innerW, D(ctx, 34f));
                contentTop += D(ctx, 38f);
            }
            if (curTab == 0) {
                // 搜索行：左侧搜索图标按钮 + EditText；键盘 Enter/搜索键或图标都能触发。
                final int rowH = D(ctx, 44f);
                final LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setBackground(bg(C_FIELD, D(ctx, 10f)));
                final IconView si = new IconView(ctx, "search", C_TEXT_MUTED, 0, D(ctx, 15f));
                click(si, "search");
                si.setContentDescription(Lang.t("搜索"));
                row.addView(si, new LinearLayout.LayoutParams(D(ctx, 44f), D(ctx, 44f)));
                final EditText box = new EditText(ctx);
                box.setSingleLine(true);
                box.setHint(Lang.t("搜索歌曲"));
                box.setHintTextColor(C_TEXT_MUTED);
                box.setTextColor(C_TEXT);
                box.setTextSize(TypedValue.COMPLEX_UNIT_PX, SP(ctx, 14f));
                box.setIncludeFontPadding(false);
                box.setPadding(0, 0, D(ctx, 8f), 0);
                box.setBackground(null);
                box.setGravity(Gravity.CENTER_VERTICAL);
                box.setFocusable(true);
                box.setFocusableInTouchMode(true);
                box.setCursorVisible(true);
                box.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
                box.setInputType(EditorInfo.TYPE_CLASS_TEXT);
                if (state != null && state.keyword != null && state.keyword.length() > 0) {
                    box.setText(state.keyword);
                }
                box.setOnEditorActionListener(new TextView.OnEditorActionListener() {
                    @Override
                    public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                        if (actionId == EditorInfo.IME_ACTION_SEARCH
                                || actionId == EditorInfo.IME_ACTION_DONE
                                || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                            UiShell.dispatchAction("search");
                            try {
                                InputMethodManager imm = (InputMethodManager)
                                        ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
                                if (imm != null) imm.hideSoftInputFromWindow(box.getWindowToken(), 0);
                            } catch (Throwable ignored) {
                            }
                            return true;
                        }
                        return false;
                    }
                });
                box.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        box.requestFocus();
                        try {
                            InputMethodManager imm = (InputMethodManager)
                                    ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
                            if (imm != null) imm.showSoftInput(box, 0);
                        } catch (Throwable ignored) {
                        }
                    }
                });
                row.addView(box, new LinearLayout.LayoutParams(0, D(ctx, 44f), 1f));
                addChild(lib, row, pad, contentTop, innerW, rowH);
                out.register(PanelView.ROLE_SEARCH, box);
                contentTop += rowH + D(ctx, 6f);
            } else if (curTab == 3 && state != null && state.sourceIndex != 4) {
                boolean local = state.sourceIndex == 3;
                TextView target = label(ctx, local ? "管理本地目录" : "收藏位置：" + UiShell.favPosLabel, 12f, C_ACCENT, true);
                target.setSingleLine(true);
                target.setEllipsize(android.text.TextUtils.TruncateAt.END);
                click(target, local ? "local.manage" : "favpos.pick");
                addChild(lib, target, pad, contentTop, innerW, D(ctx, 32f));
                contentTop += D(ctx, 36f);
            } else if (curTab == 1 && state != null && state.recTabs != null
                    && state.recTabs.length > 0) {
                final LinearLayout tabs = new LinearLayout(ctx);
                tabs.setOrientation(LinearLayout.HORIZONTAL);
                tabs.setGravity(Gravity.CENTER_VERTICAL);
                for (int ti = 0; ti < state.recTabs.length; ti++) {
                    final boolean on = ti == state.recTab;
                    final TextView tab = label(ctx, state.recTabs[ti], 11f,
                            on ? C_ACCENT : C_TEXT_MUTED, on);
                    tab.setGravity(Gravity.CENTER);
                    tab.setPadding(D(ctx, 2f), 0, D(ctx, 2f), 0);
                    click(tab, "subtab=" + ti);
                    tabs.addView(tab, new LinearLayout.LayoutParams(
                            0, D(ctx, 24f), 1f));
                }
                addChild(lib, tabs, pad, contentTop, innerW, D(ctx, 24f));
                contentTop += D(ctx, 24f) + D(ctx, 4f);
            }
        }

        final int listH = Math.max(D(ctx, 40f), libH - contentTop - pad);
        final View list = ComponentFactory.list(ctx);
        addChild(lib, list, pad, contentTop, innerW, listH);
        out.register(PanelView.ROLE_LIST, list);
    }

    private static void buildMineContent(Context ctx, PanelView out, FrameLayout lib,
                                         UiState state, int x, int y, int w, int h) {
        final FrameLayout mine = new FrameLayout(ctx);
        addChild(lib, mine, x, y, w, h);

        // 账号行
        final LinearLayout accRow = new LinearLayout(ctx);
        accRow.setOrientation(LinearLayout.HORIZONTAL);
        accRow.setGravity(Gravity.CENTER_VERTICAL);
        final IconView avatar = new IconView(ctx, "user-circle", C_TEXT_DIM, 0, D(ctx, 22f));
        avatar.setClickable(false);
        accRow.addView(avatar, new LinearLayout.LayoutParams(D(ctx, 22f), D(ctx, 22f)));
        final String accText = state != null && state.loggedIn
                ? (state.accountLabel != null && state.accountLabel.length() > 0
                        ? state.accountLabel : "已登录")
                : "未登录";
        final TextView acc = label(ctx, accText, 13f,
                state != null && state.loggedIn ? C_TEXT : C_TEXT_DIM, true);
        final LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        al.leftMargin = D(ctx, 8f);
        accRow.addView(acc, al);
        final TextView manage = label(ctx, "账号管理", 11f, C_ACCENT, true);
        manage.setGravity(Gravity.CENTER);
        manage.setPadding(D(ctx, 10f), 0, D(ctx, 10f), 0);
        manage.setBackground(bg(mix(C_RAISE, C_ACCENT, 0.18f), D(ctx, 10f)));
        manage.setContentDescription(Lang.t("管理全部音源账号"));
        click(manage, "accountpage.open");
        final LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, D(ctx, 26f));
        ml.leftMargin = D(ctx, 6f);
        accRow.addView(manage, ml);
        click(accRow, "accountpage.open");
        addChild(mine, accRow, 0, 0, w, D(ctx, 30f));
        out.register(PanelView.ROLE_ACCOUNT, acc);

        final boolean logged = state != null && state.loggedIn;
        if (!logged) {
            final int btnY = D(ctx, 36f);
            final TextView login = label(ctx,
                    state == null ? "扫码登录" : state.loginLabel(), 12f, C_ACCENT_INK, true);
            login.setGravity(Gravity.CENTER);
            login.setPadding(D(ctx, 10f), 0, D(ctx, 10f), 0);
            login.setBackground(bg(C_ACCENT, D(ctx, 10f)));
            click(login, "login.qr");
            addChild(mine, login, 0, btnY, w, D(ctx, 44f));
            out.register(PanelView.ROLE_LOGIN, login);

            final TextView status = label(ctx, state == null ? "" : state.qrStatus,
                    11f, C_TEXT_DIM, false);
            status.setGravity(Gravity.CENTER_VERTICAL);
            final int stY = btnY + D(ctx, 48f);
            addChild(mine, status, 0, stY, w, D(ctx, 20f));
            out.register(PanelView.ROLE_QR_STATUS, status);

            final int qrY = stY + D(ctx, 24f);
            final int side = Math.max(D(ctx, 64f), Math.min(w, h - qrY));
            final View qr = ComponentFactory.qrView(ctx);
            qr.setBackground(bg(0xFFF3EAD9, D(ctx, 12f)));
            qr.setClickable(true);
            qr.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View ignored) {
                    UiShell.toggleQrZoom();
                }
            });
            addChild(mine, qr, Math.max(0, (w - side) / 2), qrY, side, side);
            out.register(PanelView.ROLE_QR, qr);
        } else {
            final int btnY = D(ctx, 36f);
            int nextY = btnY;
            if (state.sourceIndex == 0) {
                final TextView vip = label(ctx, "领取今日会员", 12f, C_ACCENT_INK, true);
                vip.setGravity(Gravity.CENTER);
                vip.setBackground(bg(C_ACCENT, D(ctx, 10f)));
                click(vip, "vip.claim");
                addChild(mine, vip, 0, btnY, w, D(ctx, 44f));
                nextY += D(ctx, 50f);
            }
            final TextView vm = label(ctx,
                    state.vipMsg == null || state.vipMsg.length() == 0 ? " " : state.vipMsg,
                    11f, C_TEXT_DIM, false);
            vm.setGravity(Gravity.CENTER_VERTICAL);
            addChild(mine, vm, 0, nextY, w, D(ctx, 24f));
            out.register(PanelView.ROLE_VIP_MSG, vm);
        }
    }
}
