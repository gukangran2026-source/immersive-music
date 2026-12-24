package com.immersive.rewrite;

import com.immersive.music.ui.ModData;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;
import org.json.JSONObject;

final class MusicHttp {
    static String ua() {
        return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36";
    }
    static String kua() {
        return "Mozilla/5.0 (Linux; Android 13; SM-G991B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";
    }
    static String neHAnon() {
        return "User-Agent: " + ua() + "\\nReferer: https://music.163.com/\\nCookie: os=pc; appver=8.9.70; osver=Microsoft-Windows-10; deviceId=musicmod";
    }
    static String kgH() {
        return "User-Agent: " + kua() + "\\nReferer: https://m.kugou.com/";
    }
    static String esc(String s) {
        if (s == null) return "";
        return s.replace("\\\\", "\\\\\\\\").replace("\"", "\\\\\"");
    }
    static String val(JSONObject o, String k) {
        String v = o.optString(k);
        return v == null || "null".equals(v) ? "" : v;
    }
    static String md5Hex(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] d = md.digest(text.getBytes("UTF-8"));
            StringBuilder b = new StringBuilder();
            for (byte x : d) b.append(String.format("%02x", x & 0xff));
            return b.toString();
        } catch (Throwable t) { return ""; }
    }

    static String qqHeaders(String cookie) {
        return "User-Agent: " + ua() + "\\nReferer: https://y.qq.com/" + (cookie.isEmpty() ? "" : "\\nCookie: " + cookie);
    }

    static String neHeaders(String cookie) {
        return cookie.isEmpty() ? neHAnon() : "User-Agent: " + ua() + "\\nReferer: https://music.163.com/\\nCookie: " + cookie;
    }

    private static HttpURLConnection connection(String method, String url, String headers, boolean follow) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setUseCaches(false);
        connection.setConnectTimeout(12000);
        connection.setReadTimeout(15000);
        connection.setRequestMethod(method);
        connection.setInstanceFollowRedirects(follow);
        if (headers != null) {
            for (String line : headers.replace("\\n", "\n").split("\n")) {
                int split = line.indexOf(':');
                if (split > 0) connection.setRequestProperty(line.substring(0, split).trim(), line.substring(split + 1).trim());
            }
        }
        return connection;
    }

    static String http(String method, String url, String headers, String body) throws IOException {
        return new String(httpBytes(method, url, headers, body), StandardCharsets.UTF_8);
    }

    static byte[] httpBytes(String method, String url, String headers, String body) throws IOException {
        HttpURLConnection connection = connection(method, url, headers, true);
        try {
            if (body != null && !body.isEmpty()) {
                connection.setDoOutput(true);
                try (OutputStream output = connection.getOutputStream()) { output.write(body.getBytes(StandardCharsets.UTF_8)); }
            }
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) {
                ModData.log("network", "status=" + status);
                throw new IOException("HTTP " + status);
            }
            try (InputStream input = connection.getInputStream()) {
                ByteArrayOutputStream result = new ByteArrayOutputStream();
                byte[] buffer = new byte[16384];
                int count;
                while ((count = input.read(buffer)) != -1) result.write(buffer, 0, count);
                return result.toByteArray();
            }
        } finally { connection.disconnect(); }
    }

    static String httpSetCookie(String url, String headers) throws IOException {
        HttpURLConnection connection = connection("GET", url, headers, false);
        try {
            int status = connection.getResponseCode();
            StringBuilder result = new StringBuilder();
            for (Map.Entry<String,List<String>> header : connection.getHeaderFields().entrySet()) {
                if (!"Set-Cookie".equalsIgnoreCase(header.getKey())) continue;
                for (String value : header.getValue()) {
                    if (result.length() > 0) result.append("; ");
                    result.append(value);
                }
            }
            ModData.log("login", "exchange HTTP " + status);
            return result.toString();
        } finally { connection.disconnect(); }
    }
}
