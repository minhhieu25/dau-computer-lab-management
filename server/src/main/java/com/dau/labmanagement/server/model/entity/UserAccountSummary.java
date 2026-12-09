package com.dau.labmanagement.server.model.entity;

import java.time.OffsetDateTime;

/** Non-sensitive account fields shown in the Admin account table. */
public record UserAccountSummary(
        Long userId,
        String username,
        String fullName,
        String role,
        String status,
        OffsetDateTime createdAt) {
}
