package com.dau.labmanagement.shared.protocol.projection;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Splits compressed frames into bounded UDP datagrams. */
public final class ProjectionPacketizer {

    private ProjectionPacketizer() {
    }

    public static List<ProjectionPacket> split(
            UUID sessionId,
            long frameId,
            byte[] image
    ) {
        Objects.requireNonNull(sessionId, "sessionId");
        Objects.requireNonNull(image, "image");

        int maxPayload = ProjectionConfig.MAX_PAYLOAD;

        if (image.length == 0
                || image.length >
                maxPayload * ProjectionConfig.MAX_PACKETS) {
            throw new IllegalArgumentException(
                    "Invalid compressed frame size");
        }

        int count = (image.length + maxPayload - 1) / maxPayload;

        List<ProjectionPacket> packets = new ArrayList<>(count);

        for (int index = 0; index < count; index++) {
            int start = index * maxPayload;
            int end = Math.min(start + maxPayload, image.length);

            packets.add(new ProjectionPacket(
                    sessionId,
                    frameId,
                    index,
                    count,
                    Arrays.copyOfRange(image, start, end)
            ));
        }

        return List.copyOf(packets);
    }
}
