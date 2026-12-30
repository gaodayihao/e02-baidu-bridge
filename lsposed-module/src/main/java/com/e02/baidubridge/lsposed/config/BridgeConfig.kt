package com.e02.baidubridge.lsposed.config

import android.content.Context
import de.robv.android.xposed.XSharedPreferences
import java.io.File
import java.util.Properties

data class BridgeSettings(
    val activeMap: String = BridgeConfig.MAP_AMAP,
    val dynamicZoomMode: String = BridgeConfig.ZOOM_AUTO,
    val clusterRenderMode: String = BridgeConfig.RENDER_CODRIVE,
    val widgetRenderMode: String = BridgeConfig.RENDER_CODRIVE,
    val cruiseClusterEnabled: Boolean = false,
    val cropLogoEnabled: Boolean = true,
) {
    val isBaiduMode: Boolean
        get() = activeMap == BridgeConfig.MAP_BAIDU
}

/**
 * Shared configuration between module UI and LSPosed hooks running inside
 * ecarx.naviservice / com.baidu.naviauto.
 *
 * UI writes both SharedPreferences and world-readable /data/local/tmp/e02_baidu_bridge.conf
 * (via su + chmod 644) so hooks can always read the latest values reliably on Android 9.
 */
object BridgeConfig {
    const val MODULE_PACKAGE = "com.e02.baidubridge.lsposed"
    const val PREFS_NAME = "bridge_prefs"
    const val SHARED_FILE_PATH = "/data/local/tmp/e02_baidu_bridge.conf"

    const val KEY_ACTIVE_MAP = "active_map"
    const val KEY_DYNAMIC_ZOOM_MODE = "dynamic_zoom_mode"
    const val KEY_CLUSTER_RENDER_MODE = "cluster_render_mode"
    const val KEY_WIDGET_RENDER_MODE = "widget_render_mode"
    const val KEY_CRUISE_CLUSTER = "cruise_cluster_enabled"
    const val KEY_CROP_LOGO = "crop_logo_enabled"

    const val MAP_AMAP = "amap"
    const val MAP_BAIDU = "baidu"

    const val ZOOM_AUTO = "auto"
    const val ZOOM_FOLLOW_MAIN = "follow_main"
    const val ZOOM_FIXED = "fixed"

    const val RENDER_CODRIVE = "codrive"
    const val RENDER_HUD = "hud"

    @Suppress("DEPRECATION")
    fun loadFromUi(context: Context): BridgeSettings {
        val sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return BridgeSettings(
            activeMap = sp.getString(KEY_ACTIVE_MAP, MAP_AMAP) ?: MAP_AMAP,
            dynamicZoomMode = sp.getString(KEY_DYNAMIC_ZOOM_MODE, ZOOM_AUTO) ?: ZOOM_AUTO,
            clusterRenderMode = sp.getString(KEY_CLUSTER_RENDER_MODE, RENDER_CODRIVE) ?: RENDER_CODRIVE,
            widgetRenderMode = sp.getString(KEY_WIDGET_RENDER_MODE, RENDER_CODRIVE) ?: RENDER_CODRIVE,
            cruiseClusterEnabled = sp.getBoolean(KEY_CRUISE_CLUSTER, false),
            cropLogoEnabled = sp.getBoolean(KEY_CROP_LOGO, true),
        )
    }

    fun saveFromUi(context: Context, settings: BridgeSettings, onLog: ((String) -> Unit)? = null) {
        val sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        sp.edit()
            .putString(KEY_ACTIVE_MAP, settings.activeMap)
            .putString(KEY_DYNAMIC_ZOOM_MODE, settings.dynamicZoomMode)
            .putString(KEY_CLUSTER_RENDER_MODE, settings.clusterRenderMode)
            .putString(KEY_WIDGET_RENDER_MODE, settings.widgetRenderMode)
            .putBoolean(KEY_CRUISE_CLUSTER, settings.cruiseClusterEnabled)
            .putBoolean(KEY_CROP_LOGO, settings.cropLogoEnabled)
            .apply()
        syncWorldReadableFile(settings, onLog)
    }

    fun syncWorldReadableFile(settings: BridgeSettings, onLog: ((String) -> Unit)? = null) {
        val content = buildString {
            appendLine("$KEY_ACTIVE_MAP=${settings.activeMap}")
            appendLine("$KEY_DYNAMIC_ZOOM_MODE=${settings.dynamicZoomMode}")
            appendLine("$KEY_CLUSTER_RENDER_MODE=${settings.clusterRenderMode}")
            appendLine("$KEY_WIDGET_RENDER_MODE=${settings.widgetRenderMode}")
            appendLine("$KEY_CRUISE_CLUSTER=${settings.cruiseClusterEnabled}")
            appendLine("$KEY_CROP_LOGO=${settings.cropLogoEnabled}")
        }
        val escaped = content.trimEnd().replace("\n", "\\n")
        val cmd = "printf '%b\\n' '$escaped' > $SHARED_FILE_PATH && chmod 644 $SHARED_FILE_PATH"
        val res = MapModeSwitcher.execSu(cmd)
        if (!res.ok) {
            onLog?.invoke("写入共享配置失败(exit=${res.exitCode}): ${res.output}")
        }
    }

    /**
     * Safe to invoke from inside hooked processes (ecarx.naviservice / com.baidu.naviauto).
     */
    fun readInHook(): BridgeSettings {
        runCatching {
            val file = File(SHARED_FILE_PATH)
            if (file.canRead()) {
                val props = Properties()
                file.inputStream().use { props.load(it) }
                return BridgeSettings(
                    activeMap = props.getProperty(KEY_ACTIVE_MAP, MAP_AMAP),
                    dynamicZoomMode = props.getProperty(KEY_DYNAMIC_ZOOM_MODE, ZOOM_AUTO),
                    clusterRenderMode = props.getProperty(KEY_CLUSTER_RENDER_MODE, RENDER_CODRIVE),
                    widgetRenderMode = props.getProperty(KEY_WIDGET_RENDER_MODE, RENDER_CODRIVE),
                    cruiseClusterEnabled = props.getProperty(KEY_CRUISE_CLUSTER, "false").toBoolean(),
                    cropLogoEnabled = props.getProperty(KEY_CROP_LOGO, "true").toBoolean(),
                )
            }
        }
        runCatching {
            val xsp = XSharedPreferences(MODULE_PACKAGE, PREFS_NAME)
            xsp.reload()
            return BridgeSettings(
                activeMap = xsp.getString(KEY_ACTIVE_MAP, MAP_AMAP) ?: MAP_AMAP,
                dynamicZoomMode = xsp.getString(KEY_DYNAMIC_ZOOM_MODE, ZOOM_AUTO) ?: ZOOM_AUTO,
                clusterRenderMode = xsp.getString(KEY_CLUSTER_RENDER_MODE, RENDER_CODRIVE) ?: RENDER_CODRIVE,
                widgetRenderMode = xsp.getString(KEY_WIDGET_RENDER_MODE, RENDER_CODRIVE) ?: RENDER_CODRIVE,
                cruiseClusterEnabled = xsp.getBoolean(KEY_CRUISE_CLUSTER, false),
                cropLogoEnabled = xsp.getBoolean(KEY_CROP_LOGO, true),
            )
        }
        return BridgeSettings()
    }

    fun isBaiduModeInHook(): Boolean = readInHook().isBaiduMode

    /**
     * Safe to invoke from the dedicated :bridge process.
     * Always reads the shared world-readable conf file directly (never MODE_PRIVATE SharedPreferences
     * or XSharedPreferences, which are invalid/stale in :bridge).
     * Falls back to Baidu mode when running on an emulator without the conf file.
     */
    @Suppress("UNUSED_PARAMETER")
    fun readInBridge(context: Context): BridgeSettings {
        runCatching {
            val file = File(SHARED_FILE_PATH)
            if (file.canRead()) {
                val props = Properties()
                file.inputStream().use { props.load(it) }
                return BridgeSettings(
                    activeMap = props.getProperty(KEY_ACTIVE_MAP, MAP_BAIDU),
                    dynamicZoomMode = props.getProperty(KEY_DYNAMIC_ZOOM_MODE, ZOOM_AUTO),
                    clusterRenderMode = props.getProperty(KEY_CLUSTER_RENDER_MODE, RENDER_CODRIVE),
                    widgetRenderMode = props.getProperty(KEY_WIDGET_RENDER_MODE, RENDER_CODRIVE),
                    cruiseClusterEnabled = props.getProperty(KEY_CRUISE_CLUSTER, "false").toBoolean(),
                    cropLogoEnabled = props.getProperty(KEY_CROP_LOGO, "true").toBoolean(),
                )
            }
        }
        return BridgeSettings(activeMap = MAP_BAIDU)
    }
}
