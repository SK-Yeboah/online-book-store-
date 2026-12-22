package com.bookstore.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

/**
 * RabbitMQ STOMP broker relay settings.
 * Bound only when {@code bookstore.websocket.enabled=true}.
 */
@Validated
@ConfigurationProperties(prefix = "bookstore.websocket.relay")
public record WebSocketRelayProperties(
        @NotBlank String host,
        @Min(1) @Max(65535) int port,
        @NotBlank String username,
        @NotBlank String password,
        @NotBlank String virtualHost
) {

    @Override
    public String toString() {
        return "WebSocketRelayProperties[credentials=REDACTED]";
    }
}
