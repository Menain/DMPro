# 工单预检性能优化（2026-12）

## 1. 问题

大量 INSERT、批量数据修复类 SQL 提交工单后，预检耗时很长。常见误判是“INSERT 也会逐条 EXPLAIN”。

实际结论（以当前 MySQL 实现为准）：

- 字面量 `INSERT` / `REPLACE`（`VALUES (...),(...)`、`SET`、`ON DUPLICATE KEY UPDATE`）的插入行数来自 behavior 分析（`MyBehaviorParserVisitor.insertRows`），`SqlRowEstimator` 直接本地估算，**不连库、不 EXPLAIN**；纯 INSERT 组也不会进入 DML_BATCH 路由评估（路由只收 UPDATE/DELETE）。
- `INSERT ... SELECT`、以及 relations 里取不到 `insertRows` 的写入，会重写为 `EXPLAIN FORMAT=TRADITIONAL` 真正连库执行。
- 预检慢的主因是同一份 SQL 被多轮全量解析（split、执行单元 parse、安全规则、变更目标表分析、行数估计），以及**每条需要 EXPLAIN 的语句都新建一个数据库 session**；`/check` 按钮与提交后台任务各跑一次完整预检。
- 发布单创建本身不做预检：只做 hash 与 gate 快照，不解析、不 EXPLAIN。

## 2. 本次实施

### 2.1 EXPLAIN session 复用

`SqlRowEstimator.estimate` 的整个分组遍历共用一个 EXPLAIN session（`ExplainSession`，首次需要时懒创建，`estimate` 结束时 `rollback + close`）。

- 单条语句超时（5s）后，session 视为污染：立即关闭并置空，下一条语句重新创建，避免超时查询拖垮后续语句。
- 普通 EXPLAIN 返回数据库错误（语法/列不存在）不关闭 session，继续复用。
- 审批 pre-init 的 `DmlExplainPreInitHandler` 原本就是整组复用 session，本次让提交预检与其一致。

### 2.2 预检估算规模上限与降级

提交预检的行数估计遍历新增两个上限，复用管理员已有配置：

| 配置 | 默认 | 作用 |
|---|---|---|
| `approvalDmlExplainMaxStatements` | 100 | 一次预检最多进入估算遍历的 DML 语句数 |
| `approvalDmlExplainMaxStatementMegaByte` | 1 MB | 单条语句体积上限（1 ~ 20 MB） |

超过上限的语句：

- 不解析、不 EXPLAIN、不计入 `estimatedRows`；
- 在预检结果中以 `precheckDeferredStatements`（1-based 语句序号）返回，工单创建页与详情页分别展示“超出估算上限、未做 EXPLAIN 可执行性与行数校验”的提示；
- DML_BATCH 路由对 deferred 语句直接跳过（不探测表），保持直接执行链，避免“未估计 → 逐条远程 probe”把省下的时间又花回去。

结构校验不受影响：split、语句类型/纯度、安全规则、变更目标表分析仍对全量 SQL 执行。

同时补上一个既有缺口：`precheckSkippedStatements`（依赖本工单先建表/新增列而跳过 EXPLAIN 的语句）此前只存在于 `/check` 响应，未写入持久化的 `precheck_result`；本次与 `precheckDeferredStatements` 一并持久化，详情页提示才真正可见。

两类“未校验”的语义区分：

- `precheckSkippedStatements`：依赖本工单先创建的表或新增列，EXPLAIN 结果不可信，跳过；
- `precheckDeferredStatements`：超出本次预检的语句数/体积上限，完全未校验。

## 3. 预检跳过判定覆盖审计（2026-12）

### 3.1 ALTER 类语句的类型分布（MySQL split 类型）

| 语句形态 | split 类型集合 | 预检里的处理 |
|---|---|---|
| `ALTER TABLE t ADD [COLUMN] c ...` | ALTER_TABLE + ADD_COLUMN | `trackAddedColumns`：c 进入 rescue 集合 |
| `ALTER TABLE t ADD (c1 ..., c2 ...)` | ALTER_TABLE + ADD_COLUMN | 本次修复：括号列表逐项解析 |
| `ALTER TABLE t ADD KEY/INDEX/UNIQUE/CONSTRAINT ...` | ALTER_TABLE + ADD_INDEX / ADD_CONSTRAINT | 关键字过滤，不当作新增列 |
| `ALTER TABLE t ALTER/MODIFY [COLUMN] c ...` | ALTER_TABLE + ALTER_COLUMN | 无新增列，忽略 |
| `ALTER TABLE t CHANGE [COLUMN] old new ...` | ALTER_TABLE + ALTER_COLUMN（改名时 + RENAME_COLUMN） | old 出集合、new 入集合 |
| `ALTER TABLE t DROP [COLUMN] c` | ALTER_TABLE + DROP_COLUMN | c 移出 rescue 集合 |
| `ALTER TABLE t RENAME COLUMN c TO d` | ALTER_TABLE + RENAME_COLUMN | c 出集合、d 入集合 |
| `ALTER TABLE t RENAME [TO\|AS] b` | ALTER_TABLE + RENAME_TABLE | 本次修复：created/added 窗口整体迁移到 b |
| `RENAME TABLE a TO b[, ...]` | RENAME_TABLE | 本次修复：按 relation 的 RENAME 对迁移窗口 |
| `CREATE INDEX` / `DROP INDEX` | ADD_INDEX / DROP_INDEX | 不影响新增列窗口 |
| `CREATE VIEW` / `ALTER VIEW` | CREATE_VIEW / ALTER_VIEW | 暂不跟踪（见 §3.3） |

所有 `ALTER TABLE` 形态都带 ALTER_TABLE，因此按类型分支不会漏掉任何 ALTER 语句；此前的漏判都发生在**语句内部的名字提取**，不在类型分类。

### 3.2 本轮修复

1. **RENAME 迁移窗口**：以前 `RENAME TABLE a TO b` 只删除旧名（未登记新名），`ALTER TABLE a RENAME TO b` 连旧名都没删（behavior 关系只有 Table + ALTER，没有 RENAME 对）。结果：改名后写入新名的 DML 会 EXPLAIN 失败（表不存在），而旧名仍被当作“新建表”放行。现在两种写法都把 createdTables / addedColumns 从旧名迁移到新名。
2. **带引号的关键字列名**：`ADD COLUMN \`key\` INT` 以前会被 NON_COLUMN_KEYWORDS 过滤掉，后续引用该列的 DML 会被判定为 unknown column。现在关键字过滤只作用于**未加引号**的裸词。
3. **括号形式的 ADD 列**：`ADD [COLUMN] (c1 INT, c2 INT, ...)` 以前完全提取不到（第一个 token 是括号）。现在按顶层逗号拆分、识别嵌套括号和引号，`INDEX (...)` 等非列项仍被过滤。
4. **读源表也参与 column rescue**：`INSERT INTO other SELECT note FROM altered_table` 中 altered_table 是 READ target，不在 subject 上。以前 unknown column 只按 subject 匹配，读源表新增列会被误判 FAIL；现在 subject 与 target 两侧都检查。

### 3.3 仍然存在、按 fail-closed 保留的边界

- **混合写/读**：一条语句同时写“工单新建表”和已有表（或从工单新建表读），不满足“所有写目标都是新建表”，仍会 EXPLAIN；若 EXPLAIN 报新建表不存在，会 FAIL。选择保守失败而不是整条跳过，避免把已有表部分的真实错误一起放过。
- **工单内 CREATE VIEW 后写入该视图**：视图类型不在 created 集合内，仍会 EXPLAIN 失败；视图是否可更新本身也需执行期判断。
- **同 leaf 名跨 schema**：addedColumns 以表 leaf 名做键，同一工单里不同 schema 的同名表理论上可能互相 rescue；当前按 pair/库分组的预检场景中极少见。
- **单条 ALTER 内的顺序**：所有 ADD 先收集、再统一处理 DROP/CHANGE，`DROP c, ADD c` 这类同语句重定义会被记为“最终没有 c”。影响有限：rescue 只针对当前 schema 还不存在的列。
- **`DROP COLUMN IF EXISTS`（MariaDB）/ `CREATE OR REPLACE TABLE`（MariaDB）**：语法未精确覆盖，MySQL 8 不支持这两个写法，当前不支持。
- **存在性探测按 leaf 名在当前库查询**：`CREATE TABLE otherdb.t` 时若当前库已有同名 `t`，会被误判为已存在而不登记（漏跳过）。

## 4. 第二轮优化（2026-12-12）

第二轮按“先低风险、后架构”的顺序继续压缩预检成本。核心结论：上一轮之后，剩余成本的大头不是 EXPLAIN 本身，而是**每条语句一次 parser-parameter 远端会话**、**多轮全量解析**和**重复远程探测**。

### 4.1 parser 参数短 TTL 缓存

`DmDsConfigServiceImpl.fetchSqlParserParameters` 每次调用都会向 sidecar 新建一个数据库 session 读取参数（`MetaRService.getSqlParserParameters`），并附带 3 次 console 库查询。split / rules / behavior / 行数估计每个分析入口都会调用它，行数估计还按语句调用。

- 新增 60 秒 TTL 缓存，key = `dsId + levels`（levels 排序后拼接），最多 512 条，过期惰性清理。
- `SqlParserParameters` 为不可变 record，可安全共享。参数是会话/服务端事实（版本、sql_mode 等），60 秒滞后可接受；数据源配置变更最迟一个 TTL 后生效。
- 200 条 INSERT 的组从约 200 次远端建连降为 1 次（空 levels 与带 levels 各一条缓存）。

### 4.2 `@` 门禁改为词法预筛

`sqlContent.indexOf('@')` 会被字符串里的邮箱地址命中，导致含邮箱字面量的批量 INSERT 每次都走 `expandGroup`（全量 lex + 3 次 DB 查询 + 1 次远端参数会话），且 `/check` 与 `runPrecheck` 各走一次。

- 新增 `GovSqlExpandService.mayCarrySessionVariable`：只在**字符串字面量/注释之外**出现 `@` 时返回 true；`--` 仅在后跟空白/EOL 时按注释处理（避免 `1--2` 误判）。
- `expandGroup` 自身与 `check` / `checkForced` / `runPrecheck` / 提交与修订路径统一改用该预筛；邮箱字面量不再触发任何展开工作。
- 不支持 session expansion 的方言（PG、Oracle 等）：PG 的 `@>`、`@@`、`@?` 是合法操作符，仍会通过词法门禁。此类方言的“不支持展开”结论按 dsId 缓存 10 分钟（插件能力，随升级/重启变化），后续调用只解析 pair，不再读取 ds 配置与 parser 参数。

### 4.3 执行单元 `supports` / `parse` 去重

- `runPrecheck` 原来最多调用 `supports(dsId)` 2 次（每次重读 ds 身份与配置）、`parse(dsId, sql)` 2 次（有 segment plan 时再全量 split 一遍只为查 TRANSACTION 单元）。
- 现在每组只调用一次 `supports` + 一次 `parse`，解析结果复用于 TRANSACTION 校验和 `executionModelVersion`。

### 4.4 复用 split 结果与 behavior 分析结果

- `SqlRowEstimator` 新增 `estimateScripts(List<SplitScript>, ..., Map<Integer, QueryRequest> requestCache)`：预检把已经 split 的 `scripts` 直接传入，省掉 estimator 内部的全量 split。
- 变更目标表分析（`collectTargetTables`）与行数估计共用同一个 `AnalysisQueryOptions`；前者把每条语句的 `QueryRequest` 放入缓存，estimator 直接复用，不再对每条 DML 重复做一次 behavior 解析。
- 既有的 `estimate(String...)` 保留，内部 split 后委托到新方法。

### 4.5 远程探测去重与预算

- `CREATE TABLE` 的存在性探测改为**懒探测**：只在后续 DML 真正写入该表时探测，并按表 memo 化。纯 DDL 脚本（大量 CREATE）不再逐表探测；同一张表被多条 DML 写入也只探测一次。探测仍 fail-closed（异常按“已存在”处理，保留正常校验）。
- ghost 路由：同一张表的多条 ALTER 只调用一次 `probeForRoute`。
- DML batch：同一 `(schema, table)` 的多条 UPDATE/DELETE 只调用一次 `probeForKey`。
- 行数估计新增**组级 EXPLAIN 总预算 30 秒**：超出后剩余需要原生 EXPLAIN 的语句记为 `deferred`（复用现有“未校验”提示）；字面量 INSERT 的本地估算不受预算影响。
- EXPLAIN session 创建失败后，本组不再逐条重试建连。

### 4.6 deferred 时的估算语义修正

有 `deferred` 语句时，组级 `estimatedRows` 只是部分和。为避免风险评级把它当作完整影响面（低估风险），此时**不再写 `estimatedRows`**，并令 `rowsEstimated=false`；`deferred` 语句列表仍正常返回。DML batch 路由的逐语句判断不受影响（它本来就会跳过 deferred）。

### 4.7 方言覆盖说明

- 上述 Console 层优化（parser 参数缓存、split/behavior 复用、探测 memo、预算、deferred 语义）与方言无关，PostgreSQL 同样生效。
- PG 的字面量 INSERT **本来就有本地行数估算**：`PgBehaviorParserVisitor.visitInsertstmt` 会设置 `insertRows`（多行 `VALUES` 按元组数计），`PgExplainPlanSpi.analyze` 直接使用，不连库。本轮新增 `PgBehaviorInsertRowsTest` 固定该行为（多行/单行/列清单/DEFAULT VALUES/ON CONFLICT/INSERT...SELECT）。
- PG 真正走原生 EXPLAIN 的是 UPDATE/DELETE；ghost 路由仍是 MySQL-only（PG 不进入该分支）。
- DML batch 路由对 PG 仅在 ≥ 15 时启用。

### 4.8 本轮未做（后续可选）

- `/check` 结果缓存或 check-token 复用：前端“检查→提交”目前仍跑两遍完整预检；需要服务端按 `(uid, ticketType, pairId, dsId, sqlHash, 规则/配置版本)` 缓存并处理 schema 变更兜底。
- `/check` 异步化 + 多组有界并行：现在同步 HTTP、组间串行。
- 引擎层合并解析轮次：给 `SplitAnalysisSpi` 增加“对已有 SplitScript 做 behavior/rules 分析”的入口，把剩余的多轮全量 split 压到 1 次。
- `INSERT ... SELECT` 的 EXPLAIN 策略：可配置为不 EXPLAIN（行数未知、按 LOW 评级），代价是失去“语句不可执行”的提前阻断。
- 发布单执行链的 `planJson` 缓存（此前性能方案中的 P1-3）。

## 5. 测试

- 新增 `SqlRowEstimatorEstimateLimitTest`：语句数上限、单条体积上限、上限禁用、空脚本。
- `SqlRowEstimatorAddedColumnTest` 新增：括号 ADD 列表、带引号关键字列名、RENAME 目标解析、RENAME 窗口迁移、读源表 column rescue。
- 受影响的既有用例全部通过：`SqlRowEstimator*`（4 个测试类）、`DmlBatchRoutePrecheckTest`、`GovTicketPrecheckSignalTest`、`GovTicketV2SubmitModeTest`、`GovTicketV2ResubmitExternalTest`、`GovTicketV2ReturnReviseTest`、`GhostRoutePrecheckTest`、`DingBridgeFlowTriggerTest`、`SqlExecutionFlowIntegrationTest`、`ResubmitOutboundResetTest`。
- 第二轮新增：
  - `GovSqlExpandServiceGateTest`：邮箱/注释/反引号内的 `@` 不触发展开，声明与变量引用仍触发，`1--2` 不按注释处理。
  - `GovSqlExpandServiceSupportCacheTest`：不支持展开的方言第二次调用不再解析 ds 配置（能力缓存生效）。
  - `SqlRowEstimatorNewTableSkipTest` 新增：存在性 memo 为“已存在”时不跳过 DML，为“不存在”时跳过（懒探测路径）。
  - `PgBehaviorInsertRowsTest`（sql-postgres）：固定 PG 字面量 INSERT 的本地行数估算行为。
  - 测试桩统一改为新的 `estimateScripts(...)` 签名（`service.govticket.*`、`component.governance.*`、`component.bridge.*`、`SqlExecutionFlowIntegrationTest`、`ResubmitOutboundResetTest`、`component.dsconfig.*` 全部通过）。
- 前端：`GovTicketV2Create.vue`、`ticketDetail.vue` eslint 通过；`ticketDetail.spec.js` 新增逻辑无关联失败，仅剩 3 个既有失败（`canReturnRelease`、`TicketProgress`、`DbPairPage`）。

## 6. 上线注意

- 接口契约不变；预检结果 JSON 继续向后兼容。唯一语义变化：出现 `deferred` 时 `rowsEstimated=false` 且不再给出部分和 `estimatedRows`，风险评级按“行数未知”处理。
- parser 参数缓存 TTL 60 秒：修改数据源的服务端会话参数后，预检最迟 60 秒后使用新值；缓存只影响解析参数，不影响任何执行链。
- 组级 EXPLAIN 总预算 30 秒：超长 UPDATE/DELETE 组可能提前出现 `deferred` 提示，这是预期行为；需要更完整的逐条估算时，可调整语句数/体积上限或后续把预算做成配置项。
- 探测结果只在单次预检内 memo，不跨请求缓存；并发修改 schema 时不引入新的缓存一致性问题。
- 纯字面量 INSERT 的预检仍会逐条做 behavior 分析（用于行数估计与风险评级），属于解析成本；若仍有性能要求，下一步做“引擎层合并解析轮次”或对纯 `VALUES` INSERT 做词法行数统计。
