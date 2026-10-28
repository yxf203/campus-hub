package edu.campus.maintenance.notifications;

import java.time.*;
import java.util.*;
import edu.campus.maintenance.ApiException;
import jakarta.validation.constraints.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Durable notification intents. Accepting an intent only proves that it was persisted; delivery
 * happens later through a transport and is recorded per attempt. SMTP is intentionally at-least-once:
 * a crash after SMTP accepted a message but before the local SENT write can cause one duplicate.
 */
@Service
public class NotificationDeliveryService {
    public record NotificationIntent(@NotBlank @Size(max = 160) @Pattern(regexp = "[A-Za-z0-9._:-]{1,160}") String eventKey,
        @NotBlank @Size(max = 64) @Pattern(regexp = "[A-Za-z0-9._:-]{1,64}") String type,
        @Min(1) long recipientId,
        @NotBlank @Size(max = 64) String recipientUsername,
        @NotBlank @Size(max = 200) @Pattern(regexp = "[^\\r\\n]{1,200}") String subject,
        @NotBlank @Size(max = 4000) String text) {}
    private record Task(UUID id, String recipient, String subject, String text, UUID claim, String email) {}
    private static final java.util.regex.Pattern USERNAME = java.util.regex.Pattern.compile("[a-z0-9][a-z0-9._-]{0,63}");
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final ObjectProvider<NotificationTransport> transport;
    private final Clock clock;
    private final int maxAttempts;
    public NotificationDeliveryService(JdbcTemplate db, TransactionTemplate tx,
        ObjectProvider<NotificationTransport> transport, Clock clock,
        @Value("${m3.notifications.max-attempts:5}") int maxAttempts) {
        if (maxAttempts < 1 || maxAttempts > 20) throw new IllegalArgumentException("Invalid M3 notification max-attempts");
        this.db = db; this.tx = tx; this.transport = transport; this.clock = clock; this.maxAttempts = maxAttempts;
    }
    /** M3-local intent. It never trusts a browser or caller-provided email address. */
    @Transactional
    public UUID enqueue(NotificationIntent intent) {
        return insert("M3", intent.eventKey(), intent.type(), intent.recipientId(),
            intent.recipientUsername(), intent.subject(), intent.text());
    }
    /** Trusted service intent. source must be derived from ServiceTokens, never from the request body. */
    @Transactional
    public UUID enqueueFromService(String source, NotificationIntent intent) {
        if (!Set.of("M1", "M2").contains(source)) throw new IllegalArgumentException("Unsupported notification source");
        return insert(source, intent.eventKey(), intent.type(), intent.recipientId(),
            intent.recipientUsername(), intent.subject(), intent.text());
    }
    /** M3 business event without a known identity id (for example a scoped staff username). */
    @Transactional
    public UUID enqueueFromM3(String eventKey, String type, String recipientUsername, String subject, String text) {
        return insert("M3", eventKey, type, null, recipientUsername, subject, text);
    }
    private UUID insert(String source, String eventKey, String type, Long recipientId,
        String recipientUsername, String subject, String text) {
        String key = required(eventKey, "通知事件标识", 160);
        if (!key.matches("[A-Za-z0-9._:-]{1,160}")) throw ApiException.invalid("请提供有效的通知事件标识");
        String code = required(type, "通知类型", 64);
        if (!code.matches("[A-Za-z0-9._:-]{1,64}")) throw ApiException.invalid("请提供有效的通知类型");
        String username = required(recipientUsername, "收件人用户名", 64);
        if (!USERNAME.matcher(username).matches()) throw ApiException.invalid("收件人用户名无效");
        String title = required(subject, "通知标题", 200);
        if (title.matches("(?s).*[\\r\\n].*")) throw ApiException.invalid("通知标题不能包含换行");
        String body = required(text, "通知内容", 4000);
        if (recipientId != null && recipientId < 1) throw ApiException.invalid("收件人身份编号无效");
        // Serialize the same source+event key, including concurrent retries.
        db.queryForList("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", source + ":" + key);
        var existing = db.query("""
            SELECT id,type,recipient_id,recipient_username,subject,body FROM m3_notification
            WHERE source=? AND event_key=?
            """, (r, n) -> {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", r.getObject("id", UUID.class));
                row.put("type", r.getString("type"));
                row.put("recipientId", r.getObject("recipient_id"));
                row.put("recipientUsername", r.getString("recipient_username"));
                row.put("subject", r.getString("subject"));
                row.put("body", r.getString("body"));
                return row;
            }, source, key);
        if (!existing.isEmpty()) {
            var row = existing.getFirst();
            Long existingRecipient = (Long) row.get("recipientId");
            if (!code.equals(row.get("type")) || !Objects.equals(recipientId, existingRecipient)
                || !username.equals(row.get("recipientUsername")) || !title.equals(row.get("subject"))
                || !body.equals(row.get("body")))
                throw ApiException.conflict("同一来源和事件标识不能用于不同通知内容");
            return (UUID) row.get("id");
        }
        UUID id = UUID.randomUUID();
        db.update("""
            INSERT INTO m3_notification(id,source,event_key,type,recipient_id,recipient_username,subject,body,
              state,attempts,available_at,created_at) VALUES (?,?,?,?,?,?,?,?,'PENDING',0,?,?)
            """, id, source, key, code, recipientId, username, title, body, now(), now());
        return id;
    }
    private String required(String value, String name, int max) {
        if (value == null || value.isBlank()) throw ApiException.invalid(name + "不能为空");
        String text = value.strip();
        if (text.length() > max) throw ApiException.invalid(name + "过长");
        return text;
    }
    /**
     * Claims a bounded batch in short transactions and calls the transport outside those transactions.
     * Returns the number of actual transport send attempts; intents that can only be marked MANUAL
     * because no trusted address or transport was configured are not counted as SMTP attempts.
     */
    public int deliverPending(int batchSize) {
        if (batchSize < 1 || batchSize > 100) throw ApiException.invalid("每次投递应为 1–100 条");
        int attempted = 0;
        for (int i = 0; i < batchSize; i++) {
            Task task = tx.execute(status -> claim());
            if (task == null) break;
            if (task.email() == null) {
                tx.executeWithoutResult(status -> fail(task, "NO_TRUSTED_EMAIL", false));
                continue;
            }
            NotificationTransport sender = transport.getIfAvailable();
            if (sender == null) {
                tx.executeWithoutResult(status -> fail(task, "SMTP_NOT_CONFIGURED", false));
                continue;
            }
            attempted++;
            try {
                sender.send(task.email(), task.subject(), task.text());
                tx.executeWithoutResult(status -> complete(task));
            } catch (NotificationTransport.Failure failure) {
                tx.executeWithoutResult(status -> fail(task, failure.code(), failure.retryable()));
            } catch (RuntimeException failure) {
                tx.executeWithoutResult(status -> fail(task, "NOTIFICATION_TRANSPORT_ERROR", true));
            }
        }
        return attempted;
    }
    private Task claim() {
        OffsetDateTime now = now();
        var rows = db.queryForList("""
            SELECT n.id FROM m3_notification n WHERE
              (n.state IN ('PENDING','RETRY') AND n.available_at<=? AND n.attempts<?)
              OR (n.state='PROCESSING' AND n.lease_until<=?)
            ORDER BY n.available_at,n.id LIMIT 1 FOR UPDATE SKIP LOCKED
            """, now, maxAttempts, now);
        if (rows.isEmpty()) return null;
        UUID id = (UUID) rows.getFirst().get("id");
        int attempts = db.queryForObject("SELECT attempts FROM m3_notification WHERE id=?", Integer.class, id);
        if (attempts >= maxAttempts) {
            db.update("UPDATE m3_notification SET state='MANUAL',last_code='LEASE_EXHAUSTED',claim_token=NULL,lease_until=NULL WHERE id=?", id);
            return null;
        }
        UUID claim = UUID.randomUUID();
        db.update("UPDATE m3_notification SET state='PROCESSING',attempts=attempts+1,claim_token=?,lease_until=?,last_code=NULL WHERE id=?",
            claim, now.plusMinutes(1), id);
        return db.queryForObject("""
            SELECT n.id,n.recipient_username,n.subject,n.body,c.email FROM m3_notification n
            LEFT JOIN m3_notification_contact c ON c.username=n.recipient_username WHERE n.id=?
            """, (r, n) -> new Task(id, r.getString("recipient_username"), r.getString("subject"),
                r.getString("body"), claim, r.getString("email")), id);
    }
    private void complete(Task task) {
        db.update("""
            UPDATE m3_notification SET state='SENT',sent_at=?,last_code=NULL,claim_token=NULL,lease_until=NULL
            WHERE id=? AND state='PROCESSING' AND claim_token=?
            """, now(), task.id(), task.claim());
    }
    private void fail(Task task, String code, boolean retryable) {
        var locked = db.queryForList("""
            SELECT attempts FROM m3_notification WHERE id=? AND state='PROCESSING' AND claim_token=? FOR UPDATE
            """, task.id(), task.claim());
        if (locked.isEmpty()) return;
        int attempts = ((Number) locked.getFirst().get("attempts")).intValue();
        String next = retryable && attempts < maxAttempts ? "RETRY" : "MANUAL";
        long delay = Math.min(300, 1L << Math.min(attempts, 8));
        db.update("""
            UPDATE m3_notification SET state=?,available_at=?,last_code=?,claim_token=NULL,lease_until=NULL
            WHERE id=? AND state='PROCESSING' AND claim_token=?
            """, next, now().plusSeconds(delay), code == null ? "NOTIFICATION_ERROR" : code, task.id(), task.claim());
    }
    /** Trusted operational retry for a MANUAL/RETRY task or an abandoned lease. */
    @Transactional
    public void retry(UUID id, String source) {
        OffsetDateTime now = now();
        int changed;
        if ("*".equals(source)) {
            changed = db.update("""
                UPDATE m3_notification SET state='PENDING',attempts=0,available_at=?,last_code='MANUAL_RETRY',
                  claim_token=NULL,lease_until=NULL
                WHERE id=? AND (state IN ('MANUAL','RETRY') OR (state='PROCESSING' AND lease_until<=?))
                """, now, id, now);
        } else {
            changed = db.update("""
                UPDATE m3_notification SET state='PENDING',attempts=0,available_at=?,last_code='MANUAL_RETRY',
                  claim_token=NULL,lease_until=NULL
                WHERE id=? AND source=? AND (state IN ('MANUAL','RETRY') OR (state='PROCESSING' AND lease_until<=?))
                """, now, id, source, now);
        }
        if (changed == 1) return;
        String existingSource = db.query("SELECT source FROM m3_notification WHERE id=?",
            (r, n) -> r.getString("source"), id).stream().findFirst().orElse(null);
        if (existingSource == null || (!"*".equals(source) && !existingSource.equals(source)))
            throw new ApiException(404, "NOTIFICATION_NOT_FOUND", "通知任务不存在");
        throw ApiException.conflict("通知任务正在处理或已经发送，不能重复排队");
    }
    private OffsetDateTime now() {
        return OffsetDateTime.ofInstant(clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MICROS), ZoneOffset.UTC);
    }

    /** Background delivery is opt-in for tests but on by default for the service. */
    @org.springframework.stereotype.Component
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
        name = "m3.notifications.enabled", havingValue = "true", matchIfMissing = true)
    public static class Trigger {
        private final NotificationDeliveryService service;
        private final int batchSize;
        public Trigger(NotificationDeliveryService service,
            @Value("${m3.notifications.batch-size:20}") int batchSize) {
            if (batchSize < 1 || batchSize > 100) throw new IllegalArgumentException("Invalid M3 notification batch size");
            this.service = service; this.batchSize = batchSize;
        }
        @org.springframework.scheduling.annotation.Scheduled(fixedDelayString = "${m3.notifications.delay-ms:5000}")
        public void run() { service.deliverPending(batchSize); }
    }
}
