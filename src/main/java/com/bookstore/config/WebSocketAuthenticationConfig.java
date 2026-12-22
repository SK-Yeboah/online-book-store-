package com.bookstore.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.lang.NonNull;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

import com.bookstore.security.websocket.StompAuthenticationInterceptor;

import lombok.RequiredArgsConstructor;

/**
 * Registers STOMP authentication before messaging
 * authorization interceptors.
 */
@Configuration
@ConditionalOnProperty(
        prefix = "bookstore.websocket",
        name = "enabled",
        havingValue = "true"
)
@Order(Ordered.HIGHEST_PRECEDENCE + 99)
@RequiredArgsConstructor
public class WebSocketAuthenticationConfig
        implements WebSocketMessageBrokerConfigurer {

    private final StompAuthenticationInterceptor
            authenticationInterceptor;

    @Override
    public void configureClientInboundChannel(
            @NonNull ChannelRegistration registration
    ) {

        registration.interceptors(authenticationInterceptor);
    }
}