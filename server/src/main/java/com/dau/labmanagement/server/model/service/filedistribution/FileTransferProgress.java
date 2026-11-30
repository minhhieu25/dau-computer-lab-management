package com.dau.labmanagement.server.model.service.filedistribution;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;

public final class FileTransferProgress {

    private final String clientId;
    private final String hostname;
    private final String studentId;
    private final String fileName;
    private final long totalBytes;
    private final LongSupplier nanoTime;
    private volatile long startedAtNanos;
    private volatile boolean started;
    private final AtomicLong bytesSent = new AtomicLong();
    private final AtomicReference<FileTransferStatus> status =
            new AtomicReference<>(FileTransferStatus.WAITING);
    private volatile String message;

    public FileTransferProgress(
            String clientId,
            String hostname,
            String studentId,
            String fileName,
            long totalBytes) {
        this(clientId, hostname, studentId, fileName, totalBytes, System::nanoTime);
    }

    FileTransferProgress(
            String clientId,
            String hostname,
            String studentId,
            String fileName,
            long totalBytes,
            LongSupplier nanoTime) {
        if (totalBytes < 0) {
            throw new IllegalArgumentException("File size cannot be negative");
        }
        this.clientId = Objects.requireNonNull(clientId, "clientId");
        this.hostname = hostname;
        this.studentId = studentId;
        this.fileName = Objects.requireNonNull(fileName, "fileName");
        this.totalBytes = totalBytes;
        this.nanoTime = Objects.requireNonNull(nanoTime, "nanoTime");
    }

    public void startSending() {
        startedAtNanos = nanoTime.getAsLong();
        started = true;
        status.set(FileTransferStatus.SENDING);
    }

    public void recordBytesSent(long count) {
        if (count < 0) {
            throw new IllegalArgumentException("Byte count cannot be negative");
        }
        long current;
        long updated;
        do {
            current = bytesSent.get();
            if (count > totalBytes - current) {
                throw new IllegalArgumentException("Sent bytes exceed the file size");
            }
            updated = current + count;
        } while (!bytesSent.compareAndSet(current, updated));
    }

    public void awaitingConfirmation() {
        status.set(FileTransferStatus.AWAITING_CONFIRMATION);
    }

    public void complete() {
        status.set(FileTransferStatus.COMPLETED);
    }

    public void reject(String reason) {
        message = reason;
        status.set(FileTransferStatus.REJECTED);
    }

    public void fail(String reason) {
        message = reason;
        status.set(FileTransferStatus.FAILED);
    }

    public FileTransferSnapshot snapshot() {
        long sent = bytesSent.get();
        long elapsedNanos = started
                ? Math.max(0, nanoTime.getAsLong() - startedAtNanos)
                : 0;
        double bytesPerSecond = elapsedNanos == 0
                ? 0
                : sent * 1_000_000_000.0 / elapsedNanos;
        double speedMbps = bytesPerSecond * 8 / 1_000_000;
        double percent = totalBytes == 0 ? 100 : sent * 100.0 / totalBytes;
        Long etaSeconds;
        if (sent >= totalBytes) {
            etaSeconds = 0L;
        } else if (bytesPerSecond <= 0) {
            etaSeconds = null;
        } else {
            etaSeconds = (long) Math.ceil((totalBytes - sent) / bytesPerSecond);
        }
        return new FileTransferSnapshot(
                clientId,
                hostname,
                studentId,
                fileName,
                sent,
                totalBytes,
                speedMbps,
                percent,
                etaSeconds,
                status.get(),
                message);
    }
}
