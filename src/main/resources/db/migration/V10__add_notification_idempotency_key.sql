-- Adds a case-sensitive idempotency key and a per-recipient unique constraint.
--
-- Diagnostic query when ADD CONSTRAINT fails with ER_DUP_ENTRY (1062).
-- Do not delete rows from this migration. Decide which historical row to keep,
-- then assign the others a distinct LEGACY:{id} key and run the remaining statements.
--
--   SELECT recipient_id, idempotency_key, COUNT(*) AS copies, GROUP_CONCAT(id) AS ids
--   FROM notifications
--   GROUP BY recipient_id, idempotency_key
--   HAVING copies > 1
--
-- MySQL commits each DDL statement immediately. If this script stops after ADD COLUMN:
--   1. Inspect information_schema.COLUMNS and TABLE_CONSTRAINTS for notifications.
--   2. Apply only the statements that have not run. Each statement below is safe to repeat.
--   3. If Flyway recorded a failed version, run flyway repair, then migrate again.

SET @col_exists = (
    SELECT COUNT(*)
    FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'notifications'
      AND COLUMN_NAME = 'idempotency_key'
);

SET @add_col = IF(
    @col_exists = 0,
    'ALTER TABLE notifications ADD COLUMN idempotency_key VARCHAR(300) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL',
    'SELECT 1'
);
PREPARE add_col_stmt FROM @add_col;
EXECUTE add_col_stmt;
DEALLOCATE PREPARE add_col_stmt;

UPDATE notifications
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
WHERE idempotency_key IS NULL;

SET @nullable = (
    SELECT IS_NULLABLE
    FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'notifications'
      AND COLUMN_NAME = 'idempotency_key'
);

SET @not_null = IF(
    @nullable = 'YES',
    'ALTER TABLE notifications MODIFY idempotency_key VARCHAR(300) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL',
    'SELECT 1'
);
PREPARE not_null_stmt FROM @not_null;
EXECUTE not_null_stmt;
DEALLOCATE PREPARE not_null_stmt;

SET @uk_exists = (
    SELECT COUNT(*)
    FROM information_schema.TABLE_CONSTRAINTS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'notifications'
      AND CONSTRAINT_NAME = 'uk_notification_recipient_idempotency'
);

SET @add_uk = IF(
    @uk_exists = 0,
    'ALTER TABLE notifications ADD CONSTRAINT uk_notification_recipient_idempotency UNIQUE (recipient_id, idempotency_key)',
    'SELECT 1'
);
PREPARE add_uk_stmt FROM @add_uk;
EXECUTE add_uk_stmt;
DEALLOCATE PREPARE add_uk_stmt;
