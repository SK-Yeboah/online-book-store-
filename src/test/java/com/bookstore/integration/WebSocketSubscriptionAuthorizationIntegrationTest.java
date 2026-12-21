package com.bookstore.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.messaging.simp.SimpMessageType.MESSAGE;
import static org.springframework.messaging.simp.SimpMessageType.SUBSCRIBE;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.security.core.Authentication;

import com.bookstore.entity.User.Role;
import com.bookstore.integration.support.BookstoreStompTestClient;

class WebSocketSubscriptionAuthorizationIntegrationTest extends AbstractWebSocketIntegrationTest {

    @Test
    void privateSubscriptionReceivesBrokerReceiptAndTargetedNotification() throws Exception {
        var customer = registerAndLogin("wsallowed");
        try (var client = device()) {
            subscribe(client, customer);
            var payload = notification();
            publish(customer, payload);
            expect(client, payload);
            assertQuiet(client);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/user/{other}" + EXCHANGE, "/user/{self}" + EXCHANGE, EXCHANGE,
            "/queue/john.notifications", "/topic/notifications", "/app/notifications",
            "/user/queue/notifications", "/user/**", "/user/exchange/amq.direct/*",
            NOTIFICATIONS + "/extra", "/user/exchange/amq.direct/Notifications"
    })
    void deniesUnauthorizedDestinations(String destination) throws Exception {
        verifyDenial(Role.ROLE_USER, SUBSCRIBE, null, (client, self, other) ->
                client.subscribe(destination.replace("{self}", name(self)).replace("{other}", name(other))));
    }

    @ParameterizedTest
    @CsvSource({
            "id, second, Invalid subscription header value",
            "ack, client, Unsupported acknowledgement mode",
            "ack, client-individual, Unsupported acknowledgement mode",
            "ack, unknown, Unsupported acknowledgement mode",
            "x-queue-name, custom, Unsupported subscription header",
            "durable, true, Unsupported subscription header",
            "auto-delete, false, Unsupported subscription header",
            "exclusive, true, Unsupported subscription header",
            "prefetch-count, 1, Unsupported subscription header",
            "x-message-ttl, 60000, Unsupported subscription header",
            "x-max-length, 10, Unsupported subscription header",
            "x-dead-letter-exchange, amq.direct, Unsupported subscription header",
            "x-queue-type, classic, Unsupported subscription header",
            "Authorization, Bearer unused, Unsupported subscription header"
    })
    void deniesInvalidNativeHeaders(String header, String value, String reason) throws Exception {
        verifyDenial(Role.ROLE_USER, SUBSCRIBE, reason, (client, self, other) ->
                client.subscribeWithHeader(header, header.equals("id") ? UUID.randomUUID().toString() : value));
    }

    @ParameterizedTest
    @CsvSource({
            "ROLE_USER, " + NOTIFICATIONS,
            "ROLE_USER, /user/{other}" + EXCHANGE,
            "ROLE_USER, " + EXCHANGE,
            "ROLE_USER, /queue/john.notifications",
            "ROLE_USER, /topic/notifications",
            "ROLE_USER, /app/notifications",
            "ROLE_ADMIN, /user/{other}" + EXCHANGE,
            "ROLE_ADMIN, " + EXCHANGE,
            "ROLE_ADMIN, /app/notifications"
    })
    void deniesClientPublishingEvenForAdministrators(Role role, String destination) throws Exception {
        verifyDenial(role, MESSAGE, null, (client, self, other) ->
                client.send(destination.replace("{other}", name(other)), notification()));
    }

    @FunctionalInterface
    private interface Attempt {
        void perform(BookstoreStompTestClient client, AuthenticatedUser self, AuthenticatedUser other);
    }

    private void verifyDenial(Role role, SimpMessageType type, String reason, Attempt attempt) throws Exception {
        var other = registerAndLogin("wsobserver");
        var self = registerAndLogin("wspolicy");
        if (role == Role.ROLE_ADMIN) {
            // Public registration only creates customers. Authenticate again after promotion.
            self.user().setRole(role);
            userRepository.saveAndFlush(self.user());
        }
        var actor = role == Role.ROLE_ADMIN
                ? new AuthenticatedUser(self.user(), loginAgain(self).getAccessToken()) : self;
        try (var observer = device(); var client = device()) {
            String survivor = subscribe(observer, other);
            String id = connect(client, actor);
            var session = registry.getUser(name(actor)).getSession(id);
            var authentication = (Authentication) session.getUser().getPrincipal();
            assertThat(authentication.getAuthorities()).extracting("authority").containsExactly(role.name());
            assertThat(session.getSubscriptions()).isEmpty();
            assertDenied(type, reason, () -> attempt.perform(client, actor, other));
            awaitSessions(actor);
            assertThat(session.getSubscriptions()).isEmpty();
            assertThat(client.receivedMessageCount()).isZero();
            awaitSessions(other, survivor);
            var control = notification();
            publish(other, control);
            expect(observer, control);
            assertQuiet(observer);
        }
    }
}
