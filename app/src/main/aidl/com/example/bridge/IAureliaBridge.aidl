package com.example.bridge;

import com.example.bridge.IAureliaBridgeCallback;

interface IAureliaBridge {
    int getProtocolVersion();
    void executeRequest(String requestJson, IAureliaBridgeCallback callback);
    void completePairing(String pairingRequestJson, IAureliaBridgeCallback callback);
    String getConnectionStatusJson();
}
