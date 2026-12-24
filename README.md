# 沉浸播放 6.6.4

沉浸播放是面向 LeviLauncher / Minecraft Bedrock Android arm64 的音乐播放模组。`6.6.4` 是首个公开版；此前版本均为内部构建。

## 功能

- QQ 音乐、网易云音乐、酷狗概念版、酷狗和本地音乐。
- 在线收藏写入后回读确认，收藏失败不伪造成功状态。
- 本地目录添加、刷新、返回、改名、置顶、移除和异步扫描。
- MP3/FLAC/M4A/OGG/Opus 等常见标签和内嵌歌词读取。
- 2D 歌词、3D 歌词、播放队列、主题取色、字体导入和悬浮歌词。
- 账号 JSON 导入/导出、诊断日志导出和已知登录期限提醒。
- 封面只使用有限内存缓存，不写入封面图片文件。

## 手柄

支持 Android 标准输入事件，因此不按厂商名称区分 XInput、DualShock/DualSense 和通用蓝牙手柄。

| 输入 | 操作 |
|---|---|
| 方向键 / 左摇杆 | 移动当前列表选择 |
| A / 中键 | 确认、打开目录或播放歌曲 |
| B / Back | 返回或关闭当前层 |
| X / Y | 上一首 / 下一首 |
| L1 / R1 | 切换音源 |
| L2 / R2 | 音量减 / 加 |
| Start | 播放 / 暂停 |
| Select | 打开播放队列 |
| Mode / R3 | 切换当前发现页子页签 |
| 右摇杆左右 | 快退 / 快进 5 秒 |
| 右摇杆上下 | 调整音量 |
| 左摇杆阈值 | 进入 `0.58`，释放 `0.32`，重复间隔 `120ms` |

手柄焦点是 UI 状态选择，不抢 Android View 焦点；键盘、触屏、系统返回和搜索输入框不走手柄路径。

## 账号与数据

所有模组数据位于：

`/storage/emulated/0/Android/media/org.levimc.launcher/沉浸播放/data/`

- 账号和配置使用明文 UTF-8 JSON。
- 我的 → 账号管理 → 导入账号文件：逐音源预览、勾选和覆盖；取消或校验失败不改变现有账号。
- 我的 → 账号管理 → 导出账号文件（明文）：只导出已登录且通过校验的字段。
- 我的 → 账号管理 → 导出诊断日志：不包含 Cookie、令牌或网络响应正文。
- Cookie 没有服务端有效期证据时显示“到期时间：未提供”，不推算日期。
- `music.log`、`fav.log`、`world_mesh.log` 在上述目录保存；封面不写入该目录。

## 构建

需要 JDK、Android SDK `android.jar`、R8/D8、Android NDK sysroot、Clang 和 Python 3。

```sh
sh tools/release_ui.sh
```

构建脚本会编译 UI DEX、Java 后端、ARM64 原生库，执行 ELF/DEX/API/包白名单校验，并生成：

- `dist/沉浸播放-6.6.4.levipack`
- `dist/沉浸播放-6.6.4-src.tar.gz`

单独生成公开源码包：

```sh
sh source-package.sh
```

源码包只包含源码、必要依赖、构建脚本、当前文档和第三方许可文件；不包含 `build/`、`dist/`、`产出/`、`历史/`、`backup/`、账号、日志、音频样本、生成 DEX/so 和旧安装包。

## 架构

见 `docs/PUBLIC-ARCHITECTURE.md`。

## 许可状态

本仓库没有声明统一的项目级许可证。源码中的 SPDX 标记和 `mod/fonts/OFL.txt` 只适用于各自文件或字体。公开发布前请按实际版权归属补充项目级许可证和第三方来源说明。
