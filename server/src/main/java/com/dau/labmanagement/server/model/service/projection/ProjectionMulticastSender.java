package com.dau.labmanagement.server.model.service.projection;

import com.dau.labmanagement.shared.protocol.projection.*;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.InetAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.util.Objects;
import java.util.UUID;

/** Sends compressed frames through a single multicast stream. */
public final class ProjectionMulticastSender implements AutoCloseable {

    private final MulticastSocket socket;
    private final InetAddress group;
    private final UUID sessionId;

    private long frameId;
    private long sentFrames;
    private long sentPackets;
    private long sentBytes;

    private final long startedAt = System.nanoTime();

    public ProjectionMulticastSender(
            UUID sessionId,
            NetworkInterface networkInterface
    ) throws IOException {

        this.sessionId = Objects.requireNonNull(sessionId);

        Objects.requireNonNull(
                networkInterface, "networkInterface");

        group = InetAddress.getByName(ProjectionConfig.GROUP);

        socket = new MulticastSocket();

        try {
            socket.setNetworkInterface(networkInterface);
            socket.setTimeToLive(ProjectionConfig.TTL);

        } catch (IOException | RuntimeException exception) {
            socket.close();
            throw exception;
        }
    }

    public synchronized void sendFrame(byte[] image)
            throws IOException {

        var packets = ProjectionPacketizer.split(
                sessionId, frameId++, image);

        for (ProjectionPacket packet : packets) {
            byte[] data = ProjectionPacketCodec.encode(packet);

            socket.send(new DatagramPacket(
                    data,
                    data.length,
                    group,
                    ProjectionConfig.PORT));

            sentPackets++;
            sentBytes += data.length;
        }

        sentFrames++;
    }

    public synchronized Statistics statistics() {
        double seconds = Math.max(
                0.001,
                (System.nanoTime() - startedAt) / 1_000_000_000.0);

        return new Statistics(
                sentFrames,
                sentPackets,
                sentBytes,
                sentFrames / seconds,
                sentBytes * 8.0 / seconds / 1_000_000.0);
    }

    @Override
    public void close() {
        socket.close();
    }

    public record Statistics(
            long sentFrames,
            long sentPackets,
            long sentBytes,
            double fps,
            double bandwidthMbps
    ) {
    }
}
