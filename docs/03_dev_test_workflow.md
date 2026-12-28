# 03. 开发、本地联调与实车快测流程

目标：把 **85%~90%** 的开发与调试工作留在家里电脑（+ 辅助平板）闭环完成，减少上车次数并提高单次车内迭代效率。

---

## 1. M1 主力环境：PC Android Studio + Android 9 (API 28) 模拟器

### 为什么首选 API 28 模拟器？
- 与 E02 真机系统版本完全一致（Android 9 / API 28），不会踩 Android 11+ 包可见性、后台限制、前台服务类型等额外坑。
- 百度 `22.2.1` 仅包含 `armeabi-v7a` 原生库：
  - 在 x86/x86_64 模拟器上优先选择带 **ARM 兼容转译（libhoudini / ndk_translation）** 的 Android 9 镜像（如部分带 Google Play / 第三方模拟器 Android 9 镜像）；
  - 或在安装前实测 `adb install BaiduMapForAuto_AndroidPhone_x320001.apk`，确认无 `INSTALL_FAILED_NO_MATCHING_ABIS` 且能进入主地图。

### 模拟 `LbsPackageValidator` 放行（二选一）
1. **推荐（贴近真机）**：模拟器开启 Root + 安装 LSPosed，写一行调试 Hook 放行 `LbsPackageValidator.checkSignature(int)`（或把 `mock-host` 放到 `/system/priv-app` 并用模拟器的平台签名/UID 1000 运行）。
2. **最省事（仅本地测试）**：仅用于家里调试，将测试用百度 APK 的 `LbsPackageValidator.checkSignature` 临时改为返回 `true` 重签；**上车时仍使用未修改的官方原包**。

### `mock-host/` 联调面板设计
- **指令区**：模拟“导航到 XX”、“搜索加油站”、“取消导航”、“静音/取消静音”、“回后台”按钮。
- **状态/日志区**：实时打印 `LBSApiService` 连接状态、AES-GCM 握手结果、`TurnInfo`、`RemainInfo`、`LaneInfo`、`SpeedLimit`、`CameraInfo` 原始 JSON 与转换后的 E02 `MapGuideInfo`。
- **双 `SurfaceView` 预览区**（按 E02 真机分辨率等比缩放）：
  - 仪表盘预览：`1280 × 480`（可切换测试 `drawMutiScreenMap` 与 `drawHUDMap`，验证元素叠加与车标偏移）
  - 桌面卡片预览：`1120 × 642`（测试 `drawMutiScreenMap` 及销毁/重建生命周期）
- **模拟定位**：使用模拟器内置 GPS 路由回放，或 adb `geo fix` 推送坐标驱动真实 TBT 与车道线变化。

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
  - 视实车验证项 #1 结果决定是否同时勾选 `com.baidu.naviauto`（用于放行 `LbsPackageValidator`）
  - M3 如需介入卡片 UI，再按需勾选 `NaviServiceUi`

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
adb logcat -s E02BaiduBridge MapManager DefaultMapMonitor NaviDashboardManager LBSApiService MapAidlService
```

### 应急回退
- 在模块 UI 中关闭“百度模式”开关 → 重启 `ecarx.naviservice` 即可恢复原厂高德；
- 或直接在 LSPosed 管理器中禁用模块 → 重启车机/服务即可完全无痕复原。
