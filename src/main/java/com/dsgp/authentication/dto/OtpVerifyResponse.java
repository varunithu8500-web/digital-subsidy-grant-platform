package com.dsgp.authentication.dto;

import com.dsgp.authentication.entity.OfficerRole;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Data;

/**
 * Response body for OTP verification and resend endpoints.
 *
 * <p>On successful officer OTP verification, session fields
 * ({@code officerId}, {@code username}, {@code fullName}, {@code role},
 * {@code district}) are populated so identity details are returned only after
 * second-factor authentication succeeds.
 */
@Data
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class OtpVerifyResponse {

    /** {@code true} if the operation succeeded; {@code false} otherwise. */
    private boolean success;

    /** Human-readable status message — safe to display in the UI. */
    private String message;

    private Long officerId;
    private String username;
    private String fullName;
    private OfficerRole role;
    private String district;
    private String token;
    private String tokenType;
    private Long expiresIn;

    public OtpVerifyResponse(boolean success, String message) {
        this.success = success;
        this.message = message;
    }

    public OtpVerifyResponse(
            boolean success,
            String message,
            Long officerId,
            String username,
            String fullName,
            OfficerRole role,
            String district) {
        this(success, message, officerId, username, fullName, role, district, null, null, null);
    }

    public static OtpVerifyResponse withBeneficiaryToken(
            String message,
            String token,
            long expiresInSeconds) {
        return new OtpVerifyResponse(
                true,
                message,
                null,
                null,
                null,
                null,
                null,
                token,
                "Bearer",
                expiresInSeconds
        );
    }
}
