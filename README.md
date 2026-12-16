# 校园资源服务平台 · 登录框架与 M1 首轮功能

> **统一 CI** · [检查清单与课堂演示](docs/testing/campus-ci.md) · [工作流](.github/workflows/ci.yml)。数据库、前端、登录、M1、M2 和 M3 分开检查，随后执行跨模块联调和四组浏览器验收。下方早期 CI 记录保留作历史参考。

> 2026-12-15 M1 增量已在本地实现并验证：楼宇建房、分时选座、待审风险确认、楼宇统计、站内通知及报修提醒。详见 [M1 增量开发与质量验证](docs/testing/m1-increment-verification.md)。迁移号、人工评审、远程检查和部署仍待确认。

> 2026-10-27 集成更新：本轮已获授权同步main并解决迁移重号，M3保留V010，M2原V010–V013顺延为V011–V014；旧开发库不能直接沿用新迁移历史。必须先读 [迁移编号与旧库处理](docs/migration-renumbering-20261027.md)；最新验证、PR及评审状态见 [Git交接](docs/m2-git-handoff.md)。下方旧编号及旧CI结果为历史。

> Git交付更新（2026-10-25）：M2实现已提交为68d5bb9并推送功能分支，PR #3已创建；该实现提交的push/PR两次远程CI均通过。已请求M1维护者@azige1评审，尚无非作者批准，main未合并。队友可直接从远程M2分支继续；见 [最新Git交接](docs/m2-git-handoff.md)。下方本地复验时“未推送/未触发CI”的说明保留为阶段历史。

> 2026-10-25 最新本地复验：M2 教室查询/整教室申请及本人回执已实现；后端112、前端单元32、浏览器26项通过（含M2浏览器14项），AI已代核查表单、键盘、手机与回执等操作。未代表真人评审、合入main或全M2完成。先看 [交付材料索引](docs/m2-delivery-index.md)、[验收记录](docs/testing/m2-acceptance.md)、[验证报告](docs/testing/m2-verification.md) 和 [团队改动通知](docs/m2-team-sync.md)。下面原M1介绍/远程CI链接是历史记录；本轮没有触发远程CI。

已实现统一登录框架，以及 A 组 M1 的房间/座位管理、可用性搜索与预约、本人预约/历史、取消、动态签到、后台预约状态调度、事务通知队列/SMTP 适配器、M2/M3 外部占用接收端、统计 API 和按日期/房间筛选的预约统计页面。2026-10-23，提交 `48ca3f6` 的 [GitHub Actions 检查](https://github.com/yxf203/campus-hub/actions/runs/39894458048)全部通过，包含迁移与构建、后端集成测试、前端检查和浏览器测试。当前没有已验证邮箱来源或 SMTP 配置，邮件不会被声称为已发送；M2/M3 真实联调、组员人工验收和课程要求的云端部署仍未完成。

## 公共通知与资源确认（2026-10-27本地更新）

公共站内通知已接入右上角铃铛，支持本人通知、已读、未读与审批待办红点；M2已接入真实审批事件及M1公开占用回执。架构、字段、API、配置与未完成边界见 [公共通知与资源集成交接](docs/public-notifications.md)。

资源对接默认关闭。显式选择 `M2_OCCUPANCY_MODE=SUBMISSION_SNAPSHOT` 并配置 `M2_OCCUPANCY_URL` / `M1_M2_TOKEN` 后，使用原提交的共享视图检查及终审前外部占用复查，调用M1现有公开接口；此开发模式**不保证未提交个人事务的原子时间优先级**。M1 已接入待审风险确认、取消通知和报修提醒，需配置对应服务地址及专用令牌；见 `.env.example`。真实占用成功后才显示最终预约成功。

独立真实接口/浏览器验收：先构建M2并准备本机凭据，执行 `./scripts/test-m2-notifications.ps1 -SkipBuild`（使用单独的campus_notification_test及端口，不向手动演示库灌数据）。Windows运行中JAR会锁定，重新package前先停止对应服务。其他模块可调用按来源鉴权的D创建接口，默认未配置来源凭据时禁用。

## M1 增量对接配置（2026-12-16）

M1 的待审风险确认、站内通知和报修提醒分别使用独立凭据，均已写入 `.env.example`。本机由 `./scripts/setup.ps1` 生成并保证成对令牌一致；部署环境需手动配置后重启对应服务：

| 对接 | M1 侧配置 | 对端配置 | 说明 |
| --- | --- | --- | --- |
| 待审风险查询 | `M1_M2_RISK_URL`、`M1_M2_RISK_TOKEN` | `M2_M1_RISK_TOKEN` | 两侧令牌必须相同；M2 侧为空时拒绝访问，M1 查询失败时拒绝提交预约 |
| 站内通知投递 | `M1_D_NOTIFICATION_URL`、`D_NOTIFICATION_M1_TOKEN` | D（identity）的 M1 来源令牌 | URL 或令牌为空时通知留在待投递队列，不假报已发送 |
| 报修事件拉取 | `M1_M3_FAULT_EVENTS_URL`、`M3_NOTIFY_M1_TOKEN` | M3 的 M1 来源令牌 | 只读取 M3 已登记报修事件，游标持久化，失败自动重试 |

- 服务地址仅允许 HTTPS 或本机回环 HTTP，凭据不跟随重定向；风险查询超时可用 `M1_M2_RISK_CONNECT_TIMEOUT_MS`（默认 2000）和 `M1_M2_RISK_REQUEST_TIMEOUT_MS`（默认 3000）调整。
- 验证：启动 identity/M2 与 M1 后打开分时选座；在 M2 建立待审整教室申请，M1 应展示风险并要求确认后才能提交。
- 令牌轮换需同时更新两端并重启；任一端为空时按失败关闭处理。

## 环境与版本参考

M2 审批扩展（本地开发）新增待办、两级处理、申请进度与可复现的审批账号脚本，详见 [审批交接与字段/API说明](docs/m2-approval-handover.md)。复用同学既有申请和教室模型，原表不回写；后续已按用户确认的开发边界接入公开占用接口，详见上方最新通知/资源集成说明；原阶段默认等待资源确认的记录保留为历史。

“我的申请”现补齐状态/提交日期筛选、完整详情及受保护的撤回，详见 [申请生命周期与接口](docs/m2-application-lifecycle.md)。仅第一级尚未通过、未超时且使用时段未开始时允许主动撤回；进入第二级后禁止撤回。旧版已受理的资源释放继续处理。

以下是当前已实际验证的开发环境，供成员安装和排障时对照，不表示其他版本一定不能运行。

| 工具 | 已验证版本 | 使用说明 |
| --- | --- | --- |
| Java JDK | Eclipse Temurin 21.0.12.1+1 | 项目编译目标为 Java 21；优先使用 Java 21 |
| Node.js | 24.19.0 | 前端声明范围为 `>=24.12.0 <25` |
| npm | 11.17.0 | 随上述 Node 提供；使用 `npm ci` 安装锁文件中的依赖 |
| Maven | 3.9.11 | Maven Wrapper 也固定到该版本 |
| PostgreSQL | 18.3 | 优先保持 18 系列；更换主版本需验证迁移与集成测试 |
| PowerShell | 7.6.5 | 附带 Windows 脚本需要 PowerShell 7；Windows PowerShell 5.1 不在已验证环境内 |

主要代码依赖：

| 依赖 | 当前版本 |
| --- | --- |
| Spring Boot | 3.5.16 |
| Flyway | 11.20.3 |
| Vue | 3.5.44 |
| TypeScript | 5.9.3 |
| Vite | 7.3.7 |
| Element Plus | 2.14.7 |

版本的实际来源是 `scripts/setup.ps1`、`.node-version`、`backend/pom.xml`、`backend/.mvn/wrapper/maven-wrapper.properties` 和 `frontend/package-lock.json`。依赖升级时同步这些文件和本表；不要为匹配个人环境随意改动团队锁文件。Spring Boot、Vue 等依赖由构建工具安装，不需要另行手动安装。

`.tools/` 用于存放每位成员自行下载的运行工具，体积较大且与操作系统有关，因此被 Git 忽略。克隆仓库后没有该目录是正常情况：可以使用下面的安装脚本重新生成，也可以使用自己已有的工具按 [已有环境的开发步骤](docs/development.md#已有运行环境--其他系统) 配置。`.local/` 和 `.env` 同样由各自环境生成，不共享数据库文件和凭据。

## 快速开始（Windows x64）

先安装或准备 PowerShell 7，在克隆后的**项目根目录**打开终端。下面所有相对路径均以项目根目录为起点，仓库无需放在特定盘符或个人目录。

附带脚本会把固定版本的 Java、Node、Maven 和 PostgreSQL 下载到本项目的 `.tools/`，不改系统 PATH、不安装系统服务；服务只监听本机。首次安装需要联网。脚本目前面向 Windows x64，其他系统或希望使用已安装工具的成员请参考 [开发说明](docs/development.md)。`common.ps1` 使用 `.tools/` 中的固定目录，不会自动切换到系统中其他版本的工具。

```powershell
# 每位成员首次使用：下载工具、生成自己的本机凭据、安装锁定依赖
./scripts/setup.ps1

# 建库、统一迁移、构建、显式创建演示账号、后台启动
./scripts/start.ps1

# 服务已启动后，执行完整测试
./scripts/test.ps1

# 停止本项目进程和数据库，保留数据
./scripts/stop.ps1
```

访问 **http://127.0.0.1:5173**。账号 **member**，密码是根目录 `.env` 中的 `APP_DEMO_PASSWORD`。该密码由安装脚本随机生成；不要把 .env 上传 GitHub。停用测试账号 `disabled` 不能登录。

`setup.ps1` 默认不创建 M1 管理员。普通开发时不要默认把演示账号 `member` 提升为管理员。完整 `scripts/test.ps1` 会运行浏览器 E2E：测试以 `member` 登录并通过管理 API 创建合成房间和座位，这要求 `member` 具有全局 `M1_ADMIN` 角色；脚本会检查本地 `.env` 中 `M1_BOOTSTRAP_ADMIN_USERNAME=member`，浏览器夹具也会核对管理 API 权限。这只适用于个人可丢弃的开发数据库：必须在该用户首次访问 M1 前设置并启动服务；引导只生效一次，改环境变量不会转移已有管理员。不要在共享或生产数据库启用此配置；若已有数据库完成了其他账号的引导，不要为测试清库，应另行准备独立的可丢弃测试环境。

修改前端自动刷新。修改 Java 后运行 stop 再 start，重新构建后生效。只有代码没变时才使用 `./scripts/start.ps1 -SkipBuild`。脚本不会自动开启浏览器。

## 手动分别启动（数据库、identity、M1、前端）

适合开发时直接查看日志、分别重启服务。以下步骤使用上述 Windows 工具脚本，均在项目根目录的 PowerShell 7 终端中执行；首次使用仍需先运行 `./scripts/setup.ps1`。

### 1. 启动数据库

如果此前通过 start.ps1 启动了后台服务，先停止，避免端口冲突；这一步不会清空数据：

```powershell
./scripts/stop.ps1
./scripts/database.ps1
```

database.ps1 会在后台启动本机 PostgreSQL（55432），并检查、执行尚未应用的统一迁移。数据库启动后，这个终端可以继续用于启动后端。

### 2. 在终端 A 启动 identity 后端

```powershell
. ./scripts/common.ps1
Import-ProjectEnv

java -jar ./backend/m2-approval/target/m2-approval-0.1.0.jar --spring.profiles.active=dev
```

保持窗口打开。identity 地址为 http://127.0.0.1:8080，健康检查为 http://127.0.0.1:8080/api/v1/system/health。

如果 jar 尚未生成，或修改了 Java 代码，先在后端终端按 Ctrl+C 停止服务，再构建并重新执行上面的 java 命令：

```powershell
Invoke-Maven @('package','-DskipTests')
```

仅首次初始化且尚无演示账号时，在构建后运行种子，再重新加载普通应用凭据：

```powershell
./scripts/seed.ps1
Import-ProjectEnv
```

已有账号不需要每次重新创建。Import-ProjectEnv 必须在种子执行后调用，避免后续 Web 服务沿用种子任务的迁移账号。

### 3. 在终端 B 启动 M1 后端

```powershell
. ./scripts/common.ps1
Import-ProjectEnv

java -jar ./backend/m1-reservation/target/m1-reservation-0.1.0.jar
```

M1 监听 http://127.0.0.1:8081，并使用 `.env` 中的 M1 数据库账号、CSRF 密钥和签到码 HMAC 密钥；保持终端运行。

### 4. 在终端 C 启动前端

```powershell
. ./scripts/common.ps1

npm --prefix frontend run dev
```

保持窗口打开，访问 http://127.0.0.1:5173。前端修改会自动更新页面；`/api/v1/m1` 经 Vite 转发到 M1 的 8081，其余 `/api` 转发到 identity 的 8080。

### 5. 停止手动启动的服务

先在前、后端各自的终端按 Ctrl+C，再在项目目录执行 `./scripts/stop.ps1` 关闭数据库。手动启动的前后端不由后台 PID 文件管理，不能只运行 stop.ps1 就认为它们也已停止。

每个新终端都需单独加载 common.ps1；后端还需 Import-ProjectEnv。不要同时使用后台启动和手动启动来运行同一个服务。

## 项目入口

| 路径 | 用途 |
| --- | --- |
| frontend/src/features/identity | 登录页、身份状态 |
| frontend/src/app | 总路由与回跳规则 |
| frontend/src/layouts | 统一工作区外壳 |
| frontend/src/shared | HTTP 客户端、样式变量、通用状态页 |
| frontend/src/features/m1 | M1 搜索预约、本人预约、签到、管理与预约统计页面 |
| frontend/src/features/m2 | M2 教室查询、整教室申请及本人回执 |
| frontend/src/features/m3 | 业务前端占位 |
| backend/m2-approval | identity、M2 查询/申请/审批及公共站内通知服务 |
| backend/m1-reservation | 独立 M1 预约服务，监听 8081 |
| backend/m3-maintenance | 后端占位，不纳入 Maven 构建 |
| database/migrations | 单库统一迁移，后续全组追加在这里 |
| contracts/identity.openapi.yaml | 登录接口契约 |
| AGENTS.md、各目录 AGENTS.md | 成员 Agent 的执行规则 |
| docs/handover.md | 当前交接、验证及遗留项 |

## 技术与边界

Vue 3、TypeScript、Vite、Vue Router、Pinia、Element Plus、Axios；Java 21、Spring Boot 3.5.16、Spring Security、JdbcTemplate、Spring Session JDBC；PostgreSQL 18.3、Flyway。

前端精确依赖见 package-lock.json。后端版本由 Maven parent 管理。当前用 npm 锁文件代替计划中的 pnpm，用 JDBC 代替 JPA，减少登录阶段的额外抽象；原因见 docs/decisions/001-development-baseline.md。

浏览器通过 Vite 将 `/api/v1/m1` 转发到本机 8081，其余 `/api` 转发到 8080。开发数据库监听 55432。每个环境只有一个数据库；campus_test 是隔离测试环境，不是按模块拆库。会话空闲 30 分钟，服务端退出后旧 Cookie 失效。

## 单独构建和检查

PowerShell 先执行 `. ./scripts/common.ps1; Import-ProjectEnv`，让工具和本机配置可用：

```powershell
Invoke-Maven @('package','-DskipTests')
Invoke-Checked $Npm @('--prefix','frontend','run','typecheck')
Invoke-Checked $Npm @('--prefix','frontend','run','test')
```

完整后端测试依赖隔离数据库与种子，应使用 scripts/test.ps1。不要把测试指向共享数据库。数据库独立迁移：scripts/database.ps1；显式开发种子：scripts/seed.ps1。种子用迁移账号执行，应用账号没有创建用户或改表权限。

其他系统可使用现有 Java 21、Maven 3.9、Node 24、PostgreSQL 18，按 docs/development.md 配置；本轮自动安装脚本仅针对 Windows。

## GitHub 协作状态

- A/M1 工作分支为 `m1-reservation`，目标分支为 `main`；不直接改动主分支。
- `docs/ownership.md` 记录 A 组维护者 `@azige1` 与独立评审人 `@Green-0nion`；评审状态以 GitHub PR 页面为准。
- 小组决定暂不启用分支保护；仍按 PR 与人工评审约定协作。尚未配置课程要求的云端部署。
- 提交或推送前检查 `.gitignore` 与改动，确认 `.env`、`.local`、`.tools`、`node_modules`、`target` 及密钥均未加入。
