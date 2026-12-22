package com.bookstore.entity;

import com.bookstore.enums.NotificationType;
import com.bookstore.enums.ReferenceType;
import com.bookstore.dto.response.NotificationResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Notification")
class NotificationTest {

    private static final int MAX_MESSAGE_LENGTH = 1000;

    private final User recipient = new User("sam", "password", "sam@example.com", User.Role.ROLE_USER);

    @Nested
    @DisplayName("happy path")
    class HappyPath {

        @Test
        @DisplayName("stores an order notification and starts unread")
        void storesOrderNotification() {
            Notification notification = notification(
                    "Order placed",
                    "Your order is in.",
                    NotificationType.ORDER_PLACED,
                    "order-42",
                    recipient);

            assertThat(notification.getTitle()).isEqualTo("Order placed");
            assertThat(notification.getMessage()).isEqualTo("Your order is in.");
            assertThat(notification.getType()).isEqualTo(NotificationType.ORDER_PLACED);
            assertThat(notification.getReferenceId()).isEqualTo("order-42");
            assertThat(notification.getReferenceType()).isEqualTo(ReferenceType.ORDER);
            assertThat(notification.getRecipient()).isSameAs(recipient);
            assertThat(notification.getReadAt()).isNull();
            assertThat(notification.isRead()).isFalse();
        }

        @ParameterizedTest
        @EnumSource(value = NotificationType.class, names = {"WELCOME", "SECURITY_ALERT"})
        @DisplayName("accepts a null reference id when the type has no reference")
        void acceptsNullReferenceId(NotificationType type) {
            Notification notification = notification("Hello", "Welcome aboard", type, null, recipient);

            assertThat(notification.getReferenceId()).isNull();
            assertThat(notification.getReferenceType()).isNull();
        }

        @ParameterizedTest
        @EnumSource(
                value = NotificationType.class,
                names = {"WELCOME", "SECURITY_ALERT"},
                mode = EnumSource.Mode.EXCLUDE)
        @DisplayName("keeps the reference id and reference type for linked notifications")
        void storesReference(NotificationType type) {
            Notification notification = notification("Update", "Something changed", type, "ref-1", recipient);

            assertThat(notification.getReferenceId()).isEqualTo("ref-1");
            assertThat(notification.getReferenceType()).isEqualTo(type.getReferenceType());
        }
    }

    @Nested
    @DisplayName("invalid inputs")
    class InvalidInputs {

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {" ", "\t", "\n"})
        @DisplayName("rejects a missing title")
        void rejectsMissingTitle(String title) {
            assertThatThrownBy(() -> notification(title, "body", NotificationType.WELCOME, null, recipient))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Title is required");
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {" ", "\t"})
        @DisplayName("rejects a missing message")
        void rejectsMissingMessage(String message) {
            assertThatThrownBy(() -> notification("Title", message, NotificationType.WELCOME, null, recipient))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Message is required");
        }

        @Test
        @DisplayName("rejects a null type")
        void rejectsNullType() {
            assertThatThrownBy(() -> notification("Title", "body", null, null, recipient))
                    .isInstanceOf(NullPointerException.class)
                    .hasMessage("Type is required");
        }

        @Test
        @DisplayName("rejects a null recipient")
        void rejectsNullRecipient() {
            assertThatThrownBy(() -> notification("Title", "body", NotificationType.WELCOME, null, null))
                    .isInstanceOf(NullPointerException.class)
                    .hasMessage("Recipient is required");
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {" ", "\t"})
        @DisplayName("rejects a missing reference id when the type requires one")
        void rejectsMissingReferenceId(String referenceId) {
            assertThatThrownBy(() -> notification(
                    "Title", "body", NotificationType.ORDER_PLACED, referenceId, recipient))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Reference ID is required for ORDER_PLACED");
        }

        @Test
        @DisplayName("rejects a reference id when the type does not use one")
        void rejectsUnexpectedReferenceId() {
            assertThatThrownBy(() -> notification(
                    "Title", "body", NotificationType.WELCOME, "order-1", recipient))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Reference ID is not allowed for WELCOME");
        }
    }

    @Nested
    @DisplayName("boundary conditions")
    class BoundaryConditions {

        @Test
        @DisplayName("accepts a one-character title and message")
        void acceptsSmallestNonBlankText() {
            Notification notification = notification("T", "M", NotificationType.WELCOME, null, recipient);

            assertThat(notification.getTitle()).isEqualTo("T");
            assertThat(notification.getMessage()).isEqualTo("M");
        }

        @Test
        @DisplayName("accepts a message of exactly 1000 characters")
        void acceptsMessageAtMaxLength() {
            String message = "m".repeat(MAX_MESSAGE_LENGTH);

            Notification notification = notification("Title", message, NotificationType.SECURITY_ALERT, null, recipient);

            assertThat(notification.getMessage()).hasSize(MAX_MESSAGE_LENGTH);
        }

        @Test
        @DisplayName("rejects a message of 1001 characters")
        void rejectsMessagePastMaxLength() {
            String message = "m".repeat(MAX_MESSAGE_LENGTH + 1);

            assertThatThrownBy(() -> notification("Title", message, NotificationType.WELCOME, null, recipient))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Message cannot exceed 1000 characters");
        }

        @Test
        @DisplayName("accepts a one-character reference id")
        void acceptsSmallestReferenceId() {
            Notification notification = notification(
                    "Title", "body", NotificationType.PAYMENT_SUCCESS, "p", recipient);

            assertThat(notification.getReferenceId()).isEqualTo("p");
            assertThat(notification.getReferenceType()).isEqualTo(ReferenceType.PAYMENT);
        }

        @Test
        @DisplayName("treats a whitespace reference id as missing for a linked type")
        void rejectsWhitespaceReferenceId() {
            assertThatThrownBy(() -> notification(
                    "Title", "body", NotificationType.STOCK_AVAILABLE, " ", recipient))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Reference ID is required for STOCK_AVAILABLE");
        }

        @Test
        @DisplayName("treats a whitespace reference id as present for an unlinked type")
        void rejectsWhitespaceReferenceIdWhenNotAllowed() {
            assertThatThrownBy(() -> notification(
                    "Title", "body", NotificationType.SECURITY_ALERT, " ", recipient))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Reference ID is not allowed for SECURITY_ALERT");
        }
    }

    @Nested
    @DisplayName("state transitions")
    class StateTransitions {

        @Test
        @DisplayName("markAsRead records the time and marks the notification read")
        void markAsReadMovesUnreadToRead() {
            Notification notification = notification(
                    "Title", "body", NotificationType.ORDER_SHIPPED, "order-7", recipient);
            Instant before = Instant.now().truncatedTo(ChronoUnit.MICROS);

            notification.markAsRead();

            Instant after = Instant.now().truncatedTo(ChronoUnit.MICROS);
            assertThat(notification.isRead()).isTrue();
            assertThat(notification.getReadAt()).isBetween(before, after);
        }

        @ParameterizedTest
        @CsvSource({
                "2026-12-21T18:05:08.277785591Z, 2026-12-21T18:05:08.277785Z",
                "2026-12-21T18:04:51.426936215Z, 2026-12-21T18:04:51.426936Z",
                "2026-12-21T18:05:08.999999999Z, 2026-12-21T18:05:08.999999Z"
        })
        @DisplayName("first response and replays retain the same microsecond for nanosecond inputs")
        void readTimestampMatchesStoragePrecision(Instant nanoseconds, Instant expected) {
            Notification notification = notification(
                    "Title", "body", NotificationType.ORDER_SHIPPED, "order-7", recipient);

            notification.markAsRead(nanoseconds);
            assertThat(notification.getReadAt()).isEqualTo(expected);
            assertThat(NotificationResponse.from(notification).readAt()).isEqualTo(expected);

            notification.markAsRead(nanoseconds.plusSeconds(1));
            assertThat(NotificationResponse.from(notification).readAt()).isEqualTo(expected);
        }

        @Test
        @DisplayName("a second markAsRead keeps the original read time")
        void markAsReadIsIdempotent() {
            Notification notification = notification(
                    "Title", "body", NotificationType.PAYMENT_REFUNDED, "pay-9", recipient);

            notification.markAsRead();
            Instant firstReadAt = notification.getReadAt();

            notification.markAsRead();

            assertThat(notification.isRead()).isTrue();
            assertThat(notification.getReadAt()).isSameAs(firstReadAt);
        }
    }

    @Test
    @DisplayName("stores a valid idempotency key and rejects null, blank, and oversized keys")
    void validatesIdempotencyKey() {
        Notification valid = notification(
                "Hello", "Welcome", NotificationType.WELCOME, null, recipient, "WELCOME");
        assertThat(valid.getIdempotencyKey()).isEqualTo("WELCOME");

        String maximum = "k".repeat(300);
        assertThat(notification(
                "Hello", "Welcome", NotificationType.WELCOME, null, recipient, maximum)
                .getIdempotencyKey()).hasSize(300);

        assertThatThrownBy(() -> notification(
                "Hello", "Welcome", NotificationType.WELCOME, null, recipient, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Idempotency key is required");
        assertThatThrownBy(() -> notification(
                "Hello", "Welcome", NotificationType.WELCOME, null, recipient, " "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Idempotency key is required");
        assertThatThrownBy(() -> notification(
                "Hello", "Welcome", NotificationType.WELCOME, null, recipient, "k".repeat(301)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Idempotency key cannot exceed 300 characters");
    }

    private static Notification notification(
            String title,
            String message,
            NotificationType type,
            String referenceId,
            User recipient) {
        return notification(title, message, type, referenceId, recipient, "test-key");
    }

    private static Notification notification(
            String title,
            String message,
            NotificationType type,
            String referenceId,
            User recipient,
            String idempotencyKey) {
        return new Notification(title, message, type, referenceId, recipient, idempotencyKey);
    }
}
