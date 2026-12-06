package com.isixs.paceon.api.badge.messaging;

public class InvalidRunReportReadyEventException extends RuntimeException {

    public InvalidRunReportReadyEventException(String message) {
        super(message);
    }

    public InvalidRunReportReadyEventException(String message, Throwable cause) {
        super(message, cause);
    }
}
