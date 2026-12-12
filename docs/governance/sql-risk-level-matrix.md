# SQL 影响等级判定口径

本文整理当前代码实际生效的影响等级规则，来源为 `RiskAssessor`、`RiskLevelConfig`、`RiskAssessmentService` 及三个调用入口。等级写入 `ApprovalMO.riskLevel`，同时生成 `impactScope` / `impactScopeText`，页面、台账预览和钉钉发布单上下文读取的是同一份结果。

## 1. 等级与判定公式

| 等级 | 中文标签（钉钉/台账） |
|---|---|
| `LOW` | 低 |
| `MEDIUM` | 中 |
| `HIGH` | 高 |
| `CRITICAL` | 极高 |

最终等级 = 三个维度分别评级后取最高值：

```
final = max(语句类型等级, 预检命中等级, 预估行数等级)
```

多语句取各语句的最高级；多库工单再跨库取最高级（行数按库累加，见第 5 节）。评估过程是纯函数，不连数据库。

## 2. 维度一：语句类型

每种语句由 SQL 解析器给出 `SplitQueryType`；一条语句可能有多个类型，取最大值。

### 2.1 显式映射（优先级最高）

| 等级 | 类型 |
|---|---|
| `CRITICAL` | `DROP_TABLE`、`DROP_CATALOG`、`DROP_SCHEMA`、`TRUNCATE_TABLE`、`DROP_USER`、`REVOKE` |
| `HIGH` | `GRANT`、`CREATE_USER`、`ALTER_USER`、`DROP_VIEW`、`DROP_INDEX`、`DROP_TRIGGER`、`DROP_COLUMN`、`ALTER_COLUMN` |
| `MEDIUM` | `ALTER_TABLE`、`ADD_INDEX`（CREATE INDEX）、`TRUNCATE_PARTITION`、`RENAME_TABLE`、`RENAME_CATALOG`、`RENAME_SCHEMA`、`RENAME_COLUMN`、`MERGE` |
| `LOW` | `SELECT`、`INSERT`、`CREATE_TABLE`、`CREATE_VIEW`、`METADATA`（DESC/SHOW 等元数据读取） |

`UPDATE` / `DELETE` 是条件映射：

| 条件 | 等级 |
|---|---|
| 命中“无 WHERE”规则（`rule_update_001` / `rule_delete_001`）且规则结果为 `FAILURE` | `CRITICAL` |
| 命中“多表 DML”规则（`rule_update_005` / `rule_delete_002`）且结果为 `FAILURE` | `MEDIUM` |
| 其他（默认认为带 WHERE、单表） | `LOW` |

注意：无 WHERE / 多表判定只认 `FAILURE`。如果环境把该规则配置成 `TICKET`，语句类型不会升级，只会走维度二得到 `MEDIUM`。

### 2.2 未显式映射的类型

按以下顺序兜底：

| 规则 | 等级 | 覆盖示例 |
|---|---|---|
| 固定 HIGH | `HIGH` | `ADMIN`（KILL）、`MAINTAIN_LOG`（PURGE BINARY LOGS）、`SYSTEM_SETTING_WRITE`、`SESSION_VARIABLE_RW`、`UNSAFE`、`UNKNOWN` |
| `DROP_` 前缀 | `HIGH` | `DROP_TABLESPACE`、`DROP_CONSTRAINT`、`DROP_PARTITION`、`DROP_SEQUENCE`、`DROP_TYPE`、`DROP_SYNONYM`、`DROP_PROG_OBJ`、`DROP_EVENT`、`DROP_JOB`、`DROP_RESOURCE_GROUP`、`DROP_ROLE`、`DROP_LIBRARY`、`DROP_REPLICATION`、`DROP_PUB_SUB`、`DROP_LOG`、`DROP_POLICY` |
| `ALTER_` / `RENAME_` 前缀 | `MEDIUM` | `ALTER_SCHEMA`、`ALTER_TABLESPACE`、`ALTER_INDEX`、`ALTER_VIEW`、`ALTER_SEQUENCE`、`ALTER_TYPE`、`ALTER_TRIGGER`、`ALTER_EVENT`、`ALTER_JOB`、`ALTER_ROLE`、`ALTER_POLICY` 等 |
| `CREATE_` 前缀 | `LOW` | `CREATE_SCHEMA`、`CREATE_TABLESPACE`、`CREATE_SEQUENCE`、`CREATE_TYPE`、`CREATE_SYNONYM`、`CREATE_PROG_OBJ`、`CREATE_TRIGGER`、`CREATE_EVENT`、`CREATE_JOB`、`CREATE_ROLE`、`CREATE_POLICY` 等 |
| 其余全部 | `MEDIUM` | `ADD_COLUMN`、`ADD_CONSTRAINT`、`ADD_PARTITION`、`COMMENT_*`、`ADMIN_TABLE`（ANALYZE/OPTIMIZE）、`ADMIN_*`、`TRUNCATE_COLUMN`、`CALL_PROG_OBJ`、`TRANSFER_PRIVILEGE`、`LOG_READ`、`SESSION_SETTING_WRITE`、`SWITCH_*`、`TRANSACTION`、`QUERY_LOCK`、`SESSION_LOCK`、`BLOCK`、`PROGRAM_CONTROL`、`DATA_IMPORT`/`DATA_EXPORT`、`PERFORMANCE`、`PRIVILEGE_READ` |

几个容易意外的点：

- `ALTER_TABLE` 只到 `MEDIUM`；真正危险的是被解析成 `ALTER_COLUMN`（MODIFY/CHANGE 改类型）或 `DROP_COLUMN`，两者是 `HIGH`。
- `TRUNCATE_PARTITION` 是 `MEDIUM`，`TRUNCATE_TABLE` 是 `CRITICAL`。
- `TRANSACTION`（`BEGIN`/`COMMIT`）本身落默认 `MEDIUM`，所以只要工单里出现显式事务，最终至少是 `MEDIUM`。
- `CREATE_ROLE` 走 `CREATE_` 前缀为 `LOW`；`DROP_ROLE` 为 `HIGH`。
- `METADATA` 读取显式为 `LOW`，不因“语句数量多”自动升级。

## 3. 维度二：预检命中

取所有安全规则结果中的最高档：

| 规则结果 | 等级 |
|---|---|
| `FAILURE` | `HIGH` |
| `TICKET` | `MEDIUM` |
| `SUGGEST` | `LOW` |
| `PASS` | `LOW` |

规则的具体档位由环境规则配置决定；维度二只负责把档位换算成等级，不看规则语义。维度一里的无 WHERE / 多表升级是额外的语义识别，只认上述四个固定规则 ID。

## 4. 维度三：预估影响行数

默认阈值（可通过环境参数 `sql_risk_level_config` 的 JSON 覆盖 `mediumRows` / `highRows` / `criticalRows`；缺失或非法回落默认值）：

| 预估行数 | 等级 |
|---|---|
| `null` 或 `≤ 0` | `LOW`（不升级） |
| `1 ~ 1,000` | `LOW` |
| `1,001 ~ 100,000` | `MEDIUM` |
| `100,001 ~ 1,000,000` | `HIGH` |
| `> 1,000,000` | `CRITICAL` |

边界是严格大于：`1000` 仍是 `LOW`，`1001` 才是 `MEDIUM`；`100000` 仍是 `MEDIUM`，`100001` 才是 `HIGH`。

行数不是每个场景都有：DDL 和不少 PG DML 估算结果为空，此时行数维度固定 `LOW`，等级只由语句类型和预检命中决定；不会因为“未知”而升级。

## 5. 聚合口径

| 场景 | 口径 |
|---|---|
| 单语句 | `max(类型, 命中, 行数)` |
| v2 工单（同库多语句） | 类型取所有语句最高，命中取所有规则最高，行数取整组合计，再取三者最高 |
| v2 工单（多库多组） | 各组的语句类型合并取最高、规则合并取最高，`estimatedRows` 跨组**累加**后参与行数维度；涉及表/库合并进 `impactScope` |
| v1 工单（`createSqlTicket`） | 创建时先写“临时等级”，行数传 `null`；DML 在 `PRE_INIT` 阶段用 EXPLAIN 预估行数回写最终等级（`DmlExplainPreInitHandler`） |
| 发布单 | 不重新评估 SQL，取来源工单 `riskLevel` 的最高级；`impactScope` 合并、行数累加 |

因此多库工单的行数维度可能因为累加而高于任一单库；而发布单只继承来源工单已经定好的等级。

**deferred 组不参与累加**（2026-12-12）：组内只要有语句因预检规模上限或 30 秒 EXPLAIN 总预算被记为 `deferred`，该组就不发布 `estimatedRows`（`rowsEstimated=false`），跨组累加时按“行数未知”跳过该组，不把部分和当作组总数。`deferred` 语句序号照常通过 `precheckDeferredStatements` 返回。

## 6. 等级的用途与边界

- 写入 `dm_approval.ticket_info` 的 `ApprovalMO.riskLevel` / `impactScope` / `impactScopeText`，随工单详情页展示。
- 台账预览（`/api/open/dbchange/ledger/preview`）返回中文标签（低/中/高/极高）；钉钉发布单审批上下文同样带该标签；公开链接聚合也取最高级。
- 当前代码**没有**按等级选择审批人或审批流：审批流仍由模板/审批模式决定，等级只做展示和外部透出。
- 等级不替代准入与预检：语句类型不被工单接受时在准入阶段直接拒绝，不会走到定级；影响等级只描述“已被接受的变更”的危险程度。

## 7. 维护注意

- 新增 `SplitQueryType` 时默认会落到 `MEDIUM`（除非命中前缀规则），新增危险类型应显式加入 `RiskAssessor.mapStatementType`，否则容易被低估。
- 无 WHERE / 多表语义依赖 `rule_update_001`、`rule_delete_001`、`rule_update_005`、`rule_delete_002` 这四个规则 ID 及 `FAILURE` 档位；规则重命名或改档会直接影响类型维度。
- 阈值参数是环境级配置，不同环境可以不同；排查“同一条 SQL 等级不同”时先看目标环境的 `sql_risk_level_config` 和规则档位。