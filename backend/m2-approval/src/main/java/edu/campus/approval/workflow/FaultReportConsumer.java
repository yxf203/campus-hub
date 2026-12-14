package edu.campus.approval.workflow;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.campus.notification.NotificationService;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** Read M3's committed report feed. No access to work orders or M1 business tables. */
@Service
public class FaultReportConsumer {
    private static final Logger log = LoggerFactory.getLogger(FaultReportConsumer.class);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
        .withZone(ZoneId.of("Asia/Shanghai"));
    private static final int LIMIT = 50;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
        .followRedirects(HttpClient.Redirect.NEVER).build();
    private final JdbcTemplate db;
    private final NotificationService notices;
    private final ObjectMapper json;
    private final String endpoint;
    private final String token;

    public FaultReportConsumer(JdbcTemplate db, NotificationService notices, ObjectMapper json,
        @Value("${M2_M3_FAULT_EVENTS_URL:}") String endpoint, @Value("${M3_NOTIFY_M2_TOKEN:}") String token) {
        this.db = db;
        this.notices = notices;
        this.json = json;
        this.endpoint = endpoint;
        this.token = token;
        if (!endpoint.isBlank()) {
            URI uri = URI.create(endpoint);
            if (uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                || !("https".equals(uri.getScheme()) || ("http".equals(uri.getScheme())
                    && Set.of("127.0.0.1", "localhost", "[::1]").contains(uri.getHost())))) {
                throw new IllegalArgumentException("M3 events require HTTPS or loopback HTTP");
            }
        }
    }

    private record Report(String eventId, String roomCode, String faultSummary, OffsetDateTime occurredAt) {}
    private record Page(List<Report> events, Long nextCursor) {}

    @Scheduled(fixedDelayString = "${m2.faults.poll-ms:15000}")
    public void poll() {
        if (endpoint.isBlank() || token.isBlank()) return;
        try {
            readPage();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException ex) {
            // Never log credentials, report bodies or private notification payloads.
            log.warn("M3 report delivery failed ({}), retrying from stored cursor", ex.getClass().getSimpleName());
        }
    }

    private void readPage() throws IOException, InterruptedException {
        long after = db.queryForObject("SELECT last_cursor FROM m2_fault_report_cursor WHERE singleton", Long.class);
        var request = HttpRequest.newBuilder(URI.create(endpoint + "?after=" + after + "&limit=" + LIMIT))
            .timeout(Duration.ofSeconds(4)).header("Authorization", "Bearer " + token).GET().build();
        var response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() != 200) {
            log.warn("M3 report feed returned HTTP {}, cursor unchanged", response.statusCode());
            return;
        }
        Page page = json.readValue(response.body(), Page.class);
        if (page == null || page.events() == null || page.nextCursor() == null || page.events().size() > LIMIT)
            throw new IOException("Invalid M3 event page");
        long last = after;
        for (Report report : page.events()) {
            if (report == null || report.eventId() == null || !report.eventId().matches("M3:REPORT:[1-9][0-9]*")
                || report.roomCode() == null || report.roomCode().isBlank() || report.roomCode().length() > 64
                || report.faultSummary() == null || report.faultSummary().isBlank() || report.occurredAt() == null)
                throw new IOException("Invalid M3 event");
            long id = Long.parseLong(report.eventId().substring("M3:REPORT:".length()));
            if (id <= last) throw new IOException("Out-of-order M3 event");
            last = id;
        }
        if (page.nextCursor() != last) throw new IOException("Inconsistent M3 cursor");
        if (last == after) return;
        for (Report report : page.events()) notifyHolders(report);
        // Each enqueue commits independently. After a crash or overlapping polls D deduplicates replays.
        db.update("UPDATE m2_fault_report_cursor SET last_cursor=? WHERE singleton AND last_cursor=?", last, after);
    }

    private void notifyHolders(Report report) {
        var bookings = db.queryForList("""
            SELECT c.application_id,c.applicant_id,c.starts_at,c.ends_at
            FROM m2_approval_case c
            WHERE c.room_code=? AND c.status='APPROVED' AND c.resource_state='CONFIRMED' AND c.ends_at>?
              AND EXISTS (SELECT 1 FROM m2_approval_record r WHERE r.case_id=c.id
                          AND r.action='RESOURCE_CONFIRMED' AND r.created_at<=?)
            """, report.roomCode(), report.occurredAt(), report.occurredAt());
        for (var booking : bookings) {
            String id = booking.get("application_id").toString();
            String window = TIME.format(((java.sql.Timestamp)booking.get("starts_at")).toInstant()) + " — "
                + TIME.format(((java.sql.Timestamp)booking.get("ends_at")).toInstant());
            String content = report.roomCode() + " 新增报修：" + report.faultSummary()
                + "。原时段：" + window + "（上海时间）。预约仍有效，使用前请查看当前报修情况。";
            notices.enqueue("M2", new NotificationService.Command(report.eventId() + ":" + id,
                ((Number)booking.get("applicant_id")).longValue(), "M2_RESERVATION_FAULT", "预约教室有新报修",
                content, "APPLICATION", id, "/app/m2/approval/applications/" + id, report.occurredAt()));
        }
    }
}
