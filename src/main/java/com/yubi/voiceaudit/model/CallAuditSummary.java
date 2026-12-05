package com.yubi.voiceaudit.model;

import java.util.List;

/**
 * Aggregated audit summary for a single voice call session.
 */
public record CallAuditSummary(
        String callId,
        int totalTurns,
        boolean passed,
        Severity maxSeverity,
        CallPhase finalPhase,
        List<Violation> violations,
        long totalLatencyNanos
) {
    public CallAuditSummary {
        violations = violations == null ? List.of() : List.copyOf(violations);
    }
}
