package com.bookstore.repository;

import org.springframework.transaction.annotation.Transactional;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

public class NotificationRepositoryImpl implements NotificationRepositoryCustom {

    private static final String INSERT_OR_REUSE = """
            INSERT INTO notifications (
                created_at,
                updated_at,
                title,
                message,
                type,
                reference_id,
                recipient_id,
                read_at,
                idempotency_key
            ) VALUES (
                UTC_TIMESTAMP(6),
                UTC_TIMESTAMP(6),
                :title,
                :message,
                :type,
                :referenceId,
                :recipientId,
                NULL,
                :idempotencyKey
            )
            ON DUPLICATE KEY UPDATE id = id
            """;

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    @Transactional
    public int insertOrReuse(
            String title,
            String message,
            String type,
            String referenceId,
            Long recipientId,
            String idempotencyKey
    ) {
        entityManager.flush();
        entityManager.createNativeQuery(INSERT_OR_REUSE)
                .setParameter("title", title)
                .setParameter("message", message)
                .setParameter("type", type)
                .setParameter("referenceId", referenceId)
                .setParameter("recipientId", recipientId)
                .setParameter("idempotencyKey", idempotencyKey)
                .executeUpdate();
        // ROW_COUNT() ignores the connector's CLIENT_FOUND_ROWS flag. A no-op
        // duplicate update stays 0, and an insert stays 1.
        Number rowCount = (Number) entityManager.createNativeQuery("SELECT ROW_COUNT()")
                .getSingleResult();
        entityManager.clear();
        return rowCount.intValue();
    }
}
