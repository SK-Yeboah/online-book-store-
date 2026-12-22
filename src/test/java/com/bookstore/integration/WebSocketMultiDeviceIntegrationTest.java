package com.bookstore.integration;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.bookstore.integration.support.BookstoreStompTestClient;

class WebSocketMultiDeviceIntegrationTest extends AbstractWebSocketIntegrationTest {

    @Test
    void threeIndependentLoginsShareOneUserAndReceiveOneCopyPerDevice() throws Exception {
        var a = registerAndLogin("wsdevices");
        var b = registerAndLogin("wsindependent");
        var second = anotherLogin(a);
        var third = anotherLogin(a);
        assertThat(second.accessToken().equals(third.accessToken())).isFalse();
        try (var phone = device(); var tablet = device(); var laptop = device(); var other = device()) {
            String one = subscribe(phone, a);
            String two = subscribe(tablet, second);
            String three = subscribe(laptop, third);
            String independent = subscribe(other, b);
            assertThat(new String[]{one, two, three, independent}).doesNotHaveDuplicates();
            assertThat(registry.getUserCount()).isEqualTo(2);
            awaitSessions(a, one, two, three);
            awaitSessions(b, independent);
            deliver(b, other);
            deliver(a, phone, tablet, laptop);
            assertQuiet(phone, tablet, laptop, other);
        }
    }

    @Test
    void connectedDeviceStartsReceivingOnlyAfterSubscribing() throws Exception {
        var a = registerAndLogin("wsjoining");
        var b = registerAndLogin("wsneighbor");
        try (var phone = device(); var tablet = device(); var laptop = device(); var other = device()) {
            subscribe(phone, a);
            subscribe(tablet, anotherLogin(a));
            String third = connect(laptop, anotherLogin(a));
            subscribe(other, b);
            deliver(b, other);
            assertThat(registry.getUser(name(a)).getSession(third).getSubscriptions()).isEmpty();
            deliver(a, phone, tablet);
            assertQuiet(phone, tablet, laptop, other);
            laptop.subscribeToNotifications();
            deliver(a, phone, tablet, laptop);
            assertQuiet(phone, tablet, laptop, other);
        }
    }

    @Test
    void disconnectAndReconnectReplaceOnlyOneSessionThenRemoveTheLastDevice() throws Exception {
        var a = registerAndLogin("wsrejoin");
        var b = registerAndLogin("wssteady");
        try (var other = device()) {
            String survivor = subscribe(other, b);
            deliver(b, other);
            try (var phone = device(); var tablet = device()) {
                String first = subscribe(phone, a);
                String second = subscribe(tablet, anotherLogin(a));
                String previous;
                try (var laptop = device()) {
                    previous = subscribe(laptop, anotherLogin(a));
                    deliver(a, phone, tablet, laptop);
                    assertQuiet(phone, tablet, laptop, other);
                }
                awaitSessions(a, first, second);
                deliver(a, phone, tablet);
                assertQuiet(phone, tablet, other);
                try (var reconnected = device()) {
                    String replacement = subscribe(reconnected, anotherLogin(a));
                    assertThat(replacement).isNotEqualTo(previous);
                    awaitSessions(a, first, second, replacement);
                    deliver(a, phone, tablet, reconnected);
                    assertQuiet(phone, tablet, reconnected, other);
                }
            }
            awaitSessions(a);
            awaitSessions(b, survivor);
            deliver(b, other);
            assertQuiet(other);
        }
    }

    private AuthenticatedUser anotherLogin(AuthenticatedUser customer) throws Exception {
        String token = loginAgain(customer).getAccessToken();
        // Compare booleans so assertion diagnostics never render JWTs.
        assertThat(token.equals(customer.accessToken())).isFalse();
        return new AuthenticatedUser(customer.user(), token);
    }

    private void deliver(AuthenticatedUser customer, BookstoreStompTestClient... recipients)
            throws InterruptedException {
        var payload = notification();
        publish(customer, payload);
        for (var recipient : recipients) {
            expect(recipient, payload);
        }
    }
}
