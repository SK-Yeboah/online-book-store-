package com.bookstore.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.security.authentication.BadCredentialsException;

import com.bookstore.dto.response.JwtResponse;
import com.bookstore.exception.RevokedTokenException;

import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.MalformedJwtException;
import io.jsonwebtoken.security.SignatureException;

class WebSocketAuthenticationIntegrationTest extends AbstractWebSocketIntegrationTest {

    @Value("${jwt.secret}") private String jwtSecret;

    @Test
    void verifiedIdentityUsesDatabaseIdRatherThanUsernameOrEmail() throws Exception {
        var customer = registerAndLogin("wsidentity");
        try (var client = device()) {
            String id = connect(client, customer);
            awaitSessions(customer, id);
            assertThat(registry.getUser(name(customer)).getName()).isEqualTo(name(customer))
                    .isNotIn(customer.user().getUsername(), customer.user().getEmail());
            assertThat(registry.getUser(customer.user().getUsername())).isNull();
            assertThat(registry.getUser(customer.user().getEmail())).isNull();
        }
    }

    @Test
    void customersHaveIndependentAuthenticatedSessions() throws Exception {
        var first = registerAndLogin("wsfirst");
        var second = registerAndLogin("wssecond");
        try (var a = device(); var b = device()) {
            String firstId = connect(a, first);
            String secondId = connect(b, second);
            assertThat(firstId).isNotEqualTo(secondId);
            awaitSessions(first, firstId);
            awaitSessions(second, secondId);
            assertHealthy(a);
            assertHealthy(b);
        }
    }

    @Test
    void rotatedAccessTokenAuthenticatesTheSameCustomer() throws Exception {
        var customer = registerAndLogin("wsrefresh");
        var login = loginAgain(customer);
        var response = mockMvc.perform(post("/api/auth/refresh").param("refreshToken", login.getRefreshToken()))
                .andExpect(status().isOk()).andReturn().getResponse();
        var rotated = objectMapper.readValue(response.getContentAsByteArray(), JwtResponse.class);
        assertThat(login.getAccessToken().equals(rotated.getAccessToken())).isFalse();
        try (var client = device()) {
            String id = connect(client, new AuthenticatedUser(customer.user(), rotated.getAccessToken()));
            awaitSessions(customer, id);
        }
    }

    enum Rejection { MISSING, MALFORMED, EXPIRED, WRONG_SIGNATURE, REVOKED }

    @ParameterizedTest
    @EnumSource(Rejection.class)
    void rejectsConnectWithoutRegisteringOrDisruptingAnotherCustomer(Rejection reason) throws Exception {
        var other = registerAndLogin("wshealthy");
        var customer = registerAndLogin("wsrejected");
        try (var healthy = device(); var rejected = device()) {
            String survivor = subscribe(healthy, other);
            Runnable attempt = switch (reason) {
                case MISSING -> rejected::connectWithoutCredentials;
                case MALFORMED -> () -> rejected.connect("not-a-jwt");
                case EXPIRED -> () -> rejected.connect(JwtTestTokens.expired(customer.user().getUsername(), jwtSecret));
                case WRONG_SIGNATURE -> () -> rejected.connect(JwtTestTokens.wrongSignature(customer.user().getUsername()));
                case REVOKED -> {
                    var login = loginAgain(customer);
                    try (var beforeLogout = device()) {
                        connect(beforeLogout, new AuthenticatedUser(customer.user(), login.getAccessToken()));
                    }
                    awaitSessions(customer);
                    mockMvc.perform(post("/api/auth/logout")
                                    .header(HttpHeaders.AUTHORIZATION, bearer(login.getAccessToken()))
                                    .param("refreshToken", login.getRefreshToken()))
                            .andExpect(status().isNoContent());
                    yield () -> rejected.connect(login.getAccessToken());
                }
            };
            Class<?> cause = assertRejected(SimpMessageType.CONNECT,
                    reason == Rejection.REVOKED ? RevokedTokenException.class : BadCredentialsException.class,
                    reason == Rejection.MISSING ? "A single Authorization header is required" : null, attempt);
            switch (reason) {
                case EXPIRED -> assertThat(cause).isEqualTo(ExpiredJwtException.class);
                case WRONG_SIGNATURE -> assertThat(cause).isEqualTo(SignatureException.class);
                case MALFORMED -> assertThat(cause).isEqualTo(MalformedJwtException.class);
                case MISSING, REVOKED -> assertThat(cause).isNull();
            }
            assertThat(rejected.isConnected()).isFalse();
            awaitSessions(customer);
            awaitSessions(other, survivor);
            assertThat(registry.getUserCount()).isOne();
            var control = notification();
            publish(other, control);
            expect(healthy, control);
            assertQuiet(healthy);
        }
    }

}
