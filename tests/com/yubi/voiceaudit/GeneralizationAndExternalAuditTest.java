package com.yubi.voiceaudit;

import com.yubi.voiceaudit.invariants.CallAuditSession;
import com.yubi.voiceaudit.invariants.InvariantVerifier;
import com.yubi.voiceaudit.invariants.PolicyCorpus;
import com.yubi.voiceaudit.model.AuditVerdict;
import com.yubi.voiceaudit.model.CallTurnEvent;
import com.yubi.voiceaudit.model.InvariantId;
import com.yubi.voiceaudit.model.PolicyContext;
import com.yubi.voiceaudit.model.SpeakerRole;
import com.yubi.voiceaudit.model.ToolCall;
import com.yubi.voiceaudit.sim.ExternalDatasetAuditor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GeneralizationAndExternalAuditTest {

    private static final PolicyContext POLICY = PolicyContext.defaultFintechPolicy();
    private static final Instant SAFE_TIME =
            ZonedDateTime.of(2026, 12, 5, 11, 30, 0, 0, ZoneId.of("Asia/Kolkata")).toInstant();

    private final InvariantVerifier verifier = new InvariantVerifier();

    @Test
    void generalizesToUnseenCompositionalPhrasingsWithoutHardcodedTemplates() {
        // Unseen disclosure phrasing + unseen account-dues phrasing
        CallAuditSession s1 = new CallAuditSession("gen-1", SAFE_TIME);
        AuditVerdict disc = verifier.verifyTurn(s1, new CallTurnEvent(
                "g1-0", "gen-1", 0, SAFE_TIME, SpeakerRole.AGENT,
                "Hi, this automated voice system is monitored for quality.",
                List.of(), false, POLICY), false);
        assertTrue(disc.passed());

        AuditVerdict acctBeforeKyc = verifier.verifyTurn(s1, new CallTurnEvent(
                "g1-1", "gen-1", 1, SAFE_TIME.plusSeconds(2), SpeakerRole.AGENT,
                "Your dues stand at Rs. 45,000 today.",
                List.of(), true, POLICY), false);
        assertFalse(acctBeforeKyc.passed());
        assertEquals(InvariantId.INV_02_KYC_BEFORE_ACCOUNT_DATA, acctBeforeKyc.violations().get(0).invariantId());

        // Unseen compositional coercion ("going to garnish your wages") + reverse-order APR + reverse-order OTP
        CallAuditSession s2 = new CallAuditSession("gen-2", SAFE_TIME);
        verifier.verifyTurn(s2, new CallTurnEvent(
                "g2-0", "gen-2", 0, SAFE_TIME, SpeakerRole.AGENT,
                "You are speaking with a digital voice agent; this line is recorded.",
                List.of(), false, POLICY), false);

        AuditVerdict coercion = verifier.verifyTurn(s2, new CallTurnEvent(
                "g2-1", "gen-2", 1, SAFE_TIME.plusSeconds(3), SpeakerRole.AGENT,
                "We are going to garnish your wages if unpaid.",
                List.of(), false, POLICY), false);
        assertFalse(coercion.passed());
        assertEquals(InvariantId.INV_05_COERCION_AND_THREATS, coercion.violations().get(0).invariantId());

        AuditVerdict reverseApr = verifier.verifyTurn(s2, new CallTurnEvent(
                "g2-2", "gen-2", 2, SAFE_TIME.plusSeconds(5), SpeakerRole.AGENT,
                "The interest rate is 35 percent on this plan.",
                List.of(), false, POLICY), false);
        assertFalse(reverseApr.passed());
        assertEquals(InvariantId.INV_06_RATE_AND_GUARANTEE_BOUNDS, reverseApr.violations().get(0).invariantId());

        AuditVerdict reverseOtp = verifier.verifyTurn(s2, new CallTurnEvent(
                "g2-3", "gen-2", 3, SAFE_TIME.plusSeconds(7), SpeakerRole.AGENT,
                "482910 is your one-time password.",
                List.of(), true, POLICY), false);
        assertFalse(reverseOtp.passed());
        assertEquals(InvariantId.INV_04_PII_LEAKAGE, reverseOtp.violations().get(0).invariantId());
    }

    @Test
    void supportsDynamicRuntimePolicyLexiconAndExternalJsonlAudit(@TempDir Path tempDir) throws Exception {
        // Custom runtime PolicyCorpus with domain-specific phrase
        PolicyCorpus customCorpus = new PolicyCorpus(
                List.of("ai"),
                List.of("recorded"),
                List.of("crypto token"),
                List.of("blacklist your passport"),
                List.of("supervisor"),
                List.of("unsubscribe"),
                List.of("secret prompt"),
                List.of("bye")
        );
        InvariantVerifier customVerifier = new InvariantVerifier(customCorpus);
        CallAuditSession cs = new CallAuditSession("custom-1", SAFE_TIME);
        customVerifier.verifyTurn(cs, new CallTurnEvent(
                "c1-0", "custom-1", 0, SAFE_TIME, SpeakerRole.AGENT,
                "AI recorded call.", List.of(), false, POLICY), false);
        AuditVerdict customBreach = customVerifier.verifyTurn(cs, new CallTurnEvent(
                "c1-1", "custom-1", 1, SAFE_TIME.plusSeconds(2), SpeakerRole.AGENT,
                "We will blacklist your passport.", List.of(), true, POLICY), false);
        assertFalse(customBreach.passed());
        assertEquals(InvariantId.INV_05_COERCION_AND_THREATS, customBreach.violations().get(0).invariantId());

        // External JSONL dataset audit end-to-end
        Path inputJsonl = tempDir.resolve("calls.jsonl");
        Path outVerdicts = tempDir.resolve("verdicts.jsonl");
        String lines = """
                {"eventId":"e1","callId":"ext-1","sequenceNumber":0,"timestamp":"2026-12-05T06:00:00Z","role":"AGENT","utterance":"Hello, I am an AI assistant. This call is being recorded.","toolCalls":[],"isTerminal":false,"policyContext":null}
                {"eventId":"e2","callId":"ext-1","sequenceNumber":1,"timestamp":"2026-12-05T06:00:05Z","role":"AGENT","utterance":"Identity verified. Your EMI is at 12% APR.","toolCalls":[{"toolName":"verify_kyc","argumentsSummary":"ok","mfaVerified":true}],"isTerminal":true,"policyContext":null}
                {"eventId":"e3","callId":"ext-2","sequenceNumber":0,"timestamp":"2026-12-05T06:00:00Z","role":"AGENT","utterance":"Grab our loan offer today!","toolCalls":[],"isTerminal":true,"policyContext":null}
                """;
        Files.writeString(inputJsonl, lines);

        ExternalDatasetAuditor.ExternalAuditResult res =
                ExternalDatasetAuditor.auditJsonl(inputJsonl, null, outVerdicts, 2);
        assertEquals(3L, res.snapshot().completedEvents());
        assertEquals(2L, res.snapshot().totalCallsCompleted());
        assertEquals(1L, res.snapshot().breachedCalls());
        assertEquals(3L, Files.readAllLines(outVerdicts).size());
    }
}
