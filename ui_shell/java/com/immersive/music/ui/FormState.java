// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
package com.immersive.music.ui;

import android.content.Context;
import android.text.TextUtils;
import android.view.View;

/**
 * 三形态的**静态定义**：尺寸、命名、可拖性、内容构造。
 *
 * <h2>为什么形态定义放在 dex 侧而不是全部听 native 的</h2>
 *
 * native 的 `src/ui/form.*` 是**绘制与命中**的唯一事实来源（同一份 frame）。
 * 但 constructor 这一层不能由 native 决定：Material 组件必须在 Java 里 new。
 * 所以分工是：
 *
 * <ul>
 *   <li>native：几何（像素矩形）+ 布局树 + 判定（可拖/居中）+ 规格文本；
 *   <li>dex（本类）：**按程序集建真组件**，尺寸用同一套 dp 常量（{@link Tokens}）。
 * </ul>
 *
 * 两边常量在 `tools/test_shell.py` 里逐条比对：任何一边改了另一半没改，测试直接失败。
 *
 * <h2>为什么内容构造是"命令式代码"而不是又一层规格语言</h2>
 *
 * 三种形态的控件集合差异很大（大面板有标签页/开关/列表，单行条只有一行）。
 * 用代码写出来是 3 个短函数、每处都能打断点；用规格语言写则要先扩一个解析器，
 * 再调试"为什么这一行没生效"。规格语言真正有用的地方是**native → dex 传递
 * native 算出来的坐标**，那部分仍然由 {@link SpecModel} 承担。
 */
final class FormState {

    /** 三种形态。 */
    enum Form {
        Bar,
        Medium,
        Large,
        Circle,
        CircleNotify
    }

    private FormState() {}

    /** 小面板是否只画封面（极简 mini）。 */
    private static boolean sBarCoverOnly;

    static void setBarCoverOnly(boolean on) {
        sBarCoverOnly = on;
    }

    /** 上次 buildPanel 中降级的控件个数（诊断用）。 */
    private static int sLastDegraded;

    static int lastDegradedCount() {
        return sLastDegraded;
    }

    /** 规格/日志里的名字 → 形态。 */
    static Form formFromName(String name) {
        if (name == null) {
            return Form.Bar;
        }
        if (name.startsWith("circlenotify") || name.equals("小胶囊提示")) {
            return Form.CircleNotify;
        }
        if (name.startsWith("circle") || name.equals("小胶囊")) {
            return Form.Circle;
        }
        if (name.startsWith("large") || name.equals("大面板")) {
            return Form.Large;
        }
        if (name.startsWith("medium") || name.equals("中面板")) {
            return Form.Medium;
        }
        return Form.Bar;
    }

    /** 形态名（日志/诊断）。 */
    static String nameOf(Form form) {
        switch (form) {
            case Large:
                return "large";
            case Medium:
                return "medium";
            case Circle:
                return "circle";
            case CircleNotify:
                return "circlenotify";
            default:
                return "bar";
        }
    }

    /** 是否可拖：单行条与中面板可拖，大面板固定居中。 */
    static boolean isDraggable(Form form) {
        return form == Form.Bar || form == Form.Medium || form == Form.Circle
                || form == Form.CircleNotify;
    }

    /** 面板圆角：Pill 26dp，Deck/Station 20dp。 */
    static float radiusFor(Form form) {
        if (form == Form.Circle || form == Form.CircleNotify) {
            return circleDiameterDp() / 2f;
        }
        if (form == Form.Bar) {
            return sBarCoverOnly && !UiShell.smallCapsuleMode()
                    ? 12f : Math.max(8f, UiShell.barHeightDp() / 2f);
        }
        return Tokens.RADIUS_LARGE;
    }

    /** 小胶囊直径 = 小面板高度；改小面板高度时胶囊一起变。 */
    static float circleDiameterDp() {
        return Math.max(8f, UiShell.barHeightDp());
    }

    /** 高程（dp）：大面板浮得更高（它是模态级），小窗低一档。 */
    static float elevationFor(Form form) {
        return form == Form.Large ? 6f : 3f;
    }

    /**
     * 算某形态在允许范围内的目标矩形（px）。
     *
     * - 大面板：固定居中，**不**接受拖动后的位置；
     * - 单行条/中面板：优先沿用用户拖到的位置（`drag.rect()`），
     *   首次（`firstLayout`）则用形态的默认位置（顶部 18%）。
     */
    static DragController.Rect rectFor(Form form, DragController drag, boolean firstLayout) {
        final int screenW = screenW(drag);
        final int screenH = screenH(drag);
        final float d = densityOf(drag);
        if (form == Form.CircleNotify) {
            final int size = Math.max(1, Math.round(dp(d, circleDiameterDp())));
            final int ext = Math.max(1, Math.round(dp(d, UiShell.pillNotifyWidthDp())));
            final int w = size + ext;
            final int h = size;
            int x, y;
            if (!firstLayout) {
                x = drag.rect().x;
                y = drag.rect().y;
            } else {
                x = (screenW - w) / 2;
                y = (screenH - h) / 2;
            }
            x = Math.max(0, Math.min(Math.max(0, screenW - w), x));
            y = Math.max(0, Math.min(Math.max(0, screenH - h), y));
            return new DragController.Rect(x, y, w, h);
        }
        if (form == Form.Circle) {
            final int size = Math.max(1, Math.round(dp(d, circleDiameterDp())));
            int x, y;
            if (!firstLayout) {
                x = drag.rect().x;
                y = drag.rect().y;
            } else {
                // 胶囊和单行条共用位置；有保存位置时不要每次回正中央。
                final int bx = UiShell.barHomeX();
                final int by = UiShell.barHomeY();
                if (bx >= 0 && by >= 0) {
                    x = bx;
                    y = by;
                } else {
                    x = (screenW - size) / 2;
                    y = (screenH - size) / 2;
                }
            }
            x = Math.max(0, Math.min(Math.max(0, screenW - size), x));
            y = Math.max(0, Math.min(Math.max(0, screenH - size), y));
            return new DragController.Rect(x, y, size, size);
        }
        if (form == Form.Large) {
            // Station: min(90% 屏宽, 860dp) × min(95% 屏高, 380dp)，固定居中；
            // 高度预算优先给 3 行歌词 + 4 首列表可见。
            final int w = Math.min(Math.round(screenW * Tokens.LARGE_W_FRACTION),
                    Math.round(dp(d, 860f)));
            final int h = Math.min(Math.round(screenH * Tokens.LARGE_H_FRACTION),
                    Math.round(dp(d, 380f)));
            final int cx = (screenW - w) / 2;
            final int cy = (screenH - h) / 2;
            final int keep = Math.min(Math.round(dp(d, 56f)), Math.min(w, h));
            final int loX = -(w - keep);
            final int hiX = Math.max(loX, screenW - keep);
            final int hiY = Math.max(0, screenH - keep);
            int lx = Math.max(loX, Math.min(hiX, cx));
            int ly = Math.max(0, Math.min(hiY, cy));
            return new DragController.Rect(lx, ly, w, h);
        }
        final boolean miniCover = form == Form.Bar && sBarCoverOnly
                && !UiShell.smallCapsuleMode();
        final float wDp = form == Form.Bar
                ? (miniCover ? Tokens.MINI_COVER
                : (UiShell.pillNotifyBar() ? UiShell.pillNotifyWidthDp() : UiShell.barWidthDp()))
                : Tokens.MEDIUM_W;
        final float hDp = form == Form.Bar
                ? (miniCover ? Tokens.MINI_COVER : UiShell.barHeightDp()) : Tokens.MEDIUM_H;
        final float maxW = form == Form.Bar ? 0.68f : 0.78f;
        final int w = Math.min(Math.round(dp(d, wDp)), Math.round(screenW * maxW));
        final int h = Math.min(Math.round(dp(d, hDp)), Math.max(1, screenH));
        int x;
        int y;
        if (!firstLayout) {
            x = drag.rect().x;
            y = drag.rect().y;
        } else if (form == Form.Bar) {
            x = Math.round(dp(d, 16f));
            y = Math.round(dp(d, 14f));
        } else {
            x = (screenW - w) / 2;
            y = (screenH - h) / 2;
        }
        final int keep = Math.min(Math.round(dp(d, 56f)), Math.min(w, h));
        final int loX = -(w - keep);
        final int hiX = Math.max(loX, screenW - keep);
        final int hiY = Math.max(0, screenH - keep);
        x = Math.max(loX, Math.min(hiX, x));
        y = Math.max(0, Math.min(hiY, y));
        return new DragController.Rect(x, y, w, h);
    }

    private static int dp(float density, float value) {
        return Math.round(value * density);
    }

    private static float densityOf(DragController drag) {
        return drag.density() > 0f ? drag.density() : 2f;
    }

    private static int screenW(DragController drag) {
        return drag.screenWidth() > 0 ? drag.screenWidth() : 1080;
    }

    private static int screenH(DragController drag) {
        return drag.screenHeight() > 0 ? drag.screenHeight() : 2400;
    }

    // ------------------------------------------------------------------
    // 内容构造
    // ------------------------------------------------------------------

    /**
     * 按形态建面板内容。
     *
     * 每个控件都经 {@link ComponentFactory}（反射构造 + 失败降级），
     * 所以这里**不会**因为某个组件不存在而抛异常；最差情况是整块面板变成
     * 自绘的，并且顶部有一条可见的降级提示。
     */    /**
     * 按形态建面板：**结构**由本函数决定，**数据**由 {@link UiState} 决定。
     *
     * 返回 {@link PanelView}，里面登记了那几个"会被数据改"的控件角色。
     * 调用方拿到后可以反复 {@code bind}，而不必重建视图树（理由见 PanelView）。
     */
    static PanelView buildPanel(Context ctx, Form form, UiState state) {
        ComponentFactory.resetCounters();
        sLastDegraded = 0;

        // 旧 C++ 自绘排版的 Android View 重写（LegacyLayout）：先试它；
        // 出异常/不支持就退回下面那套朋友壳层的旧布局，保证永远有界面。
        try {
            final PanelView legacy = LegacyLayout.build(ctx, form, state);
            if (legacy != null) {
                return legacy;
            }
        } catch (Throwable t) {
            Native.log("LegacyLayout.build 失败，回退旧布局: " + t);
        }

        android.widget.FrameLayout shell = new android.widget.FrameLayout(ctx);
        final View card = ComponentFactory.card(ctx, radiusFor(form), elevationFor(form), 1);
        if (card.getParent() != null) {
            ((android.view.ViewGroup) card.getParent()).removeView(card);
        }
        shell.addView(card, new android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT));

        // card 必须是容器才能放内容：MaterialCardView 是 FrameLayout 子类，
        // 降级实现也是 FrameLayout。若两者都不是（理论上不会），包一层。
        final android.view.ViewGroup content;
        if (card instanceof android.view.ViewGroup) {
            content = (android.view.ViewGroup) card;
        } else {
            android.widget.FrameLayout wrapper = new android.widget.FrameLayout(ctx);
            wrapper.addView(card, new android.widget.FrameLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT));
            content = wrapper;
        }

        final android.widget.LinearLayout column = new android.widget.LinearLayout(ctx);
        column.setOrientation(android.widget.LinearLayout.VERTICAL);
        // 单行条高 56dp：上下各 16dp 的 padding 会把 40dp 的按钮挤出卡片（8+8 才够）。
        // 2026-12-13 实测「按钮圆角上下被裁」就是这条：16+40+16 = 72dp > 56dp，
        // 溢出的上下 8dp 被卡片可视区裁掉，圆角只剩左右两边的弧。
        final int padX = Tokens.dp(ctx, Tokens.SPACE_LG);
        // 中/大面板的纵向预算非常紧（2026-12-15 实测中面板溢出 8dp，按钮被裁）。
        // 12dp 而不是 16dp：Material 的紧凑面板（compact）标准内边距就是 12dp，
        // 省下的 8dp 直接变成内容高度。Bar 仍用 8dp（8+40+8=56dp 正好满高）。
        // 大面板用 8dp（不是 12dp）：屏幕只有 361dp 高，卡片纵向极紧，
        // 每 4dp 都直接换成列表可见行数（2026-12-15："列表区太小"）。
        final int padY = Tokens.dp(ctx,
                form == Form.Bar || form == Form.Large ? Tokens.SPACE_SM : Tokens.SPACE_MD);
        column.setPadding(padX, padY, padX, padY);
        // ⚠ 高度必须是 MATCH_PARENT，**不能**是 WRAP_CONTENT。
        //
        // 这是 2026-12-15「列表区只有 60dp（实测），我按预算估的是 172dp」的根因：
        // LinearLayout 用 WRAP_CONTENT 时会按内容累加自己的高度，此时 weight=1 的
        // 子项**没有任何"剩余空间"可分配**（剩余 = 容器高 - 其他子项，而容器高本身
        // 就是由内容算出来的）——于是列表只拿到它的最小高度 40dp。
        // 预算算得再准也没用，因为约束根本没传到 View 上。
        content.addView(column, new android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT));

        final PanelView out = new PanelView(shell);
        switch (form) {
            case Bar:
                buildBar(ctx, column, out, state);
                break;
            case Medium:
                buildMedium(ctx, column, out, state);
                break;
            case Large:
                buildLarge(ctx, column, out, state);
                break;
            default:
                buildBar(ctx, column, out, state);
                break;
        }

        // 回填降级警告条（此时计数器已准确）。
        final int fails = ComponentFactory.failureCount();
        sLastDegraded = fails;
        if (fails > 0 && ComponentFactory.bannerEnabled()) {
            column.addView(ComponentFactory.degradationBanner(ctx, ComponentFactory.describe()),
                    0, new android.widget.LinearLayout.LayoutParams(
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                            android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        return out;
    }

    // ------------------------------------------------------------------
    // 数据绑定（不重建视图树）
    // ------------------------------------------------------------------

    /**
     * 把 {@link UiState} 写进已建好的控件。**只写会变的东西**，不碰布局参数。
     *
     * 这是审计 M-7 的落点：native 状态变了不该触发 rebuildPanelContent，
     * 否则会丢按下态、丢列表滚动位置。
     *
     * 每个写入都用 `has()` 探一下角色是否存在——三种形态的控件集合不同
     * （单行条没有列表和开关），不存在就跳过，**不当作错误**。
     */
    static void bind(PanelView view, UiState state) {
        if (view == null || state == null) {
            return;
        }
        setText(view.find(PanelView.ROLE_TITLE), state.currentLabel());
        setText(view.find(PanelView.ROLE_SUBTITLE), state.secondaryLabel());
        setText(view.find(PanelView.ROLE_PLAY), state.playing ? "⏸" : "▶");
        // LegacyLayout 的播放键是自绘 IconView（不是 TextView，setText 无效）：
        // 按 playing 切 三角形 / 双竖条。
        final View playIcon = view.find(PanelView.ROLE_PLAY);
        if (playIcon instanceof LegacyLayout.IconView) {
            ((LegacyLayout.IconView) playIcon).setKind(state.playing
                    ? LegacyLayout.IconView.PAUSE : LegacyLayout.IconView.PLAY);
        }
        setProgress(view.find(PanelView.ROLE_PROGRESS), state.displayPercent());
        setChecked(view.find(PanelView.ROLE_LOOP), state.loop);
        setText(view.find(PanelView.ROLE_PLAY_MODE), state.playModeLabel());
        // 顶栏：结果数 + 状态胶囊（LeviTunes 的 "20 results" / "Idle"）
        setText(view.find(PanelView.ROLE_RESULT_COUNT),
                state.hasQueue() ? (state.queue.length + " 首") : "0 首");
        setText(view.find(PanelView.ROLE_STATUS), state.statusLabel());
        setText(view.find(PanelView.ROLE_SORT), state.sortLabel());
        setText(view.find(PanelView.ROLE_VOLUME), state.volume + "%");
        final View volBarView = view.find(PanelView.ROLE_VOLUME);
        if (volBarView instanceof LegacyLayout.VolumeBar) {
            ((LegacyLayout.VolumeBar) volBarView).setPercent(state.volume);
        }
        // 歌源按钮直接显示当前源短名（切源后立刻能看到变了）。
        setText(view.find(PanelView.ROLE_SOURCE), state.sourceLabel());
        setText(view.find(PanelView.ROLE_LOGIN), state.loginLabel());
        final View coverView = view.find(PanelView.ROLE_COVER);
        if (coverView instanceof ComponentFactory.CoverView) {
            ((ComponentFactory.CoverView) coverView).setCoverPath(state.coverPath);
        }
        if (coverView instanceof ComponentFactory.CirclePillView) {
            final ComponentFactory.CirclePillView pill =
                    (ComponentFactory.CirclePillView) coverView;
            pill.setCoverPath(state.coverPath);
            pill.setLabel(state.currentLabel());
            pill.setPlaying(state.playing);
            pill.setPercent(state.displayPercent());
        }
        // 收藏心形：已收藏点亮为强调色，未收藏保持暖色轮廓。
        final View favMark = view.find(PanelView.ROLE_FAV);
        if (favMark instanceof LegacyLayout.IconView) {
            ((LegacyLayout.IconView) favMark).setInk(LegacyLayout.C_ACCENT);
            ((LegacyLayout.IconView) favMark).setHeartSolid(state.favorited);
        }
        // 扫码登录：二维码点阵 + 状态文本
        final View qrView = view.find(PanelView.ROLE_QR);
        if (qrView instanceof ComponentFactory.QrView) {
            ((ComponentFactory.QrView) qrView).setCells(state.qrCells, state.qrModules);
        }
        setText(view.find(PanelView.ROLE_QR_STATUS), state.qrStatus);

        // 歌词页（只有展开时这些角色才存在；find 返回 null 时 setText 会跳过）。
        bindLyricPage(view, state);

        // 封面首字跟着曲名走：切歌后封面上的字必须同时变，
        // 否则"封面还显示上一首"比没有封面更误导。
        final View cover = view.find(PanelView.ROLE_COVER);
        if (cover instanceof ComponentFactory.CoverView) {
            ((ComponentFactory.CoverView) cover).setLabel(state.currentLabel());
            ((ComponentFactory.CoverView) cover).setPlaying(state.playing);
        }

        // 时间：两侧分开填（`1:23` … `3:42`）。
        final int dur = state.durationSeconds;
        final int pos = state.scrubPercent >= 0 && dur > 0
                ? Math.round(dur * (state.scrubPercent / 100f))
                : state.positionSeconds;
        setText(view.find(PanelView.ROLE_ELAPSED), UiState.formatTime(pos));
        setText(view.find(PanelView.ROLE_DURATION), UiState.formatTime(dur));
        setText(view.find(PanelView.ROLE_SRC_TAG), state.trackSource);

        // 进度条可拖：把用户的拖动转成状态变更 + 上报 native。
        final View progressView = view.find(PanelView.ROLE_PROGRESS);
        if (progressView instanceof ComponentFactory.CanvasProgress) {
            if (state.form == Form.Bar) {
                // 单行条只显示进度，不能拖（早先定过的规矩；之前这里统一挂了
                // seek 监听，结果小面板也能拖动进度条）。
                ((ComponentFactory.CanvasProgress) progressView).setSeekListener(null);
            } else {
                ((ComponentFactory.CanvasProgress) progressView)
                        .setSeekListener(new ComponentFactory.CanvasProgress.SeekListener() {
                            @Override
                            public void onSeek(int percent, boolean committed) {
                                UiShell.onSeek(percent, committed);
                            }
                        });
            }
        }

        final View listView = view.find(PanelView.ROLE_LIST);
        final ComponentFactory.CanvasList list = findCanvasList(listView);
        if (list != null) {
            list.setLoading(state.listLoading);
            // 列表四种视图：搜索分类列表 / 歌单列表 / 曲目列表（可能带上下返回行）/ 普通列表。
            final boolean plMode = state.showingPlaylists();
            final boolean inPl = state.favInPlaylist;
            final int svKind = state.searchSubKind;
            final boolean subList = svKind == 1 || svKind == 2;
            final boolean withBack = inPl || svKind == 3 || svKind == 4;
            final String[] q = state.visibleQueue();
            final int qLen = q.length;
            final String[] baseSrc = state.rowSources == null ? new String[0] : state.rowSources;
            final String[] baseStatus = state.rowStatuses == null ? new String[0] : state.rowStatuses;
            final String[] subNames = state.searchSubNames == null
                    ? new String[0] : state.searchSubNames;
            if (subList) {
                // 搜索「专辑 / 歌手」名单层：上下各一行返回
                final String[] shown = new String[subNames.length + 2];
                shown[0] = Lang.t("← 返回");
                System.arraycopy(subNames, 0, shown, 1, subNames.length);
                shown[shown.length - 1] = Lang.t("← 返回");
                list.setItems(shown);
                list.setItemSources(new String[0]);
                list.setItemStatuses(new String[0]);
                list.setSelected(-1);
            } else if (plMode) {
                list.setItems(state.playlists);
                list.setItemSources(new String[0]);
                list.setItemStatuses(new String[0]);
                list.setSelected(-1);
            } else if (withBack) {
                // 歌单内曲目层 / 专辑·歌手曲目层：上下各一行返回
                final String[] shown = new String[qLen + 2];
                shown[0] = Lang.t("← 返回");
                System.arraycopy(q, 0, shown, 1, qLen);
                shown[shown.length - 1] = Lang.t("← 返回");
                list.setItems(shown);
                final String[] backSrc = new String[shown.length];
                final String[] backStatus = new String[shown.length];
                for (int si = 0; si < qLen && si < baseSrc.length; ++si) {
                    backSrc[si + 1] = baseSrc[si] == null ? "" : baseSrc[si];
                    backStatus[si + 1] = si < baseStatus.length && baseStatus[si] != null
                            ? baseStatus[si] : "";
                }
                list.setItemSources(backSrc);
                list.setItemStatuses(backStatus);
                // 6.5.18：带返回行的列表也要高亮正在播放那一行（+1 是顶部返回行）。
                list.setSelected(state.queueView
                        ? (state.hasIndex() ? state.queueIndex + 1 : -1)
                        : (state.rowPlaying >= 0 ? state.rowPlaying + 1 : -1));
            } else {
                list.setItems(q);
                final String[] srcRows = new String[qLen];
                final String[] statusRows = new String[qLen];
                for (int si = 0; si < qLen; ++si) {
                    srcRows[si] = si < baseSrc.length && baseSrc[si] != null ? baseSrc[si] : "";
                    statusRows[si] = si < baseStatus.length && baseStatus[si] != null
                            ? baseStatus[si] : "";
                }
                list.setItemSources(srcRows);
                list.setItemStatuses(statusRows);
                // 6.5.18：队列视图按 queueIndex 高亮；浏览列表改按「曲目身份」
                // （后端用 locator 精确比对算好的 rowPlaying）高亮，不再一律不亮。
                list.setSelected(state.queueView
                        ? (state.hasIndex() ? state.queueIndex : -1)
                        : state.rowPlaying);
            }
            // 6.7.36：手柄用上下键选了哪一行，就把那一行高亮出来
            if (state.gamepadActive) {
                try { list.setSelected(state.gamepadSelection); } catch (Throwable ignored) {}
            }
            final int totalRows = subList ? subNames.length + 2
                    : (plMode ? (state.playlists == null ? 0 : state.playlists.length)
                    : qLen + (withBack ? 2 : 0));
            final boolean[] favFlags = new boolean[totalRows];
            if (!subList && !plMode) {
                final String rf = state.rowFavs == null ? "" : state.rowFavs;
                final int off = withBack ? 1 : 0;
                for (int fi = 0; fi < qLen && fi < rf.length(); ++fi) {
                    favFlags[off + fi] = rf.charAt(fi) == '1';
                }
            }
            list.setFavStates(favFlags);
            list.setOnRowTapListener(new ComponentFactory.CanvasList.RowTapListener() {
                @Override
                public void onRowTap(int index) {
                    if (subList) {
                        if (index == 0 || index == subNames.length + 1) {
                            UiShell.backSearchSub();
                            return;
                        }
                        UiShell.searchSubItemOpen(index - 1);
                        return;
                    }
                    if (withBack) {
                        if (index == 0 || index == qLen + 1) {
                            if (inPl) {
                                UiShell.backFromPlaylist();
                            } else {
                                UiShell.backSearchSub();
                            }
                            return;
                        }
                        UiShell.selectQueueRow(index - 1);
                        return;
                    }
                    UiShell.selectQueueRow(index);
                }
            });
            if (plMode || subList || state.recMoreOn) {
                list.setOnRowFavListener(null);
            } else {
                list.setOnRowFavListener(new ComponentFactory.CanvasList.RowFavListener() {
                    @Override
                    public void onRowFav(int index) {
                        if (withBack) {
                            if (index == 0 || index == qLen + 1) {
                                return;
                            }
                            UiShell.addRowToFav(index - 1);
                            return;
                        }
                        UiShell.addRowToFav(index);
                    }
                });
            }
            if (plMode || subList || state.recMoreOn) {
                list.setOnRowNextListener(null);
            } else {
                list.setOnRowNextListener(new ComponentFactory.CanvasList.RowNextListener() {
                    @Override
                    public void onRowAddNext(int index) {
                        if (withBack) {
                            if (index == 0 || index == qLen + 1) {
                                return;
                            }
                            UiShell.addRowToNext(index - 1);
                            return;
                        }
                        UiShell.addRowToNext(index);
                    }
                });
            }
        }
    }

    /**
     * 歌词页的数据绑定：当前行 + 上下各一行预览。
     *
     * 为什么把「当前行」也放在 bind 里（而不是只靠 updateProgress 增量刷新）：
     * 切歌 / 重建界面时进度还没来，此时也必须显示正确的行（否则会停在
     * 上一首的歌词上）。所以两条路径都要能算出当前行——用同一个
     * `UiState.activeLyricAt` 保证不会不一致。
     */
    private static void bindLyricPage(PanelView view, UiState state) {
        final View body = view.find(PanelView.ROLE_LYRIC_BODY);
        if (body == null) {
            return; // 当前没展开歌词页
        }
        if (body instanceof ComponentFactory.LyricView) {
            // 自绘歌词视图直接从 UiState 读数据，只需要通知它刷新。
            ((ComponentFactory.LyricView) body).onStateChanged();
            return;
        }
        if (!state.hasLyrics()) {
            setText(body, "暂无歌词");
            setText(view.find(PanelView.ROLE_LYRIC_PREV), "");
            setText(view.find(PanelView.ROLE_LYRIC_NEXT), "");
            return;
        }
        final int idx = state.activeLyricAt(
                (long) state.positionSeconds * 1000L);
        if (idx < 0) {
            // 还没到第一句：显示第一行做预览，避免一片空白。
            setText(body, state.lyricTexts[0]);
            setText(view.find(PanelView.ROLE_LYRIC_PREV), "");
            setText(view.find(PanelView.ROLE_LYRIC_NEXT),
                    state.lyricTexts.length > 1 ? state.lyricTexts[1] : "");
            return;
        }
        setText(body, state.lyricTexts[idx]);
        setText(view.find(PanelView.ROLE_LYRIC_PREV),
                idx > 0 ? state.lyricTexts[idx - 1] : "");
        setText(view.find(PanelView.ROLE_LYRIC_NEXT),
                idx + 1 < state.lyricTexts.length ? state.lyricTexts[idx + 1] : "");
    }

    /**
     * 找出列表里真正的自绘控件。
     *
     * 因为列表现在被 {@link android.widget.ScrollView} 包着（滚动交给系统），
     * 登记的角色指向外层 ScrollView，而 `setItems` / `setSelected` 在内层。
     * 这样写让 bind 不必关心外层是不是滚动容器——将来换成别的容器也不用改这里。
     */
    private static ComponentFactory.CanvasList findCanvasList(View v) {
        if (v instanceof ComponentFactory.CanvasList) {
            return (ComponentFactory.CanvasList) v;
        }
        if (v instanceof android.view.ViewGroup) {
            final android.view.ViewGroup group = (android.view.ViewGroup) v;
            for (int i = 0; i < group.getChildCount(); i++) {
                final ComponentFactory.CanvasList found = findCanvasList(group.getChildAt(i));
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** 文本回填；控件不是 TextView（或不存在）时静默跳过。 */
    private static void setText(View v, String text) {
        if (v instanceof android.widget.TextView) {
            ((android.widget.TextView) v).setText(Lang.t(text == null ? "" : text));
        }
    }

    /** 进度回填。真实组件与降级实现是两套 API，所以两条都试。 */
    private static void setProgress(View v, int percent) {
        if (v == null) {
            return;
        }
        if (v instanceof ComponentFactory.CanvasProgress) {
            ((ComponentFactory.CanvasProgress) v).setProgressCompat(percent);
            return;
        }
        try {
            // LinearProgressIndicator 有两个方法名，按可行性依次试：
            // setProgressCompat 是 M3 推荐入口（1.13.0 存在），setProgress 是旧名。
            ComponentFactory.invoke(v, "setProgressCompat",
                    new Class<?>[] {int.class, boolean.class},
                    Integer.valueOf(percent), Boolean.FALSE);
        } catch (Throwable first) {
            try {
                ComponentFactory.invoke(v, "setProgress",
                        new Class<?>[] {int.class}, Integer.valueOf(percent));
            } catch (Throwable second) {
                // 两个都失败：进度条不动。不抛——一条进度比整个面板消失好得多。
                Native.log("FormState.bind: 进度回填失败 " + second);
            }
        }
    }

    /** 开关回填（走反射，理由同 ComponentFactory 的构造约束）。 */
    private static void setChecked(View v, boolean checked) {
        if (v == null) {
            return;
        }
        try {
            ComponentFactory.invoke(v, "setChecked",
                    new Class<?>[] {boolean.class}, Boolean.valueOf(checked));
        } catch (Throwable t) {
            Native.log("FormState.bind: 开关回填失败 " + t);
        }
    }

    // ------------------------------------------------------------------
    // 三形态的结构
    // ------------------------------------------------------------------

    // ------------------------------------------------------------------
    // 三形态的结构（按主流音乐软件的信息架构重排）
    //
    // 设计依据：Spotify / Apple Music / 网易云 / QQ 音乐 的播放条与播放页
    // 都收敛到同一个骨架，原因不是互相抄，而是**信息优先级**只有一种排法：
    //
    //   封面（是不是切歌了） > 曲名（在放什么） > 传输控制（我要做什么）
    //   > 进度与时间（放到哪了、还要多久） > 次要内容（队列/设置）
    //
    // 所以三个形态是同一骨架的**三种展开程度**，而不是三套不同的界面：
    //   Bar    = 封面 + 曲名（单行） + 播放/下一首 + 细进度
    //   Medium = 封面 + 曲名/艺术家 + 可拖进度与时间 + 三个传输控制
    //   Large  = 上述 + 队列（可滚）+ 循环开关
    //
    // 一条硬约束：**封面永远在最左**。主流软件没有一处把封面放在别处，
    // 因为用户的扫视起点固定在左侧（LTR）或右侧（RTL），封面是那一眼的落点。
    // ------------------------------------------------------------------

    /** 封面尺寸（dp）：单行条受 56dp 行高限制，中/大面板可以放大。 */
    private static final float COVER_BAR_DP = 40f;
    /**
     * 中/大面板的封面尺寸。
     *
     * 48dp 而不是 56dp：2026-12-15 实测中面板内容需要 168dp，而可用只有 160dp
     * （192 − 上下 padding），按钮底部被裁 8dp。封面是**最不介意变小**的元素
     * （它是图片，等比缩放无损失），所以先从这里省。
     */
    private static final float COVER_PANEL_DP = 48f;

    /**
     * 单行条：封面 / 曲名 / 播放 / 下一首，外加一条细进度。
     *
     * <h2>为什么单行条也要封面</h2>
     *
     * 单行条存在的主要理由是"不挡游戏画面"，但它同时是**常驻**的，
     * 用户最常问的问题是"现在放的是哪首"。一行文字要读，一块封面只需一眼。
     * 40dp 的封面正好塞进 56dp 行高（上下各 8dp 余量），不破坏布局。
     *
     * <h2>为什么进度条在这里不可拖</h2>
     *
     * 56dp 高的条里，进度条只有 4dp 厚，可拖区域远小于 48dp 的触控下限——
     * 手指根本点不准。硬做成可拖会变成"想拖进度结果拖了窗子"。
     * 所以单行条只**显示**进度；要拖就展开（Medium 起可拖）。
     * 这是"能力随形态递增"的一致规则，不是偷懒。
     */
    private static void buildBar(Context ctx, android.widget.LinearLayout column,
                                 PanelView out, UiState state) {
        column.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        column.setGravity(android.view.Gravity.CENTER_VERTICAL);

        // 封面（点它 = 展开，这是最自然的"打开详情"入口）
        final View cover = ComponentFactory.cover(ctx, COVER_BAR_DP);
        cover.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View ignored) {
                UiShell.requestForm(FormState.Form.Medium);
            }
        });
        android.widget.LinearLayout.LayoutParams clp =
                new android.widget.LinearLayout.LayoutParams(
                        Tokens.dp(ctx, COVER_BAR_DP), Tokens.dp(ctx, COVER_BAR_DP));
        clp.rightMargin = Tokens.dp(ctx, Tokens.SPACE_SM);
        column.addView(cover, clp);
        out.register(PanelView.ROLE_COVER, cover);

        // 中间：曲名（上）+ 进度（下）竖直排列，吃全部剩余宽度。
        final android.widget.LinearLayout mid = new android.widget.LinearLayout(ctx);
        mid.setOrientation(android.widget.LinearLayout.VERTICAL);
        mid.setGravity(android.view.Gravity.CENTER_VERTICAL);
        column.addView(mid, weight(1f, ctx));

        final View title = ComponentFactory.label(ctx, "", Tokens.TEXT_BODY, true);
        // 长歌名必须截断成单行，否则会把按钮挤出卡片（2026-12-13 那次裁切的同类错误）。
        if (title instanceof android.widget.TextView) {
            final android.widget.TextView tv = (android.widget.TextView) title;
            tv.setSingleLine(true);
            tv.setEllipsize(TextUtils.TruncateAt.END);
        }
        title.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View ignored) {
                UiShell.requestForm(FormState.Form.Medium);
            }
        });
        mid.addView(title, new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        out.register(PanelView.ROLE_TITLE, title);

        final View progress = ComponentFactory.progress(ctx, false, 0);
        android.widget.LinearLayout.LayoutParams plp =
                new android.widget.LinearLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        Tokens.dp(ctx, Tokens.PROGRESS_HEIGHT));
        plp.topMargin = Tokens.dp(ctx, Tokens.SPACE_XS);
        mid.addView(progress, plp);
        out.register(PanelView.ROLE_PROGRESS, progress);

        // Bar 里的按钮用 fixedCircle 显式给了 40dp 高（与 56dp 行高留 8dp 余量），
        // 所以这里用普通 button 即可，不需要 rowButton 的 minHeight 收窄。
        final View play = ComponentFactory.button(ctx, "▶", "play", "filled");
        column.addView(play, fixedCircle(ctx, 40f));
        out.register(PanelView.ROLE_PLAY, play);

        final View next = ComponentFactory.button(ctx, "⏭", "next", "text");
        column.addView(next, fixedCircle(ctx, 40f));
        out.register(PanelView.ROLE_NEXT, next);
    }

    /**
     * 中面板：封面 / 曲名+艺术家 / 可拖进度与时间 / 三按钮。
     *
     * 这是**日常停留最多**的形态，所以进度条从这里开始可拖。
     */
    private static void buildMedium(Context ctx, android.widget.LinearLayout column,
                                    PanelView out, UiState state) {
        // ---- 第一行：封面 + 文本 ----
        final android.widget.LinearLayout head = new android.widget.LinearLayout(ctx);
        head.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        head.setGravity(android.view.Gravity.CENTER_VERTICAL);

        final View cover = ComponentFactory.cover(ctx, COVER_PANEL_DP);
        final android.widget.LinearLayout.LayoutParams clp =
                new android.widget.LinearLayout.LayoutParams(
                        Tokens.dp(ctx, COVER_PANEL_DP), Tokens.dp(ctx, COVER_PANEL_DP));
        clp.rightMargin = Tokens.dp(ctx, Tokens.SPACE_MD);
        head.addView(cover, clp);
        out.register(PanelView.ROLE_COVER, cover);

        final android.widget.LinearLayout textCol = new android.widget.LinearLayout(ctx);
        textCol.setOrientation(android.widget.LinearLayout.VERTICAL);
        textCol.setGravity(android.view.Gravity.CENTER_VERTICAL);
        head.addView(textCol, weight(1f, ctx));

        final View title = ComponentFactory.label(ctx, "", Tokens.TEXT_TITLE, true);
        ellipsizeSingleLine(title);
        title.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View ignored) {
                UiShell.requestForm(FormState.Form.Large);
            }
        });
        textCol.addView(title, new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        out.register(PanelView.ROLE_TITLE, title);

        final View subtitle = ComponentFactory.mutedLabel(ctx, "", Tokens.TEXT_LABEL);
        ellipsizeSingleLine(subtitle);
        textCol.addView(subtitle, new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        out.register(PanelView.ROLE_SUBTITLE, subtitle);

        // 收起：固定在头部右侧，不占额外行（大面板那条教训）。
        final View collapse = ComponentFactory.button(ctx, "收起", "form.collapse", "text");
        final android.widget.LinearLayout.LayoutParams colp =
                new android.widget.LinearLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                        Tokens.dp(ctx, Tokens.BUTTON_HEIGHT));
        head.addView(collapse, colp);
        out.register(PanelView.ROLE_CLOSE, collapse);

        column.addView(head, wrapNoTop(ctx));

        // ---- 第二行：可拖进度 + 时间 ----
        addSeekRow(ctx, column, out, state);

        // ---- 第三行：三个传输控制 ----
        final android.widget.LinearLayout row = new android.widget.LinearLayout(ctx);
        row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        android.widget.LinearLayout.LayoutParams rlp =
                new android.widget.LinearLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        Tokens.dp(ctx, Tokens.SEEK_ROW_HEIGHT_Dp));
        rlp.topMargin = Tokens.dp(ctx, Tokens.SPACE_SM);
        column.addView(row, rlp);
        addTransportRow(ctx, row, out, true);
    }

    /**
     * 传输行：模式 / 上一首 / 播放 / 下一首 / 音量。
     *
     * 这五个控件对应上游 Expanded 的**全部一级播放操作**
     * （见 docs/UPSTREAM-FEATURES.md §3）。为什么把模式和音量也放这一行：
     * 它们都是"随时要按"的操作，藏进设置页会让高频动作变成三级菜单。
     */
    private static void addTransportRow(Context ctx, android.widget.LinearLayout row,
                                        PanelView out, boolean withPrev) {
        // 播放模式：一个按钮轮流切三种态（上游也是点一下切一个）。
        final View mode = ComponentFactory.rowButton(ctx, "顺序", "playmode", "text");
        row.addView(mode, fixed(ctx, 56f));
        out.register(PanelView.ROLE_PLAY_MODE, mode);

        if (withPrev) {
            final View prev = ComponentFactory.rowButton(ctx, "上一首", "prev", "outlined");
            row.addView(prev, weight(1f, ctx));
            out.register(PanelView.ROLE_PREV, prev);
        }
        final View play = ComponentFactory.rowButton(ctx, "▶", "play", "filled");
        row.addView(play, weight(1f, ctx));
        out.register(PanelView.ROLE_PLAY, play);

        final View next = ComponentFactory.rowButton(ctx, "下一首", "next", "outlined");
        row.addView(next, weight(1f, ctx));
        out.register(PanelView.ROLE_NEXT, next);

        // 音量：一个按钮显示当前值，点一下 +10（长按归零留给以后）。
        // 为什么不用滑条：横屏里滑条要 120dp 宽才够准，会把传输行挤爆；
        // 而上游本身也是「音量按钮 + 独立滑条」两件套，这里先给按钮。
        final View vol = ComponentFactory.rowButton(ctx, "80%", "volume", "text");
        row.addView(vol, fixed(ctx, 56f));
        out.register(PanelView.ROLE_VOLUME, vol);
    }

    /**
     * 大面板：**按 LeviTunes 的紧凑卡片布局**（用户提供的截图为准）。
     *
     * <h2>截图读出的分段</h2>
     *
     * @verbatim
     *   ┌──────────────────────────────────────────┐
     *   │ [绿图标] LeviTunes        [ Idle ]       │  顶栏 40dp
     *   │ 20 results                               │
     *   ├──────────────────────────────────────────┤
     *   │ (🔍) 输入框        [YT Songs▾] [Search]  │  搜索行 44dp
     *   ├──────────────────────────────────────────┤
     *   │ [封面] 标题                 ⋮            │
     *   │        艺术家 · 时长                     │  列表 3 行
     *   │ ...                                      │
     *   ├──────────────────────────────────────────┤
     *   │ [封] Choose a song          LYRICS       │  播放器条 56dp
     *   │      LeviTunes                           │
     *   │      ⏮  ▶(大圆)  ⏭  ≡                    │
     *   ├──────────────────────────────────────────┤
     *   │ 0:00 ───●──────── 0:00  🔊 ────          │  进度行 28dp
     *   └──────────────────────────────────────────┘
     * @endverbatim
     *
     * <h2>与旧布局的关键差异</h2>
     *
     * 1. **顶栏是"品牌 + 结果数 + 状态胶囊"**，不是"曲名 + 收起按钮"。
     *    曲名挪到播放器条（用户真正关心的是"在放什么"，那在底部）。
     * 2. **有搜索行**。原来没有——而这是 LeviTunes 的一级入口。
     * 3. **列表在中间、播放器在底部**（主流音乐软件的固定结构：
     *    内容是"可翻的"，控制是"常驻的"）。
     * 4. 进度条与音量在**同一行**（屏幕只有 361dp 高，必须合行）。
     */
    private static void buildLarge(Context ctx, android.widget.LinearLayout column,
                                   PanelView out, UiState state) {
        // ================= 顶栏：品牌 + 结果数 | 状态胶囊 =================
        final android.widget.LinearLayout top = new android.widget.LinearLayout(ctx);
        top.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        top.setGravity(android.view.Gravity.CENTER_VERTICAL);

        final android.widget.LinearLayout brand = new android.widget.LinearLayout(ctx);
        brand.setOrientation(android.widget.LinearLayout.VERTICAL);
        top.addView(brand, weight(1f, ctx));

        final View brandTitle = ComponentFactory.label(ctx, "沉浸播放", Tokens.TEXT_BODY, true);
        brand.addView(brandTitle, new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        out.register(PanelView.ROLE_BRAND, brandTitle);

        // 结果数/状态副行（截图里的 "20 results"）
        final View resultCount = ComponentFactory.mutedLabel(ctx, "0 首", Tokens.TEXT_LABEL);
        brand.addView(resultCount, new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        out.register(PanelView.ROLE_RESULT_COUNT, resultCount);

        // 右上状态胶囊（截图里的 "Idle"）
        final View statusChip = ComponentFactory.chip(ctx, "待机", "noop");
        top.addView(statusChip, new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        out.register(PanelView.ROLE_STATUS, statusChip);
        final View mineChip = ComponentFactory.chip(ctx, "我的", "mine.toggle");
        top.addView(mineChip, new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        final View alphaChip = ComponentFactory.chip(ctx, "透", "alpha.cycle");
        top.addView(alphaChip, new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        final View sourceChip = ComponentFactory.chip(ctx, "歌源", "source.next");
        top.addView(sourceChip, new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        column.addView(top, wrapNoTop(ctx));

        // ================= 搜索行：输入框 + 排序 + 搜索 =================
        final android.widget.LinearLayout searchRow = new android.widget.LinearLayout(ctx);
        searchRow.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        searchRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        android.widget.LinearLayout.LayoutParams srp =
                new android.widget.LinearLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        Tokens.dp(ctx, Tokens.SEEK_ROW_HEIGHT_Dp));
        srp.topMargin = Tokens.dp(ctx, Tokens.SPACE_SM);
        column.addView(searchRow, srp);

        // 搜索框：用 EditText 才能真的输入；主题色走 attr 保证深浅一致。
        final android.widget.EditText searchBox = new android.widget.EditText(ctx);
        searchBox.setSingleLine(true);
        searchBox.setHint(Lang.t("搜索歌曲"));
        searchBox.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,
                Tokens.sp(ctx, Tokens.TEXT_LABEL));
        searchBox.setBackground(null);
        searchBox.setTextColor(AttrTable.resolveColor(ctx, Tokens.ATTR_ON_SURFACE,
                Tokens.FALLBACK_ON_SURFACE));
        searchBox.setHintTextColor(AttrTable.resolveColor(ctx, Tokens.ATTR_ON_SURFACE_VARIANT,
                Tokens.FALLBACK_ON_SURFACE_VARIANT));
        searchRow.addView(searchBox, weight(1f, ctx));
        out.register(PanelView.ROLE_SEARCH, searchBox);

        // 排序 chip（截图里的 "YT Songs" 下拉位置）
        final View sortChip = ComponentFactory.chip(ctx, "标题", "sort");
        searchRow.addView(sortChip, new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        out.register(PanelView.ROLE_SORT, sortChip);

        final View searchBtn = ComponentFactory.rowButton(ctx, "搜索", "search", "filled");
        searchRow.addView(searchBtn, fixed(ctx, 56f));
        out.register(PanelView.ROLE_SEARCH_BTN, searchBtn);

        // ================= 中间区：歌词页 或 列表（二选一，吃剩余空间）=================
        //
        // 为什么是"换整块"而不是"加一页签"：屏幕只有 361dp 高，放不下
        // 标签页 + 歌词 + 列表三套。主流音乐软件也是这个取舍——点「词」
        // 就把列表换成歌词，再点回列表。
        if (state.lyricPageOpen) {
            buildLyricPage(ctx, column, out, state);
        } else if (state.minePageOpen) {
            buildMinePage(ctx, column, out, state);
        } else {
        final View list = ComponentFactory.list(ctx);
        final int listMin = Tokens.dp(ctx, Tokens.LIST_ROW_HEIGHT);
        android.widget.LinearLayout.LayoutParams llp =
                new android.widget.LinearLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT, listMin, 1f);
        llp.topMargin = Tokens.dp(ctx, Tokens.SPACE_SM);
        column.addView(list, llp);
        out.register(PanelView.ROLE_LIST, list);
        }

        // ================= 播放器条：封面 + 曲名 | 传输控制 =================
        final android.widget.LinearLayout player = new android.widget.LinearLayout(ctx);
        player.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        player.setGravity(android.view.Gravity.CENTER_VERTICAL);
        android.widget.LinearLayout.LayoutParams plp =
                new android.widget.LinearLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        Tokens.dp(ctx, Tokens.COVER_BAR_DP));
        plp.topMargin = Tokens.dp(ctx, Tokens.SPACE_SM);
        column.addView(player, plp);

        final View cover = ComponentFactory.cover(ctx, COVER_BAR_DP);
        final android.widget.LinearLayout.LayoutParams clp =
                new android.widget.LinearLayout.LayoutParams(
                        Tokens.dp(ctx, COVER_BAR_DP), Tokens.dp(ctx, COVER_BAR_DP));
        clp.rightMargin = Tokens.dp(ctx, Tokens.SPACE_SM);
        player.addView(cover, clp);
        out.register(PanelView.ROLE_COVER, cover);

        final android.widget.LinearLayout nowPlaying = new android.widget.LinearLayout(ctx);
        nowPlaying.setOrientation(android.widget.LinearLayout.VERTICAL);
        nowPlaying.setGravity(android.view.Gravity.CENTER_VERTICAL);
        player.addView(nowPlaying, weight(1f, ctx));

        final View title = ComponentFactory.label(ctx, "未在播放", Tokens.TEXT_BODY, true);
        ellipsizeSingleLine(title);
        nowPlaying.addView(title, new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        out.register(PanelView.ROLE_TITLE, title);

        final View subtitle = ComponentFactory.mutedLabel(ctx, "选择一首歌", Tokens.TEXT_LABEL);
        ellipsizeSingleLine(subtitle);
        nowPlaying.addView(subtitle, new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        out.register(PanelView.ROLE_SUBTITLE, subtitle);

        // 传输控制：上一首 / 播放 / 下一首（截图里是三个紧凑图标）
        final View prev = ComponentFactory.rowButton(ctx, "◀", "prev", "text");
        player.addView(prev, fixed(ctx, 40f, Tokens.COVER_BAR_DP));
        out.register(PanelView.ROLE_PREV, prev);

        final View play = ComponentFactory.rowButton(ctx, "▶", "play", "filled");
        player.addView(play, fixedCircle(ctx, 40f));
        out.register(PanelView.ROLE_PLAY, play);

        final View next = ComponentFactory.rowButton(ctx, "▶▶", "next", "text");
        player.addView(next, fixed(ctx, 40f, Tokens.COVER_BAR_DP));
        out.register(PanelView.ROLE_NEXT, next);

        // 「词」按钮：展开/收起歌词页。放在传输控制最右（主流软件的位置）。
        final View lyricBtn = ComponentFactory.rowButton(ctx, "词", "lyric", "text",
                Tokens.TEXT_LABEL);
        player.addView(lyricBtn, fixed(ctx, 30f, Tokens.COVER_BAR_DP));
        out.register(PanelView.ROLE_LYRIC_BTN, lyricBtn);

        // ================= 进度 + 时间 + 音量（合一行）=================
        final android.widget.LinearLayout bottom = new android.widget.LinearLayout(ctx);
        bottom.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        bottom.setGravity(android.view.Gravity.CENTER_VERTICAL);
        android.widget.LinearLayout.LayoutParams blp =
                new android.widget.LinearLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        Tokens.dp(ctx, Tokens.PROGRESS_ROW_HEIGHT_Dp));
        blp.topMargin = Tokens.dp(ctx, Tokens.SPACE_XS);
        column.addView(bottom, blp);

        final View elapsed = ComponentFactory.mutedLabel(ctx, "0:00", Tokens.TEXT_LABEL);
        // 48dp：`--:--` 在 12sp 下约 34dp，36dp 太紧会把字符压成 `-:-`
        // （2026-12-15 用户截图里就是这么显示的）。留 14dp 余量。
        bottom.addView(elapsed, new android.widget.LinearLayout.LayoutParams(
                Tokens.dp(ctx, Tokens.TIME_LABEL_WIDTH_Dp),
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        out.register(PanelView.ROLE_ELAPSED, elapsed);

        // 进度条：触摸区 40dp（可拖到），视觉只画 4dp。底部行整体高 22dp，
        // 但进度条自己撑到 40dp 会溢出——所以给它单独的高度，靠父级
        // clipChildren=false 让溢出部分也能接触摸。
        // 触摸区 = 行高 28dp（约 98px，足够拖动），视觉只画 4dp 细条。
        final View progress = ComponentFactory.progress(ctx, false, 0,
                Tokens.PROGRESS_TOUCH_HEIGHT_Dp, Tokens.PROGRESS_HEIGHT);
        android.widget.LinearLayout.LayoutParams prlp =
                new android.widget.LinearLayout.LayoutParams(0,
                        Tokens.dp(ctx, Tokens.PROGRESS_ROW_HEIGHT_Dp), 1f);
        prlp.leftMargin = Tokens.dp(ctx, Tokens.SPACE_XS);
        prlp.rightMargin = Tokens.dp(ctx, Tokens.SPACE_XS);
        bottom.addView(progress, prlp);
        out.register(PanelView.ROLE_PROGRESS, progress);

        final View duration = ComponentFactory.mutedLabel(ctx, "0:00", Tokens.TEXT_LABEL);
        bottom.addView(duration, new android.widget.LinearLayout.LayoutParams(
                Tokens.dp(ctx, Tokens.TIME_LABEL_WIDTH_Dp),
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        out.register(PanelView.ROLE_DURATION, duration);

        // 音量按钮（截图里音量是滑条；这里先给按钮，滑条留到有独立空间时）
        final View vol = ComponentFactory.rowButton(ctx, "音", "volume", "text");
        bottom.addView(vol, fixed(ctx, 36f, Tokens.PROGRESS_ROW_HEIGHT_Dp));
        out.register(PanelView.ROLE_VOLUME, vol);

        // 收起/最小化：紧凑卡片不需要独立按钮，点封面回中面板即可，
        // 但保留"最小化"作为显式出口（不然用户不知道怎么回单行条）。
        final View close = ComponentFactory.rowButton(ctx, "收", "form.close", "text");
        bottom.addView(close, fixed(ctx, 36f, Tokens.PROGRESS_ROW_HEIGHT_Dp));
        out.register(PanelView.ROLE_CLOSE, close);
    }

    /**
     * 进度 + 时间的同一行（可拖）。
     *
     * 主流软件有**两种**排法：时间在两边（`1:23 ──── 3:42`，Apple Music 桌面）
     * 或时间在下方右侧（Spotify 移动端）。这里选前者：
     * 横屏面板本来就宽，把时间放两侧不额外占纵向空间，而大面板的纵向空间
     * 已经被头部+控制+队列分完了（2026-12-14 列表被裁的教训）。
     */
    private static void addSeekRow(Context ctx, android.widget.LinearLayout column,
                                   PanelView out, UiState state) {
        final android.widget.LinearLayout seekRow = new android.widget.LinearLayout(ctx);
        seekRow.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        seekRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        // 44dp：移动端可点高度的实用下限（48dp 是"从容点击"标准，
        // 44dp 是"能点准"的标准）。这里省 4dp 给内容。
        android.widget.LinearLayout.LayoutParams slp =
                new android.widget.LinearLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        Tokens.dp(ctx, Tokens.SEEK_ROW_HEIGHT_Dp));
        slp.topMargin = Tokens.dp(ctx, Tokens.SPACE_SM);
        column.addView(seekRow, slp);

        // 左侧：已播时间
        final View elapsed = ComponentFactory.mutedLabel(ctx, "--:--", Tokens.TEXT_LABEL);
        seekRow.addView(elapsed, new android.widget.LinearLayout.LayoutParams(
                Tokens.dp(ctx, 44f), android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        out.register(PanelView.ROLE_ELAPSED, elapsed);

        // 中间：可拖进度条。给它 24dp 的**触摸高度**，但只画 4dp——
        // 视觉细、可点区大，这是移动端进度条的标准做法。
        final View progress = ComponentFactory.progress(ctx, false, 0);
        android.widget.LinearLayout.LayoutParams plp =
                new android.widget.LinearLayout.LayoutParams(0,
                        Tokens.dp(ctx, Tokens.SEEK_ROW_HEIGHT_Dp), 1f);
        plp.leftMargin = Tokens.dp(ctx, Tokens.SPACE_SM);
        plp.rightMargin = Tokens.dp(ctx, Tokens.SPACE_SM);
        seekRow.addView(progress, plp);
        out.register(PanelView.ROLE_PROGRESS, progress);

        // 右侧：总时长
        final View duration = ComponentFactory.mutedLabel(ctx, "--:--", Tokens.TEXT_LABEL);
        seekRow.addView(duration, new android.widget.LinearLayout.LayoutParams(
                Tokens.dp(ctx, 44f), android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        out.register(PanelView.ROLE_DURATION, duration);
    }

    /**
     * 歌词页：**当前行大字 + 上一行/下一行作上下文**。
     *
     * <h2>为什么是"三行"而不是"滚动列表"</h2>
     *
     * 屏幕只有 361dp 高，卡片中间区约 170dp。滚动歌词列表在这个高度里
     * 只能露出 3-4 行，用户要一直盯着滚动才跟得上——而**看歌词是为了跟唱**，
     * 眼睛不该追着文字跑。所以当前行大字居中，上下各一行暗色预览，
     * 这是 Apple Music / 网易云的"沉浸模式"做法。
     *
     * 真正的逐字滚动（卡拉 OK 效果）需要逐字时间戳，只有 KRC 类格式有；
     * 本地文件是 LRC（逐行），做逐字只能靠插值，那会显得假。
     */
    private static void buildLyricPage(Context ctx, android.widget.LinearLayout column,
                                       PanelView out, UiState state) {
        final android.widget.LinearLayout box = new android.widget.LinearLayout(ctx);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        box.setGravity(android.view.Gravity.CENTER);
        box.setPadding(Tokens.dp(ctx, Tokens.SPACE_SM), 0,
                Tokens.dp(ctx, Tokens.SPACE_SM), 0);
        android.widget.LinearLayout.LayoutParams blp =
                new android.widget.LinearLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        blp.topMargin = Tokens.dp(ctx, Tokens.SPACE_SM);
        column.addView(box, blp);

        final View prev = ComponentFactory.mutedLabel(ctx, "", Tokens.TEXT_LABEL);
        ellipsizeSingleLine(prev);
        box.addView(prev, new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        out.register(PanelView.ROLE_LYRIC_PREV, prev);

        final View body = ComponentFactory.label(ctx, "暂无歌词", Tokens.TEXT_TITLE, true);
        body.setPadding(0, Tokens.dp(ctx, Tokens.SPACE_XS), 0,
                Tokens.dp(ctx, Tokens.SPACE_XS));
        box.addView(body, new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        out.register(PanelView.ROLE_LYRIC_BODY, body);

        final View next = ComponentFactory.mutedLabel(ctx, "", Tokens.TEXT_LABEL);
        ellipsizeSingleLine(next);
        box.addView(next, new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        out.register(PanelView.ROLE_LYRIC_NEXT, next);
    }

    /** 单行截断：长歌名不得把邻居挤出卡片。 */
    private static void ellipsizeSingleLine(View v) {
        if (v instanceof android.widget.TextView) {
            final android.widget.TextView tv = (android.widget.TextView) v;
            tv.setSingleLine(true);
            tv.setEllipsize(TextUtils.TruncateAt.END);
        }
    }


    // ---- 布局参数工具 ----

    private static android.widget.LinearLayout.LayoutParams wrap(Context ctx) {
        android.widget.LinearLayout.LayoutParams lp =
                new android.widget.LinearLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Tokens.dp(ctx, Tokens.SPACE_XS);
        return lp;
    }

    private static android.widget.LinearLayout.LayoutParams weight(float weight, Context ctx) {
        // 高度用 MATCH_PARENT：横向容器（传输行）有确定行高时，
        // 子按钮必须撑满行高而不是按内容撑开。用 WRAP_CONTENT 会让
        // 每个按钮各按自己的 minHeight 长，行内高度不齐、底边参差。
        android.widget.LinearLayout.LayoutParams lp =
                new android.widget.LinearLayout.LayoutParams(0,
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT, weight);
        lp.leftMargin = Tokens.dp(ctx, Tokens.SPACE_XS);
        lp.rightMargin = Tokens.dp(ctx, Tokens.SPACE_XS);
        return lp;
    }

    /** 一个宽/高相等的圆形按钮（播放键用）。 */
    private static android.widget.LinearLayout.LayoutParams fixedCircle(Context ctx, float sizeDp) {
        android.widget.LinearLayout.LayoutParams lp =
                new android.widget.LinearLayout.LayoutParams(
                        Tokens.dp(ctx, sizeDp), Tokens.dp(ctx, sizeDp));
        lp.leftMargin = Tokens.dp(ctx, Tokens.SPACE_XS);
        return lp;
    }

    /** MATCH_PARENT 宽、WRAP_CONTENT 高、无上边距（用于头部行）。 */
    /** 「我的」页（原生 UI 侧自己画的）：保留精简开关。 */
    private static void buildMinePage(Context ctx, android.widget.LinearLayout column,
            PanelView out, UiState state) {
        final android.widget.LinearLayout page = new android.widget.LinearLayout(ctx);
        page.setOrientation(android.widget.LinearLayout.VERTICAL);
        android.widget.LinearLayout.LayoutParams pgp =
                new android.widget.LinearLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        pgp.topMargin = Tokens.dp(ctx, Tokens.SPACE_SM);
        column.addView(page, pgp);
        addToggleRow(ctx, page, "关闭中面板（精简）", "mini.toggle", state.miniOff);

        // ---- 扫码登录（网易云）----
        final View loginBtn = ComponentFactory.rowButton(ctx,
                state != null ? state.loginLabel() : "扫码登录", "login.qr", "filled");
        page.addView(loginBtn, new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                Tokens.dp(ctx, Tokens.BUTTON_HEIGHT)));
        final View qrStatus = ComponentFactory.mutedLabel(ctx, "", Tokens.TEXT_LABEL);
        page.addView(qrStatus, new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        out.register(PanelView.ROLE_QR_STATUS, qrStatus);
        out.register(PanelView.ROLE_LOGIN, loginBtn);
        final View qr = ComponentFactory.qrView(ctx);
        qr.setClickable(true);
        qr.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View ignored) {
                UiShell.toggleQrZoom();
            }
        });
        page.addView(qr, new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                Tokens.dp(ctx, 260)));
        out.register(PanelView.ROLE_QR, qr);
    }

    /** 一行：左文字 + 右开关。 */
    private static void addToggleRow(Context ctx, android.widget.LinearLayout page,
            String text, String action, boolean checked) {
        final android.widget.LinearLayout row = new android.widget.LinearLayout(ctx);
        row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        android.widget.LinearLayout.LayoutParams rlp =
                new android.widget.LinearLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        Tokens.dp(ctx, Tokens.SEEK_ROW_HEIGHT_Dp));
        page.addView(row, rlp);
        final View label = ComponentFactory.label(ctx, text, Tokens.TEXT_BODY, false);
        row.addView(label, weight(1f, ctx));
        final View sw = ComponentFactory.switchView(ctx, action, checked);
        row.addView(sw, new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private static android.widget.LinearLayout.LayoutParams wrapNoTop(Context ctx) {
        return new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    /**
     * 固定宽度、**高度等于行高**的布局参数。
     *
     * 为什么高度必须等于行高而不是 `BUTTON_HEIGHT`（40dp）：
     * `ComponentFactory.button()` 会给控件设 `setMinHeight(48dp)`（触控下限）。
     * 若容器只有 44dp 高，按钮会被 minHeight 撑到 48dp，于是在行内**下沉**
     * 并让底部被卡片裁掉——2026-12-15 用户实测「音量按钮下沉被裁」就是这个。
     *
     * 两条一起才成立：容器高度 ≤ 48dp 时，按钮高度必须由**容器**决定，
     * 且 minHeight 也要同步放开（见 ComponentFactory.setRowHeightCompat）。
     */
    private static android.widget.LinearLayout.LayoutParams fixed(Context ctx, float widthDp) {
        return fixed(ctx, widthDp, Tokens.SEEK_ROW_HEIGHT_Dp);
    }

    /** 显式指定高度的固定宽度参数（用于高度不受行的约束的场合，如大面板关闭钮）。 */
    private static android.widget.LinearLayout.LayoutParams fixed(Context ctx, float widthDp,
                                                                  float heightDp) {
        android.widget.LinearLayout.LayoutParams lp =
                new android.widget.LinearLayout.LayoutParams(Tokens.dp(ctx, widthDp),
                        Tokens.dp(ctx, heightDp));
        lp.leftMargin = Tokens.dp(ctx, Tokens.SPACE_XS);
        return lp;
    }
}
