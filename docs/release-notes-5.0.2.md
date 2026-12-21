**作者**：gukangran2026-source、Jeno081209

## 安装前必读：两套 ABI

| 套 | 资产文件名 | ABI 标记 | libmusicmod.so md5 |
|---|---|---|---|
| A（推荐先试） | `ImmersiveMusic-v5.0.2-LLVM19.levipack` | `ne190000` | `9a032d2b` |
| B | `ImmersiveMusic-v5.0.2-LLVM18.levipack` | `ne180000` | `4e1c3ef5` |

两套功能完全相同，只有 C++ 运行库 ABI 不同；装错会崩，只装与宿主匹配的那一套。

---

## v5.0.2 修复

### 字体发光间歇性熄灭

旧实现把柔光层和普通文字的低覆盖度档共用同一个自适应降档条件：

```cpp
if (band == 0 && gLyricCostEma > 0.6f) continue;
```

`gLyricCostEma` 是最近 2 秒的歌词渲染耗时均值。一旦某次性能计时超过阈值，5 层柔光全都以 `band == 0` 被整层跳过，看起来就是发光“时不时灭一下”。

修复：自适应降档只跳过普通文字的低覆盖度档，柔光层始终绘制：

```cpp
if (!glowPass && band == 0 && gLyricCostEma > 0.6f) continue;
```

### 3D 歌词逐字抖动

Java 3D 设置页之前没有“逐字抖动”开关，C++ 虽然支持 `charWiggle`，但 Java 侧 `setWorld` 的 mask 里也没有对应位，导致无法在设置页看到/切换。本版补回：

- Java 设置页新增“逐字抖动”开关；
- `worldSettingsSnapshot` 新增 `1 << 13`；
- `UiShell.setWorld` 读取该位；
- `applyWorldSetting("wiggle")` 同步到 `setWorldWiggle`。

旧配置里 `charWiggle=0` 的实例默认仍是关，进 3D 设置页打开“逐字抖动”即可恢复。

### 照亮地面改回开关

按用户要求，把占位按钮改回开关，名称后加“（正在开发中）”：

```
照亮地面（正在开发中）
```

- 开关可切换并保存状态；
- 实际渲染仍暂不生效（WorldMesh 侧继续强制关闭旧地面光斑）；
- 打开时提示“照亮地面还在开发中，暂时不会生效”。

---

## v5.0.1 / v5.0.0 已有内容

- 修复内置字体路径（`<模组目录>/fonts/`），解决部分设备完全没有 3D 歌词；
- 新增 `<模组目录>/沉浸播放_错误日志.log`：只记录错误、自动脱敏、30 秒去重、512KB 轮转；
- 3D 歌词柔光扩散重做；
- 换源超过 5 秒撤掉覆盖层并静默加载；
- 无网络自动切回本地音乐；
- 歌单映射对齐 MD3 Music；
- 本地音乐目录迁入模组目录；
- 网易云扫码登录恢复公开接口；
- 音量回弹、列表字号、退出登录入口、换源清二维码等修复；
- 支持版本：`1.26.60.4 / 1.26.62.1 / 1.26.66.1 / 1.26.70.3`。

---

## 资产说明

| 文件 | 说明 |
|---|---|
| `ImmersiveMusic-v5.0.2-LLVM19.levipack` | LLVM19 套（推荐先试），包内目录 `沉浸播放/` |
| `ImmersiveMusic-v5.0.2-LLVM18.levipack` | LLVM18 套，包内目录 `沉浸播放/` |
| `ImmersiveMusic-v5.0.2-Full.zip` | 上面 2 个包 + 导入说明 + 自查脚本 + 完整源码 |
| `SelfCheck.sh` | 安装自查脚本 |

发布包内不包含 `data/`、`ui.json`、`session.json` 或任何 token/cookie。

## 验证数据

```
LLVM19   md5 9a032d2b   ne190000=1  ne180000=0
LLVM18   md5 4e1c3ef5   ne190000=0  ne180000=1
链接期门禁              未定义符号 306 个，全部为系统符号
本机 8 个实例            已部署 9a032d2b 并回读一致
```