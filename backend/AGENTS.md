# 后端规则
- Java 21，Spring Boot 3.5，Spring Security，JdbcTemplate，Spring Session JDBC。
- 当前唯一可构建服务是 m2-approval 中的 identity；名称为后续 B 组接入保留，审批目录保持占位。
- controller 处理 HTTP，application 处理认证相关用例，infrastructure 负责 SQL；不要增加无用途的分层与公共类。
- 接口前缀 /api/v1；错误统一 code/message/requestId。不能把异常堆栈、密码、Cookie 返回客户端。
- /auth/login 使用 application/x-www-form-urlencoded，由 Spring Security 认证过滤器处理，禁止自写明文密码比较。
- flyway 由单独任务执行，运行服务不得自动迁移或创建表。
- 新增保护功能必须有后端权限检查及失败测试；前端守卫不能替代授权。
