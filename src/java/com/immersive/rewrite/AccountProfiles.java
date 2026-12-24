package com.immersive.rewrite;

import org.json.JSONObject;

final class AccountProfiles {
    enum Result { SKIPPED, VALID, REJECTED, UNAVAILABLE }
    final Result[] results = new Result[5];
    final String[] names = new String[5];

    static AccountProfiles fetch(AccountData snapshot) {
        AccountProfiles profiles = new AccountProfiles();
        java.util.Arrays.fill(profiles.results, Result.SKIPPED);
        for (int source : new int[]{AccountData.QQ, AccountData.NETEASE}) {
            if (!snapshot.has(source) || snapshot.expired(source, System.currentTimeMillis())) continue;
            try {
                profiles.results[source] = source == AccountData.QQ ? profiles.qq(snapshot.qq) : profiles.netease(snapshot.netease);
            } catch (Exception unavailable) { profiles.results[source] = Result.UNAVAILABLE; }
        }
        return profiles;
    }

    private Result qq(MusicSession session) throws Exception {
        JSONObject comm = new JSONObject().put("uin", session.uin).put("format", "json").put("ct", 24).put("cv", 0);
        JSONObject request = new JSONObject().put("module", "music.UserInfo.userInfoServer")
                .put("method", "GetLoginUserInfo").put("param", new JSONObject());
        String body = new JSONObject().put("comm", comm).put("req_0", request).toString();
        JSONObject root = new JSONObject(MusicHttp.http("POST", "https://u.y.qq.com/cgi-bin/musicu.fcg",
                MusicHttp.qqHeaders(session.cookie) + "\nContent-Type: application/json;charset=utf-8", body));
        JSONObject response = root.optJSONObject("req_0");
        int outer = root.optInt("code", -1);
        int inner = response == null ? -1 : response.optInt("code", -1);
        if (MusicSession.authError(outer) || MusicSession.authError(inner)) return Result.REJECTED;
        if (outer != 0 || inner != 0) return Result.UNAVAILABLE;
        JSONObject data = response.optJSONObject("data");
        JSONObject info = data == null ? null : data.optJSONObject("info");
        if (info == null) return Result.UNAVAILABLE;
        names[AccountData.QQ] = MusicHttp.val(info, "nick");
        return Result.VALID;
    }

    private Result netease(String cookie) throws Exception {
        JSONObject root = new JSONObject(MusicHttp.http("GET", "https://music.163.com/api/nuser/account/get",
                MusicHttp.neHeaders(cookie), null));
        if (root.optInt("code", -1) == 301) return Result.REJECTED;
        JSONObject profile = root.optJSONObject("profile");
        if (profile == null) return Result.UNAVAILABLE;
        names[AccountData.NETEASE] = MusicHttp.val(profile, "nickname");
        return Result.VALID;
    }

    boolean complete() {
        for (Result result : results) if (result == Result.UNAVAILABLE || result == Result.REJECTED) return false;
        return true;
    }
}
