# 成员5交付与操作入口

代码根目录：`/Users/louis/code/campus-hub`。本地分支：`codex/m3-member5-workorders`。AI没有commit或push，由成员本人检查并上传。

| 材料             | 路径                                                                            |
| ---------------- | ------------------------------------------------------------------------------- |
| 启动/配置/验证   | [M3后端README](../backend/m3-maintenance/README.md)                             |
| 前端入口         | [M3前端README](../frontend/src/features/m3/README.md)                           |
| 需求基线         | [m3-baseline](requirements/m3-baseline.md)                                      |
| 两人分工与依赖   | [m3-task-breakdown](requirements/m3-task-breakdown.md)                          |
| 架构选择         | [ADR-003](decisions/003-m3-member5-boundary.md)                                 |
| 测试点与真实结果 | [m3-test-plan](testing/m3-test-plan.md)                                         |
| AI协作记录       | [m3-member5](ai-worklog/m3-member5.md)                                          |
| 风险/讨论问题    | [m3-register](risks/m3-register.md)                                             |
| API              | [m3-maintenance.openapi.yaml](../contracts/modules/m3-maintenance.openapi.yaml) |

成员6入口位于`backend/m3-maintenance/src/main/java/edu/campus/maintenance/`的`acceptance`、`escalation`、`notifications`三个目录。当前函数明确抛501，没有填充业务实现。恢复函数位于`workorder/WorkOrderService.java`的`requestRestorationAfterAcceptance`；只能在保存真实验收通过记录的同一事务中调用。

## 上传GitHub

先让迁移维护者核对V010与其他分支是否冲突，并由本人审查变更；这不是AI已经完成的评审。以下命令只暂存本轮明确文件，不使用`git add .`，不包含密钥/工具/数据库/构建产物：

```sh
cd /Users/louis/code/campus-hub
git status --short --branch
git diff --check
git diff -- docs/handover.md backend/m3-maintenance/README.md frontend/src/features/m3/README.md
git add backend/m3-maintenance frontend/src/features/m3 \
  frontend/tests/m3-api.test.ts frontend/tests/m3-policy.test.ts \
  frontend/vite.m3.config.ts frontend/playwright.m3.config.ts \
  database/migrations/V010__create_m3_maintenance.sql \
  contracts/modules/m3-maintenance.openapi.yaml \
  docs/requirements/m3-baseline.md docs/requirements/m3-task-breakdown.md \
  docs/decisions/003-m3-member5-boundary.md docs/risks/m3-register.md \
  docs/ai-worklog/m3-member5.md docs/testing/m3-test-plan.md \
  docs/m3-delivery.md docs/handover.md scripts/m3 .github/workflows/m3.yml
git diff --cached --check
git diff --cached --stat
# 阅读确认暂存内容后，再由本人提交
git commit -m "feat(M3-WO-001): implement member5 repair workflow and M1 synchronization"
git push -u origin codex/m3-member5-workorders
```

然后在GitHub用该分支向`main`发起PR，由成员6或指定非作者评审。不要用force push，不需要直接改远端main。建议PR描述：

> 实现M3报修、范围内派单、维修记录/完工提交、未开始撤销，以及M1来源受限下架/解除的持久化同步。保留成员6验收/升级/通知函数头，当前不伪装成功。新增V010、M3独立构建/前端入口与测试过程材料，其他成员源码保持原样。验证和遗留项见docs/testing/m3-test-plan.md；人工验收、V010认领、正式部署仍待完成。

完成提交、真实Review和课堂讨论后，把实际commit/PR/CI链接与讨论结果追加到本组材料，不预先填写批准人或伪造上传历史。
