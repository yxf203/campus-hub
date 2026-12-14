# M2 第二阶段执行计划与交接

2026-12-13 · `codex/m2-stage2-approval` · 起点 `origin/main@1d066d7`

本分支承接页面 3–6、对应工作流通知和共享楼宇数据库变更。页面 1、2 的查询、确认与提交由另一位协作者实现，双方以[增量需求](m2-classroom-applications.md)对齐。

| 模块 | 开发计划 | 验证重点 | 进展 |
| --- | --- | --- | --- |
| 共享数据库 | V017 追加受控字典和外键，扩展原视图，兼容旧建房客户端。见[共用说明](shared-building-database.md)。 | 旧房间、同号不同楼、权限及迁移重跑 | 已完成，验证通过 |
| 页面 1、2 协作 | 已在增量文档第 1 节写明左连接审批实例、半开时段、真实占用优先及原表去重限制。 | 未建流程、撤回、驳回、超时及确认中 | 已交接规则，页面由协作者接入 |
| 页面 3 我的申请 | 列表接口新增可选 `roomKeyword`。本人范围内用字面子串匹配，去两端空白、忽略大小写，最多 64 字。点击“搜索”或回车统一应用状态、日期和教室条件并回到首页。翻页使用已应用的条件。 | 跨页、空结果、清除、身份隔离 | 已完成，验证通过 |
| 页面 5 审批待办 | 待处理按 `a.starts_at, a.created_at, t.id` 排序后分页，保留已处理及失效排序。两页共用带选中标记的 Element Plus 下拉框。 | 同时段稳定顺序、未激活任务隐藏 | 已完成，验证通过 |
| 页面 4、6 详情与处理 | 列表及详情左连房间视图，显示楼名、完整编号及名称快照。详情用 M3 公开接口展示未解决问题，独立重试。任务级别不符禁操作，提交失败重取流程状态。 | 权限、两级流转、接口故障、老数据 | 已完成，验证通过 |
| 申请通知 | 提交回执只描述已提交。按最终 WITHDRAWN 和完成时间发送 M2_APPLICATION_WITHDRAWN，按实例去重，保留原初审人提醒。 | 有无审批任务、释放中、重试 | 已完成，验证通过 |
| 报修联动 | FaultReportConsumer 读取 M3 事件。报修时已确认且未结束的同室申请收到 M2_RESERVATION_FAULT。D 按事件和申请去重，整页入队成功才推进 V018 游标。 | 事件重放、失败恢复、详情跳转 | 已完成，验证通过 |
| 联合验证 | 检查接口和数据库契约，跑后端、前端与浏览器测试。 | 留实际结果和未覆盖边界 | 本地通过，结果见下文 |

## 环境边界

原工作区另有未提交的 M3 权限补丁，和主分支 M3 增量使用不同的 V016。这里使用主分支的迁移历史和隔离测试库。旧库如已应用另一份 V016，需另行处理迁移分歧。

## 实现与协作入口

| 入口 | 这次交付 | 使用限制 |
| --- | --- | --- |
| [审批端 OpenAPI](../../../contracts/modules/m2-workflow.openapi.yaml) · [控制器](../../../backend/m2-approval/src/main/java/edu/campus/approval/workflow/ApprovalController.java) | 六个接口的参数、返回和访问范围。保留原申请端契约。 | 按当前用户过滤，审批决定及撤回在事务内重新验证。 |
| [列表](../../../frontend/src/features/m2-approval/ApprovalListPage.vue) · [详情](../../../frontend/src/features/m2-approval/ApprovalDetailPage.vue) | 用户看完整编号。查 `ja`、`101`、`JA101` 均可。筛选变化重置页码，过期请求不会覆盖新结果。待办计数和当前页读同一数据库快照。 | 待处理的优先级看教室开始时间。截止时间仍用于失效判断。 |
| [工作流](../../../backend/m2-approval/src/main/java/edu/campus/approval/workflow/ApprovalWorkflow.java) · [回执](../../../backend/m2-approval/src/main/java/edu/campus/approval/workflow/M2NotificationPublisher.java) | 初审通过后禁止主动撤回。审批人处理旧页面时会看到最新状态。未分配初审也能收到撤回回执。 | 终审通过仍须等 M1 确认占用。沿用现有占用模式，未改变并发优先级约定。 |
| [报修组件](../../../frontend/src/features/m2-approval/RoomFaults.vue) · [事件接收](../../../backend/m2-approval/src/main/java/edu/campus/approval/workflow/FaultReportConsumer.java) | 仅查询本人有权查看的申请或任务对应教室。公开摘要使用当前会话，展示故障和登记时间。站内提醒按报修登记时刻筛选有效预约。 | M3 决定摘要可见范围。故障不改变预约，不自动封场，不发送个人座位取消提醒。 |

页面 1、2 请按[增量第 1 节](m2-classroom-applications.md)接入流程状态。原表 V011 唯一索引可能影响撤回或驳回后原时段重申，须由提交端协作者协调。未修改该索引、建房表单、M3 的楼宇筛选或其他组的业务代码。

## 启用报修提醒

1. 先应用 V017、V018。M3 和 M2 服务端配置相同的专用 `M3_NOTIFY_M2_TOKEN`，至少 32 字节，不能和 M1 共用。凭据由本地环境注入。
2. M2 设置 `M2_M3_FAULT_EVENTS_URL=http://127.0.0.1:8083/api/v1/m3/internal/fault-report-events`，非本机使用 HTTPS。未设置地址或令牌时不拉取事件。详情仍可通过前端同源代理访问 M3 的 `/api/v1/m3/fault-advisories`。若端口不同，调整 `M3_API_PROXY_TARGET`。
3. 默认每 15 秒拉取最多 50 个事件，游标从 0 开始。报修时需存在 `RESOURCE_CONFIRMED` 记录，申请状态为 APPROVED、资源为 CONFIRMED，且原时段未结束。拉取、校验或入队失败会保留游标重试，通知入队后的重试由公共 D 负责。排查时检查 M2 日志和 `m2_fault_report_cursor`，不要跳过失败事件。

## 验证结果与复测

2026-12-13 本地独立 PostgreSQL 实例，全部使用合成数据。前端生产构建、类型检查通过。审批 OpenAPI 的六个路径和方法与控制器逐项核对，未做完整规范校验。

| 验证 | 结果 |
| --- | --- |
| Flyway | 空库到 V018、重复迁移、V016 带旧房间升级均通过。JA101 与 JB101 正确归楼，JB0101 保留前导零，JA-OLD 保留空归属。应用账号可读视图，不可更新房间或写楼宇字典。 |
| 后端 | M2 与身份 61 项，另跑 M1 数据库兼容性 11 项，通过。含权限、并发、分页、撤回及报修失败重试。 |
| 前端 | 单元 45 项、审批浏览器 7 项通过。含两级处理、旧页面撤回或审批、键盘与窄屏、查询失败后重试。审批独立测试用受控的 M3 响应检验失败场景。 |
| 跨组 | 真实 M1、M2、M3 服务及公共通知 6 项通过。真实报修后原预约仍为 APPROVED / CONFIRMED，核对一条本人提醒及详情摘要。复用百条以上的收件箱验证跨页查找。 |
| 变异验证 | 在临时副本中反转待办开始时间排序和确认时间判断，两项针对性测试都失败。恢复正常实现后重跑 2 项均通过。 |

以下命令在已按 README 配好工具、浏览器和隔离测试库的 PowerShell 工作区根目录运行。不要将测试连接指向共享库。浏览器脚本需要本地配置 `M1_M2_TOKEN` 和 `M1_M3_TOKEN`。带 `-WithM3` 时需预先创建普通登录角色 `campus_m3` 并设置 `M3_DB_PASSWORD`。脚本只为 `campus_notification_test` 配置测试访问，测试进程临时生成报修令牌。

```powershell
./scripts/database.ps1 -TestDatabase
. ./scripts/common.ps1
Import-ProjectEnv
Invoke-Maven @('-pl','m1-reservation,m2-approval','package','-DskipTests')
./scripts/seed.ps1 -TestDatabase
Import-ProjectEnv
$env:TEST_DB_URL='jdbc:postgresql://127.0.0.1:55432/campus_test'
$env:M1_TEST_DB_DISPOSABLE='true'
Invoke-Maven @('-pl','m2-approval','verify')
Invoke-Maven @('-pl','m1-reservation','-Dtest=M1DatabaseSchemaIntegrationTest','test')
Invoke-Checked $Npm @('--prefix','frontend','run','build')
Invoke-Checked $Npm @('--prefix','frontend','run','test')
./scripts/test-m2-notifications.ps1 -ApprovalOnly
./scripts/test-m2-notifications.ps1 -WithM3
```

## 2026-12-14 提交前复核

- 已核对 `origin/main@1d066d7`，最新迁移为 V016。本分支追加 V017、V018。合并前如有其他组先合入迁移，请再次核对全局版本。
- 已用独立测试库复跑 M2 后端 61 项、M1 数据库兼容性 11 项、前端单元 45 项、审批浏览器 7 项、跨组通知浏览器 6 项，全部通过。复测使用 Maven `test` 及现有本机构建，两个浏览器脚本均加 `-SkipBuild`。前端类型检查和生产构建通过，Windows 工作区的 CRLF 会触发格式警告，按 Git 暂存的 LF 内容复核 Prettier 通过。
- 通知联调首次复跑时，隔离库中初审待办超过 100 条，终审也有历史待办。测试现按页查找当前任务，对照数据库核验本次终审仅减少一项待办，其他待办存在时红点仍显示。修正后复跑通过，未修改业务规则。
- 页面 1、2 的小时格和原时段重申仍由提交端协作者确认。本次未做其他组全量回归或生产部署。远端检查和人工评审以 PR 为准。
