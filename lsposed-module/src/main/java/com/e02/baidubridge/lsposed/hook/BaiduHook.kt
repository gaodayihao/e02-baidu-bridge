package com.e02.baidubridge.lsposed.hook

import android.app.AndroidAppHelper
import com.e02.baidubridge.lsposed.config.BridgeConfig
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage

/**
 * Hooks installed inside com.baidu.naviauto (official unmodified APK):
 * 1. Allow trusted E02 bridge callers through LbsPackageValidator without repacking Baidu APK.
 * 2. Enable native dynamic zoom (setMapAutoLevelStatus(true)) on drawCoDriveMap (yx.c)
 *    when BridgeConfig.dynamicZoomMode == "auto".
 */
object BaiduHook {

    private val allowedPackages = setOf(
        "ecarx.naviservice",
        "com.e02.baidubridge.lsposed",
        "com.e02.baidubridge.mockhost",
    )

    fun install(lpparam: XC_LoadPackage.LoadPackageParam) {
        XposedBridge.log("${XposedEntry.TAG}: installing BaiduHook")
        hookPackageValidator(lpparam.classLoader)
        hookCoDriveAutoLevel(lpparam.classLoader)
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
                            param.result = true
                            return
                        }
                        val ctx = AndroidAppHelper.currentApplication()
                        val pkg = runCatching { ctx?.packageManager?.getNameForUid(uid) }.getOrNull()
                        if (pkg != null && allowedPackages.contains(pkg)) {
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
                            param.result = true
                        }
                    }
                },
            )

            XposedBridge.log("${XposedEntry.TAG}: hooked LbsPackageValidator")
        }.onFailure {
            XposedBridge.log("${XposedEntry.TAG}: failed to hook LbsPackageValidator: ${it.message}")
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
                            XposedBridge.log("${XposedEntry.TAG}: enabled setMapAutoLevelStatus(true) on CoDriveMap")
                        }.onFailure {
                            XposedBridge.log("${XposedEntry.TAG}: setMapAutoLevelStatus failed: ${it.message}")
                        }
                    }
                },
            )
            XposedBridge.log("${XposedEntry.TAG}: hooked yx.c\$d.onMapLoaded")
        }.onFailure {
            XposedBridge.log("${XposedEntry.TAG}: failed to hook yx.c\$d.onMapLoaded: ${it.message}")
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
