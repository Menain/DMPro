# OpenAPI 对外契约校准（2026-12）

## 背景

上线前按「`openapi-user-guide.cn.md`（用户指导）↔ `openapi-reference.cn.md`（对接参考）↔ `skills/dbms-ai-sql`（AI 调用约束）」三方校对，并用 skill 实际跑了一轮 OpenAPI 用例。校对期间确认 MCP 通道已全局关闭、`dmEnableMCP` 开关已无 UI 入口，同时测出 `listLeaf` 的入参校验缺陷，两处需要改代码，其余为文档口径修正。

本文件记录**代码改动**及其影响，文档修正清单见 §4。

## 代码改动 1：数据源浏览接口解除 `dmEnableMCP` 门禁

### 改动前

`DataSourceApi` 的 5 个接口（`dsSettings` / `listDs` / `detailDs` / `listLevels` / `listLeaf`）在入口调用 `isEnableMcp(puid)`（`BasicApi`）：

- `dmEnableMCP` 是根账号偏好，`RootUserConfig` 默认值 `"false"`；
- 前端偏好页的 `mcp` 页签是 `hidden: true`（`frontend/src/views/system/preferenceConfig.js`），控制台已无法开启；
- MCP 通道本身由 `clouddm.mcp.enabled=false` 全局关闭，且 `McpToolsController` 另有 `!mcpEnabled || !isEnableMcp` 双重判断。

即：在默认部署下，这 5 个 `/api/open/datasource/*` 浏览接口一律返回 `AI_MCP_DISABLE_ERROR`，且没有可用的开启入口。skill 的第一步（`listLevels` 定位环境/数据源）因此不可用。

### 改动后

`DataSourceApi` 删除 5 处 `isEnableMcp` 调用，类不再 `extends BasicApi`，清理随之无用的 `ErrorMessageException` / `DmI18nUtils` / `I18nDmMsgKeys` 导入；`dsSettings` 中只服务于开关校验的 `puid` 局部变量一并删除。

浏览接口现有的授权链路不变：

1. 环境层、数据源层按「拥有任一数据源权限」过滤；
2. 下钻 ≥2 级、`listLeaf` 需要目标数据源 `DM_DAUTH_QUERY`（`checkBrowseAuth`）；
3. 结果再按 `getAllowBrowseInfo` 的对象级授权过滤。

### 不受影响的面

| 面 | 说明 |
|----|------|
| 控制台页面 | 库表浏览走 `BrowseController`（`/rdp/console/.../browse/*`），从不检查该开关 |
| 其他 OpenAPI | `query/syncQuery`、`dbchange/*`、`pocsync/*` 均不检查该开关（`DbChangeOpenApi` 虽曾 `extends BasicApi`，但未调用） |
| MCP 通道 | `McpToolsController` 仍要求 `clouddm.mcp.enabled=true` 且租户 `dmEnableMCP=true`，当前全局关闭 |

### 兼容性

只放宽、不收紧：原先可用的调用行为不变；原先被 `AI_MCP_DISABLE_ERROR` 拒绝的调用现在按数据源权限正常返回。不改变任何请求/响应字段，客户端无需调整。

`dmEnableMCP` 配置项本身保留（MCP 控制器仍在用），只是不再影响 OpenAPI。

## 代码改动 2：`listLeaf` 的 `leafType` 入参校验

### 改动前

`DataSourceApi.listLeaf` 直接 `UmiTypes.valueOfCode(fo.getLeafType())`，而 `valueOfCode` 只匹配枚举 `typeName`（大小写不敏感），无法识别时返回 `null`。`null` 一路传到元数据层（`LocalDsSchemaService.listLeaf` 的 `leafType.getTypeName()`）抛 `NullPointerException`，最终由全局异常处理包装成 `code="10001"`。

实测触发过的情况：

| 传入 | 结果 |
|------|------|
| `TABLE` / `Table` / `table` | 正常 |
| `VIEW` / `TRIGGER` | 正常 |
| `FUNC` / `PROC` | 正常（注意不是 `Function` / `Procedure`） |
| `RdbTable` / `Procedure` / `Function` | `code="10001"` + `NullPointerException` |
| `SEQUENCE` | `UnsupportedOperationException`（MySQL 适配器无序列元数据） |

### 改动后

`leafType` 解析为 `null` 时抛 `IllegalArgumentException("unsupported leafType: " + 原值)`，由全局异常处理返回 `code="10001"` 与明确文案，不再出现 NPE。与 `syncQuery` 的 `queryType` 非法值处理方式保持一致。

`UmiTypes.typeName` 的合法取值（本次在文档中列出）：`TABLE`、`VIEW`、`TRIGGER`、`FUNC`、`PROC`、`SEQUENCE`、`MATERIALIZED`、`SYNONYM`、`KEY` 等。

某一类型是否真正可查由数据源实现决定：MySQL 不支持 `SEQUENCE`；`FUNC` / `PROC` 视数据源是否实现对应元数据查询，可能返回空数组。属于数据源能力差异，不在本次代码改动范围。

## 4. 文档同步清单

| 文件 | 内容 |
|------|------|
| `docs/reference/openapi-reference.cn.md` | 删除 MCP 通道章节，附录 8.x → 7.x；修正治理接口路径计数（25 路径 / 26 路由）；`tickets` 补归属筛选与数据源授权说明；`pairs` 的 `projectGroupId` 改为必填；`syncQuery` 错误语义按实现拆开（执行期失败 `code="1"` + `msgList`）；`rows` 补单元格结构 `rows[].data[].value`；`listLeaf` 补 `leafType` 枚举码与数据源能力差异；`tickets/detail` 不存在与跨租户统一 `data: null`；`ledger/preview` 补 `code="1001"` 文案 |
| `docs/reference/openapi-user-guide.cn.md` | 提交改为「要求预发侧任一数据源权限」，重提/重试只看归属；`ownership/list` 请求体允许空或 `{}`（`BodyDigest` 按实际字节）；新增 `pairs` 查询（§6.6.1）；`releases/create` 补 `publicLinkToken` / `skipOutbound`；POC 明确异步触发；`listLeaf` 枚举码；`syncQuery` 错误语义与 `rows` 单元格结构；台账响应字段补全；同步删除 MCP 说明 |
| `skills/dbms-ai-sql/SKILL.md` | `ledger/list` 改 `pageNum`/`pageSize` 并补字段；补 `DIRECT` 前置条件、`retryChecks`、`resubmit` 边界、`pocsync`、`dsSettings`、10 MB/413；补 `leafType` 枚举码；修正 `approvalMode` 非法值语义；失败表补 SQL 报错走 `msgList`；`syncQuery` 响应补 `rows[].data[].value` |
| `docs/reference/project-capabilities-and-integration.cn.md` | 「部分数据源浏览 Open API 也受该开关约束」改为只按数据源权限过滤 |

### skill 客户端

`skills/dbms-ai-sql` 是随本次校对一起更新的调用端（目录未纳入 git，单独说明）：

| 文件 | 改动 |
|------|------|
| `dbms.py` + `SKILL.md` 附录副本 | 成功判定由只认 HTTP 200 改为 `str(envelope["code"]) == "1"`；新增 497/498/499 的 `AUTH_ERROR_HINTS`，HTTPError 时输出对应提示；未新增 `ledger` 子命令，台账查询走 `raw`；`print_sql_result` 按真实结构 `rows[].data[].value` 取值（旧代码把行当字典用 `row.get(column)`，非 `--json` 输出时所有单元格显示 `None`） |
| `SKILL.md` | 见上表；另补 `dsSettings`、`leafType` 枚举码、`syncQuery` 错误语义、`ledger` 分页字段等 |

## 5. 验证与生效

- `DataSourceApi` 改动仅做 `javac -XDshould-stop.at=PARSE` 语法检查（未带 classpath）；未跑单测与构建，按项目约定由使用方自行验证。
- 后端改动需重启后生效；前端无改动。
- 建议联调回归：`datasource/listLeaf` 传 `TABLE` / `RDBTable`（期望 10001 + `unsupported leafType`）；`listLevels` 在 `dmEnableMCP=false` 的租户下可正常返回环境与数据源。

### 联调进展

2026-12 第二轮 OpenAPI 用例：PASS 68 / FAIL 0 / SKIP 19。其中文档侧修正（`pairs` 空 `projectGroupId` 返回 `code="0"`、`detailDs` 不存在返回 `10302`、路由计数 41/42）已与实测一致。

当轮测试实例是在 `dmEnableMCP=true` 下跑的，且 `listLeaf` 传非法值仍报 NPE，说明**该实例尚未包含本文两处代码改动**。重启新包后需复测：

1. `dmEnableMCP` 保持 `false`，`listDs` / `listLevels` / `listLeaf` 应正常返回（不再返回 `AI_MCP_DISABLE_ERROR`）；
2. `listLeaf` 传 `RdbTable` 应返回 `code="10001"` + `unsupported leafType: RdbTable`，不再是 NPE。

第三轮按 user-guide 逐接口验证后，又确认/修正了四处文档口径（对应记录见 §4 各文件行）：

- `listLeaf` 的 `leafType`：MySQL 族适配器实际只实现 `TABLE`/`VIEW`/`TRIGGER`/`FUNC`/`PROC`，`SEQUENCE`/`KEY` 等枚举码执行期报 `UnsupportedOperationException`（`10001`），文档已按此说明；
- `tickets/statements`：不存在、跨租户、非治理 V2 工单返回 `data: null`；治理 V2 工单无语句组返回 `groups: []`；
- `ownership/list`：空 body 与 `{}` 均可调用，`BodyDigest` 必须按实际发送字节计算；
- `ledger/preview`：失败文案按原因区分三种（跨项目组 / 已离开台账 / 链接复用校验失败）。实测拿到最后一种通常是旧版本或链接复用校验失败，不是台账判定本身。

同轮测试还确认 skill 客户端存在显示缺陷：`QueryApi` 的 `rows` 实际为 `ResultSetRow{rowId, data: List<ResultSetValue{value, mask, error}>}`，旧 `print_sql_result` 按 `row.get(column)` 取值导致非 `--json` 输出全为 `None`。仓库内 `skills/dbms-ai-sql/dbms.py` 与 `SKILL.md` 附录已改为读取 `rows[].data[].value`，两份内容保持一致。                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                

## 6. 代码改动 3：发布单的用户建单 / 撤销入口

### 背景

接口创建生产发布单时,发布单详情显示「钉钉已发起」但实际没有钉钉流程;反过来,用户经接口撤销工单(`tickets/cancel`)也不会撤销钉钉流程。两个现象同源:

1. `releases/create` 的语义是「发布单已由桥接在外部建过审批流程」,固定 `skipOutbound=true`(审批工单出站状态直接记 `STARTED`);
2. `tickets/cancel` / `applyExternalApprovalResult` 遵守**端到端隔离**:入站命令假定外部流程已由桥接自行撤销,平台不再通知钉桥。

用户 / skill 自己调接口建单时这两个前提都不成立,因此需要独立入口,而不是在既有接口上增加参数或改变其语义。

### 改动后

| 入口 | 使用方 | 出站行为 |
|---|---|---|
| `POST /api/open/dbchange/releases/create` | 桥接 / autoOps(外部流程已创建) | 不发钉钉流程,出站记 `STARTED` |
| `POST /api/open/dbchange/releases/create-by-token` | autoOps(工单汇总链接) | 同上,固定跳过出站 |
| `POST /api/open/dbchange/releases/create-with-approval` | 用户 / skill | 发起审批流程(与控制台「转发布单」一致) |
| `POST /api/open/dbchange/releases/cancel-with-approval` | 用户 / skill | 本地撤销并通知钉桥 `flows/cancel` |

**create-with-approval**:`GovOpenApiServiceImpl.createReleaseInternal(..., skipOutbound)` 统一收口,仅有该入口传 `skipOutbound=false`;请求中的 `skipOutbound` 字段被忽略。External 通道下仍要求申请人具备钉钉身份、`changeDesc` 必填。

**cancel-with-approval**:

- 权限:发布单创建人、主账号或维护者,否则 `GOV_OPEN_RELEASE_CANCEL_FORBIDDEN`;跨租户按不存在处理;
- 前置:发布单 `APPROVING` / `APPROVED`,审批 `WAIT_APPROVAL` / `WAIT_CONFIRM` / `WAIT_EXEC`,且无执行历史,否则 `GOV_OPEN_RELEASE_TERMINATION_INVALID` 且零副作用;
- 副作用:审批流程与未结束节点关闭、审批单置 `CANCELED`、发布单 → `CANCELLED`、删除语句/库/分段快照行、追加 `RELEASE_CANCELLED` 事件,最后尽力而为地调用 `DingBridgeOutboundService.notifyCancelFlow(REASON_LOCAL_CANCELED)`;无流程标识时跳过,钉桥失败只告警、不回滚本地撤销。

**控制台入口与接口一致**:发布单详情页新增「撤销发布单」按钮,调用 `POST /api/entry/govrelease/cancel`(原 RETURNED 作废入口扩展为按状态分发):

- `RETURNED` → 既有作废逻辑(主账号/维护者);
- `APPROVING` / `APPROVED` 且未执行 → 与 `releases/cancel-with-approval` 完全相同的逻辑(创建人/主账号/维护者、关闭审批、置 `CANCELLED`、清理快照、通知钉桥)。

按钮只在这两种状态下对创建人/主账号/维护者展示;执行开始后(`EXECUTING`/`PAUSED` 或存在执行历史)不再提供入口,后端仍以执行历史守卫兜底。

新增文件:`DbChangeReleaseCancelFO`、`ProdReleaseCancelWithApprovalTest`。

### 测试

`cd backend && ./gradlew :cgdm-console:test --tests "...ProdReleaseCancelWithApprovalTest" --tests "...GovOpenApiServiceImplTest" --offline`

- `ProdReleaseCancelWithApprovalTest`:10/10(创建人 / 主账号 / 维护者可撤销;非创建人且非维护者拒绝;跨租户 not-found;有执行历史拒绝;执行中拒绝;控制台入口按状态分发);
- `GovOpenApiServiceImplTest`:32/32(含 `createReleaseWithApproval` 强制出站、`cancelReleaseWithApproval` 委托);`ProdReleaseServiceImplTest` 70/70、`DingBridgeCancelNotifyTest` 18/18。

### 文档同步

| 文件 | 内容 |
|------|------|
| `docs/reference/openapi-reference.cn.md` | 计数 43 路径 / 44 路由(治理 27/28);新增 §4.12.3 `releases/cancel-with-approval`;通道约束列表补入 |
| `docs/reference/openapi-user-guide.cn.md` | 新增 §6.4.5 撤销发布单(权限、前置状态、与 `tickets/cancel` 的区别);§8 权限说明补入 |
| `docs/reference/project-capabilities-and-integration.cn.md` | 计数 43/44;路由表、请求类型表补入 |
| `docs/governance/openapi-orchestration.md` | 命令清单后注明两个用户入口及其与 `tickets/cancel` 的隔离语义 |
| `docs/integration/dingtalk-ledger-connector.md` | 桥接继续使用 `tickets/cancel`,不应调用两个用户入口 |
| `skills/dbms-ai-sql/SKILL.md` | 补充 `releases/cancel-with-approval` 的 `raw` 用法与权限 |

### 生效

后端改动需重启后生效;前端无改动。
