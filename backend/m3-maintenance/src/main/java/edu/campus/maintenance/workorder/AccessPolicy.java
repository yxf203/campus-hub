package edu.campus.maintenance.workorder;

import java.util.List;
import java.util.Map;
import edu.campus.maintenance.ApiException;
import edu.campus.maintenance.security.Actor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class AccessPolicy {
    private final JdbcTemplate db;
    public AccessPolicy(JdbcTemplate db) { this.db = db; }
    public boolean has(String username, String role, String room) {
        return Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS (SELECT 1 FROM m3_staff_scope WHERE username=? AND role=? AND room_code IN (?, '*'))
            """, Boolean.class, username, role, room));
    }
    public boolean dispatcher(Actor actor, String room) {
        return has(actor.username(), "DISPATCHER", room)
            || has(actor.username(), "MANAGER", room)
            || has(actor.username(), "TECHNICIAN", room);
    }
    public boolean mayReport(Actor actor) {
        return !Boolean.TRUE.equals(db.queryForObject(
            "SELECT EXISTS (SELECT 1 FROM m3_staff_scope WHERE username=?)", Boolean.class, actor.username()));
    }
    public boolean canRepair(Actor actor, WorkOrder order) {
        boolean assigned = actor.username().equals(order.assignedUsername());
        boolean manager = has(actor.username(), "MANAGER", order.roomCode());
        if ("EXTERNAL".equals(order.assignmentType())) return assigned && manager;
        return manager || (assigned && has(actor.username(), "TECHNICIAN", order.roomCode()));
    }
    public void visible(Actor actor, WorkOrder order) {
        String room = order.roomCode();
        if (order.reporterId() == actor.id() || canRepair(actor, order)
            || has(actor.username(), "DISPATCHER", room) || has(actor.username(), "MANAGER", room)) return;
        if (has(actor.username(), "TECHNICIAN", room)
            && (List.of("REPORTED", "ASSIGNED").contains(order.status())
                || (order.dispatcherId() != null && order.dispatcherId() == actor.id()))) return;
        throw ApiException.missing();
    }
    public void dispatch(Actor actor, String room) { if (!dispatcher(actor, room)) throw ApiException.forbidden(); }
    public void repair(Actor actor, WorkOrder order) { if (!canRepair(actor, order)) throw ApiException.forbidden(); }

    public List<Map<String, Object>> scopes(Actor actor) {
        return db.queryForList("SELECT role, room_code AS \"roomCode\" FROM m3_staff_scope WHERE username=? ORDER BY role,room_code", actor.username());
    }
}
