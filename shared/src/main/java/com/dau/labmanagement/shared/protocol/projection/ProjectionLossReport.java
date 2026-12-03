package com.dau.labmanagement.shared.protocol.projection;

import java.util.Objects;
import java.util.UUID;

/** Reports cumulative multicast reception statistics. */
public record ProjectionLossReport(
        UUID sessionId,
        long receivedPackets,
        long lostPackets,
        long completedFrames,
        long droppedFrames,
        double fps,
        double bandwidthMbps
) {
    public ProjectionLossReport {
        Objects.requireNonNull(sessionId, "sessionId");

        if (receivedPackets < 0 || lostPackets < 0
                || completedFrames < 0 || droppedFrames < 0
                || !Double.isFinite(fps) || fps < 0
                || !Double.isFinite(bandwidthMbps)
                || bandwidthMbps < 0) {
            throw new IllegalArgumentException(
                    "Invalid projection statistics");
        }
    }

    public double lossPercent() {
        double total = (double) receivedPackets + lostPackets;

        return total == 0
                ? 0
                : lostPackets * 100.0 / total;
    }
}
