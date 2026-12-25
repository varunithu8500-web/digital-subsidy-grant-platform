package com.dsgp.disbursement.service;

import com.dsgp.application.entity.SchemeApplication;
import com.dsgp.beneficiary.entity.Beneficiary;
import com.dsgp.beneficiary.entity.Scheme;
import com.dsgp.disbursement.entity.ComplianceStatus;
import com.dsgp.disbursement.entity.DisbursementPlan;
import com.dsgp.disbursement.entity.DisbursementStage;
import com.dsgp.disbursement.entity.DisbursementStageStatus;
import com.dsgp.disbursement.repository.DisbursementStageRepository;
import com.dsgp.notification.entity.NotificationType;
import com.dsgp.notification.repository.NotificationRepository;
import com.dsgp.notification.service.NotificationService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mail.MailSendException;
import com.dsgp.notification.mail.EmailDeliveryService;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("Phase 3B-1 DisbursementReminderScheduler")
class DisbursementReminderSchedulerTest {

    @Mock
    private DisbursementStageRepository disbursementStageRepository;

    @Mock
    private NotificationRepository notificationRepository;

    @Mock
    private NotificationService notificationService;

    @Mock
    private EmailDeliveryService emailDeliveryService;

    @InjectMocks
    private DisbursementReminderScheduler scheduler;

    private DisbursementStage stage(
            Long stageId,
            Long appId,
            Integer beneficiaryId,
            String email,
            int stageNumber,
            String milestone,
            LocalDate dueDate) {

        Beneficiary beneficiary = new Beneficiary();
        beneficiary.setId(beneficiaryId);
        beneficiary.setEmail(email);

        Scheme scheme = new Scheme();
        scheme.setSchemeName("PM-KISAN Samman Nidhi");

        SchemeApplication application = SchemeApplication.builder()
                .id(appId)
                .beneficiary(beneficiary)
                .scheme(scheme)
                .build();

        DisbursementPlan plan = DisbursementPlan.builder()
                .id(10L)
                .application(application)
                .build();

        return DisbursementStage.builder()
                .id(stageId)
                .disbursementPlan(plan)
                .stageNumber(stageNumber)
                .milestone(milestone)
                .dueDate(dueDate)
                .status(DisbursementStageStatus.PENDING)
                .complianceStatus(ComplianceStatus.PENDING)
                .build();
    }

    @Test
    @DisplayName("Approaching due date creates one safe in-app notification with scheme, stage, milestone, due date")
    void approachingDueDate_createsOneNotification() {
        LocalDate dueDate = LocalDate.now().plusDays(2);
        DisbursementStage st = stage(1L, 50L, 12, "test@example.com", 2, "Submit Invoice", dueDate);

        given(disbursementStageRepository.findByStatusNotAndDueDateBetween(
                eq(DisbursementStageStatus.RELEASED), any(LocalDate.class), any(LocalDate.class)))
                .willReturn(List.of(st));
        given(notificationRepository.existsByBeneficiaryIdAndApplicationIdAndStageNumberAndTypeAndTitleAndCreatedAtAfter(
                eq(12), eq(50L), eq(2), eq(NotificationType.DISBURSEMENT_UPDATE),
                eq("Compliance Due Date Reminder"), any(LocalDateTime.class)))
                .willReturn(false);

        scheduler.sendApproachingDueDateReminders();

        ArgumentCaptor<String> msgCaptor = ArgumentCaptor.forClass(String.class);
        verify(notificationService, times(1)).createNotification(
                eq(12), eq(50L), eq(2), eq(NotificationType.DISBURSEMENT_UPDATE),
                eq("Compliance Due Date Reminder"), msgCaptor.capture());

        assertThat(msgCaptor.getValue())
                .contains("PM-KISAN Samman Nidhi")
                .contains("Stage 2")
                .contains("Submit Invoice")
                .contains(dueDate.toString());
        verify(emailDeliveryService, never()).send(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("Repeated approaching execution suppresses duplicate notifications")
    void approachingDueDate_repeatedRunSuppressesDuplicate() {
        LocalDate dueDate = LocalDate.now().plusDays(1);
        DisbursementStage st = stage(1L, 50L, 12, "test@example.com", 2, "Submit Invoice", dueDate);

        given(disbursementStageRepository.findByStatusNotAndDueDateBetween(
                eq(DisbursementStageStatus.RELEASED), any(LocalDate.class), any(LocalDate.class)))
                .willReturn(List.of(st));
        given(notificationRepository.existsByBeneficiaryIdAndApplicationIdAndStageNumberAndTypeAndTitleAndCreatedAtAfter(
                eq(12), eq(50L), eq(2), eq(NotificationType.DISBURSEMENT_UPDATE),
                eq("Compliance Due Date Reminder"), any(LocalDateTime.class)))
                .willReturn(false, true);

        scheduler.sendApproachingDueDateReminders();
        scheduler.sendApproachingDueDateReminders();

        verify(notificationService, times(1)).createNotification(
                anyInt(), anyLong(), anyInt(), any(), any(), any());
    }

    @Test
    @DisplayName("Overdue stage is marked NON_COMPLIANT and creates one notification")
    void overdueStage_marksNonCompliantAndNotifies() {
        LocalDate dueDate = LocalDate.now().minusDays(2);
        DisbursementStage st = stage(3L, 60L, 15, "test@example.com", 3, "Final Report", dueDate);

        given(disbursementStageRepository.findByStatusNotAndComplianceStatusNotAndDueDateBefore(
                eq(DisbursementStageStatus.RELEASED), eq(ComplianceStatus.NON_COMPLIANT), any(LocalDate.class)))
                .willReturn(List.of(st));
        given(notificationRepository.existsByBeneficiaryIdAndApplicationIdAndStageNumberAndTypeAndTitleAndCreatedAtAfter(
                eq(15), eq(60L), eq(3), eq(NotificationType.DISBURSEMENT_UPDATE),
                eq("Compliance Milestone Overdue"), any(LocalDateTime.class)))
                .willReturn(false);

        scheduler.flagOverdueStagesAsNonCompliant();

        assertThat(st.getComplianceStatus()).isEqualTo(ComplianceStatus.NON_COMPLIANT);
        verify(disbursementStageRepository).save(st);
        verify(notificationService, times(1)).createNotification(
                eq(15), eq(60L), eq(3), eq(NotificationType.DISBURSEMENT_UPDATE),
                eq("Compliance Milestone Overdue"), any());
    }

    @Test
    @DisplayName("Repeated overdue execution does not create duplicate notifications")
    void overdueStage_repeatedRunSuppressesDuplicate() {
        LocalDate dueDate = LocalDate.now().minusDays(2);
        DisbursementStage st = stage(3L, 60L, 15, "test@example.com", 3, "Final Report", dueDate);

        given(disbursementStageRepository.findByStatusNotAndComplianceStatusNotAndDueDateBefore(
                eq(DisbursementStageStatus.RELEASED), eq(ComplianceStatus.NON_COMPLIANT), any(LocalDate.class)))
                .willReturn(List.of(st));
        given(notificationRepository.existsByBeneficiaryIdAndApplicationIdAndStageNumberAndTypeAndTitleAndCreatedAtAfter(
                eq(15), eq(60L), eq(3), eq(NotificationType.DISBURSEMENT_UPDATE),
                eq("Compliance Milestone Overdue"), any(LocalDateTime.class)))
                .willReturn(true);

        scheduler.flagOverdueStagesAsNonCompliant();

        assertThat(st.getComplianceStatus()).isEqualTo(ComplianceStatus.NON_COMPLIANT);
        verify(disbursementStageRepository).save(st);
        verify(notificationService, never()).createNotification(
                anyInt(), anyLong(), anyInt(), any(), any(), any());
    }

    @Test
    @DisplayName("Email remains disabled by default even when JavaMailSender is injected")
    void emailDisabledByDefault() {
        ReflectionTestUtils.setField(scheduler, "emailDeliveryService", emailDeliveryService);
        DisbursementStage st = stage(1L, 50L, 12, "test@example.com", 2, "Submit Invoice", LocalDate.now().plusDays(1));

        given(disbursementStageRepository.findByStatusNotAndDueDateBetween(
                eq(DisbursementStageStatus.RELEASED), any(LocalDate.class), any(LocalDate.class)))
                .willReturn(List.of(st));
        given(notificationRepository.existsByBeneficiaryIdAndApplicationIdAndStageNumberAndTypeAndTitleAndCreatedAtAfter(
                anyInt(), anyLong(), anyInt(), any(), any(), any()))
                .willReturn(false);

        scheduler.sendApproachingDueDateReminders();

        verify(notificationService, times(1)).createNotification(
                anyInt(), anyLong(), anyInt(), any(), any(), any());
        verify(emailDeliveryService, never()).send(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("Email failure on first stage does not interrupt processing of remaining stages")
    void emailFailure_doesNotInterruptBatch() {
        ReflectionTestUtils.setField(scheduler, "emailDeliveryService", emailDeliveryService);
        ReflectionTestUtils.setField(scheduler, "reminderEmailEnabled", true);
        ReflectionTestUtils.setField(scheduler, "fromAddress", "no-reply@dsgp.gov.in");

        DisbursementStage st1 = stage(1L, 50L, 12, "first@example.com", 2, "Invoice 1", LocalDate.now().plusDays(1));
        DisbursementStage st2 = stage(2L, 51L, 13, "second@example.com", 2, "Invoice 2", LocalDate.now().plusDays(2));

        given(disbursementStageRepository.findByStatusNotAndDueDateBetween(
                eq(DisbursementStageStatus.RELEASED), any(LocalDate.class), any(LocalDate.class)))
                .willReturn(List.of(st1, st2));
        given(notificationRepository.existsByBeneficiaryIdAndApplicationIdAndStageNumberAndTypeAndTitleAndCreatedAtAfter(
                anyInt(), anyLong(), anyInt(), any(), any(), any()))
                .willReturn(false);

        doThrow(new MailSendException("Simulated SMTP failure"))
                .doNothing()
                .when(emailDeliveryService).send(anyString(), anyString(), anyString(), anyString());

        scheduler.sendApproachingDueDateReminders();

        verify(notificationService, times(2)).createNotification(
                anyInt(), anyLong(), anyInt(), any(), any(), any());
        verify(emailDeliveryService, times(2)).send(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("No-op when no approaching or overdue stages exist")
    void emptyLists_doNothing() {
        given(disbursementStageRepository.findByStatusNotAndDueDateBetween(
                eq(DisbursementStageStatus.RELEASED), any(LocalDate.class), any(LocalDate.class)))
                .willReturn(List.of());
        given(disbursementStageRepository.findByStatusNotAndComplianceStatusNotAndDueDateBefore(
                eq(DisbursementStageStatus.RELEASED), eq(ComplianceStatus.NON_COMPLIANT), any(LocalDate.class)))
                .willReturn(List.of());

        scheduler.sendApproachingDueDateReminders();
        scheduler.flagOverdueStagesAsNonCompliant();

        verify(notificationService, never()).createNotification(
                anyInt(), anyLong(), anyInt(), any(), any(), any());
        verify(disbursementStageRepository, never()).save(any());
    }
}
