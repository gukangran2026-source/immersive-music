package com.immersive.rewrite;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.immersive.music.ui.UiShell;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.lang.reflect.Method;
import java.math.BigInteger;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.Inflater;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 6.1 纯本地后端：驱动原 MD3 UiShell；原 UI 设计/动画完全复用。 */
public final class Backend {
    private static Activity sActivity;
    private static Handler sMain;
    private static boolean sMounted, sInited;
    private static MediaPlayer sPlayer;
    private static boolean sPrepared, sPlaying;
    private static int sPos, sDur, sIndex = -1;
    private static int sSource = 3; // 0 KC, 1 KG, 2 NE, 3 LC, 4 QQ
    private static final ArrayList<String> ALL_T = new ArrayList<>();
    private static final ArrayList<String> ALL_A = new ArrayList<>();
    private static final ArrayList<String> ALL_B = new ArrayList<>();
    private static final ArrayList<String> ALL_P = new ArrayList<>();
    private static final ArrayList<String> T = new ArrayList<>();
    private static final ArrayList<String> A = new ArrayList<>();
    private static final ArrayList<String> B = new ArrayList<>();
    private static final ArrayList<String> P = new ArrayList<>();
    private static final ArrayList<String> DT = new ArrayList<>();
    private static final ArrayList<String> DA = new ArrayList<>();
    private static final ArrayList<String> DB = new ArrayList<>();
    private static final ArrayList<String> DP = new ArrayList<>();
    private static final ArrayList<String> sPlaylists = new ArrayList<>();
    private static final ArrayList<String> sPlaylistIds = new ArrayList<>();
    private static int sTab = 1;
    /** 每个音源上次停留的推荐子页签：0 每日推荐 / 1 猜你喜欢 / 2 热歌榜。 */
    private static final int[] sRecTabBySrc = new int[]{-1, -1, -1, -1, -1};
    private static boolean sFavPlaylistOpen;
    private static Page sRankPage;
    private static Page sSearchPage;
    private static String sKeyword = "";
    private static int sSort = 0;
    private static int sPlayMode = 0; // 0顺序 1随机 2单曲循环 3列表循环
    private static boolean sLoop = false; // 兼容旧 UI 的 repeatAll；= 列表循环
    /** 上一次停留的主列表：0 搜索，1 推荐（用于顺序播完后的自动续播）。 */
    private static int sLastHomeTab = 1;
    private static int sVolume = 80;
    private static boolean sQueueView;
    private static int sAlpha = 85;
    private static boolean sGuiGate, sReverb, sUpload, sMiniOff, sMiniCover, sAutoPlay, sContinue, sEnglish;
    private static boolean sLastWorldPresent;
    // 默认：3D 开、逐词显示开、字体发光/穿墙关；方向锁定关，其余跟随组 5 项开；
    // 逐字抖动/相邻字合并/弹出特效开；地面发光关。
    private static final int kWorldDefaultMask = 1 | (1 << 2) | (1 << 4) | (1 << 5)
            | (1 << 8) | (1 << 9) | (1 << 10) | (1 << 13) | (1 << 14) | (1 << 15);
    private static int sWorldMask = kWorldDefaultMask;
    private static int sDist = 22, sLift = 28, sPx = 20, sAdapt = 40, sDelay = 50, sGlow = 20, sGround = 0;
    private static int sPopPreset = 0, sExitPreset = 0;
    private static int sWorldScheme = 0; // 0 本项目 / 1 上游 6.4.2 3D 方案
    private static boolean sStarted;
    private static int sLoadSeq = 0;
    private static int sListLoadingSeq = 0;
    // 正在播放的源/曲目 id（与"当前浏览音源 sSource"解耦；命名队列每首可来自不同源）
    private static int sPlaySrc = 3;
    private static String sPlayId = "";
    private static int sPlaySeq;
    /** 当前播放 T 若来自推荐列表，记录其源/子页与队列版本，用于播完自动续接。 */
    private static int sPlayRecSrc = -1;
    private static int sPlayRecTab = -1;
    private static int sPlaylistVersion;
    private static boolean sRecExtending;
    /** 播放队列 T 中"非 token"曲目的源（x<src>:id token 会逐行覆盖）。 */
    private static int sQueueSource = 3;
    // ── 用户自定义队列（命名队列，不是上面的当前播放队列 T）──
    private static final ArrayList<NamedQueue> sNamedQueues = new ArrayList<>();
    private static int sQueueViewIdx = -1;
    private static boolean sQueueResolving;
    private static QTrack sQueueAddPending;
    private static String sDataDir = "";
    private static String sModRoot = "";
    private static int sWorldFontMode = 0; // 0 内置 / 2 系统 / 3 导入字体；默认不加载自定义字体
    private static String sWorldFontFile = "";
    private static final Map<String, String> sCoverUrls = new ConcurrentHashMap<>();
    /** 曲目状态：VIP / 付费 / 无版权；无条目 = 未识别/免费。 */
    private static final Map<String, String> sStatus = new ConcurrentHashMap<>();
    /** 服务器收藏集合缓存：key = src + ":" + id；切歌时按当前曲目回查。 */
    private static final java.util.HashSet<String> sFavIds = new java.util.HashSet<>();
    private static String sFavQueriedKey = "";
    private static SharedPreferences sPrefs;
    private static long[] sLyrT = new long[0];
    private static String[] sLyrS = new String[0];
    private static long[][] sLyrCS = new long[0][];
    private static long[][] sLyrCE = new long[0][];
    private static String[] sLyrTr = new String[0];
    private static String[] sLyrRo = new String[0];
    private static boolean sWorldTextDirty;
    private static int sLyrIdx = -1;
    private static String sQQCookie = "";
    private static String sNECookie = "";
    /** 多账号中心：按音源下标保存昵称/状态消息；与当前浏览音源解耦。 */
    private static final String[] sAccountNick = new String[]{"", "", "", "", ""};
    private static final String[] sAccountMsg = new String[]{"", "", "", "", ""};
    /** 扫码/网页登录时要落到哪个音源，-1 表示沿用旧行为（当前音源）。 */
    private static int sLoginSrc = -1;
    private static boolean sAccountRefreshing;
    private static FrameLayout sLoginRoot;
    private static WebView sLoginWeb;
    private static Runnable sLoginPoll;
    private static String sLoginProvider = "";
    private static String sLoginDomain = "";
    private static boolean sLoginExchanging;
    private static String sKGTokenC = "", sKGUseridC = "";
    private static String sKGTokenK = "", sKGUseridK = "";
    private static String sKGMid = "", sKGDev = "", sKGGuid = "";
    private static boolean sKGRelogin;

    private static final Runnable sTick = new Runnable() {
        @Override public void run() {
            if (sMain == null) return;
            if (sPlayer != null && sPrepared) {
                try {
                    sPos = sPlayer.getCurrentPosition();
                    sDur = sPlayer.getDuration();
                    UiShell.updateProgressMs(sPos, sDur, sPlaying);
                } catch (Throwable ignored) {}
            }
            update3dLyric();
            pollWorldPresence();
            long now = SystemClock.uptimeMillis();
            try { UiShell.tickTheme(now); } catch (Throwable ignored) {}
            try { UiShell.tickGuiGate(now); } catch (Throwable ignored) {}
            sMain.postDelayed(this, 100);
        }
    };

    public static boolean start(final Activity activity, final String modRoot, final String dataDir) {
        sActivity = activity;
        sDataDir = dataDir == null ? "" : dataDir;
        sModRoot = modRoot == null ? "" : modRoot;
        sMain = new Handler(Looper.getMainLooper());
        try {
            sPrefs = activity.getSharedPreferences("musicmod6", Context.MODE_PRIVATE);
            sQQCookie = sPrefs.getString("qq_cookie", "");
            sNECookie = sPrefs.getString("ne_cookie", "");
            sKGTokenC = sPrefs.getString("kg_c_token", "");
            sKGUseridC = sPrefs.getString("kg_c_userid", "");
            sKGTokenK = sPrefs.getString("kg_k_token", "");
            sKGUseridK = sPrefs.getString("kg_k_userid", "");
            sKGMid = sPrefs.getString("kg_mid", "");
            sKGDev = sPrefs.getString("kg_dev", "");
            sKGGuid = sPrefs.getString("kg_guid", "");
            if (sKGMid.isEmpty() || sKGDev.isEmpty()) {
                String guid = UUID.randomUUID().toString();
                sKGGuid = guid;
                sKGMid = new BigInteger(md5Hex(guid), 16).toString();
                sKGDev = md5Hex(guid + System.nanoTime()).substring(0, 24);
                sPrefs.edit().putString("kg_mid", sKGMid).putString("kg_dev", sKGDev)
                        .putString("kg_guid", sKGGuid).apply();
                if (!sKGTokenC.isEmpty() || !sKGTokenK.isEmpty()) {
                    sKGTokenC = ""; sKGUseridC = ""; sKGTokenK = ""; sKGUseridK = "";
                    sPrefs.edit().remove("kg_c_token").remove("kg_c_userid")
                            .remove("kg_k_token").remove("kg_k_userid").apply();
                    sKGRelogin = true;
                }
            }
        } catch (Throwable ignored) {}
        loadUiConfig();
        try {
            UiShell.setMiniCover(sMiniCover);
        } catch (Throwable ignored) {}
        // 尽早应用 3D 字体选择：主机启动时默认 Builtin，这里在进世界前把保存的
        // 内置/系统/导入字体切回来（init 里还会再应用一次作为兜底）。
        applyWorldFont();
        sStarted = true;
        sMain.post(new Runnable() {
            @Override public void run() {
                try {
                    World.setScreen(activity.getResources().getDisplayMetrics().widthPixels,
                            activity.getResources().getDisplayMetrics().heightPixels);
                    UiShell.attach(activity, "", 0, 100);
                } catch (Throwable t) {
                    toast("UI 挂载异常: " + t);
                }
            }
        });
        return true;
    }

    public static void stop() {
        if (sMain != null && sLoginPoll != null) {
            sMain.removeCallbacks(sLoginPoll);
            sLoginPoll = null;
        }
        if (sLoginRoot != null) {
            ViewGroup p = (ViewGroup) sLoginRoot.getParent();
            if (p != null) p.removeView(sLoginRoot);
            if (sLoginWeb != null) sLoginWeb.destroy();
            sLoginRoot = null; sLoginWeb = null;
        }
        if (sMain != null) {
            sMain.removeCallbacks(sTick);
            sMain.post(new Runnable() {
                @Override public void run() {
                    try { UiShell.detach(false); } catch (Throwable ignored) {}
                }
            });
        }
        if (sPlayer != null) {
            try { sPlayer.release(); } catch (Throwable ignored) {}
            sPlayer = null;
        }
        sPrepared = false;
        sPlaying = false;
        sMounted = false;
        sInited = false;
        sStarted = false;
        sLastWorldPresent = false;
    }

    // ------------------------------------------------------------------
    // 配置持久化（记住上次选择的音源 + 所有面板/3D/设置项 + 命名队列）
    // ------------------------------------------------------------------
    private static int clampSource(int v) { return Math.max(0, Math.min(4, v)); }

    private static void loadUiConfig() {
        if (sPrefs == null) return;
        try {
            sSource = clampSource(sPrefs.getInt("ui_source", sSource));
            sVolume = clampPct(sPrefs.getInt("ui_volume", sVolume));
            sPlayMode = Math.max(0, Math.min(3, sPrefs.getInt("ui_playmode", sPlayMode)));
            sLoop = sPlayMode == 3;
            sAlpha = clampPct(sPrefs.getInt("ui_alpha", sAlpha));
            sReverb = sPrefs.getBoolean("ui_reverb", sReverb);
            sUpload = sPrefs.getBoolean("ui_upload", sUpload);
            sMiniOff = sPrefs.getBoolean("ui_mini", sMiniOff);
            sMiniCover = sPrefs.getBoolean("ui_mini_cover", sMiniCover);
            sAutoPlay = sPrefs.getBoolean("ui_auto", sAutoPlay);
            sContinue = sPrefs.getBoolean("ui_continue", sContinue);
            sEnglish = sPrefs.getBoolean("ui_english", sEnglish);
            sGuiGate = sPrefs.getBoolean("ui_guigate", sGuiGate);
            int loadedMask = sPrefs.getInt("ui_world_mask", sWorldMask);
            // 6.4.4 及更早的默认只有 bit0（低 16 位 == 1）；旧默认用户升级到新默认。
            if ((loadedMask & 0xFFFF) == 1) loadedMask = kWorldDefaultMask;
            sWorldMask = loadedMask;
            sPopPreset = Math.max(0, Math.min(2, sPrefs.getInt("ui_world_pop_preset", sPopPreset)));
            sExitPreset = Math.max(0, Math.min(4, sPrefs.getInt("ui_world_exit_preset", sExitPreset)));
            sWorldScheme = Math.max(0, Math.min(1, sPrefs.getInt("ui_world_scheme", sWorldScheme)));
            sWorldFontMode = sPrefs.getInt("ui_3d_font_mode", 0);
            if (sWorldFontMode != 0 && sWorldFontMode != 2 && sWorldFontMode != 3) sWorldFontMode = 0;
            sWorldFontFile = sPrefs.getString("ui_3d_font_file", "");
            sDist = clampPct(sPrefs.getInt("ui_world_dist", sDist));
            sLift = clampPct(sPrefs.getInt("ui_world_lift", sLift));
            sPx = clampPct(sPrefs.getInt("ui_world_px", sPx));
            sAdapt = clampPct(sPrefs.getInt("ui_world_adapt", sAdapt));
            sDelay = clampPct(sPrefs.getInt("ui_world_delay", sDelay));
            sGlow = clampPct(sPrefs.getInt("ui_world_glow", sGlow));
            // 6.5.1：旧默认 50% 迁到新默认 20%；只迁移一次，之后自定义值保留。
            if (!sPrefs.getBoolean("ui_world_glow_20_migrated", false)) {
                if (sGlow == 50) sGlow = 20;
                sPrefs.edit().putBoolean("ui_world_glow_20_migrated", true).apply();
            }
            sGround = clampPct(sPrefs.getInt("ui_world_ground", sGround));
            decodeNamedQueues(sPrefs.getString("ui_named_queues", ""));
            // 旧跨源播放列表系统已删除：清掉历史遗留配置键。
            sPrefs.edit().remove("ui_cross_refs").apply();
        } catch (Throwable ignored) {
        }
    }

    private static void saveUiConfig() {
        if (sPrefs == null) return;
        try {
            sPrefs.edit()
                    .putInt("ui_source", sSource)
                    .putInt("ui_volume", sVolume)
                    .putInt("ui_playmode", sPlayMode)
                    .putInt("ui_alpha", sAlpha)
                    .putBoolean("ui_reverb", sReverb)
                    .putBoolean("ui_upload", sUpload)
                    .putBoolean("ui_mini", sMiniOff)
                    .putBoolean("ui_mini_cover", sMiniCover)
                    .putBoolean("ui_auto", sAutoPlay)
                    .putBoolean("ui_continue", sContinue)
                    .putBoolean("ui_english", sEnglish)
                    .putBoolean("ui_guigate", sGuiGate)
                    .putInt("ui_world_mask", sWorldMask)
                    .putInt("ui_3d_font_mode", sWorldFontMode)
                    .putString("ui_3d_font_file", sWorldFontFile)
                    .putInt("ui_world_dist", sDist)
                    .putInt("ui_world_lift", sLift)
                    .putInt("ui_world_px", sPx)
                    .putInt("ui_world_adapt", sAdapt)
                    .putInt("ui_world_delay", sDelay)
                    .putInt("ui_world_glow", sGlow)
                    .putInt("ui_world_pop_preset", sPopPreset)
                    .putInt("ui_world_exit_preset", sExitPreset)
                    .putInt("ui_world_scheme", sWorldScheme)
                    .putInt("ui_world_ground", sGround)
                    .putString("ui_named_queues", encodeNamedQueues())
                    .apply();
        } catch (Throwable ignored) {
        }
    }

    private static String b64(String s) {
        try {
            return android.util.Base64.encodeToString(
                    (s == null ? "" : s).getBytes("UTF-8"), android.util.Base64.NO_WRAP);
        } catch (Throwable t) {
            return "";
        }
    }

    private static String unb64(String s) {
        try {
            return new String(android.util.Base64.decode(s, android.util.Base64.NO_WRAP), "UTF-8");
        } catch (Throwable t) {
            return "";
        }
    }

    // ── 命名队列的持久化编码：Q|b64(name) ; E|b64(title)|b64(artist)|b64(album)|b64(locator)|src ; ... ──
    private static String encodeNamedQueues() {
        try {
            final StringBuilder sb = new StringBuilder();
            for (NamedQueue q : sNamedQueues) {
                if (q == null || q.name.isEmpty()) continue;
                if (sb.length() > 0) sb.append(';');
                sb.append("Q|").append(b64(q.name));
                for (QTrack t : q.tracks) {
                    sb.append(";E|").append(b64(t.title)).append('|')
                            .append(b64(t.artist)).append('|').append(b64(t.album)).append('|')
                            .append(b64(t.locator)).append('|').append(t.src)
                            .append('|').append(b64(t.status)).append('|').append(b64(t.cover));
                }
            }
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    private static void decodeNamedQueues(String raw) {
        sNamedQueues.clear();
        sQueueViewIdx = -1;
        sQueueAddPending = null;
        if (raw == null || raw.isEmpty()) return;
        NamedQueue cur = null;
        for (String row : raw.split(";", -1)) {
            if (row.isEmpty()) continue;
            final String[] f = row.split("\\|", -1);
            if (f.length >= 2 && "Q".equals(f[0])) {
                final String name = unb64(f[1]);
                if (!name.isEmpty()) {
                    cur = new NamedQueue(name);
                    sNamedQueues.add(cur);
                } else {
                    cur = null;
                }
            } else if (f.length >= 6 && "E".equals(f[0]) && cur != null) {
                final String loc = unb64(f[4]);
                if (loc.isEmpty()) continue;
                int src = 0;
                try { src = Integer.parseInt(f[5]); } catch (Throwable ignored) {}
                if (src < 0 || src > 4) src = 3;
                final String qst = f.length >= 7 ? unb64(f[6]) : "";
                final String qcv = f.length >= 8 ? unb64(f[7]) : "";
                cur.tracks.add(new QTrack(unb64(f[1]), unb64(f[2]), unb64(f[3]), loc, src, qst, qcv));
            }
        }
    }

    public static void onMounted() {
        sMounted = true;
        if (sMain != null) {
            sMain.post(new Runnable() {
                @Override public void run() { init(); }
            });
        }
    }
    public static void onUnmounted() { sMounted = false; sInited = false; }
    public static void onFormChanged(String form) {}
    public static void onThemeModeChanged(int dark, String mode) {}

    private static void init() {
        if (sInited || !sMounted) return;
        sInited = true;
        try {
            UiShell.setVisible(true);
            UiShell.setThemeMode("auto");
            UiShell.setLyricPageOpen(false);
            UiShell.setLyrics(new String[0]);
            UiShell.setCover("");
            UiShell.setRowFavs("");
            UiShell.setMineToggles(sReverb, sUpload, sMiniOff);
            UiShell.setMiniCover(sMiniCover);
            UiShell.setGuiGate(sGuiGate ? 1 : 0);
            UiShell.setWorld(sWorldMask, sDist, sLift, sPx, sAdapt, sDelay, sGlow, sGround);
            UiShell.setWorldAnimations(sPopPreset, sExitPreset);
            UiShell.setWorldScheme(sWorldScheme);
            applyWorld();
            applyWorldFont();
            pushFontData();
            UiShell.setAccount(0, "本地音乐无需登录", "");
            // 恢复上次选择的音源（loadUiConfig 已读入）
            setSource(sSource);
            pushQueueData();
            sMain.postDelayed(sTick, 250);
            if (sKGRelogin) {
                sKGRelogin = false;
                toast("酷狗设备已更新，请重新扫码登录");
            }
        } catch (Throwable t) {
            toast("初始化异常: " + t);
        }
    }

    private static void toast(final String msg) {
        if (sActivity == null) return;
        sMain.post(new Runnable() {
            @Override public void run() {
                try { Toast.makeText(sActivity, msg, Toast.LENGTH_SHORT).show(); }
                catch (Throwable ignored) {}
            }
        });
    }

    private static String code(int src) {
        switch (src) {
            case 0: return "KC";
            case 1: return "KG";
            case 2: return "NE";
            case 4: return "QQ";
            default: return "LC";
        }
    }
    private static String name(int src) {
        switch (src) {
            case 0: return "酷狗概念版";
            case 1: return "酷狗";
            case 2: return "网易云";
            case 4: return "QQ 音乐";
            default: return "本地";
        }
    }
    private static String account(int src) {
        if (src == 3) return "本地音乐无需登录";
        if (src == 4) return sQQCookie.isEmpty() ? "QQ 音乐" : "QQ 音乐已登录";
        if (src == 2) return sNECookie.isEmpty() ? "网易云音乐" : "网易云已登录";
        if (src == 0) return sKGTokenC.isEmpty() ? "酷狗概念版" : "酷狗概念版已登录";
        return sKGTokenK.isEmpty() ? "酷狗" : "酷狗已登录";
    }

    private static boolean loggedIn(int src) {
        if (src == 4) return !sQQCookie.isEmpty();
        if (src == 2) return !sNECookie.isEmpty();
        if (src == 0) return !sKGTokenC.isEmpty();
        if (src == 1) return !sKGTokenK.isEmpty();
        return false;
    }

    private static String uidTail(String uid) {
        if (uid == null || uid.length() < 4) return "";
        return uid.substring(uid.length() - 4);
    }

    /** 账号中心显示的状态：昵称优先，没有昵称时只露 UID 尾号。 */
    private static String accountSheetLabel(int src) {
        if (src == 3) return "本地音乐无需登录";
        if (!loggedIn(src)) return "未登录";
        final String nick = sAccountNick[src] == null ? "" : sAccountNick[src];
        if (!nick.isEmpty()) return "已登录 · " + nick;
        if (src == 0 || src == 1) {
            final String tail = uidTail(src == 0 ? sKGUseridC : sKGUseridK);
            if (!tail.isEmpty()) return "已登录 · UID 尾号 " + tail;
        } else if (src == 4) {
            final String tail = uidTail(ckGet(sQQCookie, "uin").replaceFirst("^[oO]", ""));
            if (!tail.isEmpty()) return "已登录 · QQ 尾号 " + tail;
        }
        return "已登录";
    }

    private static void pushAccounts() {
        final String[] labels = new String[5];
        final String[] msgs = new String[5];
        final int[] logged = new int[5];
        for (int src = 0; src < 5; ++src) {
            labels[src] = accountSheetLabel(src);
            msgs[src] = sAccountMsg[src] == null ? "" : sAccountMsg[src];
            logged[src] = loggedIn(src) ? 1 : 0;
        }
        UiShell.setAccounts(labels, msgs, logged);
        // 保留旧的「当前音源账号」接口，避免旧面板逻辑失效。
        UiShell.setAccount(loggedIn(sSource) ? 1 : 0, account(sSource),
                sAccountMsg[sSource] == null ? "" : sAccountMsg[sSource]);
    }

    private static final class Page {
        final ArrayList<String> t = new ArrayList<>();
        final ArrayList<String> a = new ArrayList<>();
        final ArrayList<String> b = new ArrayList<>();
        final ArrayList<String> p = new ArrayList<>();
    }

    private static final class QTrack {
        String artist, album;
        final String locator, status;
        final int src;
        String title, cover;
        boolean resolving, resolved;
        QTrack(String title, String artist, String album, String locator, int src) {
            this(title, artist, album, locator, src, "", "");
        }
        QTrack(String title, String artist, String album, String locator, int src,
               String status) {
            this(title, artist, album, locator, src, status, "");
        }
        QTrack(String title, String artist, String album, String locator, int src,
               String status, String cover) {
            String t = title == null ? "" : title;
            final String a = artist == null ? "" : artist;
            final String al = album == null ? "" : album;
            // 旧队列曾把 filename（"歌手 - 歌名"）当标题存进来；尽量还原真正歌名。
            if (!a.isEmpty() && t.startsWith(a + " - ")) {
                t = t.substring(a.length() + 3);
            } else if (!al.isEmpty() && t.endsWith(" - " + al)) {
                t = al;
            }
            this.title = t;
            this.artist = a;
            this.album = al;
            this.locator = locator == null ? "" : locator;
            this.src = Math.max(0, Math.min(4, src));
            this.status = status == null ? "" : status;
            this.cover = cover == null ? "" : cover;
        }
    }

    private static final class NamedQueue {
        String name;
        final ArrayList<QTrack> tracks = new ArrayList<>();
        NamedQueue(String name) { this.name = name == null ? "" : name; }
    }

    private static String ua() {
        return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36";
    }
    private static String kua() {
        return "Mozilla/5.0 (Linux; Android 13; SM-G991B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";
    }
    private static String qqH() {
        String h = "User-Agent: " + ua() + "\\nReferer: https://y.qq.com/";
        if (!sQQCookie.isEmpty()) h += "\\nCookie: " + sQQCookie;
        return h;
    }
    private static String neH() {
        String ck = sNECookie.isEmpty() ? "os=pc; appver=8.9.70; osver=Microsoft-Windows-10; deviceId=musicmod" : sNECookie;
        return "User-Agent: " + ua() + "\\nReferer: https://music.163.com/\\nCookie: " + ck;
    }
    private static String neHAnon() {
        return "User-Agent: " + ua() + "\\nReferer: https://music.163.com/\\nCookie: os=pc; appver=8.9.70; osver=Microsoft-Windows-10; deviceId=musicmod";
    }
    private static String kgH() {
        return "User-Agent: " + kua() + "\\nReferer: https://m.kugou.com/";
    }
    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("\\\\", "\\\\\\\\").replace("\"", "\\\\\"");
    }
    private static String read(InputStream in) throws Exception {
        if (in == null) return "";
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        in.close();
        return new String(b.toByteArray(), "UTF-8");
    }
    private static String val(JSONObject o, String k) {
        String v = o.optString(k);
        return v == null || "null".equals(v) ? "" : v;
    }
    private static String http(String method, String url, String headers, String body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(12000);
        c.setReadTimeout(15000);
        c.setRequestMethod(method);
        c.setInstanceFollowRedirects(true);
        if (headers != null) {
            for (String line : headers.split("\\\\n")) {
                int k = line.indexOf(':');
                if (k > 0) c.setRequestProperty(line.substring(0, k).trim(), line.substring(k + 1).trim());
            }
        }
        if (body != null && body.length() > 0) {
            c.setDoOutput(true);
            OutputStream os = c.getOutputStream();
            os.write(body.getBytes("UTF-8"));
            os.close();
        }
        int st = c.getResponseCode();
        InputStream in = st >= 400 ? c.getErrorStream() : c.getInputStream();
        String out = read(in);
        c.disconnect();
        if (st < 200 || st >= 300) throw new Exception("HTTP " + st);
        return out;
    }
    private static String httpSetCookie(String url, String headers) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(12000);
        c.setReadTimeout(15000);
        c.setInstanceFollowRedirects(false);
        if (headers != null) {
            for (String line : headers.split("\n")) {
                int k = line.indexOf(':');
                if (k > 0) c.setRequestProperty(line.substring(0, k).trim(), line.substring(k + 1).trim());
            }
        }
        int st = c.getResponseCode();
        StringBuilder sc = new StringBuilder();
        for (Map.Entry<String, java.util.List<String>> e : c.getHeaderFields().entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase("Set-Cookie")) {
                for (String v : e.getValue()) {
                    if (sc.length() > 0) sc.append("; ");
                    sc.append(v);
                }
            }
        }
        c.disconnect();
        Log.i("ImmerseLogin", "exchange HTTP " + st + " setcookie_len=" + sc.length());
        return sc.toString();
    }

    private static String qqExchange(String ck) {
        try {
            String p = ckGet(ck, "p_skey");
            if (p.isEmpty()) return "";
            String u = ckGet(ck, "p_uin");
            if (u.isEmpty()) u = ckGet(ck, "uin");
            if (u.startsWith("o") || u.startsWith("O")) u = u.substring(1);
            if (u.isEmpty()) return "";
            String sk = ckGet(ck, "skey");
            String pt = ckGet(ck, "pt4_token");
            String cookie = "uin=o" + u + "; p_uin=o" + u + "; p_skey=" + p
                    + "; skey=" + sk + "; pt4_token=" + pt;
            String[] urls = {
                    "https://y.qq.com/portal/music/music_login.html",
                    "https://y.qq.com/",
                    "https://c.y.qq.com/naruto/fcgi-bin/fcg_user_login_status.fcg?format=json"
            };
            for (String url : urls) {
                String sc = httpSetCookie(url, "User-Agent: " + ua()
                        + "\nReferer: https://y.qq.com/\nCookie: " + cookie);
                int at = sc.indexOf("qm_keyst=");
                if (at >= 0) {
                    int end = sc.indexOf(';', at);
                    String v = end < 0 ? sc.substring(at) : sc.substring(at, end);
                    if (!v.isEmpty()) return v;
                }
            }
        } catch (Throwable t) {
            Log.i("ImmerseLogin", "qq exchange failed " + t);
        }
        return "";
    }

    private static String ckGet(String ck, String name) {
        if (ck == null) return "";
        for (String part : ck.split(";")) {
            int k = part.indexOf('=');
            if (k > 0 && part.substring(0, k).trim().equals(name)) return part.substring(k + 1).trim();
        }
        return "";
    }
    private static String artistOf(JSONObject s) {
        JSONArray ar = s.optJSONArray("singer");
        if (ar == null) ar = s.optJSONArray("ar");
        if (ar == null) ar = s.optJSONArray("artists");
        if (ar == null) ar = s.optJSONArray("singerinfo");
        if (ar == null) return "";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < ar.length(); i++) {
            JSONObject a = ar.optJSONObject(i);
            if (a == null) continue;
            String n = a.optString("name");
            if (n.isEmpty()) n = a.optString("author_name");
            if (n.isEmpty()) continue;
            if (b.length() > 0) b.append(" / ");
            b.append(n);
        }
        return b.toString();
    }
    private static Page qqRank() throws Exception {
        JSONObject j = new JSONObject(http("GET", "https://c.y.qq.com/v8/fcg-bin/fcg_v8_toplist_cp.fcg?topid=4&format=json&page=detail&type=top&song_begin=0&song_num=30", qqH(), null));
        Page p = new Page();
        JSONArray list = j.optJSONArray("songlist");
        if (list == null) return p;
        for (int i = 0; i < list.length(); i++) {
            JSONObject it = list.optJSONObject(i);
            if (it == null) continue;
            JSONObject d = it.optJSONObject("data");
            if (d == null) continue;
            String mid = d.optString("songmid");
            if (mid.isEmpty()) continue;
            rememberStatus(4, mid, qqStatus(d));
            p.t.add(d.optString("songname"));
            p.a.add(artistOf(d));
            p.b.add(d.optString("albumname"));
            p.p.add(mid);
            String am = val(d, "albummid");
            if (!am.isEmpty()) rememberCover(4, mid, "https://y.gtimg.cn/music/photo_new/T002R300x300M000" + am + ".jpg");
        }
        return p;
    }
    private static String qqMusicKey() {
        String k = ckGet(sQQCookie, "qm_keyst");
        if (k.isEmpty()) k = ckGet(sQQCookie, "qqmusic_key");
        if (k.isEmpty()) k = ckGet(sQQCookie, "music_key");
        return k;
    }

    private static boolean qqLogged() {
        String uin = ckGet(sQQCookie, "uin");
        if (uin.startsWith("o") || uin.startsWith("O")) uin = uin.substring(1);
        return !uin.isEmpty() && !qqMusicKey().isEmpty();
    }

    private static int qqGtk(String s) {
        long h = 5381;
        if (s != null) {
            for (int i = 0; i < s.length(); i++) {
                h = (h * 33 + s.charAt(i)) & 0xffffffffL;
            }
        }
        return (int) (h & 0x7fffffff);
    }

    private static JSONObject qqAuthComm() {
        JSONObject c = new JSONObject();
        String uin = ckGet(sQQCookie, "uin");
        if (uin.startsWith("o") || uin.startsWith("O")) uin = uin.substring(1);
        final String key = qqMusicKey();
        final int gtk = qqGtk(key);
        try {
            c.put("uin", uin);
            c.put("format", "json");
            c.put("ct", 24);
            c.put("cv", 4747474);
            c.put("platform", "yqq.json");
            c.put("inCharset", "utf-8");
            c.put("outCharset", "utf-8");
            c.put("notice", 0);
            c.put("needNewCode", 1);
            c.put("g_tk", gtk);
            c.put("g_tk_new_20200303", gtk);
            if (!key.isEmpty()) c.put("authst", key);
        } catch (Throwable ignored) {}
        return c;
    }

    /** 统一走 req_0 信封；daily/guess 都需要 comm 鉴权（无登录时由调用方决定是否允许）。 */
    private static JSONObject qqCall(JSONObject comm, String module, String method,
                                     String paramJson) throws Exception {
        final String payload = "{\"comm\":" + comm.toString() + ",\"req_0\":{\"module\":\""
                + esc(module) + "\",\"method\":\"" + esc(method) + "\",\"param\":"
                + paramJson + "}}";
        JSONObject root = new JSONObject(http("POST", "https://u.y.qq.com/cgi-bin/musicu.fcg",
                qqH() + "\\nContent-Type: application/json;charset=utf-8", payload));
        JSONObject req = root.optJSONObject("req_0");
        JSONObject data = req == null ? null : req.optJSONObject("data");
        if (data == null) throw new Exception("QQ 接口无数据");
        return data;
    }

    private static String shanghaiDay(long ms) {
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd");
        f.setTimeZone(java.util.TimeZone.getTimeZone("GMT+8"));
        return f.format(new java.util.Date(ms));
    }

    /** 把 QQ 搜索/猜你喜欢的新旧字段都映射成同一种曲目。 */
    private static void addQQSearchItem(Page p, JSONObject it) {
        if (p == null || it == null) return;
        String mid = val(it, "mid");
        if (mid.isEmpty()) mid = val(it, "songmid");
        if (mid.isEmpty()) return;
        String title = val(it, "name");
        if (title.isEmpty()) title = val(it, "songname");
        if (title.isEmpty()) return;
        rememberStatus(4, mid, qqStatus(it));
        p.t.add(title);
        p.a.add(artistOf(it));
        JSONObject alb = it.optJSONObject("album");
        String album = alb == null ? val(it, "albumname") : val(alb, "name");
        p.b.add(album);
        p.p.add(mid);
        String am = alb == null ? "" : val(alb, "mid");
        if (am.isEmpty()) am = val(it, "albummid");
        if (!am.isEmpty()) rememberCover(4, mid, "https://y.gtimg.cn/music/photo_new/T002R300x300M000" + am + ".jpg");
    }

    private static Page qqSearch(String q) throws Exception {
        final String module = "music.search.SearchCgiService";
        // 实测该模块要求信封 key 与 module 同名，且不能带顶层 comm。
        String payload = "{\"" + module + "\":{\"module\":\"" + module
                + "\",\"method\":\"DoSearchForQQMusicDesktop\",\"param\":{\"search_type\":0,\"query\":\""
                + esc(q) + "\",\"page_num\":1,\"num_per_page\":20}}}";
        try {
            JSONObject j = new JSONObject(http("POST", "https://u.y.qq.com/cgi-bin/musicu.fcg",
                    qqH() + "\\nContent-Type: application/json;charset=utf-8", payload));
            JSONObject block = j.optJSONObject(module);
            JSONObject data = block == null ? null : block.optJSONObject("data");
            JSONObject body = data == null ? null : data.optJSONObject("body");
            JSONObject song = body == null ? null : body.optJSONObject("song");
            JSONArray list = song == null ? null : song.optJSONArray("list");
            if (j.optInt("code", 0) == 0 && block != null && block.optInt("code", 0) == 0
                    && list != null) {
                Page p = new Page();
                for (int i = 0; i < list.length(); i++) {
                    addQQSearchItem(p, list.optJSONObject(i));
                }
                if (!p.t.isEmpty()) return p;
            }
        } catch (Throwable ignored) {
        }
        // 新接口 2001 风控时，旧 c.y.qq.com 搜索仍可用（且不依赖同一套风控）。
        JSONObject lj = new JSONObject(http("GET",
                "https://c.y.qq.com/soso/fcgi-bin/search_for_qq_cp?format=json&w="
                        + java.net.URLEncoder.encode(q, "UTF-8") + "&n=20&p=1&cr=1&t=0",
                "User-Agent: " + ua() + "\\nReferer: https://y.qq.com/", null));
        JSONObject data = lj.optJSONObject("data");
        JSONObject song = data == null ? null : data.optJSONObject("song");
        JSONArray list = song == null ? null : song.optJSONArray("list");
        Page p = new Page();
        if (list != null) {
            for (int i = 0; i < list.length(); i++) {
                addQQSearchItem(p, list.optJSONObject(i));
            }
        }
        return p;
    }

    private static Page qqDaily() throws Exception {
        if (!qqLogged()) throw new Exception("请先登录 QQ 音乐查看每日推荐");
        JSONObject data = qqCall(qqAuthComm(), "music.recommend.RecommendFeed",
                "get_recommend_feed",
                "{\"direction\":0,\"page\":1,\"v_cache\":[],\"v_uniq\":[],\"s_num\":0}");
        final String today = shanghaiDay(System.currentTimeMillis());
        String playlistId = "";
        JSONArray shelves = data.optJSONArray("v_shelf");
        if (shelves != null) {
            for (int i = 0; i < shelves.length(); i++) {
                JSONObject shelf = shelves.optJSONObject(i);
                if (shelf == null) continue;
                JSONArray niches = shelf.optJSONArray("v_niche");
                if (niches == null) continue;
                for (int j = 0; j < niches.length(); j++) {
                    JSONObject niche = niches.optJSONObject(j);
                    if (niche == null) continue;
                    JSONArray cards = niche.optJSONArray("v_card");
                    if (cards == null) continue;
                    for (int k = 0; k < cards.length(); k++) {
                        JSONObject card = cards.optJSONObject(k);
                        if (card == null || card.optInt("subtype", 0) != 510) continue;
                        final long t = card.optLong("time");
                        if (t <= 0 || !today.equals(shanghaiDay(t * 1000L))) continue;
                        final String id = String.valueOf(card.optLong("id"));
                        if (!id.isEmpty() && !"0".equals(id)) {
                            playlistId = id;
                            break;
                        }
                    }
                    if (!playlistId.isEmpty()) break;
                }
                if (!playlistId.isEmpty()) break;
            }
        }
        if (playlistId.isEmpty()) throw new Exception("QQ 每日推荐暂不可用（登录状态或当天推荐尚未生成）");
        Page p = qqPlaylistTracks(playlistId);
        if (p.t.isEmpty()) throw new Exception("QQ 每日推荐列表为空");
        return p;
    }

    private static Page qqGuess() throws Exception {
        final JSONObject comm = qqAuthComm();
        final Page p = new Page();
        final java.util.HashSet<String> seen = new java.util.HashSet<>();
        for (int round = 0; round < 4 && p.t.size() < 20; round++) {
            JSONObject data = qqCall(comm, "music.radioProxy.MbTrackRadioSvr",
                    "get_radio_track", "{}");
            JSONArray list = data.optJSONArray("tracks");
            if (list == null) list = data.optJSONArray("track");
            if (list == null) list = data.optJSONArray("songList");
            if (list == null) list = data.optJSONArray("vec_song");
            if (list == null || list.length() == 0) break;
            for (int i = 0; i < list.length(); i++) {
                JSONObject it = list.optJSONObject(i);
                if (it == null) continue;
                JSONObject track = it.optJSONObject("track");
                if (track != null) it = track;
                String mid = val(it, "mid");
                if (mid.isEmpty()) mid = val(it, "songmid");
                if (mid.isEmpty() || !seen.add(mid)) continue;
                addQQSearchItem(p, it);
            }
        }
        if (p.t.isEmpty()) throw new Exception("QQ 猜你喜欢暂时没有返回歌曲");
        return p;
    }

    private static String qqStream(String id) throws Exception {
        String uin = ckGet(sQQCookie, "uin").replaceFirst("^[oO]", "");
        if (uin.isEmpty()) uin = "0";
        String payload = "{\"req\":{\"module\":\"vkey.GetVkeyServer\",\"method\":\"CgiGetVkey\",\"param\":{\"guid\":\"10000\",\"songmid\":[\"" + esc(id) + "\"],\"songtype\":[0],\"uin\":\"" + uin + "\",\"loginflag\":1,\"platform\":\"20\"}},\"comm\":{\"uin\":\"" + uin + "\",\"format\":\"json\",\"ct\":24,\"cv\":0}}";
        String body = http("GET", "https://u.y.qq.com/cgi-bin/musicu.fcg?format=json&data=" + java.net.URLEncoder.encode(payload, "UTF-8"), qqH(), null);
        JSONObject j = new JSONObject(body);
        JSONObject req = j.optJSONObject("req");
        JSONObject data = req == null ? null : req.optJSONObject("data");
        JSONArray info = data == null ? null : data.optJSONArray("midurlinfo");
        JSONObject first = info == null ? null : info.optJSONObject(0);
        String purl = first == null ? "" : val(first, "purl");
        if (purl.isEmpty()) throw new Exception("需要登录 QQ 音乐或该曲需要 VIP");
        JSONArray sip = data.optJSONArray("sip");
        String base = sip != null && sip.length() > 0 ? sip.optString(0) : "https://ws.stream.qqmusic.qq.com/";
        if (!base.endsWith("/")) base += "/";
        return base + purl;
    }
    private static Page neRank() throws Exception {
        JSONObject j = new JSONObject(http("GET", "https://music.163.com/api/playlist/detail?id=3778678", neH(), null));
        Page p = new Page();
        JSONObject result = j.optJSONObject("result");
        JSONArray list = result == null ? null : result.optJSONArray("tracks");
        if (list == null) return p;
        for (int i = 0; i < list.length(); i++) {
            JSONObject s = list.optJSONObject(i);
            if (s == null) continue;
            JSONObject al = s.optJSONObject("al");
            p.t.add(s.optString("name"));
            p.a.add(artistOf(s));
            p.b.add(al == null ? "" : al.optString("name"));
            String nid = String.valueOf(s.optLong("id"));
            p.p.add(nid);
            rememberStatus(2, nid, neStatus(s));
            rememberCover(2, nid, al == null ? "" : val(al, "picUrl"));
        }
        return p;
    }
    private static Page neSearch(String q) throws Exception {
        JSONObject j = new JSONObject(http("GET", "https://music.163.com/api/cloudsearch/pc?s=" + java.net.URLEncoder.encode(q, "UTF-8") + "&type=1&limit=20&offset=0", neH(), null));
        Page p = new Page();
        JSONObject result = j.optJSONObject("result");
        JSONArray list = result == null ? null : result.optJSONArray("songs");
        if (list == null) return p;
        for (int i = 0; i < list.length(); i++) {
            JSONObject s = list.optJSONObject(i);
            if (s == null) continue;
            JSONObject al = s.optJSONObject("al");
            p.t.add(s.optString("name"));
            p.a.add(artistOf(s));
            p.b.add(al == null ? "" : al.optString("name"));
            String nid = String.valueOf(s.optLong("id"));
            p.p.add(nid);
            rememberStatus(2, nid, neStatus(s));
            rememberCover(2, nid, al == null ? "" : val(al, "picUrl"));
        }
        return p;
    }
    private static void addNeRecItem(Page p, JSONObject s) {
        if (p == null || s == null) return;
        final long id = s.optLong("id");
        if (id <= 0) return;
        final String nid = String.valueOf(id);
        String title = val(s, "name");
        if (title.isEmpty()) title = val(s, "title");
        if (title.isEmpty()) return;
        JSONObject al = s.optJSONObject("al");
        if (al == null) al = s.optJSONObject("album");
        p.t.add(title);
        p.a.add(artistOf(s));
        p.b.add(al == null ? "" : val(al, "name"));
        p.p.add(nid);
        rememberStatus(2, nid, neStatus(s));
        rememberCover(2, nid, al == null ? "" : val(al, "picUrl"));
    }

    private static Page neDaily() throws Exception {
        JSONObject j = new JSONObject(http("GET",
                "https://music.163.com/api/v3/discovery/recommend/songs", neH(), null));
        JSONObject data = j.optJSONObject("data");
        JSONArray list = data == null ? null : data.optJSONArray("dailySongs");
        Page p = new Page();
        if (list != null) {
            for (int i = 0; i < list.length(); i++) addNeRecItem(p, list.optJSONObject(i));
        }
        if (p.t.isEmpty()) throw new Exception("网易云每日推荐暂时没有返回歌曲");
        return p;
    }

    private static Page neGuess() throws Exception {
        final Page p = new Page();
        final java.util.HashSet<String> seen = new java.util.HashSet<>();
        for (int attempt = 0; attempt < 14 && p.t.size() < 10; attempt++) {
            JSONObject j = new JSONObject(http("GET",
                    "https://music.163.com/api/v1/radio/get", neH(), null));
            JSONArray list = j.optJSONArray("data");
            if (list == null || list.length() == 0) break;
            for (int i = 0; i < list.length(); i++) {
                JSONObject s = list.optJSONObject(i);
                if (s == null) continue;
                final String id = String.valueOf(s.optLong("id"));
                if (id.isEmpty() || "0".equals(id) || !seen.add(id)) continue;
                addNeRecItem(p, s);
                if (p.t.size() >= 10) break;
            }
        }
        if (p.t.isEmpty()) throw new Exception("网易云猜你喜欢暂时没有返回歌曲");
        return p;
    }

    private static String neStream(String id) throws Exception {
        String[] urls = {
                "https://music.163.com/api/song/enhance/player/url/v1?ids=[" + id + "]&level=standard&encodeType=mp3",
                "https://music.163.com/api/song/enhance/player/url/v1?ids=[" + id + "]&level=standard&encodeType=aac",
                "https://music.163.com/api/song/enhance/player/url?ids=[" + id + "]&br=128000"
        };
        for (String u : urls) {
            for (int attempt = 0; attempt < 2; attempt++) {
                try {
                    JSONObject j = new JSONObject(http("GET", u,
                            attempt == 0 ? neH() : neHAnon(), null));
                    JSONArray data = j.optJSONArray("data");
                    JSONObject first = data == null ? null : data.optJSONObject(0);
                    String url = first == null ? "" : val(first, "url");
                    if (url.startsWith("http://") || url.startsWith("https://")) return url;
                } catch (Throwable ignored) {}
                if (sNECookie.isEmpty()) break;
            }
        }
        throw new Exception(sNECookie.isEmpty() ? "需要登录网易云或该曲无版权" : "该曲需要会员/无版权");
    }
    private static Page kgRank(int src) throws Exception {
        JSONObject j = new JSONObject(http("GET", "https://mobiles.kugou.com/api/v3/rank/song?rankid=23784&page=1&pagesize=50&plat=0&version=8000", kgH(), null));
        JSONObject data = j.optJSONObject("data");
        JSONArray list = data == null ? null : data.optJSONArray("info");
        Page p = new Page();
        if (list == null) return p;
        for (int i = 0; i < list.length(); i++) {
            JSONObject s = list.optJSONObject(i);
            if (s == null) continue;
            String hash = s.optString("hash").toLowerCase();
            if (hash.isEmpty()) continue;
            rememberStatus(src, hash, kgStatus(s));
            p.t.add(s.optString("songname"));
            JSONArray authors = s.optJSONArray("authors");
            JSONObject a = authors == null ? null : authors.optJSONObject(0);
            p.a.add(a == null ? "" : a.optString("author_name"));
            p.b.add("");
            p.p.add(hash);
            String cov = val(s, "Image");
            if (cov.isEmpty()) cov = val(s, "imgurl");
            if (cov.isEmpty()) cov = val(s, "cover");
            if (cov.isEmpty()) {
                JSONObject tp = s.optJSONObject("trans_param");
                if (tp != null) cov = val(tp, "union_cover");
            }
            rememberCover(sSource, hash, cov);
        }
        return p;
    }
    private static Page kgSearch(String q) throws Exception {
        JSONObject j = new JSONObject(http("GET", "https://mobiles.kugou.com/api/v3/search/song?keyword=" + java.net.URLEncoder.encode(q, "UTF-8") + "&page=1&pagesize=20&plat=0&version=8000&showtype=1", kgH(), null));
        JSONObject data = j.optJSONObject("data");
        JSONArray list = data == null ? null : data.optJSONArray("info");
        Page p = new Page();
        if (list == null) return p;
        for (int i = 0; i < list.length(); i++) {
            JSONObject s = list.optJSONObject(i);
            if (s == null) continue;
            String hash = s.optString("hash").toLowerCase();
            if (hash.isEmpty()) continue;
            rememberStatus(sSource, hash, kgStatus(s));
            p.t.add(s.optString("songname"));
            p.a.add(s.optString("singername"));
            p.b.add("");
            p.p.add(hash);
            String cov = val(s, "Image");
            if (cov.isEmpty()) cov = val(s, "imgurl");
            if (cov.isEmpty()) cov = val(s, "cover");
            if (cov.isEmpty()) {
                JSONObject tp = s.optJSONObject("trans_param");
                if (tp != null) cov = val(tp, "union_cover");
            }
            rememberCover(sSource, hash, cov);
        }
        return p;
    }
    private static String kgSalt(int src) {
        return src == 0 ? "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
                : "OIlwieks28dk2k092lksi2UIkp";
    }

    private static void addKgRecItem(Page p, JSONObject s, int src) {
        if (p == null || s == null) return;
        String hash = val(s, "hash").toLowerCase();
        if (hash.isEmpty()) return;
        String title = val(s, "songname");
        if (title.isEmpty()) title = val(s, "name");
        String artist = val(s, "author_name");
        if (artist.isEmpty()) artist = val(s, "singername");
        if (artist.isEmpty()) {
            String fn = val(s, "filename");
            final int dash = fn.indexOf(" - ");
            if (dash > 0) {
                artist = fn.substring(0, dash);
                if (title.isEmpty()) title = fn.substring(dash + 3);
            }
            if (title.isEmpty()) title = fn;
        }
        if (title.isEmpty()) return;
        String album = val(s, "album_name");
        if (album.isEmpty()) album = val(s, "albumname");
        String cov = val(s, "sizable_cover");
        if (cov.isEmpty()) cov = val(s, "cover");
        if (cov.isEmpty()) cov = val(s, "Image");
        if (cov.isEmpty()) cov = val(s, "imgurl");
        if (cov.isEmpty()) cov = val(s, "album_sizable_cover");
        if (cov.isEmpty()) {
            JSONObject tp = s.optJSONObject("trans_param");
            if (tp != null) cov = val(tp, "union_cover");
        }
        p.t.add(title);
        p.a.add(artist);
        p.b.add(album);
        p.p.add(hash);
        rememberStatus(src, hash, kgStatus(s));
        rememberCover(src, hash, cov);
    }

    private static Page kgDaily(int src) throws Exception {
        final int appid = src == 0 ? 3116 : 1005;
        final int clientver = src == 0 ? 11440 : 20489;
        TreeMap<String, String> p = kgParams(appid, clientver);
        p.put("platform", "ios");
        final String token = kgTokenFor(src);
        final String uid = kgUidFor(src);
        if (!token.isEmpty()) {
            p.put("token", token);
            p.put("userid", uid);
        }
        JSONObject j = new JSONObject(kgRequest(src, "POST", "/everyday_song_recommend", p, "",
                "everydayrec.service.kugou.com"));
        JSONObject data = j.optJSONObject("data");
        JSONArray list = data == null ? null : data.optJSONArray("song_list");
        Page page = new Page();
        if (list != null) {
            for (int i = 0; i < list.length(); i++) addKgRecItem(page, list.optJSONObject(i), src);
        }
        if (page.t.isEmpty()) throw new Exception("酷狗每日推荐暂时没有返回歌曲");
        return page;
    }

    private static Page kgGuess(int src) throws Exception {
        final int appid = src == 0 ? 3116 : 1005;
        final int clientver = src == 0 ? 11440 : 20489;
        final String token = kgTokenFor(src);
        final String uid = kgUidFor(src);
        final String salt = kgSalt(src);
        final TreeMap<String, String> base = kgParams(appid, clientver);
        if (!token.isEmpty()) {
            base.put("token", token);
            base.put("userid", uid);
        }
        String markList = "";
        int curMark = 0;
        final Page page = new Page();
        final java.util.HashSet<String> seen = new java.util.HashSet<>();
        for (int round = 0; round < 4 && page.t.size() < 20; round++) {
            final long nowMs = System.currentTimeMillis();
            JSONObject body = new JSONObject();
            body.put("appid", appid);
            body.put("clienttime", nowMs);
            body.put("mid", sKGMid.isEmpty() ? "-" : sKGMid);
            body.put("action", "play");
            body.put("recommend_source_locked", 0);
            body.put("song_pool_id", 0);
            body.put("callerid", 0);
            body.put("m_type", 1);
            body.put("platform", "ios");
            body.put("area_code", 1);
            body.put("remain_songcnt", 0);
            body.put("clientver", clientver);
            body.put("is_overplay", 0);
            body.put("mode", "normal");
            body.put("fakem", "ca981cfc583a4c37f28d2d49000013c16a0a");
            body.put("key", md5Hex(appid + salt + clientver + nowMs));
            if (!token.isEmpty()) {
                body.put("token", token);
                body.put("userid", uid);
                body.put("kguid", uid);
            }
            if (!markList.isEmpty()) body.put("mark_list", markList);
            if (curMark != 0) body.put("cur_mark", curMark);
            TreeMap<String, String> p = new TreeMap<>(base);
            JSONObject j = new JSONObject(kgRequest(src, "POST", "/v2/personal_recommend", p,
                    body.toString(), "persnfm.service.kugou.com"));
            JSONObject data = j.optJSONObject("data");
            if (data == null) break;
            JSONArray list = data.optJSONArray("song_list");
            if (list != null) {
                for (int i = 0; i < list.length(); i++) {
                    JSONObject it = list.optJSONObject(i);
                    if (it == null) continue;
                    String hash = val(it, "hash").toLowerCase();
                    if (hash.isEmpty() || !seen.add(hash)) continue;
                    addKgRecItem(page, it, src);
                }
            }
            markList = val(data, "mark_list");
            curMark = data.optInt("cur_mark", 0);
            if (list == null || list.length() == 0) break;
        }
        if (page.t.isEmpty()) throw new Exception("酷狗猜你喜欢暂时没有返回歌曲");
        return page;
    }

    private static String kgTokenFor(int src) { return src == 0 ? sKGTokenC : sKGTokenK; }
    private static String kgUidFor(int src) { return src == 0 ? sKGUseridC : sKGUseridK; }
    private static String kgToken() { return kgTokenFor(sSource); }
    private static String kgUid() { return kgUidFor(sSource); }
    private static String regexUrl(String body) {
        if (body == null) return "";
        String b = body.replace("\\/", "/");
        Matcher m = Pattern.compile("\"url\"\\s*:\\s*\\[?\\s*\"(https?://[^\"]+)\"").matcher(b);
        if (m.find()) return m.group(1);
        m = Pattern.compile("https?://[^\"\\s]+").matcher(b);
        if (m.find()) return m.group();
        return "";
    }
    private static String kgStream(String id) throws Exception {
        return kgStreamFor(sSource, id);
    }

    private static String kgStreamFor(int src, String id) throws Exception {
        final String hash = id.toLowerCase();
        final String token = kgTokenFor(src);
        final String uid = kgUidFor(src);
        String err = "";
        if (!token.isEmpty()) {
            String appid = src == 0 ? "3116" : "1005";
            String clientver = src == 0 ? "11440" : "20489";
            String signSalt = src == 0
                    ? "185672dd44712f60bb1736df5a377e82" : "57ae12eb6890223e355ccfcb74edf70d";
            String andSalt = src == 0
                    ? "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA" : "OIlwieks28dk2k092lksi2UIkp";
            TreeMap<String, String> p = new TreeMap<>();
            p.put("album_id", "0");
            p.put("area_code", "1");
            p.put("hash", hash);
            p.put("ssa_flag", "is_fromtrack");
            p.put("version", "11430");
            p.put("page_id", src == 0 ? "967177915" : "151369488");
            p.put("quality", "128");
            p.put("album_audio_id", "0");
            p.put("behavior", "play");
            p.put("pid", src == 0 ? "411" : "2");
            p.put("cmd", "26");
            p.put("pidversion", "3001");
            p.put("IsFreePart", "0");
            p.put("ppage_id", src == 0 ? "356753938,823673182,967485191"
                    : "463467626,350369493,788954147");
            p.put("cdnBackup", "1");
            p.put("module", "");
            p.put("dfid", sKGDev.isEmpty() ? "-" : sKGDev);
            p.put("mid", sKGMid.isEmpty() ? "-" : sKGMid);
            p.put("uuid", "-");
            p.put("appid", appid);
            p.put("clientver", "11430");
            p.put("clienttime", String.valueOf(System.currentTimeMillis() / 1000));
            p.put("token", token);
            p.put("userid", uid);
            p.put("key", md5Hex(hash + signSalt + appid + (sKGMid.isEmpty() ? "-" : sKGMid) + uid));
            StringBuilder joined = new StringBuilder();
            for (Map.Entry<String, String> e : p.entrySet()) joined.append(e.getKey()).append('=').append(e.getValue());
            p.put("signature", md5Hex(andSalt + joined + andSalt));
            StringBuilder q = new StringBuilder();
            for (Map.Entry<String, String> e : p.entrySet()) {
                if (q.length() > 0) q.append('&');
                q.append(java.net.URLEncoder.encode(e.getKey(), "UTF-8")).append('=')
                        .append(java.net.URLEncoder.encode(e.getValue(), "UTF-8"));
            }
            String headers = "User-Agent: Android15-1070-11083-46-0-DiscoveryDRADProtocol-wifi"
                    + "\\nx-router: trackercdn.kugou.com\\ndfid: " + p.get("dfid")
                    + "\\nmid: " + p.get("mid") + "\\nclienttime: " + p.get("clienttime")
                    + "\\nkg-rc: 1\\nkg-thash: 5d816a0\\nkg-rec: 1"
                    + "\\nkg-rf: B9EDA08A64250DEFFBCADDEE00F8F25F"
                    + "\\nCookie: token=" + token + "; userid=" + uid + "; dfid=" + p.get("dfid")
                    + "; mid=" + p.get("mid");
            try {
                String body = http("GET", "https://gateway.kugou.com/v5/url?" + q, headers, null);
                String url = regexUrl(body);
                if (!url.isEmpty()) return url;
                err = "v5 status=" + new JSONObject(body).optInt("status", -1);
                Log.i("ImmerseKg", "v5 no-url src=" + src + " " + err + " body=" + body.substring(0, Math.min(300, body.length())));
            } catch (Throwable t) {
                err = t.getMessage();
                Log.i("ImmerseKg", "v5 HTTP/src=" + src + " err=" + err);
            }
            try {
                JSONObject info = new JSONObject(http("GET",
                        "https://m.kugou.com/app/i/getSongInfo.php?cmd=playInfo&hash=" + hash + "&from=mkugou",
                        "User-Agent: " + kua() + "\\nReferer: https://m.kugou.com/\\nCookie: token="
                                + token + "; userid=" + uid, null));
                String url = val(info, "url");
                if (url.startsWith("http")) return url;
            } catch (Throwable ignored) {}
        }
        if (token.isEmpty()) throw new Exception("酷狗必须登录后才能取直链");
        throw new Exception("酷狗取直链失败" + (err.isEmpty() ? "" : "：" + err));
    }

    private static void setDisplay(Page p) {
        DT.clear(); DA.clear(); DB.clear(); DP.clear();
        if (p != null) {
            DT.addAll(p.t); DA.addAll(p.a); DB.addAll(p.b); DP.addAll(p.p);
        }
        pushList();
    }

    private static Page currentPage() {
        Page p = new Page();
        p.t.addAll(DT); p.a.addAll(DA); p.b.addAll(DB); p.p.addAll(DP);
        return p;
    }

    private static String[] recTabsForSource(int src) {
        if (src == 3) return new String[]{"本地"};
        // 0 概念 / 1 酷狗 / 2 网易云 / 4 QQ 都接入了每日推荐、猜你喜欢、热歌榜。
        return new String[]{"每日推荐", "猜你喜欢", "热歌榜"};
    }

    private static int defaultRecTab(int src) {
        if (src == 4) return qqLogged() ? 0 : 1; // 未登录 QQ 时每日推荐不可用，退猜你喜欢
        return 0;
    }

    private static Page recPageFor(int src, int tab) throws Exception {
        if (src == 2) {
            if (tab == 0) return neDaily();
            if (tab == 1) return neGuess();
            return neRank();
        }
        if (src == 4) {
            if (tab == 0) return qqDaily();
            if (tab == 1) return qqGuess();
            return qqRank();
        }
        if (src == 0 || src == 1) {
            if (tab == 0) return kgDaily(src);
            if (tab == 1) return kgGuess(src);
            return kgRank(src);
        }
        return new Page();
    }

    private static int beginListLoading() {
        final int token = ++sListLoadingSeq;
        try { UiShell.setListLoading(true); } catch (Throwable ignored) {}
        return token;
    }

    private static void endListLoading(int token) {
        if (token != sListLoadingSeq) return;
        try { UiShell.setListLoading(false); } catch (Throwable ignored) {}
    }

    private static void cancelListLoading() {
        sListLoadingSeq++;
        try { UiShell.setListLoading(false); } catch (Throwable ignored) {}
    }

    private static void loadRecTabAsync(final int src, final int tab) {
        final int seq = ++sLoadSeq;
        if (src == 3) return;
        final int loadingToken = sTab == 1 ? beginListLoading() : -1;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final Page page = recPageFor(src, tab);
                    sMain.post(new Runnable() {
                        @Override public void run() {
                            if (loadingToken >= 0) endListLoading(loadingToken);
                            if (seq != sLoadSeq || sSource != src || sRecTabBySrc[src] != tab) return;
                            sRankPage = page;
                            if (sTab == 1) setDisplay(page);
                            if (page.t.isEmpty()) toast("该推荐暂无内容");
                        }
                    });
                } catch (final Throwable t) {
                    sMain.post(new Runnable() {
                        @Override public void run() {
                            if (loadingToken >= 0) endListLoading(loadingToken);
                            if (seq != sLoadSeq || sSource != src || sRecTabBySrc[src] != tab) return;
                            if (sTab == 1) {
                                DT.clear(); DA.clear(); DB.clear(); DP.clear();
                                pushList();
                            }
                            toast("加载失败: " + t.getMessage());
                        }
                    });
                }
            }
        }).start();
    }

    private static void applySourceAsync(final int src) {
        final int seq = ++sLoadSeq;
        cancelListLoading();
        // 只清"正在浏览的列表"；播放队列 T/A/B/P、当前曲目 sIndex 与播放器保持不动，
        // 切源只切音乐库，不打断正在播放的歌。
        DT.clear(); DA.clear(); DB.clear(); DP.clear();
        pushList(); updateControls(); applyState();
        if (src != 3) {
            loadRecTabAsync(src, Math.max(0, Math.min(2, sRecTabBySrc[src])));
            if (sTab == 3) loadPlaylistsAsync(src);
        }
    }

    private static void doSearchAsync(final String q) {
        final int src = sSource;
        final int seq = ++sLoadSeq;
        if (src == 3) { sKeyword = q; filterAll(); return; }
        final int loadingToken = sTab == 0 ? beginListLoading() : -1;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final Page page = src == 4 ? qqSearch(q) : src == 2 ? neSearch(q) : kgSearch(q);
                    sMain.post(new Runnable() {
                        @Override public void run() {
                            if (loadingToken >= 0) endListLoading(loadingToken);
                            if (seq == sLoadSeq && sSource == src) {
                                sSearchPage = page;
                                if (sTab == 0) setDisplay(page);
                                if (page.t.isEmpty()) toast("没有搜索结果");
                            }
                        }
                    });
                } catch (Throwable t) {
                    sMain.post(new Runnable() {
                        @Override public void run() {
                            if (loadingToken >= 0) endListLoading(loadingToken);
                            if (seq == sLoadSeq && sSource == src) toast("搜索失败: " + t.getMessage());
                        }
                    });
                }
            }
        }).start();
    }

    private static Map<String, String> headersOf(String raw) {
        Map<String, String> m = new HashMap<>();
        if (raw == null) return m;
        for (String line : raw.split("\\\\n")) {
            int k = line.indexOf(':');
            if (k > 0) m.put(line.substring(0, k).trim(), line.substring(k + 1).trim());
        }
        return m;
    }

    private static void playRemote(final String url, final String headers) {
        MediaPlayer old = sPlayer;
        sPlayer = null;
        if (old != null) { try { old.release(); } catch (Throwable ignored) {} }
        sPos = 0; sDur = 0; sPrepared = false; sPlaying = false;
        try {
            final MediaPlayer mp = new MediaPlayer();
            sPlayer = mp;
            mp.setAudioStreamType(AudioManager.STREAM_MUSIC);
            mp.setDataSource(sActivity, Uri.parse(url), headersOf(headers));
            mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override public void onPrepared(MediaPlayer p) {
                    sPrepared = true; sDur = p.getDuration();
                    try { applyPlayerVolume(p); } catch (Throwable ignored) {}
                    p.start(); sPlaying = true; applyState();
                }
            });
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override public void onCompletion(MediaPlayer p) { sPlaying = false; next(true); }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override public boolean onError(MediaPlayer p, int what, int extra) {
                    sPlaying = false; sPrepared = false; toast("播放失败: " + what + "/" + extra); applyState(); return true;
                }
            });
            mp.prepareAsync();
        } catch (Throwable t) {
            toast("播放异常: " + t); sPlaying = false; sPrepared = false; applyState();
        }
    }

    private static void playOnline(final int idx) {
        if (idx < 0 || idx >= P.size()) return;
        // 当前播放队列 T 的来源是 sQueueSource（不是正在浏览的 sSource）：
        // 切源不断播后，播放/下一首仍应按 T 自己的源取流。
        playSourceTrack(sQueueSource, idx, P.get(idx));
    }

    /**
     * 按"这首曲目自己的源"播放：普通播放传 sSource；命名队列传 token 里的源。
     * 取流线程用序号 sPlaySeq 失效旧请求，避免切歌/切源后迟到的 URL 抢播。
     */
    private static void playSourceTrack(final int src, final int idx, final String id) {
        if (id == null || id.isEmpty()) return;
        sPlaySrc = src;
        sPlayId = id;
        final int seq = ++sPlaySeq;
        sIndex = idx;
        sPos = 0; sDur = 0; sPrepared = false; sPlaying = false;
        UiShell.setCover("");
        UiShell.setTrackSource(code(src));
        loadCoverAsync(src, id);
        loadLyricsAsync(src, id, idx, idx < T.size() ? T.get(idx) : "", idx < A.size() ? A.get(idx) : "");
        applyState();
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final String url = src == 4 ? qqStream(id)
                            : src == 2 ? neStream(id) : kgStreamFor(src, id);
                    final String hs = src == 4 ? qqH() : src == 2 ? neH() : kgH();
                    sMain.post(new Runnable() {
                        @Override public void run() {
                            if (seq == sPlaySeq) playRemote(url, hs);
                        }
                    });
                } catch (final Throwable t) {
                    sMain.post(new Runnable() {
                        @Override public void run() {
                            if (seq != sPlaySeq) return;
                            toast("取地址失败: " + t.getMessage());
                            sPlaying = false; applyState();
                        }
                    });
                }
            }
        }).start();
    }

    private static void setSource(int src) {
        // 切源不断播：只切换"音乐库浏览源"，当前播放器、队列 T/A/B/P、sIndex、
        // 歌词/封面与来源 tag 全部保留（播放按 sPlaySrc 独立取流）。
        sSource = Math.max(0, Math.min(4, src));
        cancelListLoading();
        sKeyword = "";
        sSort = 0;
        sLoadSeq++;
        sQueueView = false;
        sFavPlaylistOpen = false;
        sPlaylists.clear(); sPlaylistIds.clear();
        UiShell.setPlaylists(new String[0], 0);
        DT.clear(); DA.clear(); DB.clear(); DP.clear();
        sRankPage = null; sSearchPage = null;
        pushList();
        if (sPlayId == null || sPlayId.isEmpty()) {
            UiShell.setTrackSource(code(sSource));
        } else {
            UiShell.setTrackSource(code(sPlaySrc));
        }
        final String[] recTabs = recTabsForSource(sSource);
        int recTab = sRecTabBySrc[sSource];
        if (recTab < 0 || recTab >= recTabs.length) recTab = defaultRecTab(sSource);
        sRecTabBySrc[sSource] = recTab;
        UiShell.setRecTabs(recTabs, recTab);
        pushAccounts();
        ALL_T.clear(); ALL_A.clear(); ALL_B.clear(); ALL_P.clear();
        if (sSource == 3) {
            scanLocal();
            sRankPage = currentPage();
            if (sTab == 1) setDisplay(sRankPage);
            else if (sTab == 3) loadPlaylistsAsync(sSource);
            updateControls();
            applyState();
        } else {
            applySourceAsync(sSource);
        }
        saveUiConfig();
    }

    private static void scanLocal() {
        // 用户要求：本地音源改为公共 Music 目录；不存在时由模组自己创建，
        // 避免依赖外部文件管理器先建目录导致权限/路径不可见。
        File root = new File("/storage/emulated/0/Music");
        if (!root.exists()) {
            try { root.mkdirs(); } catch (Throwable ignored) {}
        }
        ArrayList<File> dirs = new ArrayList<>();
        dirs.add(root);
        int count = 0;
        while (!dirs.isEmpty() && count < 1000) {
            File d = dirs.remove(0);
            File[] fs = d.listFiles();
            if (fs == null) continue;
            for (File f : fs) {
                if (count >= 1000) break;
                if (f.isDirectory()) {
                    if (!f.getName().startsWith(".")) dirs.add(f);
                } else if (f.isFile() && audio(f.getName())) {
                    String n = f.getName();
                    int dot = n.lastIndexOf('.');
                    String title = dot > 0 ? n.substring(0, dot) : n;
                    ALL_T.add(title); ALL_A.add(""); ALL_B.add(""); ALL_P.add(f.getAbsolutePath());
                    count++;
                }
            }
        }
        DT.clear(); DA.clear(); DB.clear(); DP.clear();
        DT.addAll(ALL_T); DA.addAll(ALL_A); DB.addAll(ALL_B); DP.addAll(ALL_P);
    }
    private static boolean audio(String n) {
        n = n.toLowerCase();
        return n.endsWith(".mp3") || n.endsWith(".flac") || n.endsWith(".m4a")
                || n.endsWith(".aac") || n.endsWith(".ogg") || n.endsWith(".opus") || n.endsWith(".wav");
    }

    /** 某行音源缩写：token x<src>:id 优先，否则用列表默认源。 */
    private static String rowSourceCode(String p, int fallbackSrc) {
        if (p != null && p.length() > 3 && p.charAt(0) == 'x' && p.charAt(2) == ':') {
            final int src = p.charAt(1) - '0';
            if (src == 0 || src == 1 || src == 2 || src == 3 || src == 4) return code(src);
        }
        return code(fallbackSrc);
    }

    private static void pushList() {
        ArrayList<String> t = sQueueView ? T : DT;
        ArrayList<String> a = sQueueView ? A : DA;
        ArrayList<String> b = sQueueView ? B : DB;
        final ArrayList<String> ps = sQueueView ? P : DP;
        final int fallback = sQueueView ? sQueueSource : sSource;
        final String[] srcCodes = new String[t.size()];
        final String[] statuses = new String[t.size()];
        for (int i = 0; i < srcCodes.length; i++) {
            final String tok = i < ps.size() ? ps.get(i) : "";
            srcCodes[i] = rowSourceCode(tok, fallback);
            statuses[i] = rowStatus(tok, fallback);
        }
        UiShell.setTrackList(t.toArray(new String[0]), a.toArray(new String[0]), b.toArray(new String[0]));
        UiShell.setRowSources(srcCodes);
        UiShell.setRowStatuses(statuses);
        final StringBuilder favs = new StringBuilder();
        for (int i = 0; i < t.size(); i++) {
            final String loc = i < ps.size() ? ps.get(i) : "";
            int fsrc = fallback;
            String fid = loc == null ? "" : loc;
            if (fid.length() > 3 && fid.charAt(0) == 'x' && fid.charAt(2) == ':') {
                final int ts = fid.charAt(1) - '0';
                if (ts >= 0 && ts <= 4) { fsrc = ts; fid = fid.substring(3); }
            }
            favs.append(sFavIds.contains(fsrc + ":" + fid) ? '1' : '0');
        }
        UiShell.setRowFavs(favs.toString());
    }

    private static void updateControls() {
        UiShell.setControls(0, sLoop ? 1 : 0, sVolume, sPlayMode,
                sAutoPlay ? 1 : 0, sContinue ? 1 : 0, sSource, sAlpha,
                sQueueView ? 1 : 0, sReverb ? 1 : 0, sUpload ? 1 : 0,
                sMiniOff ? 1 : 0, sEnglish ? 1 : 0);
    }

    private static void applyState() {
        final String title = sIndex >= 0 && sIndex < T.size() ? T.get(sIndex) : "未播放";
        final String artist = sIndex >= 0 && sIndex < A.size() ? A.get(sIndex) : "";
        final int pct = sDur > 0 ? Math.min(100, Math.round(100f * sPos / sDur)) : 0;
        try {
            UiShell.applyNativeState(title, artist, Boolean.valueOf(sPlaying),
                    Integer.valueOf(pct), Integer.valueOf(sIndex), null,
                    Boolean.valueOf(sLoop), Integer.valueOf(sPos / 1000),
                    Integer.valueOf(sDur / 1000));
        } catch (Throwable ignored) {}
        favQueryIfChanged();
    }

    private static void playIndex(int idx) {
        if (idx < 0 || idx >= P.size()) return;
        final String token = P.get(idx);
        // 命名队列的条目编码为 x<src>:<原始 id>；按条目自己的源取流。
        if (token != null && token.length() > 3 && token.charAt(0) == 'x'
                && token.charAt(2) == ':') {
            final int src = token.charAt(1) - '0';
            if (src == 3) {
                final String realPath = token.substring(3);
                if (!realPath.isEmpty()) {
                    playLocalTrack(idx, realPath);
                    return;
                }
            }
            if (src == 0 || src == 1 || src == 2 || src == 4) {
                final String realId = token.substring(3);
                if (!realId.isEmpty()) {
                    playSourceTrack(src, idx, realId);
                    return;
                }
            }
        }
        final int entrySrc = sQueueSource;
        if (entrySrc != 3) {
            playSourceTrack(entrySrc, idx, P.get(idx));
            return;
        }
        playLocalTrack(idx, P.get(idx));
    }

    /** 本地文件播放（普通本地列表 / 命名队列里的 x3:path token 都走这里）。 */
    private static void playLocalTrack(int idx, String path) {
        sPlaySrc = 3;
        sPlayId = path;
        sPlaySeq++;
        sIndex = idx;
        sPos = 0;
        sDur = 0;
        sPrepared = false;
        sPlaying = false;
        UiShell.setCover("");
        UiShell.setTrackSource(code(3));
        loadCoverAsync(3, path);
        loadLyricsAsync(3, path, idx, idx < T.size() ? T.get(idx) : "", idx < A.size() ? A.get(idx) : "");
        if (sPlayer != null) {
            try { sPlayer.release(); } catch (Throwable ignored) {}
            sPlayer = null;
        }
        try {
            final MediaPlayer mp = new MediaPlayer();
            sPlayer = mp;
            mp.setAudioStreamType(AudioManager.STREAM_MUSIC);
            mp.setDataSource(path);
            mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override public void onPrepared(MediaPlayer p) {
                    sPrepared = true;
                    sDur = p.getDuration();
                    try { applyPlayerVolume(p); } catch (Throwable ignored) {}
                    p.start();
                    sPlaying = true;
                    applyState();
                }
            });
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override public void onCompletion(MediaPlayer p) {
                    sPlaying = false;
                    next(true);
                }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override public boolean onError(MediaPlayer p, int what, int extra) {
                    sPlaying = false;
                    sPrepared = false;
                    toast("播放失败: " + what + "/" + extra);
                    applyState();
                    return true;
                }
            });
            mp.prepareAsync();
            applyState();
        } catch (Throwable t) {
            toast("播放异常: " + t);
            sPlaying = false;
            applyState();
        }
    }

    // ── 命名队列（用户自建队列）操作 ──
    private static QTrack queueTrackFromDisplay(int idx) {
        if (idx < 0 || idx >= DT.size()) return null;
        String loc = idx < DP.size() ? DP.get(idx) : "";
        int src = sSource;
        if (loc != null && loc.length() > 3 && loc.charAt(0) == 'x' && loc.charAt(2) == ':') {
            final int ts = loc.charAt(1) - '0';
            if (ts >= 0 && ts <= 4) {
                src = ts;
                loc = loc.substring(3);
            }
        }
        if (loc == null || loc.isEmpty()) return null;
        final String qst = rowStatus(idx < DP.size() ? DP.get(idx) : "", src);
        String qcv = sCoverUrls.get(src + "|" + loc);
        if (qcv == null) qcv = "";
        if (src == 3) qcv = localCoverFile(loc);
        return new QTrack(DT.get(idx), idx < DA.size() ? DA.get(idx) : "",
                idx < DB.size() ? DB.get(idx) : "", loc, src, qst, qcv);
    }

    private static NamedQueue findQueue(String name) {
        for (NamedQueue q : sNamedQueues) {
            if (q.name.equals(name)) return q;
        }
        return null;
    }

    private static boolean queueTrackNeedsResolve(QTrack t) {
        if (t == null) return false;
        if (t.resolved) return false;
        if (t.title.isEmpty() || t.cover.isEmpty()) return true;
        return t.title.contains(" - ");
    }

    private static void resolveQueueTrack(QTrack t) {
        if (t == null) return;
        if (t.cover.isEmpty() && t.src == 3) {
            t.cover = localCoverFile(t.locator);
        } else if (t.src == 0 || t.src == 1) {
            try {
                JSONObject info = new JSONObject(http("GET",
                        "https://m.kugou.com/app/i/getSongInfo.php?cmd=playInfo&hash="
                                + java.net.URLEncoder.encode(t.locator, "UTF-8") + "&from=mkugou",
                        kgH(), null));
                String sn = val(info, "songName");
                if (!sn.isEmpty()) t.title = sn;
                String sa = val(info, "singerName");
                if (!sa.isEmpty()) t.artist = sa;
                String al = val(info, "album_name");
                if (!al.isEmpty()) t.album = al;
                String cv = val(info, "album_img");
                if (cv.isEmpty()) cv = val(info, "imgUrl");
                if (!cv.isEmpty()) {
                    rememberCover(t.src, t.locator, cv);
                    String norm = sCoverUrls.get(t.src + "|" + t.locator);
                    if (norm != null && !norm.isEmpty()) t.cover = norm;
                }
            } catch (Throwable ignored) {}
        } else if (t.src == 2) {
            try {
                JSONObject j = new JSONObject(http("GET",
                        "https://music.163.com/api/song/detail?ids="
                                + java.net.URLEncoder.encode("[" + t.locator + "]", "UTF-8"),
                        neH(), null));
                JSONArray songs = j.optJSONArray("songs");
                JSONObject s0 = songs == null ? null : songs.optJSONObject(0);
                if (s0 != null) {
                    String sn = val(s0, "name");
                    if (!sn.isEmpty()) t.title = sn;
                    String sa = artistOf(s0);
                    if (!sa.isEmpty()) t.artist = sa;
                    JSONObject al = s0.optJSONObject("album");
                    if (al == null) al = s0.optJSONObject("al");
                    if (al != null) {
                        String an = val(al, "name");
                        if (!an.isEmpty()) t.album = an;
                        String pic = val(al, "picUrl");
                        if (!pic.isEmpty()) {
                            rememberCover(t.src, t.locator, pic);
                            String norm = sCoverUrls.get(t.src + "|" + t.locator);
                            if (norm != null && !norm.isEmpty()) t.cover = norm;
                        }
                    }
                }
            } catch (Throwable ignored) {}
        } else if (t.src == 4) {
            try {
                JSONObject j = new JSONObject(http("GET",
                        "https://c.y.qq.com/v8/fcg-bin/fcg_play_single_song.fcg?songmid="
                                + java.net.URLEncoder.encode(t.locator, "UTF-8")
                                + "&format=json&platform=yqq",
                        qqH(), null));
                JSONArray data = j.optJSONArray("data");
                JSONObject s0 = data == null ? null : data.optJSONObject(0);
                if (s0 != null) {
                    String sn = val(s0, "name");
                    if (!sn.isEmpty()) t.title = sn;
                    String sa = artistOf(s0);
                    if (!sa.isEmpty()) t.artist = sa;
                    JSONObject al = s0.optJSONObject("album");
                    if (al != null) {
                        String an = val(al, "name");
                        if (!an.isEmpty()) t.album = an;
                        String am = val(al, "mid");
                        if (!am.isEmpty()) {
                            rememberCover(t.src, t.locator,
                                    "https://y.gtimg.cn/music/photo_new/T002R300x300M000" + am + ".jpg");
                            String norm = sCoverUrls.get(t.src + "|" + t.locator);
                            if (norm != null && !norm.isEmpty()) t.cover = norm;
                        }
                    }
                }
            } catch (Throwable ignored) {}
        }
        t.resolved = true;
    }

    // ── 收藏写入服务器（按曲目自己的源；本地源没有账号收藏）──
    private static String neFavListId() {
        try {
            long uid = 0;
            try { uid = neUid(); } catch (Throwable ignored) {}
            final JSONObject j = new JSONObject(http("GET",
                    "https://music.163.com/api/user/playlist?uid=" + uid + "&limit=100&offset=0",
                    neH(), null));
            final JSONArray list = j.optJSONArray("playlist");
            if (list != null) {
                for (int i = 0; i < list.length(); i++) {
                    final JSONObject p = list.optJSONObject(i);
                    if (p != null && p.optInt("specialType", 0) == 5) {
                        return String.valueOf(p.optLong("id"));
                    }
                }
            }
        } catch (Throwable ignored) {}
        return "";
    }

    private static boolean neIsFav(String id) {
        final String fav = neFavListId();
        if (fav.isEmpty() || id == null || id.isEmpty()) return false;
        try {
            final JSONObject j = new JSONObject(http("GET",
                    "https://music.163.com/api/v6/playlist/detail?id=" + fav + "&n=1000&s=0",
                    neH(), null));
            final JSONObject pl = j.optJSONObject("playlist");
            if (pl == null) return false;
            final JSONArray ids = pl.optJSONArray("trackIds");
            if (ids != null) {
                for (int i = 0; i < ids.length(); i++) {
                    final JSONObject o = ids.optJSONObject(i);
                    if (o != null && id.equals(String.valueOf(o.optLong("id")))) return true;
                }
            }
            final JSONArray tr = pl.optJSONArray("tracks");
            if (tr != null) {
                for (int i = 0; i < tr.length(); i++) {
                    final JSONObject o = tr.optJSONObject(i);
                    if (o != null && id.equals(String.valueOf(o.optLong("id")))) return true;
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private static boolean neSetFav(String id, boolean like) {
        // /api/radio/like 会触发网络环境风控（-460），改用已验证的
        // 我喜欢歌单 manipulate/tracks（add/del，带 CSRF）。
        try {
            final String pid = neFavListId();
            if (pid.isEmpty()) return false;
            final String csrf = ckGet(sNECookie, "__csrf");
            final String body = "op=" + (like ? "add" : "del") + "&pid=" + pid
                    + "&trackIds=" + java.net.URLEncoder.encode("[" + id + "]", "UTF-8")
                    + "&csrf_token=" + java.net.URLEncoder.encode(csrf, "UTF-8");
            final JSONObject j = new JSONObject(http("POST",
                    "https://music.163.com/api/playlist/manipulate/tracks",
                    neH() + "\\nContent-Type: application/x-www-form-urlencoded", body));
            return j.optInt("code", -1) == 200;
        } catch (Throwable ignored) {}
        return false;
    }

    private static String kgFavListId(int src) {
        try {
            final String token = kgTokenFor(src);
            final String uid = kgUidFor(src);
            if (token.isEmpty()) return "";
            final TreeMap<String, String> p = kgParams(src == 0 ? 3116 : 1005,
                    src == 0 ? 11440 : 20489);
            p.put("token", token);
            p.put("userid", uid);
            p.put("plat", "1");
            final String body = "{\"userid\":" + (uid.isEmpty() ? "0" : uid)
                    + ",\"token\":\"" + esc(token)
                    + "\",\"total_ver\":979,\"type\":2,\"page\":1,\"pagesize\":30}";
            final JSONObject j = new JSONObject(kgRequest(src, "POST", "/v7/get_all_list", p, body,
                    "cloudlist.service.kugou.com"));
            final JSONObject data = j.optJSONObject("data");
            final JSONArray list = firstArray(data, "info", "list", "cloud_list");
            if (list != null) {
                for (int i = 0; i < list.length(); i++) {
                    final JSONObject it = list.optJSONObject(i);
                    if (it == null) continue;
                    String name = val(it, "name");
                    if (name.isEmpty()) name = val(it, "listname");
                    if (name.isEmpty()) name = val(it, "title");
                    if (name.contains("喜欢")) {
                        // 写接口用数字 listid；global_collection_id 是读取旧接口用的 ID。
                        String id = val(it, "listid");
                        if (id.isEmpty()) id = val(it, "global_collection_id");
                        return id;
                    }
                }
            }
        } catch (Throwable ignored) {}
        return "";
    }

    private static JSONArray kgFavTracks(int src, String listId) {
        try {
            final String token = kgTokenFor(src);
            final String uid = kgUidFor(src);
            if (token.isEmpty() || listId.isEmpty()) return null;
            final TreeMap<String, String> p = kgParams(src == 0 ? 3116 : 1005,
                    src == 0 ? 11440 : 20489);
            p.put("token", token);
            p.put("userid", uid);
            p.put("plat", "1");
            final JSONObject body = new JSONObject();
            body.put("listid", parseInt(listId));
            body.put("userid", parseInt(uid));
            body.put("type", 0);
            body.put("page", 1);
            body.put("pagesize", 300);
            body.put("area_code", 1);
            body.put("allplatform", 1);
            body.put("show_cover", 1);
            body.put("token", token);
            final JSONObject j = new JSONObject(kgRequest(src, "POST",
                    "/v4/get_list_all_file_v3", p, body.toString(),
                    "cloudlist.service.kugou.com"));
            final JSONObject data = j.optJSONObject("data");
            return firstArray(data, "info", "songs", "list");
        } catch (Throwable ignored) {}
        return null;
    }

    private static String kgFavFileId(int src, String listId, String hash) {
        try {
            final JSONArray list = kgFavTracks(src, listId);
            if (list == null) return "";
            for (int i = 0; i < list.length(); i++) {
                final JSONObject s = list.optJSONObject(i);
                if (s == null) continue;
                final String h = val(s, "hash").toLowerCase();
                if (h.equalsIgnoreCase(hash)) {
                    String fid = val(s, "fileid");
                    if (fid.isEmpty()) fid = val(s, "file_id");
                    return fid;
                }
            }
        } catch (Throwable ignored) {}
        return "";
    }

    private static boolean kgSetFav(int src, String hash, boolean like) {
        try {
            final String listId = kgFavListId(src);
            if (listId.isEmpty() || hash == null || hash.isEmpty()) return false;
            final String token = kgTokenFor(src);
            final String uid = kgUidFor(src);
            final TreeMap<String, String> p = kgParams(src == 0 ? 3116 : 1005,
                    src == 0 ? 11440 : 20489);
            p.put("token", token);
            p.put("userid", uid);
            p.put("listid", listId);
            p.put("last_time", String.valueOf(System.currentTimeMillis() / 1000L));
            p.put("last_area", "gztx");
            int st = -1;
            if (like) {
                // 加歌必须用 data=[{name,hash,album_id,mixsongid}]；
                // 旧实现从「我喜欢」里反查 fileid 只适用于删除，添加必失败。
                final JSONObject info = new JSONObject(http("GET",
                        "https://m.kugou.com/app/i/getSongInfo.php?cmd=playInfo&hash="
                                + java.net.URLEncoder.encode(hash, "UTF-8") + "&from=mkugou",
                        kgH(), null));
                String name = val(info, "songName");
                if (name.isEmpty()) name = val(info, "fileName");
                if (name.isEmpty()) name = hash;
                String album = val(info, "albumid");
                if (album.isEmpty()) album = val(info, "req_albumid");
                String mix = val(info, "album_audio_id");
                if (mix.isEmpty()) mix = val(info, "audio_id");
                final JSONObject item = new JSONObject();
                item.put("number", 1);
                item.put("name", name);
                item.put("hash", hash);
                item.put("size", 0);
                item.put("sort", 0);
                item.put("timelen", 0);
                item.put("bitrate", 0);
                item.put("album_id", parseInt(album));
                item.put("mixsongid", parseInt(mix));
                final JSONArray data = new JSONArray();
                data.put(item);
                final JSONObject body = new JSONObject();
                body.put("userid", parseInt(uid));
                body.put("token", token);
                body.put("listid", listId);
                body.put("list_ver", 0);
                body.put("type", 0);
                body.put("slow_upload", 1);
                body.put("scene", "false;null");
                body.put("data", data);
                final JSONObject j = new JSONObject(kgRequest(src, "POST",
                        "/cloudlist.service/v6/add_song", p, body.toString(), ""));
                st = j.optInt("status", -1);
                if (st != 1) {
                    final JSONObject d = j.optJSONObject("data");
                    if (d != null) st = d.optInt("status", st);
                }
            } else {
                final String fileId = kgFavFileId(src, listId, hash);
                if (fileId.isEmpty()) return false;
                final JSONObject item = new JSONObject();
                item.put("fileid", parseInt(fileId));
                final JSONArray data = new JSONArray();
                data.put(item);
                final JSONObject body = new JSONObject();
                body.put("userid", parseInt(uid));
                body.put("token", token);
                body.put("listid", listId);
                body.put("list_ver", 0);
                body.put("type", 0);
                body.put("data", data);
                final JSONObject j = new JSONObject(kgRequest(src, "POST",
                        "/v4/delete_songs", p, body.toString(),
                        "cloudlist.service.kugou.com"));
                st = j.optInt("status", -1);
                if (st != 1) {
                    final JSONObject d = j.optJSONObject("data");
                    if (d != null) st = d.optInt("status", st);
                }
            }
            return st == 1;
        } catch (Throwable ignored) {}
        return false;
    }

    private static boolean kgIsFav(int src, String hash) {
        if (hash == null || hash.isEmpty()) return false;
        final String listId = kgFavListId(src);
        if (listId.isEmpty()) return false;
        final JSONArray list = kgFavTracks(src, listId);
        if (list == null) return false;
        for (int i = 0; i < list.length(); i++) {
            final JSONObject s = list.optJSONObject(i);
            if (s == null) continue;
            final String h = val(s, "hash");
            if (h.equalsIgnoreCase(hash)) return true;
        }
        return false;
    }

    private static final int[] QQ_SIGN_SCRAMBLE = {89, 39, 179, 150, 218, 82, 58, 252, 177, 52,
            186, 123, 120, 64, 242, 133, 143, 161, 121, 179};
    private static final int[] QQ_SIGN_P1 = {6, 7, 2, 3, 12, 13, 34, 35};
    private static final int[] QQ_SIGN_P2 = {32, 33, 24, 25, 16, 17, 10, 11};
    private static final byte[] QQ_AG_REQ_KEY = {(byte) 0xbd, 0x30, 0x5f, 0x10, (byte) 0xd0,
            (byte) 0xff, 0x74, (byte) 0xb6, (byte) 0xef, 0x54, (byte) 0xda, (byte) 0xb8,
            0x35, (byte) 0xb5, (byte) 0xe1, (byte) 0xcf};
    private static final byte[] QQ_AG_RESP_KEY = {0x7a, 0x3f, (byte) 0x8c, 0x1d, 0x5e,
            (byte) 0x9b, 0x2f, 0x0a, 0x6c, 0x4d, 0x7e, (byte) 0x8b, 0x1f, 0x3a,
            0x5c, (byte) 0x9d, 0x0e, 0x2b, 0x6f, 0x4a, (byte) 0x81};

    private static String qqKey() {
        String k = ckGet(sQQCookie, "qqmusic_key");
        if (k.isEmpty()) k = ckGet(sQQCookie, "qm_keyst");
        if (k.isEmpty()) k = ckGet(sQQCookie, "music_key");
        return k;
    }

    private static long qqGtk() {
        long h = 5381;
        final String s = qqKey();
        for (int i = 0; i < s.length(); i++) h = (h * 33 + s.charAt(i)) & 0xFFFFFFFFL;
        return h & 0x7FFFFFFFL;
    }

    private static String qqSign(String payload) {
        try {
            final java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-1");
            final byte[] sum = md.digest(payload.getBytes("UTF-8"));
            final StringBuilder hx = new StringBuilder();
            for (byte b : sum) hx.append(String.format("%02X", b));
            final String h = hx.toString();
            final StringBuilder sb = new StringBuilder("zzc");
            for (int i : QQ_SIGN_P1) sb.append(h.charAt(i));
            final byte[] part3 = new byte[20];
            for (int i = 0; i < QQ_SIGN_SCRAMBLE.length; i++) {
                final int b = Integer.parseInt(h.substring(i * 2, i * 2 + 2), 16);
                part3[i] = (byte) (QQ_SIGN_SCRAMBLE[i] ^ b);
            }
            String b64 = android.util.Base64.encodeToString(part3, android.util.Base64.NO_WRAP);
            b64 = b64.replace("\\", "").replace("/", "").replace("+", "").replace("=", "");
            sb.append(b64);
            for (int i : QQ_SIGN_P2) sb.append(h.charAt(i));
            return sb.toString().toLowerCase();
        } catch (Throwable t) {
            return "";
        }
    }

    private static String qqEnc(String plain) {
        try {
            final javax.crypto.Cipher c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding");
            final javax.crypto.spec.SecretKeySpec ks =
                    new javax.crypto.spec.SecretKeySpec(QQ_AG_REQ_KEY, "AES");
            final byte[] nonce = new byte[12];
            new java.security.SecureRandom().nextBytes(nonce);
            c.init(javax.crypto.Cipher.ENCRYPT_MODE, ks,
                    new javax.crypto.spec.GCMParameterSpec(128, nonce));
            final byte[] ct = c.doFinal(plain.getBytes("UTF-8"));
            final byte[] out = new byte[12 + ct.length];
            System.arraycopy(nonce, 0, out, 0, 12);
            System.arraycopy(ct, 0, out, 12, ct.length);
            return android.util.Base64.encodeToString(out, android.util.Base64.NO_WRAP);
        } catch (Throwable t) {
            return null;
        }
    }

    private static int qqSongId(String mid) {
        try {
            final JSONObject j = new JSONObject(http("GET",
                    "https://c.y.qq.com/v8/fcg-bin/fcg_play_single_song.fcg?songmid=" + mid
                            + "&format=json&platform=yqq&inCharset=utf8&outCharset=utf-8",
                    qqH(), null));
            final JSONArray d = j.optJSONArray("data");
            if (d != null && d.length() > 0) {
                final JSONObject o = d.optJSONObject(0);
                if (o != null) return (int) o.optLong("id", 0);
            }
        } catch (Throwable ignored) {}
        return 0;
    }

    private static boolean qqIsFav(String mid) {
        try {
            final String uin = ckGet(sQQCookie, "uin").replaceFirst("^[oO]", "");
            final long gtk = qqGtk();
            final JSONObject comm = new JSONObject();
            comm.put("cv", 4747474);
            comm.put("ct", 24);
            comm.put("format", "json");
            comm.put("inCharset", "utf-8");
            comm.put("outCharset", "utf-8");
            comm.put("notice", 0);
            comm.put("platform", "yqq.json");
            comm.put("needNewCode", 1);
            comm.put("uin", uin.isEmpty() ? "0" : uin);
            comm.put("g_tk_new_20200303", gtk);
            comm.put("g_tk", gtk);
            final JSONObject param = new JSONObject();
            final JSONArray mids = new JSONArray();
            mids.put(mid);
            param.put("v_songMid", mids);
            final JSONObject req1 = new JSONObject();
            req1.put("module", "music.musicasset.SongFavRead");
            req1.put("method", "IsSongFanByMid");
            req1.put("param", param);
            final JSONObject root = new JSONObject();
            root.put("comm", comm);
            root.put("req_1", req1);
            final JSONObject resp = new JSONObject(http("POST",
                    "https://u.y.qq.com/cgi-bin/musicu.fcg",
                    qqH() + "\\nContent-Type: application/json;charset=utf-8",
                    root.toString()));
            final JSONObject r1 = resp.optJSONObject("req_1");
            final JSONObject data = r1 == null ? null : r1.optJSONObject("data");
            final JSONObject fan = data == null ? null : data.optJSONObject("m_fan");
            return fan != null && fan.optBoolean(mid, false);
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean qqSetFav(String mid, boolean like) {
        try {
            final String uin = ckGet(sQQCookie, "uin").replaceFirst("^[oO]", "");
            if (uin.isEmpty() || qqKey().isEmpty()) return false;
            final int sid = qqSongId(mid);
            if (sid <= 0) return false;
            final long gtk = qqGtk();
            final JSONObject comm = new JSONObject();
            comm.put("cv", 4747474);
            comm.put("ct", 24);
            comm.put("format", "json");
            comm.put("inCharset", "utf-8");
            comm.put("outCharset", "utf-8");
            comm.put("notice", 0);
            comm.put("platform", "yqq.json");
            comm.put("needNewCode", 1);
            comm.put("uin", uin);
            comm.put("qq", uin);
            comm.put("authst", qqKey());
            comm.put("g_tk_new_20200303", gtk);
            comm.put("g_tk", gtk);
            final JSONObject info = new JSONObject();
            info.put("songType", 0);
            info.put("songId", sid);
            final JSONArray arr = new JSONArray();
            arr.put(info);
            final JSONObject param = new JSONObject();
            param.put("dirId", 201);
            param.put("v_songInfo", arr);
            final JSONObject req1 = new JSONObject();
            req1.put("module", "music.musicasset.PlaylistDetailWrite");
            req1.put("method", like ? "AddSonglist" : "DelSonglist");
            req1.put("param", param);
            final JSONObject root = new JSONObject();
            root.put("comm", comm);
            root.put("req_0", req1);
            final String payload = root.toString();
            final String body = qqEnc(payload);
            if (body == null) return false;
            final String url = "https://u6.y.qq.com/cgi-bin/musics.fcg?_=" + System.currentTimeMillis()
                    + "&encoding=ag-1&sign=" + qqSign(payload);
            final String hdr = "Accept: application/octet-stream\\nContent-Type: text/plain"
                    + "\\nOrigin: https://y.qq.com\\nReferer: https://y.qq.com/"
                    + "\\nUser-Agent: " + ua()
                    + (sQQCookie.isEmpty() ? "" : "\\nCookie: " + sQQCookie);
            final byte[] raw = httpBytes("POST", url, hdr, body);
            final byte[] out = new byte[raw.length];
            for (int i = 0; i < raw.length; i++) {
                out[i] = (byte) (raw[i] ^ QQ_AG_RESP_KEY[i % QQ_AG_RESP_KEY.length]);
            }
            final JSONObject resp = new JSONObject(new String(out, "UTF-8"));
            final JSONObject r1 = resp.optJSONObject("req_0");
            final int code = r1 == null ? -1 : r1.optInt("code", -1);
            int ret = 0;
            final JSONObject r1data = r1 == null ? null : r1.optJSONObject("data");
            if (r1data != null && r1data.has("retCode")) ret = r1data.optInt("retCode", 0);
            return code == 0 && ret == 0;
        } catch (Throwable t) {
            return false;
        }
    }

    private static void queryFavAsync(final int src, final String id) {
        if (id == null || id.isEmpty()) return;
        new Thread(new Runnable() {
            @Override public void run() {
                boolean fav = false;
                try {
                    if (src == 2) fav = neIsFav(id);
                    else if (src == 0 || src == 1) fav = kgIsFav(src, id);
                    else if (src == 4) fav = qqIsFav(id);
                } catch (Throwable ignored) {}
                final boolean f = fav;
                sMain.post(new Runnable() { @Override public void run() {
                    final String k = src + ":" + id;
                    if (f) sFavIds.add(k); else sFavIds.remove(k);
                    if (id.equals(sPlayId)) UiShell.setFavorited(f);
                }});
            }
        }).start();
    }

    private static void toggleFavAsync(final int src, final String id, final String title) {
        if (id == null || id.isEmpty()) { toast("这首歌没有 id，收藏不了"); return; }
        if (!loggedIn(src)) { toast("请先登录音源账号"); return; }
        new Thread(new Runnable() {
            @Override public void run() {
                boolean ok = false;
                boolean nowFav = false;
                try {
                    if (src == 2) {
                        final boolean cur = neIsFav(id);
                        ok = neSetFav(id, !cur);
                        nowFav = !cur;
                    } else if (src == 0 || src == 1) {
                        final boolean cur = kgIsFav(src, id);
                        ok = kgSetFav(src, id, !cur);
                        nowFav = !cur;
                    } else if (src == 4) {
                        final boolean cur = qqIsFav(id);
                        ok = qqSetFav(id, !cur);
                        nowFav = !cur;
                    }
                } catch (Throwable ignored) {}
                final boolean fok = ok;
                final boolean ffav = nowFav;
                sMain.post(new Runnable() { @Override public void run() {
                    if (fok) {
                        final String k = src + ":" + id;
                        if (ffav) sFavIds.add(k); else sFavIds.remove(k);
                        if (id.equals(sPlayId)) UiShell.setFavorited(ffav);
                        pushList();
                        toast(ffav ? "已收藏" : "已取消收藏");
                    } else {
                        final String k = src + ":" + id;
                        if (id.equals(sPlayId)) UiShell.setFavorited(sFavIds.contains(k));
                        pushList();
                        toast("收藏失败");
                    }
                }});
            }
        }).start();
    }

    private static void favQueryIfChanged() {
        final String key = sPlaySrc + ":" + (sPlayId == null ? "" : sPlayId);
        if (key.equals(sFavQueriedKey)) return;
        sFavQueriedKey = key;
        if (sPlaySrc == 3 || sPlayId == null || sPlayId.isEmpty()) {
            UiShell.setFavorited(false);
            return;
        }
        queryFavAsync(sPlaySrc, sPlayId);
    }

    private static void resolveQueueTracksAsync() {
        if (sQueueResolving || sQueueViewIdx < 0 || sQueueViewIdx >= sNamedQueues.size()) return;
        final NamedQueue q = sNamedQueues.get(sQueueViewIdx);
        boolean need = false;
        for (QTrack t : q.tracks) {
            if (queueTrackNeedsResolve(t)) { need = true; break; }
        }
        if (!need) return;
        final int qi = sQueueViewIdx;
        sQueueResolving = true;
        new Thread(new Runnable() {
            @Override public void run() {
                for (QTrack t : q.tracks) {
                    if (queueTrackNeedsResolve(t)) {
                        t.resolving = true;
                        try { resolveQueueTrack(t); } catch (Throwable ignored) {}
                        t.resolving = false;
                    }
                }
                sMain.post(new Runnable() {
                    @Override public void run() {
                        sQueueResolving = false;
                        saveUiConfig();
                        if (sQueueViewIdx == qi) {
                            pushQueueData();
                        } else if (sQueueViewIdx >= 0) {
                            resolveQueueTracksAsync();
                        }
                    }
                });
            }
        }).start();
    }

    private static void pushQueueData() {
        if (sQueueViewIdx < 0 || sQueueViewIdx >= sNamedQueues.size()) sQueueViewIdx = -1;
        final String[] names = new String[sNamedQueues.size()];
        for (int i = 0; i < names.length; i++) names[i] = sNamedQueues.get(i).name;
        String[] songs = new String[0];
        String[] srcs = new String[0];
        String[] covers = new String[0];
        if (sQueueViewIdx >= 0) {
            final NamedQueue q = sNamedQueues.get(sQueueViewIdx);
            songs = new String[q.tracks.size()];
            srcs = new String[q.tracks.size()];
            covers = new String[q.tracks.size()];
            for (int i = 0; i < songs.length; i++) {
                final QTrack t = q.tracks.get(i);
                final StringBuilder sb = new StringBuilder(t.title);
                if (t.artist.length() > 0) sb.append(" — ").append(t.artist);
                if (t.album.length() > 0) sb.append(" · ").append(t.album);
                if (t.status.length() > 0) sb.append(" · ").append(t.status);
                songs[i] = sb.toString();
                srcs[i] = code(t.src);
                covers[i] = t.cover == null ? "" : t.cover;
            }
        }
        try { UiShell.setQueueData(names, sQueueViewIdx, songs, srcs, covers); } catch (Throwable ignored) {}
        resolveQueueTracksAsync();
    }

    /** 当前播放队列是否正好就是某个命名队列（用于加歌后保持队列顺序）。 */
    /** 加歌前判断 T 是否正好是 q 的前 T.size() 项（q 已包含新加的最后一项）。 */
    private static boolean isNamedQueuePrefix(NamedQueue q) {
        if (q == null || T.size() + 1 != q.tracks.size()) return false;
        for (int i = 0; i < T.size(); i++) {
            final QTrack t = q.tracks.get(i);
            if (!T.get(i).equals(t.title)) return false;
            if (!P.get(i).equals("x" + t.src + ":" + t.locator)) return false;
        }
        return true;
    }

    /** 正在播这个命名队列时，把新歌追加到当前 T 末尾，下一首仍按队列顺序走。 */
    private static void appendIfCurrentNamedQueue(NamedQueue q, QTrack t) {
        if (q == null || t == null || !isNamedQueuePrefix(q)) return;
        T.add(t.title);
        A.add(t.artist);
        B.add(t.album);
        P.add("x" + t.src + ":" + t.locator);
    }

    /** 命名队列整体替换当前播放队列 T，并从选中行开始播放。 */
    private static void playNamedQueue(int qIdx, int songIdx) {
        if (qIdx < 0 || qIdx >= sNamedQueues.size()) return;
        final NamedQueue q = sNamedQueues.get(qIdx);
        if (songIdx < 0 || songIdx >= q.tracks.size()) return;
        T.clear(); A.clear(); B.clear(); P.clear();
        for (QTrack t : q.tracks) {
            T.add(t.title); A.add(t.artist); B.add(t.album);
            P.add("x" + t.src + ":" + t.locator);
            // 队列封面已存 URL 时同步进封面缓存，播放器当前封面才能复用它。
            if (t.cover != null && !t.cover.isEmpty()) {
                rememberCover(t.src, t.locator, t.cover);
            }
        }
        sQueueSource = q.tracks.get(0).src;
        sQueueView = false;
        sPlayRecSrc = -1;
        sPlayRecTab = -1;
        sPlaylistVersion++;
        updateControls();
        playIndex(songIdx);
    }

    private static void handleQueueAction(String n, String v) {
        if ("qlist.create".equals(n)) {
            final String name = unb64(v).trim();
            if (name.isEmpty()) { toast("请输入队列名称"); return; }
            if (findQueue(name) != null) { toast("队列名称已存在"); return; }
            sNamedQueues.add(new NamedQueue(name));
            sQueueViewIdx = -1;
            saveUiConfig();
            pushQueueData();
        } else if ("qlist.rename".equals(n)) {
            final int colon = v.indexOf(':');
            if (colon <= 0) return;
            final int qi = parseInt(v.substring(0, colon));
            final String name = unb64(v.substring(colon + 1)).trim();
            if (qi < 0 || qi >= sNamedQueues.size() || name.isEmpty()) return;
            if (findQueue(name) != null && !sNamedQueues.get(qi).name.equals(name)) {
                toast("队列名称已存在");
                return;
            }
            sNamedQueues.get(qi).name = name;
            saveUiConfig();
            pushQueueData();
        } else if ("qlist.delete".equals(n)) {
            final int qi = parseInt(v);
            if (qi < 0 || qi >= sNamedQueues.size()) return;
            sNamedQueues.remove(qi);
            if (sQueueViewIdx == qi) sQueueViewIdx = -1;
            else if (sQueueViewIdx > qi) sQueueViewIdx--;
            saveUiConfig();
            pushQueueData();
        } else if ("qlist.select".equals(n)) {
            final int qi = parseInt(v);
            sQueueViewIdx = (qi >= 0 && qi < sNamedQueues.size()) ? qi : -1;
            pushQueueData();
        } else if ("qlist.list".equals(n)) {
            sQueueViewIdx = -1;
            pushQueueData();
        } else if ("qlist.song.delete".equals(n)) {
            if (sQueueViewIdx < 0 || sQueueViewIdx >= sNamedQueues.size()) return;
            final NamedQueue q = sNamedQueues.get(sQueueViewIdx);
            final int si = parseInt(v);
            if (si < 0 || si >= q.tracks.size()) return;
            q.tracks.remove(si);
            saveUiConfig();
            pushQueueData();
        } else if ("qlist.play".equals(n)) {
            playNamedQueue(sQueueViewIdx, parseInt(v));
        } else if ("qlist.playqueue".equals(n)) {
            final int qi = parseInt(v);
            if (qi < 0 || qi >= sNamedQueues.size()) return;
            playNamedQueue(qi, 0);
        } else if ("qlist.add.prepare".equals(n)) {
            sQueueAddPending = queueTrackFromDisplay(parseInt(v));
        } else if ("qlist.add.confirm".equals(n)) {
            if (sQueueAddPending == null) return;
            final int qi = parseInt(v);
            if (qi < 0 || qi >= sNamedQueues.size()) return;
            sNamedQueues.get(qi).tracks.add(sQueueAddPending);
            appendIfCurrentNamedQueue(sNamedQueues.get(qi), sQueueAddPending);
            final String qn = sNamedQueues.get(qi).name;
            sQueueAddPending = null;
            saveUiConfig();
            pushQueueData();
            toast("已添加至「" + qn + "」");
        } else if ("qlist.add.auto".equals(n)) {
            final QTrack t = queueTrackFromDisplay(parseInt(v));
            if (t == null) { toast("没有选中歌曲"); return; }
            NamedQueue def = findQueue("Default");
            if (def == null) { def = new NamedQueue("Default"); sNamedQueues.add(def); }
            def.tracks.add(t);
            appendIfCurrentNamedQueue(def, t);
            final int di = sNamedQueues.indexOf(def);
            saveUiConfig();
            pushQueueData();
            toast("已添加到 Default 队列");
        }
    }

    private static void playDisplay(int idx) {
        if (idx < 0 || idx >= DP.size()) return;
        T.clear(); A.clear(); B.clear(); P.clear();
        T.addAll(DT); A.addAll(DA); B.addAll(DB); P.addAll(DP);
        sQueueSource = sSource;
        if (sTab == 1 && sSource != 3 && sRankPage != null) {
            sPlayRecSrc = sSource;
            sPlayRecTab = Math.max(0, sRecTabBySrc[sSource]);
        } else {
            sPlayRecSrc = -1;
            sPlayRecTab = -1;
        }
        sPlaylistVersion++;
        playIndex(idx);
    }

    private static void startFontImport() {
        if (sActivity == null) {
            toast("当前没有可用的 Activity");
            return;
        }
        try {
            final android.app.FragmentManager fm = sActivity.getFragmentManager();
            final android.app.Fragment old = fm.findFragmentByTag("dsh_font_pick");
            if (old != null) {
                fm.beginTransaction().remove(old).commitAllowingStateLoss();
            }
            fm.beginTransaction().add(new FontPickerFragment(), "dsh_font_pick")
                    .commitAllowingStateLoss();
        } catch (Throwable t) {
            toast("无法打开系统文件选择器: " + t);
        }
    }

    /** 无界面 Fragment：系统文件选择器结果从 Activity 自动派发回这里。 */
    public static final class FontPickerFragment extends android.app.Fragment {
        private static final int REQ_FONT = 0x464F4E54;

        @Override public void onCreate(android.os.Bundle b) {
            super.onCreate(b);
            if (b != null) return;
            try {
                final android.content.Intent intent = new android.content.Intent(
                        "android.intent.action.OPEN_DOCUMENT");
                intent.addCategory(android.content.Intent.CATEGORY_OPENABLE);
                intent.setType("*/*");
                intent.putExtra("android.intent.extra.MIME_TYPES", new String[]{
                        "font/ttf", "font/otf", "font/collection",
                        "application/x-font-ttf", "application/x-font-otf",
                        "application/font-sfnt", "application/octet-stream"
                });
                startActivityForResult(intent, REQ_FONT);
            } catch (Throwable t) {
                toast("无法打开文件选择器: " + t);
                dismissSelf();
            }
        }

        @Override public void onActivityResult(int requestCode, int resultCode,
                                                android.content.Intent data) {
            super.onActivityResult(requestCode, resultCode, data);
            if (requestCode != REQ_FONT) return;
            if (resultCode == android.app.Activity.RESULT_OK && data != null
                    && data.getData() != null) {
                importFontFromUri(data.getData());
            }
            dismissSelf();
        }

        private void dismissSelf() {
            try {
                final android.app.FragmentManager fm = getFragmentManager();
                if (fm != null) {
                    fm.beginTransaction().remove(this).commitAllowingStateLoss();
                }
            } catch (Throwable ignored) {}
        }
    }

    private static void importFontFromUri(Uri uri) {
        if (sActivity == null || uri == null) return;
        String name = "font.ttf";
        android.database.Cursor c = null;
        try {
            c = sActivity.getContentResolver().query(uri,
                    new String[]{android.provider.OpenableColumns.DISPLAY_NAME},
                    null, null, null);
            if (c != null && c.moveToFirst()) {
                final int idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    final String v = c.getString(idx);
                    if (v != null && !v.trim().isEmpty()) name = v;
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) try { c.close(); } catch (Throwable ignored) {}
        }
        name = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        if (name.isEmpty()) name = "font.ttf";
        String lower = name.toLowerCase(java.util.Locale.US);
        if (!lower.endsWith(".ttf") && !lower.endsWith(".otf") && !lower.endsWith(".ttc")) {
            String mime = "";
            try { mime = sActivity.getContentResolver().getType(uri); } catch (Throwable ignored) {}
            if (mime != null && mime.contains("otf")) name += ".otf";
            else if (mime != null && (mime.contains("collection") || mime.contains("ttc"))) name += ".ttc";
            else name += ".ttf";
        }
        if (name.length() > 96) {
            final int dot = name.lastIndexOf('.');
            final String ext = dot > 0 ? name.substring(dot) : "";
            name = name.substring(0, Math.max(1, 90 - ext.length())) + ext;
        }
        final File dir = new File(sDataDir, "fonts/user");
        if (!dir.isDirectory() && !dir.mkdirs()) {
            toast("字体目录创建失败");
            return;
        }
        final File out = new File(dir, name);
        final File part = new File(dir, name + ".part");
        InputStream in = null;
        FileOutputStream fos = null;
        try {
            in = sActivity.getContentResolver().openInputStream(uri);
            if (in == null) throw new Exception("无法读取字体文件");
            fos = new FileOutputStream(part);
            final byte[] buf = new byte[16384];
            long total = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > 64L * 1024L * 1024L) throw new Exception("字体文件超过 64MB");
                fos.write(buf, 0, n);
            }
            fos.close();
            fos = null;
            if (out.exists() && !out.delete()) {
                // 覆盖失败时删除临时文件，保留旧字体。
                part.delete();
                throw new Exception("无法覆盖同名字体");
            }
            if (!part.renameTo(out)) {
                part.delete();
                throw new Exception("保存字体失败");
            }
        } catch (Throwable t) {
            try { if (fos != null) fos.close(); } catch (Throwable ignored) {}
            try { part.delete(); } catch (Throwable ignored) {}
            toast("导入字体失败: " + t.getMessage());
            return;
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignored) {}
        }
        sWorldFontMode = 3;
        sWorldFontFile = name;
        applyWorldFont();
        saveUiConfig();
        pushFontData();
        toast("已导入字体：" + name);
    }

    private static boolean isFontFileName(String name) {
        if (name == null) return false;
        final String s = name.toLowerCase(java.util.Locale.US);
        return s.endsWith(".ttf") || s.endsWith(".otf") || s.endsWith(".ttc");
    }

    /** 已导入字体（数据目录优先）+ 模组目录里玩家手动放入的字体。 */
    private static ArrayList<File> userFontFiles() {
        final ArrayList<File> out = new ArrayList<>();
        final java.util.HashSet<String> names = new java.util.HashSet<>();
        final File[] dirs = new File[]{
                new File(sDataDir, "fonts/user"),
                new File(sModRoot, "fonts/user")
        };
        for (File dir : dirs) {
            final File[] fs = dir.isDirectory() ? dir.listFiles() : null;
            if (fs == null) continue;
            final ArrayList<File> part = new ArrayList<>();
            for (File f : fs) {
                if (f != null && f.isFile() && isFontFileName(f.getName())) part.add(f);
            }
            java.util.Collections.sort(part, new java.util.Comparator<File>() {
                @Override public int compare(File a, File b) {
                    return a.getName().compareToIgnoreCase(b.getName());
                }
            });
            for (File f : part) {
                if (names.add(f.getName())) out.add(f);
            }
        }
        return out;
    }

    private static String findFontPath(String name) {
        if (name == null || name.isEmpty()) return "";
        for (File f : userFontFiles()) {
            if (name.equals(f.getName())) return f.getAbsolutePath();
        }
        return "";
    }

    private static void applyWorldFont() {
        if (sWorldFontMode == 3) {
            if (sWorldFontFile.isEmpty() || findFontPath(sWorldFontFile).isEmpty()) {
                sWorldFontMode = 0;
                sWorldFontFile = "";
            }
        } else {
            sWorldFontFile = "";
        }
        try { World.setWorldFontMode(sWorldFontMode, sWorldFontFile); } catch (Throwable ignored) {}
    }

    private static void pushFontData() {
        final ArrayList<File> files = userFontFiles();
        final String[] names = new String[files.size()];
        final String[] paths = new String[files.size()];
        for (int i = 0; i < files.size(); i++) {
            names[i] = files.get(i).getName();
            paths[i] = files.get(i).getAbsolutePath();
        }
        try { UiShell.setFontData(sWorldFontMode, sWorldFontFile, names, paths); } catch (Throwable ignored) {}
    }

    private static void applyPlaylists(final String[][] namesAndIds) {
        sPlaylists.clear(); sPlaylistIds.clear();
        for (String[] row : namesAndIds) {
            sPlaylists.add(row[0]);
            sPlaylistIds.add(row[1]);
        }
        UiShell.setPlaylists(sPlaylists.toArray(new String[0]), 0);
    }

    private static long neUid() throws Exception {
        JSONObject j = new JSONObject(http("GET", "https://music.163.com/api/nuser/account/get", neH(), null));
        JSONObject p = j.optJSONObject("profile");
        if (p != null) {
            long id = p.optLong("userId");
            if (id > 0) return id;
        }
        JSONObject a = j.optJSONObject("account");
        return a == null ? 0 : a.optLong("id");
    }

    private static String[][] nePlaylists() throws Exception {
        long uid = 0;
        try { uid = neUid(); } catch (Throwable ignored) {}
        JSONObject j = new JSONObject(http("GET",
                "https://music.163.com/api/user/playlist?uid=" + uid + "&limit=100&offset=0", neH(), null));
        JSONArray list = j.optJSONArray("playlist");
        if (list == null) return new String[0][];
        java.util.ArrayList<String[]> out = new java.util.ArrayList<>();
        for (int i = 0; i < list.length(); i++) {
            JSONObject p = list.optJSONObject(i);
            if (p == null) continue;
            String id = String.valueOf(p.optLong("id"));
            String name = val(p, "name");
            if (!id.isEmpty() && !name.isEmpty()) out.add(new String[]{name, id});
        }
        return out.toArray(new String[0][]);
    }

    private static Page nePlaylistTracks(String id) throws Exception {
        JSONObject j = new JSONObject(http("GET",
                "https://music.163.com/api/v6/playlist/detail?id=" + id + "&n=1000&s=0", neH(), null));
        Page p = new Page();
        JSONObject pl = j.optJSONObject("playlist");
        JSONArray list = pl == null ? null : pl.optJSONArray("tracks");
        if (list == null) return p;
        for (int i = 0; i < list.length(); i++) {
            JSONObject s = list.optJSONObject(i);
            if (s == null) continue;
            JSONObject al = s.optJSONObject("al");
            p.t.add(val(s, "name"));
            p.a.add(artistOf(s));
            p.b.add(al == null ? "" : val(al, "name"));
            String nid = String.valueOf(s.optLong("id"));
            p.p.add(nid);
            rememberStatus(2, nid, neStatus(s));
            rememberCover(2, nid, al == null ? "" : val(al, "picUrl"));
        }
        return p;
    }

    private static String[][] qqPlaylists() throws Exception {
        if (sQQCookie.isEmpty()) return new String[0][];
        String uin = ckGet(sQQCookie, "uin");
        if (uin.startsWith("o") || uin.startsWith("O")) uin = uin.substring(1);
        if (uin.isEmpty()) return new String[0][];
        java.util.ArrayList<String[]> out = new java.util.ArrayList<>();
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        out.add(new String[]{"我喜欢", "201"});
        seen.add("201");
        String h = qqH() + "\\nReferer: https://y.qq.com/portal/profile.html";
        String[] urls = {
                "https://c.y.qq.com/rsc/fcgi-bin/fcg_user_created_diss?hostUin=0&hostuin=" + uin
                        + "&sin=0&size=200&g_tk=5381&loginUin=" + uin
                        + "&format=json&inCharset=utf8&outCharset=utf-8&notice=0&platform=yqq.json&needNewCode=0",
                "https://c.y.qq.com/fav/fcgi-bin/fcg_get_profile_order_asset.fcg?ct=20&cid=205360956&userid="
                        + uin + "&reqtype=3&sin=0&ein=80"
        };
        String[] listKeys = {"disslist", "cdlist"};
        for (int u = 0; u < urls.length; u++) {
            try {
                JSONObject root = new JSONObject(http("GET", urls[u], h, null));
                JSONObject data = root.optJSONObject("data");
                JSONArray list = data == null ? null : data.optJSONArray(listKeys[u]);
                if (list == null) continue;
                for (int i = 0; i < list.length(); i++) {
                    JSONObject it = list.optJSONObject(i);
                    if (it == null) continue;
                    String id = val(it, "dissid");
                    if (id.isEmpty()) id = val(it, "disstid");
                    if (id.isEmpty()) id = val(it, "tid");
                    if (id.isEmpty()) id = val(it, "diss_id");
                    int dirid = it.optInt("dirid", 0);
                    if (id.isEmpty() && dirid == 201) id = "201";
                    if (id.isEmpty()) continue;
                    String name = val(it, "diss_name");
                    if (name.isEmpty()) name = val(it, "dissname");
                    if (name.isEmpty()) name = val(it, "name");
                    if (name.isEmpty()) continue;
                    if (dirid == 201) id = "201";
                    if (!seen.add(id)) continue;
                    out.add(new String[]{name, id});
                }
            } catch (Throwable ignored) {}
        }
        return out.toArray(new String[0][]);
    }

    private static Page qqPlaylistTracks(String id) throws Exception {
        Page p = new Page();
        if (sQQCookie.isEmpty()) return p;
        String uin = ckGet(sQQCookie, "uin");
        if (uin.startsWith("o") || uin.startsWith("O")) uin = uin.substring(1);
        String key = ckGet(sQQCookie, "qm_keyst");
        if (key.isEmpty()) key = ckGet(sQQCookie, "qqmusic_key");
        boolean likes = "201".equals(id) || "0".equals(id);
        boolean num = !id.isEmpty();
        for (int i = 0; i < id.length(); i++) if (!Character.isDigit(id.charAt(i))) num = false;
        String param = likes ? "\"disstid\":0,\"dirid\":201"
                : "\"disstid\":" + (num ? id : "\"" + esc(id) + "\"");
        String payload = "{\"comm\":{\"ct\":24,\"cv\":4747474,\"platform\":\"yqq.json\",\"uin\":\""
                + esc(uin) + "\",\"format\":\"json\",\"inCharset\":\"utf-8\",\"outCharset\":\"utf-8\""
                + ",\"notice\":0,\"need_new_code\":1,\"authst\":\"" + esc(key) + "\"},\"req_0\":"
                + "{\"module\":\"music.srfDissInfo.DissInfo\",\"method\":\"CgiGetDiss\",\"param\":{"
                + param + ",\"tag\":true,\"song_begin\":0,\"song_num\":1000,\"userinfo\":true,\"orderlist\":true}}}";
        JSONObject root = new JSONObject(http("POST", "https://u.y.qq.com/cgi-bin/musicu.fcg",
                qqH() + "\\nContent-Type: application/json;charset=utf-8", payload));
        JSONObject req = root.optJSONObject("req_0");
        JSONObject data = req == null ? null : req.optJSONObject("data");
        JSONArray list = data == null ? null : data.optJSONArray("songlist");
        if (list == null) return p;
        for (int i = 0; i < list.length(); i++) {
            JSONObject s = list.optJSONObject(i);
            if (s == null) continue;
            String mid = val(s, "mid");
            if (mid.isEmpty()) mid = val(s, "songmid");
            if (mid.isEmpty()) continue;
            rememberStatus(4, mid, qqStatus(s));
            JSONObject al = s.optJSONObject("album");
            p.t.add(val(s, "name"));
            p.a.add(artistOf(s));
            p.b.add(al == null ? "" : val(al, "name"));
            p.p.add(mid);
            String am = al == null ? "" : val(al, "mid");
            if (!am.isEmpty()) rememberCover(4, mid, "https://y.gtimg.cn/music/photo_new/T002R300x300M000" + am + ".jpg");
        }
        return p;
    }

    private static String kgRequest(String method, String path, TreeMap<String, String> p,
                                    String body, String router) throws Exception {
        return kgRequest(sSource, method, path, p, body, router);
    }

    private static String kgRequest(int src, String method, String path, TreeMap<String, String> p,
                                    String body, String router) throws Exception {
        StringBuilder joined = new StringBuilder();
        for (Map.Entry<String, String> e : p.entrySet()) joined.append(e.getKey()).append('=').append(e.getValue());
        String salt = src == 0 ? "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
                : "OIlwieks28dk2k092lksi2UIkp";
        p.put("signature", md5Hex(salt + joined + (body == null ? "" : body) + salt));
        StringBuilder q = new StringBuilder();
        for (Map.Entry<String, String> e : p.entrySet()) {
            if (q.length() > 0) q.append('&');
            q.append(java.net.URLEncoder.encode(e.getKey(), "UTF-8")).append('=')
                    .append(java.net.URLEncoder.encode(e.getValue(), "UTF-8"));
        }
        String headers = "User-Agent: Android15-1070-11083-46-0-DiscoveryDRADProtocol-wifi";
        if (router != null && !router.isEmpty()) headers += "\\nx-router: " + router;
        headers += "\\ndfid: " + p.get("dfid") + "\\nmid: " + p.get("mid")
                + "\\nclienttime: " + p.get("clienttime")
                + "\\nkg-rc: 1\\nkg-thash: 5d816a0\\nkg-rec: 1"
                + "\\nkg-rf: B9EDA08A64250DEFFBCADDEE00F8F25F"
                + "\\nCookie: token=" + p.get("token") + "; userid=" + p.get("userid")
                + "; dfid=" + p.get("dfid") + "; mid=" + p.get("mid");
        if (body != null) headers += "\\nContent-Type: application/json;charset=utf-8";
        return http(method, "https://gateway.kugou.com" + path + "?" + q, headers, body);
    }

    private static JSONArray firstArray(JSONObject data, String... keys) {
        if (data == null) return null;
        for (String k : keys) {
            JSONArray a = data.optJSONArray(k);
            if (a != null) return a;
        }
        return null;
    }

    private static String[][] kgPlaylists() throws Exception {
        String token = kgToken();
        String uid = kgUid();
        if (token.isEmpty()) return new String[0][];
        TreeMap<String, String> p = kgParams(sSource == 0 ? 3116 : 1005, sSource == 0 ? 11440 : 20489);
        p.put("token", token);
        p.put("userid", uid);
        p.put("plat", "1");
        String body = "{\"userid\":" + (uid.isEmpty() ? "0" : uid) + ",\"token\":\"" + esc(token)
                + "\",\"total_ver\":979,\"type\":2,\"page\":1,\"pagesize\":30}";
        JSONObject j = new JSONObject(kgRequest("POST", "/v7/get_all_list", p, body,
                "cloudlist.service.kugou.com"));
        JSONObject data = j.optJSONObject("data");
        JSONArray list = firstArray(data, "info", "list", "cloud_list");
        if (list == null) return new String[0][];
        java.util.ArrayList<String[]> out = new java.util.ArrayList<>();
        for (int i = 0; i < list.length(); i++) {
            JSONObject it = list.optJSONObject(i);
            if (it == null) continue;
            String id = val(it, "global_collection_id");
            if (id.isEmpty()) id = val(it, "global_id");
            if (id.isEmpty()) id = val(it, "list_gid");
            if (id.isEmpty()) id = val(it, "listid");
            if (id.isEmpty()) id = val(it, "list_id");
            String name = val(it, "name");
            if (name.isEmpty()) name = val(it, "listname");
            if (name.isEmpty()) name = val(it, "title");
            if (!id.isEmpty() && !name.isEmpty()) out.add(new String[]{name, id});
        }
        return out.toArray(new String[0][]);
    }

    private static Page kgPlaylistTracks(String id) throws Exception {
        return kgPlaylistTracks(sSource, id);
    }

    private static Page kgPlaylistTracks(int src, String id) throws Exception {
        Page page = new Page();
        String token = kgTokenFor(src);
        String uid = kgUidFor(src);
        if (token.isEmpty()) return page;
        TreeMap<String, String> p = kgParams(src == 0 ? 3116 : 1005, src == 0 ? 11440 : 20489);
        p.put("token", token);
        p.put("userid", uid);
        p.put("area_code", "1");
        p.put("begin_idx", "0");
        p.put("plat", "1");
        p.put("type", "1");
        p.put("mode", "1");
        p.put("personal_switch", "1");
        p.put("extend_fields", "abtags,hot_cmt,popularization");
        p.put("pagesize", "100");
        p.put("global_collection_id", id);
        JSONObject j = new JSONObject(kgRequest(src, "GET", "/pubsongs/v2/get_other_list_file_nofilt",
                p, null, ""));
        JSONObject data = j.optJSONObject("data");
        JSONArray list = firstArray(data, "info", "list", "songs");
        if (list == null) return page;
        for (int i = 0; i < list.length(); i++) {
            JSONObject s = list.optJSONObject(i);
            if (s == null) continue;
            String hash = val(s, "hash").toLowerCase();
            if (hash.isEmpty()) continue;
            rememberStatus(src, hash, kgStatus(s));
            String title = val(s, "name");
            if (title.isEmpty()) title = val(s, "songname");
            if (title.isEmpty()) title = val(s, "filename");
            page.t.add(title);
            page.a.add(artistOf(s));
            String album = val(s, "album_name");
            JSONObject alb = s.optJSONObject("albuminfo");
            if (album.isEmpty() && alb != null) album = val(alb, "name");
            page.b.add(album);
            page.p.add(hash);
            String cov = val(s, "cover");
            if (cov.isEmpty()) {
                JSONObject tp = s.optJSONObject("trans_param");
                if (tp != null) cov = val(tp, "union_cover");
            }
            rememberCover(src, hash, cov);
        }
        return page;
    }

    private static void loadPlaylistsAsync(final int src) {
        boolean ok = (src == 2 && !sNECookie.isEmpty()) || (src == 4 && !sQQCookie.isEmpty())
                || ((src == 0 || src == 1) && !(src == 0 ? sKGTokenC : sKGTokenK).isEmpty());
        if (!ok) {
            sPlaylists.clear(); sPlaylistIds.clear();
            UiShell.setPlaylists(new String[0], 0);
            return;
        }
        final int loadingToken = sTab == 3 ? beginListLoading() : -1;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final String[][] pls = src == 2 ? nePlaylists() : src == 4 ? qqPlaylists()
                            : (src == 0 || src == 1) ? kgPlaylists() : new String[0][];
                    sMain.post(new Runnable() {
                        @Override public void run() {
                            if (loadingToken >= 0) endListLoading(loadingToken);
                            if (sSource == src && sTab == 3) applyPlaylists(pls);
                        }
                    });
                } catch (final Throwable t) {
                    sMain.post(new Runnable() {
                        @Override public void run() {
                            if (loadingToken >= 0) endListLoading(loadingToken);
                            if (sSource == src && sTab == 3) {
                                sPlaylists.clear(); sPlaylistIds.clear();
                                UiShell.setPlaylists(new String[0], 0);
                                toast("歌单加载失败: " + t.getMessage());
                            }
                        }
                    });
                }
            }
        }).start();
    }

    private static void openPlaylistAsync(final int idx) {
        if ((sSource != 2 && sSource != 4 && sSource != 0 && sSource != 1)
                || idx < 0 || idx >= sPlaylistIds.size()) {
            toast("当前源没有可打开的歌单");
            return;
        }
        final int plSrc = sSource;
        final String id = sPlaylistIds.get(idx);
        sFavPlaylistOpen = true;
        UiShell.setPlaylists(sPlaylists.toArray(new String[0]), 1);
        final int loadingToken = beginListLoading();
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final Page page = playlistTracksFor(plSrc, id);
                    sMain.post(new Runnable() {
                        @Override public void run() {
                            endListLoading(loadingToken);
                            // 加载期间切了源/页签就丢弃；避免别的源的歌单混进当前源列表。
                            if (sSource == plSrc && sTab == 3 && sFavPlaylistOpen) {
                                setDisplay(page);
                                if (page.t.isEmpty()) toast("歌单为空");
                            }
                        }
                    });
                } catch (final Throwable t) {
                    sMain.post(new Runnable() {
                        @Override public void run() {
                            endListLoading(loadingToken);
                            if (sSource == plSrc) toast("歌单曲目失败: " + t.getMessage());
                        }
                    });
                }
            }
        }).start();
    }

    private static Page playlistTracksFor(int src, String id) throws Exception {
        if (src == 2) return nePlaylistTracks(id);
        if (src == 4) return qqPlaylistTracks(id);
        if (src == 0 || src == 1) return kgPlaylistTracks(src, id);
        return new Page();
    }

    private static void showTab(int tab) {
        cancelListLoading();
        sTab = tab;
        if (tab == 0 || tab == 1) sLastHomeTab = tab;
        if (tab == 1) {
            if (sRankPage != null) setDisplay(sRankPage);
            else { DT.clear(); DA.clear(); DB.clear(); DP.clear(); pushList(); if (sSource >= 0) setSource(sSource); }
        } else if (tab == 0) {
            setDisplay(sSearchPage);
        } else if (tab == 3) {
            sFavPlaylistOpen = false;
            DT.clear(); DA.clear(); DB.clear(); DP.clear();
            UiShell.setTrackList(new String[0], new String[0], new String[0]);
            UiShell.setPlaylists(sPlaylists.toArray(new String[0]), 0);
            sPlaylists.clear(); sPlaylistIds.clear();
            loadPlaylistsAsync(sSource);
        }
    }

    private static boolean continueFallbackList() {
        final boolean wantSearch = sLastHomeTab == 0;
        Page page = wantSearch ? sSearchPage : sRankPage;
        if ((page == null || page.t.isEmpty()) && wantSearch && sTab == 0 && !DT.isEmpty())
            page = currentPage();
        if ((page == null || page.t.isEmpty()) && !wantSearch && sTab == 1 && !DT.isEmpty())
            page = currentPage();
        if (page == null || page.t.isEmpty()) {
            final Page other = wantSearch ? sRankPage : sSearchPage;
            if (other == null || other.t.isEmpty()) return false;
            page = other;
        }
        T.clear(); A.clear(); B.clear(); P.clear();
        T.addAll(page.t); A.addAll(page.a); B.addAll(page.b); P.addAll(page.p);
        sQueueSource = sSource;
        sQueueView = false;
        if (page == sRankPage && sSource != 3) {
            sPlayRecSrc = sSource;
            sPlayRecTab = Math.max(0, sRecTabBySrc[sSource]);
        } else {
            sPlayRecSrc = -1;
            sPlayRecTab = -1;
        }
        sPlaylistVersion++;
        updateControls();
        playIndex(0);
        return true;
    }

    /**
     * 推荐列表播完：按上游语义拉「猜你喜欢」追加到 T 尾，再继续按队列顺序播。
     * 可见的推荐页同步加长；请求期间显示骨架/提示，不让列表突然回到第一首。
     */
    private static boolean appendMoreAsync() {
        if (sRecExtending) return true;
        if (sPlayRecSrc < 0 || sPlayRecSrc == 3) return false;
        final int src = sPlayRecSrc;
        final int recTab = sPlayRecTab;
        final int startIdx = T.size();
        final int version = sPlaylistVersion;
        final boolean visible = sSource == src && sTab == 1
                && sRecTabBySrc[src] == recTab;
        final int loadingToken = visible ? beginListLoading() : -1;
        sRecExtending = true;
        try { toast("正在加载更多推荐…"); } catch (Throwable ignored) {}
        new Thread(new Runnable() {
            @Override public void run() {
                Page more = null;
                try { more = recPageFor(src, 1); } catch (Throwable ignored) {}
                final Page m = more;
                sMain.post(new Runnable() {
                    @Override public void run() {
                        sRecExtending = false;
                        if (loadingToken >= 0) endListLoading(loadingToken);
                        if (version != sPlaylistVersion) return;
                        int added = 0;
                        if (m != null && !m.t.isEmpty()) {
                            for (int i = 0; i < m.t.size(); i++) {
                                final String tt = m.t.get(i);
                                if (tt == null || tt.isEmpty()) continue;
                                final String ak = i < m.a.size() ? m.a.get(i) : "";
                                boolean dup = false;
                                for (int k = 0; k < T.size(); k++) {
                                    if (tt.equals(T.get(k))) { dup = true; break; }
                                }
                                if (dup) continue;
                                T.add(tt);
                                A.add(ak);
                                B.add(i < m.b.size() ? m.b.get(i) : "");
                                P.add(i < m.p.size() ? m.p.get(i) : "");
                                added++;
                            }
                        }
                        if (added > 0) {
                            if (sSource == src && sTab == 1
                                    && sRecTabBySrc[src] == recTab) {
                                final Page full = new Page();
                                full.t.addAll(T); full.a.addAll(A);
                                full.b.addAll(B); full.p.addAll(P);
                                sRankPage = full;
                                setDisplay(full);
                            } else {
                                pushList();
                            }
                            updateControls();
                            playIndex(startIdx);
                        } else {
                            // 推荐列表不回到第一首；没有新推荐就停下。
                            try { toast("没有更多推荐了"); } catch (Throwable ignored) {}
                            stopPlayerOnly();
                        }
                    }
                });
            }
        }).start();
        return true;
    }

    private static void next(boolean auto) {
        if (T.isEmpty()) return;
        // 2) 单曲循环
        if (sPlayMode == 2) { playIndex(sIndex); return; }
        int n;
        if (sPlayMode == 1) {
            n = (int) (Math.random() * T.size());
            if (T.size() > 1 && n == sIndex) n = (n + 1) % T.size();
        } else {
            n = sIndex + 1;
            if (n >= T.size()) {
                // 推荐列表播完：列表循环/顺序都先尝试续接，不回到第一首。
                if (sPlayRecSrc >= 0) {
                    if (appendMoreAsync()) return;
                    stopPlayerOnly();
                    return;
                }
                // 非推荐列表：列表循环才回卷；顺序模式播完接搜索/推荐。
                if (sPlayMode == 3) {
                    n = 0;
                } else {
                    if (continueFallbackList()) return;
                    stopPlayerOnly();
                    return;
                }
            }
        }
        playIndex(n);
    }
    private static void stopPlayerOnly() {
        sPlaySeq++;
        if (sPlayer != null) {
            try { sPlayer.release(); } catch (Throwable ignored) {}
            sPlayer = null;
        }
        sPrepared = false;
        sPlaying = false;
        sIndex = -1;
        sPos = 0;
        sDur = 0;
        sPlayId = "";
        try { UiShell.setTrackSource(code(sSource)); } catch (Throwable ignored) {}
        clearLyrics();
        applyState();
    }

    private static void applyPlayerVolume(MediaPlayer p) {
        if (p == null) return;
        final float g = Math.max(0.0f, Math.min(1.0f, sVolume / 100f));
        try { p.setVolume(g, g); } catch (Throwable ignored) {}
    }

    private static void prev() {
        // 标准“上一首”语义：当前曲目已播放超过 3 秒先回本曲开头；
        // 3 秒内（刚点完下一首）才切到上一首，这样下一首后能立刻切回。
        if (sPlayer != null && sPrepared && sPos > 3000) {
            try { sPlayer.seekTo(0); sPos = 0; applyState(); return; } catch (Throwable ignored) {}
        }
        if (T.isEmpty()) return;
        int n = sIndex - 1;
        if (n < 0) n = sPlayMode == 3 ? T.size() - 1 : 0;
        if (n < 0) n = 0;
        if (n >= T.size()) n = T.size() - 1;
        playIndex(n);
    }

    private static void filterAll() {
        DT.clear(); DA.clear(); DB.clear(); DP.clear();
        String q = sKeyword.toLowerCase();
        for (int i = 0; i < ALL_T.size(); i++) {
            String hay = (ALL_T.get(i) + " " + ALL_A.get(i)).toLowerCase();
            if (q.isEmpty() || hay.contains(q)) {
                DT.add(ALL_T.get(i)); DA.add(ALL_A.get(i)); DB.add(ALL_B.get(i)); DP.add(ALL_P.get(i));
            }
        }
        sortList();
        sSearchPage = currentPage();
        if (sTab == 0) pushList();
    }
    private static void sortList() {
        if (sSort == 0) return;
        Integer[] idx = new Integer[DT.size()];
        for (int i = 0; i < idx.length; i++) idx[i] = i;
        final boolean byArtist = sSort == 2;
        java.util.Arrays.sort(idx, new Comparator<Integer>() {
            @Override public int compare(Integer a, Integer b) {
                String x = (byArtist ? DA.get(a) : DT.get(a)).toLowerCase();
                String y = (byArtist ? DA.get(b) : DT.get(b)).toLowerCase();
                return x.compareTo(y);
            }
        });
        ArrayList<String> t2 = new ArrayList<>(), a2 = new ArrayList<>(), b2 = new ArrayList<>(), p2 = new ArrayList<>();
        for (int i : idx) { t2.add(DT.get(i)); a2.add(DA.get(i)); b2.add(DB.get(i)); p2.add(DP.get(i)); }
        DT.clear(); DA.clear(); DB.clear(); DP.clear();
        DT.addAll(t2); DA.addAll(a2); DB.addAll(b2); DP.addAll(p2);
    }

    private static byte[] httpBytes(String method, String url, String headers, String body)
            throws Exception {
        final java.net.HttpURLConnection c =
                (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
        c.setConnectTimeout(12000);
        c.setReadTimeout(15000);
        c.setRequestMethod(method);
        c.setInstanceFollowRedirects(true);
        if (headers != null) {
            // 头串使用字面量 "\n" 分隔（与 http() 一致）；这里必须按字面量切，
            // 否则 Cookie/Referer 整串被当成 Accept 一个头，QQ 写收藏会因未带登录态失败。
            for (String line : headers.split("\\\\n")) {
                final int k = line.indexOf(':');
                if (k > 0) c.setRequestProperty(line.substring(0, k).trim(), line.substring(k + 1).trim());
            }
        }
        if (body != null && body.length() > 0) {
            c.setDoOutput(true);
            final java.io.OutputStream os = c.getOutputStream();
            os.write(body.getBytes("UTF-8"));
            os.close();
        }
        final int st = c.getResponseCode();
        final java.io.InputStream in = st >= 400 ? c.getErrorStream() : c.getInputStream();
        final java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        if (in != null) {
            final byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
        }
        c.disconnect();
        if (st < 200 || st >= 300) throw new Exception("HTTP " + st);
        return bo.toByteArray();
    }

    private static byte[] httpBytes(String url, String headers) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(12000);
        c.setReadTimeout(15000);
        c.setInstanceFollowRedirects(true);
        if (headers != null) {
            for (String line : headers.split("\\\\n")) {
                int k = line.indexOf(':');
                if (k > 0) c.setRequestProperty(line.substring(0, k).trim(), line.substring(k + 1).trim());
            }
        }
        int st = c.getResponseCode();
        InputStream in = st >= 400 ? c.getErrorStream() : c.getInputStream();
        if (in == null) { c.disconnect(); throw new Exception("HTTP " + st); }
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        in.close();
        c.disconnect();
        if (st < 200 || st >= 300) throw new Exception("HTTP " + st);
        return b.toByteArray();
    }

    private static void rememberCover(int src, String id, String url) {
        if (id == null || id.isEmpty() || url == null || url.isEmpty()) return;
        String u = url.replace("{size}", "300");
        if (u.startsWith("//")) u = "https:" + u;
        // 网易云/酷狗大量封面给的是 http。Android 目标版本可能禁止明文 HTTP，
        // 封面下载会静默失败；CDN 支持 HTTPS，统一升级。
        if (u.startsWith("http://")) u = "https://" + u.substring(7);
        if (u.startsWith("http://") || u.startsWith("https://")) sCoverUrls.put(src + "|" + id, u);
    }

    private static void rememberStatus(int src, String id, String status) {
        if (id == null || id.isEmpty()) return;
        final String k = src + "|" + id;
        if (status == null || status.isEmpty()) sStatus.remove(k);
        else sStatus.put(k, status);
    }

    private static int tokenSrc(String p, int fallback) {
        if (p != null && p.length() > 3 && p.charAt(0) == 'x' && p.charAt(2) == ':') {
            final int s = p.charAt(1) - '0';
            if (s >= 0 && s <= 4) return s;
        }
        return fallback;
    }

    private static String tokenLocator(String p, int fallback) {
        if (p != null && p.length() > 3 && p.charAt(0) == 'x' && p.charAt(2) == ':') {
            final int s = p.charAt(1) - '0';
            if (s >= 0 && s <= 4) return p.substring(3);
        }
        return p == null ? "" : p;
    }

    private static String rowStatus(String p, int fallbackSrc) {
        final int src = tokenSrc(p, fallbackSrc);
        if (src == 3) return "";
        final String id = tokenLocator(p, fallbackSrc);
        final String st = sStatus.get(src + "|" + id);
        return st == null ? "" : st;
    }

    private static String neStatus(JSONObject s) {
        if (s == null) return "";
        if (s.has("noCopyrightRcmd") && !s.isNull("noCopyrightRcmd")) return "无版权";
        final int st = s.optInt("st", 0);
        final JSONObject priv = s.optJSONObject("privilege");
        final int pst = priv == null ? 0 : priv.optInt("st", 0);
        if (st < 0 || pst < 0) return "无版权";
        int fee = s.optInt("fee", 0);
        if (priv != null) fee = priv.optInt("fee", fee);
        // fee=8 是“低音质免费”，不是必须付费；不能标 VIP/付费。
        if (fee == 1) return "VIP";
        if (fee == 4) return "付费";
        return "";
    }

    private static String qqStatus(JSONObject s) {
        if (s == null) return "";
        final JSONObject pay = s.optJSONObject("pay");
        if (pay == null) return "";
        // pay_play=0 表示可免费播放：此时 pay_month/price_* 只约束高品质、
        // 下载或购买，不能据此把整个曲目标成 VIP/付费（这是上一版的误报来源）。
        final int play = pay.optInt("pay_play", pay.optInt("payplay", 0));
        if (play == 0) return "";
        final int month = pay.optInt("pay_month", pay.optInt("paymonth", 0));
        return month == 1 ? "VIP" : "付费";
    }

    private static String kgStatus(JSONObject s) {
        if (s == null) return "";
        // 只看基础档 pay_type；pay_type_320/_sq 和 price/pkg_price 只约束
        // 高品质或下载，不代表普通播放付费，上一版把它们也算进来导致误报。
        if (s.optInt("pay_type", 0) == 3) return "VIP";
        return "";
    }

    private static void loadCoverAsync(final int src, final String id) {
        if (src == 3) {
            final String path = localCoverFile(id);
            sMain.post(new Runnable() {
                @Override public void run() {
                    if (sPlaySrc == src && id.equals(sPlayId))
                        UiShell.setCover(path);
                }
            });
            return;
        }
        final String url = sCoverUrls.get(src + "|" + id);
        if (url == null || url.isEmpty()) {
            // 网易云历史记录/命名队列可能只存了歌曲 ID，没有封面 URL。
            // 回查 song detail，拿到 album.picUrl 后再走正常下载。
            if (src == 2) {
                new Thread(new Runnable() {
                    @Override public void run() {
                        try {
                            final JSONObject j = new JSONObject(http("GET",
                                    "https://music.163.com/api/song/detail?ids="
                                            + java.net.URLEncoder.encode("[" + id + "]", "UTF-8"),
                                    neH(), null));
                            JSONArray songs = j.optJSONArray("songs");
                            JSONObject s0 = songs == null ? null : songs.optJSONObject(0);
                            JSONObject al = s0 == null ? null : s0.optJSONObject("album");
                            if (al == null && s0 != null) al = s0.optJSONObject("al");
                            final String pic = al == null ? "" : val(al, "picUrl");
                            if (!pic.isEmpty()) {
                                rememberCover(2, id, pic);
                                sMain.post(new Runnable() {
                                    @Override public void run() { loadCoverAsync(2, id); }
                                });
                                return;
                            }
                        } catch (Throwable ignored) {}
                        sMain.post(new Runnable() {
                            @Override public void run() {
                                if (sPlaySrc == src && id.equals(sPlayId)) UiShell.setCover("");
                            }
                        });
                    }
                }).start();
                return;
            }
            sMain.post(new Runnable() {
                @Override public void run() {
                    if (sPlaySrc == src && id.equals(sPlayId))
                        UiShell.setCover("");
                }
            });
            return;
        }
        final String referer = src == 4 ? "https://y.qq.com/" : src == 2 ? "https://music.163.com/" : "https://www.kugou.com/";
        new Thread(new Runnable() {
            @Override public void run() {
                String path = "";
                try {
                    byte[] data = httpBytes(url, "User-Agent: " + ua() + "\\nReferer: " + referer);
                    if (data.length > 512) {
                        File dir = new File(sDataDir, "covers");
                        if (!dir.isDirectory()) dir.mkdirs();
                        File out = new File(dir, md5Hex(url) + ".jpg");
                        FileOutputStream fo = new FileOutputStream(out);
                        fo.write(data);
                        fo.close();
                        path = out.getAbsolutePath();
                    }
                } catch (Throwable ignored) {}
                final String p = path;
                sMain.post(new Runnable() {
                    @Override public void run() {
                        if (sPlaySrc == src && id.equals(sPlayId))
                            UiShell.setCover(p);
                    }
                });
            }
        }).start();
    }

    private static String localCoverFile(String path) {
        if (path == null || path.isEmpty()) return "";
        int dot = path.lastIndexOf('.');
        String base = dot > 0 ? path.substring(0, dot) : path;
        String[] exts = {".jpg", ".jpeg", ".png", ".webp"};
        for (String e : exts) {
            File f = new File(base + e);
            if (f.isFile() && f.length() > 512) return f.getAbsolutePath();
        }
        return "";
    }

    private static void clearLyrics() {
        sLyrT = new long[0]; sLyrS = new String[0]; sLyrIdx = -1;
        sLyrCS = new long[0][]; sLyrCE = new long[0][];
        sLyrTr = new String[0]; sLyrRo = new String[0];
        try { UiShell.setLyrics(new String[0]); } catch (Throwable ignored) {}
        try { UiShell.setLyricsExtras(new String[0], new String[0]); } catch (Throwable ignored) {}
        try { World.setWorldText("", 0, 0); } catch (Throwable ignored) {}
        sWorldTextDirty = false;
    }

    private static void applyEnhanced(String raw, String transRaw, String romaRaw) {
        java.util.ArrayList<Long> tl = new java.util.ArrayList<>();
        java.util.ArrayList<String> sl = new java.util.ArrayList<>();
        java.util.ArrayList<long[]> csl = new java.util.ArrayList<>();
        java.util.ArrayList<long[]> cel = new java.util.ArrayList<>();
        for (String line : raw.split("\\n")) {
            if (line.startsWith("\ufeff")) line = line.substring(1);
            if (line.length() < 5 || line.charAt(0) != '[') continue;
            int he = line.indexOf(']');
            if (he < 0) continue;
            String header = line.substring(1, he);
            int comma = header.indexOf(',');
            if (comma < 0) continue;
            long lineStart, lineDur;
            try {
                lineStart = Long.parseLong(header.substring(0, comma).trim());
                lineDur = Long.parseLong(header.substring(comma + 1).trim());
            } catch (Throwable t) { continue; }
            StringBuilder text = new StringBuilder();
            java.util.ArrayList<Long> cs = new java.util.ArrayList<>();
            java.util.ArrayList<Long> ce = new java.util.ArrayList<>();
            int pos = he + 1;
            while (pos < line.length()) {
                int open = line.indexOf('<', pos);
                if (open < 0) break;
                int close = line.indexOf('>', open + 1);
                if (close < 0) break;
                String tag = line.substring(open + 1, close);
                int c1 = tag.indexOf(',');
                int c2 = c1 < 0 ? -1 : tag.indexOf(',', c1 + 1);
                if (c1 < 0 || c2 < 0) break;
                long off, dur;
                try {
                    off = Long.parseLong(tag.substring(0, c1).trim());
                    dur = Long.parseLong(tag.substring(c1 + 1, c2).trim());
                } catch (Throwable t) { break; }
                int next = line.indexOf('<', close + 1);
                int endT = next < 0 ? line.length() : next;
                String glyph = line.substring(close + 1, endT);
                for (int k = 0; k < glyph.length(); k++) {
                    text.append(glyph.charAt(k));
                    cs.add(lineStart + off);
                    ce.add(lineStart + off + dur);
                }
                pos = endT;
            }
            if (text.length() == 0) continue;
            long[] ca = new long[cs.size()], cb = new long[ce.size()];
            for (int k = 0; k < ca.length; k++) { ca[k] = cs.get(k); cb[k] = ce.get(k); }
            tl.add(lineStart); sl.add(text.toString()); csl.add(ca); cel.add(cb);
        }
        int n = tl.size();
        Integer[] order = new Integer[n];
        for (int i = 0; i < n; i++) order[i] = i;
        java.util.Arrays.sort(order, new Comparator<Integer>() {
            @Override public int compare(Integer a, Integer b) { return Long.compare(tl.get(a), tl.get(b)); }
        });
        long[] times = new long[n]; String[] lines = new String[n];
        long[][] csa = new long[n][]; long[][] cea = new long[n][];
        String[] ui = new String[n];
        for (int j = 0; j < n; j++) {
            int i = order[j];
            times[j] = tl.get(i); lines[j] = sl.get(i);
            csa[j] = csl.get(i); cea[j] = cel.get(i);
            StringBuilder row = new StringBuilder();
            row.append(times[j]).append('|').append(lines[j]);
            if (csa[j].length == lines[j].length()) {
                row.append('|');
                for (int k = 0; k < csa[j].length; k++) {
                    if (k > 0) row.append(';');
                    row.append(csa[j][k] - times[j]).append(',').append(cea[j][k] - times[j]);
                }
            }
            ui[j] = row.toString();
        }
        sLyrT = times; sLyrS = lines; sLyrCS = csa; sLyrCE = cea; sLyrIdx = -1;
        try { UiShell.setLyrics(ui); } catch (Throwable ignored) {}
        applyLyricExtras(transRaw, romaRaw);
    }

    private static void applyLrc(String raw, String transRaw, String romaRaw) {
        if (raw != null && raw.indexOf("]<") >= 0) { applyEnhanced(raw, transRaw, romaRaw); return; }
        String[] lines = new String[0];
        long[] times = new long[0];
        if (raw != null && !raw.isEmpty()) {
            TreeMap<Long, String> map = new TreeMap<>();
            for (String line : raw.split("\\n")) {
                long t = -1;
                int pos = 0;
                while (pos < line.length() && line.charAt(pos) == '[') {
                    int end = line.indexOf(']', pos);
                    if (end < 0) break;
                    String tag = line.substring(pos + 1, end).trim();
                    int colon = tag.indexOf(':');
                    if (colon > 0 && colon + 1 < tag.length()
                            && Character.isDigit(tag.charAt(colon + 1))) {
                        try {
                            String[] mm = tag.split(":");
                            long ms = Long.parseLong(mm[0].trim()) * 60000L;
                            ms += Math.round(Double.parseDouble(mm[1].trim()) * 1000.0);
                            t = ms;
                        } catch (Throwable ignored) {}
                    }
                    pos = end + 1;
                }
                String text = pos < line.length() ? line.substring(pos).trim() : "";
                if (t >= 0 && !text.isEmpty()) map.put(t, text);
            }
            times = new long[map.size()];
            lines = new String[map.size()];
            int i = 0;
            for (Map.Entry<Long, String> e : map.entrySet()) {
                times[i] = e.getKey();
                lines[i] = e.getValue();
                i++;
            }
        }
        sLyrT = times; sLyrS = lines; sLyrIdx = -1;
        sLyrCS = new long[lines.length][]; sLyrCE = new long[lines.length][];
        String[] ui = new String[lines.length];
        for (int i = 0; i < lines.length; i++) ui[i] = times[i] + "|" + lines[i];
        try { UiShell.setLyrics(ui); } catch (Throwable ignored) {}
        applyLyricExtras(transRaw, romaRaw);
    }

    private static TreeMap<Long, String> parseLrcMap(String raw) {
        final TreeMap<Long, String> map = new TreeMap<>();
        if (raw == null || raw.isEmpty()) return map;
        for (String line : raw.split("\\n")) {
            if (line.startsWith("\ufeff")) line = line.substring(1);
            long t = -1;
            int pos = 0;
            while (pos < line.length() && line.charAt(pos) == '[') {
                int end = line.indexOf(']', pos);
                if (end < 0) break;
                String tag = line.substring(pos + 1, end).trim();
                int colon = tag.indexOf(':');
                if (colon > 0 && colon + 1 < tag.length()
                        && Character.isDigit(tag.charAt(colon + 1))) {
                    try {
                        String[] mm = tag.split(":");
                        long ms = Long.parseLong(mm[0].trim()) * 60000L;
                        ms += Math.round(Double.parseDouble(mm[1].trim()) * 1000.0);
                        t = ms;
                    } catch (Throwable ignored) {}
                }
                pos = end + 1;
            }
            String text = pos < line.length() ? line.substring(pos).trim() : "";
            if (t >= 0 && !text.isEmpty()) map.put(t, text);
        }
        return map;
    }

    private static String[] alignLyricExtra(String raw, int n) {
        final String[] out = new String[n];
        for (int i = 0; i < n; i++) out[i] = "";
        final TreeMap<Long, String> map = parseLrcMap(raw);
        if (map.isEmpty()) return out;
        for (int i = 0; i < n; i++) {
            final long t = sLyrT[i];
            Map.Entry<Long, String> lo = map.floorEntry(t);
            Map.Entry<Long, String> hi = map.ceilingEntry(t);
            Map.Entry<Long, String> best = null;
            long bestDiff = Long.MAX_VALUE;
            if (lo != null) {
                best = lo; bestDiff = Math.abs(t - lo.getKey());
            }
            if (hi != null && Math.abs(hi.getKey() - t) < bestDiff) {
                best = hi; bestDiff = Math.abs(hi.getKey() - t);
            }
            if (best != null && bestDiff <= 1200L) {
                final String v = best.getValue();
                if (v != null && !v.isEmpty()) out[i] = v;
            }
        }
        return out;
    }

    private static void applyLyricExtras(String transRaw, String romaRaw) {
        final int n = sLyrT.length;
        sLyrTr = alignLyricExtra(transRaw, n);
        sLyrRo = alignLyricExtra(romaRaw, n);
        try { UiShell.setLyricsExtras(sLyrTr, sLyrRo); } catch (Throwable ignored) {}
        sWorldTextDirty = true;
    }

    private static String localLrc(String path) {
        try {
            int dot = path.lastIndexOf('.');
            String lrc = (dot > 0 ? path.substring(0, dot) : path) + ".lrc";
            File f = new File(lrc);
            if (!f.isFile() || f.length() > 1024 * 1024) return "";
            StringBuilder b = new StringBuilder();
            BufferedReader r = new BufferedReader(new FileReader(f));
            String line;
            while ((line = r.readLine()) != null) b.append(line).append('\n');
            r.close();
            return b.toString();
        } catch (Throwable t) { return ""; }
    }

    private static String decodeKrc(String content) {
        try {
            byte[] raw = Base64.decode(content, Base64.DEFAULT);
            if (raw.length < 8 || raw[0] != 'k' || raw[1] != 'r' || raw[2] != 'c' || raw[3] != '1') return "";
            byte[] key = {64,71,97,119,94,50,116,71,81,54,49,45,(byte)206,(byte)210,110,105};
            byte[] b = new byte[raw.length - 4];
            for (int i = 4; i < raw.length; i++) b[i - 4] = (byte) (raw[i] ^ key[(i - 4) % 16]);
            Inflater inf = new Inflater();
            inf.setInput(b);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            while (!inf.finished()) {
                int n = inf.inflate(buf);
                if (n <= 0) break;
                out.write(buf, 0, n);
            }
            inf.end();
            return new String(out.toByteArray(), "UTF-8");
        } catch (Throwable t) {
            return "";
        }
    }

    private static String krcContentItem(Object o) {
        if (o == null || o == JSONObject.NULL) return "";
        if (o instanceof JSONArray) {
            final JSONArray arr = (JSONArray) o;
            final StringBuilder b = new StringBuilder();
            for (int i = 0; i < arr.length(); i++) b.append(krcContentItem(arr.opt(i)));
            return b.toString();
        }
        if (o instanceof JSONObject) {
            final JSONObject obj = (JSONObject) o;
            String v = obj.optString("text", "");
            if (v.isEmpty()) v = obj.optString("lyric", "");
            if (v.isEmpty()) v = obj.optString("content", "");
            return v;
        }
        return String.valueOf(o);
    }

    /** KRC 的翻译/音译在 [language:base64(JSON)] 里；type=1 意译/翻译，type=0 音译/罗马音。 */
    private static String[] krcLanguageLrc(String krc) {
        final String[] out = {"", ""};
        if (krc == null || krc.isEmpty()) return out;
        final ArrayList<Long> times = new ArrayList<>();
        final ArrayList<String> langs = new ArrayList<>();
        for (String line : krc.split("\n")) {
            if (line.startsWith("\ufeff")) line = line.substring(1);
            if (line.startsWith("[language:")) {
                int end = line.lastIndexOf(']');
                if (end > 10) langs.add(line.substring(10, end));
                continue;
            }
            if (!line.startsWith("[")) continue;
            int end = line.indexOf(']');
            if (end < 0) continue;
            String head = line.substring(1, end);
            int comma = head.indexOf(',');
            if (comma <= 0) continue;
            try {
                times.add(Long.parseLong(head.substring(0, comma).trim()));
            } catch (Throwable ignored) {}
        }
        if (times.isEmpty()) return out;
        for (String b64 : langs) {
            try {
                String decoded = new String(Base64.decode(b64, Base64.DEFAULT), "UTF-8").trim();
                final ArrayList<JSONObject> objs = new ArrayList<>();
                if (decoded.startsWith("[")) {
                    JSONArray arr = new JSONArray(decoded);
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.optJSONObject(i);
                        if (o != null) objs.add(o);
                    }
                } else {
                    JSONObject root = new JSONObject(decoded);
                    JSONArray content = root.optJSONArray("content");
                    if (content != null) {
                        for (int i = 0; i < content.length(); i++) {
                            JSONObject o = content.optJSONObject(i);
                            if (o != null) objs.add(o);
                        }
                    } else {
                        objs.add(root);
                    }
                }
                for (JSONObject obj : objs) {
                    int type = obj.optInt("type", -1);
                    JSONArray content = obj.optJSONArray("lyricContent");
                    if (content == null || (type != 0 && type != 1)) continue;
                    int n = Math.min(times.size(), content.length());
                    StringBuilder lrc = new StringBuilder();
                    for (int i = 0; i < n; i++) {
                        String text = krcContentItem(content.opt(i));
                        if (text == null) text = "";
                        text = text.replace('\n', ' ').trim();
                        long ms = Math.max(0L, times.get(i));
                        long min = ms / 60000L;
                        double sec = ((ms % 60000L) / 1000.0);
                        lrc.append(String.format(Locale.US, "[%02d:%06.3f]%s\n",
                                min, sec, text));
                    }
                    if (type == 1 && out[0].isEmpty()) out[0] = lrc.toString();
                    else if (type == 0 && out[1].isEmpty()) out[1] = lrc.toString();
                }
            } catch (Throwable ignored) {}
        }
        return out;
    }

    private static LyricData kgLyric(String hash, String title, String artist) throws Exception {
        String kw = title == null ? "" : title;
        if (artist != null && !artist.isEmpty()) kw += " " + artist;
        String h = "User-Agent: " + ua() + "\\nReferer: https://www.kugou.com/";
        JSONObject search = new JSONObject(http("GET", "https://lyrics.kugou.com/search?ver=1&man=yes&client=mobi&keyword="
                + java.net.URLEncoder.encode(kw, "UTF-8") + "&hash=" + hash + "&duration=0", h, null));
        JSONArray list = search.optJSONArray("candidates");
        if (list == null || list.length() == 0) return new LyricData();
        JSONObject c = list.optJSONObject(0);
        if (c == null) return new LyricData();
        String id = val(c, "id");
        String key = val(c, "accesskey");
        if (id.isEmpty() || key.isEmpty()) return new LyricData();
        for (int fmt = 0; fmt < 2; fmt++) {
            String fmtName = fmt == 0 ? "krc" : "lrc";
            JSONObject dl = new JSONObject(http("GET", "https://lyrics.kugou.com/download?ver=1&id=" + id
                    + "&accesskey=" + java.net.URLEncoder.encode(key, "UTF-8") + "&fmt=" + fmtName + "&charset=utf8", h, null));
            String content = val(dl, "content");
            if (content.isEmpty()) continue;
            if (fmt == 0) {
                String krc = decodeKrc(content);
                if (!krc.isEmpty() && krc.indexOf("]<") >= 0) {
                    String[] ex = krcLanguageLrc(krc);
                    return new LyricData(krc, ex[0], ex[1]);
                }
            } else {
                return new LyricData(new String(Base64.decode(content, Base64.DEFAULT), "UTF-8"), "", "");
            }
        }
        return new LyricData();
    }

    private static String neLyricField(JSONObject j, String... names) {
        if (j == null) return "";
        for (String n : names) {
            JSONObject o = j.optJSONObject(n);
            if (o != null) {
                String v = val(o, "lyric");
                if (v != null && !v.isEmpty()) return v;
            }
        }
        return "";
    }

    private static LyricData lyricFor(int src, String id, String title, String artist) throws Exception {
        if (src == 0 || src == 1) return kgLyric(id, title, artist);
        if (src == 4) {
            JSONObject j = new JSONObject(http("GET", "https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?songmid=" + id + "&format=json&nobase64=1&g_tk=5381",
                    qqH() + "\\nReferer: https://y.qq.com/portal/player.html", null));
            return new LyricData(j.optString("lyric"), j.optString("trans"), j.optString("roma"));
        }
        if (src == 2) {
            JSONObject j = new JSONObject(http("GET", "https://music.163.com/api/song/lyric?id=" + id + "&lv=-1&kv=-1&tv=-1&yv=1", neH(), null));
            JSONObject yrc = j.optJSONObject("yrc");
            String y = yrc == null ? "" : val(yrc, "lyric");
            String main = !y.isEmpty() ? y : neLyricField(j, "lrc");
            String trans = neLyricField(j, "ytlrc", "tlyric");
            String roma = neLyricField(j, "yromalrc", "romalrc");
            return new LyricData(main, trans, roma);
        }
        return new LyricData();
    }

    private static void loadLyricsAsync(final int src, final String id, final int index,
                                       final String title, final String artist) {
        clearLyrics();
        new Thread(new Runnable() {
            @Override public void run() {
                String raw = "";
                String trans = "";
                String roma = "";
                try {
                    if (src == 3) raw = localLrc(id);
                    else {
                        LyricData d = lyricFor(src, id, title, artist);
                        raw = d.main; trans = d.trans; roma = d.roma;
                    }
                } catch (Throwable ignored) {}
                final String text = raw;
                final String tr = trans;
                final String ro = roma;
                sMain.post(new Runnable() {
                    @Override public void run() {
                        if (sPlaySrc == src && sIndex == index && id.equals(sPlayId)) applyLrc(text, tr, ro);
                    }
                });
            }
        }).start();
    }

    /** 进入/离开世界的边沿：自动播放；不续播时离开即暂停。 */
    private static void pollWorldPresence() {
        boolean present = false;
        try { present = World.worldPresent(); } catch (Throwable ignored) {}
        if (present == sLastWorldPresent) return;
        sLastWorldPresent = present;
        if (present) {
            if (sAutoPlay && !sPlaying) autoStartForWorld();
        } else if (!sContinue && sPlayer != null && sPrepared && sPlaying) {
            try {
                sPlayer.pause();
                sPlaying = false;
                applyState();
            } catch (Throwable ignored) {}
        }
    }

    private static void autoStartForWorld() {
        if (sPlayer != null && sPrepared) {
            if (!sPlaying) {
                try { sPlayer.start(); sPlaying = true; applyState(); }
                catch (Throwable ignored) {}
            }
        } else if (sPlayer == null) {
            onAction("play");
        }
    }

    private static void update3dLyric() {
        if (sWorldTextDirty) {
            sWorldTextDirty = false;
            sLyrIdx = -1;
        }
        final long pos3d = sPos - (-500L + sDelay * 10L);
        if (sIndex < 0 || sLyrS.length == 0) {
            if (sLyrIdx != -1) {
                sLyrIdx = -1;
                try { World.setWorldCharStarts(new long[0]); World.setWorldText("", 0, 0); } catch (Throwable ignored) {}
            }
            return;
        }
        int i = sLyrIdx;
        if (i < 0 || i >= sLyrT.length || sLyrT[i] > pos3d) {
            i = 0;
            while (i + 1 < sLyrT.length && sLyrT[i + 1] <= pos3d) i++;
        } else {
            while (i + 1 < sLyrT.length && sLyrT[i + 1] <= pos3d) i++;
        }
        if (i != sLyrIdx) {
            sLyrIdx = i;
            long end = i + 1 < sLyrT.length ? sLyrT[i + 1] : sLyrT[i] + 8000;
            try {
                World.setWorldCharStarts(i < sLyrCS.length && sLyrCS[i] != null ? sLyrCS[i] : new long[0]);
                final StringBuilder wt = new StringBuilder(sLyrS[i] == null ? "" : sLyrS[i]);
                if ((sWorldMask & (1 << 18)) != 0 && i < sLyrTr.length
                        && sLyrTr[i] != null && !sLyrTr[i].isEmpty()) {
                    wt.append('\n').append(sLyrTr[i]);
                }
                if ((sWorldMask & (1 << 19)) != 0 && i < sLyrRo.length
                        && sLyrRo[i] != null && !sLyrRo[i].isEmpty()) {
                    wt.append('\n').append(sLyrRo[i]);
                }
                World.setWorldText(wt.toString(), sLyrT[i], end);
            } catch (Throwable ignored) {}
        }
        try { World.setWorldPos(pos3d); } catch (Throwable ignored) {}
    }

    private static String md5Hex(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] d = md.digest(text.getBytes("UTF-8"));
            StringBuilder b = new StringBuilder();
            for (byte x : d) b.append(String.format("%02x", x & 0xff));
            return b.toString();
        } catch (Throwable t) { return ""; }
    }

    private static TreeMap<String, String> kgParams(int appid, int clientver) {
        TreeMap<String, String> p = new TreeMap<>();
        p.put("dfid", sKGDev.isEmpty() ? "-" : sKGDev);
        p.put("mid", sKGMid.isEmpty() ? "-" : sKGMid);
        p.put("uuid", "-");
        p.put("appid", String.valueOf(appid));
        p.put("clientver", String.valueOf(clientver));
        p.put("clienttime", String.valueOf(System.currentTimeMillis() / 1000));
        return p;
    }

    private static String kgSignedUrl(String host, String path, TreeMap<String, String> p) throws Exception {
        StringBuilder joined = new StringBuilder();
        for (Map.Entry<String, String> e : p.entrySet()) {
            joined.append(e.getKey()).append('=').append(e.getValue());
        }
        String salt = "NVPh5oo715z5DIWAeQlhMDsWXXQV4hwt";
        p.put("signature", md5Hex(salt + joined + salt));
        StringBuilder q = new StringBuilder();
        for (Map.Entry<String, String> e : p.entrySet()) {
            if (q.length() > 0) q.append('&');
            q.append(java.net.URLEncoder.encode(e.getKey(), "UTF-8")).append('=')
                    .append(java.net.URLEncoder.encode(e.getValue(), "UTF-8"));
        }
        return "https://" + host + path + "?" + q;
    }

    private static String[] kgQrStart(int appid, int clientver, int linkAppid) throws Exception {
        TreeMap<String, String> p = kgParams(appid, clientver);
        p.put("type", "1");
        p.put("plat", "4");
        p.put("srcappid", "2919");
        p.put("qrcode_txt", "https://h5.kugou.com/apps/loginQRCode/html/index.html?appid=" + linkAppid + "&");
        String url = kgSignedUrl("login-user.kugou.com", "/v2/qrcode", p);
        String headers = "User-Agent: " + ua() + "\\ndfid: " + p.get("dfid")
                + "\\nmid: " + p.get("mid") + "\\nclienttime: " + p.get("clienttime");
        JSONObject j = new JSONObject(http("GET", url, headers, null));
        JSONObject d = j.optJSONObject("data");
        if (d == null) throw new Exception("酷狗未返回二维码");
        String key = val(d, "qrcode");
        String img = val(d, "qrcode_img");
        if (key.isEmpty() || img.isEmpty()) throw new Exception("酷狗二维码为空");
        return new String[]{key, img};
    }

    private static String[] kgQrCheck(int appid, int clientver, String key) throws Exception {
        TreeMap<String, String> p = kgParams(appid, clientver);
        p.put("plat", "4");
        p.put("appid", String.valueOf(appid));
        p.put("srcappid", "2919");
        p.put("qrcode", key);
        p.put("dev", "-");
        String url = kgSignedUrl("login-user.kugou.com", "/v2/get_userinfo_qrcode", p);
        String headers = "User-Agent: " + ua() + "\\ndfid: " + p.get("dfid")
                + "\\nmid: " + p.get("mid") + "\\nclienttime: " + p.get("clienttime");
        JSONObject j = new JSONObject(http("GET", url, headers, null));
        JSONObject d = j.optJSONObject("data");
        int status = d != null ? d.optInt("status", -1) : j.optInt("status", -1);
        String token = d == null ? "" : val(d, "token");
        String userid = d == null ? "" : val(d, "userid");
        if (userid.isEmpty() && d != null) userid = val(d, "user_id");
        return new String[]{String.valueOf(status), token, userid};
    }

    private static void closeLoginOverlay() {
        if (sLoginRoot != null) {
            ViewGroup p = (ViewGroup) sLoginRoot.getParent();
            if (p != null) p.removeView(sLoginRoot);
            if (sLoginWeb != null) sLoginWeb.destroy();
            sLoginRoot = null;
            sLoginWeb = null;
        }
    }

    private static void afterAccountLogin(int src) {
        if (src == sSource) {
            setSource(sSource);
        } else {
            pushAccounts();
        }
        refreshAccountsAsync(false);
    }

    private static void startLoginForSource(int src) {
        if (sLoginRoot != null || !sLoginProvider.isEmpty()) return;
        if (src < 0 || src > 4) return;
        if (src == 3) { toast("本地音乐无需登录"); return; }
        sLoginSrc = src;
        if (src == 4) {
            openLogin("qq");
        } else if (src == 2) {
            openLogin("netease");
        } else if (src == 0) {
            openKugouLogin(1001, 11440, 3116);
        } else {
            openKugouLogin(1001, 20489, 1005);
        }
    }

    private static void logoutSource(int src) {
        if (src < 0 || src > 4 || src == 3) return;
        try {
            if (src == 4) {
                sQQCookie = "";
                if (sPrefs != null) sPrefs.edit().remove("qq_cookie").apply();
            } else if (src == 2) {
                sNECookie = "";
                if (sPrefs != null) sPrefs.edit().remove("ne_cookie").apply();
            } else if (src == 0) {
                sKGTokenC = ""; sKGUseridC = "";
                if (sPrefs != null) sPrefs.edit().remove("kg_c_token")
                        .remove("kg_c_userid").apply();
            } else if (src == 1) {
                sKGTokenK = ""; sKGUseridK = "";
                if (sPrefs != null) sPrefs.edit().remove("kg_k_token")
                        .remove("kg_k_userid").apply();
            }
        } catch (Throwable ignored) {}
        sAccountNick[src] = "";
        sAccountMsg[src] = "";
        if (src == sSource) {
            setSource(sSource);
        } else {
            pushAccounts();
        }
        toast("已退出" + name(src));
    }

    private static String fetchQQNickname() throws Exception {
        final String cookie = sQQCookie;
        if (cookie.isEmpty()) return "";
        String uin = ckGet(cookie, "uin").replaceFirst("^[oO]", "");
        if (uin.isEmpty()) throw new Exception("QQ Cookie 缺少 uin");
        final String payload = "{\"comm\":{\"uin\":\"" + esc(uin)
                + "\",\"format\":\"json\",\"ct\":24,\"cv\":0},"
                + "\"req_0\":{\"module\":\"music.UserInfo.userInfoServer\","
                + "\"method\":\"GetLoginUserInfo\",\"param\":{}}}";
        final String raw = http("POST", "https://u.y.qq.com/cgi-bin/musicu.fcg",
                qqH() + "\\nContent-Type: application/json;charset=utf-8", payload);
        final JSONObject root = new JSONObject(raw);
        final JSONObject req = root.optJSONObject("req_0");
        if (req == null) throw new Exception("QQ 资料解析失败");
        if (req.optInt("code", -1) != 0) throw new Exception("QQ 登录可能已失效");
        final JSONObject data = req.optJSONObject("data");
        final JSONObject info = data == null ? null : data.optJSONObject("info");
        return info == null ? "" : val(info, "nick");
    }

    private static String fetchNENickname() throws Exception {
        if (sNECookie.isEmpty()) return "";
        final String raw = http("GET", "https://music.163.com/api/nuser/account/get",
                neH(), null);
        final JSONObject root = new JSONObject(raw);
        final JSONObject profile = root.optJSONObject("profile");
        if (profile == null) throw new Exception("网易云登录可能已失效");
        return val(profile, "nickname");
    }

    private static void refreshAccountsAsync(final boolean manual) {
        if (sAccountRefreshing) {
            if (manual) toast("正在刷新账号资料");
            return;
        }
        if (!loggedIn(4) && !loggedIn(2)) {
            if (manual) toast("已刷新账号状态");
            return;
        }
        sAccountRefreshing = true;
        if (manual) toast("正在刷新账号资料…");
        final String qqCookie = sQQCookie;
        final String neCookie = sNECookie;
        new Thread(new Runnable() {
            @Override public void run() {
                boolean failed = false;
                String qqNick = null, neNick = null, qqErr = null, neErr = null;
                if (!qqCookie.isEmpty()) {
                    try { qqNick = fetchQQNickname(); }
                    catch (Throwable t) { failed = true; qqErr = t.getMessage(); }
                }
                if (!neCookie.isEmpty()) {
                    try { neNick = fetchNENickname(); }
                    catch (Throwable t) { failed = true; neErr = t.getMessage(); }
                }
                final boolean fail = failed;
                final String fq = qqNick, fn = neNick, eq = qqErr, en = neErr;
                if (sMain == null) { sAccountRefreshing = false; return; }
                sMain.post(new Runnable() {
                    @Override public void run() {
                        if (!sQQCookie.isEmpty() && sQQCookie.equals(qqCookie)) {
                            if (fq != null) {
                                sAccountNick[4] = fq;
                                sAccountMsg[4] = "";
                            } else if (eq != null) {
                                sAccountMsg[4] = "QQ 资料刷新失败";
                            }
                        }
                        if (!sNECookie.isEmpty() && sNECookie.equals(neCookie)) {
                            if (fn != null) {
                                sAccountNick[2] = fn;
                                sAccountMsg[2] = "";
                            } else if (en != null) {
                                sAccountMsg[2] = "网易云资料刷新失败";
                            }
                        }
                        sAccountRefreshing = false;
                        pushAccounts();
                        if (manual) toast(fail ? "账号资料刷新未完成" : "账号资料已刷新");
                    }
                });
            }
        }).start();
    }

    /** 酷狗概念版每日听歌奖励；直接请求官方网关，不需要本地服务库。 */
    private static String kgClaimVip(int src) {
        final String token = kgTokenFor(src);
        final String uid = kgUidFor(src);
        if (token.isEmpty()) return "请先登录酷狗概念版";
        final String day = new java.text.SimpleDateFormat("yyyy-MM-dd")
                .format(new java.util.Date());
        try {
            TreeMap<String, String> p = kgParams(src == 0 ? 3116 : 1005,
                    src == 0 ? 11440 : 20489);
            p.put("token", token);
            p.put("userid", uid);
            p.put("source_id", "90139");
            p.put("receive_day", day);
            final String body = "{\"receive_day\":\"" + esc(day) + "\"}";
            final String raw = kgRequest(src, "POST",
                    "/youth/v1/recharge/receive_vip_listen_song", p, body, "");
            final JSONObject root = new JSONObject(raw);
            final int ec = root.optInt("error_code", -1);
            final int st = root.optInt("status", 0);
            if (ec == 0 && st == 1) return "签到成功，24 小时会员已到账";
            if (ec == 131001) return "今日已签到，24 小时会员已到账";
            if (ec == 297002) return "今日会员奖励已领取";
            String reason = val(root, "error_msg");
            if (reason.isEmpty()) reason = val(root, "msg");
            if (reason.isEmpty()) reason = val(root, "message");
            if (reason.isEmpty()) return "签到失败 (" + ec + ")";
            return reason;
        } catch (Throwable t) {
            return "签到失败: " + t.getMessage();
        }
    }

    private static void claimConceptVip(final int src) {
        if (src != 0) {
            toast("仅酷狗概念版支持签到领会员");
            return;
        }
        if (!loggedIn(0)) {
            sAccountMsg[0] = "请先登录酷狗概念版";
            pushAccounts();
            toast(sAccountMsg[0]);
            return;
        }
        toast("正在签到…");
        new Thread(new Runnable() {
            @Override public void run() {
                final String result = kgClaimVip(0);
                if (sMain == null) return;
                sMain.post(new Runnable() {
                    @Override public void run() {
                        if (!loggedIn(0)) return;
                        sAccountMsg[0] = result;
                        pushAccounts();
                        toast(result);
                    }
                });
            }
        }).start();
    }

    private static void finishKugouLogin(int linkAppid, boolean ok, String token, String userid) {
        closeLoginOverlay();
        final int target = (linkAppid == 3116) ? 0 : 1;
        sLoginProvider = "";
        sLoginSrc = -1;
        if (ok && token != null && !token.isEmpty()) {
            if (linkAppid == 3116) {
                sKGTokenC = token; sKGUseridC = userid;
            } else {
                sKGTokenK = token; sKGUseridK = userid;
            }
            try {
                if (sPrefs != null) {
                    sPrefs.edit()
                            .putString(linkAppid == 3116 ? "kg_c_token" : "kg_k_token", token)
                            .putString(linkAppid == 3116 ? "kg_c_userid" : "kg_k_userid", userid)
                            .apply();
                }
            } catch (Throwable ignored) {}
            sAccountNick[target] = "";
            sAccountMsg[target] = "";
            UiShell.setQr(null, 0, "登录成功");
            afterAccountLogin(target);
            toast("酷狗登录成功");
        } else {
            UiShell.setQr(null, 0, "登录已取消");
        }
        Log.i("ImmerseLogin", "kugou finish linkAppid=" + linkAppid + " ok=" + ok);
    }

    private static void openKugouLogin(final int appid, final int clientver, final int linkAppid) {
        if (sLoginRoot != null) return;
        if (!sLoginProvider.isEmpty()) return;
        if (sLoginSrc < 0) sLoginSrc = (linkAppid == 3116) ? 0 : 1;
        sLoginProvider = "kugou";
        Log.i("ImmerseLogin", "kugou open appid=" + appid + " link=" + linkAppid);
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final String[] qr = kgQrStart(appid, clientver, linkAppid);
                    sMain.post(new Runnable() {
                        @Override public void run() { showKugouQr(appid, clientver, linkAppid, qr[0], qr[1]); }
                    });
                } catch (final Throwable t) {
                    sMain.post(new Runnable() {
                        @Override public void run() {
                            sLoginProvider = "";
                            sLoginSrc = -1;
                            toast("酷狗出码失败: " + t.getMessage());
                        }
                    });
                }
            }
        }).start();
    }

    private static void showKugouQr(final int appid, final int clientver, final int linkAppid, final String key, final String img) {
        if (sLoginRoot != null) return;
        final FrameLayout root = new FrameLayout(sActivity);
        root.setBackgroundColor(Color.argb(245, 0, 0, 0));
        final WebView web = new WebView(sActivity);
        web.setBackgroundColor(Color.WHITE);
        WebSettings st = web.getSettings();
        st.setJavaScriptEnabled(true);
        st.setUserAgentString(ua());
        root.addView(web, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        TextView close = new TextView(sActivity);
        close.setText("取消");
        close.setTextColor(Color.WHITE);
        close.setBackgroundColor(Color.argb(200, 30, 30, 30));
        close.setPadding(28, 14, 28, 14);
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finishKugouLogin(linkAppid, false, "", ""); }
        });
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        clp.topMargin = 24; clp.rightMargin = 24;
        root.addView(close, clp);
        View content = sActivity.findViewById(android.R.id.content);
        if (!(content instanceof ViewGroup)) {
            web.destroy(); sLoginProvider = ""; sLoginSrc = -1; return;
        }
        ((ViewGroup) content).addView(root, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        sLoginRoot = root;
        sLoginWeb = web;
        String src = img.startsWith("data:") ? img : "data:image/png;base64," + img;
        String html = "<html><head><meta name='viewport' content='width=device-width,initial-scale=1'></head>"
                + "<body style='margin:0;background:#111;color:#eee;font-family:sans-serif;text-align:center'>"
                + "<h3 style='margin:24px 0 12px'>酷狗扫码登录</h3>"
                + "<img src='" + src + "' style='width:min(70vw,340px);height:min(70vw,340px);background:#fff;padding:12px;border-radius:16px'/>"
                + "<p style='margin-top:18px'>请用酷狗 App 扫码并确认</p></body></html>";
        web.loadDataWithBaseURL("https://h5.kugou.com/", html, "text/html", "UTF-8", null);
        UiShell.setQr(null, 0, "酷狗扫码登录中…");
        new Thread(new Runnable() {
            @Override public void run() {
                for (int i = 0; i < 180; i++) {
                    if (sLoginWeb == null || !"kugou".equals(sLoginProvider)) return;
                    try {
                        final String[] r = kgQrCheck(linkAppid, clientver, key);
                        int status = Integer.parseInt(r[0]);
                        if (status == 4) {
                            sMain.post(new Runnable() {
                                @Override public void run() { finishKugouLogin(linkAppid, true, r[1], r[2]); }
                            });
                            return;
                        }
                        if (status == 0) {
                            sMain.post(new Runnable() {
                                @Override public void run() {
                                    toast("二维码已过期");
                                    finishKugouLogin(linkAppid, false, "", "");
                                }
                            });
                            return;
                        }
                    } catch (Throwable ignored) {}
                    try { Thread.sleep(1200); } catch (InterruptedException e) { return; }
                }
                sMain.post(new Runnable() {
                    @Override public void run() { finishKugouLogin(linkAppid, false, "", ""); }
                });
            }
        }).start();
    }

    private static void finishLogin(final boolean ok, final String cookie) {
        if (sMain != null && sLoginPoll != null) sMain.removeCallbacks(sLoginPoll);
        sLoginPoll = null;
        if (sLoginRoot != null) {
            ViewGroup p = (ViewGroup) sLoginRoot.getParent();
            if (p != null) p.removeView(sLoginRoot);
            if (sLoginWeb != null) sLoginWeb.destroy();
            sLoginRoot = null; sLoginWeb = null;
        }
        final String provider = sLoginProvider;
        final int target = sLoginSrc >= 0 ? sLoginSrc
                : ("qq".equals(provider) ? 4 : ("netease".equals(provider) ? 2 : sSource));
        sLoginSrc = -1;
        sLoginProvider = "";
        sLoginDomain = "";
        sLoginExchanging = false;
        Log.i("ImmerseLogin", "finish " + provider + " ok=" + ok + " len=" + (cookie == null ? 0 : cookie.length()));
        if (ok && cookie != null && !cookie.isEmpty()) {
            if ("qq".equals(provider)) sQQCookie = cookie;
            else if ("netease".equals(provider)) sNECookie = cookie;
            try {
                if (sPrefs != null) {
                    sPrefs.edit().putString("qq".equals(provider) ? "qq_cookie" : "ne_cookie", cookie).apply();
                }
            } catch (Throwable ignored) {}
            sAccountNick[target] = "";
            sAccountMsg[target] = "";
            UiShell.setQr(null, 0, "登录成功");
            afterAccountLogin(target);
            toast("登录成功");
        } else {
            UiShell.setQr(null, 0, "登录已取消");
        }
    }

    private static void openLogin(final String provider) {
        if (sLoginRoot != null) return;
        final String domain = "qq".equals(provider) ? "https://y.qq.com"
                : "netease".equals(provider) ? "https://music.163.com" : "";
        if (domain.isEmpty()) { toast("当前源不支持网页登录"); return; }
        if (sLoginSrc < 0) sLoginSrc = "qq".equals(provider) ? 4 : 2;
        sLoginProvider = provider;
        sLoginDomain = domain;
        sLoginExchanging = false;
        Log.i("ImmerseLogin", "open " + provider + " " + domain);
        final FrameLayout root = new FrameLayout(sActivity);
        root.setBackgroundColor(Color.argb(235, 0, 0, 0));
        final WebView web = new WebView(sActivity);
        web.setBackgroundColor(Color.WHITE);
        WebSettings st = web.getSettings();
        st.setJavaScriptEnabled(true);
        st.setDomStorageEnabled(true);
        st.setUserAgentString(ua());
        st.setSupportMultipleWindows(false);
        st.setJavaScriptCanOpenWindowsAutomatically(false);
        web.setLayerType(View.LAYER_TYPE_SOFTWARE, null);
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                view.loadUrl("javascript:(function(){try{window.open=function(u){location.href=u;return null;};}catch(e){}try{var a=document.querySelectorAll('a[target=_blank]');for(var i=0;i<a.length;i++)a[i].target='_self';}catch(e){}})()");
            }
        });
        root.addView(web, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        TextView close = new TextView(sActivity);
        close.setText("取消");
        close.setTextColor(Color.WHITE);
        close.setBackgroundColor(Color.argb(200, 30, 30, 30));
        close.setPadding(28, 14, 28, 14);
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finishLogin(false, ""); }
        });
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        clp.topMargin = 24; clp.rightMargin = 24;
        root.addView(close, clp);
        View content = sActivity.findViewById(android.R.id.content);
        if (!(content instanceof ViewGroup)) {
            web.destroy(); sLoginProvider = ""; sLoginDomain = ""; sLoginSrc = -1; return;
        }
        ((ViewGroup) content).addView(root, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        sLoginRoot = root; sLoginWeb = web;
        UiShell.setQr(null, 0, "网页登录中…");
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        try {
            Method m = CookieManager.class.getMethod("setAcceptThirdPartyCookies", WebView.class, boolean.class);
            m.invoke(cm, web, true);
        } catch (Throwable ignored) {}
        web.loadUrl("qq".equals(provider) ? "https://y.qq.com/n/ryqq_v2/profile" : "https://music.163.com/#/login");
        sLoginPoll = new Runnable() {
            @Override public void run() {
                if (sLoginWeb == null) return;
                StringBuilder all = new StringBuilder();
                String[] urls = "qq".equals(sLoginProvider)
                        ? new String[]{"https://y.qq.com", "https://qq.com", "https://graph.qq.com", "https://ptlogin2.qq.com"}
                        : new String[]{"https://music.163.com", "https://m.music.163.com"};
                for (String u : urls) {
                    String c = CookieManager.getInstance().getCookie(u);
                    if (c != null && !c.isEmpty()) {
                        if (all.length() > 0) all.append("; ");
                        all.append(c);
                    }
                }
                String ck = all.toString();
                boolean ok = "qq".equals(sLoginProvider)
                        ? (ck.contains("qm_keyst=") || ck.contains("qqmusic_key="))
                        : ck.contains("MUSIC_U=");
                if (ok) {
                    finishLogin(true, ck);
                } else if ("qq".equals(sLoginProvider) && !sLoginExchanging
                        && ck.contains("p_skey=") && !ck.isEmpty()) {
                    sLoginExchanging = true;
                    final String base = ck;
                    new Thread(new Runnable() {
                        @Override public void run() {
                            final String extra = qqExchange(base);
                            sMain.post(new Runnable() {
                                @Override public void run() {
                                    sLoginExchanging = false;
                                    if (!extra.isEmpty()) {
                                        finishLogin(true, base + "; " + extra);
                                    } else if (sMain != null) {
                                        sMain.postDelayed(sLoginPoll, 700);
                                    }
                                }
                            });
                        }
                    }).start();
                } else if (sMain != null) {
                    sMain.postDelayed(this, 700);
                }
            }
        };
        sMain.postDelayed(sLoginPoll, 700);
    }

    private static void applyWorld() {
        float dist = 1.0f + 0.09f * sDist;
        float lift = 0.015f * sLift;
        float px = 0.0020f + 0.00028f * sPx;
        World.setWorldLayout(dist, lift, 1.25f, 0.45f, px);
        World.setWorldRing(0.18f, 1.30f);
        // 随视角转动需要位置跟随作为基础：打开它时同时点亮「跟随玩家」，
        // 避免玩家走动后字被留在原地。UI 也能看到真实的跟随状态。
        if ((sWorldMask & (1 << 14)) != 0) sWorldMask |= (1 << 2);
        World.setWorldFollow((sWorldMask & (1 << 2)) != 0, (sWorldMask & (1 << 3)) != 0,
                (sWorldMask & (1 << 4)) != 0, (sWorldMask & (1 << 10)) != 0);
        World.setWorldEnabled((sWorldMask & 1) != 0);
        World.setWorldReveal((sWorldMask & (1 << 5)) != 0);
        World.setWorldPop((sWorldMask & (1 << 9)) != 0);
        World.setWorldScheme(sWorldScheme);
        World.setWorldGlow((sWorldMask & (1 << 11)) != 0);
        World.setWorldGlowStrength(sGlow / 100f);
        World.setWorldGroundGlow((sWorldMask & (1 << 12)) != 0);
        World.setWorldMerge((sWorldMask & (1 << 8)) != 0);
        World.setWorldWall((sWorldMask & (1 << 6)) != 0);
        World.setWorldFaceLock((sWorldMask & (1 << 7)) != 0);
        World.setWorldWiggle((sWorldMask & (1 << 13)) != 0);
        World.setWorldViewFollow((sWorldMask & (1 << 14)) != 0);
        World.setWorldInertia((sWorldMask & (1 << 15)) != 0);
        // 跑动后退的总开关在 mask bit10；关闭时必须真的把强度写成 0，
        // 否则滑条保留的百分比会继续让歌词后移。
        World.setWorldAdaptiveStrength((sWorldMask & (1 << 10)) != 0 ? sAdapt / 100f : 0f);
        World.setWorldPopPreset(sPopPreset);
        World.setWorldExitPreset(sExitPreset);
        UiShell.setWorld(sWorldMask, sDist, sLift, sPx, sAdapt, sDelay, sGlow, sGround);
        UiShell.setWorldAnimations(sPopPreset, sExitPreset);
    }
    private static void setWorldBit(int bit, boolean on) {
        if (on) sWorldMask |= (1 << bit); else sWorldMask &= ~(1 << bit);
    }
    private static void worldAction(String key, int val) {
        switch (key) {
            case "3d": setWorldBit(0, val != 0); break;
            case "follow": setWorldBit(2, val != 0); break;
            case "followv": setWorldBit(3, val != 0); break;
            case "keep": setWorldBit(4, val != 0); break;
            case "reveal": setWorldBit(5, val != 0); break;
            case "wall": setWorldBit(6, val != 0); break;
            case "facelock": setWorldBit(7, val != 0); break;
            case "merge": setWorldBit(8, val != 0); break;
            case "pop": setWorldBit(9, val != 0); break;
            case "adaptive": setWorldBit(10, val != 0); sWorldTextDirty = true; break;
            case "scheme": sWorldScheme = Math.max(0, Math.min(1, val)); break;
            case "glow": setWorldBit(11, val != 0); break;
            case "groundglow": setWorldBit(12, val != 0); break;
            case "wiggle": setWorldBit(13, val != 0); break;
            case "viewfollow": setWorldBit(14, val != 0); break;
            case "inertia": setWorldBit(15, val != 0); break;
            case "trans": setWorldBit(18, val != 0); sWorldTextDirty = true; break;
            case "roma": setWorldBit(19, val != 0); sWorldTextDirty = true; break;
            case "dist": sDist = clampPct(val); break;
            case "lift": sLift = clampPct(val); break;
            case "px": sPx = clampPct(val); break;
            case "adaptstr": sAdapt = clampPct(val); sWorldTextDirty = true; break;
            case "delay": sDelay = clampPct(val); break;
            case "glowstr": sGlow = clampPct(val); break;
            case "poppreset":
                sPopPreset = Math.max(0, Math.min(2, val));
                setWorldBit(9, true);
                break;
            case "exitpreset": sExitPreset = Math.max(0, Math.min(4, val)); break;
            default: return;
        }
        applyWorld();
    }
    private static int clampPct(int v) { return Math.max(0, Math.min(100, v)); }

    public static void onAction(String action) {
        if (action == null || action.isEmpty()) return;
        String n = action, v = "";
        int eq = action.indexOf('=');
        if (eq > 0) { n = action.substring(0, eq); v = action.substring(eq + 1); }
        try {
            if ("play".equals(n)) {
                if (sPlayer != null && sPrepared && !sPlaying) {
                    sPlayer.start(); sPlaying = true; applyState();
                } else if (sPlayer == null && sIndex >= 0) {
                    playIndex(sIndex);
                } else if (sPlayer == null && sIndex < 0) {
                    if (sQueueView && !T.isEmpty()) playIndex(0);
                    else if (!DP.isEmpty()) playDisplay(0);
                    else if (!T.isEmpty()) playIndex(0);
                }
            } else if ("pause".equals(n)) {
                if (sPlayer != null && sPlayMode >= 0 && sPlaying) {
                    sPlayer.pause(); sPlaying = false; applyState();
                }
            } else if ("next".equals(n)) { next(false); }
            else if ("prev".equals(n)) { prev(); }
            else if ("seek".equals(n)) {
                int pct = clampPct(parseInt(v));
                if (sPlayer != null && sPrepared && sDur > 0) {
                    sPos = sDur * pct / 100; sPlayer.seekTo(sPos); applyState();
                }
            } else if ("seek.ms".equals(n)) {
                // 歌词页拖到某行后点右侧按钮：按毫秒定位，暂停时也开始播放。
                final long ms = parseLong(v);
                if (sPlayer != null && sPrepared && sDur > 0) {
                    sPos = (int) Math.max(0L, Math.min((long) sDur, ms));
                    sPlayer.seekTo(sPos);
                    if (!sPlaying) {
                        try { sPlayer.start(); sPlaying = true; } catch (Throwable ignored) {}
                    }
                    applyState();
                }
            } else if ("volume.live".equals(n)) {
                // 拖动中实时调音量：只作用于当前播放器，不写配置、不触发 UI 重绑。
                sVolume = clampPct(parseInt(v));
                if (sPlayer != null) {
                    applyPlayerVolume(sPlayer);
                }
            }
            else if ("volume".equals(n)) { sVolume = clampPct(parseInt(v)); applyPlayerVolume(sPlayer); updateControls(); }
            else if ("playmode".equals(n)) { sPlayMode = Math.max(0, Math.min(3, parseInt(v))); sLoop = sPlayMode == 3; updateControls(); applyState(); }
            else if ("toggle.loop".equals(n)) { sLoop = "1".equals(v); if (sLoop) sPlayMode = 3; else if (sPlayMode == 3) sPlayMode = 0; updateControls(); applyState(); }
            else if ("queue.select".equals(n)) {
                int qi = parseInt(v);
                if (sQueueView) playIndex(qi); else playDisplay(qi);
            }
            else if ("source.select".equals(n)) { setSource(parseInt(v)); }
            else if ("source.next".equals(n)) { setSource((sSource + 1) % 5); }
            else if ("search".equals(n)) { sKeyword = v; doSearchAsync(v); }
            else if ("sort".equals(n)) { sSort = parseInt(v); sortList(); if (sTab == 0) sSearchPage = currentPage(); else if (sTab == 1) sRankPage = currentPage(); pushList(); }
            else if (n.startsWith("qlist.")) { handleQueueAction(n, v); }
            else if ("queue".equals(n)) { sQueueView = !sQueueView; updateControls(); pushList(); }
            else if ("tab".equals(n)) { showTab(parseInt(v)); }
            else if ("subtab".equals(n)) {
                final String[] tabs = recTabsForSource(sSource);
                final int idx = parseInt(v);
                if (idx >= 0 && idx < tabs.length) {
                    sRecTabBySrc[sSource] = idx;
                    loadRecTabAsync(sSource, idx);
                }
            }
            else if ("alpha".equals(n) || "alpha.cycle".equals(n)) { sAlpha = parseInt(v); updateControls(); }
            else if ("guiGate".equals(n)) { sGuiGate = "1".equals(v); UiShell.setGuiGate(sGuiGate ? 1 : 0); }
            else if ("reverb.toggle".equals(n)) { sReverb = "1".equals(v); UiShell.setMineToggles(sReverb, sUpload, sMiniOff); }
            else if ("upload.toggle".equals(n)) { sUpload = "1".equals(v); UiShell.setMineToggles(sReverb, sUpload, sMiniOff); }
            else if ("mini.toggle".equals(n)) { sMiniOff = "1".equals(v); UiShell.setMineToggles(sReverb, sUpload, sMiniOff); }
            else if ("minicover.toggle".equals(n)) { sMiniCover = "1".equals(v); UiShell.setMiniCover(sMiniCover); }
            else if ("autoPlay".equals(n)) {
                sAutoPlay = "1".equals(v);
                updateControls();
                if (sAutoPlay && sLastWorldPresent && !sPlaying) autoStartForWorld();
            }
            else if ("continueOutsideWorld".equals(n)) {
                sContinue = "1".equals(v);
                updateControls();
                if (!sContinue && !sLastWorldPresent && sPlayer != null && sPrepared && sPlaying) {
                    try { sPlayer.pause(); sPlaying = false; applyState(); }
                    catch (Throwable ignored) {}
                }
            }
            else if ("language".equals(n)) { sEnglish = "1".equals(v); updateControls(); }
            else if ("font.mode".equals(n)) {
                final int mode = parseInt(v);
                sWorldFontMode = (mode == 2) ? 2 : 0;
                sWorldFontFile = "";
                applyWorldFont();
                saveUiConfig();
                pushFontData();
            }
            else if ("font.pick".equals(n)) {
                final String name = unb64(v);
                if (findFontPath(name).isEmpty()) {
                    toast("字体文件不存在：" + name);
                } else {
                    sWorldFontMode = 3;
                    sWorldFontFile = name;
                    applyWorldFont();
                    saveUiConfig();
                    pushFontData();
                }
            }
            else if ("font.import".equals(n)) {
                startFontImport();
            }
            else if ("world.reset".equals(n)) {
                sWorldMask = kWorldDefaultMask;
                sDist = 22; sLift = 28; sPx = 20; sAdapt = 40; sDelay = 50;
                sGlow = 20; sGround = 0;
                sPopPreset = 0; sExitPreset = 0;
                sWorldScheme = 0;
                sWorldFontMode = 0; sWorldFontFile = "";
                sWorldTextDirty = true;
                applyWorld();
                applyWorldFont();
                pushFontData();
            }
            else if (n.startsWith("world.live.")) { worldAction(n.substring("world.live.".length()), parseInt(v)); }
            else if (n.startsWith("world.")) { worldAction(n.substring(6), parseInt(v)); }
            else if ("login.qr".equals(n)) {
                startLoginForSource(sSource);
            }
            else if ("vip.claim".equals(n)) {
                claimConceptVip(sSource);
            }
            else if ("account.login".equals(n)) {
                startLoginForSource(parseInt(v));
            }
            else if ("account.logout".equals(n)) {
                logoutSource(parseInt(v));
            }
            else if ("account.claim".equals(n)) {
                claimConceptVip(parseInt(v));
            }
            else if ("account.refresh".equals(n)) {
                refreshAccountsAsync(true);
            }
            else if ("accountpage.open".equals(n)) {
                // 打开账号管理时顺便刷新可用的昵称/会话状态。
                refreshAccountsAsync(false);
            }
            else if ("favorite.toggle".equals(n)) {
                toggleFavAsync(sPlaySrc, sPlayId, "");
            }
            else if ("favtrack".equals(n)) {
                final int fi = parseInt(v);
                final String loc = sQueueView
                        ? (fi >= 0 && fi < P.size() ? P.get(fi) : null)
                        : (fi >= 0 && fi < DP.size() ? DP.get(fi) : null);
                if (loc != null && !loc.isEmpty()) {
                    int fsrc = sQueueView ? sQueueSource : sSource;
                    String fid = loc;
                    if (loc.length() > 3 && loc.charAt(0) == 'x' && loc.charAt(2) == ':') {
                        final int ts = loc.charAt(1) - '0';
                        if (ts >= 0 && ts <= 4) { fsrc = ts; fid = loc.substring(3); }
                    }
                    toggleFavAsync(fsrc, fid, "");
                }
            }
            else if ("playlist.open".equals(n)) { openPlaylistAsync(parseInt(v)); }
            else if ("playlist.back".equals(n)) {
                sFavPlaylistOpen = false;
                cancelListLoading();
                UiShell.setPlaylists(sPlaylists.toArray(new String[0]), 0);
            }
            else if ("search.item".equals(n) || "search.back".equals(n) || "filter".equals(n) || "lyric".equals(n)  || "mine".equals(n) || "settings.open".equals(n) || "settings.close".equals(n) || "worldpage.open".equals(n) || "worldpage.close".equals(n) || "form.collapse".equals(n) || "form.close".equals(n) || "source.open".equals(n) || "source.pick".equals(n) || "playmode.fake".equals(n)) { }
            else { /* UI 本地状态动作，无需后端 */ }
            if ("volume".equals(n) || "playmode".equals(n) || "toggle.loop".equals(n)
                    || "alpha".equals(n) || "alpha.cycle".equals(n) || "guiGate".equals(n)
                    || "reverb.toggle".equals(n) || "upload.toggle".equals(n)
                    || "mini.toggle".equals(n) || "minicover.toggle".equals(n) || "autoPlay".equals(n)
                    || "continueOutsideWorld".equals(n) || "language".equals(n)
                    || "world.reset".equals(n)
                    || (n.startsWith("world.") && !n.startsWith("world.live."))) {
                saveUiConfig();
            }
        } catch (Throwable t) {
            toast("动作异常: " + t);
        }
    }
    private static final class LyricData {
        final String main;
        final String trans;
        final String roma;
        LyricData() { this("", "", ""); }
        LyricData(String main, String trans, String roma) {
            this.main = main == null ? "" : main;
            this.trans = trans == null ? "" : trans;
            this.roma = roma == null ? "" : roma;
        }
    }

    private static int parseInt(String s) { try { return Integer.parseInt(s); } catch (Throwable t) { return 0; } }
    private static long parseLong(String s) { try { return Long.parseLong(s); } catch (Throwable t) { return 0L; } }
}
