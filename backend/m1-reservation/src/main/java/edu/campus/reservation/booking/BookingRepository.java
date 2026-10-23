package edu.campus.reservation.booking;

import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import edu.campus.reservation.application.CurrentIdentity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class BookingRepository {
    public record CreatedBooking(long internalId, BookingView view) {}

    private final JdbcTemplate db;

    public BookingRepository(JdbcTemplate db) {
        this.db = db;
    }

    public boolean roomIsOpen(String roomCode, int dayOfWeek, LocalTime startsAt, LocalTime endsAt) {
        return Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS (
              SELECT 1 FROM m1_opening_hour
              WHERE room_code = ? AND day_of_week = ? AND opens_at <= ? AND closes_at >= ?
            )
            """, Boolean.class, roomCode, dayOfWeek, startsAt, endsAt));
    }

    public boolean hasBookingConflict(String seatCode, OffsetDateTime startsAt, OffsetDateTime endsAt) {
        return Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS (
              SELECT 1 FROM m1_booking
              WHERE seat_code = ? AND status IN ('RESERVED', 'CHECKED_IN')
                AND starts_at < ? AND ends_at > ?
            )
            """, Boolean.class, seatCode, endsAt, startsAt));
    }

    public boolean hasExternalRoomConflict(String roomCode, OffsetDateTime startsAt, OffsetDateTime endsAt) {
        return Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS (
              SELECT 1 FROM m1_occupancy_block
              WHERE room_code = ? AND state = 'ACTIVE'
                AND starts_at < ? AND (ends_at IS NULL OR ends_at > ?)
            )
            """, Boolean.class, roomCode, endsAt, startsAt));
    }

    public CreatedBooking create(CurrentIdentity identity, String roomCode, String seatCode, ReservationWindow window) {
        CreatedBooking created = db.queryForObject("""
            INSERT INTO m1_booking(user_id, username, display_name, room_code, seat_code, starts_at, ends_at, status)
            VALUES (?, ?, ?, ?, ?, ?, ?, 'RESERVED')
            RETURNING booking_id, public_id, room_code, seat_code, starts_at, ends_at, status,
                created_at, checked_in_at
            """, (rs, row) -> {
                OffsetDateTime startsAt = rs.getObject("starts_at", OffsetDateTime.class);
                OffsetDateTime endsAt = rs.getObject("ends_at", OffsetDateTime.class);
                OffsetDateTime createdAt = rs.getObject("created_at", OffsetDateTime.class);
                OffsetDateTime checkedInAt = rs.getObject("checked_in_at", OffsetDateTime.class);
                UUID publicId = rs.getObject("public_id", UUID.class);
                return new CreatedBooking(rs.getLong("booking_id"), new BookingView(publicId,
                    rs.getString("room_code"), rs.getString("seat_code"), startsAt, endsAt,
                    rs.getString("status"), createdAt, checkedInAt, null));
            }, identity.id(), identity.username(), identity.displayName(), roomCode, seatCode,
            OffsetDateTime.ofInstant(window.startsAt(), ZoneOffset.UTC),
            OffsetDateTime.ofInstant(window.endsAt(), ZoneOffset.UTC));

        db.update("""
            INSERT INTO m1_booking_event(event_key, booking_id, from_status, to_status, actor_username, source, details)
            VALUES (?, ?, NULL, 'RESERVED', ?, 'USER', '{}'::jsonb)
            """, "BOOKING_CREATED:" + created.view().id(), created.internalId(), identity.username());
        return created;
    }
}
