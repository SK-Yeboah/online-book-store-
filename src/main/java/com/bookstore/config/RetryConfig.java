package com.bookstore.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.github.resilience4j.retry.Retry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.transaction.CannotCreateTransactionException;
import java.time.Duration;

@Configuration
@Slf4j
public class RetryConfig {
    

    // define retry policy 
    @Bean
    public Retry  notiifcationRetry() {

        io.github.resilience4j.retry.RetryConfig retryConfig = io.github.resilience4j.retry.RetryConfig.custom()
        // initial attempt plus 2 retries
        .maxAttempts(3)

        //wait 2 seconds between 2 attempts
        .waitDuration(Duration.ofSeconds(2))

        // retry on only selected infrastructure failures
        .retryExceptions(
                TransientDataAccessException.class,
                CannotCreateTransactionException.class
        )
        .build();

        // Create a named retry instance 
        Retry retry = Retry.of("notificationRetry", retryConfig);

        // log the retry attempt
        retry.getEventPublisher().onRetry(event -> {
            log.warn(
                "Notification retry attempt {} due to {}",
                event.getNumberOfRetryAttempts(),
                event.getLastThrowable().getClass().getSimpleName()
            );
        });

            // Log successful recovery after retries.
            retry.getEventPublisher().onSuccess(event ->
                log.info(
                    "Notification recovered after {} retries",
                    event.getNumberOfRetryAttempts()
                )
        );

        // Log retry exhaustion.
        retry.getEventPublisher().onError(event ->
                log.error(
                    "Notification retries exhausted",
                    event.getLastThrowable()
                )
        );

        return retry;

    }

}
