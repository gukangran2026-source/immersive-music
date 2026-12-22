# -*- coding: utf-8 -*-
"""生成 4.3.6 导入说明。先换 hash 再换版本号，避免 v 前缀替换导致文件名匹配落空。"""
import io

R = '/storage/emulated/0/沉静式音乐模组开发/musicmod/docs/'
s = io.open(R + '导入说明-4.3.5.txt', encoding='utf-8').read()
orig = s

pairs = [
    ('f4c38077', '2acee929'),            # 先换 hash
    ('12,526,832', '12,527,592'),        # so 字节数
    ('v4.3.5', 'v4.3.6'),                # 再换版本号
    ('版本：4.3.5', '版本：4.3.6'),
]
for a, b in pairs:
    n = s.count(a)
    s = s.replace(a, b)
    print('[%s] %-24r -> %r  命中 %d' % ('OK' if n else 'MISS', a, b, n))

anchor = '4.3.5  恢复服务器模式放行判据'
line = '4.3.6  恢复准星挤开（patch298 误删的那一段，按原文插回）\n'
if anchor in s:
    s = s.replace(anchor, line + anchor, 1)
    print('[OK] 版本历史已插入 4.3.6')
else:
    print('[MISS] 版本历史锚点')

assert s != orig
io.open(R + '导入说明-4.3.6.txt', 'w', encoding='utf-8').write(s)
print('[DONE] docs/导入说明-4.3.6.txt')