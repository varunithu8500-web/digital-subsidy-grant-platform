package com.dsgp.authentication.service;

import com.dsgp.authentication.dto.OtpVerifyResponse;
import com.dsgp.authentication.entity.PasswordResetToken;
import com.dsgp.authentication.repository.PasswordResetTokenRepository;
import com.dsgp.authentication.security.JwtAuthenticationFilter;
import com.dsgp.authentication.security.JwtService;
import com.dsgp.beneficiary.entity.Beneficiary;
import com.dsgp.beneficiary.repository.BeneficiaryRepository;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.mail.MailSendException;
import com.dsgp.notification.mail.EmailDeliveryService;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("Phase 3B-3A PasswordResetServiceImpl & Immediate JWT Revocation")
class PasswordResetServiceImplTest {

    private static final String TEST_SECRET =
            "ZHNncC10ZXN0LWp3dC1zaWduaW5nLWtleS0yNTYtYml0LXNlY3JldA==";

    @Mock
    private BeneficiaryRepository beneficiaryRepository;

    @Mock
    private PasswordResetTokenRepository tokenRepository;

    @Mock
    private EmailDeliveryService emailDeliveryService;

    @Mock
    private FilterChain filterChain;

    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private PasswordResetServiceImpl service() {
        return new PasswordResetServiceImpl(
                beneficiaryRepository,
                tokenRepository,
                passwordEncoder,
                emailDeliveryService
        );
    }

    private Beneficiary verifiedBeneficiary(int id, String email, int tokenVersion) {
        return Beneficiary.builder()
                .id(id)
                .fullName("Test Beneficiary")
                .email(email)
                .password(passwordEncoder.encode("OldPass@123"))
                .emailVerified(true)
                .lastOtpVerifiedAt(LocalDateTime.now())
                .loginOtpCode("$2a$10$pendinglogincodehash")
                .loginOtpExpiresAt(LocalDateTime.now().plusMinutes(5))
                .loginOtpFailedAttempts(2)
                .tokenVersion(tokenVersion)
                .build();
    }

    @Test
    @DisplayName("Unknown email returns generic 200-equivalent message without sending email or creating tokens")
    void requestReset_unknownEmailNoEnumeration() {
        given(beneficiaryRepository.findFirstByEmailOrderByIdAsc("nobody@example.com"))
                .willReturn(Optional.empty());

        OtpVerifyResponse res = service().requestPasswordReset("nobody@example.com");

        assertThat(res.isSuccess()).isTrue();
        assertThat(res.getMessage()).isEqualTo(PasswordResetServiceImpl.GENERIC_REQUEST_MESSAGE);
        verifyNoInteractions(tokenRepository, emailDeliveryService);
    }

    @Test
    @DisplayName("Known verified email hashes OTP with BCrypt, invalidates prior tokens, and sends email")
    void requestReset_hashesOtpAndInvalidatesPriorTokens() {
        Beneficiary beneficiary = verifiedBeneficiary(10, "user@example.com", 0);
        PasswordResetToken oldToken = PasswordResetToken.builder()
                .id(1L).beneficiaryId(10).otpHash("old").used(false)
                .createdAt(LocalDateTime.now().minusMinutes(5))
                .expiresAt(LocalDateTime.now().plusMinutes(5))
                .build();

        given(beneficiaryRepository.findFirstByEmailOrderByIdAsc("user@example.com"))
                .willReturn(Optional.of(beneficiary));
        given(tokenRepository.findTopByBeneficiaryIdOrderByCreatedAtDesc(10))
                .willReturn(Optional.of(oldToken));
        given(tokenRepository.findByBeneficiaryIdAndUsedFalse(10))
                .willReturn(List.of(oldToken));

        OtpVerifyResponse res = service().requestPasswordReset("user@example.com");

        assertThat(res.isSuccess()).isTrue();
        assertThat(res.getMessage()).isEqualTo(PasswordResetServiceImpl.GENERIC_REQUEST_MESSAGE);
        assertThat(oldToken.isUsed()).isTrue();

        ArgumentCaptor<PasswordResetToken> tokenCaptor = ArgumentCaptor.forClass(PasswordResetToken.class);
        verify(tokenRepository, org.mockito.Mockito.atLeast(2)).save(tokenCaptor.capture());

        PasswordResetToken savedNew = tokenCaptor.getAllValues().stream()
                .filter(t -> !t.isUsed())
                .findFirst()
                .orElseThrow();
        assertThat(savedNew.getOtpHash()).startsWith("$2");

        verify(emailDeliveryService).send(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("Cooldown suppresses repeated reset requests silently with identical generic response")
    void requestReset_respectsCooldownSilently() {
        Beneficiary beneficiary = verifiedBeneficiary(10, "user@example.com", 0);
        PasswordResetToken recent = PasswordResetToken.builder()
                .id(1L).beneficiaryId(10).otpHash("hash").used(false)
                .createdAt(LocalDateTime.now().minusSeconds(10))
                .expiresAt(LocalDateTime.now().plusMinutes(9))
                .build();

        given(beneficiaryRepository.findFirstByEmailOrderByIdAsc("user@example.com"))
                .willReturn(Optional.of(beneficiary));
        given(tokenRepository.findTopByBeneficiaryIdOrderByCreatedAtDesc(10))
                .willReturn(Optional.of(recent));

        OtpVerifyResponse res = service().requestPasswordReset("user@example.com");

        assertThat(res.isSuccess()).isTrue();
        assertThat(res.getMessage()).isEqualTo(PasswordResetServiceImpl.GENERIC_REQUEST_MESSAGE);
        verify(emailDeliveryService, never()).send(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("SMTP failure still returns generic success without exposing internal error")
    void requestReset_smtpFailureReturnsGenericMessage() {
        Beneficiary beneficiary = verifiedBeneficiary(10, "user@example.com", 0);
        given(beneficiaryRepository.findFirstByEmailOrderByIdAsc("user@example.com"))
                .willReturn(Optional.of(beneficiary));
        given(tokenRepository.findTopByBeneficiaryIdOrderByCreatedAtDesc(10))
                .willReturn(Optional.empty());
        given(tokenRepository.findByBeneficiaryIdAndUsedFalse(10))
                .willReturn(List.of());
        doThrow(new MailSendException("SMTP down"))
                .when(emailDeliveryService).send(anyString(), anyString(), anyString(), anyString());

        OtpVerifyResponse res = service().requestPasswordReset("user@example.com");

        assertThat(res.isSuccess()).isTrue();
        assertThat(res.getMessage()).isEqualTo(PasswordResetServiceImpl.GENERIC_REQUEST_MESSAGE);
    }

    @Test
    @DisplayName("Valid reset updates BCrypt password, increments tokenVersion, clears trust & login OTP, marks token used")
    void resetPassword_validOtpUpdatesPasswordAndRevokesJwt() {
        Beneficiary beneficiary = verifiedBeneficiary(10, "user@example.com", 2);
        String rawOtp = "482913";
        PasswordResetToken token = PasswordResetToken.builder()
                .id(5L)
                .beneficiaryId(10)
                .otpHash(passwordEncoder.encode(rawOtp))
                .expiresAt(LocalDateTime.now().plusMinutes(5))
                .failedAttempts(1)
                .used(false)
                .build();

        given(beneficiaryRepository.findFirstByEmailOrderByIdAsc("user@example.com"))
                .willReturn(Optional.of(beneficiary));
        given(tokenRepository.findTopByBeneficiaryIdAndUsedFalseOrderByCreatedAtDesc(10))
                .willReturn(Optional.of(token));
        given(tokenRepository.findByBeneficiaryIdAndUsedFalse(10))
                .willReturn(List.of());

        OtpVerifyResponse res = service().resetPassword("user@example.com", rawOtp, "NewPass@456");

        assertThat(res.isSuccess()).isTrue();
        assertThat(token.isUsed()).isTrue();
        assertThat(passwordEncoder.matches("NewPass@456", beneficiary.getPassword())).isTrue();
        assertThat(passwordEncoder.matches("OldPass@123", beneficiary.getPassword())).isFalse();
        assertThat(beneficiary.getTokenVersion()).isEqualTo(3);
        assertThat(beneficiary.getLastOtpVerifiedAt()).isNull();
        assertThat(beneficiary.getLoginOtpCode()).isNull();
        assertThat(beneficiary.getLoginOtpExpiresAt()).isNull();
        assertThat(beneficiary.getLoginOtpFailedAttempts()).isZero();
        verify(beneficiaryRepository).save(beneficiary);
    }

    @Test
    @DisplayName("Expired reset token is rejected and marked used")
    void resetPassword_expiredTokenRejected() {
        Beneficiary beneficiary = verifiedBeneficiary(10, "user@example.com", 0);
        PasswordResetToken expired = PasswordResetToken.builder()
                .id(5L).beneficiaryId(10)
                .otpHash(passwordEncoder.encode("123456"))
                .expiresAt(LocalDateTime.now().minusMinutes(1))
                .failedAttempts(0).used(false).build();

        given(beneficiaryRepository.findFirstByEmailOrderByIdAsc("user@example.com"))
                .willReturn(Optional.of(beneficiary));
        given(tokenRepository.findTopByBeneficiaryIdAndUsedFalseOrderByCreatedAtDesc(10))
                .willReturn(Optional.of(expired));

        OtpVerifyResponse res = service().resetPassword("user@example.com", "123456", "NewPass@456");

        assertThat(res.isSuccess()).isFalse();
        assertThat(res.getMessage()).containsIgnoringCase("expired");
        assertThat(expired.isUsed()).isTrue();
        verify(beneficiaryRepository, never()).save(any());
    }

    @Test
    @DisplayName("Fifth wrong reset OTP invalidates token and locks out further attempts")
    void resetPassword_fiveWrongAttemptsInvalidatesToken() {
        Beneficiary beneficiary = verifiedBeneficiary(10, "user@example.com", 0);
        PasswordResetToken token = PasswordResetToken.builder()
                .id(5L).beneficiaryId(10)
                .otpHash(passwordEncoder.encode("654321"))
                .expiresAt(LocalDateTime.now().plusMinutes(5))
                .failedAttempts(4).used(false).build();

        given(beneficiaryRepository.findFirstByEmailOrderByIdAsc("user@example.com"))
                .willReturn(Optional.of(beneficiary));
        given(tokenRepository.findTopByBeneficiaryIdAndUsedFalseOrderByCreatedAtDesc(10))
                .willReturn(Optional.of(token));

        OtpVerifyResponse res = service().resetPassword("user@example.com", "000000", "NewPass@456");

        assertThat(res.isSuccess()).isFalse();
        assertThat(res.getMessage()).containsIgnoringCase("maximum");
        assertThat(token.getFailedAttempts()).isEqualTo(5);
        assertThat(token.isUsed()).isTrue();
        verify(beneficiaryRepository, never()).save(any());
    }

    @Test
    @DisplayName("JwtAuthenticationFilter immediately rejects beneficiary JWTs issued before tokenVersion bump")
    void jwtFilter_rejectsRevokedBeneficiaryTokenAndAcceptsNewToken() throws Exception {
        JwtService jwtService = new JwtService(TEST_SECRET, 3600_000L);

        Beneficiary beforeReset = verifiedBeneficiary(10, "user@example.com", 0);
        String oldJwt = jwtService.generateBeneficiaryToken(beforeReset);

        Beneficiary afterReset = verifiedBeneficiary(10, "user@example.com", 1);
        String newJwt = jwtService.generateBeneficiaryToken(afterReset);

        given(beneficiaryRepository.findById(10)).willReturn(Optional.of(afterReset));

        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwtService, beneficiaryRepository);

        // Old token (tokenVersion=0) must be rejected when DB has tokenVersion=1
        MockHttpServletRequest oldReq = new MockHttpServletRequest("GET", "/api/v1/beneficiaries/10");
        oldReq.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + oldJwt);
        filter.doFilter(oldReq, new MockHttpServletResponse(), filterChain);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();

        // New token (tokenVersion=1) must be accepted
        MockHttpServletRequest newReq = new MockHttpServletRequest("GET", "/api/v1/beneficiaries/10");
        newReq.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + newJwt);
        filter.doFilter(newReq, new MockHttpServletResponse(), filterChain);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotNull();
    }
}
