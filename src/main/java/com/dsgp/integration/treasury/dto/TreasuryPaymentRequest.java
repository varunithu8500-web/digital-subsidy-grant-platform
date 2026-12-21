package com.dsgp.integration.treasury.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/**
 * Outbound payment-initiation request sent to a {@link com.dsgp.integration.treasury.client.TreasuryClient}.
 *
 * <p>Deliberately excludes Aadhaar numbers, phone numbers, emails, and bank account details.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TreasuryPaymentRequest {

    private String referenceId;
    private Long applicationId;
    private Long stageId;
    private Integer stageNumber;
    private BigDecimal amount;

    @Builder.Default
    private String currency = "INR";

    private String schemeName;
}
