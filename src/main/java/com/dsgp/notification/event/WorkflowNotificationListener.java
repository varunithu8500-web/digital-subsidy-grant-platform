package com.dsgp.notification.event;

import com.dsgp.authentication.entity.Officer;
import com.dsgp.authentication.entity.OfficerRole;
import com.dsgp.authentication.repository.OfficerRepository;
import com.dsgp.beneficiary.entity.Beneficiary;
import com.dsgp.beneficiary.repository.BeneficiaryRepository;
import com.dsgp.notification.entity.NotificationType;
import com.dsgp.notification.mail.EmailDeliveryService;
import com.dsgp.notification.repository.NotificationRepository;
import com.dsgp.notification.service.NotificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Handles workflow notification events strictly AFTER the originating
 * transaction commits, inside an independent {@code REQUIRES_NEW} transaction.
 *
 * <p>Any failure while storing an in-app notification or dispatching an email
 * is caught and logged without recipient addresses, credentials, tokens, or
 * email bodies so it can never roll back an already committed application,
 * verification, document upload, or disbursement operation.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class WorkflowNotificationListener {

    private static final String TITLE_FINANCE_APPROVED = "Application Approved";
    private static final String TITLE_STAGE_PREFIX = "Disbursement Stage ";
    private static final String TITLE_STAGE_RELEASED_SUFFIX = " Released";

    private static final Duration APPROVAL_DEDUP_WINDOW = Duration.ofHours(24);
    private static final Duration RELEASE_DEDUP_WINDOW = Duration.ofHours(24);

    private final NotificationService notificationService;

    @Autowired(required = false)
    private NotificationRepository notificationRepository;

    @Autowired(required = false)
    private BeneficiaryRepository beneficiaryRepository;

    @Autowired(required = false)
    private OfficerRepository officerRepository;

    @Autowired(required = false)
    private EmailDeliveryService emailDeliveryService;

    @Value("${app.otp.from-address:no-reply@dsgp.gov.in}")
    private String fromAddress = "no-reply@dsgp.gov.in";

    @Value("${app.notification.email.enabled:false}")
    private boolean notificationEmailEnabled;

    @Value("${app.notification.officer-stage-doc-email.enabled:false}")
    private boolean officerStageDocEmailEnabled;

    @Value("${app.notification.officer-stage-doc-email.cooldown-minutes:10}")
    private long officerStageDocCooldownMinutes = 10;

    private final ConcurrentHashMap<String, Instant> stageDocAlertCooldowns = new ConcurrentHashMap<>();

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onWorkflowNotification(WorkflowNotificationEvent event) {
        if (event == null) {
            return;
        }

        try {
            if (isDuplicateBeneficiaryEvent(event)) {
                log.info(
                        "Skipping duplicate workflow notification (beneficiaryId={}, applicationId={}, stageNumber={}, type={}, title='{}')",
                        event.beneficiaryId(),
                        event.applicationId(),
                        event.stageNumber(),
                        event.type(),
                        event.title()
                );
                return;
            }

            notificationService.createNotification(
                    event.beneficiaryId(),
                    event.applicationId(),
                    event.stageNumber(),
                    event.type(),
                    event.title(),
                    event.message()
            );
        } catch (Exception ex) {
            log.warn(
                    "Failed to persist workflow notification (beneficiaryId={}, applicationId={}, stageNumber={}, type={}, title='{}'): {}",
                    event.beneficiaryId(),
                    event.applicationId(),
                    event.stageNumber(),
                    event.type(),
                    event.title(),
                    ex.getMessage()
            );
            return;
        }

        sendBeneficiaryEmailIfApplicable(event);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onStageDocumentSubmitted(StageDocumentSubmittedEvent event) {
        if (event == null || !officerStageDocEmailEnabled || emailDeliveryService == null || officerRepository == null) {
            return;
        }

        String cooldownKey = event.applicationId() + ":" + event.stageNumber();
        Instant now = Instant.now();
        Duration cooldown = Duration.ofMinutes(Math.max(1, officerStageDocCooldownMinutes));

        // Prune expired cooldown entries to keep map bounded over long uptimes.
        Instant expiryCutoff = now.minus(cooldown);
        stageDocAlertCooldowns.entrySet().removeIf(entry -> entry.getValue().isBefore(expiryCutoff));

        // Atomically reserve cooldown slot to prevent concurrent duplicate alerts.
        boolean[] reserved = {false};
        stageDocAlertCooldowns.compute(cooldownKey, (key, lastSent) -> {
            if (lastSent != null && Duration.between(lastSent, now).compareTo(cooldown) < 0) {
                return lastSent;
            }
            reserved[0] = true;
            return now;
        });

        if (!reserved[0]) {
            log.info(
                    "Skipping duplicate Finance Approver stage-document email within cooldown (applicationId={}, stageNumber={})",
                    event.applicationId(),
                    event.stageNumber()
            );
            return;
        }

        List<Officer> activeApprovers;
        try {
            activeApprovers = officerRepository.findByRoleAndActiveTrue(OfficerRole.FINANCE_APPROVER);
        } catch (Exception ex) {
            stageDocAlertCooldowns.remove(cooldownKey, now);
            log.warn(
                    "Failed to look up active FINANCE_APPROVER officers for stage document alert (applicationId={}, stageNumber={}): {}",
                    event.applicationId(),
                    event.stageNumber(),
                    ex.getMessage()
            );
            return;
        }

        if (activeApprovers == null || activeApprovers.isEmpty()) {
            stageDocAlertCooldowns.remove(cooldownKey, now);
            return;
        }

        String subject = "DSGP - Pending Stage " + event.stageNumber()
                + " Document Review (App #" + event.applicationId() + ")";
        // Strictly non-PII body: operational identifiers only.
        String body = "A beneficiary has uploaded a Stage " + event.stageNumber()
                + " compliance document (" + event.documentType() + ") for Application #"
                + event.applicationId()
                + ". Please sign in to the DSGP Officer Dashboard to review the Pending Stage Documents queue.";

        boolean anySent = false;
        for (Officer officer : activeApprovers) {
            String recipient = officer != null ? officer.getEmail() : null;
            if (recipient == null || recipient.isBlank()) {
                continue;
            }
            try {
                emailDeliveryService.send(fromAddress, recipient, subject, body);
                anySent = true;
            } catch (MailException ex) {
                log.warn(
                        "Failed to send stage document alert email (applicationId={}, stageNumber={}, officerId={}): {}",
                        event.applicationId(),
                        event.stageNumber(),
                        officer.getId(),
                        ex.getMessage()
                );
            } catch (Exception ex) {
                log.warn(
                        "Unexpected error sending stage document alert email (applicationId={}, stageNumber={}, officerId={}): {}",
                        event.applicationId(),
                        event.stageNumber(),
                        officer.getId(),
                        ex.getMessage()
                );
            }
        }

        if (!anySent) {
            // Release reservation so a legitimate retry is not suppressed after total send failure.
            stageDocAlertCooldowns.remove(cooldownKey, now);
        }
    }

    private boolean isDuplicateBeneficiaryEvent(WorkflowNotificationEvent event) {
        if (notificationRepository == null) {
            return false;
        }

        Duration window = null;
        if (isFinanceApprovalEvent(event)) {
            window = APPROVAL_DEDUP_WINDOW;
        } else if (isStageReleaseEvent(event)) {
            window = RELEASE_DEDUP_WINDOW;
        }

        if (window == null) {
            return false;
        }

        LocalDateTime after = LocalDateTime.now().minus(window);
        return notificationRepository
                .existsByBeneficiaryIdAndApplicationIdAndStageNumberAndTypeAndTitleAndCreatedAtAfter(
                        event.beneficiaryId(),
                        event.applicationId(),
                        event.stageNumber(),
                        event.type(),
                        event.title(),
                        after
                );
    }

    private void sendBeneficiaryEmailIfApplicable(WorkflowNotificationEvent event) {
        if (!notificationEmailEnabled || emailDeliveryService == null || beneficiaryRepository == null) {
            return;
        }

        if (!isFinanceApprovalEvent(event) && !isStageReleaseEvent(event)) {
            return;
        }

        try {
            Beneficiary beneficiary = beneficiaryRepository.findById(event.beneficiaryId()).orElse(null);
            if (beneficiary == null || beneficiary.getEmail() == null || beneficiary.getEmail().isBlank()) {
                return;
            }

            String subject = "DSGP - " + event.title();
            String body = event.message();
            emailDeliveryService.send(fromAddress, beneficiary.getEmail(), subject, body);
        } catch (MailException ex) {
            log.warn(
                    "Failed to send beneficiary notification email (applicationId={}, stageNumber={}, type={}, title='{}'): {}",
                    event.applicationId(),
                    event.stageNumber(),
                    event.type(),
                    event.title(),
                    ex.getMessage()
            );
        } catch (Exception ex) {
            log.warn(
                    "Unexpected error sending beneficiary notification email (applicationId={}, stageNumber={}, type={}, title='{}'): {}",
                    event.applicationId(),
                    event.stageNumber(),
                    event.type(),
                    event.title(),
                    ex.getMessage()
            );
        }
    }

    private boolean isFinanceApprovalEvent(WorkflowNotificationEvent event) {
        return event.type() == NotificationType.APPLICATION_UPDATE
                && TITLE_FINANCE_APPROVED.equals(event.title());
    }

    private boolean isStageReleaseEvent(WorkflowNotificationEvent event) {
        String title = event.title();
        return event.type() == NotificationType.DISBURSEMENT_UPDATE
                && title != null
                && title.startsWith(TITLE_STAGE_PREFIX)
                && title.endsWith(TITLE_STAGE_RELEASED_SUFFIX);
    }
}
