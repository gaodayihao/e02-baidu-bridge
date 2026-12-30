# 04. M2.5 薄 Hook + 独立中间层 Service 架构设计（v2 · 零信任审计修订版）

> 本文档固化 2026-12-30 `/grill-me` 架构评审拍板的 6 项设计决策，并已逐项修复首轮零信任敌对审核发现的全部 **6 个 P0 缺陷、8 个 P1 缺口与 4 个 P2 建议**，作为 M2.5 重构及 M3 双屏渲染收敛的直接施工规范。

---

## 1. 重构动机与目标

### 现状痛点（重型寄生 `BaiduMapProxy` Hook）
- 直接 Hook `ecarx.naviservice.map.baidu` 下多个混淆类（`g / ai / u / m / k`），存在**黑盒多、易漏 Hook、JADX 重命名字段踩坑**（如 `f4679a` vs 真实字段 `a`）及遗留 `this.f4651a == null` 的 NPE 风险。
- 业务桥接与 `ecarx.naviservice` 同进程耦合，异常会波及系统导航中枢，且难以脱离车机/LSPosed 独立调试。

### 新架构目标（极薄底座 Hook + 独立中间层 Service）
反编译 `ecarx.naviservice` 确认：原厂 `BaiduMapProxy` 的全部业务调用最终都汇聚到 `com.baidu.naviauto.sdk.core.impl.a`（`NaviautoAPIManagerImpl`）：
- 大多数指令通过 `a.a()` 绑定的老版 `INaviautoAPIService` AIDL（**62 个独立具名 TRANSACTION 方法**，无统一 `sendRequest`/`sendNotification` AIDL）发出；
- **另有 5 条核心指令**在 `a.java` 内直接调用 `a.b("bdmapauto://...")`（`startActivity`）绕过了 AIDL，因此在底座 2 中一并做轻量拦截并导回 `INaviautoAPIService`。

通过极薄底座 Hook 让 `XSFNaviService` 原厂逻辑 100% 正常运行并连向我们的独立中间层 Service：
1. **指令零漏网**：所有语音、卡片、沿途搜、缩放、路况、偏好等请求 100% 进入中间层；未实现指令统一打 `[UNHANDLED]` 日志并返回安全默认值。
2. **状态机原生自洽**：`g.s()`（`g.java:347-358`）除 `NaviautoAPIManager` 与 `b.a()` 外无其他 `bindService` 或前置拦截；`g.h()` 自动通过反射将 `ServiceConnection` 包为 `bx`、`DeathRecipient` 包为 `bw`，因此无需 Hook `g.s()`，`proxy.t()/u()/v()` 与 `bh.x()/y()` 全部自然运转。
3. **进程级崩溃隔离 + 可独立单测**：中间层独立进程运行，协议转换层支持纯 JVM 单元测试及模拟器直连联调。
4. **单点控双屏并发**：M3 卡片 `Surface` 与仪表 `Presentation` 统一收敛到中间层，在 E02（MT6771）上原子级落实「绝不三屏并发」。

---

## 2. 六项已拍板架构决策

| # | 决策项 | 拍板结论 |
| --- | --- | --- |
| 1 | **推进节奏** | 不等待旧版重型 Hook 实车复测，直接落盘 M2.5 重构设计并按新架构推进。 |
| 2 | **打包与进程** | 合并在现有 `lsposed-module` 单一 APK（`com.e02.baidubridge.lsposed`）内，导出独立进程 `android:process=":bridge"` 运行的 `LegacyBaiduBridgeService`（平板仅需推 1 个包）。 |
| 3 | **TBT/ETA/车道线/限速回传** | **方案 A**：复用现有 `IOnMessageListener.onPushMsg(topic, json)` 扩展 3 个无损主题（`e02_bridge_tbt` / `e02_bridge_speed` / `e02_bridge_lane`），`XsfNaviHook` 在 `b.a(String, String)` 加约 15 行极薄转发发 `bz(2000/2001/2009)`，并同时空拦截 `b.a()` / `b.b()` / `b.c()` 彻底停用老 `hudsdk`；标准状态事件（`bz(2002)`）复用原厂 `cmd_startStopNaviPush` / `cmd_inOutMap` 等消息。 |
| 4 | **M3 双屏渲染归属** | **方案 A**：全部收敛到中间层 `:bridge` 进程，统一持有百度 `LBSApiService` + `MapAidlService`，托管 `1280×480` 仪表 `Presentation`，桌面卡片 `Surface` 由薄 Hook 零拷贝跨进程转交中间层，由单一 `ScreenCoordinator` 原子控制双屏并发。 |
| 5 | **命令覆盖范围** | 一次性配齐 `XSFNaviService` 实际调用的全部 ~20 个核心/高频接口；其余未用到接口统一记录 `[UNHANDLED]` 日志并返回安全默认值。 |
| 6 | **迁移与验证策略** | 直接彻底替换旧版重型 `BaiduMapProxy` Hook（旧版保留于 Git `a3c708b` 随时可回退），补齐协议翻译 JVM 单元测试 + 雷电模拟器（`emulator-5554`）直连 `LegacyBaiduBridgeService` 联调验证后再上车。 |

> **MT6771（E02）零拷贝说明**：跨进程传递 `Surface` 只传递 `IGraphicBufferProducer` Binder 句柄，百度 `MapAidlService` 直接向 BufferQueue 渲染，每帧 0 字节拷贝经过中间层、0% 额外 CPU 开销；同时全系统仅维持 **1 条** `LBSApiService` 连接与 **1 条** `MapAidlService` 连接，比双进程拆分更省内存且杜绝竞态三屏并发。

---

## 3. 系统拓扑

```mermaid
flowchart TD
    subgraph XSF["ecarx.naviservice (仅 3 块确定性薄 Hook)"]
        A1["底座 1: DefaultMapMonitor(j/k) + MapManager(cf) 锁百度"]
        A2["底座 2: core.impl.a.a() 重定向 + sendNotification/b(uri) 导回 5 条 bdmapauto:// + b.a()/b.b()/b.c()"]
        A3["底座 3 (M3): MapSurfaceManager 放行/3105/转交 Surface + NaviDashboardManager(1222)"]
        ORIG["原厂 BaiduMapProxy 全量正常运行 (含 g.s() / bh.x / bh.y)"]
        ORIG --> A2
    end

    subgraph BRIDGE["com.e02.baidubridge.lsposed (独立进程 :bridge)"]
        SVC["LegacyBaiduBridgeService (INaviautoAPIService.Stub + callingUid 白名单)"]
        TRANS["LegacyProtocolTranslator (老 JSON <-> 新 BaiduModels)"]
        LBS["BaiduLbsClient (:core, 含 err=10 延迟订阅与自愈)"]
        SC["M3 ScreenCoordinator + BaiduOffscreenMapClient + 1280x480 Presentation"]
        SVC --> TRANS --> LBS
        SVC --> SC
    end

    subgraph BAIDU["官方未改版 com.baidu.naviauto 22.2.1 (2 处轻量 Hook)"]
        BH["BaiduHook: LbsPackageValidator 放行 + onMapLoaded 自动缩放"]
        LBS_SVC["LBSApiService (AES-128-GCM AIDL)"]
        AIDL_SVC["MapAidlService (drawCoDriveMap / drawHUDEnlarge)"]
    end

    A2 <-->|"标准 AIDL: 62 方法 INaviautoAPIService + IOnMessageListener"| SVC
    A3 -.->|"M3: 跨进程零拷贝传 Surface / 按键 1222"| SC
    LBS <-->|"AES-GCM AIDL"| LBS_SVC
    SC <-->|"离屏 Surface 句柄"| AIDL_SVC
    BH -.-> LBS_SVC
    BH -.-> AIDL_SVC
```

---

## 4. `ecarx.naviservice` 极薄 Hook 清单（全量仅 3 块底座）

| 底座 | 目标类与方法 | 职责与硬性约束 |
| --- | --- | --- |
| **底座 1：默认地图锁百度** | `DefaultMapMonitor` (`j/k`)、`MapManager` (`cf`) | 保留现有逻辑，当 `active_map == "baidu"` 时锁定 `vendor = 1`。 |
| **底座 2a：唯一连接重定向** | `com.baidu.naviauto.sdk.core.impl.a.a()`（无参） | 替换目标 `ComponentName`：将原厂 `com.baidu.naviauto / com.baidu.naviauto.service.NaviautoAPIService`（`CmdConstants.SERVICE_CLS:93`，**注意是 `.service.` 而非 `.api.`！**）改为 `com.e02.baidubridge.lsposed / com.e02.baidubridge.lsposed.service.LegacyBaiduBridgeService`，随后调用 `this.e.bindService(intent, this.n, 1)`（`BIND_AUTO_CREATE`）。**同时在 `a.a()` 内开启断线自愈 `setIsAlive(true)`（`this.d = true`）**：因划掉模块 UI 会连带杀掉 `:bridge` 进程，原厂 `a.java:107-122` 的 `binderDied()` 仅在 `this.d == true` 时才会延迟 2s 发 `msg=260` 重连（`bh.v()` 本身不重连，且默认 `d=false`）；实查 `a.java:118-128` 与 `bh.v()` 无冲突、重连成功自动经 `bx.onServiceConnected` 调 `bh.t()` 恢复状态。切回高德或卸载模块时由用户/模式控制不启用该 Hook，无风暴风险。**严禁在 Android 9 后台调用 `startService()`**（会抛 `IllegalStateException`）。避免全局 Hook `ContextWrapper.bindService`。无需 Hook `g.s()`。 |
| **底座 2b：导回 5 条 `bdmapauto://` 绕路指令（必做！）** | `com.baidu.naviauto.sdk.core.impl.a.sendNotification(String cmd, String params)` | 原厂 `a.java`（`L460-L490`, `L504-L508`, `L627-L630`）对以下 **4 条命令**直接调用 `a.b("bdmapauto://...")` 后 `return "{}"`，**完全不走 AIDL**！必须拦截并在 `this.f != null` 时用 `a.a(cmd, reqId, params)` 封包直调对应 Stub 方法后返回 `"{}"`：<br>1. `cmd_enterMap` → `this.f.enterMap(packed)`<br>2. `cmd_naviRouteHc` → `this.f.naviRouteHc(packed)`<br>3. `cmd_routePlanByDest` → `this.f.routePlanByDest(packed)`<br>4. `cmd_stopNavi` → `this.f.stopNavigation(packed)` |
| | `com.baidu.naviauto.sdk.core.impl.a.b(String uri)` | 原厂 `sendRequest()`（`a.java:862-880`）对空关键词 `CMD_SEARCH_KEYWORD`（桌面卡片搜索框 `g.n()`）会调用 `b("bdmapauto://map/search_keyword")` 并跳过 AIDL！必须拦截 `uri.startsWith("bdmapauto://map/search_keyword")` → 封包空关键词调 `this.f.searchKeyword(packedEmptyJson)` 并阻断 `startActivity`。（注：`ar.java:29` 离线地图 `bdmapauto://map/open_offline_data` 按需放行或转 `open_map`。） |
| **底座 2c：薄遥测转发 + 停用老 `hudsdk`** | `ecarx.naviservice.map.baidu.b.a(String topic, String msg)` | 开头仅拦截 3 个无损主题并直发 `bz` 后返回，其余标准主题原封放行给原厂 `b.java`：<br>- `e02_bridge_tbt` → `bz(2000, MapGuideInfo)`<br>- `e02_bridge_speed` → `bz(2001, MapSpeedLimitInfo)`<br>- `e02_bridge_lane` → `bz(2009, MapLanesInfo)` |
| | `ecarx.naviservice.map.baidu.b.a()`、`b.b()`、`b.c()`（**三者必须同时空拦截**） | `b.a()`（`b.java:186-191`）会创建老 `hudsdk` 的 `HandlerThread("connect")` 并监听网络状态；`b.c()` 触发老 TCP 连接；`b.b()` 解绑时调用 `this.f4643b.d()`（若只拦 `b.a()` 不拦 `b.b()` 会 NPE）。三者一起空拦截可零线程、零 Socket、零 NPE 停用老 `hudsdk`。 |
| **底座 3（M3 预留）：双屏放行** | `ecarx.naviservice.widget.a.b` (`MapSurfaceManager`) | 放行 `mapVendor == 1`，注意 `(height, width)` 参数顺序，首帧后发事件 `3105`，将卡片 `Surface` 跨进程转交中间层 `ScreenCoordinator`。 |
| | `NaviDashboardManager` | 将 `f4362a` 设为 `"com.e02.baidubridge.lsposed"`，并将方向盘中间键 `1222`（`f(int)`）事件转发给中间层控制 `Presentation`。 |

> **关键收益**：彻底移除对 `g.f/e/g/i/j/k/l/b/m/n/q/r` 及 `ai/u/m/k.run()`、`bh.x()/y()` 的全部侵入式业务 Hook。

---

## 5. `BaiduHook`、`BridgeConfig`、`BridgeLogger` 与工程配置硬性约束

### 5.1 `BaiduHook`（`com.baidu.naviauto`）
- `LBSApiService`（`:263`）与 `MapAidlService`（`:99`）共用同一个 `LbsPackageValidator.checkSignature(uid)`。
- 现有 `BaiduHook.kt:19` 的 `allowedPackages` **已包含** `"com.e02.baidubridge.lsposed"`；优化 `checkSignature(int uid)` 为遍历 `PackageManager.getPackagesForUid(uid)`（比单一 `getNameForUid(uid)` 更稳健），并保留 `ecarx.naviservice` 兼容调试。
- 保留 `yx.c$d.onMapLoaded` 动态缩放 Hook。

### 5.2 多进程配置共享（禁踩 `MODE_PRIVATE` 坑）
- 现有 `BridgeConfig.loadFromUi()` 使用 `MODE_PRIVATE` `SharedPreferences`，在 `android:process=":bridge"` 进程中**不会与 `MainActivity` 实时同步**；`XSharedPreferences` 在非 Hook 进程（`:bridge`）中也无效。
- **硬性要求**：新增 `BridgeConfig.readInBridge(context)`，统一直接读取共享配置文件 `/data/local/tmp/e02_baidu_bridge.conf`（无 root 模拟器环境回退默认值或 Intent extra）；**严禁在 `:bridge` 调用 `loadFromUi()`**。

### 5.3 多进程日志加固（`BridgeLogger`）
- 缓存 `hasXposedBridge` 布尔标志（启动时探测一次），避免 `:bridge` 与 `MainActivity` 每次打日志都触发 `NoClassDefFoundError` 异常开销。
- 多进程（`ecarx.naviservice`、`com.baidu.naviauto`、`:bridge`、`MainActivity`）同时写 `/data/local/tmp/e02_baidu_bridge.log` 时，轮转/截断操作须加 `FileChannel.lock()`（或改为仅由 `:bridge`/按文件大小安全截断）防止竞争丢日志。

### 5.4 `LegacyBaiduBridgeService` 安全边界
- `AndroidManifest.xml` 中注册 `android:process=":bridge"`、`android:exported="true"`，并配置 intent-filter `action = "com.baidu.action.naviauto.aidl.apiservice"`。
- 在 Stub 入口校验 `Binder.getCallingUid()`：仅放行 `ecarx.naviservice`、自身 UID，以及 debug/联调构建下的 `uid=0/2000` 和 `com.e02.baidubridge.mockhost`（其余直接抛出 `SecurityException`）。

### 5.5 Gradle 构建配置补齐（`lsposed-module/build.gradle.kts`）
- **必须开启**：
  ```kotlin
  buildFeatures {
      buildConfig = true
      aidl = true // AGP 8+ 默认关闭，否则 .aidl 不会生成 Stub/Proxy！
  }
  ```
- **必须添加测试依赖**：
  ```kotlin
  testImplementation("junit:junit:4.13.2")
  testImplementation("org.json:json:20240303") // 若纯 JVM 单测使用 org.json.JSONObject
  ```

---

## 6. `INaviautoAPIService` AIDL 结构与全量协议映射

> **关键纠正**：`INaviautoAPIService`（`XSFNaviService/sources/com/baidu/naviauto/INaviautoAPIService.java:10-76`）是 **62 个独立具名 TRANSACTION 方法**，**没有统一的 `sendRequest`/`sendNotification` AIDL 方法**。`sendRequest`/`sendNotification` 是客户端 SDK `a.java` 的封装，由 `a.a(cmd, reqId, params)` 注入 `reqId`、`cmd`、`token` 后分发到对应具名方法：
> - **异步方法（返回 `void`）**：必须从入参 JSON 提取 `reqId` 与 `cmd`，完成后调用 `IOnMessageListener.onMsgArrive(cmd, reqId, resultJson)`；`a.java:244-275` 会按 `reqId` 匹配 `f2804a` 回调表并按泛型自动 Gson 反序列化。空列表返回 `"[]"`（切勿挂起不回，避免 `f2804a` 泄漏）。
> - **同步方法（直接返回 `boolean` / `int` / `String`）**：直接返回结果值。

### 6.1 连接与握手真实时序（以 `a.java:134-166` + `bx.java` + `at.java` 为准）
1. `bindService` 成功后，`a.java` 按序调用：`registerMessageListener(k)` → `authSDK("")`（**注意传入的是 `g.java:363` 的空串 `""`，不是包名！**，直接返回固定 token 如 `"e02-bridge-token"`，同时异步拉起 `ForeGroundBroadcastExposeService` + 绑定百度 `LBSApiService`）。
2. 500ms 后，`a.java` **本地自行派发** `"cmd_serviceStatusChanged"`（注意驼峰，非下划线！），**无需由 Service 推送**；并依次同步调用：
   - `isNaviRunning()` → `boolean`
   - `getTrafficStatus(json)` → `boolean`
   - `getMapZoomStatus(json)` → `int`
   - `getMapViewMode(json)` → `int`
   - `doCommutePush()` → safe no-op
3. 随后 `bx.onServiceConnected` 调 `proxy.t()` → `M()` → `at.java:16-19` 依次触发：
   - `getMapGuideStatus(json)`（同步 `int`）
   - `getGuideInfo(json)`（异步 `onMsgArrive` → `GuideInfoData`）
   - `getAllHistoryRoute(json)`（异步 `onMsgArrive` → 无数据时返 `"[]"`）
   - `getFavoriteList(json)`（异步 `onMsgArrive` → `List<FavItem>` 或 `"[]"`）

> **`:bridge` 断线自愈（`setIsAlive(true)`）**：2026-12-30 模拟器实测发现划掉模块 UI 会连带杀掉 `:bridge` 进程，触发 `a.java:107-122` 的 `binderDied()`（以及 `bw.binderDied()` → `bh.v()`）。由于原厂 `a.this.d` 默认 `false` 且 `bh.v()` 仅广播断开而不主动重连，底座 2a 在 `a.a()` 内显式调用 `setIsAlive(true)`（`this.d = true`），让 `a.java` 内置的 `msg=260`（2000ms）自动重调 `a.a()` → `bx.onServiceConnected` → `bh.t()` 无缝恢复连接。

> **引擎初始化延迟订阅与自愈（继承 2026-12-30 实测修复）**：`LBSApiService` 刚连上时百度引擎可能尚未初始化（返回 `err=10` `MAP_ENGINE_NOT_INIT`）。中间层连接后立即注册 `add_on_engine_init_status_listener`（不受引擎限制），通过 `is_engine_init` + 2s 间隔重试（上限 20 次）+ 业务命令触发自愈，确保 5 个核心监听器（turn/remain/lane/speed_limit/navi_status）100% 挂载成功。

### 6.2 搜索类（3 个，全部为异步回调！）
| 老 AIDL 方法 / 命令 | 同步/异步 | 百度 `22.2.1` Action | 关键转换规则（实查 `DataParserFactory` & `*Action.java`） |
| --- | --- | --- | --- |
| `searchKeyword(json)`（`keyword` 为空 / 来自 `bdmapauto://map/search_keyword`） | 异步（UI 跳页） | `open_search_page`（失败回退 `open_map`） | `PrimitiveDataParser(String)`，**传空串 `""` 而非 `null`** |
| `searchKeyword(json)`（非空） | 异步 `onMsgArrive` | `request_keyword_search` | 百度异步推 `SearchResult<AreaSearchPoi>` → 转 `List<PoiSearchResult>`，中文距离经 `E02NavMapper.parseBaiduDistanceToMeters()` 转为 `int` 米数 |
| `searchNearby(json)` | 异步 `onMsgArrive` | `request_near_by_search`（或带 `centerPoint` 的 `request_keyword_search`） | 百度为异步 `ListenerAbstractAction`，推 `SearchResult<NearbySearchPoi>` → 转 `List<PoiSearchResult>` |
| `searchAlongWay(json)` | 异步 `onMsgArrive` | `request_along_route_search` | 百度为异步 `ListenerAbstractAction`，推 **`SingleSearchResult<AlongRouteSearchResult>`** → **必须转为 `AlongSearchData`（绝非 `List<PoiSearchResult>`！），且 `SearchPoi.mGuidePoint` 的 `mLatitudeE6/mLongitudeE6` 实为 `deg * 100000`（`1e5`！）**（见 `aa.java:51-53`） |

### 6.3 算路与导航类（6 个）
| 老 AIDL 方法 / 命令 | 同步/异步 | 百度 `22.2.1` Action | 关键转换规则 |
| --- | --- | --- | --- |
| `routePlanByDest(json)` / `routePlanSMD(json)` | `void`/通知 | `route_plan` | 解析 `BaiduRequestRouteModel`（`d_name/d_lat/d_lng`、`m_*`、`m_2nd_*`、`m_3rd_*`，坐标为 `String`，**无 `uid`/`address` 字段**） |
| `naviRouteHc(json)` | `void`/通知 | `start_navi_to_homeorcompany` | `type=0` 回家 / `type=1` 去公司（同时覆盖卡片与语音 `u.run()`） |
| `setNaviAddViaPoint(json)` | 同步 `boolean` | `add_via_point` | 解析 `BaiduViaAddModel`（`name/lat/lng/coord_type`，**无 `uid`/`address`**） |
| `stopNavigation(json)` | `void`/通知 | `stop_navi` | 成功后同步推 `cmd_startStopNaviPush` (`{"isInNavi":false}`) |
| `selectRoute(json)` | `void`/通知 | `select_route` | **入参是 `SelectRouteParam` JSON 对象 `{"index": int, "autoNavi": boolean}`**，不是 primitive `int` |
| `setDefaultRouteCalcPreference(json)` | 同步 `boolean` | `update_route_plan_preference` | 映射偏好枚举（外层 `a.java:616` 会自行包 `ResultData` `String`） |

### 6.4 地图界面与控制类（6 个）
| 老 AIDL 方法 / 命令 | 同步/异步 | 百度 `22.2.1` Action | 关键转换规则 |
| --- | --- | --- | --- |
| `enterMap(json)` | `void`/通知 | `open_map` | 拉起百度前台 |
| `exitMap(json)` | `void`/通知 | `back_to_background` | 退回后台 |
| `setMapScale(json)` (`zoomIn`/`zoomOut`) | `void`/通知 | `zoom_map` | **必做枚举映射**：老 SDK 传 `{"type":1}` 放大 / `{"type":2}` 缩小；百度 `22.2.1` 有效值为 **`0`（放大）/ `1`（缩小）**（直传 `2` 必报 `err=2`！） |
| `setTraffic(json)` | `void`/通知 | `set_road_condition` | 开关实时路况 |
| `setMapMode(json)` | `void`/通知 | `set_map_show_mode` | 百度有效值为 **`0 / 1 / 2`**，显式映射老 SDK `p.java:29-39` 传入的 `1 / 2` |
| `setMapQuite(json)` | 同步 `boolean` | `set_ttsopen` | **原厂 `NaviautoAPIManager.setMapQuite()` 为无参 toggle**（发空 JSON）；中间层维护 `isMuted` 并调 `set_ttsopen(!isMuted)`。（注：`XSFNaviService` 原厂从未调 `setMapQuite`，桌面卡片静音入口需实车另行抓日志确认） |

### 6.5 收藏、定位与查询类（5 个）
| 老 AIDL 方法 / 命令 | 同步/异步 | 百度 `22.2.1` Action | 关键转换规则 |
| --- | --- | --- | --- |
| `getFavoriteList(json)` | 异步 `onMsgArrive` | `get_hcinfo`（`int` `0`=家 / `1`=公司） | 拼装 `List<FavItem>`（`mType`: `"home"` / `"office"`）；空返 `"[]"` |
| `addFavoriteInfo(json)` | 异步 `onMsgArrive` | `set_hcinfo` | **入参是 `HCInfoParams` JSON 对象 `{"hcType": int, "hcInfo": BaseSearchPoi}`** |
| `getMapGuideStatus(json)` | 同步 `int` | `is_in_navi` / `is_in_cruise` | 返回原厂状态码（`1`=导航、`3`=巡航等） |
| `getGuideInfo(json)` | 异步 `onMsgArrive` | 缓存的最新 `TurnInfo` + `RemainInfo` | 构造 `GuideInfoData`（**`turnId`/`routeRemainDistance`/`routeRemainTime` 为 String，`segRemainDistance`/`segRemainTime` 为 int**） |
| `getLastLocation(json)` / `reverseGeoCode(json)` | 异步 `onMsgArrive` | `get_current_location` / `request_reverse_geo_search` | **`CMD_GETLASTLOCATIONINFO` 必须返回 `AntiGeoInfo`（非 `LocationInfo`！见 `ap.java:9`、`j.java:11`）**；`request_reverse_geo_search` 入参为 `AntiGeoParam`，异步推 `SingleSearchResult<ReverseGeocodingResult>` |

### 6.6 无损遥测推送主题（`IOnMessageListener.onPushMsg` → `bz` 精确类名）
| 主题 (`topic`) | 目标 E02 事件与精确全限定类名（实查 `e.java` & `c.java`） | 必填字段 / Setter |
| --- | --- | --- |
| `e02_bridge_tbt` | `bz(2000, ecarx.naviservice.map.entity.MapGuideInfo(1))` | `setGuideType(0)`、`setCustomTBTEnabled(false)`、`setTurnId(int)`、`setNextTurnDistance(int)`、`setRemainDistance(int)`、`setRemainTime(int)`、`setCurRoadName(String)`、`setNextRoadName(String)` |
| `e02_bridge_speed` | `bz(2001, com.ecarx.lbsnavilib.widget.entity.MapSpeedLimitInfo(1))` | `setSpeedLimit(int)`（**类名不是 `MapSpeedLimit`，无 `currentSpeed`/`overSpeed` 字段**） |
| `e02_bridge_lane` | `bz(2009, com.ecarx.lbsnavilib.widget.entity.MapLanesInfo(1))` | `setDrive_way_enabled(boolean)`、`setDrive_way_size(int)`、`setDrive_way_info(List<MapLanesInfo.DriveWayInfoBean>)`（每项填 **1-based** `setDrive_way_number(1..N)` 与 `setDrive_way_lane_Back_icon(String)`；**类名是复数 `MapLanesInfo`**） |

### 6.7 其余未用到的 AIDL 接口
统一打印 `[UNHANDLED] <methodName> args=...` 到 `BridgeLogger` 并返回安全默认值；若属异步 `void` 查询方法（如 `getAllHistoryRoute`），**必须回调 `onMsgArrive(cmd, reqId, "[]")` 或 `onError`**，防止 `a.java` 的 `f2804a` 回调表永久泄漏。

---

## 7. 实施步骤与验证标准

1. **Step 1：工程配置 + AIDL 骨架 + `LegacyProtocolTranslator` + JVM 单元测试**
   - 在 `lsposed-module/build.gradle.kts` 开启 `aidl = true` 并添加 `junit:4.13.2`（及按需 `org.json:json`）。
   - 从 `XSFNaviService` 还原 `INaviautoAPIService.aidl`（62 个 TRANSACTION 序号与方法签名字节级一致）与 `IOnMessageListener.aidl`。
   - 新增 `BridgeConfig.readInBridge()` 与 `BridgeLogger` 多进程加固（`hasXposedBridge` 缓存 + `FileChannel.lock()`）。
   - 编写纯 JVM 可测的 `LegacyProtocolTranslator`（覆盖第 6 节全部接口、枚举转换、`1e5` 沿途搜坐标、3 个无损遥测主题），补齐 `LegacyProtocolTranslatorTest` 并通过 `:core:testDebugUnitTest` + `:lsposed-module:testDebugUnitTest`。
2. **Step 2：实现 `LegacyBaiduBridgeService` + 雷电模拟器联调**
   - 在 `AndroidManifest.xml` 注册 `android:process=":bridge"`、`android:exported="true"` 的 `LegacyBaiduBridgeService`（带 `Binder.getCallingUid()` 白名单校验）。
   - **模拟器联调前提（必看）**：雷电模拟器（`emulator-5554`）直连官方未改版百度 `22.2.1` 会触发 `LbsPackageValidator` 签名校验！须提前在模拟器安装 LSPosed 启用 `BaiduHook`，**或**临时使用 platform 签名打包测试联调 APK，避免卡死在 `sign invalid for calling uid`。
   - 逐项实测握手（`authSDK("")` + 5 同步 + 3 异步）、`err=10` 引擎延迟订阅自愈、关键词/周边/沿途搜、算路、加途经点、查/去家公司、`open_search_page`、缩放 `0/1`、静音 toggle、取消导航及 3 主题推送。
3. **Step 3：`XsfNaviHook` 瘦身切换**
   - 移除 `BaiduBridgeController.kt` 与重型 `BaiduMapProxy` Hook；`XsfNaviHook.kt` 精简为底座 1 + 底座 2a（`a.a()` 重定向 + `setIsAlive(true)` 断线自愈）+ 底座 2b（4 条 `sendNotification` + `a.b("bdmapauto://map/search_keyword")` 导回）+ 底座 2c（`b.a(topic, msg)` 3 主题转发 + `b.a()/b.b()/b.c()` 空拦截）。
   - 核验 `BaiduHook.kt` `checkSignature(int)` 遍历 `getPackagesForUid(uid)`。
   - 运行 `:core:testDebugUnitTest`、`:lsposed-module:testDebugUnitTest` 与 `:lsposed-module:assembleDebug`，产出带新短 Hash 的 APK。
4. **Step 4：实车全量验收（与 M3 衔接）**
   - 验证语音「导航到 XX / 加途经点 / 回家 / 去公司 / 取消导航 / 周边搜 / 沿途搜」、卡片「回家 / 去公司 / 搜索框 / 静音（同步核实真实调用入口）」、仪表与卡片 TBT/ETA/车道线/限速/HEV 绿叶，并检查 `[UNHANDLED]` 日志确认无遗漏高频命令。
   - 验收通过后进入 M3，在 `:bridge` 进程内扩展 `ScreenCoordinator` 接通卡片底图与仪表 `1280×480` `Presentation`。

---

## 8. 附录：字节码核验的老版 JSON Schema 速查

| Bean 类名 | 精确字段名与类型 |
| --- | --- |
| `PoiSearchResult`（关键词/周边搜回传数组项） | `name: String`, `addr: String`, `uid: String`, `lat: double`, `lng: double`, `distance: int`（整型米）, `typeId: String`, `typeName: String` |
| `AlongSearchData`（沿途搜回传对象） | `searchOne: String`, `size: int`, `mSearchPoi: List<SearchPoi>` |
| `SearchPoi`（`AlongSearchData` 元素） | `mName: String`, `mAddress: String`, `mOriginUID: String`, `mUid: String`, `mPoiTag: String`, `unCurPosDistance: int`, `mGuidePoint: { mLongitudeE6: int, mLatitudeE6: int }`（**注意：`aa.java:51-53` 除以 `100000.0`，须填 `deg * 100000`！**） |
| `FavItem`（收藏夹数组项） | `mKey: String`, `mName: String`, `mAddr: String`, `mAreaName: String`, `mOriginUID: String`, `mDistance: int`, `mType: String` (`"home"` / `"office"`), `mGuidePoint: { mLongitudeE6, mLatitudeE6 }` |
| `AntiGeoInfo`（`CMD_GETLASTLOCATIONINFO` / `CMD_ANTI_GEO` 回传对象） | `address: String`, `adname: String`, `city: String`, `cityCode: int`, `country: String`, `countryCode: int`, `formatedAddress: String`, `latitude: double`, `longitude: double`, `nearBy: String`, `province: String` |
| `GuideInfoData`（`CMD_GETGUIDEINFO` 回传对象） | `turnId: String`（老字符串如 `"turn_left"`）, `guideType: int`, `roadType: String`, `curRoadName: String`, `nextRoadName: String`, `routeRemainDistance: String`, `routeRemainTime: String`, `segRemainDistance: int`, `segRemainTime: int` |
| `BaiduRequestRouteModel`（算路请求入参） | `coord_type: String`, `s_name/s_lat/s_lng: String`, `d_name/d_lat/d_lng: String`, `m_name/m_lat/m_lng: String`, `m_2nd_name/m_2nd_lat/m_2nd_lng: String`, `m_3rd_name/m_3rd_lat/m_3rd_lng: String`, `prefer: int`, `isAutoNavi: boolean`（**无 `uid`/`address`**） |
| `BaiduViaAddModel`（加途经点请求入参） | `name: String`, `lat: String`, `lng: String`, `coord_type: String`（**无 `uid`/`address`**） |
| `e02_bridge_tbt`（自定义推送） | `{ "turnId": int, "nextTurnDistance": int, "remainDistance": int, "remainTime": int, "curRoadName": String, "nextRoadName": String }` |
| `e02_bridge_speed`（自定义推送） | `{ "speedLimit": int }` |
| `e02_bridge_lane`（自定义推送） | `{ "enabled": boolean, "lanes": [ { "number": 1, "backIcon": "1" } ] }`（`number` 为 1-based，`backIcon` 为整数字符串） |
