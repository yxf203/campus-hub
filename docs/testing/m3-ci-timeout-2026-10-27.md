# M3 PR检查安装超时 · 2026-10-27

## 真实现象与证据

- PR：[#4](https://github.com/yxf203/campus-hub/pull/4)，提交`a442b4e9b89910ad367e92a52f3fa39d4b4e4638`。
- 用户提供的[M3检查](https://github.com/yxf203/campus-hub/actions/runs/40338662358/job/121626993899)结论为`cancelled`，不是测试断言失败。
- 日志中M3后端28项、真实M1进程1项、前端29项全部通过；格式检查、原入口和M3入口构建也已通过。
- 阻塞命令为`npx playwright install --with-deps chromium`。APT读取`/etc/apt/apt-mirrors.txt`后，多次尝试`http://azure.archive.ubuntu.com/ubuntu`；日志出现`Ign`，后续停滞。北京时间10月26日22:21至10月27日04:21约6小时后被取消，浏览器测试尚未执行。
- 同一提交的[另一次M3检查](https://github.com/yxf203/campus-hub/actions/runs/40337708222/job/121623642533)及[原项目检查](https://github.com/yxf203/campus-hub/actions/runs/40338662331/job/121626993670)成功，说明不能把这次安装超时写成业务测试失败。仅凭日志无法确定镜像服务、网络路由或代理中哪一环导致停滞。

## 修复范围与做法

只修改M3工作流及新增CI辅助脚本，不改业务源码、依赖版本、数据库迁移或原项目工作流。

1. 将浏览器/系统依赖安装从`Frontend checks`拆成单独步骤，方便定位。
2. `scripts/m3/prepare_ci_apt.py`仅在GitHub Actions Linux临时runner运行：处理实际使用的`apt-mirrors.txt`，将含Azure源的镜像列表直接选为Ubuntu官方HTTPS源；同时兼容传统`.list`及deb822 `.sources`中的直接Azure地址。保留发行版、组件、GPG签名配置和无关第三方源。
3. APT网络请求超时30秒、重试2次，包锁等待60秒；Playwright下载连接超时60秒。系统依赖仍完整安装，没有跳过测试或关闭签名/TLS验证。
4. 浏览器安装步骤最多10分钟、E2E步骤最多5分钟、整个M3作业最多30分钟，避免再次默认等待6小时。

Playwright官方说明：[`--with-deps`会同时安装浏览器和操作系统依赖](https://playwright.dev/docs/browsers)。本次保留该行为，修复的是软件源选择、等待上限和日志分步。

## 本轮实际验证

- `python3 -B -m unittest discover -s scripts/m3 -p 'test_*.py' -v`：3项通过。覆盖真实GitHub镜像列表、直接源/签名保留、第三方源保留及重复执行。
- 工作流Prettier/YAML语法检查、`git diff --check`：通过。
- `node scripts/m3/browser-test.mjs`：真实identity/M1/M3/PostgreSQL和三角色浏览器流程1项通过，日志`.local/m3/browser-test-ci-fix.log`。
- 当前机器为macOS，没有在本机执行Linux的APT安装；源处理测试只写临时目录。修复后的GitHub运行仍待成员本人提交/推送触发，不声称新检查已通过。

## 成员本人上传

```sh
cd /Users/louis/code/campus-hub
git add .github/workflows/m3.yml \
  scripts/m3/prepare_ci_apt.py scripts/m3/test_prepare_ci_apt.py \
  docs/testing/m3-ci-timeout-2026-10-27.md \
  docs/testing/m3-test-plan.md docs/handover.md
git diff --cached --check
git commit -m "fix(ci): bound M3 browser installation and use Ubuntu HTTPS mirror"
git push
```

这会更新原PR #4并重新触发检查，无需新建PR。仅重跑旧提交仍会使用旧工作流，不能代替上传此次修复。若后续仍失败，按新的独立安装步骤日志继续定位，不直接修改业务代码或跳过检查。
