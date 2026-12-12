# 数据库变更治理 · 灰度上线 Runbook

> 适用版本：P1–P5 治理 v2（库级映射模型）。本文档反映 P5 旧链路下线后的最终形态。
> 旧 GOV_ROLE / promotion / revision 链路已物理下线；本文档不再描述其操作面。
> 关联文档：[`openapi-dingtalk.md`](./openapi-dingtalk.md)（钉钉 / 外部审批对接细节）。

## 概述与灰度原则

治理 v2 以 **库级映射表（`dm_db_pair`）** 为灰度开关：一对 `(预发数据源 + 预发库, 生产数据源 + 生产库)` 绑定到一个服务后，该库即纳入治理。**清空 `dm_db_pair` 中对应行即等价于行为回退**——该库回到普通工单流程，无任何治理约束。

灰度安全底线：**未在 `dm_db_pair` 中登记的库全程行为零变化**——普通工单不受治理约束（代码保证：v2 提单按 `ticketType` 区分，未登记库不产生 PRE_DDL/PROD_DML 工单，guard / dispatch 对非治理工单 short-circuit PASS，零治理表查询）。

系统偏好 `hideStandardTicketEntry`（默认关闭）可隐藏普通工单入口（创建页模式单选、提交工单弹窗权限单选项、控制台拦截的普通工单跳转），仅保留治理单一入口；关闭时行为零变化。

灰度三步走：
1. **纳管**：为一个非核心库在「库映射」页登记一对预发/生产库与归属服务。
2. **试跑 PRE_DDL**：对登记库发起 PRE_DDL 工单，走自动审批 → 预检 → 自动执行 → 台账 → 转产发布单。
3. **扩大**：稳定后逐步为更多库登记映射。

---

## 阶段 0 · 前置

### 0.1 部署核验

治理 v2 迁移必须已执行成功（追踪表 `dm_update_history`，非标准 Flyway `flyway_schema_history`）：

```sql
SELECT installed_rank, version, description, type, success, installed_on, installed_by
FROM dm_update_history
WHERE version IN ('202609070001','202609110001','202609110002','202609110003') AND success = 1
ORDER BY installed_rank;
```

- `V202609070001`：历史迁移，创建治理域 10 张表（权限组 4、逻辑库 2、变更治理 4）。逻辑库功能已在 P5 后续中下线，`dm_logical_db` / `dm_logical_db_env_binding` 两表留表停写（见「死表与残留配置说明」）。
- `V202609110001`（P1）：`dm_db_pair` / `dm_db_pair_service` / `dm_db_service`（库级映射模型）。
- `V202609110002`（P2）：`dm_ticket_db_stmt` + `dm_exec_auto_job` 加列（v2 工单与组任务）。
- `V202609110003`（P3）：`dm_prod_release` / `dm_prod_release_stmt` + `dm_exec_auto_job` 加列（生产发布单）。

> `type` 列存迁移类型（Java 迁移为 `JDBC`），执行成败看 `success`（`1`=成功）。

应用日志核验：搜索 `InstallUpgradeLogBus` 输出的上述迁移成功标记。

### 0.2 权限标签分配

治理 v2 复用既有权限标签，无需新增治理专用标签：

- 工单域：`RDP_WORKER_ORDER_READ` / `RDP_WORKER_ORDER_REQUEST` / `RDP_WORKER_ORDER_APPROVE` / `RDP_WORKER_ORDER_EXECUTE`。
- 库映射与台账：`RDP_DB_PAIR_MANAGE` / `RDP_WORKER_ORDER_READ`。
- 发布单：`RDP_DB_CHANGE_PROD_PROMOTE`（创建/操作发布单）。
- OpenAPI：主账号 AK/SK（见 §openapi）。

> 旧标签 `RDP_DB_CHANGE_GOVERN_READ`（promotion 页）、`RDP_DB_CHANGE_PROD_DML_DIRECT`（路径 B 直发）与 `RDP_LOGICAL_DB_MANAGE`（逻辑库管理）随旧链路与逻辑库功能下线，前端菜单与路由已移除；标签枚举值保留以兼容历史授权数据，运维可按需清理。

### 0.3 库映射与服务维护

在「系统管理 · 库映射」页（`/manager/dbPair`）维护：

1. 新建服务（`dm_db_service`：服务编码 + 名称）。
2. 新建库映射（`dm_db_pair`）：选预发数据源 + 预发库名、生产数据源 + 生产库名，关联服务（`dm_db_pair_service`，可多对多）。

---

## 阶段 1 · v2 工单（两类型 + 预检闸门）

治理 v2 工单按 `ticketType` 分两类，均在工单创建页以治理模式提交：

- **PRE_DDL**：预发库变更，允许 DDL 与数据订正 DML 混合（整组语句随发布单重放生产）。提交后走 SYSTEM 自动审批 → 自动确认 → 按组（`dm_ticket_db_stmt`）创建执行任务 → 预检 → 执行。
- **PROD_DML**：生产库 DML 订正，必须为纯 DML。需人工审批通过后执行。

**预检闸门**：v2 提单时按 `analysisRulesStream` 直接调用预检（控制台拦截复用 `GovStmtSplitServiceImpl.isDdlType/isDmlType` 做成分纯度校验）。PROD_DML 含 DDL 在提交时即拒；PRE 单不限语句类型，但混合内容须保证可在生产原样重放。

**混合重放语义责任**：发布单快照 hash 只防篡改、不防数据状态差异——PRE 内 DML 在预发与生产命中的行可能不同，语义一致性由提交人保证。PRE 组任务与发布单重放均为非事务执行（`transactional=false`），部分失败经 `PARTIAL_FAILED` 状态按组重试（`retryGroup`）。

**SYSTEM 自动推进**：`GovPipelineScheduler` 单 duty（`advancePreTickets`）按 `ticketType==PRE_DDL ∧ status==WAIT_APPROVAL` 过滤，执行 SYSTEM 自动审批 + `confirmTicketBySystemForV2` + 按组 `createGroupJob`。

---

## 阶段 2 · 台账（Ledger）

台账页（`/dbChange/ledger`）按库映射聚合展示已完成的 PRE_DDL 工单及其语句组状态，并支持「创建生产发布单」入口（`govLedger*` 端点）。台账详情（`/dbChange/ledger/detail`）按组展示语句执行结果与预检状态。

---

## 变更台账与发布单列表（2026-11-19）

台账「转生产发布单」弹窗（`govLedgerCreate`）改为逐行 `label + 值` 结构：选中工单数用描边框展示，目标生产库一行一个按列排开（不再用带底色的 Tag）。执行模式从下拉改为单选组全展开，默认「全自动依次执行完毕」，仅在选中项下方展示对应说明。发布单标题为可选输入，留空时后端以发布单号作为标题（`ProdReleaseServiceImpl` 的 `"Release " + releaseNo`）；变更说明沿用钉钉审批必填的占位提示。弹窗样式通过 `class-name` 挂载——`Modal` 默认 `transfer` 到 body，样式不能写在页面根类名下。

发布单列表（`/dbChange/release`）新增「未完结 / 已完结」两个 Tab，参考工单列表的 `AppPageTabs` 写法。口径是「不再需要运维跟进」：`DONE / REJECTED / CANCELLED` 以及整单退回的 `RETURNED` 记已完结（退回单等申请人重提，不在运维待办里）；`PARTIAL_FAILED` 可重试、其余状态在途，留在未完结。这组状态与 `listActive`（供 schema 漂移巡检用）的未完结集合互为补集。接口 `POST /api/entry/govrelease/list` 的 `ProdReleaseListFO` 增加 `finished`（`true` 已完结 / `false` 未完结 / `null` 不过滤），mapper `listByConditionAndPage` 增加同名参数并在 SQL 中按 `status IN / NOT IN` 收窄；它只分区、不覆盖原 `status` 下拉，两者叠加生效。切到已完结页时，状态下拉收敛为终态子集，避免选中 `APPROVING` 后查询为空。

已通过 `ProdReleaseListFilterTest`（10 个用例）。

### 2.1 管理员移出台账（2026-11-30）

台账是**计算投影**，不是状态表：`GovLedgerServiceImpl.list()` 每次现算，满足准入条件的工单就出现在列表里。因此「手动在生产执行过、不想再走发布单」的工单，只靠前端隐藏不构成防重复执行的保证——任何人仍可拿 ticketId 调 `govReleaseCreate` 合并。处理方式是落一张排除表，**列表过滤与合并闸门共用同一份数据**：

- 表 `dm_gov_ledger_exclusion`（Flyway `V202611300001__gov_ledger_exclusion`，启动时自动建表）：一行一个工单，`ticket_id` 唯一，记录操作人、原因、撤销人/时间/原因；撤销不删行，只置 `revoked = 1`，保留审计。
- 准入形态只有两种（`list()` 的两个分支）：预发 DDL 已完成且全部执行成功；生产 DML（VIA_RELEASE）处于待发布或已完成且均待执行。UI 不展示状态列，所以「移出」对用户就是这一行从台账消失。
- 权限：主账号或维护者（`RefPrimaryOrMaintainer`，服务端再校验 `puid.equals(uid) || IS_MAINTAINER`）。普通用户只能读台账与已移出清单。
- 只有当前确实在台账里的工单才能移出（服务端复刻两个准入分支 + 未合并校验），避免拿任意 ticketId 制造无效行。

接口（`GovLedgerController`）：

| 端点 | 入参 | 说明 |
|---|---|---|
| `POST /api/entry/govledger/exclude` | `{"ticketId":1,"reason":"必填，≤1024"}` | 移出台账；已存在有效行时幂等返回 |
| `POST /api/entry/govledger/restore` | `{"ticketId":1,"reason":"可选，≤1024"}` | 恢复；无有效行时报错 |
| `POST /api/entry/govledger/exclusions` | `{"range":"WEEK"}`，可省略 | 已移出清单（标题、类型、操作人、原因、时间），按移出时间倒序 |

防重复执行：`ProdReleaseServiceImpl.collectSourceEntries()` 在租户校验后查同一个表，命中有效排除行即以 `GOV_RELEASE_TICKET_EXCLUDED` 拒绝整单创建（错误信息带 ticketId）；即使有人直接调接口、绕过 UI，也合不进去。要重新发布必须先由管理员在「已移出」弹窗恢复。

已移出清单按**移出时间**筛选，默认只显示近一周，可选近一月（`MONTH`，30 天）、近半年（`HALF_YEAR`，180 天）、全部（`ALL`，不限）；`range` 缺省或未知值按 `WEEK` 处理。筛选在 SQL 层用 `gmt_create >= 下界` 收窄，不影响恢复（恢复按 ticketId 直接操作，与时间范围无关）。

台账表格列多，横向滚动条固定在表格底部：页面给 `Table` 设了自适应 `height`（跟随 `.table-container` 高度，随窗口 resize 重算），表头固定、表体在表格内滚动，操作列 `fixed: 'right'` 常驻右侧，无需横向滚动即可看到「移出台账」与「恢复」。

错误码（`msg*.properties`）：`LEDGER_EXCLUDE_NOT_FOUND`（工单不存在）、`LEDGER_EXCLUDE_FORBIDDEN`（非管理员）、`LEDGER_EXCLUDE_NOT_CANDIDATE`（不在台账）、`LEDGER_EXCLUDE_NOT_EXCLUDED`（恢复时无有效排除行）、`GOV_RELEASE_TICKET_EXCLUDED`（移出工单尝试合并）。

已通过 `GovLedgerServiceImplTest`（含"被移出工单不出现在列表"）与 `ProdReleaseServiceImplTest`（含"移出工单合并被拒且零插入"）。

---

## 阶段 3 · 生产发布单（三重保险）

发布单（`/dbChange/release`，`govRelease*` 端点）将已完成的 PRE_DDL 冻结快照推进到生产：

1. **快照一致性**：`dm_prod_release_stmt` 存 stmt hash（`GovSqlHashUtils`），执行前重算校验，防篡改。
2. **dispatch 闸门**：`AutoExecServiceImpl.dispatchJob` 三分支——release 分支校验 release 状态 EXECUTING 且 stmt 可重试；group 分支走 v2 guard；legacy 分支走 guard。任一 DENY 删任务并恢复。
3. **状态机**：`ProdReleaseStateMachine` 独立状态机（APPROVING/APPROVED/EXECUTING/DONE/PARTIAL_FAILED/REJECTED/CANCELLED），单点 `transit` 条件更新。

发布单详情（`/dbChange/release/detail`）展示语句组执行结果与事件时间线（复用 `dm_db_change_event` 表，`release_id` 列标识）。

### 3.1 管理员强制处理（状态卡住时）

发布单详情页对主账号/维护者显示"管理员强制处理"区块（发布单状态为 APPROVED / EXECUTING / PAUSING / PAUSED / PARTIAL_FAILED / REVISING 时可用），每条未成功语句另有"强制处理"菜单。接口统一为 `POST /api/entry/govrelease/adminRepair`（`RefPrimaryOrMaintainer`，服务端再校验主账号或维护者）：

```json
{"stmtId": 1, "action": "SUCCESS | FAILED | RETRY", "reason": "必填，≤500 字"}
{"releaseId": 1, "action": "RETRY | DONE | CANCELLED", "reason": "必填，≤500 字"}
```

| 操作 | 效果 |
|---|---|
| 语句 · 强制标记成功 | 作废该语句仍在运行的执行任务；未完成单元标为人工确认已生效（SKIPPED_VERIFIED，与自动成功分开计数），gh-ost/分批段标为成功；随后按正常链路推进下一条或结束发布单 |
| 语句 · 强制标记失败 | 作废任务；结果未知单元、或第一个未执行单元标为失败，进入"执行异常"，可退回修改/重试；发布单推导为部分失败 |
| 语句 · 强制重试 | 作废任务；结果未知单元恢复为待执行，从未成功单元继续；已成功单元不重跑 |
| 整单强制重试 | 作废全部任务，所有未成功语句重置为待执行，立即从断点继续执行 |
| 强制完成 | 所有未成功语句按"强制标记成功"处理，发布单经正常汇总进入已完成，同步审批单完成与 VIA_RELEASE 源工单 |
| 强制取消 | 作废全部任务，发布单置为已取消，语句/快照/冻结计划行删除，源工单回到可合并状态；审批单取消并通知钉钉；生产已成功单元仍记在 PROD 执行计划中，重新发布不会重放 |

一致性约定：管理员只操作语句，发布单状态与审批状态始终由语句结果推导（全部成功 → 已完成；有失败/退回 → 部分失败；只剩待执行 → 继续执行）。作废任务即结束执行尝试并删除执行任务，Worker 或 gh-ost 之后的回报都会被拒绝；被作废时正在执行的 SQL 可能已经生效，操作前须由管理员自行到库中核对。每次操作写入 `RELEASE_ADMIN_REPAIR` 事件（操作类型、语句、原因，取消时附语句快照），执行单元变更另写 `dm_sql_execution_verification`（decision 为 `ADMIN_APPLIED` / `ADMIN_FAILED` / `ADMIN_RETRY`）。

已知限制：若发布单内曾修订过某单元（生产 SQL 与源工单不同），强制取消后重新合并同一源工单，会因生产执行计划与新快照 SQL 不一致而无法派发，需要先在源工单修订一致。

### 3.2 发布单与源工单隔离（2026-11-14）

- 发布单的任何操作都不再改动源工单与其数据库组的状态。原 `returnStmt` 无执行计划分支（把源工单置为 REVISION、数据库组置为 FAILED）已移除：有执行单元记录的语句只在发布单内退回修改；没有执行单元记录的语句不能退回，由管理员强制处理或取消发布单。唯一保留的写回是 PROD_DML 生产工单（DIRECT 自动单工单发布、VIA_RELEASE 台账合并两条路径）在发布单全部成功后由 WAIT_RELEASE 写为 FINISHED。
- 执行完毕（FINISHED）的治理工单与发布单审批单状态锁定：`ApprovalStateServiceImpl.updateApprovalStatus` 拒绝把 `DM_CHANGE` / `DM_PROD_RELEASE` 审批单从 FINISHED 改为任何其他状态（`GOV_TICKET_FINISHED_LOCKED`），对所有调用路径生效。
- 历史上被发布单退回误置为 REVISION 的预发工单，可由管理员在工单详情页使用"强制完成工单"恢复为已完成（只处理工单自身的数据库组，允许语句已合并到发布单）。

### 3.3 工单管理员强制处理

工单详情页（治理工单）对主账号/维护者显示"管理员强制处理"区块，状态为 WAIT_EXEC / RUNNING / EXEC_FAIL / EXEC_PAUSE / REVISION 时可用；FINISHED 工单不提供任何入口。每个未成功的数据库组另有"强制处理"菜单。接口 `POST /api/entry/dbChangeV2/adminRepair`（`RefPrimaryOrMaintainer`，服务端再校验）：

```json
{"groupId": 1, "action": "SUCCESS | FAILED | RETRY", "reason": "必填，≤500 字"}
{"ticketId": 1, "action": "RETRY | DONE | CANCELLED", "reason": "必填，≤500 字"}
```

行为与发布单强制处理一致：作废运行中的执行尝试与任务（释放 gh-ost 会话；运行中的 DML 分批任务没有取消接口，会被拒绝，需先在异步任务中停止），执行单元用同一套 `adminSettle`；工单状态始终经正常汇总推导（全部组结束：有失败 → 执行失败，全部成功 → 已完成），重试复用原 `retryGroup` 入口。语句已合并到发布单时，除"强制完成工单"外的操作被拒绝，由发布单处理。每次操作写入 `TICKET_ADMIN_REPAIR` 事件。

### 3.4 预发按生产对齐 SQL（2026-11-22）

表结构巡检（`/manager/schemaPatrol`）的「PRE ↔ PROD」Tab 逐表比对 `dm_db_pair` 两侧的实时结构，并在巡检详情页提供「生成对齐 SQL」：所有方向固定为 **预发按生产对齐**，脚本在预发执行后预发结构与生产完全一致，作为上线前提。「PROD ↔ POC」Tab 比对 `dm_poc_sync_binding` 两侧结构，对齐方向为 **POC 按生产对齐**；两个 Tab 的数据、立即巡检与对齐 SQL 相互独立。

自动巡检每周一次，统一在**周日 22:00** 启动：先执行 PRE↔PROD，确认该轮不再运行后再执行 PROD↔POC；两个巡检的库/表级进度日志写入 `patrol.log`。

接口 `POST /api/entry/govPatrol/alignSql`（`GOV_DB_PAIR_MANAGE`），入参 `{"runId": 1, "pairId": null}`（`pairId` 为空表示整轮巡检的全部库映射），返回整段脚本、涉及表数与无法自动生成 DDL 的表清单。

| 差异类型 | 生成的语句 |
|---|---|
| 仅生产有（`ONLY_PROD`） | `CREATE TABLE`：列（按生产顺序）、主键、唯一键、索引、外键、表选项（ENGINE/CHARSET/COLLATE/COMMENT） |
| 仅预发有（`ONLY_PRE`） | `DROP TABLE IF EXISTS` |
| 结构不一致（`MISMATCH`） | 有序 `ALTER TABLE`：DROP FOREIGN KEY → DROP INDEX → DROP PRIMARY KEY → DROP COLUMN → ADD/MODIFY COLUMN（不带 `FIRST`/`AFTER`，物理列顺序不算差异）→ ADD PRIMARY KEY → ADD UNIQUE/INDEX → ADD CONSTRAINT → 表选项 |

语句整体顺序为 CREATE → ALTER → DROP，便于在有外键引用时自上而下执行。DDL 在巡检采集两侧 `RdbTable` 快照时同步生成并落库（`dm_gov_schema_patrol_item.ddl_sql`），因此脚本与巡检报告展示的差异始终同源；旧巡检记录没有该列值，需要重新执行一次巡检。

不支持自动生成的场景（脚本中跳过并计入 `unsupportedCount`，由 DBA 手工处理）：非 MySQL 族数据源（缺少 `COLUMN_TYPE`）、含真实生成列（`VIRTUAL GENERATED` / `STORED GENERATED`）的表。`unsupportedTables` 中的每一项都带具体原因，如 `17:t_user (generated column calc: expression not captured by the snapshot)`；落库的 `ddl_sql` 写为 `-- [UNSUPPORTED] ...` 注释行，不会当作可执行 SQL。分区、触发器、视图、存储过程不在巡检比对范围内。

#### 3.4.1 单表结构读取补全主键/索引（2026-12-01）

`ONLY_PROD` 生成的 `CREATE TABLE` 曾丢失 `PRIMARY KEY (id)`，在 `AUTO_INCREMENT` 列上执行时报 MySQL 1075（`there can be only one auto column and it must be defined as a key`）。

根因在插件层 `AbstractMetadataProvider.loadSelectObject`（`dsc-common`）：它只查询列并 `setColumns`，未填充主键、唯一键、索引、外键，导致巡检 `fetchTable` 拿到的 `RdbTable.getPrimaryKey()` 恒为 `null`。现改为与 `loadTables` 相同：构造 `RdbTableUtilsInfo`，补齐 `fetchTableColumns` / `fetchPrimaryUnique` / `fetchForeignKeys` / `fetchIndexes` / `fetchTablePartition` / `fetchTableConstraints` 后经 `RdbTableUtils.fillRdbTable` 统一填充，返回完整表结构。

影响面：`realTimeFetchSelectObject` 的全部调用方（表结构巡检、发布前置 schema 校验、schema 快照、发布结构 diff、控制台表结构展示）拿到的表结构从此包含键信息；StarRocks/Doris 自行覆盖了 `loadSelectObject`，行为不变。修复后**需重新执行一次巡检**，让 `ddl_sql` 按完整结构重新生成。回归用例：`AbstractMetadataProviderLoadSelectObjectTest`。

同一轮修复还处理了 MySQL 8 函数索引（functional key part）：`INFORMATION_SCHEMA.STATISTICS.COLUMN_NAME` 为 `NULL` 时，旧代码会把它作为 `HashMap` 的 key 序列化成 JSON，抛 `JsonMappingException: Null key for a Map not allowed in JSON`，导致整表结构读取失败。现在 `MyMetaProviderUtils.mapToUkExt` / `convertIndex` 跳过此类 key part（函数索引无法用列名表达），其余列与索引正常返回；因此含函数索引的表，生成的对齐 SQL 不包含该函数索引，需 DBA 手工补建。

#### 3.4.2 BIT / BINARY 默认值渲染（2026-12-05）

`ONLY_PROD` / `MISMATCH` 生成的 DDL 曾把 BIT 列的默认值按普通字符串加引号。MySQL 适配器把 BIT 默认值存成 `0x..`（`MyMetaProviderUtils.parseDefault`），旧代码统一 `quote()` 后输出 `DEFAULT '0x00'`，执行报 `Invalid default value for '<column>'`（1067），整段对齐脚本无法落地。

现在 `SchemaAlignSqlBuilder.defaultClause` 按列类型区分：

- `bit(n)` 且默认值为 `0x..`：转成位字面量并去掉前导零，如 `0x00 → b'0'`、`0x05 → b'101'`；
- `binary` / `varbinary` 且默认值为 `0x..`：按十六进制字面量输出（`DEFAULT 0x00AB`），不再加引号；
- 其他类型维持原有字符串字面量 / 函数默认值处理。

`DEFAULT NULL`、列级 `CHARACTER SET`/`COLLATE` 与表结构语义一致，不构成执行失败，保持不变。已落库的 `ddl_sql` 是巡检时生成的快照，修复后**需重新执行一次巡检**才能拿到可执行的脚本。回归用例：`SchemaAlignSqlBuilderTest`（BIT 默认值、二进制默认值）。

#### 3.4.3 DEFAULT_GENERATED 被误判为生成列（2026-12-06）

现象：含有 `DEFAULT CURRENT_TIMESTAMP` / `ON UPDATE CURRENT_TIMESTAMP` 的表，巡检详情和「生成对齐 SQL」都拿不到 DDL，脚本里被计入 `unsupportedCount`。

根因：MySQL 8 的 `INFORMATION_SCHEMA.COLUMNS.EXTRA` 会把表达式默认值标记为 `DEFAULT_GENERATED`（例如 `create_time` 是 `DEFAULT_GENERATED`，`update_time` 是 `DEFAULT_GENERATED on update CURRENT_TIMESTAMP`）。`MyMetaProviderUtils.convertColumn` 用 `extra.contains("GENERATED")` 判定生成列，把这类普通时间列也标成 `GENERATED=true`；`SchemaAlignSqlBuilder` 对含生成列的表整表返回 `null`，因此不会生成对齐 SQL。

修复：只把 `VIRTUAL GENERATED` / `STORED GENERATED` 识别为生成列，`DEFAULT_GENERATED` 不再影响 `GENERATED` 属性。影响 MySQL 族数据源（MySQL / Doris / StarRocks 等继承同一 provider 的方言）；修复后需重新执行一次巡检，让 `ddl_sql` 重新生成。回归用例：`MyMetaProviderUtilsGeneratedColumnTest`。

#### 3.4.4 忽略物理列顺序、unsupportedTables 带原因（2026-12-06）

**物理列顺序不再算结构差异。** 之前 `SchemaFingerprintUtils` 把列的物理位置（`position`）算进 BLOCK 级指纹，并按位置排序输出列，导致两侧列集合、类型完全一致、只是建表时列顺序不同的表被判定为 `MISMATCH`；对齐脚本为了“对齐顺序”会输出 `MODIFY COLUMN ... AFTER ...`，对一张已有列顺序不同的表等于整表重写，风险远大于收益。现在：

- 指纹与 `schema_json` 按列名排序，且不再包含物理位置；两侧只是列顺序不同时判定为一致，不再产出巡检差异。
- `SchemaAlignSqlBuilder` 的 `ADD COLUMN` / `MODIFY COLUMN` 不再输出 `FIRST` / `AFTER`：`ADD` 追加在表尾，`MODIFY` 保持原位置。纯顺序差异不会生成任何 SQL（`buildMismatch` 返回 `null`，且不产生 unsupported 原因）。

**升级注意**：`dm_prod_release_stmt_schema.fingerprint` / `schema_json` 是在工单提交时采集的。升级前创建、升级时仍在流程中的发布单，其快照是用旧算法（含列位置、按位置排序）计算的，与升级后的实时指纹对不上，发布前置校验会报 `pre-before fingerprint ... / production fingerprint ...` 的 BLOCK。处理方式：升级窗口内先完成或作废存量发布单；必须保留时重新采集该工单的 pre-before 快照。新采集的快照与新算法一致，无需额外迁移。`dm_gov_schema_patrol_item` / `dm_poc_patrol_item` / `dm_gov_schema_archive_item` 只展示指纹或现场重算，不跨轮次比较，无此问题。

回归用例：`SchemaFingerprintUtilsTest#fingerprint_physicalColumnOrderIgnored`、`SchemaAlignSqlBuilderTest#mismatch_reorderOnly_producesNoSql`。

**unsupportedTables 带原因。** 无法自动生成 DDL 的表，原因随清单返回，不再只有表名：缺少 `COLUMN_TYPE`（非 MySQL 族）、`PROD` 快照缺失、生成列（带列名）、构建异常。落库的 `ddl_sql` 为 `-- [UNSUPPORTED] <原因>`，整段脚本里以注释形式出现，跳过该表且不会被误执行；`getAlignSqlItem` 返回的单表 `alignSql` 同样是该注释行。回归用例：`SchemaAlignSqlBuilderTest#onlyProd_generatedColumn_reportsReason`。

#### 3.4.5 PostgreSQL 支持现状与 schema 维度（2026-12-06）

结构治理的指纹、快照、结构 diff 与对齐 SQL 均已支持 PostgreSQL 族：

- **命名空间**：MySQL 的浏览层级是 `[Env, Instance, Schema]`，PostgreSQL 是 `[Env, Instance, Catalog, Schema]`。`SchemaLevels.param` 统一构造 levels 参数，仅当数据源类型声明了第 4 层时才追加 schema，否则保持原来的 3 层，MySQL 行为不变。`dm_db_pair` / `dm_poc_sync_binding` 新增 `pre/prod_schema_name`、`source/target_schema_name`（空串表示未指定），巡检和 POC 巡检按映射上配置的 schema 取表；唯一键仍为库级，一个映射只携带一个 schema，避免按 `ds + db` 查找映射时出现二义性。
- **方言与能力拆分**：`SchemaDialectSupport` 明确区分「能比对」和「能生成 DDL」：
  - MySQL 族与 PostgreSQL 族（PostgreSQL / PolarDBPg / KingbaseESPostgreSQL / GaussDB / GaussDBForOpenGauss / Greenplum / Cloudberry / CockroachDB / Redshift / Hologres）支持 schema 指纹、快照与对齐 SQL；
  - 两种族使用各自的构建器：MySQL 走 `SchemaAlignSqlBuilder`，PostgreSQL 走 `SchemaAlignSqlBuilderPg`；两侧族不同（如 PRE MySQL / PROD PG）或落到其他方言时，生成 `-- [UNSUPPORTED] ...` 并带原因；
  - 其他方言（Oracle / SQLServer / Dameng 等）在快照与发布前置校验中继续显式 `FAILED` / `UNVERIFIABLE`，不静默放行。
- **PG 指纹字段**：`SchemaFingerprintUtils` 新增方言重载，`mysqlFamily=false` 时读取 PG 插件真正写入的属性：
  - 表：`relpersistence`（普通 / UNLOGGED）、分区标记（`PARTITION_TYPE`，来自 `pg_class.relispartition`）；
  - 列：`DATA_TYPE` / `COLUMN_TYPE`、带修饰符的完整类型（`FULL_COLUMN_TYPE`，来自 `format_type(atttypid, atttypmod)`）、identity（`VIRTUAL_TYPE` / `START` / `INCREMENT` / `MIN` / `MAX` / `CACHE` / `LOOP`）、生成列表达式（`VIRTUAL_TYPE_EXPRESSION`）、列排序规则（`COLUMN_SORT_RULES`）；
  - 索引 / 约束：索引方法（`INDEX_TYPE`，btree/hash/gin…）、排序方向、opclass、前缀长度、NULLS FIRST/LAST、部分索引谓词（`INDEX_WHERE`）、INCLUDE 列（`INDEX_INCLUDE`，PG 11+）、唯一约束的 DEFERRABLE / INITIALLY、PK 排序与 DEFERRABLE、外键 `MATCH OPTION`；
  - 注释仍为 WARN 级，不进指纹。无参重载保持 MySQL 文档逐字节不变，存量 MySQL 快照不受影响。
- **gh-ost 仅 MySQL**：`ReleaseUnitRouteService.decideGhost` 先判断方言，非 MySQL 族一律走 DIRECT，不再对 PostgreSQL 探测或路由 gh-ost。
- **gh-ost 表规模信号（2026-12-06 修复）**：路由探测仍以 `information_schema.TABLES` 为基础，但 MySQL 8 会按 `information_schema_stats_expiry`（默认 1 天）缓存这组统计，InnoDB 抽样估计在小表上也可能严重滞后——实测 3503 行的表 `TABLE_ROWS=3`，导致行阈值永不触发。现在同一探测会话里追加一次 `mysql.innodb_table_stats`（`SUM(n_rows)`，页数 × 16384 折算 data/index 字节），两路取较大值；该查询失败（账号无 `mysql.*` 权限、非 InnoDB 表等）只记 debug 日志并沿用 `information_schema` 读数，不影响路由与预检。仍需精确值时执行 `ANALYZE TABLE` 刷新统计。
- **PG DML 行数估算（2026-12-06 修复）**：`PgExplainPlanSpi` 之前把 UPDATE/DELETE 排除在 `supportByQueryType` 之外，PG 纯 DML 工单恒为 `rowsEstimated=false`（`pg_class.reltuples=-1` 时回退信号也不可用），分批/行阈值都无法判定。PG 的 EXPLAIN 只生成计划不执行语句，因此现在允许 UPDATE/DELETE：计划顶部的 `ModifyTable` 节点对纯 DML 显示 `rows=0`，真正的估算在下方扫描节点，解析时会按 `Seq Scan on <表>` / `Update on <表>` 中的表名标注节点，由估算器按路径尾段匹配取扫描节点行数；INSERT/MERGE 仍不估算（计划不带写入行数，强行取会得到错误的 0）。
- **PG 分批的 schema 命名空间（2026-12-06 修复）**：形态门禁里 `RewriteContext.schemaName` 之前两处都传了库名。MySQL 的 schema 就是库，没问题；PG 的库是 Catalog、语句前缀是 Schema，于是 `UPDATE public.t ...` 与 `redbear-chatbi` 比较必然不等，被判 `DML_BATCH_SCHEMA_MISMATCH`（拒绝结果里 statementType/tableName/hasWhere 全为 null，容易误读成解析失败）。现在统一由 `DmlBatchService.shapeSchema` 解析：PG 优先用映射的 `pre/prod_schema_name`，未配置时回退 PG 默认 `public`；MySQL 仍用库名。工单侧（`GovTicketV2ServiceImpl`）与发布侧（`ReleaseUnitRouteService`）都走这一处；键探测仍按语句自身的前缀（无前缀时 `current_schema()`），与分批会话的 search_path 解析一致。schema 不符时返回的拒绝结构现在也带上已解析出的 `statementType`/`schemaName`/`tableName`/`hasWhere`，便于区分「形态不支持」与「前缀不匹配」。
- **发布链路**：工单侧 schema 快照直接取映射的 `pre_schema_name`（`dm_ticket_db_stmt` 已带 `pairId`，不需要额外列）；发布侧 `dm_prod_release_stmt` 新增 `prod_schema_name`，合并 / 退回重提时从映射带出；快照采集与结构 diff 都通过 `SchemaLevels.param` 构造 `[env, ds, db, schema]`。MySQL 映射的 schema 为空，构造出的仍是原来的三层参数。PostgreSQL 映射未配置 schema 时，快照写 `FAILED`、发布校验返回 `UNVERIFIABLE`，不会静默放行。
- **执行落库（2026-12-06 修复）**：工单/发布单在 worker 建会话时，`RdbSessionFactory` 会把 levels 解析出的 `rdbCatalog` / `rdbSchema` 覆盖到数据源配置（PG 的 `defaultCatalog`/`defaultSchema`、MySQL 的 `defaultSchema`）再建连。此前 worker 直接用数据源自身的默认库，PG 工单里 `public` 只是 schema，语句会落到数据源默认库 `postgres` 而不是映射的 `pre_db_name` / `prod_db_name`；生产重放同样会落错库。交互查询本来就带这个覆盖，修复后工单执行与交互查询一致。
- **插件版本兼容**：`pg_class.relispartition` 与 `pg_index.indnkeyatts` 都是 PG 10 / 11 才有的列。插件按服务器版本分支：`relispartition` 在 PG < 10 上以 `FALSE AS relispartition` 替代；`indnkeyatts` 在 PG < 11 上以 `indnatts` 替代（所有列视为 key 列，INCLUDE 语义退化为普通索引列）。Greenplum / openGauss 等基于 9.x 的族因此仍可正常取元数据。
- **仍未覆盖**：SUBSTRING / 前缀索引（PG 约束与索引都不还原）；表持久性变更（permanent ↔ unlogged）与 identity / 生成列定义变更需手工迁移；分区父表与分区子表都拒绝生成 DDL（分区键/策略不在当前快照中）；`serial` / 显式 `nextval(...)` 默认值按原表达式输出，但序列本身不由对齐脚本创建，目标库需预先存在对应序列；标识符大小写按插件返回值原样比较（同一实例两侧一致，不额外折叠）。部分唯一索引、表达式唯一索引以及带列级 opclass / 排序的唯一索引不再拒绝，改为生成 `CREATE UNIQUE INDEX`（`UNIQUE (...)` 表约束语法本身无法表达这些选项）。

回归用例：`SchemaDialectSupportTest`、`SchemaFingerprintUtilsTest`（PG identity / generated / collation / 索引方法 / 完整类型 / 部分索引 / INCLUDE / 注释分级）、`SchemaSnapshotServiceImplTest`、`ReleaseSchemaDiffServiceImplTest`、`SchemaAlignSqlBuilderPgTest`（类型还原 / identity / 生成列 / 表达式与部分索引 / 部分与表达式唯一索引 / INCLUDE / PK DEFERRABLE / 分区拒绝 / ALTER 流程）。

#### 3.4.6 PostgreSQL 对齐 SQL 生成器（2026-12-06）

`SchemaAlignSqlBuilderPg` 与 MySQL 构建器保持同样的三种差异语义：`ONLY_PRE` → `DROP TABLE IF EXISTS`，`ONLY_PROD` → `CREATE TABLE`，`MISMATCH` → 一组 `ALTER TABLE`。执行方向不变：PRE↔PROD 在预发执行（使用 `pre_schema_name`），PROD↔POC 在 POC 执行（使用绑定的 `target_schema_name`）。

- **类型还原**：PG 插件优先用 `format_type(atttypid, atttypmod)` 取带修饰符的完整类型（`FULL_COLUMN_TYPE`，包含数组元素修饰符）；旧快照没有该属性时，回退到 `format_type(type, NULL)` + `character_maximum_length` / `numeric_precision` / `numeric_scale` / `datetime_precision` 还原 `varchar(n)`、`numeric(p,s)`、`timestamp(n) [with|without time zone]`、`time(n)`、`bit(n)`；回退路径遇到数组修饰符直接拒绝，避免把 `varchar(10)[]` 静默放宽成 `varchar[]`。
- **列定义**：`NOT NULL` / `DEFAULT`（PG 原始表达式，不重新加引号）、identity（`GENERATED ALWAYS/BY DEFAULT AS IDENTITY`，带 increment/min/max/start/cache/cycle）、生成列（`GENERATED ALWAYS AS (expr) STORED`）、`COLLATE`。
- **约束与索引**：可由表约束表达的 PK / UK 用 `CONSTRAINT ... PRIMARY KEY/UNIQUE`，PK 读 `PK_CONSTRAINT_DELAY` / `PK_CONSTRAINT_INITIAL`、UK 读索引对应属性输出 `DEFERRABLE [INITIALLY ...]`；外键带 `MATCH FULL/PARTIAL`、`ON DELETE/UPDATE`，默认 `NO ACTION` 不重复输出；普通索引用 `CREATE INDEX ... USING <method> (...)`，列上按快照输出 `COLLATE`、opclass、`ASC/DESC`、`NULLS FIRST/LAST`；部分索引追加 `WHERE <predicate>`；表达式列（`pg_get_indexdef` 给出的非标识符文本）原样输出，普通标识符加双引号；PK / UK / 索引的 INCLUDE 非键列输出为 `INCLUDE (...)`（PG 11+ 语法，列名排序后输出）。带部分谓词、表达式列或列级 opclass / 排序的唯一索引用 `CREATE UNIQUE INDEX ... WHERE ...` 生成（不再拒绝，`MISMATCH` 时按 `DROP CONSTRAINT` / `DROP INDEX` 选对删除形式）。
- **注释**：PG 没有列内联 COMMENT，统一追加 `COMMENT ON TABLE/COLUMN ... IS ...`。
- **差异化 ALTER**：类型变化用 `ALTER COLUMN ... TYPE`（不丢数据），默认值用 `SET/DROP DEFAULT`，空值约束用 `SET/DROP NOT NULL`；生成列/identity 定义变化、表持久性（relpersistence）变化、分区父表/子表、无法还原的结构直接返回 `null` 并给出原因，不会用 DROP/ADD 列的方式静默丢数据。
- **归档**：`dm_gov_schema_archive_item.ddl_sql` 对 PG 生产结构也落 `CREATE TABLE` 文本（带映射的 prod schema）；其他不支持的方言仍只落 JSON。

---

## 阶段 4 · OpenAPI（三接口 + AK/SK）

治理 OpenAPI 供外部系统（如钉钉审批、自动化平台）调用，鉴权用主账号 AK/SK：

- 库映射查询、台账查询、发布单操作三类接口（详见 [`openapi-dingtalk.md`](./openapi-dingtalk.md)）。
- 钉钉 / 外部审批引擎对接：环境参数 `SQL_TICKET_INFO` 配置审批类型（Internal/DingTalk/Feishu/Wechat/Custom）；非 Internal 走第三方审批流。配置指引见 [`openapi-dingtalk.md`](./openapi-dingtalk.md)。

---

## 死表与残留配置说明（P5 下线产物）

### 留表停写的五张旧表

旧治理链路（promotion/revision/stmt_version）与逻辑库功能代码已物理删除，但其五张表**留表停写**（用户决策 D1：保留对照能力、零迁移风险）：

| 表 | 处置 | 说明 |
|---|---|---|
| `dm_db_change_stmt_version` | 留表停写 | 代码（DO/Mapper/Service）已删，表结构与历史数据保留。仅可直连 DB 查阅。 |
| `dm_db_change_revision` | 留表停写 | 同上。P3 发布单改用 `dm_prod_release_stmt`（含 hash 列）。 |
| `dm_db_change_promotion` | 留表停写 | 同上。P3 发布单改用 `dm_prod_release`。 |
| `dm_logical_db` | 留表停写 | 逻辑库功能已下线，代码（Controller/Service/DO/Mapper）已删。表结构与历史数据保留。 |
| `dm_logical_db_env_binding` | 留表停写 | 同上。 |
| `dm_db_change_event` | **保留复用** | P3 发布单事件留痕在用（`release_id` 列）。不可删。 |

五张死表无代码引用，不影响运行。**未来可单独出迁移脚本清理**（`DROP TABLE IF EXISTS ...`），非本次范围。

### `dm_sys_env_param` 中 GOV_ROLE 残留行

旧治理角色环境参数（`GOV_ROLE` / `GOV_DML_DIRECT` / `GOV_DML_ROW_LIMIT` / `GOV_AUTO_CONFIRM`）的代码侧常量与读写逻辑已删除，`dm_sys_env_param` 表中存量行**留行停写**（不再写入/读取，残留行无害）。如需清理：

```sql
DELETE FROM dm_sys_env_param WHERE config_key IN ('GOV_ROLE','GOV_DML_DIRECT','GOV_DML_ROW_LIMIT','GOV_AUTO_CONFIRM');
```

> 不建议在迁移脚本中执行此删除——`dm_sys_env_param` 是通用环境参数表，按 config_key 删行会侵入其他功能域。留行停写=行为零变化。

---

## 回滚预案

治理 v2 无数据库破坏性变更（留表停写、零 DDL），回滚纯代码层：

1. **单库回退**：在「库映射」页删除对应 `dm_db_pair` 行——该库立即回到普通工单流程，无治理约束。在途的 v2 工单继续按现有状态机走完（不会中途丢失）。
2. **全量回退**：回滚到 git tag `pre-p5-cleanup`（P5 清理前）或更早的 v2 上线 tag——代码与表结构均恢复，数据库零变更、零风险。

灰度过程中如需紧急停推进：`GovPipelineScheduler` 是单 duty 守护线程（`advancePreTickets`），停止后端即停止 SYSTEM 自动审批/执行；在途 PRE_DDL 工单停在 WAIT_APPROVAL，人工处置。
