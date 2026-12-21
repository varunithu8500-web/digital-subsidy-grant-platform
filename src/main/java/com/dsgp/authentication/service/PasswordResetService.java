package com.dsgp.authentication.service;

import com.dsgp.authentication.dto.OtpVerifyResponse;

/**
 * Beneficiary password-reset workflow using BCrypt-hashed single-use OTPs.
 */
public interface PasswordResetService {

    /**
     * Initiates a password reset for the given email. Always returns a generic
     * response to prevent account enumeration.
     */
    OtpVerifyResponse requestPasswordReset(String email);

    /**
     * Verifies the reset OTP, updates the beneficiary's BCrypt password,
     * increments {@code tokenVersion} to immediately revoke existing JWTs,
     * and clears {@code lastOtpVerifiedAt} and any pending login OTP.
     */
    OtpVerifyResponse resetPassword(String email, String otp, String newPassword);
}
