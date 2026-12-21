package com.dsgp.disbursement.service;

import com.dsgp.application.entity.SchemeApplication;
import com.dsgp.beneficiary.entity.Beneficiary;
import com.dsgp.disbursement.entity.ComplianceStatus;
import com.dsgp.disbursement.entity.DisbursementStage;
import com.dsgp.disbursement.entity.DisbursementStageStatus;
import com.dsgp.disbursement.repository.DisbursementStageRepository;
import com.dsgp.notification.entity.NotificationType;
import com.dsgp.notification.repository.NotificationRepository;
import com.dsgp.notification.service.NotificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Runs daily to:
 * <ol>
 *   <li>Create in-app compliance reminders (and optional emails when enabled)
 *       for unreleased disbursement stages approaching their due date.</li>
 *   <li>Mark overdue unreleased stages as {@code NON_COMPLIANT} and notify
 *       the affected beneficiary once per day without duplicates.</li>
 * </ol>
 *
 * <p>Reminder emails remain disabled by default via
 * {@code app.compliance.reminder-email.enabled=false}.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class DisbursementReminderScheduler {

    private static final int REMINDER_WINDOW_DAYS = 3;
    private static final String APPROACHING_TITLE = "Compliance Due Date Reminder";
    private static final String OVERDUE_TITLE = "Compliance Milestone Overdue";

    private final DisbursementStageRepository disbursementStageRepository;
    private final NotificationRepository notificationRepository;
    private final NotificationService notificationService;

    @Autowired(required = false)
    private JavaMailSender mailSender;

    @Value("${app.compliance.reminder-email.enabled:false}")
    private boolean reminderEmailEnabled = false;

    @Value("${app.otp.from-address:no-reply@dsgp.gov.in}")
    private String fromAddress = "no-reply@dsgp.gov.in";

    /**
     * Fires every day at 08:00 server time.
     */
    @Scheduled(cron = "0 0 8 * * *")
    @Transactional
    public void sendApproachingDueDateReminders() {

        LocalDate today = LocalDate.now();
        LocalDate windowEnd = today.plusDays(REMINDER_WINDOW_DAYS);

        List<DisbursementStage> approachingStages =
                disbursementStageRepository.findByStatusNotAndDueDateBetween(
                        DisbursementStageStatus.RELEASED,
                        today,
                        windowEnd
                );

        if (approachingStages.isEmpty()) {
            log.info(
                    "[DisbursementReminder] No stages approaching due date " +
                            "within the next {} days.",
                    REMINDER_WINDOW_DAYS
            );
            return;
        }

        log.warn(
                "[DisbursementReminder] {} stage(s) are due within {} days:",
                approachingStages.size(),
                REMINDER_WINDOW_DAYS
        );

        LocalDateTime startOfDay = today.atStartOfDay();

        for (DisbursementStage stage : approachingStages) {
            log.warn(
                    "[DisbursementReminder] COMPLIANCE REMINDER — " +
                            "Stage ID: {}, Milestone: '{}', Due Date: {}, Status: {}",
                    stage.getId(),
                    stage.getMilestone(),
                    stage.getDueDate(),
                    stage.getStatus()
            );

            dispatchReminderNotification(
                    stage,
                    APPROACHING_TITLE,
                    buildApproachingMessage(stage),
                    startOfDay
            );
        }
    }

    /**
     * Marks overdue, unreleased stages as {@code NON_COMPLIANT} and notifies
     * the beneficiary. A stage is overdue when its due date is strictly before today.
     */
    @Scheduled(cron = "0 5 8 * * *")
    @Transactional
    public void flagOverdueStagesAsNonCompliant() {

        LocalDate today = LocalDate.now();

        List<DisbursementStage> overdueStages =
                disbursementStageRepository
                        .findByStatusNotAndComplianceStatusNotAndDueDateBefore(
                                DisbursementStageStatus.RELEASED,
                                ComplianceStatus.NON_COMPLIANT,
                                today
                        );

        if (overdueStages.isEmpty()) {
            log.info("[DisbursementCompliance] No overdue stages found.");
            return;
        }

        LocalDateTime startOfDay = today.atStartOfDay();

        for (DisbursementStage stage : overdueStages) {

            stage.setComplianceStatus(ComplianceStatus.NON_COMPLIANT);
            disbursementStageRepository.save(stage);

            log.warn(
                    "[DisbursementCompliance] NON-COMPLIANT — " +
                            "Stage ID: {}, Milestone: '{}', Due Date: {}",
                    stage.getId(),
                    stage.getMilestone(),
                    stage.getDueDate()
            );

            dispatchReminderNotification(
                    stage,
                    OVERDUE_TITLE,
                    buildOverdueMessage(stage),
                    startOfDay
            );
        }
    }

    private void dispatchReminderNotification(
            DisbursementStage stage,
            String title,
            String message,
            LocalDateTime dedupSince) {

        if (stage.getDisbursementPlan() == null
                || stage.getDisbursementPlan().getApplication() == null
                || stage.getDisbursementPlan().getApplication().getBeneficiary() == null) {
            log.warn(
                    "[DisbursementReminder] Skipping notification — missing beneficiary context for stage ID: {}",
                    stage.getId()
            );
            return;
        }

        SchemeApplication application = stage.getDisbursementPlan().getApplication();
        Beneficiary beneficiary = application.getBeneficiary();
        Integer beneficiaryId = beneficiary.getId();
        Long applicationId = application.getId();
        Integer stageNumber = stage.getStageNumber();

        boolean alreadyNotified = notificationRepository
                .existsByBeneficiaryIdAndApplicationIdAndStageNumberAndTypeAndTitleAndCreatedAtAfter(
                        beneficiaryId,
                        applicationId,
                        stageNumber,
                        NotificationType.DISBURSEMENT_UPDATE,
                        title,
                        dedupSince
                );

        if (alreadyNotified) {
            log.debug(
                    "[DisbursementReminder] Duplicate notification suppressed for stage ID: {}, title: '{}'",
                    stage.getId(),
                    title
            );
            return;
        }

        notificationService.createNotification(
                beneficiaryId,
                applicationId,
                stageNumber,
                NotificationType.DISBURSEMENT_UPDATE,
                title,
                message
        );

        sendReminderEmailIfEnabled(beneficiary, title, message, stage.getId());
    }

    private void sendReminderEmailIfEnabled(
            Beneficiary beneficiary,
            String subject,
            String body,
            Long stageId) {

        if (!reminderEmailEnabled || mailSender == null) {
            return;
        }

        String recipient = beneficiary.getEmail();
        if (recipient == null || recipient.isBlank()) {
            return;
        }

        try {
            SimpleMailMessage email = new SimpleMailMessage();
            email.setFrom(fromAddress);
            email.setTo(recipient);
            email.setSubject("DSGP - " + subject);
            email.setText(body);
            mailSender.send(email);
        } catch (MailException ex) {
            log.warn(
                    "[DisbursementReminder] Failed to send reminder email for stage ID {}: {}",
                    stageId,
                    ex.getMessage()
            );
        }
    }

    private String buildApproachingMessage(DisbursementStage stage) {
        return String.format(
                "Reminder for %s: Stage %d milestone '%s' is due on %s. "
                        + "Please ensure compliance evidence is submitted on time.",
                resolveSchemeName(stage),
                stage.getStageNumber(),
                stage.getMilestone(),
                stage.getDueDate()
        );
    }

    private String buildOverdueMessage(DisbursementStage stage) {
        return String.format(
                "Overdue alert for %s: Stage %d milestone '%s' (due %s) has been marked NON_COMPLIANT. "
                        + "Please sign in and submit the required compliance evidence.",
                resolveSchemeName(stage),
                stage.getStageNumber(),
                stage.getMilestone(),
                stage.getDueDate()
        );
    }

    private String resolveSchemeName(DisbursementStage stage) {
        SchemeApplication application = stage.getDisbursementPlan() != null
                ? stage.getDisbursementPlan().getApplication()
                : null;
        if (application != null && application.getScheme() != null
                && application.getScheme().getSchemeName() != null
                && !application.getScheme().getSchemeName().isBlank()) {
            return application.getScheme().getSchemeName();
        }
        return "your scheme";
    }
}
