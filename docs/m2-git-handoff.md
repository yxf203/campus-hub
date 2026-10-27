# M2 Git 交付更新 · 2026-10-27

## main 整合与迁移重编号 · 2026-10-27（当前）

用户本轮授权完成同步main、冲突处理、重编号、提交及更新PR流程。基线main=b938b34，唯一文字冲突为本文件追加段落，M2/M3两边历史均已保留。M3保留V010，M2原V010–V013顺延V011–V014，四份SQL的Git blob逐一比较完全相同。旧库不repair、不清空、不修改迁移历史；操作与映射见[迁移重编号交接](migration-renumbering-20261027.md)。下方“重号尚未解决”是此前状态。

本轮新隔离集群55434验证空库V001–V014成功、main V010→V014成功、validate成功和重复migrate零新增；全reactor后端142项、独立M3后端28+真实M1 1项、前端单元43项通过，原入口与M3入口类型/构建通过。浏览器首轮服务连接55434而SQL断言仍连55432，导致5项失败；已给测试/种子补显式DatabasePort并向Playwright透传，修正后32项浏览器完整复验通过。远程Checks以当前PR最新提交为准，不把首轮失败隐去。

已暂停本机5173/8080/8081以便构建，旧55432集群与所有手动数据原样保留，未将旧库自动切到新编号。新验证数据不含真实校园信息；本轮不自动搬迁旧业务数据或把合成测试库当共享开发库。

PR #3原有azige1于2026-10-25批准旧提交25b42d5；本轮审批/通知及迁移调整未有相应的新人工审阅。技术冲突修复后仍需同学检查最新diff并评审，不代批准，不自动发送评审请求。最新远端提交/检查与是否合并以本轮回复和GitHub实际状态为准。


CI #21（运行40462719909，提交1cc6c54）后端失败原因已定位为审批测试账号使用unused密码占位，与共用campus_test的原身份安全测试冲突。已改真实随机BCrypt成本12夹具并对旧同名夹具更新；保持安全断言不变。共库本地全后端142/前端单元36通过，修复推送后的完整远程结果以GitHub最新head为准，不沿用旧绿色记录。

用户本轮明确授权将当前M2审批/公共通知等成果提交并推送到feat/m2-classroom-application；没有授权直接合并main。沿用既有PR #3（base=main），推送同一分支会更新该PR，不重复创建。PR由人评审，不代批准、不请求新评审人或发送组员消息。

## 本轮范围与验证

- M2两级审批、本人列表/详情/一级通过前撤回、超时与公开M1占用集成；公共D站内通知、铃铛/红点；V011/V012/V013及显式开发种子/测试脚本。
- M1业务源码/表结构未修改；共享首页文件位于features/m1中，但其改动是用户此前明确授权的公共导航整理，已在本地验证。
- 已执行本地后端142、前端单元36、浏览器32项及三项变异验证；详情见testing/m2-notifications-verification.md。它们是本功能分支验证，不是最新main集成通过，也不是本轮远程CI结果。
- .env/.local/.tools、真实数据库数据及本地账号密码不进入Git。种子只提交生成随机凭据的方法和源码，不包含本机凭据。

## 先前的迁移阻塞（已由本轮重编号解决，保留历史）

本轮git fetch发现origin/main已由11488f0更新到b938b34，合入M3的PR #4。main包含V010__create_m3_maintenance.sql，M2分支已有已应用的V010__create_m2_classroom_application.sql。两份不同迁移使用同一个全局版本号，简单合并会使Flyway失败，即使Git没有提示该文件冲突也不能忽略。

必须由数据库维护者与M2/M3共同确定统一迁移顺序及已有数据库兼容方案，再在独立环境验证。不要直接改已应用脚本或对现有数据库使用repair/清库来掩盖问题。另需人工解决docs/handover.md等可能出现的文字冲突，保留双方交接。当前不自动合并main、不自行丢弃队友变更。

## PR与合并操作说明

1. 打开 https://github.com/yxf203/campus-hub/pull/3 ，确认base为main、head为feat/m2-classroom-application。当前已有PR，因此不需要重新点New pull request；继续向同一分支推送会自动更新Files changed。
2. 查看Files changed和Checks，优先处理上述V010编号/数据库兼容问题及main集成冲突；然后重新运行迁移、后端和前端检查。只认PR最新head的检查结果，不能拿旧提交的绿色检查代替。
3. 请实际同学评审M2流程、公共D/共享布局与迁移影响。相关意见处理完后，在Conversation底部选择Create a merge commit，再点Merge pull request及Confirm merge。当前存在阻塞，不应执行这一步。
4. 确认GitHub已合并后，本机工作区干净再执行git switch main和git pull --ff-only origin main。先保留功能分支，不强推或删除别人的分支；若本机有改动，先妥善保存，不能用reset --hard丢弃。

如果未来为新功能另提PR：仓库Pull requests → New pull request，base选main、compare选自己的功能分支，写明行为、验证、迁移影响与遗留项，再Create pull request；尚有阻塞时使用草稿PR。

下面2026-10-25记录是上一阶段历史，不代表最新main或本轮CI状态。

---

# M2 Git 交付状态 · 2026-10-25

## 已真实完成

- 用户已基于代理验收结果明确授权提交、推送及推进合并。
- 实现提交：68d5bb996b68da347a59db87b956c5d3805b2cc7（58个文件）。
- 已推送远程分支：origin/feat/m2-classroom-application。
- 已创建PR #3，base=main、head=feat/m2-classroom-application。地址：https://github.com/yxf203/campus-hub/pull/3 。
- 上述实现提交的远程CI实际通过：push运行40185736965、pull_request运行40186340536均completed/success。后续文档提交会触发新的检查，须以PR当前head的实际结果为准，不沿用旧SHA冒称通过。
- 已向ownership.md中记录的M1维护者@azige1发起正式GitHub评审请求；GitHub返回requested_reviewers包含该账号。未发送微信群消息，没有代任何组员批准。
- 当前main仍为M1基线11488f0176f0573d46f7a16e25a466a860cb0595。该提交是M2实现提交的祖先，未改写历史、强推、删除分支或修改远程数据库。

## 尚未合并main的原因

截至本次检查，PR reviews为空；没有非作者评审。AGENTS.md要求PR由人评审，docs/collaboration.md要求同组非作者及公共变更受影响方参与。用户接受技术验收不等于这些人已批准。main未配置分支保护不代表可绕过项目书面规则。

请实际评审人检查V010编号/共享视图/受限权限、公共路由和CI、M1两处纯测试修正；按实际分工补相应确认。无需用户再次执行整套技术验收。本轮不自动合并、不创建虚假审批、不扩大令牌权限或改分支保护。

## 队友现在就可以接着做

确认自己的未提交修改已妥善保留，再执行：

~~~bash
git fetch origin
git switch --no-track -c feat/m2-followup origin/feat/m2-classroom-application
~~~

这是新建队友自己的分支，不直接修改main或原M2分支。安装与启动看 [操作指南](m2-implementation-guide.md)；数据及权限配置不能靠拉取Git自动复制。复用applicationId/m2_application，列表/审批继续追加；不要改已应用V010或调用会取消个人预约的旧ACTIVE入口。

## 评审通过后

重新确认PR当前提交CI通过、无未解决意见/冲突、相关维护者确认迁移和公共影响，再按授权合并。建议保留merge commit及功能分支，便于M1/M2历史追踪，不使用force push。代码回退与数据库回退分开处理，不删除共享库或改已应用迁移。

历史文件中“未提交/未推送/未触发远程CI”均对应之前的阶段。当前Git状态以本文、PR和真实远程分支为准。
