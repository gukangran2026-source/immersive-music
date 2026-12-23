# 6.4.1–6.4.4 设置与功能空壳排查

排查范围：`ui_shell/java`、`src/java/com/immersive/rewrite`、`src/WorldMesh.cpp`。结论按「已删/已修/仍存在」分。

## 已从设置中删除的空壳（无实际行为）
| 项 | 证据 | 处理 |
|---|---|---|
| 旧空间混响开关 | 原 `sReverb` 只读写状态位，没有 AudioEffect | UI 旧开关删除；6.4.2 改为音效页里真实的 `sFxReverb -> PresetReverb` |
| 上传听歌数据 | 没有上传请求/端点/网络调用，仅 `sUpload` 状态位 | 删除设置行、“我的”页开关和语言项；保留旧字段 |
| 上下跟随 | `setWorldFollowV` 是空函数；`WorldMesh` 的跟随逻辑始终把 `dEye.y` 一起平移 | 删除开关；竖向跟随仍随“跟随玩家”生效 |

## 已修复/已补成真实行为（6.4.1–6.4.2）
- **自动播放**：原 `sAutoPlay` 只是状态位。6.4.2 由 C++ `World.worldPresent()` 检测进入世界边沿，进入世界后调用播放（未播放时恢复/开播）。重新放回“播放”组，标签为“进入世界自动播放”。
- **离开世界继续播放**：原本只影响暂停菜单是否隐藏面板。6.4.2 在离开世界边沿按设置暂停/保留播放器；重新进入且自动播放开启时恢复。标签现在对应真实音频行为。
- **真实空间混响/混音**：新“音效与混音”页用 `Equalizer`、`BassBoost`、`PresetReverb`、`Virtualizer` 挂到 MediaPlayer 的 audio session；6.4.4 起均衡器支持预设与手动 5 段（60/230/910/3600/14000Hz，±10dB）互斥模式，另有低音增强/混响/空间感；显式 STREAM_MUSIC、效果增益补偿。
- **歌曲行爱心**：原 `favtrack` 占位和 toast 删除；改为按行标题/艺术家写本地 `nightdeck_favs`，播放器爱心与行爱心同步。`playnext` 占位动作删除。
- **弹出/消失预设**：新增弹出：弹跳/放大/上浮/单字出现；消失：炸散/上浮/下坠/收缩/淡出，在“特效”组。整行波浪与呼吸在 6.4.4 删除。
- **3D 厚度/描边/阴影回退**：6.4.2 的 C++ pass、JNI、设置项、持久化、翻译、UI 入口在 6.4.4 全部删除；源码 grep 已无 `gDepth/gOutline/gShadow/setWorldDepth/setWorldOutline/setWorldShadow`。

## 仍存在
1. **旧混响/上传后端字段**：`sAutoPlay` 已真实使用；`sReverb`、`sUpload` 和旧动作解析/持久化仍在（UI 已不再显示，属于兼容残留）。旧 `sReverb` 与新的 `sFxReverb` 是两套字段。
2. **`UiState.visibleQueue` 筛选项**：`filter` 没有 UI 入口，`visibleQueue` 直接返回 `queue`，属于旧骨架。
3. **源级收藏**：行/播放器爱心是本地喜欢，未写回 QQ/网易云/酷狗“我喜欢”；收藏页的云端歌单列表走 `openPlaylistAsync`，是另一套实现。
4. **`wFollowV` 旧位**：UI 开关已删，native 兼容入口仍为空。

## 已验证仍有行为
对过 `WorldMesh.cpp` 的读点：世界内 3D、逐词显示、字体发光、穿墙可见、跟随玩家、随视角转动、视野拉回、跟随惯性、方向锁定、跑动后退、逐字抖动、相邻字合并、弹出预设、照亮地面、6 个数值滑块均有实际消费点；音频页四个效果与手动均衡器、自动播放/离开世界续播、行爱心本地喜欢均有代码路径。
