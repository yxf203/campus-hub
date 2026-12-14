# ADR-005 · M3成员6 派单人验收、后补评分与公共铃铛

日期：2026-12-08。状态：成员6本地实现选择，待成员5与组员审查；不是全组表决记录。

## 问题

12 月 8 日增量把验收决定权从报修人交给实际派单人，要求“先验收、再评分”，并让 M3 工单事件进入公共通知 D，铃铛同时统计本人 M3 待办。成员5已交付派单、外修代录、直接开工、公开故障摘要与报修事件回放，并在交接说明中把以下三件事留给成员6：

- `WorkOrderController.accept` / `AcceptanceService.acceptAndEvaluate` 仍是“报修人验收且必须评分”，新工单被临时挡在 409；
- 工单事件只写 M3 自己的邮件通知意图，没有接入 D 的站内收件箱，也没有本人待办数；
- 前端验收表单固定按报修人显示，通过时必须同时评分，铃铛只合计 M2 审批待办。

## 选择

### 验收与评分分离

- 新工单（`dispatcher_id` 非空）由**该单最近一次成功派单的账号**验收：服务端在事务内锁工单，校验 `expectedVersion`、`WAITING_ACCEPTANCE`、`dispatcher_id == actor.id()` 以及 `AccessPolicy.dispatcher(actor, roomCode)`。其他同房间派单人、报修人、维修员都被拒绝（403）。
- 通过：只记录 `acceptance_passed/accepted_at/accepted_by/evaluation` 与审计事件，不再要求评分；同一事务调用成员5的 `requestRestorationAfterAcceptance`，由它决定直接 `CLOSED` 或排队解除本单历史来源。报修提示在通过时移除。
- 驳回：必须填写原因，不能带评分；工单回到 `IN_REPAIR`，保留原派单人与原经办人链路，`repair_deadline` 重置为驳回时间 + `M3_REPAIR_WITHIN`。
- 评分：新增 `POST /api/v1/m3/work-orders/{id}/rating`（`expectedVersion` + 1–5 分）。要求同一派单账号、已有可信通过记录；同一分值重放返回当前工单且不升版本，不同分值返回 409，因此重复提交不会产生第二条评分。评分只写 `rating/rating_by/rated_at` 与审计事件，不改变验收结果、故障提示或已发送的消息。
- 历史工单（`dispatcher_id IS NULL`）保留原报修人验收表单与“通过必须评分”的旧规则，直到按正常派单补齐字段。这与成员5交接第 5 条一致，避免把未记录派单人的旧单改成无法验收。

### 工单事件进入公共通知 D

- `WorkOrderService.event(...)` 现在是唯一的业务事件写入点，在同一事务里返回自增事件 id，并调用成员6的 `BellNotifier` 生成 D 意图。事件键为 `M3:WORK_ORDER_EVENT:<event id>`，D 按来源/事件键/接收人/类型去重，返修后再次提交验收会自然产生新的事件 id 与新提醒。
- 接收人遵循增量表：报修回执给报修人；待派单给该房间派单范围账号；派单/重派给校内维修员或外修经办人，并给学生进度、给原经办人“已转出”；开工与完工给学生进度；提交完工给该单派单人待验收提醒；驳回给返修人原因并给学生进度；通过给报修人与经办人结果；撤销给学生回执并提醒经办人；超时升级按既有升级接收人同时写邮件意图与铃铛。
- D 用数字用户 ID 收件，M3 不读取 IAM 表。`m3_identity_link` 只由两类可信来源写入：M3 每次通过 `/auth/me` 确认身份后记录该会话的 `username -> id`，或受信管理员用 SQL 预置。没有映射的接收人不编造 id，出站行保持 `PENDING`（`last_code=RECIPIENT_UNRESOLVED`），直到映射出现后再发送。
- `m3_bell_notification` 是出站表，与业务同事务落库；`BellDeliveryService` 用短事务领取、在事务外调用 D 的受限接口 `POST /api/v1/internal/notifications/M3`（来源 bearer，默认空即不发送）。202 才写 `SENT`；409/400/401/403 转 `MANUAL`；网络错误与 5xx 退避重试，超过 `M3_BELL_MAX_ATTEMPTS` 转 `MANUAL`。至少一次投递，D 本身按事件键去重。
- 站内收件箱（D）与 M3 自己的 SMTP 投递是两条独立通道，分别验收；202 只代表入队，不代表已读或已发送。

### 铃铛待办与直达

- 新增 `GET /api/v1/m3/todos/summary` 返回 `{todoCount}`：范围内待派单（`REPORTED`/`ASSIGNED`）、本人派出且待验收、本人承接且未完工（含外修经办）三类未完成工单。
- 前端 `useNotifications` 合计 M3 待办；未读清零后仍有待办时红点保留。M3 服务不可用时保留上次已知值，不伪报 0，也不把整个铃铛标成错误，避免只有 M2 的环境被 M3 拖垮。
- D 通知的 `targetPath` 为 `/app/m3/orders/{id}`，打开后 M3 页面按当前身份重新请求详情，无权限仍然返回 404/403。

## 数据与迁移

追加全局迁移 `V019__m3_acceptance_rating_and_bell_outbox.sql`（合入 main 前因主线占用 V017/V018 而重编号）：

- `m3_work_order` 增加 `rating_by`、`rated_at` 与“有评分必须有评分时间”的检查；旧数据按 `accepted_by/accepted_at` 回填评分人。
- 新表 `m3_identity_link`（用户名唯一、`user_id>0`、来源 `SESSION|ADMIN`）。
- 新表 `m3_bell_notification`（事件键+接收人+类型唯一、`state PENDING/RETRY/SENT/MANUAL`、尝试次数、可用时间、脱敏错误码、D 目标字段）。
- 未修改 V010/V015/V016 或任何已应用脚本；应用账号只获得这两张新表的必要权限，仍无 IAM 读权限、M1 写权限与 DDL。

## 代价与未完成项

- 没有人员映射维护页面；账号第一次进入 M3 前，其 D 通知会保持待发。管理员可用受信 SQL 预置 `m3_identity_link`。
- 没有实现 D 的故障注入页面；失败重试只通过数据库状态观察，`retry(...)` 仅作为服务内方法，未开浏览器接口。
- 浏览器端只扩展了 M3 页面的验收/评分表单与深链，未在真实 D + SMTP 环境中做端到端截图；真实 SMTP、真实跨服务投递与人工评审仍需在目标环境执行。
- 本轮未改动 M1/M2 业务源码；铃铛合计 M3 待办属于成员6被指派的跨模块接入，只改了通知 store 的合计逻辑与展示文案。
