# B 组后端接入规则

继承根与 backend/AGENTS.md。edu.campus.identity 承担认证，edu.campus.approval 已按用户授权实现查询、申请及本人回执。不要因为服务目录叫 m2-approval 就自动实现列表或审批流程。

认证、会话、密码哈希和种子由 identity 集中维护；跨组修改需说明影响。M2 已明确接入 Spring 扫描、安全路由和接口契约；后续扩展仍须对应授权与测试，不能直接写 M1 业务状态。表和授权仍追加到全库统一迁移目录，不改已应用的 V010。
