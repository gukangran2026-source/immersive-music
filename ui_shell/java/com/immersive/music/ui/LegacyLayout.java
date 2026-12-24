// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
package com.immersive.music.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.util.HashMap;
import static com.immersive.music.ui.LayoutKit.*;

final class LegacyLayout {
    private LegacyLayout() {}

    // 夜航电台调色板：6.3 起由 MonetPalette 动态派生（非 final，换色后重建取新值）。
    // 初始值 = 默认琥珀种子下的派生结果，static 初始化后由 syncFromMonet() 校准。
    static int C_TEXT = 0xFFF3EAD9;
    static int C_TEXT_DIM = 0xFFB9AC99;
    static int C_TEXT_MUTED = 0xFF8D8170;
    static int C_ACCENT = 0xFFE7B26B;
    static int C_ACCENT_INK = 0xFF1B130A;
    static int C_PANEL = 0xFF191510;
    static int C_CARD = 0xFF1D1812;
    static int C_RAISE = 0xFF221C15;
    static int C_FIELD = 0xFF2A231B;
    static int C_LINE = 0x22F3E8DC;
    static int C_WARM = 0xFFE9C46A;
    static int C_COOL = 0xFF7FC8E8;
    static int C_ERROR = 0xFFFFB4AB;

    /** 把 MonetPalette 当前派生色同步到本类供所有 View 构建/绘制使用。 */
    static void syncFromMonet() {
        C_TEXT = MonetPalette.ink;
        C_TEXT_DIM = MonetPalette.inkDim;
        C_TEXT_MUTED = MonetPalette.inkMuted;
        C_ACCENT = MonetPalette.accent;
        C_ACCENT_INK = MonetPalette.accentInk;
        C_PANEL = MonetPalette.panel;
        C_CARD = MonetPalette.card;
        C_RAISE = MonetPalette.raise;
        C_FIELD = MonetPalette.field;
        C_LINE = MonetPalette.line;
        C_WARM = MonetPalette.warm;
        C_COOL = MonetPalette.cool;
        C_ERROR = MonetPalette.error;
    }

    /** 旧代码兼容字段；新布局不再做 A/B 比例挤压。 */
    static boolean sAltLayout;
    static final float STATION_TOP_DP = 50f;
    static final float STATION_BOTTOM_DP = 10f;

    static final String[] SRC_NAMES = {"酷狗概念版", "酷狗", "网易云", "本地", "QQ 音乐"};
    /** 账号管理只列需要登录的四个音源（本地音乐不参与登录）。 */
    static final int[] ACCOUNT_SOURCES = {0, 1, 2, 4};
    static final int[] SRC_COLORS = {
            0xFF19C37D, 0xFF2E7DFF, 0xFFE53B30, 0xFF8A8F98, 0xFF31C27C
    };
    static int srcIndex(UiState st) {
        if (st == null) return 0;
        return Math.max(0, Math.min(SRC_NAMES.length - 1, st.sourceIndex));
    }

    static String srcName(int idx) {
        return Lang.t(SRC_NAMES[Math.max(0, Math.min(SRC_NAMES.length - 1, idx))]);
    }

    static int srcColor(int idx) {
        return SourceLogos.primary(idx);
    }

    static int trackColor() {
        return mix(C_PANEL, 0xFFFFFFFF, 0.14f);
    }

    static int mix(int a, int b, float t) {
        float u = Math.max(0f, Math.min(1f, t));
        final int a1 = (a >>> 24) & 0xFF, r1 = (a >>> 16) & 0xFF, g1 = (a >>> 8) & 0xFF, b1 = a & 0xFF;
        final int a2 = (b >>> 24) & 0xFF, r2 = (b >>> 16) & 0xFF, g2 = (b >>> 8) & 0xFF, b2 = b & 0xFF;
        return (Math.round(a1 + (a2 - a1) * u) << 24)
                | (Math.round(r1 + (r2 - r1) * u) << 16)
                | (Math.round(g1 + (g2 - g1) * u) << 8)
                | Math.round(b1 + (b2 - b1) * u);
    }

    /** Station 左栏（音乐库卡片）在面板局部坐标下的矩形（px）：供 tab 转场复用。 */
    static int[] libraryRectPx(Context ctx, int panelW, int panelH) {
        final int margin = D(ctx, 16f);
        final int top = D(ctx, STATION_TOP_DP);
        final int bodyH = Math.max(1, panelH - top - D(ctx, STATION_BOTTOM_DP));
        final int contentW = Math.max(1, panelW - D(ctx, 32f));
        final int leftW = Math.min(D(ctx, 300f), Math.round(contentW * 0.42f));
        return new int[]{margin, top, leftW, bodyH, D(ctx, 16f)};
    }

    /**
     * 左栏「内容视口」在面板局部坐标下的矩形（px）：页签下方，页签本身不在内。
     * 页签切换只对这个矩形做快照滑动，四个页签保持原地不动。
     */
    static int[] libraryContentRectPx(Context ctx, int panelW, int panelH) {
        final int[] lr = libraryRectPx(ctx, panelW, panelH);
        final int pad = D(ctx, 10f);
        final int top = lr[1] + pad + D(ctx, 44f) + D(ctx, 6f);
        final int left = lr[0] + pad;
        final int w = Math.max(1, lr[2] - pad * 2);
        final int h = Math.max(1, lr[3] - (top - lr[1]) - pad);
        // 0：视口在卡片内缩进 10dp，方形裁切不会碰到卡片圆角；也避免快照四角
        // 露出下层新内容的一小块。
        return new int[]{left, top, w, h, 0};
    }

    static PanelView build(Context ctx, FormState.Form form, UiState state) {
        return PlayerPanels.build(ctx, form, state);
    }

    // ------------------------------------------------------------------
    // 图标（来自 docs/ui-design/icons → IconPaths 生成的 path 表）
    // ------------------------------------------------------------------

    private static final HashMap<String, IconData> ICON_CACHE = new HashMap<String, IconData>();
    private static final Paint ICON_FILL_PAINT = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint ICON_STROKE_PAINT = new Paint(Paint.ANTI_ALIAS_FLAG);

    static {
        ICON_FILL_PAINT.setStyle(Paint.Style.FILL);
        ICON_STROKE_PAINT.setStyle(Paint.Style.STROKE);
        ICON_STROKE_PAINT.setStrokeCap(Paint.Cap.ROUND);
        ICON_STROKE_PAINT.setStrokeJoin(Paint.Join.ROUND);
    }

    private static final class IconData {
        Path[] paths;
        int[] flags;
        float[] widths;
    }

    private static IconData iconData(String name) {
        IconData d = ICON_CACHE.get(name);
        if (d != null) return d;
        final float[][] raw = IconPaths.get(name);
        if (raw == null) return null;
        d = new IconData();
        d.paths = new Path[raw.length];
        d.flags = new int[raw.length];
        d.widths = new float[raw.length];
        for (int i = 0; i < raw.length; i++) {
            final float[] e = raw[i];
            d.flags[i] = (int) e[0];
            d.widths[i] = e[1];
            final Path p = new Path();
            if (e.length >= 4) {
                p.moveTo(e[2], e[3]);
                for (int k = 4; k + 1 < e.length; k += 2) {
                    p.lineTo(e[k], e[k + 1]);
                }
                if ((d.flags[i] & 4) != 0) p.close();
            }
            d.paths[i] = p;
        }
        ICON_CACHE.put(name, d);
        return d;
    }

    static void drawIconOn(Canvas c, String name, float cx, float cy,
                                   float sizePx, int color) {
        final IconData data = iconData(name);
        if (data == null) return;
        final float scale = sizePx / 24f;
        c.save();
        c.translate(cx - sizePx / 2f, cy - sizePx / 2f);
        c.scale(scale, scale);
        ICON_FILL_PAINT.setColor(color);
        ICON_STROKE_PAINT.setColor(color);
        for (int i = 0; i < data.paths.length; i++) {
            final int f = data.flags[i];
            if ((f & 1) != 0) c.drawPath(data.paths[i], ICON_FILL_PAINT);
            if ((f & 2) != 0) {
                ICON_STROKE_PAINT.setStrokeWidth(data.widths[i]);
                c.drawPath(data.paths[i], ICON_STROKE_PAINT);
            }
        }
        c.restore();
    }

    static final class IconView extends View {
        static final int PLAY = 0, PAUSE = 1, PREV = 2, NEXT = 3, HEART = 4;
        static final int EXPAND = 5, COLLAPSE = 6, CLOSE = 7, QUEUE = 8, RATIO = 9;

        private String icon;
        private int ink;
        private int disc;
        private int iconSizePx;
        private boolean heartSolid;
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint discPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        IconView(Context ctx, int kind, int ink, int disc) {
            this(ctx, kindName(kind), ink, disc, 0);
            setClickable(true);
        }

        IconView(Context ctx, String iconName, int ink, int disc, int iconSizePx) {
            super(ctx);
            this.icon = iconName;
            this.ink = ink;
            this.disc = disc;
            this.iconSizePx = iconSizePx;
            fillPaint.setStyle(Paint.Style.FILL);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeCap(Paint.Cap.ROUND);
            strokePaint.setStrokeJoin(Paint.Join.ROUND);
        }

        private static String kindName(int kind) {
            switch (kind) {
                case PLAY: return "play";
                case PAUSE: return "pause";
                case PREV: return "previous";
                case NEXT: return "next";
                case HEART: return "heart";
                case EXPAND: return "window-fullscreen";
                case COLLAPSE: return "window-minimize";
                case CLOSE: return "close";
                case QUEUE: return "queue";
                default: return "play";
            }
        }

        void setKind(int kind) {
            final String n = kindName(kind);
            if (!n.equals(icon)) {
                icon = n;
                invalidate();
            }
        }

        void setIcon(String name) {
            if (name != null && !name.equals(icon)) {
                icon = name;
                invalidate();
            }
        }

        void setInk(int color) {
            if (color != ink) {
                ink = color;
                invalidate();
            }
        }

        void setHeartSolid(boolean on) {
            heartSolid = on;
            icon = on ? "heart-filled" : "heart";
            ink = on ? C_ACCENT : C_TEXT_DIM;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            final float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            if (disc != 0) {
                discPaint.setColor(disc);
                c.drawCircle(w / 2f, h / 2f, Math.min(w, h) / 2f, discPaint);
            }
            final IconData data = iconData(icon);
            if (data == null) return;
            final float sizePx = iconSizePx > 0 ? iconSizePx : Math.min(w, h) * 0.58f;
            final float scale = sizePx / 24f;
            c.save();
            c.translate(w / 2f - sizePx / 2f, h / 2f - sizePx / 2f);
            c.scale(scale, scale);
            fillPaint.setColor(ink);
            strokePaint.setColor(ink);
            for (int i = 0; i < data.paths.length; i++) {
                final int f = data.flags[i];
                if ((f & 1) != 0) c.drawPath(data.paths[i], fillPaint);
                if ((f & 2) != 0) {
                    strokePaint.setStrokeWidth(data.widths[i]);
                    c.drawPath(data.paths[i], strokePaint);
                }
            }
            c.restore();
        }
    }

    // ------------------------------------------------------------------
    // 音量滑块（横向；支持宽/紧凑两种形态）
    // ------------------------------------------------------------------

    static final class VolumeBar extends View {
        private static int sLastVolume = 60;
        private int percent = 80;
        private boolean compact;
        private boolean dragging;
        private final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint thumb = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint txt = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF tmp = new RectF();

        VolumeBar(Context ctx) {
            super(ctx);
            setClickable(true);
            fill.setColor(C_ACCENT);
            thumb.setColor(C_TEXT);
            bar.setColor(trackColor());
            txt.setAntiAlias(true);
        }

        void setCompact(boolean c) {
            compact = c;
            invalidate();
        }

        void setPercent(int v) {
            v = Math.max(0, Math.min(100, v));
            if (v > 0) sLastVolume = v;
            if (percent != v) {
                percent = v;
                invalidate();
            }
        }

        private boolean trackMode() {
            return compact;
        }

        private float[] trackBounds() {
            final int w = getWidth();
            // 右端同样内缩拇指半径 + 1.5dp：音量拉满时圆点不会越过 View 右缘，
            // 也就不会被紧随其后的"播放队列"按钮（下一子 View）盖住一半。
            final float inset = D(getContext(), 6f) + D(getContext(), 1.5f);
            final float x0 = D(getContext(), 34f);
            final float x1 = Math.max(x0 + D(getContext(), 20f), w - inset);
            return new float[]{x0, x1};
        }

        @Override
        protected void onDraw(Canvas c) {
            final int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            final float[] tb = trackBounds();
            final float x0 = tb[0], x1 = tb[1];
            final float cy;
            if (compact) {
                cy = h / 2f;
            } else {
                txt.setTextSize(SP(getContext(), 11f));
                txt.setTextAlign(Paint.Align.LEFT);
                txt.setColor(C_TEXT_MUTED);
                c.drawText(Lang.t("音量"), 0, D(getContext(), 12f), txt);
                txt.setTextAlign(Paint.Align.RIGHT);
                txt.setColor(C_TEXT_DIM);
                c.drawText(percent + "%", w, D(getContext(), 12f), txt);
                cy = h - D(getContext(), 14f);
            }
            drawIconOn(c, percent <= 0 ? "volume-mute"
                            : (percent < 50 ? "volume-low" : "volume-high"),
                    D(getContext(), 8f), cy, D(getContext(), 16f), C_TEXT_DIM);
            final float barH = D(getContext(), 4f);
            final float r = barH / 2f;
            tmp.set(x0, cy - r, x1, cy + r);
            c.drawRoundRect(tmp, r, r, bar);
            final float fx = x0 + (x1 - x0) * (percent / 100f);
            if (fx > x0) {
                tmp.set(x0, cy - r, fx, cy + r);
                c.drawRoundRect(tmp, r, r, fill);
            }
            c.drawCircle(fx, cy, D(getContext(), 6f), thumb);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                if (!trackMode() && e.getY() < D(getContext(), 18f)) {
                    return false;
                }
                // 点左侧喇叭图标：静音 / 恢复上次音量（Backend 接受任意 volume=N）。
                if (e.getX() < D(getContext(), 30f)) {
                    if (percent > 0) {
                        sLastVolume = percent;
                        percent = 0;
                        UiShell.volumeSliderChanged(0, true);
                    } else {
                        percent = sLastVolume > 0 ? sLastVolume : 60;
                        UiShell.volumeSliderChanged(percent, true);
                    }
                    invalidate();
                    return true;
                }
                dragging = true;
                final ViewParent p = getParent();
                if (p != null) p.requestDisallowInterceptTouchEvent(true);
            }
            if (!dragging) return false;
            final float[] tb = trackBounds();
            final float x0 = tb[0], x1 = tb[1];
            final int v = Math.round(100f * Math.max(0f, Math.min(1f,
                    (e.getX() - x0) / Math.max(1f, x1 - x0))));
            percent = v;
            invalidate();
            final int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                dragging = false;
                UiShell.volumeSliderChanged(percent, true);
            } else {
                UiShell.volumeSliderChanged(percent, false);
            }
            return true;
        }
    }

    // ------------------------------------------------------------------
    // 播放模式胶囊：TextView 子类，onDraw 画图标 + 标签
    // ------------------------------------------------------------------

    static final class ModePillView extends TextView {
        private final boolean compact;
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF tmp = new android.graphics.RectF();
        private String shownLabel = "";

        ModePillView(Context ctx, boolean compact) {
            super(ctx);
            this.compact = compact;
            // 完全自绘：不依赖 TextView 默认背景/文字色，避免大面板（紧凑圆钮）
            // 在部分主题下出现整颗黑底或黑字；TextView 只作为角色绑定载体。
            setBackground(null);
            setSingleLine(true);
            setIncludeFontPadding(false);
            setTextColor(0x00000000);
            labelPaint.setTextSize(SP(ctx, 11.5f));
            labelPaint.setColor(C_TEXT_DIM);
            labelPaint.setTypeface(android.graphics.Typeface.DEFAULT);
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(Math.max(1f, D(ctx, 0.8f)));
            bgPaint.setStyle(Paint.Style.FILL);
        }

        @Override
        public void setText(CharSequence text, TextView.BufferType type) {
            super.setText(text, type);
            shownLabel = Lang.t(text == null ? "" : text.toString());
            if (!compact) applyWidth();
            invalidate();
        }

        int desiredWidthPx() {
            if (compact) return D(getContext(), 32f);
            return D(getContext(), 28f)
                    + (int) Math.ceil(labelPaint.measureText(shownLabel))
                    + D(getContext(), 8f) + D(getContext(), 2f);
        }

        private void applyWidth() {
            final ViewGroup.LayoutParams lp = getLayoutParams();
            if (!(lp instanceof FrameLayout.LayoutParams)) return;
            final int desired = Math.max(D(getContext(), 78f), desiredWidthPx());
            if (lp.width != desired) {
                lp.width = desired;
                setLayoutParams(lp);
            }
        }

        private String iconFor(String raw) {
            if (raw.equals("单曲") || raw.equals("单曲循环")
                    || raw.equals(Lang.t("单曲循环")) || raw.equals(Lang.t("单曲"))) {
                return "repeat-one";
            }
            if (raw.equals("随机") || raw.equals(Lang.t("随机"))) {
                return "shuffle";
            }
            if (raw.equals("列表循环") || raw.equals(Lang.t("列表循环"))) {
                return "repeat";
            }
            // 顺序播放：用列表图标；没有列表循环之前，顺序与列表循环共用 repeat，
            // 紧凑模式（只画图标）下会分不清。
            return "playlist";
        }

        @Override
        protected void onDraw(Canvas c) {
            final float w = getWidth(), h = getHeight();
            if (w <= 0f || h <= 0f) return;
            final float inset = borderPaint.getStrokeWidth() / 2f;
            final float r = Math.max(0f, (h - inset * 2f) / 2f);
            tmp.set(inset, inset, w - inset, h - inset);
            // 紧凑模式不再用近黑实心圆：用略暖的表面 + 主色描边，和 Deck 同族但更轻。
            bgPaint.setColor(mix(compact ? C_PANEL : C_RAISE, C_ACCENT, compact ? 0.14f : 0.08f));
            borderPaint.setColor(mix(C_LINE, C_ACCENT, compact ? 0.55f : 0.38f));
            c.drawRoundRect(tmp, r, r, bgPaint);
            c.drawRoundRect(tmp, r, r, borderPaint);
            final String raw = getText() == null ? "" : getText().toString();
            final String icon = iconFor(raw);
            if (compact) {
                drawIconOn(c, icon, w / 2f, h / 2f, D(getContext(), 15f), C_ACCENT);
                return;
            }
            drawIconOn(c, icon, D(getContext(), 15f), h / 2f,
                    D(getContext(), 14f), C_ACCENT);
            final Paint.FontMetrics fm = labelPaint.getFontMetrics();
            final float baseline = h / 2f - (fm.ascent + fm.descent) / 2f;
            c.drawText(shownLabel, D(getContext(), 28f), baseline, labelPaint);
        }
    }

    // ------------------------------------------------------------------
    // 设置开关（自绘 + 160ms 动画）
    // ------------------------------------------------------------------

    static final class ToggleSwitch extends View {
        private boolean on;
        private float progress;
        private ValueAnimator animator;
        private final String action;
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint thumb = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF tmp = new RectF();

        ToggleSwitch(Context ctx, String action, boolean on) {
            super(ctx);
            this.action = action;
            this.on = on;
            this.progress = on ? 1f : 0f;
            setClickable(true);
            setFocusable(true);
            setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View ignored) {
                    toggle();
                }
            });
        }

        private void toggle() {
            on = !on;
            UiShell.dispatchAction(action + "=" + (on ? "1" : "0"));
            if (animator != null) animator.cancel();
            animator = ValueAnimator.ofFloat(progress, on ? 1f : 0f);
            animator.setDuration(160);
            animator.setInterpolator(new android.view.animation.DecelerateInterpolator());
            animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override
                public void onAnimationUpdate(ValueAnimator a) {
                    progress = (Float) a.getAnimatedValue();
                    invalidate();
                }
            });
            animator.start();
        }

        @Override
        protected void onDraw(Canvas c) {
            final float w = getWidth(), h = getHeight();
            final float tw = D(getContext(), 40f);
            final float th = D(getContext(), 24f);
            final float r = th / 2f;
            final float tx = (w - tw) / 2f;
            final float ty = (h - th) / 2f;
            track.setColor(mix(C_FIELD, C_ACCENT, progress));
            tmp.set(tx, ty, tx + tw, ty + th);
            c.drawRoundRect(tmp, r, r, track);
            final float tr = D(getContext(), 9f);
            final float left = tx + D(getContext(), 3f) + tr;
            final float right = tx + tw - D(getContext(), 3f) - tr;
            final float cx = left + (right - left) * progress;
            thumb.setColor(mix(C_TEXT, C_ACCENT_INK, progress));
            c.drawCircle(cx, ty + th / 2f, tr, thumb);
        }
    }

    // ------------------------------------------------------------------
    // 点击热区放大（小按钮外扩，不改变绘制尺寸）
    // ------------------------------------------------------------------

    static final class HotFrame extends FrameLayout {
        private final java.util.ArrayList<View> hots = new java.util.ArrayList<View>();
        private final java.util.ArrayList<android.graphics.Rect> zones =
                new java.util.ArrayList<android.graphics.Rect>();
        private View proxy;
        private final int hotMin;
        private final int hotPad;

        HotFrame(Context ctx) {
            super(ctx);
            hotMin = Tokens.dp(ctx, 48f);
            hotPad = Tokens.dp(ctx, 8f);
        }

        void register(View v, int x, int y, int w, int h) {
            if (v == null || (w >= hotMin && h >= hotMin)) return;
            final int minPad = Math.max(1, Tokens.dp(getContext(), 3f));
            final int ex = Math.min(hotPad, Math.max(minPad, (hotMin - w) / 2));
            final int ey = Math.min(hotPad, Math.max(minPad, (hotMin - h) / 2));
            zones.add(new android.graphics.Rect(x - ex, y - ey, x + w + ex, y + h + ey));
            hots.add(v);
        }

        private boolean realHit(float px, float py) {
            for (int i = getChildCount() - 1; i >= 0; i--) {
                final View c = getChildAt(i);
                if (c.getVisibility() != VISIBLE) continue;
                if (px < c.getX() || px >= c.getX() + c.getWidth()
                        || py < c.getY() || py >= c.getY() + c.getHeight()) continue;
                if (c instanceof ViewGroup || c.isClickable()) return true;
            }
            return false;
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent ev) {
            final int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                proxy = null;
                final float px = ev.getX(), py = ev.getY();
                if (!realHit(px, py)) {
                    for (int i = zones.size() - 1; i >= 0; i--) {
                        final View t = hots.get(i);
                        if (t.getVisibility() != VISIBLE || !t.isEnabled()
                                || !t.isClickable()) continue;
                        if (zones.get(i).contains(Math.round(px), Math.round(py))) {
                            proxy = t;
                            t.setPressed(true);
                            return true;
                        }
                    }
                }
            } else if (proxy != null) {
                if (action == MotionEvent.ACTION_UP) {
                    final View t = proxy;
                    proxy = null;
                    t.setPressed(false);
                    t.performClick();
                } else if (action == MotionEvent.ACTION_CANCEL) {
                    proxy.setPressed(false);
                    proxy = null;
                }
                return true;
            }
            return super.dispatchTouchEvent(ev);
        }
    }
}
