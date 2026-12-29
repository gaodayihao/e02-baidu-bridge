# 01. E02 原厂 ROM 接口与 Hook 契约

> 提炼自 `D:\BaiduNetdiskDownload\帝豪L-hip-原车机ROM-分割后.zip` 反编译源码（归档于 `E:\learn\automap\rom_inspect\decompiled\`），并经零信任敌对审核逐行核验。

---

## 1. 硬件与 ROM 基础信息

| 属性 | 值 |
| --- | --- |
| 机型 / 平台 | `ecarx` / `IHU521G` / `SS13` / **`ECARX_E02_V1.3`** |
| 系统版本 | Android 9（`PQ2A.190405.003`, SDK 28），构建日期 `2024-02-05` |
| CPU ABI | `arm64-v8a, armeabi-v7a, armeabi` |
| 零件号 / 系统名 | `ro.ecarx.part_no=8892370964` / `SW0SS130205H6CTH.00313` |
| 核心导航包 | `XSFNaviService`（包名 **`ecarx.naviservice`**，位于 `priv-app`，**未声明 `android.uid.system`**） |
| 桌面卡片 / 桌面 | `NaviServiceUi` / `XCLauncher3` |
| 语音助手 | `XSFEASVRService` + `GKAIServiceUI`（小咖语音） |

### 1.1 实刷破解包 `吉利车机破解包-313.zip` 兼容性核验（已通过）

已直接解包比对 `D:\BaiduNetdiskDownload\吉利车机破解包-313.zip`（与原厂 `SW0SS130205H6CTH.00313` 逐项 SHA-256 核验）：

| 组件 / 文件 | 与原厂 ROM 对比结果 | 对本项目影响 |
| --- | --- | --- |
| `boot.img` | Ramdisk 已集成 **Magisk**（命中 `magisk` / `.backup` / `overlay.d`） | 可直接开启 Zygisk + 安装 LSPosed |
| `build.prop` | **字节级完全一致**（3753B） | 环境/API 28 参数无变化 |
| `XSFNaviService.apk` / `.vdex` / `.odex` | **字节级完全一致** | 所有 M2/M3 核心 Hook 点 **100% 有效** |
| `NaviServiceUi.apk` / `.vdex` | **字节级完全一致** | 桌面卡片事件总线与 `3105` 显隐逻辑 **100% 有效** |
| `XSFEASVRService.apk` | **字节级完全一致** | 语音助手 OpenAPI 与 `XkMapManager` **100% 有效** |
| `Gaode.apk` | **字节级完全一致**（170,338,707B） | 原厂高德兜底逻辑无变化 |
| `XCLauncher3.apk` | **已脱壳重签**（移除 `vdex`，注入 `classes.dex`/`classes2.dex`，改动 `AndroidManifest.xml` 与 `resources.arsc`） | 仍完整保留 `com.baidu.naviauto`、`com.autonavi.amapauto`、`ecarx.naviservice` 与 `Widget` 支持，不影响本项目 |
| 其他 APK 增删 | 删除 `app/OTA/OTA.apk`；新增 `priv-app/Settings/Settings.apk`、`app/com.ecarx.qq.tool/base.apk` | 防 OTA 误升级，不影响导航桥接 |

> 结论：**当前实车刷入的 `吉利车机破解包-313.zip` 与本文档全部 Hook 契约 100% 兼容，可放心按计划推进。**

---

## 2. 真机副屏尺寸与渲染机制（极关键！）

从原厂 `XSFNaviService` 与高德 `MultipleScreen.json` 交叉确认，**仪表盘与桌面卡片的渲染通路完全不同**：

| 屏幕区域 | 精确分辨率 | 原厂渲染机制 | 实车排版与避坑说明 |
| --- | --- | --- | --- |
| **仪表盘大屏（`LargeScreenSurface`）** | **`1280 × 480`** | **`Presentation`（`SurfaceRenderType = 1`）** — `XSFNaviService` **不会收到仪表 `Surface`**！`NaviDashboardManager` 仅调用 `setPresentationToDimSwitch(1, f4362a, f4362a, z)`，通知车机 DIM 将指定包名在副屏 `Display` 上创建的 `Presentation` 画面路由到仪表。 | **实车确认**：尽管通用框架 `NaviDashboardManager` 调用了 `updateLaneInfo()`，但 **帝豪 L Hi-P 仪表固件本身不渲染车道线和路口放大图**（这也解释了为何民间高德 7.5 必须在 `MultipleScreen.json` 里打开 `IsLaneVisiable: 1` 自绘车道线，并因 `UiWidth: 250` 裁切了 7 车道以上）。<br/>**因百度 `22.2.1` 无 `Presentation` 实现，M3 升级为完全可控的桥接自建 `Presentation` 布局**：<br/>1. 底层铺满 `SurfaceView` → 喂给百度 **`drawCoDriveMap`**（完整矢量地图，与主屏一致，帧率/DPI 可调；深色极简需求也可选 `drawHUDMap`）；<br/>2. 一侧叠加独立小 `SurfaceView` → 喂给百度 **`drawHUDEnlarge`**（自动绘制官方路口放大图）；<br/>3. 顶部/右上叠加普通 Android 车道线控件 → 监听百度 `LaneInfoParam` 自由排版宽度，**彻底告别 7 车道截断**；<br/>4. 将 **`f4362a`** 设为承载该 `Presentation` 的包名（而非 `"com.baidu.naviauto"`）。 |
| **桌面卡片（`WidgetSurface`）** | **`1120 × 642`** | **外部传入 `Surface`（`SurfaceRenderType = 2`）** — 由 `NaviServiceUi` / `IAutoSimilarWidgetViewService` 将 `Surface` 传给 `XSFNaviService` 的 `MapSurfaceManager`（`ecarx.naviservice.widget.a.b`）。 | TBT 文字/箭头走 `NaviServiceUi` 内部事件总线（`5001~5010`）。卡片默认盖着静态占位图，必须通过内部事件 **`3105`** 显式开启 `SurfaceView` 显示。 |

---

## 3. 原厂多地图架构与默认地图机制

### 3.1 `MapVendor` 枚举

定义于 `XSFNaviService` 的 `ecarx.naviservice.map.bh`：

| 值 | 常量 | 对应包名 | 代理实现类 |
| --- | --- | --- | --- |
| `0` | `AMAP` | `com.autonavi.amapauto` | `ecarx.naviservice.map.amap.a`（继承 `ecarx.naviservice.map.a`） |
| **`1`** | **`BAIDU`** | **`com.baidu.naviauto`** | **`ecarx.naviservice.map.baidu.g`**（直接继承 `bh`，**未接 Surface**） |
| `2` | `TECENT` | `com.tencent.wecarnavi` | `ecarx.naviservice.map.f.e` |
| `3` | `EASY_CONN` | `net.easyconn` | `ecarx.naviservice.map.b.a` |
| `4` | `NEUSOFT_MALAYSIA` | `MOTS_PACKAGE_ID` | `ecarx.naviservice.map.d.a` |
| `5` | `ECARX_MAP` | `com.ecarx.adnavi` | `ecarx.naviservice.map.c.a` |
| `6` | `WECAR_MAP` | `WECAR_PACKAGE_NAME` | `ecarx.naviservice.map.g.a` |

### 3.2 默认地图覆盖链路（为什么只改 SP 或 `cf.c()` 不够）

1. `ecarx.naviservice.map.cf` 构造时读取 SP：`naviservice_cache` / `naviservice_defaultmap_key`（默认 `0`）。
2. `DefaultMapMonitor` 在系统就绪或设置变化时**两处都会发送内部事件 `2104`** 覆盖默认值：
   - `ecarx.naviservice.sysevt.monitors.k.a(boolean)`（`DefaultSettingAPI` 就绪回调）
   - `ecarx.naviservice.sysevt.monitors.j.onDefaultAppSettingChanged(String, String)`（监听变更回调）
3. `cf` 的 OpenAPI 路由（`cf.c(int)`）与 Widget/仪表路由（`cf.f()`）**优先查询内部状态机 `this.e`（`cg`）**，而非仅仅读取 `this.g`。
4. 车机设置 UI 未开放默认地图入口，但 `i.java` 内置隐藏弹窗：连续打开非默认地图 **3 次**后触发 `DefaultMapChanedModel`（7 天最多一次）。
5. **正确模块接管方案**：在 LSPosed 中同时拦截 `k.java` / `j.java` 的事件 `2104` 同步，并覆盖 `cf.c()`、`cf.c(int)`、`cf.f()`（以及同步更新 `cf.j(int)` / `cf.g`），统一由模块切换开关决定返回 `0`（高德）或 `1`（百度）。

### 3.3 单地图互斥切换方案 A（防 E02 内存不足与冷启动冲突）

已确定采用**方案 A（彻底冻结非当前地图）**，同一时刻系统内仅允许一个地图存活与冷启动，耦合最低、零后台偷跑：

- **切换：高德 → 百度**（模块 UI 通过 Magisk `su` 自动执行）：
  1. 持久化写入模块状态：`active_map = baidu`，**并同步设置系统默认地图为百度**（调用 `DefaultSettingAPI.setDefaultApp("map", "baidumap")` 写入底层持久化 + 同步 `naviservice_cache.xml` 中 `naviservice_defaultmap_key = 1`，确保语音助手、桌面与各系统组件一致认知，同时保留模块 Hook 兜底防止被覆盖）；
  2. 彻底冻结并关停高德（保留全部离线地图、收藏夹与登录数据，桌面图标暂隐）：
     ```bash
     pm disable-user --user 0 com.autonavi.amapauto
     am force-stop com.autonavi.amapauto
     ```
  3. 启用百度并后台无界面冷启动初始化引擎：
     ```bash
     pm enable com.baidu.naviauto
     # 拉起 com.baidu.naviauto.ForeGroundBroadcastExposeService (extra_from_external=true)
     ```
  4. 重启导航中枢（约 1~2 秒，无需重启车机）：
     ```bash
     am force-stop ecarx.naviservice
     ```
     `NaviServiceUi`（`NaviWidgetService.java` L113–L116）检测到重连后会自动重发 `WidgetSurfaceModel` 并刷新桌面卡片标题、状态与底图。
- **切换：百度 → 高德**（完全对称逆向执行）：
  1. 持久化写入模块状态：`active_map = amap`，**并同步将系统默认地图切回高德**（`DefaultSettingAPI.setDefaultApp("map", "amap")` + 同步 `naviservice_defaultmap_key = 0`）；
  2. `pm disable-user --user 0 com.baidu.naviauto && am force-stop com.baidu.naviauto`；
  3. `pm enable com.autonavi.amapauto`；
  4. `am force-stop ecarx.naviservice`（恢复原厂高德接管与卡片刷新）。

---

## 4. `XSFNaviService` 核心 Hook 点清单

| 类名（完整路径） | 关键方法 / 字段 | 阶段 | 作用与修改策略 |
| --- | --- | --- | --- |
| `ecarx.naviservice.map.bh` | `a(Context, int)` / `b(int)` | M2 | 创建地图代理与检测安装状态。百度模式下 `mapVendor == 1` 返回桥接至百度 `22.2.1` 的代理实现。 |
| `ecarx.naviservice.map.cf` | `g` / `c()` / `c(int)` / `f()` / `j(int)` | M2 | 必须同时覆盖 `c()` 与走状态机 `cg` 的 `c(int)`、`f()`，防止 OpenAPI 或卡片路由落回高德。 |
| `ecarx.naviservice.sysevt.monitors.i` / `j` / `k` | `k.a(boolean)`、`j.onDefaultAppSettingChanged` | M2 | 拦截 `DefaultSettingAPI` 发出的事件 `2104`，避免模块选定的默认地图被覆盖。 |
| `ecarx.naviservice.map.baidu.g` | `BaiduMapProxy`（775 行） | M2 | 原厂老版百度适配器，依赖旧 `NaviautoAPIService` + `hudsdk`。M2 重定向至 `core/`；注意 `J()` 已返回 `true`。 |
| **`ecarx.naviservice.widget.a.b`** | **`MapSurfaceManager.e()` / `e(int)` / `c(int)` / `a(boolean)`** | **M3** | **关键白名单坑！** `e()` 中的 `switch (this.f)` 只放行 **`0, 5, 6`**，直接跳过 `1 (BAIDU)`！且 `e(int)` 传参为 `a(this.e, 0, 642, 1120, 0, 0)`（**高 `642` 在宽 `1120` 之前**）。M3 必须 Hook 放行 `mapVendor == 1`，并在百度首帧渲染后发送内部事件 **`3105`**（`MapSurfaceChanedModel.setShowSurfaceView(true)`），否则 `NaviServiceUi` 会一直盖着占位图！ |
| `ecarx.naviservice.map.a` | `a(Surface, int, int, int, int, int)` / `a(Surface, int)` | M3 | 桌面卡片 `Surface` 添加/移除入口（转发至百度 `drawCoDriveMap` / `drawHUDMap`）。 |
| **`ecarx.naviservice.a.a`** | **`public static String f4362a = "com.autonavi.amapauto";`** | **M3** | `b(boolean z)` 调用 `setPresentationToDimSwitch(1, f4362a, f4362a, z)`。**百度模式下应改为承载自建 `Presentation` 的包名（如 `"ecarx.naviservice"` 或桥接宿主包名），绝不能设为无 `Presentation` 的 `"com.baidu.naviauto"`！** |
| `ecarx.naviservice.a.a` | `NaviDashboardManager` | M2 | 向 `DimInteraction` / `INaviInteraction` 推送 TBT 转向箭头、路名、距离、ETA、车道线、限速、偏航/到达状态。 |

> [!IMPORTANT]
> **实车首测避坑（2026-12-29 已修复）**
> 1. **`bh.x()` 与 `proxy.t()` 必须同步接管**：`cf.l(1)` 通过 `bh.x()`（内部字段 `bh.g == 2`）判断 SDK 是否已连接。必须同时 Hook `bh.x()` 与 `bh.y()`、握手成功后调用 `proxy.t()`（断开调 `proxy.u()`），并对 `g.s()` 做幂等保护（已连接/启动中直接 return），否则 `XSFNaviService` 会以 ~50 次/秒无限重调 `g.s()` 触发连接风暴。
> 2. **导航态事件 `bz(2002) status=16` 是 TBT / 车道线显示前提**：状态机 `co` 须收到 `status=16` 后才会将 `bz(2000)` / `bz(2009)` 透传至仪表盘和桌面卡片；桥接侧需在连接时主动查 `is_in_navi`，并在收到有效 TBT/ETA 时自愈补发一次 `status=16`。
> 3. **实车车道线 `validType` 核实**：真车实测百度 `22.2.1` 下发 `validType=1`（推荐高亮）与 `validType=2`（非推荐暗色），如 `[1:2/4:2]->9,[1:2]->0,[1:2/3:1]->33`。

---

## 5. 语音助手与桌面卡片数据通路

- **语音助手（`XSFEASVRService`）**：
  - `com.ecarx.xiaoka.service.openapi.XkMapManager` 中 `getMapVendorValue()` 原生映射 `"百度" -> 1`、`setIntentMapVendor()` 支持 `NaviMapType` 枚举值 `2 -> 1`。
  - `XkNaviLogic` 全部走 ECARX 统一 OpenAPI，不写死高德。
  - **两步式后台交互流程（核验自 `XkNaviLogic.java` L423–L426、L724–L736）**：
    1. **第一步（后台搜地址，不弹地图界面）**：喊“导航到 XXX”时，小咖语音立刻通过 `XSFNaviService` 调用 `searchByKeyword`，静默访问地图后台 AIDL 获取 `RspPoiResult`，因此在语音助手里展示候选地址列表（“你要去哪一个？”）；
    2. **第二步（选完地址才拉起地图）**：用户选定目标后，小咖语音才调用 `routePlanOrNavi`，将地图切到前台发起算路与导航。
  - **实车验证记录（百度 `20.1.7`）**：
    - 连续打开百度 3 次后（ICON 桌面下未见弹窗，但路由已切为 `MapVendor = 1`），喊 **“回家”** 回复“没有设置家的地点”（而非高德已设的家），证实默认地图路由生效；
    - 喊 **“百度地图导航到 xxx”** 播报“……SDK 错误”，证实 **小咖语音云端 NLU 未拦截“百度地图”指令**，请求已穿透到 `XSFNaviService` 的 `BaiduMapProxy`（仅因 `20.1.7` 也已移除老版 `NaviautoAPIService`，在第一步 `searchByKeyword` 报错）。
  - 直接喊 **“导航到 XX”**（不指定地图名）时，由 `XSFNaviService` 的默认地图路由。
  - **导航中语音「添加途经点 / 更换目的地」机制**：
    - 小咖语音依据系统导航状态（`bz(2002, 16)`）自行在语音助手界面询问用户是“添加途经点”还是“更换目的地”（无需地图弹窗）。
    - 选 **“更换目的地”**：走 `routePlanOrNavi` → 百度 `route_plan`。
    - 选 **“添加途经点”**：走 `naviViaEdit`（`NAVI_OP_VIA_MODIFY = 3405` → `ecarx.naviservice.map.baidu.ai.run()`）→ M2 Hook 转发至百度 `22.2.1` 原生 `add_via_point`（传入 `BaseSearchPoi`），仅支持 `action == 0`（添加），非 `0` 返回原厂一致错误码 `10028`；成功后同步通知 `ecarx.naviservice.widget.g`。
  - **语音与桌面卡片「回家 / 去公司」双通路**：
    - **小咖语音（`XkNaviLogic` 两步校验）**：先调 `getFavoritePois(UserGetFavoritePois)`（`1`=家 / `2`=公司）→ `BaiduMapProxy.i(NaviBaseModel, io.reactivex.d)` → 百度 `get_hcinfo`（`"0"`=家 / `"1"`=公司）返回 `RspFavoritePois`（无设置则返回 `10023`）；校验通过后再调 `specialPoiNavi(NaviSpecialPoi)`（`ecarx.naviservice.map.baidu.u.run()`）→ 百度 `start_navi_to_homeorcompany`。
    - **桌面卡片点击（未导航态）**：同时覆盖无参版 `BaiduMapProxy.i()` / `j()` 与 `NaviSpecialPoi`（`u.run()`）两条路径，均已接入 M2。
- **桌面卡片（`NaviServiceUi`）**：
  - `com.ecarx.naviwidget.a.ao` 与 `XCLauncher3` 均识别 `com.baidu.naviauto`（`MapVendor=1`）。
  - TBT 信息走统一内部事件总线 `5001~5010`，无需修改 `NaviServiceUi` 即可显示百度诱导文字/箭头；但实时底图必须等 `XSFNaviService` 发出事件 **`3105`**（`showSurfaceView = true`）才会显示。
  - **无卡片底图阶段（M2）的安全兜底表现**：M3 放行 `MapSurfaceManager` 前，原厂 `MapSurfaceManager.e()` 对 `mapVendor == 1` 走 `default` 分支并主动发送 `3105 (showSurfaceView = false)` 隐藏底图 `SurfaceView`，**不会崩溃或黑屏**；卡片底层显示 `NaviServiceUi` 静态默认占位底图，导航中左上黑框 TBT 信息与右上角车道线仍正常浮显。
  - **分辨率备注**：`1120 × 642` 已由用户确认对应当前 ICON 桌面**小卡片**分辨率；M3 实现时仍应动态读取 `WidgetSurfaceModel` 传入的实际宽高以兼容不同桌面卡片布局。

### 5.1 桌面卡片实拍参考与五层分工（`1120 × 642`）

![ICON 桌面导航卡片实拍参考](assets/desktop_card_ref.jpg)

| 图层 / 区域 | 绘制方 | 切至百度 `22.2.1` 后的实现方式 |
| --- | --- | --- |
| **左上角标题**（“高德地图”） | `NaviServiceUi` 原生 | M2 切到 `MapVendor=1` 后原厂自动切换显示百度 |
| **左上黑框 TBT 卡片**（转向箭头 / 距离 / 下一路名 / 剩余公里 / 退出 / 静音） | `NaviServiceUi` 原生 | M2 将百度 `TurnInfo` + `RemainInfo` 转喂给 `XSFNaviService`，原厂自动渲染（独立于底图 Surface） |
| **右上角车道线**（5 个箭头） | `NaviServiceUi` 原生 | M2 将百度 `LaneInfoParam` 转换为 E02 `MapLanesInfo`；即使底图异常消失，TBT 卡片与车道线仍会保留 |
| **整张动态底图**（道路 / 车标 / 红绿灯倒计时） | `MapSurfaceView` 地图渲染 | M3 喂给百度 **`drawCoDriveMap("widget", surface, config)`**；注意车标应通过 **`coDriveSetMapOffset(x, y)`** 偏移到**右下方安全区（约 75% 宽、65% 高处）**，避开左侧 TBT 卡片与路口图 |
| **左下角红框（路口放大图）** | 地图侧自绘 | `drawCoDriveMap` 纯底图不含路口放大图；如需还原该区域，M3 可在 `NaviServiceUi` 卡片左下角可选叠加小 `SurfaceView` 并喂给百度 **`drawHUDEnlarge`** |

### 5.2 仪表盘实拍参考与避让坐标（`1280 × 480`）

![仪表盘飞屏实拍参考](assets/cluster_ref.jpg)

- **车机原厂绘制（避让区）**：
  - **顶部**：时间、居中媒体卡片、温度；
  - **底部**：电量、`READY`、`AUTO HOLD`、续航、车速；
  - **右侧**：驾驶模式、挡位（`R N D`），以及**原厂 TBT 卡片**（转向箭头 / 距离 / 下一路名 / 剩余公里时间，由 M2 喂给 `NaviDashboardManager` 驱动）。
- **桥接侧自建 `1280 × 480` `Presentation` 三层布局**：
  1. **全屏底层**：`SurfaceView` 喂给百度 **`drawCoDriveMap("cluster", ...)`**，车标居中偏下（约 `x ≈ 50%`、`y ≈ 65%`），避开顶部媒体卡片与底部状态栏；
  2. **左侧红框（路口放大图）**：独立小 `SurfaceView` 放置在 **`x ≈ 150~450`、`y ≈ 105~345`**（约 `300 × 240`），喂给百度 **`drawHUDEnlarge`** 自动绘制官方路口放大图；
  3. **右上红框（车道线）**：独立 Android 车道条控件放置在原厂 TBT 卡片正上方（**`x ≈ 830~1125`、`y ≈ 58~140`**），监听百度 `LaneInfoParam` 绘制，车道数 ≥ 7 时自动等比缩小图标，彻底避免截断。

### 5.3 未开飞屏仪表 TBT、HEV 绿叶与飞屏触发方式

![未开飞屏仪表 TBT 与 HEV 绿叶实拍参考](assets/cluster_tbt_hev_ref.jpg)

- **未开飞屏时的 TBT 与居中限速（`60`）**：
  - 右上角 TBT 卡片与居中限速标牌均由 `NaviDashboardManager` 的 `updateNavigationInfo()` 与 `setSpeedLimitingInfo()` 驱动，**与飞屏完全独立**；M2 接通后不开飞屏也能原生显示。
- **HEV 模式绿色叶子（智能能耗管理 / 省油策略）**：
  - **已静态证实不绑定高德**：实车正在使用的民间高德 7.5（基于公版 `7.5.0.600082`）不含任何 `libGEhp*.so`，且 `XSFNaviService` 全包对 `com.ecarx.xui.adaptapi` 的调用仅限厂商无关的 `INaviInteraction` 与 `ISpeed`。
  - **M2 必接 4 项核心字段**（保证 VCU 接收的数据与高德 7.5 完全等价，策略正常生效）：
    1. `OnNaviStatusChangeListener` → `notifyTurnByTurnStarted()` / `notifyNavigationStatus(1)` / `notifyTurnByTurnStopped()`；
    2. `RemainInfo.remainDistance` → `updateDistanceToDestination()`；
    3. `RemainInfo.remainTime` → `updateETA()`；
    4. `OnSpeedLimitChangeListener` → `setSpeedLimitingInfo()`（附加 `OnHighWaySubscribeInfoChangeListener` → 高速出入口/服务区）。
- **飞屏触发策略（精简决策）**：
  - **放弃三指左/右滑飞屏**（不 Hook `XCGestureService`，减少耦合）；
  - **仅保留方向盘上一首/下一首中间键**：原生走 DIM 回调事件 **`1222`**（`NaviDashboardManager.f(int)`），按开（`i == 2`）时按需启动 `drawCoDriveMap("cluster", ...)`，按关（`i != 2`）时立刻暂停/释放渲染，节省 E02 算力；
  - **导航生命周期联动（默认模式）**：进入导航时置 `V2DIM State = 1`（`co.b(1)`，允许按键开飞屏）；退出导航时自动调用 `setPresentationToDimSwitch(1, f4362a, f4362a, false)` 关闭仪表飞屏并暂停/释放 `drawCoDriveMap("cluster", ...)`；
  - **可选“允许巡航时飞屏”开关**：利用百度 `drawCoDriveMap` 巡航态渲染与 `fpsHome = 10`，在巡航态也保持 `V2DIM State = 1`（需 M3 实车确认 DIM 固件在非导航态是否允许响应方向盘按键切入全屏地图）。

---

## 6. TurnId / LaneId 映射注意事项（已更正）

> [!WARNING]
> **原厂 `ecarx.naviservice.map.baidu.b` 的映射表无法直接复用于百度 `22.2.1`！**
> 原厂 `b.java`（归档于 `E:\learn\automap\rom_inspect\decompiled\XSFNaviService\sources\ecarx\naviservice\map\baidu\b.java`）是给旧版 `hudsdk` 写的：转向键是字符串（如 `"turn_left"`），车道线键是 9 位掩码字符串（如 `"010000000"`）。
> 而百度 `22.2.1` 中 `TurnInfo.turnKind` 是 **整型枚举**，车道线是结构化对象 **`LaneInfoParam -> LaneInfo -> List<LaneItem>`**。

因此，M2 开发 `core/` 数据转换器时：
- 原厂 `b.java`（`f4642a` / `d`）**仅作为 E02 目标值（`TurnId` / `LaneId` 整数编码）的参考表**；
- 必须根据百度 `22.2.1` 的 `TypeConstraint` / `TransformUtil` 枚举定义，重新编写 `turnKind (int) -> E02 TurnId` 与 `LaneItem -> E02 LaneId` 映射器，并配齐 JVM 单元测试。
- `ecarx/naviservice/map/baidu/e.java` 与 `f.java` 可作为组装 `MapGuideInfo`、`MapLanesInfo`、`MapStatusInfo` 字段的参考模板。
