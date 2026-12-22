// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
package com.immersive.music.ui;

import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * 一次 {@link FormState#buildPanel} 的产物：面板 View + **按角色登记**的控件索引。
 *
 * <h2>为什么要有这个类</h2>
 *
 * 在此之前，面板建好就只剩一个 `FrameLayout`，谁也拿不到里面的按钮去改文案。
 * 于是"点了播放要变成暂停"只能靠**整块重建**（`rebuildPanelContent`）实现，
 * 而整块重建有两个用户可见的代价：
 *
 * <ol>
 *   <li><b>丢按下态</b>：手指还按在按钮上，那个按钮已经被销毁换成新的了，
 *       松手时 pressed ripple 永远收不到 UP —— 显式记在审计 M-7 里；
 *   <li><b>闪一帧</b>：旧树移除与新树挂载之间即便"先 add 后 remove"，
 *       列表滚动位置、焦点、键盘状态都会丢。
 * </ol>
 *
 * 所以建树时顺手把**会被数据改变的**那几个控件按角色登记下来，
 * 数据变化时只调 {@link #bind} 写字段，不动视图树。
 *
 * <h2>为什么角色用字符串而不是 enum</h2>
 *
 * 角色集合会随功能接入持续增长（R2 加播放列表、R3 加账号、R4 加歌词），
 * 用 enum 意味着每接一个功能都要改三处（enum / bind / 测试）。用字符串常量
 * 让"没有对应角色"变成**正常情况**（`find` 返回 null，bind 跳过），
 * 这样 native 先升级、dex 后跟上的窗口期不会崩。
 *
 * <h2>为什么不直接用 View.setTag</h2>
 *
 * `setTag` 在本工程已经被降级卡片占用了（`"degraded-card-elev=..."`，
 * 见 ComponentFactory 的 fallbackCard）。一个 View 只有一个 tag 槽，
 * 抢过来会让降级路径的标记失效。这里用**显式登记表**，互不干扰。
 */
final class PanelView {

    // ---- 角色名（跨 native/dex 的稳定契约；新增只加不改名）----
    /** 曲目标题（单行条 / 中面板 / 大面板都有）。 */
    static final String ROLE_TITLE = "title";
    /** 专辑封面占位（三形态都有，永远在最左）。 */
    static final String ROLE_COVER = "cover";
    /** 已播时间文本（`1:23`）。 */
    static final String ROLE_ELAPSED = "elapsed";
    static final String ROLE_SRC_TAG = "srctag";
    /** 总时长文本（`3:42`）。 */
    static final String ROLE_DURATION = "duration";
    /** 收藏心形：按 favorited 亮起来。 */
    static final String ROLE_FAV = "fav";
    /** 歌源按钮文字：显示当前源短名。 */
    static final String ROLE_SOURCE = "source";
    /** 登录按钮文字（跟着歌源变：酷狗概念/酷狗/网易云/本地）。 */
    static final String ROLE_LOGIN = "login.label";
    /** 「我的」页账号信息行（已登录：xxx / 未登录）。 */
    static final String ROLE_ACCOUNT = "account";
    /** 领取会员的结果文本。 */
    static final String ROLE_VIP_MSG = "vip.msg";
    /** 副标题（艺术家 / 队列位置）。 */
    static final String ROLE_SUBTITLE = "subtitle";
    /** 播放/暂停按钮（文案与标签都随状态变）。 */
    static final String ROLE_PLAY = "btn.play";
    static final String ROLE_PREV = "btn.prev";
    static final String ROLE_NEXT = "btn.next";
    static final String ROLE_CLOSE = "btn.close";
    /** 进度条。 */
    static final String ROLE_PROGRESS = "progress";
    /** 队列列表。 */
    static final String ROLE_LIST = "list";
    /** 循环开关。 */
    static final String ROLE_LOOP = "toggle.loop";
    /** 播放模式按钮（顺序/随机/单曲，点一下切一个）。 */
    static final String ROLE_PLAY_MODE = "btn.playmode";
    /** 音量按钮（显示当前值）。 */
    static final String ROLE_VOLUME = "btn.volume";
    /** 品牌标题（LeviTunes 顶栏左侧）。 */
    static final String ROLE_BRAND = "brand";
    /** 搜索结果数（"20 results"）。 */
    static final String ROLE_RESULT_COUNT = "result.count";
    /** 状态胶囊（"Idle"）。 */
    static final String ROLE_STATUS = "status";
    /** 搜索输入框。 */
    static final String ROLE_SEARCH = "search";
    /** 搜索按钮。 */
    static final String ROLE_SEARCH_BTN = "btn.search";
    /** 排序 chip。 */
    static final String ROLE_SORT = "sort";
    /** 歌词页正文（当前行）。 */
    static final String ROLE_LYRIC_BODY = "lyric.body";
    /** 歌词页的上一行/下一行（预览上下文）。 */
    static final String ROLE_LYRIC_PREV = "lyric.prev";
    static final String ROLE_LYRIC_NEXT = "lyric.next";
    /** 「词」按钮：展开/收起歌词页。 */
    static final String ROLE_LYRIC_BTN = "btn.lyric";
    /** 标签页。 */
    static final String ROLE_TABS = "tabs";
    /** 标签页当前页（int 状态，不走文本）。 */
    static final String ROLE_TAB_INDEX = "tabs.index";

    /** 扫码登录的二维码（自绘矩阵 View）。 */
    static final String ROLE_QR = "qr";
    /** 扫码登录的状态文本（"用网易云 App 扫码登录"）。 */
    static final String ROLE_QR_STATUS = "qr.status";
    /** 面板根（已是最终要挂进 root 的那个 FrameLayout）。 */
    final android.widget.FrameLayout panel;

    private final List<String> roles = new ArrayList<String>();
    private final List<View> views = new ArrayList<View>();

    PanelView(android.widget.FrameLayout panel) {
        this.panel = panel;
    }

    /**
     * 登记一个控件。
     *
     * @param role 角色名（用本类的 ROLE_* 常量）
     * @param view 控件；null 时**仍然登记**，这样"某形态没有这个控件"和
     *             "这个形态有但构造失败"在诊断上是两件事（见 {@link #has}）
     */
    PanelView register(String role, View view) {
        if (role == null) {
            return this;
        }
        final int existing = indexOf(role);
        if (existing >= 0) {
            views.set(existing, view);
        } else {
            roles.add(role);
            views.add(view);
        }
        return this;
    }

    /** 取某个角色的控件；没有（或该形态不含此控件）返回 null。 */
    View find(String role) {
        final int i = indexOf(role);
        return i < 0 ? null : views.get(i);
    }

    /** 该形态是否登记了这个角色（区分"不含"与"构造失败"）。 */
    boolean has(String role) {
        return indexOf(role) >= 0;
    }

    /** 已登记的角色（诊断用，顺序即建树顺序）。 */
    List<String> roleList() {
        return new ArrayList<String>(roles);
    }

    private int indexOf(String role) {
        for (int i = 0; i < roles.size(); i++) {
            if (roles.get(i).equals(role)) {
                return i;
            }
        }
        return -1;
    }
}
