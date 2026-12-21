package com.bookstore.integration;

import com.bookstore.dto.request.NotificationRequest;
import com.bookstore.dto.response.NotificationResponse;
import com.bookstore.entity.Notification;
import com.bookstore.entity.User;
import com.bookstore.enums.NotificationType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Notification concurrency")
class NotificationConcurrencyIntegrationTest extends AbstractNotificationMySqlTest {

    @Test
    @DisplayName("two concurrent creates of the same business key persist one notification")
    void concurrentCreatesPersistOneNotification() throws Exception {
        AuthenticatedUser user = registerAndLogin("ca");
        NotificationRequest request = new NotificationRequest(
                "Order placed", "Your order is in.", NotificationType.ORDER_PLACED, "order-race");

        List<NotificationResponse> responses = race(2, () ->
                notificationService.createNotification(request, user.user()));

        assertThat(responses).extracting(NotificationResponse::id).containsOnly(responses.get(0).id());
        assertThat(countByKey(user.user().getId(), "ORDER_PLACED:order-race")).isEqualTo(1);
        Notification stored = readCommitted(em -> em.find(Notification.class, responses.get(0).id()));
        assertThat(stored.getTitle()).isEqualTo("Order placed");
        assertThat(stored.getType()).isEqualTo(NotificationType.ORDER_PLACED);
        assertThat(stored.getReferenceId()).isEqualTo("order-race");
        assertThat(stored.getIdempotencyKey()).isEqualTo("ORDER_PLACED:order-race");
        assertThat(stored.isRead()).isFalse();
    }

    @Test
    @DisplayName("concurrent welcome creates keep the single registration welcome")
    void concurrentWelcomeCreatesReuseTheRegistrationRow() throws Exception {
        AuthenticatedUser user = registerAndLogin("cw");
        Long welcomeId = jdbcTemplate.queryForObject(
                "SELECT id FROM notifications WHERE recipient_id = ? AND type = 'WELCOME'",
                Long.class,
                user.user().getId());
        NotificationRequest request = new NotificationRequest(
                "Welcome again", "Second hello", NotificationType.WELCOME, null);

        List<NotificationResponse> responses = race(2, () ->
                notificationService.createNotification(request, user.user()));

        assertThat(responses).extracting(NotificationResponse::id).containsOnly(welcomeId);
        assertThat(countByKey(user.user().getId(), "WELCOME")).isEqualTo(1);
        Notification stored = readCommitted(em -> em.find(Notification.class, welcomeId));
        assertThat(stored.getTitle()).isEqualTo("Welcome to Bookstore");
    }

    @Test
    @DisplayName("ten workers inserting the same key persist one notification")
    void tenWorkersPersistOneNotification() throws Exception {
        AuthenticatedUser user = registerAndLogin("c10");
        NotificationRequest request = new NotificationRequest(
                "Order placed", "Ten racers", NotificationType.ORDER_PLACED, "order-ten");

        List<NotificationResponse> responses = race(10, () ->
                notificationService.createNotification(request, user.user()));

        assertThat(responses).hasSize(10);
        assertThat(responses).extracting(NotificationResponse::id).containsOnly(responses.get(0).id());
        assertThat(countByKey(user.user().getId(), "ORDER_PLACED:order-ten")).isEqualTo(1);
    }

    @Test
    @DisplayName("different recipients can share an idempotency key")
    void differentRecipientsShareTheSameKey() throws Exception {
        AuthenticatedUser first = registerAndLogin("c1");
        AuthenticatedUser second = registerAndLogin("c2");
        NotificationRequest request = new NotificationRequest(
                "Order placed", "Shared reference", NotificationType.ORDER_PLACED, "shared-order");

        NotificationResponse firstResponse = notificationService.createNotification(request, first.user());
        NotificationResponse secondResponse = notificationService.createNotification(request, second.user());

        assertThat(firstResponse.id()).isNotEqualTo(secondResponse.id());
        assertThat(countByKey(first.user().getId(), "ORDER_PLACED:shared-order")).isEqualTo(1);
        assertThat(countByKey(second.user().getId(), "ORDER_PLACED:shared-order")).isEqualTo(1);
    }

    @Test
    @DisplayName("different notification types for one reference stay distinct")
    void differentTypesForTheSameReferenceStayDistinct() throws Exception {
        AuthenticatedUser user = registerAndLogin("ct");
        NotificationResponse placed = notificationService.createNotification(
                new NotificationRequest("Placed", "Placed", NotificationType.ORDER_PLACED, "order-77"),
                user.user());
        NotificationResponse shipped = notificationService.createNotification(
                new NotificationRequest("Shipped", "Shipped", NotificationType.ORDER_SHIPPED, "order-77"),
                user.user());

        assertThat(placed.id()).isNotEqualTo(shipped.id());
        assertThat(countByKey(user.user().getId(), "ORDER_PLACED:order-77")).isEqualTo(1);
        assertThat(countByKey(user.user().getId(), "ORDER_SHIPPED:order-77")).isEqualTo(1);
    }

    @Test
    @DisplayName("different references of one type stay distinct")
    void differentReferencesOfTheSameTypeStayDistinct() throws Exception {
        AuthenticatedUser user = registerAndLogin("cr");
        NotificationResponse first = notificationService.createNotification(
                new NotificationRequest("Placed", "First", NotificationType.ORDER_PLACED, "order-a"),
                user.user());
        NotificationResponse second = notificationService.createNotification(
                new NotificationRequest("Placed", "Second", NotificationType.ORDER_PLACED, "order-b"),
                user.user());

        assertThat(first.id()).isNotEqualTo(second.id());
        assertThat(countByType(user.user().getId(), NotificationType.ORDER_PLACED)).isEqualTo(2);
    }

    @Test
    @DisplayName("case-sensitive reference ids stay distinct")
    void caseSensitiveReferencesStayDistinct() throws Exception {
        AuthenticatedUser user = registerAndLogin("ccase");
        NotificationResponse lower = notificationService.createNotification(
                new NotificationRequest("Placed", "Lower", NotificationType.ORDER_PLACED, "order-a"),
                user.user());
        NotificationResponse upper = notificationService.createNotification(
                new NotificationRequest("Placed", "Upper", NotificationType.ORDER_PLACED, "order-A"),
                user.user());

        assertThat(lower.id()).isNotEqualTo(upper.id());
        assertThat(countByKey(user.user().getId(), "ORDER_PLACED:order-a")).isEqualTo(1);
        assertThat(countByKey(user.user().getId(), "ORDER_PLACED:order-A")).isEqualTo(1);
    }

    @Test
    @DisplayName("separate stock events for one product persist separately and a replay reuses the row")
    void stockEventsStayDistinctUntilTheSameEventIsReplayed() throws Exception {
        AuthenticatedUser user = registerAndLogin("cs");
        NotificationResponse first = notificationService.createNotification(
                stock("book-9", "RESTOCK-1"), user.user());
        NotificationResponse second = notificationService.createNotification(
                stock("book-9", "RESTOCK-2"), user.user());
        NotificationResponse replay = notificationService.createNotification(
                stock("book-9", "RESTOCK-1"), user.user());

        assertThat(first.id()).isNotEqualTo(second.id());
        assertThat(replay.id()).isEqualTo(first.id());
        assertThat(countByType(user.user().getId(), NotificationType.STOCK_AVAILABLE)).isEqualTo(2);
    }

    @Test
    @DisplayName("separate security alerts stay distinct and a replay reuses the row")
    void securityAlertsStayDistinctUntilTheSameEventIsReplayed() throws Exception {
        AuthenticatedUser user = registerAndLogin("csec");
        NotificationResponse first = notificationService.createNotification(
                alert("EVENT-1"), user.user());
        NotificationResponse second = notificationService.createNotification(
                alert("EVENT-2"), user.user());
        NotificationResponse replay = notificationService.createNotification(
                alert("EVENT-1"), user.user());

        assertThat(first.id()).isNotEqualTo(second.id());
        assertThat(replay.id()).isEqualTo(first.id());
        assertThat(countByType(user.user().getId(), NotificationType.SECURITY_ALERT)).isEqualTo(2);
    }

    @Test
    @DisplayName("replaying a read notification keeps its content, read state, and timestamps")
    void replayPreservesAReadNotification() throws Exception {
        AuthenticatedUser user = registerAndLogin("crr");
        NotificationResponse created = notificationService.createNotification(
                new NotificationRequest("Original", "Original body", NotificationType.PAYMENT_SUCCESS, "pay-race"),
                user.user());
        TimestampSnapshot beforeRead = snapshot(created.id());
        notificationService.markAsRead(user.user().getId(), created.id());
        TimestampSnapshot afterRead = snapshot(created.id());

        NotificationResponse replay = notificationService.createNotification(
                new NotificationRequest("Replacement", "Replacement body", NotificationType.PAYMENT_SUCCESS, "pay-race"),
                user.user());

        TimestampSnapshot afterReplay = snapshot(created.id());
        assertThat(replay.id()).isEqualTo(created.id());
        assertThat(afterReplay.title()).isEqualTo("Original");
        assertThat(afterReplay.message()).isEqualTo("Original body");
        assertThat(afterReplay.createdAt()).isEqualTo(beforeRead.createdAt());
        assertThat(afterReplay.updatedAt()).isEqualTo(afterRead.updatedAt());
        assertThat(afterReplay.readAt()).isEqualTo(afterRead.readAt()).isNotNull();
    }

    @Test
    @DisplayName("a foreign-key failure is not treated as a duplicate notification")
    void unrelatedIntegrityFailurePropagates() throws Exception {
        AuthenticatedUser user = registerAndLogin("cfk");
        User ghost = new User("ghost-user", PASSWORD, "ghost@example.com", User.Role.ROLE_USER);
        ReflectionTestUtils.setField(ghost, "id", 9_000_000_000L);

        assertThatThrownBy(() -> notificationService.createNotification(
                new NotificationRequest("Order placed", "Missing recipient", NotificationType.ORDER_PLACED, "ghost-order"),
                ghost))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(countByKey(user.user().getId(), "ORDER_PLACED:ghost-order")).isZero();
        assertThat(countByKey(9_000_000_000L, "ORDER_PLACED:ghost-order")).isZero();
    }

    @Test
    @DisplayName("a rolled-back transaction does not leave the notification")
    void rolledBackCreateDoesNotPersist() throws Exception {
        AuthenticatedUser user = registerAndLogin("crb");
        TransactionTemplate template = new TransactionTemplate(transactionManager);

        template.executeWithoutResult(status -> {
            notificationService.createNotification(
                    new NotificationRequest("Order placed", "Will roll back", NotificationType.ORDER_PLACED, "rollback-order"),
                    user.user());
            status.setRollbackOnly();
        });

        assertThat(countByKey(user.user().getId(), "ORDER_PLACED:rollback-order")).isZero();
    }

    @Test
    @DisplayName("concurrent mark-as-read leaves one read timestamp")
    void concurrentMarkAsReadLeavesOneTimestamp() throws Exception {
        AuthenticatedUser user = registerAndLogin("cb");
        var created = persist(user.user(), NotificationType.ORDER_SHIPPED, "ship-race", "Shipped");
        CyclicBarrier start = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Instant>> workers = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                workers.add(pool.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    return notificationService.markAsRead(user.user().getId(), created.id()).readAt();
                }));
            }
            List<Instant> timestamps = new ArrayList<>();
            List<Throwable> failures = new ArrayList<>();
            for (Future<Instant> worker : workers) {
                try {
                    timestamps.add(worker.get(10, TimeUnit.SECONDS));
                } catch (Exception ex) {
                    failures.add(ex.getCause() == null ? ex : ex.getCause());
                }
            }
            assertThat(failures).isEmpty();
            Notification stored = readCommitted(em -> em.find(Notification.class, created.id()));
            assertThat(stored.isRead()).isTrue();
            assertThat(stored.getReadAt()).isNotNull();
            assertThat(timestamps).containsExactly(stored.getReadAt(), stored.getReadAt());
        } finally {
            pool.shutdownNow();
            assertThat(pool.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        }
    }

    private List<NotificationResponse> race(int workers, Callable<NotificationResponse> work) throws Exception {
        CyclicBarrier start = new CyclicBarrier(workers);
        ExecutorService pool = Executors.newFixedThreadPool(workers);
        try {
            List<Future<NotificationResponse>> tasks = new ArrayList<>();
            for (int i = 0; i < workers; i++) {
                tasks.add(pool.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    return work.call();
                }));
            }
            List<NotificationResponse> responses = new ArrayList<>();
            List<Throwable> failures = new ArrayList<>();
            for (Future<NotificationResponse> task : tasks) {
                try {
                    responses.add(task.get(15, TimeUnit.SECONDS));
                } catch (Exception ex) {
                    failures.add(ex.getCause() == null ? ex : ex.getCause());
                }
            }
            assertThat(failures).isEmpty();
            assertThat(responses).hasSize(workers);
            return responses;
        } finally {
            pool.shutdownNow();
            assertThat(pool.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        }
    }

    private int countByKey(Long recipientId, String idempotencyKey) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM notifications WHERE recipient_id = ? AND idempotency_key = ?",
                Integer.class,
                recipientId,
                idempotencyKey);
        return count == null ? 0 : count;
    }

    private int countByType(Long recipientId, NotificationType type) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM notifications WHERE recipient_id = ? AND type = ?",
                Integer.class,
                recipientId,
                type.name());
        return count == null ? 0 : count;
    }

    private TimestampSnapshot snapshot(Long id) {
        return jdbcTemplate.queryForObject(
                "SELECT title, message, created_at, updated_at, read_at FROM notifications WHERE id = ?",
                (rs, row) -> new TimestampSnapshot(
                        rs.getString("title"),
                        rs.getString("message"),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("updated_at").toInstant(),
                        rs.getTimestamp("read_at") == null ? null : rs.getTimestamp("read_at").toInstant()),
                id);
    }

    private static NotificationRequest stock(String productId, String eventId) {
        return new NotificationRequest(
                "Back in stock", "A book is available", NotificationType.STOCK_AVAILABLE, productId, eventId);
    }

    private static NotificationRequest alert(String eventId) {
        return new NotificationRequest(
                "Security alert", "Sign-in from a new device", NotificationType.SECURITY_ALERT, null, eventId);
    }

    private record TimestampSnapshot(
            String title, String message, Instant createdAt, Instant updatedAt, Instant readAt) {
    }
}
