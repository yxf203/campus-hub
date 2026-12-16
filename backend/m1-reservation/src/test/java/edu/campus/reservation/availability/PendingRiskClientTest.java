package edu.campus.reservation.availability;

import static org.junit.jupiter.api.Assertions.*;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.List;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import edu.campus.reservation.application.M1ApiException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class PendingRiskClientTest {
    private HttpServer server;

    @AfterEach
    void stop() {
        if (server != null) server.stop(0);
    }

    @Test
    void readsOnlyTheReportedWindowsFromTheAuthenticatedService() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/risk", request -> {
            assertEquals("Bearer test-m2-risk-secret", request.getRequestHeaders().getFirst("Authorization"));
            byte[] body = """
                {"items":[{"applicationId":"a4a71f1e-79c5-48a7-9cc0-c37fef109916","roomCode":"JA101",
                "startsAt":"2030-01-02T14:00:00+08:00","endsAt":"2030-01-02T15:00:00+08:00","status":"PENDING_REVIEW"}]}
                """.getBytes(StandardCharsets.UTF_8);
            request.sendResponseHeaders(200, body.length);
            request.getResponseBody().write(body);
            request.close();
        });
        server.start();
        var client = new PendingRiskClient(new ObjectMapper().findAndRegisterModules(),
            "http://127.0.0.1:" + server.getAddress().getPort() + "/risk", "test-m2-risk-secret", 2000, 3000);
        var windows = client.lookup(List.of("JA101"), OffsetDateTime.parse("2030-01-02T13:00:00+08:00"),
            OffsetDateTime.parse("2030-01-02T15:00:00+08:00"));
        assertEquals(1, windows.size());
        assertEquals("JA101", windows.getFirst().roomCode());
        assertEquals("PENDING_REVIEW", windows.getFirst().status());
    }

    @Test
    void missingConfigurationOrUnavailableServiceDoesNotMeanNoRisk() {
        var client = new PendingRiskClient(new ObjectMapper().findAndRegisterModules(), "", "", 2000, 3000);
        M1ApiException failure = assertThrows(M1ApiException.class, () -> client.lookup(List.of("JA101"),
            OffsetDateTime.parse("2030-01-02T13:00:00+08:00"), OffsetDateTime.parse("2030-01-02T15:00:00+08:00")));
        assertEquals(503, failure.status());
    }

    @Test
    void unexpectedStatusOrInvalidPayloadIsTreatedAsUnavailable() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/error", request -> {
            request.sendResponseHeaders(502, -1);
            request.close();
        });
        server.createContext("/invalid", request -> {
            byte[] body = """
                {"items":[{"applicationId":"a4a71f1e-79c5-48a7-9cc0-c37fef109916","roomCode":"JA101",
                "startsAt":"2030-01-02T14:00:00+08:00","endsAt":"2030-01-02T15:00:00+08:00","status":"UNKNOWN"}]}
                """.getBytes(StandardCharsets.UTF_8);
            request.sendResponseHeaders(200, body.length);
            request.getResponseBody().write(body);
            request.close();
        });
        server.start();
        var base = "http://127.0.0.1:" + server.getAddress().getPort();
        for (String path : List.of("/error", "/invalid")) {
            var client = new PendingRiskClient(new ObjectMapper().findAndRegisterModules(), base + path,
                "test-m2-risk-secret", 2000, 3000);
            M1ApiException failure = assertThrows(M1ApiException.class, () -> client.lookup(List.of("JA101"),
                OffsetDateTime.parse("2030-01-02T13:00:00+08:00"), OffsetDateTime.parse("2030-01-02T15:00:00+08:00")));
            assertEquals(503, failure.status());
            assertEquals("M2_RISK_UNAVAILABLE", failure.code());
        }
    }

    @Test
    void rejectsTimeoutsOutsideTheOperationalRange() {
        var json = new ObjectMapper().findAndRegisterModules();
        assertThrows(IllegalArgumentException.class, () -> new PendingRiskClient(json, "", "", 99, 3000));
        assertThrows(IllegalArgumentException.class, () -> new PendingRiskClient(json, "", "", 2000, 10001));
    }
}
