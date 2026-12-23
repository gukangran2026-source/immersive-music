# 6.5.1 修复核对

## 胶囊链路 / 切歌提示
- 胶囊模式：大面板 → 中面板（`miniOff` 时跳过）→ 小面板 → 胶囊；`form.collapse` 与闲置计时逐级收。
- 胶囊点击回到 Bar；Bar 可继续展开/收起；`watchPillIdle` 只处理 Medium→Bar→Circle。
- 小面板方案没有胶囊；模式切换不强行跳档（关闭设置时按当前档由闲置继续）。
- 极简小面板仅在小面板方案显示；胶囊模式 `FormState`/`LegacyLayout` 忽略 `miniCover`，避免它控制胶囊链路里的 Bar。
- 切歌提示改为 `Form.CircleNotify`：圆胶囊保持，右侧延伸一块仅歌名的新区域；不再把 Bar 局部展开成只有封面/歌名、无控件的面板。
- CircleNotify 独立几何 `circleDiameter + 6dp + ext`；超时/用户交互回收；新歌更新可重算延伸宽度。
- 设置页：模式选择；两模式都显示小面板长度/高度；极简小面板仅小面板方案；胶囊参数仅胶囊模式。

## 3D 方案
- `world.scheme=` 本地分支设 `wScheme` 后 `rebuildPanelContent`，修复勾选状态不实时。
- `UiShell.setWorldScheme` 若 3D 设置页打开会重建，否则 bind。
- C++/JNI `setWorldScheme` 已接；方案1 5 层柔光/2 档，方案0 16 档/4 层。

## 字体发光默认
- Backend `sGlow=20`、UI `wGlowPct=20`、C++ 初值 `0.2f`、重置 20。
- 一次性迁移：旧默认 50 → 20，之后自定义值保留（`ui_world_glow_20_migrated`）。
- 默认遮罩位仍关闭；强度仅影响开启后的发光亮度。

## 收藏（修复只有网易云可用）
- QQ 写请求根密钥由 `req_1` 改为 `req_0`，响应也从 `req_0` 取；与已通过临时添加/取消测试的签名+ag-1 请求一致。
- QQ comm 补齐 `qq`/`authst`。
- 酷狗：写用数字 listid；加歌 `/cloudlist.service/v6/add_song`（data 数组）、删歌 `/v4/delete_songs`；读我喜欢用 `/v4/get_list_all_file_v3`。
- 网易云保持 `playlist/manipulate/tracks`。
- 6.5.0 的接口往返测试记录仍作参考，但本轮修改后未重新做账号写测试；未在游戏 UI 内点过。

## 推荐列表滚动
- 加载态 `CanvasList.onMeasure` 保留原 items 高度（至少 4 行），skeleton 绘制也按同一行数；
- 原因：加载时高度从原列表缩成 4 行，ScrollView 会把 scrollY 夹到 0，追加新歌后回顶部。
- 追加后列表高度增长，scrollY 不再被夹；没有改列表排序/选中逻辑。

## 验证
- 最终 `sh build.sh` 通过（UI DEX/classes.dex/.so）；未做目标机真机回归。
- 待重点复测：胶囊链路、CircleNotify 延伸、极简开关隔离、3D 方案勾选、20% 发光、QQ/酷狗收藏、推荐续接滚动。
