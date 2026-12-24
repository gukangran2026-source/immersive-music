#!/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
python3 - "$ROOT" <<'PY'
from pathlib import Path
import json, sys, zipfile, tempfile, subprocess, hashlib
root = Path(sys.argv[1]).resolve()
sys.path.insert(0, str(root/'tools'))
sys.dont_write_bytecode = True
from verify_ui import payload
mod = root / 'mod'
version = json.loads((mod/'manifest.json').read_text())['version']
out = root / 'dist' / ('沉浸播放-' + version + '.levipack')
files = payload(root)
if out.parent.resolve() != root/'dist' or out.is_symlink(): raise SystemExit('invalid output path')
with tempfile.TemporaryDirectory(dir=out.parent) as stage:
    package = Path(stage)/out.name
    with zipfile.ZipFile(package,'w',zipfile.ZIP_DEFLATED,compresslevel=9) as z:
        for name, source in sorted(files.items()):
            entry = zipfile.ZipInfo('沉浸播放/'+name)
            entry.external_attr = (0o100755 if name.endswith('.so') else 0o100644) << 16
            z.writestr(entry, source.read_bytes(), compress_type=zipfile.ZIP_DEFLATED, compresslevel=9)
    subprocess.run([sys.executable,root/'tools/verify_ui.py','--root',root,'--version',version,'--built','--package',package],check=True)
    package.replace(out)
print(out, out.stat().st_size, hashlib.sha256(out.read_bytes()).hexdigest())
PY
