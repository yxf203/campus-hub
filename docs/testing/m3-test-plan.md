# M3测试点与实际验证 · 2026-10-26

环境：macOS Apple Silicon，Java21.0.13、Maven3.9.11、Node24.19.0；M3测试使用Zonky嵌入式**真实PostgreSQL18.3进程**，不是内存数据库。每次在随机端口创建独立临时集群，完整执行V001–V010并再次迁移/校验；应用连接使用campus_m3受限账号。没有测试连接到现有开发或共享数据库。

## 验证矩阵

| 需求/风险   | 自动化案例与实际预期                                                                                                                                  |
| ----------- | ----------------------------------------------------------------------------------------------------------------------------------------------------- |
| 报修与重试  | 保存真实工单；同用户同键同内容只建一次；改内容重用键409；两个线程重复提交只有一个工单/事件                                                            |
| 输入与身份  | 空文本、无键、未知字段/伪造reporterId、院系外房间400；无/重复会话401；无workspace权限403；identity故障503并禁止写入                                   |
| 权限        | 普通用户只见本人，范围内调度员可读/派单，未指派维修员不可见；角色与范围撤销后下一次写操作即拒绝                                                       |
| CSRF        | 必须准确Origin和绑定当前会话的token；跨会话、恶意Origin、恰好15分钟到期均拒绝                                                                         |
| 派单        | 只有范围内调度/管理人员可派给有效维修员；陈旧版本409；重派不推迟原8小时截止                                                                           |
| 开始与并发  | 只允许指派维修员；先持久化任务，确认前STARTING_REPAIR；并发开始只创建一条任务；并发worker只确认一次                                                   |
| 维修过程    | 同步处理中不能填维修记录/提交/撤销；IN_REPAIR非空记录落审计；无记录不能完工；提交后WAITING_ACCEPTANCE且保留下架                                       |
| 取消        | 只有报修人、尚未开始阶段可撤销；撤销后不能启动M1命令；维修阶段不能以普通取消解除限制                                                                  |
| 成员6验收   | 通过需评分、驳回需原因且不能带评分；非报修人403、陈旧版本409；通过后RESTORING且M1确认后CLOSED；驳回回IN_REPAIR并保留ACTIVE来源 |
| 成员6升级   | 恰好到 `start_deadline`/`repair_deadline` 触发；重复执行不重复记录/通知；STARTING_REPAIR长时间停留可见；不自动验收/不改状态 |
| 成员6通知   | 独立M1/M2 bearer；来源+事件键去重；同键不同内容409；未知邮箱字段400；无联系人MANUAL；配置联系人后可重试；SMTP失败退避 |
| M1回执/失败 | 匹配来源/工单/版本/房间/状态/时间后才更新；错误回执不成功；未知结果重发同载荷；409直接MANUAL；503退避；次数用尽可见；过期租约恢复；人工重试同来源版本 |
| 恢复交接    | 测试可信验收夹具代入成员6的未来事务，创建RELEASED版本；确认前RESTORING，确认后CLOSED；重复调用不重复创建释放任务                                      |
| 真实M1      | 独立启动现有M1 jar，通过真实HTTP执行两个维修来源；取消受影响合成预约且不记违约；解除其中一个后另一个保持ACTIVE；原预约不自动复活                      |
| 数据权限    | campus_m3不能更新M1、读取IAM密码、建表、删除审计或自授员工权限；可执行自己的工单流程                                                                  |
| 契约        | 解析发布OpenAPI，核对全部当前操作、验收响应、内部通知路径与来源PUT字段                                                                               |
| 前端        | 报修键重试保持、内容变化换键；M3 CSRF过期只重试一次；未知网络错误不机械重复业务写入；按钮按范围/指派/状态显示                                         |
| 真实浏览器  | 使用真实identity/M1/M3和独立PG，三类合成账号完成登录→报修→派单→维修→提交；退出后等待登录页；原工作区可返回；刷新仍有数据；390px窄屏无横向溢出         |

## 本次实际结果

| 验证                                   | 结果                                                                          | 本机证据                                                                  |
| -------------------------------------- | ----------------------------------------------------------------------------- | ------------------------------------------------------------------------- |
| M3单元/数据库/HTTP/契约                | **28通过，0失败/错误/跳过**                                                   | `.local/m3/verify.log`，`backend/m3-maintenance/target/surefire-reports/` |
| M3→独立真实M1进程                      | **1通过，0失败/错误/跳过**                                                    | 同日志、`target/failsafe-reports/`、`target/m3-real-m1.log`               |
| 原M1与identity后端回归                 | **93通过**（M1 85、identity 8）                                               | `.local/m3/legacy-regression.log`，两原模块的surefire-reports             |
| 前端全套Vitest                         | **29通过**（含新增7项M3）                                                     | `.local/m3/frontend-tests.log`                                            |
| 前端格式、类型、原入口构建和M3入口构建 | **通过**                                                                      | 构建输出位于忽略的`frontend/dist/`，M3为`dist/m3`                         |
| Playwright真实链路                     | **1通过**                                                                     | `.local/m3/browser-test.log`，`frontend/playwright-report/m3/`            |
| 窄屏截图检查                           | **已由AI查看实际截图**                                                        | `frontend/test-results/m3-mobile.png`；不等于组员人工验收                 |
| 原文件SHA-256比对与diff检查            | 只允许M3自身规则/README和handover追加，其他原跟踪文件保持原样；diff无空白错误 | `.local/m3/baseline.json`与最终本机核对输出                               |

后端合计122项通过；前端29项与浏览器1项单列，避免把不同层测试混算成覆盖率。

复现主验证命令见[模块README](../../backend/m3-maintenance/README.md)。本轮原模块回归额外用`.local/m3/LegacyRegression.java`在自建集群创建独立campus_test、执行统一迁移并插入BCrypt合成身份，随后设置`TEST_DB_URL`、`M1_TEST_DB_DISPOSABLE=true`及受限账号运行原`mvn -f backend/pom.xml verify`。本机夹具和缓存为忽略产物，原模块源码/测试没有修改；标准全组测试入口仍按根README准备隔离库及种子后执行。

## 2026-10-28 成员6增量（本地已执行）

首次远程 M3 工作流 `40638513143` 在“M3 isolated PostgreSQL and real M1 HTTP tests”步骤失败：`M3IntegrationTest.java:351/357` 把 `UUID` 查询结果声明为 `String`，testCompile 直接失败；随后用 Prettier 修正了两个前端文件。修复后本机实际执行结果：

| 检查 | 命令/环境 | 结果 |
| ---- | --------- | ---- |
| 后端 testCompile | `mvn -f backend/m3-maintenance/pom.xml test-compile` | 通过 |
| 后端 surefire | `mvn -f backend/m3-maintenance/pom.xml test` | **37通过，0失败/错误/跳过** |
| 后端 real-m1 verify | `mvn -f backend/m3-maintenance/pom.xml -Preal-m1 verify dependency:build-classpath ...` | **37 surefire + 1 failsafe通过** |
| 前端格式 | `npm run format:check`、M3 配置 Prettier 检查 | 通过 |
| 前端 Vitest | `npm test` | **31通过**（9个文件） |
| 主前端构建 | `npm run build` | 通过 |
| M3入口构建 | `npx vue-tsc --noEmit`、`npx vite build --config vite.m3.config.ts` | 通过 |
| 真实浏览器 | `node scripts/m3/browser-test.mjs` | **1通过** |

本机使用 Maven 3.8.5、JDK22（`--release 21`）、嵌入式 PostgreSQL 18.3；远程 CI 使用 Maven 3.9.11、JDK21 和 Ubuntu。上述结果不等于远程修复后运行已通过，仍需成员提交本轮修复后重新触发。本机 `npm` 10 对 `npm run build -- --config vite.m3.config.ts` 的 `--config` 解析与 CI 的 npm 11 不同，因此 M3 构建用等价的 `npx vite build --config vite.m3.config.ts` 验证。

验收测试覆盖：通过后 RESTORING/CLOSED；驳回回 IN_REPAIR、保留 ACTIVE 来源并重置截止；非报修人/陈旧版本/评分与原因规则；`start_deadline`、`repair_deadline` 恰好到期升级且重复执行不重复；`STARTING_REPAIR` 同步停滞可见；通知 M1/M2 bearer、去重、409、未知邮箱字段、可信联系人、MANUAL 后重试、SMTP 失败退避与次数耗尽转 MANUAL。V011 已在真实嵌入式 PostgreSQL 18.3 上随 V001–V011 完整迁移并重复校验。合入 main 后，该脚本因与 M2 的 V011 重号已改名为 V015（见[迁移重编号交接](../migration-renumbering-20261027.md)），SQL 内容未改；全量迁移顺序与重复校验需按 V001–V015 重新执行。

## 尚未验证或尚未实现

- 真实 SMTP/外部邮箱、M2审批受维修影响链、云端HTTPS/生产发布与回退、Windows原脚本和组员人工Review。
- 浏览器自动化仍停在“待验收”；新增验收表单目前只有前端策略/API 单元测试、类型检查和构建覆盖，完整浏览器验收需要通过后补做。
- 远程工作流已运行并在 testCompile 阶段失败；本轮修复只在本机验证，尚未提交/推送后重新触发远程 CI。

人工演示建议：确认V010/账号范围→用上述浏览器夹具或正式开发环境演示三角色操作→展示M1来源行与M3事件→说明成员6接口位置→展示失败/重试测试报告→讨论风险表中的待定事项。人工验收后补真实执行人、commit、PR和讨论意见。

## 2026-10-27远程CI增量记录

成员已自行提交`a442b4e`并创建PR #4。原项目检查及同一提交的一次M3检查成功；用户指定的另一次M3检查在Ubuntu浏览器系统依赖安装阶段停滞约6小时后取消。此前后端29项、前端29项和构建均已通过，不能记录为业务断言失败。

本轮只修复M3 CI软件源、步骤划分和超时：新增脚本测试3项通过，本机真实浏览器回归1项通过；修复后远程运行仍待本人上传触发。详见[m3-ci-timeout-2026-10-27.md](m3-ci-timeout-2026-10-27.md)。上文“远程CI未执行”是10月26日本地交付时的历史状态。

## 2026-12-08 成员 5 增量验证

依据 [M3 增量与联合验收](../requirements/changes/m3-repair-and-booking.md)，新工单从报修到派单人待验收。旧章节保留为历史测试记录。

| 改动 | 质量方法与用例 |
| --- | --- |
| 学生报修 | Chromium 检查 JA/JB 切换清除房间且没有紧急程度输入。HTTP 测试覆盖伪造优先级、房间范围、员工禁止新建、两用户隔离、并发提交及重复请求。 |
| 权限、派单和外修 | 直接调用后端验证房间授权、最新派单人、陈旧版本、原始开工截止时间、代录经办人和待验收列表。Chromium 循环覆盖校内维修和校外承修代录。 |
| 状态与迁移 | 在临时 PostgreSQL 18.3 中完整迁移并重复校验。另先迁到 V015、插入旧的在修工单，再迁到 V016 并核对工单及历史资源来源。并发开工只记录一次且不创建下架任务。 |
| M1 与故障接口 | 独立 M1 进程验证新紧急工单不取消座位预约，历史来源仍独立有效。HTTP 测试覆盖公开字段、房间权限、回放分页、重复报修去重及同房多条报修分别移除。 |
| 交接与评审 | [成员 6 交接](../../backend/m3-maintenance/README.md) 标出实际实现入口和状态。提交人查看 PR 改动和 Actions，成员 6 核对验收、后补评分、通知快照和权限，M1/M2 接入后按联合场景补结果。 |

本地 Mac 实际通过 M3 单元与数据库/HTTP 测试 42 项、独立真实 M1 测试 2 项、前端 Vitest 45 项、Chromium 2 项、前端格式及两个入口构建。命令和报告路径见 [模块 README](../../backend/m3-maintenance/README.md)。迁移与浏览器使用独立临时数据。

待联合验收新版派单人验收和评分、铃铛待办、M1/M2 预约页面和预约人通知。关单底层逻辑用受信测试夹具验证；该测试不代表新版验收入口已经实现。GitHub Actions 结果以成员提交后实际运行为准。

## 2026-12-08 成员 6 增量验证

依据 [M3 增量与联合验收](../requirements/changes/m3-repair-and-booking.md)，成员6接入派单人验收、后补评分、公共铃铛事件与本人待办。新增用例写在同一 `M3IntegrationTest`，使用它自建的临时 PostgreSQL 18.3，不连接开发库。

| 改动 | 质量方法与用例 |
| --- | --- |
| 派单人验收 | `dispatcherAcceptsFirstAndRatesLaterWithoutBlockingTheResult`：报修人、维修员、其他同房间派单人均 403；陈旧版本 409；新单携带评分 400；通过后直接 `CLOSED`（`resource_version=0`）且评分为空。 |
| 后补评分 | 同一用例验证验收前评分 409、评分人写入 `rating_by`、同一分值重放不升版本、不同分值 409；`m3_notification` 与 `M3_ACCEPTANCE_PENDING` 各一条。 |
| 驳回返修 | `rejectionNeedsAReasonAndKeepsTheSameDispatcherAndAssignee`：缺原因 400、带分驳回 400、回到 `IN_REPAIR`、派单人与经办人不变、`repair_deadline` 重置为驳回时间+24h、返修后重新提交再验收通过。 |
| 公共铃铛事件 | `workOrderEventsReachThePublicInboxOncePerRecipientAndReplaySafely`：报修→派单→开工→完工各事件按接收人各发一次，重放不重复，`targetPath=/app/m3/orders/{id}`，接收人 ID 来自可信会话映射。`startOverdueEscalationIsRecordedOnceAndNeverAutoAccepts` 同时断言超时升级会写一条 `M3_ESCALATION_START_OVERDUE` 铃铛。 |
| 投递可靠性 | `inboxDeliveryRetriesAnUnavailableServiceAndNeverClaimsSuccess`：D 返回 503 时状态 `RETRY` 且不写 `SENT`，恢复后同一行发送成功。`unresolvedRecipientStaysPendingUntilATrustedMappingExists`：没有映射时不编造 ID，保持 `PENDING`，管理员写入映射后补发。 |
| 本人待办 | `todoSummaryCountsOnlyTheCallersOpenWork`：学生 0，派单范围内待派单 1，指派给本人 1，提交完工后维修员 0、派单 1，验收后 0。`todoSummaryKeepsAStartingRepairVisibleToTheAssignee` 覆盖历史下架同步期间仍计入承接人待办。 |
| 历史兼容 | `migrationUpgradesExistingV015OrdersWithoutInventingADispatcherOrLosingTheSource` 覆盖 V015 旧单经 V016 与共享 V017/V018 后升级到 V019；旧单不虚构派单人，仍走原报修人验收。 |
| 契约 | `M3ContractTest` 覆盖新增 `rating` 与 `todos/summary` 操作，验收响应不再包含 501。 |
| 前端 | `m3-policy` 覆盖派单人/报修人/维修员验收与后补评分条件，`m3-api` 覆盖独立评分请求与版本，`notifications` 覆盖 M3 待办合计、M3 不可用保留旧值与账号切换清理。M3 Chromium 用例扩展为“派单人验收通过→补 4 分”。 |

实际执行记录（本机 Windows；JDK 21.0.13 + Maven 3.9.11 + Node 24.19 放在未提交的 `.tools`，Maven 仓库在未提交的 `.local/m2repo`；这些命令需要关闭本地文件沙箱，因为它禁止子进程管道）：

- `mvn -f backend/m3-maintenance/pom.xml test`：**49 项全部通过**（`M3IntegrationTest` 45、`M3ContractTest` 2、`Member6BoundaryTest` 2），包含真实嵌入式 PostgreSQL 18.3 的 V001–V019 迁移与上述新增用例。
- 前端 `npm test`（Vitest）：**49 项全部通过**，含新增的 `m3-policy` 7 项、`m3-api` 5 项、`notifications` 5 项。
- `npm run format:check`、`npm run typecheck`、`npm run build`、`npm run build -- --config vite.m3.config.ts`：全部通过。
- 首次执行后端测试时发现两处真实缺陷并已修正：`m3_bell_notification` 的唯一约束误写为 `(event_key, recipient_id, type)`，与代码的 `ON CONFLICT` 目标不一致；投递循环只延迟未解析收件人却从不重新解析。修正后 `M3IntegrationTest` 通过。
- 2026-12-13 续验：`mvn -f backend/pom.xml package -DskipTests` 通过（本机 Maven Central 握手不稳定，改用只写入未提交 `.local` 的镜像后完成）；`mvn -f backend/m3-maintenance/pom.xml -Preal-m1 verify ...` 通过，真实 M1 HTTP 用例 2 项无失败；用本机 Chrome 等价执行 M3 Chromium 用例，内部/外修两种流程 2 项通过。首次浏览器用例在“维修员提交完工后切换派单人”处缺少退出登录，已修正。CI 的 `scripts/m3/browser-test.mjs` 仍使用 Playwright Chromium，未在本机重复其完整启动脚本。

未完成：真实 D 服务投递、真实 SMTP、真实跨服务登录与人工评审。铃铛合计 M3 待办需要 M3 服务在线，只有 M2 的环境会保留上次已知值而不是报错。
