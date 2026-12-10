package com.dau.labmanagement.client.model.classroom;

import com.dau.labmanagement.shared.protocol.classroom.LockCommand;
import com.dau.labmanagement.shared.protocol.classroom.LockCommandResult;

import java.util.Objects;
import java.util.function.BiConsumer;

/**
 * Applies application-level classroom screen state.
 * Duplicate and stale commands never reapply the overlay.
 */
public final class ClientLockState {

    private final BiConsumer<Boolean, String> overlay;

    private LockCommand lastCommand;
    private LockCommandResult lastResult;

    private boolean locked;

    public ClientLockState(
            BiConsumer<Boolean, String> overlay) {
        this.overlay = Objects.requireNonNull(overlay);
    }

    public synchronized LockCommandResult apply(
            LockCommand command) {

        Objects.requireNonNull(command);

        if (lastCommand != null) {
            if (lastCommand.equals(command)) {
                return lastResult;
            }

            if (command.sequence() <= lastCommand.sequence()
                    || command.commandId()
                            .equals(lastCommand.commandId())) {

                return new LockCommandResult(
                        command.commandId(),
                        command.sequence(),
                        false,
                        locked,
                        "Stale or conflicting command");
            }
        }

        LockCommandResult result;

        try {
            overlay.accept(
                    command.locked(), command.message());

            locked = command.locked();

            result = new LockCommandResult(
                    command.commandId(),
                    command.sequence(),
                    true,
                    locked,
                    "Applied");

        } catch (RuntimeException exception) {

            result = new LockCommandResult(
                    command.commandId(),
                    command.sequence(),
                    false,
                    locked,
                    exception.getMessage() == null
                            ? "Could not apply classroom lock"
                            : "Could not apply classroom lock: "
                                    + exception.getMessage());
        }

        lastCommand = command;
        lastResult = result;

        return result;
    }

    public synchronized boolean isLocked() {
        return locked;
    }

    /**
     * Clears the application overlay on connection loss.
     * A new connection starts a new command sequence.
     */
    public synchronized void failSafe() {
        overlay.accept(false, "");

        locked = false;
        lastCommand = null;
        lastResult = null;
    }
}