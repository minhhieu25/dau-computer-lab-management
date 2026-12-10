package com.dau.labmanagement.server.network.tcp;

import com.dau.labmanagement.server.model.service.LoginSession;
import com.dau.labmanagement.server.model.service.LoginSessionRegistry;
import com.dau.labmanagement.server.model.service.projection.*;
import com.dau.labmanagement.shared.protocol.*;
import com.dau.labmanagement.shared.protocol.VideoQuality;
import com.dau.labmanagement.shared.protocol.codec.TcpFrameCodec;
import com.dau.labmanagement.shared.protocol.projection.*;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.AWTException;
import java.io.IOException;
import java.net.NetworkInterface;
import java.net.Socket;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Bridges projection sessions with connected classroom clients. */
public final class ProjectionGateway implements AutoCloseable {

    private static final Logger LOG =
            LoggerFactory.getLogger(ProjectionGateway.class);

    private static final ObjectMapper MAPPER =
            new ObjectMapper();

    private final ProjectionService service;

    private final Map<String, Socket> clients =
            new HashMap<>();

    private ProjectionStream stream;
    private boolean closed;

    public ProjectionGateway(LoginSessionRegistry loginSessions) {
        service = new ProjectionService(loginSessions);
    }

    public synchronized void register(
            String clientId, Socket socket
    ) throws IOException {

        if (closed) {
            throw new IOException("Projection gateway is closed");
        }

        Socket previous = clients.put(clientId, socket);

        if (previous != null && previous != socket) {
            closeSocket(previous);
            service.disconnected(clientId);
        }

        try {
            var active = service.activeSession();

            if (active.isPresent()) {
                send(socket, MessageType.PROJ_START, active.get());
            }

        } catch (IOException exception) {
            unregister(clientId, socket);
            throw exception;
        }
    }

    public synchronized void unregister(
            String clientId, Socket socket
    ) {
        if (clients.remove(clientId, socket)) {
            service.disconnected(clientId);
        }
    }

    public synchronized Set<String> connectedClientIds() {
        return Set.copyOf(clients.keySet());
    }

    public synchronized ProjectionStartMessage start(
            LoginSession teacher
    ) throws IOException, AWTException {
        return start(teacher, VideoQuality.P480);
    }

    public synchronized ProjectionStartMessage start(
            LoginSession teacher,
            VideoQuality quality
    ) throws IOException, AWTException {

        if (closed) {
            throw new IllegalStateException("Projection gateway is closed");
        }

        ProjectionStartMessage session = service.start(teacher, quality);

        try {
            NetworkInterface networkInterface =
                    resolveNetworkInterface();

            stream = new ProjectionStream(
                    session,
                    networkInterface,
                    exception -> onStreamFailure(
                            session.sessionId(), exception));

            broadcast(MessageType.PROJ_START, session);

            stream.start();

            LOG.info("Projection started: {}", session.sessionId());

            return session;

        } catch (IOException | AWTException | RuntimeException exception) {

            service.abort(session.sessionId())
                    .ifPresent(this::finishProjection);

            throw exception;
        }
    }

    public synchronized void stop(LoginSession teacher) {
        service.stop(teacher)
                .ifPresent(this::finishProjection);
    }

    public synchronized void ownerLoggedOut(UUID loginSessionId) {
        service.ownerLoggedOut(loginSessionId)
                .ifPresent(this::finishProjection);
    }

    private synchronized void onStreamFailure(
            UUID sessionId, Exception exception
    ) {
        LOG.error("Projection stream failed: {}", sessionId, exception);

        service.abort(sessionId)
                .ifPresent(this::finishProjection);
    }

    private void finishProjection(ProjectionStopMessage message) {

        ProjectionStream previous = stream;
        stream = null;

        if (previous != null) {
            previous.close();
        }

        broadcast(MessageType.PROJ_STOP, message);

        LOG.info("Projection stopped: {}", message.sessionId());
    }

    public synchronized boolean acceptReport(
            String clientId,
            Socket socket,
            ProjectionLossReport report
    ) {
        if (clients.get(clientId) != socket) {
            return false;
        }

        return service.acceptReport(clientId, report);
    }

    public synchronized Map<String, ProjectionLossReport> reports() {
        return service.reports();
    }

    public synchronized Optional<ProjectionStartMessage> activeSession() {
        return service.activeSession();
    }

    public synchronized boolean isActive() {
        return service.isActive();
    }

    public synchronized Optional<ProjectionMulticastSender.Statistics>
            statistics() {

        return stream == null
                ? Optional.empty()
                : Optional.of(stream.statistics());
    }

    private NetworkInterface resolveNetworkInterface()
            throws IOException {

        if (clients.isEmpty()) {
            throw new IOException(
                    "No connected clients available for projection");
        }

        NetworkInterface selected = null;

        for (Socket socket : clients.values()) {

            NetworkInterface candidate =
                    NetworkInterface.getByInetAddress(
                            socket.getLocalAddress());

            if (candidate == null
                    || !candidate.isUp()
                    || !candidate.supportsMulticast()) {
                throw new IOException(
                        "Connected network does not support multicast");
            }

            if (selected == null) {
                selected = candidate;

            } else if (!selected.equals(candidate)) {
                throw new IOException(
                        "Clients are connected through different interfaces");
            }
        }

        return selected;
    }

    private void broadcast(MessageType type, Object payload) {

        for (var entry : Map.copyOf(clients).entrySet()) {

            try {
                send(entry.getValue(), type, payload);

            } catch (IOException exception) {

                LOG.warn("Projection command failed for {}",
                        entry.getKey(), exception);

                unregister(entry.getKey(), entry.getValue());

                closeSocket(entry.getValue());
            }
        }
    }

    private static void send(
            Socket socket,
            MessageType type,
            Object payload
    ) throws IOException {

        synchronized (socket) {
            TcpFrameCodec.write(
                    socket.getOutputStream(),
                    new ProtocolFrame(
                            type,
                            ProtocolVersion.CURRENT,
                            MAPPER.valueToTree(payload)));
        }
    }

    private static void closeSocket(Socket socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
            // Socket is no longer usable.
        }
    }

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }

        closed = true;

        service.shutdown()
                .ifPresent(this::finishProjection);

        clients.clear();
    }
}
