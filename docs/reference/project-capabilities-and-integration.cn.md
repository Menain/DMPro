# 当前实现功能与外部对接索引

> 面向需要理解本仓库并接入外部系统的 AI 和开发者。静态基线：Git 15bda51c 与 2026-10-27 可见工作区；工作区含未提交功能改动。历史文档使用 CloudDM 名称，近期界面文案使用 DBMS。本文件是源码索引，不代表运行验收、部署配置或 API 兼容性承诺。

## 1. 对接面与系统结构

| 对接面 | 入口 | 身份/用途 |
|---|---|---|
| HTTP Open API | `/api/open/*` | 平台账号 AK/SK；数据源、同步查询、变更治理，共 26 个 POST 路由 |
| MCP | `/api/mcp/clouddm` | AK/SK；发现并调用映射到 Open API 的工具，需启用 MCP |
| CI/CD 入站 | `/cicd/webhook/*` | 流程和 Webhook 配置；SCM 事件或主动触发 |
| Provider 回调 | `/callback/*` | SSO、外部事件和登出回调，依具体 Provider 协议 |
| Web 控制台内部 API | `/api/entry/*` | 登录会话/JWT 及逐接口权限；供页面和管理操作使用 |
| Skill 分发 | `/api/skill/*` | 内网公开（无 JWT / AK-SK）；dbms-ai-sql 版本清单、zip 包与单文件下载；优先读取运行目录旁的 `skills/dbms-ai-sql/`（或 `-Dclouddm.skill.dir`），文件变更后无需重启即生效 |

外部应用优先采用 Open API。控制台路由虽可见，但不能视为公开稳定契约。后端为 Java/Spring 多模块工程，`backend/clouddm-platform/` 提供平台能力，`backend/clouddm-boot/` 提供启动与初始化，`backend/clouddm-plugins/` 提供数据源与 Provider 插件，`frontend/` 为 Vue 3 控制台。Alone 与 Console + Sidecar 是两种部署形态；安装/初始化路径只在对应模式下有意义。项目概览见 [README](../README.cn.md)。

## 2. 当前可见功能

| 功能域 | 实现入口和行为 | 对接边界 |
|---|---|---|
| 用户、组织、登录 | `/user`、`/role`、`/permGroup`、`/mfa`；账号、角色、权限组、MFA、AK/SK 和 SSO Provider | 管理主要通过控制台。OIDC 首次建号可按部门映射权限组，见 [本期需求](../../.trellis/tasks/archive/2026-10/10-25-dept-permgroup-mapping/prd.md)；真实 IdP 行为需联调 |
| 数据源与环境 | `/datasource`、`/dsenv`、`/envparam`、`/browse`；连接、环境、配置、元数据浏览 | 10 个数据源 Open API。插件包括 MySQL、PostgreSQL、Oracle、SQL Server、Redis、MongoDB 等；方言能力不保证完全相同 |
| 查询与对象管理 | `/query`、`/editor`、`/browse`；编辑器、查询/计划、会话、结果处理、对象属性与编辑 | 对外只有同步查询 Open API；交互式查询另涉及内部 API 和 WebSocket |
| 权限与安全 | `/auth`、`/security`、`/audit`；资源与功能授权、数据范围/规则、SQL 和操作审计 | AK 调用仍受账号、租户、资源权限及接口校验约束 |
| 审批与治理 | `/approval`、`/dbChangeV2`、`/govrelease`、`/govledger`、`/dbPair`、`/govPatrol`、`/ghost`、`/dmlBatch`；工单、PRE_DDL、PROD_DML、发布单、库映射、台账、预检、Ghost 与分批 DML | 15 个治理 Open API；状态与审批轮次规则见 [编排指南](../governance/openapi-orchestration.md)。不能据此推断发布侧 DML_BATCH 执行器已开放。预检对「本工单新建且库内不存在」的表跳过其后续 DML 的 EXPLAIN 校验；预检失败时管理员可 `adminRetrySubmission` 重试或在填写原因后 `forceSkipPrecheck` 强制进入审批（仅首次 SUBMIT）；预检排队/执行中可 `abortPrecheck` 强制停止（仅逻辑终止任务，不打断已发出的远端 EXPLAIN） |
| CI/CD 与外部平台 | `/cicd`、`/devops`；变更流程、SCM/IM 配置、Webhook | Git Push、Webhook、HTTP 触发依具体流程配置 |
| 运维 | `/cluster`、`/worker`、`/asynctask`、`/session`、`/slowSql`、`/lockAnalysis`、`/space`、`/opsDefaults` | 控制台/运维能力，初始化和测试辅助路径不属于一般业务对接；`/opsDefaults` 为四个只读诊断页面的进入默认项（管理员配置、全账号生效） |

数据源插件见 `backend/clouddm-plugins/clouddm-ds/`。模块存在不意味着每种数据源都具备相同的 DDL、对象编辑、审核或执行计划能力。认证 Provider 与 SCM/IM 适配也应分别核对插件和实际配置。

## 3. Open API 认证和响应

Base URL 为 `https://<部署主机>/api/open`；当前共 43 个路径 / 44 个路由（`ledger/list` 支持 GET/POST），其余均为 POST。通常发送 JSON；`/datasource/updateaccountandpassword` 使用 multipart。每次请求携带六个公共参数：`AccessKeyId`、`Signature`、`SignatureMethod`、`SignatureNonce`、`Timestamp`、`BodyDigest`。全部置于 query 或全部置于 header；服务端先读 query，任一项为空时整体转读 header。`Timestamp` 为 epoch 毫秒，允许偏差 ±5 分钟。`BodyDigest` 为最终发送请求体原始字节的 SHA-256 小写十六进制值。

**鉴权边界：**JWT 拦截器虽先于 AK/SK 拦截器执行，但 `JwtManager.ignoreVerify` 仅将 `/api/entry` 等路径纳入 JWT 校验，`/api/open` 和 `/api/mcp` 会跳过 JWT，再由各自的 AK/SK 拦截器校验。因此代码允许仅凭有效 AK/SK 调用开放接口；仍需按目标环境联调验证权限、配置和业务状态。

签名输入是除 `Signature` 外的七项：五项线上参数（`AccessKeyId`、`SignatureMethod`、`SignatureNonce`、`Timestamp`、`BodyDigest`），加上服务端从真实请求推导的 `HttpMethod` 与 `Path`（客户端按实际发出的方法与路径参与签名，二者不随请求发送）。按 key 字典序，对 key/value 逐项 percent encode，以 `&` 连接，再对整个字符串 percent encode，最后用 SK 做 HMAC-SHA1 并 Base64；`SignatureNonce` 在 ±5 分钟窗口内重复按重放拒绝。以 [签名源码](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/component/openapi/OpenApiSigner.java)和[认证拦截器](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/component/openapi/OpenApiSessionManager.java)为准；[开放 API 参考](openapi-reference.cn.md)有 Java/Python 客户端示例。

签名层缺公共参数返回 HTTP 499，账号不存在或不可用为 498，签名/时间戳/摘要无效为 497，响应体为 `{}`。通过认证后，业务结果使用 `ResWebData` 或 `ResApiData` 信封；应检查 `code`（`"1"` 成功、`"0"` 失败）、`msg`、`data`，部分信封还含 `requestId`。HTTP 成功不等于业务成功。请求/响应字段以各控制器方法关联的 FO/VO 为准。[开放 API 详细参考](openapi-reference.cn.md)覆盖当前 43 个路径 / 44 条路由；治理编排的时序与边界另见[编排指南](../governance/openapi-orchestration.md)。

### 3.1 Open API 端点清单

表中路径均接在 `/api/open` 后，方法均为 POST。准确源码行号见第 6 节；请求字段和状态条件见上述字段参考及[治理编排指南](../governance/openapi-orchestration.md)。

| 路径 | 用途 | 控制器 |
|---|---|---|
| `/datasource/dsSettings` | 数据源类型设置及层级信息 | DataSourceApi |
| `/datasource/listDs` | 当前账号可见数据源 | DataSourceApi |
| `/datasource/detailDs` | 数据源详情 | DataSourceApi |
| `/datasource/listLevels` | 层级浏览 | DataSourceApi |
| `/datasource/listLeaf` | 叶级对象列表 | DataSourceApi |
| `/datasource/deleteds` | 删除数据源 | DataSourceApi |
| `/datasource/updatedatasourcedesc` | 更新备注 | DataSourceApi |
| `/datasource/updateaccountandpassword` | 更新连接凭据，multipart | DataSourceApi |
| `/datasource/querydsconfig` | 查询扩展配置 | DataSourceApi |
| `/datasource/upsertdsconfig` | 写入扩展配置 | DataSourceApi |
| `/query/syncQuery` | 同步查询/查询计划；单条语句 30 秒 Statement timeout，HTTP 等待上限 54 秒 | QueryApi |
| `/dbchange/tickets` | 工单列表 | DbChangeOpenApi |
| `/dbchange/tickets/statements` | 工单语句组 | DbChangeOpenApi |
| `/dbchange/tickets/detail` | 工单详情 | DbChangeOpenApi |
| `/dbchange/tickets/approve` | 审批通过 | DbChangeOpenApi |
| `/dbchange/tickets/reject` | 审批拒绝 | DbChangeOpenApi |
| `/dbchange/tickets/cancel` | 撤销 | DbChangeOpenApi |
| `/dbchange/tickets/return` | 执行失败退回 | DbChangeOpenApi |
| `/dbchange/tickets/execute` | 触发执行 | DbChangeOpenApi |
| `/dbchange/tickets/submit` | 代提交 | DbChangeOpenApi |
| `/dbchange/tickets/resubmit` | 异步代重提 | DbChangeOpenApi |
| `/dbchange/tickets/retryChecks` | 重试失败的后台检查 | DbChangeOpenApi |
| `/dbchange/releases/detail` | 发布单详情 | DbChangeOpenApi |
| `/dbchange/releases/return` | 退回发布单 | DbChangeOpenApi |
| `/dbchange/releases/create` | 从合格台账建发布单（桥接场景，不发起钉钉流程） | DbChangeOpenApi |
| `/dbchange/releases/create-with-approval` | 建发布单并创建审批流程（用户/skill 场景） | DbChangeOpenApi |
| `/dbchange/releases/cancel-with-approval` | 撤销发布单并撤销钉钉审批流程（创建人/主账号/维护者） | DbChangeOpenApi |
| `/dbchange/releases/resubmit` | 发布单重提 | DbChangeOpenApi |
| `/dbchange/ledger/list` | 台账过滤与分页列表 | DbChangeOpenApi |

`/dbchange/ledger/list` 请求为 `DbChangeLedgerListFO`，可设 `ticketType`、`promoted`、`pageNum`、`pageSize`；返回 `ResWebData<List<OpenDbChangeLedgerTicketVO>>`，当前页列表没有 total。台账是可合并工单的摘要投影，不提供全文 SQL 详情；详见[编排指南 §5.10](../governance/openapi-orchestration.md)。治理命令还需满足工单/发布单状态、通道、操作者和审批轮次守卫，不能将重试视为任意重复执行。调用 `tickets/approve` 只同步审批通过结果；如需立即执行，外部项目须在成功后单独调用 `tickets/execute`，也可以等待控制台人工确认。

POST /api/open/dbchange/releases/detail 返回的 ProdReleaseDetailVO.executeStatus 是“成功的发布单语句快照行数/当前发布单语句快照总行数”，例如 33/100。它跨生产库汇总；PENDING、EXECUTING、FAILED 均不计入分子。一个快照行可能包含多条 SQL，因此此字段不是逐条 SQL 的序号；整单退回、拒绝或撤销后若语句快照被删除，结果为 0/0。控制台 /api/entry/govrelease/detail 使用同一详情 VO。

### 3.2 请求和返回类型速查

类型名是 Java 源码中的 FO/VO 或信封类型；详情以控制器方法和类型定义为准。

| 路径 | 请求类型/形态 | 返回类型 |
|---|---|---|
| `/api/open/datasource/deleteds` | `ApiDeleteDsFO` | `ResApiData<?>` |
| `/api/open/datasource/detailDs` | `DmApiDsDetailFO` | `ResApiData<ApiDataSourceVO>` |
| `/api/open/datasource/dsSettings` | `无请求体 FO` | `ResWebData<List<DmConsoleSettingsVO>>` |
| `/api/open/datasource/listDs` | `DmApiDsListFO` | `ResApiData<List<DmApiDataSourceVO>>` |
| `/api/open/datasource/listLeaf` | `DmApiDsLeafFO` | `ResWebData<List<BrowseLevelsVO>>` |
| `/api/open/datasource/listLevels` | `DmApiDsLevelsFO` | `ResWebData<List<BrowseLevelsVO>>` |
| `/api/open/datasource/querydsconfig` | `ApiListDsKvConfigsByDsIdFO` | `ResApiData<?>` |
| `/api/open/datasource/updateaccountandpassword` | `multipart: DataSourceUpdateData, securityFile?, secretFile?` | `ResApiData<?>` |
| `/api/open/datasource/updatedatasourcedesc` | `ApiUpdateDsDescFO` | `ResApiData<?>` |
| `/api/open/datasource/upsertdsconfig` | `ApiUpsertDsKvConfigFO` | `ResApiData<?>` |
| `/api/open/dbchange/ledger/list` | `DbChangeLedgerListFO` | `ResWebData<List<OpenDbChangeLedgerTicketVO>>` |
| `/api/open/dbchange/releases/cancel-with-approval` | `DbChangeReleaseCancelFO` | `ResWebData<?>` |
| `/api/open/dbchange/releases/create` | `DbChangeReleaseCreateFO` | `ResWebData<OpenDbChangeReleaseCreateVO>` |
| `/api/open/dbchange/releases/detail` | `DbChangeReleaseDetailFO` | `ResWebData<ProdReleaseDetailVO>` |
| `/api/open/dbchange/releases/resubmit` | `DbChangeReleaseResubmitFO` | `ResWebData<?>` |
| `/api/open/dbchange/releases/return` | `DbChangeReleaseReturnFO` | `ResWebData<?>` |
| `/api/open/dbchange/tickets` | `DbChangeTicketListFO` | `ResWebData<List<OpenDbChangeTicketVO>>` |
| `/api/open/dbchange/tickets/approve` | `DbChangeTicketCommandFO` | `ResWebData<?>` |
| `/api/open/dbchange/tickets/cancel` | `DbChangeTicketCommandFO` | `ResWebData<?>` |
| `/api/open/dbchange/tickets/detail` | `DbChangeTicketDetailFO` | `ResWebData<OpenDbChangeTicketDetailVO>` |
| `/api/open/dbchange/tickets/execute` | `DbChangeTicketCommandFO` | `ResWebData<?>` |
| `/api/open/dbchange/tickets/reject` | `DbChangeTicketCommandFO` | `ResWebData<?>` |
| `/api/open/dbchange/tickets/resubmit` | `DbChangeTicketResubmitFO` | `ResWebData<OpenDbChangeTicketSubmitVO>` |
| `/api/open/dbchange/tickets/return` | `DbChangeTicketCommandFO` | `ResWebData<?>` |
| `/api/open/dbchange/tickets/statements` | `DbChangeTicketStmtFO` | `ResWebData<OpenDbChangeTicketStmtVO>` |
| `/api/open/dbchange/tickets/submit` | `DbChangeTicketSubmitFO` | `ResWebData<OpenDbChangeTicketSubmitVO>` |
| `/api/open/query/syncQuery` | `DmApiDsQueryFO` | `ResWebData<DmApiQueryResultVO>` |

## 4. MCP、Webhook、回调与 WebSocket

MCP 路由 `/api/mcp/clouddm` 在控制器中声明 GET/POST，但方法使用 JSON `McpRequest` 请求体，对接宜采用 POST。支持 `initialize`、`ping`、`tools/list`、`tools/call`。工具在启动时从 `McpApiProvider` 的 `McpTool` 方法扫描，调用时转发到 Open API。MCP 入站签名与 Open API 对齐：线上携带 `AccessKeyId`、`SignatureMethod`、`SignatureNonce`、`Timestamp`、`BodyDigest` 与 `Signature`，待签集合另含服务端从真实请求推导的 `HttpMethod`/`Path`；时间戳限 ±5 分钟，nonce 窗口内重复按重放拒绝，请求体摘要绑定实际发送字节。内部转发会另按 Open API 规则签名。MCP 受租户 `dmEnableMCP` 开关约束。**当前版本 MCP 通道已临时全局关闭**：`clouddm.mcp.enabled` 默认 `false`，`/api/mcp/clouddm` 的所有方法返回 `AI_MCP_DISABLE_ERROR`；该开关不影响 `/api/open/*` 的任何接口，数据源浏览类 Open API 只按调用者数据源权限过滤。参见 [MCP 控制器](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/openapi/McpToolsController.java)和[拦截器](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/global/mcp/McpSessionManager.java)。

`POST /cicd/webhook/event` 和 `GET /cicd/webhook/trigger` 属于 CI/CD 入站，应先配置流程、仓库与触发方式；协议以 [Webhook 控制器](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cicd/DmChangeFlowWebhookController.java)为准。`/callback/auth`、`/callback/event`、`/callback/logout` 均声明 GET/POST，服务于 Provider 认证、事件和登出。钉钉审批还涉及本项目向桥接服务的出站调用，详见[钉钉对接说明](../governance/openapi-dingtalk.md)和[编排指南出站章节](../governance/openapi-orchestration.md)。

根路径另有 `/login`、`/loginMfaValid`、`/logout`、`/healthcheck` 等。查询编辑器和初始化日志使用 WebSocket，分别通过 `WebConfigurer` 与 `InitInstallLogWebSocketConfig` 注册，不属于下方 HTTP 路由表。

## 5. 对接检查点与静态限制

1. 先确定目标部署版本、模式、租户、AK 所属账号的权限及功能开关。README 中的 4.2.2 是已有产品说明，不能直接代表当前工作区接口基线。
2. 按 FO/VO 组织请求，处理签名层 HTTP 状态与业务信封；再联调数据源授权和具体变更状态。治理编排应按[编排指南](../governance/openapi-orchestration.md)区分 Internal、External/桥接及发布单流程。
3. 控制台内部 API 只作实现索引；逐接口验证权限、字段、部署模式与稳定性后才可评估特殊接入。初始化、faker、健康检查与 WebSocket 不是通用业务 Open API。
4. 本文仅静态读取代码和文档；未启动服务、执行测试或连接真实数据库、SCM、IdP、钉钉桥接。方言支持细节、权限组自动映射和外部状态回调需运行验证。工作区未提交的环境参数/建 Schema 改动不作为稳定已发布能力承诺。

## 6. HTTP 控制器路由索引

以下为当前 Java `RestController` 的 `RequestMapping` 静态提取，含初始化和常规模式；同一路径在不同模式下可能由不同控制器实现。源码位置可用于查看方法签名、FO/VO 和权限标签。本索引不覆盖 WebSocket、非控制器映射、运行时条件或插件动态注册，也不是 API 稳定性清单。

### 开放路由（26）

| 方法 | 路径 | 源码 |
|---|---|---|
| POST | /api/open/datasource/deleteds | [DataSourceApi](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/openapi/DataSourceApi.java:292) |
| POST | /api/open/datasource/detailDs | [DataSourceApi](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/openapi/DataSourceApi.java:172) |
| POST | /api/open/datasource/dsSettings | [DataSourceApi](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/openapi/DataSourceApi.java:101) |
| POST | /api/open/datasource/listDs | [DataSourceApi](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/openapi/DataSourceApi.java:126) |
| POST | /api/open/datasource/listLeaf | [DataSourceApi](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/openapi/DataSourceApi.java:262) |
| POST | /api/open/datasource/listLevels | [DataSourceApi](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/openapi/DataSourceApi.java:210) |
| POST | /api/open/datasource/querydsconfig | [DataSourceApi](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/openapi/DataSourceApi.java:329) |
| POST | /api/open/datasource/updateaccountandpassword | [DataSourceApi](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/openapi/DataSourceApi.java:316) |
| POST | /api/open/datasource/updatedatasourcedesc | [DataSourceApi](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/openapi/DataSourceApi.java:304) |
| POST | /api/open/datasource/upsertdsconfig | [DataSourceApi](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/openapi/DataSourceApi.java:341) |
| POST | /api/open/dbchange/ledger/list | [DbChangeOpenApi](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/openapi/DbChangeOpenApi.java:365) |
| POST | /api/open/dbchange/releases/create | [DbChangeOpenApi](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/openapi/DbChangeOpenApi.java:296) |
| POST | /api/open/dbchange/releases/detail | [DbChangeOpenApi](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/openapi/DbChangeOpenApi.java:111) |
| POST | /api/open/dbchange/releases/resubmit | [DbChangeOpenApi](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/openapi/DbChangeOpenApi.java:320) |
| POST | /api/open/dbchange/releases/return | [DbChangeOpenApi](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/openapi/DbChangeOpenApi.java:132) |
| POST | /api/open/dbchange/tickets | [DbChangeOpenApi](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/openapi/DbChangeOpenApi.java:71) |
| POST | /api/open/dbchange/tickets/approve | [DbChangeOpenApi](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/openapi/DbChangeOpenApi.java:152) |
| POST | /api/open/dbchange/tickets/cancel | [DbChangeOpenApi](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/openapi/DbChangeOpenApi.java:188) |
| POST | /api/open/dbchange/tickets/detail | [DbChangeOpenApi](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/openapi/DbChangeOpenApi.java:342) |
| POST | /api/open/dbchange/tickets/execute | [DbChangeOpenApi](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/openapi/DbChangeOpenApi.java:228) |
| POST | /api/open/dbchange/tickets/reject | [DbChangeOpenApi](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/openapi/DbChangeOpenApi.java:170) |
| POST | /api/open/dbchange/tickets/resubmit | [DbChangeOpenApi](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/openapi/DbChangeOpenApi.java:272) |
| POST | /api/open/dbchange/tickets/return | [DbChangeOpenApi](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/openapi/DbChangeOpenApi.java:208) |
| POST | /api/open/dbchange/tickets/statements | [DbChangeOpenApi](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/openapi/DbChangeOpenApi.java:90) |
| POST | /api/open/dbchange/tickets/submit | [DbChangeOpenApi](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/openapi/DbChangeOpenApi.java:248) |
| POST | /api/open/query/syncQuery | [QueryApi](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/openapi/QueryApi.java:71) |

### MCP路由（1）

| 方法 | 路径 | 源码 |
|---|---|---|
| POST,GET | /api/mcp/clouddm | [McpToolsController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/openapi/McpToolsController.java:111) |

### 控制台路由（347）

| 方法 | 路径 | 源码 |
|---|---|---|
| POST | /api/entry/alert/event/list | [RdpAlertEventController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpAlertEventController.java:56) |
| POST | /api/entry/alertconfig/onoffworkeralert | [AlertConfigController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/system/AlertConfigController.java:52) |
| POST | /api/entry/approval/addTemplate | [ApprovalController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/approval/ApprovalController.java:419) |
| POST | /api/entry/approval/approval | [ApprovalController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/approval/ApprovalController.java:146) |
| POST | /api/entry/approval/approvalType | [ApprovalController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/approval/ApprovalController.java:398) |
| POST | /api/entry/approval/autoExecLog | [ApprovalController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/approval/ApprovalController.java:381) |
| POST | /api/entry/approval/cancel | [ApprovalController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/approval/ApprovalController.java:156) |
| POST | /api/entry/approval/close | [ApprovalController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/approval/ApprovalController.java:166) |
| POST | /api/entry/approval/confirm | [ApprovalController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/approval/ApprovalController.java:120) |
| POST | /api/entry/approval/continueAutoExecTask | [ApprovalController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/approval/ApprovalController.java:227) |
| POST | /api/entry/approval/create | [ApprovalController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/approval/ApprovalController.java:109) |
| POST | /api/entry/approval/createDataSourceAuthApproval | [ApprovalController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/approval/ApprovalController.java:136) |
| POST | /api/entry/approval/endAutoExecJob | [ApprovalController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/approval/ApprovalController.java:257) |
| POST | /api/entry/approval/listBasic | [ApprovalController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/approval/ApprovalController.java:275) |
| POST | /api/entry/approval/listDbLevels | [ApprovalController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/approval/ApprovalController.java:297) |
| POST | /api/entry/approval/listDsInsLevels | [ApprovalController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/approval/ApprovalController.java:286) |
| POST | /api/entry/approval/listTemplates | [ApprovalController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/approval/ApprovalController.java:388) |
| POST | /api/entry/approval/previewSqlFile | [ApprovalController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/approval/ApprovalController.java:335) |
| POST | /api/entry/approval/queryApprovalBaseInfo | [ApprovalController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/approval/ApprovalController.java:314) |
| POST | /api/entry/approval/queryAutoExecJobInfo | [ApprovalController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/approval/ApprovalController.java:355) |
| POST | /api/entry/approval/queryAutoExecTaskList | [ApprovalController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/approval/ApprovalController.java:364) |
| POST | /api/entry/approval/queryAutoExecTaskSql | [ApprovalController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/approval/ApprovalController.java:373) |
| POST | /api/entry/approval/queryDataSourceAuthApprovalDetail | [ApprovalController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/approval/ApprovalController.java:345) |
| POST | /api/entry/approval/queryQueryApprovalDetail | [ApprovalController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/approval/ApprovalController.java:324) |
| POST | /api/entry/approval/refreshTemplates | [ApprovalController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/approval/ApprovalController.java:410) |
| POST | /api/entry/approval/reissueFlow | [ApprovalController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/approval/ApprovalController.java:184) |
| POST | /api/entry/approval/removeTemplate | [ApprovalController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/approval/ApprovalController.java:431) |
| POST | /api/entry/approval/retryAutoExecJob | [ApprovalController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/approval/ApprovalController.java:194) |
| POST | /api/entry/approval/skipAutoExecTask | [ApprovalController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/approval/ApprovalController.java:207) |
| POST | /api/entry/approval/stopAutoExecJob | [ApprovalController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/approval/ApprovalController.java:241) |
| POST | /api/entry/asynctask/dockTask/cancelTask | [DockTaskController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/asynctask/DockTaskController.java:77) |
| POST | /api/entry/asynctask/dockTask/listDockTask | [DockTaskController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/asynctask/DockTaskController.java:67) |
| POST | /api/entry/asynctask/dockTask/pauseTask | [DockTaskController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/asynctask/DockTaskController.java:103) |
| POST | /api/entry/asynctask/dockTask/resumeTask | [DockTaskController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/asynctask/DockTaskController.java:158) |
| POST | /api/entry/asynctask/dockTask/retryTask | [DockTaskController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/asynctask/DockTaskController.java:129) |
| GET | /api/entry/audit/detail | [RdpOpAuditController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpOpAuditController.java:106) |
| POST | /api/entry/audit/export | [RdpOpAuditController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpOpAuditController.java:113) |
| POST | /api/entry/audit/queryAll | [RdpOpAuditController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpOpAuditController.java:59) |
| POST | /api/entry/audit/queryByUser | [RdpOpAuditController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpOpAuditController.java:70) |
| POST | /api/entry/audit/queryByUserName | [RdpOpAuditController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpOpAuditController.java:80) |
| POST | /api/entry/audit/queryListCondition | [RdpOpAuditController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpOpAuditController.java:94) |
| POST | /api/entry/audit/sqlAudit/listDs | [SqlAuditController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/audit/SqlAuditController.java:76) |
| POST | /api/entry/audit/sqlAudit/operateUser | [SqlAuditController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/audit/SqlAuditController.java:87) |
| POST | /api/entry/audit/sqlAudit/queryAll | [SqlAuditController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/audit/SqlAuditController.java:65) |
| POST | /api/entry/auth/batchModifyUserAuth | [RdpResAuthController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpResAuthController.java:161) |
| POST | /api/entry/auth/fetchAuthTreeDef | [RdpResAuthController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpResAuthController.java:82) |
| POST | /api/entry/auth/listElementOfLeaf | [DmResAuthController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmResAuthController.java:109) |
| POST | /api/entry/auth/listElementsOfLevel | [DmResAuthController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmResAuthController.java:86) |
| POST | /api/entry/auth/listMyAuthOfRes | [RdpResAuthController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpResAuthController.java:180) |
| POST | /api/entry/auth/listMyAuthRes | [RdpResAuthController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpResAuthController.java:210) |
| POST | /api/entry/auth/listMyElementOfLeaf | [DmResAuthController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmResAuthController.java:237) |
| POST | /api/entry/auth/listMyElementsOfLevel | [DmResAuthController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmResAuthController.java:189) |
| POST | /api/entry/auth/listUserAuthOfRes | [RdpResAuthController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpResAuthController.java:97) |
| POST | /api/entry/auth/listUserAuthRes | [RdpResAuthController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpResAuthController.java:129) |
| POST | /api/entry/auth/listUserElementOfLeaf | [DmResAuthController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmResAuthController.java:164) |
| POST | /api/entry/auth/listUserElementsOfLevel | [DmResAuthController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmResAuthController.java:127) |
| POST | /api/entry/auth/modifyUserAuth | [RdpResAuthController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpResAuthController.java:145) |
| POST | /api/entry/browse/actions/convertDDL | [ActionController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/browse/ActionController.java:182) |
| POST | /api/entry/browse/actions/doAction | [ActionController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/browse/ActionController.java:109) |
| POST | /api/entry/browse/actions/editorDef | [ActionController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/browse/ActionController.java:131) |
| POST | /api/entry/browse/actions/genAction | [ActionController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/browse/ActionController.java:80) |
| POST | /api/entry/browse/actions/generateScript | [ActionController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/browse/ActionController.java:163) |
| POST | /api/entry/browse/actions/instanceDelete | [ActionController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/browse/ActionController.java:214) |
| POST | /api/entry/browse/actions/instanceRemark | [ActionController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/browse/ActionController.java:202) |
| POST | /api/entry/browse/actions/loadObject | [ActionController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/browse/ActionController.java:226) |
| POST | /api/entry/browse/actions/requestScript | [ActionController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/browse/ActionController.java:144) |
| POST | /api/entry/browse/detailLevels | [BrowseController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/browse/BrowseController.java:135) |
| POST | /api/entry/browse/listLeaf | [BrowseController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/browse/BrowseController.java:168) |
| POST | /api/entry/browse/listLevels | [BrowseController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/browse/BrowseController.java:88) |
| POST | /api/entry/browse/rdbObjectDetail | [BrowseController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/browse/BrowseController.java:194) |
| POST | /api/entry/cicd/change/changeApproval | [DmChangeController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cicd/DmChangeController.java:176) |
| POST | /api/entry/cicd/change/changeClose | [DmChangeController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cicd/DmChangeController.java:203) |
| POST | /api/entry/cicd/change/changeDetail | [DmChangeController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cicd/DmChangeController.java:96) |
| POST | /api/entry/cicd/change/changeList | [DmChangeController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cicd/DmChangeController.java:87) |
| POST | /api/entry/cicd/change/changeRetry | [DmChangeController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cicd/DmChangeController.java:194) |
| POST | /api/entry/cicd/change/changeSqlPreview | [DmChangeController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cicd/DmChangeController.java:166) |
| POST | /api/entry/cicd/change/retryTransfer | [DmChangeController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cicd/DmChangeController.java:158) |
| POST | /api/entry/cicd/flow/archive | [DmChangeFlowController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cicd/DmChangeFlowController.java:400) |
| POST | /api/entry/cicd/flow/batchCreate | [DmChangeFlowController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cicd/DmChangeFlowController.java:225) |
| POST | /api/entry/cicd/flow/callbackConfig | [DmChangeFlowController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cicd/DmChangeFlowController.java:391) |
| POST | /api/entry/cicd/flow/check | [DmChangeFlowController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cicd/DmChangeFlowController.java:162) |
| POST | /api/entry/cicd/flow/create | [DmChangeFlowController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cicd/DmChangeFlowController.java:215) |
| POST | /api/entry/cicd/flow/delete | [DmChangeFlowController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cicd/DmChangeFlowController.java:410) |
| POST | /api/entry/cicd/flow/detail | [DmChangeFlowController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cicd/DmChangeFlowController.java:234) |
| POST | /api/entry/cicd/flow/dsDbLevels | [DmChangeFlowController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cicd/DmChangeFlowController.java:149) |
| POST | /api/entry/cicd/flow/dsInsLevels | [DmChangeFlowController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cicd/DmChangeFlowController.java:138) |
| POST | /api/entry/cicd/flow/fetchImConfig | [DmChangeFlowController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cicd/DmChangeFlowController.java:315) |
| POST | /api/entry/cicd/flow/gitOpsCreate | [DmChangeFlowController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cicd/DmChangeFlowController.java:344) |
| POST | /api/entry/cicd/flow/gitOpsDelete | [DmChangeFlowController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cicd/DmChangeFlowController.java:354) |
| POST | /api/entry/cicd/flow/gitOpsList | [DmChangeFlowController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cicd/DmChangeFlowController.java:279) |
| POST | /api/entry/cicd/flow/gitOpsRepos | [DmChangeFlowController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cicd/DmChangeFlowController.java:128) |
| POST | /api/entry/cicd/flow/gitOpsScmList | [DmChangeFlowController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cicd/DmChangeFlowController.java:115) |
| POST | /api/entry/cicd/flow/ims | [DmChangeFlowController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cicd/DmChangeFlowController.java:187) |
| POST | /api/entry/cicd/flow/list | [DmChangeFlowController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cicd/DmChangeFlowController.java:206) |
| POST | /api/entry/cicd/flow/parentBatchConfig | [DmChangeFlowController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cicd/DmChangeFlowController.java:261) |
| POST | /api/entry/cicd/flow/parentCandidates | [DmChangeFlowController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cicd/DmChangeFlowController.java:245) |
| POST | /api/entry/cicd/flow/parentConfig | [DmChangeFlowController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cicd/DmChangeFlowController.java:253) |
| POST | /api/entry/cicd/flow/pushImConfig | [DmChangeFlowController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cicd/DmChangeFlowController.java:334) |
| POST | /api/entry/cicd/flow/recover | [DmChangeFlowController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cicd/DmChangeFlowController.java:420) |
| POST | /api/entry/cicd/flow/switch | [DmChangeFlowController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cicd/DmChangeFlowController.java:363) |
| POST | /api/entry/cicd/flow/triggerChange | [DmChangeFlowController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cicd/DmChangeFlowController.java:443) |
| POST | /api/entry/cicd/flow/triggerConfig | [DmChangeFlowController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cicd/DmChangeFlowController.java:377) |
| POST | /api/entry/cicd/flow/triggerSnapshot | [DmChangeFlowController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cicd/DmChangeFlowController.java:483) |
| POST | /api/entry/cicd/flow/update | [DmChangeFlowController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cicd/DmChangeFlowController.java:269) |
| POST | /api/entry/cicd/flow/users | [DmChangeFlowController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cicd/DmChangeFlowController.java:103) |
| POST | /api/entry/cluster/create | [ClusterController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cluster/ClusterController.java:62) |
| POST | /api/entry/cluster/delete | [ClusterController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cluster/ClusterController.java:72) |
| POST | /api/entry/cluster/listByCondition | [ClusterController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cluster/ClusterController.java:92) |
| POST | /api/entry/cluster/listWithWorkerNets | [ClusterController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cluster/ClusterController.java:101) |
| POST | /api/entry/cluster/queryById | [ClusterController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cluster/ClusterController.java:116) |
| POST | /api/entry/cluster/updateDesc | [ClusterController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cluster/ClusterController.java:82) |
| POST | /api/entry/datasource/addDs | [DmDsController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/datasource/DmDsController.java:185) |
| POST | /api/entry/datasource/checkDriverStatus | [DmDsController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/datasource/DmDsController.java:126) |
| POST | /api/entry/datasource/connectDs | [DmDsController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/datasource/DmDsController.java:200) |
| POST | /api/entry/datasource/delete | [DmDsController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/datasource/DmDsController.java:256) |
| POST | /api/entry/datasource/downloadDriver | [DmDsController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/datasource/DmDsController.java:133) |
| POST | /api/entry/datasource/fetchBindInfo | [DmDsController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/datasource/DmDsController.java:367) |
| POST | /api/entry/datasource/fetchDsConfig | [DmDsController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/datasource/DmDsController.java:143) |
| POST | /api/entry/datasource/listByCondition | [DmDsController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/datasource/DmDsController.java:214) |
| POST | /api/entry/datasource/testConnect | [DmDsController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/datasource/DmDsController.java:315) |
| POST | /api/entry/datasource/updateDs | [DmDsController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/datasource/DmDsController.java:275) |
| POST | /api/entry/datasource/updateDsDesc | [DmDsController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/datasource/DmDsController.java:299) |
| POST | /api/entry/datasource/uploadCertificate | [DmDsController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/datasource/DmDsController.java:177) |
| POST | /api/entry/dbChangeV2/availablePairs | [GovTicketV2Controller](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/GovTicketV2Controller.java:75) |
| POST | /api/entry/dbChangeV2/availableServices | [GovTicketV2Controller](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/GovTicketV2Controller.java:83) |
| POST | /api/entry/dbChangeV2/check | [GovTicketV2Controller](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/GovTicketV2Controller.java:91) |
| POST | /api/entry/dbChangeV2/groupList | [GovTicketV2Controller](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/GovTicketV2Controller.java:142) |
| POST | /api/entry/dbChangeV2/resubmit | [GovTicketV2Controller](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/GovTicketV2Controller.java:160) |
| POST | /api/entry/dbChangeV2/retryGroup | [GovTicketV2Controller](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/GovTicketV2Controller.java:129) |
| POST | /api/entry/dbChangeV2/adminRetrySubmission | [GovTicketV2Controller](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/GovTicketV2Controller.java:162) |
| POST | /api/entry/dbChangeV2/forceSkipPrecheck | [GovTicketV2Controller](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/GovTicketV2Controller.java:169) |
| POST | /api/entry/dbChangeV2/abortPrecheck | [GovTicketV2Controller](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/GovTicketV2Controller.java:177) |
| POST | /api/entry/dbChangeV2/returnTicket | [GovTicketV2Controller](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/GovTicketV2Controller.java:151) |
| POST | /api/entry/dbChangeV2/submit | [GovTicketV2Controller](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/GovTicketV2Controller.java:100) |
| POST | /api/entry/dbPair/create | [DbPairController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/DbPairController.java:77) |
| POST | /api/entry/dbPair/delete | [DbPairController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/DbPairController.java:95) |
| POST | /api/entry/dbPair/list | [DbPairController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/DbPairController.java:69) |
| POST | /api/entry/dbPair/update | [DbPairController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/DbPairController.java:86) |
| POST | /api/entry/dbService/create | [DbPairController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/DbPairController.java:114) |
| POST | /api/entry/dbService/delete | [DbPairController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/DbPairController.java:132) |
| POST | /api/entry/dbService/list | [DbPairController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/DbPairController.java:106) |
| POST | /api/entry/dbService/update | [DbPairController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/DbPairController.java:123) |
| POST | /api/entry/devops/im/add | [DmImController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/devops/DmImController.java:104) |
| POST | /api/entry/devops/im/defList | [DmImController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/devops/DmImController.java:74) |
| POST | /api/entry/devops/im/delete | [DmImController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/devops/DmImController.java:113) |
| POST | /api/entry/devops/im/list | [DmImController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/devops/DmImController.java:89) |
| POST | /api/entry/devops/im/test | [DmImController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/devops/DmImController.java:158) |
| POST | /api/entry/devops/im/update | [DmImController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/devops/DmImController.java:134) |
| POST | /api/entry/devops/scm/add | [DmScmController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/devops/DmScmController.java:105) |
| POST | /api/entry/devops/scm/defList | [DmScmController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/devops/DmScmController.java:73) |
| POST | /api/entry/devops/scm/delete | [DmScmController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/devops/DmScmController.java:114) |
| POST | /api/entry/devops/scm/list | [DmScmController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/devops/DmScmController.java:90) |
| POST | /api/entry/devops/scm/test | [DmScmController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/devops/DmScmController.java:149) |
| POST | /api/entry/devops/scm/update | [DmScmController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/devops/DmScmController.java:135) |
| POST | /api/entry/dmConsoleSettings | [DmHomeController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/system/DmHomeController.java:285) |
| POST | /api/entry/dmGlobalSettings | [InitHomeController](../../backend/clouddm-boot/boot-initialization/src/main/java/com/clougence/clouddm/init/controller/InitHomeController.java:54) |
| POST | /api/entry/dmGlobalSettings | [DmHomeController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/system/DmHomeController.java:252) |
| POST | /api/entry/dmlBatch/pause | [DmlBatchController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/dmlbatch/DmlBatchController.java:61) |
| POST | /api/entry/dmlBatch/resume | [DmlBatchController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/dmlbatch/DmlBatchController.java:70) |
| POST | /api/entry/dmlBatch/stop | [DmlBatchController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/dmlbatch/DmlBatchController.java:80) |
| POST | /api/entry/dsenv/add | [EnvController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/env/EnvController.java:96) |
| POST | /api/entry/dsenv/delete | [EnvController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/env/EnvController.java:129) |
| POST | /api/entry/dsenv/list | [EnvController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/env/EnvController.java:75) |
| POST | /api/entry/dsenv/listSpec | [EnvController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/env/EnvController.java:85) |
| POST | /api/entry/dsenv/update | [EnvController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/env/EnvController.java:115) |
| POST | /api/entry/editor/data/fetchCount | [DataEditorController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/editor/data/DataEditorController.java:84) |
| POST | /api/entry/editor/data/fetchData | [DataEditorController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/editor/data/DataEditorController.java:69) |
| POST | /api/entry/editor/data/generateDml | [DataEditorController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/editor/data/DataEditorController.java:99) |
| POST | /api/entry/editor/data/saveData | [DataEditorController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/editor/data/DataEditorController.java:122) |
| POST | /api/entry/editor/properties/getProperties | [PropertyController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/editor/property/PropertyController.java:80) |
| POST | /api/entry/editor/properties/propertiesDef | [PropertyController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/editor/property/PropertyController.java:65) |
| POST | /api/entry/editor/table/editorDef | [TableEditorController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/editor/table/TableEditorController.java:69) |
| POST | /api/entry/editor/table/fetchReferencedColumns | [TableEditorController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/editor/table/TableEditorController.java:135) |
| POST | /api/entry/editor/table/generateScript | [TableEditorController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/editor/table/TableEditorController.java:97) |
| POST | /api/entry/editor/table/initEditor | [TableEditorController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/editor/table/TableEditorController.java:82) |
| POST | /api/entry/editor/table/scriptExecute | [TableEditorController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/editor/table/TableEditorController.java:120) |
| POST | /api/entry/envparam/bindEnvParam | [DmEnvParamController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/datasource/DmEnvParamController.java:87) |
| POST | /api/entry/envparam/fetchTicketParamForSec | [DmEnvParamController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/datasource/DmEnvParamController.java:59) |
| POST | /api/entry/envparam/listEnvParamForSec | [DmEnvParamController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/datasource/DmEnvParamController.java:77) |
| POST | /api/entry/envparam/unbindEnvParam | [DmEnvParamController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/datasource/DmEnvParamController.java:97) |
| POST | /api/entry/faker/close | [FakerController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/faker/FakerController.java:159) |
| POST | /api/entry/faker/execute | [FakerController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/faker/FakerController.java:118) |
| POST | /api/entry/faker/fakerDef | [FakerController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/faker/FakerController.java:74) |
| POST | /api/entry/faker/fetchUiConfig | [FakerController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/faker/FakerController.java:170) |
| POST | /api/entry/faker/initFaker | [FakerController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/faker/FakerController.java:84) |
| POST | /api/entry/faker/pause | [FakerController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/faker/FakerController.java:137) |
| POST | /api/entry/faker/preview | [FakerController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/faker/FakerController.java:99) |
| POST | /api/entry/faker/resume | [FakerController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/faker/FakerController.java:148) |
| POST | /api/entry/faker/tailLog | [FakerController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/faker/FakerController.java:127) |
| POST | /api/entry/ghost/close | [GhostController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/ghost/GhostController.java:142) |
| POST | /api/entry/ghost/execute | [GhostController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/ghost/GhostController.java:84) |
| POST | /api/entry/ghost/oldTable/drop | [GhostController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/ghost/GhostController.java:152) |
| POST | /api/entry/ghost/pause | [GhostController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/ghost/GhostController.java:111) |
| POST | /api/entry/ghost/precheck | [GhostController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/ghost/GhostController.java:76) |
| POST | /api/entry/ghost/resume | [GhostController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/ghost/GhostController.java:121) |
| POST | /api/entry/ghost/stop | [GhostController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/ghost/GhostController.java:131) |
| POST | /api/entry/ghost/tailLog | [GhostController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/ghost/GhostController.java:95) |
| POST | /api/entry/ghost/tailStatus | [GhostController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/ghost/GhostController.java:103) |
| POST | /api/entry/ghost/tasks | [GhostController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/ghost/GhostController.java:163) |
| POST | /api/entry/govPatrol/runDetail | [GovSchemaPatrolController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/GovSchemaPatrolController.java:70) |
| POST | /api/entry/govPatrol/runNow | [GovSchemaPatrolController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/GovSchemaPatrolController.java:77) |
| POST | /api/entry/govPatrol/runs | [GovSchemaPatrolController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/GovSchemaPatrolController.java:63) |
| POST | /api/entry/govPatrol/stop | [GovSchemaPatrolController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/GovSchemaPatrolController.java:94) |
| POST | /api/entry/govledger/detail | [GovLedgerController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/GovLedgerController.java:61) |
| POST | /api/entry/govledger/list | [GovLedgerController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/GovLedgerController.java:53) |
| POST | /api/entry/govrelease/cancel | [GovReleaseController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/GovReleaseController.java:151) |
| POST | /api/entry/govrelease/create | [GovReleaseController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/GovReleaseController.java:86) |
| POST | /api/entry/govrelease/detail | [GovReleaseController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/GovReleaseController.java:106) |
| POST | /api/entry/govrelease/list | [GovReleaseController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/GovReleaseController.java:95) |
| POST | /api/entry/govrelease/overrideGrant | [GovReleaseController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/GovReleaseController.java:168) |
| POST | /api/entry/govrelease/overrideList | [GovReleaseController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/GovReleaseController.java:183) |
| POST | /api/entry/govrelease/overrideRevoke | [GovReleaseController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/GovReleaseController.java:191) |
| POST | /api/entry/govrelease/resubmit | [GovReleaseController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/GovReleaseController.java:141) |
| POST | /api/entry/govrelease/retryStmt | [GovReleaseController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/GovReleaseController.java:114) |
| POST | /api/entry/govrelease/return | [GovReleaseController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/GovReleaseController.java:132) |
| POST | /api/entry/govrelease/returnStmt | [GovReleaseController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/GovReleaseController.java:123) |
| POST | /api/entry/govrelease/routeOverrideGrant | [GovReleaseController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/GovReleaseController.java:217) |
| POST | /api/entry/govrelease/routeOverrideList | [GovReleaseController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/GovReleaseController.java:232) |
| POST | /api/entry/init/applyConfig | [InitController](../../backend/clouddm-boot/boot-initialization/src/main/java/com/clougence/clouddm/init/controller/InitController.java:83) |
| POST | /api/entry/init/defaultConfig | [InitController](../../backend/clouddm-boot/boot-initialization/src/main/java/com/clougence/clouddm/init/controller/InitController.java:56) |
| POST | /api/entry/init/previewScripts | [InitController](../../backend/clouddm-boot/boot-initialization/src/main/java/com/clougence/clouddm/init/controller/InitController.java:76) |
| POST | /api/entry/init/testDb | [InitController](../../backend/clouddm-boot/boot-initialization/src/main/java/com/clougence/clouddm/init/controller/InitController.java:66) |
| POST | /api/entry/lockAnalysis/listInstances | [LockAnalysisController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/lockanalysis/LockAnalysisController.java:59) |
| POST | /api/entry/lockAnalysis/overview | [LockAnalysisController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/lockanalysis/LockAnalysisController.java:67) |
| POST | /api/entry/mfa/closeInvalidMfaSettings | [DmUserMfaController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmUserMfaController.java:90) |
| POST | /api/entry/mfa/closeMfaSettings | [DmUserMfaController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmUserMfaController.java:82) |
| POST | /api/entry/mfa/confirmInitMfaSetting | [DmUserMfaController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmUserMfaController.java:59) |
| POST | /api/entry/mfa/confirmResetMfaSetting | [DmUserMfaController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmUserMfaController.java:74) |
| POST | /api/entry/mfa/ctrl_initMfaSetting | [DmUserMfaController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmUserMfaController.java:46) |
| POST | /api/entry/mfa/initMfaSetting | [DmUserMfaController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmUserMfaController.java:52) |
| POST | /api/entry/mfa/resetMfaSetting | [DmUserMfaController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmUserMfaController.java:67) |
| POST | /api/entry/opsDefaults/get | [OpsDefaultsController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/ops/OpsDefaultsController.java:40) |
| POST | /api/entry/opsDefaults/save | [OpsDefaultsController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/ops/OpsDefaultsController.java:46) |
| POST | /api/entry/permGroup/create | [PermissionGroupController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/PermissionGroupController.java:76) |
| POST | /api/entry/permGroup/delete | [PermissionGroupController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/PermissionGroupController.java:98) |
| POST | /api/entry/permGroup/deptDictList | [PermissionGroupController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/PermissionGroupController.java:190) |
| POST | /api/entry/permGroup/detail | [PermissionGroupController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/PermissionGroupController.java:109) |
| POST | /api/entry/permGroup/list | [PermissionGroupController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/PermissionGroupController.java:68) |
| POST | /api/entry/permGroup/memberAdd | [PermissionGroupController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/PermissionGroupController.java:129) |
| POST | /api/entry/permGroup/memberList | [PermissionGroupController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/PermissionGroupController.java:151) |
| POST | /api/entry/permGroup/memberRemove | [PermissionGroupController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/PermissionGroupController.java:140) |
| POST | /api/entry/permGroup/resourceGrant | [PermissionGroupController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/PermissionGroupController.java:159) |
| POST | /api/entry/permGroup/resourceList | [PermissionGroupController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/PermissionGroupController.java:181) |
| POST | /api/entry/permGroup/resourceRevoke | [PermissionGroupController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/PermissionGroupController.java:170) |
| POST | /api/entry/permGroup/update | [PermissionGroupController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/PermissionGroupController.java:87) |
| POST | /api/entry/permGroup/updateStatus | [PermissionGroupController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/PermissionGroupController.java:117) |
| POST | /api/entry/query/closeResultWindow | [QueryEditorController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/editor/query/QueryEditorController.java:274) |
| POST | /api/entry/query/closeSession | [QueryEditorController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/editor/query/QueryEditorController.java:131) |
| POST | /api/entry/query/createSession | [QueryEditorController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/editor/query/QueryEditorController.java:117) |
| POST | /api/entry/query/downloadResult | [QueryEditorController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/editor/query/QueryEditorController.java:318) |
| POST | /api/entry/query/exportResult | [QueryEditorController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/editor/query/QueryEditorController.java:292) |
| POST | /api/entry/query/fetchDsStatusConf | [QueryEditorController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/editor/query/QueryEditorController.java:141) |
| POST | /api/entry/query/fetchResultData | [QueryEditorController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/editor/query/QueryEditorController.java:403) |
| POST | /api/entry/query/fetchResultPage | [QueryEditorController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/editor/query/QueryEditorController.java:385) |
| GET | /api/entry/resource/fetch | [ResourceController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/resource/ResourceController.java:66) |
| POST | /api/entry/resource/sqlfile/preview | [ResourceController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/resource/ResourceController.java:155) |
| POST | /api/entry/resource/sqlfile/upload | [ResourceController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/resource/ResourceController.java:147) |
| POST | /api/entry/role/createRole | [RdpRoleController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpRoleController.java:116) |
| POST | /api/entry/role/deleteRole | [RdpRoleController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpRoleController.java:130) |
| POST | /api/entry/role/fetchRole | [RdpRoleController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpRoleController.java:101) |
| POST | /api/entry/role/listRole | [RdpRoleController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpRoleController.java:86) |
| POST | /api/entry/role/listRoleAuthLabelTree | [RdpRoleController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpRoleController.java:76) |
| POST | /api/entry/role/updateRole | [RdpRoleController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpRoleController.java:144) |
| POST | /api/entry/security/range/listColumn | [DmSecRangeController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmSecRangeController.java:281) |
| POST | /api/entry/security/range/listEnv | [DmSecRangeController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmSecRangeController.java:168) |
| POST | /api/entry/security/range/listIns | [DmSecRangeController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmSecRangeController.java:181) |
| POST | /api/entry/security/range/listLeaf | [DmSecRangeController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmSecRangeController.java:254) |
| POST | /api/entry/security/range/listLevels | [DmSecRangeController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmSecRangeController.java:223) |
| POST | /api/entry/security/range/specDeleteRange | [DmSecRangeController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmSecRangeController.java:140) |
| POST | /api/entry/security/range/specFetchRange | [DmSecRangeController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmSecRangeController.java:92) |
| POST | /api/entry/security/range/specSaveRange | [DmSecRangeController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmSecRangeController.java:112) |
| POST | /api/entry/security/rules/ruleDelete | [DmSecRulesController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmSecRulesController.java:363) |
| POST | /api/entry/security/rules/ruleDetail | [DmSecRulesController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmSecRulesController.java:300) |
| POST | /api/entry/security/rules/ruleExtract | [DmSecRulesController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmSecRulesController.java:402) |
| POST | /api/entry/security/rules/ruleFormat | [DmSecRulesController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmSecRulesController.java:409) |
| POST | /api/entry/security/rules/ruleList | [DmSecRulesController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmSecRulesController.java:286) |
| POST | /api/entry/security/rules/ruleSave | [DmSecRulesController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmSecRulesController.java:314) |
| POST | /api/entry/security/rules/ruleVerify | [DmSecRulesController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmSecRulesController.java:442) |
| POST | /api/entry/security/rules/specConfig | [DmSecRulesController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmSecRulesController.java:152) |
| POST | /api/entry/security/rules/specCreate | [DmSecRulesController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmSecRulesController.java:210) |
| POST | /api/entry/security/rules/specDelete | [DmSecRulesController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmSecRulesController.java:182) |
| POST | /api/entry/security/rules/specDeleteRule | [DmSecRulesController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmSecRulesController.java:258) |
| POST | /api/entry/security/rules/specDetail | [DmSecRulesController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmSecRulesController.java:86) |
| POST | /api/entry/security/rules/specList | [DmSecRulesController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmSecRulesController.java:75) |
| POST | /api/entry/security/rules/specRuleDetail | [DmSecRulesController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmSecRulesController.java:114) |
| POST | /api/entry/security/rules/specSaveRule | [DmSecRulesController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmSecRulesController.java:219) |
| POST | /api/entry/security/rules/specSaveRules | [DmSecRulesController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmSecRulesController.java:250) |
| POST | /api/entry/security/rules/specUpdateInfo | [DmSecRulesController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmSecRulesController.java:138) |
| POST | /api/entry/security/support/ruleSettingDef | [DmSecSupportController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmSecSupportController.java:46) |
| POST | /api/entry/session/kill | [SessionManageController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/session/SessionManageController.java:84) |
| POST | /api/entry/session/list | [SessionManageController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/session/SessionManageController.java:76) |
| POST | /api/entry/session/listInstances | [SessionManageController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/session/SessionManageController.java:68) |
| POST | /api/entry/slowSql/listInstances | [SlowSqlController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/slowsql/SlowSqlController.java:37) |
| POST | /api/entry/slowSql/listTopSqls | [SlowSqlController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/slowsql/SlowSqlController.java:43) |
| POST | /api/entry/slowSql/sqlAdvice | [SlowSqlController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/slowsql/SlowSqlController.java:49) |
| POST | /api/entry/space/databases | [SpaceController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/space/SpaceController.java:70) |
| POST | /api/entry/space/listInstances | [SpaceController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/space/SpaceController.java:62) |
| POST | /api/entry/space/tables | [SpaceController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/space/SpaceController.java:78) |
| POST | /api/entry/sshConfig/create | [SshConfigController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/datasource/SshConfigController.java:72) |
| POST | /api/entry/sshConfig/delete | [SshConfigController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/datasource/SshConfigController.java:101) |
| POST | /api/entry/sshConfig/detail | [SshConfigController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/datasource/SshConfigController.java:66) |
| POST | /api/entry/sshConfig/list | [SshConfigController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/datasource/SshConfigController.java:60) |
| POST | /api/entry/sshConfig/probeKnownHosts | [SshConfigController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/datasource/SshConfigController.java:125) |
| POST | /api/entry/sshConfig/testConnection | [SshConfigController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/datasource/SshConfigController.java:109) |
| POST | /api/entry/sshConfig/update | [SshConfigController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/datasource/SshConfigController.java:86) |
| POST | /api/entry/user/checkProfileDuplicate | [RdpUserController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpUserController.java:411) |
| POST | /api/entry/user/config/getCurrUserConfigs | [RdpUserConfigController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpUserConfigController.java:68) |
| POST | /api/entry/user/config/getUserSpecifiedConfs | [RdpUserConfigController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpUserConfigController.java:76) |
| POST | /api/entry/user/config/upsertUserConfigs | [RdpUserConfigController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpUserConfigController.java:92) |
| POST | /api/entry/user/getPrimaryAccountPwdPolicy | [RdpUserController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpUserController.java:192) |
| POST | /api/entry/user/getSubAccountPwdPolicy | [RdpUserController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpUserController.java:199) |
| POST | /api/entry/user/listMyAuth | [RdpUserController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpUserController.java:181) |
| POST | /api/entry/user/listMyAuthCategoryForMenu | [RdpUserController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpUserController.java:208) |
| POST | /api/entry/user/listRules | [RdpUserController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpUserController.java:264) |
| POST | /api/entry/user/manager/addSubAccount | [RdpUserManagerController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpUserManagerController.java:144) |
| POST | /api/entry/user/manager/checkSubAccountDuplicate | [RdpUserManagerController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpUserManagerController.java:186) |
| POST | /api/entry/user/manager/ctrlAddSubAccount | [RdpUserManagerController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpUserManagerController.java:138) |
| POST | /api/entry/user/manager/deleteSubAccount | [RdpUserManagerController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpUserManagerController.java:199) |
| POST | /api/entry/user/manager/listSubAccounts | [RdpUserManagerController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpUserManagerController.java:130) |
| POST | /api/entry/user/manager/resetPasswd | [RdpUserManagerController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpUserManagerController.java:88) |
| POST | /api/entry/user/manager/updateAccountAbility | [RdpUserManagerController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpUserManagerController.java:260) |
| POST | /api/entry/user/manager/updateSubAccount | [RdpUserManagerController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpUserManagerController.java:165) |
| POST | /api/entry/user/manager/updateUserRole | [RdpUserManagerController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpUserManagerController.java:232) |
| POST | /api/entry/user/opPasswdVerify | [RdpUserController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpUserController.java:541) |
| POST | /api/entry/user/queryLoginUser | [RdpUserController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpUserController.java:119) |
| POST | /api/entry/user/queryUserAkSk | [RdpUserController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpUserController.java:507) |
| POST | /api/entry/user/resetOpPasswd | [RdpUserController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpUserController.java:273) |
| POST | /api/entry/user/resetPwdWithOriginPwd | [RdpUserController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpUserController.java:294) |
| POST | /api/entry/user/resetSubAccountPwd | [RdpUserController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpUserController.java:316) |
| POST | /api/entry/user/resetUserAkSk | [RdpUserController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpUserController.java:523) |
| POST | /api/entry/user/resourceSummary | [RdpUserController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpUserController.java:219) |
| POST | /api/entry/user/updateUserEmail | [RdpUserController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpUserController.java:366) |
| POST | /api/entry/user/updateUserEmailWithPwd | [RdpUserController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpUserController.java:482) |
| POST | /api/entry/user/updateUserName | [RdpUserController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpUserController.java:394) |
| POST | /api/entry/user/updateUserPhone | [RdpUserController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpUserController.java:342) |
| POST | /api/entry/user/updateUserPhoneWithPwd | [RdpUserController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpUserController.java:457) |
| POST | /api/entry/user/waterMark | [RdpUserController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpUserController.java:239) |
| POST | /api/entry/verify/sendCode | [RdpVerifyController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpVerifyController.java:44) |
| POST | /api/entry/verify/sendCodeByAccount | [RdpVerifyController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpVerifyController.java:56) |
| POST | /api/entry/verify/sendCodeInLoginState | [RdpVerifyController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpVerifyController.java:50) |
| POST | /api/entry/version/check | [VersionPromptController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/system/VersionPromptController.java:44) |
| POST | /api/entry/version/detail | [VersionPromptController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/system/VersionPromptController.java:51) |
| POST | /api/entry/version/ignore | [VersionPromptController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/system/VersionPromptController.java:58) |
| POST | /api/entry/worker/clientCoreConfig | [WorkerController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cluster/WorkerController.java:148) |
| POST | /api/entry/worker/createInitialWorker | [WorkerController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cluster/WorkerController.java:98) |
| POST | /api/entry/worker/deleteWorker | [WorkerController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cluster/WorkerController.java:108) |
| POST | /api/entry/worker/downloadClientUrl | [WorkerController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cluster/WorkerController.java:138) |
| POST | /api/entry/worker/listWorkers | [WorkerController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cluster/WorkerController.java:66) |
| POST | /api/entry/worker/queryWorkerById | [WorkerController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cluster/WorkerController.java:87) |
| POST | /api/entry/worker/updateWorkerDesc | [WorkerController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cluster/WorkerController.java:77) |
| POST | /api/entry/worker/waitToOffline | [WorkerController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cluster/WorkerController.java:118) |
| POST | /api/entry/worker/waitToOnline | [WorkerController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cluster/WorkerController.java:128) |

### 其他路由（14）

| 方法 | 路径 | 源码 |
|---|---|---|
| POST,GET | /callback/auth | [CallbackController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/system/CallbackController.java:137) |
| POST,GET | /callback/event | [CallbackController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/system/CallbackController.java:97) |
| POST,GET | /callback/logout | [CallbackController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/system/CallbackController.java:385) |
| POST | /checkSupplement | [DmHomeController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/system/DmHomeController.java:191) |
| POST | /cicd/webhook/event | [DmChangeFlowWebhookController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cicd/DmChangeFlowWebhookController.java:76) |
| GET | /cicd/webhook/trigger | [DmChangeFlowWebhookController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/cicd/DmChangeFlowWebhookController.java:194) |
| GET | /favicon.ico | [InitFaviconController](../../backend/clouddm-boot/boot-initialization/src/main/java/com/clougence/clouddm/init/controller/InitFaviconController.java:48) |
| GET | /favicon.ico | [FaviconController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/resource/FaviconController.java:50) |
| POST | /globalSettings | [DmHomeController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/system/DmHomeController.java:271) |
| 未限定 | /healthcheck | [DmHomeController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/system/DmHomeController.java:115) |
| POST | /login | [DmHomeController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/system/DmHomeController.java:121) |
| POST | /loginMfaValid | [DmHomeController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/system/DmHomeController.java:128) |
| GET,POST | /logout | [DmHomeController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/system/DmHomeController.java:161) |
| POST | /requestJumpUrl | [DmHomeController](../../backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/system/DmHomeController.java:203) |


## MySQL 治理执行单位（2026-11-05）

新模型的事务、逐句结果、成功前缀保护、后缀修订、UNKNOWN 核实及 PRE/PROD 隔离以[执行单位契约](../governance/sql-execution-unit-implementation.md)为准。生产 DML 不默认整单包事务。Open API 新增 execution/verify 和 execution/recover；发布单增加独立 executionUnitProgress，原 executeStatus 口径保持不变。


### 提交受理与后台检查

工单提交、退回修改后重提均先返回真实 ticketId，进入 PRECHECK_PENDING。后台预检和风险评估通过后才进入原 PRE/台账/自动 RELEASE 链。PRECHECK_FAILED 可在详情修改 SQL 或调用 tickets/retryChecks 重试原受理内容。成功前缀仍锁定；多库失败需全部修订通过才推进。提交可带最长 64 字符 submissionKey，相同申请人同键同内容返回原工单。

发布单创建/重提同步完成来源资格、归属、占用和快照冻结，钉钉桥接 HTTP 后台处理；失败保留原发布单，不能通过重复建单重试。审批/执行分离不变。接口完整字段与错误见 [Open API 参考](openapi-reference.cn.md#4111-重试后台检查--post-apiopendbchangeticketsretrychecks)。
