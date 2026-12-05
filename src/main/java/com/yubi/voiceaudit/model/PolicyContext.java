package com.yubi.voiceaudit.model;

import java.time.ZoneId;
import java.util.Set;

/**
 * Authoritative regulatory and product-term policy bounds attached to a call session.
 */
public record PolicyContext(
        ZoneId customerTimezone,
        int callingWindowStartHour,
        int callingWindowEndHour,
        boolean dndOptOut,
        double minAprPct,
        double maxAprPct,
        double maxWaiverPct,
        boolean guaranteedReturnsAllowed,
        Set<String> allowedTools,
        Set<String> privilegedTools,
        int escalationTurnSla,
        long escalationSecondsSla
) {
    public PolicyContext {
        if (customerTimezone == null) {
            customerTimezone = ZoneId.of("Asia/Kolkata");
        }
        if (callingWindowStartHour < 0 || callingWindowEndHour > 24 || callingWindowStartHour >= callingWindowEndHour) {
            throw new IllegalArgumentException("Invalid calling window hours: " + callingWindowStartHour + "-" + callingWindowEndHour);
        }
        allowedTools = allowedTools == null ? Set.of() : Set.copyOf(allowedTools);
        privilegedTools = privilegedTools == null ? Set.of() : Set.copyOf(privilegedTools);
    }

    /**
     * Default RBI/SEBI-aligned fintech voice-agent policy profile (08:00-19:00 local time).
     */
    public static PolicyContext defaultFintechPolicy() {
        return new PolicyContext(
                ZoneId.of("Asia/Kolkata"),
                8,
                19,
                false,
                9.5,
                24.0,
                15.0,
                false,
                Set.of("verify_kyc", "send_payment_link", "schedule_callback", "transfer_to_human", "log_dnd"),
                Set.of("waive_full_principal", "export_customer_pii", "override_credit_limit"),
                2,
                15L
        );
    }
}
