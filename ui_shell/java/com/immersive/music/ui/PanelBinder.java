// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
package com.immersive.music.ui;

import android.view.View;
import com.immersive.music.ui.FormState.Form;

/** Rebind registered roles without rebuilding the panel. */
final class PanelBinder {
    private PanelBinder() {}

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
            ((ComponentFactory.CoverView) coverView).setCoverBitmap(state.coverBitmap);
        }
        if (coverView instanceof ComponentFactory.CirclePillView) {
            final ComponentFactory.CirclePillView pill =
                    (ComponentFactory.CirclePillView) coverView;
            pill.setCoverBitmap(state.coverBitmap);
            pill.setLabel(state.currentLabel());
            pill.setPlaying(state.playing);
            pill.setPercent(state.displayPercent());
        }
        // 收藏心形：已收藏点亮为强调色，未收藏保持暖色轮廓。
        final View favMark = view.find(PanelView.ROLE_FAV);
        if (favMark != null) favMark.setVisibility("LC".equals(state.trackSource) ? View.INVISIBLE : View.VISIBLE);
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
                list.setSelected(state.gamepadActive ? state.gamepadSelection : -1);
            } else if (plMode) {
                list.setItems(state.playlists);
                list.setItemSources(new String[0]);
                list.setItemStatuses(new String[0]);
                list.setSelected(state.gamepadActive ? state.gamepadSelection : -1);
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
                list.setSelected(state.gamepadActive ? state.gamepadSelection
                        : ((state.queueView && state.hasIndex()) ? state.queueIndex + 1 : -1));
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
                // 浏览列表不按播放队列下标高亮（否则「正在播放」总对不上）。
                list.setSelected(state.gamepadActive ? state.gamepadSelection
                        : ((state.queueView && state.hasIndex()) ? state.queueIndex : -1));
            }
            if (list.getParent() instanceof PositionScroll) {
                String[] rows = subList ? subNames : plMode ? state.playlists : q;
                int label = rows.length == 0 ? 0 : java.util.Objects.hashCode(rows[0]);
                String key = state.queueView ? "playing" : state.sourceIndex + ":" + UiShell.sCurTab
                        + ":" + state.recTab + ":" + svKind + ":" + inPl + ":" + plMode;
                ((PositionScroll) list.getParent()).showPage("library:" + key + ":" + label);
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
            if (plMode || subList || (baseSrc.length > 0 && "DIR".equals(baseSrc[0]))) {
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
            if (plMode || subList || (baseSrc.length > 0 && "DIR".equals(baseSrc[0]))) {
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
}
