# C 组 M3 · 物业报修

本轮需求以 [12 月 8 日 M3 增量](../../docs/requirements/changes/m3-repair-and-booking.md) 为准。成员 5 交付学生与员工入口、楼宇选房、派单定级、外修代录、直接开工、公开故障摘要与跨模块报修登记事件。成员 6 已接入新版派单人验收与后补评分、公共铃铛事件与本人待办、通过后的关单/资源恢复交接。现有邮件、超时任务及历史资源同步仍可运行。

## 成员 6 增量现状（2026-12-08）

### 派单和经办人

- `POST /api/v1/m3/work-orders/{id}/assign` 接收 `expectedVersion`、`priority`、`assignmentType`、`assignedUsername`，外修另带 `externalProvider`。工单上的 `dispatcherId` 和 `dispatcherUsername` 指向最近一次成功派单的真实账号。 `priorityDecidedAt` 是该次判定时间。开工前重派保留首次开工截止时间，也保留之前的派单事件。
- `assignmentType=INTERNAL` 时，`assignedUsername` 是校内维修员。 `EXTERNAL` 时，它是有当房间 `MANAGER` 授权的校内经办人，`externalProvider` 是外部人员或单位。例子中 A 派单、B 代录、厂家维修。B 可以提交完工，A 是验收人。开工前由 C 成功重派后，验收人是 C。
- `GET /api/v1/m3/work-orders?awaitingMyAcceptance=true` 可列出本人派出、仍在范围内且待验收的工单，按权限过滤后分页。

### 验收、评分和关单（已实现）

1. `POST /api/v1/m3/work-orders/{id}/acceptance` 由该单**最近一次成功派单的账号**调用：事务内锁工单，校验 `expectedVersion`、`WAITING_ACCEPTANCE`、`dispatcherId == actor.id()` 和 `AccessPolicy.dispatcher(actor, roomCode)`。报修人、其他同房间派单人、维修员均返回 403。`dispatcher_id IS NULL` 的历史单保留原报修人验收与“通过必须评分”的旧规则。
2. 通过时只记录 `acceptancePassed`、`acceptedBy`、`acceptedAt`、可选 `evaluation` 和业务审计，随后**同一事务**调用 `WorkOrderService.requestRestorationAfterAcceptance(id, actor)`；该函数复核已持久化的验收人。
3. `resourceVersion == 0` 的工单由该函数直接进入 `CLOSED`，不会创建 M1 任务。历史工单的资源版本大于零时，只排队解除该工单 UUID 对应的 M1 来源，收到确认后关单。报修提示在验收通过时移除，其他独立停用保持原状态。
4. 驳回必须填写原因、不能带分；工单回到 `IN_REPAIR`，保留原派单人与原经办人链路，`repair_deadline` 重置为驳回时间 + `M3_REPAIR_WITHIN`（默认 24 小时）。
5. 评分是独立操作：`POST /api/v1/m3/work-orders/{id}/rating`（`expectedVersion` + 1–5 分）。要求同一派单账号、已有可信通过记录；同一分值重放返回当前工单且不升版本，不同分值 409，因此重复提交不会生成第二条评分。评分不改变验收结果、故障提示或已发送消息，未评分也不阻塞关单。
6. 历史已开工工单通常没有可靠结构化派单账号，保留既有报修人验收与来源恢复路径。历史仍在待派单或已派但未开工的工单通过正常派单补齐新字段，再按新规则开工。若团队需要将历史已开工工单改由派单人验收，由成员 6 和组长先确认历史身份认定方式。

### 工单事件与公共铃铛（已实现）

工单业务和事件在同一事务保存。`WorkOrderService.event(...)` 返回 `m3_work_order_event.id`，并以 `M3:WORK_ORDER_EVENT:<id>` 作为 D 的稳定事件键；返修后再次提交会写入新事件与新提醒。SQL 的 `metadata` 属于 M3 服务端内部数据，工单详情仍返回原事件标识、类型、人、说明与时间。

| 成员 5 写入的事件 | 对接时可使用的快照 |
| --- | --- |
| `REPORTED` | `reporterId`、`dispatchUsernames` |
| `ASSIGNED` | `dispatcherId`、`reporterId`、`priority`、`assignmentType`、`assignedUsername`、`previousAssignedUsername`、`externalProvider` |
| `REPAIR_STARTED`、`REPAIR_NOTE` | `reporterId`、`assignedUsername`、`assignmentType`、`externalProvider` |
| `REPAIR_SUBMITTED` | 同开工快照，另有 `dispatcherId` 和 `dispatcherUsername` |
| `CANCELLED` | `reporterId`、`assignedUsername` |
| `ACCEPTANCE_PASSED`、`ACCEPTANCE_REJECTED` | `reporterId`、`assignedUsername`、`dispatcherId`、`dispatcherUsername`、`evaluation` |

- 收件人：报修回执给报修人；待派单给该房间派单范围账号；派单/重派给校内维修员或外修经办人，同时给学生进度、给原经办人“已转出”；开工、完工给学生进度；提交完工给该单派单人待验收提醒；驳回给返修人原因并给学生进度；通过给报修人与经办人结果；撤销给学生回执并提醒经办人；超时升级按现有升级接收人（优先 `MANAGER`、回退 `DISPATCHER`）同时发邮件意图与铃铛。
- `BellNotifier` 在同一事务写入 `m3_bell_notification`；`BellDeliveryService` 用短事务领取、事务外调用 D 的 `POST /api/v1/internal/notifications/M3`（来源 bearer `M3_D_NOTIFICATION_TOKEN`，并与 D 进程的 `D_NOTIFICATION_M3_TOKEN` 一致；留空则不发送、行保持 `PENDING`）。202 才写 `SENT`；409/400/401/403 转 `MANUAL`；网络错误与 5xx 退避重试，超过 `M3_BELL_MAX_ATTEMPTS` 转 `MANUAL`。至少一次投递，D 按来源/事件键/接收人/类型去重。
- D 用数字用户 ID 收件，M3 不读取 IAM/会话表。`m3_identity_link` 只由已验证的 `/auth/me` 会话或受信管理员 SQL 写入；没有映射的接收人不编造 id，行保持 `PENDING`（`last_code=RECIPIENT_UNRESOLVED`），映射出现后再发送。
- `GET /api/v1/m3/todos/summary` 返回 `{todoCount}`：范围内待派单、本人派出待验收、本人承接未完工（含外修经办）三类未完成工单。前端铃铛合计该值；只有 M2 的环境里 M3 不可用时保留上次已知值，不伪报 0。
- D 通知的 `targetPath` 为 `/app/m3/orders/{id}`，打开后 M3 按当前身份重新校验详情权限。
- 站内收件箱（D）与 M3 自己的 SMTP 投递是两条独立通道，分别验收；202 只代表入队，不代表已读或已发送。

### M1、M2 对接故障摘要与报修登记

- `GET /api/v1/m3/fault-advisories?roomCode=JA101&roomCode=JB101` 复用会话。按调用者的房间可见范围返回尚未解决问题的 `roomCode`、`faultSummary`、`reportedAt`。单次 1–100 个房间。新单标题是公开摘要，表单已提示预约用户可见，完整描述、报修人数据与内部记录仍走工单权限。历史未迁移公开摘要的在修单显示通用提示。
- `GET /api/v1/m3/internal/fault-report-events?after=0&limit=50` 供 M1、M2 各自轮询，复用已存在且互相独立的 `M3_NOTIFY_M1_TOKEN`、`M3_NOTIFY_M2_TOKEN`。每页返回 `events` 与 `nextCursor`。报修事件随工单同事务落库，重复提交只登记一次，分页可重放。两个消费者分别保存游标，先持久化消费结果再推进游标。事件字段为 `eventId`、`roomCode`、`faultSummary`、`occurredAt`。
- M1/M2 根据 `occurredAt` 查找事件发生时同房间有效、尚未结束的已成立预约，按事件、预约和收件人去重，通过各自来源的 D 接口发预约提醒。当前接口已经可供消费，M1/M2 页面显示和消息发布由各模块接入后联合验收。

本轮验证命令和已执行结果见 [增量测试记录](../../docs/testing/m3-test-plan.md#2026-12-08-成员-5-增量验证)。

## 文件入口

| 内容                                    | 路径                                                                                                                                             |
| --------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------ |
| 核心业务                                | `src/main/java/edu/campus/maintenance/workorder/WorkOrderService.java`                                                                           |
| M1 HTTP 客户端与持久化同步              | `src/main/java/edu/campus/maintenance/integration/`                                                                                              |
| 成员6实现                              | `acceptance/AcceptanceService.java`、`escalation/EscalationService.java`、`notifications/NotificationDeliveryService.java`、`notifications/NotificationController.java`、`notifications/SmtpNotificationTransport.java`、`notifications/BellNotifier.java`、`notifications/BellDeliveryService.java`、`notifications/IdentityLink.java` |
| 新迁移                                  | `../../database/migrations/V010__create_m3_maintenance.sql`、`V015__create_m3_acceptance_notifications_escalation.sql`、`V016__m3_repair_increment.sql`、`V019__m3_acceptance_rating_and_bell_outbox.sql`（并行主线已先占用 V017/V018）                                                                                      |
| 接口契约                                | `../../contracts/modules/m3-maintenance.openapi.yaml`                                                                                            |
| 前端                                    | `../../frontend/src/features/m3/`                                                                                                                |
| 需求、分工、风险、AI记录、测试与Git说明 | `../../docs/requirements/m3-baseline.md`、`m3-task-breakdown.md`，以及 `../../docs/m3-delivery.md` 的链接                                        |

## 本机运行工具

在当前分支的项目根目录执行。若继续使用此前 Mac 原工作区的工具，可在终端临时设置：

```sh
export JAVA_HOME="/Users/louis/code/campus-hub/.tools/jdk-21.0.13+9/Contents/Home"
export PATH="$JAVA_HOME/bin:/Users/louis/code/campus-hub/.tools/apache-maven-3.9.11/bin:/Users/louis/code/campus-hub/.tools/node/bin:$PATH"
```

其他电脑按根 README 准备 Java 21、Maven 3.9、Node 24 即可。工具不会随 Git 上传。当前电脑的 Maven 下载缓存和代理设置位于 `.local/m3`；如网络需要系统代理，在下列 Maven 命令中额外加入 `-s /Users/louis/code/campus-hub/.local/m3/maven-settings.xml -Dmaven.repo.local=/Users/louis/code/campus-hub/.local/m3/m2`，不要把本机代理设置提交给全组。

## 无需配置现有数据库的验证与演示

```sh
# 仅构建现有服务；不运行种子，不连接开发库
mvn -f backend/pom.xml package -DskipTests
# 自建临时 PostgreSQL 18.3；测试结束销毁；包含独立 M1 jar 的真实 HTTP 测试
mvn -f backend/m3-maintenance/pom.xml -Preal-m1 verify dependency:build-classpath -Dmdep.outputFile=target/test-classpath.txt
npm --prefix frontend ci --no-fund --no-audit
npm --prefix frontend test
npm --prefix frontend run build -- --config vite.m3.config.ts
cd frontend
npx playwright install chromium
cd ..
node scripts/m3/browser-test.mjs
```

浏览器脚本自行启动临时数据库、真实 identity/M1/M3 与前端，使用合成账号完成“报修→派单→开始维修→记录→提交验收”；结束后停止自己启动的进程。端口为 15173/18080/18081/18083，发现占用会退出，不停止已有进程。测试报告在 `frontend/playwright-report/m3/`，日志在 `.local/m3/` 和 `target/`，全部忽略提交。此脚本不是共享开发数据库的初始化工具。

## 接入已有开发环境

1. identity 与 M1 按原说明运行；数据库管理员创建普通 LOGIN 角色 `campus_m3`，交互式设置独立密码，并授予 campus 的 CONNECT。不要设置 SUPERUSER、CREATEROLE 或 CREATEDB。
2. 合入前确认全局迁移版本 **V019** 与并行分支无冲突；主线已先使用 V017（共享楼宇）和 V018（M2 报修游标），M3 成员 6 迁移据此重编号为 V019。用原迁移方式执行全部待迁移；不手动改历史脚本，不清空数据。新服务不自动迁移。
3. 用表所有者/迁移账号执行 `scripts/m3/grant-application.sql`。它仅授予 M3 自有表的必要权限和 M1 房间四个字段的只读权限；如果角色在 V010 前已创建，迁移也会执行这些授权。原 CI 不创建 M3 角色时仍能运行 V010。
4. 参考本目录 `.env.example` 在本机私有配置中填入 `M3_DB_*`、至少32字节随机 `M3_CSRF_SECRET`，以及 M1/M3 两个进程共享的独立 `M1_M3_TOKEN`。M1 需要重启读取新环境值。不得复用 M2 token。若要让 M1/M2 投递通知，再分别配置独立的 `M3_NOTIFY_M1_TOKEN`、`M3_NOTIFY_M2_TOKEN`（各自至少32字节，不能相同）；未配置时内部通知接收接口拒绝服务凭据。可选的 `M3_NOTIFY_OPS_TOKEN` 只用于人工重排失败投递，不能创建通知意图。
5. 根据真实登录用户名，在 **M3 自有** `m3_staff_scope` 中由管理员配置调度员/维修员及房间范围。具有 workspace 权限且未配置 M3 员工范围的账号可报修；后端另查有效房间及院系范围。员工和兼任账号进入工作人员流程。升级接收人优先取该房间 `MANAGER`，没有时回退 `DISPATCHER`；没有配置时升级仍会记录并写审计，但不发送通知。
6. 通知收件地址只能由受信管理员写入 **M3 自有** `m3_notification_contact`；浏览器和 M1/M2 请求都不能直接指定邮箱。SMTP 默认关闭，未开启时任务会进入 `MANUAL`，不会声称已发送。管理员用迁移/运维账号执行：

```sql
INSERT INTO m3_notification_contact(username, email, updated_at)
VALUES ('实际登录用户名', '已核验邮箱', now())
ON CONFLICT (username) DO UPDATE SET email=EXCLUDED.email, updated_at=now();
```

7. 配置 SMTP 时设置 `M3_SMTP_ENABLED=true`、`M3_SMTP_HOST`、`M3_SMTP_PORT`、`M3_SMTP_FROM`，按服务器需要设置用户名/密码和 STARTTLS。真实投递仍需在测试收件箱验证；当前没有预置真实邮箱或凭据。

8. 公共铃铛要真正投递，配置 `M3_D_URL`（D/identity 地址）和 `M3_D_NOTIFICATION_TOKEN`，后者必须与 D 进程的 `D_NOTIFICATION_M3_TOKEN` 相同且至少 32 随机字节。留空时 `m3_bell_notification` 只落库不发送。D 按数字用户 ID 收件，M3 不读 IAM 表；账号第一次通过 M3 的真实会话后自动记录映射，也可用受信管理员 SQL 预置：

```sql
INSERT INTO m3_identity_link(username, user_id, linked_at, source)
VALUES ('实际登录用户名', 实际用户ID, now(), 'ADMIN')
ON CONFLICT (username) DO UPDATE SET user_id=EXCLUDED.user_id, linked_at=now(), source='ADMIN';
```

未建立映射的接收人不会被编造 ID，出站行保持 `PENDING`（`last_code=RECIPIENT_UNRESOLVED`），映射出现后下一个投递周期自动补发。

授权示例（将下列值换成实际获批的成员用户名与 M1 房间编码，用迁移账号执行；不是演示种子）：

```sql
INSERT INTO m3_staff_scope(username, role, room_code)
VALUES ('实际调度账号', 'DISPATCHER', '实际房间编码'),
       ('实际维修账号', 'TECHNICIAN', '实际房间编码')
ON CONFLICT DO NOTHING;
```

`room_code='*'` 代表显式全局授权，普通派单优先配置具体房间。工作人员身份由每次真实 `/auth/me` 确认，范围由 M3 服务端查询；应用账号不能自行改授权表。当前未提供人员授权管理页面，人员撤销用受信管理员 SQL 删除对应授权，下一次业务写入即检查新范围。

填好环境后，在不同终端启动：

```sh
# 终端A：先加载你自己的 M3 环境变量
mvn -f backend/m3-maintenance/pom.xml package -DskipTests
java -jar backend/m3-maintenance/target/m3-maintenance-0.1.0.jar

# 终端B：替代原 Vite 启动命令，端口仍为5173；同一端口只启动一个前端
npm --prefix frontend run dev -- --config vite.m3.config.ts
```

2026-10-28统一入口更新：登录后统一返回 http://127.0.0.1:5173/app ，从“校园资源功能”的“物业报修”进入 /app/m3。标准Vite和原vite.m3.config.ts均可使用共享路由和M3代理，不再强制登录回M3；后端仍需单独启动。模块生产构建输出仍为frontend/dist/m3。

新工单正常提交完工后停在「待派单人验收」，由该单派单人在详情中先验收、再单独评分。

## 服务行为

- `POST /api/v1/m3/work-orders` 要求 `Idempotency-Key`，相同用户/键/内容只建一次；修改内容重用键返回409。
- 派单、开始、维修记录、提交、撤销要求 `expectedVersion`；行锁与版本检查保护并发状态，冲突后刷新再决定。
- 新工单直接进入 `IN_REPAIR` 并记录开工、维修截止时间。报修与维修状态不改变 M1 预约可用性。
- 历史同步任务仍按持久化载荷、重试策略和独立来源运行。只释放本工单的来源，已被历史停用取消的预约也不会自动重建。
- 升级调度默认每分钟运行：`ASSIGNED` 到 `start_deadline` 记录 `START_OVERDUE`（层级1）；`IN_REPAIR` 到 `repair_deadline` 记录 `REPAIR_OVERDUE`（层级2）；`STARTING_REPAIR` 超过 `M3_SYNC_STALLED_WITHIN` 记录 `SYNC_STALLED`（层级1，仅可见）。同一工单/阶段/层级/截止时间只记录和通知一次；升级不改工单状态、不自动验收、不解除资源。
- 通知意图在业务事务内落 `m3_notification`，接收返回 202 只表示已持久化；投递 worker 用短事务领取、在事务外调用 SMTP，再记录尝试/退避/最终状态。`MANUAL` 需要运维处理后通过受限服务重试接口重新排队；不做“绝对只发送一次”，极端崩溃窗口可能重复。
- 公共收件箱（D）走独立的 `m3_bell_notification` 出站表：业务事务只落库，`BellDeliveryService` 默认每 5 秒领取并在事务外调用 D；`SENT` 只在 D 返回 202 后写入，认证/契约错误转 `MANUAL`。`GET /api/v1/m3/todos/summary` 提供铃铛待办数。
- 所有业务变化与审计/资源任务在同一事务中落库；SMTP 与 D 投递、超时升级已在成员6实现，但真实 SMTP、真实 D/M1/M2 调用和人工验收仍需在目标环境验证。
