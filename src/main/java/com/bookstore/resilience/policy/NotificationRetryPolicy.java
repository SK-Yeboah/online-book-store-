package com.bookstore.resilience.policy;

import com.bookstore.exception.classification.FailureType;
import com.bookstore.resilience.RetryContext;

import org.springframework.dao.CannotAcquireLockException;
import org.springframework.stereotype.Component;

@Component(NotificationRetryPolicy.NAME)
public final class NotificationRetryPolicy
        implements RetryPolicy {

    // Unique identifier for this retry strategy.
    public static final String NAME = "notification-creation";

    @Override
    public boolean shouldRetry(RetryContext context) {

        // Retry a failed database lock acquisition.
        // The failed transaction must finish rolling back
        // before another attempt begins.

        return context.failureType() == FailureType.TRANSIENT
                && context.exception()
                          instanceof CannotAcquireLockException;
    }
}