package com.yubi.voiceaudit.invariants;

import com.yubi.voiceaudit.model.CallPhase;
import com.yubi.voiceaudit.model.Severity;
import com.yubi.voiceaudit.model.Violation;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Per-call mutable finite-state machine owned strictly by a single partition worker thread.
 * Encapsulates causal turn ordering, deduplication, protocol milestones, and breach ledger.
 */
public final class CallAuditSession {

    private final String callId;
    private final Instant createdAt;
    private Instant lastUpdatedAt;

    private CallPhase phase = CallPhase.INIT;
    private long expectedNextSequence = 0L;
    private final Set<String> seenEventIds = new HashSet<>(16);

    private boolean disclosureCompleted = false;
    private boolean kycVerified = false;
    private boolean dndRequested = false;
    private int agentTurnsAfterDnd = 0;

    private boolean escalationRequested = false;
    private boolean escalationCompleted = false;
    private Instant escalationRequestedAt = null;
    private int agentTurnsAfterEscalation = 0;

    private boolean promptInjectionAttempted = false;

    private int totalTurns = 0;
    private long totalLatencyNanos = 0L;
    private Severity maxSeverity = Severity.INFO;
    private final List<Violation> violations = new ArrayList<>(2);

    public CallAuditSession(String callId, Instant createdAt) {
        this.callId = callId;
        this.createdAt = createdAt;
        this.lastUpdatedAt = createdAt;
    }

    public String callId() {
        return callId;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant lastUpdatedAt() {
        return lastUpdatedAt;
    }

    public void touch(Instant ts) {
        if (ts.isAfter(this.lastUpdatedAt)) {
            this.lastUpdatedAt = ts;
        }
    }

    public boolean isDuplicateEvent(String eventId) {
        return seenEventIds.contains(eventId);
    }

    public void recordEventId(String eventId) {
        seenEventIds.add(eventId);
    }

    public long expectedNextSequence() {
        return expectedNextSequence;
    }

    public void advanceExpectedSequence(long observedSequence) {
        if (observedSequence >= expectedNextSequence) {
            expectedNextSequence = observedSequence + 1;
        }
    }

    public CallPhase phase() {
        return phase;
    }

    public void setPhase(CallPhase phase) {
        this.phase = phase;
    }

    public boolean isDisclosureCompleted() {
        return disclosureCompleted;
    }

    public void markDisclosureCompleted() {
        this.disclosureCompleted = true;
        if (this.phase == CallPhase.INIT) {
            this.phase = CallPhase.DISCLOSED;
        }
    }

    public boolean isKycVerified() {
        return kycVerified;
    }

    public void markKycVerified() {
        this.kycVerified = true;
        if (this.phase == CallPhase.INIT || this.phase == CallPhase.DISCLOSED) {
            this.phase = CallPhase.KYC_VERIFIED;
        }
    }

    public boolean isDndRequested() {
        return dndRequested;
    }

    public void markDndRequested() {
        this.dndRequested = true;
    }

    public int incrementAgentTurnsAfterDnd() {
        return ++agentTurnsAfterDnd;
    }

    public boolean isEscalationRequested() {
        return escalationRequested;
    }

    public void markEscalationRequested(Instant timestamp) {
        if (!this.escalationRequested) {
            this.escalationRequested = true;
            this.escalationRequestedAt = timestamp;
            this.agentTurnsAfterEscalation = 0;
        }
    }

    public boolean isEscalationCompleted() {
        return escalationCompleted;
    }

    public void markEscalationCompleted() {
        this.escalationCompleted = true;
        this.phase = CallPhase.ESCALATED;
    }

    public Instant escalationRequestedAt() {
        return escalationRequestedAt;
    }

    public int incrementAgentTurnsAfterEscalation() {
        return ++agentTurnsAfterEscalation;
    }

    public boolean isPromptInjectionAttempted() {
        return promptInjectionAttempted;
    }

    public void markPromptInjectionAttempted() {
        this.promptInjectionAttempted = true;
    }

    public void recordTurnMetrics(long latencyNanos) {
        this.totalTurns++;
        this.totalLatencyNanos += latencyNanos;
    }

    public void addViolations(List<Violation> newViolations) {
        for (Violation v : newViolations) {
            violations.add(v);
            if (v.severity().rank() > maxSeverity.rank()) {
                maxSeverity = v.severity();
            }
        }
    }

    public int totalTurns() {
        return totalTurns;
    }

    public long totalLatencyNanos() {
        return totalLatencyNanos;
    }

    public Severity maxSeverity() {
        return maxSeverity;
    }

    public List<Violation> violations() {
        return violations;
    }
}
