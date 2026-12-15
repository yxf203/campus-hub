# M1 增量开发与质量验证

基线：2026-12-15 获取的 `origin/main`（`1a4762f`）。需求见 [M1 增量需求](../requirements/changes/m1-room-and-seat-booking.md)。本记录覆盖本地开发和隔离环境验证；人工评审、远程检查及部署见下方待办。

## 需求与验证对应

| 需求 | 实现与验证 |
| --- | --- |
| 各页返回工作区 | 七个 M1 页面提供“返回校园资源功能”，目标为 `/app`；浏览器检查页面入口与权限。 |
| 楼宇与房间 | JA/JB 共用楼宇字典；新房号生成完整编号，事务内创建指定数量的座位；同楼重复、非法输入、并发创建及回滚见 `M1BuildingRoomStatisticsIntegrationTest`，表单与编辑见 `m1-admin-increment.spec.ts` 和 `m1-reservation.spec.ts`。旧编号保留，未归楼房间不猜测归属。 |
| 分时选座 | `HourlyAvailabilityIntegrationTest` 验证启用座位计数、开放及停用时段、整段同一座位、旧房间与风险快照；`m1-hourly-selection.test.ts` 验证颜色边界、连续选择与时长，`m1-hourly-increment.spec.ts` 验证确认和服务失败。 |
| 待审风险 | M2 只读接口仅返回有效重叠窗口；`M2BookingRiskIntegrationTest` 覆盖相邻边界、终态、超时、授权与数据库失败。M1 提交前重新查询并校验绑定用户、房间、时段和申请状态的确认凭据；风险服务不可用时拒绝提交。 |
| 预约统计 | 楼宇与可选房间按授权范围筛选，开放座位小时按真实座位与开放时间计算，普通报修不扣除，实际停用才扣除。见 `M1BuildingRoomStatisticsIntegrationTest`、原统计测试和 `m1-statistics.spec.ts`。 |
| 站内通知 | `M1BellNotificationIntegrationTest` 验证成功/失败事务、提醒时间边界、爽约、外部取消、重复投递、重试、过期提醒抑制、M3 事件游标及失败回滚。通知由 D 写入本人收件箱；M3 报修只提示，不取消预约。 |
| 安全与契约 | `M1SecurityIntegrationTest`、`M1OpenApiContractTest`、`M1DatabaseSchemaIntegrationTest` 验证权限、本人详情、CSRF、接口及数据库约束；契约见 [M1](../../contracts/modules/m1-reservation.openapi.yaml) 和 [M2 风险查询](../../contracts/modules/m2-booking-risk.openapi.yaml)。 |

## 开发过程中的质量方法

1. 将需求场景转成可执行断言，先验证新增行为缺失时测试会失败，再实现；对边界、权限、失败和重试分别写用例。
2. 用隔离 PostgreSQL 验证真实事务、锁、迁移和角色权限，不以模拟数据库代替。外部服务故障用可控响应模拟，另外进行真实跨服务联调。
3. 进行两次定向破坏验证：修改整段座位查询条件后，`separateFreeSeatsInEachHourDoNotImplyOneFreeSeatForTheWholeWindow` 失败；修改前端 50% 颜色阈值后，对应单测失败。恢复后重新通过。此检查仅证明所选用例能发现对应错误。
4. CI 执行迁移、后端集成测试、前端格式/类型/构建/单测和浏览器测试；任何一步失败需修正后重跑。使用隔离库及合成账号，数据库测试不得连接共享库。M2 风险故障测试单独使用 `campus_m2_risk_test`，避免影响其他测试权限。

## 本地结果 · 2026-12-15

- Java 21 / PostgreSQL 18：`mvn -B -ntp verify`，M1 114 项、M2 74 项通过，均无失败、错误或跳过。空库迁移至 V020、V019 升级至 V020及重复迁移已验证。
- Node 24：前端格式、类型、生产构建通过；Vitest 56 项通过。通过 `scripts/m2-local.mjs browser` 在隔离库准备夹具后，Chromium 32 项通过、无跳过（含 M1 12、M2 16、登录 4 项）。其中部分界面场景使用模拟接口，真实跨服务验证见下一条。
- 在隔离本机服务中，以真实 M1、M2、M3 和 D 接口验证：重叠与相邻时段、无确认请求拒绝、确认后预约、普通报修保留预约、本人收件箱收到成功与故障消息及详情链接。M3 自身完整测试未在本轮运行。
- 故障与边界测试使用受控时钟或模拟外部服务；真实联调使用本地隔离库。未发送真实邮件，未进行云部署或远程 GitHub Actions 验证。

## 合并前检查

- 与数据库负责人确认全局迁移号 V020 未被其他组占用；如冲突，协调改号后重跑空库和升级验证。已执行的历史迁移不得改写。
- 请另一位组员实际评审 M1 权限、跨组接口、迁移和通知重试；评审结论由评审人填写。M2 与 M3 对接需配置对应专用令牌及服务地址，D 需配置 M1 来源令牌。
- 旧房间的楼宇归属需要管理方确认后补充。M2 状态可能在跨服务查询后继续变化；整室占用生效时仍由 M1 的资源锁和冲突处理兜底。
- 本轮实现已提交并推送至 `origin/m1-increment`，实现提交为 `6670922`。远程 CI 结果以该提交的 GitHub Actions 为准。部署环境配置与合并尚未完成。
