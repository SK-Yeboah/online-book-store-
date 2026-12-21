package com.bookstore.repository;

public interface NotificationRepositoryCustom {

    /**
     * Inserts the notification, or leaves the existing row unchanged when the
     * recipient already has this idempotency key.
     *
     * @return MySQL {@code ROW_COUNT()}: 1 when a row was inserted, 0 when the
     *         existing row was left unchanged. This is the server count, so the
     *         JDBC client's found-rows flag cannot collapse the two outcomes.
     */
    int insertOrReuse(
            String title,
            String message,
            String type,
            String referenceId,
            Long recipientId,
            String idempotencyKey
    );
}
