// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
package com.immersive.music.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import android.view.ViewParent;

abstract class LyricViewWidget extends View {
    private final UiState state;
    private final Paint dimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint actPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hiPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint roPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint timePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint selPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint selBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconFgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float rowH = 46f;
    private float scroll = 0f;
    private float target = 0f;
    private float animFrom = 0f;
    private long animStart = 0L;
    private boolean animating = false;
    private boolean dragging = false;
    private float lastTouchY = 0f;
    private long returnAt = 0L;
    private int lastActive = -1;
    private int lastVersion = -1;
    /** 简略歌词（机台内）显示低对比时间戳；整页歌词不显示，避免挤占。 */
    private boolean showStamps = false;
    /** 歌词页：拖动选行 + 右侧播放图标，点图标跳到该行开头并播放。 */
    private boolean seekMode = false;
    private int selectedLine = -1;
    private boolean iconTouch = false;
    private float iconX = 0f, iconY = 0f;
    private final android.widget.Scroller scroller;
    private android.view.VelocityTracker vt;
    private boolean flinging = false;
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            invalidate();
        }
    };
    LyricViewWidget(Context ctx, UiState st) {
        super(ctx);
        state = st;
        setClickable(true);
        dimPaint.setTextAlign(Paint.Align.LEFT);
        rowH = Tokens.dp(ctx, 28f);
        dimPaint.setTextSize(Tokens.sp(ctx, 13f));
        dimPaint.setColor(LegacyLayout.C_TEXT_DIM);
        dimPaint.clearShadowLayer();
        actPaint.setTextAlign(Paint.Align.LEFT);
        actPaint.setTextSize(Tokens.sp(ctx, 15f));
        actPaint.setFakeBoldText(true);
        actPaint.setColor(LegacyLayout.C_TEXT);
        actPaint.clearShadowLayer();
        hiPaint.setTextAlign(Paint.Align.LEFT);
        hiPaint.setTextSize(Tokens.sp(ctx, 15f));
        hiPaint.setFakeBoldText(true);
        hiPaint.setColor(LegacyLayout.C_ACCENT);
        hiPaint.clearShadowLayer();
        trPaint.setTextAlign(Paint.Align.LEFT);
        trPaint.setTextSize(Tokens.sp(ctx, 10.5f));
        trPaint.setColor(LegacyLayout.C_TEXT_DIM);
        trPaint.clearShadowLayer();
        roPaint.setTextAlign(Paint.Align.LEFT);
        roPaint.setTextSize(Tokens.sp(ctx, 9.5f));
        roPaint.setColor(LegacyLayout.C_TEXT_MUTED);
        roPaint.clearShadowLayer();
        timePaint.setTextAlign(Paint.Align.LEFT);
        timePaint.setTextSize(Tokens.sp(ctx, 10.5f));
        timePaint.setColor((LegacyLayout.C_TEXT_MUTED & 0x00FFFFFF) | 0x8C000000);
        timePaint.clearShadowLayer();
        selPaint.setTextAlign(Paint.Align.LEFT);
        selPaint.setTextSize(Tokens.sp(ctx, 15f));
        selPaint.setFakeBoldText(true);
        selPaint.setColor(LegacyLayout.C_ACCENT);
        selPaint.clearShadowLayer();
        selBgPaint.setStyle(Paint.Style.FILL);
        selBgPaint.setColor(LegacyLayout.C_ACCENT);
        selBgPaint.setAlpha(40);
        iconBgPaint.setStyle(Paint.Style.FILL);
        iconBgPaint.setColor(LegacyLayout.C_ACCENT);
        iconFgPaint.setStyle(Paint.Style.FILL);
        iconFgPaint.setColor(LegacyLayout.C_ACCENT_INK);
        scroller = new android.widget.Scroller(ctx);
    }
    private float desiredRowHeight() {
        // 按实际开启且存在的副行数加高：0 行 28、1 行 43、2 行 58；
        // 关闭翻译/罗马音或平台没有数据时不会留下 60dp 的空行。
        return Tokens.dp(getContext(), 28f + 15f * state.shownExtraCount());
    }

    void onStateChanged() {
        final float desired = desiredRowHeight();
        if (Math.abs(rowH - desired) > 0.5f) {
            rowH = desired;
            lastVersion = -1;
        }
        // 不在这里把 scroll 归零：重建/刷新后的第一帧由 onDraw 按 lyricVersion
        // 直接对齐到当前行（否则每次刷新都会从第一行快速下翻到当前行）。
        invalidate();
    }
    void setShowStamps(boolean v) {
        if (showStamps != v) {
            showStamps = v;
            invalidate();
        }
    }
    void setSeekMode(boolean v) {
        if (seekMode != v) {
            seekMode = v;
            selectedLine = -1;
            iconTouch = false;
            invalidate();
        }
    }
    private static String formatStamp(long ms) {
        final long sec = Math.max(0L, ms) / 1000L;
        final long m = sec / 60L;
        final long s = sec % 60L;
        return m + ":" + (s < 10L ? "0" : "") + s;
    }
    private float centerTarget(int active, int n) {
        final float mid = Math.max(0f, (getHeight() - rowH) / 2f);
        float t = active * rowH - mid;
        if (seekMode) {
            // 歌词页要让首行/末行也能拖到中心，选中态才准确。
            return t;
        }
        final float max = Math.max(0f, n * rowH - getHeight() + rowH * 0.4f);
        if (t < 0f) {
            t = 0f;
        }
        if (t > max) {
            t = max;
        }
        return t;
    }
    private void clampScroll() {
        final int n = state.lyricTexts.length;
        if (seekMode) {
            final float mid = Math.max(0f, (getHeight() - rowH) / 2f);
            final float min = -mid;
            final float max = Math.max(min, (n - 1) * rowH - mid);
            if (scroll < min) scroll = min;
            if (scroll > max) scroll = max;
            return;
        }
        final float max = Math.max(0f, n * rowH - getHeight());
        if (scroll < 0f) {
            scroll = 0f;
        }
        if (scroll > max) {
            scroll = max;
        }
    }
    private int lineAtCenter() {
        final int n = state.lyricTexts.length;
        if (n <= 0) return -1;
        final float mid = Math.max(0f, (getHeight() - rowH) / 2f);
        int idx = Math.round((scroll + mid) / rowH);
        if (idx < 0) idx = 0;
        if (idx >= n) idx = n - 1;
        return idx;
    }
    private boolean hitSeekIcon(float x, float y) {
        if (!seekMode || state.untimedLyrics || selectedLine < 0) return false;
        final float hit = Tokens.dp(getContext(), 24f);
        final float dx = x - iconX, dy = y - iconY;
        return dx * dx + dy * dy <= hit * hit;
    }
    private void seekSelected() {
        if (state.untimedLyrics || selectedLine < 0 || selectedLine >= state.lyricTexts.length) return;
        final long ms = selectedLine < state.lyricTimes.length
                ? Math.max(0L, state.lyricTimes[selectedLine]) : 0L;
        selectedLine = -1;
        iconTouch = false;
        lastActive = -1;
        animating = false;
        returnAt = 0L;
        invalidate();
        UiShell.seekToLyricMs(ms);
    }
    private int scrollMinY() {
        if (state.lyricTexts.length <= 0) return 0;
        if (!seekMode) return 0;
        return -Math.round(Math.max(0f, (getHeight() - rowH) / 2f));
    }
    private int scrollMaxY() {
        final int n = state.lyricTexts.length;
        if (n <= 0) return 0;
        if (!seekMode) return Math.round(Math.max(0f, n * rowH - getHeight()));
        final float mid = Math.max(0f, (getHeight() - rowH) / 2f);
        return Math.round(Math.max(-mid, (n - 1) * rowH - mid));
    }
    private void recycleVt() {
        if (vt != null) {
            try { vt.recycle(); } catch (Throwable ignored) {}
            vt = null;
        }
    }
    private void stopFling() {
        if (flinging) {
            flinging = false;
            try { scroller.forceFinished(true); } catch (Throwable ignored) {}
        }
    }
    private void startAnim(long now) {
        animFrom = scroll;
        animStart = now;
        animating = true;
    }
    @Override
    public boolean onTouchEvent(android.view.MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case android.view.MotionEvent.ACTION_DOWN:
                if (hitSeekIcon(ev.getX(), ev.getY())) {
                    stopFling();
                    iconTouch = true;
                    return true;
                }
                iconTouch = false;
                stopFling();
                dragging = true;
                animating = false;
                lastTouchY = ev.getY();
                if (vt == null) vt = android.view.VelocityTracker.obtain();
                else vt.clear();
                vt.addMovement(ev);
                final android.view.ViewParent p = getParent();
                if (p != null) {
                    p.requestDisallowInterceptTouchEvent(true);
                }
                return true;
            case android.view.MotionEvent.ACTION_MOVE:
                if (iconTouch) return true;
                if (dragging) {
                    if (vt != null) vt.addMovement(ev);
                    final float dy = ev.getY() - lastTouchY;
                    lastTouchY = ev.getY();
                    scroll -= dy;
                    clampScroll();
                    if (seekMode) {
                        final int nl = lineAtCenter();
                        if (nl != selectedLine) {
                            selectedLine = nl;
                        }
                    }
                    returnAt = android.os.SystemClock.uptimeMillis() + 900L;
                    invalidate();
                }
                return true;
            case android.view.MotionEvent.ACTION_UP:
            case android.view.MotionEvent.ACTION_CANCEL:
                if (iconTouch) {
                    if (ev.getActionMasked() == android.view.MotionEvent.ACTION_UP) {
                        seekSelected();
                    } else {
                        iconTouch = false;
                        invalidate();
                    }
                    return true;
                }
                if (dragging) {
                    dragging = false;
                    int vy = 0;
                    if (vt != null) {
                        try {
                            vt.addMovement(ev);
                            if (ev.getActionMasked() == android.view.MotionEvent.ACTION_UP) {
                                vt.computeCurrentVelocity(1000);
                                vy = Math.round(vt.getYVelocity());
                            }
                        } catch (Throwable ignored) {}
                        recycleVt();
                    }
                    returnAt = android.os.SystemClock.uptimeMillis() + 700L;
                    final int minY = scrollMinY();
                    final int maxY = scrollMaxY();
                    if (ev.getActionMasked() == android.view.MotionEvent.ACTION_UP
                            && maxY > minY
                            && Math.abs(vy) >= Tokens.dp(getContext(), 90f)) {
                        // 歌词滑动惯性：松手后按手势速度继续滑行，命中边界自然停下。
                        animating = false;
                        flinging = true;
                        scroller.fling(0, Math.round(scroll), 0, -vy, 0, 0, minY, maxY);
                    }
                    postInvalidateOnAnimation();
                }
                return true;
            default:
                return super.onTouchEvent(ev);
        }
    }
    @Override
    protected void onDraw(Canvas canvas) {
        final long now = android.os.SystemClock.uptimeMillis();
        final int n = state.lyricTexts.length;
        if (n == 0) {
            dimPaint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(Lang.t("暂无歌词"), getWidth() / 2f, getHeight() / 2f, dimPaint);
            dimPaint.setTextAlign(Paint.Align.LEFT);
            return;
        }
        final long posMs = state.positionMs;
        int active = state.activeLyricAt(posMs);
        if (active < 0) active = 0;
        if (active >= n) active = n - 1;
        final boolean seekSel = seekMode && selectedLine >= 0;
        boolean flingDriving = false;
        if (state.lyricVersion != lastVersion) {
            // 第一帧 / 新歌词 / 界面重建：直接落在当前行，不做从第一行下翻的入场动画。
            lastVersion = state.lyricVersion;
            lastActive = active;
            selectedLine = -1;
            iconTouch = false;
            stopFling();
            target = centerTarget(active, n);
            scroll = target;
            animating = false;
            dragging = false;
            returnAt = 0L;
        } else {
            if (flinging) {
                if (scroller.computeScrollOffset()) {
                    scroll = scroller.getCurrY();
                    if (seekMode) {
                        final int nl = lineAtCenter();
                        if (nl >= 0) selectedLine = nl;
                    }
                    lastActive = active;
                    animating = false;
                    flingDriving = true;
                } else {
                    flinging = false;
                }
            }
            if (!flingDriving) {
                if (!seekSel && !state.untimedLyrics) {
                    target = centerTarget(active, n);
                    if (active != lastActive) {
                        lastActive = active;
                        if (!dragging && now >= returnAt) {
                            startAnim(now);
                        }
                    }
                    if (animating) {
                        final float p = Math.min(1f, (now - animStart) / 260f);
                        final float e = 1f - (1f - p) * (1f - p);
                        scroll = animFrom + (target - animFrom) * e;
                        if (p >= 1f) {
                            scroll = target;
                            animating = false;
                        }
                    } else if (!dragging && now >= returnAt && Math.abs(scroll - target) > 0.5f) {
                        startAnim(now);
                    }
                } else {
                    // 拖动选行时停止跟随播放行；选中行保持在中心附近，等用户点右侧图标。
                    lastActive = active;
                    animating = false;
                }
            }
        }
        final boolean drawStamps = showStamps && !state.untimedLyrics && !"LC".equals(state.trackSource);
        final float rightReserve = seekMode && !state.untimedLyrics ? Tokens.dp(getContext(), 40f) : 0f;
        final float contentW = Math.max(1f, getWidth() - rightReserve);
        final float stampColumnW = drawStamps
                ? timePaint.measureText("00:00") + Tokens.dp(getContext(), 6f) : 0f;
        final float lyricLeft = drawStamps ? stampColumnW : 0f;
        final float lyricAreaW = Math.max(1f, contentW - lyricLeft);
        final int extraCount = state.shownExtraCount();
        final boolean hasExtras = extraCount > 0;
        final float extraStep = Tokens.dp(getContext(), 15f);
        final int first = Math.max(0, (int) (scroll / rowH) - 1);
        final int last = Math.min(n - 1, (int) ((scroll + getHeight()) / rowH) + 1);
        if (seekMode) {
            // 右侧预留给播放图标，长句只画到图标左边，避免文字压到图标上。
            canvas.save();
            canvas.clipRect(0f, 0f, contentW, getHeight());
        }
        for (int i = first; i <= last; ++i) {
            final float cy = i * rowH - scroll + rowH / 2f;
            final String tr = state.lyricTransOn && i < state.lyricTrans.length
                    ? state.lyricTrans[i] : "";
            final String ro = state.lyricRomaOn && i < state.lyricRoma.length
                    ? state.lyricRoma[i] : "";
            final boolean lineHasTr = tr != null && !tr.isEmpty();
            final boolean lineHasRo = ro != null && !ro.isEmpty();
            final int lineExtras = (lineHasTr ? 1 : 0) + (lineHasRo ? 1 : 0);
            final float origCy = hasExtras ? cy - lineExtras * extraStep / 2f : cy;
            String txt = state.lyricTexts[i];
            if (txt == null) txt = "";
            final boolean selected = !state.untimedLyrics && seekMode && i == selectedLine;
            final boolean activeLine = !state.untimedLyrics && i == active && !selected;
            final Paint lp = selected ? selPaint : (activeLine ? actPaint : dimPaint);
            final long stamp = i < state.lyricTimes.length ? state.lyricTimes[i] : 0L;
            final String ts = drawStamps ? formatStamp(stamp) : "";
            final float lyricW = lp.measureText(txt);
            final float x = lyricLeft + Math.max(0f, (lyricAreaW - lyricW) / 2f);
            if (selected) {
                final float left = Tokens.dp(getContext(), 4f);
                final float right = Math.max(left + 1f, contentW - Tokens.dp(getContext(), 4f));
                canvas.drawRoundRect(new android.graphics.RectF(left, cy - rowH * 0.42f,
                        right, cy + rowH * 0.42f), Tokens.dp(getContext(), 10f),
                        Tokens.dp(getContext(), 10f), selBgPaint);
            }
            // 时间戳固定在歌词区域最左端，歌词正文仍在剩余区域内居中。
            if (drawStamps) {
                canvas.drawText(ts, 0f, cy + lp.getTextSize() * 0.36f, timePaint);
                canvas.save();
                canvas.clipRect(lyricLeft, cy - rowH, contentW, cy + rowH);
            }
            if (selected) {
                canvas.drawText(txt, x, origCy + selPaint.getTextSize() * 0.36f, selPaint);
            } else if (activeLine) {
                drawActiveLine(canvas, txt, origCy, i, posMs, x);
            } else {
                canvas.drawText(txt, x, origCy + dimPaint.getTextSize() * 0.36f, dimPaint);
            }
            if (lineHasTr || lineHasRo) {
                float ey = origCy + extraStep;
                if (lineHasTr) {
                    final float tw = trPaint.measureText(tr);
                    final float tx = lyricLeft + Math.max(0f, (lyricAreaW - tw) / 2f);
                    canvas.drawText(tr, tx,
                            ey + trPaint.getTextSize() * 0.36f, trPaint);
                    ey += extraStep;
                }
                if (lineHasRo) {
                    final float rw = roPaint.measureText(ro);
                    final float rx = lyricLeft + Math.max(0f, (lyricAreaW - rw) / 2f);
                    canvas.drawText(ro, rx,
                            ey + roPaint.getTextSize() * 0.36f, roPaint);
                }
            }
            if (drawStamps) canvas.restore();
        }
        if (seekMode) {
            canvas.restore();
        }
        if (!state.untimedLyrics && seekMode && selectedLine >= 0) {
            // 右侧的动作按钮：跟随选中行（拖动时选中行在中心附近），圆形 accent + 播放三角。
            final float sy = selectedLine * rowH - scroll + rowH / 2f;
            iconX = getWidth() - Tokens.dp(getContext(), 20f);
            iconY = Math.max(Tokens.dp(getContext(), 16f),
                    Math.min(getHeight() - Tokens.dp(getContext(), 16f), sy));
            canvas.drawCircle(iconX, iconY, Tokens.dp(getContext(), 14f), iconBgPaint);
            final android.graphics.Path tri = new android.graphics.Path();
            final float r = Tokens.dp(getContext(), 14f);
            tri.moveTo(iconX - r * 0.26f, iconY - r * 0.42f);
            tri.lineTo(iconX + r * 0.48f, iconY);
            tri.lineTo(iconX - r * 0.26f, iconY + r * 0.42f);
            tri.close();
            canvas.drawPath(tri, iconFgPaint);
        }
        if (state.playing || animating || flinging) {
            postInvalidateOnAnimation();
        } else if (!dragging && now < returnAt && !seekSel) {
            removeCallbacks(tick);
            postDelayed(tick, 80L);
        }
    }
    private void drawActiveLine(Canvas canvas, String txt, float cy, int idx, long posMs, float x) {
        final float baseY = cy + actPaint.getTextSize() * 0.36f;
        final float tw = actPaint.measureText(txt);
        canvas.drawText(txt, x, baseY, actPaint);
        float hiW = 0f;
        final long[] cs = idx < state.lyricCharStarts.length ? state.lyricCharStarts[idx] : null;
        final long[] ce = idx < state.lyricCharEnds.length ? state.lyricCharEnds[idx] : null;
        if (cs != null && ce != null && cs.length > 0) {
            final int chars = Math.min(cs.length, txt.length());
            int k = 0;
            while (k < chars && posMs >= ce[k]) {
                ++k;
            }
            if (k > 0) {
                hiW = actPaint.measureText(txt.substring(0, k));
            }
            if (k < chars && posMs >= cs[k]) {
                final float frac = ce[k] > cs[k]
                        ? (float) (posMs - cs[k]) / (ce[k] - cs[k]) : 1f;
                hiW += actPaint.measureText(txt.substring(k, Math.min(txt.length(), k + 1)))
                        * Math.max(0f, Math.min(1f, frac));
            }
        } else {
            // 没有逐字时间：按「本行 → 下一行」线性推进做卡拉 OK 扫光。
            final long t0 = idx < state.lyricTimes.length ? state.lyricTimes[idx] : 0L;
            long t1 = idx + 1 < state.lyricTimes.length
                    ? state.lyricTimes[idx + 1] : t0 + 4000L;
            if (t1 <= t0) {
                t1 = t0 + 3000L;
            }
            float f = (posMs - t0) / (float) (t1 - t0);
            hiW = tw * Math.max(0f, Math.min(1f, f));
        }
        if (hiW > 0f) {
            canvas.save();
            canvas.clipRect(x, cy - rowH, x + hiW, cy + rowH);
            canvas.drawText(txt, x, baseY, hiPaint);
            canvas.restore();
        }
    }
}
