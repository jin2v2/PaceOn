package com.isixs.paceon.worker.running;

public final class RetryableInputException extends RuntimeException {
    public RetryableInputException(String status) { super(status); }
    public RetryableInputException(String status, Throwable cause) { super(status, cause); }
}
