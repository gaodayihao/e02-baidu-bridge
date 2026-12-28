# e02-baidu-bridge

将 **百度地图车机版 `22.2.1+`（`com.baidu.naviauto` / `imaplbs` 新架构）** 通过 **LSPosed 模块** 桥接到 **吉利帝豪 L Hi-P（ECARX E02）** 原厂车机系统，完整打通：

1. **小咖语音助手**（直接喊“导航到 XX”等指令）
2. **仪表盘飞屏**（`1280 × 480` 动态地图底图 + 原厂 TBT / 路名 / ETA / 车道线诱导）
3. **桌面卡片**（`1120 × 642` 动态地图底图 + 实时 TBT 导航信息）
4. **高德 / 百度共存与切换**（模块内置 UI 开关，随时一键切回高德兜底，不依赖车机隐藏设置项）

> 历史逆向中间产物与原包统一保存在只读归档目录 `E:\learn\automap`，本仓库仅保存提炼后的协议规范、工程代码与长期进度。

---

## 目标环境

| 项目 | 规格 |
| --- | --- |
| 车型 / 车机平台 | 吉利帝豪 L Hi-P / `ECARX_E02_V1.3`（`IHU521G` / `SS13` / MT6771） |
| 系统版本 | Android 9（`PQ2A.190405.003`, API 28），ABI `arm64-v8a, armeabi-v7a` |
| Root 框架 | Magisk + Zygisk + LSPosed（API 28 兼容版本） |
| 目标百度包 | `com.baidu.naviauto` `22.2.1`（`versionCode: 1655`，渠道 `x320001`，`minSdk: 23`, `targetSdk: 33`，`armeabi-v7a`） |
| 副屏分辨率 | 仪表大屏 `1280 × 480` / 桌面卡片 `1120 × 642` |

---

## 总体架构

```mermaid
flowchart TB
    subgraph E02["ECARX E02 原厂系统 (Android 9 / API 28)"]
        VR["小咖语音 XSFEASVRService<br/>(XkMapManager / OpenAPI)"]
        LAUNCHER["桌面 XCLauncher3<br/>+ 卡片 NaviServiceUi (1120×642)"]
        NS["导航中枢 XSFNaviService<br/>(ecarx.naviservice)"]
        DIM["仪表盘 Cluster / DIM<br/>(1280×480 原厂 TBT Overlay)"]
    end

    subgraph MOD["e02-baidu-bridge (LSPosed 模块)"]
        GLUE["lsposed-module (薄胶水层)<br/>Hook 默认地图 / 路由 / Surface / f4362a<br/>内置 高德/百度 切换开关 UI"]
        CORE["core (纯百度 22.2.1 客户端)<br/>AES-128-GCM 握手 / OpenAPI / TBT 转换 / Surface 管理"]
    end

    subgraph BD["百度地图车机版 22.2.1 (com.baidu.naviauto)"]
        LBS["LBSApiService<br/>(IMapAutoAPIService, 205 Action)"]
        AIDL["MapAidlService<br/>(IMapAidlService, VirtualDisplay Surface)"]
        TTS["BAAudioDelegate<br/>(导航声道 12)"]
    end

    VR -->|OpenAPI| NS
    LAUNCHER <-->|事件总线 5001~5010<br/>+ Widget Surface| NS
    NS <--> GLUE
    GLUE <--> CORE
    CORE <-->|AES/GCM/NoPadding| LBS
    CORE <-->|drawMutiScreenMap / drawHUDMap| AIDL
    NS -->|DimInteraction TBT| DIM
    AIDL -.->|1280×480 底图 Surface| DIM
    AIDL -.->|1120×642 底图 Surface| LAUNCHER
```

---

## 规划中的工程模块（后续 M1 开始创建）

```text
E:\learn\e02-baidu-bridge\
├── README.md                     # 项目总览与架构
├── PROGRESS.md                   # 长期进度看板与待实车验证项
├── docs/
│   ├── 01_e02_rom_contracts.md   # E02 原厂接口、Hook 点与尺寸/映射规范
│   ├── 02_baidu_22_protocol.md   # 百度 22.2.1 AIDL、AES-GCM 与 Surface 协议
│   └── 03_dev_test_workflow.md   # Android 9 模拟器 / 小米平板 8 / 实车快测流程
├── core/                         # (M1) 纯百度 22.2.1 客户端与协议转换 + JVM 单元测试
├── mock-host/                    # (M1) 桌面/平板测试宿主 (1280×480 + 1120×642 双 SurfaceView)
└── lsposed-module/               # (M2/M3) E02 LSPosed 薄胶水模块 + 默认地图切换开关 UI
```

---

## 分阶段路线图

- **M0（已完成）**：逆向调研 E02 原厂 ROM 与百度 `22.2.1` 实包，锁定技术方案与协议文档。
- **M1（下一步）**：搭建 PC Android 9 (API 28) 模拟器环境，开发 `core/` 与 `mock-host/`，在桌面跑通百度 `22.2.1` AES-GCM 握手、算路/搜索/TBT 回调及双屏 `SurfaceView`（`1280×480` + `1120×642`）实时渲染。
- **M2**：开发 `lsposed-module/` 薄胶水层与“高德/百度”切换开关 UI；上车打通语音助手、默认地图接管、仪表盘与桌面卡片 TBT 诱导信息（箭头/路名/距离/ETA/车道线）及 12 声道验证。
- **M3**：接通桌面卡片实时底图（`1120×642`）与仪表盘全屏地图飞屏（`1280×480`，修复 `NaviDashboardManager.f4362a` 硬编码包名），并视实车观感微调 DPI / 偏移 / 帧率。
