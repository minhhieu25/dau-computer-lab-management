package com.dau.labmanagement.shared.protocol.message;

/** Notifies a Client that its live-view stream is being recorded or recording has stopped. */
public record RecordingStatusMessage(long recordingFileId) {
    public RecordingStatusMessage {
        if (recordingFileId < 1) {
            throw new IllegalArgumentException("Recording file ID must be positive");
        }
    }
}
