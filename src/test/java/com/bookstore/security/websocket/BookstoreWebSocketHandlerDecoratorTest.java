package com.bookstore.security.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.IOException;

import org.junit.jupiter.api.Test;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;

class BookstoreWebSocketHandlerDecoratorTest {

    private final WebSocketHandler delegate = mock(WebSocketHandler.class);
    private final WebSocketSessionRegistry registry = new WebSocketSessionRegistry();
    private final BookstoreWebSocketHandlerDecorator decorator =
            new BookstoreWebSocketHandlerDecorator(delegate, registry);

    @Test
    void requiresDelegateAndRegistry() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new BookstoreWebSocketHandlerDecorator(null, registry));
        assertThatNullPointerException()
                .isThrownBy(() -> new BookstoreWebSocketHandlerDecorator(delegate, null))
                .withMessage("Session registry is required");
    }

    @Test
    void registersBeforeDelegatingConnectionEstablishment() throws Exception {
        var session = session();
        doAnswer(invocation -> {
            assertThat(registry.findBySessionId("session-1")).containsSame(session);
            return null;
        }).when(delegate).afterConnectionEstablished(session);

        decorator.afterConnectionEstablished(session);

        verify(delegate).afterConnectionEstablished(session);
        assertThat(registry.findBySessionId("session-1")).containsSame(session);
    }

    @Test
    void duplicateRegistrationDoesNotDelegateOrRemoveOriginalConnection() {
        var original = session();
        var duplicate = session();
        registry.register(original);

        assertThatIllegalStateException().isThrownBy(() -> decorator.afterConnectionEstablished(duplicate))
                .withMessage("WebSocket session already registered");
        verifyNoInteractions(delegate);
        assertThat(registry.findBySessionId("session-1")).containsSame(original);
    }

    @Test
    void establishmentFailureRemovesSessionAndPropagatesOriginalException() throws Exception {
        var session = session();
        var failure = new IOException("Establishment failed");
        doThrow(failure).when(delegate).afterConnectionEstablished(session);

        assertThatThrownBy(() -> decorator.afterConnectionEstablished(session)).isSameAs(failure);

        verify(delegate).afterConnectionEstablished(session);
        assertThat(registry.findBySessionId("session-1")).isEmpty();
    }

    @Test
    void normalCloseDelegatesBeforeRemovingSession() throws Exception {
        var session = session();
        decorator.afterConnectionEstablished(session);
        doAnswer(invocation -> {
            assertThat(registry.findBySessionId("session-1")).containsSame(session);
            return null;
        }).when(delegate).afterConnectionClosed(session, CloseStatus.NORMAL);

        decorator.afterConnectionClosed(session, CloseStatus.NORMAL);

        verify(delegate).afterConnectionClosed(session, CloseStatus.NORMAL);
        assertThat(registry.findBySessionId("session-1")).isEmpty();
    }

    @Test
    void closeFailureStillRemovesSessionAndPropagatesOriginalException() throws Exception {
        var session = session();
        decorator.afterConnectionEstablished(session);
        var failure = new IOException("Close failed");
        doThrow(failure).when(delegate).afterConnectionClosed(session, CloseStatus.SERVER_ERROR);

        assertThatThrownBy(() -> decorator.afterConnectionClosed(session, CloseStatus.SERVER_ERROR))
                .isSameAs(failure);

        verify(delegate).afterConnectionClosed(session, CloseStatus.SERVER_ERROR);
        assertThat(registry.findBySessionId("session-1")).isEmpty();
    }

    private static WebSocketSession session() {
        var session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn("session-1");
        return session;
    }
}
