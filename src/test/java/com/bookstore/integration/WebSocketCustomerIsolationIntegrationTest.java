package com.bookstore.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.bookstore.integration.support.BookstoreStompTestClient;

class WebSocketCustomerIsolationIntegrationTest extends AbstractWebSocketIntegrationTest {

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void onlyTheAddressedCustomerReceivesTheNotification(boolean targetFirst) throws Exception {
        withCustomers((a, b) -> {
            var payload = notification();
            var recipient = targetFirst ? a : b;
            publish(recipient.customer(), payload);
            expect(recipient.device(), payload);
            assertQuiet(a.device(), b.device());
        });
    }

    @Test
    void interleavedBatchesStayIsolatedWithoutAssumingDeliveryOrder() throws Exception {
        withCustomers((a, b) -> {
            var a1 = notification();
            var a2 = notification();
            var b1 = notification();
            var b2 = notification();
            publish(a.customer(), a1);
            publish(b.customer(), b1);
            publish(a.customer(), a2);
            publish(b.customer(), b2);
            expect(a.device(), a1, a2);
            expect(b.device(), b1, b2);
            assertQuiet(a.device(), b.device());
        });
    }

    @Test
    void concurrentPublishersResolveDifferentCustomers() throws Exception {
        withCustomers((a, b) -> {
            var first = notification();
            var second = notification();
            var start = new CyclicBarrier(2);
            var publishers = Executors.newFixedThreadPool(2);
            try {
                var left = publishers.submit(() -> {
                    start.await(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
                    publish(a.customer(), first);
                    return null;
                });
                var right = publishers.submit(() -> {
                    start.await(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
                    publish(b.customer(), second);
                    return null;
                });
                left.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
                right.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            } finally {
                publishers.shutdownNow();
            }
            expect(a.device(), first);
            expect(b.device(), second);
            assertQuiet(a.device(), b.device());
        });
    }

    @Test
    void nonexistentRecipientDoesNotFallBackToConnectedCustomers() throws Exception {
        withCustomers((a, b) -> {
            long absent = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
            assertThat(userRepository.existsById(absent)).isFalse();
            messagingTemplate.convertAndSendToUser(Long.toString(absent), EXCHANGE, notification());
            assertQuiet(a.device(), b.device());
        });
    }

    @Test
    void disconnectedRecipientDoesNotLeakToRemainingCustomer() throws Exception {
        withCustomers((a, b) -> {
            a.device().close();
            awaitSessions(a.customer());
            publish(a.customer(), notification());
            var control = notification();
            publish(b.customer(), control);
            expect(b.device(), control);
            assertQuiet(b.device());
        });
    }

    private record Recipient(AuthenticatedUser customer, BookstoreStompTestClient device) {}

    @FunctionalInterface
    private interface Scenario {
        void run(Recipient a, Recipient b) throws Exception;
    }

    private void withCustomers(Scenario scenario) throws Exception {
        var a = registerAndLogin("wsleft");
        var b = registerAndLogin("wsright");
        try (var left = device(); var right = device()) {
            subscribe(left, a);
            subscribe(right, b);
            // First prove both directions work before interpreting silence as isolation.
            var first = notification();
            var second = notification();
            publish(a, first);
            publish(b, second);
            expect(left, first);
            expect(right, second);
            scenario.run(new Recipient(a, left), new Recipient(b, right));
        }
    }
}
