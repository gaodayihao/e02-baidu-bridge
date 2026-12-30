package com.baidu.naviauto;

interface IOnMessageListener {
    void onMsgArrive(String cmd, String reqId, String msg);
    void onPushMsg(String topic, String msg);
    void onError(String reqId, int errorCode, String errorMsg);
}
