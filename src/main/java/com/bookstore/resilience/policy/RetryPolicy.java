package com.bookstore.resilience.policy;

import com.bookstore.resilience.RetryContext;


@FunctionalInterface
public interface RetryPolicy {

    boolean shouldRetry(RetryContext retryContext);
    
}