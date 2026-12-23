# 夜航电台 · 图标使用清单

来源：`/data/user/0/ai.antigem/files/home/.dsh/workspaces/incoming/输入/music-player-icons`（56 语义 × outline/solid，v1.0.0）。

- 本轮按设计用途拷贝 **35 个** 输入图标到本目录（30 outline + 5 solid）。
- 输入集没有的 **2 个自绘 SVG**：`library.svg`、`queue-bars.svg`（放在 `outline/`）。
- 另外 2 个 Lucide 图标：`translate.svg`（languages）、`romanization.svg`（case-sensitive）。
- 合计 39 个文件；全部 24×24 网格、2px 圆头描边、只使用 `currentColor` / `none`。
- 输入图标里，`heart` 路径参考 Tabler Icons（MIT）；`window-pin` 路径参考 Lucide（ISC）；`translate`/`romanization` 参考 Lucide（ISC）；其余输入图标为图标包自绘（可作 CC0/MIT）。2 个自绘图标为本设计自绘。分发时保留本说明与上游 README 的许可信息。

## 变体规则

| 用途 | 变体 |
|---|---|
| 播放 / 暂停 / 上一首 / 下一首 | `solid/play`、`solid/pause`、`solid/previous`、`solid/next` |
| 收藏 已点亮 | `solid/heart-filled` |
| 其余所有图标 | `outline/` |
| 3 个自绘图标 | 仅 outline（设计里无实心激活态） |

## 用途 → 文件

| UI 位置 / 语义 | 文件 | 来源 |
|---|---|---|
| 播放 / 暂停（Deck 主按钮、Pill） | `solid/play.svg`、`solid/pause.svg` | 输入包 |
| 上一首 / 下一首 | `solid/previous.svg`、`solid/next.svg` | 输入包 |
| 收藏（未 / 已） | `outline/heart.svg`、`solid/heart-filled.svg` | 输入包 |
| 播放模式：顺序 / 单曲 / 随机 | `outline/repeat.svg`、`outline/repeat-one.svg`、`outline/shuffle.svg` | 输入包 |
| 音乐库入口（顶栏） | `outline/playlist.svg` | 输入包 |
| 队列 | `outline/queue.svg` | 输入包 |
| 歌词 | `outline/lyrics.svg` | **自绘** |
| 设置 | `outline/settings.svg` | 输入包 |
| 音效 | `outline/equalizer.svg` | 输入包 |
| 音量 高 / 低 / 静音 | `outline/volume-high.svg`、`volume-low.svg`、`volume-mute.svg` | 输入包 |
| 展开（Pill → Deck） | `outline/window-fullscreen.svg` | 输入包 |
| 收起到 Pill | `outline/window-minimize.svg` | 输入包 |
| 固定窗口 | `outline/window-pin.svg` | 输入包 |
| 搜索 | `outline/search.svg` | 输入包 |
| 返回 | `outline/chevron-left.svg` | 输入包 |
| 进入子页 / 行尾箭头 | `outline/chevron-right.svg` | 输入包 |
| 折叠/展开组 | `outline/chevron-up.svg`、`chevron-down.svg` | 输入包 |
| 关闭 | `outline/close.svg` | 输入包 |
| 勾选（当前音源等） | `outline/check.svg` | 输入包 |
| 顶栏拖拽把手 | `outline/drag-handle.svg` | 输入包 |
| 3D 歌词设置 | `outline/cube.svg` | **自绘** |
| 扫码 / 二维码 | `outline/qr.svg` | **自绘** |
| 登录按钮 | `outline/login.svg` | 输入包 |
| 歌词页翻译按钮 | `outline/translate.svg` | Lucide `languages` |
| 歌词页罗马音按钮 | `outline/romanization.svg` | Lucide `case-sensitive` |
| 账户 / 我的 | `outline/user-circle.svg` | 输入包 |
| 缺封面占位 | `outline/album.svg`、`outline/music-note.svg` | 输入包 |
| 行尾更多 | `outline/more-horizontal.svg` | 输入包 |
| 排序 | `outline/sort.svg` | 输入包 |

## 自绘图标规格

| 文件 | 内容 | stroke 外沿范围（本工具估算） |
|---|---|---|
| `lyrics.svg` | 气泡 + 两行文字线 | x 3.0–21.0，y 4.5–20.4 |
| `cube.svg` | 等距立方体（3D 歌词） | x 3.6–20.4，y 2.6–21.4 |
| `qr.svg` | 三角定位块 + 少量码点 | x 3.5–20.5，y 3.5–20.5 |

全部在 24×24 画布内、离边 ≥2px 安全区；只用 `path` 与 `currentColor`；无渐变、无 mask、无文字、无硬编码颜色。

## 检查记录

- 39 个 SVG 全部 XML 解析通过；`fill`/`stroke` 只出现 `none` / `currentColor`。
- 选用输入图标无 `<rect>`/`<line>` 等不支持元素，可用输入包自带的纯 Python 光栅器预览。
- 3 个自绘图标已用同一光栅器渲染进 `../icon-sheet.png` 查看；外沿范围如上。
- **未做**：Android VectorDrawable 转换与真机渲染检查；实现时转换后需在目标机复核笔画粗细（2px 线重在深色背景上的可读性）。

## 静态图

- `../icon-sheet.png`：本轮 39 个图标的深色背景总览（Pillow + 输入包光栅器）。

## 追加（2026-12-22）

- `outline/queue-bars.svg`：自绘「三横杠」播放队列图标（无加号），用于 Deck/Station 工具行；
  由 `tools/gen_icon_paths.py` 并入 `IconPaths.java`。输入图标包中的 `queue`（带加号）保留但不再用于播放器工具。

## 第四轮（2026-12-22）

- 从输入图标集补入 `outline/plus.svg`、`outline/trash.svg`（同样 24 网格/2px 圆头）。
- 自绘 `outline/library.svg`：四个圆角格子，替换顶部音乐库按钮的 `playlist`（用户要求重绘音乐库图标，风格对齐输入集）。
- 自绘 `outline/queue-bars.svg`：三横杠无加号（用户要求）。
- 歌词工具改用输入集的 `music-note`；旧的 `lyrics`、`cube`、`qr` 已从图标表移除（备份在 `dist/历史/`）。活动 UI 的自绘图标只剩 `library` 与 `queue-bars`。
- `IconPaths.java` 重生成后共 39 个图标；`SourceLogos.java` 的音源标志改由用户四个 SVG 直接栅格化 192px。
