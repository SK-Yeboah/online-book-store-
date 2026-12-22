package com.bookstore.integration;

import com.bookstore.dto.request.NotificationRequest;
import com.bookstore.dto.response.NotificationResponse;
import com.bookstore.entity.Notification;
import com.bookstore.entity.User;
import com.bookstore.enums.NotificationType;
import com.bookstore.enums.ReferenceType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("NotificationService persistence")
class NotificationServiceIntegrationTest extends AbstractNotificationMySqlTest {

    @Test
    @DisplayName("persists a linked notification as unread with a generated id and timestamp")
    void persistsLinkedNotification() throws Exception {
        AuthenticatedUser user = registerAndLogin("sa");

        NotificationResponse created = persist(user.user(), NotificationType.ORDER_PLACED, "order-77", "Placed");

        assertThat(created.id()).isNotNull();
        assertThat(created.read()).isFalse();
        assertThat(created.readAt()).isNull();
        assertThat(created.createdAt()).isNotNull();
        assertThat(created.referenceType()).isEqualTo(ReferenceType.ORDER);
        assertThat(created.type()).isEqualTo(NotificationType.ORDER_PLACED);

        Notification stored = readCommitted(em -> {
            Notification found = em.find(Notification.class, created.id());
            found.getRecipient().getId();
            return found;
        });
        assertThat(stored.getRecipient().getId()).isEqualTo(user.user().getId());
        assertThat(stored.getType()).isEqualTo(NotificationType.ORDER_PLACED);
        assertThat(stored.getReferenceId()).isEqualTo("order-77");
        assertThat(stored.isRead()).isFalse();
    }

    @Test
    @DisplayName("persists a notification that has no reference id")
    void persistsStandaloneNotification() throws Exception {
        AuthenticatedUser user = registerAndLogin("sb");

        NotificationResponse created = persist(user.user(), NotificationType.WELCOME, null, "Welcome");

        Notification stored = readCommitted(em -> em.find(Notification.class, created.id()));
        assertThat(stored.getReferenceId()).isNull();
        assertThat(stored.getReferenceType()).isNull();
        assertThat(stored.isRead()).isFalse();
    }

    @Test
    @DisplayName("allows two types to reference the same business id")
    void allowsDistinctTypesForTheSameReference() throws Exception {
        AuthenticatedUser user = registerAndLogin("sc");

        persist(user.user(), NotificationType.ORDER_PLACED, "order-9", "Placed");
        persist(user.user(), NotificationType.ORDER_SHIPPED, "order-9", "Shipped");

        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM notifications WHERE recipient_id = ? AND reference_id = ?",
                Integer.class,
                user.user().getId(),
                "order-9");
        assertThat(count).isEqualTo(2);
    }

    @Test
    @DisplayName("returns the existing row when the same recipient, type, and reference are saved again")
    void returnsExistingDuplicate() throws Exception {
        AuthenticatedUser user = registerAndLogin("sd");
        NotificationResponse first = persist(user.user(), NotificationType.PAYMENT_SUCCESS, "pay-1", "Paid");

        NotificationResponse second = notificationService.createNotification(
                new NotificationRequest("Paid again", "duplicate", NotificationType.PAYMENT_SUCCESS, "pay-1"),
                user.user());

        assertThat(second.id()).isEqualTo(first.id());
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM notifications WHERE recipient_id = ? AND reference_id = 'pay-1'",
                Integer.class,
                user.user().getId());
        assertThat(count).isEqualTo(1);
    }

    @Test
    @DisplayName("rejects invalid notification data without inserting a row")
    void rejectsInvalidData() throws Exception {
        AuthenticatedUser user = registerAndLogin("se");

        assertThatThrownBy(() -> notificationService.createNotification(
                new NotificationRequest(" ", "body", NotificationType.WELCOME, null),
                user.user()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Title is required");

        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM notifications WHERE recipient_id = ?",
                Integer.class,
                user.user().getId());
        // Registration already committed the welcome notification. The rejected row must not be added.
        assertThat(count).isEqualTo(1);
        String title = jdbcTemplate.queryForObject(
                "SELECT title FROM notifications WHERE recipient_id = ?",
                String.class,
                user.user().getId());
        assertThat(title).isEqualTo("Welcome to Bookstore");
    }

    @Test
    @DisplayName("rejects a recipient that has not been saved")
    void rejectsMissingRecipient() {
        User unsaved = new User("ghost", "password", "ghost@example.com", User.Role.ROLE_USER);

        assertThatThrownBy(() -> notificationService.createNotification(
                new NotificationRequest("Hello", "Welcome", NotificationType.WELCOME, null),
                unsaved))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Recipient is required");
    }

    @Test
    @DisplayName("rolls back a notification insert when the recipient foreign key does not exist")
    void rollsBackWhenRecipientDoesNotExist() {
        User ghost = new User("ghost", "password", "ghost2@example.com", User.Role.ROLE_USER);
        ReflectionTestUtils.setField(ghost, "id", 9_999_999L);

        assertThatThrownBy(() -> notificationService.createNotification(
                new NotificationRequest("Order", "Missing user", NotificationType.ORDER_PLACED, "missing-user"),
                ghost))
                .isInstanceOf(DataIntegrityViolationException.class);

        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM notifications WHERE reference_id = 'missing-user'",
                Integer.class);
        assertThat(count).isZero();
    }

    @Test
    @DisplayName("persists readAt through dirty checking and keeps it on a second mark")
    void dirtyCheckingPersistsReadAt() throws Exception {
        AuthenticatedUser user = registerAndLogin("sf");
        NotificationResponse created = persist(user.user(), NotificationType.ORDER_DELIVERED, "del-1", "Delivered");

        NotificationResponse read = notificationService.markAsRead(user.user().getId(), created.id());
        Notification stored = readCommitted(em -> em.find(Notification.class, created.id()));
        assertThat(stored.getReadAt()).isNotNull();
        assertThat(stored.getReadAt()).isEqualTo(read.readAt());

        Instant original = stored.getReadAt();
        notificationService.markAsRead(user.user().getId(), created.id());
        Notification again = readCommitted(em -> em.find(Notification.class, created.id()));
        assertThat(again.getReadAt()).isEqualTo(original);
    }

    @Test
    @DisplayName("bulk mark clears the persistence context so a later read sees the database")
    void bulkUpdateIsVisibleAfterThePersistenceContextIsCleared() throws Exception {
        AuthenticatedUser user = registerAndLogin("sg");
        NotificationResponse created = persist(user.user(), NotificationType.STOCK_AVAILABLE, "book-1", "In stock");

        int updated = notificationService.markAllAsRead(user.user().getId());

        // The registration welcome is unread as well, so both rows are updated.
        assertThat(updated).isEqualTo(2);
        Notification stored = readCommitted(em -> em.find(Notification.class, created.id()));
        assertThat(stored.isRead()).isTrue();
    }
}
