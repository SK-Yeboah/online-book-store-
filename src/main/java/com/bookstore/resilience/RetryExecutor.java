package com.bookstore.resilience;

import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryRegistry;

import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

@Component
public final class RetryExecutor {

    private final RetryRegistry registry;

    public RetryExecutor(
            @Qualifier("bookstoreRetryRegistry")
            RetryRegistry registry
    ) {
        this.registry = registry;
    }

    // Retrieve an existing configured retry policy.
    // Reject unknown policy names.
    private Retry lookup(String name) {

        return registry.find(name)
                .orElseThrow(() ->
                        new IllegalArgumentException(
                                "Unknown retry policy " + name
                        )
                );
    }

    // Execute operations that return a value.
    public <T> T execute(
            String name,
            Supplier<T> operation
    ) {

        return lookup(name)
                .executeSupplier(operation);
    }

    // Execute operations that return nothing.
    public void executeVoid(
            String name,
            Runnable operation
    ) {

        lookup(name).executeRunnable(operation);
    }
}