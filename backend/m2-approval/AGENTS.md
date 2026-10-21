# B 组后端接入规则

继承根与 backend/AGENTS.md。当前 edu.campus.identity 是唯一实现包，edu.campus.approval 仅占位。不要因为服务目录叫 m2-approval 就实现审批流程。

认证、会话、密码哈希和种子由 identity 集中维护；跨组修改需说明影响。将来增加审批后更新 Spring 扫描包与接口契约，不能直接写 M1 业务状态。表和授权仍追加到全库统一迁移目录。
