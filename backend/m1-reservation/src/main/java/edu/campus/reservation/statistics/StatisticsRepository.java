package edu.campus.reservation.statistics;

import java.sql.Date;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class StatisticsRepository {
    public record RoomInfo(String roomCode, String buildingCode, String buildingName) {}
    public record RoomDay(LocalDate date, String roomCode, boolean roomActive, int activeSeatCount,
        LocalTime opensAt, LocalTime closesAt) {}
    public record ExternalBlock(String roomCode, OffsetDateTime startsAt, OffsetDateTime endsAt) {}
    public record BookingMetric(String roomCode, String seatCode, boolean roomActive, boolean seatActive,
        OffsetDateTime startsAt, OffsetDateTime endsAt, String status, OffsetDateTime checkedInAt,
        OffsetDateTime cancelledAt, OffsetDateTime externalCancelledAt) {}

    private final JdbcTemplate db;

    public StatisticsRepository(JdbcTemplate db) {
        this.db = db;
    }

    public List<RoomInfo> allRooms() {
        return db.query("""
            SELECT r.room_code, r.building_code, b.building_name FROM m1_room r
            LEFT JOIN campus_building b ON b.building_code = r.building_code ORDER BY r.room_code
            """, (rs, row) -> new RoomInfo(rs.getString("room_code"), rs.getString("building_code"),
                rs.getString("building_name")));
    }

    public List<RoomDay> findRoomDays(LocalDate from, LocalDate to, List<String> roomCodes) {
        String roomParameters = placeholders(roomCodes.size());
        List<Object> parameters = new ArrayList<>();
        parameters.add(Date.valueOf(from));
        parameters.add(Date.valueOf(to));
        parameters.addAll(roomCodes);
        return db.query("""
            WITH calendar AS (
              SELECT day_value::date AS stat_date, extract(isodow FROM day_value)::integer AS day_of_week
              FROM generate_series(?::date, ?::date, INTERVAL '1 day') AS days(day_value)
            )
            SELECT c.stat_date, r.room_code, r.active AS room_active,
                count(DISTINCT s.seat_code) FILTER (WHERE s.active) AS active_seat_count,
                h.opens_at, h.closes_at
            FROM calendar c
            CROSS JOIN m1_room r
            LEFT JOIN m1_opening_hour h ON h.room_code = r.room_code
                AND h.day_of_week = c.day_of_week AND r.active = true
            LEFT JOIN m1_seat s ON s.room_code = r.room_code AND s.active = true
            WHERE r.room_code IN (%s)
            GROUP BY c.stat_date, r.room_code, r.active, h.opens_at, h.closes_at
            ORDER BY c.stat_date, r.room_code, h.opens_at
            """.formatted(roomParameters), (rs, row) -> new RoomDay(rs.getObject("stat_date", LocalDate.class),
            rs.getString("room_code"), rs.getBoolean("room_active"), rs.getInt("active_seat_count"),
            rs.getObject("opens_at", LocalTime.class), rs.getObject("closes_at", LocalTime.class)), parameters.toArray());
    }

    public List<ExternalBlock> findOccupiedIntervals(OffsetDateTime from, OffsetDateTime to, List<String> roomCodes) {
        List<Object> parameters = new ArrayList<>();
        parameters.add(to);
        parameters.add(from);
        parameters.addAll(roomCodes);
        return db.query("""
            SELECT room_code, starts_at,
                CASE WHEN state = 'RELEASED'
                    THEN LEAST(COALESCE(ends_at, 'infinity'::timestamptz), updated_at)
                    ELSE ends_at END AS effective_ends_at
            FROM m1_occupancy_block
            WHERE state IN ('ACTIVE', 'RELEASED') AND starts_at < ?
              AND (CASE WHEN state = 'RELEASED'
                    THEN LEAST(COALESCE(ends_at, 'infinity'::timestamptz), updated_at)
                    ELSE COALESCE(ends_at, 'infinity'::timestamptz) END) > ?
              AND room_code IN (%s)
            ORDER BY room_code, starts_at, ends_at
            """.formatted(placeholders(roomCodes.size())), (rs, row) -> new ExternalBlock(
            rs.getString("room_code"), rs.getObject("starts_at", OffsetDateTime.class),
            rs.getObject("effective_ends_at", OffsetDateTime.class)), parameters.toArray());
    }

    public List<BookingMetric> findBookings(OffsetDateTime from, OffsetDateTime to, List<String> roomCodes) {
        List<Object> parameters = new ArrayList<>();
        parameters.add(from);
        parameters.add(to);
        parameters.addAll(roomCodes);
        return db.query("""
            SELECT b.room_code, b.seat_code, r.active AS room_active, s.active AS seat_active,
                b.starts_at, b.ends_at, b.status, b.checked_in_at, b.cancelled_at,
                (SELECT min(e.created_at) FROM m1_booking_event e
                 WHERE e.booking_id = b.booking_id AND e.to_status = 'CANCELLED_EXTERNAL') AS external_cancelled_at
            FROM m1_booking b
            JOIN m1_room r ON r.room_code = b.room_code
            JOIN m1_seat s ON s.seat_code = b.seat_code
            WHERE b.starts_at >= ? AND b.starts_at < ? AND b.room_code IN (%s)
            ORDER BY b.starts_at, b.room_code, b.seat_code
            """.formatted(placeholders(roomCodes.size())), (rs, row) -> new BookingMetric(
            rs.getString("room_code"), rs.getString("seat_code"), rs.getBoolean("room_active"),
            rs.getBoolean("seat_active"), rs.getObject("starts_at", OffsetDateTime.class),
            rs.getObject("ends_at", OffsetDateTime.class), rs.getString("status"),
            rs.getObject("checked_in_at", OffsetDateTime.class), rs.getObject("cancelled_at", OffsetDateTime.class),
            rs.getObject("external_cancelled_at", OffsetDateTime.class)), parameters.toArray());
    }

    private String placeholders(int count) {
        return String.join(",", Collections.nCopies(count, "?"));
    }
}
