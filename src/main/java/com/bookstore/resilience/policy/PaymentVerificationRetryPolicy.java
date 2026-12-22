package com.bookstore.resilience.policy;

import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;

import com.bookstore.exception.classification.FailureType;
import com.bookstore.resilience.RetryContext;

@Component("payment-verification")
public class PaymentVerificationRetryPolicy implements RetryPolicy {

    @Override
    public boolean shouldRetry(RetryContext context) {
        
        if (context.failureType() == FailureType.TIMEOUT || context.failureType() == FailureType.CONNECTION_ERROR) {
            return true;
        }

        if (context.exception() instanceof HttpClientErrorException ex) {
            return ex.getStatusCode().value() == 429;
        }

        return false;
    }
    
}
