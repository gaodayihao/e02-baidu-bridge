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
import de.robv.android.xposed.XposedBridge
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
) {
    private val codec = BaiduProtocolCodec()
    private val lbsClient = BaiduLbsClient(context, codec)
    private val ipcExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private val pendingSearches = ConcurrentHashMap<Int, PendingSearch>()
    private var cachedGuideInfo: Any? = null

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
        lbsClient.setCallback(object : BaiduLbsClient.Callback {
            override fun onConnected(workKeyBase64: String) {
                XposedBridge.log("${XposedEntry.TAG}: LBS connected inside XSFNaviService")
                ipcExecutor.execute {
                    subscribeCoreListeners()
                    postMapStatus(STATUS_CONNECTED)
                }
            }

            override fun onDisconnected() {
                XposedBridge.log("${XposedEntry.TAG}: LBS disconnected inside XSFNaviService")
                postMapStatus(STATUS_DISCONNECTED)
            }

            override fun onEvent(response: ApiResponse) {
                handleAsyncEvent(response)
            }

            override fun onError(message: String, cause: Throwable?) {
                XposedBridge.log("${XposedEntry.TAG}: LBS error: $message (${cause?.message})")
            }
        })

        ipcExecutor.execute {
            runCatching { BaiduLbsClient.startColdBootService(context) }
                .onFailure { XposedBridge.log("${XposedEntry.TAG}: coldBoot FGS failed: ${it.message}") }
        }
        val bound = lbsClient.bind()
        XposedBridge.log("${XposedEntry.TAG}: BaiduBridgeController.start() bind=$bound")
    }

    fun destroy() {
        pendingSearches.clear()
        runCatching { lbsClient.unbind() }
        ipcExecutor.shutdownNow()
    }

    private fun subscribeCoreListeners() {
        for (fn in coreListeners) {
            runCatching {
                val resp = lbsClient.addListener(fn)
                XposedBridge.log("${XposedEntry.TAG}: ADD $fn => err=${resp.errorCode}")
            }.onFailure {
                XposedBridge.log("${XposedEntry.TAG}: ADD $fn failed: ${it.message}")
            }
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
                val resp = lbsClient.keywordSearch(SearchParams(keyword = keyword, pageCount = 10))
                val taskId = codec.parseTaskId(resp.result)
                if (resp.errorCode == 0 && taskId != null) {
                    val pending = PendingSearch(proxy, requestModel, observer)
                    pendingSearches[taskId] = pending
                    mainHandler.postDelayed({
                        val stale = pendingSearches.remove(taskId)
                        if (stale != null) {
                            invokeFail(stale.proxy, stale.requestModel, ERR_TIMEOUT, "Search timeout", stale.observer)
                        }
                    }, SEARCH_TIMEOUT_MS)
                } else {
                    invokeFail(proxy, requestModel, ERR_NO_RESULT, resp.errorMessage ?: "Search error", observer)
                }
            }.onFailure {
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
            runCatching {
                val destPoi = XposedHelpers.callMethod(requestModel, "getDestPoiInfo")
                    ?: throw IllegalArgumentException("destPoiInfo is null")
                val dest = convertE02PoiToBaidu(destPoi)
                val viasRaw = XposedHelpers.callMethod(requestModel, "getViaPoiInfos") as? List<*>
                val vias = viasRaw?.mapNotNull { it?.let(::convertE02PoiToBaidu) } ?: emptyList()

                val resp = lbsClient.routePlan(RoutePlanParams(end = dest, vias = vias))
                if (resp.errorCode == 0) {
                    invokeSuccess(proxy, requestModel, observer)
                } else {
                    invokeFail(proxy, requestModel, resp.errorCode, resp.errorMessage ?: "RoutePlan failed", observer)
                }
            }.onFailure {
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
                val resp = lbsClient.addViaPoint(convertE02PoiToBaidu(viaPoi))
                if (resp.errorCode == 0) {
                    invokeSuccess(proxy, requestModel, observer)
                    runCatching {
                        val widgetHelperClass = XposedHelpers.findClass("ecarx.naviservice.widget.g", classLoader)
                        val widgetHelper = XposedHelpers.callStaticMethod(widgetHelperClass, "a", context)
                        XposedHelpers.callMethod(widgetHelper, "a", arrayListOf(viaPoi), VENDOR_BAIDU)
                    }.onFailure {
                        XposedBridge.log("${XposedEntry.TAG}: widget via sync failed: ${it.message}")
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
                    invokeFail(proxy, requestModel, ERR_NO_RESULT, "No favorite POI found", observer)
                } else {
                    val rsp = XposedHelpers.newInstance(rspClass, requestModel)
                    XposedHelpers.callMethod(rsp, "setFavoritePoiInfoList", resultList)
                    invokeSuccess(proxy, rsp, observer)
                }
            }.onFailure {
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
            runCatching {
                val poiType = XposedHelpers.callMethod(requestModel, "getPoiType") as? Int ?: 0
                val resp = lbsClient.startNaviToHomeOrCompany(isCompany = poiType != 0)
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
                invokeFail(proxy, requestModel, ERR_NO_RESULT, it.message ?: "SpecialPoiNavi exception", observer)
            }
        }
    }

    fun stopNavi() {
        ipcExecutor.execute {
            runCatching { lbsClient.stopNavi() }
        }
    }

    fun goHome() {
        ipcExecutor.execute {
            runCatching { lbsClient.startNaviToHomeOrCompany(isCompany = false) }
        }
    }

    fun goCompany() {
        ipcExecutor.execute {
            runCatching { lbsClient.startNaviToHomeOrCompany(isCompany = true) }
        }
    }

    fun openMap() {
        ipcExecutor.execute {
            runCatching { lbsClient.openMap() }
        }
    }

    // ---- Async events from Baidu 22.2.1 -> XSFNaviService ----

    private fun handleAsyncEvent(response: ApiResponse) {
        when (response.function) {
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
                val loc = item.location
                if (loc != null) {
                    val latLng = XposedHelpers.newInstance(latLngClass, loc.lat, loc.lng)
                    XposedHelpers.callMethod(poi, "setLatLng", latLng)
                }
                poiList.add(poi)
            }
            XposedHelpers.callMethod(rsp, "setPoiInfoList", poiList)
            invokeSuccess(pending.proxy, rsp, pending.observer)
        }.onFailure {
            XposedBridge.log("${XposedEntry.TAG}: build RspPoiResult failed: ${it.message}")
            invokeFail(pending.proxy, pending.requestModel, ERR_NO_RESULT, it.message ?: "Build failed", pending.observer)
        }
    }

    private fun handleTurnInfo(resultJson: String?) {
        val list: List<TurnInfo> = runCatching { codec.parseTurnInfoList(resultJson) }.getOrNull() ?: return
        val first = list.firstOrNull() ?: return
        runCatching {
            val guide = getOrCreateGuideInfo() ?: return
            val turnId = E02NavMapper.mapTurnKindToE02TurnId(first.turnKind, first.isStraight)
            XposedHelpers.callMethod(guide, "setTurnId", turnId)
            XposedHelpers.callMethod(guide, "setNextTurnDistance", first.distanceToNextTurn)
            XposedHelpers.callMethod(guide, "setNextRoadName", first.nextRoadName)
            XposedHelpers.callMethod(guide, "setCurRoadName", first.roadName)
            XposedHelpers.callMethod(guide, "setCustomTBTEnabled", false)
            postBusEvent(EVT_GUIDE_INFO, guide)
        }.onFailure {
            XposedBridge.log("${XposedEntry.TAG}: handleTurnInfo failed: ${it.message}")
        }
    }

    private fun handleRemainInfo(resultJson: String?) {
        val remain: RemainInfo = runCatching { codec.parseRemainInfo(resultJson) }.getOrNull() ?: return
        runCatching {
            val guide = getOrCreateGuideInfo() ?: return
            XposedHelpers.callMethod(guide, "setRemainDistance", remain.remainDistance)
            XposedHelpers.callMethod(guide, "setRemainTime", remain.remainTime)
            postBusEvent(EVT_GUIDE_INFO, guide)
        }.onFailure {
            XposedBridge.log("${XposedEntry.TAG}: handleRemainInfo failed: ${it.message}")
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
                for ((idx, item) in items.withIndex()) {
                    val bean = XposedHelpers.newInstance(beanClass)
                    val iconId = E02NavMapper.mapLaneItemToE02LaneIcon(item)
                    XposedHelpers.callMethod(bean, "setDrive_way_number", idx + 1)
                    XposedHelpers.callMethod(bean, "setDrive_way_lane_Back_icon", iconId.toString())
                    list.add(bean)
                }
                XposedHelpers.callMethod(lanesInfo, "setDrive_way_info", list)
            } else {
                XposedHelpers.callMethod(lanesInfo, "setDrive_way_enabled", false)
            }
            postBusEvent(EVT_LANE_INFO, lanesInfo)
        }.onFailure {
            XposedBridge.log("${XposedEntry.TAG}: handleLaneInfo failed: ${it.message}")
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
        }.onFailure {
            XposedBridge.log("${XposedEntry.TAG}: handleSpeedLimit failed: ${it.message}")
        }
    }

    private fun handleNaviStatus(resultJson: String?) {
        val state = resultJson?.trim()?.removeSurrounding("\"")?.toIntOrNull() ?: return
        // Baidu: 1 = navigating (starts HEV green leaf via XSFNaviService), 0 = stopped
        when (state) {
            1 -> postMapStatus(STATUS_NAVI_START)
            0 -> postMapStatus(STATUS_NAVI_STOP)
        }
    }

    private fun postMapStatus(status: Int) {
        runCatching {
            val statusClass = XposedHelpers.findClass("ecarx.naviservice.map.entity.MapStatusInfo", classLoader)
            val entity = XposedHelpers.newInstance(statusClass, VENDOR_BAIDU)
            XposedHelpers.callMethod(entity, "setStatus", status)
            postBusEvent(EVT_MAP_STATUS, entity)
        }.onFailure {
            XposedBridge.log("${XposedEntry.TAG}: postMapStatus($status) failed: ${it.message}")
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
            XposedBridge.log("${XposedEntry.TAG}: invokeSuccess failed: ${it.message}")
        }
    }

    private fun invokeFail(proxy: Any, model: Any, code: Int, message: String, observer: Any) {
        runCatching {
            XposedHelpers.callMethod(proxy, "a", model, code, message, observer)
        }.onFailure {
            XposedBridge.log("${XposedEntry.TAG}: invokeFail failed: ${it.message}")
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
    }
}
