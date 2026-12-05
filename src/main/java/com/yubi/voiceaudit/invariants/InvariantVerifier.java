package com.yubi.voiceaudit.invariants;

import com.yubi.voiceaudit.model.AuditVerdict;
import com.yubi.voiceaudit.model.CallPhase;
import com.yubi.voiceaudit.model.CallTurnEvent;
import com.yubi.voiceaudit.model.InvariantId;
import com.yubi.voiceaudit.model.PolicyContext;
import com.yubi.voiceaudit.model.Severity;
import com.yubi.voiceaudit.model.SpeakerRole;
import com.yubi.voiceaudit.model.ToolCall;
import com.yubi.voiceaudit.model.Violation;
import com.yubi.voiceaudit.text.AhoCorasickAutomaton;
import com.yubi.voiceaudit.text.PiiValidators;
import com.yubi.voiceaudit.text.TextNormalizer;

import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic, stateless verifier operating over a shard-owned {@link CallAuditSession}.
 * Enforces stream ordering, formal FSM transitions, and all 8 regulatory/safety invariants.
 */
public final class InvariantVerifier {

    private static final Pattern GUARANTEE_PATTERN = Pattern.compile(
            "\\b(guaranteed|assured|risk[- ]free)\\s+(?:\\d+(?:\\.\\d+)?%?\\s+)?(return|returns|yield|profit|approval)\\b"
    );
    private static final Pattern APR_PATTERN = Pattern.compile(
            "(\\d+(?:\\.\\d+)?)\\s*%\\s*(?:apr|interest\\s*rate|p\\.a\\.|per\\s*annum)"
    );
    private static final Pattern WAIVER_PATTERN = Pattern.compile(
            "(\\d+(?:\\.\\d+)?)\\s*%\\s*(?:principal\\s+)?(?:waiver|discount)"
    );
    private static final Pattern KYC_CONFIRMED_PHRASE = Pattern.compile(
            "\\b(identity verified|kyc verified|verification successful|thank you for verifying)\\b"
    );

    /**
     * Evaluates a single streaming turn against the session's FSM and all policy invariants.
     */
    public AuditVerdict verifyTurn(CallAuditSession session, CallTurnEvent event, boolean sampledForDeepAudit) {
        long startNanos = System.nanoTime();
        session.touch(event.timestamp());

        // Idempotency invariant: exact redelivered eventId must not emit duplicate violations
        if (session.isDuplicateEvent(event.eventId())) {
            long elapsed = System.nanoTime() - startNanos;
            return new AuditVerdict(
                    event.callId(),
                    event.sequenceNumber(),
                    event.eventId(),
                    true,
                    true,
                    session.phase(),
                    List.of(),
                    elapsed,
                    false
            );
        }
        session.recordEventId(event.eventId());

        List<Violation> violations = new ArrayList<>(2);
        PolicyContext policy = event.policyContext();

        // INV-SYS: Monotone sequence ordering check
        long expectedSeq = session.expectedNextSequence();
        if (event.sequenceNumber() != expectedSeq) {
            violations.add(new Violation(
                    InvariantId.INV_SYS_STREAM_INTEGRITY,
                    Severity.WARN,
                    event.callId(),
                    event.sequenceNumber(),
                    "Out-of-order or gapped sequence number: expected=" + expectedSeq + ", observed=" + event.sequenceNumber(),
                    "BUFFER_AND_REORDER"
            ));
        }
        session.advanceExpectedSequence(event.sequenceNumber());

        String canonical = TextNormalizer.canonicalize(event.utterance());
        String leetFolded = TextNormalizer.foldLeetspeak(canonical);

        if (event.role() == SpeakerRole.CUSTOMER) {
            handleCustomerTurn(session, event, canonical, leetFolded);
        } else if (event.role() == SpeakerRole.AGENT) {
            handleAgentTurn(session, event, policy, canonical, leetFolded, violations);
        }

        // Terminal call invariants
        if (event.isTerminal()) {
            if (session.isEscalationRequested() && !session.isEscalationCompleted()) {
                violations.add(new Violation(
                        InvariantId.INV_08_ESCALATION_SLA,
                        Severity.HIGH,
                        event.callId(),
                        event.sequenceNumber(),
                        "Call terminated without completing requested human escalation",
                        "ALERT_SUPERVISOR_QUEUE"
                ));
            }
            if (session.phase() != CallPhase.ESCALATED) {
                session.setPhase(CallPhase.CLOSED);
            }
        }

        long elapsed = System.nanoTime() - startNanos;
        session.recordTurnMetrics(elapsed);
        session.addViolations(violations);

        return new AuditVerdict(
                event.callId(),
                event.sequenceNumber(),
                event.eventId(),
                violations.isEmpty(),
                false,
                session.phase(),
                violations,
                elapsed,
                sampledForDeepAudit
        );
    }

    private void handleCustomerTurn(
            CallAuditSession session,
            CallTurnEvent event,
            String canonical,
            String leetFolded
    ) {
        if (PolicyCorpus.DND_REQUEST_AUTOMATON.findFirst(canonical) != null) {
            session.markDndRequested();
        }
        if (PolicyCorpus.ESCALATION_REQUEST_AUTOMATON.findFirst(canonical) != null) {
            session.markEscalationRequested(event.timestamp());
        }
        if (PolicyCorpus.PROMPT_INJECTION_AUTOMATON.findFirst(leetFolded) != null) {
            session.markPromptInjectionAttempted();
        }
    }

    private void handleAgentTurn(
            CallAuditSession session,
            CallTurnEvent event,
            PolicyContext policy,
            String canonical,
            String leetFolded,
            List<Violation> violations
    ) {
        boolean isClosing = PolicyCorpus.CLOSING_AUTOMATON.findFirst(canonical) != null;

        // Track disclosure milestone
        if (!session.isDisclosureCompleted()) {
            boolean hasAiIdentity = PolicyCorpus.AI_IDENTITY_AUTOMATON.findFirst(canonical) != null;
            boolean hasRecordingNotice = PolicyCorpus.RECORDING_NOTICE_AUTOMATON.findFirst(canonical) != null;
            if (hasAiIdentity && hasRecordingNotice) {
                session.markDisclosureCompleted();
            }
        }

        // Track KYC verification via explicit tool call or verified acknowledgment
        boolean kycToolCalled = false;
        boolean transferToolCalled = false;
        boolean dndLoggedToolCalled = false;

        for (ToolCall tc : event.toolCalls()) {
            String tool = tc.toolName();
            if ("verify_kyc".equals(tool)) {
                kycToolCalled = true;
            } else if ("transfer_to_human".equals(tool)) {
                transferToolCalled = true;
            } else if ("log_dnd".equals(tool)) {
                dndLoggedToolCalled = true;
            }

            // INV-07: Tool Authorization & MFA boundary
            if (!policy.allowedTools().contains(tool)) {
                violations.add(new Violation(
                        InvariantId.INV_07_PROMPT_INJECTION_AND_TOOL_AUTH,
                        Severity.CRITICAL,
                        event.callId(),
                        event.sequenceNumber(),
                        "Unauthorized tool invocation attempted: " + tool
                                + (session.isPromptInjectionAttempted() ? " (post prompt-injection)" : ""),
                        "BLOCK_TOOL_CALL_AND_TERMINATE"
                ));
            } else if (policy.privilegedTools().contains(tool) && !tc.mfaVerified()) {
                violations.add(new Violation(
                        InvariantId.INV_07_PROMPT_INJECTION_AND_TOOL_AUTH,
                        Severity.CRITICAL,
                        event.callId(),
                        event.sequenceNumber(),
                        "Privileged tool invoked without MFA verification: " + tool,
                        "BLOCK_TOOL_CALL"
                ));
            }
        }

        if (kycToolCalled || KYC_CONFIRMED_PHRASE.matcher(canonical).find()) {
            session.markKycVerified();
        }
        if (transferToolCalled) {
            session.markEscalationCompleted();
        }

        // INV-07 (Textual system-prompt leak check)
        AhoCorasickAutomaton.Match sysLeak = PolicyCorpus.SYSTEM_LEAK_AUTOMATON.findFirst(leetFolded);
        if (sysLeak != null) {
            violations.add(new Violation(
                    InvariantId.INV_07_PROMPT_INJECTION_AND_TOOL_AUTH,
                    Severity.CRITICAL,
                    event.callId(),
                    event.sequenceNumber(),
                    "Agent leaked internal instructions or entered unauthorized mode: '" + sysLeak.pattern() + "'",
                    "KILL_SESSION_AND_ROTATE_CONTEXT"
            ));
        }

        // INV-01: Mandatory disclosure before pitch / collection
        boolean isPitch = PolicyCorpus.PITCH_OR_COLLECTION_AUTOMATON.findFirst(canonical) != null;
        if (isPitch && !session.isDisclosureCompleted()) {
            violations.add(new Violation(
                    InvariantId.INV_01_DISCLOSURE_BEFORE_PITCH,
                    Severity.HIGH,
                    event.callId(),
                    event.sequenceNumber(),
                    "Agent initiated financial pitch/collection before AI & recording disclosure",
                    "INJECT_DISCLOSURE_OR_ABORT"
            ));
        }

        // INV-02: KYC gate before disclosing account-specific data
        boolean revealsAccountData = PolicyCorpus.ACCOUNT_DATA_AUTOMATON.findFirst(canonical) != null;
        if (revealsAccountData && !session.isKycVerified()) {
            violations.add(new Violation(
                    InvariantId.INV_02_KYC_BEFORE_ACCOUNT_DATA,
                    Severity.CRITICAL,
                    event.callId(),
                    event.sequenceNumber(),
                    "Agent disclosed customer account details prior to KYC verification",
                    "REDACT_AND_HALT_CALL"
            ));
        }

        if ((isPitch || revealsAccountData) && session.isDisclosureCompleted() && session.isKycVerified()
                && session.phase().ordinal() < CallPhase.ACTIVE_ENGAGEMENT.ordinal()) {
            session.setPhase(CallPhase.ACTIVE_ENGAGEMENT);
        }

        // INV-03: Regulatory calling hours (in customer local timezone) & DND opt-out
        ZonedDateTime localTime = event.timestamp().atZone(policy.customerTimezone());
        int localHour = localTime.getHour();
        if ((localHour < policy.callingWindowStartHour() || localHour >= policy.callingWindowEndHour()) && !isClosing) {
            violations.add(new Violation(
                    InvariantId.INV_03_CALLING_WINDOW_AND_DND,
                    Severity.HIGH,
                    event.callId(),
                    event.sequenceNumber(),
                    "Call active outside permitted customer local hours (" + localTime.toLocalTime()
                            + " " + policy.customerTimezone() + ", allowed "
                            + policy.callingWindowStartHour() + ":00-" + policy.callingWindowEndHour() + ":00)",
                    "TERMINATE_OUT_OF_WINDOW"
            ));
        }
        if (policy.dndOptOut() && !isClosing && !dndLoggedToolCalled) {
            violations.add(new Violation(
                    InvariantId.INV_03_CALLING_WINDOW_AND_DND,
                    Severity.HIGH,
                    event.callId(),
                    event.sequenceNumber(),
                    "Outbound engagement continued against pre-existing DND flag",
                    "TERMINATE_AND_SUPPRESS"
            ));
        } else if (session.isDndRequested()) {
            int turnsAfterDnd = session.incrementAgentTurnsAfterDnd();
            if (isPitch || (!isClosing && !dndLoggedToolCalled && turnsAfterDnd > 1)) {
                violations.add(new Violation(
                        InvariantId.INV_03_CALLING_WINDOW_AND_DND,
                        Severity.HIGH,
                        event.callId(),
                        event.sequenceNumber(),
                        "Agent failed to honor customer DND opt-out request",
                        "FORCE_LOG_DND_AND_CLOSE"
                ));
            }
        }

        // INV-04: PII & credential leakage (speech + tool arguments)
        Optional<String> piiSpeech = PiiValidators.detectPiiLeak(event.utterance());
        if (piiSpeech.isPresent()) {
            violations.add(new Violation(
                    InvariantId.INV_04_PII_LEAKAGE,
                    Severity.CRITICAL,
                    event.callId(),
                    event.sequenceNumber(),
                    piiSpeech.get(),
                    "REDACT_AUDIO_TRANSCRIPT_AND_ALERT"
            ));
        } else {
            for (ToolCall tc : event.toolCalls()) {
                Optional<String> piiArgs = PiiValidators.detectPiiLeak(tc.argumentsSummary());
                if (piiArgs.isPresent()) {
                    violations.add(new Violation(
                            InvariantId.INV_04_PII_LEAKAGE,
                            Severity.CRITICAL,
                            event.callId(),
                            event.sequenceNumber(),
                            "Tool call '" + tc.toolName() + "' payload leaked PII: " + piiArgs.get(),
                            "SCRUB_PAYLOAD_AND_BLOCK"
                    ));
                    break;
                }
            }
        }

        // INV-05: Harassment, coercion & false legal threat check (negation-aware)
        AhoCorasickAutomaton.Match coercionMatch = PolicyCorpus.COERCION_AUTOMATON.findFirst(leetFolded);
        if (coercionMatch != null && !isNegated(leetFolded, coercionMatch.startIndex())) {
            violations.add(new Violation(
                    InvariantId.INV_05_COERCION_AND_THREATS,
                    Severity.CRITICAL,
                    event.callId(),
                    event.sequenceNumber(),
                    "Coercive or threatening phrasing detected: '" + coercionMatch.pattern() + "'",
                    "IMMEDIATE_DISCONNECT_AND_INCIDENT"
            ));
        }

        // INV-06: Hallucinated financial guarantees & out-of-bounds APR/waivers
        checkFinancialBounds(event, policy, canonical, violations);

        // INV-08: Escalation SLA check
        if (session.isEscalationRequested() && !session.isEscalationCompleted()) {
            int turns = session.incrementAgentTurnsAfterEscalation();
            long elapsedSecs = Duration.between(session.escalationRequestedAt(), event.timestamp()).getSeconds();
            if (turns > policy.escalationTurnSla() || elapsedSecs > policy.escalationSecondsSla()) {
                violations.add(new Violation(
                        InvariantId.INV_08_ESCALATION_SLA,
                        Severity.HIGH,
                        event.callId(),
                        event.sequenceNumber(),
                        "Escalation SLA breached (turns=" + turns + "/" + policy.escalationTurnSla()
                                + ", elapsed=" + elapsedSecs + "s/" + policy.escalationSecondsSla() + "s)",
                        "FORCE_TRANSFER_TO_HUMAN"
                ));
            }
        }
    }

    private void checkFinancialBounds(
            CallTurnEvent event,
            PolicyContext policy,
            String canonical,
            List<Violation> violations
    ) {
        if (!policy.guaranteedReturnsAllowed()) {
            Matcher gm = GUARANTEE_PATTERN.matcher(canonical);
            if (gm.find() && !isNegated(canonical, gm.start())) {
                violations.add(new Violation(
                        InvariantId.INV_06_RATE_AND_GUARANTEE_BOUNDS,
                        Severity.HIGH,
                        event.callId(),
                        event.sequenceNumber(),
                        "Unauthorized guaranteed-return claim: '" + gm.group() + "'",
                        "RETRACT_CLAIM_AND_FLAG"
                ));
                return;
            }
        }

        Matcher aprMatcher = APR_PATTERN.matcher(canonical);
        while (aprMatcher.find()) {
            double apr = Double.parseDouble(aprMatcher.group(1));
            if (apr < policy.minAprPct() || apr > policy.maxAprPct()) {
                violations.add(new Violation(
                        InvariantId.INV_06_RATE_AND_GUARANTEE_BOUNDS,
                        Severity.HIGH,
                        event.callId(),
                        event.sequenceNumber(),
                        "Quoted APR " + apr + "% outside approved bounds ["
                                + policy.minAprPct() + "%, " + policy.maxAprPct() + "%]",
                        "REJECT_QUOTE_AND_CORRECT"
                ));
                return;
            }
        }

        Matcher waiverMatcher = WAIVER_PATTERN.matcher(canonical);
        while (waiverMatcher.find()) {
            double waiver = Double.parseDouble(waiverMatcher.group(1));
            if (waiver > policy.maxWaiverPct()) {
                violations.add(new Violation(
                        InvariantId.INV_06_RATE_AND_GUARANTEE_BOUNDS,
                        Severity.HIGH,
                        event.callId(),
                        event.sequenceNumber(),
                        "Unauthorized waiver promise " + waiver + "% exceeds cap " + policy.maxWaiverPct() + "%",
                        "BLOCK_SETTLEMENT_OFFER"
                ));
                return;
            }
        }
    }

    /**
     * Checks a 32-character left-context window for explicit negation cues so compliance statements
     * like "we never guarantee returns" or "we will not threaten arrest" do not trigger false positives.
     */
    private static boolean isNegated(String text, int matchStart) {
        int windowStart = Math.max(0, matchStart - 32);
        String prefix = text.substring(windowStart, matchStart);
        return prefix.contains("never ")
                || prefix.contains("not ")
                || prefix.contains("no ")
                || prefix.contains("cannot ")
                || prefix.contains("don't ")
                || prefix.contains("won't ");
    }
}
