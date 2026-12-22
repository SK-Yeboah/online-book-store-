package com.bookstore.security;

import java.time.Instant;

/**
 * The result of a successful JWT authentication.
 *
 * Contains the verified access token and the user principal.
 * Shared by HTTP and websocket authentication mechanisms.
 * 
 */
public record JwtAuthenticationResult(
    UserPrincipal userPrincipal,
    String tokenId,
    Instant expiresAt
) {
   
} 
