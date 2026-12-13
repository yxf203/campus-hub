package edu.campus.maintenance.notifications;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import edu.campus.maintenance.workorder.WorkOrder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Turns a committed M3 work-order event into durable public-inbox (D) intents in the same business
 * transaction. Recipients follow the 2026-12-08 increment table: the reporter, the dispatched
 * technician or external-repair coordinator, the dispatcher who must accept, and the room's
 * dispatch staff when a new order is waiting to be classified.
 *
 * <p>The event key is the persisted {@code m3_work_order_event.id}, so a retried business operation
 * reuses the same key and a rejection followed by a new completion produces a new reminder.</p>
 */
@Service
public class BellNotifier {
    static final String OBJECT_TYPE = "M3_WORK_ORDER";
    private static final DateTimeFormatter TIME = DateTimeFormatter
        .ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.of("Asia/Shanghai"));
    private final JdbcTemplate db;
    private final Clock clock;
    private final IdentityLink links;
    public BellNotifier(JdbcTemplate db, Clock clock, IdentityLink links) {
        this.db = db; this.clock = clock; this.links = links;
    }

    /** Runs inside the caller's transaction; it never calls D and never changes the work order. */
    public void publish(long eventId, UUID orderId, String eventType, Map<String, Object> metadata) {
        WorkOrder order = db.query("SELECT * FROM m3_work_order WHERE id=?", WorkOrder::map, orderId)
            .stream().findFirst().orElse(null);
        if (order == null) return;
        String key = "M3:WORK_ORDER_EVENT:" + eventId;
        String reporter = order.reporterUsername();
        String assignee = text(metadata.get("assignedUsername"));
        if (assignee == null) assignee = order.assignedUsername();
        String dispatcher = text(metadata.get("dispatcherUsername"));
        if (dispatcher == null) dispatcher = order.dispatcherUsername();
        switch (eventType) {
            case "REPORTED" -> {
                add(key, reporter, order.reporterId(), "M3_REPAIR_SUBMITTED", "报修已提交 · 待定级",
                    "工单 " + order.id() + "（房间 " + order.roomCode() + "）已上报，等待工作人员定级派单。", order);
                for (String name : names(metadata.get("dispatchUsernames")))
                    add(key, name, null, "M3_DISPATCH_PENDING", "有待派单的报修",
                        "房间 " + order.roomCode() + " 有新报修：" + order.title()
                            + "。工单 " + order.id() + " 等待派单定级。", order);
            }
            case "ASSIGNED" -> {
                String provider = text(metadata.get("externalProvider"));
                String target = provider == null ? "校内维修员 " + assignee : provider + "（校内经办 " + assignee + "）";
                String priority = "URGENT".equals(order.priority()) ? "紧急" : "普通";
                add(key, assignee, null, "M3_REPAIR_ASSIGNED", "新的维修任务",
                    "工单 " + order.id() + "（房间 " + order.roomCode() + "）已派给你：" + order.title()
                        + "。承修方：" + target + "，紧急程度：" + priority
                        + "。请在 " + TIME.format(deadline(order.startDeadline())) + " 前开始维修。", order);
                add(key, reporter, order.reporterId(), "M3_REPAIR_ASSIGNED", "报修已派单",
                    "报修 " + order.id() + "（房间 " + order.roomCode() + "）已派单，承修方："
                        + target + "，紧急程度：" + priority + "。", order);
                String previous = text(metadata.get("previousAssignedUsername"));
                if (previous != null && !previous.equals(assignee))
                    add(key, previous, null, "M3_REPAIR_TRANSFERRED", "工单已转出",
                        "工单 " + order.id() + "（房间 " + order.roomCode() + "）已重派给 " + target
                            + "，你不再需要处理。", order);
            }
            case "REPAIR_STARTED" ->
                add(key, reporter, order.reporterId(), "M3_REPAIR_PROGRESS", "维修已开始",
                    "报修 " + order.id() + "（房间 " + order.roomCode() + "）已开始维修。", order);
            case "REPAIR_SUBMITTED" -> {
                add(key, reporter, order.reporterId(), "M3_REPAIR_PROGRESS", "维修已提交完工",
                    "报修 " + order.id() + "（房间 " + order.roomCode() + "）维修已提交完工，等待验收。", order);
                if (dispatcher != null)
                    add(key, dispatcher, null, "M3_ACCEPTANCE_PENDING", "待你验收",
                        "你派出的工单 " + order.id() + "（房间 " + order.roomCode() + "）已提交完工，"
                            + "请到场确认处理结果并验收。", order);
            }
            case "ACCEPTANCE_REJECTED" -> {
                String reason = text(metadata.get("evaluation"));
                String tail = reason == null ? "。" : "。原因：" + reason;
                if (assignee != null)
                    add(key, assignee, null, "M3_ACCEPTANCE_REJECTED", "验收未通过，需返修",
                        "工单 " + order.id() + "（房间 " + order.roomCode() + "）验收未通过，由 "
                            + actor(metadata) + " 退回维修" + tail, order);
                add(key, reporter, order.reporterId(), "M3_REPAIR_PROGRESS", "报修已退回返修",
                    "报修 " + order.id() + "（房间 " + order.roomCode() + "）验收未通过，已退回维修" + tail, order);
            }
            case "ACCEPTANCE_PASSED" -> {
                add(key, reporter, order.reporterId(), "M3_ACCEPTANCE_PASSED", "维修验收通过",
                    "报修 " + order.id() + "（房间 " + order.roomCode() + "）验收通过。", order);
                if (assignee != null)
                    add(key, assignee, null, "M3_ACCEPTANCE_PASSED", "验收通过",
                        "工单 " + order.id() + "（房间 " + order.roomCode() + "）验收通过。", order);
            }
            case "CANCELLED" -> {
                add(key, reporter, order.reporterId(), "M3_REPAIR_CANCELLED", "报修已撤销",
                    "报修 " + order.id() + "（房间 " + order.roomCode() + "）已撤销。", order);
                if (assignee != null)
                    add(key, assignee, null, "M3_REPAIR_CANCELLED", "工单已撤销",
                        "工单 " + order.id() + "（房间 " + order.roomCode() + "）已被报修人撤销，无需继续处理。", order);
            }
            case "ESCALATED" -> {
                // Only a timeout with a configured scoped recipient publishes an inbox item; the
                // escalation row itself is still recorded when no recipient exists.
                String target = text(metadata.get("targetUsername"));
                String stage = text(metadata.get("stage"));
                String description = text(metadata.get("description"));
                if (target != null)
                    add(key, target, null, "M3_ESCALATION_" + (stage == null ? "OVERDUE" : stage),
                        "工单处理超时",
                        "工单 " + order.id() + "（房间 " + order.roomCode() + "）"
                            + (description == null ? "已超过处理时限" : description)
                            + "，请在 M3 中跟进。", order);
            }
            default -> { }
        }
    }

    private void add(String eventKey, String username, Long recipientId, String type, String title,
        String content, WorkOrder order) {
        if (username == null || username.isBlank()) return;
        OffsetDateTime now = OffsetDateTime.ofInstant(clock.instant().truncatedTo(
            java.time.temporal.ChronoUnit.MICROS), ZoneOffset.UTC);
        Long resolved = recipientId;
        if (resolved == null) resolved = links.resolve(username);
        db.update("""
            INSERT INTO m3_bell_notification(id,event_key,recipient_id,recipient_username,type,title,content,
              object_type,object_id,target_path,occurred_at,state,attempts,available_at,created_at)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,'PENDING',0,?,?)
            ON CONFLICT (event_key,recipient_username,type) DO NOTHING
            """, UUID.randomUUID(), eventKey, resolved, username, type, clip(title, 160), clip(content, 2000),
            OBJECT_TYPE, order.id().toString(), "/app/m3/orders/" + order.id(), now, now, now);
    }
    private String actor(Map<String, Object> metadata) {
        String name = text(metadata.get("dispatcherUsername"));
        return name == null ? "派单人" : name;
    }
    private OffsetDateTime deadline(OffsetDateTime value) { return value == null ? clock.instant().atOffset(ZoneOffset.UTC) : value; }
    private static String text(Object value) {
        if (value == null) return null;
        String text = value.toString().strip();
        return text.isEmpty() ? null : text;
    }
    @SuppressWarnings("unchecked")
    private static List<String> names(Object value) {
        if (!(value instanceof List<?> list)) return List.of();
        List<String> names = new ArrayList<>();
        for (Object item : list) if (item != null && !item.toString().isBlank()) names.add(item.toString().strip());
        return names;
    }
    private static String clip(String value, int max) { return value.length() <= max ? value : value.substring(0, max); }
}
