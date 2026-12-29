package com.baidu.naviauto.imaplbs;

import android.os.SharedMemory;
import com.baidu.naviauto.imaplbs.IEventListener;

interface IMapAutoAPIService {
    String send(String payload);
    void setSDKEventListener(IEventListener listener, String pid);
    void removeSDKEventListener(String pid);
    SharedMemory sendForSharedMemory(String payload);
    void closeSharedMemory(String key);
}
