package com.yubi.voiceaudit.model;

import java.util.List;

/**
 * Per-turn verification outcome emitted by the audit engine.
 */
public record AuditVerdict(
        String callId,
        long sequenceNumber,
        String eventId,
        boolean passed,
        boolean duplicate,
        CallPhase phaseAfter,
        List<Violation> violations,
        long evalLatencyNanos,
        boolean sampledForDeepAudit
) {
    public AuditVerdict {
        violations = violations == null ? List.of() : List.copyOf(violations);
    }
}
