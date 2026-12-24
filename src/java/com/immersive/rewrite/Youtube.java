// SPDX-License-Identifier: GPL-3.0-or-later
package com.immersive.rewrite;

import android.content.Context;
import android.os.Looper;
import dalvik.system.InMemoryDexClassLoader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.lang.reflect.Method;
import java.net.URI;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/** Public YouTube Music only. init does no disk I/O. All other calls require a worker. */
final class Youtube {
    private static final int SIZE = 3181528;
    private static final String SHA = "932462c6f51a5ec2178cd3e93ff7142acc0e4e2e964100ee41cf0ebcefc02a4e";
    private static final String BRIDGE = "com.levitunes.yt.YtBridge";
    // Upstream search and openList share one result buffer. Audio and radio have their own.
    private static final ReentrantLock LIST = new ReentrantLock(true);
    private static final ReentrantLock AUDIO = new ReentrantLock(true);
    private static final ReentrantLock RADIO = new ReentrantLock(true);
    private static volatile File file;
    private static volatile Class<?> bridge;
    private static volatile String seed;
    private Youtube() {}

    static synchronized void init(Context c, String modRoot) {
        File next = modRoot == null || modRoot.isEmpty() ? null : new File(modRoot, "ytbridge/classes.dex");
        if (next == null || !next.equals(file)) { bridge = null; seed = null; }
        file = next;
    }

    private static synchronized Class<?> load() throws Exception {
        if (bridge != null) return bridge;
        if (file == null || file.length() != SIZE) throw new IOException("YouTube 组件缺失或版本不符，请重新导入完整安装包");
        byte[] dex = new byte[SIZE];
        try (java.io.DataInputStream in = new java.io.DataInputStream(new FileInputStream(file))) {
            in.readFully(dex);
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest(dex))
            hex.append(Integer.toHexString(256 | (b & 255)).substring(1));
        if (!SHA.contentEquals(hex)) throw new IOException("YouTube 组件校验失败");
        // Use the boot parent only; do not pick up the launcher's versions of third-party jars.
        ClassLoader loader = new InMemoryDexClassLoader(ByteBuffer.wrap(dex), Context.class.getClassLoader());
        Class<?> cls = Class.forName(BRIDGE, true, loader);
        if (cls.getClassLoader() != loader || !"1.11.1".equals(cls.getMethod("version").invoke(null)))
            throw new IOException("YouTube 组件不兼容");
        bridge = cls;
        return cls;
    }

    private static void lock(ReentrantLock channel) throws Exception {
        if (Looper.myLooper() != null && Looper.myLooper() == Looper.getMainLooper())
            throw new IllegalStateException("YouTube 需在工作线程调用");
        if (!channel.tryLock(8, TimeUnit.SECONDS)) throw new IOException("YouTube 请求繁忙，请稍后重试");
    }

    private static void waitFor(Class<?> api, String channel, String action) throws Exception {
        Method state = api.getMethod(channel + "State");
        long start = System.nanoTime();
        while (System.nanoTime() - start < TimeUnit.SECONDS.toNanos(40)) {
            int value = (int) state.invoke(null);
            if (value == 2) return;
            if (value != 1) throw new IOException("YouTube " + action + "失败，请检查网络、内容可用性或组件版本");
            Thread.sleep(80);
        }
        throw new IOException("YouTube " + action + "超时");
    }

    private static String input(String value) {
        String s = value == null ? "" : value.trim();
        if (s.isEmpty() || s.length() > 2048) throw new IllegalArgumentException("请输入有效的 YouTube 关键词或链接");
        return s;
    }

    private static String listLink(String value) {
        String s = input(value);
        if (s.matches("[A-Za-z0-9_-]{1,256}")) return s;
        URI uri = URI.create(s);
        String host = uri.getHost();
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getUserInfo() != null || uri.getPort() != -1
                || host == null || !host.matches("(?i)(?:(?:www|music|m)\\.)?youtube\\.com|youtu\\.be"))
            throw new IllegalArgumentException("请使用 YouTube 或 YouTube Music 的 HTTPS 链接");
        return s;
    }

    static Backend.Page search(String q) throws Exception {
        String s = input(q);
        return s.contains("://") ? playlist(s) : tracks(s, false);
    }
    static Backend.Page playlist(String id) throws Exception { return tracks(listLink(id), true); }

    private static Backend.Page tracks(String value, boolean list) throws Exception {
        lock(LIST);
        try {
            Class<?> api = load();
            api.getMethod(list ? "openList" : "search", String.class).invoke(null, value);
            waitFor(api, "search", list ? "歌单加载" : "搜索");
            Backend.Page page = new Backend.Page();
            String album = list ? (String) api.getMethod("listTitle").invoke(null) : "";
            int count = (int) api.getMethod("resultCount").invoke(null);
            Method title = api.getMethod("resultTitle", int.class), artist = api.getMethod("resultArtist", int.class);
            Method id = api.getMethod("resultId", int.class), thumb = api.getMethod("resultThumb", int.class);
            for (int i = 0; i < count; ++i) {
                String video = (String) id.invoke(null, i);
                if (video.matches("[A-Za-z0-9_-]{11}"))
                    page.add((String) title.invoke(null, i), (String) artist.invoke(null, i), album, video,
                            (String) thumb.invoke(null, i));
            }
            return page;
        } finally { LIST.unlock(); }
    }

    static String[][] collections(String q, boolean albums) throws Exception {
        String term = input(q);
        lock(LIST);
        try {
            Class<?> api = load();
            api.getMethod("searchEx", String.class, int.class).invoke(null, term, albums ? 1 : 2);
            waitFor(api, "search", albums ? "专辑搜索" : "歌单搜索");
            ArrayList<String[]> rows = new ArrayList<>();
            int count = (int) api.getMethod("resultCount").invoke(null);
            Method title = api.getMethod("resultTitle", int.class), id = api.getMethod("resultId", int.class);
            for (int i = 0; i < count; ++i) {
                String url;
                try { url = listLink((String) id.invoke(null, i)); }
                catch (IllegalArgumentException invalid) { continue; }
                rows.add(new String[]{(String) title.invoke(null, i), url});
            }
            return rows.toArray(new String[0][]);
        } finally { LIST.unlock(); }
    }

    static String stream(String id) throws Exception {
        if (id == null || !id.matches("[A-Za-z0-9_-]{11}")) throw new IllegalArgumentException("无效的 YouTube 视频 ID");
        lock(AUDIO);
        try {
            Class<?> api = load();
            api.getMethod("resolve", String.class).invoke(null, id);
            waitFor(api, "stream", "取流");
            if (!id.equals(api.getMethod("streamId").invoke(null))) throw new IOException("YouTube 请求已变更");
            String url = (String) api.getMethod("streamUrl").invoke(null);
            URI uri = URI.create(url);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null)
                throw new IOException("YouTube 未返回可播放的 HTTPS 地址");
            seed = id;
            return url;
        } finally { AUDIO.unlock(); }
    }

    /** Public discovery, not a private user feed. No history is persisted. */
    static Backend.Page discover(int tab) throws Exception {
        String video = seed;
        if (tab == 0) return search("new music releases " + java.util.Calendar.getInstance().get(java.util.Calendar.YEAR));
        if (tab != 1 || video == null) return search(tab == 1 ? "popular songs mix" : "top hits global");
        lock(RADIO);
        try {
            Class<?> api = load();
            api.getMethod("radioStart", String.class).invoke(null, video);
            waitFor(api, "radio", "相似电台");
            Backend.Page page = new Backend.Page();
            HashSet<String> seen = new HashSet<>();
            int count = (int) api.getMethod("radioCount").invoke(null);
            Method item = api.getMethod("radioItem", int.class);
            for (int i = 0; i < count; ++i) {
                String[] row = ((String) item.invoke(null, i)).split("\t", -1);
                if (row.length == 5 && row[0].matches("[A-Za-z0-9_-]{11}") && seen.add(row[0]))
                    page.add(row[1], row[2], "", row[0], row[4]);
            }
            return page;
        } finally { RADIO.unlock(); }
    }
}
