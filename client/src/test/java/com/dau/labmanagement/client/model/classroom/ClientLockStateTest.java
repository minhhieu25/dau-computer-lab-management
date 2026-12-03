package com.dau.labmanagement.client.model.classroom;

import com.dau.labmanagement.shared.protocol.classroom.LockCommand;

import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ClientLockStateTest {

    private final AtomicInteger applications =
            new AtomicInteger();

    private final ClientLockState state =
            new ClientLockState(
                    (locked, message) ->
                            applications.incrementAndGet());

    private LockCommand command(long sequence, boolean locked) {
        return new LockCommand(
                UUID.randomUUID(),
                sequence,
                locked,
                "Test message");
    }

    @Test
    void lockCommandUpdatesState() {
        assertTrue(state.apply(command(1, true)).success());
        assertTrue(state.isLocked());
    }

    @Test
    void unlockCommandUpdatesState() {
        state.apply(command(1, true));
        state.apply(command(2, false));

        assertFalse(state.isLocked());
    }

    @Test
    void duplicateCommandDoesNotReapplyOverlay() {
        var command = command(1, true);

        var first = state.apply(command);
        var second = state.apply(command);

        assertEquals(first, second);
        assertEquals(1, applications.get());
    }

    @Test
    void staleCommandIsRejected() {
        state.apply(command(2, false));

        assertFalse(state.apply(command(1, true)).success());
        assertFalse(state.isLocked());
        assertEquals(1, applications.get());
    }

    @Test
    void conflictingSequenceIsRejected() {
        state.apply(command(1, true));

        assertFalse(state.apply(command(1, false)).success());
        assertTrue(state.isLocked());
    }

    @Test
    void reusedCommandIdIsRejected() {
        var first = command(1, true);
        state.apply(first);

        var conflicting = new LockCommand(
                first.commandId(), 2, false, "");

        assertFalse(state.apply(conflicting).success());
        assertTrue(state.isLocked());
    }

    @Test
    void failSafeUnlocksScreen() {
        state.apply(command(1, true));

        state.failSafe();

        assertFalse(state.isLocked());
        assertEquals(2, applications.get());
    }

    @Test
    void newConnectionAcceptsNewSequence() {
        state.apply(command(100, true));

        state.failSafe();

        assertTrue(state.apply(command(1, true)).success());
        assertTrue(state.isLocked());
    }

    @Test
    void overlayFailureReturnsFailedResult() {
        ClientLockState failing = new ClientLockState(
                (locked, message) -> {
                    throw new IllegalStateException("Test failure");
                });

        assertFalse(failing.apply(command(1, true)).success());
        assertFalse(failing.isLocked());
    }

    @Test
    void invalidCommandSequenceIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> command(0, true));
    }
}