package com.e02.baidubridge.core.display;

import android.view.Surface;

interface IBridgeDisplayService {
    boolean isMapAidlConnected();
    void attachCoDriveSurface(String surfaceTag, in Surface surface, int width, int height, int customDpi, int fpsHome, int fpsNavi);
    void attachHudSurface(String surfaceTag, in Surface surface, int width, int height, double offsetX, double offsetY, float mapLevel);
    void notifySurfaceChanged(String surfaceTag, int width, int height);
    void detachSurface(String surfaceTag);
    void pauseSurface(String surfaceTag);
    void resumeSurface(String surfaceTag);
    void attachEnlargeSurface(String surfaceTag, in Surface surface, int width, int height, int backgroundColorInt);
    void detachEnlargeSurface(String surfaceTag);
    void applyCoDrivePreset(String surfaceTag, int viewMode, double offsetX, double offsetY, float mapLevel);
    void zoomSurface(String surfaceTag, boolean zoomIn);
    void destroyAllSurfaces();
}
