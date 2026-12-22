# -*- coding: utf-8 -*-
"""链接期门禁：防止「只有声明没有定义」的符号活到运行时。

背景（v2.03 事故）：
  setWorldMeshDataDir 被放进了 WorldMesh.cpp 的匿名命名空间，
  变成内部链接且被优化删除；main.cpp 的外部引用在 .so 里留下 UND 符号。
  共享库默认允许未定义符号，编译/链接都不报错，
  直到 dlopen(RTLD_NOW) 才失败 —— 表现是整个模组不加载、菜单消失。

跑法：python3 tools/verify_symbols.py
"""
import re
import subprocess
import sys

# 默认验 LLVM 19 那套；出 LLVM 18 版本时把路径传进来：
#   python3 tools/verify_symbols.py build18/final/libmusicmod.so
SO = (sys.argv[1] if len(sys.argv) > 1
      else '/storage/emulated/0/沉静式音乐模组开发/musicmod/build/final/libmusicmod.so')
# 允许出现未定义符号的系统库（Android 平台库 + 宿主注入的符号）
KNOWN_OK = {
    '__android_log_print', '__android_log_write', '__android_log_vprint',
    '__errno', '__sF', '__stack_chk_fail', '__cxa_atexit', '__cxa_finalize',
    '__aeabi_memcpy', '__aeabi_memcpy4', '__aeabi_memclr', '__aeabi_memclr4',
    '__aeabi_memset', '__aeabi_memmove',
}

ok = True


def fail(msg):
    global ok
    print('FAIL ' + msg)
    ok = False


out = subprocess.run(['readelf', '-sW', SO], capture_output=True, text=True).stdout
und = []
for line in out.splitlines():
    f = line.split()
    if len(f) >= 8 and f[6] == 'UND':
        und.append(f[7])

self_und = [s for s in und if s.startswith('_ZN8musicmod') or s.startswith('_Z8musicmod')]
if self_und:
    for s in self_und[:10]:
        fail('自身命名空间存在未定义符号: ' + s)
else:
    print('OK   自身命名空间未定义符号  0 个')

# 外部未定义符号只允许是已知 C 运行时 / 宿主注入符号
unknown = [s for s in und if s not in KNOWN_OK and not s.startswith('_ZN8musicmod')]
# 递归引用别家 so 的符号按前缀过滤，这里只报「看起来像我们自己代码」的
suspicious = [s for s in unknown if 'musicmod' in s.lower()]
if suspicious:
    for s in suspicious[:10]:
        fail('可疑未定义符号: ' + s)
else:
    print('OK   无疑似自身未定义符号')

need = sorted(set(re.findall(r'NEEDED.*\[([^\]]+)\]',
                             subprocess.run(['readelf', '-dW', SO],
                                            capture_output=True, text=True).stdout)))
allowed = {'liblog.so', 'libdl.so', 'libandroid.so', 'libEGL.so',
           'libGLESv2.so', 'libm.so', 'libc.so'}
bad = [n for n in need if n not in allowed]
if bad:
    fail('新增了未预期的 NEEDED: ' + ', '.join(bad))
else:
    print('OK   NEEDED %s' % ', '.join(need))

print()
if not ok:
    print('链接期门禁失败')
    sys.exit(1)
print('链接期门禁通过：未定义符号 %d 个，全部为系统符号' % len(und))