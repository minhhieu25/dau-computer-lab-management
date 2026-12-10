package com.dau.labmanagement.client.model.projection;

import com.dau.labmanagement.shared.protocol.projection.*;

import java.io.IOException;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;

/** Manages the projection lifecycle for one TCP connection. */
public final class ClientProjectionController implements AutoCloseable {

    private final InetAddress serverAddress;
    private final InetAddress localAddress;

    private final Consumer<Boolean> focusConsumer;
    private final Consumer<byte[]> frameConsumer;
    private final Consumer<ProjectionLossReport> reportConsumer;
    private final Consumer<String> statusConsumer;

    private ProjectionMulticastReceiver receiver;
    private UUID activeSessionId;
    private boolean closed;

    public ClientProjectionController(
            InetAddress serverAddress,
            InetAddress localAddress,
            Consumer<Boolean> focusConsumer,
            Consumer<byte[]> frameConsumer,
            Consumer<ProjectionLossReport> reportConsumer,
            Consumer<String> statusConsumer
    ) {
        this.serverAddress = Objects.requireNonNull(serverAddress);
        this.localAddress = Objects.requireNonNull(localAddress);
        this.focusConsumer = Objects.requireNonNull(focusConsumer);
        this.frameConsumer = Objects.requireNonNull(frameConsumer);
        this.reportConsumer = Objects.requireNonNull(reportConsumer);
        this.statusConsumer = Objects.requireNonNull(statusConsumer);
    }

    public synchronized void start(ProjectionStartMessage message) {

        if (closed || message.sessionId().equals(activeSessionId)) {
            return;
        }

        stopInternal();

        UUID sessionId = message.sessionId();

        try {
            NetworkInterface networkInterface =
                    NetworkInterface.getByInetAddress(localAddress);

            if (networkInterface == null
                    || !networkInterface.isUp()
                    || !networkInterface.supportsMulticast()) {
                throw new IOException(
                        "Network interface does not support multicast");
            }

            receiver = new ProjectionMulticastReceiver(
                    message,
                    serverAddress,
                    networkInterface,
                    frame -> acceptFrame(sessionId, frame),
                    report -> acceptReport(sessionId, report),
                    () -> onReceiverFailure(sessionId));

            activeSessionId = sessionId;

            RuntimeException focusFailure = null;
            try {
                focusConsumer.accept(true);
            } catch (RuntimeException exception) {
                focusFailure = exception;
            }

            receiver.start();

            statusConsumer.accept(focusFailure == null
                    ? "Projection is active"
                    : "Projection is active, but input blocking failed: "
                            + focusFailure.getMessage());

        } catch (IOException | RuntimeException exception) {

            stopInternal();

            statusConsumer.accept(
                    "Could not join projection: "
                            + exception.getMessage());
        }
    }

    private synchronized void acceptFrame(
            UUID sessionId, byte[] frame
    ) {
        if (!closed && sessionId.equals(activeSessionId)) {
            frameConsumer.accept(frame);
        }
    }

    private void acceptReport(
            UUID sessionId, ProjectionLossReport report
    ) {
        synchronized (this) {
            if (closed || !sessionId.equals(activeSessionId)) {
                return;
            }
        }

        reportConsumer.accept(report);
    }

    public synchronized void stop(ProjectionStopMessage message) {
        if (message.sessionId().equals(activeSessionId)) {
            stopInternal();
            statusConsumer.accept("Projection stopped");
        }
    }

    private synchronized void onReceiverFailure(UUID sessionId) {
        if (sessionId.equals(activeSessionId)) {
            stopInternal();
            statusConsumer.accept("Projection connection lost");
        }
    }

    public synchronized boolean isActive() {
        return activeSessionId != null;
    }

    public synchronized void failSafe() {
        stopInternal();
    }

    private void stopInternal() {

        boolean wasActive = activeSessionId != null;

        activeSessionId = null;

        ProjectionMulticastReceiver previous = receiver;
        receiver = null;

        if (previous != null) {
            previous.close();
        }

        if (wasActive) {
            focusConsumer.accept(false);
        }
    }

    @Override
    public synchronized void close() {
        closed = true;
        stopInternal();
    }
}
