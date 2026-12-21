package com.bookstore.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.Environment;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.mock.env.MockEnvironment;

import com.bookstore.BookstoreApplication;

@DisplayName("Profile configuration")
class ProfileConfigurationTest {

    // Use only the profiles selected by each test, not CI's SPRING_PROFILES_ACTIVE=test.
    private final ApplicationContextRunner configRunner = new ApplicationContextRunner()
            .withInitializer(context -> context.getEnvironment().getPropertySources()
                    .remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME))
            .withInitializer(new ConfigDataApplicationContextInitializer());

    @Test
    @DisplayName("shared configuration binds application name and disables WebSocket by default")
    void sharedConfigurationBinding() {
        configRunner.run(context -> {
            Environment environment = context.getEnvironment();
            assertThat(environment.getActiveProfiles()).isEmpty();
            assertThat(environment.getProperty("spring.application.name")).isEqualTo("online-book-store");
            assertThat(environment.getProperty("spring.jpa.hibernate.ddl-auto")).isEqualTo("validate");
            assertThat(environment.getProperty("bookstore.websocket.enabled")).isEqualTo("false");
            assertThat(environment.getProperty("security.actuator.prometheus-public")).isEqualTo("false");
            assertThat(environment.getProperty("security.swagger-public")).isEqualTo("false");
            assertThat(environment.getProperty("cors.allowed-origins")).isNull();
        });
    }

    @Test
    @DisplayName("dev profile overrides origins, tooling, and local RabbitMQ settings")
    void developmentProfileOverrides() {
        configRunner.withPropertyValues(
                "spring.profiles.active=dev",
                "JWT_SECRET=dev-profile-placeholder-secret-value-32b",
                "DB_PASSWORD=dev-db-placeholder",
                "PAYSTACK_SECRET_KEY=sk_test_placeholder",
                "PAYSTACK_PUBLIC_KEY=pk_test_placeholder",
                "RABBITMQ_USERNAME=bookstore",
                "RABBITMQ_PASSWORD=dev-rabbit-placeholder")
                .run(context -> {
                    Environment environment = context.getEnvironment();
                    assertThat(environment.getActiveProfiles()).containsExactly("dev");
                    assertThat(environment.getProperty("cors.allowed-origins"))
                            .isEqualTo("http://localhost:3000,http://localhost:5173,http://localhost:4200");
                    assertThat(environment.getProperty("bookstore.websocket.enabled")).isEqualTo("true");
                    assertThat(environment.getProperty("bookstore.websocket.relay.host")).isEqualTo("localhost");
                    assertThat(environment.getProperty("management.health.redis.enabled")).isEqualTo("false");
                    assertThat(environment.getProperty("security.swagger-public")).isEqualTo("true");
                    assertThat(environment.getProperty("spring.jpa.show-sql")).isEqualTo("true");
                });
    }

    @Test
    @DisplayName("prod profile requires explicit origins and keeps developer tooling off")
    void productionProfileOverrides() {
        configRunner.withPropertyValues(
                "spring.profiles.active=prod",
                "JWT_SECRET=prod-profile-placeholder-secret-value-32b",
                "DB_HOST=db.internal",
                "DB_NAME=bookstore",
                "DB_USERNAME=bookstore",
                "DB_PASSWORD=prod-db-placeholder",
                "REDIS_HOST=redis.internal",
                "CORS_ALLOWED_ORIGINS=https://app.example.com",
                "PAYMENT_PROVIDER=paystack",
                "PAYMENT_CALLBACK_URL=https://app.example.com/payment/callback",
                "PAYMENT_WEBHOOK_SECRET=prod-webhook-placeholder",
                "PAYSTACK_SECRET_KEY=sk_live_placeholder",
                "PAYSTACK_PUBLIC_KEY=pk_live_placeholder")
                .run(context -> {
                    Environment environment = context.getEnvironment();
                    assertThat(environment.getActiveProfiles()).containsExactly("prod");
                    assertThat(environment.getProperty("cors.allowed-origins"))
                            .isEqualTo("https://app.example.com");
                    assertThat(environment.getProperty("security.swagger-public")).isEqualTo("false");
                    assertThat(environment.getProperty("security.actuator.prometheus-public")).isEqualTo("false");
                    assertThat(environment.getProperty("springdoc.swagger-ui.enabled")).isEqualTo("false");
                    assertThat(environment.getProperty("spring.jpa.show-sql")).isEqualTo("false");
                    assertThat(environment.getProperty("bookstore.websocket.enabled")).isEqualTo("false");
                    assertThat(environment.getProperty("payment.provider")).isEqualTo("paystack");
                    assertThat(environment.getProperty("spring.datasource.url"))
                            .contains("db.internal")
                            .contains("requireSSL=true");
                });
    }

    @Test
    @DisplayName("no profile is rejected")
    void missingProfileIsRejected() {
        MockEnvironment environment = new MockEnvironment();
        ProfileCompatibilityEnvironmentPostProcessor processor =
                new ProfileCompatibilityEnvironmentPostProcessor();

        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> processor.postProcessEnvironment(environment, new SpringApplication(BookstoreApplication.class)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("No profile is active by default");
    }

    @Test
    @DisplayName("dev and prod together are rejected")
    void mixedDevAndProdProfilesAreRejected() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("dev", "prod");
        ProfileCompatibilityEnvironmentPostProcessor processor =
                new ProfileCompatibilityEnvironmentPostProcessor();

        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> processor.postProcessEnvironment(environment, new SpringApplication(BookstoreApplication.class)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Incompatible Spring profiles");
    }

    @Test
    @DisplayName("starting the application with mixed profiles fails before business beans load")
    void mixedProfilesFailApplicationStartup() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new SpringApplicationBuilder(BookstoreApplication.class)
                .profiles("dev", "prod")
                .web(WebApplicationType.NONE)
                .run())
                .hasStackTraceContaining("Incompatible Spring profiles");
    }

    @Test
    @DisplayName("starting the application with no profile fails before business beans load")
    void missingProfileFailsApplicationStartup() {
        var environment = new StandardEnvironment();
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new SpringApplicationBuilder(BookstoreApplication.class)
                .environment(environment)
                .web(WebApplicationType.NONE)
                .run())
                .hasStackTraceContaining("No profile is active by default");
    }
}
