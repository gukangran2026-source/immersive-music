// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
package com.immersive.music.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

abstract class ScrollThumbWidget extends View {
    private final android.widget.ScrollView target;
    private final Paint th = new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean dragging;
    private boolean active;
    private float grabDy;

    ScrollThumbWidget(Context ctx, android.widget.ScrollView sv) {
        super(ctx);
        target = sv;
        th.setColor(LegacyLayout.C_ACCENT);
        setClickable(true);
        sv.getViewTreeObserver().addOnScrollChangedListener(
                new android.view.ViewTreeObserver.OnScrollChangedListener() {
                    @Override
                    public void onScrollChanged() {
                        invalidate();
                    }
                });
    }

    private int contentH() {
        return target.getChildCount() > 0 ? target.getChildAt(0).getHeight() : 0;
    }

    private boolean scrollable() {
        return contentH() > target.getHeight() + 1 && target.getHeight() > 0;
    }

    private float thumbLen() {
        final int vh = target.getHeight();
        final int ch = contentH();
        return Math.max(vh * 0.12f, vh * (float) vh / Math.max(1, ch));
    }

    private float thumbTop() {
        final int ch = contentH();
        final int vh = target.getHeight();
        final int range = Math.max(1, ch - vh);
        final float track = Math.max(1f, vh - thumbLen());
        return track * (target.getScrollY() / (float) range);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (!scrollable()) {
            return;
        }
        final float w = getWidth();
        final float h = getHeight();
        final float tw = active ? Tokens.dp(getContext(), 6f) : Tokens.dp(getContext(), 3f);
        final float top = thumbTop();
        final float len = thumbLen();
        th.setAlpha(active ? 235 : 120);
        final android.graphics.RectF rr =
                new android.graphics.RectF(w - tw - Tokens.dp(getContext(), 3f), top, w - Tokens.dp(getContext(), 3f), top + len);
        canvas.drawRoundRect(rr, tw / 2f, tw / 2f, th);
    }

    @Override
    public boolean onTouchEvent(android.view.MotionEvent ev) {
        if (!scrollable()) {
            return false;
        }
        final float x = ev.getX();
        final float y = ev.getY();
        final float w = getWidth();
        final float edge = Tokens.dp(getContext(), 16f);
        switch (ev.getActionMasked()) {
            case android.view.MotionEvent.ACTION_DOWN:
                if (x < w - edge) {
                    return false;
                }
                dragging = true;
                active = true;
                if (y >= thumbTop() && y <= thumbTop() + thumbLen()) {
                    grabDy = y - thumbTop();
                } else {
                    grabDy = thumbLen() / 2f;
                    dragTo(y - grabDy);
                }
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                invalidate();
                return true;
            case android.view.MotionEvent.ACTION_UP:
            case android.view.MotionEvent.ACTION_CANCEL:
                if (!dragging) {
                    return false;
                }
                dragging = false;
                active = false;
                invalidate();
                return true;
            case android.view.MotionEvent.ACTION_MOVE:
                if (!dragging) {
                    return false;
                }
                dragTo(y - grabDy);
                return true;
            default:
                return false;
        }
    }

    private void dragTo(float y) {
        final int vh = target.getHeight();
        final float span = Math.max(1f, vh - thumbLen());
        final float p = Math.max(0f, Math.min(1f, y / span));
        target.scrollTo(0, Math.round(p * Math.max(0, contentH() - vh)));
        invalidate();
    }
}
