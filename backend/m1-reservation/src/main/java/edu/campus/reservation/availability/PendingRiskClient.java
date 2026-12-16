package edu.campus.reservation.availability;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.campus.reservation.application.M1ApiException;
import edu.campus.reservation.notification.ServiceEndpoint;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;

@Component
public class PendingRiskClient {
    private static final Logger log = LoggerFactory.getLogger(PendingRiskClient.class);
    private static final int MIN_TIMEOUT_MS = 100;
    private static final int MAX_TIMEOUT_MS = 10_000;
    public record Window(UUID applicationId, String roomCode, OffsetDateTime startsAt,
        OffsetDateTime endsAt, String status) {}
    private record Result(List<Window> items) {}

    private final ObjectMapper json;
    private final URI endpoint;
    private final String token;
    private final HttpClient http;
    private final Duration requestTimeout;

    public PendingRiskClient(ObjectMapper json,
        @Value("${m1.m2-risk.url:${M1_M2_RISK_URL:http://127.0.0.1:8080/api/v1/internal/m2/booking-risks}}") String endpoint,
        @Value("${m1.m2-risk.token:${M1_M2_RISK_TOKEN:}}") String token,
        @Value("${m1.m2-risk.connect-timeout-ms:2000}") int connectTimeoutMs,
        @Value("${m1.m2-risk.request-timeout-ms:3000}") int requestTimeoutMs) {
        if (connectTimeoutMs < MIN_TIMEOUT_MS || connectTimeoutMs > MAX_TIMEOUT_MS
            || requestTimeoutMs < MIN_TIMEOUT_MS || requestTimeoutMs > MAX_TIMEOUT_MS) {
            throw new IllegalArgumentException("M1 M2 risk timeouts must be between " + MIN_TIMEOUT_MS
                + " and " + MAX_TIMEOUT_MS + " ms");
        }
        this.json = json;
        this.endpoint = ServiceEndpoint.parse(endpoint);
        this.token = token;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofMillis(connectTimeoutMs)).build();
        this.requestTimeout = Duration.ofMillis(requestTimeoutMs);
    }

    public List<Window> lookup(List<String> roomCodes, OffsetDateTime startsAt, OffsetDateTime endsAt) {
        if (roomCodes.isEmpty()) return List.of();
        if (endpoint == null || token.isBlank()) throw unavailable();
        try {
            var builder = UriComponentsBuilder.fromUri(endpoint);
            for (int i = 0; i < roomCodes.size(); i++) builder.queryParam("roomCodes", "{room" + i + "}");
            var values = new java.util.HashMap<String, Object>();
            for (int i = 0; i < roomCodes.size(); i++) values.put("room" + i, roomCodes.get(i));
            values.put("start", startsAt.toString());
            values.put("end", endsAt.toString());
            URI uri = builder.queryParam("startsAt", "{start}").queryParam("endsAt", "{end}")
                .encode().buildAndExpand(values).toUri();
            HttpRequest request = HttpRequest.newBuilder(uri).timeout(requestTimeout)
                .header("Authorization", "Bearer " + token).GET().build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                log.warn("M2 risk lookup returned HTTP {}; booking risk treated as unverified",
                    response.statusCode());
                throw unavailable();
            }
            Result result = json.readValue(response.body(), Result.class);
            if (result == null || result.items() == null || result.items().stream().anyMatch(window ->
                window == null || window.applicationId() == null || !roomCodes.contains(window.roomCode())
                    || window.startsAt() == null || window.endsAt() == null
                    || !window.endsAt().isAfter(window.startsAt())
                    || !window.startsAt().isBefore(endsAt) || !window.endsAt().isAfter(startsAt)
                    || window.status() == null
                    || !Set.of("PENDING_REVIEW", "APPROVED_AWAITING_RESOURCE_CONFIRMATION").contains(window.status()))) {
                log.warn("M2 risk response failed validation; booking risk treated as unverified");
                throw unavailable();
            }
            return List.copyOf(result.items());
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            log.warn("M2 risk lookup interrupted; booking risk treated as unverified");
            throw unavailable();
        } catch (IOException | IllegalArgumentException failure) {
            log.warn("M2 risk lookup failed; errorType={}; booking risk treated as unverified",
                failure.getClass().getSimpleName());
            throw unavailable();
        }
    }

    private M1ApiException unavailable() {
        return new M1ApiException(503, "M2_RISK_UNAVAILABLE", "暂时无法确认整教室申请情况，请稍后重试");
    }
}
