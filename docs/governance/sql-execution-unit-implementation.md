# SQL 执行单位与失败修订

需求基线：[已确认方案](../spark/2026-11-05-sql-execution-unit-revision-design.md)。本文件记录当前代码契约；单测、构建通过不代表真实数据库、浏览器或钉钉验收完成。

## 执行和修订规则

新提交的 MySQL、PostgreSQL 普通治理组使用模型 2。每条普通 SQL、每段完整显式事务分别形成一个执行单位；平台不再默认把此类生产 DML 整单包进事务。事务内部逐句执行并记录结果。历史记录模型为空时继续原链，专用 GHOST/DML_BATCH 路由保留原执行器；显式事务不能跨专用路由。

分段组（预检结果 `segments` 非空，即 GHOST / DML_BATCH 路由）提交时按设计不进入模型 2：`dm_ticket_db_stmt.execution_model_version` 保持为空，接口不返回 `execution` 执行单位边界；其边界载体是分段计划与运行时分段记录。工单详情对这类组不得显示“使用旧执行链，未保存可恢复的执行单位边界”“执行单位不可用”等模型空值兜底提示；也不再把“已执行/未执行”整块隐藏。

分段只改变执行过程，不改变一条 SQL 作为执行单位的归属。工单详情把分段计划**只读投影**成执行单位视图：每个分段一条单位（AUTOEXEC 分段含其区间内全部语句），状态取分段的 `PENDING/EXECUTING/SUCCESS/FAILED`，路由分段的 `result.route` 标明 GHOST / DML_BATCH 与行数，已执行/未执行按 `SUCCESS` 前缀划分；该投影不参与派发、修订、核实或尝试，执行与失败恢复语义仍由分段链承担。发布单侧语句在 `executesByUnit` 成立时本就按模型 2 执行，因此发布单能看到同一 SQL 的单位进度；两侧单位视图的含义保持一致。

**DML_BATCH 失败后的修订边界**：分批段终态为失败时，控制台按运行时分段补齐一份执行计划并把组锁存为模型 2——已 `SUCCESS` 分段覆盖的语句标 `SUCCESS`，失败分批语句标 `FAILED` 并带分批错误，其后语句保持 `PENDING`；失败单位即 `resumeFromUnitId`，工单详情因此返回 `execution`（`revision`、单位状态与边界）。该边界在**所有失败形态**下都补齐，包括已提交部分批次和结果未知的场景：能否修订取决于运行时事实，而不是边界是否存在，否则调用方无法区分"修订被拒"与"缺边界"。执行仍由分段链承担：重提时只对替换后缀重新预检，预检产生的分段/路由提示按已锁定语句数平移到全文 `exec_order` 域，派发只覆盖失败语句及后缀，成功前缀永不重放。分批重试后续跑成功时同步推进该边界；若成功段落后仍有后续分段，计划保持 `PENDING`，整组成功时计划置 `SUCCESS`。

安全限制：失败分批已提交过批次（`batchesDone > 0`）时拒绝直接修订（`GOV_TICKET_V2_DML_BATCH_REVISION_UNSAFE`），因为整条语句重跑会重复执行已提交行；结果未知（`unresolvedIntent`）时仍要求先通过 `retryGroup` 携带 `dmlBatchResolution` 人工裁决（`GOV_TICKET_V2_DML_BATCH_RESOLUTION_REQUIRED`）。拒绝在重提受理阶段（`GovSubmissionService.acceptRevision`）同步返回，早于模型 2 校验，因此即使用户拿不到执行计划也不会退化成泛化的执行状态错误；异步修订引擎会再次校验同样的运行时事实作为兜底。这两类分组沿用重试/裁决路径，不进入单位修订。

**预检可执行性**：行数估算的 EXPLAIN 被数据库明确拒绝（列/表不存在、语法错误、歧义列等）时，预检直接 `PRECHECK_FAILED`（`GOV_TICKET_V2_STATEMENT_NOT_EXECUTABLE`，带语句序号与数据库错误），不再把“估算不可得”回退成按表规模判定并路由到执行阶段。超时、方言不支持、权限或连接类 EXPLAIN 失败仍按原降级契约处理，不阻塞提交。

旧执行链组（其他数据库，或升级前已提交、`execution_model_version` 为空的 MySQL/PG 历史组，也没有被 DML_BATCH 分段）同样按预检语句回填只读单位，保证各数据库的工单都以“最小执行单元”展示：

- `SUCCESS`：整组跑完，全部单位 `SUCCESS`；
- `FAILED`：旧链按 `exec_order` 顺序执行且首次失败即停。`sqlFailures` 里失败的 `executeOrder` 对应单位标 `FAILED` 并带任务级错误；首个失败之前、且自身不在失败列表里的语句标 `SUCCESS`；首个失败之后的语句标 `PENDING`。没有任何带 `executeOrder` 的失败任务（如会话/打包阶段失败）时全部标 `PENDING`。这是保守推断，不猜测失败之后可能被重试过的后缀；
- `PENDING`：尚未派发，全部 `PENDING`；
- `EXECUTING`：真实执行前缀只有 Worker 知道，保留“旧执行链”提示，不做推断。

失败单元的 SQL 与原因只出现在单位视图里，原「序号 + 失败原因 + SQL」的重复块在投影存在时不再渲染。

只读工单视图（存在 `FAILED/UNKNOWN` 单位时）把失败单位单独放进「执行失败」区，已执行/未执行两区不再混入报错语句，与发布单的三区展示一致；可编辑的修订态不分区，失败单位必须留在“未执行”可编辑区，否则无法退回修改。

成功单位不再派发，不能修改或删除。退回后编辑失败单位及后续未执行内容，成功前缀由服务器合并。事务失败且确认整段回滚时，整个失败事务可改。执行计划、修订、尝试、核实记录独立于可删除的 autoexec 任务保存。

结果状态包括 PENDING/RUNNING/SUCCESS/FAILED/ROLLED_BACK/UNKNOWN/USER_ROLLED_BACK/SKIPPED_VERIFIED。主动 ROLLBACK 不算提交成功，不进入成功台账。影响行数未知保持未知。人工确认已生效显示核实标识，与自动成功计数分开。

UNKNOWN 保留“结果未知，待核实”提示，归入未执行，不再要求申请人通过核实按钮提交数据库结果。申请人自行检查数据库，可退回后删除已生效的未知单位、修改失败单位及后缀。活动尝试仍须停止，退回命令复用 Worker 停止及派发隔离检查，离线、超时不等于停止。旧核实接口和后台审计记录保留供既有集成使用，页面不再显示核实按钮和历史记录区。

### 全部删除执行单位（移除数据库组）

修订不再要求每库至少保留一个待执行单位，申请人可把失败组剩余的单元全部删除，表示这些语句无需再执行：

- 组内已有成功（锁定）前缀时，修订把计划截断到该前缀并直接判定 SUCCESS，`sql_content` 锁定为实际执行的 SQL，`exec_status` 置 SUCCESS，不再派发。
- 组内没有任何已执行内容时，该组无从保留，提交时删除 `dm_ticket_db_stmt` 行并从工单中移除；移除事实记录为 `WHOLE_GROUP_REMOVED` 事件（eventData 为 pairId/dbName/dsId/reason，不含 SQL 文本），修订版本行仍保留原 SQL。
- 若一个工单的所有组在修订后都已终态，提交即结算工单（全部成功 `completeExecution`，存在失败 `failExecution`），提交事件 `via=ALL_GROUPS_CLEARED`，不回到待执行状态空转。
- 页面在单元编辑区删除最后一行时提示“提交后该数据库组会从工单中移除”，并允许提交空 `replacementUnits`。

PRE 与 PROD 分别保存执行事实。台账及发布快照保留完整最终 SQL；PRE 已执行 A 不会导致生产首次跳过 A。生产失败退回后，原 PROD 成功单位保持消费，重新建发布单也不能重放；修订内容使用新发布审批。PRE 来源在生产修订后，另建 PRE 验证代次，只保留两边一致且已确认成功的前缀，再验证修订后缀。

## 对接字段

控制台 `POST /api/entry/dbChangeV2/resubmit` 与 Open API `POST /api/open/dbchange/tickets/resubmit` 的新模型组参数：

```json
{
  "ticketId": 123,
  "groups": [{
    "groupId": 456,
    "expectedRevision": 2,
    "resumeFromUnitId": "服务端返回的单位ID",
    "replacementSql": "失败单位及未执行后缀",
    "replacementUnits": ["失败单位及未执行后缀"]
  }],
  "reason": "已核对数据库状态并修正 SQL"
}
```

旧工单仍使用 groups[].sqlContent。新模型缺少版本或边界时明确拒绝。不要向新模型接口重复提交页面展示的完整 SQL。

`replacementUnits` 必须显式提交，且拼回后与 `replacementSql` 完全一致。`replacementSql` 非空而缺少该字段时服务端直接拒绝（`GOV_REVISION_UNITS_REQUIRED`），不会再把缺失当成"整组剩余语句无需执行"。只有确认剩余语句全部放弃时才显式传空数组 `[]`，此时组被移除并记录 `WHOLE_GROUP_REMOVED`。

工单语句详情、发布单明细中 `execution` 返回 planId、revision、executionScope、status、activeAttemptId、lockedSql、editableSql、resumeFromUnitId、units、attempts、revisions、verifications。units[].unit 为冻结计划，units[].result 为本次状态，包含事务内部逐句结果及错误。错误使用既有脱敏逻辑。

`executeStatus` 保留成功发布快照数/快照总数。新增 `executionUnitProgress` 表示自动成功执行单位数/总单位数，人工核实跳过单独计 verifiedUnits。不要混用两者。

`POST /api/open/dbchange/execution/verify`（AK/SK）及控制台 `/api/entry/dbChangeV2/verifyExecutionUnit`：

```json
{"planId":1,"expectedRevision":2,"unitId":"单位ID","decision":"APPLIED","reason":"核实说明"}
```

`POST /api/open/dbchange/execution/recover` 及控制台 `/api/entry/dbChangeV2/recoverExecution`：

```json
{"planId":1,"expectedRevision":2,"reason":"申请核实失联执行器已停止"}
```

控制台仅申请人可核实；Open API 复用租户服务账号的权限和操作者审计。两条入口共用状态守卫。接口仅改变执行事实的核实状态；不自动创建发布审批或调用执行接口。

## 支持边界与部署

首版 MySQL 简单 BEGIN/BEGIN WORK/START TRANSACTION 到 COMMIT/ROLLBACK。嵌套、不闭合、孤立结束、AND CHAIN、XA、保存点、SET autocommit、过程块及无法恢复的会话依赖明确拒绝。事务内隐式提交 DDL、无法证明事务能力的表拒绝执行；触发器副作用无法确认回滚时进入 UNKNOWN。

会话依赖按"能否在同一连接上复现"分档（`MyExecutionUnitPlanner.validateStatement`）：

- 事务单元内允许 `LAST_INSERT_ID()`、`ROW_COUNT()`、`FOUND_ROWS()` 等会话函数。BEGIN..COMMIT 与中间语句由 Worker 在同一 `SessionAgent` 上顺序执行，失败时整个单元在新 attempt 上整段重跑，不会从中间语句续跑，取值可复现。
- 独立语句单元内继续拒绝：单元粒度是锁定与重派发的单位，重试可能落到新会话，取到的会是 0/NULL。
- 事务结束后（已 COMMIT）再读会话函数仍拒绝，跨单元没有会话保证。
- `SET`（含 `SET NAMES`/`SET SESSION`/`autocommit`）、`USE`、`LOCK TABLES`、`CREATE/DROP TEMPORARY TABLE`、`@var` 读写、`SQL_CALC_FOUND_ROWS`、`@@local/global` 一律拒绝，即使写在事务里：这些改的是连接级状态，Worker 在单元开始时会 `setAutoCommit(true)`，临时表与库切换也无法跨单元保持。前导 `SET @x = <字面量>` 仍由会话声明展开器改写成字面量，不属于本档。

PostgreSQL 由独立的 `PgExecutionUnitPlanner` 规划，不复用 MySQL 的规则：

- PG 的 DDL 可回滚，因此事务单元内允许 DDL 与 DML/SELECT 混合；`BEGIN [WORK|TRANSACTION]`、`START TRANSACTION`（含 `ISOLATION LEVEL`、`READ [ONLY|WRITE]` 等模式）开启事务，`COMMIT|END`、`ROLLBACK|ABORT` 结束事务。
- 嵌套、不闭合、孤立结束、`COMMIT AND CHAIN`、保存点（`SAVEPOINT`/`RELEASE`）、`PREPARE TRANSACTION` 两阶段提交明确拒绝。
- 事务单元内禁止 `VACUUM`、所有带 `CONCURRENTLY` 的语句以及 `CREATE/ALTER/DROP DATABASE`、`CREATE/ALTER/DROP TABLESPACE`：PG 本身就不允许这些语句进入事务块。
- 会话依赖：`SET/RESET/DISCARD`、`LISTEN/UNLISTEN/NOTIFY`、`PREPARE/EXECUTE/DEALLOCATE`、`COPY`、`LOAD`、`LOCK TABLE` 的独立语句单元，以及过程块/`DO` 一律拒绝。事务单元内允许 `LOCK TABLE`、`lastval()`、`currval()`：整段事务在同一个 Worker 会话上执行，取值可复现。
- PG 没有 `SET @var = <字面量>` 声明展开，前导 `SET`（含 `SET search_path`）不在展开范围，按会话依赖拒绝；需要固定 schema 时在语句中写全限定名。

PG 只有数据源类型为 `PostgreSQL` 时进入单位模型；其他 PG 家族（PolarDBPg、KingbaseESPostgreSQL、Greenplum 等）继续旧执行链。

Console、Worker、SDK、MySQL/PostgreSQL SQL 插件、PostgreSQL 数据源插件（执行单元以显式 `BEGIN` 开启事务，`PgHooks.commit/rollback` 在 autoCommit 开启时改用 SQL `COMMIT/ROLLBACK`，否则 PgJDBC 会拒绝 `Connection.commit()`）和前端需配套升级。PG 数据源若仍加载旧的 SQL 解析插件，提交和预检按 `GOV_EXECUTION_PLUGIN_UPGRADE_REQUIRED` 明确失败，不静默降级到旧链。模型 2 的 PG 来源组生成发布单时，`executesByUnit` 会让发布语句继承单位模型，生产侧与 MySQL 一样按单位执行和修订。新 RPC 与旧派发协议隔离；旧 Worker 不会按全文执行模型 2。新增 migration 创建执行计划、版本、尝试、核实表，历史 migration 保持不变。

迁移启动、真实 MySQL 提交/回滚/断连、钉钉新审批轮次、不同权限账号和匿名链接页面，由用户验收。代码测试使用 mock，不执行真实业务 SQL。

## 发布单生产执行检查（2026-11-14）

适用范围：来源为模型 2、且没有 gh-ost / DML 分批冻结计划的发布语句（下称"单位语句"）。gh-ost / 分批语句与历史模型语句的门禁链保持不变。

- 发布单生成后，详情页即按最小执行单位列出单位语句，全部在"未执行"表中；该列表为派发前预览（`execution.planId` 为空），不落库，首次派发时才创建持久执行计划。
- 单位语句不再执行生产表结构预检（precheck）和表结构漂移对比（diff），也不再在每个成功 DDL 单位后实时抓取生产表结构检查点；hash 漂移与冻结计划完整性检查保留。
- 每个单位执行前，Console 在 Worker 领取单位时执行常规安全规则检查（与工单提交相同的规则级别，纯静态分析，不连生产库）。不通过则该单位直接记为执行失败并显示规则原因，SQL 不会下发数据库；之前的单位照常执行。
- 表不存在等结构问题由数据库执行时报错，同样落为失败单位。失败单位进入"执行异常"，经"退回修改"后可在发布单内修改或删除该单位，修订提交时对替换 SQL 做同样的规则检查。
- 单位语句不显示表结构门禁的 Override 入口。

## 发布单 gh-ost / 分批执行按生产实时判定（第二期，2026-11-14）

- 模型 2 来源的发布语句（包括来源工单带 gh-ost / 分批冻结路由的）一律按执行单位执行，发布语句记 `execution_model_version = 2`（migration `V202611140001`），不再生成冻结 segment 计划。历史已建发布单保持原链。
- Worker 领取单位时，Console 先做安全规则检查，再按生产实时判定执行方式（单条普通语句单位才判定，判定异常时降级为 Worker 直接执行）：
  - ALTER TABLE：满足 gh-ost 自动路由开关（`ghostAutoRoute`）、语句形态可用、数据源非 SSH 隧道或 SSL、生产 `information_schema.TABLES` 的 TABLE_ROWS 或表大小超过阈值、表有唯一键，全部满足时转交 gh-ost。
  - UPDATE / DELETE：满足分批开关和数据源支持、语句形态可分批、生产行数估算（或无估算时的 TABLE_ROWS）达到阈值、有可用分批键、语句组没有会话状态，全部满足时转交分批执行。达到阈值但无可用键的直接判为失败单位，SQL 不下发，规则与工单提交一致。
- 转交单位标记为执行中（`result.route` 记录方式、表、行数、阈值和任务 ID），本次 Worker 尝试以 ROUTED 结束；Console 随后提交 gh-ost 或分批任务，写入 GHOST_EXECUTE / DML_BATCH_EXECUTE 高危审计和 `RELEASE_UNIT_ROUTED` 事件。发布单已不在执行中时撤回该单位，不启动任务。
- 任务结束后的回写：成功则记为成功单位，后续还有单位时新建 Worker 作业继续，没有则按正常完成汇总；gh-ost 失败或被停止（原表不变）记为失败；分批中途失败且已有批次生效或存在未决批次时记为 UNKNOWN。失败和 UNKNOWN 进入"执行异常"，申请人可退回修改。回写丢失时由发布单巡检按任务记录补齐（任务记录缺失按 UNKNOWN 处理）。
- 管理员结束或重置语句时，会先停止正在运行的 gh-ost 或分批任务，迟到的回写不会覆盖管理员处理结果。
- 页面上，转交的单位在状态旁显示"gh-ost 执行（约 N 行）"或"分批执行（约 N 行）"，事件流显示"执行单位转交 gh-ost / 分批执行"。

## 转交单位进度条与 ROUTED 尝试收尾（2026-11-16）

生产发布单触发 gh-ost 后，日志里出现 `unit_start_denied` → `Execution unit job stopped` → `Unable to report execution unit outcome` 一串报错，发布单停在"执行中"、页面上的"gh-ost 执行（约 N 行）"一直不变。两个问题独立：

- **报错是真实缺陷**：`DmSqlExecutionAttemptMapper.xml` 的 `<update id="finish">` 除了要求当前行处于 `WAIT_EXEC / RUNNING`，还要求目标状态在 `('SUCCESS','FAILED','ROLLED_BACK','UNKNOWN','USER_ROLLED_BACK','CANCELED','ROUTED','PAUSED')` 白名单内。`ROUTED` 缺失导致 UPDATE 命中 0 行，`require(...)` 抛 `GOV_EXECUTION_STATE_INVALID`，事务回滚，`ReleaseUnitRouteService.launchUnderLock(job, plan)` 根本没有执行——gh-ost 任务从未提交，页面自然一直"执行中"；Worker 侧那串 ERROR 是下游症状。同一白名单也缺 `PAUSED`，`pauseUndispatched` 同样失效。两者已一并修复。**今后新增任何 `finish` 目标状态，必须同步加入该白名单**；状态迁移"没发生"但没有异常指向 mapper 时，先查白名单。
- **小文本框不是进度**：`SqlUnitRouteDTO.rows` 是转交当时的估算（gh-ost 取 `TABLE_ROWS`、分批取语句估算或 `TABLE_ROWS`），按设计只做标签，不会变化。
- **进度条来自执行器本身**：gh-ost 与分批执行都会把 `dm_exec_async_task.process_type='PROGRESS'`、`process_value='0-100'` 落库。`SqlExecutionStateService.view()` 用 `result.route.taskId` 查该行，给每个执行单位挂 `SqlUnitRouteProgressVO{status, percent}`；`view()` 是工单详情、发布单详情、匿名链接三个界面的唯一组装点，所以一处实现三处生效，不在 `ProdReleaseServiceImpl` 里重复组装（那里会变成每条语句一次查询）。前端 `SqlExecutionUnits.vue` 在标签下方渲染 `<Progress>`，`percent` 为空时不出现，状态映射到 `active / success / wrong / normal`。发布单详情页本来就有 5 秒轮询，进度条随之上浮；匿名页没有轮询，进度停在首次加载的值。

## 强制恢复为执行异常（2026-11-16）

现象：gh-ost 任务卡住后，管理员在发布单页面点击"强制恢复为执行异常"，接口 `POST /api/entry/govrelease/forceRecover` 返回 `A release execution task is still active`。

原因是 `forceRecoverRelease` 自己的前置守卫：它把"任意语句存在活动尝试，或对应 autoexec 任务状态不在 FAILED/TERMINATION/FINISH 内"判为仍在执行并直接抛错，而这个方法全程不做任何停止动作。于是它对"活着的"卡死任务结构性无法恢复——恰恰是按钮唯一的使用场景。没有任何巡检会回收永久 RUNNING 的异步任务：`ReleaseUnitRouteService.probeUnderLock` 在任务运行中主动返回不修复，`recoverStaleExecutingRelease` 也跳过有活动尝试的语句，所以卡死只能由管理员显式停止来解除。

修复后 `forceRecoverRelease` 就是一次显式停止，守卫改为按语句收尾：

- `EXECUTING` 语句走 `settleStmtAsRecovered`：`stopStmtExecutionByAdmin`（作废活动尝试 + 释放 gh-ost 会话 / 取消异步任务 + 删除遗留 autoexec 任务）后调用 `adminSettle(planId, "FAILED")`。若执行计划的单位实际全部为 SUCCESS（只是回写丢了），该语句保持成功而不是伪造失败——`adminSettle` 返回 SUCCESS 时按成功写入。
- 其他非成功语句只做 `stopStmtExecutionByAdmin`，不改变语句自身的待执行状态。
- 收尾后重新读取语句：全部成功则走 `aggregateIfAllTerminal`（这条路径专门兜住"只有回写丢失"的发布单），否则 `EXECUTING → PARTIAL_FAILED`，写 `RELEASE_ADMIN_REPAIR` 事件（`action=RELEASE_FORCE_RECOVER`）并 `failExecution` 审批单。
- 管理员强制处理区文案承诺"强制操作会作废仍在运行的执行任务"，此前只有语句级和整单级操作兑现了，该按钮现在才兑现。

不另建 helper 复用 `settleStmtByAdmin(stmt, false, …)`：那个方法在计划结算为 SUCCESS 时会抛 `GOV_RELEASE_ADMIN_STMT_SUCCEEDED`，正好把恢复重新变成失败。

## gh-ost 转交启动取错数据源投影（2026-11-16）

现象：进度条修好后，gh-ost 执行立刻"执行失败"，提示 `无锁变更操作失败：集群 ID:0(Deleted) 中没有可用的 Worker!`，发布单 `EXECUTING → PARTIAL_FAILED`。日志栈顶在 `GhostAsyncTask.executeTask:89`，真正的来源是 `GhostServiceImpl.dispatchQueuedTask` 的排空分支。

原因链：

1. `dispatchQueuedTask` 用 `dsDal.dsMapper().queryDsIdentityById(cfg.getDsId())` 取数据源。该方法走 `DmDsMapper.xml` 的 `rdpDataSourceIdentity` 投影，**不包含 `bind_cluster_id`**，于是 `DmDsDO.bindClusterId == null`。
2. 旧代码 `context.setBindClusterId(ds.getBindClusterId() == null ? 0L : ...)` 把 null 静默替换成 `0L`。
3. `ToolsServiceImpl.buildRSocketSendDTO(0)` 用 `workerMapper().queryConnectedByClusterId(0)` 找不到任何 Worker，抛 `CLUSTER_HAVE_NO_WORKS_ERROR`；`MessageUtils.getClusterNameForI18n(0)` 查 `dm_sys_cluster` 无此行，渲染成 `ID:0(Deleted)`。
4. `translateGhostFailure` 没有 `GHOST_*` 前缀可匹配，落到默认的 `GHOST_TOOL_FAILED`，于是变成"无锁变更操作失败：集群 ID:0(Deleted) 中没有可用的 Worker!"。

回归来源：同步启动路径 `doExecute` 走 `requireOwnedDs` → `listByOwnerAndIds`（完整 `rdpDataSource` 投影，含 `bind_cluster_id`），一直是对的；本次新增的排队派发路径换成了身份投影。单测没抓到，是因为 `GhostServiceImplTest` 直接用 `ds()` 构造了带 `bindClusterId` 的 `DmDsDO` 打桩，绕过了 SQL 投影。

修复：

- `dispatchQueuedTask` 改用 `queryByDataSourceId(cfg.getDsId())`（完整投影），与同步启动路径一致；顺便补上 `ds == null` 的显式失败。
- 去掉 `== null ? 0L` 的静默兜底。数据源未绑定集群时直接抛 `DS_BIND_CLUSTER_ID_REQUIRED_ERROR`（"绑定集群不能为空"），与 `DmDsServiceImpl.testConnect` 的守卫一致——路由到不存在的集群 0 只会把问题推迟成一句看不懂的集群报错。

**契约：`bindClusterId` 是工具会话的路由键，任何要读它并交给 `ToolsService.createSession` 的代码必须走完整投影（`queryByDataSourceId` / `listByOwnerAndIds` / `queryByOwnerAndId` / `selectById`），不能用 `queryDsIdentityById`。** 身份投影只服务于判重（host/type/instance_id 之类）和对账，不能承担路由。


## 转交链路退回修改被 FINISH 任务误拦（2026-11-16）

现象：gh-ost 集群路由修复后重启，申请人在发布单详情页点「退回修改」，弹窗提示「语句组存在未完结执行任务」（`POST /api/entry/govrelease/returnStmt`，`ProdReleaseServiceImpl.returnStmt`）。

原因：转交链路的 job 生命周期和旧整句链路不同。`ReleaseUnitRouteService.launchUnderLock` 在提交 gh-ost / 分批任务**之前**就 `finishJobIfActive`，把驱动 job 收尾为 `FINISH`；任务随后失败时，`onTerminal` 把语句写成 FAILED、发布单 PARTIAL_FAILED。此时 `returnStmt` 的 Guard 3 只放行 `FAILED` / `TERMINATION` 两种 job 状态，`FINISH`（枚举注释里明写的 end status）被当成"未完结"拒绝——申请人永远退不回这条唯一失败的语句。库里核实过：stmt 66 FAILED、job 66 FINISH（17:42:15 转交时刻）、全库无活动尝试、gh-ost 任务 FAILURE，执行确实全部静止。

修复：Guard 3 放行集合加入 `FINISH`，并写明理由——Guard 1 已要求语句 FAILED，FINISH job 正是转交链路的正常收尾形态；真正"还活着"的执行由后面的执行计划检查兜底（活动尝试 / RUNNING 单位）。退回成功后，「重新编辑」弹窗提交（`reviseReleaseStmt`）撞同一堵墙：那里的 job 守卫同样只放行 FAILED/TERMINATION，而它前一行刚做完"整单无 EXECUTING 语句、无活动尝试、无 RUNNING 单位"的静证，FINISH 同样必须放行——这是同一个白名单的第二处，一起修复。

排查了全部 `GOV_RELEASE_STMT_JOB_ACTIVE` 引用点：`prepareFailedReleaseRetry`（整单重试）本就放行 FINISH；`TicketSegmentService.assertNoActiveBody` 对 GHOST 续跑的 FINISH 残留早有专项放行；`retryReleaseStmt` 与 `GovTicketV2ServiceImpl.retryGroup` 里形状相同但语义不同的检查**不改**——那里语句是 EXECUTING/PENDING，FINISH job + EXECUTING 语句 = gh-ost 正在跑，必须继续拦。`createReleaseStmtJob` 重派发前会删旧 job，同一语句只存一行，不存在多行歧义。

## gh-ost 会话创建失败被清理异常掩盖（2026-11-16）

现象：集群路由修复后重新执行，gh-ost 报 `无锁变更操作失败：gh-ost process shutdown was not confirmed`，日志里唯一堆栈是 `GhostTools.close → ToolUtils.getLogFile → new File(null)` 的 NPE，真正的失败原因看不到。`requestResource 'GHOST' limit is 0` 是正常行——Worker 端故意不做二次限流（准入由 Console 队列 `ghostExecutionConcurrency` 负责），0 在 `AbstractToolsResourceManager` 里等于不拦截。

掩盖链：`ToolSessionManagerImpl.createSession` 里 `session.initSession(...)` 抛出后，catch 直接调 `toolsObject.close()`——它绕过了 `DefaultToolSession.close()` 的 `prepareMDC`，未初始化会话的线程 MDC 里没有 `plugin_logFile`，`ToolUtils.getLogFile()` 对 null 建 `File` NPE；`ToolObject` 的 GHOST 分支把任何 close 异常都当成"运行中的迁移关不掉"（`closed` 复位后重抛 `gh-ost process shutdown was not confirmed`），这个二次异常顶掉了原始异常一路传到 Console。原始失败（SQL 形态、binary、数据源等）只剩 `tools-logger` 按会话 sift 出的 main.log，而该 logger `additivity=false`，控制台永远看不到。

修复（sidecar + plus-online-ddl 两处）：

- `ToolSessionManagerImpl.createSession` 的失败清理改为 `session.close()`（带 MDC 的正常关闭路径），清理异常 `addSuppressed` 挂到原始异常上，**原始异常照常抛出**——下一个 `GHOST_*: detail` 错误码能按 S4 错误矩阵翻译成中文。
- `GhostTools.close`：未初始化（executor 为 null）时跳过日志清理，不再 NPE，也不误删唯一留有失败痕迹的会话 main.log；已初始化时从 `executor.getContext().getLogFileFullPath()` 取路径，不再依赖调用线程的 MDC。

## gh-ost 密码通道两轮修正：ask-pass 依赖 TTY、-conf 是 INI 不是 JSON（2026-11-17）

现象一：部署机补齐 gh-ost 二进制后重跑，单位仍失败：`ghost migration failed: inappropriate ioctl for device`。

根因一（本机用官方 1.1.11 二进制实测复现）：R12 设计的"命令行 `--ask-pass` + spawn 后向子进程 stdin 写密码"不成立——gh-ost 的 ask-pass 走 `term.ReadPassword(stdin)`，内部对 fd 0 做 `ioctl(TCGETS)`；Java `ProcessBuilder` 起的子进程 stdin 是管道不是 TTY，ioctl 返回 ENOTTY（`inappropriate ioctl for device`），gh-ost 在读密码处直接 FATAL。与部署环境无关，任何经平台发起的迁移都必然失败。

现象二（第一轮改用 -conf 后，部署机报出）：`Error 1045 (28000): Access denied for user 'developer'@… (using password: NO)`——密码没有到达连接，`-conf` 文件没被读出密码。

根因二（读 v1.1.11 源码 + 官方二进制对测试环境 MySQL 四组对照实测）：第一轮 -conf 写的是 JSON `{"password":"…"}`，但 gh-ost 的配置加载是 `ini.Load`（gopkg.in/ini.v1，`go/base/context.go:ReadConfigFile`），凭据只认 INI `[client]` 段的 `user`/`password` 键。JSON 按 INI 解析不报错、也读不出 `[client]` 键，`ApplyCredentials()`（main.go:385）于是保持空密码 → MySQL 1045 `using password: NO`。实测信号（官方 1.1.11 + 真实库）：JSON conf → `using password: NO`；`[client] password=<明文>` → 认证通过（错误推进到 1044 库级授权）；`[client] password=${VAR}` + 子进程 env → 认证通过；明文错密码 → `using password: YES`。

最终契约（`GhostExecutor`，插件模块）：

- 命令行 `-conf=<会话目录>/<sessionId>.conf`（注意 1.1.11 的 flag 是 `-conf`，没有 `--config`），文件只含无密钥模板 `[client]\npassword=${GH_OST_DB_PASSWORD}`，chmod 0600；spawn 前一刻写入、进程一退出即删（finally，与 keepLog 无关），写失败/启动异常路径同样删除。
- 真实密码经 `ProcessBuilder.environment()` 以 `GH_OST_DB_PASSWORD` 交给子进程，gh-ost 自己用 `os.Getenv` 展开 `${…}`（`context.go` envVariableRegexp）——**密码从不落盘**，同时天然免疫 INI 未加引号值被行内注释符（`#`/`;`）截断的坑。
- 命令行仍零密钥：argv 只含 `-conf=<路径>`，`--password`/`--ask-pass` 都不出现，命令照旧原样进日志；`--user` 保持显式（CLI 覆盖 `[client] user`）。
- spawn 后关闭子进程 stdin（防任何读 stdin 的形态阻塞）。

契约单测同步反转：`commandCarriesConfReferenceAndNeverThePassword`（断言含 `-conf=`、禁 `--ask-pass`）、`passwordTravelsViaChildEnvAndIniConfNotArgv`（假 gh-ost 回执 env 与 conf 内容，断言 argv/conf 无密码、conf 恰为 `[client]`+`${GH_OST_DB_PASSWORD}` 模板、**断言进程结束后 conf 文件已删**）。历史 spike 文档（archive 09-17）里"ask-pass+stdin 安全方案"结论作废；2026-11-17 第一轮"-conf 按 JSON 传密码"的结论同样作废，以本节为准。

## gh-ost 服务 socket 迁出日志目录（2026-11-17）

现象：凭据与元数据锁两层通过后重跑，报 `listen unix /opt/dbms/backend/logs/alone/plugins/ghost/<32位sid>/<32位sid>.sock: bind: invalid argument`。

根因：Linux `sockaddr_un.sun_path` 上限 108 字节（含结尾 NUL，即可用 107 字符），超长路径 `bind` 直接 EINVAL。会话 sock 原名落在会话日志目录（`logs/<mode>/plugins/ghost/<sid>/`）下且文件名再嵌一次 32 位 sid，实测部署路径 124 字符——日志根越深越必炸，与配置无关。

修复（`GhostExecutor` 构造器）：sock 改放 JVM tmpdir——`<java.io.tmpdir>/gh-ost.<sessionId>.sock`（对齐 gh-ost 上游默认 `/tmp/gh-ost.<db>.<table>.sock` 的落位习惯；sessionId 全局唯一，并发会话不冲突）。pause/panic/conf **留在会话日志目录**：普通文件路径上限 4096，且随日志目录统一清理是有意设计；sock 本就由 `clean()` 按 `getSockFile()` 独立删除，生命周期不变。console/sidecar 均不反推 sock 路径（已 grep 确认仅 buildCommand 与 clean 两处消费）。

测试：新增 `sockFileStaysWithinUnixSocketPathLimit`（≤107 且不在 fileDir 下）；`initHappyPathAssemblesExecutor` 的 sock 断言改指 tmpdir。插件 70/70 通过。

## gh-ost 1.1.11 cut-over 元数据锁预检（2026-11-17）

现象：密码通道修正后重跑，认证已通过，gh-ost 在迁移预检阶段报 `bailing out because metadata lock instrument not enabled. Use --skip-metadata-lock-check if you wish to proceed without`（gh-ost#1536）。

根因：1.1.x 新版本在启动预检要求 performance_schema 的 `wait/lock/metadata/sql/mdl` instrument 处于 ENABLED+TIMED=YES（MySQL 默认关闭）。gh-ost 可尝试自行开启，但需要 `--allow-setup-metadata-lock-instruments` 且当前 DB 账号具备 `performance_schema.setup_instruments` 的 UPDATE 权限——业务 DDL 账号不应被假定有此权限，开启失败仍会 bail。

修复（`GhostExecutor.buildCommand`）：无条件追加 `--skip-metadata-lock-check`（位于选项段之后、sock/pause/panic 文件段之前，保持既有连续片段断言不受影响）。语义=回退到平台历史一直在跑的旧版 gh-ost 行为（该检查是后加的），cut-over 停顿风险仍由 `--cut-over-lock-timeout-seconds=10` 兜底；gh-ost 跳过后仅打 WARNING 继续迁移。新增单测 `metadataLockCheckIsSkipped`；完整 argv 已用官方 1.1.11 二进制冒烟——除故意指向的 closed port 外无任何 flag 错误。同轮扫描了 main.go 全部启动 FATAL 前置（checkpoint 默认关、互斥 flag 组合均不涉及），当前参数集下不再有同类 bail。

## 会话变量声明展开（2026-11-17）

背景：模型 2 下每个执行单位独立派发，退回修改后重新提交会换一条物理连接，`SET @x` 建立的会话状态不再存在；同时 `groupCarriesSessionState` 会关闭 DML_BATCH 路由、`SqlRowEstimator` 对未绑定变量 EXPLAIN 会得到失真的行数估算，等于绕过治理。因此平台不保留会话状态，改为在提交时把声明展开成字面量。

规则（仅 MySQL）：

- 只识别文本**最前面**连续的 `SET @x = <字面量>`（可 `:=`，可 `SET @a=1, @b=2`）。字面量：数字（含带符号）、字符串、十六进制、位串、NULL、TRUE/FALSE。
- 声明语句被删除，其后语句里的 `@x`（大小写不敏感，`@'x'` 视为同一变量）按字面量原文替换；字符串/注释里的 `@x` 不是 token，不会被替换。前导注释保留。
- 明确拒绝（`GOV_SESSION_EXPANSION_INVALID`，带原因码、语句序号、行列）：右侧是函数/表达式/子查询（`NON_LITERAL_DECLARATION`）、声明之后又出现 `SET @x`（`NON_LEADING_SET`）、使用未声明变量（`UNDECLARED_VARIABLE`）、后续 `@x := …` 重新赋值（`VARIABLE_REASSIGNED`）、展开后无语句（`EMPTY_AFTER_EXPANSION`）、展开后仍含 `@x`（`EXPANSION_SELF_CHECK`）。`SET NAMES`、`autocommit`、`SET SESSION` 不属于本能力，继续由 `SESSION_DEPENDENCY` 拒绝。
- 文本不含 `@` 时直接短路，不分词；词法分析失败时原样返回，交给后续解析报错。纯词法，不连数据库、不 EXPLAIN。

落点：

- SPI：`SplitAnalysisSpi.supportsSessionExpansion()/expandSessionDeclarations(String)`（默认不展开），MySQL 实现 `MySessionDeclarationExpander`，结果类型 `SqlSessionExpansion`。
- Console：`GovSqlExpandService`（MySQL 才展开）；`POST /dbChangeV2/prepareSql` 返回每个库组的 `changed / expandedSql / declarations`，供提交前确认弹窗使用，不进入 `/check`。
- 唯一权威是 `GovSubmissionService.acceptSubmit`：先对入参做深拷贝并展开，之后的去重比较、`ticket.rawSql`、`dm_ticket_db_stmt.sql_content`、`SUBMIT` 任务 payload 都用展开后的文本。`submitPrepared` 落库读取的就是该 payload，因此展开文本一路贯通。Open API `submitTicket`、钉钉桥接都经过 `acceptSubmit`，无需各自处理；Open API 调用方可先调 `prepareSql` 预览。
- `/dbChangeV2/check` 在预检前先展开（所见即所存）；`runPrecheck` 对仍含前导 `SET @x` 的文本硬失败（`GOV_SESSION_EXPANSION_RESIDUAL`），不做静默改写，覆盖修订等未展开的路径。
- 修订：`acceptRevision` 的 `replacementSql` 不得引入会话变量声明（声明在不可变的成功前缀里）；`amendInitial`（预检失败后的初始提交修正）会重新展开。
- 前端 `GovTicketV2Create.vue`：提交前调 `prepareSql`，有展开时弹窗列出变量→字面量与展开后的 SQL，确认后才提交；提交的仍是申请人原文，`submissionKey` 载荷保持稳定，服务端再次展开得到同样结果。

验收注意：弹窗展示与服务端存储由同一个展开器产生，但存储以服务端为准；展开不含对生产库的任何访问。需重启后端（含 MySQL SQL 插件加载）并刷新前端。未做真实库、浏览器验收。

## 预检失败原因持久化（2026-11-18）

现象：预检失败后退出工单详情页再进入，预检给出的报错消失，页面回到每组原有的报错文本。

原因：`GovSubmissionService.saveFailure` 只在 `execution_model_version == null` 的旧组写 `precheck_result`，模型 2 的组只写 `exec_detail`；而详情页的预检状态行只渲染 `precheck_result` 的 PASS/FAIL 与变更类型，从不展示其中的 `errorMessage`。重进页面前端组件状态重建，只在内存里的 `initialCheckErrorMap` 一并清空，于是剩下的只有上一次的 `exec_detail`。

修复：

- 后端 `saveFailure` 对每个匹配到的组都写 `precheck_result`，模型 2 的组同样保留这次 FAIL 的完整 `GroupResult`（含 `checkStatus`、`errorMessage`、`failCode`）。
- 前端 `ticketDetail.vue` 的预检状态行在 `checkStatus === 'FAIL'` 时追加展示 `precheck_result.errorMessage`（`precheckErrorText`）；同一段文本已由预检行呈现时不再重复渲染 `exec_detail`。
- 预检失败的 `precheck_result` 不含 `segments` 与 `ghostRoutes`，分段/路由读取方在失败态本就不会派发，无需额外分支。

需重启后端并刷新前端。已通过 `:cgdm-console:compileJava`、`GovTicketV2ResubmitExternalTest` / `GovTicketV2ReturnReviseTest` / `SqlExecutionStateServiceTest`，以及前端 `ticketDetail.spec.js` 与 eslint；未做浏览器验收。

### 提交时被同步拒绝的同一现象（同日补）

`saveFailure` 只覆盖异步预检这条路径。申请人在预检失败后重新提交，`acceptRevision` → `amendInitial` 会先做同步校验（会话变量展开等），校验失败时直接抛 `ErrorMessageException`，`@Transactional` 整笔回滚，异步任务根本没有入队，因此 `saveFailure` 不执行、也没有 `[GovPrecheck]` 日志，库里毫无变化；页面上的红字只是接口返回的 `msg` 落在内存态 `initialCheckErrorMap` 里，退出重进即消失。

修复：`expandOrPersist` 在展开调用外包一层，捕获 `ErrorMessageException` 后由 `persistReject` 用 `PROPAGATION_REQUIRES_NEW` 单独事务把这次拒绝写进该组的 `precheck_result` 与 `exec_detail`，再原样抛出；独立事务保证调用方回滚不会带走这条记录，与 `clearPreviousVerdicts` 同一个理由和同一个做法。被拒绝的重新提交不改库里的 SQL，所以写回时在旧 `precheck_result` 上合并 `checkStatus=FAIL` 与 `errorMessage`，保留 `changeType`、`statements`、`segments` 等仍然描述屏上 SQL 的字段。

`acceptRevision` 中"修订不得引入会话状态"的残留声明拒绝同样落到这条路径，因此一并落库。日志前缀沿用 `[GovPrecheck]`，带上 `updateById` 的返回行数，便于在远端环境确认写入是否生效。

### 通过组保留旧报错（同日再补）

现象：本次预检被拒的组已经显示最新原因，但同一工单里本次预检通过的组仍停在上一轮的报错（库里 `gmt_modified` 还是更早的日期）。

两处都是"只替换失败组、不替换通过组"造成的：

- `amendInitial` 的清理旧判定 `clearPreviousVerdicts` 排在整个展开循环之后。展开是逐组做的，任何一组抛错整笔立刻回滚，前面的组连带清理一起被丢掉；于是同一工单里"先被检查通过的组"保留旧记录，"后失败的那个组"由 `persistReject` 写进新记录，正好对应用户看到的一新一旧。
- `saveFailure` 的注释与实现都只面向失败组，异步预检返回的 PASS 组不会覆盖旧值。

修复：`amendInitial` 先收集全部提交组并对其执行 `clearPreviousVerdicts`，再逐组展开，清理不再依赖展开是否成功；`saveFailure` 对本次返回的每一个组都写 `precheck_result` 与 `exec_detail`（PASS 组写入的就是本次 PASS 结果，`errorMessage` 为空），本轮结果整体替换上一轮，与预检是否失败无关。

已通过 `:cgdm-console:compileJava` 与 `service.govticket.*`（16 个测试类，0 失败）。

### 清空执行单元被准入拒绝（同日三补）

现象：单位模型下把某组的可编辑单元全部删除后提交，右下角提示"执行状态或修订版本已变化，请刷新并核对数据库实际状态后操作"。

原因：`acceptRevision` 的准入校验要求 `replacementSql` 非空白（`StringUtils.isNotBlank`），而"清空即这些语句无需再执行"时前端传的正是空串。下游其实允许这种载荷：`SqlUnitJobAdapter.parseReplacement` 对空 units 直接返回空计划（该方法注释即写明这是合法修订），`submitPrepared` 也只拒绝 `null`。准入比执行侧更严格，把合法请求挡在事务外，报的却是"状态已变化"，与真实原因不符，误导申请人反复刷新。

修复：准入只要求 `replacementSql != null`，与 `submitPrepared` 的判定口径一致；空串交给执行侧按既有语义处理（空计划 → 该组无待执行内容，由 `writeClearedGroup` 收口）。

### 核实“已生效”后没有继续执行入口（同日四补）

现象：某条语句执行报错，申请人人工核对后确认为“人工确认已生效，已跳过”，但后面未执行的语句既不会自动继续，页面上也没有任何继续执行/重试按钮，工单停在那里。

原因是续跑边界判定把“未执行”排除了：

- `SqlExecutionStateService.verify` 在 `APPLIED` 时把该单元写成 `SKIPPED_VERIFIED`（与 `SUCCESS` 同属锁定态）。若后面还有没跑过的单元，计划仍是 `FAILED`——正确，因为确实还有语句没执行。
- `SqlExecutionRecoveryService.retryPre` 取“第一个非锁定单元”作续跑边界，随后要求这个边界的状态属于 `FAILED/ROLLED_BACK/USER_ROLLED_BACK`。核实完以后边界就变成了后面那条从未执行、状态为 `PENDING` 的单元，永远不满足要求，于是唯一的续跑入口被自己的校验挡住。前端 `canRetryInitialExecution` 镜像了同一条判断，按钮因此从不渲染。

也就是说，“核实已生效”本身就是让申请人越过失败语句、继续执行后续内容的手段，但越过之后没有任何路径能继续。

修复：边界状态放行 `PENDING`（`SqlExecutionRecoveryService.retryPre` 与前端 `canRetryInitialExecution` 同步改），语义是“从第一个尚未完成的单元继续执行，已成功和已确认生效的单元不重跑”；边界仍是失败态时沿用原行为，不会因为本次放宽而从后续单元越过一个未处理的失败。前端在边界为 `PENDING` 时按钮与确认框改用「继续执行」文案，避免用户误以为会重跑刚核实过的语句。

已通过 `execute.unit.*` 与 `service.govticket.*`（274 个用例，0 失败）、前端 `ticketDetail.spec.js`（45 个用例）与 eslint。

## 查询结果回显与弹窗展示（2026-11-18）

工单或发布单里的 SELECT 语句执行后，详情页需要能直接看到返回的数据，而不是只有“执行成功”。做法是把结果集裁剪后随执行计划状态一起落库，详情页点击弹窗展示。

- `SqlUnitStatementResultDTO` 新增 `columns`、`rows`、`rowsTruncated`，并定义共用上限 `RESULT_ROW_LIMIT = 200`；另设 `RESULT_CHAR_LIMIT = 100000` 兜底宽表长文本——结果随执行计划状态 JSON 整体落库并在每次进度更新时重写，只卡行数不足以控制体积。
- Worker 侧 `SqlUnitJob` 在结算结果时从 `ResultSetMeta` 取列名、从 `ResultSet` 取行数据，按上限截断；超出时只置 `rowsTruncated`，不保留多余行。截断判定用驱动回报的 `fetchCount` 与已保留行数比较，这样行数上限和字节上限（列 4MB、元素 1MB、结果集 200MB）两种提前收尾都能被识别，不会出现静默少显示。
- Console 侧 `SqlUnitJobAdapter.prepare` 把 `fetchRecordCountLimit` 收到 `RESULT_ROW_LIMIT + 1`。多取一行只为判断是否被截断，避免拉回几千行再丢弃；该设置覆盖 `DmDsUtils.fillRequestConfig` 给工单链路的 3000 行默认值。
- 结果随 `DmSqlExecutionPlanDO.stateJson` 落库，`SqlExecutionStateService.view` 本就返回完整 `SqlUnitResultDTO`，无需新增接口。
- 前端 `SqlExecutionUnits.vue` 在 `result.columns` 存在时给语句渲染“查看结果（N 行）”入口，弹窗内用表格展示列名与行数据；`rowsTruncated` 为真时在弹窗顶部提示只显示了前 200 行，并引导去 SQL 工作台查看完整结果。无行返回时显示空态。
- 新增 key：`sqlExecution.viewResult`、`resultTitle`、`resultEmpty`、`resultTruncated`，中英文同步。

已通过 `SqlUnitJobTest`（31 个用例）、`SqlUnitJobAdapterTest` 与 `SqlExecutionStateServiceTest`（共 50 个用例）、`ticketDetail.spec.js`（45 个用例）与 eslint，均 0 失败。

## 只读元数据语句随工单执行（2026-11-19）

`desc TABLE t` 提交到工单后执行失败，详情页却一条语句都没标红。根因是解析层把 `DESCRIBE` 当成 `SELECT`：`fullDescribeStatement` 落成 `#describeTable`，该节点不带 select 子树，但语句类型被判成 `SELECT`，于是 `prepare()` 走进 `hasQueryType(SELECT)` 的改写/血缘分支，`query()` 在拿到空 select 节点后抛异常。此时事务回滚，没有任何单元被领取执行，`markLostAttempt` / `confirmAttemptStopped` 只看 `attempt.getCurrentUnitId() != null` 的单元，结果全部单元停在 `PENDING`，前端自然无从标红。

同时发现 V2 预检根本没有语句类型门禁：普通 `SELECT` 也能过预检进入派发，而 `SqlUnitJobAdapter.prepare` 又会跳过 `REWRITE`，一条 `SELECT * FROM 大表` 会无上限地拉数据。这轮一并收口。

准入规则：

- 工单只接受三类语句——DDL、DML、`METADATA` 类只读语句。其余一律在预检第一步拒绝（`GOV_STMT_TYPE_UNSUPPORTED`），包括普通 `SELECT`（查询不是变更）、会话/事务控制、权限读取（`SHOW GRANTS`）与性能/日志读取（`SHOW PROCESSLIST`）。
- 只读元数据语句必须与 DDL/DML 同单，“至少一条变更”的规则保持不变；单独一条只读元数据构成的工单按 `GOV_TICKET_V2_CHANGE_REQUIRED` 拒绝，否则工单就变成借变更流程跑查询。该拒绝刻意只对 `hasMetadataRead` 生效：完全无法分类的语句仍走原有的 fail-closed HIGH 评级，不被升级成新的拒绝分支。

实现要点：

- `SplitQueryType` 在 `METADATA` 之后新增 `PRIVILEGE_READ`。`MySplitVisitor.visitShowPrivileges` / `visitShowGrants` 归到 `PRIVILEGE_READ`；`visitFullDescribeStatement` 在没有 select 子句时归 `METADATA`。这样“放行全部 METADATA”不会顺带放行 `SHOW GRANTS`。
- `GovStmtSplitServiceImpl` 增加准入判断与 `isMetadataReadType`；`GovStmtRow` 新增 `readOnly`，元数据语句行的 `changeType` 为空、`readOnly` 为真，详情页据此不把它算进 DDL/DML 计数。
- `groupCarriesSessionState` 跳过 `METADATA`：只读元数据不改变会话状态，不该把整组 DML 从 `ROUTE_DML_BATCH` 降级成直连。
- `RiskAssessor` 增加 `case METADATA: return LOW`，否则只读伴随语句会落进 MEDIUM 兜底，把整张工单的评级抬高一档。
- 执行侧：`SqlUnitJobAdapter` 把分析包进私有 `analyze(...)`，失败时抛新建的 `SqlUnitPreparationException`（携带 `unitId` 与 `statementOrder`）；`AutoExecServiceImpl` 在 V2 分支上按该异常类型走 `SqlExecutionStateService.failUndispatchedUnit`，把“派发前就失败”的单元直接记为 `FAILED` 并在详情页标出——这正是本次现象里缺失的一环。`AutoExecScheduleService` 只补日志，不改控制流。
- 新增 i18n key `GOV_STMT_TYPE_UNSUPPORTED`、`GOV_TICKET_V2_CHANGE_REQUIRED`，三份 `msg*.properties` 同步。

已通过 `GovStmtSplitServiceImplTest`、`DmlBatchRoutePrecheckTest`（共 52 个用例）、`RiskAssessorTest`、`SqlExecutionStateServiceTest`（43 个用例，含新增的 `undispatchedPreparationFailureMarksTheExactUnitFailed` 与 `undispatchedFailureIsIgnoredOnceTheWorkerAlreadyRegistered`）以及整个 `com.clougence.clouddm.console.web.*` 测试树（2155 个用例），均 0 失败。同一轮还修复了 `SqlExecutionFlowIntegrationTest` 自 2bc69262 起就存在的失效桩：修订链路走的是 `parseReplacement(dsId, sql, units)` 而非 `parse(dsId, sql)`，旧桩没覆盖导致 `revised` 为 null。

## 工单准入放行 SELECT 与事务控制（2026-11-19）

上一节把工单准入收窄成「DDL / DML / METADATA 只读」三类，普通 `SELECT` 和事务控制语句被拒，报 `GOV_STMT_TYPE_UNSUPPORTED`。实际使用中这两类被无差别挡掉并不符合预期：只读查询也要走审批留痕，`BEGIN; … COMMIT;` 更是执行单元规划里合法的一等结构。这轮按此调整准入口径。

准入规则：

- `SELECT` 归入 DML/DQL 家族（`GovStmtSplitServiceImpl.isDmlType` 现在把 `SELECT` 与 `INSERT/UPDATE/DELETE/MERGE` 并列）。这与 `RiskAssessor.isDmlType` 一直以来的统计口径一致——此前两份分类各写一套、结论相反，是本次矛盾的根源。纯 `SELECT` 的工单 `changeType` 因此判为 `DML`，可以独立成单走正常审批流程。
- 事务控制（`BEGIN` / `COMMIT` / `ROLLBACK`）在预检的类型门禁里单独放行，不再落到拒绝分支。放行的前提是规划器已经做过结构校验：成对、不嵌套、事务体内只允许 DML/DQL。单独一条 `BEGIN; COMMIT;` 不构成工单，仍按 `GOV_TICKET_V2_CHANGE_REQUIRED` 拒绝——该拒绝现在同时覆盖 `hasMetadataRead` 与 `hasTransactionControl` 两种形态。
- 仍然拒绝的：会话控制（`SET` / `USE` / `LOCK TABLES`）、权限读取（`SHOW GRANTS`）、性能与日志读取（`SHOW PROCESSLIST`）以及各管理类语句。

实现要点：

- `SELECT` 进入 DML 家族后，`groupCarriesSessionState` 必须保持对它的独立判断：分批的每一跳都在新会话里执行，而 `SELECT ... INTO @v` 能把会话状态带到下一条语句，所以含 `SELECT` 的组仍然放弃 `DML_BATCH` 路由、整组退化为直连（`ROUTE_DIRECT_GROUP_SESSION_STATE`）。"changeType 是什么"和"这条语句能不能携带会话状态"是两个问题，代码里分开表达。
- `RecoveryTypeInferrer` 的 arm 5 增加写语句判据：`changeType == DML` 不再推出"事务执行、失败自动回滚"，还要该组至少存在 `INSERT/UPDATE/DELETE/MERGE` 之一。纯查询工单落到 `UNSPECIFIED`（诚实未评级），不再承诺一个只读单元不具备的回滚能力。该判据只认已声明的类型集合，类型信号缺失的存量组保持原有推断，不会被沉默降级。
- i18n `GOV_STMT_TYPE_UNSUPPORTED` 三份文案同步改为"DDL、DML（含 SELECT 查询）、事务控制以及表结构查询类只读语句"。

已通过 `GovStmtSplitServiceImplTest`（14）、`RecoveryTypeInferTest`（47）、`RiskAssessorTest`（38）、`DmlBatchRoutePrecheckTest`（38），均 0 失败。

## 发布单退回修改验收修正（2026-11-15）

发布单详情页中，申请人的入口——语句失败待处理时是“退回修改”，已退回待修订时是“重新编辑”——显示在“生产执行异常”表格正下方，与它们要处理的单位同区；管理员的“重试”“Override”“管理员处理”等入口仍在语句卡片底部。两个入口都只在存在执行计划时出现，无执行计划的历史语句不受影响。该位置由 `SqlExecutionUnits` 的失败分区具名插槽承载，父页面在插槽内渲染按钮，样式仍归发布单页面。

卡片入口“重新编辑”使用新 key `publicRelease.reEdit`；弹窗标题与弹窗内的提交按钮仍是“提交修改，进入待执行”（`publicRelease.revise`）：前者表示再次打开编辑，后者表示真正提交。

修订弹窗只列出“生产执行异常”一张表：能修改或删除的只有异常单位，已执行与未执行内容在同一弹窗里重复展示没有作用（`SqlExecutionUnits` 的 `revisableOnly` 属性）。语句卡片本身仍完整显示三张表；工单详情的后缀修订也仍保留“已执行/未执行”两表，那里需要展示成功前缀并整段编辑后缀。弹窗说明文案改为“仅列出生产执行异常的最小执行单元，可修改或删除；提交后等待发布单执行接口再次触发。”，中英文同步。

修订提交权限：申请人修正自己被退回的语句属于申请侧动作，只需接口的“发起工单”角色标签与服务端的工单所有者/发布单创建人校验，不再要求生产库上的“处理工单权限（包含：审批和执行 权限）”。此前该数据权限校验会让只有申请权限的申请人在“提交修改，进入待执行”时收到资源权限报错，与工单侧 resubmit 的“提交 ≠ 处理”分层以及发布单创建（R1）不一致。替换 SQL 仍走同样的安全规则检查与计划完整性门禁，真正的生产执行仍由发布审批和执行人的处理权限把关。

## 初始化/升级模式下的接口返回（2026-11-15）

数据库存在未执行的升级脚本（例如本轮的 `V202611140001`）时，后端以初始化/升级模式启动，该进程只有初始化接口、没有业务接口。此时 Open API（`/api/open/**`）与控制台业务接口（`/api/entry/**`，初始化页面所需的 `dmGlobalSettings`、`init/*`、`favicon.ico` 除外）统一返回 503 `SERVICE_NOT_READY`，不再落到静态资源兜底并打印 NoResourceFoundException 的 ERROR 堆栈。在初始化页面完成升级流程并重启后端后恢复 FULL 模式。这不是故障：日志中的 503 与业务接口 404 都表示后端尚在升级模式。

## 重试后"退回修改"按钮缺失修复（2026-11-14）

原因：Worker 把"目标表不存在、执行前被拒绝"的单位记为 UNKNOWN，而退回修改的前后端条件都排除了 UNKNOWN 单位，导致重试后进入"执行异常"的语句不显示按钮。修复后，这类未下发数据库的单位记为 FAILED；同时对已停止的 UNKNOWN 单位也允许申请人退回修改，但修订时必须修改或删除该单位，存在活动尝试时仍然拒绝。

修订风险材料保留成功前缀的语句类型和历史规则信号；旧的整组影响行数无法分配给前缀时显示未知，避免将后缀估算冒充完整变更估算。新模型普通 DML 不再因 DML 类型自动标记为整单事务恢复。

## 代码验证记录（2026-11-05）

| 范围 | 代码验证依据 | 结论与限制 |
|---|---|---|
| MySQL 单条 SQL / 简单显式事务计划 | `MySqlVersionConfigurationTest`，sql-mysql 模块共 70 项测试 | 解析和结构限制通过；不代表真实数据库执行通过 |
| 顺序执行、逐句结果、提交/回滚异常、停止与 ACK | `SqlUnitJobTest`，Worker 19 项；SDK 19 项 | mock 单测通过；真实断连、引擎和触发器场景待验收 |
| 成功前缀、版本冲突、UNKNOWN、人工核实、PRE/PROD 隔离 | Console 全量 2052 项（含状态、恢复、回调、schema 与修订流程测试） | 单测通过；未连接业务数据库执行 SQL |
| 生产修订与风险材料 | `SqlExecutionFlowIntegrationTest` | 仅预检后缀，完整 SQL 与成功前缀材料仍持久化；生产来源重新进入发布审批，PRE 来源重新验证修订后缀 |
| 页面结果与后缀修订 | `sqlExecutionUnits.spec.js`、`ticketDetail.spec.js` 共 17 项 | 组件单测、针对性 ESLint 及完整 web 构建通过；页面由用户验收 |
| 结构升级与模块契约 | `boot-initialization:compileJava`，DAO/API 随依赖编译 | 编译通过；未对当前业务数据库运行 migration |

`git diff --check` 通过。前端新增 sqlExecution 命名空间中英文 53 个叶子 key 一致；项目 check-i18n 基于暂存文件，本轮未暂存，因此该命令本身不作为完整文案覆盖证据。

失联和并发复核包括：业务协调行 → 作业 → 计划 → 尝试的锁顺序；重连处理不在持有计划锁的事务内反向更新作业；UNKNOWN 即使出现在两个单位之间也拒绝下一单位领取；旧协议、旧版本及旧尝试回调不能覆盖新执行事实。

代码实现与必要构建已经完成，尚未部署本轮后端/Worker/插件，未执行真实数据库迁移。测试前需配套升级 Console、Worker、SDK 与 MySQL SQL 插件并重启加载，发布新前端资源；历史工单继续原执行模型。Trellis 任务保持 in_progress，等待用户真实业务验收，无 Git 提交或归档。


## 工单详情验收修正（2026-11-05）

治理工单将原首库“SQL内容”和“语句组”合并为一处“SQL语句组”。查看、复制和下载使用所选数据库的完整 SQL；回滚 SQL 与影响范围仍为整张工单的材料，在分组标题操作区展示。查询及其他非治理旧类型的原内容展示保留。

退回修改使用与只读展示相同的 SQL 编辑器，保留换行、缩进和草稿。仅申请人且具备工单申请权限、工单处于 REVISION、当前数据库组 FAILED、执行模型为 2 且后端提供可编辑边界时，才显示后缀编辑与重新提交。成功库没有编辑入口；活动尝试和缺失计划不得回退为全文编辑；停止后的 UNKNOWN 可按后缀修订。用户明确确认历史记录关闭整库 SQL 修改入口，历史查看与既有执行恢复链路保留。

多库分别失败时，逐库提交修改只重写该库后缀，保留其他库草稿；仍有失败库待修改时整张工单保持 REVISION，不进入审批或派发。全部失败库处理后再推进，并保留此前暂存库的生产修订标记，确保重新进入对应发布审批或 PRE 验证。完整最终 SQL、成功前缀与此前风险材料持续保留。


按最新确认，每库数据库名使用浅底、18px 字号，查看、复制、下载操作紧跟其后。每库显示可分别展开/收起的“已执行”“未执行”两张表，列为执行单位、执行结果、执行开始时间、执行结束时间；“已锁定不再执行”紧跟已执行计数标题。每行一条普通 SQL 或一个完整事务，退回后未执行区按行多行编辑、增加或删除，每库至少保留一行非空单位。服务端逐行解析并校验一个单位，保留成功前缀与版本边界；轮询不得覆盖草稿。后台保留修订、尝试与核实记录，页面不再显示记录区。新 Worker 结果增加真实 epoch 微秒字段 `startedAtMicros` / `finishedAtMicros`，保留原毫秒字段供既有消费方使用；历史时间按实际毫秒精度展示。历史工单没有可靠单位边界时继续只读，不伪造已执行或未执行结果。



本次详情页修正的代码验证：Console 全量 2061 项测试通过；前端 28 项相关测试通过（含真实模板编译渲染、每条 SQL 与错误/时间对齐、两表归属更新、多行编辑、第二库复制下载与草稿保留）；针对性 ESLint 和完整 web 构建通过，sqlExecution 中英文 67 个叶子 key 一致。未进行浏览器或真实数据库验收，未部署/重启服务；本次修正未新增 migration，需前后端加载新代码。生产 DML 的空初始 PRE 计划不会再遮蔽实际 PROD 执行结果，保证成功前缀展示与修订边界取自正确执行域。

## 修订说明与多库提交

重新提交的修订说明为选填，控制台、省略 reason 的接口请求、生产修订派生预发验证均允许不填写；审计仍保存操作者、版本和 SQL 快照，非空说明按输入记录。原因字段不影响成功前缀、版本和活动执行守卫。

页面逐数据库组重新提交，每次只提交该库的后缀。模型 2 多库失败时，先提交的库暂存为 PENDING，工单仍保持 REVISION，不执行；最后一个失败库完成重提后，整单统一推进既有审批、预发验证或发布链。其他库的编辑草稿保持。后端重提接口 groups 为列表，支持一次携带多个失败组；页面没有提交全部组入口。

## 发布单详情页步骤与分组展示对齐（2026-11-19）

发布单详情页复用工单详情页的展示口径，两处对齐：

执行步骤详情中，活动标题此前直接渲染后端下发的原始枚举（`EXECUTION_PREPARATION`、`SQL_RECOGNITION` 等），页面出现英文标识。现由 `TicketProgress.vue` 的 `activityTitle` 按下发枚举映射本地化文案，覆盖执行准备、分配执行、执行中与 SQL 识别、行为、规则、数据四个分析活动，未知值原样回退。阶段标题（分析/审批/确认/执行）后端虽已按 `TICKET_STAGE_*` 翻译，但翻译取自后端语言环境，与界面语言可能不一致，因此 `stepTitle` 再按 `ticketStage` 枚举映射一次，`ticketStageTitle` 仅在枚举未知时兜底。新增前端 key `ticket-stage-explain/approval/confirm/execution`，中英文均已补齐。

语句分组的库名由裸文本改为「数据库名：」标签加描边文本框标注的库名，与工单详情页一致；右侧新增居中的「当前状态：」chip，位置在库名与数据源/条数之间。状态按组分内语句归并：任一执行中即执行中，任一失败即失败，全部成功才算成功，其余为待开始，取值与配色沿用 `ticket-execution-waiting`、`ticket-execution-running`、`cheng-gong`、`shi-bai`。

改动的文件为 `frontend/src/components/function/TicketProgress.vue`、`frontend/src/views/dbChange/releaseDetail.vue`、`frontend/src/locales/zh.json`、`frontend/src/locales/en.json`。验证仅执行针对性 ESLint（退出码 0）与中英文 key 比对，未运行前端构建，需重启前端开发服务器后由用户在页面上验收。

## PostgreSQL 普通组进入执行单位模型（2026-12-06）

新提交的 PostgreSQL 普通治理组与 MySQL 一样使用模型 2，获得同样的原地修订能力。MySQL 的规划器、判定和既有工单语义未改动；PG 由独立实现接入：

- `PgExecutionUnitPlanner`（`sql-postgres`）：`BEGIN [WORK|TRANSACTION]`、`START TRANSACTION`（含事务模式）开启事务，`COMMIT|END`、`ROLLBACK|ABORT` 结束事务；事务内允许 DDL 与 DML/SELECT 混合（PG DDL 可回滚）。嵌套、不闭合、孤立结束、`AND CHAIN`、保存点、`PREPARE TRANSACTION` 拒绝；事务块内拒绝 `VACUUM`、带 `CONCURRENTLY` 的语句、`CREATE/ALTER/DROP DATABASE|TABLESPACE`。
- 会话依赖：`SET/RESET/DISCARD`、`LISTEN/UNLISTEN/NOTIFY`、`PREPARE/EXECUTE/DEALLOCATE`、`COPY`、`LOAD`、过程块与 `DO` 拒绝；独立语句单元额外拒绝 `LOCK TABLE`、`lastval()`、`currval()`，事务单元内允许（同一 Worker 会话内确定）。
- `PgSplitAnalysisSpi` 覆写 `supportsExecutionUnits()/planExecutionUnits()`；`SqlUnitJobAdapter.supports` 仅放行 MySQL 与 PostgreSQL，其他数据源保持旧链，旧解析插件按 `GOV_EXECUTION_PLUGIN_UPGRADE_REQUIRED` 明确失败（提示文案已改为数据源无关）。
- `PgHooks.commit/rollback` 在 autoCommit 开启时改用 SQL `COMMIT/ROLLBACK`：执行单元以显式 `BEGIN` 开事务且不关闭 autoCommit，PgJDBC 会拒绝 `Connection.commit()`；手动事务会话仍走 JDBC 提交，行为不变。

影响面：新 PG 工单预检、执行、退回修改、单位核实与发布均走单位模型；模型 2 的 PG 来源组生成的发布单由 `executesByUnit` 继承单位模型，生产侧与 MySQL 一致按单位执行/修订。升级前已提交的 PG 工单保持旧链，只读投影展示，不能原地改。PG 发布中的 DML 仍可按既有规则转 DML_BATCH，GHOST 仍仅 MySQL。

验证：`PgExecutionUnitPlannerTest` 11 项、`sql-postgres` 全量 61 项通过；`SqlUnitJobAdapterTest`（含新增 PG 支持/旧插件失败/其他方言旧链用例）、`GovTicketV2SubmitModeTest`、`ProdReleaseServiceImplTest` 共 110 项通过；未执行真实 PostgreSQL 提交/回滚，需升级 Console、Worker、SQL 插件与 PostgreSQL 数据源插件后由用户验收。

## PostgreSQL 发布单统一进入单位链（2026-12-06）

`ProdReleaseServiceImpl.executesByUnit` 增加 PG 分支：生产数据源为 PostgreSQL 时，只要生产库插件支持单位模型且发布语句能规划出单位，即使来源工单 `execution_model_version` 为空、也没有分段计划，创建的发布语句也进入单位链（`execution_model_version=2`，不冻结分段 manifest），首次派发时创建单位计划。这样升级前提交的 PG 工单在生成发布单后同样获得逐单位执行、单位进度、失败单位修订和按单位实时路由（DML 可转 DML_BATCH，GHOST 仍仅 MySQL）。

MySQL 判定保持字节一致：只有“模型 2”或“来源有 routed 分段”的历史语句会进入单位链，模型为空且无分段的 MySQL 历史语句继续整句链。其他数据源也不变。

边界与影响：

- 只影响部署后**新建/合并**的 PG 发布语句；已经创建的发布单保持原执行形态，不回填。
- PG 规划失败（过程块、`SET`、`COPY` 等）时记录 `unit_model_skipped` 并保留整句链，不会卡住发布。
- 进入单位链后，发布单的 schema precheck / diff gate 按单位链既有规则跳过，安全规则仍在每个单位派发前执行；来源为 PROD_DML 的整句事务语义不再适用于这些语句（单位链只在显式 `BEGIN...COMMIT` 内事务化）。
- 单位修订沿用发布单既有入口：要求计划已创建、无分段 manifest、单位处于可修订状态。

验证：`ProdReleaseServiceImplTest` 新增“PG 历史来源进入单位链 / PG 无法规划保持整句链 / MySQL 历史来源判定不变”3 项，合计 73 项通过；未执行真实 PostgreSQL 发布验收。
