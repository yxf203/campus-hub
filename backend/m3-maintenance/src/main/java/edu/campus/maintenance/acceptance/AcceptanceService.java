package edu.campus.maintenance.acceptance;

import java.util.UUID;
import edu.campus.maintenance.ApiException;
import edu.campus.maintenance.security.Actor;
import edu.campus.maintenance.workorder.WorkOrder;
import jakarta.validation.constraints.*;
import org.springframework.stereotype.Service;

/** 成员6实现入口。当前无验收副作用，不会提前解除 M1 限制。 */
@Service
public class AcceptanceService {
    public record Decision(@Min(1) long expectedVersion, @NotNull Boolean passed,
        @Min(1) @Max(5) Integer rating, @Size(max=1000) String evaluation) {}

    /** TODO(member6): 在同一事务中锁定工单，验证报修人、WAITING_ACCEPTANCE 和版本。
     * 通过：保存 acceptance_passed/accepted_at/accepted_by/rating/evaluation 与审计事件，
     * 再调用 WorkOrderService.requestRestorationAfterAcceptance(id, actor)。
     * 不通过：回到 IN_REPAIR、清理本次验收字段，保留本工单的 M1 ACTIVE 来源，不直接解除。
     * 拒绝空评价规则及评分是否必填由成员6补充并记录，重试不得重复评价或重复升级来源版本。
     */
    public WorkOrder acceptAndEvaluate(UUID id, Decision decision, Actor actor) {
        throw ApiException.pending("验收评价");
    }
}
