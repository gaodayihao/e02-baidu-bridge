package com.baidu.naviauto.imaplbs;

import android.view.MotionEvent;
import android.view.Surface;
import com.baidu.naviauto.imaplbs.bean.CoDriveMapConfig;
import com.baidu.naviauto.imaplbs.bean.HudMapConfig;
import com.baidu.naviauto.imaplbs.bean.MutiOtherParam;

interface IMapAidlService {
    void drawMutiScreenMap(String surfaceTag, in Surface surface, int width, int height, int unused);
    void destroyMutiScreenMap(String surfaceTag);
    void dispatchTouchEvent(String surfaceTag, in MotionEvent event);
    void drawMutiScreenMapOnEnter(String surfaceTag, in Surface surface, int width, int height, int unused, in MutiOtherParam param);
    void drawHUDMap(String surfaceTag, in Surface surface, in HudMapConfig config);
    void notifyHUDMapSurfaceChange(String surfaceTag, int width, int height);
    void destroyHUDMap(String surfaceTag);
    void drawHUDEnlarge(String surfaceTag, in Surface surface, int w, int h, int backgroundColorInt);
    void destoryHUDEnlarge(String surfaceTag);
    void drawCoDriveMap(String surfaceTag, in Surface surface, in CoDriveMapConfig config);
    void notifyCoDriveMapSurfaceChange(String surfaceTag, int width, int height);
    void destroyCoDriveMap(String surfaceTag);
    void dispatchCoDriveTouchEvent(String surfaceTag, in MotionEvent event);
    void pauseCoDriveMap(String surfaceTag);
    void resumeCoDriveMap(String surfaceTag);
}
