package edu.campus.reservation.booking;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import edu.campus.reservation.booking.BookingLifecycleRepository.LockedBooking;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ReservationSchedulerRepository {
    private final JdbcTemplate db;

    public ReservationSchedulerRepository(JdbcTemplate db) {
        this.db = db;
    }

    public List<UUID> findDueBookingIds(OffsetDateTime now) {
        return db.queryForList("""
            SELECT public_id FROM m1_booking
            WHERE (status = 'RESERVED' AND starts_at <= ? + INTERVAL '15 minutes')
               OR (status = 'CHECKED_IN' AND ends_at <= ?)
            ORDER BY room_code, seat_code, starts_at, booking_id
            """, UUID.class, now, now);
    }

    public boolean markNoShow(LockedBooking booking, OffsetDateTime now) {
        int updated = db.update("""
            UPDATE m1_booking SET status = 'NO_SHOW', cancelled_at = ?
            WHERE booking_id = ? AND status = 'RESERVED' AND starts_at <= ? - INTERVAL '15 minutes'
            """, now, booking.internalId(), now);
        if (updated != 1) return false;
        db.update("""
            INSERT INTO m1_booking_event(event_key, booking_id, from_status, to_status, source, details)
            VALUES (?, ?, 'RESERVED', 'NO_SHOW', 'SCHEDULER', '{}'::jsonb)
            ON CONFLICT (event_key) DO NOTHING
            """, "BOOKING_NO_SHOW:" + booking.publicId(), booking.internalId());
        db.update("""
            INSERT INTO m1_no_show(booking_id, user_id, username)
            VALUES (?, ?, ?) ON CONFLICT (booking_id) DO NOTHING
            """, booking.internalId(), booking.userId(), booking.username());
        return true;
    }

    public boolean markCompleted(LockedBooking booking, OffsetDateTime now) {
        int updated = db.update("""
            UPDATE m1_booking SET status = 'COMPLETED'
            WHERE booking_id = ? AND status = 'CHECKED_IN' AND ends_at <= ?
            """, booking.internalId(), now);
        if (updated != 1) return false;
        db.update("""
            INSERT INTO m1_booking_event(event_key, booking_id, from_status, to_status, source, details)
            VALUES (?, ?, 'CHECKED_IN', 'COMPLETED', 'SCHEDULER', '{}'::jsonb)
            ON CONFLICT (event_key) DO NOTHING
            """, "BOOKING_COMPLETED:" + booking.publicId(), booking.internalId());
        return true;
    }
}
