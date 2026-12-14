## 安装前必读：两套 ABI，选错装上也用不了

本版本提供两套构建，功能完全相同，只有 C++ 运行库 ABI 不同：

| 套 | 文件名标记 | ABI 标记 | libmusicmod.so |
|---|---|---|---|
| A | `1c6ff5b6` | `ne190000` | 12,527,880 B |
| B | `d120e5f0` | `ne180000` | 6,497,328 B |

**不要按启动器版本号猜该装哪套。** 实测出现过「同样是 LeviLauncher 1.7.1，一个用户能用、一个不能用」——版本号相同不代表 preloader 的 libc++ 版本相同。

可靠判断（需要 root / Shizuku）：

```bash
PID=$(pidof com.mojang.minecraftpe)
P=$(grep libpreloader.so /proc/$PID/maps | head -1 | sed 's/.* //')
strings "$P" | grep -c ne190000   # >0 -> 装 A 套
strings "$P" | grep -c ne180000   # >0 -> 装 B 套
```

---

## 本版改动：修「歌单跨歌源播放偶发报没有版权」

### 现象

队列里混有多个音源的曲目时（例如先播酷狗概念版的歌单，中途把前台音源切到网易云或本地），播到其中某首会提示「当前曲目没有播放版权」，但该曲在原音源下本来是能播的。

### 根因（两层，均已确证）

**第一层：多源解析器登记表其实是空的。**

`main.cpp` 的 `load()` 里原本有一段：

```cpp
if (mEngine != nullptr) {
    mEngine->setProviderFor("netease", mNetease.get());
    ...
}
```

但 `AudioEngine` 要到 `enable()` 里才 `make_unique`。`load()` 运行时 `mEngine` 恒为 `nullptr`，这个 `if` 永远不成立——**这一段从 4.3.2 多源改造以来一次都没执行过**。

**第二层：唯一生效的注册用错了键名。**

`run()` 里 `kugouReady` 为真时只注册了 `"kugou"`。而 `KugouProvider` 产出的每条曲目（歌单、红心、搜索、歌手页、相似续接，共 8 处构造点）`source` 都是 `"kugoucon"`。`"kugoucon"` 从来没有被登记过。

两层叠加后的行为：跨源队列播到 `kugoucon` 曲目时，`resolveUri()` / `providerFor()` 查表未命中，就**静默回落到当前前台源**——把酷狗 hash 当成网易云歌曲 id 去请求播放地址（或当成本地文件路径），返回必然为空，于是播放器报「当前曲目没有播放版权」。

所以这是「显示的是版权问题，实际是路由问题」。

### 修复

1. 多源登记移到 `enable()` 里 `AudioEngine` 构造之后，统一登记 5 个键，键名与各 Provider 实际写入的 `Track.source` 逐字对齐：

   | 键 | Provider | 曲目 source 来源 |
   |---|---|---|
   | `kugoucon` | KugouProvider（概念版服务库） | 歌单/红心/搜索/歌手/相似 |
   | `kugou` | KugouWebProvider（网页接口） | 搜索/榜单/歌单 |
   | `netease` | NeteaseProvider | 搜索/歌单/推荐/每日 |
   | `local` | LocalProvider | 本地目录扫描 |
   | `qq` | QqProvider | QQ 搜索 |

2. 同一位置补上 `KugouWebProvider::setFallbackProvider(mKugou)`。它原来也在那个死块里，因此 `mFallback` 一直是空指针，网页版付费曲的服务库兜底从未生效过。
3. 删掉 `run()` 里对 `"kugou"` 键的覆盖（它会把网页版 provider 顶成概念版，让网页直链与 fallback 链都走不到）。
4. `AudioEngine::resolveUri()` 增加告警：曲目的 `source` 未登记时打印曲名与 source 值，不再静默回落。

### 影响面

- 修复前：任何「切源后继续播旧队列」或「队列尾部自动续接混入概念版曲目」的场景都可能触发。
- 修复后：每首曲目按自己的来源音源解析，与前台显示哪个源无关。

---

## 验证数据

```
LLVM 19   md5 1c6ff5b6   12,527,880 B   ne190000=274  ne180000=0
LLVM 18   md5 d120e5f0    6,497,328 B   ne190000=0    ne180000=276

链接期门禁（两套）  未定义符号 306 个，全部为系统符号
字体门禁            通过
包内条目            27 个（含字体 2 项、UI 20 项）
```

验证方式：两套增量构建 + 三道门禁 + 二进制时间戳核对（`main.cpp.o` 晚于源码最后修改）；本机 8 个实例已部署 `1c6ff5b6` 并回读一致。

**说明**：本次为静态路径分析 + 构建门禁验证，未做真机长时间回归。若仍遇到同类提示，日志现在会打印 `曲目的 source 未登记，回落到当前源: <歌名> (source=xxx)` 或 `不可播，保持当前曲目: <歌名> (fee=N)`，可直接区分是路由问题还是该曲真的拿不到流。

---

## 资产说明

| 文件 | 说明 |
|---|---|
| `ImmersiveMusic-v4.3.8-1c6ff5b6.levipack` | A 套，包内目录 `沉浸播放/` |
| `MusicMod-v4.3.8-1c6ff5b6.levipack` | A 套，包内目录 `musicmod/` |
| `ImmersiveMusic-v4.3.8-d120e5f0-LLVM18.levipack` | B 套，包内目录 `沉浸播放/` |
| `MusicMod-v4.3.8-d120e5f0-LLVM18.levipack` | B 套，包内目录 `musicmod/` |
| `ImmersiveMusic-v4.3.8-dual-ABI.zip` | 上面 4 个包 + 导入说明 + 自查脚本 + 完整源码 |
| `self-check.sh` | 安装自查脚本 |

> 资产文件名使用 ASCII（`ImmersiveMusic-` 对应包内目录 `沉浸播放/`，`MusicMod-` 对应 `musicmod/`）。
> gh CLI 上传时会剥离非 ASCII 字符，因此这里不用中文名。

同一套里两个文件名内容完全相同，只有包内目录名不同，**装一个即可**。两套都装会互相覆盖。
