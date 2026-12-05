package com.dau.labmanagement.server.model.service.recording;

import com.dau.labmanagement.server.model.dao.MachineDao;
import com.dau.labmanagement.server.model.dao.SettingDao;
import com.dau.labmanagement.server.model.dao.StudentSessionDao;
import com.dau.labmanagement.server.model.dao.UserDao;
import com.dau.labmanagement.server.model.entity.UserRole;
import com.dau.labmanagement.server.model.service.LoginSession;
import com.dau.labmanagement.server.network.tcp.ClientConnectionRegistry;
import com.dau.labmanagement.server.testsupport.LoginTestDatabase;
import com.dau.labmanagement.shared.protocol.MessageType;
import com.dau.labmanagement.shared.protocol.ProtocolFrame;
import com.dau.labmanagement.shared.protocol.codec.TcpFrameCodec;
import com.dau.labmanagement.shared.protocol.message.RecordingStatusMessage;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScreenRecordingServiceTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void recordsFiveFpsMp4AndPersistsRetentionAndAuditEvents() throws Exception {
        try (LoginTestDatabase database = LoginTestDatabase.start();
             SocketPair sockets = socketPair()) {
            Jdbi jdbi = database.jdbi();
            jdbi.useExtension(SettingDao.class,
                    dao -> dao.upsert("recording.retention_days", "45"));
            UUID clientId = UUID.randomUUID();
            long studentUserId = jdbi.withExtension(
                    UserDao.class, dao -> dao.findActiveByUsername("sv01").orElseThrow().userId());
            long teacherUserId = jdbi.withExtension(
                    UserDao.class, dao -> dao.findActiveByUsername("gv01").orElseThrow().userId());
            long machineId = jdbi.withExtension(
                    MachineDao.class,
                    dao -> dao.insert(clientId, "student-pc", "127.0.0.1", null));
            long studentSessionId = jdbi.withExtension(
                    StudentSessionDao.class,
                    dao -> dao.insert(studentUserId, machineId));

            ClientConnectionRegistry connections = new ClientConnectionRegistry();
            connections.register(clientId.toString(), sockets.server());
            connections.authenticate(
                    clientId.toString(), sockets.server(), studentSessionId, "sv01");
            ScreenRecordingService service = new ScreenRecordingService(
                    jdbi, connections, temporaryDirectory.resolve("recordings"));
            LoginSession teacher = new LoginSession(
                    UUID.randomUUID(),
                    teacherUserId,
                    "gv01",
                    "Nguyễn Văn Giảng",
                    UserRole.TEACHER,
                    OffsetDateTime.now());

            ScreenRecordingService.RecordingSession recording =
                    service.start(teacher, clientId.toString());
            ProtocolFrame start = TcpFrameCodec.read(sockets.client().getInputStream());
            assertEquals(MessageType.REC_START, start.type());
            assertEquals(recording.recordingId(),
                    TcpFrameCodec.payloadAs(start, RecordingStatusMessage.class).recordingFileId());

            byte[] jpeg = jpegFrame();
            service.appendFrame(recording, jpeg);
            Thread.sleep(210);
            service.appendFrame(recording, jpeg);
            Path file = service.stop(recording);

            ProtocolFrame stop = TcpFrameCodec.read(sockets.client().getInputStream());
            assertEquals(MessageType.REC_STOP, stop.type());
            assertEquals(recording.recordingId(),
                    TcpFrameCodec.payloadAs(stop, RecordingStatusMessage.class).recordingFileId());
            assertTrue(Files.size(file) > 0);
            assertTrue(containsMp4FileTypeBox(file));
            assertEquals(2, recording.frameCount());

            RecordingMetadata metadata = jdbi.withHandle(handle -> handle.createQuery("""
                    SELECT status, file_path, expires_at, file_size_bytes
                    FROM recording_file WHERE recording_file_id = :recordingId
                    """).bind("recordingId", recording.recordingId())
                    .map((rs, context) -> new RecordingMetadata(
                            rs.getString("status"),
                            rs.getString("file_path"),
                            rs.getObject("expires_at", OffsetDateTime.class),
                            rs.getLong("file_size_bytes")))
                    .one());
            assertEquals("stored", metadata.status());
            assertEquals(file.toString(), metadata.filePath());
            assertTrue(metadata.expiresAt().isAfter(recording.startedAt().plusDays(44)));
            assertTrue(metadata.expiresAt().isBefore(recording.startedAt().plusDays(46)));
            assertEquals(Files.size(file), metadata.fileSizeBytes());
            int logCount = jdbi.withHandle(handle -> handle.createQuery("""
                    SELECT count(*) FROM recording_log
                    WHERE recording_file_id = :recordingId
                    """).bind("recordingId", recording.recordingId()).mapTo(int.class).one());
            assertEquals(2, logCount);
            assertFalse(file.getFileName().toString().endsWith(".part"));
        }
    }

    private static byte[] jpegFrame() throws IOException {
        BufferedImage image = new BufferedImage(854, 480, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(Color.BLUE);
            graphics.fillRect(0, 0, image.getWidth(), image.getHeight());
        } finally {
            graphics.dispose();
        }
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(image, "jpeg", output);
        return output.toByteArray();
    }

    private static boolean containsMp4FileTypeBox(Path file) throws IOException {
        byte[] bytes = Files.readAllBytes(file);
        for (int index = 4; index + 4 <= bytes.length; index++) {
            if (bytes[index] == 'f' && bytes[index + 1] == 't'
                    && bytes[index + 2] == 'y' && bytes[index + 3] == 'p') {
                return true;
            }
        }
        return false;
    }

    private static SocketPair socketPair() throws IOException {
        try (ServerSocket listener =
                     new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            Socket client = new Socket(
                    InetAddress.getLoopbackAddress(), listener.getLocalPort());
            return new SocketPair(client, listener.accept());
        }
    }

    private record SocketPair(Socket client, Socket server) implements AutoCloseable {
        @Override
        public void close() throws IOException {
            client.close();
            server.close();
        }
    }

    private record RecordingMetadata(
            String status,
            String filePath,
            OffsetDateTime expiresAt,
            long fileSizeBytes) {
    }
}
