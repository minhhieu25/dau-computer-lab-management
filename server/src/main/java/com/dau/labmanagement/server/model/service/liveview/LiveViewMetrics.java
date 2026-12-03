package com.dau.labmanagement.server.model.service.liveview;

public record LiveViewMetrics(
        double fps,
        double bandwidthMbps,
        double packetLossPercent,
        long completedFrames,
        long droppedFrames,
        long receivedPackets,
        long lostPackets) {
}