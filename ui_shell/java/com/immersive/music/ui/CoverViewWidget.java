// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
package com.immersive.music.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

abstract class CoverViewWidget extends View {
    private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glyph = new Paint(Paint.ANTI_ALIAS_FLAG);
    private String label = "";
    private float radius;
    private boolean playing = false;

    CoverViewWidget(Context ctx) {
        super(ctx);
        radius = Tokens.dp(ctx, Tokens.RADIUS_MEDIUM);
        // 封面底色用 secondaryContainer：它在深浅主题下都有足够对比，
        // 且与 primary 抢眼度区分开——封面是"内容"，不该比播放键更亮。
        bg.setColor(LegacyLayout.C_CARD);
        glyph.setColor(LegacyLayout.C_TEXT);
        glyph.setTextAlign(Paint.Align.CENTER);
        glyph.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
    }

    private android.graphics.Bitmap bmp;
    private final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final android.graphics.Rect srcR = new android.graphics.Rect();
    private final android.graphics.RectF dstR = new android.graphics.RectF();
    private final android.graphics.Path clipPath = new android.graphics.Path();

    /** 封面文件到位后换上真实位图（解码失败就退回"首字占位"）。 */
    void setCoverBitmap(android.graphics.Bitmap image) {
        if (bmp == image) return;
        bmp = image;
        invalidate();
    }

    /** 设置首字（取歌名第一个字符；空串时保持空，由 onDraw 画音符图标）。 */
    void setLabel(String text) {
        final String next = text == null || text.length() == 0
                ? "" : text.substring(0, 1);
        if (!next.equals(label)) {
            label = next;
            invalidate();
        }
    }
    /** 未播放时封面用灰色 music-note 占位（图标来自用户提供图标集）。 */
    void setPlaying(boolean p) {
        if (playing != p) {
            playing = p;
            invalidate();
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final int w = getWidth();
        final int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        final android.graphics.RectF box = new android.graphics.RectF(0f, 0f, w, h);
        if (bmp != null && bmp.getWidth() > 0 && bmp.getHeight() > 0) {
            // 圆角裁剪 + center-crop 画真实封面
            clipPath.reset();
            clipPath.addRoundRect(box, radius, radius, android.graphics.Path.Direction.CW);
            canvas.save();
            canvas.clipPath(clipPath);
            final float sc = Math.max(w / (float) bmp.getWidth(),
                    h / (float) bmp.getHeight());
            final float sw = w / sc;
            final float sh = h / sc;
            final float sx = (bmp.getWidth() - sw) / 2f;
            final float sy = (bmp.getHeight() - sh) / 2f;
            srcR.set(Math.round(sx), Math.round(sy),
                    Math.round(sx + sw), Math.round(sy + sh));
            dstR.set(0f, 0f, w, h);
            canvas.drawBitmap(bmp, srcR, dstR, bmpPaint);
            canvas.restore();
            return;
        }
        canvas.drawRoundRect(box, radius, radius, bg);
        if (!playing || label.length() == 0) {
            LegacyLayout.drawIconOn(canvas, "music-note", w / 2f, h / 2f,
                    Math.min(w, h) * 0.44f, 0xFF9A9A9A);
            return;
        }
        glyph.setTextSize(h * 0.42f);
        final float baseline = h / 2f - (glyph.descent() + glyph.ascent()) / 2f;
        canvas.drawText(label, w / 2f, baseline, glyph);
    }
}
