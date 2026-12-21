package com.dsgp.integration.treasury;

import com.dsgp.application.entity.SchemeApplication;
import com.dsgp.beneficiary.entity.Beneficiary;
import com.dsgp.beneficiary.entity.Scheme;
import com.dsgp.beneficiary.repository.BeneficiaryRepository;
import com.dsgp.beneficiary.repository.SchemeApplicationRepository;
import com.dsgp.beneficiary.repository.SchemeRepository;
import com.dsgp.disbursement.entity.ComplianceStatus;
import com.dsgp.disbursement.entity.DisbursementPlan;
import com.dsgp.disbursement.entity.DisbursementStage;
import com.dsgp.disbursement.entity.DisbursementStageStatus;
import com.dsgp.disbursement.entity.DisbursementStatus;
import com.dsgp.disbursement.entity.DisbursementType;
import com.dsgp.disbursement.repository.DisbursementPlanRepository;
import com.dsgp.disbursement.repository.DisbursementStageRepository;
import com.dsgp.disbursement.service.DisbursementStageService;
import com.dsgp.integration.treasury.client.MockTreasuryClient;
import com.dsgp.integration.treasury.client.TreasuryClient;
import com.dsgp.integration.treasury.dto.TreasuryPaymentRequest;
import com.dsgp.integration.treasury.dto.TreasuryPaymentResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.Connection;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * JPA integration test against the isolated H2 in-memory database
 * ({@code @ActiveProfiles("test")}). Deliberately disables the outer
 * {@code @DataJpaTest} transaction ({@code Propagation.NOT_SUPPORTED}) so real
 * service transaction commits, locking, and unique constraints are verified.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(DisbursementStageService.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@ActiveProfiles("test")
@DisplayName("Phase 3B-2 Disbursement Treasury H2 Integration Tests")
class DisbursementTreasuryIntegrationTest {

    @Autowired
    private DataSource dataSource;

    @Autowired
    private DisbursementStageService disbursementStageService;

    @Autowired
    private DisbursementStageRepository stageRepository;

    @Autowired
    private DisbursementPlanRepository planRepository;

    @Autowired
    private SchemeApplicationRepository applicationRepository;

    @Autowired
    private SchemeRepository schemeRepository;

    @Autowired
    private BeneficiaryRepository beneficiaryRepository;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @MockBean
    private TreasuryClient treasuryClient;

    private DisbursementPlan plan;
    private DisbursementStage stage1;
    private DisbursementStage stage2;

    @BeforeEach
    void setUp() throws Exception {
        try (Connection conn = dataSource.getConnection()) {
            String url = conn.getMetaData().getURL();
            assertThat(url)
                    .as("Integration test must run strictly against H2 in-memory DB, never MySQL")
                    .startsWith("jdbc:h2:mem:");
        }

        cleanUp();
        reset(treasuryClient);

        Beneficiary beneficiary = beneficiaryRepository.save(Beneficiary.builder()
                .fullName("H2 Test Beneficiary")
                .govId("GOV-H2-001")
                .contact("9000000001")
                .email("h2-treasury-" + UUID.randomUUID() + "@test.local")
                .password("encoded-test-password")
                .age(35)
                .address("Test Address")
                .schemeName("PM-KISAN Test")
                .district("Pune")
                .emailVerified(true)
                .build());

        Scheme scheme = new Scheme();
        scheme.setSchemeName("PM-KISAN Test Scheme");
        scheme.setGrantAmount(new BigDecimal("6000.00"));
        scheme.setActive(true);
        scheme = schemeRepository.save(scheme);

        SchemeApplication app = applicationRepository.save(SchemeApplication.builder()
                .beneficiary(beneficiary)
                .scheme(scheme)
                .applicationStatus("APPROVED")
                .requestedAmount(new BigDecimal("6000.00"))
                .sanctionedAmount(new BigDecimal("6000.00"))
                .build());

        plan = planRepository.save(DisbursementPlan.builder()
                .application(app)
                .totalAmount(new BigDecimal("6000.00"))
                .releasedAmount(BigDecimal.ZERO)
                .remainingAmount(new BigDecimal("6000.00"))
                .disbursementType(DisbursementType.STAGED)
                .status(DisbursementStatus.PENDING)
                .build());

        stage1 = stageRepository.save(DisbursementStage.builder()
                .disbursementPlan(plan)
                .stageNumber(1)
                .amount(new BigDecimal("2000.00"))
                .milestone("Stage 1 Milestone")
                .dueDate(LocalDate.now().plusDays(7))
                .status(DisbursementStageStatus.VERIFIED)
                .complianceStatus(ComplianceStatus.COMPLETED)
                .build());

        stage2 = stageRepository.save(DisbursementStage.builder()
                .disbursementPlan(plan)
                .stageNumber(2)
                .amount(new BigDecimal("4000.00"))
                .milestone("Stage 2 Milestone")
                .dueDate(LocalDate.now().plusDays(14))
                .status(DisbursementStageStatus.VERIFIED)
                .complianceStatus(ComplianceStatus.COMPLETED)
                .build());
    }

    @AfterEach
    void tearDown() {
        cleanUp();
    }

    private void cleanUp() {
        stageRepository.deleteAll();
        planRepository.deleteAll();
        applicationRepository.deleteAll();
        schemeRepository.deleteAll();
        beneficiaryRepository.deleteAll();
    }

    @Test
    @DisplayName("Successful mock release commits RELEASED stage, Treasury metadata, and updated plan amounts")
    void successfulRelease_commitsStageAndPlanAmounts() {
        given(treasuryClient.initiatePayment(any(TreasuryPaymentRequest.class)))
                .willReturn(TreasuryPaymentResponse.builder()
                        .treasuryReferenceNo("MOCK-TRY-INT00001")
                        .mode(MockTreasuryClient.MODE_MOCK)
                        .status(MockTreasuryClient.STATUS_MOCK_CONFIRMED)
                        .remarks(MockTreasuryClient.SIMULATED_REMARK)
                        .build());

        disbursementStageService.releaseStage(stage1.getId());

        // Fresh read from H2 outside the service transaction
        DisbursementStage persistedStage = stageRepository.findById(stage1.getId()).orElseThrow();
        DisbursementPlan persistedPlan = planRepository.findById(plan.getId()).orElseThrow();

        assertThat(persistedStage.getStatus()).isEqualTo(DisbursementStageStatus.RELEASED);
        assertThat(persistedStage.getReleasedAt()).isNotNull();
        assertThat(persistedStage.getTreasuryReferenceNo()).isEqualTo("MOCK-TRY-INT00001");
        assertThat(persistedStage.getTreasuryMode()).isEqualTo("MOCK");
        assertThat(persistedStage.getTreasuryStatus()).isEqualTo("MOCK_CONFIRMED");
        assertThat(persistedStage.getTreasuryRemarks()).isEqualTo(MockTreasuryClient.SIMULATED_REMARK);

        assertThat(persistedPlan.getReleasedAmount()).isEqualByComparingTo("2000.00");
        assertThat(persistedPlan.getRemainingAmount()).isEqualByComparingTo("4000.00");
        assertThat(persistedPlan.getStatus()).isEqualTo(DisbursementStatus.PARTIALLY_RELEASED);
    }

    @Test
    @DisplayName("Failed mock release commits FAILED metadata while leaving stage VERIFIED and plan unchanged")
    void failedRelease_persistsFailureMetadataAfterCommit() {
        given(treasuryClient.initiatePayment(any(TreasuryPaymentRequest.class)))
                .willReturn(TreasuryPaymentResponse.builder()
                        .treasuryReferenceNo("MOCK-TRY-FAIL0001")
                        .mode(MockTreasuryClient.MODE_MOCK)
                        .status(MockTreasuryClient.STATUS_FAILED)
                        .remarks(MockTreasuryClient.SIMULATED_FAILURE_REMARK)
                        .build());

        disbursementStageService.releaseStage(stage1.getId());

        // Verify persistence after the service transaction has committed (no outer @Transactional)
        DisbursementStage persistedStage = stageRepository.findById(stage1.getId()).orElseThrow();
        DisbursementPlan persistedPlan = planRepository.findById(plan.getId()).orElseThrow();

        assertThat(persistedStage.getStatus()).isEqualTo(DisbursementStageStatus.VERIFIED);
        assertThat(persistedStage.getReleasedAt()).isNull();
        assertThat(persistedStage.getTreasuryReferenceNo()).isEqualTo("MOCK-TRY-FAIL0001");
        assertThat(persistedStage.getTreasuryMode()).isEqualTo("MOCK");
        assertThat(persistedStage.getTreasuryStatus()).isEqualTo("FAILED");
        assertThat(persistedStage.getTreasuryRemarks()).isEqualTo(MockTreasuryClient.SIMULATED_FAILURE_REMARK);

        assertThat(persistedPlan.getReleasedAmount()).isEqualByComparingTo("0.00");
        assertThat(persistedPlan.getRemainingAmount()).isEqualByComparingTo("6000.00");
        assertThat(persistedPlan.getStatus()).isEqualTo(DisbursementStatus.PENDING);
    }

    @Test
    @DisplayName("Retry after persisted failure succeeds and updates plan amounts cleanly")
    void retryAfterFailure_succeedsAndCommits() {
        given(treasuryClient.initiatePayment(any(TreasuryPaymentRequest.class)))
                .willReturn(TreasuryPaymentResponse.builder()
                        .treasuryReferenceNo("MOCK-TRY-FAIL0002")
                        .mode(MockTreasuryClient.MODE_MOCK)
                        .status(MockTreasuryClient.STATUS_FAILED)
                        .remarks(MockTreasuryClient.SIMULATED_FAILURE_REMARK)
                        .build())
                .willReturn(TreasuryPaymentResponse.builder()
                        .treasuryReferenceNo("MOCK-TRY-OK000002")
                        .mode(MockTreasuryClient.MODE_MOCK)
                        .status(MockTreasuryClient.STATUS_MOCK_CONFIRMED)
                        .remarks(MockTreasuryClient.SIMULATED_REMARK)
                        .build());

        disbursementStageService.releaseStage(stage1.getId());
        assertThat(stageRepository.findById(stage1.getId()).orElseThrow().getTreasuryStatus())
                .isEqualTo("FAILED");

        disbursementStageService.releaseStage(stage1.getId());

        DisbursementStage persistedStage = stageRepository.findById(stage1.getId()).orElseThrow();
        DisbursementPlan persistedPlan = planRepository.findById(plan.getId()).orElseThrow();

        assertThat(persistedStage.getStatus()).isEqualTo(DisbursementStageStatus.RELEASED);
        assertThat(persistedStage.getTreasuryReferenceNo()).isEqualTo("MOCK-TRY-OK000002");
        assertThat(persistedStage.getTreasuryStatus()).isEqualTo("MOCK_CONFIRMED");
        assertThat(persistedPlan.getReleasedAmount()).isEqualByComparingTo("2000.00");
        assertThat(persistedPlan.getRemainingAmount()).isEqualByComparingTo("4000.00");
        assertThat(persistedPlan.getStatus()).isEqualTo(DisbursementStatus.PARTIALLY_RELEASED);
    }

    @Test
    @DisplayName("Duplicate release on already RELEASED stage is rejected without invoking TreasuryClient")
    void duplicateRelease_isRejected() {
        given(treasuryClient.initiatePayment(any(TreasuryPaymentRequest.class)))
                .willReturn(TreasuryPaymentResponse.builder()
                        .treasuryReferenceNo("MOCK-TRY-DUP00001")
                        .mode(MockTreasuryClient.MODE_MOCK)
                        .status(MockTreasuryClient.STATUS_MOCK_CONFIRMED)
                        .remarks(MockTreasuryClient.SIMULATED_REMARK)
                        .build());

        disbursementStageService.releaseStage(stage1.getId());
        reset(treasuryClient);

        assertThatThrownBy(() -> disbursementStageService.releaseStage(stage1.getId()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already been released");

        verifyNoInteractions(treasuryClient);
    }

    @Test
    @DisplayName("Database UNIQUE constraint rejects duplicate treasury_reference_no values across stages")
    void uniqueConstraint_rejectsDuplicateTreasuryReference() {
        stage1.setTreasuryReferenceNo("MOCK-TRY-UNIQ0001");
        stageRepository.saveAndFlush(stage1);

        stage2.setTreasuryReferenceNo("MOCK-TRY-UNIQ0001");
        assertThatThrownBy(() -> stageRepository.saveAndFlush(stage2))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("findByIdForUpdate executes pessimistic write lock query successfully on H2")
    void findByIdForUpdate_executesWithinTransaction() {
        DisbursementStage locked = transactionTemplate.execute(
                status -> stageRepository.findByIdForUpdate(stage1.getId()).orElseThrow()
        );

        assertThat(locked).isNotNull();
        assertThat(locked.getId()).isEqualTo(stage1.getId());
        assertThat(locked.getStatus()).isEqualTo(DisbursementStageStatus.VERIFIED);
    }
}
