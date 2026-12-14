# -*- coding: utf-8 -*-
"""patch309：让打包脚本支持第二套 ABI 构建，同时不改变现有 19 版的任何行为。

背景：
  1.7.1 / 1.7.2 的 LeviLauncher，preloader 用 LLVM 18 编，libc++ ABI tag 是 ne180000。
  我们主线的 .so 是 ne190000，装到 1.7.1 上 dlopen 能过但生命周期调用会 blr 到空地址
  —— 用户看到的现象就是「加了模组完全没用」。

  所以必须出第二套 ne180000 的包。两套包只有 .so 不同，manifest 与资源完全一样。

改动（仅打包脚本，4 处）：
  1) 顶部增加 BUILD_DIR / ABI_TAG，由环境变量控制：
       MM_BUILD=build18 MM_TAG=LLVM18 python3 tools/pack_official_format.py
     不设环境变量时，行为与改动前完全一致（build/final + 无后缀）。
  2) 三处 so 路径从硬编码 'build/final' 改为 BUILD_DIR/final。
  3) 产物名里插入 ABI 标记，避免两套包同名互相覆盖。
  4) BUILD.txt 标题带上标记。
"""
import io
import sys

P = '/storage/emulated/0/沉静式音乐模组开发/musicmod/tools/pack_official_format.py'
s = io.open(P, encoding='utf-8').read()
orig = s
ok = True


def sub(old, new, note, count=1):
    global s, ok
    n = s.count(old)
    if n != count:
        print('[FAIL] %s 命中 %d 次（需 %d）' % (note, n, count))
        ok = False
        return
    s = s.replace(old, new)
    print('[OK] %s（%d 处）' % (note, n))


# 1) 顶部变量
sub("""S = '/storage/emulated/0/沉静式音乐模组开发/musicmod'
OUT = '/storage/emulated/0/Download/沉浸播放'""",
    """S = '/storage/emulated/0/沉静式音乐模组开发/musicmod'
OUT = '/storage/emulated/0/Download/沉浸播放'

# 构建目录与 ABI 标记。默认就是主线（LLVM 19），不设环境变量时行为与以前一致。
# 出 LLVM 18 版本：
#   MM_BUILD=build18 MM_TAG=LLVM18 python3 tools/pack_official_format.py
BUILD_DIR = os.environ.get('MM_BUILD', 'build')
ABI_TAG = os.environ.get('MM_TAG', '')""",
    '1-新增 BUILD_DIR/ABI_TAG')

# 2) 三处 so 路径
sub("""    so = os.path.join(S, 'build/final/libmusicmod.so')
    if not os.path.isfile(so)""",
    """    so = os.path.join(S, BUILD_DIR, 'final/libmusicmod.so')
    if not os.path.isfile(so)""",
    '2-collect() 的 so 路径')

sub("""    so = os.path.join(S, 'build/final/libmusicmod.so')
    so_md5 = md5_of(so)""",
    """    so = os.path.join(S, BUILD_DIR, 'final/libmusicmod.so')
    so_md5 = md5_of(so)""",
    '3-main() 的 so 路径')

# 3) 产物名插入 ABI 标记
sub("""    base = '%s-v%s-%s-%s' % ('MusicMod' if tag == 'B' else '沉浸播放',
                             ver3, so_md5[:8], tag)""",
    """    abi = ('-' + ABI_TAG) if ABI_TAG else ''
    base = '%s-v%s-%s%s-%s' % ('MusicMod' if tag == 'B' else '沉浸播放',
                               ver3, so_md5[:8], abi, tag)""",
    '4-产物名插入 ABI 标记')

# 4) BUILD.txt 标题
sub("""        '沉浸播放 %s 发布包' % ver3,""",
    """        '沉浸播放 %s 发布包%s' % (ver3, (' [%s]' % ABI_TAG) if ABI_TAG else ''),""",
    '5-BUILD.txt 标题带标记')

if not ok:
    print('\n有失败项，未写入')
    sys.exit(1)

assert s != orig
io.open(P, 'w', encoding='utf-8').write(s)
print('\n[DONE] pack_official_format.py 已更新')
print('  默认（不设环境变量）: build/final，产物名不带 ABI 标记')
print('  MM_BUILD=build18 MM_TAG=LLVM18: 出 ne180000 版本')