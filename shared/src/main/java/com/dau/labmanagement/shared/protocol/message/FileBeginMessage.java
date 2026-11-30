package com.dau.labmanagement.shared.protocol.message;

/** Metadata frame that starts a bounded raw TCP file body. */
public record FileBeginMessage(
        String transferId,
        String fileName,
        long fileSizeBytes) {
}
