package com.e02.baidubridge.core.legacy

import com.e02.baidubridge.core.mapper.E02NavMapper
import com.e02.baidubridge.core.protocol.AlongRouteSearchResult
import com.e02.baidubridge.core.protocol.AntiGeoParam
import com.e02.baidubridge.core.protocol.AreaSearchPoi
import com.e02.baidubridge.core.protocol.BaiduLocation
import com.e02.baidubridge.core.protocol.BaseSearchPoi
import com.e02.baidubridge.core.protocol.GeoPoint
import com.e02.baidubridge.core.protocol.HCInfoParams
import com.e02.baidubridge.core.protocol.LaneInfoParam
import com.e02.baidubridge.core.protocol.RemainInfo
import com.e02.baidubridge.core.protocol.ReverseGeocodingResult
import com.e02.baidubridge.core.protocol.RoutePlanParams
import com.e02.baidubridge.core.protocol.SearchParams
import com.e02.baidubridge.core.protocol.SelectRouteParam
import com.e02.baidubridge.core.protocol.TurnInfo
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * Pure JVM stateless protocol translator between legacy NaviautoAPIService JSON
 * and Baidu Map Auto 22.2.1 LBSApiService models.
 */
class LegacyProtocolTranslator(
    private val gson: Gson = Gson(),
) {
    fun parseEnvelope(json: String?): LegacyEnvelope {
        val obj = parseObjectOrNull(json) ?: return LegacyEnvelope()
        return LegacyEnvelope(
            reqId = obj.str("reqId"),
            cmd = obj.str("cmd"),
        )
    }

    // ---- Request translators (Legacy -> Baidu 22.2.1) ----

    /**
     * Returns null when keyword is blank so caller routes to open_search_page("").
     */
    fun parseKeywordSearch(json: String?): SearchParams? {
        val obj = parseObjectOrNull(json) ?: return null
        val keyword = obj.firstStr("keyword", "keyWord", "key", "searchKey").trim()
        if (keyword.isEmpty()) return null
        val pageCount = obj.firstInt("pageCount", "pageSize", "count", default = 10).coerceAtLeast(1)
        val pageNum = obj.firstInt("curPageNum", "pageNum", "page", default = 0).coerceAtLeast(0)
        val radius = obj.firstInt("radius", default = 0).coerceAtLeast(0)
        val center = extractOptionalPoint(obj, "centerLat", "centerLng")
            ?: extractOptionalPoint(obj, "lat", "lng")
            ?: extractOptionalPoint(obj, "latitude", "longitude")
        return SearchParams(
            keyword = keyword,
            curPageNum = pageNum,
            pageCount = pageCount,
            radius = radius,
            netMode = NET_MODE_ONLINE_PRIORITY,
            centerPoint = center,
        )
    }

    fun parseNearbySearch(json: String?): SearchParams {
        val obj = parseObjectOrNull(json)
        if (obj == null) return SearchParams(keyword = "", pageCount = 10, radius = 5000, netMode = NET_MODE_ONLINE_PRIORITY)
        val keyword = obj.firstStr("keyword", "keyWord", "key", "searchKey").trim()
        val pageCount = obj.firstInt("pageCount", "pageSize", "count", default = 10).coerceAtLeast(1)
        val pageNum = obj.firstInt("curPageNum", "pageNum", "page", default = 0).coerceAtLeast(0)
        val radius = obj.firstInt("radius", default = 5000).coerceAtLeast(0)
        val center = extractOptionalPoint(obj, "lat", "lng")
            ?: extractOptionalPoint(obj, "centerLat", "centerLng")
            ?: extractOptionalPoint(obj, "latitude", "longitude")
        return SearchParams(
            keyword = keyword,
            curPageNum = pageNum,
            pageCount = pageCount,
            radius = radius,
            netMode = NET_MODE_ONLINE_PRIORITY,
            centerPoint = center,
        )
    }

    fun parseAlongWaySearch(json: String?): SearchParams {
        val obj = parseObjectOrNull(json)
        if (obj == null) return SearchParams(keyword = "", pageCount = 10, netMode = NET_MODE_ONLINE_PRIORITY)
        val keyword = obj.firstStr("keyword", "keyWord", "key", "searchKey").trim()
        val pageCount = obj.firstInt("pageCount", "pageSize", "count", default = 10).coerceAtLeast(1)
        val radius = obj.firstInt("radius", default = 1000).coerceAtLeast(0)
        return SearchParams(
            keyword = keyword,
            pageCount = pageCount,
            radius = radius,
            netMode = NET_MODE_ONLINE_PRIORITY,
        )
    }

    /**
     * Parses legacy BaiduRequestRouteModel (d_name/d_lat/d_lng, optional s_*, m_*, m_2nd_*, m_3rd_*).
     */
    fun parseRoutePlan(json: String?): RoutePlanParams? {
        val obj = parseObjectOrNull(json) ?: return null
        val coordType = obj.str("coord_type")
        val dest = buildPointPoi(
            name = obj.str("d_name"),
            lat = obj.optDouble("d_lat"),
            lng = obj.optDouble("d_lng"),
            coordType = coordType,
        ) ?: return null

        val start = buildPointPoi(
            name = obj.str("s_name"),
            lat = obj.optDouble("s_lat"),
            lng = obj.optDouble("s_lng"),
            coordType = coordType,
        )

        val vias = ArrayList<BaseSearchPoi>(3)
        listOf("m_", "m_2nd_", "m_3rd_").forEach { prefix ->
            buildPointPoi(
                name = obj.str("${prefix}name"),
                lat = obj.optDouble("${prefix}lat"),
                lng = obj.optDouble("${prefix}lng"),
                coordType = coordType,
            )?.let { vias.add(it) }
        }

        val hasPrefer = obj.has("prefer") || obj.has("preference")
        val prefer = obj.firstInt("prefer", "preference", default = 0)
        return RoutePlanParams(
            start = start,
            end = dest,
            vias = vias,
            preference = prefer,
            useDefaultPreference = !hasPrefer || prefer <= 0,
        )
    }

    fun parseNaviRouteHcIsCompany(json: String?): Boolean {
        val obj = parseObjectOrNull(json) ?: return false
        if (obj.has("type")) return obj.optInt("type", 0) == 1
        if (obj.has("hcType")) return obj.optInt("hcType", 0) == 1
        val strType = obj.firstStr("mType", "favType").lowercase()
        return strType == "office" || strType == "company"
    }

    /**
     * Parses legacy BaiduViaAddModel (name/lat/lng/coord_type).
     */
    fun parseViaAdd(json: String?): BaseSearchPoi? {
        val obj = parseObjectOrNull(json) ?: return null
        val lat = obj.optDouble("lat") ?: obj.optDouble("latitude") ?: return null
        val lng = obj.optDouble("lng") ?: obj.optDouble("longitude") ?: return null
        return BaseSearchPoi(
            name = obj.firstStr("name", "mName"),
            address = obj.firstStr("addr", "address"),
            uid = obj.firstStr("uid", "mUid"),
            coordType = obj.str("coord_type"),
            location = GeoPoint(lat = lat, lng = lng),
        )
    }

    fun parseSelectRoute(json: String?): SelectRouteParam {
        val obj = parseObjectOrNull(json) ?: return SelectRouteParam()
        val index = obj.firstInt("index", "routeIndex", "route_index", default = 0).coerceAtLeast(0)
        val autoNavi = when {
            obj.has("autoNavi") -> obj.optBoolean("autoNavi", true)
            obj.has("isAutoNavi") -> obj.optBoolean("isAutoNavi", true)
            else -> true
        }
        return SelectRouteParam(index = index, autoNavi = autoNavi)
    }

    fun parseRoutePreference(json: String?): Int {
        val obj = parseObjectOrNull(json) ?: return 0
        return obj.firstInt("prefer", "preference", "calcPreference", default = 0)
    }

    /**
     * CRITICAL enum conversion:
     * Legacy SDK sends {"type": 1} (zoom in) / {"type": 2} (zoom out).
     * Baidu 22.2.1 zoom_map expects 0 (zoom in) / 1 (zoom out).
     * Passing 2 directly causes err=2!
     */
    fun parseZoomAction(json: String?): Int? {
        val obj = parseObjectOrNull(json) ?: return null
        val raw = obj.firstInt("type", "zoomType", "scale", default = -1)
        return when (raw) {
            1 -> ZOOM_IN_BAIDU
            2 -> ZOOM_OUT_BAIDU
            else -> null
        }
    }

    fun parseTrafficEnabled(json: String?): Boolean {
        val obj = parseObjectOrNull(json) ?: return false
        return when {
            obj.has("itsOn") -> obj.optBoolean("itsOn", false)
            obj.has("traffic") -> obj.optBoolean("traffic", false)
            obj.has("isOpen") -> obj.optBoolean("isOpen", false)
            obj.has("open") -> obj.optBoolean("open", false)
            obj.has("status") -> obj.optInt("status", 0) != 0
            else -> false
        }
    }

    /**
     * Explicitly maps legacy p.java map mode values (1=head-up, 2=north-up, 3=3D)
     * to Baidu 22.2.1 set_map_show_mode valid values (0/1/2).
     */
    fun parseMapShowMode(json: String?): Int {
        val obj = parseObjectOrNull(json) ?: return 1
        val raw = obj.firstInt("mode", "mapMode", "type", "viewMode", default = 1)
        return when (raw) {
            1 -> 1 // head-up
            2 -> 0 // north-up
            3 -> 2 // 3D
            0 -> 0
            else -> raw.coerceIn(0, 2)
        }
    }

    fun parseAddFavoriteHc(json: String?): HCInfoParams? {
        val obj = parseObjectOrNull(json) ?: return null
        val hcType = when {
            obj.has("hcType") -> obj.optInt("hcType", 0)
            obj.has("type") -> {
                val raw = obj.get("type")
                when {
                    raw.isJsonPrimitive && raw.asJsonPrimitive.isNumber -> raw.asInt
                    else -> if (raw.asString.lowercase() in setOf("office", "company", "1")) 1 else 0
                }
            }
            obj.has("mType") -> if (obj.str("mType").lowercase() in setOf("office", "company")) 1 else 0
            else -> 0
        }.coerceIn(0, 1)

        val lat = obj.optDouble("lat") ?: obj.optDouble("latitude")
        val lng = obj.optDouble("lng") ?: obj.optDouble("longitude")
        val point = if (lat != null && lng != null) GeoPoint(lat = lat, lng = lng) else null
        val name = obj.firstStr("name", "mName")
        if (name.isEmpty() && point == null) return null

        val poi = BaseSearchPoi(
            uid = obj.firstStr("uid", "mUid", "mOriginUID"),
            name = name,
            address = obj.firstStr("addr", "address", "mAddr"),
            coordType = obj.str("coord_type"),
            location = point,
        )
        return HCInfoParams(hcType = hcType, hcInfo = poi)
    }

    fun parseReverseGeoParam(json: String?): AntiGeoParam? {
        val obj = parseObjectOrNull(json) ?: return null
        val lat = obj.optDouble("lat") ?: obj.optDouble("latitude") ?: return null
        val lng = obj.optDouble("lng") ?: obj.optDouble("longitude") ?: return null
        val netType = obj.firstInt("netType", default = 0)
        return AntiGeoParam(
            point = GeoPoint(lat = lat, lng = lng),
            netType = netType,
        )
    }

    // ---- Response builders (Baidu 22.2.1 -> Legacy JSON) ----

    fun toPoiSearchResultListJson(pois: List<AreaSearchPoi>): String {
        if (pois.isEmpty()) return "[]"
        val list = pois.map { poi ->
            LegacyPoiSearchResult(
                name = poi.name,
                addr = poi.address,
                uid = poi.uid,
                lat = poi.location?.lat ?: 0.0,
                lng = poi.location?.lng ?: 0.0,
                distance = E02NavMapper.parseBaiduDistanceToMeters(poi.distance),
                typeId = "",
                typeName = poi.poiTag,
            )
        }
        return gson.toJson(list)
    }

    /**
     * Converts Baidu AlongRouteSearchResult to legacy AlongSearchData.
     * CRITICAL: mGuidePoint uses 1e5 scale (deg * 100000.0) per XSFNaviService aa.java:51-53.
     */
    fun toAlongSearchDataJson(keyword: String, result: AlongRouteSearchResult?): String {
        val pois = result?.pois.orEmpty()
        val mapped = pois.map { poi ->
            val point = poi.guidePoint?.takeIf { it.lat != 0.0 || it.lng != 0.0 } ?: poi.location
            LegacySearchPoi(
                mName = poi.name,
                mAddress = poi.address,
                mOriginUID = poi.uid,
                mUid = poi.uid,
                mPoiTag = poi.poiTag,
                unCurPosDistance = poi.distanceToCurPos,
                mGuidePoint = toLegacyPointE5(point),
            )
        }
        return gson.toJson(
            LegacyAlongSearchData(
                searchOne = keyword,
                size = mapped.size,
                mSearchPoi = mapped,
            ),
        )
    }

    fun toFavoriteListJson(homePoi: BaseSearchPoi?, officePoi: BaseSearchPoi?): String {
        val items = ArrayList<LegacyFavItem>(2)
        homePoi?.takeIf { it.name.isNotBlank() || it.location != null }?.let { poi ->
            items.add(
                LegacyFavItem(
                    mKey = "home",
                    mName = poi.name,
                    mAddr = poi.address,
                    mAreaName = poi.districtName,
                    mOriginUID = poi.uid,
                    mDistance = 0,
                    mType = "home",
                    mGuidePoint = toLegacyPointE5(poi.location),
                ),
            )
        }
        officePoi?.takeIf { it.name.isNotBlank() || it.location != null }?.let { poi ->
            items.add(
                LegacyFavItem(
                    mKey = "office",
                    mName = poi.name,
                    mAddr = poi.address,
                    mAreaName = poi.districtName,
                    mOriginUID = poi.uid,
                    mDistance = 0,
                    mType = "office",
                    mGuidePoint = toLegacyPointE5(poi.location),
                ),
            )
        }
        return if (items.isEmpty()) "[]" else gson.toJson(items)
    }

    fun toAntiGeoInfoJson(
        result: ReverseGeocodingResult?,
        fallbackLat: Double = 0.0,
        fallbackLng: Double = 0.0,
    ): String {
        val district = result?.districtDetailInfo
        val point = result?.geoPoint
        val info = LegacyAntiGeoInfo(
            address = result?.address.orEmpty(),
            adname = district?.districtName.orEmpty(),
            city = district?.cityName.orEmpty(),
            cityCode = district?.cityId?.takeIf { it >= 0 } ?: 0,
            country = "中国",
            countryCode = 0,
            formatedAddress = result?.address.orEmpty(),
            latitude = point?.lat?.takeIf { it != 0.0 } ?: fallbackLat,
            longitude = point?.lng?.takeIf { it != 0.0 } ?: fallbackLng,
            nearBy = result?.buildingNearby.orEmpty(),
            province = district?.provinceName.orEmpty(),
        )
        return gson.toJson(info)
    }

    fun toAntiGeoInfoFromLocationJson(location: BaiduLocation?): String {
        val point = location?.point
        val info = LegacyAntiGeoInfo(
            latitude = point?.lat ?: 0.0,
            longitude = point?.lng ?: 0.0,
        )
        return gson.toJson(info)
    }

    fun toGuideInfoDataJson(turn: TurnInfo?, remain: RemainInfo?): String {
        val turnIdStr = turn?.let { mapTurnKindToLegacyString(it.turnKind, it.isStraight) }.orEmpty()
        val data = LegacyGuideInfoData(
            turnId = turnIdStr,
            guideType = 0,
            roadType = turn?.roadLevel?.toString().orEmpty(),
            curRoadName = turn?.roadName.orEmpty(),
            nextRoadName = turn?.nextRoadName.orEmpty(),
            routeRemainDistance = (remain?.remainDistance ?: 0).toString(),
            routeRemainTime = (remain?.remainTime ?: 0).toString(),
            segRemainDistance = turn?.remainDistance ?: 0,
            segRemainTime = 0,
        )
        return gson.toJson(data)
    }

    fun toRouteDetailInfoJson(
        dest: BaseSearchPoi?,
        totalDistance: Int,
        totalTime: Int,
    ): String {
        val destPt = toLegacyPointE5(dest?.location)
        val info = LegacyRouteDetailInfo(
            index = 0,
            distance = totalDistance,
            time = totalTime,
            destName = dest?.name.orEmpty(),
            destAddr = dest?.address.orEmpty(),
            destLat = destPt.mLatitudeE6,
            destLng = destPt.mLongitudeE6,
        )
        return gson.toJson(info)
    }

    // ---- Custom lossless telemetry push builders ----

    fun toBridgeTbtPushJson(turn: TurnInfo?, remain: RemainInfo?): String {
        val turnId = turn?.let { E02NavMapper.mapTurnKindToE02TurnId(it.turnKind, it.isStraight) } ?: 0
        val roadType = turn?.let { E02NavMapper.mapBaiduRoadLevelToE02RoadType(it.roadLevel) } ?: 9
        val push = BridgeTbtPush(
            turnId = turnId,
            nextTurnDistance = turn?.remainDistance ?: 0,
            remainDistance = remain?.remainDistance ?: 0,
            remainTime = remain?.remainTime ?: 0,
            curRoadName = turn?.roadName.orEmpty(),
            nextRoadName = turn?.nextRoadName.orEmpty(),
            roadType = roadType,
        )
        return gson.toJson(push)
    }

    fun toBridgeSpeedPushJson(speedLimit: Int): String {
        return gson.toJson(BridgeSpeedPush(speedLimit = speedLimit))
    }

    fun toBridgeLanePushJson(param: LaneInfoParam): String {
        val items = param.laneInfo?.itemList.orEmpty()
        // Verified on Baidu 22.2.1: status 0=SHOW, 1=UPDATE, 2=HIDE
        val enabled = param.status != 2 && items.isNotEmpty()
        val lanes = if (enabled) {
            items.mapIndexed { idx, item ->
                BridgeLaneItem(
                    number = idx + 1,
                    backIcon = E02NavMapper.mapLaneItemToE02LaneIcon(item).toString(),
                )
            }
        } else {
            emptyList()
        }
        return gson.toJson(BridgeLanePush(enabled = enabled, lanes = lanes))
    }

    // ---- Helpers ----

    fun toLegacyPointE5(point: GeoPoint?): LegacyGuidePoint {
        if (point == null) return LegacyGuidePoint()
        return LegacyGuidePoint(
            mLongitudeE6 = Math.round(point.lng * 100000.0).toInt(),
            mLatitudeE6 = Math.round(point.lat * 100000.0).toInt(),
        )
    }

    private fun mapTurnKindToLegacyString(turnKind: Int, isStraight: Boolean): String {
        if (isStraight) return "turn_front"
        return when (turnKind) {
            1 -> "turn_front"
            2 -> "turn_right_front"
            3 -> "turn_right"
            4 -> "turn_right_back"
            5 -> "turn_back"
            6 -> "turn_left_back"
            7 -> "turn_left"
            8 -> "turn_left_front"
            9 -> "turn_ring"
            10 -> "turn_ring_out"
            11 -> "turn_left_side"
            12 -> "turn_right_side"
            13 -> "turn_left_side_main"
            14 -> "turn_branch_left"
            15 -> "turn_right_side_main"
            16 -> "turn_branch_right"
            17 -> "turn_branch_center"
            18 -> "turn_left_side_ic"
            19 -> "turn_right_side_ic"
            20 -> "turn_branch_left"
            21 -> "turn_branch_right"
            22 -> "turn_branch_center"
            23 -> "turn_start"
            24 -> "turn_dest"
            25, 26, 27, 28 -> "turn_via_1"
            29 -> "turn_inferry"
            30 -> "turn_outferry"
            31 -> "turn_tollgate"
            else -> "turn_front"
        }
    }

    private fun buildPointPoi(
        name: String,
        lat: Double?,
        lng: Double?,
        coordType: String,
    ): BaseSearchPoi? {
        if (lat == null || lng == null) return null
        if (lat == 0.0 && lng == 0.0 && name.isBlank()) return null
        return BaseSearchPoi(
            name = name,
            coordType = coordType,
            location = GeoPoint(lat = lat, lng = lng),
        )
    }

    private fun extractOptionalPoint(obj: JsonObject, latKey: String, lngKey: String): GeoPoint? {
        val lat = obj.optDouble(latKey) ?: return null
        val lng = obj.optDouble(lngKey) ?: return null
        return GeoPoint(lat = lat, lng = lng)
    }

    private fun parseObjectOrNull(json: String?): JsonObject? {
        if (json.isNullOrBlank()) return null
        return runCatching {
            val elem = JsonParser.parseString(json)
            if (elem.isJsonObject) elem.asJsonObject else null
        }.getOrNull()
    }

    private fun JsonObject.str(key: String): String {
        val elem = get(key) ?: return ""
        return if (elem.isJsonNull) "" else runCatching { elem.asString }.getOrDefault("")
    }

    private fun JsonObject.firstStr(vararg keys: String): String {
        for (key in keys) {
            val value = str(key)
            if (value.isNotEmpty()) return value
        }
        return ""
    }

    private fun JsonObject.optInt(key: String, default: Int): Int {
        val elem = get(key) ?: return default
        if (elem.isJsonNull) return default
        return runCatching { elem.asString.trim().toInt() }
            .recoverCatching { elem.asDouble.toInt() }
            .getOrDefault(default)
    }

    private fun JsonObject.firstInt(vararg keys: String, default: Int): Int {
        for (key in keys) {
            if (has(key) && !get(key).isJsonNull) {
                return optInt(key, default)
            }
        }
        return default
    }

    private fun JsonObject.optDouble(key: String): Double? {
        val elem = get(key) ?: return null
        if (elem.isJsonNull) return null
        val raw = runCatching { elem.asString.trim() }.getOrNull()
        if (raw.isNullOrEmpty()) return null
        return raw.toDoubleOrNull()
    }

    private fun JsonObject.optBoolean(key: String, default: Boolean): Boolean {
        val elem = get(key) ?: return default
        if (elem.isJsonNull) return default
        return runCatching {
            val prim = elem.asJsonPrimitive
            when {
                prim.isBoolean -> prim.asBoolean
                prim.isNumber -> prim.asInt != 0
                else -> prim.asString.trim().lowercase() in setOf("true", "1", "yes")
            }
        }.getOrDefault(default)
    }

    companion object {
        const val ZOOM_IN_BAIDU = 0
        const val ZOOM_OUT_BAIDU = 1
        const val NET_MODE_ONLINE_PRIORITY = 2
    }
}
