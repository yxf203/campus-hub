package edu.campus.reservation.availability;

import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import edu.campus.reservation.application.CurrentIdentity;
import edu.campus.reservation.application.M1ApiException;
import edu.campus.reservation.booking.ReservationPolicy;
import edu.campus.reservation.booking.ReservationWindow;
import edu.campus.reservation.settings.M1SettingsService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class HourlyAvailabilityService {
    private static final ZoneId CAMPUS_ZONE = ZoneId.of("Asia/Shanghai");

    public record HourSlot(int hour, int totalSeats, int availableSeats,
        boolean available, boolean selectable, String reason) {}
    public record HourlyRoom(String roomCode, String name, String buildingCode,
        String buildingName, List<HourSlot> slots) {}
    public record DayAvailability(int maxContinuousHours, List<HourlyRoom> rooms) {}
    public record MapSeat(String seatCode, String outletType, String status) {}
    public record SeatMap(String roomCode, String roomName, String buildingName, List<MapSeat> seats) {}

    private final JdbcTemplate db;
    private final ReservationPolicy policy;
    private final M1SettingsService settings;
    private final Clock clock;

    public HourlyAvailabilityService(JdbcTemplate db, ReservationPolicy policy,
        M1SettingsService settings, Clock clock) {
        this.db = db;
        this.policy = policy;
        this.settings = settings;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public DayAvailability hours(CurrentIdentity identity, LocalDate date, String buildingCode) {
        if (identity == null || date == null || date.getYear() < 2000 || date.getYear() > 9998
            || buildingCode == null || !(buildingCode.matches("[A-Z]{2}") || buildingCode.equals("UNASSIGNED"))) {
            throw new M1ApiException(400, "INVALID_INPUT", "请选择有效的日期和教学楼");
        }
        OffsetDateTime dayStart = date.atStartOfDay(CAMPUS_ZONE).toOffsetDateTime();
        Map<String, HourlyRoom> rooms = new LinkedHashMap<>();
        db.query("""
            WITH hours AS (
              SELECT h, CAST(? AS timestamptz) + h * interval '1 hour' AS starts_at,
                CAST(? AS timestamptz) + (h + 1) * interval '1 hour' AS ends_at
              FROM generate_series(0, 23) AS h
            )
            SELECT r.room_code, r.name, r.active, r.building_code, building.building_name, hours.h,
              COUNT(DISTINCT s.seat_code) FILTER (WHERE s.active) AS total_seats,
              COUNT(DISTINCT s.seat_code) FILTER (WHERE s.active AND b.booking_id IS NOT NULL) AS booked_seats,
              EXISTS (SELECT 1 FROM m1_opening_hour opening WHERE opening.room_code = r.room_code
                AND opening.day_of_week = ? AND opening.opens_at <= make_time(hours.h, 0, 0)
                AND opening.closes_at >= make_time(hours.h + 1, 0, 0)) AS opened,
              (SELECT o.source FROM m1_occupancy_block o WHERE o.room_code = r.room_code AND o.state = 'ACTIVE'
                AND o.starts_at < hours.ends_at AND (o.ends_at IS NULL OR o.ends_at > hours.starts_at)
                ORDER BY o.source LIMIT 1) AS occupancy_source
            FROM m1_room r LEFT JOIN campus_building building ON building.building_code = r.building_code
              CROSS JOIN hours
              LEFT JOIN m1_seat s ON s.room_code = r.room_code
              LEFT JOIN m1_booking b ON b.seat_code = s.seat_code AND b.status IN ('RESERVED', 'CHECKED_IN')
                AND b.starts_at < hours.ends_at AND b.ends_at > hours.starts_at
            WHERE ((? = 'UNASSIGNED' AND r.building_code IS NULL) OR r.building_code = ?)
              AND (r.department_code IS NULL OR r.department_code = ?)
            GROUP BY r.room_code, r.name, r.active, r.building_code, building.building_name,
              hours.h, hours.starts_at, hours.ends_at
            ORDER BY r.room_code, hours.h
            """, rs -> {
                String code = rs.getString("room_code");
                HourlyRoom room = rooms.get(code);
                if (room == null) {
                    room = new HourlyRoom(code, rs.getString("name"), rs.getString("building_code"),
                        rs.getString("building_name"), new ArrayList<>());
                    rooms.put(code, room);
                }
                int hour = rs.getInt("h");
                int total = rs.getInt("total_seats");
                int free = Math.max(0, total - rs.getInt("booked_seats"));
                String occupancySource = rs.getString("occupancy_source");
                String reason = null;
                if (!rs.getBoolean("active")) reason = "房间已停用";
                else if (hour == 23) reason = "不能跨营业日预约";
                else if (!dayStart.plusHours(hour).toInstant().isAfter(clock.instant())) reason = "时段已过";
                else if (!rs.getBoolean("opened")) reason = "不在开放时间内";
                else if (total == 0) reason = "没有启用座位";
                else if ("M2".equals(occupancySource)) reason = "整教室已占用";
                else if ("M3".equals(occupancySource)) reason = "房间维护中";
                else if (occupancySource != null) reason = "房间已停用";
                boolean available = reason == null;
                room.slots().add(new HourSlot(hour, total, free, available, available && free > 0,
                    available && free == 0 ? "座位已满" : reason));
            }, dayStart, dayStart, date.getDayOfWeek().getValue(), buildingCode, buildingCode, department(identity));
        return new DayAvailability(settings.get().maxContinuousHours(), List.copyOf(rooms.values()));
    }

    @Transactional(readOnly = true)
    public SeatMap seats(CurrentIdentity identity, LocalDate date, OffsetDateTime startsAt,
        int durationHours, String roomCode) {
        if (identity == null || roomCode == null || roomCode.isBlank() || roomCode.length() > 64) {
            throw new M1ApiException(400, "INVALID_INPUT", "请选择房间和预约时段");
        }
        ReservationWindow window = policy.forSearch(date, startsAt, durationHours);
        var rooms = db.query("""
            SELECT r.name, r.active, building.building_name,
              EXISTS (SELECT 1 FROM m1_opening_hour opening WHERE opening.room_code = r.room_code
                AND opening.day_of_week = ? AND opening.opens_at <= ? AND opening.closes_at >= ?) AS opened,
              EXISTS (SELECT 1 FROM m1_occupancy_block o WHERE o.room_code = r.room_code AND o.state = 'ACTIVE'
                AND o.starts_at < ? AND (o.ends_at IS NULL OR o.ends_at > ?)) AS occupied
            FROM m1_room r LEFT JOIN campus_building building ON building.building_code = r.building_code
            WHERE r.room_code = ? AND (r.department_code IS NULL OR r.department_code = ?)
            """, (rs, n) -> new RoomState(rs.getString("name"), rs.getString("building_name"),
                rs.getBoolean("active") && rs.getBoolean("opened") && !rs.getBoolean("occupied")),
            date.getDayOfWeek().getValue(), window.localStartsAt(), window.localEndsAt(),
            OffsetDateTime.ofInstant(window.endsAt(), CAMPUS_ZONE), OffsetDateTime.ofInstant(window.startsAt(), CAMPUS_ZONE),
            roomCode, department(identity));
        if (rooms.isEmpty()) throw new M1ApiException(404, "ROOM_NOT_FOUND", "房间不存在或无权查看");
        RoomState room = rooms.getFirst();
        var seats = db.query("""
            SELECT s.seat_code, s.outlet_type, s.active,
              EXISTS (SELECT 1 FROM m1_booking b WHERE b.seat_code = s.seat_code
                AND b.status IN ('RESERVED', 'CHECKED_IN') AND b.starts_at < ? AND b.ends_at > ?) AS booked
            FROM m1_seat s WHERE s.room_code = ? ORDER BY s.seat_code
            """, (rs, n) -> new MapSeat(rs.getString("seat_code"), rs.getString("outlet_type"),
                !rs.getBoolean("active") ? "DISABLED" : !room.available() ? "UNAVAILABLE"
                    : rs.getBoolean("booked") ? "OCCUPIED" : "AVAILABLE"),
            OffsetDateTime.ofInstant(window.endsAt(), CAMPUS_ZONE), OffsetDateTime.ofInstant(window.startsAt(), CAMPUS_ZONE), roomCode);
        return new SeatMap(roomCode, room.name(), room.buildingName(), seats);
    }

    private record RoomState(String name, String buildingName, boolean available) {}

    private String department(CurrentIdentity identity) {
        String value = identity.departmentCode();
        return value == null || value.isBlank() ? null : value.trim().toUpperCase(Locale.ROOT);
    }

}
