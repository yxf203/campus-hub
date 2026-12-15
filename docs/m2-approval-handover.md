> 2026-10-27最新：用户已授权SUBMISSION_SNAPSHOT开发模式，公共通知与M1真实公开接口接入见 [最新交接](public-notifications.md)。下文“策略尚待确认/未配置接口”属于此前阶段；个人预约风险确认及取消人的公共站内通知仍依赖M1。

> 2026-10-26 撤回规则更新：仅第一级尚未通过时允许主动撤回；初审通过进入第二级后禁止，后端返回409。以 [当前生命周期契约](m2-application-lifecycle.md) 为准。旧版受理的释放继续处理。

# 两级审批开发与交接

最新页面 1、2 复验（2026-12-15）：基于 `origin/main` 的 `2106fef` 完成同步；M1 共享楼宇字段来自 main 的 V017。后端完整 verify 148 项通过，空白隔离数据库 V001–V019 全量迁移成功，前端 52 项单测及格式、类型、构建通过，M2 Playwright 16 项通过。复验发现并修复共享 API 客户端将 M1 `/m1/me` 的 401 误判为中央登录过期的问题；远程 PR 检查和组员人工评审仍待 GitHub 实际结果。

## 页面 1、2 的 M2 增量 · 2026-12-09

当前实现新增逐小时房间查询契约与 API，支持按 `buildingCode`、可选 `roomCode`、日期、关键字和人数查询。返回状态、原因码及重叠待审时段。最新 `main` 的 `V017__shared_room_buildings.sql` 已提供 `campus_building`、`m1_room.building_code` 和 `v_m1_m2_room` 中的楼宇代码/名称；M2 使用该共享迁移，不附带重复楼宇迁移。房间归属由 M1 主数据维护。

申请确认页复查精确房间及所选日期，提交仍按服务端房间主数据检查整段可用性。`ROOM_UNAVAILABLE` 返回 `conflicts[]`，同原因相邻小时合并后按开始时间排序。报修摘要使用 M3 现有公开接口；不可达时显示状态未知。

验证记录（2026-12-14）：同步最新 main 前，全库迁移链在两个全新隔离库成功到当时的 V017；后端完整 verify 144 项全通过，前端格式、类型检查、45 项单元测试及生产构建通过，M2 浏览器 16 项全通过。同步后新增的主线 V017/V018/V019 尚待本次全量复验。旧 `campus_test` 的 V010 校验和不一致，未对它执行 repair 或清理。真实 M1/M3 服务联调与组员人工评审单独记录。M2 页面 1、2 实现入口见 `ClassroomService`、`ApplicationService` 和 `features/m2/pages`。页面 5、6、本人列表房号搜索和通知增量继续由另一位 M2 协作者负责。

> 2026-10-26 后续补齐：本人申请筛选/详情、主动撤回及 V013 已新增，最新规则见 [申请生命周期](m2-application-lifecycle.md)。下文“不实现撤回”等属于 V012 阶段历史；原表不回写和真实 M1 占用策略待定的边界继续适用。

更新：2026-10-26。开发分支 `feat/m2-classroom-application`。本轮新增审批扩展，不改同学的 V011、原四表、提交/查询服务、原回执或 M1 源码。新代码位于后端 `edu.campus.approval.workflow`、前端 `features/m2-approval`，公共接线仅为根路由、首页入口和独立安全过滤链。

## 当前可用范围

- 页面 5：本人审批待办、待处理数量、分页、待处理/已处理/已失效筛选、截止时间、详情入口。
- 页面 6：完整申请、当前级别、两级步骤、历史意见、通过/驳回确认，驳回原因必填。服务器每次检查权限、指定审批人、当前级别、任务状态和截止时间。
- 申请人新增“我的申请进度”列表/详情，按当前用户过滤。原回执继续属于同学的实现，不改其状态。
- 初审通过激活终审；任一级驳回结束整条链；超时关闭未处理任务。任务和审批实例/记录同事务；重复请求使用同一个 UUID，内容不同返回 409；并发由申请实例和任务行锁串行化。
- 终审通过先进入 CONFIRMING，只有收到匹配的 M1 确认才显示 APPROVED。网络失败持久化重试，同一版本发送同一内容，不在数据库锁内等待 HTTP。

**尚未决定的跨组规则：**用户要求先解释并暂不选择。现有 M1 占用接口会取消冲突个人预约，而同学的方案要求不抢占。默认不配置资源接口，不自动调用现有强制接口，也不修改 M1。当前本地演示终审后停在“等待资源确认”；接口成功/冲突/失败分支由独立本机 HTTP 测试服务验证，不等于真实 M1 联调通过。是否采用旧接口或由 M1 提供严格占用接口，需用户确认并协调。

## 扩展表与字段

全局迁移 `V012__create_m2_approval_extension.sql` 追加四表，原表不更新。与主分支旧草案同号迁移不是同一文件，不能恢复旧 stash 或向旧草案库直接运行。

| 新表 | 字段及说明 |
| --- | --- |
| m2_approval_policy | room_code：主键，与已有房间编码逻辑关联；initial_approver_id/final_approver_id：iam_user 外键且不同；timeout_hours：1–168，默认24；enabled：默认false。教室人数/名称继续读取现有模型。 |
| m2_approval_case | id：UUID主键；application_id：原申请唯一外键；applicant_id：用户外键；room_code、starts_at、ends_at：提交资源快照；status：流程状态；current_level：1或2；deadline_at：共同截止；closed_at、closure_reason：终止信息；resource_state/resource_version：外部确认状态及来源版本；next_retry_at/last_error：持久化重试；version：本地状态版本；created_at/updated_at：时间。 |
| m2_approval_task | id：UUID；case_id/applicant_id：联合外键；level：1或2；assignee_id：用户外键，不等于申请人；status：WAITING/PENDING/APPROVED/REJECTED/CANCELLED/EXPIRED；deadline_at/resolved_at：截止及处理时间。每实例每级唯一、审批人不同、最多一个 PENDING。 |
| m2_approval_record | id：UUID；case_id/task_id：实例及可空任务，联合外键阻止跨实例关联；actor_id：可空用户，NULL为系统；action：提交/通过/驳回/超时/占用确认/释放/冲突；comment：最多1000字，驳回非空；request_id：全局唯一动作幂等UUID；created_at：发生时间。运行账号仅 SELECT/INSERT，不可覆盖历史。 |

时间字段 TIMESTAMPTZ，界面固定上海时间。case 的 CONFIRMING/APPROVED/CANCELLING 同室时段使用数据库排斥约束 `[start,end)`，防两份整室申请同时进入最终占用；这不能替代 M1 对个人预约/报修的原子判断。

## 接入与状态

不在原提交方法里加代码。每2秒扫描已提交且有启用审批政策的申请，幂等创建一个 case 和两个任务（一级PENDING、二级WAITING）。列表/详情请求也执行同步，避免等待轮询。共同截止 `min(原提交时间+政策小时数, 使用开始)`。没有政策或申请人恰好是配置的审批人时不建流程，申请进度显示等待配置；本版不实现转派。后续调度器应监控长期未配置申请，不能误称所有申请都已进入审批。

case 状态：PENDING_REVIEW →（初审通过仍待审且级别2）→ CONFIRMING → APPROVED；任一级驳回 → REJECTED；待审超时 → EXPIRED；资源冲突 → RESOURCE_CONFLICT。不自动重启驳回/过期链。

资源调用以原申请 UUID 为 M2 sourceId，版本1请求ACTIVE，若开始时间已到但资源确认仍不确定，则进入CANCELLING、版本递增请求RELEASED，确认后EXPIRED。只释放本申请来源，不修改其他来源。网络超时、缺配置或非确认响应保留重试状态。工人每次领取一条任务并设置30秒租期，HTTP最长4秒；重复领取依赖来源版本幂等。意见/用途不作为占用 reason，错误不保存凭据或原始响应。

## API 契约

沿用 identity HttpOnly Session 和 CSRF，所有路径在 `/api/v1/m2/approval` 下。新增独立过滤链匹配该前缀，原 SecurityConfig 不变，默认拒绝匿名请求；服务另从数据库实时验证启用用户、权限和分配关系。

| 方法/路径 | 说明 |
| --- | --- |
| GET /tasks?status=PENDING&page=1&pageSize=20 | status=PENDING/PROCESSED/INVALID；仅本人任务；WAITING 从不返回。items/total/pendingCount/page/pageSize。页大小1–100。 |
| GET /tasks/{taskId} | 本人已激活或终结任务，返回 application/steps/history；他人或未激活返回404。 |
| POST /tasks/{taskId}/decision | JSON `{decision:"APPROVED"或"REJECTED",comment:"...",requestId:"UUID"}`。成功返回最新详情；越权404/403，失效或重复不同内容409，空驳回原因400；CSRF失败403。 |
| GET /applications?page=1&pageSize=20&roomCode=JA | 当前申请人的申请与扩展审批状态，包含尚未配置流程的申请。第二阶段增量建议增加可选 `roomCode`：trim 后对本人全部申请的房间编号做不区分大小写的子串匹配，再与状态/日期条件相交、统计总数并分页；关键词变化回第 1 页。仅由申请列表页面调用，不扩展他人查询权限。 |
| GET /applications/{applicationId} | 仅本人审批详情；未配置或他人404。 |

响应申请字段使用 snake_case，详见前端 `features/m2-approval/api.ts`；不返回原申请 request_hash/request_key 或其他用户申请列表。任务详情允许当前流程参与人看本申请此前各级意见，不能借 taskId 查看别人的任务。

终审决定是“本级已同意”，最终状态仍需资源确认。前端不以按钮结果自行拼最终通过，返回列表会重新查询。页面不自动轮询详情，提供刷新按钮。

## 本地账号与可提交脚本

迁移至V012后，在已有隔离演示库和已有合成房间上执行：

```powershell
./scripts/seed-approval-demo.ps1 -Development -Database campus_e2e -RoomCode M2-PREVIEW-ROOM
```

创建 m2_reviewer_b（初审）与 m2_reviewer_c（终审），共用 M2_APPROVER 角色：`m2:approval:read`、`m2:approval:decide`。相同页面按 assignee_id 隔离数据；配置两级不同审批人，不能自审。申请人仍使用当前本地 member；脚本不替申请人提升权限。政策只插入不覆盖，后续换人要受控维护；已创建任务使用审批人快照。

脚本、SQL及BCrypt辅助Java源码可上传GitHub；每台机器首次随机生成独立密码，BCrypt(12)，仅落在忽略的 `.local/approval-demo-accounts.json`。重复执行不改数据库已有密码，不覆盖政策；换机器对已有账号执行不会得到其旧密码，需要维护人处理，不能把本机JSON提交给组员。脚本固定本机55432，仅允许 campus_e2e/campus_approval_test，依赖项目Windows工具与已构建的本地Maven缓存。其他系统可复用SQL和同样的BCrypt规则，暂未提供跨平台启动脚本。

## 接续限制与协作影响

第二阶段 M2 增量：页面 5/6 协作者同时负责本人申请列表的房间号搜索、状态选择控件统一，以及申请人撤回成功通知和提交通知顺序修正。M3 当前契约已有公开故障摘要和 M1/M2 服务端报修事件读取接口；M2 报修联动只调用这些现有接口，目标环境缺少服务或凭据时暂缓，不新增 M3 API。

原 `m2_application.status` 始终由原模块负责，本扩展不回写。原回执仍可能显示待审批，原相同申请防重规则也仍认为它有效，因此审批被驳回后用原表单提交完全相同时段仍可能被拒绝。统一最终状态、重新申请和撤回需约定接口或由同学修改，不能偷偷写回解决。

本版不实现撤回入口、审批转派或政策管理UI。case已预留资源补偿过程，不等于完整撤回功能。用户停用/权限撤销会被后端每次操作重新检查。最终占用的真实联调仍待决定，不能以测试接口成功代替真实部署验收。

开发仅在M2分支；main未有本轮提交，不应重置main或改旧库历史。旧主分支草案停止使用；若需回顾仅作为本地历史材料，不导入新分支。当前正在浏览的校园库与测试库用途以 docs/handover.md 最新记录为准。

## 复验

后端新测试 `ApprovalWorkflowIntegrationTest` 使用显式 APPROVAL_TEST_DB_URL（本机 campus_approval_test）或CI的TEST_DB_URL（campus_test），前提为已迁移。覆盖两级、两级驳回、空理由、未分配和申请人拒绝、同键幂等/冲突、并发、超时、资源确认成功/冲突/失败、匿名HTTP。资源部分使用本机独立HTTP服务，不会调用真实M1。

浏览器 `frontend/tests/e2e/m2-approval.spec.ts` 需显式 APPROVAL_E2E_ROOM、APP_DEMO_PASSWORD、APPROVAL_B_PASSWORD、APPROVAL_C_PASSWORD，环境必须是已配置政策和账号的隔离库。测试沿真实登录/HTTP/数据库及页面操作，无 mock 页面数据；不自动清库，不提供默认密码，不缺配置静默跳过。它验证终审后等待确认，不代替真实M1最终占用。

实际运行结果与未完成项见 handover 最新段落。

已有隔离库迁移完成后，Windows 定向复验命令：

```powershell
. ./scripts/common.ps1
Import-ProjectEnv
$env:APPROVAL_TEST_DB_URL='jdbc:postgresql://127.0.0.1:55432/campus_approval_test'
Invoke-Maven @('-pl','m2-approval','-Dtest=ApprovalWorkflowIntegrationTest','test')
# Windows 若 Mockito 自附加失败，可用 -DargLine=-javaagent:<本机mockito-core.jar绝对路径> 提供显式测试代理。
```

浏览器参数通过环境变量提供（从本机忽略文件读取密码），执行 `npm --prefix frontend run test:e2e -- m2-approval.spec.ts`。普通CI已有 campus_test/TEST_DB_URL 时新后端测试自动复用。新增审批浏览器场景只有显式设置 APPROVAL_E2E_ROOM 才纳入运行，缺该参数时普通测试保持原范围；指定该用例但无夹具会报没有匹配用例，不能据此称审批已验证。现有CI尚未配置两个审批账号，未声称远程审批E2E已通过。公共 Playwright 配置变更仅增加这个夹具门槛，未改变原测试逻辑。
