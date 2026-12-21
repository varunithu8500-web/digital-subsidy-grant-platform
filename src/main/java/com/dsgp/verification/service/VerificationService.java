package com.dsgp.verification.service;

import com.dsgp.verification.dto.PublicTrackingResponse;
import com.dsgp.verification.dto.VerificationActionRequest;
import com.dsgp.verification.dto.VerificationCriterionResponse;
import com.dsgp.verification.dto.VerificationCriterionUpdateRequest;
import com.dsgp.verification.dto.VerificationStatusResponse;
import com.dsgp.verification.entity.VerificationStage;

import java.util.List;
import java.util.Optional;

/**
 * Service interface for the multi-level verification workflow.
 *
 * <h3>State machine</h3>
 *
 * <pre>
 * Standard path (eligibility score &lt;= 80):
 *   PENDING → UNDER_REVIEW (Field) → ESCALATED (District)
 *           → DISTRICT_APPROVED (Finance) → APPROVED
 *
 * High-score path (eligibility score &gt; 80, routed on submission):
 *   PENDING → DISTRICT_REVIEW (District, Field skipped)
 *           → DISTRICT_APPROVED (Finance) → APPROVED
 *
 * Other possible transitions:
 *   UNDER_REVIEW → REJECTED
 *   UNDER_REVIEW → CORRECTION_REQUIRED
 *   CORRECTION_REQUIRED → UNDER_REVIEW
 *   ESCALATED / DISTRICT_REVIEW → REJECTED
 *   DISTRICT_APPROVED → REJECTED
 * </pre>
 *
 * <p>District and Finance verification are separate stages and are
 * restricted to their respective officer roles.</p>
 */
public interface VerificationService {

    // ─────────────────────────────────────────────────────────────────────
    // General verification
    // ─────────────────────────────────────────────────────────────────────

    /**
     * Starts verification for a PENDING application. The persisted
     * eligibility score decides the route: score &gt; 80 → DISTRICT_REVIEW,
     * otherwise → UNDER_REVIEW (Field Officer required).
     *
     * @param applicationId application primary key
     * @param request officer identifier and optional remarks
     * @return updated verification status
     */
    VerificationStatusResponse startVerification(
            Long applicationId,
            VerificationActionRequest request
    );

    /**
     * Automatically routes a just-submitted application by its persisted
     * eligibility score. Scores &gt; 80 enter DISTRICT_REVIEW; scores
     * &lt;= 80 remain PENDING for the Field Officer workflow. A no-op for
     * applications that are no longer PENDING.
     *
     * @param applicationId application primary key
     * @return current verification status after routing
     */
    VerificationStatusResponse routeAfterSubmission(
            Long applicationId
    );

    /**
     * Retrieves the current application status and verification history.
     *
     * @param applicationId application primary key
     * @return current status and history
     */
    VerificationStatusResponse getStatus(
            Long applicationId
    );

    /**
     * Retrieves a non-PII public tracking summary for the given opaque
     * tracking reference, or {@link Optional#empty()} if no matching
     * application exists.
     */
    Optional<PublicTrackingResponse> getPublicTrackingStatus(
            String trackingReference
    );

    // ─────────────────────────────────────────────────────────────────────
    // Field Officer actions
    // ─────────────────────────────────────────────────────────────────────

    /**
     * Field Officer approval after all Field criteria are verified.
     * <p>UNDER_REVIEW → ESCALATED</p>
     */
    VerificationStatusResponse approveAtField(
            Long applicationId,
            VerificationActionRequest request
    );

    /**
     * Field Officer rejects the application (remarks mandatory).
     * <p>UNDER_REVIEW → REJECTED</p>
     */
    VerificationStatusResponse rejectAtField(
            Long applicationId,
            VerificationActionRequest request
    );

    /**
     * Legacy Field escalation endpoint.
     * <p>UNDER_REVIEW → ESCALATED</p>
     */
    VerificationStatusResponse escalateAtField(
            Long applicationId,
            VerificationActionRequest request
    );

    /**
     * Field Officer requests correction from the beneficiary (remarks mandatory).
     * <p>UNDER_REVIEW → CORRECTION_REQUIRED</p>
     */
    VerificationStatusResponse requestCorrection(
            Long applicationId,
            VerificationActionRequest request
    );

    /**
     * Beneficiary resubmits an application after making corrections.
     * <p>CORRECTION_REQUIRED → UNDER_REVIEW</p>
     */
    VerificationStatusResponse resubmitByBeneficiary(
            Long applicationId,
            VerificationActionRequest request
    );

    /**
     * Completes Field verification after all Field criteria are verified.
     * <p>UNDER_REVIEW → ESCALATED (District Officer queue)</p>
     */
    void completeFieldVerification(
            Long applicationId,
            String performedBy,
            String remarks
    );

    // ─────────────────────────────────────────────────────────────────────
    // Verification criteria
    // ─────────────────────────────────────────────────────────────────────

    /**
     * Retrieves verification criteria for an application and stage.
     */
    List<VerificationCriterionResponse> getCriteria(
            Long applicationId,
            VerificationStage stage
    );

    /**
     * Updates the status of a verification criterion. The officer's role
     * must match the criterion's stage.
     */
    VerificationCriterionResponse updateCriterion(
            Long applicationId,
            Long criterionId,
            VerificationCriterionUpdateRequest request
    );

    // ─────────────────────────────────────────────────────────────────────
    // District Officer actions
    // ─────────────────────────────────────────────────────────────────────

    /**
     * District Officer approves after all District criteria are verified.
     * <p>ESCALATED / DISTRICT_REVIEW → DISTRICT_APPROVED</p>
     */
    VerificationStatusResponse approveAtDistrict(
            Long applicationId,
            VerificationActionRequest request
    );

    /**
     * District Officer rejects the application (remarks mandatory).
     * <p>ESCALATED / DISTRICT_REVIEW → REJECTED</p>
     */
    VerificationStatusResponse rejectAtDistrict(
            Long applicationId,
            VerificationActionRequest request
    );

    // ─────────────────────────────────────────────────────────────────────
    // Finance Approver actions
    // ─────────────────────────────────────────────────────────────────────

    /**
     * Finance Approver gives final approval. District approval is mandatory.
     * <p>DISTRICT_APPROVED → APPROVED</p>
     */
    VerificationStatusResponse approveAtFinance(
            Long applicationId,
            VerificationActionRequest request
    );

    /**
     * Finance Approver rejects the application (remarks mandatory).
     * <p>DISTRICT_APPROVED → REJECTED</p>
     */
    VerificationStatusResponse rejectAtFinance(
            Long applicationId,
            VerificationActionRequest request
    );
}
