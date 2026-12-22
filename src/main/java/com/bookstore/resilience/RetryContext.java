package com.bookstore.resilience;

import java.util.Objects;

import com.bookstore.exception.classification.FailureType;

public record RetryContext(
    FailureType failureType,
    Throwable exception
) {

    public RetryContext {
        Objects.requireNonNull(failureType, "failureType is required");
        Objects.requireNonNull(exception, "exception is required");
    }
}