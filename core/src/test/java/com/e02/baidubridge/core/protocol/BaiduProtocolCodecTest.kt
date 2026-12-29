package com.e02.baidubridge.core.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BaiduProtocolCodecTest {

    private val codec = BaiduProtocolCodec()

    @Test
    fun geoPointSerializesUnderscoreFields() {
        val point = GeoPoint(lat = 30.25, lng = 120.16, latWgs = 30.24, lngWgs = 120.15, isWgs = true)
        val json = codec.gson.toJson(point)
        assertTrue(json.contains("\"lat_wgs\":30.24"))
        assertTrue(json.contains("\"lng_wgs\":120.15"))
        assertTrue(json.contains("\"is_wgs\":true"))
    }

    @Test
    fun turnInfoListParsesJsonArrayWithIntTurnKind() {
        val json = """
            [
              {
                "turnKind": 9,
                "roadName": "文三路",
                "nextRoadName": "学院路",
                "directionName": "右转",
                "distanceToNextTurn": 180,
                "remainDistance": 2400,
                "roadLevel": 2,
                "isStraight": false,
                "position": {"lat": 30.28, "lng": 120.13, "lat_wgs": 30.27, "lng_wgs": 120.12, "is_wgs": false}
              }
            ]
        """.trimIndent()
        val list = codec.parseTurnInfoList(json)
        assertEquals(1, list.size)
        assertEquals(9, list[0].turnKind)
        assertEquals("文三路", list[0].roadName)
        assertEquals("学院路", list[0].nextRoadName)
        assertEquals(180, list[0].distanceToNextTurn)
        assertFalse(list[0].isStraight)
        assertNotNull(list[0].position)
    }

    @Test
    fun remainInfoAndLaneInfoParamParseStructuredFields() {
        val remainJson = """{"remainDistance":5200,"remainTime":720,"auxRemainDist":[5200],"remainTrafficLight":[6]}"""
        val remain = codec.parseRemainInfo(remainJson)
        assertNotNull(remain)
        assertEquals(5200, remain!!.remainDistance)
        assertEquals(720, remain.remainTime)

        val laneJson = """
            {
              "status": 1,
              "laneInfo": {
                "remainDistance": 120,
                "itemList": [
                  {
                    "laneTypeInfo": {"laneType": 1},
                    "laneVariationType": 0,
                    "directionList": [{"direction": 2, "validType": 1}]
                  }
                ]
              }
            }
        """.trimIndent()
        val lane = codec.parseLaneInfoParam(laneJson)
        assertNotNull(lane)
        assertEquals(1, lane!!.status)
        assertEquals(1, lane.laneInfo!!.itemList.size)
        assertEquals(2, lane.laneInfo!!.itemList[0].directionList[0].direction)
    }

    @Test
    fun routePlanSearchAndPrimitiveRequestsMatchSchema() {
        val dest = BaseSearchPoi(name = "西湖", location = GeoPoint(lat = 30.25, lng = 120.14))
        val routeReq = codec.buildRoutePlanRequest(RoutePlanParams(end = dest), pid = "4321")
        assertEquals(BaiduFunctions.ROUTE_PLAN, routeReq.function)
        assertEquals("4321", routeReq.pid)
        assertTrue(routeReq.data!!.contains("\"useDefaultPreference\":true"))

        val searchReq = codec.buildKeywordSearchRequest(SearchParams(keyword = "加油站"), pid = "4321")
        assertEquals(BaiduFunctions.REQUEST_KEYWORD_SEARCH, searchReq.function)
        assertTrue(searchReq.data!!.contains("\"pageCount\":10"))
        assertEquals(42, codec.parseTaskId("42"))
        val searchResult = codec.parseSearchResult("""{"taskId":42,"datas":[{"name":"中石化加油站","distance":"29.1公里"}]}""")
        assertEquals(42, searchResult!!.taskId)
        assertEquals("中石化加油站", searchResult.datas[0].name)
        assertEquals("29.1公里", searchResult.datas[0].distance)

        val ttsOff = codec.buildBooleanControlRequest(BaiduFunctions.SET_TTSOPEN, false, pid = "4321")
        assertEquals("false", ttsOff.data)
    }

    @Test
    fun removeListenerReusesAddListenerRequestIdAndPid() {
        val pid = "9999"
        val addReq = codec.buildAddListenerRequest(BaiduFunctions.ADD_ON_TURN_INFO_CHANGE_LISTENER, pid)
        assertEquals(ApiRequest.FLAG_ADD, addReq.flag)
        assertEquals(pid, addReq.pid)
        assertEquals(addReq.requestId, codec.getRegisteredListenerRequestId(BaiduFunctions.ADD_ON_TURN_INFO_CHANGE_LISTENER))

        val removeReq = codec.buildRemoveListenerRequest(
            BaiduFunctions.REMOVE_ON_TURN_INFO_CHANGE_LISTENER,
            BaiduFunctions.ADD_ON_TURN_INFO_CHANGE_LISTENER,
            pid,
        )
        assertEquals(ApiRequest.FLAG_REMOVE, removeReq.flag)
        assertEquals(pid, removeReq.pid)
        assertEquals(addReq.requestId, removeReq.requestId)
        assertNull(codec.getRegisteredListenerRequestId(BaiduFunctions.ADD_ON_TURN_INFO_CHANGE_LISTENER))
    }

    @Test
    fun encryptedRequestResponseRoundTripWorks() {
        val key = LbsAesCrypto.generateTestWorkKeyBase64()
        val req = codec.buildBooleanControlRequest(BaiduFunctions.SET_TTSOPEN, true, pid = "777")
        val encrypted = codec.encodeEncrypted(req, key)
        val decryptedJson = LbsAesCrypto.decrypt(encrypted, key)
        assertTrue(decryptedJson.contains("\"function\":\"set_ttsopen\""))
        assertTrue(decryptedJson.contains("\"data\":\"true\""))

        val fakeResp = LbsAesCrypto.encrypt(
            """{"requestId":${req.requestId},"function":"set_ttsopen","errorCode":0,"errorMessage":"success","result":"true"}""",
            key,
        )
        val decoded = codec.decodeResponse(fakeResp, key)
        assertEquals(0, decoded.errorCode)
        assertEquals(req.requestId, decoded.requestId)
        assertEquals("true", decoded.result)
    }

    @Test
    fun decodeResponseAcceptsArrayValuesInRequestMap() {
        val key = LbsAesCrypto.generateTestWorkKeyBase64()
        val raw = """
            {"requestId":1001,"function":"add_on_engine_init_status_listener","errorCode":0,"result":"true","requestMap":{"9613":[1001,1002]}}
        """.trimIndent()
        val encrypted = LbsAesCrypto.encrypt(raw, key)
        val decoded = codec.decodeResponse(encrypted, key)
        assertEquals(0, decoded.errorCode)
        assertEquals(1001, decoded.requestId)
        assertNotNull(decoded.requestMap)
        assertTrue(decoded.requestMap!!.containsKey("9613"))
    }

    @Test
    fun buildAddViaPointRequest_encodesBaseSearchPoi() {
        val poi = BaseSearchPoi(
            uid = "abc123",
            name = "中石化加油站",
            address = "文三路100号",
            location = GeoPoint(lat = 30.28, lng = 120.13),
        )
        val req = codec.buildAddViaPointRequest(poi, pid = "5678")
        assertEquals(BaiduFunctions.ADD_VIA_POINT, req.function)
        assertEquals(ApiRequest.FLAG_TEMPORARY, req.flag)
        assertEquals("5678", req.pid)
        val data = req.data!!
        assertTrue(data.contains("\"name\":\"中石化加油站\""))
        assertTrue(data.contains("\"uid\":\"abc123\""))
        assertTrue(data.contains("\"lat\":30.28"))
        assertTrue(data.contains("\"lng\":120.13"))
    }

    @Test
    fun getHCInfoRequestAndParseBaseSearchPoi() {
        val homeReq = codec.buildGetHCInfoRequest(isCompany = false, pid = "100")
        assertEquals(BaiduFunctions.GET_HCINFO, homeReq.function)
        assertEquals("0", homeReq.data)
        assertEquals("100", homeReq.pid)

        val companyReq = codec.buildGetHCInfoRequest(isCompany = true, pid = "100")
        assertEquals(BaiduFunctions.GET_HCINFO, companyReq.function)
        assertEquals("1", companyReq.data)

        val poi = codec.parseBaseSearchPoi(
            """{"uid":"hc_uid","name":"我的家","address":"西湖大道1号","location":{"lat":30.25,"lng":120.16}}""",
        )
        assertNotNull(poi)
        assertEquals("hc_uid", poi!!.uid)
        assertEquals("我的家", poi.name)
        assertEquals("西湖大道1号", poi.address)
        assertNotNull(poi.location)
        assertEquals(30.25, poi.location!!.lat, 0.0001)
        assertEquals(120.16, poi.location!!.lng, 0.0001)

        assertNull(codec.parseBaseSearchPoi(null))
        assertNull(codec.parseBaseSearchPoi(""))
        assertNull(codec.parseBaseSearchPoi("   "))
    }
}
