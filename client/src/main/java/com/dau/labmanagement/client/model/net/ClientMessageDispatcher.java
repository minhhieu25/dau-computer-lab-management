package com.dau.labmanagement.client.model.net;

import com.dau.labmanagement.client.model.classroom.ClientLockState;
import com.dau.labmanagement.client.model.projection.ClientProjectionController;
import com.dau.labmanagement.shared.protocol.MessageType;
import com.dau.labmanagement.shared.protocol.ProtocolFrame;
import com.dau.labmanagement.shared.protocol.ProtocolVersion;
import com.dau.labmanagement.shared.protocol.classroom.LockCommand;
import com.dau.labmanagement.shared.protocol.classroom.LockCommandResult;
import com.dau.labmanagement.shared.protocol.codec.TcpFrameCodec;
import com.dau.labmanagement.shared.protocol.message.LoginAckMessage;
import com.dau.labmanagement.shared.protocol.projection.ProjectionStartMessage;
import com.dau.labmanagement.shared.protocol.projection.ProjectionStopMessage;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** Single TCP reader for login, classroom lock, projection, and other commands. */
public final class ClientMessageDispatcher implements AutoCloseable {

    private static final Logger LOG =
            LoggerFactory.getLogger(ClientMessageDispatcher.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final TcpClient client;
    private final ClientLockState lockState;
    private final ClientProjectionController projection;
    private final Consumer<ProtocolFrame> commandHandler;
    private final Consumer<LoginAckMessage> loginAckHandler;
    private final Runnable disconnectHandler;

    private final ArrayBlockingQueue<LoginAckMessage> loginReplies =
            new ArrayBlockingQueue<>(8);
    private final ArrayBlockingQueue<ProtocolFrame> submissionReplies =
            new ArrayBlockingQueue<>(8);
    private final AtomicBoolean running = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();

    private volatile Thread reader;

    public ClientMessageDispatcher(
            TcpClient client,
            ClientLockState lockState,
            ClientProjectionController projection,
            Consumer<ProtocolFrame> commandHandler,
            Consumer<LoginAckMessage> loginAckHandler,
            Runnable disconnectHandler) {
        this.client = Objects.requireNonNull(client);
        this.lockState = Objects.requireNonNull(lockState);
        this.projection = Objects.requireNonNull(projection);
        this.commandHandler = Objects.requireNonNull(commandHandler);
        this.loginAckHandler = Objects.requireNonNull(loginAckHandler);
        this.disconnectHandler = Objects.requireNonNull(disconnectHandler);
    }

    public synchronized void start() {
        if (closed.get()) {
            throw new IllegalStateException("Dispatcher is closed");
        }
        if (!running.compareAndSet(false, true)) {
            throw new IllegalStateException("Dispatcher is already running");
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
                        loginAckHandler.accept(reply);
                        if (!loginReplies.offer(reply)) {
                            throw new IOException(
                                    "Login reply queue is full");
                        }
                    }
                    case LOCK, UNLOCK -> handleLock(frame);
                    case PROJ_START -> projection.start(
                            TcpFrameCodec.payloadAs(
                                    frame, ProjectionStartMessage.class));
                    case PROJ_STOP -> projection.stop(
                            TcpFrameCodec.payloadAs(
                                    frame, ProjectionStopMessage.class));
                    case RESULT -> {
                        if (frame.payload().has("success")
                                && !frame.payload().has("transferId")
                                && !frame.payload().has("commandId")) {
                            if (!submissionReplies.offer(frame)) {
                                throw new IOException(
                                        "Submission reply queue is full");
                            }
                        } else {
                            commandHandler.accept(frame);
                        }
                    }
                    default -> commandHandler.accept(frame);
                }
            }
        } catch (IOException | RuntimeException exception) {
            if (running.get()) {
                LOG.warn("TCP dispatcher stopped: {}",
                        exception.getMessage());
            }
        } finally {
            boolean notifyDisconnect = running.getAndSet(false);
            try {
                if (notifyDisconnect) {
                    disconnectHandler.run();
                }
            } finally {
                close();
            }
        }
    }

    private void handleLock(ProtocolFrame frame) throws IOException {
        LockCommand command = TcpFrameCodec.payloadAs(
                frame, LockCommand.class);
        if ((frame.type() == MessageType.LOCK) != command.locked()) {
            throw new IOException("Inconsistent classroom command");
        }

        LockCommandResult result;
        synchronized (lockState) {
            if (!running.get()) {
                return;
            }
            result = lockState.apply(command);
        }

        if (!result.success()) {
            LOG.warn("Could not apply classroom lock command {}: {}",
                    command.commandId(), result.detail());
        }

        client.send(new ProtocolFrame(
                MessageType.RESULT,
                ProtocolVersion.CURRENT,
                MAPPER.valueToTree(result)));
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

    public void awaitSubmissionResult() throws IOException {
        long deadline = System.nanoTime()
                + TimeUnit.SECONDS.toNanos(30);

        try {
            while (running.get()
                    && System.nanoTime() < deadline) {
                ProtocolFrame reply = submissionReplies.poll(
                        200, TimeUnit.MILLISECONDS);
                if (reply != null) {
                    if (!reply.payload().path("success").asBoolean(false)) {
                        String message = reply.payload().path("message").asText();
                        throw new IOException(message.isBlank()
                                ? "Server did not confirm file receipt"
                                : message);
                    }
                    return;
                }
            }
            throw new IOException(
                    "Submission response timed out or connection was lost");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IOException(
                    "Submission response interrupted", exception);
        }
    }

    @Override
    public synchronized void close() {
        running.set(false);
        if (!closed.compareAndSet(false, true)) {
            return;
        }

        loginReplies.clear();
        submissionReplies.clear();
        try {
            client.close();
        } catch (IOException exception) {
            LOG.debug("Could not close TCP client", exception);
        }

        projection.close();
        synchronized (lockState) {
            lockState.failSafe();
        }

        Thread readerThread = reader;
        if (readerThread != null
                && readerThread != Thread.currentThread()) {
            readerThread.interrupt();
        }
    }
}
