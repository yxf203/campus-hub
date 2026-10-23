# 单库数据库

实际开发库 campus；隔离测试库 campus_test。两者是不同环境，均有同一组登录表和一张 flyway_schema_history。

- bootstrap：本机建库、角色的说明入口；实际幂等初始化在 scripts/database.ps1。
- migrations：V001 身份表；V002 Spring Session；V003 必要参考数据和受限应用授权；A 组已认领 V004–V008，用于创建预约表、补齐用户范围、移除未实现的管理员预约读取权限并为预约添加非顺序 UUID 公共编号。
- seeds/reference：参考数据归迁移版本管理，不额外手动执行。
- seeds/demo：显式 dev+seed 任务，创建 member 与 disabled 合成账号，不覆盖已有密码。

表归属：iam_* 和 spring_session* 由 identity/B 组维护；m1_* 由 A/M1 组维护。应用可读账号表供认证；其他服务不得获得账号哈希或会话访问权。M1 不依赖 identity 数据库外键，只调用 identity 的 `/auth/me`。

未来共享教室/座位等字段时，在这里登记表、字段、读取组、业务写入组及数据范围。跨模块 JOIN 可以使用已开放表/视图；不要把凭据或全部用户资料作为公共数据。

scripts/database.ps1 使用单独 Flyway 任务；Web 服务不自动迁移。M1 的 V004–V008 只应用于本任务临时测试库；A 组已认领这些全局编号，合并前需同步数据库维护者，若发现冲突则先协调编号并从空隔离库重验。迁移账号有 schema 所有权，应用账号没有 DDL 或 identity 用户/会话表读取权限。未来账号管理功能加入时，再按真实需求追加权限迁移。
