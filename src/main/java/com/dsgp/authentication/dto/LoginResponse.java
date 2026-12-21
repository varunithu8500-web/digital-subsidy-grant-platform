package com.dsgp.authentication.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Data;

/**
 * Response body for {@code POST /auth/login}.
 *
 * <p>When {@code otpRequired = true} the password check passed and a login OTP
 * has been dispatched to {@code email}. In this case {@code beneficiaryId},
 * {@code name}, and {@code token} are {@code null}.
 *
 * <p>When {@code otpRequired = false} and {@code success = true} (trusted
 * 24-hour OTP window), the response carries the beneficiary's JWT.
 */
@Data
@AllArgsConstructor
public class LoginResponse {

    private boolean success;
    private String message;
    private Integer beneficiaryId;
    private String name;

    /**
     * {@code true} when the caller must proceed to the OTP verification step.
     */
    private boolean otpRequired;

    /**
     * The email address to which the login OTP was sent.
     * Present only when {@code otpRequired = true}.
     */
    private String email;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String token;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String tokenType;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Long expiresIn;

    public LoginResponse(
            boolean success,
            String message,
            Integer beneficiaryId,
            String name,
            boolean otpRequired,
            String email) {
        this(success, message, beneficiaryId, name, otpRequired, email, null, null, null);
    }
}