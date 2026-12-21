package com.dsgp.authentication.service;

import com.dsgp.authentication.dto.LoginRequest;
import com.dsgp.authentication.dto.LoginResponse;
import com.dsgp.authentication.dto.OfficerLoginRequest;
import com.dsgp.authentication.dto.OfficerLoginResponse;
import com.dsgp.authentication.entity.Officer;
import com.dsgp.authentication.entity.OfficerRole;
import com.dsgp.authentication.repository.OfficerRepository;
import com.dsgp.authentication.security.JwtService;
import com.dsgp.beneficiary.entity.Beneficiary;
import com.dsgp.beneficiary.entity.RegistrationStatus;
import com.dsgp.beneficiary.repository.BeneficiaryRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.*;

/**
 * Unit tests for {@link AuthServiceImpl#login(LoginRequest)}.
 *
 * Covers the two-step beneficiary login flow:
 *  1. Email + password validation (unchanged guard)
 *  2. Verified accounts: login OTP dispatched, otpRequired=true returned; session NOT granted.
 *  3. Legacy accounts (emailVerified=false, otpCode=null) pass through immediately.
 *  4. Newly-registered but unverified accounts remain blocked.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("AuthServiceImpl - beneficiary login")
class AuthServiceImplTest {

    @Mock private BeneficiaryRepository beneficiaryRepository;
    @Mock private OfficerRepository officerRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private OfficerOtpService officerOtpService;
    @Mock private EmailOtpService emailOtpService;
    @Mock private JwtService jwtService;

    @InjectMocks
    private AuthServiceImpl authService;

    // ── Shared builders ───────────────────────────────────────────────────────

    private LoginRequest loginRequest(String email, String password) {
        LoginRequest req = new LoginRequest();
        req.setEmail(email);
        req.setPassword(password);
        return req;
    }

    private Beneficiary verifiedBeneficiary() {
        return Beneficiary.builder()
                .id(10).fullName("Verified User").email("verified@example.com")
                .password("$2a$10$hashed").govId("GOV001").contact("9000000001")
                .age(30).address("1 Main Rd").schemeName("PM-KISAN")
                .registrationStatus(RegistrationStatus.ACTIVE).emailVerified(true).build();
    }

    private Beneficiary legacyBeneficiary() {
        return Beneficiary.builder()
                .id(11).fullName("Legacy User").email("legacy@example.com")
                .password("$2a$10$hashed").govId("GOV002").contact("9000000002")
                .age(40).address("2 Old Rd").schemeName("NSP")
                .registrationStatus(RegistrationStatus.ACTIVE).emailVerified(false).build();
    }

    private Beneficiary unverifiedBeneficiary() {
        Beneficiary b = Beneficiary.builder()
                .id(12).fullName("Unverified User").email("unverified@example.com")
                .password("$2a$10$hashed").govId("GOV003").contact("9000000003")
                .age(25).address("3 New Rd").schemeName("PM-KISAN")
                .registrationStatus(RegistrationStatus.PENDING).emailVerified(false).build();
        b.setOtpCode("999888");
        return b;
    }

    // ════════════════════════════════════════════════════════════════════════
    // Credential validation failures
    // ════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("Credential validation")
    class CredentialValidation {

        @Test
        @DisplayName("returns failure when email is not registered")
        void login_unknownEmail_returnsFailure() {
            given(beneficiaryRepository.findFirstByEmail("nobody@x.com")).willReturn(Optional.empty());

            LoginResponse r = authService.login(loginRequest("nobody@x.com", "pass"));

            assertThat(r.isSuccess()).isFalse();
            assertThat(r.isOtpRequired()).isFalse();
            then(emailOtpService).should(never()).sendLoginOtp(anyString());
        }

        @Test
        @DisplayName("returns failure when password does not match")
        void login_wrongPassword_returnsFailure() {
            Beneficiary b = verifiedBeneficiary();
            given(beneficiaryRepository.findFirstByEmail("verified@example.com")).willReturn(Optional.of(b));
            given(passwordEncoder.matches("wrong", b.getPassword())).willReturn(false);

            LoginResponse r = authService.login(loginRequest("verified@example.com", "wrong"));

            assertThat(r.isSuccess()).isFalse();
            assertThat(r.isOtpRequired()).isFalse();
            then(emailOtpService).should(never()).sendLoginOtp(anyString());
        }

        @Test
        @DisplayName("blocks login when account is registered but email not yet verified")
        void login_unverifiedAccount_blocked() {
            Beneficiary b = unverifiedBeneficiary();
            given(beneficiaryRepository.findFirstByEmail("unverified@example.com")).willReturn(Optional.of(b));
            given(passwordEncoder.matches("pass", b.getPassword())).willReturn(true);

            LoginResponse r = authService.login(loginRequest("unverified@example.com", "pass"));

            assertThat(r.isSuccess()).isFalse();
            assertThat(r.getMessage()).containsIgnoringCase("verify your email");
            assertThat(r.isOtpRequired()).isFalse();
            then(emailOtpService).should(never()).sendLoginOtp(anyString());
        }
    }

    // ════════════════════════════════════════════════════════════════════════
    // Unverified beneficiary accounts (must not bypass email verification)
    // ════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("Unverified beneficiary protection")
    class LegacyLogin {

        @Test
        @DisplayName("blocks login when emailVerified=false even if otpCode is null")
        void login_legacyUnverifiedAccount_blockedWithoutBypass() {
            Beneficiary b = legacyBeneficiary();
            given(beneficiaryRepository.findFirstByEmail("legacy@example.com")).willReturn(Optional.of(b));
            given(passwordEncoder.matches("pass", b.getPassword())).willReturn(true);

            LoginResponse r = authService.login(loginRequest("legacy@example.com", "pass"));

            assertThat(r.isSuccess()).isFalse();
            assertThat(r.isOtpRequired()).isFalse();
            assertThat(r.getBeneficiaryId()).isNull();
            assertThat(r.getName()).isNull();
            assertThat(r.getMessage()).containsIgnoringCase("verify your email");
            then(emailOtpService).should(never()).sendLoginOtp(anyString());
        }
    }

    // ════════════════════════════════════════════════════════════════════════
    // Two-step login - verified accounts
    // ════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("Two-step login (verified accounts)")
    class TwoStepLogin {

        @Test
        @DisplayName("dispatches login OTP and returns otpRequired=true for verified accounts")
        void login_verifiedAccount_dispatchesOtpAndReturnsOtpRequired() {
            Beneficiary b = verifiedBeneficiary();
            given(beneficiaryRepository.findFirstByEmail("verified@example.com")).willReturn(Optional.of(b));
            given(passwordEncoder.matches("pass", b.getPassword())).willReturn(true);
            willDoNothing().given(emailOtpService).sendLoginOtp("verified@example.com");

            LoginResponse r = authService.login(loginRequest("verified@example.com", "pass"));

            assertThat(r.isSuccess()).isTrue();
            assertThat(r.isOtpRequired()).isTrue();
            assertThat(r.getEmail()).isEqualTo("verified@example.com");
            // Session NOT granted yet - beneficiaryId and name must be null
            assertThat(r.getBeneficiaryId()).isNull();
            assertThat(r.getName()).isNull();
            assertThat(r.getToken()).isNull();
            then(emailOtpService).should().sendLoginOtp("verified@example.com");
            then(jwtService).shouldHaveNoInteractions();
        }

        @Test
        @DisplayName("returns failure when OTP dispatch throws (e.g. SMTP down)")
        void login_otpSendFails_returnsFailure() {
            Beneficiary b = verifiedBeneficiary();
            given(beneficiaryRepository.findFirstByEmail("verified@example.com")).willReturn(Optional.of(b));
            given(passwordEncoder.matches("pass", b.getPassword())).willReturn(true);
            willThrow(new IllegalStateException("SMTP unavailable"))
                    .given(emailOtpService).sendLoginOtp("verified@example.com");

            LoginResponse r = authService.login(loginRequest("verified@example.com", "pass"));

            assertThat(r.isSuccess()).isFalse();
            assertThat(r.isOtpRequired()).isFalse();
            assertThat(r.getBeneficiaryId()).isNull();
        }

        @Test
        @DisplayName("skips login OTP within 24-hour trust window for verified beneficiary")
        void login_withinTrustWindow_grantsSessionWithoutOtp() {
            Beneficiary b = verifiedBeneficiary();
            b.setLastOtpVerifiedAt(LocalDateTime.now().minusHours(6));
            given(beneficiaryRepository.findFirstByEmail("verified@example.com")).willReturn(Optional.of(b));
            given(passwordEncoder.matches("pass", b.getPassword())).willReturn(true);
            given(jwtService.generateBeneficiaryToken(b)).willReturn("beneficiary.trust.jwt");
            given(jwtService.getExpirationSeconds()).willReturn(86400L);

            LoginResponse r = authService.login(loginRequest("verified@example.com", "pass"));

            assertThat(r.isSuccess()).isTrue();
            assertThat(r.isOtpRequired()).isFalse();
            assertThat(r.getBeneficiaryId()).isEqualTo(10);
            assertThat(r.getName()).isEqualTo("Verified User");
            assertThat(r.getToken()).isEqualTo("beneficiary.trust.jwt");
            assertThat(r.getTokenType()).isEqualTo("Bearer");
            assertThat(r.getExpiresIn()).isEqualTo(86400L);
            then(emailOtpService).should(never()).sendLoginOtp(anyString());
        }
    }

    // ════════════════════════════════════════════════════════════════════════
    // Officer login — identity non-disclosure & 24h trust window
    // ════════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("Officer login security")
    class OfficerLoginSecurity {

        private Officer officerStub(LocalDateTime lastOtpVerifiedAt) {
            return Officer.builder()
                    .id(7L)
                    .username("district.officer1")
                    .password("$2a$10$hashed")
                    .fullName("Anita Desai")
                    .email("anita@dsgp.gov.in")
                    .role(OfficerRole.DISTRICT_OFFICER)
                    .district("Pune")
                    .active(true)
                    .lastOtpVerifiedAt(lastOtpVerifiedAt)
                    .build();
        }

        @Test
        @DisplayName("does not disclose username, fullName, role, or district when OTP is required")
        void officerLogin_otpRequired_hidesIdentityDetails() {
            Officer o = officerStub(null);
            given(officerRepository.findByEmail("anita@dsgp.gov.in")).willReturn(Optional.of(o));
            given(passwordEncoder.matches("secret", o.getPassword())).willReturn(true);
            willDoNothing().given(officerOtpService).sendOtp(7L);

            OfficerLoginResponse r = authService.officerLogin(
                    new OfficerLoginRequest("anita@dsgp.gov.in", "secret")
            );

            assertThat(r.isSuccess()).isTrue();
            assertThat(r.isOtpRequired()).isTrue();
            assertThat(r.getOfficerId()).isEqualTo(7L);
            assertThat(r.getUsername()).isNull();
            assertThat(r.getFullName()).isNull();
            assertThat(r.getRole()).isNull();
            assertThat(r.getDistrict()).isNull();
            assertThat(r.getToken()).isNull();
            then(officerOtpService).should().sendOtp(7L);
            then(jwtService).shouldHaveNoInteractions();
        }

        @Test
        @DisplayName("returns full officer session details when within 24-hour trust window")
        void officerLogin_withinTrustWindow_returnsSessionDetails() {
            Officer o = officerStub(LocalDateTime.now().minusHours(2));
            given(officerRepository.findByEmail("anita@dsgp.gov.in")).willReturn(Optional.of(o));
            given(passwordEncoder.matches("secret", o.getPassword())).willReturn(true);
            given(jwtService.generateOfficerToken(o)).willReturn("officer.trust.jwt");
            given(jwtService.getExpirationSeconds()).willReturn(86400L);

            OfficerLoginResponse r = authService.officerLogin(
                    new OfficerLoginRequest("anita@dsgp.gov.in", "secret")
            );

            assertThat(r.isSuccess()).isTrue();
            assertThat(r.isOtpRequired()).isFalse();
            assertThat(r.getOfficerId()).isEqualTo(7L);
            assertThat(r.getUsername()).isEqualTo("district.officer1");
            assertThat(r.getFullName()).isEqualTo("Anita Desai");
            assertThat(r.getRole()).isEqualTo(OfficerRole.DISTRICT_OFFICER);
            assertThat(r.getDistrict()).isEqualTo("Pune");
            assertThat(r.getToken()).isEqualTo("officer.trust.jwt");
            assertThat(r.getTokenType()).isEqualTo("Bearer");
            assertThat(r.getExpiresIn()).isEqualTo(86400L);
            then(officerOtpService).should(never()).sendOtp(anyLong());
        }
    }
}