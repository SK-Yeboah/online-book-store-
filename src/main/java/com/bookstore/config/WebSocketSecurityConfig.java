package com.bookstore.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.lang.NonNull;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.messaging.access.intercept.AuthorizationChannelInterceptor;
import org.springframework.security.messaging.context.SecurityContextChannelInterceptor;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

import com.bookstore.security.websocket.StompSubscriptionHeaderInterceptor;
import com.bookstore.security.websocket.WebSocketPrincipal;

/**
 * Defines inbound WebSocket messaging authorization rules.
 *
 * Customers can subscribe to their private notifications.
 * Client-side message publishing is prohibited.
 */
@Configuration
@ConditionalOnProperty(
        prefix = "bookstore.websocket",
        name = "enabled",
        havingValue = "true"
)
@Order(Ordered.HIGHEST_PRECEDENCE + 100)
public class WebSocketSecurityConfig implements WebSocketMessageBrokerConfigurer {

    private static final String NOTIFICATION_DESTINATION = "/user/exchange/amq.direct/notifications";
    
    @Override
    public void configureClientInboundChannel(
            @NonNull ChannelRegistration registration
    ) {
        AuthorizationChannelInterceptor authorizationInterceptor =
                new AuthorizationChannelInterceptor(
                        authorizationManager()
                );
        registration.interceptors(
                    new SecurityContextChannelInterceptor(),
                    authorizationInterceptor,
                    new StompSubscriptionHeaderInterceptor()
            );
    }

    /**
     * Evaluate the authenticated identity and permitted
     * operations for every incoming message.
     */
    private AuthorizationManager<Message<?>> authorizationManager() {

        return (authentication, message) -> {

            SimpMessageType messageType =
                    SimpMessageHeaderAccessor.getMessageType(
                            message.getHeaders()
                    );

            // Allow connection cleanup.
            if (messageType == SimpMessageType.DISCONNECT) {
                return new AuthorizationDecision(true);
            }

            // Require our authenticated WebSocket identity.
            var auth = authentication.get();

            if (auth == null
                    || !auth.isAuthenticated()
                    || !(auth.getPrincipal()
                            instanceof WebSocketPrincipal)) {

                return new AuthorizationDecision(false);
            }

            if (messageType == null) {
                return new AuthorizationDecision(false);
            }

            boolean permitted = switch (messageType) {

                case CONNECT,
                     HEARTBEAT,
                     UNSUBSCRIBE -> true;

                case SUBSCRIBE ->
                        isAllowedSubscription(message);

                default -> false;
            };

            return new AuthorizationDecision(permitted);
        };
    }

    /**
     * Only permit the customer's private notification
     * subscription destination.
     */
    private boolean isAllowedSubscription(Message<?> message) {

        String destination =
                SimpMessageHeaderAccessor.getDestination(
                        message.getHeaders()
                );

        return NOTIFICATION_DESTINATION.equals(destination);
    }
}
