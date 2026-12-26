// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
package com.immersive.music.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.HashMap;

/**
 * 「夜航电台」原生 Android View 布局：
 *   Pill（Bar）、Deck（Medium）、Station（Large），以及面板内滑层。
 *
 * 只使用平台 View + Canvas；图标来自 docs/ui-design/icons，经 tools/gen_icon_paths.py
 * 生成 IconPaths.java，由 IconView 绘制。没有任何 HTML / WebView / CSS。
 *
 * 与旧 UiShell 的契约保持不变：
 *  - 通过 PanelView.ROLE_* 注册会被 FormState.bind 回填的控件；
 *  - 按钮动作仍走 UiShell.dispatchAction(旧动作串)；
 *  - 旧 FormState.bind 依赖的 LegacyLayout.IconView / VolumeBar 保留。
 */
final class LegacyLayout {
    /** 3D 歌词颜色预设：0 = 白，1..6 同 UI 配色预设。 */
    private static final int[] WORLD_COLOR_PRESETS = {0xFFFFFFFF, 0xFFE7B26B, 0xFF72B8E8, 0xFF8FC98A, 0xFFB39AE8, 0xFFEA8D78, 0xFFE89AB8};
    private static final String[] WORLD_COLOR_NAMES = {"白色", "琥珀", "海盐", "苔绿", "暮紫", "珊瑚", "樱粉"};


    private LegacyLayout() {}

    // 设置分组折叠状态在本次进程内记住；重建面板后不丢。
    private static final HashMap<String, Boolean> sCollapsedGroups = new HashMap<>();
    private static final HashMap<View, ValueAnimator> sGroupAnimators = new HashMap<>();
    /** 同一滑层重建前的滚动位置；状态更新后接着停在这里，不再拉回顶部。 */
    private static int sSheetScrollY;
    private static ScrollView sSheetScrollView;
    private static final HashMap<String, android.graphics.Bitmap> sQueueCoverCache = new HashMap<>();
    private static final HashMap<String, Boolean> sQueueCoverLoading = new HashMap<>();

    private static void loadQueueCover(final android.widget.ImageView iv, final String src) {
        if (iv == null || src == null || src.isEmpty()) return;
        android.graphics.Bitmap cached = sQueueCoverCache.get(src);
        if (cached != null) {
            iv.setImageBitmap(cached);
            return;
        }
        iv.setTag(src);
        if (sQueueCoverLoading.containsKey(src)) return;
        sQueueCoverLoading.put(src, Boolean.TRUE);
        new Thread(new Runnable() {
            @Override public void run() {
                android.graphics.Bitmap bmp = null;
                try {
                    if (src.startsWith("http://") || src.startsWith("https://")) {
                        final java.net.HttpURLConnection c =
                                (java.net.HttpURLConnection) new java.net.URL(src).openConnection();
                        c.setConnectTimeout(8000);
                        c.setReadTimeout(10000);
                        c.setRequestProperty("User-Agent", "Mozilla/5.0");
                        c.setRequestProperty("Referer", "https://www.kugou.com/");
                        final java.io.InputStream in = c.getInputStream();
                        bmp = android.graphics.BitmapFactory.decodeStream(in);
                        in.close();
                        c.disconnect();
                    } else {
                        bmp = android.graphics.BitmapFactory.decodeFile(src);
                    }
                } catch (Throwable ignored) {}
                final android.graphics.Bitmap fb = bmp;
                iv.post(new Runnable() {
                    @Override public void run() {
                        sQueueCoverLoading.remove(src);
                        if (fb != null) {
                            // 6.7.34：这个 HashMap 以前无上限，切得多了会一直涨；超过 120 张就全清
                            if (sQueueCoverCache.size() > 120) sQueueCoverCache.clear();
                            sQueueCoverCache.put(src, fb);
                            if (src.equals(iv.getTag())) iv.setImageBitmap(fb);
                        }
                    }
                });
            }
        }).start();
    }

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
    /** 左栏页签上次高亮的下标（0 搜索 / 1 发现 / 2 收藏 / 3 我的）；用于下划线滑动。 */
    private static int sPrevLibSel = -1;
    /** 上一次构建时的滑层类型：同一滑层因设置项/取色/语言重建时不重播展开动画。 */
    private static String sLastSheetKind = null;
    private static int sQueueSheetLastView = -2;
    private static final float STATION_TOP_DP = 50f;
    private static final float STATION_BOTTOM_DP = 10f;

    private static final String[] SRC_NAMES = {"酷狗概念版", "酷狗", "网易云", "本地", "QQ 音乐", "Spotify", "YouTube Music"};
    /** 选择音源弹层显示顺序（索引不变，只换位置）：6.5.19 本地 ↔ QQ 音乐互换。 */
    private static final int[] SRC_ORDER = {0, 1, 2, 4, 5, 6, 3};
    /** 账号管理只列需要登录的四个音源（本地音乐不参与登录）。 */
    private static final int[] ACCOUNT_SOURCES = {0, 1, 2, 4, 5, 6};
    private static final int[] SRC_COLORS = {
            0xFF19C37D, 0xFF2E7DFF, 0xFFE53B30, 0xFF8A8F98, 0xFF31C27C, 0xFF1DB954, 0xFFFF0000
    };

    static void resetSheetTracking() {
        sLastSheetKind = null;
    }

    private static int D(Context ctx, float dp) {
        return Tokens.dp(ctx, dp);
    }

    private static int SP(Context ctx, float sp) {
        return Tokens.sp(ctx, sp);
    }

    private static int srcIndex(UiState st) {
        if (st == null) return 0;
        return Math.max(0, Math.min(SRC_NAMES.length - 1, st.sourceIndex));
    }

    private static String srcName(int idx) {
        return Lang.t(SRC_NAMES[Math.max(0, Math.min(SRC_NAMES.length - 1, idx))]);
    }

    private static int srcColor(int idx) {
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

    // ------------------------------------------------------------------
    // 入口
    // ------------------------------------------------------------------

    static PanelView build(Context ctx, FormState.Form form, UiState state) {
        if (form == null) return null;
        switch (form) {
            case Bar:
                return buildBar(ctx, state);
            case Medium:
                return buildMedium(ctx, state);
            case Large:
                return buildLarge(ctx, state);
            case Circle:
                return buildCircle(ctx, state);
            case CircleNotify:
                return buildCircleNotify(ctx, state);
            default:
                return null;
        }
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

    // ------------------------------------------------------------------
    // 小工具
    // ------------------------------------------------------------------

    private static int panelColor(UiState st) {
        // 整块面板透明度由 UiShell 的 panel.setAlpha() 统一施加；这里背景保持不透明，
        // 避免"背景 85% × 整块 85% = 72%"的双重变淡和定义混乱。
        return C_PANEL;
    }

    private static GradientDrawable bg(int color, int radiusPx) {
        final GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radiusPx);
        return g;
    }

    private static GradientDrawable bgRightRounded(int color, int radiusPx) {
        final GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadii(new float[]{0f, 0f, radiusPx, radiusPx,
                radiusPx, radiusPx, 0f, 0f});
        return g;
    }

    private static GradientDrawable bgStroke(int color, int radiusPx, int strokeColor, int strokePx) {
        final GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radiusPx);
        g.setStroke(Math.max(1, strokePx), strokeColor);
        return g;
    }

    private static GradientDrawable circleBg(int color) {
        final GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        return g;
    }

    private static TextView label(Context ctx, String text, float spSize, int color, boolean bold) {
        final TextView tv = new TextView(ctx);
        tv.setText(Lang.t(text == null ? "" : text));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, SP(ctx, spSize));
        tv.setTextColor(color);
        tv.setIncludeFontPadding(false);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    /** 用户数据（队列名、歌名）不做语言替换，避免英文界面把歌名里的中文词典词改掉。 */
    private static TextView labelRaw(Context ctx, String text, float spSize, int color, boolean bold) {
        final TextView tv = label(ctx, "", spSize, color, bold);
        tv.setText(text == null ? "" : text);
        return tv;
    }

    /** 6.5.21 跑马灯（6.2.1 的 MarqueeTextView 搬回来）：歌名超宽就滚，30dp/s、间隙 40dp。 */
    private static TextView marqueeLabelRaw(Context ctx, String text, float spSize, int color, boolean bold) {
        final MarqueeTextView tv = new MarqueeTextView(ctx);
        tv.setText(text == null ? "" : text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, SP(ctx, spSize));
        tv.setTextColor(color);
        tv.setIncludeFontPadding(false);
        tv.setSingleLine(true);
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    /** 6.7.37：页签跑马灯 —— 自绘 View。
     *
     *  前两次都翻车：6.7.21 用 TextView 子类接管 onDraw（文字直接不画），
     *  6.7.29 用 TextView 的 scrollX 平移（按下能看见、松手就没 / 选中那一会能看见随后消失）。
     *  这次完全不依赖 TextView：自己测宽、自己算 baseline、自己 canvas.drawText。
     *
     *  - 文字宽 <= 可用宽 → 居中静止（不滚，符合需求）；
     *  - 超宽 → 30dp/s 向左滚，间隙 40dp（与项目里其它 marquee 一致），画两份首尾相接；
     *  - 宽 = min(文字宽 + 左右 12dp, 120dp)，高 24dp（与 6.7.25 的页签尺寸一致）。 */
    static final class TabMarqueeView extends View {
        private static final float PAD_DP = 12f;
        private static final float MAX_DP = 120f;
        private static final float HEIGHT_DP = 24f;
        private static final float GAP_DP = 40f;
        private static final float SPEED_DP_S = 30f;

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final String text;
        private final float textW;
        private final float padPx;
        private final float gapPx;
        private final float speedPx;
        private final long startMs;

        TabMarqueeView(Context ctx, String text, float spSize, int color, boolean bold) {
            super(ctx);
            this.text = text == null ? "" : text;
            paint.setTextSize(SP(ctx, spSize));
            paint.setColor(color);
            paint.setSubpixelText(true);
            if (bold) paint.setTypeface(Typeface.DEFAULT_BOLD);
            textW = paint.measureText(this.text);
            padPx = D(ctx, PAD_DP);
            gapPx = Tokens.dp(ctx, GAP_DP);
            speedPx = Tokens.dp(ctx, SPEED_DP_S);
            startMs = android.os.SystemClock.uptimeMillis();
            setClickable(true);
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            int w = (int) Math.ceil(textW) + Math.round(padPx) * 2;
            final int maxW = Math.round(D(getContext(), MAX_DP));
            if (w > maxW) w = maxW;
            if (w < 1) w = 1;
            setMeasuredDimension(w, Math.round(D(getContext(), HEIGHT_DP)));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            final int w = getWidth();
            final int h = getHeight();
            if (w <= 0 || h <= 0 || text.length() == 0) return;
            final float avail = w - padPx * 2f;
            final Paint.FontMetrics fm = paint.getFontMetrics();
            final float baseline = h / 2f - (fm.ascent + fm.descent) / 2f;
            canvas.save();
            canvas.clipRect(0f, 0f, w, h);
            if (textW <= avail) {
                canvas.drawText(text, padPx + (avail - textW) / 2f, baseline, paint);
                canvas.restore();
                return;
            }
            final float cycle = textW + gapPx;
            final long now = android.os.SystemClock.uptimeMillis();
            final float off = (speedPx <= 0f) ? 0f : ((now - startMs) / 1000f * speedPx) % cycle;
            canvas.drawText(text, padPx - off, baseline, paint);
            canvas.drawText(text, padPx - off + cycle, baseline, paint);
            canvas.restore();
            postInvalidateOnAnimation();
        }
    }

    static final class MarqueeTextView extends TextView {
        private long startMs;

        MarqueeTextView(Context ctx) {
            super(ctx);
        }

        @Override
        public void setText(CharSequence t, android.widget.TextView.BufferType type) {
            final boolean changed = !android.text.TextUtils.equals(getText(), t);
            super.setText(t, type);
            // 6.7.43：内容没变绝不重置滚动起点（否则每次面板刷新都把跑马灯拉回开头，看着像不滚）
            if (changed) startMs = android.os.SystemClock.uptimeMillis();
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            final CharSequence cs = getText();
            if (cs == null || cs.length() == 0) return;
            final Paint p = getPaint();
            p.setColor(getCurrentTextColor());
            final float tw = p.measureText(cs, 0, cs.length());
            final int avail = getWidth() - getPaddingLeft() - getPaddingRight();
            if (avail <= 0 || tw <= avail) {
                super.onDraw(canvas);
                return;
            }
            final float gap = Tokens.dp(getContext(), 40f);
            final float speed = Tokens.dp(getContext(), 30f);
            final float cycle = tw + gap;
            final long now = android.os.SystemClock.uptimeMillis();
            final float off = ((now - startMs) / 1000f * speed) % cycle;
            final float baseline = getBaseline();
            canvas.save();
            canvas.clipRect(getPaddingLeft(), 0, getWidth() - getPaddingRight(), getHeight());
            canvas.drawText(cs, 0, cs.length(), getPaddingLeft() - off, baseline, p);
            canvas.drawText(cs, 0, cs.length(), getPaddingLeft() - off + cycle, baseline, p);
            canvas.restore();
            postInvalidateOnAnimation();
        }
    }

    private static void place(ViewGroup parent, View v, int x, int y, int w, int h) {
        final FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Math.max(1, w), Math.max(1, h));
        lp.leftMargin = x;
        lp.topMargin = y;
        lp.gravity = Gravity.TOP | Gravity.START;
        parent.addView(v, lp);
        if (parent instanceof HotFrame) ((HotFrame) parent).register(v, x, y, w, h);
    }

    private static void placeWrap(ViewGroup parent, View v, int x, int y, int h) {
        final FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, h);
        lp.leftMargin = x;
        lp.topMargin = y;
        lp.gravity = Gravity.TOP | Gravity.START;
        parent.addView(v, lp);
    }

    private static void addChild(ViewGroup parent, View v, int x, int y, int w, int h) {
        final FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Math.max(1, w), Math.max(1, h));
        lp.leftMargin = x;
        lp.topMargin = y;
        lp.gravity = Gravity.TOP | Gravity.START;
        parent.addView(v, lp);
    }

    private static void pressAnim(final View v) {
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View view, MotionEvent e) {
                final int a = e.getActionMasked();
                if (a == MotionEvent.ACTION_DOWN) {
                    view.animate().cancel();
                    view.animate().scaleX(0.94f).scaleY(0.94f)
                            .setDuration(110).start();
                } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                    view.animate().cancel();
                    view.animate().scaleX(1f).scaleY(1f)
                            .setDuration(Tokens.DURATION_PRESS).start();
                }
                return false;
            }
        });
    }

    private static void click(final View v, final String action) {
        v.setClickable(true);
        v.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View ignored) {
                UiShell.dispatchAction(action);
            }
        });
        pressAnim(v);
    }

    private static void clickRun(final View v, final Runnable r) {
        v.setClickable(true);
        v.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View ignored) {
                r.run();
            }
        });
        pressAnim(v);
    }

    private static IconView icon(Context ctx, String name, int ink, int disc,
                                 float viewDp, float iconDp, String action, String desc) {
        final IconView v = new IconView(ctx, name, ink, disc, D(ctx, iconDp));
        if (action != null) {
            click(v, action);
            if (desc != null) v.setContentDescription(Lang.t(desc));
        }
        return v;
    }

    /** 工具按钮：图标 + 可选文字，整体可点。 */
    private static LinearLayout toolButton(final Context ctx, String iconName, String text,
                                           final String action, String desc) {
        final LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        final IconView iv = new IconView(ctx, iconName, C_TEXT_DIM, 0, D(ctx, 18f));
        iv.setClickable(false);
        box.addView(iv, new LinearLayout.LayoutParams(D(ctx, 18f), D(ctx, 18f)));
        if (text != null && text.length() > 0) {
            final TextView tv = label(ctx, text, 10.5f, C_TEXT_DIM, false);
            tv.setGravity(Gravity.CENTER);
            final LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.topMargin = D(ctx, 3f);
            box.addView(tv, tlp);
        }
        click(box, action);
        if (desc != null) box.setContentDescription(Lang.t(desc));
        return box;
    }

    private static View textButton(final Context ctx, String text, final String action,
                                   boolean primary) {
        final TextView tv = label(ctx, text, 12f, primary ? C_ACCENT_INK : C_TEXT, primary);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(D(ctx, 12f), 0, D(ctx, 12f), 0);
        tv.setBackground(bg(primary ? C_ACCENT : C_RAISE, D(ctx, 10f)));
        click(tv, action);
        return tv;
    }

    // ------------------------------------------------------------------
    // 面板构建
    // ------------------------------------------------------------------

    private static PanelView buildBar(Context ctx, UiState state) {
        final FormState.Form form = FormState.Form.Bar;
        final int pw = UiShell.panelWidthFor(form);
        final int ph = UiShell.panelHeightFor(form);
        final HotFrame root = new HotFrame(ctx);
        final boolean miniCover = state != null && state.miniCover
                && !UiShell.smallCapsuleMode() && !UiShell.pillNotifyBar();
        if (miniCover) {
            root.setBackground(null);
        } else {
            root.setBackground(bgStroke(panelColor(state),
                    D(ctx, Math.max(12f, UiShell.barHeightDp() / 2f)),
                    C_LINE, D(ctx, 0.8f)));
        }
        final PanelView out = new PanelView(root);

        if (miniCover) {
            // 极简小面板：只见封面；点击按正常展开逻辑，尊重「关闭中面板」。
            final int side = Math.max(1, Math.min(pw, ph));
            final View cover = ComponentFactory.cover(ctx, Tokens.MINI_COVER);
            place(root, cover, (pw - side) / 2, (ph - side) / 2, side, side);
            clickRun(cover, new Runnable() {
                @Override
                public void run() {
                    UiShell.requestForm(FormState.Form.Medium);
                }
            });
            cover.setContentDescription(Lang.t("展开播放机台"));
            out.register(PanelView.ROLE_COVER, cover);
            return out;
        }

        final int coverSize = D(ctx, 32f);
        final View cover = ComponentFactory.cover(ctx, 32f);
        place(root, cover, D(ctx, 10f), (ph - coverSize) / 2, coverSize, coverSize);
        out.register(PanelView.ROLE_COVER, cover);

        if (UiShell.pillNotifyBar()) {
            // 切歌提示：只展开封面 + 歌名，不带控制键/进度条；宽度按歌名收缩。
            final TextView titleOnly = marqueeLabelRaw(ctx, "", 13f, C_TEXT, true);
            titleOnly.setGravity(Gravity.CENTER_VERTICAL);
            place(root, titleOnly, D(ctx, 48f), 0,
                    Math.max(D(ctx, 20f), pw - D(ctx, 48f) - D(ctx, 12f)), ph);
            out.register(PanelView.ROLE_TITLE, titleOnly);
            return out;
        }

        final int btn = D(ctx, pw < D(ctx, 300f) ? 40f : 44f);
        final int right = pw - D(ctx, 8f);
        final int expX = right - btn;
        final int nextX = expX - btn;
        final int playX = nextX - btn;
        final int prevX = playX - btn;

        final TextView title = marqueeLabelRaw(ctx, "", 13f, C_TEXT, true);
        title.setGravity(Gravity.CENTER_VERTICAL);
        place(root, title, D(ctx, 48f), 0, Math.max(D(ctx, 20f), prevX - D(ctx, 48f) - D(ctx, 4f)), ph);
        out.register(PanelView.ROLE_TITLE, title);

        final IconView prev = icon(ctx, "previous", C_TEXT_DIM, 0, 20f, 20f, "prev", "上一首");
        place(root, prev, prevX, (ph - btn) / 2, btn, btn);
        out.register(PanelView.ROLE_PREV, prev);

        final IconView play = new IconView(ctx, state != null && state.playing ? "pause" : "play",
                C_ACCENT, 0, D(ctx, 20f));
        click(play, "play");
        play.setContentDescription(Lang.t("播放/暂停"));
        place(root, play, playX, (ph - btn) / 2, btn, btn);
        out.register(PanelView.ROLE_PLAY, play);

        final IconView next = icon(ctx, "next", C_TEXT_DIM, 0, 20f, 20f, "next", "下一首");
        place(root, next, nextX, (ph - btn) / 2, btn, btn);
        out.register(PanelView.ROLE_NEXT, next);

        final IconView expand = new IconView(ctx, "window-fullscreen", C_TEXT_DIM, 0, D(ctx, 20f));
        final FormState.Form target = (state != null && state.miniOff)
                ? FormState.Form.Large : FormState.Form.Medium;
        clickRun(expand, new Runnable() {
            @Override
            public void run() {
                UiShell.requestForm(target);
            }
        });
        expand.setContentDescription(Lang.t("展开播放机台"));
        place(root, expand, expX, (ph - btn) / 2, btn, btn);

        final ComponentFactory.CanvasProgress prog =
                new ComponentFactory.CanvasProgress(ctx, false, 0);
        prog.setBarHeightPx(D(ctx, 2f));
        prog.setShowThumb(false);
        prog.setTicks(false);
        place(root, prog, D(ctx, 22f), ph - D(ctx, 10f), Math.max(D(ctx, 20f), pw - D(ctx, 44f)), D(ctx, 10f));
        out.register(PanelView.ROLE_PROGRESS, prog);

        return out;
    }

    /** 小胶囊（圆）：封面填满圆 + 贴内沿环形进度；点一下展开回收起前的形态。 */
    private static PanelView buildCircle(Context ctx, UiState state) {
        final int d = UiShell.panelWidthFor(FormState.Form.Circle);
        final HotFrame root = new HotFrame(ctx);
        root.setBackground(null);
        final PanelView out = new PanelView(root);
        final ComponentFactory.CirclePillView pill =
                (ComponentFactory.CirclePillView) ComponentFactory.circlePill(ctx);
        place(root, pill, 0, 0, d, d);
        out.register(PanelView.ROLE_COVER, pill);
        click(pill, "pill.expand");
        pill.setContentDescription(Lang.t("展开小面板"));
        return out;
    }

    /** 胶囊切歌提示：圆胶囊保持不动，右侧延伸出一块只显示歌名的新部分。 */
    private static PanelView buildCircleNotify(Context ctx, UiState state) {
        final FormState.Form form = FormState.Form.CircleNotify;
        final int pw = UiShell.panelWidthFor(form);
        final int ph = UiShell.panelHeightFor(form);
        final HotFrame root = new HotFrame(ctx);
        final int d = Math.min(pw, ph);
        // 整个展开层就是一个与胶囊同高、同圆角的药丸；圆胶囊画在最上层。
        // 不用「左边直角、右边圆角」的拼接块，展开/收起过程也不会露出方形边。
        root.setBackground(bg(C_CARD, D(ctx, ph / 2f)));
        final PanelView out = new PanelView(root);
        final TextView title = marqueeLabelRaw(ctx,
                state.title == null ? "" : state.title, 13f, C_TEXT, true);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setBackground(null);
        title.setPadding(d + D(ctx, 10f), 0, D(ctx, 10f), 0);
        title.setClickable(true);
        click(title, "pill.expand");
        place(root, title, 0, 0, Math.max(1, pw), ph);
        out.register(PanelView.ROLE_TITLE, title);
        final ComponentFactory.CirclePillView pill =
                (ComponentFactory.CirclePillView) ComponentFactory.circlePill(ctx);
        place(root, pill, 0, 0, d, d);
        out.register(PanelView.ROLE_COVER, pill);
        click(pill, "pill.expand");
        pill.setContentDescription(Lang.t("展开小面板"));
        return out;
    }

    private static PanelView buildMedium(Context ctx, UiState state) {
        final FormState.Form form = FormState.Form.Medium;
        final int pw = UiShell.panelWidthFor(form);
        final int ph = UiShell.panelHeightFor(form);
        final HotFrame root = new HotFrame(ctx);
        root.setBackground(bgStroke(panelColor(state), D(ctx, 20f), C_LINE, D(ctx, 0.8f)));
        final PanelView out = new PanelView(root);
        buildChrome(ctx, root, out, form, state, pw);
        buildDeckPlayer(ctx, root, out, form, state, pw, ph);
        addSheets(ctx, root, out, form, state, pw, ph);
        return out;
    }

    private static void buildChrome(final Context ctx, final FrameLayout root, final PanelView out,
                                    final FormState.Form form, UiState state, int pw) {
        final int x = D(ctx, 16f);
        final int cy = D(ctx, 27f);
        final int h44 = D(ctx, 44f);

        final LinearLayout left = new LinearLayout(ctx);
        left.setOrientation(LinearLayout.HORIZONTAL);
        left.setGravity(Gravity.CENTER_VERTICAL);

        final IconView grip = new IconView(ctx, "drag-handle", C_TEXT_MUTED, 0, D(ctx, 16f));
        grip.setClickable(false);
        left.addView(grip, new LinearLayout.LayoutParams(D(ctx, 16f), D(ctx, 16f)));
        final View gap0 = new View(ctx);
        left.addView(gap0, new LinearLayout.LayoutParams(D(ctx, 4f), 1));

        final LinearLayout lib = new LinearLayout(ctx);
        lib.setOrientation(LinearLayout.HORIZONTAL);
        lib.setGravity(Gravity.CENTER_VERTICAL);
        lib.setPadding(D(ctx, 6f), 0, D(ctx, 6f), 0);
        final IconView libIcon = new IconView(ctx, "library", C_TEXT_DIM, 0, D(ctx, 15f));
        libIcon.setClickable(false);
        lib.addView(libIcon, new LinearLayout.LayoutParams(D(ctx, 15f), D(ctx, 15f)));
        final TextView libText = label(ctx, form == FormState.Form.Large ? "中面板" : "大面板",
                11.5f, C_TEXT_DIM, false);
        final LinearLayout.LayoutParams ltlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ltlp.leftMargin = D(ctx, 5f);
        lib.addView(libText, ltlp);
        clickRun(lib, new Runnable() {
            @Override
            public void run() {
                if (form == FormState.Form.Large) {
                    UiShell.requestForm(state != null && state.miniOff
                            ? FormState.Form.Bar : FormState.Form.Medium);
                } else {
                    UiShell.requestForm(FormState.Form.Large);
                }
            }
        });
        lib.setContentDescription(Lang.t(form == FormState.Form.Large ? "中面板" : "大面板"));
        left.addView(lib, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, h44));

        final FrameLayout chipBox = new FrameLayout(ctx);
        final LinearLayout chip = new LinearLayout(ctx);
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setPadding(D(ctx, 8f), 0, D(ctx, 8f), 0);
        final int chipIdx = srcIndex(state);
        final int chipPrimary = SourceLogos.primary(chipIdx);
        chip.setBackground(bgStroke(mix(C_RAISE, chipPrimary, 0.12f), D(ctx, 14f),
                mix(C_LINE, chipPrimary, 0.55f), D(ctx, 0.8f)));
        final android.widget.ImageView chipIcon = new android.widget.ImageView(ctx);
        final android.graphics.Bitmap chipLogo = SourceLogos.get(chipIdx);
        if (chipLogo != null) {
            chipIcon.setImageBitmap(chipLogo);
            chipIcon.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        } else {
            chipIcon.setBackground(circleBg(chipPrimary));
        }
        chip.addView(chipIcon, new LinearLayout.LayoutParams(D(ctx, 18f), D(ctx, 18f)));
        final TextView src = label(ctx, srcName(chipIdx), 11f, C_TEXT_DIM, false);
        final LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.leftMargin = D(ctx, 6f);
        chip.addView(src, slp);
        chipBox.addView(chip, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, D(ctx, 28f), Gravity.CENTER_VERTICAL));
        click(chipBox, "source.open");
        chipBox.setContentDescription(Lang.t("当前音源"));
        left.addView(chipBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, h44));

        placeWrap(root, left, x, cy - D(ctx, 22f), h44);

        final int minX = pw - D(ctx, 16f) - h44;
        final int pinX = minX - h44;

        final IconView min = new IconView(ctx, "window-minimize", C_TEXT_MUTED, 0, D(ctx, 16f));
        click(min, "form.collapse");
        min.setContentDescription(Lang.t("收起"));
        place(root, min, minX, cy - D(ctx, 22f), h44, h44);

        final IconView pin = new IconView(ctx, "window-pin",
                UiShell.isPinned() ? C_ACCENT : C_TEXT_MUTED, 0, D(ctx, 16f));
        pin.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View ignored) {
                UiShell.togglePin();
                pin.setInk(UiShell.isPinned() ? C_ACCENT : C_TEXT_MUTED);
            }
        });
        pin.setClickable(true);
        pressAnim(pin);
        pin.setContentDescription(Lang.t("固定窗口"));
        place(root, pin, pinX, cy - D(ctx, 22f), h44, h44);
    }

    private static void buildDeckPlayer(Context ctx, FrameLayout root, PanelView out,
                                        FormState.Form form, UiState state, int pw, int ph) {
        final int bodyTop = D(ctx, 50f);
        final int bodyH = Math.max(1, ph - D(ctx, 64f));
        final int coverSize = D(ctx, 128f);
        final View cover = ComponentFactory.cover(ctx, 128f);
        place(root, cover, D(ctx, 16f), bodyTop + (bodyH - coverSize) / 2, coverSize, coverSize);
        out.register(PanelView.ROLE_COVER, cover);

        final int nowX = D(ctx, 160f);
        final int nowW = Math.max(D(ctx, 140f), pw - D(ctx, 310f));

        final TextView title = marqueeLabelRaw(ctx, "", 22f, C_TEXT, true);
        title.setGravity(Gravity.CENTER_VERTICAL);
        place(root, title, nowX, bodyTop, Math.max(D(ctx, 20f), nowW - D(ctx, 48f)), D(ctx, 30f));
        out.register(PanelView.ROLE_TITLE, title);

        final IconView fav = new IconView(ctx, "heart", C_TEXT_DIM, 0, D(ctx, 18f));
        click(fav, "fav");
        fav.setContentDescription(Lang.t("收藏"));
        place(root, fav, nowX + nowW - D(ctx, 44f), bodyTop - D(ctx, 7f), D(ctx, 44f), D(ctx, 44f));
        out.register(PanelView.ROLE_FAV, fav);

        final int metaY = bodyTop + D(ctx, 36f);
        final TextView subtitle = label(ctx, "", 13f, C_TEXT_DIM, false);
        subtitle.setGravity(Gravity.CENTER_VERTICAL);
        place(root, subtitle, nowX, metaY, Math.max(D(ctx, 20f), nowW - D(ctx, 50f)), D(ctx, 18f));
        out.register(PanelView.ROLE_SUBTITLE, subtitle);

        final TextView srcTag = label(ctx, "", 9f, C_ACCENT, true);
        srcTag.setGravity(Gravity.CENTER);
        srcTag.setBackground(bg(C_RAISE, D(ctx, 4f)));
        place(root, srcTag, nowX + nowW - D(ctx, 44f), metaY, D(ctx, 44f), D(ctx, 18f));
        out.register(PanelView.ROLE_SRC_TAG, srcTag);

        final int seekY = bodyTop + D(ctx, 60f);
        final int timeW = D(ctx, 34f);
        final TextView elapsed = label(ctx, "", 11f, C_TEXT_MUTED, false);
        elapsed.setGravity(Gravity.CENTER_VERTICAL);
        place(root, elapsed, nowX, seekY, timeW, D(ctx, 30f));
        out.register(PanelView.ROLE_ELAPSED, elapsed);

        final TextView duration = label(ctx, "", 11f, C_TEXT_MUTED, false);
        duration.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        place(root, duration, nowX + nowW - timeW, seekY, timeW, D(ctx, 30f));
        out.register(PanelView.ROLE_DURATION, duration);

        final ComponentFactory.CanvasProgress prog =
                new ComponentFactory.CanvasProgress(ctx, false, 0);
        prog.setBarHeightPx(D(ctx, 4f));
        prog.setTicks(true);
        prog.setShowThumb(true);
        place(root, prog, nowX + timeW + D(ctx, 8f), seekY,
                Math.max(D(ctx, 30f), nowW - 2 * timeW - D(ctx, 16f)), D(ctx, 30f));
        out.register(PanelView.ROLE_PROGRESS, prog);

        final int transY = bodyTop + D(ctx, 96f);
        final int transH = D(ctx, 52f);
        final ModePillView mode = new ModePillView(ctx, false);
        final String modeText = Lang.t(state == null ? "顺序" : state.playModeLabel());
        mode.setText(modeText);
        click(mode, "playmode");
        mode.setContentDescription(Lang.t("播放模式"));
        final int modeW = Math.max(D(ctx, 78f), mode.desiredWidthPx());
        place(root, mode, nowX, transY + (transH - D(ctx, 32f)) / 2,
                modeW, D(ctx, 32f));
        out.register(PanelView.ROLE_PLAY_MODE, mode);

        final int groupW = D(ctx, 156f);
        final int start = nowX + Math.max(0, (nowW - groupW) / 2);
        final int iconBtn = D(ctx, 44f);
        final int playBtn = D(ctx, 52f);
        final int prevX = start;
        final int playX = prevX + iconBtn + D(ctx, 8f);
        final int nextX = playX + playBtn + D(ctx, 8f);

        final IconView prev = icon(ctx, "previous", C_TEXT, 0, 20f, 20f, "prev", "上一首");
        place(root, prev, prevX, transY + (transH - iconBtn) / 2, iconBtn, iconBtn);
        out.register(PanelView.ROLE_PREV, prev);

        final IconView play = new IconView(ctx, state != null && state.playing ? "pause" : "play",
                C_ACCENT_INK, C_ACCENT, D(ctx, 22f));
        click(play, "play");
        play.setContentDescription(Lang.t("播放/暂停"));
        place(root, play, playX, transY, playBtn, playBtn);
        out.register(PanelView.ROLE_PLAY, play);

        final IconView next = icon(ctx, "next", C_TEXT, 0, 20f, 20f, "next", "下一首");
        place(root, next, nextX, transY + (transH - iconBtn) / 2, iconBtn, iconBtn);
        out.register(PanelView.ROLE_NEXT, next);

        final int railW = D(ctx, 118f);
        final int railX = pw - D(ctx, 16f) - railW;
        final VolumeBar vol = new VolumeBar(ctx);
        vol.setCompact(false);
        vol.setPercent(state == null ? 80 : state.volume);
        place(root, vol, railX, bodyTop, railW, D(ctx, 50f));
        out.register(PanelView.ROLE_VOLUME, vol);

        final int toolsY = bodyTop + bodyH - D(ctx, 52f);
        final int cellW = Math.max(D(ctx, 36f), railW / 3);
        final boolean en = Lang.isEnglish();
        final LinearLayout t1 = toolButton(ctx, "queue-bars", en ? "Queue" : "队列",
                "queue.open", "播放队列");
        place(root, t1, railX, toolsY, cellW, D(ctx, 52f));
        final LinearLayout t2 = toolButton(ctx, "music-note", en ? "Lyrics" : "歌词",
                "lyric", "歌词");
        place(root, t2, railX + cellW, toolsY, cellW, D(ctx, 52f));
        final LinearLayout t3 = toolButton(ctx, "settings", en ? "Setup" : "设置",
                "settings.open", "设置");
        place(root, t3, railX + cellW * 2, toolsY, Math.max(D(ctx, 36f), railW - cellW * 2), D(ctx, 52f));
    }

    private static PanelView buildLarge(Context ctx, UiState state) {
        final FormState.Form form = FormState.Form.Large;
        final int pw = UiShell.panelWidthFor(form);
        final int ph = UiShell.panelHeightFor(form);
        final HotFrame root = new HotFrame(ctx);
        root.setBackground(bgStroke(panelColor(state), D(ctx, 20f), C_LINE, D(ctx, 0.8f)));
        final PanelView out = new PanelView(root);
        buildChrome(ctx, root, out, form, state, pw);

        final int[] lr = libraryRectPx(ctx, pw, ph);
        final FrameLayout lib = new FrameLayout(ctx);
        lib.setBackground(bgStroke(C_CARD, D(ctx, 16f), C_LINE, D(ctx, 0.8f)));
        lib.setClipChildren(true);
        place(root, lib, lr[0], lr[1], lr[2], lr[3]);
        buildLibrary(ctx, root, lib, out, form, state, lr[2], lr[3]);

        final int rx = lr[0] + lr[2] + D(ctx, 14f);
        final int rw = Math.max(D(ctx, 160f), pw - D(ctx, 16f) - rx);
        final int bodyTop = D(ctx, 50f);
        final int bodyH = Math.max(1, ph - bodyTop - D(ctx, STATION_BOTTOM_DP));
        buildStationPlayer(ctx, root, out, form, state, rx, bodyTop, rw, bodyH);

        addSheets(ctx, root, out, form, state, pw, ph);
        return out;
    }

    private static void buildStationPlayer(Context ctx, FrameLayout root, PanelView out,
                                           FormState.Form form, UiState state,
                                           int rx, int ry, int rw, int rh) {
        final int coverSize = D(ctx, 84f);
        final View cover = ComponentFactory.cover(ctx, 84f);
        place(root, cover, rx, ry + D(ctx, 30f), coverSize, coverSize);
        out.register(PanelView.ROLE_COVER, cover);

        final int nowX = rx + coverSize + D(ctx, 12f);
        final int nowW = Math.max(D(ctx, 120f), rw - coverSize - D(ctx, 12f));

        final TextView title = marqueeLabelRaw(ctx, "", 18f, C_TEXT, true);
        title.setGravity(Gravity.CENTER_VERTICAL);
        place(root, title, nowX, ry, Math.max(D(ctx, 20f), nowW - D(ctx, 48f)), D(ctx, 30f));
        out.register(PanelView.ROLE_TITLE, title);

        final IconView fav = new IconView(ctx, "heart", C_TEXT_DIM, 0, D(ctx, 16f));
        click(fav, "fav");
        fav.setContentDescription(Lang.t("收藏"));
        place(root, fav, nowX + nowW - D(ctx, 44f), ry - D(ctx, 7f), D(ctx, 44f), D(ctx, 44f));
        out.register(PanelView.ROLE_FAV, fav);

        final int metaY = ry + D(ctx, 36f);
        final TextView subtitle = label(ctx, "", 13f, C_TEXT_DIM, false);
        subtitle.setGravity(Gravity.CENTER_VERTICAL);
        place(root, subtitle, nowX, metaY, Math.max(D(ctx, 20f), nowW - D(ctx, 50f)), D(ctx, 18f));
        out.register(PanelView.ROLE_SUBTITLE, subtitle);

        final TextView srcTag = label(ctx, "", 9f, C_ACCENT, true);
        srcTag.setGravity(Gravity.CENTER);
        srcTag.setBackground(bg(C_RAISE, D(ctx, 4f)));
        place(root, srcTag, nowX + nowW - D(ctx, 44f), metaY, D(ctx, 44f), D(ctx, 18f));
        out.register(PanelView.ROLE_SRC_TAG, srcTag);

        final int seekY = ry + D(ctx, 60f);
        final int timeW = D(ctx, 34f);
        final TextView elapsed = label(ctx, "", 11f, C_TEXT_MUTED, false);
        elapsed.setGravity(Gravity.CENTER_VERTICAL);
        place(root, elapsed, nowX, seekY, timeW, D(ctx, 30f));
        out.register(PanelView.ROLE_ELAPSED, elapsed);

        final TextView duration = label(ctx, "", 11f, C_TEXT_MUTED, false);
        duration.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        place(root, duration, nowX + nowW - timeW, seekY, timeW, D(ctx, 30f));
        out.register(PanelView.ROLE_DURATION, duration);

        final ComponentFactory.CanvasProgress prog =
                new ComponentFactory.CanvasProgress(ctx, false, 0);
        prog.setBarHeightPx(D(ctx, 4f));
        prog.setTicks(true);
        prog.setShowThumb(true);
        place(root, prog, nowX + timeW + D(ctx, 8f), seekY,
                Math.max(D(ctx, 30f), nowW - 2 * timeW - D(ctx, 16f)), D(ctx, 30f));
        out.register(PanelView.ROLE_PROGRESS, prog);

        final int transY = ry + D(ctx, 96f);
        final int transH = D(ctx, 48f);
        final int groupW = D(ctx, 180f);
        final int start = nowX + Math.max(0, (nowW - groupW) / 2);

        final ModePillView mode = new ModePillView(ctx, true);
        mode.setText(Lang.t(state == null ? "顺序" : state.playModeLabel()));
        click(mode, "playmode");
        mode.setContentDescription(Lang.t("播放模式"));
        place(root, mode, start, transY + (transH - D(ctx, 32f)) / 2, D(ctx, 32f), D(ctx, 32f));
        out.register(PanelView.ROLE_PLAY_MODE, mode);

        final int iconBtn = D(ctx, 44f);
        final int playBtn = D(ctx, 48f);
        final int prevX = start + D(ctx, 36f);
        final int playX = prevX + iconBtn + D(ctx, 4f);
        final int nextX = playX + playBtn + D(ctx, 4f);

        final IconView prev = icon(ctx, "previous", C_TEXT, 0, 20f, 20f, "prev", "上一首");
        place(root, prev, prevX, transY + (transH - iconBtn) / 2, iconBtn, iconBtn);
        out.register(PanelView.ROLE_PREV, prev);

        final IconView play = new IconView(ctx, state != null && state.playing ? "pause" : "play",
                C_ACCENT_INK, C_ACCENT, D(ctx, 20f));
        click(play, "play");
        play.setContentDescription(Lang.t("播放/暂停"));
        place(root, play, playX, transY + (transH - playBtn) / 2, playBtn, playBtn);
        out.register(PanelView.ROLE_PLAY, play);

        final IconView next = icon(ctx, "next", C_TEXT, 0, 20f, 20f, "next", "下一首");
        place(root, next, nextX, transY + (transH - iconBtn) / 2, iconBtn, iconBtn);
        out.register(PanelView.ROLE_NEXT, next);

        // 紧凑工具行：音量压到 32dp 高（与工具图标视觉中心对齐），省下的高度给歌词。
        final int railY = ry + D(ctx, 150f);
        final int toolsW = D(ctx, 132f);
        final int volW = Math.max(D(ctx, 80f), rw - toolsW - D(ctx, 8f));
        final VolumeBar vol = new VolumeBar(ctx);
        vol.setCompact(true);
        vol.setPercent(state == null ? 80 : state.volume);
        place(root, vol, rx, railY, volW, D(ctx, 32f));
        out.register(PanelView.ROLE_VOLUME, vol);

        final int toolX = rx + Math.max(0, rw - toolsW);
        final int tY = railY - D(ctx, 6f);
        final int tH = D(ctx, 44f);
        final IconView tq = icon(ctx, "queue-bars", C_TEXT_DIM, 0, 18f, 18f, "queue.open", "播放队列");
        place(root, tq, toolX, tY, tH, tH);
        final IconView tl = icon(ctx, "music-note", C_TEXT_DIM, 0, 18f, 18f, "lyric", "歌词");
        place(root, tl, toolX + tH, tY, tH, tH);
        final IconView ts = icon(ctx, "settings", C_TEXT_DIM, 0, 18f, 18f, "settings.open", "设置");
        place(root, ts, toolX + tH * 2, tY, tH, tH);

        // 歌词区：音量条省下的高度 + 去掉额外"歌词"标题行，预算从 3 行提高到约 4 行
        // （28dp/行）；只在没有打开歌词滑层时构建（ROLE_LYRIC_BODY 只能有一个）。
        final int lyricsTop = ry + D(ctx, 192f);
        final int listBottom = ry + rh;
        final boolean showBaseLyrics = state == null || !state.lyricPageOpen;
        if (showBaseLyrics && listBottom - lyricsTop > D(ctx, 40f)) {
            final ComponentFactory.LyricView lv = new ComponentFactory.LyricView(ctx, state);
            lv.setShowStamps(true);
            place(root, lv, rx, lyricsTop, rw,
                    Math.max(D(ctx, 20f), listBottom - lyricsTop));
            out.register(PanelView.ROLE_LYRIC_BODY, lv);
        }
    }

    // ------------------------------------------------------------------
    // 音乐库（Station 左栏）
    // ------------------------------------------------------------------

    private static View libraryTab(final Context ctx, String text, boolean selected,
                                   final String action, int w, int h) {
        final FrameLayout tab = new FrameLayout(ctx);
        final TextView tv = label(ctx, text, 11.5f, selected ? C_TEXT : C_TEXT_MUTED, selected);
        tv.setGravity(Gravity.CENTER);
        tab.addView(tv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        click(tab, action);
        return tab;
    }

    private static void buildLibrary(final Context ctx, final FrameLayout root,
                                     final FrameLayout lib, final PanelView out,
                                     final FormState.Form form, final UiState state,
                                     int libW, int libH) {
        final int pad = D(ctx, 10f);
        final int innerW = Math.max(1, libW - pad * 2);
        final boolean queue = state != null && state.queueView;
        final boolean mine = state != null && state.minePageOpen && !queue;
        final int tabW = Math.max(D(ctx, 40f), innerW / 4);
        final int tabH = D(ctx, 44f);
        final int curTab = UiShell.sCurTab;
        final String[] labels = {"搜索", "发现", "收藏", "我的"};
        final String[] actions = {"tab=0", "tab=1", "tab=3", "mine.open"};

        // 四个页签永驻左栏顶部：搜索/发现/收藏/我的不参与任何内容翻转，
        // 队列与「我的」也在同一排页签下显示内容（队列时无页签高亮）。
        int selIdx = -1;
        for (int i = 0; i < 4; i++) {
            final boolean sel = !queue && (mine ? (i == 3)
                    : (i == 0 && curTab == 0) || (i == 1 && curTab == 1)
                    || (i == 2 && curTab == 3));
            if (sel) selIdx = i;
            final View tab = libraryTab(ctx, labels[i], sel, actions[i], tabW, tabH);
            addChild(lib, tab, pad + i * tabW, pad, tabW, tabH);
        }
        if (selIdx >= 0) {
            // 单一指示条：切换时从旧页签滑到新页签；页签本身原地不动。
            final int lineW = D(ctx, 26f);
            final int lineH = D(ctx, 2f);
            final View line = new View(ctx);
            line.setBackground(bg(C_ACCENT, D(ctx, 1f)));
            final int lineX = pad + selIdx * tabW + (tabW - lineW) / 2;
            final int lineY = pad + tabH - D(ctx, 6f);
            if (sPrevLibSel >= 0 && sPrevLibSel != selIdx) {
                line.setTranslationX((sPrevLibSel - selIdx) * (float) tabW);
                line.post(new Runnable() {
                    @Override
                    public void run() {
                        line.animate().translationX(0f).setDuration(220L)
                                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.4f))
                                .start();
                    }
                });
            }
            addChild(lib, line, lineX, lineY, lineW, lineH);
            sPrevLibSel = selIdx;
        }
        int contentTop = pad + tabH + D(ctx, 6f);

        if (queue) {
            // 队列内容也在常驻页签下方：保留 44dp 返回行 + 标题，列表仍留够 4 行。
            final IconView back = new IconView(ctx, "chevron-left", C_TEXT_DIM, 0, D(ctx, 16f));
            click(back, "queue");
            back.setContentDescription(Lang.t("返回"));
            addChild(lib, back, pad, contentTop, D(ctx, 44f), D(ctx, 44f));
            final TextView head = label(ctx, "播放队列", 15f, C_TEXT, true);
            head.setGravity(Gravity.CENTER_VERTICAL);
            addChild(lib, head, pad + D(ctx, 50f), contentTop,
                    Math.max(D(ctx, 40f), innerW - D(ctx, 50f)), D(ctx, 44f));
            contentTop += D(ctx, 44f) + D(ctx, 4f);
        }

        if (mine) {
            buildMineContent(ctx, out, lib, state, pad, contentTop,
                    innerW, Math.max(D(ctx, 80f), libH - contentTop - pad));
            return;
        }

        if (!queue) {
            if (curTab == 0) {
                // 搜索行：左侧搜索图标按钮 + EditText；键盘 Enter/搜索键或图标都能触发。
                final int rowH = D(ctx, 44f);
                final LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setBackground(bg(C_FIELD, D(ctx, 10f)));
                final IconView si = new IconView(ctx, "search", C_TEXT_MUTED, 0, D(ctx, 15f));
                click(si, "search");
                si.setContentDescription(Lang.t("搜索"));
                row.addView(si, new LinearLayout.LayoutParams(D(ctx, 44f), D(ctx, 44f)));
                final EditText box = new EditText(ctx);
                box.setSingleLine(true);
                box.setHint(Lang.t("搜索歌曲"));
                box.setHintTextColor(C_TEXT_MUTED);
                box.setTextColor(C_TEXT);
                box.setTextSize(TypedValue.COMPLEX_UNIT_PX, SP(ctx, 14f));
                box.setIncludeFontPadding(false);
                box.setPadding(0, 0, D(ctx, 8f), 0);
                box.setBackground(null);
                box.setGravity(Gravity.CENTER_VERTICAL);
                box.setFocusable(true);
                box.setFocusableInTouchMode(true);
                box.setCursorVisible(true);
                box.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
                box.setInputType(EditorInfo.TYPE_CLASS_TEXT);
                if (state != null && state.keyword != null && state.keyword.length() > 0) {
                    box.setText(state.keyword);
                }
                box.setOnEditorActionListener(new TextView.OnEditorActionListener() {
                    @Override
                    public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                        if (actionId == EditorInfo.IME_ACTION_SEARCH
                                || actionId == EditorInfo.IME_ACTION_DONE
                                || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                            UiShell.dispatchAction("search");
                            try {
                                InputMethodManager imm = (InputMethodManager)
                                        ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
                                if (imm != null) imm.hideSoftInputFromWindow(box.getWindowToken(), 0);
                            } catch (Throwable ignored) {
                            }
                            return true;
                        }
                        return false;
                    }
                });
                box.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        box.requestFocus();
                        try {
                            InputMethodManager imm = (InputMethodManager)
                                    ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
                            if (imm != null) imm.showSoftInput(box, 0);
                        } catch (Throwable ignored) {
                        }
                    }
                });
                row.addView(box, new LinearLayout.LayoutParams(0, D(ctx, 44f), 1f));
                addChild(lib, row, pad, contentTop, innerW, rowH);
                out.register(PanelView.ROLE_SEARCH, box);
                contentTop += rowH + D(ctx, 6f);
            } else if (curTab == 1 && state != null && state.recTabs != null
                    && state.recTabs.length > 0) {
                // 6.7.0：页签栏改成可横向滑动，能塞更多页签（推荐歌单等）
                final android.widget.HorizontalScrollView hsv =
                        new android.widget.HorizontalScrollView(ctx);
                hsv.setHorizontalScrollBarEnabled(false);
                hsv.setOverScrollMode(View.OVER_SCROLL_NEVER);
                final LinearLayout tabs = new LinearLayout(ctx);
                tabs.setOrientation(LinearLayout.HORIZONTAL);
                tabs.setGravity(Gravity.CENTER_VERTICAL);
                for (int ti = 0; ti < state.recTabs.length; ti++) {
                    final boolean on = ti == state.recTab;
                    // 6.7.37：页签跑马灯 = 自绘 View（不依赖 TextView 的 layout / scrollX）
                    final TabMarqueeView tab = new TabMarqueeView(ctx,
                            Lang.t(state.recTabs[ti] == null ? "" : state.recTabs[ti]),
                            11f, on ? C_ACCENT : C_TEXT_MUTED, on);
                    click(tab, "subtab=" + ti);
                    tabs.addView(tab, new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, D(ctx, 24f)));
                }
                hsv.addView(tabs, new android.widget.FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, D(ctx, 24f)));
                if (state.sourceIndex != 3) {
                    // 6.7.18：所有源都在分栏左侧放一个「更多」按钮，点开把 4 个 FM 档 + 全部推荐歌单铺到列表区
                    final LinearLayout row = new LinearLayout(ctx);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    final TextView more = label(ctx, state.recMoreOn ? "收起" : "更多", 11f,
                            state.recMoreOn ? C_ACCENT : C_TEXT_MUTED, state.recMoreOn);
                    more.setGravity(Gravity.CENTER);
                    more.setPadding(D(ctx, 10f), 0, D(ctx, 10f), 0);
                    click(more, "recomore");
                    row.addView(more, new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, D(ctx, 24f)));
                    row.addView(hsv, new LinearLayout.LayoutParams(0, D(ctx, 24f), 1f));
                    addChild(lib, row, pad, contentTop, innerW, D(ctx, 24f));
                } else {
                    addChild(lib, hsv, pad, contentTop, innerW, D(ctx, 24f));
                }
                contentTop += D(ctx, 24f) + D(ctx, 4f);
            }
        }

        final int listH = Math.max(D(ctx, 40f), libH - contentTop - pad);
        final View list = ComponentFactory.list(ctx);
        addChild(lib, list, pad, contentTop, innerW, listH);
        out.register(PanelView.ROLE_LIST, list);
    }

    private static void buildMineContent(Context ctx, PanelView out, FrameLayout lib,
                                         UiState state, int x, int y, int w, int h) {
        final FrameLayout mine = new FrameLayout(ctx);
        addChild(lib, mine, x, y, w, h);

        // 账号行
        final LinearLayout accRow = new LinearLayout(ctx);
        accRow.setOrientation(LinearLayout.HORIZONTAL);
        accRow.setGravity(Gravity.CENTER_VERTICAL);
        final IconView avatar = new IconView(ctx, "user-circle", C_TEXT_DIM, 0, D(ctx, 22f));
        avatar.setClickable(false);
        accRow.addView(avatar, new LinearLayout.LayoutParams(D(ctx, 22f), D(ctx, 22f)));
        final String accText = state != null && state.loggedIn
                ? (state.accountLabel != null && state.accountLabel.length() > 0
                        ? state.accountLabel : "已登录")
                : "未登录";
        final TextView acc = label(ctx, accText, 13f,
                state != null && state.loggedIn ? C_TEXT : C_TEXT_DIM, true);
        final LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        al.leftMargin = D(ctx, 8f);
        accRow.addView(acc, al);
        final TextView manage = label(ctx, "账号管理", 11f, C_ACCENT, true);
        manage.setGravity(Gravity.CENTER);
        manage.setPadding(D(ctx, 10f), 0, D(ctx, 10f), 0);
        manage.setBackground(bg(mix(C_RAISE, C_ACCENT, 0.18f), D(ctx, 10f)));
        manage.setContentDescription(Lang.t("管理全部音源账号"));
        click(manage, "accountpage.open");
        final LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, D(ctx, 26f));
        ml.leftMargin = D(ctx, 6f);
        accRow.addView(manage, ml);
        click(accRow, "accountpage.open");
        addChild(mine, accRow, 0, 0, w, D(ctx, 30f));
        out.register(PanelView.ROLE_ACCOUNT, acc);

        // 6.5.20：收藏位置（每个音源各自一份）——从设置页搬到这里，点一下弹出歌单列表。
        final boolean localSrc = state != null && state.sourceIndex == 3;
        final String fpl = state == null || state.favPosLabel == null || state.favPosLabel.isEmpty()
                ? "我喜欢" : state.favPosLabel;
        // 6.5.95：本地音源时这一行变成「本地目录」入口（SAF 文件夹选择器）
        final TextView favRow = marqueeLabelRaw(ctx, localSrc ? "本地目录：点此添加" : "收藏位置：" + fpl,
                12f, C_TEXT_DIM, false);
        favRow.setGravity(Gravity.CENTER_VERTICAL);
        favRow.setPadding(D(ctx, 10f), 0, D(ctx, 10f), 0);
        favRow.setBackground(bg(C_FIELD, D(ctx, 10f)));
        favRow.setSingleLine(true);
        click(favRow, localSrc ? "localpage.open" : "favpos.pick");   // 6.7.35：本地源改成打开目录管理页
        addChild(mine, favRow, 0, D(ctx, 34f), w, D(ctx, 30f));

        final boolean logged = state != null && state.loggedIn;
        if (!logged) {
            final int btnY = D(ctx, 68f);
            final TextView login = label(ctx,
                    state == null ? "扫码登录" : state.loginLabel(), 12f, C_ACCENT_INK, true);
            login.setGravity(Gravity.CENTER);
            login.setPadding(D(ctx, 10f), 0, D(ctx, 10f), 0);
            login.setBackground(bg(C_ACCENT, D(ctx, 10f)));
            click(login, "login.qr");
            addChild(mine, login, 0, btnY, w, D(ctx, 44f));
            out.register(PanelView.ROLE_LOGIN, login);

            final TextView status = label(ctx, state == null ? "" : state.qrStatus,
                    11f, C_TEXT_DIM, false);
            status.setGravity(Gravity.CENTER_VERTICAL);
            final int stY = btnY + D(ctx, 48f);
            addChild(mine, status, 0, stY, w, D(ctx, 20f));
            out.register(PanelView.ROLE_QR_STATUS, status);

            // 6.5.37：只有扫码登录的源（0 酷狗概念版 / 1 酷狗）才画二维码区。
            // 网易云 2 / QQ 4 / Spotify 5 / YouTube Music 6 都是网页登录，
            // 以前还给它们画一块白色的二维码方块（还能点开放大），看着莫名其妙。
            if (state != null && (state.sourceIndex == 0 || state.sourceIndex == 1)) {
                final int qrY = stY + D(ctx, 24f);
                final int side = Math.max(D(ctx, 64f), Math.min(w, h - qrY));
                final View qr = ComponentFactory.qrView(ctx);
                qr.setBackground(bg(0xFFF3EAD9, D(ctx, 12f)));
                qr.setClickable(true);
                qr.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View ignored) {
                        UiShell.toggleQrZoom();
                    }
                });
                addChild(mine, qr, Math.max(0, (w - side) / 2), qrY, side, side);
                out.register(PanelView.ROLE_QR, qr);
            }
        } else {
            final int btnY = D(ctx, 68f);
            int nextY = btnY;
            if (state.sourceIndex == 0) {
                final TextView vip = label(ctx, "领取今日会员", 12f, C_ACCENT_INK, true);
                vip.setGravity(Gravity.CENTER);
                vip.setBackground(bg(C_ACCENT, D(ctx, 10f)));
                click(vip, "vip.claim");
                addChild(mine, vip, 0, btnY, w, D(ctx, 44f));
                nextY += D(ctx, 50f);
            }
            final TextView vm = label(ctx,
                    state.vipMsg == null || state.vipMsg.length() == 0 ? " " : state.vipMsg,
                    11f, C_TEXT_DIM, false);
            vm.setGravity(Gravity.CENTER_VERTICAL);
            addChild(mine, vm, 0, nextY, w, D(ctx, 24f));
            out.register(PanelView.ROLE_VIP_MSG, vm);
        }
    }

    // ------------------------------------------------------------------
    // 面板内滑层（设置 / 3D / 歌源 / 歌词）
    // ------------------------------------------------------------------

    private static void addSheets(final Context ctx, final FrameLayout root, final PanelView out,
                                  final FormState.Form form, final UiState state,
                                  int pw, int ph) {
        if (state == null) {
            sLastSheetKind = null;
            return;
        }
        String kind = null;
        if (state.queuePageOpen) kind = "queue";
        else if (state.queueAddOpen) kind = "queue-add";
        else if (state.worldPageOpen) kind = "world";
        else if (state.floatPageOpen) kind = "float";
        else if (state.audioPageOpen) kind = "audio";
        else if (state.localPageOpen) kind = "local";
        else if (state.accountsPageOpen) kind = "accounts";
        else if (state.settingsPageOpen) kind = "settings";
        else if (state.sourcePickerOpen) kind = "source";
        else if (state.favPosSheetOpen) kind = "favpos";
        else if (state.lyricPageOpen) kind = "lyrics";
        if (kind == null) {
            sLastSheetKind = null;
            sQueueSheetLastView = -2;
            return;
        }
        if (!"queue".equals(kind)) {
            sQueueSheetLastView = -2;
        }
        // 同一滑层因语言/取色/数值更新重建时不重播「从右侧滑入」；真正从关闭到打开
        // 或切换到另一个滑层时才做展开动画。
        final String prevKind = sLastSheetKind;
        final boolean animateIn = !kind.equals(sLastSheetKind);
        sLastSheetKind = kind;
        addSheet(ctx, root, out, form, state, pw, ph, kind, animateIn, prevKind);
    }

    /** 滑层遮罩：单独记录卡片，用于滑层区域透明度（与主内容区分开）。 */
    static final class SheetOverlay extends FrameLayout {
        View card;
        SheetOverlay(Context c) { super(c); }
    }

    static boolean isSheetOverlay(View v) { return v instanceof SheetOverlay; }

    /** 滑层区域只调卡片内容 alpha；遮罩仍负责把底下内容压暗。 */
    static void applySheetAlpha(View v, float alpha) {
        if (!(v instanceof SheetOverlay)) return;
        final SheetOverlay o = (SheetOverlay) v;
        final float a = Math.max(0f, Math.min(1f, alpha));
        // 只动滑层卡片本身；遮罩/面板外区域绝不跟随滑层透明度变化。
        if (o.card != null) o.card.setAlpha(a);
    }

    private static boolean isSettingsSurface(String k) {
        return "settings".equals(k) || "world".equals(k) || "audio".equals(k)
                || "float".equals(k) || "accounts".equals(k) || "source".equals(k);
    }

    private static boolean isSettingsSubpage(String k) {
        return isSettingsSurface(k) && !"settings".equals(k);
    }

    private static void addSheet(final Context ctx, final FrameLayout root, final PanelView out,
                                 final FormState.Form form, final UiState state,
                                 int pw, int ph, final String kind, final boolean animateIn,
                                 final String prevKind) {
        final boolean queueStyle = "queue".equals(kind) || "queue-add".equals(kind)
                || "world".equals(kind) || "audio".equals(kind)
                || "accounts".equals(kind) || "float".equals(kind)
                || "source".equals(kind);
        final boolean settingsFlow = prevKind != null && !prevKind.equals(kind)
                && isSettingsSurface(prevKind) && isSettingsSurface(kind);
        final boolean returnToSettings = state != null && state.settingsPageOpen
                && isSettingsSubpage(kind);
        final SheetOverlay overlay = new SheetOverlay(ctx);
        overlay.setBackground(bg(0x99000000, D(ctx, form == FormState.Form.Bar ? 26f : 20f)));
        overlay.setClickable(true);

        final int cardW = Math.min(D(ctx, 360f), Math.max(D(ctx, 200f), pw - D(ctx, 24f)));
        final int cardH = Math.max(D(ctx, 120f), ph - D(ctx, 16f));
        final LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(bgStroke(0xFF1B1611, D(ctx, 16f), C_LINE, D(ctx, 0.8f)));
        card.setClickable(true);
        final FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(cardW, cardH,
                Gravity.END | Gravity.TOP);
        clp.rightMargin = D(ctx, 8f);
        clp.topMargin = D(ctx, 8f);
        overlay.addView(card, clp);
        overlay.card = card;

        String title;
        String closeAction;
        String closeIcon;
        if ("world".equals(kind)) {
            title = "3D 歌词设置";
            closeAction = "worldpage.close";
            closeIcon = "chevron-left";
        } else if ("float".equals(kind)) {
            title = "悬浮歌词";
            closeAction = "floatpage.close";
            closeIcon = "chevron-left";
        } else if ("audio".equals(kind)) {
            title = "音效与混音";
            closeAction = "audiopage.close";
            closeIcon = "chevron-left";
        } else if ("accounts".equals(kind)) {
            title = "账号管理";
            closeAction = "accountpage.close";
            closeIcon = "chevron-left";
        } else if ("settings".equals(kind)) {
            title = "设置";
            closeAction = "settings.close";
            closeIcon = "close";
        } else if ("source".equals(kind)) {
            title = "选择音源";
            closeAction = "source.open";
            closeIcon = "close";
        } else if ("favpos".equals(kind)) {
            title = "收藏到哪个歌单";
            closeAction = "favpos.close";
            closeIcon = "close";
        } else if ("queue".equals(kind)) {
            title = (state.queueViewIdx >= 0 && state.queueViewIdx < state.queueNames.length)
                    ? state.queueNames[state.queueViewIdx] : "播放队列";
            closeAction = "qlist.close";
            closeIcon = "close";
        } else if ("queue-add".equals(kind)) {
            title = "添加至";
            closeAction = "qlist.add.close";
            closeIcon = "close";
        } else {
            title = "歌词";
            closeAction = "lyric";
            closeIcon = "close";
        }
        final String actionOnClose = closeAction;

        final LinearLayout head = new LinearLayout(ctx);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(D(ctx, 16f), D(ctx, 6f), D(ctx, 4f), 0);
        final TextView htv = label(ctx, title, 15f, C_TEXT, true);
        if ("queue".equals(kind) && state != null && state.queueViewIdx >= 0
                && state.queueViewIdx < state.queueNames.length) {
            htv.setText(state.queueNames[state.queueViewIdx]);
        }
        htv.setSingleLine(true);
        htv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        head.addView(htv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        if ("lyrics".equals(kind)) {
            final IconView tr = new IconView(ctx, "translate",
                    state != null && state.lyricTransOn ? C_ACCENT : C_TEXT_DIM, 0, D(ctx, 18f));
            tr.setClickable(true);
            tr.setContentDescription(Lang.t("翻译"));
            click(tr, "lyric.trans.toggle");
            pressAnim(tr);
            head.addView(tr, new LinearLayout.LayoutParams(D(ctx, 44f), D(ctx, 44f)));
            final IconView ro = new IconView(ctx, "romanization",
                    state != null && state.lyricRomaOn ? C_ACCENT : C_TEXT_DIM, 0, D(ctx, 18f));
            ro.setClickable(true);
            ro.setContentDescription(Lang.t("罗马音"));
            click(ro, "lyric.roma.toggle");
            pressAnim(ro);
            head.addView(ro, new LinearLayout.LayoutParams(D(ctx, 44f), D(ctx, 44f)));
        }
        final IconView close = new IconView(ctx, closeIcon, C_TEXT_DIM, 0, D(ctx, 18f));
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View ignored) {
                if (returnToSettings) UiShell.dispatchAction(actionOnClose);
                else closeSheetAnimated(overlay, card, actionOnClose, queueStyle);
            }
        });
        close.setClickable(true);
        pressAnim(close);
        close.setContentDescription(Lang.t("关闭"));
        head.addView(close, new LinearLayout.LayoutParams(D(ctx, 44f), D(ctx, 44f)));
        card.addView(head, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 48f)));

        if ("lyrics".equals(kind)) {
            final ComponentFactory.LyricView lv = new ComponentFactory.LyricView(ctx, state);
            lv.setSeekMode(true);
            final LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
            llp.leftMargin = D(ctx, 16f);
            llp.rightMargin = D(ctx, 16f);
            llp.topMargin = D(ctx, 6f);
            llp.bottomMargin = D(ctx, 14f);
            card.addView(lv, llp);
            out.register(PanelView.ROLE_LYRIC_BODY, lv);
        } else {
            final ScrollView sv = new ScrollView(ctx);
            sv.setVerticalScrollBarEnabled(false);
            sv.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
            sv.setFillViewport(true);
            final LinearLayout body = new LinearLayout(ctx);
            body.setOrientation(LinearLayout.VERTICAL);
            body.setPadding(D(ctx, 14f), D(ctx, 4f), D(ctx, 14f), D(ctx, 14f));
            sv.addView(body, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            card.addView(sv, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            final int restoreY = animateIn ? 0 : sSheetScrollY;
            if (animateIn) sSheetScrollY = 0;
            sSheetScrollView = sv;
            sv.getViewTreeObserver().addOnScrollChangedListener(
                    new android.view.ViewTreeObserver.OnScrollChangedListener() {
                @Override public void onScrollChanged() {
                    if (sSheetScrollView == sv) sSheetScrollY = sv.getScrollY();
                }
            });
            if (restoreY > 0) {
                sv.post(new Runnable() {
                    @Override public void run() { sv.scrollTo(0, restoreY); }
                });
            }
            if ("settings".equals(kind)) {
                fillSettingsSheet(ctx, body, state);
            } else if ("world".equals(kind)) {
                fillWorldSheet(ctx, body, state);
            } else if ("source".equals(kind)) {
                fillSourceSheet(ctx, body, state);
            } else if ("queue".equals(kind)) {
                fillQueueSheet(ctx, body, state);
            } else if ("queue-add".equals(kind)) {
                fillQueueAddSheet(ctx, body, state);
            } else if ("float".equals(kind)) {
                fillFloatSheet(ctx, body, state);
            } else if ("audio".equals(kind)) {
                fillAudioSheet(ctx, body, state);
            } else if ("accounts".equals(kind)) {
                fillAccountsSheet(ctx, body, state);
            } else if ("local".equals(kind)) {
                fillLocalSheet(ctx, body, state);
            } else if ("favpos".equals(kind)) {
                fillFavPosSheet(ctx, body, state);
            }
            if ("queue".equals(kind)) {
                final int qv = state.queueViewIdx;
                final boolean animateView = sQueueSheetLastView != -2 && sQueueSheetLastView != qv;
                sQueueSheetLastView = qv;
                if (animateView) {
                    // 队列列表 ↔ 队列歌曲列表：内容视口轻滑+淡入（标题、返回行和页签不跟着动）。
                    animateContentSlide(sv, D(ctx, qv >= 0 ? 16f : -16f));
                }
            }
            if (settingsFlow) {
                // 与队列面板点 Default 进入子页相同：标题/卡片不动，只让内容视口轻滑+淡入。
                animateContentSlide(sv, D(ctx, isSettingsSubpage(kind) ? 16f : -16f));
            }
        }

        overlay.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View ignored) {
                if (returnToSettings) UiShell.dispatchAction(actionOnClose);
                else closeSheetAnimated(overlay, card, actionOnClose, queueStyle);
            }
        });
        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View ignored) {
                // 吸收卡片内部空白处的点击，避免误关滑层
            }
        });
        root.addView(overlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (animateIn) {
            if (settingsFlow) {
                overlay.setAlpha(1f);
                card.setTranslationX(0f);
            } else if (queueStyle) {
                animateQueueSheetIn(overlay, card, cardW);
            } else {
                animateSheetIn(overlay, card, cardW);
            }
        } else {
            overlay.setAlpha(1f);
            card.setTranslationX(0f);
        }
    }

    private static String b64Name(String s) {
        try {
            return android.util.Base64.encodeToString((s == null ? "" : s).getBytes("UTF-8"),
                    android.util.Base64.NO_WRAP);
        } catch (Throwable t) {
            return "";
        }
    }

    private static String[] splitQueueLabel(String raw) {
        String title = raw == null ? "" : raw;
        String sub = "";
        final int dash = title.indexOf(" — ");
        if (dash >= 0) {
            final String rest = title.substring(dash + 3);
            title = title.substring(0, dash);
            sub = rest;
        } else {
            final int dot = title.indexOf(" · ");
            if (dot >= 0) {
                sub = title.substring(dot + 3);
                title = title.substring(0, dot);
            }
        }
        return new String[]{title, sub};
    }

    private static String queueRowLabel(String s) {
        final String[] p = splitQueueLabel(s);
        return p[0];
    }

    /** 队列面板：列表层（新建/改名/删除）或某个队列的歌曲层（播放/删除，带音源图标）。 */
    /** 播放列表：就是当前播放队列（点歌时整表复制进来的），无名、不可新建。 */
    private static void fillQueueSheet(final Context ctx, final LinearLayout body, final UiState state) {
        // 6.5.20：滑层内容不再拿左栏显示列表（state.queue），改读后端单独推的
        // playlistRows（= 当前播放队列 T）。
        final String[] q = state == null ? new String[0] : state.playlistRows;
        if (q == null || q.length == 0) {
            addQueueHint(ctx, body, "播放列表是空的：点一首歌就会把整张列表建进来");
            return;
        }
        View hiRow = null;
        for (int i = 0; i < q.length; i++) {
            final int idx = i;
            final LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(D(ctx, 8f), 0, D(ctx, 4f), 0);
            row.setBackground(bg(i == state.playlistIndex ? mix(C_FIELD, C_ACCENT, 0.16f)
                    : C_FIELD, D(ctx, 10f)));
            final TextView no = label(ctx, String.valueOf(i + 1), 11f,
                    i == state.playlistIndex ? C_ACCENT : C_TEXT_MUTED, i == state.playlistIndex);
            no.setGravity(Gravity.CENTER);
            row.addView(no, new LinearLayout.LayoutParams(D(ctx, 24f), D(ctx, 44f)));
            final String[] parts = splitQueueLabel(q[i]);
            final LinearLayout col = new LinearLayout(ctx);
            col.setOrientation(LinearLayout.VERTICAL);
            final TextView t1 = marqueeLabelRaw(ctx, parts[0], 12.5f, C_TEXT, true);
            t1.setSingleLine(true);
            col.addView(t1, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            if (parts[1] != null && parts[1].length() > 0) {
                final TextView t2 = labelRaw(ctx, parts[1], 10.5f, C_TEXT_DIM, false);
                t2.setSingleLine(true);
                t2.setEllipsize(android.text.TextUtils.TruncateAt.END);
                col.addView(t2, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            clickRun(row, new Runnable() {
                @Override public void run() { UiShell.dispatchAction("playlist.play=" + idx); }
            });
            final LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 52f));
            rlp.bottomMargin = D(ctx, 5f);
            body.addView(row, rlp);
            if (i == state.playlistIndex) hiRow = row;
        }
        // 6.5.19：播放列表打开时把正在播放那一行滚进可视区（之前只高亮不定位）。
        if (hiRow != null) {
            final View tr = hiRow;
            body.post(new Runnable() {
                @Override public void run() {
                    final ScrollView sv = sSheetScrollView;
                    if (sv == null) return;
                    final int viewH = sv.getHeight();
                    if (viewH <= 0) return;
                    final int top = tr.getTop();
                    final int bottom = top + tr.getHeight();
                    final int sy = sv.getScrollY();
                    if (top < sy) {
                        sv.smoothScrollTo(0, Math.max(0, top - D(ctx, 8f)));
                    } else if (bottom > sy + viewH) {
                        sv.smoothScrollTo(0, Math.max(0, bottom - viewH + D(ctx, 8f)));
                    }
                }
            });
        }
    }

    /** 收藏位置：我喜欢 + 当前音源的歌单目录，点一行就是选它。6.5.20 */
    private static void fillFavPosSheet(final Context ctx, final LinearLayout body, final UiState state) {
        final String[] names = state == null ? new String[0] : state.favPickNames;
        if (names == null || names.length == 0) {
            final String err = state == null || state.favPickError == null ? "" : state.favPickError;
            if (!err.isEmpty()) {
                addQueueHint(ctx, body, err);
                final LinearLayout retry = new LinearLayout(ctx);
                retry.setGravity(Gravity.CENTER_VERTICAL);
                retry.setPadding(D(ctx, 12f), 0, D(ctx, 8f), 0);
                retry.setBackground(bg(mix(C_FIELD, C_ACCENT, 0.16f), D(ctx, 10f)));
                retry.addView(labelRaw(ctx, "点击重新加载", 13f, C_ACCENT, true),
                        new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                click(retry, "favpos.retry");
                final LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 44f));
                body.addView(retry, rlp);
            } else {
                addQueueHint(ctx, body, "正在加载歌单…");
            }
            return;
        }
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            final boolean sel = i == state.favPickCur;
            final LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(D(ctx, 12f), 0, D(ctx, 8f), 0);
            row.setBackground(bg(sel ? mix(C_FIELD, C_ACCENT, 0.16f) : C_FIELD, D(ctx, 10f)));
            final TextView name = marqueeLabelRaw(ctx, names[i] == null ? "" : names[i], 13f,
                    sel ? C_ACCENT : C_TEXT, sel);
            name.setSingleLine(true);
            row.addView(name, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            if (sel) {
                final IconView chk = new IconView(ctx, "check", C_ACCENT, 0, D(ctx, 16f));
                chk.setClickable(false);
                row.addView(chk, new LinearLayout.LayoutParams(D(ctx, 16f), D(ctx, 16f)));
            }
            click(row, "favpos.set=" + idx);
            final LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 48f));
            rlp.bottomMargin = D(ctx, 4f);
            body.addView(row, rlp);
        }
    }

    private static void fillQueueAddSheet(final Context ctx, final LinearLayout body, final UiState state) {
        addQueueHint(ctx, body, "选择一个队列加入");
        if (state.queueNames.length == 0) {
            addQueueHint(ctx, body, "暂无队列");
            return;
        }
        for (int i = 0; i < state.queueNames.length; i++) {
            final int qi = i;
            final LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(D(ctx, 12f), 0, D(ctx, 6f), 0);
            row.setBackground(bg(C_FIELD, D(ctx, 10f)));
            final TextView name = labelRaw(ctx, state.queueNames[i], 13f, C_TEXT, true);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            final IconView chev = new IconView(ctx, "chevron-right", C_TEXT_DIM, 0, D(ctx, 16f));
            chev.setClickable(false);
            row.addView(chev, new LinearLayout.LayoutParams(D(ctx, 40f), D(ctx, 44f)));
            clickRun(row, new Runnable() {
                @Override public void run() { UiShell.queueAddPick(qi); }
            });
            final LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 48f));
            rlp.bottomMargin = D(ctx, 6f);
            body.addView(row, rlp);
        }
    }

    private static void addQueueHint(Context ctx, LinearLayout body, String text) {
        final TextView tv = label(ctx, text, 11.5f, C_TEXT_MUTED, false);
        tv.setPadding(D(ctx, 4f), D(ctx, 6f), D(ctx, 4f), D(ctx, 8f));
        body.addView(tv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    /** 队列面板从右缘展开：比普通滑层多一个轻微横向放大，强调“展开”。 */
    /** 队列列表↔歌曲层 与 设置→3D等子页 共用同一内容动画参数（190ms / ±16dp）。 */
    private static void animateContentSlide(final View sv, final float dx) {
        sv.setAlpha(0f);
        sv.setTranslationX(dx);
        sv.animate().alpha(1f).translationX(0f).setDuration(190L)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.5f))
                .start();
    }

    private static void animateQueueSheetIn(final FrameLayout overlay, final View card, final int cardW) {
        overlay.setAlpha(0f);
        card.setTranslationX(cardW);
        card.setPivotX(cardW);
        card.setScaleX(0.92f);
        overlay.post(new Runnable() {
            @Override
            public void run() {
                final android.view.animation.DecelerateInterpolator dec =
                        new android.view.animation.DecelerateInterpolator(1.5f);
                overlay.animate().alpha(1f).setDuration(170).setInterpolator(dec).start();
                card.animate().translationX(0f).scaleX(1f).setDuration(240)
                        .setInterpolator(dec).start();
            }
        });
    }

    private static void animateSheetIn(final FrameLayout overlay, final View card, final int cardW) {
        overlay.setAlpha(0f);
        card.setTranslationX(cardW);
        overlay.post(new Runnable() {
            @Override
            public void run() {
                final android.view.animation.DecelerateInterpolator dec =
                        new android.view.animation.DecelerateInterpolator(1.6f);
                overlay.animate().alpha(1f).setDuration(180).setInterpolator(dec).start();
                card.animate().translationX(0f).setDuration(220).setInterpolator(dec).start();
            }
        });
    }

    private static void closeSheetAnimated(final FrameLayout overlay, final View card,
                                            final String action, final boolean queueStyle) {
        if (overlay == null) {
            UiShell.dispatchAction(action);
            return;
        }
        if (Boolean.TRUE.equals(overlay.getTag())) return;
        overlay.setTag(Boolean.TRUE);
        final int w = card != null && card.getWidth() > 0 ? card.getWidth()
                : D(overlay.getContext(), 300f);
        final android.view.animation.DecelerateInterpolator dec =
                new android.view.animation.DecelerateInterpolator(queueStyle ? 1.5f : 1.6f);
        final int closeMs = queueStyle ? 200 : 150;
        if (card != null) {
            if (queueStyle) {
                card.setPivotX(w);
                card.animate().translationX(w).scaleX(0.92f).setDuration(closeMs)
                        .setInterpolator(dec).start();
            } else {
                card.animate().translationX(w).setDuration(closeMs)
                        .setInterpolator(dec).start();
            }
        }
        overlay.animate().alpha(0f).setDuration(closeMs).setInterpolator(dec).start();
        overlay.postDelayed(new Runnable() {
            @Override
            public void run() {
                UiShell.dispatchAction(action);
            }
        }, closeMs);
    }

    /** 可折叠分组：返回内容容器，标题行负责展开/收起。 */
    private static LinearLayout addCollapsibleGroup(LinearLayout parent, final Context ctx,
                                                    final String key, String title,
                                                    boolean defaultCollapsed) {
        final boolean collapsed = sCollapsedGroups.containsKey(key)
                ? sCollapsedGroups.get(key) : defaultCollapsed;
        final LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        final TextView tv = label(ctx, title, 11f, C_TEXT_MUTED, true);
        header.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        final IconView chev = new IconView(ctx,
                collapsed ? "chevron-right" : "chevron-down",
                C_TEXT_MUTED, 0, D(ctx, 14f));
        chev.setClickable(false);
        header.addView(chev, new LinearLayout.LayoutParams(D(ctx, 16f), D(ctx, 16f)));
        header.setPadding(D(ctx, 2f), 0, D(ctx, 2f), 0);
        final LinearLayout content = new LinearLayout(ctx);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(D(ctx, 8f), D(ctx, 6f), D(ctx, 8f), D(ctx, 6f));
        // 展开内容的淡描边：把一组设置收进同一个视觉容器，避免归属不清。
        content.setBackground(bgStroke(0x00000000, D(ctx, 10f), C_LINE, D(ctx, 0.8f)));
        content.setVisibility(collapsed ? View.GONE : View.VISIBLE);
        final LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 30f));
        hlp.topMargin = D(ctx, 10f);
        parent.addView(header, hlp);
        parent.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        clickRun(header, new Runnable() {
            @Override public void run() {
                final ValueAnimator old = sGroupAnimators.remove(content);
                if (old != null) old.cancel();
                final boolean expanded = content.getVisibility() == View.VISIBLE;
                final boolean nowCollapsed = expanded;
                sCollapsedGroups.put(key, nowCollapsed);
                chev.setIcon(expanded ? "chevron-right" : "chevron-down");
                final int start = expanded ? content.getHeight() : 0;
                final int target;
                if (expanded) {
                    target = 0;
                } else {
                    final int width = content.getWidth() > 0 ? content.getWidth()
                            : Math.max(0, parent.getWidth() - parent.getPaddingLeft()
                                    - parent.getPaddingRight());
                    content.measure(
                            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                    target = content.getMeasuredHeight();
                    content.getLayoutParams().height = 0;
                    content.setVisibility(View.VISIBLE);
                    content.requestLayout();
                }
                final ValueAnimator anim = ValueAnimator.ofInt(start, target);
                anim.setDuration(190L);
                anim.setInterpolator(new android.view.animation.DecelerateInterpolator());
                anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                    @Override public void onAnimationUpdate(ValueAnimator a) {
                        content.getLayoutParams().height = (Integer) a.getAnimatedValue();
                        content.requestLayout();
                    }
                });
                anim.addListener(new android.animation.AnimatorListenerAdapter() {
                    @Override public void onAnimationEnd(android.animation.Animator a) {
                        sGroupAnimators.remove(content);
                        final ViewGroup.LayoutParams lp = content.getLayoutParams();
                        lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                        content.setLayoutParams(lp);
                        content.setVisibility(nowCollapsed ? View.GONE : View.VISIBLE);
                        content.requestLayout();
                    }
                });
                sGroupAnimators.put(content, anim);
                anim.start();
            }
        });
        return content;
    }

    private static void addGroupTitle(LinearLayout parent, Context ctx, String text) {
        final TextView tv = label(ctx, text, 11f, C_TEXT_MUTED, true);
        final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = D(ctx, 10f);
        lp.bottomMargin = D(ctx, 2f);
        parent.addView(tv, lp);
    }

    private static void addSwitchRow(LinearLayout parent, Context ctx, String title,
                                     String action, boolean on) {
        final LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        final TextView tv = label(ctx, title, 13f, C_TEXT, false);
        row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final ToggleSwitch sw = new ToggleSwitch(ctx, action, on);
        row.addView(sw, new LinearLayout.LayoutParams(D(ctx, 48f), D(ctx, 44f)));
        parent.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 48f)));
    }

    private static View colorSwatch(Context ctx, int color, boolean selected,
                                    final String action) {
        final FrameLayout box = new FrameLayout(ctx);
        if (selected) {
            box.setBackground(bgStroke(mix(C_RAISE, color, 0.16f), D(ctx, 16f),
                    C_ACCENT, D(ctx, 1.2f)));
        }
        final View dot = new View(ctx);
        dot.setBackground(circleBg(color));
        box.addView(dot, new FrameLayout.LayoutParams(
                D(ctx, 28f), D(ctx, 28f), Gravity.CENTER));
        click(box, action);
        return box;
    }

    private static void updateColorPreview(View preview, int hue, int sat) {
        try {
            final int seed = android.graphics.Color.HSVToColor(new float[]{
                    Math.max(0, Math.min(359, hue)),
                    Math.max(MonetPalette.MANUAL_MIN_SAT, Math.min(100, sat)) / 100f,
                    0.90f});
            preview.setBackground(bg(MonetPalette.accentForSeed(seed),
                    D(preview.getContext(), 14f)));
        } catch (Throwable ignored) {
        }
    }

    private static String choiceGroup(String action) {
        if (action.startsWith("font.")) return "font";
        if (action.startsWith("float.font")) return "float.font";
        final int eq = action == null ? -1 : action.indexOf('=');
        return eq > 0 ? action.substring(0, eq) : (action == null ? "" : action);
    }

    /** 选择行原地刷新：避免设置页整页重建造成文字闪一下。 */
    static void refreshChoiceGroup(View root, String group, String selectedAction) {
        if (root == null) return;
        final Object tag = root.getTag();
        if (tag instanceof String && ((String) tag).startsWith("choice|")) {
            final String[] p = ((String) tag).split("\\|", 3);
            if (p.length == 3 && p[1].equals(group) && root instanceof ViewGroup) {
                final ViewGroup row = (ViewGroup) root;
                final boolean sel = p[2].equals(selectedAction);
                if (row.getChildCount() > 0 && row.getChildAt(0) instanceof TextView) {
                    final TextView tv = (TextView) row.getChildAt(0);
                    tv.setTextColor(sel ? C_ACCENT : C_TEXT);
                    tv.setTypeface(android.graphics.Typeface.DEFAULT,
                            sel ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
                }
                if (row.getChildCount() > 1 && row.getChildAt(1) instanceof IconView) {
                    ((IconView) row.getChildAt(1)).setInk(sel ? C_ACCENT : C_TEXT_MUTED);
                    row.getChildAt(1).setAlpha(sel ? 1f : 0f);
                }
            }
        }
        if (root instanceof ViewGroup) {
            final ViewGroup g = (ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) refreshChoiceGroup(g.getChildAt(i), group, selectedAction);
        }
    }

    static void updateSmallModeVisibility(View root, boolean capsule) {
        if (root == null) return;
        final Object tag = root.getTag();
        if ("mode:small".equals(tag)) root.setVisibility(capsule ? View.GONE : View.VISIBLE);
        if ("mode:capsule".equals(tag)) root.setVisibility(capsule ? View.VISIBLE : View.GONE);
        if ("mode:medtime".equals(tag)) root.setVisibility(UiShell.medCollapseOn() ? View.VISIBLE : View.GONE);
        if (root instanceof ViewGroup) {
            final ViewGroup g = (ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) updateSmallModeVisibility(g.getChildAt(i), capsule);
        }
    }

    private static void addChoiceRow(LinearLayout parent, final Context ctx, String title,
                                     final String action, boolean selected) {
        final LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        final TextView tv = label(ctx, title, 13f, selected ? C_ACCENT : C_TEXT, selected);
        tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final IconView check = new IconView(ctx, "check",
                selected ? C_ACCENT : C_TEXT_MUTED, 0, D(ctx, 15f));
        check.setAlpha(selected ? 1f : 0f);
        check.setClickable(false);
        row.addView(check, new LinearLayout.LayoutParams(D(ctx, 18f), D(ctx, 18f)));
        row.setPadding(D(ctx, 2f), 0, D(ctx, 2f), 0);
        final String group = choiceGroup(action);
        row.setTag("choice|" + group + "|" + action);
        clickRun(row, new Runnable() {
            @Override public void run() {
                refreshChoiceGroup(row.getRootView(), group, action);
                UiShell.dispatchAction(action);
            }
        });
        parent.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 44f)));
    }

    private static void addActionRow(final LinearLayout parent, final Context ctx, String title,
                                     final String action) {
        final LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        final TextView tv = label(ctx, title, 13f, C_TEXT, false);
        row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final IconView chev = new IconView(ctx, "chevron-right", C_TEXT_MUTED, 0, D(ctx, 16f));
        chev.setClickable(false);
        row.addView(chev, new LinearLayout.LayoutParams(D(ctx, 16f), D(ctx, 16f)));
        row.setPadding(D(ctx, 2f), 0, D(ctx, 2f), 0);
        click(row, action);
        parent.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 48f)));
    }

    interface OpacitySetter {
        void onOpacity(int pct, boolean committed);
    }

    private static void addLayerOpacity(Context ctx, LinearLayout body, final String title,
                                        final int currentPct, final OpacitySetter setter) {
        final LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        final LinearLayout head = new LinearLayout(ctx);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        final TextView name = label(ctx, title, 13f, C_TEXT, false);
        head.addView(name, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView value = label(ctx, currentPct + "%", 12f, C_TEXT_DIM, true);
        value.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        head.addView(value, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(head, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 24f)));
        final int init = Math.round((currentPct - 35) * 100f / 65f);
        final ComponentFactory.CanvasProgress bar =
                new ComponentFactory.CanvasProgress(ctx, false, init);
        bar.setBarHeightPx(D(ctx, 4f));
        bar.setTicks(false);
        bar.setShowThumb(true);
        bar.setSeekListener(new ComponentFactory.CanvasProgress.SeekListener() {
            @Override
            public void onSeek(int percent, boolean committed) {
                final int pct = 35 + Math.round(percent * 65f / 100f);
                value.setText(pct + "%");
                setter.onOpacity(pct, committed);
            }
        });
        box.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 36f)));
        final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = D(ctx, 2f);
        lp.bottomMargin = D(ctx, 2f);
        body.addView(box, lp);
    }

    private static void fillSettingsSheet(Context ctx, LinearLayout body, final UiState state) {
        // 按常用度排序：歌词/面板/播放在前；取色、透明度、界面语言默认折叠。
        final LinearLayout lyrics = addCollapsibleGroup(body, ctx, "g.lyrics", "歌词", false);
        final LinearLayout panel = addCollapsibleGroup(body, ctx, "g.panel", "面板", false);
        final LinearLayout play = addCollapsibleGroup(body, ctx, "g.play", "播放", false);
        final LinearLayout color = addCollapsibleGroup(body, ctx, "g.color", "取色", true);
        final LinearLayout opacity = addCollapsibleGroup(body, ctx, "g.opacity", "透明度", true);
        final LinearLayout ui = addCollapsibleGroup(body, ctx, "g.ui", "界面", true);
        final View preview = new View(ctx);
        preview.setBackground(bg(C_ACCENT, D(ctx, 14f)));
        final LinearLayout prefRow = new LinearLayout(ctx);
        prefRow.setOrientation(LinearLayout.HORIZONTAL);
        prefRow.setGravity(Gravity.CENTER_VERTICAL);
        prefRow.addView(preview, new LinearLayout.LayoutParams(D(ctx, 28f), D(ctx, 28f)));
        final TextView curLabel = label(ctx, "当前主色", 12f, C_TEXT_DIM, false);
        final LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        clp.leftMargin = D(ctx, 10f);
        prefRow.addView(curLabel, clp);
        final int curMode = MonetPalette.mode();
        final TextView curModeTv = label(ctx,
                curMode == MonetPalette.MODE_MONET ? "莫奈"
                        : (curMode == MonetPalette.MODE_MANUAL ? "手动" : "预设"),
                12f, C_ACCENT, true);
        prefRow.addView(curModeTv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        color.addView(prefRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 36f)));

        final LinearLayout modeRow = new LinearLayout(ctx);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        final String[] modeLabels = {"莫奈", "手动", "预设"};
        final String[] modeActions = {"color.mode=monet", "color.mode=manual", "color.mode=preset"};
        for (int i = 0; i < 3; i++) {
            final boolean sel = curMode == i;
            final TextView mb = label(ctx, modeLabels[i], 12f,
                    sel ? C_ACCENT_INK : C_TEXT_DIM, sel);
            mb.setGravity(Gravity.CENTER);
            mb.setBackground(bg(sel ? C_ACCENT : C_FIELD, D(ctx, 10f)));
            click(mb, modeActions[i]);
            final LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, D(ctx, 44f), 1f);
            mlp.leftMargin = i == 0 ? 0 : D(ctx, 4f);
            modeRow.addView(mb, mlp);
        }
        final LinearLayout.LayoutParams modeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 48f));
        modeLp.bottomMargin = D(ctx, 4f);
        color.addView(modeRow, modeLp);

        if (curMode == MonetPalette.MODE_PRESET) {
            final LinearLayout swRow = new LinearLayout(ctx);
            swRow.setOrientation(LinearLayout.HORIZONTAL);
            swRow.setGravity(Gravity.CENTER_VERTICAL);
            for (int i = 0; i < MonetPalette.PRESET_SEEDS.length; i++) {
                final int accent = MonetPalette.accentForSeed(MonetPalette.PRESET_SEEDS[i]);
                final View sw = colorSwatch(ctx, accent,
                        i == MonetPalette.presetIndex(), "color.preset=" + i);
                sw.setContentDescription(Lang.t(MonetPalette.PRESET_NAMES[i]));
                swRow.addView(sw, new LinearLayout.LayoutParams(0, D(ctx, 44f), 1f));
            }
            color.addView(swRow, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 48f)));
        } else if (curMode == MonetPalette.MODE_MANUAL) {
            // 手动：色相 0..359 + 饱和度 15..100；拖动只更新预览，松手才重建整块界面。
            final int[] hueBox = {MonetPalette.manualHue()};
            final int[] satBox = {MonetPalette.manualSat()};
            final LinearLayout hueHead = new LinearLayout(ctx);
            hueHead.setOrientation(LinearLayout.HORIZONTAL);
            hueHead.setGravity(Gravity.CENTER_VERTICAL);
            final TextView hl = label(ctx, "色相", 12f, C_TEXT_DIM, false);
            hueHead.addView(hl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            final TextView hv = label(ctx, hueBox[0] + "°", 12f, C_TEXT_DIM, true);
            hueHead.addView(hv, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            color.addView(hueHead, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 22f)));
            final ComponentFactory.CanvasProgress hueBar =
                    new ComponentFactory.CanvasProgress(ctx, false,
                            Math.round(hueBox[0] * 100f / 359f));
            hueBar.setBarHeightPx(D(ctx, 4f));
            hueBar.setTicks(false);
            hueBar.setShowThumb(true);
            hueBar.setSeekListener(new ComponentFactory.CanvasProgress.SeekListener() {
                @Override
                public void onSeek(int percent, boolean committed) {
                    hueBox[0] = Math.round(percent * 359f / 100f);
                    hv.setText(hueBox[0] + "°");
                    updateColorPreview(preview, hueBox[0], satBox[0]);
                    if (committed) {
                        UiShell.dispatchAction("color.manual=" + hueBox[0] + "," + satBox[0]);
                    }
                }
            });
            color.addView(hueBar, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 40f)));

            final LinearLayout satHead = new LinearLayout(ctx);
            satHead.setOrientation(LinearLayout.HORIZONTAL);
            satHead.setGravity(Gravity.CENTER_VERTICAL);
            final TextView sl = label(ctx, "饱和度", 12f, C_TEXT_DIM, false);
            satHead.addView(sl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            final TextView sv = label(ctx, satBox[0] + "%", 12f, C_TEXT_DIM, true);
            satHead.addView(sv, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            color.addView(satHead, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 22f)));
            final ComponentFactory.CanvasProgress satBar =
                    new ComponentFactory.CanvasProgress(ctx, false,
                            Math.round((satBox[0] - MonetPalette.MANUAL_MIN_SAT) * 100f
                                    / (100f - MonetPalette.MANUAL_MIN_SAT)));
            satBar.setBarHeightPx(D(ctx, 4f));
            satBar.setTicks(false);
            satBar.setShowThumb(true);
            satBar.setSeekListener(new ComponentFactory.CanvasProgress.SeekListener() {
                @Override
                public void onSeek(int percent, boolean committed) {
                    satBox[0] = MonetPalette.MANUAL_MIN_SAT
                            + Math.round(percent * (100 - MonetPalette.MANUAL_MIN_SAT) / 100f);
                    sv.setText(satBox[0] + "%");
                    updateColorPreview(preview, hueBox[0], satBox[0]);
                    if (committed) {
                        UiShell.dispatchAction("color.manual=" + hueBox[0] + "," + satBox[0]);
                    }
                }
            });
            color.addView(satBar, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 40f)));
        }

        // 透明度拆成三个独立区域：背景 / 控件内容 / 滑层。背景仍存到 Backend 的
        // sAlpha（与旧配置兼容），内容与滑层存 UI 自己的 nightdeck_layers。
        addLayerOpacity(ctx, opacity, "面板背景", Math.max(35, Math.min(100, UiShell.panelOpacity())),
                new OpacitySetter() {
                    @Override public void onOpacity(int pct, boolean committed) {
                        UiShell.panelOpacityChanged(pct, committed);
                    }
                });
        addLayerOpacity(ctx, opacity, "控件区域", Math.max(35, Math.min(100, UiShell.contentOpacity())),
                new OpacitySetter() {
                    @Override public void onOpacity(int pct, boolean committed) {
                        UiShell.contentOpacityChanged(pct, committed);
                    }
                });
        addLayerOpacity(ctx, opacity, "滑层区域", Math.max(35, Math.min(100, UiShell.sheetOpacity())),
                new OpacitySetter() {
                    @Override public void onOpacity(int pct, boolean committed) {
                        UiShell.sheetOpacityChanged(pct, committed);
                    }
                });

        addActionRow(play, ctx, "音效与混音", "audiopage.open");
        addCacheSliderRow(play, ctx, state.cacheNext);
        // 6.7.38：封面属于「缓存类」→ 归「播放」分组；关掉后封面位用首字母占位
        addSwitchRow(play, ctx, "显示歌曲封面", "coverload.toggle", state.coverLoadOn);
        addSwitchRow(play, ctx, "进入世界自动播放", "autoPlay.toggle", state.autoPlay);
        addSwitchRow(play, ctx, "离开世界继续播放", "continueOutsideWorld.toggle",
                state.continueOutsideWorld);
        // 6.5.16：收藏位置（点一下在当前音源的歌单里循环切换；默认「我喜欢」）

        final boolean capsuleMode = UiShell.smallCapsuleMode();
        addGroupTitle(panel, ctx, "小面板形态（二选一）");
        addChoiceRow(panel, ctx, "小面板", "smallmode=0", !capsuleMode);
        addChoiceRow(panel, ctx, "胶囊", "smallmode=1", capsuleMode);

        addSwitchRow(panel, ctx, "关闭中面板（精简）", "mini.toggle", state.miniOff);
        addSwitchRow(panel, ctx, "打开容器/暂停页隐藏面板", "guiGate.toggle",
                state.hideOnContainer);
        final LinearLayout smallModeBox = new LinearLayout(ctx);
        smallModeBox.setOrientation(LinearLayout.VERTICAL);
        smallModeBox.setTag("mode:small");
        addSwitchRow(smallModeBox, ctx, "极简小面板（仅封面，点击展开）", "minicover.toggle",
                state.miniCover);
        smallModeBox.setVisibility(capsuleMode ? View.GONE : View.VISIBLE);
        panel.addView(smallModeBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        addIntSlider(ctx, panel, "小面板长度", UiShell.barWidthDp(), 240, 560, " dp",
                new IntSetter() {
                    @Override public void onValue(int v, boolean committed) {
                        UiShell.barSizeChanged(v, UiShell.barHeightDp(), committed);
                    }
                });
        addIntSlider(ctx, panel, "小面板高度", UiShell.barHeightDp(), 48, 96, " dp",
                new IntSetter() {
                    @Override public void onValue(int v, boolean committed) {
                        UiShell.barSizeChanged(UiShell.barWidthDp(), v, committed);
                    }
                });
        addSwitchRow(panel, ctx, "点击面板外收起面板", "outsidecollapse.toggle",
                UiShell.outsideCollapseOn());
        addSwitchRow(panel, ctx, "中面板闲置自动收起", "medcollapse.toggle",
                UiShell.medCollapseOn());
        final LinearLayout medTimeBox = new LinearLayout(ctx);
        medTimeBox.setOrientation(LinearLayout.VERTICAL);
        medTimeBox.setTag("mode:medtime");
        addIntSlider(ctx, medTimeBox, "中面板自动收起时间", UiShell.medCollapseSec(),
                1, 60, " 秒",
                new IntSetter() {
                    @Override public void onValue(int v, boolean committed) {
                        UiShell.medCollapseSecChanged(v, committed);
                    }
                });
        medTimeBox.setVisibility(UiShell.medCollapseOn() ? View.VISIBLE : View.GONE);
        panel.addView(medTimeBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        final LinearLayout capsuleBox = new LinearLayout(ctx);
        capsuleBox.setOrientation(LinearLayout.VERTICAL);
        capsuleBox.setTag("mode:capsule");
        addGroupTitle(capsuleBox, ctx, "胶囊");
        addIntSlider(ctx, capsuleBox, "小胶囊透明度", UiShell.pillAlphaPct(), 0, 100, "%",
                new IntSetter() {
                    @Override public void onValue(int v, boolean committed) {
                        UiShell.pillAlphaChanged(v, committed);
                    }
                });
        addIntSlider(ctx, capsuleBox, "自动收成小胶囊（0=关闭）", UiShell.pillCollapseSec(),
                0, 60, " 秒",
                new IntSetter() {
                    @Override public void onValue(int v, boolean committed) {
                        UiShell.pillCollapseSecChanged(v, committed);
                    }
                });
        addSwitchRow(capsuleBox, ctx, "切歌时延伸歌名条", "pill.notify.toggle",
                UiShell.pillNotifyOn());
        addIntSlider(ctx, capsuleBox, "切歌提示停留", UiShell.pillNotifySec(), 0, 10, " 秒",
                new IntSetter() {
                    @Override public void onValue(int v, boolean committed) {
                        UiShell.pillNotifySecChanged(v, committed);
                    }
                });
        capsuleBox.setVisibility(capsuleMode ? View.VISIBLE : View.GONE);
        panel.addView(capsuleBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        addActionRow(lyrics, ctx, "3D 歌词设置", "worldpage.open");
        addSwitchRow(lyrics, ctx, "屏幕悬浮歌词", "floatlyric.toggle", state.floatLyricOn);
        addActionRow(lyrics, ctx, "悬浮歌词外观", "floatpage.open");

        final TextView lang = label(ctx,
                "界面语言：" + (state.english ? "English" : "中文"), 13f, C_TEXT, false);
        lang.setGravity(Gravity.CENTER_VERTICAL);
        lang.setPadding(D(ctx, 2f), 0, D(ctx, 2f), 0);
        click(lang, "lang.toggle");
        ui.addView(lang, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 48f)));

    }

    interface IntSetter {
        void onValue(int v, boolean committed);
    }

    private static void addIntSlider(Context ctx, LinearLayout body, final String title,
                                     final int cur, final int min, final int max,
                                     final String suffix, final IntSetter setter) {
        final LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        final LinearLayout head = new LinearLayout(ctx);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        final TextView name = label(ctx, title, 13f, C_TEXT, false);
        head.addView(name, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView value = label(ctx, cur + suffix, 12f, C_TEXT_DIM, true);
        value.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        head.addView(value, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(head, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 24f)));
        final int init = Math.round((cur - min) * 100f / Math.max(1, max - min));
        final ComponentFactory.CanvasProgress bar =
                new ComponentFactory.CanvasProgress(ctx, false, init);
        bar.setBarHeightPx(D(ctx, 4f));
        bar.setTicks(false);
        bar.setShowThumb(true);
        bar.setSeekListener(new ComponentFactory.CanvasProgress.SeekListener() {
            @Override public void onSeek(int percent, boolean committed) {
                final int v = min + Math.round(percent * (max - min) / 100f);
                value.setText(v + suffix);
                setter.onValue(v, committed);
            }
        });
        box.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 36f)));
        final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = D(ctx, 2f);
        lp.bottomMargin = D(ctx, 2f);
        body.addView(box, lp);
    }

    /** 6.6.2：预缓存下一首数量滑块（0..10，0 = 关闭）。 */
    private static void addCacheSliderRow(LinearLayout parent, final Context ctx, int value) {
        final LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        final int v0 = Math.max(0, Math.min(10, value));
        final TextView tv = label(ctx, "预缓存下一首：" + v0 + (v0 == 0 ? "（关闭）" : " 首"), 12f, C_TEXT_DIM, false);
        box.addView(tv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        final ComponentFactory.CanvasProgress sl =
                new ComponentFactory.CanvasProgress(ctx, false, v0 * 10);
        sl.setBarHeightPx(D(ctx, 4f));
        sl.setTicks(false);
        sl.setShowThumb(true);
        sl.setSeekListener(new ComponentFactory.CanvasProgress.SeekListener() {
            @Override
            public void onSeek(int percent, boolean committed) {
                final int n = Math.max(0, Math.min(10, Math.round(percent / 10f)));
                tv.setText(Lang.t("预缓存下一首：" + n + (n == 0 ? "（关闭）" : " 首")));
                if (!committed) return;
                UiShell.setCacheNext(n);
                NativeSink.safeAction("cachenext=" + n);
            }
        });
        box.addView(sl, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 44f)));
        final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = D(ctx, 4f);
        lp.bottomMargin = D(ctx, 2f);
        parent.addView(box, lp);
    }

    private static void addSliderRow(LinearLayout parent, final Context ctx, final String key, int value) {
        final LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        final TextView tv = label(ctx, UiShell.worldLabelText(key, value), 12f, C_TEXT_DIM, false);
        box.addView(tv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        final ComponentFactory.CanvasProgress sl =
                new ComponentFactory.CanvasProgress(ctx, false, value);
        sl.setBarHeightPx(D(ctx, 4f));
        sl.setTicks(false);
        sl.setShowThumb(true);
        sl.setSeekListener(new ComponentFactory.CanvasProgress.SeekListener() {
            @Override
            public void onSeek(int percent, boolean committed) {
                tv.setText(Lang.t(UiShell.worldLabelText(key, percent)));
                UiShell.worldSliderChanged(key, percent, committed);
            }
        });
        box.addView(sl, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 44f)));
        final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = D(ctx, 4f);
        lp.bottomMargin = D(ctx, 2f);
        parent.addView(box, lp);
    }

    private static void fillAudioSheet(Context ctx, LinearLayout body, final UiState state) {
        // 音效与混音：实际处理已删除，仅保留设置入口和空页面占位。
    }

    private static void fillWorldSheet(Context ctx, LinearLayout body, UiState state) {
        // 常用/核心在前展开；字体、特效、数值作为子集默认折叠。
        final LinearLayout scheme = addCollapsibleGroup(body, ctx, "w.scheme", "3D歌词方案", false);
        addChoiceRow(scheme, ctx, "本项目方案（16 档）", "world.scheme=0", state.wScheme == 0);
        addChoiceRow(scheme, ctx, "上游方案（5 层柔光）", "world.scheme=1", state.wScheme == 1);
        final LinearLayout display = addCollapsibleGroup(body, ctx, "w.display", "显示", false);
        final LinearLayout follow = addCollapsibleGroup(body, ctx, "w.follow", "位置与跟随", false);
        final LinearLayout font = addCollapsibleGroup(body, ctx, "w.font", "字体", true);
        final LinearLayout effects = addCollapsibleGroup(body, ctx, "w.effects", "特效", true);
        final LinearLayout values = addCollapsibleGroup(body, ctx, "w.values", "数值", true);

        addSwitchRow(display, ctx, "世界内 3D 歌词", "world.3d", state.w3dOn);
        addSwitchRow(display, ctx, "逐词显示", "world.reveal", state.wReveal);
        addSwitchRow(display, ctx, "字体发光", "world.glow", state.wGlow);
        addSwitchRow(display, ctx, "穿墙可见", "world.wall", state.wWall);
        addSwitchRow(display, ctx, "显示翻译", "world.trans", state.wTrans);
        addSwitchRow(display, ctx, "显示罗马音", "world.roma", state.wRoma);

        // 6.5.15：3D 歌词颜色（6.5.6 删掉了，从 6.4.5 搬回）
        addGroupTitle(display, ctx, "颜色");
        final LinearLayout wcRow = new LinearLayout(ctx);
        wcRow.setOrientation(LinearLayout.HORIZONTAL);
        wcRow.setGravity(Gravity.CENTER_VERTICAL);
        for (int wci = 0; wci < WORLD_COLOR_PRESETS.length; wci++) {
            final View wsw = colorSwatch(ctx, WORLD_COLOR_PRESETS[wci],
                    wci == state.wColorIndex, "world.color=" + wci);
            wsw.setContentDescription(Lang.t(WORLD_COLOR_NAMES[wci]));
            wcRow.addView(wsw, new LinearLayout.LayoutParams(0, D(ctx, 44f), 1f));
        }
        display.addView(wcRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 48f)));

        addSwitchRow(follow, ctx, "跟随玩家", "world.follow", state.wFollow);
        addSwitchRow(follow, ctx, "随视角转动而移动", "world.viewfollow", state.wViewFollow);
        addSwitchRow(follow, ctx, "视野拉回", "world.keep", state.wKeep);
        addSwitchRow(follow, ctx, "跟随惯性", "world.inertia", state.wInertia);
        addSwitchRow(follow, ctx, "方向锁定", "world.facelock", state.wFaceLock);
        addSwitchRow(follow, ctx, "跑动后退", "world.adaptive", state.wAdaptive);

        addChoiceRow(font, ctx, "内置 霞鹜文楷（默认）", "font.mode=0",
                state.worldFontMode == 0);
        addChoiceRow(font, ctx, "系统字体", "font.mode=2", state.worldFontMode == 2);
        final String[] importedFonts = state.fontNames == null ? new String[0] : state.fontNames;
        for (int fi = 0; fi < importedFonts.length; fi++) {
            final String fn = importedFonts[fi];
            final boolean sel = state.worldFontMode == 3 && fn.equals(state.worldFontFile);
            addChoiceRow(font, ctx, fn, "font.pick=" + b64Name(fn), sel);
        }
        addActionRow(font, ctx, "导入字体文件…", "font.import");
        final TextView fhint = label(ctx,
                "默认只加载内置字体；导入的字体需手动选择才会启用", 10.5f, C_TEXT_MUTED, false);
        fhint.setPadding(D(ctx, 2f), 0, D(ctx, 2f), D(ctx, 6f));
        font.addView(fhint, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        addSwitchRow(effects, ctx, "逐字抖动", "world.wiggle", state.wWiggle);
        addSwitchRow(effects, ctx, "相邻字合并", "world.merge", state.wMerge);
        addSwitchRow(effects, ctx, "弹出特效", "world.pop", state.wPop);
        addChoiceRow(effects, ctx, "弹出：弹跳", "world.poppreset=0", state.wPopPreset == 0);
        addChoiceRow(effects, ctx, "弹出：放大", "world.poppreset=1", state.wPopPreset == 1);
        addChoiceRow(effects, ctx, "弹出：上浮", "world.poppreset=2", state.wPopPreset == 2);
        addChoiceRow(effects, ctx, "消失：炸散", "world.exitpreset=0", state.wExitPreset == 0);
        addChoiceRow(effects, ctx, "消失：上浮", "world.exitpreset=1", state.wExitPreset == 1);
        addChoiceRow(effects, ctx, "消失：下坠", "world.exitpreset=2", state.wExitPreset == 2);
        addChoiceRow(effects, ctx, "消失：收缩", "world.exitpreset=3", state.wExitPreset == 3);
        addChoiceRow(effects, ctx, "消失：淡出", "world.exitpreset=4", state.wExitPreset == 4);
        addSwitchRow(effects, ctx, "照亮地面", "world.groundglow", state.wGroundGlow);

        addSliderRow(values, ctx, "dist", state.wDistPct);
        addSliderRow(values, ctx, "lift", state.wLiftPct);
        addSliderRow(values, ctx, "px", state.wPxPct);
        addSliderRow(values, ctx, "adaptstr", state.wAdaptPct);
        addSliderRow(values, ctx, "delay", state.wDelayPct);
        addSliderRow(values, ctx, "glowstr", state.wGlowPct);

        final TextView reset = label(ctx, "恢复默认", 13f, C_TEXT, true);
        reset.setGravity(Gravity.CENTER);
        reset.setBackground(bg(C_RAISE, D(ctx, 12f)));
        click(reset, "world.reset");
        final LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 44f));
        rlp.topMargin = D(ctx, 10f);
        body.addView(reset, rlp);
    }

    private static void fillFloatSheet(Context ctx, LinearLayout body, final UiState state) {
        addGroupTitle(body, ctx, "显示");
        addSwitchRow(body, ctx, "屏幕悬浮歌词", "floatlyric.toggle", state.floatLyricOn);
        addSwitchRow(body, ctx, "显示翻译", "floattrans.toggle", state.floatTransOn);

        addGroupTitle(body, ctx, "字号");
        float sp = UiShell.floatFontSizeSp();
        final TextView sizeLabel = label(ctx,
                String.format(java.util.Locale.US, "字号 %.0fsp", sp),
                12f, C_TEXT_DIM, false);
        body.addView(sizeLabel, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        int pct = Math.round((sp - 16f) / 24f * 100f);
        pct = Math.max(0, Math.min(100, pct));
        final ComponentFactory.CanvasProgress sizeBar =
                new ComponentFactory.CanvasProgress(ctx, false, pct);
        sizeBar.setBarHeightPx(D(ctx, 4f));
        sizeBar.setTicks(false);
        sizeBar.setShowThumb(true);
        sizeBar.setSeekListener(new ComponentFactory.CanvasProgress.SeekListener() {
            @Override public void onSeek(int percent, boolean committed) {
                final float nsp = 16f + percent * (40f - 16f) / 100f;
                sizeLabel.setText(String.format(java.util.Locale.US, "字号 %.0fsp", nsp));
                UiShell.floatFontSizeChanged(nsp, committed);
            }
        });
        final LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 44f));
        slp.topMargin = D(ctx, 2f);
        slp.bottomMargin = D(ctx, 4f);
        body.addView(sizeBar, slp);

        addGroupTitle(body, ctx, "字体");
        final String choice = UiShell.floatFontChoice();
        addChoiceRow(body, ctx, "默认粗体", "float.font=default", "default".equals(choice));
        addChoiceRow(body, ctx, "衬线", "float.font=serif", "serif".equals(choice));
        addChoiceRow(body, ctx, "等宽", "float.font=mono", "mono".equals(choice));
        final String[] fonts = state.fontNames == null ? new String[0] : state.fontNames;
        for (int i = 0; i < fonts.length; i++) {
            final String fn = fonts[i];
            addChoiceRow(body, ctx, fn, "float.font=file:" + b64Name(fn),
                    ("file:" + fn).equals(choice));
        }
        addActionRow(body, ctx, "导入字体文件…", "font.import");
        final TextView hint = label(ctx,
                "自定义字体来自「3D 歌词 → 字体」的导入列表；默认不加载自定义字体",
                10.5f, C_TEXT_MUTED, false);
        hint.setPadding(D(ctx, 2f), 0, D(ctx, 2f), D(ctx, 6f));
        body.addView(hint, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private static void fillSourceSheet(Context ctx, LinearLayout body, final UiState state) {
        final int cur = srcIndex(state);
        for (int k = 0; k < SRC_NAMES.length; k++) {
            final int i = SRC_ORDER[k];
            final int idx = i;
            final boolean selected = i == cur;
            final LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(D(ctx, 10f), 0, D(ctx, 10f), 0);
            final int primary = SourceLogos.primary(i);
            if (selected) row.setBackground(bg(mix(C_RAISE, primary, 0.16f), D(ctx, 12f)));
            final android.widget.ImageView logo = new android.widget.ImageView(ctx);
            final android.graphics.Bitmap lb = SourceLogos.get(i);
            if (lb != null) {
                logo.setImageBitmap(lb);
                logo.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            } else {
                logo.setBackground(circleBg(primary));
            }
            row.addView(logo, new LinearLayout.LayoutParams(D(ctx, 26f), D(ctx, 26f)));
            final TextView name = label(ctx, SRC_NAMES[i], 13f, selected ? C_TEXT : C_TEXT_DIM, selected);
            final LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            nlp.leftMargin = D(ctx, 10f);
            row.addView(name, nlp);
            if (selected) {
                final IconView chk = new IconView(ctx, "check", C_ACCENT, 0, D(ctx, 16f));
                chk.setClickable(false);
                row.addView(chk, new LinearLayout.LayoutParams(D(ctx, 16f), D(ctx, 16f)));
            }
            click(row, "source.pick=" + i);
            final LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 52f));
            rlp.topMargin = k == 0 ? 0 : D(ctx, 4f);
            body.addView(row, rlp);
        }
    }

    /** 账号管理：四个音源独立登录，统一在这里登录/退出/刷新/领会员。 */
    /** 6.7.35：本地目录管理页（已添加的 SAF 目录：添加/移除）。 */
    private static void fillLocalSheet(Context ctx, LinearLayout body, final UiState state) {
        if (state == null) return;
        final String[] names = state.localFolderNames == null ? new String[0] : state.localFolderNames;
        addGroupTitle(body, ctx, "本地目录（" + names.length + " 个）");
        final TextView note = label(ctx,
                "用系统文件选择器（SAF）授权的目录；移除只是不再扫描，不会删文件。",
                11f, C_TEXT_DIM, false);
        note.setSingleLine(false);
        body.addView(note, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        addActionRow(body, ctx, "添加目录…", "local.manage");
        for (int i = 0; i < names.length; i++) {
            final String nm = names[i] == null || names[i].isEmpty()
                    ? "（未命名目录）" : names[i];
            addActionRow(body, ctx, "移除：" + nm, "local.remove=" + i);
        }
        if (names.length == 0) {
            final TextView empty = label(ctx, "还没有添加目录", 11f, C_TEXT_MUTED, false);
            body.addView(empty, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }

    private static void fillAccountsSheet(Context ctx, LinearLayout body, final UiState state) {
        if (state == null) return;
        addGroupTitle(body, ctx, "已登录 " + state.loggedAccountCount() + " / "
                + ACCOUNT_SOURCES.length);
        final TextView note = label(ctx, "各音源账号独立保存，切换音源不会丢失登录。",
                11f, C_TEXT_DIM, false);
        note.setSingleLine(false);
        body.addView(note, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        addActionRow(body, ctx, "刷新账号资料", "account.refresh");
        // 6.7.33：账号备份/恢复 + 诊断日志打包（都走系统文件选择器）
        addActionRow(body, ctx, "导出账号文件（含明文凭据）", "account.export");
        addActionRow(body, ctx, "从文件导入账号", "account.import");
        addActionRow(body, ctx, "导出诊断日志 zip", "logs.export");

        for (int i = 0; i < ACCOUNT_SOURCES.length; ++i) {
            final int src = ACCOUNT_SOURCES[i];
            final boolean logged = state.accountLoggedAt(src);
            final String status = state.accountLabelAt(src);
            final String msg = state.accountMsgAt(src);
            final LinearLayout card = new LinearLayout(ctx);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(D(ctx, 12f), D(ctx, 10f), D(ctx, 12f), D(ctx, 10f));
            card.setBackground(bgStroke(mix(C_RAISE, SourceLogos.primary(src), 0.08f),
                    D(ctx, 12f), C_LINE, D(ctx, 0.8f)));

            final LinearLayout head = new LinearLayout(ctx);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);
            final android.widget.ImageView logo = new android.widget.ImageView(ctx);
            final android.graphics.Bitmap lb = SourceLogos.get(src);
            if (lb != null) {
                logo.setImageBitmap(lb);
                logo.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            } else {
                logo.setBackground(circleBg(SourceLogos.primary(src)));
            }
            head.addView(logo, new LinearLayout.LayoutParams(D(ctx, 26f), D(ctx, 26f)));
            final LinearLayout titles = new LinearLayout(ctx);
            titles.setOrientation(LinearLayout.VERTICAL);
            titles.setPadding(D(ctx, 10f), 0, 0, 0);
            final TextView name = label(ctx, srcName(src), 13f, C_TEXT, true);
            titles.addView(name, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            final TextView st = label(ctx, status, 11f,
                    logged ? C_TEXT_DIM : C_TEXT_MUTED, false);
            titles.addView(st, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            head.addView(titles, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            card.addView(head, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            if (msg != null && msg.length() > 0) {
                final TextView m = label(ctx, msg, 11f,
                        logged ? C_ACCENT : C_TEXT_MUTED, false);
                m.setSingleLine(false);
                final LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                mlp.topMargin = D(ctx, 6f);
                card.addView(m, mlp);
            }

            if (logged) {
                final LinearLayout btnRow = new LinearLayout(ctx);
                btnRow.setOrientation(LinearLayout.HORIZONTAL);
                final View relogin = ComponentFactory.rowButton(ctx, Lang.t("重新登录"),
                        "account.login=" + src, "outlined", 11f);
                btnRow.addView(relogin, new LinearLayout.LayoutParams(
                        0, D(ctx, 38f), 1f));
                final View logout = ComponentFactory.rowButton(ctx, Lang.t("退出登录"),
                        "account.logout=" + src, "outlined", 11f);
                final LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                        0, D(ctx, 38f), 1f);
                olp.leftMargin = D(ctx, 8f);
                btnRow.addView(logout, olp);
                final LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                blp.topMargin = D(ctx, 8f);
                card.addView(btnRow, blp);
                if (src == 0) {
                    final View claim = ComponentFactory.rowButton(ctx, Lang.t("签到领会员"),
                            "account.claim=0", "filled", 11f);
                    final LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 38f));
                    clp.topMargin = D(ctx, 6f);
                    card.addView(claim, clp);
                }
            } else {
                final View login = ComponentFactory.rowButton(ctx, Lang.t("登录"),
                        "account.login=" + src, "filled", 11f);
                final LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, D(ctx, 38f));
                llp.topMargin = D(ctx, 8f);
                card.addView(login, llp);
            }

            final LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cardLp.topMargin = D(ctx, 8f);
            body.addView(card, cardLp);
        }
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
            // 6.7.10：图标对调——三条杠(playlist)=列表循环，圈圈(repeat)=顺序播放（用户更正）
            if (raw.equals("列表循环") || raw.equals(Lang.t("列表循环"))) {
                return "playlist";
            }
            return "repeat";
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
