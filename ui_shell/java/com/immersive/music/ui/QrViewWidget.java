// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
package com.immersive.music.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

abstract class QrViewWidget extends View {
    private byte[] cells;
    private int modules;
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint paper = new Paint(Paint.ANTI_ALIAS_FLAG);

    QrViewWidget(Context ctx) {
        super(ctx);
        ink.setColor(LegacyLayout.C_PANEL);
        paper.setColor(LegacyLayout.C_TEXT);
        ink.setStyle(Paint.Style.FILL);
        paper.setStyle(Paint.Style.FILL);
    }

    void setCells(byte[] c, int m) {
        if (c == null || m <= 0) {
            if (cells == null && modules == 0) {
                return;
            }
            cells = null;
            modules = 0;
        } else {
            cells = c;
            modules = m;
        }
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (cells == null || modules <= 0) {
            return;
        }
        final int w = getWidth();
        final int h = getHeight();
        final float side = Math.min(w, h);
        final float ox = (w - side) / 2f;
        final float oy = (h - side) / 2f;
        // 白底整块铺满（quiet zone = 四周各 4 个模块宽的白边）。
        // 之前是白底只铺「码区」、黑块一直画到边，贴在深色面板上时扫码器经常认不出
        // （用户实拍：二维码没有白边，很难扫）。
        canvas.drawRect(ox, oy, ox + side, oy + side, paper);
        final float cell = side / (modules + 8f);
        final float gx = ox + 4f * cell;
        final float gy = oy + 4f * cell;
        for (int r = 0; r < modules; r++) {
            for (int c = 0; c < modules; c++) {
                final int idx = r * modules + c;
                if (idx < cells.length && cells[idx] != 0) {
                    canvas.drawRect(gx + c * cell, gy + r * cell,
                            gx + (c + 1) * cell, gy + (r + 1) * cell, ink);
                }
            }
        }
    }
}
