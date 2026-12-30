# Campus CI 使用与演示

[统一工作流](../../.github/workflows/ci.yml) 在 push 和 pull_request 时运行，也支持在 GitHub Actions 手动触发。开发分支推送后若已有 PR，可能同时出现分支和 PR 两次运行。展示时选择 PR 的 Checks，并确认提交编号。

[需求与测试追踪矩阵](requirements-traceability.md)按 M1、M2、M3 列出需求、对应测试、未测分支和可直接执行的人工检查。

## 看懂检查结果

```mermaid
flowchart TD
  trigger["Push / PR / 手动运行"] --> db["Database migrations"]
  trigger --> ui["Frontend"]
  trigger --> auth["Identity"]
  trigger --> seats["M1"]
  trigger --> approvals["M2 + D"]
  trigger --> work["M3"]
  db & auth & seats & approvals & work --> http["M3 → M1 HTTP"]
  db & ui & auth & seats & approvals & work --> browser["四组浏览器验收并行运行"]
  db & ui & auth & seats & approvals & work --> pkg["ECS 打包与迁移验证"]
  http & browser & pkg --> result["CI result 汇总全部基础检查和联调结果"]
  result --> deploy["仅满足发布条件的 main 执行 CD"]
```

当前工作流展开为 13 个 CI 任务和 1 个有条件执行的 CD 任务。矩阵内关闭 fail-fast，一个模块失败时，其他独立任务仍可完成。下游需要的检查失败时，相关联调会跳过。汇总任务使用 `always()`，直接读取所有上游组的结果，任一失败、跳过或取消均不能得到成功结论。若整条工作流被取消，请重新运行。

| PR 上的检查 | 验证内容 | 排查入口 |
| --- | --- | --- |
| Database migrations | 在空白 PostgreSQL 18.3 执行 Flyway 迁移和校验，验证版本顺序和依赖 | 首条失败的迁移文件与 SQL 错误 |
| Frontend | 格式、类型、Vitest、主站和 M3 两套构建，以及 CI 浏览器环境脚本测试 | 对应步骤日志 |
| Identity | 登录、会话、CSRF、访问边界 | `tests-identity` |
| M1 seat reservations | 房间、座位、预约、签到、风险确认、统计和通知等 | `tests-m1` |
| M2 approvals and notifications | 申请、审批、撤回、风险查询和公共通知等 | `tests-m2` |
| M3 maintenance | 嵌入式 PostgreSQL、工单、验收、通知、接口契约等 | `tests-m3` |
| Integration / M3 to M1 HTTP | 用本次 M1 的 JAR 验证 M3 资源同步和多工单恢复 | `tests-real-m1` |
| E2E / Login and bookings | 基础登录、个人预约、教室查询和提交等。部分 UI 边界场景使用模拟响应 | `browser-campus` |
| E2E / Two-level approval | 两级权限、驳回、撤回和分页。关闭占用后，终审通过应显示等待资源确认 | `browser-approval` |
| E2E / M1 + M2 + M3 notifications | 真实占用、个人预约风险确认、取消通知、报修提醒、超时和驳回 | `browser-notifications` |
| E2E / Maintenance | 校内维修和校外维修的工单操作 | `browser-m3` |
| ECS / package and database upgrade | 验证发布包和迁移 | 打包和升级步骤 |
| CI result | 汇总上游结果，失败时回到最先报错的任务 | 运行摘要与任务依赖图 |

## 为什么这样拆分

- Identity 和 M2 仍在同一 Maven 工程。Identity 执行 `edu/campus/identity/**` 下的测试，M2 执行其余测试，公共通知 D 目前由 M2 和跨模块场景覆盖。两者在不同进程和数据库中执行，避免后台轮询抢走其他测试的审批任务。共同工程编译失败可能同时影响两个任务。
- M3 继续使用自己的 POM。默认 `verify` 运行模块测试，`real-m1` 配合 Failsafe 单独执行 HTTP 联调。后续任务复用本次运行的 `service-m1`、`service-m2`、`service-m3` 文件，保留 7 天。超过保留期时请重新运行整个工作流。
- [建库脚本](../../.github/ci/database.sh) 只适用于每个任务新建的临时 PostgreSQL 实例。不得对开发库或共享库执行。各任务复用迁移文件，各自持有独立数据，应用使用受限账号。M3 的模块和专用浏览器测试使用嵌入式 PostgreSQL。
- [浏览器启动脚本](../../.github/ci/browser.mjs) 为审批和通知场景通过 M1 管理 API 建立 JA901 与 30 个座位，用[测试数据脚本](../../.github/ci/approval-fixture.sql)配置 M2 权限，复用现有初审和终审账号种子。两组测试分库、单工作线程执行，按次序选取不同日期。通知场景显式启用 `SUBMISSION_SNAPSHOT`，只验证已经提交的个人预约与真实回执，未解决未提交事务之间的严格时间优先级。

## 公开测试结果的范围

GitHub 上的 `tests-*` 和 `browser-*` 附件只包含 `test-summary.txt`，保留 7 天。摘要读取实际 JUnit 用例，统计用例数、失败数、错误数和跳过数。无报告时提示查看任务状态，不能据此认定测试通过。任务退出码仍决定检查是否通过。XML 无法解析时不发布附件，禁止回退上传原目录。

- 浏览器在 GitHub Actions 上关闭跟踪，只生成临时 JUnit。服务、Maven 测试和浏览器的原始输出留在临时执行机上。不要把 HTML、截图、网络跟踪、服务日志或 XML 作为公开附件。用于部署的 JAR、前端和发布包仍由独立步骤传递。
- 失败时先看任务名称、失败步骤和摘要，再用隔离测试库复现。非 Actions 环境保留 Playwright 本地报告和失败跟踪。分享证据前移除登录表单、会话 Cookie、令牌、个人路径和请求正文。禁止把测试配置里的合成凭据复用到部署环境。
- 在根目录执行 `python3 -B -m unittest discover -s .github/ci -p 'test_*.py' -v`，验证失败、跳过、非法输入和已有输出文件等情况。再检查一次真实的失败运行，确认公开附件只有统计信息，失败的任务仍为红色。

## 如何复验

在 GitHub 的 **Actions → Campus CI** 打开目标运行，按上表查看日志和 Artifacts。合并前先确认新的任务名称。若分支保护仍要求旧的 `validate`、`m3` 检查，请由仓库维护者核对并在新工作流成功运行后改选 `CI result`，保留原人工评审要求。工作流文件本身不会修改仓库保护规则。

本地可在仓库根目录运行 `actionlint .github/workflows/ci.yml`。按 [README](../../README.md) 准备可丢弃的开发环境后，常规测试沿用 `./scripts/test.ps1`。其他专项检查可分别运行以下命令。

```powershell
# 在 M1 和 M2 已构建、Maven 已加入 PATH 的情况下
mvn -f backend/m3-maintenance/pom.xml verify
mvn -f backend/m3-maintenance/pom.xml -Preal-m1 test-compile failsafe:integration-test failsafe:verify -DfailIfNoTests=true

# Windows 专用测试库，先按 README 和 .env.example 配好受限账号、跨组凭据和本机工具
./scripts/test-m2-notifications.ps1 -ApprovalOnly
./scripts/test-m2-notifications.ps1 -WithM3
```

后两条命令要依次执行，共用本机专用端口。带 M3 的联调还需要已建好受限角色 `campus_m3`。网页版 CI 的审批、通知场景各自使用全新库，与本机复用历史测试库有区别。

## 讨论课演示建议（约两分钟）

1. 打开新 PR 的 Checks，展示六个基础任务，说明修改共享数据库字段时，怎样让各组独立看到测试结果。
2. 对照 `browser-notifications` 统计和 [通知联调用例](../../frontend/tests/e2e/m2-notifications.spec.ts) 中的 `two reviewers, notifications, real M1 receipt and later booking cancellation`。说明测试先验证未确认的订座被拒，再检查 M1 占用记录、个人预约状态、取消通知和后续报修提醒。对照独立审批场景中的等待确认，解释为什么两级批准仍需要资源回执。
3. 展示[历史失败](https://github.com/yxf203/campus-hub/actions/runs/49718268968/job/153155265972)和 [PR #11 的修复](https://github.com/yxf203/campus-hub/pull/11)。解释旧测试的后台任务如何干扰后续测试，以及关闭测试上下文、隔离数据库如何降低偶发失败风险。该案例来自旧工作流。
4. 回到本次 `CI result` 和任务报告，展示哪些检查真正执行了。没有绿色的远程结果时，明确说明当前展示的是本地验证或失败排查。PR 跳过发布。合并后在主线运行中单独核对 CD 任务和云端版本。
