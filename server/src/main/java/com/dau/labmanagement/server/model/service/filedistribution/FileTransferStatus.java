package com.dau.labmanagement.server.model.service.filedistribution;

public enum FileTransferStatus {
    WAITING,
    SENDING,
    AWAITING_CONFIRMATION,
    COMPLETED,
    REJECTED,
    FAILED
}
