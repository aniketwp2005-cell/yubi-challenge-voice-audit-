package com.yubi.voiceaudit.ui;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.yubi.voiceaudit.engine.LatencyHistogram;
import com.yubi.voiceaudit.engine.ShardedAuditEngine;
import com.yubi.voiceaudit.model.AuditVerdict;
import com.yubi.voiceaudit.model.CallTurnEvent;
import com.yubi.voiceaudit.model.InvariantId;
import com.yubi.voiceaudit.model.Violation;
import com.yubi.voiceaudit.sim.SyntheticCallGenerator;
import com.yubi.voiceaudit.stats.StatisticalDriftMonitor;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Real-time streaming hub backing the live VigilantVoice application.
 * Maintains rolling live throughput, microsecond latency percentiles, SPRT drift state,
 * a live breach feed, and non-blocking Server-Sent Events (SSE) fan-out to connected UIs.
 */
public final class LiveAuditHub implements AutoCloseable {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    public record LiveBreachItem(
            Instant timestamp,
            String callId,
            int shardId,
            long sequenceNumber,
            String invariantCode,
            String severity,
            String evidence,
            String remediation,
            double evalMicros
    ) {
    }

    public record LiveMetricsSnapshot(
            boolean streamingActive,
            int targetCallsPerSec,
            double targetBreachRate,
            double liveTurnsPerSec,
            double liveCallsPerSec,
            long totalTurns,
            long totalCallsCompleted,
            long breachedCalls,
            long duplicateTurns,
            double meanLatencyMicros,
            long p50LatencyMicros,
            long p95LatencyMicros,
            long p99LatencyMicros,
            Map<InvariantId, Long> violationsByInvariant,
            StatisticalDriftMonitor.DriftReport drift,
            List<LiveBreachItem> recentBreaches
    ) {
    }

    private final ShardedAuditEngine engine;
    private final StatisticalDriftMonitor driftMonitor = StatisticalDriftMonitor.defaultMonitor();
    private final LatencyHistogram histogram = new LatencyHistogram();
    private final EnumMap<InvariantId, Long> violationsByInvariant = new EnumMap<>(InvariantId.class);
    private final Deque<LiveBreachItem> recentBreaches = new ArrayDeque<>(40);
    private final Set<String> breachedCallIds = ConcurrentHashMap.newKeySet();
    private final CopyOnWriteArrayList<ArrayBlockingQueue<String>> sseSubscribers = new CopyOnWriteArrayList<>();

    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(2);
    private final AtomicBoolean streamingActive = new AtomicBoolean(false);
    private final AtomicLong callIndexCounter = new AtomicLong(1_000_000L);

    private volatile int targetCallsPerSec = 40;
    private volatile double targetBreachRate = 0.04;
    private volatile SyntheticCallGenerator liveGenerator =
            new SyntheticCallGenerator(System.nanoTime(), 0.04, true);

    private long totalTurns = 0L;
    private long totalCallsCompleted = 0L;
    private long duplicateTurns = 0L;
    private long windowTurns = 0L;
    private long windowCalls = 0L;
    private long lastWindowResetNanos = System.nanoTime();
    private volatile double liveTurnsPerSec = 0.0;
    private volatile double liveCallsPerSec = 0.0;

    public LiveAuditHub(int shards) {
        this.engine = new ShardedAuditEngine(shards, 16_384, 0.05);
        for (InvariantId id : InvariantId.values()) {
            violationsByInvariant.put(id, 0L);
        }
        // Broadcast metrics snapshot every 500ms and tick live stream every 50ms when active
        scheduler.scheduleAtFixedRate(this::emitMetricsTick, 500, 500, TimeUnit.MILLISECONDS);
        scheduler.scheduleAtFixedRate(this::produceStreamSlice, 50, 50, TimeUnit.MILLISECONDS);
    }

    public AuditVerdict submitTurn(CallTurnEvent event) throws Exception {
        AuditVerdict verdict = engine.submitAndWait(event, 5000);
        recordOutcome(event, verdict);
        return verdict;
    }

    public void submitTurnAsync(CallTurnEvent event, Consumer<AuditVerdict> callback) {
        engine.submit(event).thenAccept(verdict -> {
            recordOutcome(event, verdict);
            if (callback != null) {
                callback.accept(verdict);
            }
        });
    }

    public void startStream(int callsPerSec, double breachRate) {
        this.targetCallsPerSec = Math.max(1, Math.min(5000, callsPerSec));
        this.targetBreachRate = Math.max(0.0, Math.min(0.50, breachRate));
        this.liveGenerator = new SyntheticCallGenerator(System.nanoTime(), this.targetBreachRate, true);
        this.streamingActive.set(true);
        emitMetricsTick();
    }

    public void stopStream() {
        this.streamingActive.set(false);
        emitMetricsTick();
    }

    public void injectBurst(int numCalls, double breachRate) {
        SyntheticCallGenerator burstGen = new SyntheticCallGenerator(System.nanoTime(), breachRate, true);
        int clamped = Math.max(1, Math.min(5000, numCalls));
        for (int i = 0; i < clamped; i++) {
            var call = burstGen.nextCall(callIndexCounter.incrementAndGet());
            for (CallTurnEvent ev : call.events()) {
                submitTurnAsync(ev, null);
            }
        }
    }

    public ArrayBlockingQueue<String> subscribeSse() {
        ArrayBlockingQueue<String> queue = new ArrayBlockingQueue<>(256);
        sseSubscribers.add(queue);
        try {
            queue.offer(formatSse("metrics", snapshot()));
        } catch (Exception ignored) {
        }
        return queue;
    }

    public void unsubscribeSse(ArrayBlockingQueue<String> queue) {
        sseSubscribers.remove(queue);
    }

    public synchronized LiveMetricsSnapshot snapshot() {
        updateRatesIfElapsed();
        var drift = driftMonitor.evaluate(totalCallsCompleted, breachedCallIds.size());
        return new LiveMetricsSnapshot(
                streamingActive.get(),
                targetCallsPerSec,
                targetBreachRate,
                liveTurnsPerSec,
                liveCallsPerSec,
                totalTurns,
                totalCallsCompleted,
                breachedCallIds.size(),
                duplicateTurns,
                histogram.meanMicros(),
                histogram.percentileMicros(50.0),
                histogram.percentileMicros(95.0),
                histogram.percentileMicros(99.0),
                new EnumMap<>(violationsByInvariant),
                drift,
                new ArrayList<>(recentBreaches)
        );
    }

    private void produceStreamSlice() {
        if (!streamingActive.get()) {
            return;
        }
        try {
            // 50ms slice = callsPerSec / 20 (minimum 1 call every few ticks if rate < 20)
            int callsThisTick = Math.max(1, targetCallsPerSec / 20);
            for (int i = 0; i < callsThisTick; i++) {
                var call = liveGenerator.nextCall(callIndexCounter.incrementAndGet());
                for (CallTurnEvent ev : call.events()) {
                    submitTurnAsync(ev, null);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private void recordOutcome(CallTurnEvent event, AuditVerdict verdict) {
        List<LiveBreachItem> emitted = null;
        synchronized (this) {
            totalTurns++;
            windowTurns++;
            histogram.recordNanos(verdict.evalLatencyNanos());
            if (verdict.duplicate()) {
                duplicateTurns++;
            } else {
                if (event.isTerminal()) {
                    totalCallsCompleted++;
                    windowCalls++;
                }
                if (!verdict.passed()) {
                    breachedCallIds.add(event.callId());
                    emitted = new ArrayList<>(verdict.violations().size());
                    int shardId = engine.shardFor(event.callId());
                    for (Violation v : verdict.violations()) {
                        violationsByInvariant.merge(v.invariantId(), 1L, Long::sum);
                        LiveBreachItem item = new LiveBreachItem(
                                event.timestamp(),
                                event.callId(),
                                shardId,
                                event.sequenceNumber(),
                                v.invariantId().code(),
                                v.severity().name(),
                                v.evidence(),
                                v.remediationAction(),
                                verdict.evalLatencyNanos() / 1_000.0
                        );
                        emitted.add(item);
                        if (recentBreaches.size() >= 35) {
                            recentBreaches.removeLast();
                        }
                        recentBreaches.addFirst(item);
                    }
                }
            }
        }

        if (emitted != null) {
            for (LiveBreachItem item : emitted) {
                try {
                    broadcastSse("breach", item);
                } catch (Exception ignored) {
                }
            }
        }
    }

    private synchronized void updateRatesIfElapsed() {
        long now = System.nanoTime();
        double elapsedSec = (now - lastWindowResetNanos) / 1_000_000_000.0;
        if (elapsedSec >= 0.45) {
            liveTurnsPerSec = windowTurns / elapsedSec;
            liveCallsPerSec = windowCalls / elapsedSec;
            windowTurns = 0;
            windowCalls = 0;
            lastWindowResetNanos = now;
        }
    }

    private void emitMetricsTick() {
        if (sseSubscribers.isEmpty()) {
            return;
        }
        try {
            broadcastSse("metrics", snapshot());
        } catch (Exception ignored) {
        }
    }

    private void broadcastSse(String eventName, Object payload) throws Exception {
        if (sseSubscribers.isEmpty()) {
            return;
        }
        String msg = formatSse(eventName, payload);
        for (ArrayBlockingQueue<String> q : sseSubscribers) {
            if (!q.offer(msg)) {
                // Drop oldest buffered UI update for slow browser tabs without blocking engine
                q.poll();
                q.offer(msg);
            }
        }
    }

    private static String formatSse(String eventName, Object payload) throws Exception {
        return "event: " + eventName + "\ndata: " + MAPPER.writeValueAsString(payload) + "\n\n";
    }

    @Override
    public void close() {
        streamingActive.set(false);
        scheduler.shutdownNow();
        engine.close();
    }
}
