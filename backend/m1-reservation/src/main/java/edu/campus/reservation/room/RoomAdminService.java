package edu.campus.reservation.room;

import java.time.LocalTime;
import java.util.List;
import java.util.Locale;

import edu.campus.reservation.application.M1ApiException;
import edu.campus.reservation.infrastructure.RoomSeatLockingRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RoomAdminService {
    public record OpeningWindow(int dayOfWeek, LocalTime opensAt, LocalTime closesAt) {}
    public record RoomInput(String roomCode, String name, Boolean active, String allowedDepartmentCode,
        List<OpeningWindow> openingWindows) {}
    public record RoomView(String roomCode, String name, boolean active, String allowedDepartmentCode,
        List<OpeningWindow> openingWindows) {}

    private final JdbcTemplate db;
    private final RoomSeatLockingRepository locking;

    public RoomAdminService(JdbcTemplate db, RoomSeatLockingRepository locking) {
        this.db = db;
        this.locking = locking;
    }

    public List<RoomView> list(List<String> roomScopes, boolean global) {
        List<String> roomCodes = global
            ? db.queryForList("SELECT room_code FROM m1_room ORDER BY room_code", String.class)
            : roomScopes.stream().distinct().sorted().filter(this::exists).toList();
        return roomCodes.stream().map(this::get).toList();
    }

    @Transactional
    public RoomView create(RoomInput input) {
        validate(input, null);
        String departmentCode = normalizeOptional(input.allowedDepartmentCode());
        db.update("""
            INSERT INTO m1_room(room_code, name, department_code, active)
            VALUES (?, ?, ?, ?)
            """, input.roomCode().trim(), input.name().trim(), departmentCode, input.active());
        replaceOpeningWindows(input.roomCode().trim(), input.openingWindows());
        return get(input.roomCode().trim());
    }

    @Transactional
    public RoomView update(String roomCode, RoomInput input) {
        String key = normalizeCode(roomCode);
        validate(input, key);
        locking.lockRoom(key);
        if (!input.active() && hasCurrentOrFutureBooking(key)) {
            throw new M1ApiException(409, "CONFLICT", "房间仍有未结束的预约，不能停用");
        }

        db.update("""
            UPDATE m1_room SET name = ?, department_code = ?, active = ?, updated_at = now()
            WHERE room_code = ?
            """, input.name().trim(), normalizeOptional(input.allowedDepartmentCode()), input.active(), key);
        replaceOpeningWindows(key, input.openingWindows());
        return get(key);
    }

    private RoomView get(String roomCode) {
        RoomRow room = db.queryForObject("""
            SELECT room_code, name, department_code, active FROM m1_room WHERE room_code = ?
            """, (rs, row) -> new RoomRow(rs.getString("room_code"), rs.getString("name"),
                rs.getString("department_code"), rs.getBoolean("active")), roomCode);
        List<OpeningWindow> windows = db.query("""
            SELECT day_of_week, opens_at, closes_at FROM m1_opening_hour
            WHERE room_code = ? ORDER BY day_of_week, opens_at
            """, (rs, row) -> new OpeningWindow(rs.getInt("day_of_week"),
                rs.getObject("opens_at", LocalTime.class), rs.getObject("closes_at", LocalTime.class)), roomCode);
        return new RoomView(room.roomCode(), room.name(), room.active(), room.departmentCode(), windows);
    }

    private void replaceOpeningWindows(String roomCode, List<OpeningWindow> windows) {
        db.update("DELETE FROM m1_opening_hour WHERE room_code = ?", roomCode);
        for (OpeningWindow window : windows) {
            db.update("""
                INSERT INTO m1_opening_hour(room_code, day_of_week, opens_at, closes_at)
                VALUES (?, ?, ?, ?)
                """, roomCode, window.dayOfWeek(), window.opensAt(), window.closesAt());
        }
    }

    private void validate(RoomInput input, String expectedRoomCode) {
        if (input == null) throw invalid("房间信息不能为空");
        String roomCode = normalizeCode(input.roomCode());
        if (roomCode.length() > 64) throw invalid("房间编码不能超过 64 个字符");
        if (expectedRoomCode != null && !expectedRoomCode.equals(roomCode)) throw invalid("路径与请求中的房间编码不一致");
        if (input.name() == null || input.name().isBlank() || input.name().trim().length() > 120) {
            throw invalid("房间名称必填且不能超过 120 个字符");
        }
        if (input.active() == null) throw invalid("房间状态必填");
        if (input.allowedDepartmentCode() != null && input.allowedDepartmentCode().trim().length() > 32) {
            throw invalid("院系编码不能超过 32 个字符");
        }
        if (input.openingWindows() == null) throw invalid("开放时段必须提供");
        for (OpeningWindow window : input.openingWindows()) {
            if (window == null || window.dayOfWeek() < 1 || window.dayOfWeek() > 7
                || window.opensAt() == null || window.closesAt() == null
                || !window.opensAt().isBefore(window.closesAt())) {
                throw invalid("开放时段必须在同一天内，且结束时间晚于开始时间");
            }
        }
    }

    private boolean hasCurrentOrFutureBooking(String roomCode) {
        return Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS (
              SELECT 1 FROM m1_booking b JOIN m1_seat s ON s.seat_code = b.seat_code
              WHERE s.room_code = ? AND b.status IN ('RESERVED', 'CHECKED_IN') AND b.ends_at > now()
            )
            """, Boolean.class, roomCode));
    }

    private boolean exists(String roomCode) {
        return Boolean.TRUE.equals(db.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM m1_room WHERE room_code = ?)", Boolean.class, roomCode));
    }

    private String normalizeCode(String value) {
        if (value == null || value.isBlank()) throw invalid("房间编码必填");
        return value.trim();
    }

    private String normalizeOptional(String value) {
        if (value == null || value.isBlank()) return null;
        return value.trim().toUpperCase(Locale.ROOT);
    }

    private M1ApiException invalid(String message) {
        return new M1ApiException(400, "INVALID_INPUT", message);
    }

    private record RoomRow(String roomCode, String name, String departmentCode, boolean active) {}
}
