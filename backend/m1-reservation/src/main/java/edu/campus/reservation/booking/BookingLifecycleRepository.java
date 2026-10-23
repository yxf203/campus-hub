package edu.campus.reservation.booking;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import edu.campus.reservation.application.CurrentIdentity;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class BookingLifecycleRepository {
    public record LockedBooking(long internalId, UUID publicId, long userId, String username,
        String roomCode, String seatCode, OffsetDateTime startsAt, OffsetDateTime endsAt,
        String status, OffsetDateTime createdAt, OffsetDateTime checkedInAt) {}

    private static final String VIEW_COLUMNS = """
        b.public_id, b.room_code, b.seat_code, b.starts_at, b.ends_at, b.status,
        b.created_at, b.checked_in_at,
        (SELECT e.source FROM m1_booking_event e
         WHERE e.booking_id = b.booking_id AND e.to_status = b.status
           AND b.status IN ('CANCELLED', 'CANCELLED_EXTERNAL')
         ORDER BY e.created_at DESC, e.event_id DESC LIMIT 1) AS cancellation_source
        """;

    private final JdbcTemplate db;

    public BookingLifecycleRepository(JdbcTemplate db) {
        this.db = db;
    }

    public LockedBooking findForLocking(UUID publicId) {
        try {
            return db.queryForObject("""
                SELECT booking_id, public_id, user_id, username, room_code, seat_code, starts_at,
                    ends_at, status, created_at, checked_in_at
                FROM m1_booking WHERE public_id = ?
                """, (rs, row) -> new LockedBooking(rs.getLong("booking_id"), rs.getObject("public_id", UUID.class),
                    rs.getLong("user_id"), rs.getString("username"), rs.getString("room_code"),
                    rs.getString("seat_code"), rs.getObject("starts_at", OffsetDateTime.class),
                    rs.getObject("ends_at", OffsetDateTime.class), rs.getString("status"),
                    rs.getObject("created_at", OffsetDateTime.class), rs.getObject("checked_in_at", OffsetDateTime.class)),
                publicId);
        } catch (EmptyResultDataAccessException missing) {
            return null;
        }
    }

    public LockedBooking lock(UUID publicId) {
        try {
            return db.queryForObject("""
                SELECT booking_id, public_id, user_id, username, room_code, seat_code, starts_at,
                    ends_at, status, created_at, checked_in_at
                FROM m1_booking WHERE public_id = ? FOR UPDATE
                """, (rs, row) -> new LockedBooking(rs.getLong("booking_id"), rs.getObject("public_id", UUID.class),
                    rs.getLong("user_id"), rs.getString("username"), rs.getString("room_code"),
                    rs.getString("seat_code"), rs.getObject("starts_at", OffsetDateTime.class),
                    rs.getObject("ends_at", OffsetDateTime.class), rs.getString("status"),
                    rs.getObject("created_at", OffsetDateTime.class), rs.getObject("checked_in_at", OffsetDateTime.class)),
                publicId);
        } catch (EmptyResultDataAccessException missing) {
            return null;
        }
    }

    public List<BookingView> findMine(CurrentIdentity identity, boolean history) {
        String statusFilter = history
            ? "b.status IN ('CANCELLED', 'CANCELLED_EXTERNAL', 'NO_SHOW', 'COMPLETED')"
            : "b.status IN ('RESERVED', 'CHECKED_IN')";
        String order = history ? "b.starts_at DESC, b.created_at DESC" : "b.starts_at, b.created_at";
        return db.query("SELECT " + VIEW_COLUMNS + " FROM m1_booking b WHERE b.user_id = ? AND "
            + statusFilter + " ORDER BY " + order,
            (rs, row) -> new BookingView(rs.getObject("public_id", UUID.class), rs.getString("room_code"),
                rs.getString("seat_code"), rs.getObject("starts_at", OffsetDateTime.class),
                rs.getObject("ends_at", OffsetDateTime.class), rs.getString("status"),
                rs.getObject("created_at", OffsetDateTime.class), rs.getObject("checked_in_at", OffsetDateTime.class),
                rs.getString("cancellation_source")), identity.id());
    }

    public BookingView findView(UUID publicId) {
        try {
            return db.queryForObject("SELECT " + VIEW_COLUMNS + " FROM m1_booking b WHERE b.public_id = ?",
                (rs, row) -> new BookingView(rs.getObject("public_id", UUID.class), rs.getString("room_code"),
                    rs.getString("seat_code"), rs.getObject("starts_at", OffsetDateTime.class),
                    rs.getObject("ends_at", OffsetDateTime.class), rs.getString("status"),
                    rs.getObject("created_at", OffsetDateTime.class), rs.getObject("checked_in_at", OffsetDateTime.class),
                    rs.getString("cancellation_source")), publicId);
        } catch (EmptyResultDataAccessException missing) {
            return null;
        }
    }

    public boolean roomExists(String roomCode) {
        return Boolean.TRUE.equals(db.queryForObject(
            "SELECT EXISTS (SELECT 1 FROM m1_room WHERE room_code = ?)", Boolean.class, roomCode));
    }

    public void cancel(LockedBooking booking, OffsetDateTime newEnd, OffsetDateTime now, String username) {
        db.update("UPDATE m1_booking SET status = 'CANCELLED', ends_at = ?, cancelled_at = ? WHERE booking_id = ?",
            newEnd, now, booking.internalId());
        db.update("""
            INSERT INTO m1_booking_event(event_key, booking_id, from_status, to_status, actor_username, source, details)
            VALUES (?, ?, ?, 'CANCELLED', ?, 'USER', jsonb_build_object('releasedAt', ?::text))
            """, "BOOKING_CANCELLED:" + booking.publicId(), booking.internalId(), booking.status(), username, newEnd);
    }

    public long countRecentInvalidCodes(long bookingId, long userId, OffsetDateTime since) {
        return db.queryForObject("""
            SELECT count(*) FROM m1_security_attempt
            WHERE booking_id = ? AND user_id = ? AND succeeded = false
              AND result_code = 'INVALID_CODE' AND attempted_at >= ?
            """, Long.class, bookingId, userId, since);
    }

    public OffsetDateTime activeRateLimitUntil(long bookingId, long userId, OffsetDateTime now) {
        List<OffsetDateTime> results = db.query("""
            SELECT attempted_at + INTERVAL '10 minutes' AS unlock_at
            FROM m1_security_attempt
            WHERE booking_id = ? AND user_id = ? AND result_code = 'RATE_LIMITED'
              AND attempted_at > ? - INTERVAL '10 minutes'
            ORDER BY attempted_at DESC LIMIT 1
            """, (rs, row) -> rs.getObject("unlock_at", OffsetDateTime.class), bookingId, userId, now);
        return results.isEmpty() ? null : results.getFirst();
    }

    public void recordAttempt(LockedBooking booking, CurrentIdentity identity, boolean succeeded,
        String resultCode, OffsetDateTime now) {
        db.update("""
            INSERT INTO m1_security_attempt(booking_id, user_id, username, succeeded, result_code, attempted_at)
            VALUES (?, ?, ?, ?, ?, ?)
            """, booking.internalId(), identity.id(), identity.username(), succeeded, resultCode, now);
    }

    public void checkIn(LockedBooking booking, CurrentIdentity identity, OffsetDateTime now) {
        db.update("UPDATE m1_booking SET status = 'CHECKED_IN', checked_in_at = ? WHERE booking_id = ?",
            now, booking.internalId());
        db.update("""
            INSERT INTO m1_booking_event(event_key, booking_id, from_status, to_status, actor_username, source, details)
            VALUES (?, ?, 'RESERVED', 'CHECKED_IN', ?, 'USER', '{}'::jsonb)
            """, "BOOKING_CHECKED_IN:" + booking.publicId(), booking.internalId(), identity.username());
    }
}
