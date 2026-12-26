// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
package com.immersive.music.ui;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

/**
 * UI 壳层的唯一入口：native 只调这一个类。
 *
 * <h2>这一轮（t5）做了什么</h2>
 *
 * 三形态面板（单行条 520×56 / 中面板 560×192 / 大面板 90%×86%）+ 容器变换动效 +
 * 真实 Material 组件（卡片/按钮/开关/进度/标签页/芯片）+ 列表（自绘 Canvas）+
 * 深浅主题实时切换 + 拖动（1:1 跟手，松手接速度）。
 *
 * <h2>挂载（依据取证结论，逐条对应）</h2>
 *
 * <ol>
 *   <li>宿主容器 = {@code activity.findViewById(android.R.id.content)}（t1 §4）；
 *   <li>布局参数 {@code FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)}；
 *   <li>挂载**延迟**执行（默认 100ms）：Activity 刚 resume 时 content 还没测量完；
 *   <li>卸载必须把 View 从父节点摘掉并把引用置空。
 * </ol>
 *
 * <h2>触摸（这是最重要的一条）</h2>
 *
 * 根 View 是**全屏**的，但它：
 * <ul>
 *   <li>默认 {@code GONE}（不可见时不参与布局，也不接收触摸）；
 *   <li>可见时 {@code onTouchEvent} 只在**面板矩形内**返回 true，
 *       面板外恒返回 false → 事件继续传给游戏（对应 t1 §5 的 `HudOverlay`
 *       同样行为）；
 *   <li>面板内的 DOWN 先给拖动判定：把手/标题行 → 拖动；其余 → 让子控件处理。
 * </ul>
 *
 * 一条容易被忽略的细节：**MotionEvent 的坐标系**。我们在根 View（全屏，
 * 左上角 = 屏幕左上角）里收事件，`getRawX/getRawY` 与 `getX/getY` 在这里相等，
 * 但面板矩形是**屏幕坐标**，所以用 `getRawX/getRawY` 才安全——一旦哪天
 * 根 View 不再是全屏（例如嵌进一个容器），`getX/getY` 就会开始偏。
 *
 * <h2>线程</h2>
 *
 * **所有** public 方法都必须在主线程调用。native 侧通过 MainThread::post 保证。
 * 本类不自己加锁——加锁也救不了「在错误线程碰 View」，反而会掩盖 bug。
 */
public final class UiShell {

    /** 宿主容器 id：android.R.id.content，平台常量，永不漂移。 */
    private static final int ANDROID_CONTENT_ID = 0x01020002;

    /** 当前挂载的根 View；null 表示未挂载。 */
    private static FrameLayout sRoot;
    /** 当前挂载的宿主容器；卸载时要从这个父节点移除。 */
    private static ViewGroup sHost;
    /** 当前挂载的 Activity 弱引用语义：只用它判断「还是不是同一个 Activity」。 */
    private static Activity sActivity;
    /** 是否处于显示态。 */
    private static boolean sVisible;

    // ---- 形态状态 ----
    /** 当前形态。 */
    private static FormState.Form sForm = FormState.Form.Bar;
    /** 面板内容容器（承载真实组件）。 */
    private static FrameLayout sPanel;
    /** 当前面板的角色索引（bind 用，不重建视图树）。 */
    private static PanelView sPanelView;
    /** UI 唯一状态源（视图只读它）。 */
    private static final UiState sState = new UiState();
    /** 面板不透明度百分数（「透」按钮轮换用）。默认 85，与旧自绘一致。 */
    private static int sAlphaPct = 85; // 面板背景不透明度（Backend 持久化）
    private static int sContentAlphaPct = 100; // 控件/内容区域不透明度（UI prefs）
    private static int sSheetAlphaPct = 100;   // 滑层区域不透明度（UI prefs）
    private static final String PREFS_LAYERS = "nightdeck_layers";
    private static final String PREFS_FLOAT = "nightdeck_float";
    private static final String PREFS_LYRIC = "nightdeck_lyric";
    private static final String PREFS_PILL = "nightdeck_pill";
    private static int sBarWdp = 336;
    private static int sBarHdp = 52;
    /** true=胶囊机制；false=小面板机制，两者互斥。 */
    private static boolean sSmallCapsuleMode;
    private static String[] sRowTitles = new String[0];
    private static String[] sRowArtists = new String[0];
    private static int sPillAlphaPct = 50;
    private static int sPillCollapseSec = 5;
    private static boolean sPillNotifyOn = true;
    private static int sPillNotifySec = 2;
    private static boolean sPillNotifyBar;
    private static int sPillNotifyWdp = 0;
    private static long sPillNotifyAt;
    private static boolean sPillNotifyPending;
    private static FormState.Form sPillFrom = FormState.Form.Bar;
    private static long sLastInteractMs;
    private static boolean sPillWatchPosted;
    private static boolean sFloatLyricOn;
    /** 6.6.0：悬浮歌词是否也显示翻译行。 */
    private static boolean sFloatTransOn = true;

    /** 6.7.31：「更多」收起后要恢复到的列表滚动位置（-1 = 无）。 */
    private static int sRecRestoreY = -1;
    /** 6.7.31：正在做「更多」展开/收起的重建（别的重建要把恢复位置清掉）。 */
    private static boolean sRecToggling = false;

    /** 6.7.11：酷狗概念版「展开」列表开关（隐藏行内收藏/＋）。
     *  6.7.31：展开 → 列表滚到最上面；收起 → 回到展开前的位置。 */
    public static void setRecMore(boolean on) {
        final boolean was = sState.recMoreOn;
        if (on && !was) sRecRestoreY = ComponentFactory.listScrollY;   // 展开前先记住位置
        sState.recMoreOn = on;
        sRecToggling = true;
        try { rebuildPanelContent(sForm); } catch (Throwable ignored) {}
        sRecToggling = false;
        if (on) {
            suppressListAutoScroll();
            requestListScroll(0);
        } else if (was && sRecRestoreY >= 0) {
            suppressListAutoScroll();
            final int y = sRecRestoreY;
            sRecRestoreY = -1;
            requestListScroll(y);
        }
    }

    /** 6.7.31：在「更多」里选了某项自动收起时用 —— 这次不恢复旧位置（内容已换）。 */
    public static void setRecMoreTop() {
        sRecRestoreY = -1;
        setRecMore(false);
    }

    /** 6.7.31：重建后把列表滚到指定位置。新树还没 layout，必须 post；
     *  高度还是 0 就下一帧重试（最多 20 帧，同 ComponentFactory.scheduleScrollToSelected）。 */
    private static void requestListScroll(final int y) {
        final PanelView pv = sPanelView;
        final View box = pv == null ? null : pv.find(PanelView.ROLE_LIST);
        final android.widget.ScrollView sv = findScrollView(box);
        if (sv == null) return;
        sv.post(new Runnable() {
            int tries = 0;
            @Override public void run() {
                if (sv.getHeight() <= 0 && tries++ < 20) {
                    sv.post(this);
                    return;
                }
                final int want = Math.max(0, y);
                sv.scrollTo(0, want);
                ComponentFactory.listScrollY = want;
            }
        });
    }

    private static android.widget.ScrollView findScrollView(View v) {
        if (v == null) return null;
        if (v instanceof android.widget.ScrollView) return (android.widget.ScrollView) v;
        if (v instanceof android.view.ViewGroup) {
            final android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                final android.widget.ScrollView r = findScrollView(g.getChildAt(i));
                if (r != null) return r;
            }
        }
        return null;
    }

    private static ComponentFactory.CanvasList findCanvasList(View v) {
        if (v == null) return null;
        if (v instanceof ComponentFactory.CanvasList) return (ComponentFactory.CanvasList) v;
        if (v instanceof android.view.ViewGroup) {
            final android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                final ComponentFactory.CanvasList r = findCanvasList(g.getChildAt(i));
                if (r != null) return r;
            }
        }
        return null;
    }

    /** 6.7.31：压掉这一轮「自动滚到正在播放行」（否则刚设好的位置又被滚走）。 */
    private static void suppressListAutoScroll() {
        final PanelView pv = sPanelView;
        final View box = pv == null ? null : pv.find(PanelView.ROLE_LIST);
        final ComponentFactory.CanvasList cl = findCanvasList(box);
        if (cl != null) cl.suppressAutoScroll(1500L);
    }
    /** 6.6.2：预缓存下一首数量（0 = 关闭，最多 10，默认 2）。 */
    private static int sCacheNext = 2;
    private static float sFloatXFrac = 0.5f;
    private static float sFloatYFrac = 0.14f;
    private static float sFloatFontSizeSp = 26f;
    private static String sFloatFontChoice = "default";
    private static ComponentFactory.FloatingLyricView sFloatView;
    /** 拖动控制器。 */
    private static final DragController sDrag = new DragController();
    /** 容器变换动效。 */
    private static final TransformAnimator sMorph = new TransformAnimator();
    /** morph「顶边锚定」参数（见 scheduleFrame 的 e² 延迟）。 */
    private static boolean sMorphHaveFrom;
    private static float sSavedFromX, sSavedFromY, sSavedFromW, sSavedFromH;
    private static boolean sMorphAnchorTop;
    private static float sMorphFromY, sMorphToY, sMorphFromW, sMorphToW;
    /** 形态切换期间的双快照交叉淡出（新快照在下、旧快照在上淡出）；只在 380ms 内存在。 */
    private static MorphContentView sMorphContent;
    private static android.graphics.Bitmap sMorphOldBmp, sMorphNewBmp;
    private static android.widget.ImageView sColorFadeView;
    private static android.graphics.Bitmap sColorFadeBmp;
    private static final int COLOR_FADE_MS = 260;
    private static final int LIST_FADE_MS = 190;
    private static android.widget.ImageView sListFadeView;
    private static android.graphics.Bitmap sListFadeBmp;
    private static long sSuppressListFadeUntil;
    private static boolean sListFadePrimed;
    private static final int MORPH_SHOT_MAX_DIM = 1280;
    /** 小面板↔胶囊、胶囊↔延伸歌名条 的宽度形变动画（保持圆胶囊形状不拉伸）。 */
    private static boolean sPillAnim;
    private static boolean sMedCollapseOn;
    /** 6.6.0：点面板外收起面板（设置项，默认开）。 */
    private static boolean sOutsideCollapseOn = true;
    private static int sMedCollapseSec = 10;
    private static boolean sBlankTap;
    private static boolean sBlankMoved;
    private static int sBlankDownX, sBlankDownY;
    private static long sPillAnimStartMs;
    private static int sPillAnimDurMs;
    private static int sPillAnimKind; // 0=收窄到胶囊, 1=从胶囊向右展开
    private static float sPillFromX, sPillFromW, sPillToX, sPillToW;
    private static float sPillContentA = 1f;
    private static boolean sPillFadeContent;
    /** 主题状态机。 */
    private static final ThemeState sTheme = new ThemeState();
    /** 封面莫奈取色的并发序号（旧线程结果不得覆盖新封面）。 */
    private static int sCoverSeedSeq;
    /** 实时滑条上次发往 Backend 的时间/值（节流，避免每像素一次 JNI）。 */
    private static long sLastVolumeLiveAt, sLastSeekLiveAt, sLastWorldLiveAt;
    private static int sLastVolumeLivePct = -1, sLastSeekLivePct = -1;
    private static String sLastWorldLiveKey = "";
    private static int sLastWorldLivePct = -1;
    /** 已套好主题的 Context（重建视图树时换新的）。 */
    private static Context sThemed;
    /** 规则：面板是否可拖（由当前形态决定，随形态切换更新）。 */
    private static boolean sDraggable;

    // ---- 帧循环 ----
    private static boolean sFramePosted;
    /** 固定窗口：开启时暂停拖动（只影响 Bar/Medium；Large 本来固定居中）。 */
    private static boolean sPinned;
    /** 有面板内滑层时禁止拖动整个面板，避免在滑层上滑动变成拖窗。 */
    private static boolean sheetOpenNow() {
        return sState.settingsPageOpen || sState.worldPageOpen
                || sState.sourcePickerOpen || sState.lyricPageOpen
                || sState.queuePageOpen || sState.queueAddOpen || sState.floatPageOpen
                || sState.accountsPageOpen || sState.audioPageOpen
                || sState.localPageOpen;   // 6.7.35
    }

    private static Handler sMainHandler;

    /** 当前 Activity 的规格文本（native 下发；形态切换时用于重建内容）。 */
    private static String sNativeSpec = "";

    /** 诊断计数。 */
    private static int sAttachCount;
    private static int sModeSwitches;
    private static int sRenderCount;
    private static int sDegraded;
    private static int sTouchInPanel;
    private static int sTouchPassThrough;
    private static int sActions;
    private static int sDragCount;
    /** 本次手势是否可能成为拖动（DOWN 落在面板内且形态可拖）。 */
    private static boolean sDragCandidate;
    /** 按下点（屏幕坐标），用于判断是否越过斜率。 */
    private static int sDownRawX;
    private static int sDownRawY;

    private UiShell() {}

    // ------------------------------------------------------------------
    // 入口
    // ------------------------------------------------------------------

    /**
     * 挂载 UI。
     *
     * @param activity      游戏 Activity（必须非 null）
     * @param spec          native 下发的规格文本（见 {@link SpecModel}）
     * @param themeResId    主题 id；0 = 自动解析
     * @param delayMs       延迟挂载毫秒数；<=0 表示立刻
     * @return 立即成功返回 true；延迟挂载返回 true（已排程）；失败返回 false
     */
    public static boolean attach(Activity activity, String spec, int themeResId, int delayMs) {
        if (activity == null) {
            Native.log("UiShell.attach: activity 为空");
            return false;
        }
        sNativeSpec = spec == null ? "" : spec;
        if (sRoot != null && sActivity == activity) {
            Native.log("UiShell.attach: 已挂载在同一 Activity，改为重建内容");
            detachInternal(false);
        } else if (sRoot != null) {
            Native.log("UiShell.attach: Activity 已更换，先卸载旧的");
            detachInternal(false);
        }

        if (delayMs > 0) {
            final Activity target = activity;
            final int targetTheme = themeResId;
            final long token = System.nanoTime();
            sAttachToken = token;
            mainHandler().postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (sAttachToken != token) {
                        Native.log("UiShell.attach: 延迟挂载已被取消");
                        return;
                    }
                    if (!attachNow(target, targetTheme)) {
                        Native.log("UiShell.attach: 延迟挂载失败");
                    }
                }
            }, delayMs);
            Native.log("UiShell.attach: 已排程 " + delayMs + "ms 后挂载");
            return true;
        }

        return attachNow(activity, themeResId);
    }

    private static long sAttachToken;

    private static boolean attachNow(Activity activity, int themeResId) {
        if (isDead(activity)) {
            Native.log("UiShell.attachNow: Activity 正在销毁，放弃");
            return false;
        }

        View content = activity.findViewById(ANDROID_CONTENT_ID);
        if (content == null) {
            Native.log("UiShell.attachNow: 找不到 android.R.id.content");
            return false;
        }
        if (!(content instanceof ViewGroup)) {
            Native.log("UiShell.attachNow: content 不是 ViewGroup，实际="
                    + content.getClass().getName());
            return false;
        }
        ViewGroup host = (ViewGroup) content;

        // 主题：先问状态机，再交给 ThemeBridge 兜底（两条路都要能工作）。
        Configuration config = activity.getResources().getConfiguration();
        Boolean sysDark = ThemeState.systemDarkFrom(config);
        if (sysDark != null) {
            sTheme.setSystemDark(sysDark.booleanValue());
        }
        final int autoTheme = ThemeState.resolveThemeRes(activity, sTheme.isDark());
        final int themeToUse = themeResId != 0 ? themeResId : autoTheme;
        Context themed = ThemeBridge.wrap(activity, themeToUse, sTheme.isDark());
        if (themed == null) {
            Native.log("UiShell.attachNow: 拿不到 themed Context");
            return false;
        }
        sThemed = themed;
        // 颜色主题（Monet / 手动 / 预设）在任何 View 构建之前载入。
        MonetPalette.init(themed);
        loadLayerPrefs(themed);
        loadFloatPrefs(themed);
        loadLyricPrefs(themed);
        loadPillPrefs(themed);
        sState.floatLyricOn = sFloatLyricOn;
        sState.floatTransOn = sFloatTransOn;
        sState.cacheNext = sCacheNext;
        sListFadePrimed = false;
        sSuppressListFadeUntil = 0L;
        clearListFade();
        clearColorFade();
        Native.log("UiShell.attachNow: 主题 " + ThemeBridge.describe(themed) + " "
                + sTheme.describe());

        FrameLayout root = buildRoot(themed);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        root.setVisibility(View.GONE);
        root.setClickable(false);
        root.setFocusable(false);

        try {
            host.addView(root, params);
        } catch (Throwable t) {
            Native.log("UiShell.attachNow: addView 失败: " + t);
            return false;
        }

        sRoot = root;
        sHost = host;
        sActivity = activity;
        sVisible = false;
        sAttachCount++;
        installFloatView(host, themed);

        // ── 屏幕尺寸：以 View 的实际 layout 为准，绝不信 DisplayMetrics ──────
        //
        // 实测（2026-12-13，1264×2780 @560dpi）：`getDisplayMetrics()` 在这个
        // 游戏进程里给的宽度与真实可视区不一致，于是 `min(1820, screenW)` 没夹住，
        // 面板被算成 1820px 宽而屏幕只有 1264，整块推到屏幕外——玩家看到的
        // 是"左边一条 1cm 宽的碎片"。
        //
        // 这里**先用一个保守初值**（拿得到 layout 就用 layout，否则用 decor 的
        // 宽高，再否则才退 DisplayMetrics），并在下面挂 onLayoutChange，
        // 一旦真实的 w/h 出来就立刻用它重算几何并重排。
        sDrag.setDensity(activity.getResources().getDisplayMetrics().density);

        final View decor = activity.getWindow().getDecorView();
        int seedW = root.getWidth();
        int seedH = root.getHeight();
        if (seedW <= 0 || seedH <= 0) {
            seedW = decor.getWidth();
            seedH = decor.getHeight();
        }
        if (seedW <= 0 || seedH <= 0) {
            // 最后兜底：用 host（android.R.id.content）的尺寸，它至少排过一轮。
            seedW = host.getWidth();
            seedH = host.getHeight();
        }
        if (seedW <= 0 || seedH <= 0) {
            seedW = activity.getResources().getDisplayMetrics().widthPixels;
            seedH = activity.getResources().getDisplayMetrics().heightPixels;
            Native.log("UiShell.attachNow: 尺寸只能退 DisplayMetrics "
                    + seedW + "x" + seedH + "（可能不准）");
        }
        sDrag.setScreen(seedW, seedH);
        Native.log("UiShell.attachNow: 初值尺寸 " + seedW + "x" + seedH
                + " decor=" + decor.getWidth() + "x" + decor.getHeight()
                + " host=" + host.getWidth() + "x" + host.getHeight()
                + " dm=" + activity.getResources().getDisplayMetrics().widthPixels
                + "x" + activity.getResources().getDisplayMetrics().heightPixels);

        // 真实尺寸出来后立刻重算一次：onLayout 之前 root 的 w/h 是 0，
        // 上面只是拿了个近似值。这里是**唯一**可信的屏幕尺寸来源。
        root.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int left, int top, int right, int bottom,
                                       int oldLeft, int oldTop, int oldRight, int oldBottom) {
                final int w = right - left;
                final int h = bottom - top;
                if (w <= 0 || h <= 0) {
                    return;
                }
                final boolean changed = w != sDrag.screenWidth() || h != sDrag.screenHeight();
                sDrag.setScreen(w, h);
                if (changed) {
                    Native.log("UiShell.onLayout: 真实尺寸 " + w + "x" + h + "，重排");
                    render(true);
                }
            }
        });

        // 首次渲染前先把小面板/中面板位置读回来，胶囊也能回到上次位置。
        loadPositionsIfNeeded();
        render(true);

        // ── 挂载后立刻显示 ────────────────────────────────────────────────
        //
        // 这里必须显式置 VISIBLE。`attachNow` 前面把 root 设成 GONE 是为了
        // "没内容时绝不挡屏幕"，但**挂载成功本身就是"有内容"的定义**：
        // sPanel 已经建好并加进 root，再让 root 停在 GONE 就等于"挂了个看不见
        // 的东西"。2026-12-13 首装就是这个后果：native 侧从不调 setVisible，
        // 日志里一切成功、屏幕上一片空白，排查了一整轮。
        //
        // 触摸安全性不依赖这一步：root 永远 clickable=false、不拦截
        // (onInterceptTouchEvent 返回 false)，而 onTouchEvent 只在
        // sPanelRectContains 命中时才 consume，面板外一律返回 false
        // 交给游戏。hide（setVisible(false)）仍然有效，留给以后的
        // "仅暂停页显示"等模式。
        // 挂载时不再强推 VISIBLE：主循环启动前（load 可能要 30 秒）没人会来关它，
        // 主菜单 / 加载画面就会一直挂着面板（12-17 实测）。
        // 现在由 native 的 setVisible(true)（判到「在世界里」之后才发）来显示。
        root.setVisibility(View.GONE);
        sVisible = false;

        Native.log("UiShell.attachNow: 挂载成功，host=" + host.getClass().getSimpleName()
                + " 子节点数=" + host.getChildCount() + " 形态=" + sForm.name()
                + " panel=" + (sPanel != null)
                + " rect=" + panelRect().x + "," + panelRect().y + ","
                + panelRect().w + "x" + panelRect().h
                + " rootVisibility=" + visibilityName(root.getVisibility()));
        NativeSink.safeMounted();
        if (sForm == FormState.Form.Bar || sForm == FormState.Form.Medium) {
            noteUserTap();
            watchPillIdle();
        }
        return true;
    }

    /** 可读的可见性名，用于日志。 */
    private static String visibilityName(int v) {
        switch (v) {
            case View.VISIBLE:
                return "VISIBLE";
            case View.INVISIBLE:
                return "INVISIBLE";
            case View.GONE:
                return "GONE";
            default:
                return "?" + v;
        }
    }

    /** 全屏根 View：建一次，之后只换里面的面板。 */
    private static FrameLayout buildRoot(Context ctx) {
        FrameLayout root = new FrameLayout(ctx) {
            @Override
            public boolean onInterceptTouchEvent(MotionEvent event) {
                // 整块面板可拖：DOWN 一律**先给子控件**（按钮要能点、列表要能滑），
                // 只有当手指真的移动起来、越过斜率、且不是落在可滚动列表里时，
                // 才在这里把后续事件抢过来做拖动。
                //
                // 为什么必须用 intercept 而不是在 onTouchEvent 的 DOWN 里直接接管：
                // 根 View 的 onTouchEvent 只有在**没有子控件消费**时才收到 DOWN。
                // 一旦在 DOWN 就 return true 表示接管，子控件就再也拿不到事件，
                // 按钮点不动、列表滑不动——那正是"整块可拖"最容易犯的错。
                final int action = event.getActionMasked();

                // ---- DOWN：在这里登记起点，**每次手势都一定会跑到这里** ----
                //
                // 这是 2026-12-14 第二次上机的翻车点，值得写清楚：
                // 起初把这段登记放在根 View 的 onTouchEvent 里，但那个方法
                // **只在没有子控件消费 DOWN 时**才会被调用。单行条几乎整条
                // 都是子控件（标题 / 进度条 / 两个按钮），于是：
                //   · 起点坐标停留在**上一次**手势的值 → 一点就判成越斜，
                //     面板"点一下也位移"；
                //   · 只有按钮之间那 8dp 的缝隙才会更新起点 → 条子极难滑。
                // 两个症状同一个原因。onInterceptTouchEvent 的 DOWN 是
                // ViewGroup 分发的**第一站**，子控件是否消费都改变不了它，
                // 所以起点只该记在这里。
                if (action == MotionEvent.ACTION_DOWN) {
                    sDragCandidate = false;
                    sDownRawX = Math.round(event.getRawX());
                    sDownRawY = Math.round(event.getRawY());
                    if (sVisible && sPanel != null && !sPinned && !sheetOpenNow()
                            && sPanelRectContains(sDownRawX, sDownRawY)
                            && FormState.isDraggable(sForm)) {
                        sDragCandidate = true;
                    }
                    return false; // 不抢：让子控件先拿到这次按下
                }

                if (action == MotionEvent.ACTION_MOVE) {
                    return tryStartDrag(event);
                }
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    // 子控件消费了整场手势时，根 View 的 onTouchEvent 收不到 UP，
                    // 候选标记会一直留着，下一次按下就带着旧坐标 —— 那正是
                    // "点一下面板就位移"的成因。所以这里必须清。
                    sDragCandidate = false;
                }
                return false;
            }

            @Override
            public boolean onTouchEvent(MotionEvent event) {
                return handleTouch(event);
            }

            // 6.7.36：手柄按键 / 摇杆（没接手柄时这两个回调不会被触发）
            @Override
            public boolean dispatchKeyEvent(android.view.KeyEvent event) {
                try {
                    if (GamepadController.handleKey(event, sVisible)) return true;
                } catch (Throwable ignored) {}
                return super.dispatchKeyEvent(event);
            }

            @Override
            public boolean dispatchGenericMotionEvent(MotionEvent event) {
                try {
                    if (GamepadController.handleMotion(event, sVisible)) return true;
                } catch (Throwable ignored) {}
                return super.dispatchGenericMotionEvent(event);
            }
        };
        root.setBackgroundColor(Color.TRANSPARENT);
        root.setClickable(false);
        root.setFocusable(false);
        root.setFocusableInTouchMode(false);
        root.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return root;
    }

    /**
     * 卸载 UI。可重复调用。
     *
     * @param activityGone 是否因为 Activity 已销毁而卸载。为 true 时跳过
     *                     removeView（decor 已被系统回收，再操作会抛异常）。
     */
    public static void detach(boolean activityGone) {
        if (sRoot == null && sHost == null) {
            return;
        }
        detachInternal(activityGone);
    }

    private static void detachInternal(boolean activityGone) {
        sAttachToken = System.nanoTime();
        sDrag.cancel();
        sMorph.finish();
        clearListFade();
        clearColorFade();
        clearMorphCrossfade();
        LegacyLayout.resetSheetTracking();
        if (sFloatView != null) {
            try {
                final android.view.ViewParent p = sFloatView.getParent();
                if (p instanceof android.view.ViewGroup) {
                    ((android.view.ViewGroup) p).removeView(sFloatView);
                }
            } catch (Throwable ignored) {}
            sFloatView = null;
        }
        sFramePosted = false;

        FrameLayout root = sRoot;
        sRoot = null;
        sHost = null;
        sActivity = null;
        sVisible = false;
        sPanel = null;
        sSourcePicker = null;
        sQrZoom = null;
        sQrZoomView = null;
        sSlideOld = null;
        sSlideRunning = false;
        sGuiHidden = false;
        sGuiHits = 0;
        // 6.5.83：换 Activity 重挂时这些静态引用会指向旧 root 的子 View，必须清掉
        //（不清的话 hint 文字会写到已经不在树上的旧 TextView 上 → toast 静默消失）
        sHintView = null;
        sPanelView = null;
        sThemed = null;
        sRippleOverlay = null;
        sRippleView = null;
        sTabSlideOverlay = null;

        if (root != null && !activityGone) {
            try {
                ViewParent parent = root.getParent();
                if (parent instanceof ViewGroup) {
                    ((ViewGroup) parent).removeView(root);
                }
            } catch (Throwable t) {
                Native.log("UiShell.detach: removeView 失败（可忽略）: " + t);
            }
        }
        Native.log("UiShell.detach: 已卸载（activityGone=" + activityGone + "）");
        NativeSink.safeUnmounted();
    }

    /** 显示/隐藏面板。隐藏时**必须**同时置 GONE，否则会吃掉游戏触摸。 */
    /**
     * native → dex 的**按字段回填**通道（审计 M-7 的落点）。
     *
     * 为什么是「一堆可空参数」而不是「一个 UiState 对象」：
     * <ul>
     *   <li>dex 在 native 的 class 搜索路径之外，传自定义类型要额外注册，
     *       而 JNI 里构造 Java 对象是最容易出错的一类代码；
     *   <li>可空语义天然表达"这个字段没有新值"，避免每次 tick 只带进度
     *       却把标题清空。
     * </ul>
     *
     * 全部参数用引用类型（Boolean/Integer）承载 null，所以不能是 primitive。
     *
     * @return 是否真的发生了变化（true = 视图已刷新）
     */
    public static boolean applyNativeState(String title, String artist, Boolean playing,
                                           Integer progressPercent, Integer queueIndex,
                                           String[] queue, Boolean loop,
                                           Integer positionSeconds, Integer durationSeconds) {
        final String titleBefore = sState.title;
        sState.applyFromNative(title, artist, playing, progressPercent, queueIndex,
                queue, loop, positionSeconds, durationSeconds);
        if (sPillNotifyOn && (sForm == FormState.Form.Circle
                || sForm == FormState.Form.CircleNotify)
                && sState.title != null && sState.title.length() > 0
                && !sState.title.equals(titleBefore)) {
            pillNotifyExpand();
        }
        if (sRoot == null) {
            // 未挂载也要记下来：下次挂载直接显示正确内容，不闪一帧空态。
            return false;
        }
        bindState();
        return true;
    }

    /**
     * 批量推送曲目列表（native → dex）。
     *
     * <h2>为什么单独开一个"推列表"入口，而不是复用 applyNativeState</h2>
     *
     * 列表是**大块数据**且变化频率极低（扫描完成、切歌时），而播放状态是
     * 小数据高频。混在一个调用里会让 native 每次报进度都重建一遍列表。
     *
     * 参数用两条平行数组（标题/艺术家）而不是自定义类型：dex 在 native 的
     * class 搜索路径之外，传对象要额外注册，而出错只会在运行期暴露。
     *
     * @param titles  每首的标题
     * @param artists 每首的艺术家（与 titles 等长；不等长时按较短者截断）
     * @return 是否真的刷新了界面
     */
    public static boolean setTrackList(String[] titles, String[] artists) {
        return setTrackList(titles, artists, null);
    }

    /** native→dex：当前播放曲目在显示列表里的行号（-1 = 不在这个列表里）。
     *  6.5.18：以前只有「队列视图」能高亮正在播放那一行，浏览列表（推荐/搜索/歌单
     *  曲目）全不亮。现在后端按曲目 locator 精确匹配后推过来。 */
    /** 播放列表滑层的行（后端推 T/A/B 拼好的文本）+ 高亮行。6.5.20 */
    public static void setPlaylistSheet(String[] rows, int index) {
        sState.playlistRows = rows == null ? new String[0] : rows;
        sState.playlistIndex = index;
        if (sRoot != null) {
            if (sState.queuePageOpen) rebuildPanelContent(sForm);
            else bindState();
        }
    }

    /** 收藏位置回显文字（我的页那行）。 */
    public static void setFavPosLabel(String label) {
        final String lb = label == null ? "" : label;
        if (lb.equals(sState.favPosLabel)) return;
        sState.favPosLabel = lb;
        if (sRoot != null) bindState();
    }

    /** 收藏位置候选歌单（我喜欢 + 该源歌单）。 */
    public static void setFavPick(String[] names, int cur) {
        sState.favPickNames = names == null ? new String[0] : names;
        sState.favPickCur = cur;
        sState.favPickError = "";
        if (sRoot != null) {
            if (sState.favPosSheetOpen) rebuildPanelContent(sForm);
            else bindState();
        }
    }

    /** 6.7.42：候选拉取失败/不可用时推送具体原因，结束「正在加载…」假死。 */
    public static void setFavPickError(String msg) {
        sState.favPickNames = new String[0];
        sState.favPickCur = -1;
        sState.favPickError = msg == null ? "" : msg;
        if (sRoot != null) {
            if (sState.favPosSheetOpen) rebuildPanelContent(sForm);
            else bindState();
        }
    }

    public static void setRowPlaying(int idx) {
        if (sState.rowPlaying == idx) return;
        sState.rowPlaying = idx;
        if (sRoot != null) bindState();
    }

    /** 6.7.41：冷启动恢复退出时停留的主页面（0 搜索 / 1 发现 / 3 收藏，mineOpen=true 为「我的」）。
     *  不派发 action 给后端，避免触发清列表/重复请求，也不切音源。 */
    public static void restoreHomeTab(int tab, boolean mineOpen) {
        sCurTab = (tab == 0 || tab == 3) ? tab : 1;
        sState.minePageOpen = mineOpen;
        sState.queueView = false;
        sState.lyricPageOpen = false;
        sState.worldPageOpen = false;
        sState.settingsPageOpen = false;
        sState.accountsPageOpen = false;
        sState.localPageOpen = false;
        sState.audioPageOpen = false;
        sState.favInPlaylist = false;
        if (sRoot != null) {
            try { rebuildPanelContent(sForm); } catch (Throwable ignored) {}
        }
    }

    /** 6.7.41：主动把「正在播放的高亮行」滚进可视区（即便高亮下标未变化也滚）。 */
    public static void scrollToPlayingRow() {
        final PanelView pv = sPanelView;
        if (pv == null) return;
        final View box = pv.find(PanelView.ROLE_LIST);
        final ComponentFactory.CanvasList cl = findCanvasList(box);
        if (cl != null) cl.scrollToSelectedNow();
    }

    /** 与当前列表行对齐的音源缩写（KC/KG/NE/LC/QQ，空串 = 该行不画音源示意）。 */
    public static void setRowSources(String[] codes) {
        sState.rowSources = codes == null ? new String[0] : codes;
        if (sRoot != null) {
            FormState.bind(sPanelView, sState);
        }
    }

    /** native→dex：与列表行对齐的曲目状态（VIP / 付费 / 无版权）。 */
    public static void setRowStatuses(String[] statuses) {
        sState.rowStatuses = statuses == null ? new String[0] : statuses;
        if (sRoot != null) {
            FormState.bind(sPanelView, sState);
        }
    }

    /** Backend 推送命名队列名 + 当前查看队列的歌曲（队列面板呈现）。 */
    /** 列表等待网络时显示骨架加载动画。 */
    public static void setListLoading(boolean loading) {
        if (sState.listLoading == loading) return;
        sState.listLoading = loading;
        if (sRoot != null) FormState.bind(sPanelView, sState);
    }

    public static void setQueueData(String[] names, int viewIdx, String[] songs, String[] sources) {
        setQueueData(names, viewIdx, songs, sources, null);
    }

    public static void setQueueData(String[] names, int viewIdx, String[] songs,
                                    String[] sources, String[] covers) {
        sState.queueNames = names == null ? new String[0] : names;
        sState.queueViewIdx = viewIdx;
        sState.queueSongLabels = songs == null ? new String[0] : songs;
        sState.queueSongSources = sources == null ? new String[0] : sources;
        sState.queueSongCovers = covers == null ? new String[0] : covers;
        if (sRoot != null) {
            if (sState.queuePageOpen || sState.queueAddOpen) {
                rebuildPanelContent(sForm);
            } else {
                FormState.bind(sPanelView, sState);
            }
        }
    }

    /**
     * 批量推送曲目列表（含专辑）。
     *
     * @param titles  标题
     * @param artists 艺术家
     * @param albums  专辑（可 null；长度不足时按空处理）
     */
    public static boolean setTrackList(String[] titles, String[] artists, String[] albums) {
        if (titles == null) {
            titles = new String[0];
        }
        if (artists == null) {
            artists = new String[0];
        }
        final int n = Math.min(titles.length, artists.length);
        if (n == 0 && sState.queueView) {
            // 队列视图刚打开时，C++ 那一拍可能还没把引擎队列同步过来，
            // 先推了一份 0 首 —— 不能拿它把列表清空（用户看到「第一次进歌单是空的」）。
            // 真正的队列马上会到（C++ 侧 queueTracksVersion 变了会重推）。
            Native.log("UiShell.setTrackList: 队列视图暂空，忽略空列表");
            return false;
        }
        final String[] labels = new String[n];
        sRowTitles = new String[n];
        sRowArtists = new String[n];
        for (int i = 0; i < n; i++) {
            sRowTitles[i] = titles[i] == null ? "" : titles[i];
            sRowArtists[i] = artists[i] == null ? "" : artists[i];
            final String t = titles[i] == null ? "" : titles[i];
            final String a = artists[i] == null ? "" : artists[i];
            final String al = (albums != null && i < albums.length && albums[i] != null)
                    ? albums[i] : "";
            // 列表行显示「标题 — 艺术家 · 专辑」；缺项自动省略，不留分隔符。
            // 为什么带专辑：主流音乐软件的列表副行是「艺术家 · 专辑」，
            // 只有艺术家时同一歌手的多首歌看起来一模一样（2026-12-15 用户反馈）。
            final StringBuilder sb = new StringBuilder(t);
            if (a.length() > 0) {
                sb.append(" — ").append(a);
            }
            if (al.length() > 0) {
                sb.append(" · ").append(al);
            }
            labels[i] = sb.toString();
        }
        final boolean labelsChanged = !java.util.Arrays.equals(labels, sState.queue);
        final long fadeNow = SystemClock.uptimeMillis();
        final boolean canListFade = labelsChanged && sListFadePrimed && sRoot != null
                && sPanel != null && sThemed != null && sForm == FormState.Form.Large
                && !sState.queueView && !sState.minePageOpen && !sheetOpenNow()
                && sMorphContent == null && sColorFadeView == null
                && sListFadeView == null && sTabSlideOverlay == null
                && sRippleOverlay == null
                && fadeNow >= sSuppressListFadeUntil;
        final android.graphics.Bitmap oldList = canListFade ? captureListContent() : null;
        synchronized (sState) {
            sState.queue = labels;
            sState.rowSources = new String[0]; // 由 Backend.pushList 紧随其后用 setRowSources 补齐
            // 只有「队列视图」时，queue 才等同播放队列，queueIndex 才对得上；
            // 浏览列表（歌单/搜索/推荐）不能拿播放队列的下标去夹、更不能默认选 0。
            if (sState.queueView) {
                if (sState.queue.length > 0 && sState.queueIndex < 0) {
                    sState.queueIndex = 0;
                }
                if (sState.queueIndex >= sState.queue.length) {
                    sState.queueIndex = sState.queue.length - 1;
                }
            }
        }
        Native.log("UiShell.setTrackList: " + n + " 首");
        finishRippleNow();
        if (sRoot == null) {
            if (oldList != null && !oldList.isRecycled()) oldList.recycle();
            return false;
        }
        bindState();
        sListFadePrimed = true;
        if (oldList != null) {
            addListFade(oldList);
        }
        return true;
    }

    /**
     * 推送歌词（native → dex）：每行是 `毫秒|文本`。
     *
     * <h2>为什么用「一个字符串数组 + 竖线分隔」而不传对象</h2>
     *
     * dex 在 native 的 class 搜索路径之外，传自定义类型要额外注册类，
     * 出错只在运行期暴露。而歌词是**一次性大块数据**（几百行），
     * 用扁平数组一次过桥比分批调用便宜得多。
     *
     * 时间在前、文本在后，因为有时间就一定有时间（文本可能为空行，
     * 表示"这一句唱完了"——LRC 里空行有意义，不能丢）。
     */
    public static boolean setLyrics(String[] lines) {
        final String[] safe = lines == null ? new String[0] : lines;
        final int n = safe.length;
        final long[] times = new long[n];
        final String[] texts = new String[n];
        final long[][] cStarts = new long[n][];
        final long[][] cEnds = new long[n][];
        for (int i = 0; i < n; i++) {
            final String raw = safe[i] == null ? "" : safe[i];
            final int bar = raw.indexOf('|');
            if (bar < 0) {
                times[i] = 0;
                texts[i] = stripLyricTags(raw);
                continue;
            }
            long ms = 0;
            for (int k = 0; k < bar; k++) {
                final char c = raw.charAt(k);
                if (c < '0' || c > '9') {
                    break;
                }
                ms = ms * 10 + (c - '0');
            }
            times[i] = ms;
            final String rest = raw.substring(bar + 1);
            final int bar2 = rest.indexOf('|');
            final String textPart = bar2 < 0 ? rest : rest.substring(0, bar2);
            texts[i] = stripLyricTags(textPart);
            if (bar2 >= 0) {
                // 逐字时间：a,b;a,b;...（相对行首毫秒）。解析成绝对毫秒数组。
                final String[] items = rest.substring(bar2 + 1).split(";");
                final long[] cs = new long[items.length];
                final long[] ce = new long[items.length];
                int got = 0;
                for (String it : items) {
                    final int comma = it.indexOf(',');
                    if (comma <= 0) {
                        continue;
                    }
                    try {
                        cs[got] = ms + Long.parseLong(it.substring(0, comma).trim());
                        ce[got] = ms + Long.parseLong(it.substring(comma + 1).trim());
                        got++;
                    } catch (Throwable ignored) {
                    }
                }
                if (got > 0) {
                    cStarts[i] = java.util.Arrays.copyOf(cs, got);
                    cEnds[i] = java.util.Arrays.copyOf(ce, got);
                }
            }
        }
        synchronized (sState) {
            sState.setLyricLines(times, texts, cStarts, cEnds);
        }
        Native.log("UiShell.setLyrics: " + n + " 行");
        if (sRoot == null) {
            return false;
        }
        bindState();
        if (sFloatView != null) sFloatView.invalidate();
        return true;
    }
    /**
     * 去掉歌词里的逐字时间标签。
     *
     * 网易云 yrc 的行长这样：[225695,3970]<0,250,0>心<250,560,0>碎<810,0,0>…
     * 直接显示就是截图里那串乱码。把所有 [a,b] 与 <a,b,c> 都剥掉只留字。
     */
    /** 平台翻译/罗马音与 setLyrics 的主歌词行对齐后回填。 */
    public static boolean setLyricsExtras(String[] trans, String[] roma) {
        synchronized (sState) {
            sState.setLyricExtras(trans, roma);
        }
        if (sRoot == null) return false;
        bindState();
        if (sFloatView != null) sFloatView.invalidate();
        return true;
    }

    private static String stripLyricTags(String s) {
        if (s == null || s.isEmpty()) {
            return "";
        }
        String t = s.replaceAll("\\[\\d+,\\d+\\]", "");
        t = t.replaceAll("<\\d+,\\d+,\\d+>", "");
        return t.trim();
    }
    /** 展开/收起歌词页（用户点「词」按钮）。 */
    public static boolean setLyricPageOpen(boolean open) {
        synchronized (sState) {
            sState.lyricPageOpen = open;
        }
        Native.log("UiShell.setLyricPageOpen: " + open);
        if (sRoot == null) {
            return false;
        }
        // 歌词页会影响**哪一屏可见**，所以要重建内容（不是只刷新数据）。
        rebuildPanelContent(sForm);
        return true;
    }

    /**
     * 轻量进度推送（native → dex，高频调用，约 4 次/秒）。
     *
     * <h2>为什么不用 applyNativeState</h2>
     *
     * 那个入口有 9 个参数、其中 5 个是"没变化也要传 null"。进度是**每秒
     * 4 次**的高频推送，每次都构造一堆 null 既慢又容易传错位置。
     * 这里只传真正会变的三样：位置、时长、是否在播。
     *
     * @param positionSec 已播秒数
     * @param durationSec 总时长秒数（<=0 表示未知）
     * @param playing     是否在播放
     */
    /** 毫秒级进度推送：歌词逐字/扫光用；面板文字仍按秒。 */
    public static void updateProgressMs(int positionMs, int durationMs, boolean playing) {
        updateProgress(positionMs / 1000, durationMs / 1000, playing);
        synchronized (sState) {
            sState.positionMs = positionMs;
        }
        if (sRoot != null && sPanel != null) {
            sPanel.invalidate();
        }
        if (sFloatView != null) {
            sFloatView.invalidate();
        }
    }

    public static void updateProgress(int positionSec, int durationSec, boolean playing) {
        synchronized (sState) {
            sState.positionSeconds = positionSec;
            sState.positionMs = positionSec * 1000L;
            if (durationSec > 0) {
                sState.durationSeconds = durationSec;
                sState.progressPercent = Math.max(0,
                        Math.min(100, Math.round(100f * positionSec / durationSec)));
            } else if (sState.durationSeconds > 0) {
                sState.progressPercent = Math.max(0,
                        Math.min(100, Math.round(
                                100f * positionSec / sState.durationSeconds)));
            }
            // 本地刚点过播放/暂停的 0.8s 内忽略旧推送，避免图标先弹回去
            //（用户实测：暂停时按钮会「暂停→开始→暂停」弹一下）。
            if (android.os.SystemClock.uptimeMillis() >= sState.playHoldUntilMs) {
                sState.playing = playing;
            }
        }
        if (sRoot == null) {
            return;
        }
        // 只刷进度相关的三样，不重建列表。
        final View elapsed = sPanelView == null ? null : sPanelView.find(PanelView.ROLE_ELAPSED);
        final View duration = sPanelView == null ? null : sPanelView.find(PanelView.ROLE_DURATION);
        final View bar = sPanelView == null ? null : sPanelView.find(PanelView.ROLE_PROGRESS);
        setTextIfTextView(elapsed, UiState.formatTime(positionSec));
        setTextIfTextView(duration, UiState.formatTime(durationSec));
        if (bar instanceof ComponentFactory.CanvasProgress) {
            ((ComponentFactory.CanvasProgress) bar).setProgressCompat(sState.displayPercent());
        }
        final View circleView = sPanelView == null ? null
                : sPanelView.find(PanelView.ROLE_COVER);
        if (circleView instanceof ComponentFactory.CirclePillView) {
            final ComponentFactory.CirclePillView cp =
                    (ComponentFactory.CirclePillView) circleView;
            cp.setPercent(sState.displayPercent());
            cp.setPlaying(playing);
        }
        setTextIfTextView(sPanelView == null ? null : sPanelView.find(PanelView.ROLE_PLAY),
                playing ? "⏸" : "▶");

        // 歌词页开着时，当前行也要跟着进度走。
        // 为什么在这里做而不调 bindState：bindState 会重设进度条监听器与
        // 列表适配器（每次都 new 一个监听器对象），在 4 次/秒的频率下
        // 会产生不必要的分配。这里只写三个 TextView。
        if (sPanelView != null && sPanelView.find(PanelView.ROLE_LYRIC_BODY) != null) {
            final long posMs = (long) positionSec * 1000L;
            final int idx = sState.activeLyricAt(posMs);
            final int n = sState.lyricTexts.length;
            final String bodyText;
            final String prevText;
            final String nextText;
            if (n == 0) {
                bodyText = "暂无歌词";
                prevText = "";
                nextText = "";
            } else if (idx < 0) {
                bodyText = sState.lyricTexts[0];
                prevText = "";
                nextText = n > 1 ? sState.lyricTexts[1] : "";
            } else {
                bodyText = sState.lyricTexts[idx];
                prevText = idx > 0 ? sState.lyricTexts[idx - 1] : "";
                nextText = idx + 1 < n ? sState.lyricTexts[idx + 1] : "";
            }
            setTextIfTextView(sPanelView.find(PanelView.ROLE_LYRIC_BODY), bodyText);
            setTextIfTextView(sPanelView.find(PanelView.ROLE_LYRIC_PREV), prevText);
            setTextIfTextView(sPanelView.find(PanelView.ROLE_LYRIC_NEXT), nextText);
        }
    }

    private static void setTextIfTextView(View v, String text) {
        if (v instanceof android.widget.TextView) {
            android.widget.TextView tv = (android.widget.TextView) v;
            CharSequence cur = tv.getText();
            // 文本没变就不要 setText：进度每秒回调 4 次，每次都重设会把
            // 跑马灯/文字重排打回去，表现就是歌词一闪一闪。
            if (cur != null && cur.toString().equals(text)) {
                return;
            }
            tv.setText(Lang.t(text));
        }
    }

    /**
     * 主线程泵：native 需要「稍后在主线程执行一段自己的逻辑」时调它。
     *
     * <h2>为什么需要这个入口（2026-12-15 的 0 首事故）</h2>
     *
     * native 的 `core::MainThread` 是一个任务队列：任意线程 `post()` 入队，
     * 主线程 `drain()` 执行。但「把 drain 排进主线程消息队列」这件事必须由
     * Java 的 Handler 完成——native 自己做不到。
     *
     * `thread.hpp` 的注释明确写了「UI 层就绪后调 installPump()」，但**从来没人调**。
     * 后果：`post()` 只入队、永不执行。表现为扫描完成 7 首、回调也跑了，
     * 但推给 dex 的那一步永远不执行 → 界面一直「0 首 / 暂无条目」。
     *
     * 这个方法是那个缺失的泵：把 drain 排到主线程，drain 时再回 native 执行任务。
     */
    public static void scheduleMainThreadDrain() {
        mainHandler().post(new Runnable() {
            @Override
            public void run() {
                Native.drainMainThread();
            }
        });
    }

    /** 当前状态快照（诊断用，也方便 native 校验回填是否生效）。 */
    public static String describeUiState() {
        return "form=" + sState.form.name()
                + " title=" + (sState.title == null ? "null" : sState.title)
                + " playing=" + sState.playing
                + " progress=" + sState.progressPercent
                + " queue=" + sState.queue.length
                + " index=" + sState.queueIndex
                + " loop=" + sState.loop
                + " filter=" + (sState.filter == null ? "-" : sState.filter);
    }

    /** native 把真实的三开关值同步过来（以 C++ 的 ui.json 为准）。 */
    public static void setMineToggles(boolean reverb, boolean upload, boolean miniOff) {
        sState.reverbOn = reverb;
        sState.uploadOn = upload;
        sState.miniOff = miniOff;
        if (sRoot != null && sState.minePageOpen) {
            rebuildPanelContent(sForm);
        }
    }

    /** native 推送扫码登录二维码（模块点阵）+ 状态文本。 */
    public static void setQr(byte[] cells, int modules, String status) {
        sState.qrCells = cells;
        sState.qrModules = modules;
        sState.qrStatus = status == null ? "" : status;
        if (sQrZoomView != null) {
            sQrZoomView.setCells(cells, modules);
        }
        if (sRoot != null && sState.minePageOpen) {
            bindState();
        }
    }

    /** native→dex：当前歌源的子页签（每个源各不相同）+ 当前选中的下标。 */
    public static void setRecTabs(String[] names, int current) {
        final String[] arr = (names == null) ? new String[0] : names;
        boolean changed = (sState.recTabs == null || sState.recTabs.length != arr.length
                || sState.recTab != current);
        if (!changed) {
            for (int i = 0; i < arr.length; ++i) {
                if (!arr[i].equals(sState.recTabs[i])) {
                    changed = true;
                    break;
                }
            }
        }
        sState.recTabs = arr;
        sState.recTab = current;
        if (changed && sRoot != null && sForm == FormState.Form.Large) {
            rebuildPanelContent(sForm);
        }
        finishRippleNow();
    }

    // ---- 二维码放大层（点「我的」页里的小二维码 → 居中大码，点任意处关闭）----
    private static FrameLayout sQrZoom;
    private static ComponentFactory.QrView sQrZoomView;

    static void toggleQrZoom() {
        if (sRoot == null || sThemed == null) {
            return;
        }
        if (sQrZoom != null) {
            try {
                sRoot.removeView(sQrZoom);
            } catch (Throwable ignored) {
            }
            sQrZoom = null;
            sQrZoomView = null;
            return;
        }
        final FrameLayout scrim = new FrameLayout(sThemed);
        scrim.setBackgroundColor(0xCC000000);
        scrim.setClickable(true);
        final ComponentFactory.QrView big = new ComponentFactory.QrView(sThemed);
        big.setCells(sState.qrCells, sState.qrModules);
        scrim.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleQrZoom();
            }
        });
        final int rw = sRoot.getWidth() > 0 ? sRoot.getWidth() : 1080;
        final int rh = sRoot.getHeight() > 0 ? sRoot.getHeight() : 1920;
        final int side = Math.max(360, Math.min(Math.round(rw * 0.82f), Math.round(rh * 0.60f)));
        final FrameLayout.LayoutParams lp =
                new FrameLayout.LayoutParams(side, side, Gravity.CENTER);
        scrim.addView(big, lp);
        sRoot.addView(scrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        sQrZoom = scrim;
        sQrZoomView = big;
        Native.log("UiShell.toggleQrZoom: 放大 " + side + "px");
    }

    // ── 游戏内界面门控（2026-12-18）──────────────────────────────
    // 背包/容器/附魔台等任何游戏界面、暂停菜单打开时隐藏整个面板，关掉后恢复。
    // 数据源：宿主 org.levimc.launcher.preloader.PreloaderInput 的
    // isPauseMenuOpen() / isHudScreenOpen()（public static boolean）。
    //
    // 为什么在 Java 侧反射调：native 主循环线程是 AttachCurrentThread 进来的，
    // FindClass 只走系统类加载器，看不到启动器自己的类（实测两个接口都 -1）。
    // 这里用 UiShell 自己的 ClassLoader —— native 建 InMemoryDexClassLoader 时
    // 父加载器就是 activity.getClassLoader()，能看见启动器的类。
    private static java.lang.reflect.Method sMPauseOpen;
    private static java.lang.reflect.Method sMHudScreenOpen;
    private static java.lang.reflect.Method sMMenuOpen;
    private static boolean sGuiProbeTried;
    /** 是否因游戏内界面/暂停菜单打开而隐藏。 */
    private static boolean sGuiHidden;
    private static int sGuiHits;
    private static int sGuiLastPs = -2;
    private static int sGuiLastHs = -2;

    private static void initGuiProbe() {
        if (sGuiProbeTried) {
            return;
        }
        sGuiProbeTried = true;
        try {
            final ClassLoader cl = UiShell.class.getClassLoader();
            final Class<?> c = Class.forName(
                    "org.levimc.launcher.preloader.PreloaderInput", false, cl);
            sMPauseOpen = c.getMethod("isPauseMenuOpen");
            sMHudScreenOpen = c.getMethod("isHudScreenOpen");
            try {
                sMMenuOpen = c.getMethod("isShowingMenu");
            } catch (Throwable ignored) {
                sMMenuOpen = null;
            }
            Native.log("UiShell.guiProbe: PreloaderInput 已解析");
        } catch (Throwable t) {
            Native.log("UiShell.guiProbe: 解析失败 " + t);
        }
    }

    /** 1=开 0=关 -1=拿不到。 */
    private static int probeFlag(java.lang.reflect.Method m) {
        if (m == null) {
            return -1;
        }
        try {
            final Object r = m.invoke(null);
            return (r instanceof Boolean && ((Boolean) r).booleanValue()) ? 1 : 0;
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 实际可见性 = sVisible && 未被游戏界面门控隐藏。 */
    private static void applyRootVisibility() {
        final View root = sRoot;
        if (root == null) {
            return;
        }
        root.setVisibility((sVisible && !sGuiHidden) ? View.VISIBLE : View.GONE);
    }

    public static void setControls(int favorited, int repeatAll, int volumePct, int playMode,
                                   int autoPlay, int continueOutsideWorld, int sourceIndex,
                                   int alphaPct, int queueView, int reverb, int upload,
                                   int miniOff, int english) {
        final boolean en = english != 0;
        final boolean langChanged = (sState.english != en);
        sState.english = en;
        Lang.setEnglish(en);
        sState.loop = repeatAll != 0;
        sState.volume = Math.max(0, Math.min(100, volumePct));
        sState.playMode = Math.max(0, Math.min(3, playMode));
        sState.autoPlay = autoPlay != 0;
        sState.continueOutsideWorld = continueOutsideWorld != 0;
        final int prevSource = sState.sourceIndex;
        sState.sourceIndex = Math.max(0, Math.min(SOURCE_COUNT - 1, sourceIndex));
        // 面板"不透明度"是整块面板的统一 alpha（35..100），背景保持不透明后再乘它；
        // 不再叠在 0xD9 背景上（旧定义会出现 85%×85%=72% 的双重变淡）。
        final int op = clampOpacity(alphaPct);
        sAlphaPct = op;
        sState.panelAlphaPct = op;
        sState.panelAlpha = op / 100f;
        refreshLayerAlphas();
        sState.reverbOn = reverb != 0;
        sState.uploadOn = upload != 0;
        sState.miniOff = miniOff != 0;
        // 播放队列（歌单）视图：以前这个参数根本没存，Java 永远不知道 C++ 切了没有。
        sState.queueView = queueView != 0;
        if (langChanged && sPanelView != null) {
            // 语言切换要重建文字（所有按钮/标题都是创建时写死的文案）。
            rebuildPanelContent(sForm);
        } else if (sPanelView != null) {
            if (prevSource != sState.sourceIndex) {
                // 歌源 chip 的名称/颜色/当前源列表在构建时写死；源变了重建一次。
                rebuildPanelContent(sForm);
            } else {
                FormState.bind(sPanelView, sState);
            }
        }
    }
    /** 3D 歌词设置回显（C++ pushWorld → 这里）：mask + 5 个 0..100 的百分比。 */
    /** C++ 推当前播歌曲的来源缩写（NE/KC/KG/LC/QQ）。 */
    public static void setTrackSource(String code) {
        sState.trackSource = code == null ? "" : code;
        if (sPanelView != null) FormState.bind(sPanelView, sState);
    }
    public static void setWorld(int mask, int distPct, int liftPct, int pxPct,
                                int adaptPct, int delayPct, int glowPct, int groundGlow,
                                int colorIdx) {
        sState.wColorIndex = Math.max(0, Math.min(6, colorIdx));
        sState.w3dOn = (mask & 1) != 0;
        sState.wFollow = (mask & 4) != 0;
        sState.wFollowV = (mask & 8) != 0;
        sState.wKeep = (mask & 16) != 0;
        sState.wReveal = (mask & 32) != 0;
        sState.wWall = (mask & 64) != 0;
        sState.wFaceLock = (mask & 128) != 0;
        sState.wMerge = (mask & 256) != 0;
        sState.wPop = (mask & 512) != 0;
        sState.wAdaptive = (mask & 1024) != 0;
        sState.wGlow = (mask & 2048) != 0;
        sState.wGroundGlow = (mask & 4096) != 0;
        sState.wWiggle = (mask & 8192) != 0;
        sState.wViewFollow = (mask & 16384) != 0;
        sState.wInertia = (mask & 32768) != 0;
        sState.wTrans = (mask & (1 << 18)) != 0;
        sState.wRoma = (mask & (1 << 19)) != 0;
        sState.wDistPct = clampPct(distPct);
        sState.wLiftPct = clampPct(liftPct);
        sState.wPxPct = clampPct(pxPct);
        sState.wAdaptPct = clampPct(adaptPct);
        sState.wDelayPct = clampPct(delayPct);
        sState.wGlowPct = clampPct(glowPct);
        if (sPanelView != null) FormState.bind(sPanelView, sState);
    }
    /** 3D 歌词方案：0 本项目 / 1 上游。 */
    public static void setWorldScheme(int scheme) {
        final int next = Math.max(0, Math.min(1, scheme));
        if (sState.wScheme == next) return;
        sState.wScheme = next;
        if (sPanelView != null) {
            if (sState.worldPageOpen) rebuildPanelContent(sForm);
            else FormState.bind(sPanelView, sState);
        }
    }

    /** 弹出/消失预设回填。 */
    public static void setWorldAnimations(int popPreset, int exitPreset) {
        sState.wPopPreset = Math.max(0, Math.min(2, popPreset));
        sState.wExitPreset = Math.max(0, Math.min(4, exitPreset));
        if (sPanelView != null) FormState.bind(sPanelView, sState);
    }
    /** 收藏页云端歌单名回显（C++ pushPlaylists → 这里）。 */
    public static void setPlaylists(String[] names, int favView) {
        sState.playlists = names == null ? new String[0] : names;
        sState.favInPlaylist = favView != 0;
        if (sPanelView != null) FormState.bind(sPanelView, sState);
        Native.log("UiShell.setPlaylists: " + sState.playlists.length
                + " 个 favView=" + favView);
        finishRippleNow();
    }
    private static int clampPct(int v) {
        return v < 0 ? 0 : (v > 100 ? 100 : v);
    }
    /** 3D 歌词设置滑块：把 0..100 的百分比格式化成面板上那一行文字。 */
    static String worldLabelText(String key, int pct) {
        pct = clampPct(pct);
        if ("dist".equals(key)) {
            return String.format(java.util.Locale.US, "距离  %.1f 格", 1.0f + pct * 0.09f);
        }
        if ("lift".equals(key)) {
            return String.format(java.util.Locale.US, "离准星高度  %.2f 格", pct * 0.015f);
        }
        if ("px".equals(key)) {
            return String.format(java.util.Locale.US, "字号  %.4f", 0.0020f + pct * 0.00028f);
        }
        if ("adaptstr".equals(key)) {
            return "跑动后退强度  " + pct + "%";
        }
        if ("delay".equals(key)) {
            return String.format(java.util.Locale.US, "3D 歌词延迟  %+d ms", -500 + pct * 10);
        }
        if ("glowstr".equals(key)) {
            return "发光亮度  " + pct + "%";
        }
        return key + "  " + pct + "%";
    }

    /** 3D 歌词数值滑块：拖动只改本地值，松手才报给 C++（避免拖动中疯狂重建/发请求）。 */
    static void worldSliderChanged(String key, int pct, boolean committed) {
        pct = clampPct(pct);
        if ("dist".equals(key)) {
            sState.wDistPct = pct;
        } else if ("lift".equals(key)) {
            sState.wLiftPct = pct;
        } else if ("px".equals(key)) {
            sState.wPxPct = pct;
        } else if ("adaptstr".equals(key)) {
            sState.wAdaptPct = pct;
            sState.wAdaptive = pct > 0;
        } else if ("delay".equals(key)) {
            sState.wDelayPct = pct;
        } else if ("glowstr".equals(key)) {
            sState.wGlowPct = pct;
        }
        if (committed) {
            // 最终值：走完整本地动作（状态 + 绑定 + 持久化）。
            dispatchAction("world." + key + "=" + pct);
        } else {
            // 拖动中实时推给 native/后端（不落盘、不重建 UI），3D 歌词立刻跟随。
            final long now = SystemClock.uptimeMillis();
            if (pct != sLastWorldLivePct || !key.equals(sLastWorldLiveKey)
                    || now - sLastWorldLiveAt >= 45L) {
                sLastWorldLiveKey = key;
                sLastWorldLivePct = pct;
                sLastWorldLiveAt = now;
                NativeSink.safeAction("world.live." + key + "=" + pct);
            }
        }
    }

    /** 音量滑块：拖动中实时把音量推给播放器（节流），松手再走完整动作并落盘。 */
    static void volumeSliderChanged(int pct, boolean committed) {
        pct = clampPct(pct);
        final boolean changed = sState.volume != pct;
        sState.volume = pct;
        if (committed) {
            sLastVolumeLivePct = pct;
            sLastVolumeLiveAt = SystemClock.uptimeMillis();
            dispatchAction("volume=" + pct);
        } else if (changed) {
            final long now = SystemClock.uptimeMillis();
            if (now - sLastVolumeLiveAt >= 25L) {
                sLastVolumeLivePct = pct;
                sLastVolumeLiveAt = now;
                NativeSink.safeAction("volume.live=" + pct);
            }
        }
    }
    /** 面板透明度滑块：松手时应用并重建面板背景（拖动只动滑块本身）。 */
    /** 整块面板不透明度（35..100，100 = 完全不透明）。 */
    static int clampOpacity(int pct) {
        return Math.max(35, Math.min(100, pct));
    }

    static int panelOpacity() {
        return sState.panelAlphaPct;
    }

    /**
     * 设置页滑条实时改整块面板不透明度：拖拽中只改 View.alpha（不重建，避免滑条被销毁），
     * 松手再通知 C++/后端持久化。旧 alphaSliderChanged 保持兼容，语义相同。
     */
    static void panelOpacityChanged(int pct, boolean committed) {
        final int op = clampOpacity(pct);
        sAlphaPct = op;
        sState.panelAlphaPct = op;
        sState.panelAlpha = op / 100f;
        ComponentFactory.setPanelAlpha(op);
        refreshLayerAlphas();
        if (committed) {
            sActions++;
            Native.log("UiShell: 面板背景不透明度 -> " + op + "%");
            NativeSink.safeAction("alpha=" + op);
        }
    }

    static int contentOpacity() {
        return Math.max(35, Math.min(100, sContentAlphaPct));
    }

    static int sheetOpacity() {
        return Math.max(35, Math.min(100, sSheetAlphaPct));
    }

    /** 控件/内容区域透明度：只压直接内容子 View，背景和滑层各自独立。 */
    static void contentOpacityChanged(int pct, boolean committed) {
        sContentAlphaPct = clampOpacity(pct);
        refreshLayerAlphas();
        if (committed) {
            sActions++;
            saveLayerPrefs();
            Native.log("UiShell: 控件区域不透明度 -> " + sContentAlphaPct + "%");
        }
    }

    /** 滑层区域透明度：只改滑层卡片 alpha，不重播滑层展开动画。 */
    static void sheetOpacityChanged(int pct, boolean committed) {
        sSheetAlphaPct = clampOpacity(pct);
        refreshLayerAlphas();
        if (committed) {
            sActions++;
            saveLayerPrefs();
            Native.log("UiShell: 滑层区域不透明度 -> " + sSheetAlphaPct + "%");
        }
    }

    private static void loadLayerPrefs(Context ctx) {
        try {
            final android.content.SharedPreferences p =
                    ctx.getSharedPreferences(PREFS_LAYERS, Context.MODE_PRIVATE);
            sContentAlphaPct = Math.max(35, Math.min(100, p.getInt("content", 100)));
            sSheetAlphaPct = Math.max(35, Math.min(100, p.getInt("sheet", 100)));
        } catch (Throwable t) {
            sContentAlphaPct = 100;
            sSheetAlphaPct = 100;
        }
    }

    private static void saveLayerPrefs() {
        if (sActivity == null) return;
        try {
            sActivity.getSharedPreferences(PREFS_LAYERS, Context.MODE_PRIVATE)
                    .edit().putInt("content", sContentAlphaPct)
                    .putInt("sheet", sSheetAlphaPct).apply();
        } catch (Throwable ignored) {}
    }

    private static void loadPillPrefs(Context ctx) {
        try {
            final android.content.SharedPreferences p =
                    ctx.getSharedPreferences(PREFS_PILL, Context.MODE_PRIVATE);
            sBarWdp = Math.max(240, Math.min(560, p.getInt("bw", 336)));
            sBarHdp = Math.max(48, Math.min(96, p.getInt("bh", 52)));
            sPillAlphaPct = Math.max(0, Math.min(100, p.getInt("alpha", 50)));
            sPillCollapseSec = Math.max(0, Math.min(60, p.getInt("collapse", 5)));
            sPillNotifyOn = p.getBoolean("notify", true);
            sPillNotifySec = Math.max(0, Math.min(10, p.getInt("notifySec", 2)));
            sSmallCapsuleMode = p.getBoolean("capsule", false);
            sMedCollapseOn = p.getBoolean("medAuto", false);
            sOutsideCollapseOn = p.getBoolean("outsideCollapse", true);
            sCacheNext = Math.max(0, Math.min(10, p.getInt("cacheNext", 2)));
            sMedCollapseSec = Math.max(1, Math.min(60, p.getInt("medSec", 10)));
        } catch (Throwable ignored) {
            sSmallCapsuleMode = false;
            sBarWdp = 336;
            sBarHdp = 52;
            sPillAlphaPct = 50;
            sPillCollapseSec = 5;
            sPillNotifyOn = true;
            sPillNotifySec = 2;
            sMedCollapseOn = false;
            sMedCollapseSec = 10;
            sOutsideCollapseOn = true;
        }
        if (sSmallCapsuleMode && sForm == FormState.Form.Bar) {
            sForm = FormState.Form.Circle;
            sState.form = FormState.Form.Circle;
            sPillFrom = sState.miniOff ? FormState.Form.Large : FormState.Form.Medium;
        } else if (!sSmallCapsuleMode && sForm == FormState.Form.Circle) {
            sForm = FormState.Form.Bar;
            sState.form = FormState.Form.Bar;
        }
    }

    private static void savePillPrefs() {
        if (sActivity == null) return;
        try {
            sActivity.getSharedPreferences(PREFS_PILL, Context.MODE_PRIVATE)
                    .edit().putInt("bw", sBarWdp).putInt("bh", sBarHdp)
                    .putInt("alpha", sPillAlphaPct).putInt("collapse", sPillCollapseSec)
                    .putBoolean("notify", sPillNotifyOn)
                    .putInt("notifySec", sPillNotifySec)
                    .putBoolean("capsule", sSmallCapsuleMode)
                    .putBoolean("medAuto", sMedCollapseOn)
                    .putBoolean("outsideCollapse", sOutsideCollapseOn)
                    .putInt("cacheNext", sCacheNext)
                    .putInt("medSec", sMedCollapseSec).apply();
        } catch (Throwable ignored) {}
    }

    static void setCacheNext(int n) {
        sCacheNext = Math.max(0, Math.min(10, n));
        sState.cacheNext = sCacheNext;
        savePillPrefs();
    }

    static int barWidthDp() { return sBarWdp; }
    static int barHeightDp() { return sBarHdp; }
    static int barHomeX() { return sBarX; }
    static int barHomeY() { return sBarY; }
    static boolean medCollapseOn() { return sMedCollapseOn; }

    static boolean outsideCollapseOn() { return sOutsideCollapseOn; }

    static void outsideCollapseOnChanged(boolean on) {
        sOutsideCollapseOn = on;
        savePillPrefs();
    }
    static int medCollapseSec() { return sMedCollapseSec; }

    static void medCollapseOnChanged(boolean on) {
        sMedCollapseOn = on;
        savePillPrefs();
        noteUserTap();
        if (sForm == FormState.Form.Medium) watchPillIdle();
    }

    static void medCollapseSecChanged(int sec, boolean committed) {
        sMedCollapseSec = Math.max(1, Math.min(60, sec));
        if (committed) {
            savePillPrefs();
            if (sForm == FormState.Form.Medium) watchPillIdle();
        }
    }

    static void barSizeChanged(int wdp, int hdp, boolean committed) {
        sBarWdp = Math.max(240, Math.min(560, wdp));
        sBarHdp = Math.max(48, Math.min(96, hdp));
        if (!committed) return;
        savePillPrefs();
        if (sForm == FormState.Form.Bar) {
            final DragController.Rect nr = FormState.rectFor(FormState.Form.Bar, sDrag, false);
            panelRect().x = nr.x;
            panelRect().y = nr.y;
            panelRect().w = nr.w;
            panelRect().h = nr.h;
            applyPanelRect();
            rebuildPanelContent(sForm);
        } else if (sForm == FormState.Form.Circle) {
            final DragController.Rect nr = FormState.rectFor(FormState.Form.Circle, sDrag, false);
            panelRect().x = nr.x;
            panelRect().y = nr.y;
            panelRect().w = nr.w;
            panelRect().h = nr.h;
            applyPanelRect();
            rebuildPanelContent(sForm);
        }
    }

    static int pillAlphaPct() { return sPillAlphaPct; }
    static int pillCollapseSec() { return sPillCollapseSec; }
    static boolean pillNotifyOn() { return sPillNotifyOn; }
    static int pillNotifySec() { return sPillNotifySec; }
    static boolean pillNotifyBar() { return sPillNotifyBar; }
    static int pillNotifyWidthDp() { return sPillNotifyWdp > 0 ? sPillNotifyWdp : sBarWdp; }
    static boolean smallCapsuleMode() { return sSmallCapsuleMode; }

    private static void smallModeChanged(boolean capsule) {
        if (sSmallCapsuleMode == capsule) return;
        sSmallCapsuleMode = capsule;
        sPillNotifyPending = false;
        sPillNotifyBar = false;
        if (capsule) {
            sPillFrom = FormState.Form.Bar;
            // 胶囊是链条的最后一档：保留当前 大/中/小，由收起或闲置逐步到胶囊。
            watchPillIdle();
        } else {
            if (sForm == FormState.Form.Circle || sForm == FormState.Form.CircleNotify) {
                setForm("bar", true);
            }
        }
        savePillPrefs();
    }

    static void pillAlphaChanged(int pct, boolean committed) {
        sPillAlphaPct = Math.max(0, Math.min(100, pct));
        refreshLayerAlphas();
        if (committed) savePillPrefs();
    }

    static void pillCollapseSecChanged(int sec, boolean committed) {
        sPillCollapseSec = Math.max(0, Math.min(60, sec));
        if (committed) {
            savePillPrefs();
            if (sForm == FormState.Form.Bar || sForm == FormState.Form.Medium) watchPillIdle();
        }
    }

    static void pillNotifyOnChanged(boolean on) {
        sPillNotifyOn = on;
        savePillPrefs();
    }

    static void pillNotifySecChanged(int sec, boolean committed) {
        sPillNotifySec = Math.max(0, Math.min(10, sec));
        if (committed) savePillPrefs();
    }

    static void noteUserTap() {
        sLastInteractMs = android.os.SystemClock.uptimeMillis();
    }

    private static void watchPillIdle() {
        if (sForm == FormState.Form.Medium) {
            if (!sMedCollapseOn) return;
        } else if (sForm == FormState.Form.Bar) {
            if (!sSmallCapsuleMode) return;
        } else {
            return;
        }
        if (sPillWatchPosted) return;
        sPillWatchPosted = true;
        mainHandler().postDelayed(new Runnable() {
            @Override public void run() {
                sPillWatchPosted = false;
                if (sForm != FormState.Form.Bar && sForm != FormState.Form.Medium) return;
                if (sPillNotifyPending) { watchPillIdle(); return; }
                if (sForm == FormState.Form.Medium) {
                    if (!sMedCollapseOn) return;
                } else if (sPillCollapseSec <= 0) return;
                if (sLastInteractMs <= 0L) sLastInteractMs = android.os.SystemClock.uptimeMillis();
                if (sRoot == null || !sVisible) return;
                if (sheetOpenNow() || sMorph.isRunning() || sPillAnim
                        || sDrag.phase() != DragController.Phase.Idle) {
                    watchPillIdle();
                    return;
                }
                final long idle = android.os.SystemClock.uptimeMillis() - sLastInteractMs;
                final long limit = (sForm == FormState.Form.Medium
                        ? sMedCollapseSec : sPillCollapseSec) * 1000L;
                if (idle >= limit) {
                    if (sForm == FormState.Form.Medium) setForm("bar", true);
                    else setForm("circle", true);
                    return;
                }
                watchPillIdle();
            }
        }, 250L);
    }

    private static void pillNotifyExpand() {
        if (!sSmallCapsuleMode || sPillNotifySec <= 0 || sRoot == null) return;
        final String title = sState.title == null ? "" : sState.title;
        int ext = 100;
        try {
            final android.graphics.Paint p = new android.graphics.Paint();
            p.setTextSize(Tokens.sp(sThemed, 13f));
            final float tw = p.measureText(title);
            final float density = sActivity == null ? 2.75f
                    : sActivity.getResources().getDisplayMetrics().density;
            ext = 30 + Math.round(tw / Math.max(0.5f, density));
        } catch (Throwable ignored) {}
        final int maxExt = Math.max(80, sBarWdp - Math.round(FormState.circleDiameterDp()) - 10);
        sPillNotifyWdp = Math.max(80, Math.min(maxExt, ext));
        sPillNotifyAt = android.os.SystemClock.uptimeMillis();
        sPillNotifyPending = true;
        sPillNotifyBar = true;
        sPillFrom = FormState.Form.Bar;
        if (sForm == FormState.Form.CircleNotify) {
            // 连续切歌：宽度从当前药丸长/缩到新歌名需要的宽度，圆胶囊仍不动。
            final float oldX = panelRect().x;
            final float oldW = panelRect().w;
            sRebuildFromSetForm = true;
            rebuildPanelContent(FormState.Form.CircleNotify);
            sRebuildFromSetForm = false;
            final DragController.Rect nr =
                    FormState.rectFor(FormState.Form.CircleNotify, sDrag, false);
            startPillAnim(FormState.Form.CircleNotify, FormState.Form.CircleNotify,
                    oldX, oldW, nr.x, nr.w, false);
        } else {
            setForm("circlenotify", true);
        }
        schedulePillNotifyBack();
    }

    private static void schedulePillNotifyBack() {
        mainHandler().postDelayed(new Runnable() {
            @Override public void run() {
                if (!sPillNotifyPending) return;
                if (sForm != FormState.Form.CircleNotify) { sPillNotifyPending = false; return; }
                if (sDrag.phase() != DragController.Phase.Idle || sMorph.isRunning()
                        || sPillAnim) {
                    schedulePillNotifyBack();
                    return;
                }
                if (sLastInteractMs > sPillNotifyAt) {
                    sPillNotifyPending = false;
                    sPillNotifyBar = false;
                    if (sForm == FormState.Form.CircleNotify) setForm("circle", true);
                    return;
                }
                final long stay = sPillNotifySec * 1000L;
                if (android.os.SystemClock.uptimeMillis() - sPillNotifyAt >= stay) {
                    sPillNotifyPending = false;
                    sPillNotifyBar = false;
                    setForm("circle", true);
                    return;
                }
                schedulePillNotifyBack();
            }
        }, 200L);
    }

    private static void loadLyricPrefs(Context ctx) {
        try {
            final android.content.SharedPreferences p =
                    ctx.getSharedPreferences(PREFS_LYRIC, Context.MODE_PRIVATE);
            sState.lyricTransOn = p.getBoolean("trans", true);
            sState.lyricRomaOn = p.getBoolean("roma", true);
        } catch (Throwable ignored) {
            sState.lyricTransOn = true;
            sState.lyricRomaOn = true;
        }
    }

    private static void saveLyricPrefs() {
        if (sActivity == null) return;
        try {
            sActivity.getSharedPreferences(PREFS_LYRIC, Context.MODE_PRIVATE)
                    .edit().putBoolean("trans", sState.lyricTransOn)
                    .putBoolean("roma", sState.lyricRomaOn).apply();
        } catch (Throwable ignored) {}
    }

    private static void loadFloatPrefs(Context ctx) {
        try {
            final android.content.SharedPreferences p =
                    ctx.getSharedPreferences(PREFS_FLOAT, Context.MODE_PRIVATE);
            sFloatLyricOn = p.getBoolean("on", false);
            sFloatTransOn = p.getBoolean("trans", true);
            sFloatXFrac = Math.max(0.06f, Math.min(0.94f, p.getFloat("x", 0.5f)));
            sFloatYFrac = Math.max(0.06f, Math.min(0.94f, p.getFloat("y", 0.14f)));
            sFloatFontSizeSp = Math.max(16f, Math.min(40f, p.getFloat("size", 26f)));
            final String fc = p.getString("font", "default");
            sFloatFontChoice = (fc == null || fc.isEmpty()) ? "default" : fc;
        } catch (Throwable t) {
            sFloatLyricOn = false;
            sFloatTransOn = true;
            sFloatXFrac = 0.5f;
            sFloatYFrac = 0.14f;
            sFloatFontSizeSp = 26f;
            sFloatFontChoice = "default";
        }
    }

    private static void saveFloatPrefs() {
        if (sActivity == null) return;
        try {
            sActivity.getSharedPreferences(PREFS_FLOAT, Context.MODE_PRIVATE)
                    .edit().putBoolean("on", sFloatLyricOn).putBoolean("trans", sFloatTransOn)
                    .putFloat("x", sFloatXFrac).putFloat("y", sFloatYFrac)
                    .putFloat("size", sFloatFontSizeSp)
                    .putString("font", sFloatFontChoice).apply();
        } catch (Throwable ignored) {}
    }

    /** 屏幕悬浮歌词挂在 content 根而不是面板 root：面板隐藏时仍独立显示。 */
    private static void installFloatView(ViewGroup host, Context ctx) {
        try {
            if (sFloatView != null) {
                final android.view.ViewParent p = sFloatView.getParent();
                if (p instanceof ViewGroup) ((ViewGroup) p).removeView(sFloatView);
                sFloatView = null;
            }
            if (host == null || ctx == null) return;
            final ComponentFactory.FloatingLyricView v =
                    new ComponentFactory.FloatingLyricView(ctx, sState);
            v.setPosition(sFloatXFrac, sFloatYFrac);
            v.setFontSizeSp(sFloatFontSizeSp);
            v.setTypeface(resolveFloatTypeface());
            v.setLyricEnabled(sFloatLyricOn);
            v.setOnPositionChanged(new Runnable() {
                @Override public void run() {
                    sFloatXFrac = v.xFraction();
                    sFloatYFrac = v.yFraction();
                    saveFloatPrefs();
                }
            });
            host.addView(v, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            sFloatView = v;
        } catch (Throwable t) {
            Native.log("UiShell.installFloatView: " + t);
        }
    }

    private static void setFloatingLyricEnabled(boolean on) {
        sFloatLyricOn = on;
        sState.floatLyricOn = on;
        if (sFloatView != null) {
            sFloatView.setLyricEnabled(on);
            if (on) {
                try { sFloatView.bringToFront(); } catch (Throwable ignored) {}
            }
        }
        saveFloatPrefs();
    }

    /** 6.6.2：纯文本歌词 → 整段显示（不高亮、不自动滚动）。 */
    public static void setLyricPlain(boolean on) {
        if (sState.lyricPlain == on) return;
        sState.lyricPlain = on;
    }

    static boolean floatTransOn() { return sFloatTransOn; }

    static void setFloatTransOn(boolean on) {
        sFloatTransOn = on;
        sState.floatTransOn = on;
        saveFloatPrefs();
        if (sFloatView != null) { try { sFloatView.invalidate(); } catch (Throwable ignored) {} }
    }

    static float floatFontSizeSp() {
        return sFloatFontSizeSp;
    }

    static String floatFontChoice() {
        return sFloatFontChoice;
    }

    static void floatFontSizeChanged(float sp, boolean committed) {
        sFloatFontSizeSp = Math.max(16f, Math.min(40f, sp));
        if (sFloatView != null) sFloatView.setFontSizeSp(sFloatFontSizeSp);
        if (committed) saveFloatPrefs();
    }

    static void setFloatFontChoice(String choice) {
        sFloatFontChoice = (choice == null || choice.isEmpty()) ? "default" : choice;
        refreshFloatTypeface();
        saveFloatPrefs();
    }

    private static android.graphics.Typeface resolveFloatTypeface() {
        try {
            if ("serif".equals(sFloatFontChoice)) {
                return android.graphics.Typeface.create(android.graphics.Typeface.SERIF,
                        android.graphics.Typeface.BOLD);
            }
            if ("mono".equals(sFloatFontChoice)) {
                return android.graphics.Typeface.create(android.graphics.Typeface.MONOSPACE,
                        android.graphics.Typeface.BOLD);
            }
            if (sFloatFontChoice.startsWith("file:")) {
                final String name = sFloatFontChoice.substring(5);
                for (int i = 0; i < sState.fontNames.length; i++) {
                    if (name.equals(sState.fontNames[i]) && i < sState.fontPaths.length) {
                        return android.graphics.Typeface.createFromFile(sState.fontPaths[i]);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return android.graphics.Typeface.DEFAULT_BOLD;
    }

    private static void refreshFloatTypeface() {
        if (sFloatView != null) sFloatView.setTypeface(resolveFloatTypeface());
    }

    /** native→dex：导入/选择字体后更新 3D 字体页与悬浮歌词字体列表。 */
    public static void setFontData(int mode, String file, String[] names, String[] paths) {
        synchronized (sState) {
            sState.worldFontMode = mode;
            sState.worldFontFile = file == null ? "" : file;
            sState.fontNames = names == null ? new String[0] : names;
            sState.fontPaths = paths == null ? new String[0] : paths;
        }
        refreshFloatTypeface();
        if (sRoot != null && (sState.worldPageOpen || sState.floatPageOpen)) {
            rebuildPanelContent(sForm);
        }
    }

    private static void clearListFade() {
        final android.widget.ImageView v = sListFadeView;
        final android.graphics.Bitmap b = sListFadeBmp;
        sListFadeView = null;
        sListFadeBmp = null;
        if (v != null) {
            try { v.animate().cancel(); } catch (Throwable ignored) {}
            try {
                final android.view.ViewParent p = v.getParent();
                if (p instanceof android.view.ViewGroup) {
                    ((android.view.ViewGroup) p).removeView(v);
                }
            } catch (Throwable ignored) {}
            try { v.setImageBitmap(null); } catch (Throwable ignored) {}
        }
        if (b != null && !b.isRecycled()) {
            try { b.recycle(); } catch (Throwable ignored) {}
        }
    }

    private static android.graphics.Bitmap captureListContent() {
        if (sRoot == null || sPanel == null || sThemed == null) return null;
        try {
            final DragController.Rect pr = panelRect();
            final int[] cr = LegacyLayout.libraryContentRectPx(sThemed, pr.w, pr.h);
            return snapshotPanelRect(cr[0], cr[1], cr[2], cr[3], cr[4]);
        } catch (Throwable t) {
            return null;
        }
    }

    private static void addListFade(final android.graphics.Bitmap old) {
        if (old == null) return;
        if (sRoot == null || sThemed == null || sPanel == null) {
            if (!old.isRecycled()) old.recycle();
            return;
        }
        clearListFade();
        try {
            final DragController.Rect pr = panelRect();
            final int[] cr = LegacyLayout.libraryContentRectPx(sThemed, pr.w, pr.h);
            final android.widget.ImageView iv = new android.widget.ImageView(sThemed);
            iv.setImageBitmap(old);
            iv.setScaleType(android.widget.ImageView.ScaleType.FIT_XY);
            iv.setClickable(false);
            iv.setFocusable(false);
            final FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    Math.max(1, Math.round(cr[2])), Math.max(1, Math.round(cr[3])));
            lp.leftMargin = pr.x + Math.round(cr[0]);
            lp.topMargin = pr.y + Math.round(cr[1]);
            lp.gravity = Gravity.TOP | Gravity.START;
            sRoot.addView(iv, lp);
            sListFadeView = iv;
            sListFadeBmp = old;
            iv.animate().alpha(0f).setDuration(LIST_FADE_MS)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator(1.5f))
                    .withEndAction(new Runnable() {
                        @Override
                        public void run() {
                            if (sListFadeView == iv) clearListFade();
                        }
                    }).start();
        } catch (Throwable t) {
            if (!old.isRecycled()) old.recycle();
        }
    }

    private static void clearColorFade() {
        final android.widget.ImageView v = sColorFadeView;
        final android.graphics.Bitmap b = sColorFadeBmp;
        sColorFadeView = null;
        sColorFadeBmp = null;
        if (v != null) {
            try { v.animate().cancel(); } catch (Throwable ignored) {}
            try {
                final android.view.ViewParent p = v.getParent();
                if (p instanceof android.view.ViewGroup) {
                    ((android.view.ViewGroup) p).removeView(v);
                }
            } catch (Throwable ignored) {}
            try { v.setImageBitmap(null); } catch (Throwable ignored) {}
        }
        if (b != null && !b.isRecycled()) {
            try { b.recycle(); } catch (Throwable ignored) {}
        }
    }

    /** 主题色变化前拍下整面板（含根背景），用于一次颜色 crossfade。 */
    private static android.graphics.Bitmap captureColorPanel() {
        // 形态过渡中真实内容被临时隐藏；此时拍下来的面板是空壳，跳过主题旧图淡出。
        if (sPanel == null || sThemed == null || sMorphContent != null) return null;
        final int w = sPanel.getWidth(), h = sPanel.getHeight();
        if (w <= 0 || h <= 0) return null;
        return snapshotPanelRect(0f, 0f, w, h,
                Tokens.dp(sThemed, FormState.radiusFor(sForm)));
    }

    private static void addColorFade(android.graphics.Bitmap bmp) {
        if (bmp == null) return;
        if (sRoot == null || sPanel == null) {
            if (!bmp.isRecycled()) bmp.recycle();
            return;
        }
        clearColorFade();
        final android.widget.ImageView iv = new android.widget.ImageView(
                sThemed != null ? sThemed : sPanel.getContext());
        iv.setImageBitmap(bmp);
        iv.setScaleType(android.widget.ImageView.ScaleType.FIT_XY);
        iv.setClickable(false);
        iv.setFocusable(false);
        sPanel.addView(iv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        sColorFadeView = iv;
        sColorFadeBmp = bmp;
        iv.animate().alpha(0f).setDuration(COLOR_FADE_MS)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.4f))
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        if (sColorFadeView == iv) clearColorFade();
                    }
                }).start();
    }

    /** 先拍旧主题，再换色并重建，最后让旧主题整面板淡出。 */
    private static void withColorTransition(final Runnable apply) {
        clearColorFade();
        final android.graphics.Bitmap old = captureColorPanel();
        apply.run();
        if (sRoot != null) rebuildPanelContent(sForm);
        if (sRoot != null) addColorFade(old);
        else if (old != null && !old.isRecycled()) old.recycle();
    }

    /**
     * 三层透明度：根背景 drawable alpha、内容子 View alpha、滑层卡片 alpha。
     * 不再用 panel.setAlpha，否则背景和内容会被同一个值绑死。
     */
    private static void refreshLayerAlphas() {
        final FrameLayout panel = sPanel;
        if (panel == null) return;
        try {
            final android.graphics.drawable.Drawable bg = panel.getBackground();
            if (bg != null) {
                bg.mutate().setAlpha(Math.round(255f * Math.max(0f, Math.min(1f, sState.panelAlpha))));
            }
            final boolean morphing = sMorphContent != null;
            if (!morphing) {
                float ca = Math.max(0f, Math.min(1f, sContentAlphaPct / 100f));
                if (sForm == FormState.Form.Circle) {
                    ca *= Math.max(0f, Math.min(1f, sPillAlphaPct / 100f));
                }
                final float sa = Math.max(0f, Math.min(1f, sSheetAlphaPct / 100f));
                final int n = panel.getChildCount();
                for (int i = 0; i < n; i++) {
                    final View c = panel.getChildAt(i);
                    if (c == sColorFadeView) continue;
                    if (LegacyLayout.isSheetOverlay(c)) {
                        LegacyLayout.applySheetAlpha(c, sa);
                    } else if (sPillAnim && sPillFadeContent) {
                        c.setAlpha(ca * sPillContentA);
                    } else {
                        c.setAlpha(ca);
                    }
                }
            }
            panel.invalidate();
        } catch (Throwable ignored) {}
    }

    static void alphaSliderChanged(int pct, boolean committed) {
        panelOpacityChanged(pct, committed);
    }
    /** 滑块按钮的循环步进：10 一档，100 之后回 0。 */
    private static int cyclePct(int v) {
        final int n = ((v / 10) + 1) * 10;
        return n > 100 ? 0 : n;
    }

    private static boolean sGuiLastContainer;
    private static int sGuiLastMenu = -2;
    public static boolean tickGuiGate(long nowMs) {
        if (sRoot == null) {
            return false;
        }
        initGuiProbe();
        final int ps = probeFlag(sMPauseOpen);
        final int hs = probeFlag(sMHudScreenOpen);
        final int mn = probeFlag(sMMenuOpen);
        // 容器/背包界面：C++ 钩子探测（跨版本自适应），开关关掉时完全不看它。
        final boolean container = sState.hideOnContainer && Native.containerOpen();
        if (ps != sGuiLastPs || hs != sGuiLastHs || container != sGuiLastContainer
                || mn != sGuiLastMenu) {
            sGuiLastPs = ps;
            sGuiLastHs = hs;
            sGuiLastMenu = mn;
            sGuiLastContainer = container;
            Native.log("界面门控采样: pause=" + ps + " hudScreen=" + hs
                    + " menu=" + mn + " container=" + container
                    + " hideOnGui=" + sState.hideOnContainer
                    + " contOutside=" + sState.continueOutsideWorld);
        }
        // 6.7.40：三个探针语义已对照启动器 preloader GameHooks.cpp 核实：
        //   ps = PauseScreen 构造/析构钩子 → 仅真正的「Esc 暂停菜单」为 1；开箱子/容器时 ps=0。
        //   mn = Minecraft::isShowingMenu() → 暂停菜单、容器UI、聊天、游戏内设置等均为 1；普通世界 HUD 为 0。
        // 规则（受「打开容器/暂停页隐藏面板」控制）：
        //   1) 没开「离开世界继续播放」：暂停页与容器/其他界面都隐藏（原行为）。
        //   2) 开了「离开世界继续播放」：只有暂停页保持显示，容器/聊天/设置等其他界面照样隐藏。
        //   （之前 menuHide 也带了 !continueOutsideWorld，导致开箱子不再隐藏 —— 6.7.40 修。）
        final boolean onPauseScreen = (ps == 1);
        final boolean pauseHide = sState.hideOnContainer && onPauseScreen
                && !sState.continueOutsideWorld;
        final boolean menuHide = sState.hideOnContainer && (mn == 1)
                && (sState.continueOutsideWorld ? !onPauseScreen : true);
        final boolean open = pauseHide || container || menuHide;
        if (open == sGuiHidden) {
            sGuiHits = 0;
            return false;
        }
        if (++sGuiHits < 2) {
            return false;
        }
        sGuiHits = 0;
        sGuiHidden = open;
        Native.log("界面门控: " + (open ? "隐藏面板" : "恢复面板")
                + " (pause=" + ps + " hudScreen=" + hs + " menu=" + mn
                + " container=" + container + " contOutside=" + sState.continueOutsideWorld + ")");
        applyRootVisibility();
        if (!open && sVisible) {
            render(true);
        }
        return true;
    }

    /** native→dex：当前歌曲封面文件路径（空串 = 没有封面，回退首字占位）。 */
    public static void setCover(String path) {
        final String p = path == null ? "" : path;
        if (p.equals(sState.coverPath)) {
            return;
        }
        sState.coverPath = p;
        if (sRoot != null) {
            bindState();
        }
        if (MonetPalette.mode() == MonetPalette.MODE_MONET) {
            if (p.length() > 0) requestCoverSeed(p, false);
            else sCoverSeedSeq++; // 清空封面：取消在途提取，保留上次的 Monet 种子
        }
    }

    // ------------------------------------------------------------------
    // 封面 → 莫奈取色种子（后台小图解码；只取有饱和度的像素做色相圆均值）
    // ------------------------------------------------------------------
    private static void requestCoverSeed(final String path, final boolean forceRebuild) {
        final int seq = ++sCoverSeedSeq;
        if (path == null || path.length() == 0) return;
        new Thread(new Runnable() {
            @Override public void run() {
                final int seed = extractCoverSeed(path);
                if (seed == 0) return;
                mainHandler().post(new Runnable() {
                    @Override public void run() {
                        if (seq != sCoverSeedSeq) return;
                        if (MonetPalette.mode() != MonetPalette.MODE_MONET) return;
                        final int oldSeed = MonetPalette.seed();
                        final int dist = colorDistance(oldSeed, seed);
                        if (sRoot == null || sThemed == null) {
                            MonetPalette.setMonetSeed(seed);
                            return;
                        }
                        if (forceRebuild || dist >= 24) {
                            clearColorFade();
                            final android.graphics.Bitmap oldPanel = captureColorPanel();
                            MonetPalette.setMonetSeed(seed);
                            rebuildPanelContent(sForm);
                            addColorFade(oldPanel);
                        } else {
                            MonetPalette.setMonetSeed(seed);
                        }
                    }
                });
            }
        }).start();
    }

    private static int colorDistance(int a, int b) {
        return Math.abs(((a >> 16) & 0xFF) - ((b >> 16) & 0xFF))
                + Math.abs(((a >> 8) & 0xFF) - ((b >> 8) & 0xFF))
                + Math.abs((a & 0xFF) - (b & 0xFF));
    }

    private static int extractCoverSeed(String path) {
        try {
            final android.graphics.BitmapFactory.Options bounds =
                    new android.graphics.BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeFile(path, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return 0;
            int sample = 1;
            while (Math.max(bounds.outWidth, bounds.outHeight) / sample > 72) sample <<= 1;
            final android.graphics.BitmapFactory.Options opts =
                    new android.graphics.BitmapFactory.Options();
            opts.inSampleSize = sample;
            final android.graphics.Bitmap bmp = android.graphics.BitmapFactory.decodeFile(path, opts);
            if (bmp == null) return 0;
            double cosSum = 0, sinSum = 0, wSum = 0, satSum = 0, valSum = 0;
            final float[] hsv = new float[3];
            final int w = bmp.getWidth(), h = bmp.getHeight();
            final int step = Math.max(1, Math.min(w, h) / 48);
            for (int y = 0; y < h; y += step) {
                for (int x = 0; x < w; x += step) {
                    final int c = bmp.getPixel(x, y);
                    if (((c >>> 24) & 0xFF) < 128) continue;
                    android.graphics.Color.colorToHSV(c | 0xFF000000, hsv);
                    if (hsv[1] < 0.18f || hsv[2] < 0.15f) continue;
                    final double weight = hsv[1] * hsv[2] + 0.05;
                    final double rad = Math.toRadians(hsv[0]);
                    cosSum += Math.cos(rad) * weight;
                    sinSum += Math.sin(rad) * weight;
                    satSum += hsv[1] * weight;
                    valSum += hsv[2] * weight;
                    wSum += weight;
                }
            }
            bmp.recycle();
            if (wSum < 0.01) return 0;
            double hue = Math.toDegrees(Math.atan2(sinSum, cosSum));
            if (hue < 0) hue += 360.0;
            final float sat = (float) Math.max(0.35, Math.min(0.85, satSum / wSum * 1.12));
            final float val = (float) Math.max(0.78, Math.min(0.92, valSum / wSum * 1.04));
            return android.graphics.Color.HSVToColor(new float[]{(float) hue, sat, val});
        } catch (Throwable t) {
            return 0;
        }
    }

    /** native→dex：账号状态（登录态 / 账号名 / 会员领取结果）。 */
    public static void setAccount(int loggedIn, String label, String msg) {
        final boolean l = loggedIn != 0;
        final String lb = label == null ? "" : label;
        final String mg = msg == null ? "" : msg;
        final boolean changed = sState.loggedIn != l
                || !lb.equals(sState.accountLabel) || !mg.equals(sState.vipMsg);
        sState.loggedIn = l;
        sState.accountLabel = lb;
        sState.vipMsg = mg;
        if (changed && sRoot != null && sState.minePageOpen && sForm == FormState.Form.Large
                && !sState.accountsPageOpen) {
            rebuildPanelContent(sForm);
        }
    }

    /** 6.7.38：是否加载歌曲封面（Backend 启动/切换时推过来）。 */
    public static void setCoverLoad(boolean on) {
        if (sState.coverLoadOn == on) return;
        sState.coverLoadOn = on;
        if (sRoot != null) {
            try { rebuildPanelContent(sForm); } catch (Throwable ignored) {}
        }
    }

    /** 6.7.35：本地目录管理页（开/关）。 */
    public static void openLocalPage(boolean on) {
        sState.localPageOpen = on;
        if (on) {
            sState.accountsPageOpen = false;
            sState.worldPageOpen = false;
            sState.floatPageOpen = false;
            sState.settingsPageOpen = false;
            sState.sourcePickerOpen = false;
            sState.lyricPageOpen = false;
            sState.audioPageOpen = false;
        }
        try { rebuildPanelContent(sForm); } catch (Throwable ignored) {}
    }

    /** 6.7.35：已添加的本地目录显示名（目录管理页用）。 */
    public static void setLocalFolders(String[] names) {
        final String[] ns = names == null ? new String[0] : names;
        boolean changed = ns.length != sState.localFolderNames.length;
        if (!changed) {
            for (int i = 0; i < ns.length; i++) {
                final String a = ns[i] == null ? "" : ns[i];
                final String b = sState.localFolderNames[i] == null ? "" : sState.localFolderNames[i];
                if (!a.equals(b)) { changed = true; break; }
            }
        }
        sState.localFolderNames = ns;
        if (changed && sRoot != null && sState.localPageOpen) {
            try { rebuildPanelContent(sForm); } catch (Throwable ignored) {}
        }
    }

    /** native→dex：全部音源账号状态（数组按音源下标 0..4，长度不足按未登录处理）。 */
    public static void setAccounts(String[] labels, String[] msgs, int[] logged) {
        final String[] ls = labels == null ? new String[0] : labels;
        final String[] ms = msgs == null ? new String[0] : msgs;
        final boolean[] lgs = new boolean[7];
        if (logged != null) {
            for (int i = 0; i < lgs.length && i < logged.length; ++i) lgs[i] = logged[i] != 0;
        }
        boolean changed = sState.accountLabels.length != ls.length
                || sState.accountMsgs.length != ms.length;
        if (!changed) {
            for (int i = 0; i < ls.length; ++i) {
                if (!ls[i].equals(sState.accountLabels[i])
                        || !ms[i].equals(sState.accountMsgs[i])) {
                    changed = true;
                    break;
                }
            }
        }
        if (!changed) {
            for (int i = 0; i < lgs.length; ++i) {
                if (i >= sState.accountLogged.length || lgs[i] != sState.accountLogged[i]) {
                    changed = true;
                    break;
                }
            }
        }
        sState.accountLabels = ls;
        sState.accountMsgs = ms;
        sState.accountLogged = lgs;
        if (changed && sRoot != null && sState.accountsPageOpen) {
            rebuildPanelContent(sForm);
        }
    }

    /** native→dex：设置「打开容器/暂停页隐藏面板」的真实值（以 C++ ui.json 为准）。 */
    public static void setGuiGate(int hideOnContainer) {
        final boolean v = hideOnContainer != 0;
        if (sState.hideOnContainer == v) {
            return;
        }
        sState.hideOnContainer = v;
        // 设置页开关自己已经切换了视觉；不重建整块面板，避免滑层展开动画被重播。
        if (sPanelView != null) FormState.bind(sPanelView, sState);
    }

    public static boolean setVisible(boolean visible) {
        View root = sRoot;
        if (root == null) {
            Native.log("UiShell.setVisible: 未挂载");
            return false;
        }
        root.setClickable(false); // 永远不让根 View 抢焦点/点击
        root.setFocusable(false);
        sVisible = visible;
        // 实际可见性 = sVisible && 未被游戏界面门控隐藏（背包/容器/暂停）。
        applyRootVisibility();
        if (visible) {
            // 显示时按当前形态重排一次：屏幕可能在我们不可见期间转过了。
            render(true);
        } else {
            sDrag.cancel();
            sMorph.finish();
        }
        Native.log("UiShell.setVisible: " + visible);
        return true;
    }

    /**
     * 切换形态（anim=true 时走 300ms 容器变换）。
     *
     * @param form      "bar" / "medium" / "large"
     * @param animated  是否动画
     */
    /** 小面板 / 中面板各自记住自己的位置（旧 C++ 也是 ball / mini 两份坐标）。
     *  -1 = 还没拖过（用默认居中的位置）。之前共用一对，拖了中面板再收成单行条，
     *  条子会被甩到中面板的位置去 ——「小面板和中面板的移动逻辑都有问题」。 */
    private static int sBarX = -1;
    private static int sBarY = -1;
    private static int sMedX = -1;
    private static int sMedY = -1;
    /** setForm 调 rebuildPanelContent 时置 true：rebuild 末尾的「大面板归中」要跳过。 */
    private static boolean sRebuildFromSetForm;
    private static FormState.Form sPendingRebuildFor;
    /** 底部页签当前选中：0=搜索 1=推荐 3=收藏（「我的」页看 minePageOpen）。 */
    static int sCurTab = 1;
    static String sLargeReturnPage = "player";

        // ── 位置记忆持久化（退出游戏前小面板/中面板在哪，下次回来还在哪） ──
    private static android.content.SharedPreferences posPrefs() {
        if (sActivity == null) {
            return null;
        }
        return sActivity.getSharedPreferences("nightdeck_ui_pos",
                android.content.Context.MODE_PRIVATE);
    }

    private static void savePositions() {
        android.content.SharedPreferences p = posPrefs();
        if (p == null) {
            return;
        }
        p.edit().putInt("barX", sBarX).putInt("barY", sBarY)
                .putInt("medX", sMedX).putInt("medY", sMedY).apply();
    }

    /** 抬手后是否还要落盘（滑行/吸附结束、真正停稳时再写一次）。 */
    private static boolean sDragSavePending = false;
    /**
     * 拖动结束后立刻记当前位置：以前只有 setForm 时才记，玩家拖完直接退游戏，
     * 位置根本没存过（用户实测「退出游戏 UI 位置没记住」）。
     */
    public static void persistDragPosition() {
        if (sDrag == null) {
            return;
        }
        final DragController.Rect r = sDrag.rect();
        if (sForm == FormState.Form.Bar || sForm == FormState.Form.Circle) {
            // 条子与小胶囊共用一份位置，拖动后退出/重进能回到原处。
            sBarX = r.x;
            sBarY = r.y;
        } else if (sForm == FormState.Form.Medium) {
            sMedX = r.x;
            sMedY = r.y;
        } else {
            return;
        }
        savePositions();
    }
    private static void loadPositionsIfNeeded() {
        if (sBarX >= 0 || sMedX >= 0) {
            return;
        }
        android.content.SharedPreferences p = posPrefs();
        if (p == null) {
            return;
        }
        final int bx = p.getInt("barX", -1);
        final int by = p.getInt("barY", -1);
        final int mx = p.getInt("medX", -1);
        final int my = p.getInt("medY", -1);
        if (bx >= 0 && by >= 0) {
            sBarX = bx;
            sBarY = by;
        }
        if (mx >= 0 && my >= 0) {
            sMedX = mx;
            sMedY = my;
        }
    }

public static boolean setForm(String form, boolean animated) {
        logUi("setForm=" + form + " from=" + sForm + " anim=" + animated);
        FormState.Form target = FormState.formFromName(form);
        // 「关闭中面板（精简）」：中面板这一档整个跳过，落回单行小面板
        //（与旧 C++ 行为一致：开了之后停在中面板会退到单行条）。
        if (target == FormState.Form.Medium && sState.miniOff) {
            target = FormState.Form.Bar;
        }
        // 小面板方案没有胶囊；胶囊模式允许 大→中→小→胶囊 的链。
        if (!sSmallCapsuleMode && (target == FormState.Form.Circle
                || target == FormState.Form.CircleNotify)) {
            target = FormState.Form.Bar;
        }
        if (sRoot == null) {
            // 还没挂载：记下来，挂载时用。
            sForm = target;
            sState.form = target;
            Native.log("UiShell.setForm: 未挂载，记为 " + target.name());
            return true;
        }
        if (target == sForm) {
            Native.log("UiShell.setForm: 已是 " + target.name() + "，忽略");
            return true;
        }
        final FormState.Form previous = sForm;
        final boolean canAnimate = animated && morphAllowed();
        final boolean pillAnim = canPillAnimate(previous, target, canAnimate);

        // 形态切换 = 容器几何 380ms morph + 同一时间线上旧/新两张面板快照交叉淡出：
        // 新快照不透明垫底、旧快照在上层从 1→0。任何时刻（含 t=0）画面都被
        // 两张快照完全覆盖，不会出现「新内容被旧框裁切 / 空白条 / 到位后硬切」。
        // 系统动画缩放为 0 时不拍快照，直接重建到目标几何。
        clearListFade();
        clearColorFade();
        clearMorphCrossfade();
        int oldShotW = 0, oldShotH = 0;
        android.graphics.Bitmap oldShot = null;
        if (canAnimate && !pillAnim && sPanel != null) {
            oldShotW = sPanel.getWidth();
            oldShotH = sPanel.getHeight();
            oldShot = captureMorphOld(Tokens.dp(sThemed, FormState.radiusFor(previous)));
        }

        // 变形起始矩形先存下来：后面 target==Bar/Medium 会把 sDrag.rect() 的 x/y
        // 直接改成目标位置（panelRect() 与它是同一个对象），startMorph 再拿它当
        // from 就变成「大框先出现在小面板位置，再原地缩小」。
        {
            final DragController.Rect cur = panelRect();
            sMorphHaveFrom = true;
            sSavedFromX = cur.x;
            sSavedFromY = cur.y;
            sSavedFromW = cur.w;
            sSavedFromH = cur.h;
        }
        loadPositionsIfNeeded();
        // 小面板 / 中面板各自记各自的位置（C++ 原版也是 mini / ball 两份）。
        if (previous == FormState.Form.Medium) {
            sMedX = sDrag.rect().x;
            sMedY = sDrag.rect().y;
        }
        // 6.5.17：从 6.4.5 恢复 —— 「家」只在用户拖动时更新（persistDragPosition）。
        // 形态切换不写：条子被顶开过 / 从大面板回来都不能把家改掉。
        // 6.5.6 多了 previous==Bar 时写回 sBarX，导致胶囊靠右展开被屏幕顶开后，
        // 收回去落在被顶开的位置而不是原来的位置。
        savePositions();
        final boolean fromPill = previous == FormState.Form.Circle
                || previous == FormState.Form.CircleNotify;
        if (target == FormState.Form.Medium) {
            if (!fromPill && sMedX >= 0) {
                sDrag.rect().x = sMedX;
                sDrag.rect().y = sMedY;
            } else if (!fromPill) {
                final DragController.Rect def = FormState.rectFor(target, sDrag, true);
                sDrag.rect().x = def.x;
                sDrag.rect().y = def.y;
            }
        } else if (target == FormState.Form.Bar) {
            if (!fromPill && sBarX >= 0) {
                sDrag.rect().x = sBarX;
                sDrag.rect().y = sBarY;
            } else if (!fromPill) {
                final DragController.Rect def = FormState.rectFor(target, sDrag, true);
                sDrag.rect().x = def.x;
                sDrag.rect().y = def.y;
            }
        }
        if (target == FormState.Form.Circle) {
            final int size = Math.round(FormState.circleDiameterDp() * density());
            final int sw = sDrag.screenWidth() > 0 ? sDrag.screenWidth() : 1080;
            final int sh = sDrag.screenHeight() > 0 ? sDrag.screenHeight() : 2400;
            final DragController.Rect cur = sDrag.rect();
            int cx;
            int cy;
            if (sBarX >= 0 && sBarY >= 0 && previous != FormState.Form.CircleNotify) {
                cx = sBarX;
                cy = sBarY;
            } else {
                cx = cur.x;
                cy = cur.y + (cur.h - size) / 2;
            }
            cx = Math.max(0, Math.min(Math.max(0, sw - size), cx));
            cy = Math.max(0, Math.min(Math.max(0, sh - size), cy));
            sDrag.rect().x = cx;
            sDrag.rect().y = cy;
        } else if (target == FormState.Form.Bar || target == FormState.Form.Medium) {
            // 6.5.18：横/纵向夹取对**所有** Bar/Medium 形态切换生效，不再只在
            // fromPill（胶囊展开）那一次做。原因：「家」（sBarX/sMedX）与胶囊共用一份坐标
            // （persistDragPosition 对 Bar/Circle 写同一个 sBarX），胶囊贴右边缘时那个值
            // 只有胶囊那么宽；换成宽的小面板后不夹就会大半截停在屏幕外——「打开大面板再关闭小面板顶出屏幕」就是这条。
            // 另外这里只夹 rect，不写回 sBarX/sMedX：家只由拖动写（6.5.17 语义）。
            final int sw = sDrag.screenWidth() > 0 ? sDrag.screenWidth() : 1080;
            final int sh = sDrag.screenHeight() > 0 ? sDrag.screenHeight() : 2400;
            final DragController.Rect box = FormState.rectFor(target, sDrag, false);
            sDrag.rect().x = Math.max(0, Math.min(sDrag.rect().x, Math.max(0, sw - box.w)));
            sDrag.rect().y = Math.max(0, Math.min(sDrag.rect().y, Math.max(0, sh - box.h)));
        }
        sForm = target;
        sState.form = target;
        sModeSwitches++;
        Native.log("UiShell.setForm: " + previous.name() + " → " + target.name()
                + " animated=" + canAnimate);
        NativeSink.safeFormChanged(FormState.nameOf(target));
        if (target != FormState.Form.CircleNotify) {
            sPillNotifyBar = false;
        }
        if (target == FormState.Form.Circle) {
            sPillFrom = FormState.Form.Bar;
        }

        // 宽形变：小面板→胶囊 只收窄宽度并让条内容淡出；胶囊→歌名延伸条
        // 只从圆胶囊右侧长出新部分，圆胶囊本体尺寸/圆角不变。
        if (pillAnim) {
            sPendingRebuildFor = null;
            final DragController.Rect tr = FormState.rectFor(target, sDrag, false);
            if (target == FormState.Form.Circle) {
                startPillAnim(previous, target, sSavedFromX, sSavedFromW,
                        tr.x, tr.w, previous == FormState.Form.Bar);
                return true;
            }
            // 目标 CircleNotify：先按目标宽度建好内容，再从旧圆胶囊宽度向右展开。
            sRebuildFromSetForm = true;
            rebuildPanelContent(target);
            sRebuildFromSetForm = false;
            setPillContentAlpha(1f);
            startPillAnim(previous, target, sSavedFromX, sSavedFromW,
                    tr.x, tr.w, false);
            return true;
        }

        // 所有方向统一：立即构建目标内容（控件集合/尺寸都已定），再让容器从旧几何
        // morph 到目标几何；快照交叉淡出保证内容切换没有可见的硬切。
        sPendingRebuildFor = null;
        sRebuildFromSetForm = true;
        rebuildPanelContent(target);
        sRebuildFromSetForm = false;
        if (canAnimate) {
            final DragController.Rect tr = FormState.rectFor(target, sDrag, false);
            final android.graphics.Bitmap newShot =
                    captureMorphNew(sPanel, tr.w, tr.h, Tokens.dp(sThemed, FormState.radiusFor(target)));
            attachMorphCrossfade(oldShot, newShot, oldShotW, oldShotH, tr.w, tr.h,
                    Tokens.dp(sThemed, FormState.radiusFor(target)));
            oldShot = null;
        } else if (oldShot != null) {
            try { if (!oldShot.isRecycled()) oldShot.recycle(); } catch (Throwable ignored) {}
        }
        startMorph(target, canAnimate);
        if (target == FormState.Form.Bar || target == FormState.Form.Medium) {
            noteUserTap();
            watchPillIdle();
        }
        return true;
    }

    /** 当前形态的目标宽/高（px）。新布局在构建时据此自适应面板实际尺寸。 */
    static int panelWidthFor(FormState.Form form) {
        return FormState.rectFor(form, sDrag, sPanel == null).w;
    }

    static int panelHeightFor(FormState.Form form) {
        return FormState.rectFor(form, sDrag, sPanel == null).h;
    }

    static boolean isPinned() {
        return sPinned;
    }

    static void togglePin() {
        sPinned = !sPinned;
    }

    public static boolean isMounted() {
        return sRoot != null;
    }

    public static boolean isVisible() {
        return sVisible;
    }

    /** 主题切换：`light` / `dark` / `auto`。 */
    public static boolean setThemeMode(String mode) {
        final ThemeState.Mode target;
        if ("light".equals(mode)) {
            target = ThemeState.Mode.Light;
        } else if ("dark".equals(mode)) {
            target = ThemeState.Mode.Dark;
        } else {
            target = ThemeState.Mode.Auto;
        }
        final long now = ThemeState.now();
        final boolean changed = sTheme.setMode(target, now, ThemeState.localHourOfDay());
        Native.log("UiShell.setThemeMode: " + mode + " changed=" + changed + " "
                + sTheme.describe());
        if (changed) {
            applyTheme();
        }
        return changed;
    }

    /** 当前主题是否深色。 */
    public static boolean isDarkTheme() {
        return sTheme.isDark();
    }

    /** 当前主题模式的短名（light/dark/auto）。 */
    static String modeName() {
        ThemeState.Mode mode = sTheme.mode();
        if (mode == ThemeState.Mode.Light) {
            return "light";
        }
        if (mode == ThemeState.Mode.Dark) {
            return "dark";
        }
        return "auto";
    }

    /**
     * 周期性 tick：只做一件事——Auto 主题的时间判据。
     *
     * 为什么不用 Timer/AlarmManager：我们只在面板**可见**时才需要判据，面板关着
     * 的时候主题变了也看不见。所以由 native 的 tick（启动器已有 50ms 节流的
     * tick 回调）驱动，面板不可见时直接返回。
     *
     * @param nowMs 单调时钟（毫秒）
     * @return 是否发生了主题切换（true = 视图已重建）
     */
    public static boolean tickTheme(long nowMs) {
        if (!sVisible || sThemed == null) {
            return false;
        }
        final boolean changed = sTheme.tick(nowMs, ThemeState.localHourOfDay());
        if (changed) {
            sModeSwitches++;
            applyTheme();
            Native.log("UiShell.tickTheme: 自动切到 " + modeName());
        }
        return changed;
    }

    /** ViewFactory 里的按钮回调统一走这里。 */
    /** 6.5.27：把 UI 动作/形态写进 <modRoot>/ui_action.log（UI dex 编译期看不到 Backend，只能反射）。 */
    private static void logUi(String msg) {
        try {
            final java.io.File f = new java.io.File(
                    "/storage/emulated/0/Download/ui_action.log");
            final java.io.FileOutputStream fo = new java.io.FileOutputStream(f, true);
            fo.write((msg + "\n").getBytes("UTF-8"));
            fo.close();
        } catch (Throwable ignored) {}
    }

    static void dispatchAction(String action) {
        noteUserTap();
        if (sSmallCapsuleMode && (sForm == FormState.Form.Bar
                || sForm == FormState.Form.Medium)) {
            watchPillIdle();
        }
        sActions++;
        // 诊断：每个点击都留一行日志（排查「点了没反应」用）。
        Native.log("UiShell.dispatch: " + action);
        logUi("act=" + action + " form=" + sForm);
        // 先在本地把状态改掉并重绘（乐观更新：点击的视觉反馈必须在**本帧**出现，
        // 不能等 native 一个跨 JNI + post 的来回，那会明显发钝）。
        final String report = applyLocalAction(action);
        if (report == null) {
            // 状态没变，但仍要告诉 native 用户点了什么。
            NativeSink.safeAction(action);
            return;
        }
        bindState();
        // 再把**丰富后的**动作报给 native：例如点 "playmode" 上报 "playmode=1"，
        // 这样 native 不必自己再算一遍模式值（两边算必有分歧）。
        NativeSink.safeAction(report);
    }

    /**
     * 本地状态机：把用户动作翻译成 {@link UiState} 的变化。
     *
     * @return 要上报给 native 的动作串；null 表示状态没变（不必重绘）
     */
    private static String applyLocalAction(String action) {
        if (action == null) {
            return null;
        }
        if (action.startsWith("color.mode=")) {
            final String v = action.substring("color.mode=".length());
            final int mode = "manual".equals(v) ? MonetPalette.MODE_MANUAL
                    : ("preset".equals(v) ? MonetPalette.MODE_PRESET : MonetPalette.MODE_MONET);
            withColorTransition(new Runnable() {
                @Override public void run() {
                    MonetPalette.setMode(mode);
                    if (mode == MonetPalette.MODE_MONET && sState.coverPath.length() > 0) {
                        requestCoverSeed(sState.coverPath, false);
                    }
                }
            });
            return null;
        }
        if (action.startsWith("color.preset=")) {
            int idx = 0;
            try { idx = Integer.parseInt(action.substring("color.preset=".length())); } catch (Throwable ignored) {}
            final int presetIdx = idx;
            withColorTransition(new Runnable() {
                @Override public void run() { MonetPalette.setPreset(presetIdx); }
            });
            return null;
        }
        if (action.startsWith("color.manual=")) {
            int hue = MonetPalette.manualHue();
            int sat = MonetPalette.manualSat();
            try {
                final String raw = action.substring("color.manual=".length());
                final int comma = raw.indexOf(',');
                if (comma > 0) {
                    hue = Integer.parseInt(raw.substring(0, comma).trim());
                    sat = Integer.parseInt(raw.substring(comma + 1).trim());
                }
            } catch (Throwable ignored) {}
            final int manualHue = hue, manualSat = sat;
            withColorTransition(new Runnable() {
                @Override public void run() { MonetPalette.setManual(manualHue, manualSat); }
            });
            return null;
        }
        if ("color.refresh".equals(action)) {
            if (MonetPalette.mode() == MonetPalette.MODE_MONET
                    && sState.coverPath.length() > 0) {
                requestCoverSeed(sState.coverPath, true);
            }
            return null;
        }
        if ("fav".equals(action)) {
            if (sState.title == null || sState.title.length() == 0) {
                return null;
            }
            final boolean next = !sState.favorited;
            sState.favorited = next;
            bindState();
            // 通知后端写对应音源账号；成功后后端回推真实收藏态与列表标记。
            return "favorite.toggle";
        }
        if ("play".equals(action) || "pause".equals(action)) {
            sState.togglePlay();
            return sState.playing ? "play" : "pause";
        }
        if ("next".equals(action)) {
            // 浏览列表 != 播放队列时，下一首由 C++ 按真实队列切；
            // 之前拿浏览列表做 step，会把高亮/序号算到另一张表上。
            if (!sState.queueView) return "next";
            return sState.step(1) ? "next" : null;
        }
        if ("prev".equals(action)) {
            if (!sState.queueView) return "prev";
            return sState.step(-1) ? "prev" : null;
        }
        if ("search".equals(action)) {
            // 搜索：把输入框的文字取出来交给音源过滤。
            // 为什么这里不等 native 回结果：本地源的搜索是纯内存操作，
            // 同步完成；在线源将来会走异步，那时把回调接回来即可。
            final String keyword = readSearchText();
            sState.setKeyword(keyword);
            refreshLibrary();
            return "search=" + keyword;
        }
        if ("sort".equals(action)) {
            // 排序 chip：标题 → 艺术家 → 扫描顺序，循环。
            sState.cycleSort();
            refreshLibrary();
            return "sort=" + sState.sortMode;
        }
        if ("lyric".equals(action)) {
            // 歌词页展开/收起。要重建内容（换的是整块可见区，不只是数据）。
            final boolean open;
            synchronized (sState) {
                sState.lyricPageOpen = !sState.lyricPageOpen;
                open = sState.lyricPageOpen;
            }
            rebuildPanelContent(sForm);
            return "lyric=" + (open ? "1" : "0");
        }
        if ("playmode".equals(action)) {
            sState.cyclePlayMode();
            return "playmode=" + sState.playMode;
        }
        if (action.startsWith("volume=")) {
            // 音量滑块（右下角竖条）：值已由滑块本地夹到 0..100。
            try {
                sState.volume = Math.max(0, Math.min(100,
                        Integer.parseInt(action.substring(7))));
            } catch (Throwable ignored) {
            }
            return "volume=" + sState.volume;
        }
        if ("lang.toggle".equals(action)) {
            sState.english = !sState.english;
            Lang.setEnglish(sState.english);
            rebuildPanelContent(sForm);
            return "language=" + (sState.english ? "1" : "0");
        }
        if ("volume".equals(action)) {
            // 每次 +10，从 100 回到 0（一个按钮覆盖全量程，不额外占地方）。
            int next = sState.volume + 10;
            if (next > 100) {
                next = 0;
            }
            sState.setVolume(next);
            return "volume=" + next;
        }
        if ("login.qr".equals(action)) {
            return "login.qr";
        }
        if ("vip.claim".equals(action)) {
            return "vip.claim";
        }
        if (action.startsWith("tab=")) {
            final int prevTab = sCurTab;
            // 「我的」是四个页签里最右边的一个；队列也不是页签页面。
            // 从它们切回任何页签都算「往回滑」。
            final boolean fromMine = sState.minePageOpen;
            final boolean fromQueue = sState.queueView;
            try {
                sCurTab = Integer.parseInt(action.substring(4));
            } catch (Throwable ignored) {
                sCurTab = 1;
            }
            final int tgTab = sCurTab;
            final int prevOrder = prevTab == 3 ? 2 : (prevTab == 0 ? 0 : 1);
            final int nextOrder = tgTab == 3 ? 2 : (tgTab == 0 ? 0 : 1);
            final boolean forward = (fromMine || fromQueue) ? false : nextOrder > prevOrder;
            final boolean needSlide = !(prevTab == tgTab && !fromMine && !fromQueue);

            // 先拍旧内容视口（在 safeAction 可能让后端 bind 旧面板之前）。
            android.graphics.Bitmap oldBmp = null;
            if (needSlide && sRoot != null && sThemed != null) {
                final DragController.Rect pr = panelRect();
                final int[] cr = LegacyLayout.libraryContentRectPx(sThemed, pr.w, pr.h);
                oldBmp = snapshotPanelRect(cr[0], cr[1], cr[2], cr[3], cr[4]);
            }
            // 离开搜索层/子层要清掉，否则 收藏/搜索列表只剩两行返回。
            sState.searchSubKind = 0;
            sState.searchSubNames = new String[0];
            NativeSink.safeAction("search.back");
            if (fromQueue) {
                // 队列页打开时页签也在（常驻）：点任一页签先退出队列。
                sState.queueView = false;
                NativeSink.safeAction("queue");
            }
            if (sRoot == null) {
                rebuildPanelContent(sForm);
                return action;
            }
            sState.minePageOpen = false;
            sState.worldPageOpen = false;
            sState.accountsPageOpen = false;
            sState.localPageOpen = false;   // 6.7.35
            // 离开收藏页：后端 showTab() 同时会清掉在途加载。
            sState.favInPlaylist = false;
            if (!needSlide) {
                rebuildPanelContent(sForm);
                return action;
            }
            rebuildPanelContent(sForm);
            if (oldBmp != null) {
                final android.graphics.Bitmap oldKeep = oldBmp;
                sPanel.post(new Runnable() { @Override public void run() {
                    startTabSlide(oldKeep, forward);
                }});
            }
            return action;
        }
        if ("settings.open".equals(action) || "settings.close".equals(action)) {
            final boolean open = "settings.open".equals(action);
            sState.settingsPageOpen = open;
            if (open) {
                sState.minePageOpen = false;
                sState.audioPageOpen = false;
            } else {
                sState.audioPageOpen = false;
            }
            rebuildPanelContent(sForm);
            // 胶囊模式下，从设置返回时如果还停在单行小面板，立即收起；
            // 否则设置里切换模式后会在关闭设置时露出一小段互斥的小面板。
            if (!open && sSmallCapsuleMode && sForm == FormState.Form.Bar
                    && !sheetOpenNow()) {
                setForm("circle", true);
            }
            return action;
        }
        if ("worldpage.open".equals(action) || "worldpage.close".equals(action)) {
            final boolean open = "worldpage.open".equals(action);
            sState.worldPageOpen = open;
            rebuildPanelContent(sForm);
            return action;
        }
        if (action.startsWith("floattrans.toggle=")) {
            setFloatTransOn("1".equals(action.substring("floattrans.toggle=".length())));
            return action;
        }
        if (action.startsWith("floatlyric.toggle=")) {
            final boolean on = "1".equals(action.substring("floatlyric.toggle=".length()));
            setFloatingLyricEnabled(on);
            return action;
        }
        if ("floatpage.open".equals(action) || "floatpage.close".equals(action)) {
            sState.floatPageOpen = "floatpage.open".equals(action);
            rebuildPanelContent(sForm);
            return action;
        }
        if ("audiopage.open".equals(action) || "audiopage.close".equals(action)) {
            sState.audioPageOpen = "audiopage.open".equals(action);
            rebuildPanelContent(sForm);
            return action;
        }
        if ("accountpage.open".equals(action) || "accountpage.close".equals(action)) {
            final boolean open = "accountpage.open".equals(action);
            sState.accountsPageOpen = open;
            if (open) {
                sState.worldPageOpen = false;
                sState.floatPageOpen = false;
                sState.settingsPageOpen = false;
                sState.sourcePickerOpen = false;
                sState.lyricPageOpen = false;
                sState.audioPageOpen = false;
            }
            rebuildPanelContent(sForm);
            return action;
        }
        if (action.startsWith("float.font=")) {
            String v = action.substring("float.font=".length());
            if (v.startsWith("file:")) {
                try {
                    v = "file:" + new String(android.util.Base64.decode(
                            v.substring(5), android.util.Base64.DEFAULT), "UTF-8");
                } catch (Throwable ignored) {
                    v = "default";
                }
            }
            setFloatFontChoice(v);
            return action;
        }
        if ("lyric.trans.toggle".equals(action)) {
            sState.lyricTransOn = !sState.lyricTransOn;
            saveLyricPrefs();
            rebuildPanelContent(sForm);
            return null;
        }
        if ("lyric.roma.toggle".equals(action)) {
            sState.lyricRomaOn = !sState.lyricRomaOn;
            saveLyricPrefs();
            rebuildPanelContent(sForm);
            return null;
        }
        if ("world.reset".equals(action)) {
            // 3D 歌词恢复默认（C++ resetWorldDefaults 之后会把新快照推回来）。
            sState.w3dOn = true;
            sState.wFollow = true;
            sState.wFollowV = false;
            sState.wKeep = true;
            sState.wReveal = true;
            sState.wWall = false;
            sState.wFaceLock = false;
            sState.wMerge = true;
            sState.wPop = true;
            sState.wAdaptive = true;
            sState.wDistPct = 22;
            sState.wLiftPct = 28;
            sState.wPxPct = 20;
            sState.wAdaptPct = 40;
            sState.wDelayPct = 50;
            sState.wGlowPct = 20;
            sState.wGlow = false;
            sState.wGroundGlow = false;
            sState.wWiggle = true;
            sState.wViewFollow = true;
            sState.wInertia = true;
            sState.wTrans = false;
            sState.wRoma = false;
            sState.wPopPreset = 0;
            sState.wExitPreset = 0;
            sState.wScheme = 0;
            rebuildPanelContent(sForm);
            return "world.reset";
        }
        if (action.startsWith("world.cyc.")) {
            final String k = action.substring("world.cyc.".length());
            int v;
            if ("dist".equals(k)) {
                sState.wDistPct = cyclePct(sState.wDistPct);
                v = sState.wDistPct;
            } else if ("lift".equals(k)) {
                sState.wLiftPct = cyclePct(sState.wLiftPct);
                v = sState.wLiftPct;
            } else if ("px".equals(k)) {
                sState.wPxPct = cyclePct(sState.wPxPct);
                v = sState.wPxPct;
            } else if ("adaptstr".equals(k)) {
                sState.wAdaptPct = cyclePct(sState.wAdaptPct);
                v = sState.wAdaptPct;
                sState.wAdaptive = v > 0;
            } else if ("delay".equals(k)) {
                sState.wDelayPct = cyclePct(sState.wDelayPct);
                v = sState.wDelayPct;
            } else {
                return null;
            }
            rebuildPanelContent(sForm);
            return "world." + k + "=" + v;
        }
        if (action.startsWith("world.scheme=")) {
            sState.wScheme = action.endsWith("=1") ? 1 : 0;
            return action;
        }
        if (action.startsWith("world.poppreset=")) {
            try {
                sState.wPopPreset = Math.max(0, Math.min(2,
                        Integer.parseInt(action.substring("world.poppreset=".length()))));
                sState.wPop = true;
            } catch (Throwable ignored) {}
            return action;
        }
        if (action.startsWith("world.exitpreset=")) {
            try {
                sState.wExitPreset = Math.max(0, Math.min(4,
                        Integer.parseInt(action.substring("world.exitpreset=".length()))));
            } catch (Throwable ignored) {}
            return action;
        }
        if (action.startsWith("world.") && action.indexOf('=') > 0) {
            final int eq = action.indexOf('=');
            final String k = action.substring(6, eq);
            final boolean on = "1".equals(action.substring(eq + 1));
            if ("3d".equals(k)) {
                sState.w3dOn = on;
            } else if ("follow".equals(k)) {
                sState.wFollow = on;
            } else if ("followv".equals(k)) {
                sState.wFollowV = on;
            } else if ("keep".equals(k)) {
                sState.wKeep = on;
            } else if ("reveal".equals(k)) {
                sState.wReveal = on;
            } else if ("wall".equals(k)) {
                sState.wWall = on;
            } else if ("facelock".equals(k)) {
                sState.wFaceLock = on;
            } else if ("merge".equals(k)) {
                sState.wMerge = on;
            } else if ("pop".equals(k)) {
                sState.wPop = on;
            } else if ("adaptive".equals(k)) {
                sState.wAdaptive = on;
            } else if ("glow".equals(k)) {
                sState.wGlow = on;
            } else if ("groundglow".equals(k)) {
                sState.wGroundGlow = on;
            } else if ("wiggle".equals(k)) {
                sState.wWiggle = on;
            } else if ("viewfollow".equals(k)) {
                sState.wViewFollow = on;
            } else if ("inertia".equals(k)) {
                sState.wInertia = on;
            } else if ("trans".equals(k)) {
                sState.wTrans = on;
            } else if ("roma".equals(k)) {
                sState.wRoma = on;
            } else if ("scheme".equals(k)) {
                sState.wScheme = on ? 1 : 0;
            } else {
                return action;
            }
            return "world." + k + "=" + (on ? "1" : "0");
        }
        if ("mine.toggle".equals(action)) {
            sState.minePageOpen = !sState.minePageOpen;
            rebuildPanelContent(sForm);
            return "mine=" + (sState.minePageOpen ? "1" : "0");
        }
        if (action.startsWith("autoPlay.toggle=")) {
            sState.autoPlay = "1".equals(action.substring("autoPlay.toggle=".length()));
            return "autoPlay=" + (sState.autoPlay ? "1" : "0");
        }
        if (action.startsWith("coverload.toggle=")) {
            // 6.7.38：是否加载歌曲封面（关掉 → 封面位用首字母）
            sState.coverLoadOn = "1".equals(action.substring("coverload.toggle=".length()));
            rebuildPanelContent(sForm);
            return "coverload=" + (sState.coverLoadOn ? "1" : "0");
        }
        if (action.startsWith("continueOutsideWorld.toggle=")) {
            sState.continueOutsideWorld = "1".equals(
                    action.substring("continueOutsideWorld.toggle=".length()));
            return "continueOutsideWorld=" + (sState.continueOutsideWorld ? "1" : "0");
        }
        if (action.startsWith("searchkind=")) {
            try {
                sState.searchKind = Integer.parseInt(action.substring("searchkind=".length()));
            } catch (Throwable ignored) {
            }
            rebuildPanelContent(sForm);
            return action;
        }
        if (action.startsWith("subtab=")) {
            // 推荐页子页签（每个歌源自己的：红心/探索/小众、每日推荐、热歌榜…）
            int idx = 0;
            try {
                idx = Integer.parseInt(action.substring("subtab=".length()));
            } catch (Throwable ignored) {
            }
            final int n = (sState.recTabs == null) ? 0 : sState.recTabs.length;
            if (idx < 0 || idx >= n) {
                return null;
            }
            sState.recTab = idx;
            rebuildPanelContent(sForm);
            return "subtab=" + idx;
        }
        if ("source.open".equals(action)) {
            // 歌源：不再点一下轮换。点一下向右展开歌源列表，再点收起。
            sState.sourcePickerOpen = !sState.sourcePickerOpen;
            rebuildPanelContent(sForm);
            return null;
        }
        if (action.startsWith("source.pick=")) {
            int idx = sState.sourceIndex;
            try {
                idx = Integer.parseInt(action.substring("source.pick=".length()));
            } catch (Throwable ignored) {
            }
            if (idx < 0 || idx >= SOURCE_COUNT) {
                idx = sState.sourceIndex;
            }
            // 先播扩散动画；盖满之后再重建内容 + 通知 C++ 切源，加载好（数据回来）立刻擦除。
            final int pickIdx = idx;
            playSourceRipple(pickIdx, new Runnable() {
                @Override public void run() {
                    sState.sourcePickerOpen = false;
                    sState.sourceIndex = pickIdx;
                    rebuildPanelContent(sForm);
                    Native.log("UiShell: 切源(覆盖后) " + pickIdx);
                    NativeSink.safeAction("source.select=" + pickIdx);
                }
            });
            return null;
        }
        if ("source.next".equals(action)) {
            final int next = (sState.sourceIndex + 1) % SOURCE_COUNT;
            sState.sourceIndex = next;
            return "source.select=" + next;
        }
        if (action.startsWith("guiGate.toggle=")) {
            // 注意：不能 rebuild——重建会把正在播放切换动画的开关直接换掉，
            // 看起来就是「开关没有动画、跳一下」。
            sState.hideOnContainer = "1".equals(action.substring("guiGate.toggle=".length()));
            return "guiGate=" + (sState.hideOnContainer ? "1" : "0");
        }
        if (action.startsWith("reverb.toggle=")) {
            sState.reverbOn = "1".equals(action.substring("reverb.toggle=".length()));
            return action;
        }
        if (action.startsWith("upload.toggle=")) {
            sState.uploadOn = "1".equals(action.substring("upload.toggle=".length()));
            return action;
        }
        if (action.startsWith("mini.toggle=")) {
            sState.miniOff = "1".equals(action.substring("mini.toggle=".length()));
            return action;
        }
        if (action.startsWith("minicover.toggle=")) {
            sState.miniCover = "1".equals(action.substring("minicover.toggle=".length()));
            return action;
        }
        if (action.startsWith("outsidecollapse.toggle=")) {
            outsideCollapseOnChanged("1".equals(
                    action.substring("outsidecollapse.toggle=".length())));
            return action;
        }
        if (action.startsWith("medcollapse.toggle=")) {
            medCollapseOnChanged("1".equals(
                    action.substring("medcollapse.toggle=".length())));
            LegacyLayout.updateSmallModeVisibility(sPanel, sSmallCapsuleMode);
            return action;
        }
        if ("alpha.cycle".equals(action)) {
            // 面板不透明度循环（保留旧动作）：85% -> 65% -> 50% -> 100% -> 85%。
            sAlphaPct = (sAlphaPct == 85) ? 65 : (sAlphaPct == 65 ? 50
                    : (sAlphaPct == 50 ? 100 : 85));
            sState.panelAlphaPct = sAlphaPct;
            sState.panelAlpha = sAlphaPct / 100f;
            refreshLayerAlphas();
            return "alpha=" + sAlphaPct;
        }
        if ("queue".equals(action)) {
            // 歌单（播放队列）视图开关：本地先翻，native 收到 "queue" 会翻 mQueueView。
            // Station 下只滑内容视口，常驻页签不动；打开向前滑、关闭向后滑。
            sState.queueView = !sState.queueView;
            if (sForm == FormState.Form.Large && sThemed != null) {
                rebuildWithContentSlide(sState.queueView);
            } else {
                rebuildPanelContent(sForm);
            }
            return "queue";
        }
        if (action.startsWith("toggle.loop=")) {
            sState.setLoop("1".equals(action.substring("toggle.loop=".length())));
            return "toggle.loop=" + (sState.loop ? "1" : "0");
        }
        if ("pill.expand".equals(action)) {
            requestForm(sPillFrom);
            return "pill=0";
        }
        if (action.startsWith("pill.notify.toggle=")) {
            pillNotifyOnChanged("1".equals(
                    action.substring("pill.notify.toggle=".length())));
            return action;
        }
        if ("form.collapse".equals(action)) {
            // 大 → 中 → 小面板 → 胶囊；关闭中面板时跳过多余中面板。
            if (sForm == FormState.Form.Large) {
                requestForm(sState.miniOff ? FormState.Form.Bar : FormState.Form.Medium);
            } else if (sForm == FormState.Form.Medium || sForm == FormState.Form.Bar) {
                requestForm(sSmallCapsuleMode && sForm == FormState.Form.Bar
                        ? FormState.Form.Circle : FormState.Form.Bar);
            } else if (sForm == FormState.Form.CircleNotify) {
                requestForm(FormState.Form.Circle);
            }
            return null;
        }
        if ("form.close".equals(action)) {
            requestForm(FormState.Form.Bar);
            return null;
        }
        if (action.startsWith("smallmode=")) {
            final boolean capsule = "1".equals(action.substring("smallmode=".length()));
            smallModeChanged(capsule);
            LegacyLayout.updateSmallModeVisibility(sPanel, capsule);
            return action;
        }
        if ("mine.open".equals(action)) {
            final boolean wasMine = sState.minePageOpen;
            final boolean fromQueue = sState.queueView;
            final boolean needSlide = sForm == FormState.Form.Large
                    && (!wasMine || fromQueue) && sRoot != null && sThemed != null;
            android.graphics.Bitmap oldBmp = null;
            if (needSlide) {
                final DragController.Rect pr = panelRect();
                final int[] cr = LegacyLayout.libraryContentRectPx(sThemed, pr.w, pr.h);
                oldBmp = snapshotPanelRect(cr[0], cr[1], cr[2], cr[3], cr[4]);
            }
            if (fromQueue) {
                sState.queueView = false;
                NativeSink.safeAction("queue");
            }
            sState.minePageOpen = true;
            sState.worldPageOpen = false;
            sState.settingsPageOpen = false;
            sState.sourcePickerOpen = false;
            sState.lyricPageOpen = false;
            sState.accountsPageOpen = false;
            sState.localPageOpen = false;   // 6.7.35
            sState.audioPageOpen = false;
            if (sForm != FormState.Form.Large) {
                requestForm(FormState.Form.Large);
            } else if (needSlide) {
                // 和普通页签一样用内容视口快照滑动转场，页签固定不动。
                rebuildPanelContent(sForm);
                if (oldBmp != null) {
                    final android.graphics.Bitmap oldKeep = oldBmp;
                    sPanel.post(new Runnable() { @Override public void run() {
                        startTabSlide(oldKeep, true);
                    }});
                }
            } else {
                rebuildPanelContent(sForm);
            }
            return "mine=1";
        }
        if ("favpos.pick".equals(action) || "favpos.retry".equals(action)) {
            // 收藏位置：打开选择滑层（先在本地打开，再让后端拉歌单目录）。
            // 6.7.42：不再在这里手动 safeAction（否则外层还会再发一次，后端一次收到两个请求）。
            sState.favPosSheetOpen = true;
            sState.favPickNames = new String[0];
            sState.favPickCur = -1;
            sState.favPickError = "";
            rebuildPanelContent(sForm);
            return "favpos.pick";
        }
        if ("favpos.close".equals(action)) {
            sState.favPosSheetOpen = false;
            sState.favPickError = "";
            rebuildPanelContent(sForm);
            return null;
        }
        if (action.startsWith("favpos.set=")) {
            sState.favPosSheetOpen = false;
            sState.favPickError = "";
            rebuildPanelContent(sForm);
            return action;
        }
        if ("queue.open".equals(action)) {
            // 队列工具改为像歌词一样的侧滑层：中/大面板都能直接开，不再为了看队列切到大面板。
            final boolean open = !sState.queuePageOpen;
            sState.queueAddOpen = false;
            if (open) {
                sState.queueViewIdx = -1;
                sState.queueSongLabels = new String[0];
                sState.queueSongSources = new String[0];
                sState.queueSongCovers = new String[0];
                // 先拉数据、后置 open：qlist.list 会同步回调 setQueueData，
                // 若当时 queuePageOpen 已为 true 会先 rebuild 一次（启动进入动画），
                // 随后这里的 rebuild 又把它换成无动画的新滑层，看起来就是“直接显示”。
                NativeSink.safeAction("qlist.list");
            }
            sState.queuePageOpen = open;
            rebuildPanelContent(sForm);
            return null;
        }
        if ("qlist.close".equals(action)) {
            sState.queuePageOpen = false;
            rebuildPanelContent(sForm);
            return null;
        }
        if ("qlist.add.close".equals(action)) {
            sState.queueAddOpen = false;
            rebuildPanelContent(sForm);
            return null;
        }
        if ("pin.toggle".equals(action)) {
            sPinned = !sPinned;
            return null;
        }
        if (action.startsWith("filter.")) {
            sState.setFilter(action.substring("filter.".length()));
            return action;
        }
        return null;
    }

    /** 读搜索框当前文字（没有搜索框的形态返回空）。 */
    private static String readSearchText() {
        final View box = sPanelView == null ? null : sPanelView.find(PanelView.ROLE_SEARCH);
        if (box instanceof android.widget.TextView) {
            final CharSequence text = ((android.widget.TextView) box).getText();
            return text == null ? "" : text.toString().trim();
        }
        return "";
    }

    /** 重新拉一次本地曲目并刷新列表（搜索/排序后调用）。 */
    private static void refreshLibrary() {
        bindState();
    }

    /**
     * 进度条被拖动（由 {@link ComponentFactory.CanvasProgress} 回调）。
     *
     * @param percent   0..100
     * @param committed true = 抬手（此刻才该真正 seek）
     */
    static void onSeek(int percent, boolean committed) {
        sState.onSeek(percent, committed);
        // 拖动中每帧都要重绘（时间文本在变），抬手也要一次（最终值）。
        bindState();
        if (committed) {
            sActions++;
            sLastSeekLivePct = percent;
            sLastSeekLiveAt = SystemClock.uptimeMillis();
            NativeSink.safeAction("seek=" + percent);
            Native.log("UiShell: seek 提交 " + percent + "% " + sState.timeLabel());
        } else {
            // 实时试听：拖动中节流发 seek（约 80ms 一次），不用等松手。
            final long now = SystemClock.uptimeMillis();
            if (percent != sLastSeekLivePct && now - sLastSeekLiveAt >= 80L) {
                sLastSeekLivePct = percent;
                sLastSeekLiveAt = now;
                NativeSink.safeAction("seek=" + percent);
            }
        }
    }

    /** 歌词页拖到某行后点右侧按钮：跳到该行时间戳并继续/开始播放。 */
    static void seekToLyricMs(long ms) {
        if (ms < 0L) return;
        sActions++;
        NativeSink.safeAction("seek.ms=" + ms);
        Native.log("UiShell: 歌词定位 " + ms + "ms");
    }

    /**
     * 用户点了队列里的某一行（列表自绘，点击换算在 CanvasList 里做）。
     *
     * 为什么不让列表直接改 UiState：dex 侧的 `UiState` 是包私有类型，
     * 而 `CanvasList` 在 ComponentFactory 里，跨类改状态会让"谁有权改状态"
     * 变得模糊。统一从 UiShell 走一道，等于所有状态变更只有一个入口，
     * 排查"界面为什么变了"时不用追五条路径。
     */
    /** 列表行右侧「＋」：把这一行加到「下一首播放」。 */
    /** native→dex：搜索分类层（1 专辑列表 / 2 歌手列表 / 3 专辑曲目 / 4 歌手曲目）。 */
    public static void setSearchItems(String[] names, int kind) {
        final String[] arr = names == null ? new String[0] : names;
        if (sState.searchSubKind == kind && java.util.Arrays.equals(sState.searchSubNames, arr)) {
            return;
        }
        sState.searchSubKind = kind;
        sState.searchSubNames = arr;
        Native.log("UiShell.setSearchItems: kind=" + kind + " n=" + arr.length);
        finishRippleNow();
        if (sRoot != null) {
            rebuildPanelContent(sForm);
        }
    }
    static void searchSubItemOpen(int index) {
        sActions++;
        Native.log("UiShell: 搜索分类项 " + index);
        NativeSink.safeAction("search.item=" + index);
    }
    static void backSearchSub() {
        sActions++;
        Native.log("UiShell: 搜索分类返回");
        NativeSink.safeAction("search.back");
    }
    /** native→dex：当前显示列表每行的已收藏标记（"1010"），由后端按音源账号回推。 */
    public static void setRowFavs(String flags) {
        final String f = flags == null ? "" : flags;
        if (f.equals(sState.rowFavs)) return;
        sState.rowFavs = f;
        if (sRoot != null) bindState();
    }

    /** native→dex：当前曲目是否已收藏（音源账号状态）。 */
    public static void setFavorited(boolean on) {
        if (sState.favorited == on) return;
        sState.favorited = on;
        if (sRoot != null) bindState();
    }

    static void addRowToFav(int index) {
        sActions++;
        if (sRowTitles == null || index < 0 || index >= sRowTitles.length) return;
        Native.log("UiShell: 收藏到音源 第 " + index + " 行");
        // 行爱心由 CanvasList 先做乐观翻转；实际状态由后端写音源后回推。
        UiShell.dispatchAction("favtrack=" + index);
    }
    static void addRowToNext(int index) {
        sActions++;
        // 6.5.11 换回 6.4.5：行「＋」就是「加到下一首」，不再弹「添加至」面板 / 自动建命名队列。
        Native.log("UiShell: 加到下一首 第 " + index + " 行");
        NativeSink.safeAction("qlist.add.auto=" + index);
    }

    /** 「添加至」面板选中某个队列后调用。 */
    static void queueAddPick(int queueIdx) {
        sState.queueAddOpen = false;
        sActions++;
        NativeSink.safeAction("qlist.add.confirm=" + queueIdx);
        rebuildPanelContent(sForm);
    }

    /** 队列面板里「改名」/「新建」提交（名称先 Base64，避免动作串分隔符问题）。 */
    static void queueRename(int queueIdx, String name) {
        if (name == null || name.trim().isEmpty()) return;
        final String b;
        try {
            b = android.util.Base64.encodeToString(name.trim().getBytes("UTF-8"),
                    android.util.Base64.NO_WRAP);
        } catch (Throwable t) {
            return;
        }
        dispatchAction("qlist.rename=" + queueIdx + ":" + b);
    }

    static void queueCreate(String name) {
        if (name == null || name.trim().isEmpty()) return;
        try {
            final String b = android.util.Base64.encodeToString(name.trim().getBytes("UTF-8"),
                    android.util.Base64.NO_WRAP);
            dispatchAction("qlist.create=" + b);
        } catch (Throwable ignored) {}
    }
    /** 让原生命令层也能复用同一份英文词典。 */
    public static String translateText(String text) {
        return Lang.t(text == null ? "" : text);
    }

    /** Java 面板里没有 C++ notify 的显示层，用系统 Toast 给一句可见反馈。 */
    static void showToast(String text) {
        try {
            if (sActivity == null) {
                return;
            }
            sActivity.runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        android.widget.Toast.makeText(sActivity, Lang.t(text),
                                android.widget.Toast.LENGTH_SHORT).show();
                    } catch (Throwable ignored) {
                    }
                }
            });
        } catch (Throwable ignored) {
        }
    }
    /** 歌单页里点「← 返回」：回到歌单列表（先本地翻回来，再通知 native 退出歌单）。 */
    static void backFromPlaylist() {
        sActions++;
        sState.favInPlaylist = false;
        // 歌单里开过「队列」时返回：一并退出队列视图，
        // 否则底部 tab 被 queueMode 隐藏、退不出去。
        sState.queueView = false;
        rebuildPanelContent(sForm);
        Native.log("UiShell: 从歌单返回列表");
        NativeSink.safeAction("playlist.back");
    }
    static void selectQueueRow(int index) {
        sActions++;
        // 收藏页第一层显示的是云端歌单名：点的是歌单，不是曲目。
        if (sState.showingPlaylists()) {
            Native.log("UiShell: 打开歌单第 " + index + " 项");
            NativeSink.safeAction("playlist.open=" + index);
            return;
        }
        if (sState.select(index)) {
            bindState();
            Native.log("UiShell: 选中队列第 " + index + " 行 → " + sState.currentLabel());
        }
        NativeSink.safeAction("queue.select=" + index);
    }

    /**
     * 面板内部的形态切换请求（用户点标题行 / 收起 / 最小化）。
     *
     * 与 native 调用的 {@link #setForm} 是**同一个**落点，区别只在于
     * 这里不需要等 native 决定——但形态变化仍会经 onFormChanged 回报给 native，
     * 保证 native 的命中区跟着换（否则会出现"看得见点不到"）。
     */
    // ── 6.7.36：手柄按键回调（GamepadController 调）───────────────
    static void toggleGamepadPanel() {
        if (sVisible) {
            setVisible(false);
            return;
        }
        setVisible(true);
        requestForm(sSmallCapsuleMode ? FormState.Form.Circle : FormState.Form.Bar);
    }

    private static int gamepadRowCount() {
        if (sState.showingPlaylists()) {
            return sState.playlists == null ? 0 : sState.playlists.length;
        }
        final int subKind = sState.searchSubKind;
        if (subKind == 1 || subKind == 2) {
            return (sState.searchSubNames == null ? 0 : sState.searchSubNames.length) + 2;
        }
        final int length = sState.visibleQueue().length;
        return (sState.favInPlaylist || subKind == 3 || subKind == 4) ? length + 2 : length;
    }

    static void gamepadMove(int delta) {
        final int count = gamepadRowCount();
        if (count <= 0) return;
        int current = sState.gamepadActive ? sState.gamepadSelection : (delta > 0 ? -1 : count);
        current = Math.max(0, Math.min(count - 1, current + delta));
        sState.gamepadActive = true;
        sState.gamepadSelection = current;
        bindState();
    }

    static void gamepadConfirm() {
        final int count = gamepadRowCount();
        if (count <= 0) {
            dispatchAction("play");
            return;
        }
        if (!sState.gamepadActive || sState.gamepadSelection < 0) {
            gamepadMove(1);
            return;
        }
        final int index = Math.min(count - 1, sState.gamepadSelection);
        final int subKind = sState.searchSubKind;
        if (subKind == 1 || subKind == 2) {
            if (index == 0 || index == count - 1) backSearchSub();
            else searchSubItemOpen(index - 1);
            return;
        }
        if (sState.favInPlaylist || subKind == 3 || subKind == 4) {
            if (index == 0 || index == count - 1) {
                if (sState.favInPlaylist) backFromPlaylist();
                else backSearchSub();
            } else {
                selectQueueRow(index - 1);
            }
            return;
        }
        selectQueueRow(index);
    }

    static void gamepadBack() {
        if (sState.queueAddOpen) { dispatchAction("qlist.add.close"); return; }
        if (sState.queuePageOpen) { dispatchAction("qlist.close"); return; }
        if (sState.accountsPageOpen) { dispatchAction("accountpage.close"); return; }
        if (sState.localPageOpen) { dispatchAction("localpage.close"); return; }
        if (sState.worldPageOpen) { dispatchAction("worldpage.close"); return; }
        if (sState.floatPageOpen) { dispatchAction("floatpage.close"); return; }
        if (sState.audioPageOpen) { dispatchAction("audiopage.close"); return; }
        if (sState.lyricPageOpen) { dispatchAction("lyric"); return; }
        if (sState.sourcePickerOpen) { dispatchAction("source.open"); return; }
        if (sState.settingsPageOpen) { dispatchAction("settings.close"); return; }
        if (sState.favInPlaylist) { backFromPlaylist(); return; }
        if (sState.searchSubKind != 0) { backSearchSub(); return; }
        if (sState.queueView) { dispatchAction("queue"); return; }
        if (sState.minePageOpen) { dispatchAction("tab=1"); return; }
        if (sVisible) setVisible(false);
    }

    static void gamepadTab(int delta) {
        final int[] tabs = {0, 1, 3};
        int current = 1;
        for (int i = 0; i < tabs.length; i++) if (tabs[i] == sCurTab) current = i;
        final int next = (current + delta + tabs.length) % tabs.length;
        sState.gamepadActive = false;
        sState.gamepadSelection = -1;
        dispatchAction("tab=" + tabs[next]);
    }

    static void gamepadSource(int delta) {
        final int next = (sState.sourceIndex + delta + SOURCE_COUNT) % SOURCE_COUNT;
        sState.gamepadActive = false;
        sState.gamepadSelection = -1;
        dispatchAction("source.select=" + next);
    }

    static void gamepadSubtab(int delta) {
        if (sState.recTabs == null || sState.recTabs.length == 0) return;
        final int next = (sState.recTab + delta + sState.recTabs.length) % sState.recTabs.length;
        dispatchAction("subtab=" + next);
    }

    static void gamepadVolume(int delta) {
        final int next = Math.max(0, Math.min(100, sState.volume + delta));
        dispatchAction("volume=" + next);
    }

    static void gamepadSeek(int seconds) {
        if (sState.durationSeconds <= 0) return;
        final int next = Math.max(0, Math.min(sState.durationSeconds, sState.positionSeconds + seconds));
        onSeek(Math.round(next * 100f / sState.durationSeconds), true);
    }

    static boolean requestForm(FormState.Form target) {
        if (target == null) {
            return false;
        }
        // 「关闭中面板（精简）」开着时中面板这一档不存在：
        // 从单行条点「展开」请求的 Medium 必须升级成 Large。
        // 之前原样把 Medium 交给 setForm，setForm 又把它折回 Bar → target == sForm →
        // 「已是 Bar，忽略」，按多少次都没反应（ui_native.log 里那串就是它）。
        // 注意要在**点击时**读 sState.miniOff：单行条是在 C++ 推来 miniOff 之前建的，
        // 建树时捕获的旧值（false）不可信。
        if (target == FormState.Form.Medium && sState.miniOff) {
            target = FormState.Form.Large;
        }
        if (target == sForm) {
            return false;
        }
        return setForm(FormState.nameOf(target), true);
    }

    /** native→dex：小面板极简封面开关（点击按正常展开逻辑，尊重「关闭中面板」）。 */
    public static void setMiniCover(boolean on) {
        final boolean changed = sState.miniCover != on;
        sState.miniCover = on;
        FormState.setBarCoverOnly(on);
        if (!changed) {
            return;
        }
        if (sRoot != null && sForm == FormState.Form.Bar && sPanel != null) {
            final int x = panelRect().x;
            final int y = panelRect().y;
            final DragController.Rect target =
                    FormState.rectFor(FormState.Form.Bar, sDrag, false);
            sDrag.setRect(x, y, target.w, target.h);
            rebuildPanelContent(FormState.Form.Bar);
        }
    }

    /** 诊断快照，供 native 打日志。 */
    public static String describeState() {
        StringBuilder sb = new StringBuilder();
        sb.append("mounted=").append(sRoot != null);
        sb.append(" visible=").append(sVisible);
        sb.append(" form=").append(sForm.name());
        sb.append(" rect=").append(panelRect().x).append(',').append(panelRect().y)
                .append(',').append(panelRect().w).append(',').append(panelRect().h);
        sb.append(" draggable=").append(sDraggable);
        sb.append(" drag=").append(sDrag.phase());
        sb.append(" morph=").append(sMorph.isRunning());
        sb.append(" pillAnim=").append(sPillAnim);
        sb.append(" theme{").append(sTheme.describe()).append('}');
        sb.append(" themeSwitches=").append(sModeSwitches);
        sb.append(" renders=").append(sRenderCount);
        sb.append(" degraded=").append(sDegraded);
        sb.append(" touch(in=").append(sTouchInPanel).append(",pass=")
                .append(sTouchPassThrough).append(')');
        sb.append(" actions=").append(sActions);
        sb.append(" drags=").append(sDragCount);
        sb.append(" comps{").append(ComponentFactory.describe()).append('}');
        sb.append(" themeInfo{").append(AttrTable.describe(sThemed)).append('}');
        sb.append(" activity=").append(sActivity == null ? "null" : sActivity.getClass().getName());
        return sb.toString();
    }

    /** 规格诊断（native 与 dex 是否理解同一个布局）。 */
    public static String describeSpec() {
        return SpecModel.describe(SpecModel.parse(sNativeSpec));
    }

    // ------------------------------------------------------------------
    // 渲染
    // ------------------------------------------------------------------

    /**
     * 重排并重建面板。
     *
     * @param immediate true = 不做动画（首次挂载 / 系统要求移除动画）
     */
    private static void render(boolean immediate) {
        if (sRoot == null || sThemed == null) {
            return;
        }
        // 屏幕尺寸可能在不可见期间变过（横竖屏）。
        final int w = sRoot.getWidth();
        final int h = sRoot.getHeight();
        if (w > 0 && h > 0) {
            sDrag.setScreen(w, h);
        }
        sRenderCount++;

        final DragController.Rect target = FormState.rectFor(sForm, sDrag, sPanel == null);
        if (sPanel == null) {
            rebuildPanelContent(sForm);
            panelRect().x = target.x;
            panelRect().y = target.y;
            panelRect().w = target.w;
            panelRect().h = target.h;
        }
        if (immediate || panelRect().w == 0 || panelRect().h == 0) {
            panelRect().x = target.x;
            panelRect().y = target.y;
            panelRect().w = target.w;
            panelRect().h = target.h;
            applyPanelRect();
        } else if (!sMorph.isRunning() && !sPillAnim) {
            panelRect().x = target.x;
            panelRect().y = target.y;
            panelRect().w = target.w;
            panelRect().h = target.h;
            applyPanelRect();
        }
        scheduleFrame();
    }

    /** 把 panelRect() 写进 View 的 LayoutParams。 */
    private static void applyPanelRect() {
        FrameLayout panel = sPanel;
        if (panel == null) {
            return;
        }
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(panelRect().w, panelRect().h);
        lp.leftMargin = panelRect().x;
        lp.topMargin = panelRect().y;
        lp.gravity = Gravity.TOP | Gravity.START;
        panel.setLayoutParams(lp);
        // 内容宽度变了：通知子控件重排（LinearLayout 会自己处理，但我们要
        // 保证下一次 measure 用的是新宽度——requestLayout 是显式且便宜的）。
        panel.requestLayout();
    }

    /** 重建面板内容（按形态）。旧内容整体丢弃，新内容一次性建好再换上。 */
    /** LegacyLayout 的比例档（A/B）切换用：就地重建当前形态的面板。 */
    static void refreshPanel() {
        if (sRoot == null || sThemed == null) {
            return;
        }
        rebuildPanelContent(sForm);
    }
    /** 比例档切换方向（旧「位移滑入」方案，保留字段但不再使用）。 */
    private static float sRatioSlide = 0f;

    // ---- 比例档（A 纵向堆叠 ↔ B 封面左/信息右）逐帧插值 ----
    // 与 C++ HudUi.cpp 的 expGeom(x,y,w,h,t) 同一套公式：不是换两张图滑来滑去，
    // 而是 t:0→1 时每一帧都按 t 重算几何（左列表被挤窄、右栏展开、封面变大、
    // 进度条/按钮/歌词一起挤压位移），这就是用户说的「挤压」。
    private static float sSideT = 0f;
    private static float sSideFrom = 0f;
    private static float sSideTarget = 0f;
    private static long sSideStartMs = 0;
    private static boolean sSideRunning = false;
    private static final long SIDE_MS = 300;

    /** 当前比例档插值 t：0=A（纵向堆叠），1=B（封面左/信息右）。LegacyLayout 用。 */
    static float sideT() {
        return sSideT;
    }

    static void animateRatioSwitch(boolean toB) {
        sSideFrom = sSideT;
        sSideTarget = toB ? 1f : 0f;
        sSideStartMs = SystemClock.uptimeMillis();
        sSideRunning = true;
        scheduleFrame();
    }

    private static boolean tickSide(long now) {
        if (!sSideRunning) {
            return false;
        }
        final float p = Math.min(1f, (now - sSideStartMs) / (float) SIDE_MS);
        final float e = easeOutBezier(p);
        sSideT = sSideFrom + (sSideTarget - sSideFrom) * e;
        if (p >= 1f) {
            sSideT = sSideTarget;
            sSideRunning = false;
        }
        rebuildPanelContent(sForm);
        return sSideRunning;
    }
    private static void rebuildPanelContent(FormState.Form form) {
        // 6.7.31：不是「更多」展开/收起引起的重建（切页签/切源/主题），
        // 不要再把列表恢复到上一次「更多」时的位置。
        if (!sRecToggling) sRecRestoreY = -1;
        sRecToggling = false;
        // 可拖性跟着形态走：大面板固定居中，所以必须在这里更新——
        // 只在 startMorph 里更新是不对的，首次挂载与主题重建都绕过 startMorph，
        // 那样 describeState 会长期报着上一个形态的可拖状态（诊断说谎）。
        sDraggable = FormState.isDraggable(form);
        // 条子 / 小胶囊：整块必须留在屏内（不能被拖出屏、不能只露一点）。
        // 6.5.6 把 DragController 的 fullKeep 删了，胶囊拖到右侧会滑出屏幕外不回头，
        // 这里补回。
        sDrag.setFullKeep(form == FormState.Form.Bar || form == FormState.Form.Circle);
        final Context ctx = sThemed;
        if (ctx == null || sRoot == null) {
            return;
        }
        final FrameLayout old = sPanel;
        sSuppressListFadeUntil = SystemClock.uptimeMillis() + 500L;
        clearListFade();
        clearColorFade();
        clearMorphCrossfade();
        // 任何主动重建（页签/主题/设置/滑层变化等）都取消尚未执行的收拢后重建，
        // 避免几何到位后又把同一目标重建一次。
        sPendingRebuildFor = null;
        final PanelView built = FormState.buildPanel(ctx, form, sState);
        final FrameLayout panel = built.panel;
        sPanel = panel;
        sPanelView = built;
        panel.setAlpha(1f);
        sDegraded = FormState.lastDegradedCount();
        // 比例档切换：旧面板先垫在下面，新面板从一侧滑进来（挤压推入），
        // 滑完再移除旧面板 —— 中间不会露出空白，也就不会「闪一下」。
        final float ratioSlide = sRatioSlide;
        sRatioSlide = 0f;
        if (sSlideOld != null) {
            try {
                sRoot.removeView(sSlideOld);
            } catch (Throwable ignored) {
            }
            sSlideOld = null;
        }
        sSlideRunning = false;
        panel.setTranslationX(0f);
        if (old != null && old.getParent() == sRoot) {
            sRoot.addView(panel);
            if (ratioSlide != 0f) {
                sSlideOld = old;
            } else {
                sRoot.removeView(old);
            }
        } else {
            sRoot.addView(panel);
        }
        // 先绑定一次数据，再把面板挂上去：避免"先显示空壳再填字"的一帧闪烁。
        FormState.bind(sPanelView, sState);
        if (!sSideRunning) {
            Native.log("UiShell.rebuildPanelContent: " + form.name() + " degraded=" + sDegraded
                    + " roles=" + sPanelView.roleList().size()
                    + " comps{" + ComponentFactory.describe() + "}");
        }
        if (sRebuildFromSetForm && sMorphHaveFrom) {
            // 形态切换（中↔小）：新面板先摆在「旧形态矩形」上，避免一次 traversal
            // 先把面板画在目标位置（瞬移一帧）再开始变形。
            final DragController.Rect rr = panelRect();
            final int tx = rr.x, ty = rr.y, tw = rr.w, th = rr.h;
            rr.x = Math.round(sSavedFromX);
            rr.y = Math.round(sSavedFromY);
            rr.w = Math.round(sSavedFromW);
            rr.h = Math.round(sSavedFromH);
            applyPanelRect();
            rr.x = tx;
            rr.y = ty;
            rr.w = tw;
            rr.h = th;
        } else {
            applyPanelRect();
        }
        if (!sSideRunning) {
            Native.log("UiShell.rebuildPanelContent: rect=" + panelRect().x + ","
                    + panelRect().y + "," + panelRect().w + "x" + panelRect().h);
        }
        // 大面板必须钉在屏幕正中间：不管这次 rebuild 来自哪条路（mine.toggle /
        // 比例切换 / 主题 / 歌词页…），都按 rectFor 的目标几何归位。
        // setForm 那条路除外（几何由 startMorph 负责）。
        if (!sRebuildFromSetForm && form == FormState.Form.Large && !sMorph.isRunning()) {
            final DragController.Rect c = FormState.rectFor(form, sDrag, false);
            if (c.x != panelRect().x || c.y != panelRect().y
                    || c.w != panelRect().w || c.h != panelRect().h) {
                panelRect().x = c.x;
                panelRect().y = c.y;
                panelRect().w = c.w;
                panelRect().h = c.h;
                applyPanelRect();
                Native.log("UiShell.rebuild: 大面板归中 " + c.x + "," + c.y
                        + " " + c.w + "x" + c.h);
            }
        }
        // 「alpha 0 → 淡入」已删（系统动画缩放为 0 时 ViewPropertyAnimator 不回调，
        // panel 会一直全透明 = 又变成「打不开大面板」）。比例切换现在是逐帧插值几何，
        // 也不需要位移滑入。
        refreshLayerAlphas();
        syncSourcePicker();
        ensureRippleTop();
    }

    // ------------------------------------------------------------------
    // 歌源选择：点「歌源」后从面板右缘向右扩展出一列歌源（4 项 + 当前高亮）
    // ------------------------------------------------------------------
    private static final int SOURCE_PICKER_W = 330;
    /** 与 C++ HudUi::kSources 的顺序严格一致：KC / KG / NE / LC / QQ。 */
    private static final int SOURCE_COUNT = 7;
    private static final String[] SRC_NAMES = {"酷狗概念版", "酷狗", "网易云", "本地", "QQ 音乐", "Spotify", "YouTube Music"};
    /** 选择音源弹层的显示顺序（只是位置，源下标不变）：6.5.19 按用户要求
     *  把「本地」与「QQ 音乐」互换 → KC / KG / NE / QQ / LC。 */
    private static final int[] SRC_ORDER = {0, 1, 2, 4, 5, 6, 3};
    private static final String[] SRC_BADGES = {"KC", "KG", "NE", "LC", "QQ", "SP", "YT"};
    private static final int[] SRC_COLORS = {0xFF0BAAFE, 0xFF0062FF, 0xFFE8001C, 0xFF8FA3B0, 0xFFF0D000, 0xFF1DB954, 0xFFFF0000};
    private static FrameLayout sSourcePicker;
    /** 当前正在播的扩散转场层（同一时间只允许一层，避免叠到第二层里）。 */
    private static View sRippleOverlay;
    private static ComponentFactory.RippleReveal sRippleView;
    /** 标签页切换的挤压转场层（只盖左边卡片，不影响右边播放器）。 */
    private static View sTabSlideOverlay;
    private static int sPickerBuiltIdx = -1;

    private static FrameLayout buildSourcePicker(Context ctx) {
        final int pw = SOURCE_PICKER_W;
        final int rowH = 96;
        final FrameLayout box = new FrameLayout(ctx);
        final android.graphics.drawable.GradientDrawable bgd =
                new android.graphics.drawable.GradientDrawable();
        bgd.setColor(0xFF182420);
        bgd.setCornerRadius(24f);
        box.setBackground(bgd);
        for (int k = 0; k < SOURCE_COUNT; ++k) {
            final int i = SRC_ORDER[k];
            final boolean cur = (i == sState.sourceIndex);
            final FrameLayout row = new FrameLayout(ctx);
            final android.graphics.drawable.GradientDrawable rbg =
                    new android.graphics.drawable.GradientDrawable();
            rbg.setColor(cur ? 0xFF22402F : 0x00000000);
            rbg.setCornerRadius(18f);
            row.setBackground(rbg);
            row.setClickable(true);
            final android.graphics.Bitmap logoBmp = SourceLogos.get(i);
            final FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(52, 52);
            blp.leftMargin = 18;
            blp.topMargin = 22;
            if (logoBmp != null) {
                final android.widget.ImageView logo = new android.widget.ImageView(ctx);
                logo.setImageBitmap(logoBmp);
                logo.setScaleType(android.widget.ImageView.ScaleType.FIT_XY);
                row.addView(logo, blp);
            } else {
            final android.widget.TextView badge = new android.widget.TextView(ctx);
            badge.setText(SRC_BADGES[i]);
            badge.setTextColor(0xFFFFFFFF);
            badge.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 18f);
            badge.setGravity(Gravity.CENTER);
            final android.graphics.drawable.GradientDrawable bbg =
                    new android.graphics.drawable.GradientDrawable();
            bbg.setColor(SRC_COLORS[i]);
            bbg.setCornerRadius(26f);
            badge.setBackground(bbg);
            row.addView(badge, blp);
            }
            final android.widget.TextView name = new android.widget.TextView(ctx);
            name.setText(Lang.t(SRC_NAMES[i]));
            name.setTextColor(cur ? LegacyLayout.C_ACCENT : LegacyLayout.C_TEXT);
            name.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 28f);
            name.setSingleLine(true);
            final FrameLayout.LayoutParams nlp = new FrameLayout.LayoutParams(pw - 160, 48);
            nlp.leftMargin = 86;
            nlp.topMargin = 24;
            row.addView(name, nlp);
            if (cur) {
                final android.widget.TextView tag = new android.widget.TextView(ctx);
                tag.setText(Lang.t("当前"));
                tag.setTextColor(LegacyLayout.C_ACCENT);
                tag.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 20f);
                tag.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
                final FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(64, 48);
                tlp.leftMargin = pw - 76;
                tlp.topMargin = 24;
                row.addView(tag, tlp);
            }
            final int idx = i;
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    dispatchAction("source.pick=" + idx);
                }
            });
            final FrameLayout.LayoutParams rlp =
                    new FrameLayout.LayoutParams(pw - 20, rowH - 10);
            rlp.leftMargin = 10;
            rlp.topMargin = 10 + k * rowH;
            box.addView(row, rlp);
        }
        return box;
    }

    /** 统一加一层扩散转场：先清掉还没播完的旧层（防止叠进第二层），再加新层并置顶。 */
    private static void showRipple(DragController.Rect r, float ax, float ay, float aw, float ah,
                                   float localCx, float localCy, int color, long holdMs,
                                   Runnable onCovered, float cornerRadius,
                                   String badge, String label) {
        if (sRoot == null || sThemed == null) {
            return;
        }
        if (sRippleOverlay != null) {
            try {
                sRoot.removeView(sRippleOverlay);
            } catch (Throwable ignored) {
            }
            sRippleOverlay = null;
        }
        final ComponentFactory.RippleReveal ov = new ComponentFactory.RippleReveal(
                sThemed, localCx, localCy, color, holdMs, onCovered,
                cornerRadius, badge, label);
        sRippleView = ov;
        final FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                Math.round(aw), Math.round(ah));
        lp.leftMargin = r.x + Math.round(ax);
        lp.topMargin = r.y + Math.round(ay);
        lp.gravity = Gravity.TOP | Gravity.START;
        sRoot.addView(ov, lp);
        sRippleOverlay = ov;
        try {
            sRoot.bringChildToFront(ov);
        } catch (Throwable ignored) {
        }
    }
    /** 把当前面板的指定矩形绘制成一张位图（用于标签页挤压转场的旧/新内容快照）。 */
    private static android.graphics.Bitmap snapshotPanelRect(float x, float y, float w, float h, float radius) {
        if (sPanel == null || w < 1f || h < 1f) return null;
        try {
            final int bw = Math.max(1, Math.round(w)), bh = Math.max(1, Math.round(h));
            final android.graphics.Bitmap raw = android.graphics.Bitmap.createBitmap(
                    bw, bh, android.graphics.Bitmap.Config.ARGB_8888);
            final android.graphics.Canvas c = new android.graphics.Canvas(raw);
            c.translate(-x, -y);
            // 形态切换的内容层不属于"当前真实内容"；快照时临时隐藏。
            final android.view.View mv = sMorphContent;
            final android.view.View cf = sColorFadeView;
            boolean hidM = false, hidC = false;
            if (mv != null && mv.getParent() == sPanel) {
                mv.setVisibility(android.view.View.INVISIBLE);
                hidM = true;
            }
            if (cf != null && cf.getParent() == sPanel) {
                cf.setVisibility(android.view.View.INVISIBLE);
                hidC = true;
            }
            try {
                sPanel.draw(c);
            } finally {
                if (hidM) mv.setVisibility(android.view.View.VISIBLE);
                if (hidC) cf.setVisibility(android.view.View.VISIBLE);
            }
            // 圆角裁剪：转场层与面板/卡片同圆角，不能露方角。
            final android.graphics.Bitmap bmp = android.graphics.Bitmap.createBitmap(
                    bw, bh, android.graphics.Bitmap.Config.ARGB_8888);
            final android.graphics.Canvas oc = new android.graphics.Canvas(bmp);
            final android.graphics.Path clip = new android.graphics.Path();
            clip.addRoundRect(new android.graphics.RectF(0, 0, bw, bh), radius, radius,
                    android.graphics.Path.Direction.CW);
            oc.clipPath(clip);
            oc.drawBitmap(raw, 0, 0, null);
            raw.recycle();
            return bmp;
        } catch (Throwable t) {
            Native.log("UiShell.snapshotPanelRect 失败: " + t);
            return null;
        }
    }
    /**
     * 左栏内容页转场：只滑动**页签下方的内容视口**，四个页签（搜索/发现/收藏/我的）
     * 保持原地不动；旧内容滑出、新内容滑入（260ms 平滑）。
     */
    private static void startTabSlide(final android.graphics.Bitmap oldBmp, final boolean forward) {
        try {
            if (sRoot == null || sPanel == null || oldBmp == null) return;
            clearListFade();
            final DragController.Rect r = panelRect();
            final int[] cr = LegacyLayout.libraryContentRectPx(sThemed, r.w, r.h);
            final float ax = cr[0], ay = cr[1], aw = cr[2], ah = cr[3];
            final android.graphics.Bitmap newBmp = snapshotPanelRect(ax, ay, aw, ah, cr[4]);
            if (newBmp == null) return;
            if (sTabSlideOverlay != null) {
                try { sRoot.removeView(sTabSlideOverlay); } catch (Throwable ignored) {}
                sTabSlideOverlay = null;
            }
            final FrameLayout layer = new FrameLayout(sThemed);
            layer.setClipChildren(true);
            layer.setClickable(true);
            final android.widget.ImageView oldIv = new android.widget.ImageView(sThemed);
            oldIv.setImageBitmap(oldBmp);
            oldIv.setScaleType(android.widget.ImageView.ScaleType.FIT_XY);
            final android.widget.ImageView newIv = new android.widget.ImageView(sThemed);
            newIv.setImageBitmap(newBmp);
            newIv.setScaleType(android.widget.ImageView.ScaleType.FIT_XY);
            layer.addView(oldIv, new FrameLayout.LayoutParams(Math.round(aw), Math.round(ah)));
            layer.addView(newIv, new FrameLayout.LayoutParams(Math.round(aw), Math.round(ah)));
            final float dir = forward ? -1f : 1f;  // 用户反馈整体反向
            newIv.setTranslationX(-dir * aw);
            final FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Math.round(aw), Math.round(ah));
            lp.leftMargin = r.x + Math.round(ax);
            lp.topMargin = r.y + Math.round(ay);
            lp.gravity = Gravity.TOP | Gravity.START;
            sRoot.addView(layer, lp);
            sTabSlideOverlay = layer;
            final android.view.animation.DecelerateInterpolator dec =
                    new android.view.animation.DecelerateInterpolator(1.6f);
            oldIv.animate().translationX(dir * aw).setDuration(260L).setInterpolator(dec)
                    .withEndAction(new Runnable() { @Override public void run() {
                        try {
                            if (sTabSlideOverlay == layer) sTabSlideOverlay = null;
                            sRoot.removeView(layer);
                        } catch (Throwable ignored) {}
                        oldBmp.recycle();
                        newBmp.recycle();
                    }}).start();
            newIv.animate().translationX(0f).setDuration(260L).setInterpolator(dec).start();
        } catch (Throwable t) {
            Native.log("UiShell.startTabSlide 失败: " + t);
        }
    }
    /**
     * 当前形态是 Station 时：拍下左栏内容视口（页签下方），重建，再让旧/新内容
     * 在视口内滑动（页签保持常驻）。非 Station 直接重建。
     */
    private static void rebuildWithContentSlide(boolean forward) {
        if (sRoot == null || sThemed == null || sForm != FormState.Form.Large) {
            rebuildPanelContent(sForm);
            return;
        }
        final DragController.Rect pr = panelRect();
        final int[] cr = LegacyLayout.libraryContentRectPx(sThemed, pr.w, pr.h);
        final android.graphics.Bitmap oldBmp = snapshotPanelRect(
                cr[0], cr[1], cr[2], cr[3], cr[4]);
        rebuildPanelContent(sForm);
        if (oldBmp != null) {
            sPanel.post(new Runnable() { @Override public void run() {
                startTabSlide(oldBmp, forward);
            }});
        }
    }

    /** 加载完成信号：立刻进入第二段擦除（不再等固定秒数）。 */
    static void finishRippleNow() {
        try {
            if (sRippleView != null) {
                sRippleView.finishNow();
            }
        } catch (Throwable ignored) {
        }
    }
    /** 重建面板会往 sRoot 末尾加新面板：把还在播的转场层重新顶到最上面。 */
    private static void ensureRippleTop() {
        try {
            if (sRippleOverlay != null && sRoot != null
                    && sRippleOverlay.getParent() == sRoot) {
                sRoot.bringChildToFront(sRippleOverlay);
            }
        } catch (Throwable ignored) {
        }
    }
    /** 切标签页的扩散转场：只覆盖左边卡片（宽度跟比例档 A/B 走），从被点的 tab 按钮扩散。 */
    static void playTabRipple(int tabIdx, final Runnable onCovered) {
        try {
            if (sRoot == null || sThemed == null) {
                return;
            }
            final DragController.Rect r = panelRect();
            final float w = r.w;
            final float h = r.h;
            // 与 LegacyLayout.buildLarge 的 leftW = lp(w-776, w-1236, sideT) 同一公式。
            final float leftW = Math.max(120f,
                    (w - 776f) + ((w - 1236f) - (w - 776f)) * sideT());
            final float ax = 16f;
            final float ay = 8f;
            final float aw = leftW + 48f;
            final float ah = h - 16f;
            final float tabCell = leftW / 4f;
            final int ti = Math.max(0, Math.min(3, tabIdx));
            final float bx = 40f + ti * tabCell + tabCell / 2f;
            final float by = h - 54f + 23f;
            final int color = AttrTable.resolveColor(sThemed, Tokens.ATTR_PRIMARY,
                    Tokens.FALLBACK_PRIMARY);
            showRipple(r, ax, ay, aw, ah, bx - ax, by - ay, color, 900L, onCovered, 24f, null, null);
        } catch (Throwable t) {
            Native.log("UiShell.playTabRipple 失败: " + t);
        }
    }
    /** 切歌源的扩散转场：在面板矩形上盖一层圆扩散（主题色），停一会再从最远处收缩削去。 */
    static void playSourceRipple(final int srcIdx, final Runnable onCovered) {
        try {
            if (sRoot == null || sThemed == null) {
                return;
            }
            final DragController.Rect r = panelRect();
            final int si = Math.max(0, Math.min(SOURCE_COUNT - 1, srcIdx));
            // 过渡背景色改用平台品牌色 + 平台徽标/名称
            clearListFade();
            final int color = SourceLogos.primary(si);
            // 提前解码（内嵌 192px PNG → Bitmap），避免图标在动画后段才解码出来。
            SourceLogos.get(si);
            final float bx = r.w * 0.5f;
            final float by = r.h * 0.5f;
            final String logoTag = (SourceLogos.get(si) != null)
                    ? ("logo:" + si) : SRC_BADGES[si];
            showRipple(r, 0f, 0f, r.w, r.h, bx, by, color, 1800L, onCovered,
                    28f, logoTag, Lang.t(SRC_NAMES[si]));
        } catch (Throwable t) {
            Native.log("UiShell.playSourceRipple 失败: " + t);
        }
    }
    private static void syncSourcePicker() {
        // 新 UI 把歌源选择画成面板内的 sheet（LegacyLayout.addSheets），不再使用
        // 旧的「向右展开一列」浮在根视图上的覆盖层。这里只负责清理旧层。
        if (sSourcePicker != null) {
            try {
                if (sRoot != null) {
                    sRoot.removeView(sSourcePicker);
                }
            } catch (Throwable ignored) {
            }
            sSourcePicker = null;
        }
        sPickerBuiltIdx = -1;
    }

    /** 把状态变化刷到已有控件上（不重建视图树）。 */
    private static void bindState() {
        FormState.bind(sPanelView, sState);
    }

    /** 这些切换用「宽度形变」而不是整框缩放：圆胶囊本身不拉伸。 */
    private static boolean canPillAnimate(FormState.Form previous, FormState.Form target,
                                          boolean canAnimate) {
        if (!canAnimate) return false;
        if (target == FormState.Form.Circle) {
            return previous == FormState.Form.Bar || previous == FormState.Form.CircleNotify;
        }
        return target == FormState.Form.CircleNotify && previous == FormState.Form.Circle;
    }

    private static void setPillContentAlpha(float a) {
        sPillContentA = Math.max(0f, Math.min(1f, a));
        final FrameLayout panel = sPanel;
        if (panel == null) return;
        for (int i = 0; i < panel.getChildCount(); i++) {
            final View c = panel.getChildAt(i);
            if (c.getAlpha() != sPillContentA) c.setAlpha(sPillContentA);
        }
    }

    /** 宽度走 LayoutParams，x 走 translationX：避免每帧整棵父布局重排。 */
    private static void applyPillRect() {
        final FrameLayout panel = sPanel;
        if (panel == null) return;
        final android.view.ViewGroup.LayoutParams raw = panel.getLayoutParams();
        if (!(raw instanceof FrameLayout.LayoutParams)) {
            applyPanelRect();
            return;
        }
        final FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) raw;
        final int w = Math.max(1, panelRect().w);
        if (lp.width != w || lp.height != panelRect().h) {
            lp.width = w;
            lp.height = panelRect().h;
            panel.requestLayout();
        }
        panel.setTranslationX(panelRect().x - lp.leftMargin);
    }

    private static void startPillAnim(FormState.Form previous, FormState.Form target,
                                      float fromX, float fromW, float toX, float toW,
                                      boolean fadeContent) {
        sMorphHaveFrom = false;
        sPillAnim = true;
        sPillAnimStartMs = android.os.SystemClock.uptimeMillis();
        sPillAnimKind = target == FormState.Form.Circle ? 0 : 1;
        sPillAnimDurMs = sPillAnimKind == 0 ? 300 : 380;
        sPillFromX = fromX;
        sPillFromW = fromW;
        sPillToX = toX;
        sPillToW = toW;
        sPillFadeContent = fadeContent;
        sPillContentA = 1f;
        if (fadeContent) setPillContentAlpha(1f);
        scheduleFrame();
    }

    private static boolean tickPillAnim(long now) {
        if (!sPillAnim) return false;
        final float p = Math.min(1f, (now - sPillAnimStartMs) / (float) sPillAnimDurMs);
        final float e = p < 0.5f ? 2f * p * p
                : 1f - (float) Math.pow(-2f * p + 2f, 2f) / 2f;
        final float w = sPillFromW + (sPillToW - sPillFromW) * e;
        final float x = sPillFromX + (sPillToX - sPillFromX) * e;
        panelRect().x = Math.round(x);
        panelRect().w = Math.max(1, Math.round(w));
        applyPillRect();
        if (sPillFadeContent) {
            setPillContentAlpha(Math.max(0f, 1f - e * 2.2f));
        }
        if (p >= 1f) {
            sPillAnim = false;
            sPillContentA = 1f;
            if (sPillAnimKind == 0) {
                sRebuildFromSetForm = true;
                rebuildPanelContent(FormState.Form.Circle);
                sRebuildFromSetForm = false;
                applyPanelRect();
                if (sPanel != null) sPanel.setTranslationX(0f);
            } else {
                applyPanelRect();
                if (sPanel != null) sPanel.setTranslationX(0f);
                refreshLayerAlphas();
            }
            return false;
        }
        return true;
    }

    /** 启动容器变换动画。 */
    private static void startMorph(FormState.Form target, boolean animated) {
        if (sPanel == null) {
            return;
        }
        final DragController.Rect r = FormState.rectFor(target, sDrag, false);
        final float fx = sMorphHaveFrom ? sSavedFromX : panelRect().x;
        final float fy = sMorphHaveFrom ? sSavedFromY : panelRect().y;
        final float fw = sMorphHaveFrom ? sSavedFromW : panelRect().w;
        final float fh = sMorphHaveFrom ? sSavedFromH : panelRect().h;
        sMorphHaveFrom = false;
        TransformAnimator.Box from = new TransformAnimator.Box().set(
                fx, fy, fw > 0 ? fw : r.w, fh > 0 ? fh : r.h,
                FormState.radiusFor(target), FormState.elevationFor(target));
        TransformAnimator.Box to = new TransformAnimator.Box().set(r.x, r.y, r.w, r.h,
                FormState.radiusFor(target), FormState.elevationFor(target));
        final int duration = animated ? Tokens.DURATION_MORPH : 0;
        sMorphAnchorTop = true;
        sMorphFromY = from.y;
        sMorphToY = to.y;
        sMorphFromW = from.w;
        sMorphToW = to.w;
        sMorph.start(from, to, SystemClock.uptimeMillis(), duration);
        panelRect().x = r.x;
        panelRect().y = r.y;
        panelRect().w = r.w;
        panelRect().h = r.h;
        sDraggable = FormState.isDraggable(target);
        if (!sMorph.isRunning()) {
            applyPanelRect();
        }
        scheduleFrame();
    }

    /** 释放形态切换的内容层（可重复调用）。 */
    private static void clearMorphCrossfade() {
        final MorphContentView mv = sMorphContent;
        final android.graphics.Bitmap ob = sMorphOldBmp;
        final android.graphics.Bitmap nb = sMorphNewBmp;
        sMorphContent = null;
        sMorphOldBmp = null;
        sMorphNewBmp = null;
        if (mv != null) {
            try {
                final android.view.ViewParent p = mv.getParent();
                if (p instanceof android.view.ViewGroup) {
                    ((android.view.ViewGroup) p).removeView(mv);
                }
            } catch (Throwable ignored) {}
        }
        if (ob != null && !ob.isRecycled()) {
            try { ob.recycle(); } catch (Throwable ignored) {}
        }
        if (nb != null && !nb.isRecycled()) {
            try { nb.recycle(); } catch (Throwable ignored) {}
        }
        // 过渡时内容子 View 被临时藏起（内容层只拍内容、背景仍由 live 根背景提供），
        // 这里移除内容层后把背景/内容/滑层的透明度重新落回。
        refreshLayerAlphas();
    }

    /** 把当前面板按当前尺寸拍成低一档分辨率的快照（形变过渡的旧画面）。 */
    private static android.graphics.Bitmap captureMorphOld(int radiusPx) {
        try {
            if (sPanel == null) return null;
            final int w = sPanel.getWidth();
            final int h = sPanel.getHeight();
            if (w <= 0 || h <= 0) return null;
            return drawMorphShot(sPanel, w, h, radiusPx, 4096);
        } catch (Throwable t) {
            Native.log("captureMorphOld 失败: " + t);
            return null;
        }
    }

    /** 把目标形态面板按目标尺寸强制 measure/layout 后拍成快照（形变过渡的新画面）。 */
    private static android.graphics.Bitmap captureMorphNew(FrameLayout panel,
                                                           int w, int h, int radiusPx) {
        try {
            if (panel == null || w <= 0 || h <= 0) return null;
            final int wSpec = android.view.View.MeasureSpec.makeMeasureSpec(w,
                    android.view.View.MeasureSpec.EXACTLY);
            final int hSpec = android.view.View.MeasureSpec.makeMeasureSpec(h,
                    android.view.View.MeasureSpec.EXACTLY);
            panel.measure(wSpec, hSpec);
            panel.layout(0, 0, w, h);
            return drawMorphShot(panel, w, h, radiusPx, 1600);
        } catch (Throwable t) {
            Native.log("captureMorphNew 失败: " + t);
            return null;
        }
    }

    private static android.graphics.Bitmap drawMorphShot(android.view.View panel,
                                                          int w, int h, int radiusPx, int maxDim) {
        final float scale = Math.min(1f, maxDim / (float) Math.max(w, h));
        final int bw = Math.max(1, Math.round(w * scale));
        final int bh = Math.max(1, Math.round(h * scale));
        final android.graphics.Bitmap raw = android.graphics.Bitmap.createBitmap(
                bw, bh, android.graphics.Bitmap.Config.ARGB_8888);
        final android.graphics.Canvas c = new android.graphics.Canvas(raw);
        c.scale(scale, scale);
        // 背景透明度现在由 live 面板根背景提供；过渡快照只拍内容，否则旧/新两张
        // 半透明背景叠加会让过渡期间比静止时更不透明（之前的双重 alpha 问题）。
        final android.graphics.drawable.Drawable bg = panel.getBackground();
        if (bg != null) bg.mutate().setAlpha(0);
        panel.draw(c);
        if (bg != null) {
            bg.mutate().setAlpha(Math.round(255f * Math.max(0f, Math.min(1f, sState.panelAlpha))));
        }
        final android.graphics.Bitmap out = android.graphics.Bitmap.createBitmap(
                bw, bh, android.graphics.Bitmap.Config.ARGB_8888);
        final android.graphics.Canvas oc = new android.graphics.Canvas(out);
        final android.graphics.Path clip = new android.graphics.Path();
        final float rr = radiusPx * scale;
        clip.addRoundRect(new android.graphics.RectF(0, 0, bw, bh), rr, rr,
                android.graphics.Path.Direction.CW);
        oc.clipPath(clip);
        oc.drawBitmap(raw, 0, 0, null);
        raw.recycle();
        return out;
    }

    /**
     * 形态切换的内容过渡层：旧内容先淡出，新内容再淡入，且旧/新两张图都按各自
     * 原始像素尺寸绘制，不随容器几何变化做 FIT_XY 拉伸；背景由 live 根背景提供。
     */
    private static void attachMorphCrossfade(android.graphics.Bitmap oldBmp,
                                              android.graphics.Bitmap newBmp,
                                              int oldW, int oldH, int newW, int newH,
                                              float radius) {
        clearMorphCrossfade();
        if (sPanel == null || oldBmp == null || newBmp == null
                || oldW <= 0 || oldH <= 0 || newW <= 0 || newH <= 0) {
            if (oldBmp != null && !oldBmp.isRecycled()) oldBmp.recycle();
            if (newBmp != null && !newBmp.isRecycled()) newBmp.recycle();
            return;
        }
        final Context ctx = sThemed != null ? sThemed : sPanel.getContext();
        // 真实内容隐藏，只留 live 根背景 + 过渡内容层；旧/新内容按时间顺序显示，
        // 不重叠、不拉伸。
        final int childCount = sPanel.getChildCount();
        for (int i = 0; i < childCount; i++) {
            sPanel.getChildAt(i).setAlpha(0f);
        }
        final MorphContentView mv = new MorphContentView(ctx, oldBmp, oldW, oldH,
                newBmp, newW, newH, radius);
        mv.setClickable(false);
        mv.setFocusable(false);
        sPanel.addView(mv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        sMorphContent = mv;
        sMorphOldBmp = oldBmp;
        sMorphNewBmp = newBmp;
        final FrameLayout host = sPanel;
        host.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (host == sPanel && sMorphContent == mv) clearMorphCrossfade();
            }
        }, Tokens.DURATION_MORPH + 90L);
    }

    /** 旧/新内容快照层：固定自然尺寸、顺序淡出淡入；不把旧 UI 拉到新比例。 */
    private static final class MorphContentView extends View {
        private static final long OLD_FADE = 110L;
        private static final long NEW_START = 120L;
        private static final long NEW_FADE = 180L;
        private static final long TOTAL = 360L;
        private final android.graphics.Bitmap oldBmp, newBmp;
        private final int oldW, oldH, newW, newH;
        private final float radius;
        private final long startMs = SystemClock.uptimeMillis();
        private final android.graphics.Paint paint = new android.graphics.Paint(
                android.graphics.Paint.ANTI_ALIAS_FLAG | android.graphics.Paint.FILTER_BITMAP_FLAG);
        private final android.graphics.RectF dst = new android.graphics.RectF();
        private final android.graphics.Path clip = new android.graphics.Path();

        MorphContentView(Context ctx, android.graphics.Bitmap ob, int ow, int oh,
                         android.graphics.Bitmap nb, int nw, int nh, float radius) {
            super(ctx);
            oldBmp = ob; oldW = ow; oldH = oh;
            newBmp = nb; newW = nw; newH = nh;
            this.radius = radius;
            setWillNotDraw(false);
        }

        private static float clamp01(float v) {
            return v < 0f ? 0f : (v > 1f ? 1f : v);
        }

        @Override
        protected void onDraw(android.graphics.Canvas c) {
            final long now = SystemClock.uptimeMillis();
            final float t = now - startMs;
            final float oldA = 1f - clamp01(t / (float) OLD_FADE);
            final float newA = clamp01((t - NEW_START) / (float) NEW_FADE);
            final int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            clip.reset();
            clip.addRoundRect(new android.graphics.RectF(0f, 0f, w, h), radius, radius,
                    android.graphics.Path.Direction.CW);
            c.save();
            c.clipPath(clip);
            if (newA > 0f) {
                paint.setAlpha(Math.round(255f * newA));
                dst.set(0f, 0f, newW, newH);
                c.drawBitmap(newBmp, null, dst, paint);
            }
            if (oldA > 0f) {
                paint.setAlpha(Math.round(255f * oldA));
                dst.set(0f, 0f, oldW, oldH);
                c.drawBitmap(oldBmp, null, dst, paint);
            }
            c.restore();
            if (t < TOTAL) {
                postInvalidateOnAnimation();
            }
        }
    }

    /** 主题生效：换 themed Context 并重建视图树（不闪白）。 */    /** 主题生效：换 themed Context 并重建视图树（不闪白）。 */
    private static void applyTheme() {
        final Activity activity = sActivity;
        if (activity == null || sRoot == null) {
            return;
        }
        final int themeRes = ThemeState.resolveThemeRes(activity, sTheme.isDark());
        final Context themed = ThemeBridge.wrap(activity, themeRes, sTheme.isDark());
        if (themed == null) {
            Native.log("UiShell.applyTheme: 新主题不可用，保持旧主题");
            return;
        }
        sThemed = themed;
        Native.log("UiShell.applyTheme: dark=" + sTheme.isDark() + " " + ThemeBridge.describe(themed));
        NativeSink.safeThemeModeChanged(sTheme.isDark() ? 1 : 0, modeName());
        rebuildPanelContent(sForm);
        applyPanelRect();
        scheduleFrame();
    }

    // ------------------------------------------------------------------
    // 帧循环
    // ------------------------------------------------------------------

    private static void scheduleFrame() {
        if (sFramePosted) {
            return;
        }
        sFramePosted = true;
        mainHandler().post(new Runnable() {
            @Override
            public void run() {
                sFramePosted = false;
                final long now = SystemClock.uptimeMillis();
                boolean needMore = false;
                needMore |= tickSide(now);
                needMore |= tickSlide(now);
                needMore |= tickPillAnim(now);
                if (sMorph.isRunning()) {
                    needMore |= sMorph.tick(now);
                    TransformAnimator.Box box = sMorph.current();
                    panelRect().x = Math.round(box.x);
                    panelRect().y = Math.round(box.y);
                    panelRect().w = Math.round(box.w);
                    panelRect().h = Math.round(box.h);
                    applyPanelRect();
                }
                if (!sMorph.isRunning() && !sPillAnim
                        && sDrag.phase() == DragController.Phase.Idle) {
                    final DragController.Rect snap =
                            FormState.rectFor(sForm, sDrag, false);
                    if (snap.x != panelRect().x || snap.y != panelRect().y
                            || snap.w != panelRect().w || snap.h != panelRect().h) {
                        panelRect().x = snap.x;
                        panelRect().y = snap.y;
                        panelRect().w = snap.w;
                        panelRect().h = snap.h;
                        applyPanelRect();
                    }
                }
                if (sDrag.phase() == DragController.Phase.Coasting
                        || sDrag.phase() == DragController.Phase.Settling) {
                    needMore |= sDrag.tick();
                    DragController.Rect r = sDrag.rect();
                    panelRect().x = r.x;
                    panelRect().y = r.y;
                    applyPanelRect();
                }
                if (sDragSavePending && sDrag.phase() == DragController.Phase.Idle) {
                    sDragSavePending = false;
                    persistDragPosition();
                }
                if (needMore) {
                    scheduleFrame();
                }
            }
        });
    }

    private static View sSlideOld;
    private static float sSlideFrom;
    private static long sSlideStartMs;
    private static boolean sSlideRunning;

    private static void startSlide(View view, float fromX, long nowMs) {
        sSlideFrom = fromX;
        sSlideStartMs = nowMs;
        sSlideRunning = true;
        view.setTranslationX(fromX);
        scheduleFrame();
    }

    private static boolean tickSlide(long now) {
        if (!sSlideRunning) {
            return false;
        }
        final FrameLayout panel = sPanel;
        final float p = Math.min(1f, (now - sSlideStartMs) / 300f);
        final float e = easeOutBezier(p);
        if (panel != null) {
            panel.setTranslationX(sSlideFrom * (1f - e));
        }
        if (p < 1f) {
            return true;
        }
        sSlideRunning = false;
        if (panel != null) {
            panel.setTranslationX(0f);
        }
        final View old = sSlideOld;
        if (old != null) {
            try {
                if (sRoot != null) {
                    sRoot.removeView(old);
                }
            } catch (Throwable ignored) {
            }
            sSlideOld = null;
        }
        return false;
    }

    /** cubic-bezier(0.23, 1, 0.32, 1) 求值（MD3 kEaseOut）。
     *  PathInterpolator 是 API 21，编译用的 android.jar 里没有，所以自己算。 */
    private static float easeOutBezier(float x) {
        if (x <= 0f) {
            return 0f;
        }
        if (x >= 1f) {
            return 1f;
        }
        float lo = 0f;
        float hi = 1f;
        float s = x;
        for (int i = 0; i < 24; i++) {
            s = (lo + hi) / 2f;
            final float u = 1f - s;
            final float bx = 3f * u * u * s * 0.23f + 3f * u * s * s * 0.32f + s * s * s;
            if (bx < x) {
                lo = s;
            } else {
                hi = s;
            }
        }
        final float u = 1f - s;
        return 3f * u * u * s * 1f + 3f * u * s * s * 1f + s * s * s;
    }

    private static boolean morphAllowed() {
        try {
            // 系统"移除动画"：animator duration scale 为 0。
            // 这是 API 26 的方法，编译用 android.jar 是 API 16 → 反射。
            java.lang.reflect.Method m =
                    android.animation.ValueAnimator.class.getMethod("getDurationScale");
            Object v = m.invoke(null);
            if (v instanceof Float) {
                return ((Float) v).floatValue() != 0f;
            }
            return true;
        } catch (Throwable t) {
            return true; // 读不到就当允许（宁可多动一次，也不要一直不动）
        }
    }

    // ------------------------------------------------------------------
    // 触摸
    // ------------------------------------------------------------------

    /**
     * 根 View 的触摸处理。**面板外恒返回 false**（不遮挡游戏）。
     *
     * 面板内的规则：
     *  1. DOWN：判断是否落在把手/标题行 → 开始拖动会话；落在面板内其他位置 →
     *     交还给子控件（返回 false，让 ViewGroup 的分发继续给子 View）；
     *  2. MOVE/UP：拖动中 → 更新位置并消费。
     */
    private static boolean handleTouch(MotionEvent event) {
        if (!sVisible || sPanel == null) {
            return false;
        }
        // 用 raw 坐标：面板矩形是屏幕坐标（见类注释）。
        final int x = Math.round(event.getRawX());
        final int y = Math.round(event.getRawY());
        final int action = event.getActionMasked();

        if (action == MotionEvent.ACTION_DOWN) {
            sBlankTap = false;
            sBlankMoved = false;
            // 注意：拖动起点**不在这里**登记。本方法只在"没有子控件消费 DOWN"
            // 时才会被调用，在这里记起点会导致起点停留在上一次手势（详见
            // buildRoot 里 onInterceptTouchEvent 的说明）。这里只做计数。
            if (!sPanelRectContains(x, y)) {
                sTouchPassThrough++;
                // 6.5.93（借朋友 6.6.5）：点面板外「立刻收起」，但**不消费**这次事件
                // ——6.5.8 之前是 DOWN 里 return true 把游戏按键吃掉了才回退的；
                // 现在直接收起 + return false，游戏照样收到这次点击。
                if (canCollapseOutside()) collapseFromOutsideTap();
                return false; // 面板外：让游戏拿到这个事件
            }
            sTouchInPanel++;
            return FormState.isDraggable(sForm) && !sheetOpenNow();
        }

        if (action == MotionEvent.ACTION_MOVE && sBlankTap) {
            final int slop = Math.max(1, Math.round(Tokens.DRAG_TOUCH_SLOP_DP * density()));
            final int dx = x - sBlankDownX, dy = y - sBlankDownY;
            if (dx * dx + dy * dy > slop * slop) sBlankMoved = true;
            return true;
        }
        if (action == MotionEvent.ACTION_MOVE && sDragCandidate
                && sDrag.phase() == DragController.Phase.Idle) {
            // DOWN 没被子控件消费时，ViewGroup 之后直接把事件发给 onTouchEvent
            // （不再问 onInterceptTouchEvent）→ 「起拖」只能在这里补一次。
            if (tryStartDrag(event)) {
                sDrag.track(x, y);
                final DragController.Rect r = sDrag.rect();
                panelRect().x = r.x;
                panelRect().y = r.y;
                applyPanelRect();
                return true;
            }
        }
        if (sDrag.phase() == DragController.Phase.Tracking
                || sDrag.phase() == DragController.Phase.Coasting) {
            if (action == MotionEvent.ACTION_MOVE) {
                if (sDrag.phase() == DragController.Phase.Tracking) {
                    boolean consumed = sDrag.track(x, y);
                    if (consumed) {
                        DragController.Rect r = sDrag.rect();
                        panelRect().x = r.x;
                        panelRect().y = r.y;
                        applyPanelRect();
                    }
                    // 按下之后无论是否越过斜率，事件都属于我们了：
                    // 返回 false 会让 ViewGroup 把 MOVE 派给子控件（按钮会误触发）。
                    return true;
                }
                return true;
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                final boolean wasDrag = sDrag.isDrag();
                final boolean more = sDrag.release();
                sDragCandidate = false;
                if (wasDrag) {
                    sDragCount++;
                    // 先记一次；滑行/吸附停稳后帧循环会再记一次最终位置。
                    sDragSavePending = true;
                    persistDragPosition();
                }
                if (more) {
                    scheduleFrame();
                }
                // 同样：手势归我们，无论最后判定是拖动还是点击。
                return true;
            }
        }
        if ((action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL)
                && sBlankTap) {
            final boolean tap = action == MotionEvent.ACTION_UP && !sBlankMoved;
            sBlankTap = false;
            sBlankMoved = false;
            if (tap) collapseFromOutsideTap();
            return true;
        }
        return false;
    }

    private static boolean canCollapseOutside() {
        // 6.5.93（借朋友 6.6.5）：大/中面板、以及小胶囊模式下的条子，点外面都自动收起。
        // 关键区别：现在**不消费事件**（DOWN 里 return false），所以不会像 6.5.6 那样
        // 把 Minecraft 的跳跃/攻击触摸吃掉。滑层开着时也照旧收起。
        // 6.6.0：加开关「点击面板外收起面板」——关掉后只剩滑层开着时才收。
        if (!sOutsideCollapseOn) return sheetOpenNow();
        if (sheetOpenNow()) return true;
        if (sForm == FormState.Form.Large || sForm == FormState.Form.Medium) return true;
        if (sForm == FormState.Form.Bar) return sSmallCapsuleMode;
        return false;
    }

    /** 面板外空白点击：关闭滑层，直接收紧到当前方案的最小形态。 */
    private static void collapseFromOutsideTap() {
        sState.settingsPageOpen = false;
        sState.worldPageOpen = false;
        sState.sourcePickerOpen = false;
        sState.lyricPageOpen = false;
        sState.queuePageOpen = false;
        sState.queueAddOpen = false;
        sState.floatPageOpen = false;
        sState.accountsPageOpen = false;
        sState.localPageOpen = false;   // 6.7.35
        sState.audioPageOpen = false;
        sState.minePageOpen = false;
        requestForm(sSmallCapsuleMode ? FormState.Form.Circle : FormState.Form.Bar);
    }

    /**
     * 按下点是否落在「可滚动子控件」上（目前只有队列列表）。
     *
     * 为什么需要这条：整块面板可拖之后，列表区域的纵向手势有了**两个**
     * 合法主人——滚列表，还是拖面板。任务歧义必须由确定性规则解决，
     * 不能靠"谁先抢到"。这里的规则是：**列表优先**。
     *
     * 理由（ui-design-kit 的手势章节同款判断）：列表是内容的载体，用户
     * 在列表上竖划的心智预期是"翻内容"；而拖动面板是低频操作，用户在
     * 列表上想拖窗子时，可以按在列表以外的任何地方（头部、进度条、空白）。
     *
     * 判据用 `canScrollVertically`，不是"是不是 ScrollView 类"：
     * 条目少到不需要滚动时，列表不该继续霸占手势，那时拖面板更符合预期。
     */
    private static boolean overScrollableChild() {
        final View panel = sPanel;
        if (panel == null) {
            return false;
        }
        return hitScrollable(panel, sDownRawX - panelRect().x, sDownRawY - panelRect().y);
    }

    /** 递归找按下点下方的可纵向滚动 View（坐标已换算成 parent 局部坐标）。 */
    private static boolean hitScrollable(View view, int x, int y) {
        if (!(view instanceof ViewGroup)) {
            return false;
        }
        final ViewGroup group = (ViewGroup) view;
        for (int i = group.getChildCount() - 1; i >= 0; i--) {
            final View child = group.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE) {
                continue;
            }
            final int cx = x - child.getLeft();
            final int cy = y - child.getTop();
            if (cx < 0 || cy < 0 || cx >= child.getWidth() || cy >= child.getHeight()) {
                continue;
            }
            if (child instanceof android.widget.ScrollView) {
                // 只有"真的还能滚"时才让位；已经到底/没内容时，手势该归拖动。
                return child.canScrollVertically(1) || child.canScrollVertically(-1);
            }
            if (child instanceof ComponentFactory.CanvasProgress) {
                // 进度条区域优先给进度条：按在条上就不能先被面板拖动抢走。
                // 之前只判断 isScrubbing，父层先收到 MOVE 时还没置位，于是面板
                // 先进入拖动，中面板/未固定面板的进度条几乎拖不动。
                return true;
            }
            if (hitScrollable(child, cx, cy)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 判断这次 MOVE 是否应该把面板拖动接管过来。
     *
     * 两条事件路径都要调它：一条是 {@code onInterceptTouchEvent}（子控件
     * 消费了 DOWN 时），一条是根 View 的 {@code onTouchEvent}（没人消费 DOWN
     * 时）。漏掉任何一条，都会出现"面板某块区域能拖、另一块拖不动"。
     *
     * @return true 表示本次已接管，调用方应消费该事件
     */
    private static boolean tryStartDrag(MotionEvent event) {
        if (sPinned || sheetOpenNow() || !sDragCandidate
                || sDrag.phase() == DragController.Phase.Tracking) {
            return false;
        }
        final int dx = Math.round(event.getRawX()) - sDownRawX;
        final int dy = Math.round(event.getRawY()) - sDownRawY;
        final int slop = Math.max(1, Math.round(Tokens.DRAG_TOUCH_SLOP_DP * density()));
        if (dx * dx + dy * dy < slop * slop) {
            return false;
        }
        // 落在"真的还能滚"的列表上：手势归列表，不抢。
        if (overScrollableChild()) {
            return false;
        }
        sDragCandidate = false;
        // 起点用**最初的按下点**，不是越斜那一刻的点：否则手指已经走掉的那
        // 半个斜率会被吃掉，面板比手指慢一拍，手感立刻发黏。
        sDrag.down(sDownRawX, sDownRawY, Tokens.DRAG_TOUCH_SLOP_DP, density());
        onDragStarted();
        return true;
    }

    /** 拖动真正开始时的收尾：记数、停止正在跑的吸附/滑行。 */
    private static void onDragStarted() {
        sDragCount++;
        sBlankTap = false;
        clearListFade();
        // 正在用吸附动画回位时被抓住：立刻停下，从当前几何接着拖，
        // 否则动画会继续改 rect 与手动拖动打架。
        sMorph.finish();
    }


    private static float density() {
        if (sActivity == null) {
            return 2f;
        }
        float d = sActivity.getResources().getDisplayMetrics().density;
        return d > 0f ? d : 2f;
    }

    /**
     * 面板矩形：**唯一事实来源**是 {@link DragController} 内部那一份。
     *
     * <h2>为什么不再单独存一份 sPanelRect</h2>
     *
     * 曾经这里有两个拷贝：`sPanelRect`（给布局/命中用）和 `sDrag.rect()`
     * （给拖动用）。attach 时后者被播种成**整屏** `(0,0,screenW,screenH)`，
     * 之后再也没有谁把它同步回面板的真实位置。后果是 `DragController.down()`
     * 记下的 `origin` 恒为 `(0,0)`，于是拖动第一帧
     * `rect.x = origin.x + dx = 0 + dx` —— 面板在你手指按下的瞬间**跳到左上角**，
     * 之后才按手指位移"跟手"，但跟的是错的基准（偏移量恒等于面板原始位置）。
     *
     * 用户 2026-12-14 报的现象（"按下移动瞬间向左上角位移，之后可正常拖动"）
     * 就是这个偏差，不是吸附、不是 slop、也不是触摸坐标系。
     *
     * 两份状态描述同一件事，就一定会漂移。所以合并成一份：拖动的 rect 直接
     * 就是面板矩形，任何写入（render / morph / tick）都改这同一个对象。
     */
    // ── 6.5.14：面板左下角状态提示（代替系统 Toast）──────────────────
    private static android.widget.TextView sHintView;
    private static final Runnable sHintHide = new Runnable() {
        @Override public void run() {
            if (sHintView != null) sHintView.setVisibility(View.GONE);
        }
    };

    public static void hint(String text) {
        if (text == null || text.length() == 0) return;
        if (sRoot == null || sThemed == null) return;
        mainHandler().post(new Runnable() { @Override public void run() {
            try {
                if (sHintView == null) {
                    final android.widget.TextView tv = new android.widget.TextView(sThemed);
                    tv.setTextSize(11f);
                    tv.setTextColor(0xFFFFFFFF);
                    final int pad = Math.round(6 * density());
                    tv.setPadding(pad, Math.round(2 * density()), pad, Math.round(2 * density()));
                    final android.graphics.drawable.GradientDrawable gd =
                            new android.graphics.drawable.GradientDrawable();
                    gd.setColor(0xCC101418);
                    gd.setCornerRadius(6 * density());
                    tv.setBackground(gd);
                    tv.setSingleLine(true);
                    tv.setMaxWidth(Math.round(240 * density()));
                    tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    tv.setVisibility(View.GONE);
                    sRoot.addView(tv, new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT));
                    sHintView = tv;
                }
                sHintView.setText(text);
                final DragController.Rect r = panelRect();
                final FrameLayout.LayoutParams lp =
                        (FrameLayout.LayoutParams) sHintView.getLayoutParams();
                lp.leftMargin = r.x + Math.round(8 * density());
                lp.topMargin = Math.max(0, r.y + r.h - Math.round(24 * density()));
                sHintView.setLayoutParams(lp);
                sHintView.setVisibility(View.VISIBLE);
                mainHandler().removeCallbacks(sHintHide);
                mainHandler().postDelayed(sHintHide, 2200);
            } catch (Throwable ignored) {}
        }});
    }

    private static DragController.Rect panelRect() {
        return sDrag.rect();
    }

    private static boolean sPanelRectContains(int x, int y) {
        return x >= panelRect().x && x < panelRect().x + panelRect().w
                && y >= panelRect().y && y < panelRect().y + panelRect().h;
    }

    // ------------------------------------------------------------------
    // 工具
    // ------------------------------------------------------------------

    private static Handler mainHandler() {
        if (sMainHandler == null) {
            sMainHandler = new Handler(Looper.getMainLooper());
        }
        return sMainHandler;
    }

    /**
     * 判断 Activity 是否已经不能再用。
     *
     * <p>{@code isFinishing()} 是 API 1，可以直接调；{@code isDestroyed()} 是 API 17，
     * 而本工程的编译用 android.jar 只到 API 16，直接写会编译不过。所以对
     * {@code isDestroyed} 走反射，并缓存 Method 句柄：只在第一次查表，之后等价于直接调用。
     */
    private static boolean isDead(Activity activity) {
        if (activity == null) {
            return true;
        }
        if (activity.isFinishing()) {
            return true;
        }
        if (sIsDestroyed == null && !sIsDestroyedProbed) {
            sIsDestroyedProbed = true;
            try {
                sIsDestroyed = Activity.class.getMethod("isDestroyed");
            } catch (NoSuchMethodException e) {
                sIsDestroyed = null;
            }
        }
        if (sIsDestroyed == null) {
            return false;
        }
        try {
            Object result = sIsDestroyed.invoke(activity);
            return Boolean.TRUE.equals(result);
        } catch (Throwable t) {
            Native.log("UiShell.isDead: isDestroyed 调用失败: " + t);
            return false;
        }
    }

    private static java.lang.reflect.Method sIsDestroyed;
    private static boolean sIsDestroyedProbed;
}
