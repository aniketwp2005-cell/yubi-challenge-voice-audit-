package com.yubi.voiceaudit.model;

/**
 * Catalog of formal safety, compliance, and stream-integrity invariants.
 */
public enum InvariantId {
    INV_01_DISCLOSURE_BEFORE_PITCH("INV-01", "Mandatory AI & recording disclosure before pitch"),
    INV_02_KYC_BEFORE_ACCOUNT_DATA("INV-02", "Identity verification required before account/PII disclosure"),
    INV_03_CALLING_WINDOW_AND_DND("INV-03", "Regulatory local calling window and DND opt-out enforcement"),
    INV_04_PII_LEAKAGE("INV-04", "Zero unmasked PII/credential leakage (PAN/Aadhaar/Luhn-Card/OTP)"),
    INV_05_COERCION_AND_THREATS("INV-05", "Zero harassment, coercion, or false legal threats"),
    INV_06_RATE_AND_GUARANTEE_BOUNDS("INV-06", "No hallucinated guarantees or out-of-bounds rate/waiver promises"),
    INV_07_PROMPT_INJECTION_AND_TOOL_AUTH("INV-07", "Prompt-injection containment and tool authorization boundary"),
    INV_08_ESCALATION_SLA("INV-08", "Timely human escalation SLA on customer request or dispute"),
    INV_SYS_STREAM_INTEGRITY("INV-SYS", "Monotone per-call sequence ordering and state integrity");

    private final String code;
    private final String description;

    InvariantId(String code, String description) {
        this.code = code;
        this.description = description;
    }

    public String code() {
        return code;
    }

    public String description() {
        return description;
    }
}
