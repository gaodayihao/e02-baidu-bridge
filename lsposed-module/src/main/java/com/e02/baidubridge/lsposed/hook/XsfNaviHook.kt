package com.e02.baidubridge.lsposed.hook

import android.content.Context
import com.e02.baidubridge.lsposed.config.BridgeConfig
import com.e02.baidubridge.lsposed.config.BridgeLogger
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage

/**
 * Hooks installed inside ecarx.naviservice (XSFNaviService).
 * All overrides check BridgeConfig.isBaiduModeInHook() so switching back to AMap restores
 * 100% original factory behavior cleanly.
 */
object XsfNaviHook {

    @Volatile
    private var controller: BaiduBridgeController? = null

    fun install(lpparam: XC_LoadPackage.LoadPackageParam) {
        val settings = BridgeConfig.readInHook()
        BridgeLogger.log("XsfHook", "installing XsfNaviHook (mode=${settings.activeMap}, zoom=${settings.dynamicZoomMode})")
        val cl = lpparam.classLoader
        hookDefaultMapMonitors(cl)
        hookMapManager(cl)
        hookBaiduMapProxy(cl)
    }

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
                            BridgeLogger.log("XsfHook", "DefaultMapMonitor(k) ready -> force vendor=1")
                            postDefaultMapEvent(cl, 1)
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
                            BridgeLogger.log("XsfHook", "DefaultMapMonitor(j) intercepted map=${param.args[1]} -> force vendor=1")
                            postDefaultMapEvent(cl, 1)
                            param.result = null
                        }
                    }
                },
            )
            BridgeLogger.log("XsfHook", "HOOK OK: DefaultMapMonitor (j/k)")
        }.onFailure {
            BridgeLogger.log("XsfHook", "HOOK FAIL: DefaultMapMonitor: ${it.message}")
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
                        XposedHelpers.setIntField(param.thisObject, "g", 1)
                    }
                },
            )
            XposedHelpers.findAndHookMethod(
                cfClass,
                "c",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (BridgeConfig.isBaiduModeInHook()) {
                            param.result = 1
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
                        val ce = XposedHelpers.callMethod(param.thisObject, "a", 1)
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
                        val ce = XposedHelpers.callMethod(param.thisObject, "a", 1)
                        if (ce != null) param.result = ce
                    }
                },
            )
            BridgeLogger.log("XsfHook", "HOOK OK: MapManager (cf)")
        }.onFailure {
            BridgeLogger.log("XsfHook", "HOOK FAIL: MapManager (cf): ${it.message}")
        }
    }

    private fun hookBaiduMapProxy(cl: ClassLoader) {
        runCatching {
            val gClass = XposedHelpers.findClass("ecarx.naviservice.map.baidu.g", cl)
            val naviBaseModelClass = XposedHelpers.findClass("com.ecarx.sdk.navi.model.base.NaviBaseModel", cl)
            val observerClass = XposedHelpers.findClass("io.reactivex.d", cl)

            XposedHelpers.findAndHookMethod(
                gClass,
                "s",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!BridgeConfig.isBaiduModeInHook()) return
                        val existing = controller
                        if (existing != null && (existing.isConnected || existing.isStarting)) {
                            param.result = null
                            return
                        }
                        val ctx = runCatching {
                            XposedHelpers.getObjectField(param.thisObject, "f") as? Context
                        }.getOrNull() ?: return
                        existing?.destroy()
                        controller = BaiduBridgeController(ctx.applicationContext, cl, param.thisObject).also {
                            it.start()
                        }
                        param.result = null
                    }
                },
            )

            XposedHelpers.findAndHookMethod(
                gClass,
                "f",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!BridgeConfig.isBaiduModeInHook()) return
                        controller?.destroy()
                        controller = null
                        param.result = null
                    }
                },
            )

            XposedHelpers.findAndHookMethod(
                gClass,
                "k",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!BridgeConfig.isBaiduModeInHook()) return
                        controller?.stopNavi()
                        param.result = null
                    }
                },
            )

            XposedHelpers.findAndHookMethod(
                gClass,
                "i",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!BridgeConfig.isBaiduModeInHook()) return
                        controller?.goHome()
                        param.result = null
                    }
                },
            )

            XposedHelpers.findAndHookMethod(
                gClass,
                "j",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!BridgeConfig.isBaiduModeInHook()) return
                        controller?.goCompany()
                        param.result = null
                    }
                },
            )

            XposedHelpers.findAndHookMethod(
                gClass,
                "l",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!BridgeConfig.isBaiduModeInHook()) return
                        controller?.openMap()
                        param.result = null
                    }
                },
            )

            XposedHelpers.findAndHookMethod(
                gClass,
                "f",
                naviBaseModelClass,
                observerClass,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!BridgeConfig.isBaiduModeInHook()) return
                        val ctrl = controller ?: return
                        ctrl.handleKeywordSearch(param.thisObject, param.args[0], param.args[1])
                        param.result = null
                    }
                },
            )

            XposedHelpers.findAndHookMethod(
                gClass,
                "e",
                naviBaseModelClass,
                observerClass,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!BridgeConfig.isBaiduModeInHook()) return
                        val ctrl = controller ?: return
                        ctrl.handleRoutePlan(param.thisObject, param.args[0], param.args[1])
                        param.result = null
                    }
                },
            )

            // BaiduMapProxy.g(NaviBaseModel) returns a(new ai(this, model, model)); execution lives in ai.run()
            val aiClass = XposedHelpers.findClass("ecarx.naviservice.map.baidu.ai", cl)
            XposedHelpers.findAndHookMethod(
                aiClass,
                "run",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!BridgeConfig.isBaiduModeInHook()) return
                        val ctrl = controller ?: return
                        val (requestModel, proxy, observer) = extractByTaskFields(param.thisObject, gClass, cl, "ai")
                            ?: run {
                                param.result = null
                                return
                            }
                        ctrl.handleViaModify(proxy, requestModel, observer)
                        param.result = null
                    }
                },
            )

            // BaiduMapProxy.i(NaviBaseModel, io.reactivex.d) handles UserGetFavoritePois (home/company check)
            XposedHelpers.findAndHookMethod(
                gClass,
                "i",
                naviBaseModelClass,
                observerClass,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!BridgeConfig.isBaiduModeInHook()) return
                        val ctrl = controller ?: return
                        ctrl.handleGetFavoritePois(param.thisObject, param.args[0], param.args[1])
                        param.result = null
                    }
                },
            )

            // BaiduMapProxy.h(NaviBaseModel) returns a(new u(this, model, model)) for NaviSpecialPoi
            val uClass = XposedHelpers.findClass("ecarx.naviservice.map.baidu.u", cl)
            XposedHelpers.findAndHookMethod(
                uClass,
                "run",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!BridgeConfig.isBaiduModeInHook()) return
                        val ctrl = controller ?: return
                        val (requestModel, proxy, observer) = extractByTaskFields(param.thisObject, gClass, cl, "u")
                            ?: run {
                                param.result = null
                                return
                            }
                        ctrl.handleSpecialPoiNavi(proxy, requestModel, observer)
                        param.result = null
                    }
                },
            )

            // Voice cancelNavi: BaiduMapProxy.o(NaviBaseModel) -> m.run()
            val mClass = XposedHelpers.findClass("ecarx.naviservice.map.baidu.m", cl)
            XposedHelpers.findAndHookMethod(
                mClass,
                "run",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!BridgeConfig.isBaiduModeInHook()) return
                        val ctrl = controller ?: return
                        val (requestModel, proxy, observer) = extractByTaskFields(param.thisObject, gClass, cl, "m")
                            ?: run {
                                param.result = null
                                return
                            }
                        ctrl.handleCancelNavi(proxy, requestModel, observer)
                        param.result = null
                    }
                },
            )

            // Voice backToMap / openMap: BaiduMapProxy.t(NaviBaseModel) -> k.run()
            val kRunClass = XposedHelpers.findClass("ecarx.naviservice.map.baidu.k", cl)
            XposedHelpers.findAndHookMethod(
                kRunClass,
                "run",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!BridgeConfig.isBaiduModeInHook()) return
                        val ctrl = controller ?: return
                        val (requestModel, proxy, observer) = extractByTaskFields(param.thisObject, gClass, cl, "k")
                            ?: run {
                                param.result = null
                                return
                            }
                        ctrl.handleBackToMap(proxy, requestModel, observer)
                        param.result = null
                    }
                },
            )

            // Voice searchAround: BaiduMapProxy.g(NaviBaseModel, io.reactivex.d)
            XposedHelpers.findAndHookMethod(
                gClass,
                "g",
                naviBaseModelClass,
                observerClass,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!BridgeConfig.isBaiduModeInHook()) return
                        val ctrl = controller ?: return
                        ctrl.handleSearchAround(param.thisObject, param.args[0], param.args[1])
                        param.result = null
                    }
                },
            )

            // Background lifecycle methods that touch legacy f4651a (null under Baidu 22.2.1 hook)
            XposedHelpers.findAndHookMethod(
                gClass,
                "b",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!BridgeConfig.isBaiduModeInHook()) return
                        controller?.requestNaviState()
                        param.result = null
                    }
                },
            )
            XposedHelpers.findAndHookMethod(
                gClass,
                "m",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!BridgeConfig.isBaiduModeInHook()) return
                        controller?.backToBackground()
                        param.result = null
                    }
                },
            )
            XposedHelpers.findAndHookMethod(
                gClass,
                "n",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!BridgeConfig.isBaiduModeInHook()) return
                        controller?.openDestinationSearch()
                        param.result = null
                    }
                },
            )
            for (noopMethod in listOf("c", "q", "r")) {
                XposedHelpers.findAndHookMethod(
                    gClass,
                    noopMethod,
                    object : XC_MethodHook() {
                        override fun beforeHookedMethod(param: MethodHookParam) {
                            if (!BridgeConfig.isBaiduModeInHook()) return
                            param.result = null
                        }
                    },
                )
            }

            // bh.x() & bh.y() are final, so hook on bh and filter instance type == BaiduMapProxy (g)
            val bhClass = XposedHelpers.findClass("ecarx.naviservice.map.bh", cl)
            XposedHelpers.findAndHookMethod(
                bhClass,
                "x",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!BridgeConfig.isBaiduModeInHook()) return
                        if (gClass.isInstance(param.thisObject)) {
                            param.result = controller?.isConnected == true
                        }
                    }
                },
            )
            XposedHelpers.findAndHookMethod(
                bhClass,
                "y",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!BridgeConfig.isBaiduModeInHook()) return
                        if (gClass.isInstance(param.thisObject)) {
                            param.result = controller?.isConnected == true
                        }
                    }
                },
            )

            BridgeLogger.log(
                "XsfHook",
                "HOOK OK: BaiduMapProxy (g.s/f/k/i/j/l/b/m/c/n/q/r, f/e/g/i(m,d)), ai/u/m/k.run(), bh.x() & bh.y()",
            )
        }.onFailure {
            BridgeLogger.log("XsfHook", "HOOK FAIL: BaiduMapProxy: ${it.message}")
        }
    }

    /**
     * Extracts (requestModel, proxy, observer) from obfuscated ecarx.naviservice.map.by subclasses
     * (ai, u, m, k). Real bytecode uses field names "a"/"b" (JADX renames them to f46xxa/f46xxb).
     */
    private fun extractByTaskFields(
        task: Any,
        gClass: Class<*>,
        cl: ClassLoader,
        tag: String,
    ): Triple<Any, Any, Any>? {
        val baseModelClass = runCatching {
            XposedHelpers.findClass("com.ecarx.sdk.navi.model.base.NaviBaseModel", cl)
        }.getOrNull()

        val requestModel = runCatching { XposedHelpers.getObjectField(task, "a") }.getOrNull()
            ?: task.javaClass.declaredFields.firstOrNull { field ->
                val matchesType = baseModelClass != null && baseModelClass.isAssignableFrom(field.type)
                if (matchesType) {
                    field.isAccessible = true
                    field.get(task) != null
                } else {
                    false
                }
            }?.let { it.get(task) }
            ?: task.javaClass.declaredFields.firstOrNull { field ->
                if (gClass.isAssignableFrom(field.type)) return@firstOrNull false
                field.isAccessible = true
                field.get(task) != null
            }?.let { it.get(task) }

        val proxy = runCatching { XposedHelpers.getObjectField(task, "b") }.getOrNull()
            ?.takeIf { gClass.isInstance(it) }
            ?: task.javaClass.declaredFields.firstOrNull { field ->
                gClass.isAssignableFrom(field.type)
            }?.let { field ->
                field.isAccessible = true
                field.get(task)
            }

        val observer = runCatching { XposedHelpers.callMethod(task, "b") }.getOrNull()

        if (requestModel == null || proxy == null || observer == null) {
            BridgeLogger.log(
                "XsfHook",
                "extractByTaskFields[$tag] missing: req=${requestModel != null} proxy=${proxy != null} obs=${observer != null}",
            )
            return null
        }
        return Triple(requestModel, proxy, observer)
    }

    private fun postDefaultMapEvent(cl: ClassLoader, vendor: Int) {
        runCatching {
            val busClass = XposedHelpers.findClass("ecarx.naviservice.d.e", cl)
            val bzClass = XposedHelpers.findClass("ecarx.naviservice.map.bz", cl)
            val bus = XposedHelpers.callStaticMethod(busClass, "a")
            val event = XposedHelpers.newInstance(bzClass, 2104, Integer.valueOf(vendor))
            XposedHelpers.callMethod(bus, "a", event)
        }
    }
}
