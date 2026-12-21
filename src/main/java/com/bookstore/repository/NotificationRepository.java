package com.bookstore.repository;

import java.time.Instant;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.bookstore.entity.Notification;

public interface NotificationRepository extends JpaRepository<Notification, Long>, NotificationRepositoryCustom {

    // Retrieves all notification belonging to a specific user
    // Pageable is a class that contains the page number, page size, and sort order
    Page<Notification> findByRecipientId(
        Long recipientId,
            Pageable pageable
    );

    // Retrieves all unread notification belonging to a specific user
    Page<Notification> findByRecipientIdAndReadAtIsNull(
            Long recipientId,
            Pageable pageable
    );

    // Counts all unread notification belonging to a specific user
    long countByRecipientIdAndReadAtIsNull(
            Long recipientId
    );

    // Retrieves a specific notification by its id and the recipient id
    // Optional is a class that contains the notification if it exists, otherwise it contains null
    Optional<Notification> findByIdAndRecipientId(
            Long id,
            Long recipientId
    );

    Optional<Notification> findByRecipientIdAndIdempotencyKey(
            Long recipientId,
            String idempotencyKey
    );

    @Modifying(
        clearAutomatically = true,
        flushAutomatically = true
    )
    @Query("""
        UPDATE Notification n
        SET n.readAt = :readAt,
            n.updatedAt = :readAt
        WHERE n.recipient.id = :recipientId
        AND n.readAt IS NULL
        """)
    int markAllAsRead(
            @Param("recipientId") Long recipientId,
            @Param("readAt") Instant readAt
    );
}
