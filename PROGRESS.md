# 进度看板（PROGRESS）

## 阶段总览

| 阶段 | 状态 | 目标 |
| --- | --- | --- |
| **M0：逆向调研与协议定稿** | **已完成** | 完成 E02 原厂 ROM 与百度 `22.2.1` 协议分析，**完成零信任敌对审核并修正全部 P0/P1 盲区** |
| **M1：桌面 Mock 与百度 Core** | **已完成** | PC Android 9 模拟器跑通 `LBSApiService`、冷启动后台搜索与出图、TBT/ETA/车道线/限速及 **双 `drawCoDriveMap`（3D 车头朝上 + 精确偏移）** |
| **M2：E02 语音 + 切换 + TBT** | **代码已打包（转向 M2.5 重构）** | LSPosed 接管 `XSFNaviService` 默认地图与状态机，打通语音（含途经点/回家去公司）、TBT 诱导与 12 声道 |
| **M2.5：薄 Hook + 独立中间层重构** | **实车首测修复完成（待二轮复测验收）** | 仅保留 3 块确定性底座 Hook，将 `INaviautoAPIService`（含 5 条 `bdmapauto://` 绕路指令）重定向至 `:bridge` 独立中间层 Service，100% 捕获指令并收敛 M3 双屏控制（见 [04_m25_thin_bridge_architecture.md](docs/04_m25_thin_bridge_architecture.md)） |
| **M3：动态底图卡片 + 仪表飞屏** | 待开始 | 中间层 `ScreenCoordinator` 统一托管：卡片 `Surface` 零拷贝转交 + `MapSurfaceManager`/事件 `3105`；自建 `1280×480` 仪表 `Presentation` |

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

- [x] 准备第三方 Android 9（API 28）模拟器（`emulator-5554`，API `28`，`armeabi-v7a` 转译 + Root `uid=0`；本机命令行构建环境 `D:\Android` JDK 17 + Android SDK + `adb` 已就绪，无需 Android Studio）
- [x] 验证百度 `22.2.1` APK 在模拟器（及备选小米平板 8）中正常启动与定位模拟（`emulator-5554` 安装启动 `MapsActivity` 并确认出图）
- [x] 建立 Gradle 多模块骨架（`core/`、`mock-host/`、`lsposed-module/`）
- [x] 在 `core/` 编写 AIDL 定义（`IMapAutoAPIService`、`IEventListener`、`IMapAidlService`）及精确 Parcelable（`HudMapConfig`、`CoDriveMapConfig`、`MutiOtherParam`）
- [x] 实现 `LBSApiService` 绑定（`cookie == pid`）、`on_sync_connect_state` 握手、`AES/GCM/NoPadding`（`GCMParameterSpec(128, iv)` + 允许 Base64 换行）+ JVM 单元测试
- [x] 实现 6 个核心 Action 的数据模型（`route_plan`、`request_keyword_search` 异步回调、`List<TurnInfo>`、`RemainInfo`、`LaneInfoParam`、基础类型 `PrimitiveDataParser`）
- [x] 在 `mock-host/` 实现测试面板：发起算路/关键词搜索/取消导航/静音，实时显示 TBT / ETA / 车道线（`0=SHOW/1=UPDATE/2=HIDE`，已实测 `3/4/5/7` 车道）/ 限速回调日志（已实测 `requestMap` 须用 `Map<String, Any?>`）
- [x] 在 `mock-host/` 实现双 `SurfaceView` + 路口图小 `SurfaceView` 与 `ICoDriveMapAidlApi` 视角控制，**主力双 `surfaceTag` `drawCoDriveMap` 并发渲染、3D 车头朝上、精确车标偏移及退后台重建自动恢复均已实拍验证**（待补充：短途立交路线触发 `drawHUDEnlarge` 路口放大图实测）
- [x] 在 `mock-host/` 验证**冷启动（Cold Boot）**：`am force-stop` 后全程不打开 `MapsActivity`，仅拉起 `ForeGroundBroadcastExposeService` + 绑定 `LBSApiService` 即可完成 `is_engine_init == true`、无界面双屏出图以及后台 `request_keyword_search`（实测 `taskId=3, count=10, first=中国石化加油站(北顺利站) (29.1公里)`，`AreaSearchPoi.distance` 已修正为 `String`）

---

## M2 任务清单

- [x] 实车安装 Magisk Zygisk + LSPosed（API 28 兼容版：Magisk 25 内置 Zygisk + 官方 `LSPosed-v1.9.2-7024-zygisk-release.zip`；2026-12-29 实车已成功加载并运行）
- [x] 验证调用权限策略（见下方待验证项 #1；2026-12-29 实车确认 `BaiduHook` 放行 `LbsPackageValidator` 后 `XSFNaviService` 成功握手百度 `22.2.1` 并收到真实 TBT/ETA/车道线/限速）
- [x] 修复首测两处阻塞并补齐构建标识：`bh.x()` + `proxy.t()` + `g.s()` 幂等修复重连风暴；`is_in_navi` + TBT/ETA 自动补发 `bz(2002) status=16`；主界面与日志注入 Git 短 Hash + 编译时间（`v0.2.0 (221570f · 12-29 20:19)`，待次日实车复测）
- [x] 在 `lsposed-module/` 实现**单地图互斥切换 UI（方案 A）**：切换状态写入与 `su` 互斥启停脚本（`pm disable-user --user 0` / `pm enable` / `ForeGroundBroadcastExposeService` 冷启动 / `am force-stop ecarx.naviservice`），已补齐 `ACCESS_SUPERUSER` 权限声明并在雷电模拟器预览 UI（待实车确认是否需额外显式写入 `DefaultSettingAPI` / `naviservice_defaultmap_key`）
- [x] Hook `XSFNaviService` 默认地图与路由（`cf.c()` / `cf.c(int)` / `cf.f()` / `k.java` / `j.java` 事件 `2104` / `BaiduMapProxy` / `bh.y()`）
- [x] 补齐语音与卡片全核心通路：`searchByKeyword`、`routePlanOrNavi`（透传 `uid`/`address`）、`stopNavi`/`openMap`、**语音取消导航 `m.run()`**、**语音回到地图 `k.run()`**、**周边搜 `g.g(m,d)`**、**导航中「添加途经点」**（`ai.run()` → `add_via_point`）、**「回家 / 去公司」双通路**（`g.i(NaviBaseModel, d)` → `get_hcinfo` 校验 + `u.run()` 拦截 `NaviSpecialPoi` 及 `g.i()`/`g.j()` → `start_navi_to_homeorcompany`）、**后台防 NPE 生命周期方法**（`g.b/c/m/n/q/r`）
- [x] 基于百度 `22.2.1` 枚举编写 `E02NavMapper`（`turnKind (int) -> E02 TurnId` 和 `LaneItem -> E02 LaneId`）+ JVM 单元测试（`core` 单测全部通过，实车按日志微调冷门图标码）
- [x] **接入 HEV 绿叶与限速必接的 4 项遥测信号**（`OnNaviStatusChangeListener`、`RemainInfo.remainDistance`、`RemainInfo.remainTime`、`OnSpeedLimitChangeListener`，并转发 `bz(2009)` 车道线至桌面卡片）
- [ ] 实车验证：直接喊“导航到 XX”（含导航中选添加途经点/更换目的地）、“回家/去公司”、取消导航、卡片点击回家/去公司、未开飞屏仪表与桌面卡片 TBT/限速 `60`、**HEV 导航绿色叶子**
- [ ] **补齐长尾语音与卡片控制指令**（M2 已接核心搜地址/周边搜/算路/添加途经点/回家去公司/打开地图/取消导航，后续按需在 `XsfNaviHook` 补挂钩）：桌面卡片「静音 / 取消静音」按钮、语音「沿途搜」、「切换路线 / 避开拥堵」、「放大 / 缩小地图」
- [ ] **实车校正冷门转向箭头与车道线编码**：实车跑一圈对照 logcat，核对 `E02NavMapper` 中百度 `22.2.1` 个别复杂转向（如环岛、左右合流、调头）与车道组合的 `turnKind` / `LaneDirection` 映射
- [x] **实车验证导航 TTS 混音通道**：2026-12-29 实车验证百度 `22.2.1` 开箱即走 12 声道，可直接用方向盘调节导航音量（无需额外音频路由 Hook）

---

## M2.5 任务清单（薄 Hook + 独立中间层重构）

> 架构设计定稿于 [docs/04_m25_thin_bridge_architecture.md](docs/04_m25_thin_bridge_architecture.md)（2026-12-30 `/grill-me` 拍板：单 APK `:bridge` 独立进程、AIDL `onPushMsg` 扩展 3 个无损主题、M3 渲染全收敛至中间层、一次配齐 ~20 个高频命令、直接替换旧重型 Hook）。

- [x] 工程配置（AIDL 置 `:core` 共享 + `junit`）、`BridgeConfig.readInBridge()` 与 `BridgeLogger` 多进程加固；还原 `INaviautoAPIService.aidl`（62 个 TRANSACTION 字节级一致）与 `IOnMessageListener.aidl`，编写 `LegacyProtocolTranslator` + `LegacyBridgeDispatcher`（覆盖全部 ~20 个高频命令、枚举/1e5 坐标转换、`err=13` 幂等成功、`searchNearby` 自动补定位 + `e02_bridge_tbt/speed/lane` 无损主题）+ JVM 单元测试
- [x] 实现并导出 `LegacyBaiduBridgeService`（`android:process=":bridge"`、`callingUid` 白名单、含 `err=10` 引擎延迟订阅与自愈、未实现接口 `[UNHANDLED]` 日志兜底），并在雷电模拟器（`emulator-5554`，临时 platform 签名副本）直连官方百度 `22.2.1` 完成三端联调（`MockHost -> :bridge -> Baidu 22.2.1`，冒烟 19/19 通过，搜索/周边/逆地理/跳转搜索框/控制全通）
- [x] 瘦身 `XsfNaviHook.kt`（保留默认地图锁、`core.impl.a.a()` `bindService` 重定向 + `setIsAlive(true)` 2s 断线自愈、`sendNotification` + `a.b(uri)` 导回 5 条 `bdmapauto://` 绕路指令、`b.a(topic, msg)` 3 主题转发、`b.a()/b.b()/b.c()` 空拦截），移除旧重型 `BaiduMapProxy` 业务 Hook 与 `BaiduBridgeController.kt`；优化 `BaiduHook.kt` 遍历 `getPackagesForUid(uid)`
- [x] M3 副屏渲染前置准备：`ScreenCoordinator` + `IBridgeDisplayService.aidl` + 纯新架构 `mock-host`（零直连百度、双 `CoDrive`/`HUD` + 双 `drawHUDEnlarge` 预览、`jy.a.isHudOffscreenUsed()` Hook、`PixelFormat.TRANSLUCENT` 透明底避免黑框、模块设置独立 `clusterRenderMode`/`widgetRenderMode`）；对齐 `E02NavMapper` 百度 `22.2.1` `LaneDirectionType (5/6/7)` / `LaneValidType (0/1/2)` / 特殊车道 `LaneType (2..8)`
- [x] **2026-12-30 M2.5 实车首测（`9421ed4`）与 5 项修复（`ae90574`）**：
  - 实车首测通过：冷启动、卡片跳转地图、卡片按钮、语音“回家”、仪表 TBT、卡片 TBT + 车道线；
  - 针对实车日志与拍照完成 5 项修复：① TBT 下个路口实时距离改取 `TurnInfo.remainDistance`（不再冻结于 `distanceToNextTurn`）；② 按 `Constants.TurnKind (1..82)` 与 `b.f4642a` 重建全量转向图标映射（修复 `19=RIGHT_SIDE_IC` 误映为终点旗）；③ 去掉 `turn_info`/`remain_info` 反向拉起导航态、`navi_status=false` 与 `stop_navi err=8` 强制清空缓存并推 `isInNavi=false` + 空车道；④ 修复 `BaiduLbsClient.onServiceDisconnected` 未重置 `isBound` 导致断连后无法重连（并加 5s 握手看门狗）；⑤ `BaiduHook` 拦截 `SpeechEventManager.startWakeUp` 释放小咖语音麦克风。
  - 注：方向盘中键（1222）飞屏镜像整个中控屏属 M2.5 预期行为，将在 M3 接入自建 `Presentation` + `NaviDashboardManager.f4362a` Hook 后解决。
- [ ] 实车全量验收（二轮复测）：验证上述 5 项修复、语音全套（导航到 XX / 途经点 / 周边搜 / 取消 / 回家去公司）、强杀百度恢复、高德↔百度切换、HEV 导航绿叶及 `[UNHANDLED]` 日志检查

---

## M3 任务清单

- [ ] 接通桌面卡片实时底图（`1120×642`，确认对应 ICON 桌面小卡片尺寸；实现时动态读取 `WidgetSurfaceModel` 宽高以兼容大卡片）：Hook `MapSurfaceManager`（`ecarx.naviservice.widget.a.b`）放行 `mapVendor=1`、注意 `(642, 1120)` 高宽顺序、首帧后发事件 **`3105`**（`showSurfaceView=true`），画面喂给 `drawCoDriveMap` 并调用 **`coDriveSetMapOffset(x, y)`** 将车标偏移至右下方安全区（约 75% 宽、65% 高）；如需还原左下角路口放大图红框，可选叠加小 `SurfaceView` 喂给 `drawHUDEnlarge`
- [ ] 实现并验证实车**冷启动**：开机后台自动拉起 `ForeGroundBroadcastExposeService` + 绑定 `LBSApiService`，订阅 `isEngineInit == true` 后直接触发卡片 `drawCoDriveMap` 渲染（无需手动打开百度地图即可卡片出图 + 直接语音导航）
- [ ] 接通仪表盘全屏底图（`1280×480`）：在桥接侧监听副屏 `Display` 自建 `1280×480` `Presentation`，底层铺满 `SurfaceView` 喂给 **`drawCoDriveMap`**（可选 `drawHUDMap`），侧边叠加小 `SurfaceView` 喂给 **`drawHUDEnlarge`** 显示百度官方路口放大图，顶部/右上叠加自绘 Android 车道线控件 **`ClusterLaneView`**（**设计已定稿**，见 [docs/05_m3_cluster_lane_view_design.md](docs/05_m3_cluster_lane_view_design.md)：直吃 `LaneInfoParam`、纯色实底昼夜自动切换、统一主干矢量箭头、逐车道自适应大小与强推荐底框、居中 TBT 上方超宽左让+等比缩放），**并将 `NaviDashboardManager.f4362a` 设为承载该 `Presentation` 的包名（而非 `"com.baidu.naviauto"`）**；**飞屏开关仅对接方向盘中间键事件 `1222`（`NaviDashboardManager.f(int)`），开（`i == 2`）才渲染、关（`i != 2`）即暂停/释放，不做三指飞屏**
- [ ] 实现飞屏生命周期联动：默认**仅导航态允许按键投屏，退出导航自动调用 `setPresentationToDimSwitch(..., false)` 关闭飞屏并释放渲染**；模块设置提供可选开关**“允许巡航时飞屏”**（巡航态保持 `V2DIM State = 1` + `fpsHome = 10`）
- [ ] 验证冷启动、前后台切换、熄火休眠唤醒、切回高德兜底时的 Surface 与 Presentation 生命周期
- [ ] 调优仪表/卡片缩放等级（`mapLevel`）、DPI（`customDpi`）、车标偏移（`offsetX`/`offsetY`）、帧率及元素显隐，避免与原厂仪表 UI 重叠
  - **已拍板默认偏好**：双 **`drawCoDriveMap`** + **3D 车头朝上（`BIRDVIEW = 1`）** + **仪表中间偏下 `(0, -0.22*h)` / 卡片右下 `(+0.22*w, -0.18*h)`** + **动态缩放可配置（默认开启：M2/M3 经 LSPosed 在 `yx/c.java` `onMapLoaded` 补调 `setMapAutoLevelStatus(true)`；并提供「自动动态缩放 / 跟随主屏缩放 / 独立固定」开关）** + 底部 Logo 水印按需容器底部裁切约 `50px`

### E02（MT6771）性能与减负硬性要求

1. **绝不三屏并发**：切进百度主屏或其它全屏 App 时，桌面卡片不可见必须触发 `pauseCoDriveMap` / `destroyCoDriveMap` 停止渲染，确保同时最多 2 屏并发。
2. **仪表飞屏严格按需启停**：仅方向盘中间键 `1222` 按开时启动 `drawCoDriveMap("cluster")`，按关或退出导航立即暂停/销毁释放（不开飞屏 0 开销）。
3. **主动限帧**：`CoDriveMapConfig` 导航态限帧 `15~20fps`、巡航态 `10fps`。
4. **极简兜底模式**：若实车双 `drawCoDriveMap` 仍吃紧，支持仪表一键切换至更轻量的 `drawHUDMap` 模式。

> 注：副屏 3D 建筑与 POI 图层（`CoDriveMapDef.Element`）暂不默认关闭，待 M3 实车看视觉与帧率效果后再决定是否按需精简。

---

## 待实车验证项（Open Questions）

1. ~~**`XSFNaviService`（`ecarx.naviservice`）是否以系统签名放行 `LbsPackageValidator`？**~~ **（已实车验证通过 ✅）**
   - 已知 `XSFNaviService` Manifest 未声明 `android.uid.system`（属 `priv-app`）；2026-12-29 实车通过 LSPosed 在 `com.baidu.naviauto` 中 Hook `LbsPackageValidator.checkSignature(int/String)` 放行后，已成功完成 AES 握手并收到实时导航遥测。
2. ~~**小咖语音云端 NLU 是否支持“用百度导航到 XX”？**~~ **（已实车验证通过 ✅）**
   - 2026-12-28 实车测试百度 `20.1.7`：喊“百度地图导航到 xxx”未在云端被拦截，已成功穿透至 `XSFNaviService` 的 `BaiduMapProxy`（因 `20.1.7` 同样移除老版 `NaviautoAPIService` 而在 `searchByKeyword` 阶段报“SDK 错误”）；喊“回家”也已正确路由至 `MapVendor=1`（报“未设置家”而非高德的家）。
3. ~~**百度 `22.2.1` 在 E02 上是否开箱即走 12 声道？**~~ **（已实车验证通过 ✅）**
   - `BAAudioDelegate` 支持配置 `AudioAttributes` 且异常回退为 `USAGE_ASSISTANCE_NAVIGATION_GUIDANCE (12)`；2026-12-29 实车确认 12 声道开箱通过，方向盘可直接调节导航音量。
4. **多屏离屏渲染并发与性能（双 `drawCoDriveMap` + `drawHUDEnlarge`）**
   - M1 在模拟器上重点验证两个独立 `surfaceTag` 的 `drawCoDriveMap`（`1280×480` + `1120×642`）及 `drawHUDEnlarge` 同时挂载时的渲染稳定性；若实车性能吃紧，可下调 `fpsNavi` / `fpsHome` 或将卡片/仪表切换为按需启停。
5. **巡航态（非导航）下仪表 DIM 固件是否放行方向盘飞屏按键？**
   - 软件层已确认百度 `drawCoDriveMap` 支持巡航渲染且 `XSFNaviService` 可在巡航态置 `V2DIM State = 1`；需 M3 实车确认 DIM 固件在未发出 `notifyNavigationStatus(1)` 时是否响应方向盘按键切入全屏地图（若固件硬校验，则维持默认“仅导航时投屏”）。
