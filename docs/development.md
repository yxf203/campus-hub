# 开发与排障

## Windows

在成员自己的项目根目录，用 PowerShell 7 执行 README 中 setup/start/test/stop；无需使用特定盘符或个人目录。脚本目前面向 Windows x64；已验证的具体版本见 README「环境与版本参考」。安装文件在 .tools，依赖、日志、PID、PostgreSQL 数据在 .local，本机秘密在 .env；这些路径全部忽略提交，由每位成员各自生成。保留 .env 与 postgres-data 的对应关系：单独删除或重建 .env 不会同步改变已有数据库密码。

启动顺序：PostgreSQL → bootstrap 角色/数据库（幂等）→ Flyway 单独迁移 → Maven 构建 → 开发种子 → identity → Vite。不要另起一套服务占用 8080、5173、55432。日志：.local/backend.log、backend-error.log、frontend.log、frontend-error.log、postgres.log。脚本启动后台进程时隐藏窗口，退出脚本不会自动停止服务。

stop.ps1 按保存的 PID 与项目路径核对后停止本项目进程，不删除数据。若进程异常退出留有 PID，先执行 stop 再 start。不要手工清空数据目录来解决普通迁移错误。

setup 生成 36 位十六进制数据库密码；本地 bootstrap 对格式有检查，避免将任意文本插入初始化 SQL。要使用已有外部 PostgreSQL，请手动建角色/库、配置连接和执行迁移，不使用本地 database.ps1 初始化流程。

M1 首位管理员需要显式设置：在本地 `.env` 将 `M1_BOOTSTRAP_ADMIN_USERNAME` 填为**已存在的 identity 用户名**，然后启动服务。该用户首次成功请求 M1 时会一次性获得 `M1_ADMIN`；不要因为方便就默认把普通演示账号 `member` 设为管理员。留空时不会自动提权。引导完成后，修改此环境变量不会转移管理员权限；若选错账号，应由数据库维护者按授权流程处理，不能重建/清空数据库来绕过。

M1 调度器默认每 60 秒扫描一次预约：开始前 15 分钟提醒、开始后 10 分钟未签到提醒、开始后 15 分钟将仍未签到的预约记为爽约；签到成功的预约在结束时间完成。状态变更、事件留痕和通知入队在同一数据库事务中完成。`.env.example` 列出可覆盖的 `M1_SCHEDULER_*` 参数及 SMTP/outbox 参数。邮件默认关闭；只有项目提供真实的已验证收件地址来源，并在受保护配置中启用 SMTP（`M1_NOTIFICATION_SMTP_ENABLED`、`M1_SMTP_*`、`M1_NOTIFICATION_FROM`）后才会尝试投递。目前 identity 未提供该邮箱字段，因此记录保持 `PENDING_CONFIGURATION`，不能当作已发送。SMTP 在数据库事务内发送，故语义为至少一次：极少数“SMTP 已接收、数据库提交前进程崩溃”的情况可能重复发送；失败按配置重试，超过上限标记失败。

## 已有运行环境 / 其他系统

这条路径使用成员自己准备的运行工具；无需复制他人的 .tools、.local 或 .env，也不使用默认指向 .tools 固定版本目录的 common.ps1。使用普通命令及自己配置的环境变量运行项目。具体补丁版本可参考 README 中的已验证清单；其他组合未逐一验证。

1. 准备 Java 21、Maven 3.9（或仓库 backend 下的 Maven Wrapper）、Node 24（满足 `>=24.12.0 <25`）、PostgreSQL 18。在自己的项目目录操作，确认这些工具已在当前终端可用。
2. 通过数据库管理员建立 `campus_migrator`、`campus_identity`、`campus_m1` 三个 LOGIN 角色，并建立由 migrator 所有的 `campus` 与 `campus_test` 数据库。撤销 PUBLIC 默认连接权限后，分别给 `campus_identity` 和 `campus_m1` 授予两库的 CONNECT；`campus_m1` 不拥有表，迁移会为其授予 M1 表所需的 DML 权限。
   ```sql
   CREATE ROLE campus_m1 LOGIN PASSWORD '<独立生成的随机密码>';
   GRANT CONNECT ON DATABASE campus TO campus_identity, campus_m1;
   GRANT CONNECT ON DATABASE campus_test TO campus_identity, campus_m1;
   ```
   角色/数据库已存在时按实际状态处理，不要重复创建或重置口令。
3. 设置 `DB_URL`、`DB_USER`、`DB_PASSWORD`、`DB_MIGRATION_USER`、`DB_MIGRATION_PASSWORD`、`APP_DEMO_PASSWORD`；M1 另需 `M1_DB_URL`、`M1_DB_USER=campus_m1`、`M1_DB_PASSWORD`。M1 运行时还需随机生成的 `M1_CSRF_SECRET` 和 `M1_CHECKIN_HMAC_SECRET`（各至少 32 字节）。种子密码至少 12 字符。
   如需 M1 管理功能，在 `.env` 或受保护的环境配置中将 `M1_BOOTSTRAP_ADMIN_USERNAME` 显式设为已存在的 identity 用户名；它是一次性引导，不是每次启动都授予管理员。
4. 在 backend 目录分别为 `campus` 与 `campus_test` 配置 `DB_URL` 后运行 `mvn -N -Pmigrate flyway:migrate`；再 `mvn package -DskipTests`。
5. 用迁移账号临时执行 jar，附加 `--spring.profiles.active=dev,seed --spring.main.web-application-type=none`，创建合成账号后退出；不要让 Web 服务使用迁移账号。
6. 恢复应用账号，用 `java -jar ... --spring.profiles.active=dev` 启动后端。
7. frontend 下 `npm ci`、`npm run dev`。统一开发入口 127.0.0.1:5173；开发代理把 `/api/v1/m1/**` 转给独立 M1 服务 8081，其余 `/api/**` 转给 identity 8080。身份继续使用原 `X-CSRF-TOKEN`；M1 写请求只使用 `X-M1-CSRF`。端口变化同时更新服务与 E2E 配置。需要隔离端口时，可仅对 Vite 进程设置 `IDENTITY_API_PROXY_TARGET` 和 `M1_API_PROXY_TARGET`。
8. 测试只使用独立、可丢弃的 `campus_test`，重复迁移和显式种子；后端测试设置 `TEST_DB_URL` 和 `M1_TEST_DB_DISPOSABLE=true` 后运行 `mvn verify`。此标记表示你确认该数据库不含需要保留的数据；禁止对共享或生产数据库设置。

当前没有 Docker/Nginx 部署配置，避免引入本机不需要的运行环境。上线与课程跨模块网络写回演示是后续阶段。

## 常见问题

- 连续 5 次失败后同一规范化账号暂时受限 60 秒；不要重复点击登录。
- 修改 APP_DEMO_PASSWORD 不会重设已有账号密码，种子不会覆盖密码；需要显式设计账号维护任务。
- 登录请求 403：刷新页面重取 CSRF，确认没有禁用 Cookie；不要关闭 CSRF。
- 数据库权限错误：确认普通服务使用 campus_identity，迁移/种子使用 campus_migrator。
- 测试失败：查看 Maven target/surefire-reports 和 frontend/playwright-report；不要将 mock 登录作为替代。
- M1 浏览器 E2E 使用演示账号 `member`，并要求其具有全局 `M1_ADMIN` 角色以创建测试房间。完整 `scripts/test.ps1` 会在执行耗时测试前检查 `.env` 中的 `M1_BOOTSTRAP_ADMIN_USERNAME=member`；运行时还会检查管理员 API 是否可用并给出配置提示。此设置仅限**个人、可丢弃的开发数据库**：须在该用户首次访问 M1 前设置并重启服务；一次性引导不能靠修改环境变量转移。不要对共享或生产数据库这样设置。E2E 会通过真实授权 API 创建 `E2E-LIB`/`E2E-01` 与管理员页面验收用的 `E2E-UI-LIB`/`E2E-UI-01` 测试资源，并留下取消后的预约历史；只在本机开发库或 CI 一次性数据库运行。CI 的管理员设置仅限浏览器测试进程与一次性数据库。历史/再约、签到成功 UI 和统计页的数据响应使用浏览器 fixture，不代表真实跨服务或现场时间窗口验收。

本机 Java 使用项目 .local/tmp 作为 Unix-domain socket 临时目录，避免 Windows 默认临时目录导致的网络启动兼容问题；common.ps1 已自动配置。浏览器测试首次运行会下载 Chromium，使用标准 Playwright 用户缓存。
