package com.bookstore.security.websocket;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.lang.NonNull;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.access.AccessDeniedException;


/**
 * Restricts subscription headers to the bookstore's
 * approved STOMP subscription contract.
 *
 * Prevents clients from controlling RabbitMQ queue
 * creation and broker-specific configuration.
 */

public final class StompSubscriptionHeaderInterceptor implements ChannelInterceptor {

    private static final  Set<String> ALLOWED_HEADERS = Set.of(
        "id",
        "destination",
        "ack",
        "receipt"
    );

    @Override
    public Message<?> preSend(
        @NonNull Message<?> message, 
        @NonNull MessageChannel channel
    ) {

        SimpMessageType messageType = SimpMessageHeaderAccessor.getMessageType(message.getHeaders());

        // Only  inspect subscription messages.
        if (messageType != SimpMessageType.SUBSCRIBE) {
            return message;
        }

        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);

        if (accessor == null) {
            throw new AccessDeniedException("Invalid subscription frame");
        }

        Map<String,  List<String>> headers = accessor.toNativeHeaderMap();

        validateHeaders(headers);
        validateAcknowledgeMode(headers);

        return message;

                
    }

    /**
     * Reject unapproved, duplicate and empty headers
     */
    private void validateHeaders(
        Map<String, List<String>> headers
    ){
        if(!headers.containsKey("destination") || !headers.containsKey("id")) {
            throw new AccessDeniedException("Missing required subscription headers");
        }

        for(var entry : headers.entrySet()){
            String name  = entry.getKey();
            List<String> values = entry.getValue();

            if(!ALLOWED_HEADERS.contains(name)) {
                throw new AccessDeniedException("Unsupported subscription header");
            }

            if(values == null || values.size() !=  1  ||values.get(0) == null || values.get(0).isBlank()) {
                throw new AccessDeniedException("Invalid subscription header value");
            }

        }
    }


    /**
     * The notification MVP supports automatic acknowledgement. only.
     */
    private void validateAcknowledgeMode(
        Map<String, List<String>> headers
    ){
        List<String> acknowledgement = headers.get("ack");

        if(acknowledgement != null  && !"auto".equals(acknowledgement.get(0))) {
            throw new AccessDeniedException("Unsupported acknowledgement mode");
        }

    }
}
