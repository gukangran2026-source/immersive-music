package com.immersive.music.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

final class CoverArt {
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final ExecutorService thumbnails = Executors.newFixedThreadPool(2);
    private static final ExecutorService player = Executors.newSingleThreadExecutor();
    private static final int LIMIT = 8 * 1024 * 1024;
    private static final LruCache<String,Bitmap> images = new LruCache<String,Bitmap>(LIMIT) {
        @Override protected int sizeOf(String key, Bitmap image) { return image.getAllocationByteCount(); }
    };

    static void load(Context context, String source, boolean thumb, Consumer<Bitmap> result) {
        final Context app = context.getApplicationContext();
        final int size = thumb ? 72 : 512;
        final String key = size + ":" + source;
        Bitmap cached = images.get(key);
        if (cached != null) { result.accept(cached); return; }
        (thumb ? thumbnails : player).execute(() -> {
            Bitmap image = images.get(key);
            if (image == null) {
                try {
                    byte[] data = read(app, source);
                    if (data != null && data.length <= LIMIT) {
                        BitmapFactory.Options options = new BitmapFactory.Options();
                        options.inJustDecodeBounds = true;
                        BitmapFactory.decodeByteArray(data, 0, data.length, options);
                        options.inJustDecodeBounds = false;
                        options.inSampleSize = 1;
                        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > size) options.inSampleSize *= 2;
                        image = BitmapFactory.decodeByteArray(data, 0, data.length, options);
                        if (image != null) images.put(key, image);
                    }
                } catch (Exception error) {
                    if (!thumb) ModData.log("cover", "read error=" + error.getClass().getSimpleName());
                }
            }
            final Bitmap loaded = image;
            main.post(() -> result.accept(loaded));
        });
    }

    private static byte[] read(Context context, String source) throws Exception {
        if (source.startsWith("local:")) {
            String path = source.substring(6);
            MediaMetadataRetriever retriever = new MediaMetadataRetriever();
            try {
                if (path.startsWith("content://")) retriever.setDataSource(context, Uri.parse(path));
                else retriever.setDataSource(path);
                byte[] data = retriever.getEmbeddedPicture();
                if (data != null && data.length > 0) return data;
            } catch (RuntimeException ignored) {
            } finally { retriever.release(); }
            if (path.startsWith("content://")) return null;
            int dot = path.lastIndexOf('.');
            String base = dot > 0 ? path.substring(0, dot) : path;
            for (String ext : new String[]{".jpg", ".jpeg", ".png", ".webp"}) {
                File file = new File(base + ext);
                if (file.isFile()) return bounded(new FileInputStream(file));
            }
            return null;
        }
        if (source.startsWith("/")) return bounded(new FileInputStream(source));
        if (!source.startsWith("https://")) return null;
        URL url = new URL(source);
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        try {
            connection.setUseCaches(false);
            connection.setConnectTimeout(6000);
            connection.setReadTimeout(8000);
            connection.setRequestProperty("User-Agent", "Mozilla/5.0");
            String host = url.getHost();
            connection.setRequestProperty("Referer", host.endsWith(".gtimg.cn") ? "https://y.qq.com/"
                    : host.endsWith(".music.126.net") ? "https://music.163.com/" : "https://www.kugou.com/");
            return bounded(connection.getInputStream());
        } finally { connection.disconnect(); }
    }

    private static byte[] bounded(InputStream stream) throws Exception {
        try (InputStream input = stream) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[16384];
            int count;
            while ((count = input.read(buffer)) != -1) {
                if (bytes.size() + count > LIMIT) return null;
                bytes.write(buffer, 0, count);
            }
            return bytes.toByteArray();
        }
    }
}
