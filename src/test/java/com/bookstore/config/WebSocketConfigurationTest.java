package com.bookstore.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.validation.ValidationAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

@DisplayName("WebSocket configuration")
class WebSocketConfigurationTest {

    private final ApplicationContextRunner relayRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ValidationAutoConfiguration.class))
            .withUserConfiguration(EnableRelayProperties.class);

    @Test
    @DisplayName("relay properties bind when WebSocket is enabled")
    void bindsValidRelayProperties() {
        relayRunner.withPropertyValues(
                "bookstore.websocket.relay.host=rabbitmq",
                "bookstore.websocket.relay.port=61613",
                "bookstore.websocket.relay.username=bookstore",
                "bookstore.websocket.relay.password=relay-placeholder",
                "bookstore.websocket.relay.virtual-host=/")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    WebSocketRelayProperties properties = context.getBean(WebSocketRelayProperties.class);
                    assertThat(properties.host()).isEqualTo("rabbitmq");
                    assertThat(properties.port()).isEqualTo(61613);
                    assertThat(properties.toString()).doesNotContain("relay-placeholder");
                });
    }

    @Test
    @DisplayName("enabled WebSocket rejects a blank broker password")
    void rejectsBlankPassword() {
        relayRunner.withPropertyValues(
                "bookstore.websocket.relay.host=rabbitmq",
                "bookstore.websocket.relay.port=61613",
                "bookstore.websocket.relay.username=bookstore",
                "bookstore.websocket.relay.password=",
                "bookstore.websocket.relay.virtual-host=/")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    @DisplayName("enabled WebSocket rejects an invalid broker port")
    void rejectsInvalidPort() {
        relayRunner.withPropertyValues(
                "bookstore.websocket.relay.host=rabbitmq",
                "bookstore.websocket.relay.port=0",
                "bookstore.websocket.relay.username=bookstore",
                "bookstore.websocket.relay.password=relay-placeholder",
                "bookstore.websocket.relay.virtual-host=/")
                .run(context -> assertThat(context).hasFailed());
    }

    @Configuration
    @EnableConfigurationProperties(WebSocketRelayProperties.class)
    static class EnableRelayProperties {
    }
}
