package com.yubi.voiceaudit.engine;

import java.util.Arrays;

/**
 * Fixed-memory latency recorder storing microsecond-bucketed counts (0..1,000,000 us)
 * plus overflow tracking for deterministic percentile calculation (p50, p95, p99, p99.9).
 */
public final class LatencyHistogram {

    private static final int MAX_TRACKED_MICROS = 100_000; // 100ms at 1us resolution
    private final long[] buckets = new long[MAX_TRACKED_MICROS + 1];
    private long overflowCount = 0L;
    private long totalCount = 0L;
    private long sumNanos = 0L;
    private long maxNanos = 0L;

    public void recordNanos(long nanos) {
        if (nanos < 0) {
            nanos = 0;
        }
        totalCount++;
        sumNanos += nanos;
        if (nanos > maxNanos) {
            maxNanos = nanos;
        }
        long micros = nanos / 1_000L;
        if (micros <= MAX_TRACKED_MICROS) {
            buckets[(int) micros]++;
        } else {
            overflowCount++;
        }
    }

    public void mergeFrom(LatencyHistogram other) {
        for (int i = 0; i < buckets.length; i++) {
            this.buckets[i] += other.buckets[i];
        }
        this.overflowCount += other.overflowCount;
        this.totalCount += other.totalCount;
        this.sumNanos += other.sumNanos;
        if (other.maxNanos > this.maxNanos) {
            this.maxNanos = other.maxNanos;
        }
    }

    public long totalCount() {
        return totalCount;
    }

    public double meanMicros() {
        return totalCount == 0 ? 0.0 : (sumNanos / (double) totalCount) / 1_000.0;
    }

    public double maxMicros() {
        return maxNanos / 1_000.0;
    }

    public long percentileMicros(double percentile) {
        if (totalCount == 0) {
            return 0L;
        }
        long targetRank = (long) Math.ceil((percentile / 100.0) * totalCount);
        targetRank = Math.max(1L, Math.min(totalCount, targetRank));
        long cumulative = 0L;
        for (int us = 0; us < buckets.length; us++) {
            cumulative += buckets[us];
            if (cumulative >= targetRank) {
                return us;
            }
        }
        return MAX_TRACKED_MICROS;
    }

    public void reset() {
        Arrays.fill(buckets, 0L);
        overflowCount = 0L;
        totalCount = 0L;
        sumNanos = 0L;
        maxNanos = 0L;
    }
}
