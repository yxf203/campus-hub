package edu.campus.maintenance.escalation;

import java.time.*;
import java.util.List;
import java.util.UUID;
import edu.campus.maintenance.ApiException;
import edu.campus.maintenance.notifications.NotificationDeliveryService;
import edu.campus.maintenance.workorder.WorkOrder;
import edu.campus.maintenance.workorder.WorkOrderService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records SLA breaches; it never changes the work-order status, auto-accepts, or releases M1.
 * START_OVERDUE (assigned, not started) is level 1, REPAIR_OVERDUE (started, not submitted) is level 2.
 * SYNC_STALLED makes a long STARTING_REPAIR synchronization visible without creating a second resource
 * command. The same stage/level/deadline is recorded and notified only once.
 */
@Service
public class EscalationService {
    private final JdbcTemplate db;
    private final WorkOrderService orders;
    private final NotificationDeliveryService notifications;
    private final Duration syncStalledWithin;
    private final int batchSize;
    public EscalationService(JdbcTemplate db, WorkOrderService orders, NotificationDeliveryService notifications,
        @Value("${m3.escalation.sync-stalled-within:10m}") Duration syncStalledWithin,
        @Value("${m3.escalation.batch-size:50}") int batchSize) {
        if (syncStalledWithin.isZero() || syncStalledWithin.isNegative())
            throw new IllegalArgumentException("sync-stalled-within must be positive");
        if (batchSize < 1 || batchSize > 200) throw new IllegalArgumentException("Invalid M3 escalation batch size");
        this.db = db; this.orders = orders; this.notifications = notifications;
        this.syncStalledWithin = syncStalledWithin; this.batchSize = batchSize;
    }
    @Transactional
    public int escalateOverdue(Instant now) {
        if (now == null) throw ApiException.invalid("升级检查时间不能为空");
        OffsetDateTime at = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
        OffsetDateTime stalledBefore = at.minus(syncStalledWithin);
        List<UUID> ids = db.queryForList("""
            SELECT w.id FROM m3_work_order w
            WHERE (w.status='ASSIGNED' AND w.start_deadline IS NOT NULL AND w.start_deadline<=?)
               OR (w.status='IN_REPAIR' AND w.repair_deadline IS NOT NULL AND w.repair_deadline<=?)
               OR (w.status='STARTING_REPAIR' AND w.block_starts_at IS NOT NULL AND w.block_starts_at<=?)
            ORDER BY w.id LIMIT ? FOR UPDATE SKIP LOCKED
            """, UUID.class, at, at, stalledBefore, batchSize);
        int created = 0;
        for (UUID id : ids) {
            WorkOrder order = orders.locked(id);
            if ("ASSIGNED".equals(order.status()) && order.startDeadline() != null
                && !order.startDeadline().isAfter(at)) {
                created += escalate(order, "START_OVERDUE", 1, order.startDeadline(), at,
                    "派单后超过截止时间仍未开始维修");
            } else if ("IN_REPAIR".equals(order.status()) && order.repairDeadline() != null
                && !order.repairDeadline().isAfter(at)) {
                created += escalate(order, "REPAIR_OVERDUE", 2, order.repairDeadline(), at,
                    "开始维修后超过截止时间仍未提交验收");
            } else if ("STARTING_REPAIR".equals(order.status()) && order.blockStartsAt() != null
                && !order.blockStartsAt().isAfter(stalledBefore)) {
                created += escalate(order, "SYNC_STALLED", 1, order.blockStartsAt().plus(syncStalledWithin), at,
                    "维修下架同步长时间未完成");
            }
        }
        return created;
    }
    private int escalate(WorkOrder order, String stage, int level, OffsetDateTime deadline,
        OffsetDateTime at, String description) {
        String target = target(order.roomCode());
        var inserted = db.query("""
            INSERT INTO m3_escalation(work_order_id,stage,level,deadline,order_status,assignee_username,target_username,created_at)
            VALUES (?,?,?,?,?,?,?,?)
            ON CONFLICT (work_order_id,stage,level,deadline) DO NOTHING RETURNING id
            """, (r, n) -> r.getLong("id"), order.id(), stage, level, deadline, order.status(),
            order.assignedUsername(), target, at);
        if (inserted.isEmpty()) return 0;
        long escalationId = inserted.getFirst();
        if (target != null) {
            UUID notificationId = notifications.enqueueFromM3(
                "M3:ESCALATION:" + stage + ":" + order.id() + ":" + deadline.toInstant().toEpochMilli(),
                "M3_ESCALATION_" + stage, target, clip("[M3] " + description + "：" + order.title(), 200),
                "工单 " + order.id() + "（房间 " + order.roomCode() + "）" + description + "。"
                    + "当前处理人：" + (order.assignedUsername() == null ? "未分配" : order.assignedUsername())
                    + "；截止时间：" + deadline + "。");
            db.update("UPDATE m3_escalation SET notification_id=? WHERE id=?", notificationId, escalationId);
        }
        db.update("""
            UPDATE m3_work_order SET escalation_level=GREATEST(escalation_level,?),version=version+1,updated_at=?
            WHERE id=?
            """, level, at, order.id());
        var metadata = new java.util.LinkedHashMap<String, Object>();
        metadata.put("reporterId", order.reporterId());
        metadata.put("assignedUsername", order.assignedUsername());
        metadata.put("targetUsername", target);
        metadata.put("stage", stage);
        metadata.put("level", level);
        metadata.put("description", description);
        orders.event(order.id(), "ESCALATED", "m3-scheduler",
            description + "，升级层级 " + level + "；"
                + (target == null ? "未配置范围内升级接收人，请管理员配置 M3 授权" : "接收人 " + target),
            metadata);
        return 1;
    }
    /**
     * Prefer a scoped MANAGER; DISPATCHER is the documented fallback when a small deployment has no
     * separate manager. No IAM read and no implicit global grant: room_code '*' must be explicit.
     */
    private String target(String room) {
        for (String role : List.of("MANAGER", "DISPATCHER")) {
            List<String> found = db.queryForList("""
                SELECT username FROM m3_staff_scope WHERE role=? AND room_code IN (?, '*')
                ORDER BY (room_code=?) DESC, username LIMIT 1
                """, String.class, role, room, room);
            if (!found.isEmpty()) return found.getFirst();
        }
        return null;
    }
    private String clip(String value, int max) { return value.length() <= max ? value : value.substring(0, max); }

    @org.springframework.stereotype.Component
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
        name = "m3.escalation.enabled", havingValue = "true", matchIfMissing = true)
    public static class Trigger {
        private final EscalationService service;
        private final Clock clock;
        public Trigger(EscalationService service, Clock clock) { this.service = service; this.clock = clock; }
        @org.springframework.scheduling.annotation.Scheduled(fixedDelayString = "${m3.escalation.delay-ms:60000}")
        public void run() { service.escalateOverdue(clock.instant()); }
    }
}
