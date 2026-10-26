# C 组报修规则

继承根和父目录 AGENTS.md。成员5已实现报修/派单/维修页面；成员6验收、超时升级与通知仍待完成。

- 复用公共WorkspaceLayout、identity与shared/api/client.ts，不改其他模块代码/全局样式。M3入口通过新增vite.m3.config.ts启用，routes.ts供公共维护者未来统一装配。
- 权限仅取服务端/me；页面隐藏按钮不能代替后端授权。写请求获取会话绑定X-M3-CSRF，报修重试保留幂等键，其他动作带expectedVersion。
- 下架/恢复等待真实确认，显示处理中；未实现验收不能做假成功按钮。用户界面不显示服务凭据或原始内部错误。
- 使用共享tokens，样式限定本模块；保留加载、错误、窄屏、label与键盘焦点。测试见根frontend/tests/m3-*.test.ts及本目录e2e，真实浏览器夹具使用合成数据。
