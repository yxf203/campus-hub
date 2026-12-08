# C 组 M3 · 物业报修

本轮需求以 [12 月 8 日 M3 增量](../../docs/requirements/changes/m3-repair-and-booking.md) 为准。成员 5 交付学生与员工入口、楼宇选房、派单定级、外修代录、直接开工、公开故障摘要与跨模块报修登记事件。成员 6 继续负责新版验收与评分、超时接收范围以及公共铃铛。现有邮件、超时任务及历史资源同步仍可运行。

## 成员 6 对接说明

### 派单和经办人

- `POST /api/v1/m3/work-orders/{id}/assign` 接收 `expectedVersion`、`priority`、`assignmentType`、`assignedUsername`，外修另带 `externalProvider`。工单上的 `dispatcherId` 和 `dispatcherUsername` 指向最近一次成功派单的真实账号。 `priorityDecidedAt` 是该次判定时间。开工前重派保留首次开工截止时间，也保留之前的派单事件。
- `assignmentType=INTERNAL` 时，`assignedUsername` 是校内维修员。 `EXTERNAL` 时，它是有当房间 `MANAGER` 授权的校内经办人，`externalProvider` 是外部人员或单位。例子中 A 派单、B 代录、厂家维修。B 可以提交完工，A 是验收人。开工前由 C 成功重派后，验收人是 C。
- `GET /api/v1/m3/work-orders?awaitingMyAcceptance=true` 可列出本人派出、仍在范围内且待验收的工单，按权限过滤后分页。铃铛要统计完整待办数量时，请在服务端复用同一筛选条件做计数。

### 验收、评分和关单

1. 改 `WorkOrderController.accept`、`AcceptanceService.acceptAndEvaluate` 和前端 M3 的验收交互。当前新单会停在 `WAITING_ACCEPTANCE`。临时分支会拒绝对已有派单账号的新单使用旧验收 API，避免把学生验收带进新流程。
2. 在事务内锁工单，校验 `expectedVersion`、`WAITING_ACCEPTANCE`、`dispatcherId == actor.id()` 和 `AccessPolicy.dispatcher(actor, roomCode)`。通过时记录 `acceptancePassed`、`acceptedBy`、`acceptedAt` 和业务审计，然后在同一事务调用 `WorkOrderService.requestRestorationAfterAcceptance(id, actor)`。该函数复核已持久化的验收人。
3. `resourceVersion == 0` 的工单由该函数直接进入 `CLOSED`，不会创建 M1 任务。历史工单的资源版本大于零时，只排队解除该工单 UUID 对应的 M1 来源，收到确认后关单。报修提示在验收通过时移除。其他独立停用保持其原状态。
4. 驳回需要原因。保持在原经办人与原派单人的链路上，回到 `IN_REPAIR`，沿用原返修截止时间计算。验收和评分分别处理，评分允许延后，校验同一派单人、通过记录、分值和重复提交。无需等评分才能关单或发验收结果。
5. 历史已开工工单通常没有可靠结构化派单账号，当前保留既有报修人验收与来源恢复路径。历史仍在待派单或已派但未开工的工单通过正常派单或重派补齐新字段，再按新规则开工。若团队需要将历史已开工工单改由派单人验收，由成员 6 和组长先确认历史身份认定方式。

### 工单事件与公共铃铛

工单业务和事件在同一事务保存。优先使用 `m3_work_order_event.id`（历史记录保留），例如 `M3:WORK_ORDER_EVENT:123`，配合实际接收人和通知类型去重。状态原地重试复用事件键，返修后再次提交会写入新的 `REPAIR_SUBMITTED` 事件。SQL 的 `metadata` 属于 M3 服务端内部数据，工单详情仍返回原事件标识、类型、人、说明与时间。

| 成员 5 写入的事件 | 对接时可使用的快照 |
| --- | --- |
| `REPORTED` | `reporterId`、`dispatchUsernames` |
| `ASSIGNED` | `dispatcherId`、`reporterId`、`priority`、`assignmentType`、`assignedUsername`、`previousAssignedUsername`、`externalProvider` |
| `REPAIR_STARTED`、`REPAIR_NOTE` | `reporterId`、`assignedUsername`、`assignmentType`、`externalProvider` |
| `REPAIR_SUBMITTED` | 同开工快照，另有 `dispatcherId` 和 `dispatcherUsername` |
| `CANCELLED` | `reporterId`、`assignedUsername` |

成员 6 将这些事件接入 [公共通知 D](../../contracts/notifications.openapi.yaml)，由可信身份数据将账号名解析成用户 ID。历史记录和历史同步任务可能没有上述元数据，发布器需明确回放范围。公共铃铛还需合计 M3 本人待办，打开通知时定位工单后重新校验当前身份和工单范围。站内收件箱与现有 SMTP 分别验证。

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
| 成员6实现                              | `acceptance/AcceptanceService.java`、`escalation/EscalationService.java`、`notifications/NotificationDeliveryService.java`、`notifications/NotificationController.java`、`notifications/SmtpNotificationTransport.java` |
| 新迁移                                  | `../../database/migrations/V010__create_m3_maintenance.sql`、`V015__create_m3_acceptance_notifications_escalation.sql`、`V016__m3_repair_increment.sql`                                                                                      |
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
2. 合入前确认全局迁移版本 **V016** 与并行分支无冲突。用原迁移方式执行全部待迁移；不手动改历史脚本，不清空数据。新服务不自动迁移。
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

新工单正常提交完工后停在「待派单人验收」，后续接入见本文成员 6 对接说明。

## 服务行为

- `POST /api/v1/m3/work-orders` 要求 `Idempotency-Key`，相同用户/键/内容只建一次；修改内容重用键返回409。
- 派单、开始、维修记录、提交、撤销要求 `expectedVersion`；行锁与版本检查保护并发状态，冲突后刷新再决定。
- 新工单直接进入 `IN_REPAIR` 并记录开工、维修截止时间。报修与维修状态不改变 M1 预约可用性。
- 历史同步任务仍按持久化载荷、重试策略和独立来源运行。只释放本工单的来源，已被历史停用取消的预约也不会自动重建。
- 升级调度默认每分钟运行：`ASSIGNED` 到 `start_deadline` 记录 `START_OVERDUE`（层级1）；`IN_REPAIR` 到 `repair_deadline` 记录 `REPAIR_OVERDUE`（层级2）；`STARTING_REPAIR` 超过 `M3_SYNC_STALLED_WITHIN` 记录 `SYNC_STALLED`（层级1，仅可见）。同一工单/阶段/层级/截止时间只记录和通知一次；升级不改工单状态、不自动验收、不解除资源。
- 通知意图在业务事务内落 `m3_notification`，接收返回 202 只表示已持久化；投递 worker 用短事务领取、在事务外调用 SMTP，再记录尝试/退避/最终状态。`MANUAL` 需要运维处理后通过受限服务重试接口重新排队；不做“绝对只发送一次”，极端崩溃窗口可能重复。
- 所有业务变化与审计/资源任务在同一事务中落库；SMTP投递与超时升级已在成员6实现，但真实 SMTP、真实 M1/M2 调用和人工验收仍需在目标环境验证。
