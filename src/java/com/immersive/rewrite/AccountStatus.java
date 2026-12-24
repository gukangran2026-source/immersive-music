package com.immersive.rewrite;

import com.immersive.music.ui.UiShell;

final class AccountStatus {
    private final String[] nickname = new String[5];
    private final boolean[] rejected = new boolean[5];
    private final boolean[] expired = new boolean[5];
    final String[] message = new String[5];

    void clear() {
        for (int source = 0; source < message.length; source++) clear(source);
    }

    void clear(int source) {
        nickname[source] = message[source] = "";
        rejected[source] = expired[source] = false;
    }

    void reject(int source, String reason) {
        rejected[source] = true;
        message[source] = reason;
    }

    void update(AccountProfiles profiles) {
        for (int source : AccountData.ONLINE) {
            switch (profiles.results[source]) {
                case REJECTED: reject(source, "登录已失效，请重新登录"); break;
                case UNAVAILABLE:
                    if (!rejected[source]) message[source] = "资料暂时无法验证";
                    break;
                case VALID:
                    nickname[source] = profiles.names[source];
                    if (!rejected[source]) message[source] = "";
                    break;
                default: break;
            }
        }
    }

    boolean expiryChanged(AccountData accounts) {
        long now = System.currentTimeMillis();
        for (int source : AccountData.ONLINE) if (expired[source] != accounts.expired(source, now)) return true;
        return false;
    }

    private String label(AccountData accounts, int source) {
        if (source == 3) return "本地音乐无需登录";
        if (!accounts.has(source)) return "未登录";
        if (expired[source]) return "已到期 · 请重新登录";
        if (rejected[source]) return "授权失效";
        if (!nickname[source].isEmpty()) return "已登录 · " + nickname[source];
        String uid = source == AccountData.QQ ? accounts.qq.uin : accounts.user(source);
        return uid.length() < 4 ? "已登录" : "已登录 · 尾号 " + uid.substring(uid.length() - 4);
    }

    void publish(AccountData accounts, int current) {
        String[] labels = new String[5], messages = new String[5], warnings = new String[5];
        int[] logged = new int[5];
        long now = System.currentTimeMillis();
        for (int source = 0; source < labels.length; source++) {
            expired[source] = accounts.expired(source, now);
            labels[source] = label(accounts, source);
            messages[source] = message[source];
            warnings[source] = "";
            if (!accounts.has(source)) continue;
            logged[source] = 1;
            String deadline = AccountExpiry.describe(source, accounts.expires(source), now);
            messages[source] = messages[source].isEmpty() ? deadline : deadline + "\n" + messages[source];
            if (expired[source]) warnings[source] = "登录已到期 · 重新登录";
            else if (rejected[source]) warnings[source] = "授权失效 · 重新登录";
        }
        UiShell.setAccounts(labels, messages, logged, warnings);
        String summary = current == 3 ? labels[current] : MusicSource.name(current);
        if (logged[current] != 0) summary += warnings[current].isEmpty() ? "已登录" : " · 需重新登录";
        UiShell.setAccount(logged[current], summary, message[current]);
    }
}
