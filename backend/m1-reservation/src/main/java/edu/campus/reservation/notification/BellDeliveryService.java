package edu.campus.reservation.notification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Deliver the immutable M1 request at least once; D deduplicates an identical replay. */
@Service
public class BellDeliveryService {
    private static final Logger log = LoggerFactory.getLogger(BellDeliveryService.class);
    private record Task(UUID id, long bookingId, String eventKey, long recipientId, String type, String title,
        String content, String objectType, String objectId, String targetPath, OffsetDateTime occurredAt,
        int attempts) {}
    private final JdbcTemplate db;
    private final Clock clock;
    private final ObjectMapper json;
    private final HttpClient http;
    private final TransactionTemplate transactions;
    private final URI endpoint;
    private final String token;
    private final int batchSize;

    public BellDeliveryService(JdbcTemplate db, Clock clock, ObjectMapper json,
        PlatformTransactionManager transactions,
        @Value("${m1.bell.d-url:}") String endpoint,
        @Value("${m1.bell.token:}") String token,
        @Value("${m1.bell.batch-size:20}") int batchSize) {
        if (batchSize < 1 || batchSize > 100) throw new IllegalArgumentException("Invalid M1 bell batch size");
        this.db = db;
        this.clock = clock;
        this.json = json;
        this.transactions = new TransactionTemplate(transactions);
        this.endpoint = ServiceEndpoint.parse(endpoint);
        this.token = token == null ? "" : token.strip();
        this.batchSize = batchSize;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    }

    /** Each claim and its outcome use a separate transaction and hold one row lock only. */
    public int dispatchReady() {
        if (endpoint == null || token.isEmpty()) return 0;
        int attempted = 0;
        for (int i = 0; i < batchSize && !Thread.currentThread().isInterrupted(); i++) {
            Boolean found = transactions.execute(status -> dispatchOne());
            if (!Boolean.TRUE.equals(found)) break;
            attempted++;
        }
        return attempted;
    }

    private boolean dispatchOne() {
        OffsetDateTime now = now();
        List<Task> tasks = db.query("""
            SELECT id,booking_id,event_key,recipient_id,type,title,content,object_type,object_id,target_path,occurred_at,attempts
            FROM m1_bell_notification WHERE state='PENDING' AND available_at<=?
            ORDER BY available_at,id LIMIT 1 FOR UPDATE SKIP LOCKED
            """, (r, n) -> new Task(r.getObject("id", UUID.class), r.getLong("booking_id"), r.getString("event_key"), r.getLong("recipient_id"),
                r.getString("type"), r.getString("title"), r.getString("content"), r.getString("object_type"),
                r.getString("object_id"), r.getString("target_path"),
                r.getObject("occurred_at", OffsetDateTime.class), r.getInt("attempts")), now);
        if (tasks.isEmpty()) return false;
        Task task = tasks.getFirst();
        if (reminderIsObsolete(task, now)) {
            db.update("UPDATE m1_bell_notification SET state='SKIPPED',last_error='REMINDER_OBSOLETE' WHERE id=?", task.id());
            return true;
        }
        String error = null;
        try {
            int status = http.send(request(task), HttpResponse.BodyHandlers.discarding()).statusCode();
            if (status != 202) error = "HTTP_" + status;
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            error = "INTERRUPTED";
        } catch (IOException | RuntimeException failure) {
            error = "UNAVAILABLE";
        }
        if (error == null) {
            db.update("""
                UPDATE m1_bell_notification SET state='SENT',attempts=LEAST(attempts::bigint+1,2147483647)::integer,
                    sent_at=?,last_error=NULL WHERE id=?
                """, now(), task.id());
        } else {
            int nextAttempts = task.attempts() == Integer.MAX_VALUE ? Integer.MAX_VALUE : task.attempts() + 1;
            long delay = Math.min(300L, 5L << Math.min(6, task.attempts()));
            db.update("""
                UPDATE m1_bell_notification SET attempts=?,available_at=?,last_error=? WHERE id=?
                """, nextAttempts, now().plusSeconds(delay), error, task.id());
        }
        return true;
    }

    private boolean reminderIsObsolete(Task task, OffsetDateTime now) {
        boolean preStart = "M1_PRE_START_REMINDER".equals(task.type());
        boolean noCheckIn = "M1_NO_CHECK_IN_REMINDER".equals(task.type());
        if (!preStart && !noCheckIn) return false;
        // Serialize the final eligibility check with check-in, cancellation and no-show transitions.
        // The bounded HTTP timeout limits how long a delivery can hold this shared booking lock.
        return Boolean.FALSE.equals(db.queryForObject("""
            SELECT status='RESERVED' AND ? < CASE WHEN ? THEN starts_at ELSE starts_at+INTERVAL '15 minutes' END
            FROM m1_booking WHERE booking_id=? FOR SHARE
            """, Boolean.class, now, preStart, task.bookingId()));
    }

    private HttpRequest request(Task task) throws IOException {
        ObjectNode body = json.createObjectNode();
        body.put("eventKey", task.eventKey());
        body.put("recipientId", task.recipientId());
        body.put("type", task.type());
        body.put("title", task.title());
        body.put("content", task.content());
        body.put("objectType", task.objectType());
        body.put("objectId", task.objectId());
        body.put("targetPath", task.targetPath());
        body.put("occurredAt", task.occurredAt().toString());
        return HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(4))
            .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
    }

    private OffsetDateTime now() { return OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC); }

    @Component
    @ConditionalOnProperty(name = {"m1.scheduler.enabled", "m1.bell.enabled"}, havingValue = "true", matchIfMissing = true)
    public static class Trigger {
        private final BellDeliveryService delivery;
        public Trigger(BellDeliveryService delivery) { this.delivery = delivery; }
        @Scheduled(fixedDelayString = "${m1.bell.delay-ms:5000}")
        public void tick() {
            try { delivery.dispatchReady(); }
            catch (RuntimeException failure) {
                log.warn("M1 bell delivery deferred; errorType={}", failure.getClass().getSimpleName());
            }
        }
    }
}
