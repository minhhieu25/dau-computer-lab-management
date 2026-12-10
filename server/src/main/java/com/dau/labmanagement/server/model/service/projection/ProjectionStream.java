package com.dau.labmanagement.server.model.service.projection;

import com.dau.labmanagement.shared.protocol.projection.ProjectionConfig;
import com.dau.labmanagement.shared.protocol.projection.ProjectionStartMessage;

import java.awt.AWTException;
import java.io.IOException;
import java.net.NetworkInterface;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** Captures and transmits the teacher's screen on a worker thread. */
public final class ProjectionStream implements AutoCloseable {

    private final ProjectionScreenCapture capture;
    private final ProjectionMulticastSender sender;
    private final Consumer<Exception> failureHandler;

    private final AtomicBoolean running = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();

    private Thread worker;

    public ProjectionStream(
            ProjectionStartMessage session,
            NetworkInterface networkInterface,
            Consumer<Exception> failureHandler
    ) throws IOException, AWTException {

        Objects.requireNonNull(session);
        this.failureHandler = Objects.requireNonNull(failureHandler);

        capture = new ProjectionScreenCapture(
                session.width(), session.height());

        sender = new ProjectionMulticastSender(
                session.sessionId(), networkInterface);
    }

    /** Starts the screen capture and transmission worker. */
    public synchronized void start() {
        if (closed.get()) {
            throw new IllegalStateException("Projection stream is closed");
        }

        if (!running.compareAndSet(false, true)) {
            return;
        }

        worker = Thread.ofVirtual()
                .name("projection-screen-stream")
                .start(this::streamLoop);
    }

    private void streamLoop() {
        long intervalNanos =
                1_000_000_000L / ProjectionConfig.FPS;

        try {
            while (running.get()) {
                long startedAt = System.nanoTime();

                byte[] frame = capture.capture();

                if (!running.get()) {
                    break;
                }

                sender.sendFrame(frame);

                long remaining = intervalNanos
                        - (System.nanoTime() - startedAt);

                if (remaining > 0) {
                    Thread.sleep(
                            remaining / 1_000_000,
                            (int) (remaining % 1_000_000));
                }
            }

        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();

            if (running.getAndSet(false)) {
                failureHandler.accept(exception);
            }

        } catch (IOException | RuntimeException exception) {
            if (running.getAndSet(false)) {
                failureHandler.accept(exception);
            }

        } finally {
            close();
        }
    }

    /** Returns transmission statistics for the active stream. */
    public ProjectionMulticastSender.Statistics statistics() {
        return sender.statistics();
    }

    @Override
    public synchronized void close() {
        running.set(false);

        if (!closed.compareAndSet(false, true)) {
            return;
        }

        sender.close();

        if (worker != null && worker != Thread.currentThread()) {
            worker.interrupt();
        }
    }
}
