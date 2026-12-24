package com.immersive.rewrite;

import java.util.LinkedHashMap;
import java.util.Map;

final class MusicSession {
    private static final String[] MUSIC_FIELDS = {"uin", "qqmusic_uin", "wxuin", "login_type", "tmeLoginType",
            "qm_keyst", "qqmusic_key", "music_key", "qm_sid", "qqmusic_fromtag", "wxopenid", "qqmusic_guid"};
    final String uin;
    final String key;
    final String cookie;

    MusicSession(String input) {
        Map<String,String> fields = new LinkedHashMap<>();
        for (String pair : input.split(";")) {
            int split = pair.indexOf('=');
            if (split <= 0) continue;
            String name = pair.substring(0, split).trim();
            String value = pair.substring(split + 1).trim();
            if (value.isEmpty() || value.contains("\n") || value.contains("\r") || value.contains("\\n")) continue;
            fields.putIfAbsent(name, value);
        }
        String number = "2".equals(fields.get("login_type")) ? first(fields, "wxuin", "uin", "p_uin")
                : first(fields, "uin", "qqmusic_uin", "wxuin", "p_uin");
        uin = number.replaceFirst("^[oO]?0*", "");
        key = first(fields, "qm_keyst", "qqmusic_key", "music_key");
        if (!fields.containsKey("uin") && uin.matches("[0-9]+")) fields.put("uin", uin);
        StringBuilder result = new StringBuilder();
        for (String name : MUSIC_FIELDS) {
            if (!fields.containsKey(name)) continue;
            if (result.length() > 0) result.append("; ");
            result.append(name).append('=').append(fields.get(name));
        }
        cookie = result.toString();
    }

    private static String first(Map<String,String> fields, String... names) {
        for (String name : names) if (fields.containsKey(name)) return fields.get(name);
        return "";
    }

    boolean valid() { return uin.matches("[0-9]+") && !key.isEmpty(); }

    static boolean authError(int status) { return status == 301 || status == 1000; }
    static boolean accepted(int outer, int business, int detail) { return outer == 0 && business == 0 && detail == 0; }
}
