package com.bookstore.integration;

import com.bookstore.dto.request.LoginRequest;
import com.bookstore.dto.request.NotificationRequest;
import com.bookstore.dto.request.RegisterRequest;
import com.bookstore.dto.response.NotificationResponse;
import com.bookstore.entity.User;
import com.bookstore.enums.NotificationType;
import com.bookstore.repository.UserRepository;
import com.bookstore.service.NotificationService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.MySQLContainer;
import org.springframework.boot.test.context.TestConfiguration;

import jakarta.persistence.EntityManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.function.Function;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Starts one MySQL 8 container for the notification integration tests and runs the real
 * Flyway migrations. The {@code it} profile keeps these tests off the local {@code test}
 * database, which disables Flyway and uses Hibernate create-drop.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("it")
@Import(AbstractNotificationMySqlTest.MysqlTestcontainersConfig.class)
public abstract class AbstractNotificationMySqlTest {

    protected static final String PASSWORD = "password123";

    @Autowired
    protected MockMvc mockMvc;

    @Autowired
    protected ObjectMapper objectMapper;

    @Autowired
    protected NotificationService notificationService;

    @Autowired
    protected UserRepository userRepository;

    @Autowired
    protected JdbcTemplate jdbcTemplate;

    @Autowired
    protected EntityManager entityManager;

    @Autowired
    protected PlatformTransactionManager transactionManager;

    @TestConfiguration(proxyBeanMethods = false)
    static class MysqlTestcontainersConfig {

        @Bean
        @ServiceConnection
        MySQLContainer<?> mysqlContainer() {
            // A missing connect timeout makes the startup probe block forever when Docker
            // accepts the TCP connection but never returns the MySQL handshake.
            return new MySQLContainer<>("mysql:8.0")
                    .withStartupTimeoutSeconds(180)
                    .withUrlParam("connectTimeout", "5000")
                    .withUrlParam("socketTimeout", "30000");
        }
    }

    protected AuthenticatedUser registerAndLogin(String prefix) throws Exception {
        String username = uniqueUsername(prefix);
        String email = username + "@example.com";
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegisterRequest(username, email, PASSWORD))))
                .andExpect(status().isCreated());

        String body = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest(username, PASSWORD))))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String accessToken = objectMapper.readTree(body).get("accessToken").asText();
        User user = userRepository.findByUsername(username).orElseThrow();
        return new AuthenticatedUser(user, accessToken);
    }

    protected NotificationResponse persist(
            User recipient, NotificationType type, String referenceId, String title) {
        return notificationService.createNotification(
                new NotificationRequest(
                        title,
                        "Message for " + title,
                        type,
                        referenceId,
                        eventIdFor(type, referenceId)),
                recipient);
    }

    private static String eventIdFor(NotificationType type, String referenceId) {
        return switch (type) {
            case ORDER_RETURNED, PAYMENT_FAILED, PAYMENT_REFUNDED, STOCK_AVAILABLE ->
                    referenceId == null || referenceId.isBlank() ? "event-fixed" : "event-" + referenceId;
            case SECURITY_ALERT -> "event-fixed";
            default -> null;
        };
    }

    protected static String bearer(String accessToken) {
        return "Bearer " + accessToken;
    }

    /**
     * Reads after the service transaction has committed. A new transaction gets its own
     * persistence context, so a bulk update cannot leave a stale cached entity behind.
     */
    protected <T> T readCommitted(Function<EntityManager, T> query) {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setReadOnly(true);
        return template.execute(status -> {
            entityManager.clear();
            return query.apply(entityManager);
        });
    }

    private static String uniqueUsername(String prefix) {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String username = prefix + suffix;
        return username.length() <= 30 ? username : username.substring(0, 30);
    }

    protected record AuthenticatedUser(User user, String accessToken) {
    }
}
