# 当前交接 · 2026-10-21

> 最新远程交付（2026-10-25）：68d5bb9已推送feat/m2-classroom-application，PR #3已创建；实现提交的两次远程CI通过，@azige1评审请求已发出，reviews尚为空。main仍11488f0，未强推或绕过人审。下一成员无需等main即可按 [Git交接](m2-git-handoff.md) 拉取M2分支继续。历史未提交/未发请求的描述不再代表当前状态。

> 2026-10-25 提交授权更新：用户在阅读代理验收结果后明确要求“没问题后你就合入main吧”，据此开始提交功能分支并推进PR。已fetch确认远程main仍为11488f0176f0573d46f7a16e25a466a860cb0595，仅含V001–V009，未发现已合入迁移编号冲突。用户接受交付不等于其他维护者或非作者已评审；PR/CI/合并的实际状态见后续记录及GitHub，不伪造批准，不直接推main或强推。

> M2 最新代理验收（2026-10-25）：两页真实查询/申请/本人回执已实现；本轮重跑后端112、单元32、浏览器26项通过（M2共14个浏览器场景），补齐可代理人工检查和材料。先读 [材料索引](m2-delivery-index.md)、[验收记录](testing/m2-acceptance.md)、[验证报告](testing/m2-verification.md)、[团队同步](m2-team-sync.md)。下文初始化/规划和首轮18项记录为历史，不能覆盖最新结论；真人接受结果、通知、评审、提交/PR仍待实际执行。

> Ubuntu 最新状态（2026-10-24）：已同步 main 11488f0，登录/M1 基线通过；请同时阅读文末 Ubuntu 接入记录和根目录 M2作业执行指南_Ubuntu.md。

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

## Ubuntu 接入 main 后的本机基线 · 2026-10-24

本节更新本机状态，不覆盖前面保留的历史记录。当前 feat/m2-classroom-application 已从 63ed5b5 快进到本轮成功获取的 main 提交 11488f0；仓库已含 M1 与 V001–V009，前文“仅登录/模块占位/主线仅 V001–V003”的历史说明不代表现在。部分 AGENTS.md 的事实描述尚未随 M1 更新，其安全、协作和模块边界约束仍遵守。

- 用户授权使用临时代理同步并继续配置验证。原未提交文档已保全，上游 handover 未被旧文件覆盖；旧本机记录在 docs/handover-ubuntu-before-m1.md，stash 与 .local/pre-m1-sync.cY1nNL/ 仍保留。不要未经核查再次 apply 旧 stash。
- Java21/Node24/npm11 与项目本地 PostgreSQL 18.3 就绪；只监听 127.0.0.1:55432；未更改原 PostgreSQL16、全局 Docker、公共依赖、锁文件、业务源码或迁移。
- campus / campus_test / campus_e2e 按环境隔离，完成既有 V001–V009 与合成账号种子；应用账号受限。.env 由本机随机生成、权限 600，与工具/数据一起由 Git 忽略。
- 实跑结果：后端 93 项（M1 85 + identity 8）通过、前端格式/类型/构建通过及 Vitest 22 项通过、Playwright 12 项通过。浏览器含 fixture 场景，不等于全部真实集成或 M2/M3 联调。详见 docs/testing/ubuntu-m1-baseline.md。
- 本机助手 .local/ubuntu-dev.mjs 管理启动/停止/构建/迁移/测试。普通开发 8080/8081/5173 已启动；E2E 临时三服务已停，数据保留；开发 member 不自动提升管理员。浏览器夹具所需的 member 管理员仅在 campus_e2e；后端合成测试管理员位于独立 campus_test。
- M2 尚未开始业务实现。核查发现：现有房间搜索不是整教室可用性接口；ACTIVE 外部占用会取消重叠个人预约；跨来源占用互斥及超时查证契约仍有缺口。不能按旧计划直接假设“有冲突即拒绝”。
- 下一成员入口：根目录 M2作业执行指南_Ubuntu.md → docs/m2-m1-integration-checklist.md 的 D1–D7 → 与真实成员确认需求/接口/状态/权限/迁移编号 → 查询纵向切片 → 申请纵向切片 → 测试与人工交接。
- 本轮仅新增/更新指南、核查和验证材料及被忽略的本机助手/环境；没有 commit/push/PR。文档与后续 AI 代码均待人工验收后提交，公共接口和 schema 决策不得代签。

## M2 需求与最小协作规划 · 2026-10-25

- 用户明确已能登录并同意 M2 首版方案，本轮要求尽量减少 M1 配合及整理团队通知。只执行设计材料，不将此理解为已获跨组写入/接口变更批准。
- 新增 docs/requirements/m2-classroom-baseline.md、m2-task-breakdown.md，docs/decisions/003-m2-minimal-m1-coordination.md，contracts/modules/m2-approval.openapi.yaml 与 m1-m2-integration-draft.md，以及测试/风险/AI 记录和 docs/m2-team-sync.md；同步现有指南入口。
- 方案由 M2 承担查询/申请/UI/测试，准备限字段只读视图和迁移草案，M1 仅评审读取边界；不要求其新增查询 API/页面。人数上限改为 M2 人工核定申请政策，明确不是物理容量，无核定值不提交；团队若另有容量归属要求需再对齐。
- 不能省掉最终占用原子检查：拟新增显式 non-preemptive 路径，复用 M1 token/版本/锁，旧路径不变，缺新路径时禁止 fallback。该补丁可由 M2 准备但必须 M1 审阅，当前未修改 M1 代码。两页提交只到待审批，最终占用门禁不要求前置于两页。
- 团队消息分别面向 M2 后续页面、M1、数据库/identity/公共前端及 M3；材料尚未发送，回复表为空，没有伪造认领、批准或成员意见。
- 当前还缺：实际共享字段和 SELECT 评审、共用模型确认、授权/人数政策数据责任、迁移编号。V010 仅是本地 V009 后的候选，未认领。收到回复后按 T3/T4 开始真实实现；不创建假 API 或绕过跨组状态归属。
- 本轮只做文档/草案一致性校验（本地链接、OpenAPI JSON/引用结构、需求—用例映射、Git 差异），未运行新 M2 业务测试；此前 93/22/12 仍只属于 10-24 历史基线。未 commit/push/PR、未操作数据库或变更环境。

## M2 个人两页交付 · 2026-10-25（当前增量）

### 实现

用户明确要求全栈完成两页。新增真实教室查询和整教室申请/本人回执UI，5个M2 API，V010四张M2表和三只读视图，受控权限/政策维护脚本与新增测试。applicationId为公开UUID；申请身份取服务端；未来上海同日整点1–4小时、公共/同部门范围、政策和冲突检查；PENDING_REVIEW/NOT_REQUESTED，不占资源。事务锁+请求哈希保证同键并发幂等，申请/事件同事务。

M1生产源码、现有接口、依赖及锁文件均未改；M1SecurityIntegrationTest中两处纯测试稳定性修正需M1审阅（真正过去日期、历史outbox超过50条时按批dispatch）。公共改动为identity组件扫描/明确安全匹配、前端router/layout和CI隔离E2E接线，详见 docs/m2-team-sync.md。

### 本轮实际验证

- 三个本机库V009→V010迁移成功；不清库、不修改已应用历史。
- 完整后端verify112项通过（M1 85、identity 8、M2 19）；前端格式/类型/生产构建通过；单元32项通过；浏览器18项通过且无跳过。
- 真数据库/HTTP提交及刷新回执、6并发幂等、事件故障回滚、权限/范围、冲突和网络丢响应恢复有证据。具体场景与未验证项见 docs/testing/m2-verification.md，截图/报告在Git忽略路径。
- .env/工具/数据未提交；本轮无commit/push/PR、GitHub CI触发、组员评审或生产部署。

### 下一成员入口与当前运行状态

1. 先看 docs/m2-implementation-guide.md，按说明转发端口：5173开发、15173隔离验收。两个本机服务组已启动，均回环监听。
2. campus仍0教室/0政策/0申请；member仅新增M2三项权限，无M1管理员提升。15173连接campus_e2e，明确合成资源可演示，不混作真实校园数据。开发库资源由M1已有管理功能维护、政策由M2真实核定。
3. 负责列表/详情/审批者复用m2_application/applicationId；当前runtime无UPDATE，事件唯一(application_id,event_type)仅适合本轮SUBMITTED。审批另加状态更新授权和可重复动作事件键迁移，先实现不抢占资源确认。
4. 人工验收 docs/testing/m2-acceptance.md；同步消息 docs/m2-team-sync.md；需求/任务/风险/AI记录均已更新。实际发送、反馈、负责人和PR仍由人记录。
5. V010本机已应用。合入前核对全局编号，不擅改已应用脚本，也不把本轮本地授权当作其他维护者批准。当前完整任务书未给出，全课程额外要求由本人核实。

## M2 代理验收与材料补齐 · 2026-10-25（最新）

- 用户明确要求代核查人工检查并补文件。新增8项可重复浏览器检查，覆盖登录入口、参数带入、空白/非法人数、双击、保存链接新标签、键盘、手机申请/回执、错误链接和筛选清旧结果；合计M2浏览器14项。
- 实际重跑后端112、前端单元32、浏览器26全部通过；格式、类型、构建通过。查看桌面查询和移动申请/回执真实截图；逐项记录在docs/testing/m2-acceptance.md，不伪装真人评审。首轮新增测试因读取URL过早失败，等待导航完成后全量复验通过。
- 补docs/m2-delivery-index.md课程材料索引与PR正文；修正后端README、根/前后端/M2局部AGENTS、ui-guidelines、需求V010状态/时段编辑说明，更新任务、风险、团队提醒、操作入口及验证报告。历史记录保留并明确标识。
- 本轮没有修改生产业务逻辑、API/schema/依赖，未改已应用迁移；未自动commit/push/PR/通知或触发远程CI。公共规则仅同步事实，安全、人审、数据范围和不跨写边界未放宽。
- 下一成员：阅读材料索引及验收结论，实际发送通知并协调V010/共享字段/公共接线；本人接受交付后选择文件提交功能分支，PR到main经CI及非作者评审后合并。无需再要求用户逐项重做同样的页面检查。
