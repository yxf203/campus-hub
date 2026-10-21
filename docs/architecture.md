# 架构与数据边界

当前实际运行：浏览器 → Vite 同源开发入口 → identity 后端 → campus 数据库。

未来：统一前端继续承载 M1/M2/M3 页面；M1 与 M3 各自接入后端，M2 后端加入审批。现在只有 identity 是可运行服务，不提供假的健康接口或业务 API。

一个环境一个 campus 数据库、public schema、一个全局迁移目录、一个 flyway_schema_history。迁移进程使用 campus_migrator，应用使用 campus_identity。未来按需新增业务服务受限账号，不提前生成业务模块。

允许查询已约定的共享表/视图并 JOIN；用户数据范围由业务接口检查。修改其他模块的业务状态必须通过负责服务校验和写入。外键、索引、共享视图都随统一迁移演进；跨模块外键需双方评审，不级联删除其他组数据。

认证使用 Spring Security 表单认证与 BCrypt(12)。Spring Session JDBC 保存服务端会话，浏览器持 HttpOnly、SameSite=Lax Cookie，登录时轮换会话 ID。变更请求保留默认 Session CSRF 防护；登录后旧 CSRF token 作废，前端获取新 token。

后续业务服务的身份核验尚未实现。不得直接读取 Session 表或相信浏览器角色；应先形成受控内部身份接口契约，再接入。数据库共用不代表 HTTP 调用共享事务。

当前开发模式为本机 HTTP，Cookie Secure=false。远程 HTTPS 部署时设置 Secure=true、正确反向代理及访问控制，并设计统一部署与恢复流程。本轮不声称完成生产部署。
