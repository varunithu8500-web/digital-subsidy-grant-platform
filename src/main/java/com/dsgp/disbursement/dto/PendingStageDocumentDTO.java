package com.dsgp.disbursement.dto;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * Non-PII summary of an unverified Stage 2 or Stage 3 disbursement compliance
 * document awaiting Finance Approver review.
 */
@Data
@Builder
public class PendingStageDocumentDTO {
    private Long documentId;
    private Long applicationId;
    private Integer stageNumber;
    private String documentType;
    private String schemeName;
    private LocalDateTime uploadedAt;
}
