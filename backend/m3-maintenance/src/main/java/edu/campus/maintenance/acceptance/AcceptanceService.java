package edu.campus.maintenance.acceptance;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.UUID;
import edu.campus.maintenance.ApiException;
import edu.campus.maintenance.notifications.NotificationDeliveryService;
import edu.campus.maintenance.security.Actor;
import edu.campus.maintenance.workorder.WorkOrder;
import edu.campus.maintenance.workorder.WorkOrderService;
import jakarta.validation.constraints.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Reporter acceptance and evaluation. A pass is the only path that may request resource restoration. */
@Service
public class AcceptanceService {
    public record Decision(@Min(1) long expectedVersion, @NotNull Boolean passed,
        @Min(1) @Max(5) Integer rating, @Size(max = 1000) String evaluation) {}
    private final JdbcTemplate db;
    private final WorkOrderService orders;
    private final NotificationDeliveryService notifications;
    private final Duration repairWithin;
    public AcceptanceService(JdbcTemplate db, WorkOrderService orders, NotificationDeliveryService notifications,
        @Value("${m3.repair-within:24h}") Duration repairWithin) {
        if (repairWithin.isZero() || repairWithin.isNegative())
            throw new IllegalArgumentException("repair-within must be positive");
        this.db = db; this.orders = orders; this.notifications = notifications; this.repairWithin = repairWithin;
    }
    /**
     * Runs in one transaction with the trusted acceptance record, audit event, notification intent and
     * the member-5 restoration handoff. A rejection preserves the current M1 ACTIVE source and starts a
     * new repair deadline; it never releases the room or records an acceptance pass.
     */
    @Transactional
    public WorkOrder acceptAndEvaluate(UUID id, Decision decision, Actor actor) {
        WorkOrder order = orders.locked(id);
        if (actor.id() != order.reporterId()) throw ApiException.forbidden();
        if (order.version() != decision.expectedVersion())
            throw ApiException.conflict("工单已被其他操作更新，请刷新后重试");
        if (!"WAITING_ACCEPTANCE".equals(order.status()))
            throw ApiException.conflict("当前工单不在待验收状态");
        if (decision.passed() == null) throw ApiException.invalid("请选择验收结果");
        Integer rating = decision.rating();
        if (rating != null && (rating < 1 || rating > 5)) throw ApiException.invalid("评分应为 1–5 分");
        String evaluation = normalize(decision.evaluation());
        if (evaluation != null && evaluation.length() > 1000) throw ApiException.invalid("验收评价不能超过 1000 字");
        OffsetDateTime now = orders.now();
        if (Boolean.TRUE.equals(decision.passed())) {
            if (rating == null) throw ApiException.invalid("验收通过时请填写 1–5 分评分");
            db.update("""
                UPDATE m3_work_order SET acceptance_passed=true,accepted_at=?,accepted_by=?,rating=?,evaluation=?,
                  version=version+1,updated_at=? WHERE id=?
                """, now, actor.id(), rating, evaluation, now, id);
            String detail = "验收通过，评分 " + rating + " 分"
                + (evaluation == null ? "" : "，评价：" + evaluation);
            orders.event(id, "ACCEPTANCE_PASSED", actor.username(), detail);
            notifyTechnician(order, "M3_ACCEPTANCE_PASSED", "工单验收通过",
                "工单 " + id + "（房间 " + order.roomCode() + "）已由报修人验收通过，评分 " + rating + " 分。"
                    + (evaluation == null ? "" : "评价：" + evaluation), ":PASS");
            // Same transaction: persists the RESTORING intent only after the trusted pass record exists.
            return orders.requestRestorationAfterAcceptance(id, actor);
        }
        if (evaluation == null) throw ApiException.invalid("验收不通过时请填写原因，便于维修人员继续处理");
        if (rating != null) throw ApiException.invalid("验收不通过时不能提交评分");
        OffsetDateTime nextRepairDeadline = now.plus(repairWithin);
        db.update("""
            UPDATE m3_work_order SET status='IN_REPAIR',acceptance_passed=false,accepted_at=NULL,accepted_by=NULL,
              rating=NULL,evaluation=NULL,repair_deadline=?,version=version+1,updated_at=? WHERE id=?
            """, nextRepairDeadline, now, id);
        orders.event(id, "ACCEPTANCE_REJECTED", actor.username(), "验收不通过，退回维修：" + evaluation);
        notifyTechnician(order, "M3_ACCEPTANCE_REJECTED", "工单验收未通过",
            "工单 " + id + "（房间 " + order.roomCode() + "）验收未通过，请继续维修。原因：" + evaluation,
            ":REJECT:" + (order.version() + 1));
        return orders.get(id, actor);
    }
    private void notifyTechnician(WorkOrder order, String type, String subject, String text, String suffix) {
        if (order.assignedUsername() == null || order.assignedUsername().isBlank()) return;
        notifications.enqueueFromM3("M3:ACCEPTANCE:" + order.id() + suffix, type,
            order.assignedUsername(), subject, text);
    }
    private String normalize(String value) {
        if (value == null) return null;
        String text = value.strip();
        return text.isEmpty() ? null : text;
    }
}
