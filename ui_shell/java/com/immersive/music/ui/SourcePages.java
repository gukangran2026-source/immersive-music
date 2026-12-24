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

final class SourcePages {
    private SourcePages() {}

    static void fillSourceSheet(Context ctx, LinearLayout body, final UiState state) {
        final int cur = srcIndex(state);
        for (int i = 0; i < SRC_NAMES.length; i++) {
            final int idx = i;
            final boolean selected = i == cur;
            final LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(D(ctx, 10f), 0, D(ctx, 10f), 0);
            final int primary = SourceLogos.primary(i);
            if (selected) row.setBackground(bg(mix(C_RAISE, primary, 0.16f), D(ctx, 12f)));
            final android.widget.ImageView logo = new android.widget.ImageView(ctx);
            final android.graphics.Bitmap lb = SourceLogos.get(i);
            if (lb != null) {
                logo.setImageBitmap(lb);
                logo.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            } else {
                logo.setBackground(circleBg(primary));
            }
            row.addView(logo, new LinearLayout.LayoutParams(D(ctx, 26f), D(ctx, 26f)));
            final TextView name = label(ctx, SRC_NAMES[i], 13f, selected ? C_TEXT : C_TEXT_DIM, selected);
            final LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            nlp.leftMargin = D(ctx, 10f);
            row.addView(name, nlp);
            if (selected) {
                final IconView chk = new IconView(ctx, "check", C_ACCENT, 0, D(ctx, 16f));
                chk.setClickable(false);
                row.addView(chk, new LinearLayout.LayoutParams(D(ctx, 16f), D(ctx, 16f)));
            }
            click(row, "source.pick=" + i);
            final LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 52f));
            rlp.topMargin = i == 0 ? 0 : D(ctx, 4f);
            body.addView(row, rlp);
        }
    }

    /** 账号管理：四个音源独立登录，统一在这里登录/退出/刷新/领会员。 */
    static void fillAccountsSheet(Context ctx, LinearLayout body, final UiState state) {
        if (state == null) return;
        addGroupTitle(body, ctx, "已登录 " + state.loggedAccountCount() + " / "
                + ACCOUNT_SOURCES.length);
        final TextView note = label(ctx, "各音源账号独立保存，切换音源不会丢失登录。",
                11f, C_TEXT_DIM, false);
        note.setSingleLine(false);
        body.addView(note, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        addActionRow(body, ctx, "刷新账号资料", "account.refresh");
        addActionRow(body, ctx, "导入账号文件", "account.import");
        addActionRow(body, ctx, "导出账号文件（明文）", "account.export");
        addActionRow(body, ctx, "导出诊断日志", "logs.export");

        for (int i = 0; i < ACCOUNT_SOURCES.length; ++i) {
            final int src = ACCOUNT_SOURCES[i];
            final boolean logged = state.accountLoggedAt(src);
            final String status = state.accountLabelAt(src);
            final String msg = state.accountMsgAt(src);
            final LinearLayout card = new LinearLayout(ctx);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(D(ctx, 12f), D(ctx, 10f), D(ctx, 12f), D(ctx, 10f));
            card.setBackground(bgStroke(mix(C_RAISE, SourceLogos.primary(src), 0.08f),
                    D(ctx, 12f), C_LINE, D(ctx, 0.8f)));

            final LinearLayout head = new LinearLayout(ctx);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);
            final android.widget.ImageView logo = new android.widget.ImageView(ctx);
            final android.graphics.Bitmap lb = SourceLogos.get(src);
            if (lb != null) {
                logo.setImageBitmap(lb);
                logo.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            } else {
                logo.setBackground(circleBg(SourceLogos.primary(src)));
            }
            head.addView(logo, new LinearLayout.LayoutParams(D(ctx, 26f), D(ctx, 26f)));
            final LinearLayout titles = new LinearLayout(ctx);
            titles.setOrientation(LinearLayout.VERTICAL);
            titles.setPadding(D(ctx, 10f), 0, 0, 0);
            final TextView name = label(ctx, srcName(src), 13f, C_TEXT, true);
            titles.addView(name, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            final TextView st = label(ctx, status, 11f,
                    logged ? C_TEXT_DIM : C_TEXT_MUTED, false);
            titles.addView(st, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            head.addView(titles, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            card.addView(head, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            if (msg != null && msg.length() > 0) {
                final TextView m = label(ctx, msg, 11f,
                        !state.warningAt(src).isEmpty() ? C_ERROR : logged ? C_TEXT_DIM : C_TEXT_MUTED, false);
                m.setSingleLine(false);
                final LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                mlp.topMargin = D(ctx, 6f);
                card.addView(m, mlp);
            }

            if (logged) {
                final LinearLayout btnRow = new LinearLayout(ctx);
                btnRow.setOrientation(LinearLayout.HORIZONTAL);
                final View relogin = ComponentFactory.rowButton(ctx, Lang.t("重新登录"),
                        "account.login=" + src, "outlined", 11f);
                btnRow.addView(relogin, new LinearLayout.LayoutParams(
                        0, D(ctx, 38f), 1f));
                final View logout = ComponentFactory.rowButton(ctx, Lang.t("退出登录"),
                        "account.logout=" + src, "outlined", 11f);
                final LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                        0, D(ctx, 38f), 1f);
                olp.leftMargin = D(ctx, 8f);
                btnRow.addView(logout, olp);
                final LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                blp.topMargin = D(ctx, 8f);
                card.addView(btnRow, blp);
                if (src == 0) {
                    final View claim = ComponentFactory.rowButton(ctx, Lang.t("签到领会员"),
                            "account.claim=0", "filled", 11f);
                    final LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 38f));
                    clp.topMargin = D(ctx, 6f);
                    card.addView(claim, clp);
                }
            } else {
                final View login = ComponentFactory.rowButton(ctx, Lang.t("登录"),
                        "account.login=" + src, "filled", 11f);
                final LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 38f));
                llp.topMargin = D(ctx, 8f);
                card.addView(login, llp);
            }

            final LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cardLp.topMargin = D(ctx, 8f);
            body.addView(card, cardLp);
        }
    }
}
