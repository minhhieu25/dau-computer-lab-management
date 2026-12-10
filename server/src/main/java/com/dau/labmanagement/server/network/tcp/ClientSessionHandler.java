package com.dau.labmanagement.server.network.tcp;

import com.dau.labmanagement.server.model.dao.MachineDao;
import com.dau.labmanagement.server.model.dao.StudentSessionDao;
import com.dau.labmanagement.server.model.service.StudentIdentityService;
import com.dau.labmanagement.server.model.service.SubmissionService;
import com.dau.labmanagement.shared.protocol.MessageType;
import com.dau.labmanagement.shared.protocol.classroom.LockCommandResult;
import com.dau.labmanagement.shared.protocol.ProtocolFrame;
import com.dau.labmanagement.shared.protocol.ProtocolVersion;
import com.dau.labmanagement.shared.protocol.codec.TcpFrameCodec;
import com.dau.labmanagement.shared.protocol.message.FileTransferResultMessage;
import com.dau.labmanagement.shared.protocol.message.CollectionProgressMessage;
import com.dau.labmanagement.shared.protocol.message.HelloAckMessage;
import com.dau.labmanagement.shared.protocol.message.HelloMessage;
import com.dau.labmanagement.shared.protocol.message.LoginAckMessage;
import com.dau.labmanagement.shared.protocol.message.LoginMessage;
import com.dau.labmanagement.shared.protocol.message.LoginStatus;
import com.dau.labmanagement.shared.protocol.projection.ProjectionLossReport;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jdbi.v3.core.Jdbi;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.Socket;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;
import java.util.Base64;
import java.util.Map;
import java.util.function.BiConsumer;

/** Handles a connected Client independently of whether a student has logged in. */
public final class ClientSessionHandler implements TcpConnectionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(ClientSessionHandler.class);
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final Jdbi jdbi;
    private final StudentIdentityService identityService;
    private final SubmissionService submissionService;
    private final String serverId;
    private ProjectionGateway projectionGateway;

    public void setProjectionGateway(ProjectionGateway gateway) {
        this.projectionGateway = gateway;
    }

    private ClassroomLockGateway lockGateway;

    public void setLockGateway(ClassroomLockGateway lockGateway) {
        this.lockGateway = lockGateway;
    }
    private final BiConsumer<HelloMessage, String> clientRegistrationObserver;
    private final ClientConnectionRegistry clientConnections;

    public ClientSessionHandler(Jdbi jdbi, String serverId) {
        this(jdbi, serverId, (hello, ipAddress) -> { }, new ClientConnectionRegistry());
    }

    public ClientSessionHandler(
            Jdbi jdbi,
            String serverId,
            BiConsumer<HelloMessage, String> clientRegistrationObserver) {
        this(jdbi, serverId, clientRegistrationObserver, new ClientConnectionRegistry());
    }

    public ClientSessionHandler(
            Jdbi jdbi,
            String serverId,
            BiConsumer<HelloMessage, String> clientRegistrationObserver,
            ClientConnectionRegistry clientConnections) {
        this.jdbi = Objects.requireNonNull(jdbi, "jdbi");
        this.identityService = new StudentIdentityService(jdbi);
        this.submissionService = new SubmissionService(jdbi);
        this.serverId = Objects.requireNonNull(serverId, "serverId");
        this.clientRegistrationObserver = Objects.requireNonNull(
                clientRegistrationObserver, "clientRegistrationObserver");
        this.clientConnections = Objects.requireNonNull(clientConnections, "clientConnections");
    }

    @Override
    public void handle(Socket socket) throws IOException {
        socket.setSoTimeout(5_000);
        ProtocolFrame helloFrame = TcpFrameCodec.read(socket.getInputStream());
        if (helloFrame == null
                || helloFrame.type() != MessageType.HELLO
                || helloFrame.version() != ProtocolVersion.CURRENT) {
            throw new IOException("Client must begin with a version 1 HELLO frame");
        }

        HelloMessage hello = TcpFrameCodec.payloadAs(helloFrame, HelloMessage.class);
        UUID clientId = validateHello(hello);
        long machineId = jdbi.withExtension(MachineDao.class, dao -> dao.upsert(
                clientId,
                hello.hostname(),
                socket.getInetAddress().getHostAddress(),
                null));
        ClientConnectionRegistry.ClientConnection connection =
                clientConnections.register(clientId.toString(), socket);
        try {
            clientRegistrationObserver.accept(
                    hello, socket.getInetAddress().getHostAddress());
            connection.writeFrame(new ProtocolFrame(
                    MessageType.HELLO_ACK,
                    ProtocolVersion.CURRENT,
                    OBJECT_MAPPER.valueToTree(
                            new HelloAckMessage(serverId, ProtocolVersion.CURRENT))));
            socket.setSoTimeout(0);

            Long activeStudentSessionId = null;
            StudentIdentityService.Challenge challenge = null;
            SubmissionService.Upload upload = null;
            boolean lastUploadFile = false;
            try {
                if (projectionGateway != null) {
                    projectionGateway.register(hello.clientId(), socket);
                }
                if (lockGateway != null) {
                    lockGateway.register(clientId.toString(), socket);
                }

                ProtocolFrame frame;
                while ((frame = TcpFrameCodec.read(socket.getInputStream())) != null) {
                    if (frame.version() != ProtocolVersion.CURRENT) {
                        throw new IOException(
                                "Unsupported protocol version on connected session");
                    }
                    if (frame.type() == MessageType.LOGIN) {
                        LoginMessage login =
                                TcpFrameCodec.payloadAs(frame, LoginMessage.class);
                        LoginOutcome outcome = handleLogin(
                                connection, login, challenge, machineId);
                        challenge = outcome.challenge();
                        if (outcome.studentSessionId() != null) {
                            if (activeStudentSessionId != null) {
                                closeStudentSession(activeStudentSessionId);
                            }
                            activeStudentSessionId = outcome.studentSessionId();
                        }
                    } else if (frame.type() == MessageType.LOSS_REPORT
                            && projectionGateway != null) {
                        try {
                            ProjectionLossReport report =
                                    TcpFrameCodec.payloadAs(
                                            frame, ProjectionLossReport.class);
                            projectionGateway.acceptReport(
                                    hello.clientId(), socket, report);
                        } catch (IOException | IllegalArgumentException exception) {
                            LOG.warn("Invalid projection loss report from {}", clientId);
                        }
                    } else if (frame.type() == MessageType.RESULT
                            && frame.payload().has("submissionSessionId")
                            && frame.payload().has("success")) {
                        long collectionSessionId =
                                frame.payload().path("submissionSessionId").asLong(-1);
                        if (!frame.payload().path("success").asBoolean(false)
                                && activeStudentSessionId != null) {
                            boolean markedFailed = false;
                            if (upload != null) {
                                submissionService.abort(upload);
                                upload = null;
                                lastUploadFile = false;
                                markedFailed = true;
                            }
                            if (!markedFailed) {
                                markedFailed = submissionService.failCollection(
                                        activeStudentSessionId, collectionSessionId);
                            }
                            if (!markedFailed) {
                                LOG.warn("Could not match failed collection {} from Client {}",
                                        collectionSessionId, clientId);
                            }
                        }
                    } else if (frame.type() == MessageType.RESULT
                            && frame.payload().has("transferId")
                            && frame.payload().has("success")) {
                        try {
                            FileTransferResultMessage result =
                                    TcpFrameCodec.payloadAs(
                                            frame, FileTransferResultMessage.class);
                            if (!connection.acceptResult(result)) {
                                LOG.warn(
                                        "Received unmatched file transfer result from Client {}",
                                        clientId);
                            }
                        } catch (IOException | IllegalArgumentException exception) {
                            LOG.warn("Invalid file transfer result from Client {}", clientId);
                        }
                    } else if (frame.type() == MessageType.RESULT
                            && lockGateway != null
                            && frame.payload().has("commandId")
                            && frame.payload().has("sequence")
                            && frame.payload().has("locked")
                            && frame.payload().has("success")) {
                        LockCommandResult result =
                                TcpFrameCodec.payloadAs(
                                        frame, LockCommandResult.class);
                        lockGateway.acceptResult(
                                clientId.toString(), socket, result);
                    } else if (frame.type() == MessageType.COLLECTION_PROGRESS) {
                        if (activeStudentSessionId == null) {
                            throw new IOException(
                                    "Student must be logged in to report collection progress");
                        }
                        try {
                            CollectionProgressMessage progress =
                                    TcpFrameCodec.payloadAs(
                                            frame, CollectionProgressMessage.class);
                            submissionService.reportTransferProgress(
                                    activeStudentSessionId, progress);
                        } catch (IllegalArgumentException | IllegalStateException exception) {
                            throw new IOException(
                                    "Invalid collection progress report", exception);
                        }
                    } else if (frame.type() == MessageType.FILE_BEGIN) {
                        if (activeStudentSessionId == null || upload != null) {
                            throw new IOException(
                                    "Student must be logged in and no file may already be transferring");
                        }
                        String relativePath =
                                frame.payload().path("relativePath").asText("");
                        long collectionSessionId =
                                frame.payload().path("collectionSessionId").asLong(-1);
                        upload = submissionService.begin(
                                activeStudentSessionId, collectionSessionId, relativePath);
                        lastUploadFile =
                                frame.payload().path("lastFile").asBoolean(false);
                    } else if (frame.type() == MessageType.FILE_CHUNK) {
                        if (upload == null) {
                            throw new IOException("FILE_CHUNK without FILE_BEGIN");
                        }
                        try {
                            upload.write(Base64.getDecoder().decode(
                                    frame.payload().path("data").asText()));
                        } catch (IllegalArgumentException exception) {
                            throw new IOException(
                                    "Invalid file chunk encoding", exception);
                        }
                    } else if (frame.type() == MessageType.FILE_END) {
                        if (upload == null) {
                            throw new IOException("FILE_END without FILE_BEGIN");
                        }
                        submissionService.finish(upload, lastUploadFile);
                        upload = null;
                        lastUploadFile = false;
                        connection.writeFrame(new ProtocolFrame(
                                MessageType.RESULT,
                                ProtocolVersion.CURRENT,
                                OBJECT_MAPPER.valueToTree(
                                        Map.of("success", true))));
                    } else {
                        LOG.debug("Received {} from connected client {}", frame.type(), clientId);
                    }
                }
            } finally {
                if (upload != null) {
                    submissionService.abort(upload);
                }
                if (projectionGateway != null) {
                    projectionGateway.unregister(hello.clientId(), socket);
                }
                if (lockGateway != null) {
                    lockGateway.unregister(clientId.toString(), socket);
                }
                if (challenge != null) {
                    challenge.clear();
                }
                if (activeStudentSessionId != null) {
                    closeStudentSession(activeStudentSessionId);
                }
            }
        } finally {
            clientConnections.unregister(clientId.toString(), socket);
        }
    }

    private LoginOutcome handleLogin(
            ClientConnectionRegistry.ClientConnection connection, LoginMessage login,
            StudentIdentityService.Challenge previousChallenge, long machineId) throws IOException {
        String studentId = login.studentId() == null ? "" : login.studentId().trim();
        if (studentId.isBlank() || studentId.length() > 50) {
            clear(previousChallenge);
            writeLoginAck(connection, rejected("Enter a valid student ID and password."));
            return new LoginOutcome(null, null);
        }

        if (login.nonce() == null && login.proof() == null) {
            clear(previousChallenge);
            StudentIdentityService.Challenge challenge = identityService.beginLogin(studentId);
            writeLoginAck(connection, challenge.acknowledgment());
            return new LoginOutcome(challenge, null);
        }
        if (previousChallenge == null || login.nonce() == null || login.proof() == null) {
            clear(previousChallenge);
            writeLoginAck(connection, rejected("The login request is invalid. Please try again."));
            return new LoginOutcome(null, null);
        }

        StudentIdentityService.Challenge challenge = previousChallenge;
        try {
            var identity = identityService.completeLogin(
                    challenge, studentId, login.nonce(), login.proof(), machineId);
            if (identity.isEmpty()) {
                writeLoginAck(connection, rejected(
                        "Sai MSSV/mật khẩu hoặc tài khoản đã bị khóa."));
                return new LoginOutcome(null, null);
            }
            StudentIdentityService.StudentIdentity student = identity.get();
            LoginAckMessage acknowledgment = new LoginAckMessage(
                    LoginStatus.AUTHENTICATED,
                    null,
                    null,
                    0,
                    student.studentSessionId(),
                    student.studentId(),
                    student.fullName(),
                    null);
            clientConnections.authenticate(
                    connection.clientId(),
                    connection.socket(),
                    student.studentSessionId(),
                    student.studentId());
            try {
                writeLoginAck(connection, acknowledgment);
            } catch (IOException exception) {
                closeStudentSession(student.studentSessionId());
                throw exception;
            }
            return new LoginOutcome(null, student.studentSessionId());
        } finally {
            challenge.clear();
        }
    }

    private static UUID validateHello(HelloMessage hello) throws IOException {
        if (hello.clientId() == null || hello.hostname() == null || hello.hostname().isBlank()) {
            throw new IOException("HELLO requires clientId and hostname");
        }
        try {
            return UUID.fromString(hello.clientId());
        } catch (IllegalArgumentException exception) {
            throw new IOException("HELLO clientId must be a UUID", exception);
        }
    }

    private void writeLoginAck(
            ClientConnectionRegistry.ClientConnection connection,
            LoginAckMessage acknowledgment) throws IOException {
        connection.writeFrame(new ProtocolFrame(
                MessageType.LOGIN_ACK,
                ProtocolVersion.CURRENT,
                OBJECT_MAPPER.valueToTree(acknowledgment)));
    }

    private static LoginAckMessage rejected(String message) {
        return new LoginAckMessage(
                LoginStatus.REJECTED, null, null, 0,
                null, null, null, message);
    }

    private static void clear(StudentIdentityService.Challenge challenge) {
        if (challenge != null) {
            challenge.clear();
        }
    }

    private void closeStudentSession(long studentSessionId) {
        try {
            jdbi.useExtension(StudentSessionDao.class,
                    dao -> dao.closeSession(studentSessionId, OffsetDateTime.now()));
        } catch (RuntimeException exception) {
            LOG.error("Could not close the student session after TCP disconnect", exception);
        }
    }

    private record LoginOutcome(
            StudentIdentityService.Challenge challenge,
            Long studentSessionId) {
    }
}
