# 当前交接 · 2026-10-21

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
