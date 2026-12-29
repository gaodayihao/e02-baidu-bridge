package com.e02.baidubridge.core.client

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.util.Log
import android.view.Surface
import com.baidu.naviauto.imaplbs.ICoDriveMapAidlApi
import com.baidu.naviauto.imaplbs.IMapAidlService
import com.baidu.naviauto.imaplbs.bean.CoDriveMapConfig
import com.baidu.naviauto.imaplbs.bean.HudMapConfig

/**
 * Binder client for Baidu Map Auto 22.2.1 MapAidlService (IMapAidlService).
 * Intentionally does NOT expose drawMutiScreenMap / drawMutiScreenMapOnEnter,
 * which are empty stubs (guaranteed black screen) in 22.2.1 x320001.
 */
class BaiduOffscreenMapClient(
    private val context: Context,
) {
    interface Callback {
        fun onConnected() {}
        fun onDisconnected() {}
    }

    @Volatile
    private var service: IMapAidlService? = null

    @Volatile
    private var coDriveApi: ICoDriveMapAidlApi? = null

    @Volatile
    private var isBound = false

    private var callback: Callback? = null

    val isConnected: Boolean
        get() = service != null

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            service = IMapAidlService.Stub.asInterface(binder)
            coDriveApi = ICoDriveMapAidlApi.Stub.asInterface(binder)
            Log.i(TAG, "MapAidlService + ICoDriveMapAidlApi connected")
            callback?.onConnected()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            coDriveApi = null
            Log.w(TAG, "MapAidlService disconnected")
            callback?.onDisconnected()
        }
    }

    fun setCallback(callback: Callback?) {
        this.callback = callback
    }

    fun bind(): Boolean {
        if (isBound) return true
        val intent = Intent(ACTION_MAP_AIDL_SERVICE).apply {
            component = ComponentName(BaiduLbsClient.BAIDU_PACKAGE, MAP_AIDL_SERVICE_CLASS)
            putExtra("package", context.packageName)
        }
        isBound = context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        return isBound
    }

    fun unbind() {
        if (isBound) {
            try {
                context.unbindService(connection)
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "unbindService ignored", e)
            }
            isBound = false
        }
        service = null
        coDriveApi = null
    }

    fun drawCoDriveMap(surfaceTag: String, surface: Surface, config: CoDriveMapConfig) {
        requireService().drawCoDriveMap(surfaceTag, surface, config)
    }

    fun notifyCoDriveMapSurfaceChange(surfaceTag: String, width: Int, height: Int) {
        requireService().notifyCoDriveMapSurfaceChange(surfaceTag, width, height)
    }

    fun destroyCoDriveMap(surfaceTag: String) {
        service?.destroyCoDriveMap(surfaceTag)
    }

    fun pauseCoDriveMap(surfaceTag: String) {
        service?.pauseCoDriveMap(surfaceTag)
    }

    fun resumeCoDriveMap(surfaceTag: String) {
        service?.resumeCoDriveMap(surfaceTag)
    }

    fun drawHUDMap(surfaceTag: String, surface: Surface, config: HudMapConfig) {
        requireService().drawHUDMap(surfaceTag, surface, config)
    }

    fun notifyHUDMapSurfaceChange(surfaceTag: String, width: Int, height: Int) {
        requireService().notifyHUDMapSurfaceChange(surfaceTag, width, height)
    }

    fun destroyHUDMap(surfaceTag: String) {
        service?.destroyHUDMap(surfaceTag)
    }

    fun drawHUDEnlarge(surfaceTag: String, surface: Surface, width: Int, height: Int, backgroundColorInt: Int) {
        requireService().drawHUDEnlarge(surfaceTag, surface, width, height, backgroundColorInt)
    }

    fun destoryHUDEnlarge(surfaceTag: String) {
        service?.destoryHUDEnlarge(surfaceTag)
    }

    // ---- ICoDriveMapAidlApi controls (same Binder) ----

    fun coDriveSetMapViewMode(surfaceTag: String, viewMode: Int) {
        requireCoDriveApi().coDriveSetMapViewMode(surfaceTag, viewMode)
    }

    fun coDriveSetMapLevel(surfaceTag: String, level: Float, smooth: Boolean = false) {
        requireCoDriveApi().coDriveSetMapLevel(surfaceTag, level, smooth)
    }

    fun coDriveSetMapOffset(surfaceTag: String, x: Double, y: Double, smooth: Boolean = false) {
        requireCoDriveApi().coDriveSetMapOffset(surfaceTag, x, y, smooth)
    }

    fun coDriveSetMapPitch(surfaceTag: String, pitch: Float, smooth: Boolean = false) {
        requireCoDriveApi().coDriveSetMapPitch(surfaceTag, pitch, smooth)
    }

    fun coDriveEnableFollowingCar(surfaceTag: String) {
        requireCoDriveApi().coDriveEnableFollowingCar(surfaceTag)
    }

    fun coDriveZoomIn(surfaceTag: String) {
        requireCoDriveApi().coDriveZoomIn(surfaceTag)
    }

    fun coDriveZoomOut(surfaceTag: String) {
        requireCoDriveApi().coDriveZoomOut(surfaceTag)
    }

    fun coDriveSetElementVisible(surfaceTag: String, element: Int, visible: Boolean) {
        requireCoDriveApi().coDriveSetElementVisible(surfaceTag, element, visible)
    }

    private fun requireService(): IMapAidlService =
        service ?: throw IllegalStateException("MapAidlService not connected")

    private fun requireCoDriveApi(): ICoDriveMapAidlApi =
        coDriveApi ?: throw IllegalStateException("ICoDriveMapAidlApi not connected")

    companion object {
        private const val TAG = "BaiduOffscreenMapClient"
        const val MAP_AIDL_SERVICE_CLASS = "com.baidu.naviauto.imaplbs.aidl.MapAidlService"
        const val ACTION_MAP_AIDL_SERVICE = "com.baidu.naviauto.imaplbs.aidlservice"

        const val VIEW_MODE_NORTHUP = 0
        const val VIEW_MODE_BIRDVIEW = 1
        const val VIEW_MODE_HEADUP = 2
        const val VIEW_MODE_NORTHUP3D = 3
    }
}
