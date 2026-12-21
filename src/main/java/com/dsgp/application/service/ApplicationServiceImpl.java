package com.dsgp.application.service;

import com.dsgp.application.dto.ApplicationRequest;
import com.dsgp.application.dto.ApplicationResponse;
import com.dsgp.application.exception.ApplicationException;
import com.dsgp.beneficiary.entity.Beneficiary;
import com.dsgp.beneficiary.entity.Scheme;
import com.dsgp.application.entity.SchemeApplication;
import com.dsgp.application.util.TrackingReferenceGenerator;
import com.dsgp.beneficiary.exception.BeneficiaryNotFoundException;
import com.dsgp.beneficiary.repository.BeneficiaryRepository;
import com.dsgp.beneficiary.repository.SchemeApplicationRepository;
import com.dsgp.beneficiary.repository.SchemeRepository;
import com.dsgp.eligibility.dto.EligibilityCheckRequest;
import com.dsgp.eligibility.dto.EligibilityResultResponse;
import com.dsgp.eligibility.entity.EligibilityResult;
import com.dsgp.eligibility.entity.EligibilityStatus;
import com.dsgp.eligibility.repository.EligibilityResultRepository;
import com.dsgp.eligibility.service.EligibilityService;
import com.dsgp.notification.entity.NotificationType;
import com.dsgp.notification.event.WorkflowNotificationEvent;
import com.dsgp.scheme.exception.SchemeNotFoundException;
import com.dsgp.verification.service.VerificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;

/**
 * Business logic implementation for scheme application submission.
 *
 * <p>Enforces all five eligibility-gate and duplicate-prevention rules
 * documented in {@link ApplicationService} before persisting the
 * {@link SchemeApplication} record.
 *
 * <p>Intentionally does NOT call the eligibility scoring engine — it reads
 * the already-persisted {@link EligibilityResult} so the engine is not
 * re-invoked on every submission attempt. The engine was designed as an
 * idempotent "run once and store" operation (see {@code eligibility-scoring.md}).
 */
@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class ApplicationServiceImpl implements ApplicationService {

    private final BeneficiaryRepository        beneficiaryRepository;
    private final SchemeRepository              schemeRepository;
    private final EligibilityResultRepository   eligibilityResultRepository;
    private final EligibilityService            eligibilityService;
    private final SchemeApplicationRepository   applicationRepository;
    private final VerificationService          verificationService;

    @Autowired(required = false)
    private ApplicationEventPublisher eventPublisher;

    /**
     * Number of days a beneficiary must wait before reapplying to the same
     * scheme after a REJECTED application.
     * Configured via {@code dsgp.application.rejection-cooling-period-days}.
     * Set to 0 to disable the cooling period entirely.
     *
     * <p><strong>This is a project-level business rule, NOT an official
     * government policy.</strong>
     */
    @Value("${dsgp.application.rejection-cooling-period-days:30}")
    private int rejectionCoolingPeriodDays;

    private static final DateTimeFormatter DATE_FMT =
            DateTimeFormatter.ofPattern("dd MMMM yyyy");

    // ════════════════════════════════════════════════════════════════════════
    // submitApplication
    // ════════════════════════════════════════════════════════════════════════

    @Override
    public ApplicationResponse submitApplication(ApplicationRequest request) {

        Integer beneficiaryId = request.getBeneficiaryId();
        Long    schemeId      = request.getSchemeId();
        BigDecimal requestedAmount = request.getRequestedAmount();

        log.debug("Application submission requested: beneficiaryId={}, schemeId={}",
                beneficiaryId, schemeId);

        // ── Rule 1: Beneficiary must exist ───────────────────────────────────
        Beneficiary beneficiary = beneficiaryRepository.findById(beneficiaryId)
                .orElseThrow(() ->
                        new BeneficiaryNotFoundException(
                                "Beneficiary not found with ID: " + beneficiaryId));

        // ── Rule 2: Scheme must exist ─────────────────────────────────────────
        Scheme scheme = schemeRepository.findById(schemeId)
                .orElseThrow(() -> new SchemeNotFoundException(schemeId));
        if (requestedAmount == null) {
            throw new ApplicationException("Requested amount is required.");
        }

        if (requestedAmount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new ApplicationException("Requested amount must be greater than zero.");
        }

        BigDecimal maxGrant = scheme.getGrantAmount();
        if (maxGrant == null) {
            throw new ApplicationException(
                    "Scheme '" + scheme.getSchemeName()
                            + "' does not have a maximum grant amount configured. "
                            + "Please contact the administrator.");
        }
        if (requestedAmount.compareTo(maxGrant) > 0) {
            throw new ApplicationException(
                    "Requested amount cannot exceed the maximum grant amount of \u20b9"
                            + maxGrant
                            + " for scheme '" + scheme.getSchemeName() + "'.");
        }

        // ── Rule 3 & 4: Re-evaluate current eligibility (prevent stale ELIGIBLE) ─
        EligibilityCheckRequest eligibilityRequest = new EligibilityCheckRequest();
        eligibilityRequest.setBeneficiaryId(beneficiaryId);
        eligibilityRequest.setSchemeId(schemeId);

        EligibilityResultResponse currentEligibility =
                eligibilityService.checkEligibility(eligibilityRequest);

        if (currentEligibility == null
                || currentEligibility.getEligibilityStatus() == null) {
            log.warn("Application blocked — missing or unexpected eligibility result for beneficiary {} and scheme {}",
                    beneficiaryId, schemeId);
            throw new ApplicationException(
                    "Eligibility could not be verified for scheme '" + scheme.getSchemeName()
                            + "'. Please re-check your eligibility and try again.");
        }

        if (currentEligibility.getEligibilityStatus() != EligibilityStatus.ELIGIBLE) {
            log.warn("Application blocked — beneficiary {} is not currently ELIGIBLE for scheme {} (status={}, score={})",
                    beneficiaryId, schemeId, currentEligibility.getEligibilityStatus(), currentEligibility.getTotalScore());
            throw new ApplicationException(
                    "Beneficiary is not currently eligible for scheme '" + scheme.getSchemeName()
                            + "'. Eligibility score: " + currentEligibility.getTotalScore()
                            + "/100 (minimum required: 60).");
        }

        // ── Rule 5: No duplicate active application; cooling period for REJECTED ─
        Optional<SchemeApplication> existingOpt =
                applicationRepository.findByBeneficiaryIdAndSchemeId(beneficiaryId, schemeId);

        if (existingOpt.isPresent()) {
            SchemeApplication existing = existingOpt.get();

            if (!"REJECTED".equals(existing.getApplicationStatus())) {
                // Active (non-rejected) application already exists — hard block.
                log.warn("Duplicate application attempt: beneficiaryId={}, schemeId={}, status={}",
                        beneficiaryId, schemeId, existing.getApplicationStatus());
                throw new ApplicationException(
                        "An application for scheme '" + scheme.getSchemeName()
                                + "' already exists for this beneficiary.");
            }

            // Previous application was REJECTED — apply cooling period.
            if (rejectionCoolingPeriodDays > 0 && existing.getRejectedAt() != null) {
                LocalDateTime rejectedAt = existing.getRejectedAt();
                LocalDateTime reapplyAfter = rejectedAt.plusDays(rejectionCoolingPeriodDays);

                if (LocalDateTime.now().isBefore(reapplyAfter)) {
                    String reapplyDateStr = reapplyAfter.toLocalDate().format(DATE_FMT);
                    log.warn(
                            "Cooling period active: beneficiaryId={}, schemeId={}, reapplyAfter={}",
                            beneficiaryId, schemeId, reapplyDateStr);
                    throw new ApplicationException(
                            "Your previous application for scheme '" + scheme.getSchemeName()
                                    + "' was rejected. You may reapply after " + reapplyDateStr + ".");
                }

                log.info(
                        "Cooling period expired for beneficiaryId={}, schemeId={}: reusing existing application row.",
                        beneficiaryId, schemeId);
            }

            // ── Reuse the existing REJECTED row ──────────────────────────────
            // Inserting a brand-new row would violate UNIQUE(beneficiary_id, scheme_id).
            // Instead, reset the existing row back to PENDING in-place.
            // The row's id and original applicationDate are preserved for audit purposes.
            existing.setApplicationStatus("PENDING");
            existing.setRequestedAmount(requestedAmount);
            existing.setRejectedAt(null);
            existing.setSanctionedAmount(null);
            if (existing.getTrackingReference() == null || existing.getTrackingReference().isBlank()) {
                existing.setTrackingReference(generateUniqueTrackingReference());
            }
            SchemeApplication saved = applicationRepository.save(existing);

            log.info("Application resubmitted: id={}, beneficiaryId={}, schemeId={}, status={}",
                    saved.getId(), beneficiaryId, schemeId, saved.getApplicationStatus());

            // Automatically route scores > 80 directly to District review.
            verificationService.routeAfterSubmission(saved.getId());

            publishNotification(
                    beneficiaryId,
                    saved.getId(),
                    NotificationType.APPLICATION_UPDATE,
                    "Application Resubmitted",
                    "Your application for '" + scheme.getSchemeName()
                            + "' has been resubmitted for review."
            );

            return mapToResponse(saved, currentEligibility.getTotalScore());
        }

        // ── Rule 6: Persist with PENDING status (first-time application) ──────
        SchemeApplication application = SchemeApplication.builder()
                .beneficiary(beneficiary)
                .scheme(scheme)
                .applicationStatus("PENDING")
                .requestedAmount(requestedAmount)
                .trackingReference(generateUniqueTrackingReference())
                .build();
        // applicationDate is set by @PrePersist on SchemeApplication

        SchemeApplication saved = applicationRepository.save(application);

        log.info("Application submitted: id={}, beneficiaryId={}, schemeId={}, status={}",
                saved.getId(), beneficiaryId, schemeId, saved.getApplicationStatus());

        // Scores > 80 skip Field review and enter the District Officer queue.
        verificationService.routeAfterSubmission(saved.getId());

        publishNotification(
                beneficiaryId,
                saved.getId(),
                NotificationType.APPLICATION_UPDATE,
                "Application Submitted",
                "Your application for '" + scheme.getSchemeName()
                        + "' has been submitted successfully."
        );

        return mapToResponse(saved, currentEligibility.getTotalScore());
    }

    private void publishNotification(
            Integer beneficiaryId,
            Long applicationId,
            NotificationType type,
            String title,
            String message) {
        if (eventPublisher == null || beneficiaryId == null) {
            return;
        }
        eventPublisher.publishEvent(new WorkflowNotificationEvent(
                beneficiaryId,
                applicationId,
                null,
                type,
                title,
                message
        ));
    }

    // ── Tracking reference generation ─────────────────────────────────────────

    private static final int MAX_TRACKING_REF_ATTEMPTS = 5;

    private String generateUniqueTrackingReference() {
        for (int attempt = 1; attempt <= MAX_TRACKING_REF_ATTEMPTS; attempt++) {
            String candidate = TrackingReferenceGenerator.generate();
            if (!applicationRepository.existsByTrackingReference(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException(
                "Unable to generate a unique tracking reference after "
                        + MAX_TRACKING_REF_ATTEMPTS + " attempts.");
    }

    // ── Mapping ───────────────────────────────────────────────────────────────

    private ApplicationResponse mapToResponse(SchemeApplication app, int eligibilityScore) {
        return ApplicationResponse.builder()
                .applicationId(app.getId())
                .trackingReference(app.getTrackingReference())
                .beneficiaryId(app.getBeneficiary().getId())
                .beneficiaryName(app.getBeneficiary().getFullName())
                .schemeId(app.getScheme().getId())
                .schemeName(app.getScheme().getSchemeName())
                .applicationStatus(app.getApplicationStatus())
                .eligibilityScore(eligibilityScore)
                .applicationDate(app.getApplicationDate())
                .requestedAmount(app.getRequestedAmount())
                .schemeGrantAmount(app.getScheme().getGrantAmount())
                .sanctionedAmount(app.getSanctionedAmount())
                .build();
    }


    // ── List operations ───────────────────────────────────────────────────────

    @Override
    @Transactional(readOnly = true)
    public List<ApplicationResponse> getApplicationsByBeneficiary(Integer beneficiaryId) {
        return applicationRepository.findByBeneficiaryId(beneficiaryId)
                .stream()
                .map(app -> {
                    int score = eligibilityResultRepository
                            .findByBeneficiaryIdAndSchemeId(app.getBeneficiary().getId(), app.getScheme().getId())
                            .map(EligibilityResult::getTotalScore)
                            .orElse(0);
                    return mapToResponse(app, score);
                })
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<ApplicationResponse> getApplicationsByStatus(String status) {
        return applicationRepository.findByApplicationStatus(status)
                .stream()
                .map(app -> {
                    int score = eligibilityResultRepository
                            .findByBeneficiaryIdAndSchemeId(app.getBeneficiary().getId(), app.getScheme().getId())
                            .map(EligibilityResult::getTotalScore)
                            .orElse(0);
                    return mapToResponse(app, score);
                })
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<ApplicationResponse> getAllApplications() {
        return applicationRepository.findAll()
                .stream()
                .map(app -> {
                    int score = eligibilityResultRepository
                            .findByBeneficiaryIdAndSchemeId(app.getBeneficiary().getId(), app.getScheme().getId())
                            .map(EligibilityResult::getTotalScore)
                            .orElse(0);
                    return mapToResponse(app, score);
                })
                .toList();
    }
}
