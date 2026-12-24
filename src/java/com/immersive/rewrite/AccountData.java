package com.immersive.rewrite;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class AccountData {
    static final int CONCEPT = 0, KUGOU = 1, NETEASE = 2, QQ = 4;
    static final List<Integer> ONLINE = Collections.unmodifiableList(Arrays.asList(CONCEPT, KUGOU, NETEASE, QQ));
    static final List<String> DEVICE = Arrays.asList("kg_mid", "kg_dev", "kg_guid");
    private static final String[] PREFIX = {"kg_c", "kg_k", "ne", "", "qq"};
    private final Map<String,String> fields;
    final MusicSession qq;
    final String netease;

    AccountData(Map<String,String> values) {
        Map<String,String> copy = new LinkedHashMap<>(values);
        qq = new MusicSession(copy.getOrDefault("qq_cookie", ""));
        if (copy.containsKey("qq_cookie")) copy.put("qq_cookie", qq.cookie);
        netease = copy.getOrDefault("ne_cookie", "");
        fields = Collections.unmodifiableMap(copy);
    }

    static List<String> keys(int source) {
        String prefix = PREFIX[source];
        if (source == CONCEPT || source == KUGOU) {
            return Arrays.asList(prefix + "_token", prefix + "_userid", expiryKey(source));
        }
        return Arrays.asList(prefix + "_cookie", expiryKey(source));
    }

    static String expiryKey(int source) { return PREFIX[source] + "_expires_at"; }
    String get(String key) { return fields.getOrDefault(key, ""); }
    String token(int source) { return get(PREFIX[source] + "_token"); }
    String user(int source) { return get(PREFIX[source] + "_userid"); }
    long expires(int source) { return AccountExpiry.epoch(get(expiryKey(source))); }

    boolean has(int source) {
        if (source == QQ) return qq.valid();
        if (source == NETEASE) return !cookieValue(netease, "MUSIC_U").isEmpty();
        return (source == CONCEPT || source == KUGOU) && !token(source).isEmpty() && !user(source).isEmpty();
    }

    boolean expired(int source, long now) {
        long end = expires(source);
        return end > 0 && end <= now;
    }

    static String cookieValue(String cookie, String key) {
        if (cookie == null) return "";
        for (String pair : cookie.split(";")) {
            int split = pair.indexOf('=');
            if (split > 0 && pair.substring(0, split).trim().equals(key)) return pair.substring(split + 1).trim();
        }
        return "";
    }

    AccountData login(int source, String value, String user, long expires) {
        Map<String,String> next = new LinkedHashMap<>(fields);
        for (String field : keys(source)) next.remove(field);
        if (!value.isEmpty()) {
            if (source == CONCEPT || source == KUGOU) {
                next.put(PREFIX[source] + "_token", value);
                next.put(PREFIX[source] + "_userid", user);
            } else next.put(PREFIX[source] + "_cookie", value);
            if (expires > 0) next.put(expiryKey(source), String.valueOf(expires));
        }
        return new AccountData(next);
    }

    AccountData merge(AccountData incoming, Set<Integer> selected) {
        if (selected.isEmpty()) throw new IllegalArgumentException("请至少选择一个音源");
        Map<String,String> next = new LinkedHashMap<>(fields);
        for (int source : selected) {
            if (!incoming.has(source)) throw new IllegalArgumentException("账号资料不完整");
            if (source == CONCEPT || source == KUGOU) {
                int other = source == CONCEPT ? KUGOU : CONCEPT;
                for (String field : DEVICE) {
                    if (!selected.contains(other) && has(other) && !get(field).equals(incoming.get(field))) {
                        throw new IllegalArgumentException("两种酷狗共用设备信息。请同时导入两种酷狗，或先退出另一种酷狗账号。");
                    }
                    next.put(field, incoming.get(field));
                }
            }
            for (String field : keys(source)) {
                if (incoming.get(field).isEmpty()) next.remove(field);
                else next.put(field, incoming.get(field));
            }
        }
        return new AccountData(next);
    }

    Map<String,String> backup() {
        Map<String,String> result = new LinkedHashMap<>();
        for (int source : ONLINE) {
            if (!has(source)) continue;
            for (String field : keys(source)) if (!get(field).isEmpty()) result.put(field, get(field));
        }
        if (has(CONCEPT) || has(KUGOU)) for (String field : DEVICE) result.put(field, get(field));
        return result;
    }
}
