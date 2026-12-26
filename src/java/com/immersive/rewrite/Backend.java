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
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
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
    private static final int[] sRecTabBySrc = new int[]{-1, -1, -1, -1, -1, -1, -1};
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
    /** 6.7.38：是否加载歌曲封面（关：不下载也不显示，封面位用首字母）。 */
    private static boolean sCoverLoad = true;
    private static boolean sLastWorldPresent;
    // 默认：3D 开、逐词显示开、字体发光/穿墙关；方向锁定关，其余跟随组 5 项开；
    // 逐字抖动/相邻字合并/弹出特效开；地面发光关。
    private static final int kWorldDefaultMask = 1 | (1 << 2) | (1 << 4) | (1 << 5)
            | (1 << 8) | (1 << 9) | (1 << 10) | (1 << 13) | (1 << 14) | (1 << 15);
    private static int sWorldMask = kWorldDefaultMask;
    private static int sDist = 22, sLift = 28, sPx = 20, sAdapt = 40, sDelay = 50, sGlow = 20, sGround = 0;
    /** 3D 歌词颜色预设下标：0 = 白，1..6 同 UI 配色预设。 */
    private static int sWorldColor = 0;
    private static final int[] WORLD_COLORS = {0xFFFFFFFF, 0xFFE7B26B, 0xFF72B8E8, 0xFF8FC98A, 0xFFB39AE8, 0xFFEA8D78, 0xFFE89AB8};
    private static int worldColorArgb(int idx) { final int i = Math.max(0, Math.min(WORLD_COLORS.length - 1, idx)); return WORLD_COLORS[i]; }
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
    /** 6.7.41：队列来源页签的身份键（"" = 非推荐 / 未按身份记录，如 pin 已取消）。 */
    private static String sPlayRecKey = "";
    private static String sPlayRecPinId = "";
    /** 6.7.41：各（源,页签身份）当天今日歌单的内存主表（避免多路共用 TL_* 互相覆盖）。 */
    private static final java.util.HashMap<String, Page> sTodayMem = new java.util.HashMap<>();
    /** 6.7.41：各（源,页签身份）当前已知的置顶歌单 id（用于追加后同步刷置顶页签显示）。 */
    private static final java.util.HashMap<String, String> sTodayPinId = new java.util.HashMap<>();
    /** 6.7.41：今日歌单文件里的当天日期，供 sTick 跨天检测。 */
    private static String sTodayDateStr = "";
    private static long sRecDateCheckAt = 0L;
    private static int sTlScrollGen = 0;
    private static boolean sBootPinRestored = false;
    private static boolean sBootHomeRestored = false;
    private static int sBootHomeTab = 1;
    private static boolean sBootMineOpen = false;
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
    /** 6.5.24：Spotify 网页登录后的 Cookie（含 sp_dc）。 */
    private static String sSPCookie = "";
    /** 6.5.36：YouTube Music 的 Google 登录 Cookie（SAPISID / __Secure-3PSID 等）。 */
    private static String sYTCookie = "";
    private static String sNECookie = "";
    /** 多账号中心：按音源下标保存昵称/状态消息；与当前浏览音源解耦。 */
    private static final String[] sAccountNick = new String[]{"", "", "", "", "", "", ""};
    private static final String[] sAccountMsg = new String[]{"", "", "", "", "", "", ""};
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
            // 6.5.23：播放中每 3 秒把位置写盘（以前只有换歌/换队列才写，
            // 所以「播到哪一秒」重启后总是 0）。
            if (sPlaying && sPos > 0 && now - sLastQueueSaveMs >= 3000L) {
                sLastQueueSaveMs = now;
                saveQueue();
            }
            if (now >= sRecDateCheckAt) {
                sRecDateCheckAt = now + 60000L;
                try { tickTodayDayChange(); } catch (Throwable ignored) {}
            }
            try { UiShell.tickTheme(now); } catch (Throwable ignored) {}
            try { UiShell.tickGuiGate(now); } catch (Throwable ignored) {}
            sMain.postDelayed(this, 100);
        }
    };

    /** 6.5.18：launcher 的模组配置（<modRoot>/config/config.json）。
     *  以前 config.schema.json 里声明的字段没人读，菜单形同摆设。这里读两个：
     *  enabled = 总开关（关 = 不挂载面板，不显示任何沉浸播放 UI）；
     *  language = zh/en（写进同名的 sEnglish 开关，重启生效）。 */
    private static boolean sModEnabled = true;

    private static void applyLauncherConfig() {
        try {
            if (sModRoot == null || sModRoot.isEmpty()) return;
            final File f = new File(sModRoot + "/config/config.json");
            if (!f.isFile()) return;
            final BufferedReader r = new BufferedReader(new java.io.InputStreamReader(
                    new java.io.FileInputStream(f), "UTF-8"));
            final StringBuilder sb = new StringBuilder();
            String ln;
            while ((ln = r.readLine()) != null) sb.append(ln).append('\n');
            r.close();
            final JSONObject o = new JSONObject(sb.toString());
            if (o.has("enabled")) sModEnabled = o.optBoolean("enabled", true);
            final String lang = o.optString("language", "");
            if ("en".equalsIgnoreCase(lang)) sEnglish = true;
            else if ("zh".equalsIgnoreCase(lang)) sEnglish = false;
        } catch (Throwable ignored) {
        }
    }

    /** 6.5.82：当前是不是 Minecraft 自己的 Activity（LeviLauncher 进程里还有启动器的 MainActivity）。 */
    private static boolean isMcActivity(Activity a) {
        if (a == null) return false;
        String n = a.getClass().getName();
        if (n.contains("Loading")) return false;
        // LeviLauncher 里 Minecraft 的 Activity 是 org.levimc.launcher.core.minecraft.MinecraftActivity
        // （自检日志实测），不能被 org.levimc 前缀一刀切掉
        if (n.contains("MinecraftActivity")) return true;
        if (n.startsWith("com.mojang.minecraftpe.")) return true;
        if (n.startsWith("org.levimc")) return false;
        return n.contains("minecraft") || n.contains("Mojang");
    }

    private static boolean sAaWatcher = false;
    private static android.app.Application sAaApp;
    private static android.app.Application.ActivityLifecycleCallbacks sAaCb;

    /** 6.5.82：监听 Activity 生命周期。启动时 findCurrentActivity 拿到的可能还是启动器的
     *  MainActivity（群里实测；正确应挂 Minecraft activity）。在这里等 Minecraft 的 Activity
     *  创建/回到前台时，把 sActivity 和 UI 挂载迁过去（UiShell.attach 换 Activity 会先卸旧的）。 */
    private static void watchActivities(final Activity seed) {
        if (sAaWatcher) return;
        try {
            final android.app.Application app = seed.getApplication();
            if (app == null) { spDiag("activity watch FAIL: no Application"); return; }
            sAaCb = new android.app.Application.ActivityLifecycleCallbacks() {
                @Override public void onActivityCreated(Activity a, android.os.Bundle b) { adoptActivity(a); }
                @Override public void onActivityStarted(Activity a) {}
                @Override public void onActivityResumed(Activity a) { adoptActivity(a); }
                @Override public void onActivityPaused(Activity a) {}
                @Override public void onActivityStopped(Activity a) {}
                @Override public void onActivitySaveInstanceState(Activity a, android.os.Bundle b) {}
                @Override public void onActivityDestroyed(Activity a) {
                    if (a == sActivity && isMcActivity(a)) {
                        try { UiShell.detach(true); } catch (Throwable ignored) {}
                    }
                }
            };
            app.registerActivityLifecycleCallbacks(sAaCb);
            sAaApp = app;
            sAaWatcher = true;
            spDiag("activity watch start on " + seed.getClass().getName());
        } catch (Throwable t) { spDiag("activity watch FAIL " + t); }
    }

    /** 6.5.82：把 Activity 引用和 UI 迁到 Minecraft 的 Activity 上。 */
    private static void adoptActivity(final Activity a) {
        if (a == null || !sStarted) return;
        if (!sModEnabled) return;
        if (!isMcActivity(a)) return;
        // 6.5.83：同一个 Activity 但 UI 已被卸掉（destroy 后重建）也要重新挂
        if (a == sActivity && UiShell.isMounted()) return;
        final String prev = sActivity == null ? "<null>" : sActivity.getClass().getName();
        sActivity = a;
        spDiag("activity adopt " + prev + " -> " + a.getClass().getName());
        // 6.5.83：换 Activity 时收掉挂在旧 Activity 上的登录窗；离屏 WebView 重建
        try { if (sLoginRoot != null) closeLoginOverlay(); } catch (Throwable ignored) {}
        try {
            if (sBgWeb != null) { sBgWeb.destroy(); sBgWeb = null; sBgJsLoaded = false; }
        } catch (Throwable ignored) {}
        try {
            sPrefs = a.getSharedPreferences("musicmod6", Context.MODE_PRIVATE);
            World.setScreen(a.getResources().getDisplayMetrics().widthPixels,
                    a.getResources().getDisplayMetrics().heightPixels);
            UiShell.attach(a, "", 0, 100);
        } catch (Throwable t) { spDiag("activity adopt FAIL " + t); }
    }

    public static boolean start(final Activity activity, final String modRoot, final String dataDir) {
        sActivity = activity;
        sDataDir = dataDir == null ? "" : dataDir;
        sModRoot = modRoot == null ? "" : modRoot;
        sMain = new Handler(Looper.getMainLooper());
        watchActivities(activity);
        try {
            sPrefs = activity.getSharedPreferences("musicmod6", Context.MODE_PRIVATE);
            sQQCookie = sPrefs.getString("qq_cookie", "");
            sSPCookie = sPrefs.getString("sp_cookie", "");
            sPreCacheN = Math.max(0, Math.min(10, sPrefs.getInt("precache", 2)));   // 6.6.2
            sYTCookie = sPrefs.getString("yt_cookie", "");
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
        applyLauncherConfig();
        try {
            UiShell.setMiniCover(sMiniCover);
            UiShell.setCoverLoad(sCoverLoad);   // 6.7.38
        } catch (Throwable ignored) {}
        // 尽早应用 3D 字体选择：主机启动时默认 Builtin，这里在进世界前把保存的
        // 内置/系统/导入字体切回来（init 里还会再应用一次作为兜底）。
        applyWorldFont();
        sStarted = true;
        sMain.post(new Runnable() {
            @Override public void run() {
                if (!sModEnabled) {
                    // launcher 的模组菜单里把「总开关」关了：整个面板不挂载。
                    return;
                }
                // 6.5.83：watcher 可能已经把 Activity 换成 Minecraft 的了，别用 seed 抢回来
                if (sActivity != activity) return;
                try {
                    World.setScreen(activity.getResources().getDisplayMetrics().widthPixels,
                            activity.getResources().getDisplayMetrics().heightPixels);
                    UiShell.attach(activity, "", 0, 100);
                } catch (Throwable t) {
                    toast("UI 挂载异常: " + t);
                }
            }
        });
        // 6.5.41：自检入口 —— <modRoot>/selftest.txt 存在时，启动 12s 后跑一遍新源接口并把结果写进 sp_login.log
        try {
            final File stf = new File(sModRoot, "selftest.txt");
            if (stf.exists()) {
                stf.delete();
                sMain.postDelayed(new Runnable() {
                    @Override public void run() {
                        new Thread(new Runnable() {
                            @Override public void run() { selfTest(); }
                        }).start();
                    }
                }, 12000);
            }
        } catch (Throwable ignored) {}

        // 6.5.29：调试用自动登录入口：<modRoot>/auto_login.txt 存在就自动打开登录窗（用完即删）。
        try {
            final File af = new File(sModRoot, "auto_login.txt");
            if (af.exists()) {
                String who = "";
                try {
                    final BufferedReader br = new BufferedReader(new FileReader(af));
                    final String ln = br.readLine();
                    br.close();
                    if (ln != null) who = ln.trim();
                } catch (Throwable ignored2) {}
                af.delete();
                final String whoFinal = who;
                sMain.postDelayed(new Runnable() {
                    @Override public void run() {
                        Log.i("ImmerseLogin", "auto_login " + whoFinal);
                        startLoginForSource("spotify".equals(whoFinal) ? 5 : sSource);
                    }
                }, 9000);
            }
        } catch (Throwable ignored) {}
        return true;
    }

    public static void stop() {
        // 6.5.83：模组停用时注销 Activity 生命周期监听，否则下次有 Activity 恢复又会挂回来
        try {
            if (sAaApp != null && sAaCb != null) sAaApp.unregisterActivityLifecycleCallbacks(sAaCb);
        } catch (Throwable ignored) {}
        sAaApp = null; sAaCb = null; sAaWatcher = false;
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
    private static int clampSource(int v) { return Math.max(0, Math.min(6, v)); }

    private static void loadUiConfig() {
        if (sPrefs == null) return;
        try {
            sSource = clampSource(sPrefs.getInt("ui_source", sSource));
            sKeyword = sPrefs.getString("ui_keyword", "");
            sBootHomeTab = sPrefs.getInt("ui_home_tab", sTab);
            sBootMineOpen = sPrefs.getBoolean("ui_mine_open", false);
            sTab = sBootMineOpen ? sTab : sBootHomeTab;
            if (sTab != 0 && sTab != 1 && sTab != 3) sTab = 1;
            sLastHomeTab = (sTab == 0) ? 0 : 1;
            for (int rs = 0; rs < 7; rs++) sRecTabBySrc[rs] = sPrefs.getInt("rectab_" + rs, sRecTabBySrc[rs]);
            sVolume = clampPct(sPrefs.getInt("ui_volume", sVolume));
            sPlayMode = Math.max(0, Math.min(3, sPrefs.getInt("ui_playmode", sPlayMode)));
            sLoop = sPlayMode == 3;
            sAlpha = clampPct(sPrefs.getInt("ui_alpha", sAlpha));
            sReverb = sPrefs.getBoolean("ui_reverb", sReverb);
            sUpload = sPrefs.getBoolean("ui_upload", sUpload);
            sMiniOff = sPrefs.getBoolean("ui_mini", sMiniOff);
            sMiniCover = sPrefs.getBoolean("ui_mini_cover", sMiniCover);
            sAutoPlay = sPrefs.getBoolean("ui_auto", sAutoPlay);
            sCoverLoad = sPrefs.getBoolean("ui_coverload", sCoverLoad);
            sContinue = sPrefs.getBoolean("ui_continue", sContinue);
            sEnglish = sPrefs.getBoolean("ui_english", sEnglish);
            sGuiGate = sPrefs.getBoolean("ui_guigate", sGuiGate);
            int loadedMask = sPrefs.getInt("ui_world_mask", sWorldMask);
            // 6.4.4 及更早的默认只有 bit0（低 16 位 == 1）；旧默认用户升级到新默认。
            // 6.5.18：这条迁移只做一次。以前每次启动都判一次，
            // 而新玩家若主动把 3D 十项全关只留 bit0，掩码也正好 == 1，
            // 于是每次启动都被强制还原成默认且不写回。
            if (!sPrefs.getBoolean("ui_world_mask_migrated", false)) {
                if ((loadedMask & 0xFFFF) == 1) loadedMask = kWorldDefaultMask;
                sPrefs.edit().putBoolean("ui_world_mask_migrated", true).apply();
            }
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
            sWorldColor = Math.max(0, Math.min(WORLD_COLORS.length - 1, sPrefs.getInt("ui_world_color", sWorldColor)));
            for (int fi = 0; fi < 7; fi++) {
                sFavTarget[fi] = sPrefs.getString("ui_favtarget_" + fi, "");
                sFavTargetName[fi] = sPrefs.getString("ui_favtarget_name_" + fi, "");
            }
            decodeNamedQueues(sPrefs.getString("ui_named_queues", ""));
            // 6.5.95：自选本地目录
            sLocalTrees.clear();
            final String lt0 = sPrefs.getString("local_trees", "");
            if (lt0 != null && !lt0.isEmpty()) {
                for (String one : lt0.split("\n")) {
                    if (one != null && !one.trim().isEmpty()) sLocalTrees.add(one.trim());
                }
            }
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
                    .putString("ui_keyword", sKeyword == null ? "" : sKeyword)
                    .putInt("ui_home_tab", sTab)
                    .putInt("ui_volume", sVolume)
                    .putInt("ui_playmode", sPlayMode)
                    .putInt("ui_alpha", sAlpha)
                    .putBoolean("ui_reverb", sReverb)
                    .putBoolean("ui_upload", sUpload)
                    .putBoolean("ui_mini", sMiniOff)
                    .putBoolean("ui_mini_cover", sMiniCover)
                    .putBoolean("ui_auto", sAutoPlay)
                    .putBoolean("ui_coverload", sCoverLoad)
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
                    .putInt("ui_world_color", sWorldColor)
                    .putString("ui_favtarget_0", sFavTarget[0])
                    .putString("ui_favtarget_1", sFavTarget[1])
                    .putString("ui_favtarget_2", sFavTarget[2])
                    .putString("ui_favtarget_3", sFavTarget[3])
                    .putString("ui_favtarget_4", sFavTarget[4])
                    .putString("ui_favtarget_5", sFavTarget[5])
                    .putString("ui_favtarget_6", sFavTarget[6])
                    .putString("ui_favtarget_name_0", sFavTargetName[0])
                    .putString("ui_favtarget_name_1", sFavTargetName[1])
                    .putString("ui_favtarget_name_2", sFavTargetName[2])
                    .putString("ui_favtarget_name_3", sFavTargetName[3])
                    .putString("ui_favtarget_name_4", sFavTargetName[4])
                    .putString("ui_favtarget_name_5", sFavTargetName[5])
                    .putString("ui_favtarget_name_6", sFavTargetName[6])
                    .putString("local_trees", joinLocalTrees())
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
                if (src < 0 || src > 6) src = 3;   // 6.5.88：以前只认 0..4，5/6 被当成本地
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
    public static void onUnmounted() {
        // 6.7.41：只表示 View 从窗口卸下，不能清 sInited！
        // 以前清了之后 attach 回来会重跑 init() → restoreQueue() 拿磁盘旧队列覆盖正在播的内存队列，
        // 再 setSource() 清空并重新拉推荐冲掉今日歌单。
        sMounted = false;
    }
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
            UiShell.setWorld(sWorldMask, sDist, sLift, sPx, sAdapt, sDelay, sGlow, sGround, sWorldColor);
            UiShell.setWorldAnimations(sPopPreset, sExitPreset);
            UiShell.setWorldScheme(sWorldScheme);
            applyWorld();
            applyWorldFont();
            pushFontData();
            UiShell.setAccount(0, "本地音乐无需登录", "");
            // 6.5.35：**先** restoreQueue，再 setSource。
            // 以前顺序反了：setSource → applySourceAsync → updateControls → saveQueue()，
            // 拿「内存里还是空的队列」把上一次的 queue.txt 直接覆盖掉，
            // restoreQueue 再读就永远读空 → 「记播放到哪一秒」从来就没生效过。
            sTodayDateStr = todayKey();
            // 6.7.41：冷启动不自动切到正在播放的源/页面。保持在 prefs 里记住的音源与推荐子页签，
            // 不再走 setSource()（它会先清空 DT 再联网，把本地今日歌单顶掉）。
            if (sRecTabBySrc[sSource] < 0) sRecTabBySrc[sSource] = defaultRecTab(sSource);
            if (sSource != 3) {
                final String[] tabs0 = recTabsForSource(sSource);
                int rt0 = sRecTabBySrc[sSource];
                if (rt0 < 0 || rt0 >= tabs0.length) { rt0 = defaultRecTab(sSource); sRecTabBySrc[sSource] = rt0; }
                UiShell.setRecTabs(tabs0, rt0);
                ensureRecPlTabsAsync(sSource);
            }
            UiShell.setTrackSource((sPlayId != null && !sPlayId.isEmpty()) ? code(sPlaySrc) : code(sSource));
            pushAccounts();
            ALL_T.clear(); ALL_A.clear(); ALL_B.clear(); ALL_P.clear();
            sQueueView = false;
            sFavPlaylistOpen = false;
            sPlaylists.clear(); sPlaylistIds.clear();
            UiShell.setPlaylists(new String[0], 0);
            // 恢复播放队列（只恢复 T/A/B/P 与 sIndex，不改浏览页签/浏览源）
            final boolean rq = restoreQueue();
            updateControls();
            applyState();
            // 显示「当前（源, 页签）今天的歌单」，只读本地，不做网络覆盖
            if (sSource == 3) {
                final int token3 = beginListLoading();
                new Thread(new Runnable() {
                    @Override public void run() {
                        try { scanLocal(); } catch (Throwable ignored) {}
                        sMain.post(new Runnable() {
                            @Override public void run() {
                                endListLoading(token3);
                                if (sSource != 3) return;
                                sRankPage = currentPage();
                                if (sTab == 1) setDisplay(sRankPage);
                                else if (sTab == 3) loadPlaylistsAsync(sSource);
                                updateControls();
                                applyState();
                            }
                        });
                    }
                }).start();
            } else if (sTab == 1) {
                showTodayList(sSource, curRecTab(sSource));
            } else if (sTab == 0) {
                DT.clear(); DA.clear(); DB.clear(); DP.clear(); pushList();
            } else if (sTab == 3) {
                DT.clear(); DA.clear(); DB.clear(); DP.clear(); pushList();
                loadPlaylistsAsync(sSource);
            }
            pushQueueData();
            // 本地显示完之后，后台刷新当前推荐页（拉到新内容只去重追加，不会盖掉已有歌）
            if (sSource != 3) {
                if (sTab == 1) loadRecTabAsync(sSource, curRecTab(sSource));
                else if (sTab == 0) doSearchAsync(sKeyword == null ? "" : sKeyword);
            }
            // 恢复退出时停留的主页面（发现/搜索/收藏/我的），但不重发会清列表的请求
            if (!sBootHomeRestored) {
                sBootHomeRestored = true;
                try { UiShell.restoreHomeTab(sBootHomeTab, sBootMineOpen); } catch (Throwable ignored) {}
            }
            // 若当前正在播的歌就在当前显示的今日歌单里，滚到它并高亮
            sMain.postDelayed(new Runnable() {
                @Override public void run() {
                    scrollToCurrentIfInToday(sSource, curRecTab(sSource));
                }
            }, 350);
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
        // 6.5.14：先用面板左下角的自绦提示；面板不在屏幕上时才回退系统 Toast。
        try { UiShell.hint(msg); return; } catch (Throwable ignored) {}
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
            case 5: return "SP";
            case 6: return "YT";
            default: return "LC";
        }
    }
    private static String name(int src) {
        switch (src) {
            case 0: return "酷狗概念版";
            case 1: return "酷狗";
            case 2: return "网易云";
            case 4: return "QQ 音乐";
            case 5: return "Spotify";
            case 6: return "YouTube Music";
            default: return "本地";
        }
    }
    private static String account(int src) {
        if (src == 3) return "本地音乐无需登录";
        if (src == 5) return sSPCookie.isEmpty() ? "Spotify" : "Spotify 已登录";
        if (src == 6) return sYTCookie.isEmpty() ? "YouTube Music" : "YouTube Music 已登录";
        if (src == 4) return sQQCookie.isEmpty() ? "QQ 音乐" : "QQ 音乐已登录";
        if (src == 2) return sNECookie.isEmpty() ? "网易云音乐" : "网易云已登录";
        if (src == 0) return sKGTokenC.isEmpty() ? "酷狗概念版" : "酷狗概念版已登录";
        return sKGTokenK.isEmpty() ? "酷狗" : "酷狗已登录";
    }

    private static boolean loggedIn(int src) {
        if (src == 4) return !sQQCookie.isEmpty();
        if (src == 5) return !sSPCookie.isEmpty();
        if (src == 6) return !sYTCookie.isEmpty();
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
        final String[] labels = new String[7];
        final String[] msgs = new String[7];
        final int[] logged = new int[7];
        for (int src = 0; src < 7; ++src) {
            labels[src] = accountSheetLabel(src);
            msgs[src] = sAccountMsg[src] == null ? "" : sAccountMsg[src];
            logged[src] = loggedIn(src) ? 1 : 0;
            if (logged[src] == 1 && src != 3) {
                // 6.5.93：借 6.6.5 的「cookie 有效期」——有证据写日期，没证据写「未提供」，不推算
                final String ex = AccountStore.expiryText(sPrefs, src);
                msgs[src] = msgs[src] == null || msgs[src].isEmpty() ? ex : (msgs[src] + " · " + ex);
            }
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
            this.src = Math.max(0, Math.min(6, src));
            this.status = status == null ? "" : status;
            this.cover = cover == null ? "" : cover;
        }
    }

    private static final class NamedQueue {
        String name;
        final ArrayList<QTrack> tracks = new ArrayList<>();
        NamedQueue(String name) { this.name = name == null ? "" : name; }
    }

    /** 6.5.27：UI 动作/形态诊断——写到 <modRoot>/ui_action.log（logcat 在 proot 里读不到）。 */
    public static void actionLog(String msg) {
        try {
            if (sModRoot == null || sModRoot.isEmpty()) return;
            final File f = new File(sModRoot, "ui_action.log");
            final StringBuilder sb = new StringBuilder();
            sb.append(msg).append((char) 10);
            final FileOutputStream fo = new FileOutputStream(f, true);
            fo.write(sb.toString().getBytes("UTF-8"));
            fo.close();
        } catch (Throwable ignored) {}
    }

    // ------------------------------------------------------------------ 6.5.38 Spotify Web API（TOTP token）
    private static String sSpToken = "";
    private static long sSpTokenExp = 0L;
    private static boolean sSpTokenAnon = false;

    private static String spTotp(long tSec) throws Exception {
        // 6.5.38：web-player 包里的 TOTP secret（version 61）；逐字符 ^ (i%33+9) 后的数字串就是 HMAC key
        final String sec = ",7/*F(\"rLJ2oxaKL^f+E1xvP@N";
        final StringBuilder sb = new StringBuilder();
        for (int i = 0; i < sec.length(); i++) {
            sb.append(sec.charAt(i) ^ ((i % 33) + 9));
        }
        final javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA1");
        mac.init(new javax.crypto.spec.SecretKeySpec(sb.toString().getBytes("UTF-8"), "HmacSHA1"));
        long counter = tSec / 30L;
        final byte[] msg = new byte[8];
        for (int i = 7; i >= 0; i--) { msg[i] = (byte) (counter & 0xFF); counter >>= 8; }
        final byte[] h = mac.doFinal(msg);
        final int off = h[h.length - 1] & 0x0F;
        final int bin = ((h[off] & 0x7F) << 24) | ((h[off + 1] & 0xFF) << 16)
                | ((h[off + 2] & 0xFF) << 8) | (h[off + 3] & 0xFF);
        final String code = String.valueOf(bin % 1000000);
        return code.length() >= 6 ? code : ("000000" + code).substring(code.length());
    }

    private static long sSpHtmlFetchMs = 0L;

    private static String spToken() throws Exception {
        final long now = System.currentTimeMillis();
        if (!sSpToken.isEmpty() && sSpTokenExp > now + 60000L) return sSpToken;
        final long t = now / 1000L;
        // 6.6.9：内置浏览器实测——页面自己取 token 用的是 reason=init（HTTP 200）；
        // 我们原来写死 reason=transport，在浏览器里一律 400 Unauthorized request。
        final String[] reasons = {"init", "transport"};
        for (int ri = 0; ri < reasons.length; ri++) {
            for (int k = 0; k < 3; k++) {
                try {
                    final String code = spTotp(t - 30L * k);
                    final String hs = "User-Agent: " + ua()
                            + (sSPCookie.isEmpty() ? "" : "\\nCookie: " + sSPCookie);
                    final JSONObject j = new JSONObject(http("GET",
                            "https://open.spotify.com/api/token?reason=" + reasons[ri]
                                    + "&productType=web-player"
                                    + "&totp=" + code + "&totpServer=" + code + "&totpVer=61", hs, null));
                    final String at = j.optString("accessToken", "");
                    if (!at.isEmpty()) {
                        sSpToken = at;
                        sSpTokenAnon = j.optBoolean("isAnonymous", false);
                        sSpTokenExp = j.optLong("accessTokenExpirationTimestampMs", now + 1800000L);
                        return at;
                    }
                } catch (Throwable ignored) {}
            }
        }
        // 6.5.53 兜底：从 open.spotify.com 页面内嵌 JSON 直接提取 accessToken
        if (now - sSpHtmlFetchMs > 60000L) {
            sSpHtmlFetchMs = now;
            try {
                final String html = http("GET", "https://open.spotify.com/",
                        "User-Agent: " + ua() + "\\nAccept: text/html"
                                + (sSPCookie.isEmpty() ? "" : "\\nCookie: " + sSPCookie), null);
                final String marker = "\"accessToken\":\"";
                int idx = html.indexOf(marker);
                if (idx >= 0) {
                    int start = idx + marker.length();
                    int end = html.indexOf('"', start);
                    if (end > start) {
                        final String at = html.substring(start, end);
                        if (at.length() > 40) {
                            sSpToken = at;
                            sSpTokenAnon = false;
                            sSpTokenExp = now + 3000000L;
                            return at;
                        }
                    }
                }
            } catch (Throwable htmlErr) {
                spDiag("spHtmlToken FAIL " + htmlErr);
            }
        }
        if (!sSpToken.isEmpty()) return sSpToken;
        throw new Exception("Spotify token 获取失败");
    }

    /** 6.5.48：Spotify 网页播放器的 GraphQL 面（api-partner.spotify.com/pathfinder/v2/query，
     *  /v1 被 429 时走这里）。body = {operationName, variables, extensions.persistedQuery}。 */
    private static JSONObject spGqlHost(String host, String op, String variablesJson, String sha256) throws Exception {
        final String body = "{\"operationName\":\"" + op
                + "\",\"variables\":" + variablesJson
                + ",\"extensions\":{\"persistedQuery\":{\"version\":1,\"sha256Hash\":\""
                + sha256 + "\"}}}";
        final String raw = http("POST", "https://" + host + "/pathfinder/v2/query",
                "Content-Type: application/json\\nAccept: application/json\\nAuthorization: Bearer "
                        + spToken() + "\\\nUser-Agent: " + ua(), body);
        return new JSONObject(raw);
    }

    private static JSONObject spGql(String op, String variablesJson, String sha256) throws Exception {
        final String body = "{\"operationName\":\"" + op
                + "\",\"variables\":" + variablesJson
                + ",\"extensions\":{\"persistedQuery\":{\"version\":1,\"sha256Hash\":\""
                + sha256 + "\"}}}";
        final String raw = http("POST", "https://api-partner.spotify.com/pathfinder/v2/query",
                "Content-Type: application/json\\nAccept: application/json\\nAuthorization: Bearer "
                        + spToken() + "\\\nUser-Agent: " + ua(), body);
        return new JSONObject(raw);
    }

    /** 6.7.28：Spotify home 的两个坑（此前一直 HTTP 400 / 拿不到内容）。
     *  1) homeEndUserIntegration 是枚举，web 播放器唯一合法的成员值是 INTEGRATION_WEB_PLAYER；
     *     写 INTEGRATION_WEB 会被校验器拒掉：invalid variable $homeEndUserIntegration。
     *  2) sp_t 在 schema 里可选，但不带（或空串）会回 data.home.__typename=GenericError，
     *     整页拿不到任何 shelf —— 所以优先用登录 cookie 里同名的 sp_t，没有就塞个时间戳。
     *  （结论来源：ralph/Spotifly 的 PathfinderHome.swift 注释 + 多个开源 pathfinder 客户端实测） */
    private static String spHomeVars() {
        String spt = "";
        try { spt = ckGet(sSPCookie == null ? "" : sSPCookie, "sp_t"); } catch (Throwable ignored) {}
        if (spt.isEmpty()) spt = String.valueOf(System.currentTimeMillis() / 1000L);
        String tz = "Asia/Shanghai";
        try {
            final java.util.TimeZone t = java.util.TimeZone.getDefault();
            if (t != null && t.getID() != null && !t.getID().isEmpty()) tz = t.getID();
        } catch (Throwable ignored) {}
        return "{\"homeEndUserIntegration\":\"INTEGRATION_WEB_PLAYER\",\"timeZone\":" + JSONObject.quote(tz)
                + ",\"sp_t\":" + JSONObject.quote(spt)
                + ",\"facet\":\"\",\"sectionItemsLimit\":12,\"includeEpisodeContentRatingsV2\":false}";
    }

    /** 6.5.53：Spotify pathfinder GraphQL（带重试，errors 信息透出便于定位）。 */
    private static JSONObject spGqlChecked(String op, String vars, String hash) throws Exception {
        String lastErr = "";
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                final JSONObject j = spGql(op, vars, hash);
                final JSONObject d = j.optJSONObject("data");
                if (d != null && d.length() > 0) return d;
                final JSONArray errs = j.optJSONArray("errors");
                if (errs != null && errs.length() > 0) {
                    lastErr = errs.optJSONObject(0).optString("message", "GraphQL error");
                } else {
                    lastErr = "empty data";
                }
            } catch (Throwable t) {
                lastErr = String.valueOf(t.getMessage());
                if (lastErr != null && lastErr.contains("429")) {
                    try { Thread.sleep(1500L); } catch (Throwable ignored) {}
                }
            }
        }
        throw new Exception("Spotify接口失败(" + op + "): " + lastErr);
    }

    private static String spFindUrlDeep(JSONObject o, int depth) {
        if (o == null || depth > 12) return "";
        try {
            JSONObject ca = o.optJSONObject("coverArt");
            if (ca != null) {
                JSONArray arr = ca.optJSONArray("sources");
                if (arr != null && arr.length() > 0) {
                    JSONObject s0 = arr.optJSONObject(0);
                    String u = s0 == null ? "" : s0.optString("url", "");
                    if (!u.isEmpty()) return u;
                }
                JSONObject imgs = ca.optJSONObject("images");
                if (imgs != null) {
                    JSONArray ia = imgs.optJSONArray("items");
                    if (ia != null && ia.length() > 0) {
                        JSONObject s = ia.optJSONObject(0);
                        JSONObject src = s == null ? null : s.optJSONObject("sources");
                        if (src != null) {
                            String u = src.optString("url", "");
                            if (!u.isEmpty()) return u;
                        }
                    }
                }
            }
            JSONObject album = o.optJSONObject("albumOfTrack");
            if (album != null) {
                String u = spFindUrlDeep(album, depth + 1);
                if (!u.isEmpty()) return u;
            }
            JSONObject data = o.optJSONObject("data");
            if (data != null) {
                String u = spFindUrlDeep(data, depth + 1);
                if (!u.isEmpty()) return u;
            }
        } catch (Throwable ignored) {}
        return "";
    }

    /** 从 GraphQL 返回 JSON 里收集 Spotify 曲目（spotify:track: 开头的 uri 或 Track 节点）。 */
    private static void collectSpTracks(Object node, Page p, int depth) {
        if (node == null || depth > 22 || p.t.size() >= 60) return;
        try {
            if (node instanceof JSONArray) {
                JSONArray a = (JSONArray) node;
                for (int i = 0; i < a.length(); i++) collectSpTracks(a.opt(i), p, depth + 1);
            } else if (node instanceof JSONObject) {
                JSONObject o = (JSONObject) node;
                String uri = o.optString("uri", "");
                String id = o.optString("id", "");
                if (id.isEmpty() && uri.startsWith("spotify:track:")) id = uri.substring(14);
                String name = o.optString("name", "");
                JSONObject album = o.optJSONObject("albumOfTrack");
                if (album == null) album = o.optJSONObject("album");
                boolean looksTrack = (!id.isEmpty() && !name.isEmpty()
                        && (uri.startsWith("spotify:track:") || album != null
                            || o.optJSONObject("artists") != null));
                if (looksTrack && !p.p.contains(id)) {
                    String artist = "";
                    JSONObject artists = o.optJSONObject("artists");
                    JSONArray aitems = artists == null ? null : artists.optJSONArray("items");
                    if (aitems != null && aitems.length() > 0) {
                        JSONObject a0 = aitems.optJSONObject(0);
                        JSONObject ad = a0 == null ? null : a0.optJSONObject("profile");
                        if (ad != null) artist = ad.optString("name", "");
                        if (artist.isEmpty() && a0 != null) {
                            JSONObject ad2 = a0.optJSONObject("data");
                            if (ad2 != null) {
                                artist = ad2.optString("name", "");
                                if (artist.isEmpty()) {
                                    JSONObject pr2 = ad2.optJSONObject("profile");
                                    if (pr2 != null) artist = pr2.optString("name", "");
                                }
                            }
                            if (artist.isEmpty()) artist = a0.optString("name", "");
                        }
                    }
                    String alname = album == null ? "" : album.optString("name", "");
                    p.t.add(name);
                    p.a.add(artist);
                    p.b.add(alname);
                    p.p.add(id);
                    rememberCover(5, id, spFindUrlDeep(o, 0));
                }
                JSONArray keys = o.names();
                if (keys != null) {
                    for (int i = 0; i < keys.length(); i++) {
                        String k = keys.optString(i);
                        if ("coverArt".equals(k) || "profile".equals(k) || "images".equals(k)) continue;
                        Object v = o.opt(k);
                        if (v instanceof JSONObject || v instanceof JSONArray) collectSpTracks(v, p, depth + 1);
                    }
                }
            }
        } catch (Throwable ignored) {}
    }

    private static Page spSearchGraphql(String q) throws Exception {
        Exception e1 = null;
        try {
            final String v2 = "{\"searchTerm\":" + JSONObject.quote(q)
                    + ",\"offset\":0,\"limit\":25,\"numberOfTopResults\":5,"
                    + "\"includeAudiobooks\":true,\"includePreReleases\":false,"
                    + "\"includeAuthors\":false,\"includeAlbumPreReleases\":true,"
                    + "\"includeEpisodeContentRatingsV2\":false}";
            JSONObject d = spGqlChecked("searchTracks", v2,
                    "b02683192a98dde7966b5e6655a79eeb62713eab703eda9902c932818dd52751");
            Page p = new Page();
            collectSpTracks(d, p, 0);
            if (!p.t.isEmpty()) return p;
        } catch (Throwable t) { e1 = (t instanceof Exception) ? (Exception) t : new Exception(String.valueOf(t)); }
        try {
            String v3 = "{\"searchTerm\":" + JSONObject.quote(q)
                    + ",\"offset\":0,\"limit\":25,\"numberOfTopResults\":5,"
                    + "\"includeAudiobooks\":true,\"includeArtistHasConcertsField\":false,"
                    + "\"includePreReleases\":false,\"includeAuthors\":false,"
                    + "\"includeAlbumPreReleases\":true,\"includeEpisodeContentRatingsV2\":false,"
                    + "\"includeLibraryFilter\":false}";
            JSONObject d = spGqlChecked("searchDesktop", v3,
                    "dd4baf2c2759133c5422531bda654eadd8363589991778e0496abb8b9d9a40bc");
            Page p = new Page();
            collectSpTracks(d, p, 0);
            return p;
        } catch (Throwable t2) {
            throw e1 != null ? e1 : new Exception(String.valueOf(t2));
        }
    }

    private static JSONObject spGet(String path) throws Exception {
        final String at = spToken();
        return new JSONObject(http("GET", "https://api.spotify.com/v1" + path,
                "Authorization: Bearer " + at + "\\nUser-Agent: " + ua(), null));
    }

    private static boolean spIsFav(String id) {
        // 6.6.2：收藏位置是歌单时，看歌单里有没有这首歌（30 秒缓存）
        final String tg = favTarget(5);
        if (!tg.isEmpty() && !"collection".equals(tg)) {
            final long now = System.currentTimeMillis();
            final java.util.HashSet<String> cs = sSpPlCache.get(tg);
            final Long at = sSpPlCacheAt.get(tg);
            if (cs != null && at != null && now - at < 30000L) return cs.contains(id);
            try {
                final Page pp = spPlaylistGraphql(tg, 200);
                final java.util.HashSet<String> ns = new java.util.HashSet<>(pp.p);
                sSpPlCache.put(tg, ns);
                sSpPlCacheAt.put(tg, now);
                return ns.contains(id);
            } catch (Throwable t) { favLog("spIsFav pl ERR " + t); }
        }
        try {
            JSONObject d = spGqlChecked("areEntitiesInLibrary",
                    "{\"uris\":[\"spotify:track:" + id + "\"]}",
                    "134337999233cc6fdd6b1e6dbf94841409f04a946c5c7b744b09ba0dfe5a85ed");
            String s = d.toString();
            // 6.6.0：Spotify 网页端的 areEntitiesInLibrary 回的是 lookup.data.saved（不是 inLibrary），
            // 之前只认 inLibrary/isInLibrary → 永远判成「未收藏」→ 写入成功也被当成失败。
            if (s.contains("\"saved\":true") || s.contains("\"inLibrary\":true")
                    || s.contains("\"isInLibrary\":true")) return true;
            favLog("spIsFav miss " + (s.length() > 260 ? s.substring(0, 260) : s));
            return false;
        } catch (Throwable t) {
            favLog("spIsFav gql ERR " + t);
            // 6.6.1：单曲查询失败（网络/429）时用整份收藏集兜底，别把已收藏显示成空心
            final java.util.HashSet<String> cs = sFavSet.get(5);
            if (cs != null && cs.contains(id)) return true;
        }
        try {
            final String raw = http("GET",
                    "https://api.spotify.com/v1/me/tracks/contains?ids="
                            + java.net.URLEncoder.encode(id, "UTF-8"),
                    "Authorization: Bearer " + spToken() + "\nUser-Agent: " + ua(), null);
            final JSONArray a = new JSONArray(raw);
            return a.length() > 0 && "true".equals(String.valueOf(a.opt(0)));
        } catch (Throwable t) { favLog("spIsFav rest ERR " + t); }
        return false;
    }

    private static boolean spSetFav(String id, boolean like) throws Exception {
        // 6.6.2：收藏位置指向歌单时，用 addToPlaylist / removeFromPlaylist 真正写进歌单。
        // 之前一律 addToLibrary → 只进「我喜欢的音乐」，用户实报「收藏了但没进指定歌单」。
        final String tg = favTarget(5);
        if (!tg.isEmpty() && !"collection".equals(tg)) {
            if (like) {
                spAddToPlaylist(tg, id);
                return true;
            }
            return spRemoveFromPlaylist(tg, id);
        }
        try {
            // 6.5.92：从 open.spotify.com 的 web-player 里挖到的真实调用：
            //   addToLibrary({libraryItemUris:[uri], interactionId:null})
            //   removeFromLibrary({libraryItemUris:[uri]})
            // 之前发的是 {"uris":[...]} → pathfinder 直接 HTTP 400（变量名不对）。
            final String op = like ? "addToLibrary" : "removeFromLibrary";
            final String hash = "896ebcb47815681340860d121cb5d494e157e2a78d3950385cd54e0393c67148";
            final String[] varsList = like
                    ? new String[]{
                        "{\"libraryItemUris\":[\"spotify:track:" + id + "\"],\"interactionId\":null}",
                        "{\"libraryItemUris\":[\"spotify:track:" + id + "\"]}"
                    }
                    : new String[]{
                        "{\"libraryItemUris\":[\"spotify:track:" + id + "\"]}"
                    };
            Exception lastE = null;
            final String[] hosts = {"api-partner.spotify.com", "spclient.wg.spotify.com"};
            for (int hi = 0; hi < hosts.length; hi++) {
                for (int vi = 0; vi < varsList.length; vi++) {
                    try {
                        final JSONObject j = spGqlHost(hosts[hi], op, varsList[vi], hash);
                        final JSONObject d = j.optJSONObject("data");
                        if (d != null && d.length() > 0) return true;
                        final JSONArray errs = j.optJSONArray("errors");
                        if (errs == null || errs.length() == 0) return true;
                        lastE = new Exception("host=" + hosts[hi] + " vars=" + vi + " " + errs.toString());
                    } catch (Throwable e) {
                        lastE = (e instanceof Exception) ? (Exception) e : new Exception(String.valueOf(e));
                    }
                }
            }
            throw (lastE != null ? lastE : new Exception("Spotify 收藏接口无返回"));
        } catch (Throwable gqlErr) {
            favLog("spSetFav gql ERR " + gqlErr);
            http(like ? "PUT" : "DELETE",
                    "https://api.spotify.com/v1/me/tracks?ids="
                            + java.net.URLEncoder.encode(id, "UTF-8"),
                    "Authorization: Bearer " + spToken() + "\nUser-Agent: " + ua(),
                    null);
            return true;
        }
    }

    private static void addSpTrack(Page p, JSONObject t) {
        if (t == null) return;
        final String id = t.optString("id", "");
        final String name = t.optString("name", "");
        if (id.isEmpty() || name.isEmpty()) return;
        String artist = "";
        final JSONArray ar = t.optJSONArray("artists");
        if (ar != null && ar.length() > 0) {
            final JSONObject a0 = ar.optJSONObject(0);
            if (a0 != null) artist = a0.optString("name", "");
        }
        String album = "";
        final JSONObject al = t.optJSONObject("album");
        if (al != null) album = al.optString("name", "");
        p.t.add(name); p.a.add(artist); p.b.add(album); p.p.add(id);
    }

    private static Page spTracksOf(JSONArray items) {
        final Page p = new Page();
        if (items != null) for (int i = 0; i < items.length(); i++) {
            final JSONObject it = items.optJSONObject(i);
            if (it == null) continue;
            JSONObject t = it.optJSONObject("track");
            if (t == null) t = it;
            addSpTrack(p, t);
        }
        return p;
    }

    private static Page spPlaylistTracks(String id, int limit) throws Exception {
        // 6.6.1：「我喜欢的音乐」= fetchLibraryTracks
        if ("collection".equals(id) || id.endsWith(":collection")) return spLikedTracks(Math.max(limit, 200));
        // 6.6.1：先走 pathfinder（REST 一律 429）
        try {
            final Page g = spPlaylistGraphql(id, limit);
            if (!g.t.isEmpty()) return g;
            favLog("spPlaylistTracks gql empty id=" + id + " limit=" + limit);   // 6.7.9
        } catch (Throwable t) { favLog("spPlaylistTracks gql ERR " + t); }
        final JSONObject j = spGet("/playlists/" + id + "/tracks?limit=" + limit);
        return spTracksOf(j.optJSONArray("items"));
    }

    private static Page spSearch(String q) throws Exception {
        try {
            Page p = spSearchGraphql(q);
            if (!p.t.isEmpty()) return p;
        } catch (Throwable ignored) {}
        try {
            final JSONObject j = spGet("/search?q=" + java.net.URLEncoder.encode(q, "UTF-8")
                    + "&type=track&limit=20");
            final JSONObject tr = j.optJSONObject("tracks");
            return spTracksOf(tr == null ? null : tr.optJSONArray("items"));
        } catch (Throwable t) {
            throw new Exception("Spotify搜索失败: " + t.getMessage());
        }
    }

    private static Page spPlaylistGraphql(String playlistId, int limit) throws Exception {
        String uri = playlistId.startsWith("spotify:") ? playlistId : "spotify:playlist:" + playlistId;
        Page p = new Page();
        // 6.5.90：按 offset 翻页（以前只取 offset=0 的一页）
        final int want = Math.max(limit, 100);
        for (int off = 0; off < want && off < 3000; off += 100) {
            String vars = "{\"uri\":" + JSONObject.quote(uri) + ",\"offset\":" + off
                    + ",\"limit\":100,\"includeEpisodeContentRatingsV2\":false}";
            JSONObject d = spGqlChecked("fetchPlaylistContents", vars,
                    "5c94045b048151be305a86df3e5c339309cbe07082e2f7975dbf14b055b06e6b");
            Page one = new Page();
            collectSpTracks(d, one, 0);
            if (one.t.isEmpty()) break;
            for (int i = 0; i < one.t.size(); i++) {
                p.t.add(one.t.get(i));
                p.a.add(i < one.a.size() ? one.a.get(i) : "");
                p.b.add(i < one.b.size() ? one.b.get(i) : "");
                p.p.add(i < one.p.size() ? one.p.get(i) : "");
            }
            if (one.t.size() < 100) break;
        }
        return p;
    }

    private static Page spAlbumGraphql(String albumUri, int limit) throws Exception {
        String vars = "{\"uri\":" + JSONObject.quote(albumUri) + ",\"offset\":0,\"limit\":" + limit
                + ",\"includeEpisodeContentRatingsV2\":false}";
        JSONObject d = spGqlChecked("queryAlbumTracks", vars,
                "0b6ce3511e1b02e4a40fa95440f992acbe85080eb308af9194322d708fc1914f");
        Page p = new Page();
        collectSpTracks(d, p, 0);
        return p;
    }

    private static void spCollectUris(Object node, String prefix, ArrayList<String> out) {
        if (node == null || out.size() > 60) return;
        try {
            if (node instanceof String) {
                String s = (String) node;
                if (s.startsWith(prefix) && s.length() > prefix.length() && !out.contains(s)) out.add(s);
            } else if (node instanceof JSONArray) {
                JSONArray a = (JSONArray) node;
                for (int i = 0; i < a.length(); i++) spCollectUris(a.opt(i), prefix, out);
            } else if (node instanceof JSONObject) {
                JSONObject o = (JSONObject) node;
                JSONArray keys = o.names();
                if (keys != null) for (int i = 0; i < keys.length(); i++) {
                    spCollectUris(o.opt(keys.optString(i)), prefix, out);
                }
            }
        } catch (Throwable ignored) {}
    }

    private static String chineseHotWord() {
        int d = new java.util.GregorianCalendar().get(java.util.Calendar.DAY_OF_YEAR);
        String[] w = {"chill hits", "pop hits", "new music friday", "top hits", "acoustic hits"};
        return w[d % w.length];
    }

    private static Page spHomePlaylistTracks(int tab) throws Exception {
        String vars = spHomeVars();
        JSONObject d = spGqlChecked("home", vars,
                "b15801631eddd11480e2ffff75f2e7e68678c3f2fa4e9893829ee6b7dff1ff0b");
        ArrayList<String> uris = new ArrayList<>();
        spCollectUris(d, "spotify:playlist:", uris);
        if (uris.isEmpty()) spCollectUris(d, "spotify:album:", uris);
        if (uris.isEmpty()) return new Page();
        int start = (tab * 3) % uris.size();
        Page out = new Page();
        for (int k = 0; k < uris.size() && out.t.size() < 30; k++) {
            String u = uris.get((start + k) % uris.size());
            try {
                Page one = null;
                if (u.startsWith("spotify:playlist:")) one = spPlaylistGraphql(u, 25);
                else if (u.startsWith("spotify:album:")) one = spAlbumGraphql(u, 25);
                if (one != null) {
                    for (int i = 0; i < one.t.size() && out.t.size() < 30; i++) {
                        if (out.p.contains(one.p.get(i))) continue;
                        out.t.add(one.t.get(i));
                        out.a.add(one.a.get(i));
                        out.b.add(one.b.get(i));
                        out.p.add(one.p.get(i));
                    }
                }
                if (!out.t.isEmpty()) break;
            } catch (Throwable ignored) {}
        }
        return out;
    }

    // ------------------------------------------------------------------ 6.5.36 YouTube Music（InnerTube WEB_REMIX）
    private static String sha1Hex(String text) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-1");
            byte[] d = md.digest(text.getBytes("UTF-8"));
            StringBuilder b = new StringBuilder();
            for (byte x : d) b.append(String.format("%02x", x & 0xff));
            return b.toString();
        } catch (Throwable t) { return ""; }
    }

    /** 6.5.57：YouTube 登录态请求要带 SAPISIDHASH（只发 Cookie 时 InnerTube 不认登录）。 */
    private static String ytAuthH() {
        try {
            if (sYTCookie == null || sYTCookie.isEmpty()) return "";
            String sid = ckGet(sYTCookie, "SAPISID");
            if (sid.isEmpty()) sid = ckGet(sYTCookie, "__Secure-3PAPISID");
            if (sid.isEmpty()) return "";
            final long ts = System.currentTimeMillis() / 1000L;
            final String origin = "https://music.youtube.com";
            final String sha = sha1Hex(ts + " " + sid + " " + origin);
            return "Authorization: SAPISIDHASH " + ts + "_" + sha
                    + "\nX-Goog-AuthUser: 0\nOrigin: " + origin + "\nX-Origin: " + origin;
        } catch (Throwable t) { return ""; }
    }

    /** 6.5.61：登录抓到的 YouTube cookie 是 music + www 两个域拼起来的，同名重复会让会话失效。
     *  按名去重（保留第一次出现）后再发。 */
    private static String ytCookieHeader() {
        if (sYTCookie == null || sYTCookie.isEmpty()) return "";
        final java.util.LinkedHashMap<String, String> m = new java.util.LinkedHashMap<>();
        for (String part : sYTCookie.split(";")) {
            int k = part.indexOf('=');
            if (k <= 0) continue;
            String nm = part.substring(0, k).trim();
            if (!m.containsKey(nm)) m.put(nm, part.substring(k + 1).trim());
        }
        final StringBuilder sb = new StringBuilder();
        for (java.util.Map.Entry<String, String> e : m.entrySet()) {
            if (sb.length() > 0) sb.append("; ");
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        return sb.toString();
    }

    private static JSONObject ytCall(String path, JSONObject body) throws Exception {
        final JSONObject ctx = new JSONObject();
        final JSONObject client = new JSONObject();
        client.put("clientName", "WEB_REMIX");
        client.put("clientVersion", "1.20250101.00.00");
        client.put("hl", "zh-CN");
        client.put("gl", "US");
        ctx.put("client", client);
        body.put("context", ctx);
        StringBuilder hs = new StringBuilder();
        hs.append("Content-Type: application/json");
        hs.append("\nX-YouTube-Client-Name: 67");
        hs.append("\nX-YouTube-Client-Version: 1.20250101.00.00");
        hs.append("\nUser-Agent: ").append(ua());
        String ckh = ytCookieHeader();
        if (!ckh.isEmpty()) {
            hs.append("\nCookie: ").append(ckh);
            String auth = ytAuthH();
            if (!auth.isEmpty()) hs.append("\n").append(auth);
        }
        final JSONObject yj = new JSONObject(http("POST",
                "https://music.youtube.com/youtubei/v1/" + path, hs.toString(), body.toString()));
        try {
            JSONObject rc = yj.optJSONObject("responseContext");
            if (rc != null) {
                String vv = rc.optString("visitorData", "");
                if (vv != null && !vv.isEmpty()) sYtVisitor = vv;
            }
        } catch (Throwable ignored) {}
        return yj;
    }

    private static String ytCol(JSONArray fc, int idx) {
        try {
            final JSONObject c = fc.optJSONObject(idx);
            final JSONObject rc = c == null ? null
                    : c.optJSONObject("musicResponsiveListItemFlexColumnRenderer");
            final JSONObject tx = rc == null ? null : rc.optJSONObject("text");
            if (tx == null) return "";
            final JSONArray runs = tx.optJSONArray("runs");
            if (runs == null) return tx.optString("simpleText", "");
            final StringBuilder sb = new StringBuilder();
            for (int i = 0; i < runs.length(); i++) {
                final JSONObject r = runs.optJSONObject(i);
                if (r != null) sb.append(r.optString("text", ""));
            }
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    private static ArrayList<String> ytParts(String sub) {
        ArrayList<String> out = new ArrayList<>();
        if (sub == null) return out;
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < sub.length(); i++) {
            char c = sub.charAt(i);
            if (c == 0x2022) {
                String t = cur.toString().trim();
                if (!t.isEmpty()) out.add(t);
                cur.setLength(0);
            } else cur.append(c);
        }
        String last = cur.toString().trim();
        if (!last.isEmpty()) out.add(last);
        return out;
    }

    private static boolean ytIsDurationToken(String s) {
        if (s == null) return false;
        String t = s.trim();
        if (t.isEmpty()) return false;
        int colon = t.indexOf(':');
        if (colon <= 0) return false;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c != ':' && (c < '0' || c > '9')) return false;
        }
        return true;
    }

    private static boolean ytIsNoiseLabel(String s) {
        if (s == null) return false;
        String t = s.trim();
        return "\u89c6\u9891".equals(t) || "\u64ad\u653e\u5217\u8868".equals(t) || "\u4e13\u8f91".equals(t)
                || "\u97f3\u4e50\u4eba".equals(t) || "\u64ad\u5ba2".equals(t) || "\u8282\u76ee".equals(t)
                || "\u6709\u58f0\u4e66".equals(t)
                || "Video".equalsIgnoreCase(t) || "Playlist".equalsIgnoreCase(t)
                || "Album".equalsIgnoreCase(t) || "Artist".equalsIgnoreCase(t) || "Episode".equalsIgnoreCase(t);
    }

    private static boolean ytIsSongLabel(String s) {
        if (s == null) return false;
        String t = s.trim();
        return "\u6b4c\u66f2".equals(t) || "\u5355\u66f2".equals(t)
                || "Song".equalsIgnoreCase(t) || "Track".equalsIgnoreCase(t);
    }

    private static void addYtItem(Page p, JSONObject r) {
        try {
            final JSONObject pid = r.optJSONObject("playlistItemData");
            final String vid = pid == null ? "" : pid.optString("videoId", "");
            if (vid.isEmpty()) return;
            final JSONArray fc = r.optJSONArray("flexColumns");
            if (fc == null) return;
            final String title = ytCol(fc, 0);
            if (title.isEmpty()) return;
            final ArrayList<String> parts = ytParts(ytCol(fc, 1));
            int start = 0;
            if (!parts.isEmpty()) {
                String p0 = parts.get(0);
                if (ytIsNoiseLabel(p0)) return;   // 6.5.54: 视频/播放列表/专辑/音乐人 等噪声不入列表
                if (ytIsSongLabel(p0)) start = 1;
            }
            String artist = "", album = "";
            for (int i = start; i < parts.size(); i++) {
                String part = parts.get(i);
                if (ytIsDurationToken(part)) continue;
                String low = part.toLowerCase();
                if (part.indexOf("\u6b21\u89c2\u770b") >= 0 || low.contains("views") || low.contains("观看")) continue;
                if (artist.isEmpty()) artist = part;
                else if (album.isEmpty()) album = part;
            }
            p.t.add(title);
            p.a.add(artist);
            p.b.add(album);
            p.p.add(vid);
            rememberCover(6, vid, "https://i.ytimg.com/vi/" + vid + "/hqdefault.jpg");
        } catch (Throwable ignored) {
        }
    }

    private static void ytShelf(Page p, JSONArray its) {
        if (its == null) return;
        for (int m = 0; m < its.length(); m++) {
            final JSONObject it = its.optJSONObject(m);
            if (it == null) continue;
            final JSONObject r = it.optJSONObject("musicResponsiveListItemRenderer");
            if (r != null) addYtItem(p, r);
            final JSONObject sh = it.optJSONObject("musicShelfRenderer");
            if (sh != null) ytShelf(p, sh.optJSONArray("contents"));
        }
    }

    private static Page ytSearch(String q) throws Exception {
        final JSONObject body = new JSONObject();
        body.put("query", q);
        final JSONObject j = ytCall("search", body);
        final Page p = new Page();
        try {
            final JSONObject contents = j.optJSONObject("contents");
            final JSONObject tabbed = contents == null ? null
                    : contents.optJSONObject("tabbedSearchResultsRenderer");
            final JSONArray tabs = tabbed == null ? null : tabbed.optJSONArray("tabs");
            if (tabs == null) return p;
            for (int i = 0; i < tabs.length(); i++) {
                final JSONObject tab = tabs.optJSONObject(i);
                final JSONObject tr = tab == null ? null : tab.optJSONObject("tabRenderer");
                final JSONObject content = tr == null ? null : tr.optJSONObject("content");
                final JSONObject slr = content == null ? null : content.optJSONObject("sectionListRenderer");
                final JSONArray secs = slr == null ? null : slr.optJSONArray("contents");
                if (secs == null) continue;
                for (int k = 0; k < secs.length(); k++) {
                    final JSONObject sec = secs.optJSONObject(k);
                    if (sec == null) continue;
                    final JSONObject isr = sec.optJSONObject("itemSectionRenderer");
                    if (isr != null) ytShelf(p, isr.optJSONArray("contents"));
                    final JSONObject sh = sec.optJSONObject("musicShelfRenderer");
                    if (sh != null) ytShelf(p, sh.optJSONArray("contents"));
                }
            }
        } catch (Throwable ignored) {
        }
        return p;
    }

    private static long sLastYtClen = 0L;
    /** 6.5.73：最近一次 ytStream 是否带上了 PO token（带上就能下整首，不再被限 1MB）。 */
    private static boolean sLastYtPotUsed = false;
    private static String sLastYtClient = "";
    private static String sLastYtUa = "";

    /** 6.5.65：没有 PO token 时 googlevideo 只给前 1MB，必须挑 contentLength<=1MB 的音频格式。 */
    private static String ytPickAudio(JSONArray af) {
        if (af == null) return "";
        String bestFit = "";
        long bestFitScore = -1;
        long bestFitClen = 0L;
        String smallest = "";
        long smallestLen = Long.MAX_VALUE;
        for (int i = 0; i < af.length(); i++) {
            final JSONObject f = af.optJSONObject(i);
            if (f == null) continue;
            final String mime = f.optString("mimeType", "");
            if (mime.indexOf("audio") < 0) continue;
            final String u = f.optString("url", "");
            if (u.isEmpty()) continue;
            long clen = 0L;
            try { clen = Long.parseLong(f.optString("contentLength", "0")); } catch (Throwable ignored) {}
            final int br = f.optInt("bitrate", 0);
            // 6.5.86：sLastYtPotUsed 为真（VISIONOS 或带 pot）时能整首下，就不必再卡 1MB，
            // 直接按 音质/m4a 优先挑
            if (clen > 0 && (sLastYtPotUsed || clen <= 1000000L)) {
                final long score = (mime.indexOf("audio/mp4") >= 0 ? 5000000L : 0L) + br;
                if (score > bestFitScore) { bestFitScore = score; bestFit = u; bestFitClen = clen; }
            }
            if (clen > 0 && clen < smallestLen) { smallestLen = clen; smallest = u; }
        }
        if (!bestFit.isEmpty()) { sLastYtClen = bestFitClen; return bestFit; }
        sLastYtClen = (smallestLen == Long.MAX_VALUE ? 0L : smallestLen);
        return smallest;
    }

    /** 6.5.40：YouTube Music 取流——按客户端依次试，谁能出 streamingData 就用谁。
     *  WEB_REMIX 现在会被要求 PO token（The page needs to be reloaded.）；
     *  ANDROID_VR 未登录时报 LOGIN_REQUIRED（Sign in to confirm you're not a bot），
     *  带上 Google 登录 Cookie 后有机会直接出流。都不行就把各自的 reason 拼出来抛给 UI。 */
    private static boolean spIdMatches(String a, String b) { return a != null && a.equals(b); }
    private static String sTrackTitleCache = "";

    /** 6.7.48：恢复 6.7.41 原版单次整流下载（回滚 6.7.47 分段下载，>1MB 偏移会被 403）。 */
private static byte[] ytHttpBytes(String url) throws Exception {
        Exception last = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            try { return ytHttpBytesOnce(url); }
            catch (java.net.UnknownHostException u) {
                last = u;
                try { Thread.sleep(500L + attempt * 700L); } catch (Throwable ignored) {}
            } catch (java.net.SocketTimeoutException u) {
                last = u;
                try { Thread.sleep(400L + attempt * 500L); } catch (Throwable ignored) {}
            } catch (java.io.IOException u) {
                // 6.5.85：Connection reset / unexpected end of stream 也算抖动，重试
                last = u;
                try { Thread.sleep(400L + attempt * 500L); } catch (Throwable ignored) {}
            }
        }
        throw (last == null ? new Exception("DNS 失败") : last);
    }

    private static byte[] ytHttpBytesOnce(String url) throws Exception {
        final boolean full = sLastYtPotUsed;
        final java.net.HttpURLConnection c =
                (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(45000);
        c.setRequestProperty("User-Agent", (sLastYtUa == null || sLastYtUa.isEmpty())
                ? "com.google.android.youtube/20.10.38 (Linux; U; Android 11) gzip" : sLastYtUa);
        c.setRequestProperty("Range", full ? "bytes=0-" : "bytes=0-1048575");
        int st = c.getResponseCode();
        if (st == 403 || st == 410) {
            // token 可能失效：清掉缓存，下次 ytStream 会重新生成
            sYtPotCache.clear();
            sYtPotTime.clear();
        }
        InputStream in = st >= 400 ? c.getErrorStream() : c.getInputStream();
        if (in == null) { c.disconnect(); throw new Exception("HTTP " + st); }
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        in.close();
        String cr = c.getHeaderField("Content-Range");
        c.disconnect();
        byte[] out = b.toByteArray();
        if (st < 200 || st >= 300) {
            String sn = "";
            try {
                sn = new String(out, 0, Math.min(out.length, 300), "UTF-8").replace('\n', ' ').replace('\r', ' ');
            } catch (Throwable ignored) {}
            throw new Exception("HTTP " + st + " " + sn);
        }
        if (cr != null && cr.indexOf('/') > 0) {
            long total = -1;
            try { total = Long.parseLong(cr.substring(cr.indexOf('/') + 1).trim()); } catch (Throwable ignored) {}
            if (total > 0 && total > out.length) {
                throw new Exception("TOO_BIG " + out.length + "/" + total
                        + (full ? "（带 PO token 仍被限流）" : "（无 PO token 只能下前 1MB）"));
            }
        }
        return out;
    }

    /** 6.5.66：取流+下载，失败换新 URL 再试 3 次。 */
    private static String ytStreamFile(String vid, String cacheKey) throws Exception {
        String last = "";
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                String u = ytStream(vid);
                return ytDownloadStream(u, cacheKey);
            } catch (Throwable t) {
                last = String.valueOf(t);
                try { Thread.sleep(700L); } catch (Throwable ignored) {}
            }
        }
        throw new Exception("第3次失败: " + last);
    }

    /** 6.5.61：googlevideo 直链 MediaPlayer 打不开（what=1/-2147483648），改为下载到本地再播。 */
    private static String ytDownloadStream(String url, String cacheKey) throws Exception {
        File dir = new File(sDataDir, "stream");
        if (!dir.isDirectory()) dir.mkdirs();
        File f = new File(dir, md5Hex(cacheKey == null ? url : cacheKey) + ".m4a");
        if (f.isFile() && f.length() > 68000L) return f.getAbsolutePath();   // 复用缓存
        byte[] d = ytHttpBytes(url);
        if (d == null || d.length < 20000) throw new Exception("音频下载过小: " + (d == null ? 0 : d.length));
        File tmp = new File(f.getAbsolutePath() + ".part");
        FileOutputStream fo = new FileOutputStream(tmp);
        fo.write(d);
        fo.close();
        if (f.exists()) f.delete();
        if (!tmp.renameTo(f)) { tmp.renameTo(f); }
        return f.getAbsolutePath();
    }

    /** 6.7.44：Spotify → YouTube 匹配结果（同一首原版的 vid 与时长）。 */
    private static final class SpYtMatch {
        String vid = "";
        String title = "";
        String artist = "";
        long durMs = 0L;
        long refDurMs = 0L;
        String qTitle = "";
        String qArtist = "";
        int score = 0;
    }

    private static final java.util.concurrent.atomic.AtomicBoolean sFgSpDownloading = new java.util.concurrent.atomic.AtomicBoolean(false);
    private static final java.util.Map<String, SpYtMatch> sSpMatchCache =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<String, Long> sSpDurCache =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static final class YtCand {
        String vid = "", t = "", a = "";
        long durMs = 0L;
    }

    /** 6.7.44：传统简转换（消除繁简差异导致漏掉原唱、误中翻唱）。 */
    private static volatile android.icu.text.Transliterator sT2STl = null;
    private static String toSimp(String s) {
        if (s == null || s.isEmpty()) return s == null ? "" : s;
        try {
            if (sT2STl == null) {
                synchronized (Backend.class) {
                    if (sT2STl == null) sT2STl = android.icu.text.Transliterator.getInstance("Traditional-Simplified");
                }
            }
            synchronized (sT2STl) {
                return sT2STl.transliterate(s);
            }
        } catch (Throwable t) { return s; }
    }

    private static String stripParen(String s) {
        if (s == null) return "";
        return s.replaceAll("[\\(（\\[【][^\\(\\)（）\\[\\]【】]*[\\)\\]】]", " ").replaceAll("\\s{2,}", " ").trim();
    }

    /** 严格歌名匹配：全名规范化相等、或去括号副标题后规范化相等；拒绝短词被子串包含误判（如 Peter Pan）。 */
    private static boolean titleMatchStrict(String a, String b) {
        if (a == null || b == null) return false;
        String x0 = a.trim(), y0 = b.trim();
        // LRCLIB 有些标题是「歌手 - 歌名」格式
        int dash = y0.indexOf(" - ");
        if (dash > 0 && dash < y0.length() - 3) {
            String tail = y0.substring(dash + 3).trim();
            if (!tail.isEmpty()) y0 = tail;
        }
        String fx = normTitle(toSimp(x0)), fy = normTitle(toSimp(y0));
        if (fx.isEmpty() || fy.isEmpty()) return false;
        if (fx.equals(fy)) return true;
        String nx = normTitle(toSimp(stripParen(x0))), ny = normTitle(toSimp(stripParen(y0)));
        return !nx.isEmpty() && nx.equals(ny);
    }

    /** 歌手匹配：支持多歌手分隔、繁简统一、拉丁姓/名倒序（Wong, Faye）及英文 token 重合。 */
    private static boolean artistMatch(String a, String b) {
        if (a == null || b == null) return false;
        final String x = toSimp(a).toLowerCase(), y = toSimp(b).toLowerCase();
        final String nx = normTitle(x), ny = normTitle(y);
        if (nx.isEmpty() || ny.isEmpty()) return true;   // 有一侧缺歌手时不单独否决，交给歌名+时长
        if (nx.equals(ny) || nx.contains(ny) || ny.contains(nx)) return true;
        final String[] as = x.split("[,/、，；;]| feat\\.? | ft\\.? | & | 和 ", -1);
        for (String pa : as) {
            final String na = normTitle(pa);
            if (na.length() >= 2 && (ny.contains(na) || (ny.length() >= 2 && ny.length() < na.length() && na.contains(ny)))) return true;
            // 拉丁词 token（长度>=4）重合，处理 "Wong, Faye" vs "Faye Wong"
            for (String tokA : pa.replaceAll("[^a-zA-Z\\u4e00-\\u9fff ]", " ").trim().split("\\s+")) {
                if (tokA.length() < 4) continue;
                if (y.contains(tokA.toLowerCase())) return true;
            }
        }
        return false;
    }

    private static final String[] SP_BAD_VER = {
            "slowed", "sped up", "speed up", "sped", "nightcore", "reverb", "8d audio", "8d",
            "karaoke", "instrumental", "伴奏", "翻唱", "cover", "remix", "混音",
            "live", "现场", "现场版", "dj版", "mashup", "acoustic", "unplugged"
    };

    private static int verPenalty(String origT, String candT) {
        final String lo = origT == null ? "" : origT.toLowerCase();
        final String lc = candT == null ? "" : candT.toLowerCase();
        int pen = 0;
        for (String w : SP_BAD_VER) {
            if (lc.contains(w) && !lo.contains(w)) pen += 80;
            else if (lc.contains(w) && lo.contains(w)) pen -= 20;   // 原曲本身就标注了 Remix/Live 版本，匹配加分
        }
        if (lc.contains("lyric video") || lc.contains("lyrics on screen")) pen += 20;
        return pen;
    }

    private static long parseMinSec(String s) {
        if (s == null) return 0L;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{1,3}):(\\d{2})\\s*$").matcher(s.trim());
        if (!m.find()) return 0L;
        try {
            long sec = Long.parseLong(m.group(1)) * 60L + Long.parseLong(m.group(2));
            return sec > 20L ? sec * 1000L : 0L;
        } catch (Throwable t) { return 0L; }
    }

    /** 仅歌曲搜索（params 过滤掉视频/播客/电台/专辑），解析标题、歌手、时长。 */
    private static ArrayList<YtCand> ytSearchSongsOnly(String q) {
        final ArrayList<YtCand> out = new ArrayList<>();
        try {
            final JSONObject body = new JSONObject();
            body.put("query", q);
            body.put("params", "EgWKAQIIAWoKEAkQBRAKEAMQBA==");
            final JSONObject j = ytCallFast("search", body);
            final ArrayList<JSONObject> list = new ArrayList<>();
            ytCollectAll(j, "musicResponsiveListItemRenderer", list);
            for (JSONObject r : list) {
                final String vid = r.optJSONObject("playlistItemData") == null ? ""
                        : r.optJSONObject("playlistItemData").optString("videoId", "");
                if (vid.isEmpty()) continue;
                final String title = ytCol(r.optJSONArray("flexColumns"), 0);
                if (title.isEmpty()) continue;
                final ArrayList<String> parts = ytParts(ytCol(r.optJSONArray("flexColumns"), 1));
                boolean noise = false;
                for (String p0 : parts) {
                    final String p = p0.trim();
                    if (ytIsNoiseLabel(p) || "分集".equals(p) || "播客".equals(p)
                            || "Episode".equalsIgnoreCase(p) || "Podcast".equalsIgnoreCase(p)) { noise = true; break; }
                }
                if (noise) continue;
                int st = 0;
                if (!parts.isEmpty() && ytIsSongLabel(parts.get(0))) st = 1;
                String artist = "";
                long durMs = 0L;
                for (int i = st; i < parts.size(); i++) {
                    final String part = parts.get(i).trim();
                    final long d = parseMinSec(part);
                    if (d > 0) { if (durMs <= 0) durMs = d; continue; }
                    final String low = part.toLowerCase();
                    if (part.indexOf("次观看") >= 0 || part.indexOf("观看") >= 0 || low.contains("views") || low.contains("plays")) continue;
                    if (artist.isEmpty()) artist = part;
                }
                // 时长有时在 fixedColumns[0]
                if (durMs <= 0) {
                    try {
                        final JSONArray fcFix = r.optJSONArray("fixedColumns");
                        if (fcFix != null && fcFix.length() > 0) {
                            final JSONObject tx = fcFix.optJSONObject(0).optJSONObject("musicResponsiveListItemFixedColumnRenderer").optJSONObject("text");
                            String ft = tx.optString("simpleText", "");
                            if (ft.isEmpty()) {
                                final JSONArray runs = tx.optJSONArray("runs");
                                if (runs != null) for (int i = 0; i < runs.length(); i++) ft += runs.optJSONObject(i).optString("text", "");
                            }
                            durMs = parseMinSec(ft);
                        }
                    } catch (Throwable ignored) {}
                }
                final YtCand c = new YtCand();
                c.vid = vid; c.t = title; c.a = artist; c.durMs = durMs;
                out.add(c);
            }
        } catch (Throwable t) {
            favLog("ytSearchSongsOnly ERR q=" + q + " " + t);
        }
        return out;
    }

    /** 6.7.46：普通 ytSearch 兜底（仅歌曲筛选返回空时），逐项过滤噪声标签。 */
    private static ArrayList<YtCand> ytSearchSongsFallback(String q) {
        final ArrayList<YtCand> out = new ArrayList<>();
        try {
            final Page p = ytSearch(q);
            for (int i = 0; i < p.p.size(); i++) {
                final String vid = p.p.get(i);
                final String title = p.t.get(i);
                if (vid == null || vid.isEmpty() || title == null || title.isEmpty()) continue;
                final YtCand c = new YtCand();
                c.vid = vid; c.t = title;
                c.a = i < p.a.size() ? p.a.get(i) : "";
                // 时长不在 ytSearch 的 flexColumns 结构里时留 0，由打分按歌手权重处理
                out.add(c);
            }
        } catch (Throwable ignored) {}
        return out;
    }

    /** 网易云搜索候选（带原曲时长 dt 与原生歌手名），用于交叉确认原曲时长和中文歌手名。 */
    private static final class NeCand {
        String id = "", t = "", a = "";
        long durMs = 0L;
    }

    private static ArrayList<NeCand> neSearchMeta(String q) {
        final ArrayList<NeCand> out = new ArrayList<>();
        try {
            final JSONObject j = new JSONObject(fastHttp("GET",
                    "https://music.163.com/api/cloudsearch/pc?s=" + java.net.URLEncoder.encode(q, "UTF-8")
                            + "&type=1&limit=15&offset=0", neH(), null));
            final JSONArray arr = j.optJSONObject("result") == null ? null : j.optJSONObject("result").optJSONArray("songs");
            if (arr == null) return out;
            for (int i = 0; i < arr.length(); i++) {
                final JSONObject s = arr.optJSONObject(i);
                if (s == null) continue;
                final NeCand c = new NeCand();
                c.id = String.valueOf(s.optLong("id", 0));
                c.t = s.optString("name", "");
                c.a = artistOf(s);
                c.durMs = s.optLong("dt", 0L);
                if (!c.t.isEmpty() && !"0".equals(c.id)) out.add(c);
            }
        } catch (Throwable ignored) {}
        return out;
    }

    private static long neMetaPickRef(String title, String artist, ArrayList<NeCand> list, String[] nativeOut) {
        long bestDur = 0L; int bestSc = -9999;
        for (NeCand c : list) {
            if (!titleMatchStrict(title, c.t) && !titleMatchStrict(toSimp(title), c.t)) continue;
            int sc = 60;
            if (normTitle(toSimp(stripParen(title))).equals(normTitle(toSimp(stripParen(c.t))))) sc += 40;
            if (artistMatch(artist, c.a)) sc += 80;
            sc -= verPenalty(title, c.t);
            if (sc > bestSc) { bestSc = sc; bestDur = c.durMs; nativeOut[0] = c.a; }
        }
        // 原生歌手名（即便 Spotify 给的是英文歌手名，只要歌名严格匹配，第 1~3 名通常是原曲）
        return bestSc >= 90 ? bestDur : 0L;
    }

    /** 6.7.46：从网易云候选中按「歌名严格匹配 + 与原曲参考时长最接近（<=12s）」挑出原唱原生歌手名与精确时长。 */
    private static void nePickNativeArtistAndDur(String title, long refDurMs, ArrayList<NeCand> list, String[] outNativeA, long[] outDur) {
        long bestDiff = Long.MAX_VALUE; int bestSc = -1;
        for (NeCand c : list) {
            if (!titleMatchStrict(title, c.t) && !titleMatchStrict(toSimp(title), c.t)) continue;
            final long diff = (refDurMs > 0L && c.durMs > 0L) ? Math.abs(c.durMs - refDurMs) : 3000L;
            if (refDurMs > 0L && diff > 15000L) continue;
            int sc = 100;
            if (c.durMs > 0L && refDurMs > 0L && diff <= 4000L) sc += 80;   // 毫秒级接近原版 -> 原唱铁证
            if (normTitle(toSimp(stripParen(c.t))).equals(normTitle(toSimp(stripParen(title))))) sc += 30;
            sc -= verPenalty(title, c.t);
            if (bestSc < 0 || sc > bestSc || (sc == bestSc && diff < bestDiff)) {
                bestSc = sc; bestDiff = diff;
                if (outNativeA.length > 0) outNativeA[0] = c.a;
                if (outDur.length > 0) outDur[0] = c.durMs;
            }
        }
    }

    /** 6.7.45：匹配/歌词查询专用快速请求——5s 连接 / 8s 读取、最多重试 1 次，杜绝慢接口把点歌拖成几分钟。 */
    private static String fastHttp(String method, String url, String headers, String body) throws Exception {
        Exception last = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(5000);
                c.setReadTimeout(8000);
                c.setRequestMethod(method);
                c.setInstanceFollowRedirects(true);
                if (headers != null) {
                    for (String line : hdrSplit(headers.replace("\\n", "\n"))) {
                        if (line == null) continue;
                        int k = line.indexOf(':');
                        if (k > 0) c.setRequestProperty(line.substring(0, k).trim(), line.substring(k + 1).trim());
                    }
                }
                if (body != null) {
                    c.setDoOutput(true);
                    final byte[] b = body.getBytes("UTF-8");
                    c.getOutputStream().write(b);
                }
                final int code = c.getResponseCode();
                java.io.InputStream is = code >= 200 && code < 300 ? c.getInputStream() : c.getErrorStream();
                if (is == null) throw new Exception("HTTP " + code);
                final java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                final byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) != -1) bos.write(buf, 0, n);
                try { is.close(); } catch (Throwable ignored) {}
                c.disconnect();
                final String txt = bos.toString("UTF-8");
                if (code >= 200 && code < 300) return txt;
                throw new Exception("HTTP " + code + " " + txt.substring(0, Math.min(80, txt.length())));
            } catch (Throwable t) {
                last = t instanceof Exception ? (Exception) t : new Exception(String.valueOf(t));
                try { if (c != null) c.disconnect(); } catch (Throwable ignored) {}
                if (attempt == 0) try { Thread.sleep(300L); } catch (Throwable ignored) {}
            }
        }
        throw new Exception(String.valueOf(last));
    }

    private static JSONObject ytCallFast(String path, JSONObject body) throws Exception {
        final JSONObject ctx = new JSONObject();
        final JSONObject client = new JSONObject();
        client.put("clientName", "WEB_REMIX");
        client.put("clientVersion", "1.20250101.00.00");
        client.put("hl", "zh-CN");
        client.put("gl", "US");
        ctx.put("client", client);
        body.put("context", ctx);
        final StringBuilder hs = new StringBuilder();
        hs.append("Content-Type: application/json\nX-YouTube-Client-Name: 67\nX-YouTube-Client-Version: 1.20250101.00.00\nUser-Agent: ").append(ua());
        final String ckh = ytCookieHeader();
        if (!ckh.isEmpty()) hs.append("\nCookie: ").append(ckh);
        return new JSONObject(fastHttp("POST", "https://music.youtube.com/youtubei/v1/" + path, hs.toString(), body.toString()));
    }

    private static long findSpDurationDeep(Object node, int depth) {
        if (node == null || depth > 22) return 0L;
        try {
            if (node instanceof JSONObject) {
                final JSONObject o = (JSONObject) node;
                if (o.has("totalMilliseconds")) {
                    long v = o.optLong("totalMilliseconds", 0L);
                    if (v > 20000L && v < 3600000L) return v;
                }
                final JSONArray keys = o.names();
                if (keys != null) {
                    for (int i = 0; i < keys.length(); i++) {
                        final String k = keys.optString(i);
                        if ("coverArt".equals(k) || "images".equals(k) || "profile".equals(k)) continue;
                        long v = findSpDurationDeep(o.opt(k), depth + 1);
                        if (v > 0) return v;
                    }
                }
            } else if (node instanceof JSONArray) {
                final JSONArray a = (JSONArray) node;
                for (int i = 0; i < a.length(); i++) {
                    long v = findSpDurationDeep(a.opt(i), depth + 1);
                    if (v > 0) return v;
                }
            }
        } catch (Throwable ignored) {}
        return 0L;
    }

    private static long spTrackDurationMs(String spId, String title, String artist) {
        final String key = spId == null ? "" : spId;
        Long cached = sSpDurCache.get(key);
        if (cached != null && cached.longValue() > 0L) return cached.longValue();
        long d = 0L;
        try {
            if (key.length() >= 16) {
                final String tok = spToken();
                final String vars = java.net.URLEncoder.encode("{\"uri\":\"spotify:track:" + key + "\"}", "UTF-8");
                final String ext = java.net.URLEncoder.encode("{\"persistedQuery\":{\"version\":1,\"sha256Hash\":\"e7b1bf4e95cb3d733d48b442f93006e9712fd504e8b88d7a82e6e3bac9306a6b\"}}", "UTF-8");
                final String u = "https://api-partner.spotify.com/pathfinder/v1/query?operationName=getTrack&variables=" + vars + "&extensions=" + ext;
                final String raw = fastHttp("GET", u, "User-Agent: " + ua() + "\nAuthorization: Bearer " + tok + "\nApp-Platform: WebPlayer", null);
                final JSONObject g = new JSONObject(raw).optJSONObject("data");
                if (g != null) d = findSpDurationDeep(g, 0);
            }
        } catch (Throwable ignored) {}
        if (d <= 0L) {
            try { d = neMetaPickRef(title, artist, neSearchMeta((title + " " + artist).trim()), new String[1]); }
            catch (Throwable ignored) {}
        }
        if (d > 0L) sSpDurCache.put(key, Long.valueOf(d));
        return d;
    }

    private static int scoreYtForSp(String t, String a, String nativeA, long refDurMs, YtCand c) {
        if (!titleMatchStrict(t, c.t) && !titleMatchStrict(toSimp(t), c.t)) return -9999;
        int sc = 80;
        if (normTitle(toSimp(stripParen(t))).equals(normTitle(toSimp(stripParen(c.t))))) sc += 30;
        final boolean am = artistMatch(a, c.a)
                || (nativeA != null && !nativeA.isEmpty() && artistMatch(nativeA, c.a));
        final boolean durKnown = refDurMs > 0L && c.durMs > 0L;
        long diffSec = durKnown ? Math.abs(c.durMs - refDurMs) / 1000L : -1L;
        if (am) {
            sc += 60;
            if (durKnown) {
                if (diffSec <= 8L) sc += 100;
                else if (diffSec <= 15L) sc += 40;
                else if (diffSec > 35L) sc -= 200;
            }
        } else if (durKnown && diffSec <= 8L) {
            // 跨语言歌手名（英文↔中文↔日文罗马音）文字对不上，但歌名严格相同且时长差 <=8 秒：视为高度可信，不重罚
            sc += 65;
        } else if (durKnown && diffSec <= 15L) {
            sc += 20;
        } else {
            // 歌手对不上且时长也不能证明是同一版 -> 强烈抑制（同名翻唱基本落在这里）
            sc -= 150;
        }
        sc -= verPenalty(t, c.t);
        return sc;
    }

    /** 6.7.44：为 Spotify 曲目挑选严格匹配原版的 YouTube 歌曲音轨（带结果缓存与三重校验）。 */
    private static final java.util.Map<String, java.util.concurrent.FutureTask<SpYtMatch>> sSpMatchInFlight =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static SpYtMatch spPickYtMatch(final String spId, final String title, final String artist) throws Exception {
        final String key = spId == null ? "" : spId;
        SpYtMatch hit = sSpMatchCache.get(key);
        if (hit != null && hit.vid != null && !hit.vid.isEmpty()) return hit;
        java.util.concurrent.FutureTask<SpYtMatch> fut = sSpMatchInFlight.get(key);
        if (fut != null) {
            try { return fut.get(45L, java.util.concurrent.TimeUnit.SECONDS); }
            catch (Throwable t) { return spPickYtMatchInner(spId, title, artist); }
        }
        fut = new java.util.concurrent.FutureTask<>(new java.util.concurrent.Callable<SpYtMatch>() {
            @Override public SpYtMatch call() throws Exception {
                return spPickYtMatchInner(spId, title, artist);
            }
        });
        sSpMatchInFlight.put(key, fut);
        fut.run();
        try {
            return fut.get(45L, java.util.concurrent.TimeUnit.SECONDS);
        } finally {
            sSpMatchInFlight.remove(key, fut);
        }
    }

    private static SpYtMatch spPickYtMatchInner(String spId, String title, String artist) throws Exception {
        SpYtMatch hit = sSpMatchCache.get(spId == null ? "" : spId);
        if (hit != null && hit.vid != null && !hit.vid.isEmpty()) return hit;
        String t = title == null ? "" : title.trim();
        String a = artist == null ? "" : artist.trim();
        if (t.isEmpty()) {
            int k = DP.indexOf(spId);
            if (k >= 0 && k < DT.size()) { t = DT.get(k); if (k < DA.size()) a = DA.get(k); }
        }
        if (t.isEmpty()) {
            try {
                JSONObject d = spGqlChecked("getTrack", "{\"uri\":\"spotify:track:" + spId + "\"}",
                        "e7b1bf4e95cb3d733d48b442f93006e9712fd504e8b88d7a82e6e3bac9306a6b");
                Page p = new Page();
                collectSpTracks(d, p, 0);
                if (!p.t.isEmpty()) { t = p.t.get(0); a = p.a.get(0); }
            } catch (Throwable ignored) {}
        }
        if (t.isEmpty()) throw new Exception("Spotify曲目缺少歌名信息");
        // 保留括号中的版本信息用于版本惩罚判断（例如原曲本身就是 Live/Remix 时不罚），搜索词用去括号主标题
        final String origFullT = t;
        t = stripParen(t);

        // 1) 参考时长：Spotify getTrack（失败先用网易云 dt 粗估）
        long refDur = spTrackDurationMs(spId, t, a);
        String nativeA = a;
        try {
            final ArrayList<NeCand> nc = neSearchMeta((toSimp(t) + " " + a).trim());
            final ArrayList<NeCand> nc2 = neSearchMeta(toSimp(t));
            final ArrayList<NeCand> all = new ArrayList<>(nc);
            for (NeCand c : nc2) {
                boolean dup = false;
                for (NeCand d : all) if (c.t.equals(d.t) && c.a.equals(d.a) && c.durMs == d.durMs) { dup = true; break; }
                if (!dup) all.add(c);
            }
            final String[] naOut = new String[]{nativeA};
            final long[] ndOut = new long[]{refDur};
            nePickNativeArtistAndDur(t, refDur, all, naOut, ndOut);
            if (naOut[0] != null && !naOut[0].isEmpty()) nativeA = naOut[0];
            if (ndOut[0] > 0L && (refDur <= 0L || Math.abs(refDur - ndOut[0]) <= 15000L)) refDur = ndOut[0];
        } catch (Throwable e) {
            favLog("spMatch neMeta ERR t=" + t + " " + e);
        }

        final java.util.LinkedHashMap<String, YtCand> pool = new java.util.LinkedHashMap<>();
        final String simpT = toSimp(t);
        final String q1 = (t + " " + a).trim();
        for (YtCand c : ytSearchSongsOnly(q1)) pool.put(c.vid, c);
        final String q2 = (simpT + " " + nativeA).trim();
        if (!q2.equals(q1)) {
            for (YtCand c : ytSearchSongsOnly(q2)) pool.put(c.vid, c);
        }
        // 「仅歌曲」筛选若异常返回 0 条，用普通 ytSearch 兜底（代码内再过滤一次视频/播客标签）
        if (pool.isEmpty()) {
            for (YtCand c : ytSearchSongsFallback(q1)) pool.put(c.vid, c);
            if (pool.isEmpty()) for (YtCand c : ytSearchSongsFallback(q2)) pool.put(c.vid, c);
        }

        YtCand best = null; int bestSc = -99999;
        for (YtCand c : pool.values()) {
            final int sc = scoreYtForSp(origFullT, a, nativeA, refDur, c);
            if (sc > bestSc) { bestSc = sc; best = c; }
        }
        // 总分达到 160 才接受（歌手对得上 或 歌名严格相同且时长差 <=8s，且无版本冲突）
        if (best == null || bestSc < 160 || (!titleMatchStrict(origFullT, best.t) && !titleMatchStrict(toSimp(origFullT), best.t))) {
            favLog("spMatch REJECT no match t=" + t + " a=" + a + " nativeA=" + nativeA
                    + " refDur=" + refDur + " bestSc=" + bestSc
                    + (best != null ? " best=" + best.t + "/" + best.a + " dur=" + best.durMs : ""));
            throw new Exception("YouTube 未找到与原版匹配的音源: " + t);
        }
        if (refDur > 0L && best.durMs > 0L && Math.abs(best.durMs - refDur) > 20000L) {
            favLog("spMatch REJECT dur diff t=" + t + " refDur=" + refDur + " candDur=" + best.durMs);
            throw new Exception("候选音轨时长与原版差异过大，拒绝播放错误音轨: " + t);
        }
        final SpYtMatch m = new SpYtMatch();
        m.vid = best.vid; m.title = best.t; m.artist = best.a; m.durMs = best.durMs;
        m.refDurMs = refDur; m.qTitle = t; m.qArtist = a; m.score = bestSc;
        if (spId != null && !spId.isEmpty()) sSpMatchCache.put(spId, m);
        favLog("spMatch OK t=" + t + " -> vid=" + m.vid + " (" + m.title + " / " + m.artist + ") dur="
                + m.durMs + " refDur=" + refDur + " score=" + bestSc);
        try { rememberCover(5, spId, "https://i.ytimg.com/vi/" + m.vid + "/hqdefault.jpg"); } catch (Throwable ignored) {}
        return m;
    }

    /** 下载匹配到的音轨到按 (spId, vid) 区分的缓存文件；旧错缓存键 sp_xxx 不再使用、也不删除文件。 */
    private static String spMatchedStreamLocal(String spId, String title, String artist) throws Exception {
        final SpYtMatch m = spPickYtMatch(spId, title, artist);
        return ytDownloadStream(ytStream(m.vid), "spv2_" + spId + "_" + m.vid);
    }

    private static String spStreamViaYouTube(String spId, String title, String artist) throws Exception {
        final SpYtMatch m = spPickYtMatch(spId, title, artist);
        return ytStream(m.vid);
    }

    /** 6.5.54：YT 直链播放时带的 UA（与取流时 ANDROID 客户端一致）。 */
    private static String ytPlayH() {
        return "User-Agent: com.google.android.youtube/20.10.38 (Linux; U; Android 11) gzip";
    }

    /** 6.5.74：用与下载相同的 UA 探一个 Range，只回 HTTP 码。 */
    private static String ytCodeRange(String u, String range) {
        try {
            java.net.HttpURLConnection hc = (java.net.HttpURLConnection) new java.net.URL(u).openConnection();
            hc.setConnectTimeout(8000); hc.setReadTimeout(8000);
            hc.setRequestProperty("User-Agent", (sLastYtUa == null || sLastYtUa.isEmpty())
                    ? "com.google.android.youtube/20.10.38 (Linux; U; Android 11) gzip" : sLastYtUa);
            hc.setRequestProperty("Range", range);
            int code = hc.getResponseCode();
            hc.disconnect();
            return "" + code;
        } catch (Throwable t) { return "EX " + t.getMessage(); }
    }

    /** 6.5.60：试取 URL 是否可下载（返回 "OK" 或原因）。 */
    private static String ytProbeUrlRange(String u, String range) {
        try {
            java.net.HttpURLConnection hc = (java.net.HttpURLConnection) new java.net.URL(u).openConnection();
            hc.setConnectTimeout(6000); hc.setReadTimeout(6000);
            hc.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120.0 Safari/537.36");
            hc.setRequestProperty("Range", range);
            int code = hc.getResponseCode();
            hc.disconnect();
            return "code " + code;
        } catch (Throwable t) { return "EX " + t.getMessage(); }
    }

    private static String ytProbeUrl(String u) {
        try {
            java.net.HttpURLConnection hc = (java.net.HttpURLConnection) new java.net.URL(u).openConnection();
            hc.setConnectTimeout(6000); hc.setReadTimeout(6000);
            hc.setRequestProperty("User-Agent", "com.google.android.youtube/20.10.38 (Linux; U; Android 11) gzip");
            hc.setRequestProperty("Range", "bytes=0-1023");
            int code = hc.getResponseCode();
            hc.disconnect();
            if (code == 200 || code == 206) return "OK";
            return "HTTP " + code;
        } catch (Throwable t) {
            return "EX " + t.getMessage();
        }
    }

    /** 6.5.60：YouTube Music 取流——多 client + 可用性探测 + 重试（应对 googlevideo DNS/403 抖动）。 */

    // ================ 6.5.69 YouTube PO token（BotGuard in WebView，参考 Metrolist）================
    // YouTube 对无 PO token 的播放只放行前 1MB（偏移 >= 1MB 一律 403）。
    // 流程：watch 页取 bgChallenge → WebView 跑 BotGuard 得 botguardResponse →
    //      POST /api/jnn/v1/GenerateIT 换 integrity token → obtainPoToken(videoId) → base64。
    private static WebView sBgWeb;
    private static boolean sBgJsLoaded = false;
    private static String sYtVisitor = "";
    private static final java.util.HashMap<String, String> sYtPotCache = new java.util.HashMap<>();
    private static final java.util.HashMap<String, Long> sYtPotTime = new java.util.HashMap<>();
    /** 6.5.80：visitorData 绑定的 player 请求 token（进 serviceIntegrityDimensions）。 */
    private static String sYtPotVd = "";
    private static long sYtPotVdTime = 0L;
    private static final String YT_POT_JS = "    var bgVmFunctions = null;\n    var poTokenMinter = null;\n    function loadBotGuard(challengeData) {\n      var bgVm = window[challengeData.globalName];\n      bgVmFunctions = null;\n      if (!bgVm || !bgVm.a) throw new Error(\"BotGuard VM is unavailable\");\n      var vmLoad = bgVm.a(challengeData.program, function(asyncSnapshotFunction, shutdownFunction, passEventFunction, checkCameraFunction) {\n        bgVmFunctions = { asyncSnapshotFunction: asyncSnapshotFunction, shutdownFunction: shutdownFunction,\n          passEventFunction: passEventFunction, checkCameraFunction: checkCameraFunction };\n      }, true, undefined, function() {}, [[], []], undefined, false,\n        [function() {}, function() {}, function() {}, function() {}, function() {}]);\n      return Promise.resolve(vmLoad).then(function() {\n        return new Promise(function(resolve, reject) {\n          var attempts = 0;\n          var interval = setInterval(function() {\n            if (bgVmFunctions && bgVmFunctions.asyncSnapshotFunction) { clearInterval(interval); resolve(bgVmFunctions); }\n            else if (++attempts >= 10000) { clearInterval(interval); reject(new Error(\"Timed out waiting for BotGuard snapshot\")); }\n          }, 1);\n        });\n      });\n    }\n    function snapshot(vmFunctions, webPoSignalOutput) {\n      return new Promise(function(resolve, reject) {\n        try { vmFunctions.asyncSnapshotFunction(function(response) { resolve(response); },\n          [undefined, undefined, webPoSignalOutput, undefined]); } catch (error) { reject(error); }\n      });\n    }\n    function runBotGuard(challengeData) {\n      var interpreter = challengeData.interpreterJavascript.privateDoNotAccessOrElseSafeScriptWrappedValue;\n      if (!interpreter) throw new Error(\"BotGuard interpreter is unavailable\");\n      new Function(interpreter)();\n      var webPoSignalOutput = [];\n      return loadBotGuard({ globalName: challengeData.globalName, program: challengeData.program })\n        .then(function(vmFunctions) { return snapshot(vmFunctions, webPoSignalOutput); })\n        .then(function(response) { return { webPoSignalOutput: webPoSignalOutput, botguardResponse: response }; });\n    }\n    async function createPoTokenMinter(webPoSignalOutput, integrityToken) {\n      var getMinter = webPoSignalOutput[0];\n      if (typeof getMinter !== \"function\") throw new Error(\"BotGuard minter factory is unavailable\");\n      poTokenMinter = await getMinter(integrityToken);\n      if (typeof poTokenMinter !== \"function\") throw new Error(\"BotGuard minter is unavailable\");\n    }\n    async function obtainPoToken(identifier) {\n      if (!poTokenMinter) throw new Error(\"BotGuard minter has not been initialized\");\n      var result = await poTokenMinter(identifier);\n      if (!(result instanceof Uint8Array)) throw new Error(\"BotGuard returned an invalid token\");\n      return result;\n    }\n    ";
    private static String jq2(String x) { return JSONObject.quote(x == null ? "" : x); }

    private static void ensureBgWeb() {
        try {
            if (sBgWeb == null) {
                WebView w = new WebView(sActivity);
                android.webkit.WebSettings ws = w.getSettings();
                ws.setJavaScriptEnabled(true);
                ws.setDomStorageEnabled(true);
                w.setWebViewClient(new android.webkit.WebViewClient() {
                    @Override public void onPageFinished(WebView view, String url) {
                        spDiag("bgWeb loaded " + url);
                    }
                    @Override public void onReceivedError(WebView view, int code, String desc, String failingUrl) {
                        spDiag("bgWeb err " + code + " " + desc);
                    }
                });
                sBgWeb = w;
                sBgWeb.loadUrl("https://www.youtube.com/robots.txt");
            }
        } catch (Throwable ignored) {}
    }

    private static String potEval(final String script, final int timeoutMs) {
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        final String[] out = new String[1];
        sMain.post(new Runnable() { @Override public void run() {
            try {
                ensureBgWeb();
                if (sBgWeb == null) { latch.countDown(); return; }
                sBgWeb.evaluateJavascript(script, new android.webkit.ValueCallback<String>() {
                    @Override public void onReceiveValue(String v) { out[0] = v; latch.countDown(); }
                });
            } catch (Throwable t) { latch.countDown(); }
        }});
        try { latch.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS); } catch (Throwable ignored) {}
        return out[0];
    }

    /** evaluateJavascript 返回的是 JSON 字面量，这里解成 Java 字符串。 */
    private static String jsVal(String raw) {
        if (raw == null) return null;
        String t = raw.trim();
        if (t.isEmpty() || "null".equals(t)) return null;
        try { return new JSONObject("{\"v\":" + t + "}").optString("v", null); }
        catch (Throwable e) { return t; }
    }

    /** 6.5.84：robots.txt 的内容真出来了才算加载成功。 */
    private static boolean potPageLoaded() {
        String t = jsVal(potEval(
                "(document.body && document.body.innerText ? document.body.innerText : '').slice(0, 300)", 2500));
        return t != null && (t.indexOf("User-agent") >= 0 || t.indexOf("Disallow") >= 0);
    }

    private static void potWaitPageReady() {
        // 6.5.72：必须先等到真的加载了 youtube.com 页面（about:blank 的 readyState 也是 complete）。
        // 6.5.84：DNS 挂掉时 WebView 的错误页 location.href 也还是 youtube.com、readyState 也是
        // complete，但 BotGuard 在错误页上不填 webPoSignalOutput（实测 signalLen=0）——
        // 所以要校验页面内容，没加载出来就重载。
        for (int round = 0; round < 3; round++) {
            final long t0 = System.currentTimeMillis();
            while (System.currentTimeMillis() - t0 < 12000L) {
                String href = jsVal(potEval("location.href", 2500));
                if (href != null && href.indexOf("youtube.com") >= 0 && potPageLoaded()) return;
                try { Thread.sleep(400L); } catch (Throwable ignored) {}
            }
            spDiag("bgPage not loaded, reload round " + round);
            try {
                final WebView w = sBgWeb;
                if (w != null) {
                    sMain.post(new Runnable() {
                        @Override public void run() {
                            try { w.loadUrl("https://www.youtube.com/robots.txt"); } catch (Throwable ignored) {}
                        }
                    });
                }
            } catch (Throwable ignored) {}
        }
    }

    private static void potEnsureScript() {
        if (sBgJsLoaded) return;
        potEval("var __potDummy=1;", 3000);
        potEval(YT_POT_JS, 5000);
        sBgJsLoaded = true;
    }

    /** 6.5.77：参考 bgutil——把页面 ytcfg.set({...}) 整块注入 yt.config_（逐字一致，
     *  内含 EVENT_ID 与 VISITOR_DATA）。找不到就退回只用 EVENT_ID/VISITOR_DATA。 */
    private static String ytCfgFromHtml(String html, String evId, String vd) {
        try {
            int ci = html.indexOf("ytcfg.set({");
            if (ci >= 0) {
                int ob = html.indexOf('{', ci);
                int depth = 0, end = -1;
                boolean inStr = false; char q = 0;
                for (int i = ob; i < html.length(); i++) {
                    char c = html.charAt(i);
                    if (inStr) {
                        if (c == '\\') i++;
                        else if (c == q) inStr = false;
                        continue;
                    }
                    if (c == '"' || c == '\'') { inStr = true; q = c; continue; }
                    if (c == '{') depth++;
                    else if (c == '}') { depth--; if (depth == 0) { end = i; break; } }
                }
                if (end > ob) {
                    String t = html.substring(ob, end + 1);
                    if (t.length() > 40 && t.length() < 60000) return t;
                }
            }
        } catch (Throwable ignored) {}
        return "{\"EVENT_ID\":" + jq2(evId) + ",\"VISITOR_DATA\":" + jq2(vd) + "}";
    }

    private static String potUnescape(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length());
        int n = s.length();
        int i = 0;
        while (i < n) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < n) {
                char d = s.charAt(i + 1);
                if (d == 'x' && i + 3 < n) {
                    try { sb.append((char) Integer.parseInt(s.substring(i + 2, i + 4), 16)); i += 4; continue; } catch (Throwable ignored) {}
                } else if (d == 'u' && i + 5 < n) {
                    try { sb.append((char) Integer.parseInt(s.substring(i + 2, i + 6), 16)); i += 6; continue; } catch (Throwable ignored) {}
                }
                if (d == 'n') { sb.append('\n'); i += 2; continue; }
                if (d == 't') { sb.append('\t'); i += 2; continue; }
                sb.append(d); i += 2; continue;
            }
            sb.append(c); i++;
        }
        return sb.toString();
    }

    private static String ytVisitor() throws Exception {
        if (sYtVisitor != null && !sYtVisitor.isEmpty()) return sYtVisitor;
        try { ytSearch("music"); } catch (Throwable ignored) {}
        return sYtVisitor == null ? "" : sYtVisitor;
    }

    private static String u8Lit(byte[] b) {
        StringBuilder sb = new StringBuilder("new Uint8Array([");
        for (int i = 0; i < b.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(b[i] & 0xff);
        }
        sb.append("])");
        return sb.toString();
    }

    private static String potWaitState(String expr, int timeoutMs) throws Exception {
        final long t0 = System.currentTimeMillis();
        while (System.currentTimeMillis() - t0 < timeoutMs) {
            String raw = jsVal(potEval("JSON.stringify(" + expr + ")", 2500));
            if (raw != null && raw.length() > 2) {
                try {
                    JSONObject o = new JSONObject(raw);
                    String st = o.optString("state", "");
                    if ("ready".equals(st)) return o.optString("value", "");
                    if ("error".equals(st)) throw new Exception("JS err: " + o.optString("value", ""));
                } catch (org.json.JSONException ignored) {}
            }
            Thread.sleep(250L);
        }
        throw new Exception("wait JS timeout: " + expr);
    }

    /** 6.5.85：PO token 磁盘缓存（<modRoot>/pot_cache.txt，一行：vid\tgvsTok\tplayerTok\tts）。
     *  内存缓存只活一个进程，重启就要把 1.4MB watch 页 + BotGuard 再走一遍，
     *  等于每次开游戏都重新赌一次网络；落盘后 30 分钟内直接复用。 */
    private static boolean sPotDiskLoaded = false;

    private static void potDiskLoad() {
        if (sPotDiskLoaded) return;
        sPotDiskLoaded = true;
        try {
            if (sModRoot == null || sModRoot.isEmpty()) return;
            final File f = new File(sModRoot, "pot_cache.txt");
            if (!f.isFile()) return;
            final BufferedReader r = new BufferedReader(
                    new InputStreamReader(new FileInputStream(f), "UTF-8"));
            String ln;
            final long now = System.currentTimeMillis();
            while ((ln = r.readLine()) != null) {
                final String[] p = ln.split("\t");
                if (p.length < 4) continue;
                long ts;
                try { ts = Long.parseLong(p[3].trim()); } catch (Throwable t2) { continue; }
                if (now - ts > 1800000L) continue;
                if (!sYtPotCache.containsKey(p[0])) {
                    sYtPotCache.put(p[0], p[1]);
                    sYtPotTime.put(p[0], ts);
                }
                if ((sYtPotVd == null || sYtPotVd.isEmpty()) && !p[2].isEmpty()) {
                    sYtPotVd = p[2];
                    sYtPotVdTime = ts;
                }
            }
            r.close();
            spDiag("potDisk loaded n=" + sYtPotCache.size());
        } catch (Throwable ignored) {}
    }

    private static void potDiskSave(String vid, String gvs, String player) {
        try {
            if (sModRoot == null || sModRoot.isEmpty()) return;
            final File f = new File(sModRoot, "pot_cache.txt");
            if (f.isFile() && f.length() > 60000L) f.delete();
            final FileOutputStream fo = new FileOutputStream(f, true);
            fo.write((vid + "\t" + (gvs == null ? "" : gvs) + "\t"
                    + (player == null ? "" : player) + "\t" + System.currentTimeMillis() + "\n")
                    .getBytes("UTF-8"));
            fo.close();
        } catch (Throwable ignored) {}
    }

    /** 6.5.69：给 videoId 生成一个 player poToken（base64）。 */
    private static String ytPoToken(String videoId) throws Exception {
        final long now = System.currentTimeMillis();
        potDiskLoad();
        final Long at = sYtPotTime.get(videoId);
        if (sYtPotCache.containsKey(videoId) && at != null && now - at.longValue() < 1800000L) {
            return sYtPotCache.get(videoId);
        }
        final String uaD = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36";
        final String ck = ytCookieHeader();
        final String vd = ytVisitor();
        StringBuilder hd = new StringBuilder();
        hd.append("User-Agent: ").append(uaD)
          .append("\nAccept: text/html")
          .append("\nAccept-Language: en-US,en;q=0.9");
        if (!ck.isEmpty()) hd.append("\nCookie: ").append(ck);
        if (!vd.isEmpty()) hd.append("\nX-Goog-Visitor-Id: ").append(vd);
        final String html = http("GET", "https://www.youtube.com/watch?v=" + videoId + "&app=desktop", hd.toString(), null);
        String evId = "";
        int evi = html.indexOf("EVENT_ID");
        if (evi >= 0) {
            int q1 = html.indexOf(':', evi);
            int p1 = html.indexOf('"', q1);
            if (p1 > 0) {
                int p2 = html.indexOf('"', p1 + 1);
                if (p2 > p1) evId = html.substring(p1 + 1, p2);
            }
        }
        int bi = html.indexOf("bgChallenge");
        if (bi < 0) throw new Exception("watch 页没有 bgChallenge");
        int s0 = Math.max(0, bi - 2500);
        int s1 = Math.min(html.length(), bi + 80000);
        String frag = potUnescape(html.substring(s0, s1));
        int b2 = frag.indexOf("\"bgChallenge\"");
        if (b2 < 0) b2 = frag.indexOf("bgChallenge");
        if (b2 < 0) throw new Exception("unescape 后无 bgChallenge");
        int ob = frag.indexOf('{', b2);
        if (ob < 0) throw new Exception("bgChallenge 无对象");
        int depth = 0, end = -1;
        boolean inStr = false; char q = 0;
        for (int i = ob; i < frag.length(); i++) {
            char c = frag.charAt(i);
            if (inStr) {
                if (c == '\\') i++;
                else if (c == q) inStr = false;
                continue;
            }
            if (c == '"' || c == '\'') { inStr = true; q = c; continue; }
            if (c == '{') depth++;
            else if (c == '}') { depth--; if (depth == 0) { end = i; break; } }
        }
        if (end < 0) throw new Exception("bgChallenge JSON 不完整");
        JSONObject bg = new JSONObject(frag.substring(ob, end + 1));
        String interpUrl = "";
        JSONObject iu = bg.optJSONObject("interpreterUrl");
        if (iu != null) interpUrl = iu.optString("privateDoNotAccessOrElseTrustedResourceUrlWrappedValue", "");
        if (interpUrl.startsWith("//")) interpUrl = "https:" + interpUrl;
        if (interpUrl.isEmpty()) throw new Exception("bgChallenge 无 interpreterUrl");
        String interpJs = http("GET", interpUrl, "User-Agent: " + uaD, null);
        JSONObject cd = new JSONObject();
        JSONObject ij = new JSONObject();
        ij.put("privateDoNotAccessOrElseSafeScriptWrappedValue", interpJs);
        ij.put("privateDoNotAccessOrElseTrustedResourceUrlWrappedValue", interpUrl);
        cd.put("interpreterJavascript", ij);
        cd.put("interpreterHash", bg.optString("interpreterHash", ""));
        cd.put("program", bg.optString("program", ""));
        cd.put("globalName", bg.optString("globalName", ""));
        potEval("document.readyState", 3000);
        potWaitPageReady();
        potEnsureScript();
        potEval("globalThis.__potChallenge = " + cd.toString() + ";", 8000);
        final String ytCfg = ytCfgFromHtml(html, evId, vd);
        spDiag("ytCfg len=" + ytCfg.length() + " hasVd=" + (!vd.isEmpty() && ytCfg.indexOf(vd) >= 0));
        potEval("globalThis.__potSnap={state:'running'};globalThis.yt={config_:" + ytCfg + "};globalThis.window.yt=globalThis.yt;"
                + "runBotGuard(globalThis.__potChallenge).then(function(r){globalThis.__potSignal=r.webPoSignalOutput;"
                + "globalThis.__potSnap={state:'ready',value:r.botguardResponse};})"
                + ".catch(function(e){globalThis.__potSnap={state:'error',value:String(e)};});", 5000);
        String bgResp = potWaitState("globalThis.__potSnap", 25000);
        if (bgResp == null || bgResp.isEmpty()) throw new Exception("BotGuard 无返回");
        try {
            String sLen = jsVal(potEval("(globalThis.__potSignal ? globalThis.__potSignal.length : -1)", 2000));
            String sT0 = jsVal(potEval("typeof (globalThis.__potSignal ? globalThis.__potSignal[0] : null)", 2000));
            String gName = jsVal(potEval("typeof window[" + jq2(bg.optString("globalName", "")) + "]", 2000));
            spDiag("potDbg signalLen=" + sLen + " t0=" + sT0 + " g=" + gName
                    + " bgLen=" + bgResp.length());
        } catch (Throwable ignored) {}
        String body = "[\"O43z0dpjhgX20SCx4KAo\"," + jq2(bgResp) + "]";
        String itRaw = http("POST", "https://www.youtube.com/api/jnn/v1/GenerateIT",
                "Content-Type: application/json+protobuf\nAccept: application/json\n"
                        + "X-Goog-Api-Key: AIzaSyDyT5W0Jh49F30Pqqtyfdf7pDLFKLJoAnw\n"
                        + "X-User-Agent: grpc-web-javascript/0.1\nUser-Agent: " + uaD, body);
        JSONArray ita = new JSONArray(itRaw);
        String itB64 = ita.optString(0, "");
        byte[] itBytes = android.util.Base64.decode(itB64, android.util.Base64.DEFAULT);
        potEval("globalThis.__potMint={state:'running'};"
                + "createPoTokenMinter(globalThis.__potSignal, " + u8Lit(itBytes) + ").then(function(){"
                + "globalThis.__potMint={state:'ready',value:'ok'};})"
                + ".catch(function(e){globalThis.__potMint={state:'error',value:String(e)};});", 5000);
        potWaitState("globalThis.__potMint", 15000);
        // 6.5.83：按 yt-dlp 的 ContentBinding 规则定 identifier（6.5.80 那套两个弄反了）：
        //   PLAYER（serviceIntegrityDimensions.poToken）→ 绑 video_id
        //   GVS（URL 上的 pot=）→ 开了 html5_generate_content_po_token 实验就绑 video_id；
        //                        否则登录态绑 DATASYNC_ID、未登录绑 visitor_data。
        final boolean gvsBindVid = html.indexOf("html5_generate_content_po_token%3Dtrue") >= 0
                || html.indexOf("html5_generate_content_po_token\\u003dtrue") >= 0
                || html.indexOf("html5_generate_content_po_token=true") >= 0;
        String dsId = "";
        int dsi = html.indexOf("\"DATASYNC_ID\":\"");
        if (dsi >= 0) {
            int qEnd = html.indexOf('"', dsi + 15);
            if (qEnd > dsi) dsId = html.substring(dsi + 15, qEnd);
        }
        final String gvsIdent = gvsBindVid ? videoId : (dsId.isEmpty() ? vd : dsId);
        spDiag("potIdent gvsBindVid=" + gvsBindVid
                + " dsId=" + (dsId.isEmpty() ? "none" : dsId.substring(0, Math.min(8, dsId.length())))
                + " vdLen=" + (vd == null ? 0 : vd.length()));
        try {
            sYtPotVd = potMintFor(videoId);
            sYtPotVdTime = System.currentTimeMillis();
        } catch (Throwable vt) { spDiag("potVd FAIL " + vt); }
        String potB64 = potMintFor(gvsIdent);
        sYtPotCache.put(videoId, potB64);
        sYtPotTime.put(videoId, System.currentTimeMillis());
        potDiskSave(videoId, potB64, sYtPotVd);
        return potB64;
    }

    /** 6.5.80：用已创建的 minter 对指定 identifier 求一个 token（base64url）。 */
    private static String potMintFor(String ident) throws Exception {
        potEval("globalThis.__potTok={state:'running'};"
                + "obtainPoToken(" + u8Lit(ident.getBytes("UTF-8")) + ").then(function(t){"
                + "globalThis.__potTok={state:'ready',value:Array.from(t).join(',')};})"
                + ".catch(function(e){globalThis.__potTok={state:'error',value:String(e)};});", 5000);
        String arr = potWaitState("globalThis.__potTok", 20000);
        if (arr == null || arr.isEmpty()) throw new Exception("obtainPoToken 返回空");
        String[] parts = arr.split(",");
        byte[] potb = new byte[parts.length];
        for (int k = 0; k < parts.length; k++) potb[k] = (byte) Integer.parseInt(parts[k].trim());
        return android.util.Base64.encodeToString(potb,
                android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP);
    }

    private static String ytStream(String id) throws Exception {
        // 6.5.86：VISIONOS 不需要 PO token（Node 实测全量 206）。pot 改成懒加载：
        // 只有轮到其它 client 时才去生成，省掉每次播放都走 watch 页 + BotGuard 的十几秒。
        String potTok = "";
        boolean potTried = false;
        try { if (sYtVisitor == null || sYtVisitor.isEmpty()) ytVisitor(); } catch (Throwable ignored) {}
        // 6.5.86：yt-dlp 2026.12 的默认客户端是 tv_samsung + visionos。
        // 实测（Node 实验）：VISIONOS + visitorData 的 player 请求直接 OK，音频全量下载 206，
        // 完全不用 PO token；而 ANDROID/WEB_REMIX 走 pot 都还是 403。
        final String[][] clients = {
                {"VISIONOS", "1.02", "101", "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15"},
                {"TVHTML5", "7.20260707.07.00", "7", "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/25.lts.30.1034943-gold (unlike Gecko), Unknown_TV_Unknown_0/Unknown (Unknown, Unknown)"},
                {"WEB_REMIX", "1.20260707.12.00", "67", ua()},
                {"ANDROID", "20.10.38", "3", "com.google.android.youtube/20.10.38 (Linux; U; Android 11) gzip"},
                {"IOS", "20.10.4", "5", "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 17_4 like Mac OS X;)"},
                {"ANDROID", "20.10.38", "3", "com.google.android.youtube/20.10.38 (Linux; U; Android 11) gzip"},
                {"IOS", "20.10.4", "5", "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 17_4 like Mac OS X;)"},
        };
        String reason = "";
        StringBuilder cliLog = new StringBuilder();
        for (int i = 0; i < clients.length; i++) {
            try {
                if (i > 0) { try { Thread.sleep(400); } catch (Throwable ignored) {} }
                if (!"VISIONOS".equals(clients[i][0]) && !potTried) {
                    potTried = true;
                    for (int ptTry = 0; ptTry < 3 && potTok.isEmpty(); ptTry++) {
                        try { potTok = ytPoToken(id); }
                        catch (Throwable pt) {
                            spDiag("ytPoToken FAIL(" + ptTry + ") " + pt);
                            try { Thread.sleep(600L + ptTry * 600L); } catch (Throwable ignored) {}
                        }
                    }
                    sLastYtPotUsed = (potTok != null && !potTok.isEmpty());
                }
                final JSONObject body = new JSONObject();
                body.put("videoId", id);
                final JSONObject ctx = new JSONObject();
                final JSONObject client = new JSONObject();
                client.put("clientName", clients[i][0]);
                client.put("clientVersion", clients[i][1]);
                client.put("hl", "en");
                client.put("gl", "US");
                if ("ANDROID".equals(clients[i][0])) {
                    client.put("androidSdkVersion", 30);
                    client.put("osName", "Android");
                    client.put("osVersion", "11");
                } else if ("IOS".equals(clients[i][0])) {
                    client.put("deviceModel", "iPhone16,2");
                    client.put("osName", "iPhone");
                    client.put("osVersion", "17.4");
                } else if ("VISIONOS".equals(clients[i][0])) {
                    client.put("deviceMake", "Apple");
                    client.put("deviceModel", "RealityDevice17,1");
                    client.put("userAgent", clients[i][3]);
                    client.put("osName", "visionOS");
                    client.put("osVersion", "26.5.23O471");
                }
                if (sYtVisitor != null && !sYtVisitor.isEmpty()) client.put("visitorData", sYtVisitor);
                ctx.put("client", client);
                body.put("context", ctx);
                body.put("contentCheckOk", true);
                body.put("racyCheckOk", true);
                final String potPlayer = (sYtPotVd != null && !sYtPotVd.isEmpty()) ? sYtPotVd : potTok;
                if (!potPlayer.isEmpty()) {
                    JSONObject sid = new JSONObject();
                    sid.put("poToken", potPlayer);
                    body.put("serviceIntegrityDimensions", sid);
                }
                String hs = "Content-Type: application/json"
                        + "\nX-YouTube-Client-Name: " + clients[i][2]
                        + "\nX-YouTube-Client-Version: " + clients[i][1]
                        + "\nUser-Agent: " + clients[i][3]
                        + (("TVHTML5".equals(clients[i][0]) || "WEB_REMIX".equals(clients[i][0]))
                            && ytCookieHeader() != null && !ytCookieHeader().isEmpty()
                            ? "\nCookie: " + ytCookieHeader() : "")
                        + (sYtVisitor != null && !sYtVisitor.isEmpty()
                            ? "\nX-Goog-Visitor-Id: " + sYtVisitor : "");
                final String apiBase = "WEB_REMIX".equals(clients[i][0])
                        ? "https://music.youtube.com" : "https://www.youtube.com";
                final JSONObject j = new JSONObject(http("POST",
                        apiBase + "/youtubei/v1/player?prettyPrint=false", hs, body.toString()));
                final JSONObject ps = j.optJSONObject("playabilityStatus");
                final String st = ps == null ? "" : ps.optString("status", "");
                if (!"OK".equals(st)) {
                    String rsn = (ps == null ? st : ps.optString("reason", st));
                    cliLog.append(clients[i][0]).append(":NOTOK(").append(st).append('/').append(rsn).append(") | ");
                    reason = (reason.isEmpty() ? "" : reason + " | ")
                            + clients[i][0] + ": " + rsn;
                    continue;
                }
                final JSONObject sd = j.optJSONObject("streamingData");
                // 6.5.84：看清楚这个 client 给的格式是直链还是 signatureCipher（web 客户端要解 n-sig）
                try {
                    JSONArray afd = sd == null ? null : sd.optJSONArray("adaptiveFormats");
                    int nUrl = 0, nCip = 0;
                    if (afd != null) for (int q2 = 0; q2 < afd.length(); q2++) {
                        JSONObject f2 = afd.optJSONObject(q2);
                        if (f2 == null) continue;
                        if (!f2.optString("url", "").isEmpty()) nUrl++;
                        if (!f2.optString("signatureCipher", "").isEmpty()) nCip++;
                    }
                    spDiag("ytFmt " + clients[i][0] + " total=" + (afd == null ? -1 : afd.length())
                            + " url=" + nUrl + " cipher=" + nCip);
                } catch (Throwable ignored) {}
                // 6.5.86：VISIONOS 成功 = 不用 pot 也能整首下
                if ("VISIONOS".equals(clients[i][0])) sLastYtPotUsed = true;
                String url = ytPickAudio(sd == null ? null : sd.optJSONArray("adaptiveFormats"));
                if (!url.isEmpty() && !potTok.isEmpty()) {
                    // 6.5.76：照 yt-dlp 的做法，把 poToken 作为 pot= 查询参数附到 googlevideo URL 上，
                    // 否则服务器仍按“无 PO token”处理（>1MB 一律 403）。
                    try {
                        url = url + "&pot=" + java.net.URLEncoder.encode(potTok, "UTF-8");
                    } catch (Throwable ignored) {}
                }
                if (url.isEmpty()) {
                    cliLog.append(clients[i][0]).append(":noaudio | ");
                    reason = (reason.isEmpty() ? "" : reason + " | ") + clients[i][0] + ": 没有音频流";
                    continue;
                }
                sLastYtClient = clients[i][0];
                sLastYtUa = clients[i][3];
                // 6.5.86：VISIONOS 客户端不用 PO token 也能整首下，Range 走全量
                if ("VISIONOS".equals(clients[i][0])) sLastYtPotUsed = true;
                spDiag("ytCli " + cliLog + "-> " + clients[i][0]
                        + " potStreamLen=" + potTok.length() + " potPlayerLen=" + potPlayer.length()
                        + " potVdLen=" + (sYtPotVd == null ? 0 : sYtPotVd.length()));
                // 6.5.66：不能再先探测（会耗掉 1MB 配额，紧接着的下载就 403），直接返回 URL
                return url;
            } catch (Throwable t) {
                cliLog.append(clients[i][0]).append(":EX(").append(t.getMessage()).append(") | ");
                reason = (reason.isEmpty() ? "" : reason + " | ") + clients[i][0] + ": " + t.getMessage();
            }
        }
        spDiag("ytCli " + cliLog);
        throw new Exception("YouTube Music 无法播放: " + reason);
    }

    /** 6.5.25：Spotify 登录诊断，写到 <modRoot>/sp_login.log（dataDir 在 proot 里读不到）。 */
    private static void testYtPlayback(final String url) {
        try {
            sMain.post(new Runnable() {
                @Override public void run() {
                    try {
                        final MediaPlayer mp = new MediaPlayer();
                        mp.setAudioStreamType(AudioManager.STREAM_MUSIC);
                        java.util.HashMap<String, String> h = new java.util.HashMap<>();
                        h.put("User-Agent", "com.google.android.youtube/20.10.38 (Linux; U; Android 11) gzip");
                        mp.setDataSource(sActivity, android.net.Uri.parse(url), h);
                        mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                            @Override public void onPrepared(MediaPlayer p) {
                                spDiag("ytMP prepared dur=" + p.getDuration());
                                try { p.release(); } catch (Throwable ignored) {}
                            }
                        });
                        mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                            @Override public boolean onError(MediaPlayer p, int what, int extra) {
                                spDiag("ytMP error what=" + what + " extra=" + extra);
                                try { p.release(); } catch (Throwable ignored) {}
                                return true;
                            }
                        });
                        mp.prepareAsync();
                    } catch (Throwable t) { spDiag("ytMP EX " + t); }
                }
            });
        } catch (Throwable ignored) {}
    }

    private static void testYtPlaybackLocal(final String path) {
        try {
            sMain.post(new Runnable() {
                @Override public void run() {
                    try {
                        final MediaPlayer mp = new MediaPlayer();
                        mp.setAudioStreamType(AudioManager.STREAM_MUSIC);
                        mp.setDataSource(path);
                        mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                            @Override public void onPrepared(MediaPlayer p) {
                                spDiag("ytMPfile prepared dur=" + p.getDuration());
                                try { p.release(); } catch (Throwable ignored) {}
                            }
                        });
                        mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                            @Override public boolean onError(MediaPlayer p, int what, int extra) {
                                spDiag("ytMPfile error what=" + what + " extra=" + extra);
                                try { p.release(); } catch (Throwable ignored) {}
                                return true;
                            }
                        });
                        mp.prepareAsync();
                    } catch (Throwable t) { spDiag("ytMPfile EX " + t); }
                }
            });
        } catch (Throwable ignored) {}
    }

    private static void testYtPlaybackNoHdr(final String url) {
        try {
            sMain.post(new Runnable() {
                @Override public void run() {
                    try {
                        final MediaPlayer mp = new MediaPlayer();
                        mp.setAudioStreamType(AudioManager.STREAM_MUSIC);
                        mp.setDataSource(sActivity, android.net.Uri.parse(url));
                        mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                            @Override public void onPrepared(MediaPlayer p) {
                                spDiag("ytMPnohdr prepared dur=" + p.getDuration());
                                try { p.release(); } catch (Throwable ignored) {}
                            }
                        });
                        mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                            @Override public boolean onError(MediaPlayer p, int what, int extra) {
                                spDiag("ytMPnohdr error what=" + what + " extra=" + extra);
                                try { p.release(); } catch (Throwable ignored) {}
                                return true;
                            }
                        });
                        mp.prepareAsync();
                    } catch (Throwable t) { spDiag("ytMPnohdr EX " + t); }
                }
            });
        } catch (Throwable ignored) {}
    }

    private static void selfTest() {
        spDiag("SELFTEST 6.7.48 start");
        try { spDiag("activity=" + (sActivity == null ? "null" : sActivity.getClass().getName())); }
        catch (Throwable ignored) {}
        try {
            spToken();
            spDiag("spToken anon=" + sSpTokenAnon + " hasSpDc=" + sSPCookie.contains("sp_dc=")
                    + " cookieLen=" + sSPCookie.length() + " ytCookieLen=" + sYTCookie.length());
        } catch (Throwable t) { spDiag("spToken FAIL " + t); }
        try { Page sps = spSearch("\u5468\u6770\u4f26"); spDiag("spSearch n=" + sps.t.size()); }
        catch (Throwable t) { spDiag("spSearch FAIL " + t); }
        try {
            Page sp0 = recPageFor(5, 0); spDiag("spRec0 n=" + sp0.t.size());
            if (!sp0.t.isEmpty()) {
                String su = spStreamViaYouTube(sp0.p.get(0), sp0.t.get(0), sp0.a.get(0));
                spDiag("spPlayViaYT OK len=" + su.length());
            }
        } catch (Throwable t) { spDiag("spRec0/play FAIL " + t); }
        try { Page sp2 = recPageFor(5, 2); spDiag("spRec2 n=" + sp2.t.size()); }
        catch (Throwable t) { spDiag("spRec2 FAIL " + t); }
        // 6.7.8：收藏位置（Spotify）自检：选一个歌单当收藏位置，看 refreshFavSet 有没有把歌单曲目并进 sFavIds
        try {
            final String oldTgt = favTarget(5);
            spDiag("SELFTEST favpos old=" + oldTgt);
            final String[][] pls = spPlaylists();
            String pid = "";
            for (int i = 0; i < pls.length; i++) {
                if (pls[i] != null && pls[i].length > 1 && pls[i][1] != null && !pls[i][1].isEmpty()
                        && !"collection".equals(pls[i][1])) { pid = pls[i][1]; break; }
            }
            spDiag("SELFTEST favpos pick=" + pid + " pls=" + pls.length);
            if (!pid.isEmpty()) {
                sFavTarget[5] = pid;
                sFavSetAt.remove(5);
                sSpPlCache.clear(); sSpPlCacheAt.clear();
                refreshFavSetAsync(5);
                final Page pt = spPlaylistTracks(pid, 50);
                final String tid0 = pt.t.isEmpty() ? "" : pt.p.get(0);
                boolean hit = false;
                for (int w = 0; w < 40 && !hit; w++) {
                    try { Thread.sleep(2000L); } catch (Throwable ignored) {}
                    hit = tid0 != null && !tid0.isEmpty() && sFavIds.contains("5:" + tid0);
                }
                final java.util.HashSet<String> fs = sFavSet.get(5);
                spDiag("SELFTEST favpos done pl=" + pid + " tracks=" + pt.t.size()
                        + " first=" + tid0 + " inFavIds=" + hit
                        + " favSet=" + (fs == null ? -1 : fs.size()));
            }
            sFavTarget[5] = oldTgt;
        } catch (Throwable t) { spDiag("SELFTEST favpos FAIL " + t); }
        // 6.7.9：把 spPlaylists() 每个歌单都拉一遍，看哪个打不开（用户实报「别人的歌单打开是空的」）
        try {
            final String[][] pls2 = spPlaylists();
            for (int i = 0; i < pls2.length; i++) {
                final String pid2 = pls2[i][1];
                String r;
                try {
                    final Page pp2 = spPlaylistTracks(pid2, 100);
                    r = "n=" + pp2.t.size();
                    if (!pp2.t.isEmpty()) r += " first=" + pp2.p.get(0);
                } catch (Throwable t) { r = "ERR " + t; }
                spDiag("SELFTEST pl[" + i + "] " + pls2[i][0] + " id=" + pid2 + " " + r);
            }
        } catch (Throwable t) { spDiag("SELFTEST plList FAIL " + t); }
        try { Page y0 = recPageFor(6, 0); spDiag("ytRec0 n=" + y0.t.size()); }
        catch (Throwable t) { spDiag("ytRec0 FAIL " + t); }
        try {
            Page q = ytSearch("\u5468\u6770\u4f26");
            spDiag("ytSearch n=" + q.t.size());
            if (!q.t.isEmpty()) {
                String vid = q.p.get(0);
                try { String ly = ytLyric(vid); spDiag("ytLyric len=" + ly.length()); }
                catch (Throwable t) { spDiag("ytLyric FAIL " + t); }
                try { spDiag("ytPotBase64 len=" + sYtPotCache.size()); } catch (Throwable ignored) {}
                String u = ytStream(vid);
                spDiag("ytStream OK len=" + u.length() + " pickClen=" + sLastYtClen
                        + " potCached=" + sYtPotCache.containsKey(vid) + " cli=" + sLastYtClient);
                try { Thread.sleep(600); } catch (Throwable ignored) {}
                try {
                    long t0 = System.currentTimeMillis();
                    byte[] dd = ytHttpBytes(u);
                    File tf = new File(sDataDir, "selftest_yt.m4a");
                    FileOutputStream fo = new FileOutputStream(tf);
                    fo.write(dd);
                    fo.close();
                    spDiag("ytDL OK bytes=" + dd.length + " ms=" + (System.currentTimeMillis() - t0));
                    testYtPlaybackLocal(tf.getAbsolutePath());
                } catch (Throwable dt) { spDiag("ytDL FAIL " + dt); }
                try {
                    String pt = sYtPotCache.get(vid);
                    spDiag("ytPotDbg len=" + (pt == null ? -1 : pt.length())
                            + " urlPot=" + (u.indexOf("pot=") >= 0));
                    String u2 = ytStream(vid);
                    spDiag("ytPotProbe 2M=" + ytCodeRange(u2, "bytes=1048576-1049599")
                            + " 0=" + ytCodeRange(u2, "bytes=0-1023"));
                } catch (Throwable t) { spDiag("ytPotProbe FAIL " + t); }
                try { Page lp = ytPlaylistTracks("VLLM"); spDiag("ytLiked n=" + lp.t.size()); }
                catch (Throwable t) { spDiag("ytLiked FAIL " + t); }
                try {
                    // 6.5.64：带登录 Cookie+SAPISIDHASH 用 WEB_REMIX 客户端要流（看能否绕开 1MB 限制）
                    JSONObject pb = new JSONObject(); pb.put("videoId", vid);
                    JSONObject pj = ytCall("player", pb);
                    JSONObject pps = pj.optJSONObject("playabilityStatus");
                    String pst = pps == null ? "" : pps.optString("status", "");
                    JSONObject psd = pj.optJSONObject("streamingData");
                    JSONArray paf = psd == null ? null : psd.optJSONArray("adaptiveFormats");
                    String pu = ytPickAudio(paf);
                    spDiag("ytWebPlayer status=" + pst + " reason=" + (pps == null ? "" : pps.optString("reason", ""))
                            + " hasUrl=" + (!pu.isEmpty()));
                    if (!pu.isEmpty()) spDiag("ytWebPlayer 1.2MB probe=" + ytProbeUrlRange(pu, "bytes=0-1200000"));
                } catch (Throwable t) { spDiag("ytWebPlayer FAIL " + t); }
            }
        } catch (Throwable t) { spDiag("ytSearch FAIL " + t); }
        try {
            // 6.5.60：只记 cookie 名（不记值）+ 账号接口确认登录态
            StringBuilder nm = new StringBuilder();
            if (sYTCookie != null) for (String part : sYTCookie.split(";")) {
                int k = part.indexOf('=');
                if (k > 0) nm.append(part.substring(0, k).trim()).append(",");
            }
            spDiag("ytCookieNames=" + nm);
            JSONObject acc = ytCall("account/account_menu", new JSONObject());
            String asc = acc.toString();
            spDiag("ytAcct len=" + asc.length()
                    + " hasAccountName=" + (asc.indexOf("accountName") >= 0)
                    + " hasSignIn=" + (asc.indexOf("Sign in") >= 0 || asc.indexOf("sign in") >= 0));
        } catch (Throwable t) { spDiag("ytCookieCheck FAIL " + t); }
        try { String[][] pls = ytPlaylists(); spDiag("ytPlaylists n=" + pls.length); }
        catch (Throwable t) { spDiag("ytPlaylists FAIL " + t); }
        spDiag("SELFTEST end");
    }

    private static void testYtPlayback2(final String vid) {
        try {
            final String u = ytStream(vid);
            sMain.post(new Runnable() {
                @Override public void run() {
                    try {
                        final MediaPlayer mp = new MediaPlayer();
                        mp.setAudioStreamType(AudioManager.STREAM_MUSIC);
                        java.util.HashMap<String, String> h = new java.util.HashMap<>();
                        h.put("User-Agent", "com.google.android.youtube/20.10.38 (Linux; U; Android 11) gzip");
                        mp.setDataSource(sActivity, android.net.Uri.parse(u), h);
                        mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                            @Override public void onPrepared(MediaPlayer p) {
                                spDiag("ytMP2 prepared dur=" + p.getDuration());
                                try { p.release(); } catch (Throwable ignored) {}
                            }
                        });
                        mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                            @Override public boolean onError(MediaPlayer p, int what, int extra) {
                                spDiag("ytMP2 error what=" + what + " extra=" + extra);
                                try { p.release(); } catch (Throwable ignored) {}
                                return true;
                            }
                        });
                        mp.prepareAsync();
                    } catch (Throwable t) { spDiag("ytMP2 EX " + t); }
                }
            });
        } catch (Throwable t) { spDiag("ytMP2 ytStream FAIL " + t); }
    }

    private static void spDiag(String msg) {
        try {
            if (sModRoot == null || sModRoot.isEmpty()) return;
            final File f = new File(sModRoot, "sp_login.log");
            final StringBuilder sb = new StringBuilder();
            sb.append(msg).append((char) 10);
            final FileOutputStream fo = new FileOutputStream(f, true);
            fo.write(sb.toString().getBytes("UTF-8"));
            fo.close();
        } catch (Throwable ignored) {}
    }

    /** 6.5.30：把 WebView 的 User-Agent Client Hints（Sec-CH-UA 请求头）改成桌面 Windows Chrome。
     *  6.5.29 实测：JS 伪装生效后 Google 仍然拒——“sec-ch-ua: ... Android WebView” 请求头没变。
     *  androidx.webkit 1.12.1 的 WebSettingsCompat.setUserAgentMetadata 是唯一能改它的公开途径。 */
    private static void applyDesktopClientHints(WebSettings st) {
        try {
            final boolean sup = androidx.webkit.WebViewFeature.isFeatureSupported(
                    androidx.webkit.WebViewFeature.USER_AGENT_METADATA);
            spDiag("UAMETA supported=" + sup);
            if (!sup) return;
            final String ver = chromeVer();
            final String major = chromeMajor();
            final java.util.ArrayList<androidx.webkit.UserAgentMetadata.BrandVersion> brands =
                    new java.util.ArrayList<androidx.webkit.UserAgentMetadata.BrandVersion>();
            brands.add(new androidx.webkit.UserAgentMetadata.BrandVersion.Builder()
                    .setBrand("Google Chrome").setMajorVersion(major)
                    .setFullVersion(ver).build());
            brands.add(new androidx.webkit.UserAgentMetadata.BrandVersion.Builder()
                    .setBrand("Chromium").setMajorVersion(major)
                    .setFullVersion(ver).build());
            brands.add(new androidx.webkit.UserAgentMetadata.BrandVersion.Builder()
                    .setBrand("Not(A:Brand").setMajorVersion("24")
                    .setFullVersion("24.0.0.0").build());
            final androidx.webkit.UserAgentMetadata md =
                    new androidx.webkit.UserAgentMetadata.Builder()
                            .setBrandVersionList(brands)
                            .setFullVersion(ver)
                            .setPlatform("Windows")
                            .setPlatformVersion("10.0.0")
                            .setArchitecture("x86")
                            .setModel("")
                            .setMobile(false)
                            .setBitness(64)
                            .setWow64(false)
                            .build();
            androidx.webkit.WebSettingsCompat.setUserAgentMetadata(st, md);
            spDiag("UAMETA ok Chrome/" + ver + " Windows");
        } catch (Throwable t) {
            spDiag("UAMETA fail " + t);
        }
    }

    /**
     * 6.5.33：Google 登录的文档请求自己重发一遍——
     *   · 去掉所有 sec-ch-* 高熵头（6.5.32 实测请求头里还带 sec-ch-ua-form-factors="Mobile"，
     *     androidx 的 UserAgentMetadata 没有 formFactors 字段，改不了）；
     *   · 只带三个低熵头（brands / mobile=?0 / platform="Windows"，和上一步设的一致）；
     *   · 响应里把 Accept-CH / Accept-CH-Lifetime 剥掉，之后同源请求就不会再要高熵头；
     *   · Set-Cookie 逐条写进 CookieManager（WebView 对拦截响应的 Set-Cookie 不一定采纳）。
     * 只处理 GET + Accept: text/html 的文档请求，其余返回 null 交回 WebView 自己走。
     */
    private static android.webkit.WebResourceResponse spRewriteRequest(
            android.webkit.WebResourceRequest req) {
        try {
            final String url = req.getUrl() == null ? "" : req.getUrl().toString();
            if (url.isEmpty()) return null;
            if (!(url.contains("accounts.google.com") || url.contains("accounts.spotify.com"))) return null;
            if (!"GET".equals(req.getMethod())) return null;
            final Map<String, String> h = req.getRequestHeaders();
            final String accept = h == null || h.get("Accept") == null ? "" : h.get("Accept");
            if (!accept.contains("text/html")) return null;

            final HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            c.setRequestMethod("GET");
            if (h != null) {
                for (Map.Entry<String, String> e : h.entrySet()) {
                    final String k = e.getKey();
                    if (k == null) continue;
                    final String kl = k.toLowerCase();
                    if (kl.startsWith("sec-ch-") || kl.equals("host") || kl.equals("accept-encoding")
                            || kl.equals("content-length") || kl.equals("connection")
                            || kl.equals("transfer-encoding") || kl.equals("cookie")) continue;
                    try { c.setRequestProperty(k, e.getValue()); } catch (Throwable ignored) {}
                }
            }
            final String major = chromeMajor();
            c.setRequestProperty("Accept-Encoding", "identity");
            c.setRequestProperty("Sec-CH-UA", "\"Google Chrome\";v=\"" + major + "\", \"Chromium\";v=\"" + major + "\", \"Not(A:Brand\";v=\"24\"");
            c.setRequestProperty("Sec-CH-UA-Mobile", "?0");
            c.setRequestProperty("Sec-CH-UA-Platform", "\"Windows\"");
            c.setRequestProperty("User-Agent", desktopUA());
            final String ck = android.webkit.CookieManager.getInstance().getCookie(url);
            if (ck != null && !ck.isEmpty()) c.setRequestProperty("Cookie", ck);

            final int code = c.getResponseCode();
            if (code < 200 || code >= 300) {
                spDiag("REWRITE skip " + code + " " + url);
                return null;
            }
            final Map<String, String> rh = new HashMap<>();
            for (Map.Entry<String, java.util.List<String>> e : c.getHeaderFields().entrySet()) {
                final String k = e.getKey();
                if (k == null) continue;
                final String kl = k.toLowerCase();
                if (kl.equals("set-cookie")) {
                    for (String v : e.getValue()) {
                        try { android.webkit.CookieManager.getInstance().setCookie(url, v); } catch (Throwable ig2) {}
                    }
                    continue;
                }
                if (kl.equals("accept-ch") || kl.equals("accept-ch-lifetime") || kl.equals("content-encoding")
                        || kl.equals("content-length") || kl.equals("transfer-encoding")) continue;
                final StringBuilder v = new StringBuilder();
                for (String x : e.getValue()) { if (v.length() > 0) v.append("; "); v.append(x); }
                rh.put(k, v.toString());
            }
            String ct = c.getContentType();
            if (ct == null) ct = "text/html";
            String mime = ct, charset = "UTF-8";
            final int sc = ct.indexOf(';');
            if (sc > 0) {
                mime = ct.substring(0, sc).trim();
                final String rest = ct.substring(sc + 1).trim();
                final int ci = rest.toLowerCase().indexOf("charset=");
                if (ci >= 0) charset = rest.substring(ci + 8).trim();
            }
            final InputStream in = c.getInputStream();
            spDiag("REWRITE " + code + " " + url);
            return new android.webkit.WebResourceResponse(mime, charset, code,
                    c.getResponseMessage() == null ? "OK" : c.getResponseMessage(), rh, in);
        } catch (Throwable t) {
            spDiag("REWRITE fail " + t);
            return null;
        }
    }

    /** 6.5.24：Spotify 走 Google 登录时注入的桌面伪装脚本（UA / client hints / 屏幕 / WebGL 等）。 */
    private static final String SPOOF_JS = ""
            + "(function(){"
            + "var UA='__UA__';var V='__VER__';var M='__MAJOR__';"
            + "function G(o,k,v){try{Object.defineProperty(o,k,{get:function(){return v;},configurable:true});}catch(e){}}"
            + "G(navigator,'webdriver',false);"
            + "G(navigator,'userAgent',UA);"
            + "G(navigator,'appVersion',UA.replace('Mozilla/',''));"
            + "G(navigator,'platform','Win32');"
            + "G(navigator,'vendor','Google Inc.');"
            + "G(navigator,'maxTouchPoints',0);"
            + "G(navigator,'hardwareConcurrency',8);"
            + "G(navigator,'deviceMemory',8);"
            + "G(navigator,'language','zh-CN');"
            + "try{Object.defineProperty(navigator,'languages',{get:function(){return ['zh-CN','zh','en-US','en'];},configurable:true});}catch(e){}"
            + "var BR=[{brand:'Google Chrome',version:M},{brand:'Chromium',version:M},{brand:'Not(A:Brand',version:'24'}];"
            + "try{Object.defineProperty(navigator,'userAgentData',{configurable:true,get:function(){return {brands:BR,mobile:false,platform:'Windows',getHighEntropyValues:function(h){return Promise.resolve({brands:BR,mobile:false,platform:'Windows',platformVersion:'10.0.0',architecture:'x86',bitness:'64',model:'',uaFullVersion:V,fullVersionList:BR,wow64:false});}};}});}catch(e){}"
            + "try{Object.defineProperty(navigator,'plugins',{configurable:true,get:function(){return {length:5,0:{name:'PDF Viewer'},1:{name:'Chrome PDF Viewer'},2:{name:'Chromium PDF Viewer'},3:{name:'Microsoft Edge PDF Viewer'},4:{name:'WebKit built-in PDF'}};}});}catch(e){}"
            + "try{Object.defineProperty(navigator,'mimeTypes',{configurable:true,get:function(){return {length:4};}});}catch(e){}"
            + "try{if(!window.chrome)window.chrome={};window.chrome.runtime=window.chrome.runtime||{};window.chrome.loadTimes=window.chrome.loadTimes||function(){return {};};window.chrome.csi=window.chrome.csi||function(){return {};};}catch(e){}"
            + "try{Object.defineProperty(window,'devicePixelRatio',{get:function(){return 1;},configurable:true});}catch(e){}"
            + "G(screen,'width',1920);G(screen,'height',1080);G(screen,'availWidth',1920);G(screen,'availHeight',1040);"
            + "G(screen,'colorDepth',24);G(screen,'pixelDepth',24);"
            + "G(window,'outerWidth',1920);G(window,'outerHeight',1040);G(window,'innerWidth',1920);G(window,'innerHeight',940);"
            + "try{delete window.ontouchstart;}catch(e){}"
            + "try{var gp=WebGLRenderingContext.prototype.getParameter;WebGLRenderingContext.prototype.getParameter=function(p){if(p===37445)return 'Google Inc. (NVIDIA)';if(p===37446)return 'ANGLE (NVIDIA, NVIDIA GeForce GTX 1060 Direct3D11 vs_5_0 ps_5_0, D3D11)';return gp.apply(this,arguments);};}catch(e){}"
            + "try{G(navigator,'connection',undefined);}catch(e){}"
            + "try{var mmf=window.matchMedia;window.matchMedia=function(q){var r=mmf.call(window,q);try{if(q&&(q.indexOf('coarse')>=0||q.indexOf('hover: none')>=0||q.indexOf('hover:none')>=0)){Object.defineProperty(r,'matches',{get:function(){return false;},configurable:true});}}catch(e){}return r;};}catch(e){}"
            + "try{if(screen.orientation){Object.defineProperty(screen.orientation,'type',{get:function(){return 'landscape-primary';},configurable:true});Object.defineProperty(screen.orientation,'angle',{get:function(){return 0;},configurable:true});}}catch(e){}"
            + "try{delete window.ontouchmove;delete window.ontouchend;}catch(e){}"
            + "})();";

    private static String ua() {
        return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36";
    }
    /** 6.5.24：从 WebView 默认 UA 里取内核 Chrome 版本，构造自洽的桌面 Windows UA。 */
    private static String chromeVer() {
        String ver = "158.0.0.0";
        try {
            final String def = WebSettings.getDefaultUserAgent(sActivity);
            final int k = def == null ? -1 : def.indexOf("Chrome/");
            if (k >= 0) {
                String v = def.substring(k + 7);
                final int sp = v.indexOf(' ');
                if (sp > 0) v = v.substring(0, sp);
                if (!v.isEmpty()) ver = v;
            }
        } catch (Throwable ignored) {}
        return ver;
    }
    private static String chromeMajor() {
        final String v = chromeVer();
        final int i = v.indexOf('.');
        return i > 0 ? v.substring(0, i) : v;
    }
    private static String desktopUA() {
        return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/"
                + chromeVer() + " Safari/537.36";
    }
    /** 6.5.24：Spotify(Google 登录) 用——把页面里所有环境标识改成桌面 Chrome。 */
    private static void spoofDesktop(WebView web) {
        try {
            final String js = SPOOF_JS.replace("__UA__", desktopUA())
                    .replace("__VER__", chromeVer())
                    .replace("__MAJOR__", chromeMajor());
            web.evaluateJavascript(js, null);
        } catch (Throwable ignored) {}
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
    private static String read(InputStream in) throws Exception { return MusicHttp.read(in); }
    private static String val(JSONObject o, String k) {
        String v = o.optString(k);
        return v == null || "null".equals(v) ? "" : v;
    }
    // 6.5.93：HTTP 层已拆到 MusicHttp（账号与网络模块分离），这里只做转发。
    private static String[] hdrSplit(String headers) { return MusicHttp.hdrSplit(headers); }
    private static String hdrClean(String v) { return MusicHttp.hdrClean(v); }
    private static boolean httpRetriable(String m) { return MusicHttp.httpRetriable(m); }
    private static String http(String method, String url, String headers, String body) throws Exception {
        return MusicHttp.http(method, url, headers, body);
    }
    private static String httpOnce(String method, String url, String headers, String body) throws Exception {
        return MusicHttp.httpOnce(method, url, headers, body);
    }

    private static String httpSetCookie(String url, String headers) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(12000);
        c.setReadTimeout(15000);
        c.setInstanceFollowRedirects(false);
        if (headers != null) {
            // 6.5.53: normalize both literal backslash-n and real newline separators
            String norm = headers.replace("\r\n", "\n").replace("\r", "\n").replace("\\n", "\n");
            for (String line : norm.split("\n")) {
                if (line == null) continue;
                line = line.trim();
                if (line.isEmpty()) continue;
                int k = line.indexOf(':');
                if (k > 0) {
                    String hv = line.substring(k + 1).trim().replace("\n", " ").replace("\r", " ");
                    try { c.setRequestProperty(line.substring(0, k).trim(), hv); } catch (Throwable ignored) {}
                }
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
            String cov = kgCoverOf(s);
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
            String cov = kgCoverOf(s);
            rememberCover(sSource, hash, cov);
        }
        return p;
    }
    private static String kgSalt(int src) {
        return src == 0 ? "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
                : "OIlwieks28dk2k092lksi2UIkp";
    }

    /** 6.7.39：酷狗各接口封面字段名不统一，按已知优先级统一提取。 */
    private static String kgCoverOf(JSONObject s) {
        if (s == null) return "";
        String cov = val(s, "sizable_cover");
        if (cov.isEmpty()) cov = val(s, "cover");
        if (cov.isEmpty()) cov = val(s, "Image");
        if (cov.isEmpty()) cov = val(s, "imgurl");
        if (cov.isEmpty()) cov = val(s, "album_sizable_cover");
        JSONObject tp = s.optJSONObject("trans_param");
        if (cov.isEmpty() && tp != null) cov = val(tp, "union_cover");
        if (cov.isEmpty()) cov = val(s, "union_cover");
        return cov;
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
        String cov = kgCoverOf(s);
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

    /** 6.7.1：各源的「歌单页签」缓存（名字 / id），横栏上每个歌单一个页签。 */
    private static final String[][] sRecPlName = new String[7][];
    private static final String[][] sRecPlId = new String[7][];

    private static void ensureRecPlTabsAsync(final int src) {
        if (src < 0 || src > 6 || src == 3) return;
        if (sRecPlName[src] != null) return;
        sRecPlName[src] = new String[0];
        sRecPlId[src] = new String[0];
        new Thread(new Runnable() { @Override public void run() {
            String[][] pls = null;
            try {
                // 6.7.4：优先抓各家的「推荐歌单」，抓不到再退回「我的歌单」
                if (src == 5) pls = spRecPlaylists();
                else if (src == 6) pls = ytRecPlaylists();
                else if (src == 2) {
                    pls = neRecPlaylists();
                    if (pls == null || pls.length == 0) pls = nePlaylists();
                } else if (src == 0 || src == 1) {
                    pls = kgRecPlaylists();
                    if (pls == null || pls.length == 0) pls = kgPlaylists();
                } else if (src == 4) {
                    pls = qqRecPlaylists();
                    if (pls == null || pls.length == 0) pls = qqPlaylists();
                }
            } catch (Throwable t) { favLog("recPlTabs ERR src=" + src + " " + t); }
            final java.util.ArrayList<String> nm = new java.util.ArrayList<>();
            final java.util.ArrayList<String> id = new java.util.ArrayList<>();
            final java.util.ArrayList<String> desc = new java.util.ArrayList<>();
            if (pls != null) for (int i = 0; i < pls.length && nm.size() < 20; i++) {
                if (pls[i] == null || pls[i].length < 2 || pls[i][1] == null || pls[i][1].isEmpty()) continue;
                String n0 = pls[i][0] == null ? "" : pls[i][0].trim();
                if (n0.isEmpty()) n0 = "歌单";
                nm.add(n0); id.add(pls[i][1]);
                desc.add(pls[i].length > 2 && pls[i][2] != null ? pls[i][2] : "");
            }
            sRecPlName[src] = nm.toArray(new String[0]);
            sRecPlId[src] = id.toArray(new String[0]);
            sRecPlDesc[src] = desc.toArray(new String[0]);
            favLog("recPlTabs src=" + src + " n=" + nm.size());
            sMain.post(new Runnable() { @Override public void run() {
                if (sSource == src) {
                    final String[] tabs = recTabsForSource(src);
                    int cur = sRecTabBySrc[src];
                    if (cur < 0 || cur >= tabs.length) cur = defaultRecTab(src);
                    UiShell.setRecTabs(tabs, cur);
                }
            }});
        }}).start();
    }

    private static String[] recTabsForSource(int src) {
        if (src == 3) return new String[]{"本地"};
        // 6.7.17：所有源 = 固定档 + 最多一个「更多」提上来的歌单（在最前）
        if (src >= 0 && src <= 6) return recTabsAll(src);
        // 0 概念 / 1 酷狗 / 2 网易云 / 4 QQ 都接入了每日推荐、猜你喜欢、热歌榜。
        // 6.7.1：后面再接上该源自己的歌单（每个歌单一个页签，横栏可横向滑动）
        final java.util.ArrayList<String> out = new java.util.ArrayList<>();
        out.add("每日推荐"); out.add("猜你喜欢"); out.add("热歌榜");
        final String[] pl = (src >= 0 && src <= 6) ? sRecPlName[src] : null;
        if (pl != null) for (String n : pl) out.add(n == null ? "歌单" : n);
        return out.toArray(new String[0]);
    }

    /** 6.7.11：酷狗概念版「私人 FM」4 档（0 红心 / 1 探索 / 2 小众 / 3 电台）。
     *  接口来自开源项目 zzyoxml/md3Music 的 Rust 端 fm.rs：
     *  POST persnfm.service.kugou.com/v2/personal_recommend（x-router 同域）。 */
    private static Page kgConceptFm(int station) throws Exception {
        final String[] modes = {"normal", "normal", "small", "radio"};
        final int[] pools = {0, 2, 1, 0};
        final int i = Math.max(0, Math.min(3, station));
        final long ct = System.currentTimeMillis();
        final JSONObject body = new JSONObject();
        body.put("appid", 3116);
        body.put("clienttime", ct);
        body.put("mid", sKGMid.isEmpty() ? "-" : sKGMid);   // 6.7.26：kgGuess/md3 的 body 都有 mid，缺了 gateway 500
        body.put("recommend_source_locked", 0);   // 6.7.27：md3/kgGuess body 都有
        body.put("action", "play");
        body.put("song_pool_id", pools[i]);
        body.put("callerid", 0);
        body.put("m_type", 1);
        body.put("platform", "ios");   // 和 kgGuess 一致（md3 fm.rs 默认 ios）
        body.put("area_code", 1);
        body.put("remain_songcnt", 0);
        body.put("clientver", 11440);
        body.put("is_overplay", 0);
        body.put("mode", modes[i]);
        body.put("fakem", "ca981cfc583a4c37f28d2d49000013c16a0a");
        body.put("key", md5Hex("3116LnT6xpN3khm36zse0QzvmgTZ3waWdRSA11440" + ct));
        final String uid = kgUidFor(0);
        final String tok = kgTokenFor(0);
        if (!uid.isEmpty()) { body.put("userid", uid); body.put("kguid", uid); }
        if (!tok.isEmpty()) body.put("token", tok);
        // 6.7.20：改回和 kgGuess 同一条路——kgRequest 会带齐 query(utf/dfid/mid/appid/clientver/
        // clienttime/token/userid) + signature，之前只发裸 body 上游不给数据
        final TreeMap<String, String> qp = kgParams(3116, 11440);   // md3 request.rs 默认就是 11440
        // 6.7.23：kgRequest 拼 header 时用 p.get("token")；不加这两项会拼出 token=null → gateway 500
        final String tk0 = kgTokenFor(0);
        if (!tk0.isEmpty()) { qp.put("token", tk0); qp.put("userid", kgUidFor(0)); }
        String raw;
        try {
            raw = kgRequest(0, "POST", "/v2/personal_recommend", qp,
                    body.toString(), "persnfm.service.kugou.com").toString();
        } catch (Throwable t) {
            favLog("kgFm EX " + t);   // 6.7.22：异常也落日志（之前被外层吃掉）
            throw new Exception("kgFm " + t);
        }
        favLog("kgFm raw " + (raw.length() > 200 ? raw.substring(0, 200) : raw));   // 6.7.17 诊断
        final JSONObject j = new JSONObject(raw);
        JSONObject data = j.optJSONObject("data");
        JSONArray list = null;
        if (data != null) {
            final String[] keys = {"song_list", "songs", "list", "info"};
            for (int k = 0; k < keys.length; k++) {
                final JSONArray a = data.optJSONArray(keys[k]);
                if (a != null && a.length() > 0) { list = a; break; }
            }
        }
        if (list == null) list = j.optJSONArray("songs");
        final Page p = new Page();
        if (list == null) return p;
        for (int q = 0; q < list.length(); q++) {
            final JSONObject o = list.optJSONObject(q);
            if (o == null) continue;
            String hash = val(o, "hash").toLowerCase();
            if (hash.isEmpty()) hash = val(o, "filehash");
            if (hash.isEmpty()) continue;
            String title = val(o, "name");
            if (title.isEmpty()) title = val(o, "songname");
            if (title.isEmpty()) title = val(o, "filename");
            String album = val(o, "album_name");
            JSONObject alb = o.optJSONObject("albuminfo");
            if (album.isEmpty() && alb != null) album = val(alb, "name");
            p.t.add(title); p.a.add(artistOf(o)); p.b.add(album); p.p.add(hash);
            rememberStatus(0, hash, kgStatus(o));
            rememberCover(0, hash, kgCoverOf(o));
        }
        return p;
    }

    // 6.7.13：概念版顶部页签（「更多」里选中的项会被提到最前）
    private static final java.util.ArrayList<String> sKgcTabKind = new java.util.ArrayList<>();
    private static final java.util.ArrayList<String> sKgcTabName = new java.util.ArrayList<>();
    private static final String[][] sRecPlDesc = new String[7][];

    /** 6.7.17：每个源最多一个从「更多」提上来的歌单（选新的顶掉旧的）。 */
    private static final java.util.HashMap<Integer, String> sRecPin = new java.util.HashMap<>();

    private static String[] recTabsAll(int src) {
        final java.util.ArrayList<String> nm = new java.util.ArrayList<>();
        final String pin = sRecPin.get(src);
        if (pin != null && !pin.isEmpty()) {
            String name = "歌单";
            final String[] pn = sRecPlName[src];
            final String[] pi = sRecPlId[src];
            if (pn != null && pi != null) {
                for (int k = 0; k < pi.length && k < pn.length; k++) {
                    if (pin.equals(pi[k])) { name = pn[k] == null ? "歌单" : pn[k]; break; }
                }
            }
            nm.add(name);
        }
        if (src == 0) { nm.add("红心"); nm.add("探索"); nm.add("小众"); nm.add("电台"); }
        else { nm.add("每日推荐"); nm.add("猜你喜欢"); nm.add("热歌榜"); }
        return nm.toArray(new String[0]);
    }

    private static boolean sRecMore = false;
    private static java.util.ArrayList<String> sRecSaveDT, sRecSaveDA, sRecSaveDB, sRecSaveDP;

    /** 6.7.11：酷狗概念版推荐页的「展开」列表（4 个 FM 档 + 全部推荐歌单）。
     *  只改显示列表 DT..DP，不动播放队列 T；行内收藏/＋ 由 UI 的 recMoreOn 隐藏。 */
    private static void recMoreToggle() {
        if (sSource == 3) return;   // 本地源没有推荐歌单
        if (sRecMore) {
            sRecMore = false;
            UiShell.setRecMore(false);
            // 收起「更多」：回到当前页签今天的累积歌单（展开期间后台刷新已并进去的新歌也能看到）
            sRecSaveDT = null;
            showTodayList(sSource, curRecTab(sSource));
            return;
        }
        sRecSaveDT = new java.util.ArrayList<>(DT);
        sRecSaveDA = new java.util.ArrayList<>(DA);
        sRecSaveDB = new java.util.ArrayList<>(DB);
        sRecSaveDP = new java.util.ArrayList<>(DP);
        sRecMore = true;
        DT.clear(); DA.clear(); DB.clear(); DP.clear();
        // 6.7.41：按当前浏览音源列推荐歌单（以前写死 sRecPlName[0]，非概念版展开的是酷狗歌单）
        final int msrc = sSource;
        final String[] plN = sRecPlName[msrc];
        final String[] plI = sRecPlId[msrc];
        final String[] plD = sRecPlDesc[msrc];
        if (plN != null && plI != null) {
            for (int k = 0; k < plN.length && k < plI.length; k++) {
                DT.add(plN[k] == null ? "歌单" : plN[k]);
                DA.add(plD != null && k < plD.length && plD[k] != null ? plD[k] : "");
                DB.add(""); DP.add("pl:" + plI[k]);
            }
        }
        UiShell.setRecMore(true);
        pushList();
    }

    private static void recMorePick(final int idx) {
        if (idx < 0 || idx >= DP.size()) return;
        final String tok = DP.get(idx);
        final int src = sSource;
        sRecMore = false;
        UiShell.setRecMoreTop();
        sRecSaveDT = null;
        if (tok == null || tok.isEmpty()) return;
        // 选 FM 档 / 置顶新歌单：旧置顶取消，所有置顶身份缓存的 pin 映射清掉
        sRecPin.remove(src);
        clearTodayPinMap(src);
        int gotoTab = 0;
        if (tok.startsWith("fm:")) {
            gotoTab = parseInt(tok.substring(3));
            if (gotoTab < 0 || gotoTab > 3) gotoTab = 0;
        } else if (tok.startsWith("pl:")) {
            sRecPin.put(src, tok.substring(3));
            gotoTab = 0;
        } else {
            return;
        }
        sRecTabBySrc[src] = gotoTab;
        if (sPrefs != null) sPrefs.edit().putInt("rectab_" + src, gotoTab).apply();
        UiShell.setRecTabs(recTabsForSource(src), gotoTab);
        // 先切到本地已有的今日歌单（不闪空），后台拉到新内容走 mergeTodayList 去重追加并落盘
        if (sTab == 1) {
            showTodayList(src, gotoTab);
            loadRecTabAsync(src, gotoTab);
        }
    }

    /** 6.7.0：「推荐歌单」页签——把该源推荐歌单的前几首拼成一个列表（所有歌源通用）。 */
    private static Page recPlaylistMix(int src) throws Exception {
        final Page out = new Page();
        String[][] pls = null;
        try {
            if (src == 5) pls = spRecPlaylists();
            else if (src == 6) pls = ytRecPlaylists();
            else if (src == 2) pls = nePlaylists();
            else if (src == 0 || src == 1) pls = kgPlaylists();
            else if (src == 4) pls = qqPlaylists();
        } catch (Throwable t) { favLog("recPlaylistMix list ERR src=" + src + " " + t); }
        if (pls == null || pls.length == 0) return out;
        for (int i = 0; i < pls.length && i < 4 && out.t.size() < 30; i++) {
            try {
                if (pls[i] == null || pls[i].length < 2 || pls[i][1] == null) continue;
                final Page one = playlistTracksFor(src, pls[i][1]);
                for (int k = 0; k < one.t.size() && out.t.size() < 30; k++) {
                    final String pid = one.p.get(k);
                    if (out.p.contains(pid)) continue;
                    out.t.add(one.t.get(k));
                    out.a.add(k < one.a.size() ? one.a.get(k) : "");
                    out.b.add(k < one.b.size() ? one.b.get(k) : "");
                    out.p.add(pid);
                }
            } catch (Throwable ignored) {}
        }
        return out;
    }

    private static int defaultRecTab(int src) {
        if (src == 4) return qqLogged() ? 0 : 1; // 未登录 QQ 时每日推荐不可用，退猜你喜欢
        return 0;
    }

    private static Page recPageFor(int src, int tab) throws Exception {
        if (tab < 0) tab = 0;
        final String pin = sRecPin.get(src);
        final int np = (pin != null && !pin.isEmpty()) ? 1 : 0;
        if (np == 1 && tab == 0) return playlistTracksFor(src, pin);
        tab = tab - np;
        if (src == 0) return kgConceptFm(Math.max(0, Math.min(3, tab)));
        if (tab >= 3) {
            // 6.7.1：横栏上的歌单页签——直接打开该歌单的曲目
            final String[] ids = (src >= 0 && src <= 6) ? sRecPlId[src] : null;
            final int i = tab - 3;
            if (ids != null && i >= 0 && i < ids.length) return playlistTracksFor(src, ids[i]);
            return new Page();
        }
        if (src == 5) {
            if (tab == 2) {
                try {
                    Page top50 = spPlaylistGraphql("37i9dQZEVXbMDoHDwVN2tF", 40);
                    if (!top50.t.isEmpty()) return top50;
                } catch (Throwable ignored) {}
                try { return spHomePlaylistTracks(2); } catch (Throwable ignored) {}
            }
            try {
                Page homeP = spHomePlaylistTracks(tab);
                if (!homeP.t.isEmpty()) return homeP;
            } catch (Throwable ignored) {}
            // 6.5.55：home 被 429 时，每日推荐/猜你喜欢 用官方编辑歌单兜底（同一套 fetchPlaylistContents）
            try {
                String pl = tab == 1 ? "37i9dQZF1DX4WYpdgoIcn6" : "37i9dQZF1DXcBWIGoYBM5M";
                Page fb = spPlaylistGraphql(pl, 35);
                if (!fb.t.isEmpty()) return fb;
            } catch (Throwable ignored) {}
            try {
                Page fb2 = spSearchGraphql(tab == 1 ? chineseHotWord() : "today top hits");
                if (!fb2.t.isEmpty()) return fb2;
            } catch (Throwable ignored) {}
            if (tab == 2) return spPlaylistTracks("37i9dQZEVXbMDoHDwVN2tF", 30);
            if (tab == 1) {
                try {
                    final JSONObject j = spGet("/me/top/tracks?limit=20&time_range=short_term");
                    final Page tp = spTracksOf(j.optJSONArray("items"));
                    if (!tp.t.isEmpty()) return tp;
                } catch (Throwable ignored) {}
                return spPlaylistTracks("37i9dQZEVXbMDoHDwVN2tF", 30);
            }
            try {
                final JSONObject j = spGet("/me/playlists?limit=50");
                final JSONArray pls = j.optJSONArray("items");
                String dw = "";
                if (pls != null) for (int i = 0; i < pls.length(); i++) {
                    final JSONObject it = pls.optJSONObject(i);
                    if (it == null) continue;
                    final String nm = it.optString("name", "");
                    final String nm2 = nm.toLowerCase();
                    if (nm2.contains("discover weekly") || nm.indexOf("每周发现") >= 0
                            || nm.indexOf("发现周刊") >= 0) { dw = it.optString("id", ""); break; }
                }
                if (!dw.isEmpty()) {
                    final Page dp = spPlaylistTracks(dw, 30);
                    if (!dp.t.isEmpty()) return dp;
                }
            } catch (Throwable ignored) {}
            return spPlaylistTracks("37i9dQZEVXbMDoHDwVN2tF", 30);
        }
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
        if (src == 6) {
            try {
                final Page yp = ytRecPage(tab);
                if (yp != null && !yp.t.isEmpty()) return yp;
            } catch (Throwable ignored) {}
            // 6.5.88：YouTube 的 home 拿不到歌时兜底——搜热词
            try {
                final Page ys = ytSearch(chineseHotWord());
                if (ys != null && !ys.t.isEmpty()) return ys;
            } catch (Throwable ignored) {}
            return new Page();
        }
        return new Page();
    }

    // ------------------------------------------------------------------ 6.5.53 YouTube Music 推荐页 / 歌词
    private static void ytCollectAll(Object node, String key, ArrayList<JSONObject> out) {
        if (node == null || out.size() > 400) return;
        if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) ytCollectAll(a.opt(i), key, out);
        } else if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            Object v = o.opt(key);
            if (v instanceof JSONObject) out.add((JSONObject) v);
            JSONArray keys = o.names();
            if (keys != null) for (int i = 0; i < keys.length(); i++) {
                ytCollectAll(o.opt(keys.optString(i)), key, out);
            }
        }
    }

    private static JSONObject ytBrowse(String browseId) throws Exception {
        final JSONObject body = new JSONObject();
        body.put("browseId", browseId);
        return ytCall("browse", body);
    }

    private static Page ytPlaylistTracks(String vlBrowseId) throws Exception {
        JSONObject j = ytBrowse(vlBrowseId);
        final Page p = new Page();
        // 6.5.90：加 continuation 翻页（以前只取第一页，上限 300）
        for (int round = 0; round < 24 && p.t.size() < 2000; round++) {
            ArrayList<JSONObject> items = new ArrayList<>();
            ytCollectAll(j, "musicResponsiveListItemRenderer", items);
            for (int i = 0; i < items.size() && p.t.size() < 2000; i++) {
                addYtItem(p, items.get(i));
            }
            ArrayList<JSONObject> conts = new ArrayList<>();
            ytCollectAll(j, "continuationCommand", conts);
            String tok = "";
            for (int i = 0; i < conts.size(); i++) {
                final String t2 = conts.get(i).optString("token", "");
                if (!t2.isEmpty()) { tok = t2; break; }
            }
            if (tok.isEmpty()) break;
            final JSONObject body = new JSONObject();
            body.put("continuation", tok);
            j = ytCall("browse", body);
        }
        for (int i = 0; i < p.p.size(); i++) {
            rememberCover(6, p.p.get(i), "https://i.ytimg.com/vi/" + p.p.get(i) + "/hqdefault.jpg");
        }
        return p;
    }

    private static Page ytRecPage(int tab) throws Exception {
        String browseId = (tab == 2) ? "FEmusic_charts" : "FEmusic_home";
        JSONObject j;
        try {
            j = ytBrowse(browseId);
        } catch (Throwable t) {
            j = ytBrowse("FEmusic_home");
        }
        ArrayList<JSONObject> cards = new ArrayList<>();
        ytCollectAll(j, "musicTwoRowItemRenderer", cards);
        ArrayList<String> plIds = new ArrayList<>();
        for (int i = 0; i < cards.size(); i++) {
            JSONObject c = cards.get(i);
            JSONObject be = c.optJSONObject("navigationEndpoint") != null
                    ? c.optJSONObject("navigationEndpoint").optJSONObject("browseEndpoint") : null;
            String bid = be == null ? "" : be.optString("browseId", "");
            if (bid.startsWith("VL") && !plIds.contains(bid)) plIds.add(bid);
        }
        if (plIds.isEmpty()) return new Page();
        int start = tab == 1 ? Math.min(plIds.size() - 1, plIds.size() / 3) : 0;
        Page out = new Page();
        for (int k = 0; k < plIds.size() && out.t.size() < 30; k++) {
            String pid = plIds.get((start + k) % plIds.size());
            try {
                Page one = ytPlaylistTracks(pid);
                if (one.t.isEmpty()) continue;
                for (int i = 0; i < one.t.size() && out.t.size() < 30; i++) {
                    if (out.p.contains(one.p.get(i))) continue;
                    out.t.add(one.t.get(i));
                    out.a.add(one.a.get(i));
                    out.b.add(one.b.get(i));
                    out.p.add(one.p.get(i));
                }
                if (!out.t.isEmpty()) break;
            } catch (Throwable ignored) {}
        }
        return out;
    }

    private static String ytLyric(String vid) {
        try {
            JSONObject body = new JSONObject();
            body.put("videoId", vid);
            JSONObject nx = ytCall("next", body);
            ArrayList<JSONObject> tabs = new ArrayList<>();
            ytCollectAll(nx, "tabRenderer", tabs);
            String browseId = "";
            for (int i = 0; i < tabs.size(); i++) {
                JSONObject t = tabs.get(i);
                // 6.5.87：有的响应里歌词直接就在页签 content 里
                JSONObject content = t.optJSONObject("content");
                if (content != null) {
                    ArrayList<JSONObject> sh0 = new ArrayList<>();
                    ytCollectAll(content, "musicDescriptionShelfRenderer", sh0);
                    String txt0 = ytShelfText(sh0);
                    if (!txt0.isEmpty()) return txt0;
                }
                JSONObject ep = t.optJSONObject("endpoint");
                JSONObject be = ep == null ? null : ep.optJSONObject("browseEndpoint");
                String bid = be == null ? "" : be.optString("browseId", "");
                final String title = t.optString("title", "");
                if (bid.startsWith("MPLY")) { browseId = bid; break; }
                if ("歌词".equals(title) || "Lyrics".equalsIgnoreCase(title)) {
                    // 6.5.87：新版 YTM 的「歌词」页签没有 endpoint（unselectable），
                    // 但歌词 browseId 的规律就是 MPLYt + videoId（ytmusicapi 同）。
                    browseId = bid.isEmpty() ? ("MPLYt" + vid) : bid;
                    break;
                }
            }
            if (browseId.isEmpty()) browseId = "MPLYt" + vid;
            JSONObject ly = ytBrowse(browseId);
            ArrayList<JSONObject> sh = new ArrayList<>();
            ytCollectAll(ly, "musicDescriptionShelfRenderer", sh);
            String txt = ytShelfText(sh);
            if (!txt.isEmpty()) return txt;
        } catch (Throwable ignored) {}
        return "";
    }

    private static String ytShelfText(ArrayList<JSONObject> sh) {
        for (int k = 0; k < sh.size(); k++) {
            JSONObject d = sh.get(k).optJSONObject("description");
            JSONArray runs = d == null ? null : d.optJSONArray("runs");
            if (runs != null && runs.length() > 0) {
                StringBuilder sb = new StringBuilder();
                for (int r = 0; r < runs.length(); r++) {
                    JSONObject ro = runs.optJSONObject(r);
                    if (ro != null) sb.append(ro.optString("text", ""));
                }
                String txt = sb.toString().trim();
                if (!txt.isEmpty()) return txt;
            }
            String simple = d == null ? "" : d.optString("simpleText", "");
            if (simple != null && !simple.isEmpty()) return simple.trim();
        }
        return "";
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
        final boolean onRecTab = (sTab == 1 && !sRecMore);
        final int loadingToken = onRecTab ? beginListLoading() : -1;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final Page page = recPageFor(src, tab);
                    sMain.post(new Runnable() {
                        @Override public void run() {
                            if (loadingToken >= 0) endListLoading(loadingToken);
                            if (page == null) return;
                            sRankPage = page;
                            // 6.7.41：拉到内容一律先并入该（源,页签）今日歌单并落盘；
                            // 但只有「当前正停在该源该推荐页签、且不在展开列表」时才更新屏幕列表，
                            // 杜绝在搜索/收藏/我的页被后台推荐请求覆盖屏幕。
                            if (!page.t.isEmpty()) {
                                mergeTodayList(src, tab, page, true);
                            }
                            if (seq != sLoadSeq || sSource != src || sTab != 1 || sRecMore
                                    || curRecTab(src) != tab) return;
                            if (page.t.isEmpty()) toast("该推荐暂无内容");
                        }
                    });
                } catch (final Throwable t) {
                    sMain.post(new Runnable() {
                        @Override public void run() {
                            if (loadingToken >= 0) endListLoading(loadingToken);
                            if (seq != sLoadSeq || sSource != src || sTab != 1 || sRecMore) return;
                            // 6.7.41：加载失败不再清空屏幕！本地今日歌单有内容就保持显示。
                            if (DT.isEmpty()) {
                                showTodayList(src, curRecTab(src));
                            }
                            favLog("recTab ERR src=" + src + " tab=" + tab + " keepLocal=" + (!DT.isEmpty()) + " " + t);
                            toast("刷新失败，保留今日已存歌单");
                        }
                    });
                }
            }
        }).start();
    }

    private static void applySourceAsync(final int src) {
        cancelListLoading();
        // 6.7.41：切源只切音乐库；播放队列 T/A/B/P 与正在播的歌不动。
        // 浏览列表不在此处清空（setSource 已先把该源今日歌单显示出来）。
        updateControls(); applyState();
        if (src != 3) {
            ensureRecPlTabsAsync(src);
            if (sTab == 1) loadRecTabAsync(src, curRecTab(src));
            else if (sTab == 3) loadPlaylistsAsync(src);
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
                    final Page page = src == 4 ? qqSearch(q) : src == 2 ? neSearch(q)
                            : src == 5 ? spSearch(q)
                            : src == 6 ? ytSearch(q) : kgSearch(q);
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
        for (String line : hdrSplit(raw)) {
            if (line == null) continue;
            line = line.trim();
            if (line.isEmpty()) continue;
            int k = line.indexOf(':');
            if (k > 0) m.put(line.substring(0, k).trim(), hdrClean(line.substring(k + 1)));
        }
        return m;
    }



    private static void playRemote(final String url, final String headers) {
        MediaPlayer old = sPlayer;
        sPlayer = null;
        if (old != null) { try { old.release(); } catch (Throwable ignored) {} }
        sPos = 0; sDur = 0; sPrepared = false; sPlaying = false;
        // 6.5.23：上一局停在的那首/那一秒，重开后第一次播到它时续上
        final int resumeAt = (sResumeIdx >= 0 && sResumeIdx == sIndex) ? sResumePos : 0;
        sResumeIdx = -1;
        try {
            final MediaPlayer mp = new MediaPlayer();
            sPlayer = mp;
            mp.setAudioStreamType(AudioManager.STREAM_MUSIC);
            if (url != null && url.startsWith("/")) mp.setDataSource(url);
            else mp.setDataSource(sActivity, Uri.parse(url), headersOf(headers));
            mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override public void onPrepared(MediaPlayer p) {
                    sPrepared = true; sDur = p.getDuration();
                    try { applyPlayerVolume(p); } catch (Throwable ignored) {}
                    p.start(); sPlaying = true;
                    if (resumeAt > 0 && sDur > resumeAt + 1500) {
                        try { p.seekTo(resumeAt); sPos = resumeAt; } catch (Throwable ignored) {}
                    }
                    applyState();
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
        // 6.5.53：Spotify 音频本体为 Widevine 加密，采用 Spotube 方案（YouTube Music 音源代播）。
        sIndex = idx;
        sPos = 0; sDur = 0; sPrepared = false; sPlaying = false;
        UiShell.setCover("");
        UiShell.setTrackSource(code(src));
        loadCoverAsync(src, id);
        loadLyricsAsync(src, id, idx, idx < T.size() ? T.get(idx) : "", idx < A.size() ? A.get(idx) : "");
        applyState();
        precacheNextAsync(src, idx);   // 6.6.2：预缓存接下来的 N 首
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    if (src == 5) {
                        String tt = "";
                        String aa = "";
                        // 6.5.88：P 里的元素可能是 x5:<id> 这种命名队列 token，直接 equals 永远不中；
                        // 直接用队列 T/A（idx 就是队列下标）。
                        if (idx >= 0 && idx < T.size()) tt = T.get(idx);
                        if (idx >= 0 && idx < A.size()) aa = A.get(idx);
                        if (tt.isEmpty()) {
                            int k = DP.indexOf(id);
                            if (k < 0) k = DP.indexOf("x5:" + id);
                            if (k >= 0 && k < DT.size()) {
                                tt = DT.get(k);
                                if (k < DA.size()) aa = DA.get(k);
                            }
                        }
                        if (tt.isEmpty() && !sTrackTitleCache.isEmpty()) tt = sTrackTitleCache;
                        String local = null;
                        String lastE = "";
                        for (int attempt = 0; attempt < 3 && local == null; attempt++) {
                            try {
                                local = spMatchedStreamLocal(id, tt, aa);
                            } catch (Throwable te) {
                                lastE = String.valueOf(te);
                                favLog("spAudio attempt " + attempt + " fail id=" + id + " " + lastE);
                                try { Thread.sleep(700L); } catch (Throwable ignored) {}
                            }
                        }
                        if (local == null) throw new Exception(lastE);
                        if (seq != sPlaySeq) return;
                        final String pth = local;
                        sMain.post(new Runnable() {
                            @Override public void run() { if (seq == sPlaySeq) playRemote(pth, ""); }
                        });
                        return;
                    }
                    String url;
                    if (src == 4) url = qqStream(id);
                    else if (src == 2) url = neStream(id);
                    else if (src == 6) url = ytStreamFile(id, "yt_" + id);
                    else {
                        // 6.7.16：酷狗取流偶发失败（用户报「第一次点了没反应、第二次才行」）→ 试 3 次
                        Exception le = null;
                        url = null;
                        for (int att = 0; att < 3 && url == null; att++) {
                            try { url = kgStreamFor(src, id); }
                            catch (Throwable te) {
                                le = (te instanceof Exception) ? (Exception) te : new Exception(String.valueOf(te));
                                try { Thread.sleep(400L); } catch (Throwable ignored) {}
                            }
                        }
                        if (url == null) throw le == null ? new Exception("取地址失败") : le;
                    }
                    final String hs = src == 6 ? ""
                            : src == 4 ? qqH() : src == 2 ? neH() : kgH();
                    final String urlF = url;
                    sMain.post(new Runnable() {
                        @Override public void run() {
                            if (seq == sPlaySeq) playRemote(urlF, hs);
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
        sSource = Math.max(0, Math.min(6, src));
        cancelListLoading();
        sKeyword = "";
        sSort = 0;
        sLoadSeq++;
        sQueueView = false;
        sFavPlaylistOpen = false;
        sRecMore = false;
        try { UiShell.setRecMore(false); } catch (Throwable ignored) {}
        sPlaylists.clear(); sPlaylistIds.clear();
        UiShell.setPlaylists(new String[0], 0);
        sRankPage = null; sSearchPage = null;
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
        ensureRecPlTabsAsync(sSource);   // 6.7.1：拉该源自己的歌单，铺到横栏上
        pushAccounts();
        ALL_T.clear(); ALL_A.clear(); ALL_B.clear(); ALL_P.clear();
        if (sSource == 3) {
            // 6.5.96：本地扫描放后台线程。以前在主线程扫 1000 个文件（+ SAF 目录逐个查
            // content provider）会把 UI 卡死，用户看到的就是「一直卡在本地加载动画」。
            final int token3 = beginListLoading();
            new Thread(new Runnable() {
                @Override public void run() {
                    try { scanLocal(); } catch (Throwable ignored) {}
                    sMain.post(new Runnable() {
                        @Override public void run() {
                            endListLoading(token3);
                            if (sSource != 3) return;
                            sRankPage = currentPage();
                            if (sTab == 1) setDisplay(sRankPage);
                            else if (sTab == 3) loadPlaylistsAsync(sSource);
                            updateControls();
                            applyState();
                        }
                    });
                }
            }).start();
        } else {
            // 6.7.41：切源先立即显示该源当前页签今天的歌单（不白屏），再后台去重追加
            showTodayList(sSource, curRecTab(sSource));
            applySourceAsync(sSource);
        }
        saveUiConfig();
    }

    /** 本地音乐扫描根目录（6.5.18：不再只看 Music；Download 里的也能读到）。 */
    private static final String[] kLocalRoots = {
            "/storage/emulated/0/Music",
            "/storage/emulated/0/Download",
    };

    /** 读当前是否有读媒体权限（拿不到就当作有，只做提示用）。 */
    private static boolean localReadable() {
        if (sActivity == null) return true;
        try {
            final String[] perms = {"android.permission.READ_MEDIA_AUDIO",
                    "android.permission.READ_EXTERNAL_STORAGE"};
            for (String pm : perms) {
                if (sActivity.checkSelfPermission(pm)
                        == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    return true;
                }
            }
            return false;
        } catch (Throwable t) {
            return true; // 旧系统没这方法 = 当成有权限
        }
    }

    /** 请一次权限（模组在 MC 进程里跑，只能借宿主 Activity 发请求）。 */
    private static void requestLocalPermission() {
        if (sActivity == null) return;
        try {
            sActivity.requestPermissions(new String[]{
                    "android.permission.READ_MEDIA_AUDIO",
                    "android.permission.READ_EXTERNAL_STORAGE"}, 4701);
        } catch (Throwable ignored) {}
    }

    private static void scanLocal() {
        // 6.5.18：以前只扫一个写死的 /storage/emulated/0/Music，且不问权限。
        // 开发者手机上既有权限又有歌，新玩家（未授权/没放歌）看到的就是空列表且无提示。
        ArrayList<File> dirs = new ArrayList<>();
        for (String r : kLocalRoots) {
            File root = new File(r);
            if (!root.exists()) {
                try { root.mkdirs(); } catch (Throwable ignored) {}
            }
            if (!dirs.contains(root)) dirs.add(root);
        }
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
                    String artist = "";
                    // 6.5.94：读内嵌标签（ID3v2 TIT2/TPE1）当歌名/歌手；读不到就用文件名
                    try {
                        final String[] tg = id3Tags(f.getAbsolutePath());
                        if (!tg[0].isEmpty()) title = tg[0];
                        if (!tg[1].isEmpty()) artist = tg[1];
                    } catch (Throwable ignored) {}
                    ALL_T.add(title); ALL_A.add(artist); ALL_B.add(""); ALL_P.add(f.getAbsolutePath());
                    count++;
                }
            }
        }
        // 6.5.95：自选本地目录（SAF tree）也扫进来（用户用系统文件夹选择器加的）
        for (int ti = 0; ti < sLocalTrees.size() && count < 1000; ti++) {
            try { count += scanLocalTree(sLocalTrees.get(ti), 1000 - count); } catch (Throwable ignored) {}
        }
        if (count == 0) {
            // 6.5.96：scanLocal 现在在后台线程跑 → 权限请求/提示要回主线程
            sMain.post(new Runnable() {
                @Override public void run() {
                    if (!localReadable()) {
                        requestLocalPermission();
                        toast("需要存储权限才能读本地音乐，已请求授权（允许后重进本地源即可）");
                    } else {
                        toast("本地音乐为空：把音频放进 /sdcard/Music 后重进本地源");
                    }
                }
            });
        }
        DT.clear(); DA.clear(); DB.clear(); DP.clear();
        DT.addAll(ALL_T); DA.addAll(ALL_A); DB.addAll(ALL_B); DP.addAll(ALL_P);
    }
    /** 6.5.95：自选本地目录（SAF tree，DocumentsContract 递归）。返回新增曲目数。 */
    private static int scanLocalTree(String treeUri, int limit) {
        if (treeUri == null || treeUri.isEmpty() || sActivity == null) return 0;
        int added = 0;
        try {
            final Uri tree = Uri.parse(treeUri);
            final String rootDoc = android.provider.DocumentsContract.getTreeDocumentId(tree);
            final ArrayList<String> stack = new ArrayList<>();
            stack.add(rootDoc);
            int guard = 0;
            while (!stack.isEmpty() && added < limit && guard++ < 2000) {
                final String docId = stack.remove(0);
                final Uri children = android.provider.DocumentsContract
                        .buildChildDocumentsUriUsingTree(tree, docId);
                final android.database.Cursor c = sActivity.getContentResolver().query(children,
                        new String[]{
                                android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                                android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                                android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE
                        }, null, null, null);
                if (c == null) continue;
                try {
                    while (c.moveToNext() && added < limit) {
                        final String cid = c.getString(0);
                        final String name = c.getString(1);
                        final String mime = c.getString(2);
                        if (android.provider.DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                            if (name != null && !name.startsWith(".")) stack.add(cid);
                        } else if (name != null && audio(name)) {
                            final Uri doc = android.provider.DocumentsContract
                                    .buildDocumentUriUsingTree(tree, cid);
                            final int dot = name.lastIndexOf('.');
                            final String title = dot > 0 ? name.substring(0, dot) : name;
                            ALL_T.add(title); ALL_A.add(""); ALL_B.add(""); ALL_P.add(doc.toString());
                            added++;
                        }
                    }
                } finally {
                    try { c.close(); } catch (Throwable ignored) {}
                }
            }
        } catch (Throwable ignored) {}
        return added;
    }

    private static final java.util.ArrayList<String> sLocalTrees = new java.util.ArrayList<>();
    private static final int REQ_LOCAL_TREE = 0x4C4454;

    /** 6.7.35：SAF tree uri → 显示名（取最后一段，去掉 primary: 之类前缀）。 */
    private static String localTreeName(String uri) {
        if (uri == null || uri.isEmpty()) return "";
        String s = uri;
        try { s = Uri.decode(uri); } catch (Throwable ignored) {}
        final int i = s.indexOf("/tree/");
        if (i >= 0) s = s.substring(i + 6);
        final int j = s.indexOf('/');
        if (j > 0) s = s.substring(0, j);
        final int c = s.indexOf(':');
        if (c >= 0) s = s.substring(c + 1);
        if (s.isEmpty()) s = uri;
        return s;
    }

    /** 6.7.35：把已添加的本地目录名推给 UI（目录管理页用）。 */
    private static void pushLocalFolders() {
        try {
            final String[] arr = new String[sLocalTrees.size()];
            for (int i = 0; i < arr.length; i++) arr[i] = localTreeName(sLocalTrees.get(i));
            UiShell.setLocalFolders(arr);
        } catch (Throwable ignored) {}
    }

    /** 6.7.35：移除第 idx 个本地目录（只是不再扫描，不删文件）。 */
    private static void localRemoveAt(int idx) {
        if (idx < 0 || idx >= sLocalTrees.size()) return;
        sLocalTrees.remove(idx);
        saveUiConfig();
        pushLocalFolders();
        toast("已移除目录（不会删文件）");
    }

    private static String joinLocalTrees() {
        final StringBuilder sb = new StringBuilder();
        for (int i = 0; i < sLocalTrees.size(); i++) {
            if (i > 0) sb.append('\n');
            sb.append(sLocalTrees.get(i));
        }
        return sb.toString();
    }

    /** 6.5.95：点「本地目录」→ 系统文件夹选择器（SAF）。 */
    private static void localManage() {
        if (sActivity == null) { toast("当前没有可用的 Activity"); return; }
        try {
            final android.app.FragmentManager fm = sActivity.getFragmentManager();
            final android.app.Fragment old = fm.findFragmentByTag("dsh_local_tree");
            if (old != null) fm.beginTransaction().remove(old).commitAllowingStateLoss();
            fm.beginTransaction().add(new LocalTreeFragment(), "dsh_local_tree").commitAllowingStateLoss();
        } catch (Throwable t) { toast("无法打开文件夹选择器: " + t); }
    }

    public static final class LocalTreeFragment extends android.app.Fragment {
        @Override public void onCreate(android.os.Bundle b) {
            super.onCreate(b);
            if (b != null) return;
            try {
                final android.content.Intent i = new android.content.Intent(
                        android.content.Intent.ACTION_OPEN_DOCUMENT_TREE);
                i.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | android.content.Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                startActivityForResult(i, REQ_LOCAL_TREE);
            } catch (Throwable t) { toast("无法打开文件夹选择器: " + t); }
        }

        @Override public void onActivityResult(int req, int res, android.content.Intent data) {
            super.onActivityResult(req, res, data);
            if (req != REQ_LOCAL_TREE) return;
            if (res != android.app.Activity.RESULT_OK || data == null || data.getData() == null) return;
            final Uri u = data.getData();
            try {
                sActivity.getContentResolver().takePersistableUriPermission(u,
                        android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Throwable ignored) {}
            final String s2 = u.toString();
            if (!sLocalTrees.contains(s2)) sLocalTrees.add(s2);
            saveUiConfig();
            pushLocalFolders();   // 6.7.35：目录管理页要立刻看到新目录
            new Thread(new Runnable() {
                @Override public void run() {
                    try { scanLocal(); } catch (Throwable ignored) {}
                    sMain.post(new Runnable() {
                        @Override public void run() { pushList(); }
                    });
                }
            }).start();
            toast("已添加本地目录（共 " + sLocalTrees.size() + " 个）");
        }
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
            if (src == 0 || src == 1 || src == 2 || src == 3 || src == 4 || src == 5 || src == 6) return code(src);
        }
        return code(fallbackSrc);
    }

    // ──────────────────────────────────────────────────────────────
    // 播放队列持久化（6.5.18）
    //
    // 以前 T/A/B/P 只在内存：重启游戏队列就没了。现在落到 <dataDir>/queue.txt。
    // 6.7.41：队列来源记录「页签身份键」（t0..t3 / pin<hash>），不再只记下标数字；
    // 来自推荐列表（sPlayRecSrc>=0）的队列跨天一律作废（与今日歌单同步整份刷新），
    // 非推荐来源（搜索 / 手动收藏歌单 / 本地）不按日期作废。
    // ──────────────────────────────────────────────────────────────
    private static String sQueueSig = "";

    private static File queueFile() {
        if (sDataDir == null || sDataDir.isEmpty()) return null;
        return new File(sDataDir, "queue.txt");
    }

    private static void saveQueue() {
        try {
            final File f = queueFile();
            if (f == null) return;
            final StringBuilder sig = new StringBuilder();
            sig.append(T.size()).append('/').append(sIndex).append('/')
                    .append(sQueueSource).append('/').append(sPlayRecSrc)
                    .append('/').append(sPlayRecKey).append('/')
                    .append(T.isEmpty() ? "" : T.get(0)).append('/')
                    .append(T.isEmpty() ? "" : T.get(T.size() - 1)).append('/')
                    .append(sPos / 1000);
            final String sg = sig.toString();
            if (sg.equals(sQueueSig)) return;
            sQueueSig = sg;
            final StringBuilder sb = new StringBuilder();
            final String pkey = sPlayRecSrc >= 0 ? currentPlayRecKey() : "";
            sb.append("Q3|").append(sQueueSource).append('|').append(sPlayRecSrc)
                    .append('|').append(sPlayRecTab).append('|').append(todayKey())
                    .append('|').append(sIndex).append('|').append(sPlaySrc)
                    .append('|').append(b64(sPlayId)).append('|').append(sPos)
                    .append('|').append(b64(pkey))
                    .append('|').append(b64(sPlayRecPinId == null ? "" : sPlayRecPinId))
                    .append((char) 10);
            for (int i = 0; i < T.size(); i++) {
                sb.append(b64(T.get(i))).append('|')
                        .append(b64(i < A.size() ? A.get(i) : "")).append('|')
                        .append(b64(i < B.size() ? B.get(i) : "")).append('|')
                        .append(b64(i < P.size() ? P.get(i) : "")).append((char) 10);
            }
            final File tmp = new File(f.getAbsolutePath() + ".tmp");
            FileOutputStream fo = new FileOutputStream(tmp);
            fo.write(sb.toString().getBytes("UTF-8"));
            fo.close();
            tmp.renameTo(f);
        } catch (Throwable ignored) {
        }
    }

    /** 启动时恢复上次的播放队列。返回是否恢复成功。 */
    private static boolean restoreQueue() {
        try {
            final File f = queueFile();
            if (f == null || !f.isFile()) return false;
            final BufferedReader r = new BufferedReader(new java.io.InputStreamReader(
                    new java.io.FileInputStream(f), "UTF-8"));
            final String head = r.readLine();
            if (head == null || !(head.startsWith("Q1|") || head.startsWith("Q2|") || head.startsWith("Q3|"))) {
                r.close();
                return false;
            }
            final String[] h = head.split("\\|", -1);
            if (h.length < 8) {
                r.close();
                return false;
            }
            final int posMs = h.length >= 9 ? parseInt(h[8]) : 0;
            final int qsrc = parseInt(h[1]);
            final int recSrc = parseInt(h[2]);
            final int recTab = parseInt(h[3]);
            final String date = h[4] == null ? "" : h[4];
            final int idx = parseInt(h[5]);
            final int psrc = parseInt(h[6]);
            final String pid = unb64(h[7]);
            final boolean isQ3 = head.startsWith("Q3|");
            final String recKeySaved = (isQ3 && h.length > 9) ? unb64(h[9]) : "";
            final String recPinSaved = (isQ3 && h.length > 10) ? unb64(h[10]) : "";
            if (recSrc >= 0 && !date.isEmpty() && !date.equals(todayKey())) {
                // 6.7.41：所有推荐来源队列跨天整份作废（不只 recTab==0）
                r.close();
                f.delete();
                return false;
            }
            final ArrayList<String> t2 = new ArrayList<>();
            final ArrayList<String> a2 = new ArrayList<>();
            final ArrayList<String> b2 = new ArrayList<>();
            final ArrayList<String> p2 = new ArrayList<>();
            String line;
            while ((line = r.readLine()) != null) {
                if (line.isEmpty()) continue;
                final String[] c = line.split("\\|", -1);
                if (c.length < 4) continue;
                t2.add(unb64(c[0]));
                a2.add(unb64(c[1]));
                b2.add(unb64(c[2]));
                p2.add(unb64(c[3]));
            }
            r.close();
            if (t2.isEmpty()) return false;
            T.clear(); A.clear(); B.clear(); P.clear();
            T.addAll(t2); A.addAll(a2); B.addAll(b2); P.addAll(p2);
            sQueueSource = Math.max(0, Math.min(6, qsrc));
            sPlayRecSrc = recSrc;
            sPlayRecTab = recTab;
            sPlayRecKey = (recKeySaved != null && !recKeySaved.isEmpty()) ? recKeySaved
                    : (recSrc >= 0 ? recTabKey(recSrc, recTab) : "");
            sPlayRecPinId = recPinSaved == null ? "" : recPinSaved;
            sIndex = (idx >= 0 && idx < T.size()) ? idx : 0;
            sPlaySrc = (psrc >= 0 && psrc <= 6) ? psrc : sQueueSource;
            sPlayId = pid == null ? "" : pid;
            sPos = Math.max(0, posMs);
            // 6.5.23：记住要恢复的曲目与秒数，等第一次真正播放这首歌时 seek 回去
            sResumeIdx = (sPos > 0) ? sIndex : -1;
            sResumePos = (sPos > 0) ? sPos : 0;
            sPlaylistVersion++;
            bindRestoredQueueContext();
            // 若队列属于某推荐页签身份，把队列里的歌并集核对进今日歌单（自愈旧版漏写，不动屏幕浏览页）
            if (recSrc >= 0 && recSrc != 3) {
                final String k = currentPlayRecKey();
                if (k != null && !k.isEmpty()) {
                    final String pk = sPlayRecKey;
                    sPlayRecKey = k;
                    reconcileQueueIntoToday(recSrc, k);
                    sPlayRecKey = pk;
                }
            }
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    // ────────────────────────────────────────────────────────────
    // 每个（源, 页签身份）一份「今日歌单」，落盘并当天累积
    // 6.7.41 重构：
    //   · 每个键有自己独立的内存列表 sTodayMem（不再共用全局 TL_* 导致并发互踩）
    //   · 追加统一入口 mergeTodayList(..., updateScreen)：按 locator 去重接在后面并写盘
    //     只有当前屏幕正在看这个（源, 页签）时才同步刷 DT；展开「更多」时绝不冲屏幕
    //   · 自动续接 appendMoreAsync 拉到的新歌也走同一入口落盘（修「队列有、歌单里没有」）
    //   · 跨天：读文件按日期作废 + sTick 每 60 秒检测跨天整份刷新
    // ────────────────────────────────────────────────────────────
    private static final int kTodayListCap = 800;

    private static String pinHash8(String pinId) {
        final String h = md5Hex(pinId == null ? "" : pinId);
        return h.length() >= 8 ? h.substring(0, 8) : h;
    }

    /** 页签身份键（不含源）：置顶 → pin<md5前8>；固定档 → t0..t3（去掉置顶偏移）。 */
    private static String recTabKey(int src, int tab) {
        final String pin = sRecPin.get(src);
        final boolean hasPin = pin != null && !pin.isEmpty();
        if (hasPin && tab == 0) return "pin" + pinHash8(pin);
        final int k = hasPin ? tab - 1 : tab;
        return "t" + Math.max(0, Math.min(3, k));
    }

    private static String todayMapKey(int src, String key) { return src + "|" + key; }

    private static void clearTodayPinMap(int src) {
        final String prefix = src + "|pin";
        final java.util.ArrayList<String> rm = new java.util.ArrayList<>();
        for (String k : sTodayPinId.keySet()) if (k.startsWith(prefix)) rm.add(k);
        for (String k : rm) sTodayPinId.remove(k);
    }

    private static String curPinKeyFor(int src, String key) {
        if (key != null && key.startsWith("pin") && key.length() > 3) return key.substring(3);
        return "";
    }

    private static int curRecTab(int src) {
        int n;
        try { n = recTabsForSource(src).length; } catch (Throwable t) { n = 4; }
        if (n <= 0) n = 4;
        int t = (src >= 0 && src < sRecTabBySrc.length) ? sRecTabBySrc[src] : 0;
        if (t < 0 || t >= n) t = defaultRecTab(src);
        return Math.max(0, t);
    }

    private static File todayListFileForKey(int src, String key) {
        if (sDataDir == null || sDataDir.isEmpty()) return null;
        String safe = key == null ? "t0" : key.replaceAll("[^A-Za-z0-9_-]", "");
        if (safe.isEmpty()) safe = "t0";
        return new File(sDataDir, "todaylist_" + Math.max(0, src) + "_" + safe + ".txt");
    }

    private static File todayListFile(int src, int tab) {
        return todayListFileForKey(src, recTabKey(src, tab));
    }

    private static String todayKey() {
        try {
            final java.util.Calendar c = java.util.Calendar.getInstance();
            return String.format("%04d-%02d-%02d",
                    c.get(java.util.Calendar.YEAR),
                    c.get(java.util.Calendar.MONTH) + 1,
                    c.get(java.util.Calendar.DAY_OF_MONTH));
        } catch (Throwable t) {
            return "";
        }
    }

    /** 从磁盘读入指定键的今日列表到 out；文件存在且属于今天则返回 true（空文件也算已存在）。 */
    private static boolean readTodayFile(int src, String key, Page out, String pinIdHint) {
        out.t.clear(); out.a.clear(); out.b.clear(); out.p.clear();
        try {
            final File f = todayListFileForKey(src, key);
            if (f == null || !f.isFile()) return false;
            final BufferedReader r = new BufferedReader(new java.io.InputStreamReader(
                    new java.io.FileInputStream(f), "UTF-8"));
            final String head = r.readLine();
            if (head == null || !(head.startsWith("L2|") || head.startsWith("L3|"))) {
                r.close();
                return false;
            }
            final String[] hh = head.split("\\|", -1);
            final String date = hh.length > 1 ? hh[1].trim() : "";
            if (!date.equals(todayKey())) {
                r.close();
                f.delete();
                return false;
            }
            final String pinForHeader = (pinIdHint != null && !pinIdHint.isEmpty()) ? pinIdHint
                    : curPinKeyFor(src, key);
            sTodayPinId.put(todayMapKey(src, key), pinForHeader);
            String line;
            while ((line = r.readLine()) != null) {
                if (line.isEmpty()) continue;
                final String[] c = line.split("\\|", -1);
                if (c.length < 4) continue;
                final String loc = unb64(c[3]);
                final int idx = out.t.size();
                out.t.add(unb64(c[0]));
                out.a.add(unb64(c[1]));
                out.b.add(unb64(c[2]));
                out.p.add(loc);
                if (c.length >= 5 && src != 3) {
                    String cvu = unb64(c[4]);
                    if (!cvu.isEmpty() && !loc.isEmpty()) rememberCover(src, loc, cvu);
                }
                if (idx >= kTodayListCap) break;
            }
            r.close();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 把内存列表写盘（L3 格式，原子替换）。 */
    private static void writeTodayFile(int src, String key, Page pg) {
        try {
            final File f = todayListFileForKey(src, key);
            if (f == null || pg == null) return;
            final StringBuilder sb = new StringBuilder();
            sb.append("L3|").append(todayKey()).append('|').append(src).append('|')
                    .append(recTabKey(src, curRecTab(src))).append((char) 10);
            for (int i = 0; i < pg.t.size(); i++) {
                String tloc = i < pg.p.size() && pg.p.get(i) != null ? pg.p.get(i) : "";
                String tcov = tloc.isEmpty() ? "" : sCoverUrls.get(src + "|" + tloc);
                sb.append(b64(pg.t.get(i))).append('|')
                        .append(b64(i < pg.a.size() ? pg.a.get(i) : "")).append('|')
                        .append(b64(i < pg.b.size() ? pg.b.get(i) : "")).append('|')
                        .append(b64(tloc)).append('|')
                        .append(b64(tcov == null ? "" : tcov)).append((char) 10);
            }
            final File tmp = new File(f.getAbsolutePath() + ".tmp");
            final FileOutputStream fo = new FileOutputStream(tmp);
            fo.write(sb.toString().getBytes("UTF-8"));
            fo.close();
            tmp.renameTo(f);
        } catch (Throwable ignored) {
        }
    }

    /** 内存版去重追加（不读写磁盘）；返回新增首数。 */
    private static int appendPageDedup(Page dst, Page add, int srcForCover) {
        if (dst == null || add == null) return 0;
        int added = 0;
        for (int i = 0; i < add.t.size() && dst.t.size() < kTodayListCap; i++) {
            final String tt = add.t.get(i) == null ? "" : add.t.get(i);
            if (tt.isEmpty()) continue;
            final String loc = i < add.p.size() && add.p.get(i) != null ? add.p.get(i) : "";
            final String ploc = loc;
            // 按 locator 去重（无 locator 才退回标题）
            boolean dup = false;
            for (int k = 0; k < dst.t.size(); k++) {
                final String kl = k < dst.p.size() && dst.p.get(k) != null ? dst.p.get(k) : "";
                if (!ploc.isEmpty()) {
                    if (ploc.equals(kl)) { dup = true; break; }
                } else if (tt.equals(dst.t.get(k))) { dup = true; break; }
            }
            if (dup) continue;
            dst.t.add(tt);
            dst.a.add(i < add.a.size() && add.a.get(i) != null ? add.a.get(i) : "");
            dst.b.add(i < add.b.size() && add.b.get(i) != null ? add.b.get(i) : "");
            dst.p.add(loc);
            added++;
        }
        return added;
    }

    private static Page todayMemOf(int src, String key) {
        final String mk = todayMapKey(src, key);
        Page pg = sTodayMem.get(mk);
        if (pg == null) {
            pg = new Page();
            final String pinId = sRecPin.get(src);
            final String pinHint = (pinId != null && key.startsWith("pin")) ? pinId : "";
            readTodayFile(src, key, pg, pinHint);
            sTodayMem.put(mk, pg);
        }
        return pg;
    }

    /** 屏幕当前是否正在显示 (src, key) 这份今日歌单。 */
    private static boolean screenShowsToday(int src, String key) {
        if (sSource != src || sTab != 1 || sQueueView || sRecMore) return false;
        final String curKey = recTabKey(src, curRecTab(src));
        return curKey.equals(key);
    }

    /** 兼容签名（默认按「当前屏幕若是该页签则同步刷新」处理）。 */
    private static void mergeTodayList(int src, int tab, Page p) {
        mergeTodayList(src, tab, p, true);
    }

    private static void mergeTodayList(int src, int tab, Page p, boolean allowScreenUpdate) {
        mergeTodayKey(src, recTabKey(src, tab), p, allowScreenUpdate, sRecPin.get(src));
    }

    private static void mergeTodayKey(int src, String key, Page p, boolean allowScreenUpdate, String pinId) {
        sTodayDateStr = todayKey();
        final Page dst = todayMemOf(src, key);
        if (pinId != null && key.startsWith("pin")) {
            sTodayPinId.put(todayMapKey(src, key), pinId);
        }
        final int added = appendPageDedup(dst, p, src);
        writeTodayFile(src, key, dst);
        // 若显示的是展开后的置顶页签，同步刷屏幕
        if (allowScreenUpdate && screenShowsToday(src, key)) {
            sRankPage = dst;
            setDisplay(dst);
            if (added > 0) sMain.postDelayed(new Runnable() {
                @Override public void run() {
                    if (sTab == 1 && !sQueueView) applyState();
                }
            }, 80);
        }
    }

    private static boolean showTodayList(int src, int tab) {
        return showTodayKey(src, recTabKey(src, tab), sRecPin.get(src));
    }

    private static boolean showTodayKey(int src, String key, String pinId) {
        sTodayDateStr = todayKey();
        // 每次显示都从磁盘核对一次（保证最新落盘状态），随后与内存并集，绝不丢内存里已有项
        final Page fromDisk = new Page();
        final boolean hasFile = readTodayFile(src, key, fromDisk, pinId);
        final String mk = todayMapKey(src, key);
        Page mem = sTodayMem.get(mk);
        if (mem == null || !hasFile) {
            mem = hasFile ? fromDisk : new Page();
        } else {
            appendPageDedup(mem, fromDisk, src);
        }
        sTodayMem.put(mk, mem);
        if (pinId != null && key.startsWith("pin")) {
            sTodayPinId.put(mk, pinId);
        }
        if (screenShowsToday(src, key) || (sTab == 1 && !sQueueView)) {
            sRankPage = mem;
            setDisplay(mem);
            applyState();
            return !mem.t.isEmpty();
        }
        return !mem.t.isEmpty();
    }

    /** 把队列里来自该（源, 页签身份）的歌并集补进今日歌单（防止极端时序漏落盘）。 */
    private static void reconcileQueueIntoToday(int src, String key) {
        if (src < 0 || src == 3 || sPlayRecSrc != src || key == null || key.isEmpty()) return;
        final Page fromQ = new Page();
        for (int i = 0; i < T.size(); i++) {
            final String loc = i < P.size() && P.get(i) != null ? P.get(i) : "";
            final String itemSrcKey = loc;
            // 只收属于该来源的普通曲目（非 x<src>: 命名队列 token）
            if (itemSrcKey.startsWith("x") && itemSrcKey.length() > 3 && itemSrcKey.charAt(2) == ':') continue;
            fromQ.t.add(T.get(i));
            fromQ.a.add(i < A.size() ? A.get(i) : "");
            fromQ.b.add(i < B.size() ? B.get(i) : "");
            fromQ.p.add(loc);
        }
        if (!fromQ.t.isEmpty()) mergeTodayKey(src, key, fromQ, false, sPlayRecPinId);
    }

    private static String currentPlayRecKey() {
        if (sPlayRecSrc < 0 || sPlayRecSrc == 3) return "";
        if (sPlayRecKey != null && !sPlayRecKey.isEmpty()) return sPlayRecKey;
        return recTabKey(sPlayRecSrc, Math.max(0, sPlayRecTab));
    }

    private static int recTabOfKey(int src, String key, String pinId) {
        if (key == null || key.isEmpty()) return 0;
        if (key.startsWith("pin")) {
            final String pin = sRecPin.get(src);
            if (pin != null && !pin.isEmpty()) return 0;
            return 0;
        }
        if (key.startsWith("t")) {
            int k = parseInt(key.substring(1));
            final String pin = sRecPin.get(src);
            return (pin != null && !pin.isEmpty()) ? k + 1 : k;
        }
        return 0;
    }

    /** 把恢复出来的队列归属写回推荐上下文（不改用户当前浏览页！）。 */
    private static void bindRestoredQueueContext() {
        if (sPlayRecSrc < 0 || sPlayRecSrc == 3) { sPlayRecKey = ""; sPlayRecPinId = ""; return; }
        if (sPlayRecKey == null || sPlayRecKey.isEmpty()) sPlayRecKey = recTabKey(sPlayRecSrc, sPlayRecTab);
        // 仅当该队列对应的置顶 id 当前恰好没置顶且是用户没取消的情况，不强行改用户浏览页签；
        // 队列按身份键存好即可，appendMoreAsync 用 sPlayRecKey 拉续接歌。
    }

    /** sTick 每 60 秒跨天检测：跨天清当天缓存、清置顶、整份刷新当前推荐。 */
    private static void tickTodayDayChange() {
        final String today = todayKey();
        if (sTodayDateStr.isEmpty()) { sTodayDateStr = today; return; }
        if (sTodayDateStr.equals(today)) return;
        favLog("today cross-day refresh old=" + sTodayDateStr + " new=" + today);
        sTodayDateStr = today;
        sTodayMem.clear();
        sTodayPinId.clear();
        sRecPin.clear();
        // 当天推荐的播放队列在跨天时若正在播，不打断当前正在播的歌；下次读 queue.txt 时已按日期作废。
        if (sSource != 3) {
            final int rt = defaultRecTab(sSource);
            sRecTabBySrc[sSource] = rt;
            if (sPrefs != null) sPrefs.edit().putInt("rectab_" + sSource, rt).apply();
            UiShell.setRecTabs(recTabsForSource(sSource), rt);
            if (sTab == 1) {
                loadRecTabAsync(sSource, rt);
            }
        }
    }

    /** 切回该今日页签后把正在播的歌滚进可视区（只有它在该歌单里才滚，不强行把别的页签歌塞进来）。 */
    private static void scrollToCurrentIfInToday(int src, int tab) {
        if (src == 3 || sTab != 1 || sQueueView || sRecMore) return;
        final String key = recTabKey(src, tab);
        final Page pg = todayMemOf(src, key);
        if (sIndex < 0 || sIndex >= P.size()) return;
        final String cur = P.get(sIndex);
        if (cur == null || cur.isEmpty()) return;
        int row = -1;
        for (int i = 0; i < pg.p.size(); i++) {
            if (cur.equals(pg.p.get(i))) { row = i; break; }
        }
        if (row < 0) return;
        if (screenShowsToday(src, key)) UiShell.setRowPlaying(row);
        try { UiShell.scrollToPlayingRow(); } catch (Throwable ignored) {}
    }

    /** 当前播放曲目在「当前显示列表」里的行号（-1 = 不在这个列表里）。 */
    private static int rowPlayingIndex() {
        if (sQueueView) return -1;
        if (sIndex < 0 || sIndex >= P.size()) return -1;
        final String cur = P.get(sIndex);
        if (cur == null || cur.isEmpty()) return -1;
        for (int i = 0; i < DP.size(); i++) {
            final String d = DP.get(i);
            if (d != null && d.equals(cur)) return i;
        }
        return -1;
    }

    private static void pushList() {
        // 6.5.13：列表推一次就批量刷一次收藏集（30s TTL 限流，不会刷屏）
        refreshFavSetAsync(sQueueView ? sQueueSource : sSource);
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
                if (ts >= 0 && ts <= 6) { fsrc = ts; fid = fid.substring(3); }
            }
            favs.append(sFavIds.contains(fsrc + ":" + fid) ? '1' : '0');
        }
        UiShell.setRowFavs(favs.toString());
        UiShell.setRowPlaying(rowPlayingIndex());
    }

    private static void updateControls() {
        UiShell.setControls(0, sLoop ? 1 : 0, sVolume, sPlayMode,
                sAutoPlay ? 1 : 0, sContinue ? 1 : 0, sSource, sAlpha,
                sQueueView ? 1 : 0, sReverb ? 1 : 0, sUpload ? 1 : 0,
                sMiniOff ? 1 : 0, sEnglish ? 1 : 0);
        saveQueue();
        pushPlaylistSheet();
        try { UiShell.setFavPosLabel(favTargetLabel(sSource)); } catch (Throwable ignored) {}
    }

    /** 播放列表滑层的行（“标题 — 艺术家 · 专辑”），与左栏余量无关。6.5.20 */
    private static final String EM_DASH = " " + (char) 0x2014 + " ";

    private static void pushPlaylistSheet() {
        final int n = T.size();
        final String[] rows = new String[n];
        for (int i = 0; i < n; i++) {
            final String t = T.get(i) == null ? "" : T.get(i);
            final String a = i < A.size() && A.get(i) != null ? A.get(i) : "";
            final String b = i < B.size() && B.get(i) != null ? B.get(i) : "";
            final StringBuilder sb = new StringBuilder(t);
            if (!a.isEmpty()) sb.append(EM_DASH).append(a);
            if (!b.isEmpty()) sb.append(" · ").append(b);
            rows[i] = sb.toString();
        }
        UiShell.setPlaylistSheet(rows, sIndex);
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
        try { UiShell.setRowPlaying(rowPlayingIndex()); } catch (Throwable ignored) {}
        saveQueue();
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
            if (src == 0 || src == 1 || src == 2 || src == 4 || src == 5 || src == 6) {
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
            // 6.5.95：SAF 目录里的歌是 content:// URI，MediaPlayer 要用带 Context 的 setDataSource
            if (path != null && path.startsWith("content://")) {
                mp.setDataSource(sActivity, Uri.parse(path));
            } else {
                mp.setDataSource(path);
            }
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
            if (ts >= 0 && ts <= 6) {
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
        } else if (t.src == 6) {
            // 6.5.88：YouTube 命名队列条目补封面
            try {
                rememberCover(6, t.locator, "https://i.ytimg.com/vi/" + t.locator + "/hqdefault.jpg");
                final String norm = sCoverUrls.get(6 + "|" + t.locator);
                if (norm != null && !norm.isEmpty()) t.cover = norm;
            } catch (Throwable ignored) {}
        } else if (t.src == 5) {
            // 6.5.88：Spotify 命名队列条目补 歌名/歌手/专辑/封面
            try {
                final JSONObject tr = new JSONObject(http("GET",
                        "https://api.spotify.com/v1/tracks/" + t.locator,
                        "Authorization: Bearer " + spToken() + "\nUser-Agent: " + ua(), null));
                final String sn = tr.optString("name", "");
                if (!sn.isEmpty()) t.title = sn;
                final JSONArray ars = tr.optJSONArray("artists");
                if (ars != null && ars.length() > 0) {
                    final JSONObject a0 = ars.optJSONObject(0);
                    if (a0 != null) {
                        final String an2 = a0.optString("name", "");
                        if (!an2.isEmpty()) t.artist = an2;
                    }
                }
                final JSONObject al = tr.optJSONObject("album");
                if (al != null) {
                    final String an = al.optString("name", "");
                    if (!an.isEmpty()) t.album = an;
                    final JSONArray imgs = al.optJSONArray("images");
                    final JSONObject im = imgs != null && imgs.length() > 0 ? imgs.optJSONObject(0) : null;
                    final String cu = im == null ? "" : im.optString("url", "");
                    if (!cu.isEmpty()) {
                        rememberCover(5, t.locator, cu);
                        final String norm = sCoverUrls.get(5 + "|" + t.locator);
                        if (norm != null && !norm.isEmpty()) t.cover = norm;
                    }
                }
            } catch (Throwable ignored) {}
        }
        t.resolved = true;
    }

    // ── 收藏写入服务器（按曲目自己的源；本地源没有账号收藏）──
    // ── 6.5.16：收藏位置（每个源一个目标歌单 id；"" = 默认「我喜欢」）──
    private static final String[] sFavTarget = new String[7];
    /** 收藏位置歌单名（与 sFavTarget 平行，只用于回显）；空 = 我喜欢。6.5.20 */
    private static final String[] sFavTargetName = new String[7];
    private static int favTargetIdx = 0;

    private static String favTarget(int src) {
        if (src < 0 || src > 6) return "";
        final String t = sFavTarget[src];
        return t == null ? "" : t;
    }

    private static final java.util.ArrayList<String> sFavPickNames = new java.util.ArrayList<>();
    private static final java.util.ArrayList<String> sFavPickIds = new java.util.ArrayList<>();
    private static final java.util.HashMap<Integer, java.util.HashSet<String>> sFavSet =
            new java.util.HashMap<>();
    private static final java.util.HashMap<Integer, Long> sFavSetAt = new java.util.HashMap<>();

    /** 6.7.42：默认喜欢位置统一判定（空串与真实默认 id 等价，兼容旧 prefs）。 */
    private static boolean isDefaultFavTarget(int src, String tg) {
        if (tg == null || tg.isEmpty()) return true;
        try {
            if (src == 0 || src == 1) {
                final String def = kgDefaultListId(src);
                return def != null && !def.isEmpty() && def.equals(kgNumericListId(src, tg));
            }
            if (src == 2) {
                final String def = neDefaultListId();
                return def != null && !def.isEmpty() && def.equals(tg);
            }
            if (src == 4) return "201".equals(tg) || "201:0".equals(tg) || "201:201".equals(tg);
            if (src == 5) return "collection".equals(tg);
            if (src == 6) return "VLLM".equals(tg);
        } catch (Throwable ignored) {}
        return false;
    }

    private static final String[] sDefaultFavLabel = {
            "我喜欢", "我喜欢", "我喜欢", "我喜欢", "我喜欢", "我喜欢", "喜欢的音乐"
    };

    private static String defaultFavLabel(int src) {
        if (src < 0 || src > 6) return "我喜欢";
        final String d = sDefaultFavLabel[src];
        return (d == null || d.isEmpty()) ? "我喜欢" : d;
    }

    private static String favTargetLabel(int src) {
        if (src < 0 || src > 6) return "我喜欢";
        if (isDefaultFavTarget(src, favTarget(src))) return defaultFavLabel(src);
        final String nm = sFavTargetName[src];
        if (nm != null && !nm.isEmpty()) return nm;
        return defaultFavLabel(src);
    }

    private static final java.util.concurrent.atomic.AtomicInteger sFavPickSeq =
            new java.util.concurrent.atomic.AtomicInteger(0);

    /** 点「收藏位置」：拉该源可写自建歌单目录（第 0 项唯一「我喜欢」），交给 UI 弹选择层。 */
    private static void favPosPickAsync() {
        final int src = sSource;
        final int seq = sFavPickSeq.incrementAndGet();
        sFavPickNames.clear();
        sFavPickIds.clear();
        if (src == 3) { UiShell.setFavPickError("本地音乐无收藏歌单，请用「本地目录」管理"); return; }
        if (src < 0 || src > 6) { UiShell.setFavPickError("当前音源不支持收藏位置"); return; }
        if (!loggedIn(src)) {
            UiShell.setFavPickError(name(src) + " 尚未登录，请先登录账号");
            return;
        }
        // 打开新列表时保留弹窗加载态（UI 本地已置空列表），后台拉完再推结果或明确错误。
        new Thread(new Runnable() { @Override public void run() {
            final java.util.ArrayList<String> names = new java.util.ArrayList<>();
            final java.util.ArrayList<String> ids = new java.util.ArrayList<>();
            String err = "";
            try {
                String defId = "";
                String[][] pls = null;
                if (src == 2) {
                    defId = neDefaultListId();
                    pls = neOwnPlaylists();
                } else if (src == 0 || src == 1) {
                    defId = kgDefaultListId(src);
                    pls = kgFavTargetPlaylists(src);
                } else if (src == 4) {
                    defId = "201";
                    pls = qqFavTargetPlaylists();
                } else if (src == 6) {
                    defId = "VLLM";
                    pls = ytOwnPlaylists();
                } else if (src == 5) {
                    defId = "collection";
                    pls = spPlaylists();
                }
                if (pls == null) {
                    err = "歌单列表拉取失败（请检查网络后重试）";
                } else {
                    // 默认喜欢放且只放第 0 项；名字与「收藏」页里的真实名称保持一致（不再叫「我喜欢」却在库里叫别的）
                    if (defId != null && !defId.isEmpty()) {
                        String dl = defaultFavLabel(src);
                        for (String[] pl0 : pls) {
                            if (pl0 != null && pl0.length >= 2 && pl0[0] != null
                                    && isDefaultFavTarget(src, pl0[1])) {
                                dl = pl0[0];
                                break;
                            }
                        }
                        if (dl != null && !dl.isEmpty()) sDefaultFavLabel[src] = dl;
                        dl = defaultFavLabel(src);
                        names.add(dl); ids.add(defId);
                        if (isDefaultFavTarget(src, favTarget(src))) {
                            try { UiShell.setFavPosLabel(dl); } catch (Throwable ignored) {}
                        }
                    }
                    final java.util.HashSet<String> seen = new java.util.HashSet<>();
                    if (!defId.isEmpty()) seen.add(defId);
                    for (String[] pl : pls) {
                        if (pl == null || pl.length < 2 || pl[1] == null) continue;
                        String pid = pl[1].trim();
                        String nm = pl[0] == null ? "" : pl[0].trim();
                        if (pid.isEmpty() || nm.isEmpty()) continue;
                        // 归一化后排除默认喜欢本身，防两个「我喜欢」
                        String normId = pid;
                        if (src == 0 || src == 1) {
                            String num = kgNumericListId(src, pid);
                            if (defId.isEmpty() || defId.equals(num)) continue;
                            normId = num;
                            if (!normId.isEmpty()) pid = normId;
                        } else if (src == 4) {
                            if ("201".equals(pid) || pid.startsWith("201:")) continue;
                        } else {
                            if (isDefaultFavTarget(src, pid)) continue;
                        }
                        if (!seen.add(pid)) continue;
                        names.add(nm); ids.add(pid);
                    }
                    if (names.isEmpty()) err = "没有可写入的自建歌单（可先创建一个歌单）";
                }
            } catch (Throwable t) {
                favLog("favPosPick ERR src=" + src + " " + t);
                err = "歌单加载出错：" + String.valueOf(t.getMessage());
            }
            final String ferr = err;
            final String[] arr = names.toArray(new String[0]);
            // 高亮计算放后台线程（默认喜欢判断、gid 归一化可能触发网络解析，绝不放主线程）
            int cur = -1;
            if (ferr.isEmpty() && !ids.isEmpty()) {
                String curTg = favTarget(src);
                if (isDefaultFavTarget(src, curTg)) {
                    curTg = ids.get(0);
                } else if (src == 0 || src == 1) {
                    String num = kgNumericListId(src, curTg);
                    if (!num.isEmpty()) curTg = num;
                }
                cur = ids.indexOf(curTg);
            }
            final int fcur = cur;
            sMain.post(new Runnable() { @Override public void run() {
                // 序号不匹配说明用户又重开/重试了弹窗，旧结果直接丢弃。
                if (seq != sFavPickSeq.get()) return;
                sFavPickNames.clear(); sFavPickNames.addAll(names);
                sFavPickIds.clear(); sFavPickIds.addAll(ids);
                if (!ferr.isEmpty()) {
                    UiShell.setFavPickError(ferr);
                    return;
                }
                UiShell.setFavPick(arr, fcur);
            }});
        }}).start();
    }

    private static void favPosSet(int idx) {
        final int src = sSource;
        if (idx < 0 || idx >= sFavPickIds.size()) return;
        if (src < 0 || src > 6) return;
        sFavTarget[src] = sFavPickIds.get(idx);
        sFavTargetName[src] = sFavPickNames.get(idx);
        saveUiConfig();
        UiShell.setFavPosLabel(favTargetLabel(src));
        toast("收藏位置：" + favTargetLabel(src));
        // 6.7.42（规则 A）：换收藏位置立即清空旧位置遗留的爱心与本地保护标记，
        // 拉新位置收藏集并单独确认当前播放曲是否在新歌单里。
        sFavSetAt.remove(src);
        sFavSet.remove(src);
        sFavQueriedKey = "";
        final String pre = src + ":";
        for (java.util.Iterator<String> it = sFavLocalAt.keySet().iterator(); it.hasNext();) {
            String k = it.next();
            if (k != null && k.startsWith(pre)) it.remove();
        }
        for (java.util.Iterator<String> it = sFavIds.iterator(); it.hasNext();) {
            String k = it.next();
            if (k != null && k.startsWith(pre)) it.remove();
        }
        invalidateFavTargetCaches(src);
        refreshFavSetAsync(src);
        final String pid = sPlayId;
        final int psrc = sPlaySrc;
        if (pid != null && !pid.isEmpty() && psrc == src) {
            new Thread(new Runnable() { @Override public void run() {
                boolean f = false;
                try { f = isFavOnTarget(src, pid); } catch (Throwable ignored) {}
                final boolean ff = f;
                sMain.post(new Runnable() { @Override public void run() {
                    if (src == sPlaySrc && pid.equals(sPlayId)) UiShell.setFavorited(ff);
                }});
            }}).start();
        }
    }

    private static void favPosCycle() {
        final int src = sSource;
        if (src == 3) { toast("本地音乐没有收藏歌单"); return; }
        if (src == 4) { toast("QQ 暂只支持收藏到『我喜欢』"); return; }
        if (src == 5 || src == 6) { toast("当前音源暂不支持切换收藏位置"); return; }
        new Thread(new Runnable() { @Override public void run() {
            final java.util.ArrayList<String> names = new java.util.ArrayList<>();
            final java.util.ArrayList<String> ids = new java.util.ArrayList<>();
            names.add("我喜欢"); ids.add("");
            try {
                String[][] pls = null;
                if (src == 2) pls = nePlaylists();
                else if (src == 0 || src == 1) pls = kgPlaylists();
                else if (src == 4) pls = qqPlaylists();
                if (pls != null) {
                    for (String[] pl : pls) {
                        if (pl == null || pl.length < 2 || pl[1] == null) continue;
                        if (pl[1].isEmpty() || "201".equals(pl[1])) continue;
                        names.add(pl[0]); ids.add(pl[1]);
                    }
                }
            } catch (Throwable ignored) {}
            final String cur = favTarget(src);
            int at = ids.indexOf(cur);
            final int next = (at + 1) % ids.size();
            final String nid = ids.get(next), nn = names.get(next);
            sMain.post(new Runnable() { @Override public void run() {
                sFavTarget[src] = nid;
                saveUiConfig();
                toast("收藏位置 → " + nn);
            }});
        }}).start();
    }

    private static final String[] sKgDefListId = new String[2];
    private static final long[] sKgDefListIdAt = new long[2];
    private static final String[] sNeDefListId = new String[1];
    private static long sNeDefListIdAt = 0L;
    private static final java.util.HashMap<String, JSONArray> sKgTrackCache = new java.util.HashMap<>();
    private static final java.util.HashMap<String, Long> sKgTrackCacheAt = new java.util.HashMap<>();
    private static final java.util.HashMap<String, java.util.HashSet<String>> sNePlIdsCache =
            new java.util.HashMap<>();
    private static final java.util.HashMap<String, Long> sNePlIdsCacheAt = new java.util.HashMap<>();

    /** 清掉目标歌单相关缓存，保证写完回读读到的是最新数据。 */
    private static void invalidateFavTargetCaches(int src) {
        sFavSetAt.remove(src);
        if (src == 0 || src == 1) {
            synchronized (sKgTrackCache) {
                sKgTrackCache.clear(); sKgTrackCacheAt.clear();
            }
        } else if (src == 2) {
            synchronized (sNePlIdsCache) {
                sNePlIdsCache.clear(); sNePlIdsCacheAt.clear();
            }
        } else if (src == 5) {
            sSpPlCache.clear(); sSpPlCacheAt.clear();
        } else if (src == 6) {
            sYtFavCache = null;
            synchronized (sYtPlCache) { sYtPlCache.clear(); sYtPlCacheAt.clear(); }
        }
    }

    private static String kgDefaultListId(int src) {
        final int idx = (src == 1) ? 1 : 0;
        final long now = System.currentTimeMillis();
        if (sKgDefListId[idx] != null && now - sKgDefListIdAt[idx] < 60000L) return sKgDefListId[idx];
        String id = kgFavListId(src);
        if (id != null) {
            id = kgNumericListId(src, id);
            if (id != null && !id.isEmpty()) {
                sKgDefListId[idx] = id; sKgDefListIdAt[idx] = now;
                return id;
            }
        }
        return sKgDefListId[idx] != null ? sKgDefListId[idx] : "";
    }

    private static String neDefaultListId() {
        final long now = System.currentTimeMillis();
        if (sNeDefListId[0] != null && now - sNeDefListIdAt < 60000L) return sNeDefListId[0];
        final String id = neFavListId();
        if (id != null && !id.isEmpty()) { sNeDefListId[0] = id; sNeDefListIdAt = now; return id; }
        return sNeDefListId[0] != null ? sNeDefListId[0] : "";
    }

    /** 目标位置对应的网易云歌单 id。 */
    private static String neTargetListId() {
        final String tg = favTarget(2);
        if (isDefaultFavTarget(2, tg)) return neDefaultListId();
        return tg;
    }

    /** 目标位置对应的酷狗数字 listid（写入、删除、查曲目全用数字 listid）。 */
    private static String kgTargetListId(int src) {
        final String tg = favTarget(src);
        if (isDefaultFavTarget(src, tg)) return kgDefaultListId(src);
        final String num = kgNumericListId(src, tg);
        return num.isEmpty() ? tg : num;
    }

    /** 把 kg 的 gid / collection_... / 数字 id 统一解析成数字 listid。 */
    private static String kgNumericListId(int src, String idOrGid) {
        if (idOrGid == null || idOrGid.isEmpty()) return "";
        boolean digits = true;
        for (int i = 0; i < idOrGid.length(); i++) if (!Character.isDigit(idOrGid.charAt(i))) { digits = false; break; }
        if (digits) return idOrGid;
        synchronized (sKgListidByGid) {
            final String mapped = sKgListidByGid.get(idOrGid);
            if (mapped != null && !mapped.isEmpty()) return mapped;
        }
        // 映射表还没有（例如重启后直接用了旧 prefs 里的 gid）：拉一次 get_all_list 建映射再查
        try {
            kgFavTargetPlaylists(src);   // 顺带把 gid -> listid 映射全部填好
            synchronized (sKgListidByGid) {
                final String mapped = sKgListidByGid.get(idOrGid);
                if (mapped != null && !mapped.isEmpty()) return mapped;
            }
        } catch (Throwable t) { favLog("kgNumericListId resolve ERR " + t); }
        return "";
    }

    private static String neFavListId() {
        try {
            long uid = 0;
            try { uid = neUid(); } catch (Throwable ignored) {}
            if (uid <= 0) return "";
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

    /** 拉一个网易云歌单的曲目 id 集（15 秒缓存，写入后缓存失效）。 */
    private static java.util.HashSet<String> nePlaylistIdSet(String pid) {
        if (pid == null || pid.isEmpty()) return null;
        final long now = System.currentTimeMillis();
        synchronized (sNePlIdsCache) {
            final Long at = sNePlIdsCacheAt.get(pid);
            if (at != null && now - at.longValue() < 15000L && sNePlIdsCache.containsKey(pid)) {
                return sNePlIdsCache.get(pid);
            }
        }
        try {
            java.util.HashSet<String> set = new java.util.HashSet<>();
            for (int page = 0; page < 4; page++) {
                final JSONObject j = new JSONObject(http("GET",
                        "https://music.163.com/api/v6/playlist/detail?id=" + pid + "&n=1000&s=0&offset=" + (page * 1000),
                        neH(), null));
                final JSONObject pl = j.optJSONObject("playlist");
                if (pl == null) return set.isEmpty() && page == 0 ? null : set;
                final JSONArray ids = pl.optJSONArray("trackIds");
                if (ids != null) {
                    for (int i = 0; i < ids.length(); i++) {
                        final JSONObject o = ids.optJSONObject(i);
                        if (o != null) set.add(String.valueOf(o.optLong("id")));
                    }
                }
                final JSONArray tr = pl.optJSONArray("tracks");
                if (tr != null) {
                    for (int i = 0; i < tr.length(); i++) {
                        final JSONObject o = tr.optJSONObject(i);
                        if (o != null) set.add(String.valueOf(o.optLong("id")));
                    }
                }
                if (tr == null || tr.length() < 1000) break;
            }
            synchronized (sNePlIdsCache) { sNePlIdsCache.put(pid, set); sNePlIdsCacheAt.put(pid, now); }
            return set;
        } catch (Throwable t) {
            favLog("nePlaylistIdSet ERR pid=" + pid + " " + t);
            return null;
        }
    }

    private static boolean neIsFav(String id) {
        final String pid = neTargetListId();
        if (pid.isEmpty() || id == null || id.isEmpty()) return false;
        final java.util.HashSet<String> set = nePlaylistIdSet(pid);
        return set != null && set.contains(id);
    }

    private static boolean neSetFav(String id, boolean like) {
        // 6.7.42：默认「我喜欢的音乐」或自选自建歌单统一走 manipulate/tracks，回读也查同一个 pid。
        try {
            final String pid = neTargetListId();
            if (pid.isEmpty()) { favLog("neSetFav no target pid"); return false; }
            final String csrf = ckGet(sNECookie, "__csrf");
            final String body = "op=" + (like ? "add" : "del") + "&pid=" + pid
                    + "&trackIds=" + java.net.URLEncoder.encode("[" + id + "]", "UTF-8")
                    + "&csrf_token=" + java.net.URLEncoder.encode(csrf, "UTF-8");
            final JSONObject j = new JSONObject(http("POST",
                    "https://music.163.com/api/playlist/manipulate/tracks",
                    neH() + "\\nContent-Type: application/x-www-form-urlencoded", body));
            final int code = j.optInt("code", -1);
            favLog("neSetFav pid=" + pid + " like=" + like + " code=" + code + " msg=" + j.optString("message", ""));
            return code == 200;
        } catch (Throwable t) {
            favLog("neSetFav ERR " + t);
            return false;
        }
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
                    if (name.contains("喜欢") || it.optInt("is_def", 0) == 2) {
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
        if (listId == null || listId.isEmpty()) return null;
        final String numId = kgNumericListId(src, listId);
        final String effId = numId.isEmpty() ? listId : numId;
        final String ck = src + ":" + effId;
        final long now = System.currentTimeMillis();
        synchronized (sKgTrackCache) {
            final Long at = sKgTrackCacheAt.get(ck);
            if (at != null && now - at.longValue() < 15000L) {
                final JSONArray c = sKgTrackCache.get(ck);
                if (c != null || sKgTrackCache.containsKey(ck)) return c;
            }
        }
        try {
            final String token = kgTokenFor(src);
            final String uid = kgUidFor(src);
            if (token.isEmpty()) return null;
            final TreeMap<String, String> p = kgParams(src == 0 ? 3116 : 1005,
                    src == 0 ? 11440 : 20489);
            p.put("token", token);
            p.put("userid", uid);
            p.put("plat", "1");
            final Object lidObj = effId.matches("\\d+") ? Long.valueOf(Long.parseLong(effId)) : effId;
            JSONArray all = null;
            for (int page = 1; page <= 5; page++) {
                final JSONObject body = new JSONObject();
                body.put("listid", lidObj);
                body.put("userid", parseInt(uid));
                body.put("type", 0);
                body.put("page", page);
                body.put("pagesize", 300);
                body.put("area_code", 1);
                body.put("allplatform", 1);
                body.put("show_cover", 1);
                body.put("token", token);
                final JSONObject j = new JSONObject(kgRequest(src, "POST",
                        "/v4/get_list_all_file_v3", p, body.toString(),
                        "cloudlist.service.kugou.com"));
                final JSONObject data = j.optJSONObject("data");
                final JSONArray arr = firstArray(data, "info", "songs", "list");
                if (arr == null || arr.length() == 0) break;
                if (all == null) all = new JSONArray();
                for (int i = 0; i < arr.length(); i++) {
                    final Object o = arr.opt(i);
                    if (o != null) all.put(o);
                }
                if (arr.length() < 300) break;
            }
            final JSONArray ret = all != null ? all : new JSONArray();
            synchronized (sKgTrackCache) { sKgTrackCache.put(ck, ret); sKgTrackCacheAt.put(ck, now); }
            return ret;
        } catch (Throwable t) {
            favLog("kgFavTracks ERR listid=" + effId + " " + t);
            return null;
        }
    }

    private static String kgFavFileId(int src, String listId, String hash) {
        try {
            final JSONArray list = kgFavTracks(src, listId);
            if (list == null) return "";
            for (int i = 0; i < list.length(); i++) {
                final JSONObject s = list.optJSONObject(i);
                if (s == null) continue;
                final String h = val(s, "hash");
                final String fh = val(s, "filehash");
                if (h.equalsIgnoreCase(hash) || fh.equalsIgnoreCase(hash)) {
                    String fid = val(s, "fileid");
                    if (fid.isEmpty()) fid = val(s, "file_id");
                    return fid;
                }
            }
        } catch (Throwable ignored) {}
        return "";
    }

    /** 写请求通用状态解析：status=1 或 errcode/error_code=0 视为成功，并把响应码写日志。 */
    private static boolean kgWriteOk(JSONObject j, String apiTag, int src, String listId) {
        int st = j.optInt("status", -1);
        if (st != 1) {
            final JSONObject d = j.optJSONObject("data");
            if (d != null) st = d.optInt("status", st);
        }
        int ec = j.optInt("errcode", j.optInt("error_code", -999));
        if (st != 1 && ec == 0) st = 1;
        if (st != 1) {
            String raw = j.toString();
            if (raw.length() > 320) raw = raw.substring(0, 320);
            favLog(apiTag + " FAIL src=" + src + " listid=" + listId + " st=" + st + " ec=" + ec + " raw=" + raw);
            return false;
        }
        favLog(apiTag + " OK src=" + src + " listid=" + listId);
        return true;
    }

    private static boolean kgSetFav(int src, String hash, boolean like) {
        try {
            // 6.7.42：写接口一律用数字 listid（以前把 collection_... gid 直接塞进 listid 导致必失败）。
            final String listId = kgTargetListId(src);
            if (listId.isEmpty() || hash == null || hash.isEmpty()) {
                favLog("kgSetFav empty target listId=" + listId + " hash=" + hash);
                return false;
            }
            final String token = kgTokenFor(src);
            final String uid = kgUidFor(src);
            final TreeMap<String, String> p = kgParams(src == 0 ? 3116 : 1005,
                    src == 0 ? 11440 : 20489);
            p.put("token", token);
            p.put("userid", uid);
            p.put("last_time", String.valueOf(System.currentTimeMillis() / 1000L));
            p.put("last_area", "gztx");
            final Object lidObj = listId.matches("\\d+") ? Long.valueOf(Long.parseLong(listId)) : listId;
            boolean ok = false;
            if (like) {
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
                body.put("listid", lidObj);
                body.put("list_ver", 0);
                body.put("type", 0);
                body.put("slow_upload", 1);
                body.put("scene", "false;null");
                body.put("data", data);
                final JSONObject j = new JSONObject(kgRequest(src, "POST",
                        "/cloudlist.service/v6/add_song", p, body.toString(), ""));
                ok = kgWriteOk(j, "kgAdd", src, listId);
            } else {
                final String fileId = kgFavFileId(src, listId, hash);
                if (fileId.isEmpty()) {
                    // 目标歌单里本来就没有这首 = 已经处于未收藏状态，取消视为成功
                    invalidateFavTargetCaches(src);
                    return !kgIsFav(src, hash);
                }
                final JSONObject item = new JSONObject();
                item.put("fileid", parseInt(fileId));
                final JSONArray data = new JSONArray();
                data.put(item);
                final JSONObject body = new JSONObject();
                body.put("userid", parseInt(uid));
                body.put("token", token);
                body.put("listid", lidObj);
                body.put("list_ver", 0);
                body.put("type", 0);
                body.put("data", data);
                final JSONObject j = new JSONObject(kgRequest(src, "POST",
                        "/v4/delete_songs", p, body.toString(),
                        "cloudlist.service.kugou.com"));
                ok = kgWriteOk(j, "kgDel", src, listId);
            }
            invalidateFavTargetCaches(src);
            return ok;
        } catch (Throwable t) {
            favLog("kgSetFav ERR src=" + src + " like=" + like + " " + t);
            invalidateFavTargetCaches(src);
            return false;
        }
    }

    private static boolean kgIsFav(int src, String hash) {
        if (hash == null || hash.isEmpty()) return false;
        // 6.7.42：按当前收藏位置的目标歌单查询（原来写死查默认「我喜欢」导致回读永远对不上）。
        final String listId = kgTargetListId(src);
        if (listId.isEmpty()) return false;
        final JSONArray list = kgFavTracks(src, listId);
        if (list == null) return false;
        for (int i = 0; i < list.length(); i++) {
            final JSONObject s = list.optJSONObject(i);
            if (s == null) continue;
            final String h = val(s, "hash");
            final String fh = val(s, "filehash");
            if (h.equalsIgnoreCase(hash) || fh.equalsIgnoreCase(hash)) return true;
        }
        return false;
    }

    /** 6.7.42：收藏位置专用的酷狗自建歌单列表 —— 只列 type=0 自建歌单，id 直接给数字 listid。 */
    private static String[][] kgFavTargetPlaylists(int src) throws Exception {
        final String token = kgTokenFor(src);
        final String uid = kgUidFor(src);
        if (token.isEmpty()) return null;
        final TreeMap<String, String> p = kgParams(src == 0 ? 3116 : 1005,
                src == 0 ? 11440 : 20489);
        p.put("token", token);
        p.put("userid", uid);
        p.put("plat", "1");
        final String body = "{\"userid\":" + (uid.isEmpty() ? "0" : uid) + ",\"token\":\"" + esc(token)
                + "\",\"total_ver\":979,\"type\":2,\"page\":1,\"pagesize\":100}";
        final JSONObject j = new JSONObject(kgRequest(src, "POST", "/v7/get_all_list", p, body,
                "cloudlist.service.kugou.com"));
        final JSONObject data = j.optJSONObject("data");
        final JSONArray list = firstArray(data, "info", "list", "cloud_list");
        final java.util.ArrayList<String[]> out = new java.util.ArrayList<>();
        if (list == null) return out.toArray(new String[0][]);
        for (int i = 0; i < list.length(); i++) {
            final JSONObject it = list.optJSONObject(i);
            if (it == null) continue;
            final String lid = val(it, "listid");
            final String gc = val(it, "global_collection_id");
            final String cgid = val(it, "list_create_gid");
            if (!lid.isEmpty()) {
                synchronized (sKgListidByGid) {
                    sKgListidByGid.put(lid, lid);
                    if (!gc.isEmpty()) sKgListidByGid.put(gc, lid);
                    if (!cgid.isEmpty()) sKgListidByGid.put(cgid, lid);
                }
            }
            // 与 md3Music 对齐：type=1 为订阅他人歌单（写不进），source=2 为收藏专辑；is_def==2 是默认喜欢
            final int type = it.optInt("type", 0);
            final int source = it.optInt("source", 0);
            final int isDef = it.optInt("is_def", 0);
            String name = val(it, "name");
            if (name.isEmpty()) name = val(it, "listname");
            if (name.isEmpty()) name = val(it, "title");
            favLog("kgFavPl name=" + name + " type=" + type + " source=" + source + " is_def=" + isDef + " listid=" + lid);
            if (type == 1 || source == 2 || isDef == 2) continue;
            if (name.isEmpty() || lid.isEmpty()) continue;
            out.add(new String[]{name, lid});
        }
        return out.toArray(new String[0][]);
    }

    private static final int[] QQ_SIGN_SCRAMBLE = {89, 39, 179, 150, 218, 82, 58, 252, 177, 52,
            186, 123, 120, 64, 242, 133, 143, 161, 121, 179};
    private static final int[] QQ_SIGN_P1 = {23, 14, 6, 36, 16, 7, 19};
    private static final int[] QQ_SIGN_P2 = {16, 1, 32, 12, 19, 27, 8, 5};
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
        // 6.7.42：默认位置用 IsSongFanByMid（快且准），非默认位置查目标歌单。
        final String tg = favTarget(4);
        if (!isDefaultFavTarget(4, tg)) return qqPlaylistContainsMid(tg, mid);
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
            if (fan != null && fan.has(mid)) return fan.optBoolean(mid, false);
            return qqIsFavByList(mid);
        } catch (Throwable t) {
            return qqIsFavByList(mid);
        }
    }

    /** 兜底：查默认「我喜欢」(dirid 201) 歌单里有没有这首。 */
    private static boolean qqIsFavByList(String mid) {
        return qqPlaylistContainsMid("201", mid);
    }

    private static final java.util.HashMap<String, Integer> sQqDirByTid = new java.util.HashMap<>();
    private static final java.util.HashMap<String, Integer> sQqSongTypeCache = new java.util.HashMap<>();

    /** 把 QQ 收藏位置 target 解析成 [dirId, tid]；默认喜欢是 [201, 0]，自建歌单是 [dirId, tid]。 */
    private static int[] qqTargetDirTid(String tg) {
        if (tg == null || tg.isEmpty() || "201".equals(tg)) return new int[]{201, 0};
        int colon = tg.indexOf(':');
        if (colon > 0) {
            int dir = parseInt(tg.substring(0, colon));
            int tid = parseInt(tg.substring(colon + 1));
            if (tid > 0) return new int[]{dir, tid};
        }
        // 旧 prefs 里可能只存了 dissid/tid：解析它的真实 dirId
        final int tid = parseInt(tg);
        if (tid > 0) {
            final int dir = qqResolveDirId(tid);
            if (dir > 0) return new int[]{dir, tid};
            // 有 tid 但 dirId 暂缺时，dirid=0 + disstid 读详情也能读
            return new int[]{0, tid};
        }
        return new int[]{201, 0};
    }

    /** 通过 CgiGetDiss 的 dirinfo.dirId 反查歌单目录 id（带缓存）。 */
    private static int qqResolveDirId(int tid) {
        if (tid <= 0) return 0;
        synchronized (sQqDirByTid) {
            final Integer v = sQqDirByTid.get(String.valueOf(tid));
            if (v != null && v.intValue() > 0) return v.intValue();
        }
        try {
            final JSONObject data = qqPostMusicu("music.srfDissInfo.DissInfo", "CgiGetDiss",
                    new JSONObject().put("disstid", tid).put("dirid", 0)
                            .put("tag", false).put("song_begin", 0).put("song_num", 1)
                            .put("userinfo", false).put("orderlist", false).put("onlysonglist", true));
            final JSONObject di = data.optJSONObject("dirinfo");
            int dir = 0;
            if (di != null) {
                dir = parseInt(val(di, "dirId"));
                if (dir <= 0) dir = parseInt(val(di, "dirid"));
            }
            if (dir <= 0) {
                favLog("qqResolveDirId miss tid=" + tid + " outer=" + data.optInt("outer_code", 0)
                        + " keys=" + data.names());
            }
            if (dir > 0) {
                synchronized (sQqDirByTid) { sQqDirByTid.put(String.valueOf(tid), Integer.valueOf(dir)); }
                favLog("qqResolveDirId tid=" + tid + " -> dirId=" + dir);
            }
            return dir;
        } catch (Throwable t) {
            favLog("qqResolveDirId ERR tid=" + tid + " " + t);
            return 0;
        }
    }

    private static JSONObject qqPostMusicu(String module, String method, JSONObject param) throws Exception {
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
        comm.put("authst", qqKey());
        comm.put("g_tk", gtk);
        comm.put("g_tk_new_20200303", gtk);
        final JSONObject req = new JSONObject();
        req.put("module", module);
        req.put("method", method);
        req.put("param", param);
        final JSONObject root = new JSONObject();
        root.put("comm", comm);
        root.put("req_0", req);
        final String url = "https://u.y.qq.com/cgi-bin/musicu.fcg?g_tk=" + gtk + "&g_tk_new_20200303=" + gtk;
        final JSONObject resp = new JSONObject(http("POST", url,
                qqH() + "\\nContent-Type: application/json;charset=utf-8", root.toString()));
        final JSONObject r0 = resp.optJSONObject("req_0");
        if (r0 == null) throw new Exception("musicu resp missing req_0: " + resp.toString().substring(0, Math.min(160, resp.toString().length())));
        final int code = r0.optInt("code", -1);
        final JSONObject data = r0.optJSONObject("data");
        // 把 req_0.code 透传给需要的调用方（data 里通常没有外层 code）
        if (data != null && !data.has("outer_code")) data.put("outer_code", code);
        if (code != 0) {
            favLog("qqMusicu code!=0 module=" + module + " method=" + method + " code=" + code + " subcode=" + r0.optInt("subcode", 0) + " msg=" + r0.optString("message", ""));
        }
        return data != null ? data : new JSONObject();
    }

    /** 读取指定目标歌单（默认 "201" 或 dirId:tid）的 mid 集合；拉取失败返回 null。 */
    private static java.util.HashSet<String> qqTargetMids(String tg) {
        final int[] dt = qqTargetDirTid(tg);
        final boolean def = (dt[0] == 201 && dt[1] == 0) || isDefaultFavTarget(4, tg);
        try {
            final JSONObject param = new JSONObject();
            param.put("disstid", def ? 0 : dt[1]);
            param.put("dirid", def ? 201 : dt[0]);
            param.put("tag", true);
            param.put("song_begin", 0);
            param.put("song_num", 1000);
            param.put("userinfo", true);
            param.put("orderlist", true);
            final JSONObject data = qqPostMusicu("music.srfDissInfo.DissInfo", "CgiGetDiss", param);
            if (data.optInt("outer_code", 0) != 0) return null;
            final JSONArray list = data.optJSONArray("songlist");
            final java.util.HashSet<String> out = new java.util.HashSet<>();
            if (list != null) {
                for (int i = 0; i < list.length(); i++) {
                    final JSONObject s = list.optJSONObject(i);
                    if (s == null) continue;
                    String m = val(s, "mid");
                    if (m.isEmpty()) m = val(s, "songmid");
                    if (!m.isEmpty()) out.add(m);
                }
            }
            return out;
        } catch (Throwable t) {
            favLog("qqTargetMids ERR tg=" + tg + " " + t);
            return null;
        }
    }

    private static boolean qqPlaylistContainsMid(String tg, String mid) {
        if (mid == null || mid.isEmpty()) return false;
        final java.util.HashSet<String> set = qqTargetMids(tg);
        return set != null && set.contains(mid);
    }

    /** 返回 [songId, writeSongType]（参考 QQMusicApi 的 to_songlist_write_type 规则）。 */
    private static int[] qqSongIdAndType(String mid) {
        try {
            final JSONObject j = new JSONObject(http("GET",
                    "https://c.y.qq.com/v8/fcg-bin/fcg_play_single_song.fcg?songmid=" + mid
                            + "&format=json&platform=yqq&inCharset=utf8&outCharset=utf-8",
                    qqH(), null));
            final JSONArray d = j.optJSONArray("data");
            if (d != null && d.length() > 0) {
                final JSONObject o = d.optJSONObject(0);
                if (o != null) {
                    final int sid = (int) o.optLong("id", 0);
                    final int rawType = o.optInt("type", 0);
                    final int wt = (rawType == 0 || rawType == 1) ? 0
                            : (rawType == 5 || rawType == 111 || rawType == 112 || rawType == 113) ? rawType : 1;
                    return new int[]{sid, wt};
                }
            }
        } catch (Throwable ignored) {}
        return new int[]{qqSongId(mid), 0};
    }

    /** 6.7.42：支持写入「我喜欢」(201) 和任意自建歌单（dirId + tid + bFmtUtf8:true）。 */
    private static boolean qqSetFav(String mid, boolean like) {
        final int[] dt = qqTargetDirTid(favTarget(4));
        boolean def = (dt[0] == 201 && dt[1] == 0) || isDefaultFavTarget(4, favTarget(4));
        int dirId = def ? 201 : dt[0];
        int tid = def ? 0 : dt[1];
        if (!def && dirId <= 0 && tid > 0) {
            dirId = qqResolveDirId(tid);
        }
        if (!def && (dirId <= 0 || tid <= 0)) {
            favLog("qqSetFav bad target dirId=" + dirId + " tid=" + tid);
            return false;
        }
        final int[] st = qqSongIdAndType(mid);
        if (st[0] <= 0) { favLog("qqSetFav no songId mid=" + mid); return false; }
        try {
            final String uin = ckGet(sQQCookie, "uin").replaceFirst("^[oO]", "");
            if (uin.isEmpty() || qqKey().isEmpty()) return false;
            // 第一路：QQMusicApi 验证过的 musicu.fcg JSON 请求（dirId + tid + bFmtUtf8:true）
            try {
                final long gtk = qqGtk();
                final JSONObject comm = new JSONObject();
                comm.put("cv", 4747474); comm.put("ct", 24); comm.put("format", "json");
                comm.put("inCharset", "utf-8"); comm.put("outCharset", "utf-8");
                comm.put("notice", 0); comm.put("platform", "yqq.json"); comm.put("needNewCode", 1);
                comm.put("uin", uin); comm.put("authst", qqKey());
                comm.put("g_tk", gtk); comm.put("g_tk_new_20200303", gtk);
                final JSONObject info = new JSONObject();
                info.put("songType", st[1]);
                info.put("songId", st[0]);
                final JSONArray arr = new JSONArray(); arr.put(info);
                final JSONObject param = new JSONObject();
                param.put("dirId", dirId);
                param.put("tid", tid);
                param.put("bFmtUtf8", true);
                param.put("v_songInfo", arr);
                final JSONObject req = new JSONObject();
                req.put("module", "music.musicasset.PlaylistDetailWrite");
                req.put("method", like ? "AddSonglist" : "DelSonglist");
                req.put("param", param);
                final JSONObject root = new JSONObject();
                root.put("comm", comm); root.put("req_0", req);
                final String raw = http("POST",
                        "https://u.y.qq.com/cgi-bin/musicu.fcg?g_tk=" + gtk + "&g_tk_new_20200303=" + gtk,
                        qqH() + "\\nContent-Type: application/json;charset=utf-8", root.toString());
                final JSONObject resp = new JSONObject(raw);
                final JSONObject r1 = resp.optJSONObject("req_0");
                final int code = r1 == null ? -1 : r1.optInt("code", -1);
                final JSONObject rd = r1 == null ? null : r1.optJSONObject("data");
                final int ret = rd != null ? rd.optInt("retCode", -1) : -1;
                favLog("qqWrite(musicu) like=" + like + " dirId=" + dirId + " tid=" + tid
                        + " code=" + code + " retCode=" + ret
                        + " msg=" + (r1 != null ? r1.optString("message", "") : ""));
                if (code == 0 && ret == 0) return true;
            } catch (Throwable t1) {
                favLog("qqWrite(musicu) EX " + t1);
            }
            // 第二路兜底：默认「我喜欢」再走旧 ag-1 加密通道（自建歌单不拿 ag-1 瞎试）
            if (def) return qqSetFavAgLegacy(mid, st[0], like);
            return false;
        } catch (Throwable t) {
            favLog("qqSetFav ERR " + t);
            return false;
        }
    }

    private static boolean qqSetFavAgLegacy(String mid, int sid, boolean like) {
        try {
            final String uin = ckGet(sQQCookie, "uin").replaceFirst("^[oO]", "");
            if (uin.isEmpty() || qqKey().isEmpty()) return false;
            if (sid <= 0) return false;
            final long gtk = qqGtk();
            final JSONObject comm = new JSONObject();
            comm.put("cv", 4747474); comm.put("ct", 24); comm.put("format", "json");
            comm.put("inCharset", "utf-8"); comm.put("outCharset", "utf-8");
            comm.put("notice", 0); comm.put("platform", "yqq.json"); comm.put("needNewCode", 1);
            comm.put("uin", uin); comm.put("qq", uin); comm.put("authst", qqKey());
            comm.put("g_tk_new_20200303", gtk); comm.put("g_tk", gtk);
            final JSONObject info = new JSONObject();
            info.put("songType", 0); info.put("songId", sid);
            final JSONArray arr = new JSONArray(); arr.put(info);
            final JSONObject param = new JSONObject();
            param.put("dirId", 201); param.put("tid", 0); param.put("bFmtUtf8", true); param.put("v_songInfo", arr);
            final JSONObject req1 = new JSONObject();
            req1.put("module", "music.musicasset.PlaylistDetailWrite");
            req1.put("method", like ? "AddSonglist" : "DelSonglist");
            req1.put("param", param);
            final JSONObject root = new JSONObject();
            root.put("comm", comm); root.put("req_0", req1);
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
            for (int i = 0; i < raw.length; i++) out[i] = (byte) (raw[i] ^ QQ_AG_RESP_KEY[i % QQ_AG_RESP_KEY.length]);
            final JSONObject resp = new JSONObject(new String(out, "UTF-8"));
            final JSONObject r1 = resp.optJSONObject("req_0");
            final int code = r1 == null ? -1 : r1.optInt("code", -1);
            final JSONObject r1data = r1 == null ? null : r1.optJSONObject("data");
            final int ret = r1data != null && r1data.has("retCode") ? r1data.optInt("retCode", 0) : -1;
            favLog("qqWrite(ag1) code=" + code + " retCode=" + ret);
            return code == 0 && ret == 0;
        } catch (Throwable t) { favLog("qqWrite(ag1) EX " + t); return false; }
    }

    /** 6.7.42：QQ 收藏位置候选歌单 —— 只列自建可写歌单，id 编码为 "dirId:tid"。 */
    private static String[][] qqFavTargetPlaylists() {
        final String uin = ckGet(sQQCookie, "uin").replaceFirst("^[oO]", "");
        if (uin.isEmpty()) return new String[0][];
        final java.util.LinkedHashMap<String, String[]> rawByTid = new java.util.LinkedHashMap<>();
        final java.util.HashSet<String> knownDefaultTids = new java.util.HashSet<>();
        knownDefaultTids.add("0"); knownDefaultTids.add("201");
        // 源 1：GetPlaylistByUin（含 dirId/tid，参考 QQMusicApi）
        try {
            final JSONObject data = qqPostMusicu("music.musicasset.PlaylistBaseRead", "GetPlaylistByUin",
                    new JSONObject().put("uin", uin));
            final JSONArray vp = data.optJSONArray("v_playlist");
            favLog("qqFavRaw GetPlaylistByUin outer_code=" + data.optInt("outer_code", 0) + " vp=" + (vp == null ? -1 : vp.length()));
            if (vp != null) {
                for (int i = 0; i < vp.length(); i++) {
                    final JSONObject it = vp.optJSONObject(i);
                    if (it == null) continue;
                    String tid = val(it, "tid");
                    if (tid.isEmpty()) tid = val(it, "dissid");
                    if (tid.isEmpty()) tid = String.valueOf(it.optLong("id", 0));
                    if (it.has("id") && (tid.isEmpty() || "0".equals(tid))) {
                        String idv = val(it, "id");
                        if (!idv.isEmpty() && !"0".equals(idv)) tid = idv;
                    }
                    int dir = it.optInt("dirid", it.optInt("dirId", 0));
                    String nm = val(it, "title");
                    if (nm.isEmpty()) nm = val(it, "dissname");
                    if (nm.isEmpty()) nm = val(it, "name");
                    if (dir == 201 || ("201".equals(tid) && dir != 0)) {
                        knownDefaultTids.add(tid);
                        continue;
                    }
                    if (!tid.isEmpty() && !"0".equals(tid) && !nm.isEmpty()) {
                        rawByTid.put(tid, new String[]{nm, String.valueOf(dir)});
                    }
                }
            }
        } catch (Throwable t) { favLog("qqFavTargetPlaylists GetPlaylistByUin ERR " + t); }

        // 源 2：fcg_user_created_diss（带 dirid/dissid）
        try {
            final String url = "https://c.y.qq.com/rsc/fcgi-bin/fcg_user_created_diss?hostUin=0&hostuin=" + uin
                    + "&sin=0&size=200&g_tk=" + qqGtk() + "&loginUin=" + uin
                    + "&format=json&inCharset=utf8&outCharset=utf-8&notice=0&platform=yqq.json&needNewCode=0";
            final JSONObject root = new JSONObject(http("GET", url,
                    qqH() + "\\nReferer: https://y.qq.com/portal/profile.html", null));
            final JSONObject data = root.optJSONObject("data");
            final JSONArray list = data == null ? null : data.optJSONArray("disslist");
            favLog("qqFavRaw created_diss code=" + root.optInt("code", -1) + " disslist=" + (list == null ? -1 : list.length()));
            if (list != null) {
                for (int i = 0; i < list.length(); i++) {
                    final JSONObject it = list.optJSONObject(i);
                    if (it == null) continue;
                    int dir = it.optInt("dirid", it.optInt("dirId", 0));
                    String tid = val(it, "dissid");
                    if (tid.isEmpty()) tid = val(it, "disstid");
                    String nm = val(it, "dissname");
                    if (nm.isEmpty()) nm = val(it, "name");
                    if (dir == 201) { if (!tid.isEmpty()) knownDefaultTids.add(tid); continue; }
                    if (!tid.isEmpty() && !"0".equals(tid) && !nm.isEmpty() && !rawByTid.containsKey(tid)) {
                        rawByTid.put(tid, new String[]{nm, String.valueOf(dir)});
                    }
                }
            }
        } catch (Throwable t) { favLog("qqFavTargetPlaylists created_diss ERR " + t); }

        // 源 3：fcg_get_profile_order_asset（补 dirid 或歌单）
        try {
            final String url = "https://c.y.qq.com/fav/fcgi-bin/fcg_get_profile_order_asset.fcg?ct=20&cid=205360956&userid="
                    + uin + "&reqtype=3&sin=0&ein=80&g_tk=" + qqGtk() + "&loginUin=" + uin + "&format=json";
            final JSONObject root = new JSONObject(http("GET", url, qqH(), null));
            final JSONObject data = root.optJSONObject("data");
            final JSONArray list = data == null ? null : data.optJSONArray("cdlist");
            favLog("qqFavRaw order_asset code=" + root.optInt("code", -1) + " cdlist=" + (list == null ? -1 : list.length()));
            if (list != null) {
                for (int i = 0; i < list.length(); i++) {
                    final JSONObject it = list.optJSONObject(i);
                    if (it == null) continue;
                    int dir = it.optInt("dirid", it.optInt("dirId", 0));
                    String tid = val(it, "dissid");
                    if (tid.isEmpty()) tid = val(it, "disstid");
                    if (tid.isEmpty()) tid = val(it, "tid");
                    String nm = val(it, "dissname");
                    if (nm.isEmpty()) nm = val(it, "name");
                    if (dir == 201) { if (!tid.isEmpty()) knownDefaultTids.add(tid); continue; }
                    if (tid.isEmpty() || "0".equals(tid) || nm.isEmpty()) continue;
                    if (dir > 0) {
                        synchronized (sQqDirByTid) { sQqDirByTid.put(tid, Integer.valueOf(dir)); }
                    }
                    if (!rawByTid.containsKey(tid)) rawByTid.put(tid, new String[]{nm, String.valueOf(dir)});
                }
            }
        } catch (Throwable t) { favLog("qqFavTargetPlaylists order_asset ERR " + t); }

        final java.util.ArrayList<String[]> out = new java.util.ArrayList<>();
        for (java.util.Map.Entry<String, String[]> en : rawByTid.entrySet()) {
            final String tidStr = en.getKey();
            if (knownDefaultTids.contains(tidStr)) continue;
            int dir = parseInt(en.getValue()[1]);
            final int tid = parseInt(tidStr);
            if (tid <= 0) continue;
            if (dir <= 0) dir = qqResolveDirId(tid);
            if (dir == 201) continue;
            if (dir <= 0) {
                favLog("qqFavTargetPlaylists keep unresolved dirId tid=" + tidStr + " name=" + en.getValue()[0]);
            } else {
                synchronized (sQqDirByTid) { sQqDirByTid.put(tidStr, Integer.valueOf(dir)); }
            }
            out.add(new String[]{en.getValue()[0], dir + ":" + tid});
        }
        favLog("qqFavTargetPlaylists size=" + out.size());
        return out.toArray(new String[0][]);
    }

    private static void refreshFavSetAsync(final int src) {
        if (src < 0 || src == 3) return;   // 3 = 本地，不参与收藏
        final long now = System.currentTimeMillis();
        final Long at = sFavSetAt.get(src);
        if (at != null && now - at < 30000L) return;   // 30s 内不重复拉
        sFavSetAt.put(src, now);
        new Thread(new Runnable() { @Override public void run() {
            final java.util.HashSet<String> set = new java.util.HashSet<>();
            boolean favOk = true;
            try {
                // 6.7.42（规则 A）：列表行爱心与目标歌单严格一致，只拉当前收藏位置的目标歌单。
                if (src == 2) {
                    final String fav = neTargetListId();
                    if (!fav.isEmpty()) {
                        final java.util.HashSet<String> ids = nePlaylistIdSet(fav);
                        if (ids != null) set.addAll(ids); else favOk = false;
                    } else favOk = false;
                } else if (src == 0 || src == 1) {
                    final String listId = kgTargetListId(src);
                    final JSONArray arr = listId.isEmpty() ? null : kgFavTracks(src, listId);
                    if (arr == null) favOk = false;
                    else {
                        for (int i = 0; i < arr.length(); i++) {
                            final JSONObject o = arr.optJSONObject(i);
                            if (o == null) continue;
                            String h = val(o, "filehash");
                            if (h.isEmpty()) h = val(o, "hash");
                            if (h.isEmpty()) h = val(o, "file_hash");
                            if (!h.isEmpty()) set.add(h.toLowerCase());
                        }
                    }
                } else if (src == 6) {
                    final String tg = favTarget(6);
                    if (isDefaultFavTarget(6, tg)) {
                        try { set.addAll(ytFavIds()); } catch (Throwable ignored) {}
                    } else {
                        final java.util.HashSet<String> ids = ytPlaylistVideoIds(tg, true);
                        if (ids != null) set.addAll(ids); else favOk = false;
                    }
                } else if (src == 4) {
                    final java.util.HashSet<String> mids = qqTargetMids(favTarget(4));
                    if (mids != null) set.addAll(mids); else favOk = false;
                } else if (src == 5) {
                    final String tgs = favTarget(5);
                    if (!isDefaultFavTarget(5, tgs)) {
                        try {
                            final Page pp = spPlaylistGraphql(tgs, 2000);
                            for (int i = 0; i < pp.p.size(); i++) {
                                final String tid = pp.p.get(i);
                                if (tid != null && !tid.isEmpty()) set.add(tid);
                            }
                        } catch (Throwable t) { favOk = false; favLog("refreshFavSet sp-pl ERR " + t); }
                    } else {
                        try {
                            final Page lp = spLikedTracks(500);
                            for (int i = 0; i < lp.p.size(); i++) {
                                final String tid = lp.p.get(i);
                                if (tid != null && !tid.isEmpty()) set.add(tid);
                            }
                        } catch (Throwable t) { favOk = false; favLog("refreshFavSet sp-liked ERR " + t); }
                    }
                    if (set.isEmpty() && favOk) {
                        // 空歌单允许是 0 首，但若喜欢库本身就非空除外（保持原逻辑不因空误判）
                    }
                }
            } catch (Throwable t) {
                favOk = false;
                favLog("refreshFavSet ERR src=" + src + " " + t);
            }
            final boolean fOk = favOk;
            sMain.post(new Runnable() { @Override public void run() {
                if (fOk) {
                    sFavSet.put(src, set);
                    final String pre = src + ":";
                    final long nowU = android.os.SystemClock.uptimeMillis();
                    final java.util.ArrayList<String> dead = new java.util.ArrayList<>();
                    for (String k : sFavIds) {
                        if (!k.startsWith(pre)) continue;
                        final Long at = sFavLocalAt.get(k);
                        if (at != null && nowU - at.longValue() < 120000L) continue;
                        dead.add(k);
                    }
                    sFavIds.removeAll(dead);
                    for (String id : set) {
                        final String k = src + ":" + id;
                        final Long at = sFavLocalAt.get(k);
                        if (at != null && nowU - at.longValue() < 120000L) continue;
                        sFavIds.add(k);
                    }
                } else {
                    sFavSetAt.remove(src);
                    favLog("refreshFavSet keep-old src=" + src);
                }
                pushList();
                if (sPlayId != null && !sPlayId.isEmpty() && sPlaySrc == src) {
                    final String pk = src + ":" + sPlayId;
                    final Long at = sFavLocalAt.get(pk);
                    final boolean recent = at != null
                            && (android.os.SystemClock.uptimeMillis() - at.longValue()) < 120000L;
                    if (recent) UiShell.setFavorited(sFavIds.contains(pk));
                    else UiShell.setFavorited(set.contains(sPlayId));
                }
            }});
        }}).start();
    }

    private static boolean isFavOnTarget(int src, String id) {
        if (src == 2) return neIsFav(id);
        if (src == 0 || src == 1) return kgIsFav(src, id);
        if (src == 4) return qqIsFav(id);
        if (src == 5) return spIsFav(id);
        if (src == 6) return ytIsFav(id);
        return false;
    }

    private static void queryFavAsync(final int src, final String id) {
        if (id == null || id.isEmpty()) return;
        new Thread(new Runnable() {
            @Override public void run() {
                boolean fav = false;
                try {
                    fav = isFavOnTarget(src, id);
                } catch (Throwable ignored) {}
                final boolean f = fav;
                sMain.post(new Runnable() { @Override public void run() {
                    final String k = src + ":" + id;
                    final Long at = sFavLocalAt.get(k);
                    if (at != null
                            && (android.os.SystemClock.uptimeMillis() - at.longValue()) < 120000L) {
                        return;   // 刚手动改过，不信单曲查询的旧快照（6.5.23）
                    }
                    if (f) sFavIds.add(k); else sFavIds.remove(k);
                    if (id.equals(sPlayId)) UiShell.setFavorited(f);
                }});
            }
        }).start();
    }

    /** 6.5.87：YouTube 收藏 —— like/like / like/removelike。 */
    private static final java.util.HashMap<String, java.util.HashSet<String>> sYtPlCache =
            new java.util.HashMap<>();
    private static final java.util.HashMap<String, Long> sYtPlCacheAt = new java.util.HashMap<>();

    /** YouTube 喜欢的音乐（默认）走 like/like；非默认目标歌单走 browse/edit_playlist。 */
    private static boolean ytSetFav(String id, boolean like) {
        final String tg = favTarget(6);
        if (isDefaultFavTarget(6, tg)) {
            try {
                final JSONObject tgt = new JSONObject();
                tgt.put("videoId", id);
                final JSONObject body = new JSONObject();
                body.put("target", tgt);
                final JSONObject r = ytCall(like ? "like/like" : "like/removelike", body);
                sYtFavCache = null;
                if (r != null && r.has("error")) {
                    favLog("ytSetFav like ERR " + r.optString("error", ""));
                    return false;
                }
                favLog("ytSetFav default like=" + like + " id=" + id + " ok");
                return true;
            } catch (Throwable t) { favLog("ytSetFav default EX " + t); return false; }
        }
        final String pidNoVl = tg.startsWith("VL") && !"VLLM".equals(tg) ? tg.substring(2) : tg;
        if (like) {
            try {
                final JSONArray acts = new JSONArray();
                acts.put(new JSONObject().put("action", "ACTION_ADD_VIDEO")
                        .put("addedVideoId", id).put("dedupeOption", "DEDUPE_OPTION_SKIP"));
                final JSONObject r = ytCall("browse/edit_playlist",
                        new JSONObject().put("playlistId", pidNoVl).put("actions", acts));
                final String st = r.optString("status", "");
                favLog("ytSetFav add pl=" + pidNoVl + " id=" + id + " status=" + st);
                sYtPlCache.remove(pidNoVl);
                return st.contains("SUCCEEDED");
            } catch (Throwable t) { favLog("ytSetFav add EX " + t); return false; }
        } else {
            // 删除：先确认在不在；不在即已处于目标状态；在则取 setVideoId 后删
            String setVideoId = null;
            for (int attempt = 0; attempt < 2; attempt++) {
                try {
                    setVideoId = ytFindSetVideoId(tg, id);
                } catch (Throwable ignored) {}
                if (setVideoId != null && !setVideoId.isEmpty()) break;
                // 若回读里已没有这首，说明本来就未加入该歌单
                final java.util.HashSet<String> ids = ytPlaylistVideoIds(tg, false);
                if (ids != null && !ids.contains(id)) {
                    favLog("ytSetFav del skip (already absent) pl=" + tg + " id=" + id);
                    return true;
                }
                try { Thread.sleep(500L); } catch (Throwable ignored) {}
            }
            if (setVideoId == null || setVideoId.isEmpty()) {
                favLog("ytSetFav del no setVideoId pl=" + tg + " id=" + id);
                return false;
            }
            try {
                final JSONArray acts = new JSONArray();
                acts.put(new JSONObject().put("action", "ACTION_REMOVE_VIDEO")
                        .put("removedVideoId", id).put("setVideoId", setVideoId));
                final JSONObject r = ytCall("browse/edit_playlist",
                        new JSONObject().put("playlistId", pidNoVl).put("actions", acts));
                final String st = r.optString("status", "");
                favLog("ytSetFav del pl=" + pidNoVl + " id=" + id + " status=" + st);
                sYtPlCache.remove(pidNoVl);
                return st.contains("SUCCEEDED");
            } catch (Throwable t) { favLog("ytSetFav del EX " + t); return false; }
        }
    }

    /** 6.5.87：YouTube 默认喜欢集（VLLM，60 秒缓存）。 */
    private static java.util.HashSet<String> sYtFavCache = null;
    private static long sYtFavCacheAt = 0L;

    private static java.util.HashSet<String> ytFavIds() {
        final long now = System.currentTimeMillis();
        if (sYtFavCache != null && now - sYtFavCacheAt < 60000L) return sYtFavCache;
        try {
            final java.util.HashSet<String> set = new java.util.HashSet<>();
            final Page lp = ytPlaylistTracks("VLLM");
            for (int i = 0; i < lp.p.size(); i++) set.add(lp.p.get(i));
            sYtFavCache = set;
            sYtFavCacheAt = now;
            return set;
        } catch (Throwable ignored) {}
        return sYtFavCache != null ? sYtFavCache : new java.util.HashSet<String>();
    }

    private static boolean ytIsFav(String id) {
        if (id == null || id.isEmpty()) return false;
        try {
            final String tg = favTarget(6);
            if (isDefaultFavTarget(6, tg)) return ytFavIds().contains(id);
            final java.util.HashSet<String> set = ytPlaylistVideoIds(tg, true);
            return set != null && set.contains(id);
        } catch (Throwable t) { return false; }
    }

    private static String ytBrowseIdOf(String tg) {
        if (tg == null || tg.isEmpty()) return "VLLM";
        if (tg.startsWith("VL")) return tg;
        return "VL" + tg;
    }

    /** 拉取歌单全部条目的 musicResponsiveListItemRenderer（含翻页）。 */
    private static java.util.ArrayList<JSONObject> ytPlaylistRenderers(String vlBrowseId) {
        final java.util.ArrayList<JSONObject> items = new java.util.ArrayList<>();
        try {
            JSONObject j = ytBrowse(vlBrowseId);
            for (int round = 0; round < 24 && items.size() < 2000; round++) {
                ytCollectAll(j, "musicResponsiveListItemRenderer", items);
                ArrayList<JSONObject> conts = new ArrayList<>();
                ytCollectAll(j, "continuationCommand", conts);
                String tok = "";
                for (int i = 0; i < conts.size(); i++) {
                    final String t2 = conts.get(i).optString("token", "");
                    if (!t2.isEmpty()) { tok = t2; break; }
                }
                if (tok.isEmpty()) break;
                j = ytCall("browse", new JSONObject().put("continuation", tok));
            }
        } catch (Throwable t) {
            favLog("ytPlaylistRenderers ERR " + vlBrowseId + " " + t);
            return null;
        }
        return items;
    }

    private static java.util.HashSet<String> ytPlaylistVideoIds(String tg, boolean useCache) {
        final String key = ytBrowseIdOf(tg);
        final long now = System.currentTimeMillis();
        if (useCache) {
            synchronized (sYtPlCache) {
                final Long at = sYtPlCacheAt.get(key);
                if (at != null && now - at.longValue() < 30000L) {
                    final java.util.HashSet<String> c = sYtPlCache.get(key);
                    if (c != null) return c;
                }
            }
        }
        final java.util.ArrayList<JSONObject> rs = ytPlaylistRenderers(key);
        if (rs == null) return null;
        final java.util.HashSet<String> set = new java.util.HashSet<>();
        for (int i = 0; i < rs.size(); i++) {
            final JSONObject r = rs.get(i);
            final JSONObject pid = r.optJSONObject("playlistItemData");
            final String vid = pid != null ? val(pid, "videoId") : "";
            if (!vid.isEmpty()) set.add(vid);
        }
        synchronized (sYtPlCache) { sYtPlCache.put(key, set); sYtPlCacheAt.put(key, now); }
        return set;
    }

    /** 从歌单 renderer 里提取指定 videoId 的 setVideoId（删歌必需，路径对照 ytmusicapi）。 */
    private static String ytFindSetVideoId(String tg, String videoId) {
        final java.util.ArrayList<JSONObject> rs = ytPlaylistRenderers(ytBrowseIdOf(tg));
        if (rs == null) return null;
        for (int i = 0; i < rs.size(); i++) {
            final JSONObject r = rs.get(i);
            final JSONObject pid = r.optJSONObject("playlistItemData");
            final String vid = pid != null ? val(pid, "videoId") : "";
            if (!videoId.equals(vid)) continue;
            // 路径 1（ytmusicapi 主路径）：menu.menuRenderer.items[].menuServiceItemRenderer.serviceEndpoint.playlistEditEndpoint.actions[0].setVideoId
            try {
                final JSONArray mi = r.getJSONObject("menu").getJSONObject("menuRenderer").getJSONArray("items");
                for (int k = 0; k < mi.length(); k++) {
                    final JSONObject ms = mi.optJSONObject(k) == null ? null : mi.optJSONObject(k).optJSONObject("menuServiceItemRenderer");
                    if (ms == null) continue;
                    final JSONObject se = ms.optJSONObject("serviceEndpoint");
                    final JSONObject pe = se == null ? null : se.optJSONObject("playlistEditEndpoint");
                    final JSONArray acts = pe == null ? null : pe.optJSONArray("actions");
                    if (acts != null && acts.length() > 0) {
                        for (int a = 0; a < acts.length(); a++) {
                            final JSONObject act = acts.optJSONObject(a);
                            if (act != null && !act.optString("setVideoId", "").isEmpty()) return act.optString("setVideoId");
                        }
                    }
                }
            } catch (Throwable ignored) {}
            // 路径 2：部分版本直接挂在 renderer 或 playlistItemData 上
            String sv = val(r, "setVideoId");
            if (sv.isEmpty()) sv = val(r, "playlistSetVideoId");
            if (sv.isEmpty() && pid != null) sv = pid.optString("playlistSetVideoId", pid.optString("setVideoId", ""));
            return sv;
        }
        return null;
    }

    /** 6.7.42：YouTube Music 可写自建歌单列表（只列菜单带 playlistEditorEndpoint 的歌单，排除订阅别人的）。 */
    private static String[][] ytOwnPlaylists() throws Exception {
        final java.util.ArrayList<String[]> out = new java.util.ArrayList<>();
        final JSONObject j = ytBrowse("FEmusic_liked_playlists");
        final ArrayList<JSONObject> cards = new ArrayList<>();
        ytCollectAll(j, "musicTwoRowItemRenderer", cards);
        ytCollectAll(j, "musicResponsiveListItemRenderer", cards);
        final java.util.HashSet<String> seen = new java.util.HashSet<>();
        seen.add("VLLM");
        String vllmNm = "";
        for (int i = 0; i < cards.size(); i++) {
            final JSONObject c0 = cards.get(i);
            String b0 = "";
            try { b0 = c0.optJSONObject("navigationEndpoint").optJSONObject("browseEndpoint").optString("browseId", ""); }
            catch (Throwable ignored) {}
            if ("VLLM".equals(b0)) {
                try {
                    final JSONObject tr0 = c0.optJSONObject("title");
                    final JSONArray r0 = tr0 == null ? null : tr0.optJSONArray("runs");
                    if (r0 != null) for (int k = 0; k < r0.length(); k++) vllmNm += r0.optJSONObject(k).optString("text", "");
                    if (vllmNm.isEmpty() && tr0 != null) vllmNm = tr0.optString("simpleText", "");
                } catch (Throwable ignored) {}
                if (!vllmNm.isEmpty()) sDefaultFavLabel[6] = vllmNm;
            }
        }
        for (int i = 0; i < cards.size(); i++) {
            final JSONObject c = cards.get(i);
            String bid = "";
            try { bid = c.optJSONObject("navigationEndpoint").optJSONObject("browseEndpoint").optString("browseId", ""); }
            catch (Throwable ignored) {}
            if (bid.isEmpty()) {
                try {
                    final JSONObject tr = c.optJSONObject("title");
                    final JSONArray runs = tr == null ? null : tr.optJSONArray("runs");
                    if (runs != null && runs.length() > 0) {
                        bid = runs.optJSONObject(0).getJSONObject("navigationEndpoint").getJSONObject("browseEndpoint").optString("browseId", "");
                    }
                } catch (Throwable ignored) {}
            }
            if (!bid.startsWith("VL") || "VLLM".equals(bid) || !seen.add(bid)) continue;
            final String rawCard = c.toString();
            final boolean editable = ytCardEditable(c) || rawCard.contains("playlistEditorEndpoint");
            favLog("ytOwnCard bid=" + bid + " editable=" + editable);
            if (!editable) continue;
            String nm = "";
            try {
                final JSONObject tr = c.optJSONObject("title");
                final JSONArray runs = tr == null ? null : tr.optJSONArray("runs");
                if (runs != null) for (int r = 0; r < runs.length(); r++) nm += runs.optJSONObject(r).optString("text", "");
                if (nm.isEmpty()) nm = tr == null ? "" : tr.optString("simpleText", "");
            } catch (Throwable ignored) {}
            if (nm.isEmpty()) nm = "歌单";
            out.add(new String[]{nm, bid});
        }
        favLog("ytOwnPlaylists owned count=" + out.size() + " scanned=" + cards.size());
        return out.toArray(new String[0][]);
    }

    /** 对照 ytmusicapi parse_playlist 的 owned 判定：卡片自身 menu 内出现编辑歌单端点即可写。 */
    private static boolean ytCardEditable(JSONObject card) {
        try {
            final JSONObject menu = card.optJSONObject("menu");
            final JSONObject mr = menu == null ? null : menu.optJSONObject("menuRenderer");
            final JSONArray items = mr == null ? null : mr.optJSONArray("items");
            if (items == null) return false;
            for (int i = 0; i < items.length(); i++) {
                final JSONObject it = items.optJSONObject(i);
                if (it == null) continue;
                final JSONObject mnr = it.optJSONObject("menuNavigationItemRenderer");
                if (mnr != null) {
                    final JSONObject ne = mnr.optJSONObject("navigationEndpoint");
                    if (ne != null && (ne.has("playlistEditorEndpoint") || ne.has("playlistEditEndpoint"))) return true;
                }
                final JSONObject msi = it.optJSONObject("menuServiceItemRenderer");
                if (msi != null) {
                    final JSONObject se = msi.optJSONObject("serviceEndpoint");
                    if (se != null && (se.has("playlistEditorEndpoint") || se.has("playlistEditEndpoint"))) return true;
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    /** 收藏写入分发。6.5.22 */
    private static boolean favWrite(int src, String id, boolean like) {
        try {
            if (src == 2) return neSetFav(id, like);
            if (src == 0 || src == 1) return kgSetFav(src, id, like);
            if (src == 4) return qqSetFav(id, like);
            if (src == 5) return spSetFav(id, like);
            if (src == 6) return ytSetFav(id, like);
        } catch (Throwable t) { favLog("favWrite ERR src=" + src + " id=" + id + " " + t); }
        return false;
    }

    private static int favFallbackSrc = -1;
    /** 重开游戏后要续播的曲目/位置（仅对那一首生效一次）。6.5.23 */
    private static int sResumeIdx = -1;
    private static int sResumePos = 0;
    private static long sLastQueueSaveMs = 0L;
    /** 刚手动收藏/取消的时间戳（key = "src:id"），120s 内不让服务端快照盖回。6.5.23 */
    private static final java.util.HashMap<String, Long> sFavLocalAt = new java.util.HashMap<>();

    /** 收藏诊断日志：<dataDir>/fav.log，出问题看这份。6.5.22 */
    private static void favLog(String msg) {
        try {
            if (sDataDir == null || sDataDir.isEmpty()) return;
            final File f = new File(sDataDir, "fav.log");
            final StringBuilder sb = new StringBuilder();
            sb.append("6.5.22 ").append(msg).append((char) 10);
            final FileOutputStream fo = new FileOutputStream(f, true);
            fo.write(sb.toString().getBytes("UTF-8"));
            fo.close();
        } catch (Throwable ignored) {}
    }

    private static void toggleFavAsync(final int src, final String id, final String title) {
        if (id == null || id.isEmpty()) { toast("这首歌没有 id，收藏不了"); return; }
        if (!loggedIn(src)) { toast("请先登录音源账号"); return; }
        new Thread(new Runnable() {
            @Override public void run() {
                boolean ok = false;
                boolean nowFav = false;
                boolean fellBack = false;
                boolean unconf = false;   // 6.5.91：写接口返回成功但回读没确认
                try {
                    if (src == 2 || src == 0 || src == 1 || src == 4 || src == 5 || src == 6) {
                        final boolean cur = src == 2 ? neIsFav(id)
                                : src == 4 ? qqIsFav(id)
                                : src == 5 ? spIsFav(id)
                                : src == 6 ? ytIsFav(id) : kgIsFav(src, id);
                        nowFav = !cur;
                        ok = favWrite(src, id, !cur);
                        // 6.7.42：用户明确要求——绝不把收藏位置自动退回「我喜欢」，所选位置永远保留。
                        invalidateFavTargetCaches(src);
                        // 6.5.91（借朋友 6.6.5 的「收藏写入回读确认」）：写完再读一遍，
                        // 读不到就当没成 —— 不伪造成功状态。
                        if (ok) {
                            if (src == 6) sYtFavCache = null;
                            boolean confirmed = false;
                            for (int attempt = 0; attempt < 4 && !confirmed; attempt++) {
                                if (attempt > 0) { try { Thread.sleep(900L); } catch (Throwable ignored) {} }
                                invalidateFavTargetCaches(src);
                                try {
                                    final boolean now = isFavOnTarget(src, id);
                                    confirmed = (now == !cur);
                                } catch (Throwable ignored) {}
                            }
                            favLog("favConfirm src=" + src + " id=" + id + " confirmed=" + confirmed);
                            // 6.6.8：按用户要求——本地先乐观显示 → 写服务端 → 回读确认；
                            // 没确认到就把爱心取消（回退），不伪造成功。
                            if (!confirmed) unconf = true;
                            ok = confirmed;
                        }
                        favLog("toggle src=" + src + " id=" + id + " like=" + (!cur)
                                + " ok=" + ok + (fellBack ? " fallback=like" : "")
                                + " target=" + favTarget(src));
                    }
                } catch (Throwable ignored) {}
                final boolean fok = ok;
                final boolean ffav = nowFav;
                final boolean funconf = unconf;
                sMain.post(new Runnable() { @Override public void run() {
                    if (fok) {
                        final String k = src + ":" + id;
                        sFavLocalAt.put(k, Long.valueOf(android.os.SystemClock.uptimeMillis()));
                        if (ffav) sFavIds.add(k); else sFavIds.remove(k);
                        if (src == 6) sYtFavCache = null;   // 6.5.88：刚改过，作废缓存
                        // 6.6.2：歌单内容变了，作废歌单缓存；并把结果同步进整份收藏集
                        sSpPlCache.clear(); sSpPlCacheAt.clear();
                        final java.util.HashSet<String> fset = sFavSet.get(src);
                        if (fset != null) { if (ffav) fset.add(id); else fset.remove(id); }
                        if (id.equals(sPlayId)) UiShell.setFavorited(ffav);
                        sFavSetAt.remove(src);
                        refreshFavSetAsync(src);
                        pushList();
                        toast(ffav ? "已收藏到「" + favTargetLabel(src) + "」" : "已从「" + favTargetLabel(src) + "」移除");
                    } else {
                        final String k = src + ":" + id;
                        sFavLocalAt.remove(k);   // 本次写入未确认成功，撤回本地乐观标记
                        if (id.equals(sPlayId)) UiShell.setFavorited(sFavIds.contains(k));
                        invalidateFavTargetCaches(src);
                        pushList();
                        // 6.7.42：失败不改动收藏位置，只如实提示原因并写 fav.log
                        favLog("toggle FAIL keep target src=" + src + " id=" + id + " target=" + favTarget(src) + " unconf=" + funconf);
                        toast(funconf ? "已提交但未确认（收藏位置保留在「" + favTargetLabel(src) + "」）"
                                : "收藏失败，收藏位置保留在「" + favTargetLabel(src) + "」");
                    }
                }});
            }
        }).start();
    }

    private static void favQueryIfChanged() {
        refreshFavSetAsync(sPlaySrc);  // 6.5.13：切歌时批量刷一次本源的收藏集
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
        sPlayRecKey = "";
        sPlayRecPinId = "";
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
            // 6.5.20：用户要求——打开「播放列表」滑层时**不要**把左侧列表切成
            // 「播放队列」（之前那句 sQueueView=true + pushList 干的）。
            // 滑层的内容改走 pushPlaylistSheet() 单独推的一份数据。
            pushQueueData();
            pushPlaylistSheet();
        } else if ("qlist.close".equals(n)) {
            sQueueView = false;
            pushList();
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
            // 6.5.11：换回 6.4.5 —— 直接插到当前播放队列 T 的「当前曲目之后」（下一首播放）
            final QTrack t = queueTrackFromDisplay(parseInt(v));
            if (t == null) { toast("没有选中歌曲"); return; }
            final int at = Math.min(T.size(), Math.max(0, sIndex + 1));
            T.add(at, t.title);
            A.add(at, t.artist);
            B.add(at, t.album);
            P.add(at, "x" + t.src + ":" + t.locator);
            sPlaylistVersion++;   // 6.5.88：插歌后作废在途的续接结果
            updateControls();
            if (sQueueView) pushList();
            toast("已加到下一首：" + t.title);
        }
    }

    private static void playDisplay(int idx) {
        if (idx < 0 || idx >= DP.size()) return;
        T.clear(); A.clear(); B.clear(); P.clear();
        T.addAll(DT); A.addAll(DA); B.addAll(DB); P.addAll(DP);
        sQueueSource = sSource;
        if (sTab == 1 && sSource != 3 && !sRecMore) {
            // 6.7.41：在今日歌单列表里点歌 → 队列归属当前页签身份，播完可续接并落盘进今日歌单
            sPlayRecSrc = sSource;
            sPlayRecTab = curRecTab(sSource);
            sPlayRecKey = recTabKey(sSource, sPlayRecTab);
            sPlayRecPinId = sRecPin.get(sSource) == null ? "" : sRecPin.get(sSource);
        } else {
            sPlayRecSrc = -1;
            sPlayRecTab = -1;
            sPlayRecKey = "";
            sPlayRecPinId = "";
        }
        sPlaylistVersion++;
        playIndex(idx);
    }

    // ────────────────────────────────────────────────────────────────
    // 6.7.33：账号导入/导出 JSON + 诊断日志打包 zip（都走 SAF 系统文件选择器）
    // ────────────────────────────────────────────────────────────────
    private static final String[] kAccSrcName = {
            "酷狗概念版", "酷狗音乐", "网易云音乐", "本地", "QQ音乐", "Spotify", "YouTube音乐"
    };

    /** 账号备份 JSON（只导出已登录的源 + 酷狗设备信息；含明文凭据）。 */
    private static String buildAccountsJson() {
        final StringBuilder sb = new StringBuilder();
        sb.append("{\"app\":\"immersive-music\",\"version\":1,\"device\":{");
        sb.append("\"kg_mid\":").append(JSONObject.quote(sKGMid == null ? "" : sKGMid));
        sb.append(",\"kg_dev\":").append(JSONObject.quote(sKGDev == null ? "" : sKGDev));
        sb.append(",\"kg_guid\":").append(JSONObject.quote(sKGGuid == null ? "" : sKGGuid));
        sb.append("},\"accounts\":[");
        boolean first = true;
        for (int src = 0; src < 7; src++) {
            final String ck = AccountStore.credKey(src);
            if (ck == null || ck.isEmpty()) continue;
            final String cred = AccountStore.get(sPrefs, ck);
            if (cred == null || cred.isEmpty()) continue;
            if (!first) sb.append(',');
            first = false;
            sb.append("{\"src\":").append(src);
            sb.append(",\"name\":").append(JSONObject.quote(kAccSrcName[src]));
            sb.append(",\"cred\":").append(JSONObject.quote(cred));
            sb.append(",\"expires\":").append(JSONObject.quote(
                    AccountStore.get(sPrefs, AccountStore.expiryKey(src))));
            sb.append(",\"userid\":").append(JSONObject.quote(
                    AccountStore.get(sPrefs, AccountStore.uidKey(src))));
            sb.append('}');
        }
        sb.append("]}");
        return sb.toString();
    }

    /** 6.7.33：日志外发前把已知凭据串糊掉（日志里会带响应片段，可能含 token / cookie）。 */
    private static String redact(String s) {
        if (s == null || s.isEmpty()) return "";
        String out = s;
        final String[] sec = {sSPCookie, sYTCookie, sNECookie, sQQCookie, sKGTokenC, sKGTokenK};
        for (int i = 0; i < sec.length; i++) {
            if (sec[i] != null && sec[i].length() >= 12) out = out.replace(sec[i], "***");
        }
        return out;
    }

    private static String readText(File f, int maxBytes) {
        try {
            final java.io.FileInputStream in = new java.io.FileInputStream(f);
            final java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            final byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                if (bo.size() + n > maxBytes) { bo.write(buf, 0, Math.max(0, maxBytes - bo.size())); break; }
                bo.write(buf, 0, n);
            }
            in.close();
            return new String(bo.toByteArray(), "UTF-8");
        } catch (Throwable t) { return ""; }
    }

    /** 6.7.33：把 dataDir / modRoot 下的日志打进一个 zip 交给 SAF（用户自己选保存位置）。 */
    private static void exportLogsToUri(final Uri uri) {
        if (sActivity == null || uri == null) return;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final java.util.ArrayList<File> files = new java.util.ArrayList<>();
                    if (sDataDir != null && !sDataDir.isEmpty()) {
                        files.add(new File(sDataDir, "fav.log"));
                        files.add(new File(sDataDir, "world_mesh.log"));
                        files.add(new File(sDataDir, "world_mesh2.log"));
                    }
                    if (sModRoot != null && !sModRoot.isEmpty()) {
                        files.add(new File(sModRoot, "sp_login.log"));
                        files.add(new File(sModRoot, "ui_action.log"));
                    }
                    final java.util.zip.ZipOutputStream zo = new java.util.zip.ZipOutputStream(
                            sActivity.getContentResolver().openOutputStream(uri, "wt"));
                    int count = 0;
                    for (int i = 0; i < files.size(); i++) {
                        final File f = files.get(i);
                        if (f == null || !f.isFile()) continue;
                        zo.putNextEntry(new java.util.zip.ZipEntry(f.getName()));
                        zo.write(redact(readText(f, 4000000)).getBytes("UTF-8"));
                        zo.closeEntry();
                        count++;
                    }
                    zo.putNextEntry(new java.util.zip.ZipEntry("README.txt"));
                    zo.write(("沉浸播放诊断日志包。已把已知的账号凭据串替换成 ***，但日志里仍有接口响应片段，"
                            + "请勿公开传播。\n").getBytes("UTF-8"));
                    zo.closeEntry();
                    zo.close();
                    toast(count > 0 ? ("已导出 " + count + " 份日志") : "没有可导出的日志");
                } catch (Throwable t) {
                    toast("导出日志失败: " + t.getMessage());
                }
            }
        }).start();
    }

    private static void exportAccountsToUri(final Uri uri) {
        if (sActivity == null || uri == null) return;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final java.io.OutputStream os =
                            sActivity.getContentResolver().openOutputStream(uri, "wt");
                    os.write(buildAccountsJson().getBytes("UTF-8"));
                    os.flush();
                    os.close();
                    toast("账号文件已导出（含明文凭据，注意保管）");
                } catch (Throwable t) {
                    toast("导出账号失败: " + t.getMessage());
                }
            }
        }).start();
    }

    /** 6.7.33：从 SAF 文件导入账号。只认白名单字段（满足 src + cred），拒绝控制字符 / 超大值。 */
    private static void importAccountsFromUri(final Uri uri) {
        if (sActivity == null || uri == null) return;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final java.io.InputStream in = sActivity.getContentResolver().openInputStream(uri);
                    final java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                    final byte[] buf = new byte[8192];
                    int n, total = 0;
                    while ((n = in.read(buf)) > 0) {
                        total += n;
                        if (total > 131072) { in.close(); toast("文件过大（账号文件应小于 128KB）"); return; }
                        bo.write(buf, 0, n);
                    }
                    in.close();
                    String txt = new String(bo.toByteArray(), "UTF-8");
                    if (txt.length() > 0 && txt.charAt(0) == 0xFEFF) txt = txt.substring(1);
                    final JSONObject j = new JSONObject(txt);
                    final JSONArray arr = j.optJSONArray("accounts");
                    if (arr == null) { toast("账号文件格式不对"); return; }
                    int ok = 0;
                    for (int i = 0; i < arr.length(); i++) {
                        final JSONObject it = arr.optJSONObject(i);
                        if (it == null) continue;
                        final int src = it.optInt("src", -1);
                        if (src < 0 || src > 6 || src == 3) continue;   // 3 = 本地，本来没有账号
                        final String cred = it.optString("cred", "");
                        if (cred.isEmpty() || cred.length() > 20000) continue;
                        boolean bad = false;
                        for (int k = 0; k < cred.length(); k++) {
                            final char ch = cred.charAt(k);
                            if (ch < 0x20 || ch == 0x7F) { bad = true; break; }
                        }
                        if (bad) continue;
                        AccountStore.put(sPrefs, AccountStore.credKey(src), cred);
                        AccountStore.put(sPrefs, AccountStore.expiryKey(src), it.optString("expires", ""));
                        AccountStore.put(sPrefs, AccountStore.uidKey(src), it.optString("userid", ""));
                        ok++;
                    }
                    // 酷狗要连设备信息（kg_mid/kg_dev/kg_guid）一起导，
                    // 否则下次启动走到「设备信息为空」那段会把酷狗 token 清掉。
                    final JSONObject dev = j.optJSONObject("device");
                    if (dev != null) {
                        final String mid = dev.optString("kg_mid", "");
                        final String df = dev.optString("kg_dev", "");
                        final String guid = dev.optString("kg_guid", "");
                        if (!mid.isEmpty() && !df.isEmpty()) {
                            sKGMid = mid;
                            sKGDev = df;
                            if (!guid.isEmpty()) sKGGuid = guid;
                            AccountStore.put(sPrefs, "kg_mid", mid);
                            AccountStore.put(sPrefs, "kg_dev", df);
                            AccountStore.put(sPrefs, "kg_guid", sKGGuid == null ? "" : sKGGuid);
                        }
                    }
                    // 内存字段同步（不重启就生效）
                    sKGTokenC = AccountStore.get(sPrefs, "kg_c_token");
                    sKGUseridC = AccountStore.get(sPrefs, "kg_c_userid");
                    sKGTokenK = AccountStore.get(sPrefs, "kg_k_token");
                    sKGUseridK = AccountStore.get(sPrefs, "kg_k_userid");
                    sNECookie = AccountStore.get(sPrefs, "ne_cookie");
                    sQQCookie = AccountStore.get(sPrefs, "qq_cookie");
                    sSPCookie = AccountStore.get(sPrefs, "sp_cookie");
                    sYTCookie = AccountStore.get(sPrefs, "yt_cookie");
                    // 换了账号：收藏位置与缓存全部作废（不然会拿旧号的歌单 id 去写）
                    for (int i = 0; i < sFavTarget.length; i++) {
                        sFavTarget[i] = "";
                        sFavTargetName[i] = "";
                    }
                    try { sFavSet.clear(); sFavSetAt.clear(); } catch (Throwable ignored) {}
                    try { sSpPlCache.clear(); sSpPlCacheAt.clear(); } catch (Throwable ignored) {}
                    saveUiConfig();
                    try { UiShell.setFavPosLabel(favTargetLabel(sSource)); } catch (Throwable ignored) {}
                    refreshAccountsAsync(true);
                    toast(ok > 0 ? ("已导入 " + ok + " 个账号") : "文件里没有可导入的账号");
                } catch (final Throwable t) {
                    favLog("importAccounts ERR " + t);
                    toast("导入失败: " + t.getMessage());
                }
            }
        }).start();
    }

    /** mode: 0 = 导出日志 zip，1 = 导出账号 json，2 = 导入账号 json。 */
    private static void openDocPicker(int mode) {
        if (sActivity == null) { toast("当前没有可用的 Activity"); return; }
        try {
            final android.app.FragmentManager fm = sActivity.getFragmentManager();
            final android.app.Fragment old = fm.findFragmentByTag("dsh_doc_pick");
            if (old != null) fm.beginTransaction().remove(old).commitAllowingStateLoss();
            final DocPickFragment f = new DocPickFragment();
            final android.os.Bundle b = new android.os.Bundle();
            b.putInt("mode", mode);
            f.setArguments(b);
            fm.beginTransaction().add(f, "dsh_doc_pick").commitAllowingStateLoss();
        } catch (Throwable t) {
            toast("无法打开系统文件选择器: " + t);
        }
    }

    /** 无界面 Fragment：只负责发 SAF 意图、把结果带回来。 */
    public static final class DocPickFragment extends android.app.Fragment {
        private static final int REQ_DOC_CREATE = 0x444F4352;
        private static final int REQ_DOC_OPEN = 0x444F4350;

        private int mode() {
            return getArguments() == null ? -1 : getArguments().getInt("mode", -1);
        }

        @Override public void onCreate(android.os.Bundle b) {
            super.onCreate(b);
            if (b != null) return;
            final int m = mode();
            try {
                if (m == 0) {
                    startActivityForResult(create("沉浸播放-日志.zip", "application/zip"), REQ_DOC_CREATE);
                } else if (m == 1) {
                    startActivityForResult(create("沉浸播放-账号.json", "application/json"), REQ_DOC_CREATE);
                } else if (m == 2) {
                    final android.content.Intent i = new android.content.Intent(
                            android.content.Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(android.content.Intent.CATEGORY_OPENABLE);
                    i.setType("*/*");
                    startActivityForResult(i, REQ_DOC_OPEN);
                } else {
                    dismissSelf();
                }
            } catch (Throwable t) {
                toast("无法打开系统文件选择器: " + t);
                dismissSelf();
            }
        }

        private android.content.Intent create(String title, String mime) {
            final android.content.Intent i = new android.content.Intent(
                    android.content.Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(android.content.Intent.CATEGORY_OPENABLE);
            i.setType(mime);
            i.putExtra(android.content.Intent.EXTRA_TITLE, title);
            return i;
        }

        @Override public void onActivityResult(int req, int res, android.content.Intent data) {
            super.onActivityResult(req, res, data);
            if (res == android.app.Activity.RESULT_OK && data != null && data.getData() != null) {
                if (req == REQ_DOC_CREATE) {
                    if (mode() == 0) exportLogsToUri(data.getData());
                    else if (mode() == 1) exportAccountsToUri(data.getData());
                } else if (req == REQ_DOC_OPEN) {
                    importAccountsFromUri(data.getData());
                }
            }
            dismissSelf();
        }

        private void dismissSelf() {
            try {
                final android.app.FragmentManager fm = getFragmentManager();
                if (fm != null) fm.beginTransaction().remove(this).commitAllowingStateLoss();
            } catch (Throwable ignored) {}
        }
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

    /** 网易云「可收藏」的歌单（只列自己创建的；订阅的写不进去）。6.5.22 */
    private static String[][] neOwnPlaylists() throws Exception {
        long uid = 0;
        try { uid = neUid(); } catch (Throwable ignored) {}
        final JSONObject j = new JSONObject(http("GET",
                "https://music.163.com/api/user/playlist?uid=" + uid + "&limit=100&offset=0",
                neH(), null));
        final JSONArray list = j.optJSONArray("playlist");
        if (list == null) return new String[0][];
        final java.util.ArrayList<String[]> out = new java.util.ArrayList<>();
        for (int i = 0; i < list.length(); i++) {
            final JSONObject jp = list.optJSONObject(i);
            if (jp == null) continue;
            if (jp.optInt("subscribed", 0) == 1) continue;
            final String id = String.valueOf(jp.optLong("id"));
            final String nm = val(jp, "name");
            if (!id.isEmpty() && !nm.isEmpty()) out.add(new String[]{nm, id});
        }
        return out.toArray(new String[0][]);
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

    /** 6.7.30：歌单 gid → 数字 listid（收藏/订阅的歌单只有 listid 那套接口取得到曲目）。 */
    private static final java.util.HashMap<String, String> sKgListidByGid = new java.util.HashMap<>();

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
        int dbg = 0;
        for (int i = 0; i < list.length(); i++) {
            JSONObject it = list.optJSONObject(i);
            if (it == null) continue;
            // 6.7.30：收藏的别人歌单能读曲目的是原歌单的 list_create_gid，
            // 不是自己那条收藏记录的 global_collection_id（用收藏记录 id 去查，
            // 服务端不报错、只回 count=0 → 表现就是「打开是空」）。
            String cgid = val(it, "list_create_gid");
            String gc = val(it, "global_collection_id");
            String id = !cgid.isEmpty() ? cgid : gc;
            if (id.isEmpty()) id = val(it, "global_id");
            if (id.isEmpty()) id = val(it, "list_gid");
            if (id.isEmpty()) id = val(it, "listid");
            if (id.isEmpty()) id = val(it, "list_id");
            // 6.7.30：数字 listid（订阅后的版本，能拉曲目）留一份，曲目接口第三路兜底用
            String lid = val(it, "listid");
            if (lid.isEmpty()) lid = val(it, "list_create_listid");
            if (!lid.isEmpty()) {
                if (!id.isEmpty()) sKgListidByGid.put(id, lid);
                if (!gc.isEmpty()) sKgListidByGid.put(gc, lid);   // 旧版存过的收藏记录 id 也认
                if (!cgid.isEmpty()) sKgListidByGid.put(cgid, lid);
            }
            String name = val(it, "name");
            if (name.isEmpty()) name = val(it, "listname");
            if (name.isEmpty()) name = val(it, "title");
            if (dbg < 6 && (!cgid.isEmpty() || !gc.isEmpty())) {
                dbg++;
                favLog("kgPl name=" + name + " gc=" + gc + " create_gid=" + cgid
                        + " listid=" + val(it, "listid") + " create_listid=" + val(it, "list_create_listid"));
            }
            if (!id.isEmpty() && !name.isEmpty()) out.add(new String[]{name, id});
        }
        return out.toArray(new String[0][]);
    }

    private static Page kgPlaylistTracks(String id) throws Exception {
        return kgPlaylistTracks(sSource, id);
    }

    /** 6.7.30：按 global_collection_id 取歌单曲目（一页页翻，每页 100，上限 30 页）。
     *  path 给 "/pubsongs/v2/get_other_list_file_nofilt"（直连）或 "/playlist/track/all"
     *  （网关别名，上游同一个接口 —— legacy v5 注释里写着直连 pubsongs 有时 404）。 */
    private static void kgTracksByGid(int src, String path, String id, Page page,
                                     java.util.HashSet<String> seen) {
        try {
            final String token = kgTokenFor(src);
            final String uid = kgUidFor(src);
            if (token.isEmpty()) return;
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
            // 6.5.90：以前只拉一页 pagesize=100 → 用户实报「收藏（我喜欢）只能听前 100 首」。
            // 现在按 begin_idx 翻页，直到返回不足一页（上限 30 页 = 3000 首）。
            for (int pg = 0; pg < 30; pg++) {
                p.put("begin_idx", String.valueOf(pg * 100));
                JSONObject j;
                try {
                    j = new JSONObject(kgRequest(src, "GET", path, p, null, ""));
                } catch (Throwable t) {
                    // 6.7.30：非 JSON（例如 404 文本）以前会直接抛到上层 → 只见 toast，日志无痕
                    favLog("kgTracksByGid NONJSON src=" + src + " path=" + path + " id=" + id + " pg=" + pg + " " + t);
                    return;
                }
                JSONObject data = j.optJSONObject("data");
                JSONArray list = firstArray(data, "info", "list", "songs");
                if (list == null || list.length() == 0) {
                    if (pg == 0) {
                        final String rw = j.toString();
                        favLog("kgPlaylistTracks empty src=" + src + " path=" + path + " id=" + id + " raw="
                                + (rw.length() > 200 ? rw.substring(0, 200) : rw));   // 6.7.19 诊断
                    }
                    break;
                }
                int added = kgAddSongs(src, list, page, seen);
                if (list.length() < 100) break;
                if (added == 0) break;
            }
        } catch (Throwable t) {
            favLog("kgTracksByGid ERR src=" + src + " path=" + path + " id=" + id + " " + t);
        }
    }

    /** 6.7.30：把一页歌曲数组塞进 Page（去重/封面/状态都记）。返回新增条数。 */
    private static int kgAddSongs(int src, JSONArray list, Page page, java.util.HashSet<String> seen) {
        int added = 0;
        for (int i = 0; i < list.length(); i++) {
            JSONObject s = list.optJSONObject(i);
            if (s == null) continue;
            String hash = val(s, "hash").toLowerCase();
            if (hash.isEmpty()) continue;
            if (!seen.add(hash)) continue;   // 翻页边界重复的跳过
            added++;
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
            String cov = kgCoverOf(s);
            rememberCover(src, hash, cov);
        }
        return added;
    }

    /** 6.7.30：第三路 —— 用数字 listid 走 /v4/get_list_all_file（md3Music 的主路：
     *  收藏/订阅的歌单只有「订阅后的 listid」这一套能取到曲目）。 */
    private static void kgTracksByListid(int src, String listid, Page page, java.util.HashSet<String> seen) {
        try {
            final String token = kgTokenFor(src);
            final String uid = kgUidFor(src);
            if (token.isEmpty() || listid.isEmpty()) return;
            final TreeMap<String, String> p = kgParams(src == 0 ? 3116 : 1005, src == 0 ? 11440 : 20489);
            p.put("token", token);
            p.put("userid", uid);
            p.put("area_code", "1");
            p.put("plat", "1");
            for (int pg = 1; pg <= 10; pg++) {
                final String body = "{\"listid\":\"" + esc(listid) + "\",\"userid\":"
                        + (uid.isEmpty() ? "0" : uid) + ",\"type\":0,\"page\":" + pg
                        + ",\"pagesize\":200,\"area_code\":1,\"allplatform\":1,\"show_cover\":1"
                        + ",\"show_relate_goods\":0,\"token\":\"" + esc(token) + "\"}";
                JSONObject j;
                try {
                    j = new JSONObject(kgRequest(src, "POST", "/v4/get_list_all_file", p, body,
                            "cloudlist.service.kugou.com"));
                } catch (Throwable t) {
                    favLog("kgTracksByListid NONJSON src=" + src + " listid=" + listid + " " + t);
                    return;
                }
                final JSONObject data = j.optJSONObject("data");
                final JSONArray list = firstArray(data, "info", "songs", "list");
                if (list == null || list.length() == 0) {
                    if (pg == 1) {
                        final String rw = j.toString();
                        favLog("kgTracksByListid empty src=" + src + " listid=" + listid + " raw="
                                + (rw.length() > 200 ? rw.substring(0, 200) : rw));
                    }
                    break;
                }
                kgAddSongs(src, list, page, seen);
                if (list.length() < 200) break;
            }
        } catch (Throwable t) { favLog("kgTracksByListid ERR src=" + src + " listid=" + listid + " " + t); }
    }

    private static Page kgPlaylistTracks(int src, String id) throws Exception {
        Page page = new Page();
        String token = kgTokenFor(src);
        if (token.isEmpty()) return page;
        final java.util.HashSet<String> seen = new java.util.HashSet<>();
        // 6.7.30：三条腿，任一条拿到曲目就收工
        // ① 直连 pubsongs（原来这条）② 网关 /playlist/track/all（上游同一个接口，兜路由）
        // ③ 数字 listid。全部为空就把三路的诊断都留在 fav.log 里。
        kgTracksByGid(src, "/pubsongs/v2/get_other_list_file_nofilt", id, page, seen);
        if (page.t.isEmpty()) kgTracksByGid(src, "/playlist/track/all", id, page, seen);
        if (page.t.isEmpty()) {
            final String lid = sKgListidByGid.get(id);
            if (lid != null && !lid.isEmpty()) kgTracksByListid(src, lid, page, seen);
        }
        if (page.t.isEmpty()) {
            favLog("kgPlaylistTracks ALLEMPTY src=" + src + " id=" + id + " listid=" + sKgListidByGid.get(id));
        }
        return page;
    }

    private static void loadPlaylistsAsync(final int src) {
        boolean ok = (src == 2 && !sNECookie.isEmpty()) || (src == 4 && !sQQCookie.isEmpty())
                || (src == 6 && !sYTCookie.isEmpty())
                || (src == 5 && !sSPCookie.isEmpty())   // 6.5.88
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
                    // 6.7.43：收藏页只显示用户真实收藏/自建的歌单，绝不把「更多」里的推荐歌单（推荐 · …）塞进来。
                    String[][] pls = src == 2 ? nePlaylists() : src == 4 ? qqPlaylists()
                            : src == 6 ? ytPlaylists()
                            : src == 5 ? spPlaylists()
                            : (src == 0 || src == 1) ? kgPlaylists() : new String[0][];
                    favLog("loadPlaylists src=" + src + " realCount=" + (pls == null ? -1 : pls.length));
                    final String[][] plsF = pls;
                    sMain.post(new Runnable() {
                        @Override public void run() {
                            if (loadingToken >= 0) endListLoading(loadingToken);
                            if (sSource == src && sTab == 3) applyPlaylists(plsF);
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

    /** 6.7.7：打开的歌单就是当前「收藏位置」时，把它的曲目直接标成已收藏
     *  （不用等整份收藏集在后台拉完，否则刚打开那一瞬行爱心全是空的）。 */
    private static void markFavsForOpenPlaylist(int src, String id, Page page) {
        try {
            if (page == null || page.p.isEmpty()) return;
            final String tg = favTarget(src);
            if (tg.isEmpty() || "collection".equals(tg) || !tg.equals(id)) return;
            int added = 0;
            for (int i = 0; i < page.p.size(); i++) {
                final String tid = page.p.get(i);
                if (tid == null || tid.isEmpty()) continue;
                if (sFavIds.add(src + ":" + tid)) added++;
            }
            favLog("markFavs open-pl src=" + src + " n=" + added + " pl=" + id);
            final java.util.HashSet<String> fs = sFavSet.get(src);
            if (fs != null) for (int i = 0; i < page.p.size(); i++) fs.add(page.p.get(i));
        } catch (Throwable ignored) {}
    }

    private static void openPlaylistAsync(final int idx) {
        if ((sSource != 2 && sSource != 4 && sSource != 6 && sSource != 5 && sSource != 0 && sSource != 1)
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
                                markFavsForOpenPlaylist(plSrc, id, page);   // 6.7.7
                                setDisplay(page);
                                if (page.t.isEmpty()) toast("歌单为空");
                            }
                        }
                    });
                } catch (final Throwable t) {
                    favLog("openPlaylist ERR src=" + plSrc + " id=" + id + " " + t);   // 6.7.30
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

    /** 6.6.2：把曲目真正加进指定歌单（pathfinder addToPlaylist，hash 从 web-player JS 取）。 */
    private static void spAddToPlaylist(String playlistId, String trackId) throws Exception {
        final String vars = "{\"playlistUri\":\"spotify:playlist:" + playlistId + "\""
                + ",\"playlistItemUris\":[\"spotify:track:" + trackId + "\"]"
                + ",\"newPosition\":{\"moveType\":\"BOTTOM_OF_PLAYLIST\",\"fromUid\":null}"
                + ",\"interactionId\":null}";
        spGqlChecked("addToPlaylist", vars,
                "b907ad6b088d5bf7680fa81198996d58398c2d55dfcdf59fcc959e0be98a418a");
        favLog("spAddToPlaylist ok pl=" + playlistId + " tr=" + trackId);
    }

    /** 6.6.2：从歌单里移除曲目（要先拿到 playlist item 的 uid）。 */
    private static boolean spRemoveFromPlaylist(String playlistId, String trackId) throws Exception {
        final String uid = spPlaylistUidOf(playlistId, trackId);
        if (uid == null || uid.isEmpty()) {
            favLog("spRemoveFromPlaylist no-uid pl=" + playlistId + " tr=" + trackId);
            return false;
        }
        final String vars = "{\"playlistUri\":\"spotify:playlist:" + playlistId + "\""
                + ",\"uids\":[\"" + uid + "\"]}";
        spGqlChecked("removeFromPlaylist", vars,
                "b907ad6b088d5bf7680fa81198996d58398c2d55dfcdf59fcc959e0be98a418a");
        favLog("spRemoveFromPlaylist ok pl=" + playlistId + " tr=" + trackId);
        return true;
    }

    /** 6.6.2：在歌单内容里找这首歌的 playlist item uid。 */
    private static String spPlaylistUidOf(String playlistId, String trackId) throws Exception {
        final String want = "spotify:track:" + trackId;
        for (int off = 0; off < 500; off += 100) {
            final String vars = "{\"uri\":\"spotify:playlist:" + playlistId + "\",\"offset\":" + off
                    + ",\"limit\":100,\"includeEpisodeContentRatingsV2\":false}";
            final JSONObject d = spGqlChecked("fetchPlaylistContents", vars,
                    "5c94045b048151be305a86df3e5c339309cbe07082e2f7975dbf14b055b06e6b");
            final String u = spFindUidForUri(d, want, 0);
            if (u != null && !u.isEmpty()) return u;
            if (d.toString().indexOf(want) < 0) break;
        }
        return "";
    }

    private static String spFindUidForUri(Object node, String wantUri, int depth) {
        if (node == null || depth > 22) return "";
        try {
            if (node instanceof JSONArray) {
                final JSONArray a = (JSONArray) node;
                for (int i = 0; i < a.length(); i++) {
                    final String u = spFindUidForUri(a.opt(i), wantUri, depth + 1);
                    if (u != null && !u.isEmpty()) return u;
                }
            } else if (node instanceof JSONObject) {
                final JSONObject o = (JSONObject) node;
                if (wantUri.equals(o.optString("uri", ""))) {
                    final String uid = o.optString("uid", "");
                    if (!uid.isEmpty()) return uid;
                }
                final JSONArray keys = o.names();
                if (keys != null) for (int i = 0; i < keys.length(); i++) {
                    final Object v = o.opt(keys.optString(i));
                    if (v instanceof JSONObject || v instanceof JSONArray) {
                        final String u = spFindUidForUri(v, wantUri, depth + 1);
                        if (u != null && !u.isEmpty()) return u;
                    }
                }
            }
        } catch (Throwable ignored) {}
        return "";
    }

    private static final java.util.HashMap<String, java.util.HashSet<String>> sSpPlCache =
            new java.util.HashMap<>();
    private static final java.util.HashMap<String, Long> sSpPlCacheAt = new java.util.HashMap<>();

    /** 6.6.1：Spotify「我喜欢的音乐」曲目。REST /me/tracks 一律 429，改走 pathfinder fetchLibraryTracks。 */
    private static Page spLikedTracks(int limit) throws Exception {
        final Page p = new Page();
        final int want = Math.max(50, Math.min(limit, 2000));
        for (int off = 0; off < want; off += 50) {
            final JSONObject d = spGqlChecked("fetchLibraryTracks",
                    "{\"offset\":" + off + ",\"limit\":50}",
                    "087278b20b743578a6262c2b0b4bcd20d879c503cc359a2285baf083ef944240");
            final Page one = new Page();
            try {
                final JSONObject me = d.optJSONObject("me");
                final JSONObject lib = me == null ? null : me.optJSONObject("library");
                final JSONObject tr = lib == null ? null : lib.optJSONObject("tracks");
                final JSONArray items = tr == null ? null : tr.optJSONArray("items");
                if (items != null) for (int i = 0; i < items.length(); i++) {
                    final JSONObject it = items.optJSONObject(i);
                    if (it == null) continue;
                    JSONObject t = it.optJSONObject("track");
                    if (t == null) t = it;
                    String id = t.optString("id", "");
                    if (id.isEmpty()) {
                        final String u = t.optString("uri", "");
                        if (u.startsWith("spotify:track:")) id = u.substring(14);
                    }
                    final String nm = t.optString("name", "");
                    if (id.isEmpty() || nm.isEmpty()) continue;
                    String ar = "";
                    final JSONObject arts = t.optJSONObject("artists");
                    final JSONArray ai = arts == null ? null : arts.optJSONArray("items");
                    if (ai != null && ai.length() > 0) {
                        final JSONObject a0 = ai.optJSONObject(0);
                        final JSONObject pr = a0 == null ? null : a0.optJSONObject("profile");
                        if (pr != null) ar = pr.optString("name", "");
                        if (ar.isEmpty() && a0 != null) ar = a0.optString("name", "");
                    }
                    String al = "";
                    JSONObject alb = t.optJSONObject("albumOfTrack");
                    if (alb == null) alb = t.optJSONObject("album");
                    if (alb != null) al = alb.optString("name", "");
                    one.t.add(nm); one.a.add(ar); one.b.add(al); one.p.add(id);
                    rememberCover(5, id, spFindUrlDeep(t, 0));
                }
            } catch (Throwable ignored) {}
            if (one.t.isEmpty()) collectSpTracks(d, one, 0);   // 结构变了就退回通用递归提取
            int added = 0;
            for (int i = 0; i < one.t.size(); i++) {
                final String tid = one.p.get(i);
                if (tid == null || tid.isEmpty() || p.p.contains(tid)) continue;
                p.t.add(one.t.get(i));
                p.a.add(i < one.a.size() ? one.a.get(i) : "");
                p.b.add(i < one.b.size() ? one.b.get(i) : "");
                p.p.add(tid);
                added++;
            }
            if (one.t.size() < 50 || added == 0) break;
        }
        return p;
    }

    /** 6.6.1：从 libraryV3 的返回里递归挑出「名字 + 歌单 id」。 */
    private static void spCollectPlaylists(Object node, ArrayList<String[]> out, int depth) {
        if (node == null || depth > 20 || out.size() > 200) return;
        try {
            if (node instanceof JSONArray) {
                final JSONArray a = (JSONArray) node;
                for (int i = 0; i < a.length(); i++) spCollectPlaylists(a.opt(i), out, depth + 1);
            } else if (node instanceof JSONObject) {
                final JSONObject o = (JSONObject) node;
                final String uri = o.optString("uri", "");
                final String name = o.optString("name", "");
                if (uri.startsWith("spotify:playlist:") && !name.isEmpty()) {
                    final String id = uri.substring("spotify:playlist:".length());
                    boolean dup = false;
                    for (String[] e : out) if (e[1].equals(id)) { dup = true; break; }
                    if (!dup) out.add(new String[]{name, id});
                } else if (uri.endsWith(":collection")) {
                    // 6.6.2：「我喜欢的音乐」改从 libraryV3 的真实节点取，不再硬造
                    boolean dup = false;
                    for (String[] e : out) if ("collection".equals(e[1])) { dup = true; break; }
                    if (!dup) out.add(new String[]{name.isEmpty() ? "我喜欢的音乐" : name, "collection"});
                }
                final JSONArray keys = o.names();
                if (keys != null) for (int i = 0; i < keys.length(); i++) {
                    final Object v = o.opt(keys.optString(i));
                    if (v instanceof JSONObject || v instanceof JSONArray) spCollectPlaylists(v, out, depth + 1);
                }
            }
        } catch (Throwable ignored) {}
    }

    /** 6.7.4：网易云「推荐歌单」(/api/personalized/playlist)。 */
    private static String[][] neRecPlaylists() {
        final java.util.ArrayList<String[]> out = new java.util.ArrayList<>();
        try {
            final JSONObject j = new JSONObject(http("GET",
                    "https://music.163.com/api/personalized/playlist?limit=12", neH(), null));
            final JSONArray a = j.optJSONArray("result");
            if (a != null) for (int i = 0; i < a.length(); i++) {
                final JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                final String id = String.valueOf(o.optLong("id"));
                final String nm = o.optString("name", "");
                if (!id.isEmpty() && !nm.isEmpty()) out.add(new String[]{nm, id});
            }
        } catch (Throwable t) { favLog("neRecPlaylists ERR " + t); }
        return out.toArray(new String[0][]);
    }

    /** 6.7.4：酷狗「推荐歌单」(m.kugou.com/plist/index)。 */
    private static String[][] kgRecPlaylists() {
        final java.util.ArrayList<String[]> out = new java.util.ArrayList<>();
        try {
            final JSONObject j = new JSONObject(http("GET",
                    "https://m.kugou.com/plist/index?json=true",
                    "User-Agent: Mozilla/5.0 (iPhone; CPU iPhone OS 16_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/16.0 Mobile/15E148 Safari/604.1", null));
            final JSONObject pl = j.optJSONObject("plist");
            final JSONObject list = pl == null ? null : pl.optJSONObject("list");
            final JSONArray info = list == null ? null : list.optJSONArray("info");
            if (info != null) for (int i = 0; i < info.length(); i++) {
                final JSONObject o = info.optJSONObject(i);
                if (o == null) continue;
                String id = o.optString("global_specialid", "");
                if (id.isEmpty()) id = o.optString("specialid", "");
                final String nm = o.optString("specialname", "");
                final String intro = o.optString("intro", "");
                if (!id.isEmpty() && !nm.isEmpty()) out.add(new String[]{nm, id, intro});
            }
        } catch (Throwable t) { favLog("kgRecPlaylists ERR " + t); }
        return out.toArray(new String[0][]);
    }

    /** 6.7.4：QQ 音乐「分类歌单」(fcg_get_diss_by_tag，加 outCharset=utf-8 否则是 GBK 乱码)。 */
    private static String[][] qqRecPlaylists() {
        final java.util.ArrayList<String[]> out = new java.util.ArrayList<>();
        try {
            final JSONObject j = new JSONObject(http("GET",
                    "https://c.y.qq.com/splcloud/fcgi-bin/fcg_get_diss_by_tag.fcg?categoryId=10000000"
                            + "&sortId=5&sin=0&ein=29&format=json&inCharset=utf8&outCharset=utf-8",
                    qqH() + "\nReferer: https://y.qq.com/", null));
            final JSONObject d = j.optJSONObject("data");
            final JSONArray list = d == null ? null : d.optJSONArray("list");
            if (list != null) for (int i = 0; i < list.length(); i++) {
                final JSONObject o = list.optJSONObject(i);
                if (o == null) continue;
                final String id = o.optString("dissid", "");
                final String nm = o.optString("dissname", "");
                if (!id.isEmpty() && !nm.isEmpty()) out.add(new String[]{nm, id});
            }
        } catch (Throwable t) { favLog("qqRecPlaylists ERR " + t); }
        return out.toArray(new String[0][]);
    }

    /** 6.6.3：Spotify 自动生成的推荐歌单（home 里的 Daily Mix / Discover Weekly 等）。 */
    private static String[][] spRecPlaylists() {
        final ArrayList<String[]> out = new ArrayList<>();
        try {
            final String vars = spHomeVars();
            final JSONObject d = spGqlChecked("home", vars,
                    "b15801631eddd11480e2ffff75f2e7e68678c3f2fa4e9893829ee6b7dff1ff0b");
            spCollectPlaylists(d, out, 0);
            if (out.isEmpty()) {
                final JSONObject hh = d.optJSONObject("home");
                favLog("spRecPlaylists empty typename=" + (hh == null ? "null" : hh.optString("__typename", "?"))
                        + " len=" + d.toString().length());
            }
        } catch (Throwable t) { favLog("spRecPlaylists ERR " + t); }
        return out.toArray(new String[0][]);
    }

    /** 6.6.3：YouTube Music 自动生成的推荐歌单（Mixed for you 等）。 */
    private static String[][] ytRecPlaylists() {
        final ArrayList<String[]> out = new ArrayList<>();
        try {
            final JSONObject j = ytBrowse("FEmusic_home");
            ytCollectPlaylistCards(j, out, 0);
        } catch (Throwable t) { spDiag("ytRecPlaylists ERR " + t); }
        return out.toArray(new String[0][]);
    }

    /** 6.5.88：Spotify 歌单目录（名字 + id）。6.6.1 改走 pathfinder libraryV3（REST 一律 429）。 */
    private static String[][] spPlaylists() {
        final ArrayList<String[]> out = new ArrayList<>();
        boolean libOk = false;
        try {
            final JSONObject d = spGqlChecked("libraryV3",
                    "{\"filters\":[],\"order\":null,\"textFilter\":null,"
                            + "\"features\":[\"LIKED_SONGS\",\"LIKED_SONGS_V2\",\"PRERELEASES\",\"PRERELEASES_V2\",\"EVENTS\"],"
                            + "\"limit\":100,\"offset\":0,\"flatten\":false,\"expandedFolders\":null,"
                            + "\"folderUri\":null,\"includeFoldersWhenFlattening\":true}",
                    "83c39c86ce0bd2f045ba068154ef1bf7a75483951fa1c7f1bf28a77b9540f38c");
            spCollectPlaylists(d, out, 0);
            libOk = true;
        } catch (Throwable t) { favLog("spPlaylists v3 ERR " + t); }
        if (out.isEmpty()) {
            try {
                final JSONObject j = spGet("/me/playlists?limit=50");
                final JSONArray its = j.optJSONArray("items");
                if (its != null) for (int i = 0; i < its.length(); i++) {
                    final JSONObject it = its.optJSONObject(i);
                    if (it == null) continue;
                    final String id = it.optString("id", "");
                    if (id.isEmpty()) continue;
                    String nm = it.optString("name", "");
                    if (nm == null || nm.isEmpty()) nm = "歌单";
                    out.add(new String[]{nm, id});
                }
                libOk = true;
            } catch (Throwable t) { favLog("spPlaylists ERR " + t); }
        }
        // 6.6.2：不再硬造「我喜欢的音乐」。只有 libraryV3 里真读到 collection 节点才显示（并排第一）
        boolean hasCol = false;
        for (int i = 0; i < out.size(); i++) {
            if ("collection".equals(out.get(i)[1])) {
                hasCol = true;
                if (i > 0) { final String[] e = out.remove(i); out.add(0, e); }
                break;
            }
        }
        if (libOk && !hasCol) favLog("spPlaylists no-collection-node size=" + out.size());
        return out.toArray(new String[0][]);
    }

    private static Page playlistTracksFor(int src, String id) throws Exception {
        if (src == 2) return nePlaylistTracks(id);
        if (src == 4) return qqPlaylistTracks(id);
        if (src == 5) return spPlaylistTracks(id, 2000);  // 6.7.2：原本 100 封顶，改大
        if (src == 6) return ytPlaylistTracks(id.startsWith("VL") ? id : "VL" + id);
        if (src == 0 || src == 1) return kgPlaylistTracks(src, id);
        return new Page();
    }

    /** 6.5.54：YouTube Music 收藏页数据（喜欢的音乐 + 账号歌单）。 */
    private static void ytCollectPlaylistCards(Object node, ArrayList<String[]> out, int depth) {
        if (node == null || depth > 24 || out.size() > 80) return;
        try {
            if (node instanceof JSONArray) {
                JSONArray a = (JSONArray) node;
                for (int i = 0; i < a.length(); i++) ytCollectPlaylistCards(a.opt(i), out, depth + 1);
            } else if (node instanceof JSONObject) {
                JSONObject o = (JSONObject) node;
                JSONObject nav = o.optJSONObject("navigationEndpoint");
                JSONObject be = nav == null ? null : nav.optJSONObject("browseEndpoint");
                String bid = be == null ? "" : be.optString("browseId", "");
                if (bid.startsWith("VL")) {
                    String nm = "";
                    JSONObject tr = o.optJSONObject("title");
                    if (tr != null) {
                        JSONArray runs = tr.optJSONArray("runs");
                        if (runs != null) for (int i = 0; i < runs.length(); i++) {
                            JSONObject ro = runs.optJSONObject(i);
                            if (ro != null) nm += ro.optString("text", "");
                        }
                        if (nm.isEmpty()) nm = tr.optString("simpleText", "");
                    }
                    if (nm.isEmpty()) {
                        JSONObject txt = o.optJSONObject("text");
                        if (txt != null) nm = txt.optString("simpleText", "");
                    }
                    if (!nm.isEmpty()) {
                        boolean dup = false;
                        for (int i = 0; i < out.size(); i++) if (out.get(i)[1].equals(bid)) { dup = true; break; }
                        if (!dup) out.add(new String[]{nm, bid});
                    }
                }
                JSONArray keys = o.names();
                if (keys != null) for (int i = 0; i < keys.length(); i++) {
                    Object v = o.opt(keys.optString(i));
                    if (v instanceof JSONObject || v instanceof JSONArray) ytCollectPlaylistCards(v, out, depth + 1);
                }
            }
        } catch (Throwable ignored) {}
    }

    private static String[][] ytPlaylists() throws Exception {
        final ArrayList<String[]> out = new ArrayList<>();
        final String fallbackNm = "\u559c\u6b22\u7684\u97f3\u4e50";
        try {
            JSONObject j = ytBrowse("FEmusic_liked_playlists");
            String raw = j.toString();
            try {
                FileOutputStream lf = new FileOutputStream(new File(sDataDir, "selftest_ytlib.json"));
                lf.write(raw.getBytes("UTF-8"));
                lf.close();
            } catch (Throwable ignored) {}
            spDiag("ytLib rawlen=" + raw.length() + " hasAuth=" + (!ytAuthH().isEmpty())
                    + " twoRow=" + (raw.indexOf("musicTwoRowItemRenderer") >= 0)
                    + " respShelf=" + (raw.indexOf("musicShelfRenderer") >= 0)
                    + " grid=" + (raw.indexOf("gridRenderer") >= 0));
            ytCollectPlaylistCards(j, out, 0);
            // 找服务端返回的 VLLM 真实名称；没有时兜底放在第一行
            String realDefNm = "";
            for (int i = 0; i < out.size(); i++) {
                if ("VLLM".equals(out.get(i)[1])) {
                    realDefNm = out.get(i)[0];
                    if (i > 0) { final String[] e0 = out.remove(i); out.add(0, e0); }
                    break;
                }
            }
            if (realDefNm.isEmpty()) out.add(0, new String[]{fallbackNm, "VLLM"});
            sDefaultFavLabel[6] = realDefNm.isEmpty() ? fallbackNm : realDefNm;
            favLog("ytPlaylists library VLLM=" + sDefaultFavLabel[6] + " totalCards=" + out.size());
        } catch (Throwable e) {
            spDiag("ytLib FAIL " + e);
            out.add(0, new String[]{fallbackNm, "VLLM"});
        }
        return out.toArray(new String[0][]);
    }

    private static void persistHomeTab(int tab, boolean mineOpen) {
        if (sPrefs == null) return;
        try {
            sPrefs.edit().putInt("ui_home_tab", tab).putBoolean("ui_mine_open", mineOpen).apply();
        } catch (Throwable ignored) {}
    }

    private static void showTab(int tab) {
        cancelListLoading();
        sTab = tab;
        if (tab == 0 || tab == 1) sLastHomeTab = tab;
        persistHomeTab(tab, false);
        sTab = tab;
        persistHomeTab(tab, false);
        if (tab == 1) {
            if (sSource == 3) {
                DT.clear(); DA.clear(); DB.clear(); DP.clear(); pushList();
            } else {
                final int rt = curRecTab(sSource);
                showTodayList(sSource, rt);
                scrollToCurrentIfInToday(sSource, rt);
                loadRecTabAsync(sSource, rt);
            }
        } else if (tab == 0) {
            setDisplay(sSearchPage);
        } else if (tab == 3) {
            sQueueView = false;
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
            sPlayRecTab = curRecTab(sSource);
            sPlayRecKey = recTabKey(sSource, sPlayRecTab);
            sPlayRecPinId = sRecPin.get(sSource) == null ? "" : sRecPin.get(sSource);
        } else {
            sPlayRecSrc = -1;
            sPlayRecTab = -1;
            sPlayRecKey = "";
            sPlayRecPinId = "";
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
        final int version = sPlaylistVersion;
        sAppendStartIdx = T.size();
        final String recKey = currentPlayRecKey();
        final String recPinId = (sPlayRecPinId != null && !sPlayRecPinId.isEmpty()) ? sPlayRecPinId : sRecPin.get(src);
        final String recPinForKey = (recKey != null && recKey.startsWith("pin")) ? recPinId : "";
        // 拉取目标下标（按固定档语义；置顶歌单则用置顶 id 对应的歌单接口，拉空再退猜你喜欢）
        final boolean isPinKey = (recKey != null && recKey.startsWith("pin") && recPinForKey != null && !recPinForKey.isEmpty());
        final int tabIdx = isPinKey ? 0 : recTabOfKey(src, recKey, recPinId);
        final boolean visibleToday = screenShowsToday(src, recKey);
        final int loadingToken = visibleToday ? beginListLoading() : -1;
        sRecExtending = true;
        try { toast("正在加载更多推荐…"); } catch (Throwable ignored) {}
        new Thread(new Runnable() {
            @Override public void run() {
                Page more = null;
                try {
                    if (isPinKey) more = playlistTracksFor(src, recPinForKey);
                    else more = recPageFor(src, Math.max(0, Math.min(2, tabIdx)));
                } catch (Throwable ignored) {}
                if (more == null || more.t.isEmpty()) {
                    try { more = recPageFor(src, (Math.max(0, tabIdx) + 1) % 3); } catch (Throwable ignored) {}
                }
                final Page m = more;
                sMain.post(new Runnable() {
                    @Override public void run() {
                        sRecExtending = false;
                        if (loadingToken >= 0) endListLoading(loadingToken);
                        // 队列已被用户换歌单/插歌作废旧续接时：仍然把新拉的歌并进今日歌单落盘，
                        // 但不改当前队列、不跳播放位置。
                        final boolean staleQueue = (version != sPlaylistVersion || sPlayRecSrc != src);
                        if (m == null || m.t.isEmpty()) {
                            if (!staleQueue) {
                                try { toast("没有更多推荐了"); } catch (Throwable ignored) {}
                                stopPlayerOnly();
                            }
                            return;
                        }
                        // 1) 先把新歌落盘进今日歌单（按身份键，不受当前置顶开关影响）——修「队列有、歌单文件没有」
                        mergeTodayKey(src, recKey, m, false, recPinForKey);
                        reconcileQueueIntoToday(src, recKey);
                        if (staleQueue) return;
                        // 2) 追加进播放队列 T（按 locator / 标题去重）
                        int added = 0;
                        for (int i = 0; i < m.t.size(); i++) {
                            final String tt = m.t.get(i) == null ? "" : m.t.get(i);
                            if (tt.isEmpty()) continue;
                            final String ml = i < m.p.size() && m.p.get(i) != null ? m.p.get(i) : "";
                            boolean dup = false;
                            for (int k = 0; k < T.size(); k++) {
                                final String kl = k < P.size() && P.get(k) != null ? P.get(k) : "";
                                if (!ml.isEmpty() ? ml.equals(kl) : tt.equals(T.get(k))) { dup = true; break; }
                            }
                            if (dup) continue;
                            T.add(tt);
                            A.add(i < m.a.size() ? m.a.get(i) : "");
                            B.add(i < m.b.size() ? m.b.get(i) : "");
                            P.add(ml);
                            added++;
                        }
                        // 3) 若当前屏幕正好在显示这份今日歌单，直接用今日歌单整表刷新（两边永远一致）
                        if (sSource == src && sTab == 1 && !sQueueView && !sRecMore
                                && screenShowsToday(src, recKey)) {
                            showTodayKey(src, recKey, recPinForKey);
                        } else if (sSource == src && sTab == 1 && !sQueueView && !sRecMore) {
                            pushList();
                        }
                        updateControls();
                        if (added > 0) playIndex(startIdxCompat());
                        else {
                            try { toast("没有更多推荐了"); } catch (Throwable ignored) {}
                            stopPlayerOnly();
                        }
                    }
                });
            }
        }).start();
        return true;
    }

    private static int sAppendStartIdx = 0;
    private static int startIdxCompat() { return Math.max(0, sAppendStartIdx); }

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
            for (String line : hdrSplit(headers)) {
                if (line == null) continue;
                line = line.trim();
                if (line.isEmpty()) continue;
                int k = line.indexOf(':');
                if (k > 0) {
                    try { c.setRequestProperty(line.substring(0, k).trim(), hdrClean(line.substring(k + 1))); } catch (Throwable ignored) {}
                }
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
            for (String line : hdrSplit(headers)) {
                if (line == null) continue;
                line = line.trim();
                if (line.isEmpty()) continue;
                int k = line.indexOf(':');
                if (k > 0) {
                    try { c.setRequestProperty(line.substring(0, k).trim(), hdrClean(line.substring(k + 1))); } catch (Throwable ignored) {}
                }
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
            if (s >= 0 && s <= 6) return s;
        }
        return fallback;
    }

    private static String tokenLocator(String p, int fallback) {
        if (p != null && p.length() > 3 && p.charAt(0) == 'x' && p.charAt(2) == ':') {
            final int s = p.charAt(1) - '0';
            if (s >= 0 && s <= 6) return p.substring(3);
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
        loadCoverAsync(src, id, false);
    }

    private static File coverCacheFile(String url) {
        if (url == null || url.isEmpty() || sDataDir == null || sDataDir.isEmpty()) return null;
        return new File(new File(sDataDir, "covers"), md5Hex(url) + ".jpg");
    }

    private static void applyCoverPath(final int src, final String id, final String path) {
        sMain.post(new Runnable() {
            @Override public void run() {
                if (sPlaySrc == src && id.equals(sPlayId)) UiShell.setCover(path);
            }
        });
    }

    private static void reloadCoverAfterLookup(final int src, final String id) {
        sMain.post(new Runnable() {
            @Override public void run() { loadCoverAsync(src, id, true); }
        });
    }

    /** 6.7.39：记住已回查过、确实无封面的曲目，避免同一首反复打接口。 */
    private static final java.util.Set<String> sCoverLookupMiss =
            java.util.Collections.synchronizedSet(new java.util.HashSet<String>());

    private static void loadCoverAsync(final int src, final String id, final boolean afterLookup) {
        if (id == null || id.isEmpty()) return;
        if (!sCoverLoad) {
            applyCoverPath(src, id, "");
            return;
        }
        if (src == 3) {
            applyCoverPath(src, id, localCoverFile(id));
            return;
        }
        String coverUrlTmp = sCoverUrls.get(src + "|" + id);
        if (src == 6 && (coverUrlTmp == null || coverUrlTmp.isEmpty())) {
            rememberCover(6, id, "https://i.ytimg.com/vi/" + id + "/hqdefault.jpg");
            coverUrlTmp = sCoverUrls.get(src + "|" + id);
        }
        final String url = coverUrlTmp;
        if (url == null || url.isEmpty()) {
            if (afterLookup || sCoverLookupMiss.contains(src + "|" + id)) {
                favLog("cover no-url src=" + src + " id=" + id + (afterLookup ? " afterLookup" : " knownMiss"));
                applyCoverPath(src, id, "");
                return;
            }
            sCoverLookupMiss.add(src + "|" + id);
            if (src == 2 || src == 5 || src == 0 || src == 1 || src == 4) {
                new Thread(new Runnable() {
                    @Override public void run() {
                        boolean ok = false;
                        try {
                            if (src == 2) {
                                JSONObject j = new JSONObject(http("GET",
                                        "https://music.163.com/api/song/detail?ids="
                                                + java.net.URLEncoder.encode("[" + id + "]", "UTF-8"),
                                        neH(), null));
                                JSONArray songs = j.optJSONArray("songs");
                                JSONObject s0 = songs == null ? null : songs.optJSONObject(0);
                                JSONObject al = s0 == null ? null : s0.optJSONObject("album");
                                if (al == null && s0 != null) al = s0.optJSONObject("al");
                                String pic = al == null ? "" : val(al, "picUrl");
                                if (!pic.isEmpty()) { rememberCover(2, id, pic); ok = true; }
                            } else if (src == 5) {
                                JSONObject j = new JSONObject(http("GET",
                                        "https://api.spotify.com/v1/tracks/" + id,
                                        "Authorization: Bearer " + spToken() + "\nUser-Agent: " + ua(), null));
                                JSONObject al = j.optJSONObject("album");
                                JSONArray imgs = al == null ? null : al.optJSONArray("images");
                                JSONObject i0 = imgs == null ? null : imgs.optJSONObject(0);
                                String pic = i0 == null ? "" : i0.optString("url", "");
                                if (!pic.isEmpty()) { rememberCover(5, id, pic); ok = true; }
                            } else if (src == 0 || src == 1) {
                                JSONObject info = new JSONObject(http("GET",
                                        "https://m.kugou.com/app/i/getSongInfo.php?cmd=playInfo&hash="
                                                + java.net.URLEncoder.encode(id, "UTF-8") + "&from=mkugou",
                                        kgH(), null));
                                String cv = val(info, "album_img");
                                if (cv.isEmpty()) cv = val(info, "imgUrl");
                                if (cv.isEmpty()) cv = val(info, "imgurl");
                                if (!cv.isEmpty()) { rememberCover(src, id, cv); ok = sCoverUrls.get(src + "|" + id) != null; }
                            } else if (src == 4) {
                                JSONObject j = new JSONObject(http("GET",
                                        "https://c.y.qq.com/v8/fcg-bin/fcg_play_single_song.fcg?songmid="
                                                + java.net.URLEncoder.encode(id, "UTF-8")
                                                + "&format=json&platform=yqq", qqH(), null));
                                JSONArray data = j.optJSONArray("data");
                                JSONObject s0 = data == null ? null : data.optJSONObject(0);
                                JSONObject al = s0 == null ? null : s0.optJSONObject("album");
                                String am = al == null ? "" : val(al, "mid");
                                if (!am.isEmpty()) {
                                    rememberCover(4, id, "https://y.gtimg.cn/music/photo_new/T002R300x300M000" + am + ".jpg");
                                    ok = sCoverUrls.get(src + "|" + id) != null;
                                }
                            }
                        } catch (Throwable t) {
                            favLog("cover lookup ERR src=" + src + " id=" + id + " " + t);
                        }
                        if (ok) {
                            sCoverLookupMiss.remove(src + "|" + id);
                            reloadCoverAfterLookup(src, id);
                        } else {
                            favLog("cover no-url src=" + src + " id=" + id + " lookupEmpty");
                            applyCoverPath(src, id, "");
                        }
                    }
                }).start();
                return;
            }
            favLog("cover no-url src=" + src + " id=" + id + " unsupported");
            applyCoverPath(src, id, "");
            return;
        }
        final String referer = src == 4 ? "https://y.qq.com/" : src == 2 ? "https://music.163.com/" : "https://www.kugou.com/";
        new Thread(new Runnable() {
            @Override public void run() {
                String path = "";
                try {
                    File out = coverCacheFile(url);
                    if (out != null && out.isFile() && out.length() > 512) {
                        applyCoverPath(src, id, out.getAbsolutePath());
                        return;
                    }
                    byte[] data = httpBytes(url, "User-Agent: " + ua() + "\nReferer: " + referer);
                    if (data.length <= 512) {
                        favLog("cover small src=" + src + " id=" + id + " len=" + data.length);
                    }
                    if (data.length > 512 && out != null) {
                        File dir = out.getParentFile();
                        if (!dir.isDirectory()) dir.mkdirs();
                        File tmp = new File(dir, out.getName() + ".tmp" + Thread.currentThread().getId());
                        FileOutputStream fo = new FileOutputStream(tmp);
                        fo.write(data);
                        fo.close();
                        if (out.exists()) out.delete();
                        if (tmp.renameTo(out)) {
                            path = out.getAbsolutePath();
                        } else {
                            path = tmp.getAbsolutePath();
                        }
                    }
                } catch (Throwable t) {
                    favLog("cover ERR src=" + src + " id=" + id + " " + t);
                }
                applyCoverPath(src, id, path);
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
        sLyrPlain = false;
        try { UiShell.setLyricPlain(false); } catch (Throwable ignored) {}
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
        try { UiShell.setLyricPlain(false); } catch (Throwable ignored) {}
        applyLyricExtras(transRaw, romaRaw);
    }

    /** 6.5.87：纯文本歌词（没有 [mm:ss] 时间戳，YouTube Music 给的就是这种）→ 标记按行号对齐。 */
    private static boolean sLyrPlain = false;

    /** 6.6.2：预缓存「下一首」的数量（0 = 关闭，最多 10，默认 2）。 */
    private static int sPreCacheN = 2;

    private static void precacheTouch(String key) {
        try {
            final File dir = new File(sDataDir, "stream");
            if (!dir.isDirectory()) dir.mkdirs();
            final File idxf = new File(dir, "precache.txt");
            final ArrayList<String> list = new ArrayList<>();
            if (idxf.isFile()) {
                final BufferedReader r = new BufferedReader(new FileReader(idxf));
                String ln;
                while ((ln = r.readLine()) != null) {
                    ln = ln.trim();
                    if (!ln.isEmpty()) list.add(ln);
                }
                r.close();
            }
            list.remove(key);
            list.add(key);
            final int cap = Math.max(0, sPreCacheN);
            while (list.size() > cap) {
                final String old = list.remove(0);
                final File f = new File(dir, md5Hex(old) + ".m4a");
                if (f.isFile()) f.delete();
            }
            final StringBuilder b = new StringBuilder();
            for (String k : list) b.append(k).append('\n');
            final java.io.FileWriter w = new java.io.FileWriter(idxf);
            w.write(b.toString());
            w.close();
        } catch (Throwable ignored) {}
    }

    /** 6.6.2：后台把队列接下来的 N 首音频预先下载到本地缓存（切歌时用同一份缓存文件）。 */
    private static void precacheNextAsync(final int src, final int idx) {
        final int n = sPreCacheN;
        if (n <= 0 || (src != 5 && src != 6)) return;
        final ArrayList<String> ids = new ArrayList<>();
        final ArrayList<String> tts = new ArrayList<>();
        final ArrayList<String> aas = new ArrayList<>();
        for (int k = 1; k <= n; k++) {
            final int j = idx + k;
            if (j < 0 || j >= P.size()) break;
            String tok = P.get(j);
            if (tok == null || tok.isEmpty()) continue;
            if (tok.length() > 3 && tok.charAt(0) == 'x' && tok.charAt(2) == ':') {
                if ((tok.charAt(1) - '0') != src) continue;
                tok = tok.substring(3);
            }
            ids.add(tok);
            tts.add(j < T.size() ? T.get(j) : "");
            aas.add(j < A.size() ? A.get(j) : "");
        }
        if (ids.isEmpty()) return;
        new Thread(new Runnable() { @Override public void run() {
            for (int i = 0; i < ids.size(); i++) {
                try {
                    final String id = ids.get(i);
                    if (src == 6) {
                        ytStreamFile(id, "yt_" + id);
                        precacheTouch("yt_" + id);
                    } else {
                        final SpYtMatch m = spPickYtMatch(id, tts.get(i), aas.get(i));
                        ytDownloadStream(ytStream(m.vid), "spv2_" + id + "_" + m.vid);
                        precacheTouch("spv2_" + id + "_" + m.vid);
                    }
                } catch (Throwable ignored) {}
            }
        }}).start();
    }

    private static void applyLrc(String raw, String transRaw, String romaRaw) {
        sLyrPlain = false;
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
                // 6.5.99：过滤歌词头部的制作信息行（作词/作曲/编曲/制作人/发行/混音…）
                if (t >= 0 && !text.isEmpty() && !lyricMeta(text)) map.put(t, text);
            }
            if (map.isEmpty()) {
                // 6.5.87：纯文本歌词 —— 一行一行按总时长均分时间轴，否则整首会被当成「没歌词」
                final ArrayList<String> pl = new ArrayList<>();
                for (String ln : raw.split("\n")) {
                    final String tx = ln == null ? "" : ln.trim();
                    if (tx.isEmpty()) continue;
                    if (tx.startsWith("Source:")) continue;
                    // 6.5.97：带时间戳/括号的怪行（未转换的 yrc/krc 等）绝不当纯文本显示
                    if (tx.charAt(0) == '[' || tx.indexOf("](") >= 0 || tx.indexOf("]<") >= 0) continue;
                    if (lyricMeta(tx)) continue;   // 6.5.99：纯文本歌词也过滤制作信息行
                    pl.add(tx);
                    if (pl.size() >= 400) break;
                }
                if (!pl.isEmpty()) {
                    // 6.7.44：纯文本只做整段展示，禁止均分时间轴冒充逐句（均分会跳行且 3D 显示错行）
                    lines = pl.toArray(new String[0]);
                    times = new long[lines.length];
                    sLyrPlain = true;
                }
            }
            if (lines.length == 0) {
                times = new long[map.size()];
                lines = new String[map.size()];
                int i = 0;
                for (Map.Entry<Long, String> e : map.entrySet()) {
                    times[i] = e.getKey();
                    lines[i] = e.getValue();
                    i++;
                }
            }
        }
        sLyrT = times; sLyrS = lines; sLyrIdx = -1;
        sLyrCS = new long[lines.length][]; sLyrCE = new long[lines.length][];
        String[] ui = new String[lines.length];
        for (int i = 0; i < lines.length; i++) ui[i] = (sLyrPlain ? "" : (times[i] + "|")) + lines[i];
        try { UiShell.setLyricPlain(sLyrPlain); } catch (Throwable ignored) {}
        try { UiShell.setLyrics(ui); } catch (Throwable ignored) {}
        applyLyricExtras(transRaw, romaRaw);
    }

    /** 6.5.99：歌词里的制作信息行（作词 : 周杰伦 / 作曲 : … / Producer: …）——不显示。 */
    private static boolean lyricMeta(String text) {
        if (text == null) return false;
        final String t = text.trim();
        if (t.isEmpty()) return false;
        final String[] kw = {"作词", "作曲", "编曲", "制作人", "监制", "出品", "发行", "母带", "混音",
                "录音", "和声", "合声", "吉他", "贝斯", "鼓", "弦乐", "键盘", "钢琴",
                "词", "曲", "OP", "SP", "ISRC", "Produced", "Producer", "Composer", "Lyricist",
                "Arranger", "Mixed", "Mixing", "Mastered", "Mastering", "Recorded", "Recording",
                "Vocals", "Vocal", "Lyrics", "Music", "Written", "Published", "Publisher"};
        for (int i = 0; i < kw.length; i++) {
            if (!t.startsWith(kw[i])) continue;
            final String rest = t.substring(kw[i].length()).trim();
            if (rest.startsWith(":") || rest.startsWith("：")) return true;
        }
        return false;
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

    /** 6.5.87：按行号对齐（主歌词是纯文本时，时间轴是均分的，按时间对不上）。 */
    private static String[] alignLyricByIndex(String raw, int n) {
        final String[] out = new String[n];
        for (int i = 0; i < n; i++) out[i] = "";
        if (raw == null || raw.isEmpty()) return out;
        final ArrayList<String> list = new ArrayList<>();
        for (String line : raw.split("\n")) {
            String s2 = line == null ? "" : line.trim();
            if (s2.isEmpty()) continue;
            int pos = 0;
            while (pos < s2.length() && s2.charAt(pos) == '[') {
                int end = s2.indexOf(']', pos);
                if (end < 0) break;
                pos = end + 1;
            }
            String txt = pos < s2.length() ? s2.substring(pos).trim() : "";
            if (!txt.isEmpty()) list.add(txt);
        }
        for (int i = 0; i < n && i < list.size(); i++) out[i] = list.get(i);
        return out;
    }

    private static void applyLyricExtras(String transRaw, String romaRaw) {
        final int n = sLyrT.length;
        if (sLyrPlain) {
            sLyrTr = alignLyricByIndex(transRaw, n);
            sLyrRo = alignLyricByIndex(romaRaw, n);
        } else {
            sLyrTr = alignLyricExtra(transRaw, n);
            sLyrRo = alignLyricExtra(romaRaw, n);
        }
        try { UiShell.setLyricsExtras(sLyrTr, sLyrRo); } catch (Throwable ignored) {}
        sWorldTextDirty = true;
    }

    private static String localLrc(String path) {
        try {
            int dot = path.lastIndexOf('.');
            String lrc = (dot > 0 ? path.substring(0, dot) : path) + ".lrc";
            File f = new File(lrc);
            if (f.isFile() && f.length() <= 1024 * 1024) {
                StringBuilder b = new StringBuilder();
                BufferedReader r = new BufferedReader(new FileReader(f));
                String line;
                while ((line = r.readLine()) != null) b.append(line).append('\n');
                r.close();
                if (b.length() > 0) return b.toString();
            }
        } catch (Throwable ignored) {}
        // 6.5.94：没有 .lrc 旁挂文件时，读文件内嵌歌词（ID3v2 USLT）
        try { return id3Tags(path)[2]; } catch (Throwable t) { return ""; }
    }

    /** 6.5.94：本地文件内嵌标签（ID3v2）：[0]=标题 [1]=歌手 [2]=歌词(USLT)。读不到返回空串。 */
    private static String[] id3Tags(String path) {
        final String[] out = new String[]{"", "", ""};
        try {
            final File f = new File(path);
            if (!f.isFile() || f.length() < 16) return out;
            final java.io.RandomAccessFile raf = new java.io.RandomAccessFile(f, "r");
            try {
                final byte[] h = new byte[10];
                raf.readFully(h);
                if (h[0] != 'I' || h[1] != 'D' || h[2] != '3') return out;
                final int ver = h[3];
                final int size = ((h[6] & 0x7f) << 21) | ((h[7] & 0x7f) << 14)
                        | ((h[8] & 0x7f) << 7) | (h[9] & 0x7f);
                if (size <= 0 || size > 8 * 1024 * 1024) return out;
                final byte[] buf = new byte[size];
                raf.readFully(buf);
                int p = 0;
                while (p + 10 <= buf.length) {
                    final String id = new String(buf, p, 4, "ISO-8859-1");
                    if (id.charAt(0) == 0) break;
                    int fs;
                    if (ver >= 4) {
                        fs = ((buf[p + 4] & 0xff) << 21) | ((buf[p + 5] & 0xff) << 14)
                                | ((buf[p + 6] & 0xff) << 7) | (buf[p + 7] & 0xff);
                    } else {
                        fs = ((buf[p + 4] & 0xff) << 24) | ((buf[p + 5] & 0xff) << 16)
                                | ((buf[p + 6] & 0xff) << 8) | (buf[p + 7] & 0xff);
                    }
                    final int body = p + 10;
                    if (fs <= 0 || body + fs > buf.length) break;
                    if ("TIT2".equals(id)) out[0] = id3Text(buf, body, fs);
                    else if ("TPE1".equals(id)) out[1] = id3Text(buf, body, fs);
                    else if ("USLT".equals(id)) out[2] = id3Uslt(buf, body, fs);
                    p = body + fs;
                }
            } finally {
                try { raf.close(); } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
        return out;
    }

    private static String id3Decode(byte[] buf, int off, int len) {
        try {
            if (len <= 0) return "";
            final int enc = buf[off] & 0xff;
            final int start = off + 1;
            final int n = len - 1;
            String t;
            if (enc == 1 || enc == 2) t = new String(buf, start, n, enc == 1 ? "UTF-16" : "UTF-16BE");
            else if (enc == 3) t = new String(buf, start, n, "UTF-8");
            else t = new String(buf, start, n, "ISO-8859-1");
            int z = t.indexOf(0);
            if (z >= 0) t = t.substring(0, z);
            return t.trim();
        } catch (Throwable t) { return ""; }
    }

    private static String id3Text(byte[] buf, int off, int len) {
        return id3Decode(buf, off, len);
    }

    private static String id3Uslt(byte[] buf, int off, int len) {
        try {
            if (len <= 4) return "";
            final int enc = buf[off] & 0xff;
            int p = off + 4;                  // 跳 编码(1) + 语言(3)
            final int end = off + len;
            if (enc == 1 || enc == 2) {       // UTF-16 描述符以 00 00 结束
                while (p + 1 < end && !(buf[p] == 0 && buf[p + 1] == 0)) p += 2;
                p += 2;
            } else {
                while (p < end && buf[p] != 0) p++;
                p++;
            }
            if (p >= end) return "";
            final int n = end - p;
            String t;
            if (enc == 1 || enc == 2) t = new String(buf, p, n, enc == 1 ? "UTF-16" : "UTF-16BE");
            else if (enc == 3) t = new String(buf, p, n, "UTF-8");
            else t = new String(buf, p, n, "ISO-8859-1");
            return t.trim();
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

    /** 6.5.87：lrclib 歌词（旧精确接口保留供其它小路径调用；主链路用下面的 lrclibSearchLyric）。 */
    private static String lrclibLyric(String title, String artist) {
        try {
            final JSONObject lr = new JSONObject(http("GET",
                    "https://lrclib.net/api/get?track_name=" + java.net.URLEncoder.encode(title == null ? "" : title, "UTF-8")
                    + (artist == null || artist.isEmpty() ? "" : "&artist_name=" + java.net.URLEncoder.encode(artist, "UTF-8")),
                    "User-Agent: " + ua(), null));
            String plain = lr.optString("syncedLyrics", "");
            if (plain == null || plain.isEmpty()) plain = lr.optString("plainLyrics", "");
            if (plain != null && !plain.isEmpty() && !"null".equals(plain)) return plain;
        } catch (Throwable ignored) {}
        return "";
    }

    /** 6.7.44：LRCLIB /api/search 候选打分，校验歌名+歌手+时长，拒绝 remix/slowed 等错版本。 */
    private static LyricData lrclibSearchLyric(String title, String artist, long refDurMs) {
        final String t = stripParen(title);
        final String a = artist == null ? "" : artist.trim();
        final ArrayList<JSONObject> items = new ArrayList<>();
        try {
            final String u1 = "https://lrclib.net/api/search?track_name=" + java.net.URLEncoder.encode(t, "UTF-8")
                    + (a.isEmpty() ? "" : "&artist_name=" + java.net.URLEncoder.encode(a, "UTF-8"));
            final JSONArray r1 = new JSONArray(fastHttp("GET", u1, "User-Agent: MusicMod/6.7.44 (https://lrclib.net)", null));
            for (int i = 0; i < r1.length(); i++) { JSONObject o = r1.optJSONObject(i); if (o != null) items.add(o); }
        } catch (Throwable ignored) {}
        if (items.isEmpty()) {
            try {
                final String u2 = "https://lrclib.net/api/search?q=" + java.net.URLEncoder.encode((t + " " + a).trim(), "UTF-8");
                final JSONArray r2 = new JSONArray(fastHttp("GET", u2, "User-Agent: MusicMod/6.7.44 (https://lrclib.net)", null));
                for (int i = 0; i < r2.length(); i++) { JSONObject o = r2.optJSONObject(i); if (o != null) items.add(o); }
            } catch (Throwable ignored) {}
        }
        JSONObject best = null; int bestSc = -9999;
        for (JSONObject x : items) {
            final String xt = x.optString("trackName", "");
            final String xa = x.optString("artistName", "");
            if (!titleMatchStrict(t, xt)) continue;
            boolean am = artistMatch(a, xa);
            long xdMs = (long) (x.optDouble("duration", 0) * 1000.0);
            if (refDurMs > 0L && xdMs > 0L) {
                long diffSec = Math.abs(xdMs - refDurMs) / 1000L;
                if (diffSec > 15L) continue;   // 时长差超 15 秒直接淘汰（版本/剪辑不同）
            }
            int sc = 0;
            if (normTitle(toSimp(stripParen(t))).equals(normTitle(toSimp(stripParen(xt))))) sc += 100;
            else sc += 65;
            sc += am ? 60 : -70;
            sc -= verPenalty(t, xt);
            if (refDurMs > 0L && xdMs > 0L) {
                long diffSec = Math.abs(xdMs - refDurMs) / 1000L;
                if (diffSec <= 6L) sc += 80;
                else if (diffSec <= 12L) sc += 40;
            }
            final String sy = x.optString("syncedLyrics", "");
            final boolean hasSy = sy != null && !sy.isEmpty() && !"null".equals(sy) && sy.indexOf('[') >= 0;
            if (hasSy) sc += 30;
            if (sc > bestSc) { bestSc = sc; best = x; }
        }
        if (best == null || bestSc < 120) {
            favLog("lrclibSearch no reliable match t=" + t + " a=" + a + " refDur=" + refDurMs + " bestSc=" + bestSc);
            return null;
        }
        String main = best.optString("syncedLyrics", "");
        if (main == null || main.isEmpty() || "null".equals(main) || main.indexOf('[') < 0) {
            main = best.optString("plainLyrics", "");
        }
        if (main == null || main.isEmpty() || "null".equals(main)) return null;
        final String durMsStr = String.valueOf((long) (best.optDouble("duration", 0) * 1000.0));
        favLog("lrclibSearch OK t=" + t + " -> " + best.optString("trackName") + "/" + best.optString("artistName")
                + " dur=" + durMsStr + " synced=" + (main.indexOf('[') >= 0) + " score=" + bestSc);
        String tr = "";
        if (main.indexOf('[') >= 0) {
            try { tr = mtLrc(main); } catch (Throwable ignored) {}
        }
        return new LyricData(main, tr == null ? "" : tr, "");
    }

    /** 6.7.44：网易云按 歌名+歌手+时长 匹配同曲（不盲取第 0 条），返回带真实时间戳的 yrc/lrc。 */
    private static LyricData neLyricMatched(String title, String artist, long refDurMs) {
        final String t = stripParen(title);
        final String simpT = toSimp(t);
        final ArrayList<NeCand> cands = new ArrayList<>();
        final String[] ns = { (t + " " + artist).trim() };
        if (!simpT.equals(t)) ns[0] = (simpT + " " + artist).trim();
        try { cands.addAll(neSearchMeta(ns[0])); } catch (Throwable ignored) {}
        NeCand best = null; int bestSc = -9999;
        for (NeCand c : cands) {
            if (!titleMatchStrict(t, c.t) && !titleMatchStrict(simpT, c.t)) continue;
            final boolean am = artistMatch(artist, c.a);
            if (!am && refDurMs <= 0L) continue;   // 歌手对不上且没时长校验时绝不认
            int sc = am ? 100 : 0;
            if (c.durMs > 0L && refDurMs > 0L) {
                long diffSec = Math.abs(c.durMs - refDurMs) / 1000L;
                if (diffSec > 15L) continue;   // 与参考时长差超 15 秒淘汰（翻唱/remix/剪辑版）
                if (diffSec <= 6L) sc += 80; else if (diffSec <= 10L) sc += 40;
            }
            if (normTitle(toSimp(stripParen(c.t))).equals(normTitle(simpT))) sc += 40;
            sc -= verPenalty(t, c.t);
            if (sc > bestSc) { bestSc = sc; best = c; }
        }
        if (best == null || bestSc < 110) return null;
        try {
            final JSONObject j = new JSONObject(fastHttp("GET",
                    "https://music.163.com/api/song/lyric?id=" + best.id + "&lv=-1&kv=-1&tv=-1&yv=1", neH(), null));
            String main = "";
            final String yrcRaw = neLyricField(j, "yrc");
            if (yrcRaw != null && !yrcRaw.isEmpty()) {
                final String conv = yrcToEnhanced(yrcRaw);
                if (conv != null && conv.indexOf('<') >= 0) main = conv;
            }
            if (main.isEmpty()) main = neLyricField(j, "lrc");
            if (main == null || main.trim().isEmpty()) return null;
            String trans = neLyricField(j, "ytlrc", "tlyrc");
            if (trans == null || trans.isEmpty()) {
                try { trans = mtLrc(main); } catch (Throwable ignored) {}
            }
            final String roma = neLyricField(j, "yromalrc", "romalrc");
            favLog("neLyricMatched OK t=" + t + " -> id=" + best.id + " (" + best.t + "/" + best.a
                    + ") dur=" + best.durMs + " refDur=" + refDurMs);
            return new LyricData(main, trans == null ? "" : trans, roma == null ? "" : roma);
        } catch (Throwable e) {
            favLog("neLyricMatched ERR " + e);
            return null;
        }
    }

    /** 6.5.97：网易云逐字歌词 yrc → 我们 applyEnhanced 能吃的 KRC 风格（只把 ( ) 换成 < >）。 */
    private static String yrcToEnhanced(String yrc) {
        if (yrc == null || yrc.isEmpty()) return "";
        if (yrc.indexOf('(') < 0) return "";
        final StringBuilder sb = new StringBuilder();
        int n = 0;
        for (String line : yrc.split("\n")) {
            if (line == null || line.isEmpty()) continue;
            if (line.charAt(0) != '[') continue;
            for (int i = 0; i < line.length(); i++) {
                final char c = line.charAt(i);
                if (c == '(') sb.append('<');
                else if (c == ')') sb.append('>');
                else sb.append(c);
            }
            sb.append('\n');
            if (++n > 600) break;
        }
        return sb.toString();
    }

    /** 6.5.96：歌名宽松比对（去标点/空白、小写；互相包含或相等算对得上）。 */
    private static boolean titleLike(String a, String b) {
        final String x = normTitle(a), y = normTitle(b);
        if (x.isEmpty() || y.isEmpty()) return false;
        return x.equals(y) || x.contains(y) || y.contains(x);
    }

    private static String normTitle(String v) {
        if (v == null) return "";
        final StringBuilder sb = new StringBuilder();
        for (int i = 0; i < v.length(); i++) {
            final char c = v.charAt(i);
            if (Character.isLetterOrDigit(c)) sb.append(Character.toLowerCase(c));
        }
        return sb.toString();
    }

    /** 6.5.89：按 歌名+歌手 去网易云找同曲，拿它的 歌词(带时间戳) + 翻译(tlyrc)。 */
    private static LyricData neLyricByTitle(String title, String artist) {
        try {
            if (title == null || title.isEmpty()) return null;
            final String q = title + (artist == null || artist.isEmpty() ? "" : " " + artist);
            final Page p = neSearch(q);
            if (p == null || p.t.isEmpty()) return null;
            // 6.5.96：防「搜到别的歌 → 时间轴对不上」——歌名对不上就不认这个结果
            if (!titleLike(title, p.t.get(0))) return null;
            final String id = p.p.get(0);
            final JSONObject j = new JSONObject(http("GET",
                    "https://music.163.com/api/song/lyric?id=" + id + "&lv=-1&kv=-1&tv=-1&yv=1", neH(), null));
            // 6.5.97：网易云 yrc 是「[start,dur](off,dur,0)字…」格式，不是我们的 <...> 增强格式；
            // 6.5.96 直接把 yrc 当主歌词 → 解析不到时间戳 → 整行连数字当纯文本 → 3D 歌词乱码/卡死。
            // 现在：先转成 <...> 增强格式，转不出来就退回普通 lrc。
            String main = "";
            final String yrcRaw = neLyricField(j, "yrc");
            if (yrcRaw != null && !yrcRaw.isEmpty()) {
                final String conv = yrcToEnhanced(yrcRaw);
                if (conv != null && !conv.isEmpty() && conv.indexOf('<') >= 0) main = conv;
            }
            if (main.isEmpty()) main = neLyricField(j, "lrc");
            final String trans = neLyricField(j, "ytlrc", "tlyrc");
            final String roma = neLyricField(j, "yromalrc", "romalrc");
            if ((main == null || main.isEmpty()) && (trans == null || trans.isEmpty())) return null;
            return new LyricData(main == null ? "" : main, trans == null ? "" : trans,
                    roma == null ? "" : roma);
        } catch (Throwable ignored) {}
        return null;
    }

    /** 6.5.92：机器翻译整首歌词（Google translate gtx 端点，不需要 key）。
     *  返回「与原歌词同样时间戳」的 LRC 文本，交给 alignLyricExtra 对齐。
     *  原歌词若本身是中文（CJK 占比高）就不翻，返回空。 */
    private static String mtLrc(String lrc) {
        try {
            if (lrc == null || lrc.isEmpty()) return "";
            // 拆成 [时间戳] 文本 两列
            final ArrayList<String> stamps = new ArrayList<>();
            final ArrayList<String> texts = new ArrayList<>();
            int cjk = 0, letters = 0;
            for (String line : lrc.split("\n")) {
                if (line == null) continue;
                final String ln = line.trim();
                if (ln.isEmpty()) continue;
                int pos = 0;
                while (pos < ln.length() && ln.charAt(pos) == '[') {
                    int end = ln.indexOf(']', pos);
                    if (end < 0) break;
                    pos = end + 1;
                }
                final String stamp = ln.substring(0, pos);
                final String txt = pos < ln.length() ? ln.substring(pos).trim() : "";
                if (txt.isEmpty()) continue;
                stamps.add(stamp);
                texts.add(txt);
                for (int i = 0; i < txt.length(); i++) {
                    char c = txt.charAt(i);
                    if (c >= 0x4E00 && c <= 0x9FFF) cjk++;
                    else if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) letters++;
                }
            }
            if (texts.isEmpty()) return "";
            if (cjk > letters) return "";   // 中文歌不翻
            final StringBuilder joined = new StringBuilder();
            for (int i = 0; i < texts.size(); i++) {
                if (i > 0) joined.append('\n');
                joined.append(texts.get(i));
            }
            String q = joined.toString();
            if (q.length() > 4000) q = q.substring(0, 4000);
            final String url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=zh-CN&dt=t&q="
                    + java.net.URLEncoder.encode(q, "UTF-8");
            final String raw = http("GET", url, "User-Agent: " + ua(), null);
            // 响应：[[["译文","原文",null,null,10], ...], ...]
            final JSONArray outer = new JSONArray(raw);
            final JSONArray segs = outer.optJSONArray(0);
            if (segs == null) return "";
            final StringBuilder out = new StringBuilder();
            for (int i = 0; i < segs.length(); i++) {
                final JSONArray seg = segs.optJSONArray(i);
                if (seg != null) out.append(seg.optString(0, ""));
            }
            final String[] trLines = out.toString().split("\n");
            if (trLines.length == 0) return "";
            final StringBuilder res = new StringBuilder();
            for (int i = 0; i < stamps.size(); i++) {
                final String t = i < trLines.length ? trLines[i].trim() : "";
                if (t.isEmpty()) continue;
                res.append(stamps.get(i)).append(t).append('\n');
            }
            return res.toString();
        } catch (Throwable ignored) {}
        return "";
    }

    /** 6.5.87：歌词翻译——按 歌名+歌手 在网易云搜同曲，取它的 tlyrc 翻译。 */
    private static String neTransByTitle(String title, String artist) {
        try {
            if (title == null || title.isEmpty()) return "";
            final String q = title + (artist == null || artist.isEmpty() ? "" : " " + artist);
            final Page p = neSearch(q);
            if (p == null || p.t.isEmpty()) return "";
            final String id = p.p.get(0);
            final JSONObject j = new JSONObject(http("GET",
                    "https://music.163.com/api/song/lyric?id=" + id + "&lv=-1&kv=-1&tv=-1", neH(), null));
            final String t = neLyricField(j, "ytlrc", "tlyrc");
            return t == null ? "" : t;
        } catch (Throwable ignored) {}
        return "";
    }

    private static LyricData lyricFor(int src, String id, String title, String artist) throws Exception {
        if (src == 0 || src == 1) return kgLyric(id, title, artist);
        if (src == 4) {
            JSONObject j = new JSONObject(http("GET", "https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?songmid=" + id + "&format=json&nobase64=1&g_tk=5381",
                    qqH() + "\\nReferer: https://y.qq.com/portal/player.html", null));
            return new LyricData(j.optString("lyric"), j.optString("trans"), j.optString("roma"));
        }
        if (src == 6 || src == 5) {
            // 6.7.44：歌词必须与音轨同曲同版——先用原曲时长基准去 LRCLIB 搜，再网易云按歌手+歌名+时长筛，
            // 都没有同步歌词时：YouTube 源退它自己的 YT 纯文本；Spotify 退「已匹配到的同一个 YT 音轨」的歌词。
            // 纯文本只做整段显示（3D 歌词不显示），绝不均分时间轴冒充逐句。
            long refDur = 0L;
            if (src == 5) refDur = spTrackDurationMs(id, title, artist);
            LyricData lr = null;
            try { lr = lrclibSearchLyric(title, artist, refDur); } catch (Throwable e) { favLog("lrclibSearch ERR " + e); }
            if (lr != null && lr.main != null && !lr.main.isEmpty()) return lr;
            LyricData ne = null;
            try { ne = neLyricMatched(title, artist, refDur); } catch (Throwable e) { favLog("neLyricMatched ERR " + e); }
            if (ne != null && ne.main != null && !ne.main.isEmpty()) return ne;
            String plainYt = "";
            if (src == 6) {
                plainYt = ytLyric(id);
            } else {
                try {
                    final SpYtMatch m = spPickYtMatch(id, title, artist);
                    if (m != null && m.vid != null && !m.vid.isEmpty()) plainYt = ytLyric(m.vid);
                } catch (Throwable ignored) {}
            }
            favLog("lyricFor fallback plain/none src=" + src + " id=" + id + " len=" + (plainYt == null ? 0 : plainYt.length()));
            return new LyricData(plainYt == null ? "" : plainYt, "", "");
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
        if (sLyrPlain || sIndex < 0 || sLyrS.length == 0) {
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
        if (src < 0 || src > 6) return;
        if (src == 3) { toast("本地音乐无需登录"); return; }
        sLoginSrc = src;
        if (src == 4) {
            openLogin("qq");
        } else if (src == 2) {
            openLogin("netease");
        } else if (src == 5) {
            openLogin("spotify");
        } else if (src == 6) {
            openLogin("youtube");
        } else if (src == 0) {
            openKugouLogin(1001, 11440, 3116);
        } else {
            openKugouLogin(1001, 20489, 1005);
        }
    }

    private static void logoutSource(int src) {
        if (src < 0 || src > 6 || src == 3) return;
        try {
            if (src == 4) {
                sQQCookie = "";
                if (sPrefs != null) sPrefs.edit().remove("qq_cookie").apply();
            } else if (src == 2) {
                sNECookie = "";
                if (sPrefs != null) sPrefs.edit().remove("ne_cookie").apply();
            } else if (src == 5) {
                sSPCookie = "";
                if (sPrefs != null) sPrefs.edit().remove("sp_cookie").apply();
            } else if (src == 6) {
                sYTCookie = "";
                if (sPrefs != null) sPrefs.edit().remove("yt_cookie").apply();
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
        // 6.5.24：取消按钮挪到左上角（右上角常被登录按钮/账号条挡住）。
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START);
        clp.topMargin = 24; clp.leftMargin = 24;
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
            else if ("spotify".equals(provider)) sSPCookie = cookie;
            else if ("youtube".equals(provider)) sYTCookie = cookie;
            try {
                if (sPrefs != null) {
                    sPrefs.edit().putString(
                            "qq".equals(provider) ? "qq_cookie"
                                    : ("spotify".equals(provider) ? "sp_cookie"
                                    : ("youtube".equals(provider) ? "yt_cookie" : "ne_cookie")),
                            cookie).apply();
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
                : "netease".equals(provider) ? "https://music.163.com"
                : "spotify".equals(provider) ? "https://accounts.spotify.com"
                : "youtube".equals(provider) ? "https://music.youtube.com" : "";
        if (domain.isEmpty()) { toast("当前源不支持网页登录"); return; }
        if (sLoginSrc < 0) sLoginSrc = "qq".equals(provider) ? 4
                : "spotify".equals(provider) ? 5
                : "youtube".equals(provider) ? 6 : 2;
        sLoginProvider = provider;
        sLoginDomain = domain;
        sLoginExchanging = false;
        Log.i("ImmerseLogin", "open " + provider + " " + domain);
        final boolean gLogin = "spotify".equals(provider) || "youtube".equals(provider);
        final FrameLayout root = new FrameLayout(sActivity);
        root.setBackgroundColor(Color.argb(235, 0, 0, 0));
        final WebView web = new WebView(sActivity);
        web.setBackgroundColor(Color.WHITE);
        WebSettings st = web.getSettings();
        st.setJavaScriptEnabled(true);
        st.setDomStorageEnabled(true);
        // 6.5.34：前 10 版把 WebView 伪装成桌面 Chrome 反而被 Google 判「不安全」；
        // 参考 Metrolist/SimpMusic（都用默认 WebView UA 走 accounts.google.com 登录），
        // 这里回退成默认 UA、不再注入任何伪装 JS，并打开多窗口（Google 登录会开弹窗）。
        st.setUserAgentString(gLogin
                ? WebSettings.getDefaultUserAgent(sActivity) : ua());
        st.setSupportMultipleWindows(gLogin);
        st.setJavaScriptCanOpenWindowsAutomatically(gLogin);
        web.setLayerType(View.LAYER_TYPE_SOFTWARE, null);
        final boolean spSpoof = false;              // 6.5.34：不再伪装
        final boolean spLog = gLogin;
        web.setWebViewClient(new WebViewClient() {
            @Override public android.webkit.WebResourceResponse shouldInterceptRequest(
                    WebView view, android.webkit.WebResourceRequest req) {
                if ((spSpoof || spLog) && req != null) {
                    try {
                        final String u = req.getUrl() == null ? "" : req.getUrl().toString();
                        if (u.contains("accounts.google.com") || u.contains("accounts.spotify.com")
                                || u.contains("open.spotify.com")) {
                            final StringBuilder sb = new StringBuilder("REQ ");
                            sb.append(req.getMethod()).append(' ').append(u);
                            final java.util.Map<String, String> h = req.getRequestHeaders();
                            if (h != null) {
                                for (java.util.Map.Entry<String, String> e : h.entrySet()) {
                                    final String k = e.getKey() == null ? "" : e.getKey().toLowerCase();
                                    if (k.contains("user-agent") || k.contains("sec-ch")
                                            || k.equals("accept-language")) {
                                        sb.append(" | ").append(e.getKey()).append('=').append(e.getValue());
                                    }
                                }
                            }
                            spDiag(sb.toString());
                        }
                    } catch (Throwable ignored) {}
                    if (spSpoof) {
                        try {
                            final android.webkit.WebResourceResponse rw = spRewriteRequest(req);
                            if (rw != null) return rw;
                        } catch (Throwable ignored) {}
                    }
                }
                return null;
            }
            @Override public void onPageStarted(WebView view, String url, android.graphics.Bitmap fav) {
                super.onPageStarted(view, url, fav);
                if (spSpoof) spoofDesktop(view);
            }
            @Override public void onPageCommitVisible(WebView view, String url) {
                super.onPageCommitVisible(view, url);
                if (spSpoof) spoofDesktop(view);
            }
            @Override public void onPageFinished(WebView view, String url) {
                if (spLog) {
                    if (spSpoof) spoofDesktop(view);
                    try {
                        view.evaluateJavascript("(function(){try{return JSON.stringify({ua:navigator.userAgent,ub:(navigator.userAgentData&&navigator.userAgentData.brands)||null,pl:navigator.platform,wd:navigator.webdriver,ts:('ontouchstart' in window),dp:window.devicePixelRatio,mw:navigator.maxTouchPoints,plg:navigator.plugins?navigator.plugins.length:-1,ch:typeof window.chrome});}catch(e){return 'ERR '+e;}})()",
                                new android.webkit.ValueCallback<String>() {
                                    @Override public void onReceiveValue(String v) { spDiag("JS " + v); }
                                });
                    } catch (Throwable ignored) {}
                }
                view.loadUrl("javascript:(function(){try{window.open=function(u){location.href=u;return null;};}catch(e){}try{var a=document.querySelectorAll('a[target=_blank]');for(var i=0;i<a.length;i++)a[i].target='_self';}catch(e){}})()");
            }
        });
        if (gLogin) {
            // 6.5.34：默认 UA 登录时 Google 会开弹窗（Metrolist 也是用 WebChromeClient 接住）。
            web.setWebChromeClient(new android.webkit.WebChromeClient() {
                @Override public boolean onCreateWindow(WebView view, boolean isDialog,
                        boolean isUserGesture, android.os.Message resultMsg) {
                    try {
                        final WebView pop = new WebView(sActivity);
                        final WebSettings ps = pop.getSettings();
                        ps.setJavaScriptEnabled(true);
                        ps.setDomStorageEnabled(true);
                        ps.setUserAgentString(WebSettings.getDefaultUserAgent(sActivity));
                        ps.setSupportMultipleWindows(true);
                        ps.setJavaScriptCanOpenWindowsAutomatically(true);
                        pop.setWebViewClient(new WebViewClient());
                        pop.setLayoutParams(new FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT));
                        root.addView(pop);
                        final WebView.WebViewTransport t =
                                (WebView.WebViewTransport) resultMsg.obj;
                        t.setWebView(pop);
                        resultMsg.sendToTarget();
                        spDiag("POPUP opened");
                        return true;
                    } catch (Throwable t) {
                        spDiag("POPUP fail " + t);
                        return false;
                    }
                }
            });
        }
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
        // 6.5.24：取消按钮挪到左上角（右上角常被登录按钮/账号条挡住）。
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START);
        clp.topMargin = 24; clp.leftMargin = 24;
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
        // 6.5.52：登录窗开之前清掉 WebView 里旧 cookie。
        // 不然“重新登录/换号”时轮询立即就看到上次的 sp_dc / SAPISID，窗口一闪就说“已登录”，根本进不了网页登录。
        try {
            CookieManager.getInstance().removeAllCookies(null);
            CookieManager.getInstance().flush();
        } catch (Throwable ignored) {}
        web.loadUrl("qq".equals(provider) ? "https://y.qq.com/n/ryqq_v2/profile"
                : "spotify".equals(provider) ? "https://accounts.spotify.com/zh-CN/login"
                : "youtube".equals(provider)
                ? "https://accounts.google.com/ServiceLogin?continue=https%3A%2F%2Fmusic.youtube.com"
                : "https://music.163.com/#/login");
        sLoginPoll = new Runnable() {
            @Override public void run() {
                if (sLoginWeb == null) return;
                StringBuilder all = new StringBuilder();
                String[] urls = "qq".equals(sLoginProvider)
                        ? new String[]{"https://y.qq.com", "https://qq.com", "https://graph.qq.com", "https://ptlogin2.qq.com"}
                        : "spotify".equals(sLoginProvider)
                        ? new String[]{"https://open.spotify.com", "https://accounts.spotify.com", "https://www.spotify.com"}
                        // 6.5.50：YouTube 只认 music.youtube.com / www.youtube.com 的 cookie。
                        // 之前把 accounts.google.com/google.com 也算进去→上一步 Spotify 的 Google 登录
                        // 已经写下了 SAPISID，一打开页面 poll 立刻命中 → 闪一下就关窗“已登录”。
                        : "youtube".equals(sLoginProvider)
                        ? new String[]{"https://music.youtube.com", "https://www.youtube.com"}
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
                        : "spotify".equals(sLoginProvider) ? ck.contains("sp_dc=")
                        : "youtube".equals(sLoginProvider)
                        ? ((sLoginWeb != null && sLoginWeb.getUrl() != null
                                && sLoginWeb.getUrl().contains("music.youtube.com"))
                            && (ck.contains("SAPISID=") || ck.contains("__Secure-3PSID=")))
                        // 6.5.50：还要求登录窗当前 URL 已经在 music.youtube.com（真的走完 Google 登录）。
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
        try { World.setWorldColor(worldColorArgb(sWorldColor)); } catch (Throwable ignored) {}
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
        UiShell.setWorld(sWorldMask, sDist, sLift, sPx, sAdapt, sDelay, sGlow, sGround, sWorldColor);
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
            case "color": sWorldColor = Math.max(0, Math.min(WORLD_COLORS.length - 1, val)); break;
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
            else if ("local.manage".equals(n)) { localManage(); }
            else if ("localpage.open".equals(n)) { pushLocalFolders(); UiShell.openLocalPage(true); }   // 6.7.35
            else if ("localpage.close".equals(n)) { UiShell.openLocalPage(false); }                     // 6.7.35
            else if (n.startsWith("local.remove=")) { localRemoveAt(parseInt(v)); }                     // 6.7.35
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
            else if ("cachenext".equals(n)) {
                // 6.6.2：预缓存下一首数量（0..10，0 = 关闭）
                sPreCacheN = Math.max(0, Math.min(10, parseInt(v)));
                try { sPrefs.edit().putInt("precache", sPreCacheN).apply(); } catch (Throwable ignored) {}
            }
            else if ("volume".equals(n)) { sVolume = clampPct(parseInt(v)); applyPlayerVolume(sPlayer); updateControls(); }
            else if ("playmode".equals(n)) { sPlayMode = Math.max(0, Math.min(3, parseInt(v))); sLoop = sPlayMode == 3; updateControls(); applyState(); }
            else if ("toggle.loop".equals(n)) { sLoop = "1".equals(v); if (sLoop) sPlayMode = 3; else if (sPlayMode == 3) sPlayMode = 0; updateControls(); applyState(); }
            else if ("queue.select".equals(n)) {
                int qi = parseInt(v);
                if (sRecMore) recMorePick(qi);   // 6.7.11：展开列表里点的是选项，不是曲目
                else if (sQueueView) playIndex(qi); else playDisplay(qi);
            }
            else if ("recomore".equals(n)) { recMoreToggle(); }
            else if ("source.select".equals(n)) { setSource(parseInt(v)); }
            else if ("source.next".equals(n)) { setSource((sSource + 1) % 7); }
            else if ("search".equals(n)) {
                sKeyword = v;
                if (sPrefs != null) sPrefs.edit().putString("ui_keyword", v).apply();
                doSearchAsync(v);
            }
            else if ("sort".equals(n)) { sSort = parseInt(v); sortList(); if (sTab == 0) sSearchPage = currentPage(); else if (sTab == 1) sRankPage = currentPage(); pushList(); }
            else if (n.startsWith("qlist.")) { handleQueueAction(n, v); }
            else if ("queue".equals(n)) { sQueueView = !sQueueView; updateControls(); pushList(); }
            else if ("tab".equals(n)) { showTab(parseInt(v)); }
            else if ("subtab".equals(n)) {
                final String[] tabs = recTabsForSource(sSource);
                final int idx = parseInt(v);
                if (sSource != 3 && idx >= 0 && idx < tabs.length) {
                    int use = idx;
                    final String pin = sRecPin.get(sSource);
                    final boolean hasPin = pin != null && !pin.isEmpty();
                    if (hasPin && idx == 0) {
                        // 点的是置顶页签本身：保持置顶
                        use = 0;
                    } else if (hasPin && idx > 0) {
                        // 6.7.41 确认：点了任一固定档（红心/探索/小众/电台 等）→ 置顶页签立即关掉
                        sRecPin.remove(sSource);
                        clearTodayPinMap(sSource);
                        use = idx - 1;
                    }
                    sRecTabBySrc[sSource] = use;
                    if (sPrefs != null) sPrefs.edit().putInt("rectab_" + sSource, use).apply();
                    UiShell.setRecTabs(recTabsForSource(sSource), use);
                    if (sTab == 1) {
                        showTodayList(sSource, use);
                        scrollToCurrentIfInToday(sSource, use);
                    }
                    loadRecTabAsync(sSource, use);
                }
            }
            else if ("alpha".equals(n) || "alpha.cycle".equals(n)) { sAlpha = parseInt(v); updateControls(); }
            else if ("guiGate".equals(n)) { sGuiGate = "1".equals(v); UiShell.setGuiGate(sGuiGate ? 1 : 0); }
            else if ("reverb.toggle".equals(n)) { sReverb = "1".equals(v); UiShell.setMineToggles(sReverb, sUpload, sMiniOff); }
            else if ("upload.toggle".equals(n)) { sUpload = "1".equals(v); UiShell.setMineToggles(sReverb, sUpload, sMiniOff); }
            else if ("mini.toggle".equals(n)) { sMiniOff = "1".equals(v); UiShell.setMineToggles(sReverb, sUpload, sMiniOff); }
            else if ("minicover.toggle".equals(n)) { sMiniCover = "1".equals(v); UiShell.setMiniCover(sMiniCover); }
            else if ("coverload".equals(n)) {   // 6.7.38
                sCoverLoad = "1".equals(v);
                saveUiConfig();
                UiShell.setCoverLoad(sCoverLoad);
                if (!sCoverLoad) {
                    UiShell.setCover("");
                } else {
                    loadCoverAsync(sPlaySrc, sPlayId);
                }
            }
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
            else if ("mine".equals(n)) {
                final boolean on = "1".equals(v);
                if (sPrefs != null) sPrefs.edit().putBoolean("ui_mine_open", on).apply();
            }
            else if ("recpin.restored".equals(n)) {
                // UiShell 首次渲染恢复置顶后无需动作；占位防止未识别提示
            }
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
            else if ("logs.export".equals(n)) { openDocPicker(0); }        // 6.7.33
            else if ("account.export".equals(n)) { openDocPicker(1); }      // 6.7.33
            else if ("account.import".equals(n)) { openDocPicker(2); }      // 6.7.33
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
                        if (ts >= 0 && ts <= 6) { fsrc = ts; fid = loc.substring(3); }
                    }
                    toggleFavAsync(fsrc, fid, "");
                }
            }
            else if ("favpos.next".equals(n)) { favPosCycle(); }
            else if ("favpos.pick".equals(n)) { favPosPickAsync(); }
            else if ("favpos.set".equals(n)) { favPosSet(parseInt(v)); }
            else if ("playlist.play".equals(n)) { playIndex(parseInt(v)); }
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
