package com.baidu.naviauto.imaplbs;

interface ICoDriveMapAidlApi {
    void coDriveZoomIn(String surfaceTag);
    void coDriveZoomOut(String surfaceTag);
    void enterCoDriveFullView(String surfaceTag);
    void coDriveSetFullViewRect(String surfaceTag, int left, int top, int right, int bottom);
    void exitCoDriveFullView(String surfaceTag);
    void coDriveBackToCarPosition(String surfaceTag, boolean exitBrowse, boolean smooth);
    void coDriveRestoreBrowseState(String surfaceTag, int duration, int source);
    void coDriveExitOperationState(String surfaceTag, int source);
    void coDriveSetMapOffset(String surfaceTag, double x, double y, boolean smooth);
    void coDriveSetMapLevel(String surfaceTag, float level, boolean smooth);
    void coDriveSetMapAngle(String surfaceTag, float angle, boolean smooth);
    void coDriveSetMapPitch(String surfaceTag, float pitch, boolean smooth);
    void coDriveSetMapViewMode(String surfaceTag, int viewMode);
    void coDriveSetMapMode(String surfaceTag, int mapMode);
    void coDriveSetMapPosition(String surfaceTag, double gcjLng, double gcjLat, boolean smooth);
    void coDriveSetElementVisible(String surfaceTag, int element, boolean visible);
    void coDriveEnterRouteMode(String surfaceTag, int left, int top, int right, int bottom, boolean fullView);
    void coDriveSelectRouteId(String surfaceTag, int id);
    void coDriveQuitRouteMode(String surfaceTag);
    void coDriveHighlightRoute(String surfaceTag, int routeIndex);
    void coDriveSetRouteBubbleVisibility(String surfaceTag, int routeIndex, boolean isShow);
    void coDriveEnableFollowingCar(String surfaceTag);
    void coDriveDisableFollowingCar(String surfaceTag);
}
