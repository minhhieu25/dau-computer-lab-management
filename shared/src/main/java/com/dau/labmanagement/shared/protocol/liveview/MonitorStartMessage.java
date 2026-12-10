package com.dau.labmanagement.shared.protocol.liveview;

import com.dau.labmanagement.shared.protocol.VideoQuality;

import java.util.UUID;

public record MonitorStartMessage(
        UUID streamId,
        int udpPort,
        VideoQuality quality) {

    public MonitorStartMessage {
        if (streamId == null || udpPort < 1 || udpPort > 65535) {
            throw new IllegalArgumentException("Invalid monitor request");
        }
        if (quality == null) {
            quality = VideoQuality.P480;
        }
    }

    public MonitorStartMessage(UUID streamId, int udpPort) {
        this(streamId, udpPort, VideoQuality.P480);
    }
}