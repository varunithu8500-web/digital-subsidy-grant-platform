package com.dsgp.authentication.dto;

import com.dsgp.authentication.entity.OfficerRole;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Data;

/**
 * Response returned after the first step of officer login (username + password).
 *
 * <p>When {@code otpRequired = true}, identity fields and JWT fields remain {@code null}
 * until second-factor OTP verification succeeds.
 */
@Data
@AllArgsConstructor
public class OfficerLoginResponse {

    /** {@code true} if username/password authentication succeeded. */
    private boolean success;

    /** Human-readable status message — safe to display in the UI. */
    private String message;

    /**
     * Officer primary key.
     * Present on success so the OTP step can reference it.
     */
    private Long officerId;

    /** Login username — omitted until OTP verification completes. */
    private String username;

    /** Display name — omitted until OTP verification completes. */
    private String fullName;

    /** Officer role — omitted until OTP verification completes. */
    private OfficerRole role;

    /** District — omitted until OTP verification completes (null for Finance Approvers). */
    private String district;

    /**
     * {@code true} when the frontend must collect and submit a 6-digit OTP
     * before granting access to the dashboard.
     */
    private boolean otpRequired;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String token;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String tokenType;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Long expiresIn;

    public OfficerLoginResponse(
            boolean success,
            String message,
            Long officerId,
            String username,
            String fullName,
            OfficerRole role,
            String district,
            boolean otpRequired) {
        this(success, message, officerId, username, fullName, role, district, otpRequired, null, null, null);
    }
}
