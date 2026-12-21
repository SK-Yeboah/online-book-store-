package com.bookstore.integration;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Flyway already applied V10 to the empty Testcontainers database before these checks.
 * The fixture table repeats the backfill against rows shaped like the pre-V10 table,
 * including historical duplicates that must fail the unique constraint instead of being deleted.
 */
@DisplayName("Notification idempotency migration")
class NotificationIdempotencyMigrationTest extends AbstractNotificationMySqlTest {

    @Test
    @DisplayName("the empty database receives a case-sensitive per-recipient unique key")
    void emptyDatabaseHasTheConstraint() {
        String collation = jdbcTemplate.queryForObject(
                """
                SELECT COLLATION_NAME
                FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE()
                  AND TABLE_NAME = 'notifications'
                  AND COLUMN_NAME = 'idempotency_key'
                """,
                String.class);
        Integer nullable = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE()
                  AND TABLE_NAME = 'notifications'
                  AND COLUMN_NAME = 'idempotency_key'
                  AND IS_NULLABLE = 'NO'
                  AND CHARACTER_MAXIMUM_LENGTH = 300
                """,
                Integer.class);
        Integer constraint = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM information_schema.TABLE_CONSTRAINTS
                WHERE TABLE_SCHEMA = DATABASE()
                  AND TABLE_NAME = 'notifications'
                  AND CONSTRAINT_NAME = 'uk_notification_recipient_idempotency'
                  AND CONSTRAINT_TYPE = 'UNIQUE'
                """,
                Integer.class);

        assertThat(collation).isEqualTo("utf8mb4_bin");
        assertThat(nullable).isEqualTo(1);
        assertThat(constraint).isEqualTo(1);
    }

    @Test
    @DisplayName("backfill keeps welcome, linked, repeatable, and duplicate rows without deleting them")
    void backfillAssignsStableKeysAndRefusesDuplicateWelcomes() {
        jdbcTemplate.execute("DROP TABLE IF EXISTS notification_backfill_fixture");
        jdbcTemplate.execute("""
                CREATE TABLE notification_backfill_fixture (
                    id BIGINT NOT NULL,
                    type VARCHAR(32) NOT NULL,
                    reference_id VARCHAR(255) NULL,
                    recipient_id BIGINT NOT NULL,
                    idempotency_key VARCHAR(300) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL
                )
                """);
        jdbcTemplate.update(
                "INSERT INTO notification_backfill_fixture (id, type, reference_id, recipient_id) VALUES (?,?,?,?)",
                1L, "WELCOME", null, 10L);
        jdbcTemplate.update(
                "INSERT INTO notification_backfill_fixture (id, type, reference_id, recipient_id) VALUES (?,?,?,?)",
                2L, "ORDER_PLACED", "1001", 10L);
        jdbcTemplate.update(
                "INSERT INTO notification_backfill_fixture (id, type, reference_id, recipient_id) VALUES (?,?,?,?)",
                3L, "PAYMENT_FAILED", "pay-9", 10L);
        jdbcTemplate.update(
                "INSERT INTO notification_backfill_fixture (id, type, reference_id, recipient_id) VALUES (?,?,?,?)",
                4L, "STOCK_AVAILABLE", "book-3", 10L);
        jdbcTemplate.update(
                "INSERT INTO notification_backfill_fixture (id, type, reference_id, recipient_id) VALUES (?,?,?,?)",
                5L, "WELCOME", null, 11L);
        jdbcTemplate.update(
                "INSERT INTO notification_backfill_fixture (id, type, reference_id, recipient_id) VALUES (?,?,?,?)",
                6L, "WELCOME", null, 10L);

        jdbcTemplate.update("""
                UPDATE notification_backfill_fixture
                SET idempotency_key = CASE
                    WHEN type = 'WELCOME' THEN 'WELCOME'
                    WHEN type IN (
                            'ORDER_PLACED',
                            'ORDER_SHIPPED',
                            'ORDER_DELIVERED',
                            'ORDER_CANCELLED',
                            'PAYMENT_SUCCESS')
                         AND reference_id IS NOT NULL
                         AND CHAR_LENGTH(TRIM(reference_id)) > 0
                        THEN CONCAT(type, ':', reference_id)
                    ELSE CONCAT('LEGACY:', id)
                END
                WHERE idempotency_key IS NULL
                """);

        assertThat(keyFor(1L)).isEqualTo("WELCOME");
        assertThat(keyFor(2L)).isEqualTo("ORDER_PLACED:1001");
        assertThat(keyFor(3L)).isEqualTo("LEGACY:3");
        assertThat(keyFor(4L)).isEqualTo("LEGACY:4");
        assertThat(keyFor(5L)).isEqualTo("WELCOME");
        assertThat(keyFor(6L)).isEqualTo("WELCOME");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM notification_backfill_fixture", Integer.class)).isEqualTo(6);

        jdbcTemplate.execute("""
                ALTER TABLE notification_backfill_fixture
                MODIFY idempotency_key VARCHAR(300) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL
                """);
        assertThatThrownBy(() -> jdbcTemplate.execute("""
                ALTER TABLE notification_backfill_fixture
                ADD CONSTRAINT uk_fixture_recipient_idempotency UNIQUE (recipient_id, idempotency_key)
                """))
                .isInstanceOf(DataAccessException.class);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM notification_backfill_fixture", Integer.class)).isEqualTo(6);

        jdbcTemplate.update(
                "UPDATE notification_backfill_fixture SET idempotency_key = CONCAT('LEGACY:', id) WHERE id = 6");
        jdbcTemplate.execute("""
                ALTER TABLE notification_backfill_fixture
                ADD CONSTRAINT uk_fixture_recipient_idempotency UNIQUE (recipient_id, idempotency_key)
                """);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM notification_backfill_fixture WHERE id = 6 AND idempotency_key = 'LEGACY:6'",
                Integer.class)).isEqualTo(1);
        jdbcTemplate.execute("DROP TABLE IF EXISTS notification_backfill_fixture");
    }

    private String keyFor(long id) {
        return jdbcTemplate.queryForObject(
                "SELECT idempotency_key FROM notification_backfill_fixture WHERE id = ?",
                String.class,
                id);
    }
}
