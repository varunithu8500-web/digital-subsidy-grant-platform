package com.dsgp.disbursement.service;

import com.dsgp.disbursement.entity.ComplianceStatus;
import com.dsgp.disbursement.entity.DisbursementPlan;
import com.dsgp.disbursement.entity.DisbursementStage;
import com.dsgp.disbursement.entity.DisbursementStageStatus;
import com.dsgp.disbursement.entity.DisbursementStatus;
import com.dsgp.disbursement.repository.DisbursementPlanRepository;
import com.dsgp.disbursement.repository.DisbursementStageRepository;
import com.dsgp.integration.treasury.client.MockTreasuryClient;
import com.dsgp.integration.treasury.client.TreasuryClient;
import com.dsgp.integration.treasury.dto.TreasuryPaymentRequest;
import com.dsgp.integration.treasury.dto.TreasuryPaymentResponse;
import com.dsgp.notification.entity.NotificationType;
import com.dsgp.notification.event.WorkflowNotificationEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
public class DisbursementStageService {

    private static final int MAX_TREASURY_REF_ATTEMPTS = 5;

    private final DisbursementPlanRepository disbursementPlanRepository;
    private final DisbursementStageRepository disbursementStageRepository;

    @Autowired(required = false)
    private TreasuryClient treasuryClient;

    @Autowired(required = false)
    private ApplicationEventPublisher eventPublisher;

    @Transactional
    public DisbursementStage createStage(
            Long planId,
            Integer stageNumber,
            BigDecimal amount,
            String milestone,
            LocalDate dueDate) {

        DisbursementPlan plan =
                disbursementPlanRepository.findById(planId)
                        .orElseThrow(() ->
                                new IllegalArgumentException(
                                        "Disbursement plan not found: " + planId));

        if (plan.getDisbursementType().name().equals("SINGLE")) {
            throw new IllegalStateException(
                    "Stages cannot be added to a SINGLE disbursement plan.");
        }

        if (stageNumber == null || stageNumber <= 0) {
            throw new IllegalArgumentException(
                    "Stage number must be greater than zero.");
        }

        if (amount == null ||
                amount.compareTo(BigDecimal.ZERO) <= 0) {

            throw new IllegalArgumentException(
                    "Stage amount must be greater than zero.");
        }

        if (milestone == null || milestone.isBlank()) {
            throw new IllegalArgumentException(
                    "Milestone cannot be empty.");
        }

        if (disbursementStageRepository
                .findByDisbursementPlanIdAndStageNumber(
                        planId,
                        stageNumber)
                .isPresent()) {

            throw new IllegalStateException(
                    "Stage " + stageNumber +
                            " already exists for this disbursement plan.");
        }

        List<DisbursementStage> existingStages =
                disbursementStageRepository
                        .findByDisbursementPlanIdOrderByStageNumberAsc(planId);

        BigDecimal existingTotal =
                existingStages.stream()
                        .map(DisbursementStage::getAmount)
                        .reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal newTotal =
                existingTotal.add(amount);

        if (newTotal.compareTo(plan.getTotalAmount()) > 0) {
            throw new IllegalArgumentException(
                    "Total stage amount cannot exceed sanctioned amount.");
        }

        return disbursementStageRepository.save(
                DisbursementStage.builder()
                        .disbursementPlan(plan)
                        .stageNumber(stageNumber)
                        .amount(amount)
                        .milestone(milestone)
                        .dueDate(dueDate)
                        .status(DisbursementStageStatus.PENDING)
                        .build()
        );
    }

    @Transactional
    public DisbursementStage verifyStage(Long stageId) {

        DisbursementStage stage =
                disbursementStageRepository.findById(stageId)
                        .orElseThrow(() ->
                                new IllegalArgumentException(
                                        "Disbursement stage not found: " + stageId));

        if (stage.getStatus() == DisbursementStageStatus.RELEASED) {
            throw new IllegalStateException(
                    "Stage has already been released.");
        }

        if (stage.getComplianceStatus() != ComplianceStatus.COMPLETED) {
            throw new IllegalStateException(
                    "Compliance must be COMPLETED before verifying the stage.");
        }

        stage.setStatus(DisbursementStageStatus.VERIFIED);

        return disbursementStageRepository.save(stage);
    }

    @Transactional
    public DisbursementStage updateComplianceStatus(
            Long stageId,
            ComplianceStatus complianceStatus,
            String remarks,
            String verifiedBy) {

        DisbursementStage stage =
                disbursementStageRepository.findById(stageId)
                        .orElseThrow(() ->
                                new IllegalArgumentException(
                                        "Disbursement stage not found: " + stageId));

        if (complianceStatus == null) {
            throw new IllegalArgumentException(
                    "Compliance status cannot be null.");
        }

        if (remarks == null || remarks.isBlank()) {
            throw new IllegalArgumentException(
                    "Compliance remarks cannot be empty.");
        }

        if (verifiedBy == null || verifiedBy.isBlank()) {
            throw new IllegalArgumentException(
                    "Verified by cannot be empty.");
        }

        stage.setComplianceStatus(complianceStatus);
        stage.setComplianceRemarks(remarks.trim());
        stage.setComplianceVerifiedBy(verifiedBy.trim());
        stage.setComplianceVerifiedAt(LocalDateTime.now());

        return disbursementStageRepository.save(stage);
    }

    @Transactional
    public DisbursementStage releaseStage(Long stageId) {

        // Acquire pessimistic write lock to prevent concurrent double-release.
        DisbursementStage stage =
                disbursementStageRepository.findByIdForUpdate(stageId)
                        .orElseThrow(() ->
                                new IllegalArgumentException(
                                        "Disbursement stage not found: " + stageId));

        if (stage.getStatus() == DisbursementStageStatus.RELEASED
                || MockTreasuryClient.STATUS_MOCK_CONFIRMED.equals(stage.getTreasuryStatus())) {
            throw new IllegalStateException(
                    "Stage has already been released.");
        }

        if (stage.getStatus() != DisbursementStageStatus.VERIFIED) {
            throw new IllegalStateException(
                    "Stage must be VERIFIED before amount can be released.");
        }

        if (stage.getComplianceStatus() == ComplianceStatus.NON_COMPLIANT
                || isOverdue(stage)) {

            throw new IllegalStateException(
                    "Cannot release payment for a non-compliant or overdue stage.");
        }

        DisbursementPlan plan =
                stage.getDisbursementPlan();

        // Enforce strict sequential release order (Stage 1 -> Stage 2 -> Stage 3).
        requirePreviousStageReleased(stage, plan);

        BigDecimal newReleased =
                plan.getReleasedAmount()
                        .add(stage.getAmount());

        if (newReleased.compareTo(plan.getTotalAmount()) > 0) {
            throw new IllegalStateException(
                    "Released amount cannot exceed sanctioned amount.");
        }

        // Initiate simulated Treasury payout when a TreasuryClient bean is present.
        if (treasuryClient != null) {
            TreasuryPaymentResponse txResponse = initiateUniqueTreasuryPayment(stage, plan);

            String mode = txResponse.getMode() != null ? txResponse.getMode() : MockTreasuryClient.MODE_MOCK;
            String status = txResponse.getStatus();
            String remarks = txResponse.getRemarks();

            stage.setTreasuryReferenceNo(txResponse.getTreasuryReferenceNo());
            stage.setTreasuryMode(mode);
            stage.setTreasuryStatus(status);
            stage.setTreasuryRemarks(remarks);

            if (MockTreasuryClient.STATUS_FAILED.equalsIgnoreCase(status)) {
                // Keep stage VERIFIED and do NOT mutate plan amounts; return persisted failure.
                return disbursementStageRepository.save(stage);
            }
        }

        BigDecimal remaining =
                plan.getTotalAmount()
                        .subtract(newReleased);

        plan.setReleasedAmount(newReleased);
        plan.setRemainingAmount(remaining);

        if (remaining.compareTo(BigDecimal.ZERO) == 0) {
            plan.setStatus(
                    DisbursementStatus.FULLY_RELEASED);
        } else {
            plan.setStatus(
                    DisbursementStatus.PARTIALLY_RELEASED);
        }

        stage.setStatus(
                DisbursementStageStatus.RELEASED);

        stage.setReleasedAt(
                LocalDateTime.now());

        disbursementPlanRepository.save(plan);

        DisbursementStage savedStage = disbursementStageRepository.save(stage);

        publishReleaseNotification(savedStage, plan);

        return savedStage;
    }

    private void publishReleaseNotification(
            DisbursementStage stage,
            DisbursementPlan plan) {
        if (eventPublisher == null
                || plan == null
                || plan.getApplication() == null
                || plan.getApplication().getBeneficiary() == null) {
            return;
        }

        Integer beneficiaryId = plan.getApplication().getBeneficiary().getId();
        Long applicationId = plan.getApplication().getId();
        String schemeName = plan.getApplication().getScheme() != null
                ? plan.getApplication().getScheme().getSchemeName()
                : "your scheme";

        String treasuryNote = "";
        if (MockTreasuryClient.MODE_MOCK.equalsIgnoreCase(stage.getTreasuryMode())) {
            treasuryNote = " [MOCK Treasury ref: " + stage.getTreasuryReferenceNo()
                    + " — SIMULATED, no real funds transferred]";
        }

        eventPublisher.publishEvent(new WorkflowNotificationEvent(
                beneficiaryId,
                applicationId,
                stage.getStageNumber(),
                NotificationType.DISBURSEMENT_UPDATE,
                "Disbursement Stage " + stage.getStageNumber() + " Released",
                "Disbursement stage " + stage.getStageNumber()
                        + " of ₹" + stage.getAmount()
                        + " for '" + schemeName + "' has been released."
                        + treasuryNote
        ));
    }

    private TreasuryPaymentResponse initiateUniqueTreasuryPayment(
            DisbursementStage stage,
            DisbursementPlan plan) {

        Long applicationId = plan.getApplication() != null ? plan.getApplication().getId() : null;
        String schemeName = (plan.getApplication() != null && plan.getApplication().getScheme() != null)
                ? plan.getApplication().getScheme().getSchemeName()
                : null;

        TreasuryPaymentRequest request = TreasuryPaymentRequest.builder()
                .referenceId("DSGP-APP-" + applicationId + "-STAGE-" + stage.getStageNumber())
                .applicationId(applicationId)
                .stageId(stage.getId())
                .stageNumber(stage.getStageNumber())
                .amount(stage.getAmount())
                .currency("INR")
                .schemeName(schemeName)
                .build();

        for (int attempt = 1; attempt <= MAX_TREASURY_REF_ATTEMPTS; attempt++) {
            TreasuryPaymentResponse response = treasuryClient.initiatePayment(request);
            String ref = response != null ? response.getTreasuryReferenceNo() : null;
            if (ref == null || ref.isBlank()) {
                throw new IllegalStateException("Treasury client returned an empty transaction reference.");
            }
            if (!disbursementStageRepository.existsByTreasuryReferenceNo(ref)) {
                return response;
            }
        }

        throw new IllegalStateException(
                "Unable to assign a unique Treasury transaction reference after "
                        + MAX_TREASURY_REF_ATTEMPTS + " attempts.");
    }

    @Transactional(readOnly = true)
    public List<DisbursementStage> getStages(Long planId) {

        if (!disbursementPlanRepository.existsById(planId)) {
            throw new IllegalArgumentException(
                    "Disbursement plan not found: " + planId);
        }

        return disbursementStageRepository
                .findByDisbursementPlanIdOrderByStageNumberAsc(planId);
    }

    public boolean isOverdue(DisbursementStage stage) {

        if (stage.getDueDate() == null) {
            return false;
        }

        if (stage.getStatus() ==
                DisbursementStageStatus.RELEASED) {

            return false;
        }

        return stage.getDueDate()
                .isBefore(LocalDate.now());
    }

    private void requirePreviousStageReleased(
            DisbursementStage stage,
            DisbursementPlan plan) {
        Integer stageNumber = stage.getStageNumber();
        if (stageNumber == null || stageNumber <= 1) {
            return;
        }

        int previousStageNumber = stageNumber - 1;
        DisbursementStage previous = disbursementStageRepository
                .findByDisbursementPlanIdAndStageNumber(plan.getId(), previousStageNumber)
                .orElseThrow(() -> new IllegalStateException(
                        "Cannot release Stage " + stageNumber
                                + " because Stage " + previousStageNumber
                                + " does not exist."
                ));

        boolean previousReleased = previous.getStatus() == DisbursementStageStatus.RELEASED;
        boolean treasuryConfirmed = MockTreasuryClient.STATUS_MOCK_CONFIRMED.equals(previous.getTreasuryStatus());

        if (!previousReleased || !treasuryConfirmed) {
            throw new IllegalStateException(
                    "Cannot release Stage " + stageNumber
                            + " before Stage " + previousStageNumber
                            + " is RELEASED with confirmed Treasury processing."
            );
        }
    }
}