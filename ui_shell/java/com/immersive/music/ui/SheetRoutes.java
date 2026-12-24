// SPDX-License-Identifier: GPL-3.0-or-later
package com.immersive.music.ui;

import android.content.Context;
import android.widget.LinearLayout;
import nightdeck.navigation.Pages;
import nightdeck.navigation.Pages.Page;
import static nightdeck.navigation.Pages.Style.*;

/** Built-in flags preserve the existing bridge. New settings pages need no state flags. */
final class SheetRoutes {
    static final Pages<Scope> pages = new Pages<>();
    private static final java.util.Map<String, String> extensions = new java.util.LinkedHashMap<>();
    static boolean returning;
    static final class Scope {
        final Context ctx;
        final LinearLayout body;
        final UiState state;
        final PanelView panel;
        Scope(Context c, LinearLayout b, UiState s, PanelView p) {
            ctx = c; body = b; state = s; panel = p;
        }
    }
    static {
        pages.register(new Page<>("settings", "设置", "settings.close", "close", STANDARD, false,
                s -> SettingsPage.fillSettingsSheet(s.ctx, s.body, s.state)));
        pages.register(new Page<>("queue", "播放队列", "qlist.close", "close", EXPAND, false,
                s -> QueuePage.fillQueueSheet(s.ctx, s.body, s.state)));
        pages.register(new Page<>("queue-add", "添加至", "qlist.add.close", "close", EXPAND, false,
                s -> QueuePage.fillQueueAddSheet(s.ctx, s.body, s.state)));
        pages.register(new Page<>("lyrics", "歌词", "lyric", "close", STANDARD, false, LyricPage::render));
        pages.register(new Page<>("source", "选择音源", "source.open", "close", EXPAND, true,
                s -> SourcePages.fillSourceSheet(s.ctx, s.body, s.state)));
        child("accounts", "账号管理", "accountpage.close", s -> SourcePages.fillAccountsSheet(s.ctx, s.body, s.state));
        child("world", "3D 歌词设置", "worldpage.close", s -> LyricsPreferences.fillWorldSheet(s.ctx, s.body, s.state));
        child("float", "悬浮歌词", "floatpage.close", s -> LyricsPreferences.fillFloatSheet(s.ctx, s.body, s.state));
        child("audio", "音效与混音", "audiopage.close", s -> LyricsPreferences.fillAudioSheet(s.ctx, s.body, s.state));
        PageExtensions.install();
    }
    private static void child(String id, String title, String close, Pages.Renderer<Scope> render) {
        pages.register(new Page<>(id, title, close, "chevron-left", EXPAND, true, render));
    }
    static void settings(String id, String title, Pages.Renderer<Scope> render) {
        child(id, title, "page.back", render);
        extensions.put(id, title);
    }
    static void addExtensions(Context ctx, LinearLayout parent) {
        for (String id : extensions.keySet()) SettingsRows.addActionRow(parent, ctx, extensions.get(id), "page.open=" + id);
    }
    static boolean navigate(String action, UiState state) {
        if (!state.settingsPageOpen) return false;
        if (action.equals("page.back")) return returning = pages.back();
        if (!action.startsWith("page.open=")) return false;
        String id = action.substring(10);
        returning = false;
        return extensions.containsKey(id) && pages.open(id);
    }
    static void clear() { pages.clear(); returning = false; }
    static boolean inSettings(String id) { return "settings".equals(id) || pages.get(id).settingsChild; }
    static String current(UiState s) {
        if (s == null) return null;
        if (s.queuePageOpen) return "queue";
        if (s.queueAddOpen) return "queue-add";
        if (s.worldPageOpen) return "world";
        if (s.floatPageOpen) return "float";
        if (s.audioPageOpen) return "audio";
        if (s.accountsPageOpen) return "accounts";
        if (s.settingsPageOpen) return pages.current() == null ? "settings" : pages.current();
        if (s.sourcePickerOpen) return "source";
        return s.lyricPageOpen ? "lyrics" : null;
    }
}
