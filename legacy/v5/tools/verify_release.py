#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
verify_release.py — 沉浸播放发布包一致性门禁

用途：证明「要发出去的 .levipack」里装的就是通过门禁的那份 libmusicmod.so，
而不是某次构建残留 / 拷错的旧 so。只读不写包，不碰部署目录。

用法：
    python3 tools/verify_release.py <包路径.levipack>
    python3 tools/verify_release.py <包路径.levipack> --strict-description
    python3 tools/verify_release.py <包路径.levipack> --quiet

退出码：0 = PASS，1 = FAIL，2 = 用法/包损坏

依赖：只用标准库（zipfile / hashlib / json / os / sys / shutil）。

检查项：
 1. 包可打开，成员路径无 ../ 或绝对路径（zip-slip）
 2. 包内 .so 数量必须为 1
 3. 顶层目录必须唯一，且风格合法（沉浸播放 / MusicMod / musicmod）
 4. 顶层目录下 manifest.json 必须存在且只有一个
 5. manifest 必填字段：type / name / author / description / version / entry / icon / minecraft_versions
 6. manifest.version == 4.0.6
 7. manifest.entry 指向的文件必须在包内
 8. 包内 libmusicmod.so 的 md5 / 字节数 与期望值一致
 9. manifest 必须含 overwrite_files，且其中含 libmusicmod.so
    （缺了它启动器导入新包时不替换旧的核心库 → 「装了新版但行为没变」）
10. manifest 字段数 >= 8（防止 build_manifest() 又硬编码裁剪字段）

注意：本门禁只钉 so 的 md5/字节数 与 manifest 完整性，
不绑定整包 md5 —— levipack 是 zip，内嵌打包时间戳，整包 md5 每次重建都不同。
"""

import hashlib
import json
import os
import sys
import zipfile

try:
    import shutil
except ImportError:  # 理论上不会发生
    shutil = None

# ---------------------------------------------------------------- 期望值
EXPECT_MD5 = "3b21fd96e1b38d57242c8e4e5c5c6ddc"
EXPECT_SIZE = 6500024
EXPECT_VERSION = "4.0.6"
SO_BASENAME = "libmusicmod.so"

# 回归钉：manifest 至少要 8 个字段；overwrite_files 必须存在且含核心库
MIN_MANIFEST_FIELDS = 8
REQUIRE_OVERWRITE_SO = True

# 顶层目录白名单（比较时统一小写）
ALLOWED_TOP = ("沉浸播放", "musicmod")

REQUIRED_FIELDS = (
    "type",
    "name",
    "author",
    "description",
    "version",
    "entry",
    "icon",
    "minecraft_versions",
)
# description 在 preload-native 的 manifest 里不是加载必需项（LeviLauncher 不读它）：
# 缺失默认只报 WARN，加 --strict-description 升级为 FAIL。
SOFT_FIELDS = ("description",)

CHUNK = 1 << 20


class Report(object):
    def __init__(self, quiet=False):
        self.fails = []
        self.warns = []
        self.npass = 0
        self.quiet = quiet

    def ok(self, msg):
        self.npass += 1
        print("[PASS] " + msg)

    def fail(self, msg):
        self.fails.append(msg)
        print("[FAIL] " + msg)

    def warn(self, msg):
        self.warns.append(msg)
        print("[WARN] " + msg)

    def info(self, msg):
        if not self.quiet:
            print("[INFO] " + msg)


def md5_of(path):
    h = hashlib.md5()
    n = 0
    with open(path, "rb") as f:
        while True:
            b = f.read(CHUNK)
            if not b:
                break
            n += len(b)
            h.update(b)
    return h.hexdigest(), n


def rmtree(path):
    if shutil is not None:
        shutil.rmtree(path, ignore_errors=True)
        return
    for root, dirs, files in os.walk(path, topdown=False):
        for f in files:
            try:
                os.remove(os.path.join(root, f))
            except OSError:
                pass
        for d in dirs:
            try:
                os.rmdir(os.path.join(root, d))
            except OSError:
                pass
    try:
        os.rmdir(path)
    except OSError:
        pass


def is_unsafe(name):
    """zip-slip / 绝对路径检测"""
    if not name or name.startswith("/") or name.startswith("\\"):
        return True
    if len(name) > 1 and name[1] == ":":  # C:\...
        return True
    parts = name.replace("\\", "/").split("/")
    return any(p == ".." for p in parts)


def main(argv):
    args = [a for a in argv[1:]]
    strict_desc = "--strict-description" in args
    quiet = "--quiet" in args
    paths = [a for a in args if not a.startswith("--")]

    if len(paths) != 1:
        print("用法: python3 tools/verify_release.py <包路径.levipack> "
              "[--strict-description] [--quiet]")
        return 2

    pack = paths[0]
    r = Report(quiet=quiet)

    print("=" * 72)
    print("校验包: " + pack)
    print("期望值: md5=" + EXPECT_MD5 + "  size=" + str(EXPECT_SIZE) +
          "  version=" + EXPECT_VERSION)
    print("=" * 72)

    if not os.path.isfile(pack):
        r.fail("包不存在: " + pack)
        print("\nRESULT: FAIL")
        return 1
    pack_size = os.path.getsize(pack)
    r.info("包大小: %d 字节" % pack_size)

    # ---------------------------------------------------------- 1. 打开 + zip-slip
    try:
        z = zipfile.ZipFile(pack)
    except Exception as e:  # zipfile.BadZipFile 等
        r.fail("无法作为 zip 打开: %r" % (e,))
        print("\nRESULT: FAIL")
        return 2

    names = z.namelist()
    files = [n for n in names if not n.endswith("/")]
    r.info("zip 条目: %d（文件 %d）" % (len(names), len(files)))

    bad = [n for n in names if is_unsafe(n)]
    if bad:
        r.fail("存在不安全路径（zip-slip/绝对路径）: %r" % (bad[:5],))
    else:
        r.ok("成员路径安全（无 ../ 与绝对路径）")

    # ---------------------------------------------------------- 2. .so 数量
    sos = [n for n in files if n.lower().endswith(".so")]
    if len(sos) == 1:
        r.ok("包内 .so 数量 = 1（%s）" % sos[0])
    elif not sos:
        r.fail("包内没有 .so")
    else:
        r.fail("包内 .so 数量 = %d，应为 1: %r" % (len(sos), sos))

    so_members = [n for n in files if os.path.basename(n) == SO_BASENAME]

    # ---------------------------------------------------------- 3. 顶层目录
    tops = set()
    root_files = []
    for n in names:
        nn = n.replace("\\", "/")
        if "/" not in nn.rstrip("/"):
            if not nn.endswith("/"):
                root_files.append(nn)
            continue
        tops.add(nn.split("/")[0])
    tops = sorted(tops)
    r.info("顶层目录: %r" % (tops,))

    if len(tops) == 1:
        r.ok("顶层目录唯一: %s/" % tops[0])
        top = tops[0]
        if top.lower() in ALLOWED_TOP:
            r.ok("顶层目录风格合法（沉浸播放 / MusicMod / musicmod 之一）: %s" % top)
        else:
            r.fail("顶层目录风格不合法: %r，允许 %r" % (top, list(ALLOWED_TOP)))
    else:
        r.fail("顶层目录必须唯一，实际 %d 个: %r" % (len(tops), tops))
        top = tops[0] if tops else ""

    if root_files:
        r.warn("包根目录下有散落文件（风格不一致）: %r" % (root_files[:5],))

    # ---------------------------------------------------------- 4. manifest 位置
    manifests = [n for n in files if os.path.basename(n) == "manifest.json"]
    if len(manifests) == 1:
        r.ok("manifest.json 唯一: %s" % manifests[0])
        man_member = manifests[0]
        if top and not man_member.replace("\\", "/").startswith(top + "/"):
            r.fail("manifest.json 不在顶层目录 %s/ 下" % top)
    elif not manifests:
        r.fail("包内没有 manifest.json")
        man_member = None
    else:
        r.fail("manifest.json 数量 = %d，应为 1: %r" % (len(manifests), manifests))
        man_member = manifests[0]

    # ---------------------------------------------------------- 解压到临时目录
    tmp = os.path.join("/tmp", "verify_release_%d" % os.getpid())
    rmtree(tmp)
    os.makedirs(tmp)
    try:
        z.extractall(tmp)
        r.info("已解压到临时目录: " + tmp)

        # ------------------------------------------------------ 5/6. manifest 字段
        man = None
        if man_member:
            try:
                with open(os.path.join(tmp, man_member), "rb") as f:
                    man = json.loads(f.read().decode("utf-8"))
            except Exception as e:
                r.fail("manifest.json 解析失败: %r" % (e,))
            if isinstance(man, dict):
                missing_hard = []
                missing_soft = []
                for k in REQUIRED_FIELDS:
                    if k in man and man[k] not in (None, "", [], {}):
                        continue
                    if k in SOFT_FIELDS and not strict_desc:
                        missing_soft.append(k)
                    else:
                        missing_hard.append(k)
                if missing_hard:
                    r.fail("manifest 缺少必填字段: %r" % (missing_hard,))
                else:
                    r.ok("manifest 必填字段齐全: %s" % ", ".join(REQUIRED_FIELDS))
                if missing_soft:
                    r.warn("manifest 缺字段 %r（preload-native 下非加载必需，"
                           "LeviLauncher 不读；--strict-description 可升级为 FAIL）"
                           % (missing_soft,))

                mv = man.get("version")
                if mv == EXPECT_VERSION:
                    r.ok("manifest.version == %s" % EXPECT_VERSION)
                else:
                    r.fail("manifest.version = %r，应为 %r" % (mv, EXPECT_VERSION))

                entry = man.get("entry")
                if entry:
                    en = entry.replace("\\", "/").lstrip("./")
                    hit = [n for n in files
                           if n.replace("\\", "/").endswith("/" + en) or n == en]
                    if hit:
                        r.ok("manifest.entry 指向的文件存在: %s" % hit[0])
                    else:
                        r.fail("manifest.entry 指向的文件不在包内: %r" % (entry,))
                icon = man.get("icon")
                if icon:
                    ic = icon.replace("\\", "/").lstrip("./")
                    hit = [n for n in files
                           if n.replace("\\", "/").endswith("/" + ic) or n == ic]
                    if hit:
                        r.ok("manifest.icon 指向的文件存在: %s" % hit[0])
                    else:
                        r.warn("manifest.icon 指向的文件不在包内: %r" % (icon,))

                # ---------------------------------------- 9. overwrite_files 回归钉
                if REQUIRE_OVERWRITE_SO:
                    ow = man.get("overwrite_files")
                    if isinstance(ow, list) and SO_BASENAME in ow:
                        r.ok("manifest.overwrite_files 含 %s（导入会替换核心库）"
                             % SO_BASENAME)
                    elif ow is None:
                        r.fail("manifest 缺 overwrite_files —— 启动器导入新包时不会替换 "
                               "%s，表现就是「装了新版但行为没变」" % SO_BASENAME)
                    else:
                        r.fail("manifest.overwrite_files 未包含 %s: %r"
                               % (SO_BASENAME, ow))

                # ---------------------------------------- 10. 字段数回归钉
                nf = len(man)
                if nf >= MIN_MANIFEST_FIELDS:
                    r.ok("manifest 字段数 %d >= %d" % (nf, MIN_MANIFEST_FIELDS))
                else:
                    r.fail("manifest 字段数 %d < %d（疑似 build_manifest 硬编码裁剪）: %r"
                           % (nf, MIN_MANIFEST_FIELDS, sorted(man)))
            elif man is not None:
                r.fail("manifest.json 顶层不是对象: %r" % (type(man).__name__,))

        # ------------------------------------------------------ 8. so md5 / size
        if len(so_members) == 1:
            local = os.path.join(tmp, so_members[0])
            got_md5, got_size = md5_of(local)
            r.info("so 路径: %s" % so_members[0])
            r.info("so md5 : %s" % got_md5)
            r.info("so size: %d" % got_size)
            if got_md5 == EXPECT_MD5:
                r.ok("libmusicmod.so md5 一致")
            else:
                r.fail("libmusicmod.so md5 不一致: 实际 %s / 期望 %s"
                       % (got_md5, EXPECT_MD5))
            if got_size == EXPECT_SIZE:
                r.ok("libmusicmod.so 字节数一致（%d）" % got_size)
            else:
                r.fail("libmusicmod.so 字节数不一致: 实际 %d / 期望 %d"
                       % (got_size, EXPECT_SIZE))
        elif not so_members:
            r.fail("找不到 %s，无法校验 md5" % SO_BASENAME)
        else:
            r.fail("%s 出现 %d 次，无法确定校验对象" % (SO_BASENAME, len(so_members)))
    finally:
        rmtree(tmp)

    # ---------------------------------------------------------- 汇总
    print("-" * 72)
    print("通过 %d 项，失败 %d 项，告警 %d 项"
          % (r.npass, len(r.fails), len(r.warns)))
    if r.fails:
        for i, m in enumerate(r.fails, 1):
            print("  %d) %s" % (i, m))
        print("RESULT: FAIL")
        return 1
    print("RESULT: PASS")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
