package com.immersive.rewrite;

import android.util.JsonReader;
import android.util.JsonToken;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

final class AccountBackup {
    private static final int LIMIT = 128 * 1024;

    static AccountData read(InputStream input) throws IOException {
        if (input == null) throw new IOException();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int count;
        while ((count = input.read(buffer)) != -1) {
            if (bytes.size() + count > LIMIT) throw new IOException();
            bytes.write(buffer, 0, count);
        }
        String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes.toByteArray())).toString();
        if (text.startsWith("\ufeff")) text = text.substring(1);
        Map<String,String> fields = new HashMap<>();
        try (JsonReader reader = new JsonReader(new StringReader(text))) {
            reader.setLenient(false);
            reader.beginObject();
            while (reader.hasNext()) {
                String field = reader.nextName();
                boolean allowed = AccountData.DEVICE.contains(field);
                for (int source : AccountData.ONLINE) allowed |= AccountData.keys(source).contains(field);
                if (!allowed || fields.containsKey(field)) throw new IOException();
                if (reader.peek() != JsonToken.STRING && !(field.endsWith("_expires_at") && reader.peek() == JsonToken.NUMBER)) throw new IOException();
                String value = reader.nextString().trim();
                if (value.isEmpty() || value.contains("\\n") || value.contains("\\r")) throw new IOException();
                for (int index = 0; index < value.length(); index++) {
                    if (Character.isISOControl(value.charAt(index))) throw new IOException();
                }
                if (field.endsWith("_expires_at")) {
                    long expires = AccountExpiry.epoch(value);
                    if (expires == 0) throw new IOException();
                    value = String.valueOf(expires);
                }
                fields.put(field, value);
            }
            reader.endObject();
            if (reader.peek() != JsonToken.END_DOCUMENT) throw new IOException();
        }
        return validate(fields);
    }

    static AccountData validate(Map<String,String> fields) throws IOException {
        AccountData data = new AccountData(fields);
        for (int source : AccountData.ONLINE) {
            for (String field : AccountData.keys(source)) {
                if (fields.containsKey(field) && !data.has(source)) throw new IOException();
            }
            if ((source == AccountData.CONCEPT || source == AccountData.KUGOU) && data.has(source)) {
                if (!data.user(source).matches("[1-9][0-9]{0,18}") || !data.token(source).matches("[A-Za-z0-9_.+/=-]{1,4096}")) throw new IOException();
                if (!data.get("kg_mid").matches("[0-9]{1,64}") || !data.get("kg_dev").matches("[a-zA-Z0-9_-]{1,128}")
                        || !data.get("kg_guid").matches("[a-zA-Z0-9_-]{1,128}")) throw new IOException();
            }
        }
        if (data.backup().isEmpty()) throw new IOException();
        return data;
    }
}
