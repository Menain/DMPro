# CloudDM 对外 API 接口文档(Open API Reference)

> 本文档按当前控制器列出 35 个 `/api/open/*` 路径（36 个路由，`ledger/list` 同时支持 GET/POST），涵盖治理编排（24 个路径 / 25 个路由）、数据查询（1 个）和数据源管理（10 个）。接口是否可调用还取决于目标部署配置及账号权限。
> 每个接口均给出:调用方式、请求字段、请求/响应示例、错误语义。
>
> 配套文档:
> - [治理编排对接指南](../governance/openapi-orchestration.md) — 编排时序、幂等与守卫语义、External 通道建模(本文 dbchange 组的深度背景);
> - [钉钉审批对接说明](../governance/openapi-dingtalk.md) — 钉钉自建审批场景的读接口用法。

---

## 目录

1. [总体说明](#1-总体说明)
2. [认证与签名(必读)](#2-认证与签名必读)
3. [响应信封与错误码](#3-响应信封与错误码)
4. [治理编排接口 `/api/open/dbchange/*`(24 个路径 / 25 个路由)](#4-治理编排接口-apiopendbchange24-个路径--25-个路由)
5. [数据查询接口 `/api/open/query/*`(1 个)](#5-数据查询接口-apiopenquery1-个)
6. [数据源接口 `/api/open/datasource/*`(10 个)](#6-数据源接口-apiopendatasource10-个)
7. [MCP 通道(简述)](#7-mcp-通道简述)
8. [附录:状态与枚举取值](#8-附录状态与枚举取值)

---

## 1. 总体说明

### 1.1 Base URL

```
https://<your-host>/api/open
```

开放接口通常为 **POST**，请求体为 JSON(`Content-Type: application/json`)；`datasource/updateaccountandpassword` 使用 multipart/form-data（见 §6.8）。台账 `/dbchange/ledger/list` 另支持 GET 查询参数，以及独立的钉钉连接器 HMAC-SHA256 认证与 keyList/valueList 响应，见 §4.15 和[连接器对接说明](../integration/dingtalk-ledger-connector.md)。

**请求体上限**：`/api/open/*` 与 `/api/mcp/*` 的请求体在过滤器层统一限制为 **10 MB**（`CachedBodyHttpServletRequest.MAX_BODY_BYTES`）。超过时在认证前直接返回 **HTTP 413**，响应体为 `{}`；chunked 请求在读取过程中超限同样返回 413。若前面还有 nginx 或网关，其 `client_max_body_size` 必须不小于该值（例如 `64m`），否则会先被代理拒绝。注意 `syncQuery` 的 `queryString` 另有 2 MB 字符的业务限制，见 §5.1。

### 1.2 接口分组

| 分组 | 前缀 | 数量 | 用途 | 是否需要开启 MCP 配置 |
|---|---|---|---|---|
| 治理编排 | `/api/open/dbchange` | 24 个路径 / 25 个路由 | 变更工单/生产发布单全生命周期(查询、代提交、审批命令、执行、退回、重提) | 否 |
| 数据查询 | `/api/open/query` | 1 | 同步执行 SQL 查询/查询计划 | 否 |
| 数据源 | `/api/open/datasource` | 10 | 数据源元数据浏览、查询配置、账号密码维护、数据源删除 | 浏览类 5 个需要(见 §6 说明);管理类 5 个不需要 |

### 1.3 账号与租户模型

- 每个平台账号(主账号或子账号)可持有独立的 **AccessKeyId / SecretKey**(AK/SK),在平台**用户中心**生成与查看;
- 服务端由 AK 解析出账号,并推导其所属租户(主账号 puid):**所有接口天然租户隔离**,跨租户访问统一返回 not-found / 空数据,不泄露存在性;
- 以哪个账号的 AK 调用,数据权限就以哪个账号为准(如工单 owner 校验、数据源授权过滤);
- `dbchange` 命令类接口面向**服务账号**(External 编排通道),审计事件的 operator 记录为 AK 所属账号的 uid。

---

## 2. 认证与签名(必读)

> **版本提示**:自 2026-09 起 `/api/open/*` 采用 **7 参数签名(硬切)**:6 个线上公共参数之外,待签名集合还包含服务端从真实请求推导的 `HttpMethod` 与 `Path`。旧 3 参数签名(缺 `Timestamp`/`BodyDigest`)、或未签方法与路径的签名一律被拒绝,无兼容分支。

### 2.1 六个公共参数

每次请求必须携带以下 6 个公共参数,**query string 与 header 两种方式均可**(query 优先,任一为空时整体改从 header 读取):

| 参数 | 类型 | 说明 |
|---|---|---|
| `AccessKeyId` | string | 账号的 Access Key ID |
| `Signature` | string | 签名结果(HMAC-SHA1 → Base64),见 §2.2 |
| `SignatureMethod` | string | 固定填 `HmacSHA1` |
| `SignatureNonce` | string | 随机串(建议 UUID),每次请求唯一 |
| `Timestamp` | string | 请求时刻的 **epoch 毫秒**(UTC)。与服务端时钟偏差超过 **±5 分钟**拒绝 |
| `BodyDigest` | string | 请求体原始字节的 **SHA-256 十六进制摘要(小写)**;空 body 用空串的 SHA-256 |

空 body 的固定摘要值:

```
e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855
```

### 2.2 签名算法

**第 1 步:计算 BodyDigest**

```
BodyDigest = lowercase_hex( SHA-256( 原始请求体字节 ) )
```

注意:必须对**实际发送的字节**计算(序列化后的最终 JSON 文本,UTF-8 编码;multipart 请求为整个 multipart body 字节)。

**第 2 步:构造待签名字符串**

取以下 **7 个参数**(不含 `Signature` 本身):线上 5 个公共参数 `AccessKeyId`、`SignatureMethod`、`SignatureNonce`、`Timestamp`、`BodyDigest`,加上 **`HttpMethod`**(实际请求方法,如 `POST`)与 **`Path`**(服务端收到的请求路径,不含 query,如 `/api/open/dbchange/tickets`)——后两者不随请求发送,由客户端按实际发出的方法和路径参与签名,服务端从收到的请求重新推导,签名不能换路径或方法重放。按参数名**字典序**排序,对每个 key 和 value 分别做 percent-encoding(规则:`URLEncoder.encode(v, "UTF-8")` 后将 `+` 替换为 `%20`、`*` 替换为 `%2A`、`%7E` 还原为 `~`),再用 `&` 连接:

```
AccessKeyId=<AK>&BodyDigest=<digest>&HttpMethod=POST&Path=%2Fapi%2Fopen%2Fdbchange%2Ftickets&SignatureMethod=HmacSHA1&SignatureNonce=<nonce>&Timestamp=<epoch-millis>
```

将上面拼好的字符串**整体再做一次同样的 percent-encoding**,得到最终待签名字符串 `stringToSign`。

**第 3 步:计算签名**

```
Signature = Base64( HMAC-SHA1( stringToSign, SecretKey ) )
```

**第 4 步:发送请求**

将 6 个公共参数放入 query string(或 header),body 保持与第 1 步计算摘要时**完全一致**的字节。

### 2.3 完整调用示例(Java)

```java
String ak = "<your-access-key-id>";
String sk = "<your-secret-key>";
String body = "{\"ticketId\":100}";

String nonce  = UUID.randomUUID().toString();
String ts     = String.valueOf(System.currentTimeMillis());
String digest = sha256Hex(body.getBytes(StandardCharsets.UTF_8));   // 小写 hex

String path = "/api/open/dbchange/tickets/approve";
Map<String,String> params = new TreeMap<>();
params.put("AccessKeyId", ak);
params.put("SignatureMethod", "HmacSHA1");
params.put("SignatureNonce", nonce);
params.put("Timestamp", ts);
params.put("BodyDigest", digest);

// HttpMethod/Path 只参与签名,不放入 query
Map<String,String> signed = new TreeMap<>(params);
signed.put("HttpMethod", "POST");
signed.put("Path", path);

// 排序 + 逐项 percentEncode + & 连接 + 整体 percentEncode
String sorted = signed.entrySet().stream()
    .map(e -> pct(e.getKey()) + "=" + pct(e.getValue()))
    .collect(Collectors.joining("&"));
String stringToSign = pct(sorted);

String signature = base64(hmacSha1(stringToSign.getBytes(UTF_8), sk.getBytes(UTF_8)));

String url = "https://<your-host>" + path
    + "?AccessKeyId=" + enc(ak)
    + "&SignatureMethod=HmacSHA1"
    + "&SignatureNonce=" + enc(nonce)
    + "&Timestamp=" + ts
    + "&BodyDigest=" + digest
    + "&Signature=" + enc(signature);

// POST url, Content-Type: application/json, body 原样发送
```

其中 `pct(s)` = `URLEncoder.encode(s,"UTF-8").replace("+","%20").replace("*","%2A").replace("%7E","~")`。

### 2.4 完整调用示例(Python)

```python
import base64, hashlib, hmac, json, time, uuid
from urllib.parse import quote
import requests

AK, SK = "<your-access-key-id>", "<your-secret-key>"
HOST = "https://<your-host>"

def pct(s: str) -> str:
    return quote(s, safe="").replace("%7E", "~")   # quote 默认不产生 + 和 *

def call(path: str, payload: dict) -> dict:
    body = json.dumps(payload, ensure_ascii=False, separators=(",", ":"))
    body_bytes = body.encode("utf-8")
    params = {
        "AccessKeyId": AK,
        "SignatureMethod": "HmacSHA1",
        "SignatureNonce": str(uuid.uuid4()),
        "Timestamp": str(int(time.time() * 1000)),
        "BodyDigest": hashlib.sha256(body_bytes).hexdigest(),
    }
    signed = {
        **params,
        "HttpMethod": "POST",
        "Path": path,
    }
    sorted_qs = "&".join(f"{pct(k)}={pct(v)}" for k, v in sorted(signed.items()))
    string_to_sign = pct(sorted_qs)
    params["Signature"] = base64.b64encode(
        hmac.new(SK.encode(), string_to_sign.encode(), hashlib.sha1).digest()
    ).decode()
    resp = requests.post(
        f"{HOST}{path}", params=params, data=body_bytes,
        headers={"Content-Type": "application/json"},
    )
    resp.raise_for_status()
    return resp.json()

print(call("/api/open/dbchange/tickets/detail", {"ticketId": 100}))
```

> **重要**:签名摘要基于哪份字节,就必须发送哪份字节。JSON 的空格、键序、unicode 转义差异都会导致 `BodyDigest` 不匹配(497)。

### 2.5 认证错误码(签名层)

签名校验失败时,**HTTP 状态码**即为错误码,body 为空对象 `{}`:

| HTTP Status | 含义 | 触发条件 |
|---|---|---|
| 499 | 公共参数缺失 | 6 参数任一为空(含旧 3 参数签名) |
| 498 | 用户不存在 | `AccessKeyId` 未匹配到任何账号 |
| 497 | 签名错误 | 签名不符(含 `HttpMethod`/`Path` 与签名不一致) / `Timestamp` 偏移超 5 分钟 / `BodyDigest` 与实际 body 不符 / `SignatureNonce` 5 分钟内重复(重放) |

排查建议:
- 497 优先核对 `BodyDigest` 是否对"实际发送字节"计算、待签名字符串是否做了**两次** percent-encoding(逐项一次 + 整体一次)、SK 是否正确;
- 499 检查是否 6 个参数**全部**携带(query 与 header 不要混用一半);
- 服务器时间与客户端时钟需 NTP 同步(窗口 ±5 分钟)。

---

## 3. 响应信封与错误码

### 3.1 成功/业务失败的信封

通过签名校验后,HTTP 状态码恒为 **200**,结果由信封中的 `code` 表达:

**ResWebData**(dbchange 除 `ledger/preview` 外的接口、query、datasource 浏览类):

```json
{
  "code": "1",
  "msg": "request success",
  "data": { },
  "permission": true,
  "requestId": null
}
```

**ResApiData**(datasource 的 listDs/detailDs 与管理类接口):

```json
{
  "code": "1",
  "msg": "request success",
  "data": { },
  "requestId": "019937ab-…(时间有序 UUID,用于服务端日志对账)"
}
```

| 字段 | 说明 |
|---|---|
| `code` | `"1"` = 成功;业务失败通常为 `"1001"`(通用业务错误)、`"10001"`(系统异常)、`"10301"`(无权限/跨租户)、`"10302"`(数据不存在);Bean Validation 失败为 `"0"`;部分入口显式指定其他 code |
| `msg` | 成功时固定为 `request success`;失败时为错误文案,参数校验失败时为 JSON 数组字符串(如 `["ticketId is required"]`) |
| `data` | 业务数据,失败时为 null;各接口的 data 结构见对应章节 |
| `requestId` | 服务端生成的请求追踪 ID(大多数 ResApiData 成功响应返回;listDs 无权限空列表等少数路径不返回;排障时提供给平台方) |

> 异常处理器统一返回 `ResWebData`,因此 `ResApiData` 接口报错时响应体会包含 `permission` 字段且可能不含 `requestId`。`ledger/preview` 始终返回裸对象(无信封);`ledger/list` 的钉钉连接器 HMAC 模式返回裸 `{keyList,valueList}`。

### 3.2 业务错误示例

```json
{
  "code": "1001",
  "msg": "当前工单状态不满足该操作(工单 100,当前状态 WAIT_CONFIRM,命令 approve)",
  "data": null
}
```

### 3.3 治理接口常见业务错误键

| 错误键(msg 为其 i18n 文案) | 场景 |
|---|---|
| `GOV_OPEN_COMMAND_INVALID_STATUS` | 命令前置状态不满足(携带工单 ID、当前状态、命令名) |
| `GOV_OPEN_COMMAND_CHANNEL_MISMATCH` | 对非 External 通道工单下发命令 |
| `GOV_RELEASE_RETURN_INVALID_STATUS` | 发布单退回的前置状态不满足 |
| `AI_MCP_DISABLE_ERROR` | 平台未开启 MCP/开放浏览功能(datasource 浏览类接口) |

### 3.4 参数校验错误

请求体字段缺失/非法(`@NotNull`/`@NotBlank`/`@NotEmpty` 校验失败)时返回 `code="0"`,`msg` 为 JSON 数组字符串,例如 `["ticketId is required"]`。注意并非所有 FO 都声明了 Bean Validation 注解:`syncQuery` 的 `queryString`、`listLevels` 的 `levels`、`listLeaf` 的 `levels` 等字段缺失时不会走此分支,而是返回 `code="10001"` 的通用错误或按空层级处理,调用方应自行保证传参完整。

---

## 4. 治理编排接口 `/api/open/dbchange/*`(24 个路径 / 25 个路由)

> 面向外部编排引擎(自建审批流)的工单全生命周期接口。编排时序、幂等/守卫语义详见[治理编排对接指南](../governance/openapi-orchestration.md);本章为逐接口字段级参考。
>
> **通道约束**:强制 **External 审批通道**的命令为 `tickets/approve`、`tickets/reject`、`tickets/cancel`、`tickets/execute`、`releases/execute`(对 Internal/钉钉通道工单下发时返回 `GOV_OPEN_COMMAND_CHANNEL_MISMATCH` 并记录拒绝事件);`tickets/submit`、`tickets/resubmit`、`tickets/return`、`releases/create`、`releases/create-by-token`、`releases/return`、`releases/resubmit` 等不附加 External 限制。读类接口(§4.1–§4.4)无通道限制。
>
> 所有命令都有**严格前置状态守卫**:状态不满足 → 业务错误、零副作用;重放/乱序无害(如重复 approve 第二次因状态已迁移被拒)。

### 4.1 查询工单列表 — `POST /api/open/dbchange/tickets`

按数据库名查询变更工单(库名同时匹配预发侧与生产侧的库映射,任一侧命中即返回)。

**请求字段**(`DbChangeTicketListFO`):

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `dbName` | string | 是 | 数据库名,匹配库映射对(dm_db_pair)的 pre_db_name 或 prod_db_name |
| `ticketType` | string | 否 | `PRE_DDL`(预发 DDL)/ `PROD_DML`(生产 DML);不传返回所有类型 |
| `executedOnly` | boolean | 否 | 默认 false;true 时仅返回状态 `FINISHED` 且所有语句组执行成功的工单 |
| `page` | int | 否 | 页码,从 1 开始,默认 1 |
| `size` | int | 否 | 每页条数,默认 20 |

**请求示例**:

```json
{ "dbName": "orders_db", "ticketType": "PROD_DML", "executedOnly": false, "page": 1, "size": 20 }
```

**响应 data**:`OpenDbChangeTicketVO[]`

| 字段 | 类型 | 说明 |
|---|---|---|
| `projectId` / `projectName` / `projectGroupId` / `projectGroupName` | long/string/long/string | 主项目与项目组归属快照(历史未归属为 null) |
| `ticketId` | long | 工单 ID(后续所有接口的路由键) |
| `ticketType` | string | `PRE_DDL` / `PROD_DML` |
| `approvalMode` | string | `DIRECT`：进入台账后自动创建单工单 RELEASE；`VIA_RELEASE`：仅进入台账，由外部流程后续调用 releases/create |
| `ticketStatus` | string | 工单状态原始值,见[附录 8.1](#81-工单状态-ticketstatus) |
| `title` | string | 工单标题 |
| `serviceName` | string | 关联服务名 |
| `dbNames` | string[] | 本工单覆盖的全部库名 |
| `sqlSummary` | string | 首个语句组 SQL 的前 200 字符 |
| `execStatus` | string | 汇总执行状态(由工单状态 + 组执行状态推导) |
| `executedAt` | string | 首个成功组的执行时间(未执行为 null) |
| `promoted` | boolean | 是否已有语句组合并进发布单 |
| `releaseId` / `releaseNo` / `releaseStatus` | long/string/string | 关联发布单信息(未关联为 null) |

### 4.2 查询工单语句详情 — `POST /api/open/dbchange/tickets/statements`

按工单 ID 查询语句组明细与预检结果。

**请求字段**(`DbChangeTicketStmtFO`):

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `ticketId` | long | 是 | 工单 ID |

**请求示例**:

```json
{ "ticketId": 100 }
```

**响应 data**:`OpenDbChangeTicketStmtVO`

| 字段 | 类型 | 说明 |
|---|---|---|
| `ticketId` / `ticketType` / `title` / `serviceName` / `ticketStatus` | — | 工单基础信息 |
| `groups` | Group[] | 语句组列表 |

`Group` 结构:

| 字段 | 类型 | 说明 |
|---|---|---|
| `execution` | object | 执行单位视图(`planId`/`revision`/`units[]` 等);未进入执行计划时为 null。修订时从中读取 `expectedRevision` 和 `resumeFromUnitId` |
| `groupId` | long | 语句组 ID(resubmit 时定位修改目标) |
| `pairId` | long | 库映射对 ID |
| `dsId` | long | 执行侧数据源 ID |
| `dbName` | string | 库名 |
| `sqlContent` | string | SQL 全文(多条以分号分隔) |
| `precheckResult` | string | 预检结果(JSON 字符串原样透传) |
| `execStatus` | string | `PENDING` / `EXECUTING` / `SUCCESS` / `FAILED` |
| `execDetail` | string | 执行明细/错误信息 |

### 4.3 查询工单详情(含过程与事件)— `POST /api/open/dbchange/tickets/detail`

返回工单基础信息 + 三阶段进度(APPROVAL/CONFIRM/EXECUTION,含活动列表)+ 完整治理事件流水。已脱敏:不含 AK/SK、内部异常栈。跨租户 → `data` 为 null。

**请求字段**(`DbChangeTicketDetailFO`):`ticketId`(long,必填)。

**请求示例**:

```json
{ "ticketId": 100 }
```

**响应 data**:`OpenDbChangeTicketDetailVO`

| 字段 | 类型 | 说明 |
|---|---|---|
| `projectId` / `projectName` / `projectGroupId` / `projectGroupName` | long/string/long/string | 主项目与项目组归属快照(历史未归属为 null) |
| `ticketId` / `bizId` / `ticketTitle` / `ticketType` / `ticketStatus` | — | 基础信息(bizId 为业务标识) |
| `serviceName` / `description` / `statusMessage` | string | 服务名 / 描述 / 状态补充信息 |
| `approType` | string | 审批通道:`Internal` / `DingTalk` / `External` 等 |
| `approIdentity` / `approTemplateName` | string | 审批流标识(External 通道为 externalFlowId 落库值)/ 模板名 |
| `ownerUserName` / `targetInfo` | string | 申请人 / 变更目标信息 |
| `gmtCreate` / `gmtModified` / `finishTime` | string | 时间 |
| `releaseId` / `releaseNo` | string | 关联发布单 |
| `processList` | ProcessEntry[] | 阶段进度:`stage`(APPROVAL/CONFIRM/EXECUTION)、`processStatus`(INIT/FINISH/REJECT/CLOSED/FAIL)、起止时间、`execMsg`、`activities`(活动:标题/状态/起止/备注/审批人) |
| `events` | EventEntry[] | 事件流水:`eventType`(见[附录 8.2](#82-治理事件类型-eventtype))、`fromStatus`/`toStatus`、`operatorUid`、`gmtCreate`、`eventData`(JSON 字符串,含 via/approver/comment 等) |

### 4.4 查询发布单详情 — `POST /api/open/dbchange/releases/detail`

**请求字段**(`DbChangeReleaseDetailFO`):`releaseId`(long,必填)。

**响应 data**:`ProdReleaseDetailVO`

| 字段 | 类型 | 说明 |
|---|---|---|
| `projectId` / `projectName` / `projectGroupId` / `projectGroupName` | long/string/long/string | 创建时冻结的主项目与项目组归属 |
| `id` / `releaseNo` / `title` / `status` | — | 发布单标识与状态(`APPROVING`/`APPROVED`/`EXECUTING`/`PAUSING`/`PAUSED`/`REVISING`/`DONE`/`PARTIAL_FAILED`/`REJECTED`/`CANCELLED`/`RETURNED`) |
| `executionMode` / `executionTicketOrder` / `activeTicketId` | — | `AUTO`/`PER_TICKET_CONFIRM`、逐工单确认顺序、当前活动工单 ID |
| `approvalId` | long | 发布单对应的审批工单 ID(**对发布单下发 approve/execute 等命令时用这个 ID 作为 ticketId**) |
| `executeStatus` | string | 成功的发布单语句快照行数/当前快照总行数，例如 `33/100`；失败与执行中不计入分子，快照删除后为 `0/0`。不是逐条 SQL 序号 |
| `executionUnitProgress` | string | 自动成功执行单位数/执行单位总数；人工核实跳过的单位不单独计数 |
| `creatorUid` / `creatorDisplayName` / `gmtCreate` / `gateResult` / `returnReason` | — | 创建人 / 创建人显示名 / 时间 / 门禁结果 / 退回原因 |
| `approvalProgress` | object | 审批流投影(仅控制台详情填充;OpenAPI 公网视图不包含审批身份) |
| `sourceTickets` / `includedTickets` | SourceTicketEntry[] | 源工单 / 已包含工单:`ticketId`、`ticketTitle`、`ticketType`、`ticketStatus`、`executionUnitCount`、`preEnvironmentVerified`、`available`(是否仍可合并)、`unavailableReason` |
| `stmtGroups` | StmtGroup[] | 按生产库分组的语句:`prodDsId`、`prodDbName`、`stmts[]`(id、seq、sqlContent、hash、sourceTicketId、sourceStmtId、sourceTicketType、sourceOwnerUid、execStatus、execDetail、gmtCreate、planHash、segments[]、`execution` 执行单位视图) |
| `events` | EventEntry[] | 事件流水(同 §4.3 结构) |

### 4.5 审批通过 — `POST /api/open/dbchange/tickets/approve`

**前置状态**:工单(或发布单审批工单)处于 `WAIT_APPROVAL`。通过后 → `WAIT_CONFIRM`。此接口只同步审批通过结果，**不会自动启动 SQL 执行**。若外部项目希望审批通过后立即执行，须按业务需要在本接口成功后另行调用 `POST /api/open/dbchange/tickets/execute`；也可停留在 `WAIT_CONFIRM` 等待控制台人工确认。发布单同时转为 `APPROVED`。

**四眼原则**:AK 所属账号不能审批自己提交的工单；命中时返回 `GOV_APPROVAL_SELF_APPROVAL_FORBIDDEN`。外部编排以服务账号代审批时，服务账号与工单 owner 必须是不同账号。

**请求字段**(`DbChangeTicketCommandFO`,以下 5 个命令接口 §4.5–§4.9 共用):

| 字段 | 类型 | 必填 | 适用命令 | 说明 |
|---|---|---|---|---|
| `ticketId` | long | 是 | 全部 | 工单 ID;发布单场景传发布单的 `approvalId` |
| `approver` | string | 否 | approve/reject/cancel | 审批人名称,合成进度区活动记录;不传则不合成,命令仍执行 |
| `comment` | string | 否 | approve/reject/cancel | 审批意见,留存于活动记录 |
| `externalFlowId` | string | 发布单 reject/cancel 必填 | approve/reject/cancel/execute | 外部流程标识；与已记录值不符时拒绝，审批命令仅在 approIdentity 为空时回填 |
| `externalRound` | int | 发布单 reject/cancel 必填 | approve/reject/cancel/execute | 当前审批轮次；与 approvalRound 不同则拒绝，旧轮次不能终止或执行重提后的发布单 |
| `reason` | string | 否 | return | 退回原因;记录于事件并随 IM 通知申请人 |

**请求示例**:

```json
{ "ticketId": 100, "approver": "张三", "comment": "同意", "externalFlowId": "EXT-FLOW-001" }
```

**响应 data**:null(成功即 `code="1"`)。

**审计**:记录 `EXTERNAL_APPROVED` 事件,eventData 含 `via=EXTERNAL_COMMAND` + approver/comment/externalFlowId;operator 为 AK 所属账号 uid。

### 4.6 审批拒绝 — `POST /api/open/dbchange/tickets/reject`

**前置状态**:普通工单仍要求 `WAIT_APPROVAL`。生产发布单允许审批工单为 `WAIT_APPROVAL`、`WAIT_CONFIRM` 或 `WAIT_EXEC`，发布单为 `APPROVING/APPROVED`，且无执行历史。必须携带当前 `externalFlowId/externalRound`，`ticketId` 必须等于该发布单当前 `approvalId`。拒绝后审批工单及发布单都为 `REJECTED`，同一事务删除该发布单的语句/schema/执行段快照，释放来源工单占用；来源 SQL、执行事实及原工单不删除。

**请求**:同 §4.5(常用 `ticketId` + `approver` + `comment`)。**响应 data**:null。事件:`EXTERNAL_REJECTED`。

### 4.7 审批撤销 — `POST /api/open/dbchange/tickets/cancel`

**前置状态**:与 reject 相同。撤销后审批工单为 `CANCELED`，发布单为 `CANCELLED`；同一事务释放来源占用。审批、确认后但尚未派发的发布单均可由钉钉终态驱动撤销。申请人在 OpenCDM 无发布单撤销按钮；通用工单 cancel/close 接口也不能用于绕过。旧 `/govrelease/cancel` 仅保留主账号/维护员作废 RETURNED 单的管理能力。

**请求**:同 §4.5。**响应 data**:null。事件:`EXTERNAL_CANCELED`。

发布单 reject/cancel 的重复请求仅在当前审批绑定、流程及轮次一致，且审批工单与发布单均已到对应终态时幂等成功；另一终态、旧审批 ID、旧轮次、执行中/已完成/存在执行历史的执行失败或修订状态均拒绝，保留快照占用。即使修订后回到 `APPROVED`，只要曾启动执行也不能靠撤销释放来源。终止与 execute 按同一行锁顺序串行；两者先提交的一方决定结果。发布单未收敛到目标终态时不能返回成功。

示例：`{"ticketId": 100, "externalFlowId": "ding-instance-current", "externalRound": 3, "comment": "钉钉撤销"}`。autoOps 继续使用既有端点，无需更换 URL。失败返回有效业务 code/msg：`GOV_OPEN_RELEASE_BINDING_INVALID`（当前绑定不符）、`GOV_OPEN_RELEASE_TERMINATION_INVALID`（已有执行或状态不允许）、`GOV_OPEN_COMMAND_FLOW_MISMATCH/ROUND_MISMATCH`（旧流程/轮次）、`GOV_OPEN_COMMAND_FLOW_MISSING/ROUND_MISSING`（缺少绑定字段）。

### 4.8 执行失败退回申请人 — `POST /api/open/dbchange/tickets/return`

**前置状态**:`EXEC_FAIL`,或 `WAIT_EXEC` 且存在 ≥1 个 FAILED 语句组且工单未合并进发布单。退回后 → `REVISION`,并 IM 通知申请人。

**请求示例**(用 `reason` 字段):

```json
{ "ticketId": 100, "reason": "执行失败,请修正列类型后重提" }
```

**响应 data**:null。事件:`TICKET_RETURNED`(eventData 含 `via=EXTERNAL_COMMAND`)。

### 4.9 触发执行 — `POST /api/open/dbchange/tickets/execute`

**前置状态**:`WAIT_CONFIRM`(审批通过后)。触发后工单 → `WAIT_EXEC` 并启动执行链;执行完成 → `FINISHED`,失败 → `EXEC_FAIL`。该接口是独立命令；调用 `tickets/approve` 不会隐式调用它。只有外部项目主动请求执行，或控制台人工确认时，才启动相应执行链。

发布单场景(对 `approvalId` 下发):接口在同一事务先锁发布单，再锁当前审批工单，核验租户、双向绑定及携带的流程/轮次；确认与执行原子进行。审批通过本身不执行 SQL，仅运维授权点击卡片后发送 execute。支持 `APPROVED/WAIT_CONFIRM` 或 `WAIT_EXEC` 的首次执行，以及 `PARTIAL_FAILED` 的失败处重试；异常修订后仍必须再次人工点击。执行中的重复请求不重复派发。

**请求示例**:

```json
{ "ticketId": 100 }
```

**响应 data**:null。事件:复用 `SYSTEM_CONFIRM`(operator 为服务账号 uid,非 SYSTEM)。

### 4.10 代提交工单 — `POST /api/open/dbchange/tickets/submit`

以指定平台账号为申请人创建工单并提交。PRE_DDL 走预发自动推进链；PROD_DML 只允许纯 DML，预检通过并要求变更说明后进入 `WAIT_RELEASE`，DIRECT 随后自动创建单工单生产发布单并由现有 RELEASE/autoOps 链路发起钉钉审批，VIA_RELEASE 留在台账等待选择。提交请求只同步校验必填、身份/数据权限、项目归属和路由配置，保存真实工单与持久化任务后返回 `PRECHECK_PENDING`。SQL 预检和风险评估由后台完成；失败保留工单为 `PRECHECK_FAILED`，不得审批、执行或进入可合并台账。HTTP/业务成功表示受理成功，不表示预检或执行通过。

**请求字段**(`DbChangeTicketSubmitFO`):

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `ownerAccount` | string | 是 | 申请人**平台账号**。工单以该用户为 owner(退回/通知收件人);该用户必须属于调用方租户,否则 not-found |
| `ticketType` | string | 是 | `PRE_DDL` / `PROD_DML` |
| `ticketTitle` | string | 是 | 工单标题 |
| `groups` | GroupInput[] | 是 | 语句组,每组 `{pairId, sqlContent}`;`pairId` 为库映射对(dm_db_pair)ID,`sqlContent` 支持多条语句(分号分隔) |
| `approvalMode` | string | 否 | `DIRECT`(默认)或 `VIA_RELEASE`；两者都先进入 `WAIT_RELEASE`，区别是是否自动创建 RELEASE。`PRE_DDL` 只允许 `DIRECT`，传 `VIA_RELEASE` 会被拒绝 |
| `projectGroupId` | long | 是 | 项目组/产品线 ID；从 ownership/list 读取。父项目与名称由服务端确定，停用项不能提交 |
| `submissionKey` | string | 否 | 最长 64 字符，同一申请人同一提交重试须复用；相同内容返回原 ticketId，同键不同内容拒绝。修改表单后使用新键 |
| `description` | string | PROD_DML 是 | 生产变更说明，非空且最多 2048 字符；PRE_DDL 可选 |

**请求示例**:

```json
{
  "ownerAccount": "zhangsan",
  "ticketType": "PROD_DML",
  "approvalMode": "DIRECT",
  "ticketTitle": "orders 表数据修正",
  "description": "业务需求 #1234",
  "projectGroupId": 11,
  "groups": [
    { "pairId": 1, "sqlContent": "UPDATE orders SET status=2 WHERE id=100;" }
  ]
}
```

**响应 data**:`OpenDbChangeTicketSubmitVO`

```json
{ "ticketId": 100, "bizId": "…", "ticketStatus": "PRECHECK_PENDING", "ticketType": "PROD_DML" }
```

### 4.11 代重提工单 — `POST /api/open/dbchange/tickets/resubmit`

**前置状态**：`REVISION` 或 `PRECHECK_FAILED`。请求成功仅代表后台检查已受理，返回 `PRECHECK_PENDING`。首次预检失败（没有执行计划）用 `sqlContent` 修改原 SQL；执行失败后的修订必须使用下述版本及后缀边界。历史工单没有可靠执行单位边界时，关闭整库修改入口。新 MySQL 执行单位模型必须提交版本和后缀编辑边界，成功前缀不可改。生产失败修订后需要新发布审批；PRE 来源的修订部分须再次在 PRE 验证。具体字段、UNKNOWN 核实及失联恢复见 [执行单位契约](../governance/sql-execution-unit-implementation.md)。

**请求字段**(`DbChangeTicketResubmitFO`):

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `ticketId` | long | 是 | 工单 ID |
| `groups` | GroupInput[] | 是 | 首次预检失败 `{groupId,sqlContent}`；执行失败修订 `{groupId,expectedRevision,resumeFromUnitId,replacementSql}`，边界取语句详情 `execution` |
| `groups[].expectedRevision` | int | 新模型是 | 服务端计划当前版本 |
| `groups[].resumeFromUnitId` | string | 新模型是 | 首个可编辑单位，禁止指向成功前缀 |
| `groups[].replacementSql` | string | 新模型是 | 失败单位及其后未执行内容，不含成功前缀 |
| `reason` | string | 否 | 修订说明，允许不填 |
| `groups[].replacementUnits` | string[] | 否 | 按行编辑的完整最小执行单位；每行须恰好一个单位。每行 trim 后若未以分号结尾则补 `\n;`，再以 `\n` 拼接，须与 replacementSql 完全一致。传空数组表示该组剩余单元全部无需再执行：已有成功前缀时组锁定为已执行内容并置 SUCCESS，无任何已执行内容时该组从工单移除（记录 `WHOLE_GROUP_REMOVED`） |
| `rollBackSql` | string | 否 | 申请人提供的回滚 SQL;为空时系统生成备份模板 |

**请求示例**:

```json
{
  "ticketId": 100,
  "groups": [ { "groupId": 201, "sqlContent": "UPDATE orders SET status=2 WHERE id=100 AND deleted=0;" } ],
  "reason": "补充删除标记过滤",
  "rollBackSql": "UPDATE orders SET status=1 WHERE id=100;"
}
```

**响应 data**：`OpenDbChangeTicketSubmitVO`（同 §4.10，通常为 `PRECHECK_PENDING`）。通过 `tickets/detail` 查询 `ticketStatus` / `statusMessage`，通过 `tickets/statements` 查询各组 `precheckResult` / `execDetail`；检查失败不代表该组已经执行。后台可能很快完成，因此查询也可能直接得到后续状态。

### 4.11.1 重试后台检查 — `POST /api/open/dbchange/tickets/retryChecks`

请求 `{"ticketId":100}`，AK/SK 认证且须属于同租户，前置状态为 `PRECHECK_FAILED`。复用最近一次受理的 SQL 和修订边界，不重新创建工单或发布单。成功返回普通成功信封（无 data），工单回到 `PRECHECK_PENDING`。修改 SQL 请调用 `tickets/resubmit`；未完成检查时重复重试拒绝。

DIRECT 自动发布的 `releaseId` 在后台通过后才生成；从 `tickets/detail` 的 `releaseId` 读取，再调用 `releases/detail` 获取发布单号及审批工单 ID。发布单创建/重提仍同步校验来源资格、归属、占用并冻结快照，返回真实 releaseId/审批 ticketId；autoOps HTTP 由持久化后台任务调用。桥接失败保留原发布单与来源占用，通过原审批工单的出站状态排查或重新发起，不能重复创建发布单来重试。审批通过与执行仍是独立动作。

新模型示例：

```json
{"ticketId":100,"groups":[{"groupId":201,"expectedRevision":2,"resumeFromUnitId":"单位ID","replacementSql":"UPDATE orders SET status=2 WHERE id=100;"}],"reason":"已核实并修正后缀"}
```

### 执行结果核实与失联恢复（新增）

- `POST /api/open/dbchange/execution/verify`：`{planId,expectedRevision,unitId,decision,reason}`，decision 为 APPLIED / NOT_APPLIED / PARTIAL。仅状态为 `UNKNOWN`、`RUNNING` 或 `FAILED` 的执行单位可核实（错误结果也可能已经生效，只能由申请人确认）；`reason` 必填。
- `POST /api/open/dbchange/execution/recover`：`{planId,expectedRevision,reason}`。取得原 Worker 停止及派发隔离证明后解除失联执行占用；不会把未知结果自动判定为未生效。
- 使用本文 AK/SK 签名，租户隔离；返回 `execution` 同形的执行详情。修订、核实不自动触发新发布审批或执行。
- `executeStatus` 仍为成功快照数/快照总数；新增 `executionUnitProgress` 为自动成功单位数/总数，人工核实跳过单独计数。

### 4.12 合并建发布单 — `POST /api/open/dbchange/releases/create`

将一个或多个符合条件的变更台账源工单合并为生产发布单：已执行完成的 PRE_DDL，或进入台账池的 VIA_RELEASE PROD_DML。创建后发布单为 APPROVING，审批工单为 WAIT_APPROVAL；External 通道可由桥接项目继续下发审批命令。资格校验、门禁及并发合并约束由服务层执行。

**请求字段**(`DbChangeReleaseCreateFO`):

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `ticketIds` | long[] | 是 | 一个或多个符合资格、属于调用方租户的源工单 ID（PRE_DDL 或 VIA_RELEASE PROD_DML） |
| `creatorAccount` | string | 否 | 创建者平台账号,缺省为 AK 所属账号自身;须属调用方租户 |
| `title` | string | 否 | 发布单标题,缺省自动生成 |
| `changeDesc` | string | 否 | 申请人填写的变更说明，最长 2048 字符。OpenAPI 建单固定按已出站处理(`skipOutbound=true`)，因此不做 External 必填校验 |
| `publicLinkToken` | string | 否 | autoOps 预生成的 16 位大小写字母及数字 token；无需预注册，传入后在建单事务内绑定该发布单 |
| `executionMode` | string | 否 | `AUTO`（默认）：多库按原执行链全自动推进；`PER_TICKET_CONFIRM`：按源工单创建时间逐单执行，每次执行请求仅确认一张工单，完成后暂停；最后一张成功后 DONE |
| `skipOutbound` | boolean | 否 | 兼容字段。OpenAPI 建发布单均视为钉钉流程已创建：不再次发起，并将出站状态记录为已发起 |

**请求示例**:

```json
{ "ticketIds": [100, 101], "creatorAccount": "release_bot", "title": "2026-09-17 生产发布", "skipOutbound": true }
```

OpenAPI 建单固定 `skipOutbound=true`：审批流程视为已由外部创建，本接口不再发起钉钉出站，审批工单出站状态直接为 `STARTED`。`skipOutbound` 仅为兼容字段，传 false 也不会再次发起。风险取所选工单最高级，单张缺失按 LOW。

**响应 data**:`OpenDbChangeReleaseCreateVO`

```json
{ "releaseId": 500, "releaseNo": "REL-20260917-0001", "ticketId": 300 }
```

> `ticketId` 为发布单的**审批工单 ID**——后续对发布单执行 approve/reject/cancel/execute 命令时,以此 ID 作为命令的 `ticketId`。

### 4.12.1 从工单汇总链接建单 — `POST /api/open/dbchange/releases/create-by-token`

适用于钉钉事件只含工单标题的场景。autoOps 提取工单汇总链接的 `selectionToken`，连同 `externalFlowId`（钉钉流程实例 ID）、申请人 `dingtalkUserId`（钉钉 userid）和显式 `executionMode`（AUTO/PER_TICKET_CONFIRM）提交；可选 title、changeDesc、creatorAccount。服务端优先将 userid 映射为当前租户的 DBMS 账号作为创建人；映射不到时回退为 AK 对应的 `opsUser`。使用原 AK/SK 认证，不接受连接器时间戳 HMAC；服务端固定 skipOutbound=true。

```json
{"selectionToken":"<43位预览token>","externalFlowId":"<钉钉实例ID>","dingtalkUserId":"<钉钉申请人userid>","executionMode":"AUTO","title":"生产发布"}
```

成功信封的 data 为：

```json
{"creationResult":"CREATED","releaseId":500,"releaseNo":"REL-20261113-0001","ticketId":300,"sourceTicketIds":[12,51]}
```

`ticketId` 为发布单审批工单 ID，`sourceTicketIds` 为来源 ID 集合，不能混用。相同流程同参数重试返回 `creationResult=EXISTING` 和原结果，且审批工单出站状态保持 `STARTED`；另一流程可以使用同一预览 token，服务端重新执行来源资格/占用校验，已转发布单的工单不会再次出现在台账中。token 解析、来源资格/占用校验、SQL 快照和幂等回执在同一事务内完成；不会自动批准或执行。预览 token 不能作为原 create 接口的 16 位 publicLinkToken，也不会改变预览页面用途。

请求约束、重试及部署说明见[完整对接契约](../integration/sql-selection-token-create-contract.md)。

### 4.13 退回发布单 — `POST /api/open/dbchange/releases/return`

**前置状态**:发布单 `APPROVING` 或 `APPROVED`。退回后 → `RETURNED`（当前发布单的语句快照行会删除；重提时依据最终源工单列表重新生成）。已 RETURNED/终态再退 → `GOV_RELEASE_RETURN_INVALID_STATUS`,零副作用。

**请求字段**(`DbChangeReleaseReturnFO`):

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `releaseId` | long | 二选一 | 发布单 ID |
| `releaseNo` | string | 二选一 | 发布单编号 |
| `reason` | string | 是 | 退回原因 |

**请求示例**:

```json
{ "releaseNo": "REL-20260917-0001", "reason": "申请人撤回" }
```

**响应 data**:null。

### 4.14 发布单重提 — `POST /api/open/dbchange/releases/resubmit`

**前置状态**:发布单 `RETURNED`。重提时重新圈定源工单集合,发布单与审批工单重新进入 `WAIT_APPROVAL`。

**请求字段**(`DbChangeReleaseResubmitFO`):

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `releaseId` | long | 是 | 发布单 ID |
| `ticketIds` | long[] | 是 | 重提后的源工单列表(可增删,须仍具资格) |
| `title` | string | 否 | 新标题,缺省沿用 |
| `changeDesc` | string | External 通道必填 | 本轮申请人填写的变更说明，最长 2048 字符；身份和风险由本项目重新取得与计算 |

**请求示例**:

```json
{ "releaseId": 500, "ticketIds": [100, 102], "title": "2026-09-17 生产发布(重提)" }
```

**响应 data**:null。事件:`RELEASE_RESUBMITTED`(operator 为服务账号 uid)。

### 4.15 查询可合并变更台账 — GET / POST /api/open/dbchange/ledger/list

选中工单后可调用 `POST /api/open/dbchange/ledger/preview`，请求 `{"ticketIds":[51,12]}`（数字 ID），返回原始对象 `{"riskLevel":"高","ticketLink":"https://<public-host>/#/public/tickets?token=..."}`。支持台账相同 HMAC 认证和原 AK/SK 认证；`ticketIds` 必填 1~50 个不重复的正整数，全部工单须属于同一项目组且仍在未合并台账中(已转发布单的工单会报“no longer available”)。影响等级取所选工单最高级（低/中/高/极高）；工单集合一致且未过期则直接复用已有汇总链接，集合比较忽略顺序和租户去重维度，身份与工单访问仍校验。链接有效期为首次生成起 3 天，不因重复查询延期。链接展示全部选中工单的当前 SQL 内容和状态；不创建发布单或占用台账。公网只读详情为 `GET /api/entry/public/tickets/detail?token=...`。部署需启动升级自动创建 `dm_ticket_selection_link` 表，详细契约见[连接器对接说明](../integration/dingtalk-ledger-connector.md)。

以下完整响应与分页字段适用于原有 AK/SK 调用。钉钉连接器使用 `X-Ddpaas-Signature-Timestamp`、`X-Ddpaas-Signature` 两个请求头，签名为 `Base64(HMAC-SHA256(apiSecret, timestamp))`，允许 ±15 分钟时差；只对该路径的 GET/POST 生效。HMAC 模式必传 `involvesDatabaseChange`（`true/false` 或 `是/否`），为否时直接返回 `{"keyList":[],"valueList":[]}`，不读取台账；为是时必传 `projectName`（主项目名称）、`projectGroupName`（该主项目下的项目组/产品线名称），去除首尾空白后按当前名称精确匹配，缺失、不存在或存在歧义时报业务错误。返回该项目组全部可选工单的对象 `{"keyList":["工单ID字符串"],"valueList":["工单标题"]}`，两个数组长度一致，同一索引对应同一工单；无匹配台账时返回两个空数组。无响应信封、无分页、无 SQL 内容。查询身份由管理员配置的绑定账号决定，不能由请求参数指定。部署、签名样例及后续 `ticketIds + publicLinkToken` 建单与绑定契约见[连接器对接说明](../integration/dingtalk-ledger-connector.md)。

供外部桥接在钉钉流程中选择可转为生产发布单的源工单。仅返回调用方所属租户的台账投影；列表不包含完整 SQL，也不提供台账详情 Open API。先按租户、类型和转产状态过滤，再分页。

请求字段（DbChangeLedgerListFO，均可选；请求体传空对象表示默认第一页）：

| 字段 | 类型 | 默认值 | 说明 |
|---|---|---|---|
| ticketType | string | 不过滤 | PRE_DDL 或 PROD_DML；其他值没有匹配行 |
| promoted | boolean | 不过滤 | false 仅未合并台账，true 仅已合并台账 |
| projectId | long | 不过滤 | 按主项目限定候选工单 |
| projectGroupId | long | 不过滤 | 按项目组/产品线限定候选工单；同时传 projectId 时校验父子关系 |
| unassignedOnly | boolean | false | 只查未归属历史工单，不能与具体项目/组 ID 同传 |
| pageNum | int | 1 | 页码；小于 1 时按 1 处理 |
| pageSize | int | 20 | 每页数量；小于 1 时按 20 处理 |

请求示例：

    {"ticketType":"PROD_DML","promoted":false,"pageNum":1,"pageSize":20}

响应 data：OpenDbChangeLedgerTicketVO[]，只返回当前页，不包含 total。每行另外返回 projectId、projectName、projectGroupId、projectGroupName（历史未归属为空）。每行包含 ticketId、ticketTitle、serviceName、serviceId、gmtCreate、execStatus、sqlSummary、ticketType、approvalMode、preDbs、prodDbs、promoted、releaseNo、releaseStatus、ghostRouted、dmlBatchRouted。sqlSummary 最多 200 字符；没有 ownerUid、全文 SQL 或连接凭据。promoted=false 的 ticketId 可作为 /releases/create 的 ticketIds 候选；提交时仍会重新校验资格与并发合并状态。

典型调用：ledger/list（promoted=false）→ releases/create（ticketIds、skipOutbound=true）→ 使用创建响应的审批 ticketId 调 tickets/approve；如需立即执行，再由外部项目**另行调用** tickets/execute。approve 本身不触发 execute。发布单 releaseId 用于 releases/detail。更详细的过滤、脱敏与状态语义见[编排指南 §5.10](../governance/openapi-orchestration.md)。

### 4.15a 生产发布单临时只读链接

新链接统一为固定地址加单个参数：`https://<公网域名>/#/public/release?token=<token>`。URL 无需发布单 ID、审批 ID、审批轮次或到期时间；这些关联由服务端维护。一个 token 绑定一个发布单，匿名只读展示该发布单包含的全部来源工单、数据库、SQL 快照和最新状态，页面刷新时重新查询。公开页不提供审批或执行操作。

**autoOps 预生成：**使用密码学安全随机数生成 16 位大小写英文字母及数字 token（`[A-Za-z0-9]{16}`），可立即拼接固定地址放入钉钉表单。后续调用 `POST /api/open/dbchange/releases/create` 时，将多个来源工单放入 `ticketIds`，同一个 token 放入 `publicLinkToken`，服务端会在建单事务内完成 token 记录和发布单绑定，无需预注册。token 只能绑定一次，跨租户或重复用于其他发布单会拒绝，建单失败则绑定一并回滚。示例（其余建单字段见 §4.12）：

```json
{
  "ticketIds": [101, 102],
  "publicLinkToken": "aB1234567890cDef",
  "skipOutbound": true
}
```

`skipOutbound:true` 为兼容字段。当前 OpenAPI 建单均来自已创建的钉钉流程，省略或传 false 也不会再次发起，审批工单出站状态直接为 `STARTED`，重发接口会拒绝。绑定前访问不展示 SQL，显示“临时 token 不存在或已过期”。

**OpenCDM 先建单：**未提供 token 时，平台自动生成随机 token 并绑定发布单，通过桥接 `flows/create` 的 `releaseLink` 字段传给 autoOps，格式与上述地址一致。同一发布单出站重试复用 token，退回修改继续沿用原单的 token，不因审批轮次改变而更换。

**可选预注册：**仍支持以 AK/SK 调用 `POST /api/open/dbchange/releases/public-link/register`，正文 `{"token":"..."}`，返回相同格式的固定 URL；后续创建发布单时传同一 `publicLinkToken`。碰撞时重新生成 token。预注册可提前检查 token 是否可用，但不是建单绑定的前置步骤。

所有新 token 保留 3 天，从预注册或直接绑定/自动签发时计时，绑定和重试不延长保留时间；到达 `expireAt` 后立即失效（读取时校验当前时间，不依赖清理任务），过期记录再由每日清理任务删除。服务端保存 SHA-256 摘要用于查询、租户、发布单 ID、创建/到期时间，并使用平台加密服务保存 token 密文以复用原链接；不保存明文。

临时访问接口为 `GET /api/entry/public/release/detail?token=<token>`，无需登录；不需要另外传 releaseId。公网 HTTPS 域名由“集成 → 审批引擎 → OpenCDM 公网地址”配置，未配置时 OpenCDM 不向桥接服务发送链接。

历史多参数签名 URL 继续兼容读取，仍按原审批轮次及到期时间校验；平台不再生成该格式。原 `/public/release/pending?token=...` 地址也继续可用。升级需执行 `V202611070001__release_public_token_cipher` 数据库迁移。

### 4.16 编排时序速查

以下箭头表示可选的后续独立调用，不表示 approve 自动触发 execute。若需要保留人工执行确认，停在 WAIT_CONFIRM/APPROVED 即可。

```
工单受理:
submit / resubmit → PRECHECK_PENDING → 后台检查
  ↘ FAIL / 处理异常 → PRECHECK_FAILED → 修改重提 / retryChecks
  ↘ PASS → PRE_DDL 原预发链；PROD_DML 进入 WAIT_RELEASE
    ↘ DIRECT → 自动创建单工单 RELEASE → 后台创建钉钉审批
    ↘ VIA_RELEASE → 等待外部选择台账后调用 releases/create
发布单环(VIA_RELEASE,命令作用于审批工单 ticketId=create 返回的 ticketId):
submit(VIA_RELEASE) → PRECHECK_PENDING → 检查通过 → 工单 WAIT_RELEASE
releases/create → 审批工单 WAIT_APPROVAL(发布单 APPROVING)
  → approve → 发布单 APPROVED → execute → EXECUTING → DONE / PARTIAL_FAILED
  ↘ reject/cancel(终态,删语句行)
  ↘ releases/return → RETURNED → releases/resubmit → 重新 WAIT_APPROVAL
```

---

## 5. 数据查询接口 `/api/open/query/*`(1 个)

### 5.1 同步查询 — `POST /api/open/query/syncQuery`

在指定数据源/库上同步执行 SQL 查询或获取查询计划,服务端最长等待 **54 秒**(超时返回错误信封,不中断服务端会话)。查询经过与控制台一致的安全规则检查与脱敏改写;数据权限按 AK 所属账号过滤。

**请求字段**(`DmApiDsQueryFO`):

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `levels` | string[] | 是 | 目标库层级路径,自顶向下:`["<环境数字ID>", "<数据源数字ID>", "<Catalog>", "<Schema>"]`(层级数依数据源类型而定,MySQL 类为 环境/数据源/库) |
| `queryType` | string | 是 | 仅支持 `RequestQuery`(执行查询)/ `RequestPlan`(查询计划);其他值返回 `code="10001"` 通用错误 |
| `queryString` | string | 是 | SQL,支持多条(分号分隔,SQL Server 用 GO);长度上限 **2 MB 字符**,超过返回业务错误 |
| `queryForce` | boolean | 否 | 规则检查告警后是否强制执行;首次调用建议 false,根据返回的 ruleCheck 结果决定 |

**请求示例**:

```json
{
  "levels": ["1", "23", "orders_db"],
  "queryType": "RequestQuery",
  "queryString": "SELECT id, status FROM orders WHERE id = 100;",
  "queryForce": false
}
```

**响应 data**:`DmApiQueryResultVO`

| 字段 | 类型 | 说明 |
|---|---|---|
| `script` | string | 实际执行的 SQL(可能经脱敏/安全改写) |
| `original` | string | 原始 SQL;与 script 对比可知改写内容 |
| `rewriteTags` | string[] | 改写类型标签 |
| `ruleCheckLevel` | string | 规则检查最高级别:`PASS` / `SUGGEST` / `TICKET` / `FAILURE`(严重度依次升高) |
| `ruleCheckList` | object[] | 规则检查明细 |
| `resultId` | string | 结果集 ID |
| `columnList` / `columnType` | string[] | 列名 / 列类型 |
| `rows` | array | 行数据 |
| `fetchCount` | int | 返回行数 |
| `receiveCost` | string | 数据接收耗时 |
| `receiveMode` / `cacheFile` | string | 结果接收模式 / 大结果集缓存文件标识 |
| `msgList` | object[] | 执行过程消息(错误/告警/控制台输出) |

**授权与拦截链路**(按顺序):`DM_QUERY_CONSOLE` 角色(主账号自动通过)→ 目标数据源 `DM_DAUTH_QUERY` → SQL 解析出的表/列对象级授权 → 治理 V2(当前库命中已启用的 `dm_db_pair` 预发侧时，DDL 直接拒绝并返回 `CONSOLE_QUERY_GOV_DDL_REJECT`，DML 放行并跳过环境只读检查)→ 安全规则检查与脱敏改写。

**重要**:角色、数据源/对象授权、治理 V2、规则检查被拒绝时，HTTP 仍为 200 且 `code="1"`，错误在 `msgList[].entities[]`(`level=Error`)，规则拦截级别在 `ruleCheckLevel`。调用方必须检查 `msgList` 与 `ruleCheckLevel`，不能只看 `code`。只有查询超时、执行异常、queryType 非法等才返回错误信封。

**限制与行为**:

- 固定会话参数:`autoCommit=true`、`readOnly=false`、隔离级别 `DEFAULT`、`ReceiveMode.PAGE_FULL`；不支持 `BEGIN/COMMIT/ROLLBACK`、`USE`、会话切换等事务控制;
- 结果一次性返回，默认最多 **3000 行 / 200 MB**(部署配置 `onlineMaxRecordCount` / `onlineMaxResultSetMegaByte`)、分页拉取大小 30；超限会截断并给出 Warn;
- 多语句查询只返回一组 `resultId/columnList/columnType`，取最后一个结果集的值；`rows` 为各结果集行拼接，`fetchCount` 为最后一个结果集的行数;
- HTTP 最长等待 **54 秒**；超时返回 `code="0"` 的 `Query timeout(54 sec) in CloudDM`，但**不会取消**后台查询，结果也无法再取回。

**错误场景**:查询超时/中断、执行异常(响应 `code="0"`，msg 含根因)返回普通错误信封;`queryType` 非法返回 `code="10001"`。

---

## 6. 数据源接口 `/api/open/datasource/*`(10 个)

> **浏览类 5 个接口**(dsSettings/listDs/detailDs/listLevels/listLeaf)同时作为 MCP 工具暴露,受平台开关 `dmEnableMCP`(根账号偏好配置)控制,未开启时返回 `AI_MCP_DISABLE_ERROR` 业务错误。**管理类 5 个接口**(deleteds/updatedatasourcedesc/updateaccountandpassword/querydsconfig/upsertdsconfig)不受该开关控制,操作为租户级,建议使用主账号 AK 调用。
>
> `levels` 层级路径约定(浏览/查询类通用):字符串数组,自顶向下 = 环境数字ID → 数据源数字ID → Catalog → Schema → …;每级取值必须来自上一级接口返回的 `objName`/`objId`,名称含 `/` 的对象不支持。

### 6.1 数据源类型特性 — `POST /api/open/datasource/dsSettings`

获取平台支持的数据源类型及其 SQL 方言特性(大小写敏感、限定符、层级结构),供调用方正确拼接层级路径与 SQL。**请求体:无**(空 body,BodyDigest 用空串摘要)。

**响应 data**:`DmConsoleSettingsVO[]` — `dsType`(数据源类型)、`caseType`(大小写敏感型)、`leftQualifier`/`rightQualifier`(对象包裹符,如 `` ` ``)、`levels`(层级名列表)、`leafExpand`(叶对象类型)。

### 6.2 数据源列表 — `POST /api/open/datasource/listDs`

按条件查询当前账号**有权限**的已启用数据源(权限外/已禁用的自动过滤)。

**请求字段**(`DmApiDsListFO`,全部可选;多条件为**与**关系):

| 字段 | 类型 | 说明 |
|---|---|---|
| `dataSourceId` | long | 精确匹配数字 ID |
| `dataSourceType` | string | 数据源类型(严格校验拼写,如 `MySQL`/`PostgreSQL`/`Oracle`,全集见 dsSettings) |
| `instanceIdLike` | string | 实例 ID 模糊 |
| `instanceDescLike` | string | 实例备注模糊 |
| `hostLike` | string | 连接地址模糊 |

**请求示例**:`{ "instanceIdLike": "mysql" }`(空条件 `{}` 返回全部有权限数据源)

**响应 data**(`ResApiData`):`DmApiDataSourceVO[]` — `envId`/`envName`(所属环境)、`dataSourceId`(数字 ID,后续接口用)、`dataSourceType`、`instanceId`(实例 ID)、`instanceDesc`(备注)、`host`、`version`、`gmtCreate`/`gmtModified`。

### 6.3 数据源详情 — `POST /api/open/datasource/detailDs`

**请求字段**(`DmApiDsDetailFO`):`dataSourceId`(long,必填,数字 ID)。

**响应 data**(`ResApiData`):`ApiDataSourceVO` — 含 `id`、`dataSourceType`、`host`、`instanceId`、`instanceDesc`、`version`、`owner`、`uid`、`accountName`(连接账号名)、`lifeCycleState`、`securityType` 等。`hasPassword`/`schemaJson` 当前虽在 VO 中定义但未赋值(分别恒为 false/null)。

**可见性**:同租户但无该数据源权限 → 成功信封且 `data=null`;数据源不存在 → `code="10302"`;跨租户 → `code="10301"`(均为 HTTP 200 错误信封)。

### 6.4 层级浏览 — `POST /api/open/datasource/listLevels`

按 `levels` 深度返回对应层级列表:**空数组 → 环境列表;1 个元素(环境ID)→ 该环境下数据源列表;≥2 个元素 → 逐级下钻**(Catalog/Schema/…/表)。环境/数据源层按“拥有任一权限”过滤;**下钻到 ≥2 级以及 `listLeaf` 需要目标数据源 `DM_DAUTH_QUERY`，不满足时返回错误信封而非空列表**。

**请求字段**(`DmApiDsLevelsFO`):

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `levels` | string[] | 是(可为空数组) | 层级路径 |
| `refreshCache` | boolean | 否 | 强制刷新元数据缓存,默认 false |

**请求示例**:`{ "levels": ["1", "23"], "refreshCache": false }`(查数据源 23 下的 Catalog/库)

**响应 data**:`BrowseLevelsVO[]`,结构恒定:

| 字段 | 说明 |
|---|---|
| `objName` | 对象名(作为下一级 levels 的取值) |
| `objId` | 对象数字 ID(-1 表示该层无意义) |
| `objAlias` | 别名(数据源层为实例备注) |
| `objType` | 对象类型:`Env`/`Instance`/`RdbCatalog`/`RdbSchema`/`RdbTable`/`RdbView`/`RdbColumn` 等 |
| `objAttr` | 扩展属性 Map(环境/实例含 `dsType`、`status`、`dsInstance`、`dsEnvId` 等;库表对象可能含 `_tips`) |

### 6.5 叶对象列表 — `POST /api/open/datasource/listLeaf`

查询指定层级下某类型的末端对象(表、视图、存储过程、函数、序列等)。不支持查看对象内部结构(如表的列)。

**请求字段**(`DmApiDsLeafFO`):

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `levels` | string[] | 是 | 层级路径(至少 2 级:环境+数据源) |
| `leafType` | string | 是 | 叶对象类型码(UmiTypes,如表/视图/过程等) |
| `refreshCache` | boolean | 否 | 强制刷新缓存 |

**响应 data**:`BrowseLevelsVO[]`(同 §6.4);`levels` 不足 2 级返回空数组。

### 6.6 删除数据源 — `POST /api/open/datasource/deleteds`

删除本租户数据源。**高危操作**,建议主账号 AK 调用。

**请求字段**(`ApiDeleteDsFO`):`dataSourceId`(long,必填,≥1)。

**请求示例**:`{ "dataSourceId": 23 }` **响应 data**(`ResApiData`):null。

### 6.7 修改数据源备注 — `POST /api/open/datasource/updatedatasourcedesc`

**请求字段**(`ApiUpdateDsDescFO`):`dataSourceId`(long,必填)、`instanceDesc`(string,必填,新备注)。

**响应 data**(`ResApiData`):服务端 `requestId` 字符串;信封的 `requestId` 字段不返回(`@JsonInclude(NON_NULL)` 省略)。

### 6.8 更新连接账号密码 — `POST /api/open/datasource/updateaccountandpassword`

**特殊调用方式**:`multipart/form-data`(非 JSON)。

| 部分 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `DataSourceUpdateData` | form 字段(JSON 字符串) | 是 | `UpdateSecurityInfoFO` 序列化:`dataSourceId`(long,必填)、`userName`(非 AK/SK 连接时的账号)、`password`、`accessKey`/`secretKey`(云数据源)、`securityType` 等 |
| `securityFile` | 文件 | 否 | 安全证书文件(如 keystore);当前实现接收后未使用,为预留字段 |
| `secretFile` | 文件 | 否 | 私钥/密文文件;当前实现接收后未使用,为预留字段 |

> `clientTrustStorePassword`、`securityFilePassword`、`secretFilePassword`、`clientSecurityFilePassword` 等字段当前实现也未使用；服务端实际只按 `securityType` 选择 AK/SK 或 `userName/password`。该接口的 JSON 部分未启用 Bean Validation，`userName` 是否必填取决于连接方式，请按实际凭据类型传参。

> **签名注意**:`BodyDigest` 必须对**实际发送的整个 multipart body 字节**计算(含 boundary)。建议先用 HTTP 客户端序列化出最终 body 字节,再计算摘要并签名。

**响应 data**(`ResApiData`):服务端 `requestId` 字符串;信封的 `requestId` 字段不返回。

### 6.9 查询数据源扩展配置 — `POST /api/open/datasource/querydsconfig`

查询数据源的 KV 扩展配置(如连接池参数、云实例映射等)。

**请求字段**(`ApiListDsKvConfigsByDsIdFO`):`dataSourceId`(long,必填,≥1)、`configName`(string,可选,按配置名过滤)。

**响应 data**(`ResApiData`):`ApiDsKvConfigVo[]`:

| 字段 | 说明 |
|---|---|
| `id` / `configName` / `configGroup` / `description` | 配置标识与分组说明 |
| `configValue` / `defaultValue` | 当前值 / 默认值 |
| `valueRequire` / `valueValidRegex` | 是否必填 / 值校验正则 |
| `readOnly` / `secret` / `lazy` / `needCreated` | 只读 / 密文(`secret=true` 时查询不回显明文)/ 懒加载 / 尚未创建。Java 字段名为 `isSecret`，JSON 键名为 `secret` |

### 6.10 写入数据源扩展配置 — `POST /api/open/datasource/upsertdsconfig`

批量更新/新建 KV 配置。

**请求字段**(`ApiUpsertDsKvConfigFO`):

| 字段 | 类型 | 说明 |
|---|---|---|
| `dataSourceId` | long | 数据源数字 ID |
| `updateConfigs` | map<string,string> | 更新既有配置:configName → 新值 |
| `needCreateConfigs` | map<string,string> | 新建配置:configName → 值 |

**请求示例**:

```json
{ "dataSourceId": 23, "updateConfigs": { "tencentCloudRegion": "ap-shanghai" }, "needCreateConfigs": {} }
```

> secret 类配置(如腾讯云 SecretKey):写入时提交明文,**留空提交表示保持原密文不变**。

**响应 data**(`ResApiData`):null。

---

## 7. MCP 通道(简述)

平台另提供 **MCP(Model Context Protocol)通道**供 AI 客户端接入,端点为 `/api/mcp/clouddm`(同时接受 POST/GET,JSON-RPC:`initialize`、`ping`、`tools/list`、`tools/call`)。除 §5/§6 的查询与数据源接口外,治理编排中标注 `@McpTool` 的接口也会暴露为 MCP tools,其中既包括 `tickets`、`tickets/statements`、`tickets/detail`、`releases/detail`、`ledger/list` 等读接口,也包括 `tickets/approve`、`tickets/reject`、`tickets/cancel`、`tickets/return`、`tickets/execute`、`tickets/submit`、`tickets/resubmit`、`releases/create`、`releases/resubmit`、`releases/return` 等写/命令接口;这些工具的鉴权、状态守卫、通道约束与 `/api/open` 同名接口一致。`execution/verify`、`execution/recover`、`releases/confirm`、`releases/execute`、`releases/create-by-token`、`ledger/preview`、`ownership/list`、`releases/public-link/register` 不暴露为 MCP tools。

与 `/api/open` 的差异:

| 项 | `/api/open/*` | `/api/mcp/clouddm` |
|---|---|---|
| 签名 | **7 参数**(5 线上参数 + 服务端推导的 HttpMethod/Path;±5min、nonce 防重放) | **7 参数**,与 `/api/open` 一致(HTTP 方法/路径同样绑定签名) |
| 开关 | dbchange/query 无开关;datasource 浏览类受 `dmEnableMCP` | 受 `dmEnableMCP` |
| 面向 | 外部系统集成(编排引擎、脚本) | AI 助手/MCP 客户端 |

普通系统集成请使用本文档的 `/api/open/*` 通道;MCP 接入方式另行参见平台 AI 集成文档。

`/api/mcp/*` 与 `/api/open/*` 使用相同的 **10 MB** 请求体上限(过滤器层),超过返回 HTTP 413;两套通道各自注册过滤器,互不影响。

---

## 8. 附录:状态与枚举取值

### 8.1 工单状态(ticketStatus)

| 状态 | 含义 |
|---|---|
| `WAIT_APPROVAL` | 等待审批(External 通道:等待 approve/reject/cancel 命令) |
| `WAIT_CONFIRM` | 审批通过,等待确认执行(execute 命令的前置状态) |
| `WAIT_EXEC` | 等待执行/执行队列中 |
| `RUNNING` | 执行中 |
| `EXEC_FAIL` | 执行失败(可 return 退回) |
| `EXEC_PAUSE` | 执行暂停 |
| `PRECHECK_PENDING` | 已受理，后台预检中；禁止审批、执行、合并 |
| `PRECHECK_FAILED` | 后台检查失败，可修改或重试检查 |
| `REVISION` | 已退回申请人修改(可 resubmit) |
| `WAIT_RELEASE` | 等待合并进发布单(VIA_RELEASE 模式) |
| `REJECTED` / `CANCELED` / `CLOSED` / `FAILED` | 终态:拒绝 / 撤销 / 关闭 / 失败 |
| `FINISHED` | 终态:完成 |
| `PRE_INIT_WAIT` / `PRE_INIT_RUN` | 预检初始化等待/运行中(瞬时态) |

### 8.2 治理事件类型(eventType)

常用:`SUBMIT`、`SYSTEM_CONFIRM`、`TICKET_RETURNED`、`EXTERNAL_APPROVED`、`EXTERNAL_REJECTED`、`EXTERNAL_CANCELED`、`PROMOTION_CREATED`、`RELEASE_CREATED`、`RELEASE_APPROVED`、`RELEASE_EXEC_STARTED`、`RELEASE_STMT_SUCCESS`、`RELEASE_STMT_FAILED`、`RELEASE_RETURNED`、`RELEASE_RESUBMITTED`、`RELEASE_DONE`、`GUARD_PASS`、`GUARD_DENY`、`GATE_DENY`、`RELEASE_HASH_DRIFT`、`RELEASE_SCHEMA_DRIFT` 等。事件的 `eventData` 为 JSON 字符串,命令类事件含 `via=EXTERNAL_COMMAND`(重提为 `via=EXTERNAL_RESUBMIT`)及 approver/comment/externalFlowId。

### 8.3 语句组执行状态(execStatus)

`PENDING` → `EXECUTING` → `SUCCESS` / `FAILED`(失败组可经 return+resubmit 修改重提)。

### 8.4 安全建议

- 平台无内置限流:建议在网关/SLB 对 `/api/open/*` 配置 IP + AK 维度限流;
- SK 泄露时立即在用户中心重置;`SignatureNonce` 每次唯一 + 5 分钟窗口已将重放面收窄,状态守卫保证重放/乱序无副作用;
- 服务账号最小授权:仅授予编排所需的角色与数据源权限;
- 排障时向平台方提供响应中的 `requestId`(ResApiData)或服务端日志中的 request id(入口日志均带)。

---

> 以下 §4.17–§4.21 为治理接口的补充语义（项目归属、逐库修订、确认执行、库映射归属、逐工单确认），按增量维护放在文末；正文 §4.1–§4.16 仍为逐接口字段级参考。


### 4.17 项目归属字典 — `POST /api/open/dbchange/ownership/list`

使用同一 AK/SK 签名认证，请求体 `{}`。返回 `data.projects` 与 `data.groups`：

```json
{"projects":[{"id":1,"code":"LINGQI","name":"灵启项目","enabled":true,"gmtCreate":"2026-11-01 10:00:00","gmtModified":"2026-11-01 10:00:00"}],"groups":[{"id":11,"projectId":1,"code":"PRODUCT_A","name":"实际产品线名称","enabled":true,"gmtCreate":"2026-11-01 10:00:00","gmtModified":"2026-11-01 10:00:00"}]}
```

组由管理员维护；示例 ID 和名称仅用于说明，必须以接口返回值为准。新工单必须选择组与其主项目均启用的记录。字典停用不删除历史引用，不自动改写工单名称快照。

工单列表 `/tickets` 同样支持可选 `projectId`、`projectGroupId`、`unassignedOnly`，在分页前过滤。工单列表、详情和台账行返回两级归属；发布单 `/releases/detail` 返回当前审批轮次冻结的两级归属。名称变更不追写已有工单或发布单快照。

创建、自动单工单发布和重提都要求最终来源工单集合具有完整归属且组 ID 相同。同名组不能跨 ID 合并。历史未归属工单须由申请人或同租户管理员在控制台台账补录；不提供 AK 纠正归属接口。旧发布单已存在的审批/执行轮次继续原链路。

OpenCDM 调 autoOps 的 `flows/create` 增加 `context.projectId`、`projectName`、`projectGroupId`、`projectGroupName`；ID 是十进制字符串，名称来自本轮审批快照。autoOps 复核发布单详情后持久化这些字段并纳入幂等指纹，分别写入钉钉“项目选择”“项目组/产品线”。同轮重试不读取字典当前名称。

OpenCDM 调 autoOps 的 `flows/create` 另有顶层 `ticketTitles` 字段（任务 11-14，仅 RELEASE 流有值）：本次发布合并的来源工单标题纯字符串数组，按发布单语句行的工单首现顺序去重，已删/空标题跳过。最多 100 项；超限取前 99 条并在末位追加固定文案 `等共 N 个工单`（N 为去重后总数）。标题全部无法解析或查询降级时发 `null`；TICKET 流同样为显式 `null`（非省略键，autoOps 侧解析须容忍 null 与缺省）。用于钉钉审批表单展示工单清单；不改变 `(bizType,bizId)` 幂等键与既有字段语义。


### 4.18 逐数据库修订的状态说明

新执行模型工单可以通过 `tickets/resubmit` 每次提交一个失败数据库组。本次先进入 PRECHECK_PENDING；后台通过后当前组改为 PENDING，但仍有 FAILED 组时，工单回到 REVISION，本次不发起审批或执行；调用方应继续提交其他失败组。所有失败组修订完成后才进入相应审批/发布或 PRE 验证链。每次仍须携带该组的 expectedRevision、resumeFromUnitId、replacementSql；不能提交成功前缀或把第一个数据库的 SQL 当作整单内容。此前数据库的生产修订意图和完整风险材料会保留。


### 4.19 生产发布单确认与执行（显式分步）

使用现有 AK/SK 签名鉴权，两个接口均为 POST，参数均为 `{"releaseId": 16}`：

| 接口 | 前置条件 | 结果 |
|---|---|---|
| `/api/open/dbchange/releases/confirm` | 发布单 APPROVED，审批工单 WAIT_CONFIRM | 确认审批后的执行阶段，审批工单变为 WAIT_EXEC；不派发 SQL |
| `/api/open/dbchange/releases/execute` | 发布单 APPROVED 且审批工单已确认 WAIT_EXEC，或 PAUSED，或已停止的 PARTIAL_FAILED | 发布单进入 EXECUTING；失败时从原失败处重试，跳过成功单元，并继续未执行 SQL；执行中重复调用幂等返回 |

外部审批完成后，先调用 `tickets/approve` 同步审批结果，再调用 `releases/confirm`，最后由业务编排决定何时调用 `releases/execute`。以上接口使用发布单 `releaseId`；`tickets/approve` 仍使用审批工单 `approvalId` 作为 `ticketId`。原 `tickets/execute` 对发布单兼容为一次显式确认并执行的调用。

生产临时故障可直接对同一 `releaseId` 再次调用 `releases/execute`，无需退回或重新审批。SQL、版本及已成功结果保持不变；再次失败回到 PARTIAL_FAILED，全部完成进入 DONE。运行中、结果未知或已退回修改的单元会阻止重试；结果未知应先核实。兼容 `tickets/execute` 对发布单审批工单的同等调用。

生产异常修改流程：所有数据库执行链停止后，发布单为 PARTIAL_FAILED（执行异常）；申请人在有异常单元的 SQL 组点击退回修改后变为 REVISING（退回修改）。只允许修改或删除 FAILED / ROLLED_BACK / USER_ROLLED_BACK 单元；SUCCESS / SKIPPED_VERIFIED 及未执行单元禁止修改。结果未知时需先按现有核实机制处理。修改时保留原审批、成功结果与未执行 SQL，预检通过且所有异常组提交完毕后回到 APPROVED / WAIT_EXEC（待执行）。此时必须再次调用 `releases/execute`，重提不会自动执行。

页面始终分为“生产已执行 / 生产执行异常 / 生产未执行”三表。发布状态对应：APPROVING=待审批，APPROVED=待执行，EXECUTING=执行中，DONE=执行完毕，PARTIAL_FAILED=执行异常，REVISING=退回修改。审批前整单退回 RETURNED 仍需要重建审批。

同一生产数据库允许多个发布单同时创建、提交、重提和执行，发布单之间不设置库级互斥。每个发布单仍需独立完成审批确认和执行触发，同一来源 SQL 组不可重复合并；单内顺序及执行前预检保持生效。


### 4.20 库映射归属与工单候选

库映射管理的创建、修改请求使用 `projectId`（必填主项目）和 `projectGroupId`（可选项目组/产品线），已移除服务列表与 `serviceIds` 绑定。只设置主项目表示其下项目组共用；设置组时必须属于该主项目，且新增/修改所选归属必须启用。

控制台 `POST /api/entry/dbChangeV2/availablePairs` 请求 `{side: "PRE"|"PROD", projectId, projectGroupId}`：不传归属返回空；仅主项目返回该项目下启用归属的映射；传组返回该组及主项目共用映射。PRE 排除未配置预发端的映射，候选限定当前租户的数据源。新工单（含 Open API）按 `projectGroupId` 校验每个 `groups[].pairId` 的归属，跨项目、其他组、未归属和停用项不能提交。工单自身的项目组必填约束保持不变。

历史读取接口中的 `serviceId/serviceName` 仅保留旧工单数据读取，不再作为新提交字段或页面筛选条件。既有映射升级后需管理员手工指定归属；不按旧服务名推断项目，不追改旧工单快照。


### 4.21 发布单逐工单确认执行

创建发布单可传 `executionMode: "PER_TICKET_CONFIRM"`，省略则为 `AUTO`。已存在发布单按 AUTO 处理，创建后的执行模式不在执行请求中改变。控制台从变更台账创建发布单时也可选择。退回重提保留模式，并按最终来源重新固定执行顺序。

```json
{"ticketIds":[100,101],"skipOutbound":true,"executionMode":"PER_TICKET_CONFIRM"}
```

- 顺序按源工单创建时间升序固定，时间相同按工单 ID 升序；与请求数组顺序无关。
- 调用 `POST /api/open/dbchange/releases/execute`，请求体仍为 `{"releaseId":500}`，首次需满足已有审批与确认门禁。External 的 `tickets/execute` 对发布单的现有命令委派也支持继续，flowId/round 校验沿用原规则。
- 每次请求只派发最早未完成源工单，同工单内不同生产库可并行，同库 SQL 顺序不变；不会越过当前工单边界派发下一张。
- 当前工单所有数据库组成功、且还有后续工单时，发布单 `EXECUTING → PAUSED`，审批工单 `RUNNING → EXEC_PAUSE`，执行进度为暂停。下一次显式执行请求恢复执行。失败先等其他运行组结束后进入 `PARTIAL_FAILED`；再次执行重试当前工单，成功单元不重放，后续工单仍需另行确认。
- 最后一张成功后直接 `DONE`，审批工单 `FINISHED`。运行中重复请求幂等返回；暂停后每个请求都表示新的执行确认，因此调用端不得在结果未知时盲目重试。
- 普通、Open API 与 token 只读详情增加 `executionMode`、`executionTicketOrder`（有序源工单 ID 数组）、`activeTicketId`（最近确认的工单，暂停时为刚完成或中途暂停的工单）。创建前旧发布单可能没有顺序数组。
- 工单边界暂停记录 `RELEASE_PAUSED`，`eventData.reason=TICKET_CONFIRMATION_REQUIRED`、`sourceTicketId` 为本次完成的源工单。人工中途暂停也保持 PAUSED，下次从当前未完成工单继续。

部署更新前后端并重启，启动迁移 `V202611110001__release_ticket_confirmation` 为 `dm_prod_release` 增加执行模式、顺序与当前工单字段。无需更新插件或数据库驱动。

钉钉/autoOps 调用方需主动传递此模式，并将 PAUSED / EXEC_PAUSE 视作等待下一次人工确认：保留当前流程绑定和只读链接，展示下一工单的确认入口。现有 autoOps 执行卡片点击去重和仅允许 APPROVED 的执行状态判断需要同步适配；不能在后台轮询 PAUSED 时自动调用 execute，也不能把暂停当完成或失败。此仓库未修改 autoOps。

---

*文档基于 2026-12-03 代码（main 分支）核对；字段与错误语义以服务端实现为准。*
