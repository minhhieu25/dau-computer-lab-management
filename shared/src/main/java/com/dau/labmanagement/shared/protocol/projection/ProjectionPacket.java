package com.dau.labmanagement.shared.protocol.projection;

import java.util.Objects;
import java.util.UUID;

/** A single fragment of a compressed projection frame. */
public record ProjectionPacket(
        UUID sessionId,
        long frameId,
        int packetIndex,
        int packetCount,
        byte[] payload
) {
    public ProjectionPacket {
        Objects.requireNonNull(sessionId, "sessionId");
        Objects.requireNonNull(payload, "payload");

        if (frameId < 0
                || packetCount < 1
                || packetCount > ProjectionConfig.MAX_PACKETS
                || packetIndex < 0
                || packetIndex >= packetCount
                || payload.length < 1
                || payload.length > ProjectionConfig.MAX_PAYLOAD) {
            throw new IllegalArgumentException(
                    "Invalid projection packet");
        }

        payload = payload.clone();
    }

    @Override
    public byte[] payload() {
        return payload.clone();
    }
}
