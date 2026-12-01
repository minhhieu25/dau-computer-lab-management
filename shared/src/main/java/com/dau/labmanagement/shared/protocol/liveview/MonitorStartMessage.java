package com.dau.labmanagement.shared.protocol.liveview;

import java.util.UUID;

public record MonitorStartMessage(UUID streamId, int udpPort) {

    public MonitorStartMessage {
        if (streamId == null || udpPort < 1 || udpPort > 65535) {
            throw new IllegalArgumentException("Invalid monitor request");
        }
    }
}