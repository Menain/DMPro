# SQL 执行日志覆盖排查（2026-12-03）

> 目标：确认所有实际执行的 SQL（工单、控制台、OpenAPI）都在日志中留下 **SQL 内容** 与 **执行结果**；查询类 SQL 不记录结果集内容，只记录成功/失败与返回总条数。

## 1. 统一审计链路

所有走 `QueryRequest` 的 SQL 执行共用一条审计链：

| 阶段 | 写入点 | 内容 |
|---|---|---|
| 执行前 | `AuditService.prepareAudit`（console） | `dm_exec_sql_audit` 插入行：`exec_sql`（执行文本）、`original_sql`（被改写时的原文）、`sql_fingerprint`、uid/dsId/requester/sessionId、status=PENDING |
| 开始 | sidecar `SessionAgent.doQuery` → `beginForQuery` | `SQL_START`：回填 sessionId/clientIp，status=RUNNING；`sql-audit` logger 输出 `[START] ... sql: <完整 SQL>` |
| 结束 | sidecar `SidecarSqlNotifyServiceImpl.finishForQuery` | `SQL_END`：status（SUCCESS/FAILURE/WAIT_CONFIRM）、affectLine、message；`completeByQueryId` 只更新 PENDING/RUNNING 的行，因此**首个终态事件生效，后续重复事件不会二次落库/重复打日志**；`sql-audit` logger 输出 `[<status>] affectLine: N, sql: <完整 SQL>, message: ...` |

`sql-audit` logger 在 `boot-console` / `boot-sidecar` / `boot-alone` 的 `logback.xml` 中独立配置文件输出。

结论：**只要调用过 `prepareAudit` 且 sidecar 收到终态事件，SQL 文本与结果就同时存在于 DB 审计表和 `sql-audit` 日志中**。

## 2. 执行通道覆盖矩阵

| 通道 | 入口 | prepareAudit | 结果记录 |
|---|---|---|---|
| 控制台 SQL 编辑器（含脚本多语句） | `ConsoleQueryService`（WebSocket 主链路） | ✅ 每个 QueryRequest | 成功/失败；查询返回总行数（本次修复） |
| OpenAPI `syncQuery` / MCP 查询 | `QueryApi` → `ConsoleQueryApi` → `ConsoleQueryService` | ✅ 同上 | 同上 |
| 数据编辑器 查询/新增/修改/删除 | `DsDataEditorServiceImpl`（3 处执行点） | ✅ | DML 记录影响行数；查询记录返回行数 |
| 表编辑器 / 表操作（建表、清空、截断等） | `DsTableEditorServiceImpl`、`ActionServiceImpl` | ✅ | DDL/DML 影响行数、失败信息 |
| 会话管理（列表/杀会话）、锁分析、运维诊断 | `SessionManageServiceImpl` / `LockAnalysisServiceImpl` / `OpsDiagnosticExecutor` → `DiagSession` | ✅ `DiagSession.execute` 每条语句先建审计行 | 同上（诊断查询记录返回行数） |
| DML 分批执行（B7） | `DmlBatchAsyncTask` → `DiagSession.execute` | ✅ 每个分片语句 | 每批 UPDATE/DELETE 影响行数、lag 探针查询行数 |
| 工单/发布 EXPLAIN 预检、行数预估 | `DmlExplainPreInitHandler`、`SqlRowEstimator` | ✅ | EXPLAIN 查询结果行数、失败信息 |
| 工单执行 v1（整包 SQL） | `AutoExecServiceImpl.create` 打包时逐条 prepare；worker `AutoExecJob` | ✅ | `SQL_END` 影响行数/失败信息 |
| 工单/发布执行 v2（执行单元） | `SqlUnitJobAdapter.prepare` 每次派发逐条 prepare；worker `SqlUnitJob` | ✅ | 同上；查询返回行数（本次修复） |
| 发布单执行（含 OpenAPI/钉钉触发） | 最终落到 v2 执行单元链路 | ✅ | 同上 |

所有 console 侧 `QueryRequest` 创建点（共 9 个业务入口）均已逐一核对，无遗漏的 `submitQueries` 执行入口；sidecar 侧只有 `AutoExecJob`、`SqlUnitJob`、`SessionRServiceProvider` 三处提交查询，均在上表范围内。

## 3. 本次修复

### 3.1 查询类 SQL 记录返回总条数

原实现只处理 `Phase` / `Message` / `ResultCount` 事件：SELECT 的成功终态固定写 `affect_line = 0`，`ResultSet` / `ResultSetRows` 事件被忽略，查询返回行数从未落审计。

改动：

- `SessionAgent.watchAudit`：把 `ResultSet`、`ResultSetRows` 事件转交 `SidecarSqlNotifyServiceImpl`。
- `SidecarSqlNotifyServiceImpl`：
  - 新增 `queryFetchCounts`（queryId → 累计行数），`ResultSet` / `ResultSetRows` 只取 `fetchCount` 最大值，**不落库、不写日志、不保存结果内容**；
  - `Phase After`（普通模式）与终态 `Message Info`（分页静默模式）取缓存行数作为 `affect_line` 后清除；
  - `Message Error` / `ResultCount` 清理缓存，避免串 queryId。

效果：`SELECT` 成功时审计为 `[SUCCESS] affectLine: <返回总行数>`；失败仍为 `[FAILURE] ... message: <错误>`；结果集内容不进入日志。

### 3.2 执行中的进度提示不再提前完成审计

`AbstractDsSession.waitReceiveMessage` 每 3 秒会向结果流发一条 `Waiting for receive result (...)` 的 `Info` 消息。审计监听器把任何 `Info` 当作成功终态，导致**执行超过约 300ms 的 SQL 被提前记为 SUCCESS（affectLine=0），后续失败也无法回写**。

改动：该进度消息改为 `receiveMessage(..., false)`（`notify=false`），仅用于前端提示，不触发审计终态。`MaxCompute` 的 LogViewURL 消息原本已采用同一约定。

## 4. 被拒绝、未执行的 SQL（只进 `sql-audit` 日志）

`prepareAudit` 位于 `ConsoleQueryService` 的鉴权与规则校验之后，因此**没有权限或在前置校验阶段被拒绝的 SQL 不会写入 `dm_exec_sql_audit`**，SQL 审计页面也看不到。

覆盖范围：控制台 SQL 编辑器和 OpenAPI `syncQuery` 共用 `ConsoleQueryService.offerQueryRequest`，两类入口走同一套拒绝逻辑：

| 拒绝阶段 | 典型原因 |
|---|---|
| 角色权限 | 缺少 `DM_QUERY_CONSOLE` |
| 会话 / 连接 | sessionId 为空、worker 断线且事务会话无法恢复 |
| 请求前置 | SQL 超过 2MB、会话配额耗尽、查询队列满 |
| 解析 | SQL 语法错误、分析失败 |
| 数据源权限 | 没有数据源 `DM_DAUTH_QUERY` 授权 |
| 治理拦截 | 受治理预发库上的 DDL（提示走工单） |
| 语句类型 | 环境只读时提交非只读语句、`use` / `set search_path` / 事务控制 |
| 表列权限 | 表 / 列级查询权限不足 |
| 规则校验 | 安全规则命中阻断级别 |

改动：`ConsoleQueryService` 在每个拒绝分支调用 `AuditService.logRejectedQuery`，写入 `sql-audit` logger（与已执行 SQL 同一个滚动文件），格式：

```text
2026-12-06 10:00:00.000 sessionId: <id>, [REJECTED] uid: <uid>, username: <name>, dsId: <id>, requester: CONSOLE, reason: <拒绝原因>, sql: <SQL 文本>
```

边界：

- 只写日志，不写 `dm_exec_sql_audit`，SQL 审计页面仍只展示实际提交到 worker 的语句；
- SQL 文本与原因按审计表同样的 65500 字符上限截断；
- 日志写入失败不影响拒绝流程（`logRejectedQuery` 内部吞掉异常并记一条 warn）；
- 未进入 `requestQuery` 的非 SQL 操作（会话切换、事务提交 / 回滚、取消查询等）不记录。

## 5. 残留缺口（不经过 QueryRequest 的通道）

| 通道 | 现状 | 建议 |
|---|---|---|
| **gh-ost 无锁变更（B6，DDL 自动路由）** | 由 `plus-online-ddl` 工具插件启动 gh-ost 二进制执行，不产生 `QueryRequest` / `SQL_START` / `SQL_END`。DDL 文本与结果目前记录在 `dm_mon_op_audit`（`GHOST_EXECUTE`，含 `sql_fingerprint`）、`dm_exec_async_task` 状态与任务日志，**不在 `dm_exec_sql_audit`**。 | 若要求统一 SQL 审计视图：在 `GhostServiceImpl.doExecute` 建审计行（queryId 写入 task configData），在任务进入 COMPLETE/FAILURE/CANCEL 的首个观测点回写 `SQL_END`（gh-ost 的 SQL 是生成的 ALTER，建议记录原始 DDL + 任务结果，影响行数记 0）。 |
| **Faker 数据生成** | `plus-faker` 插件直连 JDBC 批量生成 INSERT/UPDATE/DELETE，SQL 动态随机，不经过 QueryRequest。任务进度/错误在异步任务日志中，无逐条 SQL 审计。 | 建议按“任务级”审计（记录参数、目标表、生成条数、成败），不逐条记录随机 SQL。 |
| sidecar 内部辅助 SQL | `WorkerStatusRServiceProvider` 监控查询、`SqlUnitJob` 的 EXISTS/COUNT 探测、元数据 `executeQuery(callback)` 均不进入审计。 | 属于系统内部流量，建议维持不审计，避免污染用户 SQL 审计。 |
| 审计行残留 | 除 `ConsoleQueryService` 外，`ActionServiceImpl`、`DiagSession`、`DmlExplainPreInitHandler`、`SqlRowEstimator`、v1 打包阶段在 RPC/会话创建失败时不会把已准备的 PENDING 行置为 ERROR；v1 任务取消后也可能留下 PENDING 行。 | 后续可统一异常收口（失败即 `SQL_END ERROR`）并增加超时/孤儿行清理；不影响已执行 SQL 的记录。 |

## 6. 验证

- 新增 `SidecarSqlNotifyServiceImplTest`（4 例）：SELECT 成功记录返回总行数、空结果记录 0、失败清理缓存并记 FAILURE、进度 Info 不提前完成。
- `./gradlew :cgdm-sidecar:test` 通过（35 例）。
- `./gradlew :cgdm-plugin-sdk:test` 通过（21 例）。
- 未执行前后端整体构建（按项目约定由用户验证）。