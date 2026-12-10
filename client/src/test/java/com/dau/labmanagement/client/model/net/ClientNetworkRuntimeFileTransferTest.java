package com.dau.labmanagement.client.model.net;

import com.dau.labmanagement.shared.protocol.MessageType;
import com.dau.labmanagement.shared.protocol.ProtocolFrame;
import com.dau.labmanagement.shared.protocol.ProtocolVersion;
import com.dau.labmanagement.shared.protocol.codec.TcpFrameCodec;
import com.dau.labmanagement.shared.protocol.codec.UdpFrameCodec;
import com.dau.labmanagement.shared.protocol.message.BeaconMessage;
import com.dau.labmanagement.shared.protocol.message.CollectionStartMessage;
import com.dau.labmanagement.shared.protocol.message.CollectionProgressMessage;
import com.dau.labmanagement.shared.protocol.message.FileBeginMessage;
import com.dau.labmanagement.shared.protocol.message.FileEndMessage;
import com.dau.labmanagement.shared.protocol.message.FileTransferResultMessage;
import com.dau.labmanagement.shared.protocol.message.HelloAckMessage;
import com.dau.labmanagement.shared.protocol.message.LoginAckMessage;
import com.dau.labmanagement.shared.protocol.message.LoginMessage;
import com.dau.labmanagement.shared.protocol.message.LoginStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class ClientNetworkRuntimeFileTransferTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final String NONCE =
            Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[32]);
    private static final String SALT = Base64.getEncoder().encodeToString(new byte[16]);
    private static final int ITERATIONS = 100;

    @Test
    void receivesFileOnTheSingleTcpReaderImmediatelyAfterLogin() throws Exception {
        int beaconPort;
        try (DatagramSocket probe = new DatagramSocket(0)) {
            beaconPort = probe.getLocalPort();
        }

        String studentId = "sc010" + UUID.randomUUID().toString().replace("-", "");
        Path studentDirectory = Path.of("D:\\ThuMucDungChung")
                .resolve(studentId)
                .normalize();
        CountDownLatch connected = new CountDownLatch(1);
        AtomicReference<Throwable> serverFailure = new AtomicReference<>();
        CompletableFuture<FileTransferResultMessage> transferResult = new CompletableFuture<>();
        byte[] source = new byte[2 * 1024 * 1024 + 31];
        for (int index = 0; index < source.length; index++) {
            source[index] = (byte) (index * 13);
        }

        try (ServerSocket server = new ServerSocket(0);
             ClientNetworkRuntime runtime = new ClientNetworkRuntime(
                     status -> {
                         if (status.startsWith("Connected to server")) {
                             connected.countDown();
                         }
                     },
                     "file-transfer-test-client",
                     beaconPort);
             DatagramSocket beaconSender = new DatagramSocket()) {
            Thread serverThread = Thread.ofVirtual().start(() ->
                    acceptAndSendFile(server, studentId, source, transferResult, serverFailure));
            runtime.start();
            sendBeacon(beaconSender, beaconPort, server.getLocalPort());
            assertTrue(connected.await(5, TimeUnit.SECONDS));

            LoginAckMessage login = runtime.loginStudent(
                    studentId, "TemporaryPassword!".toCharArray());
            assertEquals(LoginStatus.AUTHENTICATED, login.status());

            FileTransferResultMessage result = transferResult.get(10, TimeUnit.SECONDS);
            assertTrue(result.success(), result.message());
            Path received = studentDirectory.resolve("DeBai").resolve("document.bin");
            assertEquals(source.length, Files.size(received));
            assertEquals(sha256(source), sha256(received));
            assertNull(serverFailure.get());

            runtime.close();
            server.close();
            serverThread.join(5_000);
            assertFalse(serverThread.isAlive());
        } finally {
            deleteStudentDirectory(studentDirectory);
        }
    }

    @Test
    void pullsSubmissionFilesAutomaticallyAfterServerCollectionCommand() throws Exception {
        assumeTrue(System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("windows"));
        int beaconPort;
        try (DatagramSocket probe = new DatagramSocket(0)) {
            beaconPort = probe.getLocalPort();
        }

        String studentId = "sc011" + UUID.randomUUID().toString().replace("-", "");
        Path home = Files.createTempDirectory("sc011-client-home");
        Path submission = home.resolve("NopBai").resolve("nested").resolve("work.bin");
        Files.createDirectories(submission.getParent());
        byte[] source = new byte[450_000];
        for (int index = 0; index < source.length; index++) {
            source[index] = (byte) (index * 17);
        }
        Files.write(submission, source);

        CountDownLatch connected = new CountDownLatch(1);
        CountDownLatch collectionCompleted = new CountDownLatch(1);
        AtomicReference<Throwable> serverFailure = new AtomicReference<>();
        CompletableFuture<byte[]> received = new CompletableFuture<>();
        CompletableFuture<Boolean> editBlockedDuringCollection = new CompletableFuture<>();

        try (ServerSocket server = new ServerSocket(0);
             ClientNetworkRuntime runtime = new ClientNetworkRuntime(
                     status -> {
                         if (status.startsWith("Connected to server")) {
                             connected.countDown();
                         }
                         if (status.startsWith("Thu bài hoàn tất")) {
                             collectionCompleted.countDown();
                         }
                     },
                     "submission-test-client",
                     beaconPort,
                     ignored -> home.resolve("NopBai"));
             DatagramSocket beaconSender = new DatagramSocket()) {
            Thread serverThread = Thread.ofVirtual().start(() ->
                     acceptSubmission(
                             server, studentId, submission, received,
                             editBlockedDuringCollection, serverFailure));
            runtime.start();
            sendBeacon(beaconSender, beaconPort, server.getLocalPort());
            assertTrue(connected.await(5, TimeUnit.SECONDS));

            LoginAckMessage login = runtime.loginStudent(
                    studentId, "TemporaryPassword!".toCharArray());
            assertEquals(LoginStatus.AUTHENTICATED, login.status());
            assertArrayEquals(source, received.get(10, TimeUnit.SECONDS));
            assertTrue(editBlockedDuringCollection.get(10, TimeUnit.SECONDS),
                    "the source file must be protected while the collection is active");
            assertTrue(collectionCompleted.await(10, TimeUnit.SECONDS));
            Files.writeString(submission, "editable after collection");
            assertEquals("editable after collection", Files.readString(submission));
            assertNull(serverFailure.get());

            server.close();
            serverThread.join(5_000);
            assertFalse(serverThread.isAlive());
        } finally {
            deleteStudentDirectory(home);
        }
    }

    private static void acceptSubmission(
            ServerSocket server,
            String studentId,
            Path sourceFile,
            CompletableFuture<byte[]> received,
            CompletableFuture<Boolean> editBlockedDuringCollection,
            AtomicReference<Throwable> serverFailure) {
        try (Socket socket = server.accept()) {
            socket.setSoTimeout(10_000);
            ProtocolFrame hello = TcpFrameCodec.read(socket.getInputStream());
            assertEquals(MessageType.HELLO, hello.type());
            write(socket, MessageType.HELLO_ACK,
                    new HelloAckMessage("submission-test-server", ProtocolVersion.CURRENT));

            ProtocolFrame firstLogin = TcpFrameCodec.read(socket.getInputStream());
            LoginMessage login = TcpFrameCodec.payloadAs(firstLogin, LoginMessage.class);
            assertNull(login.nonce());
            write(socket, MessageType.LOGIN_ACK, new LoginAckMessage(
                    LoginStatus.CHALLENGE, NONCE, SALT, ITERATIONS,
                    null, null, null, null));

            ProtocolFrame proofFrame = TcpFrameCodec.read(socket.getInputStream());
            LoginMessage proof = TcpFrameCodec.payloadAs(proofFrame, LoginMessage.class);
            assertTrue(proof.proof() != null && !proof.proof().isBlank());
            write(socket, MessageType.LOGIN_ACK, new LoginAckMessage(
                    LoginStatus.AUTHENTICATED, null, null, 0,
                    11L, studentId, "SC-011 test student", null));
            write(socket, MessageType.COLLECT_START,
                    new CollectionStartMessage(21));

            ProtocolFrame initialProgress = TcpFrameCodec.read(socket.getInputStream());
            assertEquals(MessageType.COLLECTION_PROGRESS, initialProgress.type());
            ProtocolFrame begin = TcpFrameCodec.read(socket.getInputStream());
            assertEquals(MessageType.FILE_BEGIN, begin.type());
            assertEquals("nested/work.bin", begin.payload().path("relativePath").asText());
            assertEquals(21, begin.payload().path("collectionSessionId").asLong());
            assertTrue(begin.payload().path("lastFile").asBoolean());

            ByteArrayOutputStream content = new ByteArrayOutputStream();
            ProtocolFrame frame;
            while ((frame = TcpFrameCodec.read(socket.getInputStream())) != null
                    && frame.type() != MessageType.FILE_END) {
                if (frame.type() == MessageType.FILE_CHUNK) {
                    content.write(Base64.getDecoder().decode(
                            frame.payload().path("data").asText()));
                } else {
                    assertEquals(MessageType.COLLECTION_PROGRESS, frame.type());
                }
            }
            assertTrue(frame != null, "submission must end with FILE_END");
            received.complete(content.toByteArray());
            try {
                Files.writeString(sourceFile, "edited during collection");
                editBlockedDuringCollection.complete(false);
            } catch (java.io.IOException expected) {
                editBlockedDuringCollection.complete(true);
            }
            write(socket, MessageType.RESULT, java.util.Map.of("success", true));
            ProtocolFrame finalProgress = TcpFrameCodec.read(socket.getInputStream());
            assertEquals(MessageType.COLLECTION_PROGRESS, finalProgress.type());
            CollectionProgressMessage progress =
                    TcpFrameCodec.payloadAs(finalProgress, CollectionProgressMessage.class);
            assertEquals(21, progress.collectionSessionId());
            assertEquals(sourceFile.toFile().length(), progress.totalBytes());
            assertEquals(1, progress.filesCompleted());
            assertEquals(1, progress.totalFiles());
        } catch (Throwable failure) {
            serverFailure.set(failure);
            received.completeExceptionally(failure);
        }
    }

    private static void acceptAndSendFile(
            ServerSocket server,
            String studentId,
            byte[] content,
            CompletableFuture<FileTransferResultMessage> transferResult,
            AtomicReference<Throwable> serverFailure) {
        try (Socket socket = server.accept()) {
            socket.setSoTimeout(10_000);
            ProtocolFrame hello = TcpFrameCodec.read(socket.getInputStream());
            assertEquals(MessageType.HELLO, hello.type());
            write(socket, MessageType.HELLO_ACK,
                    new HelloAckMessage("file-test-server", ProtocolVersion.CURRENT));

            ProtocolFrame firstLogin = TcpFrameCodec.read(socket.getInputStream());
            LoginMessage login = TcpFrameCodec.payloadAs(firstLogin, LoginMessage.class);
            assertNull(login.nonce());
            write(socket, MessageType.LOGIN_ACK, new LoginAckMessage(
                    LoginStatus.CHALLENGE, NONCE, SALT, ITERATIONS,
                    null, null, null, null));

            ProtocolFrame proofFrame = TcpFrameCodec.read(socket.getInputStream());
            LoginMessage proof = TcpFrameCodec.payloadAs(proofFrame, LoginMessage.class);
            assertTrue(proof.proof() != null && !proof.proof().isBlank());
            write(socket, MessageType.LOGIN_ACK, new LoginAckMessage(
                    LoginStatus.AUTHENTICATED, null, null, 0,
                    11L, studentId, "SC-010 test student", null));

            String transferId = UUID.randomUUID().toString();
            write(socket, MessageType.FILE_BEGIN,
                    new FileBeginMessage(transferId, "document.bin", content.length));
            socket.getOutputStream().write(content);
            write(socket, MessageType.FILE_END,
                    new FileEndMessage(transferId, sha256(content)));

            ProtocolFrame resultFrame = TcpFrameCodec.read(socket.getInputStream());
            assertEquals(MessageType.RESULT, resultFrame.type());
            transferResult.complete(TcpFrameCodec.payloadAs(
                    resultFrame, FileTransferResultMessage.class));
        } catch (Throwable failure) {
            serverFailure.set(failure);
            transferResult.completeExceptionally(failure);
        }
    }

    private static void sendBeacon(
            DatagramSocket sender, int port, int tcpPort) throws Exception {
        BeaconMessage beacon = new BeaconMessage(
                "file-test-server", tcpPort, ProtocolVersion.CURRENT,
                System.currentTimeMillis());
        byte[] data = UdpFrameCodec.encode(frame(MessageType.BEACON, beacon));
        sender.send(new DatagramPacket(
                data, data.length, InetAddress.getLoopbackAddress(), port));
    }

    private static void write(Socket socket, MessageType type, Object payload) throws Exception {
        TcpFrameCodec.write(socket.getOutputStream(), frame(type, payload));
    }

    private static ProtocolFrame frame(MessageType type, Object payload) {
        return new ProtocolFrame(
                type, ProtocolVersion.CURRENT, OBJECT_MAPPER.valueToTree(payload));
    }

    private static String sha256(byte[] content) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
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

    private static void deleteStudentDirectory(Path studentDirectory) throws Exception {
        if (!Files.exists(studentDirectory)) {
            return;
        }
        try (var paths = Files.walk(studentDirectory)) {
            for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }
}
