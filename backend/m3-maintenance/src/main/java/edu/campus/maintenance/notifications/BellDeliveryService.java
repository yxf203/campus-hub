package edu.campus.maintenance.notifications;

import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import edu.campus.maintenance.ApiException;
import edu.campus.maintenance.integration.HttpEndpoint;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Delivers the persisted M3 outbox to the public in-app inbox service (D) over its restricted
 * service endpoint. A row is written with the business transaction and sent afterwards, so a
 * business commit never waits for D. Delivery is at-least-once; D deduplicates on
 * source/eventKey/recipientId/type and returns the same delivery for an identical replay.
 *
 * <p>SENT is written only after D answered 202. Network errors and 5xx are retried with backoff,
 * while an authentication or contract rejection becomes MANUAL for an operator instead of looping.
 * When the D bearer is not configured nothing is sent and the rows stay PENDING.</p>
 */
@Service
public class BellDeliveryService {
    private record Task(UUID id, String eventKey, String recipient, Long recipientId, String type,
        String title, String content, String objectType, String objectId, String targetPath,
        OffsetDateTime occurredAt, int attempts) {}
    private final JdbcTemplate db;
    private final Clock clock;
    private final IdentityLink links;
    private final URI endpoint;
    private final String token;
    private final HttpClient http;
    private final ObjectMapper json;
    private final int maxAttempts;
    public BellDeliveryService(JdbcTemplate db, Clock clock, IdentityLink links, ObjectMapper json,
        @Value("${m3.bell.d-url:http://127.0.0.1:8080}") String dUrl,
        @Value("${m3.bell.token:}") String token,
        @Value("${m3.http-timeout:3s}") Duration timeout,
        @Value("${m3.bell.max-attempts:5}") int maxAttempts) {
        if (maxAttempts < 1 || maxAttempts > 20) throw new IllegalArgumentException("Invalid M3 bell max-attempts");
        this.db = db; this.clock = clock; this.links = links; this.json = json;
        this.endpoint = HttpEndpoint.origin(dUrl).resolve("/api/v1/internal/notifications/M3");
        this.token = token == null ? "" : token.strip();
        this.http = HttpEndpoint.client(timeout);
        this.maxAttempts = maxAttempts;
    }
    /** Returns the number of actual HTTP attempts sent to D. */
    public int deliverPending(int batchSize) {
        if (batchSize < 1 || batchSize > 100) throw ApiException.invalid("每次投递应为 1–100 条");
        if (token.isEmpty()) return 0;
        int attempted = 0;
        for (int i = 0; i < batchSize; i++) {
            Task task = claim();
            if (task == null) break;
            if (task.recipientId() == null) {
                Long resolved = links.resolve(task.recipient());
                if (resolved == null) {
                    defer(task, "RECIPIENT_UNRESOLVED");
                    continue;
                }
                db.update("UPDATE m3_bell_notification SET recipient_id=? WHERE id=?", resolved, task.id());
                task = new Task(task.id(), task.eventKey(), task.recipient(), resolved, task.type(),
                    task.title(), task.content(), task.objectType(), task.objectId(), task.targetPath(),
                    task.occurredAt(), task.attempts());
            }
            attempted++;
            try {
                HttpResponse<Void> response = http.send(request(task), HttpResponse.BodyHandlers.discarding());
                int status = response.statusCode();
                if (status == 202 || status == 200) sent(task);
                else if (status == 409) fail(task, "D_EVENT_CONFLICT", true);
                else if (status == 400 || status == 404) fail(task, "D_REJECTED", true);
                else if (status == 401 || status == 403) fail(task, "D_UNAUTHORIZED", true);
                else fail(task, "D_UNAVAILABLE_" + status, false);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                defer(task, "D_INTERRUPTED");
                break;
            } catch (RuntimeException | java.io.IOException e) {
                fail(task, "D_UNREACHABLE", false);
            }
        }
        return attempted;
    }
    private HttpRequest request(Task task) throws java.io.IOException {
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
        return HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(5))
            .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
    }
    private Task claim() {
        OffsetDateTime now = now();
        var rows = db.queryForList("""
            SELECT id FROM m3_bell_notification WHERE state IN ('PENDING','RETRY') AND available_at<=?
            ORDER BY available_at,id LIMIT 1 FOR UPDATE SKIP LOCKED
            """, now);
        if (rows.isEmpty()) return null;
        UUID id = (UUID) rows.getFirst().get("id");
        // Lease the row by moving availability forward; a crash simply retries after the lease.
        db.update("UPDATE m3_bell_notification SET available_at=? WHERE id=?", now.plusMinutes(1), id);
        return db.queryForObject("""
            SELECT id,event_key,recipient_username,recipient_id,type,title,content,object_type,object_id,
              target_path,occurred_at,attempts FROM m3_bell_notification WHERE id=?
            """, (r, n) -> new Task(r.getObject("id", UUID.class), r.getString("event_key"),
                r.getString("recipient_username"), (Long) r.getObject("recipient_id"), r.getString("type"),
                r.getString("title"), r.getString("content"), r.getString("object_type"),
                r.getString("object_id"), r.getString("target_path"),
                r.getObject("occurred_at", OffsetDateTime.class), r.getInt("attempts")), id);
    }
    private void sent(Task task) {
        db.update("""
            UPDATE m3_bell_notification SET state='SENT',attempts=attempts+1,sent_at=?,last_code=NULL,available_at=?
            WHERE id=?
            """, now(), now(), task.id());
    }
    private void fail(Task task, String code, boolean permanent) {
        int attempts = task.attempts() + 1;
        boolean manual = permanent || attempts >= maxAttempts;
        db.update("""
            UPDATE m3_bell_notification SET state=?,attempts=?,available_at=?,last_code=? WHERE id=?
            """, manual ? "MANUAL" : "RETRY", attempts, now().plusSeconds(Math.min(300, 5L * attempts)),
            code, task.id());
    }
    /** Keeps an unresolved or interrupted row pending without consuming its retry budget. */
    private void defer(Task task, String code) {
        db.update("UPDATE m3_bell_notification SET state='PENDING',available_at=?,last_code=? WHERE id=?",
            now().plusMinutes(1), code, task.id());
    }
    private OffsetDateTime now() {
        return OffsetDateTime.ofInstant(clock.instant().truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC);
    }
    /** Retries one MANUAL row, for example after the D bearer or the identity mapping was fixed. */
    public void retry(UUID id) {
        int changed = db.update("""
            UPDATE m3_bell_notification SET state='PENDING',attempts=0,available_at=?,last_code='MANUAL_RETRY'
            WHERE id=? AND state='MANUAL'
            """, now(), id);
        if (changed == 0) throw ApiException.conflict("该通知不在需要人工重排的状态");
    }

    @org.springframework.stereotype.Component
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
        name = "m3.bell.enabled", havingValue = "true", matchIfMissing = true)
    public static class Trigger {
        private final BellDeliveryService service;
        private final int batchSize;
        public Trigger(BellDeliveryService service,
            @Value("${m3.bell.batch-size:20}") int batchSize) {
            if (batchSize < 1 || batchSize > 100) throw new IllegalArgumentException("Invalid M3 bell batch size");
            this.service = service; this.batchSize = batchSize;
        }
        @org.springframework.scheduling.annotation.Scheduled(fixedDelayString = "${m3.bell.delay-ms:5000}")
        public void run() { service.deliverPending(batchSize); }
    }
}
