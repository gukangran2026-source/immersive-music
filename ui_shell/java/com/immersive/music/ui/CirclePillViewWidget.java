// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
package com.immersive.music.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

abstract class CirclePillViewWidget extends View {
    private final Paint ringTrack = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringArc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glyph = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final android.graphics.Path clip = new android.graphics.Path();
    private final android.graphics.Rect srcR = new android.graphics.Rect();
    private final android.graphics.RectF dstR = new android.graphics.RectF();
    private final android.graphics.RectF ringBox = new android.graphics.RectF();
    private android.graphics.Bitmap bmp;
    private String label = "";
    private boolean playing;
    private int percent;
    private float angle;
    private long lastMs;
    private long enterStartMs;
    private final float ringW;

    CirclePillViewWidget(Context ctx) {
        super(ctx);
        ringW = Tokens.dp(ctx, 3f);
        ringTrack.setStyle(Paint.Style.STROKE);
        ringTrack.setStrokeCap(Paint.Cap.ROUND);
        ringTrack.setStrokeWidth(ringW);
        ringArc.setStyle(Paint.Style.STROKE);
        ringArc.setStrokeCap(Paint.Cap.ROUND);
        ringArc.setStrokeWidth(ringW);
        bgPaint.setColor(LegacyLayout.C_CARD);
        glyph.setColor(LegacyLayout.C_TEXT);
        glyph.setTextAlign(Paint.Align.CENTER);
        glyph.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
    }

    void setCoverBitmap(android.graphics.Bitmap image) {
        if (bmp == image) return;
        bmp = image;
        invalidate();
    }

    void setLabel(String text) {
        final String next = text == null || text.length() == 0
                ? "" : text.substring(0, 1);
        if (!next.equals(label)) {
            label = next;
            invalidate();
        }
    }

    void setPlaying(boolean p) {
        if (playing != p) {
            playing = p;
            lastMs = android.os.SystemClock.uptimeMillis();
            invalidate();
        }
    }

    void setPercent(int p) {
        final int n = Math.max(0, Math.min(100, p));
        if (percent != n) {
            percent = n;
            invalidate();
        }
    }

    /** 收起完成后：封面从 0.55 放大到满圆（带一点回弹感）。 */
    void playEnter() {
        enterStartMs = android.os.SystemClock.uptimeMillis();
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final int w = getWidth();
        final int h = getHeight();
        if (w <= 0 || h <= 0) return;
        final float cx = w / 2f;
        final float cy = h / 2f;
        final float R = Math.min(w, h) / 2f;
        final float ri = Math.max(1f, R - ringW);
        final long now = android.os.SystemClock.uptimeMillis();
        if (playing) {
            if (lastMs > 0L) {
                angle = (angle + (now - lastMs) * 360f / 8000f) % 360f;
            }
            lastMs = now;
            postInvalidateOnAnimation();
        } else {
            lastMs = now;
        }
        float sc = 1f;
        if (enterStartMs > 0L) {
            final float p = Math.min(1f, (now - enterStartMs) / 320f);
            final float e = 1f - (float) Math.pow(1f - p, 3);
            sc = 0.55f + 0.45f * e;
            if (p >= 1f) {
                enterStartMs = 0L;
                sc = 1f;
            } else {
                postInvalidateOnAnimation();
            }
        }
        clip.reset();
        clip.addCircle(cx, cy, ri, android.graphics.Path.Direction.CW);
        canvas.save();
        canvas.clipPath(clip);
        canvas.translate(cx, cy);
        canvas.rotate(angle);
        canvas.scale(sc, sc);
        if (bmp != null && bmp.getWidth() > 0 && bmp.getHeight() > 0) {
            final float d = ri * 2f;
            final float k = Math.max(d / bmp.getWidth(), d / bmp.getHeight());
            final float sw = d / k;
            final float sh = d / k;
            final float sx = (bmp.getWidth() - sw) / 2f;
            final float sy = (bmp.getHeight() - sh) / 2f;
            srcR.set(Math.round(sx), Math.round(sy), Math.round(sx + sw), Math.round(sy + sh));
            dstR.set(-ri, -ri, ri, ri);
            canvas.drawBitmap(bmp, srcR, dstR, bmpPaint);
        } else {
            canvas.drawCircle(0f, 0f, ri, bgPaint);
            if (!playing || label.length() == 0) {
                // 与 CoverView 大面板同款占位图标/比例/颜色；未播放时不要显示歌名首字。
                LegacyLayout.drawIconOn(canvas, "music-note", 0f, 0f, ri * 0.88f, 0xFF9A9A9A);
            } else {
                glyph.setTextSize(ri * 0.95f);
                final float baseline = -(glyph.descent() + glyph.ascent()) / 2f;
                canvas.drawText(label, 0f, baseline, glyph);
            }
        }
        canvas.restore();
        // 环形进度：贴着内沿画，不把小胶囊变大。
        final float rr = ri - ringW / 2f;
        ringBox.set(cx - rr, cy - rr, cx + rr, cy + rr);
        ringTrack.setColor((LegacyLayout.C_ACCENT & 0x00FFFFFF) | 0x40000000);
        canvas.drawArc(ringBox, -90f, 360f, false, ringTrack);
        if (percent > 0) {
            ringArc.setColor(LegacyLayout.C_ACCENT);
            canvas.drawArc(ringBox, -90f, 360f * percent / 100f, false, ringArc);
        }
    }
}
