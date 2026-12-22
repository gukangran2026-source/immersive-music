#!/system/bin/sh
# 沉浸播放 安装自查脚本
# 用法：把这个文件放到手机上，用 MT管理器 / Termux / 任何终端 app 执行：
#   sh 自查.sh
# 需要 root 或 Shizuku 提权才能读 /proc 和 dumpsys。
# 没有提权也能跑，但第 3、6 项会读不到。

echo "===== 1. 启动器版本 ====="
dumpsys package org.levimc.launcher 2>/dev/null | grep -E "versionName|versionCode"

echo ""
echo "===== 2. 游戏进程 ====="
PID=$(pidof com.mojang.minecraftpe 2>/dev/null)
if [ -z "$PID" ]; then
  echo "游戏没在运行。请先启动一次游戏（进到主菜单即可），再跑这个脚本。"
else
  echo "pid = $PID"
fi

echo ""
echo "===== 3. 宿主 preloader 的 ABI（决定性） ====="
if [ -n "$PID" ]; then
  P=$(grep "libpreloader.so" /proc/$PID/maps 2>/dev/null | head -1 | sed "s/.* //")
  echo "preloader = $P"
  if [ -n "$P" ] && [ -f "$P" ]; then
    N19=$(strings "$P" 2>/dev/null | grep -c ne190000)
    N18=$(strings "$P" 2>/dev/null | grep -c ne180000)
    echo "  ne190000 = $N19"
    echo "  ne180000 = $N18"
    if [ "$N19" -gt 0 ] 2>/dev/null; then
      echo "  => 宿主是 LLVM 19。请装文件名带 5802585c 的那套包。"
    elif [ "$N18" -gt 0 ] 2>/dev/null; then
      echo "  => 宿主是 LLVM 18。请装文件名带 LLVM18 的那套包。"
    else
      echo "  => 两个都数不到，可能是权限不足读不了这个文件。"
    fi
  fi
fi

echo ""
echo "===== 4. 已安装的模组文件 ====="
ls -l /storage/emulated/0/Android/media/org.levimc.launcher/minecraft/*/mods/*/libmusicmod.so 2>/dev/null
if [ $? -ne 0 ]; then
  echo "一个都没找到。说明模组没装进去，或者装到了别的目录。"
fi

echo ""
echo "===== 5. 模组本身的 ABI ====="
for F in /storage/emulated/0/Android/media/org.levimc.launcher/minecraft/*/mods/*/libmusicmod.so; do
  [ -f "$F" ] || continue
  echo "$F"
  echo "  字节数 = $(stat -c %s "$F" 2>/dev/null)"
  echo "  ne190000 = $(strings "$F" 2>/dev/null | grep -c ne190000)"
  echo "  ne180000 = $(strings "$F" 2>/dev/null | grep -c ne180000)"
done

echo ""
echo "===== 6. 宿主接口解析结果（决定性） ====="
echo "下面这行 8 个数字全为 1 才算正常。module=0 或 draw=0 表示宿主缺接口，面板注册不上。"
logcat -d -s MusicMod 2>/dev/null | grep "界面: module=" | tail -3

echo ""
echo "===== 7. 最近报错 ====="
logcat -d -s MusicMod 2>/dev/null | tail -20

echo ""
echo "===== 8. 游戏版本目录 ====="
ls -1 /storage/emulated/0/Android/media/org.levimc.launcher/minecraft/ 2>/dev/null

echo ""
echo "===== 完 ====="
