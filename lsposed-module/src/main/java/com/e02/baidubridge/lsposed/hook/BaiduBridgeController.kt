package com.e02.baidubridge.lsposed.hook

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.e02.baidubridge.core.client.BaiduLbsClient
import com.e02.baidubridge.core.mapper.E02NavMapper
import com.e02.baidubridge.core.protocol.ApiResponse
import com.e02.baidubridge.core.protocol.BaiduFunctions
import com.e02.baidubridge.core.protocol.BaiduProtocolCodec
import com.e02.baidubridge.core.protocol.BaseSearchPoi
import com.e02.baidubridge.core.protocol.GeoPoint
import com.e02.baidubridge.core.protocol.LaneInfoParam
import com.e02.baidubridge.core.protocol.RemainInfo
import com.e02.baidubridge.core.protocol.RoutePlanParams
import com.e02.baidubridge.core.protocol.SearchParams
import com.e02.baidubridge.core.protocol.TurnInfo
import com.e02.baidubridge.lsposed.config.BridgeLogger
import de.robv.android.xposed.XposedHelpers
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Lives inside ecarx.naviservice process when active_map == "baidu".
 * Bridges BaiduMapProxy (ecarx.naviservice.map.baidu.g) calls to Baidu 22.2.1 LBSApiService
 * and feeds TBT / ETA / SpeedLimit / NaviStatus / LaneInfo back into XSFNaviService event bus.
 */
class BaiduBridgeController(
    private val context: Context,
    private val classLoader: ClassLoader,
    private val proxyRef: Any,
) {
    private val codec = BaiduProtocolCodec()
    private val lbsClient = BaiduLbsClient(context, codec)
    private val ipcExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private val pendingSearches = ConcurrentHashMap<Int, PendingSearch>()
    private var cachedGuideInfo: Any? = null
    private var lastTurnLogKey: String = ""
    private var lastTurnLogAtMs: Long = 0L
    private var lastRemainLogAtMs: Long = 0L
    private var lastSpeedLimitLog: Int = Int.MIN_VALUE

    @Volatile
    var isStarting: Boolean = false
        private set

    @Volatile
    private var isNavigating: Boolean = false

    @Volatile
    private var coreListenersSubscribed: Boolean = false

    private var subscribeRetryCount: Int = 0

    private val subscribeRetryRunnable = Runnable {
        if (!lbsClient.isConnected || coreListenersSubscribed) return@Runnable
        runIpcSafely("retrySubscribe") {
            trySubscribeCoreListeners("retry_$subscribeRetryCount")
        }
    }

    private data class PendingSearch(
        val proxy: Any,
        val requestModel: Any,
        val observer: Any,
    )

    val isConnected: Boolean
        get() = lbsClient.isConnected

    private val coreListeners = listOf(
        BaiduFunctions.ADD_ON_TURN_INFO_CHANGE_LISTENER,
        BaiduFunctions.ADD_ON_REMAIN_INFO_CHANGE_LISTENER,
        BaiduFunctions.ADD_ON_LANE_INFO_CHANGE_LISTENER,
        BaiduFunctions.ADD_ON_SPEED_LIMIT_CHANGE_LISTENER,
        BaiduFunctions.ADD_ON_NAVI_STATUS_CHANGE_LISTENER,
    )

    fun start() {
        isStarting = true
        lbsClient.setCallback(object : BaiduLbsClient.Callback {
            override fun onConnected(workKeyBase64: String) {
                isStarting = false
                coreListenersSubscribed = false
                subscribeRetryCount = 0
                mainHandler.removeCallbacks(subscribeRetryRunnable)
                BridgeLogger.log("Bridge", "LBS connected inside XSFNaviService (keyLen=${workKeyBase64.length})")
                // Mark original MapBaseProxy state as connected (bh.g = 2) and wake waiting threads.
                runCatching { XposedHelpers.callMethod(proxyRef, "t") }
                    .onFailure { BridgeLogger.log("Bridge", "proxy.t() failed: ${it.message}") }
                runIpcSafely("onConnected") {
                    runCatching {
                        val initResp = lbsClient.addListener(BaiduFunctions.ADD_ON_ENGINE_INIT_STATUS_LISTENER)
                        BridgeLogger.log("Bridge", "ADD ${BaiduFunctions.ADD_ON_ENGINE_INIT_STATUS_LISTENER} => err=${initResp.errorCode}")
                    }.onFailure {
                        BridgeLogger.log("Bridge", "ADD ${BaiduFunctions.ADD_ON_ENGINE_INIT_STATUS_LISTENER} failed: ${it.message}")
                    }
                    postMapStatus(STATUS_CONNECTED)
                    trySubscribeCoreListeners("onConnected")
                }
            }

            override fun onDisconnected() {
                isStarting = false
                isNavigating = false
                coreListenersSubscribed = false
                subscribeRetryCount = 0
                mainHandler.removeCallbacks(subscribeRetryRunnable)
                BridgeLogger.log("Bridge", "LBS disconnected inside XSFNaviService")
                runCatching { XposedHelpers.callMethod(proxyRef, "u") }
                    .onFailure { BridgeLogger.log("Bridge", "proxy.u() failed: ${it.message}") }
                postMapStatus(STATUS_DISCONNECTED)
            }

            override fun onEvent(response: ApiResponse) {
                handleAsyncEvent(response)
            }

            override fun onError(message: String, cause: Throwable?) {
                isStarting = false
                BridgeLogger.log("Bridge", "LBS error: $message (${cause?.message})")
            }
        })

        runIpcSafely("coldBoot") {
            runCatching { BaiduLbsClient.startColdBootService(context) }
                .onFailure { BridgeLogger.log("Bridge", "coldBoot FGS failed: ${it.message}") }
        }
        val bound = lbsClient.bind()
        if (!bound) isStarting = false
        BridgeLogger.log("Bridge", "BaiduBridgeController.start() bind=$bound")
    }

    fun destroy() {
        isStarting = false
        isNavigating = false
        coreListenersSubscribed = false
        subscribeRetryCount = 0
        mainHandler.removeCallbacks(subscribeRetryRunnable)
        pendingSearches.clear()
        runCatching { lbsClient.unbind() }
        ipcExecutor.shutdownNow()
    }

    private fun runIpcSafely(label: String, block: () -> Unit) {
        if (ipcExecutor.isShutdown) return
        runCatching { ipcExecutor.execute(block) }
            .onFailure { BridgeLogger.log("Bridge", "ipcExecutor[$label] skipped: ${it.message}") }
    }

    private fun syncInitialNaviStatus() {
        runCatching {
            val resp = lbsClient.isInNavi()
            val raw = resp.result?.trim()?.removeSurrounding("\"")
            BridgeLogger.log("Bridge", "[INIT] is_in_navi err=${resp.errorCode} result='$raw'")
            if (resp.errorCode == 0 && raw.equals("true", ignoreCase = true)) {
                markNavigating(true, "is_in_navi")
            }
        }.onFailure {
            BridgeLogger.log("Bridge", "is_in_navi check failed: ${it.message}")
        }
    }

    private fun markNavigating(active: Boolean, source: String) {
        if (active == isNavigating) return
        isNavigating = active
        BridgeLogger.log("Bridge", "[NAVI_STATE] navigating=$active source=$source")
        postMapStatus(if (active) STATUS_NAVI_START else STATUS_NAVI_STOP)
    }

    private fun trySubscribeCoreListeners(trigger: String) {
        if (!lbsClient.isConnected || coreListenersSubscribed) return
        val initResp = runCatching { lbsClient.isEngineInit() }.getOrNull()
        val rawInit = initResp?.result?.trim()?.removeSurrounding("\"")
        val ready = initResp != null && initResp.errorCode == 0 && rawInit.equals("true", ignoreCase = true)
        if (!ready) {
            BridgeLogger.log(
                "Bridge",
                "[INIT] is_engine_init err=${initResp?.errorCode} result='$rawInit' (trigger=$trigger) -> deferring listeners",
            )
            scheduleSubscribeRetry()
            return
        }
        var allOk = true
        for (fn in coreListeners) {
            runCatching {
                val resp = lbsClient.addListener(fn)
                BridgeLogger.log("Bridge", "ADD $fn => err=${resp.errorCode}")
                if (resp.errorCode != 0) allOk = false
            }.onFailure {
                allOk = false
                BridgeLogger.log("Bridge", "ADD $fn failed: ${it.message}")
            }
        }
        if (allOk) {
            coreListenersSubscribed = true
            mainHandler.removeCallbacks(subscribeRetryRunnable)
            BridgeLogger.log("Bridge", "[INIT] core listeners active (trigger=$trigger)")
            syncInitialNaviStatus()
        } else {
            scheduleSubscribeRetry()
        }
    }

    private fun scheduleSubscribeRetry() {
        if (coreListenersSubscribed || !lbsClient.isConnected) return
        if (subscribeRetryCount >= MAX_SUBSCRIBE_RETRIES) {
            BridgeLogger.log("Bridge", "[INIT] core listeners retry exhausted ($subscribeRetryCount)")
            return
        }
        subscribeRetryCount += 1
        mainHandler.removeCallbacks(subscribeRetryRunnable)
        mainHandler.postDelayed(subscribeRetryRunnable, SUBSCRIBE_RETRY_DELAY_MS)
    }

    private fun ensureCoreListenersSubscribed(trigger: String) {
        if (!coreListenersSubscribed && lbsClient.isConnected) {
            trySubscribeCoreListeners(trigger)
        }
    }

    // ---- Commands invoked from hooked BaiduMapProxy ----

    fun handleKeywordSearch(proxy: Any, requestModel: Any, observer: Any) {
        ipcExecutor.execute {
            if (!lbsClient.isConnected) {
                invokeFail(proxy, requestModel, ERR_NOT_READY, "Baidu LBS not connected", observer)
                return@execute
            }
            runCatching {
                val keyword = XposedHelpers.callMethod(requestModel, "getKeywords") as? String ?: ""
                BridgeLogger.log("Bridge", "[E02->BAIDU] keywordSearch kw='$keyword'")
                val resp = lbsClient.keywordSearch(SearchParams(keyword = keyword, pageCount = 10))
                val taskId = codec.parseTaskId(resp.result)
                BridgeLogger.log("Bridge", "[BAIDU->BRIDGE] keywordSearch err=${resp.errorCode} taskId=$taskId")
                if (resp.errorCode == 0 && taskId != null) {
                    val pending = PendingSearch(proxy, requestModel, observer)
                    pendingSearches[taskId] = pending
                    mainHandler.postDelayed({
                        val stale = pendingSearches.remove(taskId)
                        if (stale != null) {
                            BridgeLogger.log("Bridge", "[BRIDGE->E02] keywordSearch timeout taskId=$taskId")
                            invokeFail(stale.proxy, stale.requestModel, ERR_TIMEOUT, "Search timeout", stale.observer)
                        }
                    }, SEARCH_TIMEOUT_MS)
                } else {
                    invokeFail(proxy, requestModel, ERR_NO_RESULT, resp.errorMessage ?: "Search error", observer)
                }
            }.onFailure {
                BridgeLogger.log("Bridge", "[BRIDGE] keywordSearch exception: ${it.message}")
                invokeFail(proxy, requestModel, ERR_NO_RESULT, it.message ?: "Search exception", observer)
            }
        }
    }

    fun handleRoutePlan(proxy: Any, requestModel: Any, observer: Any) {
        ipcExecutor.execute {
            if (!lbsClient.isConnected) {
                invokeFail(proxy, requestModel, ERR_NOT_READY, "Baidu LBS not connected", observer)
                return@execute
            }
            ensureCoreListenersSubscribed("routePlan")
            runCatching {
                val destPoi = XposedHelpers.callMethod(requestModel, "getDestPoiInfo")
                    ?: throw IllegalArgumentException("destPoiInfo is null")
                val dest = convertE02PoiToBaidu(destPoi)
                val viasRaw = XposedHelpers.callMethod(requestModel, "getViaPoiInfos") as? List<*>
                val vias = viasRaw?.mapNotNull { it?.let(::convertE02PoiToBaidu) } ?: emptyList()
                BridgeLogger.log("Bridge", "[E02->BAIDU] routePlan dest='${dest.name}' (${dest.location?.lat},${dest.location?.lng}) uid='${dest.uid}' vias=${vias.size}")

                val resp = lbsClient.routePlan(RoutePlanParams(end = dest, vias = vias))
                BridgeLogger.log("Bridge", "[BAIDU->E02] routePlan err=${resp.errorCode} msg=${resp.errorMessage}")
                if (resp.errorCode == 0) {
                    invokeSuccess(proxy, requestModel, observer)
                } else {
                    invokeFail(proxy, requestModel, resp.errorCode, resp.errorMessage ?: "RoutePlan failed", observer)
                }
            }.onFailure {
                BridgeLogger.log("Bridge", "[BRIDGE] routePlan exception: ${it.message}")
                invokeFail(proxy, requestModel, ERR_NO_RESULT, it.message ?: "RoutePlan exception", observer)
            }
        }
    }

    fun handleViaModify(proxy: Any, requestModel: Any, observer: Any) {
        ipcExecutor.execute {
            if (!lbsClient.isConnected) {
                invokeFail(proxy, requestModel, ERR_NOT_READY, "Baidu LBS not connected", observer)
                return@execute
            }
            runCatching {
                val action = XposedHelpers.callMethod(requestModel, "getAction") as? Int ?: 0
                if (action != 0) {
                    invokeFail(
                        proxy,
                        requestModel,
                        ERR_UNSUPPORTED_VIA_ACTION,
                        "Only add via point is supported",
                        observer,
                    )
                    return@execute
                }
                val viaPoi = XposedHelpers.callMethod(requestModel, "getViaPoi")
                    ?: throw IllegalArgumentException("viaPoi is null")
                val baiduVia = convertE02PoiToBaidu(viaPoi)
                BridgeLogger.log("Bridge", "[E02->BAIDU] viaModify action=$action name='${baiduVia.name}' (${baiduVia.location?.lat},${baiduVia.location?.lng}) uid='${baiduVia.uid}'")
                val resp = lbsClient.addViaPoint(baiduVia)
                BridgeLogger.log("Bridge", "[BAIDU->E02] addViaPoint err=${resp.errorCode} msg=${resp.errorMessage} result=${resp.result}")
                if (resp.errorCode == 0) {
                    invokeSuccess(proxy, requestModel, observer)
                    runCatching {
                        val widgetHelperClass = XposedHelpers.findClass("ecarx.naviservice.widget.g", classLoader)
                        val widgetHelper = XposedHelpers.callStaticMethod(widgetHelperClass, "a", context)
                        XposedHelpers.callMethod(widgetHelper, "a", arrayListOf(viaPoi), VENDOR_BAIDU)
                    }.onFailure {
                        BridgeLogger.log("Bridge", "widget via sync failed: ${it.message}")
                    }
                } else {
                    invokeFail(
                        proxy,
                        requestModel,
                        resp.errorCode,
                        resp.errorMessage ?: "AddViaPoint failed",
                        observer,
                    )
                }
            }.onFailure {
                BridgeLogger.log("Bridge", "[BRIDGE] viaModify exception: ${it.message}")
                invokeFail(proxy, requestModel, ERR_NO_RESULT, it.message ?: "AddViaPoint exception", observer)
            }
        }
    }

    fun handleGetFavoritePois(proxy: Any, requestModel: Any, observer: Any) {
        ipcExecutor.execute {
            if (!lbsClient.isConnected) {
                invokeFail(proxy, requestModel, ERR_NOT_READY, "Baidu LBS not connected", observer)
                return@execute
            }
            runCatching {
                val favType = XposedHelpers.callMethod(requestModel, "getFavoriteType") as? Int ?: 0
                BridgeLogger.log("Bridge", "[E02->BAIDU] getFavoritePois type=$favType")
                val targets = when (favType) {
                    1 -> listOf(false to 1)
                    2 -> listOf(true to 2)
                    else -> listOf(false to 1, true to 2)
                }

                val poiClass = XposedHelpers.findClass("com.ecarx.sdk.navi.model.base.PoiInfo", classLoader)
                val latLngClass = XposedHelpers.findClass("com.ecarx.sdk.navi.model.base.LatLng", classLoader)
                val favInfoClass = XposedHelpers.findClass("com.ecarx.sdk.navi.model.service.FavoritePoiInfo", classLoader)
                val rspClass = XposedHelpers.findClass("com.ecarx.sdk.navi.model.service.RspFavoritePois", classLoader)

                val resultList = ArrayList<Any>()
                for ((isCompany, e02Type) in targets) {
                    val resp = lbsClient.getHomeOrCompanyInfo(isCompany)
                    BridgeLogger.log("Bridge", "[BAIDU->BRIDGE] get_hcinfo company=$isCompany err=${resp.errorCode} result=${resp.result}")
                    if (resp.errorCode != 0) continue
                    val poi = runCatching { codec.parseBaseSearchPoi(resp.result) }.getOrNull() ?: continue
                    val loc = poi.location
                    val hasValidCoords = loc != null && (loc.lat != 0.0 || loc.lng != 0.0)
                    if (poi.name.isBlank() && !hasValidCoords) continue

                    val poiInfo = XposedHelpers.newInstance(poiClass)
                    XposedHelpers.callMethod(poiInfo, "setUid", poi.uid)
                    XposedHelpers.callMethod(poiInfo, "setName", poi.name)
                    XposedHelpers.callMethod(poiInfo, "setAddress", poi.address)
                    if (loc != null) {
                        val latLng = XposedHelpers.newInstance(latLngClass, loc.lat, loc.lng)
                        XposedHelpers.callMethod(poiInfo, "setLatLng", latLng)
                    }
                    val favInfo = XposedHelpers.newInstance(favInfoClass)
                    XposedHelpers.callMethod(favInfo, "setPoiInfo", poiInfo)
                    XposedHelpers.callMethod(favInfo, "setFavoriteType", e02Type)
                    resultList.add(favInfo)
                }

                if (resultList.isEmpty()) {
                    BridgeLogger.log("Bridge", "[BRIDGE->E02] getFavoritePois empty -> 10023")
                    invokeFail(proxy, requestModel, ERR_NO_RESULT, "No favorite POI found", observer)
                } else {
                    BridgeLogger.log("Bridge", "[BRIDGE->E02] getFavoritePois ok count=${resultList.size}")
                    val rsp = XposedHelpers.newInstance(rspClass, requestModel)
                    XposedHelpers.callMethod(rsp, "setFavoritePoiInfoList", resultList)
                    invokeSuccess(proxy, rsp, observer)
                }
            }.onFailure {
                BridgeLogger.log("Bridge", "[BRIDGE] getFavoritePois exception: ${it.message}")
                invokeFail(proxy, requestModel, ERR_NO_RESULT, it.message ?: "GetFavoritePois exception", observer)
            }
        }
    }

    fun handleSpecialPoiNavi(proxy: Any, requestModel: Any, observer: Any) {
        ipcExecutor.execute {
            if (!lbsClient.isConnected) {
                invokeFail(proxy, requestModel, ERR_NOT_READY, "Baidu LBS not connected", observer)
                return@execute
            }
            ensureCoreListenersSubscribed("specialPoiNavi")
            runCatching {
                val poiType = XposedHelpers.callMethod(requestModel, "getPoiType") as? Int ?: 0
                BridgeLogger.log("Bridge", "[E02->BAIDU] specialPoiNavi poiType=$poiType")
                val resp = lbsClient.startNaviToHomeOrCompany(isCompany = poiType != 0)
                BridgeLogger.log("Bridge", "[BAIDU->E02] startNaviToHomeOrCompany err=${resp.errorCode} msg=${resp.errorMessage}")
                if (resp.errorCode == 0) {
                    invokeSuccess(proxy, requestModel, observer)
                } else {
                    invokeFail(
                        proxy,
                        requestModel,
                        resp.errorCode,
                        resp.errorMessage ?: "SpecialPoiNavi failed",
                        observer,
                    )
                }
            }.onFailure {
                BridgeLogger.log("Bridge", "[BRIDGE] specialPoiNavi exception: ${it.message}")
                invokeFail(proxy, requestModel, ERR_NO_RESULT, it.message ?: "SpecialPoiNavi exception", observer)
            }
        }
    }

    fun stopNavi() {
        ipcExecutor.execute {
            runCatching {
                val resp = lbsClient.stopNavi()
                BridgeLogger.log("Bridge", "[E02->BAIDU] stopNavi err=${resp.errorCode}")
            }.onFailure {
                BridgeLogger.log("Bridge", "stopNavi failed: ${it.message}")
            }
        }
    }

    fun goHome() {
        ipcExecutor.execute {
            ensureCoreListenersSubscribed("goHome")
            runCatching {
                val resp = lbsClient.startNaviToHomeOrCompany(isCompany = false)
                BridgeLogger.log("Bridge", "[E02->BAIDU] goHome err=${resp.errorCode}")
            }.onFailure {
                BridgeLogger.log("Bridge", "goHome failed: ${it.message}")
            }
        }
    }

    fun goCompany() {
        ipcExecutor.execute {
            ensureCoreListenersSubscribed("goCompany")
            runCatching {
                val resp = lbsClient.startNaviToHomeOrCompany(isCompany = true)
                BridgeLogger.log("Bridge", "[E02->BAIDU] goCompany err=${resp.errorCode}")
            }.onFailure {
                BridgeLogger.log("Bridge", "goCompany failed: ${it.message}")
            }
        }
    }

    fun openMap() {
        runIpcSafely("openMap") {
            runCatching {
                val resp = lbsClient.openMap()
                BridgeLogger.log("Bridge", "[E02->BAIDU] openMap err=${resp.errorCode}")
            }.onFailure {
                BridgeLogger.log("Bridge", "openMap failed: ${it.message}")
            }
            ensureCoreListenersSubscribed("openMap")
        }
    }

    fun openDestinationSearch() {
        runIpcSafely("openDestinationSearch") {
            runCatching {
                val resp = lbsClient.openSearchPage("")
                BridgeLogger.log(
                    "Bridge",
                    "[E02->BAIDU] openSearchPage err=${resp.errorCode} msg=${resp.errorMessage}",
                )
                if (resp.errorCode != 0) {
                    val fallback = lbsClient.openMap()
                    BridgeLogger.log(
                        "Bridge",
                        "[E02->BAIDU] openSearchPage fallback openMap err=${fallback.errorCode}",
                    )
                }
            }.onFailure {
                BridgeLogger.log("Bridge", "openDestinationSearch failed: ${it.message}")
            }
            ensureCoreListenersSubscribed("openDestinationSearch")
        }
    }

    fun handleCancelNavi(proxy: Any, requestModel: Any, observer: Any) {
        runIpcSafely("handleCancelNavi") {
            if (!lbsClient.isConnected) {
                invokeFail(proxy, requestModel, ERR_NOT_READY, "Baidu LBS not connected", observer)
                return@runIpcSafely
            }
            runCatching {
                val resp = lbsClient.stopNavi()
                BridgeLogger.log("Bridge", "[E02->BAIDU] voice cancelNavi err=${resp.errorCode} msg=${resp.errorMessage}")
                if (resp.errorCode == 0) {
                    markNavigating(false, "cancel_navi")
                    invokeSuccess(proxy, requestModel, observer)
                } else {
                    invokeFail(proxy, requestModel, resp.errorCode, resp.errorMessage ?: "StopNavi failed", observer)
                }
            }.onFailure {
                BridgeLogger.log("Bridge", "[BRIDGE] cancelNavi exception: ${it.message}")
                invokeFail(proxy, requestModel, ERR_NO_RESULT, it.message ?: "StopNavi exception", observer)
            }
        }
    }

    fun handleBackToMap(proxy: Any, requestModel: Any, observer: Any) {
        runIpcSafely("handleBackToMap") {
            if (!lbsClient.isConnected) {
                invokeFail(proxy, requestModel, ERR_NOT_READY, "Baidu LBS not connected", observer)
                return@runIpcSafely
            }
            runCatching {
                val resp = lbsClient.openMap()
                BridgeLogger.log("Bridge", "[E02->BAIDU] voice backToMap err=${resp.errorCode} msg=${resp.errorMessage}")
                if (resp.errorCode == 0) {
                    invokeSuccess(proxy, requestModel, observer)
                } else {
                    invokeFail(proxy, requestModel, resp.errorCode, resp.errorMessage ?: "OpenMap failed", observer)
                }
            }.onFailure {
                BridgeLogger.log("Bridge", "[BRIDGE] backToMap exception: ${it.message}")
                invokeFail(proxy, requestModel, ERR_NO_RESULT, it.message ?: "OpenMap exception", observer)
            }
        }
    }

    fun handleSearchAround(proxy: Any, requestModel: Any, observer: Any) {
        runIpcSafely("handleSearchAround") {
            if (!lbsClient.isConnected) {
                invokeFail(proxy, requestModel, ERR_NOT_READY, "Baidu LBS not connected", observer)
                return@runIpcSafely
            }
            runCatching {
                val keyword = XposedHelpers.callMethod(requestModel, "getKeywords") as? String ?: ""
                val extra = runCatching { XposedHelpers.callMethod(requestModel, "getExtraData") }.getOrNull()
                val latLng = runCatching {
                    extra?.let { XposedHelpers.callMethod(it, "getParcelable", "CENTER_LATLNG") }
                }.getOrNull() ?: runCatching { XposedHelpers.callMethod(requestModel, "getCenterLatLng") }.getOrNull()
                val centerPoint = latLng?.let {
                    val lat = runCatching { XposedHelpers.callMethod(it, "getLatitude") as? Double }.getOrNull() ?: 0.0
                    val lng = runCatching { XposedHelpers.callMethod(it, "getLongitude") as? Double }.getOrNull() ?: 0.0
                    if (lat != 0.0 || lng != 0.0) GeoPoint(lat = lat, lng = lng) else null
                }
                BridgeLogger.log(
                    "Bridge",
                    "[E02->BAIDU] searchAround kw='$keyword' center=${centerPoint?.let { "${it.lat},${it.lng}" }}",
                )
                val resp = lbsClient.keywordSearch(
                    SearchParams(keyword = keyword, pageCount = 10, centerPoint = centerPoint),
                )
                val taskId = codec.parseTaskId(resp.result)
                BridgeLogger.log("Bridge", "[BAIDU->BRIDGE] searchAround err=${resp.errorCode} taskId=$taskId")
                if (resp.errorCode == 0 && taskId != null) {
                    val pending = PendingSearch(proxy, requestModel, observer)
                    pendingSearches[taskId] = pending
                    mainHandler.postDelayed({
                        val stale = pendingSearches.remove(taskId)
                        if (stale != null) {
                            BridgeLogger.log("Bridge", "[BRIDGE->E02] searchAround timeout taskId=$taskId")
                            invokeFail(stale.proxy, stale.requestModel, ERR_TIMEOUT, "Search timeout", stale.observer)
                        }
                    }, SEARCH_TIMEOUT_MS)
                } else {
                    invokeFail(proxy, requestModel, ERR_NO_RESULT, resp.errorMessage ?: "SearchAround error", observer)
                }
            }.onFailure {
                BridgeLogger.log("Bridge", "[BRIDGE] searchAround exception: ${it.message}")
                invokeFail(proxy, requestModel, ERR_NO_RESULT, it.message ?: "SearchAround exception", observer)
            }
        }
    }

    fun requestNaviState() {
        runIpcSafely("requestNaviState") {
            if (lbsClient.isConnected) {
                if (coreListenersSubscribed) {
                    syncInitialNaviStatus()
                } else {
                    trySubscribeCoreListeners("requestNaviState")
                }
            }
        }
    }

    fun backToBackground() {
        runIpcSafely("backToBackground") {
            runCatching {
                val resp = lbsClient.backToBackground()
                BridgeLogger.log("Bridge", "[E02->BAIDU] backToBackground err=${resp.errorCode}")
            }.onFailure {
                BridgeLogger.log("Bridge", "backToBackground failed: ${it.message}")
            }
        }
    }

    // ---- Async events from Baidu 22.2.1 -> XSFNaviService ----

    private fun handleAsyncEvent(response: ApiResponse) {
        when (response.function) {
            BaiduFunctions.ADD_ON_ENGINE_INIT_STATUS_LISTENER -> {
                BridgeLogger.log("Bridge", "[EVENT] engine_init result=${response.result}")
                if (!coreListenersSubscribed) {
                    runIpcSafely("engineInitEvent") {
                        trySubscribeCoreListeners("engine_init_event")
                    }
                }
            }
            BaiduFunctions.REQUEST_KEYWORD_SEARCH -> handleSearchEvent(response)
            BaiduFunctions.ADD_ON_TURN_INFO_CHANGE_LISTENER -> handleTurnInfo(response.result)
            BaiduFunctions.ADD_ON_REMAIN_INFO_CHANGE_LISTENER -> handleRemainInfo(response.result)
            BaiduFunctions.ADD_ON_LANE_INFO_CHANGE_LISTENER -> handleLaneInfo(response.result)
            BaiduFunctions.ADD_ON_SPEED_LIMIT_CHANGE_LISTENER -> handleSpeedLimit(response.result)
            BaiduFunctions.ADD_ON_NAVI_STATUS_CHANGE_LISTENER -> handleNaviStatus(response.result)
        }
    }

    private fun handleSearchEvent(response: ApiResponse) {
        val result = runCatching { codec.parseSearchResult(response.result) }.getOrNull() ?: return
        val pending = pendingSearches.remove(result.taskId) ?: return
        if (result.datas.isEmpty()) {
            invokeFail(pending.proxy, pending.requestModel, ERR_NO_RESULT, "No POI found", pending.observer)
            return
        }
        runCatching {
            val rspClass = XposedHelpers.findClass("com.ecarx.sdk.navi.model.service.RspPoiResult", classLoader)
            val poiClass = XposedHelpers.findClass("com.ecarx.sdk.navi.model.base.PoiInfo", classLoader)
            val latLngClass = XposedHelpers.findClass("com.ecarx.sdk.navi.model.base.LatLng", classLoader)

            val rsp = XposedHelpers.newInstance(rspClass, pending.requestModel)
            val poiList = ArrayList<Any>(result.datas.size)
            for (item in result.datas) {
                val poi = XposedHelpers.newInstance(poiClass)
                XposedHelpers.callMethod(poi, "setName", item.name)
                XposedHelpers.callMethod(poi, "setAddress", item.address)
                XposedHelpers.callMethod(poi, "setUid", item.uid)
                XposedHelpers.callMethod(poi, "setDistance", E02NavMapper.parseBaiduDistanceToMeters(item.distance))
                val loc = item.location
                if (loc != null) {
                    val latLng = XposedHelpers.newInstance(latLngClass, loc.lat, loc.lng)
                    XposedHelpers.callMethod(poi, "setLatLng", latLng)
                }
                poiList.add(poi)
            }
            XposedHelpers.callMethod(rsp, "setPoiInfoList", poiList)
            BridgeLogger.log("Bridge", "[BRIDGE->E02] searchEvent taskId=${result.taskId} count=${poiList.size} first='${result.datas.first().name}'")
            invokeSuccess(pending.proxy, rsp, pending.observer)
        }.onFailure {
            BridgeLogger.log("Bridge", "build RspPoiResult failed: ${it.message}")
            invokeFail(pending.proxy, pending.requestModel, ERR_NO_RESULT, it.message ?: "Build failed", pending.observer)
        }
    }

    private fun handleTurnInfo(resultJson: String?) {
        val list: List<TurnInfo> = runCatching { codec.parseTurnInfoList(resultJson) }.getOrNull() ?: return
        val first = list.firstOrNull() ?: return
        runCatching {
            if (!isNavigating) {
                markNavigating(true, "turn_info")
            }
            val guide = getOrCreateGuideInfo() ?: return
            val turnId = E02NavMapper.mapTurnKindToE02TurnId(first.turnKind, first.isStraight)
            XposedHelpers.callMethod(guide, "setTurnId", turnId)
            XposedHelpers.callMethod(guide, "setNextTurnDistance", first.distanceToNextTurn)
            XposedHelpers.callMethod(guide, "setNextRoadName", first.nextRoadName)
            XposedHelpers.callMethod(guide, "setCurRoadName", first.roadName)
            XposedHelpers.callMethod(guide, "setCustomTBTEnabled", false)
            postBusEvent(EVT_GUIDE_INFO, guide)
            val key = "${first.turnKind}|${first.isStraight}|${first.nextRoadName}"
            val now = System.currentTimeMillis()
            if (key != lastTurnLogKey || now - lastTurnLogAtMs >= 5_000L) {
                lastTurnLogKey = key
                lastTurnLogAtMs = now
                BridgeLogger.log("Bridge", "[TBT] turnKind=${first.turnKind}(straight=${first.isStraight})->turnId=$turnId dist=${first.distanceToNextTurn}m next='${first.nextRoadName}' cur='${first.roadName}'")
            }
        }.onFailure {
            BridgeLogger.log("Bridge", "handleTurnInfo failed: ${it.message}")
        }
    }

    private fun handleRemainInfo(resultJson: String?) {
        val remain: RemainInfo = runCatching { codec.parseRemainInfo(resultJson) }.getOrNull() ?: return
        runCatching {
            if (!isNavigating) {
                markNavigating(true, "remain_info")
            }
            val guide = getOrCreateGuideInfo() ?: return
            XposedHelpers.callMethod(guide, "setRemainDistance", remain.remainDistance)
            XposedHelpers.callMethod(guide, "setRemainTime", remain.remainTime)
            postBusEvent(EVT_GUIDE_INFO, guide)
            val now = System.currentTimeMillis()
            if (now - lastRemainLogAtMs >= 5_000L) {
                lastRemainLogAtMs = now
                BridgeLogger.log("Bridge", "[ETA] remainDist=${remain.remainDistance}m remainTime=${remain.remainTime}s")
            }
        }.onFailure {
            BridgeLogger.log("Bridge", "handleRemainInfo failed: ${it.message}")
        }
    }

    private fun handleLaneInfo(resultJson: String?) {
        val param: LaneInfoParam = runCatching { codec.parseLaneInfoParam(resultJson) }.getOrNull() ?: return
        runCatching {
            val lanesClass = XposedHelpers.findClass(
                "com.ecarx.lbsnavilib.widget.entity.MapLanesInfo",
                classLoader,
            )
            val beanClass = XposedHelpers.findClass(
                "com.ecarx.lbsnavilib.widget.entity.MapLanesInfo\$DriveWayInfoBean",
                classLoader,
            )
            val lanesInfo = XposedHelpers.newInstance(lanesClass, VENDOR_BAIDU)
            val items = param.laneInfo?.itemList
            // Verified on Baidu 22.2.1: status 0=SHOW, 1=UPDATE, 2=HIDE
            if (param.status != 2 && !items.isNullOrEmpty()) {
                XposedHelpers.callMethod(lanesInfo, "setDrive_way_enabled", true)
                XposedHelpers.callMethod(lanesInfo, "setDrive_way_size", items.size)
                val list = ArrayList<Any>(items.size)
                val summary = StringBuilder()
                for ((idx, item) in items.withIndex()) {
                    val bean = XposedHelpers.newInstance(beanClass)
                    val iconId = E02NavMapper.mapLaneItemToE02LaneIcon(item)
                    XposedHelpers.callMethod(bean, "setDrive_way_number", idx + 1)
                    XposedHelpers.callMethod(bean, "setDrive_way_lane_Back_icon", iconId.toString())
                    list.add(bean)
                    if (summary.isNotEmpty()) summary.append(",")
                    val dirs = item.directionList.joinToString("/") { "${it.direction}:${it.validType}" }
                    summary.append("[$dirs]->$iconId")
                }
                XposedHelpers.callMethod(lanesInfo, "setDrive_way_info", list)
                BridgeLogger.log("Bridge", "[LANE] status=${param.status} count=${items.size} $summary")
            } else {
                XposedHelpers.callMethod(lanesInfo, "setDrive_way_enabled", false)
                BridgeLogger.log("Bridge", "[LANE] status=${param.status} HIDE")
            }
            postBusEvent(EVT_LANE_INFO, lanesInfo)
        }.onFailure {
            BridgeLogger.log("Bridge", "handleLaneInfo failed: ${it.message}")
        }
    }

    private fun handleSpeedLimit(resultJson: String?) {
        val info = runCatching { codec.parseSpeedLimitInfo(resultJson) }.getOrNull() ?: return
        runCatching {
            val limitClass = XposedHelpers.findClass(
                "com.ecarx.lbsnavilib.widget.entity.MapSpeedLimitInfo",
                classLoader,
            )
            val entity = XposedHelpers.newInstance(limitClass, VENDOR_BAIDU)
            XposedHelpers.callMethod(entity, "setSpeedLimit", info.limitSpeed)
            postBusEvent(EVT_SPEED_LIMIT, entity)
            if (info.limitSpeed != lastSpeedLimitLog) {
                lastSpeedLimitLog = info.limitSpeed
                BridgeLogger.log("Bridge", "[SPEED_LIMIT] limit=${info.limitSpeed} cur=${info.currentSpeed} over=${info.overSpeed}")
            }
        }.onFailure {
            BridgeLogger.log("Bridge", "handleSpeedLimit failed: ${it.message}")
        }
    }

    private fun handleNaviStatus(resultJson: String?) {
        BridgeLogger.log("Bridge", "[NAVI_STATUS] raw='$resultJson'")
        val normalized = resultJson?.trim()?.removeSurrounding("\"")?.lowercase() ?: return
        // Baidu: 1/"true" = navigating (starts HEV green leaf via XSFNaviService), 0/"false" = stopped
        when (normalized) {
            "1", "true" -> markNavigating(true, "navi_status")
            "0", "false" -> markNavigating(false, "navi_status")
        }
    }

    private fun postMapStatus(status: Int) {
        runCatching {
            val statusClass = XposedHelpers.findClass("ecarx.naviservice.map.entity.MapStatusInfo", classLoader)
            val entity = XposedHelpers.newInstance(statusClass, VENDOR_BAIDU)
            XposedHelpers.callMethod(entity, "setStatus", status)
            postBusEvent(EVT_MAP_STATUS, entity)
            BridgeLogger.log("Bridge", "[BRIDGE->E02] bz(2002) status=$status")
        }.onFailure {
            BridgeLogger.log("Bridge", "postMapStatus($status) failed: ${it.message}")
        }
    }

    private fun getOrCreateGuideInfo(): Any? {
        cachedGuideInfo?.let { return it }
        return runCatching {
            val cls = XposedHelpers.findClass("ecarx.naviservice.map.entity.MapGuideInfo", classLoader)
            XposedHelpers.newInstance(cls, VENDOR_BAIDU).also { cachedGuideInfo = it }
        }.getOrNull()
    }

    private fun postBusEvent(code: Int, payload: Any) {
        val busClass = XposedHelpers.findClass("ecarx.naviservice.d.e", classLoader)
        val bzClass = XposedHelpers.findClass("ecarx.naviservice.map.bz", classLoader)
        val bus = XposedHelpers.callStaticMethod(busClass, "a")
        val event = XposedHelpers.newInstance(bzClass, code, payload)
        XposedHelpers.callMethod(bus, "a", event)
    }

    private fun convertE02PoiToBaidu(e02Poi: Any): BaseSearchPoi {
        val name = runCatching { XposedHelpers.callMethod(e02Poi, "getName") as? String }.getOrNull().orEmpty()
        val address = runCatching { XposedHelpers.callMethod(e02Poi, "getAddress") as? String }.getOrNull().orEmpty()
        val uid = runCatching { XposedHelpers.callMethod(e02Poi, "getUid") as? String }.getOrNull().orEmpty()
        val latLng = runCatching { XposedHelpers.callMethod(e02Poi, "getLatLng") }.getOrNull()
        val lat = latLng?.let { runCatching { XposedHelpers.callMethod(it, "getLatitude") as? Double }.getOrNull() } ?: 0.0
        val lng = latLng?.let { runCatching { XposedHelpers.callMethod(it, "getLongitude") as? Double }.getOrNull() } ?: 0.0
        return BaseSearchPoi(
            uid = uid,
            name = name,
            address = address,
            location = GeoPoint(lat = lat, lng = lng),
        )
    }

    private fun invokeSuccess(proxy: Any, model: Any, observer: Any) {
        runCatching {
            XposedHelpers.callMethod(proxy, "b", model, observer)
        }.onFailure {
            BridgeLogger.log("Bridge", "invokeSuccess failed: ${it.message}")
        }
    }

    private fun invokeFail(proxy: Any, model: Any, code: Int, message: String, observer: Any) {
        BridgeLogger.log("Bridge", "[BRIDGE->E02] FAIL code=$code msg='$message'")
        runCatching {
            XposedHelpers.callMethod(proxy, "a", model, code, message, observer)
        }.onFailure {
            BridgeLogger.log("Bridge", "invokeFail failed: ${it.message}")
        }
    }

    companion object {
        private const val VENDOR_BAIDU = 1
        private const val EVT_GUIDE_INFO = 2000
        private const val EVT_SPEED_LIMIT = 2001
        private const val EVT_MAP_STATUS = 2002
        private const val EVT_LANE_INFO = 2009

        private const val STATUS_CONNECTED = 8
        private const val STATUS_DISCONNECTED = 9
        private const val STATUS_NAVI_START = 16
        private const val STATUS_NAVI_STOP = 17

        private const val ERR_NOT_READY = 10020
        private const val ERR_TIMEOUT = 10022
        private const val ERR_NO_RESULT = 10023
        private const val ERR_UNSUPPORTED_VIA_ACTION = 10028
        private const val SEARCH_TIMEOUT_MS = 10_000L
        private const val SUBSCRIBE_RETRY_DELAY_MS = 2_000L
        private const val MAX_SUBSCRIBE_RETRIES = 20
    }
}
