package com.yubi.voiceaudit.engine;

import com.yubi.voiceaudit.invariants.CallAuditSession;
import com.yubi.voiceaudit.invariants.InvariantVerifier;
import com.yubi.voiceaudit.invariants.PolicyCorpus;
import com.yubi.voiceaudit.model.AuditVerdict;
import com.yubi.voiceaudit.model.CallAuditSummary;
import com.yubi.voiceaudit.model.CallPhase;
import com.yubi.voiceaudit.model.CallTurnEvent;
import com.yubi.voiceaudit.model.InvariantId;
import com.yubi.voiceaudit.model.Severity;
import com.yubi.voiceaudit.model.Violation;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.LongAdder;

/**
 * Partitioned, lock-free-per-call streaming verification engine.
 *
 * <p>Events are deterministically hashed by {@code callId} onto {@code numShards} single-writer
 * worker threads. Each shard owns its own session state map and bounded queue, guaranteeing
 * strict per-call causal turn ordering, bounded memory via closed-session eviction, and
 * zero silent drops under backpressure.
 */
public final class ShardedAuditEngine implements AutoCloseable {

    private static final class WorkEnvelope {
        final CallTurnEvent event;
        final CompletableFuture<AuditVerdict> future;
        final boolean poison;

        WorkEnvelope(CallTurnEvent event, CompletableFuture<AuditVerdict> future, boolean poison) {
            this.event = event;
            this.future = future;
            this.poison = poison;
        }
    }

    public record EngineMetricsSnapshot(
            long acceptedEvents,
            long completedEvents,
            long duplicateEvents,
            long rejectedEvents,
            long totalCallsCompleted,
            long breachedCalls,
            long deepAuditSampledTurns,
            double meanLatencyMicros,
            long p50LatencyMicros,
            long p95LatencyMicros,
            long p99LatencyMicros,
            long p999LatencyMicros,
            double maxLatencyMicros,
            Map<InvariantId, Long> violationsByInvariant,
            List<CallAuditSummary> sampleBreachedCalls
    ) {
    }

    private final class ShardWorker implements Runnable {
        private final int shardId;
        private final ArrayBlockingQueue<WorkEnvelope> queue;
        private final Map<String, CallAuditSession> activeSessions = new HashMap<>(4096);
        private final LinkedHashMap<String, CallAuditSummary> completedSummaries;
        private final LatencyHistogram histogram = new LatencyHistogram();
        private final EnumMap<InvariantId, Long> invariantCounts = new EnumMap<>(InvariantId.class);
        private final List<CallAuditSummary> sampleBreaches = new ArrayList<>(64);
        private long completedCalls = 0L;
        private long breachedCalls = 0L;
        private long duplicateTurns = 0L;
        private long deepSampledTurns = 0L;

        ShardWorker(int shardId, int queueCapacity, int maxRetainedCompletedSummaries) {
            this.shardId = shardId;
            this.queue = new ArrayBlockingQueue<>(queueCapacity);
            this.completedSummaries = new LinkedHashMap<>(1024, 0.75f, false) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, CallAuditSummary> eldest) {
                    return size() > maxRetainedCompletedSummaries;
                }
            };
            for (InvariantId id : InvariantId.values()) {
                invariantCounts.put(id, 0L);
            }
        }

        @Override
        public void run() {
            try {
                while (true) {
                    WorkEnvelope env = queue.take();
                    if (env.poison) {
                        break;
                    }
                    processEnvelope(env);
                }
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
        }

        private void processEnvelope(WorkEnvelope env) {
            try {
                CallTurnEvent ev = env.event;
                CallAuditSession session = activeSessions.computeIfAbsent(
                        ev.callId(),
                        id -> new CallAuditSession(id, ev.timestamp())
                );

                boolean sampleDeep = shouldSampleForDeepAudit(ev.callId(), ev.sequenceNumber(), session);
                AuditVerdict verdict = verifier.verifyTurn(session, ev, sampleDeep);

                histogram.recordNanos(verdict.evalLatencyNanos());
                if (verdict.duplicate()) {
                    duplicateTurns++;
                } else {
                    if (sampleDeep) {
                        deepSampledTurns++;
                    }
                    for (Violation v : verdict.violations()) {
                        invariantCounts.merge(v.invariantId(), 1L, Long::sum);
                    }
                }

                if (ev.isTerminal()) {
                    CallAuditSession finished = activeSessions.remove(ev.callId());
                    if (finished != null) {
                        boolean callPassed = finished.violations().isEmpty();
                        CallAuditSummary summary = new CallAuditSummary(
                                finished.callId(),
                                finished.totalTurns(),
                                callPassed,
                                finished.maxSeverity(),
                                finished.phase(),
                                finished.violations(),
                                finished.totalLatencyNanos()
                        );
                        completedCalls++;
                        if (!callPassed) {
                            breachedCalls++;
                            if (sampleBreaches.size() < 50) {
                                sampleBreaches.add(summary);
                            }
                        }
                        completedSummaries.put(finished.callId(), summary);
                    }
                }

                completedEvents.increment();
                env.future.complete(verdict);
            } catch (Throwable t) {
                env.future.completeExceptionally(t);
            }
        }

        private boolean shouldSampleForDeepAudit(String callId, long seq, CallAuditSession session) {
            if (session.isPromptInjectionAttempted() || session.maxSeverity().isAtLeast(Severity.WARN)) {
                return true;
            }
            if (baselineSampleRate <= 0.0) {
                return false;
            }
            int modulus = Math.max(1, (int) Math.round(1.0 / baselineSampleRate));
            int h = (callId.hashCode() * 31 + Long.hashCode(seq)) & 0x7fffffff;
            return (h % modulus) == 0;
        }
    }

    private final int numShards;
    private final double baselineSampleRate;
    private final InvariantVerifier verifier;
    private final ShardWorker[] shards;
    private final Thread[] threads;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    private final LongAdder acceptedEvents = new LongAdder();
    private final LongAdder completedEvents = new LongAdder();
    private final LongAdder rejectedEvents = new LongAdder();

    public ShardedAuditEngine(int numShards, int perShardQueueCapacity) {
        this(numShards, perShardQueueCapacity, 0.05, PolicyCorpus.DEFAULT);
    }

    public ShardedAuditEngine(int numShards, int perShardQueueCapacity, double baselineSampleRate) {
        this(numShards, perShardQueueCapacity, baselineSampleRate, PolicyCorpus.DEFAULT);
    }

    public ShardedAuditEngine(int numShards, int perShardQueueCapacity, double baselineSampleRate, PolicyCorpus corpus) {
        if (numShards <= 0) {
            throw new IllegalArgumentException("numShards must be > 0");
        }
        if (perShardQueueCapacity <= 0) {
            throw new IllegalArgumentException("perShardQueueCapacity must be > 0");
        }
        this.numShards = numShards;
        this.baselineSampleRate = baselineSampleRate;
        this.verifier = new InvariantVerifier(corpus);
        this.shards = new ShardWorker[numShards];
        this.threads = new Thread[numShards];

        for (int i = 0; i < numShards; i++) {
            ShardWorker worker = new ShardWorker(i, perShardQueueCapacity, 4096);
            shards[i] = worker;
            Thread t = new Thread(worker, "audit-shard-" + i);
            t.start();
            threads[i] = t;
        }
    }

    public int numShards() {
        return numShards;
    }

    public double baselineSampleRate() {
        return baselineSampleRate;
    }

    /**
     * Submits an event with blocking backpressure (zero silent drops).
     */
    public CompletableFuture<AuditVerdict> submit(CallTurnEvent event) {
        if (closed.get()) {
            rejectedEvents.increment();
            CompletableFuture<AuditVerdict> failed = new CompletableFuture<>();
            failed.completeExceptionally(new IllegalStateException("Audit engine is closed"));
            return failed;
        }
        int shardIdx = shardFor(event.callId());
        CompletableFuture<AuditVerdict> future = new CompletableFuture<>();
        try {
            shards[shardIdx].queue.put(new WorkEnvelope(event, future, false));
            acceptedEvents.increment();
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            rejectedEvents.increment();
            future.completeExceptionally(ie);
        }
        return future;
    }

    /**
     * Non-blocking submission returning a failed future if the shard queue is saturated (fail-closed).
     */
    public CompletableFuture<AuditVerdict> trySubmit(CallTurnEvent event) {
        if (closed.get()) {
            rejectedEvents.increment();
            CompletableFuture<AuditVerdict> failed = new CompletableFuture<>();
            failed.completeExceptionally(new IllegalStateException("Audit engine is closed"));
            return failed;
        }
        int shardIdx = shardFor(event.callId());
        CompletableFuture<AuditVerdict> future = new CompletableFuture<>();
        boolean accepted = shards[shardIdx].queue.offer(new WorkEnvelope(event, future, false));
        if (!accepted) {
            rejectedEvents.increment();
            future.completeExceptionally(new IllegalStateException("Backpressure: shard-" + shardIdx + " queue full"));
            return future;
        }
        acceptedEvents.increment();
        return future;
    }

    /**
     * Synchronous helper evaluating a single turn directly through the sharded pipeline.
     */
    public AuditVerdict submitAndWait(CallTurnEvent event, long timeoutMillis) throws Exception {
        return submit(event).get(timeoutMillis, TimeUnit.MILLISECONDS);
    }

    /**
     * Drains all queued events, stops shard threads cleanly, and returns aggregated metrics.
     */
    public EngineMetricsSnapshot drainAndSnapshot() throws InterruptedException {
        if (closed.compareAndSet(false, true)) {
            for (ShardWorker shard : shards) {
                shard.queue.put(new WorkEnvelope(null, null, true));
            }
            for (Thread t : threads) {
                t.join();
            }
        }

        LatencyHistogram merged = new LatencyHistogram();
        EnumMap<InvariantId, Long> totalByInvariant = new EnumMap<>(InvariantId.class);
        for (InvariantId id : InvariantId.values()) {
            totalByInvariant.put(id, 0L);
        }

        long totalCalls = 0L;
        long totalBreachedCalls = 0L;
        long totalDuplicates = 0L;
        long totalDeepSampled = 0L;
        List<CallAuditSummary> sampleBreaches = new ArrayList<>();

        for (ShardWorker shard : shards) {
            merged.mergeFrom(shard.histogram);
            totalCalls += shard.completedCalls;
            totalBreachedCalls += shard.breachedCalls;
            totalDuplicates += shard.duplicateTurns;
            totalDeepSampled += shard.deepSampledTurns;
            for (Map.Entry<InvariantId, Long> e : shard.invariantCounts.entrySet()) {
                totalByInvariant.merge(e.getKey(), e.getValue(), Long::sum);
            }
            // Include any non-terminal sessions that remained active
            for (CallAuditSession leftover : shard.activeSessions.values()) {
                totalCalls++;
                boolean passed = leftover.violations().isEmpty();
                if (!passed) {
                    totalBreachedCalls++;
                }
                if (sampleBreaches.size() < 50 && !passed) {
                    sampleBreaches.add(new CallAuditSummary(
                            leftover.callId(),
                            leftover.totalTurns(),
                            false,
                            leftover.maxSeverity(),
                            leftover.phase() == CallPhase.INIT ? CallPhase.CLOSED : leftover.phase(),
                            leftover.violations(),
                            leftover.totalLatencyNanos()
                    ));
                }
            }
            for (CallAuditSummary s : shard.sampleBreaches) {
                if (sampleBreaches.size() < 50) {
                    sampleBreaches.add(s);
                }
            }
        }

        return new EngineMetricsSnapshot(
                acceptedEvents.sum(),
                completedEvents.sum(),
                totalDuplicates,
                rejectedEvents.sum(),
                totalCalls,
                totalBreachedCalls,
                totalDeepSampled,
                merged.meanMicros(),
                merged.percentileMicros(50.0),
                merged.percentileMicros(95.0),
                merged.percentileMicros(99.0),
                merged.percentileMicros(99.9),
                merged.maxMicros(),
                totalByInvariant,
                sampleBreaches
        );
    }

    public int shardFor(String callId) {
        return (callId.hashCode() & 0x7fffffff) % numShards;
    }

    @Override
    public void close() {
        try {
            drainAndSnapshot();
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            for (Thread t : threads) {
                t.interrupt();
            }
        }
    }
}
