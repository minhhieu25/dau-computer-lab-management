package com.dau.labmanagement.shared.protocol.liveview;

import java.util.Objects;
import java.util.UUID;

public record MonitorStopMessage(UUID streamId) {

    public MonitorStopMessage {
        Objects.requireNonNull(streamId, "streamId");
    }
}