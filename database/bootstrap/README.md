# 初始化
本地 bootstrap 由 scripts/database.ps1 负责：创建受限应用角色、迁移角色和数据库。真实密码来自 .env；不提交含密码的 SQL。已有数据库不会重设密码或清空数据。
