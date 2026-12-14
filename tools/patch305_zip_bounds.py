# -*- coding: utf-8 -*-
"""patch305：修 extractStoredZip 的越界读（边界检查顺序错误）。

KugouProvider.cpp extractStoredZip：
    const std::string rawName(reinterpret_cast<const char *>(z + p + 30), nlen);
    std::string name = stripRuntimePrefix(rawName);
    const std::size_t dataOff = p + 30 + nlen + elen;
    if (dataOff + csize > n) {
      return -1;
    }

nlen / elen 来自 zip 本地文件头，类型 uint16（最大 65535）。
若 runtime.zip 损坏或被人为篡改，p+30+nlen 可能越过缓冲区，
而 std::string 的构造发生在检查之前 —— 先越界读，后判边界。
正确顺序：先算 dataOff 并校验 p+30+nlen+elen <= n，再取文件名。

版本 4.3.2 -> 4.3.3
"""
import io
import json
import sys

R = '/storage/emulated/0/沉静式音乐模组开发/musicmod/'

P = R + 'src/KugouProvider.cpp'
s = io.open(P, encoding='utf-8').read()

old = """    const std::string rawName(reinterpret_cast<const char *>(z + p + 30), nlen);
    std::string name = stripRuntimePrefix(rawName);
    const std::size_t dataOff = p + 30 + nlen + elen;
    if (dataOff + csize > n) {
      return -1;
    }"""

new = """    // 边界必须先算再取名：nlen/elen 是 uint16（最大 65535），
    // 原代码先构造 std::string(z + p + 30, nlen) 再检查 dataOff，
    // zip 头一旦损坏就是先越界读、后判边界。
    const std::size_t nameOff = p + 30;
    const std::size_t dataOff =
        nameOff + static_cast<std::size_t>(nlen) + static_cast<std::size_t>(elen);
    if (nameOff + static_cast<std::size_t>(nlen) > n || dataOff > n ||
        csize > n - dataOff) {
      __android_log_print(ANDROID_LOG_WARN, kTag,
                          "runtime.zip 条目越界 p=%zu nlen=%u elen=%u csize=%u n=%zu",
                          p, static_cast<unsigned>(nlen),
                          static_cast<unsigned>(elen),
                          static_cast<unsigned>(csize), n);
      return -1;
    }
    const std::string rawName(reinterpret_cast<const char *>(z + nameOff), nlen);
    std::string name = stripRuntimePrefix(rawName);"""

n = s.count(old)
if n != 1:
    print('[FAIL] 锚点命中 %d 次（需 1）' % n)
    sys.exit(1)
s = s.replace(old, new, 1)
io.open(P, 'w', encoding='utf-8').write(s)
print('[OK] zip 边界检查顺序已修正')

mp = R + 'mod/manifest.json'
m = json.load(io.open(mp, encoding='utf-8'))
m['version'] = '4.3.3'
io.open(mp, 'w', encoding='utf-8').write(
    json.dumps(m, ensure_ascii=False, indent=2) + '\n')
print('[DONE] 版本 -> 4.3.3')