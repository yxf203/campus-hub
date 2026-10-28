# M2 查询与整教室申请

已实现查询页 /app/m2/classrooms、申请/本人回执页 /app/m2/apply，使用真实 /api/v1/m2，复用identity Session/CSRF和公共布局。

权限由store从后端发现；routes接入公共router。helpers包含上海时区/时段规则及原因枚举。申请结果未知时保留原键，按键查询或原内容同键重试；不把pending显示为占用成功。

列表、完整详情和审批未实现；不要复制申请数据结构。契约见contracts/modules/m2-approval.openapi.yaml，交接见docs/m2-implementation-guide.md。
