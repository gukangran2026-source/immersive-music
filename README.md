# Immersive Music 6.7.41

**English** · [简体中文](README.zh-CN.md)

Immersive Music is a native Android arm64 music player mod for LeviLauncher / Minecraft Bedrock. The UI is built with native Android Views (the "Night Flight Radio" layout; no HTML/WebView), and the C++ host, Java backend and UI sources are all included in this repository. The mod installer downloads nothing at runtime.

> 📺 Feature demo video: [watch on Bilibili](https://www.bilibili.com/video/BV1CtUJzvEBh/)
> Feedback: please use [GitHub Issues](https://github.com/immersive-music/immersive-music/issues/new/choose) (fall back to the QQ group only if GitHub is unavailable).

> **Verification status (read this first)**
> - The 6.7.39 → 6.7.41 fixes (cover loading, panel visibility gating, today list accumulation / auto-extension / highlighting) have been verified on a real device (Minecraft_1.26.71.1) by the maintainer.
> - **Gamepad input is NOT device-verified yet** (no gamepad available for testing).
> - **Midnight (0:00) full-refresh is NOT specifically verified yet** (code implemented, no overnight test performed).
> - Third-party APIs (Spotify, YouTube Music, Kugou) may change at any time; see "Known limitations" at the end.

---

## Audio sources

| Index | Source | Login | Notes |
|---|---|---|---|
| 0 | Kugou Concept | QR / web login | 4 personal-FM tabs (Liked / Explore / Niche / Radio) |
| 1 | Kugou Music | QR login | Daily / For-you / Hot chart tabs |
| 2 | NetEase Cloud Music | Web login | Daily / For-you / Hot chart tabs |
| 3 | Local music | None | `/Music`, `/Download` + SAF folders |
| 4 | QQ Music | Web login | Daily / For-you / Hot chart tabs |
| 5 | Spotify | In-app WebView (Google account) | Search / recs / favorites / playback (pathfinder GraphQL) |
| 6 | YouTube Music | In-app WebView (Google account) | Search / recs / favorites / playback (VISIONOS client, no PO token) |

- Account management: login / re-login / logout / profile refresh; Kugou Concept daily check-in (24h VIP); cookie expiry is shown only with explicit server evidence, otherwise "expiry unavailable".
- Account backup: plain-text JSON import/export (per-source preview, selection, overwrite; only validated logged-in fields are exported); diagnostic log zip export (known credential strings are replaced with ***, but response fragments may still be present — do not share publicly).
- Switching sources never interrupts playback or the current queue.

## Recommendation tabs and the "today list" (6.7.x focus)

- Fixed recommendation sub-tabs:
  - Kugou Concept: **Liked / Explore / Niche / Radio** (4 personal-FM stations)
  - Other online sources: **Daily / For You / Hot chart**
- A "**More**" button on the left of the tab bar lists that source's recommended playlists (with description subtitles). Picking one pins it as the first tab. Each source keeps at most one pinned playlist (new replaces old); **tapping any fixed tab immediately closes the pinned tab**; the pin is also cleared on a cross-day full refresh.
- **Today-list accumulation (stored per source + tab identity)**:
  - New songs fetched by any refresh during the same day (tab switch, source switch, re-entry, auto-extension at the bottom of the queue) are de-duplicated by locator, **appended after existing songs**, and written immediately to `todaylist_<source>_<key>.txt` (with cover URLs).
  - After restarting the game: you stay on the same source, main page and sub-tab you left; if the currently playing track is in the displayed today list, it is highlighted and scrolled into view automatically.
  - A failed refresh **never clears** the locally stored today list; the list skeleton is only shown when no local list exists.
  - Background recommendation requests never overwrite the screen while you are on Search / Favorites / My pages.
- **Auto-extension**: when a recommendation queue ends (sequential / list loop), the next batch is fetched (with a "For You" fallback), appended to the playback queue and continues playing; **these newly fetched tracks are also written into the today list**, so the queue and the visible list always match and the playing song can be located after a restart.
- **Cross-day full refresh**: after midnight the day cache and pin are cleared and a fresh list for the new day is fetched; recommendation-derived playback queues expire across days (non-recommendation sources such as search / manual playlists / local are not date-expired).

## Playback and queue

- Play modes: sequential / shuffle / repeat one / repeat all.
- Persistent playback queue (`queue.txt`, Q3 format, backward-compatible with Q1/Q2): stores source, current track and position; restored after restart and resumes at the previous position.
- Playlist sheet: shows the current queue with the playing row highlighted; named queues support create / rename / delete / adding tracks.
- Previous / next: "previous" restarts the current track after 3 seconds, otherwise goes to the previous track.
- Local music: asynchronous scan (`/Music`, `/Download`, custom SAF folders), storage permission prompt, ID3v2 tag reading (title / artist / lyrics), local folder management page.
- Pre-cache next tracks (0–10, default 2, 0 = off); continue playing outside the world / auto-play in world.
- Artwork: in-memory cache + local file cache (`covers/`, MD5-named); cover URL back-lookup when missing; toggleable (Settings → Playback → "Show album cover", off shows the initial letter).

## Lyrics

- 2D lyrics page: full / word-by-word lyrics, translation and romanization toggles; plain-text and untimed lyric handling; tolerant LRC parsing.
- 3D world lyrics: rendered in-world (per-pixel coverage geometry, glow / through-wall / follow / ground / pop & exit presets); fonts: bundled LXGW WenKai / system / imported; adaptive resolution; selectable 3D lyric schemes.
- Lyric priority: NetEase word-level (yrc, converted to enhanced format) → line LRC → lrclib → YouTube Music plain text (plain text has no word timing).
- Platform translation / romanization toggles; 2D lyric row heights adapt to visible sub-lines.

## UI, panels and floating lyrics

- Native Android View UI (LegacyLayout / ComponentFactory / Canvas drawing) with large / medium / small / capsule (Circle) / minimal panel forms and a track-change capsule notification.
- Draggable panels with saved positions, edge snapping, opacity, palette (Monet / manual / presets), theme color extraction, font size and font selection.
- Left-column main pages: **Search / Discover / Favorites / My**; the main page, source and recommendation sub-tab you were on are restored on next launch (never auto-switching because of the playing track).
- UI gating (6.7.40): with both "continue playing outside the world" and "hide panel on container/pause screen" enabled, **only the Esc pause screen keeps the panel visible**; containers and other screens hide it normally.
- Floating lyrics: draggable, 16–40sp font size, font choices, translation / romanization, position and opacity settings.
- Chinese / English bilingual UI (Settings → Interface → Language).
- Settings are grouped: Interface & panel / Playback / Discover / 3D lyrics / Floating lyrics / Lyrics / Opacity / Local folders / Account management, etc.

## Favorites

- Account-backed favorites with read-after-write confirmation (a network 2xx is not treated as business success; unconfirmed writes are reported, never faked):
  - Kugou Concept / Kugou: numeric `listid` playlists, paged fetching (up to 3000 tracks)
  - NetEase: write to own playlist (subscribed playlists filtered out)
  - QQ Music: official signed request; "Liked" playlist only
  - Spotify: `/v1/me/tracks` / pathfinder GraphQL
  - YouTube Music: `like/like`, `like/removelike` (object target)
- Favorite target selection: per-source target playlist with persistence; candidate playlists are fetched live and the active one is highlighted.
- Batch favorite-state refresh (30s TTL per source) + local optimistic state guard (120s) so late server snapshots cannot flip a heart back.

## Gamepad (NOT device-verified)

Uses Android standard `KeyEvent` / `MotionEvent`; vendor-agnostic (XInput / DualShock / DualSense / generic Bluetooth):

| Input | Action |
|---|---|
| D-pad / left stick | Move list selection |
| A / center | Confirm / open folder / play |
| B / Back | Back / close current layer |
| X / Y | Previous / next track |
| L1 / R1 | Switch source |
| L2 / R2 | Volume down / up |
| Start | Play / pause |
| Select | Open queue |
| Mode / R3 | Switch recommendation sub-tab |
| Right stick left/right | Seek -/+ 5 seconds |
| Right stick up/down | Volume |
| Left-stick thresholds | enter `0.58`, release `0.32`, repeat `120ms` |

Gamepad selection is UI state, not Android View focus; touch, keyboard, system Back and the search field keep normal behavior.

## Accounts and data

Data directory (since 6.7.41 this is derived from the mod folder passed in by the launcher):

`/storage/emulated/0/Android/media/org.levimc.launcher/minecraft/<version dir>/mods/<mod folder>/data/`

- Accounts/settings are stored locally (never uploaded).
- Today lists: `todaylist_<source>_<key>.txt` (key `t0..t3` or `pin<md5-prefix>`; L3 format with cover URLs; invalidated by date on read).
- Queue: `queue.txt` (Q3 format with source tab identity key `sPlayRecKey` and pin id).
- Logs: `data/` holds `fav.log`, `world_mesh.log`, `world_mesh2.log`; the mod folder holds `sp_login.log` (plus `ui_action.log`, which the current code writes to `/storage/emulated/0/Download/ui_action.log`); cover cache images under `covers/`.
- Diagnostic log export: open **Mine → Accounts → Export diagnostic log zip**; the system file picker saves `沉浸播放-日志.zip` (zips the existing `fav.log`, `world_mesh.log`, `world_mesh2.log`, `sp_login.log`, `ui_action.log`, reading at most 4,000,000 bytes per file, plus `README.txt`); known credential strings are replaced with `***`, but response fragments may still be present — do not share publicly.
- Account export: only validated logged-in fields are exported (plain-text credentials; keep it safe).

## Building

Requires JDK 17, Android SDK `android.jar`, R8/D8 (`d8.jar`), an Android NDK sysroot (only when rebuilding C++), and Python 3 (`gen_icon_paths.py`).

```sh
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk
export D8_JAR=/path/to/android-sdk/build-tools/36.0.0/lib/d8.jar
export ANDROID_JAR=/path/to/android-sdk/platforms/android-36/android.jar
export SYSROOT=/path/to/ndk/sysroot

sh tools/build_ui_dex.sh   # ui_shell/java -> assets/ui.dex + deps/ui-classes.jar
sh build.sh                # full: UI + Java backend + C++ libmusicmod.so -> dist/
sh package.sh              # -> dist/沉浸播放-<version>.levipack
```

- Keep the version in sync in three places: `package.sh` `VERSION=`, `mod/manifest.json` `"version"`, and `Backend.java` `SELFTEST <ver> start`.
- If an arm64 NDK sysroot is unavailable, rebuild only the Java UI/backend and reuse the existing `dist/libmusicmod.so` (when C++ is unchanged).
- Installer package: `dist/沉浸播放-<version>.levipack` (contains `manifest.json`, `icon.png`, `config/`, `fonts/`, `classes.dex`, `ui.dex`, `libmusicmod.so`).

## Layout

```text
src/host.cpp, JavaBridge.*             C++ host: dex loading, JNI callbacks, activity probing
src/WorldMesh.cpp/.hpp                 3D world lyrics rendering and version signatures
src/FontPick.cpp/.hpp                  3D font selection / fallback
src/java/com/immersive/rewrite/
  Backend.java                         backend: sources/recommendations/today list/playback/lyrics/favorites/accounts
  MusicHttp.java                       shared HTTP helpers
  AccountStore.java                    credential storage
  World.java                           3D native bridge
src/java/org/json/                     org.json compile stubs (provided by Android at runtime)
ui_shell/java/com/immersive/music/ui/  native UI sources (UiShell/LegacyLayout/ComponentFactory ...)
ui_shell/stubs/                        Material compile stubs
mod/manifest.json, mod/icon.png, mod/config/, mod/fonts/   mod metadata and bundled font
assets/ui.dex, deps/ui-classes.jar     generated UI dex / class jar (refreshed by build)
deps/                                  fmt, preloader headers, androidx-webkit.jar
tools/build_ui_dex.sh                  compile UI sources -> assets/ui.dex + deps/ui-classes.jar
tools/gen_icon_paths.py                generate IconPaths.java from icon sources
docs/PUBLIC-ARCHITECTURE.md            public architecture notes
build.sh, package.sh                   build and packaging scripts
```

## What changed in 6.7.x (vs 6.6.4)

- 6.7.0–6.7.10: horizontally scrollable recommendation tabs; "Recommended playlists" tab for all sources; raised track limits (Spotify 2000 / NetEase 1000 / QQ 1000 / Kugou 3000 / YouTube 2000); favorite-target fixes and self-test output; play-mode icon swap and restoring list-loop mode.
- 6.7.11–6.7.26: Kugou Concept 4 personal-FM stations; "More" button for all sources; pinned playlist (one per source, new replaces old, closes when a fixed tab is tapped); scroll-position memory for More expand/collapse.
- 6.7.27–6.7.36: Spotify home fix, Kugou favorite-playlist opening fix, More scroll position, 3D lyric blur fix, account JSON import/export + diagnostic zip export, `CoverArt` memory cache, local folder management page, gamepad support.
- 6.7.37–6.7.38: self-drawn marquee for the pinned tab; fixed pinned/liked cache collision (`recTabKey` identity key); fixed artwork not loading on all sources; added "Show album cover" toggle.
- **6.7.39**: cover loading fix (local cover cache first + Kugou/QQ cover URL back-lookup + atomic file write + today list upgraded to L3 with cover URLs); deployment script now copies `libmusicmod.so`.
- **6.7.40**: panel visibility gating fix — with both "continue outside world" and "hide on container/pause" enabled, only the Esc pause screen keeps the panel; container UI etc. hide normally.
- **6.7.41**: today-list accumulation rewrite (per-source/per-tab identity memory + dedup append + atomic write); auto-extension at the queue end writes into the today list; `queue.txt` upgraded to Q3 with tab identity key, all recommendation queues expire across days; fixed UI re-attach re-running init and overwriting the live queue; fixed background recommendation fetches overwriting Search/Favorites pages; restored 60-second cross-day full refresh; restored last main page/source/sub-tab on launch; auto-highlight & scroll to the playing track when it is in the today list; fixed "More" using Kugou playlists on other sources.

## Known limitations and unverified items

- **Gamepad input: NOT device-verified** (no gamepad hardware).
- **Midnight full refresh: NOT specifically verified** (implemented, no overnight test).
- Spotify: Web Player tokens can hit rate limits (HTTP 429); some features rely on pathfinder GraphQL and account region and may change.
- YouTube Music: uses VISIONOS client streaming; upstream changes may break playback; plain-text lyrics have no 3D lyric rendering.
- Kugou personal FM / Kugou favorites rely on undocumented APIs and may break when upstream changes.
- Local music only scans on-device folders; no cloud sync.
- Very large playlist paging (2000-track limits from 6.7.1/6.7.2) was only checked by self-test track counts, not full on-device regression.

## License

Released under the **GNU General Public License v3.0 (GPL-3.0)**; full text in `COPYING`. Third-party contents (OFL font, SPDX-marked files, `deps/` dependencies) follow their own licenses; see `LICENSE-STATUS.md`.
