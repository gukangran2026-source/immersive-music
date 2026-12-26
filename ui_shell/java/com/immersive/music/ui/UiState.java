// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 immersive-music-v2
package com.immersive.music.ui;

/**
 * UI 层的**唯一状态源**：面板上每个会变的东西都在这里，视图只读它。
 *
 * <h2>为什么骨架必须先有这个类</h2>
 *
 * 在此之前，三形态的文案（"沉浸播放"、"Material 3 壳层"、"正在播放：—"）
 * 是**写死在布局代码里**的字符串字面量。这意味着每接入一个上游功能——
 * 播放、歌词、队列、收藏——都要回去改 {@link FormState} 的布局函数，
 * 而布局函数一旦被反复改，几何就再也没有稳定过的时候。
 *
 * 正确的分工是：
 * <ul>
 *   <li>{@code FormState}：只决定**哪些控件、怎么摆**（结构），一形态一次；
 *   <li>{@code UiState}（本类）：决定**显示什么**（数据）；
 *   <li>{@link PanelView#bind}：把数据写进已有的控件，**不重建**视图树。
 * </ul>
 *
 * 这样一来，接一个功能 = 加一个字段 + 在 bind 里写一行，布局代码不动。
 *
 * <h2>为什么状态放在 dex 侧而不是等 native 下发</h2>
 *
 * native 是**业务**的事实来源（播放器在播什么），但它一次跨线程调用要过
 * JNI + 主线程 post，中间有若干毫秒。而"点了播放按钮图标要立刻变成暂停"
 * 是**手感**问题，不能等一个来回。所以：
 *
 * <ul>
 *   <li>dex 侧维护一份**乐观**状态：点击立即生效、立即绘制；
 *   <li>native 的真实状态随后到达（{@link #applyFromNative}）时**覆盖**本地，
 *       以 native 为准。两边不一致的窗口只有几毫秒，且方向是"本地先动"。
 * </ul>
 *
 * 这也正是审计 M-7 要解决的：native → dex 需要有**按字段回填**的通道，
 * 而不是只能整块 rebuild。
 */
final class UiState {

    /** 三形态（与 {@link FormState.Form} 保持同一套名字，避免两套枚举漂移）。 */
    FormState.Form form = FormState.Form.Bar;

    /** 当前曲目。空串表示"没有在播的东西"，视图要显示空态而不是空白。 */
    String title = "";
    String artist = "";
    /** 是否正在播放（决定播放按钮的铁三角/双竖线）。 */
    boolean playing;
    /** 本地刚切换过播放态的保护截止时间（uptimeMillis）；期间忽略 native 推来的 playing。 */
    long playHoldUntilMs;
    boolean favorited;
    /** 播放进度 0..100（整数百分比；进度条只认这个粒度）。 */
    int progressPercent;
    /** 总时长（秒，<=0 表示未知）。软件里"3:42"这类信息是零成本的实用性。 */
    int durationSeconds;
    /** 当前已播秒数（native 回填时用它算进度；也用于显示时间文本）。 */
    int positionSeconds;
    /** 当前已播毫秒（歌词逐字/扫光用；由 native 高频推送）。 */
    long positionMs;
    /** 用户正在拖动进度条的临时位置（-1 = 没在拖）；抬手后清空。 */
    int scrubPercent = -1;
    /** 当前在队列里的下标（-1 = 没有队列）。 */
    int queueIndex = -1;
    /** 队列显示名（列表直接渲染它）。 */
    String[] queue = new String[0];
    /** 与 queue 对齐的源缩写（KC/KG/NE/LC/QQ；空 = 该行不画音源圆点）。 */
    String[] rowSources = new String[0];
    /** 与列表行对齐的曲目状态：VIP / 付费 / 无版权 / 空。 */
    String[] rowStatuses = new String[0];
    /** 是否循环播放（大面板的开关）。 */
    boolean loop;
    /**
     * 播放模式：0=顺序 1=随机 2=单曲循环 3=列表循环。
     *
     * 为什么不用两个布尔（loop + shuffle）：四种模式**互斥**——"单曲循环"、
     * "列表循环"和"随机"不能同时成立。两个布尔会造出非法组合。
     */
    int playMode;
    /** 音乐音量 0..100（UI 滑条）。 */
    int volume = 80;
    /** 界面语言：true=English（由 C++ ui.json/config.json 同步）。 */
    boolean english;
    /** 搜索关键词（空 = 全部）。 */
    String keyword = "";
    /** 排序模式：0=扫描顺序 1=标题 2=艺术家。 */
    int sortMode;

    // ---- 歌词（主流音乐软件的核心页面）----

    /** 歌词每行的起始毫秒。 */
    long[] lyricTimes = new long[0];
    /** 歌词每行文本（与 lyricTimes 等长）。 */
    String[] lyricTexts = new String[0];
    /** 每行的逐字时间（绝对毫秒，逐字歌词；没有逐字数据时为 null）。 */
    long[][] lyricCharStarts = new long[0][];
    long[][] lyricCharEnds = new long[0][];
    /** 平台提供的翻译/罗马音，与 lyricTexts 对齐；无数据为空串。 */
    String[] lyricTrans = new String[0];
    String[] lyricRoma = new String[0];
    boolean lyricTransOn = true;
    boolean lyricRomaOn = true;
    /** 歌词页是否展开（用户点「词」按钮切换）。 */
    boolean lyricPageOpen;
    /** 「我的」页是否打开（大面板里换掉列表区，像歌词页那样二选一）。 */
    boolean minePageOpen;
    boolean continueOutsideWorld = true;
    int sourceIndex;
    int panelAlphaPct = 85;
    boolean autoPlay = true;
    /** 6.7.38：是否加载歌曲封面（关 = 封面位用首字母占位）。 */
    boolean coverLoadOn = true;
    /** 设置页是否打开（从「我的」页的「设置」进入）。 */
    boolean settingsPageOpen;
    /** 3D 歌词设置页是否打开（从「设置」页进入）。 */
    boolean worldPageOpen;
    /** 收藏页第一层：云端歌单名（C++ pushPlaylists 回推）。 */
    String[] playlists = new String[0];
    /** 搜索分类层：0=普通结果 1=专辑列表 2=歌手列表 3=专辑曲目 4=歌手曲目。 */
    int searchSubKind;
    /** 搜索分类选中项：0单曲 1专辑 2歌手（本地记忆，用于选中绿底）。 */
    int searchKind;
    /** 当前列表每行是否已收藏（C++ 推 "1010"）。 */
    String rowFavs = "";
    /** 当前播放曲目在显示列表里的行号（-1 = 不在当前列表里）。6.5.18 */
    int rowPlaying = -1;
    /** 「播放列表」滑层的行与高亮行（跟左栏显示列表解耦）。6.5.20 */
    String[] playlistRows = new String[0];
    int playlistIndex = -1;
    /** 收藏位置选择滑层。6.5.20 */
    boolean favPosSheetOpen;
    String[] favPickNames = new String[0];
    int favPickCur = -1;
    /** 6.7.42：空列表时的失败/提示文案（非空表示加载结束，不再显示「正在加载」）。 */
    String favPickError = "";
    /** 收藏位置回显文字（我喜欢 / 歌单名）。 */
    String favPosLabel = "我喜欢";
    String[] searchSubNames = new String[0];
    /** 是否已进入某个歌单的曲目层（C++ favView == 1）。 */
    boolean favInPlaylist;
    /**
     * 收藏 tab 当前是否在显示「云端歌单列表」第一层。
     * 条件：有歌单 + 还没进歌单 + 不在「我的」页 + 当前是收藏 tab。
     */
    boolean showingPlaylists() {
        return playlists.length > 0 && !favInPlaylist && !minePageOpen
                && UiShell.sCurTab == 3;
    }
    /** 歌源选择面板是否向右展开（本地 UI 状态，不回写 C++）。 */
    boolean sourcePickerOpen;
    /** 当前歌源的子页签名字 + 选中的下标（每个源不一样，由 C++ 推下来）。 */
    String[] recTabs = new String[0];
    int recTab;
    /** 6.7.11：酷狗概念版「展开」列表（行内收藏/＋ 隐藏）。 */
    boolean recMoreOn;
    /** 当前列表是否在等待网络请求。 */
    boolean listLoading;
    /** 播放队列（歌单）视图是否打开（C++ mQueueView 回推）。 */
    boolean queueView;

    // ---- 用户命名队列 + 添加至滑层（本地 UI + Backend 推送）----
    /** 队列名称（Backend 推送）。 */
    String[] queueNames = new String[0];
    /** 当前打开的队列里歌曲的显示名（与 queueSongSources 对齐）。 */
    String[] queueSongLabels = new String[0];
    String[] queueSongSources = new String[0];
    String[] queueSongCovers = new String[0];
    /** 当前查看的队列下标；-1 = 显示队列列表。 */
    int queueViewIdx = -1;
    /** 队列面板 / 添加至面板是否打开（本地，像歌词页那样作为滑层）。 */
    boolean queuePageOpen;
    /** 悬浮歌词字号/字体设置页。 */
    boolean floatPageOpen;
    /** 音效与混音设置页。 */
    boolean audioPageOpen;
    boolean queueAddOpen;
    int queueAddRow = -1;
    /** 当前音源的短名（歌源按钮上直接显示，看得出切没切）。 */
    String sourceLabel() {
        // 歌源按钮只放缩写（和曲目来源缩写同一套），短、不滚动、不换行。
        switch (sourceIndex) {
            case 1:
                return "KG";
            case 2:
                return "NE";
            case 3:
                return "LC";
            case 4:
                return "QQ";
            default:
                return "KC";
        }
    }
    /** 登录按钮文案：跟着当前歌源走（不能无论切到哪个源都写「网易云」）。 */
    String loginLabel() {
        switch (sourceIndex) {
            case 1:
                return "扫码登录（酷狗）";
            case 2:
                return "扫码登录（网易云）";
            case 3:
                return "本地音乐无需登录";
            case 4:
                return "登录 QQ 音乐";
            case 5:
                return "登录 Spotify";
            default:
                return "扫码登录（酷狗概念）";
        }
    }
    // ── 3D 歌词设置：真实值以 C++ HudUi 的 ui.json 为准，setWorld 每 500ms 回推 ──
    boolean w3dOn = true;        // 世界内 3D 歌词（mShowFloatingLyric）
    boolean wFollow = true;      // 跟随玩家
    boolean wFollowV;            // 旧位：竖向跟随已并入跟随玩家（UI 开关已删）
    boolean wKeep = true;        // 超出视野拉回
    boolean wReveal = true;      // 逐词显示
    boolean wWall;               // 穿墙可见
    boolean wFaceLock;           // 方向锁定（默认关）
    boolean wMerge = true;       // 相邻字合并
    boolean wPop = true;         // 弹出特效
    boolean wAdaptive = true;
    /** 3D 字幕发光（世界内 3D 歌词外圈光晕）。 */
    String trackSource = "";  // 当前播歌曲来源缩写（NE/KC/KG/LC/QQ）
    boolean wGlow;
    /** 3D 歌词颜色预设下标 0..6（6.5.15 从 6.4.5 搬回）。 */
    int wColorIndex;           // 字体发光（默认关）
    boolean wWiggle = true;  // 逐字抖动
    boolean wViewFollow = true; // 随视角转动而移动
    boolean wInertia = true;    // 跟随惯性
    int wGlowPct = 20;       // 发光亮度 0..100
    boolean wGroundGlow;     // 发光照亮地面
    boolean wTrans;          // 3D 显示平台翻译
    boolean wRoma;           // 3D 显示平台罗马音
    int wScheme;             // 3D 方案：0 本项目 / 1 上游
    int wPopPreset;          // 弹出预设 0 弹跳 1 放大 2 上浮；单字出现是常驻基础动画
    int wExitPreset;         // 消失预设 0 炸散 1 上浮 2 下坠 3 收缩 4 淡出
    int wDistPct = 22;           // 距离：1.0 + pct*0.09 格
    int wLiftPct = 28;           // 离准星高度：pct*0.015 格
    int wPxPct = 20;             // 字号：0.0020 + pct*0.00028
    int wAdaptPct = 40;          // 跑动后退强度 0..100%（>0 即开启跑动后退）
    int wDelayPct = 50;          // 3D 歌词延迟：-500 + pct*10 毫秒
    /** 屏幕悬浮歌词（2D，Java View 自绘；独立于世界内 3D）。 */
    boolean floatLyricOn;
    /** 6.6.0：悬浮歌词显示翻译行。 */
    boolean floatTransOn = true;
    /** 6.6.2：纯文本歌词走「整段」显示（不高亮、不自动滚动）。 */
    boolean lyricPlain;
    /** 6.6.2：预缓存下一首数量（0 = 关闭）。 */
    int cacheNext = 2;
    /** 3D 字体选择：0 内置 / 2 系统 / 3 导入文件；默认 0，不自动加载玩家字体。 */
    int worldFontMode;
    String worldFontFile = "";
    String[] fontNames = new String[0];
    String[] fontPaths = new String[0];
    /** 面板不透明度 0..1。 */
    float panelAlpha = 1f;
    /** 扫码登录：二维码模块点阵（modules×modules，1=黑）；null=无码。 */
    byte[] qrCells;
    int qrModules;
    String qrStatus = "";
    boolean reverbOn;
    boolean uploadOn;
    boolean miniOff;
    /** 小面板是否切换成只显示封面的极简 mini。 */
    boolean miniCover;
    /** 账号管理滑层是否打开。 */
    boolean accountsPageOpen;
    /** 6.7.35：本地目录管理滑层是否打开。 */
    boolean localPageOpen;
    /** 6.7.36：手柄选行状态（true = 用手柄选中了第 gamepadSelection 行）。 */
    boolean gamepadActive;
    int gamepadSelection = -1;
    /** 6.7.35：已添加的本地目录显示名（与 Backend sLocalTrees 同序）。 */
    String[] localFolderNames = new String[0];
    /** 多账号中心：按音源下标（0 酷狗概念 / 1 酷狗 / 2 网易云 / 4 QQ）存储。 */
    String[] accountLabels = new String[0];
    String[] accountMsgs = new String[0];
    boolean[] accountLogged = new boolean[0];

    boolean accountLoggedAt(int src) {
        if (src < 0) return false;
        if (src < accountLogged.length) return accountLogged[src];
        return src == sourceIndex && loggedIn;
    }

    String accountLabelAt(int src) {
        if (src >= 0 && src < accountLabels.length) {
            final String v = accountLabels[src];
            if (v != null && v.length() > 0) return v;
        }
        if (src == sourceIndex && loggedIn) return accountLabel != null ? accountLabel : "已登录";
        return src == 3 ? "本地音乐无需登录" : "未登录";
    }

    String accountMsgAt(int src) {
        if (src >= 0 && src < accountMsgs.length) {
            final String v = accountMsgs[src];
            if (v != null) return v;
        }
        return src == sourceIndex && vipMsg != null ? vipMsg : "";
    }

    int loggedAccountCount() {
        int n = 0;
        for (int src = 0; src < 7; ++src) {
            if (src != 3 && accountLoggedAt(src)) ++n;
        }
        return n;
    }
    /** 打开容器/暂停页面时隐藏面板（设置页开关，C++ ui.json 持久化）。 */
    boolean hideOnContainer = true;
    /** 「我的」页账号区：登录态 / 账号名 / 会员领取结果（C++ pushAccount 推下来）。 */
    /** 当前歌曲封面本地文件路径（C++ pushCover）。 */
    String coverPath = "";
    boolean loggedIn;
    String accountLabel = "";
    String vipMsg = "";
    /** @brief 最近一次算出的当前行下标（-1 = 还没开始 / 无歌词）。 */
    int activeLyric = -1;
    /** 歌词批次版本：每次 setLyricLines 递增；LyricView 用它判断"换歌/换词"还是"同首歌换行"。 */
    int lyricVersion;

    void setLyricLines(long[] times, String[] texts) {
        setLyricLines(times, texts, null, null);
    }
    void setLyricLines(long[] times, String[] texts, long[][] charStarts,
                       long[][] charEnds) {
        final int n = Math.min(times == null ? 0 : times.length,
                texts == null ? 0 : texts.length);
        lyricTimes = new long[n];
        lyricTexts = new String[n];
        lyricCharStarts = new long[n][];
        lyricCharEnds = new long[n][];
        for (int i = 0; i < n; i++) {
            lyricTimes[i] = times[i];
            lyricTexts[i] = texts[i] == null ? "" : texts[i];
            if (charStarts != null && i < charStarts.length && charStarts[i] != null
                    && charEnds != null && i < charEnds.length && charEnds[i] != null) {
                lyricCharStarts[i] = charStarts[i];
                lyricCharEnds[i] = charEnds[i];
            }
        }
        lyricTrans = new String[0];
        lyricRoma = new String[0];
        activeLyric = -1;
        lyricVersion++;
    }

    void setLyricExtras(String[] trans, String[] roma) {
        final int n = lyricTexts.length;
        lyricTrans = new String[n];
        lyricRoma = new String[n];
        for (int i = 0; i < n; i++) {
            lyricTrans[i] = (trans != null && i < trans.length && trans[i] != null)
                    ? trans[i] : "";
            lyricRoma[i] = (roma != null && i < roma.length && roma[i] != null)
                    ? roma[i] : "";
        }
        lyricVersion++;
    }

    boolean hasLyricExtras() {
        for (String t : lyricTrans) if (t != null && !t.isEmpty()) return true;
        for (String t : lyricRoma) if (t != null && !t.isEmpty()) return true;
        return false;
    }

    boolean showsTranslation() {
        if (!lyricTransOn) return false;
        for (String t : lyricTrans) if (t != null && !t.isEmpty()) return true;
        return false;
    }

    boolean showsRomanization() {
        if (!lyricRomaOn) return false;
        for (String t : lyricRoma) if (t != null && !t.isEmpty()) return true;
        return false;
    }

    int shownExtraCount() {
        return (showsTranslation() ? 1 : 0) + (showsRomanization() ? 1 : 0);
    }

    boolean hasShownLyricExtras() {
        return shownExtraCount() > 0;
    }

    boolean hasLyrics() {
        return lyricTexts.length > 0;
    }

    /**
     * 按当前播放位置算「正在唱哪一行」。
     *
     * 为什么用**线性扫描 + 记忆游标**而不是二分：歌词行数通常不到 100，
     * 而相邻两条时间戳的间隔往往几秒；记住上次下标后，绝大多数调用
     * 只需比较一次（同一行内不变）。二分反而多几次比较。
     *
     * @param positionMs 当前播放位置
     * @return 行下标；-1 = 还没到第一行
     */
    int activeLyricAt(long positionMs) {
        if (lyricPlain || lyricTexts.length == 0) {
            activeLyric = -1;
            return -1;
        }
        int idx = activeLyric;
        if (idx >= lyricTexts.length) {
            idx = -1;
        }
        // 向前推进（播放中最常见）
        while (idx + 1 < lyricTimes.length && positionMs >= lyricTimes[idx + 1]) {
            ++idx;
        }
        // 向后回退（用户拖进度条往回时）
        while (idx >= 0 && positionMs < lyricTimes[idx]) {
            --idx;
        }
        activeLyric = idx;
        return idx;
    }

    /** 当前行文本（没有歌词或还没开始返回空）。 */
    String activeLyricText() {
        if (activeLyric < 0 || activeLyric >= lyricTexts.length) {
            return "";
        }
        return lyricTexts[activeLyric];
    }
    /** 当前列表筛选：null = 全部，否则是筛选项的 action 后缀。 */
    String filter;

    /** 队列是否为空。 */
    boolean hasQueue() {
        return queue.length > 0;
    }

    /** 进度条应当显示的百分比：拖动中优先显示手指位置。 */
    int displayPercent() {
        return scrubPercent >= 0 ? scrubPercent : clampPercent(progressPercent);
    }

    /** 把秒数格式化成 `m:ss`；未知时长返回 `--:--`。 */
    static String formatTime(int seconds) {
        if (seconds <= 0) {
            return "--:--";
        }
        final int m = seconds / 60;
        final int s = seconds % 60;
        return m + ":" + (s < 10 ? "0" + s : String.valueOf(s));
    }

    /** 时间文本：`1:23 / 3:42`。任一未知时用 `--:--`。 */
    String timeLabel() {
        final int pos = scrubPercent >= 0 && durationSeconds > 0
                ? Math.round(durationSeconds * (scrubPercent / 100f))
                : positionSeconds;
        return formatTime(pos) + " / " + formatTime(durationSeconds);
    }

    /** 当前曲目在队列中的显示名（没有时给空态文案）。 */
    String currentLabel() {
        if (title != null && title.length() > 0) {
            return title;
        }
        return hasQueue() ? queue[clampIndex(queueIndex)] : "未在播放";
    }

    /** 副标题：艺术家 + 队列位置。 */
    String secondaryLabel() {
        final StringBuilder sb = new StringBuilder();
        if (artist != null && artist.length() > 0) {
            sb.append(artist);
        }
        if (hasQueue()) {
            if (sb.length() > 0) {
                sb.append(" · ");
            }
            sb.append(clampIndex(queueIndex) + 1).append('/').append(queue.length);
        }
        return sb.length() == 0 ? "点击播放开始" : sb.toString();
    }

    // ------------------------------------------------------------------
    // 交互（全部是本地即时生效的乐观更新）
    // ------------------------------------------------------------------

    /** 播放/暂停。 */
    void togglePlay() {
        playing = !playing;
        // 防回弹：刚点完的 0.8s 内不接受 native 推来的旧播放态（collar）。
        playHoldUntilMs = android.os.SystemClock.uptimeMillis() + 800L;
    }

    /**
     * 切歌。
     *
     * @param delta +1 = 下一首，-1 = 上一首
     * @return 是否真的动了（没有队列时不动，调用方据此决定要不要报给 native）
     */
    boolean step(int delta) {
        if (!hasQueue()) {
            return false;
        }
        final int n = queue.length;
        int next = clampIndex(queueIndex) + delta;
        if (loop) {
            next = ((next % n) + n) % n; // 循环：两端相接
        } else {
            if (next < 0) {
                next = 0;
            }
            if (next >= n) {
                next = n - 1;
            }
        }
        if (next == queueIndex) {
            return false;
        }
        queueIndex = next;
        title = queue[next];
        progressPercent = 0;
        return true;
    }

    /** 直接点列表某一行。 */
    boolean select(int index) {
        if (index < 0 || index >= queue.length || index == queueIndex) {
            return false;
        }
        queueIndex = index;
        title = queue[index];
        progressPercent = 0;
        return true;
    }

    /**
     * 循环开关。
     *
     * 开关与播放模式是**同一件事的两种表达**，但方向必须是单向的：
     *   · 打开开关 → 进「单曲」（唯一"循环"的语义）；
     *   · 关闭开关 → 只有在当前恰好是「单曲」时才退回「顺序」。
     *
     * 为什么关闭时要判断：如果无条件 `playMode = 0`，用户在「随机」下
     * 关掉这个开关，随机会被静默改成顺序——两个控件各说各话，
     * 这正是双向同步最容易出的错。
     */
    void setLoop(boolean value) {
        loop = value;
        if (value) {
            playMode = 3;
        } else if (playMode == 3) {
            playMode = 0;
        }
    }

    /** 状态胶囊文案（LeviTunes 顶栏右侧的 "Idle"）。 */
    String statusLabel() {
        if (queue.length == 0) {
            return "空闲";
        }
        if (playing) {
            return "播放中";
        }
        if (progressPercent > 0) {
            return "已暂停";
        }
        return "就绪";
    }

    /** 播放模式名（UI 按钮文案）。 */
    String playModeLabel() {
        switch (playMode) {
            case 1:
                return "随机";
            case 2:
                return "单曲循环";
            case 3:
                return "列表循环";
            default:
                return "顺序";
        }
    }

    /** 轮转播放模式：顺序 → 随机 → 单曲 → 列表循环 → 顺序。 */
    void cyclePlayMode() {
        playMode = (playMode + 1) % 4;
        loop = playMode == 3;
    }

    /** 设置音量（夹到 0..100）。 */
    void setVolume(int percent) {
        if (percent < 0) {
            percent = 0;
        }
        volume = percent > 100 ? 100 : percent;
    }

    /**
     * 进度条被拖动。
     *
     * @param percent   0..100
     * @param committed true = 抬手（提交给播放器），false = 拖动中（只改视觉）
     */
    void onSeek(int percent, boolean committed) {
        final int p = clampPercent(percent);
        if (committed) {
            progressPercent = p;
            if (durationSeconds > 0) {
                positionSeconds = Math.round(durationSeconds * (p / 100f));
            }
            scrubPercent = -1;
        } else {
            scrubPercent = p;
        }
    }

    /** 设置搜索关键词。 */
    void setKeyword(String value) {
        keyword = value == null ? "" : value.trim();
    }

    /** 轮转排序模式。 */
    void cycleSort() {
        sortMode = (sortMode + 1) % 3;
    }

    /** 排序按钮文案。 */
    String sortLabel() {
        switch (sortMode) {
            case 1:
                return "标题";
            case 2:
                return "艺术家";
            default:
                return "原序";
        }
    }

    /** 筛选（null = 全部）。 */
    void setFilter(String value) {
        filter = value == null || value.length() == 0 ? null : value;
    }

    /** 渲染列表时实际要显示的行（应用筛选）。 */
    String[] visibleQueue() {
        if (filter == null || queue.length == 0) {
            return queue;
        }
        // 骨架阶段只有「收藏」一种筛选语义：把它当作"只看前若干条"的占位。
        // 真正的收藏位在 R3 由 ICatalog 提供，这里不做假实现。
        return queue;
    }

    // ------------------------------------------------------------------
    // native 回填
    // ------------------------------------------------------------------

    /**
     * 用 native 的真实状态覆盖本地（native 为准）。
     *
     * 只覆盖**明确给出**的字段：null 表示"这个字段 native 没有新值"，
     * 不是"清空"。否则每次 tick 只带进度就会把标题清掉。
     */
    void applyFromNative(String newTitle, String newArtist, Boolean newPlaying,
                         Integer newProgress, Integer newIndex, String[] newQueue,
                         Boolean newLoop, Integer newPositionSeconds,
                         Integer newDurationSeconds) {
        if (newTitle != null) {
            title = newTitle;
        }
        if (newArtist != null) {
            artist = newArtist;
        }
        if (newPlaying != null
                && android.os.SystemClock.uptimeMillis() >= playHoldUntilMs) {
            playing = newPlaying.booleanValue();
        }
        if (newProgress != null) {
            progressPercent = clampPercent(newProgress.intValue());
        }
        if (newQueue != null) {
            queue = newQueue;
            queueGeneration++;
        }
        if (newIndex != null) {
            queueIndex = newIndex.intValue();
        }
        if (newLoop != null) {
            loop = newLoop.booleanValue();
        }
        if (newPositionSeconds != null) {
            // native 报位置时，如果给了时长就反算进度，保证进度条与时间一致。
            positionSeconds = Math.max(0, newPositionSeconds.intValue());
            positionMs = positionSeconds * 1000L;
            if (durationSeconds > 0) {
                progressPercent = clampPercent(
                        Math.round(100f * positionSeconds / durationSeconds));
            }
        }
        if (newDurationSeconds != null) {
            durationSeconds = Math.max(0, newDurationSeconds.intValue());
            if (durationSeconds > 0) {
                progressPercent = clampPercent(
                        Math.round(100f * positionSeconds / durationSeconds));
            }
        }
    }

    /** native 队列代数：每收到一次新队列 +1，绑定时用来判断"列表要重设"。 */
    int queueGeneration;

    /** 当前曲目是否有一个有效下标（空队列时为 false）。 */
    boolean hasIndex() {
        return queue.length > 0 && queueIndex >= 0 && queueIndex < queue.length;
    }

    // ------------------------------------------------------------------

    /**
     * 把任意下标夹进当前队列的合法范围。
     *
     * 注意：队列为空时返回 0——调用方必须先用 {@link #hasQueue()} 判断，
     * 否则 0 会被当成"第 0 首"。这里不返回 -1，是因为所有调用点都在
     * `hasQueue()` 为真之后（`currentLabel` / `step`），返回 -1 会让
     * "0/0" 这种诡异文案有机会漏到界面上。
     */
    private int clampIndex(int i) {
        if (queue.length == 0) {
            return 0;
        }
        if (i < 0) {
            return 0;
        }
        return i >= queue.length ? queue.length - 1 : i;
    }

    private static int clampPercent(int v) {
        if (v < 0) {
            return 0;
        }
        return v > 100 ? 100 : v;
    }
}
