package com.immersive.rewrite;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** 6.5.93：从 Backend 里拆出来的网络层（账号与网络模块分离的第一步）。
 *  只放 HTTP 相关：请求/重试/header 切分。业务逻辑仍留在 Backend。 */
public final class MusicHttp {
    private MusicHttp() {}

    public static String read(InputStream in) throws Exception {
        if (in == null) return "";
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        in.close();
        return new String(b.toByteArray(), "UTF-8");
    }

    /** 逐字符切 header 行——不依赖转义，真实换行与任意个反斜杠+n 都当分隔。 */
    public static String[] hdrSplit(String headers) {
        java.util.ArrayList<String> out = new java.util.ArrayList<>();
        if (headers == null || headers.length() == 0) return new String[0];
        StringBuilder cur = new StringBuilder();
        final int n = headers.length();
        int i = 0;
        while (i < n) {
            char ch = headers.charAt(i);
            if (ch == 10 || ch == 13) {
                out.add(cur.toString());
                cur.setLength(0);
                i++;
                continue;
            }
            if (ch == 92) {           // backslash
                int j = i;
                while (j < n && headers.charAt(j) == 92) j++;
                if (j < n && (headers.charAt(j) == 110 || headers.charAt(j) == 78)) { // n / N
                    out.add(cur.toString());
                    cur.setLength(0);
                    i = j + 1;
                    continue;
                }
                i = j;
                continue;
            }
            cur.append(ch);
            i++;
        }
        out.add(cur.toString());
        return out.toArray(new String[0]);
    }

    public static String hdrClean(String v) {
        if (v == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c >= 32) sb.append(c);
        }
        return sb.toString().trim();
    }

    /** 网络抖动时哪些错误值得重试（DNS / 超时 / 连接被重置 / EOF / SSL）。 */
    public static boolean httpRetriable(String m) {
        if (m == null) return false;
        return m.indexOf("Unable to resolve host") >= 0
                || m.indexOf("Try again") >= 0
                || m.indexOf("timeout") >= 0 || m.indexOf("Timeout") >= 0
                || m.indexOf("reset") >= 0
                || m.indexOf("end of stream") >= 0
                || m.indexOf("Broken pipe") >= 0
                || m.indexOf("closed") >= 0
                || m.indexOf("SSL") >= 0
                || m.indexOf("Connection") >= 0;
    }

    public static String http(String method, String url, String headers, String body) throws Exception {
        Exception last = null;
        for (int attempt = 0; attempt < 4; attempt++) {
            try {
                return httpOnce(method, url, headers, body);
            } catch (Throwable t) {
                last = (t instanceof Exception) ? (Exception) t : new Exception(String.valueOf(t));
                if (httpRetriable(String.valueOf(t.getMessage())) && attempt < 3) {
                    try { Thread.sleep(500L + attempt * 700L); } catch (Throwable ignored) {}
                    continue;
                }
                throw last;
            }
        }
        throw last;
    }

    public static String httpOnce(String method, String url, String headers, String body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(25000);
        c.setRequestMethod(method);
        c.setInstanceFollowRedirects(true);
        if (headers != null) {
            for (String line : hdrSplit(headers)) {
                if (line == null) continue;
                line = line.trim();
                if (line.isEmpty()) continue;
                int k = line.indexOf(':');
                if (k > 0) {
                    String hv = hdrClean(line.substring(k + 1));
                    try { c.setRequestProperty(line.substring(0, k).trim(), hv); } catch (Throwable ignored) {}
                }
            }
        }
        if (body != null && body.length() > 0) {
            c.setDoOutput(true);
            OutputStream os = c.getOutputStream();
            os.write(body.getBytes("UTF-8"));
            os.close();
        }
        int st = c.getResponseCode();
        InputStream in = st >= 400 ? c.getErrorStream() : c.getInputStream();
        String out = read(in);
        c.disconnect();
        if (st < 200 || st >= 300) {
            // 6.5.96：把响应体前 300 字带出来，方便定位 400/429 的真实原因
            String snip = out == null ? "" : out.replace('\n', ' ').replace('\r', ' ').trim();
            if (snip.length() > 300) snip = snip.substring(0, 300);
            throw new Exception("HTTP " + st + (snip.isEmpty() ? "" : " " + snip));
        }
        return out;
    }
}
