package com.yubi.voiceaudit.ui;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.yubi.voiceaudit.engine.ShardedAuditEngine;
import com.yubi.voiceaudit.model.AuditVerdict;
import com.yubi.voiceaudit.model.CallTurnEvent;
import com.yubi.voiceaudit.report.ReportGenerator;
import com.yubi.voiceaudit.sim.BenchmarkRunner;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;

/**
 * Lightweight embedded HTTP dashboard & live turn-auditing endpoint using JDK HttpServer.
 */
public final class AuditDashboardServer implements AutoCloseable {

    private static final ObjectMapper MAPPER = new ObjectMapper().registerModule(new JavaTimeModule());

    private final HttpServer server;
    private final ShardedAuditEngine liveEngine;
    private final BenchmarkRunner.BenchmarkReport report;

    public AuditDashboardServer(int port, int shards, BenchmarkRunner.BenchmarkReport report) throws IOException {
        this.report = report;
        this.liveEngine = new ShardedAuditEngine(shards, 4096);
        this.server = HttpServer.create(new InetSocketAddress(port), 0);
        this.server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());

        this.server.createContext("/", this::handleRoot);
        this.server.createContext("/api/summary", this::handleSummary);
        this.server.createContext("/api/audit", this::handleLiveAudit);
    }

    public void start() {
        server.start();
    }

    private void handleRoot(HttpExchange ex) throws IOException {
        byte[] bytes = ReportGenerator.renderHtml(report).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
        ex.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private void handleSummary(HttpExchange ex) throws IOException {
        byte[] bytes = ReportGenerator.toJson(report).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private void handleLiveAudit(HttpExchange ex) throws IOException {
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            ex.sendResponseHeaders(405, -1);
            return;
        }
        try (InputStream is = ex.getRequestBody()) {
            CallTurnEvent event = MAPPER.readValue(is, CallTurnEvent.class);
            AuditVerdict verdict = liveEngine.submitAndWait(event, 5000);
            byte[] bytes = ReportGenerator.toJson(verdict).getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            ex.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(bytes);
            }
        } catch (Exception e) {
            byte[] err = ("{\"error\":\"" + e.getMessage().replace("\"", "'") + "\"}").getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            ex.sendResponseHeaders(400, err.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(err);
            }
        }
    }

    @Override
    public void close() {
        server.stop(1);
        liveEngine.close();
    }
}
