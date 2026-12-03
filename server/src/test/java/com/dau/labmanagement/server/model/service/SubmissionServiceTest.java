package com.dau.labmanagement.server.model.service;

import com.dau.labmanagement.server.model.dao.MachineDao;
import com.dau.labmanagement.server.model.dao.StudentSessionDao;
import com.dau.labmanagement.server.model.dao.SubmissionDao;
import com.dau.labmanagement.server.model.dao.UserDao;
import com.dau.labmanagement.server.model.entity.UserRole;
import com.dau.labmanagement.server.network.tcp.ClientConnectionRegistry;
import com.dau.labmanagement.server.testsupport.LoginTestDatabase;
import com.dau.labmanagement.shared.protocol.MessageType;
import com.dau.labmanagement.shared.protocol.ProtocolFrame;
import com.dau.labmanagement.shared.protocol.codec.TcpFrameCodec;
import com.dau.labmanagement.shared.protocol.message.CollectionStartMessage;
import org.jdbi.v3.core.Jdbi;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.OffsetDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SubmissionServiceTest {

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
