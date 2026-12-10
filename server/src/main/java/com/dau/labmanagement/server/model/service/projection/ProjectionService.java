package com.dau.labmanagement.server.model.service.projection;

import com.dau.labmanagement.server.model.entity.UserRole;
import com.dau.labmanagement.server.model.service.LoginSession;
import com.dau.labmanagement.server.model.service.LoginSessionRegistry;
import com.dau.labmanagement.shared.protocol.VideoQuality;
import com.dau.labmanagement.shared.protocol.projection.*;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Manages the active classroom projection session. */
public final class ProjectionService {

    private final LoginSessionRegistry loginSessions;

    private ProjectionStartMessage activeSession;
    private UUID ownerSessionId;

    private final Map<String, ProjectionLossReport> reports =
            new HashMap<>();

    public ProjectionService(LoginSessionRegistry loginSessions) {
        this.loginSessions = Objects.requireNonNull(loginSessions);
    }

    /** Starts a new projection owned by an authenticated teacher. */
    public synchronized ProjectionStartMessage start(
            LoginSession teacher
    ) {
        return start(teacher, VideoQuality.P480);
    }

    public synchronized ProjectionStartMessage start(
            LoginSession teacher,
            VideoQuality quality
    ) {
        requireTeacher(teacher);
        Objects.requireNonNull(quality, "quality");

        if (activeSession != null) {
            throw new IllegalStateException(
                    "A projection session is already active");
        }

        activeSession = ProjectionStartMessage.create(
                UUID.randomUUID(), quality);

        ownerSessionId = teacher.sessionId();

        reports.clear();

        return activeSession;
    }

    /** Stops the projection owned by the current teacher. */
    public synchronized Optional<ProjectionStopMessage> stop(
            LoginSession teacher
    ) {
        requireTeacher(teacher);

        if (activeSession == null) {
            return Optional.empty();
        }

        if (!teacher.sessionId().equals(ownerSessionId)) {
            throw new SecurityException(
                    "Only the projection owner may stop this session");
        }

        return stopInternal();
    }

    /** Stops projection when its owner logs out. */
    public synchronized Optional<ProjectionStopMessage> ownerLoggedOut(
            UUID loginSessionId
    ) {
        if (activeSession == null
                || !Objects.equals(ownerSessionId, loginSessionId)) {
            return Optional.empty();
        }

        return stopInternal();
    }

    /** Stops the specified session after a transport failure. */
    public synchronized Optional<ProjectionStopMessage> abort(
            UUID projectionSessionId
    ) {
        if (activeSession == null
                || !activeSession.sessionId().equals(projectionSessionId)) {
            return Optional.empty();
        }

        return stopInternal();
    }

    /** Releases the active projection during shutdown. */
    public synchronized Optional<ProjectionStopMessage> shutdown() {
        return stopInternal();
    }

    private Optional<ProjectionStopMessage> stopInternal() {
        if (activeSession == null) {
            return Optional.empty();
        }

        var message = new ProjectionStopMessage(
                activeSession.sessionId());

        activeSession = null;
        ownerSessionId = null;
        reports.clear();

        return Optional.of(message);
    }

    /** Returns the active session for newly connected clients. */
    public synchronized Optional<ProjectionStartMessage> activeSession() {
        return Optional.ofNullable(activeSession);
    }

    /** Accepts statistics belonging to the current projection. */
    public synchronized boolean acceptReport(
            String clientId,
            ProjectionLossReport report
    ) {
        Objects.requireNonNull(clientId);
        Objects.requireNonNull(report);

        if (clientId.isBlank()
                || activeSession == null
                || !activeSession.sessionId().equals(report.sessionId())) {
            return false;
        }

        ProjectionLossReport previous = reports.get(clientId);

        if (previous != null
                && (report.receivedPackets() < previous.receivedPackets()
                || report.lostPackets() < previous.lostPackets()
                || report.completedFrames() < previous.completedFrames()
                || report.droppedFrames() < previous.droppedFrames())) {
            return false;
        }

        reports.put(clientId, report);

        return true;
    }

    /** Removes statistics for a disconnected client. */
    public synchronized void disconnected(String clientId) {
        reports.remove(clientId);
    }

    /** Returns an immutable snapshot of client statistics. */
    public synchronized Map<String, ProjectionLossReport> reports() {
        return Map.copyOf(reports);
    }

    public synchronized boolean isActive() {
        return activeSession != null;
    }

    private void requireTeacher(LoginSession teacher) {
        if (teacher == null
                || teacher.role() != UserRole.TEACHER
                || loginSessions.find(teacher.sessionId())
                        .filter(teacher::equals).isEmpty()) {
            throw new SecurityException(
                    "An active teacher session is required");
        }
    }
}
