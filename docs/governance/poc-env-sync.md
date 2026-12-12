# POC 环境同步方案（设计稿）

> 状态：已实现后端与页面（2026-12-03）。
> 范围：生产（PROD）已验证的 DDL 如何按项目组汇总到 POC 发布单并执行；POC 的 DML 如何由开发通过控制台 / OpenAPI 自行维护；表结构巡检如何覆盖 POC。
> 结论先行：DDL 采用"生产发布语句成功钩子 → 项目组 POC 发布单 → 外部接口按顺序执行"的事件驱动模型；POC 发布单由生产执行触发创建，不按固定时间生成；DML 不自动重放，开放为人工维护；结构一致性由"同步 + 巡检"共同保证。

---

## 1. 背景与目标

现网环境角色：

| 角色 | 用途 | 当前治理 |
|---|---|---|
| PRE（预发） | DDL 预执行、验证 | `dm_db_pair` pre 侧；控制台 DDL 被拦截，必须走工单 |
| PROD（生产） | 正式执行 | 发布单执行，逐语句 `exec_status` |
| POC | 演示 / 联调 / 预生产验证 | 无自动同步机制，结构靠人工对齐 |

目标：

1. POC 的表结构始终与生产对齐，且对齐过程可追溯、可重跑、失败可见。
2. POC 的库内数据由开发自行维护，不经过发布单。
3. 结构差异能被巡检发现，并区分"预期差异（待同步）"与"意外差异（有人手工改过）"。

非目标：

- 不让 POC 成为生产数据的完整镜像（DML 不自动重放，数据一致性不做保证）。
- 不把 POC 的写入纳入审批流。

---

## 2. 现状盘点（代码事实）

### 2.1 环境与配对

- `dm_db_pair` 固定两侧：`preDsId / preDbName` 与 `prodDsId / prodDbName`（`DmDbPairDO`）。没有第三侧，也没有"环境角色"枚举。
- 控制台对"治理型预发库"有硬拦截：当前库命中已启用 pair 的 pre 侧时，DDL 直接拒绝并提示走工单，DML 放行（`ConsoleQueryService.java:588-640`）。
- 环境级只读开关：`dm_allow_all_statements`（`EnvParamKeys`）。值为 `true` 时拒绝所有非 READ 行为（`ConsoleQueryService.java:653-669`）。

### 2.2 工单与发布单

- 工单只有两种类型：`PRE_DDL` 与 `PROD_DML`（`GovTicketV2ServiceImpl.validateTicketType`）。
- `PROD_DML` 必须是纯 DML；`PRE_DDL` 允许 DDL + DML 混合（`GovTicketV2ServiceImpl.java:2581-2587`）。
- `PRE_DDL` 只能 `DIRECT`，在 pre 库执行，成功后以 `FINISHED` 进入台账，可被合并进发布单。
- 发布单明细 `dm_prod_release_stmt` 冻结了 `sqlContent / hash / seq / sourceTicketId / sourceStmtId / execStatus`，有 `uk_source_stmt` 与 `uk_execution_key`。
- 逐语句结构：`dm_prod_release_stmt_segment` 保存 `sqlText / type / stmtIndex / idempotent / status / error`；`type` 是执行策略（`AUTOEXEC / GHOST / DML_BATCH`），不是 SQL 类型。
- SQL 类型判定复用 `GovStmtSplitServiceImpl.isDdlType / isDmlType`。
- 生产发布语句终态由 `AutoExecServiceImpl.advanceReleaseChainUnderLock` 统一收口（AUTOEXEC 回调与 GHOST 终态都走这里）。

### 2.3 表结构巡检

- 现有 `SchemaPatrolService` 按 `dm_db_pair` 比对 pre / prod，分类 `ONLY_PRE / ONLY_PROD / MISMATCH`，解释分类 `EXEMPT_ACTIVE / PENDING_RELEASE / UNEXPLAINED`。
- 它强绑定 pre/prod 两端与"pre 领先"的语义，**不复用**到 POC。
- POC 巡检是独立实现：以绑定表为数据源，方向固定 `PROD → POC`，只读、只报告。

### 2.4 执行鉴权

控制台 SQL 执行（`ConsoleQueryService.specialCheck`）的链路：

1. 角色 `DM_QUERY_CONSOLE`；
2. 数据源级 `DM_DAUTH_QUERY`；
3. SQL 解析后的对象级授权（READ / DML / DDL 等标签）；
4. 治理 V2 拦截（pair pre 侧 DDL 拒绝；按**库名**匹配映射——PG 取 `levels` 的 Catalog(database)，MySQL 取库名 Schema，PG 四级里的 schema 不参与匹配）；
5. 环境只读参数、规则检查与改写；
6. 审计写入 `dm_exec_sql_audit`。

OpenAPI `/api/open/query/syncQuery` 走同一条链路：AK 解析出 `uid / puid` 后进入 `ConsoleQueryService`。

---

## 3. 总体方案

```
PRE 工单 ──> 台账 ──> 生产发布单执行（逐语句 SUCCESS）
                              │
                              │ 语句成功钩子（以生产为准、同事务、失败隔离）
                              ▼
              A 项目组 POC 发布单（COLLECTING，首条命中语句创建）
                              │ 后续 A 组语句持续追加
                              │ 服务发版时外部接口传入 releaseId / projectGroupId
                              ▼
              POC 目标（语句 / 目标级台账，失败即停可续跑）
                              │
                              ▼
                   表结构巡检（PROD → POC）
                              │
                   PENDING_SYNC / UNEXPLAINED

开发 ──控制台 / OpenAPI──> POC（只授 DML，不授 DDL）
```

三条原则：

1. **结构只走同步**：POC 的 DDL 只能由 POC 发布单执行；开发不授 DDL 标签。
2. **数据只走人工**：DML 不自动重放，由开发用控制台或 OpenAPI 维护。
3. **以生产为准**：只采集生产发布单里**实际执行成功**的语句；PRE 工单里未进入生产的语句不会出现在 POC。

事件驱动相比"按水位扫发布单"的收益：

- 采集顺序天然等于生产执行顺序，不需要推断发布单是否 DONE、是否乱序；
- 不依赖 `release_id` 水位，不会出现低 id 发布单落到水位之下的漏同步；
- 发布单按项目组聚合，服务发版时只执行对应项目组的单，其他组继续累积；
- 生产执行成功后立即入单，POC 发布单与生产事实之间没有扫描延迟。

代价与约束：

- 钩子在生产发布单完成事务内执行，必须失败隔离，绝不能影响生产；
- 采集只发生在"语句实际成功"的收口点，管理员强制标记成功不在采集范围内（由巡检兜底）。

---

## 4. 项目组 POC 发布单

### 4.1 采集钩子

- 位置：`AutoExecServiceImpl.advanceReleaseChainUnderLock(release, stmt, stmtSuccess, uid)`，`stmtSuccess=true` 时调用 `PocReleaseCaptureService.captureQuietly(release, stmt)`；`ProdReleaseServiceImpl.recoverStaleExecutingRelease` 在回调丢失后的补偿收口点同样调用。
- 触发源是**生产发布单执行**，不是 PRE 工单执行。PRE 工单只用来识别"这条语句是 DDL"（`ticketInfo.ticketType = PRE_DDL`）；PRE 里没有进入生产执行、或生产执行失败的语句不会被采集。
- 过滤条件：发布单语句命中至少一条启用中的 POC 映射（`source_ds_id + source_db_name + ENABLED`）。映射只回答"这条生产 DDL 是否属于 POC 同步范围"，不再要求先建逻辑库。
- 项目组取值：优先 `release.projectGroupId / projectGroupName`，为空时退回 `release.projectId / projectName`；两者都为空则跳过并记日志。建单时同时快照 `release.projectId / projectName` 作为发布单的归属项目。
- 幂等：`dm_poc_release_stmt` 唯一键为 `(release_stmt_id, revision)`，重复回调 / sweep 重放不会重复入单；同一生产语句执行一次只入单一次，执行时再按源库匹配到的全部启用映射逐个目标执行。
- 隔离：`captureQuietly` 捕获所有异常只记日志；钩子不改变生产语句状态、不抛错。
- 同事务：采集写与生产语句终态同一事务提交；采集失败只影响 POC，不影响生产。若 POC 表异常导致数据库事务不可用，属于数据库级故障，生产同样无法完成，不在业务隔离范围内。

### 4.2 创建与复用规则

- 按项目组隔离：每个项目组各自一张 `COLLECTING` 单，互不混单；建单时快照首条入单生产发布单的 `project_id / project_name` 作为该 POC 单的归属项目。
- 懒创建：某个项目组的生产发布语句成功、且命中 POC 绑定时，若该组没有 `COLLECTING` 单则当场创建（`release_no = POC-G<groupId>-<yyyyMMdd-HHmmssSSS>`，同时写 `active_key = puid:groupId`）。
- 持续追加：只要该组单还是 `COLLECTING / READY / PARTIAL`（即尚未成功执行完），之后该组所有命中语句都追加到这张单。
- 执行关闭：单被执行进入 `EXECUTING` 时清空 `active_key`，本次执行结束后该组没有在途单；下一次生产语句成功会重新开一张新单。
- 唯一约束：`active_key` 上建唯一索引，靠它保证同组同时只有一张在途单（MySQL 允许多个 NULL，历史单不受影响）。
- 不按时间触发：没有任何定时器创建发布单；`PocReleaseScheduler` 只负责每分钟刷新开关 `pocSyncEnabled`（默认 true），关闭后钩子不再入单。
- 执行时机由服务发版决定：发版流程调用执行接口，只执行对应项目组的单；其他组继续累积，直到各自发版。

### 4.3 数据模型

```sql
dm_poc_release             -- 项目组 POC 发布单
  id, primary_uid, project_id, project_name, release_no, project_group_id, project_group_name, active_key,
  period_start, period_end, -- 可空，项目组模型下不再使用
  status,                  -- COLLECTING / READY / EXECUTING / PAUSED / PARTIAL / DONE / CANCELLED
  created_by, started_at, finished_at, error, gmt_create, gmt_modified
  UNIQUE (primary_uid, release_no), UNIQUE (active_key)  -- active_key = puid:groupId，执行时清空

dm_poc_release_stmt        -- 采集的生产语句
  id, poc_release_id, primary_uid,
  release_id, release_stmt_id, source_ticket_id,
  prod_ds_id, prod_db_name, seq,
  sql_content, sql_hash, revision, status, error, remark, operated_by, executed_at
  UNIQUE (release_stmt_id, revision)  -- 采集幂等键

dm_poc_release_unit        -- 执行时拆分出的语句单元
  id, poc_release_stmt_id, stmt_index, sql_text, sql_hash,
  ddl, skip_reason, status, error, executed_at
  UNIQUE (poc_release_stmt_id, stmt_index)

dm_poc_release_unit_target -- 一条生产库可映射多个 POC 目标，逐目标台账
  id, unit_id, binding_id, target_ds_id, target_db_name,
  status, error, executed_at
  UNIQUE (unit_id, binding_id)
```

POC 映射与默认库映射一样，直接做源库 → 目的库，不再引入逻辑库：

```sql
dm_poc_sync_binding
  id, primary_uid, source_ds_id, source_db_name, source_schema_name,
  target_ds_id, target_db_name, target_schema_name, status, remark
  UNIQUE (primary_uid, source_ds_id, source_db_name, target_ds_id, target_db_name)
```

`source_schema_name` / `target_schema_name` 是 PostgreSQL 的可选命名空间，空串表示不指定（MySQL 族不使用）。唯一键仍是库级：发布单执行时按 `prodDsId + prodDbName` 匹配绑定，控制台 PRE 侧拦截、工单匹配也都按数据源 + 库名查找映射，库级唯一才能保证这些查找不产生二义性；因此一个绑定只携带一个 schema。若同一库下需要巡检多个 schema，目前需要分别建立不同库映射（或后续把路由改为 schema 感知后再放开唯一键）。

两种映射的生效位置不同：`dm_db_pair` 用于工单提交与 PRE 侧拦截；`dm_poc_sync_binding` 用于匹配生产发布单执行成功的 DDL 是否进入对应项目组的 POC 发布单，并决定执行时的 POC 目标。映射由管理员通过控制台接口/页面配置；POC 目标不得是启用中 `dm_db_pair` 的 pre 侧。

### 4.4 语句拆分

- 采集只存发布语句原文，不在生产执行链路里解析 SQL；
- 执行开始时（进入 `EXECUTING` 后、执行第一条语句前）先按 `prodDsId` 的方言调用 `QueryAnalysisService.analysisSplitStream` 把**整张单的全部语句**拆分为执行单元，结果落入 `dm_poc_release_unit`，与生产发布单"先有计划再执行"的形态一致；拆分失败只把该语句置 `FAILED`，执行走到该语句时停止；
- 只执行纯 DDL（类型集合只含 DDL）；纯 DML 记 `SKIPPED / DML`，DDL+DML 混合段记 `SKIPPED / MIXED_STATEMENT`，事务控制等其它语句记 `SKIPPED / NOT_DDL`；DML 不重放，POC 数据由开发自行维护；
- 不经过 `GovStmtSplitService` 的全量/全否校验：一条 PRE_DDL 中夹带事务语句不会让整条采集失败；
- 拆分失败 → 该发布语句 `FAILED`，发布单在该语句处停止。

### 4.5 执行

- 入口：OpenAPI `POST /api/open/pocsync/execute`，或控制台 `/api/entry/pocSync/release/execute`；**仅主账号 / 维护人**。
- 参数：`releaseId` 指定具体发布单，或 `projectGroupId` 由后端按创建顺序依次执行该组全部未完成发布单（`COLLECTING / READY / PARTIAL`，单次最多 20 张）；发版流程只需要传项目组 ID。被管理员暂停（`PAUSED`）的单不参与项目组批量执行，只通过 `releaseId` 启动或单元修改后的自动续跑恢复。
- 执行体：异步线程；状态 CAS 从 `COLLECTING / READY / PAUSED / PARTIAL` 进入 `EXECUTING` 并清空 `active_key`，同一张单同时只允许一个执行体。
- 暂停：`POST /api/entry/pocSync/release/pause`（仅主账号 / 维护人）把 `EXECUTING` CAS 为 `PAUSED`；执行体在每条语句、每个执行单元前复查状态，发现已不是 `EXECUTING` 即退出且不回写 `DONE / PARTIAL`，已成功的单元 / 目标全部保留；再次调用执行接口即从暂停处继续。
- 语句超时：POC DDL 是后台重放，不走控制台交互查询的 30 秒超时；`PocSyncSqlExecutor` 通过 `WsQueryFO.queryTimeoutSec`（内部字段，不入客户端协议）把每条语句的 `Statement.setQueryTimeout` 设为 `pocSyncStatementTimeoutSeconds`（默认 **1800 秒**，最大 7200，配置非法回退默认值），执行线程等待该时长 + 60 秒。超时仍会由驱动取消语句，失败信息为 `Statement cancelled due to timeout or client request`，按失败即停处理。
- 顺序：
  1. 发布单内按 `dm_poc_release_stmt.id` 升序（即生产成功入单顺序）；
  2. 语句内按 `stmt_index` 升序；
  3. 语句的 `prodDsId + prodDbName` 匹配到的全部启用 POC 目标，按绑定 id 升序。
- 每执行成功一个（unit, target）立即写 `SUCCESS`；再次触发时跳过已成功目标，只补失败或未执行的部分。
- 全部语句成功 → `DONE`；任一失败 → `PARTIAL` 并停止。

### 4.6 gh-ost / DML_BATCH

- GHOST 段：发布语句原文就是 `ALTER`，POC 直接执行 `ALTER`，不重放 gh-ost 流程，不产生 ghost 表；
- DML_BATCH 段：属于 DML，按规则跳过并记录原因；
- 不读取 `dm_prod_release_stmt_segment` 重放策略，只以 `sql_content` 拆分结果为准。

### 4.7 失败与续跑

- 遇错即停：失败语句之后的语句不再执行，避免 POC 停在更深的不一致状态；
- 失败原因写 `dm_poc_release_unit.error` 与所在 target 行，发布单写汇总 `error`；
- 人工修复 POC（如手工补列）后可再次调用执行接口：已成功目标不重跑，失败语句重试；
- 不自动改写 SQL（加 `IF NOT EXISTS` 属于语义变更），不自动跳过失败；
- 执行单元操作（仅主账号 / 维护人，发布单处于 `EXECUTING` 时需先暂停）：
  - **修改执行单元**：只允许 `PENDING / FAILED` 单元；替换内容必须是拆分后的**单条 DDL**，保存后重置为 `PENDING`、清空错误与执行时间；失败的 POC 目标会按新 SQL 重跑，已成功目标不重复执行；
  - **删除执行单元**：只允许 `PENDING / FAILED` 单元；单元行保留为 `DELETED` 墓碑（保证按语句重新拆分时不会复活该下标），逐目标台账删除；
  - **自动续跑**：单元修改 / 删除完成后，若发布单因失败处于 `PARTIAL` 或已被暂停（`PAUSED`），后端立即 CAS 回 `EXECUTING` 并自动继续执行该工单；其他状态不自动启动；
- 单语句操作（仅主账号 / 维护人）：
  - **重试该语句**：把该语句及其失败单元 / 失败目标重置为 `PENDING`，以发布单级 `EXECUTING` 锁异步重跑，已成功的目标不重复执行；结束后按全部语句状态回写 `DONE / PARTIAL`；
  - **标记已存在**：确认变更已在 POC 目标存在，语句置 `APPLIED` 并记录操作人 / 备注，之后永不执行，不再阻塞发布单；若发布单已是 `PARTIAL`，回算后可直接变 `DONE`；
  - **忽略该语句**：已知差异、决定不同步，语句置 `IGNORED`，其余同上；
  - `APPLIED / IGNORED` 会让执行器整条跳过；对未执行的语句再次发起修订，会覆盖该人工状态（见 §4.9）。

### 4.8 幂等

- 采集：`(release_stmt_id, revision)` 唯一（同一生产语句的同一修订只入单一次）；
- 拆分：`(poc_release_stmt_id, stmt_index)` 唯一；
- 执行：`(unit_id, binding_id)` 唯一，成功行永久跳过；
- 发布单执行：状态 CAS 保证同一时刻只有一个执行体；单语句重试复用同一把锁；
- 在途单：`active_key = puid:groupId` 唯一，保证同组同时只有一张单，执行时清空后下一轮重新开单。

### 4.9 修订与重新采集

生产语句被修订后会再次执行，成功钩子拿到的 `sql_content / hash` 与已采集内容不同时：

- 按 `hash` 判断是否真的变化，相同则直接忽略（重复回调幂等）；
- 该生产语句的最新采集行尚未 `SUCCESS`（`PENDING / FAILED / APPLIED / IGNORED`）：**原地刷新** `sql_content / sql_hash`，重置为 `PENDING`，清空备注与操作人，并删除该语句冻结的 `dm_poc_release_unit / dm_poc_release_unit_target`，下次执行按新 SQL 重新拆分；
- 最新的采集行已 `SUCCESS`（POC 已应用旧版本）：**作为新修订入单**，`revision = 上一版 + 1`，写入该组当前在途单（没有则新建一张），下一轮服务发版执行；
- 唯一键为 `(release_stmt_id, revision)`，同一语句的多个版本可共存，历史修订保留追溯。

### 4.10 通知与保留清理

通知（复用平台场景化告警通道，发送到租户已启用的 IM 机器人）：

- **POC 发布单执行失败**：发布单进入 `PARTIAL` 时发一次，包含项目组、发布单号、失败原因与人工处理入口说明；
- **巡检发现未解释差异**：巡检完成且 `unexplainedCount > 0` 时发一次，包含巡检编号与差异项数；
- @ 人：附带租户主账号与其维护人的钉钉 userId（`dm_auth_user.dingtalk_user_id`），DingTalk 机器人按 `atUserIds` 精确 @；其他 IM 提供方忽略该字段（其用户 id 体系不同），仍广播到全部启用机器人；
- 开关：总开关 `pocNotifyEnabled`、场景开关 `pocNotifyReleaseFailed` / `pocNotifyPatrolDrift`（均默认 true）；平台开关 `alertPushEnable` 仍然生效；
- 发送重试：平台告警通道按 `alertPushMaxAttempts`（默认 1，最大 3）对单个机器人重试，失败只记日志，不影响执行 / 巡检。

保留清理（`PocRetentionService`，每小时 tick、每天最多执行一次）：

| 配置 | 默认 | 行为 |
|---|---|---|
| `pocRetentionEnabled` | true | 关闭后不清理 |
| `pocReleaseRetentionDays` | 180 | 删除 `DONE / CANCELLED` 且 `gmt_modified` 超过 N 天的发布单，子表按 target → unit → stmt 顺序删除 |
| `pocPatrolRetentionDays` | 90 | 删除非 `RUNNING` 且超过 N 天的巡检 run 及其 item |

在途 / 执行中的发布单与运行中的巡检永不清理。

---

## 5. 表结构巡检（PROD → POC）

### 5.1 数据源与方向

- 巡检对象 = 每条启用中的 POC 绑定：`source_ds/db` 为基准（PROD），`target_ds/db` 为被检查方（POC）；
- 只调用元数据读取（`DsSchemaService.listLeaf / realTimeFetchSelectObject`），绝不执行 DDL/DML；
- 与 pre/prod 巡检完全独立，不共享 run/item 表与解释逻辑。

### 5.2 差异分类

| 分类 | 含义 | 对齐动作 |
|---|---|---|
| `ONLY_PROD` | 生产有、POC 没有 | 在 POC `CREATE TABLE` |
| `ONLY_POC` | POC 有、生产没有 | 在 POC `DROP TABLE`（仅生成 SQL，不执行） |
| `MISMATCH` | 两边都有、结构不同 | 生成 `ALTER` 使 POC 对齐生产 |

### 5.3 解释分类

- `PENDING_SYNC`：该表出现在任一未完成 POC 发布单的未成功语句中（`status != SUCCESS`），或出现在仍在执行/待执行的生产发布单中（即将被钩子采集），引用列为发布单号；
- `UNEXPLAINED`：找不到未完成语句解释，视为有人手工改过 POC 或采集遗漏，需要人工核查。

只在未完成发布单中找解释，`DONE` 单内的失败语句不会留下永久豁免。

### 5.4 运行与限流

- 手动：控制台页面"立即巡检"，主账号 / 维护人；
- 自动：每周一次，遵循统一巡检排期 `PatrolSchedule`——每周日 22:00 先执行 PRE↔PROD 巡检，确认其不再 `RUNNING`（或 PRE↔PROD 巡检被关闭）后，再按租户启动 PROD↔POC 巡检；同一周内每个租户最多一次 AUTO 巡检，同租户同时只有一个 `RUNNING`；
- 顺序保障：POC 巡检每 10 分钟 tick，发现 PRE↔PROD 的当周 AUTO 巡检仍在运行就继续等待；若 PRE↔PROD 关闭或当周未启动，则在周日 22:00–周一 06:00 的排期窗口内兜底执行，避免阻塞；
- 单绑定公共表比对上限 `pocPatrolTableLimit`（默认 2000），表间 `pocPatrolSleepMs`（默认 50ms）；
- run / item 落 `dm_poc_patrol_run / dm_poc_patrol_item`，页面可查看差异 JSON 与对齐 SQL；
- 停止：列表页 `RUNNING` 行对主账号 / 维护人显示「停止」，调用 `POST /api/entry/pocSync/patrol/stop`（`runId`）。本进程已提交的任务（执行中或排队中）收到停止指令后置 `CANCELLED`，在下一个绑定 / 表检查点退出，已采集的差异明细保留；上一个进程遗留的 `RUNNING` 孤儿行同步置 `CANCELLED`，不再永久挡住新巡检。返回 `STOPPING / STOPPED / NOT_RUNNING`；
- 对齐 SQL 按方言选择构建器：MySQL 族用 `SchemaAlignSqlBuilder`，PostgreSQL 族用 `SchemaAlignSqlBuilderPg`；方向为 POC ← PROD，只用于人工修复；物理列顺序不算结构差异（指纹与差异 JSON 按列名排序），MySQL 生成的 `ADD/MODIFY COLUMN` 不带 `FIRST/AFTER`，与 PRE↔PROD 一致。PG 脚本使用绑定上的 `target_schema_name` 限定对象；数组修饰符、表达式索引、部分索引、INCLUDE 列（PG 11+）、部分/表达式唯一索引（生成 `CREATE UNIQUE INDEX`）均可从新快照还原，无法还原的结构（identity / 生成列定义变更、表持久性变更、分区父表/子表、SUBSTRING 前缀索引）以 `-- [UNSUPPORTED]` 注释加原因落库。

### 5.5 巡检日志

PRE↔PROD 与 PROD↔POC 巡检统一使用独立 logger `patrol-logger`，日志写入 `${app.logPath}/patrol.log`（按天 + 128MB 滚动，保留 30 天），`additivity=false`，不再混入主日志 / 控制台。

日志内容按“库映射 + 表”记录，便于排查具体卡点：

- run 启动：run、触发方式、pair / binding 总数、触发人；
- 每条库映射开始：pair / binding、源侧数据源与库名、目标侧数据源与库名；
- 两侧表清单统计：两侧环境名、源表数、目标表数、单侧表数、公共表数；
- 每张表一行：`run / pair|binding / 两侧环境 / 源库 -> 目标库 / 表名 / 库内进度 i/N / 差异类型`（一致记 `NONE`）；
- 每条库映射完成：当前进度 `x/y`、差异项数、未解释数；整体完成时记录最终状态与失败原因。

巡检线程（`SchemaPatrol-exec-*` / `SchemaPatrolTick-*` / `PocPatrol-*` / `PocPatrolTick-*`）上由共享数据源会话 / 资源管理器产生的 INFO 噪音由 `PatrolLogQuietFilter`（logback turboFilter，见 `cgdm-console` 的 `component/log`）丢弃，WARN/ERROR 仍保留在主日志；`patrol-logger` 的输出不受影响。

`PatrolLogQuietFilterRegistrar` 在 Spring 启动时把该过滤器注册到当前 logback 上下文（已存在则跳过），因此**控制台 / 主日志的噪音抑制不依赖磁盘上的 `conf/logback.xml`**，旧部署升级后无需手工改 conf 即可生效。`package/pkg/{console,alone}/logback.xml` 与 `backend/clouddm-boot/boot-{console,alone}` 下的同名文件仍需保持同步：巡检日志写入独立 `patrol.log` 的 appender / logger 路由来自该文件，缺巡检 appender 时 `patrol-logger` 的输出会退回主日志；升级已有部署时应一并替换 `conf/logback.xml`（持久化 conf 不会被新包自动覆盖）。

---

## 6. 权限与审计

### 6.0 查看与操作分离

| 动作 | 权限 |
|---|---|
| 查看发布单 / 语句 / 拆分 / 目标结果 / 巡检差异（含生成对齐 SQL、导出 CSV） | 任何已登录租户账号（页面与 OpenAPI 查询接口均不要求管理员） |
| 执行发布单、暂停发布单、修改 / 删除执行单元、单语句重试、标记已存在、忽略语句、立即巡检 / 停止巡检 | 仅主账号（`PRIMARY_ACCOUNT`）/ 维护人（`isMaintainer`） |
| POC 库映射的新建、修改、删除 | 仅主账号 / 维护人 |
| 执行中的报错处理 | 由管理员在页面对失败的执行单元修改或删除（发布单随即自动续跑），也可对失败语句重试、标记已存在或忽略；普通用户只能看，不能操作 |

服务端是权限的最终裁决点：列表 / 查询接口对所有 `DM_QUERY_CONSOLE` 账号开放，所有写操作与执行入口在 service 内调用 `PocSyncAuth.requireAdmin`。前端只是按同一规则隐藏按钮、放开页面入口（路由不再要求 `primaryOrMaintainerOnly`，菜单对所有 Web 用户可见）。

### 6.1 POC DDL 执行主体

- 执行时以租户主账号 `puid` 走控制台 SQL 执行链路（`ConsoleQueryService`），因此天然写 `dm_exec_sql_audit`；
- 触发人记录在发布单 `started_at` 语义之外，由外部接口的 AK 所属账号通过执行接口校验；单内不重复存触发人；
- 不需要审批流：重放的是已经审批且生产执行成功的内容。

### 6.2 DML 开放给开发

通过数据权限而不是新功能实现：

| 项 | 配置 |
|---|---|
| 角色 | `Developers`（内置已包含 `DM_QUERY_CONSOLE`） |
| 数据源/对象授权 | `DM_DAUTH_QUERY` + `DM_DAUTH_DML`；**不授** `DM_DAUTH_DDL` |
| 环境只读参数 | `dm_allow_all_statements` 保持 `false` |
| 治理拦截 | POC 不加入 `dm_db_pair` pre 侧 |
| 审计 | `dm_exec_sql_audit` 已有 queryId / 状态 / 影响行数 / SQL 摘要 |

### 6.3 OpenAPI 的 DML 执行（事实核对）

结论：**OpenAPI 现在就能执行 DML，不需要新端点，只需要授权配置。**

链路：`OpenApiSessionManager` 用 AK 查出账号 → `QueryApi.syncQuery` 的 `@RequestAuth(DM_QUERY_CONSOLE)` → `ConsoleQueryService.specialCheck` 的完整授权链。实际约束：

1. 自动提交：OpenAPI 会话固定 `autoCommit=true`，不支持 `BEGIN/COMMIT/ROLLBACK`；
2. 同步等待 54 秒，超时不取消后台查询；
3. `queryString` 上限 2 MB，请求体 10 MB，结果 3000 行 / 200 MB；
4. `queryForce=false` 时告警级规则会被拦截；
5. 若目标库命中 pair pre 侧，DDL 被拒绝、DML 放行；
6. 不授 `DM_DAUTH_DDL`，从权限层封住结构变更。

---

## 7. 风险与取舍

| 风险 | 说明 | 处理 |
|---|---|---|
| POC 数据长期偏离生产 | DML 不重放 | 明确 POC 为"结构镜像"；需要时定期脱敏重建 |
| 手工 DDL 绕过同步 | 主账号/DBA 仍可改 POC | 巡检 `UNEXPLAINED` 告警 |
| 钩子影响生产 | 采集写异常 | `captureQuietly` 全捕获；采集表独立；不改变生产状态 |
| 破坏性 DDL | 生产验证过的 `DROP/TRUNCATE` 会在 POC 生效 | 保持同步；POC 独有对象由巡检报 `ONLY_POC` |
| 半批次失败 | POC 停在中间态 | 遇错即停 + 逐目标台账 + 巡检 |
| 发布单修订 | `sql_content/hash` 变化 | 钩子按 hash 识别修订：未执行则原地刷新并清空拆分台账；已执行则作为下一修订入单（见 §4.9） |
| 大表 DDL 阻塞 POC | 直接 `ALTER` 可能锁表 | POC 可接受锁表；必要时人工改用 gh-ost |

---

## 8. 验收标准

1. 生产发布语句 `SUCCESS` 后，该项目组的在途 POC 发布单出现对应记录；若该组没有在途单则当场新建一张，来源发布单 / 语句 / 生产库可追溯，发布单记录归属项目与语句添加时间；
2. 不同项目组各自一张单、互不混单；同组在途单未执行前新语句持续追加，执行后再有语句会开新单；
3. 外部接口按发布单内顺序执行，只执行纯 DDL；纯 DML 单元记 `SKIPPED / DML`，混合段记 `SKIPPED / MIXED_STATEMENT`，其它非 DDL 记 `SKIPPED / NOT_DDL`；
4. 执行开始时先完成整单拆分，执行单元计划先于第一条语句存在；执行失败即停，再次调用从失败处继续，已成功目标不重复执行；
5. 管理员可暂停 `EXECUTING` 的发布单，暂停后不再继续调度并保留全部台账，再次执行即续跑；非执行中状态调用暂停被拒绝；
6. 失败单元可由管理员修改（单条 DDL）或删除，操作后发布单自动续跑；已成功 / 已跳过的单元不允许修改或删除；删除的单元不会因重新拆分而复活；
7. 非主账号 / 维护人调用执行、暂停、单元修改 / 删除接口被拒绝；
8. 巡检能区分 `PENDING_SYNC` 与 `UNEXPLAINED`，并给出 POC 方向对齐 SQL；
9. 所有 POC DDL 执行都能在 `dm_exec_sql_audit` 中定位。

---

## 9. 实施记录（2026-12-03）

### 9.1 数据模型

- `V202612030001__poc_env_sync`：POC 绑定、旧的 task/stmt 表（水位引擎已被事件驱动替代，表保留未使用）；
- `V202612030002__poc_weekly_release`：`dm_poc_release / dm_poc_release_stmt / dm_poc_release_unit / dm_poc_release_unit_target / dm_poc_patrol_run / dm_poc_patrol_item`（脚本名沿用创建时的周度叫法，表结构已由下一条迁移调整）；
- `V202612030003__poc_release_project_group`：`dm_poc_release` 增加 `project_group_id / project_group_name / active_key`，`period_start / period_end` 改为可空，`active_key` 唯一；
- `V202612030004__poc_release_stmt_revision`：`dm_poc_release_stmt` 增加 `revision / remark / operated_by`，唯一键改为 `(release_stmt_id, logical_db_id, revision)`；
- `V202612030005__poc_binding_direct_and_project`：移除 `dm_poc_sync_logical_db` 与 `logical_db_id` 列，`dm_poc_sync_binding` 唯一键改为 `(primary_uid, source_ds_id, source_db_name, target_ds_id, target_db_name)`；`dm_poc_release_stmt` 唯一键改为 `(release_stmt_id, revision)`；迁移前先收敛旧逻辑库模型下的重复绑定与重复采集行（保留最早一条，并清理其拆分 / 目标子表）；`dm_poc_release` 增加 `project_id / project_name`；
- `V202612060001__pg_schema_names`：`dm_db_pair` 增加 `pre_schema_name / prod_schema_name`，`dm_poc_sync_binding` 增加 `source_schema_name / target_schema_name`，均为 `NOT NULL DEFAULT ''`；唯一键不变（库级），详见 rollout-runbook §3.4.5；
- `V202612060002__release_stmt_schema`：`dm_prod_release_stmt` 增加 `prod_schema_name`（`NOT NULL DEFAULT ''`），合并 / 退回重提时从映射带出，供发布结构 diff 构造四级 levels。

### 9.2 采集与执行

- `PocReleaseCaptureService`：生产语句成功钩子、PRE_DDL 内容过滤、按项目组解析在途单（`active_key`）、按生产库匹配映射、按 hash 幂等入单、修订识别（原地刷新 / 新修订入单）、建单时快照归属项目；
- `PocReleaseService`：按 `releaseId` 或 `projectGroupId` 执行、发布单列表按在途 / 完结分组、懒拆分、按生产库匹配 POC 目标、逐语句/逐目标执行、失败即停与续跑、执行时清空 `active_key`；单语句重试 / 标记已存在 / 忽略；
- `PocReleaseScheduler`：仅刷新 `pocSyncEnabled` 开关，不再创建发布单；
- `PocNotifyService`：发布单失败与巡检未解释差异的 IM 告警（场景化告警通道）；
- `PocRetentionService`：发布单 / 巡检历史按天数清理；
- `PocSyncSqlExecutor`：沿用控制台执行链路，以租户主账号执行并写审计。

### 9.3 巡检

- `PocPatrolService`：PROD → POC 表结构比对、`PENDING_SYNC / UNEXPLAINED` 解释、按映射筛选明细与对齐 SQL、自动/手动 run；前端两个巡检 Tab 的列表、详情、分页、差异 JSON、对齐 SQL 与 CSV 导出保持一致；
- `PatrolSchedule`：PRE↔PROD 与 PROD↔POC 共用的每周排期——周日 22:00 启动 PRE↔PROD，完成后（或 PRE↔PROD 关闭/当周未启动的兜底窗口）再启动 PROD↔POC；原 `govSchemaPatrolIntervalMinutes` / `pocPatrolIntervalMinutes` 间隔配置不再使用。

### 9.4 接口与页面

控制台 `/api/entry/pocSync/*`（查询开放给 `DM_QUERY_CONSOLE`，写操作与执行在 service 内要求主账号/维护人）：

- `binding/list|create|update|delete`
- `release/list|stmts|units|targets|execute|pause`（`release/list` 支持 `releaseId` 单张查询与 `statusScope=OPEN|CLOSED` 分组，单张查询用于按执行返回的发布单 ID 轮询状态）
- `release/unit/update|delete`（修改单条 DDL 执行单元 / 删除执行单元，修改或删除后自动续跑）
- `release/stmt/retry|markApplied|ignore`
- `patrol/runs|runs/count|bindings|items|items/count|alignSql|runNow|stop`

OpenAPI（AK/SK；查询任何账号可用，`execute` 要求主账号/维护人）：

- `POST /api/open/pocsync/execute`，请求体 `{releaseId}` 或 `{projectGroupId}`
- `POST /api/open/pocsync/releases`、`POST /api/open/pocsync/release/stmts`
- `POST /api/open/pocsync/patrol/runs`、`POST /api/open/pocsync/patrol/items`

前端信息架构：

- 主菜单「POC 同步」：`/manager/pocSync`，按「在途发布单 / 完结发布单」两个 Tab 展示，列表标注归属项目，语句明细展示添加时间；语句 / 拆分 / 目标详情任何登录账号可见；执行 / 暂停、执行单元修改 / 删除（失败或待执行单元，保存后发布单自动续跑）、语句重试 / 标记已存在 / 忽略仅管理员可见；
- 主菜单「表结构巡检」：`/manager/schemaPatrol`，两个 Tab——「PRE ↔ PROD」用原有 pre/prod 巡检，「PROD ↔ POC」用 POC 巡检；两边列表、详情分页、库映射筛选能力一致，明细行点击「差异」弹窗展示差异 JSON 与单条对齐 SQL；整体对齐 SQL 与 CSV 导出保留；任何登录账号可查看结果、生成对齐 SQL、导出 CSV、查看差异明细；手动巡检 / 停止仅管理员可见；每个 Tab 的「立即巡检」只跑本 Tab 的映射集合（PRE↔PROD 走 `dm_db_pair`，PROD↔POC 走 `dm_poc_sync_binding`），互不影响；
- 管理菜单「库映射」：`/manager/dbPair`，两个 Tab——「PRE ↔ PROD」为提交工单使用的原有库映射列表，「PROD ↔ POC」为生产库 → POC 库的直接映射（增删改仍仅管理员）；两个 Tab 各自展示独立数据与说明，不复用对方列表；
- 巡检只读接口（`govPatrol/runs|runDetail|alignSql`、`pocSync/patrol/*`）对所有 `DM_QUERY_CONSOLE` 账号开放，`runNow` / `stop` 在控制器内做管理员校验。

### 9.5 尚未落地

- 通知送达结果的持久化与重发（当前按 `alertPushMaxAttempts` 同步重试，不落送达表）；
- 多租户场景下维护人按租户精确过滤（当前按主账号 `parentId` 过滤，单租户部署下等价）。

### 9.6 执行单元人工干预与暂停（2026-12-10）

- `PocReleaseService`：执行开始时先为整张单的全部语句建执行单元计划（拆分失败只置该语句 `FAILED`，执行到该语句时停止）；执行体在每条语句 / 每个单元前复查发布单状态，`PAUSED` 后退出且不回写终态；`finish()` 发现已被暂停时不覆盖 `PAUSED`；新增 `pause`、`updateUnit`、`deleteUnit`，单元修改 / 删除后对 `PARTIAL / PAUSED` 单自动续跑；
- 单元状态新增 `DELETED` 墓碑：`ensureUnits` 见到墓碑时按语句重新拆分但跳过已删除下标，`listUnits` 过滤墓碑；
- 拆分归类调整：纯 DML 记 `SKIPPED / DML`（原 `NOT_DDL`），纯 DDL 不再写跳过原因；
- `PocReleaseCaptureService.isFrozen`：`PAUSED` 与 `EXECUTING` 一样冻结，修订以新修订入单，避免覆盖管理员正在处理的拆分台账；
- 控制台新增 `release/pause`、`release/unit/update`、`release/unit/delete`；页面新增暂停按钮、发布单 `PAUSED` 状态、执行单元错误 / 跳过原因展示与修改 / 删除入口；
- 语句超时：`PocSyncSqlExecutor` 通过 `WsQueryFO.queryTimeoutSec`（`@JsonIgnore` 内部字段）设置语句超时，`ConsoleQueryService` 透传到 `QueryRequest.resultConf`，`DmDsUtils.fillRequestConfig` 只在该值 `<=0` 时回填控制台 30 秒 / 任务 300 秒档位；POC 默认 1800 秒（`pocSyncStatementTimeoutSeconds`），执行线程等待超时 + 60 秒。修复大表 DDL 在 POC 上 30 秒即被取消（MySQL `1317 Statement cancelled due to timeout or client request`）的问题；
- 单测：`PocReleaseServiceTest` 覆盖暂停 CAS、非执行态暂停被拒、非 DDL 修改被拒、修改 / 删除后的自动续跑、墓碑不复活、DML 单元跳过原因；`PocSyncSqlExecutorTest` 覆盖语句超时取值与默认回退。