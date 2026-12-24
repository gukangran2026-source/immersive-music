// SPDX-License-Identifier: GPL-3.0-or-later
package com.immersive.music.ui;

/** Stable backend indices: append only; stored queues use these IDs. */
final class SourceCatalog {
    static final int YT = 5;
    static final String[] NAMES = {"酷狗概念版", "酷狗", "网易云", "本地", "QQ 音乐", "YouTube Music"};
    static final String[] CODES = {"KC", "KG", "NE", "LC", "QQ", "YT"};
    static final int[] ACCOUNTS = {0, 1, 2, 4, YT};
    static final int COUNT = NAMES.length;

    static String code(int index) {
        return CODES[index >= 0 && index < COUNT ? index : 0];
    }

    static int index(String code) {
        for (int i = 0; i < COUNT; i++) if (CODES[i].equals(code)) return i;
        return -1;
    }

    private SourceCatalog() {}
}
