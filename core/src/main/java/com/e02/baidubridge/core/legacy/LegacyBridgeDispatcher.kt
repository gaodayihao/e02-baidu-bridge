package com.e02.baidubridge.core.legacy

import com.e02.baidubridge.core.client.BaiduLbsGateway
import com.e02.baidubridge.core.protocol.ApiResponse
import com.e02.baidubridge.core.protocol.BaiduFunctions
import com.e02.baidubridge.core.protocol.BaiduProtocolCodec
import com.e02.baidubridge.core.protocol.BaseSearchPoi
import com.e02.baidubridge.core.protocol.RemainInfo
import com.e02.baidubridge.core.protocol.RoutePlanParams
import com.e02.baidubridge.core.protocol.TurnInfo
import java.util.concurrent.ConcurrentHashMap

/**
 * Pure JVM stateful dispatcher implementing the legacy INaviautoAPIService semantics
 * over [BaiduLbsGateway] and [LegacyProtocolTranslator].
 *
 * Designed so both protocol translation and state-machine edge cases (err=10 deferred
 * listener subscription, reqId callback routing, [UNHANDLED] empty-list replies,
 * mute toggle, stopNavigation status push) are fully unit-tested without Android Binder.
 */
class LegacyBridgeDispatcher(
    private val gateway: BaiduLbsGateway,
    private val codec: BaiduProtocolCodec = BaiduProtocolCodec(),
    private val translator: LegacyProtocolTranslator = LegacyProtocolTranslator(codec.gson),
    private val sink: MessageSink,
    private val scheduler: TaskScheduler,
    private val logger: (String) -> Unit = {},
    private val onEnsureConnected: () -> Unit = {},
    private val onBringBaiduToForeground: () -> Unit = {},
    private val favoriteCache: FavoriteCache = object : FavoriteCache {},
) {
    interface FavoriteCache {
        fun load(isCompany: Boolean): BaseSearchPoi? = null
        fun save(isCompany: Boolean, poi: BaseSearchPoi) {}
    }

    interface MessageSink {
        fun onMsgArrive(cmd: String, reqId: String, msg: String)
        fun onPushMsg(topic: String, msg: String)
        fun onError(reqId: String, errorCode: Int, errorMsg: String)
    }

    interface TaskScheduler {
        fun executeAsync(task: () -> Unit)
        fun postDelayed(key: String, delayMs: Long, task: () -> Unit)
        fun cancel(key: String)
    }

    private data class PendingAsyncRequest(
        val cmd: String,
        val reqId: String,
        val keyword: String = "",
        val fallbackLat: Double = 0.0,
        val fallbackLng: Double = 0.0,
    )

    private val coreListeners = listOf(
        BaiduFunctions.ADD_ON_TURN_INFO_CHANGE_LISTENER,
        BaiduFunctions.ADD_ON_REMAIN_INFO_CHANGE_LISTENER,
        BaiduFunctions.ADD_ON_LANE_INFO_CHANGE_LISTENER,
        BaiduFunctions.ADD_ON_SPEED_LIMIT_CHANGE_LISTENER,
        BaiduFunctions.ADD_ON_NAVI_STATUS_CHANGE_LISTENER,
    )

    private val pendingKeywordOrNearby = ConcurrentHashMap<Int, PendingAsyncRequest>()
    private val pendingAlongRoute = ConcurrentHashMap<Int, PendingAsyncRequest>()
    private val pendingReverseGeo = ConcurrentHashMap<Int, PendingAsyncRequest>()

    @Volatile
    var isNavigating: Boolean = false
        private set

    @Volatile
    var isMuted: Boolean = false
        private set

    @Volatile
    var trafficEnabled: Boolean = false
        private set

    @Volatile
    var mapViewMode: Int = 1
        private set

    @Volatile
    var mapZoomStatus: Int = 0
        private set

    @Volatile
    var coreListenersSubscribed: Boolean = false
        private set

    @Volatile
    private var subscribeRetryCount: Int = 0

    @Volatile
    private var lastTurnInfo: TurnInfo? = null

    @Volatile
    private var lastRemainInfo: RemainInfo? = null

    @Volatile
    private var lastSpeedLimit: Int = 0

    @Volatile
    private var lastDestinationPoi: BaseSearchPoi? = null

    // ---- Lifecycle callbacks from BaiduLbsClient ----

    fun onBaiduConnected() {
        coreListenersSubscribed = false
        subscribeRetryCount = 0
        scheduler.cancel(KEY_SUBSCRIBE_RETRY)
        logger("[LBS] connected")
        scheduler.executeAsync {
            runCatching {
                val initResp = gateway.addListener(BaiduFunctions.ADD_ON_ENGINE_INIT_STATUS_LISTENER)
                logger("[LBS] ADD ${BaiduFunctions.ADD_ON_ENGINE_INIT_STATUS_LISTENER} => err=${initResp.errorCode}")
            }.onFailure {
                logger("[LBS] ADD engine_init listener failed: ${it.message}")
            }
            trySubscribeCoreListeners("onConnected")
        }
    }

    fun onBaiduDisconnected() {
        coreListenersSubscribed = false
        subscribeRetryCount = 0
        scheduler.cancel(KEY_SUBSCRIBE_RETRY)
        pendingKeywordOrNearby.clear()
        pendingAlongRoute.clear()
        pendingReverseGeo.clear()
        clearNavigationState("disconnected")
        sink.onPushMsg(LegacyCmdConstants.CMD_INOUTMAP, """{"result":false}""")
        logger("[LBS] disconnected")
    }

    fun onBaiduAsyncEvent(response: ApiResponse) {
        when (response.function) {
            BaiduFunctions.ADD_ON_ENGINE_INIT_STATUS_LISTENER -> {
                logger("[EVENT] engine_init raw='${response.result}'")
                if (!coreListenersSubscribed) {
                    scheduler.executeAsync { trySubscribeCoreListeners("engine_init_event") }
                }
            }
            BaiduFunctions.REQUEST_KEYWORD_SEARCH,
            BaiduFunctions.REQUEST_NEAR_BY_SEARCH,
            -> handleSearchEvent(response)
            BaiduFunctions.REQUEST_ALONG_ROUTE_SEARCH -> handleAlongRouteEvent(response)
            BaiduFunctions.REQUEST_REVERSE_GEO_SEARCH -> handleReverseGeoEvent(response)
            BaiduFunctions.ADD_ON_TURN_INFO_CHANGE_LISTENER -> handleTurnInfo(response.result)
            BaiduFunctions.ADD_ON_REMAIN_INFO_CHANGE_LISTENER -> handleRemainInfo(response.result)
            BaiduFunctions.ADD_ON_LANE_INFO_CHANGE_LISTENER -> handleLaneInfo(response.result)
            BaiduFunctions.ADD_ON_SPEED_LIMIT_CHANGE_LISTENER -> handleSpeedLimit(response.result)
            BaiduFunctions.ADD_ON_NAVI_STATUS_CHANGE_LISTENER -> handleNaviStatus(response.result)
        }
    }

    // ---- Handshake & Sync queries ----

    fun authSDK(key: String?): String {
        logger("[CMD] authSDK(key='${key.orEmpty()}')")
        onEnsureConnected()
        return BRIDGE_TOKEN
    }

    fun isNaviRunning(): Boolean {
        if (!gateway.isConnected) return isNavigating
        return runCatching {
            val resp = gateway.isInNavi()
            val active = resp.errorCode == 0 && resp.isTruthyResult()
            isNavigating = active
            active
        }.getOrDefault(isNavigating)
    }

    fun getTrafficStatus(params: String?): Boolean = trafficEnabled

    fun getMapZoomStatus(params: String?): Int = mapZoomStatus

    fun getMapViewMode(params: String?): Int = mapViewMode

    fun isMapQuite(params: String?): Boolean = isMuted

    fun getRoadLimitSpeed(params: String?): Int = lastSpeedLimit

    fun getMapGuideStatus(params: String?): Int {
        if (!gateway.isConnected) return LegacyCmdConstants.GUIDE_STATUS_IDLE
        return runCatching {
            val naviResp = gateway.isInNavi()
            if (naviResp.errorCode == 0 && naviResp.isTruthyResult()) {
                isNavigating = true
                return@runCatching LegacyCmdConstants.GUIDE_STATUS_NAVI
            }
            val cruiseResp = gateway.isInCruise()
            if (cruiseResp.errorCode == 0 && cruiseResp.isTruthyResult()) {
                return@runCatching LegacyCmdConstants.GUIDE_STATUS_CRUISE
            }
            LegacyCmdConstants.GUIDE_STATUS_IDLE
        }.getOrDefault(LegacyCmdConstants.GUIDE_STATUS_IDLE)
    }

    fun doCommutePush() {
        logger("[CMD] doCommutePush (no-op)")
    }

    // ---- Search (all async via onMsgArrive) ----

    fun searchKeyword(params: String?) {
        val env = translator.parseEnvelope(params)
        val cmd = env.cmd.ifEmpty { LegacyCmdConstants.CMD_SEARCH_KEYWORD }
        val search = translator.parseKeywordSearch(params)
        scheduler.executeAsync {
            if (!ensureReadyOrReport(cmd, env.reqId)) return@executeAsync
            if (search == null) {
                // Blank keyword (e.g., card search box / bdmapauto://map/search_keyword) -> open_search_page("")
                runCatching {
                    val resp = gateway.openSearchPage("")
                    logger("[CMD] open_search_page('') err=${resp.errorCode}")
                    if (resp.errorCode != 0) {
                        val fallback = gateway.openMap()
                        logger("[CMD] open_search_page fallback open_map err=${fallback.errorCode}")
                    }
                    onBringBaiduToForeground()
                    if (env.reqId.isNotEmpty()) {
                        sink.onMsgArrive(cmd, env.reqId, "[]")
                    }
                }.onFailure {
                    logger("[CMD] open_search_page failed: ${it.message}")
                    if (env.reqId.isNotEmpty()) {
                        sink.onError(env.reqId, LegacyCmdConstants.ERROR_SERVICE, it.message ?: "open_search_page failed")
                    }
                }
                return@executeAsync
            }
            dispatchTaskSearch(cmd, env.reqId, search.keyword, pendingKeywordOrNearby) {
                gateway.keywordSearch(search)
            }
        }
    }

    fun searchNearby(params: String?) {
        val env = translator.parseEnvelope(params)
        val cmd = env.cmd.ifEmpty { LegacyCmdConstants.CMD_SEARCH_NEARBY }
        val parsed = translator.parseNearbySearch(params)
        scheduler.executeAsync {
            if (!ensureReadyOrReport(cmd, env.reqId)) return@executeAsync
            val search = if (parsed.centerPoint == null) {
                val locPoint = runCatching {
                    val resp = gateway.getCurrentLocation()
                    if (resp.errorCode == 0) codec.parseBaiduLocation(resp.result)?.point else null
                }.getOrNull()
                if (locPoint != null) parsed.copy(centerPoint = locPoint) else parsed
            } else {
                parsed
            }
            dispatchTaskSearch(cmd, env.reqId, search.keyword, pendingKeywordOrNearby) {
                gateway.nearbySearch(search)
            }
        }
    }

    fun searchAlongWay(params: String?) {
        val env = translator.parseEnvelope(params)
        val cmd = env.cmd.ifEmpty { LegacyCmdConstants.CMD_SEARCH_ALONGWAY }
        val search = translator.parseAlongWaySearch(params)
        scheduler.executeAsync {
            if (!ensureReadyOrReport(cmd, env.reqId)) return@executeAsync
            dispatchTaskSearch(cmd, env.reqId, search.keyword, pendingAlongRoute) {
                gateway.alongRouteSearch(search)
            }
        }
    }

    // ---- Route & Navigation ----

    fun routePlan(params: String?) {
        val route = translator.parseRoutePlan(params)
        if (route == null) {
            logger("[CMD] routePlan invalid params: $params")
            return
        }
        scheduler.executeAsync {
            if (!gateway.isConnected) {
                onEnsureConnected()
                logger("[CMD] routePlan dropped: Baidu LBS not connected")
                return@executeAsync
            }
            ensureCoreListenersSubscribed("routePlan")
            runCatching {
                lastDestinationPoi = route.end
                val resp = gateway.routePlan(route)
                logger("[CMD] route_plan end='${route.end.name}' vias=${route.vias.size} err=${resp.errorCode}")
                onBringBaiduToForeground()
            }.onFailure {
                logger("[CMD] route_plan failed: ${it.message}")
            }
        }
    }

    fun naviRouteHc(params: String?) {
        val isCompany = translator.parseNaviRouteHcIsCompany(params)
        scheduler.executeAsync {
            if (!gateway.isConnected) {
                onEnsureConnected()
                logger("[CMD] naviRouteHc dropped: Baidu LBS not connected")
                return@executeAsync
            }
            ensureCoreListenersSubscribed("naviRouteHc")
            runCatching {
                val cached = favoriteCache.load(isCompany)
                val live = if (cached == null) fetchHcPoi(isCompany) else null
                if (live != null) {
                    favoriteCache.save(isCompany, live)
                }
                lastDestinationPoi = cached ?: live
                val resp = gateway.startNaviToHomeOrCompany(isCompany)
                logger("[CMD] start_navi_to_homeorcompany(isCompany=$isCompany) err=${resp.errorCode}")
                if (resp.errorCode != 0) {
                    val fallbackTarget = lastDestinationPoi
                    if (fallbackTarget != null && fallbackTarget.location != null) {
                        val fbResp = gateway.routePlan(RoutePlanParams(end = fallbackTarget))
                        logger("[CMD] start_navi_to_homeorcompany fallback route_plan '${fallbackTarget.name}' err=${fbResp.errorCode}")
                    }
                }
                onBringBaiduToForeground()
            }.onFailure {
                logger("[CMD] start_navi_to_homeorcompany failed: ${it.message}")
            }
        }
    }

    fun setNaviAddViaPoint(params: String?): Boolean {
        val poi = translator.parseViaAdd(params) ?: run {
            logger("[CMD] setNaviAddViaPoint invalid params: $params")
            return false
        }
        if (!gateway.isConnected) {
            onEnsureConnected()
            logger("[CMD] setNaviAddViaPoint failed: not connected")
            return false
        }
        ensureCoreListenersSubscribed("setNaviAddViaPoint")
        return runCatching {
            val resp = gateway.addViaPoint(poi)
            logger("[CMD] add_via_point '${poi.name}' err=${resp.errorCode}")
            resp.errorCode == 0
        }.getOrElse {
            logger("[CMD] add_via_point failed: ${it.message}")
            false
        }
    }

    fun stopNavigation(params: String?) {
        scheduler.executeAsync {
            if (!gateway.isConnected) {
                onEnsureConnected()
                logger("[CMD] stopNavigation dropped: not connected")
                return@executeAsync
            }
            runCatching {
                val resp = gateway.stopNavi()
                logger("[CMD] stop_navi err=${resp.errorCode}")
                if (resp.errorCode == 0 || resp.errorCode == ERR_INVALID_STATE) {
                    clearNavigationState("stop_navi", forcePush = true)
                }
            }.onFailure {
                logger("[CMD] stop_navi failed: ${it.message}")
            }
        }
    }

    fun selectRoute(params: String?) {
        val param = translator.parseSelectRoute(params)
        scheduler.executeAsync {
            if (!gateway.isConnected) {
                onEnsureConnected()
                return@executeAsync
            }
            runCatching {
                val resp = gateway.selectRoute(param)
                logger("[CMD] select_route index=${param.index} autoNavi=${param.autoNavi} err=${resp.errorCode}")
            }.onFailure {
                logger("[CMD] select_route failed: ${it.message}")
            }
        }
    }

    fun setDefaultRouteCalcPreference(params: String?): Boolean {
        if (!gateway.isConnected) {
            onEnsureConnected()
            return false
        }
        val pref = translator.parseRoutePreference(params)
        return runCatching {
            val resp = gateway.updateRoutePlanPreference(pref)
            logger("[CMD] update_route_plan_preference pref=$pref err=${resp.errorCode}")
            resp.errorCode == 0
        }.getOrElse {
            logger("[CMD] update_route_plan_preference failed: ${it.message}")
            false
        }
    }

    // ---- Map UI & Controls ----

    fun enterMap(params: String?) {
        scheduler.executeAsync {
            if (!gateway.isConnected) {
                onEnsureConnected()
                onBringBaiduToForeground()
                return@executeAsync
            }
            runCatching {
                val resp = gateway.openMap()
                logger("[CMD] open_map err=${resp.errorCode}")
                onBringBaiduToForeground()
                if (resp.errorCode == 0) {
                    sink.onPushMsg(LegacyCmdConstants.CMD_INOUTMAP, """{"result":true}""")
                }
            }.onFailure {
                logger("[CMD] open_map failed: ${it.message}")
                onBringBaiduToForeground()
            }
        }
    }

    fun exitMap(params: String?) {
        scheduler.executeAsync {
            if (!gateway.isConnected) {
                onEnsureConnected()
                return@executeAsync
            }
            runCatching {
                val resp = gateway.backToBackground()
                logger("[CMD] back_to_background err=${resp.errorCode}")
                if (resp.errorCode == 0) {
                    sink.onPushMsg(LegacyCmdConstants.CMD_INOUTMAP, """{"result":false}""")
                }
            }.onFailure {
                logger("[CMD] back_to_background failed: ${it.message}")
            }
        }
    }

    fun setMapScale(params: String?) {
        val zoomAction = translator.parseZoomAction(params)
        if (zoomAction == null) {
            logger("[CMD] setMapScale invalid params: $params")
            return
        }
        scheduler.executeAsync {
            if (!gateway.isConnected) {
                onEnsureConnected()
                return@executeAsync
            }
            runCatching {
                val resp = gateway.zoomMap(zoomAction)
                logger("[CMD] zoom_map(action=$zoomAction) err=${resp.errorCode}")
                if (resp.errorCode == 0) {
                    mapZoomStatus = zoomAction
                    sink.onPushMsg(LegacyCmdConstants.CMD_MAPZOOM_PUSH, """{"mapZoomStatus":$mapZoomStatus}""")
                }
            }.onFailure {
                logger("[CMD] zoom_map failed: ${it.message}")
            }
        }
    }

    fun setTraffic(params: String?) {
        val enabled = translator.parseTrafficEnabled(params)
        scheduler.executeAsync {
            if (!gateway.isConnected) {
                onEnsureConnected()
                return@executeAsync
            }
            runCatching {
                val resp = gateway.setRoadCondition(enabled)
                logger("[CMD] set_road_condition($enabled) err=${resp.errorCode}")
                if (resp.isOkOrDuplicate()) {
                    trafficEnabled = enabled
                    sink.onPushMsg(LegacyCmdConstants.CMD_TRAFFICONOFF_PUSH, """{"itsOn":$enabled}""")
                }
            }.onFailure {
                logger("[CMD] set_road_condition failed: ${it.message}")
            }
        }
    }

    fun setMapMode(params: String?) {
        val mode = translator.parseMapShowMode(params)
        scheduler.executeAsync {
            if (!gateway.isConnected) {
                onEnsureConnected()
                return@executeAsync
            }
            runCatching {
                val resp = gateway.setMapShowMode(mode)
                logger("[CMD] set_map_show_mode($mode) err=${resp.errorCode}")
                if (resp.isOkOrDuplicate()) {
                    mapViewMode = mode
                    sink.onPushMsg(LegacyCmdConstants.CMD_ROUTEVIEW_PUSH, """{"isNorth":${mode == 0}}""")
                }
            }.onFailure {
                logger("[CMD] set_map_show_mode failed: ${it.message}")
            }
        }
    }

    /**
     * Original NaviautoAPIManager.setMapQuite() is a no-arg toggle (empty JSON).
     * Maintain local isMuted state and call set_ttsopen(!isMuted).
     */
    fun setMapQuite(params: String?): Boolean {
        if (!gateway.isConnected) {
            onEnsureConnected()
            return false
        }
        val targetMuted = !isMuted
        val ttsOpen = !targetMuted
        return runCatching {
            val resp = gateway.setTtsOpen(ttsOpen)
            logger("[CMD] setMapQuite toggle muted=$targetMuted (set_ttsopen=$ttsOpen) err=${resp.errorCode}")
            if (resp.isOkOrDuplicate()) {
                isMuted = targetMuted
                sink.onPushMsg(LegacyCmdConstants.CMD_QUIET_STATE_PUSH, """{"isQuiet":$targetMuted}""")
                true
            } else {
                false
            }
        }.getOrElse {
            logger("[CMD] set_ttsopen failed: ${it.message}")
            false
        }
    }

    // ---- Favorites, Location & Guide Info ----

    fun getFavoriteList(params: String?) {
        val env = translator.parseEnvelope(params)
        val cmd = env.cmd.ifEmpty { LegacyCmdConstants.CMD_GETFAVORITELIST }
        scheduler.executeAsync {
            if (!gateway.isConnected) {
                onEnsureConnected()
                val cachedHome = favoriteCache.load(isCompany = false)
                val cachedOffice = favoriteCache.load(isCompany = true)
                sink.onMsgArrive(cmd, env.reqId, translator.toFavoriteListJson(cachedHome, cachedOffice))
                return@executeAsync
            }
            ensureCoreListenersSubscribed("getFavoriteList")
            val homePoi = fetchHcPoi(isCompany = false)
            val officePoi = fetchHcPoi(isCompany = true)
            if (homePoi != null) favoriteCache.save(isCompany = false, poi = homePoi)
            if (officePoi != null) favoriteCache.save(isCompany = true, poi = officePoi)
            val resolvedHome = homePoi ?: favoriteCache.load(isCompany = false)
            val resolvedOffice = officePoi ?: favoriteCache.load(isCompany = true)
            val json = translator.toFavoriteListJson(resolvedHome, resolvedOffice)
            logger(
                "[CMD] getFavoriteList home=${resolvedHome != null} office=${resolvedOffice != null} " +
                    "(liveHome=${homePoi != null} liveOffice=${officePoi != null})",
            )
            sink.onMsgArrive(cmd, env.reqId, json)
        }
    }

    fun addFavoriteInfo(params: String?) {
        val env = translator.parseEnvelope(params)
        val cmd = env.cmd.ifEmpty { LegacyCmdConstants.CMD_ADDFAVORITEINFO }
        val hcParams = translator.parseAddFavoriteHc(params)
        scheduler.executeAsync {
            if (hcParams == null) {
                if (env.reqId.isNotEmpty()) {
                    sink.onError(env.reqId, LegacyCmdConstants.ERROR_PARAMS_FORMAT, "Invalid favorite payload")
                }
                return@executeAsync
            }
            if (!ensureReadyOrReport(cmd, env.reqId)) return@executeAsync
            runCatching {
                val resp = gateway.setHomeOrCompanyInfo(hcParams)
                logger("[CMD] set_hcinfo hcType=${hcParams.hcType} name='${hcParams.hcInfo.name}' err=${resp.errorCode}")
                if (resp.errorCode == 0) {
                    favoriteCache.save(isCompany = hcParams.hcType == 1, poi = hcParams.hcInfo)
                    sink.onMsgArrive(cmd, env.reqId, """{"result":true}""")
                } else {
                    sink.onError(env.reqId, LegacyCmdConstants.ERROR_CMD_NOT_EXECUTE, resp.errorMessage ?: "set_hcinfo failed")
                }
            }.onFailure {
                logger("[CMD] set_hcinfo failed: ${it.message}")
                sink.onError(env.reqId, LegacyCmdConstants.ERROR_SERVICE, it.message ?: "set_hcinfo exception")
            }
        }
    }

    fun getGuideInfo(params: String?) {
        val env = translator.parseEnvelope(params)
        val cmd = env.cmd.ifEmpty { LegacyCmdConstants.CMD_GETGUIDEINFO }
        val json = translator.toGuideInfoDataJson(lastTurnInfo, lastRemainInfo)
        sink.onMsgArrive(cmd, env.reqId, json)
    }

    fun getRouteInfo(params: String?) {
        val env = translator.parseEnvelope(params)
        val cmd = env.cmd.ifEmpty { LegacyCmdConstants.CMD_GETROUTEINFO }
        scheduler.executeAsync {
            var totalDist = lastRemainInfo?.remainDistance ?: 0
            var totalTime = lastRemainInfo?.remainTime ?: 0
            if (gateway.isConnected) {
                runCatching {
                    val distResp = gateway.getRouteTotalDistance()
                    if (distResp.errorCode == 0) {
                        distResp.result?.trim()?.removeSurrounding("\"")?.toIntOrNull()?.let {
                            if (it > 0) totalDist = it
                        }
                    }
                }
                runCatching {
                    val timeResp = gateway.getRouteTotalTime()
                    if (timeResp.errorCode == 0) {
                        timeResp.result?.trim()?.removeSurrounding("\"")?.toIntOrNull()?.let {
                            if (it > 0) totalTime = it
                        }
                    }
                }
            }
            val dest = lastDestinationPoi
            val json = translator.toRouteDetailInfoJson(dest, totalDist, totalTime)
            logger("[CMD] getRouteInfo dist=$totalDist time=$totalTime dest='${dest?.name.orEmpty()}'")
            sink.onMsgArrive(cmd, env.reqId, json)
        }
    }

    fun getLastLocation(params: String?) {
        val env = translator.parseEnvelope(params)
        val cmd = env.cmd.ifEmpty { LegacyCmdConstants.CMD_GETLASTLOCATIONINFO }
        scheduler.executeAsync {
            if (!gateway.isConnected) {
                onEnsureConnected()
                sink.onMsgArrive(cmd, env.reqId, translator.toAntiGeoInfoFromLocationJson(null))
                return@executeAsync
            }
            ensureCoreListenersSubscribed("getLastLocation")
            runCatching {
                val resp = gateway.getCurrentLocation()
                val loc = if (resp.errorCode == 0) codec.parseBaiduLocation(resp.result) else null
                logger("[CMD] get_current_location err=${resp.errorCode} hasPoint=${loc?.point != null}")
                sink.onMsgArrive(cmd, env.reqId, translator.toAntiGeoInfoFromLocationJson(loc))
            }.onFailure {
                logger("[CMD] get_current_location failed: ${it.message}")
                sink.onMsgArrive(cmd, env.reqId, translator.toAntiGeoInfoFromLocationJson(null))
            }
        }
    }

    fun reverseGeoCode(params: String?) {
        val env = translator.parseEnvelope(params)
        val cmd = env.cmd.ifEmpty { LegacyCmdConstants.CMD_ANTI_GEO }
        val param = translator.parseReverseGeoParam(params)
        scheduler.executeAsync {
            if (param == null) {
                if (env.reqId.isNotEmpty()) {
                    sink.onError(env.reqId, LegacyCmdConstants.ERROR_PARAMS_FORMAT, "Missing lat/lng")
                }
                return@executeAsync
            }
            if (!ensureReadyOrReport(cmd, env.reqId)) return@executeAsync
            runCatching {
                val resp = gateway.reverseGeoSearch(param)
                val taskId = codec.parseTaskId(resp.result)
                logger("[CMD] request_reverse_geo_search err=${resp.errorCode} taskId=$taskId")
                if (resp.errorCode == 0 && taskId != null) {
                    val timeoutKey = "rgeo_$taskId"
                    pendingReverseGeo[taskId] = PendingAsyncRequest(
                        cmd = cmd,
                        reqId = env.reqId,
                        fallbackLat = param.point.lat,
                        fallbackLng = param.point.lng,
                    )
                    scheduler.postDelayed(timeoutKey, SEARCH_TIMEOUT_MS) {
                        val stale = pendingReverseGeo.remove(taskId)
                        if (stale != null) {
                            sink.onMsgArrive(
                                stale.cmd,
                                stale.reqId,
                                translator.toAntiGeoInfoJson(null, stale.fallbackLat, stale.fallbackLng),
                            )
                        }
                    }
                } else {
                    sink.onMsgArrive(
                        cmd,
                        env.reqId,
                        translator.toAntiGeoInfoJson(null, param.point.lat, param.point.lng),
                    )
                }
            }.onFailure {
                logger("[CMD] request_reverse_geo_search failed: ${it.message}")
                sink.onMsgArrive(
                    cmd,
                    env.reqId,
                    translator.toAntiGeoInfoJson(null, param.point.lat, param.point.lng),
                )
            }
        }
    }

    // ---- Unhandled fallback ----

    fun handleUnhandled(methodName: String, params: String?, isAsyncQuery: Boolean = false) {
        logger("[UNHANDLED] $methodName args=$params")
        if (isAsyncQuery) {
            val env = translator.parseEnvelope(params)
            val cmd = env.cmd.ifEmpty { methodName }
            if (env.reqId.isNotEmpty() || env.cmd.isNotEmpty()) {
                // Always reply "[]" to prevent a.java's f2804a callback table from leaking.
                sink.onMsgArrive(cmd, env.reqId, "[]")
            }
        }
    }

    // ---- Internal helpers ----

    private fun dispatchTaskSearch(
        cmd: String,
        reqId: String,
        keyword: String,
        pendingMap: ConcurrentHashMap<Int, PendingAsyncRequest>,
        call: () -> ApiResponse,
    ) {
        runCatching {
            val resp = call()
            val taskId = codec.parseTaskId(resp.result)
            logger("[CMD] $cmd kw='$keyword' err=${resp.errorCode} taskId=$taskId")
            if (resp.errorCode == 0 && taskId != null) {
                val timeoutKey = "search_${pendingMap.hashCode()}_$taskId"
                pendingMap[taskId] = PendingAsyncRequest(cmd = cmd, reqId = reqId, keyword = keyword)
                scheduler.postDelayed(timeoutKey, SEARCH_TIMEOUT_MS) {
                    val stale = pendingMap.remove(taskId)
                    if (stale != null) {
                        logger("[TIMEOUT] $cmd taskId=$taskId")
                        sink.onMsgArrive(stale.cmd, stale.reqId, "[]")
                    }
                }
            } else {
                sink.onMsgArrive(cmd, reqId, "[]")
            }
        }.onFailure {
            logger("[CMD] $cmd failed: ${it.message}")
            sink.onMsgArrive(cmd, reqId, "[]")
        }
    }

    private fun handleSearchEvent(response: ApiResponse) {
        val result = runCatching { codec.parseSearchResult(response.result) }.getOrNull() ?: return
        val pending = pendingKeywordOrNearby.remove(result.taskId) ?: return
        scheduler.cancel("search_${pendingKeywordOrNearby.hashCode()}_${result.taskId}")
        val json = translator.toPoiSearchResultListJson(result.datas)
        logger("[EVENT] ${pending.cmd} taskId=${result.taskId} count=${result.datas.size}")
        sink.onMsgArrive(pending.cmd, pending.reqId, json)
    }

    private fun handleAlongRouteEvent(response: ApiResponse) {
        val result = runCatching { codec.parseAlongRouteSingleResult(response.result) }.getOrNull() ?: return
        val pending = pendingAlongRoute.remove(result.taskId) ?: return
        scheduler.cancel("search_${pendingAlongRoute.hashCode()}_${result.taskId}")
        val json = translator.toAlongSearchDataJson(pending.keyword, result.data)
        logger("[EVENT] ${pending.cmd} taskId=${result.taskId} count=${result.data?.pois?.size ?: 0}")
        sink.onMsgArrive(pending.cmd, pending.reqId, json)
    }

    private fun handleReverseGeoEvent(response: ApiResponse) {
        val result = runCatching { codec.parseReverseGeoSingleResult(response.result) }.getOrNull() ?: return
        val pending = pendingReverseGeo.remove(result.taskId) ?: return
        scheduler.cancel("rgeo_${result.taskId}")
        val json = translator.toAntiGeoInfoJson(result.data, pending.fallbackLat, pending.fallbackLng)
        logger("[EVENT] ${pending.cmd} taskId=${result.taskId} addr='${result.data?.address}'")
        sink.onMsgArrive(pending.cmd, pending.reqId, json)
    }

    private fun handleTurnInfo(resultJson: String?) {
        if (!isNavigating) return
        val first = runCatching { codec.parseTurnInfoList(resultJson) }.getOrNull()?.firstOrNull() ?: return
        lastTurnInfo = first
        sink.onPushMsg(
            LegacyCmdConstants.TOPIC_BRIDGE_TBT,
            translator.toBridgeTbtPushJson(lastTurnInfo, lastRemainInfo),
        )
    }

    private fun handleRemainInfo(resultJson: String?) {
        if (!isNavigating) return
        val remain = runCatching { codec.parseRemainInfo(resultJson) }.getOrNull() ?: return
        lastRemainInfo = remain
        sink.onPushMsg(
            LegacyCmdConstants.TOPIC_BRIDGE_TBT,
            translator.toBridgeTbtPushJson(lastTurnInfo, lastRemainInfo),
        )
    }

    private fun handleLaneInfo(resultJson: String?) {
        if (!isNavigating) return
        val param = runCatching { codec.parseLaneInfoParam(resultJson) }.getOrNull() ?: return
        sink.onPushMsg(
            LegacyCmdConstants.TOPIC_BRIDGE_LANE,
            translator.toBridgeLanePushJson(param),
        )
    }

    private fun handleSpeedLimit(resultJson: String?) {
        val info = runCatching { codec.parseSpeedLimitInfo(resultJson) }.getOrNull() ?: return
        lastSpeedLimit = info.limitSpeed
        sink.onPushMsg(
            LegacyCmdConstants.TOPIC_BRIDGE_SPEED,
            translator.toBridgeSpeedPushJson(info.limitSpeed),
        )
    }

    private fun handleNaviStatus(resultJson: String?) {
        val normalized = resultJson?.trim()?.removeSurrounding("\"")?.lowercase() ?: return
        when (normalized) {
            "1", "true" -> markNavigating(true, "navi_status")
            "0", "false" -> clearNavigationState("navi_status")
        }
    }

    private fun clearNavigationState(source: String, forcePush: Boolean = false) {
        lastTurnInfo = null
        lastRemainInfo = null
        lastDestinationPoi = null
        if (isNavigating || forcePush) {
            isNavigating = false
            logger("[NAVI_STATE] navigating=false source=$source")
            sink.onPushMsg(LegacyCmdConstants.CMD_STARTSTOPNAVIPUSH, """{"isInNavi":false}""")
            sink.onPushMsg(LegacyCmdConstants.TOPIC_BRIDGE_LANE, """{"enabled":false,"lanes":[]}""")
        }
    }

    private fun markNavigating(active: Boolean, source: String) {
        if (active == isNavigating) return
        isNavigating = active
        logger("[NAVI_STATE] navigating=$active source=$source")
        sink.onPushMsg(LegacyCmdConstants.CMD_STARTSTOPNAVIPUSH, """{"isInNavi":$active}""")
    }

    private fun fetchHcPoi(isCompany: Boolean): BaseSearchPoi? {
        return runCatching {
            val resp = gateway.getHomeOrCompanyInfo(isCompany)
            if (resp.errorCode == 0) codec.parseBaseSearchPoi(resp.result) else null
        }.getOrNull()
    }

    private fun ensureReadyOrReport(cmd: String, reqId: String): Boolean {
        if (!gateway.isConnected) {
            onEnsureConnected()
            if (reqId.isNotEmpty()) {
                sink.onError(reqId, LegacyCmdConstants.ERROR_SERVICE_DISCONNECT, "Baidu LBS not connected")
            }
            return false
        }
        ensureCoreListenersSubscribed(cmd)
        return true
    }

    private fun ensureCoreListenersSubscribed(trigger: String) {
        if (!coreListenersSubscribed && gateway.isConnected) {
            trySubscribeCoreListeners(trigger)
        }
    }

    private fun trySubscribeCoreListeners(trigger: String) {
        if (!gateway.isConnected || coreListenersSubscribed) return
        val initResp = runCatching { gateway.isEngineInit() }.getOrNull()
        val ready = initResp != null && initResp.errorCode == 0 && initResp.isTruthyResult()
        if (!ready) {
            logger("[INIT] is_engine_init err=${initResp?.errorCode} result='${initResp?.result}' (trigger=$trigger) -> defer")
            scheduleSubscribeRetry()
            return
        }
        var allOk = true
        for (fn in coreListeners) {
            val resp = runCatching { gateway.addListener(fn) }.getOrNull()
            logger("[INIT] ADD $fn => err=${resp?.errorCode}")
            if (resp == null || resp.errorCode != 0) allOk = false
        }
        if (allOk) {
            coreListenersSubscribed = true
            scheduler.cancel(KEY_SUBSCRIBE_RETRY)
            logger("[INIT] core listeners active (trigger=$trigger)")
            val naviResp = runCatching { gateway.isInNavi() }.getOrNull()
            if (naviResp != null && naviResp.errorCode == 0 && naviResp.isTruthyResult()) {
                markNavigating(true, "is_in_navi")
            }
        } else {
            scheduleSubscribeRetry()
        }
    }

    private fun scheduleSubscribeRetry() {
        if (coreListenersSubscribed || !gateway.isConnected) return
        if (subscribeRetryCount >= MAX_SUBSCRIBE_RETRIES) {
            logger("[INIT] core listeners retry exhausted ($subscribeRetryCount)")
            return
        }
        subscribeRetryCount += 1
        scheduler.postDelayed(KEY_SUBSCRIBE_RETRY, SUBSCRIBE_RETRY_DELAY_MS) {
            if (!gateway.isConnected || coreListenersSubscribed) return@postDelayed
            scheduler.executeAsync {
                trySubscribeCoreListeners("retry_$subscribeRetryCount")
            }
        }
    }

    private fun ApiResponse.isTruthyResult(): Boolean {
        val raw = result?.trim()?.removeSurrounding("\"")?.lowercase() ?: return false
        return raw == "true" || raw == "1"
    }

    private fun ApiResponse.isOkOrDuplicate(): Boolean =
        errorCode == 0 || errorCode == ERR_DUPLICATE

    companion object {
        const val BRIDGE_TOKEN = "e02-bridge-token"
        const val SEARCH_TIMEOUT_MS = 10_000L
        const val SUBSCRIBE_RETRY_DELAY_MS = 2_000L
        const val MAX_SUBSCRIBE_RETRIES = 20
        const val ERR_INVALID_STATE = 8
        const val ERR_DUPLICATE = 13
        private const val KEY_SUBSCRIBE_RETRY = "subscribe_retry"
    }
}
