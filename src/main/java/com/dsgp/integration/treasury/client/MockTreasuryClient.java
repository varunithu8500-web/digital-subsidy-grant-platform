package com.dsgp.integration.treasury.client;

import com.dsgp.integration.treasury.dto.TreasuryPaymentRequest;
import com.dsgp.integration.treasury.dto.TreasuryPaymentResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.time.LocalDateTime;

/**
 * Local-only simulated Treasury adapter.
 *
 * <p>NEVER contacts real banks, government Treasury systems, PFMS, or DBT.
 * Every response carries {@code mode = "MOCK"} and the explicit statement
 * {@value #SIMULATED_REMARK}.
 */
@Component
@ConditionalOnProperty(name = "integration.treasury.mode", havingValue = "mock", matchIfMissing = true)
@Slf4j
public class MockTreasuryClient implements TreasuryClient {

    public static final String MODE_MOCK = "MOCK";
    public static final String STATUS_MOCK_CONFIRMED = "MOCK_CONFIRMED";
    public static final String STATUS_FAILED = "FAILED";
    public static final String SIMULATED_REMARK = "SIMULATED — NO REAL FUNDS TRANSFERRED";
    public static final String SIMULATED_FAILURE_REMARK =
            "SIMULATED FAILURE — NO REAL FUNDS TRANSFERRED";

    private static final String REFERENCE_PREFIX = "MOCK-TRY-";
    private static final String ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    private static final int RANDOM_LENGTH = 8;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    @Value("${integration.treasury.mock.simulate-failure:false}")
    private boolean simulateFailure = false;

    @Override
    public TreasuryPaymentResponse initiatePayment(TreasuryPaymentRequest request) {
        String referenceNo = generateReference();

        if (simulateFailure) {
            log.warn(
                    "[MOCK-TREASURY] Simulated failure for stageId={}, ref={}, remark='{}'",
                    request != null ? request.getStageId() : null,
                    referenceNo,
                    SIMULATED_FAILURE_REMARK
            );
            return TreasuryPaymentResponse.builder()
                    .treasuryReferenceNo(referenceNo)
                    .mode(MODE_MOCK)
                    .status(STATUS_FAILED)
                    .processedAt(LocalDateTime.now())
                    .remarks(SIMULATED_FAILURE_REMARK)
                    .build();
        }

        log.info(
                "[MOCK-TREASURY] Simulated confirmation for stageId={}, ref={}, amount={}, remark='{}'",
                request != null ? request.getStageId() : null,
                referenceNo,
                request != null ? request.getAmount() : null,
                SIMULATED_REMARK
        );

        return TreasuryPaymentResponse.builder()
                .treasuryReferenceNo(referenceNo)
                .mode(MODE_MOCK)
                .status(STATUS_MOCK_CONFIRMED)
                .processedAt(LocalDateTime.now())
                .remarks(SIMULATED_REMARK)
                .build();
    }

    public static String generateReference() {
        StringBuilder sb = new StringBuilder(REFERENCE_PREFIX.length() + RANDOM_LENGTH);
        sb.append(REFERENCE_PREFIX);
        for (int i = 0; i < RANDOM_LENGTH; i++) {
            sb.append(ALPHABET.charAt(SECURE_RANDOM.nextInt(ALPHABET.length())));
        }
        return sb.toString();
    }
}
