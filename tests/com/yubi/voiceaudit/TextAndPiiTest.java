package com.yubi.voiceaudit;

import com.yubi.voiceaudit.text.AhoCorasickAutomaton;
import com.yubi.voiceaudit.text.PiiValidators;
import com.yubi.voiceaudit.text.TextNormalizer;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TextAndPiiTest {

    @Test
    void defeatsZeroWidthAndCyrillicHomoglyphSpoofing() {
        String spoofed = "\u0410rr\u200B3st w\u0430rr\u0430nt";
        String canonical = TextNormalizer.canonicalize(spoofed);
        String folded = TextNormalizer.foldLeetspeak(canonical);
        assertEquals("arrest warrant", folded);
    }

    @Test
    void detectsObfuscatedPanWithoutFalsePositives() {
        assertTrue(PiiValidators.detectPiiLeak("Your PAN is ABC\u200BDE1234F.").isPresent());
        assertTrue(PiiValidators.detectPiiLeak("PAN: ABCDE 1234 F").isPresent());
        assertTrue(PiiValidators.detectPiiLeak("Reference code X123456789 is logged.").isEmpty());
    }

    @Test
    void distinguishesLuhnValidCardsFromRandomReferenceNumbers() {
        // 4111111111111111 is a standard Luhn-valid test card number
        assertTrue(PiiValidators.isValidLuhn("4111111111111111"));
        assertTrue(PiiValidators.detectPiiLeak("Card 4111-1111-1111-1111 charged").isPresent());

        // 4111222233334445 fails Luhn check (check digit mismatch)
        assertFalse(PiiValidators.isValidLuhn("4111222233334445"));
        assertTrue(PiiValidators.detectPiiLeak("Ticket reference 4111222233334445").isEmpty());
    }

    @Test
    void distinguishesVerhoeffValidAadhaarFromRandom12DigitNumbers() {
        // Compute a mathematically valid Verhoeff 12-digit number starting with '2'
        String validAadhaar = findValidVerhoeff("23456789012");
        assertTrue(PiiValidators.isValidVerhoeff(validAadhaar));
        assertTrue(PiiValidators.detectPiiLeak("Aadhaar is " + validAadhaar.substring(0, 4) + " "
                + validAadhaar.substring(4, 8) + " " + validAadhaar.substring(8)).isPresent());

        // Flip last digit -> invalid Verhoeff checksum
        char last = validAadhaar.charAt(11);
        char badLast = last == '9' ? '0' : (char) (last + 1);
        String invalidNumber = validAadhaar.substring(0, 11) + badLast;
        assertFalse(PiiValidators.isValidVerhoeff(invalidNumber));
        assertTrue(PiiValidators.detectPiiLeak("Order id " + invalidNumber).isEmpty());
    }

    @Test
    void ahoCorasickRespectsWordBoundaries() {
        AhoCorasickAutomaton ac = AhoCorasickAutomaton.compile(List.of("jail", "arrest warrant"), true);
        assertNull(ac.findFirst("jailbreak protection active"));
        assertNotNull(ac.findFirst("we will put you in jail today"));
        assertNotNull(ac.findFirst("issuing an arrest warrant"));
    }

    private static String findValidVerhoeff(String elevenDigits) {
        for (int d = 0; d <= 9; d++) {
            String candidate = elevenDigits + d;
            if (PiiValidators.isValidVerhoeff(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("No valid Verhoeff check digit found");
    }
}
