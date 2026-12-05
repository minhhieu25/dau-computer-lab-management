package com.dau.labmanagement.server.model.service.recording;

import com.dau.labmanagement.server.model.entity.RecordingFileRow;
import com.dau.labmanagement.server.model.entity.RecordingFileStatus;

import java.time.Duration;
import java.time.OffsetDateTime;

/**
 * Recording information exposed to the teacher library.
 * Internal server storage paths are intentionally excluded.
 */
public record TeacherRecordingMetadata(
        long recordingFileId,
        long studentSessionId,
        String fileName,
        OffsetDateTime startedAt,
        OffsetDateTime endedAt,
        Long fileSizeBytes,
        RecordingFileStatus status,
        OffsetDateTime expiresAt
) {

    public static TeacherRecordingMetadata fromRow(
            RecordingFileRow row
    ) {
        return new TeacherRecordingMetadata(
                row.recordingFileId(),
                row.studentSessionId(),
                row.fileName(),
                row.startedAt(),
                row.endedAt(),
                row.fileSizeBytes(),
                RecordingFileStatus.fromDb(row.status()),
                row.expiresAt());
    }

    /** Returns the recorded duration, or zero if not completed. */
    public Duration duration() {

        if (startedAt == null || endedAt == null
                || endedAt.isBefore(startedAt)) {
            return Duration.ZERO;
        }

        return Duration.between(startedAt, endedAt);
    }

    /** Returns whether the recording is eligible for playback. */
    public boolean isPlayableAt(OffsetDateTime now) {
        return status == RecordingFileStatus.STORED
                && expiresAt != null
                && expiresAt.isAfter(now);
    }
}
