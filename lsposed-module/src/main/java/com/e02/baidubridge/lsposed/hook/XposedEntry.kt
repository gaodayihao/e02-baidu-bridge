package com.e02.baidubridge.lsposed.hook

import com.e02.baidubridge.lsposed.BuildConfig
import com.e02.baidubridge.lsposed.config.BridgeConfig
import com.e02.baidubridge.lsposed.config.BridgeLogger
import com.e02.baidubridge.lsposed.config.MapModeSwitcher
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodReplacement
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage

class XposedEntry : IXposedHookLoadPackage {

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        when (lpparam.packageName) {
            BridgeConfig.MODULE_PACKAGE -> {
                runCatching {
                    XposedHelpers.findAndHookMethod(
                        "com.e02.baidubridge.lsposed.MainActivity",
                        lpparam.classLoader,
                        "isModuleActive",
                        XC_MethodReplacement.returnConstant(true),
                    )
                    BridgeLogger.log("Entry", "HOOK OK: self-hook active for ${lpparam.packageName} $BUILD_INFO")
                }.onFailure {
                    BridgeLogger.log("Entry", "HOOK FAIL: self-hook failed: ${it.message}")
                }
            }

            MapModeSwitcher.PKG_BAIDU -> {
                BridgeLogger.log("Entry", "loading BaiduHook $BUILD_INFO")
                BaiduHook.install(lpparam)
            }

            MapModeSwitcher.PKG_NAVI_SERVICE -> {
                BridgeLogger.log("Entry", "loading XsfNaviHook $BUILD_INFO")
                XsfNaviHook.install(lpparam)
            }
        }
    }

    companion object {
        const val TAG = "E02BaiduBridge"
        const val BUILD_INFO = "v${BuildConfig.VERSION_NAME} (${BuildConfig.BUILD_GIT_HASH} · ${BuildConfig.BUILD_TIME})"
    }
}
