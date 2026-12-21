package com.dsgp.verification.dto;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * Non-PII public response DTO returned by {@code GET /api/v1/public/tracking/{reference}}.
 *
 * <p>Deliberately excludes internal primary keys, beneficiary identity/contact details,
 * financial amounts, eligibility scores, documents, officer usernames, audit history,
 * and internal verification remarks.
 */
@Data
@Builder
public class PublicTrackingResponse {

    /** Opaque, non-guessable tracking reference. */
    private String trackingReference;

    /** Human-readable scheme name. */
    private String schemeName;

    /** Current workflow status (e.g. PENDING, UNDER_REVIEW, APPROVED, REJECTED). */
    private String applicationStatus;

    /** High-level beneficiary-safe workflow stage. */
    private String currentStage;

    /** Static, beneficiary-safe status message (never raw officer remarks). */
    private String statusMessage;

    /** True when the beneficiary must correct and resubmit the application. */
    private boolean correctionRequired;

    /** Timestamp when the application was submitted. */
    private LocalDateTime submittedAt;

    /** Timestamp of the latest recorded status update, or submission date if none. */
    private LocalDateTime lastUpdatedAt;
}
