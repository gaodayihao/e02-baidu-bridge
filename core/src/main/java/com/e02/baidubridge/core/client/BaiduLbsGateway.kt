package com.e02.baidubridge.core.client

import com.e02.baidubridge.core.protocol.AntiGeoParam
import com.e02.baidubridge.core.protocol.ApiResponse
import com.e02.baidubridge.core.protocol.BaseSearchPoi
import com.e02.baidubridge.core.protocol.HCInfoParams
import com.e02.baidubridge.core.protocol.RoutePlanParams
import com.e02.baidubridge.core.protocol.SearchParams
import com.e02.baidubridge.core.protocol.SelectRouteParam

/**
 * Pure JVM abstraction over [BaiduLbsClient] so [com.e02.baidubridge.core.legacy.LegacyBridgeDispatcher]
 * can be unit-tested without Android Binder or a live Baidu APK.
 */
interface BaiduLbsGateway {
    val isConnected: Boolean

    fun isEngineInit(): ApiResponse
    fun isInNavi(): ApiResponse
    fun isInCruise(): ApiResponse

    fun addListener(addFunction: String, data: String? = null): ApiResponse
    fun removeListener(removeFunction: String, addFunction: String, data: String? = null): ApiResponse

    fun routePlan(params: RoutePlanParams): ApiResponse
    fun addViaPoint(poi: BaseSearchPoi): ApiResponse
    fun keywordSearch(params: SearchParams): ApiResponse
    fun nearbySearch(params: SearchParams): ApiResponse
    fun alongRouteSearch(params: SearchParams): ApiResponse
    fun reverseGeoSearch(params: AntiGeoParam): ApiResponse
    fun getCurrentLocation(): ApiResponse
    fun getRouteTotalDistance(): ApiResponse
    fun getRouteTotalTime(): ApiResponse

    fun stopNavi(): ApiResponse
    fun selectRoute(params: SelectRouteParam): ApiResponse
    fun updateRoutePlanPreference(preference: Int): ApiResponse

    fun setTtsOpen(open: Boolean): ApiResponse
    fun openMap(): ApiResponse
    fun backToBackground(): ApiResponse
    fun openSearchPage(keyword: String = ""): ApiResponse
    fun zoomMap(zoomAction: Int): ApiResponse
    fun setRoadCondition(enabled: Boolean): ApiResponse
    fun setMapShowMode(mode: Int): ApiResponse

    fun startNaviToHomeOrCompany(isCompany: Boolean): ApiResponse
    fun getHomeOrCompanyInfo(isCompany: Boolean): ApiResponse
    fun setHomeOrCompanyInfo(params: HCInfoParams): ApiResponse
}
