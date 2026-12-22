package com.bookstore.event.listener;

import com.bookstore.event.UserRegisteredEvent;
import com.bookstore.resilience.RetryExecutor;
import com.bookstore.resilience.policy.NotificationRetryPolicy;
import com.bookstore.service.WelcomeNotificationAttempt;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("NotificationEventListener")
class NotificationEventListenerTest {

    @Mock
    private RetryExecutor retryExecutor;

    @Mock
    private WelcomeNotificationAttempt welcomeNotificationAttempt;

    private NotificationEventListener listener;

    @BeforeEach
    void setUp() {
        listener = new NotificationEventListener(retryExecutor, welcomeNotificationAttempt);
    }

    @Test
    @DisplayName("defers the welcome attempt until the captured runnable runs")
    void delegatesToTheRetryExecutor() {
        listener.handleNotificationEvent(new UserRegisteredEvent(15L));

        ArgumentCaptor<Runnable> operation = ArgumentCaptor.forClass(Runnable.class);
        verify(retryExecutor).executeVoid(eq(NotificationRetryPolicy.NAME), operation.capture());
        verify(welcomeNotificationAttempt, never()).create(any());

        operation.getValue().run();

        verify(welcomeNotificationAttempt).create(15L);
    }

    @Test
    @DisplayName("propagates an exception from the retry executor")
    void propagatesRetryFailure() {
        doThrow(new IllegalStateException("exhausted"))
                .when(retryExecutor).executeVoid(eq(NotificationRetryPolicy.NAME), any());

        assertThatThrownBy(() -> listener.handleNotificationEvent(new UserRegisteredEvent(15L)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("exhausted");
        verify(welcomeNotificationAttempt, never()).create(any());
    }
}
