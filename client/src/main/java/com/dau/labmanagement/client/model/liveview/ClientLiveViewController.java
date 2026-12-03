package com.dau.labmanagement.client.model.liveview;

import com.dau.labmanagement.shared.protocol.ProtocolFrame;
import com.dau.labmanagement.shared.protocol.codec.TcpFrameCodec;
import com.dau.labmanagement.shared.protocol.liveview.MonitorStartMessage;
import com.dau.labmanagement.shared.protocol.liveview.MonitorStopMessage;

import java.net.InetAddress;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class ClientLiveViewController implements AutoCloseable {

    private static final Logger LOG =
            LoggerFactory.getLogger(ClientLiveViewController.class);

    private Supplier<CompletableFuture<Void>> showWarning =
            () -> CompletableFuture.failedFuture(
                    new IllegalStateException(
                            "Monitoring warning unavailable"));

    private Runnable hideWarning = () -> { };

    private LiveViewSender sender;
    private UUID activeStream;

    public synchronized void setWarningActions(
            Supplier<CompletableFuture<Void>> show,
            Runnable hide) {

        showWarning = show;
        hideWarning = hide;
    }

    public synchronized void handle(
            ProtocolFrame frame,
            InetAddress serverAddress) {

        try {
            switch (frame.type()) {
                case MON_START -> {
                    MonitorStartMessage message =
                            TcpFrameCodec.payloadAs(
                                    frame,
                                    MonitorStartMessage.class);

                    start(message, serverAddress);
                }

                case MON_STOP -> {
                    MonitorStopMessage message =
                            TcpFrameCodec.payloadAs(
                                    frame,
                                    MonitorStopMessage.class);

                    if (message.streamId().equals(activeStream)) {
                        stop();
                    }
                }

                default -> {
                    // Other commands belong to other features.
                }
            }
        } catch (Exception exception) {
            LOG.warn("Invalid monitoring command", exception);
            stop();
        }
    }

    private synchronized void start(
            MonitorStartMessage message,
            InetAddress serverAddress) {

        stop();

        UUID stream = message.streamId();
        activeStream = stream;

        showWarning.get().whenComplete((ignored, error) -> {
            synchronized (this) {
                if (!stream.equals(activeStream)) {
                    return;
                }

                if (error != null) {
                    LOG.warn("Monitoring warning failed", error);
                    stop();
                    return;
                }

                sender = new LiveViewSender(
                        stream,
                        serverAddress,
                        message.udpPort(),
                        () -> onSenderStopped(stream));

                sender.start();
            }
        });
    }

    private synchronized void onSenderStopped(UUID stream) {
        if (stream.equals(activeStream)) {
            stop();
        }
    }

    public synchronized void stop() {
        activeStream = null;

        LiveViewSender previous = sender;
        sender = null;

        if (previous != null) {
            previous.close();
        }

        hideWarning.run();
    }

    @Override
    public void close() {
        stop();
    }
}