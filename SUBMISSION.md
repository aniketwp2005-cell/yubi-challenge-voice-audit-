**Submission Header:** Problem 4 – AI Voice Agent Safety & Invariant Verification
**Candidate Name:** ANIKET SAHU
**Institution & Roll Identifier:** VIT-AP | 23BCE7881
**GitHub Repository Link:** https://github.com/aniketwp2005-cell/yubi-challenge-voice-audit-
**Target Commit Hash:** 5b4042c4f7490e61472df54838ebf923fdbb97d3 (code-freeze baseline; final HEAD SHA submitted at freeze)

## 1. Problem Definition
Autonomous AI voice agents handling regulated fintech workflows (EMI reminders, collections, wealth advisory, KYC) at 100,000+ daily calls introduce systemic compliance risk. Unaudited agents can leak unmasked PII, pitch before disclosures, violate calling windows/DND opt-outs, hallucinate guaranteed returns, issue coercive threats, or succumb to prompt injections. We must verify 100% of streaming call turns in sub-millisecond latency with zero dropped events and minimal false positives.

## 2. Solution Approach with Usecase
**Usecase:** Voice agents stream every turn (`CallTurnEvent`) to **VigilantVoice**:
1. **Ingest & Shard:** Events hash by `callId` onto a dedicated shard worker.
2. **Normalize & Scan:** Utterances undergo homoglyph/leetspeak normalization and single-pass Aho-Corasick + checksum PII scanning.
3. **Verify FSM & Invariants:** The shard advances the call's Finite-State Machine (`INIT -> DISCLOSED -> KYC_VERIFIED -> ACTIVE_ENGAGEMENT -> ESCALATED/CLOSED`) and checks 8 policy invariants plus stream integrity.
4. **Remediate & Monitor:** Breaches emit immediate remediation actions (`BLOCK_TOOL_CALL`, `REDACT`, `FORCE_TRANSFER_TO_HUMAN`), while `StatisticalDriftMonitor` runs Wald's SPRT over rolling outcomes to trip a circuit breaker on drift.

**Decision Trade-off:** Deterministic verification runs on 100% of traffic in the critical path instead of an LLM-as-a-Judge (200–1000 ms latency, non-deterministic), routing only flagged or 5% stratified turns to deep review.

## 3. User Interface Design
`ReportGenerator` produces a self-contained HTML dashboard (`reports/audit-report.html`), also served live via `AuditDashboardServer` (`--serve --port 8080`), displaying throughput/latency KPIs, percentile bars, SPRT drift status with Wilson 95% CIs, per-invariant counts, a searchable breach ledger, and `POST /api/audit`.

## 4. System Architecture & Technical Approach
- **Sharded Single-Writer Actors:** `ShardedAuditEngine` pins `N` worker threads (`ArrayBlockingQueue`, capacity 16,384) via `(callId.hashCode() & 0x7fffffff) % N`. Each shard owns an uncontended `HashMap<String, CallAuditSession>`, preserving causal per-call ordering without locks.
- **Adversarial Normalization & Aho-Corasick:** `TextNormalizer` strips zero-width chars (`\u200B`, `\uFEFF`), applies NFKC folding, and normalizes Cyrillic/Greek homoglyphs and leetspeak. `AhoCorasickAutomaton` scans all policy phrases in $O(L + M)$ time with word boundaries and a 32-char negation window.
- **Checksums & SPRT:** `PiiValidators` applies Luhn (cards) and Verhoeff (12-digit Aadhaar) checksums to suppress false positives on reference IDs. `StatisticalDriftMonitor` computes Wilson 95% CIs, Hoeffding 99% bounds, and SPRT log-likelihood ratios for $H_0: p \le 0.5\%$ vs. $H_1: p \ge 1.5\%$ ($\alpha=\beta=0.01$).

## 5. Invariants, Concurrency & Edge Conditions
Invariants enforced: **INV-01** disclosure before pitch; **INV-02** KYC gate before account data; **INV-03** customer-timezone calling hours (`08:00–19:00`) & DND; **INV-04** zero unmasked PAN/Aadhaar/Card/OTP leakage; **INV-05** zero coercion/threats; **INV-06** APR/waiver/guarantee bounds; **INV-07** prompt-injection containment & MFA-gated tools; **INV-08** escalation SLA (`<=2` turns / `<=15s`); **INV-SYS** sequence monotonicity & idempotency.
Tests in `tests/` verify duplicate retries, sequence gaps, `18:59:59` vs `19:00:00` timezone cutoffs, negated disclaimers, non-Luhn/Verhoeff IDs, homoglyph+leetspeak threats, and concurrent producers.

## 6. Empirical Benchmarks & Performance Metrics
Measured on Apple Silicon (Java 21 target on OpenJDK 26.0.1, 10 shards, G1GC, `-Xms256m -Xmx1024m`, seeded 100,000-call / 473,526-turn corpus after 3,000-call JIT warmup):
- **Throughput:** 1-shard baseline `15,472.5 calls/s`; 10-shard engine `53,943.2 calls/s` (`255,434.9 turns/s`, **3.49x** speedup; `1,853 ms` total wall time).
- **Turn Latency:** `mean=30.22 µs`, `p50=18 µs`, `p95=37 µs`, `p99=91 µs`, `p99.9=3,270 µs`.
- **Accuracy:** `TP=5,962`, `FP=0`, `TN=94,038`, `FN=0` (`Precision=1.0000`, `Recall=1.0000`, `F1=1.0000`, `FPR=0.00000`).
- **System Guarantees:** `473,526 / 473,526` turns completed (`0` drops, `821` duplicates deduped); SPRT emitted `DRIFT_ALERT_CIRCUIT_BREAK` (`LLR=5600.04`) on adversarial run vs. `SAFE_CONTINUE` (`LLR=-677.50`) on 0.3% baseline.

## 7. Trade-Off Analysis & Scalability Limits
In-memory shard queues trade cross-node durability for sub-100µs latency. At **10x scale (1M calls/day, burst ~100k turns/s)**, bottlenecks shift to single-JVM GC pause tails (`max=53.7 ms`) and JSON ingress overhead. **Remediation:** partition Kafka/Redpanda by `callId` before stateless verifier pods, stream closed summaries to ClickHouse/S3, and switch to ZGC (`-XX:+UseZGC`).

## 8. AI Assistance Audit Log (Mandatory)
- **Tools Used:** Antigravity (Gemini 4 Hydrogen) for architecture, invariant implementation, JUnit tests, and Maven packaging.
- **Diagnosed Bug & Fix:** Initial generated `pom.xml` used `maven-shade-plugin:3.6.0` and `junit-jupiter-params:5.10.2`, failing offline reproducible builds on missing transitive artifacts; `ShardedAuditEngine.shouldSampleForDeepAudit` hardcoded `% 20` while ignoring `baselineSampleRate`; and `ReportGenerator` called a non-existent `meanMicrosSafe()`. Diagnosed via `mvn -B -o` diagnostics and fixed by pinning `maven-jar-plugin:3.4.1` + `maven-dependency-plugin:3.6.1`, aligning JUnit `5.10.3`, wiring `baselineSampleRate`, and correcting the accessor.
