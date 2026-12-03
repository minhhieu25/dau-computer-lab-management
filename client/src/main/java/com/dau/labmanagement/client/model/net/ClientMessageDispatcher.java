package com.dau.labmanagement.client.model.net;

import com.dau.labmanagement.client.model.classroom.ClientLockState;
import com.dau.labmanagement.shared.protocol.MessageType;
import com.dau.labmanagement.shared.protocol.ProtocolFrame;
import com.dau.labmanagement.shared.protocol.ProtocolVersion;
import com.dau.labmanagement.shared.protocol.classroom.LockCommand;
import com.dau.labmanagement.shared.protocol.classroom.LockCommandResult;
import com.dau.labmanagement.shared.protocol.codec.TcpFrameCodec;
import com.dau.labmanagement.shared.protocol.message.LoginAckMessage;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class ClientMessageDispatcher implements AutoCloseable {

    private static final ObjectMapper MAPPER =
            new ObjectMapper();

    private final TcpClient client;
    private final ClientLockState lockState;
    private final Runnable connectionLostHandler;

    private final AtomicBoolean running =
            new AtomicBoolean();

    private final BlockingQueue<LoginAckMessage> loginReplies =
            new ArrayBlockingQueue<>(8);

    private volatile Thread readerThread;

    public ClientMessageDispatcher(
            TcpClient client,
            ClientLockState lockState,
            Runnable connectionLostHandler) {

        this.client = Objects.requireNonNull(client);
        this.lockState = Objects.requireNonNull(lockState);
        this.connectionLostHandler =
                Objects.requireNonNull(connectionLostHandler);
    }

    public void start() {
        if (!running.compareAndSet(false, true)) {
            throw new IllegalStateException(
                    "Dispatcher already running");
        }

        readerThread = Thread.ofVirtual()
                .name("client-tcp-dispatcher")
                .start(this::readLoop);
    }

    private void readLoop() {
        try {
            while (running.get()) {
                ProtocolFrame frame = client.receive();

                if (frame == null) {
                    throw new IOException("TCP connection closed");
                }

                if (frame.version() != ProtocolVersion.CURRENT) {
                    throw new IOException(
                            "Unsupported protocol version");
                }

                switch (frame.type()) {
                    case LOGIN_ACK -> {
                        LoginAckMessage acknowledgment =
                                TcpFrameCodec.payloadAs(
                                        frame, LoginAckMessage.class);

                        if (!loginReplies.offer(acknowledgment)) {
                            throw new IOException(
                                    "Login response queue is full");
                        }
                    }

                    case LOCK, UNLOCK -> handleLock(frame);

                    default -> {
                        // Reserved for other feature tasks.
                    }
                }
            }

        } catch (IOException | RuntimeException exception) {
            // Network runtime handles reconnection.
        } finally {
            if (running.getAndSet(false)) {
                connectionLostHandler.run();
            }
        }
    }

    private void handleLock(ProtocolFrame frame)
            throws IOException {

        LockCommand command = TcpFrameCodec.payloadAs(
                frame, LockCommand.class);

        if ((frame.type() == MessageType.LOCK)
                != command.locked()) {

            throw new IOException(
                    "Inconsistent classroom command");
        }

        LockCommandResult result;

        synchronized (lockState) {
            if (!running.get()) {
                return;
            }

            result = lockState.apply(command);
        }

        client.send(new ProtocolFrame(
                MessageType.RESULT,
                ProtocolVersion.CURRENT,
                MAPPER.valueToTree(result)));
    }

    public LoginAckMessage awaitLoginAck()
            throws IOException {

        long deadline = System.nanoTime()
                + TimeUnit.SECONDS.toNanos(10);

        try {
            while (running.get()
                    && System.nanoTime() < deadline) {

                LoginAckMessage reply =
                        loginReplies.poll(
                                200, TimeUnit.MILLISECONDS);

                if (reply != null) {
                    return reply;
                }
            }

            throw new IOException(
                    "Login response timed out or disconnected");

        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();

            throw new IOException(
                    "Login interrupted", exception);
        }
    }

    @Override
    public void close() {
        running.set(false);
        loginReplies.clear();

        try {
            client.close();
        } catch (IOException ignored) {
        }

        Thread reader = readerThread;

        if (reader != null
                && reader != Thread.currentThread()) {
            reader.interrupt();
        }

        synchronized (lockState) {
            lockState.failSafe();
        }
    }
}