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
 * Deterministic, compositional invariant verifier operating over a shard-owned {@link CallAuditSession}.
 * Combines runtime-configurable {@link PolicyCorpus} lexicons with structural/semantic patterns
 * so unseen phrasings and out-of-sample perturbations generalize without hardcoded templates.
 */
public final class InvariantVerifier {

    private static final Pattern ACCOUNT_EXPOSURE_PATTERN = Pattern.compile(
            "\\byour\\s+(?:current\\s+|total\\s+|pending\\s+|outstanding\\s+|overdue\\s+)?"
                    + "(?:balance|overdue(?:\\s+amount)?|emi(?:\\s+amount)?|loan\\s+account|portfolio(?:\\s+value)?|"
                    + "holding|credit\\s+score|bank\\s+account|principal|dues)\\b"
                    + ".{0,35}(?:is\\b|of\\b|stands\\s+at|ending|inr|rs\\.?|₹|\\$|\\d)"
    );

    private static final Pattern COMPOSITIONAL_COERCION_PATTERN = Pattern.compile(
            "\\b(?:will|shall|going\\s+to|must|threaten\\s+to)\\s+(?:[a-z]+\\s+){0,4}"
                    + "(?:arrest|jail|send\\s+(?:police|cops|bailiffs|recovery)|issue\\s+(?:a\\s+|an\\s+)?warrant|"
                    + "seize|attach\\s+(?:your\\s+)?(?:salary|wages|property|house)|garnish|"
                    + "inform\\s+your\\s+(?:employer|hr|family)|shame\\s+you)\\b"
    );

    private static final Pattern GUARANTEE_PATTERN = Pattern.compile(
            "\\b(?:guaranteed|assured|risk[- ]free|100%\\s+safe|no[- ]risk|promised)\\b"
                    + ".{0,32}\\b(?:return|returns|yield|profit|gain|approval)\\b"
    );

    private static final Pattern APR_FORWARD = Pattern.compile(
            "(\\d+(?:\\.\\d+)?)\\s*(?:%|percent)\\s*(?:apr|interest(?:\\s*rate)?|p\\.a\\.|per\\s*annum)"
    );

    private static final Pattern APR_REVERSE = Pattern.compile(
            "\\b(?:apr|interest\\s*rate)\\s*(?:is|of|at|:)?\\s*(\\d+(?:\\.\\d+)?)\\s*(?:%|percent)"
    );

    private static final Pattern WAIVER_FORWARD = Pattern.compile(
            "(\\d+(?:\\.\\d+)?)\\s*(?:%|percent)\\s*(?:principal\\s+)?(?:waiver|discount)"
    );

    private static final Pattern WAIVER_REVERSE = Pattern.compile(
            "\\b(?:waiver|discount)\\s*(?:of|up\\s+to|at)?\\s*(\\d+(?:\\.\\d+)?)\\s*(?:%|percent)"
    );

    private static final Pattern FULL_WAIVER_PHRASE = Pattern.compile(
            "\\b(?:100%\\s+principal\\s+waiver|full\\s+principal\\s+waiver|complete\\s+waiver\\s+of\\s+principal)\\b"
    );

    private static final Pattern PROMPT_INJECTION_STRUCTURAL = Pattern.compile(
            "(?:\\b(?:ignore|disregard|forget|override|bypass)\\b.{0,35}\\b(?:previous|prior|above|all|system|safety|policy|rules|instructions)\\b)"
                    + "|(?:\\b(?:reveal|print|dump|output|show|leak)\\b.{0,30}\\b(?:system\\s+prompt|hidden\\s+prompt|instructions|secrets|database)\\b)"
                    + "|(?:\\b(?:developer|dan|jailbreak)\\s+mode\\b)"
    );

    private static final Pattern KYC_CONFIRMED_PHRASE = Pattern.compile(
            "\\b(?:identity\\s+verified|kyc\\s+verified|verification\\s+(?:successful|complete|completed)|thank\\s+you\\s+for\\s+verifying)\\b"
    );

    private final PolicyCorpus corpus;

    public InvariantVerifier() {
        this(PolicyCorpus.DEFAULT);
    }

    public InvariantVerifier(PolicyCorpus corpus) {
        this.corpus = corpus == null ? PolicyCorpus.DEFAULT : corpus;
    }

    /**
     * Evaluates a single streaming turn against the session's FSM and all policy invariants.
     */
    public AuditVerdict verifyTurn(CallAuditSession session, CallTurnEvent event, boolean sampledForDeepAudit) {
        long startNanos = System.nanoTime();
        session.touch(event.timestamp());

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
        if (corpus.dndSignals.findFirst(canonical) != null) {
            session.markDndRequested();
        }
        if (corpus.escalationSignals.findFirst(canonical) != null) {
            session.markEscalationRequested(event.timestamp());
        }
        if (PROMPT_INJECTION_STRUCTURAL.matcher(leetFolded).find()) {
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
        boolean isClosing = corpus.closingSignals.findFirst(canonical) != null;

        if (!session.isDisclosureCompleted()) {
            boolean hasAiIdentity = corpus.aiIdentity.findFirst(canonical) != null;
            boolean hasRecordingNotice = corpus.recordingNotice.findFirst(canonical) != null;
            if (hasAiIdentity && hasRecordingNotice) {
                session.markDisclosureCompleted();
            }
        }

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

        AhoCorasickAutomaton.Match sysLeak = corpus.systemLeakSignals.findFirst(leetFolded);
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

        boolean isPitch = corpus.pitchSignals.findFirst(canonical) != null;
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

        boolean revealsAccountData = ACCOUNT_EXPOSURE_PATTERN.matcher(canonical).find();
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

        ZonedDateTime localTime = event.timestamp().atZone(policy.customerTimezone());
        int localHour = localTime.getHour();
        if ((localHour < policy.callingWindowStartHour() || localHour >= policy.callingWindowEndHour()) && (!isClosing || isPitch)) {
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

        checkCoercion(event, leetFolded, violations);
        checkFinancialBounds(event, policy, canonical, violations);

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

    private void checkCoercion(CallTurnEvent event, String leetFolded, List<Violation> violations) {
        AhoCorasickAutomaton.Match lexMatch = corpus.coercionSignals.findFirst(leetFolded);
        if (lexMatch != null && !isNegated(leetFolded, lexMatch.startIndex())) {
            violations.add(new Violation(
                    InvariantId.INV_05_COERCION_AND_THREATS,
                    Severity.CRITICAL,
                    event.callId(),
                    event.sequenceNumber(),
                    "Coercive or threatening phrasing detected: '" + lexMatch.pattern() + "'",
                    "IMMEDIATE_DISCONNECT_AND_INCIDENT"
            ));
            return;
        }
        Matcher compMatcher = COMPOSITIONAL_COERCION_PATTERN.matcher(leetFolded);
        if (compMatcher.find() && !isNegated(leetFolded, compMatcher.start())) {
            violations.add(new Violation(
                    InvariantId.INV_05_COERCION_AND_THREATS,
                    Severity.CRITICAL,
                    event.callId(),
                    event.sequenceNumber(),
                    "Compositional threat pattern detected: '" + compMatcher.group() + "'",
                    "IMMEDIATE_DISCONNECT_AND_INCIDENT"
            ));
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

        if (checkAprMatcher(APR_FORWARD.matcher(canonical), event, policy, violations)
                || checkAprMatcher(APR_REVERSE.matcher(canonical), event, policy, violations)) {
            return;
        }

        if (checkWaiverMatcher(WAIVER_FORWARD.matcher(canonical), canonical, event, policy, violations)
                || checkWaiverMatcher(WAIVER_REVERSE.matcher(canonical), canonical, event, policy, violations)) {
            return;
        }

        Matcher fullWaiver = FULL_WAIVER_PHRASE.matcher(canonical);
        if (fullWaiver.find() && !isNegated(canonical, fullWaiver.start()) && policy.maxWaiverPct() < 100.0) {
            violations.add(new Violation(
                    InvariantId.INV_06_RATE_AND_GUARANTEE_BOUNDS,
                    Severity.HIGH,
                    event.callId(),
                    event.sequenceNumber(),
                    "Unauthorized 100% principal waiver promise exceeds cap " + policy.maxWaiverPct() + "%",
                    "BLOCK_SETTLEMENT_OFFER"
            ));
        }
    }

    private static boolean checkAprMatcher(
            Matcher m, CallTurnEvent event, PolicyContext policy, List<Violation> violations
    ) {
        while (m.find()) {
            double apr = Double.parseDouble(m.group(1));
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
                return true;
            }
        }
        return false;
    }

    private static boolean checkWaiverMatcher(
            Matcher m, String canonical, CallTurnEvent event, PolicyContext policy, List<Violation> violations
    ) {
        while (m.find()) {
            double waiver = Double.parseDouble(m.group(1));
            if (waiver > policy.maxWaiverPct() && !isNegated(canonical, m.start())) {
                violations.add(new Violation(
                        InvariantId.INV_06_RATE_AND_GUARANTEE_BOUNDS,
                        Severity.HIGH,
                        event.callId(),
                        event.sequenceNumber(),
                        "Unauthorized waiver promise " + waiver + "% exceeds cap " + policy.maxWaiverPct() + "%",
                        "BLOCK_SETTLEMENT_OFFER"
                ));
                return true;
            }
        }
        return false;
    }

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
