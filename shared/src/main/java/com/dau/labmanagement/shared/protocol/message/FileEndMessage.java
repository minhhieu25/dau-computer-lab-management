package com.dau.labmanagement.shared.protocol.message;

/** Terminator frame and content digest for a raw TCP file body. */
public record FileEndMessage(
        String transferId,
        String sha256) {
}
