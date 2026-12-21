package com.dsgp.notification.event;

import com.dsgp.notification.service.NotificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Persists {@link WorkflowNotificationEvent} records strictly AFTER the
 * originating workflow transaction commits, inside an independent
 * {@code REQUIRES_NEW} transaction.
 *
 * <p>Any failure while storing a notification is caught and logged so it can
 * never roll back or corrupt an already committed application, verification,
 * or disbursement operation.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class WorkflowNotificationListener {

    private final NotificationService notificationService;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void onWorkflowNotification(WorkflowNotificationEvent event) {
        if (event == null) {
            return;
        }

        try {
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
        }
    }
}
