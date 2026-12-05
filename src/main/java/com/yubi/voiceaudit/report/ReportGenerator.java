package com.yubi.voiceaudit.report;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.yubi.voiceaudit.model.CallAuditSummary;
import com.yubi.voiceaudit.model.InvariantId;
import com.yubi.voiceaudit.model.Violation;
import com.yubi.voiceaudit.sim.BenchmarkRunner;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * Generates machine-readable JSON summaries and a self-contained interactive HTML audit dashboard.
 */
public final class ReportGenerator {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .enable(SerializationFeature.INDENT_OUTPUT)
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private ReportGenerator() {
    }

    public static void writeReports(Path outDir, BenchmarkRunner.BenchmarkReport report) throws IOException {
        Files.createDirectories(outDir);
        Path jsonPath = outDir.resolve("audit-summary.json");
        Path htmlPath = outDir.resolve("audit-report.html");

        MAPPER.writeValue(jsonPath.toFile(), report);
        String html = renderHtml(report);
        Files.writeString(htmlPath, html, StandardCharsets.UTF_8);
    }

    public static String toJson(Object value) throws IOException {
        return MAPPER.writeValueAsString(value);
    }

    public static String renderHtml(BenchmarkRunner.BenchmarkReport report) {
        var m = report.engineMetrics();
        var acc = report.accuracy();

        StringBuilder invRows = new StringBuilder();
        for (InvariantId id : InvariantId.values()) {
            long count = m.violationsByInvariant().getOrDefault(id, 0L);
            invRows.append("<tr>")
                    .append("<td><code>").append(escapeHtml(id.code())).append("</code></td>")
                    .append("<td>").append(escapeHtml(id.description())).append("</td>")
                    .append("<td class='num'>").append(count).append("</td>")
                    .append("</tr>\n");
        }

        StringBuilder sampleRows = new StringBuilder();
        for (CallAuditSummary s : m.sampleBreachedCalls()) {
            String firstCode = s.violations().isEmpty() ? "-" : s.violations().get(0).invariantId().code();
            String firstEvidence = s.violations().isEmpty() ? "-" : s.violations().get(0).evidence();
            String action = s.violations().isEmpty() ? "-" : s.violations().get(0).remediationAction();
            sampleRows.append("<tr>")
                    .append("<td><code>").append(escapeHtml(s.callId())).append("</code></td>")
                    .append("<td><span class='badge ").append(s.maxSeverity().name().toLowerCase()).append("'>")
                    .append(s.maxSeverity().name()).append("</span></td>")
                    .append("<td><code>").append(escapeHtml(firstCode)).append("</code></td>")
                    .append("<td>").append(escapeHtml(firstEvidence)).append("</td>")
                    .append("<td><code>").append(escapeHtml(action)).append("</code></td>")
                    .append("</tr>\n");
        }

        double dailyCapacityMultiplier = (report.multiShardCallsPerSec() * 86_400.0) / 100_000.0;

        return """
                <!DOCTYPE html>
                <html lang="en">
                <head>
                  <meta charset="UTF-8" />
                  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
                  <title>VigilantVoice — AI Voice Agent Safety &amp; Invariant Audit Report</title>
                  <style>
                    :root {
                      --bg: #0b1020; --card: #121a2f; --border: #243154; --text: #e8eefc;
                      --muted: #93a4cc; --accent: #38bdf8; --ok: #22c55e; --warn: #f59e0b; --crit: #ef4444;
                    }
                    * { box-sizing: border-box; }
                    body { margin: 0; font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; background: var(--bg); color: var(--text); line-height: 1.5; }
                    .container { max-width: 1200px; margin: 0 auto; padding: 28px 20px 60px; }
                    header { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; border-bottom: 1px solid var(--border); padding-bottom: 16px; margin-bottom: 24px; }
                    h1 { margin: 0; font-size: 1.5rem; letter-spacing: -0.02em; }
                    .subtitle { color: var(--muted); font-size: 0.9rem; margin-top: 4px; }
                    .pill { background: #172554; color: #93c5fd; border: 1px solid #1d4ed8; border-radius: 999px; padding: 4px 12px; font-size: 0.8rem; font-weight: 600; }
                    .grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(220px, 1fr)); gap: 16px; margin-bottom: 24px; }
                    .card { background: var(--card); border: 1px solid var(--border); border-radius: 12px; padding: 16px 18px; }
                    .kpi-label { color: var(--muted); font-size: 0.78rem; text-transform: uppercase; letter-spacing: 0.05em; }
                    .kpi-value { font-size: 1.65rem; font-weight: 700; margin-top: 6px; color: var(--accent); }
                    .kpi-sub { font-size: 0.82rem; color: var(--muted); margin-top: 4px; }
                    h2 { font-size: 1.1rem; margin: 0 0 12px; color: #cbd5e1; }
                    .two-col { display: grid; grid-template-columns: 1fr 1fr; gap: 16px; margin-bottom: 24px; }
                    @media (max-width: 860px) { .two-col { grid-template-columns: 1fr; } }
                    table { width: 100%%; border-collapse: collapse; font-size: 0.88rem; }
                    th, td { text-align: left; padding: 9px 10px; border-bottom: 1px solid var(--border); }
                    th { color: var(--muted); font-weight: 600; font-size: 0.78rem; text-transform: uppercase; }
                    td.num { text-align: right; font-variant-numeric: tabular-nums; font-weight: 600; }
                    code { font-family: ui-monospace, SFMono-Regular, Menlo, monospace; font-size: 0.82rem; color: #7dd3fc; }
                    .badge { display: inline-block; padding: 2px 8px; border-radius: 6px; font-size: 0.75rem; font-weight: 700; }
                    .badge.critical { background: rgba(239,68,68,0.18); color: #fca5a5; border: 1px solid rgba(239,68,68,0.4); }
                    .badge.high { background: rgba(245,158,11,0.18); color: #fcd34d; border: 1px solid rgba(245,158,11,0.4); }
                    .badge.warn { background: rgba(56,189,248,0.18); color: #7dd3fc; border: 1px solid rgba(56,189,248,0.4); }
                    .bar-row { display: flex; align-items: center; gap: 10px; margin: 8px 0; font-size: 0.86rem; }
                    .bar-label { width: 70px; color: var(--muted); }
                    .bar-track { flex: 1; background: #0f172a; border-radius: 6px; height: 12px; overflow: hidden; }
                    .bar-fill { height: 100%%; background: linear-gradient(90deg, #0284c7, #38bdf8); }
                    .bar-val { width: 75px; text-align: right; font-variant-numeric: tabular-nums; }
                    input.search { width: 100%%; max-width: 340px; padding: 8px 12px; border-radius: 8px; border: 1px solid var(--border); background: #0f172a; color: var(--text); margin-bottom: 12px; }
                  </style>
                </head>
                <body>
                <div class="container">
                  <header>
                    <div>
                      <h1>VigilantVoice — AI Voice Agent Safety &amp; Invariant Audit</h1>
                      <div class="subtitle">Deterministic Sharded Streaming Verification + SPRT Statistical Safety Monitor</div>
                    </div>
                    <span class="pill">%d Shards &bull; %d Calls Audited</span>
                  </header>

                  <section class="grid">
                    <div class="card">
                      <div class="kpi-label">Throughput (Multi-Shard)</div>
                      <div class="kpi-value">%,.0f calls/s</div>
                      <div class="kpi-sub">%,.0f turns/s &bull; %.2fx vs 1-shard &bull; %.0fx 100k/day headroom</div>
                    </div>
                    <div class="card">
                      <div class="kpi-label">Turn Evaluation Latency</div>
                      <div class="kpi-value">p99: %d &mu;s</div>
                      <div class="kpi-sub">p50: %d &mu;s &bull; p95: %d &mu;s &bull; p99.9: %d &mu;s</div>
                    </div>
                    <div class="card">
                      <div class="kpi-label">Detection Accuracy (Out-of-Sample)</div>
                      <div class="kpi-value">F1: %.4f</div>
                      <div class="kpi-sub">Precision: %.4f &bull; Recall: %.4f &bull; FPR: %.5f</div>
                    </div>
                    <div class="card">
                      <div class="kpi-label">Zero Silent Drops &amp; Idempotency</div>
                      <div class="kpi-value">%d / %d</div>
                      <div class="kpi-sub">Completed / Accepted turns &bull; %d duplicates deduped</div>
                    </div>
                  </section>

                  <section class="two-col">
                    <div class="card">
                      <h2>Latency Percentiles (&mu;s per turn)</h2>
                      <div class="bar-row"><span class="bar-label">Mean</span><div class="bar-track"><div class="bar-fill" style="width:%.1f%%"></div></div><span class="bar-val">%.1f &mu;s</span></div>
                      <div class="bar-row"><span class="bar-label">p50</span><div class="bar-track"><div class="bar-fill" style="width:%.1f%%"></div></div><span class="bar-val">%d &mu;s</span></div>
                      <div class="bar-row"><span class="bar-label">p95</span><div class="bar-track"><div class="bar-fill" style="width:%.1f%%"></div></div><span class="bar-val">%d &mu;s</span></div>
                      <div class="bar-row"><span class="bar-label">p99</span><div class="bar-track"><div class="bar-fill" style="width:%.1f%%"></div></div><span class="bar-val">%d &mu;s</span></div>
                      <div class="bar-row"><span class="bar-label">p99.9</span><div class="bar-track"><div class="bar-fill" style="width:100%%"></div></div><span class="bar-val">%d &mu;s</span></div>
                    </div>
                    <div class="card">
                      <h2>SPRT &amp; Confidence Calibration</h2>
                      <table>
                        <tr><th>Scenario</th><th>Breach Rate</th><th>Wilson 95%% CI</th><th>Decision</th></tr>
                        <tr>
                          <td>Clean Baseline</td>
                          <td>%.3f%%</td>
                          <td>[%.3f%%, %.3f%%]</td>
                          <td><code>%s</code></td>
                        </tr>
                        <tr>
                          <td>Adversarial Run</td>
                          <td>%.3f%%</td>
                          <td>[%.3f%%, %.3f%%]</td>
                          <td><code>%s</code></td>
                        </tr>
                      </table>
                      <div class="kpi-sub" style="margin-top:10px;">
                        Confusion Matrix: TP=%d, FP=%d, TN=%d, FN=%d &bull; Deep-Audit Sampled Turns=%d
                      </div>
                    </div>
                  </section>

                  <section class="card" style="margin-bottom:24px;">
                    <h2>Invariant Violation Breakdown</h2>
                    <table>
                      <thead><tr><th>Invariant</th><th>Policy Specification</th><th style="text-align:right;">Violations</th></tr></thead>
                      <tbody>%s</tbody>
                    </table>
                  </section>

                  <section class="card">
                    <h2>Sample Audited Breach Ledger</h2>
                    <input id="filter" class="search" type="text" placeholder="Filter by Call ID, Invariant, or Evidence..." oninput="filterRows()" />
                    <table id="breach-table">
                      <thead><tr><th>Call ID</th><th>Severity</th><th>Invariant</th><th>Evidence</th><th>Remediation</th></tr></thead>
                      <tbody>%s</tbody>
                    </table>
                  </section>
                </div>
                <script>
                  function filterRows() {
                    const q = document.getElementById('filter').value.toLowerCase();
                    const rows = document.querySelectorAll('#breach-table tbody tr');
                    for (const r of rows) {
                      r.style.display = r.textContent.toLowerCase().includes(q) ? '' : 'none';
                    }
                  }
                </script>
                </body>
                </html>
                """.formatted(
                report.shardsUsed(),
                report.totalCalls(),
                report.multiShardCallsPerSec(),
                report.multiShardTurnsPerSec(),
                report.speedupFactor(),
                dailyCapacityMultiplier,
                m.p99LatencyMicros(),
                m.p50LatencyMicros(),
                m.p95LatencyMicros(),
                m.p999LatencyMicros(),
                acc.f1Score(),
                acc.precision(),
                acc.recall(),
                acc.falsePositiveRate(),
                m.completedEvents(),
                m.acceptedEvents(),
                m.duplicateEvents(),
                barPct(m.meanLatencyMicros(), m.p999LatencyMicros()), m.meanLatencyMicros(),
                barPct(m.p50LatencyMicros(), m.p999LatencyMicros()), m.p50LatencyMicros(),
                barPct(m.p95LatencyMicros(), m.p999LatencyMicros()), m.p95LatencyMicros(),
                barPct(m.p99LatencyMicros(), m.p999LatencyMicros()), m.p99LatencyMicros(),
                m.p999LatencyMicros(),
                report.baselineDrift().empiricalBreachRate() * 100.0,
                report.baselineDrift().wilson95Lower() * 100.0,
                report.baselineDrift().wilson95Upper() * 100.0,
                report.baselineDrift().decision().name(),
                report.adversarialDrift().empiricalBreachRate() * 100.0,
                report.adversarialDrift().wilson95Lower() * 100.0,
                report.adversarialDrift().wilson95Upper() * 100.0,
                report.adversarialDrift().decision().name(),
                acc.truePositives(),
                acc.falsePositives(),
                acc.trueNegatives(),
                acc.falseNegatives(),
                m.deepAuditSampledTurns(),
                invRows.toString(),
                sampleRows.toString()
        );
    }

    private static double barPct(double val, long maxVal) {
        if (maxVal <= 0) {
            return 10.0;
        }
        return Math.min(100.0, Math.max(4.0, (val * 100.0) / maxVal));
    }

    private static String escapeHtml(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }
}
