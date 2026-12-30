package com.e02.baidubridge.core.protocol

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Pure JVM protocol codec for Baidu Map Auto 22.2.1 LBSApiService.
 * Tracks listener requestIds so remove_* always reuses the exact requestId used by add_*.
 */
class BaiduProtocolCodec(
    val gson: Gson = Gson(),
) {
    private val requestIdGen = AtomicInteger(1000)
    private val listenerRequestIds = ConcurrentHashMap<String, Int>()

    private val turnInfoListType = object : TypeToken<List<TurnInfo>>() {}.type
    private val alongRouteSingleResultType =
        object : TypeToken<SingleSearchResult<AlongRouteSearchResult>>() {}.type
    private val reverseGeoSingleResultType =
        object : TypeToken<SingleSearchResult<ReverseGeocodingResult>>() {}.type

    fun nextRequestId(): Int = requestIdGen.incrementAndGet()

    fun getRegisteredListenerRequestId(addFunction: String): Int? = listenerRequestIds[addFunction]

    fun buildRequest(
        function: String,
        pid: String,
        data: String? = null,
        flag: Int = ApiRequest.FLAG_TEMPORARY,
        requestId: Int = nextRequestId(),
    ): ApiRequest {
        return ApiRequest(
            requestId = requestId,
            function = function,
            flag = flag,
            pid = pid,
            data = data,
        )
    }

    fun buildAddListenerRequest(
        addFunction: String,
        pid: String,
        data: String? = null,
    ): ApiRequest {
        val requestId = listenerRequestIds.computeIfAbsent(addFunction) { nextRequestId() }
        return buildRequest(
            function = addFunction,
            pid = pid,
            data = data,
            flag = ApiRequest.FLAG_ADD,
            requestId = requestId,
        )
    }

    fun buildRemoveListenerRequest(
        removeFunction: String,
        addFunction: String,
        pid: String,
        data: String? = null,
    ): ApiRequest {
        val requestId = listenerRequestIds.remove(addFunction)
            ?: throw IllegalStateException("No registered listener requestId for $addFunction")
        return buildRequest(
            function = removeFunction,
            pid = pid,
            data = data,
            flag = ApiRequest.FLAG_REMOVE,
            requestId = requestId,
        )
    }

    fun buildRoutePlanRequest(params: RoutePlanParams, pid: String): ApiRequest {
        return buildRequest(
            function = BaiduFunctions.ROUTE_PLAN,
            pid = pid,
            data = gson.toJson(params),
        )
    }

    fun buildAddViaPointRequest(poi: BaseSearchPoi, pid: String): ApiRequest {
        return buildRequest(
            function = BaiduFunctions.ADD_VIA_POINT,
            pid = pid,
            data = gson.toJson(poi),
        )
    }

    fun buildKeywordSearchRequest(params: SearchParams, pid: String): ApiRequest {
        return buildRequest(
            function = BaiduFunctions.REQUEST_KEYWORD_SEARCH,
            pid = pid,
            data = gson.toJson(params),
        )
    }

    fun buildNearbySearchRequest(params: SearchParams, pid: String): ApiRequest {
        return buildRequest(
            function = BaiduFunctions.REQUEST_NEAR_BY_SEARCH,
            pid = pid,
            data = gson.toJson(params),
        )
    }

    fun buildAlongRouteSearchRequest(params: SearchParams, pid: String): ApiRequest {
        return buildRequest(
            function = BaiduFunctions.REQUEST_ALONG_ROUTE_SEARCH,
            pid = pid,
            data = gson.toJson(params),
        )
    }

    fun buildReverseGeoSearchRequest(params: AntiGeoParam, pid: String): ApiRequest {
        return buildRequest(
            function = BaiduFunctions.REQUEST_REVERSE_GEO_SEARCH,
            pid = pid,
            data = gson.toJson(params),
        )
    }

    fun buildSelectRouteRequest(params: SelectRouteParam, pid: String): ApiRequest {
        return buildRequest(
            function = BaiduFunctions.SELECT_ROUTE,
            pid = pid,
            data = gson.toJson(params),
        )
    }

    fun buildSetHCInfoRequest(params: HCInfoParams, pid: String): ApiRequest {
        return buildRequest(
            function = BaiduFunctions.SET_HCINFO,
            pid = pid,
            data = gson.toJson(params),
        )
    }

    fun buildIntControlRequest(function: String, value: Int, pid: String): ApiRequest {
        // PrimitiveDataParser expects raw string representation of int.
        return buildRequest(
            function = function,
            pid = pid,
            data = value.toString(),
        )
    }

    fun buildBooleanControlRequest(function: String, value: Boolean, pid: String): ApiRequest {
        // PrimitiveDataParser expects raw string "true" / "false", not a JSON object.
        return buildRequest(
            function = function,
            pid = pid,
            data = value.toString(),
        )
    }

    fun buildGetHCInfoRequest(isCompany: Boolean, pid: String): ApiRequest {
        return buildRequest(
            function = BaiduFunctions.GET_HCINFO,
            pid = pid,
            data = if (isCompany) "1" else "0",
        )
    }

    fun encodeEncrypted(request: ApiRequest, workKeyBase64: String): String {
        val plainJson = gson.toJson(request)
        return LbsAesCrypto.encrypt(plainJson, workKeyBase64)
    }

    fun decodeResponse(encryptedPayload: String, workKeyBase64: String): ApiResponse {
        val plainJson = LbsAesCrypto.decrypt(encryptedPayload, workKeyBase64)
        return gson.fromJson(plainJson, ApiResponse::class.java)
    }

    fun parseTurnInfoList(resultJson: String?): List<TurnInfo> {
        if (resultJson.isNullOrBlank()) return emptyList()
        return gson.fromJson(resultJson, turnInfoListType) ?: emptyList()
    }

    fun parseRemainInfo(resultJson: String?): RemainInfo? {
        if (resultJson.isNullOrBlank()) return null
        return gson.fromJson(resultJson, RemainInfo::class.java)
    }

    fun parseLaneInfoParam(resultJson: String?): LaneInfoParam? {
        if (resultJson.isNullOrBlank()) return null
        return gson.fromJson(resultJson, LaneInfoParam::class.java)
    }

    fun parseSpeedLimitInfo(resultJson: String?): SpeedLimitInfo? {
        if (resultJson.isNullOrBlank()) return null
        return gson.fromJson(resultJson, SpeedLimitInfo::class.java)
    }

    fun parseSearchResult(resultJson: String?): SearchResult? {
        if (resultJson.isNullOrBlank()) return null
        return gson.fromJson(resultJson, SearchResult::class.java)
    }

    fun parseAlongRouteSingleResult(resultJson: String?): SingleSearchResult<AlongRouteSearchResult>? {
        if (resultJson.isNullOrBlank()) return null
        return gson.fromJson(resultJson, alongRouteSingleResultType)
    }

    fun parseReverseGeoSingleResult(resultJson: String?): SingleSearchResult<ReverseGeocodingResult>? {
        if (resultJson.isNullOrBlank()) return null
        return gson.fromJson(resultJson, reverseGeoSingleResultType)
    }

    fun parseBaiduLocation(resultJson: String?): BaiduLocation? {
        if (resultJson.isNullOrBlank()) return null
        return gson.fromJson(resultJson, BaiduLocation::class.java)
    }

    fun parseBaseSearchPoi(resultJson: String?): BaseSearchPoi? {
        if (resultJson.isNullOrBlank()) return null
        return gson.fromJson(resultJson, BaseSearchPoi::class.java)
    }

    fun parseTaskId(resultJson: String?): Int? {
        if (resultJson.isNullOrBlank()) return null
        return resultJson.trim().removeSurrounding("\"").toIntOrNull()
    }
}
