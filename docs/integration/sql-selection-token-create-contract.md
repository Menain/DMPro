# autoOps 使用工单汇总链接 token 固化生产发布单

更新：2026-11-13。本仓库已实现此接口；autoOps 客户端需按本文接入，尚未进行线上联调。

## 调用入口

`POST /api/open/dbchange/releases/create-by-token`

由 autoOps 在钉钉手动流程审批开始时调用。使用既有 OpenAPI **AK/SK 签名认证**（算法及请求头见[接口参考](../reference/openapi-reference.cn.md)）。连接器的时间戳 HMAC 只授权台账查询和预览，此建单接口不接受该认证；预览 token 本身也不是写入凭证。

请求：

```json
{
  "selectionToken": "<工单汇总链接中的16位token>",
  "externalFlowId": "<钉钉流程实例ID>",
  "dingtalkUserId": "<钉钉申请人userid>",
  "executionMode": "PER_TICKET_CONFIRM",
  "title": "订单生产发布",
  "changeDesc": "本次变更说明"
}
```

| 字段 | 必填 | 含义 |
|---|---|---|
| selectionToken | 是 | `/ledger/preview` 所生成工单汇总链接的 token，16 位字母数字。只传 token，不传完整 URL；旧 43 位 Base64URL token 已下线，不再接受 |
| externalFlowId | 是 | 钉钉流程实例 ID，1–256 字符，首尾空白忽略，不接受空值或字面量 null。同租户内作为持久化创建幂等键 |
| dingtalkUserId | 否 | 钉钉流程申请人的 userid。若能在当前租户映射到启用的 DBMS 账号，则发布单创建人为该账号；未传、映射不到或账号无平台账号时回退为 AK 对应的 `opsUser`，以保证建单成功 |
| executionMode | 是 | `AUTO`：全自动依次执行完毕；`PER_TICKET_CONFIRM`：每工单执行前均需确认。必须从实际表单读取，不因缺字段默认 AUTO |
| title | 否 | 发布单标题，最长 256 字符 |
| changeDesc | 否 | 变更说明，最长 2048 字符 |
| creatorAccount | 否 | 兼容字段。未传 `dingtalkUserId` 时可作为显式同租户平台账号；传入 `dingtalkUserId` 后以其映射结果为准，映射失败时回退 AK 对应服务账号 |

本接口内部固定使用“已发起”语义，无需传入 skipOutbound；不会再次从 OpenCDM 发起钉钉审批，生成的审批工单出站状态直接为 STARTED，重发接口会拒绝。不接受来源标题反查，也不从请求接受来源工单 ID。来源资格、同项目组、租户及并发占用仍由既有建单链路重新校验。

## 响应及三类 ID

成功使用标准 OpenAPI 信封，成功判据为 `code == "1"`；下列只列关键字段，其他通用信封字段沿用原接口：

```json
{
  "code": "1",
  "msg": "request success",
  "data": {
    "creationResult": "CREATED",
    "releaseId": 500,
    "releaseNo": "REL-20261113-0001",
    "ticketId": 300,
    "sourceTicketIds": [12, 51],
    "releaseLink": "https://<public-host>/public/release/<token>.html"
  }
}
```

- `creationResult`：`CREATED` 表示本次创建，`EXISTING` 表示相同流程和请求已创建，直接返回原结果；两者对调用方均为成功。
- `releaseId`：生产发布单 ID，用于发布单详情、确认、执行、进度查询。
- `ticketId`：**发布单的审批工单 ID**，用于既有 `tickets/approve/reject/cancel/execute` 命令，不能用来源 ID 替代。
- `sourceTicketIds`：从 token 保存集合解析并固化的来源工单 ID 列表，以 ID 升序返回；**数组位置不表示执行顺序**。执行仍遵循发布单的创建时间排序及 executionMode 规则。
- `releaseNo`：发布单编号，可用于卡片、日志展示。
- `releaseLink`：本发布单的公网只读快照链接，可直接回填到已有钉钉流程；未配置公网地址或创建回执早于本次升级时为 `null`。

参数、冲突、资格等错误沿用项目业务错误信封（`code != "1"`，`msg` 给出原因），不返回伪成功或部分工单。HTTP 200 本身不能作为建单成功判据。请求认证及参数绑定错误仍沿用既有 HTTP 状态规则。

## 幂等、绑定与固化时点

1. 在一个数据库事务中预留创建键、解析有效 token、校验账号及来源、锁定来源工单、生成发布单/审批工单和 SQL 快照、记录创建结果；任一步失败全部回滚，不提交空的创建占位记录。
2. 幂等键为调用方租户 + externalFlowId；token 不作为全局唯一建单约束。相同流程重复请求，包括响应丢失或重启后的重试，返回原 releaseId、ticketId、releaseNo、sourceTicketIds，不再次建单。
3. 同键请求的 selectionToken、executionMode、dingtalkUserId、creatorAccount、title、changeDesc 必须一致（文本字段首尾空白忽略，空/缺省等价）。账号映射结果不作为幂等参数，因此映射配置变化不会破坏已成功请求的重放。不一致返回冲突；不使用重试请求修改已有发布单。
4. **先查已成功结果，再检查 token 有效期和来源占用。** 因此同流程的成功重试不受预览 token 后来过期、被清理或来源已合并影响。首次建单仍要求 token 在 3 天有效期内，且工单尚可合并。未成功建单的过期 token 必须重新选择，不得自动创建。
5. 未绑定的同一 token 可以被另一个 externalFlowId 提交；服务端仍重新校验来源资格和占用。首次成功建单后 token 已绑定该发布单，其他流程再提交会被拒绝（与来源占用/资格校验无关）。工单已经转入发布单后会从变更台账移除；原流程的回执仍按 externalFlowId 幂等返回。
6. 创建回执单独持久化于 `dm_release_selection_create`，不随预览表的过期清理而删除。只保存 token 的 SHA-256，不保存原始 token。全局预览集合复用规则保持不变，写入仍要求调用方账号能访问该租户下的工单。
7. 这个 16 位 token 同时是选单页和发布单页的链接：建单前展示选中的工单 SQL，建单成功后同一 URL 变为该发布单的只读页；SQL 在**首次创建发布单时**冻结，3 天有效期从选单生成时计算、绑定不延长。因此本接口不生成第二个 token，返回的 `releaseLink` 与传入的 `selectionToken` 指向同一个 URL。
8. 建单只进入既有待审批状态，不自动批准、确认或执行；后续仍由 autoOps 按审批进度调用对应命令。

## autoOps 接入步骤

1. 仅钉钉手动来源进入新接口；OpenCDM 主动发起且已有发布单/桥接映射的流程沿用原链路。
2. 从 `https://<host>/public/release/<16位token>.html` 读取 token：取路径最后一段并去掉 `.html`，不读取查询串或 fragment。不要访问表单给出主机以外的地址，只向固定配置的 OpenCDM API 地址请求。
3. 先按钉钉实例 ID 持久化建单意图和完整请求，调用新接口；网络超时/服务错误可用同一实例 ID 和原参数重试。业务资格错误或冲突停止自动重试，转人工处理；数据库死锁等事务回滚错误可按原请求有限重试。
4. 成功后保存 releaseId、ticketId、releaseNo、sourceTicketIds，建立本地桥接关系；版本发布审批同步既有 SqlReleaseId/SqlApprovalId/SqlReleaseNo。
5. “工单列表”仍可保存标题用于展示，不能作为建单参数。执行方式从实际控件映射；字面量 null 的桥接请求 ID 归一为空，不当作 OpenCDM 主动来源标记。
6. 既有 FAILED_MANUAL/未知创建结果不要直接批量重建；先核对旧建单结果、来源占用及流程映射，再通过受限恢复操作接入。

## 部署与验证

本次仅更新 OpenCDM 后端（console、dao、boot-initialization），无需前端更新或插件重载。正常构建部署后，启动器发现待执行的 `V202611130001__release_selection_create` 会进入 INIT/Upgrade 模式，需在内网管理页面完成数据库升级，由脚本创建回执表。升级完成进程会退出；使用 `:boot-alone:run` 时需重新运行原启动命令，有进程守护时由守护拉起。确认启动日志为 `Database status check: Ready` 和 `Starting in FULL mode` 后业务接口才可用。无需手工创建 plugins 目录或复制插件 JAR。若 autoOps 通过反向代理访问，需将新 POST 路径配置到原 AK/SK 命令入口。

测试覆盖来源解析、调用账号校验、预览失效、请求冲突、成功重放、HTTP 字段/信封、HMAC 路由隔离、事务代理的失败回滚及既有建单回归。未使用真实 MySQL 验证多节点并发锁竞争/升级，也未调用真实钉钉流程；上线联调应验证首次创建、同请求重试、另一流程占用冲突和后续审批/执行链。

### 排查接口显示 No static resource

`NoResourceFoundException: No static resource api/open/dbchange/ledger/list` 表示当前运行的 Spring 应用没有匹配此路由，不是台账参数或数据为空。源码已提供该路径的 GET/POST。

新增迁移后首先检查启动日志 `Database status check` 和 `Starting in ... mode`。如果为 `Upgrade / upgradePending`、`Starting in INIT mode`，先从内网管理页面完成升级，再重启到 FULL 模式。如果为 `Initial`，按具体原因检查数据库配置、连接或驱动；不要对已有业务库重新初始化。也可在服务器本机执行 `curl -sS -X POST http://127.0.0.1:8222/api/entry/dmGlobalSettings`，检查 data.systemStatus 的 status、initReason、upgradeScripts，不要外传可能含内部数据库地址的 dbError。

本次还为初始化应用增加 `/api/open/*` 的明确 HTTP 503、`code=SERVICE_NOT_READY` 响应，附 requestId 和处理提示，无需等待请求落入静态资源处理器。完整应用的 OpenAPI 鉴权和业务路由保持原规则。如果已确认 FULL 模式但仍发生路由缺失，应检查代理上游端口、运行进程及实际部署的 cgdm-console 构建版本。
