# 开发与排障

## Windows

在成员自己的项目根目录，用 PowerShell 7 执行 README 中 setup/start/test/stop；无需使用特定盘符或个人目录。脚本目前面向 Windows x64；已验证的具体版本见 README「环境与版本参考」。安装文件在 .tools，依赖、日志、PID、PostgreSQL 数据在 .local，本机秘密在 .env；这些路径全部忽略提交，由每位成员各自生成。保留 .env 与 postgres-data 的对应关系：单独删除或重建 .env 不会同步改变已有数据库密码。

启动顺序：PostgreSQL → bootstrap 角色/数据库（幂等）→ Flyway 单独迁移 → Maven 构建 → 开发种子 → identity → Vite。不要另起一套服务占用 8080、5173、55432。日志：.local/backend.log、backend-error.log、frontend.log、frontend-error.log、postgres.log。脚本启动后台进程时隐藏窗口，退出脚本不会自动停止服务。

stop.ps1 按保存的 PID 与项目路径核对后停止本项目进程，不删除数据。若进程异常退出留有 PID，先执行 stop 再 start。不要手工清空数据目录来解决普通迁移错误。

setup 生成 36 位十六进制数据库密码；本地 bootstrap 对格式有检查，避免将任意文本插入初始化 SQL。要使用已有外部 PostgreSQL，请手动建角色/库、配置连接和执行迁移，不使用本地 database.ps1 初始化流程。

## 已有运行环境 / 其他系统

这条路径使用成员自己准备的运行工具；无需复制他人的 .tools、.local 或 .env，也不使用默认指向 .tools 固定版本目录的 common.ps1。使用普通命令及自己配置的环境变量运行项目。具体补丁版本可参考 README 中的已验证清单；其他组合未逐一验证。

1. 准备 Java 21、Maven 3.9（或仓库 backend 下的 Maven Wrapper）、Node 24（满足 `>=24.12.0 <25`）、PostgreSQL 18。在自己的项目目录操作，确认这些工具已在当前终端可用。
2. 通过管理员建立 campus_migrator（LOGIN）、campus_identity（LOGIN），建立由 migrator 所有的 campus 数据库，应用仅获 CONNECT，撤销 PUBLIC 默认连接权限。
3. 设置 DB_URL、DB_USER、DB_PASSWORD、DB_MIGRATION_USER、DB_MIGRATION_PASSWORD、APP_DEMO_PASSWORD 环境变量。种子密码至少 12 字符。
4. 在 backend 目录运行 `mvn -N -Pmigrate flyway:migrate`；再 `mvn package -DskipTests`。
5. 用迁移账号临时执行 jar，附加 `--spring.profiles.active=dev,seed --spring.main.web-application-type=none`，创建合成账号后退出；不要让 Web 服务使用迁移账号。
6. 恢复应用账号，用 `java -jar ... --spring.profiles.active=dev` 启动后端。
7. frontend 下 `npm ci`、`npm run dev`。统一开发入口 127.0.0.1:5173；端口变化同时更新 Vite 与 E2E 配置。
8. 测试另建 campus_test，重复统一迁移和显式种子；后端测试设置 TEST_DB_URL，运行 `mvn verify`。

当前没有 Docker/Nginx 部署配置，避免引入本机不需要的运行环境。上线与课程跨模块网络写回演示是后续阶段。

## 常见问题

- 连续 5 次失败后同一规范化账号暂时受限 60 秒；不要重复点击登录。
- 修改 APP_DEMO_PASSWORD 不会重设已有账号密码，种子不会覆盖密码；需要显式设计账号维护任务。
- 登录请求 403：刷新页面重取 CSRF，确认没有禁用 Cookie；不要关闭 CSRF。
- 数据库权限错误：确认普通服务使用 campus_identity，迁移/种子使用 campus_migrator。
- 测试失败：查看 Maven target/surefire-reports 和 frontend/playwright-report；不要将 mock 登录作为替代。

本机 Java 使用项目 .local/tmp 作为 Unix-domain socket 临时目录，避免 Windows 默认临时目录导致的网络启动兼容问题；common.ps1 已自动配置。浏览器测试首次运行会下载 Chromium，使用标准 Playwright 用户缓存。
