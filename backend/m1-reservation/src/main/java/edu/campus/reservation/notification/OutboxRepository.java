package edu.campus.reservation.notification;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class OutboxRepository {
    public record PendingMail(long id, String eventKey, String notificationType, long userId, String username,
        String recipientEmail, String subject, String body, int attempts) {}

    private final JdbcTemplate db;

    public OutboxRepository(JdbcTemplate db) {
        this.db = db;
    }

    public int enqueue(String eventKey, String notificationType, long userId, String username,
        String recipientEmail, String deliveryState, UUID bookingId, String roomCode, String seatCode,
        OffsetDateTime startsAt, String subject, String body) {
        return db.update("""
            INSERT INTO m1_outbox(event_key, notification_type, user_id, username, recipient_email, payload, delivery_state)
            VALUES (?, ?, ?, ?, ?, jsonb_build_object(
              'bookingId', ?::text, 'roomCode', ?, 'seatCode', ?, 'startsAt', ?::text,
              'subject', ?, 'body', ?), ?)
            ON CONFLICT (event_key) DO NOTHING
            """, eventKey, notificationType, userId, username, recipientEmail, bookingId, roomCode, seatCode,
            startsAt, subject, body, deliveryState);
    }

    public List<PendingMail> lockPendingConfiguration(OffsetDateTime now, int limit) {
        return db.query("""
            SELECT outbox_id, event_key, notification_type, user_id, username, recipient_email,
                payload ->> 'subject' AS subject, payload ->> 'body' AS body, attempts
            FROM m1_outbox
            WHERE delivery_state = 'PENDING_CONFIGURATION' AND available_at <= ?
            ORDER BY outbox_id
            LIMIT ? FOR UPDATE SKIP LOCKED
            """, (rs, row) -> new PendingMail(rs.getLong("outbox_id"), rs.getString("event_key"),
                rs.getString("notification_type"), rs.getLong("user_id"), rs.getString("username"),
                rs.getString("recipient_email"), rs.getString("subject"), rs.getString("body"), rs.getInt("attempts")),
            now, limit);
    }

    public void deferConfiguration(long id, OffsetDateTime retryAt) {
        db.update("""
            UPDATE m1_outbox SET available_at = ?
            WHERE outbox_id = ? AND delivery_state = 'PENDING_CONFIGURATION'
            """, retryAt, id);
    }

    public int activate(long id, String recipientEmail, OffsetDateTime now) {
        return db.update("""
            UPDATE m1_outbox SET recipient_email = ?, delivery_state = 'PENDING', available_at = ?, last_error = NULL
            WHERE outbox_id = ? AND delivery_state = 'PENDING_CONFIGURATION'
            """, recipientEmail, now, id);
    }

    public List<PendingMail> lockReady(OffsetDateTime now, int limit) {
        return db.query("""
            SELECT outbox_id, event_key, notification_type, user_id, username, recipient_email,
                payload ->> 'subject' AS subject, payload ->> 'body' AS body, attempts
            FROM m1_outbox
            WHERE delivery_state = 'PENDING' AND available_at <= ? AND recipient_email IS NOT NULL
            ORDER BY available_at, outbox_id
            LIMIT ? FOR UPDATE SKIP LOCKED
            """, (rs, row) -> new PendingMail(rs.getLong("outbox_id"), rs.getString("event_key"),
                rs.getString("notification_type"), rs.getLong("user_id"), rs.getString("username"),
                rs.getString("recipient_email"), rs.getString("subject"), rs.getString("body"), rs.getInt("attempts")),
            now, limit);
    }

    public void markSent(long id, OffsetDateTime now) {
        db.update("""
            UPDATE m1_outbox SET delivery_state = 'SENT', attempts = attempts + 1,
                sent_at = ?, last_error = NULL WHERE outbox_id = ?
            """, now, id);
    }

    public void markFailure(long id, int attempts, boolean exhausted, OffsetDateTime retryAt, String errorType) {
        db.update("""
            UPDATE m1_outbox SET attempts = ?, delivery_state = ?, available_at = ?, last_error = ?
            WHERE outbox_id = ?
            """, attempts, exhausted ? "FAILED" : "PENDING", retryAt, errorType, id);
    }
}
