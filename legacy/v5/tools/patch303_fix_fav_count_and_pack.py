# -*- coding: utf-8 -*-
"""patch303：修收藏别人歌单不显示歌曲数 + 补齐开箱即用资源。

=== 修复 1：收藏歌单 count 恒为 0 ===
KugouProvider.cpp 解析 /user/playlist 时只读 m_count：
    if (item.contains("m_count") && item["m_count"].is_number()) {
      info.count = item["m_count"].get<int>();
    }
自建歌单有 m_count；收藏别人的歌单往往没有这个字段，
用的是 count / song_count / music_count / songcount 之类，
字段缺失时 info.count 保持 0，UI 两处（HudUi.cpp:7965 / 9850）就显示「0 首」。

=== 修复 2：包内缺字体与 UI 资源（全新安装会中文方块、图标缺失）===
tools/pack_official_format.py 的 collect() 只收三样：
    build/final/libmusicmod.so
    mod/config/*.json
    mod/icon.png
实测打出来的 levipack 里只有 5 个文件，缺：
    fonts/NotoSansSC-Regular.otf   8.3MB  中文字体（缺了中文全变方块）
    fonts/OFL.txt                          字体授权
    ui/index.html                          WebUI 页面
    ui/*.rgba                      20 个    图标与九宫格底图
开发机上能显示正常，是因为历次手动部署把整个 mod/ 目录拷进了实例；
新用户导入 levipack 只会得到那 5 个文件。

=== 修复 3：manifest 的覆盖清单没列这些文件 ===
overwrite_files 只有 6 项、overwrite_folders 为空。
导入时若启动器按清单覆盖，fonts/ 与 ui/ 不会被替换——
以后再更新字体或图标就不生效。补齐清单。

版本 4.3.0 -> 4.3.1
"""
import io
import json
import os
import sys

R = '/storage/emulated/0/沉静式音乐模组开发/musicmod/'
ok = True


def sub(path, old, new, note):
    global ok
    p = R + path
    s = io.open(p, encoding='utf-8').read()
    n = s.count(old)
    if n != 1:
        print('[FAIL] %s 命中 %d 次（需 1）' % (note, n))
        ok = False
        return
    s = s.replace(old, new, 1)
    io.open(p, 'w', encoding='utf-8').write(s)
    print('[OK] %s' % note)


# ================= 1. count 多字段兜底 =================
sub('src/KugouProvider.cpp',
    """      if (item.contains("m_count") && item["m_count"].is_number()) {
        info.count = item["m_count"].get<int>();
      }""",
    """      // 曲目数：自建歌单在 /user/playlist 里是 m_count；
      // 收藏别人的歌单通常没有 m_count，用的是 count / song_count /
      // music_count / songcount 之类的字段。
      // 原来只读 m_count，收藏来的歌单就恒显示「0 首」（HudUi 两处直接
      // 用 pl.count 拼字符串，没有兜底）。
      // 这里按候选顺序取第一个「存在且 > 0」的；全为 0 或全缺失时保持 0，
      // 由点进歌单后的曲目列表长度回填（见 reloadFavoritePlaylists 之后）。
      for (const char *field :
           {"m_count", "count", "song_count", "music_count", "songcount",
            "song_num", "music_num", "file_count", "songscount"}) {
        if (!item.contains(field)) {
          continue;
        }
        if (!item[field].is_number()) {
          continue;
        }
        const int v = item[field].get<int>();
        if (v > 0) {
          info.count = v;
          break;
        }
      }""",
    '1-收藏歌单曲目数多字段兜底')

# ================= 2. pack 脚本收集 fonts/ 与 ui/ =================
sub('tools/pack_official_format.py',
    """    icon = os.path.join(S, 'mod', 'icon.png')
    if os.path.isfile(icon):
        items.append((icon, 'icon.png'))
    else:
        print('警告: mod/icon.png 不存在，包内将没有图标')
    return items""",
    """    icon = os.path.join(S, 'mod', 'icon.png')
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
    return items""",
    '2-打包收集字体与UI资源')

if not ok:
    print('有失败项，未完成')
    sys.exit(1)

# ================= 3. manifest 覆盖清单 =================
mp = R + 'mod/manifest.json'
m = json.load(io.open(mp, encoding='utf-8'))

need_files = ['fonts/NotoSansSC-Regular.otf', 'fonts/OFL.txt', 'ui/index.html']
ow = list(m.get('overwrite_files', []))
for f in need_files:
    if f not in ow:
        ow.append(f)
# ui 下 20 个 rgba 逐个列进去（启动器若只认 overwrite_files，也不能漏）
ui_dir = os.path.join(R, 'mod', 'ui')
if os.path.isdir(ui_dir):
    for f in sorted(os.listdir(ui_dir)):
        if not f.endswith('.rgba'):
            continue
        rel = 'ui/' + f
        if rel not in ow:
            ow.append(rel)
m['overwrite_files'] = ow

of = list(m.get('overwrite_folders', []))
for d in ['fonts', 'ui', 'config']:
    if d not in of:
        of.append(d)
m['overwrite_folders'] = of

m['version'] = '4.3.1'
io.open(mp, 'w', encoding='utf-8').write(
    json.dumps(m, ensure_ascii=False, indent=2) + '\n')
print('[OK] 3-manifest 覆盖清单: files=%d folders=%s' %
      (len(m['overwrite_files']), m['overwrite_folders']))
print('[DONE] 版本 -> 4.3.1')