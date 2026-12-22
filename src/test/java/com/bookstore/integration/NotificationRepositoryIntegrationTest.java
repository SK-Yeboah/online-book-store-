package com.bookstore.integration;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Notification schema")
class NotificationRepositoryIntegrationTest extends AbstractNotificationMySqlTest {

    @Test
    @DisplayName("Flyway applied the notifications migration")
    void flywayAppliedNotificationsMigration() {
        Integer applied = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '9' AND success = 1",
                Integer.class);
        assertThat(applied).isEqualTo(1);
    }

    @Test
    @DisplayName("rejects a notification whose recipient does not exist")
    void rejectsUnknownRecipient() {
        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO notifications
                    (created_at, updated_at, title, message, type, recipient_id, idempotency_key)
                VALUES (NOW(6), NOW(6), 'Title', 'Message', 'WELCOME', 999999999, 'WELCOME')
                """)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("rejects a notification with a null title")
    void rejectsNullTitle() throws Exception {
        AuthenticatedUser user = registerAndLogin("ra");

        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO notifications
                    (created_at, updated_at, title, message, type, recipient_id, idempotency_key)
                VALUES (NOW(6), NOW(6), NULL, 'Message', 'WELCOME', ?, 'WELCOME')
                """, user.user().getId()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
