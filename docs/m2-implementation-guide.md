# M2 两页交付与下一步操作

> 最新交付：代码已推送feat/m2-classroom-application并创建PR #3；实现提交68d5bb9的push/PR CI通过，评审仍待真人完成。队友可从该远程分支继续，命令见 [Git交接](m2-git-handoff.md)。下方未提交/需本人接受等描述属于此前阶段，当前用户已明确接受并授权推进。

更新：2026-10-25。基线提交 11488f0；分支 feat/m2-classroom-application。本轮是用户明确授权后的本地实现，不代表已合并 main、其他组员已评审或课程整体已完成。

## 1. 你现在到哪里了

你的两页已经具备完整前后端闭环：真实教室查询 → 选择房间和时段 → 填写申请 → 服务端再次校验 → 持久化待审批申请和事件 → 显示本人回执 → 刷新仍可查。支持固定提交标识的并发防重复和网络异常恢复。

- 教室查询：/app/m2/classrooms。
- 申请与回执：/app/m2/apply。回执链接带 applicationId；结果未知时链接带 requestKey。它们不是授权凭证，后端仍检查登录用户。
- 后端：现有 identity/B 组服务 8080 的 /api/v1/m2；M1 仍 8081；没有新增业务服务端口。
- 本次不会自动开发列表、完整详情、审批待办/处理、撤回、过期调度或最终占用接口。
- 提交只生成 PENDING_REVIEW + NOT_REQUESTED，不占用、不取消个人预约。AVAILABLE 是查询快照，不代表申请将被批准。

## 2. 先在哪里打开

**服务器终端**是你当前进入 campus-hub 的 Ubuntu 终端，用来运行命令。**浏览器**通常是你自己电脑上的浏览器。服务器的 127.0.0.1 不是你电脑的 127.0.0.1，需要你已有的 SSH/VS Code 端口转发。

本轮开发服务已在服务器 8080/8081/5173 启动；隔离验收环境在 18080/18081/15173 启动。只监听回环地址，不向公网开放。

- 看自己的开发库：在 VS Code「端口」转发服务器 5173，浏览器打开本机对应地址，登录后点顶栏“整教室申请”。member 仅新增了 M2 查询/申请/本人读取权限，没有提升 M1 管理员。
- 马上演示完整流程：转发服务器 **15173**，打开该端口页面。它连接 campus_e2e，包含明确命名为“M2 合成浏览器测试教室”的资源和测试政策，非真实校园数据。账号 member，密码仍从服务器私有 .env 的 APP_DEMO_PASSWORD 读取，不发群。
- 普通开发库 campus 只读核对为 **0 间教室、0 条 M2 政策**。因此 5173 查询为空是数据尚未配置，不是使用假接口。没有把测试教室塞进开发库，也没有编造真实容量。后续 M1 维护者通过其已有房间管理功能录入真实教室及开放时段，再由 M2 负责人核实并配置申请上限。

若用独立 SSH，在你自己电脑的终端执行（占位参数替换成你实际连接信息）：

~~~bash
ssh -N -L 5173:127.0.0.1:5173 -L 15173:127.0.0.1:15173 你的服务器登录用户@服务器地址
~~~

已有 VS Code 转发时不用重复执行 SSH。浏览器正常访问，不需要把服务器所有端口都开放到公网。

## 3. 现在按这个顺序做

1. 阅读已填写的 [代理验收记录](testing/m2-acceptance.md) 和 [材料索引](m2-delivery-index.md)。AI已代操作查询/表单/重复提交/刷新与新标签/键盘/手机，并重跑112/32/26项；不要求你逐条再点一次。本人接受交付和同伴评审仍须真实发生。
2. 如果要课堂演示，再转发15173，搜索E2E-M2，选未来开放时段提交并刷新回执。测试历史可能重复，换未来日期/时段，不清库；这不是必须重做的验收作业。
3. 阅读 [团队同步包](m2-team-sync.md)，实际发送给M2同伴、M1及公共维护者；记录真实发送/反馈。AI没有代发或代批。
4. 查看git status与所有改动（含未跟踪文件）；协调V010编号、共享字段/权限和公共接线。人审后选择文件提交功能分支，PR到main，远程CI及非作者评审通过后合并，不直接推main。
5. 将共用申请模型/接口交给列表、详情、审批同伴。审批必须先接不抢占原子占用能力，不能用旧ACTIVE取消个人预约的接口凑通。PR正文和完整交接路径见材料索引。

## 4. Ubuntu 重启与复验

以下在**服务器项目根目录**执行。本机 .local/ubuntu-dev.mjs 是已有且被 Git 忽略的个人助手，其他同学克隆后不会自动拥有；通用环境仍按 README/docs/development.md 安装。

~~~bash
# 后端源码改动后：先构建；仅有前端改动由 Vite 热更新
node .local/ubuntu-dev.mjs build
node .local/ubuntu-dev.mjs stop
# 旧进程退出需要短暂时间；若提示 EADDRINUSE，确认原进程退出后重试 start，不乱杀进程
node .local/ubuntu-dev.mjs start

# 已有三个本机库的追加迁移；不清库
node .local/ubuntu-dev.mjs migrate

# 后端真实数据库测试（campus_test）
node .local/ubuntu-dev.mjs test

# 前端
npm --prefix frontend run format:check
npm --prefix frontend run typecheck
npm --prefix frontend run build
npm --prefix frontend test

# 独立浏览器环境：若已在运行，不要重复 start-e2e
node .local/ubuntu-dev.mjs start-e2e
node scripts/m2-local.mjs browser --env-file .env --database campus_e2e --confirm-database campus_e2e --base-url http://127.0.0.1:15173

# 不需要演示时，停隔离环境（保留数据）
node .local/ubuntu-dev.mjs stop-e2e
~~~

浏览器脚本每次在 campus_e2e 创建独立命名的合成房间和政策，沿真实身份/HTTP/数据库链路测试。直接 npm run test:e2e 未传 M2_E2E_ROOM 会明确跳过 M2 测试，**不能据此宣称 M2 E2E 已通过**。CI 已接入受保护的 browser 入口，远程工作流本轮未触发。

## 5. 开发账号和真实政策怎么配

脚本 scripts/m2-local.mjs 只接受显式 loopback DB_URL、迁移凭据和 --confirm-database；不会把迁移权限交给运行服务。默认不加载 .env，只有 --env-file .env 才读取且不打印。不要把密码放进命令行或群消息。

~~~bash
# 本机已执行过，重复不会覆盖；仅 M2 三项权限
node scripts/m2-local.mjs grant --env-file .env --confirm-database campus --username member --assigned-by local-developer-request
~~~

真实房间政策使用 policy 子命令，必须由人提供 room-code、max-attendees、source、verified-by；具体数字不能从剩余座位倒推或随便填。以下是参数说明，不是可直接执行的真实授权：

~~~text
node scripts/m2-local.mjs policy --env-file .env --confirm-database campus --room-code <已有真实房间编码> --max-attendees <经核实正整数> --source <核实依据> --verified-by <实际维护人>
~~~

只新增政策，不静默覆盖已有政策；修改已有值由受控数据库维护流程处理并留痕。本轮没有完整管理 UI，申请资格/政策维护责任仍须真实组员认领。

## 6. 交接必须知道的技术点

- V010 新增 4 张 M2 表和 3 个共享只读视图；已应用到本机 campus/campus_test/campus_e2e，不再直接改写已应用迁移。版本冲突由数据库维护者协调，不让队友随意改文件名继续跑已有库。
- campus_identity 仅对 M2 申请/事件 SELECT+INSERT，对权限/政策/共享视图 SELECT；没有 M1 基表读写、M2 自行授权或 DDL 权限。后续审批更新状态需要另行追加最小权限迁移。
- M2 API 使用 applicationId；数据库列名 id。request_key/request_hash 不对外暴露；显示编号为 M2- + 大写 UUID。
- 本轮事件只有 SUBMITTED，唯一(application_id,event_type)。将来允许重复审批动作时需设计 event_key/版本并追加迁移，不能直接套用当前唯一约束。
- 共享范围目前为公共教室/本人部门教室；若学院实际采用指定房间范围，需由团队确认扩展，不默认放开所有部门。
- 测试发现并修复两个原 M1 **测试**问题：凌晨“过去时间”计算，以及重复运行后 outbox 历史夹具超过单批上限。M1 生产源码和契约不改；修正应单独让 M1 维护者审阅。

完整实测记录：[验证报告](testing/m2-verification.md)。课程材料入口：[需求](requirements/m2-classroom-baseline.md)、[任务依赖](requirements/m2-task-breakdown.md)、[设计决策](decisions/003-m2-minimal-m1-coordination.md)、[风险](risks/m2-register.md)、[AI 留痕](ai-worklog/m2.md)。
