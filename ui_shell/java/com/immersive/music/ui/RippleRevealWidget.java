// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
package com.immersive.music.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

abstract class RippleRevealWidget extends View {
    private final float cx, cy, cornerRadius;
    private final int color;
    private final long startMs;
    private final long expandMs = 420L;
    private final long holdMs, wipeMs = 440L;
    private final String badge, label;
    private final int surface;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Runnable onCovered;
    private boolean covered = false, finishing = false;
    private long wipeAt = -1L;
    void finishNow() {
        final long t = android.os.SystemClock.uptimeMillis() - startMs;
        final long at = Math.max(expandMs, t + 60L);
        if (wipeAt < 0 || at < wipeAt) wipeAt = at;
        postInvalidateOnAnimation();
    }
    RippleRevealWidget(Context ctx, float cx, float cy, int color, long hold, Runnable onCovered,
                 float cornerRadius, String badge, String label) {
        super(ctx);
        this.cx = cx; this.cy = cy; this.color = color; this.holdMs = hold;
        this.onCovered = onCovered; this.cornerRadius = cornerRadius;
        this.badge = badge; this.label = label;
        this.startMs = android.os.SystemClock.uptimeMillis();
        // 主色背景不压暗（用户要求保留品牌色亮度）；图标靠径向半透明 halo 与背景
        // 区分，不用实心白/黑圆盘，避免"贴纸感"。
        this.surface = color;
        fill.setColor(surface);
        setClickable(false); setFocusable(false);
        setLayerType(LAYER_TYPE_SOFTWARE, null);
    }
    private static int luminance(int c) {
        return (((c >> 16) & 0xFF) * 299 + ((c >> 8) & 0xFF) * 587
                + (c & 0xFF) * 114) / 1000;
    }
    private void drawBrand(Canvas c, float w, float h, float alpha) {
        if (badge == null && label == null || alpha <= 0f) return;
        final int a = Math.round(255f * Math.max(0f, Math.min(1f, alpha)));
        final Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
        t.setTextAlign(Paint.Align.CENTER);
        final float ccx = w / 2f, ccy = h / 2f;
        final boolean brightBg = luminance(surface) > 120;
        final int fg = brightBg ? 0xFF1B130A : 0xFFFFFFFF;
        if (badge != null && badge.startsWith("logo:")) {
            int li = -1;
            try { li = Integer.parseInt(badge.substring(5)); } catch (Throwable ignored) {}
            final android.graphics.Bitmap lb = SourceLogos.get(li);
            if (lb != null) {
                // 原 SVG 图标放大为主体（低分辨率会糊，所以内嵌 192px 源），无白色圆盘。
                final float sz = Math.min(w, h) * 0.26f;
                final float lcy = ccy - Math.min(w, h) * 0.065f;
                // 很淡的径向 halo：亮底偏暗、深底偏亮，只在图标边缘制造一点区分。
                final int haloCenter = brightBg ? 0x3D000000 : 0x38FFFFFF;
                final int haloMid = brightBg ? 0x1A000000 : 0x18FFFFFF;
                final Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
                halo.setShader(new android.graphics.RadialGradient(ccx, lcy, sz * 0.64f,
                        new int[]{haloCenter, haloMid, 0x00000000},
                        new float[]{0f, 0.62f, 1f}, android.graphics.Shader.TileMode.CLAMP));
                halo.setAlpha(a);
                c.drawCircle(ccx, lcy, sz * 0.64f, halo);
                final Paint bp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
                bp.setAlpha(a);
                c.drawBitmap(lb, null, new android.graphics.RectF(
                        ccx - sz * 0.5f, lcy - sz * 0.5f,
                        ccx + sz * 0.5f, lcy + sz * 0.5f), bp);
            }
        } else if (badge != null) {
            final float br = Math.min(w, h) * 0.085f;
            t.setStyle(Paint.Style.FILL); t.setColor(0xEEFFFFFF);
            t.setAlpha(a);
            c.drawCircle(ccx, ccy - br * 0.35f, br, t);
            t.setColor(color); t.setAlpha(a); t.setFakeBoldText(true);
            t.setTextSize(br * 0.85f);
            c.drawText(badge, ccx, ccy - br * 0.35f + br * 0.31f, t);
        }
        if (label != null) {
            t.setColor(fg); t.setAlpha(a); t.setFakeBoldText(true);
            t.setTextSize(Math.min(w, h) * 0.065f);
            // 图标中心在 ccy-0.065*min、半径 0.13*min，文字基线放到 ccy+0.19*min，
            // 中间留出明显间隔，不再叠字。
            c.drawText(label, ccx, ccy + Math.min(w, h) * 0.19f, t);
        }
    }
    @Override protected void onDraw(Canvas c) {
        final long now = android.os.SystemClock.uptimeMillis();
        final long t = now - startMs;
        final float w = getWidth(), h = getHeight();
        if (w <= 0f || h <= 0f) { postInvalidateOnAnimation(); return; }
        final android.graphics.Path clip = new android.graphics.Path();
        clip.addRoundRect(new android.graphics.RectF(0f, 0f, w, h),
                cornerRadius, cornerRadius, android.graphics.Path.Direction.CW);
        c.save();
        c.clipPath(clip);
        final float maxR = (float) Math.hypot(Math.max(cx, w - cx), Math.max(cy, h - cy)) + 8f;
        if (t < expandMs) {
            final float k = t / (float) expandMs;
            final float e = 1f - (1f - k) * (1f - k) * (1f - k);
            c.drawCircle(cx, cy, maxR * e, fill);
            // 扩散盖住中心后就把源图标/名字淡入（k≈0.35..0.85），不再等 expand 结束。
            final float bk = (k - 0.35f) / 0.50f;
            if (bk > 0f) drawBrand(c, w, h, Math.min(1f, bk));
            c.restore(); postInvalidateOnAnimation(); return;
        }
        if (!covered) {
            covered = true;
            final Runnable r = onCovered;
            onCovered = null;
            if (r != null) post(r);
        }
        final long endCover = (wipeAt > 0) ? wipeAt : (expandMs + holdMs);
        if (t < endCover) {
            c.drawColor(surface);
            drawBrand(c, w, h, 1f);
            c.restore(); postInvalidateOnAnimation(); return;
        }
        if (t < endCover + wipeMs) {
            c.drawColor(surface);
            final float k = (t - endCover) / (float) wipeMs;
            if (k < 0.50f) drawBrand(c, w, h, 1f);
            final float e = 1f - (1f - k) * (1f - k) * (1f - k);
            final Paint clear = new Paint(Paint.ANTI_ALIAS_FLAG);
            clear.setXfermode(new android.graphics.PorterDuffXfermode(
                    android.graphics.PorterDuff.Mode.CLEAR));
            final float r = maxR * e;
            if (r > 0f) c.drawCircle(cx, cy, r, clear);
            c.restore(); postInvalidateOnAnimation(); return;
        }
        c.restore();
        if (!finishing) {
            finishing = true;
            post(new Runnable() { @Override public void run() {
                try {
                    final android.view.ViewParent p = getParent();
                    if (p instanceof android.view.ViewGroup)
                        ((android.view.ViewGroup) p).removeView(RippleRevealWidget.this);
                } catch (Throwable ignored) {}
            }});
        }
    }
}
