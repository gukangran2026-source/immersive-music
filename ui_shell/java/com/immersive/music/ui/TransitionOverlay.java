package com.immersive.music.ui;

import android.graphics.Bitmap;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageView;

/** Reusable snapshot transition host. Owns overlay identity and bitmap cleanup. */
final class TransitionOverlay {
    private final Channel list = new Channel(1.5f);
    private final Channel color = new Channel(1.4f);

    void clearList() { list.clear(); }
    void clearColor() { color.clear(); }
    View colorView() { return color.view; }
    boolean hasList() { return list.view != null; }
    boolean hasColor() { return color.view != null; }

    void fadeList(ViewGroup host, android.content.Context themedContext, Bitmap bitmap, int x, int y,
                  int width, int height, long duration, Runnable onEnd) {
        list.fade(host, themedContext, bitmap, x, y, width, height, duration, onEnd);
    }

    void fadeColor(ViewGroup host, android.content.Context contextView, Bitmap bitmap, long duration,
                   Runnable onEnd) {
        color.fade(host, contextView, bitmap, 0, 0, -1, -1, duration, onEnd);
    }

    private static final class Channel {
        private final float decel;
        private ImageView view;
        private Bitmap bitmap;
        Channel(float decel) { this.decel = decel; }

        void clear() {
            final ImageView v = view;
            final Bitmap b = bitmap;
            view = null;
            bitmap = null;
            if (v != null) {
                try { v.animate().cancel(); } catch (Throwable ignored) {}
                try {
                    final ViewGroup p = v.getParent() instanceof ViewGroup
                            ? (ViewGroup) v.getParent() : null;
                    if (p != null) p.removeView(v);
                } catch (Throwable ignored) {}
                try { v.setImageBitmap(null); } catch (Throwable ignored) {}
            }
            if (b != null && !b.isRecycled()) {
                try { b.recycle(); } catch (Throwable ignored) {}
            }
        }

        void fade(ViewGroup host, android.content.Context contextView, Bitmap old, int x, int y,
                  int width, int height, long duration, final Runnable onEnd) {
            if (old == null) return;
            if (host == null || contextView == null) {
                if (!old.isRecycled()) old.recycle();
                return;
            }
            clear();
            try {
                final ImageView iv = new ImageView(contextView);
                iv.setImageBitmap(old);
                iv.setScaleType(ImageView.ScaleType.FIT_XY);
                iv.setClickable(false);
                iv.setFocusable(false);
                final ViewGroup.LayoutParams lp;
                if (width > 0 && height > 0) {
                    final android.widget.FrameLayout.LayoutParams flp =
                            new android.widget.FrameLayout.LayoutParams(width, height);
                    flp.leftMargin = x;
                    flp.topMargin = y;
                    flp.gravity = android.view.Gravity.TOP | android.view.Gravity.START;
                    lp = flp;
                } else {
                    lp = new android.widget.FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT);
                }
                host.addView(iv, lp);
                view = iv;
                bitmap = old;
                iv.animate().alpha(0f).setDuration(duration)
                        .setInterpolator(new DecelerateInterpolator(decel))
                        .withEndAction(new Runnable() {
                            @Override public void run() {
                                if (view == iv) {
                                    clear();
                                    if (onEnd != null) onEnd.run();
                                }
                            }
                        }).start();
            } catch (Throwable t) {
                clear();
                if (!old.isRecycled()) old.recycle();
                if (onEnd != null) onEnd.run();
            }
        }
    }
}
