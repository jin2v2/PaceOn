package com.isixs.paceon.worker.running;

import java.io.IOException;

public final class EndedWorkerFailurePolicy {
    public enum Kind { INPUT_PENDING, TRANSIENT, INVALID }

    private EndedWorkerFailurePolicy() { }

    public static Kind classify(Throwable failure) {
        RetryableInputException retryable = retryableCause(failure);
        if (retryable != null) {
            return switch (String.valueOf(retryable.getMessage())) {
                case "RETRY_BINDING", "RETRY_INPUT", "RETRY_CONTEXT" -> Kind.INPUT_PENDING;
                case "RETRY_STORAGE", "RETRY_MODEL", "RETRY_ACK" -> Kind.TRANSIENT;
                default -> Kind.INVALID;
            };
        }
        return hasCause(failure, IOException.class) ? Kind.TRANSIENT : Kind.INVALID;
    }

    public static String reason(Throwable failure) {
        RetryableInputException retryable = retryableCause(failure);
        if (retryable != null) { return String.valueOf(retryable.getMessage()); }
        if (hasCause(failure, IOException.class)) { return "RETRY_OUTPUT"; }
        return "INVALID_EVENT";
    }

    private static RetryableInputException retryableCause(Throwable failure) {
        Throwable cause = failure;
        while (cause != null) {
            if (cause instanceof RetryableInputException retryable) { return retryable; }
            cause = cause.getCause() == cause ? null : cause.getCause();
        }
        return null;
    }

    private static boolean hasCause(Throwable failure, Class<? extends Throwable> type) {
        Throwable cause = failure;
        while (cause != null) {
            if (type.isInstance(cause)) { return true; }
            cause = cause.getCause() == cause ? null : cause.getCause();
        }
        return false;
    }
}
