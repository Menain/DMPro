# 发布单 / 工单详情加载性能优化方案

- 状态：待评审 / 待实施
- 日期：2026-12-12
- 关联现象：含超长 SQL（约 1185 行 / 1190 行两条 `INSERT ... ON DUPLICATE KEY UPDATE`）的生产发布单，打开详情加载很久；详情页 5s 轮询持续不停止
- 关联代码：`ProdReleaseServiceImpl.getDetail`、`SqlUnitJobAdapter`、`SqlExecutionStateService`、`GovTicketV2ServiceImpl.groupList`、`releaseDetail.vue`、`ticketDetail.vue`
- 与本方案独立的问题：钉钉桥接出站 `SocketException: Socket closed`（见 §9，出站请求体不含完整 SQL，与本方案的 SQL 长度问题无因果关系；但出站失败会让发布单长期停在审批中，放大本问题）

## 1. 问题定位

### 1.1 发布单详情：每次请求重复解析超长 SQL

`GET /govrelease/detail` → `ProdReleaseServiceImpl.getDetail`（`backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/service/governance/impl/ProdReleaseServiceImpl.java:2037`）对每条发布单语句：

1. `sqlUnitJobAdapter.forRelease(stmt)` 查持久化执行计划（`ProdReleaseServiceImpl.java:2110`）；
2. 计划不存在（发布单还没执行时必然如此）且是执行单元模式时，走 `previewUnits(s)`（`ProdReleaseServiceImpl.java:2113-2115`、`:2778-2785`）；
3. `previewRelease` → `parse()`（`SqlUnitJobAdapter.java:46-64`）→ `analysisSplitStream` + `planExecutionUnits`，即**对整段超长 SQL 做完整的 ANTLR 词法/语法解析和单元规划**（`MySplitAnalysisSpi.java:49`）。

前端发布单详情每 5 秒自动刷新一次（`frontend/src/views/dbChange/releaseDetail.vue:916-939`），也就是**每 5 秒把超长 SQL 重新解析一遍**（两条语句每轮解析两次）。

### 1.2 响应体把同一段 SQL 返回多份

`ProdReleaseDetailVO.StmtEntry` 有 `sqlContent`；`SqlExecutionViewVO` 又有 `fullSql`、`lockedSql`、`editableSql`、`units[].unit.statements[].sql`，加上 `attempts[].unitResultsJson`。几百 KB 的 SQL 在单个响应里出现 4~6 份，响应体放大到 MB 级。

### 1.3 工单详情同样每 5s 拉全量 SQL

`/dbChangeV2/groupList`（`GovTicketV2ServiceImpl.groupList`，`GovTicketV2ServiceImpl.java:2158`）返回 `sqlContent`、`acceptedSql/acceptedUnits` 和执行视图全文；`ticketDetail.vue` 也是 5s 自动刷新（`ticketDetail.vue:2401-2430`）。执行单元视图的 `fullSql/lockedSql/editableSql` 在轮询中被反复传输。

### 1.4 前端渲染放大

- `releaseDetail.vue:221` 用 Monaco `read-only-editor` 渲染 `stmt.sqlContent`；
- `SqlExecutionUnits.vue` 的 applied/failed/pending 三个区块默认全部展开（`:165`），单元 SQL 又用 `<pre>` / Monaco 各渲染一遍；
- 轮询直接 `this.detail = res.data` 整体替换（`releaseDetail.vue:927`），每次刷新都触发大文本的重新布局。

### 1.5 放大效应：出站失败让轮询永不停止

出站发起失败 → 钉钉侧没有审批实例 → 发布单/审批行长期停在 `APPROVING` / `WAIT_APPROVAL` → 发布单详情的 5s 轮询**永远不停**（只有 `DONE/REJECTED/CANCELLED` 才停，`releaseDetail.vue:935`）。于是「解析 + 大响应 + 重渲染」每 5 秒循环一次，页面看起来一直在加载。

## 2. 目标 / 非目标

### 目标

1. 含超长 SQL 的发布单**首次打开**只解析一次 SQL，且解析不阻塞首屏渲染；
2. 详情**轮询**不再重复解析、不再重复传输多份 SQL，单次响应体显著下降；
3. 工单详情轮询不再重复传输多份 SQL；
4. 不改变 Open API、公开链接、审批/执行语义和现有字段契约。

### 非目标

1. 不重构执行单元/执行状态模型；
2. 不改变发布单审批、执行、修订流程；
3. 不解决钉钉桥接出站的网络问题（见 §9 的运维建议）；
4. 不对 SQL 做自动拆分/改写（拆分属于使用规范，另行讨论）。

### 验收指标（以超长 SQL 样例为准）

| 指标 | 现状 | 目标 |
|---|---|---|
| 首次打开发布单详情 | 秒级以上，且随轮询持续抖动 | 首屏 < 1.5s（不含懒加载的单元明细）；SQL 解析只发生 1 次 |
| 轮询单次响应体 | MB 级（4~6 份 SQL） | ≤ 1 份 SQL（或更小，见 §4.2） |
| 轮询期间 CPU | 每轮重新 ANTLR 解析 | 无 SQL 解析；只有执行中才读执行计划 |
| 工单详情轮询响应体 | 多份 SQL | ≤ 1 份 SQL |

## 3. 总体方案

三层同时收敛：

1. **计算层**：执行单元预览结果进程内缓存，首屏与轮询不再重复解析；预览改为按需懒加载，不阻塞首屏。
2. **传输层**：详情/分组接口增加 `includeSql` / `includePreview` 参数；轮询走裁剪模式，只传状态和进度。
3. **渲染与轮询层**：自动刷新改为「合并增量」而不是整体替换；自动刷新不再拉取 override 列表；执行单元区块默认折叠（P2，需按 UI 规范落地）。

## 4. 详细设计

### 4.1 执行单元预览缓存（P0）

新增组件：

`backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/component/execute/unit/SqlUnitPreviewCache.java`

```java
@Component
public class SqlUnitPreviewCache {
    // key = dsId + ":" + sqlHash
    private final LinkedHashMap<String, Entry> cache; // accessOrder = true
    static final int  MAX_ENTRIES   = 8;
    static final long TTL_MS        = 10 * 60_000L;
    static final long MAX_TOTAL_SQL = 16L * 1024 * 1024; // 所有缓存 SQL 的字符总量上限
    public SqlExecutionViewVO get(String key, long now);
    public void put(String key, SqlExecutionViewVO view, int sqlChars, long now);
}
```

- **缓存内容**：`preview()` 生成的 `SqlExecutionViewVO`（只读、不可再改），而不是 `SqlExecutionUnitPlan`。原因：`preview()` 内部会对 plan 做 JSON 深拷贝并重建 `lockedSql/editableSql`，缓存 plan 等于每次命中都重复这份开销；缓存最终 VO 后命中即直接返回。
- **key**：`stmt.getProdDsId() + ":" + stmt.getHash()`。`dm_prod_release_stmt.hash` 在建单时已经算好（`ProdReleaseServiceImpl.java:1590-1591`），无需再次归一化/哈希；`hash` 为空时回退 `GovSqlHashUtils.hash(sqlContent)`。
- **失效**：TTL 10 分钟；容量按条目数 + SQL 字符总量双重上限，LRU 淘汰。预览是 `(dsId, SQL)` 的纯函数，多节点各自缓存一份即可，无需分布式一致性；数据源 SQL mode/版本变化的影响由 TTL 兜底。
- **失败不缓存**：`parse()` 抛 `ErrorMessageException` 时保持现状返回 `null`，避免把瞬时错误固化。
- **线程安全**：所有读写 `synchronized`；缓存值构造完成后只读。
- 修改 `SqlUnitJobAdapter.previewRelease(stmt)`：先查缓存，未命中再 `parse` + `preview`，命中/未命中都记录一次耗时日志（见 §4.7）。

> 备注：`assignIdentities` 每次生成随机 `unitId`（`SqlExecutionStateService.java:1169-1180`），缓存后同一 SQL 的预览 `unitId` 跨请求稳定，前端列表 key 也更稳定；与执行时真正计划的 `unitId` 本来就不同，语义不变。

### 4.2 详情接口参数化（P0）

**入参**（`ProdReleaseDetailFO`）：

```java
private Boolean includeSql;      // null/true = 返回 SQL 文本；false = 省略
private Boolean includePreview;  // null/true = 计算执行单元预览；false = 不算
```

默认值为 `null`，服务层按 `true` 处理，保证 Open API（`GovOpenApiServiceImpl.releaseDetail`）和旧前端行为不变。

**服务层**：

```java
ProdReleaseDetailVO getDetail(String puid, long releaseId); // 委托 (true, true)，保持现有契约
ProdReleaseDetailVO getDetail(String puid, long releaseId, boolean includeSql, boolean includePreview);
```

行为矩阵：

| includeSql | includePreview | 行为 |
|---|---|---|
| true | true | 现状（Open API / 旧调用方） |
| true | false | 首屏：SQL 全文返回；不算预览（无计划的 stmt `execution=null`） |
| false | false | 轮询：`sqlContent=null`；执行视图只保留状态/进度；不算预览 |
| false | true | 预留（不推荐日常使用） |

**启用条件（降低回归面）**：前端首屏拿到详情后计算 SQL 总长度（各 stmt `sqlContent.length` 之和）。总长度 < 64KB 的发布单继续走全量轮询（间隔见 §4.8）（与现状完全一致，不启用合并逻辑）；≥ 64KB 才启用 `includeSql=false` + 合并。这样绝大多数普通单据零回归，只有大 SQL 单据走新路径；阈值做成前端常量，可调。

**`includeSql=false` 的裁剪范围**：

- `StmtEntry.sqlContent = null`；
- `SqlExecutionViewVO.fullSql/lockedSql/editableSql = null`；
- **保留** `units[].unit.statements[].sql`：前端 `SqlExecutionUnits.unitSql()`（`SqlExecutionUnits.vue:248`）依赖它；保留后响应里恰好只有 1 份 SQL，已能满足目标。若后续还要进一步压缩，再按 §4.6 做「单元 SQL 也懒加载」；
- `execDetail`、`segments`、事件、`includedTickets`、`approvalProgress` 保持返回（均为小字段）。

实现方式：给 `SqlExecutionStateService` 增加重载

```java
public SqlExecutionViewVO view(DmSqlExecutionPlanDO plan) { return view(plan, true); }
public SqlExecutionViewVO view(DmSqlExecutionPlanDO plan, boolean includeSql) { ... }
```

`includeSql=false` 时跳过 `sqlText(lockedUnits)` / `sqlText(editableUnits)` 的拼接（`SqlExecutionStateService.java:838-839`），直接置空，省掉一份大字符串与一次拼接。

`ProdReleaseServiceImpl.getDetail` 内部三处调用改为传入 `includeSql`：

- `sqlExecutionStates.view(unitPlan)`（`:2071`、`:2112`）；
- `previewUnits(s)` 仅在 `includePreview=true` 时执行（`:2113-2115`）。

**Controller**（`GovReleaseController.detail`，`GovReleaseController.java:114-126`）：把 `fo.getIncludeSql()` / `fo.getIncludePreview()` 传给服务；Open API 路径不变。

### 4.3 执行单元预览懒加载（P1，解决「首次打开也要等解析」）

新增接口：

```
POST /govrelease/stmtUnits
{ "releaseId": 123, "stmtId": 456 }
→ ResWebData<SqlExecutionViewVO>
```

- 鉴权：`@RequestAuth(RefAnyOnes)`；服务层校验 `release.primaryUid == puid` 且 `stmt.releaseId == releaseId`，否则按不存在处理；
- 逻辑：
  1. `plan = sqlUnitJobAdapter.forRelease(stmt)` 存在 → `sqlExecutionStates.view(plan)`；
  2. 否则 `sqlUnitJobAdapter.isUnitRelease(stmt)` → `previewRelease(stmt)`（命中 §4.1 缓存）；
  3. 否则返回 `null`（非执行单元模式，本来就没有单元视图）。
- 前端首屏：详情用 `includePreview=false` 立即返回；页面渲染完成后，对 `execution == null` 的 stmt **顺序**调用该接口（一次一个，避免同时触发解析），拿到后写回 `stmt.execution`，并显示 loading 占位。

### 4.4 前端发布单详情轮询改造（P0）

`frontend/src/views/dbChange/releaseDetail.vue`：

1. `loadDetail(automatic, keepContent)`：
   - `automatic === true` → `{ releaseId, includeSql: false, includePreview: false }`；
   - 首次/手动刷新 → `{ releaseId, includeSql: true, includePreview: false }`；
   - 首次/手动刷新成功后触发 `loadStmtUnits()`（§4.3）。
2. 自动刷新不再调用 `loadOverrides()` / `loadRouteOverrides()`（`releaseDetail.vue:929-930`），这两个列表只在首次、手动刷新、本页操作后刷新。
3. 新增 `mergeReleaseDetail(current, incoming)`，按 `stmt.id` 合并：
   - `incoming.sqlContent == null` → 保留 `current.sqlContent`；
   - `incoming.execution` 存在：`fullSql/lockedSql/editableSql` 为 null 时用旧值补齐；
   - `incoming.execution == null` 且旧 stmt 有（懒加载得到的）预览 → 保留旧 `execution`；
   - 其余状态字段（`execStatus/execDetail/segments/planHash/execution.status/units[].status/result`）、`events`、`executeStatus`、`executionUnitProgress`、`approvalProgress` 用新值覆盖。
   - 合并后赋值 `this.detail = merged`，避免把 SQL 文本和懒加载结果冲掉。
4. `stmt.execution` 未变化时保持对象引用不变（合并时浅比较关键字段），让 `SqlExecutionUnits` / `ReadOnlyEditor` 不重复创建编辑器模型。
5. 轮询间隔按 §4.8 分档：执行中 10s、其他 30s、`RETURNED`/终态停止（单独常量，便于调整）。

### 4.5 工单详情 groupList（P1）

后端：

- `GovTicketV2TicketIdFO` 增加 `Boolean includeSql`（null/true = 现状）；
- `GovTicketV2ServiceImpl.groupList(puid, uid, ticketId, includeSql)`：
  - `includeSql=false` 时 `sqlContent/acceptedSql/acceptedUnits = null`；
  - 执行视图用 `sqlExecutionStates.view(editPlan, false)` 裁剪 `fullSql/lockedSql/editableSql`，保留单元状态与 `units[].unit.statements[].sql`；
  - Controller `groupList` 透传参数。

前端 `ticketDetail.vue`：

- 自动刷新（`automatic === true`）传 `includeSql: false`；
- 在 `retainTicketRows` 之前增加 `mergeGroupRowsForPoll(current, incoming)`：
  - `sqlContent/acceptedSql/acceptedUnits` 为 null 时回填旧值；
  - `execution.fullSql/lockedSql/editableSql` 为 null 时回填旧值；
  - 其余状态字段用新值；再走现有 `retainTicketRows`，内容未变的行保持原引用。
- 这样 `groupSqlContent()`（`ticketDetail.vue:2654`）的 `execution.fullSql || sqlContent` 回退链始终有值，复制/下载/查看不受影响。

### 4.6 渲染与交互优化（P2）

- `SqlExecutionUnits.vue` 三个分区默认改为折叠（至少 applied 默认收起；failed 默认展开，pending 视数量），首屏不渲染大块 `<pre>`/Monaco；折叠标题带「N 条 / 约 X 字符」摘要。
- `ReadOnlyEditor` 在折叠容器内用 `v-if` 延迟创建，避免为不可见的大文本创建 Monaco 模型。
- 工单详情 SQL 区块同理：超长 SQL 默认折叠预览，展开才创建编辑器。
- 以上属于用户可见 UI 改动，实施前按 `frontend/skill/ui-layout-consistency/SKILL.md` 评审，不与本方案的接口改造混在同一个提交里。

### 4.7 可观测性（P0）

- `SqlUnitJobAdapter.previewRelease`：缓存命中/未命中各打一条 INFO（带 `dsId`、`sqlHash` 前 12 位、`sqlChars`、`costMs`）；未命中样例：
  `[SqlUnitPreview] miss dsId=12 hash=ab12cd34 len=524288 cost=1830ms`
- `ProdReleaseServiceImpl.getDetail`：DEBUG 级别记录 `includeSql/includePreview`、stmt 数、总耗时；避免每 5s 的生产日志噪音。
- 前端可选：`performance.mark` 记录 detail 请求与渲染耗时，仅开发/调试开关下上报。

### 4.8 轮询策略：取消固定 5s（P0，低风险、建议先上线）

现状问题：

- `releaseDetail.vue` 只判断 `detailUnmounted`，**没有判断 `document.hidden`**：标签页切到后台仍按 5s 请求；
- 停止条件只有 `DONE/REJECTED/CANCELLED`（`releaseDetail.vue:935`）。`RETURNED`（等待重新提交）、`PAUSED`、`PARTIAL_FAILED`（等待人工处理）这些“等人操作”的状态会**无限 5s 轮询**；
- `ticketDetail.vue` 已判断 `document.hidden`（`ticketDetail.vue:2417`），但同样是固定 5s。

按状态分档（两端统一实现为一个常量表，便于调整）：

| 页面状态 | 建议间隔 | 理由 |
|---|---|---|
| 发布单 `EXECUTING` / `PAUSING`、工单 `PRECHECK_PENDING` / `PRE_INIT_WAIT` / `PRE_INIT_RUN` / `RUNNING` / `WAIT_EXEC` | 10s | 后台检查/执行/待调度需要实时性 |
| 发布单 `APPROVING` / `APPROVED` / `PAUSED` / `PARTIAL_FAILED` / `REVISING`、工单 `WAIT_APPROVAL` / `WAIT_CONFIRM` / `EXEC_FAIL` / `EXEC_PAUSE` / `REVISION` / `WAIT_RELEASE` | 30s | 等人操作或变化由用户触发，无需高频 |
| 发布单 `DONE` / `REJECTED` / `CANCELLED` / `RETURNED`、工单 `REJECTED` / `FINISHED` / `CLOSED` / `CANCELED` / `FAILED` | 停止 | 终态或等待用户重新提交，自动刷新无意义 |
| 标签页隐藏 | 暂停；重新可见（`visibilitychange`）或窗口获得焦点时立即刷新一次 | 避免后台常驻请求 |

推荐实现：

1. 抽一个 `nextPollDelay(status, page)` 纯函数 + 单测；
2. `releaseDetail.vue` 增加 `document.hidden` 判断，并在 `visibilitychange` 时立即刷新；
3. `ticketDetail.vue` 保持 hidden 判断，间隔改为按状态取值；
4. `RETURNED` 页面不自动轮询，改为提交/撤销成功后主动刷新。

> 这一步不改变接口、不改数据结构，可以独立先行上线，先拿到“后台标签页不再持续打请求、等待审批不再 5 秒一次”的收益；后续再做 §4.2 的裁剪和合并。
>
> 说明：现有 `/ws/channel` WebSocket 通道（`WsChannel`）已有事件总线，理论上可以用推送替代轮询；但需要把审批回调、执行进度、分段/批处理状态等所有变更点接进去，改动面远大于本方案，本期不做，作为后续演进方向。

## 5. 兼容性

1. 两个新参数默认 `null` → 服务层按 `true` 处理，Open API（`GovOpenApiServiceImpl.releaseDetail`）、旧前端、脚本调用行为完全不变。
2. `SqlExecutionStateService.view(plan)` 原签名保留，内部委托 `view(plan, true)`。
3. `ProdReleaseService.getDetail(puid, releaseId)` 原签名保留，内部委托 `(true, true)`。
4. `GovTicketV2TicketIdFO` 使用 `@JsonIgnoreProperties(ignoreUnknown = false)`，新增字段对旧前端无影响（旧前端不传该字段）。
5. 新接口 `/govrelease/stmtUnits` 为纯新增，不改动现有路由。
6. 无数据库迁移、无新增依赖（缓存用 JDK `LinkedHashMap` 实现）。

## 6. 测试计划

### 后端单测

- `SqlUnitPreviewCacheTest`（新增）：命中/未命中、TTL 过期、条目数淘汰、总字符上限淘汰、失败不缓存。
- `ProdReleaseServiceImplTest`（扩展）：
  - `includeSql=false` 时 `sqlContent/fullSql/lockedSql/editableSql` 为 null，`units[].unit.statements[].sql` 仍存在；
  - `includePreview=false` 时不调用 `sqlUnitJobAdapter.previewRelease`（Mockito verify never），无计划 stmt 的 `execution` 为 null；
  - 默认重载仍返回全量（回归）。
- `SqlExecutionStateServiceTest`（扩展）：`view(plan, false)` 的裁剪与 `view(plan)` 的全量对照。
- `GovTicketV2ServiceImpl` 相关测试（扩展）：`groupList(..., false)` 裁剪字段；`true`/null 保持现状。
- `GovReleaseControllerAuthTest`（扩展）：新接口的鉴权与跨租户 not-found。
- 新增接口服务测试：计划存在返回 plan 视图；无计划且单元模式返回缓存预览；非单元模式返回 null。

### 前端检查

- `cd frontend && npm run lint`；
- `npm run check-i18n`（如新增 loading 文案）；
- 相关单测：`frontend/tests/unit/publicReleaseDetail.spec.js` 等；如无覆盖，按项目规则不强行新增测试类，用浏览器流程复测。

### 手工 / 浏览器复测

按 `tests/frontend/` 规则补充或更新流程文档（若涉及用户可见行为）：

1. 超长 SQL 发布单：首次打开、停留 1 分钟观察轮询、手动刷新、切换标签页、执行中观察单元进度；
2. 普通 SQL 发布单：回归首屏、轮询、执行、修订、退回、重提；
3. 工单详情（PRE_DDL / PROD_DML）：自动刷新时 SQL 不丢、复制/下载可用、修订编辑器内容正确；
4. Open API `releaseDetail`：字段与行为不变；
5. 公开链接/无权限用户：不因新参数出现字段缺失异常。

## 7. 实施顺序

| 阶段 | 内容 | 依赖 |
|---|---|---|
| P0-0 | 轮询策略（§4.8）：状态分档间隔、`document.hidden` 暂停、`RETURNED` 不自动轮询、可见性恢复立即刷新 | 无（可先上线） |
| P0-1 | `SqlUnitPreviewCache` + `SqlUnitJobAdapter.previewRelease` 接入 + 单测 | 无 |
| P0-2 | `SqlExecutionStateService.view(plan, includeSql)` + `ProdReleaseDetailFO` 参数 + `getDetail` 重载 + Controller 透传 + 单测 | P0-1 |
| P0-3 | `releaseDetail.vue` 自动刷新改裁剪参数 + `mergeReleaseDetail`（按 64KB 阈值启用）+ override 请求收敛 | P0-2 |
| P1-1 | `/govrelease/stmtUnits` + 首屏懒加载 | P0-2 |
| P1-2 | `groupList` `includeSql` + `ticketDetail.vue` 合并 | P0-2（可与 P1-1 并行） |
| P1-3（可选） | 执行中 `readPlan` 解析缓存（按 `planId + revision` 短 TTL），降低执行中轮询成本 | P0-2 |
| P2 | 执行单元分区默认折叠、编辑器懒创建 | P1 |
| 收尾 | 文档更新（本文档 + `docs/governance/openapi-orchestration.md` 若涉及接口说明）、性能数据留档 | 全部 |

建议按 P0 → P1 顺序上线；P2 单独提交，避免 UI 评审阻塞性能修复。

## 8. 风险与回滚

| 风险 | 处置 |
|---|---|
| 缓存占用内存（最多 8 条 / 16MB SQL） | 常量可调；命中率不足或内存告警时把 `MAX_ENTRIES` 调小或关闭缓存（保留参数化裁剪仍有效） |
| 预览缓存陈旧（SQL mode/版本变更） | TTL 10 分钟；如出现异常，`previewRelease` 回退为不缓存路径 |
| 前端合并漏字段导致展示缺失 | 合并函数按字段白名单实现并加注释；**按 64KB 阈值只在超长 SQL 单据启用**（普通单据走原路径）；手工复测覆盖复制/下载/修订；出问题可临时让前端不传 `includeSql=false` 回退到全量 |
| 懒加载预览的响应竞态 | 请求携带 `releaseId + stmtId`，响应回来校验当前页面仍是同一发布单/语句，否则丢弃；路由离开时取消/忽略在途请求 |
| 执行中轮询仍会解析 `planJson` | `view(plan)` 每轮 `readPlan` 会 JSON 解析 planJson（含 SQL 文本），这是本方案未完全消除的残留成本；执行中按 §4.8 为 10s，如仍有压力上 P1-3 的按 `planId + revision` 短 TTL 缓存，或将执行中间隔调到 30s |
| 首次打开的大文本渲染成本 | 服务端优化只能解决解析和传输；Monaco 渲染 MB 级 SQL 仍慢。若首屏指标不达标，必须配合 §4.6 的默认折叠/懒渲染；短期可先限制默认展示行数（如前 200 行 + 展开全文） |
| 旧前端 + 新后端 | 默认参数为全量，无影响 |
| 新前端 + 旧后端 | 新参数被忽略（`@JsonIgnoreProperties(ignoreUnknown=false)` 会拒绝未知字段！）→ **必须先升级后端再发布前端**；或将 FO 改为 `ignoreUnknown = true` 并同步评估。建议发布顺序：后端 → 前端 |

> 发布顺序注意：`GovTicketV2TicketIdFO` 当前 `ignoreUnknown = false`，新增字段上线前必须确认前后端版本顺序；`ProdReleaseDetailFO` 未声明该注解，Spring 默认忽略未知字段，但仍建议后端先行。

## 9. 附：钉钉桥接出站问题的运维处置（与本方案独立）

`SocketException: Socket closed` 来自 console 调用桥接服务的 OkHttp 连接（`DingBridgeClient.java:100-117`），不是桥接业务错误：

1. 后端日志搜 `[DingBridge] outbound call to ... failed`：失败发生在约 `dingBridgeTimeoutMs`（默认 10000ms）后 → 读超时；毫秒级失败 → 连接/中间层问题；
2. 核对系统设置 `dingBridgeBaseUrl`（协议/端口/前缀）、`dingBridgeTimeoutMs`；确认 console 机器到桥接的连通性；
3. 若桥接创建钉钉实例稳定超过 10s，把 `dingBridgeTimeoutMs` 调到 30000~60000，并同步放宽中间层 `proxy_read_timeout`；
4. 修复前可关闭止血开关 `dingBridgeOutboundEnable`（热生效），修复后在详情页用「重新发起」补发；桥接按 `(bizType, bizId)` 幂等，重发不会产生第二个钉钉实例；
5. 出站失败不影响本地工单/发布单状态，但会让审批停在 `APPROVING`，从而放大本方案的轮询问题——建议两件事并行处理。
