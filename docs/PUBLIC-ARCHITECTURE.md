# 沉浸播放公开版架构

## 模块边界

- `src/host.cpp`：preloader 注册、Activity/JNI 桥、世界渲染入口。
- `src/WorldMesh.cpp`：3D 歌词渲染和版本签名；没有账号、网络或 UI 业务。
- `src/java/com/immersive/rewrite/Backend.java`：播放、曲库、收藏和歌词编排；新的横切功能优先抽成同目录的小模块。
- `AccountData` / `AccountStore`：账号字段、音源身份、合并和明文 JSON 存储。
- `AccountDocuments` / `AccountBackup`：系统文件选择器、导入预览、白名单解析和导出。
- `AccountProfiles` / `AccountStatus` / `AccountExpiry`：资料刷新、到期状态、主页提醒和可证据期限。
- `MusicHttp` / `MusicSource`：网络公共实现和源名称，避免在业务方法内重复拼接请求头。
- `ui_shell/java/com/immersive/music/ui/GamepadController.java`：控制器按键、摇杆、阈值和重复节流。
- `UiShell.java`：页面状态机和输入动作的唯一汇合点；手柄不直接操作后端 JNI。

## 维护规则

1. 新增账号字段先改 `AccountData`，不要在 `Backend` 再加独立静态字段。
2. 新增外部请求先复用 `MusicHttp`，业务模块只处理 URL、参数和响应。
3. 新增手柄动作先在 `GamepadController` 做输入归一化，再在 `UiShell` 处理状态。
4. 收藏写入必须回读确认；网络成功不等于账号业务成功。
5. 期限没有服务端证据时显示“未提供”，不根据平台经验猜过期日期。
6. 公开源码包不包含账号、日志、构建目录、历史备份、旧安装包、生成 DEX/so 或测试音频。

## 手柄验收

- XInput、PS、通用蓝牙三类设备均应映射到 Android 标准按键/轴；不存在厂商名硬编码。
- 左摇杆漂移不应移动选择；越过阈值后每 120ms 最多移动一格。
- 列表选择、歌单进入、返回行、本地目录行、账号页和设置子页均能用 A/B 完成。
- 触屏、键盘、系统 Back 和搜索输入框不被控制器层误拦截。
