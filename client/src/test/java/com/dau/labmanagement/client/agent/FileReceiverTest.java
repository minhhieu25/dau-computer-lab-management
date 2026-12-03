package com.dau.labmanagement.client.agent;

import com.dau.labmanagement.client.model.net.TcpClient;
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

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FileReceiverTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final String STUDENT_ID = "2101207";

    @TempDir
    Path temporaryDirectory;

    @Test
    void receivesTcpBodyLargerThanFrameLimitIntoTheAuthenticatedStudentsFolder()
            throws Exception {
        Path source = createSource(3L * 1024 * 1024 + 17);
        Path expectedDirectory = temporaryDirectory.resolve(STUDENT_ID).resolve("DeBai");
        FileReceiver receiver = receiver();
        FileTransferResultMessage result = transfer(
                receiver, source, source.getFileName().toString(), "large-file");

        assertTrue(result.success());
        Path received = expectedDirectory.resolve(source.getFileName());
        assertEquals(Files.size(source), Files.size(received));
        assertEquals(sha256(source), sha256(received));
        assertTrue(received.startsWith(expectedDirectory));
        assertEquals(1, countFiles(expectedDirectory));
    }

    @Test
    void receivesTwoHundredMegabytesWithoutLoadingTheWholeFileIntoMemory()
            throws Exception {
        Path source = createSource(200L * 1024 * 1024);
        Path expectedDirectory = temporaryDirectory.resolve(STUDENT_ID).resolve("DeBai");

        FileTransferResultMessage result = transfer(
                receiver(), source, "200mb.bin", "two-hundred-megabyte-file");

        assertTrue(result.success());
        Path received = expectedDirectory.resolve("200mb.bin");
        assertEquals(200L * 1024 * 1024, Files.size(received));
        assertEquals(sha256(source), sha256(received));
    }

    @Test
    void rejectsDuplicateNameWithoutReplacingExistingFile() throws Exception {
        Path original = createSource(4096);
        Path replacement = createSource(8192);
        FileReceiver receiver = receiver();

        assertTrue(transfer(receiver, original, "assignment.pdf", "first").success());
        String originalDigest = sha256(
                temporaryDirectory.resolve(STUDENT_ID).resolve("DeBai")
                        .resolve("assignment.pdf"));
        FileTransferResultMessage duplicate = transfer(
                receiver, replacement, "assignment.pdf", "duplicate");

        assertFalse(duplicate.success());
        assertTrue(duplicate.message().contains("đã tồn tại"));
        assertEquals(originalDigest, sha256(
                temporaryDirectory.resolve(STUDENT_ID).resolve("DeBai")
                        .resolve("assignment.pdf")));
        assertEquals(1, countFiles(
                temporaryDirectory.resolve(STUDENT_ID).resolve("DeBai")));
    }

    @Test
    void duplicateRejectionDoesNotDesynchronizeTheNextTransferOnTheSameSocket()
            throws Exception {
        Path directory = temporaryDirectory.resolve(STUDENT_ID).resolve("DeBai");
        Files.createDirectories(directory);
        Files.writeString(directory.resolve("existing.bin"), "keep original");
        byte[] replacement = new byte[]{1, 2, 3, 4};
        byte[] nextContent = new byte[]{9, 8, 7};

        assertRejectThenAcceptOnSameConnection(
                receiver(), STUDENT_ID, "existing.bin", replacement, "next.bin", nextContent,
                () -> { });

        assertEquals("keep original",
                Files.readString(directory.resolve("existing.bin")));
        assertArrayEquals(nextContent, Files.readAllBytes(directory.resolve("next.bin")));
        assertEquals(2, countFiles(directory));
    }

    @Test
    void storageFailureDrainsCurrentBodyAndKeepsFollowingTransferAligned() throws Exception {
        Path directory = temporaryDirectory.resolve("not-a-directory");
        Files.writeString(directory, "block");
        FileReceiver receiver = new FileReceiver(ignored -> directory);
        byte[] failedContent = new byte[]{1, 3, 5, 7};
        byte[] nextContent = new byte[]{2, 4, 6, 8};

        assertRejectThenAcceptOnSameConnection(
                receiver, STUDENT_ID, "failed.bin", failedContent, "recovered.bin", nextContent,
                () -> {
                    Files.delete(directory);
                    Files.createDirectory(directory);
                });

        assertArrayEquals(nextContent, Files.readAllBytes(directory.resolve("recovered.bin")));
        assertEquals(1, countFiles(directory));
    }

    @Test
    void rejectsPathTraversalAndLeavesNoFileOutsideStudentFolder() throws Exception {
        Path source = createSource(512);

        FileTransferResultMessage result = transfer(
                receiver(), source, "..\\outside.txt", "path-traversal");

        assertFalse(result.success());
        assertFalse(Files.exists(temporaryDirectory.resolve("outside.txt")));
        assertEquals(0, countFiles(
                temporaryDirectory.resolve(STUDENT_ID).resolve("DeBai")));
    }

    @Test
    void removesTemporaryFileWhenTcpBodyIsTruncated() throws Exception {
        Path directory = temporaryDirectory.resolve(STUDENT_ID).resolve("DeBai");
        FileBeginMessage begin = new FileBeginMessage("truncated", "partial.bin", 10);
        AtomicReference<Throwable> senderFailure = new AtomicReference<>();

        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            Thread sender = Thread.ofVirtual().start(() -> {
                try (Socket socket = server.accept()) {
                    TcpFrameCodec.write(socket.getOutputStream(), frame(
                            MessageType.FILE_BEGIN, begin));
                    socket.getOutputStream().write(new byte[]{1, 2, 3, 4, 5});
                } catch (Throwable failure) {
                    senderFailure.set(failure);
                }
            });
            try (TcpClient client = TcpClient.connect(
                    InetAddress.getLoopbackAddress(), server.getLocalPort(), Duration.ofSeconds(2))) {
                assertEquals(MessageType.FILE_BEGIN, client.receive().type());
                assertThrows(IOException.class,
                        () -> receiver().receive(client, begin, STUDENT_ID));
            }
            sender.join(5_000);
            assertFalse(sender.isAlive());
        }

        assertNull(senderFailure.get());
        assertEquals(0, countFiles(directory));
    }

    private FileReceiver receiver() {
        return new FileReceiver(studentId ->
                temporaryDirectory.resolve(studentId).resolve("DeBai"));
    }

    private FileTransferResultMessage transfer(
            FileReceiver receiver, Path source, String destinationName, String transferId)
            throws Exception {
        long size = Files.size(source);
        FileBeginMessage begin = new FileBeginMessage(transferId, destinationName, size);
        AtomicReference<Throwable> senderFailure = new AtomicReference<>();
        FileTransferResultMessage[] result = new FileTransferResultMessage[1];

        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            Thread sender = Thread.ofVirtual().start(() -> {
                try (Socket socket = server.accept();
                     InputStream input = Files.newInputStream(source)) {
                    socket.setSoTimeout(30_000);
                    TcpFrameCodec.write(socket.getOutputStream(), frame(
                            MessageType.FILE_BEGIN, begin));
                    MessageDigest digest = MessageDigest.getInstance("SHA-256");
                    byte[] buffer = new byte[64 * 1024];
                    int count;
                    while ((count = input.read(buffer)) >= 0) {
                        socket.getOutputStream().write(buffer, 0, count);
                        digest.update(buffer, 0, count);
                    }
                    TcpFrameCodec.write(socket.getOutputStream(), frame(
                            MessageType.FILE_END,
                            new FileEndMessage(transferId,
                                    HexFormat.of().formatHex(digest.digest()))));
                } catch (Throwable failure) {
                    senderFailure.set(failure);
                }
            });

            try (TcpClient client = TcpClient.connect(
                    InetAddress.getLoopbackAddress(), server.getLocalPort(), Duration.ofSeconds(2))) {
                ProtocolFrame beginFrame = client.receive();
                assertEquals(MessageType.FILE_BEGIN, beginFrame.type());
                result[0] = receiver.receive(
                        client, TcpFrameCodec.payloadAs(beginFrame, FileBeginMessage.class),
                        STUDENT_ID);
            }
            sender.join(30_000);
            assertFalse(sender.isAlive(), "Loopback sender should finish");
        }
        assertNull(senderFailure.get());
        return result[0];
    }

    private void assertRejectThenAcceptOnSameConnection(
            FileReceiver receiver,
            String studentId,
            String firstName,
            byte[] firstContent,
            String secondName,
            byte[] secondContent,
            ThrowingRunnable beforeSecond) throws Exception {
        AtomicReference<Throwable> senderFailure = new AtomicReference<>();
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            Thread sender = Thread.ofVirtual().start(() -> {
                try (Socket socket = server.accept()) {
                    socket.setSoTimeout(5_000);
                    sendFile(socket, "first", firstName, firstContent);
                    FileTransferResultMessage rejected = readResult(socket);
                    assertFalse(rejected.success());
                    beforeSecond.run();
                    sendFile(socket, "second", secondName, secondContent);
                    FileTransferResultMessage accepted = readResult(socket);
                    assertTrue(accepted.success());
                } catch (Throwable failure) {
                    senderFailure.set(failure);
                }
            });
            try (TcpClient client = TcpClient.connect(
                    InetAddress.getLoopbackAddress(), server.getLocalPort(), Duration.ofSeconds(2))) {
                FileTransferResultMessage rejected =
                        receiveFile(receiver, client, studentId);
                assertFalse(rejected.success());
                client.send(frame(MessageType.RESULT, rejected));
                FileTransferResultMessage accepted =
                        receiveFile(receiver, client, studentId);
                assertTrue(accepted.success());
                client.send(frame(MessageType.RESULT, accepted));
            }
            sender.join(5_000);
            assertFalse(sender.isAlive());
        }
        assertNull(senderFailure.get());
    }

    private static FileTransferResultMessage receiveFile(
            FileReceiver receiver, TcpClient client, String studentId) throws Exception {
        ProtocolFrame frame = client.receive();
        assertEquals(MessageType.FILE_BEGIN, frame.type());
        return receiver.receive(
                client, TcpFrameCodec.payloadAs(frame, FileBeginMessage.class), studentId);
    }

    private static void sendFile(
            Socket socket, String transferId, String name, byte[] content) throws Exception {
        TcpFrameCodec.write(socket.getOutputStream(), frame(
                MessageType.FILE_BEGIN,
                new FileBeginMessage(transferId, name, content.length)));
        socket.getOutputStream().write(content);
        TcpFrameCodec.write(socket.getOutputStream(), frame(
                MessageType.FILE_END, new FileEndMessage(transferId, sha256(content))));
    }

    private static FileTransferResultMessage readResult(Socket socket) throws Exception {
        ProtocolFrame frame = TcpFrameCodec.read(socket.getInputStream());
        assertEquals(MessageType.RESULT, frame.type());
        return TcpFrameCodec.payloadAs(frame, FileTransferResultMessage.class);
    }

    private Path createSource(long size) throws IOException {
        Path source = temporaryDirectory.resolve("source-" + size + ".bin");
        byte[] buffer = new byte[64 * 1024];
        for (int index = 0; index < buffer.length; index++) {
            buffer[index] = (byte) (index * 31);
        }
        try (var output = Files.newOutputStream(source)) {
            long remaining = size;
            while (remaining > 0) {
                int count = (int) Math.min(buffer.length, remaining);
                output.write(buffer, 0, count);
                remaining -= count;
            }
        }
        return source;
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

    private static String sha256(byte[] content) throws Exception {
        return HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(content));
    }

    private static int countFiles(Path directory) throws IOException {
        if (!Files.isDirectory(directory)) {
            return 0;
        }
        try (var files = Files.list(directory)) {
            return Math.toIntExact(files.count());
        }
    }

    private static ProtocolFrame frame(MessageType type, Object payload) {
        return new ProtocolFrame(
                type, ProtocolVersion.CURRENT, OBJECT_MAPPER.valueToTree(payload));
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }
}
