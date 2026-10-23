# M1 测试计划

状态：M1 后端、页面、独立运行时和 CI 配置已实现；隔离环境最近一次全 Maven reactor 为 91 项通过（M1 83、identity 8），审查修复后 M1 OpenAPI 契约测试 4 项、前端 Vitest 21 项通过。2026-10-23，GitHub Actions [run 39894458048](https://github.com/yxf203/campus-hub/actions/runs/39894458048) 对提交 `48ca3f6` 的迁移/构建、后端集成、前端检查和浏览器登录与 M1 测试全部通过。浏览器用例覆盖管理员房间/座位管理、历史再约、签到页和统计页；页面 API fixture 不替代真实后端权限及时间边界测试。真实邮件投递受邮箱来源/SMTP 阻塞，M2/M3 真实联调和课程云部署仍未完成。执行记录只填写实际观察到的命令、数量和结果。

## 自动化测试矩阵

| 类别 | 要验证的行为 | 计划测试层 | 状态 |
| --- | --- | --- | --- |
| 身份与可用性 | 无 SESSION、identity 401/403/超时/格式错误时拒绝；identity 不可用时无业务写入 | Spring HTTP 集成测试 | 已测（T2–T8）；业务接口已接入同一 fail-closed 边界 |
| CSRF 与来源 | token 缺失/错值/过期/换 SESSION/跨 Origin 被拒；合法同源 token 可写 | Spring HTTP 集成测试 | 后端边界已测；Vitest 验证 identity 与 M1 请求分别只带自己的 CSRF 头 |
| M1 权限 | 学生不能管理房间、读取他人预约或统计；固定权限外代码被拒 | Spring + PostgreSQL | 管理权限、本人预约、签到码房间范围、统计权限和统计房间范围均已测 |
| 房间范围 | 房间管理员只访问已分配房间；篡改 path/query 不越权 | Spring + PostgreSQL | 已测：房间/座位/统计等授权范围及越权访问 |
| 房间/座位 | 唯一编码、开放时段不重叠、不跨午夜；未来有效预约阻止静默停用 | Spring + PostgreSQL | 已测：唯一编码、开放区间约束、资源停用与未来预约竞争 |
| 搜索/预约 | 院系过滤、插座条件、未来起始、整点、长度上限、半开区间边界 | Spring + PostgreSQL | 已测（T5） |
| 并发 | 两个事务抢同一座位；预约与外部占用竞争；冲突时最多一个状态成功 | PostgreSQL 多线程集成测试 | 同座位争抢、预约/停用资源竞争已测（T5）；预约与外部占用的房间锁串行测试已测（T8） |
| 预约生命周期 | 只取消本人；开始前整段释放、使用中下整点释放、结束后拒绝；历史不删除 | Spring + PostgreSQL | 本人隔离、前置取消、使用中释放、结束后拒绝和追加事件已测（T6） |
| 动态签到 | 日码正确/错误/跨房间/隔日轮换；-15 分钟起且小于 +15 分钟有效 | 可控 Clock + HTTP 测试 | HMAC 固定向量/房间/日期，正确/错误/跨房间/旧日期码及时间边界已测（T6） |
| 签到限流 | 每用户/预约 10 分钟 5 次；之后锁定 10 分钟；不泄漏 code/key | 可控 Clock + PostgreSQL | 服务层可控测试覆盖 5 次错误、429 和 10 分钟 Retry-After；真实 PostgreSQL 尝试记录/并发锁定仍需补充 |
| 调度与状态 | -15m / +10m / +15m 边界；重复与并发 scheduler 不重复提醒/爽约 | 可控 Clock + PostgreSQL | 已测（T7）：边界、重复/并发幂等、签到后完成 |
| Outbox/邮件 | 事务入列、重试、失败、缺 verified recipient/SMTP 状态诚实 | fake transport + PostgreSQL | 已测（T7）；真实邮箱来源和 SMTP 未配置，未实投 |
| 外部占用 | 来源密钥隔离、递增版本、同版本重放、旧版本冲突、释放、历史、冲突取消 | Spring + PostgreSQL 契约测试 | T8 已测：M2/M3 凭据隔离、同版本重放、同版本变更/旧版本冲突、高版本释放留痕、未知房间/无效时间、预约冲突取消和通知；真实跨组调用待确认 |
| 统计 | 可预约开放座位小时分母、利用率、签到率、取消、爽约的边界口径 | PostgreSQL 集成测试 + 页面 E2E | T8 已测：停用座位、关闭时段、重叠外部占用合并、实际预约占用小时、签到率、取消/爽约计数和授权范围；Playwright 覆盖筛选、指标表和路由权限，统计响应为模拟 fixture |
| 前端单测 | 表单条件、API 错误提示、加载/空态、预约/签到交互、M1 CSRF 请求头 | Vitest | 12 项通过：客户端 CSRF 分流、代理目标、预约 API 与取消提示偏移等 |
| 浏览器 E2E | identity 登录→搜索→预约→本人列表/历史→再约/取消/签到；管理员房间座位维护；统计筛选/权限；键盘与窄屏 | Playwright + 合成账号 | 12 项通过：identity 4、M1 8。真实 API/隔离数据库覆盖搜索预约、取消及房间/座位 CRUD；历史/再约、签到成功 UI、统计页响应使用浏览器 API fixture；无权路由、加载错误、窗口外拒绝通过 |
| 回归 | identity 登录、恢复、CSRF、退出及现有路由不退化 | 现有 Maven/Playwright 套件 | Playwright identity 4 项与 M1 8 项通过；后端 identity 8 项全 reactor 通过 |
| 迁移与初始化 | 空库迁移、重复迁移、应用角色无 DDL/身份敏感表权限、一次性管理员引导 | Flyway + PostgreSQL 集成测试 | 已测（隔离临时数据库） |

## 运行与数据约束

- 所有 PostgreSQL 规则/并发测试只能连到一次性或专用隔离测试数据库；不得连课程共享库或生产库。
- M1 集成测试还要求显式设置 `M1_TEST_DB_DISPOSABLE=true`，并校验 URL 使用本地/CI `campus_test` 数据库。该标记是操作者对数据库可丢弃性的确认，不是共享库安全措施；测试不得重置全局 bootstrap 状态或批量修改 outbox。
- 迁移测试从空库建立 schema，并重复迁移验证不产生副作用；不可重置/清空现存共享数据库。
- 不以 H2/内存数据库替代 PostgreSQL 锁、约束、Flyway 和角色权限验证。
- 浏览器使用合成测试账号。通知测试使用 fake transport；除非有明确测试账号和授权，不向真实邮箱发信。
- 每次验收记录命令、通过/失败数、跳过数、关键失败和本机/CI范围。未运行则明确标记“未运行”。

## 执行记录

| 日期 | 命令/环境 | 结果 | 说明 |
| --- | --- | --- | --- |
| 2026-10-22 | `TEST_DB_URL=.../campus_test bash backend/mvnw -B -ntp verify` | 8 通过，0 失败/错误/跳过 | Java 21、Maven Wrapper 3.9.11；隔离本地 `campus_test`。 |
| 2026-10-22 | `npm --prefix frontend run format:check`, `typecheck`, `build`, `test` | 全部通过；Vitest 1 项通过 | Node 24.19.0/npm 11.17.0。 |
| 2026-10-22 | `npm --prefix frontend run test:e2e` | 4 项通过 | 对照 M1 改动前的现有本机 identity/Vite 服务，使用合成 member 账号；不是远程 CI 结果。 |
| 2026-10-22 | Ruby Psych 解析 M1 OpenAPI、检查 19 个 paths、2 个 security schemes 与 158 个本地 `$ref`，并校验写接口保护头 | 通过 | 手工契约校验；持久化自动契约测试随后端模块测试在 T2 建立，当前无 Node YAML parser。 |
| 2026-10-22 | `cd backend && JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home PATH="$JAVA_HOME/bin:$PATH" bash ./mvnw -B -ntp -pl m1-reservation test` | 19 通过，0 失败/错误/跳过 | T2；含 identity 转发/fail-closed/401/空响应/非本机 HTTP 限制、CSRF session/origin/过期、内部来源凭据隔离与强度、浏览器错误状态 OpenAPI 契约。仅测试服务边界，不代表业务预约或真实 B/M2/M3 联调。 |
| 2026-10-22 | `TEST_DB_URL=jdbc:postgresql://127.0.0.1:55432/campus_test bash backend/mvnw -B -ntp verify`（Java 21；本机 `.env` 仅通过进程环境加载） | 全 reactor 27 通过，0 失败/错误/跳过；M1 19、现有 identity 8 | M1 新增模块与现有 identity 一起通过 Maven verify；使用隔离 `campus_test`，未运行迁移，也不是 CI/云环境结果。 |
| 2026-10-22 | `TEST_DB_URL=jdbc:postgresql://127.0.0.1:55433/campus_test M1_DB_USER=campus_m1 bash backend/mvnw -pl m1-reservation test`（Java 21） | M1 模块 28 通过，0 失败/错误/跳过 | 仅使用本任务创建的临时 PostgreSQL 集群；包括 V004 数据库约束、最小权限、`/me` M1 权限读取及管理员引导。 |
| 2026-10-22 | `TEST_DB_URL=jdbc:postgresql://127.0.0.1:55433/campus_test M1_DB_USER=campus_m1 bash backend/mvnw -pl m1-reservation test`（Java 21） | M1 模块 60 通过，0 失败/错误/跳过 | T6；临时 PostgreSQL 集群；覆盖个人预约隔离、取消状态/事件、签到码权限、HMAC 日码、签到边界和锁定逻辑。 |
| 2026-10-22 | `TEST_DB_URL=jdbc:postgresql://127.0.0.1:55433/campus_test M1_DB_USER=campus_m1 bash backend/mvnw -f backend/pom.xml -B -ntp -pl m1-reservation test`（Java 21） | M1 模块 70 通过，0 失败/错误/跳过 | T7；临时 PostgreSQL 集群；覆盖调度边界、重复/并发处理、outbox 配置状态、fake SMTP 发送与重试。未连接真实邮箱或 SMTP。 |
| 2026-10-22 | `TEST_DB_URL=jdbc:postgresql://127.0.0.1:55433/campus_test M1_DB_USER=campus_m1 bash backend/mvnw -f backend/pom.xml -B -ntp -pl m1-reservation test`（Java 21） | M1 模块 78 通过，0 失败/错误/跳过 | T8；临时 PostgreSQL 集群；覆盖来源密钥、版本幂等/冲突/释放、外部取消及 outbox、预约/占用并发、统计公式/权限范围、OpenAPI 契约。未连接 M2/M3 服务。 |
| 2026-10-22 | `mvn -B -ntp -f backend/pom.xml verify`（Java 25.0.1；隔离 `127.0.0.1:55433/campus_test`） | 全 reactor 86 项通过，0 失败/错误/跳过；M1 78、identity 8 | T9；复验 M1 runtime 依赖调整及现有 identity；不是 Java 21 或 GitHub CI 实机结果。 |
| 2026-10-22 | 前端 `prettier --check`、`vue-tsc --noEmit`、`vite build`、`vitest run`（当前 bundled Node；在 `frontend/` 执行） | 格式、类型和生产构建通过；Vitest 12 项/5 文件通过 | T9；包含 API CSRF 分流、8080/8081 代理目标和取消提示时区等价回归测试。 |
| 2026-10-22 | Playwright Chromium，隔离 identity/M1/Vite 端口 18080/18081/15173，数据库 55433/campus_test | 7 项通过：identity 4、M1 3；0 失败 | T9；真实搜索、预约、本人预约、窗口外签到拒绝、取消、管理员页、权限拒绝、窄屏、加载/服务错误。测试使用合成账号并由管理 API 建测试房间；原有 8080/5173 和工作区开发库未用于该浏览器流程。 |
| 2026-10-22 | `node node_modules/vitest/vitest.mjs run`、`vue-tsc --noEmit`、`vite build`（Node 24） | Vitest 8 通过；类型检查与生产构建通过 | T6；前端预约 API 与 CSRF 单测及全前端类型/构建检查。 |
| 2026-10-22 | `flyway:migrate` 对临时 `campus_migration_test` 空库连续运行两次 | 首次 V001–V004 全部成功；第二次报告 schema up to date，无新迁移 | 一次性本地测试库；未运行原工作区 `campus`/`campus_test` 或共享数据库迁移。 |
| 2026-10-22 | `M1_TEST_DB_DISPOSABLE=true` 下全 Maven reactor `verify`（Java 21.0.13，隔离 55433/campus_test），前端 Prettier/typecheck/Vitest/build | 91 项后端测试通过（M1 83、identity 8）；Vitest 12 项通过；格式、类型和构建通过 | T10 最终复核；测试数据库有显式可丢弃确认。此前 T9 Playwright 已在本机通过，审查修正后另行复跑 7/7，见 validation 末尾。 |
| 2026-10-22 | `flyway:migrate` 对任务临时 `campus_test` 与 `campus_m1_fresh_20261022` 应用 V008；对后者立即重复迁移 | V008 成功；再次运行报告 schema v008 up to date | 仅临时 PostgreSQL 集群；全局编号仍待 A 组/数据库维护者认领。 |
| 2026-10-23 | 前端 Prettier、`vue-tsc --noEmit`、Vitest、Vite production build；Playwright Chromium（`E2E_BASE_URL=http://127.0.0.1:15173`，identity/M1/Vite 18080/18081/15173） | 格式/类型/构建通过；Vitest 12 项通过；Playwright 12/12 通过 | 新增统计页面筛选/权限、历史再约、管理员房间/座位增改停用及签到成功 UI 验收；浏览器数据只使用合成账号和任务隔离库。统计/历史/成功签到页面 API 使用 fixture，后端统计权限/公式及真实签到窗口由 Maven 集成测试验证；未连接 8080/5173、共享库、GitHub CI 或云环境。 |
| 2026-10-23 | 审查修复后前端 Prettier、`vue-tsc --noEmit`、Vitest、Vite build；Java 21 `M1OpenApiContractTest`；Ruby OpenAPI 响应结构检查 | 格式、类型、构建通过；Vitest 21/21；契约测试 4/4 | 新增细粒度操作按钮/签到路由权限测试、签到码 403/服务故障处理和签到成功后隐藏提示测试。本机未单独重跑修复后的 Playwright；之后由下方 GitHub Actions 完整浏览器测试验证。全 Maven reactor 和 PowerShell 7 脚本未在本机执行，详见 `docs/validation.md`。 |
| 2026-10-23 | GitHub Actions `Login framework`，提交 `48ca3f6` | 迁移与构建、后端集成测试、前端检查、浏览器登录与 M1 预约测试全部通过 | 远程 CI run [39894458048](https://github.com/yxf203/campus-hub/actions/runs/39894458048)；不代表真实 SMTP、M2/M3 跨组联调或云部署已验证。 |
