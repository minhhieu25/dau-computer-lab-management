package com.dau.labmanagement.shared.protocol.projection;

import java.io.ByteArrayOutputStream;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;

/** Reassembles multicast frames and tracks observed packet loss. */
public final class ProjectionFrameAssembler {

    private final UUID sessionId;

    private final TreeMap<Long, PendingFrame> pending =
            new TreeMap<>();

    private long finalizedThrough = -1;
    private long receivedPackets;
    private long lostPackets;
    private long completedFrames;
    private long droppedFrames;
    private long receivedBytes;

    public ProjectionFrameAssembler(UUID sessionId) {
        this.sessionId = Objects.requireNonNull(sessionId);
    }

    public synchronized Optional<byte[]> accept(
            ProjectionPacket packet,
            long nowMillis
    ) {
        expire(nowMillis);

        if (!sessionId.equals(packet.sessionId())
                || packet.frameId() <= finalizedThrough) {
            return Optional.empty();
        }

        PendingFrame frame = pending.get(packet.frameId());

        if (frame == null) {
            while (pending.size()
                    >= ProjectionConfig.MAX_PENDING_FRAMES) {
                discardThrough(pending.firstKey());
            }

            if (packet.frameId() <= finalizedThrough) {
                return Optional.empty();
            }

            frame = new PendingFrame(
                    packet.packetCount(), nowMillis);

            pending.put(packet.frameId(), frame);
        }

        if (frame.parts.length != packet.packetCount()
                || frame.parts[packet.packetIndex()] != null) {
            return Optional.empty();
        }

        byte[] payload = packet.payload();

        frame.parts[packet.packetIndex()] = payload;
        frame.received++;

        receivedPackets++;
        receivedBytes += payload.length
                + ProjectionConfig.HEADER_SIZE;

        if (frame.received != frame.parts.length) {
            return Optional.empty();
        }

        ByteArrayOutputStream output = new ByteArrayOutputStream();

        for (byte[] part : frame.parts) {
            output.writeBytes(part);
        }

        pending.remove(packet.frameId());
        discardThrough(packet.frameId());

        completedFrames++;

        return Optional.of(output.toByteArray());
    }

    public synchronized void expire(long nowMillis) {
        while (!pending.isEmpty()) {
            Map.Entry<Long, PendingFrame> first =
                    pending.firstEntry();

            if (nowMillis - first.getValue().createdAt
                    < ProjectionConfig.FRAME_TIMEOUT_MS) {
                break;
            }

            discardThrough(first.getKey());
        }
    }

    private void discardThrough(long frameId) {
        Iterator<Map.Entry<Long, PendingFrame>> iterator =
                pending.entrySet().iterator();

        while (iterator.hasNext()) {
            Map.Entry<Long, PendingFrame> entry = iterator.next();

            if (entry.getKey() > frameId) {
                break;
            }

            PendingFrame frame = entry.getValue();

            lostPackets += frame.parts.length - frame.received;
            droppedFrames++;

            iterator.remove();
        }

        finalizedThrough = Math.max(finalizedThrough, frameId);
    }

    public synchronized Statistics statistics() {
        return new Statistics(
                receivedPackets,
                lostPackets,
                completedFrames,
                droppedFrames,
                receivedBytes
        );
    }

    public record Statistics(
            long receivedPackets,
            long lostPackets,
            long completedFrames,
            long droppedFrames,
            long receivedBytes
    ) {
        public double lossPercent() {
            double total = (double) receivedPackets + lostPackets;

            return total == 0
                    ? 0
                    : lostPackets * 100.0 / total;
        }
    }

    private static final class PendingFrame {

        private final byte[][] parts;
        private final long createdAt;
        private int received;

        private PendingFrame(int count, long createdAt) {
            this.parts = new byte[count][];
            this.createdAt = createdAt;
        }
    }
}
