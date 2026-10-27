# M2 教室查询、申请与本人回执

已按用户明确任务实现五个 /api/v1/m2 API。M2Controller 处理 HTTP；M2Access 读取可信身份并校验权限；ClassroomService 检查范围/时段/政策/占用；ApplicationService 原子保存申请与 SUBMITTED 事件，并处理幂等及本人回执；M2Validation/M2Errors 统一输入和错误。

复用 identity 的 Session/CSRF，使用 V011 的 M2 表和三个 M1 只读视图，不修改 M1 业务状态。提交固定为 PENDING_REVIEW / NOT_REQUESTED；不实现最终审批或占用。

后续同学复用 applicationId 和当前表结构。审批 UPDATE 权限、重复审批事件键和严格不抢占占用接口需另行实现/迁移，不能直接改写已应用 V011。契约在 contracts/modules/m2-approval.openapi.yaml，交接在 docs/m2-implementation-guide.md（路径均相对仓库根）。
