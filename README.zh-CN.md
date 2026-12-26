# 沉浸播放 6.7.41

[English](README.md) · **简体中文**

沉浸播放是面向 LeviLauncher / Minecraft Bedrock Android arm64 的原生音乐播放模组。UI 为原生 Android View（「夜航电台」风格，不使用 HTML / WebView），C++ 宿主、Java 后端与 UI 源码全部随仓库提供，安装包零运行时下载。

> 📺 功能演示视频：[点击观看](https://www.bilibili.com/video/BV1CtUJzvEBh/)
> 反馈 Bug / 功能建议：请走 [GitHub Issues](https://github.com/immersive-music/immersive-music/issues/new/choose)（实在无法使用 GitHub 时再到 QQ 群反馈）。

> **验证状态（请先读这一段）**
> - 6.7.39 → 6.7.41 的封面修复、面板显隐门控、今日歌单累积/续接/定位等修复，已由维护者在真机（Minecraft_1.26.71.1）测试确认通过。
> - **【未实机验证】手柄输入**：代码已实现，但维护者没有手柄设备，尚未实机测试。
> - **【未实机验证】跨天 0 点自动整份刷新**：逻辑已实现，未专门做过跨零点挂机验证。
> - Spotify / YouTube Music 及酷狗等第三方接口可能随官方策略变化，详见文末「已知限制与未验证项」。

---

## 音频源

| 索引 | 源 | 登录方式 | 备注 |
|---|---|---|---|
| 0 | 酷狗概念版 | 扫码 / 网页登录 | 含 4 档私人 FM（红心 / 探索 / 小众 / 电台） |
| 1 | 酷狗音乐 | 扫码登录 | 推荐页：每日推荐 / 猜你喜欢 / 热歌榜 |
| 2 | 网易云音乐 | 网页登录 | 推荐页：每日推荐 / 猜你喜欢 / 热歌榜 |
| 3 | 本地音乐 | 无需登录 | `/Music`、`/Download` + 自选 SAF 目录 |
| 4 | QQ 音乐 | 网页登录 | 推荐页：每日推荐 / 猜你喜欢 / 热歌榜 |
| 5 | Spotify | 内置 WebView（Google 账号） | 搜索 / 推荐 / 收藏 / 播放（含 pathfinder GraphQL） |
| 6 | YouTube Music | 内置 WebView（Google 账号） | 搜索 / 推荐 / 收藏 / 播放（VISIONOS 客户端免 PO token） |

- 账号管理：登录 / 重新登录 / 退出 / 刷新资料；酷狗概念版每日签到（24h VIP）；Cookie 有效期仅有证据时显示，否则显示「到期时间：未提供」。
- 账号备份：导入 / 导出明文 JSON（逐源预览、勾选、覆盖；仅导出已登录且通过校验的字段）；诊断日志打包 zip（已知凭据串替换为 ***，但仍可能含接口响应片段，请勿公开传播）。
- 切源不断播：只切换浏览的音乐库，当前播放队列与播放器保持不动。

## 推荐页与「今日歌单」（6.7.x 重点）

- 推荐页固定子页签：
  - 酷狗概念版：**红心 / 探索 / 小众 / 电台**（4 档私人 FM）
  - 其他在线源：**每日推荐 / 猜你喜欢 / 热歌榜**
- 分栏左侧「**更多**」按钮：展开列出当前源的推荐歌单（含简介副标题）；选中的歌单会**提到顶部页签最前并置顶**；每个源同时只保留 1 个置顶歌单（选新顶旧）；**点任一固定档（红心/探索/小众/电台 或 每日推荐/猜你喜欢/热歌榜）→ 置顶页签立即关闭**；跨天整份刷新时也会清掉置顶。
- **今日歌单累积（按「源 + 页签身份」独立保存）**：
  - 当天内每次刷新（切页签 / 切源 / 重新进入 / 底部自动续接）拉到的新歌，按 locator 去重后**接在已有列表后面**，并立即写入本地 `todaylist_<源>_<身份键>.txt`（含封面 URL）。
  - 关闭游戏重新进：**停在退出时的音源、主页面和子页签**，不自动切换；正在播放的歌如果就在当前今日歌单里，会高亮并自动滚到可视区。
  - 加载失败**不会清空**本地已存的今日歌单；只有未命中本地歌单时才显示加载骨架。
  - 本地歌单不会被后台推荐请求覆盖（在搜索 / 收藏 / 我的页时，后台返回只写缓存不冲屏幕）。
- **自动续接**：推荐列表播完（顺序 / 列表循环）时自动拉取下一批推荐（「猜你喜欢」兜底）追加到播放队列尾部并继续播放；**续接出来的新歌同样写入今日歌单缓存**，保证播放队列和页面歌单一致、重启后能找到并定位。
- **跨天整份刷新**：跨天后清空当天缓存与置顶，重新拉取新一天的整份推荐歌单；来自推荐列表的播放队列跨天作废（非推荐来源如搜索 / 手动歌单 / 本地不按日期作废）。

## 播放与队列

- 播放模式：顺序播放 / 随机播放 / 单曲循环 / 列表循环。
- 播放队列持久化（`queue.txt`，Q3 格式，兼容 Q1/Q2）：记录来源、当前曲目与进度，重启游戏恢复并续播到上次位置。
- 播放列表滑层：展示当前队列并高亮正在播放的曲目；命名队列支持创建 / 重命名 / 删除 / 加歌等。
- 上一首 / 下一首：播放超过 3 秒时「上一首」回本曲开头，3 秒内跳到上一曲。
- 本地音乐：异步扫描（`/Music`、`/Download` 与自选 SAF 目录）、存储权限申请、ID3v2 标签（标题 / 歌手 / 歌词）读取、本地目录管理页（查看 / 添加 / 移除）。
- 预缓存下一首（0–10 首，默认 2，0 即关闭）；离开世界继续播放 / 进入世界自动播放。
- 封面：内存缓存 + 本地封面文件缓存（`covers/`，MD5 命名）；封面 URL 缺失时回查歌曲详情；可关开关（设置 → 播放 → 「显示歌曲封面」，关闭后封面位显示首字母）。

## 歌词

- 2D 歌词页：整段 / 逐字歌词、翻译、罗马音开关；纯文本歌词与无时间戳歌词的处理；LRC 解析容错。
- 3D 世界歌词：在世界内渲染（逐像素覆盖率几何 + 发光 / 穿墙 / 跟随 / 地面 / 弹出与消失动效预设）；字体支持内置「霞鹜文楷」/ 系统字体 / 导入字体；分辨率自适应；可选 3D 歌词方案。
- 歌词优先级：网易云逐字（yrc，转换为增强格式）→ 整段 LRC → lrclib → YouTube Music 纯文本（纯文本不参与逐字计时）。
- 平台翻译 / 罗马音独立开关，2D 歌词页随可见副行动态计算行高。

## 界面、面板与悬浮歌词

- 原生 Android View UI（LegacyLayout / ComponentFactory / Canvas 自绘），支持大面板、中面板、小面板、胶囊（Circle）及「极简小面板」等形态；切歌提示胶囊条（CircleNotify）。
- 面板可拖动、位置记忆、贴边、透明度、面板配色（Monet / 手动 / 预设）、主题取色、字体大小与字体选择。
- 左栏主页面：**搜索 / 发现 / 收藏 / 我的**；退出时停留的主页面、音源与推荐子页签会在下次进入时恢复（不因正在播放的曲目自动切源/切页）。
- 界面门控（6.7.40）：同时开启「离开世界继续播放」与「打开容器 / 暂停页隐藏面板」时，**仅 Esc 暂停页不隐藏**，容器 / 聊天 / 设置等界面正常隐藏。
- 悬浮歌词：可拖动、字号 16–40sp、字体（默认 / 衬线 / 等宽 / 导入）、翻译 / 罗马音、位置与透明度设置。
- 中文 / 英文双语界面（设置 → 界面 → 语言）。
- 设置页按分组：界面与面板 / 播放 / 发现 / 3D 歌词 / 悬浮歌词 / 歌词 / 透明度 / 本地目录 / 账号管理等；所有新增开关均已归入对应分组并补齐中英文词条。

## 收藏

- 各源账号级收藏（写入后回读确认，网络成功 ≠ 业务成功，未确认会提示，不伪造成功状态）：
  - 酷狗概念版 / 酷狗：数字 `listid` 收藏集，翻页拉取（上限 3000 首）
  - 网易云：自建歌单写入（过滤订阅歌单）
  - QQ 音乐：官方签名请求，只支持「我喜欢」
  - Spotify：`/v1/me/tracks` / pathfinder GraphQL
  - YouTube Music：`like/like`、`like/removelike`（target 对象）
- 收藏位置选择：每个源可指定要收藏到的歌单并持久化，候选歌单动态拉取并高亮当前项。
- 行内爱心状态批量刷新（同源 30 秒 TTL）+ 本地乐观状态保护（120 秒内以本地为准，避免服务器快照晚到把爱心刷回空心）。

## 手柄（【未实机验证】）

支持 Android 标准 `KeyEvent` / `MotionEvent`，不区分 XInput、DualShock / DualSense 与通用蓝牙手柄：

| 输入 | 操作 |
|---|---|
| 方向键 / 左摇杆 | 移动当前列表选择 |
| A / 中键 | 确认 / 打开目录 / 播放 |
| B / Back | 返回 / 关闭当前层 |
| X / Y | 上一首 / 下一首 |
| L1 / R1 | 切换音源 |
| L2 / R2 | 音量减 / 加 |
| Start | 播放 / 暂停 |
| Select | 打开播放列表 |
| Mode / R3 | 切换推荐子页签 |
| 右摇杆左右 | 快退 / 快进 5 秒 |
| 右摇杆上下 | 调整音量 |
| 左摇杆阈值 | 进入 `0.58`，释放 `0.32`，重复间隔 `120ms` |

手柄焦点为 UI 状态选择，不抢 Android View 焦点；触屏、键盘、系统返回与搜索输入框不走手柄路径。

## 账号与数据

数据目录（6.7.41 起由启动器传入的模组目录决定）：

`/storage/emulated/0/Android/media/org.levimc.launcher/minecraft/<版本目录>/mods/<模组目录>/data/`

- 账号与配置为本地明文存储（不上传）。
- 今日歌单缓存：`todaylist_<源>_<身份键>.txt`（身份键 `t0..t3` 或 `pin<md5前8>`；L3 格式，含封面 URL；跨天读取时按日期作废）。
- 播放队列：`queue.txt`（Q3 格式，含来源页签身份键 `sPlayRecKey` / 置顶 id）。
- 日志：`data/` 下有 `fav.log`、`world_mesh.log`、`world_mesh2.log`；模组目录下有 `sp_login.log`（另有 `ui_action.log`，当前代码写在 `/storage/emulated/0/Download/ui_action.log`）；封面缓存图片在 `covers/`。
- 诊断日志导出：入口「我的 → 账号管理 → 导出诊断日志 zip」，经系统文件选择器保存为 `沉浸播放-日志.zip`（打包存在的 `fav.log`、`world_mesh.log`、`world_mesh2.log`、`sp_login.log`、`ui_action.log`，单个文件最多读取 4,000,000 字节，另含 `README.txt`）；已知凭据串会替换为 `***`，但仍可能包含接口响应片段，请勿公开传播。
- 账号导出：只导出已登录且通过校验的字段（含明文凭据，注意保管）。

## 构建与打包

依赖：JDK 17、Android SDK `android.jar`、R8/D8（`d8.jar`）、Android NDK sysroot（仅在需要重编 C++ 时）、Python 3（`gen_icon_paths.py`）。

```sh
# 环境变量示例
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk
export D8_JAR=/path/to/android-sdk/build-tools/36.0.0/lib/d8.jar
export ANDROID_JAR=/path/to/android-sdk/platforms/android-36/android.jar
export SYSROOT=/path/to/ndk/sysroot      # 仅重编 C++ 时需要（也支持 NDK_SYSROOT）

sh tools/build_ui_dex.sh   # 编译 ui_shell/java -> assets/ui.dex + deps/ui-classes.jar
sh build.sh                # 全量：UI + Java 后端 + C++ libmusicmod.so -> dist/
sh package.sh              # 打包 -> dist/沉浸播放-<version>.levipack
```

- 版本号需同步三处：`package.sh` 的 `VERSION=`、`mod/manifest.json` 的 `version`、`Backend.java` 的 `SELFTEST <ver> start`。
- 本机若没有可用的 arm64 NDK sysroot，可只重编 Java UI/后端并复用已有的 `dist/libmusicmod.so`（C++ 未改动时）。
- 安装包：`dist/沉浸播放-<version>.levipack`（含 `manifest.json`、`icon.png`、`config/`、`fonts/`、`classes.dex`、`ui.dex`、`libmusicmod.so`）。

## 目录结构

```text
src/host.cpp, JavaBridge.*             C++ 宿主：加载 dex、JNI 回调、Activity 探测
src/WorldMesh.cpp/.hpp                 3D 世界歌词渲染与版本签名
src/FontPick.cpp/.hpp                  3D 字体选择/回退
src/java/com/immersive/rewrite/
  Backend.java                         后端：音源/推荐/今日歌单/播放/歌词/收藏/账号
  MusicHttp.java                       网络公共实现
  AccountStore.java                    账号凭据存取
  World.java                           3D native 桥
src/java/org/json/                     org.json 编译桩（运行期由 Android 提供）
ui_shell/java/com/immersive/music/ui/  原生 UI 源码（UiShell/LegacyLayout/ComponentFactory 等）
ui_shell/stubs/                        Material 编译桩
mod/manifest.json, mod/icon.png, mod/config/, mod/fonts/   模组元数据与内置字体
assets/ui.dex, deps/ui-classes.jar     由 ui_shell/java 生成的 UI dex / class（构建时刷新）
deps/                                  fmt、preloader 头文件、androidx-webkit.jar
tools/build_ui_dex.sh                  编译 UI 源码 -> assets/ui.dex + deps/ui-classes.jar
tools/gen_icon_paths.py                由 icons 源生成 IconPaths.java
docs/PUBLIC-ARCHITECTURE.md            公开架构说明
build.sh, package.sh                   构建与打包脚本
```

## 6.7.x 主要更新（相对 6.6.4）

- 6.7.0–6.7.10：推荐页签横向滑动；各源补「推荐歌单」页签；歌单上限拉高（Spotify 2000 / 网易云 1000 / QQ 1000 / 酷狗 3000 / YouTube 2000）；收藏位置修复与自检输出；播放模式图标对调与恢复列表循环。
- 6.7.11–6.7.26：酷狗概念版 4 档私人 FM 接入（红心 / 探索 / 小众 / 电台）；全歌源加「更多」按钮；置顶歌单（每源仅 1 个，选新顶旧、点固定档关闭）；「更多」展开/收起滚动位置记忆。
- 6.7.27–6.7.36：Spotify home 修复、酷狗收藏歌单打开修复、「更多」滚动位置、3D 歌词字糊修复、账号 JSON 导入导出 + 诊断日志打包、封面内存缓存 `CoverArt`、本地目录管理页、手柄支持。
- 6.7.37–6.7.38：置顶歌单页签跑马灯自绘修复；修复置顶/红心缓存串歌（`recTabKey` 身份键）；修复所有源不加载封面；新增「显示歌曲封面」开关。
- **6.7.39**：封面修复（本地封面缓存优先 + 酷狗/QQ 封面回查兜底 + 原子写文件 + `todaylist` 升 L3 存封面 URL）；补上 `libmusicmod.so` 部署拷贝。
- **6.7.40**：界面门控修正——同时开启「离开世界继续播放」与「打开容器/暂停页隐藏面板」时，只有 Esc 暂停页不隐藏，容器 UI 等仍正常隐藏。
- **6.7.41**：今日歌单累积落盘重构（每源每页签独立内存主表 + 去重追加 + 原子写盘）；底部自动续接的新歌同步写入今日歌单；`queue.txt` 升 Q3 记录页签身份键，所有推荐队列跨天统一作废；修复重挂 UI 重跑初始化冲掉播放队列；修复后台推荐请求覆盖搜索/收藏页；恢复每 60 秒跨天整份刷新；恢复退出时的主页面/音源/子页签；正在播的歌在今日歌单里时进游戏自动高亮并滚到可见；修复「更多」错用酷狗歌单的问题。

## 已知限制与未验证项

- **【未实机验证】手柄输入**：无手柄设备，未实测。
- **【未实机验证】跨天 0 点自动刷新**：逻辑已实现，未专门验证跨零点自动切换。
- Spotify：Web API 的 Web Player token 存在限流（429）风险；部分功能依赖 pathfinder GraphQL 与账号区域，可能受官方策略影响。
- YouTube Music：使用 VISIONOS 等客户端取流，接口变动可能导致取流失败；歌词只有纯文本时不显示 3D 歌词。
- 酷狗概念版私人 FM、酷狗收藏等依赖非公开接口，上游变动可能导致部分功能失效。
- 本地音乐仅扫描本机目录，不支持云端同步。
- 6.7.1/6.7.2 的歌单上限（2000 首）与翻页逻辑只在自检中验证过曲目数，未做过超大歌单实机回归。

## 许可

本项目按 **GNU General Public License v3.0（GPL-3.0）** 发布，完整文本见 `COPYING`；第三方内容（字体 OFL、SPDX 标记文件、`deps/` 依赖）按各自许可处理，详见 `LICENSE-STATUS.md`。
