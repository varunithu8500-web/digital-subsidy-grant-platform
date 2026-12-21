package com.dsgp.notification.event;

import com.dsgp.notification.entity.NotificationType;

/**
 * Lightweight domain event published inside a workflow transaction and
 * persisted asynchronously after commit via {@link WorkflowNotificationListener}.
 */
public record WorkflowNotificationEvent(
        Integer beneficiaryId,
        Long applicationId,
        Integer stageNumber,
        NotificationType type,
        String title,
        String message
) {
}
