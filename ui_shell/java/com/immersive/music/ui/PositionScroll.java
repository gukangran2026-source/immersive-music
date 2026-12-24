package com.immersive.music.ui;

import android.content.Context;
import android.util.LruCache;
import android.widget.ScrollView;

final class PositionScroll extends ScrollView {
    private static final LruCache<String,Integer> offsets = new LruCache<>(64);
    private String page;
    private boolean pending;
    private boolean layingOut;

    PositionScroll(Context context) { super(context); }

    void showPage(String next) {
        if (next.equals(page)) return;
        page = next;
        pending = true;
        requestLayout();
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        layingOut = true;
        try {
            super.onLayout(changed, left, top, right, bottom);
            if (pending && page != null && getChildCount() != 0 && getHeight() > 0) {
                Integer offset = offsets.get(page);
                scrollTo(0, offset == null ? 0 : offset);
                pending = offset != null && offset > 0 && getChildAt(0).getHeight() <= getHeight();
            }
        } finally { layingOut = false; }
    }

    @Override protected void onScrollChanged(int left, int top, int oldLeft, int oldTop) {
        super.onScrollChanged(left, top, oldLeft, oldTop);
        if (!layingOut && !pending && page != null && isAttachedToWindow()) offsets.put(page, Math.max(0, top));
    }
}
