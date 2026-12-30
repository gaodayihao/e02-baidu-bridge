# 05. M3 仪表盘自绘车道线（`ClusterLaneView`）设计规范

> **状态**：已定稿（2026-12-30，已通过零信任敌对审核并补全全部 P0/P1/P2 盲区）  
> 本文档固化 M3 阶段仪表盘 `1280 × 480` 自建 `Presentation` 中自绘车道线控件 `ClusterLaneView` 的数据契约、昼夜枚举与兜底、纯色色板、归一化矢量几何、Android `Canvas`/`Path` 移植公式、基准单位、职责边界、并发/动画安全及工程落点，供独立工程师 / AI Agent 1:1 零歧义实现。

---

## 1. 背景与目标

- 帝豪 L Hi-P（ECARX E02）原厂仪表固件**不渲染车道线和路口放大图**，原版民间高德 7.5 依赖 `MultipleScreen.json` 自绘，且因 `UiWidth: 250` 裁切了 7 车道以上。
- M3 由 `:bridge` 独立进程自建 `1280 × 480` `Presentation`，在原厂 TBT 卡片正上方叠加纯 `Canvas` 矢量绘制的 `ClusterLaneView`。
- **数据源直吃百度 `22.2.1` 原生 `LaneInfoParam`**（不经过 `E02NavMapper` 压缩为 E02 整数图标码），100% 无损还原任意组合方向、可行状态、强推荐标识与特殊车道类型。

---

## 2. 数据契约与异常边界

对应模型定义于 [BaiduModels.kt](../core/src/main/java/com/e02/baidubridge/core/protocol/BaiduModels.kt)：

| 字段 | 枚举 / 取值 | 渲染语义 |
| --- | --- | --- |
| `LaneInfoParam.status` | `0 = SHOW` / `1 = UPDATE` / `2 = HIDE` | `0/1` 且清洗后的车道列表非空时显示/更新；`2`、列表为空或退出导航时隐藏（`150ms` 淡出）。 |
| `LaneDirection.direction` | `0 = NONE`、`1 = FRONT`、`2 = LEFT`、`3 = RIGHT`、`4 = BACK`（左掉头）、`5 = LEFT_SLOPING`（左前斜）、`6 = RIGHT_SLOPING`（右前斜）、`7 = RIGHT_BACK`（右掉头） | 绘制对应的统一主干分支箭头。 |
| `LaneDirection.validType` | `1 = POSSIBLE`（可行亮起）；`0 = NORMAL` / `2 = IMPOSSIBLE`（不可行暗色） | `1` 使用 `brightColor` 压顶绘制；其余使用 `dimColor` 底层绘制。 |
| `LaneDirection.isRecommend` | `true` / `false` | 单条车道内任一有效方向满足 `validType == 1 && isRecommend == true` 时，给整条车道铺推荐高亮底框；若整个路口所有车道均为 `false`，则不铺底框，自然退化为可行全亮。 |
| `LaneTypeInfo.laneType` | **白名单特殊车道**：`2/3 = 公交`、`4 = 可变`、`5 = HOV`、`6/7/8 = 潮汐` | **仅 `laneType in setOf(2, 3, 4, 5, 6, 7, 8)` 视为特殊车道**；`0/1` 以及任何未来未知值（如 `> 8`）**一律按普通车道渲染**，避免误缩小箭头并留底部空洞。 |

### 2.1 数据清洗与忽略字段规则

- **显式忽略字段**：`LaneTypeInfo.isBright`、`LaneItem.laneVariationType` 当前版本不参与渲染。
- **方向过滤与去重**：
  1. 单条车道仅保留 `direction in 1..7` 的条目；
  2. 若同一车道内出现重复 `direction`，按 `direction` 合并：`validType == 1` 取逻辑**或**（任一可行即亮起），`isRecommend` 在可行条上取逻辑**或**；
  3. 清洗后若某条车道无任何有效方向，则跳过该车道；若整条 `itemList` 均被过滤为空，则按 `HIDE` 处理。
- **公交暗色一致性**：公交车道的不可行箭头**不区分常规格与推荐格**，统一使用对应昼夜的公交不可用色（`#6B6224` / `#5C521D`）。

---

## 3. 昼夜切换与纯色实底色板

### 3.1 昼夜信号源与精确枚举（已核验百度 `22.2.1` `Constants.java`）

> [!IMPORTANT]
> **切勿与 `CoDriveMapConfig.dayNightMode`（`-1=自动, 1=白天, 2=夜间`）混淆！**  
> `get_day_night_mode` 与 `add_day_night_change_listener` / `updateDayNightStyle(int)` 使用的是 `Constants.DayNightMode`：
> - **`0 = SYSTEM`**（跟随系统/大灯）
> - **`1 = AUTO`**（自动）
> - **`2 = DAY`**（固定白天）
> - **`3 = NIGHT`**（固定夜间）
>
> `get_day_night_mode` 的 `ApiResponse.result` 为纯整型字符串（须用 `toIntOrNull()` 解析），且返回的是**用户设置项**而非实时日夜布尔值（车机默认常处于 `0` 或 `1`）。

**最终日夜布尔判定规则（`isNight: Boolean`）**：
1. 若模块设置 `clusterRenderMode == "hud"`（固定深色极简 HUD 底图）→ **强制 `isNight = true`（夜间 · 方案 B）**。
2. 否则按百度 `DayNightMode` 判定：
   - `2 (DAY)` → `isNight = false`（白天 · 方案 A）；
   - `3 (NIGHT)` → `isNight = true`（夜间 · 方案 B）；
   - `0 (SYSTEM)` → 读取 `(context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES`（并监听 `onConfigurationChanged`）；
   - `1 (AUTO)` → 优先读取系统 `uiMode`；若系统未触发切换，兜底按本地时间段（`18:30 ~ 06:30` 为夜间）判定；后续如需与百度主屏 100% 同步，可选通过 `BaiduHook` 透出 `BNStyleManager.i()`。

**`:core` 需补齐的协议方法**：
- 在 `BaiduFunctions` 新增：`GET_DAY_NIGHT_MODE = "get_day_night_mode"`、`ADD_DAY_NIGHT_CHANGE_LISTENER = "add_day_night_change_listener"`、`REMOVE_DAY_NIGHT_CHANGE_LISTENER = "remove_day_night_change_listener"`；
- 在 `BaiduLbsGateway` / `BaiduLbsClient` 新增 `getDayNightMode()`；
- 注销监听必须调用 `remove_day_night_change_listener` 并**复用原 `requestId`**（规避百度 `OnDayNightChangeListenerAction.onClientDisconnect` 的复制粘贴 Bug），外层包 `runCatching` 防止未注册时 `BaiduProtocolCodec.buildRemoveListenerRequest` 抛 `IllegalStateException`。

### 3.2 纯色实底色板（无磨砂 / 无半透明）

> **设计决策**：底框、强推荐格、分隔线与不可用箭头**全部采用 100% 不透明纯色**，杜绝底图透底串色与半透明叠加发亮；同时无需使用 `Canvas.saveLayerAlpha` 离屏合成，MT6771 零额外渲染开销。

| 元素 | 白天 · 方案 A（标牌蓝底风） | 夜间 · 方案 B（纯色深灰风） |
| --- | --- | --- |
| 胶囊实底背景 | `#1A6DFF` | `#1B2434` |
| 胶囊细边框（`1.2`） | `#4C8FFF` | `#334155` |
| 强推荐车道底框（圆角 `7`） | `#428BFF` | `#2F405B` |
| 车道细实分隔线（`1.2`） | `#6FA3FF` | `#334155` |
| 常规可用箭头（`validType == 1`） | `#FFFFFF` | `#FFFFFF` |
| 常规不可用箭头（常规格） | `#1D3E75` | `#3F4F68` |
| 常规不可用箭头（推荐格） | `#234987` | `#4D607D` |
| 公交可用箭头（`laneType = 2/3`） | `#FACC15` | `#FACC15` |
| 公交不可用箭头（`laneType = 2/3`） | `#6B6224` | `#5C521D` |
| 可变车道锯齿边线（`laneType = 4`） | `#BFDBFE` | `#38BDF8` |
| 可变车道底字「可变」 | `#E0F2FE` | `#38BDF8` |

**固定语义色（昼夜通用）**：
- **公交**（`2/3`）：底字「公交」 `#FACC15`
- **潮汐**（`6/7/8`）：两侧橙色双虚线 `#FB923C`（线宽 `1.4`，dash `[5, 3]`），底字「潮汐」 `#FDBA74`
- **HOV**（`5`）：顶部居中紫色菱形 `#C084FC`（线宽 `1.2` 描边），底字「HOV」 `#E9D5FF`

---

## 4. 归一化 `[-50..+50]` 矢量箭头几何规范

在每条车道的归一化坐标空间 `[-50..+50]` 内绘制，缩放系数 `scale = laneGlyphSize / 100f`，可直接 1:1 移植至 Android `Canvas` + `Path`。

### 4.1 全局描边与箭头三角形精确定义

- `STEM_W = 14.5f`
- `STEM_BOT = 44.0f`
- `HEAD_HALF_W = 18.5f`
- `HEAD_LEN = 23.0f`
- 画笔样式：`Paint.Cap.BUTT`、`Paint.Join.ROUND`、`Paint.ANTI_ALIAS_FLAG`
- **三角形箭头绘制公式（严禁改动原点）**：
  ```kotlin
  canvas.save()
  canvas.translate(tipX, tipY)
  canvas.rotate(angleDeg) // 注意：Android Canvas.rotate 单位是角度(degrees)，不是弧度！
  // 局部三顶点：尖端在 (0, 0)，底边在 y = +HEAD_LEN
  headPath.reset()
  headPath.moveTo(0f, 0f)
  headPath.lineTo(-HEAD_HALF_W, HEAD_LEN)
  headPath.lineTo(HEAD_HALF_W, HEAD_LEN)
  headPath.close()
  canvas.drawPath(headPath, fillPaint)
  canvas.restore()
  ```

### 4.2 统一主干 `stemX` 计算规则

按单条车道清洗后的方向集合计算唯一 `stemX`，确保所有分支从完全同一个 `(stemX, STEM_BOT)` 出发，消除组合错位：

```text
hasLeftSide  = has(2) || has(4) || has(5)
hasRightSide = has(3) || has(6) || has(7)

if (hasLeftSide && !hasRightSide):
    stemX = has(1) ? +11f : (has(4) ? +16f : +13f)
else if (hasRightSide && !hasLeftSide):
    stemX = has(1) ? -11f : (has(7) ? -16f : -13f)
else:
    stemX = 0f   // 对称或纯直行
```

### 4.3 七大方向精确路径与 Android `Path.arcTo` 参数

> **防断口硬约束**：每条主干/分支线段末端必须向三角形箭头底边内部**多伸入 `2.0 ~ 2.5` 个单位**，严禁停在底边外侧或留缝。

| 方向枚举 | 路径几何参数 | 箭头尖端（Tip）与角度 `angleDeg` |
| --- | --- | --- |
| **`1` `FRONT`（直行）** | `(stemX, 44) → (stemX, -25)`（底边 `-23`，伸入 `2.0`） | `(stemX, -46)`，`0f` |
| **`2` `LEFT`（左转）** | `r = 12`；`turnY = has(1) ? 15 : -11`；`armY = turnY - r`（组合 `+3` / 单独 `-23`）；`reach = hasRightSide ? 18 : 21`；`armEndX = stemX - reach`；路径 `moveTo(stemX, 44) → lineTo(stemX, turnY) → quadTo(stemX, armY, stemX - r, armY) → lineTo(armEndX - 2.0, armY)` | `(armEndX - 23, armY)`，`-90f` |
| **`3` `RIGHT`（右转）** | 与 `LEFT` 关于 `stemX` 严格水平镜像：`reach = hasLeftSide ? 18 : 21`；`armEndX = stemX + reach`；末端 `lineTo(armEndX + 2.0, armY)` | `(armEndX + 23, armY)`，`+90f` |
| **`4` `BACK`（左掉头）** | `combined = has(1) || has(2)`；`archR = combined ? 11.5f : 13f`；`archY = combined ? 6f : -14f`；`leftX = stemX - archR * 2`；`downEndY = combined ? 13f : 4f`；`moveTo(stemX, 44) → lineTo(stemX, archY)` → **`oval.set(stemX - 2 * archR, archY - archR, stemX, archY + archR); path.arcTo(oval, 0f, -180f, false)`** → `lineTo(leftX, downEndY + 2.0f)` | `(leftX, downEndY + 23)`，`180f` |
| **`7` `RIGHT_BACK`（右掉头）** | 与 `BACK` 关于 `stemX` 严格水平镜像：`rightX = stemX + archR * 2`；**`oval.set(stemX, archY - archR, stemX + 2 * archR, archY + archR); path.arcTo(oval, 180f, +180f, false)`** → `lineTo(rightX, downEndY + 2.0f)` | `(rightX, downEndY + 23)`，`180f` |
| **`5` `LEFT_SLOPING`（左前斜）** | `branchY = has(1) ? 17f : 2f`；`dx = has(1) ? 21f : 17f`、`dy = has(1) ? 13f : 17f`；`len = hypot(dx, dy)`、`ux = dx / len`、`uy = dy / len`；路径 `moveTo(stemX, 44) → lineTo(stemX, branchY + 4) → quadTo(stemX, branchY - 1, stemX - 6, branchY - 4) → lineTo(stemX - dx, branchY - dy)` | `tipDist = HEAD_LEN - 2.5f`，tip `(stemX - dx - tipDist * ux, branchY - dy - tipDist * uy)`，**`-Math.toDegrees(atan2(dx.toDouble(), dy.toDouble())).toFloat()`**（组合约 `-58.2f` / 单独 `-45f`） |
| **`6` `RIGHT_SLOPING`（右前斜）** | 与 `LEFT_SLOPING` 关于 `stemX` 严格水平镜像 | `tipDist = HEAD_LEN - 2.5f`，tip `(stemX + dx + tipDist * ux, branchY - dy - tipDist * uy)`，**`+Math.toDegrees(atan2(dx.toDouble(), dy.toDouble())).toFloat()`**（组合约 `+58.2f` / 单独 `+45f`） |

### 4.4 双遍实底直绘顺序

1. **第一遍（底层不可行）**：遍历车道内 `validType != 1` 的方向，直接以不透明 `dimColor` 绘制；
2. **第二遍（上层可行）**：遍历车道内 `validType == 1` 的方向，直接以不透明 `brightColor` 压顶绘制。

---

## 5. 基准单位、精确像素常量与特殊车道绘制

> [!WARNING]
> **单位硬约束：严禁乘以 `DisplayMetrics.density`（不要转 `dp`/`sp`）！**  
> 以下所有尺寸、线宽、圆角、字号均以 **`1280 × 480` 物理像素为 `1.0x` 基准单位**。实际绘制时统一乘以缩放系数 `u`：
> - 仪表 `1280 × 480` `Presentation` 中：`s = 1.0f`，`u = s * laneScale.coerceIn(0.5f, 1.5f)`；
> - `mock-host` 任意宽高 `1280:480` 预览容器中：`s = containerW / 1280f`，`u = s * laneScale.coerceIn(0.5f, 1.5f)`。

### 5.1 胶囊与单格精确常量（均为基准单位，实际值乘 `u`）

- 外框高度：`boxH = 74f`（统一固定高度，避免进出特殊车道路口时上下跳动）
- 外框圆角半径：`10f`，边框线宽：`1.2f`
- 左右内边距：`padX = 6f`
- 理想单格宽：`idealCellW = 48f`
- 实际单格宽（`maxW` 为父容器传入的实际像素上限）：`cellW = min(idealCellW * u, floor((maxW - 2f * padX * u) / count))`
- 胶囊实际总宽：`boxW = cellW * count + 2f * padX * u`
- 强推荐底框矩形（圆角 `7f * u`）：`left = lx + 2f * u`、`top = 3f * u`、`width = cellW - 4f * u`、`height = boxH * u - 6f * u`
- 车道细实分隔线（非首格左缘 `lx`）：从 `12f * u` 到 `(boxH - 12f) * u`，线宽 `1.2f * u`

### 5.2 逐车道自适应箭头与文字

- **普通车道**（不在特殊白名单内）：无底部文字，箭头放大并垂直居中：
  - `laneGlyphSize = min(58f * u, round(cellW * 1.12f))`
  - `laneGlyphY = boxH * u / 2f`
- **特殊车道**（`laneType in setOf(2, 3, 4, 5, 6, 7, 8)`）：
  - `laneGlyphSize = min(42f * u, round(cellW * 0.86f))`
  - `laneGlyphY = 28f * u`
  - 底部文字中心 Y：`textCenterY = (boxH - 11f) * u`；**Android `Canvas.drawText` 必须用基线居中公式**：
    ```kotlin
    val baselineY = textCenterY - (textPaint.descent() + textPaint.ascent()) / 2f
    ```
  - 字号：`(if (cellW < 38f * u) 9f else 10f) * u`（`Typeface.DEFAULT_BOLD`）
  - **超窄保护**：当 `cellW < 30f * u` 时，自动隐藏可变锯齿与潮汐双虚线边饰，防止压到箭头。

### 5.3 特殊车道边饰精确几何（均在 `8f * u .. 54f * u` 区间收止，不压底字）

- **可变（`4`）**：**独立斜线段**（不是连续折线 `\/\`）：
  - 左内侧 `edgeX = lx + 2f * u, inwardDir = +1f`；右内侧 `edgeX = lx + cellW - 2f * u, inwardDir = -1f`；
  - `step = 7f * u`，从 `yy = 8f * u` 循环到 `yy < 52f * u`：绘制 `(edgeX, yy) → (edgeX + inwardDir * 3.5f * u, min(yy + 4.55f * u, 54f * u))`，线宽 `1.25f * u`。
- **潮汐（`6/7/8`）**：左 `lx + 3f * u`、右 `lx + cellW - 3f * u`，从 `8f * u` 到 `54f * u`，线宽 `1.4f * u`，`DashPathEffect(floatArrayOf(5f * u, 3f * u), 0f)`，颜色 `#FB923C`。
- **HOV（`5`）**：顶部居中紫色菱形，中心 `(cx, 8f * u)`、半径 `4f * u`，四顶点 `(cx, 4u), (cx+4u, 8u), (cx, 12u), (cx-4u, 8u)` 闭合描边，线宽 `1.2f * u`，颜色 `#C084FC`。
- **公交（`2/3`）**：黄色箭头（可用 `#FACC15` / 不可用按昼夜表），底字「公交」 `#FACC15`。

---

## 6. View 职责边界、定位公式、线程/动画安全与配置契约

### 6.1 `ClusterLaneView` 职责边界（`wrap_content` 纯胶囊 View）

- `ClusterLaneView` 自身为 **`wrap_content` 纯胶囊 View**（`onMeasure` 返回精确 `boxW × boxH`），设置 `isClickable = false`、`isFocusable = false`。
- 对外暴露最小配置方法：`setMaxWidthPx(maxWidthPx: Float)`、`setBaseUnit(unit: Float)`、`setNightMode(isNight: Boolean)`、`updateLaneInfo(param: LaneInfoParam?)`。
- **由父容器（`ClusterPresentation` / `mock-host`）负责定位**，默认基准常量（对照实车图 [cluster_ref.jpg](assets/cluster_ref.jpg)）：
  - `tbtCenterX = 985f`
  - `topY = 60f`
  - `safeRightX = 1140f`（挡位列 `R N D` 左侧）
  - `safeLeftX = 660f`（顶部媒体卡片右侧，`maxW = safeRightX - safeLeftX = 480f`）
  - 计算公式（`s = containerW / 1280f`，`u = s * laneScale.coerceIn(0.5f, 1.5f)`）：
    ```kotlin
    val maxWidthPx = (safeRightX - safeLeftX) * s
    // 先把 maxWidthPx 和 u 传给 ClusterLaneView 并 measure 出真实 boxW、boxH
    val clampedX = (tbtCenterX * s - boxW / 2f)
        .coerceAtMost(safeRightX * s - boxW)
        .coerceAtLeast(safeLeftX * s)
    val finalX = clampedX + laneOffsetX * s
    val finalY = topY * s + laneOffsetY * s
    ```
  - 这样即使 `laneScale > 1.0f` 放大，右侧仍自动左让不压 `R N D` 挡位列；且 `laneOffsetX / laneOffsetY` 可在最后做像素级微调。

### 6.2 线程安全与显隐动画状态机

- **跨线程安全**：`BaiduLbsClient` 的 `IEventListener.onEvent` 在 **Binder 线程**回调。`updateLaneInfo` 与 `setNightMode` 若 `!isMainThread` 必须自动 `post` 回主线程执行。
- **判重防抖**：缓存 `lastParam: LaneInfoParam?`，连续收到完全相同的 `param`（`equals`）直接跳过重绘。
- **`isShowing` 状态机（防快速 `HIDE → SHOW` 竞态）**：
  - 切换显隐状态前必须先调用 `animate().cancel()`，防止旧 `HIDE` 的 `withEndAction { visibility = GONE }` 把新的 `SHOW` 藏掉；
  - 已显示时收到 `UPDATE` 仅更新数据并 `invalidate()`，**严禁重复启动 `alpha(1f)` 动画**；
  - 淡入淡出时长均为 **`150ms`**；
  - `onDetachedFromWindow()` 中调用 `animate().cancel()` 防止泄漏。

### 6.3 `BridgeConfig` 微调配置契约

在 `lsposed-module` 的 `BridgeConfig.kt` 中新增 3 个配置项（**`:core` 不得反向依赖 `:lsposed-module`**）：

| 配置键（`e02_baidu_bridge.conf`） | 字段名 | 默认值 | 安全解析与约束 |
| --- | --- | --- | --- |
| `lane_offset_x` | `laneOffsetX: Int` | `0` | `props.getProperty(...)?.toIntOrNull() ?: 0` |
| `lane_offset_y` | `laneOffsetY: Int` | `0` | `props.getProperty(...)?.toIntOrNull() ?: 0` |
| `lane_scale` | `laneScale: Float` | `1.0f` | `props.getProperty(...)?.toFloatOrNull()?.coerceIn(0.5f, 1.5f) ?: 1.0f` |

> **须同步更新 `BridgeConfig.kt` 全部 6 处读写点**：`BridgeSettings`、`loadFromUi`、`saveFromUi`、`syncWorldReadableFile`、`readInHook`（共享文件 + `XSharedPreferences` 两路）、`readInBridge`。严禁使用 `.toInt()` / `.toFloat()`，以免脏值触发外层 `runCatching` 导致整份配置（含 `activeMap`）回退默认。

---

## 7. 工程落点、零分配与单测计划

1. **零 AndroidX 依赖**：`:core` 为纯 `com.android.library`（`minSdk 28`, `compileSdk 34`），无任何 AndroidX 依赖；`ClusterLaneView` 仅允许使用 Android Framework 原生 API（`android.view.View`、`Canvas`、`Path`、`Paint`、`RectF`、`DashPathEffect`、`Typeface`）。
2. **零分配 `onDraw`**：在 View 实例字段中预分配并复用 `Paint`、`Path`、`RectF`、`DashPathEffect`（仅在 `u` 变化时重建 `DashPathEffect`），避免 `150ms` 动画期间频繁 GC。
3. **纯 Kotlin 计算层 + JVM 单测**：将 `computeLaneLayout`（`stemX`）、方向清洗去重、昼夜模式判定（`resolveIsNight`）、单格宽高与容器左让夹紧公式抽离至纯 Kotlin object `ClusterLaneLayoutMath`，在 `:core/src/test/` 下补齐 JUnit4 单测。
4. **模拟器一键预览**：在 `mock-host` 新增一键模拟预览模式，可切换 **5 / 7 / 9 车道、白天/夜间、强推荐、公交/可变/潮汐/HOV 组合、`laneScale` 缩放**，验收通过后再接入 `:bridge` 的 `ClusterPresentation`。
5. **实车验收项**：
   - 核对 `isRecommend` 字段在真车路线上的下发频率与表现；
   - 核对 `get_day_night_mode` / `add_day_night_change_listener` 与车机大灯/百度主题切换同步；
   - 通过 `laneOffsetX / laneOffsetY / laneScale` 一次对齐原厂 TBT 卡片正上方。
