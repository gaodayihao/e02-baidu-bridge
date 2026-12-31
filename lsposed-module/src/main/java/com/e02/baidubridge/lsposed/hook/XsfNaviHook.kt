package com.e02.baidubridge.lsposed.hook

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import com.e02.baidubridge.core.legacy.LegacyCmdConstants
import com.e02.baidubridge.lsposed.config.BridgeConfig
import com.e02.baidubridge.lsposed.config.BridgeLogger
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger

/**
 * Thin deterministic hooks installed inside ecarx.naviservice (XSFNaviService) for M2.5:
 * - Base 1: Lock default map vendor to Baidu (vendor=1) when active_map == "baidu".
 * - Base 2a: Redirect NaviautoAPIManagerImpl.a() bindService to LegacyBaiduBridgeService (:bridge)
 *            and enable setIsAlive(true) so binderDied() auto-reconnects after 2000ms.
 * - Base 2b: Route the 5 bdmapauto:// bypass commands back into INaviautoAPIService Stub.
 * - Base 2c: Forward the 3 lossless bridge telemetry topics to E02 event bus and disable legacy hudsdk.
 *
 * All overrides check BridgeConfig.isBaiduModeInHook() so switching back to AMap restores
 * 100% original factory behavior cleanly.
 */
object XsfNaviHook {

    private const val SCOPE = "XsfHook"
    private const val VENDOR_BAIDU = 1
    private const val EVT_GUIDE_INFO = 2000
    private const val EVT_SPEED_LIMIT = 2001
    private const val EVT_LANE_INFO = 2009
    private const val EVT_DEFAULT_MAP = 2104
    private const val EVT_SPEED_LIMIT_CLIENT = 5002

    private const val BRIDGE_PKG = BridgeConfig.MODULE_PACKAGE
    private const val BRIDGE_SERVICE_CLS = "com.e02.baidubridge.lsposed.service.LegacyBaiduBridgeService"

    private val reqSeq = AtomicInteger(1)

    @Volatile
    private var lastSentRoadKey: String = ""

    @Volatile
    private var loggedRoadInfoOk: Boolean = false

    @Volatile
    private var loggedElecSpeedOk: Boolean = false

    private val bypassedNotifications = mapOf(
        "cmd_enterMap" to "enterMap",
        "cmd_naviRouteHc" to "naviRouteHc",
        "cmd_routePlanByDest" to "routePlanByDest",
        "cmd_stopNavi" to "stopNavigation",
    )

    fun install(lpparam: XC_LoadPackage.LoadPackageParam) {
        val settings = BridgeConfig.readInHook()
        BridgeLogger.log(SCOPE, "installing thin XsfNaviHook (mode=${settings.activeMap}, zoom=${settings.dynamicZoomMode})")
        val cl = lpparam.classLoader
        hookDefaultMapMonitors(cl)
        hookMapManager(cl)
        hookNaviautoApiManagerImpl(cl)
        hookBaiduEventProcessor(cl)
    }

    // ---- Base 1: Default map lock ----

    private fun hookDefaultMapMonitors(cl: ClassLoader) {
        runCatching {
            val kClass = XposedHelpers.findClass("ecarx.naviservice.sysevt.monitors.k", cl)
            XposedHelpers.findAndHookMethod(
                kClass,
                "a",
                Boolean::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (!BridgeConfig.isBaiduModeInHook()) return
                        val ready = param.args[0] as? Boolean ?: return
                        if (ready) {
                            BridgeLogger.log(SCOPE, "DefaultMapMonitor(k) ready -> force vendor=1")
                            postDefaultMapEvent(cl, VENDOR_BAIDU)
                        }
                    }
                },
            )
            val jClass = XposedHelpers.findClass("ecarx.naviservice.sysevt.monitors.j", cl)
            XposedHelpers.findAndHookMethod(
                jClass,
                "onDefaultAppSettingChanged",
                String::class.java,
                String::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!BridgeConfig.isBaiduModeInHook()) return
                        val category = param.args[0] as? String
                        if (category == "map") {
                            BridgeLogger.log(SCOPE, "DefaultMapMonitor(j) intercepted map=${param.args[1]} -> force vendor=1")
                            postDefaultMapEvent(cl, VENDOR_BAIDU)
                            param.result = null
                        }
                    }
                },
            )
            BridgeLogger.log(SCOPE, "HOOK OK: Base1 DefaultMapMonitor (j/k)")
        }.onFailure {
            BridgeLogger.log(SCOPE, "HOOK FAIL: Base1 DefaultMapMonitor: ${it.message}")
        }
    }

    private fun hookMapManager(cl: ClassLoader) {
        runCatching {
            val cfClass = XposedHelpers.findClass("ecarx.naviservice.map.cf", cl)
            XposedHelpers.findAndHookConstructor(
                cfClass,
                Context::class.java,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (!BridgeConfig.isBaiduModeInHook()) return
                        XposedHelpers.setIntField(param.thisObject, "g", VENDOR_BAIDU)
                    }
                },
            )
            XposedHelpers.findAndHookMethod(
                cfClass,
                "c",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (BridgeConfig.isBaiduModeInHook()) {
                            param.result = VENDOR_BAIDU
                        }
                    }
                },
            )
            XposedHelpers.findAndHookMethod(
                cfClass,
                "c",
                Int::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!BridgeConfig.isBaiduModeInHook()) return
                        val ce = XposedHelpers.callMethod(param.thisObject, "a", VENDOR_BAIDU)
                        if (ce != null) param.result = ce
                    }
                },
            )
            XposedHelpers.findAndHookMethod(
                cfClass,
                "f",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!BridgeConfig.isBaiduModeInHook()) return
                        val ce = XposedHelpers.callMethod(param.thisObject, "a", VENDOR_BAIDU)
                        if (ce != null) param.result = ce
                    }
                },
            )
            BridgeLogger.log(SCOPE, "HOOK OK: Base1 MapManager (cf)")
        }.onFailure {
            BridgeLogger.log(SCOPE, "HOOK FAIL: Base1 MapManager (cf): ${it.message}")
        }
    }

    // ---- Base 2a + 2b: Redirect bindService + auto-reconnect + route 5 bdmapauto:// bypasses ----

    private fun hookNaviautoApiManagerImpl(cl: ClassLoader) {
        runCatching {
            val implClass = XposedHelpers.findClass("com.baidu.naviauto.sdk.core.impl.a", cl)

            // Base 2a: redirect unique bindService target to LegacyBaiduBridgeService (:bridge)
            XposedHelpers.findAndHookMethod(
                implClass,
                "a",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!BridgeConfig.isBaiduModeInHook()) return
                        val self = param.thisObject
                        val ctx = runCatching { XposedHelpers.getObjectField(self, "e") as? Context }.getOrNull()
                        val conn = runCatching { XposedHelpers.getObjectField(self, "n") as? ServiceConnection }.getOrNull()
                        if (ctx == null || conn == null) {
                            BridgeLogger.log(SCOPE, "Base2a bind redirect skipped: ctx=${ctx != null} conn=${conn != null}")
                            return
                        }
                        // Enable built-in 2000ms binderDied() auto-reconnect (a.java:107-122)
                        runCatching { XposedHelpers.callMethod(self, "setIsAlive", true) }
                            .onFailure { BridgeLogger.log(SCOPE, "Base2a setIsAlive(true) failed: ${it.message}") }
                        val intent = Intent(LegacyCmdConstants.ACTION_APISERVICE).apply {
                            component = ComponentName(BRIDGE_PKG, BRIDGE_SERVICE_CLS)
                        }
                        val bound = runCatching { ctx.bindService(intent, conn, Context.BIND_AUTO_CREATE) }
                            .getOrElse {
                                BridgeLogger.log(SCOPE, "Base2a bindService exception: ${it.message}")
                                false
                            }
                        BridgeLogger.log(SCOPE, "Base2a redirected bindService -> $BRIDGE_SERVICE_CLS (bound=$bound, isAlive=true)")
                        param.result = null
                    }
                },
            )

            // Base 2b (part 1): route 4 bypassed sendNotification commands directly into AIDL stub
            XposedHelpers.findAndHookMethod(
                implClass,
                "sendNotification",
                String::class.java,
                String::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!BridgeConfig.isBaiduModeInHook()) return
                        val cmd = param.args[0] as? String ?: return
                        val stubMethod = bypassedNotifications[cmd] ?: return
                        val rawParams = (param.args[1] as? String).orEmpty()
                        val self = param.thisObject
                        val svc = runCatching { XposedHelpers.getObjectField(self, "f") }.getOrNull()
                        if (svc != null) {
                            val reqId = nextReqId(cmd)
                            val packed = packRequest(self, cmd, reqId, rawParams)
                            runCatching {
                                XposedHelpers.callMethod(svc, stubMethod, packed)
                                BridgeLogger.log(SCOPE, "Base2b notify $cmd -> $stubMethod reqId=$reqId")
                            }.onFailure {
                                BridgeLogger.log(SCOPE, "Base2b notify $cmd -> $stubMethod failed: ${it.message}")
                            }
                        } else {
                            BridgeLogger.log(SCOPE, "Base2b notify $cmd skipped: stub f is null")
                        }
                        param.result = "{}"
                    }
                },
            )

            // Base 2b (part 2): route bdmapauto://map/search_keyword (empty card search) into searchKeyword
            XposedHelpers.findAndHookMethod(
                implClass,
                "b",
                String::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!BridgeConfig.isBaiduModeInHook()) return
                        val uri = param.args[0] as? String ?: return
                        if (!uri.startsWith("bdmapauto://map/search_keyword")) return
                        val self = param.thisObject
                        val svc = runCatching { XposedHelpers.getObjectField(self, "f") }.getOrNull()
                        if (svc != null) {
                            val reqId = nextReqId(LegacyCmdConstants.CMD_SEARCH_KEYWORD)
                            val packed = packRequest(self, LegacyCmdConstants.CMD_SEARCH_KEYWORD, reqId, "{}")
                            runCatching {
                                XposedHelpers.callMethod(svc, "searchKeyword", packed)
                                BridgeLogger.log(SCOPE, "Base2b uri search_keyword -> searchKeyword('') reqId=$reqId")
                            }.onFailure {
                                BridgeLogger.log(SCOPE, "Base2b uri search_keyword failed: ${it.message}")
                            }
                        } else {
                            BridgeLogger.log(SCOPE, "Base2b uri search_keyword skipped: stub f is null")
                        }
                        param.result = null
                    }
                },
            )

            BridgeLogger.log(SCOPE, "HOOK OK: Base2a/2b NaviautoAPIManagerImpl (a(), sendNotification, b(uri))")
        }.onFailure {
            BridgeLogger.log(SCOPE, "HOOK FAIL: Base2a/2b NaviautoAPIManagerImpl: ${it.message}")
        }
    }

    // ---- Base 2c: Lossless telemetry forwarding + disable legacy hudsdk ----

    private fun hookBaiduEventProcessor(cl: ClassLoader) {
        runCatching {
            val bClass = XposedHelpers.findClass("ecarx.naviservice.map.baidu.b", cl)

            XposedHelpers.findAndHookMethod(
                bClass,
                "a",
                String::class.java,
                String::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!BridgeConfig.isBaiduModeInHook()) return
                        val topic = param.args[0] as? String ?: return
                        val msg = param.args[1] as? String ?: return
                        when (topic) {
                            LegacyCmdConstants.TOPIC_BRIDGE_TBT -> {
                                forwardTbt(cl, msg)
                                param.result = null
                            }
                            LegacyCmdConstants.TOPIC_BRIDGE_SPEED -> {
                                forwardSpeedLimit(cl, msg)
                                param.result = null
                            }
                            LegacyCmdConstants.TOPIC_BRIDGE_LANE -> {
                                forwardLaneInfo(cl, msg)
                                param.result = null
                            }
                        }
                    }
                },
            )

            // All three MUST be no-op'd together to avoid legacy hudsdk threads, sockets, and NPE in b.b()
            for (methodName in listOf("a", "b", "c")) {
                XposedHelpers.findAndHookMethod(
                    bClass,
                    methodName,
                    object : XC_MethodHook() {
                        override fun beforeHookedMethod(param: MethodHookParam) {
                            if (BridgeConfig.isBaiduModeInHook()) {
                                param.result = null
                            }
                        }
                    },
                )
            }

            BridgeLogger.log(SCOPE, "HOOK OK: Base2c BaiduMapEventProcessor (a(topic,msg), a/b/c)")
        }.onFailure {
            BridgeLogger.log(SCOPE, "HOOK FAIL: Base2c BaiduMapEventProcessor: ${it.message}")
        }
    }

    private fun forwardTbt(cl: ClassLoader, json: String) {
        runCatching {
            val obj = JSONObject(json)
            val cls = XposedHelpers.findClass("ecarx.naviservice.map.entity.MapGuideInfo", cl)
            val guide = XposedHelpers.newInstance(cls, VENDOR_BAIDU)
            val curRoadName = obj.optString("curRoadName", "")
            val roadType = obj.optInt("roadType", 9)
            XposedHelpers.callMethod(guide, "setGuideType", 0)
            XposedHelpers.callMethod(guide, "setCustomTBTEnabled", false)
            XposedHelpers.callMethod(guide, "setRoadType", roadType)
            XposedHelpers.callMethod(guide, "setTurnId", obj.optInt("turnId", 0))
            XposedHelpers.callMethod(guide, "setNextTurnDistance", obj.optInt("nextTurnDistance", 0))
            XposedHelpers.callMethod(guide, "setRemainDistance", obj.optInt("remainDistance", 0))
            XposedHelpers.callMethod(guide, "setRemainTime", obj.optInt("remainTime", 0))
            XposedHelpers.callMethod(guide, "setCurRoadName", curRoadName)
            XposedHelpers.callMethod(guide, "setNextRoadName", obj.optString("nextRoadName", ""))
            postBusEvent(cl, EVT_GUIDE_INFO, guide)
            val roadKey = "$curRoadName#$roadType"
            if (roadKey != lastSentRoadKey) {
                lastSentRoadKey = roadKey
                postRoadInfoSpeedLimit(cl, curRoadName, roadType)
            }
        }.onFailure {
            BridgeLogger.log(SCOPE, "forwardTbt failed: ${it.message}")
        }
    }

    private fun forwardSpeedLimit(cl: ClassLoader, json: String) {
        runCatching {
            val obj = JSONObject(json)
            val speedLimit = obj.optInt("speedLimit", 0)
            val cls = XposedHelpers.findClass("com.ecarx.lbsnavilib.widget.entity.MapSpeedLimitInfo", cl)
            val entity = XposedHelpers.newInstance(cls, VENDOR_BAIDU)
            XposedHelpers.callMethod(entity, "setSpeedLimit", speedLimit)
            postBusEvent(cl, EVT_SPEED_LIMIT, entity)
            if (speedLimit > 0) {
                postElecSpeedLimit(cl, speedLimit)
            }
        }.onFailure {
            BridgeLogger.log(SCOPE, "forwardSpeedLimit failed: ${it.message}")
        }
    }

    /**
     * Feed NaviDashboardManager.a(SpeedLimitInfo) -> ISpeed.setSpeedLimitingInfo(1073741827, ...)
     * so cluster/VCU receives current road class & name (required by HEV smart energy management).
     */
    private fun postRoadInfoSpeedLimit(cl: ClassLoader, roadName: String, roadType: Int) {
        runCatching {
            val infoCls = XposedHelpers.findClass("com.ecarx.sdk.navi.model.client.SpeedLimitInfo", cl)
            val roadInfoCls = XposedHelpers.findClass("com.ecarx.sdk.navi.model.client.SpeedLimitInfo\$RoadInfo", cl)
            val info = XposedHelpers.newInstance(infoCls)
            XposedHelpers.callMethod(info, "setMapVendor", VENDOR_BAIDU)
            val ctor = XposedHelpers.findConstructorExact(
                roadInfoCls,
                infoCls,
                String::class.java,
                Int::class.javaPrimitiveType,
            )
            val roadInfo = ctor.newInstance(info, roadName, roadType)
            XposedHelpers.callMethod(info, "setRoadInfo", roadInfo)
            postBusEvent(cl, EVT_SPEED_LIMIT_CLIENT, info)
            if (!loggedRoadInfoOk) {
                loggedRoadInfoOk = true
                BridgeLogger.log(SCOPE, "postRoadInfoSpeedLimit OK road='$roadName' roadType=$roadType")
            }
        }.onFailure {
            BridgeLogger.log(SCOPE, "postRoadInfoSpeedLimit failed: ${it.message}")
        }
    }

    /**
     * Feed NaviDashboardManager.a(SpeedLimitInfo) -> ISpeed.setSpeedLimitingInfo(1073741826, ...)
     * so cluster speed limit sign & VCU receive live speed limit value.
     */
    private fun postElecSpeedLimit(cl: ClassLoader, speedLimit: Int) {
        runCatching {
            val infoCls = XposedHelpers.findClass("com.ecarx.sdk.navi.model.client.SpeedLimitInfo", cl)
            val elecCls = XposedHelpers.findClass("com.ecarx.sdk.navi.model.client.SpeedLimitInfo\$ElecLimitingInfo", cl)
            val info = XposedHelpers.newInstance(infoCls)
            XposedHelpers.callMethod(info, "setMapVendor", VENDOR_BAIDU)
            val ctor = XposedHelpers.findConstructorExact(
                elecCls,
                infoCls,
                Double::class.javaPrimitiveType,
                Double::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
            )
            val elec = ctor.newInstance(info, 0.0, 0.0, 0, speedLimit)
            XposedHelpers.callMethod(info, "setElecLimitingInfo", elec)
            postBusEvent(cl, EVT_SPEED_LIMIT_CLIENT, info)
            if (!loggedElecSpeedOk) {
                loggedElecSpeedOk = true
                BridgeLogger.log(SCOPE, "postElecSpeedLimit OK speedLimit=$speedLimit")
            }
        }.onFailure {
            BridgeLogger.log(SCOPE, "postElecSpeedLimit failed: ${it.message}")
        }
    }

    private fun forwardLaneInfo(cl: ClassLoader, json: String) {
        runCatching {
            val obj = JSONObject(json)
            val lanesClass = XposedHelpers.findClass("com.ecarx.lbsnavilib.widget.entity.MapLanesInfo", cl)
            val beanClass = XposedHelpers.findClass("com.ecarx.lbsnavilib.widget.entity.MapLanesInfo\$DriveWayInfoBean", cl)
            val entity = XposedHelpers.newInstance(lanesClass, VENDOR_BAIDU)
            val enabled = obj.optBoolean("enabled", false)
            val arr = obj.optJSONArray("lanes")
            if (enabled && arr != null && arr.length() > 0) {
                val list = ArrayList<Any>(arr.length())
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val bean = XposedHelpers.newInstance(beanClass)
                    XposedHelpers.callMethod(bean, "setDrive_way_number", item.optInt("number", i + 1))
                    XposedHelpers.callMethod(bean, "setDrive_way_lane_Back_icon", item.optString("backIcon", "0"))
                    list.add(bean)
                }
                XposedHelpers.callMethod(entity, "setDrive_way_enabled", true)
                XposedHelpers.callMethod(entity, "setDrive_way_size", list.size)
                XposedHelpers.callMethod(entity, "setDrive_way_info", list)
            } else {
                XposedHelpers.callMethod(entity, "setDrive_way_enabled", false)
            }
            postBusEvent(cl, EVT_LANE_INFO, entity)
        }.onFailure {
            BridgeLogger.log(SCOPE, "forwardLaneInfo failed: ${it.message}")
        }
    }

    private fun packRequest(implObj: Any, cmd: String, reqId: String, rawParams: String): String {
        val safeParams = if (rawParams.isBlank()) "{}" else rawParams
        return runCatching {
            XposedHelpers.callMethod(implObj, "a", cmd, reqId, safeParams) as? String
        }.getOrNull().takeUnless { it.isNullOrBlank() } ?: runCatching {
            JSONObject(safeParams).apply {
                put("reqId", reqId)
                put("cmd", cmd)
                put("token", "e02-bridge-token")
            }.toString()
        }.getOrDefault("""{"reqId":"$reqId","cmd":"$cmd","token":"e02-bridge-token"}""")
    }

    private fun nextReqId(cmd: String): String = "e02_${cmd}_${reqSeq.getAndIncrement()}"

    private fun postDefaultMapEvent(cl: ClassLoader, vendor: Int) {
        postBusEvent(cl, EVT_DEFAULT_MAP, Integer.valueOf(vendor))
    }

    private fun postBusEvent(cl: ClassLoader, code: Int, payload: Any) {
        runCatching {
            val busClass = XposedHelpers.findClass("ecarx.naviservice.d.e", cl)
            val bzClass = XposedHelpers.findClass("ecarx.naviservice.map.bz", cl)
            val bus = XposedHelpers.callStaticMethod(busClass, "a")
            val event = XposedHelpers.newInstance(bzClass, code, payload)
            XposedHelpers.callMethod(bus, "a", event)
        }.onFailure {
            BridgeLogger.log(SCOPE, "postBusEvent($code) failed: ${it.message}")
        }
    }
}
