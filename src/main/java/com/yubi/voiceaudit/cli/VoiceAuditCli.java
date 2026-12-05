package com.yubi.voiceaudit.cli;

import com.yubi.voiceaudit.model.InvariantId;
import com.yubi.voiceaudit.report.ReportGenerator;
import com.yubi.voiceaudit.sim.BenchmarkRunner;
import com.yubi.voiceaudit.ui.AuditDashboardServer;

import java.nio.file.Path;
import java.util.Locale;

/**
 * Main entry point for running the 100k-call evaluation suite, exporting JSON/HTML audit artifacts,
 * and optionally starting the live Audit Dashboard HTTP server.
 */
public final class VoiceAuditCli {

    public static void main(String[] args) throws Exception {
        long calls = 100_000L;
        int shards = Math.max(2, Runtime.getRuntime().availableProcessors());
        long seed = 20261205L;
        Path outDir = Path.of("reports");
        boolean serve = false;
        int port = 8080;

        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--calls" -> calls = Long.parseLong(args[++i]);
                case "--shards" -> shards = Integer.parseInt(args[++i]);
                case "--seed" -> seed = Long.parseLong(args[++i]);
                case "--out-dir" -> outDir = Path.of(args[++i]);
                case "--serve" -> serve = true;
                case "--port" -> port = Integer.parseInt(args[++i]);
                default -> throw new IllegalArgumentException("Unknown argument: " + args[i]);
            }
        }

        System.out.printf(Locale.ROOT,
                "=== VigilantVoice AI Voice Safety & Invariant Verification Engine ===%n"
                        + "Workload: %,d calls | Shards: %d | Seed: %d%n",
                calls, shards, seed);

        BenchmarkRunner runner = new BenchmarkRunner();
        BenchmarkRunner.BenchmarkReport report = runner.runEndToEnd(calls, shards, seed);
        ReportGenerator.writeReports(outDir, report);

        var m = report.engineMetrics();
        var acc = report.accuracy();

        System.out.printf(Locale.ROOT,
                "%n[Throughput & Parallel Speedup]%n"
                        + "  1-Shard Baseline : %,10.1f calls/sec%n"
                        + "  %d-Shard Engine   : %,10.1f calls/sec (%,.1f turns/sec)%n"
                        + "  Parallel Speedup : %.2fx%n"
                        + "  Wall Time        : %d ms (for %,d calls / %,d turns)%n",
                report.singleShardCallsPerSec(),
                report.shardsUsed(),
                report.multiShardCallsPerSec(),
                report.multiShardTurnsPerSec(),
                report.speedupFactor(),
                report.wallTimeMillis(),
                report.totalCalls(),
                report.totalTurnsProcessed()
        );

        System.out.printf(Locale.ROOT,
                "%n[Turn Evaluation Latency (microseconds)]%n"
                        + "  mean=%.2f us | p50=%d us | p95=%d us | p99=%d us | p99.9=%d us | max=%.1f us%n",
                m.meanLatencyMicros(),
                m.p50LatencyMicros(),
                m.p95LatencyMicros(),
                m.p99LatencyMicros(),
                m.p999LatencyMicros(),
                m.maxLatencyMicros()
        );

        System.out.printf(Locale.ROOT,
                "%n[Out-of-Sample Detection Accuracy]%n"
                        + "  TP=%d | FP=%d | TN=%d | FN=%d%n"
                        + "  Precision=%.4f | Recall=%.4f | F1=%.4f | FPR=%.5f%n",
                acc.truePositives(), acc.falsePositives(), acc.trueNegatives(), acc.falseNegatives(),
                acc.precision(), acc.recall(), acc.f1Score(), acc.falsePositiveRate()
        );

        System.out.printf(Locale.ROOT,
                "%n[System Invariants]%n"
                        + "  Accepted=%d | Completed=%d | Rejected=%d | Duplicates Deduped=%d%n"
                        + "  Zero Silent Drops : %s%n",
                m.acceptedEvents(), m.completedEvents(), m.rejectedEvents(), m.duplicateEvents(),
                (m.acceptedEvents() == m.completedEvents() && m.rejectedEvents() == 0) ? "VERIFIED" : "FAILED"
        );

        System.out.println("\n[Invariant Violation Breakdown]");
        for (InvariantId id : InvariantId.values()) {
            System.out.printf(Locale.ROOT, "  %-8s : %,8d  (%s)%n",
                    id.code(), m.violationsByInvariant().getOrDefault(id, 0L), id.description());
        }

        System.out.printf(Locale.ROOT,
                "%n[SPRT & Statistical Drift Monitor]%n"
                        + "  Clean 0.3%% Baseline : rate=%.3f%% CI95=[%.3f%%, %.3f%%] LLR=%.2f -> %s%n"
                        + "  Adversarial Run     : rate=%.3f%% CI95=[%.3f%%, %.3f%%] LLR=%.2f -> %s%n",
                report.baselineDrift().empiricalBreachRate() * 100.0,
                report.baselineDrift().wilson95Lower() * 100.0,
                report.baselineDrift().wilson95Upper() * 100.0,
                report.baselineDrift().sprtLogLikelihoodRatio(),
                report.baselineDrift().decision(),
                report.adversarialDrift().empiricalBreachRate() * 100.0,
                report.adversarialDrift().wilson95Lower() * 100.0,
                report.adversarialDrift().wilson95Upper() * 100.0,
                report.adversarialDrift().sprtLogLikelihoodRatio(),
                report.adversarialDrift().decision()
        );

        System.out.printf("%nArtifacts written to: %s/audit-summary.json & %s/audit-report.html%n",
                outDir.toAbsolutePath(), outDir.toAbsolutePath());

        if (serve) {
            try (AuditDashboardServer server = new AuditDashboardServer(port, shards, report)) {
                server.start();
                System.out.printf("Audit Dashboard & Live API listening on http://localhost:%d (Ctrl+C to stop)%n", port);
                Thread.currentThread().join();
            }
        }
    }
}
