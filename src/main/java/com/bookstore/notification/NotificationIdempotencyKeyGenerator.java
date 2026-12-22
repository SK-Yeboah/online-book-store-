package com.bookstore.notification;

import org.springframework.stereotype.Component;

import com.bookstore.dto.request.NotificationRequest;
import com.bookstore.enums.NotificationType;

@Component
public class NotificationIdempotencyKeyGenerator {

    static final int MAX_IDEMPOTENCY_KEY_LENGTH = 300;

    public String generate(NotificationRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Notification request is required");
        }
        NotificationType type = request.type();
        if (type == null) {
            throw new IllegalArgumentException("Notification type is required");
        }

        String key = switch (type) {
            case WELCOME -> welcomeKey(request);
            case ORDER_PLACED, ORDER_SHIPPED, ORDER_DELIVERED, ORDER_CANCELLED, PAYMENT_SUCCESS ->
                    referenceKey(request);
            case ORDER_RETURNED, PAYMENT_FAILED, PAYMENT_REFUNDED, STOCK_AVAILABLE, SECURITY_ALERT ->
                    eventKey(request);
        };

        if (key.length() > MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw new IllegalArgumentException(
                    "Idempotency key cannot exceed " + MAX_IDEMPOTENCY_KEY_LENGTH + " characters");
        }
        return key;
    }

    private static String welcomeKey(NotificationRequest request) {
        rejectReference(request);
        return NotificationType.WELCOME.name();
    }

    private static String referenceKey(NotificationRequest request) {
        String referenceId = requiredReference(request);
        return request.type().name() + ":" + referenceId;
    }

    private static String eventKey(NotificationRequest request) {
        if (request.type().getReferenceType() == null) {
            rejectReference(request);
        } else {
            requiredReference(request);
        }
        String eventId = request.eventId();
        if (eventId == null || eventId.isBlank()) {
            throw new IllegalArgumentException("Event ID is required for " + request.type().name());
        }
        return request.type().name() + ":" + eventId;
    }

    private static String requiredReference(NotificationRequest request) {
        String referenceId = request.referenceId();
        if (referenceId == null || referenceId.isBlank()) {
            throw new IllegalArgumentException("Reference ID is required for " + request.type().name());
        }
        return referenceId;
    }

    private static void rejectReference(NotificationRequest request) {
        if (request.referenceId() != null) {
            throw new IllegalArgumentException(
                    "Reference ID is not allowed for " + request.type().name());
        }
    }
}
