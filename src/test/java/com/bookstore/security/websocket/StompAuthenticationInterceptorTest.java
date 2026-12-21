package com.bookstore.security.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.core.Authentication;
import org.springframework.test.util.ReflectionTestUtils;

import com.bookstore.entity.User;
import com.bookstore.exception.RevokedTokenException;
import com.bookstore.security.JwtAuthenticationResult;
import com.bookstore.security.JwtAuthenticationService;
import com.bookstore.security.UserPrincipal;

@ExtendWith(MockitoExtension.class)
@DisplayName("StompAuthenticationInterceptor")
class StompAuthenticationInterceptorTest {

    private static final String AUTHORIZATION = "Authorization";
    private static final String RAW_TOKEN = "raw-access-token";
    private static final String OTHER_RAW_TOKEN = "other-raw-access-token";
    private static final String TOKEN_ID = "token-id-1";
    private static final Instant EXPIRES_AT = Instant.now().plusSeconds(900);
    private static final long USER_ID = 42L;
    private static final long OTHER_USER_ID = 99L;

    @Mock
    private JwtAuthenticationService authenticationService;

    @Mock
    private WebSocketSessionRegistry sessionRegistry;

    @Mock
    private MessageChannel channel;

    private StompAuthenticationInterceptor interceptor;

    @BeforeEach
    void setUp() {
        interceptor = new StompAuthenticationInterceptor(authenticationService, sessionRegistry);
    }

    @Nested
    @DisplayName("successful authentication")
    class SuccessfulAuthentication {

        @ParameterizedTest
        @EnumSource(value = StompCommand.class, names = {"CONNECT", "STOMP"})
        void associatesVerifiedMetadataBeforeAssigningIdentity(StompCommand command) {
            stubSuccessfulAuthentication(RAW_TOKEN, principal(USER_ID, "alice", User.Role.ROLE_USER));
            StompHeaderAccessor accessor = mutableConnectAccessor(command);
            accessor.setSessionId("server-session");
            accessor.setNativeHeader(AUTHORIZATION, "Bearer " + RAW_TOKEN);
            accessor.setNativeHeader("session", "client-supplied");
            accessor.setNativeHeader("user-id", Long.toString(OTHER_USER_ID));
            doAnswer(invocation -> {
                assertThat(accessor.getUser()).as("identity before association completes").isNull();
                return null;
            }).when(sessionRegistry).authenticate(any());

            Message<?> result = interceptor.preSend(message(accessor), channel);

            var metadata = ArgumentCaptor.forClass(WebSocketSessionMetadata.class);
            verify(sessionRegistry, times(1)).authenticate(metadata.capture());
            assertThat(metadata.getValue()).isEqualTo(
                    new WebSocketSessionMetadata("server-session", USER_ID, TOKEN_ID, EXPIRES_AT));
            assertAuthenticated(result, USER_ID, "ROLE_USER");
        }

        @Test
        @DisplayName("valid CONNECT frame authenticates successfully")
        void validConnectFrame_authenticates() {
            stubSuccessfulAuthentication(RAW_TOKEN, principal(USER_ID, "alice", User.Role.ROLE_USER));
            Message<byte[]> message = connectMessage(StompCommand.CONNECT, "Bearer " + RAW_TOKEN);

            Message<?> result = interceptor.preSend(message, channel);

            assertAuthenticated(result, USER_ID, "ROLE_USER");
            verify(authenticationService, times(1)).authenticate(RAW_TOKEN);
        }

        @Test
        @DisplayName("valid STOMP connection frame authenticates successfully")
        void validStompConnectionFrame_authenticates() {
            stubSuccessfulAuthentication(RAW_TOKEN, principal(USER_ID, "alice", User.Role.ROLE_USER));
            Message<byte[]> message = connectMessage(StompCommand.STOMP, "Bearer " + RAW_TOKEN);

            Message<?> result = interceptor.preSend(message, channel);

            assertAuthenticated(result, USER_ID, "ROLE_USER");
            verify(authenticationService, times(1)).authenticate(RAW_TOKEN);
        }

        @Test
        @DisplayName("authentication service receives the raw token exactly once")
        void authenticationService_receivesRawTokenOnce() {
            stubSuccessfulAuthentication(RAW_TOKEN, principal(USER_ID, "alice", User.Role.ROLE_USER));
            Message<byte[]> message = connectMessage(StompCommand.CONNECT, "Bearer " + RAW_TOKEN);

            interceptor.preSend(message, channel);

            verify(authenticationService, times(1)).authenticate(RAW_TOKEN);
            verify(authenticationService, never()).authenticate("Bearer " + RAW_TOKEN);
        }

        @Test
        @DisplayName("Authorization header is removed after extraction")
        void authorizationHeader_isRemovedAfterExtraction() {
            stubSuccessfulAuthentication(RAW_TOKEN, principal(USER_ID, "alice", User.Role.ROLE_USER));
            Message<byte[]> message = connectMessage(StompCommand.CONNECT, "Bearer " + RAW_TOKEN);

            Message<?> result = interceptor.preSend(message, channel);

            assertThat(mutableAccessor(result).getFirstNativeHeader(AUTHORIZATION)).isNull();
        }

        @Test
        @DisplayName("authentication credentials are null")
        void authenticationCredentials_areNull() {
            stubSuccessfulAuthentication(RAW_TOKEN, principal(USER_ID, "alice", User.Role.ROLE_USER));
            Message<byte[]> message = connectMessage(StompCommand.CONNECT, "Bearer " + RAW_TOKEN);

            Message<?> result = interceptor.preSend(message, channel);

            assertThat(authentication(result).getCredentials()).isNull();
        }

        @Test
        @DisplayName("granted authorities are preserved")
        void grantedAuthorities_arePreserved() {
            stubSuccessfulAuthentication(RAW_TOKEN, principal(USER_ID, "admin", User.Role.ROLE_ADMIN));
            Message<byte[]> message = connectMessage(StompCommand.CONNECT, "Bearer " + RAW_TOKEN);

            Message<?> result = interceptor.preSend(message, channel);

            assertThat(authentication(result).getAuthorities())
                    .extracting(authority -> authority.getAuthority())
                    .containsExactly("ROLE_ADMIN");
        }

        @Test
        @DisplayName("authenticated principal is WebSocketPrincipal")
        void authenticatedPrincipal_isWebSocketPrincipal() {
            stubSuccessfulAuthentication(RAW_TOKEN, principal(USER_ID, "alice", User.Role.ROLE_USER));
            Message<byte[]> message = connectMessage(StompCommand.CONNECT, "Bearer " + RAW_TOKEN);

            Message<?> result = interceptor.preSend(message, channel);

            assertThat(authentication(result).getPrincipal()).isInstanceOf(WebSocketPrincipal.class);
        }

        @Test
        @DisplayName("principal name corresponds to the database user ID")
        void principalName_correspondsToDatabaseUserId() {
            stubSuccessfulAuthentication(RAW_TOKEN, principal(USER_ID, "alice", User.Role.ROLE_USER));
            Message<byte[]> message = connectMessage(StompCommand.CONNECT, "Bearer " + RAW_TOKEN);

            Message<?> result = interceptor.preSend(message, channel);

            WebSocketPrincipal principal = (WebSocketPrincipal) authentication(result).getPrincipal();
            assertThat(principal.userId()).isEqualTo(USER_ID);
            assertThat(principal.getName()).isEqualTo(Long.toString(USER_ID));
            assertThat(authentication(result).getName()).isEqualTo(Long.toString(USER_ID));
        }

        @Test
        @DisplayName("client-supplied user identifiers cannot override the authenticated identity")
        void clientSuppliedUserId_cannotOverrideAuthenticatedIdentity() {
            stubSuccessfulAuthentication(RAW_TOKEN, principal(USER_ID, "alice", User.Role.ROLE_USER));
            StompHeaderAccessor accessor = mutableConnectAccessor(StompCommand.CONNECT);
            accessor.setNativeHeader(AUTHORIZATION, "Bearer " + RAW_TOKEN);
            accessor.setNativeHeader("user-id", Long.toString(OTHER_USER_ID));
            accessor.setLogin(Long.toString(OTHER_USER_ID));
            accessor.setUser(new WebSocketPrincipal(OTHER_USER_ID));
            Message<byte[]> message = message(accessor);

            Message<?> result = interceptor.preSend(message, channel);

            WebSocketPrincipal principal = (WebSocketPrincipal) authentication(result).getPrincipal();
            assertThat(principal.userId()).isEqualTo(USER_ID);
            assertThat(principal.getName()).isEqualTo(Long.toString(USER_ID));
        }

        @Test
        @DisplayName("two authenticated customers receive independent principals")
        void twoCustomers_receiveIndependentPrincipals() {
            stubSuccessfulAuthentication(RAW_TOKEN, principal(USER_ID, "alice", User.Role.ROLE_USER));
            when(authenticationService.authenticate(OTHER_RAW_TOKEN)).thenReturn(new JwtAuthenticationResult(
                    principal(OTHER_USER_ID, "bob", User.Role.ROLE_USER), "token-id-2", EXPIRES_AT));
            StompHeaderAccessor other = mutableConnectAccessor(StompCommand.CONNECT);
            other.setSessionId("session-2");
            other.setNativeHeader(AUTHORIZATION, "Bearer " + OTHER_RAW_TOKEN);

            Message<?> first = interceptor.preSend(
                    connectMessage(StompCommand.CONNECT, "Bearer " + RAW_TOKEN), channel);
            Message<?> second = interceptor.preSend(message(other), channel);

            verify(sessionRegistry).authenticate(new WebSocketSessionMetadata("session-1", USER_ID, TOKEN_ID, EXPIRES_AT));
            verify(sessionRegistry).authenticate(new WebSocketSessionMetadata("session-2", OTHER_USER_ID, "token-id-2", EXPIRES_AT));
            WebSocketPrincipal firstPrincipal = (WebSocketPrincipal) authentication(first).getPrincipal();
            WebSocketPrincipal secondPrincipal = (WebSocketPrincipal) authentication(second).getPrincipal();
            assertThat(firstPrincipal.userId()).isEqualTo(USER_ID);
            assertThat(secondPrincipal.userId()).isEqualTo(OTHER_USER_ID);
            assertThat(firstPrincipal).isNotEqualTo(secondPrincipal);
        }
    }

    @Nested
    @DisplayName("invalid CONNECT frames")
    class InvalidConnectFrames {

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"  ", "\t"})
        void missingOrBlankServerSessionId_isRejectedBeforeJwtVerification(String sessionId) {
            StompHeaderAccessor accessor = mutableConnectAccessor(StompCommand.CONNECT);
            accessor.setSessionId(sessionId);
            accessor.setNativeHeader("session", "client-supplied");
            accessor.setNativeHeader(AUTHORIZATION, "Bearer " + RAW_TOKEN);
            Message<byte[]> message = message(accessor);

            assertThatThrownBy(() -> interceptor.preSend(message, channel))
                    .isInstanceOf(BadCredentialsException.class)
                    .hasMessage("WebSocket session ID is required");
            assertThat(accessor.getUser()).isNull();
            verifyNoInteractions(authenticationService, sessionRegistry);
        }

        @Test
        @DisplayName("CONNECT with a missing STOMP accessor is rejected")
        void missingStompAccessor_isRejected() {
            SimpMessageHeaderAccessor accessor = SimpMessageHeaderAccessor.create(SimpMessageType.CONNECT);
            accessor.setLeaveMutable(true);
            accessor.setSessionId("session-1");
            accessor.setNativeHeader(AUTHORIZATION, "Bearer " + RAW_TOKEN);
            Message<byte[]> message = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());

            assertThat(MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class)).isNull();
            assertThatThrownBy(() -> interceptor.preSend(message, channel))
                    .isInstanceOf(BadCredentialsException.class)
                    .hasMessage("Invalid STOMP connection frame");
            verifyNoInteractions(authenticationService, sessionRegistry);
        }

        @Test
        @DisplayName("CONNECT with immutable headers is rejected")
        void immutableConnectHeaders_areRejected() {
            StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
            accessor.setSessionId("session-1");
            accessor.setNativeHeader(AUTHORIZATION, "Bearer " + RAW_TOKEN);
            Message<byte[]> message = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());

            assertThatThrownBy(() -> interceptor.preSend(message, channel))
                    .isInstanceOf(BadCredentialsException.class)
                    .hasMessage("Invalid STOMP connection frame");
            verifyNoInteractions(authenticationService, sessionRegistry);
        }
    }

    @Nested
    @DisplayName("rejected credentials")
    class RejectedCredentials {

        @AfterEach
        void rejectedCredentialsNeverAssociateMetadata() {
            verifyNoInteractions(sessionRegistry);
        }

        @Test
        @DisplayName("missing Authorization header is rejected")
        void missingAuthorizationHeader_isRejected() {
            Message<byte[]> message = connectMessage(StompCommand.CONNECT, null);

            assertRejected(message);
            verifyNoInteractions(authenticationService);
        }

        @Test
        @DisplayName("duplicate Authorization headers are rejected")
        void duplicateAuthorizationHeaders_areRejected() {
            StompHeaderAccessor accessor = mutableConnectAccessor(StompCommand.CONNECT);
            accessor.addNativeHeader(AUTHORIZATION, "Bearer " + RAW_TOKEN);
            accessor.addNativeHeader(AUTHORIZATION, "Bearer " + OTHER_RAW_TOKEN);

            assertRejected(message(accessor));
            verifyNoInteractions(authenticationService);
        }

        @Test
        @DisplayName("unsupported authorization scheme is rejected")
        void unsupportedScheme_isRejected() {
            Message<byte[]> message = connectMessage(StompCommand.CONNECT, "Basic abc");

            assertRejected(message);
            verifyNoInteractions(authenticationService);
        }

        @Test
        @DisplayName("empty Bearer token is rejected")
        void emptyBearerToken_isRejected() {
            Message<byte[]> message = connectMessage(StompCommand.CONNECT, "Bearer ");

            assertRejected(message);
            verifyNoInteractions(authenticationService);
        }

        @Test
        @DisplayName("whitespace-only token is rejected")
        void whitespaceOnlyToken_isRejected() {
            Message<byte[]> message = connectMessage(StompCommand.CONNECT, "Bearer    ");

            assertRejected(message);
            verifyNoInteractions(authenticationService);
        }

        @Test
        @DisplayName("expired token is rejected")
        void expiredToken_isRejected() {
            when(authenticationService.authenticate(RAW_TOKEN))
                    .thenThrow(new BadCredentialsException("Invalid or expired access token"));

            assertRejected(connectMessage(StompCommand.CONNECT, "Bearer " + RAW_TOKEN));
            verify(authenticationService, times(1)).authenticate(RAW_TOKEN);
        }

        @Test
        @DisplayName("revoked token is rejected")
        void revokedToken_isRejected() {
            when(authenticationService.authenticate(RAW_TOKEN))
                    .thenThrow(new RevokedTokenException("Access token has been revoked"));

            assertThatThrownBy(() -> interceptor.preSend(
                    connectMessage(StompCommand.CONNECT, "Bearer " + RAW_TOKEN), channel))
                    .isInstanceOf(RevokedTokenException.class);
            verify(authenticationService, times(1)).authenticate(RAW_TOKEN);
        }

        @Test
        @DisplayName("invalid token is rejected")
        void invalidToken_isRejected() {
            when(authenticationService.authenticate(RAW_TOKEN))
                    .thenThrow(new BadCredentialsException("Invalid or expired access token"));

            assertRejected(connectMessage(StompCommand.CONNECT, "Bearer " + RAW_TOKEN));
            verify(authenticationService, times(1)).authenticate(RAW_TOKEN);
        }

        @Test
        @DisplayName("disabled account is rejected")
        void disabledAccount_isRejected() {
            when(authenticationService.authenticate(RAW_TOKEN))
                    .thenThrow(new DisabledException("User is disabled"));

            assertThatThrownBy(() -> interceptor.preSend(
                    connectMessage(StompCommand.CONNECT, "Bearer " + RAW_TOKEN), channel))
                    .isInstanceOf(DisabledException.class);
            verify(authenticationService, times(1)).authenticate(RAW_TOKEN);
        }

        @Test
        @DisplayName("locked account is rejected")
        void lockedAccount_isRejected() {
            when(authenticationService.authenticate(RAW_TOKEN))
                    .thenThrow(new LockedException("User account is locked"));

            assertThatThrownBy(() -> interceptor.preSend(
                    connectMessage(StompCommand.CONNECT, "Bearer " + RAW_TOKEN), channel))
                    .isInstanceOf(LockedException.class);
            verify(authenticationService, times(1)).authenticate(RAW_TOKEN);
        }
    }

    @Nested
    @DisplayName("failures that must propagate")
    class PropagatedFailures {

        @Test
        void registryFailurePropagatesWithoutAssigningIdentity() {
            stubSuccessfulAuthentication(RAW_TOKEN, principal(USER_ID, "alice", User.Role.ROLE_USER));
            Message<byte[]> message = connectMessage(StompCommand.CONNECT, "Bearer " + RAW_TOKEN);
            var failure = new IllegalStateException("WebSocket session is unavailable");
            doThrow(failure).when(sessionRegistry).authenticate(any());

            assertThatThrownBy(() -> interceptor.preSend(message, channel)).isSameAs(failure);
            verify(authenticationService).authenticate(RAW_TOKEN);
            verify(sessionRegistry).authenticate(new WebSocketSessionMetadata("session-1", USER_ID, TOKEN_ID, EXPIRES_AT));
            assertThat(mutableAccessor(message).getUser()).isNull();
            assertThat(mutableAccessor(message).getFirstNativeHeader(AUTHORIZATION)).isNull();
        }

        @Test
        @DisplayName("infrastructure failures propagate")
        void infrastructureFailure_propagates() {
            when(authenticationService.authenticate(RAW_TOKEN))
                    .thenThrow(new DataAccessResourceFailureException("Blacklist store unavailable"));

            assertThatThrownBy(() -> interceptor.preSend(
                    connectMessage(StompCommand.CONNECT, "Bearer " + RAW_TOKEN), channel))
                    .isInstanceOf(DataAccessResourceFailureException.class)
                    .hasMessage("Blacklist store unavailable");
            verify(authenticationService, times(1)).authenticate(RAW_TOKEN);
            verifyNoInteractions(sessionRegistry);
        }
    }

    @Nested
    @DisplayName("frames that skip authentication")
    class SkippedAuthentication {

        @ParameterizedTest
        @EnumSource(value = StompCommand.class, names = {"SEND", "SUBSCRIBE", "UNSUBSCRIBE", "DISCONNECT"})
        @DisplayName("non-CONNECT frames bypass authentication")
        void nonConnectFrame_bypassesAuthentication(StompCommand command) {
            StompHeaderAccessor accessor = StompHeaderAccessor.create(command);
            accessor.setLeaveMutable(true);
            accessor.setSessionId("session-1");
            accessor.setNativeHeader(AUTHORIZATION, "Bearer " + RAW_TOKEN);
            if (command == StompCommand.SEND) {
                accessor.setDestination("/app/orders");
            }
            if (command == StompCommand.SUBSCRIBE) {
                accessor.setDestination("/user/exchange/amq.direct/notifications");
            }
            if (command == StompCommand.SUBSCRIBE || command == StompCommand.UNSUBSCRIBE) {
                accessor.setSubscriptionId("sub-1");
            }
            Message<byte[]> message = message(accessor);

            Message<?> result = interceptor.preSend(message, channel);

            verifyNoInteractions(authenticationService, sessionRegistry);
            assertThat(result).isSameAs(message);
            assertThat(mutableAccessor(result).getUser()).isNull();
            assertThat(mutableAccessor(result).getFirstNativeHeader(AUTHORIZATION))
                    .isEqualTo("Bearer " + RAW_TOKEN);
        }
    }

    private void stubSuccessfulAuthentication(String rawToken, UserPrincipal principal) {
        when(authenticationService.authenticate(rawToken))
                .thenReturn(new JwtAuthenticationResult(principal, TOKEN_ID, EXPIRES_AT));
    }

    private void assertRejected(Message<byte[]> message) {
        assertThatThrownBy(() -> interceptor.preSend(message, channel))
                .isInstanceOf(BadCredentialsException.class);
    }

    private void assertAuthenticated(Message<?> result, long expectedUserId, String expectedAuthority) {
        Authentication authentication = authentication(result);
        assertThat(authentication.getCredentials()).isNull();
        assertThat(authentication.getAuthorities())
                .extracting(authority -> authority.getAuthority())
                .containsExactly(expectedAuthority);
        assertThat(authentication.getPrincipal()).isInstanceOf(WebSocketPrincipal.class);

        WebSocketPrincipal principal = (WebSocketPrincipal) authentication.getPrincipal();
        assertThat(principal.userId()).isEqualTo(expectedUserId);
        assertThat(principal.getName()).isEqualTo(Long.toString(expectedUserId));
        assertThat(authentication.getName()).isEqualTo(Long.toString(expectedUserId));
        assertThat(mutableAccessor(result).getFirstNativeHeader(AUTHORIZATION)).isNull();
    }

    private Authentication authentication(Message<?> message) {
        assertThat(mutableAccessor(message).getUser()).isInstanceOf(Authentication.class);
        return (Authentication) mutableAccessor(message).getUser();
    }

    private Message<byte[]> connectMessage(StompCommand command, String authorization) {
        StompHeaderAccessor accessor = mutableConnectAccessor(command);
        if (authorization != null) {
            accessor.setNativeHeader(AUTHORIZATION, authorization);
        }
        return message(accessor);
    }

    private StompHeaderAccessor mutableConnectAccessor(StompCommand command) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(command);
        accessor.setLeaveMutable(true);
        accessor.setSessionId("session-1");
        return accessor;
    }

    private Message<byte[]> message(StompHeaderAccessor accessor) {
        Message<byte[]> message = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
        StompHeaderAccessor attached = mutableAccessor(message);
        assertThat(attached.isMutable()).isTrue();
        return message;
    }

    private StompHeaderAccessor mutableAccessor(Message<?> message) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        assertThat(accessor).isNotNull();
        return accessor;
    }

    private static UserPrincipal principal(long userId, String username, User.Role role) {
        User user = new User(username, "irrelevant", username + "@example.com", role);
        ReflectionTestUtils.setField(user, "id", userId);
        return UserPrincipal.from(user);
    }
}
