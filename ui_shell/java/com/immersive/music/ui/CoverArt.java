// SPDX-License-Identifier: GPL-3.0-or-later
package com.immersive.music.ui;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import java.io.File;
import java.util.HashSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 6.7.34：封面内存缓存（朋友 6.6.5 的 CoverArt 移植过来）。
 *
 * <p>以前 {@code CoverView.setCoverPath} 直接在 UI 线程
 * {@code BitmapFactory.decodeFile} 全尺寸解码，切歌时面板会顿一下；
 * 也没有任何内存缓存，来回切歌重复解码。
 *
 * <p>这里做三件事：
 * <ul>
 *   <li>{@link LruCache} 按 {@code getAllocationByteCount()} 计上限 8MB，key = {@code reqPx:path}；</li>
 *   <li>没命中就丢后台线程解码，{@code inSampleSize} 按需要的像素边长算（2 的幂）；</li>
 *   <li>同一个 key 的并发请求只解一次（inflight 集合去重）。</li>
 * </ul>
 */
public final class CoverArt {
    private CoverArt() {}

    /** 解码完成回调：永远在主线程调。bitmap 可能为 null（解不出来 / 文件没了）。 */
    public interface Callback {
        void onBitmap(String path, Bitmap bmp);
    }

    private static final int MAX_BYTES = 8 * 1024 * 1024;
    private static final LruCache<String, Bitmap> CACHE = new LruCache<String, Bitmap>(MAX_BYTES) {
        @Override protected int sizeOf(String key, Bitmap v) {
            return v == null ? 0 : v.getAllocationByteCount();
        }
    };
    /** 6.7.37：同一个 key 的所有等待者。以前只用一个 INFLIGHT 集合「在解就 return」，
     *  后来的调用者拿不到回调（切歌/面板重建时新建的 CoverView 就永远空着）。 */
    private static final java.util.HashMap<String, java.util.ArrayList<Callback>> WAITERS =
            new java.util.HashMap<String, java.util.ArrayList<Callback>>();
    private static final ExecutorService POOL = Executors.newFixedThreadPool(2);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** 只查缓存（不触发解码）：命中返回位图，否则 null。 */
    public static Bitmap peek(String path, int reqPx) {
        if (path == null || path.isEmpty()) return null;
        try { return CACHE.get(reqPx + ":" + path); } catch (Throwable t) { return null; }
    }

    /** 取封面。命中缓存会**同步**回调（仍在主线程）；否则后台解码后回主线程回调。 */
    public static void load(final String path, final int reqPx, final Callback cb) {
        if (path == null || path.isEmpty() || cb == null) return;
        final String key = reqPx + ":" + path;
        final Bitmap hit = peek(path, reqPx);
        if (hit != null) {
            cb.onBitmap(path, hit);
            return;
        }
        boolean first;
        synchronized (WAITERS) {
            java.util.ArrayList<Callback> ws = WAITERS.get(key);
            first = (ws == null);
            if (first) {
                ws = new java.util.ArrayList<Callback>();
                WAITERS.put(key, ws);
            }
            ws.add(cb);
        }
        if (!first) return;   // 已经在解了：解完一起回调
        POOL.execute(new Runnable() {
            @Override public void run() {
                Bitmap b = null;
                try { b = decode(path, reqPx); } catch (Throwable ignored) { b = null; }
                if (b != null) {
                    try { CACHE.put(key, b); } catch (Throwable ignored) {}
                }
                final Bitmap fb = b;
                java.util.ArrayList<Callback> ws = null;
                synchronized (WAITERS) { ws = WAITERS.remove(key); }
                if (ws == null) return;
                for (int i = 0; i < ws.size(); i++) {
                    final Callback c = ws.get(i);
                    MAIN.post(new Runnable() {
                        @Override public void run() { c.onBitmap(path, fb); }
                    });
                }
            }
        });
    }

    /** 粗估 inSampleSize（2 的幂）：解出来的边长只要不小于 reqPx 就行。 */
    private static Bitmap decode(String path, int reqPx) {
        final File f = new File(path);
        if (!f.isFile() || f.length() <= 0) return null;
        final BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, o);
        final int sw = o.outWidth;
        final int sh = o.outHeight;
        if (sw <= 0 || sh <= 0) return null;
        final int want = Math.max(48, reqPx);
        int sample = 1;
        while (sw / (sample * 2) >= want && sh / (sample * 2) >= want) sample *= 2;
        final BitmapFactory.Options d = new BitmapFactory.Options();
        d.inSampleSize = sample;
        return BitmapFactory.decodeFile(path, d);
    }

    /** 清空缓存（换账号/换主题时可用）。 */
    public static void clear() {
        try { CACHE.evictAll(); } catch (Throwable ignored) {}
    }
}
