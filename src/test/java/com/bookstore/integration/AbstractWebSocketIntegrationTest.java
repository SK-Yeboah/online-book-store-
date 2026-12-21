package com.bookstore.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.broker.AbstractBrokerMessageHandler;
import org.springframework.messaging.simp.user.SimpSession;
import org.springframework.messaging.simp.user.SimpUser;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.messaging.support.AbstractMessageChannel;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;

import com.bookstore.dto.request.LoginRequest;
import com.bookstore.dto.response.JwtResponse;
import com.bookstore.integration.support.BookstoreStompTestClient;
import com.bookstore.integration.support.BookstoreStompTestClient.ClientFailure;
import com.bookstore.integration.support.BookstoreStompTestClient.FailureKind;
import com.bookstore.security.websocket.WebSocketPrincipal;
import com.bookstore.support.TestDatabaseCleaner;
import com.fasterxml.jackson.databind.JsonNode;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "bookstore.websocket.enabled=true")
@AutoConfigureMockMvc(print = MockMvcPrint.NONE) // Login responses contain credentials.
@Import(RabbitMqStompTestcontainersConfig.class)
@ResourceLock("bookstore-stomp-inbound")
abstract class AbstractWebSocketIntegrationTest extends AbstractNotificationMySqlTest {

    protected static final String EXCHANGE = "/exchange/amq.direct/notifications";
    protected static final String NOTIFICATIONS = "/user" + EXCHANGE;
    protected static final Duration TIMEOUT = Duration.ofSeconds(10);

    @LocalServerPort private int port;
    @Autowired @Qualifier("stompBrokerRelayMessageHandler") protected AbstractBrokerMessageHandler relay;
    @Autowired @Qualifier("clientInboundChannel") private AbstractMessageChannel inbound;
    @Autowired @Qualifier("notificationExecutor") private ThreadPoolTaskExecutor notificationExecutor;
    @Autowired private TestDatabaseCleaner cleaner;
    @Autowired protected SimpUserRegistry registry;
    @Autowired protected SimpMessagingTemplate messagingTemplate;

    private final Map<BookstoreStompTestClient, Integer> consumed = new IdentityHashMap<>();

    @BeforeEach
    void awaitSystemConnection() {
        await("STOMP system connection").atMost(Duration.ofSeconds(30)).until(relay::isBrokerAvailable);
    }

    @AfterEach
    void verifyCleanup() {
        // All clients have closed. Let registration's AFTER_COMMIT welcome task finish
        // before cleaning this test's isolated MySQL database.
        await("WebSocket sessions and welcome tasks to finish").atMost(TIMEOUT).untilAsserted(() -> {
            assertThat(registry.getUsers()).isEmpty();
            assertThat(notificationExecutor.getQueueSize()).isZero();
            assertThat(notificationExecutor.getActiveCount()).isZero();
        });
        cleaner.resetUserRelatedTables();
        assertThat(relay.isBrokerAvailable()).isTrue();
    }

    protected BookstoreStompTestClient device() {
        return new BookstoreStompTestClient(port, objectMapper);
    }

    protected JwtResponse loginAgain(AuthenticatedUser customer) throws Exception {
        var login = new LoginRequest(customer.user().getUsername(), PASSWORD);
        var response = mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(login)))
                .andExpect(status().isOk()).andReturn().getResponse();
        return objectMapper.readValue(response.getContentAsByteArray(), JwtResponse.class);
    }

    protected String name(AuthenticatedUser customer) {
        return customer.user().getId().toString();
    }

    protected Set<String> sessions(AuthenticatedUser customer) {
        SimpUser user = registry.getUser(name(customer));
        return user == null ? Set.of()
                : user.getSessions().stream().map(SimpSession::getId).collect(Collectors.toSet());
    }

    protected void awaitSessions(AuthenticatedUser customer, String... expected) {
        await("sessions for user " + name(customer)).atMost(TIMEOUT).untilAsserted(() -> {
            assertThat(sessions(customer)).containsExactlyInAnyOrder(expected);
            if (expected.length == 0) {
                assertThat(registry.getUser(name(customer))).isNull();
            }
        });
    }

    /** Spring's client-side session UUID is not the server's WebSocket session ID. */
    protected String connect(BookstoreStompTestClient client, AuthenticatedUser customer) {
        Set<String> before = sessions(customer);
        client.connect(customer.accessToken());
        await("new authenticated session").atMost(TIMEOUT).untilAsserted(() ->
                assertThat(sessions(customer)).containsAll(before).hasSize(before.size() + 1));
        SimpUser user = registry.getUser(name(customer));
        assertThat(user.getPrincipal()).isInstanceOfSatisfying(Authentication.class, auth -> {
            assertThat(auth.isAuthenticated()).isTrue();
            assertThat(auth.getPrincipal()).isEqualTo(new WebSocketPrincipal(customer.user().getId()));
            assertThat(auth.getName()).isEqualTo(name(customer));
        });
        assertHealthy(client);
        return sessions(customer).stream().filter(id -> !before.contains(id)).findFirst().orElseThrow();
    }

    protected String subscribe(BookstoreStompTestClient client, AuthenticatedUser customer) {
        String sessionId = connect(client, customer);
        client.subscribeToNotifications();
        await("registered notification subscription").atMost(TIMEOUT).untilAsserted(() ->
                assertThat(registry.getUser(name(customer)).getSession(sessionId).getSubscriptions())
                        .singleElement().satisfies(sub -> assertThat(sub.getDestination()).isEqualTo(NOTIFICATIONS)));
        return sessionId;
    }

    protected void assertHealthy(BookstoreStompTestClient client) {
        assertThat(client.failure()).isEmpty();
        assertThat(client.isConnected()).isTrue();
    }

    // A generic STOMP ERROR alone cannot distinguish a policy decision from a broker failure.
    // Observe completion only, without retaining frames, credentials or exception messages.
    protected Class<?> assertRejected(SimpMessageType type, Class<? extends Exception> expected,
            String denialMessage, Runnable action) {
        record Outcome(boolean sent, Class<?> error, Class<?> cause, boolean reasonMatches) {}
        CompletableFuture<Outcome> observed = new CompletableFuture<>();
        ChannelInterceptor observer = new ChannelInterceptor() {
            @Override
            public void afterSendCompletion(Message<?> message, MessageChannel channel, boolean sent, Exception ex) {
                if (SimpMessageHeaderAccessor.getMessageType(message.getHeaders()) == type) {
                    observed.complete(new Outcome(sent, ex == null ? null : ex.getClass(),
                            ex == null || ex.getCause() == null ? null : ex.getCause().getClass(),
                            denialMessage == null || (ex != null && denialMessage.equals(ex.getMessage()))));
                }
            }
        };
        inbound.addInterceptor(0, observer);
        try {
            assertThatThrownBy(action::run).isInstanceOfSatisfying(ClientFailure.class,
                    error -> assertThat(error.kind()).isEqualTo(FailureKind.STOMP_ERROR));
            // Inbound completion precedes the server's ERROR frame.
            var outcome = observed.getNow(null);
            assertThat(outcome).as("server observed %s", type).isNotNull();
            assertThat(outcome.sent()).isFalse();
            assertThat(outcome.error()).isEqualTo(expected);
            assertThat(outcome.reasonMatches()).as("server rejected %s for %s", type, denialMessage).isTrue();
            assertThat(relay.isBrokerAvailable()).isTrue();
            return outcome.cause();
        } finally {
            inbound.removeInterceptor(observer);
        }
    }

    protected void assertDenied(SimpMessageType type, String reason, Runnable action) {
        assertRejected(type, AccessDeniedException.class, reason == null ? "Access Denied" : reason, action);
    }

    protected JsonNode notification() {
        return objectMapper.createObjectNode()
                .put("id", UUID.randomUUID().toString())
                .put("title", "Order confirmed")
                .put("message", "Your order has been placed.")
                .put("type", "ORDER_PLACED")
                .put("referenceId", UUID.randomUUID().toString())
                .put("read", false);
    }

    protected void publish(AuthenticatedUser customer, JsonNode payload) {
        messagingTemplate.convertAndSendToUser(name(customer), EXCHANGE, payload);
    }

    protected void expect(BookstoreStompTestClient client, JsonNode... expected) throws InterruptedException {
        List<JsonNode> actual = new ArrayList<>();
        for (int i = 0; i < expected.length; i++) {
            actual.add(client.awaitNotification(TIMEOUT));
        }
        assertThat(actual).containsExactlyInAnyOrder(expected);
        consumed.merge(client, expected.length, Integer::sum);
    }

    // Observe all devices over the same window. Counts include already-consumed frames.
    protected void assertQuiet(BookstoreStompTestClient... clients) {
        await("no extra deliveries on healthy sessions").pollInterval(Duration.ofMillis(25))
                .during(Duration.ofMillis(500)).atMost(Duration.ofSeconds(2)).untilAsserted(() -> {
                    for (var client : clients) {
                        assertHealthy(client);
                        assertThat(client.receivedMessageCount()).isEqualTo(consumed.getOrDefault(client, 0));
                    }
                });
    }
}
