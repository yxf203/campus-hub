package edu.campus.reservation.infrastructure;

import java.util.List;

import edu.campus.reservation.application.M1ApiException;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class RoomSeatLockingRepository {
    public record LockedRoom(String roomCode, boolean active, String departmentCode) {}
    public record LockedSeat(String seatCode, String roomCode, boolean active, String outletType) {}

    private final JdbcTemplate db;

    public RoomSeatLockingRepository(JdbcTemplate db) {
        this.db = db;
    }

    public String roomCodeForSeat(String seatCode) {
        try {
            return db.queryForObject("SELECT room_code FROM m1_seat WHERE seat_code = ?", String.class, seatCode);
        } catch (EmptyResultDataAccessException missing) {
            throw notFound("座位不存在");
        }
    }

    public LockedRoom lockRoom(String roomCode) {
        try {
            return db.queryForObject("""
                SELECT room_code, active, department_code FROM m1_room WHERE room_code = ? FOR UPDATE
                """, (rs, row) -> new LockedRoom(rs.getString("room_code"), rs.getBoolean("active"),
                    rs.getString("department_code")), roomCode);
        } catch (EmptyResultDataAccessException missing) {
            throw notFound("房间不存在");
        }
    }

    public LockedSeat lockSeat(String roomCode, String seatCode) {
        try {
            return db.queryForObject("""
                SELECT seat_code, room_code, active, outlet_type FROM m1_seat
                WHERE room_code = ? AND seat_code = ? FOR UPDATE
                """, (rs, row) -> new LockedSeat(rs.getString("seat_code"), rs.getString("room_code"),
                    rs.getBoolean("active"), rs.getString("outlet_type")), roomCode, seatCode);
        } catch (EmptyResultDataAccessException missing) {
            throw notFound("座位不存在");
        }
    }

    public List<LockedSeat> lockSeatsInRoom(String roomCode) {
        return db.query("""
            SELECT seat_code, room_code, active, outlet_type FROM m1_seat
            WHERE room_code = ? ORDER BY seat_code FOR UPDATE
            """, (rs, row) -> new LockedSeat(rs.getString("seat_code"), rs.getString("room_code"),
                rs.getBoolean("active"), rs.getString("outlet_type")), roomCode);
    }

    private M1ApiException notFound(String message) {
        return new M1ApiException(404, "NOT_FOUND", message);
    }
}
