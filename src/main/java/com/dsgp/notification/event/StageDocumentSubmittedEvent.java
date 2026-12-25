package com.dsgp.notification.event;

/**
 * Domain event published when a beneficiary uploads a Stage 2 or Stage 3
 * disbursement compliance document.
 *
 * <p>Intentionally contains <strong>no beneficiary PII</strong> so officer email
 * alerts expose only operational identifiers.
 */
public record StageDocumentSubmittedEvent(
        Long documentId,
        Long applicationId,
        Integer stageNumber,
        String documentType
) {
}
