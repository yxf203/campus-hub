# 后端规则
- Java 21，Spring Boot 3.5，Spring Security，JdbcTemplate，Spring Session JDBC。
- 当前可构建服务为 m1-reservation 与 m2-approval；后者承载 identity 和已授权的 M2 查询/申请/本人回执，审批工作流仍未实现。M3 保持占位，不因目录存在自动实现业务。
- controller 处理 HTTP，application 处理认证相关用例，infrastructure 负责 SQL；不要增加无用途的分层与公共类。
- 接口前缀 /api/v1；错误统一 code/message/requestId。不能把异常堆栈、密码、Cookie 返回客户端。
- /auth/login 使用 application/x-www-form-urlencoded，由 Spring Security 认证过滤器处理，禁止自写明文密码比较。
- flyway 由单独任务执行，运行服务不得自动迁移或创建表。
- 新增保护功能必须有后端权限检查及失败测试；前端守卫不能替代授权。
