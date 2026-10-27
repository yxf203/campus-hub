package edu.campus.maintenance.escalation;

import java.time.Instant;
import edu.campus.maintenance.ApiException;
import org.springframework.stereotype.Service;

@Service
public class EscalationService {
    /** TODO(member6): 使用注入 Clock / 参数 now；按 start_deadline、repair_deadline 的 >= 边界升级。
     * 同阶段同级唯一，事务内保存升级与通知意图；重派单不能刷新截止时间。
     * STARTING_REPAIR 中的长时间同步故障也需可见；超时不能自动验收或解除资源。
     * 返回本次新升级数量。当前没有挂载定时器，避免把函数头当已实现功能运行。
     */
    public int escalateOverdue(Instant now) {
        throw ApiException.pending("超时升级");
    }
}
