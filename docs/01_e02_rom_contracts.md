# 01. E02 原厂 ROM 接口与 Hook 契约

> 提炼自 `D:\BaiduNetdiskDownload\帝豪L-hip-原车机ROM-分割后.zip` 反编译源码（归档于 `E:\learn\automap\rom_inspect\decompiled\`）。

---

## 1. 硬件与 ROM 基础信息

| 属性 | 值 |
| --- | --- |
| 机型 / 平台 | `ecarx` / `IHU521G` / `SS13` / **`ECARX_E02_V1.3`** |
| 系统版本 | Android 9（`PQ2A.190405.003`, SDK 28），构建日期 `2024-02-05` |
| CPU ABI | `arm64-v8a, armeabi-v7a, armeabi` |
| 零件号 / 系统名 | `ro.ecarx.part_no=8892370964` / `SW0SS130205H6CTH.00313` |
| 核心导航包 | `XSFNaviService`（包名 **`ecarx.naviservice`**，位于 `priv-app`，**未声明 `android.uid.system`**） |
| 桌面卡片 / 桌面 | `NaviServiceUi` / `XCLauncher3` |
| 语音助手 | `XSFEASVRService` + `GKAIServiceUI`（小咖语音） |

---

## 2. 真机副屏尺寸与排版特性

从原厂及高德 7.5 民间改版 `MultipleScreen.json` 交叉确认：

| 屏幕区域 | 精确分辨率 | 实车排版与避坑说明 |
| --- | --- | --- |
| **仪表盘大屏（`LargeScreenSurface`）** | **`1280 × 480`** | 原厂仪表自身通过 `DimInteraction` 叠加了 TBT 箭头 / 路名 / ETA / 车速 UI。因此百度端**只需输出干净的动态地图底图**，避免 UI 重复遮挡。高德 7.5 民间版曾因 `UiWidth: 250`（`UiLeft: 860`）把居中车道线裁切（5 车道正常、7 车道以上被截断）；若仪表端由原厂渲染车道线则可彻底规避此问题。 |
| **桌面卡片（`WidgetSurface`）** | **`1120 × 642`** | 卡片 TBT 文字/箭头走 `NaviServiceUi` 统一内部事件总线（`5001~5010`），底图需要把 `Surface` 喂给地图渲染引擎。 |

---

## 3. 原厂多地图架构与默认地图机制

### 3.1 `MapVendor` 枚举

定义于 `XSFNaviService` 的 `ecarx.naviservice.map.bh`：

| 值 | 常量 | 对应包名 | 代理实现类 |
| --- | --- | --- | --- |
| `0` | `AMAP` | `com.autonavi.amapauto` | `ecarx.naviservice.map.amap.a`（继承 `ecarx.naviservice.map.a`） |
| **`1`** | **`BAIDU`** | **`com.baidu.naviauto`** | **`ecarx.naviservice.map.baidu.g`**（直接继承 `bh`，**未接 Surface**） |
| `2` | `TECENT` | `com.tencent.wecarnavi` | `ecarx.naviservice.map.f.e` |
| `3` | `EASY_CONN` | `net.easyconn` | `ecarx.naviservice.map.b.a` |
| `4` | `NEUSOFT_MALAYSIA` | `MOTS_PACKAGE_ID` | `ecarx.naviservice.map.d.a` |
| `5` | `ECARX_MAP` | `com.ecarx.adnavi` | `ecarx.naviservice.map.c.a` |
| `6` | `WECAR_MAP` | `WECAR_PACKAGE_NAME` | `ecarx.naviservice.map.g.a` |

### 3.2 默认地图为何不能只改 SP 文件？

- `ecarx.naviservice.map.cf` 构造时读取 SP：`naviservice_cache` / `naviservice_defaultmap_key`（默认 `0`）。
- **但** `DefaultMapMonitor`（`ecarx.naviservice.sysevt.monitors.i` / `j` / `k`）在系统 `DefaultSettingAPI` 就绪后，[`k.java`](file:///E:/learn/automap/rom_inspect/decompiled/XSFNaviService/sources/ecarx/naviservice/sysevt/monitors/k.java#L21-L26) 会立即读取 `getDefaultApp(IAppSetting.MAP)` 并发送内部事件 **`2104`**，将 `cf.g` 覆盖回系统默认值（`"amap" -> 0`、`"baidumap" -> 1`）。
- 车机设置 UI **未开放默认地图选项**，但 `i.java` 内置隐藏逻辑：连续打开非默认地图 **3 次**后会触发 `DefaultMapChanedModel` 弹窗（7 天内最多一次），确认后调用 `setDefaultApp("map", "baidumap")`。
- **模块方案**：直接在 LSPosed 中 Hook `cf.c()` 与 `DefaultMapMonitor`（拦截 `2104` / 屏蔽原厂同步覆盖），由模块开关 UI 决定当前返回 `0`（高德）或 `1`（百度）。

---

## 4. `XSFNaviService` 核心 Hook 点清单

| 类名（完整路径） | 关键方法 / 字段 | 作用与修改策略 |
| --- | --- | --- |
| `ecarx.naviservice.map.bh` | `public static bh a(Context, int mapVendor)` | 根据 `mapVendor` 创建代理实例。切换至百度模式时，`mapVendor == 1`（或被接管的路由）返回桥接至百度 `22.2.1` 的代理实现。 |
| `ecarx.naviservice.map.bh` | `public static boolean b(int mapVendor)` | 检查地图 APK 是否安装（`case 1` 检查 `com.baidu.naviauto`）。 |
| `ecarx.naviservice.map.cf` | `private int g` / `public int c()` | 当前默认地图 `mapVendor`。百度模式下恒返回 `1`（高德模式保持原逻辑）。 |
| `ecarx.naviservice.sysevt.monitors.i` / `k` | `a(String)` / `a(boolean)`（事件 `2104`） | 防止 `DefaultSettingAPI` 把模块选定的默认地图覆盖回高德。 |
| `ecarx.naviservice.map.baidu.g` | `BaiduMapProxy`（775 行） | 原厂老版百度适配器，依赖旧 `NaviautoAPIService` + `hudsdk`。M2 中将其请求/回调重定向至 `core/` 的百度 `22.2.1` 客户端；注意原类 `J()` 已返回 `true`（声明支持仪表投屏）。 |
| **`ecarx.naviservice.a.a`** | **`public static String f4362a = "com.autonavi.amapauto";`** | **关键硬编码 Bug**！`b(boolean z)` 调用 `this.f4364c.setPresentationToDimSwitch(1, f4362a, f4362a, z)`。M3 切换至百度时必须动态改为 `"com.baidu.naviauto"`。 |
| `ecarx.naviservice.map.a` | `a(Surface, int, int, int, int, int)` / `a(Surface, int)` | 桌面卡片 `IAutoSimilarWidgetViewService` 的 Surface 入口（调用底层 `addSurface` / `removedSurface`）。`BaiduMapProxy` 直接继承 `bh` 未实现此方法，返回 `false`；M3 在此处拦截百度模式并转发至 `MapAidlService.drawMutiScreenMap` / `destroyMutiScreenMap`。 |
| `ecarx.naviservice.a.a` | `NaviDashboardManager` | 向 `DimInteraction` / `INaviInteraction` 推送 TBT 转向箭头、路名、距离、ETA、车道线、限速、偏航/到达状态。 |

---

## 5. 语音助手与桌面卡片数据通路

- **语音助手（`XSFEASVRService`）**：
  - `com.ecarx.xiaoka.service.openapi.XkMapManager` 中 `getMapVendorValue()` 原生映射 `"百度" -> 1`、`setIntentMapVendor()` 支持 `NaviMapType` 枚举值 `2 -> 1`。
  - `XkNaviLogic` 全部走 ECARX 统一 OpenAPI，不写死高德。
  - 直接喊 **“导航到 XX”**（不指定地图名）时，由 `XSFNaviService` 的默认地图 `cf.c()` 路由。
- **桌面卡片（`NaviServiceUi`）**：
  - `com.ecarx.naviwidget.a.ao` 与 `XCLauncher3` 均识别 `com.baidu.naviauto`（`MapVendor=1`）。
  - TBT 信息走统一内部事件总线 `5001~5010`，无需修改 `NaviServiceUi` 即可显示百度诱导文字/箭头（前提是 `XSFNaviService` 正常发出事件）。

---

## 6. 可直接复用的原厂映射表

M2 编写 `core/` 的百度 → E02 数据转换器时，可直接复用原厂反编译文件中的完整映射表，无需手敲猜值：

- 源文件：`E:\learn\automap\rom_inspect\decompiled\XSFNaviService\sources\ecarx\naviservice\map\baidu\b.java`
  - `f4642a`（第 58–116 行）：百度转向字符串（如 `"turn_left"`, `"turn_ring_out"`, `"turn_dest"` 等）→ E02 `TurnId` 整数
  - `d`（第 117 行起）：百度 9 位车道线掩码字符串（如 `"010000000"`, `"011000000"`）→ E02 `LaneId` 整数
- 辅助参考：`ecarx\naviservice\map\baidu\e.java` 与 `f.java`（TBT/ETA/路况/高速出口/摄像头字段封装为 `MapGuideInfo` 的完整示例）。
