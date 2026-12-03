package com.dau.labmanagement.shared.protocol.message;

/** Client confirmation sent after a file has been completely received and saved. */
public record FileTransferResultMessage(
        String transferId,
        boolean success,
        String message) {
}
