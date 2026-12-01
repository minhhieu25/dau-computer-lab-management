package com.dau.labmanagement.client.model.net;

import com.dau.labmanagement.shared.protocol.MessageType;
import com.dau.labmanagement.shared.protocol.ProtocolFrame;
import com.dau.labmanagement.shared.protocol.ProtocolVersion;

import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

public final class ClientMessageDispatcher implements AutoCloseable {

    private final TcpClient client;
    private final Consumer<ProtocolFrame> commandHandler;
    private final Runnable disconnectHandler;

    private final BlockingQueue<ProtocolFrame> loginReplies =
            new ArrayBlockingQueue<>(4);

    private final AtomicBoolean running = new AtomicBoolean();

    private Thread reader;

    public ClientMessageDispatcher(
            TcpClient client,
            Consumer<ProtocolFrame> commandHandler,
            Runnable disconnectHandler) {

        this.client = Objects.requireNonNull(client);
        this.commandHandler = Objects.requireNonNull(commandHandler);
        this.disconnectHandler =
                Objects.requireNonNull(disconnectHandler);
    }

    public synchronized void start() {
        if (!running.compareAndSet(false, true)) {
            throw new IllegalStateException(
                    "Dispatcher is already running");
        }

        reader = Thread.ofVirtual()
                .name("client-message-dispatcher")
                .start(this::readLoop);
    }

    private void readLoop() {
        try {
            while (running.get()) {
                ProtocolFrame frame = client.receive();

                if (frame == null) {
                    break;
                }

                if (frame.version() != ProtocolVersion.CURRENT) {
                    throw new IOException(
                            "Unsupported protocol version");
                }

                if (frame.type() == MessageType.LOGIN_ACK) {
                    if (!loginReplies.offer(frame)) {
                        throw new IOException(
                                "Login response queue overflow");
                    }
                } else {
                    commandHandler.accept(frame);
                }
            }
        } catch (IOException | RuntimeException exception) {
            // The runtime handles connection loss below.
        } finally {
            if (running.getAndSet(false)) {
                disconnectHandler.run();
            }
        }
    }

    public ProtocolFrame awaitLoginReply() throws IOException {
        long deadline = System.nanoTime()
                + TimeUnit.SECONDS.toNanos(10);

        try {
            while (running.get()
                    && System.nanoTime() < deadline) {

                ProtocolFrame frame =
                        loginReplies.poll(
                                100, TimeUnit.MILLISECONDS);

                if (frame != null) {
                    return frame;
                }
            }

            throw new IOException(
                    "Login response timeout or disconnected");

        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();

            throw new IOException(
                    "Login interrupted", exception);
        }
    }

    @Override
    public synchronized void close() {
        running.set(false);
        loginReplies.clear();

        try {
            client.close();
        } catch (IOException ignored) {
        }

        if (reader != null
                && reader != Thread.currentThread()) {
            reader.interrupt();
        }
    }
}