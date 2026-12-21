package com.bookstore.security;

import java.time.Instant;

/**
 * Contains the verified claims required for access-token
 * authentication and session lifecycle management.
 *
 * Prevents repeated parsing of the same access token.
 */

public record VerifiedAccessToken(
    String username,
    String tokenId,
    Instant expiresAt
) {
} 