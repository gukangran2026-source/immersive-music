# -*- coding: utf-8 -*-
"""按 LeviLauncher 官方模板格式产出 levipack（支持多种 MOD_ID）。

官方模板（levilauncher-android-mod-template）的约定：
  CMakeLists.txt:
    set(MOD_ID "my_android_mod"       "LeviLauncher mod package directory name")
    set(MOD_LIBRARY_NAME "my_android_mod" "Native library name without lib/.so")
  manifest.json.in:
    {
      "type": "preload-native",
      "name": "@MOD_NAME@",              ← 显示名，可为中文
      "author": "@MOD_AUTHOR@",
      "version": "@MOD_VERSION@",        ← 三段式
      "entry": "lib@MOD_LIBRARY_NAME@.so",
      "icon": "@MOD_ICON@",
      "minecraft_versions": @MOD_MINECRAFT_VERSIONS@
    }
  包结构：
    <MOD_ID>/manifest.json
    <MOD_ID>/lib<MOD_LIBRARY_NAME>.so
    <MOD_ID>/config/

本脚本产出两套，差异只在包内目录名：
  A) 沉浸播放/   ← 与当前已部署实例目录一致，改动最小
  B) musicmod/   ← 与官方模板一致（目录名 = 库名 = 小写英文）

用法：
  python3 tools/pack_official_format.py
"""
import hashlib
import json
import os
import shutil
import sys
import time
import zipfile

S = '/storage/emulated/0/沉静式音乐模组开发/musicmod'
OUT = '/storage/emulated/0/Download/沉浸播放'

# 构建目录与 ABI 标记。默认就是主线（LLVM 19），不设环境变量时行为与以前一致。
# 出 LLVM 18 版本：
#   MM_BUILD=build18 MM_TAG=LLVM18 python3 tools/pack_official_format.py
BUILD_DIR = os.environ.get('MM_BUILD', 'build')
ABI_TAG = os.environ.get('MM_TAG', '')

# 两套 MOD_ID。库名统一是 musicmod（build.sh 产物就叫 libmusicmod.so）
VARIANTS = [
    ('沉浸播放', 'A'),
    ('musicmod', 'B'),
]


def md5_of(path):
    h = hashlib.md5()
    with open(path, 'rb') as f:
        for chunk in iter(lambda: f.read(1 << 20), b''):
            h.update(chunk)
    return h.hexdigest()


def build_manifest():
    src = os.path.join(S, 'mod', 'manifest.json')
    with open(src, encoding='utf-8') as f:
        old = json.load(f)
    ver = str(old.get('version', '0.0.0'))
    parts = [p for p in ver.split('.') if p != '']
    while len(parts) < 3:
        parts.append('0')
    ver3 = '.'.join(parts[:3])
    man = {
        'type': 'preload-native',
        'name': old.get('name', '沉浸播放'),
        'author': old.get('author', 'gukangran2026-source'),
        'version': ver3,
        'entry': 'libmusicmod.so',
        'icon': 'icon.png',
        'minecraft_versions': old.get('minecraft_versions', []),
    }
    # 官方模板只列了 7 个字段，但本项目 mod/manifest.json 还带这三项，
    # 必须原样带过去：
    #   description       启动器里显示的简介
    #   overwrite_files   导入时覆盖哪些文件。缺了它，启动器可能不替换旧的
    #                     libmusicmod.so，表现就是「装了新版但行为没变」
    #   overwrite_folders 同上，目录维度
    for key in ('description', 'overwrite_files', 'overwrite_folders'):
        if key in old:
            man[key] = old[key]
    return man, ver3


def collect():
    items = []
    so = os.path.join(S, BUILD_DIR, 'final/libmusicmod.so')
    if not os.path.isfile(so) or os.path.getsize(so) == 0:
        print('缺失构建产物: %s' % so)
        sys.exit(1)
    items.append((so, 'libmusicmod.so'))

    cfg = os.path.join(S, 'mod', 'config')
    if os.path.isdir(cfg):
        for f in sorted(os.listdir(cfg)):
            if f.endswith('.json'):
                items.append((os.path.join(cfg, f), 'config/' + f))

    icon = os.path.join(S, 'mod', 'icon.png')
    if os.path.isfile(icon):
        items.append((icon, 'icon.png'))
    else:
        print('警告: mod/icon.png 不存在，包内将没有图标')
    # ── 字体与 UI 资源必须随包 ──
    # 之前只收 so / config / icon，打出来的 levipack 只有 5 个文件，
    # 缺 fonts/NotoSansSC-Regular.otf（8.3MB 中文字体）和 ui/ 下 21 个资源。
    # 开发机显示正常是因为历次手动部署把整个 mod/ 拷进了实例目录，
    # 新用户导入包只会得到那 5 个文件 —— 中文方块、图标缺失、WebUI 不可用。
    fonts_dir = os.path.join(S, 'mod', 'fonts')
    if os.path.isdir(fonts_dir):
        n_font = 0
        for f in sorted(os.listdir(fonts_dir)):
            p = os.path.join(fonts_dir, f)
            if os.path.isfile(p):
                items.append((p, 'fonts/' + f))
                n_font += 1
        print('字体资源: %d 个' % n_font)
    else:
        print('警告: mod/fonts 不存在，包内将没有中文字体')
    ui_dir = os.path.join(S, 'mod', 'ui')
    if os.path.isdir(ui_dir):
        n_ui = 0
        for f in sorted(os.listdir(ui_dir)):
            p = os.path.join(ui_dir, f)
            if os.path.isfile(p):
                items.append((p, 'ui/' + f))
                n_ui += 1
        print('UI 资源: %d 个' % n_ui)
    else:
        print('警告: mod/ui 不存在，包内将没有图标与九宫格底图')
    return items


def pack_one(modid, tag, man_txt, items, so_md5, ver3):
    abi = ('-' + ABI_TAG) if ABI_TAG else ''
    base = '%s-v%s-%s%s-%s' % ('MusicMod' if tag == 'B' else '沉浸播放',
                               ver3, so_md5[:8], abi, tag)
    pack = os.path.join(OUT, base + '.levipack')
    with zipfile.ZipFile(pack, 'w', zipfile.ZIP_DEFLATED, compresslevel=6) as z:
        z.writestr(modid + '/manifest.json', man_txt)
        for src, rel in items:
            z.write(src, modid + '/' + rel)
    size = os.path.getsize(pack)
    with zipfile.ZipFile(pack) as z:
        names = z.namelist()
    so_cnt = sum(1 for n in names if n.endswith('.so'))
    has_rt = any('runtime.zip' in n for n in names)
    print('[%s] %s' % (tag, pack))
    print('    %.2f MB  .so=%d  runtime.zip=%s' % (
        size / 1048576.0, so_cnt, '有(失败)' if has_rt else '无 OK'))
    for n in names:
        print('      %-40s %9d' % (n, z.getinfo(n).file_size))
    return pack, base, names


def main():
    man, ver3 = build_manifest()
    so = os.path.join(S, BUILD_DIR, 'final/libmusicmod.so')
    so_md5 = md5_of(so)
    items = collect()
    man_txt = json.dumps(man, ensure_ascii=False, indent=2) + '\n'
    os.makedirs(OUT, exist_ok=True)

    print('=== manifest（两套完全相同）')
    print(man_txt)

    results = []
    for modid, tag in VARIANTS:
        pack, base, names = pack_one(modid, tag, man_txt, items, so_md5, ver3)
        results.append((tag, modid, pack, base, names))

    # BUILD.txt 汇总
    lines = [
        '沉浸播放 %s 发布包%s' % (ver3, (' [%s]' % ABI_TAG) if ABI_TAG else ''),
        '打包时间: ' + time.strftime('%Y-%m-%d %H:%M:%S'),
        'libmusicmod.so md5: %s' % so_md5,
        '适配版本: ' + ', '.join(man['minecraft_versions']),
        '',
        '两种包内容完全相同，只有包内目录名不同：',
    ]
    for tag, modid, pack, base, names in results:
        lines.append('  [%s] %s' % (tag, os.path.basename(pack)))
        lines.append('      包内目录: %s/' % modid)
        for n in names:
            lines.append('        %s' % n)
        lines.append('')
    lines += [
        'manifest.json:',
    ] + ['  ' + l for l in man_txt.rstrip().split('\n')] + [
        '',
        '安装: 启动器 → 启动页「模组」卡片 → 管理 → 添加模组 → 选 .levipack',
        '手工安装: 把包内 <目录>/ 整个拷到 .../minecraft/<实例>/mods/ 下',
    ]
    txt = os.path.join(OUT, 'BUILD.txt')
    with open(txt, 'w', encoding='utf-8') as f:
        f.write('\n'.join(lines) + '\n')
    print('BUILD   : %s' % txt)


main()