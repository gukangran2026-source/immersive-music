# Immersive Music 6.6.4

Immersive Music is a native Android arm64 music player mod for LeviLauncher and Minecraft Bedrock. Version 6.6.4 is the first public release; all earlier builds were internal development builds.

## Features

- QQ Music, NetEase Cloud Music, Kugou Concept, Kugou, and local music.
- Account-backed online favorites with read-back confirmation after writes.
- Local folder add, refresh, back navigation, rename, pin, remove, and asynchronous scanning.
- Common audio metadata and embedded lyrics for MP3, FLAC, M4A, OGG, and Opus.
- 2D lyrics, 3D lyrics, playback queues, theme extraction, font import, and floating lyrics.
- Plain-text JSON account import/export, diagnostic log export, and evidence-based expiry reminders.
- In-memory artwork caching with a bounded cache; artwork files are not written to the data directory.

## Gamepad Controls

The mod uses Android's standard `KeyEvent` and `MotionEvent` input layers instead of vendor names, so the same layout is used for XInput, DualShock/DualSense, and generic Bluetooth controllers.

| Input | Action |
|---|---|
| D-pad / left stick | Move the current list selection |
| A / center | Confirm, open a folder, or play a track |
| B / Back | Go back or close the current layer |
| X / Y | Previous / next track |
| L1 / R1 | Switch music source |
| L2 / R2 | Decrease / increase volume |
| Start | Play / pause |
| Select | Open the playback queue |
| Mode / R3 | Change the current discovery sub-tab |
| Right stick left/right | Seek backward / forward by 5 seconds |
| Right stick up/down | Adjust volume |
| Left-stick threshold | Enter at `0.58`, release at `0.32`, repeat every `120ms` |

Gamepad selection is UI state, not Android View focus. Keyboard, touch, system Back, and the search field keep their normal behavior. When the UI is hidden, controller events are passed back to the game instead of being consumed by the overlay.

## Accounts and Data

All mod data is stored under:

`/storage/emulated/0/Android/media/org.levimc.launcher/沉浸播放/data/`

- Account and settings files use plain UTF-8 JSON.
- `My → Account management → Import account file` previews valid sources and lets the user select which accounts to replace.
- Invalid JSON, duplicate fields, control characters, incomplete accounts, device conflicts, cancellation, or write failures leave existing accounts unchanged.
- `My → Account management → Export account file` exports only validated logged-in account fields.
- `My → Account management → Export diagnostic logs` does not include cookies, tokens, or response bodies.
- Expiry dates are shown only when supported by an explicit server/WebView cookie attribute or a provider response. The UI says “expiry unavailable” instead of guessing a duration.

## Building

Required tools include a JDK, Android SDK `android.jar`, R8/D8, an Android NDK sysroot, Clang, and Python 3.

```sh
sh tools/release_ui.sh
```

The release script rebuilds the UI DEX, Java backend, ARM64 native library, installer package, and public source package, then verifies the ELF, DEX, API compatibility, package allowlist, and reproducibility.

Outputs:

- `dist/沉浸播放-6.6.4.levipack`
- `dist/沉浸播放-6.6.4-src.tar.gz`

To create only the public source archive:

```sh
sh source-package.sh
```

The source archive excludes build directories, generated DEX/so files, runtime data, logs, account files, old releases, internal history, backup directories, and test audio. The preloader runtime library remains because it is a required build dependency.

## Architecture

See `docs/PUBLIC-ARCHITECTURE.md` for module boundaries and maintenance rules. Account data, account documents, account status, expiry handling, network helpers, and gamepad input are kept in separate modules. Playback, library, favorite, and lyric orchestration remains in `Backend.java` to avoid a high-risk behavior rewrite.

## License and Attribution

This project is released under the GNU General Public License v3.0. See `COPYING` for the full license text.

Upstream authors and source:

- `gukangran2026-source`
- `Jeno081209`
- `gukangran2026-source/immersive-music`

Third-party dependencies and the LXGW WenKai font retain their respective licenses. See `LICENSE-STATUS.md` and the accompanying license files.
