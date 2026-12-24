package com.immersive.music.ui;

import android.content.Context;
import android.util.AtomicFile;
import android.util.Xml;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import org.json.JSONObject;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.xmlpull.v1.XmlPullParser;

public final class ModData {
    public static final String ROOT = "/storage/emulated/0/Android/media/org.levimc.launcher/沉浸播放/data";
    private static final String KEY = "immersive.musicmod6.storage";
    private static final Map<String,ModData> stores = new HashMap<>();
    private static final ExecutorService writer = Executors.newSingleThreadExecutor();
    private final Properties values = new Properties();
    private final AtomicFile file;
    private boolean readable = true;
    private static volatile boolean failed;

    public static synchronized ModData open(Context context, String name) {
        if (!name.matches("[a-zA-Z0-9_.-]+")) throw new IllegalArgumentException();
        ModData store = stores.get(name);
        if (store == null) {
            store = new ModData(context, name);
            stores.put(name, store);
        }
        return store;
    }

    private ModData(Context context, String name) {
        File path = new File(ROOT, name + ".json");
        File previous = new File(ROOT, name + ".bin");
        file = new AtomicFile(path);
        try {
            if (path.exists() || new File(path + ".bak").exists()) {
                JSONObject data = new JSONObject(new String(file.readFully(), StandardCharsets.UTF_8));
                java.util.Iterator<String> fields = data.keys();
                while (fields.hasNext()) {
                    String field = fields.next();
                    values.setProperty(field, data.getString(field));
                }
            } else if (previous.exists() || new File(previous + ".bak").exists()) {
                byte[] bytes = new AtomicFile(previous).readFully();
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, bytes, 0, 12));
                cipher.updateAAD(name.getBytes(StandardCharsets.UTF_8));
                values.load(new ByteArrayInputStream(cipher.doFinal(bytes, 12, bytes.length - 12)));
                save();
            } else {
                importLegacy(context, name);
                save();
            }
        } catch (Exception error) {
            readable = false;
            failed = true;
            log("storage", "open error=" + error.getClass().getSimpleName());
        }
    }

    private void importLegacy(Context context, String name) throws Exception {
        File legacy = new File(context.getApplicationInfo().dataDir, "shared_prefs/" + name + ".xml");
        if (!legacy.isFile()) return;
        try (FileInputStream stream = new FileInputStream(legacy)) {
            XmlPullParser parser = Xml.newPullParser();
            parser.setInput(stream, "UTF-8");
            while (parser.next() != XmlPullParser.END_DOCUMENT) {
                if (parser.getEventType() != XmlPullParser.START_TAG || parser.getDepth() != 2) continue;
                String field = parser.getAttributeValue(null, "name");
                if (field == null || "favorite_cache".equals(field) || "local_favorites".equals(field)) continue;
                String value = "string".equals(parser.getName()) ? parser.nextText() : parser.getAttributeValue(null, "value");
                if (value != null) values.setProperty(field, value);
            }
        }
    }

    private static synchronized SecretKey key() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        return (SecretKey) store.getKey(KEY, null);
    }

    private void save() {
        if (!readable) return;
        writer.execute(() -> write((Properties) values.clone()));
    }

    private boolean write(Properties snapshot) {
        FileOutputStream output = null;
        try {
            ensureRoot();
            byte[] plain = new JSONObject(snapshot).toString(2).getBytes(StandardCharsets.UTF_8);
            output = file.startWrite();
            output.write(plain);
            file.finishWrite(output);
            return true;
        } catch (Exception error) {
            if (output != null) file.failWrite(output);
            failed = true;
            log("storage", "save error=" + error.getClass().getSimpleName());
            return false;
        }
    }

    public static void exportLogs(Context context, android.net.Uri destination, java.util.function.Consumer<Boolean> done) {
        writer.execute(() -> {
            boolean success = false;
            try (java.io.OutputStream output = context.getContentResolver().openOutputStream(destination, "wt");
                 java.util.zip.ZipOutputStream archive = new java.util.zip.ZipOutputStream(output)) {
                byte[] buffer = new byte[16384];
                int count = 0;
                for (String filename : new String[]{"music.log", "music.log.1", "fav.log", "fav.log.1", "world_mesh.log", "world_mesh2.log"}) {
                    File source = new File(ROOT, filename);
                    if (!source.isFile() || !source.getCanonicalFile().equals(source)) continue;
                    try (FileInputStream input = new FileInputStream(source)) {
                        archive.putNextEntry(new java.util.zip.ZipEntry(filename));
                        int read;
                        while ((read = input.read(buffer)) != -1) archive.write(buffer, 0, read);
                        archive.closeEntry();
                        count++;
                    }
                }
                archive.finish();
                success = count > 0;
            } catch (Exception error) { success = false; }
            done.accept(success);
        });
    }

    private static void ensureRoot() throws IOException {
        File dir = new File(ROOT);
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException();
        if (!dir.canWrite() || !dir.getCanonicalPath().equals(ROOT)) throw new IOException();
    }

    public static boolean failed() { return failed; }

    public static void log(String category, String message) {
        if (!category.matches("[a-z]+")) return;
        String record = System.currentTimeMillis() + " 6.6.3 " + category + " " + message.replaceAll("[\\r\\n]", " ") + "\n";
        writer.execute(() -> {
            try {
                ensureRoot();
                File path = new File(ROOT, category.equals("fav") ? "fav.log" : "music.log");
                if (path.length() >= 524288 && !path.renameTo(new File(path + ".1"))) throw new IOException();
                try (FileOutputStream output = new FileOutputStream(path, true)) {
                    output.write(record.getBytes(StandardCharsets.UTF_8));
                }
            } catch (IOException error) { failed = true; }
        });
    }

    public String getString(String field, String fallback) { return values.getProperty(field, fallback); }
    public int getInt(String field, int fallback) { return Integer.parseInt(getString(field, String.valueOf(fallback))); }
    public float getFloat(String field, float fallback) { return Float.parseFloat(getString(field, String.valueOf(fallback))); }
    public boolean getBoolean(String field, boolean fallback) { return Boolean.parseBoolean(getString(field, String.valueOf(fallback))); }
    public Editor edit() { return new Editor(); }

    public final class Editor {
        private final Map<String,String> changes = new HashMap<>();
        public Editor putString(String field, String value) { changes.put(field, value); return this; }
        public Editor putBoolean(String field, boolean value) { return putString(field, String.valueOf(value)); }
        public Editor putInt(String field, int value) { return putString(field, String.valueOf(value)); }
        public Editor putFloat(String field, float value) { return putString(field, String.valueOf(value)); }
        public Editor remove(String field) { return putString(field, null); }
        private boolean merge(Properties target) {
            boolean dirty = false;
            for (Map.Entry<String,String> entry : changes.entrySet()) {
                String field = entry.getKey(), value = entry.getValue();
                if (value == null) dirty |= target.remove(field) != null;
                else dirty |= !value.equals(target.setProperty(field, value));
            }
            return dirty;
        }

        public void commitAsync(java.util.function.Consumer<Boolean> done) {
            writer.execute(() -> {
                Properties next = (Properties) values.clone();
                merge(next);
                boolean success = readable && write(next);
                if (success) synchronized (values) { merge(values); }
                new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> done.accept(success));
            });
        }

        public void apply() {
            synchronized (values) {
                if (merge(values)) save();
            }
        }
    }
}
