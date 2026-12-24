// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
package com.immersive.music.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import android.view.ViewParent;

abstract class FloatingLyricViewWidget extends View {
    private final UiState state;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint measure = new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean enabled;
    private float fontSizeSp = 26f;
    private android.graphics.Typeface typeface = android.graphics.Typeface.DEFAULT_BOLD;
    private float xFrac = 0.5f, yFrac = 0.14f;
    private String shown = "", previous = "";
    private long shownAt = 0L, previousAt = 0L;
    private int lastVersion = -1;
    private float hitL, hitR, hitT, hitB;
    private boolean hasHit;
    private boolean dragging;
    private float downX, downY, startXFrac, startYFrac;
    private Runnable onPositionChanged;

    FloatingLyricViewWidget(Context ctx, UiState st) {
        super(ctx);
        state = st;
        fill.setTextAlign(Paint.Align.LEFT);
        fill.setColor(0xFFFFFFFF);
        fill.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        edge.setTextAlign(Paint.Align.LEFT);
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeJoin(Paint.Join.ROUND);
        edge.setColor(0xFF000000);
        edge.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        measure.setTextAlign(Paint.Align.LEFT);
        measure.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        setClickable(false);
        setFocusable(false);
    }

    void setFontSizeSp(float sp) {
        fontSizeSp = Math.max(12f, Math.min(56f, sp));
        invalidate();
    }

    void setTypeface(android.graphics.Typeface tf) {
        typeface = tf == null ? android.graphics.Typeface.DEFAULT_BOLD : tf;
        fill.setTypeface(typeface);
        edge.setTypeface(typeface);
        measure.setTypeface(typeface);
        invalidate();
    }

    void setLyricEnabled(boolean on) {
        enabled = on;
        setVisibility(on ? View.VISIBLE : View.GONE);
        if (!on) {
            shown = "";
            previous = "";
            hasHit = false;
            dragging = false;
        }
        invalidate();
    }

    boolean isEnabledNow() { return enabled; }

    void setPosition(float x, float y) {
        xFrac = clampFrac(x);
        yFrac = clampFrac(y);
        invalidate();
    }

    float xFraction() { return xFrac; }
    float yFraction() { return yFrac; }
    void setOnPositionChanged(Runnable r) { onPositionChanged = r; }
    private static float clampFrac(float v) {
        return Math.max(0.06f, Math.min(0.94f, v));
    }

    private String currentLine() {
        if (!enabled || state == null) return "";
        final int n = state.lyricTexts.length;
        if (n <= 0) return "";
        int idx = state.activeLyricAt(state.positionMs);
        if (idx < 0) idx = 0;
        if (idx >= n) idx = n - 1;
        final String t = state.lyricTexts[idx];
        return t == null ? "" : t;
    }

    private static float smooth(float t) {
        t = Math.max(0f, Math.min(1f, t));
        return t * t * (3f - 2f * t);
    }

    private float fitSize(String txt, float basePx, float maxW) {
        if (txt == null || txt.isEmpty()) return basePx;
        measure.setTextSize(basePx);
        final float w = measure.measureText(txt);
        return w > maxW && w > 1f ? basePx * maxW / w : basePx;
    }

    private float baselineFor(float textSize, float cy) {
        fill.setTextSize(textSize);
        final Paint.FontMetrics fm = fill.getFontMetrics();
        return cy - (fm.ascent + fm.descent) * 0.5f;
    }

    private void drawOutlined(Canvas c, String txt, float x, float baseline, int alpha) {
        if (txt == null || txt.isEmpty() || alpha <= 0) return;
        edge.setStrokeWidth(Math.max(Tokens.dp(getContext(), 1.2f),
                fill.getTextSize() * 0.075f));
        fill.setAlpha(Math.max(0, Math.min(255, alpha)));
        edge.setAlpha(Math.max(0, Math.min(255, (int) (alpha * 0.78f))));
        c.drawText(txt, x, baseline, edge);
        c.drawText(txt, x, baseline, fill);
    }

    private void drawExplosion(Canvas c, String txt, float basePx, float maxW,
                               float cx, float cy, long age) {
        final float e = Math.max(0f, Math.min(1f, age / 620f));
        final float die = e * e;
        final float size = fitSize(txt, basePx, maxW);
        final float scale = 1f - 0.85f * die;
        final int alpha = Math.round((1f - e) * 255f);
        measure.setTextSize(size);
        final float total = measure.measureText(txt);
        float pen = cx - total * 0.5f;
        final float base = baselineFor(size, cy);
        int i = 0;
        int seq = 0;
        while (i < txt.length()) {
            int cp = txt.codePointAt(i);
            int n = Character.charCount(cp);
            String one = txt.substring(i, i + n);
            float cw = measure.measureText(one);
            int h = (seq + 1) * 0x9E3779B9;
            h ^= h >>> 15; h *= 0x85EBCA6B; h ^= h >>> 13;
            float hx = ((h & 0xFF) / 255f - 0.5f) * 2f;
            float hy = (((h >>> 8) & 0xFF) / 255f - 0.5f) * 2f;
            float dx = hx * size * 1.6f * die;
            float dy = hy * size * 1.6f * die;
            fill.setTextSize(size * scale);
            edge.setTextSize(size * scale);
            drawOutlined(c, one, pen + dx, base + dy, alpha);
            pen += cw;
            i += n;
            seq++;
        }
    }

    private void drawCurrent(Canvas c, String txt, float size, float cx, float cy,
                             int alpha) {
        fill.setTextSize(size);
        edge.setTextSize(size);
        final Paint.FontMetrics fm = fill.getFontMetrics();
        final float tw = fill.measureText(txt);
        final float baseline = cy - (fm.ascent + fm.descent) * 0.5f;
        drawOutlined(c, txt, cx - tw * 0.5f, baseline, alpha);
    }

    @Override
    protected void onDraw(Canvas c) {
        if (!enabled || getWidth() <= 0 || getHeight() <= 0) return;
        final String line = currentLine();
        final long now = android.os.SystemClock.uptimeMillis();
        if (line.isEmpty()) {
            shown = "";
            previous = "";
            hasHit = false;
            return;
        }
        if (state.lyricVersion != lastVersion) {
            lastVersion = state.lyricVersion;
            shown = "";
            previous = "";
        }
        if (!line.equals(shown)) {
            if (!shown.isEmpty()) {
                previous = shown;
                previousAt = now;
            }
            shown = line;
            shownAt = now;
        }
        final float maxW = getWidth() * 0.90f;
        final float basePx = Tokens.sp(getContext(), fontSizeSp);
        final float cx = xFrac * getWidth();
        final float cy = yFrac * getHeight();
        boolean animating = false;
        if (!previous.isEmpty()) {
            final long age = now - previousAt;
            if (age >= 0 && age < 620L) {
                drawExplosion(c, previous, basePx, maxW, cx, cy, age);
                animating = true;
            } else {
                previous = "";
            }
        }
        final long age = Math.max(0L, now - shownAt);
        final float appear = age < 420L ? smooth(age / 420f) : 1f;
        final float pulse = state.playing
                ? 0.94f + 0.06f * (float) Math.sin((now % 4200L) / 4200.0 * Math.PI * 2.0)
                : 1f;
        final float alpha = appear * pulse;
        final float scale = 0.95f + 0.05f * appear;
        final float size = fitSize(line, basePx, maxW) * scale;
        drawCurrent(c, line, size, cx, cy, Math.round(alpha * 255f));
        // 命中区按正文基础字号算，拖动/点击时好按。
        final float hitSize = fitSize(line, basePx, maxW);
        measure.setTextSize(hitSize);
        final float hw = measure.measureText(line);
        hitL = cx - hw * 0.5f - Tokens.dp(getContext(), 10f);
        hitR = cx + hw * 0.5f + Tokens.dp(getContext(), 10f);
        hitT = cy - hitSize * 0.60f - Tokens.dp(getContext(), 10f);
        hitB = cy + hitSize * 0.60f + Tokens.dp(getContext(), 10f);
        hasHit = true;
        if (state.playing || animating || appear < 1f) {
            postInvalidateOnAnimation();
        }
    }

    @Override
    public boolean onTouchEvent(android.view.MotionEvent ev) {
        if (!enabled || !hasHit) return false;
        final float x = ev.getX(), y = ev.getY();
        switch (ev.getActionMasked()) {
            case android.view.MotionEvent.ACTION_DOWN:
                if (x < hitL || x > hitR || y < hitT || y > hitB) return false;
                dragging = true;
                downX = x;
                downY = y;
                startXFrac = xFrac;
                startYFrac = yFrac;
                final android.view.ViewParent p = getParent();
                if (p != null) p.requestDisallowInterceptTouchEvent(true);
                return true;
            case android.view.MotionEvent.ACTION_MOVE:
                if (!dragging) return false;
                xFrac = clampFrac(startXFrac + (x - downX) / Math.max(1f, getWidth()));
                yFrac = clampFrac(startYFrac + (y - downY) / Math.max(1f, getHeight()));
                invalidate();
                return true;
            case android.view.MotionEvent.ACTION_UP:
            case android.view.MotionEvent.ACTION_CANCEL:
                if (!dragging) return false;
                dragging = false;
                if (onPositionChanged != null) onPositionChanged.run();
                return true;
            default:
                return false;
        }
    }
}
