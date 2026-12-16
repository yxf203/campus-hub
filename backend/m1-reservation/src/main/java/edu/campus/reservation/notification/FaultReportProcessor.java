package edu.campus.reservation.notification;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import edu.campus.reservation.notification.NotificationOutboxService.BookingNotice;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Commits an entire validated page's derived notices and cursor as one unit. */
@Service
public class FaultReportProcessor {
    private final JdbcTemplate db;
    private final BellOutboxService bell;
    public FaultReportProcessor(JdbcTemplate db, BellOutboxService bell) { this.db = db; this.bell = bell; }

    @Transactional
    public void apply(long expectedCursor, FaultReportConsumer.Page page) {
        long cursor = db.queryForObject("SELECT last_cursor FROM m1_fault_report_cursor WHERE singleton FOR UPDATE", Long.class);
        if (cursor != expectedCursor) return; // Another worker already committed; its next poll resumes from there.
        for (FaultReportConsumer.Report event : page.events()) {
            for (BookingNotice booking : holders(event.roomCode(), event.occurredAt())) {
                bell.fault(booking, event.eventId(), event.faultSummary(), event.occurredAt());
            }
        }
        db.update("UPDATE m1_fault_report_cursor SET last_cursor=? WHERE singleton", page.nextCursor());
    }

    private List<BookingNotice> holders(String roomCode, OffsetDateTime occurredAt) {
        return db.query("""
            SELECT b.booking_id,b.public_id,b.user_id,b.username,b.room_code,b.seat_code,b.starts_at,
                   COALESCE((SELECT n.original_ends_at FROM m1_bell_notification n
                             WHERE n.booking_id=b.booking_id AND n.type='M1_BOOKING_SUCCESS' LIMIT 1),b.ends_at) AS original_ends_at
            FROM m1_booking b
            WHERE b.room_code=? AND b.created_at<=? AND b.ends_at>?
              AND (b.cancelled_at IS NULL OR b.cancelled_at>?)
            ORDER BY b.booking_id
            """, (r, n) -> new BookingNotice(r.getLong("booking_id"), r.getObject("public_id", UUID.class),
                r.getLong("user_id"), r.getString("username"), r.getString("room_code"), r.getString("seat_code"),
                r.getObject("starts_at", OffsetDateTime.class), r.getObject("original_ends_at", OffsetDateTime.class)),
            roomCode, occurredAt, occurredAt, occurredAt);
    }
}
