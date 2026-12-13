package edu.campus.maintenance.acceptance;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import edu.campus.maintenance.ApiException;
import edu.campus.maintenance.notifications.NotificationDeliveryService;
import edu.campus.maintenance.security.Actor;
import edu.campus.maintenance.workorder.AccessPolicy;
import edu.campus.maintenance.workorder.WorkOrder;
import edu.campus.maintenance.workorder.WorkOrderService;
import jakarta.validation.constraints.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Dispatcher acceptance, returned-repair handling and the separate 1-5 rating.
 *
 * <p>2026-12-08 increment: the dispatcher who owns the latest successful assignment decides whether
 * the repair passes. A pass only records the trusted acceptance result and hands off to
 * {@link WorkOrderService#requestRestorationAfterAcceptance}; it never writes CLOSED itself and no
 * longer requires a rating. The rating is a separate operation by the same dispatcher after the
 * pass, so an unfinished rating never blocks the result, the notification or the fault removal.</p>
 *
 * <p>Orders created before the dispatcher fields existed (dispatcher_id IS NULL) keep the historical
 * reporter acceptance, including its combined rating, until they are re-dispatched.</p>
 */
@Service
public class AcceptanceService {
    public record Decision(@Min(1) long expectedVersion, @NotNull Boolean passed,
        @Min(1) @Max(5) Integer rating, @Size(max = 1000) String evaluation) {}
    public record Rating(@Min(1) long expectedVersion, @Min(1) @Max(5) int rating) {}
    private final JdbcTemplate db;
    private final WorkOrderService orders;
    private final AccessPolicy access;
    private final NotificationDeliveryService notifications;
    private final Duration repairWithin;
    public AcceptanceService(JdbcTemplate db, WorkOrderService orders, AccessPolicy access,
        NotificationDeliveryService notifications,
        @Value("${m3.repair-within:24h}") Duration repairWithin) {
        if (repairWithin.isZero() || repairWithin.isNegative())
            throw new IllegalArgumentException("repair-within must be positive");
        this.db = db; this.orders = orders; this.access = access;
        this.notifications = notifications; this.repairWithin = repairWithin;
    }

    /**
     * Runs in one transaction with the trusted acceptance record, audit event, notification intents
     * and the member-5 restoration handoff. A rejection keeps the current M1 ACTIVE source, returns
     * the order to the same assignee/dispatcher chain and starts a new repair deadline.
     */
    @Transactional
    public WorkOrder acceptAndEvaluate(UUID id, Decision decision, Actor actor) {
        WorkOrder order = orders.locked(id);
        boolean legacyReporter = order.dispatcherId() == null;
        requireAcceptor(order, actor);
        if (order.version() != decision.expectedVersion())
            throw ApiException.conflict("工单已被其他操作更新，请刷新后重试");
        if (!"WAITING_ACCEPTANCE".equals(order.status()))
            throw ApiException.conflict("当前工单不在待验收状态");
        if (decision.passed() == null) throw ApiException.invalid("请选择验收结果");
        Integer rating = decision.rating();
        if (rating != null && (rating < 1 || rating > 5)) throw ApiException.invalid("评分应为 1–5 分");
        if (rating != null && !legacyReporter)
            throw ApiException.invalid("新版工单请先完成验收，再单独提交 1–5 分评分");
        String evaluation = normalize(decision.evaluation());
        if (evaluation != null && evaluation.length() > 1000) throw ApiException.invalid("验收评价不能超过 1000 字");
        OffsetDateTime now = orders.now();
        if (Boolean.TRUE.equals(decision.passed())) {
            if (legacyReporter && rating == null) throw ApiException.invalid("验收通过时请填写 1–5 分评分");
            if (legacyReporter)
                db.update("""
                    UPDATE m3_work_order SET acceptance_passed=true,accepted_at=?,accepted_by=?,rating=?,
                      rating_by=?,rated_at=?,evaluation=?,version=version+1,updated_at=? WHERE id=?
                    """, now, actor.id(), rating, actor.id(), now, evaluation, now, id);
            else
                db.update("""
                    UPDATE m3_work_order SET acceptance_passed=true,accepted_at=?,accepted_by=?,evaluation=?,
                      version=version+1,updated_at=? WHERE id=?
                    """, now, actor.id(), evaluation, now, id);
            String detail = "验收通过" + (rating == null ? "" : "，评分 " + rating + " 分")
                + (evaluation == null ? "" : "，评价：" + evaluation);
            orders.event(id, "ACCEPTANCE_PASSED", actor.username(), detail, acceptanceMetadata(order, actor, evaluation));
            notifyTechnician(order, "M3_ACCEPTANCE_PASSED", "工单验收通过",
                "工单 " + id + "（房间 " + order.roomCode() + "）已由派单人验收通过。"
                    + (evaluation == null ? "" : "评价：" + evaluation), ":PASS");
            // Same transaction: persists the RESTORING intent only after the trusted pass record exists.
            return orders.requestRestorationAfterAcceptance(id, actor);
        }
        if (evaluation == null) throw ApiException.invalid("验收不通过时请填写原因，便于维修人员继续处理");
        if (rating != null) throw ApiException.invalid("验收不通过时不能提交评分");
        OffsetDateTime nextRepairDeadline = now.plus(repairWithin);
        db.update("""
            UPDATE m3_work_order SET status='IN_REPAIR',acceptance_passed=false,accepted_at=NULL,accepted_by=NULL,
              rating=NULL,rating_by=NULL,rated_at=NULL,evaluation=NULL,repair_deadline=?,version=version+1,updated_at=?
            WHERE id=?
            """, nextRepairDeadline, now, id);
        orders.event(id, "ACCEPTANCE_REJECTED", actor.username(), "验收不通过，退回维修：" + evaluation,
            acceptanceMetadata(order, actor, evaluation));
        notifyTechnician(order, "M3_ACCEPTANCE_REJECTED", "工单验收未通过",
            "工单 " + id + "（房间 " + order.roomCode() + "）验收未通过，请继续维修。原因：" + evaluation,
            ":REJECT:" + (order.version() + 1));
        return orders.get(id, actor);
    }

    /**
     * The same dispatcher records 1-5 points after a trusted pass. Replaying the same value is a
     * no-op so a lost response never creates a second rating; a different value is a conflict.
     * A rating never changes the acceptance result, the fault advisory or the delivered messages.
     */
    @Transactional
    public WorkOrder rate(UUID id, Rating input, Actor actor) {
        WorkOrder order = orders.locked(id);
        requireAcceptor(order, actor);
        if (!order.acceptancePassed() || order.acceptedAt() == null)
            throw ApiException.conflict("验收尚未通过，暂不能评分");
        if (order.rating() != null) {
            if (order.rating() == input.rating()) return orders.get(id, actor);
            throw ApiException.conflict("本工单已由你评分，不能重复提交不同分值");
        }
        if (order.version() != input.expectedVersion())
            throw ApiException.conflict("工单已被其他操作更新，请刷新后重试");
        OffsetDateTime now = orders.now();
        db.update("""
            UPDATE m3_work_order SET rating=?,rating_by=?,rated_at=?,version=version+1,updated_at=? WHERE id=?
            """, input.rating(), actor.id(), now, now, id);
        orders.event(id, "RATED", actor.username(), "维修评分 " + input.rating() + " 分");
        return orders.get(id, actor);
    }

    private void requireAcceptor(WorkOrder order, Actor actor) {
        if (order.dispatcherId() == null) {
            if (actor.id() != order.reporterId()) throw ApiException.forbidden();
            return;
        }
        if (actor.id() != order.dispatcherId() || !access.dispatcher(actor, order.roomCode()))
            throw ApiException.forbidden();
    }
    private Map<String, Object> acceptanceMetadata(WorkOrder order, Actor actor, String evaluation) {
        var metadata = new LinkedHashMap<String, Object>();
        metadata.put("reporterId", order.reporterId());
        metadata.put("assignedUsername", order.assignedUsername());
        metadata.put("dispatcherId", order.dispatcherId());
        metadata.put("dispatcherUsername", actor.username());
        metadata.put("evaluation", evaluation);
        return metadata;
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
