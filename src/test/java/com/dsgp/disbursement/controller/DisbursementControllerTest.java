package com.dsgp.disbursement.controller;

import com.dsgp.GovernmentSchemeApplication;
import com.dsgp.application.entity.SchemeApplication;
import com.dsgp.audit.service.AuditLogService;
import com.dsgp.beneficiary.repository.BeneficiaryDocumentRepository;
import com.dsgp.beneficiary.repository.SchemeApplicationRepository;
import com.dsgp.authentication.security.JwtService;
import com.dsgp.authentication.security.AuditIdentityService;
import com.dsgp.authentication.security.OwnershipAuthorizationService;
import com.dsgp.beneficiary.security.SecurityConfig;
import com.dsgp.config.ApiErrorResponse;
import com.dsgp.config.GlobalExceptionHandler;
import com.dsgp.disbursement.dto.DisbursementAnalyticsResponse;
import com.dsgp.disbursement.dto.DisbursementStageRequest;
import com.dsgp.disbursement.entity.ComplianceStatus;
import com.dsgp.disbursement.entity.DisbursementPlan;
import com.dsgp.disbursement.entity.DisbursementStage;
import com.dsgp.disbursement.entity.DisbursementStageStatus;
import com.dsgp.disbursement.entity.DisbursementStatus;
import com.dsgp.disbursement.entity.DisbursementType;
import com.dsgp.disbursement.repository.DisbursementPlanRepository;
import com.dsgp.disbursement.service.DisbursementAnalyticsService;
import com.dsgp.disbursement.service.DisbursementExcelExportService;
import com.dsgp.disbursement.service.DisbursementPdfExportService;
import com.dsgp.disbursement.service.DisbursementPlanService;
import com.dsgp.disbursement.service.DisbursementStageService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.never;
import static org.mockito.BDDMockito.then;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * MockMvc slice tests for {@link DisbursementController} alongside
 * {@link DisbursementAnalyticsController}.
 *
 * <p>Requests include {@code .contextPath("/api/v1")} to match
 * {@code server.servlet.context-path=/api/v1} configured in
 * {@code application.properties}, verifying both controllers resolve under
 * {@code /api/v1/disbursements} without route collisions and that the old
 * {@code /api/v1/api/disbursements} paths return 404.
 */
@WebMvcTest(controllers = {DisbursementController.class, DisbursementAnalyticsController.class})
@Import({SecurityConfig.class, GlobalExceptionHandler.class, ApiErrorResponse.class, AuditIdentityService.class})
@ContextConfiguration(classes = {
        GovernmentSchemeApplication.class,
        DisbursementController.class,
        DisbursementAnalyticsController.class,
        SecurityConfig.class,
        GlobalExceptionHandler.class,
        ApiErrorResponse.class,
        AuditIdentityService.class
})
@ActiveProfiles("test")
@WithMockUser
@DisplayName("DisbursementController")
class DisbursementControllerTest {

    private static final String CONTEXT_PATH = "/api/v1";
    private static final String BASE_PATH = CONTEXT_PATH + "/disbursements";
    private static final String OBSOLETE_BASE_PATH = CONTEXT_PATH + "/api/disbursements";

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private DisbursementStageService disbursementStageService;

    @MockBean
    private DisbursementPlanRepository disbursementPlanRepository;

    @MockBean
    private DisbursementPlanService disbursementPlanService;

    @MockBean
    private SchemeApplicationRepository schemeApplicationRepository;

    @MockBean
    private BeneficiaryDocumentRepository beneficiaryDocumentRepository;

    @MockBean
    private AuditLogService auditLogService;

    @MockBean
    private DisbursementAnalyticsService disbursementAnalyticsService;

    @MockBean
    private DisbursementExcelExportService disbursementExcelExportService;

    @MockBean
    private DisbursementPdfExportService disbursementPdfExportService;

    @MockBean
    private JwtService jwtService;

    @MockBean
    private OwnershipAuthorizationService ownershipAuthorizationService;

    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        objectMapper.findAndRegisterModules();
    }

    // ── Fixtures ──────────────────────────────────────────────────────────────

    private SchemeApplication approvedApplication(Long id) {
        return SchemeApplication.builder()
                .id(id)
                .applicationStatus("APPROVED")
                .build();
    }

    private DisbursementPlan samplePlan(Long planId, Long applicationId) {
        return DisbursementPlan.builder()
                .id(planId)
                .application(approvedApplication(applicationId))
                .totalAmount(new BigDecimal("6000.00"))
                .releasedAmount(BigDecimal.ZERO)
                .remainingAmount(new BigDecimal("6000.00"))
                .disbursementType(DisbursementType.STAGED)
                .status(DisbursementStatus.PENDING)
                .createdAt(LocalDateTime.now())
                .build();
    }

    private DisbursementStage sampleStage(
            Long stageId,
            Integer stageNumber,
            DisbursementStageStatus status,
            ComplianceStatus complianceStatus) {
        return DisbursementStage.builder()
                .id(stageId)
                .disbursementPlan(samplePlan(10L, 1L))
                .stageNumber(stageNumber)
                .amount(new BigDecimal("2400.00"))
                .milestone("Stage " + stageNumber + " verification")
                .dueDate(LocalDate.now().plusDays(30))
                .status(status)
                .complianceStatus(complianceStatus)
                .build();
    }

    // ── Plan endpoints ────────────────────────────────────────────────────────

    @Nested
    @DisplayName("GET /api/v1/disbursements/application/{applicationId}/plan")
    class GetPlanByApplicationId {

        @Test
        @DisplayName("returns 200 OK with plan when found")
        void getPlan_found_returns200() throws Exception {
            given(disbursementPlanRepository.findByApplication_Id(1L))
                    .willReturn(Optional.of(samplePlan(10L, 1L)));

            mockMvc.perform(get(BASE_PATH + "/application/1/plan")
                            .contextPath(CONTEXT_PATH))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(10))
                    .andExpect(jsonPath("$.applicationId").value(1))
                    .andExpect(jsonPath("$.disbursementType").value("STAGED"))
                    .andExpect(jsonPath("$.totalAmount").value(6000.00));
        }

        @Test
        @DisplayName("returns 404 Not Found when plan does not exist")
        void getPlan_missing_returns404() throws Exception {
            given(disbursementPlanRepository.findByApplication_Id(99L))
                    .willReturn(Optional.empty());

            mockMvc.perform(get(BASE_PATH + "/application/99/plan")
                            .contextPath(CONTEXT_PATH))
                    .andExpect(status().isNotFound());
        }
    }

    @Nested
    @DisplayName("POST /api/v1/disbursements/application/{applicationId}/plan")
    class CreatePlan {

        @Test
        @DisplayName("returns 201 Created without audit call when officerId is omitted")
        void createPlan_withoutOfficerId_returns201() throws Exception {
            SchemeApplication app = approvedApplication(1L);
            given(schemeApplicationRepository.findById(1L)).willReturn(Optional.of(app));
            given(disbursementPlanService.createPlan(app, DisbursementType.STAGED))
                    .willReturn(samplePlan(10L, 1L));

            mockMvc.perform(post(BASE_PATH + "/application/1/plan")
                            .contextPath(CONTEXT_PATH)
                            .param("type", "STAGED"))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.id").value(10))
                    .andExpect(jsonPath("$.disbursementType").value("STAGED"));

            then(auditLogService).should(never())
                    .createAuditLog(any(), any(), any(), any(), any());
        }

        @Test
        @DisplayName("returns 201 Created and writes audit log when officerId is provided")
        void createPlan_withOfficerId_returns201AndAudits() throws Exception {
            SchemeApplication app = approvedApplication(1L);
            given(schemeApplicationRepository.findById(1L)).willReturn(Optional.of(app));
            given(disbursementPlanService.createPlan(app, DisbursementType.SINGLE))
                    .willReturn(samplePlan(11L, 1L));

            mockMvc.perform(post(BASE_PATH + "/application/1/plan")
                            .contextPath(CONTEXT_PATH)
                            .param("type", "SINGLE")
                            .param("officerId", "4"))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.id").value(11));

            then(auditLogService).should().createAuditLog(
                    4L,
                    "DISBURSEMENT_PLAN_CREATED",
                    "DISBURSEMENT_PLAN",
                    11L,
                    "Disbursement plan created"
            );
        }
    }

    // ── Stage endpoints ───────────────────────────────────────────────────────

    @Nested
    @DisplayName("POST /api/v1/disbursements/{planId}/stages")
    class CreateStage {

        @Test
        @DisplayName("returns 201 Created with created stage")
        void createStage_validRequest_returns201() throws Exception {
            LocalDate dueDate = LocalDate.now().plusDays(45);
            DisbursementStageRequest req = new DisbursementStageRequest();
            req.setStageNumber(1);
            req.setAmount(new BigDecimal("2400.00"));
            req.setMilestone("Initial milestone");
            req.setDueDate(dueDate);

            given(disbursementStageService.createStage(
                    eq(10L),
                    eq(1),
                    eq(new BigDecimal("2400.00")),
                    eq("Initial milestone"),
                    eq(dueDate)))
                    .willReturn(sampleStage(100L, 1, DisbursementStageStatus.PENDING, ComplianceStatus.PENDING));

            mockMvc.perform(post(BASE_PATH + "/10/stages")
                            .contextPath(CONTEXT_PATH)
                            .param("officerId", "4")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.id").value(100))
                    .andExpect(jsonPath("$.stageNumber").value(1))
                    .andExpect(jsonPath("$.status").value("PENDING"));

            then(auditLogService).should().createAuditLog(
                    4L,
                    "DISBURSEMENT_STAGE_CREATED",
                    "DISBURSEMENT_STAGE",
                    100L,
                    "Disbursement stage created"
            );
        }
    }

    @Nested
    @DisplayName("GET /api/v1/disbursements/{planId}/stages")
    class GetStages {

        @Test
        @DisplayName("returns 200 OK with stage list")
        void getStages_returns200WithList() throws Exception {
            given(disbursementStageService.getStages(10L)).willReturn(List.of(
                    sampleStage(100L, 1, DisbursementStageStatus.PENDING, ComplianceStatus.PENDING),
                    sampleStage(101L, 2, DisbursementStageStatus.PENDING, ComplianceStatus.PENDING)
            ));

            mockMvc.perform(get(BASE_PATH + "/10/stages")
                            .contextPath(CONTEXT_PATH))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$", hasSize(2)))
                    .andExpect(jsonPath("$[0].id").value(100))
                    .andExpect(jsonPath("$[1].stageNumber").value(2));
        }
    }

    @Nested
    @DisplayName("PUT /api/v1/disbursements/stages/{stageId}/verify")
    class VerifyStage {

        @Test
        @DisplayName("returns 200 OK with VERIFIED status")
        void verifyStage_returns200() throws Exception {
            given(disbursementStageService.verifyStage(100L))
                    .willReturn(sampleStage(100L, 1, DisbursementStageStatus.VERIFIED, ComplianceStatus.COMPLETED));

            mockMvc.perform(put(BASE_PATH + "/stages/100/verify")
                            .contextPath(CONTEXT_PATH)
                            .param("officerId", "4"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(100))
                    .andExpect(jsonPath("$.status").value("VERIFIED"));

            then(auditLogService).should().createAuditLog(
                    4L,
                    "DISBURSEMENT_STAGE_VERIFIED",
                    "DISBURSEMENT_STAGE",
                    100L,
                    "Disbursement stage verified"
            );
        }

        @Test
        @DisplayName("returns 409 Conflict when stage verification rule rejects")
        void verifyStage_illegalState_returns409() throws Exception {
            given(disbursementStageService.verifyStage(100L))
                    .willThrow(new IllegalStateException("Compliance must be COMPLETED first."));

            mockMvc.perform(put(BASE_PATH + "/stages/100/verify")
                            .contextPath(CONTEXT_PATH))
                    .andExpect(status().isConflict());
        }
    }

    @Nested
    @DisplayName("PUT /api/v1/disbursements/stages/{stageId}/release")
    class ReleaseStage {

        @Test
        @DisplayName("returns 200 OK with RELEASED status")
        void releaseStage_returns200() throws Exception {
            given(disbursementStageService.releaseStage(100L))
                    .willReturn(sampleStage(100L, 1, DisbursementStageStatus.RELEASED, ComplianceStatus.COMPLETED));

            mockMvc.perform(put(BASE_PATH + "/stages/100/release")
                            .contextPath(CONTEXT_PATH)
                            .param("officerId", "4"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(100))
                    .andExpect(jsonPath("$.status").value("RELEASED"));

            then(auditLogService).should().createAuditLog(
                    4L,
                    "DISBURSEMENT_STAGE_RELEASED",
                    "DISBURSEMENT_STAGE",
                    100L,
                    "Disbursement stage released"
            );
        }
    }

    @Nested
    @DisplayName("PUT /api/v1/disbursements/stages/{stageId}/compliance")
    class UpdateComplianceStatus {

        @Test
        @DisplayName("returns 200 OK with updated compliance status")
        void updateCompliance_returns200() throws Exception {
            DisbursementStage updated = sampleStage(
                    100L,
                    1,
                    DisbursementStageStatus.PENDING,
                    ComplianceStatus.COMPLETED
            );
            updated.setComplianceRemarks("Documents verified");
            updated.setComplianceVerifiedBy("finance.approver1");

            given(disbursementStageService.updateComplianceStatus(
                    100L,
                    ComplianceStatus.COMPLETED,
                    "Documents verified",
                    "finance.approver1"))
                    .willReturn(updated);

            mockMvc.perform(put(BASE_PATH + "/stages/100/compliance")
                            .contextPath(CONTEXT_PATH)
                            .param("status", "COMPLETED")
                            .param("remarks", "Documents verified")
                            .param("verifiedBy", "finance.approver1")
                            .param("officerId", "4"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.complianceStatus").value("COMPLETED"))
                    .andExpect(jsonPath("$.complianceRemarks").value("Documents verified"));

            then(auditLogService).should().createAuditLog(
                    4L,
                    "COMPLIANCE_STATUS_UPDATED",
                    "DISBURSEMENT_STAGE",
                    100L,
                    "Compliance status updated to COMPLETED"
            );
        }
    }

    // ── Old path rejection & analytics coexistence ────────────────────────────

    @Nested
    @DisplayName("Obsolete double-/api path rejection and analytics route coexistence")
    class PathVerificationAndCoexistence {

        @Test
        @DisplayName("old /api/v1/api/disbursements endpoints return 404 Not Found")
        void oldObsoletePaths_return404() throws Exception {
            mockMvc.perform(get(OBSOLETE_BASE_PATH + "/application/1/plan")
                            .contextPath(CONTEXT_PATH))
                    .andExpect(status().isNotFound());

            mockMvc.perform(post(OBSOLETE_BASE_PATH + "/application/1/plan")
                            .contextPath(CONTEXT_PATH)
                            .param("type", "STAGED"))
                    .andExpect(status().isNotFound());

            mockMvc.perform(get(OBSOLETE_BASE_PATH + "/10/stages")
                            .contextPath(CONTEXT_PATH))
                    .andExpect(status().isNotFound());

            mockMvc.perform(put(OBSOLETE_BASE_PATH + "/stages/100/verify")
                            .contextPath(CONTEXT_PATH))
                    .andExpect(status().isNotFound());

            mockMvc.perform(put(OBSOLETE_BASE_PATH + "/stages/100/release")
                            .contextPath(CONTEXT_PATH))
                    .andExpect(status().isNotFound());

            mockMvc.perform(put(OBSOLETE_BASE_PATH + "/stages/100/compliance")
                            .contextPath(CONTEXT_PATH)
                            .param("status", "COMPLETED")
                            .param("remarks", "ok")
                            .param("verifiedBy", "officer"))
                    .andExpect(status().isNotFound());
        }

        @Test
        @DisplayName("DisbursementAnalyticsController endpoints still resolve without route conflict")
        void analyticsEndpoints_resolveWithoutConflict() throws Exception {
            given(disbursementAnalyticsService.getAnalytics())
                    .willReturn(DisbursementAnalyticsResponse.builder()
                            .totalSanctioned(new BigDecimal("6000.00"))
                            .totalPlanned(new BigDecimal("6000.00"))
                            .totalReleased(new BigDecimal("2400.00"))
                            .totalRemaining(new BigDecimal("3600.00"))
                            .releasedByScheme(Map.of("PM-KISAN", new BigDecimal("2400.00")))
                            .releasedByState(Map.of("Maharashtra", new BigDecimal("2400.00")))
                            .build());
            given(disbursementExcelExportService.generateExcelReport())
                    .willReturn(new byte[]{1, 2, 3});
            given(disbursementPdfExportService.generatePdfReport())
                    .willReturn(new byte[]{4, 5, 6});

            mockMvc.perform(get(BASE_PATH + "/analytics")
                            .contextPath(CONTEXT_PATH))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalSanctioned").value(6000.00))
                    .andExpect(jsonPath("$.totalReleased").value(2400.00));

            mockMvc.perform(get(BASE_PATH + "/analytics/export/excel")
                            .contextPath(CONTEXT_PATH))
                    .andExpect(status().isOk())
                    .andExpect(content().contentType(
                            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"));

            mockMvc.perform(get(BASE_PATH + "/analytics/export/pdf")
                            .contextPath(CONTEXT_PATH))
                    .andExpect(status().isOk())
                    .andExpect(content().contentType(MediaType.APPLICATION_PDF));
        }
    }

    @Nested
    @DisplayName("GET /disbursements/stages/pending-documents")
    class PendingStageDocuments {

        @Test
        @DisplayName("returns empty list when no unverified Stage 2/3 documents exist")
        void emptyQueue() throws Exception {
            given(beneficiaryDocumentRepository.findPendingStageDocuments()).willReturn(List.of());

            mockMvc.perform(get(BASE_PATH + "/stages/pending-documents")
                            .contextPath(CONTEXT_PATH))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$", hasSize(0)));

            then(schemeApplicationRepository).shouldHaveNoInteractions();
        }

        @Test
        @DisplayName("batch-fetches applications with findAllById and omits beneficiaryId")
        void populatedQueueUsesBatchFetch() throws Exception {
            com.dsgp.beneficiary.entity.BeneficiaryDocument doc1 = com.dsgp.beneficiary.entity.BeneficiaryDocument.builder()
                    .id(11L)
                    .applicationId(101L)
                    .stageNumber(2)
                    .documentType(com.dsgp.beneficiary.entity.DocumentType.STAGE_2_INVOICE)
                    .uploadedAt(LocalDateTime.of(2026, 12, 25, 10, 0))
                    .build();
            com.dsgp.beneficiary.entity.BeneficiaryDocument doc2 = com.dsgp.beneficiary.entity.BeneficiaryDocument.builder()
                    .id(12L)
                    .applicationId(101L)
                    .stageNumber(3)
                    .documentType(com.dsgp.beneficiary.entity.DocumentType.FINAL_COMPLETION_REPORT)
                    .uploadedAt(LocalDateTime.of(2026, 12, 25, 11, 0))
                    .build();

            com.dsgp.beneficiary.entity.Scheme scheme = new com.dsgp.beneficiary.entity.Scheme();
            scheme.setSchemeName("PM-KISAN");
            SchemeApplication app = SchemeApplication.builder()
                    .id(101L)
                    .scheme(scheme)
                    .build();

            given(beneficiaryDocumentRepository.findPendingStageDocuments()).willReturn(List.of(doc1, doc2));
            given(schemeApplicationRepository.findAllById(any())).willReturn(List.of(app));

            mockMvc.perform(get(BASE_PATH + "/stages/pending-documents")
                            .contextPath(CONTEXT_PATH))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$", hasSize(2)))
                    .andExpect(jsonPath("$[0].documentId").value(11))
                    .andExpect(jsonPath("$[0].applicationId").value(101))
                    .andExpect(jsonPath("$[0].stageNumber").value(2))
                    .andExpect(jsonPath("$[0].documentType").value("STAGE_2_INVOICE"))
                    .andExpect(jsonPath("$[0].schemeName").value("PM-KISAN"))
                    .andExpect(jsonPath("$[0].beneficiaryId").doesNotExist())
                    .andExpect(jsonPath("$[1].documentId").value(12))
                    .andExpect(jsonPath("$[1].stageNumber").value(3));

            then(schemeApplicationRepository).should().findAllById(any());
            then(schemeApplicationRepository).should(never()).findById(any());
        }
    }
}
