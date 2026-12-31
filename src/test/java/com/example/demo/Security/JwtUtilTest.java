package com.example.demo.Security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JwtUtilTest {

    // 64-byte test secret so HS256/HS384/HS512 signing passes key-length checks
    // and non-HS256 tokens specifically exercise JwtUtil's algorithm restriction.
    private static final String TEST_SECRET =
            "test-only-hmac-key-not-for-production-0123456789abcdef0123456789";

    private JwtUtil jwtUtil;
    private Key signingKey;

    @BeforeEach
    void setUp() {
        signingKey = Keys.hmacShaKeyFor(TEST_SECRET.getBytes(StandardCharsets.UTF_8));
        jwtUtil = new JwtUtil();
        ReflectionTestUtils.setField(jwtUtil, "secret", TEST_SECRET);
        ReflectionTestUtils.setField(jwtUtil, "jwtExpiration", 60_000L);
        jwtUtil.init();
    }

    @Test
    void validHs256TokenRoundTripsSuccessfully() {
        String email = "alice@example.com";
        String token = jwtUtil.generateToken(email);

        Claims claims = jwtUtil.extractClaims(token);
        assertEquals(email, claims.getSubject());
        assertNotNull(claims.getExpiration());
        assertEquals(email, jwtUtil.extractEmail(token));

        UserDetails matchingUser = User.withUsername(email)
                .password("unused")
                .roles("USER")
                .build();
        UserDetails otherUser = User.withUsername("bob@example.com")
                .password("unused")
                .roles("USER")
                .build();

        assertTrue(jwtUtil.validateToken(token, matchingUser));
        assertFalse(jwtUtil.validateToken(token, otherUser));
    }

    @Test
    void rejectsHs384TokenWithJwtException() {
        String token = Jwts.builder()
                .setSubject("alice@example.com")
                .setIssuedAt(new Date())
                .setExpiration(new Date(System.currentTimeMillis() + 60_000L))
                .signWith(signingKey, SignatureAlgorithm.HS384)
                .compact();

        JwtException ex = assertThrows(JwtException.class, () -> jwtUtil.extractClaims(token));
        assertEquals("Unsupported JWT algorithm", ex.getMessage());

        UserDetails user = User.withUsername("alice@example.com")
                .password("unused")
                .roles("USER")
                .build();
        assertFalse(jwtUtil.validateToken(token, user));
    }

    @Test
    void rejectsHs512TokenWithJwtException() {
        String token = Jwts.builder()
                .setSubject("alice@example.com")
                .setIssuedAt(new Date())
                .setExpiration(new Date(System.currentTimeMillis() + 60_000L))
                .signWith(signingKey, SignatureAlgorithm.HS512)
                .compact();

        JwtException ex = assertThrows(JwtException.class, () -> jwtUtil.extractClaims(token));
        assertEquals("Unsupported JWT algorithm", ex.getMessage());

        UserDetails user = User.withUsername("alice@example.com")
                .password("unused")
                .roles("USER")
                .build();
        assertFalse(jwtUtil.validateToken(token, user));
    }

    @Test
    void rejectsBlankAndMissingSubject() {
        String blankSubjectToken = Jwts.builder()
                .setSubject("   ")
                .setIssuedAt(new Date())
                .setExpiration(new Date(System.currentTimeMillis() + 60_000L))
                .signWith(signingKey, SignatureAlgorithm.HS256)
                .compact();

        String missingSubjectToken = Jwts.builder()
                .setIssuedAt(new Date())
                .setExpiration(new Date(System.currentTimeMillis() + 60_000L))
                .signWith(signingKey, SignatureAlgorithm.HS256)
                .compact();

        JwtException blankEx = assertThrows(JwtException.class, () -> jwtUtil.extractEmail(blankSubjectToken));
        assertEquals("JWT subject is missing", blankEx.getMessage());

        JwtException missingEx = assertThrows(JwtException.class, () -> jwtUtil.extractEmail(missingSubjectToken));
        assertEquals("JWT subject is missing", missingEx.getMessage());

        UserDetails user = User.withUsername("alice@example.com")
                .password("unused")
                .roles("USER")
                .build();
        assertFalse(jwtUtil.validateToken(blankSubjectToken, user));
        assertFalse(jwtUtil.validateToken(missingSubjectToken, user));
    }

    @Test
    void rejectsExpiredToken() {
        String expiredToken = Jwts.builder()
                .setSubject("alice@example.com")
                .setIssuedAt(new Date(System.currentTimeMillis() - 120_000L))
                .setExpiration(new Date(System.currentTimeMillis() - 60_000L))
                .signWith(signingKey, SignatureAlgorithm.HS256)
                .compact();

        assertThrows(ExpiredJwtException.class, () -> jwtUtil.extractClaims(expiredToken));

        UserDetails user = User.withUsername("alice@example.com")
                .password("unused")
                .roles("USER")
                .build();
        assertFalse(jwtUtil.validateToken(expiredToken, user));
    }

    @Test
    void initRejectsShortSecretKey() {
        JwtUtil shortKeyUtil = new JwtUtil();
        ReflectionTestUtils.setField(shortKeyUtil, "secret", "short-secret-under-32-bytes");
        ReflectionTestUtils.setField(shortKeyUtil, "jwtExpiration", 60_000L);

        assertThrows(IllegalStateException.class, shortKeyUtil::init);
    }
}
