package com.dsgp.authentication.service;

import com.dsgp.authentication.dto.OtpVerifyResponse;
import com.dsgp.authentication.entity.PasswordResetToken;
import com.dsgp.authentication.repository.PasswordResetTokenRepository;
import com.dsgp.beneficiary.entity.Beneficiary;
import com.dsgp.beneficiary.repository.BeneficiaryRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Secure OTP-based password reset for beneficiaries.
 *
 * <p>Security properties:
 * <ul>
 *   <li>Generic response on reset requests prevents account enumeration.</li>
 *   <li>6-digit {@link SecureRandom} OTP stored strictly as a BCrypt hash.</li>
 *   <li>Configurable expiry, 5-attempt lockout, and 60s resend cooldown.</li>
 *   <li>Pessimistic row lock prevents concurrent attempt-limit bypass.</li>
 *   <li>Successful reset increments {@code tokenVersion} to immediately revoke
 *       all previously issued beneficiary JWTs, and clears {@code lastOtpVerifiedAt}
 *       plus any pending login OTP.</li>
 *   <li>Raw OTPs, passwords, hashes, and JWTs are never logged.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PasswordResetServiceImpl implements PasswordResetService {

    public static final String GENERIC_REQUEST_MESSAGE =
            "If an account exists for that email, a password reset code has been sent.";

    private static final String INVALID_OR_EXPIRED_MESSAGE =
            "Invalid or expired password reset code.";

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final BeneficiaryRepository beneficiaryRepository;
    private final PasswordResetTokenRepository tokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final JavaMailSender mailSender;

    @Value("${app.otp.from-address:no-reply@dsgp.gov.in}")
    private String fromAddress = "no-reply@dsgp.gov.in";

    @Value("${app.otp.expiry-minutes:10}")
    private int expiryMinutes = 10;

    @Value("${app.otp.resend-cooldown-seconds:60}")
    private int resendCooldownSeconds = 60;

    @Value("${app.otp.max-attempts:5}")
    private int maxAttempts = 5;

    @Override
    @Transactional
    public OtpVerifyResponse requestPasswordReset(String email) {
        if (email == null || email.isBlank()) {
            return new OtpVerifyResponse(true, GENERIC_REQUEST_MESSAGE);
        }

        String normalizedEmail = email.trim();
        Beneficiary beneficiary = beneficiaryRepository
                .findFirstByEmailOrderByIdAsc(normalizedEmail)
                .orElse(null);

        if (beneficiary == null || !beneficiary.isEmailVerified()) {
            // Return identical generic response to prevent account enumeration.
            return new OtpVerifyResponse(true, GENERIC_REQUEST_MESSAGE);
        }

        // Enforce per-account resend cooldown silently (no enumeration leak).
        PasswordResetToken latest = tokenRepository
                .findTopByBeneficiaryIdOrderByCreatedAtDesc(beneficiary.getId())
                .orElse(null);

        if (latest != null && latest.getCreatedAt() != null
                && LocalDateTime.now().isBefore(latest.getCreatedAt().plusSeconds(resendCooldownSeconds))) {
            log.warn(
                    "Password reset request suppressed by cooldown for email {}",
                    maskEmail(normalizedEmail)
            );
            return new OtpVerifyResponse(true, GENERIC_REQUEST_MESSAGE);
        }

        // Invalidate any prior unused reset tokens for this beneficiary.
        List<PasswordResetToken> activeTokens =
                tokenRepository.findByBeneficiaryIdAndUsedFalse(beneficiary.getId());
        for (PasswordResetToken active : activeTokens) {
            active.setUsed(true);
            tokenRepository.save(active);
        }

        String otp = generateOtp();
        PasswordResetToken newToken = PasswordResetToken.builder()
                .beneficiaryId(beneficiary.getId())
                .otpHash(passwordEncoder.encode(otp))
                .expiresAt(LocalDateTime.now().plusMinutes(expiryMinutes))
                .failedAttempts(0)
                .used(false)
                .createdAt(LocalDateTime.now())
                .build();
        tokenRepository.save(newToken);

        try {
            dispatchResetEmail(beneficiary.getEmail(), beneficiary.getFullName(), otp);
            log.info(
                    "Password reset code issued for beneficiary email {} (expires in {} min)",
                    maskEmail(normalizedEmail),
                    expiryMinutes
            );
        } catch (MailException ex) {
            // Never expose SMTP failures or account existence to unauthenticated callers.
            log.error(
                    "Failed to send password reset email to {}: {}",
                    maskEmail(normalizedEmail),
                    ex.getMessage()
            );
        }

        return new OtpVerifyResponse(true, GENERIC_REQUEST_MESSAGE);
    }

    @Override
    @Transactional
    public OtpVerifyResponse resetPassword(String email, String otp, String newPassword) {
        if (email == null || email.isBlank() || otp == null || otp.isBlank()
                || newPassword == null || newPassword.length() < 8 || newPassword.length() > 72) {
            return new OtpVerifyResponse(false, INVALID_OR_EXPIRED_MESSAGE);
        }

        String normalizedEmail = email.trim();
        Beneficiary beneficiary = beneficiaryRepository
                .findFirstByEmailOrderByIdAsc(normalizedEmail)
                .orElse(null);

        if (beneficiary == null || !beneficiary.isEmailVerified()) {
            return new OtpVerifyResponse(false, INVALID_OR_EXPIRED_MESSAGE);
        }

        PasswordResetToken token = tokenRepository
                .findTopByBeneficiaryIdAndUsedFalseOrderByCreatedAtDesc(beneficiary.getId())
                .orElse(null);

        if (token == null) {
            return new OtpVerifyResponse(false, INVALID_OR_EXPIRED_MESSAGE);
        }

        if (LocalDateTime.now().isAfter(token.getExpiresAt())) {
            token.setUsed(true);
            tokenRepository.save(token);
            log.warn("Expired password reset code submitted for email {}", maskEmail(normalizedEmail));
            return new OtpVerifyResponse(false, "The reset code has expired. Please request a new one.");
        }

        if (token.getFailedAttempts() >= maxAttempts) {
            token.setUsed(true);
            tokenRepository.save(token);
            return new OtpVerifyResponse(
                    false,
                    "Maximum reset attempts exceeded. Please request a new code."
            );
        }

        if (!passwordEncoder.matches(otp, token.getOtpHash())) {
            int attempts = token.getFailedAttempts() + 1;
            token.setFailedAttempts(attempts);

            if (attempts >= maxAttempts) {
                token.setUsed(true);
                tokenRepository.save(token);
                log.warn(
                        "Password reset code invalidated after {} failed attempts for email {}",
                        attempts,
                        maskEmail(normalizedEmail)
                );
                return new OtpVerifyResponse(
                        false,
                        "Maximum reset attempts exceeded. Please request a new code."
                );
            }

            tokenRepository.save(token);
            log.warn(
                    "Incorrect password reset code for email {} (attempt {}/{})",
                    maskEmail(normalizedEmail),
                    attempts,
                    maxAttempts
            );
            return new OtpVerifyResponse(false, INVALID_OR_EXPIRED_MESSAGE);
        }

        // Atomic success: mark token(s) used, update BCrypt password, revoke JWTs, clear OTP trust.
        token.setUsed(true);
        tokenRepository.save(token);

        List<PasswordResetToken> remaining =
                tokenRepository.findByBeneficiaryIdAndUsedFalse(beneficiary.getId());
        for (PasswordResetToken other : remaining) {
            other.setUsed(true);
            tokenRepository.save(other);
        }

        beneficiary.setPassword(passwordEncoder.encode(newPassword));
        beneficiary.setTokenVersion(beneficiary.getTokenVersion() + 1);
        beneficiary.setLastOtpVerifiedAt(null);
        beneficiary.setLoginOtpCode(null);
        beneficiary.setLoginOtpExpiresAt(null);
        beneficiary.setLoginOtpFailedAttempts(0);
        beneficiaryRepository.save(beneficiary);

        log.info(
                "Password reset completed and existing JWTs revoked for email {}",
                maskEmail(normalizedEmail)
        );

        return new OtpVerifyResponse(true, "Password has been reset successfully. Please log in.");
    }

    private String generateOtp() {
        return String.format("%06d", SECURE_RANDOM.nextInt(1_000_000));
    }

    private void dispatchResetEmail(String toEmail, String fullName, String otp) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(fromAddress);
        message.setTo(toEmail);
        message.setSubject("DSGP - Your Password Reset Code");
        message.setText(String.format(
                "Dear %s,%n%n" +
                "We received a request to reset the password for your DSGP account.%n%n" +
                "Your password reset code is:%n%n" +
                "    %s%n%n" +
                "This code is valid for %d minutes.%n%n" +
                "If you did not request a password reset, please ignore this email.%n%n" +
                "-- DSGP Support Team",
                fullName != null ? fullName : "Beneficiary",
                otp,
                expiryMinutes
        ));
        mailSender.send(message);
    }

    private String maskEmail(String email) {
        if (email == null || !email.contains("@")) {
            return "***";
        }
        String[] parts = email.split("@", 2);
        String local = parts[0];
        String masked = local.length() <= 2
                ? local.charAt(0) + "***"
                : local.substring(0, 2) + "***";
        return masked + "@" + parts[1];
    }
}
