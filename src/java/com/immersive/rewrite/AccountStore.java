package com.immersive.rewrite;

import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 6.5.93：账号存储模块（账号与网络模块分离）。
 *  统一管「各音源凭据在 SharedPreferences 里的键名」和「到期时间」的读法/显示，
 *  Backend 不再自己散落这些字符串。键名与历史版本完全一致，旧数据无需迁移。 */
public final class AccountStore {
    private AccountStore() {}

    /** 各音源的凭据键（顺序同 src：0 酷狗概念 1 酷狗 2 网易云 3 本地 4 QQ 5 Spotify 6 YouTube）。 */
    private static final String[] CRED_KEY = {
            "kg_c_token", "kg_k_token", "ne_cookie", "", "qq_cookie", "sp_cookie", "yt_cookie"
    };
    private static final String[] EXP_KEY = {
            "kg_c_expires_at", "kg_k_expires_at", "ne_expires_at", "", "qq_expires_at",
            "sp_expires_at", "yt_expires_at"
    };
    /** 酷狗 userId 键（写接口需要）。 */
    private static final String[] UID_KEY = { "kg_c_userid", "kg_k_userid", "", "", "", "", "" };

    public static String credKey(int src) {
        return (src >= 0 && src < CRED_KEY.length) ? CRED_KEY[src] : "";
    }

    public static String expiryKey(int src) {
        return (src >= 0 && src < EXP_KEY.length) ? EXP_KEY[src] : "";
    }

    public static String uidKey(int src) {
        return (src >= 0 && src < UID_KEY.length) ? UID_KEY[src] : "";
    }

    /** 读一个字符串（prefs 可能为 null）。 */
    public static String get(SharedPreferences p, String key) {
        if (p == null || key == null || key.isEmpty()) return "";
        try {
            final String v = p.getString(key, "");
            return v == null ? "" : v;
        } catch (Throwable t) { return ""; }
    }

    public static void put(SharedPreferences p, String key, String value) {
        if (p == null || key == null || key.isEmpty()) return;
        try { p.edit().putString(key, value == null ? "" : value).apply(); } catch (Throwable ignored) {}
    }

    /** 把 10 位秒 / 13 位毫秒 / 数字字符串 统一成毫秒；解析不了返回 0。 */
    public static long parseEpoch(String v) {
        if (v == null || v.isEmpty()) return 0L;
        try {
            long n = Long.parseLong(v.trim());
            if (n > 100000000000L) return n;         // 毫秒
            if (n > 1000000000L) return n * 1000L;   // 秒
        } catch (Throwable ignored) {}
        return 0L;
    }

    public static String formatEpoch(long ms) {
        try {
            return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date(ms));
        } catch (Throwable t) { return ""; }
    }

    /** 账号行里显示的到期文字：有证据就写日期，没有就写「未提供」（不推算）。 */
    public static String expiryText(SharedPreferences p, int src) {
        final long ms = parseEpoch(get(p, expiryKey(src)));
        if (ms <= 0L) return "到期时间：未提供";
        final String f = formatEpoch(ms);
        if (f.isEmpty()) return "到期时间：未提供";
        return (ms < System.currentTimeMillis() ? "已过期：" : "到期时间：") + f;
    }
}
