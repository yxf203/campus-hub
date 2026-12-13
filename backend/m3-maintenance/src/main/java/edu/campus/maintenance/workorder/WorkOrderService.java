package edu.campus.maintenance.workorder;

import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import edu.campus.maintenance.ApiException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.campus.maintenance.security.Actor;
import jakarta.validation.constraints.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WorkOrderService {
    public record Report(@NotBlank @Size(max=64) String roomCode, @NotBlank @Size(max=120) String title,
        @NotBlank @Size(max=3000) String description) {}
    public record Change(@Min(1) long expectedVersion) {}
    public record Assignment(@Min(1) long expectedVersion,
        @NotBlank @Pattern(regexp="NORMAL|URGENT") String priority,
        @NotBlank @Pattern(regexp="INTERNAL|EXTERNAL") String assignmentType,
        @NotBlank @Size(max=64) String assignedUsername,
        @Size(max=200) String externalProvider) {}
    public record RepairNote(@Min(1) long expectedVersion, @NotBlank @Size(max=3000) String note) {}
    public record Detail(WorkOrder order, List<Map<String, Object>> events, List<Map<String, Object>> resourceTasks) {}
    private final JdbcTemplate db;
    private final AccessPolicy access;
    private final Clock clock;
    private final Duration startWithin;
    private final Duration repairWithin;
    private final FaultAdvisories faults;
    private final ObjectMapper json;
    private final edu.campus.maintenance.notifications.BellNotifier bell;
    public WorkOrderService(JdbcTemplate db, AccessPolicy access, Clock clock,
        FaultAdvisories faults, ObjectMapper json,
        edu.campus.maintenance.notifications.BellNotifier bell,
        @Value("${m3.start-within:8h}") Duration startWithin,
        @Value("${m3.repair-within:24h}") Duration repairWithin) {
        if (startWithin.isZero() || startWithin.isNegative() || repairWithin.isZero() || repairWithin.isNegative()) {
            throw new IllegalArgumentException("M3 repair deadlines must be positive");
        }
        this.db = db;
        this.access = access;
        this.clock = clock;
        this.faults = faults;
        this.json = json;
        this.bell = bell;
        this.startWithin = startWithin;
        this.repairWithin = repairWithin;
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
    public List<WorkOrder> list(Actor actor, int limit, int offset, boolean awaitingMyAcceptance) {
        if (limit < 1 || limit > 100 || offset < 0) throw ApiException.invalid("每页应为 1–100 条，偏移量不能为负");
        return db.query("""
            SELECT w.* FROM m3_work_order w
            WHERE ((NOT ? AND w.reporter_id=?) OR EXISTS (
              SELECT 1 FROM m3_staff_scope s WHERE s.username=? AND s.room_code IN (w.room_code,'*') AND
                (s.role IN ('DISPATCHER','MANAGER') OR (s.role='TECHNICIAN' AND
                  (w.assignment_type IS DISTINCT FROM 'EXTERNAL' AND w.assigned_username=s.username
                   OR w.status IN ('REPORTED','ASSIGNED') OR w.dispatcher_id=?)))
            ))
            AND (NOT ? OR (w.dispatcher_id=? AND w.status='WAITING_ACCEPTANCE'))
            ORDER BY w.created_at DESC, w.id LIMIT ? OFFSET ?
            """, WorkOrder::map, awaitingMyAcceptance, actor.id(), actor.username(), actor.id(),
            awaitingMyAcceptance, actor.id(), limit, offset);
    }
    /**
     * Work orders that still need the caller: dispatch work in scope, dispatched-by-me acceptance,
     * and my own repair or external-repair coordination. The bell counts this after read, so a read
     * notice never hides an open task.
     */
    public long todoCount(Actor actor) {
        return db.queryForObject("""
            SELECT count(*) FROM m3_work_order w
            WHERE (w.status IN ('REPORTED','ASSIGNED') AND EXISTS (
                     SELECT 1 FROM m3_staff_scope s WHERE s.username=? AND s.room_code IN (w.room_code,'*')))
               OR (w.status='WAITING_ACCEPTANCE' AND w.dispatcher_id=?)
               OR (w.status IN ('ASSIGNED','STARTING_REPAIR','IN_REPAIR') AND w.assigned_username=? AND EXISTS (
                     SELECT 1 FROM m3_staff_scope s WHERE s.username=? AND s.room_code IN (w.room_code,'*')
                       AND s.role IN ('TECHNICIAN','MANAGER')))
            """, Long.class, actor.username(), actor.id(), actor.username(), actor.username());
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
    public record Room(String roomCode, String name, String buildingCode) {}
    public record Assignees(List<String> technicians, List<String> externalCoordinators) {}

    public List<Room> rooms(Actor actor) {
        if (!access.mayReport(actor)) throw ApiException.forbidden();
        return db.query("""
            SELECT room_code, name, left(room_code,2) AS building_code FROM m1_room WHERE active
              AND left(room_code,2) IN ('JA','JB')
              AND (department_code IS NULL OR department_code=?) ORDER BY room_code
            """, (row, index) -> new Room(row.getString("room_code"), row.getString("name"),
                row.getString("building_code")), actor.departmentCode());
    }
    public List<String> technicians(String room, Actor actor) {
        return assignees(room, actor).technicians();
    }
    public Assignees assignees(String room, Actor actor) {
        access.dispatch(actor, room);
        return new Assignees(scopedUsernames(room, "TECHNICIAN"), scopedUsernames(room, "MANAGER"));
    }
    private List<String> scopedUsernames(String room, String role) {
        return db.queryForList("""
            SELECT DISTINCT username FROM m3_staff_scope WHERE role=? AND room_code IN (?, '*') ORDER BY username
            """, String.class, role, room);
    }
    @Transactional
    public WorkOrder report(Report input, String key, Actor actor) {
        if (!access.mayReport(actor)) throw ApiException.forbidden();
        if (key == null || !key.matches("[A-Za-z0-9._:-]{1,128}")) throw ApiException.invalid("请提供有效的 Idempotency-Key");
        db.queryForList("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", actor.id() + ":" + key);
        var existing = db.query("SELECT * FROM m3_work_order WHERE reporter_id=? AND request_key=?", WorkOrder::map, actor.id(), key);
        String room = input.roomCode().strip(), title = input.title().strip(), description = input.description().strip();
        if (room.isEmpty() || title.isEmpty() || description.isEmpty()) throw ApiException.invalid("房间、标题和故障描述不能为空");
        if (!existing.isEmpty()) {
            WorkOrder order = existing.getFirst();
            if (!order.roomCode().equals(room) || !order.title().equals(title) || !order.description().equals(description))
                throw ApiException.conflict("同一提交标识不能用于不同报修内容");
            return order;
        }
        if (db.queryForObject("""
            SELECT count(*) FROM m1_room WHERE room_code=? AND active AND left(room_code,2) IN ('JA','JB')
              AND (department_code IS NULL OR department_code=?)
            """, Long.class, room, actor.departmentCode()) != 1)
            throw ApiException.invalid("房间不存在、已停用、不在本期楼宇或不在你的可报修范围内");
        UUID id = UUID.randomUUID();
        OffsetDateTime now = now();
        db.update("""
            INSERT INTO m3_work_order(id,reporter_id,reporter_username,request_key,room_code,title,description,
              public_fault_summary,status,created_at,updated_at)
            VALUES (?,?,?,?,?,?,?,?,'REPORTED',?,?)
            """, id, actor.id(), actor.username(), key, room, title, description, title, now, now);
        List<String> dispatchers = db.queryForList("""
            SELECT DISTINCT username FROM m3_staff_scope WHERE room_code IN (?, '*') ORDER BY username
            """, String.class, room);
        event(id, "REPORTED", actor.username(), "提交故障报修",
            Map.of("reporterId", actor.id(), "dispatchUsernames", dispatchers));
        WorkOrder order = get(id, actor);
        faults.recordReport(order);
        return order;
    }
    @Transactional
    public WorkOrder assign(UUID id, Assignment input, Actor actor) {
        WorkOrder order = locked(id);
        access.dispatch(actor, order.roomCode());
        version(order, input.expectedVersion());
        requireStatus(order, "REPORTED", "ASSIGNED");
        String assignee = input.assignedUsername().strip();
        boolean external = "EXTERNAL".equals(input.assignmentType());
        String provider = input.externalProvider() == null ? null : input.externalProvider().strip();
        if (external && (provider == null || provider.isEmpty()))
            throw ApiException.invalid("请填写实际外修人员或承修单位");
        if (!external && provider != null) throw ApiException.invalid("校内派单无需填写外修承修方");
        if (!access.has(assignee, external ? "MANAGER" : "TECHNICIAN", order.roomCode()))
            throw ApiException.invalid(external ? "请选择有该房间权限的物业负责人" : "维修人员没有该房间的维修授权");
        OffsetDateTime now = now();
        db.update("""
            UPDATE m3_work_order SET status='ASSIGNED', assigned_username=?, assigned_at=COALESCE(assigned_at,?),
              start_deadline=COALESCE(start_deadline,?), priority=?, priority_decided_at=?, dispatcher_id=?,
              dispatcher_username=?, assignment_type=?, external_provider=?, version=version+1, updated_at=? WHERE id=?
            """, assignee, now, now.plus(startWithin), input.priority(), now, actor.id(), actor.username(),
            input.assignmentType(), provider, now, id);
        var metadata = new LinkedHashMap<String, Object>();
        metadata.put("dispatcherId", actor.id());
        metadata.put("reporterId", order.reporterId());
        metadata.put("priority", input.priority());
        metadata.put("assignmentType", input.assignmentType());
        metadata.put("assignedUsername", assignee);
        metadata.put("previousAssignedUsername", order.assignedUsername());
        metadata.put("externalProvider", provider);
        String target = external ? "校外承修 " + provider + "（校内经办 " + assignee + "）" : "校内维修员 " + assignee;
        event(id, "ASSIGNED", actor.username(),
            ("REPORTED".equals(order.status()) ? "派单给 " : "重派给 ") + target
                + ("URGENT".equals(input.priority()) ? " · 紧急" : " · 普通"), metadata);
        return get(id, actor);
    }
    @Transactional
    public WorkOrder start(UUID id, Change input, Actor actor) {
        WorkOrder order = locked(id);
        access.repair(actor, order);
        version(order, input.expectedVersion());
        requireStatus(order, "ASSIGNED");
        if (order.dispatcherId() == null) throw ApiException.conflict("请先按新规则重新派单并定级");
        OffsetDateTime now = now();
        db.update("""
            UPDATE m3_work_order SET status='IN_REPAIR', repair_started_at=?, repair_deadline=?,
              version=version+1, updated_at=? WHERE id=?
            """, now, now.plus(repairWithin), now, id);
        event(id, "REPAIR_STARTED", actor.username(), "登记开始维修", repairMetadata(order));
        return get(id, actor);
    }
    @Transactional
    public WorkOrder addRepairNote(UUID id, RepairNote input, Actor actor) {
        WorkOrder order = locked(id); access.repair(actor, order); version(order, input.expectedVersion()); requireStatus(order, "IN_REPAIR");
        String note = input.note().strip(); if (note.isEmpty()) throw ApiException.invalid("维修记录不能为空");
        db.update("UPDATE m3_work_order SET repair_summary=?,version=version+1,updated_at=? WHERE id=?", note, now(), id);
        event(id, "REPAIR_NOTE", actor.username(), note, repairMetadata(order));
        return get(id, actor);
    }
    @Transactional
    public WorkOrder submit(UUID id, Change input, Actor actor) {
        WorkOrder order = locked(id); access.repair(actor, order); version(order, input.expectedVersion()); requireStatus(order, "IN_REPAIR");
        if (order.repairSummary() == null || order.repairSummary().isBlank()) throw ApiException.conflict("请先填写实际维修记录");
        OffsetDateTime now = now();
        db.update("UPDATE m3_work_order SET status='WAITING_ACCEPTANCE',submitted_at=?,version=version+1,updated_at=? WHERE id=?", now, now, id);
        var metadata = repairMetadata(order);
        metadata.put("dispatcherId", order.dispatcherId());
        metadata.put("dispatcherUsername", order.dispatcherUsername());
        String summary = order.dispatcherId() == null ? "维修完工，等待报修人验收" : "维修完工，待派单人验收";
        event(id, "REPAIR_SUBMITTED", actor.username(), summary, metadata);
        return get(id, actor);
    }
    @Transactional
    public WorkOrder cancel(UUID id, Change input, Actor actor) {
        WorkOrder order = locked(id);
        if (actor.id() != order.reporterId()) throw ApiException.forbidden();
        version(order, input.expectedVersion()); requireStatus(order, "REPORTED", "ASSIGNED");
        db.update("UPDATE m3_work_order SET status='CANCELLED',version=version+1,updated_at=? WHERE id=?", now(), id);
        var metadata = new LinkedHashMap<String, Object>();
        metadata.put("assignedUsername", order.assignedUsername());
        metadata.put("reporterId", order.reporterId());
        event(id, "CANCELLED", actor.username(), "报修人撤销尚未开始维修的工单", metadata);
        return get(id, actor);
    }

    /**
     * Member 6 calls this inside the acceptance transaction after persisting a verified pass.
     * Advisory-only orders close immediately. Orders with historical sources queue a
     * source-specific release and wait for M1 confirmation.
     */
    @Transactional
    public WorkOrder requestRestorationAfterAcceptance(UUID id, Actor actor) {
        WorkOrder order = locked(id);
        if (order.dispatcherId() == null) {
            // Historical orders lack reliable dispatcher identity.
            if (actor.id() != order.reporterId()) throw ApiException.forbidden();
        } else if (actor.id() != order.dispatcherId() || !access.dispatcher(actor, order.roomCode())) {
            throw ApiException.forbidden();
        }
        if (!order.acceptancePassed() || order.acceptedAt() == null || order.acceptedBy() == null || order.acceptedBy() != actor.id())
            throw ApiException.conflict("尚无可信的验收通过记录，不能关闭工单");
        if (Set.of("RESTORING", "CLOSED").contains(order.status())) return order;
        requireStatus(order, "WAITING_ACCEPTANCE");
        if (order.resourceVersion() == 0) {
            db.update("UPDATE m3_work_order SET status='CLOSED',version=version+1,updated_at=? WHERE id=?", now(), id);
            event(id, "CLOSED", actor.username(), "验收通过，工单完成");
            return get(id, actor);
        }
        long resourceVersion = order.resourceVersion() + 1;
        db.update("UPDATE m3_work_order SET status='RESTORING',resource_version=?,version=version+1,updated_at=? WHERE id=?", resourceVersion, now(), id);
        enqueue(id, order.roomCode(), resourceVersion, "RELEASED", order.blockStartsAt());
        event(id, "RESTORE_REQUESTED", actor.username(), "验收通过，等待资源服务解除本工单限制"); return get(id, actor);
    }
    @Transactional
    public WorkOrder retry(UUID id, Actor actor) {
        WorkOrder order = locked(id);
        if (!access.dispatcher(actor, order.roomCode()) && !access.canRepair(actor, order)) throw ApiException.forbidden();
        requireStatus(order, "STARTING_REPAIR", "RESTORING");
        int changed = db.update("""
            UPDATE m3_resource_task SET state='PENDING',attempts=0,available_at=?,claim_token=NULL,lease_until=NULL,last_code=NULL
            WHERE work_order_id=? AND source_version=? AND (state IN ('MANUAL','RETRY') OR (state='PROCESSING' AND lease_until<=?))
            """, now(), id, order.resourceVersion(), now());
        if (changed == 0) throw ApiException.conflict("同步任务正在处理或已经排队，请稍后刷新");
        event(id, "SYNC_RETRY", actor.username(), "使用相同来源版本重试资源同步"); return get(id, actor);
    }
    private Map<String, Object> repairMetadata(WorkOrder order) {
        var metadata = new LinkedHashMap<String, Object>();
        metadata.put("reporterId", order.reporterId());
        metadata.put("assignedUsername", order.assignedUsername());
        metadata.put("assignmentType", order.assignmentType());
        metadata.put("externalProvider", order.externalProvider());
        return metadata;
    }
    public void event(UUID id, String type, String actor, String detail) {
        event(id, type, actor, detail, Map.of());
    }
    /**
     * Persists the audit event and, in the same transaction, the public-inbox intents derived from it.
     * The generated id is the stable notification event key used by member 6's D outbox.
     */
    public long event(UUID id, String type, String actor, String detail, Map<String, Object> metadata) {
        String payload;
        try {
            payload = json.writeValueAsString(metadata);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize M3 event metadata", e);
        }
        Long eventId = db.queryForObject("""
            INSERT INTO m3_work_order_event(work_order_id,event_type,actor_username,detail,created_at,metadata)
            VALUES (?,?,?,?,?,?::jsonb) RETURNING id
            """, Long.class, id, type, actor, detail, now(), payload);
        bell.publish(eventId == null ? 0L : eventId, id, type, metadata);
        return eventId == null ? 0L : eventId;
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
