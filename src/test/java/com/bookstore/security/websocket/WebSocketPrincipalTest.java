package com.bookstore.security.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("WebSocketPrincipal")
class WebSocketPrincipalTest {

    @Test
    @DisplayName("accepts a positive user ID")
    void positiveUserId_isAccepted() {
        WebSocketPrincipal principal = new WebSocketPrincipal(42L);

        assertThat(principal.userId()).isEqualTo(42L);
    }

    @Test
    @DisplayName("rejects a zero user ID")
    void zeroUserId_isRejected() {
        assertThatThrownBy(() -> new WebSocketPrincipal(0L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("User ID must be positive");
    }

    @Test
    @DisplayName("rejects a negative user ID")
    void negativeUserId_isRejected() {
        assertThatThrownBy(() -> new WebSocketPrincipal(-1L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("User ID must be positive");
    }

    @Test
    @DisplayName("getName returns the string representation of the user ID")
    void getName_returnsUserIdAsString() {
        WebSocketPrincipal principal = new WebSocketPrincipal(42L);

        assertThat(principal.getName()).isEqualTo("42");
    }

    @Test
    @DisplayName("principals with the same user ID are equal")
    void equalUserIds_produceEqualPrincipals() {
        WebSocketPrincipal first = new WebSocketPrincipal(42L);
        WebSocketPrincipal second = new WebSocketPrincipal(42L);

        assertThat(first).isEqualTo(second);
        assertThat(first).hasSameHashCodeAs(second);
    }

    @Test
    @DisplayName("principals with different user IDs are not equal")
    void differentUserIds_produceDifferentPrincipals() {
        WebSocketPrincipal first = new WebSocketPrincipal(42L);
        WebSocketPrincipal second = new WebSocketPrincipal(43L);

        assertThat(first).isNotEqualTo(second);
    }
}
