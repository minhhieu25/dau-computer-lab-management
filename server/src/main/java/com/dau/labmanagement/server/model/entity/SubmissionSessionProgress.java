package com.dau.labmanagement.server.model.entity;

import java.time.OffsetDateTime;

public record SubmissionSessionProgress(
        Long submissionSessionId,
        String sessionName,
        OffsetDateTime startedAt,
        String status,
        Long targetCount,
        Long submittedCount,
        Long failedCount) {
    @Override
    public String toString() {
        long submitted = submittedCount == null ? 0 : submittedCount;
        long failed = failedCount == null ? 0 : failedCount;
        long total = targetCount == null ? 0 : targetCount;
        long pending = Math.max(0, total - submitted - failed);
        long percent = total == 0 ? 0 : submitted * 100 / total;
        return sessionName + " · " + submitted + "/" + total + " đã nộp · "
                + pending + " chưa xử lý · " + failed + " lỗi · "
                + percent + "% · " + status;
    }
}
