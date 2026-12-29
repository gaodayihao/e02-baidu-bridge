# 03. 开发、本地联调与实车快测流程

目标：把 **85%~90%** 的开发与调试工作留在家里电脑（+ 辅助平板）闭环完成，减少上车次数并提高单次车内迭代效率。

---

## 1. M1 主力环境：轻量命令行工具链 + 第三方 Android 9 (API 28) 模拟器

### 本地构建环境（无需 Android Studio）
- 本机已就绪：`D:\Android\jdk17`（Temurin JDK 17，`JAVA_HOME` 已配置）、`D:\Android\Sdk`（`ANDROID_HOME` / `ANDROID_SDK_ROOT` 已配置，含 `android-34/35/36` 与 `build-tools 34~36`）、Gradle 缓存 `D:\Android\gradle` 以及 `adb`。
- 工程使用 `compileSdk = 34` + `minSdk = 28` + `targetSdk = 28`，直接通过 Gradle 命令行编译打包 APK，无需安装 Android Studio。

### 为什么首选 API 28 模拟器？
- 与 E02 真机系统版本完全一致（Android 9 / API 28），不会踩 Android 11+ 包可见性、后台限制、前台服务类型等额外坑。
- 百度 `22.2.1` 仅包含 `armeabi-v7a` 原生库，推荐直接选用内置 **Android 9（API 28）内核**、自带 ARM 转译（`armeabi-v7a`）、Root 与 ADB 的第三方模拟器：
  - **雷电模拟器 9（LDPlayer 9）**：默认即 Android 9（API 28），自带 `armeabi-v7a` 转译、一键 Root 与虚拟定位；
  - **BlueStacks 5**（若 Windows 开启了 Hyper-V / WSL2 不想关闭）：通过多开管理器新建 **Pie 64-bit（Android 9）** 实例并开启 ADB 调试。
- 安装并连接 ADB 后执行快速验收：
  ```bash
  adb devices
  adb shell getprop ro.build.version.sdk      # 应输出 28
  adb shell getprop ro.product.cpu.abilist    # 应包含 armeabi-v7a
  adb install BaiduMapForAuto_AndroidPhone_x320001.apk
  ```
  确认无 `INSTALL_FAILED_NO_MATCHING_ABIS` 且能正常进入主地图。

### 模拟 `LbsPackageValidator` 放行（实测最佳实践）
- **切勿修改/重签百度官方 APK**：百度 `22.2.1` 引擎启动时自校验官方签名，重签会弹 `鉴权解析失败，请检查鉴权文件的正确性` 并导致进程循环退出；且 `apktool b` 会丢失混淆资源（如 `res/XSv.xml`）导致打开 `MapsActivity` 闪退。
- **推荐做法（已实测一次通过）**：雷电 9 等 Android 9 模拟器的系统 `android` 平台证书为公开标准 AOSP `platform.x509.pem`（SHA256 `C8:A2:E9:BC:CF:59:7C:2F:B6:DC:66:BE:E2:93:FC:13:F2:FC:47:EC:77:BC:6B:2B:0D:52:C1:1F:51:19:2A:B8`）。直接用匹配的 AOSP `platform.pk8` + `platform.x509.pem` 对 **`mock-host-debug.apk`** 签名，即可直接命中官方百度原包的 `LbsPackageValidator.isSystem()`，**100% 保持百度原包未修改**。
- **Surface 生命周期经验**：退后台切去主屏时会触发 `surfaceDestroyed`；宿主须保留“期望渲染态”，仅销毁已挂载句柄，切回 `surfaceChanged` 时按实际像素宽高与 `customDpi` 自动重挂。

### `mock-host/` 联调面板设计
- **指令区**：模拟“导航到 XX”（`route_plan`）、“搜索加油站”（`request_keyword_search`，验证同步 `taskId` + 异步 `onEvent`）、“取消导航”、“静音/取消静音”（`set_ttsopen` 纯字符串 `"true"`/`"false"`）、“回后台”。
- **状态/日志区**：实时打印 `LBSApiService` 连接状态、AES-GCM 握手结果、`cookie == pid` 匹配验证、`List<TurnInfo>`、`RemainInfo`、`LaneInfoParam`、`SpeedLimit`、`CameraInfo` 原始 JSON 与转换后的 E02 目标模型。
- **双 `SurfaceView` + 路口放大图预览区**（按 E02 真机分辨率等比缩放）：
  - **仪表盘预览（`1280 × 480`）**：主力使用 **`drawCoDriveMap`**（`surfaceTag = "cluster"`，`CoDriveMapConfig`，与百度主屏完整矢量地图一致，可调 `fpsHome`/`fpsNavi` 与 `customDpi`；另可切换对比固定深色风格的 `drawHUDMap`）；
  - **路口放大图预览（叠加在仪表一侧）**：使用 **`drawHUDEnlarge`**（验证百度官方 `JunctionImageData` 自动渲染）；
  - **自绘车道线预览**：将 `LaneInfoParam` 解析为普通 Android 控件叠加显示，验证 7+ 车道不截断；
  - **桌面卡片预览（`1120 × 642`）**：使用 **`drawCoDriveMap`**（`surfaceTag = "widget"`，验证双 `surfaceTag` 并发与销毁/重建生命周期）。
  - > **注意：不要使用 `drawMutiScreenMap`**，该接口在百度 `22.2.1` 中是无渲染器空壳（必黑屏）。
- **并发压测**：验证双 `surfaceTag` 的 `drawCoDriveMap` + `drawHUDEnlarge` 同时持有独立 `Surface` 时的流畅度与显存占用。
- **冷启动验证（Cold Boot）**：执行 `adb shell am force-stop com.baidu.naviauto` 后，**不手动打开百度 App**，仅通过 `mock-host` 启动 `ForeGroundBroadcastExposeService`（`extra_from_external = true`）并绑定 `LBSApiService`，验证收到 `isEngineInit == true` 后可直接完成后台 `request_keyword_search` 与桌面卡片 `drawCoDriveMap` 无界面出图，以及发送 `route_plan` 时是否自动 `openMap()` 拉起导航。
- **模拟定位**：使用模拟器内置 GPS 路由回放，或 `adb geo fix` 推送坐标驱动真实 TBT 与车道线变化。

---

## 2. 辅助环境：小米平板 8

- **适用场景**：外出脱离电脑时，快速测试百度 `22.2.1` 实际路跑定位、语音播报和 `mock-host/` 画面效果。
- **注意事项**：
  1. 先验证能否安装 32 位 `armeabi-v7a` APK（取决于 HyperOS 是否内置 32 位转译）；若报 `INSTALL_FAILED_NO_MATCHING_ABIS` 则仅使用 PC 模拟器。
  2. 未 Root 的平板上，普通 `mock-host` 无法绕过 `LbsPackageValidator`，需配合仅限本地调试的签名放行版百度测试包。

---

## 3. 车机端 LSPosed 部署与快速热更新（M2 / M3）

### 环境准备
- 车机已装 Magisk：开启 **Zygisk**，刷入支持 **Android 9 (API 28)** 的 LSPosed 版本（如官方 1.9.2 或维护中的兼容分支）。
- 模块作用域勾选：
  - `ecarx.naviservice`（`XSFNaviService`）
  - `com.baidu.naviauto`（用于必要时放行 `LbsPackageValidator`）
  - 如自建仪表 `Presentation` 放在独立宿主 App 中，则无需修改 `NaviServiceUi`；M3 卡片控制均在 `ecarx.naviservice` 内的 `MapSurfaceManager`（事件 `3105`）完成。

### 5 秒热更新循环（无需重启车机）
通过笔记本或小米平板 8（Termux / 甲壳虫 ADB）连接车机热点后：

```bash
# 1. 覆盖安装新编译的模块 APK
adb install -r lsposed-module-debug.apk

# 2. 强制重启目标宿主进程，LSPosed 立即加载新代码
adb shell am force-stop ecarx.naviservice
# （如同时修改了百度端 Hook）
adb shell am force-stop com.baidu.naviauto

# 3. 实时观察日志
adb logcat -s E02BaiduBridge MapManager MapSurfaceManager DefaultMapMonitor NaviDashboardManager LBSApiService MapAidlService
```

### 应急回退
- 在模块 UI 中关闭“百度模式”开关 → 重启 `ecarx.naviservice` 即可恢复原厂高德；
- 或直接在 LSPosed 管理器中禁用模块 → 重启车机/服务即可完全无痕复原。
