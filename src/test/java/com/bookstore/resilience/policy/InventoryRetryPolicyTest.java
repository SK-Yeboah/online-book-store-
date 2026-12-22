package com.bookstore.resilience.policy;

import com.bookstore.exception.classification.FailureType;
import com.bookstore.resilience.RetryContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Inventory read retry policy")
class InventoryRetryPolicyTest {

    private final InventoryRetryPolicy policy = new InventoryRetryPolicy();

    @ParameterizedTest
    @EnumSource(value = FailureType.class, names = {"TRANSIENT", "TIMEOUT", "CONNECTION_ERROR"})
    @DisplayName("retries transient, timeout, and connection failures")
    void retriesRecoverableReads(FailureType failureType) {
        assertThat(policy.shouldRetry(context(failureType))).isTrue();
    }

    @ParameterizedTest
    @EnumSource(value = FailureType.class, names = {"PERMANENT", "UNKNOWN"})
    @DisplayName("does not retry permanent or unknown failures")
    void doesNotRetryTerminalFailures(FailureType failureType) {
        assertThat(policy.shouldRetry(context(failureType))).isFalse();
    }

    @ParameterizedTest
    @EnumSource(value = FailureType.class, names = {"SERVER_ERROR", "CLIENT_ERROR"})
    @DisplayName("does not retry classifications outside an inventory read")
    void rejectsUnsupportedClassifications(FailureType failureType) {
        assertThat(policy.shouldRetry(context(failureType))).isFalse();
    }

    private static RetryContext context(FailureType failureType) {
        return new RetryContext(failureType, new IllegalStateException(failureType.name()));
    }
}
