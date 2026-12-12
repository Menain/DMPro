# 生产表结构存档（数据审计）

## 目标

对进入 PRE↔PROD 库映射（`dm_db_pair`，`status = ENABLED`）的生产库，每周巡检后把**生产侧库表结构**长期存档，用于事后数据审计：回看某个时点生产表有哪些列、类型、索引、主键、字符集与注释，判断数据在当时的语义与约束。

存档是**巡检的副产物**，不是独立任务：

- 巡检本身会在 POC/PRE 对比时抓取生产侧每个表的结构（`ONLY_PROD` 表为生成 CREATE 文本、`MISMATCH` 检查为指纹对比），存档直接复用这些已抓取的 `RdbTable`，不额外向生产数据源发起第二轮元数据 RPC。
- 每周日 22:00 自动巡检结束后落一个存档批次；手动巡检（`runNow`）同样落批次，便于按需补采。
- 巡检报告（差异项）与存档（完整结构）是两件事：前者只存有差异的表，后者存生产侧**所有被巡检到的表**。

## 触发与顺序

```
SchemaPatrolScheduler（周日 22:00 窗口，每 15 分钟 tick）
  → SchemaPatrolServiceImpl.executeRun
      → 逐 pair 巡检（patrolPair），顺带收集生产侧 RdbTable
      → 更新巡检 run 状态（DONE / PARTIAL / CANCELLED）
      → SchemaArchiveService.archivePatrolRun（同步写入存档）
```

- 巡检状态先落库，再写存档；存档失败只记日志，**不会**把已完成的巡检改成失败。
- 存档按 `patrol_run_id` 唯一：同一轮巡检至多一个存档批次（`uk_archive_run_patrol`），重复写入被数据库拒绝并按“已存档”跳过。
- 存档批次行先以 `RUNNING` 写入，完成后更新为 `DONE / PARTIAL / FAILED / CANCELLED`；进程中途退出留下的 `RUNNING` 批次在服务启动时标记为 `FAILED`。
- 巡检被用户停止（`CANCELLED`）时，已采集到的生产结构仍然存档，批次状态记为 `CANCELLED`。

## 存储结构

| 表 | 说明 |
|----|------|
| `dm_gov_schema_archive_run` | 存档批次：巡检 run id、快照日期、触发方式、状态、配对数、归档表数、未完成原因 |
| `dm_gov_schema_archive_item` | 每个（批次, 库映射, 生产表）一行：结构 JSON、归档 DDL、结构指纹、采集状态 |

`dm_gov_schema_archive_item` 关键列：

- `capture_status`：`CAPTURED` / `FAILED`。生产表读取失败时保留 `FAILED` 行并记录 `capture_error`，让审计记录明确显示缺口，而不是悄悄少一行。
- `structure_json`：`SchemaFingerprintUtils.canonicalJson` 生成的规范化结构（表名、字符集、列、主键、唯一键、索引、外键、引擎与注释）。
- `ddl_sql`：`SchemaAlignSqlBuilder.buildOnlyProd`（MySQL 族）或 `SchemaAlignSqlBuilderPg.buildOnlyProd`（PostgreSQL 族，带映射的 `prod_schema_name`）生成的 `CREATE TABLE` 文本；其他方言或无法安全生成时为空（如分区表、数组修饰符无法还原的旧快照），但 JSON 仍然保存。
- `fingerprint`：与巡检同一套 SHA-256 指纹，可直接比对两个存档批次的同一张表是否发生变化。

  注意（2026-12-06）：指纹算法自此版本起按列名排序、且不再包含列的物理位置（纯列顺序变化不算结构变化）。因此**跨越该版本的两次存档不能直接比指纹**——升级前最后一个批次与升级后第一个批次会对每张表都显示“变化”。新旧批次之间请用 `structure_json` 人工核对；同一版本内的批次之间指纹可比。
- `snapshot_date`：存档批次日期（按天），审计查询的主索引。

## 保留策略

存档**不参与巡检 run 的保留清理**。`govSchemaPatrolKeepRuns`（默认 30 轮）只删除 `dm_gov_schema_patrol_*` 的巡检明细；存档批次与表结构行默认永久保留，这是“以后审计”的依据。

若后续需要控制存量，应单独设计按年份/季度的归档策略，不能沿用巡检的 30 轮清理。

## 查询入口

控制台「表结构巡检」页新增「生产结构存档」页签（接口）：

| 接口 | 用途 |
|------|------|
| `POST /api/entry/govSchemaArchive/runs` | 存档批次分页列表，按快照日期倒序 |
| `POST /api/entry/govSchemaArchive/tables` | 某批次的表结构分页（可选按库映射过滤），只返回摘要列 |
| `POST /api/entry/govSchemaArchive/detail` | 单表详情：归档 DDL + 结构 JSON |

权限：三者均要求 `DM_QUERY_CONSOLE`，与巡检报告一致；存档只读，控制台不提供写入或删除。

## 配置

| 配置键 | 默认值 | 说明 |
|--------|--------|------|
| `govSchemaArchiveEnabled` | `true` | 关闭后巡检不再写存档；已写入的历史存档不受影响，可随时重新开启 |

## 查询与审计口径

- “某张生产表在 2026-W49 的结构”：按 `snapshot_date` 区间 + `pair_id`/`table_name` 查 `dm_gov_schema_archive_item`。
- “这张表某一周是否发生过结构变化”：比较相邻两个批次的 `fingerprint`。
- 备份与恢复、误变更追溯等场景，以存档的结构为当时的表定义基线；数据本身仍以备份/回滚方案为准。

## 已知边界

- 存档只覆盖巡检实际走到的表：受 `govSchemaPatrolTableLimit`、`govSchemaPatrolBudgetMinutes` 与用户停止影响时，批次状态为 `PARTIAL`/`CANCELLED`，未覆盖的表不在该批次内，原因记录在批次 `error`。
- 视图、触发器、存储过程、分区定义不在巡检指纹范围内，因此也不在存档范围内；存档聚焦表结构本身。
- 结构 JSON 与 DDL 可能较大，表结构分页接口只返回摘要，详情按行加载。
