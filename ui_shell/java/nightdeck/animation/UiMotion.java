// SPDX-License-Identifier: GPL-3.0-or-later
package nightdeck.animation;

import android.animation.ValueAnimator;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import nightdeck.navigation.Pages.Style;

/** One instance per overlay. View properties are owned for the duration of a transition. */
public final class UiMotion {
    private boolean closing;
    public static void press(View target) {
        target.setOnTouchListener((v, event) -> {
            int a = event.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_CANCEL || a == MotionEvent.ACTION_UP) {
                boolean down = a == MotionEvent.ACTION_DOWN;
                float scale = down ? .94f : 1f;
                v.animate().cancel();
                v.animate().scaleX(scale).scaleY(scale).setDuration(down ? 110 : 160).start();
            }
            return false;
        });
    }
    public static void content(View view, boolean forward) {
        view.animate().cancel();
        if (!ValueAnimator.areAnimatorsEnabled()) {
            view.setAlpha(1); view.setTranslationX(0); return;
        }
        view.setAlpha(0);
        view.setTranslationX(Math.round((forward ? 16 : -16) * view.getResources().getDisplayMetrics().density));
        view.animate().alpha(1).translationX(0).setDuration(190)
                .setInterpolator(new DecelerateInterpolator(1.5f)).start();
    }
    public void enter(View overlay, View card, int width, Style style) {
        if (!ValueAnimator.areAnimatorsEnabled()) return;
        boolean expand = style == Style.EXPAND;
        overlay.setAlpha(0); card.setTranslationX(width);
        if (expand) { card.setPivotX(width); card.setScaleX(.92f); }
        overlay.post(() -> {
            if (closing || !overlay.isAttachedToWindow()) return;
            DecelerateInterpolator curve = new DecelerateInterpolator(expand ? 1.5f : 1.6f);
            overlay.animate().alpha(1).setDuration(expand ? 170 : 180).setInterpolator(curve).start();
            card.animate().translationX(0).scaleX(1).setDuration(expand ? 240 : 220).setInterpolator(curve).start();
        });
    }
    public void exit(View overlay, View card, Style style, Runnable close) {
        if (closing) return;
        closing = true;
        overlay.animate().cancel(); card.animate().cancel();
        if (!ValueAnimator.areAnimatorsEnabled()) { close.run(); return; }
        boolean expand = style == Style.EXPAND;
        int width = card.getWidth() > 0 ? card.getWidth() : card.getLayoutParams().width;
        int ms = expand ? 200 : 150;
        DecelerateInterpolator curve = new DecelerateInterpolator(expand ? 1.5f : 1.6f);
        if (expand) card.setPivotX(width);
        card.animate().translationX(width).scaleX(expand ? .92f : 1f).setDuration(ms).setInterpolator(curve).start();
        overlay.animate().alpha(0).setDuration(ms).setInterpolator(curve).withEndAction(() -> {
            if (overlay.isAttachedToWindow()) close.run();
        }).start();
    }
}
