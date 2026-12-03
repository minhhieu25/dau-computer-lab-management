package com.dau.labmanagement.server.model.service.filedistribution;

import com.dau.labmanagement.server.model.service.dashboard.MachineSessionRegistry;
import com.dau.labmanagement.server.network.tcp.ClientConnectionRegistry;
import com.dau.labmanagement.shared.protocol.MessageType;
import com.dau.labmanagement.shared.protocol.ProtocolFrame;
import com.dau.labmanagement.shared.protocol.ProtocolVersion;
import com.dau.labmanagement.shared.protocol.codec.TcpFrameCodec;
import com.dau.labmanagement.shared.protocol.message.FileBeginMessage;
import com.dau.labmanagement.shared.protocol.message.FileEndMessage;
import com.dau.labmanagement.shared.protocol.message.FileTransferResultMessage;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FileDistributionServiceTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final String STUDENT_A = "2101207";
    private static final String STUDENT_B = "2101208";
    private static final String STUDENT_C = "2101209";
    private static final String STUDENT_D = "2101210";

    @TempDir
    Path temporaryDirectory;

    @Test
    void sendsOnlyToSelectedAuthenticatedMachinesAndReportsRealProgress() throws Exception {
        MachineSessionRegistry machines = new MachineSessionRegistry();
        ClientConnectionRegistry connections = new ClientConnectionRegistry();
        ClientPeer selectedA = addMachine(machines, connections, "client-a", STUDENT_A, true);
        ClientPeer selectedB = addMachine(machines, connections, "client-b", STUDENT_B, true);
        ClientPeer unauthenticated = addMachine(
                machines, connections, "client-c", STUDENT_C, false);
        ClientPeer unselected = addMachine(
                machines, connections, "client-d", STUDENT_D, true);
        Path source = createSource(2L * 1024 * 1024 + 19);
        Path receivedA = temporaryDirectory.resolve("received-a.bin");
        Path receivedB = temporaryDirectory.resolve("received-b.bin");

        try (FileDistributionService service =
                     new FileDistributionService(machines, connections);
             selectedA; selectedB; unauthenticated; unselected) {
            assertEquals(3, service.eligibleRecipients().size());
            CompletableFuture<FileReceipt> receiptA =
                    selectedA.receiveFile(receivedA);
            CompletableFuture<FileReceipt> receiptB =
                    selectedB.receiveFile(receivedB);

            service.startTransfer(source, List.of("client-a", "client-b", "client-c"));

            FileReceipt fileA = receiptA.get(15, TimeUnit.SECONDS);
            FileReceipt fileB = receiptB.get(15, TimeUnit.SECONDS);
            assertTrue(fileA.result().success());
            assertTrue(fileB.result().success());
            assertEquals(Files.size(source), fileA.fileSize());
            assertEquals(Files.size(source), fileB.fileSize());
            assertEquals(sha256(source), fileA.sha256());
            assertEquals(sha256(source), fileB.sha256());
            assertFalse(unauthenticated.hasData(250));
            assertFalse(unselected.hasData(250));

            awaitBatchCompletion(service);
            FileTransferSnapshot snapshotA = snapshot(service, "client-a");
            FileTransferSnapshot snapshotB = snapshot(service, "client-b");
            FileTransferSnapshot snapshotC = snapshot(service, "client-c");
            assertEquals(FileTransferStatus.COMPLETED, snapshotA.status());
            assertEquals(FileTransferStatus.COMPLETED, snapshotB.status());
            assertEquals(FileTransferStatus.FAILED, snapshotC.status());
            assertEquals(Files.size(source), snapshotA.bytesSent());
            assertEquals(Files.size(source), snapshotB.bytesSent());
            assertEquals(100.0, snapshotA.percentComplete());
            assertEquals(100.0, snapshotB.percentComplete());
            assertTrue(snapshotA.speedMbps() > 0);
            assertEquals(0L, snapshotA.etaSeconds());
        }
    }

    @Test
    void disconnectDuringTransferFailsWithoutAwaitingClientConfirmation() throws Exception {
        MachineSessionRegistry machines = new MachineSessionRegistry();
        ClientConnectionRegistry connections = new ClientConnectionRegistry();
        ClientPeer peer = addMachine(machines, connections, "client-drop", STUDENT_A, true);
        Path source = createSource(32L * 1024 * 1024);
        try (FileDistributionService service =
                     new FileDistributionService(machines, connections);
             peer) {
            service.startTransfer(source, List.of("client-drop"));
            awaitSending(service, "client-drop");
            connections.unregister("client-drop", peer.serverSocket());

            awaitStatus(service, "client-drop", FileTransferStatus.FAILED);
            awaitBatchCompletion(service);
            assertTrue(snapshot(service, "client-drop").bytesSent() <= Files.size(source));
        }
    }

    @Test
    void calculatesBytesPercentSpeedAndEtaFromTheTransferClock() {
        AtomicLong clock = new AtomicLong(100);
        FileTransferProgress progress = new FileTransferProgress(
                "client-a", "lab-01", STUDENT_A, "notes.pdf", 1_000, clock::get);
        progress.startSending();
        clock.set(2_000_000_100L);
        progress.recordBytesSent(500);

        FileTransferSnapshot halfway = progress.snapshot();
        assertEquals(500, halfway.bytesSent());
        assertEquals(50.0, halfway.percentComplete());
        assertEquals(0.002, halfway.speedMbps(), 0.000000001);
        assertEquals(2L, halfway.etaSeconds());
        assertThrows(IllegalArgumentException.class, () -> progress.recordBytesSent(501));
        assertEquals(500, progress.snapshot().bytesSent());

        progress.recordBytesSent(500);
        progress.complete();
        FileTransferSnapshot completed = progress.snapshot();
        assertEquals(1_000, completed.bytesSent());
        assertEquals(100.0, completed.percentComplete());
        assertEquals(0L, completed.etaSeconds());
        assertEquals(FileTransferStatus.COMPLETED, completed.status());
    }

    private ClientPeer addMachine(
            MachineSessionRegistry machines,
            ClientConnectionRegistry connections,
            String clientId,
            String studentId,
            boolean authenticated) throws IOException {
        machines.register(clientId, clientId, "127.0.0.1", null);
        if (authenticated) {
            machines.login(clientId, studentId, "Student " + studentId);
        }
        ClientPeer peer = new ClientPeer(clientId);
        peer.register(connections);
        if (authenticated) {
            connections.authenticate(clientId, peer.serverSocket(), 1, studentId);
        }
        return peer;
    }

    private Path createSource(long size) throws IOException {
        Path source = temporaryDirectory.resolve("source-" + size + ".bin");
        byte[] buffer = new byte[64 * 1024];
        for (int index = 0; index < buffer.length; index++) {
            buffer[index] = (byte) (index * 17);
        }
        try (OutputStream output = Files.newOutputStream(source)) {
            long remaining = size;
            while (remaining > 0) {
                int count = (int) Math.min(buffer.length, remaining);
                output.write(buffer, 0, count);
                remaining -= count;
            }
        }
        return source;
    }

    private static FileTransferSnapshot snapshot(
            FileDistributionService service, String clientId) {
        return service.snapshots().stream()
                .filter(item -> item.clientId().equals(clientId))
                .findFirst()
                .orElseThrow();
    }

    private static void awaitBatchCompletion(FileDistributionService service)
            throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (service.isBatchActive() && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertFalse(service.isBatchActive(), "The file transfer batch should finish");
    }

    private static void awaitSending(FileDistributionService service, String clientId)
            throws InterruptedException {
        awaitStatus(service, clientId, FileTransferStatus.SENDING);
    }

    private static void awaitStatus(
            FileDistributionService service, String clientId, FileTransferStatus status)
            throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (System.nanoTime() < deadline) {
            if (service.snapshots().stream().anyMatch(snapshot ->
                    snapshot.clientId().equals(clientId) && snapshot.status() == status)) {
                return;
            }
            Thread.sleep(10);
        }
        assertEquals(status, snapshot(service, clientId).status());
    }

    private static String sha256(Path path) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream input = Files.newInputStream(path)) {
            byte[] buffer = new byte[64 * 1024];
            int count;
            while ((count = input.read(buffer)) >= 0) {
                digest.update(buffer, 0, count);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static ProtocolFrame frame(MessageType type, Object payload) {
        return new ProtocolFrame(
                type, ProtocolVersion.CURRENT, OBJECT_MAPPER.valueToTree(payload));
    }

    private record FileReceipt(
            FileTransferResultMessage result, long fileSize, String sha256) {
    }

    private static final class ClientPeer implements AutoCloseable {

        private final String clientId;
        private final Socket clientSocket;
        private final Socket serverSocket;
        private ClientConnectionRegistry.ClientConnection connection;

        private ClientPeer(String clientId) throws IOException {
            this.clientId = clientId;
            try (ServerSocket listener =
                         new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
                clientSocket = new Socket(
                        InetAddress.getLoopbackAddress(), listener.getLocalPort());
                serverSocket = listener.accept();
                clientSocket.setSoTimeout(5_000);
            }
        }

        private Socket serverSocket() {
            return serverSocket;
        }

        private void register(ClientConnectionRegistry connections) {
            connection = connections.register(clientId, serverSocket);
        }

        private CompletableFuture<FileReceipt> receiveFile(Path destination) {
            CompletableFuture<FileReceipt> receipt = new CompletableFuture<>();
            Thread.ofVirtual().start(() -> {
                try {
                    InputStream input = clientSocket.getInputStream();
                    ProtocolFrame beginFrame = TcpFrameCodec.read(input);
                    assertEquals(MessageType.FILE_BEGIN, beginFrame.type());
                    FileBeginMessage begin = TcpFrameCodec.payloadAs(
                            beginFrame, FileBeginMessage.class);
                    MessageDigest digest = MessageDigest.getInstance("SHA-256");
                    long remaining = begin.fileSizeBytes();
                    byte[] buffer = new byte[64 * 1024];
                    try (OutputStream output = Files.newOutputStream(destination)) {
                        while (remaining > 0) {
                            int count = input.read(buffer, 0,
                                    (int) Math.min(buffer.length, remaining));
                            if (count < 0) {
                                throw new EOFException("Transfer ended early");
                            }
                            output.write(buffer, 0, count);
                            digest.update(buffer, 0, count);
                            remaining -= count;
                        }
                    }
                    ProtocolFrame endFrame = TcpFrameCodec.read(input);
                    assertEquals(MessageType.FILE_END, endFrame.type());
                    FileEndMessage end = TcpFrameCodec.payloadAs(
                            endFrame, FileEndMessage.class);
                    String checksum = HexFormat.of().formatHex(digest.digest());
                    assertEquals(begin.transferId(), end.transferId());
                    assertEquals(checksum, end.sha256());
                    FileTransferResultMessage result =
                            new FileTransferResultMessage(begin.transferId(), true, null);
                    TcpFrameCodec.write(clientSocket.getOutputStream(), frame(
                            MessageType.RESULT, result));
                    assertTrue(connection.acceptResult(result));
                    receipt.complete(new FileReceipt(
                            result, Files.size(destination), checksum));
                } catch (Throwable failure) {
                    receipt.completeExceptionally(failure);
                }
            });
            return receipt;
        }

        private boolean hasData(int timeoutMillis) throws IOException {
            clientSocket.setSoTimeout(timeoutMillis);
            try {
                return clientSocket.getInputStream().read() != -1;
            } catch (SocketTimeoutException expected) {
                return false;
            }
        }

        @Override
        public void close() throws IOException {
            clientSocket.close();
            serverSocket.close();
        }
    }
}
