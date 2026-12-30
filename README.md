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
        DIM["仪表盘 Cluster / DIM<br/>(1280×480 原厂 TBT Overlay)"]
        subgraph NS["导航中枢 ecarx.naviservice (仅 3 块确定性薄 Hook)"]
            ORIG["原厂 BaiduMapProxy 全量正常运行<br/>(g.s / bh.x / bh.y 状态机原生自洽)"]
            B1["底座 1: DefaultMapMonitor(j/k)<br/>+ MapManager(cf) 锁 vendor=1"]
            B2["底座 2a/2b/2c: core.impl.a.a() 重定向<br/>+ setIsAlive(true) 2s 断线自愈<br/>+ 5 条 bdmapauto:// 导回 Stub<br/>+ 3 无损遥测主题转发 & b.a/b/c 空拦截"]
            B3["底座 3 (M3): MapSurfaceManager 放行/3105<br/>+ NaviDashboardManager(1222 / f4362a)"]
            ORIG --> B2
        end
    end

    subgraph MOD["com.e02.baidubridge.lsposed (单 APK · 独立进程 :bridge)"]
        UI["MainActivity 控制台<br/>高德/百度互斥切换 UI (方案 A)"]
        SVC["LegacyBaiduBridgeService<br/>(62 方法 INaviautoAPIService.Stub + callingUid 白名单)"]
        CORE_L["core.legacy 双向转换与状态机<br/>(LegacyProtocolTranslator + LegacyBridgeDispatcher)"]
        LBS_C["BaiduLbsClient (AES-128-GCM)<br/>含 err=10 延迟订阅与自愈"]
        SC["M3 ScreenCoordinator (规划)<br/>BaiduOffscreenMapClient + 1280×480 Presentation"]
        SVC <--> CORE_L <--> LBS_C
        SVC -.-> SC
        UI -.->|"写入 /data/local/tmp/e02_baidu_bridge.conf"| SVC
    end

    subgraph BD["官方未改版百度地图 22.2.1 (com.baidu.naviauto)"]
        BH["BaiduHook (2 处轻量 Hook)<br/>LbsPackageValidator 放行 + CoDrive 动态缩放"]
        LBS["LBSApiService<br/>(IMapAutoAPIService, 205 Action)"]
        AIDL["MapAidlService<br/>(IMapAidlService)<br/>drawCoDriveMap / drawHUDEnlarge / drawHUDMap"]
        TTS["BAAudioDelegate<br/>(导航声道 12)"]
        BH -.-> LBS
        BH -.-> AIDL
    end

    VR -->|OpenAPI| ORIG
    LAUNCHER <-->|"事件总线 5001~5010 / 3105<br/>+ Widget Surface"| NS
    B2 <-->|"标准 AIDL: INaviautoAPIService (62 方法)<br/>+ IOnMessageListener (含 3 遥测主题)"| SVC
    B3 -.->|"M3: 零拷贝传 Surface / 按键 1222"| SC
    LBS_C <-->|"AES/GCM/NoPadding"| LBS
    SC -.->|"drawCoDriveMap / drawHUDEnlarge<br/>(可选 drawHUDMap；禁用空壳 drawMutiScreenMap)"| AIDL
    NS -->|DimInteraction TBT| DIM
    SC -.->|"自建 Presentation 1280×480"| DIM
    AIDL -.->|"1120×642 卡片底图 Surface"| LAUNCHER
```

---

## 工程结构

```text
E:\learn\e02-baidu-bridge\
├── README.md                     # 项目总览与架构
├── PROGRESS.md                   # 长期进度看板与待实车验证项
├── docs/
│   ├── 01_e02_rom_contracts.md           # E02 原厂接口、Hook 点、Presentation 与卡片机制
│   ├── 02_baidu_22_protocol.md           # 百度 22.2.1 AIDL、AES-GCM、JSON Schema 与离屏渲染协议
│   ├── 03_dev_test_workflow.md           # Android 9 模拟器 / 小米平板 8 / 实车快测流程
│   ├── 04_m25_thin_bridge_architecture.md # M2.5 薄 Hook + 独立 :bridge 中间层设计规范
│   ├── 05_m3_cluster_lane_view_design.md # M3 仪表盘自绘车道线 (ClusterLaneView) 定稿规范
│   └── assets/                           # 实车仪表 / 卡片参考图
├── core/                                 # 协议与桥接核心库（纯 JVM 单测全覆盖）
│   ├── aidl / bean                       # 新版 IMapAutoAPIService/IMapAidlService + 旧版 62 方法 INaviautoAPIService
│   ├── client                            # BaiduLbsGateway、BaiduLbsClient、BaiduOffscreenMapClient
│   ├── protocol                          # LbsAesCrypto、BaiduProtocolCodec、BaiduModels
│   ├── legacy                            # LegacyCmdConstants、LegacyModels、LegacyProtocolTranslator、LegacyBridgeDispatcher
│   └── mapper                            # E02NavMapper（turnKind / LaneItem → E02 编码映射）
├── mock-host/                            # 模拟器/桌面测试宿主
│   ├── MainActivity.kt                   # M1 双 SurfaceView + 路口图、冷启动、TBT/ETA/车道线测试面板
│   └── LegacyBridgeTestActivity.kt       # M2.5 假 XSFNaviService 三端联调页（一键冒烟 + 全量指令）
└── lsposed-module/                       # E02 LSPosed 薄 Hook 模块 + :bridge 中间层（单 APK）
    ├── hook                              # XposedEntry、XsfNaviHook（极薄 3 底座）、BaiduHook
    ├── service                           # LegacyBaiduBridgeService（android:process=":bridge"）
    └── config                            # BridgeConfig（readInBridge）、BridgeLogger（FileChannel.lock）、MapModeSwitcher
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
- **M2（代码已打包，转向 M2.5 重构）**：完成首版 `lsposed-module/`（v0.2.0）核心 Hook 与单地图互斥切换 UI（方案 A），实车验证 `LbsPackageValidator` 放行与 12 声道混音开箱通过。
- **M2.5（代码与模拟器三端联调已完成，待实车验收）**：完成极薄底座 Hook + `:bridge` 独立中间层重构（见 [04_m25_thin_bridge_architecture.md](docs/04_m25_thin_bridge_architecture.md)）：`XsfNaviHook` 净精简 928 行并开启 `setIsAlive(true)` 2s 断线自愈，5 条 `bdmapauto://` 绕路指令导回 Stub，3 个无损遥测主题转发 `bz(2000/2001/2009)`，`b.a/b/c` 同拦停用老 `hudsdk`；`:core` 40 项 JVM 单测全绿，雷电模拟器 9（`MockHost → :bridge → Baidu 22.2.1`）三端冒烟 **19/19 通过**；下一步上车全量验收并检查 `[UNHANDLED]` 日志。
- **M3（待开始）**：在 `:bridge` 进程内扩展 `ScreenCoordinator`，接通桌面卡片实时底图（Hook `MapSurfaceManager` 放行 `mapVendor=1` + 触发事件 `3105` + `coDriveSetMapOffset`）与仪表盘全屏地图飞屏（自建 `1280×480` `Presentation`：底层 `drawCoDriveMap` + 侧边 `drawHUDEnlarge` 路口图 + 自绘自由宽度车道线，`f4362a` 指向承载包名，对接方向盘中间键 `1222` 与退出导航自动关闭/可选巡航飞屏）。
