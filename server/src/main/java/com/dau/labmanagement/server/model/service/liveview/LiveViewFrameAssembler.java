package com.dau.labmanagement.server.model.service.liveview;

import com.dau.labmanagement.shared.protocol.liveview.LiveViewPacket;
import com.dau.labmanagement.shared.protocol.liveview.LiveViewPacketCodec;

import java.io.ByteArrayOutputStream;
import java.net.InetAddress;
import java.time.Duration;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;

public final class LiveViewFrameAssembler {

    private static final int MAX_PENDING_FRAMES = 8;
    private static final long FRAME_TIMEOUT =
            Duration.ofMillis(200).toNanos();

    private final Map<Long, PendingFrame> pending = new TreeMap<>();

    private UUID streamId;
    private InetAddress sourceAddress;

    private long lastDisplayedFrame = -1;
    private long retiredThrough = -1;

    private long measurementStarted;
    private long completedFrames;
    private long droppedFrames;
    private long receivedPackets;
    private long lostPackets;
    private long receivedBytes;

    public synchronized void select(
            UUID streamId, InetAddress sourceAddress, long nowNanos) {

        this.streamId = Objects.requireNonNull(streamId);
        this.sourceAddress = Objects.requireNonNull(sourceAddress);

        pending.clear();
        lastDisplayedFrame = -1;
        retiredThrough = -1;
        measurementStarted = nowNanos;

        completedFrames = 0;
        droppedFrames = 0;
        receivedPackets = 0;
        lostPackets = 0;
        receivedBytes = 0;
    }

    public synchronized void stop() {
        streamId = null;
        sourceAddress = null;
        pending.clear();
    }

    public synchronized Optional<byte[]> accept(
            InetAddress sender,
            LiveViewPacket packet,
            long nowNanos) {

        expire(nowNanos);

        if (streamId == null
                || !streamId.equals(packet.streamId())
                || !sourceAddress.equals(sender)) {
            return Optional.empty();
        }

        long frameId = packet.frameId();

        if (frameId <= retiredThrough
                || frameId <= lastDisplayedFrame) {
            return Optional.empty();
        }

        PendingFrame frame = pending.get(frameId);

        if (frame == null) {
            if (pending.size() >= MAX_PENDING_FRAMES) {
                long oldest = pending.keySet().iterator().next();
                discard(oldest);

                if (frameId <= retiredThrough) {
                    return Optional.empty();
                }
            }

            frame = new PendingFrame(
                    packet.packetCount(), nowNanos);
            pending.put(frameId, frame);
        }

        if (frame.parts.length != packet.packetCount()
                || frame.parts[packet.packetIndex()] != null) {
            return Optional.empty();
        }

        byte[] payload = packet.payload();
        frame.parts[packet.packetIndex()] = payload;
        frame.received++;

        receivedPackets++;
        receivedBytes += LiveViewPacketCodec.HEADER_SIZE
                + payload.length;

        if (frame.received != frame.parts.length) {
            return Optional.empty();
        }

        ByteArrayOutputStream output = new ByteArrayOutputStream();

        for (byte[] part : frame.parts) {
            output.writeBytes(part);
        }

        pending.remove(frameId);
        completedFrames++;
        lastDisplayedFrame = frameId;

        // Older incomplete frames are no longer useful for live display.
        Iterator<Map.Entry<Long, PendingFrame>> iterator =
                pending.entrySet().iterator();

        while (iterator.hasNext()) {
            Map.Entry<Long, PendingFrame> entry = iterator.next();

            if (entry.getKey() < frameId) {
                countDropped(entry.getValue());
                iterator.remove();
            }
        }

        retiredThrough = Math.max(retiredThrough, frameId);

        return Optional.of(output.toByteArray());
    }

    public synchronized void expire(long nowNanos) {
        Iterator<Map.Entry<Long, PendingFrame>> iterator =
                pending.entrySet().iterator();

        while (iterator.hasNext()) {
            Map.Entry<Long, PendingFrame> entry = iterator.next();

            if (nowNanos - entry.getValue().createdAt
                    >= FRAME_TIMEOUT) {

                countDropped(entry.getValue());
                retiredThrough = Math.max(
                        retiredThrough, entry.getKey());

                iterator.remove();
            }
        }

        // Discard frames older than an already retired frame.
        iterator = pending.entrySet().iterator();

        while (iterator.hasNext()) {
            Map.Entry<Long, PendingFrame> entry = iterator.next();

            if (entry.getKey() <= retiredThrough) {
                countDropped(entry.getValue());
                iterator.remove();
            }
        }
    }

    private void discard(long frameId) {
        PendingFrame frame = pending.remove(frameId);

        if (frame != null) {
            countDropped(frame);
            retiredThrough = Math.max(retiredThrough, frameId);
        }
    }

    private void countDropped(PendingFrame frame) {
        droppedFrames++;
        lostPackets += frame.parts.length - frame.received;
    }

    public synchronized LiveViewMetrics metrics(long nowNanos) {
        expire(nowNanos);

        double seconds = Math.max(
                0.001,
                (nowNanos - measurementStarted) / 1_000_000_000.0);

        long expectedPackets = receivedPackets + lostPackets;

        double loss = expectedPackets == 0
                ? 0.0
                : lostPackets * 100.0 / expectedPackets;

        return new LiveViewMetrics(
                completedFrames / seconds,
                receivedBytes * 8.0 / seconds / 1_000_000.0,
                loss,
                completedFrames,
                droppedFrames,
                receivedPackets,
                lostPackets);
    }

    private static final class PendingFrame {

        private final byte[][] parts;
        private final long createdAt;
        private int received;

        private PendingFrame(int packetCount, long createdAt) {
            this.parts = new byte[packetCount][];
            this.createdAt = createdAt;
        }
    }
}