package com.yubi.voiceaudit.model;

/**
 * Represents a single deterministic invariant breach detected at a specific turn.
 */
public record Violation(
        InvariantId invariantId,
        Severity severity,
        String callId,
        long sequenceNumber,
        String evidence,
        String remediationAction
) {
}
