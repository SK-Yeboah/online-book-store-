package com.bookstore.security.websocket;

import java.util.List;

import org.springframework.lang.NonNull;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;

import com.bookstore.security.JwtAuthenticationResult;
import com.bookstore.security.JwtAuthenticationService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
@RequiredArgsConstructor
public class StompAuthenticationInterceptor
        implements ChannelInterceptor {

    private static final String AUTHORIZATION_HEADER =
            "Authorization";

    private static final String BEARER_PREFIX =
            "Bearer ";

    private final JwtAuthenticationService authenticationService;
    private final WebSocketSessionRegistry sessionRegistry;

    @Override
    public Message<?> preSend(
            @NonNull Message<?> message,
            @NonNull MessageChannel channel
    ) {

        // Retrieve the STOMP message headers.
        StompHeaderAccessor accessor =
                MessageHeaderAccessor.getAccessor(
                        message,
                        StompHeaderAccessor.class
                );


        SimpMessageType messageType = SimpMessageHeaderAccessor.getMessageType(message.getHeaders());

        // Authenticate only connection establishment frames.
        if (messageType != SimpMessageType.CONNECT) {
            return message;
        }


        // Reject missing or immutable STOMP headers.
        if (accessor == null || !accessor.isMutable()) {
            throw new BadCredentialsException(
                    "Invalid STOMP connection frame"
            );
        }



        // Extract, validate and remove the Bearer header.
        String token = extractBearerToken(accessor);

         // Retrieve the server-assigned WebSocket session ID.
            String sessionId = accessor.getSessionId();

            if (sessionId == null || sessionId.isBlank()) {
                throw new BadCredentialsException(
                        "WebSocket session ID is required"
                );
            }

        // Authenticate using the centralized service.
        JwtAuthenticationResult result =
                authenticationService.authenticate(token);

        // Retrieve the verified customer's database ID.
        long userId = result.userPrincipal()
                .getUser()
                .getId();

        // Create a lightweight WebSocket identity.
        WebSocketPrincipal principal =
                new WebSocketPrincipal(userId);

        // Preserve the customer's granted authorities.
        UsernamePasswordAuthenticationToken authentication =
                new UsernamePasswordAuthenticationToken(
                        principal,
                        null,
                        result.userPrincipal().getAuthorities()
                );

                // Associate verified authentication details with
        // the existing physical WebSocket connection.
        WebSocketSessionMetadata metadata =
        new WebSocketSessionMetadata(
                sessionId,
                userId,
                result.tokenId(),
                result.expiresAt()
        );

        sessionRegistry.authenticate(metadata);

        // Associate authentication with Spring Security.
        accessor.setUser(authentication);

       

        log.debug(
                "WebSocket authentication successful for user {}",
                userId
        );

        return message;
    }

    /**
     * Extract and validate a single Bearer token.
     * Remove credentials before forwarding the frame.
     */
    private String extractBearerToken(
            StompHeaderAccessor accessor
    ) {

        List<String> headers =
                accessor.removeNativeHeader(AUTHORIZATION_HEADER);

        // Reject missing or duplicate credentials.
        if (headers == null || headers.size() != 1) {
            throw new BadCredentialsException(
                    "A single Authorization header is required"
            );
        }

        String authorization = headers.get(0);

        // Validate the authentication scheme.
        if (authorization == null
                || !authorization.startsWith(BEARER_PREFIX)) {
            throw new BadCredentialsException(
                    "Invalid authorization scheme"
            );
        }

        // Remove the Bearer prefix.
        String token = authorization
                .substring(BEARER_PREFIX.length())
                .trim();

        // Reject empty credentials.
        if (token.isBlank()) {
            throw new BadCredentialsException(
                    "Access token is required"
            );
        }

        return token;
    }
}