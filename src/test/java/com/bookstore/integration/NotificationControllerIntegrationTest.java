package com.bookstore.integration;

import com.bookstore.enums.NotificationType;
import com.bookstore.security.Jwtutil;
import com.bookstore.security.TokenBlacklist;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;

import javax.crypto.SecretKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.HexFormat;
import java.util.UUID;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("Notification HTTP API")
class NotificationControllerIntegrationTest extends AbstractNotificationMySqlTest {

    private static final String BASE = "/api/v1/notifications";

    @Autowired
    private Jwtutil jwtutil;

    @Autowired
    private TokenBlacklist tokenBlacklist;

    @Value("${jwt.secret}")
    private String jwtSecret;

    private AuthenticatedUser userA;
    private AuthenticatedUser userB;

    @BeforeEach
    void users() throws Exception {
        userA = registerAndLogin("na");
        userB = registerAndLogin("nb");
    }

    @Nested
    @DisplayName("authentication and authorization")
    class Authentication {

        @Test
        @DisplayName("rejects a request with no token")
        void rejectsMissingToken() throws Exception {
            mockMvc.perform(get(BASE)).andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("rejects a malformed token")
        void rejectsMalformedToken() throws Exception {
            mockMvc.perform(get(BASE).header("Authorization", "Bearer not-a-jwt"))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("rejects an expired token")
        void rejectsExpiredToken() throws Exception {
            SecretKey key = Keys.hmacShaKeyFor(HexFormat.of().parseHex(jwtSecret));
            String expired = Jwts.builder()
                    .setSubject(userA.user().getUsername())
                    .setId(UUID.randomUUID().toString())
                    .setIssuedAt(Date.from(Instant.now().minusSeconds(120)))
                    .setExpiration(Date.from(Instant.now().minusSeconds(30)))
                    .signWith(key, SignatureAlgorithm.HS256)
                    .compact();

            mockMvc.perform(get(BASE).header("Authorization", bearer(expired)))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("rejects a revoked access token")
        void rejectsRevokedToken() throws Exception {
            tokenBlacklist.blacklist(jwtutil.extractJti(userA.accessToken()), Duration.ofMinutes(5));

            mockMvc.perform(get(BASE).header("Authorization", bearer(userA.accessToken())))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error").value("Token has been revoked"));
        }

        @Test
        @DisplayName("does not let a recipientId query parameter select another user's inbox")
        void ignoresArbitraryRecipientQueryParameter() throws Exception {
            persist(userB.user(), NotificationType.ORDER_PLACED, "order-b", "B only");

            mockMvc.perform(get(BASE)
                            .header("Authorization", bearer(userA.accessToken()))
                            .param("recipientId", userB.user().getId().toString()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(1))
                    .andExpect(jsonPath("$.content[?(@.referenceId == 'order-b')]").isEmpty());
        }
    }

    @Nested
    @DisplayName("GET /api/v1/notifications")
    class ListNotifications {

        @Test
        @DisplayName("returns only the authenticated user's notifications")
        void returnsOwnNotifications() throws Exception {
            persist(userA.user(), NotificationType.ORDER_PLACED, "order-a", "Order placed");
            persist(userB.user(), NotificationType.PAYMENT_SUCCESS, "pay-b", "B payment");

            mockMvc.perform(get(BASE).header("Authorization", bearer(userA.accessToken())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(2))
                    .andExpect(jsonPath("$.page").value(0))
                    .andExpect(jsonPath("$.size").value(20))
                    .andExpect(jsonPath("$.content[?(@.referenceId == 'order-a')].title").value("Order placed"))
                    .andExpect(jsonPath("$.content[?(@.referenceId == 'order-a')].type").value("ORDER_PLACED"))
                    .andExpect(jsonPath("$.content[?(@.referenceId == 'order-a')].referenceType").value("ORDER"))
                    .andExpect(jsonPath("$.content[?(@.referenceId == 'order-a')].read").value(false))
                    .andExpect(jsonPath("$.content[?(@.title == 'Welcome to Bookstore')].referenceId", contains(nullValue())))
                    .andExpect(jsonPath("$.content[?(@.referenceId == 'pay-b')]").isEmpty())
                    .andExpect(jsonPath("$.content[0].password").doesNotExist())
                    .andExpect(jsonPath("$.content[0].email").doesNotExist());
        }

        @Test
        @DisplayName("returns the registration welcome when the caller has no other notifications")
        void returnsEmptyPage() throws Exception {
            mockMvc.perform(get(BASE).header("Authorization", bearer(userA.accessToken())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(1))
                    .andExpect(jsonPath("$.content[0].title").value("Welcome to Bookstore"))
                    .andExpect(jsonPath("$.content[0].type").value("WELCOME"))
                    .andExpect(jsonPath("$.last").value(true));
        }

        @Test
        @DisplayName("honors page and size")
        void honorsCustomPage() throws Exception {
            persist(userA.user(), NotificationType.ORDER_PLACED, "p-1", "One");
            persist(userA.user(), NotificationType.ORDER_SHIPPED, "p-2", "Two");
            persist(userA.user(), NotificationType.ORDER_DELIVERED, "p-3", "Three");

            mockMvc.perform(get(BASE)
                            .header("Authorization", bearer(userA.accessToken()))
                            .param("page", "1")
                            .param("size", "2"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.page").value(1))
                    .andExpect(jsonPath("$.size").value(2))
                    .andExpect(jsonPath("$.content.length()").value(2))
                    .andExpect(jsonPath("$.totalElements").value(4))
                    .andExpect(jsonPath("$.totalPages").value(2));
        }

        @Test
        @DisplayName("orders equal creation times by id descending")
        void breaksTimestampTiesByIdDescending() throws Exception {
            var first = persist(userA.user(), NotificationType.ORDER_PLACED, "tie-1", "First");
            var second = persist(userA.user(), NotificationType.ORDER_SHIPPED, "tie-2", "Second");
            jdbcTemplate.update(
                    "UPDATE notifications SET created_at = ? WHERE id IN (?, ?)",
                    java.sql.Timestamp.from(Instant.parse("2026-12-15T12:00:00Z")),
                    first.id(),
                    second.id());

            mockMvc.perform(get(BASE).header("Authorization", bearer(userA.accessToken())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content[0].title").value("Welcome to Bookstore"))
                    .andExpect(jsonPath("$.content[1].id").value(second.id()))
                    .andExpect(jsonPath("$.content[2].id").value(first.id()));
        }
    }

    @Nested
    @DisplayName("GET /api/v1/notifications/unread")
    class UnreadList {

        @Test
        @DisplayName("returns only unread notifications for the caller")
        void returnsUnreadOnly() throws Exception {
            var unread = persist(userA.user(), NotificationType.ORDER_PLACED, "unread-1", "Unread");
            var read = persist(userA.user(), NotificationType.ORDER_SHIPPED, "read-1", "Read");
            notificationService.markAsRead(userA.user().getId(), read.id());
            persist(userB.user(), NotificationType.PAYMENT_FAILED, "b-unread", "Other user");

            mockMvc.perform(get(BASE + "/unread")
                            .header("Authorization", bearer(userA.accessToken()))
                            .param("size", "10"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(2))
                    .andExpect(jsonPath("$.content[0].id").value(unread.id()))
                    .andExpect(jsonPath("$.content[0].read").value(false));
        }

        @Test
        @DisplayName("returns an empty page when every notification is read")
        void returnsEmptyWhenAllRead() throws Exception {
            var read = persist(userA.user(), NotificationType.WELCOME, null, "Welcome");
            notificationService.markAsRead(userA.user().getId(), read.id());
            notificationService.markAllAsRead(userA.user().getId());

            mockMvc.perform(get(BASE + "/unread").header("Authorization", bearer(userA.accessToken())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content").isEmpty())
                    .andExpect(jsonPath("$.totalElements").value(0));
        }
    }

    @Nested
    @DisplayName("GET /api/v1/notifications/unread-count")
    class UnreadCount {

        @Test
        @DisplayName("counts only the caller's unread notifications and drops after a read")
        void countsOwnUnreadThenDecreases() throws Exception {
            var first = persist(userA.user(), NotificationType.ORDER_PLACED, "c-1", "One");
            persist(userA.user(), NotificationType.ORDER_SHIPPED, "c-2", "Two");
            var alreadyRead = persist(userA.user(), NotificationType.ORDER_DELIVERED, "c-3", "Three");
            notificationService.markAsRead(userA.user().getId(), alreadyRead.id());
            persist(userB.user(), NotificationType.PAYMENT_SUCCESS, "c-b", "Other");

            mockMvc.perform(get(BASE + "/unread-count").header("Authorization", bearer(userA.accessToken())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$").value(3));

            mockMvc.perform(put(BASE + "/" + first.id() + "/read")
                            .header("Authorization", bearer(userA.accessToken())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.read").value(true))
                    .andExpect(jsonPath("$.readAt").isNotEmpty());

            mockMvc.perform(get(BASE + "/unread-count").header("Authorization", bearer(userA.accessToken())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$").value(2));
        }

        @Test
        @DisplayName("returns zero after the registration welcome has been read")
        void returnsZero() throws Exception {
            notificationService.markAllAsRead(userA.user().getId());

            mockMvc.perform(get(BASE + "/unread-count").header("Authorization", bearer(userA.accessToken())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$").value(0));
        }
    }

    @Nested
    @DisplayName("mark as read")
    class MarkRead {

        @Test
        @DisplayName("PUT persists readAt and a second call keeps that timestamp")
        void putMarksUnreadAndIsIdempotent() throws Exception {
            var created = persist(userA.user(), NotificationType.ORDER_PLACED, "mark-1", "Mark me");

            String body = mockMvc.perform(put(BASE + "/" + created.id() + "/read")
                            .header("Authorization", bearer(userA.accessToken())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(created.id()))
                    .andExpect(jsonPath("$.read").value(true))
                    .andReturn()
                    .getResponse()
                    .getContentAsString();
            String firstReadAt = objectMapper.readTree(body).get("readAt").asText();

            String stored = jdbcTemplate.queryForObject(
                    "SELECT read_at FROM notifications WHERE id = ?",
                    String.class,
                    created.id());
            org.assertj.core.api.Assertions.assertThat(stored).isNotBlank();

            mockMvc.perform(put(BASE + "/" + created.id() + "/read")
                            .header("Authorization", bearer(userA.accessToken())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.readAt").value(firstReadAt));
        }

        @Test
        @DisplayName("PUT rejects a missing notification and leaves other rows unchanged")
        void putRejectsMissingNotification() throws Exception {
            var other = persist(userA.user(), NotificationType.WELCOME, null, "Keep");

            mockMvc.perform(put(BASE + "/999999999/read")
                            .header("Authorization", bearer(userA.accessToken())))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error").value("NOTIFICATION_NOT_FOUND"));

            Integer stillUnread = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM notifications WHERE id = ? AND read_at IS NULL",
                    Integer.class,
                    other.id());
            org.assertj.core.api.Assertions.assertThat(stillUnread).isEqualTo(1);
        }

        @Test
        @DisplayName("PUT does not let user A mark user B's notification")
        void putRejectsAnotherUsersNotification() throws Exception {
            var ownedByB = persist(userB.user(), NotificationType.PAYMENT_SUCCESS, "pay-secret", "B");

            mockMvc.perform(put(BASE + "/" + ownedByB.id() + "/read")
                            .header("Authorization", bearer(userA.accessToken())))
                    .andExpect(status().isNotFound());

            Integer stillUnread = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM notifications WHERE id = ? AND read_at IS NULL",
                    Integer.class,
                    ownedByB.id());
            org.assertj.core.api.Assertions.assertThat(stillUnread).isEqualTo(1);
        }

        @Test
        @DisplayName("PATCH marks the notification identified by the path")
        void patchMarksThePathNotification() throws Exception {
            var created = persist(userA.user(), NotificationType.ORDER_SHIPPED, "patch-1", "Patch me");

            mockMvc.perform(patch(BASE + "/" + created.id() + "/read")
                            .header("Authorization", bearer(userA.accessToken()))
                            .contentType(MediaType.APPLICATION_JSON))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(created.id()))
                    .andExpect(jsonPath("$.read").value(true));
        }
    }

    @Nested
    @DisplayName("PATCH /api/v1/notifications/read-all")
    class MarkAllRead {

        @Test
        @DisplayName("marks only the caller's unread rows and a repeat returns zero")
        void marksOwnUnreadAndLeavesOthers() throws Exception {
            var alreadyRead = persist(userA.user(), NotificationType.SECURITY_ALERT, null, "Already");
            notificationService.markAsRead(userA.user().getId(), alreadyRead.id());
            String originalReadAt = jdbcTemplate.queryForObject(
                    "SELECT CAST(read_at AS CHAR) FROM notifications WHERE id = ?",
                    String.class,
                    alreadyRead.id());

            persist(userA.user(), NotificationType.ORDER_PLACED, "all-1", "One");
            persist(userA.user(), NotificationType.ORDER_SHIPPED, "all-2", "Two");
            var other = persist(userB.user(), NotificationType.PAYMENT_FAILED, "all-b", "B");

            mockMvc.perform(patch(BASE + "/read-all").header("Authorization", bearer(userA.accessToken())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$").value(3));

            Integer aUnread = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM notifications WHERE recipient_id = ? AND read_at IS NULL",
                    Integer.class,
                    userA.user().getId());
            Integer bUnread = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM notifications WHERE id = ? AND read_at IS NULL",
                    Integer.class,
                    other.id());
            String preserved = jdbcTemplate.queryForObject(
                    "SELECT CAST(read_at AS CHAR) FROM notifications WHERE id = ?",
                    String.class,
                    alreadyRead.id());
            org.assertj.core.api.Assertions.assertThat(aUnread).isZero();
            org.assertj.core.api.Assertions.assertThat(bUnread).isEqualTo(1);
            org.assertj.core.api.Assertions.assertThat(preserved).isEqualTo(originalReadAt);

            mockMvc.perform(patch(BASE + "/read-all").header("Authorization", bearer(userA.accessToken())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$").value(0));
            mockMvc.perform(get(BASE + "/unread-count").header("Authorization", bearer(userA.accessToken())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$").value(0));
        }
    }
}
