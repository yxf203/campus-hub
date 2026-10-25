# M2 两页本地验证报告

> 远程验证补记：实现提交68d5bb9已推送，PR #3已创建；GitHub push运行40185736965与PR运行40186340536均completed/success。本轮没有重复宣称重新跑本地测试，远程CI才是新增证据。后续文档提交的CI以其head为准。评审仍待真人完成，见 [Git交接](../m2-git-handoff.md)。下文未提交/未触发CI是此前本地验证时的事实。

日期：2026-10-25（Asia/Shanghai）。基线11488f0，分支feat/m2-classroom-application，未提交工作区。本报告描述AI在本机执行的验证，不替代人工验收、GitHub CI、生产部署或完整课程完成。

## 最新：用户委托的代理验收复核

2026-10-25 约02:21–02:29（Asia/Shanghai）实际重跑，**不是仅引用上轮结果**：

| 本轮检查 | 真实结果 | 证据 |
| --- | --- | --- |
| 完整后端 verify | 112通过，失败/错误/跳过均0；02:22:11 BUILD SUCCESS | 12份Surefire文本报告；M1 85、identity 8、M2 19 |
| 前端单元 | 32通过，8个测试文件 | 本轮Vitest输出 |
| 完整浏览器 | 26通过，0失败/跳过，53.3秒；M2为14项、既有登录/M1为12项 | frontend/playwright-report、测试源码 |
| 格式/类型/生产构建 | format:check、typecheck、build全部成功 | 本轮Prettier/vue-tsc/Vite输出 |
| 真实界面代理核查 | 桌面查询、移动申请/回执截图实际查看；查询/申请/回执390px无横向溢出 | test-results/m2-query-desktop.png、m2-application-mobile.png、m2-receipt-mobile.png等 |
| 数据/权限边界 | 测试分别使用campus_test、campus_e2e；无新生产行为或迁移改动 | 沿用本机受限角色；后端权限/事务/不写M1测试重跑 |

执行命令沿用下文“实际执行入口”中的test、四个前端检查及browser；本轮没有重新迁移或从空库初始化。浏览器固定使用隔离15173服务，不把开发库数据当测试夹具。

新增8项M2浏览器检查：未登录直达；选房/时间/人数30上限带入；空字符串/纯空白、0/-1/1.5/31及确认框阻止POST；同步重复点击只一个POST及同会话新标签回执；Tab/Space/Enter完成申请；手机申请与回执；缺少上下文/非法或不存在UUID；改变筛选清旧结果及不存在关键词空态。原6项继续执行，包含真实提交后主动丢响应恢复。

首轮26项中25通过、1失败：测试点击按钮后立即读取page.url，早于异步路由守卫完成，roomCode为空。修复为等待真实申请URL再断言参数；没有改产品行为、mock结果或放宽参数断言。完整26项重跑通过。

已填写 [代理验收矩阵](m2-acceptance.md)，新增 [材料索引](../m2-delivery-index.md)，同步README/AGENTS/需求/任务/ADR/风险/交接的当前事实。用户无需重复逐条操作，仍需真人接受结果、实际发送通知、评审及Git交付。此次不是人类签字、远程CI或全课程完成。

本轮查看截图采用已授权终端读取实际PNG：默认图片工具受本机bwrap限制，未使用生成图替代。常规apply_patch工具同样受限，使用显式授权后的已安装补丁执行入口完成文件修改；不改全局沙箱设置。

边界：未做新账号退出后自动保留回执查询参数、跨浏览器/屏幕阅读器/生产负载、完整乱序/分页组合或最终审批占用；下文未执行事项继续适用。首次18项结果保留在以下历史段落，不代表当前只有18项。

最终文件核查：25份当前入口/规则/交付文档均存在且非空，80个本地Markdown链接无缺失，检查范围内无尾随空白；OpenAPI五个操作、五个唯一operationId及24个内部引用可解析（结构检查，不冒称完整规范认证）。12份Surefire报告合计112，失败/错误/跳过均0；M2源码确有14个浏览器用例，5张实际截图存在。git diff --check及node --check scripts/m2-local.mjs通过；私有配置和原始报告仍由gitignore排除。文档检查脚本首轮转义错误，修正后实际重跑取得上述结果，不以首轮shell最终退出码误判为校验成功。

## 首轮实现验证结果（历史：代理复验前）

| 检查 | 实际结果 | 证据 |
| --- | --- | --- |
| V010追加迁移 | campus/campus_test/campus_e2e由V009升级成功 | Flyway输出；三库flyway_schema_history |
| 后端完整verify | **112项通过，0失败/错误/跳过**：M1 85 + identity 8 + M2 19 | 两个模块target/surefire-reports |
| 前端格式 | npm run format:check通过 | Prettier输出 |
| 类型/生产构建 | typecheck、build通过 | vue-tsc/Vite输出；frontend/dist |
| 前端单元测试 | **32项通过**（原22 + M2规则10） | Vitest输出 |
| 浏览器完整回归 | **18项通过，0跳过**（原12 + M2 6） | frontend/playwright-report；test-results |
| 视觉检查 | 实际查看M2移动查询截图；390px无横向溢出自动断言通过 | test-results/m2-query-mobile.png |
| 数据与权限 | 普通campus：0间教室、0政策、0申请；member仅新增M2三权限 | 只读数据库计数；没有编造真实资源/容量 |
| 开发/演示服务 | 5173开发环境、15173隔离验收环境可就绪 | 本地助手健康检查；仅监听127.0.0.1 |

最终后端verify于本地01:26左右通过；前端最终检查同轮通过；完整浏览器18项于01:19左右通过（随后仅格式化/文档及追加后端测试，M2生产行为未改）。Git检查/文档结构检查见本报告末尾补记。

## 实际执行入口

~~~bash
node .local/ubuntu-dev.mjs migrate
node .local/ubuntu-dev.mjs build
node .local/ubuntu-dev.mjs test
npm --prefix frontend run format:check
npm --prefix frontend run typecheck
npm --prefix frontend run build
npm --prefix frontend test
node scripts/m2-local.mjs browser --env-file .env --database campus_e2e --confirm-database campus_e2e --base-url http://127.0.0.1:15173
~~~

本机工具Java21.0.8、Node24.19.0、npm11.17.0、Maven3.9.11、PostgreSQL18.3。集成测试使用受限应用角色；仅夹具建立使用campus_migrator，不把服务账号升为超级用户。

## M2 后端19项覆盖

源码：backend/m2-approval/src/test/java/edu/campus/approval/M2IntegrationTest.java。

1. 真实资源/政策上限，恰等上限可用、超限不可用及onlyAvailable过滤。
2. 申请/事件持久化，初始PENDING_REVIEW/NOT_REQUESTED，本人ID/请求键读取；不新增M1占用，待审批不阻塞查询。
3. 同键同内容返回原记录；不同内容409；异键同人同室同时段拒绝。
4. 6并发同键仅一个201，其余200；同一申请、仅一条事件。
5. 权限删除立即403；停用账号立即401；/access允许空权限但不自动授予。
6. 未登录和缺CSRF拒绝。
7. 伪造申请人/状态、未知字段、整数以外输入、非法请求键、空白和超长拒绝。
8. 异部门资源不可列举/提交；他人和随机申请ID读取404。
9. 非整点、超过4小时、逆序/零长度、过去、跨日、非法分页拒绝。
10. 无政策、政策禁用和房间停用给明确原因。
11. 开放时间完整覆盖；查询后开放时段改变，提交再次校验。
12. 个人RESERVED冲突不取消；紧接结束的区间可用。
13. M2/M3 ACTIVE和无结束时间占用阻塞；RELEASED不阻塞。
14. runtime不能修改M1基表/共享视图、不能自授M2权限/改政策、不能读M1预约基表。
15. 故意缺必填audit request ID使事件INSERT失败，验证整个事务回滚，无申请和事件残留。
16. 公共/同部门分页与总数；异部门排除；特殊字符/SQL注入样式关键字按字面参数处理。
17. 同一时刻不同offset规范化幂等；他人请求键404。
18. CHECKED_IN阻塞；CANCELLED/CANCELLED_EXTERNAL/NO_SHOW/COMPLETED不阻塞。
19. 恰好当前时间不合法；未来4小时边界合法。

## 浏览器6项与真实性

- 真登录→查询真实隔离数据库→提交201→待审批/未占用回执→刷新仍读取同一记录。
- 未配置政策、超人数原因和仅可用条件下空态。
- 非法时段的本地反馈。
- **真实提交已成功**后，由Playwright故意丢弃网络响应；页面进入结果待确认，再用原key从真实后端恢复原applicationId。不是mock一条成功申请。
- 故意中断查询网络，页面显示错误而非假空闲，解除故障后可重试。
- 390px移动查询无横向溢出，保存实际截图。

合成资源由scripts/m2-local.mjs browser只在campus_e2e/campus_test建立，名称明确标识合成，30人只是测试政策，不是实际容量。M1历史/签到等原有部分浏览器测试使用既有mock响应；**18项全通过不等于所有测试都是全真跨模块**。M2成功提交/回执链路是真HTTP+数据库，两项网络故障是明确标记的故障注入。

## 真实发现的问题和修复

| 发现 | 原因 | 修复/边界 |
| --- | --- | --- |
| 前端typecheck失败 | pendingInput普通可变变量导致模板推断never | 改为ref；类型/构建重跑通过 |
| M2并发超时 | 身份映射嵌套查询在未绑定事务时占用多个连接，5连接池耗尽 | M2Access只读事务复用连接；不扩大池、不降低并发测试 |
| 原M1过去时间测试凌晨失败 | 明天08点减一天仍是今天未来08点 | 测试改成确实过去日期；M1生产代码未改 |
| 原M1 outbox测试重复执行失败 | 隔离库历史夹具超过默认50条单批，测试错误假设单次可处理到目标 | 测试按实际批次继续dispatch；不删除历史/放宽断言/改变业务批大小 |
| M2首轮5项浏览器超时 | select隐式label包含选项文本，精确标签定位失败 | 显式aria-label；完整18项重跑通过 |
| 辅助脚本首次语法错误/补丁过大 | 模板转义和工具参数大小问题 | 小范围apply_patch修复并node --check验证；未隐瞒为一次成功 |
| 本地restart首次端口占用 | SIGTERM后进程退出非瞬时 | 等原项目进程退出后重启成功，未乱杀其他进程 |

M1两处测试修正已列团队通知，建议独立审阅；不把它们混同M2业务修改。

## 未执行/不能声称完成

- 未触发GitHub CI、未commit/push/PR、未收到组员审阅；CI只做本地配置接线。
- 本轮验证为V009→V010升级及后续重复迁移检查，未重新从完全空库重建V001–V010；CI配置包含全量新建但未远程执行。
- 未做生产负载/安全审计、跨浏览器矩阵、浏览器所有请求乱序/分页组合、账号重登录保留恢复目的地全流程；实现使用取消/失效旧查询，不把未跑组合写成已通过。
- 未做数据库断网故障注入；HTTP断网和事件失败事务回滚分别有明确测试，不混称数据库高可用验证。
- 同键幂等/6并发已测；未做持续高负载、多实例压测或真实生产网络故障。
- 未实现/测试最终审批→M1原子不抢占→释放/维修补偿。这是后续模块集成，当前请求只到待审批。
- 截图和原始trace/report留在Git忽略路径；trace可能含合成会话信息，不直接公开上传。

人工验收：[m2-acceptance.md](m2-acceptance.md)。后续操作：[交付指南](../m2-implementation-guide.md)。

## 最终补记

- 三个本机库再次执行Flyway：10个迁移校验通过，均停留V010，无待应用迁移；已应用历史未改。
- 最终12份Surefire文本报告逐一复核：合计112项，失败/错误/跳过均0。
- M2契约5个操作、24处内部引用解析通过；这是结构检查，不冒称完整规范认证。
- 11份交付入口文档32个本地链接检查通过，无缺失目标；git diff --check、node --check scripts/m2-local.mjs通过。
- 已实际查看移动查询及桌面回执截图，页面内容完整；未把截图当成人工组员验收。
- git check-ignore确认.env、.local、.tools、frontend/test-results和playwright-report被忽略。Git依然有待人审阅的已修改/新增文件，未提交或推送。
