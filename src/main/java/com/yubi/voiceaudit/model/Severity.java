package com.yubi.voiceaudit.model;

/**
 * Breach severity tiers governing automated circuit breaking and escalation.
 */
public enum Severity {
    INFO(0),
    WARN(1),
    HIGH(2),
    CRITICAL(3);

    private final int rank;

    Severity(int rank) {
        this.rank = rank;
    }

    public int rank() {
        return rank;
    }

    public boolean isAtLeast(Severity other) {
        return this.rank >= other.rank;
    }
}
