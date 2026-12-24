package com.immersive.rewrite;

import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

final class AccountExpiry {
    static long epoch(String raw) {
        if (raw == null || !(raw.length() == 10 || raw.length() == 13)) return 0;
        try {
            long value = Long.parseLong(raw);
            return value <= 0 ? 0 : raw.length() == 10 ? value * 1000L : value;
        } catch (NumberFormatException invalid) { return 0; }
    }

    static String describe(int source, long millis, long now) {
        String kind = source == AccountData.QQ || source == AccountData.NETEASE ? "Cookie" : "令牌";
        if (millis == 0) return kind + " 到期时间：未提供";
        String date = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(new Date(millis));
        return kind + (millis <= now ? " 已到期：" : " 有效至：") + date;
    }

    static long matchingExpiry(String cookie, String name, Iterable<String> headers) {
        String expected = AccountData.cookieValue(cookie, name);
        if (expected.isEmpty()) return 0;
        long expiry = 0;
        for (String header : headers) {
            if (header == null) continue;
            String[] parts = header.split(";");
            if (parts.length == 0 || !parts[0].trim().equals(name + "=" + expected)) continue;
            for (int index = 1; index < parts.length; index++) {
                String field = parts[index].trim();
                if (!field.regionMatches(true, 0, "Expires=", 0, 8)) continue;
                String value = field.substring(8).trim().replace('-', ' ');
                SimpleDateFormat date = new SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss z", Locale.US);
                date.setTimeZone(TimeZone.getTimeZone("GMT"));
                date.setLenient(false);
                ParsePosition position = new ParsePosition(0);
                Date parsed = date.parse(value, position);
                if (parsed == null || position.getIndex() != value.length() || parsed.getTime() <= 0) continue;
                if (expiry == 0 || expiry > parsed.getTime()) expiry = parsed.getTime();
            }
        }
        return expiry;
    }
}
