package com.dau.labmanagement.shared.protocol.liveview;

import java.util.Objects;
import java.util.UUID;

public record LiveViewPacket(
        UUID streamId,
        long frameId,
        int packetIndex,
        int packetCount,
        byte[] payload) {

    public LiveViewPacket {
        Objects.requireNonNull(streamId, "streamId");
        Objects.requireNonNull(payload, "payload");

        if (frameId < 0
                || packetCount < 1
                || packetCount > 512
                || packetIndex < 0
                || packetIndex >= packetCount
                || payload.length == 0
                || payload.length > LiveViewPacketCodec.MAX_PAYLOAD) {
            throw new IllegalArgumentException("Invalid live-view packet");
        }

        payload = payload.clone();
    }

    @Override
    public byte[] payload() {
        return payload.clone();
    }
}