package com.dau.labmanagement.shared.protocol.projection;

import java.util.Objects;
import java.util.UUID;

/** Starts a multicast projection session. */
public record ProjectionStartMessage(
        UUID sessionId,
        String multicastGroup,
        int port,
        int width,
        int height,
        int fps
) {
    public ProjectionStartMessage {
        Objects.requireNonNull(sessionId, "sessionId");

        if (!ProjectionConfig.GROUP.equals(multicastGroup)
                || port != ProjectionConfig.PORT) {
            throw new IllegalArgumentException(
                    "Unsupported multicast endpoint");
        }

        if (width != ProjectionConfig.WIDTH
                || height != ProjectionConfig.HEIGHT
                || fps != ProjectionConfig.FPS) {
            throw new IllegalArgumentException(
                    "Unsupported projection configuration");
        }
    }

    public static ProjectionStartMessage create(UUID sessionId) {
        return new ProjectionStartMessage(
                sessionId,
                ProjectionConfig.GROUP,
                ProjectionConfig.PORT,
                ProjectionConfig.WIDTH,
                ProjectionConfig.HEIGHT,
                ProjectionConfig.FPS
        );
    }
}
