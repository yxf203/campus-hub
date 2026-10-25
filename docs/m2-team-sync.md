# M2 本次重要修改通知包

> 已实际发生的同步（2026-10-25）：实现68d5bb9已推送、PR #3已创建并附本包的公共影响摘要；已通过GitHub请求@azige1评审，尚无回复/批准。微信群消息和其他成员确认未代发，下面“未发送”仅这些部分仍成立。最新状态见 [Git交接](m2-git-handoff.md)。

更新：2026-10-25。**代码已按本人明确任务在本地实现；以下消息尚未代发，没有收到或伪造任何组员批准。**它们是合入前提醒，不是再次要求 M1 帮忙写这两页。

## 1. 发给 M2 小组（尤其列表/详情/审批同学）

~~~text
我负责的教室查询页和整教室申请页已完成本地前后端及自动化验证。入口 /app/m2/classrooms → /app/m2/apply，提交后回执可刷新查看。

请后续页面复用 m2_application 和 m2_application_event，不另建申请表。API 对外主键 applicationId（UUID），数据库列 id；字段统一为 roomCode、startsAt、endsAt、activityName、purpose、expectedAttendees、remarks，申请人由服务端取得。

规则：有 M2 权限才能操作；北京时间同日整点 1–4 小时；公共/同部门教室；人数不超过 M2 人工核定上限。未配置政策、个人预约、整教室占用或维修重叠均不能新提交。提交状态 PENDING_REVIEW，resourceConfirmation=NOT_REQUESTED，不占教室、不取消个人预约。

我提供 GET /access、GET /classrooms、POST /applications、GET /applications/{applicationId} 和 GET /applications/by-request/{requestKey}，均在 /api/v1/m2 下。最后两个只读本人回执；审核人跨用户读取要单独做范围校验，不能直接拿它当审批详情接口。

请认领列表/完整详情/审批及资格/人数政策维护。当前 runtime 只能读/插申请和事件，无 UPDATE；审批需新增受控权限迁移。现有事件唯一(application_id,event_type)，本轮只有 SUBMITTED，重复审批审计需要新 event_key/版本设计。审批成功前必须原子确认 M1 资源，不能直接把 PENDING_REVIEW 改为 APPROVED。

接口：contracts/modules/m2-approval.openapi.yaml；操作和交接：docs/m2-implementation-guide.md。请把字段冲突、任务书硬性要求和实际分工反馈回来。
~~~

## 2. 发给 M1 维护者（尽量减少其开发量）

~~~text
M2 两页由我完成，不需要你新增查询页面、查询 API 或容量管理。M1 生产源码/现有接口均未改变，也没有调用旧 ACTIVE 占用写入。

共享读取在 V010 增加 3 个限字段视图：v_m1_m2_room、v_m1_m2_opening_window、v_m1_m2_busy_window；campus_identity 只有视图 SELECT，不获 M1 基表读写。忙碌投影不含个人预约者/预约 ID，不投影维修人或自由文本原因；用户范围由 M2 按公共/同部门检查。请合入前审阅这些字段、范围与共享依赖。

人数政策由 M2 自己维护核实来源，未配置不允许提交。当前两页不占用，因此不要求你马上开发审批联调。后续审批需要单独不抢占原子入口；旧 ACTIVE 会取消个人预约，不能作为该规则的实现，相关提案保持未实现。

另有两处 M1 集成测试的修正待你审阅（无生产行为修改）：凌晨执行时“今天08点”不是过去时间，改为真正的前一天；outbox 测试重复跑会有超过50条历史夹具，现按现有批次处理而不删库/放宽断言。位置 M1SecurityIntegrationTest.java。

详见 contracts/modules/m1-m2-integration-draft.md、docs/testing/m2-verification.md。请确认共享读契约及测试修正是否适合合入；不需要发任何凭据。
~~~

## 3. 发给数据库/identity/公共前端维护者

~~~text
同步 M2 公共影响：
1. 本地追加 V010__create_m2_classroom_application.sql，建4张M2表+3个只读共享视图；只对本人开发/测试库执行，未改共享或远程库。请确认全局 V010 无冲突。该脚本已在本机应用，不再直接改写或随便重命名已应用历史。
2. B组 8080 IdentityApplication 增扫 edu.campus.approval；SecurityConfig 仅添加明确 M2 GET/POST 路由，保留 Session、CSRF、deny-by-default 和各端点服务端授权。没有新服务端口、新前端、依赖升级或锁文件变更。
3. 前端 app/router.ts 和 layouts/WorkspaceLayout.vue 接 M2 路由与权限入口，退出/会话失效清 M2 权限缓存；不重写 M1 页面。
4. M2三权限为 classroom:read/application:create/application:self:read（均带m2:前缀），本机member只获这些，不获M1管理员。生产迁移不自动授予任何人；真实资格/人数政策请认领维护者。
5. CI 新增独立 campus_e2e，使用 scripts/m2-local.mjs browser 生成明确测试夹具、跑完整浏览器回归；未触发远程CI。请关注Windows旧test.ps1未接M2专用夹具，不能把跳过说成通过。

请审阅公共文件和受限数据库授权。应用不会自行维护权限/政策，也不能修改M1业务状态。准备材料：docs/m2-implementation-guide.md。
~~~

## 4. 给 M3 的简短同步（无需现在开发新接口）

~~~text
M2 查询/申请已把 ACTIVE 的 M3 占用当作冲突，endsAt为空按无限期处理；不读报修人或原因，不改你们接口。提交仅待审批、不预占。紧急维修与未来已批准活动的取消/改期/对账仍是后续联调项，本轮没有声称已经实现。
~~~

## 5. 总群进度

~~~text
M2 个人负责的两页已完成真实查询→提交→待审批回执→刷新/异常恢复，以及本地自动化验证和课程留痕。不是全M2/全课程已完成：列表/详情/审批/最终占用、组员评审和正式数据配置仍需后续完成。重要公共改动、迁移和接口统一见 docs/m2-team-sync.md；代码尚未自动提交或推送。
~~~

## 6. 只填真实发生的确认

补充通知（2026-10-25，仍未代发）：用户委托AI代核查后，后端112/单元32/浏览器26项本地通过，M2浏览器新增8项达到14项；验收表已填写实际代理结果，新增docs/m2-delivery-index.md。根/前后端/M2局部AGENTS、README及需求的“占位/未迁移”旧描述已纠正，原安全、跨组写入与人审规则未放宽。请公共维护者一并审阅这些事实同步；不把规则文档更新当成团队批准。

| 事项 | 应确认者 | 发送时间 | 实际回复/证据 | 当前状态 |
| --- | --- | --- | --- | --- |
| 共用申请字段、状态、后续分工 | M2 同伴 | 未记录 | 未收到 | 待人工同步 |
| 共享视图字段和公共/部门范围 | M1 维护者 | 未记录 | 未收到 | 本地已实现，合入前审阅 |
| V010、schema、受限权限 | 数据库/identity | 未记录 | 未收到 | 本地已迁移，合入前协调 |
| M1 两处测试修正 | M1 维护者 | 未记录 | 未收到 | 待审阅 |
| 公共路由/布局/CI | 公共维护者 | 未记录 | 未收到 | 待审阅 |
| 真实申请资格和政策来源 | M2 数据维护人 | 未记录 | 未收到 | 待认领 |
| 审批不抢占占用/维修补偿 | M1/M2/M3 | 未记录 | 未收到 | 后续范围，未实现 |

没有人回复不等于批准；本地未提交文档在 GitHub 上不可见。先复制消息发给实际负责的人，再按人工审阅流程提交相关文件。
