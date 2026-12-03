package com.dau.labmanagement.server.network.tcp;

import com.dau.labmanagement.server.model.entity.UserRole;
import com.dau.labmanagement.server.model.service.LoginSession;
import com.dau.labmanagement.server.model.service.LoginSessionRegistry;
import com.dau.labmanagement.server.model.service.classroom.ClassroomLockService;
import com.dau.labmanagement.server.model.service.classroom.LockProgress;
import com.dau.labmanagement.shared.protocol.MessageType;
import com.dau.labmanagement.shared.protocol.ProtocolFrame;
import com.dau.labmanagement.shared.protocol.ProtocolVersion;
import com.dau.labmanagement.shared.protocol.classroom.LockCommand;
import com.dau.labmanagement.shared.protocol.classroom.LockCommandResult;
import com.dau.labmanagement.shared.protocol.codec.TcpFrameCodec;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.Socket;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public final class ClassroomLockGateway {

    private static final ObjectMapper MAPPER =
            new ObjectMapper();

    private final ClassroomLockService service =
            new ClassroomLockService();

    private final LoginSessionRegistry sessions;

    private final Map<String, Socket> connections =
            new HashMap<>();

    public ClassroomLockGateway(LoginSessionRegistry sessions) {
        this.sessions = Objects.requireNonNull(sessions);
    }

    public synchronized Set<String> connectedClientIds() {
        return Set.copyOf(connections.keySet());
    }

    public synchronized void register(
            String clientId, Socket socket) throws IOException {

        Objects.requireNonNull(clientId);
        Objects.requireNonNull(socket);

        Socket previous = connections.put(clientId, socket);

        if (previous != null && previous != socket) {
            closeQuietly(previous);
        }

        var desired = service.synchronize(clientId);

        if (desired.isPresent()) {
            try {
                send(socket, desired.get());
            } catch (IOException exception) {
                unregister(clientId, socket);
                throw exception;
            }
        }
    }

    public synchronized void unregister(
            String clientId, Socket socket) {

        if (connections.remove(clientId, socket)) {
            service.disconnected(clientId);
        }
    }

    public synchronized LockCommand issue(
            LoginSession session,
            Collection<String> selectedIds,
            boolean wholeClass,
            boolean locked,
            String message) {

        requireActiveTeacher(session);

        Set<String> targets = wholeClass
                ? Set.copyOf(connections.keySet())
                : Set.copyOf(selectedIds);

        if (!wholeClass
                && !connections.keySet().containsAll(targets)) {
            throw new IllegalArgumentException(
                    "One or more selected machines are disconnected");
        }

        LockCommand command = service.issue(
                session,
                targets,
                wholeClass,
                locked,
                message);

        for (String clientId : targets) {
            Socket socket = connections.get(clientId);

            if (socket == null) {
                service.disconnected(clientId);
                continue;
            }

            try {
                send(socket, command);
            } catch (IOException exception) {
                unregister(clientId, socket);
                closeQuietly(socket);
            }
        }

        return command;
    }

    public synchronized boolean acceptResult(
            String clientId,
            Socket socket,
            LockCommandResult result) {

        if (connections.get(clientId) != socket) {
            return false;
        }

        return service.acknowledge(clientId, result);
    }

    public Optional<LockProgress> progress(UUID commandId) {
        return service.progress(commandId);
    }

    private void requireActiveTeacher(LoginSession session) {
        if (session == null
                || session.role() != UserRole.TEACHER
                || sessions.find(session.sessionId())
                        .filter(session::equals)
                        .isEmpty()) {

            throw new SecurityException(
                    "An active teacher session is required");
        }
    }

    private static void send(
            Socket socket, LockCommand command)
            throws IOException {

        MessageType type = command.locked()
                ? MessageType.LOCK
                : MessageType.UNLOCK;

        synchronized (socket) {
            TcpFrameCodec.write(
                    socket.getOutputStream(),
                    new ProtocolFrame(
                            type,
                            ProtocolVersion.CURRENT,
                            MAPPER.valueToTree(command)));
        }
    }

    private static void closeQuietly(Socket socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
        }
    }
}