package com.dau.labmanagement.server.model.service;

import com.dau.labmanagement.server.model.dao.MachineDao;
import com.dau.labmanagement.server.model.dao.StudentSessionDao;
import com.dau.labmanagement.server.model.dao.SubmissionDao;
import com.dau.labmanagement.server.model.dao.SubmissionSessionDao;
import com.dau.labmanagement.server.model.dao.UserDao;
import com.dau.labmanagement.server.model.entity.UserRole;
import com.dau.labmanagement.server.network.tcp.ClientConnectionRegistry;
import com.dau.labmanagement.server.testsupport.LoginTestDatabase;
import com.dau.labmanagement.shared.protocol.MessageType;
import com.dau.labmanagement.shared.protocol.ProtocolFrame;
import com.dau.labmanagement.shared.protocol.codec.TcpFrameCodec;
import com.dau.labmanagement.shared.protocol.message.CollectionProgressMessage;
import com.dau.labmanagement.shared.protocol.message.CollectionStartMessage;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SubmissionServiceTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void startsPullForAuthenticatedSelectedClientAndAcceptsFailureReport() throws Exception {
        try (LoginTestDatabase database = LoginTestDatabase.start();
             SocketPair sockets = socketPair()) {
            Jdbi jdbi = database.jdbi();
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
            SubmissionService service = new SubmissionService(jdbi, connections);
            LoginSession teacher = new LoginSession(
                    UUID.randomUUID(),
                    teacherUserId,
                    "gv01",
                    "Nguyễn Văn Giảng",
                    UserRole.TEACHER,
                    OffsetDateTime.now());

            SubmissionService.StartResult result =
                    service.start(teacher, "Kiểm tra SC-011", java.util.List.of(clientId.toString()));

            assertEquals(1, result.targetCount());
            assertEquals(1, result.dispatchedCount());
            assertEquals(0, result.failedCount());
            ProtocolFrame command = TcpFrameCodec.read(sockets.client().getInputStream());
            assertEquals(MessageType.COLLECT_START, command.type());
            CollectionStartMessage payload =
                    TcpFrameCodec.payloadAs(command, CollectionStartMessage.class);
            assertEquals(result.sessionId(), payload.submissionSessionId());
            assertThrows(IllegalStateException.class,
                    () -> service.start(
                            teacher, "Đợt thu chồng lặp", java.util.List.of(clientId.toString())));

            assertTrue(service.failCollection(studentSessionId, result.sessionId()));
            assertEquals("failed", jdbi.withExtension(
                    SubmissionDao.class,
                    dao -> dao.findBySession(result.sessionId()).getFirst().status()));
            assertEquals(1L, service.progress(teacher).getFirst().failedCount());
        }
    }

    @Test
    void storesSameNamedCollectionRoundsInDifferentDirectories() throws Exception {
        try (LoginTestDatabase database = LoginTestDatabase.start()) {
            Jdbi jdbi = database.jdbi();
            long studentId = jdbi.withExtension(
                    UserDao.class, dao -> dao.findActiveByUsername("sv01").orElseThrow().userId());
            long teacherId = jdbi.withExtension(
                    UserDao.class, dao -> dao.findActiveByUsername("gv01").orElseThrow().userId());
            long machineId = jdbi.withExtension(
                    MachineDao.class,
                    dao -> dao.insert(UUID.randomUUID(), "student-pc", "127.0.0.1", null));
            long studentSessionId = jdbi.withExtension(
                    StudentSessionDao.class,
                    dao -> dao.insert(studentId, machineId));
            SubmissionService service = new SubmissionService(jdbi, temporaryDirectory);
            List<Long> submissionIds = new java.util.ArrayList<>();

            for (String content : List.of("first", "second")) {
                long collectionId = jdbi.withExtension(
                        SubmissionSessionDao.class,
                        dao -> dao.insert(teacherId, "SC-011 collection"));
                long submissionId = jdbi.withExtension(
                        SubmissionDao.class,
                        dao -> dao.insert(collectionId, studentId, machineId));
                submissionIds.add(submissionId);

                SubmissionService.Upload upload =
                        service.begin(studentSessionId, collectionId, "work.txt");
                upload.write(content.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                service.finish(upload, true);

                assertEquals("submitted", jdbi.withExtension(
                        SubmissionDao.class,
                        dao -> dao.findById(submissionId).orElseThrow().status()));
            }

            List<Path> storedPaths;
            try (var paths = Files.walk(temporaryDirectory)) {
                storedPaths = paths.filter(Files::isRegularFile).sorted().toList();
            }
            assertEquals(2, storedPaths.size());
            assertNotEquals(storedPaths.get(0), storedPaths.get(1));
            assertEquals("first", Files.readString(storedPaths.get(0)));
            assertEquals("second", Files.readString(storedPaths.get(1)));
            long fileCount = jdbi.withHandle(handle -> handle.createQuery("""
                            SELECT count(*) FROM submission_file
                            WHERE submission_id IN (:first, :second)""")
                    .bind("first", submissionIds.get(0))
                    .bind("second", submissionIds.get(1))
                    .mapTo(Long.class)
                    .one());
            long distinctPathCount = jdbi.withHandle(handle -> handle.createQuery("""
                            SELECT count(DISTINCT file_path) FROM submission_file
                            WHERE submission_id IN (:first, :second)""")
                    .bind("first", submissionIds.get(0))
                    .bind("second", submissionIds.get(1))
                    .mapTo(Long.class)
                    .one());
            assertEquals(2L, fileCount);
            assertEquals(2L, distinctPathCount);
        }
    }

    @Test
    void reportsMonotonicPerStudentCollectionProgress() throws Exception {
        try (LoginTestDatabase database = LoginTestDatabase.start()) {
            Jdbi jdbi = database.jdbi();
            long studentId = jdbi.withExtension(
                    UserDao.class, dao -> dao.findActiveByUsername("sv01").orElseThrow().userId());
            long teacherId = jdbi.withExtension(
                    UserDao.class, dao -> dao.findActiveByUsername("gv01").orElseThrow().userId());
            long machineId = jdbi.withExtension(
                    MachineDao.class,
                    dao -> dao.insert(UUID.randomUUID(), "student-pc", "127.0.0.1", null));
            long studentSessionId = jdbi.withExtension(
                    StudentSessionDao.class,
                    dao -> dao.insert(studentId, machineId));
            long collectionId = jdbi.withExtension(
                    SubmissionSessionDao.class,
                    dao -> dao.insert(teacherId, "Progress test"));
            jdbi.withExtension(
                    SubmissionDao.class,
                    dao -> dao.insert(collectionId, studentId, machineId));

            SubmissionService service = new SubmissionService(jdbi, temporaryDirectory);
            LoginSession teacher = new LoginSession(
                    UUID.randomUUID(),
                    teacherId,
                    "gv01",
                    "Nguyễn Văn Giảng",
                    UserRole.TEACHER,
                    OffsetDateTime.now());
            service.reportTransferProgress(
                    studentSessionId,
                    new CollectionProgressMessage(collectionId, 40, 100, 0, 1));

            var progress = service.detailedProgress(teacher, collectionId).getFirst();
            assertEquals("sv01", progress.studentId());
            assertEquals("student-pc", progress.hostname());
            assertEquals("Đang truyền", progress.status());
            assertEquals(0.4, progress.progressFraction(), 0.001);
            assertEquals("40% · 0/1 tệp", progress.progressText());
            assertThrows(IllegalArgumentException.class,
                    () -> service.reportTransferProgress(
                            studentSessionId,
                            new CollectionProgressMessage(collectionId, 30, 100, 0, 1)));

            service.finishCollection(teacher, collectionId);
            assertThrows(IllegalStateException.class,
                    () -> service.reportTransferProgress(
                            studentSessionId,
                            new CollectionProgressMessage(collectionId, 50, 100, 0, 1)));
        }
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
}
