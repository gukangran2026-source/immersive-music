// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
package com.immersive.music.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import android.view.ViewParent;

abstract class CanvasProgressWidget extends View {
    interface SeekListener {
        void onSeek(int percent, boolean committed);
    }
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean showThumb = true;
    private boolean ticks = false;
    private final android.graphics.RectF tmp = new android.graphics.RectF();
    private boolean indeterminate;
    private int value;
    private float phase;
    private int barHeightPx;
    private SeekListener onSeek;
    private boolean scrubbing;
    private boolean pending;
    private int downValue;
    private float downX;
    private float downY;

    CanvasProgressWidget(Context ctx, boolean indet, int initial) {
        super(ctx);
        indeterminate = indet;
        value = initial;
        track.setColor(LegacyLayout.trackColor());
        bar.setColor(LegacyLayout.C_ACCENT);
        tickPaint.setColor((LegacyLayout.C_TEXT_DIM & 0x00FFFFFF) | 0x66000000);
    }

    void setShowThumb(boolean b) {
        showThumb = b;
        invalidate();
    }

    void setTicks(boolean b) {
        ticks = b;
        invalidate();
    }

    void setIndeterminateCompat(boolean b) {
        indeterminate = b;
        invalidate();
    }

    void setProgressCompat(int v) {
        value = v;
        invalidate();
    }

    void setSeekListener(SeekListener l) {
        onSeek = l;
        setClickable(l != null);
    }

    boolean isScrubbing() {
        return scrubbing;
    }

    private float trackInset() {
        return showThumb ? Tokens.dp(getContext(), 6f) + Tokens.dp(getContext(), 1.5f) : 0f;
    }

    private int percentAt(float x) {
        final int w = getWidth();
        if (w <= 0) return value;
        final float inset = trackInset();
        return Math.round(Math.max(0f, Math.min(1f,
                (x - inset) / Math.max(1f, w - inset * 2f))) * 100f);
    }

    @Override
    public boolean onTouchEvent(android.view.MotionEvent ev) {
        if (onSeek == null) {
            return super.onTouchEvent(ev);
        }
        final int slop = android.view.ViewConfiguration.get(getContext())
                .getScaledTouchSlop();
        switch (ev.getActionMasked()) {
            case android.view.MotionEvent.ACTION_DOWN:
                // 不立刻改值：先看这一手是横向拖条还是竖向翻页。
                pending = true;
                scrubbing = false;
                downValue = value;
                downX = ev.getX();
                downY = ev.getY();
                final android.view.ViewParent p0 = getParent();
                if (p0 != null) {
                    // 允许外层 ScrollView 在竖向越过后接管。
                    p0.requestDisallowInterceptTouchEvent(false);
                }
                return true;
            case android.view.MotionEvent.ACTION_MOVE:
                if (pending) {
                    final float dx = Math.abs(ev.getX() - downX);
                    final float dy = Math.abs(ev.getY() - downY);
                    if (dx > slop || dy > slop) {
                        if (dx > dy * 1.15f) {
                            // 横向拖：真正开始调值，锁住滑动。
                            pending = false;
                            scrubbing = true;
                            final android.view.ViewParent p1 = getParent();
                            if (p1 != null) {
                                p1.requestDisallowInterceptTouchEvent(true);
                            }
                            value = percentAt(ev.getX());
                            invalidate();
                            onSeek.onSeek(value, false);
                        } else {
                            // 竖向翻：不碰滑块，把事件交还给 ScrollView。
                            pending = false;
                            scrubbing = false;
                            final android.view.ViewParent p2 = getParent();
                            if (p2 != null) {
                                p2.requestDisallowInterceptTouchEvent(false);
                            }
                            return false;
                        }
                    }
                }
                if (!scrubbing) {
                    return true;
                }
                value = percentAt(ev.getX());
                invalidate();
                onSeek.onSeek(value, false);
                return true;
            case android.view.MotionEvent.ACTION_UP:
                if (pending) {
                    // 轻点：抬手时才落值，避免一碰就改。
                    pending = false;
                    value = percentAt(ev.getX());
                    invalidate();
                    onSeek.onSeek(value, false);
                    onSeek.onSeek(value, true);
                    return true;
                }
                if (scrubbing) {
                    scrubbing = false;
                    value = percentAt(ev.getX());
                    invalidate();
                    onSeek.onSeek(value, false);
                    onSeek.onSeek(value, true);
                    return true;
                }
                return true;
            case android.view.MotionEvent.ACTION_CANCEL:
                pending = false;
                if (scrubbing) {
                    scrubbing = false;
                    value = downValue;
                    invalidate();
                    onSeek.onSeek(value, false);
                }
                return true;
            default:
                return super.onTouchEvent(ev);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final int fullH = getHeight();
        if (fullH <= 0 || getWidth() <= 0) {
            return;
        }
        // **视觉细、触摸厚**：View 的高度是触摸区（可达 48dp），
        // 但真正画的条只有 barHeightPx 那么厚，并垂直居中。
        // 为什么必须分开：进度条视觉上要细（4dp），但手指要有 48dp 的
        // 可点区才能拖准。直接让 View 只有 4dp 高会导致"拖不动"
        //（2026-12-15 用户反馈"进度条显示失败"，其中一半是点不中）。
        final int barH = Math.max(2, Math.min(barHeightPx > 0 ? barHeightPx : fullH, fullH));
        final int top = (fullH - barH) / 2;
        final int h = barH;
        canvas.save();
        canvas.translate(0f, (float) top);
        final float r = h / 2f;
        final float inset = trackInset();
        final float span = Math.max(1f, getWidth() - inset * 2f);
        // 只用 RectF 版本：`drawRoundRect(l,t,r,b,rx,ry,Paint)` 是 API 21 才有的重载，
        // 编译用 android.jar 是 API 16，必须走 RectF。
        tmp.set(inset, 0f, inset + span, h);
        canvas.drawRoundRect(tmp, r, r, track);
        if (indeterminate) {
            // 匀速移动：位置 = phase（0..W），宽度取 1/3。
            final float w = span / 3f;
            final float x = (getWidth() + w) * phase - w;
            tmp.set(Math.max(inset, x), 0f, Math.min(inset + span, x + w), h);
            canvas.drawRoundRect(tmp, r, r, bar);
        } else {
            final float p = Math.max(0f, Math.min(1f, value / 100f));
            final float fx = inset + span * p;
            tmp.set(inset, 0f, Math.max(inset, fx), h);
            canvas.drawRoundRect(tmp, r, r, bar);
            // 拇指圆点：只有一根细线时看不出「可以拖」，加个圆点做视觉提示。
            if (showThumb) {
                final float tr = Tokens.dp(getContext(), 6f);
                canvas.drawCircle(fx, h / 2f, tr, bar);
            }
        }
        canvas.restore();
        if (ticks) {
            final float tickW = Math.max(1f, Tokens.dp(getContext(), 1f));
            final float ty = top + h + Tokens.dp(getContext(), 3f);
            if (ty + tickW <= getHeight()) {
                for (int i = 1; i <= 3; i++) {
                    final float tx = inset + span * i / 4f;
                    canvas.drawRect(tx - tickW / 2f, ty, tx + tickW / 2f,
                            ty + tickW * 3f, tickPaint);
                }
            }
        }
    }

    /** 设置视觉条厚度（px）。触摸区仍是 View 高度。 */
    void setBarHeightPx(int px) {
        barHeightPx = px;
        invalidate();
    }

    /** 由 UiShell 的 tick 驱动（不自己起动画循环：见上面选择 ProgressBar 的理由）。 */
    void advance(float dtMs) {
        if (!indeterminate) {
            return;
        }
        phase += dtMs / 1200f; // 1.2s 跑完一轮
        if (phase > 1f) {
            phase -= 1f;
        }
        invalidate();
    }
}
