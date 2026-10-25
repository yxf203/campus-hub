# Ubuntu 登录/M1 基线验证 · 2026-10-24

## 范围与结果

基线提交：11488f0；功能分支：feat/m2-classroom-application。此记录是本机实际执行结果，不是团队人工验收、最新远程 CI 状态或 M2 完成证明。

| 检查 | 本机执行结果 | 证据 |
| --- | --- | --- |
| 官方 PostgreSQL 源码 | 18.3 下载后 SHA-256 校验通过，编译及 btree_gist 安装成功 | .local/downloads 下压缩包与校验文件；postgres-*-build/install.log |
| 数据库 | 三个环境库分别完成 V001–V009 和显式开发种子 | 各库 flyway_schema_history；本轮命令输出 |
| 权限 | migrator/identity/m1 均不是 superuser，无 createdb/createrole；应用不拥有业务表 | 角色只读查询；schema 集成测试 |
| 后端打包 | Maven package -DskipTests 成功 | backend 下两个 target jar；本轮命令输出 |
| 后端测试 | Maven verify：M1 85 + identity 8 = 93，失败/错误/跳过均为 0 | .local/ubuntu-backend-test.log；两模块 target/surefire-reports |
| 前端依赖与静态检查 | npm ci、format:check、typecheck、build 成功 | 本轮命令输出；frontend/dist |
| 前端单元测试 | Vitest 7 个文件、22 项通过 | 本轮命令输出；仓库 frontend/tests |
| 浏览器回归 | Chromium 12 项通过，30.2 秒 | .local/ubuntu-browser-test.log；frontend/playwright-report；frontend/test-results |
| 服务健康 | 开发 identity 返回 UP；未登录请求 M1 csrf 返回 401；Vite 可访问 | 助手 readiness 与 curl 实测 |
| 私密文件 | .env 权限 600；.env/.local/.tools 被 Git 忽略 | stat 与 git check-ignore 实测 |

## 环境隔离

- PostgreSQL 18.3 安装在 .tools/postgresql-18.3；数据 .local/postgres18-data；只监听 127.0.0.1:55432。没有停止、更改、迁移既有 5435 PostgreSQL 16；未建立 Docker 容器。
- campus：普通开发环境，member 不自动引导管理员；首次启动无业务房间，空结果正常。
- campus_test：专用可丢弃后端测试库；助手校验本机归属，才设置 M1_TEST_DB_DISPOSABLE=true；测试会清理数据。
- campus_e2e：专用可丢弃浏览器环境，独立端口 18080/18081/15173；仅此环境按现有夹具要求显式引导 member 为全局 M1_ADMIN，使用真实授权 API 建合成房间/座位。
- 测试完已停止 E2E 三服务，保留报告/数据；普通开发三服务 8080/8081/5173 和 PostgreSQL 仍在运行，仅绑定回环地址。
- 每个环境内 identity/M1 共用一个库；环境隔离不是按模块拆库。没有把测试清理指向开发或共享环境。

## 覆盖边界

浏览器测试真实覆盖登录、会话恢复/退出、受保护路由，以及 M1 搜索、预约、取消、管理页面等。历史/再约、签到成功 UI、统计和部分异常/权限场景使用 fixture，不能把全部 12 项描述为完整真实跨服务验收。后端测试验证对应权限、状态、并发和数据库约束；本轮没有新增测试用例。

尚未验证/完成：M2/M3 真实调用、完整 M2 审批流、真实 SMTP 投递、组员人工验收、全组部署/发布。也没有代组员审批、提交或推送代码。

## 本轮遇到的问题及处置

1. GitHub 直连超时：使用用户提供的临时代理成功 fetch；未持久化全局代理。
2. Docker Hub 拉取超时：改为项目目录内安装官方 PostgreSQL 源码；未改全局 daemon 或现有容器。
3. 大文件下载中途断开：PostgreSQL 续传并校验 SHA-256；Playwright 按安装器指定的官方版本 URL 获取 headless shell，ZIP 完整性检查通过后解压。FFmpeg 由 Playwright 安装器下载。
4. Playwright 缓存清理移除了手动解压的浏览器：先完成 FFmpeg 安装，再从已校验的 ZIP 恢复本项目浏览器目录，最终实跑 12 项通过。以后重新 install 前注意这一行为，不盲目重置缓存。
5. SERVER_PORT 被两个 Spring 服务共同继承：本机助手给每个服务分别设置实际端口，修复启动冲突；未改上游业务配置。首次 readiness 失败不计为通过，修正后重新启动和测试成功。
6. 最终只读核验的管理员查询第一次使用了不存在的 role_code 字段，失败未改数据；后续以真实 schema 重新核对，不改变业务权限。

## 复跑与证据使用

在项目根目录使用 node .local/ubuntu-dev.mjs test；前端执行 package.json 中 format:check/typecheck/test/build；浏览器执行 start-e2e → browser → stop-e2e。详见根目录 M2作业执行指南_Ubuntu.md。

日志、浏览器 trace、环境变量与数据库都可能包含会话或凭据，不直接提交整份 .local 或 test-results。课程留痕应使用脱敏摘要、真实截图及需求到测试映射。当前脚本为本机助手，不是团队已评审的跨平台交付。
