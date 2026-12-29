package com.baidu.naviauto.imaplbs;

interface IEventListener {
    oneway void onEvent(String encryptedResponseJson);
}
