package com.bookstore.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import com.bookstore.dto.request.NotificationRequest;
import com.bookstore.enums.NotificationType;

class NotificationIdempotencyKeyGeneratorTest {

    private final NotificationIdempotencyKeyGenerator generator = new NotificationIdempotencyKeyGenerator();

    @Test
    void welcomeKeyIsConstant() {
        assertThat(generator.generate(request(NotificationType.WELCOME, null, null))).isEqualTo("WELCOME");
    }

    @ParameterizedTest
    @EnumSource(value = NotificationType.class, names = {
            "ORDER_PLACED", "ORDER_SHIPPED", "ORDER_DELIVERED", "ORDER_CANCELLED", "PAYMENT_SUCCESS"
    })
    void resourceKeyUsesTypeAndReference(NotificationType type) {
        assertThat(generator.generate(request(type, "1001", "ignored-event")))
                .isEqualTo(type.name() + ":1001");
    }

    @ParameterizedTest
    @EnumSource(value = NotificationType.class, names = {
            "ORDER_RETURNED", "PAYMENT_FAILED", "PAYMENT_REFUNDED", "STOCK_AVAILABLE"
    })
    void occurrenceKeyUsesTypeAndEvent(NotificationType type) {
        assertThat(generator.generate(request(type, "resource-1", "EVENT-100")))
                .isEqualTo(type.name() + ":EVENT-100");
    }

    @Test
    void securityAlertUsesTheEventId() {
        assertThat(generator.generate(request(NotificationType.SECURITY_ALERT, null, "EVENT-100")))
                .isEqualTo("SECURITY_ALERT:EVENT-100");
    }

    @Test
    void identicalInputsProduceTheSameKey() {
        NotificationRequest first = request(NotificationType.ORDER_PLACED, "1001", null);
        NotificationRequest second = request(NotificationType.ORDER_PLACED, "1001", "other-title-is-not-used");
        assertThat(generator.generate(first)).isEqualTo(generator.generate(second));
    }

    @Test
    void differentResourcesAndTypesProduceDifferentKeys() {
        assertThat(generator.generate(request(NotificationType.ORDER_PLACED, "1001", null)))
                .isNotEqualTo(generator.generate(request(NotificationType.ORDER_PLACED, "1002", null)));
        assertThat(generator.generate(request(NotificationType.ORDER_PLACED, "1001", null)))
                .isNotEqualTo(generator.generate(request(NotificationType.ORDER_SHIPPED, "1001", null)));
    }

    @Test
    void differentRestockAndSecurityEventsProduceDifferentKeys() {
        assertThat(generator.generate(request(NotificationType.STOCK_AVAILABLE, "book-9", "RESTOCK-1")))
                .isNotEqualTo(generator.generate(request(NotificationType.STOCK_AVAILABLE, "book-9", "RESTOCK-2")));
        assertThat(generator.generate(request(NotificationType.SECURITY_ALERT, null, "EVENT-1")))
                .isNotEqualTo(generator.generate(request(NotificationType.SECURITY_ALERT, null, "EVENT-2")));
    }

    @ParameterizedTest
    @EnumSource(NotificationType.class)
    void everyTypeHasAStableRule(NotificationType type) {
        String referenceId = type.getReferenceType() == null ? null : "resource-1";
        String eventId = switch (type) {
            case ORDER_RETURNED, PAYMENT_FAILED, PAYMENT_REFUNDED, STOCK_AVAILABLE, SECURITY_ALERT -> "EVENT-1";
            default -> null;
        };
        String first = generator.generate(request(type, referenceId, eventId));
        String second = generator.generate(request(type, referenceId, eventId));
        assertThat(first).isEqualTo(second).hasSizeLessThanOrEqualTo(300);
    }

    @Test
    void rejectsANullRequestAndANullType() {
        assertThatThrownBy(() -> generator.generate(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Notification request is required");
        assertThatThrownBy(() -> generator.generate(request(null, "1", "EVENT-1")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Notification type is required");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t"})
    void rejectsAMissingReferenceWhenOneIsRequired(String referenceId) {
        assertThatThrownBy(() -> generator.generate(request(NotificationType.ORDER_PLACED, referenceId, null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Reference ID is required for ORDER_PLACED");
        assertThatThrownBy(() -> generator.generate(
                request(NotificationType.STOCK_AVAILABLE, referenceId, "RESTOCK-1")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Reference ID is required for STOCK_AVAILABLE");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t"})
    void rejectsAMissingEventWhenOneIsRequired(String eventId) {
        assertThatThrownBy(() -> generator.generate(
                request(NotificationType.PAYMENT_FAILED, "pay-1", eventId)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Event ID is required for PAYMENT_FAILED");
        assertThatThrownBy(() -> generator.generate(
                request(NotificationType.SECURITY_ALERT, null, eventId)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Event ID is required for SECURITY_ALERT");
    }

    @Test
    void rejectsAReferenceOnWelcomeAndSecurityAlert() {
        assertThatThrownBy(() -> generator.generate(request(NotificationType.WELCOME, "user-1", null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Reference ID is not allowed for WELCOME");
        assertThatThrownBy(() -> generator.generate(
                request(NotificationType.SECURITY_ALERT, "session-1", "EVENT-1")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Reference ID is not allowed for SECURITY_ALERT");
    }

    @Test
    void rejectsAnOversizedKey() {
        String referenceId = "r".repeat(290);
        assertThatThrownBy(() -> generator.generate(request(NotificationType.ORDER_PLACED, referenceId, null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Idempotency key cannot exceed 300 characters");
    }

    private static NotificationRequest request(NotificationType type, String referenceId, String eventId) {
        return new NotificationRequest("Title", "Message", type, referenceId, eventId);
    }
}
