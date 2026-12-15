package edu.campus.reservation.room;

import java.time.LocalTime;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import edu.campus.reservation.application.M1ApiException;
import edu.campus.reservation.infrastructure.RoomSeatLockingRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RoomAdminService {
    private static final int MAX_INITIAL_SEATS = 100_000;
    public record OpeningWindow(int dayOfWeek, LocalTime opensAt, LocalTime closesAt) {}
    public record RoomInput(String roomCode, String name, Boolean active, String allowedDepartmentCode,
        List<OpeningWindow> openingWindows, String buildingCode, BigDecimal seatCount) {}
    public record RoomView(String roomCode, String name, boolean active, String allowedDepartmentCode,
        List<OpeningWindow> openingWindows, String buildingCode, String buildingName) {}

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
        String buildingCode = normalizeOptional(input.buildingCode());
        int seatCount = validateNewRoom(input, buildingCode);
        String departmentCode = normalizeOptional(input.allowedDepartmentCode());
        int inserted = db.update("""
            INSERT INTO m1_room(room_code, name, department_code, active, building_code)
            VALUES (?, ?, ?, ?, ?)
            ON CONFLICT (room_code) DO NOTHING
            """, input.roomCode().trim(), input.name().trim(), departmentCode, input.active(), buildingCode);
        if (inserted == 0) throw new M1ApiException(409, "CONFLICT", "该房间编号已存在");
        replaceOpeningWindows(input.roomCode().trim(), input.openingWindows());
        if (seatCount > 0) {
            List<Object[]> seats = new ArrayList<>(Math.min(seatCount, 1000));
            for (int index = 0; index < seatCount; index++) {
                int number = index + 1;
                seats.add(new Object[] {input.roomCode().trim() + "-" + String.format(Locale.ROOT, "%02d", number),
                    input.roomCode().trim()});
                if (seats.size() == 1000) {
                    db.batchUpdate("INSERT INTO m1_seat(seat_code, room_code, outlet_type, active) VALUES (?, ?, 'NONE', true)", seats);
                    seats.clear();
                }
            }
            if (!seats.isEmpty()) {
                db.batchUpdate("INSERT INTO m1_seat(seat_code, room_code, outlet_type, active) VALUES (?, ?, 'NONE', true)", seats);
            }
        }
        return get(input.roomCode().trim());
    }

    private int validateNewRoom(RoomInput input, String buildingCode) {
        if (buildingCode == null && input.seatCount() == null) return 0; // Existing clients.
        if (buildingCode == null || input.seatCount() == null) throw invalid("请选择楼宇并填写座位数量");
        int count;
        try {
            count = input.seatCount().intValueExact();
        } catch (ArithmeticException invalidCount) {
            throw invalid("座位数量必须为正整数且不超过 " + MAX_INITIAL_SEATS);
        }
        if (count < 1 || count > MAX_INITIAL_SEATS) throw invalid("座位数量必须为正整数且不超过 " + MAX_INITIAL_SEATS);
        String roomCode = input.roomCode().trim();
        if (!buildingCode.matches("[A-Z]{2}") || !roomCode.matches(buildingCode + "[0-9]+")) {
            throw invalid("房间编号必须由所选楼宇代码和数字房号组成");
        }
        if (roomCode.length() + 1 + Math.max(2, Integer.toString(count).length()) > 64) {
            throw invalid("房间编号过长，无法生成完整座位编号");
        }
        if (!Boolean.TRUE.equals(db.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM campus_building WHERE building_code = ?)", Boolean.class, buildingCode))) {
            throw invalid("所选楼宇不存在");
        }
        return count;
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
            SELECT r.room_code, r.name, r.department_code, r.active, r.building_code, b.building_name
            FROM m1_room r LEFT JOIN campus_building b ON b.building_code = r.building_code
            WHERE r.room_code = ?
            """, (rs, row) -> new RoomRow(rs.getString("room_code"), rs.getString("name"),
                rs.getString("department_code"), rs.getBoolean("active"), rs.getString("building_code"),
                rs.getString("building_name")), roomCode);
        List<OpeningWindow> windows = db.query("""
            SELECT day_of_week, opens_at, closes_at FROM m1_opening_hour
            WHERE room_code = ? ORDER BY day_of_week, opens_at
            """, (rs, row) -> new OpeningWindow(rs.getInt("day_of_week"),
                rs.getObject("opens_at", LocalTime.class), rs.getObject("closes_at", LocalTime.class)), roomCode);
        return new RoomView(room.roomCode(), room.name(), room.active(), room.departmentCode(), windows,
            room.buildingCode(), room.buildingName());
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

    private record RoomRow(String roomCode, String name, String departmentCode, boolean active,
        String buildingCode, String buildingName) {}
}
