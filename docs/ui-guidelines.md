# 统一界面

唯一组件库 Element Plus。全局视觉变量在 frontend/src/shared/styles/tokens.css。主色 #2563EB、背景 #F5F7FA、文字 #1F2937、圆角 8px，间距 4/8/12/16/24/32px；中文 UI。

复用 WorkspaceLayout，不重做导航。表单明确 label 与字段 id，密码支持 current-password 自动填充，按钮提交有 loading。错误在字段附近或明确提示区显示，不只用颜色表达状态。

支持窄屏、键盘操作和可见焦点。等待服务时不显示假用户或假数据；网络错误允许重试。页面和文字不向普通用户暴露数据库、CSRF、模块技术划分。

M1/M2/M3 尚未实现，不显示可点击业务菜单；将来真实功能接入后，按后端权限和统一路由约定逐项开放。
