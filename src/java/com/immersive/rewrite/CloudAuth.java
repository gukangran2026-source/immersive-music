package com.immersive.rewrite;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import com.immersive.music.ui.ModData;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.util.Base64;
import android.widget.EditText;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URL;
import java.net.URLEncoder;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.HashSet;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.net.ssl.HttpsURLConnection;

import static java.nio.charset.StandardCharsets.UTF_8;

/** External browser OAuth. Only explicit grants made here are read or stored. */
public final class CloudAuth {
    private static final int YT = 5, PORT = 43821;
    private static final String LOOP = "http://127.0.0.1:" + PORT + "/callback";
    private static final String YT_SCOPE = "https://www.googleapis.com/auth/youtube.force-ssl";
    private static final String VAULT = "immersive.cloud.oauth.v1";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Object[] REFRESH = {new Object(), new Object()};
    private static final Grant[] grants = new Grant[2];
    private static Activity activity;
    private static File config;
    private static ModData prefs;
    private static Attempt pending;
    private static AlertDialog dialog;
    private static int generation;
    private static final int[] loginEpoch = new int[2];
    private CloudAuth() {}

    private static int slot(int src) {
        if (src != YT) throw new IllegalArgumentException("Unsupported cloud source");
        return src - YT;
    }

    private static String required(JSONObject json, String key) throws Exception {
        String value = json.isNull(key) ? "" : json.optString(key, "").trim();
        if (value.isEmpty() || value.equals("null")) throw new IOException();
        return value;
    }

    private static String read(InputStream input) throws Exception {
        try (InputStream in = input) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            for (int n; (n = in.read(buf)) >= 0;) {
                if (bytes.size() + n > 65536) throw new IOException();
                bytes.write(buf, 0, n);
            }
            return bytes.toString("UTF-8");
        }
    }

    private static final class Client {
        final int src;
        final String id, redirect, endpoint, scope;
        Client(int src, File file) throws Exception {
            this.src = src;
            JSONObject json = new JSONObject(read(new FileInputStream(file)));
            id = required(json, "google_client_id");
            scope = YT_SCOPE;
            redirect = required(json, "google_redirect_uri");
            endpoint = required(json, "google_token_endpoint");
            if (src == YT) {
                URI callback = https(redirect), broker = https(endpoint);
                if (!callback.getRawAuthority().equals(broker.getRawAuthority())) throw new IOException();
            }
        }
        private static URI https(String value) throws Exception {
            URI uri = new URI(value);
            if (!"https".equals(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
                    || uri.getRawQuery() != null || uri.getRawFragment() != null) throw new IOException();
            return uri;
        }
        byte[] binding() {
            return (VAULT + "|" + src + "|" + id + "|" + redirect + "|" + endpoint + "|" + scope).getBytes(UTF_8);
        }
    }

    private static final class Grant {
        final Client client;
        final String access, refresh;
        final long expiry;
        Grant(Client c, String access, String refresh, long expiry) {
            this.client = c; this.access = access; this.refresh = refresh; this.expiry = expiry;
        }
    }

    private static String b64(byte[] data) {
        return Base64.encodeToString(data, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
    }
    private static String nonce() {
        byte[] bytes = new byte[32]; RANDOM.nextBytes(bytes); return b64(bytes);
    }
    private static synchronized SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        return (SecretKey) ks.getKey(VAULT, null);
    }
    private static String serialize(Grant grant) throws Exception {
        return new JSONObject().put("access", grant.access).put("refresh", grant.refresh)
                .put("expiry", grant.expiry).put("binding", b64(grant.client.binding())).toString();
    }
    private static Grant restore(Client client, String value) throws Exception {
        JSONObject json;
        if (value.startsWith("{")) {
            json = new JSONObject(value);
            if (!b64(client.binding()).equals(json.optString("binding"))) throw new IOException();
        } else {
            String[] parts = value.split("\\.", -1);
            if (parts.length != 2) throw new IOException();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Base64.decode(parts[0], Base64.URL_SAFE)));
            cipher.updateAAD(client.binding());
            json = new JSONObject(new String(cipher.doFinal(Base64.decode(parts[1], Base64.URL_SAFE)), UTF_8));
        }
        return new Grant(client, required(json, "access"), json.optString("refresh", ""), json.optLong("expiry"));
    }

    public static synchronized void init(Activity a, String dataDir) {
        stop();
        activity = a;
        if (a == null) return;
        config = new File(ModData.ROOT, "cloud.json");
        prefs = ModData.open(a, VAULT);
        for (int src = YT; src <= YT; src++) {
            String serialized = prefs.getString(String.valueOf(src), "");
            if (serialized.isEmpty()) continue;
            try {
                Grant restored = restore(new Client(src, config), serialized);
                grants[slot(src)] = restored;
                if (!serialized.startsWith("{")) save(restored, serialize(restored));
            }
            catch (Exception ignored) { /* Missing config, changed client or unavailable keystore: fail closed. */ }
        }
    }
    public static synchronized boolean loggedIn(int src) {
        if (src != YT) return false;
        Grant g = grants[slot(src)];
        return g != null && (g.expiry > System.currentTimeMillis() || !g.refresh.isEmpty());
    }
    public static synchronized void logout(int src) {
        int i = slot(src);
        loginEpoch[i]++;
        if (pending != null && pending.client.src == src) cancel();
        grants[i] = null;
        if (prefs != null) prefs.edit().remove(String.valueOf(src)).apply();
    }
    public static synchronized void stop() {
        generation++;
        cancel();
        activity = null; prefs = null; config = null;
        Arrays.fill(grants, null);
    }
    private static void cancel() {
        Attempt a = pending; pending = null;
        if (a != null) { MAIN.removeCallbacks(a.timeout); a.close(); }
        AlertDialog old = dialog; dialog = null;
        if (old != null) MAIN.post(() -> { try { old.dismiss(); } catch (Exception ignored) {} });
    }
    private static void save(Grant g, String serialized) {
        prefs.edit().putString(String.valueOf(g.client.src), serialized).apply();
        grants[slot(g.client.src)] = g;
    }

    /** Worker thread only. Serialize refreshes per provider, not across providers. */
    public static String token(int src) throws Exception {
        int i = slot(src);
        synchronized (REFRESH[i]) {
            final Grant old;
            synchronized (CloudAuth.class) { old = grants[i]; }
            if (old == null) throw new IOException("请先登录音源账号");
            if (old.expiry > System.currentTimeMillis() + 60000L) return old.access;
            if (old.refresh.isEmpty()) throw new IOException("授权已过期，请重新登录");
            if (Looper.myLooper() == Looper.getMainLooper()) throw new IOException("请在后台线程刷新授权");
            try {
                Grant next = exchange(old.client, null, null, old.refresh);
                String serialized = serialize(next);
                synchronized (CloudAuth.class) {
                    if (grants[i] != old) throw new IOException();
                    save(next, serialized);
                }
                return next.access;
            } catch (Rejected rejected) {
                synchronized (CloudAuth.class) {
                    if (grants[i] == old) {
                        grants[i] = null;
                        prefs.edit().remove(String.valueOf(src)).apply();
                    }
                }
                throw new IOException("授权已失效，请重新登录");
            } catch (Exception ignored) { throw new IOException("刷新授权失败，请检查网络或重新登录"); }
        }
    }

    private static final class Rejected extends IOException {}
    private static String enc(String s) throws Exception { return URLEncoder.encode(s, "UTF-8"); }
    private static Grant exchange(Client c, String code, String verifier, String refresh) throws Exception {
        String form = "client_id=" + enc(c.id) + (code != null
                ? "&grant_type=authorization_code&code=" + enc(code) + "&code_verifier=" + enc(verifier)
                    + "&redirect_uri=" + enc(c.redirect)
                : "&grant_type=refresh_token&refresh_token=" + enc(refresh));
        HttpsURLConnection conn = (HttpsURLConnection) new URL(c.endpoint).openConnection();
        try {
            conn.setInstanceFollowRedirects(false); conn.setUseCaches(false);
            conn.setConnectTimeout(10000); conn.setReadTimeout(15000);
            conn.setRequestMethod("POST"); conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            conn.setRequestProperty("Accept", "application/json");
            try (OutputStream out = conn.getOutputStream()) { out.write(form.getBytes(UTF_8)); }
            int status = conn.getResponseCode();
            if (status != 200) {
                if (status == 400 && "invalid_grant".equals(new JSONObject(read(conn.getErrorStream())).optString("error")))
                    throw new Rejected();
                throw new IOException();
            }
            JSONObject json = new JSONObject(read(conn.getInputStream()));
            if (!"Bearer".equalsIgnoreCase(required(json, "token_type"))) throw new IOException();
            if (json.has("scope") && !new HashSet<>(Arrays.asList(required(json, "scope").split(" +")))
                    .containsAll(Arrays.asList(c.scope.split(" ")))) throw new IOException();
            int seconds = json.optInt("expires_in", 0);
            if (seconds <= 0) throw new IOException();
            String access = required(json, "access_token");
            if (access.contains("\n") || access.contains("\r")) throw new IOException();
            String next = json.isNull("refresh_token") ? "" : json.optString("refresh_token", "");
            if (next.isEmpty()) next = refresh == null ? "" : refresh;
            return new Grant(c, access, next, System.currentTimeMillis() + seconds * 1000L);
        } finally { conn.disconnect(); }
    }

    private static final class Attempt {
        final Client client;
        final Runnable success;
        final String state = nonce(), verifier = nonce();
        final Runnable timeout = () -> fail(this, "授权超时，请重新登录");
        ServerSocket server;
        Attempt(Client c, Runnable done) { client = c; success = done; }
        void close() { if (server != null) try { server.close(); } catch (IOException ignored) {} }
        String authorize() throws Exception {
            String challenge = b64(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(UTF_8)));
            return "https://accounts.google.com/o/oauth2/v2/auth?access_type=offline&prompt=consent"
                    + "&response_type=code&client_id=" + enc(client.id) + "&redirect_uri=" + enc(client.redirect)
                    + "&scope=" + enc(client.scope) + "&state=" + state + "&code_challenge_method=S256&code_challenge=" + challenge;
        }
        String validate(String link) throws Exception {
            if (link.length() > 8192 || !link.startsWith(client.redirect + "?") || link.contains("#")) throw new IOException();
            Uri uri = Uri.parse(link);
            if (uri.getQueryParameters("state").size() != 1 || !state.equals(uri.getQueryParameter("state"))) throw new IOException();
            if (uri.getQueryParameter("error") != null) throw new Rejected();
            if (uri.getQueryParameters("code").size() != 1) throw new IOException();
            String code = uri.getQueryParameter("code");
            if (code == null || code.isEmpty()) throw new IOException();
            return code;
        }
    }
    private static void notice(String msg) {
        if (activity != null) Toast.makeText(activity, msg, Toast.LENGTH_LONG).show();
    }
    private static void fail(Attempt a, String msg) {
        MAIN.post(() -> {
            synchronized (CloudAuth.class) {
                if (pending != a) return;
                cancel(); notice(msg);
            }
        });
    }
    public static synchronized void login(int src, Runnable onSuccess) {
        final int epoch = ++loginEpoch[slot(src)];
        final int version = generation;
        MAIN.post(() -> {
            synchronized (CloudAuth.class) {
                if (version != generation || epoch != loginEpoch[slot(src)] || activity == null
                        || activity.isFinishing() || activity.isDestroyed()) return;
                cancel();
                try {
                    Client c = new Client(src, config);
                    Attempt a = pending = new Attempt(c, onSuccess);
                    MAIN.postDelayed(a.timeout, 300000L);
                    {
                        dialog = new AlertDialog.Builder(activity).setTitle("YouTube 授权")
                                .setMessage("仅在信任以下授权服务时继续：\n" + new URI(c.endpoint).getHost()
                                        + "\n授权后，复制回调页面的完整网址，返回游戏粘贴。")
                                .setPositiveButton("打开浏览器", (d, w) -> launch(a))
                                .setNegativeButton("取消", (d, w) -> fail(a, "已取消授权"))
                                .setOnCancelListener(d -> fail(a, "已取消授权")).show();
                    }
                } catch (Exception ignored) {
                    cancel(); notice("请配置模组数据目录中的 cloud.json：" + ("Google 客户端和 HTTPS 回调服务"));
                }
            }
        });
    }
    private static synchronized void launch(Attempt a) {
        if (pending != a) return;
        try {
            if (a.client.src == YT) {
                EditText field = new EditText(activity);
                field.setSingleLine(true); field.setSaveEnabled(false);
                field.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO);
                field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
                field.setHint("粘贴完整 HTTPS 回调网址");
                dialog = new AlertDialog.Builder(activity).setTitle("完成 YouTube 授权").setView(field)
                        .setPositiveButton("确认", (d, w) -> {
                            String link = field.getText().toString().trim(); field.setText("");
                            try { submit(a, a.validate(link)); }
                            catch (Exception ignored) { fail(a, "未授权或回调网址不匹配"); }
                        }).setNegativeButton("取消", (d, w) -> fail(a, "已取消授权"))
                        .setOnCancelListener(d -> fail(a, "已取消授权")).show();
                dialog.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
            }
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(a.authorize())).addCategory(Intent.CATEGORY_BROWSABLE));
        } catch (Exception ignored) { fail(a, "无法打开外部浏览器"); }
    }
    private static void listen(Attempt a) {
        try (ServerSocket server = new ServerSocket()) {
            server.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), PORT), 4);
            synchronized (CloudAuth.class) {
                if (pending != a) return;
                a.server = server;
            }
            MAIN.post(() -> launch(a));
            long end = SystemClock.elapsedRealtime() + 300000L;
            server.setSoTimeout(1000);
            while (SystemClock.elapsedRealtime() < end && !server.isClosed()) {
                try (Socket socket = server.accept()) {
                    socket.setSoTimeout(2000);
                    String code = null;
                    boolean denied = false;
                    try {
                        InputStream in = new java.io.BufferedInputStream(socket.getInputStream());
                        String line = line(in);
                        String[] request = line.split(" ");
                        if (request.length != 3 || !"GET".equals(request[0]) || !request[1].startsWith("/callback?")) throw new IOException();
                        boolean host = false;
                        for (int n = 0; n < 64; n++) {
                            String header = line(in);
                            if (header.isEmpty()) break;
                            if (header.equalsIgnoreCase("Host: 127.0.0.1:" + PORT)) host = true;
                        }
                        if (!host) throw new IOException();
                        code = a.validate("http://127.0.0.1:" + PORT + request[1]);
                    } catch (Rejected rejected) { denied = true; }
                    catch (Exception ignored) { /* Ignore unrelated local requests. */ }
                    try {
                        String status = code != null ? "200 OK" : "400 Bad Request";
                        socket.getOutputStream().write(("HTTP/1.1 " + status + "\r\nContent-Type: text/plain\r\nCache-Control: no-store\r\n"
                                + "Referrer-Policy: no-referrer\r\nConnection: close\r\n\r\nReturn to the game to check authorization.").getBytes(UTF_8));
                    } catch (IOException ignored) {}
                    if (denied) { fail(a, "已取消授权"); return; }
                    if (code != null) { submit(a, code); return; }
                } catch (SocketTimeoutException ignored) {}
            }
            fail(a, "授权超时，请重新登录");
        } catch (Exception ignored) { fail(a, "无法监听本机授权端口 43821"); }
    }
    private static String line(InputStream in) throws IOException {
        StringBuilder s = new StringBuilder();
        while (s.length() < 8192) {
            int ch = in.read();
            if (ch == -1) throw new IOException();
            if (ch == '\n') return s.toString();
            if (ch != '\r') s.append((char) ch);
        }
        throw new IOException();
    }
    private static void submit(Attempt a, String code) {
        new Thread(() -> {
            synchronized (CloudAuth.class) { if (pending != a) return; }
            try {
                Grant g = exchange(a.client, code, a.verifier, null);
                String serialized = serialize(g);
                MAIN.post(() -> {
                    synchronized (CloudAuth.class) {
                        if (pending != a) return;
                        save(g, serialized); cancel();
                    }
                    if (a.success != null) a.success.run();
                });
            } catch (Exception ignored) { fail(a, "授权失败，请检查客户端配置、权限及网络"); }
        }, "CloudOAuthExchange").start();
    }
}
