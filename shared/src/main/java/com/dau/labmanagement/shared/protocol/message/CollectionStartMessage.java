package com.dau.labmanagement.shared.protocol.message;

/** Server command that starts pulling one student's submission for a collection round. */
public record CollectionStartMessage(long submissionSessionId) {
    public CollectionStartMessage {
        if (submissionSessionId < 1) {
            throw new IllegalArgumentException("Submission session ID must be positive");
        }
    }
}
