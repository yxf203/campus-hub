# 单库数据库

实际开发库 campus；隔离测试库 campus_test。两者是不同环境，均有同一组登录表和一张 flyway_schema_history。

- bootstrap：本机建库、角色的说明入口；实际幂等初始化在 scripts/database.ps1。
- migrations：V001 身份表；V002 Spring Session；V003 必要参考数据和受限应用授权。
- seeds/reference：参考数据归迁移版本管理，不额外手动执行。
- seeds/demo：显式 dev+seed 任务，创建 member 与 disabled 合成账号，不覆盖已有密码。

表归属：iam_* 和 spring_session* 由 identity/B 组维护。当前没有 m1_/m2_/m3_ 业务表。应用可读账号表供认证；其他未来服务不得获得账号哈希或会话访问权。

未来共享教室/座位等字段时，在这里登记表、字段、读取组、业务写入组及数据范围。跨模块 JOIN 可以使用已开放表/视图；不要把凭据或全部用户资料作为公共数据。

scripts/database.ps1 使用单独 Flyway 任务；Web 服务不自动迁移。版本 V004 起由全组统一认领。迁移账号有 schema 所有权，应用账号没有 DDL 或用户改写权限。未来账号管理功能加入时，再按真实需求追加权限迁移。
