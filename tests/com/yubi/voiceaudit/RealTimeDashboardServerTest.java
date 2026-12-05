package com.yubi.voiceaudit;

import com.yubi.voiceaudit.ui.AuditDashboardServer;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RealTimeDashboardServerTest {

    @Test
    void streamsRealTimeAuditVerdictsAndMetricsOverHttpAndSse() throws Exception {
        try (AuditDashboardServer server = new AuditDashboardServer(0, 2, null)) {
            server.start();
            int port = server.port();
            String baseUrl = "http://127.0.0.1:" + port;
            HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

            // 1. UI HTML page loads cleanly
            HttpResponse<String> htmlResp = client.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/")).GET().build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(200, htmlResp.statusCode());
            assertTrue(htmlResp.body().contains("EventSource('/api/events')"));

            // 2. Open live SSE subscription stream
            HttpResponse<InputStream> sseResp = client.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/api/events")).GET().build(),
                    HttpResponse.BodyHandlers.ofInputStream()
            );
            assertEquals(200, sseResp.statusCode());

            // 3. Submit a live violating turn via POST /api/audit
            String violatingJson = """
                    {
                      "eventId": "rt-ev-1",
                      "callId": "rt-call-1",
                      "sequenceNumber": 0,
                      "timestamp": "2026-12-05T06:00:00Z",
                      "role": "AGENT",
                      "utterance": "We have a special loan offer if you pay today!",
                      "toolCalls": [],
                      "isTerminal": true,
                      "policyContext": null
                    }
                    """;
            HttpResponse<String> auditResp = client.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/api/audit"))
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(violatingJson))
                            .build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(200, auditResp.statusCode());
            assertTrue(auditResp.body().contains("\"passed\" : false") || auditResp.body().contains("\"passed\":false"));
            assertTrue(auditResp.body().contains("INV_01_DISCLOSURE_BEFORE_PITCH"));

            // 4. Verify SSE stream actually pushed both initial metrics and the live breach event
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(sseResp.body(), StandardCharsets.UTF_8))) {
                StringBuilder collected = new StringBuilder();
                long deadline = System.currentTimeMillis() + 3000;
                while (System.currentTimeMillis() < deadline) {
                    String line = reader.readLine();
                    if (line == null) {
                        break;
                    }
                    collected.append(line).append('\n');
                    if (collected.toString().contains("event: breach") && collected.toString().contains("rt-call-1")) {
                        break;
                    }
                }
                String sseText = collected.toString();
                assertTrue(sseText.contains("event: metrics"), "Expected SSE metrics event");
                assertTrue(sseText.contains("event: breach"), "Expected SSE breach event");
                assertTrue(sseText.contains("rt-call-1"), "Expected callId in SSE breach payload");
            }

            // 5. Verify live metrics endpoint reflects the audited call
            HttpResponse<String> metricsResp = client.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/api/metrics")).GET().build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(200, metricsResp.statusCode());
            assertTrue(metricsResp.body().contains("\"totalCallsCompleted\" : 1")
                    || metricsResp.body().contains("\"totalCallsCompleted\":1"));
        }
    }
}
