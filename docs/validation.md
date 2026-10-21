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
