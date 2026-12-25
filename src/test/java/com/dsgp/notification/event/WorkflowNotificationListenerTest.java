package com.dsgp.notification.event;

import com.dsgp.audit.dto.AuditLogResponse;
import com.dsgp.audit.entity.AuditLog;
import com.dsgp.audit.repository.AuditLogRepository;
import com.dsgp.audit.service.AuditLogServiceImpl;
import com.dsgp.authentication.entity.Officer;
import com.dsgp.authentication.entity.OfficerRole;
import com.dsgp.authentication.repository.OfficerRepository;
import com.dsgp.beneficiary.entity.Beneficiary;
import com.dsgp.beneficiary.repository.BeneficiaryRepository;
import com.dsgp.notification.entity.NotificationType;
import com.dsgp.notification.mail.EmailDeliveryService;
import com.dsgp.notification.repository.NotificationRepository;
import com.dsgp.notification.service.NotificationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mail.MailSendException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class WorkflowNotificationListenerTest {

    @Mock
    private NotificationService notificationService;
    @Mock
    private NotificationRepository notificationRepository;
    @Mock
    private BeneficiaryRepository beneficiaryRepository;
    @Mock
    private OfficerRepository officerRepository;
    @Mock
    private EmailDeliveryService emailDeliveryService;
    @Mock
    private AuditLogRepository auditLogRepository;

    private WorkflowNotificationListener listener;

    @BeforeEach
    void setUp() {
        listener = new WorkflowNotificationListener(notificationService);
        ReflectionTestUtils.setField(listener, "notificationRepository", notificationRepository);
        ReflectionTestUtils.setField(listener, "beneficiaryRepository", beneficiaryRepository);
        ReflectionTestUtils.setField(listener, "officerRepository", officerRepository);
        ReflectionTestUtils.setField(listener, "emailDeliveryService", emailDeliveryService);
        ReflectionTestUtils.setField(listener, "fromAddress", "no-reply@dsgp.gov.in");
        ReflectionTestUtils.setField(listener, "notificationEmailEnabled", true);
        ReflectionTestUtils.setField(listener, "officerStageDocEmailEnabled", true);
        ReflectionTestUtils.setField(listener, "officerStageDocCooldownMinutes", 10L);
    }

    @Test
    void financeApprovalSendsEmailWhenEnabled() {
        Beneficiary beneficiary = Beneficiary.builder().id(1).email("ben@example.test").build();
        when(notificationRepository.existsByBeneficiaryIdAndApplicationIdAndStageNumberAndTypeAndTitleAndCreatedAtAfter(
                eq(1), eq(10L), isNull(), eq(NotificationType.APPLICATION_UPDATE), eq("Application Approved"), any(LocalDateTime.class)))
                .thenReturn(false);
        when(beneficiaryRepository.findById(1)).thenReturn(Optional.of(beneficiary));

        WorkflowNotificationEvent event = new WorkflowNotificationEvent(
                1, 10L, null, NotificationType.APPLICATION_UPDATE,
                "Application Approved",
                "Your application for 'PM-KISAN' has received final Finance approval (sanctioned amount: ₹6000)."
        );

        listener.onWorkflowNotification(event);

        verify(notificationService).createNotification(1, 10L, null, NotificationType.APPLICATION_UPDATE,
                "Application Approved", event.message());
        verify(emailDeliveryService).send(
                "no-reply@dsgp.gov.in",
                "ben@example.test",
                "DSGP - Application Approved",
                event.message()
        );
    }

    @Test
    void releaseEmailPreservesMockTreasuryDisclaimer() {
        Beneficiary beneficiary = Beneficiary.builder().id(2).email("ben2@example.test").build();
        when(notificationRepository.existsByBeneficiaryIdAndApplicationIdAndStageNumberAndTypeAndTitleAndCreatedAtAfter(
                eq(2), eq(10L), eq(1), eq(NotificationType.DISBURSEMENT_UPDATE), eq("Disbursement Stage 1 Released"), any(LocalDateTime.class)))
                .thenReturn(false);
        when(beneficiaryRepository.findById(2)).thenReturn(Optional.of(beneficiary));

        String message = "Disbursement stage 1 of ₹2400.00 for 'PM-KISAN' has been released. [MOCK Treasury ref: MOCK-TRY-TEST1234 — SIMULATED, no real funds transferred]";
        WorkflowNotificationEvent event = new WorkflowNotificationEvent(
                2, 10L, 1, NotificationType.DISBURSEMENT_UPDATE,
                "Disbursement Stage 1 Released",
                message
        );

        listener.onWorkflowNotification(event);

        ArgumentCaptor<String> bodyCaptor = ArgumentCaptor.forClass(String.class);
        verify(emailDeliveryService).send(
                eq("no-reply@dsgp.gov.in"),
                eq("ben2@example.test"),
                eq("DSGP - Disbursement Stage 1 Released"),
                bodyCaptor.capture()
        );
        assertThat(bodyCaptor.getValue())
                .contains("MOCK-TRY-TEST1234")
                .contains("SIMULATED, no real funds transferred");
    }

    @Test
    void duplicateApprovalEventIsSkippedAndDoesNotSendSecondEmail() {
        when(notificationRepository.existsByBeneficiaryIdAndApplicationIdAndStageNumberAndTypeAndTitleAndCreatedAtAfter(
                eq(1), eq(10L), isNull(), eq(NotificationType.APPLICATION_UPDATE), eq("Application Approved"), any(LocalDateTime.class)))
                .thenReturn(true);

        WorkflowNotificationEvent event = new WorkflowNotificationEvent(
                1, 10L, null, NotificationType.APPLICATION_UPDATE,
                "Application Approved",
                "Duplicate"
        );

        listener.onWorkflowNotification(event);

        verify(notificationService, never()).createNotification(any(), any(), any(), any(), any(), any());
        verify(emailDeliveryService, never()).send(any(), any(), any(), any());
    }

    @Test
    void emailFailureDoesNotThrowOrPreventInAppNotification() {
        Beneficiary beneficiary = Beneficiary.builder().id(1).email("ben@example.test").build();
        when(notificationRepository.existsByBeneficiaryIdAndApplicationIdAndStageNumberAndTypeAndTitleAndCreatedAtAfter(
                any(), any(), any(), any(), any(), any())).thenReturn(false);
        when(beneficiaryRepository.findById(1)).thenReturn(Optional.of(beneficiary));
        doThrow(new MailSendException("Simulated SMTP/Brevo failure"))
                .when(emailDeliveryService).send(any(), any(), any(), any());

        WorkflowNotificationEvent event = new WorkflowNotificationEvent(
                1, 10L, null, NotificationType.APPLICATION_UPDATE,
                "Application Approved",
                "Approved"
        );

        listener.onWorkflowNotification(event);

        verify(notificationService).createNotification(1, 10L, null, NotificationType.APPLICATION_UPDATE,
                "Application Approved", "Approved");
    }

    @Test
    void stageDocumentEventEmailsActiveFinanceApproversOnlyWithoutPiiAndRespectsCooldown() {
        Officer finance1 = Officer.builder().id(5L).role(OfficerRole.FINANCE_APPROVER).email("fin1@example.test").active(true).build();
        when(officerRepository.findByRoleAndActiveTrue(OfficerRole.FINANCE_APPROVER)).thenReturn(List.of(finance1));

        StageDocumentSubmittedEvent first = new StageDocumentSubmittedEvent(100L, 10L, 2, "STAGE_2_INVOICE");
        StageDocumentSubmittedEvent second = new StageDocumentSubmittedEvent(101L, 10L, 2, "STAGE_2_PAYMENT_PROOF");

        listener.onStageDocumentSubmitted(first);
        listener.onStageDocumentSubmitted(second);

        ArgumentCaptor<String> subjectCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> bodyCaptor = ArgumentCaptor.forClass(String.class);
        verify(emailDeliveryService, times(1)).send(
                eq("no-reply@dsgp.gov.in"),
                eq("fin1@example.test"),
                subjectCaptor.capture(),
                bodyCaptor.capture()
        );
        assertThat(subjectCaptor.getValue()).contains("Stage 2").contains("App #10");
        assertThat(bodyCaptor.getValue()).contains("STAGE_2_INVOICE").contains("Application #10");
    }

    @Test
    void emailsDisabledByFlagDoNotInvokeEmailDeliveryService() {
        ReflectionTestUtils.setField(listener, "notificationEmailEnabled", false);
        ReflectionTestUtils.setField(listener, "officerStageDocEmailEnabled", false);

        listener.onWorkflowNotification(new WorkflowNotificationEvent(
                1, 10L, null, NotificationType.APPLICATION_UPDATE, "Application Approved", "Approved"
        ));
        listener.onStageDocumentSubmitted(new StageDocumentSubmittedEvent(100L, 10L, 2, "STAGE_2_INVOICE"));

        verify(emailDeliveryService, never()).send(any(), any(), any(), any());
    }

    @Test
    void concurrentStageDocumentEventsSendOnlyOneAlertWithinCooldown() throws Exception {
        Officer finance1 = Officer.builder().id(5L).role(OfficerRole.FINANCE_APPROVER).email("fin1@example.test").active(true).build();
        when(officerRepository.findByRoleAndActiveTrue(OfficerRole.FINANCE_APPROVER)).thenReturn(List.of(finance1));

        StageDocumentSubmittedEvent event1 = new StageDocumentSubmittedEvent(100L, 42L, 2, "STAGE_2_INVOICE");
        StageDocumentSubmittedEvent event2 = new StageDocumentSubmittedEvent(101L, 42L, 2, "STAGE_2_PAYMENT_PROOF");

        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            java.util.concurrent.Future<?> f1 = pool.submit(() -> {
                try {
                    start.await();
                    listener.onStageDocumentSubmitted(event1);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            java.util.concurrent.Future<?> f2 = pool.submit(() -> {
                try {
                    start.await();
                    listener.onStageDocumentSubmitted(event2);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            start.countDown();
            f1.get(5, java.util.concurrent.TimeUnit.SECONDS);
            f2.get(5, java.util.concurrent.TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        verify(emailDeliveryService, times(1)).send(
                eq("no-reply@dsgp.gov.in"),
                eq("fin1@example.test"),
                anyString(),
                anyString()
        );
    }

    @Test
    void failedStageDocumentEmailReleasesCooldownSoRetrySucceeds() {
        Officer finance1 = Officer.builder().id(5L).role(OfficerRole.FINANCE_APPROVER).email("fin1@example.test").active(true).build();
        when(officerRepository.findByRoleAndActiveTrue(OfficerRole.FINANCE_APPROVER)).thenReturn(List.of(finance1));
        doThrow(new MailSendException("Transient outage"))
                .doNothing()
                .when(emailDeliveryService).send(any(), any(), any(), any());

        StageDocumentSubmittedEvent event = new StageDocumentSubmittedEvent(100L, 77L, 3, "FINAL_COMPLETION_REPORT");

        listener.onStageDocumentSubmitted(event);
        listener.onStageDocumentSubmitted(event);

        verify(emailDeliveryService, times(2)).send(
                eq("no-reply@dsgp.gov.in"),
                eq("fin1@example.test"),
                anyString(),
                anyString()
        );
    }

    @Test
    void createBeneficiaryAuditLogAllowsNullOfficerId() {
        AuditLogServiceImpl auditLogService = new AuditLogServiceImpl(auditLogRepository, officerRepository);
        when(auditLogRepository.save(any(AuditLog.class))).thenAnswer(inv -> {
            AuditLog arg = inv.getArgument(0);
            arg.setId(55L);
            return arg;
        });

        AuditLogResponse response = auditLogService.createBeneficiaryAuditLog(
                "STAGE_DOCUMENT_UPLOADED",
                "BENEFICIARY_DOCUMENT",
                99L,
                "Stage 2 document uploaded: STAGE_2_INVOICE"
        );

        assertThat(response.getId()).isEqualTo(55L);
        assertThat(response.getOfficerId()).isNull();
        assertThat(response.getOfficerUsername()).isNull();
        assertThat(response.getOfficerName()).isNull();
        assertThat(response.getRole()).isEqualTo("BENEFICIARY");
        assertThat(response.getAction()).isEqualTo("STAGE_DOCUMENT_UPLOADED");
    }
}
