package com.bookstore.service;

import com.bookstore.dto.request.NotificationRequest;
import com.bookstore.entity.User;
import com.bookstore.enums.NotificationType;
import com.bookstore.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("WelcomeNotificationAttempt")
class WelcomeNotificationAttemptTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private NotificationService notificationService;

    @Mock
    private User recipient;

    private WelcomeNotificationAttempt attempt;

    @BeforeEach
    void setUp() {
        attempt = new WelcomeNotificationAttempt(userRepository, notificationService);
    }

    @Test
    @DisplayName("creates one welcome notification for the saved recipient")
    void createsWelcomeNotification() {
        when(userRepository.findById(8L)).thenReturn(Optional.of(recipient));

        attempt.create(8L);

        ArgumentCaptor<NotificationRequest> request = ArgumentCaptor.forClass(NotificationRequest.class);
        verify(notificationService).createNotification(request.capture(), org.mockito.ArgumentMatchers.same(recipient));
        assertThat(request.getValue().title()).isEqualTo("Welcome to Bookstore");
        assertThat(request.getValue().message())
                .isEqualTo("Your account has been created successfully. Happy reading!");
        assertThat(request.getValue().type()).isEqualTo(NotificationType.WELCOME);
        assertThat(request.getValue().referenceId()).isNull();
    }

    @Test
    @DisplayName("does not create a notification when the recipient is missing")
    void missingRecipientPropagates() {
        when(userRepository.findById(8L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> attempt.create(8L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Welcome recipient missing");
        verify(notificationService, never()).createNotification(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("propagates a failure from notification persistence")
    void persistenceFailurePropagates() {
        when(userRepository.findById(8L)).thenReturn(Optional.of(recipient));
        when(notificationService.createNotification(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenThrow(new IllegalStateException("database unavailable"));

        assertThatThrownBy(() -> attempt.create(8L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("database unavailable");
    }
}
