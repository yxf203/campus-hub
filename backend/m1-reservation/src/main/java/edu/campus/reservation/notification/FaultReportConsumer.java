package edu.campus.reservation.notification;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;

/** Polls only M3's documented, source-authenticated report-event feed. */
@Service
public class FaultReportConsumer {
    private static final Logger log = LoggerFactory.getLogger(FaultReportConsumer.class);
    private static final int LIMIT = 50;
    public record Report(String eventId, String roomCode, String faultSummary, OffsetDateTime occurredAt) {}
    public record Page(List<Report> events, Long nextCursor) {}
    private final JdbcTemplate db;
    private final FaultReportProcessor processor;
    private final ObjectMapper json;
    private final URI endpoint;
    private final String token;
    private final HttpClient http;

    public FaultReportConsumer(JdbcTemplate db, FaultReportProcessor processor, ObjectMapper json,
        @Value("${m1.faults.events-url:}") String endpoint,
        @Value("${m1.faults.token:}") String token) {
        this.db = db;
        this.processor = processor;
        this.json = json;
        this.endpoint = ServiceEndpoint.parse(endpoint);
        this.token = token == null ? "" : token.strip();
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    }

    public void poll() {
        if (endpoint == null || token.isEmpty()) return;
        try {
            long after = db.queryForObject("SELECT last_cursor FROM m1_fault_report_cursor WHERE singleton", Long.class);
            HttpRequest request = HttpRequest.newBuilder(URI.create(endpoint + "?after=" + after + "&limit=" + LIMIT))
                .timeout(Duration.ofSeconds(4)).header("Authorization", "Bearer " + token).GET().build();
            var response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() != 200) {
                log.warn("M3 fault feed returned HTTP {}; cursor unchanged", response.statusCode());
                return;
            }
            if (response.body().length > 512_000) throw new IOException("M3 page exceeds limit");
            Page page = json.readValue(response.body(), Page.class);
            validate(page, after);
            if (!page.events().isEmpty()) processor.apply(after, page);
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException failure) {
            log.warn("M3 fault feed deferred; cursor unchanged; errorType={}", failure.getClass().getSimpleName());
        }
    }

    private static void validate(Page page, long after) throws IOException {
        if (page == null || page.events() == null || page.nextCursor() == null || page.events().size() > LIMIT)
            throw new IOException("Invalid M3 page");
        long last = after;
        for (Report event : page.events()) {
            if (event == null || event.eventId() == null || !event.eventId().matches("M3:REPORT:[1-9][0-9]*")
                || invalidText(event.roomCode(), 64) || invalidText(event.faultSummary(), 2000)
                || event.occurredAt() == null) throw new IOException("Invalid M3 report");
            long id;
            try { id = Long.parseLong(event.eventId().substring("M3:REPORT:".length())); }
            catch (NumberFormatException failure) { throw new IOException("Invalid M3 report id", failure); }
            if (id <= last) throw new IOException("Out-of-order M3 report");
            last = id;
        }
        if (page.nextCursor() != last) throw new IOException("Invalid M3 cursor");
    }

    private static boolean invalidText(String value, int max) {
        return value == null || value.isBlank() || value.length() > max || value.indexOf('\0') >= 0;
    }

    @Component
    @ConditionalOnProperty(name = {"m1.scheduler.enabled", "m1.faults.enabled"}, havingValue = "true", matchIfMissing = true)
    public static class Trigger {
        private final FaultReportConsumer consumer;
        public Trigger(FaultReportConsumer consumer) { this.consumer = consumer; }
        @Scheduled(fixedDelayString = "${m1.faults.poll-ms:15000}")
        public void tick() { consumer.poll(); }
    }
}
