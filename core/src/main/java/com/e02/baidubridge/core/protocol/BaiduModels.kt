package com.e02.baidubridge.core.protocol

import com.google.gson.annotations.SerializedName

/**
 * Baidu Map Auto 22.2.1 LBSApiService action constants and protocol data models.
 */
object BaiduFunctions {
    const val ON_SYNC_CONNECT_STATE = "on_sync_connect_state"

    // Engine & status
    const val IS_ENGINE_INIT = "is_engine_init"
    const val ADD_ON_ENGINE_INIT_STATUS_LISTENER = "add_on_engine_init_status_listener"
    const val REMOVE_ON_ENGINE_INIT_STATUS_LISTENER = "remove_on_engine_init_status_listener"
    const val ADD_ON_MAPINIT_COMPLETE_LISTENER = "add_on_mapinit_complete_listener"
    const val REMOVE_ON_MAPINIT_COMPLETE_LISTENER = "remove_on_mapinit_complete_listener"
    const val IS_IN_NAVI = "is_in_navi"
    const val IS_IN_CRUISE = "is_in_cruise"
    const val IS_MAP_FRONT = "is_map_front"

    // Map control
    const val OPEN_MAP = "open_map"
    const val BACK_TO_BACKGROUND = "back_to_background"
    const val ZOOM_MAP = "zoom_map"
    const val SET_DAY_NIGHT_MODE = "set_day_night_mode"
    const val SET_ROAD_CONDITION = "set_road_condition"
    const val SET_MAP_SHOW_MODE = "set_map_show_mode"

    // Route & navigation
    const val ROUTE_PLAN = "route_plan"
    const val SELECT_ROUTE = "select_route"
    const val START_NAVI = "start_navi"
    const val STOP_NAVI = "stop_navi"
    const val STOP_NAVI_WITHOUT_OPEN_MAP = "stop_navi_without_open_map"
    const val ADD_VIA_POINT = "add_via_point"
    const val START_NAVI_TO_HOMEORCOMPANY = "start_navi_to_homeorcompany"
    const val UPDATE_ROUTE_PLAN_PREFERENCE = "update_route_plan_preference"
    const val GET_HCINFO = "get_hcinfo"
    const val SET_HCINFO = "set_hcinfo"
    const val GET_CURRENT_LOCATION = "get_current_location"
    const val GET_ROUTE_TOTAL_DISTANCE = "get_route_total_distance"
    const val GET_ROUTE_TOTAL_TIME = "get_route_total_time"

    // Search
    const val REQUEST_KEYWORD_SEARCH = "request_keyword_search"
    const val REQUEST_NEAR_BY_SEARCH = "request_near_by_search"
    const val REQUEST_ALONG_ROUTE_SEARCH = "request_along_route_search"
    const val REQUEST_REVERSE_GEO_SEARCH = "request_reverse_geo_search"
    const val OPEN_SEARCH_PAGE = "open_search_page"

    // TTS
    const val SET_TTSOPEN = "set_ttsopen"

    // TBT / cluster listeners
    const val ADD_ON_TURN_INFO_CHANGE_LISTENER = "add_on_turn_info_change_listener"
    const val REMOVE_ON_TURN_INFO_CHANGE_LISTENER = "remove_on_turn_info_change_listener"
    const val ADD_ON_REMAIN_INFO_CHANGE_LISTENER = "add_on_remain_info_change_listener"
    const val REMOVE_ON_REMAIN_INFO_CHANGE_LISTENER = "remove_on_remain_info_change_listener"
    const val ADD_ON_LANE_INFO_CHANGE_LISTENER = "add_on_lane_info_change_listener"
    const val REMOVE_ON_LANE_INFO_CHANGE_LISTENER = "remove_on_lane_info_change_listener"
    const val ADD_ON_SPEED_CHANGE_LISTENER = "add_on_speed_change_listener"
    const val REMOVE_ON_SPEED_CHANGE_LISTENER = "remove_on_speed_change_listener"
    const val ADD_ON_SPEED_LIMIT_CHANGE_LISTENER = "add_on_speed_limit_change_listener"
    const val REMOVE_ON_SPEED_LIMIT_CHANGE_LISTENER = "remove_on_speed_limit_change_listener"
    const val ADD_ON_CAMERA_INFO_CHANGE_LISTENER = "add_on_camera_info_change_listener"
    const val REMOVE_ON_CAMERA_INFO_CHANGE_LISTENER = "remove_on_camera_info_change_listener"
    const val ADD_ON_NAVI_STATUS_CHANGE_LISTENER = "add_on_navi_status_change_listener"
    const val REMOVE_ON_NAVI_STATUS_CHANGE_LISTENER = "remove_on_navi_status_change_listener"
    const val ADD_ON_HIGHWAY_SUBSCRIBE_INFO_CHANGE_LISTENER = "add_on_highway_subscribe_info_change_listener"
    const val REMOVE_ON_HIGHWAY_SUBSCRIBE_INFO_CHANGE_LISTENER = "remove_on_highway_subscribe_info_change_listener"
    const val ADD_ON_ENLARGE_INFO_CHANGE_LISTENER = "add_on_enlarge_info_change_listener"
    const val REMOVE_ON_ENLARGE_INFO_CHANGE_LISTENER = "remove_on_enlarge_info_change_listener"
    const val ADD_ON_HUD_ENLARGE_INFO_CHANGE_LISTENER = "add_on_hud_enlarge_info_change_listener"
    const val REMOVE_ON_HUD_ENLARGE_INFO_CHANGE_LISTENER = "remove_on_hud_enlarge_info_change_listener"
}

data class ApiRequest(
    val requestId: Int,
    val function: String,
    val flag: Int = FLAG_TEMPORARY,
    val pid: String,
    val data: String? = null,
    val sharedMemoryDataVersion: Int = 0,
    val sharedMemoryKey: String? = null,
    val requestMap: Map<String, Any?> = emptyMap(),
) {
    companion object {
        const val FLAG_TEMPORARY = 0
        const val FLAG_ADD = 1
        const val FLAG_REMOVE = 2
    }
}

data class ApiResponse(
    val requestId: Int = 0,
    val function: String = "",
    val errorCode: Int = 0,
    val errorMessage: String? = null,
    val result: String? = null,
    val requestMap: Map<String, Any?>? = null,
)

data class GeoPoint(
    val lat: Double = 0.0,
    val lng: Double = 0.0,
    @SerializedName("lat_wgs") val latWgs: Double = 0.0,
    @SerializedName("lng_wgs") val lngWgs: Double = 0.0,
    @SerializedName("is_wgs") val isWgs: Boolean = false,
)

data class BaseSearchPoi(
    val uid: String = "",
    val districtId: Int = 0,
    val districtName: String = "",
    val name: String = "",
    val address: String = "",
    val poiTag: String = "",
    val phoneNumber: String = "",
    val coordType: String = "",
    val location: GeoPoint? = null,
    val poiData: List<Map<String, Any?>> = emptyList(),
)

data class RoutePlanParams(
    val start: BaseSearchPoi? = null,
    val end: BaseSearchPoi,
    val vias: List<BaseSearchPoi> = emptyList(),
    val preference: Int = 0,
    val useDefaultPreference: Boolean = true,
)

data class SearchParams(
    val keyword: String,
    val subKeyword: String = "",
    val curPageNum: Int = 0,
    val pageCount: Int = 10,
    val radius: Int = 0,
    val brandId: Int = 0,
    val netMode: Int = 0,
    val centerPoint: GeoPoint? = null,
    val districtId: Int = 0,
)

data class AreaSearchPoi(
    val uid: String = "",
    val districtId: Int = 0,
    val districtName: String = "",
    val name: String = "",
    val address: String = "",
    val poiTag: String = "",
    val phoneNumber: String = "",
    val coordType: String = "",
    val location: GeoPoint? = null,
    val distance: String = "",
    val areaName: String = "",
    val shopHours: String = "",
)

data class SearchResult(
    val taskId: Int = 0,
    val datas: List<AreaSearchPoi> = emptyList(),
)

data class TurnInfo(
    val turnKind: Int = 0,
    val roadName: String = "",
    val nextRoadName: String = "",
    val directionName: String = "",
    val distanceToNextTurn: Int = 0,
    val distanceToPreTurn: Int = 0,
    val remainDistance: Int = 0,
    val addDistance: Int = 0,
    val roadLevel: Int = 0,
    val isStraight: Boolean = false,
    val position: GeoPoint? = null,
)

data class RemainInfo(
    val remainDistance: Int = 0,
    val remainTime: Int = 0,
    val auxRemainDist: List<Int> = emptyList(),
    val auxRemainTime: List<Int> = emptyList(),
    val auxLabelInfo: List<Any> = emptyList(),
    val remainTrafficLight: List<Int> = emptyList(),
    val auxTollInfo: List<Any> = emptyList(),
)

data class LaneDirection(
    val direction: Int = 0,
    val validType: Int = 0,
    val isRecommend: Boolean = false,
)

data class LaneTypeInfo(
    val laneType: Int = 0,
)

data class LaneItem(
    val laneTypeInfo: LaneTypeInfo? = null,
    val laneVariationType: Int = 0,
    val directionList: List<LaneDirection> = emptyList(),
)

data class LaneInfo(
    val remainDistance: Int = 0,
    val position: GeoPoint? = null,
    val itemList: List<LaneItem> = emptyList(),
)

data class LaneInfoParam(
    val status: Int = 0,
    val laneInfo: LaneInfo? = null,
)

data class SpeedLimitInfo(
    val currentSpeed: Int = 0,
    val limitSpeed: Int = 0,
    val overSpeed: Boolean = false,
)

data class SelectRouteParam(
    @SerializedName("index") val index: Int = 0,
    @SerializedName("autoNavi") val autoNavi: Boolean = true,
)

data class HCInfoParams(
    @SerializedName("hcType") val hcType: Int = 0,
    @SerializedName("hcInfo") val hcInfo: BaseSearchPoi,
)

data class AntiGeoParam(
    @SerializedName("point") val point: GeoPoint,
    @SerializedName("netType") val netType: Int = 0,
)

data class SingleSearchResult<T>(
    @SerializedName("taskId") val taskId: Int = 0,
    @SerializedName("data") val data: T? = null,
)

data class AlongRouteSearchPoi(
    val uid: String = "",
    val districtId: Int = 0,
    val districtName: String = "",
    val name: String = "",
    val address: String = "",
    val poiTag: String = "",
    val phoneNumber: String = "",
    val coordType: String = "",
    val location: GeoPoint? = null,
    val guidePoint: GeoPoint? = null,
    val distanceToCurPos: Int = 0,
    val distanceToRoute: Int = 0,
    val routeTag: String = "",
)

data class AlongRouteSearchResult(
    val pois: List<AlongRouteSearchPoi> = emptyList(),
    val totalCount: Int = 0,
    val isLastPage: Boolean = true,
)

data class DistrictDetailInfo(
    val cityId: Int = -1,
    val cityName: String = "",
    val provinceName: String = "",
    val districtName: String = "",
)

data class ReverseGeocodingResult(
    val address: String = "",
    val street: String = "",
    val streetNumber: String = "",
    val buildingNearby: String = "",
    val districtDetailInfo: DistrictDetailInfo? = null,
    val geoPoint: GeoPoint? = null,
)

data class BaiduLocation(
    val point: GeoPoint? = null,
    val provider: String = "",
    val bearing: Float = 0f,
    val speed: Float = 0f,
    val accuracy: Float = 0f,
    val type: Int = 0,
)
