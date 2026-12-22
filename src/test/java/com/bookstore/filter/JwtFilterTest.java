package com.bookstore.filter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.time.Instant;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import com.bookstore.entity.User;
import com.bookstore.exception.RevokedTokenException;
import com.bookstore.security.JwtAuthenticationResult;
import com.bookstore.security.JwtAuthenticationService;
import com.bookstore.security.UserPrincipal;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;

@ExtendWith(MockitoExtension.class)
@DisplayName("JwtFilter")
class JwtFilterTest {

    private static final String RAW_TOKEN = "raw-access-token";
    private static final String TOKEN_ID = "token-id-1";
    private static final Instant EXPIRES_AT = Instant.parse("2026-12-21T12:00:00Z");

    @Mock
    private JwtAuthenticationService authenticationService;

    @Mock
    private FilterChain filterChain;

    private JwtFilter jwtFilter;
    private MockHttpServletRequest request;
    private MockHttpServletResponse response;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        jwtFilter = new JwtFilter(authenticationService);
        request = new MockHttpServletRequest();
        response = new MockHttpServletResponse();
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Nested
    @DisplayName("requests that skip authentication")
    class SkippedAuthentication {

        @Test
        @DisplayName("missing Authorization header continues without authentication")
        void missingAuthorizationHeader() throws Exception {
            invoke();

            verifyNoInteractions(authenticationService);
            verify(filterChain, times(1)).doFilter(request, response);
            assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        }

        @Test
        @DisplayName("unsupported authorization scheme continues without authentication")
        void unsupportedScheme() throws Exception {
            request.addHeader("Authorization", "Basic abc");

            invoke();

            verifyNoInteractions(authenticationService);
            verify(filterChain, times(1)).doFilter(request, response);
        }

        @Test
        @DisplayName("empty Bearer token continues without authentication")
        void emptyBearerToken() throws Exception {
            request.addHeader("Authorization", "Bearer    ");

            invoke();

            verifyNoInteractions(authenticationService);
            verify(filterChain, times(1)).doFilter(request, response);
        }
    }

    @Nested
    @DisplayName("successful authentication")
    class SuccessfulAuthentication {

        @Test
        @DisplayName("valid token establishes the principal, authorities, and null credentials")
        void validToken_establishesAuthentication() throws Exception {
            UserPrincipal principal = principal("alice");
            when(authenticationService.authenticate(RAW_TOKEN))
                    .thenReturn(result(principal));
            bearer();

            invoke();

            verify(authenticationService, times(1)).authenticate(RAW_TOKEN);
            Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
            assertThat(authentication).isNotNull();
            assertThat(authentication.getPrincipal()).isSameAs(principal);
            assertThat(authentication.getCredentials()).isNull();
            assertThat(authentication.getAuthorities())
                    .extracting(authority -> authority.getAuthority())
                    .containsExactly("ROLE_USER");
            verify(filterChain, times(1)).doFilter(request, response);
        }

        @Test
        @DisplayName("existing authentication is preserved after successful verification")
        void existingAuthentication_isPreserved() throws Exception {
            UserPrincipal principal = principal("alice");
            Authentication existing = new UsernamePasswordAuthenticationToken("already-authenticated", "keep-me");
            SecurityContextHolder.getContext().setAuthentication(existing);
            when(authenticationService.authenticate(RAW_TOKEN)).thenReturn(result(principal));
            bearer();

            invoke();

            verify(authenticationService, times(1)).authenticate(RAW_TOKEN);
            assertThat(SecurityContextHolder.getContext().getAuthentication()).isSameAs(existing);
            verify(filterChain, times(1)).doFilter(request, response);
        }
    }

    @Nested
    @DisplayName("rejected credentials")
    class RejectedCredentials {

        @Test
        @DisplayName("invalid token clears the context and continues")
        void invalidToken_continues() throws Exception {
            SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken("stale", null));
            when(authenticationService.authenticate(RAW_TOKEN))
                    .thenThrow(new BadCredentialsException("Invalid or expired access token"));
            bearer();

            invoke();

            assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
            verify(filterChain, times(1)).doFilter(request, response);
            assertThat(response.getStatus()).isEqualTo(200);
        }

        @Test
        @DisplayName("expired token clears the context and continues")
        void expiredToken_continues() throws Exception {
            when(authenticationService.authenticate(RAW_TOKEN))
                    .thenThrow(new BadCredentialsException("Invalid or expired access token"));
            bearer();

            invoke();

            assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
            verify(filterChain, times(1)).doFilter(request, response);
        }

        @Test
        @DisplayName("revoked token returns 401 and stops the chain")
        void revokedToken_stopsChain() throws Exception {
            when(authenticationService.authenticate(RAW_TOKEN))
                    .thenThrow(new RevokedTokenException("Access token has been revoked"));
            bearer();

            invoke();

            assertThat(response.getStatus()).isEqualTo(401);
            assertThat(response.getContentAsString()).contains("Token has been revoked");
            assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
            verify(filterChain, never()).doFilter(request, response);
        }

        @Test
        @DisplayName("disabled account clears the context and continues")
        void disabledAccount_continues() throws Exception {
            when(authenticationService.authenticate(RAW_TOKEN))
                    .thenThrow(new DisabledException("User is disabled"));
            bearer();

            invoke();

            assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
            verify(filterChain, times(1)).doFilter(request, response);
        }

        @Test
        @DisplayName("locked account clears the context and continues")
        void lockedAccount_continues() throws Exception {
            when(authenticationService.authenticate(RAW_TOKEN))
                    .thenThrow(new LockedException("User account is locked"));
            bearer();

            invoke();

            assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
            verify(filterChain, times(1)).doFilter(request, response);
        }
    }

    @Nested
    @DisplayName("failures that must propagate")
    class PropagatedFailures {

        @Test
        @DisplayName("infrastructure failure propagates and does not continue the chain")
        void infrastructureFailure_propagates() throws Exception {
            when(authenticationService.authenticate(RAW_TOKEN))
                    .thenThrow(new DataAccessResourceFailureException("Blacklist store unavailable"));
            bearer();

            assertThatThrownBy(() -> invoke())
                    .isInstanceOf(DataAccessResourceFailureException.class)
                    .hasMessage("Blacklist store unavailable");

            verify(filterChain, never()).doFilter(request, response);
        }

        @Test
        @DisplayName("unexpected authentication exception propagates and does not continue the chain")
        void unexpectedException_propagates() throws Exception {
            when(authenticationService.authenticate(RAW_TOKEN))
                    .thenThrow(new AuthenticationServiceException("Unsupported user principal implementation"));
            bearer();

            assertThatThrownBy(() -> invoke())
                    .isInstanceOf(AuthenticationServiceException.class);

            verify(filterChain, never()).doFilter(request, response);
        }
    }

    private void bearer() {
        request.addHeader("Authorization", "Bearer " + RAW_TOKEN);
    }

    private void invoke() throws ServletException, IOException {
        jwtFilter.doFilter(request, response, filterChain);
    }

    private static UserPrincipal principal(String username) {
        User user = new User(username, "irrelevant", username + "@example.com", User.Role.ROLE_USER);
        return UserPrincipal.from(user);
    }

    private static JwtAuthenticationResult result(UserPrincipal principal) {
        return new JwtAuthenticationResult(principal, TOKEN_ID, EXPIRES_AT);
    }
}
