# -*- coding: utf-8 -*-
"""按 LeviLauncher 官方规范重新打包 .levipack。

依据（官方文档，2026-12-08/09 版）：
  https://levimc.org/tutorials/develop/first-android-mod/
  「.levipack 是一个 ZIP 文件，内含 <MOD_ID>/ 文件夹，
    其中有 manifest.json、lib<MOD_ID>.so 和 config/」

  https://github.com/QYCottage/levilauncher-android-mod-template
  manifest.json.in 只有 7 个字段：
    type / name / author / version / entry / icon / minecraft_versions

与旧包的差异（这就是「非法模组」的来源）：
  1. 旧包里有 runtime.zip，里面装着 libkugou_server.so
     → 包内出现两个 .so，违反「一个模组一个 .so」的形态
     官方文档的包结构里没有 runtime.zip 这一项
  2. 旧 manifest 缺 icon 字段（官方模板里是必需字段，值可为空）
  3. 旧 version 是两段式 "1.66"，官方模板与全部示例都是三段式 x.y.z

产出：
  /storage/emulated/0/Download/沉浸播放/沉浸播放-v<版本>-<md5前8>.levipack
  同目录一份解压好的文件夹，便于手工拷贝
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
MODID = '沉浸播放'          # 包内目录名，也是 LeviLauncher 的 MOD_ID
# 兼容：有些实例目录叫 MusicMod，包内目录名用 manifest 的 name 更稳。
# 官方模板里 MOD_ID 是独立变量，与显示名 MOD_NAME 可不同；
# 这里取「沉浸播放」作为目录名，与 BUILD.txt 的安装说明一致。


def md5_of(path):
    h = hashlib.md5()
    with open(path, 'rb') as f:
        for chunk in iter(lambda: f.read(1 << 20), b''):
            h.update(chunk)
    return h.hexdigest()


def build_manifest():
    """按官方 7 字段生成，版本强制三段式。"""
    src = os.path.join(S, 'mod', 'manifest.json')
    with open(src, encoding='utf-8') as f:
        old = json.load(f)
    ver = str(old.get('version', '0.0.0'))
    # 强制三段式：两段补 .0，一段补 .0.0
    parts = [p for p in ver.split('.') if p != '']
    while len(parts) < 3:
        parts.append('0')
    ver3 = '.'.join(parts[:3])
    man = {
        'type': 'preload-native',
        'name': old.get('name', MODID),
        'author': old.get('author', 'gukangran2026-source'),
        'version': ver3,
        'entry': 'libmusicmod.so',
        'icon': 'icon.png',
        'minecraft_versions': old.get('minecraft_versions', []),
    }
    return man, ver3


def collect():
    items = []
    so = os.path.join(S, 'build/final/libmusicmod.so')
    if not os.path.isfile(so) or os.path.getsize(so) == 0:
        print('缺失构建产物: %s' % so)
        sys.exit(1)
    items.append((so, 'libmusicmod.so'))

    # config/：宿主靠 schema 渲染启动前的配置项
    cfg = os.path.join(S, 'mod', 'config')
    if os.path.isdir(cfg):
        for f in sorted(os.listdir(cfg)):
            if f.endswith('.json'):
                items.append((os.path.join(cfg, f), 'config/' + f))

    # 图标：从源码目录取（mod/icon.png），不再依赖已部署实例。
    # 之前从实例取，一旦实例被删或目录名变了就打不出图标。
    icon = os.path.join(S, 'mod', 'icon.png')
    if os.path.isfile(icon):
        items.append((icon, 'icon.png'))
    else:
        print('警告: mod/icon.png 不存在，包内将没有图标')
    return items


def main():
    man, ver3 = build_manifest()
    so = os.path.join(S, 'build/final/libmusicmod.so')
    so_md5 = md5_of(so)
    items = collect()

    os.makedirs(OUT, exist_ok=True)
    base = '沉浸播放-v%s-%s' % (ver3, so_md5[:8])
    pack = os.path.join(OUT, base + '.levipack')
    folder = os.path.join(OUT, base)

    man_txt = json.dumps(man, ensure_ascii=False, indent=2) + '\n'

    # ---- 1) levipack ----
    with zipfile.ZipFile(pack, 'w', zipfile.ZIP_DEFLATED, compresslevel=6) as z:
        z.writestr(MODID + '/manifest.json', man_txt)
        for src, rel in items:
            z.write(src, MODID + '/' + rel)
    print('levipack: %s (%.2f MB)' % (pack, os.path.getsize(pack) / 1048576.0))

    # ---- 2) 同名散文件目录 ----
    if os.path.isdir(folder):
        shutil.rmtree(folder)
    os.makedirs(folder, exist_ok=True)
    with open(os.path.join(folder, 'manifest.json'), 'w', encoding='utf-8') as f:
        f.write(man_txt)
    for src, rel in items:
        dst = os.path.join(folder, rel)
        os.makedirs(os.path.dirname(dst), exist_ok=True)
        shutil.copyfile(src, dst)
    print('folder  : %s' % folder)

    # ---- 3) 自检：包内 .so 必须恰好 1 个，且不含 runtime.zip ----
    with zipfile.ZipFile(pack) as z:
        names = z.namelist()
    so_cnt = sum(1 for n in names if n.endswith('.so'))
    has_rt = any('runtime.zip' in n for n in names)
    print('--- 自检')
    print('  条目          : %s' % names)
    print('  .so 数量      : %d  %s' % (so_cnt, 'OK' if so_cnt == 1 else '失败'))
    print('  runtime.zip   : %s' % ('存在(失败)' if has_rt else '不存在 OK'))
    print('  manifest 字段 : %s' % list(man.keys()))
    print('  version       : %s' % man['version'])

    # ---- 4) BUILD.txt ----
    lines = [
        '沉浸播放 构建产物',
        '打包时间: ' + time.strftime('%Y-%m-%d %H:%M:%S'),
        '版本    : %s' % man['version'],
        'libmusicmod.so md5: %s' % so_md5,
        '适配版本: ' + ', '.join(man['minecraft_versions']),
        '',
        'manifest.json:',
    ] + ['  ' + l for l in man_txt.rstrip().split('\n')] + [
        '',
        '包内文件:',
    ] + ['  %-28s %10d' % (n, z.getinfo(n).file_size) for n in names] + [
        '',
        '安装: 启动器 → 启动页「模组」卡片 → 管理 → 添加模组 → 选 .levipack',
    ]
    txt = os.path.join(OUT, 'BUILD.txt')
    with open(txt, 'w', encoding='utf-8') as f:
        f.write('\n'.join(lines) + '\n')
    print('BUILD   : %s' % txt)


main()