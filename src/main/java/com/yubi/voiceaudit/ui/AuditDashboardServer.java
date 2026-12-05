package com.yubi.voiceaudit.ui;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.yubi.voiceaudit.model.AuditVerdict;
import com.yubi.voiceaudit.model.CallTurnEvent;
import com.yubi.voiceaudit.report.ReportGenerator;
import com.yubi.voiceaudit.sim.BenchmarkRunner;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Real-time embedded HTTP + Server-Sent Events (SSE) application server.
 */
public final class AuditDashboardServer implements AutoCloseable {

    private static final ObjectMapper MAPPER = new ObjectMapper().registerModule(new JavaTimeModule());

    private final HttpServer server;
    private final LiveAuditHub hub;
    private final BenchmarkRunner.BenchmarkReport batchReport;

    public AuditDashboardServer(int port, int shards, BenchmarkRunner.BenchmarkReport batchReport) throws IOException {
        this.batchReport = batchReport;
        this.hub = new LiveAuditHub(shards);
        this.server = HttpServer.create(new InetSocketAddress(port), 0);
        this.server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());

        this.server.createContext("/", this::handleRoot);
        this.server.createContext("/api/events", this::handleSseEvents);
        this.server.createContext("/api/metrics", this::handleMetrics);
        this.server.createContext("/api/summary", this::handleSummary);
        this.server.createContext("/api/audit", this::handleLiveAudit);
        this.server.createContext("/api/stream/start", this::handleStreamStart);
        this.server.createContext("/api/stream/stop", this::handleStreamStop);
        this.server.createContext("/api/stream/burst", this::handleStreamBurst);
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public LiveAuditHub hub() {
        return hub;
    }

    public void start() {
        server.start();
    }

    public void startWithLiveStream(int callsPerSec, double breachRate) {
        server.start();
        hub.startStream(callsPerSec, breachRate);
    }

    private void handleRoot(HttpExchange ex) throws IOException {
        byte[] bytes = LiveDashboardHtml.render().getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
        ex.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private void handleSseEvents(HttpExchange ex) throws IOException {
        ex.getResponseHeaders().set("Content-Type", "text/event-stream; charset=utf-8");
        ex.getResponseHeaders().set("Cache-Control", "no-cache");
        ex.getResponseHeaders().set("Connection", "keep-alive");
        ex.sendResponseHeaders(200, 0);

        ArrayBlockingQueue<String> queue = hub.subscribeSse();
        try (OutputStream os = ex.getResponseBody()) {
            while (!Thread.currentThread().isInterrupted()) {
                String msg = queue.poll(5, TimeUnit.SECONDS);
                if (msg == null) {
                    os.write(": keepalive\n\n".getBytes(StandardCharsets.UTF_8));
                } else {
                    os.write(msg.getBytes(StandardCharsets.UTF_8));
                }
                os.flush();
            }
        } catch (IOException | InterruptedException ignored) {
            if (ignored instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
        } finally {
            hub.unsubscribeSse(queue);
        }
    }

    private void handleMetrics(HttpExchange ex) throws IOException {
        byte[] bytes = ReportGenerator.toJson(hub.snapshot()).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private void handleSummary(HttpExchange ex) throws IOException {
        Object payload = batchReport != null ? batchReport : hub.snapshot();
        byte[] bytes = ReportGenerator.toJson(payload).getBytes(StandardCharsets.UTF_8);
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
            AuditVerdict verdict = hub.submitTurn(event);
            byte[] bytes = ReportGenerator.toJson(verdict).getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            ex.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(bytes);
            }
        } catch (Exception e) {
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage().replace("\"", "'");
            byte[] err = ("{\"error\":\"" + msg + "\"}").getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            ex.sendResponseHeaders(400, err.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(err);
            }
        }
    }

    private void handleStreamStart(HttpExchange ex) throws IOException {
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            ex.sendResponseHeaders(405, -1);
            return;
        }
        Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
        int rate = Integer.parseInt(q.getOrDefault("callsPerSec", "60"));
        double breach = Double.parseDouble(q.getOrDefault("breachRate", "0.04"));
        hub.startStream(rate, breach);
        respondJson(ex, "{\"streamingActive\":true,\"callsPerSec\":" + rate + ",\"breachRate\":" + breach + "}");
    }

    private void handleStreamStop(HttpExchange ex) throws IOException {
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            ex.sendResponseHeaders(405, -1);
            return;
        }
        hub.stopStream();
        respondJson(ex, "{\"streamingActive\":false}");
    }

    private void handleStreamBurst(HttpExchange ex) throws IOException {
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            ex.sendResponseHeaders(405, -1);
            return;
        }
        Map<String, String> q = parseQuery(ex.getRequestURI().getRawQuery());
        int calls = Integer.parseInt(q.getOrDefault("calls", "500"));
        double breach = Double.parseDouble(q.getOrDefault("breachRate", "0.06"));
        hub.injectBurst(calls, breach);
        respondJson(ex, "{\"burstQueued\":" + calls + "}");
    }

    private static void respondJson(HttpExchange ex, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static Map<String, String> parseQuery(String raw) {
        Map<String, String> map = new HashMap<>();
        if (raw == null || raw.isBlank()) {
            return map;
        }
        for (String pair : raw.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                map.put(pair.substring(0, eq), pair.substring(eq + 1));
            }
        }
        return map;
    }

    @Override
    public void close() {
        server.stop(1);
        hub.close();
    }
}
