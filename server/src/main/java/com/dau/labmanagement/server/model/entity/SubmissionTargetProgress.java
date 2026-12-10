package com.dau.labmanagement.server.model.entity;

import java.util.Locale;

/** Current transfer details for one student in a collection round. */
public record SubmissionTargetProgress(
        long submissionId,
        String studentId,
        String studentName,
        String hostname,
        String ipAddress,
        String status,
        long bytesTransferred,
        long totalBytes,
        long filesCompleted,
        long totalFiles,
        double bytesPerSecond) {

    public double progressFraction() {
        if (totalBytes > 0) {
            return Math.min(1.0, (double) bytesTransferred / totalBytes);
        }
        return totalFiles == 0
                ? 0
                : Math.min(1.0, (double) filesCompleted / totalFiles);
    }

    public String progressText() {
        return String.format(
                Locale.ROOT, "%.0f%% · %d/%d tệp",
                progressFraction() * 100, filesCompleted, totalFiles);
    }

    public String speedText() {
        return bytesPerSecond <= 0
                ? "—"
                : String.format(
                        Locale.ROOT, "%.2f Mbps",
                        bytesPerSecond * 8 / 1_000_000);
    }

    public String etaText() {
        if (progressFraction() >= 1) {
            return "Hoàn tất";
        }
        if (bytesPerSecond <= 0 || totalBytes <= bytesTransferred) {
            return "—";
        }
        long seconds = (long) Math.ceil(
                (totalBytes - bytesTransferred) / bytesPerSecond);
        return seconds + " giây";
    }
}
