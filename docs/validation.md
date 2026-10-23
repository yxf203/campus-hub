# 实际验证记录 · 2026-10-21

地点：D:/school/course/project；Windows，本机开发环境。最终完整验收于上海时间约 17:53 完成。

## 实际执行

| 验证 | 结果 |
| --- | --- |
| scripts/setup.ps1 下载/解压工具、生成本机配置、npm ci | 成功；最终锁文件可重新安装 |
| scripts/start.ps1 空库初始化与首次迁移 | 成功；V001–V003，单库单历史表 |
| 重复迁移、重复开发种子、停止后再启动 | 成功；迁移保持 v003，原演示账号仍可登录 |
| scripts/test.ps1：真实 PostgreSQL + HTTP 后端集成测试 | 8 项通过，0 失败、0 错误、0 跳过 |
| Vue TypeScript 检查及生产构建 | 通过；构建输出生成在 frontend/dist |
| Vitest 安全回跳测试 | 1 项通过 |
| Playwright Chromium 浏览器测试 | 4 项通过 |
| scripts/check-auth-guard.ps1 | 模拟错误密码被接受后，测试按预期失败；恢复源码后该测试通过 |
| Prettier 解析代码、project.yaml、OpenAPI、CI、application.yml | 成功 |

后端覆盖：未登录、错误/未知/停用账号、正确密码、Session 轮换、刷新查询、CSRF 拒绝、退出旧 Cookie 失效、过期、节流及恢复、客户端伪造角色、重复账号参数、BCrypt 字节长度限制、应用账号不能 DDL/改用户。

浏览器覆盖：直接访问受保护路由、错误提示、登录、刷新、退出再访问、外部回跳拒绝、键盘提交、手机宽度、404。服务端过期另由后端真实 SessionRepository 验证；浏览器测试通过删除 Cookie 验证失去会话后的路由行为。

本地日志：.local/validation.log、.local/auth-guard-check.log；后端机器报告：backend/m2-approval/target/surefire-reports；浏览器报告：frontend/playwright-report。它们属于本机产物，不上传 GitHub。

## 截图

- [桌面登录](images/login-desktop.png)
- [手机登录](images/login-mobile.png)
- [手机工作区](images/workspace-mobile.png)

截图使用合成账号，没有业务数据。

## 期间修复

- 迁移位置最初指向错误目录：改为 Maven project.basedir 相对位置，并开启目录缺失报错；最终实际执行 3 个迁移。
- 固定 Flyway 11.20.3，匹配 PostgreSQL 18。
- Windows Java 网络初始化问题：通过项目临时目录配置解决。
- 依赖重装遇到开发进程文件占用：先停止服务重装，并在 setup 中加检查。
- 测试文件被默认 GBK 读取导致期望文本损坏：按 UTF-8 恢复，最终完整测试通过。
- 启动命令整体重定向曾导致本机后台进程等待：最终使用正常启动方式；运行日志由脚本分别写入 .local，避免整体重定向启动过程。

## 未验证与后续

GitHub CI 尚未实际运行；没有上传、远程部署或生产验证。未声称已有另一位组员独立完成干净环境安装。M1/M2 审批/M3、跨服务身份接入、跨模块网络写回尚未实现。当前环境是开发模式，生产检查和批准留给后续部署任务。

## M1 T9 增量验证 · 2026-10-22

本轮在隔离 worktree 中完成。浏览器验收使用本任务的临时 PostgreSQL `127.0.0.1:55433/campus_test`，并把 identity、M1、Vite 分别放在 18080、18081、15173；已有 8080/5173 服务未用于这些写操作。账号与密钥均为合成测试值。没有迁移原工作区开发库或课程共享库。

| 验证 | 结果 |
| --- | --- |
| 全 Maven reactor `mvn -B -ntp -f backend/pom.xml verify` | 86 项通过，0 失败/错误/跳过；M1 78、identity 8。运行于本机 Java 25.0.1，连接隔离 `campus_test`。 |
| 前端 Prettier、`vue-tsc --noEmit`、Vite production build | 全部通过。 |
| Vitest | 12 项通过，5 个测试文件。 |
| Playwright Chromium | 7 项通过：原 identity 4 项不变，M1 3 项覆盖搜索、真实预约、本人列表、签到窗口外拒绝、取消、管理员页、无权路由、窄屏、加载和服务错误。 |
| 本地代理冒烟 | `/api/v1/system/health` 经 15173 返回 identity `UP`；M1 `/csrf` 经 15173 到达 18081 并返回未登录 401。 |
| 独立 M1 可执行包 | 复现包内缺 SnakeYAML 时启动失败；依赖改为 runtime 后，实际包在 18081 启动成功，确认包含 `snakeyaml-2.4.jar`。 |

限制（截至 2026-10-22）：没有在 GitHub Actions 上运行这份 CI，也没有 Windows 实机验收、云/华为云部署、真实 SMTP 邮件或 M2/M3 服务联调。统计 UI 当时尚未实施；后续统计页面和补充浏览器验收见 2026-10-23 记录。

## M1 T10 代码审查修正与最终验证 · 2026-10-22

独立只读审查指出三项缺口：M1 集成测试会清理数据库全局引导/outbox 状态；OpenAPI 声明了不存在的管理员预约列表；外部 PostgreSQL 步骤漏掉 `campus_m1` 角色。修正如下：

- 集成测试要求显式 `M1_TEST_DB_DISPOSABLE=true`，并限制到本地/CI 主机上的 `campus_test`；移除全局 bootstrap/outbox 清理，默认身份和自定义角色使用唯一测试名称，修改全局设置的测试在结束时恢复原值。引导逻辑改由无数据库写入的服务测试覆盖。
- `/api/v1/m1/admin/bookings` 没有实现、调用方或需求基线，因此从 OpenAPI 中移除；对应闲置权限不再授予房间列表访问权，并由候选迁移 V008 从权限目录中删除。`/admin/rooms` 继续由 `m1:rooms:manage` 和房间范围授权。
- 外部 PostgreSQL 指引现说明 `campus_m1` 角色、CONNECT 授权及 `M1_DB_URL/USER/PASSWORD`。

| 验证 | 结果 |
| --- | --- |
| 全 Maven reactor `verify`（Java 21.0.13，隔离 PostgreSQL 18.6，`M1_TEST_DB_DISPOSABLE=true`） | 91 项通过，0 失败/错误/跳过；M1 83、identity 8。 |
| 前端 Prettier、`vue-tsc --noEmit`、Vitest、Vite build | 格式、类型和生产构建通过；Vitest 12/12。 |
| Playwright Chromium（审查修正后；identity/M1/Vite 端口 18080/18081/15173） | 7/7 通过，包含 M1 管理员房间页访问；8080/5173 未用于此流程。 |
| Flyway V008 | 在任务临时 `campus_test` 和 `campus_m1_fresh_20261022` 成功应用；后一库重复运行提示 v008 已是最新。 |
| 测试库非破坏性检查 | 全 Maven 测试前放入 bootstrap 状态、`member` 角色、待配置 outbox 和设置值哨兵；测试后均保持原值。之后只移除本次创建的精确哨兵记录，并恢复 bootstrap 标记原值。 |
| `git diff --check` | 通过。 |

限制（截至 2026-10-22）：没有在 GitHub Actions 实际运行、Windows 实机验收、真实 SMTP 投递、M2/M3 服务联调或华为云/其他生产云部署。V004–V008 仍是候选号，合并前须由 A 组与数据库维护者确认全局编号；统计 UI 当时仍待确认，后续实现见 2026-10-23 记录。

## M1 统计页面与浏览器验收补齐 · 2026-10-23

本轮在 `codex/m1-reservation` 隔离 worktree 内完成，没有修改后端、数据库迁移或现有共享数据库。浏览器预览使用任务临时 PostgreSQL 集群和合成账号；identity、M1、Vite 端口分别为 18080、18081、15173。原先运行的 8080/5173 服务未用于本轮浏览器写操作。

| 验证 | 结果 | 范围说明 |
| --- | --- | --- |
| Prettier `--check src tests ...` | 通过 | 检查前端源码、Vitest 与 Playwright 测试。 |
| `vue-tsc --noEmit` | 通过 | 前端 TypeScript/Vue 类型检查。 |
| `vitest run` | 12 项通过，5 个测试文件 | 预约、取消提示、CSRF 客户端、代理和安全回跳。 |
| `vite build` | 通过 | 生产构建完成。 |
| Playwright Chromium | 12/12 通过：identity 4、M1 8 | 登录、真实 M1 搜索/预约/取消、房间/座位管理增改停用恢复、历史再约、签到页成功交互、统计筛选和无权限拒绝。 |

统计页面通过 `m1:statistics:read` 路由授权，默认查询最近 7 个上海本地日期，支持开始/结束日期及选填房间编码，表格展示开放座位小时、预约座位小时、利用率、签到率、取消数和爽约数。统计页面 E2E 对 `/m1/me` 和统计响应使用 fixture，验证的是授权入口、查询参数和表格呈现；统计公式、权限与房间范围由 2026-10-22 全 Maven reactor 的 PostgreSQL 测试验证。本人历史/再约和签到成功页面流程也用 fixture 验证 UI；签到成功 API、日码与时间窗口由后端可控时钟 HTTP 集成测试覆盖。

新增管理员 UI 测试会在个人隔离测试库创建并保留 `E2E-UI-LIB`/`E2E-UI-01` 合成资源；预约流程会留下取消历史。这些不是课程真实数据。完整 Maven reactor 最近一次验证仍为 2026-10-22 的 91 项通过（M1 83、identity 8）；此前 2026-10-23 的一次复核仅涉及前端和文档，没有重跑后端套件。

调试留痕：最初全量 E2E 中，预约成功测试使用宽泛的 `role=status` 定位，同时匹配成功提示与空座位提示；修正定位后测试通过。管理页测试在保存后未重新选中座位，实际上没有发出停用请求；追踪确认后补上重新选择和 PATCH 请求体验证，最终完整 12 项通过。这两处均为测试夹具/定位问题，没有据此修改业务后端。

截至本节统计页面补齐时，未验证项包括：GitHub Actions 实际运行、Windows 实机、真实 SMTP 投递、M2/M3 实际服务联调、identity/接口跨组确认、V004–V008 与其他组的最终冲突核对、`@Green-0nion` 人工评审，以及华为云/其他生产云部署。后续 GitHub CI 结果见文末“GitHub Actions 远程验证”；小组决定暂不配置主分支保护。

## 提交前复核 · 2026-10-23

| 检查 | 结果 | 说明 |
| --- | --- | --- |
| Prettier、`vue-tsc --noEmit`、Vitest、Vite production build | 全部通过；Vitest 12/12（本次权限/签到修复前） | 直接使用当前工作树已安装依赖及 Node 24.19。修复后的最新结果见下文。 |
| Playwright 登录/业务 E2E 复跑 | 11 项在登录处失败，1 项登录页检查通过 | 误将主工作区 `.env` 密码用于隔离预览的合成账号；业务断言未执行。这不是有效的功能回归结果。尝试触发登录限流后停止，没有继续重试；此前正确隔离环境的 12/12 发生在本次权限/签到修复前。 |
| Maven 后端完整套件 | 本轮未重跑 | 当前 shell 默认 Java 17，项目目标为 Java 21；最近一次有记录的完整 reactor 结果为 2026-10-22 的 91/91。 |
| GitHub 状态（本节提交前） | 当时当前分支 CI 未运行、未推送、无 PR | 这是本节记录时的状态；后续远程状态见下方“GitHub Actions 远程验证”。 |

版本与评审记录：A 组于本次提交准备中确认认领 V004–V008；远端主分支现有迁移为 V001–V003。`@Green-0nion` 被指定为本次独立评审人，尚未完成评审。发布仍须遵守风险登记：先应用全部待迁移再启动 M1，不支持只部署 V004 后运行服务。

## 代码审查修复复核 · 2026-10-23

| 检查 | 结果 | 说明 |
| --- | --- | --- |
| Prettier、`vue-tsc --noEmit`、Vitest、Vite production build | 通过；Vitest 21/21（7 个文件） | Node 24.19；覆盖细粒度预约操作、签到码 403 与服务端故障区分、签到路由组合权限、签到成功后隐藏无关提示。 |
| OpenAPI 角色分配成功响应 | Java 21 下 `M1OpenApiContractTest` 4/4 通过；YAML 解析及 `application/json` → `RoleAssignment` 检查通过 | 仅运行契约测试类；全 Maven reactor 未重跑，最近一次完整 91/91 结果见前文。 |
| `scripts/test.ps1` 管理员前置检查 | 已加入脚本；本机未执行 | 当前环境没有 PowerShell 7；Windows 实机验证仍待进行。Playwright 夹具也会在管理员 API 返回 403 时给出专门提示。 |
| Playwright E2E（本机） | 本轮未单独运行 | E2E 测试已改为模拟每日签到码 403 并验证用户仍可输入房间公告码；修复后的浏览器测试随后由 GitHub Actions 远程运行并通过，见下文。 |
| GitHub / 分支状态（本节记录时） | 当时未推送、未创建 PR | 本节为推送前的历史记录；当前远程分支及 CI 状态见下文。 |

## GitHub Actions 远程验证 · 2026-10-23

GitHub Actions [run 39894458048](https://github.com/yxf203/campus-hub/actions/runs/39894458048) 针对提交 `48ca3f6777bc66afe2405da1cf385c7d5e7f3c58`（`m1-reservation`）成功完成。远程工作流中容器初始化、迁移与构建、合成数据初始化、后端集成测试、前端检查、浏览器登录与 M1 预约测试均通过。该结果不代表真实 SMTP 投递、M2/M3 跨组联调、Windows 实机或课程云环境已验证。

`m1-reservation` 已推送，目标分支为 `main`；没有直接修改 `main`。小组决定暂不启用主分支保护，仍通过 PR 和人工评审协作；评审及 PR 状态以 GitHub 为准。华为云/生产部署尚未配置。
