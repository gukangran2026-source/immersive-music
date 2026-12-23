# 6.4.7 功能与清理核对

## 音效与混音：只留空占位
- 删除全部实际音频处理：`Equalizer`、`BassBoost`、`PresetReverb`、`Virtualizer` 的 import/创建/挂载/释放/警告，以及 `sFx*`、手动 5 段/预设算法、音频动作、持久化和 UI 控件。
- 设置 → 播放 →「音效与混音」入口保留；子页 `fillAudioSheet` 为空占位，不再有滑条/分段/文字。
- 保留 `MediaPlayer.setAudioStreamType(AudioManager.STREAM_MUSIC)` 与用户音量；不创建任何 AudioEffect。
- 代码检索 `AudioEffect|Equalizer|BassBoost|PresetReverb|Virtualizer|sFx|setAudioFx|fxEq|audio.eq|audio.band|audio.bass|audio.reverb|audio.space` 无命中（仅历史文档/历史包保留）。
- 旧 `ui_fx_*` 配置键不再读写；旧「空间混响」隐藏字段未接任何音效。

## 队列音源徽标
- 有封面时 40dp 封面右下角叠 18dp 圆形音源徽标（`SourceLogos`，2dp 内边距）；无封面/加载失败回退 24dp 音源图标。
- 仍使用封面异步缓存；来源图标与封面同时可见。

## 设置子页动画（与队列子页一致）
- 队列面板点 Default 进入歌曲层：标题/卡片不动，内容视口 `alpha 0→1`、`translationX ±16dp→0`，190ms Decelerate(1.5)。
- 设置→3D/音效/悬浮歌词：改用同一内容视口动画。关闭这些子页时立即返回设置，由设置页内容反向滑入；不再整卡 scaleX。
- `accounts/source` 等没有设置底层的入口仍用原卡片滑入；`settings`/子页内部重建不重播。

## 歌词副行动态行高
- 行高从固定 60dp 改为 `28 + 15 * 可见副行数`：0 行 28dp、1 行 43dp、2 行 58dp。
- 每个歌词行按该行实际存在的翻译/罗马音数量，把主行和可见副行在行内垂直居中；关闭/无数据时不占 60dp。
- 主行字号 15sp、翻译 10.5sp、罗马音 9.5sp；2D 按钮默认开、3D 开关独立保持。

## 验证
- `sh build.sh` 通过；无 AudioEffect 编译依赖。
- 未做目标机真机回归：空音效页、队列徽标、序列化子页内容动画、动态行高与 3D/2D 开关联动。
