package edu.campus.reservation.availability;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import edu.campus.reservation.application.CurrentIdentity;
import edu.campus.reservation.application.M1ApiException;
import edu.campus.reservation.booking.ReservationPolicy;
import edu.campus.reservation.booking.ReservationWindow;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class AvailabilityService {
    private static final Set<String> OUTLET_TYPES = Set.of("NONE", "FIXED", "MOVABLE_RAIL");

    public record RoomAvailability(String roomCode, String name, int availableSeatCount) {}
    public record SeatAvailability(String seatCode, String roomCode, boolean active, String outletType, String roomName) {}

    private final JdbcTemplate db;
    private final ReservationPolicy policy;

    public AvailabilityService(JdbcTemplate db, ReservationPolicy policy) {
        this.db = db;
        this.policy = policy;
    }

    public List<RoomAvailability> rooms(CurrentIdentity identity, LocalDate date, OffsetDateTime startsAt,
        int durationHours) {
        ReservationWindow window = policy.forSearch(date, startsAt, durationHours);
        OffsetDateTime startInstant = OffsetDateTime.ofInstant(window.startsAt(), ZoneOffset.UTC);
        OffsetDateTime endInstant = OffsetDateTime.ofInstant(window.endsAt(), ZoneOffset.UTC);
        String department = normalizeDepartment(identity.departmentCode());
        return db.query("""
            SELECT r.room_code, r.name,
              COUNT(s.seat_code) FILTER (
                WHERE s.seat_code IS NOT NULL
                  AND NOT EXISTS (
                    SELECT 1 FROM m1_booking b
                    WHERE b.seat_code = s.seat_code AND b.status IN ('RESERVED', 'CHECKED_IN')
                      AND b.starts_at < ? AND b.ends_at > ?
                  )
                  AND NOT EXISTS (
                    SELECT 1 FROM m1_occupancy_block o
                    WHERE o.room_code = r.room_code AND o.state = 'ACTIVE'
                      AND o.starts_at < ? AND (o.ends_at IS NULL OR o.ends_at > ?)
                  )
              ) AS available_seat_count
            FROM m1_room r
            JOIN m1_opening_hour h ON h.room_code = r.room_code
              AND h.day_of_week = ? AND h.opens_at <= ? AND h.closes_at >= ?
            LEFT JOIN m1_seat s ON s.room_code = r.room_code AND s.active = true
            WHERE r.active = true AND (r.department_code IS NULL OR r.department_code = ?)
            GROUP BY r.room_code, r.name
            ORDER BY r.room_code
            """, (rs, row) -> new RoomAvailability(rs.getString("room_code"), rs.getString("name"),
                rs.getInt("available_seat_count")), endInstant, startInstant, endInstant, startInstant,
            window.localDate().getDayOfWeek().getValue(), window.localStartsAt(), window.localEndsAt(), department);
    }

    public List<SeatAvailability> seats(CurrentIdentity identity, LocalDate date, OffsetDateTime startsAt,
        int durationHours, String roomCode, String outletType) {
        ReservationWindow window = policy.forSearch(date, startsAt, durationHours);
        String roomFilter = normalizeRoomCode(roomCode);
        String outletFilter = normalizeOutletType(outletType);
        OffsetDateTime startInstant = OffsetDateTime.ofInstant(window.startsAt(), ZoneOffset.UTC);
        OffsetDateTime endInstant = OffsetDateTime.ofInstant(window.endsAt(), ZoneOffset.UTC);
        StringBuilder sql = new StringBuilder("""
            SELECT s.seat_code, s.room_code, s.active, s.outlet_type, r.name AS room_name
            FROM m1_seat s
            JOIN m1_room r ON r.room_code = s.room_code
            WHERE s.active = true AND r.active = true
              AND (r.department_code IS NULL OR r.department_code = ?)
              AND EXISTS (
                SELECT 1 FROM m1_opening_hour h
                WHERE h.room_code = r.room_code AND h.day_of_week = ?
                  AND h.opens_at <= ? AND h.closes_at >= ?
              )
              AND NOT EXISTS (
                SELECT 1 FROM m1_booking b
                WHERE b.seat_code = s.seat_code AND b.status IN ('RESERVED', 'CHECKED_IN')
                  AND b.starts_at < ? AND b.ends_at > ?
              )
              AND NOT EXISTS (
                SELECT 1 FROM m1_occupancy_block o
                WHERE o.room_code = r.room_code AND o.state = 'ACTIVE'
                  AND o.starts_at < ? AND (o.ends_at IS NULL OR o.ends_at > ?)
              )
            """);
        List<Object> parameters = new ArrayList<>();
        parameters.add(normalizeDepartment(identity.departmentCode()));
        parameters.add(window.localDate().getDayOfWeek().getValue());
        parameters.add(window.localStartsAt());
        parameters.add(window.localEndsAt());
        parameters.add(endInstant);
        parameters.add(startInstant);
        parameters.add(endInstant);
        parameters.add(startInstant);
        if (roomFilter != null) {
            sql.append(" AND r.room_code = ?");
            parameters.add(roomFilter);
        }
        if (outletFilter != null) {
            sql.append(" AND s.outlet_type = ?");
            parameters.add(outletFilter);
        }
        sql.append(" ORDER BY r.room_code, s.seat_code");
        return db.query(sql.toString(), (rs, row) -> new SeatAvailability(
            rs.getString("seat_code"), rs.getString("room_code"), rs.getBoolean("active"),
            rs.getString("outlet_type"), rs.getString("room_name")), parameters.toArray());
    }

    private String normalizeDepartment(String departmentCode) {
        if (departmentCode == null || departmentCode.isBlank()) return null;
        return departmentCode.trim().toUpperCase(Locale.ROOT);
    }

    private String normalizeRoomCode(String roomCode) {
        if (roomCode == null || roomCode.isBlank()) return null;
        String normalized = roomCode.trim();
        if (normalized.length() > 64) throw invalid("房间编码不能超过 64 个字符");
        return normalized;
    }

    private String normalizeOutletType(String outletType) {
        if (outletType == null || outletType.isBlank()) return null;
        String normalized = outletType.trim().toUpperCase(Locale.ROOT);
        if (!OUTLET_TYPES.contains(normalized)) throw invalid("插座类型无效");
        return normalized;
    }

    private M1ApiException invalid(String message) {
        return new M1ApiException(400, "INVALID_INPUT", message);
    }
}
