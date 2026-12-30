package com.e02.baidubridge.core.legacy

import com.e02.baidubridge.core.mapper.E02NavMapper
import com.e02.baidubridge.core.protocol.AlongRouteSearchPoi
import com.e02.baidubridge.core.protocol.AlongRouteSearchResult
import com.e02.baidubridge.core.protocol.AreaSearchPoi
import com.e02.baidubridge.core.protocol.BaiduLocation
import com.e02.baidubridge.core.protocol.BaseSearchPoi
import com.e02.baidubridge.core.protocol.DistrictDetailInfo
import com.e02.baidubridge.core.protocol.GeoPoint
import com.e02.baidubridge.core.protocol.LaneDirection
import com.e02.baidubridge.core.protocol.LaneInfo
import com.e02.baidubridge.core.protocol.LaneInfoParam
import com.e02.baidubridge.core.protocol.LaneItem
import com.e02.baidubridge.core.protocol.RemainInfo
import com.e02.baidubridge.core.protocol.ReverseGeocodingResult
import com.e02.baidubridge.core.protocol.TurnInfo
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LegacyProtocolTranslatorTest {

    private val gson = Gson()
    private val translator = LegacyProtocolTranslator(gson)

    @Test
    fun parseEnvelope_extractsReqIdAndCmd() {
        val env = translator.parseEnvelope("""{"reqId":"r_1","cmd":"cmd_searchKeyword","keyword":"加油站"}""")
        assertEquals("r_1", env.reqId)
        assertEquals("cmd_searchKeyword", env.cmd)
    }

    @Test
    fun parseKeywordSearch_returnsNullOnBlankKeyword() {
        assertNull(translator.parseKeywordSearch("""{"reqId":"1","cmd":"cmd_searchKeyword","keyword":""}"""))
        assertNull(translator.parseKeywordSearch("""{}"""))
        assertNull(translator.parseKeywordSearch(null))
    }

    @Test
    fun parseRoutePlan_parsesDestStartAndThreeVias() {
        val json = """
            {
              "coord_type": "gcj02",
              "s_name": "起点", "s_lat": "30.1", "s_lng": "120.1",
              "d_name": "终点", "d_lat": "30.2", "d_lng": "120.2",
              "m_name": "途经1", "m_lat": "30.12", "m_lng": "120.12",
              "m_2nd_name": "途经2", "m_2nd_lat": "30.14", "m_2nd_lng": "120.14",
              "m_3rd_name": "途经3", "m_3rd_lat": "30.16", "m_3rd_lng": "120.16",
              "prefer": 2
            }
        """.trimIndent()
        val params = translator.parseRoutePlan(json)
        assertNotNull(params)
        assertEquals("终点", params!!.end.name)
        assertEquals(30.2, params.end.location!!.lat, 1e-6)
        assertEquals(120.2, params.end.location!!.lng, 1e-6)
        assertEquals("起点", params.start!!.name)
        assertEquals(3, params.vias.size)
        assertEquals("途经3", params.vias[2].name)
        assertEquals(2, params.preference)
        assertFalse(params.useDefaultPreference)
    }

    @Test
    fun parseZoomAction_mapsLegacy1And2ToBaidu0And1() {
        assertEquals(LegacyProtocolTranslator.ZOOM_IN_BAIDU, translator.parseZoomAction("""{"type":1}"""))
        assertEquals(LegacyProtocolTranslator.ZOOM_OUT_BAIDU, translator.parseZoomAction("""{"type":2}"""))
        assertNull(translator.parseZoomAction("""{"type":0}"""))
        assertNull(translator.parseZoomAction("""{"type":3}"""))
    }

    @Test
    fun parseMapShowMode_mapsLegacyValuesToBaidu012() {
        assertEquals(1, translator.parseMapShowMode("""{"mode":1}"""))
        assertEquals(0, translator.parseMapShowMode("""{"mode":2}"""))
        assertEquals(2, translator.parseMapShowMode("""{"mode":3}"""))
    }

    @Test
    fun parseSelectRoute_handlesObjectAndDefaults() {
        val param = translator.parseSelectRoute("""{"index":2,"autoNavi":false}""")
        assertEquals(2, param.index)
        assertFalse(param.autoNavi)
    }

    @Test
    fun parseAddFavoriteHc_buildsHCInfoParams() {
        val hc = translator.parseAddFavoriteHc("""{"type":"office","name":"公司","addr":"滨江","lat":30.18,"lng":120.19}""")
        assertNotNull(hc)
        assertEquals(1, hc!!.hcType)
        assertEquals("公司", hc.hcInfo.name)
        assertEquals(30.18, hc.hcInfo.location!!.lat, 1e-6)
    }

    @Test
    fun toPoiSearchResultListJson_convertsChineseDistanceToIntMeters() {
        val json = translator.toPoiSearchResultListJson(
            listOf(
                AreaSearchPoi(
                    uid = "u1",
                    name = "中石化加油站",
                    address = "XX路1号",
                    poiTag = "加油站",
                    distance = "29.1公里",
                    location = GeoPoint(lat = 30.25, lng = 120.15),
                ),
            ),
        )
        val type = object : TypeToken<List<LegacyPoiSearchResult>>() {}.type
        val list: List<LegacyPoiSearchResult> = gson.fromJson(json, type)
        assertEquals(1, list.size)
        assertEquals(29100, list[0].distance)
        assertEquals("加油站", list[0].typeName)
        assertEquals(30.25, list[0].lat, 1e-6)
    }

    @Test
    fun toAlongSearchDataJson_uses1e5CoordinatesAndLegacySchema() {
        val result = AlongRouteSearchResult(
            pois = listOf(
                AlongRouteSearchPoi(
                    uid = "along_1",
                    name = "服务区",
                    address = "高速旁",
                    poiTag = "服务区",
                    distanceToCurPos = 1500,
                    guidePoint = GeoPoint(lat = 30.27415, lng = 120.15515),
                ),
            ),
            totalCount = 1,
        )
        val json = translator.toAlongSearchDataJson("服务区", result)
        val data = gson.fromJson(json, LegacyAlongSearchData::class.java)
        assertEquals("服务区", data.searchOne)
        assertEquals(1, data.size)
        assertEquals(1500, data.mSearchPoi[0].unCurPosDistance)
        // Must be 1e5 scale (deg * 100000), NOT 1e6!
        assertEquals(3027415, data.mSearchPoi[0].mGuidePoint.mLatitudeE6)
        assertEquals(12015515, data.mSearchPoi[0].mGuidePoint.mLongitudeE6)
    }

    @Test
    fun toFavoriteListJson_returnsEmptyArrayWhenNoneOrMapsHomeAndOffice() {
        assertEquals("[]", translator.toFavoriteListJson(null, null))

        val home = BaseSearchPoi(uid = "h1", name = "我的家", address = "家地址", location = GeoPoint(lat = 30.1, lng = 120.1))
        val office = BaseSearchPoi(uid = "o1", name = "我的公司", address = "公司地址", location = GeoPoint(lat = 30.2, lng = 120.2))
        val json = translator.toFavoriteListJson(home, office)
        val type = object : TypeToken<List<LegacyFavItem>>() {}.type
        val items: List<LegacyFavItem> = gson.fromJson(json, type)
        assertEquals(2, items.size)
        assertEquals("home", items[0].mType)
        assertEquals(3010000, items[0].mGuidePoint.mLatitudeE6)
        assertEquals("office", items[1].mType)
        assertEquals(12020000, items[1].mGuidePoint.mLongitudeE6)
    }

    @Test
    fun toAntiGeoInfoJson_andFromLocation_matchExpectedSchema() {
        val rgeo = ReverseGeocodingResult(
            address = "浙江省杭州市滨江区网商路",
            buildingNearby = "网易",
            districtDetailInfo = DistrictDetailInfo(
                cityId = 179,
                cityName = "杭州市",
                provinceName = "浙江省",
                districtName = "滨江区",
            ),
            geoPoint = GeoPoint(lat = 30.18, lng = 120.19),
        )
        val info = gson.fromJson(translator.toAntiGeoInfoJson(rgeo), LegacyAntiGeoInfo::class.java)
        assertEquals("杭州市", info.city)
        assertEquals(179, info.cityCode)
        assertEquals("滨江区", info.adname)
        assertEquals("浙江省", info.province)
        assertEquals("网易", info.nearBy)
        assertEquals(30.18, info.latitude, 1e-6)

        val locInfo = gson.fromJson(
            translator.toAntiGeoInfoFromLocationJson(BaiduLocation(point = GeoPoint(lat = 31.2, lng = 121.4))),
            LegacyAntiGeoInfo::class.java,
        )
        assertEquals(31.2, locInfo.latitude, 1e-6)
        assertEquals(121.4, locInfo.longitude, 1e-6)
    }

    @Test
    fun toGuideInfoDataJson_keepsExactStringAndIntFieldTypes() {
        val turn = TurnInfo(
            turnKind = 7,
            roadName = "江南大道",
            nextRoadName = "时代大道",
            distanceToNextTurn = 350,
            remainDistance = 782,
        )
        val remain = RemainInfo(remainDistance = 4100, remainTime = 600)
        val json = translator.toGuideInfoDataJson(turn, remain)
        val data = gson.fromJson(json, LegacyGuideInfoData::class.java)
        assertEquals("turn_left", data.turnId)
        assertEquals("4100", data.routeRemainDistance)
        assertEquals("600", data.routeRemainTime)
        assertEquals(782, data.segRemainDistance)
        assertEquals("江南大道", data.curRoadName)
        assertEquals("时代大道", data.nextRoadName)

        // When remain is null, routeRemainDistance must be "0" (not turn.remainDistance)
        val noRemain = gson.fromJson(translator.toGuideInfoDataJson(turn, null), LegacyGuideInfoData::class.java)
        assertEquals("0", noRemain.routeRemainDistance)
        assertEquals(782, noRemain.segRemainDistance)
    }

    @Test
    fun telemetryPushes_matchLosslessBridgeSchemas() {
        val tbt = gson.fromJson(
            translator.toBridgeTbtPushJson(
                TurnInfo(turnKind = 7, roadName = "A路", nextRoadName = "B路", distanceToNextTurn = 587, remainDistance = 782),
                RemainInfo(remainDistance = 3000, remainTime = 450),
            ),
            BridgeTbtPush::class.java,
        )
        assertEquals(E02NavMapper.E02_TURN_LEFT, tbt.turnId)
        assertEquals(782, tbt.nextTurnDistance)
        assertEquals(3000, tbt.remainDistance)
        assertEquals(450, tbt.remainTime)

        val tbtNoRemain = gson.fromJson(
            translator.toBridgeTbtPushJson(
                TurnInfo(turnKind = 19, roadName = "A路", nextRoadName = "B路", distanceToNextTurn = 587, remainDistance = 782),
                null,
            ),
            BridgeTbtPush::class.java,
        )
        assertEquals(E02NavMapper.E02_TURN_RIGHT_SIDE_IC, tbtNoRemain.turnId)
        assertEquals(782, tbtNoRemain.nextTurnDistance)
        assertEquals(0, tbtNoRemain.remainDistance)

        val speed = gson.fromJson(translator.toBridgeSpeedPushJson(60), BridgeSpeedPush::class.java)
        assertEquals(60, speed.speedLimit)

        val showLane = gson.fromJson(
            translator.toBridgeLanePushJson(
                LaneInfoParam(
                    status = 0, // SHOW
                    laneInfo = LaneInfo(
                        itemList = listOf(
                            LaneItem(directionList = listOf(LaneDirection(direction = 1, validType = 1))),
                            LaneItem(directionList = listOf(LaneDirection(direction = 3, validType = 0))),
                        ),
                    ),
                ),
            ),
            BridgeLanePush::class.java,
        )
        assertTrue(showLane.enabled)
        assertEquals(2, showLane.lanes.size)
        assertEquals(1, showLane.lanes[0].number)
        assertEquals("15", showLane.lanes[0].backIcon)
        assertEquals(2, showLane.lanes[1].number)
        assertEquals("3", showLane.lanes[1].backIcon)

        val hideLane = gson.fromJson(
            translator.toBridgeLanePushJson(LaneInfoParam(status = 2)),
            BridgeLanePush::class.java,
        )
        assertFalse(hideLane.enabled)
        assertTrue(hideLane.lanes.isEmpty())
    }
}
