package edu.campus.maintenance.integration;

import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.UUID;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class M1ResourceClient {
    public record Command(UUID orderId, long sourceVersion, String roomCode, String state, OffsetDateTime startsAt, String reason) {}
    private record Payload(String roomCode, String state, OffsetDateTime startsAt, OffsetDateTime endsAt, String reason, long sourceVersion) {}
    public static class Failure extends RuntimeException {
        private final String code;
        private final boolean retryable;
        public Failure(String code, boolean retryable) { super(code); this.code = code; this.retryable = retryable; }
        public String code() { return code; }
        public boolean retryable() { return retryable; }
    }
    private final URI base;
    private final String token;
    private final Duration timeout;
    private final HttpClient http;
    private final ObjectMapper json;
    public M1ResourceClient(@Value("${m3.m1-url}") String url, @Value("${m3.m1-token:}") String token,
        @Value("${m3.http-timeout:3s}") Duration timeout, ObjectMapper json) {
        this.base = HttpEndpoint.origin(url); this.token = token; this.timeout = timeout;
        this.http = HttpEndpoint.client(timeout); this.json = json;
    }
    public void apply(Command command) {
        if (token.isBlank()) throw new Failure("M1_NOT_CONFIGURED", false);
        try {
            URI uri = base.resolve("/api/v1/m1/internal/occupancy-blocks/M3/" + command.orderId());
            var payload = new Payload(command.roomCode(), command.state(), command.startsAt(), null, command.reason(), command.sourceVersion());
            var request = HttpRequest.newBuilder(uri).timeout(timeout).header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json").header("Accept", "application/json")
                .header("Idempotency-Key", "M3:" + command.orderId() + ":" + command.sourceVersion())
                .PUT(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload))).build();
            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200)
                throw new Failure("M1_HTTP_" + response.statusCode(), response.statusCode() >= 500 || response.statusCode() == 429 || response.statusCode() == 408);
            var receipt = json.readTree(response.body());
            if (receipt == null || !"M3".equals(receipt.path("source").asText())
                || !command.orderId().toString().equals(receipt.path("sourceId").asText())
                || !receipt.path("sourceVersion").isIntegralNumber() || receipt.path("sourceVersion").asLong() != command.sourceVersion()
                || !command.roomCode().equals(receipt.path("roomCode").asText()) || !command.state().equals(receipt.path("state").asText())
                || !receipt.has("endsAt") || !receipt.path("endsAt").isNull()
                || !OffsetDateTime.parse(receipt.path("startsAt").asText()).toInstant().equals(command.startsAt().toInstant()))
                throw new Failure("M1_INVALID_RECEIPT", true);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); throw new Failure("M1_INTERRUPTED", true);
        } catch (java.time.DateTimeException e) { throw new Failure("M1_INVALID_RECEIPT", true);
        } catch (IOException | IllegalArgumentException e) { throw new Failure("M1_UNAVAILABLE", true); }
    }
}
