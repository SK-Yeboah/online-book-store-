package com.bookstore.security.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.springframework.web.socket.WebSocketSession;

class WebSocketSessionRegistryTest {

    private static final Instant NOW = Instant.parse("2030-01-01T00:00:00Z");
    private final WebSocketSessionRegistry registry = new WebSocketSessionRegistry();

    @Test
    void registrationMakesPhysicalSessionVisibleButNotAuthenticated() {
        var phone = session("phone");
        registry.register(phone);

        assertThat(registry.size()).isOne();
        assertThat(registry.findBySessionId("phone")).containsSame(phone);
        assertThat(registry.findBySessionId("other")).isEmpty();
        assertThat(registry.findByUserId(1L)).isEmpty();
        assertThat(registry.findByTokenId("token")).isEmpty();
        assertThat(registry.findExpiredSessions(NOW)).isEmpty();
    }

    @Test
    void duplicateRegistrationCannotReplaceAnAuthenticatedSession() {
        var original = authenticated("phone", 1L, "token", NOW);
        var duplicate = session("phone");

        assertThatIllegalStateException().isThrownBy(() -> registry.register(duplicate))
                .withMessage("WebSocket session already registered");
        assertThat(registry.size()).isOne();
        assertThat(registry.findBySessionId("phone")).containsSame(original);
        assertThat(registry.findByTokenId("token")).containsExactly(original);
    }

    @Test
    void authenticationCannotCreateAnUnregisteredSession() {
        var metadata = new WebSocketSessionMetadata("missing", 1L, "token", NOW);
        assertThatIllegalStateException().isThrownBy(() -> registry.authenticate(metadata))
                .withMessage("WebSocket session is unavailable");
        assertThat(registry.size()).isZero();
        assertThat(registry.findByUserId(1L)).isEmpty();
    }

    @Test
    void closedPhysicalConnectionCannotBeAuthenticated() {
        var closed = session("closed");
        registry.register(closed);
        when(closed.isOpen()).thenReturn(false);
        var metadata = new WebSocketSessionMetadata("closed", 1L, "token", NOW);

        assertThatIllegalStateException().isThrownBy(() -> registry.authenticate(metadata))
                .withMessage("WebSocket session is unavailable");
        assertThat(registry.findByUserId(1L)).isEmpty();
        assertThat(registry.findByTokenId("token")).isEmpty();
        assertThat(registry.findExpiredSessions(NOW)).isEmpty();
    }

    @Test
    void duplicateAuthenticationCannotChangeTheOriginalCustomerOrToken() {
        var phone = authenticated("phone", 1L, "original", NOW.plusSeconds(60));
        var replacement = new WebSocketSessionMetadata("phone", 2L, "replacement", NOW);

        assertThatIllegalStateException().isThrownBy(() -> registry.authenticate(replacement))
                .withMessage("WebSocket session already authenticated");
        assertThat(registry.findByUserId(1L)).containsExactly(phone);
        assertThat(registry.findByTokenId("original")).containsExactly(phone);
        assertThat(registry.findByUserId(2L)).isEmpty();
        assertThat(registry.findByTokenId("replacement")).isEmpty();
        assertThat(registry.findExpiredSessions(NOW)).isEmpty();
    }

    @Test
    void userAndTokenLookupsDistinguishSharedTokensFromIndependentLogins() {
        var phone = authenticated("phone", 1L, "shared", NOW.plusSeconds(60));
        var tablet = authenticated("tablet", 1L, "shared", NOW.plusSeconds(60));
        var laptop = authenticated("laptop", 1L, "separate", NOW.plusSeconds(90));
        var other = authenticated("other", 2L, "other-token", NOW.plusSeconds(60));
        registry.register(session("pending"));

        assertThat(registry.size()).isEqualTo(5);
        assertThat(registry.findByUserId(1L)).containsExactlyInAnyOrder(phone, tablet, laptop);
        assertThat(registry.findByUserId(2L)).containsExactly(other);
        assertThat(registry.findByTokenId("shared")).containsExactlyInAnyOrder(phone, tablet);
        assertThat(registry.findByTokenId("separate")).containsExactly(laptop);
        assertThat(registry.findByTokenId("other-token")).containsExactly(other);
    }

    @Test
    void expiredLookupIncludesTheBoundaryAndExcludesPendingOrUnexpiredSessions() {
        var past = authenticated("past", 1L, "past-token", NOW.minusNanos(1));
        var boundary = authenticated("boundary", 2L, "boundary-token", NOW);
        var future = authenticated("future", 1L, "future-token", NOW.plusNanos(1));
        registry.register(session("pending"));

        assertThat(registry.findExpiredSessions(NOW)).containsExactlyInAnyOrder(past, boundary);
        assertThat(registry.findExpiredSessions(NOW.plusNanos(1)))
                .containsExactlyInAnyOrder(past, boundary, future);
        assertThat(registry.size()).isEqualTo(4);
    }

    @Test
    void repeatedRemovalClearsAllLookupsForOnlyTheDisconnectedSession() {
        authenticated("phone", 1L, "shared", NOW);
        var tablet = authenticated("tablet", 1L, "shared", NOW);

        registry.remove("phone");
        registry.remove("phone");

        assertThat(registry.size()).isOne();
        assertThat(registry.findBySessionId("phone")).isEmpty();
        assertThat(registry.findBySessionId("tablet")).containsSame(tablet);
        assertThat(registry.findByUserId(1L)).containsExactly(tablet);
        assertThat(registry.findByTokenId("shared")).containsExactly(tablet);
        assertThat(registry.findExpiredSessions(NOW)).containsExactly(tablet);
    }

    @Test
    void rejectsMissingRequiredInputsWithoutCreatingEntries() {
        assertThatNullPointerException().isThrownBy(() -> registry.register(null))
                .withMessage("Session is required");
        assertThatNullPointerException().isThrownBy(() -> registry.authenticate(null))
                .withMessage("Metadata is required");
        assertThatNullPointerException().isThrownBy(() -> registry.findByTokenId(null))
                .withMessage("Token ID is required");
        assertThatNullPointerException().isThrownBy(() -> registry.findExpiredSessions(null))
                .withMessage("Current time is required");
        assertThat(registry.size()).isZero();
    }

    private WebSocketSession authenticated(String id, long userId, String tokenId, Instant expiration) {
        var session = session(id);
        when(session.isOpen()).thenReturn(true);
        registry.register(session);
        registry.authenticate(new WebSocketSessionMetadata(id, userId, tokenId, expiration));
        return session;
    }

    private static WebSocketSession session(String id) {
        var session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn(id);
        return session;
    }
}
