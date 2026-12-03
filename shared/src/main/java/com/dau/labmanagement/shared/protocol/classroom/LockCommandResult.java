package com.dau.labmanagement.shared.protocol.classroom;

import java.util.Objects;
import java.util.UUID;

public record LockCommandResult(
        UUID commandId,
        long sequence,
        boolean success,
        boolean locked,
        String detail) {

    public LockCommandResult {
        Objects.requireNonNull(commandId, "commandId");

        if (sequence < 1) {
            throw new IllegalArgumentException(
                    "Sequence must be positive");
        }

        detail = detail == null ? "" : detail;
    }
}