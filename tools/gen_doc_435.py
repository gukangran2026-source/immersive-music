# -*- coding: utf-8 -*-
"""生成 4.3.5 导入说明：从 4.3.4 版本改，保持原有结构。"""
import io

R = '/storage/emulated/0/沉静式音乐模组开发/musicmod/docs/'
s = io.open(R + '导入说明-4.3.4.txt', encoding='utf-8').read()
orig = s

pairs = [
    ('v4.3.4', 'v4.3.5'),
    ('版本：4.3.4', '版本：4.3.5'),
    ('构建：2c3e4f31', '构建：f4c38077'),
    ('12,526,464', '12,526,832'),
    ('沉浸播放-v4.3.4-2c3e4f31.levipack', '沉浸播放-v4.3.5-f4c38077.levipack'),
    ('MusicMod-v4.3.4-2c3e4f31.levipack', 'MusicMod-v4.3.5-f4c38077.levipack'),
]
for a, b in pairs:
    n = s.count(a)
    s = s.replace(a, b)
    print('[%s] %r -> %r  命中 %d' % ('OK' if n else 'MISS', a, b, n))

# 版本历史插在最前
anchor = '4.3.4  修「字号滑块拖不动」'
line = ('4.3.5  恢复服务器模式放行判据（改用「世界渲染活性」，不再在主菜单误判），'
        '同时保留「退出世界暂停」\n')
if anchor in s:
    s = s.replace(anchor, line + anchor, 1)
    print('[OK] 版本历史已插入 4.3.5')
else:
    print('[MISS] 版本历史锚点')

assert s != orig
io.open(R + '导入说明-4.3.5.txt', 'w', encoding='utf-8').write(s)
print('[DONE] docs/导入说明-4.3.5.txt')
