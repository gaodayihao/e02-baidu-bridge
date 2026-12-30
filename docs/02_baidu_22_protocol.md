# 02. 百度地图车机版 22.2.1 协议规范

> 提炼自 `E:\learn\automap\BaiduMapForAuto_AndroidPhone_x320001.apk`（反编译源码归档于 `E:\learn\automap\extracted\baidu_auto_dex1\`），并经零信任敌对审核逐行核验。

---

## 1. APK 基础画像

| 属性 | 值 |
| --- | --- |
| 包名 | `com.baidu.naviauto` |
| 版本 | `22.2.1`（`versionCode: 1655`） |
| 渠道 / 构建标识 | `assets/channel = x320001`；`sdk-engine-v7a-autocar_2239_20261130165805`（2026-11-30） |
| SDK 兼容 | `minSdkVersion: 23` / `targetSdkVersion: 33`（兼容 E02 Android 9 / API 28） |
| ABI | 仅 `armeabi-v7a`（32 位；E02 真机支持，桌面模拟器/平板需留意 ABI 兼容） |
| 签名 SHA256 | `6C:83:10:3C:7A:7D:0E:B1:65:CB:77:09:8B:10:A0:74:7B:A5:32:0C:68:30:AC:23:BB:48:C5:A7:CE:D6:7E:B5` |
| 旧协议兼容 | **已完全移除**旧版 `NaviautoAPIService`（`com.baidu.action.naviauto.aidl.apiservice`）与 `hudsdk` Socket 服务端。 |
| 副屏 `Presentation` | **全包 5 个 DEX 中无 `android/app/Presentation` 与 `DisplayListener.onDisplayAdded` 实现**；`AndroidManifest.xml` 中 `PresentationService` 为无实现类的 AAR 残留。 |

---

## 2. 导出服务与鉴权规则

| 服务类 | Intent Action | 用途 |
| --- | --- | --- |
| `com.baidu.naviauto.imaplbs.LBSApiService` | `com.baidu.naviauto.imaplbs.lbsservice` | OpenAPI 控制与 TBT/状态监听（`IMapAutoAPIService`） |
| `com.baidu.naviauto.imaplbs.aidl.MapAidlService` | `com.baidu.naviauto.imaplbs.aidlservice` | 跨进程离屏 `Surface` 渲染（`IMapAidlService`） |
| `com.baidu.naviauto.ForeGroundBroadcastExposeService` | 显式绑定/启动 | 前台路况探测与保活辅助服务 |

### 签名校验：`LbsPackageValidator`

两个核心 Service 的 `onTransact()` 均调用 `LbsPackageValidator.getInstance(context).checkSignature(Binder.getCallingUid())`：
- **`callingUid == 1000`（system）直接返回 `true`。**
- 其余 UID 需匹配系统签名（`android` 包签名）或内置白名单 SHA256：
  - `f6c40b93898cc80aac222f65cef34ed67e84078f2132b4f1eb9cb9f1ba8d14c5`
  - `6394de072238a7bb99b5e2d0b544d2743f5450273c442d0bcd411aff57596142`
- **白名单限制极小**：`LBSApiService` 中的 `FunctionClassification.PERMISSION_FUNCTION` 仅拦截 5 个非核心接口（`add/remove_limit_city_data_listener`、`request_limit_city_data`、`get_remain_route_link_info_list`、`get_route_link_info_list`），算路、搜索、TBT、车道线、离屏渲染均不受限。

---

## 3. `LBSApiService` 协议（`IMapAutoAPIService`）

### 3.1 AIDL 接口签名

Descriptor: `com.baidu.naviauto.imaplbs.IMapAutoAPIService`

```aidl
interface IMapAutoAPIService {
    String send(String payload);                                    // tx = 1
    void setSDKEventListener(IEventListener listener, String pid);  // tx = 2  ← 必须与 APIRequest.pid 完全一致！
    void removeSDKEventListener(String pid);                        // tx = 3
    SharedMemory sendForSharedMemory(String payload);               // tx = 4
    void closeSharedMemory(String key);                             // tx = 5
}
```

回调接口 Descriptor: `com.baidu.naviauto.imaplbs.IEventListener`

```aidl
interface IEventListener {
    oneway void onEvent(String encryptedResponseJson);              // tx = 1
}
```

> [!IMPORTANT]
> **致命避坑 1：`setSDKEventListener` 第二参数是 cookie，必须与 `APIRequest.pid` 完全一致！**
> `LBSApiService.java` 将第二参数存为 `RemoteCallbackList` 的 `cookie`；注册监听器时，服务端以 `APIRequest.pid` 为 key 写入 `requestMap`；广播事件时精确比对 `aPIResponse.getRequestMap().get(cookie)`。**若传入的 `cookie` 与 `APIRequest.pid` 不一致（例如一个传包名、一个传进程号），所有异步回调都会静默丢失且无任何报错！** 推荐统一使用 `String.valueOf(Process.myPid())`（或固定唯一标识字符串）。

> [!IMPORTANT]
> **致命避坑 2：注销监听器 `remove_*` 必须复用 `add_*` 时的 `requestId`！**
> 服务端 `ListenerUtil.makeKey(aPIRequest)` 使用 `"_" + suffix + requestId` 作为键移除监听。若 `remove_*` 生成了新的 `requestId`，原监听器永远不会被移除，会导致泄漏与重复回调。

> Bind 时建议在 `Intent` 中附带 `intent.putExtra("package", callerPackageName)`（仅用于 `LBSApiService.onBind()` 日志 tag）。

### 3.2 AES-128-GCM 握手与跨平台加解密

源码依据：`JSONDataProtocol.java`、`LBSAESUtils.java`

1. 绑定成功后，**首先明文调用**：
   ```java
   String workKeyBase64 = service.send("on_sync_connect_state");
   ```
   服务端直接生成并返回 Base64 编码的 128-bit AES 工作密钥。
2. 之后所有 `send(...)` 请求、返回值与 `IEventListener.onEvent(...)` 推送均为 **AES-128-GCM 密文（Base64 编码）**：
   - 算法：`AES/GCM/NoPadding`
   - 密钥：`Base64.decode(workKeyBase64)`（**服务端使用 `Base64.encode(bArr, 0)`，每 76 字符插入 `\n`，客户端解码必须允许换行**，如 Android `Base64.DEFAULT` 或 JVM `java.util.Base64.getMimeDecoder()`）
   - **固定 IV**：`"7777889654578967".getBytes(StandardCharsets.UTF_8)`（16 字节）
   - 字符集：`UTF-8`
3. **跨平台单测坑（必改）**：
   - 服务端使用 `new IvParameterSpec(iv)`（Android 9 Conscrypt 默认 128-bit Tag 可运行，但 **PC JDK SunJCE 会直接抛 `InvalidAlgorithmParameterException`**）。
   - **客户端统一使用 `new GCMParameterSpec(128, iv)`**，与服务端密文/Tag 100% 互通且同时兼容 Android API 28 与 PC JVM 单元测试。
   - `core/` 纯 JVM 层不要直接依赖 `android.util.Base64`。

### 3.3 明文封包结构（Gson 序列化）

**`APIRequest`**：
```json
{
  "requestId": 123456,
  "function": "route_plan",
  "flag": 0,
  "pid": "12345",
  "data": "<function-specific JSON string or primitive string>",
  "sharedMemoryDataVersion": 0,
  "sharedMemoryKey": null,
  "requestMap": {}
}
```
> `flag` 取值：`0 = TEMPORARY`、`1 = ADD`（注册监听）、`2 = REMOVE`（移除监听）。

**`APIResponse`**：
```json
{
  "requestId": 123456,
  "function": "route_plan",
  "errorCode": 0,
  "errorMessage": "success",
  "result": "<function-specific JSON string>",
  "requestMap": { "9613": [1001] }
}
```
> **实测避坑**：`requestMap` 的值实际为 **整型数组**（`Map<String, List<Int>>`），客户端须使用 `Map<String, Any?>` 反序列化，否则 Gson 会抛 `Expected a string but was BEGIN_ARRAY`。

### 3.4 M1/M2 必用核心 Action 的精确 JSON Schema

1. **`route_plan`**（`RoutePlanParams`）
   ```json
   {
     "start": { "...BaseSearchPoi..." },
     "end": { "...BaseSearchPoi..." },
     "vias": [ { "...BaseSearchPoi..." } ],
     "preference": 0,
     "useDefaultPreference": true
   }
   ```
   - `BaseSearchPoi`：`{ "uid": "", "districtId": 0, "districtName": "", "name": "", "address": "", "poiTag": "", "phoneNumber": "", "coordType": "", "location": GeoPoint, "poiData": [] }`
   - `GeoPoint`（**注意下划线字段名**）：`{ "lat": 0.0, "lng": 0.0, "lat_wgs": 0.0, "lng_wgs": 0.0, "is_wgs": false }`

2. **`request_keyword_search`**（`SearchParams`）
   - 请求 `data`：`{ "keyword": "", "subKeyword": "", "curPageNum": 0, "pageCount": 10, "radius": 0, "brandId": 0, "netMode": 0, "centerPoint": GeoPoint, "districtId": 0 }`
   - **同步 `send()` 仅返回 `taskId`（`Integer`）**；真正结果通过 `IEventListener.onEvent` **异步推送** `SearchResult<AreaSearchPoi>`（`{ "taskId": 1, "datas": [...] }`）。
   - **实测避坑**：`AreaSearchPoi.distance` 为 **字符串**（如 `"29.1公里"`），而非整型米数；已实测冷启动无界面下可正常返回完整 POI 列表。

3. **`add_on_turn_info_change_listener`**（`TurnInfo`）
   - 异步推送 `result` 为 **`List<TurnInfo>`（JSON 数组，非单个对象！）**
   - 单项 `TurnInfo` 字段：
     ```json
     {
       "turnKind": 1,
       "roadName": "",
       "nextRoadName": "",
       "directionName": "",
       "distanceToNextTurn": 0,
       "distanceToPreTurn": 0,
       "remainDistance": 0,
       "addDistance": 0,
       "roadLevel": 0,
       "isStraight": false,
       "position": GeoPoint
     }
     ```
     > 注意：`turnKind` 是 **整型枚举**，不是旧版 `hudsdk` 的字符串。

4. **`add_on_remain_info_change_listener`**（`RemainInfo`）
   ```json
   {
     "remainDistance": 0,
     "remainTime": 0,
     "auxRemainDist": [],
     "auxRemainTime": [],
     "auxLabelInfo": [],
     "remainTrafficLight": [],
     "auxTollInfo": []
   }
   ```

5. **`add_on_lane_info_change_listener`**（`LaneInfoParam`）
   ```json
   {
     "status": 1,
     "laneInfo": {
       "remainDistance": 0,
       "position": GeoPoint,
       "itemList": [
         {
           "laneTypeInfo": { "laneType": 0, "...": "..." },
           "laneVariationType": 0,
           "directionList": [ { "...LaneDirection..." } ]
         }
       ]
     }
   }
   ```
   > 注意：不再是旧版 `hudsdk` 的 9 位掩码字符串（如 `"010000000"`），而是结构化对象数组。
   > **实测 `status` 枚举**：`0 = SHOW`、`1 = UPDATE`、`2 = HIDE`（已在模拟器实时验证 `3/4/5/7` 车道推送；切勿把 `status == 0` 误判为隐藏）。
   > **字节码核验的 `Constants.java` 车道枚举（2026-12-30）**：
   > - `LaneValidType`（`LaneDirection.validType`）：`0 = LANE_VALID_NORMAL`（普通/暗色）、`1 = LANE_VALID_POSSIBLE`（可行/亮起）、`2 = LANE_VALID_IMPOSSIBLE`（不可通行/暗色，**不是**“非常推荐”）；`LaneDirection` 另有独立布尔字段 `isRecommend`。
   > - `LaneDirectionType`（`LaneDirection.direction`）：`0 = NONE`、`1 = FRONT`（直行）、`2 = LEFT`（左转）、`3 = RIGHT`（右转）、`4 = BACK`（左掉头）、`5 = LEFT_SLOPING`（左前方斜行）、`6 = RIGHT_SLOPING`（右前方斜行）、`7 = RIGHT_BACK`（右掉头）。
   > - `LaneType`（`LaneTypeInfo.laneType`）：`0 = NONE`、`1 = NORMAL`、`2 = BUS`、`3 = BUS_TEXT`、`4 = AVAILABLE`（可变车道）、`5 = HOV`、`6 = TIDAL_TEXT`、`7 = TIDAL_FRONT`、`8 = TIDAL_AVAILABLE`。

6. **基础类型控制接口（`PrimitiveDataParser`）**
   - 如 `set_ttsopen`、`start_navi`、`zoom_map` 等，其 `APIRequest.data` 是 **纯字符串**（如 `"true"`、`"false"`、`"1"`），而非 JSON 对象。

### 3.5 常用 `InnerDefs.Function` 速查（共 205 个 Action）

| 分类 | `function` 字符串 | 说明 |
| --- | --- | --- |
| **状态与初始化** | `is_engine_init`、`add_on_engine_init_status_listener`、`add_on_mapinit_complete_listener`、`is_in_navi`、`is_in_cruise`、`is_map_front`、`get_navi_type` | 仅 `noEngineFunction` 可在引擎未就绪时调用 |
| **页面与控制** | `open_map`、`exit_map`、`back_to_background`、`show_current_location`、`zoom_map`、`move_map`、`set_day_night_mode`、`set_road_condition`、`set_full_route_view`、`set_map_show_mode` | `mapInitFunction` 在主界面未就绪时会自动拉起地图并缓存请求 |
| **算路与导航** | `route_plan`、`select_route`、`start_navi`、`stop_navi`、`stop_navi_without_open_map`、`continue_navi`、`refresh_route`、`add_via_point`、`start_navi_to_homeorcompany`、`update_route_plan_preference`、`start_cruise`、`stop_cruise` | 语音核心指令集 |
| **搜索与收藏** | `request_keyword_search`、`request_near_by_search`、`request_along_route_search`、`request_reverse_geo_search`、`request_sug_search`、`add_favorite_poi`、`cancel_favorite_poi`、`get_hcinfo`、`set_hcinfo` | 语音搜索与回家/去公司 |
| **TTS 与静音** | `set_ttsopen`、`set_ttsvolume`、`get_ttsvolume`、`set_navi_ttsmode`、`get_navi_ttsmode`、`add_on_guide_speech_listener`、`add_on_tts_speech_status_change_listener` | 播报控制 |
| **TBT / 仪表核心监听** | `add_on_turn_info_change_listener`、`add_on_remain_info_change_listener`、`add_on_lane_info_change_listener`、`add_on_speed_change_listener`、`add_on_speed_limit_change_listener`、`add_on_camera_info_change_listener`、`add_on_forward_camera_info_change_listener`、`add_on_interval_speed_limit_change_listener`、`add_on_road_condition_change_listener`、`add_on_highway_subscribe_info_change_listener`、`add_on_navi_status_change_listener`、`add_on_yaw_status_change_listener`、`add_on_enlarge_info_change_listener`、`add_on_hud_enlarge_info_change_listener` | 同步查询可用 `get_tbtinfo`、`get_remain_info`、`get_speed_limit`、`get_navi_destination` |

---

## 4. `MapAidlService` 离屏 Surface 协议（`IMapAidlService`）

Descriptor: `com.baidu.naviauto.imaplbs.IMapAidlService`

> [!WARNING]
> **`drawMutiScreenMap` / `drawMutiScreenMapOnEnter` 在 22.2.1 (`x320001`) 中是无渲染器的空壳，调用后只会黑屏！**
> `LBSApiController.drawMutiScreenMap(...)`（L5006–L5041）忽略了第 5 参数 `int i10`，仅创建空 `VirtualDisplay`，全包 5 个 DEX 中没有任何代码往 `multiScreenMapView` 挂载地图视图。
> **双屏离屏渲染应使用真正实现的离屏通道：首选 `drawCoDriveMap`（tx=10），可选 `drawHUDMap`（tx=5），路口放大图可用 `drawHUDEnlarge`（tx=8）！**

### 4.0 三大可用离屏渲染通道底层实测对比（核验自 `classes4.dex`）

| 接口 | 底层实现类 | 绘制内容 | 分辨率 / 帧率 / 上下文 | 推荐用途 |
| --- | --- | --- | --- | --- |
| **`drawCoDriveMap`（tx=10）★ 主力首选** | `yx/c.java`（`BMAOffscreenMapView`） | **与百度主地图完全一致的完整矢量地图**！初始化时 `setMapViewSyncStatus(63)` 全量同步主屏状态（道路/路线/车标/拥堵/3D 建筑/红绿灯/气泡/POI），并开放 `CoDriveMapDef.Element` 40+ 图层独立开关 | 无硬限制，透传任意 `width × height` + `customDpi`；按场景可配帧率（`fpsHome=10`、`fpsNavi=20` 等）；启用 `setUseSharedEGLContext(true)` 共享 EGL 上下文；支持 `ConcurrentHashMap<surfaceTag, ...>` 多实例并发 | **仪表盘 `1280×480` 与桌面卡片 `1120×642` 双屏主力**（使用两个不同 `surfaceTag`） |
| **`drawHUDMap`（tx=5）** | `jy/d.java`（`BMAOffscreenMapView`） | 同样是完整矢量地图，但内部强制 `setCustomSkinName("HUD")` + `setMapNight(true)`（固定深色极简风格），并支持通过 `enlargeDrawRect` 叠加路口图 | 无硬限制，透传 `width × height`；引擎默认帧率；按 `surfaceTag` 多实例管理 | 仪表盘夜间/极简深色风格备选 |
| **`drawHUDEnlarge`（tx=8）** | `hy/b.java` | **独立路口放大图离屏渲染器**：收到导航 `JunctionImageData` 后直接绘制百度官方路口放大图 | 透传 `width × height` + `backgroundColorInt`（`int`） | 仪表 `Presentation` 叠加层独立小 `SurfaceView` |

```aidl
interface IMapAidlService {
    void drawMutiScreenMap(String surfaceTag, in Surface surface, int width, int height, int unused);                         // tx = 1  [空壳勿用]
    void destroyMutiScreenMap(String surfaceTag);                                                                             // tx = 2  [空壳勿用]
    void dispatchTouchEvent(String surfaceTag, in MotionEvent event);                                                         // tx = 3
    void drawMutiScreenMapOnEnter(String surfaceTag, in Surface surface, int width, int height, int unused, in MutiOtherParam param); // tx = 4 [空壳勿用]
    void drawHUDMap(String surfaceTag, in Surface surface, in HudMapConfig config);                                           // tx = 5  [可选: 固定深色 HUD]
    void notifyHUDMapSurfaceChange(String surfaceTag, int width, int height);                                                 // tx = 6
    void destroyHUDMap(String surfaceTag);                                                                                    // tx = 7
    void drawHUDEnlarge(String surfaceTag, in Surface surface, int w, int h, int backgroundColorInt);                         // tx = 8  [★ 路口放大图]
    void destoryHUDEnlarge(String surfaceTag);                                                                                // tx = 9
    void drawCoDriveMap(String surfaceTag, in Surface surface, in CoDriveMapConfig config);                                   // tx = 10 [★ 双屏主力首选]
    void notifyCoDriveMapSurfaceChange(String surfaceTag, int width, int height);                                             // tx = 11
    void destroyCoDriveMap(String surfaceTag);                                                                                // tx = 12
    void dispatchCoDriveTouchEvent(String surfaceTag, in MotionEvent event);                                                  // tx = 13
    void pauseCoDriveMap(String surfaceTag);                                                                                  // tx = 14
    void resumeCoDriveMap(String surfaceTag);                                                                                 // tx = 15
}
```

> 备注：原始拼写为 `Muti`（少 `l`）、`destoryHUDEnlarge`（`ory`）；此外 `MapAidlService.Stub.onTransact` 会先尝试分发给 `ICoDriveMapAidlApi`（Descriptor 不同，互不冲突）。

### 4.1 `HudMapConfig` Parcelable 精确写入顺序（已逐行核对 `writeToParcel`）

Package: `com.baidu.naviauto.imaplbs.bean.HudMapConfig`

| 序号 | 字段名 | 类型 | Parcel 读写方法 |
| --- | --- | --- | --- |
| 1 | `visibleElements` | `int[]` | `writeIntArray` / `createIntArray` |
| 2 | `invisibleElements` | `int[]` | `writeIntArray` / `createIntArray` |
| 3 | `width` | `int` | `writeInt` / `readInt` |
| 4 | `height` | `int` | `writeInt` / `readInt` |
| 5 | **`offsetY`** | `double` | `writeDouble` / `readDouble`（**注意：Y 在 X 前面！**） |
| 6 | **`offsetX`** | `double` | `writeDouble` / `readDouble` |
| 7 | `mapLevel` | `float` | `writeFloat` / `readFloat`（范围 `4.0f ~ 22.0f`，默认 `16.0f`） |
| 8 | `enlargeDrawRect` | `Rect` | `writeParcelable` / `readParcelable` |

### 4.2 `CoDriveMapConfig` Parcelable 精确写入顺序（已逐行核对 `writeToParcel`）

Package: `com.baidu.naviauto.imaplbs.bean.CoDriveMapConfig`

| 序号 | 字段名 | 类型 | 默认值 | 说明 |
| --- | --- | --- | --- | --- |
| 1 | `width` | `int` | `0` | 宽度（须 `> 0`） |
| 2 | `height` | `int` | `0` | 高度（须 `> 0`） |
| 3 | `dayNightMode` | `int` | `-1` | `-1` 自动 / `1` 白天 / `2` 夜间 |
| 4 | `customDpi` | `int` | `0` | 自定义 DPI |
| 5 | `maxLevel` | `float` | `22.0f` | 最大缩放等级 |
| 6 | `minLevel` | `float` | `4.0f` | 最小缩放等级 |
| 7 | `enable3DModel` | `int` | `-1` | 3D 模型开关 |
| 8 | `fpsRoute` | `int` | `20` | 算路态帧率 |
| 9 | `fpsHd` | `int` | `16` | HD 态帧率 |
| 10 | `fpsHome` | `int` | `10` | 首页态帧率 |
| 11 | `fpsNavi` | `int` | `20` | 导航态帧率 |
| 12 | `fpsNaviLevel200` | `int` | `20` | 200 比例尺导航帧率 |
| 13 | `fpsInteractive` | `int` | `20` | 交互态帧率 |

### 4.3 `ICoDriveMapAidlApi`（同 Binder 复用）与实测渲染参数

- `MapAidlService` 的同一个 `IBinder` 直接按 Descriptor 分发 `com.baidu.naviauto.imaplbs.ICoDriveMapAidlApi`（tx 1..23），无需再次 `bindService`。
- **实测验证的视角与偏移坐标系**：
  - `ViewMode`：`NORTHUP = 0`、`BIRDVIEW = 1`（**3D 车头朝上，默认首选**）、`HEADUP = 2`（2D 车头朝上）、`NORTHUP3D = 3`。
  - `coDriveSetMapOffset(surfaceTag, x, y, smooth)`：**`x > 0` 车标向右移、`y < 0` 车标向下移**。实测推荐默认：
    - 仪表 `cluster`（中间偏下）：`offsetX = 0.0`、`offsetY = -h * 0.22`
    - 桌面卡片 `widget`（右下角）：`offsetX = +w * 0.22`、`offsetY = -h * 0.18`
- **冷启动时序坑**：`yx/c.java` 的 `setMapLevel` 和 `o(viewMode)` 在 `onMapLoaded` 完成前会**静默吞掉指令并直接返回 `true`**，必须等地图加载完成后套用（或延迟补发）。
- **动态缩放差异**：`drawHUDMap`（`jy/d.java:463`）底层原生调用了 `bMAMapViewController.setMapAutoLevelStatus(true)`；而 `drawCoDriveMap`（`yx/c.java`）未调用。M2/M3 可通过 LSPosed 在 `yx/c.java` 的 `onMapLoaded()` 补调 `setMapAutoLevelStatus(true)`，实现**双 `drawCoDriveMap` 原生车速/路况/路口动态缩放**（并支持模块配置切换「自动动态缩放 / 跟随主屏缩放 / 独立固定」）。
- **底部水印（“百度地图 V21”）**：`CoDriveMapDef.Element` 40+ 图层开关中无隐藏水印 API。水印为引擎固定像素绘制，在真车 `1280×480` / `1120×642` 下占比显著小于模拟器预览框；M3 可按需在容器底部裁切约 `50px` 或尝试 LSPosed 隐藏。
- **`drawHUDEnlarge` 两大实测避坑（2026-12-30）**：
  1. **硬门控**：`gy/a.java`（`BNHudEnlargeImpl`）在创建 `BMAOffscreenJuncExpandView` 前两处硬校验 `jy.a.isHudOffscreenUsed()`（仅存在活跃 `drawHUDMap` 时返回 `true`）。若主力方案为双 `drawCoDriveMap`，必须通过 `BaiduHook` 拦截 `jy.a.isHudOffscreenUsed()` 返回 `true`。
  2. **隐藏后黑框**：`hy/e.java` 在 `clearColor == 0`（`Color.TRANSPARENT`）时使用 `PorterDuff.Mode.CLEAR` 清屏；叠加层 `SurfaceView` 必须同时设置 `setZOrderMediaOverlay(true)` 与 **`holder.setFormat(PixelFormat.TRANSLUCENT)`**，否则路口结束清屏后会留下不透明黑框。

---

## 5. 音频通道（12 声道）

源码依据：`com.baidu.baidunavis.tts.BAAudioDelegate`
- 默认通过 `AudioAttributes.Builder().setUsage(usage).setContentType(contentType).build()` 播放，参数读取自应用设置项（资源中自带 `ba_setting_audio_channel_option` / `tv_current_audio_channel` 设置 UI）。
- 异常回退默认即为 **`USAGE_ASSISTANCE_NAVIGATION_GUIDANCE (12)` + `CONTENT_TYPE_SPEECH (1)`**。
- 仅在硬编码识别为 `BYD`（legacy stream 15）或 `qti EX11`（legacy stream 3）时走特殊分支，E02 不会命中。

---

## 6. 冷启动与后台无界面初始化机制（Cold Boot）

> 无需像高德民间版那样硬改 APK 静态配置或移植 `.so`，**百度 `22.2.1` 本身已具备后台拉起、引擎初始化与无界面离屏渲染的完整组件**：

1. **开机自启与后台保活（`BABootReceiver` + `ForeGroundBroadcastExposeService`）**
   - `com.baidu.autocar.autostart.logic.listener.BABootReceiver` 已监听 `BOOT_COMPLETED` / `QUICKBOOT_POWERON`，在开启“开机后台巡航”（`BootBgCruise`）开关时会启动 `ForeGroundBroadcastExposeService`。
   - 即使不依赖百度自身开关，我们的桥接侧也可以在开机时**直接拉起** `com.baidu.naviauto.ForeGroundBroadcastExposeService`（`android:exported="true"`，带 `extra_from_external = true`；或通过 `FGSStarterActivity` 的 `com.baidu.naviauto.ACTION_START_FGS` 启动），它会执行 `startForeground(99910002, ...)` 并保持进程存活，同时触发 `MapApplication.onCreate()` 在后台初始化地图引擎，**全程不打开 `MapsActivity` 前台界面**。
   - 绑定 `LBSApiService` 本身也会唤醒 `com.baidu.naviauto` 进程。
2. **判断引擎就绪（`noEngineFunction`）**
   - `is_engine_init` 和 `add_on_engine_init_status_listener` 属于 `FunctionClassification.noEngineFunction`，可在引擎初始化完成前直接调用/订阅。
3. **桌面卡片冷启动（无前台界面直接出图）**
   - `MapCoDriveHandler.setSurface(...)` 内置 `pendingSetSurfaces`（10 秒超时缓冲），`OffScreenHudImpl.zd(...)` 也支持延迟初始化。
   - **最佳实践**：桥接侧先订阅 `add_on_engine_init_status_listener`，一旦收到 `isEngineInit == true` 回调，立即调用 `drawCoDriveMap("widget", widgetSurface, config)`，即可在**从未打开过百度主界面**的情况下让桌面卡片直接出实时动态地图。
4. **语音导航冷启动（无界面先搜索，选定后再自动拉起）**
   - `isEngineInit == true` 后即可直接发起后台 `request_keyword_search`，小咖语音可无界面弹出候选地址列表；
   - 等用户选定地址发出 `route_plan`（属于 `FunctionClassification.mapInitFunction`）时，`LBSApiService.lbsOpenMapCacheListener` 会**自动调用 `openMap()` 拉起 `MapsActivity`、缓存本次请求，并在主界面就绪后自动执行算路开始导航**。
