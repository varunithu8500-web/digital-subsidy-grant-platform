package com.dsgp.disbursement.service;

import com.dsgp.disbursement.entity.ComplianceStatus;
import com.dsgp.disbursement.entity.DisbursementPlan;
import com.dsgp.disbursement.entity.DisbursementStage;
import com.dsgp.disbursement.entity.DisbursementStageStatus;
import com.dsgp.disbursement.repository.DisbursementPlanRepository;
import com.dsgp.disbursement.repository.DisbursementStageRepository;
import com.dsgp.integration.treasury.client.MockTreasuryClient;
import com.dsgp.integration.treasury.client.TreasuryClient;
import com.dsgp.integration.treasury.dto.TreasuryPaymentRequest;
import com.dsgp.integration.treasury.dto.TreasuryPaymentResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DisbursementStageServiceSequentialTest {

    @Mock private DisbursementStageRepository stageRepository;
    @Mock private DisbursementPlanRepository planRepository;
    @Mock private TreasuryClient treasuryClient;

    private DisbursementStageService service;
    private DisbursementPlan plan;

    @BeforeEach
    void setUp() {
        service = new DisbursementStageService(planRepository, stageRepository);
        ReflectionTestUtils.setField(service, "treasuryClient", treasuryClient);

        plan = DisbursementPlan.builder()
                .id(10L)
                .totalAmount(new BigDecimal("6000.00"))
                .releasedAmount(BigDecimal.ZERO)
                .remainingAmount(new BigDecimal("6000.00"))
                .build();
    }

    private DisbursementStage verifiedStage(Long id, int stageNumber, String amount) {
        return DisbursementStage.builder()
                .id(id)
                .disbursementPlan(plan)
                .stageNumber(stageNumber)
                .amount(new BigDecimal(amount))
                .milestone("Milestone " + stageNumber)
                .dueDate(LocalDate.now().plusDays(10))
                .status(DisbursementStageStatus.VERIFIED)
                .complianceStatus(ComplianceStatus.COMPLETED)
                .build();
    }

    private void stubTreasurySuccess(String ref) {
        when(treasuryClient.initiatePayment(any(TreasuryPaymentRequest.class)))
                .thenReturn(TreasuryPaymentResponse.builder()
                        .treasuryReferenceNo(ref)
                        .mode(MockTreasuryClient.MODE_MOCK)
                        .status(MockTreasuryClient.STATUS_MOCK_CONFIRMED)
                        .remarks("Simulated")
                        .build());
        when(stageRepository.existsByTreasuryReferenceNo(ref)).thenReturn(false);
        when(stageRepository.save(any(DisbursementStage.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void stage1ReleasesWithoutPreviousStage() {
        DisbursementStage s1 = verifiedStage(1L, 1, "2400.00");
        when(stageRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(s1));
        stubTreasurySuccess("MOCK-TRY-SEQ00001");

        DisbursementStage released = service.releaseStage(1L);

        assertThat(released.getStatus()).isEqualTo(DisbursementStageStatus.RELEASED);
        assertThat(released.getTreasuryStatus()).isEqualTo(MockTreasuryClient.STATUS_MOCK_CONFIRMED);
        verify(stageRepository, never()).findByDisbursementPlanIdAndStageNumber(any(), any());
    }

    @Test
    void stage2ReleasesWhenStage1IsReleasedAndTreasuryConfirmed() {
        DisbursementStage s1 = verifiedStage(1L, 1, "2400.00");
        s1.setStatus(DisbursementStageStatus.RELEASED);
        s1.setTreasuryStatus(MockTreasuryClient.STATUS_MOCK_CONFIRMED);
        DisbursementStage s2 = verifiedStage(2L, 2, "2100.00");
        plan.setReleasedAmount(new BigDecimal("2400.00"));
        plan.setRemainingAmount(new BigDecimal("3600.00"));

        when(stageRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(s2));
        when(stageRepository.findByDisbursementPlanIdAndStageNumber(10L, 1)).thenReturn(Optional.of(s1));
        stubTreasurySuccess("MOCK-TRY-SEQ00002");

        DisbursementStage released = service.releaseStage(2L);

        assertThat(released.getStatus()).isEqualTo(DisbursementStageStatus.RELEASED);
        assertThat(plan.getReleasedAmount()).isEqualByComparingTo("4500.00");
    }

    @Test
    void stage2RejectedWhenStage1NotReleased() {
        DisbursementStage s1 = verifiedStage(1L, 1, "2400.00");
        DisbursementStage s2 = verifiedStage(2L, 2, "2100.00");

        when(stageRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(s2));
        when(stageRepository.findByDisbursementPlanIdAndStageNumber(10L, 1)).thenReturn(Optional.of(s1));

        assertThatThrownBy(() -> service.releaseStage(2L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Cannot release Stage 2 before Stage 1");

        verify(treasuryClient, never()).initiatePayment(any());
    }

    @Test
    void stage2RejectedWhenStage1ReleasedWithoutConfirmedTreasuryStatus() {
        DisbursementStage s1 = verifiedStage(1L, 1, "2400.00");
        s1.setStatus(DisbursementStageStatus.RELEASED);
        s1.setTreasuryStatus(MockTreasuryClient.STATUS_FAILED);
        DisbursementStage s2 = verifiedStage(2L, 2, "2100.00");

        when(stageRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(s2));
        when(stageRepository.findByDisbursementPlanIdAndStageNumber(10L, 1)).thenReturn(Optional.of(s1));

        assertThatThrownBy(() -> service.releaseStage(2L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("confirmed Treasury processing");

        verify(treasuryClient, never()).initiatePayment(any());
    }

    @Test
    void stage2RejectedWhenStage1Missing() {
        DisbursementStage s2 = verifiedStage(2L, 2, "2100.00");

        when(stageRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(s2));
        when(stageRepository.findByDisbursementPlanIdAndStageNumber(10L, 1)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.releaseStage(2L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Stage 1 does not exist");

        verify(treasuryClient, never()).initiatePayment(any());
    }

    @Test
    void stage3ReleasesWhenStage2IsReleasedAndTreasuryConfirmed() {
        DisbursementStage s2 = verifiedStage(2L, 2, "2100.00");
        s2.setStatus(DisbursementStageStatus.RELEASED);
        s2.setTreasuryStatus(MockTreasuryClient.STATUS_MOCK_CONFIRMED);
        DisbursementStage s3 = verifiedStage(3L, 3, "1500.00");
        plan.setReleasedAmount(new BigDecimal("4500.00"));
        plan.setRemainingAmount(new BigDecimal("1500.00"));

        when(stageRepository.findByIdForUpdate(3L)).thenReturn(Optional.of(s3));
        when(stageRepository.findByDisbursementPlanIdAndStageNumber(10L, 2)).thenReturn(Optional.of(s2));
        stubTreasurySuccess("MOCK-TRY-SEQ00003");

        DisbursementStage released = service.releaseStage(3L);

        assertThat(released.getStatus()).isEqualTo(DisbursementStageStatus.RELEASED);
        assertThat(plan.getReleasedAmount()).isEqualByComparingTo("6000.00");
    }

    @Test
    void stage3RejectedWhenStage2NotReleased() {
        DisbursementStage s2 = verifiedStage(2L, 2, "2100.00");
        s2.setStatus(DisbursementStageStatus.PENDING);
        DisbursementStage s3 = verifiedStage(3L, 3, "1500.00");

        when(stageRepository.findByIdForUpdate(3L)).thenReturn(Optional.of(s3));
        when(stageRepository.findByDisbursementPlanIdAndStageNumber(10L, 2)).thenReturn(Optional.of(s2));

        assertThatThrownBy(() -> service.releaseStage(3L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Cannot release Stage 3 before Stage 2");

        verify(treasuryClient, never()).initiatePayment(any());
    }
}
