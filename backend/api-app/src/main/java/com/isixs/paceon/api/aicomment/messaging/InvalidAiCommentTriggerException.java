package com.isixs.paceon.api.aicomment.messaging;

/** 계약을 벗어난 이벤트. 다시 받아도 결과가 같으므로 재시도하지 않는다. */
public class InvalidAiCommentTriggerException extends RuntimeException {

    public InvalidAiCommentTriggerException(String message) {
        super(message);
    }

    public InvalidAiCommentTriggerException(String message, Throwable cause) {
        super(message, cause);
    }
}
