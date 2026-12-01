package com.dau.labmanagement.server.model.service.classroom;

import com.dau.labmanagement.server.model.entity.UserRole;
import com.dau.labmanagement.server.model.service.LoginSession;
import com.dau.labmanagement.shared.protocol.classroom.LockCommand;
import com.dau.labmanagement.shared.protocol.classroom.LockCommandResult;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ClassroomLockServiceTest {

    private final ClassroomLockService service =
            new ClassroomLockService();

    private LoginSession session(UserRole role) {
        return new LoginSession(
                UUID.randomUUID(),
                1L,
                "test",
                "Test User",
                role,
                OffsetDateTime.now());
    }

    private LockCommand issue(
            boolean wholeClass, boolean locked, String... ids) {

        return service.issue(
                session(UserRole.TEACHER),
                List.of(ids),
                wholeClass,
                locked,
                "Please pay attention");
    }

    private LockCommandResult result(LockCommand command) {
        return new LockCommandResult(
                command.commandId(),
                command.sequence(),
                true,
                command.locked(),
                "Applied");
    }

    @Test
    void commandsHaveUniqueIdsAndIncreasingSequences() {
        var first = issue(false, true, "A");
        var second = issue(false, false, "A");

        assertNotEquals(first.commandId(), second.commandId());
        assertTrue(second.sequence() > first.sequence());
    }

    @Test
    void selectedMachinesOnly() {
        var command = issue(false, true, "A");

        assertEquals(command,
                service.desiredFor("A").orElseThrow());

        assertTrue(service.desiredFor("B").isEmpty());
    }

    @Test
    void wholeClassIncludesLateMachine() {
        var command = issue(true, true, "A");

        assertEquals(command,
                service.synchronize("B").orElseThrow());

        assertEquals(2,
                service.progress(command.commandId())
                        .orElseThrow().total());
    }

    @Test
    void selectedMachineCanOverrideWholeClass() {
        issue(true, true, "A", "B");
        issue(false, false, "A");

        assertFalse(service.desiredFor("A")
                .orElseThrow().locked());

        assertTrue(service.desiredFor("B")
                .orElseThrow().locked());
    }

    @Test
    void wholeClassUnlockClearsPreviousOverrides() {
        issue(false, true, "A");
        issue(true, false, "A", "B");

        assertFalse(service.desiredFor("A")
                .orElseThrow().locked());

        assertFalse(service.desiredFor("late")
                .orElseThrow().locked());
    }

    @Test
    void aggregatesProgress() {
        var command = issue(false, true, "A", "B");

        assertTrue(service.acknowledge("A", result(command)));

        var progress = service.progress(command.commandId())
                .orElseThrow();

        assertEquals(2, progress.total());
        assertEquals(1, progress.applied());
        assertEquals(1, progress.pending());
        assertEquals(50.0, progress.completionPercent());
    }

    @Test
    void duplicateResultIsIgnored() {
        var command = issue(false, true, "A");

        assertTrue(service.acknowledge("A", result(command)));
        assertFalse(service.acknowledge("A", result(command)));
    }

    @Test
    void unrelatedMachineCannotAcknowledge() {
        var command = issue(false, true, "A");

        assertFalse(service.acknowledge("B", result(command)));
    }

    @Test
    void staleResultIsIgnored() {
        var old = issue(false, true, "A");
        issue(false, false, "A");

        assertFalse(service.acknowledge("A", result(old)));

        assertEquals(LockTargetStatus.SUPERSEDED,
                service.progress(old.commandId())
                        .orElseThrow().targets().get("A"));
    }

    @Test
    void disconnectedMachineCanSynchronizeAgain() {
        var command = issue(false, true, "A");

        service.disconnected("A");

        assertEquals(LockTargetStatus.DISCONNECTED,
                service.progress(command.commandId())
                        .orElseThrow().targets().get("A"));

        assertEquals(command,
                service.synchronize("A").orElseThrow());

        assertTrue(service.acknowledge("A", result(command)));
    }

    @Test
    void wrongAppliedStateIsFailure() {
        var command = issue(false, true, "A");

        var wrong = new LockCommandResult(
                command.commandId(),
                command.sequence(),
                true,
                false,
                "Wrong state");

        assertTrue(service.acknowledge("A", wrong));

        assertEquals(LockTargetStatus.FAILED,
                service.progress(command.commandId())
                        .orElseThrow().targets().get("A"));
    }

    @Test
    void adminCannotIssueCommand() {
        assertThrows(SecurityException.class, () ->
                service.issue(
                        session(UserRole.ADMIN),
                        List.of("A"),
                        false,
                        true,
                        "Test"));
    }

    @Test
    void studentCannotIssueCommand() {
        assertThrows(SecurityException.class, () ->
                service.issue(
                        session(UserRole.STUDENT),
                        List.of("A"),
                        false,
                        true,
                        "Test"));
    }

    @Test
    void unauthenticatedCommandIsDenied() {
        assertThrows(SecurityException.class, () ->
                service.issue(
                        null, List.of("A"),
                        false, true, "Test"));
    }

    @Test
    void emptySelectionIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> issue(false, true));
    }

    @Test
    void pendingCommandTimesOut() {
        MutableClock clock = new MutableClock();

        ClassroomLockService timed =
                new ClassroomLockService(clock);

        var command = timed.issue(
                session(UserRole.TEACHER),
                List.of("A"),
                false,
                true,
                "Test");

        clock.now = clock.now.plusSeconds(11);

        assertEquals(LockTargetStatus.TIMED_OUT,
                timed.progress(command.commandId())
                        .orElseThrow().targets().get("A"));
    }

    private static final class MutableClock extends Clock {

        private Instant now = Instant.EPOCH;

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return Clock.fixed(now, zone);
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}