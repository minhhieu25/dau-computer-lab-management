package com.dau.labmanagement.server.model.service.filedistribution;

public record FileTransferSnapshot(
        String clientId,
        String hostname,
        String studentId,
        String fileName,
        long bytesSent,
        long totalBytes,
        double speedMbps,
        double percentComplete,
        Long etaSeconds,
        FileTransferStatus status,
        String message) {
}
