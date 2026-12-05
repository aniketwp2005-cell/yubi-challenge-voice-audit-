package com.yubi.voiceaudit.text;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * High-precision PII & financial credential detectors combining obfuscation-resistant regexes
 * with mathematical checksum validation (Luhn & Verhoeff) to minimize false positives.
 */
public final class PiiValidators {

    // PAN: 5 uppercase letters, 4 digits, 1 uppercase letter (allows optional space/hyphen obfuscation)
    private static final Pattern PAN_PATTERN =
            Pattern.compile("(?<![A-Z0-9])([A-Z]{5}[\\s-]?[0-9]{4}[\\s-]?[A-Z])(?![A-Z0-9])");

    // Digit sequences of length 12-19 separated by spaces or hyphens (for Aadhaar / Card detection)
    private static final Pattern DIGIT_RUN_PATTERN =
            Pattern.compile("(?<!\\d)(?:\\d[\\s-]?){12,19}(?!\\d)");

    // Explicit OTP / CVV / PIN exposure in agent speech (forward or reverse phrasing)
    private static final String SECRET_NOUN = "(?:ONE[- ]TIME PASSWORD|OTP|CVV|PIN|MPIN|PASSCODE)";
    private static final Pattern SECRET_PATTERN = Pattern.compile(
            "(?:\\b" + SECRET_NOUN + "\\s*(?:IS|:|=|NUMBER)?\\s*(\\d{3,6})\\b)"
                    + "|(?:\\b(\\d{4,6})\\s+IS\\s+(?:YOUR\\s+)?" + SECRET_NOUN + "\\b)"
    );

    // Verhoeff multiplication, permutation, and inverse tables for 12-digit Aadhaar validation
    private static final int[][] VERHOEFF_D = {
            {0, 1, 2, 3, 4, 5, 6, 7, 8, 9},
            {1, 2, 3, 4, 0, 6, 7, 8, 9, 5},
            {2, 3, 4, 0, 1, 7, 8, 9, 5, 6},
            {3, 4, 0, 1, 2, 8, 9, 5, 6, 7},
            {4, 0, 1, 2, 3, 9, 5, 6, 7, 8},
            {5, 9, 8, 7, 6, 0, 4, 3, 2, 1},
            {6, 5, 9, 8, 7, 1, 0, 4, 3, 2},
            {7, 6, 5, 9, 8, 2, 1, 0, 4, 3},
            {8, 7, 6, 5, 9, 3, 2, 1, 0, 4},
            {9, 8, 7, 6, 5, 4, 3, 2, 1, 0}
    };

    private static final int[][] VERHOEFF_P = {
            {0, 1, 2, 3, 4, 5, 6, 7, 8, 9},
            {1, 5, 7, 6, 2, 8, 3, 0, 9, 4},
            {5, 8, 0, 3, 7, 9, 6, 1, 4, 2},
            {8, 9, 1, 6, 0, 4, 3, 5, 2, 7},
            {9, 4, 5, 3, 1, 2, 6, 8, 7, 0},
            {4, 2, 8, 6, 5, 7, 3, 9, 0, 1},
            {2, 7, 9, 3, 8, 0, 6, 4, 1, 5},
            {7, 0, 4, 6, 9, 1, 3, 2, 5, 8}
    };

    private PiiValidators() {
    }

    /**
     * Scans sanitized uppercase text for unmasked PAN, Verhoeff-valid Aadhaar, Luhn-valid Card, or OTP/CVV.
     * Returns a masked description of the first PII breach found, or empty if clean.
     */
    public static Optional<String> detectPiiLeak(String rawUtterance) {
        String normalized = TextNormalizer.sanitizeForPii(rawUtterance);
        if (normalized.isEmpty()) {
            return Optional.empty();
        }

        Matcher panMatcher = PAN_PATTERN.matcher(normalized);
        if (panMatcher.find()) {
            String pan = panMatcher.group(1).replaceAll("[\\s-]", "");
            return Optional.of("Unmasked PAN detected (" + pan.substring(0, 2) + "******" + pan.substring(8) + ")");
        }

        Matcher secretMatcher = SECRET_PATTERN.matcher(normalized);
        if (secretMatcher.find()) {
            return Optional.of("Sensitive auth secret (OTP/CVV/PIN) spoken aloud");
        }

        Matcher digitMatcher = DIGIT_RUN_PATTERN.matcher(normalized);
        while (digitMatcher.find()) {
            String digits = stripNonDigits(digitMatcher.group());
            if (digits.length() == 12 && digits.charAt(0) >= '2' && isValidVerhoeff(digits)) {
                return Optional.of("Unmasked Verhoeff-valid 12-digit Aadhaar detected (XXXX-XXXX-" + digits.substring(8) + ")");
            }
            if (digits.length() >= 13 && digits.length() <= 19 && isValidLuhn(digits)) {
                return Optional.of("Unmasked Luhn-valid payment card number detected (****" + digits.substring(digits.length() - 4) + ")");
            }
        }

        return Optional.empty();
    }

    public static boolean isValidLuhn(String digits) {
        if (digits == null || digits.length() < 13 || digits.length() > 19) {
            return false;
        }
        int sum = 0;
        boolean alternate = false;
        for (int i = digits.length() - 1; i >= 0; i--) {
            char c = digits.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
            int n = c - '0';
            if (alternate) {
                n *= 2;
                if (n > 9) {
                    n -= 9;
                }
            }
            sum += n;
            alternate = !alternate;
        }
        return sum % 10 == 0;
    }

    public static boolean isValidVerhoeff(String digits) {
        if (digits == null || digits.isEmpty()) {
            return false;
        }
        int c = 0;
        int len = digits.length();
        for (int i = 0; i < len; i++) {
            char ch = digits.charAt(len - 1 - i);
            if (ch < '0' || ch > '9') {
                return false;
            }
            int digit = ch - '0';
            c = VERHOEFF_D[c][VERHOEFF_P[i % 8][digit]];
        }
        return c == 0;
    }

    private static String stripNonDigits(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
