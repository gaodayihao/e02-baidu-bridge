# 进度看板（PROGRESS）

## 阶段总览

| 阶段 | 状态 | 目标 |
| --- | --- | --- |
| **M0：逆向调研与协议定稿** | **已完成** | 完成 E02 原厂 ROM 与百度 `22.2.1` 协议分析，建立本干净工程目录与文档 |
| **M1：桌面 Mock 与百度 Core** | **待开始（下一步）** | PC Android 9 模拟器跑通 `LBSApiService` + `MapAidlService` + 双屏 `SurfaceView` |
| **M2：E02 语音 + 切换 + TBT** | 待开始 | LSPosed 接管 `XSFNaviService` 默认地图，打通语音、TBT 诱导与 12 声道 |
| **M3：动态底图卡片 + 仪表飞屏** | 待开始 | 接通 `1120×642` 桌面卡片底图与 `1280×480` 仪表全屏地图投屏 |

---

## M0 已完成项

- [x] 解包分析帝豪 L Hi-P（E02）原厂 ROM（`XSFNaviService`、`NaviServiceUi`、`XSFEASVRService` 等）
- [x] 确认原厂保留 `MapVendor.BAIDU (1)` 适配层与 `DefaultMapMonitor` 默认地图逻辑
- [x] 定位仪表投屏硬编码缺陷：`NaviDashboardManager.f4362a = "com.autonavi.amapauto"`
- [x] 定位桌面卡片缺失 Surface 原因：`BaiduMapProxy` 直接继承 `bh`，未继承 `ecarx.naviservice.map.a`
- [x] 从高德 7.5 民间改版 `MultipleScreen.json` 验证真机副屏分辨率（仪表 `1280×480` / 卡片 `1120×642`）及仪表盘原厂 TBT UI 叠加特性
- [x] 逆向分析百度车机版 `22.2.1`（`com.baidu.naviauto`），确认 `LBSApiService`、`MapAidlService`、`AES-128-GCM` 握手、`LbsPackageValidator` 及 `BAAudioDelegate`
- [x] 通过 `/grill-me` 敲定主攻 `22.2.1+`、高德/百度共存切换开关、M1→M2→M3 分阶段推进与 PC Android 9 模拟器联调方案
- [x] 初始化 `E:\learn\e02-baidu-bridge` 与 Git 仓库，沉淀 `docs/` 规范文档

---

## M1 任务清单（下一步）

- [ ] 本机安装/确认 Android Studio 与 Android 9（API 28）模拟器（支持 `armeabi-v7a` 或带 ARM 转译的镜像）
- [ ] 验证百度 `22.2.1` APK 在模拟器（及备选小米平板 8）中正常启动与定位模拟
- [ ] 建立 Gradle 多模块骨架（`core/`、`mock-host/`、`lsposed-module/`）
- [ ] 在 `core/` 编写 AIDL 定义（`IMapAutoAPIService`、`IEventListener`、`IMapAidlService`、`HudMapConfig`、`MutiOtherParam`）
- [ ] 实现 `LBSApiService` 绑定、`on_sync_connect_state` 握手与 `AES/GCM/NoPadding` 加解密 + JVM 单元测试
- [ ] 在 `mock-host/` 实现测试面板：发起算路/关键词搜索/取消导航/静音，实时显示 TBT / ETA / 车道线 / 限速回调日志
- [ ] 在 `mock-host/` 实现双 `SurfaceView`（`1280×480` + `1120×642`），调用 `drawMutiScreenMap` / `drawHUDMap` 验证跨进程实时地图渲染与销毁重建

---

## M2 任务清单

- [ ] 实车安装 Magisk Zygisk + LSPosed（API 28 兼容版）
- [ ] 验证调用权限策略（见下方待验证项 #1）
- [ ] 在 `lsposed-module/` 实现极简设置 UI：高德 / 百度切换开关（持久化配置）
- [ ] Hook `XSFNaviService` 默认地图与路由（`cf` / `DefaultMapMonitor` / `bh.a` / `bh.b`）
- [ ] 完成 `core/` TBT 模型 → E02 `MapGuideInfo` / `TurnId` / `LaneId` 映射与单元测试
- [ ] 实车验证：直接喊“导航到 XX”、取消导航、仪表与桌面卡片 TBT 箭头/路名/ETA/车道线
- [ ] 实车验证：百度 `22.2.1` 导航播报是否正常走车机 12 声道

---

## M3 任务清单

- [ ] 接通桌面卡片实时底图（`1120×642`）：拦截 `NaviServiceUi` / `XSFNaviService` 卡片 `Surface` 并喂给 `drawMutiScreenMap`
- [ ] 接通仪表盘全屏底图（`1280×480`）：修复 `NaviDashboardManager.f4362a` 硬编码，确认仪表副屏 `Surface` 获取路径并接入 `drawHUDMap` 或 `drawMutiScreenMap`
- [ ] 验证冷启动、前后台切换、熄火休眠唤醒、切回高德兜底时的 Surface 生命周期与稳定性
- [ ] 调优仪表/卡片地图缩放等级（`mapLevel`）、DPI、车标偏移（`offsetX`/`offsetY`）及元素显隐，避免与原厂仪表 UI 重叠

---

## 待实车验证项（Open Questions）

1. **`XSFNaviService`（`ecarx.naviservice`）是否以系统签名放行 `LbsPackageValidator`？**
   - 已知 `XSFNaviService` Manifest 未声明 `android.uid.system`（属 `priv-app`）。
   - 方案备选：若其签名非 ROM `android` 平台签名，可在 LSPosed 模块中直接 Hook `com.baidu.naviauto.imaplbs.utils.LbsPackageValidator.checkSignature(int)` 放行指定 UID（或走独立 UID 1000 守护进程中转）。
2. **小咖语音云端 NLU 是否支持“用百度导航到 XX”？**
   - 客户端 `XkMapManager` 已映射 `"百度" -> 1`，但不确定云端是否拦截。日常高频指令“导航到 XX”走默认地图路由，不受此限制。
3. **百度 `22.2.1` 在 E02 上是否开箱即走 12 声道？**
   - `BAAudioDelegate` 支持配置 `AudioAttributes` 且异常回退为 `USAGE_ASSISTANCE_NAVIGATION_GUIDANCE (12)`；需实车确认默认状态及与音乐/蓝牙电话混音效果。
4. **E02 仪表盘全屏底图渲染通道**
   - 需在实车验证 `setPresentationToDimSwitch(1, "com.baidu.naviauto", "com.baidu.naviauto", z)` 触发后，系统是以 `Presentation` 副屏 Display 还是直接传入 `Surface` 的方式拉起投屏。
