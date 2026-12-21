package com.bookstore.integration;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.HexFormat;
import java.util.UUID;

import javax.crypto.SecretKey;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;

final class JwtTestTokens {

    private JwtTestTokens() {}

    static String expired(String username, String testSecret) {
        // Jwtutil accepts both the test profiles' hex key and CI's plain UTF-8 key.
        String secret = testSecret.trim();
        byte[] bytes = secret.matches("[0-9a-fA-F]{64,}")
                ? HexFormat.of().parseHex(secret) : secret.getBytes(StandardCharsets.UTF_8);
        return signed(username, Keys.hmacShaKeyFor(bytes), Instant.now().minusSeconds(30));
    }

    static String wrongSignature(String username) {
        return signed(username, Keys.secretKeyFor(SignatureAlgorithm.HS256), Instant.now().plusSeconds(300));
    }

    private static String signed(String username, SecretKey key, Instant expiration) {
        return Jwts.builder()
                .setSubject(username)
                .setId(UUID.randomUUID().toString())
                .setIssuedAt(Date.from(Instant.now().minusSeconds(120)))
                .setExpiration(Date.from(expiration))
                .signWith(key, SignatureAlgorithm.HS256)
                .compact();
    }
}
