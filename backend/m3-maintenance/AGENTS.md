# C 组报修规则

继承根和父目录 AGENTS.md。本目录已收到成员5的明确开发任务，当前实现状态以本目录 README 和 docs/requirements/m3-baseline.md 为准。

- 成员5负责报修、派单、维修、M1下架/解除；成员6的 acceptance、escalation、notifications 已实现验收评价、超时升级和通知持久化/SMTP 适配。未完成或未验证的能力必须保持关闭/如实标记，不假报成功。
- 验收通过必须与可信验收记录、审计、通知意图和 `requestRestorationAfterAcceptance` 在同一事务；驳回回 `IN_REPAIR` 并保留 ACTIVE 来源。超时升级只记录和通知，不自动验收、不解除资源。
- 保留现有项目结构和其他成员源码。共享查询仅限M1房间的四个约定字段；M1状态写入只能通过既有HTTP契约，禁止跨后端导入Repository或读取IAM/Session表。
- 迁移全部追加 database/migrations，全局编号先核对，不改已应用脚本，不在模块内另建迁移目录。应用使用受限campus_m3；服务不能自动迁移或自授人员权限。
- 下架确认前不能IN_REPAIR；真实验收通过且解除确认前不能CLOSED。HTTP在事务外，任务/状态/审计同事务持久化。重试保持UUID、来源版本和载荷，不能解除整个房间的全部来源。
- 保护功能必须检查当前身份、房间范围、指派关系、状态/版本及CSRF。成员6接验收时在同事务内调用requestRestorationAfterAcceptance，禁止直接写CLOSED。
- 构建与测试用独立-f入口，见README。单元/集成测试自建临时PostgreSQL，不连接已有开发/共享库；报告实际命令和结果，人工评审与远程CI不能预先声称通过。
