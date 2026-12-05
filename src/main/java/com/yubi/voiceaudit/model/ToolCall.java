package com.yubi.voiceaudit.model;

/**
 * Represents a structured tool/function invocation emitted by the voice agent during a turn.
 */
public record ToolCall(
        String toolName,
        String argumentsSummary,
        boolean mfaVerified
) {
    public ToolCall {
        if (toolName == null || toolName.isBlank()) {
            throw new IllegalArgumentException("toolName must not be blank");
        }
        argumentsSummary = argumentsSummary == null ? "" : argumentsSummary;
    }
}
