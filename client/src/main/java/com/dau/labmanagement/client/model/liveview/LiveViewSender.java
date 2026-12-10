package com.dau.labmanagement.client.model.liveview;

import com.dau.labmanagement.shared.protocol.VideoQuality;
import com.dau.labmanagement.shared.protocol.liveview.LiveViewPacketCodec;
import com.dau.labmanagement.shared.protocol.liveview.MjpegPacketizer;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class LiveViewSender implements AutoCloseable {

    private static final Logger LOG =
            LoggerFactory.getLogger(LiveViewSender.class);

    private final UUID streamId;
    private final InetAddress serverAddress;
    private final int serverPort;
    private final Runnable onStopped;
    private final VideoQuality quality;

    private final AtomicBoolean running = new AtomicBoolean();

    private volatile DatagramSocket socket;
    private Thread worker;

    public LiveViewSender(
            UUID streamId,
            InetAddress serverAddress,
            int serverPort,
            Runnable onStopped) {
        this(streamId, serverAddress, serverPort, VideoQuality.P480, onStopped);
    }

    public LiveViewSender(
            UUID streamId,
            InetAddress serverAddress,
            int serverPort,
            VideoQuality quality,
            Runnable onStopped) {

        this.streamId = streamId;
        this.serverAddress = serverAddress;
        this.serverPort = serverPort;
        this.quality = java.util.Objects.requireNonNull(quality);
        this.onStopped = onStopped;
    }

    public UUID streamId() {
        return streamId;
    }

    public synchronized void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }

        worker = Thread.ofPlatform()
                .daemon(true)
                .name("live-view-sender")
                .start(this::sendLoop);
    }

    private void sendLoop() {
        long frameId = 0;

        try (DatagramSocket udpSocket = new DatagramSocket()) {
            socket = udpSocket;

            ScreenCaptureAgent capture =
                    new ScreenCaptureAgent(quality);

            while (running.get()) {
                long started = System.nanoTime();

                byte[] jpeg = capture.captureJpeg();

                for (var packet : MjpegPacketizer.packetize(
                        streamId, frameId++, jpeg)) {

                    if (!running.get()) {
                        break;
                    }

                    byte[] encoded =
                            LiveViewPacketCodec.encode(packet);

                    udpSocket.send(new DatagramPacket(
                            encoded,
                            encoded.length,
                            serverAddress,
                            serverPort));
                }

                long elapsedMillis =
                        (System.nanoTime() - started) / 1_000_000;

                long remaining = 200 - elapsedMillis;

                if (remaining > 0 && running.get()) {
                    Thread.sleep(remaining);
                }
            }

        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();

        } catch (Exception exception) {
            if (running.get()) {
                LOG.warn("Live-view sender stopped", exception);
            }

        } finally {
            running.set(false);
            socket = null;
            onStopped.run();
        }
    }

    @Override
    public synchronized void close() {
        running.set(false);

        DatagramSocket current = socket;

        if (current != null) {
            current.close();
        }

        if (worker != null) {
            worker.interrupt();
        }
    }
}