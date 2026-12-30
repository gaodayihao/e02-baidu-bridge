package com.e02.baidubridge.core.legacy

/**
 * Legacy NaviautoAPIService command strings (from XSFNaviService CmdConstants.java)
 * and E02 Bridge lossless push topics.
 */
object LegacyCmdConstants {
    const val ACTION_APISERVICE = "com.baidu.action.naviauto.aidl.apiservice"
    const val ACTION_BRIDGE_DISPLAY_SERVICE = "com.e02.baidubridge.action.DISPLAY_SERVICE"
    const val LEGACY_SERVICE_PKG = "com.baidu.naviauto"
    const val LEGACY_SERVICE_CLS = "com.baidu.naviauto.service.NaviautoAPIService"

    // Custom lossless telemetry push topics (via IOnMessageListener.onPushMsg)
    const val TOPIC_BRIDGE_TBT = "e02_bridge_tbt"
    const val TOPIC_BRIDGE_SPEED = "e02_bridge_speed"
    const val TOPIC_BRIDGE_LANE = "e02_bridge_lane"

    // Standard push topics consumed by XSFNaviService
    const val CMD_STARTSTOPNAVIPUSH = "cmd_startStopNaviPush"
    const val CMD_INOUTMAP = "cmd_inOutMap"
    const val CMD_FOREGROUNDBACKGROUNDPUSH = "cmd_foregroundBackgroundPush"
    const val CMD_TRAFFICONOFF_PUSH = "cmd_trafficOnOff_push"
    const val CMD_MAPZOOM_PUSH = "cmd_mapZoom_push"
    const val CMD_ROUTEVIEW_PUSH = "cmd_routeView_push"
    const val CMD_QUIET_STATE_PUSH = "cmd_quiet_state_push"
    const val CMD_SERVICE_STATUS_CHANGED = "cmd_serviceStatusChanged"

    // Async request cmd names
    const val CMD_SEARCH_KEYWORD = "cmd_searchKeyword"
    const val CMD_SEARCH_NEARBY = "cmd_searchNearby"
    const val CMD_SEARCH_ALONGWAY = "cmd_searchAlongway"
    const val CMD_GETFAVORITELIST = "cmd_getFavoriteList"
    const val CMD_ADDFAVORITEINFO = "cmd_addfavoriteInfo"
    const val CMD_GETGUIDEINFO = "cmd_getGuideInfo"
    const val CMD_GETROUTEINFO = "cmd_getRouteInfo"
    const val CMD_GETLASTLOCATIONINFO = "cmd_getLastLocationInfo"
    const val CMD_ANTI_GEO = "cmd_antiGeo"
    const val CMD_GETALLHISTORYROUTES = "cmd_getAllHistoryRoutes"

    // Standard ErrorCode values (CmdConstants.ErrorCode)
    const val ERROR_AUTH_FAILED = 12289
    const val ERROR_PARAMS_FORMAT = 12290
    const val ERROR_CMD_NOT_FIND = 12291
    const val ERROR_SERVICE_DISCONNECT = 12292
    const val ERROR_UNKNOW = 12293
    const val ERROR_SERVICE = 12294
    const val ERROR_SEARCH_FAILED = 12295
    const val ERROR_CMD_NOT_EXECUTE = 12296
    const val ERROR_CMD_PARSING_FAILED = 12297

    // Legacy map guide status values returned by getMapGuideStatus
    const val GUIDE_STATUS_IDLE = 0
    const val GUIDE_STATUS_NAVI = 1
    const val GUIDE_STATUS_CRUISE = 3
}
