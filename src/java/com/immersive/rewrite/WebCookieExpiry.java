package com.immersive.rewrite;

import android.webkit.CookieManager;
import androidx.webkit.CookieManagerCompat;
import androidx.webkit.WebViewFeature;

final class WebCookieExpiry {
    static long lookup(int source, String cookie) {
        if (source != AccountData.NETEASE && source != AccountData.QQ) return 0;
        String[] names = source == AccountData.QQ ? new String[]{"qm_keyst", "qqmusic_key", "music_key"} : new String[]{"MUSIC_U"};
        String[] urls = source == AccountData.QQ ? new String[]{"https://y.qq.com", "https://u.y.qq.com"}
                : new String[]{"https://music.163.com", "https://m.music.163.com"};
        try {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.GET_COOKIE_INFO)) return 0;
            for (String name : names) {
                if (AccountData.cookieValue(cookie, name).isEmpty()) continue;
                for (String url : urls) {
                    long deadline = AccountExpiry.matchingExpiry(cookie, name,
                            CookieManagerCompat.getCookieInfo(CookieManager.getInstance(), url));
                    if (deadline > 0) return deadline;
                }
                break;
            }
        } catch (RuntimeException | LinkageError unavailable) { return 0; }
        return 0;
    }
}
