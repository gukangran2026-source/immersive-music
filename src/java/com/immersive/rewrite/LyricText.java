package com.immersive.rewrite;

import java.util.ArrayList;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class LyricText {
    private static final Pattern TIME = Pattern.compile(
            "([\\[<])\\s*(\\d{1,5}):(\\d{1,2})(?:[.:,](\\d{1,6}))?\\s*[\\]>]");
    private static final Pattern META = Pattern.compile("(?i)\\[(?:ar|ti|al|by|au|offset|length|re|ve|id|language|tool|kana):[^\\]\\n]*\\]");
    private static final Pattern OFFSET = Pattern.compile("(?i)\\[offset:\\s*([+-]?\\d{1,8})\\s*\\]");
    private static final Pattern MILLIS = Pattern.compile("\\[(\\d{1,10}),\\d{1,10}\\]");
    private static final Pattern WORD = Pattern.compile("(?:<\\d+,\\d+,\\d+>|\\(\\d+,\\d+(?:,\\d+)?\\))");
    private static final Pattern ENHANCED = Pattern.compile("(?m)^\\[\\d+,\\d+\\]<\\d+,\\d+,\\d+>");

    static boolean enhanced(String text) { return text != null && ENHANCED.matcher(text).find(); }

    static String normalize(String raw) {
        if (raw == null) return "";
        return raw.replace("\ufeff", "").replace("\u200b", "").replace("\\r\\n", "\n")
                .replace("\\n", "\n").replace("\r\n", "\n").replace('\r', '\n').replace('\u0000', '\n')
                .replace('【', '[').replace('】', ']').replace('［', '[').replace('］', ']').replace('：', ':').trim();
    }

    static String plain(String raw) {
        String text = META.matcher(normalize(raw)).replaceAll("");
        text = MILLIS.matcher(text).replaceAll("");
        text = WORD.matcher(text).replaceAll("");
        return TIME.matcher(text).replaceAll("").replaceAll("(?m)^[ \\t]+|[ \\t]+$", "").replaceAll("\\n{2,}", "\n").trim();
    }

    static TreeMap<Long,String> timed(String raw) {
        TreeMap<Long,String> lines = new TreeMap<>();
        String normalized = normalize(raw);
        Matcher offset = OFFSET.matcher(normalized);
        long shift = offset.find() ? Long.parseLong(offset.group(1)) : 0;
        for (String input : normalized.split("\n")) {
            String line = META.matcher(input).replaceAll("").trim();
            Matcher millis = MILLIS.matcher(line);
            if (millis.lookingAt()) {
                String text = plain(line.substring(millis.end()));
                if (!text.isEmpty()) lines.put(Math.max(0, Long.parseLong(millis.group(1)) - shift), text);
                continue;
            }
            Matcher stamps = TIME.matcher(line);
            ArrayList<Long> times = new ArrayList<>();
            int end = 0;
            while (stamps.find()) {
                if (!times.isEmpty() && (!line.substring(end, stamps.start()).trim().isEmpty()
                        || "<".equals(stamps.group(1)))) break;
                String fraction = stamps.group(4);
                long time = Long.parseLong(stamps.group(2)) * 60000 + Long.parseLong(stamps.group(3)) * 1000;
                if (fraction != null) time += Long.parseLong((fraction + "000").substring(0, 3));
                times.add(Math.max(0, time - shift));
                end = stamps.end();
            }
            if (times.isEmpty()) continue;
            String text = plain(line.substring(end));
            if (!text.isEmpty()) for (Long time : times) lines.put(time, text);
        }
        return lines;
    }
}
