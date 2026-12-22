package com.bookstore.service;

import com.bookstore.dto.request.NotificationRequest;
import com.bookstore.entity.User;
import com.bookstore.enums.NotificationType;
import com.bookstore.repository.UserRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WelcomeNotificationAttempt {

    private final UserRepository userRepository;
    private final NotificationService notificationService;

    public WelcomeNotificationAttempt(
            UserRepository userRepository,
            NotificationService notificationService
    ) {

        this.userRepository = userRepository;
        this.notificationService = notificationService;
    }

    // Every retry attempt receives a fresh transaction.
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void create(Long userId) {

        // Reload the recipient within the current transaction.
        User recipient = userRepository.findById(userId)
                .orElseThrow(() ->
                        new IllegalStateException(
                                "Welcome recipient missing"
                        )
                );

        // Construct the notification request.
        NotificationRequest request = new NotificationRequest(
                "Welcome to Bookstore",
                "Your account has been created successfully. Happy reading!",
                NotificationType.WELCOME,
                null
        );

        // Persist the notification inside this transaction.
        notificationService.createNotification(
                request,
                recipient
        );
    }
}