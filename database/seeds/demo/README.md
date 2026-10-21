# 演示账号
运行 scripts/seed.ps1，使用迁移账号及显式 dev,seed profile；密码由 APP_DEMO_PASSWORD 注入。仅插入缺失的 member、disabled 及其关联，不覆盖现有密码。普通 Web 服务不运行种子。
