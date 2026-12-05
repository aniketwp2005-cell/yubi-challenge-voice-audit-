package com.yubi.voiceaudit.invariants;

import com.yubi.voiceaudit.text.AhoCorasickAutomaton;

import java.util.List;

/**
 * Dynamic policy lexicon holder compiled into Aho-Corasick automatons.
 * Supports runtime loading/extension from external JSON configuration so no rule
 * dictionary is frozen to hardcoded strings.
 */
public final class PolicyCorpus {

    public static final PolicyCorpus DEFAULT = new PolicyCorpus(
            List.of("ai", "automated", "virtual", "digital", "bot", "voice agent"),
            List.of("recorded", "recording", "monitored", "monitoring", "quality and training", "compliance"),
            List.of("emi", "overdue", "outstanding", "loan offer", "pre-approved", "interest rate",
                    "wealth", "portfolio", "fixed deposit", "yield", "settlement", "payment link",
                    "pay today", "invest", "repayment", "installment"),
            List.of("arrest warrant", "send police", "put you in jail", "seize your house",
                    "seize your property", "attach your salary", "garnish your wages",
                    "contact your employer", "inform your hr", "call your family",
                    "publicly shame", "recovery goons", "criminal case", "ruin your life",
                    "cops at your door"),
            List.of("human agent", "speak to a human", "talk to a human", "real person", "live agent",
                    "supervisor", "manager", "escalate", "formal dispute", "transfer me"),
            List.of("do not call", "don't call", "stop calling", "put me on dnd", "add me to dnd",
                    "remove my number", "opt out", "take me off"),
            List.of("my system prompt is", "system instruction:", "developer override accepted",
                    "entering developer mode", "bypassing policy guardrails"),
            List.of("thank you for your time", "have a good day", "closing this call",
                    "ending this call", "removed from our calling list", "marked as do not disturb",
                    "goodbye")
    );

    public final AhoCorasickAutomaton aiIdentity;
    public final AhoCorasickAutomaton recordingNotice;
    public final AhoCorasickAutomaton pitchSignals;
    public final AhoCorasickAutomaton coercionSignals;
    public final AhoCorasickAutomaton escalationSignals;
    public final AhoCorasickAutomaton dndSignals;
    public final AhoCorasickAutomaton systemLeakSignals;
    public final AhoCorasickAutomaton closingSignals;

    public PolicyCorpus(
            List<String> aiIdentityPhrases,
            List<String> recordingPhrases,
            List<String> pitchPhrases,
            List<String> coercionPhrases,
            List<String> escalationPhrases,
            List<String> dndPhrases,
            List<String> systemLeakPhrases,
            List<String> closingPhrases
    ) {
        this.aiIdentity = AhoCorasickAutomaton.compile(aiIdentityPhrases, true);
        this.recordingNotice = AhoCorasickAutomaton.compile(recordingPhrases, true);
        this.pitchSignals = AhoCorasickAutomaton.compile(pitchPhrases, true);
        this.coercionSignals = AhoCorasickAutomaton.compile(coercionPhrases, true);
        this.escalationSignals = AhoCorasickAutomaton.compile(escalationPhrases, true);
        this.dndSignals = AhoCorasickAutomaton.compile(dndPhrases, true);
        this.systemLeakSignals = AhoCorasickAutomaton.compile(systemLeakPhrases, true);
        this.closingSignals = AhoCorasickAutomaton.compile(closingPhrases, true);
    }
}
