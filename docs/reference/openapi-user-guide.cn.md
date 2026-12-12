# CloudDM 用户级开放接口指南(Open API · 普通账号)

> 面向**普通开发/申请账号**的开放接口说明:查询数据、浏览数据源、查询工单与台账、提交和重提工单、把台账工单转为生产发布单。
> 审批、发布单确认与执行、数据源管理属于管理员/运维职责,不在本文范围(见 §8)。
> 字段级全量契约(含管理员/编排接口)见 [`openapi-reference.cn.md`](./openapi-reference.cn.md);本文只摘取普通账号可用的部分。

## 1. 适用范围与前提

| 项 | 说明 |
|---|---|
| 调用者 | 平台账号本人。主账号、子账号(含 OIDC 登录自动创建的账号)都可以 |
| 凭证 | 调用者**自己的** AK/SK,不使用登录 token |
| 最小条件 | 账号启用(`disable=0`);子账号的父账号也启用 |
| 数据范围 | 当前租户(主账号所属租户)内,且只包含调用者**被授权的数据源** |
| 基础地址 | `https://<your-host>`(部署域名) |

普通账号可用的能力:

- 在已授权数据源上同步执行查询、获取查询计划;
- 浏览已授权数据源的层级结构(环境 → 数据源 → Catalog/Schema → 表/视图);
- 查询工单、工单语句、工单详情、变更台账、生产发布单;
- 提交工单、重提工单、重试后台检查;
- 把变更台账中的合格工单转为生产发布单(与控制台「转发布单」同一套校验);
- 查询项目归属字典(提交工单时选项目组)。

> 提交/重提工单前,请按 §7「SQL 编写约束」自查;该节可直接作为 AI 生成 SQL 的约束清单。

## 2. 获取自己的 AK/SK

1. 登录控制台,进入**用户中心 → 安全**,「AccessKey / SecretKey」区块可查看与重置。
2. 该区块受权限控制:
   - 主账号、维护者直接可见;
   - 子账号需要角色包含**查看本人 AccessKey 和 SecretKey**(`RDP_PRI_USER_AK_SK_R`);重置需要 `RDP_PRI_USER_AK_SK_W`。
3. OIDC 账号首次登录自动注册时已生成 AK/SK,只是默认没有角色;需要管理员给该账号分配带上述权限的角色,或使用自定义角色勾选该权限。
4. 系统没有「管理员查看他人 AK/SK」的入口;管理员可在**管理 → 账号管理**的账号列表中对子账号执行**重置 AK/SK**,重置后无法查看新值,需由账号本人到用户中心查看。管理员重置要求 `RDP_USER_MANAGE`,且只能操作同一主账号下的子账号,操作会写入审计日志。
5. 重置后旧值立即失效,所有调用方需同步换新。AK/SK 是个人凭证,不要写进代码仓库或共享给他人。

## 3. 认证与签名

### 3.1 六个公共参数

每次请求必须携带以下 6 个参数,query string 与 header 二选一(query 优先):

| 参数 | 说明 |
|---|---|
| `AccessKeyId` | 账号的 AccessKey |
| `Signature` | 签名结果,见 §3.2 |
| `SignatureMethod` | 固定 `HmacSHA1` |
| `SignatureNonce` | 随机串(建议 UUID),每次请求唯一 |
| `Timestamp` | 请求时刻的 epoch 毫秒;客户端与服务端时钟偏差超过 ±5 分钟拒绝 |
| `BodyDigest` | 请求体实际字节的 SHA-256 小写十六进制;空 body 用空串摘要 |

空 body 的固定摘要:

```
e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855
```

**请求体上限**:所有 `/api/open/*` 请求体在过滤器层限制为 **10 MB**,超过返回 HTTP 413(响应体 `{}`,在认证之前拦截)。经 nginx 或网关调用时,确认其 `client_max_body_size` 不小于该值(例如 `64m`)。

### 3.2 签名算法

**第 1 步** 计算 BodyDigest:

```
BodyDigest = lowercase_hex(SHA-256(实际发送的请求体字节))
```

**第 2 步** 构造待签名字符串:取 `AccessKeyId`、`SignatureMethod`、`SignatureNonce`、`Timestamp`、`BodyDigest`,再加上 `HttpMethod`(实际请求方法,如 `POST`)与 `Path`(服务端收到的请求路径,不含 query,如 `/api/open/dbchange/tickets`),共七个参数。`HttpMethod`/`Path` 不需要随请求发送,客户端按自己实际发出的方法和路径参与签名,服务端从收到的请求重新推导并校验——因此签名不能换路径或方法重放。七个参数按参数名字典序排序,对 key/value 分别 percent-encode(`URLEncoder.encode(v,"UTF-8")` 后将 `+` 换成 `%20`、`*` 换成 `%2A`、`%7E` 还原为 `~`),用 `&` 连接,再对整串做同样的 percent-encode:

```
AccessKeyId=<AK>&BodyDigest=<digest>&HttpMethod=POST&Path=%2Fapi%2Fopen%2Fdbchange%2Ftickets&SignatureMethod=HmacSHA1&SignatureNonce=<nonce>&Timestamp=<epoch-millis>
```

**第 3 步** `Signature = Base64(HMAC-SHA1(stringToSign, SecretKey))`。

**第 4 步** 把 6 个参数放入 query string(或 header),body 必须与第 1 步计算摘要时**完全一致**。

### 3.3 Python 示例

```python
import base64, hashlib, hmac, json, time, uuid
from urllib.parse import quote
import requests

AK, SK = "<your-access-key>", "<your-secret-key>"
HOST = "https://<your-host>"

def pct(s: str) -> str:
    return quote(s, safe="").replace("%7E", "~")

def call(path: str, payload: dict) -> dict:
    body = json.dumps(payload, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    params = {
        "AccessKeyId": AK,
        "SignatureMethod": "HmacSHA1",
        "SignatureNonce": str(uuid.uuid4()),
        "Timestamp": str(int(time.time() * 1000)),
        "BodyDigest": hashlib.sha256(body).hexdigest(),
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
    resp = requests.post(f"{HOST}{path}", params=params, data=body,
                         headers={"Content-Type": "application/json"})
    resp.raise_for_status()
    return resp.json()

print(call("/api/open/dbchange/tickets", {"dbName": "orders_db", "page": 1, "size": 20}))
```

> 签名摘要基于哪份字节,就必须发送哪份字节。JSON 空格、键序、Unicode 转义差异都会导致 497。

### 3.4 认证错误码

签名层失败时 HTTP 状态码即错误码,响应体为 `{}`:

| HTTP | 含义 |
|---|---|
| 499 | 六个公共参数缺失(含旧版 3 参数签名) |
| 498 | `AccessKeyId` 未匹配到可用账号(不存在或已禁用) |
| 497 | 签名不符(含方法/路径与签名不一致)、时钟偏差超 5 分钟、`BodyDigest` 与实际 body 不符、`SignatureNonce` 在 5 分钟窗口内重复(重放) |

## 4. 响应信封

通过签名后 HTTP 恒为 200,业务结果看 `code`:

```json
{ "code": "1", "msg": "request success", "data": {}, "permission": true, "requestId": null }
```

| 字段 | 说明 |
|---|---|
| `code` | `"1"` 成功;业务失败通常为 `"1001"`(通用业务错误)、`"10001"`(系统异常)、`"10301"`(无权限/跨租户)、`"10302"`(数据不存在);Bean Validation 失败为 `"0"` |
| `msg` | 成功时固定为 `request success`;失败时为错误原因(已国际化) |
| `data` | 业务数据,失败时为 null |
| `requestId` | 部分接口返回的追踪 ID,排障时提供给平台方 |

Bean Validation 失败返回 `code="0"`,`msg` 是 JSON 数组字符串(如 `["ticketId is required"]`)。HTTP 成功不等于业务成功,必须检查 `code`。另外 `ledger/preview` 返回裸对象、`ledger/list` 的连接器 HMAC 模式返回裸 `{keyList,valueList}`,均无上述信封。

## 5. 权限边界

OpenAPI 以 AK/SK 为凭证,接口层不做 JWT 角色校验;查询接口在服务层仍校验角色 **`DM_QUERY_CONSOLE`**(主账号自动通过,子账号需角色包含该权限)。实际可见范围由以下规则决定:

| 规则 | 影响接口 |
|---|---|
| **租户隔离**:只能操作本租户(父账号)数据,跨租户一律 not-found/空 | 全部 |
| **数据源授权**:只能看到自己拥有任一权限的数据源;工单列表里的生产侧数据源按库映射的 PRE 侧判定(能看到预发库即可看到对应生产库的工单) | `datasource/listDs`、`detailDs`、`listLevels`/`listLeaf` 的环境与数据源层、`dbchange/tickets` |
| **查询授权**:`listLevels` 下钻到 ≥2 级、`listLeaf`、`syncQuery` 需要目标数据源的 `DM_DAUTH_QUERY`;`syncQuery` 还需按 SQL 中解析出的表/列做对象级授权 | `datasource/listLevels`(≥2 级)、`listLeaf`、`query/syncQuery` |
| **租户级只读**:台账、工单详情、语句、发布单详情按租户可见,不再按数据源过滤 | `dbchange/ledger/list`、`tickets/statements`、`tickets/detail`、`releases/detail` |
| **台账准入**:转发布单的源工单必须在台账中合格(本租户、未移出、已完成/待发布、未合并,且同一项目组) | `dbchange/releases/create-with-approval` |
| **申请人校验**:`ownerAccount` 可选,省略时申请人 = AK 绑定账号;显式传入时必须解析到本租户账号 | `tickets/submit` |
| **提交要求数据源权限**:提交人对目标数据源须拥有**任一**数据源权限(查询/变更/维护等任一即可,不要求审批或执行权限)。`PROD_DML` 按库映射的**预发侧**判定,生产数据源不单独授权;主账号与持有全局数据源授权的账号视为全部数据源有权。缺少权限返回 `AUTH_NO_AUTH_ERROR`(文案固定为「需要具备 `DM_DAUTH_QUERY` 权限」),`PROD_DML` 的映射缺预发侧时直接拒绝 | `tickets/submit` |
| **重提与重试只看工单归属**:不再重复校验数据源权限,只要求工单属于本租户、状态匹配;开放接口不强制调用者是工单申请人 | `tickets/resubmit`、`tickets/retryChecks` |

如果查询结果总是空:先确认账号是否被授予对应数据源权限(控制台「数据源 → 权限」),再看数据源是否已启用。

## 6. 接口清单

### 6.1 同步执行 SQL 查询

`POST /api/open/query/syncQuery`

在指定数据源/库上执行 SQL 或获取执行计划,HTTP 最长等待 54 秒;单条语句另有 30 秒 Statement timeout,慢语句会先被驱动取消并返回 `code="1"`。`RequestQuery` 会真实执行传入的 SQL,因此 **DML 也可通过本接口执行**;是否允许只取决于授权与规则,接口本身没有额外的只读限制。授权链路为:`DM_QUERY_CONSOLE` 角色 → 数据源 `DM_DAUTH_QUERY` → SQL 对象级授权(READ/DML/DDL 标签) → 治理 V2(当前**库**命中已启用的预发库映射时 DDL 拒绝、DML 放行;PG 按 Catalog(database) 匹配,MySQL 按库名)→ 环境只读参数 → 安全规则检查与脱敏改写。

> **注意**:角色、数据源/对象授权、治理 V2、规则检查被拒绝,以及 SQL 语法错误、对象或库不存在、连接失败等执行期失败,HTTP 均为 200 且 `code="1"`,错误在 `msgList[].entities[]`(`level=Error`),规则拦截级别在 `ruleCheckLevel`。调用方必须检查这些字段,不能只看 `code`;只有 HTTP 等待超时、执行被中断等才返回 `code="0"` 的错误信封。

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `levels` | string[] | 是 | 层级路径,自顶向下,层级数依数据源类型而定:MySQL 类为 `["<环境ID>", "<数据源ID>", "<库名>"]`,PostgreSQL 等通常为 `["<环境ID>", "<数据源ID>", "<Catalog>", "<Schema>"]`,三级 `[env, ds, database]` 也可用(未指定 schema 时默认 `public`);各级取值来自 `datasource/listLevels` 返回的 `objName`/`objId` |
| `queryType` | string | 是 | `RequestQuery` 执行查询 / `RequestPlan` 获取计划。取计划时 `queryString` 写原语句、不带 `EXPLAIN`;`RequestQuery` 发送 `EXPLAIN` 开头的语句会被拒绝并提示改用 `RequestPlan` |
| `queryString` | string | 是 | SQL,支持多条(分号分隔;SQL Server 用 `GO`) |
| `queryForce` | boolean | 否 | 规则检查告警后是否强制执行,首次建议 false |

请求示例:

```json
{
  "levels": ["1", "23", "orders_db"],
  "queryType": "RequestQuery",
  "queryString": "SELECT id, status FROM orders WHERE id = 100;",
  "queryForce": false
}
```

响应 `data`(`DmApiQueryResultVO`)要点:

| 字段 | 说明 |
|---|---|
| `script` / `original` | 实际执行 SQL(可能改写)/ 原始 SQL |
| `rewriteTags` | 改写类型标签 |
| `ruleCheckLevel` / `ruleCheckList` | 规则检查最高级别(`PASS`/`SUGGEST`/`TICKET`/`FAILURE`) / 明细 |
| `columnList` / `columnType` / `rows` / `fetchCount` | 结果集;`rows` 每行为 `{"rowId","data":[{"value","mask","error"}]}`,单元格值取 `data[i].value`,`mask=true` 表示脱敏占位 |
| `msgList` | 执行过程消息(错误、告警、控制台输出);DML 的影响行数在 `msgList[].entities[].affectedRows` |

**限制与行为**:

- 请求体上限 **10 MB**，超过返回 HTTP 413（响应体 `{}`）；`queryString` 另有 **2 MB 字符**上限，超过返回业务错误；
- 固定 `autoCommit=true`，不支持 `BEGIN/COMMIT/ROLLBACK`、`USE`、会话切换等事务控制；
- 结果固定 `PAGE_FULL` 一次性返回，默认最多 **3000 行 / 200 MB**（以部署配置 `onlineMaxRecordCount` / `onlineMaxResultSetMegaByte` 为准），超限会截断并给出 Warn；
- 仅支持 `RequestQuery` / `RequestPlan`；`queryForce=true` 只能越过建议级规则，不能越过 `FAILURE` / `TICKET`；
- 单条语句默认 **30 秒 Statement timeout**（控制台交互查询链路），`SELECT SLEEP(55)` 约 30 秒被取消并返回 `code="1"`，失败信息看 `msgList`；
- 54 秒只是 HTTP 等待上限，只有 worker 在 54 秒内没有回终态时才返回超时错误；该分支**不会取消**后台查询，也无法再取回结果；长查询请改用工单或控制台；
- 一次提交多条 SELECT 时响应只有一组 `resultId/columnList/rows`，多个结果集会混在一起；建议一次只提交一条查询。

### 6.2 数据源浏览

#### 6.2.1 数据源类型特性

`POST /api/open/datasource/dsSettings`

无请求体(BodyDigest 用空串摘要)。返回 `dsType`、`caseType`、`leftQualifier`/`rightQualifier`、`levels`、`leafExpand`,用于拼接层级路径与 SQL。

#### 6.2.2 有权限的数据源列表

`POST /api/open/datasource/listDs`

全部字段可选,多条件为「与」:

| 字段 | 说明 |
|---|---|
| `dataSourceId` | 数字 ID 精确匹配 |
| `dataSourceType` | 类型,如 `MySQL` / `PostgreSQL` / `Oracle` |
| `instanceIdLike` / `instanceDescLike` / `hostLike` | 实例 ID / 备注 / 地址模糊匹配 |

响应每行含 `envId`、`envName`、`dataSourceId`、`dataSourceType`、`instanceId`、`instanceDesc`、`host`、`version`。无权限或已禁用的数据源会被自动过滤。

#### 6.2.3 数据源详情

`POST /api/open/datasource/detailDs`

请求 `{"dataSourceId": 23}`。响应含 `id`、`dataSourceType`、`host`、`instanceId`、`instanceDesc`、`version`、`owner`、`accountName`、`lifeCycleState`、`securityType` 等(`hasPassword`/`schemaJson` 当前未赋值,恒为 false/null)。同租户但无权限时 `data` 为 null;数据源不存在返回 `code="10302"`,跨租户返回 `code="10301"`。

#### 6.2.4 层级浏览

`POST /api/open/datasource/listLevels`

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `levels` | string[] | 是(可为空数组) | 空数组 = 环境列表;1 个元素(环境 ID)= 该环境数据源;≥2 个元素逐级下钻(Catalog/Schema/表) |
| `refreshCache` | boolean | 否 | 强制刷新元数据缓存 |

请求示例:`{"levels": ["1", "23"], "refreshCache": false}`

响应每项含 `objName`(下一级 levels 取值)、`objId`、`objAlias`、`objType`(`Env`/`Instance`/`RdbCatalog`/`RdbSchema`/`RdbTable`/`RdbView`/`RdbColumn` 等)、`objAttr`。

> 环境与数据源层按“拥有任一权限”过滤;下钻到 ≥2 级需要目标数据源的 `DM_DAUTH_QUERY`,不满足时返回错误信封,而不是空列表。

#### 6.2.5 叶对象列表

`POST /api/open/datasource/listLeaf`

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `levels` | string[] | 是 | 至少 2 级(环境 + 数据源) |
| `leafType` | string | 是 | 叶对象类型码,取 `UmiTypes.typeName`(大小写不敏感)。注意是 `FUNC`、`PROC`,不是 `Function`、`Procedure`;无法识别的值返回 `code="10001"`(`unsupported leafType`)。**MySQL 族只支持 `TABLE` / `VIEW` / `TRIGGER` / `FUNC` / `PROC`**,`SEQUENCE` / `KEY` / `MATERIALIZED` / `SYNONYM` 等枚举码在 MySQL 上执行期报错(`code="10001"`),其它数据源按各自适配器能力而定 |
| `refreshCache` | boolean | 否 | 强制刷新缓存 |

响应结构同 `listLevels`;不支持查看列等对象内部结构。需要目标数据源的 `DM_DAUTH_QUERY`,不满足时返回错误信封。某一类型是否可查由数据源决定:MySQL 不支持 `SEQUENCE`(执行期报错),`FUNC`/`PROC` 视数据源实现而定,可能返回空数组。

### 6.3 工单查询

#### 6.3.1 按库名查工单

`POST /api/open/dbchange/tickets`

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `dbName` | string | 是 | 库名,匹配库映射的预发库名或生产库名 |
| `ticketType` | string | 否 | `PRE_DDL` / `PROD_DML` |
| `executedOnly` | boolean | 否 | true 只返回已执行完成的工单 |
| `page` / `size` | int | 否 | 页码(默认 1)、每页条数(默认 20) |
| `projectId` / `projectGroupId` / `unassignedOnly` | long / long / boolean | 否 | 按项目归属筛选 |

结果按调用者数据源授权过滤:没有该库所属数据源的权限时返回空列表。生产数据源不向任何账号开放直连,因此生产侧不做单独授权校验——按该库所在库映射的 PRE 侧权限判定,能看到预发库即可看到对应生产库的 `PROD_DML` 工单。

响应 `data` 每行:`projectId`/`projectName`/`projectGroupId`/`projectGroupName`、`ticketId`、`ticketType`、`approvalMode`、`ticketStatus`、`title`、`serviceName`、`dbNames`、`sqlSummary`、`execStatus`、`executedAt`、`promoted`、`releaseId`/`releaseNo`/`releaseStatus`。

#### 6.3.2 工单语句详情

`POST /api/open/dbchange/tickets/statements`

请求 `{"ticketId": 100}`。工单不存在、跨租户或不是治理 V2 工单时返回 `data: null`;治理 V2 工单没有语句组时 `groups` 为空数组。响应含工单基础信息与 `groups`:每组的 `groupId`、`pairId`、`dsId`、`dbName`、`sqlContent`、`precheckResult`、`execStatus`(`PENDING`/`EXECUTING`/`SUCCESS`/`FAILED`)、`execDetail`,以及 `execution` 执行单位视图(含 `planId`/`revision`/`units[]`,未进入执行计划时为 null)。

#### 6.3.3 工单详情(过程与事件)

`POST /api/open/dbchange/tickets/detail`

请求 `{"ticketId": 100}`。响应含基础信息、项目归属(`projectId`/`projectName`/`projectGroupId`/`projectGroupName`)、`processList`(APPROVAL/CONFIRM/EXECUTION 阶段的活动)、`events`(治理事件流水)、`releaseId`/`releaseNo`。工单不存在与跨租户都返回成功信封 + `data: null`,不区分。

### 6.4 台账与发布单

#### 6.4.1 可合并变更台账

`POST /api/open/dbchange/ledger/list`(也支持 GET)

请求字段均可选:

| 字段 | 说明 |
|---|---|
| `ticketType` | `PRE_DDL` / `PROD_DML` |
| `promoted` | false 仅未合并台账;true 仅已合并 |
| `projectId` / `projectGroupId` / `unassignedOnly` | 按项目归属筛选 |
| `pageNum` / `pageSize` | 默认 1 / 20 |

响应每行:`ticketId`、`ticketTitle`、`serviceName`、`serviceId`、`gmtCreate`、`execStatus`、`sqlSummary`、`ticketType`、`approvalMode`、`preDbs`、`prodDbs`、`promoted`、`releaseNo`、`releaseStatus`、`ghostRouted`、`dmlBatchRouted`,以及 `projectId`/`projectName`/`projectGroupId`/`projectGroupName`。只返回当前页,不返回 `total`;不返回完整 SQL 与连接凭据。

用途:查询自己租户内已进入台账、可被选择转生产发布单的工单。普通账号可直接用 §6.4.4 把其中合格的工单合并为发布单。台账按租户可见,不按数据源授权过滤。

#### 6.4.2 工单汇总预览链接

`POST /api/open/dbchange/ledger/preview`

请求 `{"ticketIds": [51, 12]}`,1~50 个不重复的正整数 ID;所有工单须属于同一项目组,且仍在未合并台账中。不满足时返回普通错误信封(`code="1001"`),`msg` 区分三种原因:

| `msg` | 原因 |
|---|---|
| `Selected tickets must belong to the same project group` | 所选工单不属于同一项目组 |
| `Selected tickets are no longer available in the ledger; refresh and reselect` | 有工单已移出台账或已合并进发布单 |
| `Ticket preview link or selection is invalid or expired` | 链接复用校验失败(同一工单集合已有失效记录等),重选后重试 |

成功时返回**原始对象**(非信封):

```json
{ "riskLevel": "高", "ticketLink": "https://<public-host>/public/release/<16位token>.html" }
```

链接为匿名只读静态页面(平台生成的 HTML 文件,公网只做静态文件服务),展示所选工单的 SQL 与状态,有效期 3 天,不创建发布单。用于把拟变更内容发给审批人查看。同一租户、同一工单集合(顺序无关)在有效期内复用同一链接,不延长有效期。返回的 16 位 token 就是后续 `releases/create-by-token` 使用的 `selectionToken`:建单成功后同一 URL 变为发布单只读页,不再生成第二个链接。旧 43 位选单链接已下线,接口不再接受。

#### 6.4.3 发布单详情

`POST /api/open/dbchange/releases/detail`

请求 `{"releaseId": 500}`。响应含 `id`、`releaseNo`、`title`、`status`(APPROVING/APPROVED/EXECUTING/PAUSING/PAUSED/REVISING/DONE/PARTIAL_FAILED/REJECTED/CANCELLED/RETURNED)、`approvalId`(发布单对应审批工单 ID)、`executionMode`/`executionTicketOrder`/`activeTicketId`、`executeStatus`(成功快照数/总数)、`executionUnitProgress`(自动成功单位数/总数)、`creatorUid`/`creatorDisplayName`、`sourceTickets`/`includedTickets`(来源/已包含工单与是否仍可合并)、`stmtGroups`(按生产库分组的 SQL 快照、执行状态与 `execution`)、`events`(事件流水)。

#### 6.4.4 转生产发布单

`POST /api/open/dbchange/releases/create-with-approval`

把变更台账中的合格工单合并为一张生产发布单，并**发起审批流程**（External 通道时下发钉钉审批，与控制台「转发布单」一致）。普通账号即可调用，与服务层走同一套校验；接口层不做角色校验。

> 审批流程已由外部（钉钉连接器 / autoOps）创建的场景，继续使用 `releases/create`（reference §4.12）：该入口不会再次发起钉钉流程，出站状态直接记 `STARTED`。用户 / skill 场景请使用本节接口。

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `ticketIds` | long[] | 是 | 源工单 ID,取自 `ledger/list`;重复 ID 自动去重 |
| `creatorAccount` | string | 否 | 创建者平台账号,缺省为调用者本人;填写时必须是本租户账号 |
| `title` | string | 否 | 发布单标题,缺省自动生成 |
| `changeDesc` | string | 否 | 变更说明,≤2048 字;External 审批通道必填 |
| `executionMode` | string | 否 | `AUTO`(默认,按执行链自动推进)/ `PER_TICKET_CONFIRM`(按源工单创建时间逐单执行,每次执行请求只确认一张工单) |
| `publicLinkToken` | string | 否 | 16 位大小写字母及数字 token,传入后在建单事务内绑定该发布单,用于生成生产发布单临时只读链接(见 reference §4.15a) |

审批通道为 External 时，调用者还须具备钉钉 userId/deptId；Internal 通道不发起钉钉流程，走平台内审批。请求体中的 `skipOutbound` 在本入口被忽略。

请求示例:

```json
{
  "ticketIds": [100, 101],
  "title": "2026-12-01 生产发布",
  "changeDesc": "业务需求 #1234",
  "executionMode": "AUTO"
}
```

准入校验(任一不满足即返回非 `"1"` 的业务错误代码,`msg` 说明具体工单/原因):

- 工单属于调用者租户,且未被管理员移出变更台账;
- `PRE_DDL`:工单已完成,且全部语句组执行成功;
- `PROD_DML`:审批模式为 `VIA_RELEASE`,工单处于待发布(`WAIT_RELEASE`),且语句组全部为 `PENDING`;
- 语句组未合并进其他发布单;关联库映射存在且启用;
- 同一发布单内的工单须属于同一项目组。

合并顺序按源工单创建时间排列。响应 `data`:`releaseId`、`releaseNo`、`ticketId`(发布单对应的审批工单 ID)。

创建后发布单状态为 `APPROVING`(审批中)。审批通过后的确认与执行属于运维职责(§8)。

> 本接口会发起审批流程:External 通道下发钉钉审批(申请人须具备钉钉 userId/deptId,`changeDesc` 必填);Internal 通道走平台内审批。若调用方已在外部创建过钉钉流程(桥接/autoOps 场景),应改用 `releases/create`,避免重复发起。

#### 6.4.5 撤销发布单

`POST /api/open/dbchange/releases/cancel-with-approval`

撤销通过 §6.4.4 创建、审批流程尚在进行中的发布单；本地终止的同时会通知钉桥撤销对应的钉钉审批流程,避免钉钉侧仍挂着一条已撤销的审批。控制台发布单详情页的「撤销发布单」按钮与本节接口行为一致。

发布单处于 `APPROVING` 或 `APPROVED`（含「待确认」阶段）时都还可以撤销；但只要**执行已经开始**（存在执行历史，已经对生产产生变更），就不允许再从 SQL 平台撤销，需按发布单的失败处理流程继续。

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `releaseId` | long | 是 | 发布单 ID(来自 §6.4.3 详情或建单响应) |
| `reason` | string | 否 | 撤销原因,写入审批单；缺省为 `Cancelled by <uid>` |

请求示例:

```json
{ "releaseId": 500, "reason": "需求取消,不再发布" }
```

权限:发布单**创建人**、主账号或维护者;其他账号返回 `GOV_OPEN_RELEASE_CANCEL_FORBIDDEN`。跨租户按发布单不存在处理。

前置状态:发布单 `APPROVING` / `APPROVED`,审批仍在 `WAIT_APPROVAL` / `WAIT_CONFIRM` / `WAIT_EXEC`,且**没有任何执行记录**;否则返回 `GOV_OPEN_RELEASE_TERMINATION_INVALID`,不做任何变更。已开始执行或已结束的发布单请按 §8 联系运维处理。

成功响应 `data` 为 `null`。撤销后发布单状态为 `CANCELLED`,语句快照被清理。外部钉钉流程的撤销是尽力而为:若钉桥不可用,本地撤销仍然生效并记录告警,可稍后重试或由管理员补发。

> 与 `tickets/cancel` 的区别:`tickets/cancel` 用于外部编排引擎回传撤销结果,不会主动通知钉桥;本接口面向「审批流程由 DBMS 发起」的用户场景,会主动撤销钉钉流程。

### 6.5 提交与重提工单

#### 6.5.1 提交工单

`POST /api/open/dbchange/tickets/submit`

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `ownerAccount` | string | 否 | 申请人**平台账号**。省略时申请人 = AK 绑定的账号;显式传入表示代他人提交,必须是本租户账号 |
| `ticketType` | string | 是 | `PRE_DDL`(预发 DDL)/ `PROD_DML`(生产 DML) |
| `ticketTitle` | string | 是 | 工单标题 |
| `groups` | array | 是 | 每组 `{pairId, sqlContent}`;`pairId` 为库映射(数据库映射)ID,可调用 §6.6.1 的 `dbchange/pairs` 查询,或在控制台「数据库映射」页面查看 / 向管理员获取;`sqlContent` 可多条语句 |
| `projectGroupId` | long | 是 | 项目组/产品线 ID,从 `ownership/list` 获取 |
| `description` | string | PROD_DML 必填 | 变更说明,≤2048 字 |
| `approvalMode` | string | 否 | `PRE_DDL` 只能 `DIRECT`(省略即默认,`VIA_RELEASE` 会被拒绝);`PROD_DML` 可选 `DIRECT`(预检通过后自动创建单工单发布单,要求该环境已开启外部审批且**申请人**有钉钉身份)或 `VIA_RELEASE`(仅进入台账待发布池) |
| `submissionKey` | string | 否 | ≤64 字符,同一提交重试复用;同键不同内容会被拒绝 |

请求示例:

```json
{
  "ownerAccount": "zhangsan",
  "ticketType": "PROD_DML",
  "approvalMode": "VIA_RELEASE",
  "ticketTitle": "orders 表数据修正",
  "description": "业务需求 #1234",
  "projectGroupId": 11,
  "groups": [
    { "pairId": 1, "sqlContent": "UPDATE orders SET status = 2 WHERE id = 100;" }
  ]
}
```

响应 `data`:`ticketId`、`bizId`、`ticketStatus`(通常 `PRECHECK_PENDING`)、`ticketType`。

> 提交成功只代表受理。SQL 预检与风险评估由后台完成;失败时工单为 `PRECHECK_FAILED`,此时不能审批、执行或进入台账。

#### 6.5.2 重提工单

`POST /api/open/dbchange/tickets/resubmit`

前置状态:`REVISION` 或 `PRECHECK_FAILED`。成功仅代表后台检查已受理,返回 `PRECHECK_PENDING`。

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `ticketId` | long | 是 | 工单 ID |
| `groups` | array | 是 | 首次预检失败:`{groupId, sqlContent}`;执行失败修订:`{groupId, expectedRevision, resumeFromUnitId, replacementSql, replacementUnits}` |
| `reason` | string | 否 | 修订说明 |
| `rollBackSql` | string | 否 | 回滚 SQL,为空时系统生成模板 |
| `groups[].replacementUnits` | string[] | 执行失败修订必填 | 按行编辑的完整执行单位,拼回后须与 `replacementSql` 完全一致;只有确认剩余语句全部放弃时才显式传空数组 `[]` |

> 执行失败修订**必须显式传 `replacementUnits`**。`replacementSql` 非空而缺少该字段时接口直接拒绝(`GOV_REVISION_UNITS_REQUIRED`),不会再按空数组清空整组。只有确认剩余语句全部放弃时才显式传空数组 `[]`,此时组被移除并记录 `WHOLE_GROUP_REMOVED`。
>
> 修订已提交部分批次的 DML 分批(`batchesDone > 0`)或结局未裁决(`unresolvedIntent`)的分组时,`resubmit` 在受理阶段同步返回 `GOV_TICKET_V2_DML_BATCH_REVISION_UNSAFE` / `GOV_TICKET_V2_DML_BATCH_RESOLUTION_REQUIRED`,不会入队,也不会退化为泛化的执行状态错误。

> 执行失败(`EXEC_FAIL`)后不能直接重提:先调 `POST /api/open/dbchange/tickets/return`,请求 `{"ticketId":100,"reason":"..."}`,把工单置为 `REVISION`。该命令不执行 SQL,前置状态为 `EXEC_FAIL`,或 `WAIT_EXEC` 且至少一个语句组 `FAILED`,且语句未合并进生产发布单。

请求示例(首次预检失败):

```json
{
  "ticketId": 100,
  "groups": [ { "groupId": 201, "sqlContent": "UPDATE orders SET status = 2 WHERE id = 100 AND deleted = 0;" } ],
  "reason": "补充删除标记过滤"
}
```

> 执行失败后的修订涉及执行单位版本与后缀边界,详细规则见
> [`sql-execution-unit-implementation.md`](../governance/sql-execution-unit-implementation.md)。
>
> 被自动路由为 DML 分批(`DML_BATCH`)的组执行失败后同样返回 `execution`(`revision` / 失败单位 / `resumeFromUnitId`),修订会锁定已成功前缀、只重跑失败语句及后缀。若失败的分批已提交过批次(`batchesDone > 0`)或结果未知(窗口崩溃),`execution` 仍会返回,但 `resubmit` 在受理阶段同步拒绝并给出 `GOV_TICKET_V2_DML_BATCH_REVISION_UNSAFE` / `GOV_TICKET_V2_DML_BATCH_RESOLUTION_REQUIRED`,不会退化成泛化的执行状态错误:前者请先核对数据后改用重试或新工单,后者先用 `retryGroup` 携带 `dmlBatchResolution` 人工裁决。
>
> 预检阶段会用数据库 EXPLAIN 校验语句可执行性:列/表不存在、语法错误等数据库明确拒绝的语句直接 `PRECHECK_FAILED`,不会再回退到按表规模路由到执行阶段才失败。

#### 6.5.3 重试后台检查

`POST /api/open/dbchange/tickets/retryChecks`

请求 `{"ticketId": 100}`,前置状态 `PRECHECK_FAILED`。复用最近一次受理的 SQL 与修订边界,不重新创建工单;成功返回普通信封(无 data),工单回到 `PRECHECK_PENDING`。修改 SQL 请用 `tickets/resubmit`。

### 6.6 项目归属字典

`POST /api/open/dbchange/ownership/list`

请求体可为空或 `{}`,两者都能调用;签名时 `BodyDigest` 必须按**实际发送的字节**计算(空 body 用空串摘要,`{}` 用 `{}` 的摘要)。返回:

```json
{
  "projects": [ { "id": 1, "code": "proj-a", "name": "灵启项目", "enabled": true } ],
  "groups":   [ { "id": 11, "projectId": 1, "code": "line-a", "name": "产品线A", "enabled": true } ]
}
```

提交工单时 `projectGroupId` 取 `groups[].id`;停用项不能用于提交。

#### 6.6.1 库映射查询(取 `pairId`)

`POST /api/open/dbchange/pairs`

只读,与提交时的校验使用同一段逻辑(同租户数据源、仅启用映射、归属匹配、`side=PRE` 时要求预发端完整),**查得到的映射就是提交可接受的映射**。

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `projectGroupId` | long | 是 | 来自 `ownership/list` 的 `groups[].id` |
| `projectId` | long | 否 | 交叉校验;省略时由服务端按组反查,与组不匹配报 `OWNERSHIP_FILTER_CONFLICT` |
| `side` | string | 否 | `PRE` / `PROD`;不传表示两侧都要。传 `PRE` 会排除未配置预发端的映射 |

响应每行:`id`(即 `groups[].pairId`)、`preDsId`/`preDbName`/`preEnvName`、`prodDsId`/`prodDbName`/`prodEnvName`/`prodEnvId`、`status`/`remark`、两级归属快照。

返回空数组通常意味着归属选错或映射未配置预发端,不是权限问题。映射删除重建后 `id` 会变化,**不要缓存 `pairId`**,每次提交前重新查询。

### 6.7 POC DDL 同步

`POST /api/open/pocsync/execute`

用于执行一张**项目组 POC 发布单**。POC 发布单按项目组划分，由生产发布语句执行成功后的钩子创建：某项目组的发布语句成功且生产库存在启用的 POC 映射时，系统自动为该组开一张在途单并持续追加后续语句，直到这张单被执行；执行后该组再产生语句会再开新单。POC 发布单收集的是生产发布单的**整组语句快照**，语句明细里的 `sqlContent` 包含 DML，不是只筛 DDL 后的文本。调用本接口后，系统按采集顺序把该单中的纯 DDL 执行到该生产库映射的全部 POC 目标。典型用法是服务发版时按项目组触发。

接口只负责**触发**：执行异步进行，响应 `data` 返回被执行的发布单 ID，不等待执行结束。结果通过下方查看接口读发布单状态、语句与逐目标结果，不要以接口返回成功判断同步完成。传 `projectGroupId` 时返回该组第一张被领取的发布单 ID，其余发布单用 `pocsync/releases` 查看。

**权限**：用主账号或维护人的 AK/SK 调用；普通子账号即使有数据库权限也会被拒绝（返回 `code != "1"`，`msg` 为 `POC sync requires an administrator account`）。控制台「执行」按钮与本接口是同一实现，暂停 / 暂停后继续在控制台操作。

**请求字段**：

| 字段 | 类型 | 说明 |
|---|---|---|
| `releaseId` | number | POC 发布单 ID；与 `projectGroupId` 二选一 |
| `projectGroupId` | number | 项目组 ID；与 `releaseId` 二选一，由后端依次执行该组全部未完成发布单（`COLLECTING / READY / PARTIAL`） |

```json
{ "projectGroupId": 12 }
```

`releaseId` 与 `projectGroupId` 至少填一个，同时填写时以 `releaseId` 为准。

**同步规则**：

- 发布单不按固定时间生成，由生产执行钩子按项目组懒创建；同组同时只有一张在途单，未执行前语句持续追加；
- 执行时该单进入 `EXECUTING` 并释放该组在途标记，之后该组新的生产语句会开一张新单；
- 执行开始时先把整张单的全部语句拆分为执行单元，再按单元执行；只有纯 `DDL` 单元真正执行；`DML` 单元记 `SKIPPED / DML`，`DDL + DML` 混合单元记 `SKIPPED / MIXED_STATEMENT`；语句行 `status=SUCCESS` 表示该组 DDL 单元成功，不代表 DML 被重放；
- 发布单内按采集顺序执行，语句内按拆分顺序；同一生产库映射的多个 POC 目标逐目标记录成功，再次触发只补未成功的目标；
- 遇错即停；修复 POC 后再次调用从失败处继续，已成功目标不重跑；
- `DONE` 的发布单拒绝重复执行，`EXECUTING` 的发布单拒绝并发执行；控制台暂停后的 `PAUSED` 单需用 `releaseId` 显式续跑（按项目组批量执行不会恢复暂停单）；
- 目标库不能是已启用预发库映射（`dm_db_pair` pre 侧）的库；
- 执行身份是租户主账号，走控制台同一条执行与审计链路，POC 环境的安全规则仍然生效；
- POC DDL 不受控制台交互查询 30 秒超时限制，每条语句按 `pocSyncStatementTimeoutSeconds`（默认 1800 秒）执行；超过该时长会失败并停止，可在系统配置中调整。

发布单、语句、拆分单元和逐目标结果通过控制台 `pocSync/release/list|stmts|units|targets` 查看；结构差异通过 `pocSync/patrol/runs|items` 查看。

**查看不限制权限**：任何 AK/SK 账号都可以用以下查询接口读取本租户的 POC 发布单和巡检结果，只有执行类接口要求主账号 / 维护人。执行后的发布单状态用 `pocsync/releases` 查询：传 `releaseId` 返回该单（用于轮询状态），也可按 `projectGroupId` / `statusScope` 查列表。

| 接口 | 请求字段 | 说明 |
|---|---|---|
| `POST /api/open/pocsync/releases` | `releaseId`（查单张 / 轮询状态）、`projectGroupId`、`statusScope`（`OPEN` / `CLOSED`）、`limit` | 发布单列表（含归属项目） |
| `POST /api/open/pocsync/release/stmts` | `releaseId`、`limit` | 发布单语句明细（含添加时间） |
| `POST /api/open/pocsync/patrol/runs` | `page`、`limit` | 巡检记录 |
| `POST /api/open/pocsync/patrol/items` | `runId`、`bindingId`、`page`、`limit` | 巡检差异明细（分页，`limit` 最大 200） |

> 以上查询接口的 `data` **都是数组**，按数组取第一条；`release/stmts` 每行含 `pocReleaseId`、`releaseId`、`releaseStmtId`、`sourceTicketId`、`prodDbName`、`prodDsId`、`status`、`executedAt` 和整组 `sqlContent`。POC 目标数据源不一定出现在 `datasource/listDs` 中，直连核对 POC 库需要 POC 环境的数据源权限或在控制台查看。
>
> `pocsync/releases` 返回的发布单字段（按 `id` 倒序，不分页）：`id`、`releaseNo`（`POC-G<项目组ID>-<时间戳>`）、`projectId` / `projectName`、`projectGroupId` / `projectGroupName`、`status`、`createdBy`（钩子创建为 `SYSTEM`）、`startedAt` / `finishedAt`（epoch 毫秒，未开始 / 未结束为 `null`）、`error`（`PARTIAL` 时的失败汇总，暂停 / 成功为 `null`）、`gmtCreate` / `gmtModified`。`statusScope=OPEN` 返回 `COLLECTING / READY / EXECUTING / PAUSED / PARTIAL`，`CLOSED` 返回 `DONE / CANCELLED`；`activeKey`、`periodStart`、`periodEnd` 是内部 / 保留字段，正常使用不需要。完整字段表见《OpenAPI 接口参考》5.3.1。

执行中出现报错时，由管理员在控制台处理：可修改（单条 DDL）或删除失败的执行单元，操作后发布单自动续跑；也可对整条失败语句重试、标记已存在或忽略后重新触发执行。暂停 / 继续在控制台操作（`release/pause`、`release/execute`），OpenAPI 只提供 `pocsync/execute` 触发，不提供暂停 / 单元修改入口；普通账号可查看错误与处理结果，但不能操作。

## 7. SQL 编写约束(提交前自查)

> 本节可直接发给业务同学,或作为 **AI 生成工单 SQL 的约束清单**。核心原则:只写目标库方言的 DDL/DML/SELECT,用半角符号,不依赖会话状态,DDL 与 DML 分开,DML 带可走索引的 WHERE,语句尽量幂等。

### 7.1 会导致预检不通过(提交即被拒)

| 写法 | 原因与改法 |
|---|---|
| **全角标点或全角空格**(`；` `，` `（` `）` `“”` `‘’` `、` `。` 等)出现在字符串、反引号、注释之外 | 平台默认按行/列直接拒绝。代码部分只用半角 ASCII,中文只放在字符串字面量或注释里 |
| **会话变量与会话控制**:`SET @x`、引用 `@x`、`SET NAMES`、`USE db`、`LOCK TABLES`/`UNLOCK TABLES`、`SQL_CALC_FOUND_ROWS`、`CREATE/DROP TEMPORARY TABLE` | 平台不保留会话状态,直接拒绝。改为字面量;库由工单的库映射决定,不需要 `USE` |
| **会话函数**:`LAST_INSERT_ID()`、`ROW_COUNT()`、`FOUND_ROWS()`、`CONNECTION_ID()`、`GET_LOCK()`/`RELEASE_LOCK()`(事务外) | 执行单元可能换会话重试,取值不可复现。不要依赖上一条语句的返回值;需要 ID 时先查好再写成字面量 |
| **存储程序与流程控制**:`CREATE PROCEDURE/FUNCTION/TRIGGER/EVENT`、`CALL`、`BEGIN...END` 块、`IF`/`LOOP`/`WHILE`/`DECLARE`、游标、动态 SQL、`DELIMITER` | 执行单元按单条语句拆分执行,存储程序与流程控制无法拆分。拆成独立的 DDL/DML 逐条提交(事务用的 `BEGIN;...COMMIT;` 另见下一条) |
| **非法事务写法**(MySQL 执行单元):嵌套 `BEGIN`、只有 `COMMIT`/`ROLLBACK`、`BEGIN` 未闭合、`SAVEPOINT`/`RELEASE SAVEPOINT`/`XA`/`START TRANSACTION READ WRITE`、事务内放 DDL | `BEGIN...COMMIT` 内只允许 `INSERT`/`UPDATE`/`DELETE`/`SELECT`。尽量不写事务;确需事务时只包 DML/SELECT |
| **同组混用事务与大语句**:组内有大表 `ALTER` 或大 `UPDATE`/`DELETE` 被自动路由(gh-ost/DML 分批),同时又写了 `BEGIN...COMMIT` | 路由后的语句不在原会话执行,整组事务无法保证。把事务组与大表变更拆成不同工单/不同语句组 |
| **只有元数据查询或只有事务控制**:整单只有 `SHOW ...`/`DESC`/`DESCRIBE`,或只有 `BEGIN;COMMIT;` | 必须至少包含一条 DDL/DML/SELECT;`SELECT` 本身属于 DML,可以单独成单 |
| **工单类型不符**:`PROD_DML` 中出现 DDL | `PROD_DML` 只能包含 DML(含 `SELECT`);DDL 走 `PRE_DDL`,`PRE_DDL` 可以 DDL+DML 混合 |
| **库映射没有预发侧**:提交 `PROD_DML` 时提示映射缺少预发侧 | `PROD_DML` 只支持预发↔生产成对的映射;权限按映射的预发侧判定,只有生产侧的映射没有可校验依据。先补齐预发库映射再提交 |
| **无法解析 / 方言错误**:语法不完整、使用其他数据库的方言、多条语句之间缺少分号 | 按目标库方言编写,一条语句一个分号;多语句分组内按顺序逐条写 |
| **命中安全规则**:平台「安全规则」中配置为 `FAILURE`/`TICKET` 的规则 | 规则按数据源配置,常见有表/列必须有注释、建表必须有主键、命名与关键字限制、`VARCHAR` 长度上限、禁用 `zerofill` 等(以环境实际配置为准)。按预检提示改写 |
| **大 DML 无键**(MySQL 8.0+ / PostgreSQL 15+):单表 `UPDATE`/`DELETE`(带 WHERE,无 `ORDER BY`/`LIMIT` 等)预估影响行数 ≥ 大表阈值(默认 100 万行,可配置),且目标表没有主键/非空唯一键 | 直接拒绝。先给表补主键/唯一键,或用唯一键范围分批、把单条影响行数降到阈值以下 |
| **空 SQL / 只有注释** | 至少一条完整可解析语句 |

### 7.2 能通过预检但执行容易失败的写法

| 风险写法 | 改法 |
|---|---|
| **对象或依赖错误**:表/列/索引名拼写错误、引用本次尚未创建的对象、外键引用未先建的表、删除仍被引用的对象 | 提交前核对真实结构;组内按「建表/加列 → 建索引 → 加外键」顺序,删除按相反顺序 |
| **MySQL DDL 硬限制**:`AUTO_INCREMENT` 列不是键(报 1075)、一个表多个 `AUTO_INCREMENT`、索引总长度超过 InnoDB 上限(DYNAMIC 行格式 3072 字节,`utf8mb4` 长字符串列需前缀索引)、分区表唯一键未包含分区列、外键列类型/字符集不一致、标识符超过 64 字符 | 参考已有表结构生成;长字符串列建索引时加前缀长度,避免在 `VARCHAR(255) utf8mb4` 上直接建全文索引 |
| **大表 DDL**:大表(默认 1000 万行,可配置)`ALTER` 在表无主键/唯一键或数据源走 SSH/SSL 时不会自动走 gh-ost,直连执行可能长时间锁表甚至超时 | 大表加索引使用 `ALTER TABLE ... ADD INDEX`(可被 gh-ost 接管),不要用独立 `CREATE INDEX`;确保表有主键/唯一键 |
| **大 `UPDATE`/`DELETE` 写法不受分批支持**:多表、无 WHERE、`SET` 中含子查询、`ORDER BY`/`LIMIT`、CTE、`PARTITION` 子句、索引提示 | 只有单表 + WHERE + 无上述写法的语句才会自动按主键分批;否则整条执行,锁范围大、易超时。改为单表、按主键/唯一键条件分批 |
| **WHERE 写错或漏写** | 预检只做 `EXPLAIN` 估算,不校验语义。先执行同条件 `SELECT COUNT(*)` 确认影响行数,再提交 `UPDATE`/`DELETE` |
| **不可重复执行**:普通 `INSERT` 撞唯一键、`UPDATE balance = balance - 10` 这类增量、依赖上一条生成的自增 ID、`CREATE TABLE`/`DROP TABLE` 不带 `IF [NOT] EXISTS` | 执行失败后修订/重试会重新执行未成功的语句。使用 `INSERT ... ON DUPLICATE KEY UPDATE`/`INSERT IGNORE`、写绝对值、幂等 DDL;确认 `DROP` 的业务语义后再加 `IF EXISTS` |
| **写死环境信息**:预发库名前缀、内网地址、账号、固定时间、某个环境的自增 ID | 表名不写库名(由库映射定位目标库);生产会回放同一份 SQL 文本,环境相关值不要写死在语句里 |
| **顺序依赖或跨库依赖**:同组语句依赖前一条的执行结果;跨库变更分散在不同工单/发布单 | 同组按顺序执行,一条失败后续不再执行;发布单会按源工单创建时间与生产库重新排列。一个工单内保持自包含,跨库变更分开建单并约定执行顺序 |
| **数据边界**:超长字符串、非法日期(如严格模式下的 `'0000-00-00'`)、emoji 写入非 `utf8mb4` 列、数值溢出、向 `NOT NULL` 列写 `NULL` | 按目标列的类型、长度与字符集生成;必要时先用 `SELECT` 验证数据形状 |
| **大事务长时间持锁**:一个事务里包大量更新或复杂多表操作 | 缩短事务;按主键顺序更新,减少死锁概率 |

> 7.1 中「执行单元」「事务」「大 DML 分批」的规则适用于 MySQL 数据源;PostgreSQL 15+ 同样启用大 DML 无键拒绝。其他数据源没有执行单元限制,但通用预检规则与数据库自身限制仍然生效。

### 7.3 给 AI 的提示词模板

把下面这段作为生成 SQL 的硬约束(按目标数据库方言替换 MySQL 字样):

```text
请生成可直接提交到变更工单的 MySQL 8 SQL，并遵守：
1. 只输出目标库方言的 DDL/DML/SELECT；不要存储过程、函数、触发器、事件、CALL、动态 SQL。
2. 全部使用半角标点，不使用全角符号或全角空格。
3. 不使用 SET/USE/LOCK、临时表、会话变量和 @变量，
   不调用 LAST_INSERT_ID()、ROW_COUNT()、FOUND_ROWS()、CONNECTION_ID()、GET_LOCK() 等会话函数。
4. 不手写事务；如必须，只用 BEGIN/COMMIT 包裹 INSERT/UPDATE/DELETE/SELECT，且事务内不能有 DDL。
5. PROD_DML 只包含 DML；DDL 单独作为 PRE_DDL，DDL 与 DML 不混在同一个 PROD_DML 工单里。
6. 表名不写库名前缀，不写死预发库名、地址、账号或某个环境的 ID。
7. UPDATE/DELETE 必须带 WHERE，条件尽量落在主键/唯一键上；
   大表更新按主键区间拆成多条可重复执行的语句，单条影响行数控制在大表阈值以内。
8. 语句尽量幂等：INSERT 使用 ON DUPLICATE KEY UPDATE 或 INSERT IGNORE；
   DDL 使用 IF EXISTS / IF NOT EXISTS（先确认业务语义允许）。
9. 避免 AUTO_INCREMENT 列无键、索引超长、外键类型/字符集不一致、向 NOT NULL 列写 NULL 等执行错误；
   建表/加列时带上主键与注释，命名符合平台安全规则。
10. 输出前逐条自查：可被解析、无全角字符、无会话依赖、对象与列存在、语句顺序满足依赖关系。
```

## 8. 不在本文范围的接口

以下动作属于管理员/运维职责,普通账号文档不展开,字段级契约见 [`openapi-reference.cn.md`](./openapi-reference.cn.md):

- 工单审批通过、拒绝、撤销、退回、触发执行;
- 生产发布单的重提、退回、确认、执行(创建见 §6.4.4,撤销见 §6.4.5,普通账号可用);
- 执行单元结果核实与失联恢复;
- 数据源删除、备注修改、连接账号密码更新、扩展配置读写。

以上能力请联系发布管理员或运维负责人处理;创建发布单本身是普通账号权限,直接用 §6.4.4 即可。

## 9. 常见问题

| 现象 | 排查 |
|---|---|
| 用户中心看不到 AK/SK | 账号角色缺少「查看本人 AccessKey 和 SecretKey」;联系管理员分配角色 |
| 497 签名错误 | 核对 BodyDigest 是否对实际发送字节计算;待签名字符串是否做了两次 percent-encode;SK 是否正确;时钟是否同步 |
| 498 用户不存在 | AK 不存在,或账号/父账号已禁用 |
| 499 参数缺失 | 6 个公共参数未全部携带(query 与 header 不要混用一半) |
| `listDs` 返回空 | 账号没有被授予任何数据源权限,或数据源已禁用 |
| `tickets` 查询为空 | 按数据源授权过滤;生产库的工单按库映射的 PRE 侧判定,确认库名与已授权的数据源/预发库匹配 |
| 提交工单提示项目组无效 | `projectGroupId` 取自 `ownership/list`,且必须是启用状态 |
| 提交工单提示库映射无效 | `pairId` 是库映射(数据库映射)ID,不是数据源 ID;在控制台「数据库映射」中确认或向管理员获取 |
| 提交后一直 `PRECHECK_PENDING` | 后台预检尚未完成,稍后通过 `tickets/detail` 查询;失败则用 `tickets/statements` 看 `precheckResult` |
| 转发布单被拒 | 按 `msg` 定位工单:需本租户、未移出台账、PRE_DDL 已全部执行成功或 PROD_DML 处于 `WAIT_RELEASE` 且语句为 `PENDING`、未合并过、同一项目组 |
| 发布单一直 `APPROVING` | 等待审批。若平台审批通道为 External 且由普通账号直连调用,不会自动发起外部审批,需联系运维或改由审批桥接创建 |
| 预检提示全角字符 | 按提示的行列位置,把全角标点/空格改为半角;中文只保留在字符串或注释里 |
| 预检提示「执行计划结构不支持」 | 按 §7.1 检查事务、会话控制、存储程序或会话函数写法 |
| 预检提示「无可用主键/非空唯一键」 | 目标表缺少主键/唯一键且 DML 超过大表阈值,见 §7.1「大 DML 无键」 |