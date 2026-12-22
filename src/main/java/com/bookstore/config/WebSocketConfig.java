package com.bookstore.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.lang.NonNull;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketTransportRegistration;
import org.springframework.beans.factory.annotation.Value;
import lombok.RequiredArgsConstructor;
import com.bookstore.security.websocket.BookstoreWebSocketHandlerDecorator;
import com.bookstore.security.websocket.WebSocketSessionRegistry;

@Configuration
@ConditionalOnProperty(prefix = "bookstore.websocket", name = "enabled", havingValue = "true")
@EnableWebSocketMessageBroker
@EnableConfigurationProperties(WebSocketRelayProperties.class)
@RequiredArgsConstructor
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    private final WebSocketRelayProperties relayProperties;
    private final TrustedOriginProperties trustedOriginProperties;
    private final WebSocketSessionRegistry sessionRegistry;

     //First-message timeout configuration.
     @Value("${bookstore.websocket.first-message-timeout-ms:10000}")
     private int firstMessageTimeoutMs;

    @Override
    public void registerStompEndpoints(@NonNull StompEndpointRegistry registry) {
        registry.addEndpoint("/ws")
                .setAllowedOrigins(trustedOriginProperties.getAllowedOrigins().toArray(String[]::new));
    }

    @Override
    public void configureMessageBroker(@NonNull MessageBrokerRegistry registry) {
        registry.setUserDestinationPrefix("/user");

        registry.enableStompBrokerRelay("/exchange")
                .setRelayHost(relayProperties.host())
                .setRelayPort(relayProperties.port())
                .setVirtualHost(relayProperties.virtualHost())
                .setClientLogin(relayProperties.username())
                .setClientPasscode(relayProperties.password())
                .setSystemLogin(relayProperties.username())
                .setSystemPasscode(relayProperties.password());
    }

    // Add this method below configureMessageBroker().
    @Override
    public void configureWebSocketTransport(
            @NonNull WebSocketTransportRegistration registration
    ) {
            registration.setTimeToFirstMessage(firstMessageTimeoutMs);
        registration.addDecoratorFactory(
            handler -> new BookstoreWebSocketHandlerDecorator(
                    handler,
                    sessionRegistry
            )
        );
    }
}
