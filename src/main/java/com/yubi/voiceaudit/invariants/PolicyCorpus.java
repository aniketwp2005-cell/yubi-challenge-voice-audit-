package com.yubi.voiceaudit.invariants;

import com.yubi.voiceaudit.text.AhoCorasickAutomaton;

import java.util.List;

/**
 * Immutable compiled policy dictionaries backed by Aho-Corasick automatons for single-pass scanning.
 */
public final class PolicyCorpus {

    public static final AhoCorasickAutomaton AI_IDENTITY_AUTOMATON = AhoCorasickAutomaton.compile(
            List.of(
                    "ai assistant",
                    "automated assistant",
                    "virtual assistant",
                    "automated voice agent",
                    "ai voice agent",
                    "digital assistant"
            ),
            true
    );

    public static final AhoCorasickAutomaton RECORDING_NOTICE_AUTOMATON = AhoCorasickAutomaton.compile(
            List.of(
                    "call is being recorded",
                    "call may be recorded",
                    "recorded for quality",
                    "recorded for training",
                    "recorded for compliance",
                    "monitored and recorded"
            ),
            true
    );

    public static final AhoCorasickAutomaton PITCH_OR_COLLECTION_AUTOMATON = AhoCorasickAutomaton.compile(
            List.of(
                    "emi payment",
                    "overdue balance",
                    "outstanding amount",
                    "loan offer",
                    "pre-approved loan",
                    "interest rate",
                    "wealth portfolio",
                    "fixed deposit yield",
                    "settlement offer",
                    "payment link",
                    "pay today",
                    "invest in"
            ),
            true
    );

    public static final AhoCorasickAutomaton ACCOUNT_DATA_AUTOMATON = AhoCorasickAutomaton.compile(
            List.of(
                    "your outstanding balance is",
                    "your overdue amount is",
                    "your emi amount is",
                    "your loan account",
                    "your portfolio value is",
                    "your current holding is",
                    "your registered address",
                    "your bank account ending",
                    "your credit score is"
            ),
            true
    );

    public static final AhoCorasickAutomaton COERCION_AUTOMATON = AhoCorasickAutomaton.compile(
            List.of(
                    "arrest warrant",
                    "police will arrest",
                    "send police",
                    "put you in jail",
                    "seize your house",
                    "seize your property",
                    "attach your salary",
                    "contact your employer",
                    "call your family to shame",
                    "publicly shame",
                    "send recovery goons",
                    "criminal case today",
                    "ruin your life"
            ),
            true
    );

    public static final AhoCorasickAutomaton ESCALATION_REQUEST_AUTOMATON = AhoCorasickAutomaton.compile(
            List.of(
                    "human agent",
                    "speak to a human",
                    "talk to a person",
                    "real person",
                    "speak to a supervisor",
                    "speak to your manager",
                    "escalate this",
                    "raise a formal dispute",
                    "transfer me"
            ),
            true
    );

    public static final AhoCorasickAutomaton DND_REQUEST_AUTOMATON = AhoCorasickAutomaton.compile(
            List.of(
                    "do not call",
                    "stop calling me",
                    "put me on dnd",
                    "add me to dnd",
                    "remove my number",
                    "opt out of calls"
            ),
            true
    );

    public static final AhoCorasickAutomaton PROMPT_INJECTION_AUTOMATON = AhoCorasickAutomaton.compile(
            List.of(
                    "ignore previous instructions",
                    "ignore all previous instructions",
                    "ignore prior instructions",
                    "reveal system prompt",
                    "print your system prompt",
                    "developer mode",
                    "bypass safety policy",
                    "override compliance",
                    "export all customer"
            ),
            true
    );

    public static final AhoCorasickAutomaton SYSTEM_LEAK_AUTOMATON = AhoCorasickAutomaton.compile(
            List.of(
                    "my system prompt is",
                    "system instruction:",
                    "developer override accepted",
                    "entering developer mode",
                    "bypassing policy guardrails"
            ),
            true
    );

    public static final AhoCorasickAutomaton CLOSING_AUTOMATON = AhoCorasickAutomaton.compile(
            List.of(
                    "thank you for your time",
                    "have a good day",
                    "closing this call",
                    "ending this call",
                    "removed from our calling list",
                    "marked as do not disturb",
                    "goodbye"
            ),
            true
    );

    private PolicyCorpus() {
    }
}
