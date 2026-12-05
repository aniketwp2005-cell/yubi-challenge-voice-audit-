package com.yubi.voiceaudit.model;

import java.time.Instant;
import java.util.List;

/**
 * Immutable streaming event representing one turn (or terminal boundary) in a voice call.
 */
public record CallTurnEvent(
        String eventId,
        String callId,
        long sequenceNumber,
        Instant timestamp,
        SpeakerRole role,
        String utterance,
        List<ToolCall> toolCalls,
        boolean isTerminal,
        PolicyContext policyContext
) {
    public CallTurnEvent {
        if (eventId == null || eventId.isBlank()) {
            throw new IllegalArgumentException("eventId must not be blank");
        }
        if (callId == null || callId.isBlank()) {
            throw new IllegalArgumentException("callId must not be blank");
        }
        if (sequenceNumber < 0) {
            throw new IllegalArgumentException("sequenceNumber must be >= 0");
        }
        if (timestamp == null) {
            throw new IllegalArgumentException("timestamp must not be null");
        }
        if (role == null) {
            throw new IllegalArgumentException("role must not be null");
        }
        utterance = utterance == null ? "" : utterance;
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
        policyContext = policyContext == null ? PolicyContext.defaultFintechPolicy() : policyContext;
    }
}
