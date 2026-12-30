package com.e02.baidubridge.core.legacy

/**
 * Bytecode-verified legacy NaviautoAPIService JSON beans and custom bridge push payloads.
 * See docs/04_m25_thin_bridge_architecture.md §8.
 */
data class LegacyEnvelope(
    val reqId: String = "",
    val cmd: String = "",
)

data class LegacyPoiSearchResult(
    val name: String = "",
    val addr: String = "",
    val uid: String = "",
    val lat: Double = 0.0,
    val lng: Double = 0.0,
    val distance: Int = 0,
    val typeId: String = "",
    val typeName: String = "",
)

/**
 * NOTE: XSFNaviService aa.java:51-53 divides mLatitudeE6/mLongitudeE6 by 100000.0 (1e5, not 1e6!).
 */
data class LegacyGuidePoint(
    val mLongitudeE6: Int = 0,
    val mLatitudeE6: Int = 0,
)

data class LegacySearchPoi(
    val mName: String = "",
    val mAddress: String = "",
    val mOriginUID: String = "",
    val mUid: String = "",
    val mPoiTag: String = "",
    val unCurPosDistance: Int = 0,
    val mGuidePoint: LegacyGuidePoint = LegacyGuidePoint(),
)

data class LegacyAlongSearchData(
    val searchOne: String = "",
    val size: Int = 0,
    val mSearchPoi: List<LegacySearchPoi> = emptyList(),
)

data class LegacyFavItem(
    val mKey: String = "",
    val mName: String = "",
    val mAddr: String = "",
    val mAreaName: String = "",
    val mOriginUID: String = "",
    val mDistance: Int = 0,
    val mType: String = "",
    val mGuidePoint: LegacyGuidePoint = LegacyGuidePoint(),
)

data class LegacyAntiGeoInfo(
    val address: String = "",
    val adname: String = "",
    val city: String = "",
    val cityCode: Int = 0,
    val country: String = "中国",
    val countryCode: Int = 0,
    val formatedAddress: String = "",
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val nearBy: String = "",
    val province: String = "",
)

data class LegacyGuideInfoData(
    val turnId: String = "",
    val guideType: Int = 0,
    val roadType: String = "",
    val curRoadName: String = "",
    val nextRoadName: String = "",
    val routeRemainDistance: String = "0",
    val routeRemainTime: String = "0",
    val segRemainDistance: Int = 0,
    val segRemainTime: Int = 0,
)

data class LegacyRouteDetailInfo(
    val index: Int = 0,
    val distance: Int = 0,
    val time: Int = 0,
    val startName: String = "",
    val startAddr: String = "",
    val startLat: Int = 0,
    val startLng: Int = 0,
    val destName: String = "",
    val destAddr: String = "",
    val destLat: Int = 0,
    val destLng: Int = 0,
)

data class BridgeTbtPush(
    val turnId: Int = 0,
    val nextTurnDistance: Int = 0,
    val remainDistance: Int = 0,
    val remainTime: Int = 0,
    val curRoadName: String = "",
    val nextRoadName: String = "",
    val roadType: Int = 9,
)

data class BridgeSpeedPush(
    val speedLimit: Int = 0,
)

data class BridgeLaneItem(
    val number: Int = 1,
    val backIcon: String = "0",
)

data class BridgeLanePush(
    val enabled: Boolean = false,
    val lanes: List<BridgeLaneItem> = emptyList(),
)
