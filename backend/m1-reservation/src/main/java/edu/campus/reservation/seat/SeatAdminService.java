package edu.campus.reservation.seat;

import java.util.List;
import java.util.Set;

import edu.campus.reservation.application.M1ApiException;
import edu.campus.reservation.infrastructure.RoomSeatLockingRepository;
import edu.campus.reservation.infrastructure.RoomSeatLockingRepository.LockedSeat;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SeatAdminService {
    private static final Set<String> OUTLET_TYPES = Set.of("NONE", "FIXED", "MOVABLE_RAIL");

    public record SeatInput(String seatCode, String roomCode, Boolean active, String outletType) {}
    public record SeatView(String seatCode, String roomCode, boolean active, String outletType) {}

    private final JdbcTemplate db;
    private final RoomSeatLockingRepository locking;

    public SeatAdminService(JdbcTemplate db, RoomSeatLockingRepository locking) {
        this.db = db;
        this.locking = locking;
    }

    public List<SeatView> list(List<String> roomScopes, boolean global, String roomFilter) {
        if (roomFilter != null && !roomFilter.isBlank()) {
            return db.query("""
                SELECT seat_code, room_code, active, outlet_type FROM m1_seat
                WHERE room_code = ? ORDER BY seat_code
                """, (rs, row) -> map(rs.getString("seat_code"), rs.getString("room_code"),
                    rs.getBoolean("active"), rs.getString("outlet_type")), roomFilter.trim());
        }
        List<String> rooms = global
            ? db.queryForList("SELECT room_code FROM m1_room ORDER BY room_code", String.class)
            : roomScopes.stream().distinct().sorted().toList();
        if (rooms.isEmpty()) return List.of();
        String placeholders = String.join(",", java.util.Collections.nCopies(rooms.size(), "?"));
        return db.query("""
            SELECT seat_code, room_code, active, outlet_type FROM m1_seat
            WHERE room_code IN (%s) ORDER BY room_code, seat_code
            """.formatted(placeholders), (rs, row) -> map(rs.getString("seat_code"), rs.getString("room_code"),
                rs.getBoolean("active"), rs.getString("outlet_type")), rooms.toArray());
    }

    @Transactional
    public SeatView create(SeatInput input) {
        validate(input);
        final boolean roomIsActive;
        try {
            roomIsActive = Boolean.TRUE.equals(db.queryForObject(
                "SELECT active FROM m1_room WHERE room_code = ?", Boolean.class, input.roomCode().trim()));
        } catch (org.springframework.dao.EmptyResultDataAccessException missing) {
            throw new M1ApiException(404, "NOT_FOUND", "房间不存在");
        }
        if (!roomIsActive) throw new M1ApiException(409, "CONFLICT", "只能在启用的房间内添加座位");
        db.update("""
            INSERT INTO m1_seat(seat_code, room_code, outlet_type, active)
            VALUES (?, ?, ?, ?)
            """, input.seatCode().trim(), input.roomCode().trim(), input.outletType(), input.active());
        return get(input.seatCode().trim());
    }

    @Transactional
    public SeatView update(String seatCode, SeatInput input) {
        String key = normalize(seatCode, "座位编码");
        validate(input);
        if (!key.equals(input.seatCode().trim())) throw invalid("路径与请求中的座位编码不一致");
        SeatView existing = get(key);
        if (!existing.roomCode().equals(input.roomCode().trim())) {
            throw new M1ApiException(409, "CONFLICT", "座位所属房间不可直接变更");
        }
        locking.lockRoom(existing.roomCode());
        LockedSeat lockedSeat = locking.lockSeat(existing.roomCode(), key);
        if (lockedSeat.active() && !input.active() && hasCurrentOrFutureBooking(key)) {
            throw new M1ApiException(409, "CONFLICT", "座位仍有未结束的预约，不能停用");
        }
        db.update("""
            UPDATE m1_seat SET outlet_type = ?, active = ?, updated_at = now()
            WHERE seat_code = ?
            """, input.outletType(), input.active(), key);
        return get(key);
    }

    public String roomFor(String seatCode) {
        String key = normalize(seatCode, "座位编码");
        try {
            return db.queryForObject("SELECT room_code FROM m1_seat WHERE seat_code = ?", String.class, key);
        } catch (org.springframework.dao.EmptyResultDataAccessException missing) {
            throw new M1ApiException(404, "NOT_FOUND", "座位不存在");
        }
    }

    private SeatView get(String seatCode) {
        try {
            return db.queryForObject("""
                SELECT seat_code, room_code, active, outlet_type FROM m1_seat WHERE seat_code = ?
                """, (rs, row) -> map(rs.getString("seat_code"), rs.getString("room_code"),
                    rs.getBoolean("active"), rs.getString("outlet_type")), seatCode);
        } catch (org.springframework.dao.EmptyResultDataAccessException missing) {
            throw new M1ApiException(404, "NOT_FOUND", "座位不存在");
        }
    }

    private boolean hasCurrentOrFutureBooking(String seatCode) {
        return Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS (
              SELECT 1 FROM m1_booking
              WHERE seat_code = ? AND status IN ('RESERVED', 'CHECKED_IN') AND ends_at > now()
            )
            """, Boolean.class, seatCode));
    }

    private void validate(SeatInput input) {
        if (input == null) throw invalid("座位信息不能为空");
        normalize(input.seatCode(), "座位编码");
        normalize(input.roomCode(), "房间编码");
        if (input.seatCode().trim().length() > 64 || input.roomCode().trim().length() > 64) {
            throw invalid("座位和房间编码不能超过 64 个字符");
        }
        if (input.active() == null) throw invalid("座位状态必填");
        if (input.outletType() == null || !OUTLET_TYPES.contains(input.outletType())) {
            throw invalid("插座类型无效");
        }
    }

    private String normalize(String value, String field) {
        if (value == null || value.isBlank()) throw invalid(field + "必填");
        return value.trim();
    }

    private SeatView map(String seatCode, String roomCode, boolean active, String outletType) {
        return new SeatView(seatCode, roomCode, active, outletType);
    }

    private M1ApiException invalid(String message) {
        return new M1ApiException(400, "INVALID_INPUT", message);
    }
}
