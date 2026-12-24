// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
package com.immersive.music.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.View;
import android.view.ViewParent;

abstract class CanvasListWidget extends View {
    private final Paint rowBg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rowText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rowTextSelected = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rowSub = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rowSubSelected = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rowSelected = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint divider = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rowSourcePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private String[] items = new String[0];
    private String[] itemSources = new String[0];
    private String[] itemStatuses = new String[0];
    private final Paint rowStatusBg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rowStatusText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final android.graphics.RectF statusTmp = new android.graphics.RectF();
    private boolean loading;
    private final Paint skelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final android.graphics.RectF skelTmp = new android.graphics.RectF();

    void setLoading(boolean on) {
        if (loading == on) return;
        loading = on;
        pressedRow = -1;
        requestLayout();
        invalidate();
    }

    /** 与 items 对齐的音源缩写（空串 = 不画）；FormState 每轮 bind 都会同步。 */
    void setItemSources(String[] sources) {
        itemSources = sources == null ? new String[0] : sources;
        invalidate();
    }

    /** 曲目状态：VIP / 付费 / 无版权（空串 = 不画）。 */
    void setItemStatuses(String[] statuses) {
        itemStatuses = statuses == null ? new String[0] : statuses;
        invalidate();
    }

    private int statusColor(String st) {
        if ("无版权".equals(st)) return LegacyLayout.C_ERROR;
        if ("付费".equals(st)) return LegacyLayout.C_WARM;
        return LegacyLayout.C_ACCENT;
    }

    CanvasListWidget(Context ctx) {
        super(ctx);
        rowBg.setColor(Color.TRANSPARENT);
        rowText.setColor(LegacyLayout.C_TEXT);
        // 夜航电台：曲目行两行（标题 / 艺术家 · 专辑），正文 13sp，副行 10.5sp。
        rowText.setTextSize(Tokens.sp(ctx, 13f));
        rowText.clearShadowLayer();
        rowSub.setTextSize(Tokens.sp(ctx, 10.5f));
        rowSub.setColor(LegacyLayout.C_TEXT_DIM);
        rowSub.clearShadowLayer();
        rowSubSelected.set(rowSub);
        rowTextSelected.set(rowText);
        rowTextSelected.setColor(LegacyLayout.C_ACCENT);
        rowTextSelected.clearShadowLayer();
        rowTextSelected.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        // 选中底色：primary 的 12% 状态层。用 ALPHA_PRESS_STATE_LAYER 而不是
        // 写死数值 —— 选中态的强度必须和按压态同一套标度，否则两者叠在一起
        // 会出现"点一下比选中还深"的错觉。
        rowSelected.setColor(LegacyLayout.C_ACCENT);
        rowSelected.setAlpha(Math.round(255 * Tokens.ALPHA_PRESS_STATE_LAYER));
        divider.setColor((LegacyLayout.C_TEXT_MUTED & 0x00FFFFFF) | 0x33000000);
        // 分隔线厚度走令牌（Tokens.DIVIDER_THICKNESS），不写字面量 ——
        // 这条是 t6 设计门禁 E5 抓出来的：原代码写死 1f，换到高密度屏上
        // 分隔线会变成「1px 还是 2px」的不确定状态。
        divider.setStrokeWidth(Tokens.dp(ctx, Tokens.DIVIDER_THICKNESS));
        rowPressed.setColor(LegacyLayout.C_ACCENT);
        rowPressed.setAlpha(Math.round(255 * Tokens.ALPHA_PRESS_STATE_LAYER));
        rowStatusText.setTextSize(Tokens.sp(ctx, 8.5f));
        rowStatusText.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        rowStatusText.setTextAlign(Paint.Align.LEFT);
        pressedInit = true;
    }

    /** 有放不下的行 → 每帧重绘推进跑马灯。 */
    private boolean marqueeActive = false;
    private long marqueeStartMs = android.os.SystemClock.uptimeMillis();

    void setItems(String[] newItems) {
        final String[] arr = newItems == null ? new String[0] : newItems;
        final boolean same = java.util.Arrays.equals(items, arr);
        items = arr;
        if (same) {
            // 内容没变（bind 被反复调用时）：不能重置跑马灯起点，
            // 否则列表变窄后循环滚动每来一次 bind 就被拉回开头（「直接跳回头部」）。
            return;
        }
        marqueeStartMs = android.os.SystemClock.uptimeMillis();
        // 内容变了高度可能变（行数变了）：必须 requestLayout，
        // 只 invalidate 的话 ScrollView 还以为内容高不变，滚不到新增的行。
        requestLayout();
        invalidate();
    }

    /** 当前选中行（-1 = 无）。绘制时高亮，点击时由触摸处理更新。 */
    private int selected = -1;
    /** 手指按住的行（-1 = 无）：按下整行高亮（MD3 状态层 12%）。 */
    private int pressedRow = -1;
    private final Paint rowPressed = new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean pressedInit = false;
    /** 行点击回调（下标；越界不回调）。 */
    private RowTapListener onRowTap;

    /** 行点击监听。用自定义接口而不是 OnClickListener：需要行下标。 */
    interface RowTapListener {
        void onRowTap(int index);
    }

    void setSelected(int index) {
        if (selected == index) {
            return;
        }
        selected = index;
        invalidate();
        // 高亮当前曲时把该行滚进可视区（此前不会自动定位）。
        if (index >= 0) {
            final int rowH = Tokens.dp(getContext(), Tokens.LIST_ROW_HEIGHT);
            final ViewParent p = getParent();
            if (rowH > 0 && p instanceof android.widget.ScrollView) {
                final android.widget.ScrollView sv = (android.widget.ScrollView) p;
                final int rowTop = index * rowH;
                final int rowBottom = rowTop + rowH;
                final int viewH = sv.getHeight();
                if (viewH > 0) {
                    final int sy = sv.getScrollY();
                    if (rowTop < sy) {
                        sv.smoothScrollTo(0, rowTop);
                    } else if (rowBottom > sy + viewH) {
                        sv.smoothScrollTo(0, Math.max(0, rowTop - viewH / 4));
                    }
                }
            }
        }
    }

    void setOnRowTapListener(RowTapListener listener) {
        onRowTap = listener;
        setClickable(listener != null);
    }
    /** 行右侧「＋」：加到下一首播放。 */
    interface RowNextListener {
        void onRowAddNext(int index);
    }
    private RowNextListener onRowNext;
    void setOnRowNextListener(RowNextListener listener) {
        onRowNext = listener;
        invalidate();
    }
    /** 「＋」热区：右移并收窄到 48dp，图标贴近右缘，不再留一大片空白可点区。 */
    private float nextZonePx() {
        return Tokens.dp(getContext(), 48f);
    }

    /** 「＋」专用画笔：比正文大 1.5 倍、主色、居中。 */
    private final Paint rowNextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean rowNextInit;
    /** 行右端「♡ 收藏」：紧挨在「＋」左侧。 */
    interface RowFavListener {
        void onRowFav(int index);
    }
    private RowFavListener onRowFav;
    void setOnRowFavListener(RowFavListener listener) {
        onRowFav = listener;
        invalidate();
    }
    private float favZonePx() {
        return Tokens.dp(getContext(), 48f);
    }
    private final Paint rowFavPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rowFavFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean rowFavInit;
    private boolean[] favStates;
    void setFavStates(boolean[] states) {
        favStates = states;
        invalidate();
    }

    private boolean canFavorite(int index) {
        return onRowFav != null && !isBackRow(items[index]) && (index >= itemSources.length
                || (!"LC".equals(itemSources[index]) && !"DIR".equals(itemSources[index])));
    }

    private static boolean isBackRow(String s) {
        return s != null && s.startsWith("← 返回");
    }

    /**
     * 把触摸的 y 换算成行下标。
     *
     * 注意这里**不再加 scroll**：滚动由外层 {@link android.widget.ScrollView}
     * 负责，本 View 的坐标已经是"内容坐标"——ScrollView 会整体平移本 View，
     * 传进来的 `getY()` 就是相对本 View 顶部的量。再自己加一次 scroll 会
     * 双重计算，滚到中间之后点哪行都错（这正是把滚动交给系统后必须同步删掉的旧逻辑）。
     */
    private int indexAt(float y) {
        final int rowH = Tokens.dp(getContext(), Tokens.LIST_ROW_HEIGHT);
        if (rowH <= 0) {
            return -1;
        }
        final int i = (int) (y / rowH);
        return i >= 0 && i < items.length ? i : -1;
    }

    /**
     * 行点击。
     *
     * **只处理 DOWN 与 UP 且未移动**的情形：滚动由 ScrollView 处理，
     * 它在越过 touchSlop 后会调 `requestDisallowInterceptTouchEvent` 抢走手势，
     * 那种情况下我们收不到 UP，自然也不会误触发点击。
     */
    @Override
    public boolean onTouchEvent(android.view.MotionEvent event) {
        if (onRowTap == null) {
            return super.onTouchEvent(event);
        }
        final int action = event.getActionMasked();
        if (action == android.view.MotionEvent.ACTION_DOWN) {
            pressedRow = indexAt(event.getY());
            if (pressedRow >= 0) {
                // 按下有手感反馈（轻震一下）
                performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
            }
            invalidate();
        } else if (action == android.view.MotionEvent.ACTION_UP) {
            final int i = indexAt(event.getY());
            pressedRow = -1;
            invalidate();
            if (i >= 0) {
                if (onRowNext != null && !isBackRow(items[i])
                        && event.getX() >= getWidth() - nextZonePx()) {
                    onRowNext.onRowAddNext(i);
                } else if (canFavorite(i)
                        && event.getX() >= getWidth() - nextZonePx() - favZonePx()
                        && event.getX() < getWidth() - nextZonePx()) {
                    onRowFav.onRowFav(i);
                } else if (onRowTap != null) {
                    onRowTap.onRowTap(i);
                }
            }
        } else if (action == android.view.MotionEvent.ACTION_CANCEL) {
            pressedRow = -1;
            invalidate();
        }
        // 返回 true 让按压态成立（否则 DOWN 会被父级拿走，UP 也收不到）。
        return true;
    }

    /**
     * 上报**完整内容高度**。
     *
     * ScrollView 只在子 View 比视口高时才可滚动，而默认的
     * `WRAP_CONTENT` 对纯自绘 View 会测量成 0（没有子 View 撑开）。
     * 所以必须自己算：`行数 × 行高`；空态时至少给一行高，
     * 否则"暂无条目"会被测量成 0 高、一个字都看不见。
     */
    /** 单行放不下时用省略号截断（不移动文字）。 */
    private static void drawFittedText(Canvas canvas, String text, float x, float y,
                                       float maxW, Paint paint) {
        if (text == null || text.length() == 0) return;
        if (paint.measureText(text) <= maxW) {
            canvas.drawText(text, x, y, paint);
            return;
        }
        String cut = text;
        while (cut.length() > 1 && paint.measureText(cut + "…") > maxW) {
            cut = cut.substring(0, cut.length() - 1);
        }
        canvas.drawText(cut + "…", x, y, paint);
    }

    private void drawLoading(Canvas canvas, int rowH) {
        final float left = Tokens.dp(getContext(), Tokens.SPACE_LG);
        final long now = android.os.SystemClock.uptimeMillis();
        final float phase = (now % 1200L) / 1200f;
        final float pulse = 0.5f - 0.5f * (float) Math.cos(phase * Math.PI * 2.0);
        skelPaint.setColor(LegacyLayout.C_TEXT_MUTED);
        skelPaint.setAlpha(20 + Math.round(34f * pulse));
        final float right = Math.max(left + Tokens.dp(getContext(), 80f),
                getWidth() - Tokens.dp(getContext(), Tokens.SPACE_LG));
        final int loadingRows = Math.max(4, items.length);
        for (int i = 0; i < loadingRows; i++) {
            final float top = i * rowH;
            final float cy = top + rowH / 2f;
            final float titleH = Tokens.dp(getContext(), 8f);
            final float subH = Tokens.dp(getContext(), 6f);
            final float titleW = Math.min(right - left,
                    (right - left) * 0.58f);
            skelTmp.set(left, cy - titleH - Tokens.dp(getContext(), 3f),
                    left + titleW, cy - Tokens.dp(getContext(), 3f));
            canvas.drawRoundRect(skelTmp, titleH / 2f, titleH / 2f, skelPaint);
            final float subW = Math.min(right - left,
                    (right - left) * 0.36f);
            skelTmp.set(left, cy + Tokens.dp(getContext(), 3f),
                    left + subW, cy + Tokens.dp(getContext(), 3f) + subH);
            canvas.drawRoundRect(skelTmp, subH / 2f, subH / 2f, skelPaint);
            canvas.drawLine(0, top + rowH, getWidth(), top + rowH, divider);
        }
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        final int rowH = Tokens.dp(getContext(), Tokens.LIST_ROW_HEIGHT);
        // 加载态保留原列表高度（至少 4 行），否则 ScrollView 会把滚动位置夹回顶部。
        final int rows = loading ? Math.max(4, items.length) : Math.max(1, items.length);
        final int contentH = rows * rowH;
        final int w = resolveSize(getSuggestedMinimumWidth(), widthSpec);
        setMeasuredDimension(w, resolveSize(contentH, heightSpec));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final int rowH = Tokens.dp(getContext(), Tokens.LIST_ROW_HEIGHT);
        if (rowH <= 0) {
            return;
        }
        if (loading) {
            drawLoading(canvas, rowH);
            postInvalidateOnAnimation();
            return;
        }
        // 全量绘制：视口裁剪由 ScrollView 的 clipChildren 完成，
        // 我们只画自己这块内容（行数通常是个位数到几十，全画没有性能问题）。
        marqueeActive = false;
        final float leftPx = Tokens.dp(getContext(), Tokens.SPACE_LG);
        final float rightZone = ((onRowNext != null) ? nextZonePx() : 0f)
                + ((onRowFav != null) ? favZonePx() : 0f)
                + (((onRowNext == null) && (onRowFav == null))
                        ? Tokens.dp(getContext(), Tokens.SPACE_LG) : 0f);
        final float availW = Math.max(20f, getWidth() - leftPx - rightZone
                - Tokens.dp(getContext(), Tokens.SPACE_SM));
        final float marqueeGap = Tokens.dp(getContext(), 40f);
        final float marqueeSpeed = Tokens.dp(getContext(), 30f);  // 每秒 30dp
        final long nowMs = android.os.SystemClock.uptimeMillis();
        for (int i = 0; i < items.length; i++) {
            final float top = i * rowH;
            canvas.drawRect(0, top, getWidth(), top + rowH, rowBg);
            if (i == selected) {
                // 选中行：用 primary 的低透明度填充，不用纯色块——
                // 纯色块会盖住文字对比度，而列表在深色主题下最容易"糊成一片"。
                canvas.drawRect(0, top, getWidth(), top + rowH, rowSelected);
            }
            if (i == pressedRow) {
                // 按住的行：再叠一层状态层（比选中态稍亮，手指抬起来就消失）
                canvas.drawRect(0, top, getWidth(), top + rowH, rowPressed);
            }
            // 行首音源示意：用该行所属音源图标的主色小圆点（跨源/播放队列混合时逐行不同）。
            final int srcColor = i < itemSources.length
                    ? SourceLogos.primaryForCode(itemSources[i]) : 0;
            if (srcColor != 0) {
                rowSourcePaint.setColor(srcColor);
                canvas.drawCircle(Tokens.dp(getContext(), 5f),
                        top + rowH / 2f, Tokens.dp(getContext(), 2.2f), rowSourcePaint);
            }
            final float singleBaseline = top + rowH / 2f + rowText.getTextSize() / 3f;
            final Paint tp = (i == selected) ? rowTextSelected : rowText;
            final Paint sp = (i == selected) ? rowSubSelected : rowSub;
            final String raw = items[i] == null ? "" : items[i];
            final String label = Lang.t(raw);
            // 旧后端把曲目压成「标题 — 艺术家 · 专辑」；保留可读的副行，不丢信息。
            // 没有分隔符的行（返回行 / 歌单名）仍单行居中。
            String title = label;
            String sub = "";
            if (!isBackRow(raw)) {
                final int sep = label.indexOf(" — ");
                if (sep > 0) {
                    title = label.substring(0, sep);
                    sub = label.substring(sep + 3);
                }
            }
            // 状态徽标：VIP / 付费 / 无版权。占用行首一小段，标题相应右移。
            float rowLeft = leftPx;
            float rowAvail = availW;
            final String rawStatus = i < itemStatuses.length && itemStatuses[i] != null
                    ? itemStatuses[i] : "";
            if (!rawStatus.isEmpty() && !isBackRow(raw)) {
                final String st = Lang.t(rawStatus);
                final int sc = statusColor(rawStatus);
                rowStatusText.setTextSize(Tokens.sp(getContext(), 8.5f));
                final float tw = rowStatusText.measureText(st);
                final float bw = tw + Tokens.dp(getContext(), 12f);
                final float bh = Tokens.dp(getContext(), 17f);
                final float bx = leftPx;
                final float by = top + rowH / 2f;
                rowStatusBg.setColor(sc);
                rowStatusBg.setAlpha(Math.round(255 * 0.16f));
                statusTmp.set(bx, by - bh / 2f, bx + bw, by + bh / 2f);
                canvas.drawRoundRect(statusTmp, bh / 2f, bh / 2f, rowStatusBg);
                rowStatusText.setColor(sc);
                final Paint.FontMetrics sfm = rowStatusText.getFontMetrics();
                canvas.drawText(st, bx + (bw - tw) / 2f,
                        by - (sfm.ascent + sfm.descent) / 2f, rowStatusText);
                rowLeft += bw + Tokens.dp(getContext(), 6f);
                rowAvail = Math.max(20f, rowAvail - (bw + Tokens.dp(getContext(), 6f)));
            }
            // 文字只在行内自己的宽度里画；不放跑马灯（持续运动抢注意力）。
            canvas.save();
            canvas.clipRect(rowLeft, top, rowLeft + rowAvail, top + rowH);
            if (sub.length() > 0) {
                final float tBase = top + rowH * 0.36f + tp.getTextSize() * 0.36f;
                final float sBase = top + rowH * 0.70f + sp.getTextSize() * 0.36f;
                drawFittedText(canvas, title, rowLeft, tBase, rowAvail, tp);
                drawFittedText(canvas, sub, rowLeft, sBase, rowAvail, sp);
            } else {
                drawFittedText(canvas, title, rowLeft, singleBaseline, rowAvail, tp);
            }
            canvas.restore();
            if (onRowNext != null && !isBackRow(items[i])) {
                // 「＋ 加至队列」：直接用用户图标集的 plus，不再用「＋」文本字形。
                final float zone = nextZonePx();
                final float cx = getWidth() - zone / 2f;
                LegacyLayout.drawIconOn(canvas, "plus", cx, top + rowH / 2f,
                        rowText.getTextSize() * 1.15f, LegacyLayout.C_ACCENT);
            }
            if (canFavorite(i)) {
                final boolean favOn = favStates != null && i < favStates.length && favStates[i];
                final float hx = getWidth() - nextZonePx() - favZonePx() / 2f;
                final float hy = top + rowH / 2f;
                // 与播放器爱心统一：用户图标集 heart / heart-filled。
                LegacyLayout.drawIconOn(canvas, favOn ? "heart-filled" : "heart",
                        hx, hy, rowText.getTextSize() * 1.15f, LegacyLayout.C_ACCENT);
            }
            canvas.drawLine(0, top + rowH, getWidth(), top + rowH, divider);
        }
        if (items.length == 0) {
            // 空态也要有东西：否则用户会以为列表没加载出来。
            canvas.drawText(Lang.t("暂无条目"), Tokens.dp(getContext(), Tokens.SPACE_LG),
                    rowH / 2f + rowText.getTextSize() / 3f, rowText);
        }
        if (marqueeActive) {
            // 有行在滚动：让下一帧继续画（约 60fps）。
            postInvalidateOnAnimation();
        }
    }
}
