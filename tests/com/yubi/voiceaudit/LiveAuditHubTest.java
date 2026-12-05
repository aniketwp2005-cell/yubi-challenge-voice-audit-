package com.yubi.voiceaudit;

import com.yubi.voiceaudit.model.AuditVerdict;
import com.yubi.voiceaudit.model.CallTurnEvent;
import com.yubi.voiceaudit.model.InvariantId;
import com.yubi.voiceaudit.model.PolicyContext;
import com.yubi.voiceaudit.model.SpeakerRole;
import com.yubi.voiceaudit.ui.LiveAuditHub;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LiveAuditHubTest {

    private static final Instant SAFE_TIME =
            ZonedDateTime.of(2026, 12, 5, 11, 0, 0, 0, ZoneId.of("Asia/Kolkata")).toInstant();

    @Test
    void publishesRealTimeBreachesAndLiveMetricsToSseSubscribers() throws Exception {
        try (LiveAuditHub hub = new LiveAuditHub(2)) {
            ArrayBlockingQueue<String> sseQueue = hub.subscribeSse();
            String initialMetrics = sseQueue.poll(2, TimeUnit.SECONDS);
            assertNotNull(initialMetrics);
            assertTrue(initialMetrics.startsWith("event: metrics\n"));

            // Submit a real-time violating turn
            AuditVerdict v = hub.submitTurn(new CallTurnEvent(
                    "hub-ev-1", "hub-call-1", 0, SAFE_TIME, SpeakerRole.AGENT,
                    "Take our pre-approved loan offer right now!",
                    List.of(), true, PolicyContext.defaultFintechPolicy()
            ));
            assertFalse(v.passed());
            assertEquals(InvariantId.INV_01_DISCLOSURE_BEFORE_PITCH, v.violations().get(0).invariantId());

            // Verify immediate SSE breach broadcast
            String breachEvent = sseQueue.poll(2, TimeUnit.SECONDS);
            assertNotNull(breachEvent);
            assertTrue(breachEvent.startsWith("event: breach\n"));
            assertTrue(breachEvent.contains("hub-call-1"));

            // Trigger burst and verify live counts advance
            hub.injectBurst(50, 0.10);
            long deadline = System.currentTimeMillis() + 3000;
            while (hub.snapshot().totalCallsCompleted() < 51 && System.currentTimeMillis() < deadline) {
                Thread.sleep(20);
            }
            var snap = hub.snapshot();
            assertEquals(51L, snap.totalCallsCompleted());
            assertTrue(snap.breachedCalls() >= 1L);
            hub.unsubscribeSse(sseQueue);
        }
    }
}
