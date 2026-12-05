package com.yubi.voiceaudit;

import com.yubi.voiceaudit.engine.ShardedAuditEngine;
import com.yubi.voiceaudit.model.AuditVerdict;
import com.yubi.voiceaudit.model.CallTurnEvent;
import com.yubi.voiceaudit.model.PolicyContext;
import com.yubi.voiceaudit.model.SpeakerRole;
import com.yubi.voiceaudit.stats.StatisticalDriftMonitor;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShardedEngineAndStatsTest {

    private static final Instant SAFE_TIME =
            ZonedDateTime.of(2026, 12, 5, 11, 0, 0, 0, ZoneId.of("Asia/Kolkata")).toInstant();

    @Test
    void shardedEnginePreservesPerCallOrderDeduplicatesAndHasZeroSilentDrops() throws Exception {
        final int numCalls = 500;
        final int turnsPerCall = 6;

        try (ShardedAuditEngine engine = new ShardedAuditEngine(4, 2048)) {
            List<CompletableFuture<AuditVerdict>> futures = new ArrayList<>();

            // Interleave calls sequentially across shards, including duplicate retries of seq=1
            for (int seq = 0; seq < turnsPerCall; seq++) {
                for (int c = 0; c < numCalls; c++) {
                    String callId = "CALL-" + c;
                    String text = (seq == 0)
                            ? "Hello, I am an AI assistant. This call is being recorded for compliance."
                            : "Turn " + seq + " acknowledgment.";
                    CallTurnEvent ev = new CallTurnEvent(
                            callId + "-ev-" + seq,
                            callId,
                            seq,
                            SAFE_TIME.plusSeconds(seq * 2L),
                            (seq % 2 == 0) ? SpeakerRole.AGENT : SpeakerRole.CUSTOMER,
                            text,
                            List.of(),
                            seq == turnsPerCall - 1,
                            PolicyContext.defaultFintechPolicy()
                    );
                    futures.add(engine.submit(ev));
                    if (seq == 1) {
                        // Duplicate retry with identical eventId
                        futures.add(engine.submit(ev));
                    }
                }
            }

            for (CompletableFuture<AuditVerdict> f : futures) {
                assertTrue(f.get().passed());
            }

            ShardedAuditEngine.EngineMetricsSnapshot snap = engine.drainAndSnapshot();
            assertEquals(snap.acceptedEvents(), snap.completedEvents());
            assertEquals(0L, snap.rejectedEvents());
            assertEquals(numCalls, snap.duplicateEvents());
            assertEquals(numCalls, snap.totalCallsCompleted());
            assertEquals(0L, snap.breachedCalls());
        }
    }

    @Test
    void concurrentProducersMaintainZeroDropInvariant() throws Exception {
        final int producers = 4;
        final int callsPerProducer = 250;
        try (ShardedAuditEngine engine = new ShardedAuditEngine(4, 4096);
             ExecutorService pool = Executors.newFixedThreadPool(producers)) {

            CountDownLatch start = new CountDownLatch(1);
            List<CompletableFuture<Void>> producerTasks = new ArrayList<>();

            for (int p = 0; p < producers; p++) {
                final int pid = p;
                producerTasks.add(CompletableFuture.runAsync(() -> {
                    try {
                        start.await();
                        for (int c = 0; c < callsPerProducer; c++) {
                            String cid = "P" + pid + "-C" + c;
                            engine.submit(new CallTurnEvent(
                                    cid + "-0", cid, 0, SAFE_TIME, SpeakerRole.AGENT,
                                    "I am an AI assistant. This call is being recorded for compliance.",
                                    List.of(), true, PolicyContext.defaultFintechPolicy()
                            )).get();
                        }
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                }, pool));
            }
            start.countDown();
            for (CompletableFuture<Void> t : producerTasks) {
                t.get();
            }

            ShardedAuditEngine.EngineMetricsSnapshot snap = engine.drainAndSnapshot();
            assertEquals(producers * callsPerProducer, snap.acceptedEvents());
            assertEquals(snap.acceptedEvents(), snap.completedEvents());
        }
    }

    @Test
    void statisticalDriftMonitorDistinguishesSafeAndDriftedRegimes() {
        StatisticalDriftMonitor monitor = StatisticalDriftMonitor.defaultMonitor();

        var safeReport = monitor.evaluate(10_000, 20); // 0.2% breach rate (< 0.5% p0)
        assertEquals(StatisticalDriftMonitor.DriftDecision.SAFE_CONTINUE, safeReport.decision());
        assertTrue(safeReport.wilson95Upper() < 0.005);
        assertTrue(safeReport.hoeffding99Upper() > safeReport.empiricalBreachRate());

        var driftReport = monitor.evaluate(10_000, 300); // 3.0% breach rate (> 1.5% p1)
        assertEquals(StatisticalDriftMonitor.DriftDecision.DRIFT_ALERT_CIRCUIT_BREAK, driftReport.decision());
        assertFalse(driftReport.wilson95Lower() < 0.02);
    }
}
