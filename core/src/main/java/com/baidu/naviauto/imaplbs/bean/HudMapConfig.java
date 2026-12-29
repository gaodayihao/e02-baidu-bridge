package com.baidu.naviauto.imaplbs.bean;

import android.graphics.Rect;
import android.os.Parcel;
import android.os.Parcelable;
import java.util.Arrays;

public class HudMapConfig implements Parcelable {
    public static final float DEFAULT_MAP_LEVEL = 16.0f;
    public static final float MAX_MAP_LEVEL = 22.0f;
    public static final float MIN_MAP_LEVEL = 4.0f;

    public static final Creator<HudMapConfig> CREATOR = new Creator<HudMapConfig>() {
        @Override
        public HudMapConfig createFromParcel(Parcel parcel) {
            return new HudMapConfig(parcel);
        }

        @Override
        public HudMapConfig[] newArray(int size) {
            return new HudMapConfig[size];
        }
    };

    private int[] visibleElements;
    private int[] invisibleElements;
    private int width;
    private int height;
    private double offsetY;
    private double offsetX;
    private float mapLevel;
    private Rect enlargeDrawRect;

    private HudMapConfig() {
        this.width = 0;
        this.height = 0;
        this.offsetX = 0.0d;
        this.offsetY = 0.0d;
        this.mapLevel = DEFAULT_MAP_LEVEL;
        this.enlargeDrawRect = null;
    }

    protected HudMapConfig(Parcel parcel) {
        this.width = 0;
        this.height = 0;
        this.offsetX = 0.0d;
        this.offsetY = 0.0d;
        this.mapLevel = DEFAULT_MAP_LEVEL;
        this.enlargeDrawRect = null;
        this.visibleElements = parcel.createIntArray();
        this.invisibleElements = parcel.createIntArray();
        this.width = parcel.readInt();
        this.height = parcel.readInt();
        this.offsetY = parcel.readDouble();
        this.offsetX = parcel.readDouble();
        this.mapLevel = parcel.readFloat();
        this.enlargeDrawRect = parcel.readParcelable(Rect.class.getClassLoader());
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
        parcel.writeIntArray(this.visibleElements);
        parcel.writeIntArray(this.invisibleElements);
        parcel.writeInt(this.width);
        parcel.writeInt(this.height);
        parcel.writeDouble(this.offsetY);
        parcel.writeDouble(this.offsetX);
        parcel.writeFloat(this.mapLevel);
        parcel.writeParcelable(this.enlargeDrawRect, flags);
    }

    public int[] getVisibleElements() { return visibleElements; }
    public void setVisibleElements(int[] visibleElements) { this.visibleElements = visibleElements; }
    public int[] getInvisibleElements() { return invisibleElements; }
    public void setInvisibleElements(int[] invisibleElements) { this.invisibleElements = invisibleElements; }
    public int getWidth() { return width; }
    public void setWidth(int width) { this.width = width; }
    public int getHeight() { return height; }
    public void setHeight(int height) { this.height = height; }
    public double getOffsetY() { return offsetY; }
    public void setOffsetY(double offsetY) { this.offsetY = offsetY; }
    public double getOffsetX() { return offsetX; }
    public void setOffsetX(double offsetX) { this.offsetX = offsetX; }
    public float getMapLevel() { return mapLevel; }
    public void setMapLevel(float mapLevel) {
        if (mapLevel >= MIN_MAP_LEVEL && mapLevel <= MAX_MAP_LEVEL) {
            this.mapLevel = mapLevel;
        }
    }
    public Rect getEnlargeDrawRect() { return enlargeDrawRect; }
    public void setEnlargeDrawRect(Rect enlargeDrawRect) { this.enlargeDrawRect = enlargeDrawRect; }

    public final boolean isValid() {
        return this.width > 0 && this.height > 0;
    }

    @Override
    public String toString() {
        return "HudMapConfig{visibleElements:" + Arrays.toString(visibleElements)
                + ", invisibleElements:" + Arrays.toString(invisibleElements)
                + ", width:" + width
                + ", height:" + height
                + ", offsetY:" + offsetY
                + ", offsetX:" + offsetX
                + ", mapLevel:" + mapLevel
                + ", enlargeDrawRect:" + enlargeDrawRect + "}";
    }

    public static final class Builder {
        private int[] visibleElements;
        private int[] invisibleElements;
        private int width;
        private int height;
        private double offsetX;
        private double offsetY;
        private float mapLevel = DEFAULT_MAP_LEVEL;
        private Rect enlargeDrawRect;

        public Builder setVisibleElements(int[] visibleElements) { this.visibleElements = visibleElements; return this; }
        public Builder setInvisibleElements(int[] invisibleElements) { this.invisibleElements = invisibleElements; return this; }
        public Builder setWidth(int width) { this.width = width; return this; }
        public Builder setHeight(int height) { this.height = height; return this; }
        public Builder setOffsetX(double offsetX) { this.offsetX = offsetX; return this; }
        public Builder setOffsetY(double offsetY) { this.offsetY = offsetY; return this; }
        public Builder setMapLevel(float mapLevel) {
            if (mapLevel >= MIN_MAP_LEVEL && mapLevel <= MAX_MAP_LEVEL) {
                this.mapLevel = mapLevel;
            }
            return this;
        }
        public Builder setEnlargeDrawRect(Rect enlargeDrawRect) { this.enlargeDrawRect = enlargeDrawRect; return this; }

        public HudMapConfig build() {
            HudMapConfig config = new HudMapConfig();
            config.setVisibleElements(this.visibleElements);
            config.setInvisibleElements(this.invisibleElements);
            config.setWidth(this.width);
            config.setHeight(this.height);
            config.setOffsetX(this.offsetX);
            config.setOffsetY(this.offsetY);
            config.setMapLevel(this.mapLevel);
            config.setEnlargeDrawRect(this.enlargeDrawRect);
            return config;
        }
    }
}
