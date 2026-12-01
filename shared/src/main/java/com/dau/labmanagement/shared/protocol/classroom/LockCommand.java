package com.dau.labmanagement.shared.protocol.classroom;

import java.util.Objects;
import java.util.UUID;

/**
 * Desired classroom screen state.
 * Sequence numbers are scoped to a Server runtime.
 */
public record LockCommand(
        UUID commandId,
        long sequence,
        boolean locked,
        String message) {

    public LockCommand {
        Objects.requireNonNull(commandId, "commandId");

        if (sequence < 1) {
            throw new IllegalArgumentException(
                    "Sequence must be positive");
        }

        message = message == null ? "" : message.strip();

        if (message.length() > 500) {
            throw new IllegalArgumentException(
                    "Message must not exceed 500 characters");
        }

        if (!locked) {
            message = "";
        }
    }
}