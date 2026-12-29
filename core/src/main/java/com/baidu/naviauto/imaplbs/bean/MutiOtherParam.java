package com.baidu.naviauto.imaplbs.bean;

import android.os.Parcel;
import android.os.Parcelable;

public class MutiOtherParam implements Parcelable {
    public static final Creator<MutiOtherParam> CREATOR = new Creator<MutiOtherParam>() {
        @Override
        public MutiOtherParam createFromParcel(Parcel parcel) {
            return new MutiOtherParam(parcel);
        }

        @Override
        public MutiOtherParam[] newArray(int size) {
            return new MutiOtherParam[size];
        }
    };

    private boolean compassWheelVisible;
    private boolean naviLineVisible;
    private boolean unhightlightRouteVisible;

    public MutiOtherParam() {
        this.compassWheelVisible = true;
        this.naviLineVisible = true;
        this.unhightlightRouteVisible = true;
    }

    public MutiOtherParam(Parcel parcel) {
        this.compassWheelVisible = parcel.readByte() != 0;
        this.naviLineVisible = parcel.readByte() != 0;
        this.unhightlightRouteVisible = parcel.readByte() != 0;
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(Parcel parcel, int flags) {
        parcel.writeByte(this.compassWheelVisible ? (byte) 1 : (byte) 0);
        parcel.writeByte(this.naviLineVisible ? (byte) 1 : (byte) 0);
        parcel.writeByte(this.unhightlightRouteVisible ? (byte) 1 : (byte) 0);
    }

    public boolean isCompassWheelVisible() { return compassWheelVisible; }
    public void setCompassWheelVisible(boolean compassWheelVisible) { this.compassWheelVisible = compassWheelVisible; }
    public boolean isNaviLineVisible() { return naviLineVisible; }
    public void setNaviLineVisible(boolean naviLineVisible) { this.naviLineVisible = naviLineVisible; }
    public boolean isUnhightlightRouteVisible() { return unhightlightRouteVisible; }
    public void setUnhightlightRouteVisible(boolean unhightlightRouteVisible) { this.unhightlightRouteVisible = unhightlightRouteVisible; }
}
