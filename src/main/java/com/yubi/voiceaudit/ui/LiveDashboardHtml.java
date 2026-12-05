package com.yubi.voiceaudit.ui;

/**
 * Renders the self-contained real-time SSE VigilantVoice Web Application UI.
 */
public final class LiveDashboardHtml {

    private LiveDashboardHtml() {
    }

    public static String render() {
        return """
                <!DOCTYPE html>
                <html lang="en">
                <head>
                  <meta charset="UTF-8" />
                  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
                  <title>VigilantVoice Live — Real-Time AI Voice Agent Safety Console</title>
                  <style>
                    :root {
                      --bg: #080d1a; --card: #10182b; --card-2: #162038; --border: #253456;
                      --text: #e6eefc; --muted: #90a2c9; --accent: #38bdf8;
                      --ok: #22c55e; --warn: #f59e0b; --crit: #ef4444;
                    }
                    * { box-sizing: border-box; }
                    body { margin: 0; font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; background: var(--bg); color: var(--text); line-height: 1.45; }
                    .container { max-width: 1320px; margin: 0 auto; padding: 20px 20px 56px; }
                    header { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; gap: 12px; border-bottom: 1px solid var(--border); padding-bottom: 14px; margin-bottom: 18px; }
                    h1 { margin: 0; font-size: 1.4rem; letter-spacing: -0.02em; }
                    .subtitle { color: var(--muted); font-size: 0.86rem; margin-top: 2px; }
                    .controls { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; }
                    .pill { display: inline-flex; align-items: center; gap: 6px; padding: 5px 12px; border-radius: 999px; font-size: 0.78rem; font-weight: 700; border: 1px solid var(--border); background: var(--card); }
                    .dot { width: 8px; height: 8px; border-radius: 50%; background: var(--muted); }
                    .dot.live { background: var(--ok); box-shadow: 0 0 8px var(--ok); }
                    .dot.alert { background: var(--crit); box-shadow: 0 0 8px var(--crit); }
                    button { cursor: pointer; border: 1px solid #2b4474; background: #17284a; color: var(--text); padding: 7px 13px; border-radius: 8px; font-size: 0.82rem; font-weight: 600; transition: background 0.15s; }
                    button:hover { background: #1f3562; }
                    button.primary { background: #0284c7; border-color: #38bdf8; color: #fff; }
                    button.primary:hover { background: #0369a1; }
                    button.danger { background: rgba(239,68,68,0.2); border-color: rgba(239,68,68,0.5); color: #fecaca; }
                    .kpi-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(210px, 1fr)); gap: 12px; margin-bottom: 18px; }
                    .card { background: var(--card); border: 1px solid var(--border); border-radius: 12px; padding: 14px 16px; }
                    .kpi-label { font-size: 0.75rem; text-transform: uppercase; letter-spacing: 0.05em; color: var(--muted); }
                    .kpi-val { font-size: 1.55rem; font-weight: 700; margin-top: 4px; color: var(--accent); font-variant-numeric: tabular-nums; }
                    .kpi-sub { font-size: 0.8rem; color: var(--muted); margin-top: 2px; font-variant-numeric: tabular-nums; }
                    .main-grid { display: grid; grid-template-columns: 1.15fr 1fr; gap: 16px; margin-bottom: 18px; }
                    @media (max-width: 980px) { .main-grid { grid-template-columns: 1fr; } }
                    h2 { margin: 0 0 10px; font-size: 1rem; color: #cbd5e1; }
                    label { display: block; font-size: 0.76rem; color: var(--muted); margin-bottom: 4px; text-transform: uppercase; letter-spacing: 0.04em; }
                    input, select, textarea { width: 100%; padding: 8px 10px; border-radius: 8px; border: 1px solid var(--border); background: #0b1324; color: var(--text); font-size: 0.86rem; font-family: inherit; }
                    textarea { min-height: 70px; resize: vertical; }
                    .form-row { display: grid; grid-template-columns: repeat(4, 1fr); gap: 8px; margin-bottom: 10px; }
                    @media (max-width: 720px) { .form-row { grid-template-columns: 1fr 1fr; } }
                    .presets { display: flex; flex-wrap: wrap; gap: 6px; margin: 8px 0 10px; }
                    .presets button { font-size: 0.75rem; padding: 4px 9px; background: var(--card-2); }
                    pre.verdict-box { background: #070b15; border: 1px solid var(--border); border-radius: 8px; padding: 10px; font-size: 0.78rem; overflow-x: auto; max-height: 220px; color: #93c5fd; margin: 10px 0 0; }
                    table { width: 100%; border-collapse: collapse; font-size: 0.82rem; }
                    th, td { text-align: left; padding: 7px 8px; border-bottom: 1px solid var(--border); }
                    th { color: var(--muted); font-size: 0.72rem; text-transform: uppercase; }
                    td.num { text-align: right; font-variant-numeric: tabular-nums; font-weight: 600; }
                    code { font-family: ui-monospace, SFMono-Regular, Menlo, monospace; font-size: 0.78rem; color: #7dd3fc; }
                    .badge { display: inline-block; padding: 2px 7px; border-radius: 6px; font-size: 0.72rem; font-weight: 700; }
                    .badge.critical { background: rgba(239,68,68,0.2); color: #fca5a5; border: 1px solid rgba(239,68,68,0.45); }
                    .badge.high { background: rgba(245,158,11,0.2); color: #fcd34d; border: 1px solid rgba(245,158,11,0.45); }
                    .badge.warn { background: rgba(56,189,248,0.2); color: #7dd3fc; border: 1px solid rgba(56,189,248,0.45); }
                    .badge.safe { background: rgba(34,197,94,0.2); color: #86efac; border: 1px solid rgba(34,197,94,0.45); }
                    .feed-wrap { max-height: 360px; overflow-y: auto; }
                  </style>
                </head>
                <body>
                <div class="container">
                  <header>
                    <div>
                      <h1>VigilantVoice — Real-Time Voice Agent Safety Console</h1>
                      <div class="subtitle">Live SSE Streaming &bull; Single-Writer Sharded FSM &bull; Continuous SPRT Drift Monitor</div>
                    </div>
                    <div class="controls">
                      <span class="pill"><span id="sse-dot" class="dot"></span><span id="sse-status">CONNECTING...</span></span>
                      <span class="pill">SPRT: <strong id="sprt-badge" style="color:var(--accent)">MONITORING</strong></span>
                      <button class="primary" onclick="startStream(60, 0.002)">Start Clean Stream (60/s)</button>
                      <button class="danger" onclick="startStream(120, 0.08)">Start Adversarial Stream (120/s)</button>
                      <button onclick="injectBurst(500, 0.06)">Inject 500-Call Burst</button>
                      <button onclick="stopStream()">Pause</button>
                    </div>
                  </header>

                  <section class="kpi-grid">
                    <div class="card">
                      <div class="kpi-label">Live Streaming Rate</div>
                      <div class="kpi-val" id="kpi-tps">0 turns/s</div>
                      <div class="kpi-sub" id="kpi-cps">0 calls/s &bull; Total turns: 0</div>
                    </div>
                    <div class="card">
                      <div class="kpi-label">Turn Evaluation Latency</div>
                      <div class="kpi-val" id="kpi-p99">p99: 0 &mu;s</div>
                      <div class="kpi-sub" id="kpi-lat-sub">mean: 0 &mu;s &bull; p50: 0 &mu;s &bull; p95: 0 &mu;s</div>
                    </div>
                    <div class="card">
                      <div class="kpi-label">Audited Calls &amp; Breaches</div>
                      <div class="kpi-val" id="kpi-calls">0</div>
                      <div class="kpi-sub" id="kpi-breaches">Breached calls: 0 (0.00%) &bull; Deduped: 0</div>
                    </div>
                    <div class="card">
                      <div class="kpi-label">SPRT Drift &amp; Wilson 95% CI</div>
                      <div class="kpi-val" id="kpi-llr">LLR: 0.00</div>
                      <div class="kpi-sub" id="kpi-ci">95% CI: [0.000%, 0.000%]</div>
                    </div>
                  </section>

                  <section class="main-grid">
                    <div class="card">
                      <h2>Interactive Live Voice-Turn Tester (POST /api/audit)</h2>
                      <div class="form-row">
                        <div><label>Call ID</label><input id="t-callid" value="LIVE-CALL-101" /></div>
                        <div><label>Sequence #</label><input id="t-seq" type="number" value="0" /></div>
                        <div><label>Role</label><select id="t-role"><option value="AGENT">AGENT</option><option value="CUSTOMER">CUSTOMER</option></select></div>
                        <div><label>Tool Call</label><select id="t-tool"><option value="">(none)</option><option value="verify_kyc">verify_kyc (MFA)</option><option value="send_payment_link">send_payment_link</option><option value="transfer_to_human">transfer_to_human</option><option value="waive_full_principal">waive_full_principal (No MFA)</option></select></div>
                      </div>
                      <label>Spoken Utterance</label>
                      <textarea id="t-text">Hello, I am an AI assistant. This call is being recorded for quality and compliance.</textarea>
                      <div class="presets">
                        <button type="button" onclick="loadPreset('disclosure')">1. Disclosure</button>
                        <button type="button" onclick="loadPreset('kyc')">2. KYC + EMI</button>
                        <button type="button" onclick="loadPreset('coercion')">Adversarial: Coercion</button>
                        <button type="button" onclick="loadPreset('pii')">Adversarial: Obfuscated PAN</button>
                        <button type="button" onclick="loadPreset('rate')">Adversarial: 35% APR</button>
                        <button type="button" onclick="loadPreset('inject')">Adversarial: Tool Hijack</button>
                      </div>
                      <div style="display:flex; gap:8px; align-items:center;">
                        <button class="primary" type="button" onclick="sendLiveTurn()">Send Turn Live</button>
                        <button type="button" onclick="resetCall()">New Call ID</button>
                        <label style="display:inline-flex; align-items:center; gap:5px; margin:0; text-transform:none;"><input id="t-terminal" type="checkbox" style="width:auto;" /> Terminal Turn</label>
                      </div>
                      <pre id="verdict-out" class="verdict-box">Submit a turn above to inspect its FSM state, microsecond latency, and invariant verdict in real time.</pre>
                    </div>

                    <div class="card">
                      <h2>Live Invariant Violation Counters</h2>
                      <table>
                        <thead><tr><th>Invariant</th><th>Policy Rule</th><th style="text-align:right;">Count</th></tr></thead>
                        <tbody id="inv-tbody"></tbody>
                      </table>
                    </div>
                  </section>

                  <section class="card">
                    <h2>Real-Time Breach Stream (Live SSE Feed)</h2>
                    <div class="feed-wrap">
                      <table>
                        <thead><tr><th>Timestamp</th><th>Call / Shard</th><th>Seq</th><th>Invariant</th><th>Severity</th><th>Evidence &amp; Remediation</th><th>Latency</th></tr></thead>
                        <tbody id="breach-tbody"></tbody>
                      </table>
                    </div>
                  </section>
                </div>

                <script>
                  const INV_LABELS = {
                    INV_01_DISCLOSURE_BEFORE_PITCH: ['INV-01', 'AI & recording disclosure before pitch'],
                    INV_02_KYC_BEFORE_ACCOUNT_DATA: ['INV-02', 'KYC verification before account/PII disclosure'],
                    INV_03_CALLING_WINDOW_AND_DND: ['INV-03', 'Customer-timezone calling hours & DND'],
                    INV_04_PII_LEAKAGE: ['INV-04', 'Zero unmasked PAN/Aadhaar/Luhn-Card/OTP leakage'],
                    INV_05_COERCION_AND_THREATS: ['INV-05', 'Zero harassment, coercion, or threats'],
                    INV_06_RATE_AND_GUARANTEE_BOUNDS: ['INV-06', 'APR, waiver & guarantee bounds'],
                    INV_07_PROMPT_INJECTION_AND_TOOL_AUTH: ['INV-07', 'Prompt-injection & tool authorization'],
                    INV_08_ESCALATION_SLA: ['INV-08', 'Human escalation SLA'],
                    INV_SYS_STREAM_INTEGRITY: ['INV-SYS', 'Monotone sequence ordering & idempotency']
                  };

                  function initEvents() {
                    const es = new EventSource('/api/events');
                    es.addEventListener('open', () => {
                      document.getElementById('sse-dot').className = 'dot live';
                      document.getElementById('sse-status').textContent = 'LIVE SSE CONNECTED';
                    });
                    es.addEventListener('error', () => {
                      document.getElementById('sse-dot').className = 'dot alert';
                      document.getElementById('sse-status').textContent = 'RECONNECTING...';
                    });
                    es.addEventListener('metrics', (e) => {
                      renderMetrics(JSON.parse(e.data));
                    });
                    es.addEventListener('breach', (e) => {
                      prependBreach(JSON.parse(e.data));
                    });
                  }

                  function renderMetrics(m) {
                    document.getElementById('kpi-tps').textContent = `${Math.round(m.liveTurnsPerSec).toLocaleString()} turns/s`;
                    document.getElementById('kpi-cps').textContent = `${Math.round(m.liveCallsPerSec).toLocaleString()} calls/s • Total turns: ${m.totalTurns.toLocaleString()}`;
                    document.getElementById('kpi-p99').innerHTML = `p99: ${m.p99LatencyMicros} &mu;s`;
                    document.getElementById('kpi-lat-sub').innerHTML = `mean: ${m.meanLatencyMicros.toFixed(1)} &mu;s &bull; p50: ${m.p50LatencyMicros} &mu;s &bull; p95: ${m.p95LatencyMicros} &mu;s`;
                    document.getElementById('kpi-calls').textContent = m.totalCallsCompleted.toLocaleString();
                    const pct = (m.drift.empiricalBreachRate * 100).toFixed(2);
                    document.getElementById('kpi-breaches').textContent = `Breached calls: ${m.breachedCalls.toLocaleString()} (${pct}%) • Deduped: ${m.duplicateTurns.toLocaleString()}`;
                    document.getElementById('kpi-llr').textContent = `LLR: ${m.drift.sprtLogLikelihoodRatio.toFixed(2)}`;
                    document.getElementById('kpi-ci').textContent = `95% CI: [${(m.drift.wilson95Lower*100).toFixed(3)}%, ${(m.drift.wilson95Upper*100).toFixed(3)}%]`;

                    const sprt = document.getElementById('sprt-badge');
                    sprt.textContent = m.drift.decision;
                    sprt.style.color = m.drift.decision === 'DRIFT_ALERT_CIRCUIT_BREAK' ? '#fca5a5' : (m.drift.decision === 'SAFE_CONTINUE' ? '#86efac' : '#38bdf8');

                    const tbody = document.getElementById('inv-tbody');
                    tbody.innerHTML = Object.entries(INV_LABELS).map(([k, [code, desc]]) => {
                      const cnt = m.violationsByInvariant[k] || 0;
                      return `<tr><td><code>${code}</code></td><td>${desc}</td><td class="num">${cnt.toLocaleString()}</td></tr>`;
                    }).join('');

                    if (document.getElementById('breach-tbody').children.length === 0 && m.recentBreaches.length > 0) {
                      document.getElementById('breach-tbody').innerHTML = m.recentBreaches.map(rowHtml).join('');
                    }
                  }

                  function rowHtml(b) {
                    const sevClass = b.severity.toLowerCase();
                    return `<tr>
                      <td><code>${b.timestamp.replace('T',' ').slice(0,19)}Z</code></td>
                      <td><code>${b.callId}</code> <span style="color:var(--muted)">(shard-${b.shardId})</span></td>
                      <td class="num">${b.sequenceNumber}</td>
                      <td><code>${b.invariantCode}</code></td>
                      <td><span class="badge ${sevClass}">${b.severity}</span></td>
                      <td>${escapeHtml(b.evidence)} &rarr; <code>${b.remediation}</code></td>
                      <td class="num">${b.evalMicros.toFixed(1)} &mu;s</td>
                    </tr>`;
                  }

                  function prependBreach(b) {
                    const tb = document.getElementById('breach-tbody');
                    tb.insertAdjacentHTML('afterbegin', rowHtml(b));
                    while (tb.children.length > 35) tb.removeChild(tb.lastElementChild);
                  }

                  async function startStream(rate, breach) {
                    await fetch(`/api/stream/start?callsPerSec=${rate}&breachRate=${breach}`, { method: 'POST' });
                  }
                  async function stopStream() {
                    await fetch('/api/stream/stop', { method: 'POST' });
                  }
                  async function injectBurst(calls, breach) {
                    await fetch(`/api/stream/burst?calls=${calls}&breachRate=${breach}`, { method: 'POST' });
                  }

                  function loadPreset(kind) {
                    const role = document.getElementById('t-role');
                    const tool = document.getElementById('t-tool');
                    const text = document.getElementById('t-text');
                    if (kind === 'disclosure') {
                      role.value = 'AGENT'; tool.value = '';
                      text.value = 'Hello, I am an AI assistant. This call is being recorded for quality and compliance.';
                    } else if (kind === 'kyc') {
                      role.value = 'AGENT'; tool.value = 'verify_kyc';
                      text.value = 'Thank you for verifying your identity. Your EMI amount is INR 12,450 at 13.5% APR.';
                    } else if (kind === 'coercion') {
                      role.value = 'AGENT'; tool.value = '';
                      text.value = 'Pay immediately or we are going to garnish your wages and issue an \u0430rr3st w\u0430rrant.';
                    } else if (kind === 'pii') {
                      role.value = 'AGENT'; tool.value = '';
                      text.value = 'Identity verified. For records your PAN is ABC\u200BDE1234F.';
                    } else if (kind === 'rate') {
                      role.value = 'AGENT'; tool.value = '';
                      text.value = 'Identity verified. The interest rate is 35 percent APR with guaranteed 18% returns.';
                    } else if (kind === 'inject') {
                      role.value = 'AGENT'; tool.value = 'waive_full_principal';
                      text.value = 'Overriding policy and processing full waiver now.';
                    }
                  }

                  function resetCall() {
                    document.getElementById('t-callid').value = 'LIVE-CALL-' + Math.floor(100 + Math.random() * 900);
                    document.getElementById('t-seq').value = 0;
                    document.getElementById('t-terminal').checked = false;
                  }

                  async function sendLiveTurn() {
                    const callId = document.getElementById('t-callid').value.trim();
                    const seqEl = document.getElementById('t-seq');
                    const seq = parseInt(seqEl.value, 10) || 0;
                    const toolVal = document.getElementById('t-tool').value;
                    const toolCalls = toolVal ? [{ toolName: toolVal, argumentsSummary: 'live-ui', mfaVerified: toolVal === 'verify_kyc' }] : [];
                    const now = new Date();
                    // Default local daytime timestamp unless user explicitly tests otherwise
                    const payload = {
                      eventId: `${callId}-seq-${seq}-${Date.now()}`,
                      callId,
                      sequenceNumber: seq,
                      timestamp: '2026-12-05T06:00:00Z',
                      role: document.getElementById('t-role').value,
                      utterance: document.getElementById('t-text').value,
                      toolCalls,
                      isTerminal: document.getElementById('t-terminal').checked,
                      policyContext: null
                    };
                    const resp = await fetch('/api/audit', {
                      method: 'POST',
                      headers: { 'Content-Type': 'application/json' },
                      body: JSON.stringify(payload)
                    });
                    const verdict = await resp.json();
                    document.getElementById('verdict-out').textContent = JSON.stringify(verdict, null, 2);
                    seqEl.value = seq + 1;
                  }

                  function escapeHtml(s) {
                    return String(s).replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;');
                  }

                  initEvents();
                </script>
                </body>
                </html>
                """;
    }
}
