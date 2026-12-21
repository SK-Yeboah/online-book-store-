package com.bookstore.resilience.policy;

import org.springframework.stereotype.Component;

import com.bookstore.exception.classification.FailureType;
import com.bookstore.resilience.RetryContext;

@Component("inventory-read")
public class InventoryRetryPolicy implements RetryPolicy {

    @Override
    public boolean shouldRetry(RetryContext context) {
        
        return context.failureType() == FailureType.TRANSIENT || 
        context.failureType() == FailureType.TIMEOUT || 
        context.failureType() == FailureType.CONNECTION_ERROR;
    }
}
