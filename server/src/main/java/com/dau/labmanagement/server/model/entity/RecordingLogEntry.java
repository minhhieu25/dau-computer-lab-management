package com.dau.labmanagement.server.model.entity;

import java.time.OffsetDateTime;

/**
 * Audit log entry joined with the acting username and recording file name.
 */
public record RecordingLogEntry(
        Long recordingLogId,
        Long userId,
        Long recordingFileId,
        String action,
        OffsetDateTime createdAt,
        String username,
        String fileName) {
}
