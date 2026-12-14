# 沉浸播放 · 交接文档

| 项 | 值 |
|---|---|
| 项目 | 沉浸播放（模块 ID `musicmod.hud`） |
| 形态 | LeviLauncher / preload-native 模组 |
| 当前版本 | **2.02** |
| 当前 md5 | **`2873ec1a423b810b41787d5e1204fba5`** |
| 交接时间 | 2026-12-05 |
| 交接原因 | 上一轮对话上下文已整理过多轮，换新对话继续 |
| 验收状态 | **v2.02 用户真机测试通过**（“我测试完了，是 OK 的”） |

本文所有路径均为绝对路径，可直接在文件管理器或终端使用。所有行号基于 v2.02 源码实测，未经二次核对的行号已标注“约”。

---

## 0. 三十秒速览

这是一个跑在 Minecraft 基岩版（1.26.21 / 1.26.60 / 1.26.62）里的音乐播放模组，主体三块：

1. **游戏内 HUD 面板**（`HudUi.cpp`，8723 行）—— 播放控制、搜索、收藏、歌单、歌手页、专辑页、二维码登录。全部用宿主提供的矩形/线段命令手绘，不依赖字体符号。
2. **3D 世界内歌词**（`WorldMesh.cpp`，3058 行）—— 把歌词栅格化成像素方块，在 3D 世界里生成一块会跟随玩家、会避让准星的悬浮字幕。这是最近 14 个版本（v1.89 → v2.02）的主战场。
3. **音源与播放**（`KugouProvider.cpp` 3038 行 + `AudioEngine.cpp` + `AudioPlayer.cpp`）—— 酷狗概念版接口，JNI 调 Android `MediaPlayer` 播放。

**下一步三个目标（用户已定优先级）：UI 美化 → 多源 → 全景音效。**

**你接手时最该先读的三处**：
- 第 1 节（路径总表）—— 别自己去猜路径
- 第 6 节（用户红线）—— 违背了会被打回
- 第 10 节（踩坑清单）—— 里面每一条都是真实回归事故，重犯要重写版本

---

## 1. 绝对路径总表

### 1.1 源码与工程

| 用途 | 绝对路径 |
|---|---|
| 工作区根 | `/storage/emulated/0/沉静式音乐模组开发` |
| 主工程 | `/storage/emulated/0/沉静式音乐模组开发/musicmod` |
| 源码 | `/storage/emulated/0/沉静式音乐模组开发/musicmod/src` |
| 构建脚本 | `/storage/emulated/0/沉静式音乐模组开发/musicmod/build.sh` |
| 部署脚本（三实例） | `/storage/emulated/0/沉静式音乐模组开发/musicmod/deploy.sh` |
| 单实例部署 | `/storage/emulated/0/沉静式音乐模组开发/musicmod/deploy_one.sh` |
| CMake 工具链 | `/storage/emulated/0/沉静式音乐模组开发/musicmod/cmake/android-arm64.cmake` |
| 模组清单与资源 | `/storage/emulated/0/沉静式音乐模组开发/musicmod/mod` |
| 内嵌库（酷狗服务库） | `/storage/emulated/0/沉静式音乐模组开发/musicmod/embed` |
| 打包脚本集（142 个） | `/storage/emulated/0/沉静式音乐模组开发/musicmod/tools` |
| 文档 | `/storage/emulated/0/沉静式音乐模组开发/musicmod/docs` |
| 历史备份 | `/storage/emulated/0/沉静式音乐模组开发/musicmod/backup` |

### 1.2 构建产物

| 用途 | 绝对路径 |
|---|---|
| 主库 | `/storage/emulated/0/沉静式音乐模组开发/musicmod/build/final/libmusicmod.so` |
| 运行时包 | `/storage/emulated/0/沉静式音乐模组开发/musicmod/build/final/runtime.zip` |
| 中间产物 | `/storage/emulated/0/沉静式音乐模组开发/musicmod/build/libmusicmod.so` |

v2.02 实测大小：`libmusicmod.so` 5994960 字节（5.72 MB）、`runtime.zip` 4083366 字节，md5 `9fbaa01a7955c5aa9ae286d6cac53335`。

### 1.3 发布与历史版本

| 用途 | 绝对路径 |
|---|---|
| 发布根目录 | `/storage/emulated/0/Download/沉浸播放` |
| 本次发布目录 | `/storage/emulated/0/Download/沉浸播放/沉浸播放-v2.02-2873ec1a` |
| 本次安装包 | `/storage/emulated/0/Download/沉浸播放/沉浸播放-v2.02-2873ec1a.levipack` |
| 发布清单 | `/storage/emulated/0/Download/沉浸播放/BUILD.txt` |
| 历史版本目录 | `/storage/emulated/0/Download/沉浸播放/history` |
| v1.69 ~ v2.02 全部包 | 同上目录，命名 `沉浸播放-v<版本>-<md5前8>`，每个都有同名 `.levipack` |

每次发布同时产出“目录 + `.levipack`”两份。目录用于手工拷贝，`.levipack` 用于启动器导入。

### 1.4 三个已安装实例

启动器根：`/storage/emulated/0/Android/media/org.levimc.launcher/minecraft`

| 实例 | 模组目录名 | 完整路径 |
|---|---|---|
| 1.26.21.1 | `MusicMod` | `.../minecraft/Minecraft_1.26.21.1/mods/MusicMod` |
| 1.26.60.4 | **`沉浸播放`** | `.../minecraft/Minecraft_1.26.60.4/mods/沉浸播放` |
| 1.26.62.1 | `MusicMod` | `.../minecraft/Minecraft_1.26.62.1/mods/MusicMod` |

**关键事实：三实例的模组目录名不统一**（`MusicMod` / `沉浸播放` 并存）。原因是宿主按“lifecycle mod 名”注册模块，代码里已经动态取目录名（`main.cpp` 约 470 行处用 `ctx.modRootPath()` 反推），部署脚本也必须同时尝试两个名字，否则会漏。

每个实例下还有数据目录：

```
<实例>/mods/MusicModData/
```

v2.02 部署核对结果（三实例 md5 全为 `2873ec1a`）：

```
Minecraft_1.26.21.1/MusicMod      2873ec1a
Minecraft_1.26.60.4/沉浸播放        2873ec1a
Minecraft_1.26.62.1/MusicMod      2873ec1a
```

### 1.5 运行时数据目录（每实例独立）

```
/storage/emulated/0/Android/media/org.levimc.launcher/minecraft/<实例>/mods/MusicModData/
```

| 文件 | 作用 |
|---|---|
| `ui.json` | **界面唯一真相**。面板尺寸/透明度/主题/3D 歌词全部参数都在这里，面板里点一下立刻落盘 |
| `session.json` | 登录态（token 等） |
| `progress.json` | 播放进度 |
| `device_info.json` | 设备指纹（接口需要） |
| `world_mesh.log` | **3D 歌词诊断日志**，调跟随/挤开必看 |
| `cover_debug.log` | 封面解码诊断 |
| `gfx2d.log` | 自研 SDF 渲染器诊断 |
| `enable_gfx2d` | **开关文件**：存在才启用 gfx2d 绘制，删掉即停用（不必重编译） |
| `enable_gfx2d_blur` | 开关文件：存在才做模糊 |

当前 62.1 实例的 `ui.json` 实测内容（**注意：仍是旧版，缺 `worldFollow` / `worldKeepInView` 两个键**，说明该实例还没跑过 v2.00+ 的新默认值，第一次启动会用代码默认值 false）：

```
miniX=1354
miniY=0
ballX=164.582
ballY=984
hasBall=1
mode=3
uploadListen=1
disableMini=1
floatingLyric=1
panelAlpha=0.502955
alphaMini=0.6
alphaBar=0.298409
themeMode=2
showCover=1
worldDist=3.169
worldLift=0.42
worldSpreadH=1.25
worldSpreadV=0.45
worldPxSize=0.01379
worldAdaptive=1
worldThroughWall=1
worldAdaptiveStrength=1
pauseOnly=0
floatLyric=0
floatX=2059.45
floatY=49.7195
showProgress=1
autoPlay=1
english=0
volume=1
prefLevel=2
prefW0=1 ... prefW11=1
```

### 1.6 逆向参考工程（MuoniumPlayer）

| 用途 | 绝对路径 |
|---|---|
| 参考根 | `/storage/emulated/0/沉静式音乐模组开发/ref_muonium` |
| 原始 jar | `.../ref_muonium/mu.jar`（23392063 字节，md5 `8400b4aea8b6`） |
| 解包 class（2450 个） | `.../ref_muonium/ext` |
| CFR 反编译源码（42 个类） | `.../ref_muonium/src` |
| 反编译器 | `.../ref_muonium/cfr.jar`（CFR 0.152） |

核心包 `com.muoniumplayer.core.lyrics3d`（60+ 类），真正决定行为的三个类：

- `WorldBillboard` —— 朝向（`pushBillboard()`）
- `WorldLyricsState` —— 位置与跟随（`spawn()` / `followAnchor()` / `springTowardView()`）
- `WorldLyricsRenderer` —— 渲染

**这个参考工程只用于 3D 歌词部分，与下一步三个目标基本无关。** 三个目标里唯一还可能用得上的是它有没有做音频处理（答案：没有，它是纯显示模组）。

---

## 2. 构建 / 部署 / 打包（命令原文）

### 2.1 硬性前提

**必须用 `super_admin:terminal`（proot Ubuntu）编译，不能用 `super_admin:shell`。** 原因：`super_admin:shell` 里没有 `python3`，而 `build.sh` 要用 python 打包 `runtime.zip`。

**禁止使用 `set -e` / `set -o errexit`** —— 会改变 shell 退出行为，导致终端会话直接退出并卡死。

### 2.2 编译

```bash
cd /storage/emulated/0/沉静式音乐模组开发/musicmod && sh build.sh > /tmp/b.log 2>&1; echo "build=$?"; grep -iE 'error' /tmp/b.log | head -10; md5sum build/final/libmusicmod.so | cut -c1-8
```

`build.sh` 内容（原文）：

```sh
#!/system/bin/sh
# 一键构建：在 aarch64 proot 环境下交叉编译出 Android arm64-v8a 的 .so
set -u
PROJ="/storage/emulated/0/沉静式音乐模组开发/musicmod"
cd "$PROJ" || exit 1
cmake -S . -B build -G Ninja \
    -DCMAKE_MAKE_PROGRAM=/usr/bin/ninja \
    -DCMAKE_TOOLCHAIN_FILE=cmake/android-arm64.cmake || exit 1
cmake --build build -j2 || exit 1
# 打包 runtime.zip（只装酷狗服务库，STORED 不压缩）。
# 模组运行时把它解压到应用私有 cache 并 chmod 0500 再 dlopen。
# 必须用 STORED：解压端只实现了 store 解析，不做 inflate，省掉 zlib。
echo "=== 打包 runtime.zip ==="
mkdir -p build/final
python3 "$PROJ/../tools/pack_runtime.py" \
    embed/libkugou_server.so build/final/runtime.zip || exit 1
# 主 so 保持 cmake 原样，一个字节都不追加。
cp -f build/libmusicmod.so build/final/libmusicmod.so
echo "=== 构建产物 ==="
ls -lh build/final/libmusicmod.so build/final/runtime.zip
```

**编译耗时约 3~10 分钟，`timeoutMs` 建议给 1800000（30 分钟）。**

### 2.3 部署三实例（手工版，可靠）

```bash
cd /storage/emulated/0/沉静式音乐模组开发/musicmod && for N in Minecraft_1.26.21.1 Minecraft_1.26.60.4 Minecraft_1.26.62.1; do B="/storage/emulated/0/Android/media/org.levimc.launcher/minecraft/$N/mods"; for D in "$B/MusicMod" "$B/沉浸播放"; do [ -d "$D" ] && { cp build/final/libmusicmod.so "$D/libmusicmod.so"; cp mod/manifest.json "$D/manifest.json"; cp build/final/runtime.zip "$D/runtime.zip"; }; done; done; echo '=== 核对'; for N in Minecraft_1.26.21.1 Minecraft_1.26.60.4 Minecraft_1.26.62.1; do for D in MusicMod 沉浸播放; do F="/storage/emulated/0/Android/media/org.levimc.launcher/minecraft/$N/mods/$D/libmusicmod.so"; [ -f "$F" ] && echo "$N/$D $(md5sum "$F" | cut -c1-8)"; done; done
```

**必须核对三实例 md5 一致**，不允许只部署一个实例。

### 2.4 改版本号

```bash
cd /storage/emulated/0/沉静式音乐模组开发/musicmod && sed -i 's/"version": "2.02"/"version": "2.03"/' mod/manifest.json && grep '"version"' mod/manifest.json
```

### 2.5 打包发布

```bash
cd /storage/emulated/0/沉静式音乐模组开发/musicmod && python3 tools/pack_release.py 2>&1 | tail -5
```

输出到 `/storage/emulated/0/Download/沉浸播放/`，同时生成目录、`.levipack`、更新 `BUILD.txt`。

### 2.6 通知用户（用户在看手机时不要抢前台）

```bash
cmd notification post -S bigtext -t '沉浸播放 v2.03 已部署' mmodtest '内容摘要' 2>&1 | head -1
```

### 2.7 完整发版流程（按顺序）

```
1. 改代码（先写 tools/patchNNN_xxx.py，脚本内自带 read-back assert）
2. 编译 → 拿 md5
3. 数值验证（写 tools/verify_xxx.py 或 heredoc 内联 python）
4. sed 改 manifest 版本号
5. 部署三实例 → 核对三处 md5
6. pack_release.py 打包
7. cmd notification 通知
```

**不要跳过第 3 步。** 这个项目里发生过 5 次“参数写反/符号写错/early-continue 跳过整段逻辑”的事故，全部是靠数值仿真抓出来的，靠真机试是抓不到的（现象只表现为“没效果”）。

---

## 3. 源码地图

### 3.1 文件清单与职责

| 文件 | 行数 | 职责 |
|---|---|---|
| `src/HudUi.cpp` | 8723 | 游戏内面板：绘制、触摸分发、状态机、歌单/搜索/歌手/专辑/队列视图 |
| `src/KugouProvider.cpp` | 3038 | 酷狗概念版接口：登录、搜索、歌单、歌曲地址、歌词、封面 |
| `src/WorldMesh.cpp` | 3058 | **3D 世界歌词**：栅格化、生成、跟随、准星避让、渲染 |
| `src/main.cpp` | 2634 | 模组入口：加载、钩子安装、各线程、语言、配置 |
| `src/WorldDraw.cpp` | 1234 | 3D 顶点提交到宿主的渲染管线（签名定位、材质、mesh） |
| `src/Gfx2D.cpp` | 965 | **自研 SDF 2D 渲染器**（圆角矩形 + 竖直渐变 + 投影 + 可选模糊） |
| `src/HudUi.hpp` | 940 | 面板接口（大量 `takeXxx` 单次消费请求方法） |
| `src/qrcodegen.cpp/.hpp` | 829/549 | 二维码生成（登录用） |
| `src/WebUi.cpp` | 740 | HTML 渲染层接管分支 |
| `src/AudioEngine.cpp/.hpp` | 633/145 | 播放队列与状态机 |
| `src/HttpClient.cpp/.hpp` | 509/36 | HTTP 客户端（JNI） |
| `src/AudioPlayer.cpp/.hpp` | 438/45 | **JNI 调 Android `MediaPlayer`** |
| `src/GLProbe.cpp` | 310 | GL 探测 |
| `src/JavaBridge.cpp/.hpp` | 206/29 | Java 侧桥接 |
| `src/KugouProvider.hpp` | 160 | 音源接口实现声明 |
| `src/PlaylistProvider.cpp/.hpp` | 86/36 | 本地 `playlist.json` 音源（框架默认实现） |
| `src/MusicTypes.hpp` | 82 | `Track` / `IMusicProvider` 等核心结构 |
| `src/RenderHook.cpp/.hpp` | 80/19 | 渲染钩子 |
| `src/Gfx2D.hpp` | 70 | `RectCmd` 与 gfx2d 接口 |
| `src/WorldDraw.hpp` | 54 | 渲染提交接口 |
| `src/WorldMesh.hpp` | 53 | `startWorldMesh(logPath)` 等 |
| `docs/MULTI_SOURCE_DESIGN.md` | 13308 字节 | **多源架构施工图**（基于 v1.72 实测，可直接用） |

合计 25790 行。

### 3.2 3D 歌词（`WorldMesh.cpp`）关键位置

| 内容 | 位置（约） |
|---|---|
| 宿主函数签名常量 | 42~69 行（`kSigRender` / `kSigTick` / `kSigBegin` / `kSigColor` / `kSigVertex` / `kSigMesh` / `kSigMaterial` / `kSigMaterial60`） |
| **SDK 结构体偏移** | 74~80 行 |
| 全局布局常量 | 83~92 行 |
| `Panel` 结构体 | 约 700~790 行 |
| 生成（spawnPanel） | 约 1040~1330 行 |
| 跟随循环 | 约 1690~1935 行 |
| 准星挤开块 | 约 1891 行起 |
| 绘制侧（billboard 构造） | 约 2300~2600 行 |

**SDK 偏移常量（原文）：**

```cpp
constexpr std::size_t kOffRotation = 0x238;       // 玩家朝向 Rotation
constexpr std::size_t kOffWorld = 0x1F0;
constexpr std::size_t kOffRendererPlayer = 0x430;
constexpr std::size_t kOffCamera = 0x614;
constexpr std::size_t kOffCtxTess = 0xB0;
constexpr std::size_t kOffCtxColors = 0x30;
```

**布局常量（原文）：**

```cpp
constexpr float kDist = 3.0f;        // 文字离相机的水平距离（格）
constexpr float kLift = 0.42f;       // 相对视线抬高（格）：屏幕中部偏上
constexpr float kPxSize = 0.0075f;   // 单像素盒子边长（格）
constexpr float kMaxW = 5.2f;        // 单行最大宽度（格），超出不画
constexpr float kThick = 0.012f;     // 像素盒厚度（格）
constexpr int   kMaxPanels = 2;      // 当前 + 正在消失
constexpr long long kEnterMs = 420;  // 出场时长
constexpr long long kExitMs = 620;   // 消失时长
constexpr float kVFovHalfDeg = 35.0f;// 纵向半视场（度）
```

### 3.3 面板（`HudUi.cpp`）关键位置

| 内容 | 行号 |
|---|---|
| `setRealScreen` | 1345 |
| `resolveSurface` | 1553 |
| `placePanel` | 1574 |
| `updateAnim` | 1658 |
| `registerTouch` | 1693 |
| `applyConfig` | 1923 |
| `applyWorldLayout` | 2058 |
| `setLyric` | 2329 |
| `loadState` / `saveState` | 3358 / 3506 |
| **触摸分发主入口** | 约 4148 起 |
| **Mine 页触摸块** | 约 4488~4540（兜底在 4537） |
| **推荐栏目条判定** | 约 5460 起 |
| **列表点击判定** | 约 5733 |
| **抬手阶段（`action != 1` 拦截后）** | 约 5078 起 |
| **关闭按钮判定** | 约 5362 |
| 提交线程 | 5836 |
| `submit()` 主提交函数 | 约 5867 起 |
| **`drawList` 绘制条件** | 约 6536 |
| `refresh` | 8309 |
| `processPending` | 8605 |

### 3.4 绘制链路（重要，UI 目标必读）

当前 UI **完全走宿主的命令列表**：

```
HudUi::submit()  →  填充 std::vector<Cmd>  →  通过 mSubmitDraw 函数指针
                 →  提交 std::span<const Cmd> 给宿主
```

`HudUi.hpp:332`：`void *mSubmitDraw{nullptr};`

宿主的 `Cmd` 能力很有限：**硬边矩形、圆角、圆、文字、贴图**，没有抗锯齿、渐变、模糊、投影。

这就是为什么项目里已经写了一整套自研 SDF 渲染器 `Gfx2D.cpp`（965 行，能用 SDF 片元着色器画圆角矩形 + 竖直渐变 + 投影扩散 + 可选模糊）。

**但是：`gfx2d::submit()` 全项目零调用。**

实测取证：

```
$ grep -rn 'gfx2d' src/*.cpp src/*.hpp
Gfx2D.cpp:23   // 开关注释
Gfx2D.cpp:27   namespace gfx2d {
Gfx2D.cpp:965  } // namespace gfx2d
main.cpp:619   // 只有 <数据目录>/enable_gfx2d 文件存在时才真正绘制
main.cpp:622   musicmod::gfx2d::install(mDataDir + "/gfx2d.log",
main.cpp:623                        mDataDir + "/enable_gfx2d");
Gfx2D.hpp:23   namespace gfx2d {
Gfx2D.hpp:69   } // namespace gfx2d
```

唯一调用的是 `main.cpp:619~623` 的 `install()`，没有一处 `submit()`。

**结论：SDF 渲染器已经编译进 so、钩子也已经挂上 `eglSwapBuffers`，但从来没有被喂过任何图元。这是一座已经建好但从未通车的桥。** 详见第 7 节。

---

## 4. 运行时机制

### 4.1 钩子点

| 钩子 | 签名常量 | 用途 |
|---|---|---|
| 渲染 | `kSigRender` | 每帧渲染 |
| Tick | `kSigTick` | 20Hz 游戏逻辑 tick（玩家指针在这里取） |
| Begin | `kSigBegin` | 绘制批次开始 |
| Color / Vertex / Mesh / Material | `kSigColor` 等 | 3D 顶点提交 |
| Material（1.26.60+ 变体） | `kSigMaterial60` | 版本差异兼容 |

### 4.2 60fps 姿态（重要机制）

玩家朝向有两个来源：

- **20Hz**：游戏 tick 更新 `gPose`（旧实现，渲染 60fps 时 3 帧有 2 帧是旧值）
- **60fps**：`tickHook` 里 `gPlayerAddr.store(player, ...)` 记下玩家指针，渲染侧每帧 `peek<float>(rotatePtr, 0)` 读 pitch、`peek<float>(rotatePtr, 4)` 读 yaw

```cpp
constexpr std::size_t kOffRotation = 0x238;   // Rotation 在 Player 里的偏移
```

读取后带 `validPtr + isfinite` 双重保护，失败退回 `gPose`。

**这个机制不要动，动之前先想清楚帧率会掉回 20Hz。**

### 4.3 视场与角度

```cpp
constexpr float kVFovHalfDeg = 35.0f;   // 纵向半视场
```

横向半视场按实时视口算：

```
hHalf = atan(tan(35°) × aspect)
```

| 宽高比 | 横向半视场 |
|---|---|
| 20:9 | 57.27° |
| 16:9 | 51.22° |
| 4:3 | 43.03° |
| 21:9 | 58.93° |

`gScreenW/gScreenH` 是原子量，默认 2400/1080，由 `setWorldScreenSize()` 每帧写入（`main.cpp` 约 705 行）。

### 4.4 日志

| 日志 | 路径 | 内容 |
|---|---|---|
| 3D 歌词 | `<数据目录>/world_mesh.log` | 生成、跟随、**挤开诊断**（500ms 节流） |
| 封面 | `<数据目录>/cover_debug.log` | 解码成功/失败/清图 |
| SDF 渲染 | `<数据目录>/gfx2d.log` | 安装、GL 资源、每帧统计 |

挤开诊断行的格式（v2.00 起）：

```
挤开诊断 hw=%.2f hp=%.2f dy=%.2f dp=%.2f nd=%.2f halfW=%.3f halfH=%.3f len=%.2f keep=%d
```

判读方法：

| 现象 | 含义 |
|---|---|
| 没有这一行 | 挤开块根本没执行 —— 先确认「3D歌词跟随玩家」开了没有 |
| `nd` 持续 ≥ 14 但字压着准星 | `halfW/halfH` 偏小 |
| `halfW=0.000` 且句子很长 | 改字号重建路径没更新角尺寸 |

### 4.5 三个开关与门控关系（v2.02）

| 开关 | ui.json 键 | 默认 | 作用 |
|---|---|---|---|
| 3D歌词跟随玩家 | `worldFollow` | false | 控制整段跟随循环是否执行 |
| 3D歌词超出拉回 | `worldKeepInView` | false | 管水平 + 垂直。开：超出视锥时弹簧拉回 + 纵向跟玩家平移；关：anchor 冻结、转头出屏 |
| 朝向 | 由上面两者共同决定 | — | `faceFollowOn = gFollow && gKeepInView`，两者都开才 billboard 面向玩家，否则冻结在 `p.faceYawDeg / p.facePitchDeg` |

历史 `worldFollowV`（上下跟随）已在 v1.96 合并进 `worldKeepInView`，`setWorldFollowV(bool)` 保留为空实现，仅为兼容旧存档。

### 4.6 跟随循环里允许存在的 `continue`（当前只有 3 个）

- `if (p.dieAt != 0)` —— 面板正在消失
- `if (!followOn)` —— 未开「跟随玩家」
- `if (len < 1e-2f)` —— 距离退化保护

**新增任何 `continue` 之前必须确认它在挤开块之前还是之后。** 挤开块在约 1891 行。历史上两处 early-continue 都在它之前，直接导致“准星挤开失效”，浪费了 3 个版本（见第 10 节）。

---

## 5. 功能清单与核心参数

### 5.1 版本演进（v1.89 → v2.02）

| 版本 | md5 | 变更 |
|---|---|---|
| v1.89 | `b13a0fdd` | 修字体镜像 + 字出现在身后（生成限制前方 ±38°、每帧重算 billboard） |
| v1.90 | `e636f66e` | 逆向 MuoniumPlayer，移植跟随（平移 + 距离滑移 + 弹簧）、动态 hHalf |
| v1.91 | `911552c7` | 显式欧拉替换半隐式（后者谱半径恒 > 1，无条件发散）；ω 提到 96 |
| v1.92 | `c5ed9001` | `gFollow` 接上（原来只写不读）、线性 30°/s 追赶、准星保护区 14°、生成含纵向 |
| v1.93 | `64ca1a15` | 跟随关闭时朝向也冻结（`faceYawDeg/facePitchDeg`） |
| v1.94 | `c38c6753` | 新增 `gFollowV` 上下跟随独立开关 |
| v1.95 | `5b219927` | `gKeepInView` 独立成开关（原来每帧把 anchor 重算成相对相机的球坐标，导致 360° 跟随） |
| v1.96 | `19866a80` | 上下跟随合并进拉回、欠阻尼弹簧 ω=8 ζ=0.4、朝向双门控、60fps 姿态 |
| v1.97 | `ceafc87c` | 拉回落点加准星保护圈、触摸穿透初修 |
| v1.98 | `08722229` | 整块面板矩形判定 + 线性挤出 45°/s、弹簧提速 ω=20 |
| v1.99 | `301bb23d` | 关闭键回归修复、`needSpring` 标志、弹簧降速 ω=10 ζ=0.50、封面串图 |
| v2.00 | `b9649aba` | `if (!keepInView) continue` 解耦、`needSpring` 加 `keepInView &&`、重建点阵后重算 halfW/halfH |
| v2.01 | `592cc440` | 删第二处 early-continue（阈值 0.05f），修“只有回弹过才挤开” |
| **v2.02** | **`2873ec1a`** | **上半屏生成概率 30% → 72%（`kUpBias`）；修 pitch 越界翻到背后** |

### 5.2 弹簧参数（v2.02）

```cpp
kOmega = 10.0f;   // 固有频率
kZeta  = 0.50f;   // 阻尼比
kK     = 100;     // = kOmega^2 * ...（代码里直接写死）
kC     = 10;      // = 2 * kZeta * kOmega
子步   = 1.0f / 240.0f;
```

- 理论超调 16.3%，实测 17.5%
- 峰时 0.350 s
- 谱半径 `|λ| = 0.9798 < 1`（稳定）

**积分器必须是显式欧拉。** 半隐式在本系统上谱半径恒 > 1，缩小子步也救不回来：

```
k=144,  c=24, h=1/240   半隐式 1.0211   显式 0.9500
k=2304, c=96, h=1/240   半隐式 1.0891   显式 0.8000
k=2304, c=96, h=1/1000  半隐式 1.0202   显式 0.9520
```

显式欧拉的写法（顺序不能颠倒）：

```cpp
moveYaw += p.vYaw * hh;      // 先用当前速度推进
p.vYaw = vYawNext;           // 再更新速度
```

### 5.3 准星保护参数（v2.02）

```cpp
kGuardDeg = 14.0f;           // 保护区半径（度）
kPushDegPerSec = 45.0f;      // 线性挤出速度
```

判定用**整块面板矩形**（不是中心点）：

```cpp
const float ny = (dy > hw) ? (dy - hw) : ((dy < -hw) ? (dy + hw) : 0.0f);
const float np = (dp > hp) ? (dp - hp) : ((dp < -hp) ? (dp + hp) : 0.0f);
const float nd = std::sqrt(ny * ny + np * np);
```

`nd < kGuardDeg` 时沿「准星 → 面板中心」方向线性推出，步长 `min((14 - nd) + 0.25, 45 * dtFrame)`。

中心正对准星时默认向下推（`uy = 0, up = 1`）。

面板角尺寸：

```cpp
hw = atan2(halfWWorld, len);   // 水平半角
hp = atan2(halfHWorld, len);   // 垂直半角
```

`halfWWorld / halfHWorld` 有**两处**赋值：spawnPanel（约 1093 行）与点阵重建分支（改字号后）。漏掉后者会导致 `halfW=0`，长句矩形判定失效。

### 5.4 生成侧参数（v2.02）

```cpp
constexpr float kSectorDeg = 38.0f;        // 水平散布半角（度）
constexpr float kCrosshairGuardDeg = 14.0f;// 准星保护区
constexpr float kUpBias = 0.72f;           // 落在上半个屏幕的概率
constexpr float kPitchLimitDeg = 85.0f;    // pitch 绝对上限（防 ±90 奇点）
kClearDegEq = 14.0f;                       // 纵向最近偏移
kTopDegEq   = 28.0f;                       // 纵向最远偏移（旧路径）
```

生成逻辑：

```cpp
// 水平
const float yawDeg = camYawDeg + (rnd01() * 2.0f - 1.0f) * spreadLimit;
// 纵向
const float magDeg = kCrosshairGuardDeg + rnd01() * (maxOffDeg - kCrosshairGuardDeg);
const float offDeg = std::min(magDeg, vLimSpawn);
float signDeg = (rnd01() < kUpBias) ? -1.0f : 1.0f;   // -1 = 屏幕上方
if (camPitchDeg + signDeg * offDeg > kPitchLimitDeg ||
    camPitchDeg + signDeg * offDeg < -kPitchLimitDeg) {
  signDeg = -signDeg;   // 越界先翻到另一侧，保住偏移量
}
float pitchDeg = camPitchDeg + signDeg * offDeg;
pitchDeg = std::max(-kPitchLimitDeg, std::min(kPitchLimitDeg, pitchDeg));
```

**关键符号约定（必须记住）：**

```
本项目 fwd.y = -sin(pitch)
pitch 增大  →  视线向下  →  屏幕下半
pitch 减小  →  视线向上  →  屏幕上半
```

这条搞反过一次，代价是 v1.89 整版回档。

### 5.5 MuoniumPlayer 逆向结论（三处权威实现）

**位置（`WorldLyricsState.spawn()`）：**

```java
double yaw = camera.yawDeg() + (random.nextDouble() * 2.0 - 1.0) * Math.min(params.spreadDeg(), spreadLimit);
double pitch = WorldLyricsState.clampPitch(camera.pitchDeg() - pitchDrop);
double[] dir = WorldLyricsState.yawPitchDirectionStatic(yaw, pitch);
```

**朝向（`WorldBillboard.pushBillboard()`）—— 根本不算叉乘：**

```java
mat.translate((float)rx, (float)ry, (float)rz);
mat.rotateY((float)(-Math.toRadians(yawDeg)));
mat.rotateX((float)Math.toRadians(pitchDeg));
mat.scale(-scale, -scale, scale);
```

展开后 `right = (-cos y, 0, -sin y) * s`、`up_mat = (sin p sin y, -cos p, -sin p cos y) * s`。因本项目 `Pixel::y` 向上为正，实际用：

```cpp
up = (-sin p sin y, cos p, sin p cos y) * s;   // 注意 up.y 取正
```

**跟随（`followAnchor()` / `springTowardView()`）：**

```java
p.x += dx; p.y += dy; p.z += dz;                                    // 平移
newLen = len + (target - len) * (1 - exp(-dt / 0.2));               // 距离滑移
vYaw += (-144.0 * (eYaw - moveYaw) - 24.0 * vYaw) * h;              // 弹簧（半隐式，本项目不能用）
```

**Muonium 默认参数：** `distance = 10.5`、`spreadDeg = 30.0`、`keepDistance = true`、`facePlayer = true`、`PX_TO_WORLD = 0.03f`、`DISTANCE_NORM = 6.5f`、`STAY_SPRING = 12.0`、`GROUND_MARGIN = 0.5`、`KEEP_AWAY_MIN_RATIO = 0.6`。

---

## 6. 用户红线（累积 13 条，全部为真机验收结论）

| # | 红线 |
|---|---|
| 1 | 准星区域内绝不能有字，且按**整块面板**判定（多行/长句任何部分都不许进） |
| 2 | 挤开必须是**线性速度**，不是弹簧 |
| 3 | 拉回必须是**欠阻尼**（冲过头再慢慢回来），速度“中速”不要“硬拽” |
| 4 | 关掉「跟随玩家」后朝向也要冻结 |
| 5 | 刷新率必须 ≥ 60fps |
| 6 | 跟随关闭时不能还“360 度跟着转” |
| 7 | 触摸不能穿透到推荐页 |
| 8 | 三实例必须一致 |
| 9 | **已安装实例一个都不许删** |
| 10 | 所有产物和历史版本放进 `/storage/emulated/0/Download/沉浸播放/` |
| 11 | 检测到用户在操作手机时只发 `cmd notification post`，不抢前台 |
| 12 | 跟随帧率必须 60 以上 |
| 13 | 语言必须在启动器里、启动游戏之前可改 |

---

## 7. 下一步 A：UI 美化（用户已定优先级第一）

### 7.1 现状事实（全部实测，不是推测）

**事实 1：当前 UI 只有宿主 Cmd 能力。**

`HudUi::submit()`（约 5867 行起）构造 `std::vector<Cmd>`，通过函数指针 `mSubmitDraw`（`HudUi.hpp:332`）提交给宿主。宿主能画的东西只有：硬边矩形、圆角、圆、文字、贴图。没有抗锯齿、渐变、模糊、投影。

**事实 2：自研 SDF 渲染器已经写好并已安装，但从未被使用。**

`Gfx2D.cpp` 965 行，接口在 `Gfx2D.hpp`：

```cpp
struct RectCmd {
  float x, y, w, h;
  float radius;       // 圆角半径
  float shadow;       // 投影扩散半径
  std::uint32_t top;  // 竖直渐变起点色 0xAARRGGBB
  std::uint32_t bottom;
};

bool install(const std::string &logPath, const std::string &flagPath);
void shutdown();
bool hooked();
bool ready();
void submit(const std::vector<RectCmd> &cmds);   // ← 全项目零调用
void clear();
FrameStats stats();
```

`install()` 已在 `main.cpp:619~623` 调用，钩子是 `eglSwapBuffers`。开关文件 `<数据目录>/enable_gfx2d`。

`Gfx2D.hpp` 里写明了设计意图与取舍（原文）：

> 为什么不用宿主的 HUD 绘制：宿主只能提供「硬边矩形 + 圆角 + 圆 + 文字 + 贴图」，没有抗锯齿、渐变、模糊、投影，因此做不到现代 UI 的层次感。
>
> 为什么不用 Skia：官方的 skija-android-arm64 是 Java JNI 包，C++ 里无法链接；自己用 gn 构建 Skia 产出 15~30MB，手机环境编译耗时且有 OOM 风险。而现代 UI 里绝大多数形状可以用一个 SDF 片元着色器覆盖，代价只有几百行。

**事实 3：UI 资源已经走文件，不是硬编码。**

`mod/data/ui/` 下已有这些位图（打包后的 md5 见 `BUILD.txt`）：

```
icon_collapse.rgba    4096
icon_expand.rgba      4096
icon_heart.rgba       4096
icon_heart_outline.rgba  4096
icon_next.rgba        4096
icon_pause.rgba       4096
icon_pause_w.rgba     4096
icon_play.rgba        4096
icon_play_w.rgba      4096
icon_prev.rgba        4096
icon_volume.rgba      4096
panel_bar.rgba        254656
panel_mini.rgba       655200
px_btn.rgba           12544
px_btn_pressed.rgba   12544
px_btn_primary.rgba   14400
px_btn_primary_pressed.rgba  14400
px_panel_bar.rgba     217600
px_panel_mini.rgba    655200
```

字体：`mod/data/fonts/MiSans-Regular.ttf`（8935160 字节）。

**这意味着换皮不需要改代码主干，只要换 `.rgba` 和字体文件，或者改 `Gfx2D` 的参数化。**

### 7.2 三个方向，按成本从低到高

**方向 1：换素材（成本最低，1 天量级）**

重画 `panel_*.rgba` / `px_*.rgba` / `icon_*.rgba`，保持尺寸不变（尺寸变了要同步改 `HudUi.cpp` 里的常量）。字体可以换任意 ttf，只改文件名或替换文件。

优点：零风险，不动代码。
缺点：只能做到“好看一点”，做不到现代 UI 的层次感（没有真阴影、没有真模糊）。

**方向 2：启用 Gfx2D 做底层（中等成本，核心机会）**

把面板背景、卡片、按钮底、分割线从宿主 Cmd 迁到 `gfx2d::submit()`，获得抗锯齿圆角 + 竖直渐变 + 投影扩散 + 可选模糊。

⚠️ **必须先验证一件事（未验证项，我无法从静态代码确定）：**

`gfx2d` 的绘制点在 `eglSwapBuffers` 之前，宿主 HUD 的 Cmd 也在 swap 之前。**两者的先后顺序决定了谁盖住谁。** 如果 gfx2d 后画，会把宿主画的文字全部盖成色块；如果 gfx2d 先画，就能当“底层”。

验证方法（代码级，5 分钟）：

1. 造一个 `enable_gfx2d` 文件到数据目录
2. 临时在 `HudUi::submit()` 里加一句 `gfx2d::submit({{100, 100, 400, 200, 24, 0, 0xFF3399FF, 0xFF0055AA}});`
3. 编译部署，进游戏开面板
4. 观察：蓝色圆角矩形是**在文字下面**（成功，可以走这条路）还是**把文字盖住了**（需要另想办法）

如果被盖住，还有两条退路：

- **退路 A**：让 gfx2d 支持“只画不发光的暗色底”，再让宿主 Cmd 画亮色文字 —— 前提是 gfx2d 在宿主之前
- **退路 B**：把 gfx2d 的钩子从 `eglSwapBuffers` 改到宿主的 `kSigBegin`（绘制批次开始之前），保证先于 HUD 命令。这个改动在 `Gfx2D.cpp` 的 `install()` 里，需要换成宿主钩子注册方式

**方向 3：整体换渲染层（成本最高，风险最大）**

`WebUi.cpp`（740 行）已经存在，说明项目里有过“HTML 渲染层接管画面”的分支（`HudUi::submit()` 里有 `if (mSkipDraw)` 分支，注释写“外部渲染层（HTML）接管画面时只清脏标记、不提交任何图元”）。

**但从代码看这条路没有走通** —— 没有任何地方真正启用 WebUi 接管。如果走这条路，等于重写整个 UI，不建议。

### 7.3 建议的推进顺序

```
第 1 步  验证 gfx2d 的 z 序（上面方向 2 的 4 步验证）
第 2 步  按验证结果定路线（直接走 gfx2d / 先改钩子再走 gfx2d / 退回换素材）
第 3 步  先只改一处最容易看出差别的：大面板背景
第 4 步  真机验收 → 再铺开到按钮、卡片、列表行
```

**第 3 步不要一次全改。** 这个项目的 UI 有“我的/推荐/搜索/歌手/专辑/队列”六个视图，一次全改无法定位回归。

### 7.4 需要你补的用户信息

以下我没有依据，不能替你定：

- “更好看的 UI”具体指什么风格（拟物 / 扁平 / 毛玻璃 / 极简 / 赛博）
- 是否要跟随系统的深色模式（现有 `themeMode` 已经支持 0=跟随时间 1=日间 2=夜间）
- 是否需要动效（现有只有 `updateAnim` 的按下反馈和面板展开动画）
- 是否接受换字体

**开工第一步应该先问这四条，而不是先写代码。**

---

## 8. 下一步 B：多源

### 8.1 施工图已存在

`/storage/emulated/0/沉静式音乐模组开发/musicmod/docs/MULTI_SOURCE_DESIGN.md`（13308 字节，基于 v1.72 实测编写）。

### 8.2 文档里的核心结论（原文摘录）

**现状盘点：**

| 已有能力 | 位置 | 能否直接支撑多源 |
|---|---|---|
| `IMusicProvider` 抽象 | `MusicTypes.hpp:63` | **部分可用**，接口太薄（只有 name/available/tracks/streamUrl/lyric） |
| `AudioEngine::setProvider()` | `AudioEngine.hpp:23` | **单例语义**，只能挂一个 provider，必须改成注册表 |
| `AudioPlayer` 非单例类 | `AudioPlayer.hpp:11` | **可多实例**，这是无缝衔接的关键前提 |
| `beginPrepare` / `startPlayback` 异步 | `AudioPlayer.hpp:22-24` | **已具备**，预取下一首不需要新写底层 |
| `Track` 结构 | `MusicTypes.hpp:9` | **缺 `sourceId`**，跨源队列无法解析 |

> 结论：**骨架在，缺的是「Track 记住自己来自哪个源」和「引擎按源分发」这两件事。**

**地基改造（第一条必须做）：**

```cpp
struct Track {
  // ... 现有字段 ...
  // 新增：这条曲目来自哪个音源。
  // 队列跨源播放时必须靠它反查 provider 拿流地址，
  // 不能靠「当前选中的源」——那会在切源瞬间让队列里旧源的歌全部失效。
  std::string sourceId;
};
```

**音源接口要扩成 `IMusicSource`**（`id()` / 搜索 / 歌单 / 登录等），并让 `KugouProvider` 多重继承，不破坏现有实现。

### 8.3 现状代码事实

- `PlaylistProvider`（86 行）是框架默认实现，读 `<数据目录>/playlist.json`，`uri` 允许 http(s)，所以网络音频走同一条路径。
- `KugouProvider`（3038 行）是唯一真实音源。
- `AudioEngine::setProvider(IMusicProvider*)` 单指针，`main.cpp` 里挂的是酷狗。

### 8.4 开工顺序

```
1. 读 docs/MULTI_SOURCE_DESIGN.md 全文（13KB，半小时）
2. 先改 Track 加 sourceId，全部编译通过、行为不变（纯加字段）
3. 把 AudioEngine 的单 provider 改成注册表（保留 setProvider 兼容）
4. 抽 IMusicSource，让 KugouProvider 多重继承
5. 再加第二个源（选哪家要问用户，不能自己定）
```

**第 2 步必须单独发一版验证“行为完全不变”。** 加字段时任何一处拷贝漏了 `sourceId` 都会在切源时炸，但不会立刻显现。

---

## 9. 下一步 C：全景音效（射线）

### 9.1 用户原话

> 多源再下一步是全景音效就是如果玩家在密闭空间会有回音。我觉得这个可以用射线来解决。

### 9.2 当前音频链路（实测，这是最大障碍）

`AudioPlayer`（438 行）**走 JNI 调 Android `MediaPlayer`**：

```
AudioPlayer.cpp:80   playerClass = env->FindClass("android/media/MediaPlayer");
AudioPlayer.cpp:95   drainException(env, "NewObject MediaPlayer");
AudioPlayer.cpp:329  method = env->GetMethodID(cls, "setVolume", "(FF)V");
```

**这意味着现在拿不到 PCM 数据。** `MediaPlayer` 是黑盒，解码和输出都在 Java 层，无法在 C++ 里插入自己的 DSP（混响/延迟/滤波）。

### 9.3 三条可行路线（按成本排序）

**路线 1：`MediaPlayer` + `AudioEffect.EnvironmentalReverb`（成本最低，优先验证）**

Android 框架自带混响效果器，可以挂在指定 audio session 上。

关键事实：`MediaPlayer` 有 `getAudioSessionId()`，拿到 session id 后可以用 `android.media.audiofx.EnvironmentalReverb` 绑定。这样不需要解码 PCM，只调参数。

需要做的事：

```java
// Java 侧（通过 JNI 调用）
int sessionId = mediaPlayer.getAudioSessionId();
EnvironmentalReverb reverb = new EnvironmentalReverb(0, sessionId);
reverb.setEnabled(true);
reverb.setRoomLevel((short)(-1000));      // 房间大小感
reverb.setDecayTime((short)1500);         // 衰减时间 ms
reverb.setReverbLevel((short)(-600));     // 混响量
reverb.setDiffusion((short)1000);
```

⚠️ **未验证**：`EnvironmentalReverb` 在部分设备/系统版本上可能被厂商裁剪，需要在目标设备上先做能力探测（`AudioEffect.queryEffects()`）。

**路线 2：`MediaPlayer` + `PresetReverb`（更简单，但音质粗糙）**

只支持预设（`PRESET_LARGEHALL` / `PRESET_LARGEROOM` / `PRESET_MEDIUMROOM` / `PRESET_SMALLROOM` / `PRESET_PLATE` / `PRESET_NONE`）。可以按“空间开敞度”在几个预设之间切换或插值（插值不合法，只能切换 + 淡入淡出）。

**路线 3：自己解码 + `AudioTrack`（成本最高，音质上限最高）**

要引入解码库（FFmpeg 或 NDK MediaCodec），再自己写混响 DSP（Schroeder / Freeverb 结构，几百行）。这条路能把“射线检测空间”的结果映射成物理量的完整参数（早期反射延迟、混响时间 RT60、频率相关衰减）。但在手机上编译 FFmpeg 是重活，且 `.so` 会涨很多。

**建议先做路线 1 的能力探测，再决定。**

### 9.4 射线方案（用户的想法，方向正确）

**目标：判断玩家所处空间的开敞程度，映射成混响参数。**

已有的基础设施（本项目独占优势，别的 App 没有）：

- 已有 `kOffWorld = 0x1F0`（World 指针）与 `kOffCamera = 0x614`
- 已有 tick 钩子（20Hz）可以安全读世界数据
- 已有 SDK 结构访问工具（`peek<T>(ptr, offset)`）

需要做的事：

**第 1 步：找方块射线检测函数。**

在 `libminecraftpe.so` 里找。项目已有现成的签名扫描工具集（`musicmod/tools/scan_sig.py` / `scan_sig2.py` / `scan_buttons.py` / `str_of_so.py`），可以复用。

要找的目标函数特征：接受 (World*, from, to, 过滤规则) 返回命中结果。在 Bedrock 里通常是 `World::getBlock` 家族或 `BlockSource::clip`。

**第 2 步：设计采样方案。**

```
从玩家眼睛位置向 N 个方向发射射线（N = 6 或 8 或 12）
每个方向记录命中距离 d_i（未命中记为 maxDist）
开敞度 openness = mean(d_i) / maxDist
```

6 个方向：±X、±Y、±Z（成本最低，够用）
12 个方向：加入对角线（更平滑）

20Hz tick 里跑 6~12 条射线，成本可接受。

**第 3 步：映射到混响参数。**

| openness | 场景 | decayTime | reverbLevel |
|---|---|---|---|
| > 0.8 | 户外/大空间 | 800~1200 ms | 低（-1200） |
| 0.4~0.8 | 普通房间 | 1500~2000 ms | 中（-800） |
| 0.15~0.4 | 小房间/走廊 | 2000~2500 ms | 中高（-600） |
| < 0.15 | 密闭洞穴 | 3000~3500 ms | 高（-400） |

参数要做**平滑过渡**（一阶低通，时间常数 0.5~1.0 秒），不能突变 —— 否则玩家走过一道门会听到明显的“啪”一声。

**第 4 步：验收。**

必须能通过真机 A/B 对比：站在洞穴里 vs 站在野外，混响要有可辨识的差异；走过门时不出现爆音。

### 9.5 这一项的风险

- 射线函数不一定能靠 signature 精确找到，可能要多次尝试（项目历史上定位宿主函数靠 signature 匹配，成功率不是 100%）
- `EnvironmentalReverb` 可能被厂商裁剪
- 混响接线需要 `MediaPlayer` 的 session id，而当前 `AudioPlayer` 封装得比较紧（`mPlayer` 是 `jobject`），要加一个 `getAudioSessionId()` 方法
- 20Hz 跑射线会不会影响游戏帧率，需要实测

**建议：先做能力探测（射线函数能否找到 + EnvironmentalReverb 是否可用），两个都通了再写功能。** 探测失败就不要硬上，换路线 3 的成本会高一个数量级。

---

## 10. 踩坑清单（按严重度排序，全部是真实事故）

### 10.1 必读：这个项目有 5 次“上一版引入新问题”

| 事故 | 表现 | 根因 | 代价 |
|---|---|---|---|
| 1 | 字体镜像 + 字出现在身后 | `right/up` 只在生成时按当时朝向算，之后永久静止；玩家转身后文字列沿旧 `-X` 排列 = 左右镜像 | 排查方向错了 3 版，靠 Kimi 审查才纠正 |
| 2 | 关掉 3D 歌词还一直面向玩家 | 只冻结了位置，绘制侧仍无条件用每帧 `pose` | v1.93 修复 |
| 3 | “还是 360 度跟随” | 追赶块每帧把 anchor 重算成“相对当前相机的球坐标”，玩家转一圈字被搬一圈 | v1.95 修复 |
| 4 | 关闭按钮点不动 | 上一版加的兜底消费 `return true` 吃掉了按下事件 → `mTracking` 未置位 → 抬手阶段 `if (!mTracking) return false;` 挡住关闭键判定 | v1.99 修复 |
| 5 | 只有回弹过一次才会挤开 | 跟随循环里有**两处** early-continue，`patch97` 只替换了阈值 0.02 的那处，0.05 那处从未被触及 | v2.01 修复 |

### 10.2 五个“不验证就会错”的数值陷阱

**陷阱 1：半隐式欧拉在这套参数下无条件发散。**

```
k=144,  c=24, h=1/240   半隐式谱半径 1.0211
k=2304, c=96, h=1/240   半隐式谱半径 1.0891
k=2304, c=96, h=1/1000  半隐式谱半径 1.0202
```

缩小子步救不回来。必须显式欧拉。

**陷阱 2：弹簧符号写反 = 正反馈。**

```cpp
// 错误（会指数发散，实测 progress = -12841899%）
p.kK * (moveYaw - eYaw)
// 正确
kK * (eYaw - moveYaw)
```

**陷阱 3：`up` 的 y 分量必须取正。**

本项目 `Pixel::y` 向上为正，Muonium 像素 y 向下。写反了整行字会上下颠倒。

**陷阱 4：`pitch` 符号与屏幕位置的关系。**

```
pitch 增大 = 视线向下 = 屏幕下半
```

搞反过一次（v1.89 生成写在下方，用户报“字出现在身后”）。

**陷阱 5：`pitch` 越界会让字翻到背后。**

`camPitch + off` 超过 ±90 时 `cos(pitch)` 变号，`dir0` 的水平分量整体反向。必须夹到 ±85（v2.02 修复）。

### 10.3 触摸相关问题（共 4 次失败后解决）

**真正根因：绘制侧与触摸侧条件不一致。**

```cpp
// 绘制侧 HudUi.cpp:6536  —— 我的页不画列表
const bool drawList = (mTab != Tab::Mine) || (mQueueView == 1);

// 触摸侧 HudUi.cpp:5733  —— 原来没有任何页面判断
if (insideRect(x, y, listX, listY, listW, listHeightFor())) { ... mPendingIndex.store(index); }
```

“画的时候没有列表，点的时候还认列表” → 点空白命中隐形行 → 播放推荐页曲目。

**通用教训：触摸判定条件必须与绘制条件逐字一致。** 以后加任何触摸区域，先去绘制侧确认同一块区域在当前视图下是否真的画了。

### 10.4 修改代码的纪律（血泪换来的）

1. **改之前先 `grep_code` + `grep_context` 定位并理解上下文**，不要盲改。
2. **用 Python 补丁脚本，不用 `sed`。** 补丁脚本里必须带 read-back 断言：

```python
n = s.count(old)
assert n == 1, 'count=%d' % n          # 防止匹配 0 处或重复匹配
s = s.replace(old, new, 1)
io.open(P, 'w', encoding='utf-8').write(s)
c = io.open(P, encoding='utf-8').read()
assert 'kUpBias = 0.72f' in c          # 防止写入失败
print('OK')
```

**这个项目发生过一次“`gPlayerAddr.store` 根本没写进文件，load 永远得 nullptr”**，就是没有 read-back 断言。补上后立刻抓到。

3. **`assert count == 1` 会漏掉“字符串不完全相同”的同类代码。** 上面第 5 号事故就是这么来的：两处 early-continue 阈值分别是 `0.02f` 和 `0.05f`，补丁只匹配了一种。**替换前必须把同类模式全部 `grep` 一遍。**

4. **改完必须数值验证，不能只看“编译通过”。** 编译通过只能证明语法对，不能证明逻辑对。这个项目每一次事故都在“编译通过”之后。

5. **数值验证要写成脚本，不要一次性手算。** 已有 30+ 个 `tools/verify_*.py` 可以复用。

---

## 11. 工作纪律

### 11.1 工具使用

| 场景 | 用什么 |
|---|---|
| 编译、打包、跨实例文件操作 | `super_admin:terminal`（proot Ubuntu，有 python3） |
| Android 系统命令（`pm` / `am` / `cmd notification`） | `super_admin:shell`（Shizuku/Root） |
| 联网咨询外部模型 | `workbuddy_tools:wb_chat`，**必须显式传 `model="kimi-k3.1-pro"`**，否则报 400「model [] service info not found」 |

### 11.2 三遍自检 + 外部审查（用户明确要求过）

用户在本段对话中明确要求过两次：

> 「你给我检查三遍，做完之后，然后再交给 Kimi K3.1 Pro 检查两遍，每次不要发同样的提示词」

这个要求在实际执行中被证明有效 —— 两次外部审查都找到了 AI 自己遗漏的真缺陷（一次是半隐式欧拉发散，一次是稳态滞后 L = Ω/6）。**遇到涉及数值方法、坐标系、状态机的改动，建议沿用这个流程。**

### 11.3 部署与通知

- 三实例必须全部更新，md5 必须一致
- 已安装实例一个都不许删
- 用户在操作手机时只发 `cmd notification post`，不抢前台
- 所有产物进 `/storage/emulated/0/Download/沉浸播放/`

### 11.4 与用户沟通

- 用户是决策者与真机验收者。**技术方案可以自己定，产品取舍必须问。**
- 用户会明确指出“你上一轮改出了回归”。收到这类反馈时：先取证复现，再定位根因，不要急着改。
- 不确定的事直接说“不确定”，不编造。
- 用户不接受“简化版 / 演示版 / 框架版”。

### 11.5 禁止事项

- 不用 `set -e`（终端会话会卡死）
- 不在 `super_admin:shell` 里跑需要 python3 的命令
- 不修改 `Android/media/.../mods/MusicModData/ui.json` 之外的用户数据
- 不删除任何已安装实例

---

## 12. 接手后的第一个动作清单

```
□ 1. 读第 1 节路径表，确认所有路径可达
      ls /storage/emulated/0/沉静式音乐模组开发/musicmod/src
      ls /storage/emulated/0/Download/沉浸播放/ | tail -6

□ 2. 确认当前版本
      md5sum /storage/emulated/0/沉静式音乐模组开发/musicmod/build/final/libmusicmod.so
      应为 2873ec1a423b810b41787d5e1204fba5

□ 3. 确认三实例一致
      见 2.3 的核对命令，三处都应为 2873ec1a

□ 4. 确认能编译（不改任何代码，先跑一次 build.sh）
      见 2.2

□ 5. 读 docs/MULTI_SOURCE_DESIGN.md（为下一步 B 做准备，13KB）

□ 6. 向用户确认第 7.4 节的四个 UI 问题，再动手写 UI 代码

□ 7. 动手前重读第 6 节（红线）和第 10 节（踩坑）
```

---

## 13. 本次（v2.02）交付清单

| 项 | 值 |
|---|---|
| 版本 | 2.02 |
| md5 | `2873ec1a423b810b41787d5e1204fba5` |
| 变更 | `kUpBias = 0.72f`（上半屏概率 30% → 72%）；`kPitchLimitDeg = 85.0f` 越界翻转保护 |
| 补丁脚本 | `/storage/emulated/0/沉静式音乐模组开发/musicmod/tools/patch102_upbias.py` |
| 发布目录 | `/storage/emulated/0/Download/沉浸播放/沉浸播放-v2.02-2873ec1a/` |
| 安装包 | `/storage/emulated/0/Download/沉浸播放/沉浸播放-v2.02-2873ec1a.levipack`（10675564 字节） |
| 三实例 | 21.1 / 60.4 / 62.1 全部 `2873ec1a` |
| 验证 | 上半屏 72.1%（20 万次抽样）；保护区违例 0；极端俯仰 21 组违例 0；`\|pitch\| ≥ 89.9` 计数 0 |
| 真机验收 | **用户确认通过** |

---

## 14. 上一轮对话的关键数值档案（备查）

### 弹簧阶跃响应（ω=10, ζ=0.50，实测）

| 时间 | 进度 |
|---|---|
| 0.22 s | 约 79.7% |
| **0.35 s** | **约 117.5%（峰值，超调 17.5%）** |
| 0.8 s | 约 93% |
| 1.8 s | 约 99.7% |

理论超调 16.3%、峰时理论接近实测、`|λ| = 0.9798`。

### ω 对稳态滞后与出屏的影响（闭环仿真，178fps、2.0°/帧）

| ω | 字相对视线 | +12° 字宽后 | 判据 57.27° |
|---|---|---|---|
| 12 | 53.51° | 65.51° | 出屏 8.24° ✗ |
| 48 | 42.38° | 54.38° | 安全 ✓ |
| 96 | 44.30° | 56.30° | 安全 ✓ |

（后来 ω 降到 10 是为了“中速不硬拽”，配合 `kKeepInView` 默认关，出屏问题由开关解决。）

### 挤出速度对耗时的影响（162 fps、中心被压住）

| `kPushDegPerSec` | 推出 14° 用时 |
|---|---|
| 25 | 0.56 s |
| **45** | **0.33 s** |
| 80 | 0.18 s |

---

## 15. 联系方式与外部依赖

| 依赖 | 说明 |
|---|---|
| 酷狗概念版接口 | 逆向实现，在 `KugouProvider.cpp`。接口可能随时变更 |
| `embed/libkugou_server.so` | 内嵌服务库，运行时解压到应用私有 cache 并 `chmod 0500` 后 `dlopen`。`runtime.zip` 必须是 STORED 不压缩（解压端只实现 store 解析，不做 inflate，省掉 zlib） |
| LeviLauncher | 宿主。模组目录名按 lifecycle mod 名注册，各实例不统一 |
| Minecraft 基岩版 | 1.26.21.* / 1.26.60.* / 1.26.62.*。SDK 结构偏移硬编码在 `WorldMesh.cpp:74~80`，**宿主版本升级后必须重新扫描验证** |
| WorkBuddy（Kimi K3.1 Pro） | 外部代码审查。`wb_chat` 必须传 `model="kimi-k3.1-pro"` |

---

*本文所有行号、路径、常量均在 v2.02 源码上实测。标注“约”的行号可能因后续编辑偏移。标注“未验证”的结论尚未在真机或运行时确认，不得直接当作事实使用。*
