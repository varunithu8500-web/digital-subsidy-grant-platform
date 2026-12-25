package com.dsgp.beneficiary.util;

/**
 * Utility for masking sensitive government identifiers in API responses.
 *
 * <p>All methods are idempotent so already-masked values are never double-masked.
 * Original values remain untouched in the database for registration uniqueness
 * checks and internal workflows.
 */
public final class PiiMaskingUtil {

    private static final String AADHAAR_MASK_PREFIX = "XXXX-XXXX-";
    private static final String GOV_ID_MASK_PREFIX = "XXXX";

    private PiiMaskingUtil() {
    }

    /**
     * Masks an Aadhaar number as {@code XXXX-XXXX-1234}.
     *
     * @param raw Aadhaar number (with or without spaces/hyphens)
     * @return masked Aadhaar string, or {@code null} / blank if input is {@code null} / blank
     */
    public static String maskAadhaar(String raw) {
        if (raw == null || raw.isBlank()) {
            return raw;
        }
        String trimmed = raw.trim();
        if (trimmed.matches("^XXXX-XXXX-[0-9]{4}$")) {
            return trimmed;
        }
        String digitsOnly = trimmed.replaceAll("[^0-9]", "");
        if (digitsOnly.length() < 4) {
            return AADHAAR_MASK_PREFIX + "XXXX";
        }
        return AADHAAR_MASK_PREFIX + digitsOnly.substring(digitsOnly.length() - 4);
    }

    /**
     * Masks a government ID so only the last four characters remain visible.
     *
     * @param raw government ID string
     * @return masked government ID (e.g. {@code XXXX1234}), or {@code null} / blank if input is {@code null} / blank
     */
    public static String maskGovId(String raw) {
        if (raw == null || raw.isBlank()) {
            return raw;
        }
        String trimmed = raw.trim();
        if (trimmed.matches("^XXXX[A-Za-z0-9]{4}$")) {
            return trimmed;
        }
        if (trimmed.length() <= 4) {
            return GOV_ID_MASK_PREFIX;
        }
        return GOV_ID_MASK_PREFIX + trimmed.substring(trimmed.length() - 4);
    }
}
