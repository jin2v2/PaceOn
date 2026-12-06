package com.isixs.paceon.worker.running;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.junit.jupiter.api.Test;

class EndedWorkerFailurePolicyTest {
    @Test void classifiesPendingInputSeparatelyFromBoundedTransientFailures() {
        assertThat(EndedWorkerFailurePolicy.classify(new RetryableInputException("RETRY_INPUT")))
                .isEqualTo(EndedWorkerFailurePolicy.Kind.INPUT_PENDING);
        assertThat(EndedWorkerFailurePolicy.classify(new RuntimeException(
                new RetryableInputException("RETRY_BINDING"))))
                .isEqualTo(EndedWorkerFailurePolicy.Kind.INPUT_PENDING);
        assertThat(EndedWorkerFailurePolicy.classify(new RetryableInputException("RETRY_MODEL", new IOException())))
                .isEqualTo(EndedWorkerFailurePolicy.Kind.TRANSIENT);
        assertThat(EndedWorkerFailurePolicy.classify(new IOException("draft unavailable")))
                .isEqualTo(EndedWorkerFailurePolicy.Kind.TRANSIENT);
        assertThat(EndedWorkerFailurePolicy.classify(new RetryableInputException("RETRY_ACK")))
                .isEqualTo(EndedWorkerFailurePolicy.Kind.TRANSIENT);
    }

    @Test void keepsStableReasonsWithoutLoggingExceptionMessages() {
        assertThat(EndedWorkerFailurePolicy.reason(new RuntimeException(
                new RetryableInputException("RETRY_STORAGE", new IOException("secret path")))))
                .isEqualTo("RETRY_STORAGE");
        assertThat(EndedWorkerFailurePolicy.reason(new IllegalArgumentException("payload contents")))
                .isEqualTo("INVALID_EVENT");
        assertThat(EndedWorkerFailurePolicy.classify(new IllegalArgumentException("bad wire")))
                .isEqualTo(EndedWorkerFailurePolicy.Kind.INVALID);
    }
}
