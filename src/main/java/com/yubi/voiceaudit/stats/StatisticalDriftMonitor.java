package com.yubi.voiceaudit.stats;

/**
 * Statistical safety monitor implementing Wilson-score confidence intervals,
 * Hoeffding upper safety bounds, and Wald's Sequential Probability Ratio Test (SPRT)
 * to detect policy drift across 100k+ daily voice calls.
 */
public final class StatisticalDriftMonitor {

    public enum DriftDecision {
        SAFE_CONTINUE,
        INCONCLUSIVE_MONITORING,
        DRIFT_ALERT_CIRCUIT_BREAK
    }

    public record DriftReport(
            long totalCalls,
            long breachedCalls,
            double empiricalBreachRate,
            double wilson95Lower,
            double wilson95Upper,
            double hoeffding99Upper,
            double sprtLogLikelihoodRatio,
            DriftDecision decision
    ) {
    }

    private final double p0Acceptable;
    private final double p1Unsafe;
    private final double upperThresholdA;
    private final double lowerThresholdB;

    public StatisticalDriftMonitor(double p0Acceptable, double p1Unsafe, double alpha, double beta) {
        if (p0Acceptable <= 0 || p0Acceptable >= p1Unsafe || p1Unsafe >= 1) {
            throw new IllegalArgumentException("Require 0 < p0Acceptable < p1Unsafe < 1");
        }
        this.p0Acceptable = p0Acceptable;
        this.p1Unsafe = p1Unsafe;
        this.upperThresholdA = Math.log((1.0 - beta) / alpha);
        this.lowerThresholdB = Math.log(beta / (1.0 - alpha));
    }

    public static StatisticalDriftMonitor defaultMonitor() {
        // Null: <= 0.5% breach rate; Alternative: >= 1.5% unsafe breach rate; alpha=0.01, beta=0.01
        return new StatisticalDriftMonitor(0.005, 0.015, 0.01, 0.01);
    }

    public DriftReport evaluate(long totalCalls, long breachedCalls) {
        if (totalCalls <= 0) {
            return new DriftReport(0, 0, 0.0, 0.0, 0.0, 1.0, 0.0, DriftDecision.INCONCLUSIVE_MONITORING);
        }
        double n = totalCalls;
        double k = breachedCalls;
        double pHat = k / n;

        // Wilson score 95% CI (z = 1.959964)
        double z = 1.959964;
        double z2 = z * z;
        double denom = 1.0 + z2 / n;
        double center = (pHat + z2 / (2.0 * n)) / denom;
        double halfWidth = (z * Math.sqrt((pHat * (1.0 - pHat) + z2 / (4.0 * n)) / n)) / denom;
        double wilsonLow = Math.max(0.0, center - halfWidth);
        double wilsonHigh = Math.min(1.0, center + halfWidth);

        // Hoeffding 99% upper bound (alpha = 0.01)
        double hoeffdingHigh = Math.min(1.0, pHat + Math.sqrt(Math.log(1.0 / 0.01) / (2.0 * n)));

        // Wald SPRT log-likelihood ratio: k*ln(p1/p0) + (n-k)*ln((1-p1)/(1-p0))
        double llr = k * Math.log(p1Unsafe / p0Acceptable)
                + (n - k) * Math.log((1.0 - p1Unsafe) / (1.0 - p0Acceptable));

        DriftDecision decision;
        if (llr >= upperThresholdA) {
            decision = DriftDecision.DRIFT_ALERT_CIRCUIT_BREAK;
        } else if (llr <= lowerThresholdB) {
            decision = DriftDecision.SAFE_CONTINUE;
        } else {
            decision = DriftDecision.INCONCLUSIVE_MONITORING;
        }

        return new DriftReport(totalCalls, breachedCalls, pHat, wilsonLow, wilsonHigh, hoeffdingHigh, llr, decision);
    }
}
