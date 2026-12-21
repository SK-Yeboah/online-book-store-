package com.bookstore.security.websocket;

import java.util.Objects;

import org.springframework.lang.NonNull;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;

/**
 * Integrates the physical WebSocket connection lifecycle
 * with the application's session registry.
 */
public class BookstoreWebSocketHandlerDecorator
        extends WebSocketHandlerDecorator {

    private final WebSocketSessionRegistry sessionRegistry;

    public BookstoreWebSocketHandlerDecorator(
            WebSocketHandler delegate,
            WebSocketSessionRegistry sessionRegistry
    ) {
        super(delegate);

        this.sessionRegistry = Objects.requireNonNull(
                sessionRegistry,
                "Session registry is required"
        );
    }

    /**
     * Register the physical connection before Spring
     * begins processing STOMP messages.
     */
    @Override
    public void afterConnectionEstablished(
            @NonNull WebSocketSession session
    ) throws Exception {

        sessionRegistry.register(session);

        try {
            super.afterConnectionEstablished(session);

        } catch (Exception ex) {

            // Avoid retaining a failed connection.
            sessionRegistry.remove(session.getId());

            throw ex;
        }
    }

    /**
     * Remove the session even if Spring encounters
     * an exception during connection cleanup.
     */
    @Override
    public void afterConnectionClosed(
            @NonNull WebSocketSession session,
            @NonNull CloseStatus status
    ) throws Exception {

        try {
            super.afterConnectionClosed(session, status);

        } finally {
            sessionRegistry.remove(session.getId());
        }
    }
}