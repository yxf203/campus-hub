# 第二阶段 M2 分工与协作须知（供双方确认）

适用范围：原分工中的页面 1、2、5、6。双方均为协作者；本文按页面划分工作，不设负责人。日期：2026-12-09。

> 标记说明：✅ 表示已有明确需求/契约；🟡表示 M2 双方讨论稿中的执行标准，仍需 M1/M3/D 等受影响模块确认其接入条件。标记描述约定状态，不代表功能已实现或联调通过。

## 一、任务分工

| 协作者 | 页面与端到端任务 | 主要入口 |
| --- | --- | --- |
| 你 | **页面 1：教室查询页**。前端增加楼宇筛选、逐房间逐小时状态、连续时段选择、状态图例、报修提示和查询失败重试；后端扩展查询参数与响应，按当前用户权限筛房间，并计算每小时可申请状态和原因。 | `frontend/src/features/m2/pages/ClassroomQueryPage.vue`；`backend/m2-approval/.../ClassroomService.java`、`M2Controller.java`；M2 OpenAPI 契约及对应测试。 |
| 你 | **页面 2：整教室预约申请页**。前端确认框展示楼宇、房间、时间、待审重叠时段和报修摘要；返回修改保留输入，确认后才提交。后端在提交时重查整段时段与冲突，保留申请人服务端识别、幂等重试及本人回执。 | `frontend/src/features/m2/pages/ClassroomApplicationPage.vue`；`backend/m2-approval/.../ApplicationService.java`、`M2Controller.java`；M2 OpenAPI 契约及对应测试。 |
| 协作者 | **页面 5：审批待办列表页**。前端更新状态筛选控件；后端待处理任务按教室开始时间升序、原申请提交时间升序、任务 ID 升序排序，先排序再分页。 | `frontend/src/features/m2-approval/ApprovalListPage.vue`；`backend/m2-approval/.../workflow/ApprovalWorkflow.java`、`ApprovalController.java`。 |
| 协作者 | **页面 6：审批处理页**。维护申请详情、审批步骤/历史、通过与驳回交互及对应后端权限、状态、级别、截止时间和重复请求校验。现有流程约束继续有效。 | `frontend/src/features/m2-approval/ApprovalDetailPage.vue`；`backend/m2-approval/.../workflow/ApprovalWorkflow.java`、`ApprovalController.java`。 |
| 协作者 | **M2 申请列表与通知增量**。在现有“我的申请”列表增加教室编号不区分大小写的子串搜索，与状态、日期、分页组合；补申请人撤回成功铃铛通知，并修正提交通知晚于撤回时误报审批进度；消费 M3 已有报修事件，为尚未结束的已成立整室预约持有人发去重故障通知。 | `frontend/src/features/m2-approval` 的本人申请列表；`backend/m2-approval/.../workflow/ApprovalWorkflow.java`、`M2NotificationPublisher.java`；M2 workflow / 通知契约与测试。 |

双方各自负责所分页面的前端、后端、契约更新和测试。涉及同一 OpenAPI、共享组件或公共样式时先沟通，避免同时改同一接口或文件。

## 二、开工前接口与规则核对

| 要确认的内容 | 当前标准 | 需要双方确认/补齐 |
| --- | --- | --- |
| 教室查询基本参数和权限 | ✅ 现有查询要求开始/结束时间、上海时区同日整点 1–4 小时；按用户范围返回；失败不能报假空闲。 | 🟡 新增独立 `GET /api/v1/m2/classrooms/hourly?date=YYYY-MM-DD&buildingCode=JA|JB&keyword=&expectedAttendees=&page=1&pageSize=20`。楼宇和日期必填，其余筛选可选；当前用户无权查看的房间不返回。旧 `/classrooms` 保留兼容，申请提交继续执行 1–4 小时校验。 |
| 楼宇字段及选项 | ✅ 增量需求规定单校区、A教学楼（JA）和智华楼（JB）；最新 `main` 的 `V017__shared_room_buildings.sql` 已建立共享楼宇字典、房间字段及 `v_m1_m2_room` 楼宇信息。 | M2 直接读取共享视图中的 `building_code`、`building_name`，不从房间号推导，也不再新增重复迁移。M1 继续负责其房间建档和楼宇归属维护；如主数据缺失，由 M1 补齐，不由 M2 写入 M1 表。 |
| 每小时状态和原因 | ✅ 增量需求定义绿可申请、黄待审仍可申请、红已有预约、灰不可申请、查询失败未知，并规定真实预约/占用限制优先。 | 🟡 新 hourly API 每间房返回 `roomCode`、`roomName`、`maxAttendees`、`slots[]`；每个上海自然日固定返回 24 个 `[整点,下一整点)` 小时格（00:00–24:00），每格含 `startsAt`、`endsAt`、`status`、`reasonCodes[]`。状态统一为 `AVAILABLE`、`PENDING_APPLICATION`、`BOOKED`、`UNAVAILABLE`；接口整体失败用 503，前端显示 `UNKNOWN` 并禁用时段。原因码沿用现有值并增加 `PENDING_APPLICATION`：`ROOM_INACTIVE`、`POLICY_UNCONFIGURED`、`POLICY_DISABLED`、`CAPACITY_EXCEEDED`、`OUTSIDE_OPENING_HOURS`、`PERSONAL_BOOKING_CONFLICT`、`ROOM_OCCUPANCY_CONFLICT`、`MAINTENANCE_CONFLICT`。后端按 M1 开放时间逐小时计算；非开放时间标 `UNAVAILABLE/OUTSIDE_OPENING_HOURS`；实际预约/占用/停用优先于黄色待审。 |
| 待审批申请重叠 | ✅ 待审申请不预占；同房间重叠小时显示黄色且仍允许提交。个人预约、已生效占用等阻止项优先。 | 🟡 黄色区间取 M2 case `PENDING_REVIEW`（含一级和二级当前待审）及 `CONFIRMING`（审批已通过、等待资源确认）；排除 `APPROVED`、`REJECTED`、`WITHDRAWN`、`EXPIRED`、`RESOURCE_CONFLICT`。每格 `PENDING_APPLICATION` 并返回 `pendingApplications[]`，每项仅含 `startsAt`、`endsAt`，不返回申请编号、申请人姓名或用途。若该小时同时有实际预约/占用，则按红/灰阻止状态返回，不标黄。 |
| 申请提交复查与幂等 | ✅ 当前契约规定后端提交时复查；使用 `Idempotency-Key`；相同键相同内容重放返回原申请；暂时未知时保留原键查证/重试。申请创建为待审批，不预占。 | 申请请求现有字段为房间、起止、活动、用途、人数、备注；楼宇信息原则上从服务端房间主数据确定，不信任客户端传入值。 |
| 提交冲突响应 | ✅ 当前契约规定不可申请时返回 409，含 `ROOM_UNAVAILABLE` 等错误码。 | 🟡 保持 HTTP 409 与现有 `code/message/requestId`，为 `ROOM_UNAVAILABLE` 增加 `conflicts[]`：每项含 `startsAt`、`endsAt`、`reasonCode`。`reasonCode` 使用上述逐小时原因码；相邻冲突小时可合并为连续区间。重复申请和幂等键内容不匹配仍用原有 409 错误码，不填 `conflicts`。前端展示冲突区间并刷新 hourly API；不自动改时间或换房。 |
| 报修摘要与事件 | ✅ M3 已有 `GET /api/v1/m3/fault-advisories`（公开摘要）及 `GET /api/v1/m3/internal/fault-report-events`（M1/M2 服务凭据读取新报修事件）；公共通知 D 已有 M2 来源投递能力。 | 🟡 页面 1/2 用登录会话查询公开摘要，批量传可见 `roomCode`；M2 后端通知 worker 用受保护 M2 service token 按 cursor 消费报修事件，持久化 cursor/去重键后，为同房间、状态已 APPROVED 且 `endsAt > occurredAt` 的申请人投递“教室故障提醒”，包含摘要、原时段和“预约仍有效”，点击进入本人申请详情。去重键用 `faultEventId + applicationId`。普通报修不改变占用或预约状态。若 M3 接口/凭据在目标环境不存在，暂缓该故障展示和提醒，不造 mock 或替代 API；其他 M2 查询和申请仍可用。运行中 M3 暂时不可达时，明确显示故障信息未知，不声称无报修，也不阻止无关的申请提交流程。 |
| 审批待办排序 | ✅ 增量需求明确排序键为开始时间、原始提交时间、任务 ID，排序后分页。 | 页面 5 按此规则实现并增加跨页稳定性测试。 |
| 审批筛选控件 | ✅ 增量需求要求待办任务状态和“我的申请”状态筛选都使用 Element Plus，保留筛选语义并兼顾键盘和窄屏。 | 页面 5 控件由协作者维护；协作者负责的“我的申请”列表同步更新状态控件。 |

## 三、范围边界与待认领项

- 教室楼宇/预约数据由 M1 提供或评审；M2 只读，不直接写 M1 业务表或状态。
- 报修摘要由 M3 提供；M2 展示摘要，不因普通报修自动禁用申请。
- “我的申请”房间号搜索、两处状态下拉框和第 4 节 M2 通知均由协作者负责，作为其页面 5/6 工作之外的 M2 生命周期增量；页面 3/4 的代码继续位于 `features/m2-approval`。
- 撤回通知只在服务端状态最终为 `WITHDRAWN` 后发给申请人，标题“整教室申请已撤回”，正文含房间和原时段；使用撤回记录 ID 作稳定事件键，未完成/被拒撤回不通知成功。提交通知固定使用“整教室申请已提交；当前状态请查看申请详情”，不依据“是否存在审批实例”推断当前审批级别，避免撤回后异步生成时误报进度。
- M3 公开摘要和报修事件接口在当前契约中已存在，可按上表接入；若目标环境没有相应服务/凭据，暂缓该联动，不新增 M3 API、不使用模拟数据。
- 楼宇字段由 `main` 上的 V017 共享迁移提供；M2 仅按只读视图读取，M1 负责房间归属数据与 M1 页面维护。M2 不直接写 M1 业务表，也不新增重复楼宇迁移。其他数据库变更仍只追加，不改已应用历史。

## 四、协作与验收

1. 双方逐项确认第二节标为 🟡 的建议。你更新 M2 查询/申请契约与页面 1/2 前后端；协作者更新本人列表/审批/通知契约与页面 5/6 及生命周期功能。涉及 M1 的表/视图由 M1 同学拉取 M2 分支后维护；M3 只调用现有契约。
2. API 冻结后并行开发；任何契约变更先告知对方并同步前后端类型、测试和示例。
3. 你验证查询→选楼/时段→确认申请→后端复查→本人回执；协作者验证待办排序/分页→详情→审批决定，并验证本人列表搜索及撤回通知。双方共同验证申请进入审批后的完整链路。报修提醒只在 M3 事件接口和 M2/D 凭据可用时做真实联调。
4. 按 [M2 增量需求验收场景](changes/m2-classroom-applications.md) 第 7 节补充测试与结果记录。真实联调、人工评审和自动化通过分别记录，不互相代称。

## 五、依据

- [M2 增量需求](changes/m2-classroom-applications.md)
- [M2 API 契约](../../contracts/modules/m2-approval.openapi.yaml)
- [M1–M2 共享读取草案](../../contracts/modules/m1-m2-integration-draft.md)
- [M3 API 契约](../../contracts/modules/m3-maintenance.openapi.yaml)
- [页面 5、6 审批交接](../m2-approval-handover.md)
- [M2 测试计划](../testing/m2-test-plan.md)
