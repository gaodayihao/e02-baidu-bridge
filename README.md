# e02-baidu-bridge

将 **百度地图车机版 `22.2.1+`（`com.baidu.naviauto` / `imaplbs` 新架构）** 通过 **LSPosed 模块** 桥接到 **吉利帝豪 L Hi-P（ECARX E02）** 原厂车机系统，完整打通：

1. **小咖语音助手**（直接喊“导航到 XX”等指令）
2. **仪表盘飞屏**（`1280 × 480` 桥接自建 `Presentation`：`drawCoDriveMap` 完整动态底图 + `drawHUDEnlarge` 路口放大图 + 自绘自由宽度车道线 + 原厂 TBT / 路名 / ETA 诱导）
3. **桌面卡片**（`1120 × 642` 动态地图底图 + 实时 TBT 导航信息）
4. **单地图互斥切换（方案 A）**（模块内置 UI 开关，通过 `pm disable-user` 彻底冻结非当前地图与冷启动以释放 E02 内存，保留全部离线数据，切换时自动刷新桌面卡片，无需重启车机即可切回高德兜底）

> 历史逆向中间产物与原包统一保存在只读归档目录 `E:\learn\automap`，本仓库仅保存提炼后的协议规范、工程代码与长期进度。

---

## 目标环境

| 项目 | 规格 |
| --- | --- |
| 车型 / 车机平台 | 吉利帝豪 L Hi-P / `ECARX_E02_V1.3`（`IHU521G` / `SS13` / MT6771） |
| 系统版本 | Android 9（`PQ2A.190405.003`, API 28），ABI `arm64-v8a, armeabi-v7a` |
| Root 框架 | Magisk + Zygisk + LSPosed（API 28 兼容版本） |
| 目标百度包 | `com.baidu.naviauto` `22.2.1`（`versionCode: 1655`，渠道 `x320001`，`minSdk: 23`, `targetSdk: 33`，`armeabi-v7a`） |
| 副屏分辨率 | 仪表大屏 `1280 × 480`（`Presentation` 模式） / 桌面卡片 `1120 × 642`（外部 `Surface` 模式） |

---

## 总体架构

```mermaid
flowchart TB
    subgraph E02["ECARX E02 原厂系统 (Android 9 / API 28)"]
        VR["小咖语音 XSFEASVRService<br/>(XkMapManager / OpenAPI)"]
        LAUNCHER["桌面 XCLauncher3<br/>+ 卡片 NaviServiceUi (1120×642)<br/>(需事件 3105 显示 SurfaceView)"]
        NS["导航中枢 XSFNaviService<br/>(ecarx.naviservice)"]
        DIM["仪表盘 Cluster / DIM<br/>(1280×480 原厂 TBT Overlay)"]
    end

    subgraph MOD["e02-baidu-bridge (LSPosed 模块)"]
        GLUE["lsposed-module (薄胶水层)<br/>Hook 默认地图/状态机/MapSurfaceManager/f4362a<br/>自建仪表 Presentation (1280×480)<br/>内置 高德/百度 切换开关 UI"]
        CORE["core (纯百度 22.2.1 客户端)<br/>AES-128-GCM (GCMParameterSpec)<br/>OpenAPI / TBT 转换 / Surface 管理"]
    end

    subgraph BD["百度地图车机版 22.2.1 (com.baidu.naviauto)"]
        LBS["LBSApiService<br/>(IMapAutoAPIService, 205 Action)"]
        AIDL["MapAidlService<br/>(IMapAidlService)<br/>drawCoDriveMap / drawHUDEnlarge / drawHUDMap"]
        TTS["BAAudioDelegate<br/>(导航声道 12)"]
    end

    VR -->|OpenAPI| NS
    LAUNCHER <-->|"事件总线 5001~5010 / 3105<br/>+ Widget Surface"| NS
    NS <--> GLUE
    GLUE <--> CORE
    CORE <-->|"AES/GCM/NoPadding"| LBS
    CORE <-->|"drawCoDriveMap / drawHUDEnlarge<br/>(可选 drawHUDMap；禁用空壳 drawMutiScreenMap)"| AIDL
    NS -->|DimInteraction TBT| DIM
    GLUE -.->|"自建 Presentation 1280×480<br/>f4362a = 桥接包名"| DIM
    AIDL -.->|"1120×642 卡片底图 Surface"| LAUNCHER
```

---

## 工程结构

```text
E:\learn\e02-baidu-bridge\
├── README.md                     # 项目总览与架构
├── PROGRESS.md                   # 长期进度看板与待实车验证项
├── docs/
│   ├── 01_e02_rom_contracts.md   # E02 原厂接口、Hook 点、Presentation 与卡片机制
│   ├── 02_baidu_22_protocol.md   # 百度 22.2.1 AIDL、AES-GCM、JSON Schema 与离屏渲染协议
│   ├── 03_dev_test_workflow.md   # Android 9 模拟器 / 小米平板 8 / 实车快测流程
│   └── assets/                   # 实车仪表 / 卡片参考图
├── core/                         # 纯百度 22.2.1 客户端与协议层（含 JVM 单元测试）
│   ├── aidl / bean               # IMapAutoAPIService、IEventListener、IMapAidlService、Parcelable
│   ├── client                    # BaiduLbsClient、BaiduOffscreenMapClient
│   ├── protocol                  # LbsAesCrypto、BaiduProtocolCodec、BaiduModels
│   └── mapper                    # E02NavMapper（turnKind / LaneItem → E02 编码映射）
├── mock-host/                    # 模拟器/桌面测试宿主（双 SurfaceView + 路口图、冷启动、TBT/ETA/车道线/限速及途经点/回家去公司测试面板）
└── lsposed-module/               # E02 LSPosed 薄胶水模块（v0.2.0，内置构建 Git Hash 与时间戳）
    ├── hook                      # XposedEntry、XsfNaviHook、BaiduHook、BaiduBridgeController
    └── config                    # BridgeConfig、BridgeLogger、MapModeSwitcher（单地图互斥切换 UI）
```

---

## 构建与测试

构建环境：Gradle `8.11.1` / JDK `17` / Android SDK（`compileSdk 34`, `minSdk 28`）。

```powershell
# 运行核心层 JVM 单元测试
.\gradlew.bat :core:testDebugUnitTest

# 构建桌面/模拟器测试宿主 APK
.\gradlew.bat :mock-host:assembleDebug

# 构建 LSPosed 模块 APK
.\gradlew.bat :lsposed-module:assembleDebug
```

> 安装 `lsposed-module` 后，在 LSPosed 管理器中启用模块并勾选作用域：`ecarx.naviservice` 与 `com.baidu.naviauto`。详细进展与待实车验证项见 [PROGRESS.md](PROGRESS.md)。

---

## 分阶段路线图

- **M0（已完成）**：逆向调研 E02 原厂 ROM 与百度 `22.2.1` 实包，完成零信任敌对审核、实刷破解包核验、实车语音链路核验及冷启动机制验证。
- **M1（已完成）**：完成 `core/` 协议客户端（AES-GCM 握手、AIDL/Parcelable、6 大核心 Action）与 `mock-host/` 测试宿主，在 PC Android 9 (API 28) 模拟器上实拍跑通无界面冷启动、后台搜索/算路、TBT/ETA/车道线/限速回调，以及双 `surfaceTag` `drawCoDriveMap`（3D 车头朝上 + 精确车标偏移 + 退后台恢复）。
- **M2（代码已打包，待实车验证）**：完成 `lsposed-module/`（v0.2.0）全部核心 Hook 与单地图互斥切换 UI（方案 A）：接管默认地图与状态机、打通语音搜索/算路/添加途经点/回家去公司/取消导航、通过 `E02NavMapper` 转发 TBT/ETA/限速/车道线与 HEV 绿叶遥测，并内置 `LbsPackageValidator` 放行、动态缩放 Hook、Trace 日志与构建版本追踪；下一步上车实测验证并校正冷门转向/车道编码及 12 声道混音。
- **M3（待开始）**：接通桌面卡片实时底图（Hook `MapSurfaceManager` 放行 `mapVendor=1` + 触发事件 `3105` + `coDriveSetMapOffset`）与仪表盘全屏地图飞屏（桥接侧自建 `1280×480` `Presentation`：底层 `drawCoDriveMap` + 侧边 `drawHUDEnlarge` 路口图 + 自绘自由宽度车道线，`f4362a` 指向承载包名，对接方向盘中间键 `1222` 与退出导航自动关闭/可选巡航飞屏）。
