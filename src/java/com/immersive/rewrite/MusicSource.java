package com.immersive.rewrite;

final class MusicSource {
    static String code(int src) {
        switch (src) {
            case 0: return "KC";
            case 1: return "KG";
            case 2: return "NE";
            case 4: return "QQ";
            default: return "LC";
        }
    }
    static String name(int src) {
        switch (src) {
            case 0: return "酷狗概念版";
            case 1: return "酷狗";
            case 2: return "网易云";
            case 4: return "QQ 音乐";
            default: return "本地";
        }
    }
}
