#!/bin/sh
set -eu
ROOT=$(cd "$(dirname "$0")" && pwd)
VERSION=6.5.6
TMP=${TMPDIR:-/tmp}/musicmod-pkg-$$
rm -rf "$TMP"
rm -f "$ROOT/dist/沉浸播放-$VERSION.levipack"
mkdir -p "$TMP/沉浸播放"
cp -f "$ROOT/mod/manifest.json" "$ROOT/mod/icon.png" "$TMP/沉浸播放/"
cp -R "$ROOT/mod/config" "$TMP/沉浸播放/config"
cp -R "$ROOT/mod/fonts" "$TMP/沉浸播放/fonts"
cp -f "$ROOT/dist/libmusicmod.so" "$ROOT/dist/classes.dex" "$TMP/沉浸播放/"
cp -f "$ROOT/assets/ui.dex" "$TMP/沉浸播放/ui.dex"
( cd "$TMP" && zip -r -9 "$ROOT/dist/沉浸播放-$VERSION.levipack" 沉浸播放 >/dev/null )
rm -rf "$TMP"
ls -l "$ROOT/dist/沉浸播放-$VERSION.levipack"
