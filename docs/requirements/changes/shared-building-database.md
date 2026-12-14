# 单校区楼宇与教室编号 · 共享数据库说明

2026-12-13 · [V017](../../../database/migrations/V017__shared_room_buildings.sql) · 适用于 M1、M2、M3 和维护数据库的同学。

## 建房与展示

建房表单先从楼宇字典选楼，再输入房号（如 `101`）。由建房服务校验房号，提交楼宇字段和完整编号。用户看到“智华楼 · JB101”，所有模块仍用 `JB101` 关联房间。JA101 和 JB101 可以同时存在。请保留房号前导零。

| 对象 | 字段与约定 |
| --- | --- |
| `campus_building` | `building_code` 两位大写字母主键，`building_name` 唯一非空展示名。初始值 JA 对应 A教学楼，JB 对应智华楼。 |
| `m1_room` | 追加可空的 `building_code` 外键。原有 `room_code` 仍为完整唯一编号，原名称、部门、启用状态和引用均保留。 |
| `v_m1_m2_room` | 保留原四列，末尾追加 `building_code` 与 `building_name`。左连接保留未归楼的记录。 |

**过渡期**仅为严格符合 JA 或 JB 加纯数字的历史记录回填。旧建房客户端省略楼宇时，数据库触发器对相同格式兼容写入。显式楼宇与标准编号不符会被拒绝。非标准旧编号允许空归属，由房间管理方核对后补录。M1 的显式选楼、M3 的楼宇选择仍需对应页面接入，数据库兼容不能代替表单校验。

## 各模块读取

- M1 管理房间。M2 通过已有只读视图按 `building_code` 等值过滤，并继续检查房间权限、政策与开放时间。M3 可读取同一字典，房间管理权限不变。各模块均不要通过截取编号推断楼宇。
- 历史申请按原编号和名称快照展示，若当前楼宇存在，可同时显示当前楼名。搜索完整编号中的 `101` 可跨楼命中，两者用途不同。
- 字典仅给 `campus_m1`、`campus_identity` 和已存在的 `campus_m3` 读权限。若 M3 账号后建，由迁移账号执行 `GRANT SELECT ON campus_building TO campus_m3;`。未向 M2 开放 M1 基表写权限。

核验时可用应用账号执行以下查询。第二条用于核对需人工补录的旧房间。

```sql
SELECT room_code, building_code, building_name FROM v_m1_m2_room
WHERE building_code = 'JA' ORDER BY room_code;
SELECT room_code, name FROM v_m1_m2_room WHERE building_code IS NULL;
```

## 升级

先核对主线 V016 为 `m3_repair_increment`。按项目 README 的 Flyway 流程迁移后再启动新版应用。若旧环境已应用另一份 V016，请保留原库、在新库验证并协调迁移，不要改历史或清库。本次只追加迁移，不改旧脚本。V018 是 M2 自己的报修事件进度，其他模块无需访问。
