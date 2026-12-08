package edu.campus.maintenance.workorder;

import java.time.OffsetDateTime;
import java.util.List;
import edu.campus.maintenance.ApiException;
import edu.campus.maintenance.security.Actor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FaultAdvisories {
    public record Advisory(String roomCode, String faultSummary, OffsetDateTime reportedAt) {}
    public record ReportEvent(String eventId, String roomCode, String faultSummary, OffsetDateTime occurredAt) {}
    public record EventPage(List<ReportEvent> events, long nextCursor) {}

    private final JdbcTemplate db;

    public FaultAdvisories(JdbcTemplate db) {
        this.db = db;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordReport(WorkOrder order) {
        // Allocate IDs after acquiring a transaction lock. No poller can skip a lower
        // ID that is still uncommitted when a higher ID becomes visible.
        db.queryForList("SELECT pg_advisory_xact_lock(763067, 3)");
        db.update("""
            INSERT INTO m3_fault_report_event(work_order_id, room_code, fault_summary, occurred_at)
            VALUES (?, ?, ?, ?)
            """, order.id(), order.roomCode(), order.title(), order.createdAt());
    }

    public List<Advisory> unresolved(List<String> roomCodes, Actor actor) {
        if (roomCodes.isEmpty() || roomCodes.size() > 100
            || roomCodes.stream().anyMatch(code -> code.isBlank() || code.length() > 64)) {
            throw ApiException.invalid("每次查询需要提供 1–100 个有效房间编号");
        }
        return db.query(con -> {
            var statement = con.prepareStatement("""
                SELECT w.room_code, COALESCE(w.public_fault_summary, '有历史报修待处理') AS fault_summary, w.created_at
                FROM m3_work_order w JOIN m1_room r ON r.room_code=w.room_code
                WHERE w.room_code = ANY (?) AND r.active
                  AND (r.department_code IS NULL OR r.department_code=?)
                  AND NOT w.acceptance_passed
                  AND w.status IN ('REPORTED','ASSIGNED','STARTING_REPAIR','IN_REPAIR','WAITING_ACCEPTANCE')
                ORDER BY w.room_code, w.created_at, w.id
                """);
            statement.setArray(1, con.createArrayOf("varchar", roomCodes.toArray(String[]::new)));
            statement.setString(2, actor.departmentCode());
            return statement;
        }, (row, index) -> new Advisory(row.getString("room_code"),
            row.getString("fault_summary"), row.getObject("created_at", OffsetDateTime.class)));
    }

    public EventPage reports(long after, int limit) {
        if (after < 0 || limit < 1 || limit > 100) throw ApiException.invalid("无效的事件游标或条数");
        return db.query("""
            SELECT id, room_code, fault_summary, occurred_at FROM m3_fault_report_event
            WHERE id > ? ORDER BY id LIMIT ?
            """, rows -> {
                var events = new java.util.ArrayList<ReportEvent>();
                long cursor = after;
                while (rows.next()) {
                    cursor = rows.getLong("id");
                    events.add(new ReportEvent("M3:REPORT:" + cursor, rows.getString("room_code"),
                        rows.getString("fault_summary"), rows.getObject("occurred_at", OffsetDateTime.class)));
                }
                return new EventPage(events, cursor);
            }, after, limit);
    }
}
