CREATE TABLE `notifications` (
    `id`           BIGINT       NOT NULL AUTO_INCREMENT,
    `created_at`   DATETIME(6)  NOT NULL,
    `updated_at`   DATETIME(6)  NULL,
    `title`        VARCHAR(255) NOT NULL,
    `message`      VARCHAR(1000) NOT NULL,
    `type`         VARCHAR(32)  NOT NULL,
    `reference_id` VARCHAR(255) NULL,
    `recipient_id` BIGINT       NOT NULL,
    `read_at`      DATETIME(6)  NULL,
    PRIMARY KEY (`id`),
    INDEX `idx_notifications_recipient_id` (`recipient_id`),
    CONSTRAINT `fk_notifications_recipient`
        FOREIGN KEY (`recipient_id`) REFERENCES `user` (`id`)
);
