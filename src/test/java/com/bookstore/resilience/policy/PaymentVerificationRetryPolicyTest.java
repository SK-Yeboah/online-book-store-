package com.bookstore.resilience.policy;

import com.bookstore.exception.classification.ExceptionClassifier;
import com.bookstore.exception.classification.FailureType;
import com.bookstore.resilience.RetryContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;

import java.net.ConnectException;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Payment verification retry policy")
class PaymentVerificationRetryPolicyTest {

    private final ExceptionClassifier classifier = new ExceptionClassifier();
    private final PaymentVerificationRetryPolicy policy = new PaymentVerificationRetryPolicy();

    @ParameterizedTest
    @EnumSource(value = FailureType.class, names = {"TIMEOUT", "CONNECTION_ERROR"})
    @DisplayName("retries timeout and connection failures")
    void retriesInfrastructureFailures(FailureType failureType) {
        Throwable exception = failureType == FailureType.TIMEOUT
                ? new TimeoutException("slow")
                : new ConnectException("refused");

        assertThat(policy.shouldRetry(new RetryContext(failureType, exception))).isTrue();
    }

    @org.junit.jupiter.api.Test
    @DisplayName("retries HTTP 429 while verifying a payment")
    void retriesTooManyRequests() {
        HttpClientErrorException exception = clientError(HttpStatus.TOO_MANY_REQUESTS);

        assertThat(classifier.classifyException(exception)).isEqualTo(FailureType.CLIENT_ERROR);
        assertThat(policy.shouldRetry(context(exception))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 403, 404})
    @DisplayName("does not retry other HTTP client errors")
    void doesNotRetryOtherClientErrors(int status) {
        HttpClientErrorException exception = clientError(HttpStatus.valueOf(status));

        assertThat(policy.shouldRetry(context(exception))).isFalse();
    }

    @org.junit.jupiter.api.Test
    @DisplayName("does not retry an HTTP server error")
    void doesNotRetryServerError() {
        HttpServerErrorException exception = HttpServerErrorException.create(
                HttpStatus.INTERNAL_SERVER_ERROR, "error", HttpHeaders.EMPTY, new byte[0], null);

        assertThat(classifier.classifyException(exception)).isEqualTo(FailureType.SERVER_ERROR);
        assertThat(policy.shouldRetry(context(exception))).isFalse();
    }

    @org.junit.jupiter.api.Test
    @DisplayName("does not retry permanent or unknown failures")
    void doesNotRetryPermanentOrUnknownFailures() {
        assertThat(policy.shouldRetry(new RetryContext(
                FailureType.PERMANENT, new IllegalArgumentException("bad")))).isFalse();
        assertThat(policy.shouldRetry(new RetryContext(
                FailureType.UNKNOWN, new RuntimeException("unknown")))).isFalse();
    }

    private RetryContext context(Throwable exception) {
        return new RetryContext(classifier.classifyException(exception), exception);
    }

    private static HttpClientErrorException clientError(HttpStatus status) {
        return HttpClientErrorException.create(
                status, status.getReasonPhrase(), HttpHeaders.EMPTY, new byte[0], null);
    }
}
