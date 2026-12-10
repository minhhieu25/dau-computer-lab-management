package com.dau.labmanagement.server.model.entity;

/** Persistent identity and completed-file totals for one collection target. */
public record SubmissionTargetRow(
        Long submissionId,
        String studentId,
        String studentName,
        String hostname,
        String ipAddress,
        String status,
        Long filesStored,
        Long bytesStored) {
}
