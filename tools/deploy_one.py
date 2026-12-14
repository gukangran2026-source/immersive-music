# -*- coding: utf-8 -*-
# 部署模组到指定实例，并确保 mods_config.json 里注册为 enabled。
#
# 为什么必须注册：LeviLauncher 只加载 mods_config.json 里 enabled=true
# 的目录。新实例的配置是 []，光把文件拷进去不会生效，
# 模组列表里也看不到 —— 会被误判成"部署失败"。
#
# 用法：python3 tools/deploy_one.py 1.26.70.26
import json
import os
import shutil
import sys

S = "/storage/emulated/0/沉静式音乐模组开发/musicmod"
B = "/storage/emulated/0/Android/media/org.levimc.launcher/minecraft"
MOD_NAME = "MusicMod"
# 不同实例的模组目录名不统一：62.1 是 MusicMod，60.4 是沉浸播放。
# 宿主把「目录名」当作 owning lifecycle mod，与 moduleId 比对，
# 不一致就直接 "模块注册失败"。所以部署前必须先认出该实例用哪个名字。
NAME_CANDIDATES = ("MusicMod", "沉浸播放")


def pick_mod_dir(inst):
    """选出该实例原本使用的模组目录名。
    不能按候选顺序取：60.4 上原本是「沉浸播放」，而部署脚本误建过
    一个 MusicMod，按顺序取会选错。用创建时间最早的为准。
    """
    mods = os.path.join(inst, "mods")
    best = None
    best_t = None
    if os.path.isdir(mods):
        for name in NAME_CANDIDATES:
            p = os.path.join(mods, name)
            if not os.path.isdir(p):
                continue
            try:
                t = os.path.getmtime(p)
            except OSError:
                t = 0.0
            if best_t is None or t < best_t:
                best_t = t
                best = name
    return best if best is not None else NAME_CANDIDATES[0]


def main():
    if len(sys.argv) < 2:
        print("用法: python3 tools/deploy_one.py <实例目录名>")
        return 1
    name = sys.argv[1]
    inst = os.path.join(B, name)
    if not os.path.isdir(inst):
        print("实例不存在: %s" % inst)
        return 1

    mod_name = pick_mod_dir(inst)
    dst = os.path.join(inst, "mods", mod_name)
    os.makedirs(os.path.join(dst, "data", "ui"), exist_ok=True)
    os.makedirs(os.path.join(dst, "data", "fonts"), exist_ok=True)

    files = [
        ("build/final/libmusicmod.so", "libmusicmod.so"),
        ("mod/manifest.json", "manifest.json"),
        ("build/final/runtime.zip", "runtime.zip"),
    ]
    for src, dstname in files:
        p = os.path.join(S, src)
        if not os.path.isfile(p) or os.path.getsize(p) == 0:
            print("构建产物缺失: %s" % p)
            return 1
        shutil.copy2(p, os.path.join(dst, dstname))

    ui_dir = os.path.join(S, "mod", "ui")
    n_rgba = 0
    if os.path.isdir(ui_dir):
        for f in os.listdir(ui_dir):
            if f.endswith(".rgba"):
                shutil.copy2(os.path.join(ui_dir, f),
                             os.path.join(dst, "data", "ui", f))
                n_rgba += 1

    font = os.path.join(S, "mod", "fonts", "MiSans-Regular.ttf")
    if os.path.isfile(font):
        shutil.copy2(font, os.path.join(dst, "data", "fonts",
                                        "MiSans-Regular.ttf"))

    # config/：宿主读 config.schema.json 渲染出可编辑配置项，
    # config.json 存实际值。不拷贝这一层，启动器里的「语言」根本不会出现。
    cfg_src = os.path.join(S, "mod", "config")
    if os.path.isdir(cfg_src):
        cfg_dst = os.path.join(dst, "config")
        os.makedirs(cfg_dst, exist_ok=True)
        for f in os.listdir(cfg_src):
            if not f.endswith(".json"):
                continue
            tgt = os.path.join(cfg_dst, f)
            # config.json 已存在就保留，避免覆盖玩家在启动器里改过的值。
            if f == "config.json" and os.path.isfile(tgt):
                continue
            shutil.copy2(os.path.join(cfg_src, f), tgt)
    icon_src = os.path.join(B, "Minecraft_1.26.62.1", "mods", MOD_NAME,
                            "icon.png")
    icon_dst = os.path.join(dst, "icon.png")
    if not os.path.isfile(icon_dst) and os.path.isfile(icon_src):
        shutil.copy2(icon_src, icon_dst)

    # 注册到 mods_config.json
    cfg_path = os.path.join(inst, "mods", "mods_config.json")
    entries = []
    if os.path.isfile(cfg_path):
        try:
            with open(cfg_path, encoding="utf-8") as f:
                entries = json.load(f)
            if not isinstance(entries, list):
                entries = []
        except Exception:                 # noqa: BLE001
            entries = []
    found = False
    for e in entries:
        if isinstance(e, dict) and e.get("name") == mod_name:
            e["enabled"] = True
            found = True
    if not found:
        entries.append({"name": mod_name, "enabled": True,
                        "order": len(entries)})
    # 另一个候选名的条目一律去掉，避免同一份模组被登记两次
    entries = [e for e in entries
               if not (isinstance(e, dict) and e.get("name") in NAME_CANDIDATES
                       and e.get("name") != mod_name)]
    with open(cfg_path, "w", encoding="utf-8") as f:
        json.dump(entries, f, ensure_ascii=False)

    # 清掉多余的重复目录：两个目录都启用会让宿主加载两份模组互相冲突
    for other in NAME_CANDIDATES:
        if other != mod_name:
            p = os.path.join(inst, "mods", other)
            if os.path.isdir(p):
                shutil.rmtree(p, ignore_errors=True)

    so_size = os.path.getsize(os.path.join(dst, "libmusicmod.so"))
    print("已部署 %s: so=%.1fMB rgba=%d 注册=%d 项"
          % (name, so_size / 1048576.0, n_rgba, len(entries)))
    return 0


sys.exit(main())