package com.dsgp.integration.treasury;

import com.dsgp.application.entity.SchemeApplication;
import com.dsgp.beneficiary.entity.Scheme;
import com.dsgp.disbursement.entity.ComplianceStatus;
import com.dsgp.disbursement.entity.DisbursementPlan;
import com.dsgp.disbursement.entity.DisbursementStage;
import com.dsgp.disbursement.entity.DisbursementStageStatus;
import com.dsgp.disbursement.entity.DisbursementStatus;
import com.dsgp.disbursement.repository.DisbursementPlanRepository;
import com.dsgp.disbursement.repository.DisbursementStageRepository;
import com.dsgp.disbursement.service.DisbursementStageService;
import com.dsgp.integration.treasury.client.MockTreasuryClient;
import com.dsgp.integration.treasury.client.TreasuryClient;
import com.dsgp.integration.treasury.dto.TreasuryPaymentRequest;
import com.dsgp.integration.treasury.dto.TreasuryPaymentResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("Phase 3B-2 MockTreasuryClient & DisbursementStageService Integration")
class MockTreasuryClientTest {

    @Mock
    private DisbursementPlanRepository planRepository;

    @Mock
    private DisbursementStageRepository stageRepository;

    @Mock
    private TreasuryClient treasuryClient;

    private DisbursementStage verifiedStage(BigDecimal totalAmount, BigDecimal releasedAmount, BigDecimal stageAmount) {
        Scheme scheme = new Scheme();
        scheme.setSchemeName("PM-KISAN");

        SchemeApplication app = SchemeApplication.builder()
                .id(10L)
                .scheme(scheme)
                .build();

        DisbursementPlan plan = DisbursementPlan.builder()
                .id(5L)
                .application(app)
                .totalAmount(totalAmount)
                .releasedAmount(releasedAmount)
                .remainingAmount(totalAmount.subtract(releasedAmount))
                .status(DisbursementStatus.PENDING)
                .build();

        return DisbursementStage.builder()
                .id(1L)
                .disbursementPlan(plan)
                .stageNumber(1)
                .amount(stageAmount)
                .milestone("Stage 1")
                .dueDate(LocalDate.now().plusDays(5))
                .status(DisbursementStageStatus.VERIFIED)
                .complianceStatus(ComplianceStatus.COMPLETED)
                .build();
    }

    @Test
    @DisplayName("MockTreasuryClient generates unique MOCK-TRY-XXXXXXXX references and MOCK_CONFIRMED status")
    void mockClient_generatesUniqueConfirmedReferences() {
        MockTreasuryClient client = new MockTreasuryClient();
        TreasuryPaymentRequest req = TreasuryPaymentRequest.builder()
                .stageId(1L)
                .applicationId(10L)
                .stageNumber(1)
                .amount(new BigDecimal("2000.00"))
                .build();

        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 200; i++) {
            TreasuryPaymentResponse res = client.initiatePayment(req);
            assertThat(res.getTreasuryReferenceNo()).matches("^MOCK-TRY-[A-HJ-NP-Z2-9]{8}$");
            assertThat(res.getMode()).isEqualTo("MOCK");
            assertThat(res.getStatus()).isEqualTo("MOCK_CONFIRMED");
            assertThat(res.getRemarks()).isEqualTo(MockTreasuryClient.SIMULATED_REMARK);
            seen.add(res.getTreasuryReferenceNo());
        }
        assertThat(seen).hasSize(200);
    }

    @Test
    @DisplayName("MockTreasuryClient returns FAILED with simulated failure remark when failure mode is enabled")
    void mockClient_simulatedFailure() {
        MockTreasuryClient client = new MockTreasuryClient();
        ReflectionTestUtils.setField(client, "simulateFailure", true);

        TreasuryPaymentResponse res = client.initiatePayment(
                TreasuryPaymentRequest.builder().stageId(1L).amount(new BigDecimal("1000.00")).build()
        );

        assertThat(res.getMode()).isEqualTo("MOCK");
        assertThat(res.getStatus()).isEqualTo("FAILED");
        assertThat(res.getRemarks()).contains("SIMULATED FAILURE").contains("NO REAL FUNDS TRANSFERRED");
        assertThat(res.getTreasuryReferenceNo()).startsWith("MOCK-TRY-");
    }

    @Test
    @DisplayName("Successful mock release updates stage to RELEASED, sets metadata, and updates plan amounts")
    void releaseStage_mockSuccessUpdatesStageAndPlan() {
        DisbursementStageService service = new DisbursementStageService(planRepository, stageRepository);
        ReflectionTestUtils.setField(service, "treasuryClient", treasuryClient);

        DisbursementStage stage = verifiedStage(
                new BigDecimal("6000.00"),
                BigDecimal.ZERO,
                new BigDecimal("2000.00")
        );

        given(stageRepository.findByIdForUpdate(1L)).willReturn(Optional.of(stage));
        given(treasuryClient.initiatePayment(any(TreasuryPaymentRequest.class))).willReturn(
                TreasuryPaymentResponse.builder()
                        .treasuryReferenceNo("MOCK-TRY-ABCD2345")
                        .mode("MOCK")
                        .status("MOCK_CONFIRMED")
                        .remarks(MockTreasuryClient.SIMULATED_REMARK)
                        .build()
        );
        given(stageRepository.existsByTreasuryReferenceNo("MOCK-TRY-ABCD2345")).willReturn(false);
        given(stageRepository.save(any(DisbursementStage.class))).willAnswer(inv -> inv.getArgument(0));

        DisbursementStage result = service.releaseStage(1L);

        assertThat(result.getStatus()).isEqualTo(DisbursementStageStatus.RELEASED);
        assertThat(result.getReleasedAt()).isNotNull();
        assertThat(result.getTreasuryReferenceNo()).isEqualTo("MOCK-TRY-ABCD2345");
        assertThat(result.getTreasuryMode()).isEqualTo("MOCK");
        assertThat(result.getTreasuryStatus()).isEqualTo("MOCK_CONFIRMED");
        assertThat(result.getTreasuryRemarks()).isEqualTo(MockTreasuryClient.SIMULATED_REMARK);

        DisbursementPlan plan = stage.getDisbursementPlan();
        assertThat(plan.getReleasedAmount()).isEqualByComparingTo("2000.00");
        assertThat(plan.getRemainingAmount()).isEqualByComparingTo("4000.00");
        assertThat(plan.getStatus()).isEqualTo(DisbursementStatus.PARTIALLY_RELEASED);
        verify(planRepository).save(plan);
    }

    @Test
    @DisplayName("Failed mock release persists failure metadata, keeps stage VERIFIED, and leaves plan amounts unchanged")
    void releaseStage_mockFailureKeepsVerifiedAndLeavesPlanUnchanged() {
        DisbursementStageService service = new DisbursementStageService(planRepository, stageRepository);
        ReflectionTestUtils.setField(service, "treasuryClient", treasuryClient);

        DisbursementStage stage = verifiedStage(
                new BigDecimal("6000.00"),
                new BigDecimal("1000.00"),
                new BigDecimal("2000.00")
        );

        given(stageRepository.findByIdForUpdate(1L)).willReturn(Optional.of(stage));
        given(treasuryClient.initiatePayment(any(TreasuryPaymentRequest.class))).willReturn(
                TreasuryPaymentResponse.builder()
                        .treasuryReferenceNo("MOCK-TRY-FAIL9999")
                        .mode("MOCK")
                        .status("FAILED")
                        .remarks(MockTreasuryClient.SIMULATED_FAILURE_REMARK)
                        .build()
        );
        given(stageRepository.existsByTreasuryReferenceNo("MOCK-TRY-FAIL9999")).willReturn(false);
        given(stageRepository.save(any(DisbursementStage.class))).willAnswer(inv -> inv.getArgument(0));

        DisbursementStage result = service.releaseStage(1L);

        assertThat(result.getStatus()).isEqualTo(DisbursementStageStatus.VERIFIED);
        assertThat(result.getReleasedAt()).isNull();
        assertThat(result.getTreasuryReferenceNo()).isEqualTo("MOCK-TRY-FAIL9999");
        assertThat(result.getTreasuryMode()).isEqualTo("MOCK");
        assertThat(result.getTreasuryStatus()).isEqualTo("FAILED");

        DisbursementPlan plan = stage.getDisbursementPlan();
        assertThat(plan.getReleasedAmount()).isEqualByComparingTo("1000.00");
        assertThat(plan.getRemainingAmount()).isEqualByComparingTo("5000.00");
        assertThat(plan.getStatus()).isEqualTo(DisbursementStatus.PENDING);
        verify(planRepository, never()).save(any());
    }

    @Test
    @DisplayName("Failed stage can be retried safely and succeeds on next attempt")
    void releaseStage_retryAfterFailureSucceeds() {
        DisbursementStageService service = new DisbursementStageService(planRepository, stageRepository);
        ReflectionTestUtils.setField(service, "treasuryClient", treasuryClient);

        DisbursementStage stage = verifiedStage(
                new BigDecimal("2000.00"),
                BigDecimal.ZERO,
                new BigDecimal("2000.00")
        );
        stage.setTreasuryStatus("FAILED");
        stage.setTreasuryReferenceNo("MOCK-TRY-OLDFAIL1");

        given(stageRepository.findByIdForUpdate(1L)).willReturn(Optional.of(stage));
        given(treasuryClient.initiatePayment(any(TreasuryPaymentRequest.class))).willReturn(
                TreasuryPaymentResponse.builder()
                        .treasuryReferenceNo("MOCK-TRY-RETRY222")
                        .mode("MOCK")
                        .status("MOCK_CONFIRMED")
                        .remarks(MockTreasuryClient.SIMULATED_REMARK)
                        .build()
        );
        given(stageRepository.existsByTreasuryReferenceNo("MOCK-TRY-RETRY222")).willReturn(false);
        given(stageRepository.save(any(DisbursementStage.class))).willAnswer(inv -> inv.getArgument(0));

        DisbursementStage result = service.releaseStage(1L);

        assertThat(result.getStatus()).isEqualTo(DisbursementStageStatus.RELEASED);
        assertThat(result.getTreasuryReferenceNo()).isEqualTo("MOCK-TRY-RETRY222");
        assertThat(result.getTreasuryStatus()).isEqualTo("MOCK_CONFIRMED");
        assertThat(stage.getDisbursementPlan().getStatus()).isEqualTo(DisbursementStatus.FULLY_RELEASED);
    }

    @Test
    @DisplayName("Already RELEASED or MOCK_CONFIRMED stage is rejected under lock before invoking TreasuryClient")
    void releaseStage_duplicateRejectedBeforeCallingTreasury() {
        DisbursementStageService service = new DisbursementStageService(planRepository, stageRepository);
        ReflectionTestUtils.setField(service, "treasuryClient", treasuryClient);

        DisbursementStage alreadyReleased = verifiedStage(
                new BigDecimal("2000.00"),
                new BigDecimal("2000.00"),
                new BigDecimal("2000.00")
        );
        alreadyReleased.setStatus(DisbursementStageStatus.RELEASED);

        given(stageRepository.findByIdForUpdate(1L)).willReturn(Optional.of(alreadyReleased));

        assertThatThrownBy(() -> service.releaseStage(1L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already been released");

        verify(stageRepository).findByIdForUpdate(1L);
        verifyNoInteractions(treasuryClient);
    }

    @Test
    @DisplayName("Retries when TreasuryClient returns a colliding transaction reference")
    void releaseStage_retriesOnReferenceCollision() {
        DisbursementStageService service = new DisbursementStageService(planRepository, stageRepository);
        ReflectionTestUtils.setField(service, "treasuryClient", treasuryClient);

        DisbursementStage stage = verifiedStage(
                new BigDecimal("2000.00"),
                BigDecimal.ZERO,
                new BigDecimal("2000.00")
        );

        given(stageRepository.findByIdForUpdate(1L)).willReturn(Optional.of(stage));
        given(treasuryClient.initiatePayment(any(TreasuryPaymentRequest.class)))
                .willReturn(TreasuryPaymentResponse.builder()
                        .treasuryReferenceNo("MOCK-TRY-DUP00001")
                        .mode("MOCK")
                        .status("MOCK_CONFIRMED")
                        .remarks(MockTreasuryClient.SIMULATED_REMARK)
                        .build())
                .willReturn(TreasuryPaymentResponse.builder()
                        .treasuryReferenceNo("MOCK-TRY-UNIQ0002")
                        .mode("MOCK")
                        .status("MOCK_CONFIRMED")
                        .remarks(MockTreasuryClient.SIMULATED_REMARK)
                        .build());
        given(stageRepository.existsByTreasuryReferenceNo("MOCK-TRY-DUP00001")).willReturn(true);
        given(stageRepository.existsByTreasuryReferenceNo("MOCK-TRY-UNIQ0002")).willReturn(false);
        given(stageRepository.save(any(DisbursementStage.class))).willAnswer(inv -> inv.getArgument(0));

        DisbursementStage result = service.releaseStage(1L);

        assertThat(result.getTreasuryReferenceNo()).isEqualTo("MOCK-TRY-UNIQ0002");
        verify(stageRepository, atLeast(2)).existsByTreasuryReferenceNo(anyString());
    }
}
