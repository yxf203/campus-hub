# AI协作事实摘要 · M3成员6 · 2026-12-08 增量

本记录是本次真实任务和本地执行的摘要，不是逐字聊天导出，不替代 Git 历史、人工评审或部署记录。上一轮（2026-10-28）的记录保留在本文末尾的“历史”段落。

## 人类给出的任务与约束

成员6按成员5的 `backend/m3-maintenance/README.md` 交接，接入 12 月 8 日 M3 增量中属于成员6的部分：新版派单人验收、先验收再评分、工单事件进入公共通知 D、公共铃铛的本人待办，以及通过后的关单/资源恢复。要求改完后提交，并保证 GitHub 上的检查（`.github/workflows/ci.yml`、`m3.yml`）能通过。不得改动 M1/M2 业务源码、IAM 表、父 POM 或锁文件；不伪造测试、评审或部署结果。

## 阅读与边界

- 阅读 `AGENTS.md`（根/后端/数据库/前端/M3/通知）、`docs/requirements/changes/m3-repair-and-booking.md`、`docs/requirements/changes/需求交互记录.md`、成员5交接 `backend/m3-maintenance/README.md`、`docs/decisions/004-*`、`docs/public-notifications.md`、`contracts/notifications.openapi.yaml`、`contracts/modules/m3-maintenance.openapi.yaml`、V010/V015/V016、`WorkOrderService`、`AcceptanceService`、`WorkOrderController`、`M3IntegrationTest`、M3 前端与通知 store、`m3.yml`/`ci.yml`。
- 未读取 IAM/会话表，未改 M1/M2 源码；只改通知 store 的合计逻辑（成员6被指派项）与 M3 自己的消息文案。
- 新增全局迁移 `V017`，未改 V010/V015/V016；应用账号只获得新表必要权限。

## 实现选择

- 验收人从“报修人”改为“该单最近一次成功派单的账号”，校验版本、状态、`dispatcher_id` 与当前房间派单范围；历史无派单人的单保留原报修人验收。
- 通过只记录验收结果并同事务调用成员5的 `requestRestorationAfterAcceptance`；评分改为独立 `POST /work-orders/{id}/rating`，同一派单人、通过后才可评、同分值重放幂等、不同分值 409。
- 驳回必须原因、不能带分，回 `IN_REPAIR` 并重置返修截止时间，保留原派单人与经办人。
- 公共铃铛：`WorkOrderService.event(...)` 在业务事务内写 `m3_bell_notification`，事件键为 `M3:WORK_ORDER_EVENT:<event id>`；`BellDeliveryService` 事务外调用 D（`POST /api/v1/internal/notifications/M3`，来源 bearer），202 才写 `SENT`。D 用数字用户 ID，M3 不读 IAM；`m3_identity_link` 只由已验证会话或受信管理员写入，没有映射就保持 `PENDING`，不编造 ID。
- 新增 `GET /api/v1/m3/todos/summary`，前端铃铛合计 M3 待办，未读清零后仍有待办保留红点；M3 不可用时保留上次值。
- 决策见 `docs/decisions/005-m3-member6-acceptance-rating-bell.md`。

## 测试与真实修正

- 新增 7 个后端用例（派单人验收+后补评分、驳回返修、公共铃铛事件与重放、投递重试、映射缺失保持待发、本人待办、历史下架同步待办），更新迁移升级用例覆盖 V015→V019；主线先占用 V017/V018，M3 成员6 迁移合入前重编号为 V019。
- 更新前端 `m3-policy`、`m3-api`、`notifications` 测试，并把 M3 Chromium 用例扩展为“派单人验收通过→补 4 分”。
- 本机工具链放在未提交的 `.tools`（JDK 21.0.13、Maven 3.9.11、Node 24.19.0），Maven 仓库放在未提交的 `.local/m2repo`。
- 本机实际通过：后端 `m3-maintenance` 测试 49 项（`M3IntegrationTest` 45、`M3ContractTest` 2、`Member6BoundaryTest` 2，含真实嵌入式 PostgreSQL 18.3 的 V001–V019 迁移）；前端 Vitest 49 项；Prettier、`vue-tsc` 类型检查、两个入口生产构建。
- 真实修正：`m3_bell_notification` 唯一约束曾误写为 `(event_key, recipient_id, type)`，与 `ON CONFLICT (event_key, recipient_username, type)` 不匹配导致报修 503；投递循环曾只延迟未解析收件人而不重新解析。两处修正后测试转绿。
- 2026-12-13 续验补齐：`backend/pom.xml` 全量打包、`-Preal-m1 verify`（真实 M1 HTTP 用例 2 项）和本机 Chrome 上的 M3 Chromium 用例（内部/外修 2 项）均通过；Maven Central 直连不稳定时只使用未提交的本地镜像配置。浏览器用例首次执行发现“维修员提交完工后切换派单人”缺少退出登录，已修正后重跑通过。未在本机执行完整 `scripts/m3/browser-test.mjs` 启动脚本（CI 使用 Playwright Chromium），远程 GitHub Actions 结果以推送后实际运行为准。

## 历史（2026-10-28）

- 成员6首轮补齐超时升级、验收评价、通知持久化/SMTP，新增 V015（合入 main 前为 V011）。验收通过必须评分、驳回必须原因。
- 上一轮本机执行过后端 surefire、real-m1、Vitest、Prettier 与浏览器用例；未提交、未跑远程 CI。
