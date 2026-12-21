package com.bookstore.dto.request;

import com.bookstore.enums.NotificationType;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record NotificationRequest(

        @NotBlank(message = "Title is required")
        String title,

        @NotBlank(message = "Message is required")
        @Size(max = 255, message = "Message must be less than 255 characters")
        String message,

        @NotNull(message = "Type is required")
        NotificationType type,

        String referenceId,

        String eventId
) {

    public NotificationRequest(
            String title,
            String message,
            NotificationType type,
            String referenceId
    ) {
        this(title, message, type, referenceId, null);
    }
}
