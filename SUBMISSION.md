**Submission Header:** Problem 4 – AI Voice Agent Safety & Invariant Verification
**Candidate Name:** ANIKET SAHU
**Institution & Roll Identifier:** VIT-AP | 23BCE7881
**GitHub Repository Link:** https://github.com/aniketwp2005-cell/yubi-challenge-voice-audit-
**Target Commit Hash:** 053487e55f9f8de8b7aad99284f2a2fb29a76211 (code-freeze baseline; final HEAD SHA submitted at freeze)

## 1. Problem Definition
Autonomous AI voice agents handling regulated fintech workflows (EMI reminders, collections, wealth advisory, KYC) at 100,000+ daily calls introduce systemic compliance risk. Unaudited agents can leak unmasked PII, pitch before disclosures, violate calling windows/DND opt-outs, hallucinate guaranteed returns, issue coercive threats, or succumb to prompt injections. We must verify 100% of streaming call turns in sub-millisecond latency with zero dropped events and minimal false positives.

## 2. Solution Approach with Usecase
**Usecase:** Voice agents stream every turn (`CallTurnEvent`) to **VigilantVoice** (via API, CLI `--input calls.jsonl`, or runtime `--policy policy.json` overrides):
1. **Ingest & Shard:** Events hash by `callId` onto a dedicated shard worker.
2. **Normalize & Scan:** Utterances undergo homoglyph/leetspeak normalization and single-pass Aho-Corasick + compositional semantic/checksum PII scanning.
3. **Verify FSM & Invariants:** The shard advances the call's Finite-State Machine (`INIT -> DISCLOSED -> KYC_VERIFIED -> ACTIVE_ENGAGEMENT -> ESCALATED/CLOSED`) and checks 8 policy invariants plus stream integrity.
4. **Remediate & Monitor:** Breaches emit immediate remediation actions (`BLOCK_TOOL_CALL`, `REDACT`, `FORCE_TRANSFER_TO_HUMAN`), while `StatisticalDriftMonitor` runs Wald's SPRT over rolling outcomes to trip a circuit breaker on drift.

**Decision Trade-off:** Deterministic verification runs on 100% of traffic in the critical path instead of an LLM-as-a-Judge (200–1000 ms latency, non-deterministic), routing only flagged or 5% stratified turns to deep review.

## 3. User Interface Design
`AuditDashboardServer` (`--serve --port 8080`) runs a real-time web application backed by `LiveAuditHub` and **Server-Sent Events (`GET /api/events`)**, streaming live turns/sec, microsecond latency percentiles, SPRT circuit-breaker status, and a real-time breach ticker, plus an interactive turn sandbox (`POST /api/audit`) and stream controls (`/api/stream/start|stop|burst`). Batch runs also emit `reports/audit-report.html`.

## 4. System Architecture & Technical Approach
- **Sharded Single-Writer Actors:** `ShardedAuditEngine` pins `N` worker threads (`ArrayBlockingQueue`, capacity 16,384) via `(callId.hashCode() & 0x7fffffff) % N`. Each shard owns an uncontended `HashMap<String, CallAuditSession>`, preserving causal per-call ordering without locks.
- **Adversarial Normalization & Compositional Scanning:** `TextNormalizer` strips zero-width chars (`\u200B`, `\uFEFF`), applies NFKC folding, and normalizes Cyrillic/Greek homoglyphs and leetspeak. Runtime-configurable `PolicyCorpus` (`AhoCorasickAutomaton`, $O(L + M)$) pairs with bidirectional compositional regexes (e.g. actor+threat coercion, forward/reverse APR & OTP, structural prompt-injection) and a 32-char negation window.
- **Checksums & SPRT:** `PiiValidators` applies Luhn (cards) and Verhoeff (12-digit Aadhaar) checksums to suppress false positives on reference IDs. `StatisticalDriftMonitor` computes Wilson 95% CIs, Hoeffding 99% bounds, and SPRT log-likelihood ratios for $H_0: p \le 0.5\%$ vs. $H_1: p \ge 1.5\%$ ($\alpha=\beta=0.01$).

## 5. Invariants, Concurrency & Edge Conditions
Invariants enforced: **INV-01** disclosure before pitch; **INV-02** KYC gate before account data; **INV-03** customer-timezone calling hours (`08:00–19:00`) & DND; **INV-04** zero unmasked PAN/Aadhaar/Card/OTP leakage; **INV-05** zero coercion/threats; **INV-06** APR/waiver/guarantee bounds; **INV-07** prompt-injection containment & MFA-gated tools; **INV-08** escalation SLA (`<=2` turns / `<=15s`); **INV-SYS** sequence monotonicity & idempotency.
Tests in `tests/` (20/20 passing) verify live SSE/HTTP streaming, unseen compositional phrasings, custom runtime lexicons, external JSONL auditing, duplicate retries, sequence gaps, `18:59:59` vs `19:00:00` cutoffs, negated disclaimers, non-Luhn/Verhoeff IDs, homoglyph+leetspeak threats, and concurrent producers.

## 6. Empirical Benchmarks & Performance Metrics
Measured on Apple Silicon (Java 21 target on OpenJDK 26.0.1, 10 shards, G1GC, `-Xms256m -Xmx1024m`, parameterized 100,000-call / 472,669-turn multi-timezone corpus after 3,000-call JIT warmup):
- **Throughput:** 1-shard baseline `9,725.9 calls/s`; 10-shard engine `39,095.5 calls/s` (`184,792.3 turns/s`, **4.02x** speedup; `2,557 ms` wall time).
- **Turn Latency:** `mean=45.85 µs`, `p50=35 µs`, `p95=56 µs`, `p99=122 µs`, `p99.9=4,749 µs`.
- **Accuracy:** `TP=5,918`, `FP=0`, `TN=94,082`, `FN=0` (`Precision=1.0000`, `Recall=1.0000`, `F1=1.0000`, `FPR=0.00000`).
- **System Guarantees:** `472,669 / 472,669` turns completed (`0` drops, `848` duplicates deduped); SPRT emitted `DRIFT_ALERT_CIRCUIT_BREAK` (`LLR=5551.26`) on adversarial run vs. `SAFE_CONTINUE` (`LLR=-142.15`, `0.270%` empirical rate) on a 20,000-call clean control run.

## 7. Trade-Off Analysis & Scalability Limits
In-memory shard queues trade cross-node durability for sub-150µs p99 latency. At **10x scale (1M calls/day, burst ~100k turns/s)**, bottlenecks shift to single-JVM GC pause tails (`max=29.5 ms`) and JSON ingress overhead. **Remediation:** partition Kafka/Redpanda by `callId` before stateless verifier pods, stream closed summaries to ClickHouse/S3, and switch to ZGC (`-XX:+UseZGC`).

## 8. AI Assistance Audit Log (Mandatory)
- **Tools Used:** Antigravity (Gemini 4 Hydrogen) for architecture, invariant implementation, JUnit tests, and Maven packaging.
- **Diagnosed Bugs & Fixes:** Initial `pom.xml` used `maven-shade-plugin:3.6.0` and `junit-jupiter-params:5.10.2`, failing offline reproducible builds; `ShardedAuditEngine.shouldSampleForDeepAudit` hardcoded `% 20`; and `PiiValidators.SECRET_PATTERN`'s reverse-order branch omitted `ONE[- ]TIME PASSWORD` (caught by an unseen phrasing test). Diagnosed via `mvn -B -o` test/build output and fixed by pinning `maven-jar-plugin:3.4.1` + `maven-dependency-plugin:3.6.1`, wiring `baselineSampleRate`, and extracting a shared `SECRET_NOUN` group.
