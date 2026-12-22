package com.bookstore.config;

import com.bookstore.exception.classification.ExceptionClassifier;
import com.bookstore.resilience.RetryContext;
import com.bookstore.resilience.policy.RetryPolicy;

import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;

import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(RetryProperties.class)
public class ResilienceConfig {

    private static final Logger log =
            LoggerFactory.getLogger(ResilienceConfig.class);

    @Bean
    public RetryRegistry bookstoreRetryRegistry(
            RetryProperties properties,
            Map<String, RetryPolicy> strategies,
            ExceptionClassifier classifier
    ) {

        // Ensure every registered strategy has configuration
        // and every configured policy has an implementation.
        if (!strategies.keySet().equals(
                properties.policies().keySet())) {

            throw new IllegalStateException(
                    "Retry policy beans " + strategies.keySet()
                    + " must match configuration "
                    + properties.policies().keySet()
            );
        }

        // Central registry for all configured retry instances.
        RetryRegistry registry = RetryRegistry.ofDefaults();

        // Configure each strategy discovered by Spring.
        strategies.forEach((name, policy) -> {

            // Retrieve the settings belonging to this policy.
            RetryProperties.Settings settings =
                    properties.policies().get(name);

            // Build its Resilience4j configuration.
            RetryConfig config = RetryConfig.custom()

                    // Maximum execution attempts.
                    .maxAttempts(settings.maxAttempts())

                    // Delay between attempts.
                    .waitDuration(settings.waitDuration())

                    // Delegate failure classification and
                    // retry eligibility to our own components.
                    .retryOnException(exception -> {

                        RetryContext context = new RetryContext(
                                classifier.classifyException(exception),
                                exception
                        );

                        return policy.shouldRetry(context);
                    })

                    .build();

            // Register the configured retry instance.
            Retry retry = registry.retry(name, config);

            // Monitor retry attempts.
            retry.getEventPublisher()

                    .onRetry(event -> log.warn(
                            "policy={} retry={} cause={}",
                            name,
                            event.getNumberOfRetryAttempts(),
                            event.getLastThrowable()
                                 .getClass()
                                 .getSimpleName()
                    ))

                    // Monitor exhausted retries.
                    .onError(event -> log.error(
                            "policy={} exhausted cause={}",
                            name,
                            event.getLastThrowable()
                                 .getClass()
                                 .getSimpleName()
                    ));
        });

        return registry;
    }
}