# M1 自习座位预约模块 Implementation Plan
> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task by task in this session. Use superpowers:test-driven-development before each behavior change and superpowers:verification-before-completion before reporting completion. Follow repository AGENTS.md files. AI changes require human acceptance before commit; do not commit, push, create a PR, or deploy automatically.

**Goal:** 在现有校园资源服务平台中交付 A 组 M1 自习座位预约的可运行全栈首版：房间/座位管理、可用性搜索、预约/取消/签到/历史、提醒与爽约处理、M1 管理权限和统计，以及可供 M2/M3 调用的外部占用接收契约。

**Architecture:** 新增独立 Spring Boot 服务 `backend/m1-reservation`（本地 8081），不把业务写进 identity。它逐请求把浏览器的 `SESSION` Cookie 转发给配置的 identity `/api/v1/auth/me`，身份服务不可用或拒绝请求时失败关闭；M1 权限与数据范围由 M1 后端校验。Vue 功能放在 `frontend/src/features/m1`，从 `app/router.ts` 挂入统一布局；Vite 只把 `/api/v1/m1` 转发到 8081，其余 `/api` 仍到 identity 8080。业务表使用全局 Flyway 迁移和 `m1_` 前缀；M1 数据库角色最小授权。跨模块占用仅实现经 OpenAPI 记录的接收端，不假设 M2/M3 已实现或已批准；通知使用事务发件箱与 SMTP 适配器，没有已验证邮箱或 SMTP 时如实保持未投递状态。

**Tech Stack:** Java 21、Spring Boot 3.5、Spring Security、JdbcTemplate、Flyway、PostgreSQL 18；Vue 3、TypeScript、Vue Router、Element Plus、Axios、Vite；JUnit/Spring 测试、Vitest、Playwright。

**Approved design:** `docs/superpowers/specs/2026-10-22-m1-reservation-design.md`。接口、状态和规则以该设计为基线；如实现中发现必须改变业务规则，先暂停对应部分并提交给用户确认。

## Global Constraints

- 只实现 A 组 M1；不改 identity 的认证/会话持久化，不实现 M2、M3，也不替其他组决定共享契约。
- 开始改迁移前，A 组必须认领一个未使用的全局版本号；V004 只是候选。不能更改已应用迁移、清库或把 DDL 授给运行服务账号。
- 不修改组员未提交文件；当前已有 `docs/handover.md` 未提交改动和设计文档，保留原样并在最终交接时增量合并 M1 记录。实现时使用隔离工作区，不把当前本机 `.env`、`.local` 或数据库数据复制进 Git。
- 对所有业务写入先写失败测试，再实现；所有权限必须由后端执行。Cookie/CSRF/房间院系范围/跨用户隔离不得靠前端守卫保证。
- 不生成已发送邮件、M2/M3 联调、人工评审、CI 通过、组员批准或云部署的虚假记录。需外部条件的内容明确标记未完成/待组间确认。
- 影响全组的共享文件范围限于：`backend/pom.xml`、全局迁移、Vite 代理、统一路由/共享 API 客户端、CI 与开发脚本、项目文档。交接列出影响面，提醒 A/B/M2/M3 的实际负责人审核；不得替其认领或批准。
- 不自动提交或推送。所有 AI 变更交由用户/小组验收后再由人决定如何提交。

## Shared Interfaces (agree before parallel work or first implementation)

1. **Identity boundary:** M1 controller/application code depends on an `IdentityClient` interface returning `CurrentIdentity(userId, username, displayName, departmentCode)` after forwarding only the incoming `SESSION` cookie to `GET {IDENTITY_API_URL}/api/v1/auth/me`. Never accept a user ID, username, department, or permission from request JSON. Missing cookie, non-2xx, timeout, malformed response, or absent required identity fields returns an authentication/service error and performs no business write. No access to identity tables.
2. **M1 authorization:** fixed permission codes are centralized in M1 and emitted by `GET /api/v1/m1/me`; route metadata checks only identity login, while each M1 API enforces the local permission and optional room scope.
3. **M1 CSRF:** `GET /api/v1/m1/csrf` returns a short-lived token bound to the current session cookie; unsafe browser requests use `X-M1-CSRF` and same-origin `Origin`. M1 validates in constant time. Internal occupancy requests use a separate source-specific bearer credential and do not use browser CSRF.
4. **Booking time semantics:** API timestamps are offset-aware ISO 8601; DB stores UTC instants; business date/opening hours use `Asia/Shanghai`; intervals are `[startsAt, endsAt)`. Every reservation and active occupancy writer locks the room and then seats in the same deterministic order before overlap checks.
5. **Occupancy contract:** `PUT /api/v1/m1/internal/occupancy-blocks/{source}/{sourceId}` accepts `{roomCode,state,startsAt,endsAt,reason,sourceVersion}`; only higher versions mutate state, exact same-version replay is idempotent, older versions conflict. Active blocks cancel overlapping M1 reservations as `CANCELLED_EXTERNAL`, without a no-show penalty.
6. **Frontend boundary:** feature API functions use the shared Axios client; `/api/v1/m1/**` is proxied to 8081 and all other `/api/**` calls remain on 8080. M1-specific CSRF headers must not replace identity CSRF behavior for existing endpoints.

## Implementation Tasks

### Task 1 — Record executable API contract and process baseline

**Files:**
- Create `contracts/modules/m1-reservation.openapi.yaml`.
- Create `docs/requirements/m1-baseline.md`.
- Create `docs/requirements/m1-task-breakdown.md`.
- Create `docs/decisions/002-m1-reservation-boundary.md`.
- Create `docs/testing/m1-test-plan.md`.

**Work:** Turn approved business rules into a concise baseline and acceptance checklist. Specify request/response/error schemas, permission codes, authentication/CSRF rules, time semantics, room/seat/admin/search/booking/check-in/statistics APIs, and external occupancy semantics. Record dependencies: identity `/auth/me` service-call support and stable fields; verified email source; M2/M3 room-code and service-call agreement; SMTP; migration-version ownership. Distinguish in-scope implementation from unresolved external integration.

**Tests / checks:** Validate YAML syntax with the repo's available tooling if installed; otherwise parse via the project runtime or review structurally. Add contract checks that assert required routes/security schemes and key schemas are present. Review every acceptance item against the design before proceeding.

**Acceptance:** No undefined request identity, permission, time-zone, occupancy-version, or delivery-success semantics remain in the contract. External dependencies are explicitly pending rather than silently assumed.

### Task 2 — Create an isolated M1 service and secure identity/CSRF boundary

**Files:**
- Update `backend/pom.xml` to include `m1-reservation`.
- Create `backend/m1-reservation/pom.xml`, `src/main/java/edu/campus/reservation/M1ReservationApplication.java`, `application/IdentityClient.java`, `application/CurrentIdentity.java`, `infrastructure/HttpIdentityClient.java`, `security/M1SecurityConfiguration.java`, `security/M1CsrfService.java`, `controller/M1MeController.java`, `controller/M1CsrfController.java`, and `application/ApiExceptionHandler.java`.
- Create `backend/m1-reservation/src/main/resources/application.yml` and service integration test configuration.
- Create tests under `backend/m1-reservation/src/test/java/edu/campus/reservation/` for identity forwarding, fail-closed behavior, M1 CSRF, origin checks, error shape, and denied-by-default authorization.

**RED/GREEN:** First add tests proving anonymous, invalid-cookie, identity timeout/403, missing fields, invalid CSRF, wrong Origin, and unconfigured internal credentials cannot access/write protected resources. Then implement the identity client, request filters, short-lived cookie-bound HMAC CSRF, error envelope `{code,message,requestId}`, and permission evaluator. Do not weaken identity's existing CSRF behavior.

**Acceptance:** M1 starts independently on 8081; session verification is delegated only to identity; failures deny access; no user/session data is read from the database; logs and responses never expose Cookie, bearer secret, HMAC secret, or exception stack.

### Task 3 — Add M1 schema, app role, configuration and one-time admin bootstrap

**Files:**
- Create one claimed `database/migrations/V00N__create_m1_reservation_schema.sql` (replace `00N` with the team-claimed free version before writing).
- Update `database/bootstrap/` role provisioning and grants, plus its README, to create a least-privilege M1 runtime role without changing the identity role's scope.
- Update local dev/CI configuration sources needed to supply M1 DB credentials and `M1_BOOTSTRAP_ADMIN_USERNAME`; never check in secret values.
- Add M1 persistence classes and migration integration tests in `backend/m1-reservation/src/main/java/.../infrastructure` and `src/test/java/...`.

**Work:** Create `m1_` tables for room/opening hours/seat/booking/status events/no-show/config/M1 roles and assignments/room scopes/occupancy blocks/outbox/security attempts. Add constraints/indexes for unique non-reusable codes, valid states, non-overlapping active reservation windows where enforceable, and idempotent event keys. Bootstrap migration-role grants only on M1 objects. M1 app role gets only required DML/sequence privileges. A configured bootstrap admin is granted once transactionally on first authenticated request, then permanently marked consumed; an absent config never grants privileges.

**RED/GREEN:** Test empty database migration, repeat migrate, schema constraints, runtime role DDL denial, bootstrap first-use/one-time semantics, and no-bootstrap behavior. Use isolated `campus_test`, never a shared/prod DB.

**Acceptance:** Migrations are append-only and globally ordered; application starts without auto-migrating; ownership and grants are least privilege; bootstrap cannot be retriggered by changing an environment variable.

### Task 4 — Implement room, seat, opening-hour and M1 role administration

**Files:**
- Add application/domain/persistence/controller files under `backend/m1-reservation/src/main/java/edu/campus/reservation/{room,seat,authorization,settings}`.
- Add tests under matching backend test packages.
- Create `frontend/src/features/m1/api/admin.ts`, `types.ts`, `components/RoomEditor.vue`, `SeatEditor.vue`, `RoleEditor.vue`, and `pages/AdminRoomsPage.vue`, `AdminRolesPage.vue` (adjust names only if the agreed route layout needs fewer pages).

**RED/GREEN:** Test allowed permission vs denied, room-scoped admin cannot access another room, invalid/overlapping/cross-midnight opening hours, department restriction, globally unique room/seat codes, reserved-seat deactivation rejection, role creation from fixed catalog only, and role assignment without identity mutation. Then add accessible admin forms with loading/error/success states and validation surfaced from server errors.

**Acceptance:** Inactive objects retain history; future bookings prevent silent deactivation; untrusted client-supplied department/user IDs are ignored; no permission can be invented outside the fixed catalog.

### Task 5 — Implement availability search and concurrency-safe booking

**Files:**
- Add `application/AvailabilityService.java`, `application/BookingService.java`, booking request/response DTOs, repositories, controllers and SQL under `backend/m1-reservation/src/main/java/.../{booking,availability}`.
- Add PostgreSQL integration tests for rules and concurrency under `backend/m1-reservation/src/test/java/...`.
- Create `frontend/src/features/m1/api/booking.ts`, `pages/SearchSeatsPage.vue`, `components/AvailabilityFilters.vue`, `components/SeatResults.vue`, and feature-level unit tests.

**RED/GREEN:** Test exact-hour boundaries, 1–24h configured maximum (default 4h), start-in-future, Shanghai opening-day edges, department access, outlet filters, right-open adjacent intervals, external-block overlap, inactive room/seat, and two simultaneous requests for one seat (exactly one succeeds against PostgreSQL). Implement room-then-seat row locking consistently with occupancy writes. Never rely on an in-memory test database for locking.

**Acceptance:** Search exposes only rooms/seats the current identity may access; booking identity is taken from `IdentityClient`; overlapping active reservations cannot both commit, including under simultaneous requests.

### Task 6 — Implement personal bookings, cancel, history, rebook and check-in

**Files:**
- Add booking lifecycle/state-history/check-in controllers, application services and repositories under `backend/m1-reservation/src/main/java/.../booking`.
- Add tests for ownership, cancellation boundaries, immutable events, check-in HMAC daily-code generation/rotation, rate limit/lockout, and no-show penalty exclusions.
- Create `frontend/src/features/m1/pages/MyBookingsPage.vue`, `BookingHistoryPage.vue`, `CheckInPage.vue`, `components/BookingCard.vue`, plus API client functions and tests.

**RED/GREEN:** Test cross-user detail/cancel denial, before-start full cancel, in-use next-whole-hour release, ended cancel rejection, repeat-booking revalidation, valid/incorrect/other-room/expired code, check-in from -15m through <+15m only, 5 attempts per 10m then 10m lock, and external cancellation without penalty. Implement all state changes with immutable history in the same DB transaction.

**Acceptance:** User APIs return no other user's identity details; the daily code is server-generated and room-view permission protected; FE never makes the authorization decision.

### Task 7 — Implement scheduler, idempotent notifications and SMTP adapter

**Files:**
- Add `application/ReservationScheduler.java`, notification/outbox application classes, repository, and SMTP adapter under `backend/m1-reservation/src/main/java/.../{booking,notification}`.
- Add tests for duplicate scheduler runs, concurrent workers, reminder/no-show boundaries, retry and missing address/SMTP outcomes.
- Add notification config placeholders (no secret values) to `backend/m1-reservation/src/main/resources/application.yml` and environment docs.

**RED/GREEN:** With a controllable clock, test -15m reminder, +10m no-check-in reminder, +15m no-show cancellation and completion; run scheduler twice and concurrently to prove exactly-once business effects/event counts. Test SMTP success/retry/failure via a fake mail transport. If current identity cannot provide a verified email, preserve outbox entries in a truthful `PENDING_CONFIGURATION`/failure state and do not report delivery.

**Acceptance:** DB state transition and outbox enqueue are atomic; retries do not duplicate notifications or violations; no external message is sent without a verified address and configured SMTP.

### Task 8 — Implement external occupancy receiver and statistics

**Files:**
- Add `application/ExternalOccupancyService.java`, `controller/InternalOccupancyController.java`, source credential configuration, and idempotency/locking persistence under `backend/m1-reservation/src/main/java/.../{occupancy,statistics}`.
- Add integration tests for source-specific auth, version ordering, replay, release, unknown room, booking conflict cancellation, and no-show exclusion.
- Add `GET /api/v1/m1/admin/statistics` backend implementation and tests for the formulas in the design.
- Extend OpenAPI and `docs/testing/m1-test-plan.md` with exact test outcome placeholders.

**RED/GREEN:** Test invalid bearer, source A credential cannot write source B, stale version conflict/no mutation, identical version replay success/no duplicate effects, release retains source history, unknown room/invalid times rejection, concurrent booking-vs-block serialization, and cancellation/notification on block. Test open-seat-hour denominator and utilization/check-in formulas on boundary fixtures.

**Acceptance:** This completes only the M1 receiver and automated contract tests. Do not label M2/M3 as integrated until their maintainers confirm the contract and a real service call is tested.

### Task 9 — Integrate M1 frontend routes, shared proxy/client, runtime and CI

**Files:**
- Create `frontend/src/features/m1/routes.ts` and feature entry/store as actually needed.
- Update `frontend/src/app/router.ts`, `frontend/src/shared/api/client.ts`, and `frontend/vite.config.ts` while preserving existing identity flows and headers.
- Add/update backend run/build handling in `scripts/start.ps1`, `scripts/test.ps1`, and `scripts/common.ps1` only if needed; add M1 service URL/DB configuration documentation without putting secrets in files.
- Update `.github/workflows/ci.yml` to migrate, build, and integration-test both services and run frontend unit/E2E checks with synthetic credentials.
- Update `README.md`, `docs/development.md`, `docs/validation.md`, and `.github` configuration only where necessary.

**RED/GREEN:** Before wiring, add router/client tests proving existing identity API calls still use 8080 and identity CSRF header remains unchanged, while M1 calls route to 8081 and attach only `X-M1-CSRF`. Add Playwright scenarios for login -> M1 search -> book -> own booking -> check-in/cancel and role-protected admin path, including narrow viewport/error/loading states. Run identity E2E unchanged.

**Acceptance:** Existing login framework behavior is preserved; local startup and CI both know about the independent service; no deploy job, cloud secret, or production routing is invented.

### Task 10 — Final security review, full verification and human handoff

**Files:**
- Update `docs/testing/m1-test-plan.md` with actual test run/results and known gaps.
- Update `docs/requirements/m1-baseline.md` traceability with actual acceptance status.
- Append an M1 section to the existing `docs/handover.md` without removing the local setup history.
- Update `docs/risks.md` if it exists; otherwise create `docs/risks/m1-register.md` and link it from the handoff.
- Record prompts/AI collaboration and decisions in `docs/ai-worklog/m1.md` (factual summary only; no fabricated verbatim transcript).

**Verification:** From the isolated worktree, run the repository-equivalent full checks: Maven `verify` against isolated PostgreSQL after migration/seed; `npm --prefix frontend run format:check`, `typecheck`, `test`, `build`, `test:e2e`; inspect `git diff --check`; inspect tracked/untracked status and ensure `.env`, `.local`, `.tools`, DB files, Playwright reports, and credentials are not included. Re-run focused tests after any repair. Record commands and actual counts/results; if the platform script is Windows-only, state that Mac-native equivalent was run and the Windows script itself was not executed.

**Human handoff:** Summarize delivered features, changed shared files and reviewers needed, test evidence, unresolved identity/email/M2/M3/SMTP/deployment dependencies, and exact next actions. Stop before commit/push/PR/deployment; ask user/team to review and accept.

## Review Focus

Reviewers should specifically probe these five likely blind spots:

1. **Identity isolation:** Are SESSION cookies strictly forwarded to identity, never logged/stored by M1, and do timeout/403/malformed responses fail closed without a booking write?
2. **Authorization scope:** Can a student or room-scoped administrator reach another user's booking or another room through guessed IDs, altered filters, or direct API calls, regardless of hidden UI elements?
3. **Reservation races:** Do booking and external occupancy writers use identical lock ordering and PostgreSQL integration tests to prove only one conflicting write commits, including interval edge adjacency?
4. **Time and retries:** Are UTC instants, Shanghai calendar/opening dates, DST assumptions, scheduler restarts, duplicate workers, and exact -15/+10/+15-minute boundaries tested with a controllable clock?
5. **External truthfulness and security:** Can stale M2/M3 versions overwrite new state, can cross-source credentials be reused, does CSRF bind to the session and enforce same-origin, and can email/UI claim “sent” without verified recipient plus SMTP acceptance?

## Plan Self-Review

- Every approved feature has an implementation/test task: rooms/seats/open hours (4), search/booking (5), cancellation/history/check-in (6), reminders/no-show/outbox (7), roles/statistics/occupancy (4, 8), route/runtime/CI and end-to-end path (9), process evidence and handoff (1, 10).
- Tasks are sequenced at interface boundaries. Admin/data foundations precede booking; lifecycle follows booking; scheduler and external occupancy reuse the same lifecycle/locking interfaces; app wiring follows feature routes; full security/verification is last.
- Each behavior task starts with a named failing test before implementation and includes an observable acceptance check.
- External services absent from the repository are described as dependencies; the plan never mistakes contract tests for cross-group integration or SMTP delivery.
- Shared/global edits and migration ownership are explicit, and human review remains required before any commit or external deployment.
