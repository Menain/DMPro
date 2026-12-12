# 表结构巡检：旧表忽略与自动清理

## 背景

两类旧表会留在库中：

- gh-ost 在 cut-over 时把原表原子重命名为 `_<原表名>_<yyyyMMddHHmmss>_del`，默认不自动删除；
- 业务变更废弃表时，按团队规范重命名为 `<原表名>_<yyyyMMddHHmmss>_del`。

它们都不是业务 schema 的一部分；如果参与表结构巡检，会持续产生 `ONLY_PRE` / `ONLY_PROD` 差异，干扰真实的漂移结果，并长期占用磁盘。

业务废弃表的 `{原表名}_{yyyyMMddHHmmss}_del` 命名已写入《数据库管理规范》9.7.3，是公司唯一的表废弃方式。

## 行为

### 巡检忽略

- 每次巡检读取两侧表清单后，先剔除符合 `_<table>_<14 位时间戳>_del` 或 `<table>_<14 位时间戳>_del`、且时间戳可解析的表名，再计算 `ONLY_PRE`、`ONLY_PROD`、`MISMATCH`。
- 只看名称格式，不读取 gh-ost 任务记录；时间戳必须是合法的 `yyyyMMddHHmmss`。
- 手工巡检和自动巡检都会忽略，不会产生差异项，也不会触发对齐 SQL 归档。

### 自动清理

- 仅在**每周日 22:00 的自动巡检**（`AUTO`）中执行；手工巡检只忽略、不删除。
- 对 PRE 与 PROD 两侧都检查，只处理 MySQL 数据源。
- 删除条件：表名匹配上述任一格式，且名称中的 cut-over/重命名时间**严格早于当前时间 30 天**（正好 30 天不删）。
- 删除通过诊断会话执行 `DROP TABLE`，按表独立捕获异常：单表失败只记录日志，不影响该 pair 其他表，也不中断巡检。
- 重复扫描到同一张表时，如果已被其他 pair 删除，按 `already-absent` 记录，不视为失败。
- 自动清理目前只覆盖 MySQL 数据源；其他类型的废弃表按同一命名保留，需在保留期后人工处理。

### 日志

统一输出到 `patrol-logger`，包含运次、pair、PRE/PROD 侧、数据源、库、表名、cut-over 时间与动作：

```text
[SchemaPatrol] ghost-old-table cleanup: run=..., pair=..., side=..., dsId=..., db=..., table=..., cutOverAt=..., retentionDays=30, action=start
[SchemaPatrol] ghost-old-table cleanup: ... action=dropped
[SchemaPatrol] ghost-old-table cleanup: ... action=already-absent
[SchemaPatrol] ghost-old-table cleanup: ... action=drop-failed, error=...
```

`DROP TABLE` 本身仍会进入平台的 SQL 执行审计（`dm_exec_sql_audit`）。

## 示例

表 `_atomicity_docparsing_test_20261117130711_del`（gh-ost）或 `t_order_20261117130711_del`（业务废弃重命名）的 cut-over/重命名时间都是 2026-11-17 13:07:11：

- 2026-12-06：仍在 30 天保留期内，只从巡检差异中忽略，不删除；
- 2026-12-17 13:07:12 起：下一次周日自动巡检执行删除，并留下 `action=dropped` 日志。

## 安全边界

- 只删除名称匹配且时间戳合法的表；不以该格式命名的普通业务表不受影响。
- 非 MySQL 数据源不执行自动清理。
- 清理只发生在自动巡检，手工巡检保持只读。
- 保留期固定为 30 天，不提供按环境覆盖；如需调整需修改 `GhostOldTableCleanupService.RETENTION_DAYS`。

## 验证

```bash
cd backend && ./gradlew :cgdm-console:test \
  --tests "com.clougence.clouddm.console.web.component.patrol.GhostOldTableNamesTest" \
  --tests "com.clougence.clouddm.console.web.component.governance.impl.SchemaPatrolServiceImplTest"
```

部署：重新构建 `cgdm-console` 并重启，无数据库迁移。