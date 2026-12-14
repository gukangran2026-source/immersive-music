# -*- coding: utf-8 -*-
# 生成发布产物到 /storage/emulated/0/Download/沉浸播放/
# 产出：
#   沉浸播放-v<版本>-<md5前8>.levipack   (LeviLauncher 可导入)
#   <同名目录>/                          (解压即用的散文件)
#   BUILD.txt                            (版本 / md5 / 适配版本 / 打包时间)
import os
import sys
import hashlib
import zipfile
import time

S = '/storage/emulated/0/沉静式音乐模组开发/musicmod'
OUT = '/storage/emulated/0/Download/沉浸播放'
MODID = '沉浸播放'


def md5_of(path):
    h = hashlib.md5()
    with open(path, 'rb') as f:
        for chunk in iter(lambda: f.read(1 << 20), b''):
            h.update(chunk)
    return h.hexdigest()


def collect():
    items = []
    for rel in ('build/final/libmusicmod.so', 'mod/manifest.json',
                'build/final/runtime.zip'):
        p = os.path.join(S, rel)
        if not os.path.isfile(p) or os.path.getsize(p) == 0:
            print('缺失构建产物: %s' % p)
            sys.exit(1)
        items.append((p, os.path.basename(rel)))
    # ui 图集
    ui = os.path.join(S, 'mod', 'ui')
    if os.path.isdir(ui):
        for f in sorted(os.listdir(ui)):
            if f.endswith('.rgba'):
                items.append((os.path.join(ui, f), 'data/ui/' + f))
    # 字体：整个 mod/fonts 递归收（内置字体、旧兜底、OFL 许可）
    fdir = os.path.join(S, 'mod', 'fonts')
    if os.path.isdir(fdir):
        for root, _dirs, files in os.walk(fdir):
            for fn in sorted(files):
                src = os.path.join(root, fn)
                rel = os.path.relpath(src, os.path.join(S, 'mod'))
                items.append((src, ('data/' + rel).replace(os.sep, '/')))
    # config/：宿主靠 schema 渲染配置项，缺了启动器里就没有「语言」
    cfg = os.path.join(S, 'mod', 'config')
    if os.path.isdir(cfg):
        for f in sorted(os.listdir(cfg)):
            if f.endswith('.json'):
                items.append((os.path.join(cfg, f), 'config/' + f))
    # 图标：从已部署实例取
    icon = ('/storage/emulated/0/Android/media/org.levimc.launcher/minecraft/'
            'Minecraft_1.26.62.1/mods/MusicMod/icon.png')
    if os.path.isfile(icon):
        items.append((icon, 'icon.png'))
    return items


def main():
    man = os.path.join(S, 'mod', 'manifest.json')
    import json
    with open(man, encoding='utf-8') as f:
        info = json.load(f)
    ver = info.get('version', '?')
    vers = info.get('minecraft_versions', [])
    so = os.path.join(S, 'build/final/libmusicmod.so')
    so_md5 = md5_of(so)

    os.makedirs(OUT, exist_ok=True)
    base = '沉浸播放-v%s-%s' % (ver, so_md5[:8])
    pack = os.path.join(OUT, base + '.levipack')
    folder = os.path.join(OUT, base)

    items = collect()

    # 1) levipack：根下套一层 modId 目录，和 LeviTunes.levipack 的结构一致
    with zipfile.ZipFile(pack, 'w', zipfile.ZIP_DEFLATED, compresslevel=6) as z:
        for src, rel in items:
            z.write(src, MODID + '/' + rel)
    print('levipack: %s (%.1f MB)' % (pack, os.path.getsize(pack) / 1048576.0))

    # 2) 同名散文件目录，方便直接拷进 mods/
    if os.path.isdir(folder):
        import shutil
        shutil.rmtree(folder)
    for src, rel in items:
        dst = os.path.join(folder, rel)
        os.makedirs(os.path.dirname(dst), exist_ok=True)
        with open(src, 'rb') as fi, open(dst, 'wb') as fo:
            fo.write(fi.read())
    print('folder  : %s' % folder)

    # 3) BUILD.txt
    lines = []
    lines.append('沉浸播放（musicmod.hud）构建产物')
    lines.append('打包时间: ' + time.strftime('%Y-%m-%d %H:%M:%S'))
    lines.append('版本    : %s' % ver)
    lines.append('libmusicmod.so md5: %s' % so_md5)
    lines.append('libmusicmod.so 大小: %.2f MB'
                 % (os.path.getsize(so) / 1048576.0))
    lines.append('适配版本: ' + ', '.join(vers))
    lines.append('')
    lines.append('文件清单:')
    for src, rel in items:
        lines.append('  %-32s %10d  %s'
                     % (rel, os.path.getsize(src), md5_of(src)[:8]))
    lines.append('')
    lines.append('安装方式:')
    lines.append('  方式1  LeviLauncher 里导入 %s.levipack' % base)
    lines.append('  方式2  把 %s/ 整个目录拷到' % base)
    lines.append('         .../minecraft/<实例>/mods/ 下，目录名保持 沉浸播放')
    lines.append('         并在同目录 mods_config.json 里登记 {"name":"沉浸播放",'
                 '"enabled":true,"order":1}')
    lines.append('')
    lines.append('注意: data/ui.json 是每个实例自己的配置，不随包分发。')
    txt = os.path.join(OUT, 'BUILD.txt')
    with open(txt, 'w', encoding='utf-8') as f:
        f.write('\n'.join(lines) + '\n')
    print('BUILD   : %s' % txt)


main()