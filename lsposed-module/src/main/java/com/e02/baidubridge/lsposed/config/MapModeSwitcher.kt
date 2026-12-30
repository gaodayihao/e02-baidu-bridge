package com.e02.baidubridge.lsposed.config

import android.content.Context
import com.e02.baidubridge.core.client.BaiduLbsClient
import java.io.BufferedReader
import java.io.InputStreamReader

data class ShellResult(
    val exitCode: Int,
    val output: String,
) {
    val ok: Boolean get() = exitCode == 0
}

/**
 * Plan A mutually-exclusive map switcher executed via Magisk su.
 * Freezes the inactive map with `pm disable-user --user 0` (preserving offline data & favorites),
 * enables the active map, cold-boots Baidu FGS when entering Baidu mode, and restarts
 * ecarx.naviservice so NaviServiceUi automatically refreshes the desktop card.
 */
object MapModeSwitcher {
    const val PKG_AMAP = "com.autonavi.amapauto"
    const val PKG_BAIDU = "com.baidu.naviauto"
    const val PKG_NAVI_SERVICE = "ecarx.naviservice"

    fun execSu(command: String): ShellResult {
        return try {
            val process = ProcessBuilder("su", "-c", command)
                .redirectErrorStream(true)
                .start()
            val out = BufferedReader(InputStreamReader(process.inputStream)).use { it.readText().trim() }
            val code = process.waitFor()
            ShellResult(code, out)
        } catch (t: Throwable) {
            ShellResult(-1, "${t.javaClass.simpleName}: ${t.message}")
        }
    }

    fun checkRootAvailable(): Boolean = execSu("id").let { it.ok && it.output.contains("uid=0") }

    fun switchToBaidu(context: Context, onLog: (String) -> Unit): Boolean {
        onLog("开始切换 -> 百度地图 22.2.1 (方案 A)")
        val current = BridgeConfig.loadFromUi(context).copy(activeMap = BridgeConfig.MAP_BAIDU)
        BridgeConfig.saveFromUi(context, current, onLog)

        val steps = listOf(
            "pm disable-user --user 0 $PKG_AMAP" to "冻结原厂高德",
            "am force-stop $PKG_AMAP" to "强停原厂高德",
            "pm enable $PKG_BAIDU" to "启用百度 22.2.1",
        )
        for ((cmd, desc) in steps) {
            val res = execSu(cmd)
            onLog("$desc: exit=${res.exitCode} ${res.output}".trim())
        }

        triggerBaiduColdBoot(context, onLog)
        restartNaviService(onLog)
        onLog("已切换至百度模式，等待 NaviServiceUi 自动刷新卡片")
        return true
    }

    fun switchToAmap(context: Context, onLog: (String) -> Unit): Boolean {
        onLog("开始切回 -> 原厂高德（兜底）")
        val current = BridgeConfig.loadFromUi(context).copy(activeMap = BridgeConfig.MAP_AMAP)
        BridgeConfig.saveFromUi(context, current, onLog)

        val steps = listOf(
            "pm disable-user --user 0 $PKG_BAIDU" to "冻结百度 22.2.1",
            "am force-stop $PKG_BAIDU" to "强停百度 22.2.1",
            "pm enable $PKG_AMAP" to "启用原厂高德",
        )
        for ((cmd, desc) in steps) {
            val res = execSu(cmd)
            onLog("$desc: exit=${res.exitCode} ${res.output}".trim())
        }

        restartNaviService(onLog)
        val killBridge = execSu("pkill -f '${BridgeConfig.MODULE_PACKAGE}:bridge' 2>/dev/null || true")
        onLog("清理残留 :bridge 进程: exit=${killBridge.exitCode} ${killBridge.output}".trim())
        onLog("已切回原厂高德模式")
        return true
    }

    fun triggerBaiduColdBoot(context: Context, onLog: (String) -> Unit) {
        val started = runCatching { BaiduLbsClient.startColdBootService(context) }
        if (started.isSuccess) {
            onLog("冷启动 FGS 已拉起: ${started.getOrNull()}")
        } else {
            val res = execSu(
                "am start-foreground-service --ez extra_from_external true " +
                    "$PKG_BAIDU/${BaiduLbsClient.FGS_EXPOSE_SERVICE_CLASS}",
            )
            onLog("su 拉起冷启动 FGS: exit=${res.exitCode} ${res.output}".trim())
        }
    }

    fun restartNaviService(onLog: (String) -> Unit) {
        val res = execSu("am force-stop $PKG_NAVI_SERVICE")
        onLog("重启 $PKG_NAVI_SERVICE: exit=${res.exitCode} ${res.output}".trim())
    }
}
