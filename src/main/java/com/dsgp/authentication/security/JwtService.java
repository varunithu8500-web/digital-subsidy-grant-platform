package com.dsgp.authentication.security;

import com.dsgp.authentication.entity.Officer;
import com.dsgp.authentication.entity.OfficerRole;
import com.dsgp.beneficiary.entity.Beneficiary;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.io.DecodingException;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.time.Instant;
import java.util.Date;

/**
 * Generates and verifies HS256 JWTs for authenticated beneficiaries and officers.
 *
 * <p>Signing secrets must be supplied as Base64-encoded strings representing at least
 * 256 bits (32 bytes). Secrets and generated token values are never written to logs.
 */
@Service
public class JwtService {

    public static final String CLAIM_USER_TYPE = "userType";
    public static final String CLAIM_USER_ID = "userId";
    public static final String CLAIM_ROLE = "role";
    public static final String CLAIM_TOKEN_VERSION = "tokenVersion";
    public static final String ROLE_BENEFICIARY = "BENEFICIARY";

    private static final int MIN_KEY_BYTES = 32;
    private static final String PLACEHOLDER_SECRET = "REPLACE_WITH_SECURE_BASE64_SECRET_IN_ENV";

    private final SecretKey signingKey;
    private final long expirationMs;

    public JwtService(
            @Value("${app.jwt.secret:}") String secret,
            @Value("${app.jwt.expiration-ms:86400000}") long expirationMs) {

        if (expirationMs <= 0) {
            throw new IllegalStateException("JWT expiration duration (app.jwt.expiration-ms) must be positive.");
        }

        this.signingKey = buildAndValidateKey(secret);
        this.expirationMs = expirationMs;
    }

    public long getExpirationSeconds() {
        return Math.max(1L, expirationMs / 1000L);
    }

    /**
     * Generates a signed JWT for an authenticated beneficiary.
     */
    public String generateBeneficiaryToken(Beneficiary beneficiary) {
        if (beneficiary == null || beneficiary.getId() == null
                || beneficiary.getEmail() == null || beneficiary.getEmail().isBlank()) {
            throw new IllegalArgumentException("Beneficiary ID and email are required to issue a token.");
        }

        return buildToken(
                beneficiary.getEmail(),
                DsgpUserPrincipal.USER_TYPE_BENEFICIARY,
                beneficiary.getId().longValue(),
                ROLE_BENEFICIARY,
                beneficiary.getTokenVersion()
        );
    }

    /**
     * Generates a signed JWT for an authenticated officer.
     */
    public String generateOfficerToken(Officer officer) {
        if (officer == null || officer.getId() == null
                || officer.getUsername() == null || officer.getUsername().isBlank()
                || officer.getRole() == null) {
            throw new IllegalArgumentException("Officer ID, username, and role are required to issue a token.");
        }

        return buildToken(
                officer.getUsername(),
                DsgpUserPrincipal.USER_TYPE_OFFICER,
                officer.getId(),
                officer.getRole().name(),
                0
        );
    }

    /**
     * Parses, verifies signature/expiry, and extracts the authenticated principal.
     */
    public DsgpUserPrincipal parseAndValidate(String token) {
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("JWT token must not be blank.");
        }

        Claims claims = Jwts.parser()
                .verifyWith(signingKey)
                .build()
                .parseSignedClaims(token)
                .getPayload();

        String subject = claims.getSubject();
        String userType = claims.get(CLAIM_USER_TYPE, String.class);
        Number rawUserId = claims.get(CLAIM_USER_ID, Number.class);
        String role = claims.get(CLAIM_ROLE, String.class);

        if (subject == null || subject.isBlank()
                || userType == null || userType.isBlank()
                || rawUserId == null
                || role == null || role.isBlank()) {
            throw new JwtException("JWT token is missing required identity claims.");
        }

        validateUserTypeAndRole(userType, role);

        Number rawTokenVersion = claims.get(CLAIM_TOKEN_VERSION, Number.class);
        int tokenVersion = rawTokenVersion != null ? rawTokenVersion.intValue() : 0;

        return new DsgpUserPrincipal(rawUserId.longValue(), userType, subject, role, tokenVersion);
    }

    private String buildToken(String subject, String userType, Long userId, String role, int tokenVersion) {
        Instant now = Instant.now();
        Instant expiry = now.plusMillis(expirationMs);

        return Jwts.builder()
                .subject(subject)
                .claim(CLAIM_USER_TYPE, userType)
                .claim(CLAIM_USER_ID, userId)
                .claim(CLAIM_ROLE, role)
                .claim(CLAIM_TOKEN_VERSION, tokenVersion)
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiry))
                .signWith(signingKey, Jwts.SIG.HS256)
                .compact();
    }

    private SecretKey buildAndValidateKey(String secret) {
        if (secret == null || secret.isBlank() || PLACEHOLDER_SECRET.equals(secret.trim())) {
            throw new IllegalStateException(
                    "JWT signing secret is not configured. Set a Base64-encoded JWT_SECRET of at least 256 bits."
            );
        }

        byte[] keyBytes;
        try {
            keyBytes = Decoders.BASE64.decode(secret.trim());
        } catch (DecodingException | IllegalArgumentException ex) {
            throw new IllegalStateException(
                    "JWT signing secret must be a valid Base64-encoded string.",
                    ex
            );
        }

        if (keyBytes.length < MIN_KEY_BYTES) {
            throw new IllegalStateException(
                    "JWT signing secret must decode to at least 256 bits (32 bytes) for HS256."
            );
        }

        return Keys.hmacShaKeyFor(keyBytes);
    }

    private void validateUserTypeAndRole(String userType, String role) {
        if (DsgpUserPrincipal.USER_TYPE_BENEFICIARY.equals(userType)) {
            if (!ROLE_BENEFICIARY.equals(role)) {
                throw new JwtException("Invalid role claim for beneficiary token.");
            }
            return;
        }

        if (DsgpUserPrincipal.USER_TYPE_OFFICER.equals(userType)) {
            try {
                OfficerRole.valueOf(role);
                return;
            } catch (IllegalArgumentException ex) {
                throw new JwtException("Invalid role claim for officer token.", ex);
            }
        }

        throw new JwtException("Unrecognized userType claim in JWT token.");
    }
}
