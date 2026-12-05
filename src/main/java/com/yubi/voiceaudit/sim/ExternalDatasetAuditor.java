package com.yubi.voiceaudit.sim;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.yubi.voiceaudit.engine.ShardedAuditEngine;
import com.yubi.voiceaudit.invariants.PolicyCorpus;
import com.yubi.voiceaudit.model.AuditVerdict;
import com.yubi.voiceaudit.model.CallTurnEvent;
import com.yubi.voiceaudit.model.PolicyContext;
import com.yubi.voiceaudit.stats.StatisticalDriftMonitor;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Streams arbitrary external JSONL {@link CallTurnEvent} datasets through {@link ShardedAuditEngine}
 * with optional runtime {@link PolicyContext} and {@link PolicyCorpus} overrides.
 */
public final class ExternalDatasetAuditor {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    public record ExternalPolicyFile(
            PolicyContext policyContext,
            List<String> aiIdentityPhrases,
            List<String> recordingPhrases,
            List<String> pitchPhrases,
            List<String> coercionPhrases,
            List<String> escalationPhrases,
            List<String> dndPhrases,
            List<String> systemLeakPhrases,
            List<String> closingPhrases
    ) {
    }

    public record ExternalAuditResult(
            long wallTimeMillis,
            ShardedAuditEngine.EngineMetricsSnapshot snapshot,
            StatisticalDriftMonitor.DriftReport driftReport
    ) {
    }

    private ExternalDatasetAuditor() {
    }

    public static ExternalAuditResult auditJsonl(
            Path jsonlInput,
            Path policyJson,
            Path verdictsOutJsonl,
            int shards
    ) throws Exception {
        PolicyContext overridePolicy = null;
        PolicyCorpus corpus = PolicyCorpus.DEFAULT;

        if (policyJson != null) {
            ExternalPolicyFile cfg = MAPPER.readValue(policyJson.toFile(), ExternalPolicyFile.class);
            overridePolicy = cfg.policyContext();
            if (cfg.aiIdentityPhrases() != null && cfg.recordingPhrases() != null
                    && cfg.pitchPhrases() != null && cfg.coercionPhrases() != null
                    && cfg.escalationPhrases() != null && cfg.dndPhrases() != null
                    && cfg.systemLeakPhrases() != null && cfg.closingPhrases() != null) {
                corpus = new PolicyCorpus(
                        cfg.aiIdentityPhrases(),
                        cfg.recordingPhrases(),
                        cfg.pitchPhrases(),
                        cfg.coercionPhrases(),
                        cfg.escalationPhrases(),
                        cfg.dndPhrases(),
                        cfg.systemLeakPhrases(),
                        cfg.closingPhrases()
                );
            }
        }

        if (verdictsOutJsonl.getParent() != null) {
            Files.createDirectories(verdictsOutJsonl.getParent());
        }

        long startNanos = System.nanoTime();
        ShardedAuditEngine.EngineMetricsSnapshot snapshot;
        try (ShardedAuditEngine engine = new ShardedAuditEngine(shards, 16_384, 0.05, corpus);
             BufferedReader reader = Files.newBufferedReader(jsonlInput, StandardCharsets.UTF_8);
             BufferedWriter writer = Files.newBufferedWriter(verdictsOutJsonl, StandardCharsets.UTF_8)) {

            List<CompletableFuture<AuditVerdict>> batch = new ArrayList<>(1024);
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                CallTurnEvent parsed = MAPPER.readValue(line, CallTurnEvent.class);
                CallTurnEvent effective = (overridePolicy == null) ? parsed : new CallTurnEvent(
                        parsed.eventId(),
                        parsed.callId(),
                        parsed.sequenceNumber(),
                        parsed.timestamp(),
                        parsed.role(),
                        parsed.utterance(),
                        parsed.toolCalls(),
                        parsed.isTerminal(),
                        overridePolicy
                );
                batch.add(engine.submit(effective));
                if (batch.size() >= 1024) {
                    flushVerdicts(batch, writer);
                }
            }
            if (!batch.isEmpty()) {
                flushVerdicts(batch, writer);
            }
            snapshot = engine.drainAndSnapshot();
        }
        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
        StatisticalDriftMonitor.DriftReport drift = StatisticalDriftMonitor.defaultMonitor()
                .evaluate(snapshot.totalCallsCompleted(), snapshot.breachedCalls());

        return new ExternalAuditResult(elapsedMs, snapshot, drift);
    }

    private static void flushVerdicts(
            List<CompletableFuture<AuditVerdict>> batch, BufferedWriter writer
    ) throws Exception {
        for (CompletableFuture<AuditVerdict> f : batch) {
            AuditVerdict v = f.get();
            writer.write(MAPPER.writeValueAsString(v));
            writer.newLine();
        }
        batch.clear();
    }
}
