# M2 / M3 迁移编号整合 · 2026-10-27

用户明确授权在 M2 分支同步 main、处理冲突并重编号；保留 main 已合入的 M3 V010，M2 的四份 SQL **只改文件名，不改内容**。

| 原 M2 版本 | 新统一版本 | 文件 |
| --- | --- | --- |
| V010 | V011 | V011__create_m2_classroom_application.sql |
| V011 | V012 | V012__create_m2_approval_extension.sql |
| V012 | V013 | V013__m2_applicant_withdrawal.sql |
| V013 | V014 | V014__create_public_notifications.sql |

V001–V009 和 M3 V010 均不变。旧交接、测试报告、提交中提到的 M2 旧编号属于当时事实，请用上表对应；不能拿旧编号直接定位现在的文件。当前审批、生命周期、公共通知交接及局部 Agent 规则已更新引用。迁移内部历史注释保留，以便 SQL 内容与校验和保持一致。

## 追加：M3 成员6脚本改号 V011 → V015 · 2026-10-28

把 M3 工作分支合入 `main` 时发现，该分支新增的 `V011__create_m3_acceptance_notifications_escalation.sql` 与上表的 M2 V011 重号。按同一规则处理：M3 脚本 **只改文件名，不改内容**，改为 `V015__create_m3_acceptance_notifications_escalation.sql`。

| 原 M3 版本 | 新统一版本 | 文件 |
| --- | --- | --- |
| V011 | V015 | V015__create_m3_acceptance_notifications_escalation.sql |

此后完整顺序为 V001–V015：V010 = M3 报修，V011–V014 = M2，V015 = M3 验收/通知/升级。M3 侧 README、ADR-004、需求基线/任务分解、风险登记、测试计划与交付说明中的旧编号已同步；未更新的历史测试报告与 AI 工作日志保留原编号作为当时事实。已执行旧 M3 V011 的库按上文“已执行旧编号的库”同样处理，不要对其 repair 或直接追加新脚本。


## 三类数据库的处理

- **新库**：按现有开发说明建受限角色和数据库，用迁移账号执行 `mvn -N -Pmigrate flyway:migrate`，再执行 `flyway:validate`。完整顺序是 V001–V014；重复 migrate 应为零新增。
- **已执行 main/M3 V010 的库**：校验已有历史后可追加 M2 V011–V014；不要对版本号做 repair。本轮用独立目标 V010 → 最新的迁移验证此路径。
- **已经执行旧 M2 V010–V013 的库**：不能直接运行新迁移或一键启动。先停止指向它的应用，保留旧数据库和旧分支提交（a9d6864）作恢复依据，另建开发库并按新顺序初始化/生成合成数据。不删除旧库，不更改 `flyway_schema_history`，不执行 clean/repair/baseline 来掩盖历史差异。若团队必须保留旧业务数据，应另行设计并评审数据迁移方案；本轮没有做自动搬迁。

本机旧 PostgreSQL 集群及 campus_e2e 等数据保留在忽略目录；新验证集群为 `.local/merged-main-postgres`、端口 55434，与旧集群 55432 隔离。这些路径和端口只是本机验证记录，不是其他成员必须采用的配置。运行旧库的历史构建与新库不能混用迁移脚本。

## 可重复的浏览器验证

`scripts/seed-approval-demo.ps1` 和 `scripts/test-m2-notifications.ps1` 新增 `-DatabasePort`（默认 55432，兼容原调用）。在**已建立对应受限角色的新隔离集群**上，可运行：

```powershell
./scripts/test-m2-notifications.ps1 -SkipBuild -IncludeExistingFrontend -DatabasePort 55434
```

脚本仍限定 localhost 和 campus_notification_test，不允许任意业务库；审核账号凭据只生成/读取忽略目录。该参数同步传给种子和 Playwright 的数据库断言，避免服务与断言连接不同的集群。

## 合作边界与交接

M1 / M3 业务源码和 SQL 内容不修改。冲突仅为 docs/handover.md 的追加记录，已同时保留两组内容。M3 保持其独立构建、服务和前端入口，不在本次集成中改成主工程模块。共享通知 D 不声称已取代 M3 未实现的成员6通知。

PR #3 继续使用，不创建替代 PR。新提交和检查通过后仍须实际人员评审最新审批/通知及迁移改动；旧提交的批准不代表已经审阅新增功能。没有代组员批准或发送评审消息。
