# 02. 百度地图车机版 22.2.1 协议规范

> 提炼自 `E:\learn\automap\BaiduMapForAuto_AndroidPhone_x320001.apk`（反编译源码归档于 `E:\learn\automap\extracted\baidu_auto_dex1\`）。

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
| 旧协议兼容 | **已完全移除**旧版 `NaviautoAPIService`（`com.baidu.action.naviauto.aidl.apiservice`）与 `hudsdk` Socket 服务端；`AndroidManifest.xml` 中 `PresentationService` 为无实现类的 AAR 残留。 |

---

## 2. 导出服务与鉴权规则

| 服务类 | Intent Action | 用途 |
| --- | --- | --- |
| `com.baidu.naviauto.imaplbs.LBSApiService` | `com.baidu.naviauto.imaplbs.lbsservice` | OpenAPI 控制与 TBT/状态监听（`IMapAutoAPIService`） |
| `com.baidu.naviauto.imaplbs.aidl.MapAidlService` | `com.baidu.naviauto.imaplbs.aidlservice` | 跨进程多屏 / HUD / 副驾 `Surface` 渲染（`IMapAidlService`） |
| `com.baidu.naviauto.ForeGroundBroadcastExposeService` | 显式绑定/启动 | 前台路况探测与保活辅助服务 |

### 签名校验：`LbsPackageValidator`

两个核心 Service 的 `onTransact()` 均调用 `LbsPackageValidator.getInstance(context).checkSignature(Binder.getCallingUid())`：
- **`callingUid == 1000`（system）直接返回 `true`。**
- 其余 UID 需匹配系统签名（`android` 包签名）或内置白名单 SHA256：
  - `f6c40b93898cc80aac222f65cef34ed67e84078f2132b4f1eb9cb9f1ba8d14c5`
  - `6394de072238a7bb99b5e2d0b544d2743f5450273c442d0bcd411aff57596142`
- **白名单限制极小**：`LBSApiService` 中的 `FunctionClassification.PERMISSION_FUNCTION` 仅拦截 5 个非核心接口（`add/remove_limit_city_data_listener`、`request_limit_city_data`、`get_remain_route_link_info_list`、`get_route_link_info_list`），算路、搜索、TBT、车道线、多屏均不受限。

---

## 3. `LBSApiService` 协议（`IMapAutoAPIService`）

### 3.1 AIDL 接口签名

Descriptor: `com.baidu.naviauto.imaplbs.IMapAutoAPIService`

```aidl
interface IMapAutoAPIService {
    String send(String payload);                                    // tx = 1
    void setSDKEventListener(IEventListener listener, String pkg);  // tx = 2
    void removeSDKEventListener(String pkg);                        // tx = 3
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

> Bind 时建议在 `Intent` 中附带 `intent.putExtra("package", callerPackageName)`（`LBSApiService.onBind()` 会读取它作为日志 tag）。

### 3.2 AES-128-GCM 握手与通信加密

源码依据：`JSONDataProtocol.java`、`LBSAESUtils.java`

1. 绑定成功后，**首先明文调用**：
   ```java
   String workKeyBase64 = service.send("on_sync_connect_state");
   ```
   服务端直接生成并返回 Base64 编码的 128-bit AES 工作密钥。
2. 之后所有 `send(...)` 请求、返回值与 `IEventListener.onEvent(...)` 推送均为 **AES-128-GCM 密文（Base64 编码）**：
   - 算法：`AES/GCM/NoPadding`
   - 密钥：`Base64.decode(workKeyBase64, Base64.DEFAULT)`
   - **固定 IV**：`"7777889654578967".getBytes()`（16 字节）
   - 字符集：`UTF-8`
3. 解密后的明文结构（Gson 序列化）：

**`APIRequest`**：
```json
{
  "requestId": 123456,
  "function": "route_plan",
  "flag": 0,
  "pid": "1024",
  "data": "<function-specific JSON string>",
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
  "requestMap": {}
}
```

### 3.3 关键 `InnerDefs.Function` 列表（共 205 个 Action）

| 分类 | `function` 字符串 | 说明 |
| --- | --- | --- |
| **状态与初始化** | `is_engine_init`、`add_on_engine_init_status_listener`、`add_on_mapinit_complete_listener`、`is_in_navi`、`is_in_cruise`、`is_map_front`、`get_navi_type` | 注意：只有 `noEngineFunction` 可在引擎未就绪时调用 |
| **页面与控制** | `open_map`、`exit_map`、`back_to_background`、`show_current_location`、`zoom_map`、`move_map`、`set_day_night_mode`、`set_road_condition`、`set_full_route_view`、`set_map_show_mode` | `mapInitFunction` 列表中的操作若主界面未就绪，会自动先拉起地图并缓存请求 |
| **算路与导航** | `route_plan`、`select_route`、`start_navi`、`stop_navi`、`stop_navi_without_open_map`、`continue_navi`、`refresh_route`、`add_via_point`、`start_navi_to_homeorcompany`、`update_route_plan_preference`、`start_cruise`、`stop_cruise` | 语音核心指令集 |
| **搜索与收藏** | `request_keyword_search`、`request_near_by_search`、`request_along_route_search`、`request_reverse_geo_search`、`request_sug_search`、`add_favorite_poi`、`cancel_favorite_poi`、`get_hcinfo`、`set_hcinfo` | 语音搜索与回家/去公司 |
| **TTS 与静音** | `set_ttsopen`、`set_ttsvolume`、`get_ttsvolume`、`set_navi_ttsmode`、`get_navi_ttsmode`、`add_on_guide_speech_listener`、`add_on_tts_speech_status_change_listener` | 播报控制 |
| **TBT / 仪表核心监听** | `add_on_turn_info_change_listener`、`add_on_remain_info_change_listener`、`add_on_lane_info_change_listener`、`add_on_speed_change_listener`、`add_on_speed_limit_change_listener`、`add_on_camera_info_change_listener`、`add_on_forward_camera_info_change_listener`、`add_on_interval_speed_limit_change_listener`、`add_on_road_condition_change_listener`、`add_on_highway_subscribe_info_change_listener`、`add_on_navi_status_change_listener`、`add_on_yaw_status_change_listener`、`add_on_enlarge_info_change_listener`、`add_on_hud_enlarge_info_change_listener` | 对应 `remove_*` 用于注销；同步查询可用 `get_tbtinfo`、`get_remain_info`、`get_speed_limit`、`get_navi_destination` |

---

## 4. `MapAidlService` 跨进程 Surface 协议（`IMapAidlService`）

Descriptor: `com.baidu.naviauto.imaplbs.IMapAidlService`

```aidl
interface IMapAidlService {
    void drawMutiScreenMap(String surfaceTag, in Surface surface, int width, int height, int densityOrMode);          // tx = 1
    void destroyMutiScreenMap(String surfaceTag);                                                                      // tx = 2
    void dispatchTouchEvent(String surfaceTag, in MotionEvent event);                                                  // tx = 3
    void drawMutiScreenMapOnEnter(String surfaceTag, in Surface surface, int width, int height, int mode, in MutiOtherParam param); // tx = 4
    void drawHUDMap(String surfaceTag, in Surface surface, in HudMapConfig config);                                    // tx = 5
    void notifyHUDMapSurfaceChange(String surfaceTag, int width, int height);                                          // tx = 6
    void destroyHUDMap(String surfaceTag);                                                                             // tx = 7
    void drawHUDEnlarge(String surfaceTag, in Surface surface, int w, int h, int mode);                                // tx = 8
    void destoryHUDEnlarge(String surfaceTag);                                                                         // tx = 9
    void drawCoDriveMap(String surfaceTag, in Surface surface, in CoDriveMapConfig config);                            // tx = 10
    void notifyCoDriveMapSurfaceChange(String surfaceTag, int width, int height);                                      // tx = 11
    void destroyCoDriveMap(String surfaceTag);                                                                         // tx = 12
    void dispatchCoDriveTouchEvent(String surfaceTag, in MotionEvent event);                                           // tx = 13
    void pauseCoDriveMap(String surfaceTag);                                                                           // tx = 14
    void resumeCoDriveMap(String surfaceTag);                                                                          // tx = 15
}
```

> 注意原始拼写：`Muti`（少一个 `l`）、`destoryHUDEnlarge`（`ory` 拼写错误），AIDL 描述符与方法序号必须严格对齐。

### 关键 Parcelable 字段

**`MutiOtherParam`**（`com.baidu.naviauto.imaplbs.bean.MutiOtherParam`，按写入顺序）：
- `boolean compassWheelVisible`（默认 `true`）
- `boolean naviLineVisible`（默认 `true`）
- `boolean unhightlightRouteVisible`（默认 `true`）

**`HudMapConfig`**（`com.baidu.naviauto.imaplbs.bean.HudMapConfig`）：
- `int width`, `int height`
- `double offsetX`, `double offsetY`
- `float mapLevel`（范围 `4.0f ~ 22.0f`，默认 `16.0f`）
- `int[] visibleElements`, `int[] invisibleElements`
- `Rect enlargeDrawRect`

**底层机制**：`LBSApiController.drawMutiScreenMap(...)` 内部直接调用 `DisplayManager.createVirtualDisplay(surfaceTag, width, height, densityDpi, surface, 11)` 将独立地图渲染到调用方传入的 `Surface` 上；`drawHUDMap(...)` 走 `MapHUDHandler` 渲染。

---

## 5. 音频通道（12 声道）

源码依据：`com.baidu.baidunavis.tts.BAAudioDelegate`
- 默认通过 `AudioAttributes.Builder().setUsage(usage).setContentType(contentType).build()` 播放，参数读取自应用设置项（资源中自带 `ba_setting_audio_channel_option` / `tv_current_audio_channel` 设置 UI）。
- 异常回退默认即为 **`USAGE_ASSISTANCE_NAVIGATION_GUIDANCE (12)` + `CONTENT_TYPE_SPEECH (1)`**。
- 仅在硬编码识别为 `BYD`（legacy stream 15）或 `qti EX11`（legacy stream 3）时走特殊分支，E02 不会命中。
