package com.bookstore.event.listener;

import com.bookstore.event.UserRegisteredEvent;
import com.bookstore.resilience.RetryExecutor;
import com.bookstore.resilience.policy.NotificationRetryPolicy;
import com.bookstore.service.WelcomeNotificationAttempt;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationEventListener {

    private final RetryExecutor retryExecutor;
    private final WelcomeNotificationAttempt welcomeNotificationAttempt;

    // Dispatch execution to the notification thread pool.
    @Async("notificationExecutor")

    // Process the event only after registration commits successfully.
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void handleNotificationEvent(UserRegisteredEvent event) {

        log.info(
                "Handling notification event for user {} on thread {}",
                event.userId(),
                Thread.currentThread().getName()
        );

        // Delegate execution to the centralized retry mechanism.
        retryExecutor.executeVoid(
                NotificationRetryPolicy.NAME,
                () -> welcomeNotificationAttempt.create(event.userId())
        );

        log.info(
                "Welcome notification created successfully for user {} on thread {}",
                event.userId(),
                Thread.currentThread().getName()
        );
    }
}