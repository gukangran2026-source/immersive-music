# 6.5.2 修复核对

## QQ 收藏根因
- 6.5.1 及以前的 `httpBytes()` 按正则换行切 header，但 QQ 写请求 `hdr` 用的是字面量 `\n` 分隔。
- 结果整串 `Accept: ...\nContent-Type...\nCookie: ...` 被当成一个 Accept 头，**Cookie/Origin/Referer 都没设**；QQ musics 写接口因此失败，而读收藏走 `http()` 是正常的。
- 现改为与 `http()` 相同的按字面 `\n` 切分；QQ 写请求现在会带 Cookie。
- 用当前设备 `qq_cookie` 做了等价请求：读 false → Add → 读 true → Del → 读 false，已恢复。
- 酷狗用当前 `kg_c_token` 等价请求：读 count 55 → Add → count 56/hash 存在 → Del(fid=1234) → count 55/hash 不存在，已恢复；写用数字 listid、读用 v4。
- 网易云保持 `playlist/manipulate/tracks`。
- 未登录源现在先给“请先登录音源账号”，避免把未登录误报成接口失败。当前设备只有概念版酷狗 token，无标准酷狗 token；标准酷狗需先登录，概念 token 不能用于标准 appid（读接口 20017 已验证）。

## 胶囊宽度动画
- 小面板→胶囊：不重建目标，旧条逐帧收窄宽度到圆直径，内容淡出；300ms，easeInOutQuad；收完重建圆。
- 胶囊→歌名条：目标内容先建好，从圆直径向右展开到 d+ext；380ms；圆胶囊子 View 尺寸/位置不变，不拉伸、不缩放。
- 圆胶囊→歌名条：歌名段从圆心开始垫在圆下面，圆画在上层；拼接处是一个连续药丸；只显示歌名。
- 胶囊提示连续切歌：宽度从当前药丸宽度重新长/缩到新歌名宽度。
- 增加 `sPillAnim` 后，帧循环、snap、idle、notify 调度都避开动画中状态，避免被归位逻辑打断。
- 颜色/背景：歌名段用 `C_CARD`，左角直、右角圆，和 CirclePill 同色。

## 英文覆盖
- `Lang.t` 改为**最长键优先**，修复「悬浮歌词」被「歌词」先拆成「悬浮Lyrics」等一批部分翻译。
- 新增胶囊/小面板/3D方案/颜色名/单位/原生命令 Toast/短标签精确翻译。
- 短标签 `待机/歌源/词/音/透/收/中文` 只做精确匹配，不做单字替换，避免误伤「音乐/音量/透明」等词。
- 原生命令层 `toast()` 经 `UiShell.translateText()` 走同一词典；UI 自己的 `showToast()` 也翻译。
- 界面语言标签支持「界面语言：中文/English」。
- 未做目标机英文全页截图回看；已用 JVM 单测验证代表词条输出。

## 验证
- 最终 `sh build.sh` 通过（UI DEX/classes.dex/.so）。
- 未做目标机真机回归；重点：QQ 收藏、酷狗概念收藏、胶囊链动画、药丸延伸动画、英文整页与 Toast。
