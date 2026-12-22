package com.bookstore.resilience.policy;

import com.bookstore.exception.classification.ExceptionClassifier;
import com.bookstore.exception.classification.FailureType;
import com.bookstore.resilience.RetryContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.TransientDataAccessResourceException;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("NotificationRetryPolicy")
class NotificationRetryPolicyTest {

    private final ExceptionClassifier classifier = new ExceptionClassifier();
    private final NotificationRetryPolicy policy = new NotificationRetryPolicy();

    @Test
    @DisplayName("retries a lock failure classified as transient")
    void retriesLockFailure() {
        CannotAcquireLockException exception = new CannotAcquireLockException("lock");

        assertThat(classifier.classifyException(exception)).isEqualTo(FailureType.TRANSIENT);
        assertThat(policy.shouldRetry(context(exception))).isTrue();
    }

    @Test
    @DisplayName("does not retry a permanent failure")
    void doesNotRetryPermanentFailure() {
        assertThat(policy.shouldRetry(new RetryContext(
                FailureType.PERMANENT, new IllegalArgumentException("bad")))).isFalse();
    }

    @Test
    @DisplayName("does not retry an unknown failure")
    void doesNotRetryUnknownFailure() {
        assertThat(policy.shouldRetry(new RetryContext(
                FailureType.UNKNOWN, new RuntimeException("unknown")))).isFalse();
    }

    @Test
    @DisplayName("does not retry invalid input")
    void doesNotRetryInvalidInput() {
        IllegalArgumentException exception = new IllegalArgumentException("invalid");

        assertThat(classifier.classifyException(exception)).isEqualTo(FailureType.PERMANENT);
        assertThat(policy.shouldRetry(context(exception))).isFalse();
    }

    @Test
    @DisplayName("does not retry an ambiguous timeout")
    void doesNotRetryTimeout() {
        assertThat(policy.shouldRetry(new RetryContext(
                FailureType.TIMEOUT, new java.util.concurrent.TimeoutException("slow")))).isFalse();
    }

    @Test
    @DisplayName("does not retry an unrelated transient exception")
    void doesNotRetryUnrelatedTransientException() {
        TransientDataAccessResourceException exception =
                new TransientDataAccessResourceException("temporary");

        assertThat(classifier.classifyException(exception)).isEqualTo(FailureType.TRANSIENT);
        assertThat(policy.shouldRetry(context(exception))).isFalse();
    }

    @Test
    @DisplayName("classifies a wrapped lock failure as transient but does not retry it")
    void wrappedLockFailureIsClassifiedTransientButNotRetried() {
        RuntimeException wrapper = new RuntimeException("wrapped");
        wrapper.initCause(new CannotAcquireLockException("lock"));

        FailureType failureType = classifier.classifyException(wrapper);

        assertThat(failureType).isEqualTo(FailureType.TRANSIENT);
        // The policy inspects only the outermost exception, not the cause chain.
        assertThat(policy.shouldRetry(new RetryContext(failureType, wrapper))).isFalse();
    }

    private RetryContext context(Throwable exception) {
        return new RetryContext(classifier.classifyException(exception), exception);
    }
}
