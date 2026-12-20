# 将 Campus CI 的产物部署到单台华为云 ECS

适用于一台新装 Ubuntu 24.04 x86_64 的课程演示机。业务站点与数据库只监听回环地址。可选的公网状态页单独配置。2 核 4 GiB 的机器上运行三个 Java 21 服务、PostgreSQL 18 和 Nginx，每个服务的最大 Java 堆为 320 MiB。GitHub 负责编译和测试。小组需按实测内存余量控制并发和日志保留时间。

## 两条访问路径

- 演示者用本机管理员密钥执行 `ssh -N -o ExitOnForwardFailure=yes -L 127.0.0.1:9000:127.0.0.1:9000 用户名@公网IP`。用 `-i` 指定私钥路径。保持终端开启，访问 [应用](http://localhost:9000/app) 和 [版本](http://localhost:9000/revision.txt)。浏览器使用 `localhost`，以便 Origin 与 M1、M3 配置一致。公网 IP 不提供业务登录页。
- GitHub 托管执行机先与 ECS 建立只路由 `10.77.19.1/32` 的 WireGuard 通道，再用独立密钥经 SSH 发送发布包。公网 SSH 无需对整段云厂商地址开放。参阅 [GitHub 对执行机 IP 的说明](https://docs.github.com/en/actions/reference/runners/github-hosted-runners#ip-addresses) 和 [WireGuard 示例](https://docs.github.com/en/actions/how-tos/manage-runners/github-hosted-runners/connect-to-a-private-network/connect-with-wireguard)。
- 华为云新建专用安全组。TCP 22 限管理员当前公网 IP /32。启用 CI 隧道时，允许托管执行机到 UDP 51820，动态源地址时此 UDP 端口可接受任意 IPv4 来源。若本机启用 UFW，还需允许该 UDP 端口以及接口 `campus` 上来自 `10.77.19.2` 的 TCP 22。保留管理员原有可用连接，另开窗口核验后再收紧。不要同时关联放行范围更大的默认 Web 安全组。默认不开放 TCP 80、443、3389、5432、8080、8081、8083 或 9000。课堂可选的只读状态页单独启用 TCP 80 并限制来源，见文末。参考[华为云安全组规则](https://support.huaweicloud.com/usermanual-ecs/ecs_03_0603.html)。

## 服务器首次准备

1. 在华为云实例控制台或其他可信渠道执行 `ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub` 核对 SSH 主机指纹。确认 EIP、实例 ID 和镜像。管理员私钥留在个人电脑。核对 `cloud-init query instance_id`、`uname -m`、`df -h /` 和 `ss -lntup`，使用全新、专用且无冲突的环境。
2. 在这个分支的仓库根目录执行 `scp -r deploy/ecs 用户名@公网IP:~/campus-install`，上传前确认没有本地密钥或测试数据。只在首次准备时需要管理员操作。若本地生成过 target，请仅传输已跟踪的部署文件。Ubuntu 上执行以下命令。

```bash
cd ~/campus-install
sudo bash setup.sh
sudo systemctl status postgresql@18-main nginx --no-pager
```

脚本使用 [PostgreSQL 官方软件源](https://www.postgresql.org/download/linux/ubuntu/) 并校验签名密钥指纹。系统服务使用独立用户，站点配置在 `/etc/nginx/sites-enabled/campus`。首次创建随机密码和跨服务密钥，保存在 `/etc/campus`。仅迁移账号有结构权限。现有应用数据库不作为初始化对象。不导入本机数据，不将管理员密钥或数据库密码写入 GitHub。

3. 通过可信管理机生成两套独立凭证。下列示例在安装了 OpenSSH 和 WireGuard 工具的受信任 Linux 环境下执行。文件保存在仓库外，目录权限仅限本人。只将两个公钥通过管理连接传至服务器。

```bash
umask 077
mkdir -p ~/.campus-keys
cd ~/.campus-keys
ssh-keygen -t ed25519 -N '' -C campus-actions -f actions
wg genkey > runner.wg
wg pubkey < runner.wg > runner.wg.pub
scp actions.pub runner.wg.pub 用户名@公网IP:~/campus-install/
```

服务器上执行以下命令。输出只有服务端公钥和 SSH known_hosts 行。校园网段与现有业务冲突时，先统一调整两端的隧道地址。不要开启 IP 转发。

```bash
cd ~/campus-install
sudo bash wireguard.sh "$(cat runner.wg.pub)" actions.pub
sudo wg show campus
```

脚本管理专用的 `campus-deploy` 账号的授权文件，不要将其他人的密钥放在那里。发布密钥限制来源和固定命令，无普通 shell 或端口转发权限。部署进程可以更新业务程序和执行迁移，需像保护服务器凭据一样保护它。应用发布包不包含服务器控制脚本，修改接收程序、Nginx 或单元文件后由管理员复核并重新安装。

## GitHub 配置

仓库 Settings → Environments 新建 `campus-ecs`，限制为受保护的 `main` 分支，按团队需要配置审批。先检查仓库套餐是否支持环境密钥，见 [GitHub 环境限制](https://docs.github.com/en/actions/reference/workflows-and-actions/deployments-and-environments)。保护 main，要求 PR 评审和 `CI result`，重点核对工作流和部署脚本。

| 环境密钥 | 内容 |
| --- | --- |
| `ECS_IP` | ECS 的公网 IPv4 |
| `ECS_KNOWN_HOSTS` | 服务器脚本打印的整行值，开头为 `10.77.19.1 ssh-ed25519` |
| `ECS_SSH_KEY` | 单独创建的 actions 私钥全文，保留换行 |
| `ECS_WG_PRIVATE_KEY` | runner.wg 的单行内容 |
| `ECS_WG_PUBLIC_KEY` | ECS 的 WireGuard 公钥 |

密钥配置并检查完毕后，在 Settings → Secrets and variables → Actions → Variables 新增**仓库级**变量 `ECS_DEPLOY_ENABLED=true`。环境未准备好时留空。禁止在日志、PR、截图或聊天中展示私钥。更改工作流需要人工评审。先让 PR 运行检查，通过后合并到 main。已合并时，也可在 Actions → Campus CI → Run workflow 选 main。

## 验收顺序

1. PR 运行 [Campus CI](../.github/workflows/ci.yml)。检查 `ECS / package and database upgrade` 从同一次运行恢复三个 JAR 与统一前端，在一次性 PostgreSQL 中迁移、授权、重新执行迁移并检查原有账号仍存在。PR 跳过实际部署。
2. main 通过 `CI result` 后，若已开启开关，则执行 `CD / SSH to Huawei ECS`。任务检查 main 最新提交、SHA256 传输校验、服务器发布锁和 run id。相同运行重复提交只复核健康。再次手工发起新运行可以重新部署同一个提交。
3. 单机切换有短暂停机。停止服务、备份数据库并读取备份目录、应用迁移、执行受限授权，再切换 current 软链启动服务。首次仅使用项目已有 seed 生成 member 和停用账号。通过管理员连接执行 `sudo grep '^APP_DEMO_PASSWORD=' /etc/campus/deploy.env` 在自己的终端查看 member 密码，勿投屏或粘贴到聊天。该账号用于连通性检查。课堂账号在首次成功部署后按下方独立步骤创建。
4. 对照提交 SHA、Actions 摘要、`/revision.txt`、`/api/v1/system/version`、登录后的 `/api/v1/m3/version`。M1 校验实际会话并调用 `/me`，没有独立版本接口。确认登录与退出、M2 权限、通知摘要及内部 API 的拦截。课堂可演示一次小改动经 PR 进入 main 后版本变更，再用下列命令核对。

```bash
cat /srv/campus/current/release.json
sudo -u postgres psql campus -c 'select version,success from flyway_schema_history order by installed_rank desc limit 5'
sudo systemctl is-active campus@m1 campus@m2 campus@m3
sudo journalctl -u campus@m2 -n 50 --no-pager
free -h
df -h /srv/campus
```

## 首次部署后的可选演示数据

仅限专用新演示库，管理员在 ECS 的安装目录执行。脚本依赖 `python3-bcrypt`，默认安装脚本已包含。自动发布不运行这段初始化。请勿在已有用户和教室的环境下运行。

```bash
sudo python3 -B demo.py init
sudo python3 -B demo.py check
```

| 账号 | 用途 | 入口 |
| --- | --- | --- |
| `student` | 座位预约、整教室申请和报修 | `/app` |
| `roomadmin` | 仅维护已授权房间、座位并查看统计 | `/app/m1/admin/rooms`、`/app/m1/admin/statistics` |
| `m1admin` | 房间、座位和授权管理 | `/app/m1/admin/rooms` |
| `reviewer1`、`reviewer2` | 同一页面依次初审和终审 | `/app/m2/approval/tasks` |
| `dispatcher`、`technician`、`manager` | 派单、维修和物业管理 | `/app/m3` |

M1 用现有管理员引导配置及受保护的角色、房间接口创建 JA101、JA201、JA203、JB101、JB201、JB203。每天 07:00–22:00，每间 24 座。核对座位后才写入 M2 的容量和两级审批配置，以及 M3 的人员范围。未创建业务单据。用不同浏览器配置文件切换多人，避免复用登录态。

V021 把 `m3:access` 赋给迁移时已有的工作区角色，保留它们原有的报修访问。新增的身份角色 `ROOM_OPERATOR` 只有 `workspace:read`，不能再附加 `MEMBER`。M1 同名角色独立配置，限 `m1:rooms:manage`、`m1:seats:manage`、`m1:statistics:read` 三项。已分配上述六间教室，后续新增房间由全局管理员明确追加范围。该角色不能建房或管理角色。浏览器路由、菜单、铃铛和 M3 后端同时检查访问权限。

`init` 在 ECS 的 `/root/campus-install/demo-accounts.json` 临时生成 8 个独立随机密码。用受保护的管理连接把这一个文件保存到本机个人私密目录，核对 SHA256、文件权限和登录后移除服务器上的明文副本。不上传到 GitHub、Actions、群聊或共享网盘。`check` 依赖这份临时文件，移除后请从本机登录复核。重新执行 `init` 不会重置现有账号密码。丢失口令时按团队的账号恢复方式处理。

## 2026-12-19 单机验收

- 本机从应用提交 `ccd9e2a850065b717cf777a37b708dc4a11f527d` 构建，通过已核对主机指纹的 SSH 通道交付，在 Ubuntu 24.04 的 ECS 上使用 `campus-deploy` 运行同一接收程序。手动标号 1 和 2 只用于本次验证，不能当作 GitHub Actions 运行记录。发布包 SHA256 为 `a2292256667564da754a6d1f80d8ceacd70c2ecc30075c001f9a740369967d2d`。
- PostgreSQL 18.7 从空库执行 20 条迁移，第二次验证全部通过、执行 0 条。两次均生成备份并检查目录可读，未演练真实灾难恢复。三个服务、Nginx 和数据库均处于运行状态并已设开机启动。未重启整台 ECS。
- 从演示电脑经隧道逐一登录 7 个账号，核对两栋楼、144 座、6 组审批分配、三种维修人员各 6 间范围，以及各自可访问的 API。浏览器打开学生的座位预约、整室查询、我的申请、物业报修，初审的待办和派单人的报修页面，并完成退出。此次未提交实际预约、审批或维修单。
- 本次未推送代码、未启用 GitHub 环境密钥和 WireGuard。未来需要按前述步骤配置专用发布凭据与网络，经评审合并工作流，使用 main 真实运行验证从 CI 到 CD 的整条路径。演示时请区分手动触发的云端自动发布脚本与 GitHub 自动触发。

### 专用维护账号复验

- 手动发布 3 使用未提交的应用构建，`febacb6708173c56d0b36a27a766c7e982d7b290` 是本机内容摘要标识，不对应 Git 提交。发布包 SHA256 为 `ae2605b25c59a735c0f60c1f449f434dc22610e93f60105c67392c9ecc4d5c8a`。M1、M2 的 JAR 和 V001–V020 与上次发布一致。备份后只应用 V021。该环境后续发布须保留 V021 与对应授权检查。
- 云端通过 M1 管理接口授权。8 个演示账号登录通过，原 7 个账号报修访问保留。浏览器核对新账号只显示两个业务入口，选中 JA101 能加载座位，查询统计成功，其他 6 个深链接被拦截。复验学生和原管理员页面。未修改房间或业务单据。
- 当前私有课堂环境按用户要求单独调整过演示密码，登录凭据在演示者个人电脑，其他环境初始化仍随机生成。不要将共享演示密码用于公开环境。管理 SSH、数据库、系统探活凭据均未改动。

## 故障与复测

- CI 未通过、分支不符、开关未开或 main 已更新时不会发布。SSH 超时检查 UDP 路由、安全组和本机防火墙。主机指纹变化时先从控制台复核，不要跳过验证。
- 迁移或检查失败会尝试切回上一版应用，数据库不自动降级。保持迁移向后兼容。无上一版或旧应用无法通过健康检查时须人工处理。断电、进程强制终止或 SSH 断线后检查 current、服务、迁移记录和备份，必要时重新运行。不要直接 repair、清库或覆盖数据库。
- `/srv/campus/backups` 保留最近五份本机备份，不能替代异地备份。正式使用前应把备份复制到安全位置并在另一个数据库验证恢复。本方案保留项目的 SUBMISSION_SNAPSHOT 行为，未改变原有预约优先级限制。
- 本机复测运行 `python3 -B -m unittest discover -s deploy/ecs -v` 及 `actionlint .github/workflows/ci.yml`。Linux 上有额外文件锁用例。`verify.sh` 仅限 Actions 的一次性测试库。

## 可选的公网只读状态页

[课堂讲稿与历史 PR](testing/ecs-ci-cd-demo.md)列出点击顺序。此页为独立配置，不在应用发布包内。仅在已确认的演示网络启用，访问地址为 `http://<ECS 的 EIP>/`。同一出口的其他人也可能访问此页。HTTP 没有传输加密，只显示只读技术摘要，不要放登录表单、Cookie、用户数据或服务器凭据。需确认内容真实性时，结合已核验的 SSH 连接和发布记录。业务仍使用 [工作区隧道](http://localhost:9000/app)。

### 运行原理

- Nginx 仅允许配置的 IPv4 来源，校验 Host 和方法。80 端口只提供首页、CSS、JS 和 `/status.json`。它不会将公网请求转发到应用。云安全组如需单独设置，TCP 80 仅允许当前出口的 /32。应用与 PostgreSQL 仍只监听回环地址。
- `campus-proof.timer` 约每 20 秒执行一次 [snapshot.py](../deploy/ecs/proof/snapshot.py)，从本机只读探测两个健康端点、未登录的 M1 接口和版本，核对本次发布清单。PostgreSQL 通过本机 peer 认证，专用 `campus_status` 账号只获迁移表的五列读取权限。返回最近 200 条以内的迁移记录，不含 SQL 正文、操作账号和业务表数据。
- 页面用文本渲染记录并检查服务器响应时间。采集超过 65 秒未更新或请求出错时显示警告。浏览器刷新只读最近一次采集，不能触发发布、查询任意 SQL 或强制服务重启。
- 2026-12-20 通过公网 IP 在 Chromium 验证 5 项检查、V021、21 条记录展开收起及采集时间变化。额外核对非允许来源 403、业务路径 404、写请求 405。未改变安全组、原登录隧道、业务程序和迁移历史。

### 安装、换网络和关闭

只对这台专用 Ubuntu 演示机操作。第一次安装将 [proof 目录](../deploy/ecs/proof/)上传到管理员安装目录。执行前确认机器身份，只有在 80 端口没有其他站点占用时才启用。安装程序拒绝覆盖非本项目的现有账号。后续从宿舍换到教室时，先测试 IP 页。如果返回 403，当前 SSH 会话的外网出口可能已改变。确认目标 EIP 与新出口后，在 **ECS 管理员 SSH 终端**执行下列命令。

```bash
cd /root/campus-install/proof
EIP=$(curl -fsS --max-time 5 http://169.254.169.254/latest/meta-data/public-ipv4)
CLIENT=$(printf '%s' "$SSH_CONNECTION" | cut -d ' ' -f 1)
printf 'ECS=%s   browser network=%s\n' "$EIP" "$CLIENT"
# 确认是正确服务器且浏览器与 SSH 走同一网络后再执行
bash enable.sh "$EIP" "$CLIENT"
systemctl is-active campus-proof.timer
```

重新执行仅替换允许的来源，保留应用和业务数据。若浏览器和 SSH 出口不同，例如代理或校园网多出口，先确认实际来源。不要放宽至所有网络。超时还需核对安全组。若换网后无法及时处理，使用 SSH 终端和课前留存的截图，说明截图的采集时间。

结束展示后如需关闭公网状态页，先确认 `/etc/nginx/sites-enabled/campus-proof` 指向本项目的专用配置。下列命令不影响 9000 端口的业务入口。

```bash
if [ "$(readlink /etc/nginx/sites-enabled/campus-proof)" = /etc/nginx/sites-available/campus-proof ]; then
  unlink /etc/nginx/sites-enabled/campus-proof
  nginx -t && systemctl reload nginx
  systemctl disable --now campus-proof.timer
fi
```
