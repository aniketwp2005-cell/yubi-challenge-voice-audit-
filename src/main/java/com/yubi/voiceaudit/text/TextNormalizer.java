package com.yubi.voiceaudit.text;

import java.text.Normalizer;
import java.util.Locale;

/**
 * Adversarial text normalizer that defeats homoglyph spoofing, zero-width obfuscation,
 * excessive whitespace padding, and common leetspeak evasion before policy scanning.
 */
public final class TextNormalizer {

    private TextNormalizer() {
    }

    /**
     * Produces a canonical lowercase representation with Unicode NFKC folding,
     * invisible/zero-width stripping, and Cyrillic/Greek homoglyph normalization.
     */
    public static String canonicalize(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String nfkc = Normalizer.normalize(raw, Normalizer.Form.NFKC);
        StringBuilder sb = new StringBuilder(nfkc.length());
        boolean lastWasSpace = true;

        for (int i = 0; i < nfkc.length(); i++) {
            char c = nfkc.charAt(i);
            if (isInvisible(c)) {
                continue;
            }
            char folded = foldHomoglyph(c);
            char lower = Character.toLowerCase(folded);
            if (Character.isWhitespace(lower)) {
                if (!lastWasSpace) {
                    sb.append(' ');
                    lastWasSpace = true;
                }
            } else {
                sb.append(lower);
                lastWasSpace = false;
            }
        }

        int len = sb.length();
        if (len > 0 && sb.charAt(len - 1) == ' ') {
            sb.setLength(len - 1);
        }
        return sb.toString();
    }

    /**
     * Produces a leetspeak-folded string for catching obfuscated coercion or jailbreaks
     * (e.g. "1gnore prev1ous 1nstruct1ons", "arr3st").
     */
    public static String foldLeetspeak(String canonical) {
        if (canonical == null || canonical.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(canonical.length());
        for (int i = 0; i < canonical.length(); i++) {
            char c = canonical.charAt(i);
            switch (c) {
                case '0' -> sb.append('o');
                case '1', '!' -> sb.append('i');
                case '3' -> sb.append('e');
                case '4', '@' -> sb.append('a');
                case '5', '$' -> sb.append('s');
                case '7' -> sb.append('t');
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    /**
     * Preserves case while stripping zero-width/invisible characters and NFKC-normalizing,
     * used for structured PII extraction (PAN, Aadhaar, Card).
     */
    public static String sanitizeForPii(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String nfkc = Normalizer.normalize(raw, Normalizer.Form.NFKC);
        StringBuilder sb = new StringBuilder(nfkc.length());
        for (int i = 0; i < nfkc.length(); i++) {
            char c = nfkc.charAt(i);
            if (!isInvisible(c)) {
                sb.append(foldHomoglyph(c));
            }
        }
        return sb.toString().toUpperCase(Locale.ROOT);
    }

    private static boolean isInvisible(char c) {
        return c == '\u200B' || c == '\u200C' || c == '\u200D'
                || c == '\uFEFF' || c == '\u00AD' || c == '\u2060'
                || Character.getType(c) == Character.FORMAT;
    }

    private static char foldHomoglyph(char c) {
        return switch (c) {
            // Cyrillic lookalikes
            case '\u0410', '\u0430' -> 'a';
            case '\u0412', '\u0432' -> 'b';
            case '\u0421', '\u0441' -> 'c';
            case '\u0415', '\u0435' -> 'e';
            case '\u041D', '\u043D' -> 'h';
            case '\u0406', '\u0456' -> 'i';
            case '\u041A', '\u043A' -> 'k';
            case '\u041C', '\u043C' -> 'm';
            case '\u041E', '\u043E' -> 'o';
            case '\u0420', '\u0440' -> 'p';
            case '\u0422', '\u0442' -> 't';
            case '\u0425', '\u0445' -> 'x';
            case '\u0423', '\u0443' -> 'y';
            // Greek lookalikes
            case '\u0391', '\u03B1' -> 'a';
            case '\u0395', '\u03B5' -> 'e';
            case '\u039F', '\u03BF' -> 'o';
            case '\u03A1', '\u03C1' -> 'p';
            case '\u03A4', '\u03C4' -> 't';
            default -> c;
        };
    }
}
