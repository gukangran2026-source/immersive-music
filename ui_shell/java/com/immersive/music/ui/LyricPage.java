// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
package com.immersive.music.ui;

import android.content.Context;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import static com.immersive.music.ui.LayoutKit.*;

final class LyricPage {
    private LyricPage() {}

    static void render(SheetRoutes.Scope scope) {
        Context ctx = scope.ctx;
        LinearLayout card = scope.body;
        UiState state = scope.state;
        PanelView out = scope.panel;
        final ComponentFactory.LyricView lv = new ComponentFactory.LyricView(ctx, state);
        lv.setSeekMode(true);
        final LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        llp.leftMargin = D(ctx, 16f);
        llp.rightMargin = D(ctx, 16f);
        llp.topMargin = D(ctx, 6f);
        llp.bottomMargin = D(ctx, 14f);
        card.addView(lv, llp);
        out.register(PanelView.ROLE_LYRIC_BODY, lv);
    }
}
