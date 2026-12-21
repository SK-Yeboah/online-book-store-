package com.bookstore.security.websocket;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketSession;

/**
 * Maintains active WebSocket connections and their
 * associated authentication metadata.
 *
 * Supports session expiration, targeted revocation
 * and multi-device session management.
 */
@Component
public class WebSocketSessionRegistry {

    private final ConcurrentMap<String, SessionEntry> sessions =
            new ConcurrentHashMap<>();

    /**
     * Registers a physical WebSocket connection before
     * STOMP authentication takes place.
     */
    public void register(WebSocketSession session) {

        Objects.requireNonNull(session, "Session is required");

        SessionEntry existing = sessions.putIfAbsent(
                session.getId(),
                new SessionEntry(session, null)
        );

        if (existing != null) {
            throw new IllegalStateException(
                    "WebSocket session already registered"
            );
        }
    }

    /**
     * Associates verified authentication metadata
     * with an existing physical connection.
     */
    public void authenticate(WebSocketSessionMetadata metadata) {

        Objects.requireNonNull(metadata, "Metadata is required");

        sessions.compute(metadata.sessionId(), (id, entry) -> {

            if (entry == null || !entry.session().isOpen()) {
                throw new IllegalStateException(
                        "WebSocket session is unavailable"
                );
            }

            if (entry.metadata() != null) {
                throw new IllegalStateException(
                        "WebSocket session already authenticated"
                );
            }

            return new SessionEntry(
                    entry.session(),
                    metadata
            );
        });
    }

    /**
     * Retrieves a physical WebSocket connection.
     */
    public Optional<WebSocketSession> findBySessionId(
            String sessionId
    ) {
        return Optional.ofNullable(sessions.get(sessionId))
                .map(SessionEntry::session);
    }

    /**
     * Finds all authenticated connections belonging
     * to a particular customer.
     */
    public List<WebSocketSession> findByUserId(long userId) {

        return sessions.values().stream()
                .filter(entry -> entry.metadata() != null)
                .filter(entry ->
                        entry.metadata().userId() == userId)
                .map(SessionEntry::session)
                .toList();
    }

    /**
     * Finds all connections authenticated using
     * a particular access token.
     */
    public List<WebSocketSession> findByTokenId(String tokenId) {

        Objects.requireNonNull(tokenId, "Token ID is required");

        return sessions.values().stream()
                .filter(entry -> entry.metadata() != null)
                .filter(entry ->
                        entry.metadata().tokenId().equals(tokenId))
                .map(SessionEntry::session)
                .toList();
    }

    /**
     * Identifies authenticated sessions whose
     * access tokens have expired.
     */
    public List<WebSocketSession> findExpiredSessions(Instant now) {

        Objects.requireNonNull(now, "Current time is required");

        return sessions.values().stream()
                .filter(entry -> entry.metadata() != null)
                .filter(entry -> entry.metadata().isExpired(now))
                .map(SessionEntry::session)
                .toList();
    }

    /**
     * Removes a disconnected session.
     * Repeated removal is safe.
     */
    public void remove(String sessionId) {
        sessions.remove(sessionId);
    }

    public int size() {
        return sessions.size();
    }

    /**
     * Associates a physical connection with its
     * authentication metadata once verified.
     */
    private record SessionEntry(
            WebSocketSession session,
            WebSocketSessionMetadata metadata
    ) {
    }
}