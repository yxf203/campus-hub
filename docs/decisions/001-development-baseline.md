# ADR-001 开发初始化基线

状态：按用户 2026-10-21 的开发框架授权实施；未代替组内最终决策。

一个统一前端、一个环境一个 campus 数据库。当前只运行 m2-approval 中的 identity，M1/M2 审批/M3 只有目录。后续仍可接入独立后端，保留课程网络调用写回目标。

沿用 Vue/Java/PostgreSQL 与服务端 Session。采用 Spring Boot 3.5.16、Java 21；相对计划中的 Boot 4 建议，优先选取已验证的成熟组合。Node 24.19.0、Maven 3.9.11、PostgreSQL 18.3 固定便携环境。

为减少初始化复杂度，JPA 改为 Spring JdbcTemplate，pnpm 改为随 Node 提供的 npm + package-lock；不增加无实际复用的 platform-common。SQL 集中在后端 infrastructure，后续不各自引入不同持久化框架。未来需要调整时单独记录决定。

数据库使用单一迁移链与历史表，独立 Flyway 命令先于 Web 服务启动。应用无 DDL 权限。参考角色/权限随迁移，演示账号单独显式种子；仅 dev+seed profile 可执行，服务进程不用迁移账号。

当前只要求本机开发成功，因此采用项目内便携工具和 Vite 代理，不要求 Docker 或 Nginx。CI 提供 Linux/官方服务验证配置；远程部署、生产密钥、HTTPS、审批和回退由后续部署任务完成。
