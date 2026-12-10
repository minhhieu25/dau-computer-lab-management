package com.dau.labmanagement.shared.protocol.message;

/** Transfer progress reported by a Client during a collection round. */
public record CollectionProgressMessage(
        long collectionSessionId,
        long bytesTransferred,
        long totalBytes,
        int filesCompleted,
        int totalFiles) {

    public CollectionProgressMessage {
        if (collectionSessionId < 1
                || bytesTransferred < 0
                || totalBytes < 0
                || bytesTransferred > totalBytes
                || filesCompleted < 0
                || totalFiles < 1
                || filesCompleted > totalFiles) {
            throw new IllegalArgumentException("Invalid collection progress");
        }
    }
}
