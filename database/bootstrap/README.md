# 初始化
本地 bootstrap 由 scripts/database.ps1 负责：创建受限的 `campus_identity`、`campus_m1` 应用角色，迁移角色和数据库。M1 独立使用 `M1_DB_USER`/`M1_DB_PASSWORD`；迁移只给 M1 对象授予必要 DML 权限，运行角色不拥有表且不能 DDL。首次管理员需单独设置 `M1_BOOTSTRAP_ADMIN_USERNAME`；留空时不会自动授予管理员，数据库只允许一次引导。真实密码来自 `.env`；不提交含密码的 SQL。已有数据库不会重设密码或清空数据。
