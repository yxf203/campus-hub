package edu.campus.maintenance.workorder;

import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import edu.campus.maintenance.ApiException;
import edu.campus.maintenance.security.Actor;
import jakarta.validation.constraints.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WorkOrderService {
    public record Report(@NotBlank @Size(max=64) String roomCode, @NotBlank @Size(max=120) String title,
        @NotBlank @Size(max=3000) String description, @NotNull @Pattern(regexp="NORMAL|URGENT") String priority) {}
    public record Change(@Min(1) long expectedVersion) {}
    public record Assignment(@Min(1) long expectedVersion, @NotBlank @Size(max=64) String technicianUsername) {}
    public record RepairNote(@Min(1) long expectedVersion, @NotBlank @Size(max=3000) String note) {}
    public record Detail(WorkOrder order, List<Map<String, Object>> events, List<Map<String, Object>> resourceTasks) {}
    private final JdbcTemplate db;
    private final AccessPolicy access;
    private final Clock clock;
    private final Duration startWithin;
    public WorkOrderService(JdbcTemplate db, AccessPolicy access, Clock clock,
        @Value("${m3.start-within:8h}") Duration startWithin) {
        if (startWithin.isZero() || startWithin.isNegative()) throw new IllegalArgumentException("start-within must be positive");
        this.db = db; this.access = access; this.clock = clock; this.startWithin = startWithin;
    }
    public OffsetDateTime now() { return OffsetDateTime.ofInstant(clock.instant().truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC); }
    public WorkOrder locked(UUID id) {
        var rows = db.query("SELECT * FROM m3_work_order WHERE id=? FOR UPDATE", WorkOrder::map, id);
        if (rows.isEmpty()) throw ApiException.missing(); return rows.getFirst();
    }
    public WorkOrder get(UUID id, Actor actor) {
        var rows = db.query("SELECT * FROM m3_work_order WHERE id=?", WorkOrder::map, id);
        if (rows.isEmpty()) throw ApiException.missing();
        access.visible(actor, rows.getFirst()); return rows.getFirst();
    }
    public List<WorkOrder> list(Actor actor, int limit, int offset) {
        if (limit < 1 || limit > 100 || offset < 0) throw ApiException.invalid("每页应为 1–100 条，偏移量不能为负");
        return db.query("""
            SELECT w.* FROM m3_work_order w WHERE reporter_id=? OR EXISTS (
              SELECT 1 FROM m3_staff_scope s WHERE s.username=? AND s.room_code IN (w.room_code,'*') AND
                (s.role IN ('DISPATCHER','MANAGER') OR (s.role='TECHNICIAN' AND w.assigned_username=s.username))
            ) ORDER BY created_at DESC, id LIMIT ? OFFSET ?
            """, WorkOrder::map, actor.id(), actor.username(), limit, offset);
    }
    @Transactional(readOnly=true)
    public Detail detail(UUID id, Actor actor) {
        WorkOrder order = get(id, actor);
        return new Detail(order, db.queryForList("""
            SELECT id,event_type AS "eventType",actor_username AS "actorUsername",detail,created_at AS "createdAt"
            FROM m3_work_order_event WHERE work_order_id=? ORDER BY id
            """, id), db.queryForList("""
            SELECT source_version AS "sourceVersion",desired_state AS "desiredState",state,attempts,
              last_code AS "lastCode",available_at AS "availableAt" FROM m3_resource_task
            WHERE work_order_id=? ORDER BY source_version
            """, id));
    }
    public List<Map<String, Object>> rooms(Actor actor) {
        return db.queryForList("""
            SELECT room_code AS "roomCode",name FROM m1_room WHERE active=true
              AND (department_code IS NULL OR department_code=?) ORDER BY room_code
            """, actor.departmentCode());
    }
    public List<String> technicians(String room, Actor actor) {
        access.dispatch(actor, room);
        return db.queryForList("SELECT DISTINCT username FROM m3_staff_scope WHERE role='TECHNICIAN' AND room_code IN (?, '*') ORDER BY username", String.class, room);
    }
    @Transactional
    public WorkOrder report(Report input, String key, Actor actor) {
        if (key == null || !key.matches("[A-Za-z0-9._:-]{1,128}")) throw ApiException.invalid("请提供有效的 Idempotency-Key");
        // Serialize only retries of this user's same command, including first submission races.
        db.queryForList("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", actor.id() + ":" + key);
        var existing = db.query("SELECT * FROM m3_work_order WHERE reporter_id=? AND request_key=?", WorkOrder::map, actor.id(), key);
        String room = input.roomCode().strip(), title = input.title().strip(), description = input.description().strip();
        if (room.isEmpty() || title.isEmpty() || description.isEmpty()) throw ApiException.invalid("房间、标题和故障描述不能为空");
        if (!existing.isEmpty()) {
            WorkOrder order = existing.getFirst();
            if (!order.roomCode().equals(room) || !order.title().equals(title) || !order.description().equals(description) || !order.priority().equals(input.priority()))
                throw ApiException.conflict("同一提交标识不能用于不同报修内容");
            return order;
        }
        if (db.queryForObject("SELECT count(*) FROM m1_room WHERE room_code=? AND active=true AND (department_code IS NULL OR department_code=?)", Long.class, room, actor.departmentCode()) != 1)
            throw ApiException.invalid("房间不存在、已停用或不在你的可见范围内");
        UUID id = UUID.randomUUID(); OffsetDateTime now = now();
        db.update("""
            INSERT INTO m3_work_order(id,reporter_id,reporter_username,request_key,room_code,title,description,priority,status,created_at,updated_at)
            VALUES (?,?,?,?,?,?,?,?,'REPORTED',?,?)
            """, id, actor.id(), actor.username(), key, room, title, description, input.priority(), now, now);
        event(id, "REPORTED", actor.username(), "提交故障报修"); return get(id, actor);
    }
    @Transactional
    public WorkOrder assign(UUID id, Assignment input, Actor actor) {
        WorkOrder order = locked(id); access.dispatch(actor, order.roomCode()); version(order, input.expectedVersion());
        requireStatus(order, "REPORTED", "ASSIGNED");
        String technician = input.technicianUsername().strip();
        if (!access.has(technician, "TECHNICIAN", order.roomCode())) throw ApiException.invalid("维修人员没有该房间的维修授权");
        OffsetDateTime now = now();
        // Reassignment preserves the original dispatch deadline: it cannot reset the SLA.
        db.update("""
            UPDATE m3_work_order SET status='ASSIGNED',assigned_username=?,assigned_at=COALESCE(assigned_at,?),
              start_deadline=COALESCE(start_deadline,?),version=version+1,updated_at=? WHERE id=?
            """, technician, now, now.plus(startWithin), now, id);
        event(id, "ASSIGNED", actor.username(), "派单给 " + technician); return get(id, actor);
    }
    @Transactional
    public WorkOrder start(UUID id, Change input, Actor actor) {
        WorkOrder order = locked(id); access.repair(actor, order); version(order, input.expectedVersion()); requireStatus(order, "ASSIGNED");
        OffsetDateTime now = now(); long resourceVersion = order.resourceVersion() + 1;
        db.update("""
            UPDATE m3_work_order SET status='STARTING_REPAIR',block_starts_at=?,resource_version=?,
              version=version+1,updated_at=? WHERE id=?
            """, now, resourceVersion, now, id);
        enqueue(id, order.roomCode(), resourceVersion, "ACTIVE", now);
        event(id, "REPAIR_REQUESTED", actor.username(), "等待资源服务确认维修下架"); return get(id, actor);
    }
    @Transactional
    public WorkOrder addRepairNote(UUID id, RepairNote input, Actor actor) {
        WorkOrder order = locked(id); access.repair(actor, order); version(order, input.expectedVersion()); requireStatus(order, "IN_REPAIR");
        String note = input.note().strip(); if (note.isEmpty()) throw ApiException.invalid("维修记录不能为空");
        db.update("UPDATE m3_work_order SET repair_summary=?,version=version+1,updated_at=? WHERE id=?", note, now(), id);
        event(id, "REPAIR_NOTE", actor.username(), note); return get(id, actor);
    }
    @Transactional
    public WorkOrder submit(UUID id, Change input, Actor actor) {
        WorkOrder order = locked(id); access.repair(actor, order); version(order, input.expectedVersion()); requireStatus(order, "IN_REPAIR");
        if (order.repairSummary() == null || order.repairSummary().isBlank()) throw ApiException.conflict("请先填写实际维修记录");
        OffsetDateTime now = now();
        db.update("UPDATE m3_work_order SET status='WAITING_ACCEPTANCE',submitted_at=?,version=version+1,updated_at=? WHERE id=?", now, now, id);
        event(id, "REPAIR_SUBMITTED", actor.username(), "维修完工，等待报修人验收"); return get(id, actor);
    }
    @Transactional
    public WorkOrder cancel(UUID id, Change input, Actor actor) {
        WorkOrder order = locked(id);
        if (actor.id() != order.reporterId()) throw ApiException.forbidden();
        version(order, input.expectedVersion()); requireStatus(order, "REPORTED", "ASSIGNED");
        db.update("UPDATE m3_work_order SET status='CANCELLED',version=version+1,updated_at=? WHERE id=?", now(), id);
        event(id, "CANCELLED", actor.username(), "报修人撤销尚未开始维修的工单"); return get(id, actor);
    }

    /** Member 6 calls this INSIDE the acceptance transaction, after persisting a verified acceptance.
     * It deliberately does not perform acceptance/evaluation itself and is not a public HTTP endpoint. */
    @Transactional
    public WorkOrder requestRestorationAfterAcceptance(UUID id, Actor actor) {
        WorkOrder order = locked(id);
        if (actor.id() != order.reporterId()) throw ApiException.forbidden();
        if (!order.acceptancePassed() || order.acceptedAt() == null || order.acceptedBy() == null || order.acceptedBy() != actor.id())
            throw ApiException.conflict("尚无报修人验收通过记录，不能解除维修限制");
        if (Set.of("RESTORING", "CLOSED").contains(order.status())) return order;
        requireStatus(order, "WAITING_ACCEPTANCE");
        long resourceVersion = order.resourceVersion() + 1;
        db.update("UPDATE m3_work_order SET status='RESTORING',resource_version=?,version=version+1,updated_at=? WHERE id=?", resourceVersion, now(), id);
        enqueue(id, order.roomCode(), resourceVersion, "RELEASED", order.blockStartsAt());
        event(id, "RESTORE_REQUESTED", actor.username(), "验收通过，等待资源服务解除本工单限制"); return get(id, actor);
    }
    @Transactional
    public WorkOrder retry(UUID id, Actor actor) {
        WorkOrder order = locked(id);
        if (!access.dispatcher(actor, order.roomCode()) && !access.technician(actor, order)) throw ApiException.forbidden();
        requireStatus(order, "STARTING_REPAIR", "RESTORING");
        int changed = db.update("""
            UPDATE m3_resource_task SET state='PENDING',attempts=0,available_at=?,claim_token=NULL,lease_until=NULL,last_code=NULL
            WHERE work_order_id=? AND source_version=? AND (state IN ('MANUAL','RETRY') OR (state='PROCESSING' AND lease_until<=?))
            """, now(), id, order.resourceVersion(), now());
        if (changed == 0) throw ApiException.conflict("同步任务正在处理或已经排队，请稍后刷新");
        event(id, "SYNC_RETRY", actor.username(), "使用相同来源版本重试资源同步"); return get(id, actor);
    }
    public void event(UUID id, String type, String actor, String detail) {
        db.update("INSERT INTO m3_work_order_event(work_order_id,event_type,actor_username,detail,created_at) VALUES (?,?,?,?,?)", id, type, actor, detail, now());
    }
    private void enqueue(UUID id, String room, long version, String state, OffsetDateTime starts) {
        String reason = "工单 " + id + (state.equals("ACTIVE") ? " 维修下架" : " 验收解除");
        db.update("""
            INSERT INTO m3_resource_task(id,work_order_id,source_version,room_code,desired_state,starts_at,reason,state,available_at,created_at)
            VALUES (?,?,?,?,?,?,?,'PENDING',?,?)
            """, UUID.randomUUID(), id, version, room, state, starts, reason, now(), now());
    }
    private void version(WorkOrder order, long expected) {
        if (order.version() != expected) throw ApiException.conflict("工单已被其他操作更新，请刷新后重试");
    }
    private void requireStatus(WorkOrder order, String... states) {
        if (!Arrays.asList(states).contains(order.status())) throw ApiException.conflict("当前工单状态不允许此操作");
    }
}
