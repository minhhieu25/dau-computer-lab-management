package com.dau.labmanagement.client.model.net;

import com.dau.labmanagement.client.model.projection.ClientProjectionController;
import com.dau.labmanagement.shared.protocol.*;
import com.dau.labmanagement.shared.protocol.codec.TcpFrameCodec;
import com.dau.labmanagement.shared.protocol.message.LoginAckMessage;
import com.dau.labmanagement.shared.protocol.projection.*;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Single TCP reader for login and classroom projection commands. */
public final class ClientMessageDispatcher implements AutoCloseable {

    private static final Logger LOG =
            LoggerFactory.getLogger(ClientMessageDispatcher.class);

    private final TcpClient client;
    private final ClientProjectionController projection;
    private final Runnable connectionLostHandler;

    private final AtomicBoolean running = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();

    private final ArrayBlockingQueue<LoginAckMessage> loginReplies =
            new ArrayBlockingQueue<>(8);

    private Thread reader;

    public ClientMessageDispatcher(
            TcpClient client,
            ClientProjectionController projection,
            Runnable connectionLostHandler
    ) {
        this.client = Objects.requireNonNull(client);
        this.projection = Objects.requireNonNull(projection);
        this.connectionLostHandler =
                Objects.requireNonNull(connectionLostHandler);
    }

    public synchronized void start() {

        if (closed.get()) {
            throw new IllegalStateException("Dispatcher is closed");
        }

        if (running.compareAndSet(false, true)) {
            reader = Thread.ofVirtual()
                    .name("client-message-dispatcher")
                    .start(this::readLoop);
        }
    }

    private void readLoop() {
        try {
            while (running.get()) {

                ProtocolFrame frame = client.receive();

                if (frame == null) {
                    throw new IOException("Server closed TCP connection");
                }

                if (frame.version() != ProtocolVersion.CURRENT) {
                    throw new IOException("Unsupported protocol version");
                }

                switch (frame.type()) {

                    case LOGIN_ACK -> {
                        LoginAckMessage reply =
                                TcpFrameCodec.payloadAs(
                                        frame, LoginAckMessage.class);

                        if (!loginReplies.offer(reply)) {
                            throw new IOException(
                                    "Login reply queue is full");
                        }
                    }

                    case PROJ_START -> projection.start(
                            TcpFrameCodec.payloadAs(
                                    frame, ProjectionStartMessage.class));

                    case PROJ_STOP -> projection.stop(
                            TcpFrameCodec.payloadAs(
                                    frame, ProjectionStopMessage.class));

                    default -> LOG.debug(
                            "Ignoring message {}", frame.type());
                }
            }

        } catch (IOException | RuntimeException exception) {
            if (running.get()) {
                LOG.warn("TCP dispatcher stopped: {}",
                        exception.getMessage());
            }

        } finally {
            if (running.getAndSet(false)) {
                connectionLostHandler.run();
            }

            close();
        }
    }

    public LoginAckMessage awaitLoginAck() throws IOException {

        long deadline = System.nanoTime()
                + TimeUnit.SECONDS.toNanos(10);

        try {
            while (running.get()
                    && System.nanoTime() < deadline) {

                LoginAckMessage reply =
                        loginReplies.poll(200, TimeUnit.MILLISECONDS);

                if (reply != null) {
                    return reply;
                }
            }

            throw new IOException(
                    "Login response timed out or connection was lost");

        } catch (InterruptedException exception) {

            Thread.currentThread().interrupt();

            throw new IOException(
                    "Login response interrupted", exception);
        }
    }

    @Override
    public synchronized void close() {

        running.set(false);

        if (!closed.compareAndSet(false, true)) {
            return;
        }

        loginReplies.clear();

        try {
            client.close();
        } catch (IOException exception) {
            LOG.debug("Could not close TCP client", exception);
        }

        projection.close();

        if (reader != null && reader != Thread.currentThread()) {
            reader.interrupt();
        }
    }
}
