package com.e02.baidubridge.core.legacy

import com.e02.baidubridge.core.client.BaiduLbsGateway
import com.e02.baidubridge.core.protocol.AntiGeoParam
import com.e02.baidubridge.core.protocol.ApiResponse
import com.e02.baidubridge.core.protocol.BaiduFunctions
import com.e02.baidubridge.core.protocol.BaseSearchPoi
import com.e02.baidubridge.core.protocol.HCInfoParams
import com.e02.baidubridge.core.protocol.RoutePlanParams
import com.e02.baidubridge.core.protocol.SearchParams
import com.e02.baidubridge.core.protocol.SelectRouteParam
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LegacyBridgeDispatcherTest {

    private class FakeGateway : BaiduLbsGateway {
        override var isConnected: Boolean = true
        var engineReady: Boolean = false
        var inNavi: Boolean = false
        var inCruise: Boolean = false
        var nextTaskId: Int = 10
        val addedListeners = mutableListOf<String>()
        val calls = mutableListOf<String>()
        var homePoiJson: String? = null
        var officePoiJson: String? = null
        var locationJson: String = """{"point":{"lat":30.2,"lng":120.1}}"""

        override fun isEngineInit(): ApiResponse =
            if (engineReady) ApiResponse(errorCode = 0, result = "true")
            else ApiResponse(errorCode = 10, errorMessage = "MAP_ENGINE_NOT_INIT")

        override fun isInNavi(): ApiResponse = ApiResponse(errorCode = 0, result = inNavi.toString())
        override fun isInCruise(): ApiResponse = ApiResponse(errorCode = 0, result = inCruise.toString())

        override fun addListener(addFunction: String, data: String?): ApiResponse {
            addedListeners.add(addFunction)
            return ApiResponse(errorCode = 0)
        }

        override fun removeListener(removeFunction: String, addFunction: String, data: String?): ApiResponse {
            return ApiResponse(errorCode = 0)
        }

        override fun routePlan(params: RoutePlanParams): ApiResponse {
            calls.add("route_plan:${params.end.name}:${params.vias.size}")
            return ApiResponse(errorCode = 0)
        }

        override fun addViaPoint(poi: BaseSearchPoi): ApiResponse {
            calls.add("add_via_point:${poi.name}")
            return ApiResponse(errorCode = 0)
        }

        override fun keywordSearch(params: SearchParams): ApiResponse {
            val id = nextTaskId++
            calls.add("keyword:${params.keyword}:$id")
            return ApiResponse(errorCode = 0, result = id.toString())
        }

        var lastNearbyParams: SearchParams? = null

        override fun nearbySearch(params: SearchParams): ApiResponse {
            val id = nextTaskId++
            lastNearbyParams = params
            calls.add("nearby:${params.keyword}:$id")
            return ApiResponse(errorCode = 0, result = id.toString())
        }

        override fun alongRouteSearch(params: SearchParams): ApiResponse {
            val id = nextTaskId++
            calls.add("along:${params.keyword}:$id")
            return ApiResponse(errorCode = 0, result = id.toString())
        }

        override fun reverseGeoSearch(params: AntiGeoParam): ApiResponse {
            val id = nextTaskId++
            calls.add("rgeo:${params.point.lat},${params.point.lng}:$id")
            return ApiResponse(errorCode = 0, result = id.toString())
        }

        var routeTotalDistanceJson: String = "0"
        var routeTotalTimeJson: String = "0"

        override fun getCurrentLocation(): ApiResponse = ApiResponse(errorCode = 0, result = locationJson)
        override fun getRouteTotalDistance(): ApiResponse = ApiResponse(errorCode = 0, result = routeTotalDistanceJson)
        override fun getRouteTotalTime(): ApiResponse = ApiResponse(errorCode = 0, result = routeTotalTimeJson)

        var stopNaviErrCode: Int = 0

        override fun stopNavi(): ApiResponse {
            calls.add("stop_navi")
            return ApiResponse(errorCode = stopNaviErrCode)
        }

        override fun selectRoute(params: SelectRouteParam): ApiResponse {
            calls.add("select_route:${params.index}:${params.autoNavi}")
            return ApiResponse(errorCode = 0)
        }

        override fun updateRoutePlanPreference(preference: Int): ApiResponse {
            calls.add("pref:$preference")
            return ApiResponse(errorCode = 0)
        }

        var roadConditionErrCode: Int = 0
        var mapShowModeErrCode: Int = 0
        var ttsOpenErrCode: Int = 0

        override fun setTtsOpen(open: Boolean): ApiResponse {
            calls.add("tts:$open")
            return ApiResponse(errorCode = ttsOpenErrCode)
        }

        override fun openMap(): ApiResponse {
            calls.add("open_map")
            return ApiResponse(errorCode = 0)
        }

        override fun backToBackground(): ApiResponse {
            calls.add("back_to_background")
            return ApiResponse(errorCode = 0)
        }

        override fun openSearchPage(keyword: String): ApiResponse {
            calls.add("open_search_page:$keyword")
            return ApiResponse(errorCode = 0)
        }

        override fun zoomMap(zoomAction: Int): ApiResponse {
            calls.add("zoom:$zoomAction")
            return ApiResponse(errorCode = 0)
        }

        override fun setRoadCondition(enabled: Boolean): ApiResponse {
            calls.add("traffic:$enabled")
            return ApiResponse(errorCode = roadConditionErrCode)
        }

        override fun setMapShowMode(mode: Int): ApiResponse {
            calls.add("mode:$mode")
            return ApiResponse(errorCode = mapShowModeErrCode)
        }

        var hcNaviErrCode: Int = 0

        override fun startNaviToHomeOrCompany(isCompany: Boolean): ApiResponse {
            calls.add("hc_navi:$isCompany")
            return ApiResponse(errorCode = hcNaviErrCode)
        }

        override fun getHomeOrCompanyInfo(isCompany: Boolean): ApiResponse {
            val raw = if (isCompany) officePoiJson else homePoiJson
            return if (raw != null) ApiResponse(errorCode = 0, result = raw)
            else ApiResponse(errorCode = 1)
        }

        override fun setHomeOrCompanyInfo(params: HCInfoParams): ApiResponse {
            calls.add("set_hc:${params.hcType}:${params.hcInfo.name}")
            return ApiResponse(errorCode = 0)
        }
    }

    private class FakeSink : LegacyBridgeDispatcher.MessageSink {
        val arrived = mutableListOf<Triple<String, String, String>>()
        val pushed = mutableListOf<Pair<String, String>>()
        val errors = mutableListOf<Triple<String, Int, String>>()

        override fun onMsgArrive(cmd: String, reqId: String, msg: String) {
            arrived.add(Triple(cmd, reqId, msg))
        }

        override fun onPushMsg(topic: String, msg: String) {
            pushed.add(topic to msg)
        }

        override fun onError(reqId: String, errorCode: Int, errorMsg: String) {
            errors.add(Triple(reqId, errorCode, errorMsg))
        }
    }

    private class FakeScheduler : LegacyBridgeDispatcher.TaskScheduler {
        val delayed = linkedMapOf<String, () -> Unit>()

        override fun executeAsync(task: () -> Unit) {
            task()
        }

        override fun postDelayed(key: String, delayMs: Long, task: () -> Unit) {
            delayed[key] = task
        }

        override fun cancel(key: String) {
            delayed.remove(key)
        }

        fun runDelayed(key: String) {
            delayed.remove(key)?.invoke()
        }
    }

    private lateinit var gateway: FakeGateway
    private lateinit var sink: FakeSink
    private lateinit var scheduler: FakeScheduler
    private val logs = mutableListOf<String>()
    private var ensureConnectedCount = 0
    private var bringToForegroundCount = 0
    private val cachedFavorites = mutableMapOf<Boolean, BaseSearchPoi>()
    private lateinit var dispatcher: LegacyBridgeDispatcher
    private val gson = Gson()

    @Before
    fun setUp() {
        gateway = FakeGateway()
        sink = FakeSink()
        scheduler = FakeScheduler()
        logs.clear()
        ensureConnectedCount = 0
        bringToForegroundCount = 0
        cachedFavorites.clear()
        dispatcher = LegacyBridgeDispatcher(
            gateway = gateway,
            sink = sink,
            scheduler = scheduler,
            logger = { logs.add(it) },
            onEnsureConnected = { ensureConnectedCount++ },
            onBringBaiduToForeground = { bringToForegroundCount++ },
            favoriteCache = object : LegacyBridgeDispatcher.FavoriteCache {
                override fun load(isCompany: Boolean): BaseSearchPoi? = cachedFavorites[isCompany]
                override fun save(isCompany: Boolean, poi: BaseSearchPoi) {
                    cachedFavorites[isCompany] = poi
                }
            },
        )
    }

    @Test
    fun authSDK_emptyKey_returnsTokenAndTriggersConnect() {
        val token = dispatcher.authSDK("")
        assertEquals(LegacyBridgeDispatcher.BRIDGE_TOKEN, token)
        assertEquals(1, ensureConnectedCount)
    }

    @Test
    fun err10_defersCoreListenersUntilEngineInitEventAndSyncsNavi() {
        gateway.engineReady = false
        gateway.inNavi = true
        dispatcher.onBaiduConnected()

        assertTrue(gateway.addedListeners.contains(BaiduFunctions.ADD_ON_ENGINE_INIT_STATUS_LISTENER))
        assertFalse(dispatcher.coreListenersSubscribed)
        assertTrue(scheduler.delayed.containsKey("subscribe_retry"))

        gateway.engineReady = true
        dispatcher.onBaiduAsyncEvent(
            ApiResponse(function = BaiduFunctions.ADD_ON_ENGINE_INIT_STATUS_LISTENER, result = "true"),
        )

        assertTrue(dispatcher.coreListenersSubscribed)
        assertTrue(gateway.addedListeners.contains(BaiduFunctions.ADD_ON_TURN_INFO_CHANGE_LISTENER))
        assertTrue(gateway.addedListeners.contains(BaiduFunctions.ADD_ON_REMAIN_INFO_CHANGE_LISTENER))
        assertTrue(gateway.addedListeners.contains(BaiduFunctions.ADD_ON_LANE_INFO_CHANGE_LISTENER))
        assertTrue(gateway.addedListeners.contains(BaiduFunctions.ADD_ON_SPEED_LIMIT_CHANGE_LISTENER))
        assertTrue(gateway.addedListeners.contains(BaiduFunctions.ADD_ON_NAVI_STATUS_CHANGE_LISTENER))
        assertTrue(dispatcher.isNavigating)
        assertTrue(sink.pushed.any { it.first == LegacyCmdConstants.CMD_STARTSTOPNAVIPUSH && it.second.contains("true") })
    }

    @Test
    fun searchKeyword_blankOpensSearchPage_nonBlankCorrelatesAsyncTaskId() {
        dispatcher.searchKeyword("""{"reqId":"r0","cmd":"cmd_searchKeyword","keyword":""}""")
        assertTrue(gateway.calls.contains("open_search_page:"))
        assertEquals("[]", sink.arrived.last().third)

        dispatcher.searchKeyword("""{"reqId":"r1","cmd":"cmd_searchKeyword","keyword":"加油站"}""")
        val taskId = 10
        dispatcher.onBaiduAsyncEvent(
            ApiResponse(
                function = BaiduFunctions.REQUEST_KEYWORD_SEARCH,
                result = """{"taskId":$taskId,"datas":[{"uid":"p1","name":"中石化","address":"A路","distance":"1.2公里","location":{"lat":30.1,"lng":120.2}}]}""",
            ),
        )
        val (cmd, reqId, msg) = sink.arrived.last()
        assertEquals("cmd_searchKeyword", cmd)
        assertEquals("r1", reqId)
        val listType = object : TypeToken<List<LegacyPoiSearchResult>>() {}.type
        val pois: List<LegacyPoiSearchResult> = gson.fromJson(msg, listType)
        assertEquals(1, pois.size)
        assertEquals(1200, pois[0].distance)
    }

    @Test
    fun searchAlongWay_returnsAlongSearchDataWith1e5Coords() {
        dispatcher.searchAlongWay("""{"reqId":"ra","cmd":"cmd_searchAlongway","keyword":"充电站"}""")
        dispatcher.onBaiduAsyncEvent(
            ApiResponse(
                function = BaiduFunctions.REQUEST_ALONG_ROUTE_SEARCH,
                result = """{"taskId":10,"data":{"pois":[{"uid":"a1","name":"特来电","address":"B路","distanceToCurPos":800,"guidePoint":{"lat":30.25,"lng":120.15}}]}}""",
            ),
        )
        val data = gson.fromJson(sink.arrived.last().third, LegacyAlongSearchData::class.java)
        assertEquals("充电站", data.searchOne)
        assertEquals(1, data.size)
        assertEquals(3025000, data.mSearchPoi[0].mGuidePoint.mLatitudeE6)
        assertEquals(12015000, data.mSearchPoi[0].mGuidePoint.mLongitudeE6)
    }

    @Test
    fun setMapQuite_togglesLocalMutedStateAndCallsSetTtsOpen() {
        assertFalse(dispatcher.isMuted)
        assertTrue(dispatcher.setMapQuite("{}"))
        assertTrue(dispatcher.isMuted)
        assertEquals("tts:false", gateway.calls.last())

        assertTrue(dispatcher.setMapQuite("{}"))
        assertFalse(dispatcher.isMuted)
        assertEquals("tts:true", gateway.calls.last())
    }

    @Test
    fun stopNavigation_pushesStoppedState() {
        dispatcher.onBaiduAsyncEvent(
            ApiResponse(function = BaiduFunctions.ADD_ON_NAVI_STATUS_CHANGE_LISTENER, result = "1"),
        )
        assertTrue(dispatcher.isNavigating)

        dispatcher.stopNavigation("{}")
        assertTrue(gateway.calls.contains("stop_navi"))
        assertFalse(dispatcher.isNavigating)
        assertTrue(sink.pushed.any {
            it.first == LegacyCmdConstants.CMD_STARTSTOPNAVIPUSH && it.second == """{"isInNavi":false}"""
        })
        assertEquals(
            LegacyCmdConstants.TOPIC_BRIDGE_LANE to """{"enabled":false,"lanes":[]}""",
            sink.pushed.last(),
        )
    }

    @Test
    fun stopNavigation_err8InvalidState_clearsAndPushesStoppedState() {
        gateway.stopNaviErrCode = LegacyBridgeDispatcher.ERR_INVALID_STATE
        dispatcher.stopNavigation("{}")
        assertTrue(gateway.calls.contains("stop_navi"))
        assertFalse(dispatcher.isNavigating)
        assertTrue(sink.pushed.any {
            it.first == LegacyCmdConstants.CMD_STARTSTOPNAVIPUSH && it.second == """{"isInNavi":false}"""
        })
        assertTrue(sink.pushed.any {
            it.first == LegacyCmdConstants.TOPIC_BRIDGE_LANE && it.second == """{"enabled":false,"lanes":[]}"""
        })
    }

    @Test
    fun staleTurnRemainLane_droppedWhenNotNavigating_andClearedOnNaviExit() {
        dispatcher.onBaiduAsyncEvent(
            ApiResponse(
                function = BaiduFunctions.ADD_ON_TURN_INFO_CHANGE_LISTENER,
                result = """[{"turnKind":7,"roadName":"Old","nextRoadName":"Stale","distanceToNextTurn":500,"remainDistance":123}]""",
            ),
        )
        dispatcher.onBaiduAsyncEvent(
            ApiResponse(
                function = BaiduFunctions.ADD_ON_REMAIN_INFO_CHANGE_LISTENER,
                result = """{"remainDistance":5000,"remainTime":300}""",
            ),
        )
        dispatcher.onBaiduAsyncEvent(
            ApiResponse(
                function = BaiduFunctions.ADD_ON_LANE_INFO_CHANGE_LISTENER,
                result = """{"status":0,"laneInfo":{"itemList":[{"directionList":[{"direction":1,"validType":1}]}]}}""",
            ),
        )
        assertFalse(dispatcher.isNavigating)
        assertTrue(sink.pushed.none { it.first == LegacyCmdConstants.TOPIC_BRIDGE_TBT })
        assertTrue(sink.pushed.none { it.first == LegacyCmdConstants.TOPIC_BRIDGE_LANE })

        // Enter navi, receive turn info, then exit via navi_status=0
        dispatcher.onBaiduAsyncEvent(
            ApiResponse(function = BaiduFunctions.ADD_ON_NAVI_STATUS_CHANGE_LISTENER, result = "1"),
        )
        dispatcher.onBaiduAsyncEvent(
            ApiResponse(
                function = BaiduFunctions.ADD_ON_TURN_INFO_CHANGE_LISTENER,
                result = """[{"turnKind":7,"roadName":"A","nextRoadName":"B","distanceToNextTurn":587,"remainDistance":782}]""",
            ),
        )
        assertTrue(sink.pushed.any { it.first == LegacyCmdConstants.TOPIC_BRIDGE_TBT && it.second.contains(""""nextTurnDistance":782""") })

        sink.pushed.clear()
        dispatcher.onBaiduAsyncEvent(
            ApiResponse(function = BaiduFunctions.ADD_ON_NAVI_STATUS_CHANGE_LISTENER, result = "0"),
        )
        assertFalse(dispatcher.isNavigating)
        assertEquals(
            listOf(
                LegacyCmdConstants.CMD_STARTSTOPNAVIPUSH to """{"isInNavi":false}""",
                LegacyCmdConstants.TOPIC_BRIDGE_LANE to """{"enabled":false,"lanes":[]}""",
            ),
            sink.pushed,
        )

        // Cached turn/remain must be wiped
        dispatcher.getGuideInfo("""{"reqId":"g0","cmd":"cmd_getGuideInfo"}""")
        val guide = gson.fromJson(sink.arrived.last().third, LegacyGuideInfoData::class.java)
        assertEquals(0, guide.segRemainDistance)
        assertEquals("0", guide.routeRemainDistance)
    }

    @Test
    fun getFavoriteList_andGetLastLocation_andReverseGeoCode() {
        dispatcher.getFavoriteList("""{"reqId":"f0","cmd":"cmd_getFavoriteList"}""")
        assertEquals("[]", sink.arrived.last().third)

        gateway.homePoiJson = """{"uid":"h","name":"家","address":"家路","location":{"lat":30.1,"lng":120.1}}"""
        dispatcher.getFavoriteList("""{"reqId":"f1","cmd":"cmd_getFavoriteList"}""")
        assertTrue(sink.arrived.last().third.contains(""""mType":"home""""))

        dispatcher.getLastLocation("""{"reqId":"l1","cmd":"cmd_getLastLocationInfo"}""")
        val loc = gson.fromJson(sink.arrived.last().third, LegacyAntiGeoInfo::class.java)
        assertEquals(30.2, loc.latitude, 1e-6)
        assertEquals(120.1, loc.longitude, 1e-6)

        dispatcher.reverseGeoCode("""{"reqId":"g1","cmd":"cmd_antiGeo","lat":30.18,"lng":120.19}""")
        dispatcher.onBaiduAsyncEvent(
            ApiResponse(
                function = BaiduFunctions.REQUEST_REVERSE_GEO_SEARCH,
                result = """{"taskId":10,"data":{"address":"滨江区网商路","districtDetailInfo":{"cityId":179,"cityName":"杭州市","provinceName":"浙江省","districtName":"滨江区"}}}""",
            ),
        )
        val rgeo = gson.fromJson(sink.arrived.last().third, LegacyAntiGeoInfo::class.java)
        assertEquals("滨江区网商路", rgeo.address)
        assertEquals(179, rgeo.cityCode)
    }

    @Test
    fun telemetryEvents_pushLosslessTopics() {
        dispatcher.onBaiduAsyncEvent(
            ApiResponse(function = BaiduFunctions.ADD_ON_NAVI_STATUS_CHANGE_LISTENER, result = "1"),
        )
        dispatcher.onBaiduAsyncEvent(
            ApiResponse(
                function = BaiduFunctions.ADD_ON_TURN_INFO_CHANGE_LISTENER,
                result = """[{"turnKind":7,"roadName":"A","nextRoadName":"B","distanceToNextTurn":587,"remainDistance":99}]""",
            ),
        )
        dispatcher.onBaiduAsyncEvent(
            ApiResponse(
                function = BaiduFunctions.ADD_ON_SPEED_LIMIT_CHANGE_LISTENER,
                result = """{"limitSpeed":60,"currentSpeed":55,"overSpeed":false}""",
            ),
        )
        dispatcher.onBaiduAsyncEvent(
            ApiResponse(
                function = BaiduFunctions.ADD_ON_LANE_INFO_CHANGE_LISTENER,
                result = """{"status":0,"laneInfo":{"itemList":[{"directionList":[{"direction":1,"validType":1}]}]}}""",
            ),
        )
        assertTrue(sink.pushed.any { it.first == LegacyCmdConstants.TOPIC_BRIDGE_TBT && it.second.contains(""""nextTurnDistance":99""") })
        assertTrue(sink.pushed.any { it.first == LegacyCmdConstants.TOPIC_BRIDGE_SPEED && it.second.contains(""""speedLimit":60""") })
        assertTrue(sink.pushed.any { it.first == LegacyCmdConstants.TOPIC_BRIDGE_LANE && it.second.contains(""""enabled":true""") })
    }

    @Test
    fun searchNearby_fillsCenterPointFromCurrentLocationWhenOmitted() {
        dispatcher.searchNearby("""{"reqId":"rn","cmd":"cmd_searchNearby","keyword":"充电站"}""")
        val sent = gateway.lastNearbyParams
        assertEquals(LegacyProtocolTranslator.NET_MODE_ONLINE_PRIORITY, sent?.netMode)
        assertEquals(30.2, sent?.centerPoint?.lat ?: 0.0, 1e-6)
        assertEquals(120.1, sent?.centerPoint?.lng ?: 0.0, 1e-6)
    }

    @Test
    fun duplicateErr13_treatedAsSuccessForTrafficModeAndMute() {
        gateway.roadConditionErrCode = LegacyBridgeDispatcher.ERR_DUPLICATE
        gateway.mapShowModeErrCode = LegacyBridgeDispatcher.ERR_DUPLICATE
        gateway.ttsOpenErrCode = LegacyBridgeDispatcher.ERR_DUPLICATE

        dispatcher.setTraffic("""{"itsOn":true}""")
        assertTrue(dispatcher.trafficEnabled)
        assertTrue(sink.pushed.any { it.first == LegacyCmdConstants.CMD_TRAFFICONOFF_PUSH && it.second == """{"itsOn":true}""" })

        dispatcher.setMapMode("""{"mode":2}""")
        assertEquals(0, dispatcher.mapViewMode)
        assertTrue(sink.pushed.any { it.first == LegacyCmdConstants.CMD_ROUTEVIEW_PUSH && it.second == """{"isNorth":true}""" })

        assertTrue(dispatcher.setMapQuite("{}"))
        assertTrue(dispatcher.isMuted)
        assertTrue(sink.pushed.any { it.first == LegacyCmdConstants.CMD_QUIET_STATE_PUSH && it.second == """{"isQuiet":true}""" })
    }

    @Test
    fun handleUnhandled_logsAndRepliesEmptyArrayForAsyncQuery() {
        dispatcher.handleUnhandled(
            methodName = "getAllHistoryRoute",
            params = """{"reqId":"h1","cmd":"cmd_getAllHistoryRoutes"}""",
            isAsyncQuery = true,
        )
        assertTrue(logs.any { it.contains("[UNHANDLED] getAllHistoryRoute") })
        assertEquals(Triple("cmd_getAllHistoryRoutes", "h1", "[]"), sink.arrived.last())
    }

    @Test
    fun foregroundLaunch_triggeredForEnterMapNaviHcRoutePlanAndBlankSearch() {
        dispatcher.enterMap("{}")
        assertEquals(1, bringToForegroundCount)

        gateway.isConnected = false
        dispatcher.enterMap("{}")
        assertEquals(2, bringToForegroundCount)
        assertEquals(1, ensureConnectedCount)

        gateway.isConnected = true
        dispatcher.naviRouteHc("""{"type":0}""")
        assertEquals(3, bringToForegroundCount)

        dispatcher.routePlan("""{"d_name":"西湖","d_lat":"30.25","d_lng":"120.15"}""")
        assertEquals(4, bringToForegroundCount)

        dispatcher.searchKeyword("""{"reqId":"s0","cmd":"cmd_searchKeyword","keyword":""}""")
        assertEquals(5, bringToForegroundCount)
    }

    @Test
    fun favoriteCache_savesLivePoiFallsBackOnColdBootAndInNaviHcFallback() {
        gateway.homePoiJson = """{"uid":"h1","name":"我的家","address":"家路1号","location":{"lat":22.25,"lng":113.55}}"""
        gateway.officePoiJson = """{"uid":"o1","name":"我的公司","address":"公司路2号","location":{"lat":22.28,"lng":113.52}}"""
        dispatcher.getFavoriteList("""{"reqId":"f1","cmd":"cmd_getFavoriteList"}""")
        assertEquals("我的家", cachedFavorites[false]?.name)
        assertEquals("我的公司", cachedFavorites[true]?.name)

        // Simulate cold boot after reboot where Baidu get_hcinfo returns null
        gateway.homePoiJson = null
        gateway.officePoiJson = null
        dispatcher.getFavoriteList("""{"reqId":"f2","cmd":"cmd_getFavoriteList"}""")
        assertTrue(sink.arrived.last().third.contains("我的家"))
        assertTrue(sink.arrived.last().third.contains("我的公司"))

        // Also when disconnected, cached favorites are still returned
        gateway.isConnected = false
        dispatcher.getFavoriteList("""{"reqId":"f3","cmd":"cmd_getFavoriteList"}""")
        assertTrue(sink.arrived.last().third.contains("我的家"))

        // When start_navi_to_homeorcompany fails, fall back to routePlan with cached POI
        gateway.isConnected = true
        gateway.hcNaviErrCode = 8
        dispatcher.naviRouteHc("""{"type":0}""")
        assertTrue(gateway.calls.contains("hc_navi:false"))
        assertTrue(gateway.calls.contains("route_plan:我的家:0"))
    }

    @Test
    fun getRouteInfo_returnsRouteDetailInfoWith1e5CoordsAndFallbacks() {
        dispatcher.routePlan("""{"d_name":"香洲大道","d_lat":"22.27415","d_lng":"113.55515"}""")
        gateway.routeTotalDistanceJson = "17200"
        gateway.routeTotalTimeJson = "2700"
        dispatcher.getRouteInfo("""{"reqId":"ri1","cmd":"cmd_getRouteInfo"}""")

        val detail = gson.fromJson(sink.arrived.last().third, LegacyRouteDetailInfo::class.java)
        assertEquals("cmd_getRouteInfo", sink.arrived.last().first)
        assertEquals("ri1", sink.arrived.last().second)
        assertEquals("香洲大道", detail.destName)
        assertEquals(2227415, detail.destLat)
        assertEquals(11355515, detail.destLng)
        assertEquals(17200, detail.distance)
        assertEquals(2700, detail.time)

        // When total distance/time return 0, fall back to lastRemainInfo
        gateway.routeTotalDistanceJson = "0"
        gateway.routeTotalTimeJson = "0"
        dispatcher.onBaiduAsyncEvent(
            ApiResponse(function = BaiduFunctions.ADD_ON_NAVI_STATUS_CHANGE_LISTENER, result = "1"),
        )
        dispatcher.onBaiduAsyncEvent(
            ApiResponse(
                function = BaiduFunctions.ADD_ON_REMAIN_INFO_CHANGE_LISTENER,
                result = """{"remainDistance":8500,"remainTime":900}""",
            ),
        )
        dispatcher.getRouteInfo("""{"reqId":"ri2","cmd":"cmd_getRouteInfo"}""")
        val fallback = gson.fromJson(sink.arrived.last().third, LegacyRouteDetailInfo::class.java)
        assertEquals(8500, fallback.distance)
        assertEquals(900, fallback.time)
    }
}
