# 钉钉连接器台账查询

OpenCDM 直接为钉钉连接器提供台账候选项；autoOps 无需转发查询。台账资格、租户隔离、来源占用校验与发布单创建仍由 OpenCDM 负责。

## 后台配置与部署

管理 → 审批引擎 → 钉钉连接器台账查询：

- `dingOaLedgerApiSecret`：与钉钉连接器配置一致的 API Secret，加密保存，不回显；与出站桥接 `dingBridgeAuthToken` 独立。
- `dingOaLedgerAccessKey`：平台查询服务账号的 AccessKeyId，用于确定身份与租户，不使用该账号的 SecretKey 验证连接器签名。账号或其主账号禁用时拒绝访问。
- 两项任一为空，HMAC 查询不可用；不依赖出站桥接开关。保存后下一次请求读取配置，无需重启。

本次需要更新前后端并重启，无需更新插件或数据库驱动。工单集合只读链接统一使用 16 位 token，由启动升级 `V202612050002__release_token_ticket_selection` 增加选单字段，并由 `V202612050003__drop_ticket_selection_link` 删除旧 43 位选单表；连接器配置继续通过现有配置表保存。

公网反向代理只需精确开放 `/api/open/dbchange/ledger/list` 与 `/api/open/dbchange/ledger/preview` 两个 HMAC 查询接口，用于钉钉连接器取候选工单和生成选单链接；HMAC 不授权 `/releases/create`、approve、confirm、execute 等其他接口。**公网只读页不再需要任何后端接口**：发布单页与选单预览页都是平台渲染的静态 HTML，由独立的公网静态 server 从快照目录读取，该 server 不配置 `proxy_pass`、不代理 `/api/`、也不托管 SPA。将审批引擎中的公网地址配置为该静态站点的 HTTPS 域名，详情见[内网部署 §7.5](../guides/intranet-deployment.cn.md#75-公网只读快照部署)。源站内部管理及其他命令接口按原有网络范围访问。

## 签名

与 autoOps `dingOA.go` 的 `BearerAuthMiddleware` 一致：

```text
X-Ddpaas-Signature-Timestamp: <epoch 毫秒时间戳>
X-Ddpaas-Signature: Base64(HMAC-SHA256(key=UTF8(apiSecret), message=UTF8(timestamp)))
```

使用标准 Base64，保留 `+`、`/`、`=`，不要使用 Base64URL；签名的是请求头时间戳原文，无换行。允许客户端时钟前后偏差 15 分钟；不记录签名头或密钥。该兼容协议只签时间戳，不签路径、查询参数或请求体，没有 nonce 去重；同一签名在有效时间窗内可以重复用于授权的查询和只读链接获取。通过 HTTPS 传输，服务端将此签名严格限制在台账 GET/POST 查询以及 POST 工单集合预览两个路由。

缺少签名头、错误签名、无效/过期时间戳或账号不可用返回 HTTP 403；未配置密钥或绑定账号返回 HTTP 503。只要任一 `X-Ddpaas-*` 签名头存在，就按连接器认证，不会在签名失败后降级到 AK/SK。完全不带这两个头时，保留原有 AK/SK 认证和完整台账响应。

## 请求与响应

```http
GET /api/open/dbchange/ledger/list?projectName=灵启项目&projectGroupName=订单产品线&involvesDatabaseChange=true
```

同路径支持 POST JSON：

```json
{"projectName":"灵启项目","projectGroupName":"订单产品线","involvesDatabaseChange":"是"}
```

| 参数 | 说明 |
|---|---|
| projectName | 主项目名称，涉及数据库变更时必传 |
| projectGroupName | 项目组/产品线名称，涉及数据库变更时必传，仅在指定主项目下匹配 |
| involvesDatabaseChange | 必传，`true/false` 或 `是/否`；JSON 布尔值或字符串均可 |

名称去除首尾空白后，与管理后台当前配置的名称精确匹配（区分大小写，不按编码或历史工单名称匹配），GET 参数需做 URL 编码。不同主项目允许有同名项目组；主项目名称或该主项目下的项目组名称无法唯一确定时返回业务错误。名称改动后，发起端需同步使用新名称。HMAC 连接器使用名称确定范围，传入的 `projectId/projectGroupId` 不参与筛选；原有 AK/SK 查询保留 ID 筛选契约。

返回包含两个数组的对象，不包含 `success/data` 信封：

```json
{
  "keyList": ["104", "105"],
  "valueList": ["新增订单索引", "修正订单历史数据"]
}
```

`keyList` 是原工单 ID 字符串数组，以免大整数在表单中丢失精度；`valueList` 是工单标题数组。两个数组长度相等，`keyList[i]` 与 `valueList[i]` 始终属于同一工单，保持台账候选顺序，不单独排序或去重。同名工单不会合并，后续必须提交选中的工单 ID，不能按标题识别。返回匹配项目及项目组的全部候选，不按原接口默认 20 条分页；调用方的 pageNum/pageSize、ticketType、promoted、unassignedOnly 不改变连接器候选范围。列表包含符合资格的预发 DDL 和生产 DML，排除已被发布单占用的来源。

`involvesDatabaseChange=false` 或 `否` 直接返回 `{"keyList":[],"valueList":[]}`，无需项目参数，也不会解析名称或查询台账。名称有效但无符合条件的台账时同样返回两个空数组。缺少/非法决策、缺少名称、名称不存在或存在歧义时按项目标准业务错误返回，连接器应检查业务错误响应，不能将其作为候选对象解析。

## 签名示例

Python 示例只打印临时签名，不应将实际 API Secret 写入脚本或日志：

```python
import base64, hashlib, hmac, os, time
timestamp = str(int(time.time() * 1000))
secret = os.environ["DING_OA_LEDGER_API_SECRET"]
signature = base64.b64encode(hmac.new(secret.encode(), timestamp.encode(), hashlib.sha256).digest()).decode()
headers = {
    "X-Ddpaas-Signature-Timestamp": timestamp,
    "X-Ddpaas-Signature": signature,
}
# 使用上述 headers 发起 HTTPS GET，查询参数为 projectName/projectGroupName/involvesDatabaseChange。
```

固定测试向量（非真实密钥）：secret=`test-connector-secret`，timestamp=`1730000000000`，signature=`ZyA8DP+vbq+okArVTmm21tdGmswdb9I+qFep+3AuonQ=`。此历史时间戳仅用于算法核对，在线请求会因过期被拒绝。

## 选择工单、建单与 token 绑定

### 所选工单影响等级与汇总只读链接

选择台账后，由钉钉连接器直接调用本项目；使用与台账查询相同的 HMAC 请求头、API Secret 和绑定账号：

```http
POST /api/open/dbchange/ledger/preview
Content-Type: application/json
```

```json
{"ticketIds":["51","12"]}
```

`ticketIds` 为 1–50 个不重复的正整数工单 ID，接受 JSON 数字或数字字符串，可直接使用用户在 `keyList` 中选择的值。返回原始对象（没有 `success/data` 信封）：

```json
{
  "riskLevel":"高",
  "ticketLink":"https://<public-host>/public/release/<16位token>.html"
}
```

- `riskLevel` 取所选工单最高等级，映射为钉钉单选值（模板需使用相同选项）：`LOW→低`、`MEDIUM→中`、`HIGH→高`、`CRITICAL→极高`。沿用发布单聚合规则，历史缺失/无效等级按 LOW；每次调用重新读取风险，复用链接不会缓存旧等级。
- `ticketLink` 是本次工单集合的一个汇总只读页面，展示所选各工单的标题、类型、项目归属、当前状态、影响等级和数据库组 SQL 内容/执行状态。只读数据不返回连接配置、账号、审批和执行操作入口。通过 token 才可访问，无法由 URL 追加工单 ID 扩展范围。
- 链接复用键由租户和排序后的工单 ID 集合共同计算；同一租户内 `[51,12]` 与 `[12,51]` 返回同一有效链接，未绑定、未过期时不新增、不延长有效期。不同集合分别保留链接，不覆盖其他选择。数据库唯一键处理并发请求，重启后仍可复用。
- 有效期从首次生成起 3 天。过期后再次获取会生成新 token，旧 token 无效，过期记录与对应 HTML 文件每 5 分钟清理一次（过期到删除之间最多少量分钟仍可访问）。链接有效期内读取的是生成时刻的内容，不是实时视图；即使来源随后已合并，原有效链接仍可查看和复用。生产建单仍需重新校验资格并冻结快照。
- 复用只发生在同一租户内；调用的认证和工单访问权限仍检查。缺失、跨租户或非治理 SQL 工单整次拒绝，不返回部分结果。首次生成要求所选工单同属一个项目组，且仍是可合并台账候选。
- `ticketLink` 指向平台在生成链接时渲染好的静态 HTML 文件（`public/release/<token>.html`），页面不发起任何后端请求，也不存在公开的 `/api/entry/public/tickets/*` 接口。持有链接即可读取所选 SQL 内容，按审批材料保管，不记录或分享 token 到无关位置。该文件必须由公网静态站点（nginx `location` 指向快照目录，只读、无 `proxy_pass`）提供，详见[内网部署](../guides/intranet-deployment.cn.md#75-公网只读快照部署)。
- 本接口不会创建发布单、占用台账来源或发起钉钉审批。返回的 16 位 token 就是后续建单使用的同一个 token：`create-by-token` 传它即可，服务端从 token 行解析工单集合并绑定发布单，审批人手里的 URL 不变。

### 创建生产发布单

**钉钉事件只有工单标题时**：autoOps 改用 `POST /api/open/dbchange/releases/create-by-token`，从上方 ticketLink 路径最后一段取出 16 位 token，作为 `selectionToken` 传入，同时传钉钉实例 externalFlowId、executionMode。返回 creationResult、releaseId、ticketId（发布单审批 ID）、sourceTicketIds（来源 ID 列表）、releaseNo 和 releaseLink（与传入 token 相同的只读链接）；同流程相同参数可安全重试。接口使用 AK/SK，固定跳过出站。详见[完整对接契约](sql-selection-token-create-contract.md)。

以下原 `/releases/create` 方式用于调用方已经持有来源 ID 数组、且需要自行提供发布单 publicLinkToken 的已有流程。桥接/autoOps 继续使用本节两个入口；面向用户或 skill 的“建单并创建钉钉审批流程”使用 `POST /api/open/dbchange/releases/create-with-approval`（见接口参考 §4.12.2），桥接不应调用该入口。对应地，桥接侧的撤销仍走 `tickets/cancel`（外部流程已由桥接撤销，不需要平台再通知钉桥）；`releases/cancel-with-approval`（§4.12.3）只服务于用户/skill 经 `create-with-approval` 建单后的撤销，桥接不应调用。

连接器查询不占用来源、不建单、不绑定 token。“否”时不应调用创建发布单接口。涉及变更时，在流程上下文中保存用户选中的工单 ID 数组（来自 keyList），以及首次生成的 16 位字母数字 token。

由现有编排服务在流程定义的建单节点使用原有 AK/SK 调用内网接口：

```http
POST /api/open/dbchange/releases/create
```

```json
{
  "ticketIds":[104,105],
  "title":"订单变更发布",
  "changeDesc":"本次变更说明",
  "skipOutbound":true,
  "publicLinkToken":"aB1234567890cDef"
}
```

`skipOutbound=true` 用于兼容旧调用；OpenAPI 建单本身即表示钉钉流程已存在，服务端会直接记录出站状态为已发起并防止重发。创建接口会重新校验来源资格、租户、项目组一致性及并发占用；查询后已被其他发布单占用的工单不能重复合并。

`publicLinkToken` 可不预注册；若已注册，必须属于同一租户。发布单创建和 token 绑定在同一事务内完成，绑定失败则建单回滚。一个 token 只能指向同一租户的一张发布单，多个来源工单合并后共用该发布单 token。拿到创建响应的 releaseId 与审批 ticketId 后分别按现有接口用途记录，不要把来源工单 ID、发布单 ID、审批工单 ID 混用。

只读链接为 `https://<public-host>/public/release/<publicLinkToken>.html`，页面本身不调用后端接口。由 `ledger/preview` 生成的 token 在建单前已经渲染选单页，选中工单的审批人可以直接查看 SQL；建单绑定后同一 URL 变为发布单页。发布单每次成功状态变更后都会重写文件（创建/审批中、审批通过/待执行、执行中、暂停、执行完毕/部分失败、拒绝、撤销、退回/重提等），逐条语句进度不会单独触发重写。仅预注册而未渲染的 token 在绑定前没有页面内容。创建响应（`releases/create`、`create-by-token`、`create-with-approval`）都会返回 `releaseLink`，调用方应将其回填到已有的钉钉流程。确认/执行仍由既有编排接口和状态规则处理，台账查询的 HMAC 无权建单或执行。

## 验证边界

自动测试覆盖签名固定向量、时间戳窗口、错误签名、路由隔离、配置缺失、账号禁用及父租户解析、GET/POST 参数绑定、keyList/valueList 索引对应及空数组返回、无变更免查询、租户过滤、取消分页及原有 AK/SK 回归；已有发布单及 token 测试覆盖多工单共用 token 和跨租户绑定拒绝。未替代真实钉钉连接器、反向代理或实际数据库事务的联调。


## 创建发布单后的逐工单确认执行

台账列表和预览接口不改变执行方式；创建发布单时通过原认证的 `/api/open/dbchange/releases/create` 传 `executionMode=PER_TICKET_CONFIRM`。每次调用执行接口只执行按创建时间排序的最早未完成源工单，同工单多库仍可并行，成功后有剩余工单则进入 PAUSED，最后一张成功则 DONE。详情返回 executionMode、executionTicketOrder、activeTicketId。钉钉需提供下一次人工确认入口；autoOps 当前单次执行卡片与执行状态去重也需适配，不能自动把暂停推进。完整状态和部署说明见[接口参考](../reference/openapi-reference.cn.md#发布单逐工单确认执行)。
