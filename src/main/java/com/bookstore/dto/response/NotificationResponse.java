package com.bookstore.dto.response;


import com.bookstore.entity.Notification;
import com.bookstore.enums.NotificationType;
import com.bookstore.enums.ReferenceType;

import java.time.Instant;

public record NotificationResponse(

        Long id,
        String title,
        String message,
        NotificationType type,
        ReferenceType referenceType,
        String referenceId,
        boolean read,
        Instant createdAt,
        Instant readAt

) {

    public static NotificationResponse from(
            Notification notification
    ) {

        return new NotificationResponse(
                notification.getId(),
                notification.getTitle(),
                notification.getMessage(),
                notification.getType(),
                notification.getReferenceType(),
                notification.getReferenceId(),
                notification.isRead(),
                notification.getCreatedAt(),
                notification.getReadAt()
        );
    }
}