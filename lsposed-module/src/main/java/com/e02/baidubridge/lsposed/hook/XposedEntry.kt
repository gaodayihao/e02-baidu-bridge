package com.e02.baidubridge.lsposed.hook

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
                    BridgeLogger.log("Entry", "HOOK OK: self-hook active for ${lpparam.packageName}")
                }.onFailure {
                    BridgeLogger.log("Entry", "HOOK FAIL: self-hook failed: ${it.message}")
                }
            }

            MapModeSwitcher.PKG_BAIDU -> BaiduHook.install(lpparam)
            MapModeSwitcher.PKG_NAVI_SERVICE -> XsfNaviHook.install(lpparam)
        }
    }

    companion object {
        const val TAG = "E02BaiduBridge"
    }
}
