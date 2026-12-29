# 进度看板（PROGRESS）

## 阶段总览

| 阶段 | 状态 | 目标 |
| --- | --- | --- |
| **M0：逆向调研与协议定稿** | **已完成** | 完成 E02 原厂 ROM 与百度 `22.2.1` 协议分析，**完成零信任敌对审核并修正全部 P0/P1 盲区** |
| **M1：桌面 Mock 与百度 Core** | **待开始（下一步）** | PC Android 9 模拟器跑通 `LBSApiService` + **`drawCoDriveMap`（双 `surfaceTag`）+ `drawHUDEnlarge`**（可选对比 `drawHUDMap`） |
| **M2：E02 语音 + 切换 + TBT** | 待开始 | LSPosed 接管 `XSFNaviService` 默认地图与状态机，打通语音、TBT 诱导与 12 声道 |
| **M3：动态底图卡片 + 仪表飞屏** | 待开始 | `MapSurfaceManager` + 事件 `3105` 接通卡片底图；桥接侧自建 `Presentation` 实现仪表全屏投屏 |

---

## M0 已完成项

- [x] 解包分析帝豪 L Hi-P（E02）原厂 ROM（`XSFNaviService`、`NaviServiceUi`、`XSFEASVRService` 等）
- [x] 确认原厂保留 `MapVendor.BAIDU (1)` 适配层与 `DefaultMapMonitor`（`i`/`j`/`k`）默认地图逻辑
- [x] 确认仪表飞屏为 `Presentation` 模式（`SurfaceRenderType=1`）而非传入 `Surface`；定位 `NaviDashboardManager.f4362a` 硬编码
- [x] 定位桌面卡片两处拦截：`BaiduMapProxy` 未实现 `Surface` + `MapSurfaceManager` 白名单仅放行 `0, 5, 6` 且需事件 `3105` 显隐
- [x] 从高德 7.5 民间改版 `MultipleScreen.json` 验证真机副屏分辨率（仪表 `1280×480` / 卡片 `1120×642`）及原厂 TBT UI 叠加特性
- [x] 逆向分析百度车机版 `22.2.1`（`com.baidu.naviauto`），确认 `LBSApiService`、`MapAidlService`、`AES-128-GCM`、`LbsPackageValidator` 及 `BAAudioDelegate`
- [x] **零信任敌对审核与全部 P0/P1 修正**：
  - 证实 `drawMutiScreenMap` 为空壳（必黑屏）；拆解 `classes4.dex` 确认 `drawCoDriveMap`（`BMAOffscreenMapView` 全量同步主屏、可调帧率/DPI、共享 EGL、多 `surfaceTag` 并发）为双屏主力，`drawHUDMap` 为固定深色 HUD 备选，`drawHUDEnlarge` 为独立路口放大图渲染器
  - 实车确认帝豪 L Hi-P 仪表固件不渲染车道线和路口放大图，确定 M3 自建 `Presentation` 叠加 `drawHUDEnlarge` 与自由宽度自绘车道线方案
  - 修正 `HudMapConfig` Parcelable 字段顺序（`offsetY` 在 `offsetX` 前）并补全 `CoDriveMapConfig` 13 字段
  - 修正 `setSDKEventListener(listener, pid)` 必须等于 `APIRequest.pid` 及 `remove_*` 复用 `requestId` 约束
  - 补充 `GCMParameterSpec(128, iv)` 跨平台规范及 6 个核心 Action 的精确 JSON Schema
  - 更正 `b.java` 不可直接复用于百度 `22.2.1`（`int turnKind` & 结构化 `LaneItem`），仅作 E02 目标值参考
- [x] **实刷破解包核验（`吉利车机破解包-313.zip`）**：与原厂 ROM 逐项 SHA-256 比对，确认 `boot.img` 已集成 Magisk，`build.prop`、`XSFNaviService`、`NaviServiceUi`、`XSFEASVRService`、`Gaode.apk` **全部字节级完全一致**，仅 `XCLauncher3.apk` 脱壳重签（仍保留百度/高德/卡片支持）、移除 `OTA.apk`、新增 `Settings.apk` 与 `com.ecarx.qq.tool`
- [x] **实车语音链路验证（百度 `20.1.7`）**：连续打开百度 3 次后默认路由已切至 `MapVendor=1`（喊“回家”报未设置家而非走高德）；喊“百度地图导航到 xxx”穿透云端 NLU 直达 `BaiduMapProxy`（仅因 `20.1.7` 移除老版 `NaviautoAPIService` 报“SDK 错误”），确认语音两步流程（后台 `searchByKeyword` → 选定后 `routePlanOrNavi`）与文档判断完全一致
- [x] **百度 `22.2.1` 冷启动（Cold Boot）机制核验**：确认 `BABootReceiver`、`ForeGroundBroadcastExposeService`（`exported=true`、`extra_from_external=true`）、`FGSStarterActivity`、`add_on_engine_init_status_listener` 与 `lbsOpenMapCacheListener`（自动 `openMap()` 并缓存 `route_plan`），无需魔改 APK 即可实现开机无界面后台初始化与冷启动出图
- [x] 初始化 `E:\learn\e02-baidu-bridge` 与 Git 仓库，沉淀 `docs/` 规范文档

---

## M1 任务清单（下一步）

- [ ] 本机安装/确认 Android Studio 与 Android 9（API 28）模拟器（支持 `armeabi-v7a` 或带 ARM 转译的镜像）
- [ ] 验证百度 `22.2.1` APK 在模拟器（及备选小米平板 8）中正常启动与定位模拟
- [ ] 建立 Gradle 多模块骨架（`core/`、`mock-host/`、`lsposed-module/`）
- [ ] 在 `core/` 编写 AIDL 定义（`IMapAutoAPIService`、`IEventListener`、`IMapAidlService`）及精确 Parcelable（`HudMapConfig`、`CoDriveMapConfig`）
- [ ] 实现 `LBSApiService` 绑定（`cookie == pid`）、`on_sync_connect_state` 握手、`AES/GCM/NoPadding`（`GCMParameterSpec(128, iv)` + 允许 Base64 换行）+ JVM 单元测试
- [ ] 实现 6 个核心 Action 的数据模型（`route_plan`、`request_keyword_search` 异步回调、`List<TurnInfo>`、`RemainInfo`、`LaneInfoParam`、基础类型 `PrimitiveDataParser`）
- [ ] 在 `mock-host/` 实现测试面板：发起算路/关键词搜索/取消导航/静音，实时显示 TBT / ETA / 车道线 / 限速回调日志
- [ ] 在 `mock-host/` 实现双 `SurfaceView`（`1280×480` + `1120×642`）+ 路口图小 `SurfaceView`，**主力使用双 `surfaceTag` 的 `drawCoDriveMap` + `drawHUDEnlarge`**（可选对比 `drawHUDMap`，勿用空壳 `drawMutiScreenMap`）验证并发渲染、帧率与销毁重建
- [ ] 在 `mock-host/` 验证**冷启动（Cold Boot）**：`am force-stop com.baidu.naviauto` 后仅绑定 `LBSApiService` / 启动 `ForeGroundBroadcastExposeService`（带 `extra_from_external=true`），确认无需打开 `MapsActivity` 即可收到 `isEngineInit == true`、发起后台 `request_keyword_search` 并让 `drawCoDriveMap` 正常出图

---

## M2 任务清单

- [ ] 实车安装 Magisk Zygisk + LSPosed（API 28 兼容版）
- [ ] 验证调用权限策略（见下方待验证项 #1）
- [ ] 在 `lsposed-module/` 实现**单地图互斥切换 UI（方案 A）**：切换时同步设置系统默认地图（`DefaultSettingAPI.setDefaultApp("map", "baidumap" / "amap")` + 同步 `naviservice_defaultmap_key`）并写入模块状态；切到百度时经 `su` 执行 `pm disable-user --user 0 com.autonavi.amapauto` + `am force-stop com.autonavi.amapauto` → `pm enable com.baidu.naviauto` + 拉起 `ForeGroundBroadcastExposeService` → `am force-stop ecarx.naviservice` 自动触发 `NaviServiceUi` 刷新卡片（切回高德完全对称逆向执行）
- [ ] Hook `XSFNaviService` 默认地图与路由（`cf.c()` / `cf.c(int)` / `cf.f()` / `cf.j(int)` / `k.java` / `j.java` 事件 `2104` / `bh.a` / `bh.b`）
- [ ] 基于百度 `22.2.1` 枚举重新编写 `turnKind (int) -> E02 TurnId` 和 `LaneItem -> E02 LaneId` 映射器 + JVM 单元测试（参照原厂 `b.java` 目标值表）
- [ ] **接入 HEV 绿叶与限速必接的 4 项遥测信号**（保障 VCU 智能能耗管理与高德 7.5 等价生效）：`OnNaviStatusChangeListener` → `notifyTurnByTurnStarted/notifyNavigationStatus(1)/Stopped`、`RemainInfo.remainDistance` → `updateDistanceToDestination`、`RemainInfo.remainTime` → `updateETA`、`OnSpeedLimitChangeListener` → `setSpeedLimitingInfo`（附加高速出入口/服务区）
- [ ] 实车验证：直接喊“导航到 XX”、取消导航、未开飞屏仪表与桌面卡片 TBT/限速 `60`、**HEV 导航绿色叶子**
- [ ] 实车验证：百度 `22.2.1` 导航播报是否正常走车机 12 声道

---

## M3 任务清单

- [ ] 接通桌面卡片实时底图（`1120×642`，确认对应 ICON 桌面小卡片尺寸；实现时动态读取 `WidgetSurfaceModel` 宽高以兼容大卡片）：Hook `MapSurfaceManager`（`ecarx.naviservice.widget.a.b`）放行 `mapVendor=1`、注意 `(642, 1120)` 高宽顺序、首帧后发事件 **`3105`**（`showSurfaceView=true`），画面喂给 `drawCoDriveMap` 并调用 **`coDriveSetMapOffset(x, y)`** 将车标偏移至右下方安全区（约 75% 宽、65% 高）；如需还原左下角路口放大图红框，可选叠加小 `SurfaceView` 喂给 `drawHUDEnlarge`
- [ ] 实现并验证实车**冷启动**：开机后台自动拉起 `ForeGroundBroadcastExposeService` + 绑定 `LBSApiService`，订阅 `isEngineInit == true` 后直接触发卡片 `drawCoDriveMap` 渲染（无需手动打开百度地图即可卡片出图 + 直接语音导航）
- [ ] 接通仪表盘全屏底图（`1280×480`）：在桥接侧监听副屏 `Display` 自建 `1280×480` `Presentation`，底层铺满 `SurfaceView` 喂给 **`drawCoDriveMap`**（可选 `drawHUDMap`），侧边叠加小 `SurfaceView` 喂给 **`drawHUDEnlarge`** 显示百度官方路口放大图，顶部/右上叠加自绘 Android 车道线控件（监听 `LaneInfoParam`，自由宽度避免 7 车道截断），**并将 `NaviDashboardManager.f4362a` 设为承载该 `Presentation` 的包名（而非 `"com.baidu.naviauto"`）**；**飞屏开关仅对接方向盘中间键事件 `1222`（`NaviDashboardManager.f(int)`），开（`i == 2`）才渲染、关（`i != 2`）即暂停/释放，不做三指飞屏**
- [ ] 实现飞屏生命周期联动：默认**仅导航态允许按键投屏，退出导航自动调用 `setPresentationToDimSwitch(..., false)` 关闭飞屏并释放渲染**；模块设置提供可选开关**“允许巡航时飞屏”**（巡航态保持 `V2DIM State = 1` + `fpsHome = 10`）
- [ ] 验证冷启动、前后台切换、熄火休眠唤醒、切回高德兜底时的 Surface 与 Presentation 生命周期
- [ ] 调优仪表/卡片缩放等级（`mapLevel`）、DPI（`customDpi`）、车标偏移（`offsetX`/`offsetY`）、帧率及元素显隐，避免与原厂仪表 UI 重叠

---

## 待实车验证项（Open Questions）

1. **`XSFNaviService`（`ecarx.naviservice`）是否以系统签名放行 `LbsPackageValidator`？**
   - 已知 `XSFNaviService` Manifest 未声明 `android.uid.system`（属 `priv-app`）。
   - 方案备选：若其签名非 ROM `android` 平台签名，直接在 LSPosed 模块中勾选 `com.baidu.naviauto` Hook `LbsPackageValidator.checkSignature(int)` 放行指定 UID（或走独立 UID 1000 守护进程中转）。
2. ~~**小咖语音云端 NLU 是否支持“用百度导航到 XX”？**~~ **（已实车验证通过 ✅）**
   - 2026-12-28 实车测试百度 `20.1.7`：喊“百度地图导航到 xxx”未在云端被拦截，已成功穿透至 `XSFNaviService` 的 `BaiduMapProxy`（因 `20.1.7` 同样移除老版 `NaviautoAPIService` 而在 `searchByKeyword` 阶段报“SDK 错误”）；喊“回家”也已正确路由至 `MapVendor=1`（报“未设置家”而非高德的家）。
3. **百度 `22.2.1` 在 E02 上是否开箱即走 12 声道？**
   - `BAAudioDelegate` 支持配置 `AudioAttributes` 且异常回退为 `USAGE_ASSISTANCE_NAVIGATION_GUIDANCE (12)`；需实车确认默认状态及与音乐/蓝牙电话混音效果。
4. **多屏离屏渲染并发与性能（双 `drawCoDriveMap` + `drawHUDEnlarge`）**
   - M1 在模拟器上重点验证两个独立 `surfaceTag` 的 `drawCoDriveMap`（`1280×480` + `1120×642`）及 `drawHUDEnlarge` 同时挂载时的渲染稳定性；若实车性能吃紧，可下调 `fpsNavi` / `fpsHome` 或将卡片/仪表切换为按需启停。
5. **巡航态（非导航）下仪表 DIM 固件是否放行方向盘飞屏按键？**
   - 软件层已确认百度 `drawCoDriveMap` 支持巡航渲染且 `XSFNaviService` 可在巡航态置 `V2DIM State = 1`；需 M3 实车确认 DIM 固件在未发出 `notifyNavigationStatus(1)` 时是否响应方向盘按键切入全屏地图（若固件硬校验，则维持默认“仅导航时投屏”）。
