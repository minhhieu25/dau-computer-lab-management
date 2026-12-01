package com.dau.labmanagement.shared.protocol.projection;

import java.util.Objects;
import java.util.UUID;

/** Stops the specified projection session. */
public record ProjectionStopMessage(UUID sessionId) {

    public ProjectionStopMessage {
        Objects.requireNonNull(sessionId, "sessionId");
    }
}
