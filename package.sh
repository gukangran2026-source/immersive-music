#!/bin/sh
set -eu
ROOT=$(cd "$(dirname "$0")" && pwd)
VERSION=6.7.41
TMP=${TMPDIR:-/tmp}/musicmod-pkg-$$
rm -rf "$TMP"
# 6.5.18：把 dist 里所有旧版本包一并清掉，否则旧包残留会被当成新包发出去
rm -f "$ROOT"/dist/沉浸播放-*.levipack
mkdir -p "$TMP/沉浸播放"
cp -f "$ROOT/mod/manifest.json" "$ROOT/mod/icon.png" "$TMP/沉浸播放/"
cp -R "$ROOT/mod/config" "$TMP/沉浸播放/config"
cp -R "$ROOT/mod/fonts" "$TMP/沉浸播放/fonts"
cp -f "$ROOT/dist/libmusicmod.so" "$ROOT/dist/classes.dex" "$TMP/沉浸播放/"
cp -f "$ROOT/assets/ui.dex" "$TMP/沉浸播放/ui.dex"
( cd "$TMP" && zip -r -9 "$ROOT/dist/沉浸播放-$VERSION.levipack" 沉浸播放 >/dev/null )
rm -rf "$TMP"
ls -l "$ROOT/dist/沉浸播放-$VERSION.levipack"
