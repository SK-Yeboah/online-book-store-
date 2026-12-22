package com.bookstore.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.validation.ValidationAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

@DisplayName("TrustedOriginProperties")
class TrustedOriginPropertiesTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ValidationAutoConfiguration.class))
            .withUserConfiguration(EnableTrustedOrigins.class);

    @Test
    @DisplayName("binds a comma-separated origin list")
    void bindsAllowedOrigins() {
        runner.withPropertyValues(
                "cors.allowed-origins=http://localhost:3000,http://localhost:5173")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(TrustedOriginProperties.class).getAllowedOrigins())
                            .containsExactly("http://localhost:3000", "http://localhost:5173");
                });
    }

    @Test
    @DisplayName("rejects an empty origin list")
    void rejectsEmptyOrigins() {
        runner.withPropertyValues("cors.allowed-origins=")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    @DisplayName("rejects a wildcard origin")
    void rejectsWildcardOrigin() {
        runner.withPropertyValues("cors.allowed-origins=*")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    @DisplayName("rejects a malformed origin with a path")
    void rejectsOriginWithPath() {
        runner.withPropertyValues("cors.allowed-origins=https://app.example.com/callback")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    @DisplayName("rejects an origin that contains credentials")
    void rejectsOriginWithCredentials() {
        runner.withPropertyValues("cors.allowed-origins=https://user:pass@app.example.com")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    @DisplayName("production rejects an HTTP origin")
    void productionRejectsHttpOrigin() {
        runner.withPropertyValues(
                "spring.profiles.active=prod",
                "cors.allowed-origins=http://app.example.com")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    @DisplayName("production rejects a localhost origin")
    void productionRejectsLocalhostOrigin() {
        runner.withPropertyValues(
                "spring.profiles.active=prod",
                "cors.allowed-origins=https://localhost:3000")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    @DisplayName("production rejects a literal IP origin")
    void productionRejectsLiteralIpOrigin() {
        runner.withPropertyValues(
                "spring.profiles.active=prod",
                "cors.allowed-origins=https://203.0.113.10")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    @DisplayName("production accepts an HTTPS hostname origin")
    void productionAcceptsHttpsHostname() {
        runner.withPropertyValues(
                "spring.profiles.active=prod",
                "cors.allowed-origins=https://app.example.com")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(TrustedOriginProperties.class).getAllowedOrigins())
                            .containsExactly("https://app.example.com");
                });
    }

    @Configuration
    @EnableConfigurationProperties(TrustedOriginProperties.class)
    static class EnableTrustedOrigins {
    }
}
