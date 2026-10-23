# A 组座位预约（M1）

本模块已接入校园资源平台，包含座位搜索与预约、本人预约/历史、取消与签到、房间/座位/角色管理和预约统计页面。后端服务与数据库迁移位于 `backend/m1-reservation`、`database/migrations/V004–V008`；接口契约见 `contracts/modules/m1-reservation.openapi.yaml`。

所有操作仍由 M1 后端校验。前端根据 `/m1/me` 返回的固定权限隐藏不允许的操作按钮；这只是界面体验，不能替代服务端授权。开发启动、测试账号和管理员引导请看根目录 README 与 `docs/development.md`。
