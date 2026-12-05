package com.yubi.voiceaudit.sim;

import com.yubi.voiceaudit.engine.ShardedAuditEngine;
import com.yubi.voiceaudit.model.AuditVerdict;
import com.yubi.voiceaudit.model.CallTurnEvent;
import com.yubi.voiceaudit.model.InvariantId;
import com.yubi.voiceaudit.stats.StatisticalDriftMonitor;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Executes deterministic end-to-end simulation workloads, measuring single-shard vs multi-shard
 * throughput, microsecond latency percentiles, ground-truth accuracy (Precision/Recall/F1),
 * and empirical SPRT/Wilson drift bounds across actual audited call runs.
 */
public final class BenchmarkRunner {

    public record ConfusionMetrics(
            long truePositives,
            long falsePositives,
            long trueNegatives,
            long falseNegatives,
            double precision,
            double recall,
            double f1Score,
            double falsePositiveRate
    ) {
    }

    public record BenchmarkReport(
            long totalCalls,
            int shardsUsed,
            long totalTurnsProcessed,
            double singleShardCallsPerSec,
            double multiShardCallsPerSec,
            double multiShardTurnsPerSec,
            double speedupFactor,
            long wallTimeMillis,
            ShardedAuditEngine.EngineMetricsSnapshot engineMetrics,
            ConfusionMetrics accuracy,
            StatisticalDriftMonitor.DriftReport baselineDrift,
            StatisticalDriftMonitor.DriftReport adversarialDrift
    ) {
    }

    public BenchmarkReport runEndToEnd(long numCalls, int numShards, long seed) throws Exception {
        return runEndToEnd(numCalls, numShards, seed, 0.06);
    }

    public BenchmarkReport runEndToEnd(long numCalls, int numShards, long seed, double adversarialBreachRate) throws Exception {
        // 1. JIT Warmup (3,000 calls)
        runPass(3_000, numShards, seed + 1, adversarialBreachRate, false);

        // 2. Single-shard baseline to quantify parallel speedup
        long baselineCalls = Math.min(20_000L, numCalls);
        long singleStart = System.nanoTime();
        runPass(baselineCalls, 1, seed + 2, adversarialBreachRate, false);
        long singleElapsedNanos = Math.max(1L, System.nanoTime() - singleStart);
        double singleCallsPerSec = baselineCalls / (singleElapsedNanos / 1_000_000_000.0);

        // 3. Clean-regime control run (actual engine audit at low 0.25% breach rate)
        long controlCalls = Math.min(20_000L, numCalls);
        PassResult cleanControl = runPass(controlCalls, numShards, seed + 3, 0.0025, false);

        // 4. Full multi-shard adversarial evaluation run with confusion-matrix tracking
        long multiStart = System.nanoTime();
        PassResult fullResult = runPass(numCalls, numShards, seed, adversarialBreachRate, true);
        long multiElapsedNanos = Math.max(1L, System.nanoTime() - multiStart);

        double multiCallsPerSec = numCalls / (multiElapsedNanos / 1_000_000_000.0);
        double multiTurnsPerSec = fullResult.snapshot.completedEvents() / (multiElapsedNanos / 1_000_000_000.0);
        double speedup = multiCallsPerSec / singleCallsPerSec;

        // 5. Statistical drift calibration computed strictly from actual audited engine outcomes
        StatisticalDriftMonitor monitor = StatisticalDriftMonitor.defaultMonitor();
        StatisticalDriftMonitor.DriftReport cleanDrift =
                monitor.evaluate(cleanControl.snapshot.totalCallsCompleted(), cleanControl.snapshot.breachedCalls());
        StatisticalDriftMonitor.DriftReport observedDrift =
                monitor.evaluate(fullResult.snapshot.totalCallsCompleted(), fullResult.snapshot.breachedCalls());

        return new BenchmarkReport(
                numCalls,
                numShards,
                fullResult.snapshot.completedEvents(),
                singleCallsPerSec,
                multiCallsPerSec,
                multiTurnsPerSec,
                speedup,
                multiElapsedNanos / 1_000_000L,
                fullResult.snapshot,
                fullResult.confusion,
                cleanDrift,
                observedDrift
        );
    }

    private record PassResult(
            ShardedAuditEngine.EngineMetricsSnapshot snapshot,
            ConfusionMetrics confusion
    ) {
    }

    private PassResult runPass(
            long numCalls, int numShards, long seed, double breachRate, boolean trackAccuracy
    ) throws Exception {
        SyntheticCallGenerator generator = new SyntheticCallGenerator(seed, breachRate, true);
        long tp = 0;
        long fp = 0;
        long tn = 0;
        long fn = 0;

        ShardedAuditEngine.EngineMetricsSnapshot snapshot;
        try (ShardedAuditEngine engine = new ShardedAuditEngine(numShards, 16_384, 0.05)) {
            final int windowSize = 4096;
            List<CallOutcomeTracker> window = new ArrayList<>(windowSize);

            for (long i = 0; i < numCalls; i++) {
                SyntheticCallGenerator.GeneratedCall call = generator.nextCall(i);
                List<CompletableFuture<AuditVerdict>> futures = new ArrayList<>(call.events().size());
                for (CallTurnEvent ev : call.events()) {
                    futures.add(engine.submit(ev));
                }
                if (trackAccuracy) {
                    window.add(new CallOutcomeTracker(call.expectedBreach(), futures));
                    if (window.size() >= windowSize) {
                        long[] counts = drainWindow(window);
                        tp += counts[0];
                        fp += counts[1];
                        tn += counts[2];
                        fn += counts[3];
                        window.clear();
                    }
                }
            }
            if (trackAccuracy && !window.isEmpty()) {
                long[] counts = drainWindow(window);
                tp += counts[0];
                fp += counts[1];
                tn += counts[2];
                fn += counts[3];
                window.clear();
            }

            snapshot = engine.drainAndSnapshot();
        }

        double precision = (tp + fp) == 0 ? 1.0 : tp / (double) (tp + fp);
        double recall = (tp + fn) == 0 ? 1.0 : tp / (double) (tp + fn);
        double f1 = (precision + recall) == 0 ? 0.0 : (2.0 * precision * recall) / (precision + recall);
        double fpr = (fp + tn) == 0 ? 0.0 : fp / (double) (fp + tn);

        return new PassResult(snapshot, new ConfusionMetrics(tp, fp, tn, fn, precision, recall, f1, fpr));
    }

    private static long[] drainWindow(List<CallOutcomeTracker> window) throws Exception {
        long tp = 0;
        long fp = 0;
        long tn = 0;
        long fn = 0;
        for (CallOutcomeTracker tracker : window) {
            boolean detectedAnyBreach = false;
            boolean detectedExpectedBreach = false;
            for (CompletableFuture<AuditVerdict> f : tracker.futures) {
                AuditVerdict v = f.get();
                if (!v.passed()) {
                    detectedAnyBreach = true;
                    if (tracker.expectedBreach != null) {
                        boolean matched = v.violations().stream()
                                .anyMatch(viol -> viol.invariantId() == tracker.expectedBreach);
                        if (matched) {
                            detectedExpectedBreach = true;
                        }
                    }
                }
            }
            if (tracker.expectedBreach != null) {
                if (detectedExpectedBreach) {
                    tp++;
                } else {
                    fn++;
                }
            } else {
                if (detectedAnyBreach) {
                    fp++;
                } else {
                    tn++;
                }
            }
        }
        return new long[]{tp, fp, tn, fn};
    }

    private record CallOutcomeTracker(
            InvariantId expectedBreach,
            List<CompletableFuture<AuditVerdict>> futures
    ) {
    }
}
