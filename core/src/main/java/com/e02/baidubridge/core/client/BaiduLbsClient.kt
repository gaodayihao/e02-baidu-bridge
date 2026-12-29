package com.e02.baidubridge.core.client

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Process
import android.os.RemoteException
import android.util.Log
import com.baidu.naviauto.imaplbs.IEventListener
import com.baidu.naviauto.imaplbs.IMapAutoAPIService
import com.e02.baidubridge.core.protocol.ApiRequest
import com.e02.baidubridge.core.protocol.ApiResponse
import com.e02.baidubridge.core.protocol.BaiduFunctions
import com.e02.baidubridge.core.protocol.BaiduProtocolCodec
import com.e02.baidubridge.core.protocol.BaseSearchPoi
import com.e02.baidubridge.core.protocol.RoutePlanParams
import com.e02.baidubridge.core.protocol.SearchParams

/**
 * Binder client for Baidu Map Auto 22.2.1 LBSApiService (IMapAutoAPIService).
 * Enforces cookie == APIRequest.pid (using Process.myPid().toString()) and reuses
 * requestId across add_* / remove_* listener pairs.
 */
class BaiduLbsClient(
    private val context: Context,
    private val codec: BaiduProtocolCodec = BaiduProtocolCodec(),
    val clientPid: String = Process.myPid().toString(),
) {
    interface Callback {
        fun onConnected(workKeyBase64: String) {}
        fun onDisconnected() {}
        fun onEvent(response: ApiResponse) {}
        fun onError(message: String, cause: Throwable? = null) {}
    }

    @Volatile
    private var service: IMapAutoAPIService? = null

    @Volatile
    var workKeyBase64: String? = null
        private set

    @Volatile
    private var isBound = false

    private var callback: Callback? = null

    val isConnected: Boolean
        get() = service != null && !workKeyBase64.isNullOrEmpty()

    private val eventListener = object : IEventListener.Stub() {
        override fun onEvent(encryptedResponseJson: String?) {
            val key = workKeyBase64 ?: return
            if (encryptedResponseJson.isNullOrEmpty()) return
            try {
                val response = codec.decodeResponse(encryptedResponseJson, key)
                callback?.onEvent(response)
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to decode async event", t)
                callback?.onError("Failed to decode async event", t)
            }
        }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val svc = IMapAutoAPIService.Stub.asInterface(binder)
            service = svc
            try {
                val key = svc.send(BaiduFunctions.ON_SYNC_CONNECT_STATE)
                if (key.isNullOrBlank()) {
                    callback?.onError("Handshake returned empty workKey")
                    return
                }
                workKeyBase64 = key
                svc.setSDKEventListener(eventListener, clientPid)
                Log.i(TAG, "Connected and registered listener with pid=$clientPid")
                callback?.onConnected(key)
            } catch (t: Throwable) {
                Log.e(TAG, "Handshake failed", t)
                callback?.onError("Handshake failed", t)
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            workKeyBase64 = null
            Log.w(TAG, "LBSApiService disconnected")
            callback?.onDisconnected()
        }
    }

    fun setCallback(callback: Callback?) {
        this.callback = callback
    }

    fun bind(): Boolean {
        if (isBound) return true
        val intent = Intent(ACTION_LBS_SERVICE).apply {
            component = ComponentName(BAIDU_PACKAGE, LBS_SERVICE_CLASS)
            putExtra("package", context.packageName)
        }
        isBound = context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        return isBound
    }

    fun unbind() {
        val svc = service
        if (svc != null) {
            try {
                svc.removeSDKEventListener(clientPid)
            } catch (e: RemoteException) {
                Log.w(TAG, "removeSDKEventListener failed", e)
            }
        }
        if (isBound) {
            try {
                context.unbindService(connection)
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "unbindService ignored", e)
            }
            isBound = false
        }
        service = null
        workKeyBase64 = null
    }

    fun sendRaw(request: ApiRequest): ApiResponse {
        val svc = service ?: throw IllegalStateException("LBSApiService not connected")
        val key = workKeyBase64 ?: throw IllegalStateException("AES workKey not negotiated")
        val encryptedReq = codec.encodeEncrypted(request, key)
        val encryptedResp = svc.send(encryptedReq)
        if (encryptedResp.isNullOrEmpty()) {
            throw IllegalStateException("Empty response for function=${request.function}")
        }
        return codec.decodeResponse(encryptedResp, key)
    }

    fun isEngineInit(): ApiResponse = sendRaw(
        codec.buildRequest(BaiduFunctions.IS_ENGINE_INIT, clientPid),
    )

    fun isInNavi(): ApiResponse = sendRaw(
        codec.buildRequest(BaiduFunctions.IS_IN_NAVI, clientPid),
    )

    fun addListener(addFunction: String, data: String? = null): ApiResponse = sendRaw(
        codec.buildAddListenerRequest(addFunction, clientPid, data),
    )

    fun removeListener(removeFunction: String, addFunction: String, data: String? = null): ApiResponse = sendRaw(
        codec.buildRemoveListenerRequest(removeFunction, addFunction, clientPid, data),
    )

    fun routePlan(params: RoutePlanParams): ApiResponse = sendRaw(
        codec.buildRoutePlanRequest(params, clientPid),
    )

    fun addViaPoint(poi: BaseSearchPoi): ApiResponse = sendRaw(
        codec.buildAddViaPointRequest(poi, clientPid),
    )

    fun keywordSearch(params: SearchParams): ApiResponse = sendRaw(
        codec.buildKeywordSearchRequest(params, clientPid),
    )

    fun stopNavi(): ApiResponse = sendRaw(
        codec.buildRequest(BaiduFunctions.STOP_NAVI, clientPid),
    )

    fun setTtsOpen(open: Boolean): ApiResponse = sendRaw(
        codec.buildBooleanControlRequest(BaiduFunctions.SET_TTSOPEN, open, clientPid),
    )

    fun backToBackground(): ApiResponse = sendRaw(
        codec.buildRequest(BaiduFunctions.BACK_TO_BACKGROUND, clientPid),
    )

    fun openMap(): ApiResponse = sendRaw(
        codec.buildRequest(BaiduFunctions.OPEN_MAP, clientPid),
    )

    fun openSearchPage(keyword: String = ""): ApiResponse = sendRaw(
        codec.buildRequest(BaiduFunctions.OPEN_SEARCH_PAGE, clientPid, data = keyword),
    )

    /**
     * Start navigation to home (type=0) or company (type=1).
     */
    fun startNaviToHomeOrCompany(isCompany: Boolean): ApiResponse = sendRaw(
        codec.buildRequest(
            BaiduFunctions.START_NAVI_TO_HOMEORCOMPANY,
            clientPid,
            data = if (isCompany) "1" else "0",
        ),
    )

    /**
     * Query saved home (type=0) or company (type=1) POI via get_hcinfo.
     */
    fun getHomeOrCompanyInfo(isCompany: Boolean): ApiResponse = sendRaw(
        codec.buildGetHCInfoRequest(isCompany, clientPid),
    )

    companion object {
        private const val TAG = "BaiduLbsClient"
        const val BAIDU_PACKAGE = "com.baidu.naviauto"
        const val LBS_SERVICE_CLASS = "com.baidu.naviauto.imaplbs.LBSApiService"
        const val ACTION_LBS_SERVICE = "com.baidu.naviauto.imaplbs.lbsservice"
        const val FGS_EXPOSE_SERVICE_CLASS = "com.baidu.naviauto.ForeGroundBroadcastExposeService"
        const val EXTRA_FROM_EXTERNAL = "extra_from_external"

        /**
         * Cold-boot Baidu Map Auto in background without launching MapsActivity.
         */
        fun startColdBootService(context: Context): ComponentName? {
            val intent = Intent().apply {
                component = ComponentName(BAIDU_PACKAGE, FGS_EXPOSE_SERVICE_CLASS)
                putExtra(EXTRA_FROM_EXTERNAL, true)
            }
            return context.startForegroundService(intent)
        }
    }
}
