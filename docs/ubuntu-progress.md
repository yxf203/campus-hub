# Ubuntu 开发进度与后续步骤

## 当前状态：2026-10-25 两页及代理验收已完成

用户要求代做人工检查后，AI已补8个浏览器场景并完整重跑：后端112、单元32、浏览器26通过，0失败/跳过；已实际查看桌面查询/移动申请/回执截图。验收表改为真实AI执行记录，新增 [材料索引](m2-delivery-index.md)，修正需求/README/规则中的过时状态。本人仅需审阅接受结果、实际通知及推进人审PR，不必重做整套点击。没有提交/推送/代发消息或改已应用迁移。

用户已明确授权完成M2两页，本轮真实查询/提交/本人回执及测试已落地。优先阅读 [交付与操作指南](m2-implementation-guide.md)、[验证报告](testing/m2-verification.md)、[人工验收](testing/m2-acceptance.md) 和 [当前团队通知](m2-team-sync.md)。5173为无真实资源的开发库，15173为明确合成数据的隔离演示库。下方规划与旧基线均为历史记录，不覆盖本节。


## 历史：2026-10-25 实现前的 M2 规划包

- 用户已确认能够登录，并同意有授权才可申请、提交不预占、最终批准不挤占个人预约、全 M2 共用申请模型的方向。
- 本轮已保存需求基线、ADR-003 最小协作设计、M2 OpenAPI 草案、共享读/严格占用提案、任务/测试/风险/AI 记录和可复制团队同步消息。入口：[团队同步包](m2-team-sync.md)。
- 减少 M1 工作：M2 准备共享读视图/查询及申请；人数上限暂由 M2 人工核定且明确不是物理容量。M1 仅评审共享字段与后续严格占用小补丁；没有擅自将这些变为已批准实现。
- 本轮只修改文档/契约草案并做结构/链接一致性检查，没有新增业务源码、DDL、数据库授权、迁移或数据；没有重新跑 10-24 的业务测试，也没有提交/推送/代发消息。
- 下一步是实际团队回复、权限/政策责任和迁移认领，再开始两页。未实现项继续如实列出，不以文档代替功能完成。


## 2026-10-24：代理同步与新版基线完成（历史基线）

- 使用用户提供的临时代理成功 fetch，当前 feat/m2-classroom-application 已快进到 main 的 11488f0。
- 通过有名 stash 和 .local/pre-m1-sync.cY1nNL/ 备份保护原文档；上游 handover 保留，旧本机 handover 另存 docs/handover-ubuntu-before-m1.md。stash 未删除，不能不经检查再次 apply。
- 项目本地 PostgreSQL 18.3 已安装，源码官方 SHA-256 校验通过；只监听 127.0.0.1:55432，未更改已有 PostgreSQL 16 或 Docker 服务。
- campus、campus_test、campus_e2e 都完成 V001–V009 和合成账号种子。后两者是独立可丢弃测试环境；普通开发库不运行破坏性测试。
- .env 随机生成且权限为 600；应用使用 campus_identity/campus_m1，迁移单独使用 campus_migrator；凭据和本机工具已确认由 Git 忽略。
- 本机助手 .local/ubuntu-dev.mjs 提供启动、停止、迁移、构建与测试；普通开发 member 不自动提升管理员。E2E 所需 member 管理员只在新建 campus_e2e 中引导。
- 本轮实际验证：后端构建、verify 93 项（85 M1 + 8 identity）；前端格式/类型/构建通过、Vitest 22 项；Playwright 12 项。覆盖与局限见 docs/testing/ubuntu-m1-baseline.md。
- 开发服务 8080/8081/5173 已启动；临时 E2E 服务已停止，数据/报告保留。
- M2 的真实接口差异和 D1–D7 待决事项已写入 docs/m2-m1-integration-checklist.md；业务代码、表和两页仍未实现。下一步是团队确认政策与需求/契约，不再从工具安装开始。
- 本轮未 commit/push/PR；未更改业务源码、公共依赖、锁文件或已应用迁移。

完整操作、SSH 转发、阶段完成标准见 [新版执行指南](../M2作业执行指南_Ubuntu.md)。以下内容是历史记录，失败 fetch、待配置数据库及旧版测试数量均已被本节更新，不要重复执行过时步骤。

## 历史记录：此前网络阻塞与初始化阶段

## 2026-10-24：M1 合入后的更新说明

- 用户告知 M1 已合入远程 main；本机 HEAD 和缓存 origin/main 仍是初始化提交 63ed5b5，尚未同步。
- 本次 git fetch 因 GitHub HTTPS 连接超时失败；官方 raw 超时、未认证 API 返回 404，未能核实远程提交、接口和迁移。未合并、stash、提交、推送或更改数据库。
- 下一步改为：保存未提交文档 → fetch/同步 main → 核对 M1 实际交付 → 跑通新版登录/M1 → 基于真实接口开发 M2 两页。
- 最新顺序、Git 操作条件和阶段验收以 [执行指南 S 阶段与最新路径](../M2作业执行指南_Ubuntu.md) 为准。以下 2026-10-23 内容保留为旧初始化框架验证记录，单服务启动、权限、迁移和测试数量不可直接视作新 main 的状态。

完整的分阶段操作与验收清单见 [M2 作业执行指南（Ubuntu）](../M2作业执行指南_Ubuntu.md)。当前用户终端也已确认 Node 24.19.0 / npm 11.17.0；下面保留实际环境验证记录。

记录日期：2026-10-23。项目目录：

`/storage/yyl/schoolworks/1_ruanguo/campus-hub`

## 1. 当前到哪一步

当前处于「环境准备与基线验证」阶段：Java、Node/npm、前端验证、后端打包已完成；数据库初始化与真实登录链路尚未完成。M2 两页业务尚未开始实现。

| 项目 | 本机实际状态 | 依据/说明 |
| --- | --- | --- |
| Git 仓库与功能分支 | 已完成 | 当前分支 feat/m2-classroom-application；本轮未提交或推送 |
| Java/Javac | 已完成 | OpenJDK 21.0.8；schoolworks 下由 zsh 自动切换 |
| Node.js/npm | 已完成 | Node 24.19.0、npm 11.17.0；进入 campus-hub 及子目录自动切换，离开恢复原路径 |
| Maven Wrapper | 已完成 | 3.9.11，使用 Java 21；可用 bash backend/mvnw 调用 |
| 前端依赖 | 已完成 | npm ci，保持 package.json 和锁文件不变 |
| 前端类型检查 | 通过 | npm --prefix frontend run typecheck |
| 前端单元测试 | 通过 | 1 个 Vitest 测试；不是完整业务测试 |
| 前端生产构建 | 通过 | npm --prefix frontend run build |
| 后端打包 | 通过 | package -DskipTests；首次下载依赖中断，重试成功 |
| PostgreSQL | 待配置 | 本机客户端与运行集群为 16.9/16，现有集群端口 5435；仓库要求 18 |
| 项目环境变量 | 未配置 | 根目录没有 .env；未创建项目数据库凭据 |
| 开发/测试库、迁移、演示账号 | 未验证/待配置 | 本轮未连接已有数据库或执行迁移 |
| 后端集成测试、浏览器 E2E | 未运行 | 需要隔离数据库与已启动的服务 |
| M2 需求基线与接口契约 | 待完成 | 上一级工作计划是讨论材料，不等于已确认的业务需求 |
| 教室查询、整教室申请页面 | 未实现 | 模块仍是占位目录 |

本机新增的工具、依赖和构建产物位于已忽略的 .tools、.local、node_modules、target、dist 下。没有修改业务代码、依赖版本或锁文件。

## 2. 让当前已打开的终端生效

在当前 zsh 终端执行：

```bash
source ~/.zshrc
cd /storage/yyl/schoolworks/1_ruanguo/campus-hub
java -version
javac -version
node --version
npm --version
```

预期依次看到 Java/Javac 21.0.8、Node v24.19.0、npm 11.17.0。新打开的交互式 zsh 会自动加载切换规则。

Node 安装在项目 .tools/node-v24.19.0-linux-x64，下载自 Node 官方发布目录并通过对应 SHA-256 校验。自动切换配置在本人 ~/.zshrc，属于本机设置，不会随仓库传播给组员。它只对 campus-hub 生效；此前 Java 规则对整个 schoolworks 生效。

CI、非交互 shell 不依赖 ~/.zshrc。需要手动运行构建时，可在项目根目录显式选择工具：

```bash
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
export PATH="$PWD/.tools/node-v24.19.0-linux-x64/bin:$JAVA_HOME/bin:$PATH"
export MAVEN_USER_HOME="$PWD/.local/maven"
bash backend/mvnw -version
```

## 3. 原计划：完成数据库与登录基线（现需先同步并核对 M1）

1. 准备项目独立的 PostgreSQL 18 实例。当前服务器已有 PostgreSQL 16 在 5435 运行；优先另外准备符合项目约定的实例，确认 55432 空闲后再使用该端口。安装方式取决于服务器可用权限和管理员约定。
2. 在项目实例中建立迁移账号 campus_migrator 和受限应用账号 campus_identity，以及开发库 campus、测试库 campus_test。账号权限按 docs/development.md 与 database/README.md 设置。
3. 配置本机 DB_URL、DB_USER、DB_PASSWORD、DB_MIGRATION_USER、DB_MIGRATION_PASSWORD、APP_DEMO_PASSWORD。个人 .env 不提交；应用不会自动读取 shell 格式的 .env，需要显式加载或导出。不要使用别人的已有数据库凭据。
4. 对开发库执行统一迁移；测试库另行迁移。V001–V003 保持原样，新增业务迁移以后由全组认领版本。
5. 使用迁移账号执行一次 dev,seed 初始化合成账号，然后使用应用账号启动正常服务。
6. 启动前端，通过 SSH 转发访问登录页，验证登录、刷新后会话恢复、退出。
7. 准备隔离测试库种子，运行后端集成测试；浏览器 E2E 应连接隔离测试用的前后端。测试配置见 frontend/playwright.config.ts。

完成条件：能在 Ubuntu 上真实登录、刷新和退出；后端集成测试与浏览器 E2E 通过，实际结果写入验证记录。达到这一步，才能将「环境准备和登录基线」标为完成。

配置好变量后，在项目根目录执行迁移与构建：

```bash
(cd backend && bash mvnw -N -Pmigrate flyway:migrate)
bash backend/mvnw -f backend/pom.xml -B -ntp \
  -Dmaven.repo.local="$PWD/.local/maven/repository" package -DskipTests
```

开发种子使用仅对该命令生效的迁移账号：

```bash
DB_USER="$DB_MIGRATION_USER" DB_PASSWORD="$DB_MIGRATION_PASSWORD" \
  java -jar backend/m2-approval/target/m2-approval-0.1.0.jar \
  --spring.profiles.active=dev,seed --spring.main.web-application-type=none
```

随后在服务器终端 A 用应用账号启动后端，在终端 B 启动前端：

```bash
# 终端 A：DB_USER 应为 campus_identity，DB_PASSWORD 为应用账号密码
java -jar backend/m2-approval/target/m2-approval-0.1.0.jar --spring.profiles.active=dev

# 终端 B：项目根目录
npm --prefix frontend run dev
```

本地电脑建立转发，再用浏览器访问本机 127.0.0.1:5173：

```bash
ssh -N -L 5173:127.0.0.1:5173 用户名@服务器地址
```

## 4. 登录基线完成后，按顺序推进业务

| 顺序 | 要做什么 | 产物和完成条件 |
| --- | --- | --- |
| 1. 两页需求基线 | 确认查询条件、申请字段、资格、时间粒度、容量、冲突、是否预占以及初始状态 | 建议新增 spec/m2-classroom-application.md；每条需求有编号、验收场景、验证方式；待决项保留 |
| 2. 任务与责任 | 按查询和申请的完整功能分工，标出 M1、身份权限、数据库等依赖 | 任务清单含负责人、前置依赖和完成标准；公共改动有真实协调记录 |
| 3. 接口与数据契约 | 与 M1 确认教室主数据、查询范围和资源最终裁决；与 M2 同伴约定申请字段、状态及审批交接 | contracts/modules 下保存契约，含成功、无权、校验失败、冲突与重复请求；数据迁移版本先认领 |
| 4. 查询闭环 | 接通真实教室数据、查询 API、教室查询页、错误与空结果、进入申请 | 按条件查询有正确结果，带教室 ID 与时段进入申请页；接口无权场景有测试 |
| 5. 申请闭环 | 后端资格/字段/资源校验、申请持久化、申请表单、重复提交处理和回执 | 提交后得到申请编号和待审批状态；后端可查到记录，失败不留下错误申请 |
| 6. 测试与第一次 Review | 演示查询到提交；覆盖越权、重复请求、状态变化和失败；记录 AI 参与、人工验证和风险 | 需求→实现→测试可追踪；真实的提交历史、评审记录、演示和未决问题 |
| 7. M2 后续集成与第二次 Review | 与负责列表/详情/审批的同伴联调，打通 M2→M1 网络占用与解除；推进迁移、测试和部署流水线 | 主功能及跨模块集成通过；可演示从提交到测试部署；数据库迁移自动执行 |
| 8. 期末交付 | 全组完整功能、干净环境部署、schema 演进、生产审批发布与回退、人机协作和工程伦理材料 | 现场实际演示任务书要求；个人报告基于本人真实工作 |

第一次 Review 还需展示需求基线、任务依赖、架构和第一次迭代、项目规则与 AI 协作、风险识别。两页完成只是个人当前范围，不能等同于整个 M2 或课程项目完成。

## 5. 开发时遵循当前仓库约定

- 当前采用每环境一个 campus 数据库、单一全局迁移目录；认证是 Session/HttpOnly Cookie/CSRF。早期方案中拆分数据库或 JWT 的建议不作为当前实现依据。
- 前端代码位于 frontend/src/features/m2，复用统一布局、Element Plus、HTTP 客户端和样式；模块路由由总路由组装。
- 后端业务位于 backend/m2-approval/src/main/java/edu/campus/approval；新增时需核对 Spring 扫描范围与后端授权。
- 数据归属按团队契约：共享查询可以使用已开放表/视图；跨模块业务状态写入必须经负责服务接口。
- 当前演示用户仅有 workspace:read，新增 M2 功能权限需要真实后端配置与失败测试。
- 临时替身仅限明确标注的测试或开发场景；不能把假接口接入结果写成真实联调已完成。
- 新增路由要同步检查安全回跳规则；扩展布局时保留登录回归测试实际保障的行为。
- 需求、决策、实现、测试及时纳入 Git。当前分支已建立，无需再创建同名分支；AI 改动由人验收，代码冲突交人处理。
- 每阶段更新 docs/handover.md，记录做了什么、实际跑过什么、未完成什么；不代替组员签署批准或评审。
