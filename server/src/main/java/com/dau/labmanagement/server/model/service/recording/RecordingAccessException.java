package com.dau.labmanagement.server.model.service.recording;

/** Indicates an unavailable or unauthorized recording operation. */
public final class RecordingAccessException extends RuntimeException {

    public enum Reason {
        UNAUTHORIZED,
        NOT_FOUND,
        NOT_READY,
        EXPIRED,
        FILE_MISSING,
        INVALID_PATH,
        UNSUPPORTED_FORMAT
    }

    private final Reason reason;

    public RecordingAccessException(
            Reason reason,
            String message
    ) {
        super(message);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
