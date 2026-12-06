package com.isixs.paceon.api.aicomment.client;

/** GMS 호출이나 응답 해석에 실패했을 때. 코멘트 생성만 실패하고 리포트 조회는 영향받지 않는다. */
public class GmsCallException extends RuntimeException {

    public GmsCallException(String message) {
        super(message);
    }

    public GmsCallException(String message, Throwable cause) {
        super(message, cause);
    }
}
