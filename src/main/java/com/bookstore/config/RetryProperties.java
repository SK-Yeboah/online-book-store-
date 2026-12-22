package com.bookstore.config;

import java.time.Duration;
import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

@Validated
@ConfigurationProperties(prefix = "bookstore.retry")
public record RetryProperties(

        Map<String, Settings> policies

) {

   // validate the overall configuration
   public RetryProperties {


        if (policies == null || policies.isEmpty()) {
            throw new IllegalArgumentException( "At least one retry policy must be configured");
        }

        // Prevent modifiction after initializaition
        policies = Map.copyOf(policies);

       
    }

    // Configuration belonging to an individual retry policy.
    public record Settings(
        @Min(1) int maxAttempts, 
        @NotNull Duration waitDuration
    ){
        public Settings {
            if (maxAttempts < 1) {
                throw new IllegalArgumentException("Maximum attempts must be at least 1");
            }
            if (waitDuration == null || waitDuration.isNegative()) {
                throw new IllegalArgumentException("Wait duration must be nonnegative");
            }
        }
    }
}