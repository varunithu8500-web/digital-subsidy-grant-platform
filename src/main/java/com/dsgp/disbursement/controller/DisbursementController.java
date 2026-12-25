package com.dsgp.disbursement.controller;

import com.dsgp.application.entity.SchemeApplication;
import com.dsgp.audit.service.AuditLogService;
import com.dsgp.authentication.security.AuditIdentityService;
import com.dsgp.authentication.security.OwnershipAuthorizationService;
import com.dsgp.beneficiary.entity.BeneficiaryDocument;
import com.dsgp.beneficiary.repository.BeneficiaryDocumentRepository;
import com.dsgp.beneficiary.repository.SchemeApplicationRepository;
import com.dsgp.disbursement.dto.DisbursementStageRequest;
import com.dsgp.disbursement.dto.PendingStageDocumentDTO;
import com.dsgp.disbursement.entity.ComplianceStatus;
import com.dsgp.disbursement.entity.DisbursementPlan;
import com.dsgp.disbursement.entity.DisbursementStage;
import com.dsgp.disbursement.entity.DisbursementType;
import com.dsgp.disbursement.repository.DisbursementPlanRepository;
import com.dsgp.disbursement.service.DisbursementPlanService;
import com.dsgp.disbursement.service.DisbursementStageService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/disbursements")
@RequiredArgsConstructor
public class DisbursementController {

    private final DisbursementStageService disbursementStageService;
    private final DisbursementPlanRepository disbursementPlanRepository;
    private final DisbursementPlanService disbursementPlanService;
    private final SchemeApplicationRepository schemeApplicationRepository;
    private final BeneficiaryDocumentRepository beneficiaryDocumentRepository;
    private final AuditLogService auditLogService;
    private final OwnershipAuthorizationService ownershipAuthorizationService;
    private final AuditIdentityService auditIdentityService;

    /*
     * Get all unverified Stage 2 / Stage 3 compliance documents for Finance Approver review.
     */
    @GetMapping("/stages/pending-documents")
    public ResponseEntity<List<PendingStageDocumentDTO>> getPendingStageDocuments() {
        List<BeneficiaryDocument> pending = beneficiaryDocumentRepository.findPendingStageDocuments();

        if (pending.isEmpty()) {
            return ResponseEntity.ok(List.of());
        }

        Set<Long> applicationIds = pending.stream()
                .map(BeneficiaryDocument::getApplicationId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());

        Map<Long, String> schemeNamesByAppId = applicationIds.isEmpty()
                ? Map.of()
                : schemeApplicationRepository.findAllById(applicationIds).stream()
                        .collect(Collectors.toMap(
                                SchemeApplication::getId,
                                app -> app.getScheme() != null && app.getScheme().getSchemeName() != null
                                        ? app.getScheme().getSchemeName()
                                        : "",
                                (a, b) -> a
                        ));

        List<PendingStageDocumentDTO> result = pending.stream()
                .map(doc -> {
                    String schemeName = doc.getApplicationId() != null
                            ? schemeNamesByAppId.get(doc.getApplicationId())
                            : null;
                    if (schemeName != null && schemeName.isEmpty()) {
                        schemeName = null;
                    }
                    return PendingStageDocumentDTO.builder()
                            .documentId(doc.getId())
                            .applicationId(doc.getApplicationId())
                            .stageNumber(doc.getStageNumber())
                            .documentType(doc.getDocumentType() != null ? doc.getDocumentType().name() : null)
                            .schemeName(schemeName)
                            .uploadedAt(doc.getUploadedAt())
                            .build();
                })
                .toList();

        return ResponseEntity.ok(result);
    }

    /*
     * Get disbursement plan using application ID
     */
    @GetMapping("/application/{applicationId}/plan")
    public ResponseEntity<DisbursementPlan> getPlanByApplicationId(
            @PathVariable Long applicationId) {

        ownershipAuthorizationService.requireApplicationAccess(applicationId);

        return disbursementPlanRepository
                .findByApplication_Id(applicationId)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    /*
     * Create disbursement plan for an approved application
     */
    @PostMapping("/application/{applicationId}/plan")
    public ResponseEntity<DisbursementPlan> createPlan(
            @PathVariable Long applicationId,
            @RequestParam DisbursementType type,
            @RequestParam(required = false) Long officerId) {

        SchemeApplication application =
                schemeApplicationRepository.findById(applicationId)
                        .orElseThrow(() ->
                                new IllegalArgumentException(
                                        "Application not found: " + applicationId));

        DisbursementPlan plan =
                disbursementPlanService.createPlan(
                        application,
                        type
                );

        /*
         * Create audit log when officerId is available.
         */
        Long resolvedOfficerId = auditIdentityService.resolveOfficerId(officerId);
        if (resolvedOfficerId != null && auditLogService != null) {

            auditLogService.createAuditLog(
                    resolvedOfficerId,
                    "DISBURSEMENT_PLAN_CREATED",
                    "DISBURSEMENT_PLAN",
                    plan.getId(),
                    "Disbursement plan created"
            );
        }

        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(plan);
    }

    /*
     * Create a new disbursement stage
     */
    @PostMapping("/{planId}/stages")
    public ResponseEntity<DisbursementStage> createStage(
            @PathVariable Long planId,
            @RequestBody DisbursementStageRequest request,
            @RequestParam(required = false) Long officerId) {

        DisbursementStage stage =
                disbursementStageService.createStage(
                        planId,
                        request.getStageNumber(),
                        request.getAmount(),
                        request.getMilestone(),
                        request.getDueDate()
                );

        /*
         * Create audit log when officerId is available.
         */
        Long resolvedOfficerId = auditIdentityService.resolveOfficerId(officerId);
        if (resolvedOfficerId != null && auditLogService != null) {

            auditLogService.createAuditLog(
                    resolvedOfficerId,
                    "DISBURSEMENT_STAGE_CREATED",
                    "DISBURSEMENT_STAGE",
                    stage.getId(),
                    "Disbursement stage created"
            );
        }

        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(stage);
    }

    /*
     * Get all stages for a disbursement plan
     */
    @GetMapping("/{planId}/stages")
    public ResponseEntity<List<DisbursementStage>> getStages(
            @PathVariable Long planId) {

        ownershipAuthorizationService.requirePlanAccess(planId);

        return ResponseEntity.ok(
                disbursementStageService.getStages(planId)
        );
    }

    /*
     * Verify a disbursement stage.
     *
     * Compliance must be COMPLETED before this succeeds.
     */
    @PutMapping("/stages/{stageId}/verify")
    public ResponseEntity<DisbursementStage> verifyStage(
            @PathVariable Long stageId,
            @RequestParam(required = false) Long officerId) {

        DisbursementStage stage =
                disbursementStageService.verifyStage(stageId);

        /*
         * Create audit log when officerId is available.
         */
        Long resolvedOfficerId = auditIdentityService.resolveOfficerId(officerId);
        if (resolvedOfficerId != null && auditLogService != null) {

            auditLogService.createAuditLog(
                    resolvedOfficerId,
                    "DISBURSEMENT_STAGE_VERIFIED",
                    "DISBURSEMENT_STAGE",
                    stage.getId(),
                    "Disbursement stage verified"
            );
        }

        return ResponseEntity.ok(stage);
    }

    /*
     * Release a verified disbursement stage
     */
    @PutMapping("/stages/{stageId}/release")
    public ResponseEntity<DisbursementStage> releaseStage(
            @PathVariable Long stageId,
            @RequestParam(required = false) Long officerId) {

        DisbursementStage stage =
                disbursementStageService.releaseStage(stageId);

        boolean failed = "FAILED".equalsIgnoreCase(stage.getTreasuryStatus());

        /*
         * Create audit log when officerId is available.
         */
        Long resolvedOfficerId = auditIdentityService.resolveOfficerId(officerId);
        if (resolvedOfficerId != null && auditLogService != null) {

            String refPart = stage.getTreasuryReferenceNo() != null
                    ? " [" + (stage.getTreasuryMode() != null ? stage.getTreasuryMode() : "MOCK")
                            + " ref=" + stage.getTreasuryReferenceNo() + "]"
                    : "";

            auditLogService.createAuditLog(
                    resolvedOfficerId,
                    failed ? "DISBURSEMENT_STAGE_RELEASE_FAILED" : "DISBURSEMENT_STAGE_RELEASED",
                    "DISBURSEMENT_STAGE",
                    stage.getId(),
                    (failed ? "Disbursement stage release failed" : "Disbursement stage released") + refPart
            );
        }

        if (failed) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(stage);
        }

        return ResponseEntity.ok(stage);
    }

    /*
     * Update compliance status for a disbursement stage.
     *
     * Required:
     * status      = PENDING / COMPLETED / NON_COMPLIANT
     * remarks     = Finance Officer's compliance review remarks
     * verifiedBy  = Finance Officer who performed the review
     */
    @PutMapping("/stages/{stageId}/compliance")
    public ResponseEntity<DisbursementStage> updateComplianceStatus(
            @PathVariable Long stageId,
            @RequestParam ComplianceStatus status,
            @RequestParam String remarks,
            @RequestParam String verifiedBy,
            @RequestParam(required = false) Long officerId) {

        String resolvedVerifiedBy = auditIdentityService.resolveOfficerActorIdentifier(verifiedBy);
        DisbursementStage stage =
                disbursementStageService.updateComplianceStatus(
                        stageId,
                        status,
                        remarks,
                        resolvedVerifiedBy
                );

        /*
         * Create audit log when officerId is available.
         */
        Long resolvedOfficerId = auditIdentityService.resolveOfficerId(officerId);
        if (resolvedOfficerId != null && auditLogService != null) {

            auditLogService.createAuditLog(
                    resolvedOfficerId,
                    "COMPLIANCE_STATUS_UPDATED",
                    "DISBURSEMENT_STAGE",
                    stage.getId(),
                    "Compliance status updated to " + status
            );
        }

        return ResponseEntity.ok(stage);
    }
}