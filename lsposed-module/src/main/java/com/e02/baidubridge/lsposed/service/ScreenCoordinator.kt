package com.e02.baidubridge.lsposed.service

import android.content.Context
import android.os.Handler
import android.view.Surface
import com.baidu.naviauto.imaplbs.bean.CoDriveMapConfig
import com.baidu.naviauto.imaplbs.bean.HudMapConfig
import com.e02.baidubridge.core.client.BaiduOffscreenMapClient
import com.e02.baidubridge.lsposed.config.BridgeConfig
import java.util.concurrent.ConcurrentHashMap

/**
 * Single owner of Baidu 22.2.1 MapAidlService inside the :bridge process.
 * Accepts zero-copy Surface Binder handles from XSFNaviService / MockHost / Presentation,
 * replays desired attachments after reconnect, and enforces cold-start preset re-application.
 */
class ScreenCoordinator(
    private val context: Context,
    private val mainHandler: Handler,
    private val logger: (String) -> Unit = {},
) {
    private enum class MapMode { CODRIVE, HUD }

    private data class MapSlot(
        val tag: String,
        val mode: MapMode,
        val surface: Surface,
        val width: Int,
        val height: Int,
        val customDpi: Int = 0,
        val fpsHome: Int = 10,
        val fpsNavi: Int = 20,
        val offsetX: Double = 0.0,
        val offsetY: Double = 0.0,
        val mapLevel: Float = 16.0f,
    )

    private data class EnlargeSlot(
        val tag: String,
        val surface: Surface,
        val width: Int,
        val height: Int,
        val backgroundColorInt: Int,
    )

    private data class PresetSpec(
        val viewMode: Int,
        val offsetX: Double,
        val offsetY: Double,
        val mapLevel: Float,
    )

    private val mapClient = BaiduOffscreenMapClient(context)
    private val mapSlots = ConcurrentHashMap<String, MapSlot>()
    private val enlargeSlots = ConcurrentHashMap<String, EnlargeSlot>()
    private val pendingPresets = ConcurrentHashMap<String, PresetSpec>()
    private val delayedRunnables = ConcurrentHashMap<String, Runnable>()

    @Volatile
    private var isConnecting = false

    val isConnected: Boolean
        get() = mapClient.isConnected

    init {
        mapClient.setCallback(object : BaiduOffscreenMapClient.Callback {
            override fun onConnected() {
                isConnecting = false
                logger("MapAidlService connected; replaying ${mapSlots.size} map + ${enlargeSlots.size} enlarge slots")
                replayAllSlots()
            }

            override fun onDisconnected() {
                isConnecting = false
                logger("MapAidlService disconnected")
            }
        })
    }

    fun ensureConnected() {
        val settings = BridgeConfig.readInBridge(context)
        if (!settings.isBaiduMode) {
            logger("ensureConnected skipped: activeMap=${settings.activeMap}")
            return
        }
        if (mapClient.isConnected || isConnecting) return
        isConnecting = true
        val bound = runCatching { mapClient.bind() }.getOrElse {
            logger("mapClient.bind() exception: ${it.message}")
            false
        }
        if (!bound) isConnecting = false
        logger("mapClient.bind() => $bound")
    }

    fun attachCoDriveSurface(
        surfaceTag: String,
        surface: Surface?,
        width: Int,
        height: Int,
        customDpi: Int,
        fpsHome: Int,
        fpsNavi: Int,
    ) {
        if (surface == null || !surface.isValid || width <= 0 || height <= 0) {
            logger("attachCoDriveSurface($surfaceTag) ignored: valid=${surface?.isValid} ${width}x$height")
            return
        }
        val prev = mapSlots[surfaceTag]
        if (prev != null && prev.mode == MapMode.HUD) {
            destroyRemoteSlot(prev)
        }
        val slot = MapSlot(
            tag = surfaceTag,
            mode = MapMode.CODRIVE,
            surface = surface,
            width = width,
            height = height,
            customDpi = customDpi,
            fpsHome = fpsHome,
            fpsNavi = fpsNavi,
        )
        mapSlots[surfaceTag] = slot
        ensureConnected()
        if (mapClient.isConnected) {
            renderSlot(slot)
        }
    }

    fun attachHudSurface(
        surfaceTag: String,
        surface: Surface?,
        width: Int,
        height: Int,
        offsetX: Double,
        offsetY: Double,
        mapLevel: Float,
    ) {
        if (surface == null || !surface.isValid || width <= 0 || height <= 0) {
            logger("attachHudSurface($surfaceTag) ignored: valid=${surface?.isValid} ${width}x$height")
            return
        }
        val prev = mapSlots[surfaceTag]
        if (prev != null && prev.mode == MapMode.CODRIVE) {
            destroyRemoteSlot(prev)
        }
        val slot = MapSlot(
            tag = surfaceTag,
            mode = MapMode.HUD,
            surface = surface,
            width = width,
            height = height,
            offsetX = offsetX,
            offsetY = offsetY,
            mapLevel = mapLevel,
        )
        mapSlots[surfaceTag] = slot
        ensureConnected()
        if (mapClient.isConnected) {
            renderSlot(slot)
        }
    }

    fun notifySurfaceChanged(surfaceTag: String, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val existing = mapSlots[surfaceTag] ?: return
        val updated = existing.copy(width = width, height = height)
        mapSlots[surfaceTag] = updated
        if (!mapClient.isConnected) return
        runCatching {
            when (updated.mode) {
                MapMode.CODRIVE -> mapClient.notifyCoDriveMapSurfaceChange(surfaceTag, width, height)
                MapMode.HUD -> mapClient.notifyHUDMapSurfaceChange(surfaceTag, width, height)
            }
            logger("notifySurfaceChanged($surfaceTag, ${width}x$height)")
        }.onFailure {
            logger("notifySurfaceChanged($surfaceTag) failed: ${it.message}")
        }
    }

    fun detachSurface(surfaceTag: String) {
        cancelPresetRetry(surfaceTag)
        pendingPresets.remove(surfaceTag)
        val removed = mapSlots.remove(surfaceTag) ?: return
        destroyRemoteSlot(removed)
    }

    fun pauseSurface(surfaceTag: String) {
        if (!mapClient.isConnected) return
        runCatching {
            mapClient.pauseCoDriveMap(surfaceTag)
            logger("pauseCoDriveMap($surfaceTag)")
        }.onFailure {
            logger("pauseCoDriveMap($surfaceTag) failed: ${it.message}")
        }
    }

    fun resumeSurface(surfaceTag: String) {
        if (!mapClient.isConnected) return
        runCatching {
            mapClient.resumeCoDriveMap(surfaceTag)
            logger("resumeCoDriveMap($surfaceTag)")
        }.onFailure {
            logger("resumeCoDriveMap($surfaceTag) failed: ${it.message}")
        }
    }

    fun attachEnlargeSurface(
        surfaceTag: String,
        surface: Surface?,
        width: Int,
        height: Int,
        backgroundColorInt: Int,
    ) {
        if (surface == null || !surface.isValid || width <= 0 || height <= 0) {
            logger("attachEnlargeSurface($surfaceTag) ignored: valid=${surface?.isValid} ${width}x$height")
            return
        }
        val slot = EnlargeSlot(surfaceTag, surface, width, height, backgroundColorInt)
        enlargeSlots[surfaceTag] = slot
        ensureConnected()
        if (mapClient.isConnected) {
            renderEnlargeSlot(slot)
        }
    }

    fun detachEnlargeSurface(surfaceTag: String) {
        enlargeSlots.remove(surfaceTag) ?: return
        if (!mapClient.isConnected) return
        runCatching {
            mapClient.destoryHUDEnlarge(surfaceTag)
            logger("destoryHUDEnlarge($surfaceTag)")
        }.onFailure {
            logger("destoryHUDEnlarge($surfaceTag) failed: ${it.message}")
        }
    }

    fun applyCoDrivePreset(
        surfaceTag: String,
        viewMode: Int,
        offsetX: Double,
        offsetY: Double,
        mapLevel: Float,
    ) {
        val spec = PresetSpec(viewMode, offsetX, offsetY, mapLevel)
        pendingPresets[surfaceTag] = spec
        if (!mapClient.isConnected) return
        applyPresetNow(surfaceTag, spec)
        // Re-apply after onMapLoaded to avoid yx/c.java silently dropping early calls.
        cancelPresetRetry(surfaceTag)
        val runnable = Runnable {
            delayedRunnables.remove(surfaceTag)
            val current = pendingPresets[surfaceTag] ?: return@Runnable
            if (mapClient.isConnected && mapSlots[surfaceTag]?.mode == MapMode.CODRIVE) {
                applyPresetNow(surfaceTag, current)
            }
        }
        delayedRunnables[surfaceTag] = runnable
        mainHandler.postDelayed(runnable, PRESET_RETRY_DELAY_MS)
    }

    fun zoomSurface(surfaceTag: String, zoomIn: Boolean) {
        if (!mapClient.isConnected) return
        runCatching {
            if (zoomIn) mapClient.coDriveZoomIn(surfaceTag) else mapClient.coDriveZoomOut(surfaceTag)
            logger("zoomSurface($surfaceTag, zoomIn=$zoomIn)")
        }.onFailure {
            logger("zoomSurface($surfaceTag) failed: ${it.message}")
        }
    }

    fun destroyAllSurfaces() {
        delayedRunnables.values.forEach { mainHandler.removeCallbacks(it) }
        delayedRunnables.clear()
        pendingPresets.clear()
        mapSlots.keys.toList().forEach { tag ->
            mapSlots.remove(tag)?.let { destroyRemoteSlot(it) }
        }
        enlargeSlots.keys.toList().forEach { tag ->
            enlargeSlots.remove(tag)
            if (mapClient.isConnected) {
                runCatching { mapClient.destoryHUDEnlarge(tag) }
            }
        }
        logger("destroyAllSurfaces done")
    }

    fun destroy() {
        destroyAllSurfaces()
        runCatching { mapClient.unbind() }
        isConnecting = false
        logger("ScreenCoordinator destroyed")
    }

    private fun replayAllSlots() {
        mapSlots.values.forEach { renderSlot(it) }
        enlargeSlots.values.forEach { renderEnlargeSlot(it) }
    }

    private fun renderSlot(slot: MapSlot) {
        if (!slot.surface.isValid) return
        runCatching {
            when (slot.mode) {
                MapMode.CODRIVE -> {
                    val config = CoDriveMapConfig.newBuilder()
                        .setWidth(slot.width)
                        .setHeight(slot.height)
                        .setCustomDpi(slot.customDpi)
                        .setFpsHome(slot.fpsHome)
                        .setFpsNavi(slot.fpsNavi)
                        .build()
                    mapClient.drawCoDriveMap(slot.tag, slot.surface, config)
                    logger("drawCoDriveMap(${slot.tag}, ${slot.width}x${slot.height}, dpi=${slot.customDpi})")
                    pendingPresets[slot.tag]?.let { applyCoDrivePreset(slot.tag, it.viewMode, it.offsetX, it.offsetY, it.mapLevel) }
                }
                MapMode.HUD -> {
                    val config = HudMapConfig.newBuilder()
                        .setWidth(slot.width)
                        .setHeight(slot.height)
                        .setOffsetX(slot.offsetX)
                        .setOffsetY(slot.offsetY)
                        .setMapLevel(slot.mapLevel)
                        .build()
                    mapClient.drawHUDMap(slot.tag, slot.surface, config)
                    logger("drawHUDMap(${slot.tag}, ${slot.width}x${slot.height}, off=(${slot.offsetX},${slot.offsetY}))")
                }
            }
        }.onFailure {
            logger("renderSlot(${slot.tag}, ${slot.mode}) failed: ${it.message}")
        }
    }

    private fun renderEnlargeSlot(slot: EnlargeSlot) {
        if (!slot.surface.isValid) return
        runCatching {
            mapClient.drawHUDEnlarge(slot.tag, slot.surface, slot.width, slot.height, slot.backgroundColorInt)
            logger("drawHUDEnlarge(${slot.tag}, ${slot.width}x${slot.height})")
        }.onFailure {
            logger("drawHUDEnlarge(${slot.tag}) failed: ${it.message}")
        }
    }

    private fun destroyRemoteSlot(slot: MapSlot) {
        if (!mapClient.isConnected) return
        runCatching {
            when (slot.mode) {
                MapMode.CODRIVE -> mapClient.destroyCoDriveMap(slot.tag)
                MapMode.HUD -> mapClient.destroyHUDMap(slot.tag)
            }
            logger("destroy(${slot.tag}, ${slot.mode})")
        }.onFailure {
            logger("destroy(${slot.tag}, ${slot.mode}) failed: ${it.message}")
        }
    }

    private fun applyPresetNow(surfaceTag: String, spec: PresetSpec) {
        runCatching {
            mapClient.coDriveSetMapViewMode(surfaceTag, spec.viewMode)
            if (spec.mapLevel > 0f) {
                mapClient.coDriveSetMapLevel(surfaceTag, spec.mapLevel, false)
            }
            mapClient.coDriveSetMapOffset(surfaceTag, spec.offsetX, spec.offsetY, false)
            mapClient.coDriveEnableFollowingCar(surfaceTag)
            logger("preset($surfaceTag, mode=${spec.viewMode}, off=(${spec.offsetX},${spec.offsetY}), lv=${spec.mapLevel})")
        }.onFailure {
            logger("preset($surfaceTag) failed: ${it.message}")
        }
    }

    private fun cancelPresetRetry(surfaceTag: String) {
        delayedRunnables.remove(surfaceTag)?.let { mainHandler.removeCallbacks(it) }
    }

    companion object {
        private const val PRESET_RETRY_DELAY_MS = 1_200L
    }
}
