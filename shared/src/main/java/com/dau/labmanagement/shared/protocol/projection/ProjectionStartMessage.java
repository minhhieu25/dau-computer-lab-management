package com.dau.labmanagement.shared.protocol.projection;

import java.util.Objects;
import java.util.UUID;
import com.dau.labmanagement.shared.protocol.VideoQuality;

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

        if (fps != ProjectionConfig.FPS) {
            throw new IllegalArgumentException(
                    "Unsupported projection configuration");
        }
        VideoQuality.fromDimensions(width, height);
    }

    public static ProjectionStartMessage create(UUID sessionId) {
        return create(sessionId, VideoQuality.P480);
    }

    public static ProjectionStartMessage create(
            UUID sessionId, VideoQuality quality) {
        Objects.requireNonNull(quality, "quality");
        return new ProjectionStartMessage(
                sessionId,
                ProjectionConfig.GROUP,
                ProjectionConfig.PORT,
                quality.width(),
                quality.height(),
                ProjectionConfig.FPS
        );
    }
}
