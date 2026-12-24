package com.immersive.rewrite;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Fragment;
import android.app.FragmentManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import com.immersive.music.ui.ModData;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import org.json.JSONObject;

public final class AccountDocuments extends Fragment {
    public interface Host {
        AccountData current();
        void restore(AccountData incoming, Set<Integer> selected);
    }

    private static final String TAG = "musicmod.documents";
    private static final int PICK = 4102;
    private static final int IMPORT = 1, EXPORT = 2, LOGS = 3;
    private static final Handler main = new Handler(Looper.getMainLooper());
    private Host host;

    static void open(Activity activity, Host host, String action) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        int mode = "account.import".equals(action) ? IMPORT : "account.export".equals(action) ? EXPORT : LOGS;
        if (mode == EXPORT) {
            if (host.current().backup().isEmpty()) { notifyUser(activity, "暂无已登录账号"); return; }
            new AlertDialog.Builder(activity).setTitle("导出明文账号文件？")
                    .setMessage("文件含登录凭据，请勿随诊断日志发送。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("选取保存位置", (dialog, choice) -> pick(activity, host, mode)).show();
        } else pick(activity, host, mode);
    }

    private static void pick(Activity activity, Host host, int mode) {
        FragmentManager manager = activity.getFragmentManager();
        if (manager.findFragmentByTag(TAG) != null) return;
        AccountDocuments picker = new AccountDocuments();
        picker.host = host;
        Bundle args = new Bundle();
        args.putInt("mode", mode);
        picker.setArguments(args);
        manager.beginTransaction().add(picker, TAG).commitAllowingStateLoss();
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null || host == null) { dismiss(); return; }
        int mode = getArguments().getInt("mode");
        Intent intent = new Intent(mode == IMPORT ? Intent.ACTION_OPEN_DOCUMENT : Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        if (mode == IMPORT) {
            intent.setType("*/*");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } else {
            intent.setType(mode == EXPORT ? "application/json" : "application/zip");
            intent.putExtra(Intent.EXTRA_TITLE, mode == EXPORT ? "沉浸播放-账号.json" : "沉浸播放-日志.zip");
        }
        try { startActivityForResult(intent, PICK); }
        catch (RuntimeException error) { notifyUser(getActivity(), "无法打开文件选择器"); dismiss(); }
    }

    private void dismiss() {
        if (getFragmentManager() != null) getFragmentManager().beginTransaction().remove(this).commitAllowingStateLoss();
    }

    @Override public void onActivityResult(int request, int result, Intent intent) {
        super.onActivityResult(request, result, intent);
        Activity activity = getActivity();
        int mode = getArguments().getInt("mode");
        dismiss();
        if (activity == null || host == null || request != PICK || result != Activity.RESULT_OK || intent == null) return;
        Uri uri = intent.getData();
        if (uri == null || !"content".equals(uri.getScheme())) { notifyUser(activity, "文件不可用"); return; }
        Context context = activity.getApplicationContext();
        if (mode == LOGS) {
            ModData.exportLogs(context, uri, ok -> notifyUser(context, ok ? "日志已导出" : "日志导出失败或暂无日志"));
            return;
        }
        AccountData snapshot = host.current();
        new Thread(() -> {
            try {
                if (mode == IMPORT) {
                    AccountData incoming;
                    try (InputStream stream = context.getContentResolver().openInputStream(uri)) {
                        incoming = AccountBackup.read(stream);
                    }
                    main.post(() -> preview(activity, snapshot, incoming));
                } else {
                    try (OutputStream output = context.getContentResolver().openOutputStream(uri, "wt")) {
                        output.write(new JSONObject(snapshot.backup()).toString(2).getBytes(StandardCharsets.UTF_8));
                    }
                    notifyUser(context, "账号文件已导出");
                }
            } catch (Exception error) {
                ModData.log("accounts", "document mode=" + mode + " error=" + error.getClass().getSimpleName());
                notifyUser(context, mode == IMPORT ? "导入失败，请选择沉浸播放导出的完整账号 JSON（最多 128 KiB）" : "账号文件导出失败");
            }
        }, "music-account-file").start();
    }

    private void preview(Activity activity, AccountData snapshot, AccountData incoming) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        ArrayList<Integer> sources = new ArrayList<>();
        for (int source : AccountData.ONLINE) if (incoming.has(source)) sources.add(source);
        boolean[] checked = new boolean[sources.size()];
        String[] labels = new String[sources.size()];
        for (int index = 0; index < sources.size(); index++) {
            int source = sources.get(index);
            boolean expired = incoming.expired(source, System.currentTimeMillis());
            checked[index] = !expired;
            labels[index] = MusicSource.name(source) + (snapshot.has(source) ? " · 覆盖原账号" : " · 新增") + (expired ? " · 已到期" : "");
        }
        new AlertDialog.Builder(activity).setTitle("选择要导入的音源")
                .setMultiChoiceItems(labels, checked, (dialog, index, enabled) -> checked[index] = enabled)
                .setNegativeButton("取消", null).setPositiveButton("确认导入", (dialog, choice) -> {
                    if (host.current() != snapshot) { notifyUser(activity, "账号已有变化，请重新选择文件"); return; }
                    Set<Integer> selected = new HashSet<>();
                    for (int index = 0; index < sources.size(); index++) if (checked[index]) selected.add(sources.get(index));
                    host.restore(incoming, selected);
                }).show();
    }

    private static void notifyUser(Context context, String text) {
        main.post(() -> Toast.makeText(context, text, Toast.LENGTH_SHORT).show());
    }
}
