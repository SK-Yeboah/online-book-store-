package com.bookstore.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.security.authentication.AccountExpiredException;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.CredentialsExpiredException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

import com.bookstore.entity.User.Role;
import com.bookstore.exception.RevokedTokenException;

import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.MalformedJwtException;
import io.jsonwebtoken.security.SignatureException;

@ExtendWith(MockitoExtension.class)
@DisplayName("JwtAuthenticationService")
class JwtAuthenticationServiceTest {

    private static final String RAW_TOKEN = "valid-access-token";
    private static final String USERNAME = "alice";
    private static final String TOKEN_ID = "token-id-1";
    private static final Instant EXPIRES_AT = Instant.parse("2026-12-21T12:00:00Z");

    @Mock
    private Jwtutil jwtutil;

    @Mock
    private TokenBlacklist tokenBlacklist;

    @Mock
    private UserDetailsService userDetailsService;

    private JwtAuthenticationService authenticationService;

    @BeforeEach
    void setUp() {
        authenticationService = new JwtAuthenticationService(jwtutil, tokenBlacklist, userDetailsService);
    }

    @Nested
    @DisplayName("successful authentication")
    class SuccessfulAuthentication {

        @Test
        @DisplayName("returns the loaded principal and preserves token id and expiration")
        void validToken_returnsPrincipalAndPreservesClaims() {
            UserPrincipal principal = realPrincipal(USERNAME);
            stubVerifiedToken();
            when(tokenBlacklist.isBlackListed(TOKEN_ID)).thenReturn(false);
            when(userDetailsService.loadUserByUsername(USERNAME)).thenReturn(principal);

            JwtAuthenticationResult result = authenticationService.authenticate(RAW_TOKEN);

            assertThat(result.userPrincipal()).isSameAs(principal);
            assertThat(result.userPrincipal().getUsername()).isEqualTo(USERNAME);
            assertThat(result.tokenId()).isEqualTo(TOKEN_ID);
            assertThat(result.expiresAt()).isEqualTo(EXPIRES_AT);
        }

        @Test
        @DisplayName("verifies the JWT exactly once")
        void validToken_verifiesJwtOnce() {
            stubSuccessfulLookup(realPrincipal(USERNAME));

            authenticationService.authenticate(RAW_TOKEN);

            verify(jwtutil, times(1)).verifyAccessToken(RAW_TOKEN);
        }

        @Test
        @DisplayName("checks the blacklist before loading the user")
        void validToken_checksBlacklistBeforeLoadingUser() {
            stubSuccessfulLookup(realPrincipal(USERNAME));

            authenticationService.authenticate(RAW_TOKEN);

            InOrder order = inOrder(jwtutil, tokenBlacklist, userDetailsService);
            order.verify(jwtutil).verifyAccessToken(RAW_TOKEN);
            order.verify(tokenBlacklist).isBlackListed(TOKEN_ID);
            order.verify(userDetailsService).loadUserByUsername(USERNAME);
        }
    }

    @Nested
    @DisplayName("authentication failures")
    class AuthenticationFailures {

        @Test
        @DisplayName("rejects an expired JWT")
        void expiredJwt_throwsBadCredentials() {
            when(jwtutil.verifyAccessToken(RAW_TOKEN))
                    .thenThrow(new ExpiredJwtException(null, null, "Access token has expired"));

            assertInvalidTokenRejected();
        }

        @Test
        @DisplayName("rejects an invalid signature")
        void invalidSignature_throwsBadCredentials() {
            when(jwtutil.verifyAccessToken(RAW_TOKEN))
                    .thenThrow(new SignatureException("JWT signature does not match"));

            assertInvalidTokenRejected();
        }

        @Test
        @DisplayName("rejects a malformed JWT")
        void malformedJwt_throwsBadCredentials() {
            when(jwtutil.verifyAccessToken(RAW_TOKEN))
                    .thenThrow(new MalformedJwtException("Malformed JWT"));

            assertInvalidTokenRejected();
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {" ", "   "})
        @DisplayName("rejects a null or blank token")
        void nullOrBlankToken_throwsBadCredentials(String rawToken) {
            when(jwtutil.verifyAccessToken(rawToken))
                    .thenThrow(new IllegalArgumentException("Token must not be null"));

            assertThatThrownBy(() -> authenticationService.authenticate(rawToken))
                    .isInstanceOf(BadCredentialsException.class)
                    .hasMessage("Invalid or expired access token");

            verifyNoInteractions(tokenBlacklist, userDetailsService);
        }

        @Test
        @DisplayName("rejects a revoked token")
        void revokedToken_throwsRevokedTokenException() {
            stubVerifiedToken();
            when(tokenBlacklist.isBlackListed(TOKEN_ID)).thenReturn(true);

            assertThatThrownBy(() -> authenticationService.authenticate(RAW_TOKEN))
                    .isInstanceOf(RevokedTokenException.class)
                    .hasMessage("Access token has been revoked");

            verify(userDetailsService, never()).loadUserByUsername(USERNAME);
        }

        @Test
        @DisplayName("rejects a token whose user cannot be found")
        void usernameNotFound_throwsBadCredentials() {
            stubVerifiedToken();
            when(tokenBlacklist.isBlackListed(TOKEN_ID)).thenReturn(false);
            when(userDetailsService.loadUserByUsername(USERNAME))
                    .thenThrow(new UsernameNotFoundException("User not found"));

            assertThatThrownBy(() -> authenticationService.authenticate(RAW_TOKEN))
                    .isInstanceOf(BadCredentialsException.class)
                    .hasMessage("Invalid username");
        }

        @Test
        @DisplayName("rejects a token whose username differs from the loaded user")
        void usernameMismatch_throwsBadCredentials() {
            stubVerifiedToken();
            when(tokenBlacklist.isBlackListed(TOKEN_ID)).thenReturn(false);
            when(userDetailsService.loadUserByUsername(USERNAME)).thenReturn(realPrincipal("bob"));

            assertThatThrownBy(() -> authenticationService.authenticate(RAW_TOKEN))
                    .isInstanceOf(BadCredentialsException.class)
                    .hasMessage("Invalid access token");
        }

        @Test
        @DisplayName("rejects an unsupported UserDetails implementation")
        void unsupportedUserDetails_throwsAuthenticationServiceException() {
            UserDetails unsupported = User.withUsername(USERNAME)
                    .password("irrelevant")
                    .roles("USER")
                    .build();
            stubVerifiedToken();
            when(tokenBlacklist.isBlackListed(TOKEN_ID)).thenReturn(false);
            when(userDetailsService.loadUserByUsername(USERNAME)).thenReturn(unsupported);

            assertThatThrownBy(() -> authenticationService.authenticate(RAW_TOKEN))
                    .isInstanceOf(AuthenticationServiceException.class)
                    .hasMessage("Unsupported user principal implementation");
        }

        @Test
        @DisplayName("rejects a disabled account")
        void disabledAccount_throwsDisabledException() {
            UserPrincipal principal = mockPrincipal(USERNAME);
            when(principal.isEnabled()).thenReturn(false);
            stubSuccessfulLookup(principal);

            assertThatThrownBy(() -> authenticationService.authenticate(RAW_TOKEN))
                    .isInstanceOf(DisabledException.class);
        }

        @Test
        @DisplayName("rejects a locked account")
        void lockedAccount_throwsLockedException() {
            UserPrincipal principal = mockPrincipal(USERNAME);
            when(principal.isAccountNonLocked()).thenReturn(false);
            stubSuccessfulLookup(principal);

            assertThatThrownBy(() -> authenticationService.authenticate(RAW_TOKEN))
                    .isInstanceOf(LockedException.class);
        }

        @Test
        @DisplayName("rejects an expired account")
        void expiredAccount_throwsAccountExpiredException() {
            UserPrincipal principal = mockPrincipal(USERNAME);
            when(principal.isAccountNonExpired()).thenReturn(false);
            stubSuccessfulLookup(principal);

            assertThatThrownBy(() -> authenticationService.authenticate(RAW_TOKEN))
                    .isInstanceOf(AccountExpiredException.class);
        }

        @Test
        @DisplayName("rejects expired credentials")
        void expiredCredentials_throwsCredentialsExpiredException() {
            UserPrincipal principal = mockPrincipal(USERNAME);
            when(principal.isCredentialsNonExpired()).thenReturn(false);
            stubSuccessfulLookup(principal);

            assertThatThrownBy(() -> authenticationService.authenticate(RAW_TOKEN))
                    .isInstanceOf(CredentialsExpiredException.class);
        }
    }

    @Nested
    @DisplayName("infrastructure failures")
    class InfrastructureFailures {

        @Test
        @DisplayName("propagates a blacklist infrastructure failure")
        void blacklistFailure_propagates() {
            stubVerifiedToken();
            when(tokenBlacklist.isBlackListed(TOKEN_ID))
                    .thenThrow(new IllegalStateException("Blacklist store unavailable"));

            assertThatThrownBy(() -> authenticationService.authenticate(RAW_TOKEN))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Blacklist store unavailable");

            verify(userDetailsService, never()).loadUserByUsername(USERNAME);
        }

        @Test
        @DisplayName("propagates a user lookup database failure")
        void userLookupFailure_propagates() {
            stubVerifiedToken();
            when(tokenBlacklist.isBlackListed(TOKEN_ID)).thenReturn(false);
            when(userDetailsService.loadUserByUsername(USERNAME))
                    .thenThrow(new DataAccessResourceFailureException("Database unavailable"));

            assertThatThrownBy(() -> authenticationService.authenticate(RAW_TOKEN))
                    .isInstanceOf(DataAccessResourceFailureException.class)
                    .hasMessage("Database unavailable");
        }
    }

    @Nested
    @DisplayName("interaction verification")
    class InteractionVerification {

        @Test
        @DisplayName("invalid JWT prevents blacklist and database calls")
        void invalidJwt_skipsBlacklistAndDatabase() {
            when(jwtutil.verifyAccessToken(RAW_TOKEN))
                    .thenThrow(new MalformedJwtException("Malformed JWT"));

            assertThatThrownBy(() -> authenticationService.authenticate(RAW_TOKEN))
                    .isInstanceOf(BadCredentialsException.class);

            verify(jwtutil).verifyAccessToken(RAW_TOKEN);
            verifyNoInteractions(tokenBlacklist, userDetailsService);
        }

        @Test
        @DisplayName("revoked JWT prevents database lookup")
        void revokedJwt_skipsDatabaseLookup() {
            stubVerifiedToken();
            when(tokenBlacklist.isBlackListed(TOKEN_ID)).thenReturn(true);

            assertThatThrownBy(() -> authenticationService.authenticate(RAW_TOKEN))
                    .isInstanceOf(RevokedTokenException.class);

            verify(jwtutil).verifyAccessToken(RAW_TOKEN);
            verify(tokenBlacklist).isBlackListed(TOKEN_ID);
            verifyNoInteractions(userDetailsService);
        }
    }

    private void stubVerifiedToken() {
        when(jwtutil.verifyAccessToken(RAW_TOKEN))
                .thenReturn(new VerifiedAccessToken(USERNAME, TOKEN_ID, EXPIRES_AT));
    }

    private void stubSuccessfulLookup(UserPrincipal principal) {
        stubVerifiedToken();
        when(tokenBlacklist.isBlackListed(TOKEN_ID)).thenReturn(false);
        when(userDetailsService.loadUserByUsername(USERNAME)).thenReturn(principal);
    }

    private void assertInvalidTokenRejected() {
        assertThatThrownBy(() -> authenticationService.authenticate(RAW_TOKEN))
                .isInstanceOf(BadCredentialsException.class)
                .hasMessage("Invalid or expired access token");

        verifyNoInteractions(tokenBlacklist, userDetailsService);
    }

    private static UserPrincipal realPrincipal(String username) {
        com.bookstore.entity.User user = new com.bookstore.entity.User(
                username, "irrelevant", username + "@example.com", Role.ROLE_USER);
        return UserPrincipal.from(user);
    }

    private static UserPrincipal mockPrincipal(String username) {
        UserPrincipal principal = mock(UserPrincipal.class);
        when(principal.getUsername()).thenReturn(username);
        lenient().when(principal.isAccountNonExpired()).thenReturn(true);
        lenient().when(principal.isAccountNonLocked()).thenReturn(true);
        lenient().when(principal.isCredentialsNonExpired()).thenReturn(true);
        lenient().when(principal.isEnabled()).thenReturn(true);
        return principal;
    }
}
