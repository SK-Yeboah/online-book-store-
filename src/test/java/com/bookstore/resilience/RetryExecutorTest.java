package com.bookstore.resilience;

import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("RetryExecutor")
class RetryExecutorTest {

    private static final String ORDERS = "orders";
    private static final String PAYMENTS = "payments";

    private RetryExecutor executor;

    @BeforeEach
    void setUp() {
        RetryRegistry registry = RetryRegistry.ofDefaults();
        registry.retry(ORDERS, config(3, ex -> ex instanceof IllegalStateException));
        registry.retry(PAYMENTS, config(2, ex -> false));
        executor = new RetryExecutor(registry);
    }

    @Test
    @DisplayName("executes a successful operation once and returns its value")
    void executesSuccessfulOperationOnce() {
        AtomicInteger attempts = new AtomicInteger();

        String result = executor.execute(ORDERS, () -> {
            attempts.incrementAndGet();
            return "ok";
        });

        assertThat(result).isEqualTo("ok");
        assertThat(attempts).hasValue(1);
    }

    @Test
    @DisplayName("returns values of different types")
    void returnsDifferentTypes() {
        Integer count = executor.execute(ORDERS, () -> 4);
        Boolean ready = executor.execute(ORDERS, () -> true);

        assertThat(count).isEqualTo(4);
        assertThat(ready).isTrue();
    }

    @Test
    @DisplayName("retries a retryable failure and stops after success")
    void retriesOnceThenSucceeds() {
        AtomicInteger attempts = new AtomicInteger();

        String result = executor.execute(ORDERS, () -> {
            if (attempts.incrementAndGet() == 1) {
                throw new IllegalStateException("temporary");
            }
            return "recovered";
        });

        assertThat(result).isEqualTo("recovered");
        assertThat(attempts).hasValue(2);
    }

    @Test
    @DisplayName("uses three executions when the first two fail and the maximum is three")
    void usesAllAttemptsBeforeSuccess() {
        AtomicInteger attempts = new AtomicInteger();

        executor.execute(ORDERS, () -> {
            int attempt = attempts.incrementAndGet();
            if (attempt < 3) {
                throw new IllegalStateException("temporary");
            }
            return "done";
        });

        assertThat(attempts).hasValue(3);
    }

    @Test
    @DisplayName("propagates the last exception when retries are exhausted")
    void propagatesExceptionAfterExhaustion() {
        AtomicInteger attempts = new AtomicInteger();
        IllegalStateException failure = new IllegalStateException("still down");

        assertThatThrownBy(() -> executor.execute(ORDERS, () -> {
            attempts.incrementAndGet();
            throw failure;
        })).isSameAs(failure);
        assertThat(attempts).hasValue(3);
    }

    @Test
    @DisplayName("does not retry a non-retryable failure")
    void doesNotRetryNonRetryableFailure() {
        AtomicInteger attempts = new AtomicInteger();

        assertThatThrownBy(() -> executor.execute(PAYMENTS, () -> {
            attempts.incrementAndGet();
            throw new IllegalArgumentException("permanent");
        })).isInstanceOf(IllegalArgumentException.class);
        assertThat(attempts).hasValue(1);
    }

    @Test
    @DisplayName("rejects an unknown policy without executing the operation")
    void rejectsUnknownPolicy() {
        AtomicInteger attempts = new AtomicInteger();

        assertThatThrownBy(() -> executor.execute("missing", () -> {
            attempts.incrementAndGet();
            return "unused";
        })).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unknown retry policy missing");
        assertThat(attempts).hasValue(0);
    }

    @Test
    @DisplayName("executes a runnable and isolates attempt counts between calls")
    void executesRunnableWithoutLeakingAttemptCounts() {
        AtomicInteger first = new AtomicInteger();
        executor.executeVoid(ORDERS, () -> {
            if (first.incrementAndGet() < 2) {
                throw new IllegalStateException("temporary");
            }
        });

        AtomicInteger second = new AtomicInteger();
        executor.executeVoid(ORDERS, second::incrementAndGet);

        assertThat(first).hasValue(2);
        assertThat(second).hasValue(1);
    }

    @Test
    @DisplayName("keeps two policies independent")
    void policiesAreIndependent() {
        AtomicInteger orders = new AtomicInteger();
        AtomicInteger payments = new AtomicInteger();

        assertThatThrownBy(() -> executor.executeVoid(ORDERS, () -> {
            orders.incrementAndGet();
            throw new IllegalStateException("temporary");
        })).isInstanceOf(IllegalStateException.class);

        assertThatThrownBy(() -> executor.executeVoid(PAYMENTS, () -> {
            payments.incrementAndGet();
            throw new IllegalStateException("temporary");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(orders).hasValue(3);
        assertThat(payments).hasValue(1);
    }

    private static RetryConfig config(int maxAttempts, java.util.function.Predicate<Throwable> retryOn) {
        return RetryConfig.custom()
                .maxAttempts(maxAttempts)
                .waitDuration(Duration.ZERO)
                .retryOnException(retryOn)
                .build();
    }
}
