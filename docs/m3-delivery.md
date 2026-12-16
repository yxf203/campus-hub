# C组M3交付与操作入口

> M3 的持续集成已并入 [Campus CI](testing/campus-ci.md)。模块测试、真实 M1 接口联调、报修浏览器验收分别显示。下方保留早期分工和交付记录。

代码根目录：当前 Windows 工作区 `C:\Users\dell\Desktop\lab\campus-hub`；本地分支：`codex/m3-member5-workorders`。AI没有commit或push，由成员本人检查并上传。

| 材料             | 路径                                                                            |
| ---------------- | ------------------------------------------------------------------------------- |
| 启动/配置/验证   | [M3后端README](../backend/m3-maintenance/README.md)                             |
| 前端入口         | [M3前端README](../frontend/src/features/m3/README.md)                           |
| 需求基线         | [m3-baseline](requirements/m3-baseline.md)                                      |
| 两人分工与依赖   | [m3-task-breakdown](requirements/m3-task-breakdown.md)                          |
| 架构选择         | [ADR-003](decisions/003-m3-member5-boundary.md)、[ADR-004](decisions/004-m3-member6-acceptance-escalation-notifications.md) |
| 测试点与真实结果 | [m3-test-plan](testing/m3-test-plan.md)                                         |
| AI协作记录       | [m3-member5](ai-worklog/m3-member5.md)、[m3-member6](ai-worklog/m3-member6.md)   |
| 风险/讨论问题    | [m3-register](risks/m3-register.md)                                             |
| API              | [m3-maintenance.openapi.yaml](../contracts/modules/m3-maintenance.openapi.yaml) |

成员5入口位于`workorder/`与`integration/`；成员6入口位于`backend/m3-maintenance/src/main/java/edu/campus/maintenance/`的`acceptance`、`escalation`、`notifications`三个目录。验收评价、超时升级、通知接收/投递已经实现，新增表在 `database/migrations/V015__create_m3_acceptance_notifications_escalation.sql`（合入 main 前为 V011，因与 M2 的 V011 重号改名，SQL 内容未改）。恢复函数位于`workorder/WorkOrderService.java`的`requestRestorationAfterAcceptance`；只能在保存真实验收通过记录的同一事务中调用。决策与边界见[ADR-004](decisions/004-m3-member6-acceptance-escalation-notifications.md)。

2026-12-08 成员6增量：派单人验收、后补评分（`acceptance/AcceptanceService.java`）、公共铃铛事件与本人待办（`notifications/BellNotifier.java`、`notifications/BellDeliveryService.java`、`notifications/IdentityLink.java`）、`GET /api/v1/m3/todos/summary`。追加迁移 `database/migrations/V019__m3_acceptance_rating_and_bell_outbox.sql`（主线已先使用 V017/V018，合入前重编号）；D 的投递令牌使用 `M3_D_NOTIFICATION_TOKEN`，需与 D 进程的 `D_NOTIFICATION_M3_TOKEN` 一致。决策见[ADR-005](decisions/005-m3-member6-acceptance-rating-bell.md)。

## 上传GitHub

先让迁移维护者核对V010/V015与其他分支是否冲突，并由本人审查变更；这不是AI已经完成的评审。以下命令只暂存本轮明确文件，不使用`git add .`，不包含密钥/工具/数据库/构建产物：

```sh
cd "C:/Users/dell/Desktop/lab/campus-hub"
git status --short --branch
git diff --check
git diff -- docs/handover.md backend/m3-maintenance/README.md frontend/src/features/m3/README.md
git add backend/m3-maintenance frontend/src/features/m3 \
  frontend/tests/m3-api.test.ts frontend/tests/m3-policy.test.ts \
  frontend/vite.m3.config.ts frontend/playwright.m3.config.ts \
  database/migrations/V010__create_m3_maintenance.sql \
  database/migrations/V015__create_m3_acceptance_notifications_escalation.sql \
  contracts/modules/m3-maintenance.openapi.yaml \
  docs/requirements/m3-baseline.md docs/requirements/m3-task-breakdown.md \
  docs/decisions/003-m3-member5-boundary.md \
  docs/decisions/004-m3-member6-acceptance-escalation-notifications.md \
  docs/risks/m3-register.md \
  docs/ai-worklog/m3-member5.md docs/ai-worklog/m3-member6.md \
  docs/testing/m3-test-plan.md \
  docs/m3-delivery.md docs/handover.md scripts/m3
git diff --cached --check
git diff --cached --stat
# 阅读确认暂存内容后，再由本人提交
git commit -m "feat(M3-EXT): add acceptance, escalation and durable notifications"
git push -u origin codex/m3-member5-workorders
```

然后在GitHub用该分支向`main`发起PR，由成员6或指定非作者评审。不要用force push，不需要直接改远端main。建议PR描述：

> 实现M3报修、范围内派单、维修记录/完工提交、未开始撤销，以及M1来源受限下架/解除的持久化同步。成员6已补验收评价、超时升级和通知持久化/SMTP适配；验收通过才同事务调用恢复函数，升级不自动验收，通知接收只表示持久化。新增V010/V015（合入 main 前为 V011，因与 M2 的 V011 重号已改名）、M3独立构建/前端入口与测试过程材料，其他成员源码保持原样。验证和遗留项见docs/testing/m3-test-plan.md；新增测试尚未在本机执行，人工验收、V010/V015认领、真实SMTP与正式部署仍待完成。

完成提交、真实Review和课堂讨论后，把实际commit/PR/CI链接与讨论结果追加到本组材料，不预先填写批准人或伪造上传历史。
