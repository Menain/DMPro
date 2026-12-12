# 治理工单创建页表单规格

页面：`frontend/src/views/ticket/components/GovTicketV2Create.vue`，路由 `/ticket_create`（标准工单模式 `views/ticket/ticket.vue` 不变；`?govV2=1` 或全局设置 `hideStandardTicketEntry=true` 时进入本页）。
后端入口：`/dbChangeV2/check`、`/dbChangeV2/submit`（FO `GovTicketV2SubmitFO`）。

## 表单行规格（自上而下，每项独占一行）

| 序 | 标签（i18n key） | 控件 | 必填 | 行下方说明文案（key） |
|---|---|---|---|---|
| 1 | 工单类型 `gov-ledger-ticket-type` | Radio：`预发变更` / `生产库 DML`，默认选中 **预发变更** | 是 | 随选中项切换：`gov-v2-type-pre-ddl-hint` / `gov-v2-type-prod-dml-hint` |
| 2 | 提交后处理方式 `gov-v2-approval-mode` | Radio：`直接创建审批流`(DIRECT) / `仅进入变更台账`(VIA_RELEASE)，**无默认选中** | 是（仅 PROD_DML 显示时） | 随选中项切换：`gov-v2-approval-mode-direct-desc` / `gov-v2-approval-mode-via-release-desc`；未选中时不显示 |
| 3 | 项目归属 `ownership-title` | `ProjectOwnershipSelect`（主项目 + 项目组/产品线，同一行依次排开） | 主项目与项目组都必填 | `dbPairOwnership.ticketHint` |
| 4 | SQL变更映射库 `gov-v2-mapped-db` | 多选 Select，选项来自 `dbChangeV2AvailablePairs`（即库映射列表内容） | 是 | `gov-v2-sql-groups-hint` |
| 5 | 工单标题 `gov-ledger-ticket-title` | 单行 Input（`maxlength=480`） | 是 | 无（提交时自动追加创建时间后缀，见下） |
| 6 | 需求描述 `xu-qiu-miao-shu` | 多行文本（`rows=4`，`maxlength=2048`，与后端描述长度上限一致） | 是 | 无 |

第 1、3、4、5、6 项恒定显示；第 2 项只在工单类型 = 生产库 DML 时出现。第 4 项选中若干映射后，页面下方按库分组各给一个 SQL 编辑器（`groups[].sqlContent`），预检结果仍就地显示在对应分组下方。页面最底部为「预检」`gov-v2-check` 与「提交」`gov-v2-submit` 两个按钮。

回滚 SQL 输入区本页已隐藏（多库并行提交时回滚材料需按库区分，本期不做）；`dbChangeV2/submit` 不再携带 `rollBackSql`，回滚材料与恢复类型全部由服务端按既有规则生成。工单详情页的重新提交弹窗仍保留回滚 SQL 输入位，隐藏范围只限创建页。

## 校验顺序（`validateForm`，短路返回）

1. 库映射列表加载中/未就绪 → 静默拒绝（不重复提示）
2. PROD_DML 未选处理方式 → `gov-v2-approval-mode-required`
3. 未选主项目 → `dbPairOwnership.projectRequired`
4. 未选项目组/产品线 → `ownership-required`
5. 未选映射库 → `gov-v2-pair-required`
6. 某库 SQL 为空 → `gov-v2-sql-required`
7. 工单标题为空 → `biao-ti-bu-neng-wei-kong`
8. 需求描述为空 → `xu-qiu-miao-shu-bu-neng-wei-kong`

「预检」与「提交」共用同一套校验；服务端仍独立重跑权威预检，前端校验只是入口收敛。

### 本工单新建表 / 新增列的 DML 跳过哪种预检

PRE_DDL 工单允许 DDL + DML 混合。预检的逐条 EXPLAIN 针对目标库**当前 schema** 执行，脚本里前序 DDL 尚未生效，因此「先 `CREATE TABLE`、后写该表」会被数据库拒绝为 `Table ... doesn't exist`，「先 `ALTER TABLE ADD COLUMN`、后写该列」会被拒绝为 `Unknown column`。现在两类都按「本工单引入的对象」放行：

新表规则：

- 按语句顺序扫描本工单的 `CREATE TABLE`（含 `CREATE TABLE ... SELECT / LIKE`）；
- 建表目标的识别走 `SqlRowEstimator.collectCreatedTablePaths`，两路互补、主路径优先：
  - **主路径**：行为分析里 `Table + CREATE` 关系的 subject——覆盖普通建表、`IF NOT EXISTS`、`LIKE`、`AS SELECT`、`TEMPORARY`、列内联/表级主键、匿名唯一、外键、CHECK、分区等形态；
  - **回退路径**：`Index + CREATE` 关系的 `Table` target——覆盖建表语句里带**显式索引**的形态（具名 `KEY`/`INDEX`/`UNIQUE KEY`、`FULLTEXT`、`SPATIAL`、前缀索引、`USING` 子句等）。这类写法下 `MyBehaviorRelationAssembler.assembleIndexRelation` 会把表引用当作索引 carrier 消费掉，主路径不再产出 Table 关系，需从索引 target 反查建表目标；
- 每个候选表先用 `DsSchemaService.realTimeFetchSelectObject` 探测目标库是否已存在：**已存在 → 不参与跳过**，其 DML 照常逐条预检；不存在 → 记为「本工单新建表」；
- 后续 DML 的**全部写目标**都属于「本工单新建且库内不存在」的表时，跳过该语句的 EXPLAIN 可执行性校验与行数估算；其它情况（包含表已存在、跨 schema、写目标混有老表、探测失败）一律保持原预检；
- `DROP` / `RENAME` 会结束对应表名的跳过窗口（顺序敏感，宁可误杀）。

新增列规则（`SqlRowEstimator#{trackAddedColumns,namesColumnAddedEarlier}`）：

- 按语句顺序记录本工单 `ALTER TABLE ... ADD [COLUMN]` 新增的列（包括 `ADD INDEX` / `ADD CONSTRAINT` 等非列子句的排除，字符串与注释内容不参与解析）；
- 后续 DML 的 EXPLAIN 若**仅因引用这些列**被数据库拒绝（`Unknown column`、`column ... does not exist`、`ORA-00904`、`SQL0206N`、`Invalid column name` 等列不存在类错误），判定为「该列到执行时已存在」而不是语句不可执行：跳过该语句的校验与估算；
- 其它拒绝（本工单未新增的未知列、未知表、语法错误、权限/超时）保持原「预检失败即短路」；
- `ALTER ... CHANGE / RENAME COLUMN` 把跳过窗口迁移到新列名；`DROP COLUMN`、`DROP TABLE`、`RENAME TABLE` 结束对应窗口（顺序敏感，宁可误杀）；
- 未识别的 ALTER 形态（如 `ADD (a INT, b INT)` 复合括号写法）不记录新增列，其后续 DML 保持原 FAIL，可走管理员强制跳过。

两类跳过都写入预检结果 `precheckSkippedStatements`，创建页与详情页显式显示「已跳过 EXPLAIN 可执行性校验」，避免被误读为「校验通过」。`INSERT ... VALUES` 这类本地字面量估算语句本就不下发远端 EXPLAIN，不产生跳过记录。

### 预检失败即短路

逐条 EXPLAIN 按顺序执行，**首条被数据库判定为不可执行**（未知表/列、语法错误等，`isExecutionBlockingError`）时立即停止该分组剩余的 EXPLAIN 与后续路由分析，直接返回 FAIL，不再等整段 SQL 校验完。大段脚本只要靠前语句已注定失败，就不会为后面每条语句各等一次远端 EXPLAIN（单条上限 5 秒）。

短路时行数估算视为不可得（`estimatedRows = null`、`rowsEstimated = false`），避免把不完整的合计当作整组行数参与风险分级；失败语句序号与错误信息照常返回。timeout、连接失败、权限不足、方言不支持 EXPLAIN 等**不是**对语句本身的判定，仍走原有降级逻辑，不触发短路。

多个库分组之间：同步提交在第一个 FAIL 分组即拒绝整单；`/check` 预览与后台提交任务按分组顺序校验，每个分组内部都按上述规则短路。

### 预检失败的语句定位

预检失败除 `errorMessage` 文案外，还在分组结果中给出可归因到具体语句的结构化字段（`GovTicketV2CheckVO.GroupResult`，additive；PASS 与组级失败时为 `null`）：

- `failStmtIndex`：失败语句的 1-based 序号，与 `dmlNoKeyReject.stmtIndex`、执行顺序是同一域；
- `failStmtSql`：该条语句原文，截断口径与 `statements[].sql` 一致（≤500 字符）。

可归因的失败来源：语句类型不支持、安全规则拦截（按规则命中的代码行反查 `SplitScript` 的 body 范围）、数据库 EXPLAIN 判定语句不可执行。解析失败（文案已直接带行列号与问题行原文）、SQL 为空、执行计划非法等组级失败不带这两个字段。

`statements` 列表在任何 FAIL 下都会返回（类型不支持等提前返回的路径也一样）。创建页据此在错误文案旁显示「第 N 条语句」并渲染该条 SQL，语句列表带 `#序号`、失败行高亮；工单详情页从持久化的 `precheck_result` 读取同样字段渲染，刷新后仍可见。

### 管理员预检操作

预检失败（`PRECHECK_FAILED`，最近一次提交任务为 FAILED）时，租户主账号或维护人可在工单详情执行：

- `POST /api/entry/dbChangeV2/adminRetrySubmission`：按原载荷重试最近一次预检/提交；
- `POST /api/entry/dbChangeV2/forceSkipPrecheck`（必须填写原因，≤500 字）：强制跳过预检，工单直接进入审批。**不再重跑预检**：直接复用失败那次已持久化到各分组 `precheck_result` 的结论（源码位置 `GovSubmissionService#storedPrecheckResults`），因此大段 SQL 的强制跳过是瞬时的，不会在后台继续逐条 EXPLAIN；若没有可复用结论（例如预检被强制停止、任务异常中断，分组行上没有 `precheck_result`），回退到**本地结构校验**（`GovTicketV2ServiceImpl#checkForced`：split、语句类型、类型纯度、`changeType`、涉及表、执行单元布局），**同样不发起任何远端 EXPLAIN、规则校验或路由探测**。两种情况下 SQL 结构不可判定（split 或类型分类未完成，`changeType` 为空）都仍然拒绝强制。失败组的预检结论照常持久化在 `precheck_result` 中，`ticketInfo.precheckForced = true`，详情页显示强制提示，事件表记录 `TICKET_ADMIN_REPAIR / FORCE_SKIP_PRECHECK` 与原因。

仅首次 `SUBMIT` 可强制；退回修改后的重提仍走正常预检门禁。

预检排队或执行中（`PRECHECK_PENDING`，最近一次提交任务为 PENDING/RUNNING）时，同样的管理员入口可执行：

- `POST /api/entry/dbChangeV2/abortPrecheck`（必须填写原因，≤500 字）：把任务置为 FAILED、清空租约，工单回到 `PRECHECK_FAILED`，可在详情页重新重试；事件表记录 `TICKET_ADMIN_REPAIR / ABORT_PRECHECK` 与原因。已经发出的远端 EXPLAIN 无法中途打断，其执行结果会因任务已终态而被丢弃。

管理员操作只影响提交/预检任务与工单状态，不会执行、回滚或修改任何业务 SQL。管理员重试、强制跳过与强制停止同时接受最近任务状态为 `SUPERSEDED` 的情况：该任务已失去所有权、永远不会再推进，是工单卡在 `PRECHECK_PENDING` 时的恢复入口（先强制停止回到 `PRECHECK_FAILED`，再重试或强制跳过）。

## 工单标题后缀

提交载荷 `ticketTitle = 用户输入（trim 后） + "-" + yyyyMMddHHmmss`，时间取本次表单内容首次点击提交的一刻并冻结（`titleSuffix`，任一处表单编辑都会重置）。这样同一次提交里指纹计算与实际请求体的标题一致，丢响应重试仍是同一 `submissionKey`，服务端幂等有效。`dm_approval.ticket_title` 为 `varchar(512)`，故输入框限 480 字符。原先的自动前缀标题（`服务工单-时间` / key `gov-v2-title-prefix`）已取消，标题改由申请人自填。

## 提交后处理方式的真实语义

`approvalMode` 由后端 `GovTicketV2ServiceImpl.resolveApprovalMode` 处理：PROD_DML + DIRECT 预检通过后建单工单生产发布单并发起钉钉审批；PROD_DML + VIA_RELEASE 只进变更台账待发布池（`WAIT_RELEASE`，无审批流、无单独执行入口）；PRE_DDL + VIA_RELEASE 直接 400，因此该行只在 PROD_DML 下出现且 `approvalMode` 只在 PROD_DML 时随请求发送。空/非法值服务端缺省回落 DIRECT——前端已不允许空值提交，不给后端兜底机会。

## 验收要点（浏览器）

1. 第 1 行默认「预发变更」，说明小字随两个选项切换；切到「生产库 DML」才出现第 2 行，且两个选项都没有预选。
2. 第 2 行不选就点预检/提交：提示「请选择提交后处理方式」，网络面板无 `dbChangeV2/check`、`dbChangeV2/submit`。
3. 第 2 行两个选项的说明文案逐字对应上表 key。
4. 六项全部按序独占一行，说明小字紧贴其上行控件下方；页面只有一个滚动区（编辑器分组不再自带滚动）。
5. 提交后工单详情页标题 = 输入内容 + `-14位时间`；请求体无 `rollBackSql`。
6. 切回「预发变更」，第 2 行消失且不再出现在请求体中。

## 变更记录

- 2026-11-15：创建页由「左侧工具栏 + 右侧信息栏」双列布局改为单列六行表单（顺序与文案按上表）；工单类型改为带标签的独立行并补两态说明；「提交后处理方式」取消默认选中并改为必选，标签/选项/说明文案改为「提交后处理方式」「直接创建审批流」及新的说明措辞；「映射库」行改名「SQL变更映射库」；工单标题改为自填 + 时间后缀（取消自动前缀）；需求描述改为两态皆必填；隐藏回滚 SQL 输入区。清理 key：`gov-v2-title-prefix`、`gov-v2-change-description`、`gov-v2-prod-dml-release-hint`、`gov-v2-prod-dml-description-required`；新增 key：`gov-v2-type-pre-ddl-hint`、`gov-v2-type-prod-dml-hint`、`gov-v2-sql-groups-hint`、`gov-v2-approval-mode-required`。
