## 安装前必读：两套 ABI，选错装上也用不了

本版本提供两套构建，功能完全相同，只有 C++ 运行库 ABI 不同：

| 套 | 文件名标记 | ABI 标记 | 适用宿主 |
|---|---|---|---|
| A | `5802585c` | `ne190000` | preloader 用 LLVM 19 编 |
| B | `LLVM18` | `ne180000` | preloader 用 LLVM 18 编 |

**不要按启动器版本号猜该装哪套。** 实测出现过「同样是 LeviLauncher 1.7.1，一个用户能用、一个不能用」的情况 —— 版本号相同不代表 preloader 的 libc++ 版本相同。

可靠判断方法（需要 root / Shizuku）：

```bash
PID=$(pidof com.mojang.minecraftpe)
P=$(grep libpreloader.so /proc/$PID/maps | head -1 | sed 's/.* //')
strings "$P" | grep -c ne190000   # >0 -> 装 A 套
strings "$P" | grep -c ne180000   # >0 -> 装 B 套
```

或者直接跑附件里的 `self-check.sh`，它会一并打印宿主接口解析结果。

**选错的症状**：包能导入、列表里能看到模组，但进游戏什么都没有；部分情况直接闪退。

**另一种「面板根本不出现」**：logcat 里出现 `界面: module=0 draw=0 ...`，说明宿主 preloader 缺少 `pl::modmenu::registerModule` 等函数，属于启动器版本过旧，换 ABI 包解决不了，需要升级启动器。

---

## 本版改动

### 双 ABI 构建

libc++ 的 ABI tag 由头文件宏 `_LIBCPP_VERSION` 决定，与编译器版本无关。NDK r27c 自带 libc++ 是 `180000`，拷到 proot 内部磁盘后，同一份 clang 18 即可编出 `ne180000`。

- 新增 `cmake/android-arm64-legacy18.cmake`
- `CMakeLists.txt` 的 `ANDROID_SYSROOT_LIB` 改为 `if(NOT DEFINED)` 保护
- `tools/pack_official_format.py` 支持 `MM_BUILD` / `MM_TAG` 环境变量，两套包不会撞名

### 3D 歌词：方向锁定后背面可见

方向锁定开启时面板朝向钉在生成那一刻，而提交侧 `frontOnly = true` 只交正面顶点 —— 绕到背面就是整块空白。现改为方向锁定时补反面顶点。

方向锁定关闭时仍保持单面：billboard 永远正对相机，双面只会把单帧顶点数翻倍到 1.5 万，把 Tessellator 顶到高水位。

**已知局限**：背面看到的是左右镜像。补的是同一组顶点反序提交，几何上就是镜像。

### 恢复准星挤开

4.2.1 的 patch298 用 `cut()` 删掉了 2339 字节的准星挤开段，本次按原文逐字节插回（插回量 2339 字节，与删除量相等）。

行为与 4.2.0 之前一致：只在「跟随玩家」+「超出视野自动拉回」都开启时生效。

### 服务器模式放行判据重做

原先靠「tick 活性」兜底，但主菜单同样在 tick，导致退出世界不暂停。现改用「世界渲染活性」——在 `renderHook` 里 `validPtr(renderer->player)` 通过之后打时间戳：

- 服务器：每帧渲染世界，判据恒真
- 主菜单：不调用 `RenderLevel`，判据恒假

两个需求不再互斥。

### 其他修复

- 字号滑块拖不动：4.2.0 删两行后 `setWorldParamByRatio` 的 switch 仍按旧 7 行，整段映射右移两格
- 退出世界不暂停：tick 兜底导致离开检测永远攒不够两次命中
- 收藏别人歌单恒显示「0 首」：只读 `m_count`，收藏来的歌单用 `count` / `song_count`
- zip 解析越界读：边界检查放在取名之后
- 移除三处向 `/sdcard/Download` 写文件的代码，其中 `QqProvider` 会明文写 `uin` / `gtk` / `p_skey` / `pt4` / `ck_link`

### 打包完整性

此前 `collect()` 只收三类文件，产出的包只有 5 个文件、缺 8.3MB 中文字体和 21 个 UI 资源 —— 别人装上就是中文方块。现已补齐，包内 27 个文件。

`manifest.json` 版本 4.3.7，`overwrite_files` 扩到 28 项，`overwrite_folders` 增加 `fonts` / `ui` / `config`。

---

## 验证数据

```
LLVM 19   md5 5802585c   12,527,856 B   ne190000=274  ne180000=0
LLVM 18   md5 767a62f9    6,496,984 B   ne190000=0    ne180000=276

链接期门禁（两套）  未定义符号 306 个，全部为系统符号
字体门禁            通过
包内条目            27 个（含字体 2 项、UI 20 项）
```

---

## 资产说明

| 文件 | 说明 |
|---|---|
| `ImmersiveMusic-v4.3.7-5802585c.levipack` | A 套，包内目录 `沉浸播放/` |
| `MusicMod-v4.3.7-5802585c.levipack` | A 套，包内目录 `musicmod/` |
| `ImmersiveMusic-v4.3.7-767a62f9-LLVM18.levipack` | B 套，包内目录 `沉浸播放/` |
| `MusicMod-v4.3.7-767a62f9-LLVM18.levipack` | B 套，包内目录 `musicmod/` |
| `ImmersiveMusic-v4.3.7-dual-ABI.zip` | 上面 4 个包 + 导入说明 + 自查脚本 + 完整源码 |
| `self-check.sh` | 安装自查脚本 |

> 资产文件名使用 ASCII（`ImmersiveMusic-` 对应包内目录 `沉浸播放/`，`MusicMod-` 对应 `musicmod/`）。
> gh CLI 上传时会剥离非 ASCII 字符，因此这里不用中文名。

同一套里两个文件名内容完全相同，只有包内目录名不同，**装一个即可**。两套都装会互相覆盖。
