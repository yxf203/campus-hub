# 前端规则
- Vue 3 + TypeScript + Vite，Vue Router、Pinia、Element Plus、Axios。依赖统一锁在 package-lock.json。
- 统一布局在 layouts；颜色间距通过 shared/styles/tokens.css，禁止另引组件库、重复导航或全局覆盖。
- 请求必须使用 shared/api/client.ts；会话仅服务端 HttpOnly Cookie，变更请求携带 CSRF。
- features/m1 已接入；features/m2 已实现查询/申请/本人回执，经各自 routes.ts 由 app/router.ts 统一组装。features/m3 及剩余 M2 页面不得在未授权时自动补全。
- requiresAuth / permission / title 为路由元数据约定。权限必须来自后端，隐藏菜单不代表授权。
- 保留加载、错误、键盘焦点、自动填充、窄屏布局；不要将开发实现细节塞入普通用户界面。
