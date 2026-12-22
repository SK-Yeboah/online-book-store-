package com.bookstore.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.annotation.Order;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import com.bookstore.entity.User;
import com.bookstore.security.JwtAuthenticationResult;
import com.bookstore.security.JwtAuthenticationService;
import com.bookstore.security.UserPrincipal;
import com.bookstore.security.websocket.StompAuthenticationInterceptor;
import com.bookstore.security.websocket.WebSocketPrincipal;
import com.bookstore.security.websocket.WebSocketSessionMetadata;
import com.bookstore.security.websocket.WebSocketSessionRegistry;

@ExtendWith(MockitoExtension.class)
@DisplayName("WebSocketSecurityConfig")
class WebSocketSecurityConfigTest {

    private static final String NOTIFICATIONS = "/user/exchange/amq.direct/notifications";
    private static final String RAW_TOKEN = "raw-access-token";
    private static final String TOKEN_ID = "token-id-1";
    private static final Instant EXPIRES_AT = Instant.now().plusSeconds(900);
    private static final long USER_ID = 3L;
    private static final long OTHER_USER_ID = 4L;

    @Mock
    private JwtAuthenticationService authenticationService;

    @Mock
    private WebSocketSessionRegistry sessionRegistry;

    @Mock
    private MessageChannel channel;

    private List<ChannelInterceptor> securityChain;
    private List<ChannelInterceptor> inboundChain;
    private final AtomicInteger subscriptionIds = new AtomicInteger();

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();

        StompAuthenticationInterceptor authenticationInterceptor =
                new StompAuthenticationInterceptor(authenticationService, sessionRegistry);
        WebSocketAuthenticationConfig authenticationConfig =
                new WebSocketAuthenticationConfig(authenticationInterceptor);
        WebSocketSecurityConfig securityConfig = new WebSocketSecurityConfig();

        RecordingChannelRegistration securityRegistration = new RecordingChannelRegistration();
        securityConfig.configureClientInboundChannel(securityRegistration);
        securityChain = securityRegistration.registeredInterceptors();

        RecordingChannelRegistration inboundRegistration = new RecordingChannelRegistration();
        authenticationConfig.configureClientInboundChannel(inboundRegistration);
        securityConfig.configureClientInboundChannel(inboundRegistration);
        inboundChain = inboundRegistration.registeredInterceptors();
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Nested
    @DisplayName("authentication enforcement")
    class AuthenticationEnforcement {

        @Test
        @DisplayName("authenticated WebSocketPrincipal can CONNECT")
        void authenticatedPrincipal_canConnect() {
            stubSuccessfulAuthentication(USER_ID, User.Role.ROLE_USER);
            Message<byte[]> message = connectMessage("Bearer " + RAW_TOKEN);

            Message<?> result = process(inboundChain, message);

            assertThat(result).isSameAs(message);
            assertThat(mutableStompAccessor(result).getUser()).isInstanceOf(Authentication.class);
            verify(sessionRegistry).authenticate(
                    new WebSocketSessionMetadata("session-1", USER_ID, TOKEN_ID, EXPIRES_AT));
        }

        @Test
        @DisplayName("unauthenticated CONNECT is rejected")
        void unauthenticatedConnect_isRejected() {
            Message<byte[]> message = connectMessage(null);

            assertThatThrownBy(() -> process(inboundChain, message))
                    .isInstanceOf(BadCredentialsException.class);
            verifyNoInteractions(authenticationService, sessionRegistry);
        }

        @Test
        @DisplayName("anonymous authentication is rejected")
        void anonymousAuthentication_isRejected() {
            Message<byte[]> message = subscribeMessage(NOTIFICATIONS, anonymousAuthentication());

            assertDenied(message);
        }

        @Test
        @DisplayName("authenticated principal of an unexpected type is rejected")
        void unexpectedPrincipalType_isRejected() {
            Authentication authentication = new UsernamePasswordAuthenticationToken(
                    "alice",
                    null,
                    List.of(new SimpleGrantedAuthority("ROLE_USER"))
            );

            assertDenied(subscribeMessage(NOTIFICATIONS, authentication));
        }

        @Test
        @DisplayName("missing authentication is rejected")
        void missingAuthentication_isRejected() {
            assertDenied(subscribeMessage(NOTIFICATIONS, null));
        }

        @Test
        @DisplayName("unauthenticated subscription is rejected")
        void unauthenticatedSubscription_isRejected() {
            assertDenied(subscribeMessage(NOTIFICATIONS, null));
        }
    }

    @Nested
    @DisplayName("subscription authorization")
    class SubscriptionAuthorization {

        @Test
        @DisplayName("authenticated customer can subscribe to private notifications")
        void authenticatedCustomer_canSubscribeToNotifications() {
            Message<?> result = process(
                    securityChain,
                    subscribeMessage(NOTIFICATIONS, customer(USER_ID, "ROLE_USER"))
            );

            assertThat(result).isNotNull();
        }

        @ParameterizedTest(name = "rejects subscription to [{0}]")
        @NullAndEmptySource
        @ValueSource(strings = {
                "/user/3/exchange/amq.direct/notifications",
                "/user/4/exchange/amq.direct/notifications",
                "/exchange/amq.direct/notifications",
                "/queue/notifications",
                "/queue/samuel.notifications",
                "/topic/notifications",
                "/user/**",
                "/user/queue/notifications",
                "/user/exchange/amq.direct/notifications/extra",
                " /user/exchange/amq.direct/notifications",
                "/user/exchange/amq.direct/notifications ",
                "/user/exchange/amq.direct/Notifications"
        })
        @DisplayName("rejects destinations outside the notification subscription policy")
        void forbiddenSubscriptionDestination_isRejected(String destination) {
            assertDenied(subscribeMessage(destination, customer(USER_ID, "ROLE_USER")));
        }
    }

    @Nested
    @DisplayName("message publishing restrictions")
    class MessagePublishingRestrictions {

        @ParameterizedTest(name = "rejects SEND to [{0}]")
        @ValueSource(strings = {
                "/user/exchange/amq.direct/notifications",
                "/exchange/amq.direct/notifications",
                "/queue/notifications",
                "/topic/notifications",
                "/app/notifications"
        })
        @DisplayName("authenticated customer cannot publish through STOMP")
        void authenticatedCustomer_cannotSend(String destination) {
            assertDenied(sendMessage(destination, customer(USER_ID, "ROLE_USER")));
        }

        @Test
        @DisplayName("ROLE_ADMIN cannot publish through STOMP")
        void admin_cannotSend() {
            assertDenied(sendMessage("/app/notifications", customer(USER_ID, "ROLE_ADMIN")));
        }
    }

    @Nested
    @DisplayName("connection lifecycle")
    class ConnectionLifecycle {

        @Test
        @DisplayName("authenticated HEARTBEAT is allowed")
        void authenticatedHeartbeat_isAllowed() {
            Message<?> result = process(
                    securityChain,
                    heartbeatMessage(customer(USER_ID, "ROLE_USER"))
            );

            assertThat(result).isNotNull();
        }

        @Test
        @DisplayName("authenticated UNSUBSCRIBE is allowed")
        void authenticatedUnsubscribe_isAllowed() {
            Message<?> result = process(
                    securityChain,
                    commandMessage(StompCommand.UNSUBSCRIBE, NOTIFICATIONS, customer(USER_ID, "ROLE_USER"))
            );

            assertThat(result).isNotNull();
        }

        @Test
        @DisplayName("DISCONNECT is permitted for cleanup")
        void disconnect_isPermittedForCleanup() {
            Message<?> result = process(
                    securityChain,
                    commandMessage(StompCommand.DISCONNECT, null, null)
            );

            assertThat(result).isNotNull();
        }

        @ParameterizedTest(name = "denies unsupported type {0}")
        @ValueSource(strings = {"CONNECT_ACK", "OTHER", "MESSAGE"})
        @DisplayName("unsupported message types are denied by default")
        void unsupportedMessageType_isDenied(String messageType) {
            assertDenied(simpMessage(
                    SimpMessageType.valueOf(messageType),
                    NOTIFICATIONS,
                    customer(USER_ID, "ROLE_USER")
            ));
        }
    }

    @Nested
    @DisplayName("customer identity")
    class CustomerIdentity {

        @Test
        @DisplayName("both customers can subscribe to the permitted logical destination")
        void bothCustomers_canSubscribeToPermittedDestination() {
            assertThat(process(securityChain, subscribeMessage(NOTIFICATIONS, customer(USER_ID, "ROLE_USER"))))
                    .isNotNull();
            assertThat(process(securityChain, subscribeMessage(NOTIFICATIONS, customer(OTHER_USER_ID, "ROLE_USER"))))
                    .isNotNull();
        }

        @Test
        @DisplayName("neither customer can subscribe to an explicitly user-addressed destination")
        void neitherCustomer_canSubscribeToUserAddressedDestination() {
            assertDenied(subscribeMessage(
                    "/user/3/exchange/amq.direct/notifications",
                    customer(USER_ID, "ROLE_USER")
            ));
            assertDenied(subscribeMessage(
                    "/user/4/exchange/amq.direct/notifications",
                    customer(OTHER_USER_ID, "ROLE_USER")
            ));
            assertDenied(subscribeMessage(
                    "/user/4/exchange/amq.direct/notifications",
                    customer(USER_ID, "ROLE_USER")
            ));
            assertDenied(subscribeMessage(
                    "/user/3/exchange/amq.direct/notifications",
                    customer(OTHER_USER_ID, "ROLE_USER")
            ));
        }

        @Test
        @DisplayName("authentication from one message does not leak into another message")
        void authentication_doesNotLeakAcrossMessages() {
            process(securityChain, subscribeMessage(NOTIFICATIONS, customer(USER_ID, "ROLE_USER")));

            assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();

            Message<byte[]> second = subscribeMessage(NOTIFICATIONS, customer(OTHER_USER_ID, "ROLE_USER"));
            Processing processing = preSend(securityChain, second);
            try {
                Authentication current = SecurityContextHolder.getContext().getAuthentication();
                assertThat(current).isNotNull();
                assertThat(current.getPrincipal()).isEqualTo(new WebSocketPrincipal(OTHER_USER_ID));
            } finally {
                processing.complete();
            }
        }

        @Test
        @DisplayName("security context is restored after message processing")
        void securityContext_isRestoredAfterProcessing() {
            Authentication previous = customer(99L, "ROLE_USER");
            SecurityContextHolder.getContext().setAuthentication(previous);

            Message<byte[]> message = subscribeMessage(NOTIFICATIONS, customer(USER_ID, "ROLE_USER"));
            Processing processing = preSend(securityChain, message);
            try {
                assertThat(SecurityContextHolder.getContext().getAuthentication().getPrincipal())
                        .isEqualTo(new WebSocketPrincipal(USER_ID));
            } finally {
                processing.complete();
            }

            assertThat(SecurityContextHolder.getContext().getAuthentication()).isSameAs(previous);
        }
    }

    @Nested
    @DisplayName("interceptor registration")
    class InterceptorRegistration {

        @Test
        @DisplayName("authentication config is ordered before authorization config")
        void authenticationConfig_isOrderedBeforeAuthorizationConfig() {
            Order authenticationOrder = WebSocketAuthenticationConfig.class.getAnnotation(Order.class);
            Order authorizationOrder = WebSocketSecurityConfig.class.getAnnotation(Order.class);

            assertThat(authenticationOrder).isNotNull();
            assertThat(authorizationOrder).isNotNull();
            assertThat(authenticationOrder.value()).isLessThan(authorizationOrder.value());
        }

        @Test
        @DisplayName("inbound chain registers authentication, security context, authorization, then subscription headers")
        void inboundChain_registersExpectedInterceptorOrder() {
            assertThat(inboundChain)
                    .extracting(interceptor -> interceptor.getClass().getName())
                    .containsExactly(
                            StompAuthenticationInterceptor.class.getName(),
                            "org.springframework.security.messaging.context.SecurityContextChannelInterceptor",
                            "org.springframework.security.messaging.access.intercept.AuthorizationChannelInterceptor",
                            "com.bookstore.security.websocket.StompSubscriptionHeaderInterceptor"
                    );
        }

        @Test
        @DisplayName("security config registers the real security context, authorization, and subscription interceptors")
        void securityConfig_registersRealSecurityInterceptors() {
            assertThat(securityChain)
                    .extracting(interceptor -> interceptor.getClass().getName())
                    .containsExactly(
                            "org.springframework.security.messaging.context.SecurityContextChannelInterceptor",
                            "org.springframework.security.messaging.access.intercept.AuthorizationChannelInterceptor",
                            "com.bookstore.security.websocket.StompSubscriptionHeaderInterceptor"
                    );
        }
    }

    private void stubSuccessfulAuthentication(long userId, User.Role role) {
        User user = new User("alice", "irrelevant", "alice@example.com", role);
        ReflectionTestUtils.setField(user, "id", userId);
        UserPrincipal principal = UserPrincipal.from(user);
        when(authenticationService.authenticate(RAW_TOKEN))
                .thenReturn(new JwtAuthenticationResult(principal, TOKEN_ID, EXPIRES_AT));
    }

    private void assertDenied(Message<?> message) {
        assertThatThrownBy(() -> process(securityChain, message))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessage("Access Denied");
    }

    private Message<?> process(List<ChannelInterceptor> chain, Message<?> message) {
        Processing processing = preSend(chain, message);
        try {
            return processing.message();
        } finally {
            processing.complete();
        }
    }

    private Processing preSend(List<ChannelInterceptor> chain, Message<?> message) {
        List<ChannelInterceptor> invoked = new ArrayList<>();
        Message<?> current = message;
        try {
            for (ChannelInterceptor interceptor : chain) {
                current = interceptor.preSend(current, channel);
                invoked.add(interceptor);
                if (current == null) {
                    break;
                }
            }
            return new Processing(invoked, current, null);
        } catch (RuntimeException ex) {
            return new Processing(invoked, current, ex);
        }
    }

    private Message<byte[]> connectMessage(String authorization) {
        StompHeaderAccessor accessor = mutableAccessor(StompCommand.CONNECT);
        if (authorization != null) {
            accessor.setNativeHeader("Authorization", authorization);
        }
        return stompMessage(accessor);
    }

    private Message<byte[]> subscribeMessage(String destination, Authentication authentication) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        accessor.setLeaveMutable(true);
        accessor.setSessionId("session-1");
        accessor.setSubscriptionId("sub-" + subscriptionIds.incrementAndGet());
        if (destination != null) {
            accessor.setDestination(destination);
        }
        if (authentication != null) {
            accessor.setUser(authentication);
        }
        return stompMessage(accessor);
    }

    private Message<byte[]> sendMessage(String destination, Authentication authentication) {
        return commandMessage(StompCommand.SEND, destination, authentication);
    }

    private Message<byte[]> heartbeatMessage(Authentication authentication) {
        StompHeaderAccessor accessor = StompHeaderAccessor.createForHeartbeat();
        accessor.setLeaveMutable(true);
        accessor.setSessionId("session-1");
        if (authentication != null) {
            accessor.setUser(authentication);
        }
        return stompMessage(accessor);
    }

    private Message<byte[]> commandMessage(
            StompCommand command,
            String destination,
            Authentication authentication
    ) {
        StompHeaderAccessor accessor = mutableAccessor(command);
        if (destination != null) {
            accessor.setDestination(destination);
        }
        if (authentication != null) {
            accessor.setUser(authentication);
        }
        return stompMessage(accessor);
    }

    private Message<byte[]> simpMessage(
            SimpMessageType messageType,
            String destination,
            Authentication authentication
    ) {
        SimpMessageHeaderAccessor accessor = SimpMessageHeaderAccessor.create(messageType);
        accessor.setLeaveMutable(true);
        accessor.setSessionId("session-1");
        if (destination != null) {
            accessor.setDestination(destination);
        }
        if (authentication != null) {
            accessor.setUser(authentication);
        }
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private StompHeaderAccessor mutableAccessor(StompCommand command) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(command);
        accessor.setLeaveMutable(true);
        accessor.setSessionId("session-1");
        return accessor;
    }

    private Message<byte[]> stompMessage(StompHeaderAccessor accessor) {
        Message<byte[]> message = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
        assertThat(MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class)).isNotNull();
        return message;
    }

    private StompHeaderAccessor mutableStompAccessor(Message<?> message) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        assertThat(accessor).isNotNull();
        return accessor;
    }

    private static Authentication customer(long userId, String authority) {
        return new UsernamePasswordAuthenticationToken(
                new WebSocketPrincipal(userId),
                null,
                List.of(new SimpleGrantedAuthority(authority))
        );
    }

    private static Authentication anonymousAuthentication() {
        return new AnonymousAuthenticationToken(
                "key",
                "anonymous",
                AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS")
        );
    }

    private static final class RecordingChannelRegistration extends ChannelRegistration {
        List<ChannelInterceptor> registeredInterceptors() {
            return List.copyOf(getInterceptors());
        }
    }

    private final class Processing {
        private final List<ChannelInterceptor> invoked;
        private final Message<?> message;
        private final RuntimeException failure;
        private boolean completed;

        private Processing(
                List<ChannelInterceptor> invoked,
                Message<?> message,
                RuntimeException failure
        ) {
            this.invoked = invoked;
            this.message = message;
            this.failure = failure;
        }

        private Message<?> message() {
            if (failure != null) {
                throw failure;
            }
            return message;
        }

        private void complete() {
            if (completed) {
                return;
            }
            completed = true;
            Exception completionFailure = failure;
            for (int i = invoked.size() - 1; i >= 0; i--) {
                invoked.get(i).afterSendCompletion(message, channel, completionFailure == null, completionFailure);
            }
        }
    }
}
