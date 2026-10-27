# C 组 M3 前端 · 成员5

页面实现报修、授权范围内派单、维修记录、提交完工、未开始维修时撤销、同步状态与审计时间线。权限来源为 `/api/v1/m3/me`，后端仍会独立校验每次操作。没有本地模拟登录或假工单。

为保留其他成员代码原样，使用新增的 `frontend/vite.m3.config.ts`：在项目根目录运行 `npm --prefix frontend run dev -- --config vite.m3.config.ts`，访问 `/app/m3`。本配置仅在构建/开发时选择本模块入口；原 `main.ts`、路由、布局、HTTP客户端与Vite配置没有修改。`main.ts` 在共享引导前注册路由，复用原登录并补充固定的M3登录回跳。

共享客户端继续发送原 identity CSRF，本模块额外获取会话绑定的 `X-M3-CSRF`；浏览器写操作仍需同源。报修提交保留幂等键以处理未知结果；其他动作使用后端版本号，409时提示刷新。页面在下架/解除确认前展示处理中，仅处理中详情每5秒刷新。

`routes.ts` 导出未来统一装配用的子路由。当前没有代改工作区菜单。验收评价功能暂未开放，不提供假成功按钮。

验证入口：`frontend/tests/m3-*.test.ts`、本目录 `e2e/maintenance.spec.ts`；完整运行说明见 `backend/m3-maintenance/README.md` 和 `docs/m3-delivery.md`。
