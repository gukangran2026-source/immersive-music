# 6.4.6 功能与清理核对

## 已删除（不得残留）
- 音效增益：预增益、自动增益补偿、`sFxPreamp`/`fxPreamp`/`preampGain`/`preampDb`/`audio.preamp`/`ui_fx_preamp`/预增益 UI 与文案全部删除。`applyPlayerVolume` 只应用用户音量，不再参与任何效果增益。
- 3D 厚度/描边/阴影与整行波浪/呼吸仍保持 6.4.4 的删除状态。

## 本轮新增/修复
- 歌词页标题栏：`translate`、`romanization` 两个矢量按钮（Lucide `languages`/`case-sensitive`，24px、2px 圆头描边），默认开；关掉后翻译/罗马音行和 60dp 加高一起消失。
- 酷狗 KRC `[language:]` 支持实际结构 `{"content":[{type,lyricContent}],"version":1}`；type 0=音译/罗马音、type 1=意译。修复《打上花火》等 KRC 无翻译/罗马音。
- 3D 翻译/罗马音独立开关保持默认关；2D 按钮与 3D 开关互不影响。
- 命名队列：旧 `歌手 - 歌名` 标题还原；缺封面/元数据按来源补全（酷狗 `getSongInfo`、网易云 song detail、QQ `fgc_play_single_song`）；封面 URL 持久化；队列行显示封面，失败回退来源图标。
- 设置子页（3D/音效/悬浮歌词/账号/源选择）打开/关闭动画与播放队列统一：scaleX 0.92 + 右滑淡入/淡出。
- 图标表 39 个（新增 translate/romanization）；`IconPaths.java` 由生成器重生成。

## 保留
- 音效 EQ 预设/手动 5 段、BassBoost、PresetReverb、Virtualizer、显式 STREAM_MUSIC。
- 默认 3D/逐词、跟随组 5 项、逐字抖动/合并/弹出开；字体发光/穿墙/方向锁定/翻译/罗马音/悬浮歌词关；字体内置。
- 列表骨架加载（仅当前 tab 等待网络）、加号/收藏热区 48dp 右移。

## 未验证
- 目标机未回归：音效增益删除后是否完全无残留影响、2D 翻译/罗马音按钮与 KRC 数据、队列封面与元数据补全、设置子页/队列动画、图标渲染。
