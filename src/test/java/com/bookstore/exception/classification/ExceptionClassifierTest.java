package com.bookstore.exception.classification;

import jakarta.persistence.QueryTimeoutException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("ExceptionClassifier")
class ExceptionClassifierTest {

    private final ExceptionClassifier classifier = new ExceptionClassifier();

    @ParameterizedTest(name = "{0} -> {1}")
    @MethodSource("directClassifications")
    @DisplayName("classifies a recognized exception")
    void classifiesDirectExceptions(Throwable exception, FailureType expected) {
        assertThat(classifier.classifyException(exception)).isEqualTo(expected);
    }

    @Test
    @DisplayName("returns UNKNOWN for an unrecognized exception")
    void classifiesUnrecognizedExceptionAsUnknown() {
        assertThat(classifier.classifyException(new RuntimeException("plain")))
                .isEqualTo(FailureType.UNKNOWN);
    }

    @Test
    @DisplayName("walks the cause chain and prefers a specific failure over a transient fallback")
    void specificCauseTakesPrecedenceOverTransientFallback() {
        TransientDataAccessResourceException outer =
                new TransientDataAccessResourceException("temporary database failure");
        outer.initCause(new QueryTimeoutException("query timed out"));

        assertThat(classifier.classifyException(outer)).isEqualTo(FailureType.TIMEOUT);
    }

    @Test
    @DisplayName("walks the cause chain and prefers a connection failure over a permanent fallback")
    void specificCauseTakesPrecedenceOverPermanentFallback() {
        DuplicateKeyException outer = new DuplicateKeyException("duplicate");
        outer.initCause(new ConnectException("connection refused"));

        assertThat(classifier.classifyException(outer)).isEqualTo(FailureType.CONNECTION_ERROR);
    }

    @Test
    @DisplayName("classifies a recognized cause nested under an unrecognized exception")
    void classifiesNestedRecognizedCause() {
        RuntimeException outer = new RuntimeException("wrapper");
        outer.initCause(httpServerError());

        assertThat(classifier.classifyException(outer)).isEqualTo(FailureType.SERVER_ERROR);
    }

    @Test
    @DisplayName("stops an immediate classification without inspecting later causes")
    void immediateClassificationDoesNotContinue() {
        IllegalArgumentException outer = new IllegalArgumentException("bad input");
        outer.initCause(new QueryTimeoutException("hidden timeout"));

        assertThat(classifier.classifyException(outer)).isEqualTo(FailureType.PERMANENT);
    }

    @Test
    @DisplayName("terminates a circular cause chain")
    void circularCauseChainTerminates() {
        LoopingException first = new LoopingException();
        LoopingException second = new LoopingException();
        first.next = second;
        second.next = first;

        assertThat(classifier.classifyException(first)).isEqualTo(FailureType.UNKNOWN);
    }

    @Test
    @DisplayName("rejects a null exception")
    void nullExceptionIsRejected() {
        assertThatThrownBy(() -> classifier.classifyException(null))
                .isInstanceOf(NullPointerException.class);
    }

    private static Stream<Arguments> directClassifications() {
        return Stream.of(
                Arguments.of(new TransientDataAccessResourceException("transient"), FailureType.TRANSIENT),
                Arguments.of(new CannotAcquireLockException("lock"), FailureType.TRANSIENT),
                Arguments.of(new DuplicateKeyException("duplicate"), FailureType.PERMANENT),
                Arguments.of(new IllegalArgumentException("invalid"), FailureType.PERMANENT),
                Arguments.of(new QueryTimeoutException("query"), FailureType.TIMEOUT),
                Arguments.of(new SocketTimeoutException("socket"), FailureType.TIMEOUT),
                Arguments.of(new TimeoutException("wait"), FailureType.TIMEOUT),
                Arguments.of(new ConnectException("refused"), FailureType.CONNECTION_ERROR),
                Arguments.of(new CannotGetJdbcConnectionException("jdbc"), FailureType.CONNECTION_ERROR),
                Arguments.of(httpServerError(), FailureType.SERVER_ERROR),
                Arguments.of(httpClientError(HttpStatus.BAD_REQUEST), FailureType.CLIENT_ERROR)
        );
    }

    private static HttpServerErrorException httpServerError() {
        return HttpServerErrorException.create(
                HttpStatus.INTERNAL_SERVER_ERROR, "error", HttpHeaders.EMPTY, new byte[0], null);
    }

    private static HttpClientErrorException httpClientError(HttpStatus status) {
        return HttpClientErrorException.create(
                status, status.getReasonPhrase(), HttpHeaders.EMPTY, new byte[0], null);
    }

    /** Overrides getCause so two instances can point at each other. */
    private static final class LoopingException extends RuntimeException {
        private LoopingException next;

        @Override
        public Throwable getCause() {
            return next;
        }
    }
}
