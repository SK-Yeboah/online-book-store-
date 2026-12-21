package com.bookstore.security.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.access.AccessDeniedException;

@ExtendWith(MockitoExtension.class)
@DisplayName("StompSubscriptionHeaderInterceptor")
class StompSubscriptionHeaderInterceptorTest {

    private static final String DESTINATION = "/user/exchange/amq.direct/notifications";
    private static final String SUBSCRIPTION_ID = "sub-1";

    @Mock
    private MessageChannel channel;

    private StompSubscriptionHeaderInterceptor interceptor;

    @BeforeEach
    void setUp() {
        interceptor = new StompSubscriptionHeaderInterceptor();
    }

    @Nested
    @DisplayName("valid subscriptions")
    class ValidSubscriptions {

        @Test
        @DisplayName("required id and destination headers are accepted")
        void requiredHeaders_areAccepted() {
            Message<byte[]> message = subscribeMessage(SUBSCRIPTION_ID, DESTINATION);

            Message<?> result = interceptor.preSend(message, channel);

            assertThat(result).isSameAs(message);
        }

        @Test
        @DisplayName("explicit ack auto is accepted")
        void explicitAckAuto_isAccepted() {
            StompHeaderAccessor accessor = subscribeAccessor(SUBSCRIPTION_ID, DESTINATION);
            accessor.setAck("auto");

            Message<?> result = interceptor.preSend(message(accessor), channel);

            assertThat(result).isNotNull();
        }

        @Test
        @DisplayName("omitted ack header is accepted")
        void omittedAckHeader_isAccepted() {
            Message<byte[]> message = subscribeMessage(SUBSCRIPTION_ID, DESTINATION);

            assertThat(mutableAccessor(message).getAck()).isNull();
            assertThat(interceptor.preSend(message, channel)).isSameAs(message);
        }

        @Test
        @DisplayName("valid optional receipt header is accepted")
        void validReceiptHeader_isAccepted() {
            StompHeaderAccessor accessor = subscribeAccessor(SUBSCRIPTION_ID, DESTINATION);
            accessor.setReceipt("receipt-1");

            Message<?> result = interceptor.preSend(message(accessor), channel);

            assertThat(result).isNotNull();
        }
    }

    @Nested
    @DisplayName("invalid subscriptions")
    class InvalidSubscriptions {

        @Test
        @DisplayName("missing subscription ID is rejected")
        void missingSubscriptionId_isRejected() {
            StompHeaderAccessor accessor = subscribeAccessor(null, DESTINATION);

            assertDenied(message(accessor), "Missing required subscription headers");
        }

        @Test
        @DisplayName("missing destination is rejected")
        void missingDestination_isRejected() {
            StompHeaderAccessor accessor = subscribeAccessor(SUBSCRIPTION_ID, null);

            assertDenied(message(accessor), "Missing required subscription headers");
        }

        @Test
        @DisplayName("blank subscription ID is rejected")
        void blankSubscriptionId_isRejected() {
            StompHeaderAccessor accessor = subscribeAccessor("   ", DESTINATION);

            assertDenied(message(accessor), "Invalid subscription header value");
        }

        @Test
        @DisplayName("blank destination is rejected")
        void blankDestination_isRejected() {
            StompHeaderAccessor accessor = subscribeAccessor(SUBSCRIPTION_ID, "   ");

            assertDenied(message(accessor), "Invalid subscription header value");
        }

        @Test
        @DisplayName("duplicate subscription ID is rejected")
        void duplicateSubscriptionId_isRejected() {
            StompHeaderAccessor accessor = subscribeAccessor(SUBSCRIPTION_ID, DESTINATION);
            accessor.addNativeHeader("id", "sub-2");

            assertDenied(message(accessor), "Invalid subscription header value");
        }

        @Test
        @DisplayName("duplicate destination is rejected")
        void duplicateDestination_isRejected() {
            StompHeaderAccessor accessor = subscribeAccessor(SUBSCRIPTION_ID, DESTINATION);
            accessor.addNativeHeader("destination", DESTINATION);

            assertDenied(message(accessor), "Invalid subscription header value");
        }

        @Test
        @DisplayName("duplicate acknowledgement header is rejected")
        void duplicateAckHeader_isRejected() {
            StompHeaderAccessor accessor = subscribeAccessor(SUBSCRIPTION_ID, DESTINATION);
            accessor.addNativeHeader("ack", "auto");
            accessor.addNativeHeader("ack", "auto");

            assertDenied(message(accessor), "Invalid subscription header value");
        }

        @Test
        @DisplayName("empty acknowledgement is rejected")
        void emptyAck_isRejected() {
            StompHeaderAccessor accessor = subscribeAccessor(SUBSCRIPTION_ID, DESTINATION);
            accessor.setAck("");

            assertDenied(message(accessor), "Invalid subscription header value");
        }

        @ParameterizedTest(name = "rejects ack:{0}")
        @ValueSource(strings = {"client", "client-individual", "manual"})
        @DisplayName("unsupported acknowledgement modes are rejected")
        void unsupportedAckMode_isRejected(String ackMode) {
            StompHeaderAccessor accessor = subscribeAccessor(SUBSCRIPTION_ID, DESTINATION);
            accessor.setAck(ackMode);

            assertDenied(message(accessor), "Unsupported acknowledgement mode");
        }

        @Test
        @DisplayName("unknown custom headers are rejected")
        void unknownCustomHeader_isRejected() {
            StompHeaderAccessor accessor = subscribeAccessor(SUBSCRIPTION_ID, DESTINATION);
            accessor.setNativeHeader("x-custom-header", "value");

            assertDenied(message(accessor), "Unsupported subscription header");
        }
    }

    @Nested
    @DisplayName("broker-specific restrictions")
    class BrokerSpecificRestrictions {

        @ParameterizedTest(name = "rejects prohibited header {0}")
        @ValueSource(strings = {
                "x-queue-name",
                "durable",
                "auto-delete",
                "exclusive",
                "prefetch-count",
                "x-message-ttl",
                "x-max-length",
                "x-dead-letter-exchange",
                "x-queue-type",
                "Authorization",
                "Durable",
                "X-Queue-Name",
                "AUTO-DELETE"
        })
        @DisplayName("prohibited subscription headers are rejected")
        void prohibitedHeader_isRejected(String headerName) {
            StompHeaderAccessor accessor = subscribeAccessor(SUBSCRIPTION_ID, DESTINATION);
            accessor.setNativeHeader(headerName, "client-value");

            assertDenied(message(accessor), "Unsupported subscription header");
        }
    }

    @Nested
    @DisplayName("non-SUBSCRIBE frames")
    class NonSubscribeFrames {

        @ParameterizedTest(name = "{0} passes through unchanged")
        @ValueSource(strings = {"CONNECT", "SEND", "UNSUBSCRIBE", "DISCONNECT"})
        @DisplayName("non-SUBSCRIBE frames pass through this interceptor unchanged")
        void nonSubscribeFrame_passesThroughUnchanged(String command) {
            StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.valueOf(command));
            accessor.setLeaveMutable(true);
            accessor.setSessionId("session-1");
            accessor.setNativeHeader("durable", "true");
            if (StompCommand.SEND.name().equals(command) || StompCommand.UNSUBSCRIBE.name().equals(command)) {
                accessor.setDestination(DESTINATION);
            }
            Message<byte[]> message = message(accessor);

            Message<?> result = interceptor.preSend(message, channel);

            assertThat(result).isSameAs(message);
        }
    }

    private void assertDenied(Message<byte[]> message, String expectedMessage) {
        assertThatThrownBy(() -> interceptor.preSend(message, channel))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessage(expectedMessage);
    }

    private Message<byte[]> subscribeMessage(String subscriptionId, String destination) {
        return message(subscribeAccessor(subscriptionId, destination));
    }

    private StompHeaderAccessor subscribeAccessor(String subscriptionId, String destination) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        accessor.setLeaveMutable(true);
        accessor.setSessionId("session-1");
        if (subscriptionId != null) {
            accessor.setSubscriptionId(subscriptionId);
        }
        if (destination != null) {
            accessor.setDestination(destination);
        }
        return accessor;
    }

    private Message<byte[]> message(StompHeaderAccessor accessor) {
        Message<byte[]> message = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
        StompHeaderAccessor attached = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        assertThat(attached).isNotNull();
        assertThat(attached.isMutable()).isTrue();
        return message;
    }

    private StompHeaderAccessor mutableAccessor(Message<?> message) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        assertThat(accessor).isNotNull();
        return accessor;
    }
}
