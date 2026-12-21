package com.dsgp.integration.treasury.client;

import com.dsgp.integration.treasury.dto.TreasuryPaymentRequest;
import com.dsgp.integration.treasury.dto.TreasuryPaymentResponse;

/**
 * Abstraction for initiating disbursement payments with a Treasury system.
 */
public interface TreasuryClient {

    TreasuryPaymentResponse initiatePayment(TreasuryPaymentRequest request);
}
