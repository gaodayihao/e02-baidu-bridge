package com.e02.baidubridge.lsposed.hook

import android.app.AndroidAppHelper
import com.e02.baidubridge.lsposed.config.BridgeConfig
import com.e02.baidubridge.lsposed.config.BridgeLogger
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.util.concurrent.ConcurrentHashMap

/**
 * Hooks installed inside com.baidu.naviauto (official unmodified APK):
 * 1. Allow trusted E02 bridge callers through LbsPackageValidator without repacking Baidu APK.
 * 2. Enable native dynamic zoom (setMapAutoLevelStatus(true)) on drawCoDriveMap (yx.c)
 *    when BridgeConfig.dynamicZoomMode == "auto".
 * 3. Gate BNHudEnlargeImpl offscreen junction view creation under dual CoDrive mode.
 * 4. Disable Baidu built-in SpeechEventManager.startWakeUp so native Xiaoka voice stays responsive.
 */
object BaiduHook {

    private val allowedPackages = setOf(
        "ecarx.naviservice",
        "com.e02.baidubridge.lsposed",
        "com.e02.baidubridge.mockhost",
    )
    private val loggedAllowedCallers = ConcurrentHashMap.newKeySet<String>()
    private val loggedWakeupBlocked = ConcurrentHashMap.newKeySet<String>()

    fun install(lpparam: XC_LoadPackage.LoadPackageParam) {
        val processName = lpparam.processName
        BridgeLogger.log("BaiduHook", "installing BaiduHook in $processName")
        val isVoiceProcess = processName.endsWith(":MapVoiceProcess")
        if (!isVoiceProcess) {
            hookPackageValidator(lpparam.classLoader)
            hookCoDriveAutoLevel(lpparam.classLoader)
            hookHudEnlargeGate(lpparam.classLoader)
        }
        hookDisableBaiduWakeup(lpparam.classLoader, processName)
    }

    private fun hookPackageValidator(classLoader: ClassLoader) {
        runCatching {
            val clazz = XposedHelpers.findClass(
                "com.baidu.naviauto.imaplbs.utils.LbsPackageValidator",
                classLoader,
            )

            XposedHelpers.findAndHookMethod(
                clazz,
                "checkSignature",
                Int::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val uid = param.args[0] as Int
                        if (uid == 1000) {
                            if (loggedAllowedCallers.add("uid:1000")) {
                                BridgeLogger.log("BaiduHook", "LbsPackageValidator allowed uid=1000")
                            }
                            param.result = true
                            return
                        }
                        val ctx = AndroidAppHelper.currentApplication()
                        val pkgs = runCatching { ctx?.packageManager?.getPackagesForUid(uid) }.getOrNull().orEmpty()
                        val matchedPkg = pkgs.firstOrNull { allowedPackages.contains(it) }
                        if (matchedPkg != null) {
                            if (loggedAllowedCallers.add("uid:$matchedPkg")) {
                                BridgeLogger.log("BaiduHook", "LbsPackageValidator allowed uid=$uid ($matchedPkg)")
                            }
                            param.result = true
                        }
                    }
                },
            )

            XposedHelpers.findAndHookMethod(
                clazz,
                "checkSignature",
                String::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val pkg = param.args[0] as? String ?: return
                        if (allowedPackages.contains(pkg)) {
                            if (loggedAllowedCallers.add("pkg:$pkg")) {
                                BridgeLogger.log("BaiduHook", "LbsPackageValidator allowed pkg=$pkg")
                            }
                            param.result = true
                        }
                    }
                },
            )

            BridgeLogger.log("BaiduHook", "HOOK OK: LbsPackageValidator.checkSignature(int/String)")
        }.onFailure {
            BridgeLogger.log("BaiduHook", "HOOK FAIL: LbsPackageValidator: ${it.message}")
        }
    }

    private fun hookCoDriveAutoLevel(classLoader: ClassLoader) {
        runCatching {
            val listenerClass = XposedHelpers.findClass("yx.c\$d", classLoader)
            XposedHelpers.findAndHookMethod(
                listenerClass,
                "onMapLoaded",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val settings = BridgeConfig.readInHook()
                        if (settings.dynamicZoomMode != BridgeConfig.ZOOM_AUTO) {
                            return
                        }
                        runCatching {
                            val outer = findOuterCoDriveImpl(param.thisObject) ?: return@runCatching
                            val offscreenView = XposedHelpers.getObjectField(outer, "a") ?: return@runCatching
                            val controller = XposedHelpers.callMethod(offscreenView, "getMapViewController")
                                ?: return@runCatching
                            XposedHelpers.callMethod(controller, "setMapAutoLevelStatus", true)
                            BridgeLogger.log("BaiduHook", "enabled setMapAutoLevelStatus(true) on CoDriveMap")
                        }.onFailure {
                            BridgeLogger.log("BaiduHook", "setMapAutoLevelStatus failed: ${it.message}")
                        }
                    }
                },
            )
            BridgeLogger.log("BaiduHook", "HOOK OK: yx.c\$d.onMapLoaded")
        }.onFailure {
            BridgeLogger.log("BaiduHook", "HOOK FAIL: yx.c\$d.onMapLoaded: ${it.message}")
        }
    }

    /**
     * gy/a.java (BNHudEnlargeImpl) gates BMAOffscreenJuncExpandView creation on
     * jy.a.isHudOffscreenUsed(), which is false when using dual drawCoDriveMap without drawHUDMap.
     */
    private fun hookHudEnlargeGate(classLoader: ClassLoader) {
        runCatching {
            val hudOffscreenClass = XposedHelpers.findClass("jy.a", classLoader)
            XposedHelpers.findAndHookMethod(
                hudOffscreenClass,
                "isHudOffscreenUsed",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (BridgeConfig.isBaiduModeInHook()) {
                            param.result = true
                        }
                    }
                },
            )
            BridgeLogger.log("BaiduHook", "HOOK OK: jy.a.isHudOffscreenUsed()")
        }.onFailure {
            BridgeLogger.log("BaiduHook", "HOOK FAIL: jy.a.isHudOffscreenUsed(): ${it.message}")
        }
    }

    /**
     * Block Baidu's built-in wake-word listener (SpeechEventManager.startWakeUp) so it does not
     * hold AudioRecord / conflict with the vehicle's native Xiaoka voice assistant.
     * SpeechEventManager.startAsr is intentionally untouched so manual mic tap still works.
     */
    private fun hookDisableBaiduWakeup(classLoader: ClassLoader, processName: String) {
        runCatching {
            val speechClass = XposedHelpers.findClass(
                "com.baidu.speech.SpeechEventManager",
                classLoader,
            )
            XposedBridge.hookAllMethods(
                speechClass,
                "startWakeUp",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (BridgeConfig.isBaiduModeInHook()) {
                            if (loggedWakeupBlocked.add(processName)) {
                                BridgeLogger.log(
                                    "BaiduHook",
                                    "blocked SpeechEventManager.startWakeUp in $processName to preserve native Xiaoka voice",
                                )
                            }
                            param.result = null
                        }
                    }
                },
            )
            BridgeLogger.log("BaiduHook", "HOOK OK: SpeechEventManager.startWakeUp ($processName)")
        }.onFailure {
            BridgeLogger.log("BaiduHook", "HOOK FAIL: SpeechEventManager.startWakeUp ($processName): ${it.message}")
        }
    }

    private fun findOuterCoDriveImpl(listener: Any): Any? {
        runCatching {
            return XposedHelpers.getObjectField(listener, "this\$0")
        }
        return runCatching {
            listener.javaClass.declaredFields.firstOrNull { it.type.name == "yx.c" }?.let { field ->
                field.isAccessible = true
                field.get(listener)
            }
        }.getOrNull()
    }
}
