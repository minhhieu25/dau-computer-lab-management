package com.dau.labmanagement.server.network.tcp;

import com.dau.labmanagement.shared.protocol.MessageType;
import com.dau.labmanagement.shared.protocol.ProtocolFrame;
import com.dau.labmanagement.shared.protocol.ProtocolVersion;
import com.dau.labmanagement.shared.protocol.codec.TcpFrameCodec;
import com.dau.labmanagement.shared.protocol.message.FileBeginMessage;
import com.dau.labmanagement.shared.protocol.message.FileEndMessage;
import com.dau.labmanagement.shared.protocol.message.FileTransferResultMessage;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongConsumer;

/** Tracks live Client TCP connections for feature-specific Server sends. */
public final class ClientConnectionRegistry {

    private static final int BUFFER_SIZE = 64 * 1024;
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final ConcurrentMap<String, ClientConnection> connections =
            new ConcurrentHashMap<>();

    public ClientConnection register(String clientId, Socket socket) {
        Objects.requireNonNull(clientId, "clientId");
        Objects.requireNonNull(socket, "socket");
        ClientConnection connection = new ClientConnection(clientId, socket);
        ClientConnection previous = connections.put(clientId, connection);
        if (previous != null) {
            previous.disconnect(new IOException("Client reconnected with a new TCP session"));
        }
        return connection;
    }

    public void authenticate(
            String clientId, Socket socket, long studentSessionId, String studentId) {
        ClientConnection connection = connections.get(clientId);
        if (connection != null && connection.socket() == socket) {
            connection.authenticate(studentSessionId, studentId);
        }
    }

    public void unregister(String clientId, Socket socket) {
        ClientConnection connection = connections.get(clientId);
        if (connection != null && connection.socket() == socket
                && connections.remove(clientId, connection)) {
            connection.disconnect(new IOException("Client TCP session ended"));
        }
    }

    public Optional<Socket> find(String clientId) {
        ClientConnection connection = connections.get(clientId);
        return connection == null
                || connection.socket().isClosed()
                ? Optional.empty()
                : Optional.of(connection.socket());
    }

    public Set<String> connectedClients() {
        return Set.copyOf(connections.keySet());
    }

    public static void send(Socket socket, ProtocolFrame frame)
            throws IOException {
        Objects.requireNonNull(socket, "socket");
        synchronized (socket) {
            TcpFrameCodec.write(socket.getOutputStream(), frame);
        }
    }

    public Optional<ClientConnection> findAuthenticated(String clientId, String studentId) {
        ClientConnection connection = connections.get(clientId);
        if (connection == null || !connection.isAuthenticatedAs(studentId)) {
            return Optional.empty();
        }
        return Optional.of(connection);
    }

    public static final class ClientConnection {

        private final String clientId;
        private final Socket socket;
        private final Object outputLock;
        private final Object transferStateLock = new Object();
        private volatile TransferHandle activeTransfer;
        private volatile long studentSessionId;
        private volatile String studentId;
        private volatile boolean disconnected;

        private ClientConnection(String clientId, Socket socket) {
            this.clientId = clientId;
            this.socket = socket;
            this.outputLock = socket;
        }

        public String clientId() {
            return clientId;
        }

        public Socket socket() {
            return socket;
        }

        public boolean isAuthenticatedAs(String expectedStudentId) {
            return !disconnected
                    && studentSessionId > 0
                    && expectedStudentId != null
                    && expectedStudentId.equals(studentId)
                    && !socket.isClosed()
                    && !socket.isOutputShutdown();
        }

        public void writeFrame(ProtocolFrame frame) throws IOException {
            synchronized (outputLock) {
                if (disconnected || socket.isClosed() || socket.isOutputShutdown()) {
                    throw new IOException("Client TCP connection is not active");
                }
                TcpFrameCodec.write(socket.getOutputStream(), frame);
            }
        }

        public TransferHandle beginTransfer(String transferId, String expectedStudentId)
                throws IOException {
            if (!isAuthenticatedAs(expectedStudentId)) {
                throw new IOException("Client is no longer authenticated as the selected student");
            }
            TransferHandle handle = new TransferHandle(transferId, expectedStudentId);
            synchronized (transferStateLock) {
                if (activeTransfer != null) {
                    throw new IOException("A file transfer is already active for this Client");
                }
                if (!isAuthenticatedAs(expectedStudentId)) {
                    throw new IOException("Client connection changed before the transfer began");
                }
                activeTransfer = handle;
            }
            return handle;
        }

        public void sendFile(
                TransferHandle handle,
                Path source,
                FileBeginMessage begin,
                LongConsumer bytesSent) throws IOException {
            Objects.requireNonNull(handle, "handle");
            Objects.requireNonNull(source, "source");
            Objects.requireNonNull(begin, "begin");
            Objects.requireNonNull(bytesSent, "bytesSent");
            if (!handle.transferId.equals(begin.transferId())) {
                throw new IOException("FILE_BEGIN transfer ID does not match the active transfer");
            }
            synchronized (outputLock) {
                if (activeTransfer != handle
                        || !isAuthenticatedAs(handle.expectedStudentId)) {
                    throw new IOException("Client connection or student session changed");
                }
                OutputStream output = socket.getOutputStream();
                try {
                    TcpFrameCodec.write(output, frame(
                            MessageType.FILE_BEGIN, begin));
                    MessageDigest digest = sha256();
                    byte[] buffer = new byte[BUFFER_SIZE];
                    long remaining = begin.fileSizeBytes();
                    try (InputStream input = Files.newInputStream(source)) {
                        while (remaining > 0) {
                            int count = input.read(buffer, 0,
                                    (int) Math.min(buffer.length, remaining));
                            if (count < 0) {
                                throw new EOFException(
                                        "Source file ended before its declared size");
                            }
                            output.write(buffer, 0, count);
                            digest.update(buffer, 0, count);
                            bytesSent.accept(count);
                            remaining -= count;
                        }
                        if (input.read() != -1) {
                            throw new IOException("Source file changed during transmission");
                        }
                    }
                    TcpFrameCodec.write(output, frame(
                            MessageType.FILE_END,
                            new FileEndMessage(
                                    begin.transferId(),
                                    HexFormat.of().formatHex(digest.digest()))));
                } catch (IOException | RuntimeException exception) {
                    disconnect(exception);
                    if (exception instanceof IOException ioException) {
                        throw ioException;
                    }
                    throw new IOException("Could not send file to Client", exception);
                }
            }
        }

        public FileTransferResultMessage awaitResult(
                TransferHandle handle, Duration timeout) throws IOException {
            Objects.requireNonNull(handle, "handle");
            Objects.requireNonNull(timeout, "timeout");
            if (timeout.isZero() || timeout.isNegative()) {
                throw new IllegalArgumentException("Result timeout must be positive");
            }
            try {
                return handle.result().get(timeout.toNanos(), TimeUnit.NANOSECONDS);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted while waiting for Client file confirmation", exception);
            } catch (TimeoutException exception) {
                synchronized (transferStateLock) {
                    if (handle.result().isDone()) {
                        if (activeTransfer == handle) {
                            activeTransfer = null;
                        }
                        try {
                            return handle.result().getNow(null);
                        } catch (CompletionException completedException) {
                            Throwable cause = completedException.getCause();
                            if (cause instanceof IOException ioException) {
                                throw ioException;
                            }
                            throw new IOException(
                                    "Could not receive Client file confirmation", cause);
                        }
                    }
                    if (activeTransfer == handle) {
                        activeTransfer = null;
                    }
                    handle.result().completeExceptionally(exception);
                }
                throw new IOException(
                        "Client did not confirm the file before the result timeout", exception);
            } catch (ExecutionException exception) {
                Throwable cause = exception.getCause();
                if (cause instanceof IOException ioException) {
                    throw ioException;
                }
                throw new IOException("Could not receive Client file confirmation", cause);
            } finally {
                synchronized (transferStateLock) {
                    if (activeTransfer == handle) {
                        activeTransfer = null;
                    }
                }
            }
        }

        public void cancelTransfer(TransferHandle handle, Throwable cause) {
            synchronized (transferStateLock) {
                if (activeTransfer == handle) {
                    activeTransfer = null;
                    handle.result().completeExceptionally(cause);
                }
            }
        }

        public boolean acceptResult(FileTransferResultMessage result) {
            synchronized (transferStateLock) {
                TransferHandle handle = activeTransfer;
                if (disconnected || handle == null || result == null
                        || !handle.transferId.equals(result.transferId())) {
                    return false;
                }
                return handle.result().complete(result);
            }
        }

        private void authenticate(long sessionId, String authenticatedStudentId) {
            studentSessionId = sessionId;
            studentId = authenticatedStudentId;
        }

        private void disconnect(Throwable cause) {
            synchronized (transferStateLock) {
                disconnected = true;
                TransferHandle handle = activeTransfer;
                activeTransfer = null;
                if (handle != null) {
                    handle.result().completeExceptionally(cause);
                }
            }
            try {
                socket.close();
            } catch (IOException exception) {
                cause.addSuppressed(exception);
            }
        }

        private static ProtocolFrame frame(MessageType type, Object payload) {
            return new ProtocolFrame(
                    type, ProtocolVersion.CURRENT, OBJECT_MAPPER.valueToTree(payload));
        }

        private static MessageDigest sha256() {
            try {
                return MessageDigest.getInstance("SHA-256");
            } catch (NoSuchAlgorithmException exception) {
                throw new IllegalStateException("SHA-256 is not available", exception);
            }
        }
    }

    public static final class TransferHandle {

        private final String transferId;
        private final String expectedStudentId;
        private final CompletableFuture<FileTransferResultMessage> result =
                new CompletableFuture<>();

        private TransferHandle(String transferId, String expectedStudentId) {
            this.transferId = transferId;
            this.expectedStudentId = expectedStudentId;
        }

        private CompletableFuture<FileTransferResultMessage> result() {
            return result;
        }
    }
}
