# -*- coding: utf-8 -*-
"""修正 4.3.7 说明的第二节：从「按启动器版本号选包」改成「按 ABI 自检结果选包」。

原因：曾出现「同样是 1.7.1，一个用户能用、一个不能用」的反馈。
版本号不是可靠判据 —— 同一版本号可能来自不同构建渠道，preloader 的 libc++ 版本
也可能不同。唯一可靠的方法是直接读 preloader 里的 ABI 标记。
"""
import io
import sys

P = '/storage/emulated/0/沉静式音乐模组开发/musicmod/docs/导入说明-4.3.7.txt'
s = io.open(P, encoding='utf-8').read()

START = '【二、先选对包'
END = '【三、安装】'

a = s.find(START)
b = s.find(END)
if a < 0 or b < 0 or b <= a:
    print('[FAIL] 锚点未命中 a=%d b=%d' % (a, b))
    sys.exit(1)

NEW = '''【二、先选对包 —— 无法判断时用自检命令，不要靠版本号猜】

本模组有两套构建，功能完全一样，只有 C++ 运行库 ABI 不同：

  A 套（LLVM 19）
     文件名：沉浸播放-v4.3.7-5802585c.levipack
             MusicMod-v4.3.7-5802585c.levipack
     libmusicmod.so 12,527,856 字节，ABI 标记 ne190000

  B 套（LLVM 18）
     文件名：沉浸播放-v4.3.7-767a62f9-LLVM18.levipack
             MusicMod-v4.3.7-767a62f9-LLVM18.levipack
     libmusicmod.so 6,496,984 字节，ABI 标记 ne180000

  *** 不要按启动器版本号判断该装哪套。***
  实测出现过「同样是 1.7.1，一个用户能用、一个不能用」的情况。
  版本号相同不代表 preloader 的 libc++ 版本相同。
  唯一可靠的方法是直接读宿主 preloader 的 ABI 标记。

  自检方法（需要 root 或 Shizuku）：
     1) 先启动一次游戏，进到主菜单（不用进世界）
     2) 执行随包提供的「沉浸播放-自查.sh」，看第 3 项输出
           ne190000 > 0  ->  装 A 套
           ne180000 > 0  ->  装 B 套
     3) 没有提权跑不了脚本时，按「先试 A 套」的顺序试：
        装 A 套进游戏看有没有面板；没有就换 B 套再试一次。

  选错的症状（不是模组坏了，是 ABI 对不上）：
     包能导入、列表里能看到模组，但进游戏什么都没有；部分情况直接闪退。
     换成另一套即可。

  两套包的 manifest、字体、UI 资源完全相同，只有 libmusicmod.so 不同。
  同一个模组装两套会互相覆盖，只装一套。

【二之一、如果你的情况是「面板根本不出现」】

有两种完全不同的原因，用随包的「沉浸播放-自查.sh」第 6 项可以区分：

  情况 1：宿主缺接口
     日志里「界面: module=0 draw=0 ...」——宿主 preloader 没有
     pl::modmenu::registerModule / submitDrawCommands 这些函数。
     这表示启动器版本太旧，模组的 HUD 面板挂不上去。
     处理：升级 LeviLauncher 到最新版。换 ABI 包解决不了这个问题。

  情况 2：ABI 不匹配
     日志里「界面: module=1 draw=1 ...」全是 1，但面板仍然不显示，
     或者进程直接崩了。这表示接口都在，但 C++ 运行库版本对不上。
     处理：换成另一套 ABI 的包。

  情况 3：游戏版本不在支持列表
     manifest 里没写你的版本，启动器会直接不加载这个模组。
     处理：看【三】第 2 条，确认版本号。

  自查脚本会把这些一次性打印出来，出问题请把它完整的输出发出来。

'''

s = s[:a] + NEW + s[b:]
io.open(P, 'w', encoding='utf-8').write(s)
print('[OK] 第二节已重写')
print('    新第二节长度 %d 字符' % len(NEW))
print('    文件总行数 %d' % (s.count('\n') + 1))