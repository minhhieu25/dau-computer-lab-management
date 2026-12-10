package com.dau.labmanagement.client.model.net;

import com.dau.labmanagement.client.agent.FileReceiver;
import com.dau.labmanagement.client.config.StudentDocumentPaths;
import com.dau.labmanagement.client.model.liveview.ClientLiveViewController;
import com.dau.labmanagement.client.model.classroom.ClientLockState;
import com.dau.labmanagement.client.model.service.SubmissionFolderLock;
import com.dau.labmanagement.client.model.projection.ClientProjectionController;
import com.dau.labmanagement.shared.protocol.MessageType;
import com.dau.labmanagement.shared.protocol.projection.ProjectionLossReport;

import com.dau.labmanagement.shared.protocol.PortConstants;
import com.dau.labmanagement.shared.protocol.ProtocolFrame;
import com.dau.labmanagement.shared.protocol.ProtocolVersion;
import com.dau.labmanagement.shared.protocol.codec.TcpFrameCodec;
import com.dau.labmanagement.shared.protocol.message.FileBeginMessage;
import com.dau.labmanagement.shared.protocol.message.FileTransferResultMessage;
import com.dau.labmanagement.shared.protocol.message.CollectionStartMessage;
import com.dau.labmanagement.shared.protocol.message.CollectionProgressMessage;
import com.dau.labmanagement.shared.protocol.message.HelloAckMessage;
import com.dau.labmanagement.shared.protocol.message.HelloMessage;
import com.dau.labmanagement.shared.protocol.message.LoginAckMessage;
import com.dau.labmanagement.shared.protocol.message.LoginMessage;
import com.dau.labmanagement.shared.protocol.message.LoginStatus;
import com.dau.labmanagement.shared.security.PasswordProof;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;
import java.util.function.Supplier;

public final class ClientNetworkRuntime implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(ClientNetworkRuntime.class);
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final long COLLECTION_PROGRESS_BYTE_INTERVAL = 1024 * 1024;
    private static final long COLLECTION_PROGRESS_TIME_INTERVAL_NANOS =
            Duration.ofMillis(500).toNanos();

    private final String clientId = loadMachineId();

    private static synchronized String loadMachineId() {
        java.util.prefs.Preferences preferences =
                java.util.prefs.Preferences.userRoot()
                        .node("com/dau/labmanagement/client");

        String machineId = preferences.get("machineId", "");

        try {
            return UUID.fromString(machineId).toString();
        } catch (IllegalArgumentException ignored) {
            machineId = UUID.randomUUID().toString();
            preferences.put("machineId", machineId);

            try {
                preferences.flush();
            } catch (java.util.prefs.BackingStoreException exception) {
                throw new IllegalStateException(
                        "Cannot persist machine identity", exception);
            }

            return machineId;
        }
    }
    private final String hostname;
    private final int beaconPort;
    private final Consumer<String> statusConsumer;
    private volatile Runnable authenticationRequiredConsumer = () -> { };
    private final Function<String, Path> submissionDirectoryResolver;
    private final AtomicBoolean connecting = new AtomicBoolean();
    private final AtomicBoolean running = new AtomicBoolean();
    private final AtomicLong activeCollectionSessionId = new AtomicLong();
    private final FileReceiver fileReceiver = new FileReceiver();
    private final Object lifecycleLock = new Object();
    private volatile BeaconListener beaconListener;
    private volatile TcpClient tcpClient;
    private volatile HeartbeatMonitor heartbeatMonitor;
    private volatile String authenticatedStudentId;
    private volatile ClientMessageDispatcher dispatcher;
    private volatile Thread collectionWorker;

    private final ClientLiveViewController liveViewController =
            new ClientLiveViewController();

    public void setMonitoringWarning(
            Supplier<CompletableFuture<Void>> show,
            Runnable hide) {

        liveViewController.setWarningActions(show, hide);
    }

    public void setAuthenticationRequiredConsumer(Runnable consumer) {
        if (running.get()) {
            throw new IllegalStateException(
                    "Configure authentication callback before starting");
        }
        authenticationRequiredConsumer = Objects.requireNonNull(consumer);
    }

    public void setRecordingStatusConsumer(Consumer<Boolean> consumer) {
        liveViewController.setRecordingStatusConsumer(
                Objects.requireNonNull(consumer));
    }

    private void handleServerCommand(
            TcpClient source, ProtocolFrame frame) {
        if (!running.get() || tcpClient != source) {
            return;
        }

        if (frame.type() == MessageType.FILE_BEGIN) {
            try {
                FileBeginMessage begin =
                        TcpFrameCodec.payloadAs(frame, FileBeginMessage.class);
                FileTransferResultMessage result = fileReceiver.receive(
                        source, begin, authenticatedStudentId);
                source.send(new ProtocolFrame(
                        MessageType.RESULT,
                        ProtocolVersion.CURRENT,
                        OBJECT_MAPPER.valueToTree(result)));
            } catch (IOException exception) {
                LOG.warn("File transfer from Server could not be completed: {}",
                        exception.getMessage());
                onConnectionLost(source);
            }
            return;
        }

        if (frame.type() == MessageType.COLLECT_START) {
            try {
                CollectionStartMessage command =
                        TcpFrameCodec.payloadAs(frame, CollectionStartMessage.class);
                startCollection(source, command);
            } catch (IOException | RuntimeException exception) {
                LOG.warn("Invalid collection command from Server: {}", exception.getMessage());
            }
            return;
        }

        synchronized (lifecycleLock) {
            if (running.get() && tcpClient == source) {
                liveViewController.handle(
                        frame, source.socket().getInetAddress());
            }
        }
    }

    private volatile Consumer<Boolean> projectionFocusConsumer =
            active -> { };

    private volatile Consumer<byte[]> projectionFrameConsumer =
            frame -> { };

    public void setProjectionCallbacks(
            Consumer<Boolean> focusConsumer,
            Consumer<byte[]> frameConsumer
    ) {
        if (running.get()) {
            throw new IllegalStateException(
                    "Configure projection callbacks before starting");
        }

        projectionFocusConsumer =
                Objects.requireNonNull(focusConsumer);

        projectionFrameConsumer =
                Objects.requireNonNull(frameConsumer);
    }

    private volatile BiConsumer<Boolean, String> lockOverlay =
            (locked, message) -> {
                if (locked) {
                    throw new IllegalStateException(
                            "Lock overlay is not configured");
                }
            };

    public void setLockOverlay(
            BiConsumer<Boolean, String> lockOverlay) {

        if (running.get()) {
            throw new IllegalStateException(
                    "Configure overlay before starting runtime");
        }

        this.lockOverlay = Objects.requireNonNull(lockOverlay);
    }

    public ClientNetworkRuntime(Consumer<String> statusConsumer) {
        this(statusConsumer, resolveHostname());
    }

    public ClientNetworkRuntime(Consumer<String> statusConsumer, String hostname) {
        this(statusConsumer, hostname, PortConstants.UDP_BEACON);
    }

    ClientNetworkRuntime(Consumer<String> statusConsumer, String hostname, int beaconPort) {
        this(statusConsumer, hostname, beaconPort, StudentDocumentPaths::nopBaiDirectory);
    }

    ClientNetworkRuntime(
            Consumer<String> statusConsumer,
            String hostname,
            int beaconPort,
            Function<String, Path> submissionDirectoryResolver) {
        this.statusConsumer = Objects.requireNonNull(statusConsumer, "statusConsumer");
        this.hostname = Objects.requireNonNull(hostname, "hostname");
        this.submissionDirectoryResolver = Objects.requireNonNull(
                submissionDirectoryResolver, "submissionDirectoryResolver");
        if (beaconPort < 1 || beaconPort > 0xFFFF) {
            throw new IllegalArgumentException("Beacon port must be between 1 and 65535");
        }
        this.beaconPort = beaconPort;
    }

    public void start() throws IOException {
        if (!running.compareAndSet(false, true)) {
            throw new IllegalStateException("Client network runtime is already running");
        }
        try {
            beaconListener = new BeaconListener(beaconPort, this::onBeacon);
            beaconListener.start();
            statusConsumer.accept("Searching for the lab server...");
        } catch (IOException | RuntimeException exception) {
            running.set(false);
            if (beaconListener != null) {
                beaconListener.close();
            }
            throw exception;
        }
    }

    private void onBeacon(InetAddress address,
                          com.dau.labmanagement.shared.protocol.message.BeaconMessage beacon) {
        if (!running.get() || tcpClient != null || !connecting.compareAndSet(false, true)) {
            return;
        }
        Thread.ofVirtual().name("server-beacon-connect").start(() -> connectToServer(address, beacon));
    }

    private void connectToServer(
            InetAddress address,
            com.dau.labmanagement.shared.protocol.message.BeaconMessage beacon) {
        TcpClient candidate = null;
        HeartbeatMonitor candidateHeartbeat = null;
        try {
            if (beacon.protocolVersion() != ProtocolVersion.CURRENT) {
                LOG.warn("Server {} uses unsupported protocol version {}",
                        beacon.serverId(), beacon.protocolVersion());
                return;
            }

            candidate = TcpClient.connect(address, beacon.tcpPort(), Duration.ofSeconds(3));
            Socket socket = candidate.socket();
            socket.setSoTimeout(5_000);
            candidate.send(new ProtocolFrame(
                    MessageType.HELLO,
                    ProtocolVersion.CURRENT,
                    OBJECT_MAPPER.valueToTree(new HelloMessage(clientId, hostname))));
            ProtocolFrame acknowledgmentFrame = candidate.receive();
            if (acknowledgmentFrame == null
                    || acknowledgmentFrame.type() != MessageType.HELLO_ACK
                    || acknowledgmentFrame.version() != ProtocolVersion.CURRENT) {
                throw new IOException("Server did not return a valid HELLO_ACK");
            }

            HelloAckMessage acknowledgment =
                    TcpFrameCodec.payloadAs(acknowledgmentFrame, HelloAckMessage.class);
            if (acknowledgment.protocolVersion() != ProtocolVersion.CURRENT) {
                throw new IOException("Server acknowledged an unsupported protocol version");
            }

            socket.setSoTimeout(0);
            TcpClient establishedClient = candidate;

            candidateHeartbeat = new HeartbeatMonitor(
                    address,
                    clientId,
                    () -> onConnectionLost(establishedClient));
            synchronized (lifecycleLock) {
                if (!running.get()) {
                    return;
                }
                ClientProjectionController projection =
                        new ClientProjectionController(
                                address,
                                socket.getLocalAddress(),
                                active -> {
                                    if (tcpClient == establishedClient) {
                                        projectionFocusConsumer.accept(active);
                                    }
                                },
                                frame -> {
                                    if (tcpClient == establishedClient) {
                                        projectionFrameConsumer.accept(frame);
                                    }
                                },
                                report -> sendProjectionReport(
                                        establishedClient, report),
                                statusConsumer);
                ClientLockState connectionLockState =
                        new ClientLockState(lockOverlay);

                ClientMessageDispatcher newDispatcher =
                        new ClientMessageDispatcher(
                                establishedClient,
                                connectionLockState,
                                projection,
                                frame -> handleServerCommand(
                                        establishedClient, frame),
                                this::handleLoginAcknowledgment,
                                () -> onConnectionLost(
                                        establishedClient));

                tcpClient = establishedClient;
                authenticatedStudentId = null;
                authenticationRequiredConsumer.run();
                heartbeatMonitor = candidateHeartbeat;
                dispatcher = newDispatcher;

                candidate = null;
                candidateHeartbeat = null;

                newDispatcher.start();
                heartbeatMonitor.start();
            }
            if (running.get()) {
                statusConsumer.accept("Connected to server " + acknowledgment.serverId());
            }
            LOG.info("Connected to server {} at {}", acknowledgment.serverId(), address.getHostAddress());
        } catch (IOException exception) {
            if (running.get()) {
                LOG.warn("Could not establish a session with server {}: {}",
                        address.getHostAddress(), exception.getMessage());
                statusConsumer.accept("Could not connect to server; waiting for the next beacon.");
            }
        } finally {
            closeQuietly(candidateHeartbeat);
            closeQuietly(candidate);
            connecting.set(false);
        }
    }

    private void sendProjectionReport(
            TcpClient expectedClient,
            ProjectionLossReport report
    ) {
        if (tcpClient != expectedClient) {
            return;
        }

        try {
            expectedClient.send(new ProtocolFrame(
                    MessageType.LOSS_REPORT,
                    ProtocolVersion.CURRENT,
                    OBJECT_MAPPER.valueToTree(report)));

        } catch (IOException exception) {
            onConnectionLost(expectedClient);
        }
    }

    private void handleLoginAcknowledgment(LoginAckMessage acknowledgment) {
        authenticatedStudentId =
                acknowledgment.status() == LoginStatus.AUTHENTICATED
                        ? acknowledgment.studentId()
                        : null;
    }

    private void onConnectionLost(TcpClient expectedClient) {
        synchronized (lifecycleLock) {
            if (expectedClient == null || tcpClient != expectedClient) {
                return;
            }

            HeartbeatMonitor monitor = heartbeatMonitor;
            ClientMessageDispatcher oldDispatcher = dispatcher;

            heartbeatMonitor = null;
            dispatcher = null;
            tcpClient = null;
            authenticatedStudentId = null;
            authenticationRequiredConsumer.run();

            closeQuietly(monitor);

            if (oldDispatcher != null) {
                oldDispatcher.close();
            }

            closeQuietly(expectedClient);
            liveViewController.stop();
            projectionFocusConsumer.accept(false);
        }

        if (running.get()) {
            statusConsumer.accept(
                    "Server connection lost; waiting to reconnect...");
        }
    }

    /**
     * Authenticates a student over the established TCP session without sending
     * the password itself.
     *
     * @param studentId the student account ID
     * @param password the password characters; cleared before this method returns
     * @return the server's authentication result
     * @throws IOException if the TCP session or login exchange fails
     */
    public LoginAckMessage loginStudent(String studentId, char[] password) throws IOException {
        Objects.requireNonNull(password, "password");

        TcpClient loginConnection;
        ClientMessageDispatcher loginDispatcher;

        synchronized (lifecycleLock) {
            loginConnection = tcpClient;
            loginDispatcher = dispatcher;
        }
        try {
            if (studentId == null || studentId.isBlank() || studentId.length() > 50
                    || password.length == 0) {
                throw new IllegalArgumentException("Student ID and password are required");
            }
            String normalizedStudentId = studentId.trim();
            TcpClient client = loginConnection;
            if (!running.get()
                    || client == null
                    || loginDispatcher == null) {
                throw new IOException("Client is not connected to the server");
            }

            synchronized (client) {
                synchronized (lifecycleLock) {
                    if (client != tcpClient
                            || dispatcher != loginDispatcher) {
                        throw new IOException(
                                "Server connection changed; please retry login");
                    }
                }
                client.send(new ProtocolFrame(
                        MessageType.LOGIN,
                        ProtocolVersion.CURRENT,
                        OBJECT_MAPPER.valueToTree(
                                new LoginMessage(normalizedStudentId, null, null))));
                LoginAckMessage challenge = loginDispatcher.awaitLoginAck();
                if (challenge.status() == LoginStatus.REJECTED) {
                    return challenge;
                }
                if (challenge.status() != LoginStatus.CHALLENGE
                        || challenge.nonce() == null || challenge.salt() == null
                        || challenge.iterations() < 1) {
                    throw new IOException("Server returned an invalid login challenge");
                }

                byte[] key = null;
                try {
                    key = PasswordProof.deriveKey(
                            password, challenge.salt(), challenge.iterations());
                    String proof = PasswordProof.createProof(key, challenge.nonce());
                    client.send(new ProtocolFrame(
                            MessageType.LOGIN,
                            ProtocolVersion.CURRENT,
                            OBJECT_MAPPER.valueToTree(new LoginMessage(
                                    normalizedStudentId, challenge.nonce(), proof))));
                } catch (GeneralSecurityException | IllegalArgumentException exception) {
                    throw new IOException("Could not create the student login proof", exception);
                } finally {
                    if (key != null) {
                        Arrays.fill(key, (byte) 0);
                    }
                }

                LoginAckMessage result = loginDispatcher.awaitLoginAck();
                if (result.status() != LoginStatus.AUTHENTICATED
                        && result.status() != LoginStatus.REJECTED) {
                    throw new IOException("Server returned an invalid login result");
                }
                if (result.status() == LoginStatus.AUTHENTICATED) authenticatedStudentId = normalizedStudentId;
                return result;
            }
        } catch (IOException exception) {
            onConnectionLost(loginConnection);
            throw exception;
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    private void startCollection(TcpClient source, CollectionStartMessage command) {
        long sessionId = command.submissionSessionId();
        long currentSessionId = activeCollectionSessionId.get();
        if (currentSessionId == sessionId) {
            return;
        }
        if (!activeCollectionSessionId.compareAndSet(0, sessionId)) {
            reportCollectionFailure(source, sessionId, "Client đang xử lý một đợt thu bài khác.");
            return;
        }

        String studentId = authenticatedStudentId;
        ClientMessageDispatcher currentDispatcher = dispatcher;
        if (studentId == null || currentDispatcher == null || source != tcpClient) {
            activeCollectionSessionId.compareAndSet(sessionId, 0);
            reportCollectionFailure(source, sessionId, "Sinh viên chưa đăng nhập trên Client.");
            return;
        }

        Thread worker = Thread.ofVirtual().name("submission-pull-" + sessionId).unstarted(() -> {
            try {
                int count = sendNopBai(source, currentDispatcher, studentId, sessionId);
                statusConsumer.accept("Thu bài hoàn tất: đã gửi " + count + " tệp.");
            } catch (IOException exception) {
                LOG.warn("Collection {} failed", sessionId, exception);
                statusConsumer.accept("Thu bài thất bại: " + exception.getMessage());
                reportCollectionFailure(source, sessionId, exception.getMessage());
            } finally {
                collectionWorker = null;
                activeCollectionSessionId.compareAndSet(sessionId, 0);
            }
        });
        collectionWorker = worker;
        worker.start();
    }

    private int sendNopBai(
            TcpClient client,
            ClientMessageDispatcher currentDispatcher,
            String studentId,
            long sessionId) throws IOException {
        if (client != tcpClient || currentDispatcher != dispatcher) {
            throw new IOException("Kết nối Server đã thay đổi.");
        }
        Path root = submissionDirectoryResolver.apply(studentId).toAbsolutePath().normalize();
        Files.createDirectories(root);

        try (SubmissionFolderLock ignored = SubmissionFolderLock.acquire(root)) {
            return sendNopBaiLocked(
                    client, currentDispatcher, root, sessionId);
        }
    }

    private int sendNopBaiLocked(
            TcpClient client,
            ClientMessageDispatcher currentDispatcher,
            Path root,
            long sessionId) throws IOException {
        List<Path> files;
        try (Stream<Path> paths = Files.walk(root)) {
            files = paths.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                    .sorted()
                    .toList();
        }
        if (files.isEmpty()) {
            throw new IOException("Thư mục NopBai không có tệp.");
        }

        statusConsumer.accept("Đang chuẩn bị bài nộp...");
        Path stagingRoot = Files.createTempDirectory("dau-submission-");
        try {
            List<SubmissionFileSnapshot> snapshots = new ArrayList<>(files.size());
            for (Path file : files) {
                BasicFileAttributes before = Files.readAttributes(
                        file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                Path relative = root.relativize(file);
                Path staged = stagingRoot.resolve(relative).normalize();
                if (!staged.startsWith(stagingRoot)) {
                    throw new IOException("Invalid submission file path: " + file);
                }
                Files.createDirectories(staged.getParent());
                Files.copy(file, staged, StandardCopyOption.REPLACE_EXISTING);
                BasicFileAttributes after = Files.readAttributes(
                        file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                if (before.size() != after.size()
                        || !before.lastModifiedTime().equals(after.lastModifiedTime())) {
                    throw new IOException("Submission file changed while preparing: " + file);
                }
                snapshots.add(new SubmissionFileSnapshot(
                        file, staged, after.size(), after.lastModifiedTime()));
            }

            long totalBytes = snapshots.stream()
                    .mapToLong(SubmissionFileSnapshot::size)
                    .sum();
            sendCollectionProgress(
                    client, sessionId, 0, totalBytes, 0, snapshots.size());

            for (SubmissionFileSnapshot snapshot : snapshots) {
                BasicFileAttributes current = Files.readAttributes(
                        snapshot.source(), BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                if (snapshot.size() != current.size()
                        || !snapshot.lastModifiedTime().equals(current.lastModifiedTime())) {
                    throw new IOException(
                            "Submission file changed while preparing: " + snapshot.source());
                }
            }

            statusConsumer.accept("Đang gửi bản sao bài nộp...");
            long transferredBytes = 0;
            long lastProgressReportedBytes = 0;
            long lastProgressReportNanos = System.nanoTime();
            for (int fileIndex = 0; fileIndex < snapshots.size(); fileIndex++) {
                if (client != tcpClient || currentDispatcher != dispatcher) {
                    throw new IOException("Kết nối Server đã thay đổi.");
                }
                SubmissionFileSnapshot snapshot = snapshots.get(fileIndex);
                String relative = root.relativize(snapshot.source())
                        .toString().replace('\\', '/');
                client.send(new ProtocolFrame(MessageType.FILE_BEGIN, ProtocolVersion.CURRENT,
                        OBJECT_MAPPER.valueToTree(java.util.Map.of(
                                "collectionSessionId", sessionId,
                                "relativePath", relative,
                                "lastFile", fileIndex == snapshots.size() - 1))));
                try (var input = Files.newInputStream(snapshot.staged())) {
                    byte[] chunk = new byte[192 * 1024];
                    int count;
                    while ((count = input.read(chunk)) >= 0) {
                        if (count == 0) continue;
                        String encoded = java.util.Base64.getEncoder().encodeToString(
                                Arrays.copyOf(chunk, count));
                        client.send(new ProtocolFrame(MessageType.FILE_CHUNK, ProtocolVersion.CURRENT,
                                OBJECT_MAPPER.valueToTree(java.util.Map.of("data", encoded))));
                        transferredBytes += count;
                        long now = System.nanoTime();
                        if (transferredBytes - lastProgressReportedBytes
                                        >= COLLECTION_PROGRESS_BYTE_INTERVAL
                                || now - lastProgressReportNanos
                                        >= COLLECTION_PROGRESS_TIME_INTERVAL_NANOS
                                || transferredBytes == totalBytes) {
                            sendCollectionProgress(
                                    client, sessionId, transferredBytes, totalBytes,
                                    fileIndex, snapshots.size());
                            lastProgressReportedBytes = transferredBytes;
                            lastProgressReportNanos = now;
                        }
                    }
                }
                client.send(new ProtocolFrame(MessageType.FILE_END, ProtocolVersion.CURRENT,
                        OBJECT_MAPPER.createObjectNode()));
                currentDispatcher.awaitSubmissionResult();
                sendCollectionProgress(
                        client, sessionId, transferredBytes, totalBytes,
                        fileIndex + 1, snapshots.size());
                lastProgressReportedBytes = transferredBytes;
                lastProgressReportNanos = System.nanoTime();
                statusConsumer.accept(
                        "Đã gửi " + (fileIndex + 1) + "/" + snapshots.size() + " tệp.");
            }
            return snapshots.size();
        } finally {
            try (Stream<Path> paths = Files.walk(stagingRoot)) {
                for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(path);
                }
            } catch (IOException exception) {
                LOG.warn("Could not clean submission staging directory {}", stagingRoot, exception);
            }
        }
    }

    private static void sendCollectionProgress(
            TcpClient client,
            long sessionId,
            long transferredBytes,
            long totalBytes,
            int filesCompleted,
            int totalFiles) throws IOException {
        client.send(new ProtocolFrame(
                MessageType.COLLECTION_PROGRESS,
                ProtocolVersion.CURRENT,
                OBJECT_MAPPER.valueToTree(new CollectionProgressMessage(
                        sessionId,
                        transferredBytes,
                        totalBytes,
                        filesCompleted,
                        totalFiles))));
    }

    private record SubmissionFileSnapshot(
            Path source,
            Path staged,
            long size,
            FileTime lastModifiedTime) {
    }

    private void reportCollectionFailure(TcpClient client, long sessionId, String message) {
        try {
            client.send(new ProtocolFrame(
                    MessageType.RESULT,
                    ProtocolVersion.CURRENT,
                    OBJECT_MAPPER.valueToTree(java.util.Map.of(
                            "submissionSessionId", sessionId,
                            "success", false,
                            "message", message == null || message.isBlank()
                                    ? "Client không thể gửi bài."
                                    : message))));
        } catch (IOException exception) {
            LOG.warn("Could not report collection failure for session {}", sessionId, exception);
            onConnectionLost(client);
        }
    }
    private static String resolveHostname() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (IOException exception) {
            throw new IllegalStateException("Could not determine this client hostname", exception);
        }
    }

    private static void closeQuietly(HeartbeatMonitor monitor) {
        if (monitor == null) {
            return;
        }
        monitor.close();
    }

    private static void closeQuietly(TcpClient client) {
        if (client == null) {
            return;
        }
        try {
            client.close();
        } catch (IOException exception) {
            LOG.warn("Could not close network resource", exception);
        }
    }

    @Override
    public void close() throws IOException {
        BeaconListener listener;
        HeartbeatMonitor monitor;
        TcpClient client;
        ClientMessageDispatcher oldDispatcher;

        synchronized (lifecycleLock) {
            running.set(false);

            liveViewController.stop();

            listener = beaconListener;
            beaconListener = null;

            monitor = heartbeatMonitor;
            heartbeatMonitor = null;

            oldDispatcher = dispatcher;
            dispatcher = null;

            client = tcpClient;
            tcpClient = null;
            authenticatedStudentId = null;
        }
        authenticationRequiredConsumer.run();
        projectionFocusConsumer.accept(false);

        if (listener != null) {
            listener.close();
        }

        if (monitor != null) {
            monitor.close();
        }

        try {
            if (oldDispatcher != null) {
                oldDispatcher.close();
            }
        } finally {
            if (client != null) {
                client.close();
            }
        }

        Thread worker = collectionWorker;
        if (worker != null && worker != Thread.currentThread()) {
            try {
                worker.join(10_000);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted while restoring NopBai permissions.", exception);
            }
            if (worker.isAlive()) {
                throw new IOException(
                        "Collection is still stopping; NopBai permissions may need recovery.");
            }
        }
    }
}
