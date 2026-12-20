# Campus Hub 课堂演示 · 从 PR 检查到华为云运行

前两部分保留 2026-12-20 手动部署的历史案例，第三部分用于演示自动部署。主讲约 5 分钟。投屏前关闭密码文件、密钥和远程配置页面。

**开场可以这样讲**

> 我们先看一次真实的提交怎样被检查，再看一个测试失败如何被修复。最后到华为云核对当前运行版本和数据库升级记录。PR #13 展示的是 CI，云端第 3 次发布由人触发。演示自动部署时，我们再选一条合入 main 后的运行，对照部署任务和云上的版本。

## 第一部分　按这个顺序点，今天就能演示

| 时间 | 打开页面与操作 | 建议讲法 |
| --- | --- | --- |
| 0:00–0:35 | [PR #13](https://github.com/yxf203/campus-hub/pull/13) → Files changed → [当时的 ci.yml](https://github.com/yxf203/campus-hub/blob/ccd9e2a850065b717cf777a37b708dc4a11f527d/.github/workflows/ci.yml) | 这次合并统一了三个模块的检查。我们把检查步骤与代码一起版本管理。分支推送、PR 更新和手动运行都可以触发。 |
| 0:35–1:15 | [PR 检查图](https://github.com/yxf203/campus-hub/actions/runs/49795333512) → 找 12 个任务 → [CI result](https://github.com/yxf203/campus-hub/actions/runs/49795333512/job/153416582664) | 先做数据库、前端、身份、M1、M2、M3 六项基础检查。下游有一次 M3 调 M1 的 HTTP 联调和四组浏览器测试，最后汇总为一项结果。这里是 6 + 1 + 4 + 1，全部成功。Artifacts 的数量恰好也是 12，代表保存的报告和构建文件。 |
| 1:15–2:05 | [合入 main 后的独立运行](https://github.com/yxf203/campus-hub/actions/runs/49796579028) → [Database migrations](https://github.com/yxf203/campus-hub/actions/runs/49796579028/job/153417502386) → 展开 `Migrate and validate an empty campus database` | PR 上检查的是 `3e3edbe`，合并后检查的是 `ccd9e2a`。这里在临时 PostgreSQL 上执行 Flyway 迁移与校验。当时仓库到 V020。这个步骤能找到版本冲突、SQL 或依赖错误，不会更改演示库。 |
| 2:05–2:45 | [跨模块通知测试](https://github.com/yxf203/campus-hub/actions/runs/49796579028/job/153418639696) → 展开 `Run M1 + M2 + M3 notifications` → [对应测试源码](https://github.com/yxf203/campus-hub/blob/ccd9e2a850065b717cf777a37b708dc4a11f527d/frontend/tests/e2e/m2-notifications.spec.ts#L199) | 先提交整室申请，再尝试个人订座。未确认风险时后端拒绝，确认后才接受。初审、终审通过还要取得 M1 回执。测试核对申请终态、后来的个人预约被取消和收件人通知。这里把几个模块真实连在一起。 |
| 2:45–3:30 | [失败作业](https://github.com/yxf203/campus-hub/actions/runs/49718268968/job/153155265972) → `Backend integration tests` → [PR #11](https://github.com/yxf203/campus-hub/pull/11) → [合并后复验](https://github.com/yxf203/campus-hub/actions/runs/49722490654) | 这是统一 CI 以前的案例。测试期望最终通过，偶尔仍得到 `CONFIRMING`。旧的 Spring 测试上下文还在轮询，先领了另一组的资源任务。修复是在相关测试类结束时关闭上下文，并核对占用调用次数和最终状态。保留业务校验，复验通过。 |
| 3:30–4:20 | 在浏览器输入演示机公网 IP，展开迁移记录和构建摘要，再打开[隧道版本接口](http://localhost:9000/api/v1/system/version) | 页面约每 20 秒采集一次。第 3 次手动发布先备份，再执行 V020 到 V021 的升级。V021 分离报修权限。当时页面显示的是本机构建摘要 `febacb670817…`，和隧道接口返回的 revision 对得上。该次手动发布包含当时尚未推送的变更，不能把它说成 PR #13 生成的发布包。 |
| 4:20–5:00 | 从[工作区](http://localhost:9000/app)登录 `roomadmin` → 查看房间与座位 → 预约统计 → 退出 | 公网 IP 展示部署信息，完整业务使用 SSH 隧道。专用账号能看到两个入口。额外演示时直达 `/app/m3` 会被拒绝。账号切换请退出或使用不同浏览器配置文件。 |

**解释绿色检查时留意三点**

- PR 的运行用时 5 分 29 秒，main 的运行用时 5 分 10 秒。现场提交时可先展示触发，再切到已完成记录。两次运行均在 2026-12-16。耗时只代表当次运行。
- [双级审批测试](https://github.com/yxf203/campus-hub/actions/runs/49796579028/job/153418639769)覆盖等待资源确认等情形。[通知联调](https://github.com/yxf203/campus-hub/actions/runs/49796579028/job/153418639696)覆盖真实占用。可以从运行首页下载 `browser-notifications` 报告，核对用例 `two reviewers, notifications, real M1 receipt and later booking cancellation`。报告保留有期限，过期时用日志和固定版本源码。不要投屏原始 Cookie 和请求追踪。
- 状态页 5 项检查覆盖两个健康接口、M1 未登录返回 401、版本一致和数据库记录。401 表示服务有响应且拒绝未登录访问。它不能证明预约或维修业务全部正确。业务验收另看上方集成测试和角色演示。

## 第二部分　老师问数据库升级怎么保证

1. 打开 [CI 建库脚本](https://github.com/yxf203/campus-hub/blob/ccd9e2a850065b717cf777a37b708dc4a11f527d/.github/ci/database.sh)。按任务新建隔离数据库，运行 `flyway:migrate` 和 `flyway:validate`。CI 检验代码库能否从头建库。
2. 打开本地 [接收与发布程序](../../deploy/ecs/receive.py#L95)。服务器取得锁并校验压缩包、版本和摘要，停止应用、用 `pg_dump` 备份、校验备份目录，再用 [Migrate.java](../../deploy/ecs/Migrate.java) 迁移和校验，更新权限、切换目录、重启服务、执行[登录与接口检查](../../deploy/ecs/smoke.py)。失败时尝试切回前版程序，数据库不会自动降级。备份目录可读不等于已经完成恢复演练。
3. 展开状态页的 Flyway 表。V001–V020 为第一次空库升级，第二次同包发布没有新迁移，不会多出 20 条。V021 在之后单独写入。可以说明 [V021](../../database/migrations/V021__separate_m3_workspace_access.sql) 分离工作区与报修访问权限，原角色仍可报修，新增的房间维护角色不默认拿到报修权限。历史表只能证明迁移发生，谁触发要另看流水线和部署记录。
4. 如果追问为什么看到 localhost，在演示电脑运行个人目录里的 `verify-ecs.cmd`，用同一个随机请求编号核对 SSH 目标、云端服务和 Nginx 日志。SSH 连接中断时先运行 `open-ecs.cmd`。远程操作前确认在自己的电脑上，不展示私钥。

## 第三部分　怎样才算一次完整自动 CD

打开[工作流](../../.github/workflows/ci.yml)和 [Campus CI 运行列表](https://github.com/yxf203/campus-hub/actions/workflows/ci.yml?query=branch%3Amain+event%3Apush)。PR #13 的历史运行到 `CI result` 结束。选择新增发布步骤后的 main 推送，检查 CD 是否成功。首次成功前只展示已验证的部分。

### 课前一次性准备

- 保留 V021 及原有权限校验。该演示库已经应用 V021，不能直接拿只有 V020 的旧代码发布。确认其他组没有另占 V021。若产生冲突，先协调迁移历史，不能直接改已执行的脚本。
- 按[部署手册](../ecs-ssh.md)配置 ECS 专用 WireGuard 和 SSH 发布公钥，验证访问路径及主机指纹。仅供演示者使用的 SSH 隧道不会让 GitHub 执行机自动连上 ECS。
- 设置 GitHub Environment `campus-ecs`，限定受保护的 main。配置 `ECS_IP`、`ECS_KNOWN_HOSTS`、`ECS_SSH_KEY`、`ECS_WG_PRIVATE_KEY` 和 `ECS_WG_PUBLIC_KEY`。使用独立受限发布密钥。准备好后再启用仓库变量 `ECS_DEPLOY_ENABLED=true`。任何截图都只展示名称。参考 [GitHub 部署环境](https://docs.github.com/en/actions/how-tos/deploy/configure-and-manage-deployments/manage-environments)。
- main 的分支保护对包括管理员在内的全组生效。先开 PR 并人工评审，保持分支与主线同步，等待必需的 `CI result` 成功。核对打包验证后由人合入 main 并完整演练一次。课堂上使用后续小改动展示版本变化。网络、审批和首次安装都应提前检查。

### 现场沿用一次真实变更

| 观察点 | 操作及证据 |
| --- | --- |
| 提交前 | 记录公网页的旧构建号、最近迁移和采集时间。先确认启动版本已经接通 CD。 |
| 触发 | 从最新 main 新建演示分支，只改一处工作区提示文案，审查差异、提交、推送并开 PR。从 Checks 展示新运行。 |
| CI | 原有检查加 `ECS / package and database upgrade`。它用同次运行的三个 JAR 和统一前端打包，在临时库跑两遍迁移，确认第二遍应用 0 条、已有测试账号仍在。PR 不部署。 |
| 合并 | 同学评审后合并，记下 **main 合并提交** 的完整 SHA。从 Actions 选择对应的 main push。若启用了环境审批，展示授权步骤。 |
| CD | `CI result` 成功后检查最新 main，建立专用通道并发送同次产物。展开 `CD / SSH to Huawei ECS`，看备份、Flyway 输出、健康检查、`DEPLOYED` 和运行摘要。 |
| 验收 | 对照 main SHA、运行 ID、摘要中的包 SHA256 与云端状态页。再看隧道中的 `/revision.txt`、`/api/v1/system/version` 和修改过的文案。纯前端变更不会增加数据库版本，Flyway 应显示应用 0 条。 |
| 失败时 | 记录第一个失败任务、失败前后版本和状态。旧提交、CI 失败、开关关闭时不能宣称发布成功。失败部署若已迁移，先评估兼容性与备份，再决定如何恢复。 |

**最后一句可以这样说**

> 现在我们能分别证明提交通过了自动检查、云端完成了部署和数据库升级。要证明全流程自动完成，还需要同一次 main 运行里的成功部署任务，以及云端相同的提交号、发布编号和包摘要。
