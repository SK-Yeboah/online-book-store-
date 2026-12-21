package com.bookstore.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.Date;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import javax.crypto.SecretKey;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.bookstore.dto.request.LoginRequest;
import com.bookstore.dto.request.NotificationRequest;
import com.bookstore.dto.request.RegisterRequest;
import com.bookstore.entity.User;
import com.bookstore.enums.NotificationType;
import com.bookstore.repository.UserRepository;
import com.bookstore.service.NotificationService;
import com.bookstore.support.TestDatabaseCleaner;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DisplayName("JWT authentication integration")
class JwtAuthenticationIntegrationTest {

    private static final String PASSWORD = "password123";
    private static final String NOTIFICATIONS = "/api/v1/notifications";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private NotificationService notificationService;

    @Autowired
    private TestDatabaseCleaner databaseCleaner;

    @Value("${jwt.secret}")
    private String jwtSecret;

    @BeforeEach
    void cleanDatabase() {
        databaseCleaner.resetUserRelatedTables();
    }

    @Nested
    @DisplayName("public endpoints")
    class PublicEndpoints {

        @Test
        @DisplayName("GET /api/books succeeds without a token")
        void booksWithoutToken() throws Exception {
            mockMvc.perform(get("/api/books")).andExpect(status().isOk());
        }

        @Test
        @DisplayName("registration succeeds without a token")
        void registrationWithoutToken() throws Exception {
            register(unique("publicreg"), unique("publicreg") + "@example.com");
        }

        @Test
        @DisplayName("login succeeds without a token")
        void loginWithoutToken() throws Exception {
            String username = unique("publiclogin");
            register(username, username + "@example.com");
            login(username);
        }

        @Test
        @DisplayName("a public endpoint stays available when the bearer token is malformed")
        void publicEndpointWithMalformedToken() throws Exception {
            mockMvc.perform(get("/api/books").header("Authorization", "Bearer not-a-jwt"))
                    .andExpect(status().isOk());
        }
    }

    @Nested
    @DisplayName("protected endpoints")
    class ProtectedEndpoints {

        @Test
        @DisplayName("missing token returns 401")
        void missingToken() throws Exception {
            mockMvc.perform(get(NOTIFICATIONS)).andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("invalid token returns 401")
        void invalidToken() throws Exception {
            mockMvc.perform(get(NOTIFICATIONS).header("Authorization", "Bearer not-a-jwt"))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("expired token returns 401")
        void expiredToken() throws Exception {
            String username = unique("expired");
            register(username, username + "@example.com");
            String expired = expiredAccessToken(username);

            mockMvc.perform(get(NOTIFICATIONS).header("Authorization", "Bearer " + expired))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("valid token grants access to the customer's notifications")
        void validTokenReadsOwnNotifications() throws Exception {
            Session customer = registerAndLogin("owner");
            persist(customer.user(), "order-owner", "Owner order");

            mockMvc.perform(get(NOTIFICATIONS).header("Authorization", "Bearer " + customer.accessToken()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content[?(@.referenceId == 'order-owner')]").isNotEmpty());
        }

        @Test
        @DisplayName("a customer cannot mark another customer's notification as read")
        void cannotAccessAnotherCustomersNotification() throws Exception {
            Session owner = registerAndLogin("owner");
            Session other = registerAndLogin("other");
            long notificationId = persist(owner.user(), "order-private", "Private order").id();

            mockMvc.perform(put(NOTIFICATIONS + "/" + notificationId + "/read")
                            .header("Authorization", "Bearer " + other.accessToken()))
                    .andExpect(status().isNotFound());
        }

        @Test
        @DisplayName("a regular customer cannot access an admin endpoint")
        void customerCannotAccessAdminEndpoint() throws Exception {
            Session customer = registerAndLogin("customer");

            mockMvc.perform(get("/api/admin/orders")
                            .header("Authorization", "Bearer " + customer.accessToken()))
                    .andExpect(status().isForbidden());
        }
    }

    @Nested
    @DisplayName("token revocation")
    class TokenRevocation {

        @Test
        @DisplayName("logout rejects the same access token on protected and public endpoints")
        void logoutRejectsReusedAccessToken() throws Exception {
            Session customer = registerAndLogin("logout");

            mockMvc.perform(get(NOTIFICATIONS).header("Authorization", "Bearer " + customer.accessToken()))
                    .andExpect(status().isOk());

            mockMvc.perform(post("/api/auth/logout")
                            .header("Authorization", "Bearer " + customer.accessToken())
                            .param("refreshToken", customer.refreshToken()))
                    .andExpect(status().isNoContent());

            mockMvc.perform(get(NOTIFICATIONS).header("Authorization", "Bearer " + customer.accessToken()))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error").value("Token has been revoked"));

            mockMvc.perform(get("/api/books").header("Authorization", "Bearer " + customer.accessToken()))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error").value("Token has been revoked"));
        }
    }

    @Nested
    @DisplayName("authentication isolation")
    class AuthenticationIsolation {

        @Test
        @DisplayName("each customer sees only their own notification")
        void customersSeeOnlyTheirOwnResources() throws Exception {
            Session first = registerAndLogin("isoa");
            Session second = registerAndLogin("isob");
            persist(first.user(), "order-a", "A order");
            persist(second.user(), "order-b", "B order");

            mockMvc.perform(get(NOTIFICATIONS).header("Authorization", "Bearer " + first.accessToken()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content[?(@.referenceId == 'order-a')]").isNotEmpty())
                    .andExpect(jsonPath("$.content[?(@.referenceId == 'order-b')]").isEmpty());

            mockMvc.perform(get(NOTIFICATIONS).header("Authorization", "Bearer " + second.accessToken()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content[?(@.referenceId == 'order-b')]").isNotEmpty())
                    .andExpect(jsonPath("$.content[?(@.referenceId == 'order-a')]").isEmpty());
        }

        @Test
        @DisplayName("an anonymous request after an authenticated request is not authenticated")
        void authenticatedRequestDoesNotLeakToAnonymousRequest() throws Exception {
            Session customer = registerAndLogin("noleak");

            mockMvc.perform(get(NOTIFICATIONS).header("Authorization", "Bearer " + customer.accessToken()))
                    .andExpect(status().isOk());

            mockMvc.perform(get(NOTIFICATIONS)).andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("concurrent requests keep independent security contexts")
        void concurrentCustomersStayIndependent() throws Exception {
            Session first = registerAndLogin("conca");
            Session second = registerAndLogin("concb");
            persist(first.user(), "order-conc-a", "A concurrent");
            persist(second.user(), "order-conc-b", "B concurrent");

            ExecutorService executor = Executors.newFixedThreadPool(2);
            try {
                Future<MvcResult> firstResult = executor.submit(readNotifications(first.accessToken()));
                Future<MvcResult> secondResult = executor.submit(readNotifications(second.accessToken()));

                assertOwnNotification(firstResult.get(), "order-conc-a", "order-conc-b");
                assertOwnNotification(secondResult.get(), "order-conc-b", "order-conc-a");
            } finally {
                executor.shutdownNow();
            }
        }
    }

    @Nested
    @DisplayName("refresh token flow")
    class RefreshTokenFlow {

        @Test
        @DisplayName("rotated access token works and the consumed refresh token is rejected")
        void refreshRotatesAndRejectsReuse() throws Exception {
            Session customer = registerAndLogin("refresh");

            MvcResult refreshed = mockMvc.perform(post("/api/auth/refresh")
                            .param("refreshToken", customer.refreshToken()))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode rotated = objectMapper.readTree(refreshed.getResponse().getContentAsString());
            String newAccessToken = rotated.get("accessToken").asText();
            String newRefreshToken = rotated.get("refreshToken").asText();
            assertThat(newAccessToken).isNotBlank();
            assertThat(newRefreshToken).isNotEqualTo(customer.refreshToken());

            mockMvc.perform(get(NOTIFICATIONS).header("Authorization", "Bearer " + newAccessToken))
                    .andExpect(status().isOk());

            mockMvc.perform(post("/api/auth/refresh")
                            .param("refreshToken", customer.refreshToken()))
                    .andExpect(status().isUnauthorized());
        }
    }

    private void register(String username, String email) throws Exception {
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegisterRequest(username, email, PASSWORD))))
                .andExpect(status().isCreated());
    }

    private Session login(String username) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest(username, PASSWORD))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        User user = userRepository.findByUsername(username).orElseThrow();
        return new Session(user, body.get("accessToken").asText(), body.get("refreshToken").asText());
    }

    private Session registerAndLogin(String prefix) throws Exception {
        String username = unique(prefix);
        register(username, username + "@example.com");
        return login(username);
    }

    private com.bookstore.dto.response.NotificationResponse persist(User recipient, String referenceId, String title) {
        return notificationService.createNotification(
                new NotificationRequest(title, "Message for " + title, NotificationType.ORDER_PLACED, referenceId),
                recipient);
    }

    private String expiredAccessToken(String username) {
        SecretKey key = Keys.hmacShaKeyFor(HexFormat.of().parseHex(jwtSecret));
        return Jwts.builder()
                .setSubject(username)
                .setId(UUID.randomUUID().toString())
                .setIssuedAt(Date.from(Instant.now().minusSeconds(120)))
                .setExpiration(Date.from(Instant.now().minusSeconds(30)))
                .signWith(key, SignatureAlgorithm.HS256)
                .compact();
    }

    private Callable<MvcResult> readNotifications(String accessToken) {
        return () -> mockMvc.perform(get(NOTIFICATIONS).header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andReturn();
    }

    private void assertOwnNotification(MvcResult result, String presentReference, String absentReference) throws Exception {
        JsonNode content = objectMapper.readTree(result.getResponse().getContentAsString()).get("content");
        boolean present = false;
        boolean absent = true;
        for (JsonNode item : content) {
            String referenceId = item.path("referenceId").asText();
            if (presentReference.equals(referenceId)) {
                present = true;
            }
            if (absentReference.equals(referenceId)) {
                absent = false;
            }
        }
        assertThat(present).isTrue();
        assertThat(absent).isTrue();
    }

    private static String unique(String prefix) {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String username = prefix + suffix;
        return username.length() <= 30 ? username : username.substring(0, 30);
    }

    private record Session(User user, String accessToken, String refreshToken) {
    }
}
