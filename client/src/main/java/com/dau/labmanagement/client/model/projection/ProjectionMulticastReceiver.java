package com.dau.labmanagement.client.model.projection;

import com.dau.labmanagement.shared.protocol.projection.*;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;

import java.util.Arrays;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** Receives multicast frames and reports observed packet loss. */
public final class ProjectionMulticastReceiver
        implements AutoCloseable {

    private final ProjectionStartMessage session;
    private final InetAddress serverAddress;
    private final NetworkInterface networkInterface;

    private final Consumer<byte[]> frameConsumer;
    private final Consumer<ProjectionLossReport> reportConsumer;
    private final Runnable failureHandler;

    private final ProjectionFrameAssembler assembler;

    private final MulticastSocket socket;
    private final InetSocketAddress group;

    private final AtomicBoolean running = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();

    public ProjectionMulticastReceiver(
            ProjectionStartMessage session,
            InetAddress serverAddress,
            NetworkInterface networkInterface,
            Consumer<byte[]> frameConsumer,
            Consumer<ProjectionLossReport> reportConsumer,
            Runnable failureHandler
    ) throws IOException {

        this.session = Objects.requireNonNull(session);
        this.serverAddress = Objects.requireNonNull(serverAddress);
        this.networkInterface = Objects.requireNonNull(networkInterface);

        this.frameConsumer = Objects.requireNonNull(frameConsumer);
        this.reportConsumer = Objects.requireNonNull(reportConsumer);
        this.failureHandler = Objects.requireNonNull(failureHandler);

        assembler = new ProjectionFrameAssembler(session.sessionId());

        group = new InetSocketAddress(
                InetAddress.getByName(session.multicastGroup()),
                session.port());

        socket = new MulticastSocket(null);

        try {
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(session.port()));

            socket.setReceiveBufferSize(1024 * 1024);
            socket.setSoTimeout(100);

            socket.joinGroup(group, networkInterface);

        } catch (IOException | RuntimeException exception) {
            socket.close();
            throw exception;
        }
    }

    public synchronized void start() {
        if (closed.get()) {
            throw new IllegalStateException("Receiver is closed");
        }

        if (running.compareAndSet(false, true)) {
            Thread.ofVirtual().start(this::receiveLoop);
        }
    }

    private void receiveLoop() {
        byte[] buffer = new byte[
                ProjectionConfig.MAX_DATAGRAM + 1];

        DatagramPacket datagram =
                new DatagramPacket(buffer, buffer.length);

        long lastReport = monotonicMillis();

        long previousFrames = 0;
        long previousBytes = 0;

        try {
            while (running.get()) {

                try {
                    datagram.setLength(buffer.length);
                    socket.receive(datagram);

                    if (serverAddress.equals(datagram.getAddress())
                            && datagram.getLength()
                            <= ProjectionConfig.MAX_DATAGRAM) {

                        byte[] data = Arrays.copyOf(
                                datagram.getData(),
                                datagram.getLength());

                        ProjectionPacket packet = null;

                        try {
                            packet = ProjectionPacketCodec.decode(data);
                        } catch (IllegalArgumentException ignored) {
                            // Ignore malformed datagrams.
                        }

                        if (packet != null) {
                            var frame = assembler.accept(
                                    packet, monotonicMillis());

                            if (running.get() && frame.isPresent()) {
                                frameConsumer.accept(frame.get());
                            }
                        }
                    }

                } catch (SocketTimeoutException ignored) {
                    // Continue expiration and reporting without traffic.
                }

                long now = monotonicMillis();

                assembler.expire(now);

                if (now - lastReport
                        >= ProjectionConfig.REPORT_INTERVAL_MS) {

                    var stats = assembler.statistics();

                    double seconds = (now - lastReport) / 1000.0;

                    double fps =
                            (stats.completedFrames() - previousFrames)
                            / seconds;

                    double bandwidth =
                            (stats.receivedBytes() - previousBytes)
                            * 8.0 / seconds / 1_000_000.0;

                    reportConsumer.accept(
                            new ProjectionLossReport(
                                    session.sessionId(),
                                    stats.receivedPackets(),
                                    stats.lostPackets(),
                                    stats.completedFrames(),
                                    stats.droppedFrames(),
                                    fps,
                                    bandwidth));

                    previousFrames = stats.completedFrames();
                    previousBytes = stats.receivedBytes();
                    lastReport = now;
                }
            }

        } catch (IOException | RuntimeException exception) {
            if (running.getAndSet(false)) {
                close();
                failureHandler.run();
            }

        } finally {
            close();
        }
    }

    private static long monotonicMillis() {
        return System.nanoTime() / 1_000_000L;
    }

    public ProjectionFrameAssembler.Statistics statistics() {
        return assembler.statistics();
    }

    @Override
    public synchronized void close() {
        running.set(false);

        if (!closed.compareAndSet(false, true)) {
            return;
        }

        try {
            socket.leaveGroup(group, networkInterface);
        } catch (IOException ignored) {
            // Closing the socket also releases membership.
        } finally {
            socket.close();
        }
    }
}
