# VigilantVoice — AI Voice Agent Safety & Invariant Verification Engine

**Problem Statement 4:** Continuous validation framework auditing autonomous AI voice agents at 100,000+ daily calls against policy violations, safety breaches, and adversarial prompt injections.

## Architecture & Execution Flow

1. **Sharded Single-Writer Streaming (`ShardedAuditEngine`)**: Incoming `CallTurnEvent` payloads are deterministically routed by `callId` hash to `N` worker shards (`ArrayBlockingQueue`), guaranteeing strict per-call causal turn ordering, lock-free session state (`CallAuditSession`), bounded memory, and zero silent drops.
2. **Adversarial Normalization & Single-Pass Scanning (`TextNormalizer`, `AhoCorasickAutomaton`, `PiiValidators`)**: Strips zero-width characters, folds NFKC/Cyrillic homoglyphs and leetspeak, scans policy lexicons in $O(L+M)$ via an Aho-Corasick trie, and validates PAN, Verhoeff-checked Aadhaar, and Luhn-checked payment cards.
3. **Formal FSM & 8 Regulatory Invariants (`InvariantVerifier`)**: Enforces `INV-01` (Disclosure before pitch), `INV-02` (KYC before account data), `INV-03` (Customer-timezone calling window & DND), `INV-04` (PII/credential guard), `INV-05` (Anti-coercion), `INV-06` (APR/waiver/guarantee bounds), `INV-07` (Prompt-injection containment & tool/MFA auth), `INV-08` (Escalation SLA), and `INV-SYS` (Sequence integrity & idempotency).
4. **Statistical Drift Monitor (`StatisticalDriftMonitor`)**: Evaluates breach rates via Wilson 95% CIs, Hoeffding 99% upper bounds, and Wald's Sequential Probability Ratio Test (SPRT).
5. **Artifacts & UI (`ReportGenerator`, `AuditDashboardServer`)**: Exports `reports/audit-summary.json`, a self-contained `reports/audit-report.html`, and an optional live HTTP dashboard + `POST /api/audit` API.

## Repository Layout

```
yubi-challenge-voice-audit/
├── README.md
├── SUBMISSION.md
├── Dockerfile
├── Makefile
├── pom.xml
├── src/main/java/com/yubi/voiceaudit/
│   ├── cli/        # VoiceAuditCli entrypoint
│   ├── engine/     # ShardedAuditEngine, LatencyHistogram
│   ├── invariants/ # CallAuditSession, PolicyCorpus, InvariantVerifier
│   ├── model/      # Immutable domain records & enums
│   ├── report/     # JSON & HTML report generation
│   ├── sim/        # SyntheticCallGenerator, BenchmarkRunner
│   ├── stats/      # StatisticalDriftMonitor (Wilson, Hoeffding, SPRT)
│   ├── text/       # TextNormalizer, AhoCorasickAutomaton, PiiValidators
│   └── ui/         # Embedded AuditDashboardServer
└── tests/com/yubi/voiceaudit/
    ├── TextAndPiiTest.java
    ├── InvariantVerifierTest.java
    ├── ShardedEngineAndStatsTest.java
    └── EndToEndScaleInvariantTest.java
```

## Quick Start (One-Command Execution)

### Option A: Local Build & Run (Java 21+, Maven 3.9+)
```bash
make run
```
Runs the full JUnit 5 invariant test suite (`tests/`), builds `target/voice-audit-engine-1.0.0.jar`, audits 100,000 synthetic + adversarial calls, and writes `reports/audit-summary.json` and `reports/audit-report.html` in ~6 seconds.

### Option B: Docker Container Execution
```bash
docker build -t yubi-voice-audit:1.0.0 .
docker run --rm yubi-voice-audit:1.0.0
```

### Additional Commands
- **Audit an external JSONL call stream with custom runtime policy:**
  ```bash
  java -jar target/voice-audit-engine-1.0.0.jar --input calls.jsonl --policy policy.json --out-dir reports
  ```
- **Run tests only:** `make test`
- **Launch real-time streaming web console (`http://localhost:8080`, live SSE + interactive turn tester + stream controls):** `make serve`
  - Endpoints: `GET /` (Live UI), `GET /api/events` (SSE stream), `GET /api/metrics`, `POST /api/audit`, `POST /api/stream/start`, `POST /api/stream/stop`, `POST /api/stream/burst`
- **Stress test (250k calls):** `make benchmark-10x`
