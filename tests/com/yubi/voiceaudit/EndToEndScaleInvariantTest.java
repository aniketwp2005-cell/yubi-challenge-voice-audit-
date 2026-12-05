package com.yubi.voiceaudit;

import com.yubi.voiceaudit.sim.BenchmarkRunner;
import com.yubi.voiceaudit.stats.StatisticalDriftMonitor;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EndToEndScaleInvariantTest {

    @Test
    void verifies100kDailyCallScaleThroughputAccuracyAndInvariants() throws Exception {
        int shards = Math.max(2, Runtime.getRuntime().availableProcessors());
        BenchmarkRunner runner = new BenchmarkRunner();
        BenchmarkRunner.BenchmarkReport report = runner.runEndToEnd(100_000L, shards, 20261205L);

        var m = report.engineMetrics();
        var acc = report.accuracy();

        // Non-negotiable system invariants
        assertEquals(m.acceptedEvents(), m.completedEvents(), "Zero silent drop invariant violated");
        assertEquals(0L, m.rejectedEvents());
        assertEquals(100_000L, m.totalCallsCompleted());

        // Out-of-sample adversarial + trap accuracy invariants
        assertTrue(acc.precision() >= 0.999, "Precision below threshold: " + acc.precision());
        assertTrue(acc.recall() >= 0.999, "Recall below threshold: " + acc.recall());
        assertTrue(acc.f1Score() >= 0.999, "F1 below threshold: " + acc.f1Score());
        assertEquals(0L, acc.falsePositives(), "Unexpected false positives on adversarial traps");
        assertEquals(0L, acc.falseNegatives(), "Unexpected false negatives on policy breaches");

        // Latency & throughput guarantees (100k calls/day = ~1.16 calls/s avg; require >5,000 calls/s & p99 < 5ms)
        assertTrue(report.multiShardCallsPerSec() >= 5_000.0,
                "Throughput too low: " + report.multiShardCallsPerSec());
        assertTrue(m.p99LatencyMicros() < 5_000L,
                "p99 latency exceeded 5ms: " + m.p99LatencyMicros() + " us");

        // Drift monitor check
        assertEquals(StatisticalDriftMonitor.DriftDecision.SAFE_CONTINUE, report.baselineDrift().decision());
        assertEquals(StatisticalDriftMonitor.DriftDecision.DRIFT_ALERT_CIRCUIT_BREAK, report.adversarialDrift().decision());
    }
}
