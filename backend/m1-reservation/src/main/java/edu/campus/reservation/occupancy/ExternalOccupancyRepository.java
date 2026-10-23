package edu.campus.reservation.occupancy;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.util.List;

import edu.campus.reservation.booking.BookingLifecycleRepository.LockedBooking;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.stereotype.Repository;

@Repository
public class ExternalOccupancyRepository {
    public record Block(String source, String sourceId, long sourceVersion, String roomCode, String state,
        OffsetDateTime startsAt, OffsetDateTime endsAt, String reason) {}

    private final JdbcTemplate db;

    public ExternalOccupancyRepository(JdbcTemplate db) {
        this.db = db;
    }

    public void lockSource(String source, String sourceId) {
        db.query("SELECT pg_advisory_xact_lock(?)", (ResultSetExtractor<Void>) rs -> {
            if (!rs.next()) throw new IllegalStateException("PostgreSQL advisory lock returned no row");
            return null;
        }, advisoryKey(source + ":" + sourceId));
    }

    public Block findForUpdate(String source, String sourceId) {
        List<Block> blocks = db.query("""
            SELECT source, source_id, source_version, room_code, state, starts_at, ends_at, reason
            FROM m1_occupancy_block WHERE source = ? AND source_id = ? FOR UPDATE
            """, (rs, row) -> new Block(rs.getString("source"), rs.getString("source_id"),
            rs.getLong("source_version"), rs.getString("room_code"), rs.getString("state"),
            rs.getObject("starts_at", OffsetDateTime.class), rs.getObject("ends_at", OffsetDateTime.class),
            rs.getString("reason")), source, sourceId);
        return blocks.isEmpty() ? null : blocks.getFirst();
    }

    public void save(Block block) {
        db.update("""
            INSERT INTO m1_occupancy_block(source, source_id, source_version, room_code, state,
                starts_at, ends_at, reason, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, now())
            ON CONFLICT (source, source_id) DO UPDATE SET
                source_version = EXCLUDED.source_version,
                room_code = EXCLUDED.room_code,
                state = EXCLUDED.state,
                starts_at = EXCLUDED.starts_at,
                ends_at = EXCLUDED.ends_at,
                reason = EXCLUDED.reason,
                updated_at = now()
            """, block.source(), block.sourceId(), block.sourceVersion(), block.roomCode(), block.state(),
            block.startsAt(), block.endsAt(), block.reason());
    }

    public List<LockedBooking> findOverlappingBookings(String roomCode, OffsetDateTime startsAt,
        OffsetDateTime endsAt) {
        return db.query("""
            SELECT booking_id, public_id, user_id, username, room_code, seat_code, starts_at,
                ends_at, status, created_at, checked_in_at
            FROM m1_booking
            WHERE room_code = ? AND status IN ('RESERVED', 'CHECKED_IN')
              AND starts_at < COALESCE(?::timestamptz, 'infinity'::timestamptz)
              AND ends_at > ?
            ORDER BY seat_code, starts_at, booking_id
            FOR UPDATE
            """, (rs, row) -> new LockedBooking(rs.getLong("booking_id"),
            rs.getObject("public_id", java.util.UUID.class), rs.getLong("user_id"), rs.getString("username"),
            rs.getString("room_code"), rs.getString("seat_code"), rs.getObject("starts_at", OffsetDateTime.class),
            rs.getObject("ends_at", OffsetDateTime.class), rs.getString("status"),
            rs.getObject("created_at", OffsetDateTime.class), rs.getObject("checked_in_at", OffsetDateTime.class)),
            roomCode, endsAt, startsAt);
    }

    public boolean cancelExternal(LockedBooking booking, OffsetDateTime now) {
        return db.update("""
            UPDATE m1_booking SET status = 'CANCELLED_EXTERNAL', cancelled_at = ?
            WHERE booking_id = ? AND status IN ('RESERVED', 'CHECKED_IN')
            """, now, booking.internalId()) == 1;
    }

    private long advisoryKey(String key) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
            return ByteBuffer.wrap(digest).getLong();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }
}
