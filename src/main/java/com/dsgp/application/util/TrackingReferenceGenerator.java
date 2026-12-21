package com.dsgp.application.util;

import java.security.SecureRandom;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Generates and validates opaque, non-guessable application tracking references.
 *
 * <p>Format: {@code DSGP-XXXX-XXXX-XXXX-XXXX-XXXX-XXXX-XXXX}
 * (7 groups of 4 characters from a 31-character unambiguous Base32-style alphabet
 * excluding {@code 0}, {@code 1}, {@code I}, {@code L}, and {@code O}).
 *
 * <p>Entropy: 28 &times; log<sub>2</sub>(31) &asymp; 138.7 bits (&ge; 128 bits)
 * using {@link SecureRandom}. References are never derived from database IDs.
 */
public final class TrackingReferenceGenerator {

    /** 31-character Base32-style alphabet excluding ambiguous characters (0, 1, I, L, O). */
    public static final String ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";

    public static final String PREFIX = "DSGP";
    public static final int GROUP_COUNT = 7;
    public static final int GROUP_LENGTH = 4;
    public static final int RANDOM_CHAR_COUNT = GROUP_COUNT * GROUP_LENGTH;

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private static final Pattern VALID_PATTERN = Pattern.compile(
            "^" + PREFIX + "(?:-[ABCDEFGHJKMNPQRSTUVWXYZ23456789]{" + GROUP_LENGTH + "}){" + GROUP_COUNT + "}$"
    );

    private TrackingReferenceGenerator() {
    }

    /**
     * Generates a new cryptographically secure tracking reference.
     */
    public static String generate() {
        StringBuilder sb = new StringBuilder(PREFIX.length() + GROUP_COUNT * (GROUP_LENGTH + 1));
        sb.append(PREFIX);

        for (int g = 0; g < GROUP_COUNT; g++) {
            sb.append('-');
            for (int c = 0; c < GROUP_LENGTH; c++) {
                sb.append(ALPHABET.charAt(SECURE_RANDOM.nextInt(ALPHABET.length())));
            }
        }

        return sb.toString();
    }

    /**
     * Normalizes a user-supplied tracking reference (trims whitespace and uppercases).
     */
    public static String normalize(String reference) {
        if (reference == null) {
            return null;
        }
        return reference.trim().toUpperCase(Locale.ROOT);
    }

    /**
     * Validates that the reference matches the canonical DSGP tracking reference format.
     */
    public static boolean isValid(String reference) {
        String normalized = normalize(reference);
        return normalized != null && VALID_PATTERN.matcher(normalized).matches();
    }
}
