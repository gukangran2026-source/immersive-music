# 沉浸播放 6.7.48

[English](README.md) · **简体中文**

沉浸播放是面向 LeviLauncher / Minecraft Bedrock Android arm64 的原生音乐播放模组。UI 为原生 Android View（「夜航电台」风格，不使用 HTML / WebView），C++ 宿主、Java 后端与 UI 源码全部随仓库提供，安装包零运行时下载。

> 💬 **官方 QQ 交流群：534396761** —— 欢迎加群一起聊音乐、反馈问题、交流使用心得与获取最新动态！
>
> 📺 功能演示视频：[点击观看](https://www.bilibili.com/video/BV1CtUJzvEBh/) ｜ 💬 QQ 群：**534396761**
>
> 反馈 Bug / 功能建议：欢迎直接加 **QQ 群 534396761** 讨论反馈，或通过 [GitHub Issues](https://github.com/immersive-music/immersive-music/issues/new/choose) 提交。

> **验证状态（请先读这一段）**
> - 6.7.39 → 6.7.41 的封面修复、面板显隐门控、今日歌单累积/续接/定位，以及 6.7.48 的 **Spotify 选曲匹配 + 原唱下载播放 + 歌词对齐**，已由维护者在真机（Minecraft_1.26.71.1）实测确认可用。
> - **【部分实机确认】各源「收藏位置」与爱心回读**：酷狗自选歌单（`listid=3`「我的」）和 Spotify 自选歌单（`1xgROZ9HhGfnwjEt91omlo`）写入+回读成功已在日志确认；QQ、网易云、酷狗普通歌单及 YouTube Music 自建歌单作为自选收藏位置的端到端写入结果，尚未获维护者明确实测反馈（候选拉取与代码路径已实现）。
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
- 歌词优先级（酷狗 / QQ / 网易云等原生源不变）：网易云逐字（yrc 转增强格式）→ 逐行 LRC → lrclib；**Spotify（源 5）与 YouTube Music（源 6）在 6.7.48 改为先走 `lrclibSearchLyric`（LRCLIB `/api/search` 筛选，同步歌词优先，但也会返回 `plainLyrics` 纯文本），再 `neLyricMatched`（网易云筛选），最后退 `ytLyric` 纯文本（Spotify 用匹配到的同一个 YouTube `m.vid` 查，纯文本不带机翻）**。参考时长过滤只在源 5（Spotify）传入，源 6（YT）传 0 即不按时长卡。纯文本只做整段显示（主歌词页不高亮、不自动滚动、不显示 3D 歌词），不再均分时间轴冒充逐句。
- 平台翻译 / 罗马音独立开关，2D 歌词页随可见副行动态计算行高。

## 界面、面板与悬浮歌词

- 原生 Android View UI（LegacyLayout / ComponentFactory / Canvas 自绘），支持大面板、中面板、小面板、胶囊（Circle）及「极简小面板」等形态；切歌提示胶囊条（CircleNotify）。
- 面板可拖动、位置记忆、贴边、透明度、面板配色（Monet / 手动 / 预设）、主题取色、字体大小与字体选择。
- 左栏主页面：**搜索 / 发现 / 收藏 / 我的**；退出时停留的主页面、音源与推荐子页签会在下次进入时恢复（不因正在播放的曲目自动切源/切页）。
- 界面门控（6.7.40）：同时开启「离开世界继续播放」与「打开容器 / 暂停页隐藏面板」时，**仅 Esc 暂停页不隐藏**，容器 / 聊天 / 设置等界面正常隐藏。
- 悬浮歌词：可拖动、字号 16–40sp、字体（默认 / 衬线 / 等宽 / 导入）、翻译 / 罗马音、位置与透明度设置。
- 中文 / 英文双语界面（设置 → 界面 → 语言）。
- 设置页按分组：界面与面板 / 播放 / 发现 / 3D 歌词 / 悬浮歌词 / 歌词 / 透明度 / 本地目录 / 账号管理等；所有新增开关均已归入对应分组并补齐中英文词条。

## 收藏与收藏位置（6.7.48 更新）

- 账号真实写入 + 回读确认（HTTP 2xx 不等于业务成功；乐观显示后若回读未确认到则收回爱心，绝不伪造成功）：
  - 酷狗概念版 / 酷狗音乐：数字 `listid` 歌单写入与分页曲目查询（`kgNumericListId` 把 `collection_...` gid 转成数字 `listid`）。
  - 网易云音乐：默认「我喜欢的音乐」或自选自建歌单统一走 `playlist/manipulate/tracks`（`op=add/del`，带 `__csrf`），回读查同一 `pid`。
  - QQ 音乐：默认「我喜欢」（`dirId=201, tid=0`）用 `IsSongFanByMid` 快查；自选自建歌单走 `music.musicasset.PlaylistDetailWrite`（`AddSonglist`/`DelSonglist`，`dirId`+`tid`+`bFmtUtf8:true`，失败再退旧签名通道），回读查目标歌单曲目集合。
  - Spotify：默认喜欢位置（`collection`）走 pathfinder `addToLibrary`/`removeFromLibrary`；自选歌单走 `addToPlaylist`/`removeFromPlaylist`。
  - YouTube Music：默认喜欢（`VLLM`）走 `like/like`、`like/removelike`；自选可编辑自建歌单走 `browse/edit_playlist`（`ACTION_ADD_VIDEO` / 先查 `setVideoId` 再 `ACTION_REMOVE_VIDEO`），仅列出卡片带 `playlistEditorEndpoint` 的可写歌单。
- 收藏位置候选规则：每次点开实时拉取该源**有写权限的自建歌单**（过滤订阅/他人歌单、过滤默认项防重复），**第 0 项唯一为默认喜欢**（QQ `201`、Spotify `collection`、YT `VLLM`、网易云/酷狗各自真实默认 `listid/pid`，名称与服务端真实名称对齐，如 YouTube 显示服务端真实名「赞过的音乐」）。
- 换收藏位置**纯本地立即生效并持久化**（prefs 键 `ui_favtarget_<src>`），**只能成功、绝不自动回退**：写歌失败只收回乐观爱心并提示，绝不篡改用户已选的位置。
- 爱心规则 A：行内爱心、单曲查询、批量 `refreshFavSet`、写入与回读全部对齐**同一个目标收藏位置歌单**；切换位置立即清空旧位置的爱心缓存与 120s 本地保护标记，并单独回查当前播放曲在新歌单里的状态。
- 「收藏」（我的页 `tab==3`）歌单列表只显示用户真实收藏/自建的歌单，不再混入推荐歌单。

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

## 版本变更对照：正式版 v6.7.41 → v6.7.48（供团队同步）

> 说明：本节**只对比 GitHub 上一个正式发行版 `v6.7.41`** 与当前正式版 `6.7.48` 的最终净差异，不把 6.7.42~6.7.47 的中间测试迭代过程算进去。中间测试版曾尝试过「1MB 分段下载」，因无 PO token 时偏移 >1MB 必被 googlevideo 拒绝（HTTP 403）而在 6.7.48 **已完全回滚**为 6.7.41 原版下载函数。

### 改动文件总览
- **核心代码改动仅 5 个 Java 文件**：
  - `src/java/com/immersive/rewrite/Backend.java`（约 +1750 / -370 行）
  - `ui_shell/java/com/immersive/music/ui/UiShell.java`、`UiState.java`、`LegacyLayout.java`、`ComponentFactory.java`
- **仅版本号变动**：`mod/manifest.json`（`"version": "6.7.48"`）、`package.sh`（`VERSION=6.7.48`），以及 `Backend.java` 的 `selfTest()` 日志串 `"SELFTEST 6.7.48 start"`（三处必须同步）。
- **构建产物刷新**：`assets/ui.dex`、`deps/ui-classes.jar`（`dist/classes.dex` 为构建输出，`.gitignore` 忽略）。
- **未改动的部分**：所有 C++ 源码（`src/*.cpp`、`src/*.hpp`）、`build.sh`、`mod/config/config.json`、账号登录/Cookie 流程、`ytStream()` 取流逻辑（仍是 `VISIONOS` 客户端优先、免 PO token）、`ytHttpBytes()`/`ytHttpBytesOnce()` 单次整流下载函数体、`World.java`、`MusicHttp.java`、`AccountStore.java`。
- 本仓库同时包含协作者提交的文档更新（英文 `README.md` 为默认、中文移至 `README.zh-CN.md`，以及 `.github/ISSUE_TEMPLATE/`），均已保留合入。

### 一、新增（Added）

**1. Spotify → YouTube 严格音轨匹配（`Backend.java`）**
- 新增数据结构 `SpYtMatch`（字段：`vid`、`title`、`artist`、`durMs`、`refDurMs`、`qTitle`、`qArtist`、`score`）与缓存 `sSpMatchCache`（`spId -> SpYtMatch`）、并发去重表 `sSpMatchInFlight`（`FutureTask` 最多等待 45s）。
- 新增入口 `spPickYtMatch(spId, title, artist)` / `spPickYtMatchInner(...)`：替代原先直接取 `ytSearch(q).p.get(0)` 的裸搜逻辑。
  - **参考时长**：`spTrackDurationMs` 用 `fastHttp` + Spotify pathfinder `getTrack` 读取 `totalMilliseconds`，并缓存到 `sSpDurCache`；缺失时用网易云候选时长补齐。
  - **跨语言原生歌手交叉定位**：`neSearchMeta` / `nePickNativeArtistAndDur` / `neMetaPickRef` 用「歌名（含 `toSimp` 繁简转换）」搜网易云，按时长差筛出**中文/日文原生歌手名 `nativeA`**（解决 Spotify 给 `Jacky Cheung`、YouTube 给 `张学友` 对不上的问题）。
  - **候选池**：`ytSearchSongsOnly(q)`（带 `params="EgWKAQIIAWoKEAkQBRAKEAMQBA=="`「仅歌曲」筛选的 YouTube Music 搜索，走 `ytCallFast`）分别用 `q1 = 歌名+歌手` 与 `q2 = 简体歌名+原生歌手` 拉取合并；为空时 `ytSearchSongsFallback` 用普通 `ytSearch` 并过滤非歌曲标签兜底。
  - **打分 `scoreYtForSp`**：歌名必须过 `titleMatchStrict`（`normTitle`、`stripParen` 去括号副标题、`toSimp` 繁简归一，基于 `android.icu.text.Transliterator` 静态缓存实例）。基础分 80，主标题完全一致再 +30；歌手匹配（原歌手或原生歌手，`artistMatch`）+60 且按时长差（≤8s +100，≤15s +40，>35s −200）加分；歌手文字跨语言对不上但**时长差 ≤8 秒**仍给 +65（≤15s +20），其余情况 −150；再减去版本词惩罚 `verPenalty`（`SP_BAD_VER` 含 `slowed`/`sped up`/`nightcore`/`reverb`/`cover`/`remix`/`翻唱`/`live`/`伴奏` 等 20 余个版本词，原曲未标该词而候选带则每个词 −80）。
  - **硬门槛**：总分 `< 160` 或歌名严格不匹配直接拒绝；参考时长已知且候选时长差 `> 20000ms` 也拒绝。失败日志写 `fav.log` 前缀 `spMatch REJECT ...`，成功写 `spMatch OK ...`。
- 新增网络助手 `fastHttp(method, url, headers, body)`（连接 5s / 读 8s，最多 2 次尝试）与 `ytCallFast(path, body)`，避免匹配请求走慢 `http()`（15s/25s ×4 次重试）卡死线程。

**2. 全源自选收藏位置与目标歌单读写（`Backend.java` + UI）**
- 新增收藏目标判定与缓存失效：`isDefaultFavTarget(src, tg)`（兼容旧 prefs 里的空串默认目标）、`defaultFavLabel(src)` / `sDefaultFavLabel[src]`、`favTargetLabel(src)`、`invalidateFavTargetCaches(src)`、`isFavOnTarget(src, id)`（统一单曲查询入口，`queryFavAsync` 改用它）、`sFavPickSeq`（丢弃过期弹窗拉取结果）。
- 各源默认歌单与目标解析新增函数：
  - 酷狗：`kgDefaultListId`（60s 缓存）、`kgTargetListId`、`kgNumericListId`（`sKgListidByGid` 映射 `global_collection_id`/`list_create_gid` → 数字 `listid`）、`kgFavTargetPlaylists`（`/v7/get_all_list` 只列 `type=0` 且非 `source=2` 的自建歌单）、`kgWriteOk`（解析 `status=1` 或 `errcode=0`）。
  - 网易云：`neDefaultListId`、`neTargetListId`、`nePlaylistIdSet(pid)`（分页拉 `trackIds`/`tracks`，15s 缓存 `sNePlIdsCache`）。
  - QQ：`qqPostMusicu(module, method, param)`、`qqFavTargetPlaylists`（合并 `GetPlaylistByUin` / `created_diss` / `order_asset` 多源并按 `tid` 去重，跳过默认 `dirId=201`）、`qqResolveDirId(tid)`、`qqTargetDirTid(tg)`（目标格式 `dirId:tid`）、`qqSongIdAndType(mid)`（把歌曲 `type` 映射为写接口 `songType`）、`qqTargetMids(tg)`、`qqPlaylistContainsMid`、`qqSetFavAgLegacy`（保留的旧签名写入通道）。
  - YouTube Music：`ytOwnPlaylists`、`ytCardEditable`、`ytBrowseIdOf`、`ytPlaylistRenderers`（带翻页）、`ytPlaylistVideoIds(tg, useCache)`、`ytFindSetVideoId`。
- UI 新增：`UiState.favPickError` 字段、`UiShell.setFavPickError(String msg)` 方法、弹窗空列表时的错误提示 + 「点击重新加载」按钮（动作 `"favpos.retry"`）。

**3. 歌词按版本匹配与纯文本整段模式**
- 新增 `lrclibSearchLyric(title, artist, refDurMs)`：请求 LRCLIB `/api/search?track_name=...&artist_name=...`（空结果退 `?q=...`），按 `titleMatchStrict`、歌手匹配、时长差 ≤15s 硬过滤（≤6s +80）、版本词惩罚与 `syncedLyrics` 加分筛选（最低分 120），优先用 `syncedLyrics` 并调 `mtLrc` 补机翻。
- 新增 `neLyricMatched(title, artist, refDurMs)`：网易云候选同样过歌名/歌手/15s 时长/版本词筛选（最低分 110；歌手不匹配且无参考时长时直接拒），拿到 `yrc` 经 `yrcToEnhanced` 转逐字格式，否则用 `lrc` 并补 `mtLrc` 翻译。
- 新增纯文本标记 `sLyrPlain`（`Backend`）与 `applyLrc` 纯文本分支的无时间戳原文输出；调用 `UiShell.setLyricPlain(sLyrPlain)` 联动 UI。

### 二、修改（Changed）

1. **Spotify 播放链路（`playSourceTrack` 的 `src==5` 分支与预缓存 `precacheNextAsync`）**：
   - 改为 `local = spMatchedStreamLocal(id, tt, aa)`：用匹配出的 `m.vid` 调 `ytStream(m.vid)`，再走原有 `ytDownloadStream(url, "spv2_" + spId + "_" + m.vid)` 下载到本地 `.m4a` 后 `playRemote(本地路径)` 播放；失败重试 3 次（间隔 700ms），仍失败弹 `toast("取地址失败: ...")`。
   - 预缓存（`src!=6` 分支）同样改用 `spPickYtMatch` + `spv2_<spId>_<vid>` 缓存键，与前台播放保持一致。
2. **歌词获取 `lyricFor`（源 5 Spotify 与源 6 YouTube Music）**：
   - 旧版顺序为「网易云按歌名模糊查第 0 条 → LRCLIB `api/get` → `ytLyric`」，容易拿到同名另一首歌的歌词。
   - 新版改为：`lrclibSearchLyric`（带参考时长）→ `neLyricMatched` → `ytLyric(vid)` 纯文本兜底；Spotify 的兜底 `vid` 复用 `spPickYtMatch` 匹配到的**同一个 YouTube 音轨**，不再音轨与歌词各找各的。
3. **纯文本歌词展示规则**：
   - `applyLrc` 纯文本不再按 `sDur`（或 3.5s/行）均分伪造时间戳，`times` 全 0，传给 UI 的字符串不再拼 `"0|"` 前缀。
   - `UiState.activeLyricAt` 在 `lyricPlain == true` 时置 `activeLyric = -1` 并返回 `-1`：2D 歌词页不高亮行、固定在顶部（用户可手动滑动阅读），悬浮/小窗歌词落第一行不再乱跳。
   - `update3dLyric()` 判断加 `sLyrPlain`：纯文本歌词直接 `World.setWorldText("", 0, 0)` 清空，不渲染 3D 歌词；`clearLyrics()` 复位 `sLyrPlain=false`。
4. **默认喜欢名称统一**：
   - `ytPlaylists()` 不再预先硬编码插入 `"喜欢的音乐"`，改为先从 `ytCollectPlaylistCards` 找 `VLLM` 的真实名称（如「赞过的音乐」）放到第 0 位并写入 `sDefaultFavLabel[6]`，找不到才用 `"喜欢的音乐"` 兜底；`ytOwnPlaylists()` 同样同步该名称。
   - 收藏位置弹窗第 0 项、`favPosLabel` 标签、「收藏」页列表三处名称统一取服务端真实名。
5. **QQ 收藏接口重构**：`qqIsFav` 非默认位置改查 `qqPlaylistContainsMid`，默认位置保留 `IsSongFanByMid`；原 `qqSetFav` 的默认「我喜欢」签名逻辑移入 `qqSetFavAgLegacy`，新 `qqSetFav` 支持 `dirId:tid` 目标并优先走 `musicu.fcg` JSON 请求。`qqFavTracks`/`kgIsFav` 等回读全部改用 `kgTargetListId`/`neTargetListId` 等目标解析函数，并增加 `sKgTrackCache` 曲目缓存。
6. **跑马灯与长文本展示（UI）**：
   - `Backend.java` 删除歌单名 `if (n0.length() > 12) n0 = n0.substring(0, 12) + "…";` 源头截断。
   - `ComponentFactory.java` 双行列表副标题由 `drawFittedText` 改为 `drawRowTitle`（超宽 30dp/s 循环滚动，与标题共用 `marqueeStartMs`）。
   - `LegacyLayout.java`：「收藏位置：…」入口行和收藏位置弹窗候选歌单名改用 `marqueeLabelRaw`，去掉 `TruncateAt.END`。
7. **收藏位置弹窗交互（`UiShell.java`）**：`"favpos.pick"` / `"favpos.retry"` 分支不再在内部手动调 `NativeSink.safeAction("favpos.pick")` 并返回 `null`，改为返回 action 字符串 `"favpos.pick"` 交给外层统一派发一次。

### 三、删除（Removed）

- **删除「收藏写入失败自动退回默认『我喜欢』」逻辑**：`toggleFavAsync` 中 `if (!ok && (src==0||src==1||src==2) && !favTarget(src).isEmpty())` 重置 `sFavTarget` 并二次写入的分支已删除，字段 `favFallbackSrc` 赋值逻辑移除；写失败只提示「收藏失败，收藏位置保留在「…」」，绝不回退用户所选位置。
- **删除「收藏」页合并推荐歌单的代码**：`loadPlaylistsAsync` 不再把 `spRecPlaylists()` / `ytRecPlaylists()` 加 `"推荐 · "` 前缀合并进 `pls`（这两个函数本身保留，仍供推荐页「更多」展开列表正常使用）。
- **删除收藏位置弹窗对 QQ 的限制**：`favPosPickAsync` 开头的 `if (src == 4) { toast("QQ 暂只支持收藏到「我喜欢」"); return; }` 已删除，QQ 与 Spotify、YouTube Music 一样可正常弹窗选自建歌单。
- **删除纯文本歌词的时间轴伪造与 3D 显示**（见「修改」第 3 条）。
- **删除 Spotify 音频缓存键 `"sp_" + id`**：不再读取或写入旧键缓存文件（**不删除用户磁盘上已有的旧 `.m4a` 缓存文件**，只是不再复用，防止旧错缓存继续播错歌）。
- 仓库层面：远端文档结构调整中已移除旧的 `README.en.md`（由协作者提交），新增 `README.zh-CN.md`。

### 四、修复（Fixed）

1. **修复 Spotify「放的歌、显示的歌名封面、歌词是三首不同的歌」**：根因是旧版音频无条件取 YouTube 未筛选搜索第 0 条（常为 Remix、翻唱或别的同名歌），且按 `sp_<spId>` 永久缓存错误音轨；歌词又独立去网易云取第 0 条。现通过严格音轨匹配 + 按 `(spId, vid)` 隔离缓存 + 歌词按时长/歌手筛选并复用同一 `vid` 修复。维护者已在真机实测确认 6.7.48 可正常播放且音画歌词对齐。
2. **修复跨语言歌手名误拒**：Spotify 返回英文歌手名（`Jacky Cheung`/`Faye Wong`/`Beyond`）而 YouTube 是中文原生歌手名导致匹配失败的问题，通过网易云原生歌手交叉定位 + 「歌名严格匹配且时长差 ≤8s 不重罚歌手文字差异」解决。
3. **修复「收藏位置」卡死在「正在加载歌单…」与爱心错位**：
   - UI 本地重复发送 `favpos.pick` 请求、失败/未登录/本地源时无结束态的问题，改为推送 `setFavPickError` 并提供重试按钮。
   - 酷狗把 `collection_...` gid 直接当数字 `listid` 写接口导致必失败的问题（现 `kgNumericListId` 统一转换）。
   - QQ `qqPostMusicu` 返回的已是 `data` 本体却多解一层 `optJSONObject("data")` 导致 `dirId` 永远为 0、候选全被过滤的问题（已去掉多余解包，并在 `dirId` 暂缺时保留 `0:tid` 候选以便运行时解析）。
   - 单曲查询、批量爱心集、写入回读查的不是同一个目标歌单导致爱心对不上的问题（规则 A 统一对齐）。
4. **修复歌单名/收藏位置名称过长被截断与跑马灯「原地抖不滚」**：源头不再截 12 字，副标题和收藏位置名称支持跑马灯，`MarqueeTextView.setText` 仅在文本真正变化时重置 `startMs`，面板频繁刷新不再把滚动拉回开头。
5. **修复纯文本歌词均分假时间戳导致乱跳、以及纯文本出现在 3D 世界歌词中**：按既定规则改为纯整段静态展示、3D 屏蔽。

### 四补充：未验证边界与代码细节（供开发者同步注意）

- `ytSearchSongsFallback(q)`（「仅歌曲」筛选为空时的兜底池）：函数体仅调普通 `ytSearch(q)` 检查 `vid/title` 非空，**未逐项过滤 `ytIsNoiseLabel` 且候选 `durMs` 为 0**；兜底池候选主要靠后续 `titleMatchStrict` + `verPenalty` + 歌手/时长打分拦截（`durKnown=false` 时歌手对不上会走 −150 抑制）。
- `ytHttpBytes`/`ytHttpBytesOnce` 与 6.7.41 方法体一致（仅上方注释合并、`ytHttpBytes` 声明行缩进变顶格，不影响语义）；仍保留 `sLastYtPotUsed=false` 时只取前 1MB 并检查 `TOO_BIG` 的原有逻辑。
- `playSourceTrack` 的 `src==5` 下载循环中，`if (seq != sPlaySeq) return;` 检查移到了 3 次循环结束之后（当前这首下载中切歌时，当前这首会把重试跑完再因 `seq` 不等退出）；`sFgSpDownloading` 字段仍保留声明但已无任何读写引用（回滚遗留死字段）。
- `neLyricByTitle` 与 `lrclibLyric`（`/api/get`）函数本体仍保留在文件中，但 `lyricFor` 已不再调用它们；若 LRCLIB 命中了得分 ≥120 的 `plainLyrics`（非同步文本），会直接作为纯文本返回而不再继续查网易云同步歌词。
- `neLyricMatched` 的搜索词只构造一次（繁简不同时用简体 `simpT` 拼歌手，否则用原名 `t` 拼歌手，并非两次各搜合并）；`sSpMatchCache` 为纯内存缓存（key=`spId`），重启游戏后重新匹配，磁盘音频文件按 `spv2_<spId>_<vid>` 长期保留复用（前台手动点的文件不走 `precacheTouch` 淘汰，长期会积累在 `stream/`）。
- 纯文本模式下主歌词页显示整段列表不高亮，但面板底部三行歌词小部件与悬浮歌词拿到 `activeLyricAt=-1` 后回退第 0 行，表现为定格显示第 1 行文本。

### 五、实机验证与未验证项说明

- **已实机确认（维护者真机 `Minecraft_1.26.71.1`）**：
  - Spotify 6.7.48 音频正常播放、不再出现之前下载链路的 403、音画歌词一致（用户原话确认「完全可以用了」）。
  - 日志已确认：酷狗自选歌单（`listid=3`「我的」）、Spotify 自选歌单（`1xgROZ9HhGfnwjEt91omlo`）写入并回读确认成功；YouTube 默认喜欢 `VLLM` 真实名称读取与默认喜欢收藏确认成功。
- **尚未获得明确实机反馈 / 未验证**：
  - QQ（含自选歌单 `dirId:tid`）、网易云自选歌单、酷狗普通自选歌单、YouTube Music 自建歌单作为自选「收藏位置」的端到端写入与回读（代码已实现，未获维护者逐项实测确认）。
  - 极少数非常冷门、Spotify 与网易云均拿不到参考时长的歌曲，或同名同版本翻唱，仍可能被匹配门槛拒播（报「未找到与原版匹配的音源」）或需结合日志 `spMatch REJECT` 排查。
  - `toSimp` 使用 `android.icu.text.Transliterator`（Android 10 / API 29 起内置；更低版本抛异常会被捕获并退回未转换原文）。
  - 手柄输入、跨天 0 点自动整份刷新：沿用 6.7.41 未验证状态。

- **6.7.48**：收藏位置全源自建歌单支持、规则 A 爱心对齐、QQ 收藏位置解锁与歌单加载修复、Spotify→YouTube 严格原唱匹配与新缓存键、歌词版本筛选与纯文本整段模式、长歌单名/副标题跑马灯修复（详见上方「版本变更对照」专章）。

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
