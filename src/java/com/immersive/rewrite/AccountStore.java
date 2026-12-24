package com.immersive.rewrite;

import com.immersive.music.ui.ModData;
import java.math.BigInteger;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

final class AccountStore {
    private final ModData storage;
    boolean deviceReset;

    AccountStore(ModData storage) { this.storage = storage; }

    AccountData load() {
        Map<String,String> fields = new HashMap<>();
        for (int source : AccountData.ONLINE) {
            for (String field : AccountData.keys(source)) fields.put(field, storage.getString(field, ""));
        }
        for (String field : AccountData.DEVICE) fields.put(field, storage.getString(field, ""));
        if (fields.get("kg_mid").isEmpty() || fields.get("kg_dev").isEmpty()) {
            String guid = UUID.randomUUID().toString();
            fields.put("kg_guid", guid);
            fields.put("kg_mid", new BigInteger(MusicHttp.md5Hex(guid), 16).toString());
            fields.put("kg_dev", MusicHttp.md5Hex(guid + System.nanoTime()).substring(0, 24));
            for (int source : new int[]{AccountData.CONCEPT, AccountData.KUGOU}) {
                String token = AccountData.keys(source).get(0);
                deviceReset |= !fields.get(token).isEmpty();
                for (String field : AccountData.keys(source)) fields.remove(field);
            }
        }
        AccountData data = new AccountData(fields);
        edit(data).apply();
        return data;
    }

    ModData.Editor edit(AccountData data) {
        ModData.Editor editor = storage.edit();
        for (int source : AccountData.ONLINE) {
            for (String field : AccountData.keys(source)) {
                String value = data.get(field);
                if (value.isEmpty()) editor.remove(field); else editor.putString(field, value);
            }
        }
        for (String field : AccountData.DEVICE) editor.putString(field, data.get(field));
        return editor;
    }
}
