package com.bookstore.security;

import org.springframework.stereotype.Service;

import io.jsonwebtoken.JwtException;
import lombok.RequiredArgsConstructor;

import org.springframework.security.authentication.AccountStatusUserDetailsChecker;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

import com.bookstore.exception.RevokedTokenException;

/**
 * Centralizes access-token authentication for HTTP
 * requests and WebSocket STOMP connections.
 */
@Service
@RequiredArgsConstructor
public class JwtAuthenticationService {

    private final Jwtutil jwtutil;
    private final TokenBlacklist tokenBlacklist;
    private final UserDetailsService userDetailsService;


    private final AccountStatusUserDetailsChecker accountChecker =
    new AccountStatusUserDetailsChecker();

    public JwtAuthenticationResult authenticate(String rawToken){
        
        // verify the jwt access token and extract the claims
        VerifiedAccessToken token;
        try {
            token = jwtutil.verifyAccessToken(rawToken);
        } catch (JwtException | IllegalArgumentException ex) {
            throw new BadCredentialsException(
                    "Invalid or expired access token", ex
            );
        }

        // reject tokens that have been blacklisted
        if (tokenBlacklist.isBlackListed(token.tokenId())) {
            throw new RevokedTokenException("Access token has been revoked");
        }

        // load the user details
        UserDetails userDetails;

        try{
            userDetails = userDetailsService.loadUserByUsername(token.username());
        }catch(UsernameNotFoundException ex){
            throw new BadCredentialsException("Invalid username", ex);
        }

        // Ensure the expected principal implementation is used
        if(!(userDetails instanceof UserPrincipal principal)){
            throw new AuthenticationServiceException(
                "Unsupported user principal implementation"
            );
        }

        // Confirm the token belongs to the loaded user.
        if (!token.username().equals(principal.getUsername())) {
            throw new BadCredentialsException(
                    "Invalid access token"
            );
        }

        // Validate the account status.
        accountChecker.check(principal);

        // Return the authenticated identity.
        return new JwtAuthenticationResult(
                principal,
                token.tokenId(),
                token.expiresAt()
        );



    }
}
