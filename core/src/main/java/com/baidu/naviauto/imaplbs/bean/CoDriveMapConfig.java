package com.baidu.naviauto.imaplbs.bean;

import android.os.Parcel;
import android.os.Parcelable;

public class CoDriveMapConfig implements Parcelable {
    public static final int DAY_NIGHT_MODE_AUTO = -1;
    public static final int DAY_NIGHT_MODE_DAY = 1;
    public static final int DAY_NIGHT_MODE_NIGHT = 2;

    public static final Creator<CoDriveMapConfig> CREATOR = new Creator<CoDriveMapConfig>() {
        @Override
        public CoDriveMapConfig createFromParcel(Parcel parcel) {
            return new CoDriveMapConfig(parcel);
        }

        @Override
        public CoDriveMapConfig[] newArray(int size) {
            return new CoDriveMapConfig[size];
        }
    };

    private int width;
    private int height;
    private int dayNightMode;
    private int customDpi;
    private float maxLevel;
    private float minLevel;
    private int enable3DModel;
    private int fpsRoute;
    private int fpsHd;
    private int fpsHome;
    private int fpsNavi;
    private int fpsNaviLevel200;
    private int fpsInteractive;

    private CoDriveMapConfig() {
        this.width = 0;
        this.height = 0;
        this.dayNightMode = DAY_NIGHT_MODE_AUTO;
        this.customDpi = 0;
        this.maxLevel = 22.0f;
        this.minLevel = 4.0f;
        this.enable3DModel = -1;
        this.fpsRoute = 20;
        this.fpsHd = 16;
        this.fpsHome = 10;
        this.fpsNavi = 20;
        this.fpsNaviLevel200 = 20;
        this.fpsInteractive = 20;
    }

    protected CoDriveMapConfig(Parcel parcel) {
        this.width = parcel.readInt();
        this.height = parcel.readInt();
        this.dayNightMode = parcel.readInt();
        this.customDpi = parcel.readInt();
        this.maxLevel = parcel.readFloat();
        this.minLevel = parcel.readFloat();
        this.enable3DModel = parcel.readInt();
        this.fpsRoute = parcel.readInt();
        this.fpsHd = parcel.readInt();
        this.fpsHome = parcel.readInt();
        this.fpsNavi = parcel.readInt();
        this.fpsNaviLevel200 = parcel.readInt();
        this.fpsInteractive = parcel.readInt();
    }

    public static Builder newBuilder() {
        return new Builder();
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(Parcel parcel, int flags) {
        parcel.writeInt(this.width);
        parcel.writeInt(this.height);
        parcel.writeInt(this.dayNightMode);
        parcel.writeInt(this.customDpi);
        parcel.writeFloat(this.maxLevel);
        parcel.writeFloat(this.minLevel);
        parcel.writeInt(this.enable3DModel);
        parcel.writeInt(this.fpsRoute);
        parcel.writeInt(this.fpsHd);
        parcel.writeInt(this.fpsHome);
        parcel.writeInt(this.fpsNavi);
        parcel.writeInt(this.fpsNaviLevel200);
        parcel.writeInt(this.fpsInteractive);
    }

    public int getWidth() { return width; }
    public void setWidth(int width) { this.width = width; }
    public int getHeight() { return height; }
    public void setHeight(int height) { this.height = height; }
    public int getDayNightMode() { return dayNightMode; }
    public void setDayNightMode(int dayNightMode) { this.dayNightMode = dayNightMode; }
    public int getCustomDpi() { return customDpi; }
    public void setCustomDpi(int customDpi) { this.customDpi = customDpi; }
    public float getMaxLevel() { return maxLevel; }
    public void setMaxLevel(float maxLevel) { this.maxLevel = maxLevel; }
    public float getMinLevel() { return minLevel; }
    public void setMinLevel(float minLevel) { this.minLevel = minLevel; }
    public int getEnable3DModel() { return enable3DModel; }
    public void setEnable3DModel(int enable3DModel) { this.enable3DModel = enable3DModel; }
    public int getFpsRoute() { return fpsRoute; }
    public void setFpsRoute(int fpsRoute) { this.fpsRoute = fpsRoute; }
    public int getFpsHd() { return fpsHd; }
    public void setFpsHd(int fpsHd) { this.fpsHd = fpsHd; }
    public int getFpsHome() { return fpsHome; }
    public void setFpsHome(int fpsHome) { this.fpsHome = fpsHome; }
    public int getFpsNavi() { return fpsNavi; }
    public void setFpsNavi(int fpsNavi) { this.fpsNavi = fpsNavi; }
    public int getFpsNaviLevel200() { return fpsNaviLevel200; }
    public void setFpsNaviLevel200(int fpsNaviLevel200) { this.fpsNaviLevel200 = fpsNaviLevel200; }
    public int getFpsInteractive() { return fpsInteractive; }
    public void setFpsInteractive(int fpsInteractive) { this.fpsInteractive = fpsInteractive; }

    public final boolean isValid() {
        return this.width > 0 && this.height > 0;
    }

    @Override
    public String toString() {
        return "CoDriveMapConfig{width:" + width
                + ", height:" + height
                + ", dayNightMode:" + dayNightMode
                + ", customDpi:" + customDpi
                + ", maxLevel:" + maxLevel
                + ", minLevel:" + minLevel
                + ", enable3DModel:" + enable3DModel
                + ", fpsRoute:" + fpsRoute
                + ", fpsHd:" + fpsHd
                + ", fpsHome:" + fpsHome
                + ", fpsNavi:" + fpsNavi
                + ", fpsNaviLevel200:" + fpsNaviLevel200
                + ", fpsInteractive:" + fpsInteractive + "}";
    }

    public static final class Builder {
        private int width;
        private int height;
        private int dayNightMode = DAY_NIGHT_MODE_AUTO;
        private int customDpi = 0;
        private float maxLevel = -1.0f;
        private float minLevel = -1.0f;
        private int enable3DModel = -1;
        private int fpsRoute = 20;
        private int fpsHd = 16;
        private int fpsHome = 10;
        private int fpsNavi = 20;
        private int fpsNaviLevel200 = 20;
        private int fpsInteractive = 20;

        public Builder setWidth(int width) { this.width = width; return this; }
        public Builder setHeight(int height) { this.height = height; return this; }
        public Builder setDayNightMode(int dayNightMode) { this.dayNightMode = dayNightMode; return this; }
        public Builder setCustomDpi(int customDpi) { this.customDpi = customDpi; return this; }
        public Builder setMaxLevel(float maxLevel) { this.maxLevel = maxLevel; return this; }
        public Builder setMinLevel(float minLevel) { this.minLevel = minLevel; return this; }
        public Builder setEnable3DModel(int enable3DModel) { this.enable3DModel = enable3DModel; return this; }
        public Builder setFpsRoute(int fpsRoute) { this.fpsRoute = fpsRoute; return this; }
        public Builder setFpsHd(int fpsHd) { this.fpsHd = fpsHd; return this; }
        public Builder setFpsHome(int fpsHome) { this.fpsHome = fpsHome; return this; }
        public Builder setFpsNavi(int fpsNavi) { this.fpsNavi = fpsNavi; return this; }
        public Builder setFpsNaviLevel200(int fpsNaviLevel200) { this.fpsNaviLevel200 = fpsNaviLevel200; return this; }
        public Builder setFpsInteractive(int fpsInteractive) { this.fpsInteractive = fpsInteractive; return this; }

        public CoDriveMapConfig build() {
            CoDriveMapConfig config = new CoDriveMapConfig();
            config.setWidth(this.width);
            config.setHeight(this.height);
            config.setDayNightMode(this.dayNightMode);
            config.setCustomDpi(this.customDpi);
            config.setMaxLevel(this.maxLevel);
            config.setMinLevel(this.minLevel);
            config.setEnable3DModel(this.enable3DModel);
            config.setFpsRoute(this.fpsRoute);
            config.setFpsHd(this.fpsHd);
            config.setFpsHome(this.fpsHome);
            config.setFpsNavi(this.fpsNavi);
            config.setFpsNaviLevel200(this.fpsNaviLevel200);
            config.setFpsInteractive(this.fpsInteractive);
            return config;
        }
    }
}
