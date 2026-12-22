package com.bookstore.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.messaging.simp.broker.AbstractBrokerMessageHandler;
import org.springframework.messaging.simp.stomp.StompBrokerRelayMessageHandler;
import org.testcontainers.containers.RabbitMQContainer;

// The feature flag must be visible when Spring evaluates @ConditionalOnProperty,
// before the container's DynamicPropertyRegistrar supplies the relay settings.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "bookstore.websocket.enabled=true")
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import(RabbitMqStompTestcontainersConfig.class)
@DisplayName("RabbitMQ STOMP broker relay")
class WebSocketBrokerIntegrationTest extends AbstractNotificationMySqlTest {

    private static final int STOMP_PORT = 61613;

    @Autowired
    private RabbitMQContainer rabbitMq;

    @Autowired
    @Qualifier("stompBrokerRelayMessageHandler")
    private AbstractBrokerMessageHandler brokerRelay;

    @Test
    @DisplayName("RabbitMQ starts with a dynamically mapped STOMP listener")
    void rabbitMqExposesStompOnDynamicPort() {
        assertThat(rabbitMq.isRunning()).isTrue();
        assertThat(rabbitMq.getExposedPorts()).contains(STOMP_PORT);
        // Explicit host bindings would pin the test to ports outside Docker's allocation.
        assertThat(rabbitMq.getPortBindings()).isEmpty();
        assertThat(rabbitMq.getMappedPort(STOMP_PORT)).isPositive();
    }

    @Test
    @DisplayName("The running external relay targets the isolated RabbitMQ container")
    void relayUsesRabbitMqContainer() {
        assertThat(brokerRelay).isInstanceOfSatisfying(StompBrokerRelayMessageHandler.class, relay -> {
            assertThat(relay.isRunning()).isTrue();
            assertThat(relay.getRelayHost()).isEqualTo(rabbitMq.getHost());
            assertThat(relay.getRelayPort()).isEqualTo(rabbitMq.getMappedPort(STOMP_PORT));
        });
    }

    @Test
    @DisplayName("The STOMP system session connects to RabbitMQ within 30 seconds")
    void stompSystemConnectionBecomesAvailable() {
        // The handler starts before the asynchronous STOMP handshake completes.
        await().atMost(Duration.ofSeconds(30))
                .pollInterval(Duration.ofMillis(500))
                .untilAsserted(() -> assertThat(brokerRelay.isBrokerAvailable())
                        .as("STOMP system connection to %s:%d (relay running: %s)",
                                rabbitMq.getHost(), rabbitMq.getMappedPort(STOMP_PORT), brokerRelay.isRunning())
                        .isTrue());
    }
}
