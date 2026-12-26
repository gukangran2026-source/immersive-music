# Immersive Music 6.7.48

**English** · [简体中文](README.zh-CN.md)

Immersive Music is a native Android arm64 music player mod for LeviLauncher / Minecraft Bedrock. The UI is built with native Android Views (the "Night Flight Radio" layout; no HTML/WebView), and the C++ host, Java backend and UI sources are all included in this repository. The mod installer downloads nothing at runtime.

> 💬 **Official QQ Group: 534396761** — Come join us to chat about music, share feedback, and get the latest updates!
>
> 📺 Feature demo video: [watch on Bilibili](https://www.bilibili.com/video/BV1CtUJzvEBh/) ｜ 💬 QQ Group: **534396761**
>
> Feedback / bug reports: feel free to join **QQ Group 534396761** or open a [GitHub Issue](https://github.com/immersive-music/immersive-music/issues/new/choose).

> **Verification status (read this first)**
> - The 6.7.39 → 6.7.41 fixes (cover loading, panel visibility gating, today list accumulation / auto-extension / highlighting), plus the 6.7.48 **Spotify track matching + original-artist audio playback + lyric alignment**, have been verified on a real device (Minecraft_1.26.71.1) by the maintainer.
> - **【Partially device-verified】Per-source "Favorite target" playlists & heart state**: writing + read-back confirmation to a custom Kugou playlist (`listid=3`) and a custom Spotify playlist (`1xgROZ9HhGfnwjEt91omlo`) is confirmed in logs, as is YouTube's default liked playlist (`VLLM`). End-to-end custom-target writes for QQ Music, NetEase, other Kugou lists and custom YouTube Music playlists are implemented but have **not** yet received explicit on-device confirmation from the maintainer.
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
- Lyric priority (Kugou / QQ / NetEase native sources unchanged): NetEase word-by-word (yrc -> enhanced LRC) -> line LRC -> lrclib. **For Spotify (src 5) and YouTube Music (src 6) in 6.7.48**: `lrclibSearchLyric` (LRCLIB `/api/search`; synced lyrics preferred but `plainLyrics` may also be returned) -> `neLyricMatched` (NetEase) -> plain-text `ytLyric` fallback (Spotify uses the **same matched `m.vid`**; plain text has no MT translation). Reference duration is passed only for src 5 (`refDur=0` for src 6, so duration filtering is off for YT lyrics). Plain text is displayed as a static block only (no highlight/auto-scroll in the main lyric page, no 3D lyrics); fake evenly-spaced timestamps are no longer generated.
- Platform translation / romanization toggles; 2D lyric row heights adapt to visible sub-lines.

## UI, panels and floating lyrics

- Native Android View UI (LegacyLayout / ComponentFactory / Canvas drawing) with large / medium / small / capsule (Circle) / minimal panel forms and a track-change capsule notification.
- Draggable panels with saved positions, edge snapping, opacity, palette (Monet / manual / presets), theme color extraction, font size and font selection.
- Left-column main pages: **Search / Discover / Favorites / My**; the main page, source and recommendation sub-tab you were on are restored on next launch (never auto-switching because of the playing track).
- UI gating (6.7.40): with both "continue playing outside the world" and "hide panel on container/pause screen" enabled, **only the Esc pause screen keeps the panel visible**; containers and other screens hide it normally.
- Floating lyrics: draggable, 16–40sp font size, font choices, translation / romanization, position and opacity settings.
- Chinese / English bilingual UI (Settings → Interface → Language).
- Settings are grouped: Interface & panel / Playback / Discover / 3D lyrics / Floating lyrics / Lyrics / Opacity / Local folders / Account management, etc.

## Favorites and "Favorite target" (updated in 6.7.48)

- Account-backed writes with read-after-write confirmation (HTTP 2xx != business success; optimistic UI is rolled back if confirmation fails — success is never faked):
  - Kugou Concept / Kugou Music: numeric `listid` playlist writes & paged track queries (`kgNumericListId` resolves `collection_...` gids to numeric `listid`).
  - NetEase Cloud Music: default "Liked" or a chosen self-created playlist both use `playlist/manipulate/tracks` (`op=add/del` with `__csrf`), and read-back checks the same `pid`.
  - QQ Music: default "Liked" (`dirId=201, tid=0`) uses `IsSongFanByMid`; custom self-created playlists use `music.musicasset.PlaylistDetailWrite` (`AddSonglist`/`DelSonglist` with `dirId`+`tid`+`bFmtUtf8:true`, falling back to the legacy signed channel), and read-back checks the target playlist's track set.
  - Spotify: default target (`collection`) uses pathfinder `addToLibrary`/`removeFromLibrary`; custom playlists use `addToPlaylist`/`removeFromPlaylist`.
  - YouTube Music: default liked (`VLLM`) uses `like/like` and `like/removelike`; chosen editable playlists use `browse/edit_playlist` (`ACTION_ADD_VIDEO` / lookup `setVideoId` then `ACTION_REMOVE_VIDEO`). Only playlists whose cards carry `playlistEditorEndpoint` are listed.
- Candidate rules: fetched live every time the sheet opens, listing only **self-created playlists with write permission** (subscribed/other people's lists filtered out; duplicates against the default target removed). **Index 0 is the single default "Liked" entry** (QQ `201`, Spotify `collection`, YT `VLLM`, NetEase/Kugou real default ids) and its label uses the real server-side playlist name (e.g. YouTube's "赞过的音乐").
- Switching the favorite target takes effect locally **immediately and is persisted** (prefs key `ui_favtarget_<src>`). **It always succeeds locally and never auto-reverts**: if a later track write fails, the optimistic heart is withdrawn and an error is shown, while the selected target is kept.
- Heart Rule A: row hearts, single-track queries, batch `refreshFavSet`, writes and read-backs all target **the exact same playlist**. Switching target immediately clears stale heart caches and the 120s local-guard marks for that source and re-checks the currently playing track against the new target.
- The "Favorites" page (`tab==3`) lists only the user's real playlists; recommended playlists are no longer mixed into it.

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

## Release comparison: v6.7.41 -> v6.7.48 (for the dev team)

> Scope: this section compares **only the last official GitHub release `v6.7.41`** with the final state of official release `6.7.48`. Intermediate local test iterations (6.7.42-6.7.47) are NOT treated as separate releases. Note that an experimental "1 MB chunked download" tried during testing was **fully rolled back** in 6.7.48 because googlevideo rejects offsets > 1 MB without a PO token (HTTP 403); `ytHttpBytes` / `ytHttpBytesOnce` are back to their exact 6.7.41 logic.

### Files changed
- **Core logic changes are confined to 5 Java files**:
  - `src/java/com/immersive/rewrite/Backend.java` (~ +1750 / -370 lines)
  - `ui_shell/java/com/immersive/music/ui/UiShell.java`, `UiState.java`, `LegacyLayout.java`, `ComponentFactory.java`
- **Version bumps only**: `mod/manifest.json` (`"version": "6.7.48"`), `package.sh` (`VERSION=6.7.48`), and `Backend.java` `selfTest()` log string (`"SELFTEST 6.7.48 start"`). Keep all three in sync.
- **Refreshed build artifacts**: `assets/ui.dex`, `deps/ui-classes.jar` (`dist/classes.dex` is a build output ignored by `.gitignore`).
- **Unchanged**: all C++ sources (`src/*.cpp`, `src/*.hpp`), `build.sh`, `mod/config/config.json`, account login/cookie flows, `ytStream()` streaming lookup (VISIONOS client first, no PO token needed), the method bodies of `ytHttpBytes()`/`ytHttpBytesOnce()` (single full-stream download), `World.java`, `MusicHttp.java`, `AccountStore.java`.
- Contributor commits on `master` (English `README.md` as default + Chinese `README.zh-CN.md`, and `.github/ISSUE_TEMPLATE/`) are preserved.

### 1. Added

**Spotify -> YouTube strict track matching (`Backend.java`)**
- New `SpYtMatch` class (`vid`, `title`, `artist`, `durMs`, `refDurMs`, `qTitle`, `qArtist`, `score`), result cache `sSpMatchCache` (`spId -> SpYtMatch`), and in-flight dedup map `sSpMatchInFlight` (`FutureTask`, 45s `get` timeout).
- New `spPickYtMatch(spId, title, artist)` / `spPickYtMatchInner(...)` replacing blind `ytSearch(q).p.get(0)`:
  - Reference duration via `spTrackDurationMs` (Spotify pathfinder `getTrack` -> `totalMilliseconds` via `fastHttp`, cached in `sSpDurCache`), with NetEase duration as fallback.
  - Cross-language native-artist lookup: `neSearchMeta` / `nePickNativeArtistAndDur` / `neMetaPickRef` search NetEase by title (with `toSimp` Traditional->Simplified conversion) and pick the candidate closest to the reference duration to obtain native artist name `nativeA` (e.g. `张学友` for `Jacky Cheung`).
  - Candidate pool: `ytSearchSongsOnly(q)` (YouTube Music search with songs-only `params="EgWKAQIIAWoKEAkQBRAKEAMQBA=="` via `ytCallFast`) for both `q1 = title + artist` and `q2 = simplified title + native artist`, falling back to `ytSearchSongsFallback` (filtered plain `ytSearch`) if the filtered search returns nothing.
  - Scoring `scoreYtForSp`: requires `titleMatchStrict` (`normTitle`, `stripParen`, `toSimp` using a cached `android.icu.text.Transliterator`). Base 80 (+30 exact normalized main title). Artist match (`artistMatch` on original or native name): +60 plus duration bonus (+100 if diff <= 8s, +40 if <= 15s, -200 if > 35s). Cross-script artist mismatch but duration diff <= 8s still gets +65 (<= 15s: +20); otherwise -150. Subtracts `verPenalty` (`SP_BAD_VER`: `slowed`, `sped up`, `nightcore`, `reverb`, `cover`, `remix`, `翻唱`, `live`, `伴奏`, etc. — -80 per tag present in candidate but not in the original title).
  - Hard gates: total score `< 160` or failed strict title match -> reject; duration diff `> 20000ms` when reference duration is known -> reject. Logged to `fav.log` as `spMatch REJECT ...` / `spMatch OK ...`.
- New network helpers `fastHttp(...)` (connect 5s / read 8s, max 2 attempts) and `ytCallFast(path, body)` so matching never stalls on the slow 15s/25s x4 `http()` helper.

**Per-source custom favorite targets (`Backend.java` + UI)**
- Target helpers: `isDefaultFavTarget(src, tg)` (treats legacy empty string as default), `defaultFavLabel(src)` / `sDefaultFavLabel`, `favTargetLabel`, `invalidateFavTargetCaches`, `isFavOnTarget` (used by `queryFavAsync`), `sFavPickSeq` (drops stale sheet loads).
- Source-specific helpers:
  - Kugou: `kgDefaultListId` (60s cache), `kgTargetListId`, `kgNumericListId` (`sKgListidByGid`), `kgFavTargetPlaylists` (`/v7/get_all_list` filtered to `type=0` self-created, non-album lists), `kgWriteOk`.
  - NetEase: `neDefaultListId`, `neTargetListId`, `nePlaylistIdSet(pid)` (paged `trackIds`/`tracks`, 15s cache `sNePlIdsCache`).
  - QQ: `qqPostMusicu`, `qqFavTargetPlaylists` (merges `GetPlaylistByUin` / `created_diss` / `order_asset` deduped by `tid`), `qqResolveDirId`, `qqTargetDirTid` (target format `dirId:tid`), `qqSongIdAndType` (maps song type to write `songType`), `qqTargetMids`, `qqPlaylistContainsMid`, `qqSetFavAgLegacy` (legacy signed write kept).
  - YouTube Music: `ytOwnPlaylists`, `ytCardEditable`, `ytBrowseIdOf`, `ytPlaylistRenderers` (paged), `ytPlaylistVideoIds`, `ytFindSetVideoId`.
- UI additions: `UiState.favPickError`, `UiShell.setFavPickError(String)`, error message + "tap to reload" button (`"favpos.retry"`) in the favorite-target sheet.

**Version-aware lyrics & plain-text mode**
- `lrclibSearchLyric(title, artist, refDurMs)`: queries LRCLIB `/api/search` (`track_name`+`artist_name`, fallback `q`), filters by strict title, artist, <=15s duration diff and `verPenalty` (min score 120), prefers `syncedLyrics` with `mtLrc` machine translation.
- `neLyricMatched(title, artist, refDurMs)`: filters NetEase candidates by title/artist/<=15s diff/version tags (min score 110; rejects artist mismatch when no reference duration exists), converts `yrc` via `yrcToEnhanced` or falls back to `lrc` + `mtLrc` translation.
- `sLyrPlain` flag in `Backend` and `UiShell.setLyricPlain(...)` integration.

### 2. Changed

1. **Spotify playback path** (`playSourceTrack` `src==5` and `precacheNextAsync` non-YT branch): now downloads via `spMatchedStreamLocal(id, tt, aa)` using `ytStream(m.vid)` and `ytDownloadStream(url, "spv2_" + spId + "_" + m.vid)` into a local `.m4a` played with `playRemote(localPath)`. Retries 3 times (700ms interval); if all fail, shows `toast("取地址失败: ...")`. Precache uses the same match and cache key.
2. **`lyricFor` for src 5 and src 6**: order changed from NetEase title-only top-1 -> LRCLIB `api/get` -> `ytLyric` to `lrclibSearchLyric` (duration-aware) -> `neLyricMatched` -> plain-text `ytLyric` fallback (for Spotify using `spPickYtMatch(...).vid`, i.e. the exact same YouTube video as the audio).
3. **Plain-text lyric display**:
   - `applyLrc` no longer spreads plain lines evenly across `sDur` (or 3.5s/line). `times` are all 0 and strings sent to UI have no `"0|"` prefix.
   - `UiState.activeLyricAt` returns `-1` and sets `activeLyric = -1` when `lyricPlain` is true: the 2D lyric view does not highlight any row and stays pinned to the top (user can still scroll manually); floating/mini lyrics stay on the first lines.
   - `update3dLyric()` checks `sLyrPlain` and clears world text (`World.setWorldText("", 0, 0)`), so plain text never renders as 3D lyrics. `clearLyrics()` resets `sLyrPlain=false`.
4. **Default-liked playlist name sync**: `ytPlaylists()` no longer hardcodes `"喜欢的音乐"` at index 0. It reads the real `VLLM` card name from `ytCollectPlaylistCards` (e.g. "赞过的音乐"), puts it at index 0 and stores it in `sDefaultFavLabel[6]` (fallback `"喜欢的音乐"` if absent). `ytOwnPlaylists()` also updates `sDefaultFavLabel[6]`. The target sheet, the "收藏位置：" label and the Favorites page now show the same name.
5. **QQ favorite APIs**: `qqIsFav` queries `qqPlaylistContainsMid` for non-default targets and `IsSongFanByMid` for default; old default-only `qqSetFav` moved to `qqSetFavAgLegacy`, while the new `qqSetFav` handles `dirId:tid` targets and prefers `musicu.fcg` JSON requests. `kgIsFav` / `kgFavTracks` / `neIsFav` now resolve through `kgTargetListId` / `neTargetListId` with `sKgTrackCache` caching.
6. **Marquee & long text (UI)**:
   - Removed the backend truncation `if (n0.length() > 12) n0 = n0.substring(0, 12) + "…";`.
   - `ComponentFactory.java`: two-line `CanvasList` subtitle now uses `drawRowTitle` instead of `drawFittedText` (marquee at 30dp/s sharing `marqueeStartMs` with the title).
   - `LegacyLayout.java`: the "收藏位置：…" row and target-sheet playlist names now use `marqueeLabelRaw` without `TruncateAt.END`.
7. **Favorite-target sheet dispatch (`UiShell.java`)**: `"favpos.pick"` / `"favpos.retry"` no longer call `NativeSink.safeAction("favpos.pick")` manually and return `null`; they return `"favpos.pick"` so the outer dispatcher sends exactly one action.

### 3. Removed

- **Removed automatic fallback to default "Liked" on write failure**: the branch in `toggleFavAsync` that reset `sFavTarget[src]` to `""` and retried when `!ok` (and its `favFallbackSrc` tracking) is gone. Failures now report `收藏失败，收藏位置保留在「…」` and keep the user's chosen target.
- **Removed recommended playlists from the Favorites page**: `loadPlaylistsAsync` no longer merges `spRecPlaylists()` / `ytRecPlaylists()` with a `"推荐 · "` prefix. Those two functions are still used by the Discover "More" sheet.
- **Removed QQ restriction in `favPosPickAsync`**: the early return `if (src == 4) { toast("QQ 暂只支持收藏到「我喜欢」"); return; }` is deleted; QQ can now pick custom playlists like other sources.
- **Removed fake timestamps & 3D rendering for plain-text lyrics** (see Changed #3).
- **Removed use of the old audio cache key `"sp_" + id`** for Spotify. Old `.m4a` files on disk are **not deleted**, but are no longer read or written (new key `spv2_<spId>_<vid>` prevents old wrong downloads from being reused).
- `README.en.md` was replaced by the new bilingual README layout (`README.md` in English, `README.zh-CN.md` in Chinese) in a prior contributor commit.

### 4. Fixed

1. **Spotify audio / metadata / lyrics being three different songs**: audio used to play unfiltered YouTube search result #0 (often a remix/cover/other song) cached forever under `sp_<spId>`, while lyrics independently fetched NetEase result #0. Fixed by strict track matching, `(spId, vid)`-scoped cache keys, duration/artist-filtered lyrics, and sharing the matched `vid` for plain-text fallback. Verified working on device by the maintainer in 6.7.48.
2. **Cross-language artist false rejections**: English artist names from Spotify (`Jacky Cheung`, `Faye Wong`, `Beyond`) vs Chinese artist names on YouTube caused mismatches; fixed via NetEase native-artist lookup and cross-script duration-based scoring.
3. **Favorite-target sheet stuck on "正在加载歌单…" and mismatched hearts**:
   - Duplicate `favpos.pick` dispatches and missing terminal error state (not logged in / local source / fetch failure) now resolved via `setFavPickError` + retry button.
   - Kugou `collection_...` gid passed raw into numeric `listid` write APIs (now converted via `kgNumericListId`).
   - QQ `qqResolveDirId` unwrapping `optJSONObject("data")` on a value that was already `data` (making `dirId` always 0 and dropping all candidates). Extra unwrap removed; unresolved `dirId` candidates kept as `0:tid` for runtime resolution.
   - Single-track checks, batch heart sets and write read-backs querying different playlists (now unified under Heart Rule A).
4. **Truncated playlist names and marquee resetting to start**: backend 12-char truncation removed, subtitles and target labels marquee, and `MarqueeTextView.setText` only resets `startMs` when text actually changes.
5. **Plain-text lyrics jumping on fake timestamps and appearing in 3D**: now shown as a static block only and excluded from 3D world lyrics.

### 4b. Additional implementation notes & edge cases for developers

- `ytSearchSongsFallback(q)` (fallback pool when songs-only search is empty) simply calls plain `ytSearch(q)` and checks non-empty `vid/title`: it does **not** filter `ytIsNoiseLabel` and returns candidates with `durMs=0`. These rely on `titleMatchStrict` + `verPenalty` + scoring to be rejected (when `durKnown=false` and artist mismatches, they get -150).
- `ytHttpBytes`/`ytHttpBytesOnce` method bodies match 6.7.41 (only the Javadoc above them was consolidated and the `ytHttpBytes` declaration lost its 4-space indent — semantically identical). The original 1MB / `TOO_BIG` logic when `sLastYtPotUsed=false` remains.
- In `playSourceTrack` (`src==5`), `if (seq != sPlaySeq) return;` now runs after the 3-attempt loop (an in-progress song finishes its retries before checking `seq`). The `sFgSpDownloading` field is still declared but unused (dead field left from rollback).
- `neLyricByTitle` and `lrclibLyric` (`/api/get`) still exist in `Backend.java` but are no longer called by `lyricFor`. If `lrclibSearchLyric` finds a `plainLyrics` entry scoring >=120, it returns immediately as plain text instead of checking NetEase synced lyrics.
- `neLyricMatched` issues a single search query (`simpT + artist` when conversion changed the title, else `t + artist`). `sSpMatchCache` is in-memory only (key `spId`), so tracks are re-matched after a game restart; downloaded `.m4a` files under `spv2_<spId>_<vid>` persist on disk and are reused (foreground downloads are not evicted by `precacheTouch`).
- In plain-text mode, the main lyric page shows the full text list without highlight, whereas the panel's 3-line lyric widget and floating lyrics fall back to index 0 and stay on the first line.

### 5. Verification status & known limits for this release

- **Verified on device** (maintainer, `Minecraft_1.26.71.1`): Spotify playback in 6.7.48 produces sound reliably (no more download-chain HTTP 403), with matching audio, title/artwork and lyrics. Log-confirmed: writes + read-back to custom Kugou playlist (`listid=3`) and custom Spotify playlist (`1xgROZ9HhGfnwjEt91omlo`), and `VLLM` name/default-like confirmation.
- **Not yet explicitly verified by maintainer on device**:
  - End-to-end custom favorite-target write & read-back for QQ (`dirId:tid`), NetEase custom playlists, other Kugou custom playlists, and YouTube Music self-created playlists (candidate listing and code paths implemented).
  - Very obscure tracks with no reference duration on either Spotify or NetEase, or identical-duration covers, may still be rejected by the strict matcher (`YouTube 未找到与原版匹配的音源`); check `fav.log` lines `spMatch REJECT ...`.
  - `toSimp` uses `android.icu.text.Transliterator` (built-in since Android 10 / API 29; exceptions on older Android versions are caught and return the original string).
  - Gamepad input and midnight 0:00 auto full-refresh: still unverified as in 6.7.41.

- **6.7.48**: custom per-source favorite targets, Heart Rule A alignment, QQ custom favorite-target support & sheet loading fix, strict Spotify->YouTube original-track matching with isolated cache keys, version-aware lyric search and plain-text block mode, marquee & long playlist-name fixes (full details in "Release comparison: v6.7.41 -> v6.7.48" above).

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
