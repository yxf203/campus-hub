# M1–M2 最小共享读取与不抢占写入契约草案

版本 0.2；日期2026-10-25；基线11488f0。A节共享读取已按用户明确任务在本机V010实现并授权；M1/数据库合入审阅仍待记录。B/C节严格占用写入口及审批状态机仍未实现。未改现有m1-reservation.openapi.yaml，不把本地实现说成团队批准或共享部署。

## A. 只读字段（本机V010已实现，合入待审阅）

| 视图 | 字段 | 来源/隐私约束 |
| --- | --- | --- |
| v_m1_m2_room | room_code, name, department_code, active | m1_room；不含个人信息，不添加虚构容量 |
| v_m1_m2_opening_window | room_code, day_of_week, opens_at, closes_at | m1_opening_hour；上海营业日，不跨午夜 |
| v_m1_m2_busy_window | room_code, starts_at, ends_at, block_kind, source_id, source_version | 仅有效个人预约及 ACTIVE 外部占用；来源记录见下 |

busy_window 规范：

- m1_booking 只投影 RESERVED/CHECKED_IN，block_kind=PERSONAL；source_id/source_version 必须为 NULL，不暴露 booking_id、user_id、姓名、学号或预约者信息。
- m1_occupancy_block 只投影 ACTIVE；block_kind=M2/M3；对 M2 投影 source_id/source_version 供本服务对账，对 M3 两字段置 NULL；不投影自由文本原因、凭据或通知。
- ends_at=NULL 只允许外部无限期占用，视为正无穷；不得用 NULL 当作已结束。
- 使用 UNION ALL 保留所有忙碌来源，M2 判断 EXISTS 即可，不把多条重叠累加成容量。
- 查询冲突条件 start < requestedEnd 且 (end IS NULL 或 end > requestedStart)，端点相接不冲突。
- 视图只是当前投影，不是不可变历史。M2 本人申请历史读自己的申请/事件，不能从视图消失推断历史从未占用。
- 在单个查询或一致的数据库读取快照内联合取数；返回后仍可能变化，不能承诺预留。

权限：V010 追加创建，由 migrator 持有；对 PUBLIC 不授权；本机已对 B 组运行角色 campus_identity 仅授予视图 SELECT，未授予 M1 基表。不能通过可更新视图写回。M1、identity 和数据库维护者仍须在合入前确认角色方案；不把口令发群或随契约提交。

用户范围由 M2 后端执行：从可信当前身份取 departmentCode，匹配公共/同部门房间，再叠加 M2 权限/房间政策；无部门仅可见公共房间。任何来自浏览器的 department/userId/permission 不得参与放宽授权。直接房间查询/申请/回执都有对应对象检查。

## B. M1 新增一个不抢占写入入口（后续审批才需要）

拟议方法：PUT /api/v1/m1/internal/occupancy-blocks/M2/{sourceId}/non-preemptive。

- 独立新路径，复用现有 M2 服务 bearer。不能仅给旧路径添加可被忽略的 conflictPolicy 字段；不能自动回退旧强制占用路径。
- sourceId=稳定 M2 applicationId；roomCode,state,startsAt,endsAt,reason,sourceVersion 与现有 OccupancyUpdate 字段一致；M2 ACTIVE 必须有有限结束时间。
- 返回沿用 OccupancyReceipt：source,sourceId,sourceVersion,roomCode,state,startsAt,endsAt。
- 新路由鉴权必须复用正确的 source=M2 token，拒绝 M3 token/浏览器会话冒充内部服务；审阅现有过滤器的路径分支后再实现。
- 首次 ACTIVE 在同一事务及既有锁协议内检查未来有效区间、房间启用及开放时段、个人 RESERVED/CHECKED_IN、其他 source/sourceId 的 ACTIVE 占用。该入口执行 M2 已确认的首版时间规则，不误用可动态变化的个人预约最大时长。
- 有冲突返回 409 RESOURCE_CONFLICT，无占用/取消/通知副作用；无效房间/时间按 404/400；凭据按 401/403。用户申请资格、人数/范围由 M2 在终审前重新校验，内部服务凭据不代替这些校验。
- 顺序复用“来源锁→按编码排序的房间锁→座位锁→检查/写入”。资源管理修改也应遵守房间锁；并发测试要覆盖房间停用及开放时间修改，不只测双击。
- 同来源同版本同内容返回已记录的回执，不重复效果；同版本异内容/旧版本 409 VERSION_CONFLICT。幂等判断在重新校验当前时间/可用性前执行，避免已成功占用因重试变为冲突。
- RELEASED 继续走此显式路由、提高 sourceVersion，释放保留来源记录；重复同内容版本幂等。不因已有房间停用/时间已过而无法释放。
- 原强制占用路径保持原语义，包括 M3；该保证不等于未来紧急维修永不覆盖已批准活动。

## C. M2 发送、结果未知与失败恢复

最终审批先本地事务保存 CONFIRMING 和持久命令，再调用新 M1 路由。不要持有 M1 相关数据库锁并发 HTTP，也不要在未持久记录意图的情况下先占用、后尝试保存申请。

成功并核对回执内容/版本后才标记 APPROVED。超时/连接失败/5xx 保持 CONFIRMING 与资源确认 UNKNOWN，重试同版本同 payload；新路由 404 表示未部署，阻止启用，不能降级旧接口。身份失效/权限撤销、用户撤回与未知占用的竞争须经补偿状态机处理，不直接覆盖终态。

本阶段不要求新增 M1 GET：M2 可通过 busy_window 中自己的 sourceId/sourceVersion 与已存 payload 查对 ACTIVE 投影，或幂等重放拿回执。查不到记录不能直接认定请求从未成功（可能仍在处理/已释放）；确认释放优先重放释放请求，不能仅凭 ACTIVE 视图为空就判定成功。

明确冲突时不得写 APPROVED；保留事件并退回待审批供审批者处理；超过使用开始时间仍未获成功回执不得正常批准。任何 sourceVersion 超前/内容不一致都停止自动覆盖，转人工检查。

## D. 对双方最小交付要求

- 两页合入前：M1审阅A的字段/资源范围；数据库维护者确认V010/SELECT；M2已提供实现和测试，真实政策与授权数据仍由实际负责人维护。
- 最终审批前：M1 审阅 B 的一个入口及并发/幂等安全回归；补丁可由 M2 准备，但未授权前不改 M1 工作区。
- M3：仅同步资源冲突/紧急维修边界，暂不要求为查询/申请两页开发新接口；紧急处置联调另设门禁。
- A已在本人本机数据库可用，不能假定其他环境也有视图；B严格写接口仍只能称提案，不可当作已可调用API。
