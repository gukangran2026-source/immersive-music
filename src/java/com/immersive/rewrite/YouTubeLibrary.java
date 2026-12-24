package com.immersive.rewrite;

import org.json.JSONArray;
import org.json.JSONObject;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;

/** Signed-in library only. Never pass bearer tokens to the public playback bridge. */
final class YouTubeLibrary {
    private static String enc(String value) throws Exception { return URLEncoder.encode(value, "UTF-8"); }
    private static JSONObject request(String path, boolean post) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL("https://www.googleapis.com/youtube/v3/" + path).openConnection();
        try {
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(10000); c.setReadTimeout(15000);
            c.setRequestProperty("Authorization", "Bearer " + CloudAuth.token(5));
            if (post) { c.setRequestMethod("POST"); c.setFixedLengthStreamingMode(0); c.setDoOutput(true); c.getOutputStream().close(); }
            int status = c.getResponseCode();
            if (status == 204 && post) return new JSONObject();
            if (status != 200) throw new Exception("YouTube HTTP " + status + (status == 401 ? "，请重新登录" : status == 403 ? "，请检查授权及配额" : ""));
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] buf = new byte[8192]; int n;
                while ((n = in.read(buf)) != -1) {
                    if (bytes.size() + n > 4194304) throw new Exception("YouTube 响应过大");
                    bytes.write(buf,0,n);
                }
                return new JSONObject(bytes.toString("UTF-8"));
            }
        } finally { c.disconnect(); }
    }
    static String nickname() throws Exception {
        return request("channels?part=snippet&mine=true",false).getJSONArray("items").getJSONObject(0).getJSONObject("snippet").getString("title");
    }
    static boolean favorite(String id) throws Exception {
        String rating = request("videos/getRating?id=" + enc(id),false).getJSONArray("items").getJSONObject(0).getString("rating");
        return "like".equals(rating);
    }
    static void favorite(String id, boolean on) throws Exception {
        request("videos/rate?id=" + enc(id) + "&rating=" + (on ? "like" : "none"), true);
    }
    static String[][] playlists() throws Exception {
        ArrayList<String[]> rows = new ArrayList<>();
        rows.add(new String[]{"我喜欢的 YouTube 视频", "@likes"});
        String next = "";
        do {
            JSONObject result = request("playlists?part=snippet&mine=true&maxResults=50" + next, false);
            JSONArray items = result.getJSONArray("items");
            for (int i=0; i<items.length(); i++) {
                JSONObject item = items.getJSONObject(i);
                rows.add(new String[]{item.getJSONObject("snippet").getString("title"),item.getString("id")});
            }
            next = result.optString("nextPageToken", "");
            if (!next.isEmpty()) next = "&pageToken=" + enc(next);
        } while (!next.isEmpty() && rows.size() < 500);
        return rows.toArray(new String[0][]);
    }
    static Backend.Page playlist(String id) throws Exception {
        Backend.Page page = new Backend.Page(5);
        boolean likes = "@likes".equals(id);
        String path = likes ? "videos?myRating=like" : "playlistItems?playlistId=" + enc(id);
        String next = "";
        for (int batch=0; batch<10; batch++) {
            JSONObject result = request(path + "&part=snippet&maxResults=50" + next,false);
            JSONArray items = result.getJSONArray("items");
            for (int i=0; i<items.length(); i++) {
                JSONObject item = items.getJSONObject(i), s = item.getJSONObject("snippet");
                String video = likes ? item.getString("id") : s.getJSONObject("resourceId").getString("videoId");
                if (!video.matches("[a-zA-Z0-9_-]{11}") || !s.has("thumbnails")) continue;
                page.add(s.getString("title"), s.optString("videoOwnerChannelTitle",s.optString("channelTitle")), "", video,
                         "https://i.ytimg.com/vi/" + video + "/hqdefault.jpg");
            }
            next = result.optString("nextPageToken", "");
            if (next.isEmpty()) break;
            next = "&pageToken=" + enc(next);
        }
        return page;
    }
}
