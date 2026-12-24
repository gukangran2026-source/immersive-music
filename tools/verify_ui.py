#!/usr/bin/env python3
"""Independent release verifier for the native/UI mod.

Checks are intentionally stdlib-only: manifest/version, package byte identity,
ELF exported registration/NEEDED, DEX presence and public UiShell API compatibility.
"""
import argparse, hashlib, json, subprocess, zipfile
from pathlib import Path

def die(msg):
    raise SystemExit('VERIFY FAIL: ' + msg)

def payload(root):
    files = {name: root/'mod'/name for name in (
        'manifest.json', 'icon.png', 'config/config.json', 'config/config.schema.json',
        'fonts/LXGWWenKai-Regular.ttf', 'fonts/OFL.txt')}
    files.update({'classes.dex': root/'dist/classes.dex', 'libmusicmod.so': root/'dist/libmusicmod.so', 'ui.dex': root/'assets/ui.dex'})
    return files

def fingerprint(root):
    digest = hashlib.sha256()
    paths = [root/'build.sh', root/'tools/build_ui_dex.sh', root/'deps/ui-classes.jar', root/'deps/androidx-webkit.jar', *payload(root).values()]
    for folder in ('src','ui_shell/java','ui_shell/stubs','deps/preloader','deps/fmt'):
        paths.extend(path for path in (root/folder).rglob('*') if path.is_file())
    for path in sorted(paths):
        if not path.is_file() or path.resolve() != path: die(f'missing or linked input: {path}')
        digest.update(path.relative_to(root).as_posix().encode() + b'\0')
        digest.update(hashlib.sha256(path.read_bytes()).digest())
    return digest.hexdigest()
def run(cmd):
    try: return subprocess.check_output(cmd, stderr=subprocess.STDOUT, text=True)
    except (OSError, subprocess.CalledProcessError) as e: die(f'{cmd[0]} unavailable/failed: {e}')
def manifest(root, version):
    p=root/'mod/manifest.json'
    try: m=json.loads(p.read_text())
    except Exception as e: die(f'manifest JSON: {e}')
    if m.get('version') != version: die(f'manifest version {m.get("version")} != {version}')
    if m.get('entry') != 'libmusicmod.so': die('manifest entry is not libmusicmod.so')
    if sorted(m.get('overwrite_files', [])) != sorted(payload(root)): die('unexpected package file list')
    if sorted(m.get('overwrite_folders', [])) != ['config','fonts']: die('unexpected overwrite folders')
    for folder in ('src/java','ui_shell/java'):
        for source in (root/folder).rglob('*.java'):
            if 'getSharedPreferences(' in source.read_text(): die(f'private preferences in {source}')
    shared = '/storage/emulated/0/Android/media/org.levimc.launcher/沉浸播放/data'
    for source in ('src/host.cpp','ui_shell/java/com/immersive/music/ui/ModData.java'):
        if shared not in (root/source).read_text(): die(f'wrong storage root: {source}')
    return m
def check_api(root):
    def signatures(text):
        return {line.strip() for line in text.splitlines() if line.strip().startswith('public static ')}
    old = signatures((root/'tools/UiShell-6.5.8.api').read_text())
    cur = signatures(run(['javap','-public','-classpath',str(root/'deps/ui-classes.jar'),'com.immersive.music.ui.UiShell']))
    if not old or old - cur: die('UiShell API changed: ' + str(old-cur))
    print('UiShell signatures preserved:',len(old))
def check_elf(p):
    if 'AArch64' not in run(['llvm-readelf','-h',str(p)]): die('wrong ELF architecture')
    out=run(['llvm-readelf','--dyn-syms',str(p)])
    defined=[]
    for line in out.splitlines():
        if ' FUNC ' in line and ' UND ' not in line:
            cols=line.split();
            if cols: defined.append(cols[-1])
    if 'PLGetModRegistration' not in defined: die('PLGetModRegistration not exported')
    if [x for x in defined if not x.startswith('PLGetModRegistration')]: die('unexpected defined exports: '+str(defined))
    dyn=run(['llvm-readelf','-d',str(p)])
    if 'RUNPATH' in dyn or 'RPATH' in dyn: die('unexpected ELF search path')
    if 'libpreloader.so' not in dyn: die('NEEDED libpreloader.so missing')
    print('ELF ok: PLGetModRegistration only; libpreloader.so present')
def check_package(root,pkg,version):
    if not pkg.exists(): die(f'package missing: {pkg}')
    with zipfile.ZipFile(pkg) as z:
        names=set(z.namelist()); prefix='沉浸播放/'
        if len(names) != len(z.infolist()) or names != {prefix+name for name in payload(root)}:
            die('extra, duplicate or missing package entry')
        m=json.loads(z.read(prefix+'manifest.json'))
        if m.get('version') != version: die('packaged manifest version mismatch')
        for name,local in payload(root).items():
            if z.read(prefix+name) != local.read_bytes(): die(f'package byte mismatch: {name}')
    print('package ok: exact allowlist and all bytes verified')
def main():
    ap=argparse.ArgumentParser(); ap.add_argument('--root',required=True); ap.add_argument('--version',required=True); ap.add_argument('--preflight',action='store_true'); ap.add_argument('--built',action='store_true'); ap.add_argument('--package')
    ap.add_argument('--record-build', action='store_true')
    a=ap.parse_args(); root=Path(a.root).resolve(); manifest(root,a.version)
    if a.preflight: print('preflight ok'); return
    if a.built:
        stamp = root/'build/verified.sha256'
        current = fingerprint(root)
        if not a.record_build and (not stamp.is_file() or stamp.read_text().strip() != current):
            die('stale build, run tools/release_ui.sh')
        for path, marker in [('dist/classes.dex',b'Lcom/immersive/rewrite/Backend;'), ('assets/ui.dex',b'Lcom/immersive/music/ui/ModData;')]:
            data = (root/path).read_bytes()
            if not data.startswith(b'dex\n') or marker not in data or b'getSharedPreferences' in data:
                die(f'invalid DEX or private preference access: {path}')
        check_api(root)
        check_elf(root/'dist/libmusicmod.so')
        if a.record_build: stamp.write_text(current + '\n')
    if a.package: check_package(root,Path(a.package),a.version)
    print('verify ok')
if __name__=='__main__': main()
