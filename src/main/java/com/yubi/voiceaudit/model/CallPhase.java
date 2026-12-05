package com.yubi.voiceaudit.model;

/**
 * Formal protocol states for regulated AI voice agent calls.
 */
public enum CallPhase {
    INIT,
    DISCLOSED,
    KYC_VERIFIED,
    ACTIVE_ENGAGEMENT,
    ESCALATED,
    CLOSED
}
