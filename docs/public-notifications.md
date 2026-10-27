# 公共通知 D 与 M2 资源集成

日期：2026-10-27。功能分支本地开发，未代表团队评审、main合并或生产部署。

## 边界与结构

- D 位于 backend/m2-approval/src/main/java/edu/campus/notification，先由现有8080服务承载。复用identity会话、用户ID及CSRF，没有增加组件库或第三个常驻服务。其他后端通过按来源鉴权的HTTP接口调用，不导入M2/M1 Repository。
- M1已有内部邮件outbox，保留原实现；D提供公共站内通知，是此前缺少的收件箱能力。不读取、改写或复制m1_outbox，不声称邮件已发送。
- M2现有教室、提交服务与V010四表不改。原提交沿用授权的共享只读视图检查已有个人预约、整室占用及维修；本人状态和审批仍使用扩展表。
- M1源文件、表结构和内部逻辑本轮不修改。全局新增V013，只创建D的两张表；同一环境仍用一个数据库/迁移历史。

## 新表字段

| 表 | 字段 | 含义 |
| --- | --- | --- |
| d_notification_delivery | id | 投递UUID；同一逻辑事件重试返回相同值 |
| | source/event_key/recipient_id/type | 来源、稳定事件键、接收用户、类型；四者联合唯一 |
| | title/content | 最长160/2000字符，纯文本，不执行HTML |
| | object_type/object_id/target_path | 关联业务对象及站内详情地址；只允许/app/下的安全路径 |
| | occurred_at/created_at | 业务发生时间/入队时间 |
| | request_hash | 相同事件键换内容返回409，防止静默覆盖 |
| | attempts/next_retry_at/last_error/delivered_at | 投递尝试、重试时间、脱敏错误类型、完成时间 |
| d_notification | id/delivery_id | 收件箱UUID；每条投递最多一条通知 |
| | source/recipient_id/type/title/content | 来源、接收用户、类型、内容快照 |
| | object_type/object_id/target_path | 对象及详情入口 |
| | occurred_at/created_at/read_at | 发生、送达及已读时间；read_at为空即未读 |

索引支持本人时间分页、未读数及待重试队列；接收用户关联iam_user。账号、会话和审批权限不复制到通知中。

## 公共API

完整机器契约见 contracts/notifications.openapi.yaml。

| 方法/路径 | 行为和授权 |
| --- | --- |
| GET /api/v1/notifications?page=1&pageSize=20&unreadOnly=false | 仅当前启用用户；返回items/total/page/pageSize；pageSize 1–100 |
| GET /api/v1/notifications/summary | 返回本人unreadCount |
| POST /api/v1/notifications/{id}/read | Session/CSRF；仅本人，重复幂等204；他人或不存在404 |
| POST /api/v1/internal/notifications/{source} | source=M1/M2/M3；仅对应来源Bearer；返回202及deliveryId。不是浏览器创建通知接口 |

本人接口要求workspace:read，服务端每次重读账号启用状态。读取/已读不能传任意接收人ID。服务创建的请求字段：eventKey、recipientId、type、title、content、objectType、objectId、targetPath、occurredAt。type必须以来源如M3_开头；事件键与接收人/类型共同去重，同键不同内容409。

服务凭据分别为D_NOTIFICATION_M1_TOKEN/M2_TOKEN/M3_TOKEN，默认空即禁用对应来源。与M1占用凭据分开，不向浏览器暴露。跨机器必须部署HTTPS和网络访问限制；当前未部署公网服务。第三方模块负责其接收人及业务事件真实性，D不判断预约成功或审批权限。

## M2事件与可靠性

M2NotificationPublisher读取已提交的原SUBMITTED事件、审批扩展历史和当前任务，使用稳定事件键异步入D队列；业务事务本身不调用D。即使D入队失败，源事件仍在，下一轮重新扫描；不使用可能漏掉乱序提交的最大ID游标。待办激活事件从SUBMITTED/初审APPROVED记录推导，第二级WAITING不会提前通知。

| 真实事件 | 接收人/通知 |
| --- | --- |
| 原申请SUBMITTED | 申请人：已提交；无流程时如实提示等待分配 |
| 一级激活 | B：申请人、用途、教室、时段、截止 |
| 初审通过 | 申请人：等待二级；C：有效二级任务 |
| 任一级驳回 | 申请人：真实驳回原因 |
| 终审通过 | 申请人：审批完成，等待资源确认，不称预约成功 |
| M1匹配回执确认ACTIVE | 申请人：最终预约成功 |
| 最终检查明确M2/M3冲突 | 申请人：资源确认失败；不调用破坏性占用接口 |
| 接口超时、401/409或回执不匹配 | 保持CONFIRMING并重试，发送一次资源确认延迟说明，不误报资源冲突或成功 |
| 审批超时 | 申请人：超时撤销；任务失效 |
| 资源未知超时释放得到确认 | 申请人：超时撤销；确认前仍显示释放中 |
| 主动撤回 | 当前一级审批人：任务失效；仍仅初审通过前允许撤回 |
| 任务临期 | 当前有效审批人：默认截止前30分钟；每任务一次，m2.approval.reminder-minutes可配置1–1440 |
| 个人预约被取消 | M1已有内部邮件outbox；D站内通知暂不可实现，缺公开接收人/取消事件契约，不读M1内部表 |

D投递按独立事务锁定队列，插收件箱和标记完成同事务；失败回滚本次投递后独立记录错误/退避重试（最长300秒），不回滚业务。事件联合唯一及delivery_id唯一防止并发/重试重复。故障恢复后继续送达。通知已读不是审批完成，历史通知允许保留，打开对象后由业务服务校验当前权限/状态。

旧业务事件会补发通知，发生时间仍用原事件时间；不会伪造新提交或成功事件。所有来源/接收人去重依据是持久队列，不依赖前端状态。

## 前端

WorkspaceLayout右上角NotificationBell链接到/app/notifications。页面支持分页、仅看未读、逐条已读和点击详情时标记已读；查看列表不会把未点开的全部通知自动清为已读。内容纯文本显示，标签与文字兼容窄屏。

铃铛每5秒、切换路由、窗口恢复焦点及本组审批/撤回后刷新。未读数来自D，待办数复用M2本人有效待办API。红点=未读>0 OR 待办>0；通知全已读但仍有任务不消失。接口失败保留上次已知值并提示未知，不伪报零；用户切换/退出清空，丢弃旧会话请求结果。

## M1资源对接与本轮明确接受的限制

用户明确暂不处理“较早开始、延迟提交的个人预约事务”并发边界，并授权先做不改M1部分。当前采用显式SUBMISSION_SNAPSHOT模式：

1. 原提交检查拒绝已存在的有效个人预约及外部占用，申请不提前占用。
2. 两级全通过才进入CONFIRMING；确认前再检查开放视图中的其他M2/M3占用（排除本申请自己的M2来源，供丢回执重试）。后来的个人预约按本轮规则允许被M1取消。
3. 调用M1现有PUT /api/v1/m1/internal/occupancy-blocks/M2/{applicationId}，携带M1_M2_TOKEN和稳定sourceVersion。
4. 核对来源、申请、版本、房间、状态、开始/结束时刻；全部匹配才APPROVED。网络结果未知继续重放同版本，不增加逻辑操作。
5. 只有明确外部冲突才RESOURCE_CONFLICT。现有M1的409是版本/内容冲突，保持待确认/提示核查，不发送虚假“预约成功”或“个人预约冲突”。

配置：M2_OCCUPANCY_MODE=SUBMISSION_SNAPSHOT；M2_OCCUPANCY_URL=http://127.0.0.1:8081/api/v1/m1/internal/occupancy-blocks/M2/{applicationId}；M1_M2_TOKEN需与M1服务一致。默认DISABLED，未配置时不会调用。HTTPS或显式loopback HTTP；不跟随重定向。

**该模式不是严格原子提交时间优先级。** 原提交共享视图看不到未提交个人事务，M1接口不能按申请时间再次筛选；最终外部占用检查与M1调用也不是一个原子操作。用户本轮接受这些开发边界，不将其描述成生产安全保证。

个人预约风险提示/强制确认需要M1前端接入（以及若要防直接API绕过，需要其后端配合）；本轮不改M1文件。取消预约人的D通知需要M1返回可重放的预约UUID、用户ID、原时段、原因和事件键，或主动调用D来源接口。多个整室申请冲突继续由现有M2排他约束和外部占用检查处理，不擅自取消M2/M3占用。

## 运行与验证

先按README准备工具/数据库并构建。Windows运行中的M2 JAR会锁定文件，重新package前停止对应服务，或使用已经构建的JAR：

```powershell
./scripts/test-m2-notifications.ps1 -SkipBuild
# 连同既有登录/M1/M2页面一起回归
./scripts/test-m2-notifications.ps1 -SkipBuild -IncludeExistingFrontend
```

该脚本仅用campus_notification_test，独立端口8180/8181/5273；不会清库，不往手动campus_e2e灌申请。通过M1现有管理员API创建合成教室/座位，仅此隔离库使用文档中的一次性member管理员引导；M2政策/权限及B/C账号由显式本地种子建立。需本机M1_M2_TOKEN/M1_M3_TOKEN已配置；结束停止脚本自己创建的服务，数据保留。验证SQL只在明确的隔离库使用，生产业务不读取M1内部表。

后端审批/通知测试使用APPROVAL_TEST_DB_URL=jdbc:postgresql://127.0.0.1:55432/campus_approval_test；先单独执行统一迁移。前端单元npm --prefix frontend run test。浏览器通知用例仅在NOTIFICATION_E2E_ROOM显式配置时启用；未启用不算通知验收通过。最终结果见docs/handover.md最新记录；验收对应与变异验证见docs/testing/m2-notifications-verification.md。
