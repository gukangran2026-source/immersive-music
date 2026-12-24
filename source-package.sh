#!/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
VERSION=${VERSION:-6.6.4}
export VERSION
exec python3 "$ROOT/tools/package_source.py" --root "$ROOT" --version "$VERSION"
