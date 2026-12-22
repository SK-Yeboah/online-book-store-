package com.bookstore.security.websocket;

import java.security.Principal;
import java.util.Objects;
import java.util.random.RandomGenerator.LeapableGenerator;

/**
 * Lightweight identity associated with an authenticated
 * WebSocket session.
 *
 * Uses the customer's unique database identifier for
 * private notification routing across multiple devices.
 */
public record WebSocketPrincipal(
    Long userId
) implements Principal {

    public WebSocketPrincipal {
        Objects.requireNonNull(userId, "User ID is required");

        if (userId <= 0) {
            throw new IllegalArgumentException(
                    "User ID must be positive"
            );
        }
    }


    @Override
    public String getName() {
        return userId.toString();
    }
}
