package com.bookstore.integration.support;

import java.io.IOException;
import java.lang.reflect.Type;
import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.apache.tomcat.websocket.WsWebSocketContainer;
import org.springframework.messaging.converter.SimpleMessageConverter;
import org.springframework.messaging.simp.stomp.ConnectionLostException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.util.MimeTypeUtils;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.MissingNode;

/**
 * One device, one connection attempt. Use a separate instance for each device and
 * close it with try-with-resources. Connection and subscription calls are blocking.
 */
public final class BookstoreStompTestClient implements AutoCloseable {

    private static final String NOTIFICATIONS = "/user/exchange/amq.direct/notifications";
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration RECEIPT_TIMEOUT = Duration.ofSeconds(10);

    public enum FailureKind {
        CONNECTION_FAILURE, STOMP_ERROR, TRANSPORT_ERROR, UNEXPECTED_DISCONNECT,
        RECEIPT_FAILURE, INVALID_NOTIFICATION, FRAME_ERROR
    }

    /** Never include a raw frame or a Spring messaging exception that may contain CONNECT headers. */
    public static final class ClientFailure extends RuntimeException {
        private final FailureKind kind;

        private ClientFailure(FailureKind kind, String detail) {
            super(kind + ": " + detail);
            this.kind = kind;
        }

        public FailureKind kind() {
            return kind;
        }
    }

    private final URI endpoint;
    private final ObjectMapper mapper;
    private final ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
    private final WsWebSocketContainer container = new WsWebSocketContainer();
    private final WebSocketStompClient client;
    private final Map<String, StompSession.Subscription> subscriptions = new LinkedHashMap<>();
    private final BlockingQueue<JsonNode> inbox = new LinkedBlockingQueue<>();
    private final AtomicInteger received = new AtomicInteger();
    private final CompletableFuture<ClientFailure> firstFailure = new CompletableFuture<>();
    private volatile StompSession session;
    private volatile boolean closed;
    private volatile boolean failureObserved;

    public BookstoreStompTestClient(int port, ObjectMapper mapper) {
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("Expected a bound application port");
        }
        this.endpoint = URI.create("ws://localhost:" + port + "/ws");
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        scheduler.setThreadNamePrefix("bookstore-stomp-test-");
        scheduler.setRemoveOnCancelPolicy(true);
        scheduler.setAwaitTerminationSeconds(5);
        StandardWebSocketClient transport = new StandardWebSocketClient(container);
        transport.setTaskExecutor(scheduler);
        client = new WebSocketStompClient(transport);
        client.setTaskScheduler(scheduler);
        client.setReceiptTimeLimit(RECEIPT_TIMEOUT.toMillis());
        // Keep ERROR payloads as bytes; only the notification handler expects JSON.
        client.setMessageConverter(new SimpleMessageConverter());
    }

    public void connect(String rawJwt) {
        if (rawJwt == null || rawJwt.isBlank() || rawJwt.startsWith("Bearer ")) {
            throw new IllegalArgumentException("Supply a raw access token without the Bearer prefix");
        }
        StompHeaders headers = new StompHeaders();
        headers.set("Authorization", "Bearer " + rawJwt);
        connectWith(headers);
    }

    public void connectWithoutCredentials() {
        connectWith(new StompHeaders());
    }

    private synchronized void connectWith(StompHeaders headers) {
        if (closed || session != null) {
            throw new IllegalStateException("Use a new device for another connection");
        }
        WebSocketHttpHeaders handshake = new WebSocketHttpHeaders();
        handshake.setOrigin("http://localhost:3000");
        handshake.setSecWebSocketProtocol("v12.stomp");
        headers.setAcceptVersion("1.2");
        headers.setHost(endpoint.getHost());
        try {
            scheduler.initialize();
            client.start();
            CompletableFuture<StompSession> connected =
                    client.connectAsync(endpoint, handshake, headers, new SessionHandler());
            session = await(connected, CONNECT_TIMEOUT, FailureKind.CONNECTION_FAILURE);
            requireConnected();
        } catch (RuntimeException ex) {
            ClientFailure failure = fail(FailureKind.CONNECTION_FAILURE, ex.getClass().getSimpleName());
            close();
            throw failure;
        }
    }

    public boolean isConnected() {
        return !closed && session != null && session.isConnected();
    }

    public void subscribeToNotifications() {
        subscribe(NOTIFICATIONS);
    }

    /** Returns only after the broker has acknowledged this particular SUBSCRIBE. */
    public void subscribe(String destination) {
        subscribe(destination, null, null);
    }

    /** Vary one native header, leaving the destination, receipt and other fields valid. */
    public void subscribeWithHeader(String name, String value) {
        subscribe(NOTIFICATIONS, Objects.requireNonNull(name), Objects.requireNonNull(value));
    }

    private synchronized void subscribe(String destination, String name, String value) {
        requireConnected();
        if (destination == null || destination.isBlank()) {
            throw new IllegalArgumentException("A subscription destination is required");
        }
        if (subscriptions.containsKey(destination)) {
            throw new IllegalStateException("This device is already subscribed to that destination");
        }

        StompHeaders headers = new StompHeaders();
        headers.setId("sub-" + UUID.randomUUID());
        headers.setDestination(destination);
        headers.setAck("auto");
        headers.setReceipt("receipt-" + UUID.randomUUID());
        if (StompHeaders.ACK.equals(name)) {
            headers.setAck(value);
        } else if (name != null) {
            headers.add(name, value); // Deliberately preserve a second id on the wire.
        }
        awaitReceipt(headers, () -> {
            StompSession.Subscription subscription = session.subscribe(headers, new NotificationHandler());
            subscriptions.put(destination, subscription);
            return subscription;
        });
    }

    /** Client-originated SEND for policy tests, never used for server notifications. */
    public synchronized void send(String destination, JsonNode payload) {
        requireConnected();
        StompHeaders headers = new StompHeaders();
        headers.setDestination(destination);
        headers.setContentType(MimeTypeUtils.APPLICATION_JSON);
        headers.setReceipt("receipt-" + UUID.randomUUID());
        byte[] content = payload.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        awaitReceipt(headers, () -> session.send(headers, content));
    }

    private void awaitReceipt(StompHeaders headers, Supplier<StompSession.Receiptable> operation) {
        CompletableFuture<Void> confirmed = new CompletableFuture<>();
        try {
            var frame = operation.get();
            frame.addReceiptTask(() -> confirmed.complete(null));
            frame.addReceiptLostTask(() ->
                    recordFailure(FailureKind.RECEIPT_FAILURE, "Lost " + headers.getReceipt()));
        } catch (RuntimeException ex) {
            throw fail(FailureKind.TRANSPORT_ERROR, ex.getClass().getSimpleName());
        }
        // Allow the scheduler's lost-receipt callback to fire, with an independent upper bound.
        await(confirmed, RECEIPT_TIMEOUT.plusSeconds(1), FailureKind.RECEIPT_FAILURE);
        requireConnected();
    }

    public JsonNode awaitNotification(Duration timeout) throws InterruptedException {
        JsonNode notification = poll(timeout);
        if (notification == null) {
            throw new AssertionError("No notification received within " + timeout);
        }
        return notification;
    }

    public void assertNoNotification(Duration duration) throws InterruptedException {
        if (poll(duration) != null) {
            throw new AssertionError("Unexpected notification during " + duration);
        }
    }

    private JsonNode poll(Duration duration) throws InterruptedException {
        if (duration.isNegative() || duration.isZero()) {
            throw new IllegalArgumentException("A positive wait duration is required");
        }
        requireConnected();
        JsonNode message = inbox.poll(duration.toNanos(), TimeUnit.NANOSECONDS);
        // Silence on a broken connection must never count as successful isolation.
        requireConnected();
        return message;
    }

    /** Total delivered, including messages already consumed by the test. */
    public int receivedMessageCount() {
        return received.get();
    }

    /** Inspect the first failure. An observed failure is not thrown again by close(). */
    public Optional<ClientFailure> failure() {
        ClientFailure failure = firstFailure.getNow(null);
        if (failure != null) {
            failureObserved = true;
        }
        return Optional.ofNullable(failure);
    }

    private void requireConnected() {
        checkFailure();
        if (closed || session == null) {
            throw new IllegalStateException("The device is not connected");
        }
        if (!session.isConnected()) {
            throw fail(FailureKind.UNEXPECTED_DISCONNECT, "STOMP session closed");
        }
    }

    private <T> T await(CompletableFuture<T> operation, Duration timeout, FailureKind kind) {
        try {
            CompletableFuture.anyOf(operation, firstFailure).get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            checkFailure();
            return operation.join();
        } catch (TimeoutException ex) {
            throw fail(kind, "Timed out after " + timeout);
        } catch (ExecutionException ex) {
            throw fail(kind, ex.getCause().getClass().getSimpleName());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw fail(kind, "Interrupted while waiting");
        }
    }

    private void checkFailure() {
        failure().ifPresent(failure -> {
            throw failure;
        });
    }

    private ClientFailure fail(FailureKind kind, String detail) {
        ClientFailure failure = recordFailure(kind, detail);
        failureObserved = true;
        return failure;
    }

    private ClientFailure recordFailure(FailureKind kind, String detail) {
        // A STOMP ERROR is often followed by a transport close. Preserve the original cause.
        ClientFailure failure = new ClientFailure(kind, detail);
        if (!closed && firstFailure.complete(failure)) {
            inbox.offer(MissingNode.getInstance());
        }
        return firstFailure.getNow(failure);
    }

    private final class SessionHandler extends StompSessionHandlerAdapter {
        @Override
        public Type getPayloadType(StompHeaders headers) {
            return byte[].class;
        }

        @Override
        public void handleFrame(StompHeaders headers, Object payload) {
            recordFailure(FailureKind.STOMP_ERROR, "Broker or server returned an ERROR frame");
        }

        @Override
        public void handleTransportError(StompSession source, Throwable error) {
            FailureKind kind = session == null ? FailureKind.CONNECTION_FAILURE
                    : error instanceof ConnectionLostException ? FailureKind.UNEXPECTED_DISCONNECT
                    : FailureKind.TRANSPORT_ERROR;
            recordFailure(kind, error.getClass().getSimpleName());
        }

        @Override
        public void handleException(StompSession source, StompCommand command, StompHeaders headers,
                byte[] payload, Throwable error) {
            recordFailure(FailureKind.FRAME_ERROR, command + ": " + error.getClass().getSimpleName());
        }
    }

    private final class NotificationHandler implements StompFrameHandler {
        @Override
        public Type getPayloadType(StompHeaders headers) {
            return byte[].class;
        }

        @Override
        public void handleFrame(StompHeaders headers, Object payload) {
            try {
                JsonNode notification = payload instanceof byte[] bytes ? mapper.readTree(bytes) : null;
                if (notification == null || !notification.isObject()) {
                    recordFailure(FailureKind.INVALID_NOTIFICATION, "Expected a JSON object");
                    return;
                }
                received.incrementAndGet();
                inbox.add(notification);
            } catch (IOException ex) {
                recordFailure(FailureKind.INVALID_NOTIFICATION, ex.getClass().getSimpleName());
            }
        }
    }

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        inbox.offer(MissingNode.getInstance());
        if (session != null && session.isConnected()) {
            for (StompSession.Subscription subscription : subscriptions.values()) {
                bestEffort(subscription::unsubscribe);
            }
            bestEffort(session::disconnect);
        }
        subscriptions.clear();
        bestEffort(client::stop);
        bestEffort(scheduler::shutdown);
        // A WebSocket can be open even when CONNECT failed before a StompSession was returned.
        bestEffort(container::destroy);
        if (!failureObserved) {
            checkFailure();
        }
    }

    private static void bestEffort(Runnable cleanup) {
        try {
            cleanup.run();
        } catch (RuntimeException ignored) {
            // A peer may already have closed the socket. Still release all other resources.
        }
    }
}
