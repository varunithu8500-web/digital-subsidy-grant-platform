package com.dsgp.authentication.service;

import com.dsgp.authentication.dto.OtpVerifyResponse;
import com.dsgp.authentication.entity.Officer;
import com.dsgp.authentication.entity.OfficerRole;
import com.dsgp.authentication.repository.OfficerRepository;
import com.dsgp.authentication.security.JwtService;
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
 * Unit tests for {@link OfficerOtpServiceImpl}.
 *
 * <p>Covers all acceptance-criteria scenarios for officer login OTP without
 * a real database or SMTP connection.  Uses Mockito to isolate the service.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("OfficerOtpServiceImpl")
class OfficerOtpServiceImplTest {

    @Mock
    private OfficerRepository officerRepository;

    @Mock
    private EmailDeliveryService emailDeliveryService;

    @Spy
    private PasswordEncoder passwordEncoder = new BCryptPasswordEncoder(4);

    @Mock
    private JwtService jwtService;

    @InjectMocks
    private OfficerOtpServiceImpl service;

    @BeforeEach
    void injectValues() {
        ReflectionTestUtils.setField(service, "fromAddress",           "no-reply@dsgp.gov.in");
        ReflectionTestUtils.setField(service, "otpExpiryMinutes",      5);
        ReflectionTestUtils.setField(service, "resendCooldownSeconds", 60);
        ReflectionTestUtils.setField(service, "maxOtpAttempts",        5);
    }

    private String extractOtpFromBody(String body) {
        Matcher matcher = Pattern.compile("(?m)^\\s+(\\d{6})\\s*$")
                .matcher(body != null ? body : "");
        assertThat(matcher.find()).as("Expected 6-digit OTP in email body").isTrue();
        return matcher.group(1);
    }

    // ── Shared helper ────────────────────────────────────────────────────────

    private Officer activeOfficer() {
        return Officer.builder()
                .id(1L)
                .username("field.officer1")
                .fullName("Field Officer One")
                .email("officer@district.gov.in")
                .role(OfficerRole.FIELD_OFFICER)
                .active(true)
                .build();
    }

    // ════════════════════════════════════════════════════════════════════════
    // sendOtp — generation and persistence
    // ════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("sendOtp()")
    class SendOtp {

        @Test
        @DisplayName("generates a 6-digit OTP, emails it, persists BCrypt hash, and resets attempt counter")
        void sendOtp_generatesAndPersistsOtp() {
            Officer o = activeOfficer();
            o.setOtpFailedAttempts(4);
            given(officerRepository.findByIdForUpdate(1L)).willReturn(Optional.of(o));
            given(officerRepository.save(any())).willReturn(o);

            service.sendOtp(1L);

            ArgumentCaptor<Officer> captor = ArgumentCaptor.forClass(Officer.class);
            then(officerRepository).should().save(captor.capture());

            ArgumentCaptor<String> msgCaptor = ArgumentCaptor.forClass(String.class);
            then(emailDeliveryService).should().send(anyString(), anyString(), anyString(), msgCaptor.capture());

            Officer saved = captor.getValue();
            String mailedOtp = extractOtpFromBody(msgCaptor.getValue());
            assertThat(saved.getOtpCode())
                    .isNotNull()
                    .startsWith("$2")
                    .doesNotMatch("\\d{6}");
            assertThat(passwordEncoder.matches(mailedOtp, saved.getOtpCode())).isTrue();
            assertThat(saved.getOtpFailedAttempts()).isZero();
        }

        @Test
        @DisplayName("persists an expiry timestamp in the future")
        void sendOtp_persistsFutureExpiry() {
            Officer o = activeOfficer();
            given(officerRepository.findByIdForUpdate(1L)).willReturn(Optional.of(o));
            given(officerRepository.save(any())).willReturn(o);

            service.sendOtp(1L);

            ArgumentCaptor<Officer> captor = ArgumentCaptor.forClass(Officer.class);
            then(officerRepository).should().save(captor.capture());

            assertThat(captor.getValue().getOtpExpiresAt())
                    .isNotNull()
                    .isAfter(LocalDateTime.now());
        }

        @Test
        @DisplayName("sends exactly one email via JavaMailSender")
        void sendOtp_sendsEmail() {
            Officer o = activeOfficer();
            given(officerRepository.findByIdForUpdate(1L)).willReturn(Optional.of(o));
            given(officerRepository.save(any())).willReturn(o);

            service.sendOtp(1L);

            then(emailDeliveryService).should().send(anyString(), anyString(), anyString(), anyString());
        }

        @Test
        @DisplayName("throws IllegalArgumentException when officer id not found")
        void sendOtp_unknownId_throws() {
            given(officerRepository.findByIdForUpdate(99L)).willReturn(Optional.empty());

            assertThatThrownBy(() -> service.sendOtp(99L))
                    .isInstanceOf(IllegalArgumentException.class);

            then(officerRepository).should(never()).save(any());
            then(emailDeliveryService).shouldHaveNoInteractions();
        }

        @Test
        @DisplayName("throws IllegalStateException when officer has no email address")
        void sendOtp_noEmail_throws() {
            Officer o = activeOfficer();
            o.setEmail(null);
            given(officerRepository.findByIdForUpdate(1L)).willReturn(Optional.of(o));

            assertThatThrownBy(() -> service.sendOtp(1L))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("email");

            then(officerRepository).should(never()).save(any());
            then(emailDeliveryService).shouldHaveNoInteractions();
        }

        @Test
        @DisplayName("sendOtp overwrites previous OTP hash and resets failed attempts")
        void sendOtp_overwritesPreviousOtp() {
            Officer o = activeOfficer();
            String oldHash = passwordEncoder.encode("111111");
            o.setOtpCode(oldHash);
            o.setOtpExpiresAt(LocalDateTime.now().plusMinutes(3));
            o.setOtpFailedAttempts(3);

            given(officerRepository.findByIdForUpdate(1L)).willReturn(Optional.of(o));
            given(officerRepository.save(any())).willReturn(o);

            service.sendOtp(1L);

            ArgumentCaptor<Officer> captor = ArgumentCaptor.forClass(Officer.class);
            then(officerRepository).should().save(captor.capture());

            ArgumentCaptor<String> msgCaptor = ArgumentCaptor.forClass(String.class);
            then(emailDeliveryService).should().send(anyString(), anyString(), anyString(), msgCaptor.capture());

            Officer saved = captor.getValue();
            String mailedOtp = extractOtpFromBody(msgCaptor.getValue());
            assertThat(saved.getOtpCode())
                    .isNotNull()
                    .startsWith("$2")
                    .isNotEqualTo(oldHash);
            assertThat(passwordEncoder.matches(mailedOtp, saved.getOtpCode())).isTrue();
            assertThat(saved.getOtpFailedAttempts()).isZero();
        }
    }

    // ════════════════════════════════════════════════════════════════════════
    // verifyOtp — success
    // ════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("verifyOtp() — success")
    class VerifyOtpSuccess {

        @Test
        @DisplayName("correct code returns session details, clears OTP fields, and resets attempt counter")
        void verifyOtp_correctCode_success() {
            Officer o = activeOfficer();
            o.setDistrict("District A");
            o.setOtpCode(passwordEncoder.encode("234567"));
            o.setOtpExpiresAt(LocalDateTime.now().plusMinutes(4));
            o.setOtpFailedAttempts(2);
            given(officerRepository.findByIdForUpdate(1L)).willReturn(Optional.of(o));
            given(officerRepository.save(any())).willReturn(o);
            given(jwtService.generateOfficerToken(o)).willReturn("officer.otp.jwt");
            given(jwtService.getExpirationSeconds()).willReturn(86400L);

            OtpVerifyResponse response = service.verifyOtp(1L, "234567");

            assertThat(response.isSuccess()).isTrue();
            assertThat(response.getOfficerId()).isEqualTo(1L);
            assertThat(response.getUsername()).isEqualTo("field.officer1");
            assertThat(response.getFullName()).isEqualTo("Field Officer One");
            assertThat(response.getRole()).isEqualTo(OfficerRole.FIELD_OFFICER);
            assertThat(response.getDistrict()).isEqualTo("District A");
            assertThat(response.getToken()).isEqualTo("officer.otp.jwt");
            assertThat(response.getTokenType()).isEqualTo("Bearer");
            assertThat(response.getExpiresIn()).isEqualTo(86400L);

            ArgumentCaptor<Officer> captor = ArgumentCaptor.forClass(Officer.class);
            then(officerRepository).should().save(captor.capture());

            Officer saved = captor.getValue();
            assertThat(saved.getOtpCode()).isNull();
            assertThat(saved.getOtpExpiresAt()).isNull();
            assertThat(saved.getOtpFailedAttempts()).isZero();
            assertThat(saved.getLastOtpVerifiedAt()).isNotNull();
        }

        @Test
        @DisplayName("success response never contains the OTP value")
        void verifyOtp_responseDoesNotExposeOtp() {
            Officer o = activeOfficer();
            o.setOtpCode(passwordEncoder.encode("876543"));
            o.setOtpExpiresAt(LocalDateTime.now().plusMinutes(4));
            given(officerRepository.findByIdForUpdate(1L)).willReturn(Optional.of(o));
            given(officerRepository.save(any())).willReturn(o);

            OtpVerifyResponse response = service.verifyOtp(1L, "876543");

            assertThat(response.getMessage()).doesNotContain("876543");
        }
    }

    // ════════════════════════════════════════════════════════════════════════
    // verifyOtp — failure paths
    // ════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("verifyOtp() — failure")
    class VerifyOtpFailure {

        @Test
        @DisplayName("expired OTP clears stored challenge and returns expiry failure")
        void verifyOtp_expiredCode_fails() {
            Officer o = activeOfficer();
            o.setOtpCode(passwordEncoder.encode("123456"));
            o.setOtpExpiresAt(LocalDateTime.now().minusMinutes(1));
            o.setOtpFailedAttempts(2);
            given(officerRepository.findByIdForUpdate(1L)).willReturn(Optional.of(o));
            given(officerRepository.save(any())).willReturn(o);

            OtpVerifyResponse response = service.verifyOtp(1L, "123456");

            assertThat(response.isSuccess()).isFalse();
            assertThat(response.getMessage()).containsIgnoringCase("expired");
            ArgumentCaptor<Officer> captor = ArgumentCaptor.forClass(Officer.class);
            then(officerRepository).should().save(captor.capture());
            assertThat(captor.getValue().getOtpCode()).isNull();
            assertThat(captor.getValue().getOtpExpiresAt()).isNull();
            assertThat(captor.getValue().getOtpFailedAttempts()).isZero();
        }

        @Test
        @DisplayName("wrong code returns failure and increments failed attempts")
        void verifyOtp_wrongCode_fails() {
            Officer o = activeOfficer();
            o.setOtpCode(passwordEncoder.encode("123456"));
            o.setOtpExpiresAt(LocalDateTime.now().plusMinutes(4));
            given(officerRepository.findByIdForUpdate(1L)).willReturn(Optional.of(o));
            given(officerRepository.save(any())).willReturn(o);

            OtpVerifyResponse response = service.verifyOtp(1L, "999999");

            assertThat(response.isSuccess()).isFalse();
            assertThat(response.getToken()).isNull();
            then(jwtService).shouldHaveNoInteractions();
            ArgumentCaptor<Officer> captor = ArgumentCaptor.forClass(Officer.class);
            then(officerRepository).should().save(captor.capture());
            assertThat(captor.getValue().getOtpFailedAttempts()).isEqualTo(1);
            assertThat(captor.getValue().getOtpCode()).isNotNull();
        }

        @Test
        @DisplayName("reaching maxOtpAttempts invalidates OTP and blocks subsequent valid code")
        void verifyOtp_maxAttempts_invalidatesOtp() {
            Officer o = activeOfficer();
            o.setOtpCode(passwordEncoder.encode("123456"));
            o.setOtpExpiresAt(LocalDateTime.now().plusMinutes(4));
            o.setOtpFailedAttempts(4);
            given(officerRepository.findByIdForUpdate(1L)).willReturn(Optional.of(o));
            given(officerRepository.save(any())).willReturn(o);

            OtpVerifyResponse lockout = service.verifyOtp(1L, "999999");

            assertThat(lockout.isSuccess()).isFalse();
            assertThat(lockout.getMessage()).containsIgnoringCase("maximum");
            assertThat(o.getOtpFailedAttempts()).isEqualTo(5);
            assertThat(o.getOtpCode()).isNull();
            assertThat(o.getOtpExpiresAt()).isNull();

            OtpVerifyResponse retryWithCorrect = service.verifyOtp(1L, "123456");
            assertThat(retryWithCorrect.isSuccess()).isFalse();
        }

        @Test
        @DisplayName("no pending OTP on record returns failure")
        void verifyOtp_noOtpOnRecord_fails() {
            Officer o = activeOfficer();
            o.setOtpCode(null);
            given(officerRepository.findByIdForUpdate(1L)).willReturn(Optional.of(o));

            OtpVerifyResponse response = service.verifyOtp(1L, "123456");

            assertThat(response.isSuccess()).isFalse();
            then(officerRepository).should(never()).save(any());
        }

        @Test
        @DisplayName("unknown officer id returns failure")
        void verifyOtp_unknownId_fails() {
            given(officerRepository.findByIdForUpdate(999L)).willReturn(Optional.empty());

            OtpVerifyResponse response = service.verifyOtp(999L, "123456");

            assertThat(response.isSuccess()).isFalse();
        }

        @Test
        @DisplayName("inactive officer returns failure")
        void verifyOtp_inactiveOfficer_fails() {
            Officer o = activeOfficer();
            o.setActive(false);
            given(officerRepository.findByIdForUpdate(1L)).willReturn(Optional.of(o));

            OtpVerifyResponse response = service.verifyOtp(1L, "123456");

            assertThat(response.isSuccess()).isFalse();
        }
    }

    // ════════════════════════════════════════════════════════════════════════
    // resendOtp
    // ════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("resendOtp()")
    class ResendOtp {

        @Test
        @DisplayName("generates a fresh hashed OTP and resets failed attempts when active session exists")
        void resendOtp_success_freshOtpIssued() {
            Officer o = activeOfficer();
            o.setOtpCode(passwordEncoder.encode("111111"));
            o.setOtpExpiresAt(LocalDateTime.now().plusMinutes(2));
            o.setOtpFailedAttempts(3);
            given(officerRepository.findByIdForUpdate(1L)).willReturn(Optional.of(o));
            given(officerRepository.save(any())).willReturn(o);

            OtpVerifyResponse response = service.resendOtp(1L);

            assertThat(response.isSuccess()).isTrue();

            ArgumentCaptor<Officer> captor = ArgumentCaptor.forClass(Officer.class);
            then(officerRepository).should().save(captor.capture());

            ArgumentCaptor<String> msgCaptor = ArgumentCaptor.forClass(String.class);
            then(emailDeliveryService).should().send(anyString(), anyString(), anyString(), msgCaptor.capture());

            Officer saved = captor.getValue();
            String mailedOtp = extractOtpFromBody(msgCaptor.getValue());
            assertThat(saved.getOtpCode())
                    .isNotNull()
                    .startsWith("$2")
                    .doesNotMatch("\\d{6}");
            assertThat(passwordEncoder.matches(mailedOtp, saved.getOtpCode())).isTrue();
            assertThat(saved.getOtpFailedAttempts()).isZero();
        }

        @Test
        @DisplayName("resend invalidates previous OTP (old code fails verification)")
        void resendOtp_invalidatesPreviousOtp() {
            Officer o = activeOfficer();
            o.setOtpCode(passwordEncoder.encode("777777"));
            o.setOtpExpiresAt(LocalDateTime.now().plusMinutes(3));
            given(officerRepository.findByIdForUpdate(1L)).willReturn(Optional.of(o));
            given(officerRepository.save(any())).willAnswer(inv -> inv.getArgument(0));

            service.resendOtp(1L);

            assertThat(passwordEncoder.matches("777777", o.getOtpCode())).isFalse();
            OtpVerifyResponse oldVerify = service.verifyOtp(1L, "777777");
            assertThat(oldVerify.isSuccess()).isFalse();
        }

        @Test
        @DisplayName("SMTP failure on resend returns failure response without throwing")
        void resendOtp_smtpFailure_returnsFailure() {
            Officer o = activeOfficer();
            o.setOtpCode(passwordEncoder.encode("123456"));
            o.setOtpExpiresAt(LocalDateTime.now().plusMinutes(3));
            given(officerRepository.findByIdForUpdate(1L)).willReturn(Optional.of(o));
            given(officerRepository.save(any())).willReturn(o);
            willThrow(new MailSendException("SMTP auth failed"))
                    .given(emailDeliveryService).send(anyString(), anyString(), anyString(), anyString());

            OtpVerifyResponse response = service.resendOtp(1L);

            assertThat(response.isSuccess()).isFalse();
            assertThat(response.getMessage()).containsIgnoringCase("could not send");
        }

        @Test
        @DisplayName("unknown officer id blocks resend")
        void resendOtp_unknownId_blocked() {
            given(officerRepository.findByIdForUpdate(99L)).willReturn(Optional.empty());

            OtpVerifyResponse response = service.resendOtp(99L);

            assertThat(response.isSuccess()).isFalse();
            then(officerRepository).should(never()).save(any());
        }

        @Test
        @DisplayName("officer without email blocks resend")
        void resendOtp_noEmail_blocked() {
            Officer o = activeOfficer();
            o.setEmail(null);
            given(officerRepository.findByIdForUpdate(1L)).willReturn(Optional.of(o));

            OtpVerifyResponse response = service.resendOtp(1L);

            assertThat(response.isSuccess()).isFalse();
            then(officerRepository).should(never()).save(any());
            then(emailDeliveryService).shouldHaveNoInteractions();
        }

        // ── Cooldown-specific tests ───────────────────────────────────────────

        @Test
        @DisplayName("resend blocked when OTP was issued within the last 60 seconds")
        void resendOtp_cooldownActive_blocked() {
            Officer o = activeOfficer();
            // OTP issued ~10 s ago: expiresAt = now + 5min, so issuedAt = now - 10s (within cooldown)
            o.setOtpCode(passwordEncoder.encode("123456"));
            o.setOtpExpiresAt(LocalDateTime.now().plusMinutes(5).minusSeconds(10));
            given(officerRepository.findByIdForUpdate(1L)).willReturn(Optional.of(o));

            OtpVerifyResponse response = service.resendOtp(1L);

            assertThat(response.isSuccess()).isFalse();
            assertThat(response.getMessage()).containsIgnoringCase("please wait");
            assertThat(response.getMessage()).containsIgnoringCase("second");
            // Must not generate or send a new OTP
            then(officerRepository).should(never()).save(any());
            then(emailDeliveryService).shouldHaveNoInteractions();
        }

        @Test
        @DisplayName("resend blocked response contains the remaining seconds (> 0)")
        void resendOtp_cooldownActive_remainingSecondsInMessage() {
            Officer o = activeOfficer();
            // OTP issued 5 s ago → 55 s remaining
            o.setOtpCode(passwordEncoder.encode("234567"));
            o.setOtpExpiresAt(LocalDateTime.now().plusMinutes(5).minusSeconds(5));
            given(officerRepository.findByIdForUpdate(1L)).willReturn(Optional.of(o));

            OtpVerifyResponse response = service.resendOtp(1L);

            assertThat(response.isSuccess()).isFalse();
            // Message must contain a positive number (remaining seconds)
            assertThat(response.getMessage()).matches(".*\\b[1-9]\\d*\\b.*second.*");
        }

        @Test
        @DisplayName("resend allowed when OTP was issued more than 60 seconds ago")
        void resendOtp_cooldownElapsed_allowed() {
            Officer o = activeOfficer();
            // OTP issued 90 s ago: expiresAt = now + 5min - 90s → issuedAt = now - 90s (past cooldown)
            o.setOtpCode(passwordEncoder.encode("111111"));
            o.setOtpExpiresAt(LocalDateTime.now().plusMinutes(5).minusSeconds(90));
            given(officerRepository.findByIdForUpdate(1L)).willReturn(Optional.of(o));
            given(officerRepository.save(any())).willReturn(o);

            OtpVerifyResponse response = service.resendOtp(1L);

            assertThat(response.isSuccess()).isTrue();
            then(officerRepository).should().save(any());
            then(emailDeliveryService).should().send(anyString(), anyString(), anyString(), anyString());
        }

        @Test
        @DisplayName("resend rejected when no active verification session exists")
        void resendOtp_noExistingOtp_rejected() {
            Officer o = activeOfficer();
            o.setOtpCode(null);
            o.setOtpExpiresAt(null);
            given(officerRepository.findByIdForUpdate(1L)).willReturn(Optional.of(o));

            OtpVerifyResponse response = service.resendOtp(1L);

            assertThat(response.isSuccess()).isFalse();
            assertThat(response.getMessage()).containsIgnoringCase("active verification session");
            then(officerRepository).should(never()).save(any());
            then(emailDeliveryService).shouldHaveNoInteractions();
        }

        @Test
        @DisplayName("resend clears expired challenge and rejects resend")
        void resendOtp_expiredOtp_clearsAndRejects() {
            Officer o = activeOfficer();
            o.setOtpCode(passwordEncoder.encode("123456"));
            o.setOtpExpiresAt(LocalDateTime.now().minusMinutes(1));
            o.setOtpFailedAttempts(2);
            given(officerRepository.findByIdForUpdate(1L)).willReturn(Optional.of(o));
            given(officerRepository.save(any())).willReturn(o);

            OtpVerifyResponse response = service.resendOtp(1L);

            assertThat(response.isSuccess()).isFalse();
            assertThat(response.getMessage()).containsIgnoringCase("expired");
            ArgumentCaptor<Officer> captor = ArgumentCaptor.forClass(Officer.class);
            then(officerRepository).should().save(captor.capture());
            assertThat(captor.getValue().getOtpCode()).isNull();
            assertThat(captor.getValue().getOtpExpiresAt()).isNull();
            assertThat(captor.getValue().getOtpFailedAttempts()).isZero();
            then(emailDeliveryService).shouldHaveNoInteractions();
        }
    }
}
