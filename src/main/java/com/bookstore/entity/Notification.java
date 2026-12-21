package com.bookstore.entity;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import com.bookstore.enums.NotificationType;
import com.bookstore.enums.ReferenceType;

import java.util.Objects;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.AccessLevel;

@Entity
@Table(
    name = "notifications",
    uniqueConstraints = {
        @UniqueConstraint(
            name = "uk_notification_recipient_idempotency",
            columnNames = {"recipient_id", "idempotency_key"}
        )
    }
)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Notification extends BaseEntity{

    private static final int MAX_MESSAGE_LENGTH = 1000;
    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 300;


    @Column(
        name = "idempotency_key",
        nullable = false,
        updatable = false,
        length = MAX_IDEMPOTENCY_KEY_LENGTH,
        columnDefinition = "VARCHAR(300) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL"
    )
    private String idempotencyKey;

    @Column(nullable = false)
    private String title;

    @Column(nullable = false , length = MAX_MESSAGE_LENGTH)
    private String message;

    @Column(nullable = false)
    @Enumerated(EnumType.STRING)
    private NotificationType type;

    private String referenceId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "recipient_id", nullable = false)
    private User recipient;

    @Column(name = "read_at")
    private Instant readAt;

    public Notification(
                String title,
                String message,
                NotificationType type,
                String referenceId,
                User recipient,
                String idempotencyKey
        ) {

            if (title == null || title.isBlank()) {
                throw new IllegalArgumentException(
                        "Title is required"
                );
            }

            if (message == null || message.isBlank()) {
                throw new IllegalArgumentException(
                        "Message is required"
                );
            }

            if (message.length() > MAX_MESSAGE_LENGTH) {
                throw new IllegalArgumentException(
                        "Message cannot exceed "
                        + MAX_MESSAGE_LENGTH + " characters"
                );
            }

            this.type = Objects.requireNonNull(
                    type, "Type is required"
            );

            validateReferenceType(type, referenceId);

            validateIdempotencyKey(idempotencyKey);

            this.title = title;
            this.message = message;
            this.referenceId = referenceId;
            this.recipient = Objects.requireNonNull(
                    recipient, "Recipient is required"
            );
            this.idempotencyKey = idempotencyKey;
    }


        private void validateReferenceType(NotificationType type, String referenceId) {
        
        if(type.getReferenceType() != null && (referenceId == null || referenceId.isBlank())) {
            throw new IllegalArgumentException("Reference ID is required for " + type.name());
        }
        if(type.getReferenceType() == null && referenceId != null) {
            throw new IllegalArgumentException("Reference ID is not allowed for " + type.name());
        }
    }

    public boolean isRead() {
        return readAt != null;
    }
    
    public void markAsRead() {
        markAsRead(Instant.now());
    }

    void markAsRead(Instant at) {
        if (!isRead()) {
            // The initial response is built before flush. Store only DATETIME(6) precision
            // so it and subsequent reads expose exactly the same instant.
            this.readAt = at.truncatedTo(ChronoUnit.MICROS);
        }
    }
    
    public ReferenceType getReferenceType() {
        return type.getReferenceType();
    
    }

    private void validateIdempotencyKey(String idempotencyKey) {

        if (idempotencyKey == null ||
                idempotencyKey.isBlank()) {
    
            throw new IllegalArgumentException(
                    "Idempotency key is required"
            );
        }
    
        if (idempotencyKey.length() >
                MAX_IDEMPOTENCY_KEY_LENGTH) {
    
            throw new IllegalArgumentException(
                    "Idempotency key cannot exceed "
                    + MAX_IDEMPOTENCY_KEY_LENGTH
                    + " characters"
            );
        }
    }



    
}
