package com.bookstore.integration;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.security.authentication.BadCredentialsException;
import org.testcontainers.containers.RabbitMQContainer;

import com.fasterxml.jackson.databind.JsonNode;

class WebSocketResourceCleanupIntegrationTest extends AbstractWebSocketIntegrationTest {

    private static final Duration HTTP_TIMEOUT = Duration.ofSeconds(3);
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(HTTP_TIMEOUT).build();

    @Autowired private RabbitMQContainer rabbitMq;
    private Resources baseline;

    @BeforeEach
    void captureBrokerBaseline() throws Exception {
        assertThat(rabbitMq.isRunning()).isTrue();
        assertThat(rabbitMq.getHttpPort()).isPositive();
        await("RabbitMQ management plugin").atMost(Duration.ofSeconds(30))
                .ignoreException(ConnectException.class).until(() -> get("overview").hasNonNull("rabbitmq_version"));
        baseline = resources();
    }

    @Test
    void normalDisconnectRemovesSessionQueueAndBindingAndCloseIsIdempotent() throws Exception {
        var customer = registerAndLogin("wsclose");
        try (var client = device()) {
            String id = subscribe(client, customer);
            Binding binding = awaitBinding(id);
            client.close();
            client.close();
            assertThat(client.isConnected()).isFalse();
            awaitSessions(customer);
            awaitRemoval(binding);
            assertThat(relay.isBrokerAvailable()).isTrue();
        }
    }

    @Test
    void closingUnconnectedClientIsSafe() {
        try (var client = device()) {
            client.close();
            assertThat(client.isConnected()).isFalse();
            assertThat(client.failure()).isEmpty();
        }
    }

    @Test
    void closingOneDeviceRemovesOnlyItsOwnResources() throws Exception {
        var customer = registerAndLogin("wspartial");
        Binding first;
        try (var one = device()) {
            String survivor = subscribe(one, customer);
            first = awaitBinding(survivor);
            Binding second;
            try (var two = device()) {
                second = awaitBinding(subscribe(two, customer));
                assertThat(second.queue()).isNotEqualTo(first.queue());
            }
            awaitSessions(customer, survivor);
            awaitRemoval(second);
            assertThat(awaitBinding(survivor)).isEqualTo(first);
            var control = notification();
            publish(customer, control);
            expect(one, control);
            assertQuiet(one);
        }
        awaitSessions(customer);
        awaitRemoval(first);
    }

    @Test
    void failedHandshakeLeavesNoRegisteredUser() {
        try (var client = device()) {
            assertRejected(SimpMessageType.CONNECT, BadCredentialsException.class, null,
                    client::connectWithoutCredentials);
            assertThat(client.isConnected()).isFalse();
            assertThat(registry.getUsers()).isEmpty();
        }
    }

    @Test
    void serverDenialCleansUpAnAlreadySubscribedSession() throws Exception {
        var customer = registerAndLogin("wsdenied");
        try (var client = device()) {
            Binding binding = awaitBinding(subscribe(client, customer));
            assertDenied(SimpMessageType.SUBSCRIBE, null, () -> client.subscribe("/topic/notifications"));
            // Verify server cleanup before try-with-resources can disconnect the client.
            awaitSessions(customer);
            awaitRemoval(binding);
        }
    }

    @Test
    void repeatedConnectionsStartEmptyAndLeaveNoStaleSessionsOrBrokerResources() throws Exception {
        var customer = registerAndLogin("wscycles");
        Set<String> ids = new HashSet<>();
        for (int cycle = 0; cycle < 3; cycle++) {
            Binding binding;
            try (var client = device()) {
                String id = connect(client, customer);
                assertThat(ids.add(id)).isTrue();
                awaitSessions(customer, id);
                assertThat(registry.getUser(name(customer)).getSession(id).getSubscriptions()).isEmpty();
                publish(customer, notification());
                assertQuiet(client);
                client.subscribeToNotifications();
                binding = awaitBinding(id);
                var current = notification();
                publish(customer, current);
                expect(client, current);
                assertQuiet(client);
            }
            awaitSessions(customer);
            awaitRemoval(binding);
            assertThat(relay.isBrokerAvailable()).isTrue();
        }
    }

    private record Binding(String routingKey, String queue) {}
    private record Resources(Set<String> queues, Set<Binding> bindings) {}

    private Binding awaitBinding(String sessionId) {
        // Spring appends the server session ID, not the customer's ID, to the routing key.
        String key = "notifications-user" + sessionId;
        var bindings = await("new temporary queue and amq.direct binding for " + sessionId)
                .atMost(TIMEOUT).until(() -> {
                    Resources current = resources();
                    return current.bindings().stream()
                            .filter(b -> b.routingKey().equals(key) && !baseline.bindings().contains(b))
                            .filter(b -> current.queues().contains(b.queue()) && !baseline.queues().contains(b.queue()))
                            .toList();
                }, matches -> !matches.isEmpty());
        assertThat(bindings).hasSize(1);
        return bindings.get(0);
    }

    private void awaitRemoval(Binding binding) {
        await("temporary queue and binding removed for " + binding.routingKey()).atMost(TIMEOUT)
                .untilAsserted(() -> {
                    Resources current = resources();
                    assertThat(current.queues()).doesNotContain(binding.queue());
                    assertThat(current.bindings()).noneMatch(b -> b.queue().equals(binding.queue())
                            || b.routingKey().equals(binding.routingKey()));
                });
    }

    private Resources resources() throws IOException, InterruptedException {
        Set<String> queues = new HashSet<>();
        for (JsonNode queue : get("queues/%2F")) {
            queues.add(queue.required("name").asText());
        }
        Set<Binding> bindings = new HashSet<>();
        for (JsonNode entry : get("bindings/%2F")) {
            if ("amq.direct".equals(entry.required("source").asText())
                    && "queue".equals(entry.required("destination_type").asText())) {
                bindings.add(new Binding(entry.required("routing_key").asText(), entry.required("destination").asText()));
            }
        }
        return new Resources(queues, bindings);
    }

    private JsonNode get(String path) throws IOException, InterruptedException {
        String credentials = rabbitMq.getAdminUsername() + ":" + rabbitMq.getAdminPassword();
        var request = HttpRequest.newBuilder(URI.create(rabbitMq.getHttpUrl() + "/api/" + path))
                .timeout(HTTP_TIMEOUT)
                .header("Authorization", "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes(UTF_8)))
                .GET().build();
        var response = HTTP.send(request, HttpResponse.BodyHandlers.ofByteArray());
        assertThat(response.statusCode()).as("RabbitMQ GET %s", path).isEqualTo(200);
        var body = objectMapper.readTree(response.body());
        if (!path.equals("overview")) {
            assertThat(body.isArray()).as("RabbitMQ %s collection", path).isTrue();
        }
        return body;
    }
}
