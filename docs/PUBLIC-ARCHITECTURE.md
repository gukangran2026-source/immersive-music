# 沉浸播放公开版架构（6.7.41）

## 模块边界

- `src/host.cpp`：preloader 注册、Activity 探测与 JNI 桥、dex 加载、世界渲染与界面门控入口。
- `src/WorldMesh.cpp/.hpp`：3D 世界歌词渲染与游戏版本签名；不含账号、网络或 UI 业务。
- `src/FontPick.cpp/.hpp`：3D 字体选择（内置/系统/导入）与 `/system/fonts` 动态扫描回退。
- `src/java/com/immersive/rewrite/Backend.java`：核心后端——音源、推荐、今日歌单、播放队列、歌词、收藏、账号、设置与 UI 状态驱动。
- `MusicHttp.java`：网络公共实现（HTTP 请求、头拆分、重试与读取）。
- `AccountStore.java`：各音源凭据与到期信息的 SharedPreferences 存取。
- `World.java`：3D 歌词 native 桥。
- `ui_shell/java/com/immersive/music/ui/`：原生 Android View UI：
  - `UiShell.java`：页面状态机、输入动作汇合点（不直接操作后端 JNI，统一经 `NativeSink`）；
  - `LegacyLayout.java` / `ComponentFactory.java`：夜航电台布局与 Canvas 自绘控件；
  - `FormState.java` / `UiState.java`：面板形态与状态绑定；
  - `GamepadController.java`：手柄按键、摇杆、阈值和重复节流；
  - `CoverArt.java`：封面内存缓存；`SourceLogos.java`：音源图标；`Lang.java`：中英词条。

## 维护规则

1. 新增界面开关必须归入设置页对应分组，并补齐中英文词条（`Lang.java`）。
2. 今日歌单以「源 + 页签身份键」为唯一键（`t0..t3` 固定档 / `pin<md5前8>` 置顶歌单）；同一天只追加去重、不覆盖，跨天才整份刷新。
3. 收藏写入必须回读确认；网络成功不等于账号业务成功。
4. 期限没有服务端证据时显示「未提供」，不推算日期。
5. 版本号三处同步：`package.sh`、`mod/manifest.json`、`Backend.java` 的 `SELFTEST <ver> start`。
6. 公开源码包不包含账号、日志、构建目录、历史备份、旧安装包、生成 DEX/so 或测试音频。

## 手柄验收（未实机验证）

- XInput、PS、通用蓝牙三类设备均应映射到 Android 标准按键/轴；不存在厂商名硬编码。
- 左摇杆漂移不应移动选择；越过阈值后每 120ms 最多移动一格。
- 列表选择、歌单进入、返回行、本地目录行、账号页和设置子页均能用 A/B 完成。
- 触屏、键盘、系统 Back 和搜索输入框不被控制器层误拦截。
