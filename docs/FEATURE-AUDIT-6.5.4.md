# 6.5.4 修复核对
- 跑动后退：mask bit10 关闭时 `setWorldAdaptiveStrength` 写 0；开关/强度变化 `sWorldTextDirty` 重建当前 3D 行。
- 胶囊位置：attach 首帧前 `loadPositionsIfNeeded`；Circle 首帧使用保存的 sBarX/sBarY；拖动 Circle 落盘，与 Bar 共用位置。
- 胶囊占位：CirclePillView 在 !playing 或空歌名时用大面板同款 music-note（0.44 比例/同灰）；仅播放时显示歌名首字。
- 验证：build/package 通过；未做目标机回归。
