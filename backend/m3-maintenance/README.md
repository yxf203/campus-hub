# C 组 M3 · 成员5交付

成员5负责：报修、派单、维修记录、提交完工、未开始维修时撤销，以及调用真实 M1 完成维修下架/解除。成员6负责的超时升级、验收评价和通知投递已在原有函数位置实现：验收通过才在同一事务内调用成员5的恢复函数；升级只记录/通知、不自动验收；通知先持久化再异步投递，SMTP 默认关闭且不会假报已发送。

本次遵循仓库现状：Java 21 / Spring Boot 3.5.16、JdbcTemplate、一个 campus 数据库、全局 Flyway 迁移。没有迁移项目结构、修改 M1/identity 源码、父 POM、原路由、原 HTTP 客户端、原脚本或依赖锁文件。

## 文件入口

| 内容                                    | 路径                                                                                                                                             |
| --------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------ |
| 核心业务                                | `src/main/java/edu/campus/maintenance/workorder/WorkOrderService.java`                                                                           |
| M1 HTTP 客户端与持久化同步              | `src/main/java/edu/campus/maintenance/integration/`                                                                                              |
| 成员6实现                              | `acceptance/AcceptanceService.java`、`escalation/EscalationService.java`、`notifications/NotificationDeliveryService.java`、`notifications/NotificationController.java`、`notifications/SmtpNotificationTransport.java` |
| 新迁移                                  | `../../database/migrations/V010__create_m3_maintenance.sql`、`V015__create_m3_acceptance_notifications_escalation.sql`（合入 main 前为 V011，因与 M2 的 V011 重号改名）                                                                                      |
| 接口契约                                | `../../contracts/modules/m3-maintenance.openapi.yaml`                                                                                            |
| 前端                                    | `../../frontend/src/features/m3/`                                                                                                                |
| 需求、分工、风险、AI记录、测试与Git说明 | `../../docs/requirements/m3-baseline.md`、`m3-task-breakdown.md`，以及 `../../docs/m3-delivery.md` 的链接                                        |

## 本机运行工具

在项目根目录 `/Users/louis/code/campus-hub` 执行。此次在被 Git 忽略的 `.tools` 中准备了 Java 21.0.13、Maven 3.9.11、Node 24.19.0，没有修改系统 PATH 配置文件；新终端可临时设置：

```sh
cd /Users/louis/code/campus-hub
export JAVA_HOME="$PWD/.tools/jdk-21.0.13+9/Contents/Home"
export PATH="$JAVA_HOME/bin:$PWD/.tools/apache-maven-3.9.11/bin:$PWD/.tools/node/bin:$PATH"
```

其他电脑按根 README 准备 Java 21、Maven 3.9、Node 24 即可。工具不会随 Git 上传。当前电脑的 Maven 下载缓存和代理设置位于 `.local/m3`；如网络需要系统代理，在下列 Maven 命令中额外加入 `-s .local/m3/maven-settings.xml -Dmaven.repo.local="$PWD/.local/m3/m2"`，不要把本机代理设置提交给全组。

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
2. 由迁移责任人确认 **V010 没有被其他分支占用**。用原迁移方式执行全部待迁移；不手动改历史脚本，不清空数据。新服务不自动迁移。
3. 用表所有者/迁移账号执行 `scripts/m3/grant-application.sql`。它仅授予 M3 自有表的必要权限和 M1 房间四个字段的只读权限；如果角色在 V010 前已创建，迁移也会执行这些授权。原 CI 不创建 M3 角色时仍能运行 V010。
4. 参考本目录 `.env.example` 在本机私有配置中填入 `M3_DB_*`、至少32字节随机 `M3_CSRF_SECRET`，以及 M1/M3 两个进程共享的独立 `M1_M3_TOKEN`。M1 需要重启读取新环境值。不得复用 M2 token。若要让 M1/M2 投递通知，再分别配置独立的 `M3_NOTIFY_M1_TOKEN`、`M3_NOTIFY_M2_TOKEN`（各自至少32字节，不能相同）；未配置时内部通知接收接口拒绝服务凭据。可选的 `M3_NOTIFY_OPS_TOKEN` 只用于人工重排失败投递，不能创建通知意图。
5. 根据真实登录用户名，在 **M3 自有** `m3_staff_scope` 中由管理员配置调度员/维修员及房间范围。普通 workspace 成员可以报修，但不会自动获得管理权限。升级接收人优先取该房间 `MANAGER`，没有时回退 `DISPATCHER`；没有配置时升级仍会记录并写审计，但不发送通知。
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

访问 **http://127.0.0.1:5173/app/m3**，复用原登录、布局、HTTP客户端；本入口登录成功会回到固定的 M3 路径。选择“返回工作区”仍可进入原 M1 页面。原始 `npm run dev` 保持原行为，不注册 M3；公共维护者将来可把导出的 `m3Routes` 加入统一路由并增加菜单，这轮没有代改这些代码。M3 前端生产构建输出为 `frontend/dist/m3`，不会覆盖原构建。

正常完成维修并提交后，工单停在“待验收”。报修人在同一页面可以验收通过/不通过并评价；只有通过记录落库后才会调用成员5的恢复函数。不能通过修改请求体或普通撤销接口解除维修限制。

## 服务行为

- `POST /api/v1/m3/work-orders` 要求 `Idempotency-Key`，相同用户/键/内容只建一次；修改内容重用键返回409。
- 派单、开始、维修记录、提交、撤销要求 `expectedVersion`；行锁与版本检查保护并发状态，冲突后刷新再决定。
- 开始先返回 `STARTING_REPAIR`；后台用工单UUID、递增 `sourceVersion`、固定载荷向 M1 PUT。有效确认后才进入 `IN_REPAIR`。网络结果未知时重发同一命令，不生成第二个限制。
- 资源同步可重试失败采用退避，默认5次后 MANUAL；业务冲突直接 MANUAL。范围内调度员/当前维修员可重试同一持久化命令。任务租约支持崩溃恢复，多执行器使用 SKIP LOCKED 和领取标识，HTTP调用不占用数据库事务。
- 成员6在同一验收事务中保存通过记录后调用 `requestRestorationAfterAcceptance`，进入 `RESTORING`；M1确认 RELEASED 后才 CLOSED。只解除这个UUID对应的来源，不修改其他工单，也不重新创建已取消预约。验收通过必须给 1–5 分，评价可选；驳回必须填写原因且不能带评分，工单回 `IN_REPAIR`、保留 ACTIVE 来源，并把提交验收截止时间重置为驳回时间 + `M3_REPAIR_WITHIN`，因此允许维修人员继续处理后重新提交。
- 升级调度默认每分钟运行：`ASSIGNED` 到 `start_deadline` 记录 `START_OVERDUE`（层级1）；`IN_REPAIR` 到 `repair_deadline` 记录 `REPAIR_OVERDUE`（层级2）；`STARTING_REPAIR` 超过 `M3_SYNC_STALLED_WITHIN` 记录 `SYNC_STALLED`（层级1，仅可见）。同一工单/阶段/层级/截止时间只记录和通知一次；升级不改工单状态、不自动验收、不解除资源。
- 通知意图在业务事务内落 `m3_notification`，接收返回 202 只表示已持久化；投递 worker 用短事务领取、在事务外调用 SMTP，再记录尝试/退避/最终状态。`MANUAL` 需要运维处理后通过受限服务重试接口重新排队；不做“绝对只发送一次”，极端崩溃窗口可能重复。
- 所有业务变化与审计/资源任务在同一事务中落库；SMTP投递与超时升级已在成员6实现，但真实 SMTP、真实 M1/M2 调用和人工验收仍需在目标环境验证。
