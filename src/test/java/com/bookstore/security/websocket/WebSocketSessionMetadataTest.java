package com.bookstore.security.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class WebSocketSessionMetadataTest {

    private static final Instant EXPIRATION = Instant.parse("2030-01-01T00:00:00Z");

    @Test
    void retainsVerifiedSessionAndTokenDetails() {
        var metadata = new WebSocketSessionMetadata("session", 1L, "token", EXPIRATION);

        assertThat(metadata.sessionId()).isEqualTo("session");
        assertThat(metadata.userId()).isEqualTo(1L);
        assertThat(metadata.tokenId()).isEqualTo("token");
        assertThat(metadata.expiresAt()).isEqualTo(EXPIRATION);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" \t "})
    void rejectsMissingOrBlankSessionId(String sessionId) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new WebSocketSessionMetadata(sessionId, 1L, "token", EXPIRATION))
                .withMessage("Session ID is required");
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1})
    void rejectsNonPositiveCustomerId(long userId) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new WebSocketSessionMetadata("session", userId, "token", EXPIRATION))
                .withMessage("User ID must be positive");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" \t "})
    void rejectsMissingOrBlankTokenId(String tokenId) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new WebSocketSessionMetadata("session", 1L, tokenId, EXPIRATION))
                .withMessage("Token ID is required");
    }

    @Test
    void requiresExpiration() {
        assertThatNullPointerException()
                .isThrownBy(() -> new WebSocketSessionMetadata("session", 1L, "token", null))
                .withMessage("Expiration time is required");
    }

    @Test
    void expiresAtTheExactBoundary() {
        var metadata = new WebSocketSessionMetadata("session", 1L, "token", EXPIRATION);

        assertThat(metadata.isExpired(EXPIRATION.minusNanos(1))).isFalse();
        assertThat(metadata.isExpired(EXPIRATION)).isTrue();
        assertThat(metadata.isExpired(EXPIRATION.plusNanos(1))).isTrue();
    }

    @Test
    void requiresAnExplicitComparisonTime() {
        var metadata = new WebSocketSessionMetadata("session", 1L, "token", EXPIRATION);
        assertThatNullPointerException().isThrownBy(() -> metadata.isExpired(null))
                .withMessage("Current time is required");
    }
}
