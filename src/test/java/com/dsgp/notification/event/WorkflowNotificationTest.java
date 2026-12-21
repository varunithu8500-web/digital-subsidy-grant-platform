package com.dsgp.notification.event;

import com.dsgp.application.dto.ApplicationRequest;
import com.dsgp.application.entity.SchemeApplication;
import com.dsgp.application.exception.ApplicationException;
import com.dsgp.application.service.ApplicationServiceImpl;
import com.dsgp.authentication.entity.Officer;
import com.dsgp.authentication.entity.OfficerRole;
import com.dsgp.authentication.repository.OfficerRepository;
import com.dsgp.beneficiary.entity.Beneficiary;
import com.dsgp.beneficiary.entity.Scheme;
import com.dsgp.beneficiary.repository.BeneficiaryDocumentRepository;
import com.dsgp.beneficiary.repository.BeneficiaryRepository;
import com.dsgp.beneficiary.repository.SchemeApplicationRepository;
import com.dsgp.beneficiary.repository.SchemeRepository;
import com.dsgp.disbursement.entity.ComplianceStatus;
import com.dsgp.disbursement.entity.DisbursementPlan;
import com.dsgp.disbursement.entity.DisbursementStage;
import com.dsgp.disbursement.entity.DisbursementStageStatus;
import com.dsgp.disbursement.entity.DisbursementStatus;
import com.dsgp.disbursement.repository.DisbursementPlanRepository;
import com.dsgp.disbursement.repository.DisbursementStageRepository;
import com.dsgp.disbursement.service.DisbursementPlanService;
import com.dsgp.disbursement.service.DisbursementStageService;
import com.dsgp.eligibility.dto.EligibilityCheckRequest;
import com.dsgp.eligibility.dto.EligibilityResultResponse;
import com.dsgp.eligibility.entity.EligibilityResult;
import com.dsgp.eligibility.entity.EligibilityStatus;
import com.dsgp.eligibility.repository.EligibilityResultRepository;
import com.dsgp.eligibility.service.EligibilityService;
import com.dsgp.integration.treasury.client.MockTreasuryClient;
import com.dsgp.integration.treasury.client.TreasuryClient;
import com.dsgp.integration.treasury.dto.TreasuryPaymentRequest;
import com.dsgp.integration.treasury.dto.TreasuryPaymentResponse;
import com.dsgp.notification.entity.NotificationType;
import com.dsgp.notification.service.NotificationService;
import com.dsgp.verification.dto.VerificationActionRequest;
import com.dsgp.verification.entity.VerificationStage;
import com.dsgp.verification.exception.InvalidVerificationTransitionException;
import com.dsgp.verification.repository.VerificationCriterionRepository;
import com.dsgp.verification.repository.VerificationRecordRepository;
import com.dsgp.verification.service.VerificationService;
import com.dsgp.verification.service.VerificationServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;

@ExtendWith(MockitoExtension.class)
@DisplayName("Workflow notifications (AFTER_COMMIT + REQUIRES_NEW)")
class WorkflowNotificationTest {

    @Mock private NotificationService notificationService;
    @Mock private ApplicationEventPublisher eventPublisher;

    @Mock private BeneficiaryRepository beneficiaryRepository;
    @Mock private SchemeRepository schemeRepository;
    @Mock private EligibilityResultRepository eligibilityResultRepository;
    @Mock private EligibilityService eligibilityService;
    @Mock private SchemeApplicationRepository applicationRepository;
    @Mock private VerificationService verificationService;

    @Mock private OfficerRepository officerRepository;
    @Mock private VerificationRecordRepository verificationRecordRepository;
    @Mock private VerificationCriterionRepository verificationCriterionRepository;
    @Mock private BeneficiaryDocumentRepository documentRepository;
    @Mock private DisbursementPlanService disbursementPlanService;

    @Mock private DisbursementPlanRepository planRepository;
    @Mock private DisbursementStageRepository stageRepository;
    @Mock private TreasuryClient treasuryClient;

    // ── Listener contract & failure isolation ─────────────────────────────────

    @Test
    @DisplayName("Listener uses AFTER_COMMIT and REQUIRES_NEW and delegates to NotificationService")
    void listener_annotationsAndDelegation() throws NoSuchMethodException {
        Method handler = WorkflowNotificationListener.class
                .getMethod("onWorkflowNotification", WorkflowNotificationEvent.class);

        TransactionalEventListener eventListener = handler.getAnnotation(TransactionalEventListener.class);
        assertThat(eventListener).isNotNull();
        assertThat(eventListener.phase()).isEqualTo(TransactionPhase.AFTER_COMMIT);

        Transactional tx = handler.getAnnotation(Transactional.class);
        assertThat(tx).isNotNull();
        assertThat(tx.propagation()).isEqualTo(Propagation.REQUIRES_NEW);

        WorkflowNotificationListener listener = new WorkflowNotificationListener(notificationService);
        WorkflowNotificationEvent event = new WorkflowNotificationEvent(
                101, 50L, 2, NotificationType.DISBURSEMENT_UPDATE, "Stage 2 Released", "Released"
        );
        listener.onWorkflowNotification(event);

        then(notificationService).should().createNotification(
                101, 50L, 2, NotificationType.DISBURSEMENT_UPDATE, "Stage 2 Released", "Released"
        );
    }

    @Test
    @DisplayName("Listener catches notification persistence errors without propagating")
    void listener_swallowsPersistenceFailure() {
        WorkflowNotificationListener listener = new WorkflowNotificationListener(notificationService);
        WorkflowNotificationEvent event = new WorkflowNotificationEvent(
                101, 50L, null, NotificationType.APPLICATION_UPDATE, "Submitted", "Body"
        );
        doThrow(new RuntimeException("DB unavailable"))
                .when(notificationService)
                .createNotification(any(), any(), any(), any(), anyString(), anyString());

        assertThatCode(() -> listener.onWorkflowNotification(event)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("Listener safely ignores null event")
    void listener_ignoresNull() {
        WorkflowNotificationListener listener = new WorkflowNotificationListener(notificationService);
        assertThatCode(() -> listener.onWorkflowNotification(null)).doesNotThrowAnyException();
        then(notificationService).shouldHaveNoInteractions();
    }

    // ── Application submission & resubmission ─────────────────────────────────

    @Test
    @DisplayName("Initial submission publishes APPLICATION_UPDATE event")
    void applicationSubmit_publishesNotification() {
        ApplicationServiceImpl service = new ApplicationServiceImpl(
                beneficiaryRepository, schemeRepository, eligibilityResultRepository,
                eligibilityService, applicationRepository, verificationService
        );
        ReflectionTestUtils.setField(service, "rejectionCoolingPeriodDays", 30);
        ReflectionTestUtils.setField(service, "eventPublisher", eventPublisher);

        Beneficiary beneficiary = Beneficiary.builder().id(101).fullName("Test User").build();
        Scheme scheme = new Scheme();
        scheme.setId(1L);
        scheme.setSchemeName("PM-KISAN Samman Nidhi");
        scheme.setGrantAmount(new BigDecimal("6000.00"));

        EligibilityResultResponse elig = EligibilityResultResponse.builder()
                .beneficiaryId(101).schemeId(1L).totalScore(75)
                .eligibilityStatus(EligibilityStatus.ELIGIBLE).eligible(true).build();

        ApplicationRequest req = new ApplicationRequest();
        req.setBeneficiaryId(101);
        req.setSchemeId(1L);
        req.setRequestedAmount(new BigDecimal("5000.00"));

        given(beneficiaryRepository.findById(101)).willReturn(Optional.of(beneficiary));
        given(schemeRepository.findById(1L)).willReturn(Optional.of(scheme));
        given(eligibilityService.checkEligibility(any(EligibilityCheckRequest.class))).willReturn(elig);
        given(applicationRepository.findByBeneficiaryIdAndSchemeId(101, 1L)).willReturn(Optional.empty());
        given(applicationRepository.save(any(SchemeApplication.class))).willAnswer(inv -> {
            SchemeApplication a = inv.getArgument(0);
            a.setId(10L);
            return a;
        });

        service.submitApplication(req);

        WorkflowNotificationEvent event = captureEvent();
        assertThat(event.beneficiaryId()).isEqualTo(101);
        assertThat(event.applicationId()).isEqualTo(10L);
        assertThat(event.stageNumber()).isNull();
        assertThat(event.type()).isEqualTo(NotificationType.APPLICATION_UPDATE);
        assertThat(event.title()).isEqualTo("Application Submitted");
    }

    @Test
    @DisplayName("Resubmission after cooling period publishes Application Resubmitted event")
    void applicationResubmit_publishesNotification() {
        ApplicationServiceImpl service = new ApplicationServiceImpl(
                beneficiaryRepository, schemeRepository, eligibilityResultRepository,
                eligibilityService, applicationRepository, verificationService
        );
        ReflectionTestUtils.setField(service, "rejectionCoolingPeriodDays", 30);
        ReflectionTestUtils.setField(service, "eventPublisher", eventPublisher);

        Beneficiary beneficiary = Beneficiary.builder().id(101).fullName("Test User").build();
        Scheme scheme = new Scheme();
        scheme.setId(1L);
        scheme.setSchemeName("PM-KISAN Samman Nidhi");
        scheme.setGrantAmount(new BigDecimal("6000.00"));

        SchemeApplication rejected = SchemeApplication.builder()
                .id(12L).beneficiary(beneficiary).scheme(scheme)
                .applicationStatus("REJECTED")
                .rejectedAt(LocalDateTime.now().minusDays(40))
                .build();

        EligibilityResultResponse elig = EligibilityResultResponse.builder()
                .beneficiaryId(101).schemeId(1L).totalScore(75)
                .eligibilityStatus(EligibilityStatus.ELIGIBLE).eligible(true).build();

        ApplicationRequest req = new ApplicationRequest();
        req.setBeneficiaryId(101);
        req.setSchemeId(1L);
        req.setRequestedAmount(new BigDecimal("4000.00"));

        given(beneficiaryRepository.findById(101)).willReturn(Optional.of(beneficiary));
        given(schemeRepository.findById(1L)).willReturn(Optional.of(scheme));
        given(eligibilityService.checkEligibility(any(EligibilityCheckRequest.class))).willReturn(elig);
        given(applicationRepository.findByBeneficiaryIdAndSchemeId(101, 1L)).willReturn(Optional.of(rejected));
        given(applicationRepository.save(any(SchemeApplication.class))).willAnswer(inv -> inv.getArgument(0));

        service.submitApplication(req);

        WorkflowNotificationEvent event = captureEvent();
        assertThat(event.beneficiaryId()).isEqualTo(101);
        assertThat(event.applicationId()).isEqualTo(12L);
        assertThat(event.type()).isEqualTo(NotificationType.APPLICATION_UPDATE);
        assertThat(event.title()).isEqualTo("Application Resubmitted");
    }

    @Test
    @DisplayName("Failed ineligible submission publishes no notification")
    void applicationSubmitFailed_noNotification() {
        ApplicationServiceImpl service = new ApplicationServiceImpl(
                beneficiaryRepository, schemeRepository, eligibilityResultRepository,
                eligibilityService, applicationRepository, verificationService
        );
        ReflectionTestUtils.setField(service, "rejectionCoolingPeriodDays", 30);
        ReflectionTestUtils.setField(service, "eventPublisher", eventPublisher);

        Beneficiary beneficiary = Beneficiary.builder().id(101).fullName("Test User").build();
        Scheme scheme = new Scheme();
        scheme.setId(1L);
        scheme.setSchemeName("PM-KISAN Samman Nidhi");
        scheme.setGrantAmount(new BigDecimal("6000.00"));

        EligibilityResultResponse inelig = EligibilityResultResponse.builder()
                .beneficiaryId(101).schemeId(1L).totalScore(40)
                .eligibilityStatus(EligibilityStatus.INELIGIBLE).eligible(false).build();

        ApplicationRequest req = new ApplicationRequest();
        req.setBeneficiaryId(101);
        req.setSchemeId(1L);
        req.setRequestedAmount(new BigDecimal("4000.00"));

        given(beneficiaryRepository.findById(101)).willReturn(Optional.of(beneficiary));
        given(schemeRepository.findById(1L)).willReturn(Optional.of(scheme));
        given(eligibilityService.checkEligibility(any(EligibilityCheckRequest.class))).willReturn(inelig);

        assertThatThrownBy(() -> service.submitApplication(req))
                .isInstanceOf(ApplicationException.class);
        then(eventPublisher).shouldHaveNoInteractions();
    }

    // ── Verification decisions & correction request ───────────────────────────

    @Test
    @DisplayName("requestCorrection publishes DOCUMENT_REQUEST with remarks")
    void requestCorrection_publishesDocumentRequest() {
        VerificationServiceImpl service = verificationService();
        SchemeApplication app = application(20L, "UNDER_REVIEW");
        Officer officer = officer("field.officer1", OfficerRole.FIELD_OFFICER);

        given(applicationRepository.findById(20L)).willReturn(Optional.of(app));
        given(officerRepository.findByUsername("field.officer1")).willReturn(Optional.of(officer));
        given(applicationRepository.save(any())).willAnswer(inv -> inv.getArgument(0));
        given(verificationRecordRepository.findBySchemeApplicationIdOrderByPerformedAtAsc(20L)).willReturn(List.of());

        VerificationActionRequest req = actionReq("field.officer1", "Upload clearer income certificate");
        service.requestCorrection(20L, req);

        WorkflowNotificationEvent event = captureEvent();
        assertThat(event.beneficiaryId()).isEqualTo(101);
        assertThat(event.applicationId()).isEqualTo(20L);
        assertThat(event.type()).isEqualTo(NotificationType.DOCUMENT_REQUEST);
        assertThat(event.message()).contains("Upload clearer income certificate");
    }

    @Test
    @DisplayName("Field approve/reject publish APPLICATION_UPDATE")
    void fieldDecisions_publishNotifications() {
        VerificationServiceImpl service = verificationService();
        Officer fieldOfficer = officer("field.officer1", OfficerRole.FIELD_OFFICER);
        given(officerRepository.findByUsername("field.officer1")).willReturn(Optional.of(fieldOfficer));
        given(applicationRepository.save(any())).willAnswer(inv -> inv.getArgument(0));
        given(verificationRecordRepository.findBySchemeApplicationIdOrderByPerformedAtAsc(any())).willReturn(List.of());

        // Approve
        SchemeApplication app1 = application(21L, "UNDER_REVIEW");
        given(applicationRepository.findById(21L)).willReturn(Optional.of(app1));
        given(verificationCriterionRepository.findBySchemeApplicationIdAndStageOrderByIdAsc(21L, VerificationStage.FIELD))
                .willReturn(List.of(verifiedCriterion(VerificationStage.FIELD)));
        given(eligibilityResultRepository.findByBeneficiaryIdAndSchemeId(101, 2L))
                .willReturn(Optional.of(EligibilityResult.builder().totalScore(75).build()));

        service.approveAtField(21L, actionReq("field.officer1", "Documents verified"));

        // Reject
        SchemeApplication app2 = application(22L, "UNDER_REVIEW");
        given(applicationRepository.findById(22L)).willReturn(Optional.of(app2));
        service.rejectAtField(22L, actionReq("field.officer1", "Mismatch in land record"));

        ArgumentCaptor<WorkflowNotificationEvent> captor = ArgumentCaptor.forClass(WorkflowNotificationEvent.class);
        then(eventPublisher).should(org.mockito.Mockito.times(2)).publishEvent(captor.capture());

        List<WorkflowNotificationEvent> events = captor.getAllValues();
        assertThat(events.get(0).type()).isEqualTo(NotificationType.APPLICATION_UPDATE);
        assertThat(events.get(0).title()).isEqualTo("Field Verification Approved");
        assertThat(events.get(1).type()).isEqualTo(NotificationType.APPLICATION_UPDATE);
        assertThat(events.get(1).title()).isEqualTo("Application Rejected at Field Review");
        assertThat(events.get(1).message()).contains("Mismatch in land record");
    }

    @Test
    @DisplayName("District approve/reject publish APPLICATION_UPDATE")
    void districtDecisions_publishNotifications() {
        VerificationServiceImpl service = verificationService();
        Officer districtOfficer = officer("district.officer1", OfficerRole.DISTRICT_OFFICER);
        given(officerRepository.findByUsername("district.officer1")).willReturn(Optional.of(districtOfficer));
        given(applicationRepository.save(any())).willAnswer(inv -> inv.getArgument(0));
        given(verificationRecordRepository.findBySchemeApplicationIdOrderByPerformedAtAsc(any())).willReturn(List.of());

        SchemeApplication app1 = application(23L, "ESCALATED");
        given(applicationRepository.findById(23L)).willReturn(Optional.of(app1));
        given(verificationCriterionRepository.findBySchemeApplicationIdAndStageOrderByIdAsc(23L, VerificationStage.DISTRICT))
                .willReturn(List.of(verifiedCriterion(VerificationStage.DISTRICT)));
        service.approveAtDistrict(23L, actionReq("district.officer1", "Approved at district"));

        SchemeApplication app2 = application(24L, "DISTRICT_REVIEW");
        given(applicationRepository.findById(24L)).willReturn(Optional.of(app2));
        service.rejectAtDistrict(24L, actionReq("district.officer1", "Outside district criteria"));

        ArgumentCaptor<WorkflowNotificationEvent> captor = ArgumentCaptor.forClass(WorkflowNotificationEvent.class);
        then(eventPublisher).should(org.mockito.Mockito.times(2)).publishEvent(captor.capture());

        List<WorkflowNotificationEvent> events = captor.getAllValues();
        assertThat(events.get(0).title()).isEqualTo("District Verification Approved");
        assertThat(events.get(1).title()).isEqualTo("Application Rejected at District Review");
        assertThat(events.get(1).message()).contains("Outside district criteria");
    }

    @Test
    @DisplayName("Finance approve/reject publish APPLICATION_UPDATE and invalid transition publishes nothing")
    void financeDecisions_publishNotificationsAndInvalidSkipped() {
        VerificationServiceImpl service = verificationService();
        Officer financeOfficer = officer("finance.approver1", OfficerRole.FINANCE_APPROVER);
        given(officerRepository.findByUsername("finance.approver1")).willReturn(Optional.of(financeOfficer));
        given(applicationRepository.save(any())).willAnswer(inv -> inv.getArgument(0));
        given(verificationRecordRepository.findBySchemeApplicationIdOrderByPerformedAtAsc(any())).willReturn(List.of());

        SchemeApplication app1 = application(25L, "DISTRICT_APPROVED");
        given(applicationRepository.findById(25L)).willReturn(Optional.of(app1));
        given(verificationCriterionRepository.findBySchemeApplicationIdAndStageOrderByIdAsc(25L, VerificationStage.FINANCE))
                .willReturn(List.of(verifiedCriterion(VerificationStage.FINANCE)));
        VerificationActionRequest approveReq = actionReq("finance.approver1", "Budget cleared");
        approveReq.setSanctionedAmount(new BigDecimal("25000.00"));
        service.approveAtFinance(25L, approveReq);

        SchemeApplication app2 = application(26L, "DISTRICT_APPROVED");
        given(applicationRepository.findById(26L)).willReturn(Optional.of(app2));
        service.rejectAtFinance(26L, actionReq("finance.approver1", "Insufficient budget"));

        SchemeApplication invalidApp = application(27L, "PENDING");
        given(applicationRepository.findById(27L)).willReturn(Optional.of(invalidApp));
        assertThatThrownBy(() -> service.rejectAtFinance(27L, actionReq("finance.approver1", "Nope")))
                .isInstanceOf(InvalidVerificationTransitionException.class);

        ArgumentCaptor<WorkflowNotificationEvent> captor = ArgumentCaptor.forClass(WorkflowNotificationEvent.class);
        then(eventPublisher).should(org.mockito.Mockito.times(2)).publishEvent(captor.capture());

        List<WorkflowNotificationEvent> events = captor.getAllValues();
        assertThat(events.get(0).title()).isEqualTo("Application Approved");
        assertThat(events.get(0).message()).contains("25000.00");
        assertThat(events.get(1).title()).isEqualTo("Application Rejected at Finance Review");
        assertThat(events.get(1).message()).contains("Insufficient budget");
    }

    // ── Disbursement stage release ────────────────────────────────────────────

    @Test
    @DisplayName("Successful MOCK Treasury release publishes DISBURSEMENT_UPDATE with simulated note")
    void releaseStage_mockSuccess_publishesNotification() {
        DisbursementStageService service = new DisbursementStageService(planRepository, stageRepository);
        ReflectionTestUtils.setField(service, "treasuryClient", treasuryClient);
        ReflectionTestUtils.setField(service, "eventPublisher", eventPublisher);

        DisbursementStage stage = verifiedStage(100L, 1, new BigDecimal("10000.00"));
        given(stageRepository.findByIdForUpdate(100L)).willReturn(Optional.of(stage));
        given(treasuryClient.initiatePayment(any(TreasuryPaymentRequest.class))).willReturn(
                TreasuryPaymentResponse.builder()
                        .treasuryReferenceNo("MOCK-TRY-ABCD1234")
                        .mode(MockTreasuryClient.MODE_MOCK)
                        .status(MockTreasuryClient.STATUS_MOCK_CONFIRMED)
                        .remarks(MockTreasuryClient.SIMULATED_REMARK)
                        .build()
        );
        given(stageRepository.existsByTreasuryReferenceNo("MOCK-TRY-ABCD1234")).willReturn(false);
        given(planRepository.save(any())).willAnswer(inv -> inv.getArgument(0));
        given(stageRepository.save(any())).willAnswer(inv -> inv.getArgument(0));

        service.releaseStage(100L);

        WorkflowNotificationEvent event = captureEvent();
        assertThat(event.beneficiaryId()).isEqualTo(101);
        assertThat(event.applicationId()).isEqualTo(30L);
        assertThat(event.stageNumber()).isEqualTo(1);
        assertThat(event.type()).isEqualTo(NotificationType.DISBURSEMENT_UPDATE);
        assertThat(event.message()).contains("10000.00", "MOCK-TRY-ABCD1234", "SIMULATED");
    }

    @Test
    @DisplayName("FAILED Treasury release publishes NO notification")
    void releaseStage_mockFailure_noNotification() {
        DisbursementStageService service = new DisbursementStageService(planRepository, stageRepository);
        ReflectionTestUtils.setField(service, "treasuryClient", treasuryClient);
        ReflectionTestUtils.setField(service, "eventPublisher", eventPublisher);

        DisbursementStage stage = verifiedStage(101L, 1, new BigDecimal("10000.00"));
        given(stageRepository.findByIdForUpdate(101L)).willReturn(Optional.of(stage));
        given(treasuryClient.initiatePayment(any(TreasuryPaymentRequest.class))).willReturn(
                TreasuryPaymentResponse.builder()
                        .treasuryReferenceNo("MOCK-TRY-FAIL1234")
                        .mode(MockTreasuryClient.MODE_MOCK)
                        .status(MockTreasuryClient.STATUS_FAILED)
                        .remarks(MockTreasuryClient.SIMULATED_FAILURE_REMARK)
                        .build()
        );
        given(stageRepository.existsByTreasuryReferenceNo("MOCK-TRY-FAIL1234")).willReturn(false);
        given(stageRepository.save(any())).willAnswer(inv -> inv.getArgument(0));

        service.releaseStage(101L);

        then(eventPublisher).should(never()).publishEvent(any());
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private WorkflowNotificationEvent captureEvent() {
        ArgumentCaptor<WorkflowNotificationEvent> captor = ArgumentCaptor.forClass(WorkflowNotificationEvent.class);
        then(eventPublisher).should().publishEvent(captor.capture());
        return captor.getValue();
    }

    private VerificationServiceImpl verificationService() {
        VerificationServiceImpl service = new VerificationServiceImpl(
                applicationRepository, officerRepository, eligibilityResultRepository,
                verificationRecordRepository, verificationCriterionRepository,
                documentRepository, disbursementPlanService
        );
        ReflectionTestUtils.setField(service, "eventPublisher", eventPublisher);
        return service;
    }

    private SchemeApplication application(Long id, String status) {
        Beneficiary beneficiary = Beneficiary.builder().id(101).fullName("Test Beneficiary").build();
        Scheme scheme = new Scheme();
        scheme.setId(2L);
        scheme.setSchemeName("National Scholarship Portal");
        scheme.setGrantAmount(new BigDecimal("50000.00"));
        return SchemeApplication.builder()
                .id(id).beneficiary(beneficiary).scheme(scheme)
                .applicationStatus(status).build();
    }

    private Officer officer(String username, OfficerRole role) {
        return Officer.builder().id(1L).username(username).role(role).active(true).build();
    }

    private VerificationActionRequest actionReq(String performedBy, String remarks) {
        VerificationActionRequest req = new VerificationActionRequest();
        req.setPerformedBy(performedBy);
        req.setRemarks(remarks);
        return req;
    }

    private com.dsgp.verification.entity.VerificationCriterion verifiedCriterion(VerificationStage stage) {
        return com.dsgp.verification.entity.VerificationCriterion.builder()
                .stage(stage)
                .criterionCode("TEST_CHECK")
                .criterionName("Test Check")
                .status(com.dsgp.verification.entity.VerificationCriterionStatus.VERIFIED)
                .build();
    }

    private DisbursementStage verifiedStage(Long stageId, int stageNumber, BigDecimal amount) {
        SchemeApplication app = application(30L, "APPROVED");
        DisbursementPlan plan = DisbursementPlan.builder()
                .id(1L).application(app)
                .totalAmount(new BigDecimal("20000.00"))
                .releasedAmount(BigDecimal.ZERO)
                .remainingAmount(new BigDecimal("20000.00"))
                .status(DisbursementStatus.PENDING)
                .build();
        return DisbursementStage.builder()
                .id(stageId).disbursementPlan(plan)
                .stageNumber(stageNumber).amount(amount)
                .milestone("Milestone " + stageNumber)
                .dueDate(LocalDate.now().plusDays(10))
                .status(DisbursementStageStatus.VERIFIED)
                .complianceStatus(ComplianceStatus.COMPLETED)
                .build();
    }
}
