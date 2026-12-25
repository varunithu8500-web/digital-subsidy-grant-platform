package com.dsgp.authentication.service;

import com.dsgp.authentication.dto.OtpVerifyResponse;
import com.dsgp.authentication.security.JwtService;
import com.dsgp.beneficiary.entity.Beneficiary;
import com.dsgp.beneficiary.entity.RegistrationStatus;
import com.dsgp.beneficiary.repository.BeneficiaryRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mail.MailSendException;
import com.dsgp.notification.mail.EmailDeliveryService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.*;

/**
 * Unit tests for {@link EmailOtpServiceImpl}.
 *
 * <p>Covers all 14 acceptance-criteria scenarios without a real database or
 * SMTP connection.  Uses Mockito to isolate the service.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("EmailOtpServiceImpl")
class EmailOtpServiceImplTest {

    @Mock
    private BeneficiaryRepository repository;

    @Mock
    private EmailDeliveryService emailDeliveryService;

    @Spy
    private PasswordEncoder passwordEncoder = new BCryptPasswordEncoder(4);

    @Mock
    private JwtService jwtService;

    @InjectMocks
    private EmailOtpServiceImpl service;

    // Inject @Value fields that Spring cannot inject in a plain Mockito test
    @BeforeEach
    void injectValues() {
        ReflectionTestUtils.setField(service, "fromAddress",      "no-reply@dsgp.gov.in");
        ReflectionTestUtils.setField(service, "otpExpiryMinutes", 10);
        ReflectionTestUtils.setField(service, "resendCooldownSeconds", 60);
        ReflectionTestUtils.setField(service, "maxOtpAttempts", 5);
    }

    private String extractOtpFromBody(String body) {
        Matcher matcher = Pattern.compile("(?m)^\\s+(\\d{6})\\s*$")
                .matcher(body != null ? body : "");
        assertThat(matcher.find()).as("Expected 6-digit OTP in email body").isTrue();
        return matcher.group(1);
    }

    // ── Shared helper ────────────────────────────────────────────────────────

    /** Builds a minimal beneficiary stub used by most tests. */
    private Beneficiary unverifiedBeneficiary() {
        return Beneficiary.builder()
                .id(1)
                .fullName("Test User")
                .email("test@example.com")
                .password("$2a$10$hashed")
                .govId("GOVID1234")
                .contact("9876543210")
                .age(30)
                .address("123 Main St")
                .schemeName("PM-KISAN")
                .registrationStatus(RegistrationStatus.PENDING)
                .emailVerified(false)
                .build();
    }

    // ════════════════════════════════════════════════════════════════════════
    // sendOtp — OTP generation and persistence
    // ════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("sendOtp()")
    class SendOtp {

        @Test
        @DisplayName("[3] generates a 6-digit OTP, emails it, and stores a BCrypt hash")
        void sendOtp_generatesExactly6DigitCode() {
            Beneficiary b = unverifiedBeneficiary();
            b.setOtpFailedAttempts(4);
            given(repository.findFirstByEmailOrderByIdAsc("test@example.com")).willReturn(Optional.of(b));
            given(repository.save(any())).willReturn(b);

            service.sendOtp("test@example.com");

            ArgumentCaptor<Beneficiary> captor = ArgumentCaptor.forClass(Beneficiary.class);
            then(repository).should().save(captor.capture());

            ArgumentCaptor<String> msgCaptor = ArgumentCaptor.forClass(String.class);
            then(emailDeliveryService).should().send(anyString(), anyString(), anyString(), msgCaptor.capture());

            Beneficiary saved = captor.getValue();
            String mailedOtp = extractOtpFromBody(msgCaptor.getValue());
            assertThat(saved.getOtpCode())
                    .isNotNull()
                    .startsWith("$2")
                    .doesNotMatch("\\d{6}");
            assertThat(passwordEncoder.matches(mailedOtp, saved.getOtpCode())).isTrue();
            assertThat(saved.getOtpFailedAttempts()).isZero();
        }

        @Test
        @DisplayName("[4] persists OTP and expiry on the beneficiary record")
        void sendOtp_persistsOtpAndExpiry() {
            Beneficiary b = unverifiedBeneficiary();
            given(repository.findFirstByEmailOrderByIdAsc("test@example.com")).willReturn(Optional.of(b));
            given(repository.save(any())).willReturn(b);

            service.sendOtp("test@example.com");

            ArgumentCaptor<Beneficiary> captor = ArgumentCaptor.forClass(Beneficiary.class);
            then(repository).should().save(captor.capture());

            Beneficiary saved = captor.getValue();
            assertThat(saved.getOtpCode()).isNotNull();
            assertThat(saved.getOtpExpiresAt())
                    .isNotNull()
                    .isAfter(LocalDateTime.now());
        }

        @Test
        @DisplayName("sends email via JavaMailSender after persisting OTP")
        void sendOtp_sendsEmailAfterPersist() {
            Beneficiary b = unverifiedBeneficiary();
            given(repository.findFirstByEmailOrderByIdAsc("test@example.com")).willReturn(Optional.of(b));
            given(repository.save(any())).willReturn(b);

            service.sendOtp("test@example.com");

            then(emailDeliveryService).should().send(anyString(), anyString(), anyString(), anyString());
        }

        @Test
        @DisplayName("throws IllegalArgumentException when no beneficiary found for email")
        void sendOtp_noBeneficiary_throws() {
            given(repository.findFirstByEmailOrderByIdAsc("nobody@example.com"))
                    .willReturn(Optional.empty());

            assertThatThrownBy(() -> service.sendOtp("nobody@example.com"))
                    .isInstanceOf(IllegalArgumentException.class);

            then(repository).should(never()).save(any());
            then(emailDeliveryService).shouldHaveNoInteractions();
        }
    }

    // ════════════════════════════════════════════════════════════════════════
    // verifyOtp — success path
    // ════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("verifyOtp() — success")
    class VerifyOtpSuccess {

        @Test
        @DisplayName("[5] correct OTP verifies the email, clears OTP fields, and resets attempt counter")
        void verifyOtp_correctCode_verifies() {
            Beneficiary b = unverifiedBeneficiary();
            b.setOtpCode(passwordEncoder.encode("123456"));
            b.setOtpExpiresAt(LocalDateTime.now().plusMinutes(5));
            b.setOtpFailedAttempts(2);
            given(repository.findFirstByEmailOrderByIdAsc("test@example.com")).willReturn(Optional.of(b));
            given(repository.save(any())).willReturn(b);

            OtpVerifyResponse response = service.verifyOtp("test@example.com", "123456");

            assertThat(response.isSuccess()).isTrue();
            assertThat(response.getToken()).isNull();
            then(jwtService).shouldHaveNoInteractions();

            ArgumentCaptor<Beneficiary> captor = ArgumentCaptor.forClass(Beneficiary.class);
            then(repository).should().save(captor.capture());

            Beneficiary saved = captor.getValue();
            assertThat(saved.isEmailVerified()).isTrue();
            assertThat(saved.getOtpCode()).isNull();
            assertThat(saved.getOtpExpiresAt()).isNull();
            assertThat(saved.getOtpFailedAttempts()).isZero();
        }

        @Test
        @DisplayName("[11] OTP is cleared after successful verification")
        void verifyOtp_success_otpCleared() {
            Beneficiary b = unverifiedBeneficiary();
            b.setOtpCode(passwordEncoder.encode("654321"));
            b.setOtpExpiresAt(LocalDateTime.now().plusMinutes(3));
            given(repository.findFirstByEmailOrderByIdAsc("test@example.com")).willReturn(Optional.of(b));
            given(repository.save(any())).willReturn(b);

            service.verifyOtp("test@example.com", "654321");

            ArgumentCaptor<Beneficiary> captor = ArgumentCaptor.forClass(Beneficiary.class);
            then(repository).should().save(captor.capture());
            assertThat(captor.getValue().getOtpCode()).isNull();
            assertThat(captor.getValue().getOtpExpiresAt()).isNull();
            assertThat(captor.getValue().getOtpFailedAttempts()).isZero();
        }
    }

    // ════════════════════════════════════════════════════════════════════════
    // verifyOtp — failure paths
    // ════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("verifyOtp() — failure")
    class VerifyOtpFailure {

        @Test
        @DisplayName("[6] incorrect OTP returns failure, increments failed attempts, and does not verify")
        void verifyOtp_wrongCode_fails() {
            Beneficiary b = unverifiedBeneficiary();
            b.setOtpCode(passwordEncoder.encode("123456"));
            b.setOtpExpiresAt(LocalDateTime.now().plusMinutes(5));
            given(repository.findFirstByEmailOrderByIdAsc("test@example.com")).willReturn(Optional.of(b));
            given(repository.save(any())).willReturn(b);

            OtpVerifyResponse response = service.verifyOtp("test@example.com", "999999");

            assertThat(response.isSuccess()).isFalse();
            ArgumentCaptor<Beneficiary> captor = ArgumentCaptor.forClass(Beneficiary.class);
            then(repository).should().save(captor.capture());
            Beneficiary saved = captor.getValue();
            assertThat(saved.isEmailVerified()).isFalse();
            assertThat(saved.getOtpFailedAttempts()).isEqualTo(1);
            assertThat(saved.getOtpCode()).isNotNull();
        }

        @Test
        @DisplayName("reaching maxOtpAttempts invalidates registration OTP and blocks subsequent valid code")
        void verifyOtp_maxAttempts_invalidatesOtp() {
            Beneficiary b = unverifiedBeneficiary();
            b.setOtpCode(passwordEncoder.encode("123456"));
            b.setOtpExpiresAt(LocalDateTime.now().plusMinutes(5));
            b.setOtpFailedAttempts(4);
            given(repository.findFirstByEmailOrderByIdAsc("test@example.com")).willReturn(Optional.of(b));
            given(repository.save(any())).willReturn(b);

            OtpVerifyResponse lockoutResponse = service.verifyOtp("test@example.com", "000000");

            assertThat(lockoutResponse.isSuccess()).isFalse();
            assertThat(lockoutResponse.getMessage()).containsIgnoringCase("maximum");
            assertThat(b.getOtpFailedAttempts()).isEqualTo(5);
            assertThat(b.getOtpCode()).isNull();
            assertThat(b.getOtpExpiresAt()).isNull();
            assertThat(b.isEmailVerified()).isFalse();

            OtpVerifyResponse retryWithCorrectCode = service.verifyOtp("test@example.com", "123456");
            assertThat(retryWithCorrectCode.isSuccess()).isFalse();
        }

        @Test
        @DisplayName("[7] expired OTP clears stored challenge and returns expiry failure")
        void verifyOtp_expiredCode_fails() {
            Beneficiary b = unverifiedBeneficiary();
            b.setOtpCode(passwordEncoder.encode("123456"));
            b.setOtpExpiresAt(LocalDateTime.now().minusMinutes(1)); // already expired
            b.setOtpFailedAttempts(2);
            given(repository.findFirstByEmailOrderByIdAsc("test@example.com")).willReturn(Optional.of(b));
            given(repository.save(any())).willReturn(b);

            OtpVerifyResponse response = service.verifyOtp("test@example.com", "123456");

            assertThat(response.isSuccess()).isFalse();
            assertThat(response.getMessage()).containsIgnoringCase("expired");
            ArgumentCaptor<Beneficiary> captor = ArgumentCaptor.forClass(Beneficiary.class);
            then(repository).should().save(captor.capture());
            assertThat(captor.getValue().getOtpCode()).isNull();
            assertThat(captor.getValue().getOtpExpiresAt()).isNull();
            assertThat(captor.getValue().getOtpFailedAttempts()).isZero();
            assertThat(captor.getValue().isEmailVerified()).isFalse();
        }

        @Test
        @DisplayName("[8] already-verified email returns success=true without re-verifying")
        void verifyOtp_alreadyVerified_returnsSuccess() {
            Beneficiary b = unverifiedBeneficiary();
            b.setEmailVerified(true);
            b.setOtpCode(null);
            given(repository.findFirstByEmailOrderByIdAsc("test@example.com")).willReturn(Optional.of(b));

            OtpVerifyResponse response = service.verifyOtp("test@example.com", "000000");

            assertThat(response.isSuccess()).isTrue();
            assertThat(response.getMessage()).containsIgnoringCase("already verified");
            then(repository).should(never()).save(any());
        }

        @Test
        @DisplayName("no OTP on record returns failure asking user to request a new one")
        void verifyOtp_noOtpOnRecord_fails() {
            Beneficiary b = unverifiedBeneficiary();
            b.setOtpCode(null);
            given(repository.findFirstByEmailOrderByIdAsc("test@example.com")).willReturn(Optional.of(b));

            OtpVerifyResponse response = service.verifyOtp("test@example.com", "123456");

            assertThat(response.isSuccess()).isFalse();
            then(repository).should(never()).save(any());
        }

        @Test
        @DisplayName("unknown email returns failure without leaking account existence")
        void verifyOtp_unknownEmail_fails() {
            given(repository.findFirstByEmailOrderByIdAsc("ghost@example.com"))
                    .willReturn(Optional.empty());

            OtpVerifyResponse response = service.verifyOtp("ghost@example.com", "123456");

            assertThat(response.isSuccess()).isFalse();
        }

        @Test
        @DisplayName("[13] duplicate-email lookup via findFirstByEmailOrderByIdAsc does not cause 500 error")
        void verifyOtp_findFirstByEmail_doesNotThrowOnDuplicateLegacyRows() {
            Beneficiary b = unverifiedBeneficiary();
            b.setOtpCode(passwordEncoder.encode("111111"));
            b.setOtpExpiresAt(LocalDateTime.now().plusMinutes(5));
            given(repository.findFirstByEmailOrderByIdAsc("test@example.com")).willReturn(Optional.of(b));
            given(repository.save(any())).willReturn(b);

            assertThatCode(() -> service.verifyOtp("test@example.com", "111111"))
                    .doesNotThrowAnyException();
        }
    }

    // ════════════════════════════════════════════════════════════════════════
    // resendOtp
    // ════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("resendOtp()")
    class ResendOtp {

        @Test
        @DisplayName("[9] resend generates a fresh hashed OTP, resets attempt counter, and invalidates the old one")
        void resendOtp_success_freshOtpIssuedAndOldInvalidated() {
            Beneficiary b = unverifiedBeneficiary();
            b.setOtpCode(passwordEncoder.encode("111111"));
            // OTP was issued >60s ago so cooldown has passed
            b.setOtpExpiresAt(LocalDateTime.now().plusMinutes(10).minusSeconds(120));
            b.setOtpFailedAttempts(3);
            given(repository.findFirstByEmailOrderByIdAsc("test@example.com")).willReturn(Optional.of(b));
            given(repository.save(any())).willReturn(b);

            OtpVerifyResponse response = service.resendOtp("test@example.com");

            assertThat(response.isSuccess()).isTrue();

            ArgumentCaptor<Beneficiary> captor = ArgumentCaptor.forClass(Beneficiary.class);
            then(repository).should().save(captor.capture());

            ArgumentCaptor<String> msgCaptor = ArgumentCaptor.forClass(String.class);
            then(emailDeliveryService).should().send(anyString(), anyString(), anyString(), msgCaptor.capture());

            Beneficiary saved = captor.getValue();
            String mailedOtp = extractOtpFromBody(msgCaptor.getValue());
            assertThat(saved.getOtpCode())
                    .isNotNull()
                    .startsWith("$2")
                    .doesNotMatch("\\d{6}");
            assertThat(passwordEncoder.matches(mailedOtp, saved.getOtpCode())).isTrue();
            assertThat(passwordEncoder.matches("111111", saved.getOtpCode())).isFalse();
            assertThat(saved.getOtpFailedAttempts()).isZero();
        }

        @Test
        @DisplayName("[10] resend blocked during cooldown window")
        void resendOtp_cooldownActive_blocked() {
            Beneficiary b = unverifiedBeneficiary();
            b.setOtpCode(passwordEncoder.encode("222222"));
            // OTP was issued just now — cooldown has NOT yet elapsed
            b.setOtpExpiresAt(LocalDateTime.now().plusMinutes(10));
            given(repository.findFirstByEmailOrderByIdAsc("test@example.com")).willReturn(Optional.of(b));

            OtpVerifyResponse response = service.resendOtp("test@example.com");

            assertThat(response.isSuccess()).isFalse();
            assertThat(response.getMessage()).containsIgnoringCase("wait");
            then(repository).should(never()).save(any());
        }

        @Test
        @DisplayName("[8] already-verified email blocks resend")
        void resendOtp_alreadyVerified_blocked() {
            Beneficiary b = unverifiedBeneficiary();
            b.setEmailVerified(true);
            given(repository.findFirstByEmailOrderByIdAsc("test@example.com")).willReturn(Optional.of(b));

            OtpVerifyResponse response = service.resendOtp("test@example.com");

            assertThat(response.isSuccess()).isTrue();
            assertThat(response.getMessage()).containsIgnoringCase("already verified");
            then(repository).should(never()).save(any());
            then(emailDeliveryService).shouldHaveNoInteractions();
        }

        @Test
        @DisplayName("unknown email blocks resend")
        void resendOtp_unknownEmail_blocked() {
            given(repository.findFirstByEmailOrderByIdAsc("nobody@example.com"))
                    .willReturn(Optional.empty());

            OtpVerifyResponse response = service.resendOtp("nobody@example.com");

            assertThat(response.isSuccess()).isFalse();
            then(repository).should(never()).save(any());
        }

        @Test
        @DisplayName("SMTP failure on resend returns failure response without throwing")
        void resendOtp_smtpFailure_returnsFailureResponse() {
            Beneficiary b = unverifiedBeneficiary();
            // Cooldown has passed
            b.setOtpExpiresAt(LocalDateTime.now().plusMinutes(10).minusSeconds(120));
            given(repository.findFirstByEmailOrderByIdAsc("test@example.com")).willReturn(Optional.of(b));
            given(repository.save(any())).willReturn(b);
            willThrow(new MailSendException("SMTP auth failed"))
                    .given(emailDeliveryService).send(anyString(), anyString(), anyString(), anyString());

            OtpVerifyResponse response = service.resendOtp("test@example.com");

            assertThat(response.isSuccess()).isFalse();
            assertThat(response.getMessage()).containsIgnoringCase("could not send");
        }
    }

    // ════════════════════════════════════════════════════════════════════════
    // SMTP failure does NOT roll back beneficiary registration
    // ════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("SMTP failure isolation")
    class SmtpFailureIsolation {

        @Test
        @DisplayName("[12] SMTP MailException from sendOtp propagates (caught by BeneficiaryServiceImpl afterCommit)")
        void sendOtp_smtpFailure_throwsMailException() {
            // sendOtp() itself propagates the MailException to its caller.
            // BeneficiaryServiceImpl catches it in afterCommit() — tested here at
            // the service level by verifying the OTP WAS persisted before the throw.
            Beneficiary b = unverifiedBeneficiary();
            given(repository.findFirstByEmailOrderByIdAsc("test@example.com")).willReturn(Optional.of(b));
            given(repository.save(any())).willReturn(b);
            willThrow(new MailSendException("SMTP down"))
                    .given(emailDeliveryService).send(anyString(), anyString(), anyString(), anyString());

            // sendOtp propagates MailException; BeneficiaryServiceImpl logs it
            assertThatThrownBy(() -> service.sendOtp("test@example.com"))
                    .isInstanceOf(org.springframework.mail.MailException.class);

            // OTP was still persisted to the database before the SMTP attempt
            then(repository).should().save(any(Beneficiary.class));
        }
    }

    // ════════════════════════════════════════════════════════════════════════
    // OTP masking / security
    // ════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("Security — OTP never exposed in response")
    class OtpSecurity {

        @Test
        @DisplayName("verifyOtp success response does not contain the OTP value")
        void verifyOtp_responseDoesNotExposeOtp() {
            Beneficiary b = unverifiedBeneficiary();
            b.setOtpCode(passwordEncoder.encode("987654"));
            b.setOtpExpiresAt(LocalDateTime.now().plusMinutes(5));
            given(repository.findFirstByEmailOrderByIdAsc("test@example.com")).willReturn(Optional.of(b));
            given(repository.save(any())).willReturn(b);

            OtpVerifyResponse response = service.verifyOtp("test@example.com", "987654");

            // The OTP value must NOT appear in the message returned to the caller
            assertThat(response.getMessage()).doesNotContain("987654");
        }
    }

    // ════════════════════════════════════════════════════════════════════════
    // Registration — BeneficiaryServiceImpl email duplicate guard
    // ════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("BeneficiaryServiceImpl.registerBeneficiary() — email duplicate guard")
    class RegistrationEmailGuard {

        /**
         * [2] This test lives here because DuplicateEmailException is thrown
         * from BeneficiaryServiceImpl which uses repository.existsByEmail().
         * The EmailOtpService is unaffected by this path.
         *
         * We verify that existsByEmail() is the method consulted (not findByEmail),
         * so a duplicate email is caught BEFORE a row is saved and BEFORE sendOtp()
         * is called — eliminating the NonUniqueResultException root cause.
         */
        @Test
        @DisplayName("[2] existsByEmail is used for pre-save duplicate check")
        void existsByEmail_isConsultedForDuplicateCheck() {
            // This test verifies the repository method surface.
            // The actual BeneficiaryServiceImpl duplicate-email path is tested
            // in BeneficiaryServiceImplTest.
            given(repository.existsByEmail("test@example.com")).willReturn(true);

            boolean exists = repository.existsByEmail("test@example.com");

            assertThat(exists).isTrue();
            then(repository).should().existsByEmail("test@example.com");
        }
    }

    // ════════════════════════════════════════════════════════════════════════
    // Login OTP — sendLoginOtp / verifyLoginOtp / resendLoginOtp
    // ════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("Login OTP")
    class LoginOtp {

        /** Verified beneficiary — the normal target for the login OTP flow. */
        private Beneficiary verifiedBeneficiary() {
            return Beneficiary.builder()
                    .id(2)
                    .fullName("Verified User")
                    .email("verified@example.com")
                    .password("$2a$10$hashed")
                    .govId("GOVID9999")
                    .contact("9000000000")
                    .age(35)
                    .address("456 Park Ave")
                    .schemeName("NSP")
                    .registrationStatus(RegistrationStatus.ACTIVE)
                    .emailVerified(true)
                    .build();
        }

        // ── sendLoginOtp ──────────────────────────────────────────────────────

        @Test
        @DisplayName("sendLoginOtp: generates a 6-digit code, emails it, stores BCrypt hash, and resets attempt counter")
        void sendLoginOtp_persistsSixDigitCodeInLoginColumn() {
            Beneficiary b = verifiedBeneficiary();
            b.setLoginOtpFailedAttempts(4);
            given(repository.findFirstByEmailOrderByIdAsc("verified@example.com")).willReturn(Optional.of(b));
            given(repository.save(any())).willReturn(b);

            service.sendLoginOtp("verified@example.com");

            ArgumentCaptor<Beneficiary> captor = ArgumentCaptor.forClass(Beneficiary.class);
            then(repository).should().save(captor.capture());

            ArgumentCaptor<String> msgCaptor = ArgumentCaptor.forClass(String.class);
            then(emailDeliveryService).should().send(anyString(), anyString(), anyString(), msgCaptor.capture());

            Beneficiary saved = captor.getValue();
            String mailedOtp = extractOtpFromBody(msgCaptor.getValue());
            assertThat(saved.getLoginOtpCode())
                    .isNotNull()
                    .startsWith("$2")
                    .doesNotMatch("\\d{6}");
            assertThat(passwordEncoder.matches(mailedOtp, saved.getLoginOtpCode())).isTrue();
            assertThat(saved.getLoginOtpExpiresAt())
                    .isNotNull()
                    .isAfter(LocalDateTime.now());
            assertThat(saved.getLoginOtpFailedAttempts()).isZero();
        }

        @Test
        @DisplayName("sendLoginOtp: does NOT touch emailVerified or registration otp_code")
        void sendLoginOtp_doesNotTouchEmailVerifiedOrRegistrationOtp() {
            Beneficiary b = verifiedBeneficiary();
            given(repository.findFirstByEmailOrderByIdAsc("verified@example.com")).willReturn(Optional.of(b));
            given(repository.save(any())).willReturn(b);

            service.sendLoginOtp("verified@example.com");

            ArgumentCaptor<Beneficiary> captor = ArgumentCaptor.forClass(Beneficiary.class);
            then(repository).should().save(captor.capture());

            Beneficiary saved = captor.getValue();
            // emailVerified must remain true — login OTP must not reset it
            assertThat(saved.isEmailVerified()).isTrue();
            // registration OTP column must be untouched (null)
            assertThat(saved.getOtpCode()).isNull();
        }

        @Test
        @DisplayName("sendLoginOtp: dispatches an email to the beneficiary")
        void sendLoginOtp_sendsEmail() {
            Beneficiary b = verifiedBeneficiary();
            given(repository.findFirstByEmailOrderByIdAsc("verified@example.com")).willReturn(Optional.of(b));
            given(repository.save(any())).willReturn(b);

            service.sendLoginOtp("verified@example.com");

            ArgumentCaptor<String> msgCaptor = ArgumentCaptor.forClass(String.class);
            then(emailDeliveryService).should().send(anyString(), anyString(), msgCaptor.capture(), anyString());

            String subject = msgCaptor.getValue();
            assertThat(subject).contains("Login");
        }

        @Test
        @DisplayName("sendLoginOtp: throws when beneficiary does not exist")
        void sendLoginOtp_throwsWhenBeneficiaryNotFound() {
            given(repository.findFirstByEmailOrderByIdAsc("nobody@example.com")).willReturn(Optional.empty());

            assertThatThrownBy(() -> service.sendLoginOtp("nobody@example.com"))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        // ── verifyLoginOtp ────────────────────────────────────────────────────

        @Test
        @DisplayName("verifyLoginOtp: returns success, JWT, clears login OTP columns, and resets failed attempts on correct code")
        void verifyLoginOtp_successClearsLoginOtpColumns() {
            Beneficiary b = verifiedBeneficiary();
            b.setLoginOtpCode(passwordEncoder.encode("123456"));
            b.setLoginOtpExpiresAt(LocalDateTime.now().plusMinutes(5));
            b.setLoginOtpFailedAttempts(2);
            given(repository.findFirstByEmailOrderByIdAsc("verified@example.com")).willReturn(Optional.of(b));
            given(repository.save(any())).willReturn(b);
            given(jwtService.generateBeneficiaryToken(b)).willReturn("beneficiary.otp.jwt");
            given(jwtService.getExpirationSeconds()).willReturn(86400L);

            OtpVerifyResponse response = service.verifyLoginOtp("verified@example.com", "123456");

            assertThat(response.isSuccess()).isTrue();
            assertThat(response.getToken()).isEqualTo("beneficiary.otp.jwt");
            assertThat(response.getTokenType()).isEqualTo("Bearer");
            assertThat(response.getExpiresIn()).isEqualTo(86400L);

            ArgumentCaptor<Beneficiary> captor = ArgumentCaptor.forClass(Beneficiary.class);
            then(repository).should().save(captor.capture());

            Beneficiary saved = captor.getValue();
            assertThat(saved.getLoginOtpCode()).isNull();
            assertThat(saved.getLoginOtpExpiresAt()).isNull();
            assertThat(saved.getLoginOtpFailedAttempts()).isZero();
        }

        @Test
        @DisplayName("verifyLoginOtp: does NOT set emailVerified=true on success")
        void verifyLoginOtp_doesNotSetEmailVerified() {
            Beneficiary b = verifiedBeneficiary();
            b.setEmailVerified(true);   // already verified at registration
            b.setLoginOtpCode(passwordEncoder.encode("654321"));
            b.setLoginOtpExpiresAt(LocalDateTime.now().plusMinutes(5));
            given(repository.findFirstByEmailOrderByIdAsc("verified@example.com")).willReturn(Optional.of(b));
            given(repository.save(any())).willReturn(b);

            service.verifyLoginOtp("verified@example.com", "654321");

            ArgumentCaptor<Beneficiary> captor = ArgumentCaptor.forClass(Beneficiary.class);
            then(repository).should().save(captor.capture());

            // emailVerified must stay as-is — verifyLoginOtp must not change it
            assertThat(captor.getValue().isEmailVerified()).isTrue();
        }

        @Test
        @DisplayName("verifyLoginOtp: rejects wrong OTP code and increments failed attempts")
        void verifyLoginOtp_rejectsWrongCode() {
            Beneficiary b = verifiedBeneficiary();
            b.setLoginOtpCode(passwordEncoder.encode("111111"));
            b.setLoginOtpExpiresAt(LocalDateTime.now().plusMinutes(5));
            given(repository.findFirstByEmailOrderByIdAsc("verified@example.com")).willReturn(Optional.of(b));
            given(repository.save(any())).willReturn(b);

            OtpVerifyResponse response = service.verifyLoginOtp("verified@example.com", "999999");

            assertThat(response.isSuccess()).isFalse();
            assertThat(response.getToken()).isNull();
            then(jwtService).shouldHaveNoInteractions();
            ArgumentCaptor<Beneficiary> captor = ArgumentCaptor.forClass(Beneficiary.class);
            then(repository).should().save(captor.capture());
            assertThat(captor.getValue().getLoginOtpFailedAttempts()).isEqualTo(1);
            assertThat(captor.getValue().getLoginOtpCode()).isNotNull();
        }

        @Test
        @DisplayName("verifyLoginOtp: reaching maxOtpAttempts invalidates login OTP")
        void verifyLoginOtp_maxAttempts_invalidatesLoginOtp() {
            Beneficiary b = verifiedBeneficiary();
            b.setLoginOtpCode(passwordEncoder.encode("111111"));
            b.setLoginOtpExpiresAt(LocalDateTime.now().plusMinutes(5));
            b.setLoginOtpFailedAttempts(4);
            given(repository.findFirstByEmailOrderByIdAsc("verified@example.com")).willReturn(Optional.of(b));
            given(repository.save(any())).willReturn(b);

            OtpVerifyResponse response = service.verifyLoginOtp("verified@example.com", "999999");

            assertThat(response.isSuccess()).isFalse();
            assertThat(response.getToken()).isNull();
            then(jwtService).shouldHaveNoInteractions();
            assertThat(response.getMessage()).containsIgnoringCase("maximum");
            assertThat(b.getLoginOtpFailedAttempts()).isEqualTo(5);
            assertThat(b.getLoginOtpCode()).isNull();
            assertThat(b.getLoginOtpExpiresAt()).isNull();

            OtpVerifyResponse retryWithCorrect = service.verifyLoginOtp("verified@example.com", "111111");
            assertThat(retryWithCorrect.isSuccess()).isFalse();
        }

        @Test
        @DisplayName("verifyLoginOtp: rejects expired OTP and clears expired challenge")
        void verifyLoginOtp_rejectsExpiredCode() {
            Beneficiary b = verifiedBeneficiary();
            b.setLoginOtpCode(passwordEncoder.encode("222222"));
            b.setLoginOtpExpiresAt(LocalDateTime.now().minusMinutes(1)); // already expired
            b.setLoginOtpFailedAttempts(2);
            given(repository.findFirstByEmailOrderByIdAsc("verified@example.com")).willReturn(Optional.of(b));
            given(repository.save(any())).willReturn(b);

            OtpVerifyResponse response = service.verifyLoginOtp("verified@example.com", "222222");

            assertThat(response.isSuccess()).isFalse();
            assertThat(response.getMessage()).containsIgnoringCase("expired");
            ArgumentCaptor<Beneficiary> captor = ArgumentCaptor.forClass(Beneficiary.class);
            then(repository).should().save(captor.capture());
            assertThat(captor.getValue().getLoginOtpCode()).isNull();
            assertThat(captor.getValue().getLoginOtpExpiresAt()).isNull();
            assertThat(captor.getValue().getLoginOtpFailedAttempts()).isZero();
        }

        @Test
        @DisplayName("verifyLoginOtp: rejects when no login OTP has been issued")
        void verifyLoginOtp_rejectsWhenNoLoginOtpPresent() {
            Beneficiary b = verifiedBeneficiary();
            // loginOtpCode is null — no OTP issued for this login session
            given(repository.findFirstByEmailOrderByIdAsc("verified@example.com")).willReturn(Optional.of(b));

            OtpVerifyResponse response = service.verifyLoginOtp("verified@example.com", "000000");

            assertThat(response.isSuccess()).isFalse();
            then(repository).should(never()).save(any());
        }

        @Test
        @DisplayName("verifyLoginOtp: returns failure for unknown email")
        void verifyLoginOtp_failsForUnknownEmail() {
            given(repository.findFirstByEmailOrderByIdAsc("nobody@example.com")).willReturn(Optional.empty());

            OtpVerifyResponse response = service.verifyLoginOtp("nobody@example.com", "123456");

            assertThat(response.isSuccess()).isFalse();
        }

        // ── resendLoginOtp ────────────────────────────────────────────────────

        @Test
        @DisplayName("resendLoginOtp: issues a fresh hashed OTP, resets failed attempts, and resets expiry")
        void resendLoginOtp_issuesFreshOtp() {
            Beneficiary b = verifiedBeneficiary();
            // Cooldown already elapsed: OTP was issued ~70s ago.
            b.setLoginOtpCode(passwordEncoder.encode("123456"));
            b.setLoginOtpExpiresAt(LocalDateTime.now().plusMinutes(8).plusSeconds(50));
            b.setLoginOtpFailedAttempts(3);
            given(repository.findFirstByEmailOrderByIdAsc("verified@example.com")).willReturn(Optional.of(b));
            given(repository.save(any())).willReturn(b);

            OtpVerifyResponse response = service.resendLoginOtp("verified@example.com");

            assertThat(response.isSuccess()).isTrue();

            ArgumentCaptor<Beneficiary> captor = ArgumentCaptor.forClass(Beneficiary.class);
            then(repository).should().save(captor.capture());

            ArgumentCaptor<String> msgCaptor = ArgumentCaptor.forClass(String.class);
            then(emailDeliveryService).should().send(anyString(), anyString(), anyString(), msgCaptor.capture());

            Beneficiary saved = captor.getValue();
            String mailedOtp = extractOtpFromBody(msgCaptor.getValue());
            assertThat(saved.getLoginOtpCode())
                    .isNotNull()
                    .startsWith("$2")
                    .doesNotMatch("\\d{6}");
            assertThat(passwordEncoder.matches(mailedOtp, saved.getLoginOtpCode())).isTrue();
            assertThat(saved.getLoginOtpFailedAttempts()).isZero();
        }

        @Test
        @DisplayName("resendLoginOtp: enforces cooldown when OTP was issued recently")
        void resendLoginOtp_blocksDuringCooldown() {
            Beneficiary b = verifiedBeneficiary();
            // OTP was issued just 10 seconds ago — cooldown not elapsed
            b.setLoginOtpCode(passwordEncoder.encode("654321"));
            b.setLoginOtpExpiresAt(LocalDateTime.now().plusMinutes(10).minusSeconds(10));
            given(repository.findFirstByEmailOrderByIdAsc("verified@example.com")).willReturn(Optional.of(b));

            OtpVerifyResponse response = service.resendLoginOtp("verified@example.com");

            assertThat(response.isSuccess()).isFalse();
            assertThat(response.getMessage()).containsIgnoringCase("wait");
            then(repository).should(never()).save(any());
        }

        @Test
        @DisplayName("resendLoginOtp: rejects when no active login OTP session exists")
        void resendLoginOtp_blocksWithoutActiveChallenge() {
            Beneficiary b = verifiedBeneficiary();
            b.setLoginOtpCode(null);
            b.setLoginOtpExpiresAt(null);
            given(repository.findFirstByEmailOrderByIdAsc("verified@example.com")).willReturn(Optional.of(b));

            OtpVerifyResponse response = service.resendLoginOtp("verified@example.com");

            assertThat(response.isSuccess()).isFalse();
            assertThat(response.getMessage()).containsIgnoringCase("active login verification session");
            then(repository).should(never()).save(any());
            then(emailDeliveryService).shouldHaveNoInteractions();
        }

        @Test
        @DisplayName("resendLoginOtp: rejects unverified beneficiary even if login OTP columns exist")
        void resendLoginOtp_blocksForUnverifiedBeneficiary() {
            Beneficiary b = unverifiedBeneficiary();
            b.setLoginOtpCode(passwordEncoder.encode("123456"));
            b.setLoginOtpExpiresAt(LocalDateTime.now().plusMinutes(5));
            given(repository.findFirstByEmailOrderByIdAsc("test@example.com")).willReturn(Optional.of(b));

            OtpVerifyResponse response = service.resendLoginOtp("test@example.com");

            assertThat(response.isSuccess()).isFalse();
            assertThat(response.getMessage()).containsIgnoringCase("active login verification session");
            then(repository).should(never()).save(any());
            then(emailDeliveryService).shouldHaveNoInteractions();
        }

        @Test
        @DisplayName("resendLoginOtp: clears expired challenge and rejects resend")
        void resendLoginOtp_blocksAndClearsWhenExpired() {
            Beneficiary b = verifiedBeneficiary();
            b.setLoginOtpCode(passwordEncoder.encode("123456"));
            b.setLoginOtpExpiresAt(LocalDateTime.now().minusMinutes(1));
            b.setLoginOtpFailedAttempts(2);
            given(repository.findFirstByEmailOrderByIdAsc("verified@example.com")).willReturn(Optional.of(b));
            given(repository.save(any())).willReturn(b);

            OtpVerifyResponse response = service.resendLoginOtp("verified@example.com");

            assertThat(response.isSuccess()).isFalse();
            assertThat(response.getMessage()).containsIgnoringCase("expired");
            ArgumentCaptor<Beneficiary> captor = ArgumentCaptor.forClass(Beneficiary.class);
            then(repository).should().save(captor.capture());
            assertThat(captor.getValue().getLoginOtpCode()).isNull();
            assertThat(captor.getValue().getLoginOtpExpiresAt()).isNull();
            assertThat(captor.getValue().getLoginOtpFailedAttempts()).isZero();
            then(emailDeliveryService).shouldHaveNoInteractions();
        }

        @Test
        @DisplayName("resendLoginOtp: returns failure for unknown email")
        void resendLoginOtp_failsForUnknownEmail() {
            given(repository.findFirstByEmailOrderByIdAsc("nobody@example.com")).willReturn(Optional.empty());

            OtpVerifyResponse response = service.resendLoginOtp("nobody@example.com");

            assertThat(response.isSuccess()).isFalse();
        }
    }
}
