package com.bookstore.integration;

import com.bookstore.event.UserRegisteredEvent;
import com.bookstore.repository.UserRepository;
import com.bookstore.service.NotificationService;
import com.bookstore.service.WelcomeNotificationAttempt;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.aop.interceptor.AsyncExecutionAspectSupport;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.scheduling.annotation.AsyncAnnotationAdvisor;
import org.springframework.scheduling.annotation.AsyncAnnotationBeanPostProcessor;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

@TestPropertySource(properties = {
        "bookstore.retry.policies.notification-creation.max-attempts=3",
        "bookstore.retry.policies.notification-creation.wait-duration=0s",
        "bookstore.retry.policies.payment-verification.wait-duration=0s",
        "bookstore.retry.policies.inventory-read.wait-duration=0s"
})
@org.springframework.context.annotation.Import(NotificationRetryIntegrationTest.RetryFailureConfiguration.class)
@DisplayName("Welcome notification retry")
class NotificationRetryIntegrationTest extends AbstractNotificationMySqlTest {

    @Autowired
    private RetryFailureConfiguration.AttemptProbe attempts;

    @Autowired
    private RetryFailureConfiguration.AsyncFailureCapture asyncFailures;

    @Autowired
    private AsyncAnnotationBeanPostProcessor asyncAnnotationProcessor;

    @Autowired
    private ApplicationEventPublisher eventPublisher;

    @Autowired
    private UserRepository userRepository;

    @BeforeEach
    void resetFailureInjection() {
        attempts.reset();
        asyncFailures.reset();
        // @EnableAsync captures the exception-handler supplier when the advisor is built.
        // Replacing the processor's supplier afterwards does not reach that advisor.
        AsyncAnnotationAdvisor advisor = (AsyncAnnotationAdvisor)
                ReflectionTestUtils.getField(asyncAnnotationProcessor, "advisor");
        ((AsyncExecutionAspectSupport) advisor.getAdvice()).setExceptionHandler(
                (throwable, method, params) -> asyncFailures.record(throwable));
    }

    @Test
    @DisplayName("persists the customer, cart, and one welcome notification after commit")
    void successfulRegistrationCreatesOneWelcomeNotification() throws Exception {
        attempts.expectCalls(1);
        AuthenticatedUser user = registerAndLogin("wa");

        assertThat(attempts.awaitCompletion()).isTrue();
        assertThat(notificationCount(user)).isEqualTo(1);
        assertThat(cartCount(user)).isEqualTo(1);
        assertThat(attempts.threadName()).startsWith("notificationExecutor");
        assertThat(attempts.threadName()).isNotEqualTo(Thread.currentThread().getName());
    }

    @Test
    @DisplayName("recovers after two lock failures and stores one notification")
    void temporaryLockFailureRecoversOnTheThirdAttempt() throws Exception {
        attempts.failTimes = 2;
        attempts.failure = new CannotAcquireLockException("lock");
        attempts.expectCalls(3);
        AuthenticatedUser user = registerAndLogin("wb");

        assertThat(attempts.awaitCompletion()).isTrue();
        assertThat(attempts.calls()).isEqualTo(3);
        assertThat(notificationCount(user)).isEqualTo(1);
        assertThat(cartCount(user)).isEqualTo(1);
        assertThat(userRepository.findById(user.user().getId())).isPresent();
    }

    @Test
    @DisplayName("keeps the registration when every retryable notification attempt fails")
    void retryExhaustionDoesNotRollBackRegistration() throws Exception {
        attempts.failTimes = 10;
        attempts.failure = new CannotAcquireLockException("lock");
        attempts.expectCalls(3);
        AuthenticatedUser user = registerAndLogin("wc");

        assertThat(attempts.awaitCompletion()).isTrue();
        assertThat(asyncFailures.awaitError()).isTrue();
        assertThat(attempts.calls()).isEqualTo(3);
        assertThat(notificationCount(user)).isZero();
        assertThat(cartCount(user)).isEqualTo(1);
        assertThat(asyncFailures.errors).isNotEmpty();
        assertThat(asyncFailures.errors.get(0))
                .isInstanceOf(CannotAcquireLockException.class);
    }

    @Test
    @DisplayName("does not retry a permanent notification failure")
    void permanentFailureRunsOnce() throws Exception {
        attempts.failTimes = 10;
        attempts.failure = new IllegalArgumentException("permanent");
        attempts.expectCalls(1);
        AuthenticatedUser user = registerAndLogin("wd");

        assertThat(attempts.awaitCompletion()).isTrue();
        assertThat(attempts.calls()).isEqualTo(1);
        assertThat(notificationCount(user)).isZero();
        assertThat(userRepository.findById(user.user().getId())).isPresent();
    }

    @Test
    @DisplayName("rolls back a failed attempt and commits the next one")
    void failedAttemptRollsBackAndNextAttemptCommits() throws Exception {
        attempts.failTimes = 1;
        attempts.failAfterPersist = true;
        attempts.failure = new CannotAcquireLockException("lock");
        attempts.expectCalls(2);
        AuthenticatedUser user = registerAndLogin("we");

        assertThat(attempts.awaitCompletion()).isTrue();
        assertThat(attempts.calls()).isEqualTo(2);
        assertThat(notificationCount(user)).isEqualTo(1);
    }

    @Test
    @DisplayName("does not create a notification when registration rolls back")
    void rolledBackRegistrationDoesNotNotify() throws Exception {
        attempts.expectCalls(1);
        TransactionTemplate transactions = new TransactionTemplate(transactionManager);
        transactions.executeWithoutResult(status -> {
            eventPublisher.publishEvent(new UserRegisteredEvent(9_999_999L));
            status.setRollbackOnly();
        });

        assertThat(attempts.awaitCompletion(1, TimeUnit.SECONDS)).isFalse();
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM notifications WHERE recipient_id = ?",
                Integer.class,
                9_999_999L);
        assertThat(count).isZero();
    }

    private int notificationCount(AuthenticatedUser user) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM notifications WHERE recipient_id = ?",
                Integer.class,
                user.user().getId());
    }

    private int cartCount(AuthenticatedUser user) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM carts WHERE user_id = ?",
                Integer.class,
                user.user().getId());
    }

    @TestConfiguration
    static class RetryFailureConfiguration {

        private final AsyncFailureCapture asyncFailures = new AsyncFailureCapture();
        private final AttemptProbe attemptProbe = new AttemptProbe();

        @Bean
        AttemptProbe attemptProbe() {
            return attemptProbe;
        }

        @Bean
        @Primary
        FlakyWelcomeNotificationAttempt flakyWelcomeNotificationAttempt(
                UserRepository userRepository,
                NotificationService notificationService) {
            return new FlakyWelcomeNotificationAttempt(
                    userRepository, notificationService, attemptProbe);
        }

        @Bean
        AsyncFailureCapture asyncFailureCapture() {
            return asyncFailures;
        }

        static final class AsyncFailureCapture {
            private final List<Throwable> errors = new CopyOnWriteArrayList<>();
            private volatile CountDownLatch errorArrived = new CountDownLatch(1);

            void record(Throwable throwable) {
                errors.add(throwable);
                errorArrived.countDown();
            }

            boolean awaitError() throws InterruptedException {
                return errorArrived.await(10, TimeUnit.SECONDS);
            }

            void reset() {
                errors.clear();
                errorArrived = new CountDownLatch(1);
            }
        }

        /**
         * Mutable scenario state lives here, not on the transactional bean.
         * A CGLIB proxy and its target do not share fields.
         */
        static final class AttemptProbe {
            private final AtomicInteger calls = new AtomicInteger();
            private int failTimes;
            private int expectedCalls = 1;
            private RuntimeException failure;
            private boolean failAfterPersist;
            private volatile String threadName;
            private volatile CountDownLatch finished = new CountDownLatch(1);

            void expectCalls(int expectedCalls) {
                this.expectedCalls = expectedCalls;
            }

            int calls() {
                return calls.get();
            }

            String threadName() {
                return threadName;
            }

            boolean awaitCompletion() throws InterruptedException {
                return awaitCompletion(10, TimeUnit.SECONDS);
            }

            boolean awaitCompletion(long timeout, TimeUnit unit) throws InterruptedException {
                return finished.await(timeout, unit);
            }

            void reset() {
                calls.set(0);
                failTimes = 0;
                expectedCalls = 1;
                failure = null;
                failAfterPersist = false;
                threadName = null;
                finished = new CountDownLatch(1);
            }
        }

        static class FlakyWelcomeNotificationAttempt extends WelcomeNotificationAttempt {
            private final AttemptProbe probe;

            FlakyWelcomeNotificationAttempt(
                    UserRepository userRepository,
                    NotificationService notificationService,
                    AttemptProbe probe) {
                super(userRepository, notificationService);
                this.probe = probe;
            }

            @Override
            @Transactional(propagation = Propagation.REQUIRES_NEW)
            public void create(Long userId) {
                probe.threadName = Thread.currentThread().getName();
                int attempt = probe.calls.incrementAndGet();
                try {
                    if (attempt <= probe.failTimes) {
                        if (probe.failAfterPersist) {
                            super.create(userId);
                        }
                        throw probe.failure;
                    }
                    super.create(userId);
                } finally {
                    if (attempt >= probe.expectedCalls) {
                        probe.finished.countDown();
                    }
                }
            }
        }
    }
}
