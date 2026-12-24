#!/usr/bin/env python3
import argparse
import gzip
import hashlib
import tarfile
from pathlib import Path

def fail(message):
    raise SystemExit("SOURCE PACKAGE FAIL: " + message)

def add_file(root, files, relative):
    path = (root / relative).resolve()
    if not path.is_file() or path.is_symlink(): fail(f"missing or linked file: {relative}")
    files.append(path)

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--root", required=True)
    parser.add_argument("--version", required=True)
    args = parser.parse_args()
    root = Path(args.root).resolve()
    manifest = root / "mod/manifest.json"
    if f'"version": "{args.version}"' not in manifest.read_text(): fail("manifest version mismatch")
    files = []
    for directory in ("src", "ui_shell", "mod", "deps/fmt", "deps/preloader"):
        folder = root / directory
        if not folder.is_dir(): fail(f"missing source directory: {directory}")
        files.extend(path for path in folder.rglob("*") if path.is_file() and not path.is_symlink())
    for relative in (
        "deps/androidx-webkit.jar", "tools/UiShell-6.5.8.api", "tools/build_ui_dex.sh",
        "tools/gen_icon_paths.py", "tools/package_source.py", "tools/release_ui.sh",
        "tools/verify_ui.py", "build.sh", "package.sh", "source-package.sh", "README.md",
        "MANIFEST.txt", "LICENSE-STATUS.md", "COPYING", "AUTHORS.md", "README.en.md", "docs/PUBLIC-ARCHITECTURE.md", "逆向笔记/NOTE-6.6.4.md",
    ):
        add_file(root, files, relative)
    for path in files:
        relative = path.relative_to(root).as_posix()
        if any(part in {"build", "dist", "产出", "历史", "backup"} for part in Path(relative).parts): fail(relative)
        if path.name in {"green.mp3", "ui.dex", "classes.dex", "libmusicmod.so"}: fail(relative)
    output = root / "dist" / f"沉浸播放-{args.version}-src.tar.gz"
    output.parent.mkdir(exist_ok=True)
    package_root = f"沉浸播放-{args.version}-src"
    with output.open("wb") as raw:
        with gzip.GzipFile(fileobj=raw, mode="wb", filename="", mtime=0, compresslevel=9) as compressed:
            with tarfile.open(fileobj=compressed, mode="w") as archive:
                for path in sorted(files, key=lambda item: item.relative_to(root).as_posix()):
                    relative = path.relative_to(root).as_posix()
                    info = archive.gettarinfo(str(path), arcname=f"{package_root}/{relative}")
                    info.uid = 0; info.gid = 0; info.uname = ""; info.gname = ""; info.mtime = 0
                    with path.open("rb") as stream: archive.addfile(info, stream)
    digest = hashlib.sha256(output.read_bytes()).hexdigest()
    print(output, output.stat().st_size, digest)

if __name__ == "__main__": main()
