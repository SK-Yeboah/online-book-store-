package com.bookstore.security.websocket;

import java.time.Instant;
import java.util.Objects;

/**
 * Immutable authentication metadata associated with
 * an established WebSocket session.
 *
 * Enables targeted session expiration and revocation
 * without retaining raw access tokens.
 */
public record WebSocketSessionMetadata(
        String sessionId,
        long userId,
        String tokenId,
        Instant expiresAt
) {

    public WebSocketSessionMetadata {

        if (sessionId == null || sessionId.isBlank()) {
            throw new IllegalArgumentException(
                    "Session ID is required"
            );
        }

        if (userId <= 0) {
            throw new IllegalArgumentException(
                    "User ID must be positive"
            );
        }

        if (tokenId == null || tokenId.isBlank()) {
            throw new IllegalArgumentException(
                    "Token ID is required"
            );
        }

        Objects.requireNonNull(
                expiresAt,
                "Expiration time is required"
        );
    }

    /**
     * Determines whether the access token has expired
     * at the supplied point in time.
     */
    public boolean isExpired(Instant now) {
        Objects.requireNonNull(now, "Current time is required");

        return !now.isBefore(expiresAt);
    }
}