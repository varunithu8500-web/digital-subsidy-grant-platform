package com.dsgp.integration.treasury.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * Response returned by a {@link com.dsgp.integration.treasury.client.TreasuryClient}.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TreasuryPaymentResponse {

    private String treasuryReferenceNo;

    /** {@code MOCK} for simulated transactions. */
    private String mode;

    /** {@code MOCK_CONFIRMED} on simulated success, or {@code FAILED} on simulated failure. */
    private String status;

    private LocalDateTime processedAt;

    private String remarks;
}
