package com.dsgp.authentication.controller;

import com.dsgp.GovernmentSchemeApplication;
import com.dsgp.authentication.dto.ForgotPasswordRequest;
import com.dsgp.authentication.dto.LoginRequest;
import com.dsgp.authentication.dto.LoginResponse;
import com.dsgp.authentication.dto.OfficerLoginRequest;
import com.dsgp.authentication.dto.OfficerLoginResponse;
import com.dsgp.authentication.dto.OfficerOtpVerifyRequest;
import com.dsgp.authentication.dto.OtpVerifyRequest;
import com.dsgp.authentication.dto.OtpVerifyResponse;
import com.dsgp.authentication.dto.ResetPasswordRequest;
import com.dsgp.authentication.entity.OfficerRole;
import com.dsgp.authentication.security.JwtService;
import com.dsgp.authentication.service.AuthService;
import com.dsgp.authentication.service.EmailOtpService;
import com.dsgp.authentication.service.OfficerOtpService;
import com.dsgp.authentication.service.PasswordResetService;
import com.dsgp.beneficiary.security.SecurityConfig;
import com.dsgp.config.ApiErrorResponse;
import com.dsgp.config.GlobalExceptionHandler;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = AuthController.class)
@Import({SecurityConfig.class, GlobalExceptionHandler.class, ApiErrorResponse.class})
@ContextConfiguration(classes = {GovernmentSchemeApplication.class, AuthController.class,
        SecurityConfig.class, GlobalExceptionHandler.class, ApiErrorResponse.class})
@ActiveProfiles("test")
@WithMockUser
@DisplayName("AuthController")
class AuthControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private AuthService authService;

    @MockBean
    private EmailOtpService emailOtpService;

    @MockBean
    private OfficerOtpService officerOtpService;

    @MockBean
    private PasswordResetService passwordResetService;

    @MockBean
    private JwtService jwtService;

    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        objectMapper.findAndRegisterModules();
    }

    @Nested
    @DisplayName("POST /auth/login")
    class BeneficiaryLogin {

        @Test
        @DisplayName("returns 400 when email is blank")
        void login_blankEmail_returns400() throws Exception {
            LoginRequest req = new LoginRequest();
            req.setEmail("   ");
            req.setPassword("secret");

            mockMvc.perform(post("/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value("Validation failed"))
                    .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("email")));

            then(authService).should(never()).login(any());
        }

        @Test
        @DisplayName("returns 400 when email format is invalid")
        void login_invalidEmail_returns400() throws Exception {
            LoginRequest req = new LoginRequest();
            req.setEmail("not-an-email");
            req.setPassword("secret");

            mockMvc.perform(post("/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value("Validation failed"))
                    .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("email")));

            then(authService).should(never()).login(any());
        }

        @Test
        @DisplayName("returns 400 when password is blank")
        void login_blankPassword_returns400() throws Exception {
            LoginRequest req = new LoginRequest();
            req.setEmail("beneficiary@example.com");
            req.setPassword("");

            mockMvc.perform(post("/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value("Validation failed"))
                    .andExpect(jsonPath("$.fieldErrors[*].field", hasItem("password")));

            then(authService).should(never()).login(any());
        }

        @Test
        @DisplayName("returns 200 when valid request authenticates")
        void login_validRequest_returns200() throws Exception {
            LoginRequest req = new LoginRequest();
            req.setEmail("beneficiary@example.com");
            req.setPassword("ValidPass1!");
            given(authService.login(any(LoginRequest.class)))
                    .willReturn(new LoginResponse(true, "Login successful.", 12, "Beneficiary", false, "beneficiary@example.com"));

            mockMvc.perform(post("/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true))
                    .andExpect(jsonPath("$.beneficiaryId").value(12));
        }
    }

    @Nested
    @DisplayName("POST /auth/officer-login and POST /auth/officer-verify-otp")
    class OfficerTwoStepLogin {

        @Test
        @DisplayName("Step 1 does not disclose username, fullName, role, or district when OTP is required")
        void officerLogin_otpRequired_doesNotExposeIdentityFields() throws Exception {
            OfficerLoginRequest req = new OfficerLoginRequest("officer@district.gov.in", "Pass!123");
            OfficerLoginResponse step1 = new OfficerLoginResponse(
                    true,
                    "A 6-digit verification code has been sent to your registered email.",
                    5L,
                    null,
                    null,
                    null,
                    null,
                    true
            );
            given(authService.officerLogin(any(OfficerLoginRequest.class))).willReturn(step1);

            mockMvc.perform(post("/auth/officer-login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true))
                    .andExpect(jsonPath("$.otpRequired").value(true))
                    .andExpect(jsonPath("$.officerId").value(5))
                    .andExpect(jsonPath("$.username").value(nullValue()))
                    .andExpect(jsonPath("$.fullName").value(nullValue()))
                    .andExpect(jsonPath("$.role").value(nullValue()))
                    .andExpect(jsonPath("$.district").value(nullValue()));
        }

        @Test
        @DisplayName("Step 2 returns officer session details only after successful OTP verification")
        void officerVerifyOtp_success_returnsSessionDetails() throws Exception {
            OfficerOtpVerifyRequest req = new OfficerOtpVerifyRequest();
            req.setOfficerId(5L);
            req.setOtp("123456");

            OtpVerifyResponse step2 = new OtpVerifyResponse(
                    true,
                    "OTP verified. Login successful.",
                    5L,
                    "field.officer1",
                    "Field Officer One",
                    OfficerRole.FIELD_OFFICER,
                    "Central District",
                    "jwt.officer.token",
                    "Bearer",
                    86400L
            );
            given(officerOtpService.verifyOtp(5L, "123456")).willReturn(step2);

            mockMvc.perform(post("/auth/officer-verify-otp")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true))
                    .andExpect(jsonPath("$.officerId").value(5))
                    .andExpect(jsonPath("$.username").value("field.officer1"))
                    .andExpect(jsonPath("$.fullName").value("Field Officer One"))
                    .andExpect(jsonPath("$.role").value("FIELD_OFFICER"))
                    .andExpect(jsonPath("$.district").value("Central District"))
                    .andExpect(jsonPath("$.token").value("jwt.officer.token"))
                    .andExpect(jsonPath("$.tokenType").value("Bearer"))
                    .andExpect(jsonPath("$.expiresIn").value(86400));
        }

        @Test
        @DisplayName("Step 1 omits JWT fields when OTP is required")
        void officerLogin_otpRequired_doesNotReturnToken() throws Exception {
            OfficerLoginRequest req = new OfficerLoginRequest("officer@district.gov.in", "Pass!123");
            OfficerLoginResponse step1 = new OfficerLoginResponse(
                    true,
                    "A 6-digit verification code has been sent to your registered email.",
                    5L,
                    null,
                    null,
                    null,
                    null,
                    true
            );
            given(authService.officerLogin(any(OfficerLoginRequest.class))).willReturn(step1);

            mockMvc.perform(post("/auth/officer-login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.otpRequired").value(true))
                    .andExpect(jsonPath("$.token").doesNotExist())
                    .andExpect(jsonPath("$.tokenType").doesNotExist())
                    .andExpect(jsonPath("$.expiresIn").doesNotExist());
        }

        @Test
        @DisplayName("Beneficiary verify-login-otp returns Bearer JWT on success while verify-email does not")
        void beneficiaryOtpEndpoints_tokenContract() throws Exception {
            OtpVerifyRequest req = new OtpVerifyRequest();
            req.setEmail("beneficiary@example.com");
            req.setOtp("123456");

            given(emailOtpService.verifyLoginOtp("beneficiary@example.com", "123456"))
                    .willReturn(OtpVerifyResponse.withBeneficiaryToken(
                            "Login verified successfully.",
                            "jwt.beneficiary.token",
                            86400L
                    ));
            given(emailOtpService.verifyOtp("beneficiary@example.com", "123456"))
                    .willReturn(new OtpVerifyResponse(true, "Email verified successfully! You can now log in."));

            mockMvc.perform(post("/auth/verify-login-otp")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true))
                    .andExpect(jsonPath("$.token").value("jwt.beneficiary.token"))
                    .andExpect(jsonPath("$.tokenType").value("Bearer"))
                    .andExpect(jsonPath("$.expiresIn").value(86400));

            mockMvc.perform(post("/auth/verify-email")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true))
                    .andExpect(jsonPath("$.token").doesNotExist());
        }

        @Test
        @DisplayName("Step 2 returns 400 and omits session details when OTP verification fails")
        void officerVerifyOtp_failure_returns400WithoutSessionDetails() throws Exception {
            OfficerOtpVerifyRequest req = new OfficerOtpVerifyRequest();
            req.setOfficerId(5L);
            req.setOtp("999999");

            given(officerOtpService.verifyOtp(5L, "999999"))
                    .willReturn(new OtpVerifyResponse(false, "Invalid verification code. Please try again."));

            mockMvc.perform(post("/auth/officer-verify-otp")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.username").doesNotExist())
                    .andExpect(jsonPath("$.role").doesNotExist())
                    .andExpect(jsonPath("$.officerId").doesNotExist());
        }
    }

    @Nested
    @DisplayName("POST /auth/forgot-password & /auth/reset-password")
    class PasswordResetEndpoints {

        @Test
        @DisplayName("POST /auth/forgot-password returns 200 generic message for valid email")
        void forgotPassword_validEmail_returns200GenericMessage() throws Exception {
            ForgotPasswordRequest req = new ForgotPasswordRequest();
            req.setEmail("beneficiary@example.com");

            given(passwordResetService.requestPasswordReset("beneficiary@example.com"))
                    .willReturn(new OtpVerifyResponse(
                            true,
                            "If an account exists for that email, a password reset code has been sent."
                    ));

            mockMvc.perform(post("/auth/forgot-password")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true))
                    .andExpect(jsonPath("$.message")
                            .value("If an account exists for that email, a password reset code has been sent."));
        }

        @Test
        @DisplayName("POST /auth/forgot-password rejects invalid email with 400")
        void forgotPassword_invalidEmail_returns400() throws Exception {
            ForgotPasswordRequest req = new ForgotPasswordRequest();
            req.setEmail("not-an-email");

            mockMvc.perform(post("/auth/forgot-password")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isBadRequest());

            then(passwordResetService).should(never()).requestPasswordReset(any());
        }

        @Test
        @DisplayName("POST /auth/reset-password returns 200 on valid reset")
        void resetPassword_validRequest_returns200() throws Exception {
            ResetPasswordRequest req = new ResetPasswordRequest();
            req.setEmail("beneficiary@example.com");
            req.setOtp("482913");
            req.setNewPassword("NewPass@456");

            given(passwordResetService.resetPassword("beneficiary@example.com", "482913", "NewPass@456"))
                    .willReturn(new OtpVerifyResponse(true, "Password has been reset successfully. Please log in."));

            mockMvc.perform(post("/auth/reset-password")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true))
                    .andExpect(jsonPath("$.token").doesNotExist());
        }

        @Test
        @DisplayName("POST /auth/reset-password returns 400 when service rejects OTP")
        void resetPassword_rejectedOtp_returns400() throws Exception {
            ResetPasswordRequest req = new ResetPasswordRequest();
            req.setEmail("beneficiary@example.com");
            req.setOtp("000000");
            req.setNewPassword("NewPass@456");

            given(passwordResetService.resetPassword("beneficiary@example.com", "000000", "NewPass@456"))
                    .willReturn(new OtpVerifyResponse(false, "Invalid or expired password reset code."));

            mockMvc.perform(post("/auth/reset-password")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.success").value(false));
        }

        @Test
        @DisplayName("POST /auth/reset-password rejects malformed OTP or short password with 400 without calling service")
        void resetPassword_invalidPayload_returns400() throws Exception {
            ResetPasswordRequest req = new ResetPasswordRequest();
            req.setEmail("beneficiary@example.com");
            req.setOtp("12ab");
            req.setNewPassword("short");

            mockMvc.perform(post("/auth/reset-password")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isBadRequest());

            then(passwordResetService).should(never()).resetPassword(any(), any(), any());
        }
    }
}
