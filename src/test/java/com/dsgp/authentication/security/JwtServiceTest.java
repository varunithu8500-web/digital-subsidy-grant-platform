package com.dsgp.authentication.security;

import com.dsgp.authentication.entity.Officer;
import com.dsgp.authentication.entity.OfficerRole;
import com.dsgp.beneficiary.entity.Beneficiary;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import io.jsonwebtoken.security.SignatureException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("JwtService")
class JwtServiceTest {

    private static final String TEST_SECRET = Base64.getEncoder()
            .encodeToString("dsgp-unit-test-signing-key-32-bytes!".getBytes(StandardCharsets.UTF_8));

    private static final String OTHER_SECRET = Base64.getEncoder()
            .encodeToString("different-signing-key-32-bytes-long!".getBytes(StandardCharsets.UTF_8));

    private JwtService createService(long expirationMs) {
        return new JwtService(TEST_SECRET, expirationMs);
    }

    @Test
    @DisplayName("generates and validates beneficiary token with separated userType and minimal claims")
    void beneficiaryToken_roundTrip_setsBeneficiaryPrincipalAndMinimalClaims() {
        JwtService service = createService(86_400_000L);
        Beneficiary beneficiary = Beneficiary.builder()
                .id(1)
                .fullName("Asha Devi")
                .email("asha@example.com")
                .password("$2a$10$secretHash")
                .aadhaarNumber("123456789012")
                .mobileNumber("9876543210")
                .otpCode("$2a$10$otpHash")
                .build();

        String token = service.generateBeneficiaryToken(beneficiary);
        DsgpUserPrincipal principal = service.parseAndValidate(token);

        assertThat(principal.getUserId()).isEqualTo(1L);
        assertThat(principal.getUserType()).isEqualTo(DsgpUserPrincipal.USER_TYPE_BENEFICIARY);
        assertThat(principal.getSubject()).isEqualTo("asha@example.com");
        assertThat(principal.getName()).isEqualTo("asha@example.com");
        assertThat(principal.getRole()).isEqualTo("BENEFICIARY");
        assertThat(principal.isBeneficiary()).isTrue();
        assertThat(principal.isOfficer()).isFalse();
        assertThat(principal.getAuthorities())
                .extracting(GrantedAuthority::getAuthority)
                .containsExactly("ROLE_BENEFICIARY");
        assertThat(service.getExpirationSeconds()).isEqualTo(86_400L);

        SecretKey key = Keys.hmacShaKeyFor(Base64.getDecoder().decode(TEST_SECRET));
        Claims claims = Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
        assertThat(claims.keySet()).containsExactlyInAnyOrder("sub", "userType", "userId", "role", "tokenVersion", "iat", "exp");
        assertThat(token).doesNotContain("secretHash").doesNotContain("123456789012").doesNotContain("9876543210");
    }

    @Test
    @DisplayName("generates and validates officer token with separated userType even for matching numeric ID")
    void officerToken_roundTrip_distinguishesFromBeneficiaryWithSameId() {
        JwtService service = createService(86_400_000L);
        Beneficiary beneficiary = Beneficiary.builder().id(1).email("user1@example.com").build();
        Officer officer = Officer.builder()
                .id(1L)
                .username("district.officer1")
                .password("$2a$10$officerHash")
                .otpCode("$2a$10$otpHash")
                .role(OfficerRole.DISTRICT_OFFICER)
                .district("Pune")
                .active(true)
                .build();

        DsgpUserPrincipal beneficiaryPrincipal = service.parseAndValidate(service.generateBeneficiaryToken(beneficiary));
        DsgpUserPrincipal officerPrincipal = service.parseAndValidate(service.generateOfficerToken(officer));

        assertThat(beneficiaryPrincipal.getUserId()).isEqualTo(1L);
        assertThat(officerPrincipal.getUserId()).isEqualTo(1L);
        assertThat(beneficiaryPrincipal.isBeneficiary()).isTrue();
        assertThat(officerPrincipal.isOfficer()).isTrue();
        assertThat(officerPrincipal.getSubject()).isEqualTo("district.officer1");
        assertThat(officerPrincipal.getRole()).isEqualTo("DISTRICT_OFFICER");
        assertThat(officerPrincipal.getAuthorities())
                .extracting(GrantedAuthority::getAuthority)
                .containsExactly("ROLE_DISTRICT_OFFICER");

        SecretKey key = Keys.hmacShaKeyFor(Base64.getDecoder().decode(TEST_SECRET));
        Claims claims = Jwts.parser().verifyWith(key).build()
                .parseSignedClaims(service.generateOfficerToken(officer)).getPayload();
        assertThat(claims.keySet()).isEqualTo(Set.of("sub", "userType", "userId", "role", "tokenVersion", "iat", "exp"));
    }

    @Test
    @DisplayName("rejects expired tokens")
    void expiredToken_isRejected() {
        SecretKey key = Keys.hmacShaKeyFor(Base64.getDecoder().decode(TEST_SECRET));
        String expired = Jwts.builder()
                .subject("asha@example.com")
                .claim("userType", "BENEFICIARY")
                .claim("userId", 1L)
                .claim("role", "BENEFICIARY")
                .issuedAt(new java.util.Date(System.currentTimeMillis() - 120_000))
                .expiration(new java.util.Date(System.currentTimeMillis() - 60_000))
                .signWith(key, Jwts.SIG.HS256)
                .compact();

        JwtService service = createService(86_400_000L);
        assertThatThrownBy(() -> service.parseAndValidate(expired))
                .isInstanceOf(ExpiredJwtException.class);
    }

    @Test
    @DisplayName("rejects tokens signed with a different signing key or malformed tokens")
    void invalidSignatureAndMalformed_areRejected() {
        JwtService producer = createService(86_400_000L);
        JwtService otherKeyVerifier = new JwtService(OTHER_SECRET, 86_400_000L);

        Beneficiary b = Beneficiary.builder().id(5).email("b@example.com").build();
        String token = producer.generateBeneficiaryToken(b);

        assertThatThrownBy(() -> otherKeyVerifier.parseAndValidate(token))
                .isInstanceOf(SignatureException.class);

        assertThatThrownBy(() -> producer.parseAndValidate("not.a.jwt"))
                .isInstanceOf(io.jsonwebtoken.JwtException.class);

        assertThatThrownBy(() -> producer.parseAndValidate("  "))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("fails fast on missing, placeholder, non-Base64, or weak signing keys")
    void invalidSigningKeys_failFastWithoutExposingSecret() {
        String weakSecret = Base64.getEncoder()
                .encodeToString("short-key".getBytes(StandardCharsets.UTF_8));
        String placeholder = "REPLACE_WITH_SECURE_BASE64_SECRET_IN_ENV";
        String badBase64 = "not_valid_base64!!";

        assertThatThrownBy(() -> new JwtService("", 86_400_000L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not configured");

        assertThatThrownBy(() -> new JwtService(placeholder, 86_400_000L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining(placeholder);

        assertThatThrownBy(() -> new JwtService(badBase64, 86_400_000L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Base64")
                .hasMessageNotContaining(badBase64);

        assertThatThrownBy(() -> new JwtService(weakSecret, 86_400_000L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("256 bits")
                .hasMessageNotContaining(weakSecret);

        assertThatThrownBy(() -> new JwtService(TEST_SECRET, 0L))
                .isInstanceOf(IllegalStateException.class);
    }
}
