package com.bookstore.resilience;

import com.bookstore.exception.classification.FailureType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("RetryContext")
class RetryContextTest {

    @Test
    @DisplayName("preserves the failure type and the original exception")
    void preservesFailureAndException() {
        IllegalStateException exception = new IllegalStateException("down");

        RetryContext context = new RetryContext(FailureType.TIMEOUT, exception);

        assertThat(context.failureType()).isEqualTo(FailureType.TIMEOUT);
        assertThat(context.exception()).isSameAs(exception);
    }

    @Test
    @DisplayName("rejects a null failure type")
    void rejectsNullFailureType() {
        assertThatThrownBy(() -> new RetryContext(null, new IllegalStateException("down")))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("failureType is required");
    }

    @Test
    @DisplayName("rejects a null exception")
    void rejectsNullException() {
        assertThatThrownBy(() -> new RetryContext(FailureType.UNKNOWN, null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("exception is required");
    }
}
