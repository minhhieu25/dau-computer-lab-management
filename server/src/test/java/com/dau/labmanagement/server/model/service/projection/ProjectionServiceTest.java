package com.dau.labmanagement.server.model.service.projection;

import com.dau.labmanagement.server.model.entity.UserRole;
import com.dau.labmanagement.server.model.service.LoginSession;
import com.dau.labmanagement.server.model.service.LoginSessionRegistry;
import com.dau.labmanagement.shared.protocol.projection.ProjectionLossReport;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ProjectionServiceTest {

    private LoginSessionRegistry registry;
    private ProjectionService service;
    private LoginSession teacher;

    @BeforeEach
    void setUp() {
        registry = new LoginSessionRegistry();
        service = new ProjectionService(registry);

        teacher = registry.open(
                1, "teacher", "Teacher", UserRole.TEACHER);
    }

    private ProjectionLossReport report(UUID sessionId) {
        return new ProjectionLossReport(
                sessionId, 90, 10, 20, 2, 5, 0.5);
    }

    @Test
    void teacherCanStartProjection() {
        var session = service.start(teacher);

        assertTrue(service.isActive());
        assertEquals(session, service.activeSession().orElseThrow());
    }

    @Test
    void teacherCanStopProjection() {
        var session = service.start(teacher);
        var stopped = service.stop(teacher).orElseThrow();

        assertEquals(session.sessionId(), stopped.sessionId());
        assertFalse(service.isActive());
    }

    @Test
    void rejectsDuplicateStart() {
        service.start(teacher);

        assertThrows(IllegalStateException.class,
                () -> service.start(teacher));
    }

    @Test
    void createsNewSessionAfterRestart() {
        var first = service.start(teacher);

        service.stop(teacher);

        var second = service.start(teacher);

        assertNotEquals(first.sessionId(), second.sessionId());
    }

    @Test
    void adminCannotStartProjection() {
        var admin = registry.open(
                2, "admin", "Admin", UserRole.ADMIN);

        assertThrows(SecurityException.class,
                () -> service.start(admin));
    }

    @Test
    void studentCannotStartProjection() {
        var student = registry.open(
                3, "student", "Student", UserRole.STUDENT);

        assertThrows(SecurityException.class,
                () -> service.start(student));
    }

    @Test
    void rejectsMissingLoginSession() {
        assertThrows(SecurityException.class,
                () -> service.start(null));
    }

    @Test
    void rejectsExpiredLoginSession() {
        registry.close(teacher.sessionId());

        assertThrows(SecurityException.class,
                () -> service.start(teacher));
    }

    @Test
    void anotherTeacherCannotStopProjection() {
        service.start(teacher);

        var anotherTeacher = registry.open(
                4, "teacher2", "Teacher 2", UserRole.TEACHER);

        assertThrows(SecurityException.class,
                () -> service.stop(anotherTeacher));

        assertTrue(service.isActive());
    }

    @Test
    void acceptsCurrentSessionReport() {
        var session = service.start(teacher);

        assertTrue(service.acceptReport(
                "client-1", report(session.sessionId())));

        assertEquals(10.0,
                service.reports().get("client-1").lossPercent(),
                0.001);
    }

    @Test
    void rejectsReportFromAnotherSession() {
        service.start(teacher);

        assertFalse(service.acceptReport(
                "client-1", report(UUID.randomUUID())));
    }

    @Test
    void rejectsReportWithoutActiveProjection() {
        assertFalse(service.acceptReport(
                "client-1", report(UUID.randomUUID())));
    }

    @Test
    void rejectsRegressingCounters() {
        var session = service.start(teacher);

        service.acceptReport(
                "client-1", report(session.sessionId()));

        var stale = new ProjectionLossReport(
                session.sessionId(), 10, 1, 2, 0, 5, 0.5);

        assertFalse(service.acceptReport("client-1", stale));
    }

    @Test
    void storesReportsSeparatelyForEachClient() {
        var session = service.start(teacher);

        service.acceptReport(
                "client-1", report(session.sessionId()));

        service.acceptReport(
                "client-2", report(session.sessionId()));

        assertEquals(2, service.reports().size());
    }

    @Test
    void removesDisconnectedClientReport() {
        var session = service.start(teacher);

        service.acceptReport(
                "client-1", report(session.sessionId()));

        service.disconnected("client-1");

        assertTrue(service.reports().isEmpty());
    }

    @Test
    void ownerLogoutStopsProjection() {
        service.start(teacher);

        assertTrue(service.ownerLoggedOut(
                teacher.sessionId()).isPresent());

        assertFalse(service.isActive());
    }

    @Test
    void unrelatedLogoutDoesNotStopProjection() {
        service.start(teacher);

        assertTrue(service.ownerLoggedOut(
                UUID.randomUUID()).isEmpty());

        assertTrue(service.isActive());
    }

    @Test
    void shutdownClearsProjectionAndReports() {
        var session = service.start(teacher);

        service.acceptReport(
                "client-1", report(session.sessionId()));

        service.shutdown();

        assertFalse(service.isActive());
        assertTrue(service.reports().isEmpty());
    }

    @Test
    void abortStopsOnlyMatchingProjection() {
        var session = service.start(teacher);

        assertTrue(service.abort(UUID.randomUUID()).isEmpty());
        assertTrue(service.isActive());

        assertTrue(service.abort(session.sessionId()).isPresent());
        assertFalse(service.isActive());
    }

    @Test
    void repeatedStopIsSafe() {
        service.start(teacher);
        service.stop(teacher);

        assertTrue(service.stop(teacher).isEmpty());
    }
}
