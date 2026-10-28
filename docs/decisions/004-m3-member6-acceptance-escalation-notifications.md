# ADR-004 · M3成员6验收、升级与通知边界

日期：2026-10-28。状态：成员6本地实现选择，待成员5/组员审查；不是全组表决记录。

## 问题

成员5已交付 M3 的报修、派单、维修和 M1 来源受限下架/解除，并把 `acceptance`、`escalation`、`notifications` 保留为明确返回 501 的函数头。成员6需要在不改动 M1、identity、原路由/客户端/样式和其他成员源码的前提下补齐：

- 报修人验收、通过/驳回、评分评价，以及与成员5恢复函数的同事务交接；
- 派单 8 小时未开始、维修 24 小时未提交验收的超时升级，且同一阶段同一级只记录/通知一次；
- M1/M2/M3 通知意图的持久化、去重、可信收件地址、SMTP 投递、尝试与人工重试。

## 选择

### 验收评价

- 只有报修人可以验收；服务端校验真实会话、工单版本、`WAITING_ACCEPTANCE` 和报修人身份。
- 通过：必须给 1–5 分，评价可选；在同一事务内保存 `acceptance_passed/accepted_at/accepted_by/rating/evaluation` 和审计事件，再调用 `WorkOrderService.requestRestorationAfterAcceptance`。不直接写 `CLOSED`，M1 确认 RELEASED 后由成员5的 worker 完成。
- 不通过：必须填写原因且不能带评分；工单回到 `IN_REPAIR`，清空验收通过与评分字段，保留 `repair_summary` 和 M1 ACTIVE 来源。`repair_deadline` 重置为驳回时间 + `M3_REPAIR_WITHIN`（默认 24 小时），让维修人员继续处理后重新提交；历史通过审计事件保留。
- 验收通知在业务事务内入队；收件人为当前指派维修员，地址只从 M3 可信联系人表解析。

### 超时升级

- `ASSIGNED` 且 `start_deadline <= now`：记录 `START_OVERDUE`，层级 1。
- `IN_REPAIR` 且 `repair_deadline <= now`：记录 `REPAIR_OVERDUE`，层级 2。
- `STARTING_REPAIR` 且 `block_starts_at + M3_SYNC_STALLED_WITHIN <= now`：记录 `SYNC_STALLED`，层级 1，仅让长时间同步故障可见，不创建第二个资源命令。
- 升级接收人优先房间范围内 `MANAGER`，没有时回退 `DISPATCHER`；`room_code='*'` 必须是显式授权。没有接收人时仍写升级与审计，`notification_id` 为空并提示管理员配置。
- `m3_escalation` 的唯一键为 `(work_order_id, stage, level, deadline)`；同一截止窗口只记录/通知一次，驳回产生新截止时间后允许新窗口。升级只写升级层级和审计，不改变工单状态、不自动验收、不解除资源。
- 定时任务默认每分钟执行；函数接收 `Instant`，测试使用固定时钟验证边界。

### 通知投递

- 外部 API 只接受 `eventKey/type/recipientId/recipientUsername/subject/text`，不接受邮箱或来源字段。M1、M2 使用两枚独立 bearer；来源由匹配到的 token 决定。浏览器 SESSION/CSRF 不适用于该内部接口。
- `m3_notification` 先持久化 `(source, event_key)` 唯一意图，重复同内容返回同一条，同键不同内容返回 409。接收返回 202 只表示已持久化。
- SMTP 固定使用 `m3_notification_contact` 中管理员核验的邮箱；应用账号只有 SELECT 权限，浏览器与 M1/M2 都不能写联系人表。没有联系人时任务进入 `MANUAL/NO_TRUSTED_EMAIL`，不假报发送。
- 投递 worker 用短事务 `FOR UPDATE SKIP LOCKED` 领取并写租约，在事务外调用 transport，再记录 `SENT/RETRY/MANUAL`、尝试次数和退避。SMTP 语义为至少一次：崩溃窗口可能重复，不能承诺严格一次。
- SMTP 默认关闭；未配置传输时任务进入 `MANUAL/SMTP_NOT_CONFIGURED`。受信服务可通过 `/api/v1/m3/internal/notifications/{id}/retry` 人工重排；M1/M2 只能重排自己来源的任务，可选运维 token 可重排任意来源，但不能创建通知意图。
- 新增依赖仅为 M3 自己的 `spring-boot-starter-mail`；未改父 POM、M1/identity 或其他模块依赖。

## 数据与迁移

追加 `V015__create_m3_acceptance_notifications_escalation.sql`（合入 main 前为 V011，因与 M2 的 V011 重号改名，SQL 内容未改）：`m3_notification`、`m3_notification_contact`、`m3_escalation` 及受限授权。验收字段复用 V010 已有列，未修改 V010 或更早脚本。应用账号不获得联系人写权限、IAM 读权限、M1 写权限或 DDL。

## 代价与未完成项

- 没有人员/联系人管理页面；联系人由受信管理员 SQL 维护，失败通知目前通过数据库状态和受限重试接口处理。
- 没有实现真实 SMTP 收件箱验证、真实 M1/M2 生产调用、升级短信/即时通讯或严格一次投递。
- 浏览器自动化仍停在“待验收”，新增验收表单由前端单元测试和类型检查覆盖；完整验收浏览器链路需要后续实际执行。
- 人工评审、提交、PR、远程 CI、部署与回退仍未由本轮完成或声称完成。
