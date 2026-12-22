package com.bookstore.integration;

import java.time.Duration;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

@TestConfiguration(proxyBeanMethods = false)
public class RabbitMqStompTestcontainersConfig {

    private static final int STOMP_PORT = 61613;

    private static final String USERNAME = "bookstore_test";
    private static final String PASSWORD = "bookstore_test_password";

    /**
     * Creates an isolated RabbitMQ broker for WebSocket
     * integration testing.
     */
    @Bean
    RabbitMQContainer rabbitMqContainer() {

        RabbitMQContainer container = new RabbitMQContainer(
                DockerImageName.parse("rabbitmq:4.4-management")
        );

        container.withAdminUser(USERNAME);
        container.withAdminPassword(PASSWORD);

        // Reuse the application's RabbitMQ plugin configuration.
        container.withCopyFileToContainer(
                MountableFile.forHostPath(
                        "infra/rabbitmq/enabled_plugins"
                ),
                "/etc/rabbitmq/enabled_plugins"
        );

        // Make the STOMP TCP port accessible to Spring Boot.
        container.addExposedPort(STOMP_PORT);

        // RabbitMQContainer also exposes TLS ports that this non-TLS broker never opens.
        container.waitingFor(
                Wait.forListeningPorts(STOMP_PORT)
                        .withStartupTimeout(Duration.ofMinutes(2))
        );

        return container;
    }

    /**
     * Supplies the dynamically assigned RabbitMQ connection
     * properties to the WebSocket broker relay.
     */
    @Bean
    DynamicPropertyRegistrar rabbitMqRelayProperties(
            RabbitMQContainer rabbitMqContainer
    ) {
        return registry -> {

            registry.add(
                    "bookstore.websocket.enabled",
                    () -> true
            );

            registry.add(
                    "bookstore.websocket.relay.host",
                    rabbitMqContainer::getHost
            );

            registry.add(
                    "bookstore.websocket.relay.port",
                    () -> rabbitMqContainer.getMappedPort(STOMP_PORT)
            );

            registry.add(
                    "bookstore.websocket.relay.username",
                    () -> USERNAME
            );

            registry.add(
                    "bookstore.websocket.relay.password",
                    () -> PASSWORD
            );

            registry.add(
                    "bookstore.websocket.relay.virtual-host",
                    () -> "/"
            );
        };
    }
}