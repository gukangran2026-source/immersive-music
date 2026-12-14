# -*- coding: utf-8 -*-
"""v2.03 字体门禁：任何一条断言失败就不许发版。

跑法：python3 tools/verify_fontpick.py
"""
import os
import struct

PROBE = [0x4E2D, 0x96E8, 0x611B, 0x694A, 0x4E1E, 0x7433,
         0x4F60, 0x7684, 0x4E00, 0x662F, 0x4E0D, 0x4E86]
MIN_SCORE = 10


def tables(b):
    n = struct.unpack('>H', b[4:6])[0]
    return {b[12 + 16 * i:16 + 16 * i].decode('latin1') for i in range(n)}


def cmap_hit(b, cp):
    t = tables(b)
    if 'cmap' not in t:
        return False
    n0 = struct.unpack('>H', b[4:6])[0]
    cmap_off = None
    for i in range(n0):
        o = 12 + 16 * i
        if b[o:o + 4] == b'cmap':
            cmap_off = struct.unpack('>I', b[o + 8:o + 12])[0]
            break
    if cmap_off is None:
        return False
    n = struct.unpack('>H', b[cmap_off + 2:cmap_off + 4])[0]
    for i in range(n):
        p = cmap_off + 4 + 8 * i
        sub = cmap_off + struct.unpack('>I', b[p + 4:p + 8])[0]
        fmt = struct.unpack('>H', b[sub:sub + 2])[0]
        if fmt == 4:
            seg = struct.unpack('>H', b[sub + 6:sub + 8])[0] // 2
            endo = sub + 14
            starto = endo + seg * 2 + 2
            deltao = starto + seg * 2
            rangeo = deltao + seg * 2
            for k in range(seg):
                end = struct.unpack('>H', b[endo + 2 * k:endo + 2 * k + 2])[0]
                st = struct.unpack('>H', b[starto + 2 * k:starto + 2 * k + 2])[0]
                if st <= cp <= end:
                    d = struct.unpack('>h', b[deltao + 2 * k:deltao + 2 * k + 2])[0]
                    ro = struct.unpack('>H', b[rangeo + 2 * k:rangeo + 2 * k + 2])[0]
                    if ro == 0:
                        return ((cp + d) & 0xFFFF) != 0
                    gi = struct.unpack(
                        '>H', b[rangeo + 2 * k + ro + 2 * (cp - st):
                               rangeo + 2 * k + ro + 2 * (cp - st) + 2])[0]
                    return gi != 0
        if fmt == 12:
            ng = struct.unpack('>I', b[sub + 12:sub + 16])[0]
            for k in range(ng):
                p2 = sub + 16 + 12 * k
                s0, e0, g0 = struct.unpack('>III', b[p2:p2 + 12])
                if s0 <= cp <= e0:
                    return (g0 + (cp - s0)) != 0
    return False


def score(path):
    b = open(path, 'rb').read()
    return sum(1 for cp in PROBE if cmap_hit(b, cp))


BASE = '/storage/emulated/0/沉静式音乐模组开发/musicmod/mod/fonts/'
fail = []


def check(name, cond, detail):
    if cond:
        print('OK   %-42s %s' % (name, detail))
    else:
        print('FAIL %-42s %s' % (name, detail))
        fail.append(name)


# 1. 内置字体必须是 Noto Sans SC Regular，且字节数对得上
p = BASE + 'NotoSansSC-Regular.otf'
exists = os.path.exists(p)
check('内置字体存在', exists, p)
if exists:
    sz = os.path.getsize(p)
    check('内置字体字节数', sz == 8331336, '%d (期望 8331336)' % sz)
    sc = score(p)
    check('内置字体覆盖率', sc >= MIN_SCORE, '%d/12' % sc)

# 2. 旧兜底 MiSans 仍然可用
p = BASE + 'MiSans-Regular.ttf'
if os.path.exists(p):
    sc = score(p)
    check('MiSans 覆盖率', sc >= MIN_SCORE, '%d/12' % sc)

# 3. 系统字体（本机基线）
p = '/system/fonts/NotoSansCJK-Regular.ttc'
if os.path.exists(p):
    sc = score(p)
    check('系统 Noto CJK 覆盖率', sc >= MIN_SCORE, '%d/12' % sc)

# 4. 反例：无中文字体必须被门槛拒绝
p = '/sdcard/Download/NotoEmoji.ttf'
if os.path.exists(p):
    sc = score(p)
    check('无中文字体被拒（反例）', sc < MIN_SCORE, '%d/12 < %d' % (sc, MIN_SCORE))

print()
if fail:
    print('门禁失败: %s' % ', '.join(fail))
    raise SystemExit(1)
print('门禁全部通过')