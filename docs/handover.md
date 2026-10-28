# 当前交接 · 2026-10-21

> 本文件前两节记录登录初始化阶段和 macOS 本机接入的历史状态，不能代表当前 M1 功能范围；请以文末“当前 A/M1 分支进度”为准。

## 交付状态

登录初始化框架已实现，工作目录 D:/school/course/project。用户已授权本阶段开发和本地安装测试；没有代替组员签署最终架构决定或人工评审。

已实现：真实账号密码校验、BCrypt、Session JDBC、CSRF、会话 ID 轮换、刷新恢复、退出失效、失败节流及最少登录审计；统一登录页、空工作区、403/404、路由守卫、统一 HTTP 客户端和样式；统一迁移、受限应用账号、开发种子与脚本；接口契约、CI 配置和各层 AGENTS.md。

没有实现 M1 预约、M2 审批、M3 报修/通知、业务表、业务页面、业务菜单、注册、重置密码、账号管理、跨服务身份核验或状态写回。各业务目录只有 README 与 AGENTS.md。业务目录不作为假服务纳入构建。

## 从哪里继续

- 启动、停止与账号：根 README.md，含成员通用的环境版本参考、.tools 重建说明、后台一键启动与分终端手动启动；示例使用项目相对路径，手动进程用各终端 Ctrl+C 停止。Windows x64 脚本与自行配置运行工具的步骤分别说明。
- 当前安装与排障：docs/development.md。
- 统一约定：project.yaml，根及局部 AGENTS.md。
- API：contracts/identity.openapi.yaml。
- 界面：docs/ui-guidelines.md、frontend/src/shared/styles/tokens.css。
- 分工/评审：docs/collaboration.md、docs/ownership.md、PR 模板和 CODEOWNERS.example。
- 委派任务：docs/agent-task-template.md。
- 数据：database/README.md，下一个全局迁移版本 V004。
- 实际验证：docs/validation.md。

## 本机环境

Java 21、Node 24、Maven、PostgreSQL 在 .tools；数据、依赖缓存及日志在 .local。Playwright 浏览器使用用户标准缓存。没有要求安装 Docker，也没有创建 Windows 常驻服务或修改系统 PATH。启动脚本创建的后台进程只监听本机。

.env 由 setup 随机生成。账号 member，密码读取 APP_DEMO_PASSWORD；disabled 用于停用场景。脚本不覆盖已有账号密码，不能只改环境变量就认为数据库密码已更新。

修改前端由 Vite 自动更新；改后端需 stop 后 start 重新构建。重装依赖前先 stop，避免 Windows 可执行文件被占用。common.ps1 已配置 Java 的项目临时目录，以适配本机网络启动环境。

## 相对历史计划的简化

- npm + package-lock 代替 pnpm；JdbcTemplate 代替 JPA。
- 当前验证 Spring Boot 3.5.16、Flyway 11.20.3 与 PostgreSQL 18.3。
- 没有无用途的 platform-common、独立业务迁移目录或历史表。
- 开发启动采用便携工具与 Vite 同源代理；Docker/Nginx 与生产部署延后。
- 详见 docs/decisions/001-development-baseline.md；outputs 中的文件保留为历史计划。

## 下一成员需要处理

1. 组内认领公共维护者与真实评审人；填 ownership 与实际 GitHub CODEOWNERS，设置分支保护。
2. 收到明确业务任务后才实现对应占位目录；新增路由、契约、数据库查询字段与迁移需同步。
3. M1/M3 接入前定义受控内部身份核验；不得读会话表、接受客户端角色或直接改他组状态。
4. 远程部署任务另行落实 HTTPS/Secure Cookie、部署环境、密钥、测试自动部署、生产人工批准和回退。CI 配置已提供，本轮未推送或在 GitHub 上执行。
5. 当前失败节流为开发单实例实现，使用数据库审计窗口计数；高并发原子限流、账号管理与权限变更后的即时会话撤销未纳入本轮。
6. 不把当前登录框架称为课程项目整体完成。跨模块网络调用写回和真实人工评审仍待完成。

尚未 Git 初始化、提交或上传 GitHub。上传前确认 .env、.tools、.local、node_modules、target、浏览器报告不在提交中。

## 增量交接 · 2026-10-22 · macOS 本机接入

上面的“尚未上传”是 2026-10-21 初始化记录生成时的状态，不再代表仓库的当前状态。仓库已有 `63ed5b5 initial framework`；本次从该提交克隆并接入成员自己的 Mac，GitHub 现有首次 CI 运行也已显示成功。本轮没有重新触发远程 CI、提交、推送、创建 PR 或配置云部署。

### 范围与本机配置

- 仅准备本地开发与测试环境，不实现 M1/M2/M3 业务，不修改共享依赖、迁移、认证规则或 Windows 脚本。
- 本地任务分支：`codex/macos-local-setup`。GitHub CLI 经成员本人在官方页面授权，凭据保存在系统 keyring；Git 凭据助手仅配置在当前克隆仓库。
- 实际运行版本：macOS Apple Silicon；Java 21.0.13、Maven 3.9.12、Node 24.19.0 / npm 11.17.0、PostgreSQL 18.6。Java 与数据库补丁版本不同于原 Windows 验证环境，本次重新执行了下面列出的检查；没有更改团队锁文件。
- 本机开发库 `campus`、隔离测试库 `campus_test` 使用项目 `.local/postgres-data`，仅监听 `127.0.0.1:55432`。应用与迁移继续使用不同的受限账号；没有连接其他成员或共享环境。
- `.env` 使用本机随机生成的密码，文件权限为 `600`。不复制组长的数据库文件或凭据，不上传本机配置。
- 本机助手 `.local/macos.mjs` 和说明 `.local/Mac启动说明.md` 位于 Git 忽略目录；它们是当前成员的本机辅助文件，尚未作为全组通用的 Mac 脚本交付。工具位于 Homebrew 和项目 `.tools/node`，没有修改全局 Java 默认版本或终端启动配置。

### 实际验证

| 检查 | 本次结果 |
| --- | --- |
| Git 私有仓库克隆、`git ls-remote origin HEAD` | 成功，读取到上述初始提交 |
| Node 官方二进制 SHA-256 | 与官方下载校验清单一致 |
| 从空开发库、空隔离测试库执行统一迁移 | 两库均成功执行 V001–V003 |
| 再次运行迁移 | 两库均停留在 v003，无重复建表 |
| Java 21 后端构建 | 成功 |
| 显式开发/测试种子 | 两库均成功，仅创建合成演示账号 |
| 后端真实数据库与 HTTP 集成测试 | 8 项通过，0 失败、0 错误、0 跳过 |
| 前端格式、类型检查与生产构建 | 均通过 |
| Vitest 单元测试 | 1 项通过 |
| Playwright Chromium 端到端测试 | 4 项通过 |
| 额外浏览器实际操作复核（AI 助手执行） | 使用合成账号真实登录，进入工作区；没有业务菜单 |

本次使用原有测试与业务源代码，没有为了通过检查修改测试、放宽认证或提升应用账号权限。上述通过结果不等于本轮重新验证了原 Windows 故障注入脚本，也不代表 M1 业务或跨模块链路已经实现。

复查入口：后端 `target/surefire-reports`、前端 `playwright-report` 与 `test-results`；本机工作区截图 `.local/mac-workspace.jpg`。这些均是忽略提交的本机产物。主要执行入口为本机助手的 `prepare`、`migrate`、`seed`、`test`、`browser`，以及按开发文档进行的 Maven 构建、`npm ci`。

### 本次遇到的问题与后续

- Homebrew 安装时若干 post-install 步骤出现警告；PostgreSQL 因缺少 formula 指定的版本化资源链接，首次 `initdb` 报 `postgres.bki` 不存在。确认 keg 中资源完整、目标目录不存在后，补齐该版本的 share/lib/include 链接，重新初始化成功。没有删除数据库或更改项目 SQL；其他系统软件不在本次健康检查范围内。
- 本机已可运行登录框架；后续 M1 的需求基线、两人功能分工、接口与表设计仍需确认。M1 复用登录的受控跨服务身份核验需要与 B 组协商，不能直接读取 Session 表或信任浏览器传入的角色。
- 本机辅助文件不随 Git 分发；需要支持其他 Mac 时，应另行评审正式脚本。A 组已认领 V004–V008，合并前仍需向数据库维护者同步并核对冲突；`@Green-0nion` 已被指定为独立评审人但尚未评审。公共维护者、测试/生产部署仍按团队流程推进，不将本次本机接入当作已完成的云交付。

## 当前 A/M1 分支进度 · 2026-10-23

- A/M1 工作分支：`m1-reservation`，已推送到 GitHub；目标分支为 `main`。改动位于隔离 worktree，不包含其他成员工作区的文件；主分支未被直接修改。PR 与评审状态以 GitHub 页面为准。
- 已实现 T1–T9 的本地交付：M1 独立 Spring Boot 服务；房间/座位/角色管理；搜索与防并发预约；本人列表/历史/再约；取消、动态签到；预约调度、事务 outbox 与 SMTP 适配器；M2/M3 外部占用接收端、统计 API 与统计页面；前端路由、独立服务代理、启动与 CI 接线。课程要求的人工验收仍需组员完成。
- 统计页位于 `/app/m1/admin/statistics`，入口只对 `m1:statistics:read` 权限显示；可选填房间编码，默认查询最近 7 个上海本地日期，表格显示开放/预约座位小时、利用率、签到率、取消数与爽约数。GitHub Actions 于 2026-10-23 对 M1 提交运行了完整浏览器测试；签到成功的页面交互测试使用模拟 API，真实权限、窗口与状态转换由后端集成测试验证。
- Vite 把 `/api/v1/m1` 转发到 8081，identity 仍在 8080；前端共用 HttpOnly Session，但分别使用 `X-M1-CSRF` 与原 identity CSRF 头。云端生产网关与部署尚未配置，也未连接华为云。
- 新增环境密钥 `M1_CHECKIN_HMAC_SECRET`；本地 setup 为每台设备随机生成，CI 仅使用临时测试值。不得把 `.env` 或正式密钥提交到仓库。
- 隔离 PostgreSQL（55433）最近一次全 Maven reactor 验证 91 项通过（M1 83、identity 8）；审查修复后前端格式、类型、构建通过，Vitest 21/21；Java 21 下 M1 OpenAPI 契约测试 4/4。GitHub Actions [run 39894458048](https://github.com/yxf203/campus-hub/actions/runs/39894458048) 于 2026-10-23 对提交 `48ca3f6` 的迁移/构建、后端集成、前端检查和浏览器测试全部通过。此前浏览器服务使用 18080/18081/15173，未对原先占用的 8080/5173 发送写请求。独立 M1 jar 缺少 SnakeYAML 的运行时问题已修复并实际启动验证。
- A 组已认领 V004–V008；它们仍只在本任务隔离库应用。仓库当前远端主分支仅有 V001–V003。V005 将旧座位类型 `TRACK` 收敛为 `MOVABLE_RAIL`，所以发布时必须先一次执行全部待迁移，再启动 M1；不要只部署 V004 后运行服务。未实现且没有前后端使用的管理员预约读取路径已从 OpenAPI 与固定权限目录移除。真实邮件投递仍缺已验证邮箱来源和 SMTP 配置，M2/M3 真实调用仍待对方组确认契约并联调。Windows 脚本、`@Green-0nion` 的人工评审和云部署尚未验收；按小组决定暂不启用主分支保护。详见 `docs/validation.md`、`docs/testing/m1-test-plan.md` 与 `docs/requirements/m1-task-breakdown.md`。
- 风险与待确认项：`docs/risks/m1-register.md`；AI 协作事实摘要：`docs/ai-worklog/m1.md`。

### T7 调度与通知进度 · 2026-10-22

- 可控时钟与隔离 PostgreSQL 集成测试验证 -15 分钟提醒、+10 分钟未签到提醒、+15 分钟爽约、签到后在预约结束时完成；重复运行和并发 worker 不重复生成业务效果。
- 状态变化、不可变事件和 outbox 入队在同一事务；投递使用 `FOR UPDATE SKIP LOCKED`，fake transport 验证发送成功、失败重试和最终状态。
- 当前身份接口没有已验证通知邮箱字段，邮件默认关闭；队列保持 `PENDING_CONFIGURATION`，不会假报已发送。SMTP 发送语义是至少一次，极端崩溃窗口可能重复发送。
- 本地 M1 模块测试为 70 项通过（0 失败/错误/跳过），只使用本任务临时 PostgreSQL 集群；不代表连接了真实邮箱、SMTP、CI 或云环境。

### T8 外部占用与统计进度 · 2026-10-22

- M1 接收端已实现 M2/M3 各自独立 bearer 校验、版本单调递增、同版本相同内容幂等、旧/冲突版本拒绝、释放保留来源记录；活跃占用与创建/更新/签到中的预约共用房间→座位锁顺序。
- ACTIVE 占用会在同一事务中取消重叠的 RESERVED/CHECKED_IN 预约、写来源事件并创建待配置通知；不会计成 NO_SHOW。重复请求不重复写通知。
- 统计 API 按上海本地日期/房间汇总，权限和房间范围由后端执行；关闭时段、停用房间/座位与当前 ACTIVE 外部占用不进入可开放分母，重叠外部区间合并只扣一次。
- 统计按查询时资源启用状态及最新占用投影计算，不是完整事件溯源报表；以后修改房间/座位启用状态或覆盖旧占用版本，可能改变过往日期的报告。已 RELEASED 的当前投影行会按 `min(endsAt, updatedAt)` 保留其可识别的历史占用区间。
- 本地 M1 模块 T8 验证为 78 项通过，0 失败/错误/跳过；仅本任务隔离 PostgreSQL/HTTP 契约测试，不代表真实 M2/M3 服务联调、CI 或云验收。
- 本地测试验证契约和 PostgreSQL 行为；M2/M3 服务未在当前仓库，因此不能称为跨组联调完成。

## C/M3 成员5增量交接 · 2026-10-26

本段为追加记录，保留上面的历史原文。工作目录 `/Users/louis/code/campus-hub`，基线 `11488f0`，本地分支 `codex/m3-member5-workorders`；本轮没有commit、push、PR或云端发布。用户明确要求保留其他成员代码和现有结构。

- 成员5已实现报修、范围内查询/派单、维修记录、完工提交、未开始时撤销；M3持久化任务通过真实HTTP调用现有M1来源受限下架/解除接口，确认前显示处理中，单工单解除不影响其他工单。
- 成员6的超时升级、验收评价、通知投递保留带完整交接说明的函数头，当前501/能力关闭。恢复入口是 `WorkOrderService.requestRestorationAfterAcceptance`，须由成员6在保存可信验收记录的同一事务内调用。
- 代码放在原M3占位目录；新增V010、M3契约、独立前端配置/入口、M3 CI和测试材料。未改M1/identity源码、父POM、原路由/客户端/布局/样式/启动脚本、原CI或依赖锁文件。原一键启动不会自动启动M3，使用模块README里的独立命令。
- 本机验证：M3 28项、独立真实M1 1项、原M1/identity 93项、前端29项以及真实三角色浏览器1项全部通过；M3/原前端入口构建、格式/类型检查通过。全部数据库测试使用新建临时PostgreSQL18.3，没有迁移或重置已有开发库。浏览器移动截图经AI查看，仍待组员人工验收。
- 新全局迁移V010必须在提交/合并前与其他分支重新核对编号；M1房间四字段只读授权、M3人员范围配置与服务凭据需相关维护者核对。应用不会自授管理员权限或自动迁移。没有声称完成M2影响链、SMTP、成员6功能、远程CI或生产部署。
- 完整入口为 [docs/m3-delivery.md](m3-delivery.md)，包含需求/任务/架构/风险/AI记录/测试、成员6入口和由成员本人执行的Git上传命令。工具、缓存、测试库、凭据和日志位于忽略目录，不随Git提交。

## C/M3 PR检查超时修复 · 2026-10-27

- 成员本人已提交`a442b4e`、推送M3分支并创建PR #4；上面的“未提交/推送”保留为首次交付时的历史记录。
- 指定检查`40338662358/job/121626993899`在Playwright安装Ubuntu系统依赖时访问Azure源停滞，约6小时后取消；此前M3后端29项、前端29项、格式及两套构建已通过。同一提交另一次M3检查和原项目检查成功。
- 本次仅修改M3工作流，新增`scripts/m3/prepare_ci_apt.py`与测试：处理实际的APT镜像列表并使用Ubuntu官方HTTPS源，设置APT/下载/步骤/作业的等待上限，单列浏览器安装步骤。不修改业务代码、原CI、依赖或数据库迁移。
- 新脚本测试3项、本机真实浏览器1项、工作流格式及diff检查通过。Linux APT安装和修复后的GitHub运行仍待成员上传后验证；本轮AI没有commit/push或重跑远程任务。
- 故障证据、修复说明及上传命令见[docs/testing/m3-ci-timeout-2026-10-27.md](testing/m3-ci-timeout-2026-10-27.md)。

## C/M3 成员6增量交接 · 2026-10-28

本段为追加记录，保留上面的历史原文。工作目录为 `C:\Users\dell\Desktop\lab\campus-hub`，基线为当前 M3 分支 `codex/m3-member5-workorders`；本轮没有 commit、push、PR 或云端发布。用户明确要求只补成员6负责的 M3 超时升级、验收评价、通知投递，且不影响其他部分。

- 验收评价：`AcceptanceService` 已实现报修人、版本和 `WAITING_ACCEPTANCE` 校验；通过必须评分、评价可选，保存验收/审计后在同一事务调用成员5 `requestRestorationAfterAcceptance`；驳回必须填写原因、不能带评分，回到 `IN_REPAIR` 并保留 M1 ACTIVE 来源，提交验收截止时间重置为驳回时间 + 24 小时。页面在待验收时向报修人显示验收表单。
- 超时升级：`EscalationService` 默认每分钟检查 `start_deadline`、`repair_deadline` 和长时间 `STARTING_REPAIR`；记录 `m3_escalation`、审计和通知意图，同一阶段/层级/截止时间只一次。接收人优先房间 `MANAGER`、回退 `DISPATCHER`；不自动验收、不改变工单状态、不解除资源。
- 通知投递：V011 新增 `m3_notification`、`m3_notification_contact`、`m3_escalation`；M1/M2 使用各自独立 bearer 调用 `/api/v1/m3/internal/notifications`，先持久化并按来源+事件键去重；投递 worker 在事务外调用 SMTP，记录尝试/退避/`MANUAL`，受信服务可重试。邮箱只能来自管理员维护的联系人表，浏览器和 M1/M2 都不能指定邮箱。SMTP 默认关闭，未配置时不会假报已发送。
- 数据库与依赖：追加 V011，未修改 V010 或更早脚本；仅 M3 自己的 POM 增加 `spring-boot-starter-mail`，未改父 POM、M1/identity 源码、原路由/客户端/样式/脚本/锁文件。V011 编号需在提交前与其他分支重新核对。
- 验证状态：首次远程 M3 工作流在 testCompile 阶段失败，原因是 `M3IntegrationTest.java:351/357` 将 UUID 查询结果声明为 String；已修正，并用 Prettier 修正两个前端文件。修复后本机实际执行：后端 surefire 37项、real-m1 failsafe 1项、前端 Vitest 31项、格式检查、主/M3生产构建和真实浏览器1项全部通过。V011 随 V001–V011 在嵌入式 PostgreSQL 18.3 上完整迁移并重复校验。上述为本机 Windows/JDK22/Maven 3.8.5 结果，尚未提交/推送后重跑远程 CI；真实 SMTP/邮箱、M2 真实通知调用、浏览器验收闭环和人工评审仍待完成。
- 入口：`backend/m3-maintenance/README.md`、`docs/decisions/004-m3-member6-acceptance-escalation-notifications.md`、`docs/testing/m3-test-plan.md`、`docs/ai-worklog/m3-member6.md`。
