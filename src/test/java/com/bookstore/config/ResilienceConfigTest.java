package com.bookstore.config;

import com.bookstore.exception.classification.ExceptionClassifier;
import com.bookstore.exception.classification.FailureType;
import com.bookstore.resilience.RetryContext;
import com.bookstore.resilience.policy.InventoryRetryPolicy;
import com.bookstore.resilience.policy.NotificationRetryPolicy;
import com.bookstore.resilience.policy.PaymentVerificationRetryPolicy;
import com.bookstore.resilience.policy.RetryPolicy;
import io.github.resilience4j.core.functions.Either;
import io.github.resilience4j.retry.RetryRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("ResilienceConfig")
class ResilienceConfigTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(ResilienceConfig.class);

    @Test
    @DisplayName("registers every configured policy with its attempts and wait duration")
    void registersConfiguredPolicies() {
        runner.withBean(ExceptionClassifier.class, ExceptionClassifier::new)
                .withBean(NotificationRetryPolicy.NAME, RetryPolicy.class, NotificationRetryPolicy::new)
                .withBean("payment-verification", RetryPolicy.class, PaymentVerificationRetryPolicy::new)
                .withBean("inventory-read", RetryPolicy.class, InventoryRetryPolicy::new)
                .withPropertyValues(
                        "bookstore.retry.policies.notification-creation.max-attempts=3",
                        "bookstore.retry.policies.notification-creation.wait-duration=2s",
                        "bookstore.retry.policies.payment-verification.max-attempts=4",
                        "bookstore.retry.policies.payment-verification.wait-duration=3s",
                        "bookstore.retry.policies.inventory-read.max-attempts=3",
                        "bookstore.retry.policies.inventory-read.wait-duration=1s")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    RetryRegistry registry = context.getBean(RetryRegistry.class);
                    assertThat(registry.getAllRetries())
                            .extracting(io.github.resilience4j.retry.Retry::getName)
                            .containsExactlyInAnyOrder(
                                    "notification-creation", "payment-verification", "inventory-read");
                    assertThat(registry.retry("notification-creation").getRetryConfig().getMaxAttempts()).isEqualTo(3);
                    assertThat(waitMillis(registry, "notification-creation")).isEqualTo(2_000);
                    assertThat(registry.retry("payment-verification").getRetryConfig().getMaxAttempts()).isEqualTo(4);
                    assertThat(waitMillis(registry, "payment-verification")).isEqualTo(3_000);
                    assertThat(registry.retry("inventory-read").getRetryConfig().getMaxAttempts()).isEqualTo(3);
                    assertThat(waitMillis(registry, "inventory-read")).isEqualTo(1_000);
                });
    }

    @Test
    @DisplayName("fails fast when a policy bean has no configuration")
    void failsWhenConfigurationIsMissing() {
        runner.withBean(ExceptionClassifier.class, ExceptionClassifier::new)
                .withBean("notification-creation", RetryPolicy.class, NotificationRetryPolicy::new)
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    @DisplayName("fails fast when a configured policy has no implementation")
    void failsWhenImplementationIsMissing() {
        runner.withBean(ExceptionClassifier.class, ExceptionClassifier::new)
                .withBean("notification-creation", RetryPolicy.class, NotificationRetryPolicy::new)
                .withPropertyValues(
                        "bookstore.retry.policies.notification-creation.max-attempts=3",
                        "bookstore.retry.policies.notification-creation.wait-duration=0s",
                        "bookstore.retry.policies.payment-verification.max-attempts=4",
                        "bookstore.retry.policies.payment-verification.wait-duration=0s")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasRootCauseInstanceOf(IllegalStateException.class);
                });
    }

    @Test
    @DisplayName("rejects a maximum attempt count below one")
    void rejectsInvalidAttemptCount() {
        runner.withBean(ExceptionClassifier.class, ExceptionClassifier::new)
                .withBean("notification-creation", RetryPolicy.class, NotificationRetryPolicy::new)
                .withPropertyValues(
                        "bookstore.retry.policies.notification-creation.max-attempts=0",
                        "bookstore.retry.policies.notification-creation.wait-duration=1s")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    @DisplayName("rejects a negative wait duration")
    void rejectsNegativeWaitDuration() {
        runner.withBean(ExceptionClassifier.class, ExceptionClassifier::new)
                .withBean("notification-creation", RetryPolicy.class, NotificationRetryPolicy::new)
                .withPropertyValues(
                        "bookstore.retry.policies.notification-creation.max-attempts=3",
                        "bookstore.retry.policies.notification-creation.wait-duration=-1s")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    @DisplayName("asks the classifier and the matching policy when an operation fails")
    void delegatesFailureToClassifierAndPolicy() {
        ExceptionClassifier classifier = mock(ExceptionClassifier.class);
        RetryPolicy policy = mock(RetryPolicy.class);
        when(classifier.classifyException(any())).thenReturn(FailureType.TRANSIENT);
        when(policy.shouldRetry(any(RetryContext.class))).thenReturn(true);

        runner.withBean(ExceptionClassifier.class, () -> classifier)
                .withBean("notification-creation", RetryPolicy.class, () -> policy)
                .withPropertyValues(
                        "bookstore.retry.policies.notification-creation.max-attempts=2",
                        "bookstore.retry.policies.notification-creation.wait-duration=0s")
                .run(context -> {
                    RetryRegistry registry = context.getBean(RetryRegistry.class);
                    AtomicInteger attempts = new AtomicInteger();
                    org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                            registry.retry("notification-creation").executeSupplier(() -> {
                                attempts.incrementAndGet();
                                throw new IllegalStateException("temporary");
                            })).isInstanceOf(IllegalStateException.class);

                    assertThat(attempts).hasValue(2);
                    verify(classifier, org.mockito.Mockito.atLeastOnce()).classifyException(any());
                    verify(policy, org.mockito.Mockito.atLeastOnce()).shouldRetry(any(RetryContext.class));
                });
    }

    private static long waitMillis(RetryRegistry registry, String name) {
        return registry.retry(name).getRetryConfig().getIntervalBiFunction()
                .apply(1, Either.left(new IllegalStateException("interval")));
    }
}
