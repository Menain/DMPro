# 全功能回归测试手册（交付前）

> 适用基线：`open-cdm` main 分支，2026-12-03 上线包。
> 用途：上线前对控制台各功能域、治理主链路和 OpenAPI 做一次完整回归；本次上线包的专项用例见 §19。
> 结构：每个用例同时给出**界面操作（UI）**与**接口调用（API）**两条路径；两条路径可独立执行，也可先 UI 后 API 交叉验证同一业务事实。
>
> **执行纪律**
> 1. 写入、执行、删除类用例只允许在隔离测试库和测试账号上执行，禁止指向生产数据源。
> 2. 任何密码、AK/SK、Cookie、JWT、私钥、审批凭据都不写入测试记录、截图或本文档。
> 3. 用例失败时记录：编号、实际现象、请求 `requestId`（若有）、截图路径、日志时间段；不要只写“功能异常”。
> 4. UI 与 API 结果不一致时，以服务端最终状态（详情接口/数据库）为准，按缺陷记录。
> 5. 测试结束后按 §17 清理，确认没有遗留运行中的工单、发布单、巡检任务、会话或临时权限。

---

## 0. 测试准备

### 0.1 范围

覆盖以下功能域：

| 域 | 页面/入口 | 主要验证内容 |
|---|---|---|
| 登录与基础 | `/login`、`/initialization`、个人中心 | 登录方式、初始化、菜单权限、登录失效、多租户 |
| 数据源与环境 | `/datasource`、`/env`、`/data-access/cluster` | 数据源 CRUD、连通性、凭据、环境绑定、查询机器 |
| SQL 工作台 | `/sql` | 查询、多语句、停止、执行计划、结果集、导出、事务、脱敏 |
| 安全规范与脱敏 | `/data-access/rules`、`/data-access/desens` | 规范/规则 CRUD、环境绑定、拦截级别、脱敏算法与范围 |
| 工单 v2 | `/ticket`、`/ticket_create`、`/ticket/:id` | PRE_DDL、PROD_DML、预检、审批、执行、修订、重试、强制处理 |
| 变更台账 | `/dbChange/ledger`、`/dbChange/ledger/detail` | 台账投影、筛选、移出/恢复、转发布单 |
| 生产发布单 | `/dbChange/release`、`/dbChange/release/:id` | 合并、审批、确认执行、退回重提、取消、override、执行单元 |
| 结构巡检 | `/manager/schemaPatrol` | 巡检、差异、对齐 SQL（含主键/函数索引边界） |
| 诊断运维 | `/slowSql`、`/session`、`/lockAnalysis`、`/space` | 慢 SQL、会话终止、锁分析、空间占用 |
| 账号与权限 | `/manager/account`、`/manager/role`、`/manager/permGroup`、`/system/permission` | 子账号、角色、权限组、授权、权限申请 |
| 项目与库映射 | `/manager/projectOwnership`、`/manager/dbPair` | 项目/项目组字典、预发/生产库映射 |
| CI/CD | `/cicd` | 发布流创建、Git Ops、手动/Webhook 触发、变更记录 |
| 集成 | `/integrations/im`、`/integrations/git`、`/integrations/approval`、`/integrations/sso` | IM、Git、审批桥接、SSO |
| 日志审计 | `/manager/logs`、`/manager/logs/sql` | 操作日志、SQL 日志、详情、导出、保留期 |
| OpenAPI | `/api/open/**` | AK/SK 签名、查询、数据源、工单、台账、发布单 |
| 公共链接 | 公网静态站 `/public/release/<16位token>.html`（旧 43 位 `/public/tickets/` 已下线） | 选单/发布同一链接、过期、非法 token、零接口 |

不覆盖：数据库插件对各数据库方言的逐条语法兼容性、钉钉/飞书/企业微信客户端内部页面、操作系统与部署编排本身。上述内容分别由 `tests/datasource/`、`tests/governance/dingtalk_bridge.md` 和部署手册承载。

### 0.2 环境

| 项 | 建议值 | 说明 |
|---|---|---|
| 控制台地址 | `http://<host>:8222/` | 前端 hash 路由，实际页面形如 `/#/sql` |
| 后端 | `DmAloneLauncher` 或测试集群 | 所有服务健康、执行节点在线 |
| 元数据库 | 已完成迁移的测试库 | 首启迁移见 §1 BASE-01 |
| 预发数据源 | MySQL 8.0 隔离库 | 与生产库成对登记 |
| 生产数据源 | MySQL 8.0 隔离库 | **必须是测试库**，不得指向真实生产 |
| 辅助数据源 | PostgreSQL 15 隔离库（可选） | 覆盖方言与大 DML 无键规则 |
| 审批通道 | Internal 或 External 测试通道 | 两种模式至少各验证一次 |
| 桥接侧 OpenCDM API 地址 | 与控制台实际可达地址一致 | autoOps 复核发布单/工单时会回连 `/api/open/**`；指错会报 `connection refused` |
| 执行节点 | 至少 1 个在线 Worker | 否则工单停留在调度/执行阶段 |

### 0.3 账号矩阵

| 代号 | 账号类型 | 关键权限 | 用途 |
|---|---|---|---|
| A-ROOT | 主账号 | 全部 | 管理员操作、强制处理、移出台账、override |
| A-MAINTAIN | 维护者 | 与主账号接近，按实际分配 | 验证维护者与主账号的差异 |
| A-DEV | 子账号/普通账号 | `RDP_WORKER_ORDER_REQUEST`、数据源查询权限 | 提单、查询、转发布单 |
| A-APPR | 子账号 | `RDP_WORKER_ORDER_APPROVE` | 审批工单/发布单 |
| A-EXEC | 子账号 | `RDP_WORKER_ORDER_EXECUTE` | 确认执行 |
| A-READ | 子账号 | `RDP_WORKER_ORDER_READ` | 只读验证 |
| A-TENANT-B | 另一租户账号 | 任意 | 跨租户隔离 |
| A-NOAUTH | 无数据源权限账号 | 无 | 越权验证 |

执行前确认各账号的权限标签实际生效：登录后调用 `POST /api/entry/user/listMyAuth`，返回值应包含用例所需权限码。

### 0.4 测试数据规范

- 统一前缀：`codex_reg_<yyyymmdd>_<序号>`，例如 `codex_reg_20261201_01`。
- 表结构基线：

```sql
CREATE TABLE codex_reg_20261201_01 (
  id BIGINT NOT NULL AUTO_INCREMENT,
  name VARCHAR(64) NOT NULL DEFAULT '',
  status TINYINT NOT NULL DEFAULT 0,
  remark VARCHAR(255) DEFAULT NULL,
  PRIMARY KEY (id),
  KEY idx_name (name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='回归测试表';
```

- 预检拒绝样本（直接复制到编辑器）：

```sql
-- 全角字符样本（应被拒绝）
SELECT　id FROM codex_reg_20261201_01；
-- 会话变量样本（应被拒绝）
SET @x = 1;
-- PROD_DML 混入 DDL（应被拒绝）
CREATE TABLE codex_reg_20261201_bad (id INT);
-- 存储过程样本（应被拒绝）
CREATE PROCEDURE p1() BEGIN SELECT 1; END;
```

- 大表/大 DML 样本只在确认阈值与数据量后构造，禁止在共享库随意造数。
- 每个写入用例必须在“清理”中给出可执行 SQL。

### 0.5 执行记录

建议用下表逐项记录，最终只汇总 PASS/FAIL/SKIP：

| 用例 | 优先级 | UI 结果 | API 结果 | 证据 | 备注 |
|---|---|---|---|---|---|
| TC-XXX-01 | P0 | PASS/FAIL/SKIP | PASS/FAIL/SKIP | 截图/响应片段 | 失败现象与 requestId |

判定口径：
- **PASS**：界面可观察结果与接口返回、服务端最终状态三者一致。
- **FAIL**：任一可观察结果不符合预期，或 UI 与 API 互相矛盾。
- **SKIP**：环境/账号/依赖客观不具备，必须写明原因和替代验证；不得用“未执行”冒充 PASS。

### 0.6 接口测试方式

#### 方式 A：控制台内部接口（登录态）

控制台接口统一前缀 `/api/entry`，返回信封：

```json
{ "code": "1", "msg": null, "data": {}, "permission": true, "requestId": null }
```

`code="1"` 为成功，`code="0"` 为业务失败；HTTP 200 不代表业务成功。

最简便的执行方式是在**已登录控制台的浏览器 Console** 中调用，自动携带登录 Cookie：

```js
async function call(path, body) {
  const res = await fetch(path, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body || {})
  });
  const json = await res.json();
  console.log(path, json);
  return json;
}
// 示例
await call('/api/entry/dbPair/list', { page: 1, size: 20 });
```

> 不要从浏览器复制 Cookie/Token 到文档或聊天工具；需要外部脚本调用时，使用本人环境变量注入并在用完后清除。

#### 方式 B：OpenAPI（AK/SK 签名）

OpenAPI 前缀 `/api/open`，签名规则见 `docs/reference/openapi-user-guide.cn.md` §3。建议把下面脚本保存为 `oapi.py`，通过环境变量传参：

```python
#!/usr/bin/env python3
import base64, hashlib, hmac, json, os, sys, time, uuid
from urllib.parse import quote, urlencode
from urllib.request import Request, urlopen

AK = os.environ["CDM_AK"]
SK = os.environ["CDM_SK"]
HOST = os.environ["CDM_HOST"].rstrip("/")

def pct(s):
    return quote(str(s), safe="").replace("%7E", "~")

def call(path, payload):
    body = json.dumps(payload, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    params = {
        "AccessKeyId": AK,
        "SignatureMethod": "HmacSHA1",
        "SignatureNonce": str(uuid.uuid4()),
        "Timestamp": str(int(time.time() * 1000)),
        "BodyDigest": hashlib.sha256(body).hexdigest(),
    }
    sorted_qs = "&".join(f"{pct(k)}={pct(v)}" for k, v in sorted(params.items()))
    string_to_sign = pct(sorted_qs)
    params["Signature"] = base64.b64encode(
        hmac.new(SK.encode(), string_to_sign.encode(), hashlib.sha1).digest()
    ).decode()
    url = f"{HOST}{path}?{urlencode(params)}"
    req = Request(url, data=body, method="POST", headers={"Content-Type": "application/json"})
    with urlopen(req, timeout=60) as resp:
        data = resp.read().decode("utf-8")
        print(data)
        return json.loads(data)

if __name__ == "__main__":
    call(sys.argv[1], json.loads(sys.argv[2]) if len(sys.argv) > 2 else {})
```

调用示例：

```bash
export CDM_HOST='http://<host>:8222'
export CDM_AK='<本人 AK>'
export CDM_SK='<本人 SK>'
python3 oapi.py /api/open/dbchange/ownership/list '{}'
```

签名失败时 HTTP 状态码直接是 499/498/497，响应体为 `{}`；业务失败是 HTTP 200 + `code="0"`。

### 0.7 最小验收集（时间不足时优先执行）

若只有半天，按以下 P0 顺序执行，其余用例记录为未覆盖：

1. 基础：BASE-01、BASE-02、BASE-03、BASE-04、BASE-07、BASE-08。
2. 数据与查询：DS-01、DS-02、DS-05、SQL-01、SQL-02、SQL-06。
3. 规则：SEC-01、SEC-02、SEC-03。
4. 工单：TK-01、TK-02、TK-03、TK-04、TK-05、TK-08。
5. 台账与发布：LG-01、LG-02、LG-03、LG-05、RL-01、RL-02、RL-04、RL-10。
6. 巡检与诊断：PT-01、PT-03、DI-02。
7. 账号与权限：AC-01、AC-02、AC-03、AC-05、AC-06。
8. 日志与开放接口：LOG-01、OA-01、OA-02、OA-03、OA-04、OA-06、OA-07、OA-09。
9. 本版本专项（§19）：REL-01、REL-02、REL-03、REL-04、REL-05。

### 0.8 安全红线

- 不读取、不记录、不截图：Cookie、Authorization、JWT、AK/SK、数据库密码、私钥、审批密钥。
- 不在生产环境执行：创建/删除数据源、DDL/DML、批量授权、断网注入、并发压测。
- 所有示例 SQL 使用测试表名；`DROP`/`DELETE` 只允许作用于 `codex_reg_*`。
- 公共链接 token 只通过环境变量或临时输入传递，不写入文档。
- 发现越权（跨租户可见、只读账号可写）立即停止该组用例并记录为 P0 缺陷。

---

## 1. 登录、初始化与基础

### TC-BASE-01 迁移与部署核验（P0）

**前置**：可访问元数据库（由 DBA 执行，不通过平台页面）。
**UI**：无需页面操作。
**API**：由 DBA 执行：

```sql
SELECT installed_rank, version, description, success, installed_on
FROM dm_update_history
WHERE version IN ('202609070001','202609110001','202609110002','202609110003')
ORDER BY installed_rank;
```

**预期**：4 条迁移均为 `success=1`；应用日志出现 `InstallUpgradeLogBus` 对应成功标记；控制台可正常打开。
**清理**：无。

### TC-BASE-02 登录与登出（P0）

**前置**：至少一种登录方式已启用（账号密码/LDAP/AD/OIDC/钉钉/飞书/微信）。
**UI**：
1. 打开 `/#/login`，输入正确账号密码，点击登录。
2. 观察跳转到默认首页（通常 `/#/sql`）。
3. 右上角退出登录。
4. 再次打开受保护路由 `/#/ticket`，应回到登录页。
5. 输入错误密码、空账号、空密码各一次。

**API**：
- `POST /api/entry/dmGlobalSettings`，`data.loginDef` 应返回登录方式列表。
- 登录请求为 `POST /login`（密码由前端 RSA 加密，建议用页面操作抓包验证，不手工构造密文）。
- 登录后 `POST /api/entry/user/queryLoginUser` 应返回当前账号信息；退出后同一请求应被拒绝或跳登录。

**预期**：正确凭据登录成功；错误凭据有明确提示且不进入系统；退出后 Cookie 失效；登录方式多于一种时页面显示切换入口，不可用方式置灰。
**清理**：无。

### TC-BASE-03 菜单、路由与页面标题（P0）

**前置**：分别登录 A-ROOT、A-DEV、A-READ。
**UI**：
1. 逐个访问侧边栏入口：SQL 工作台、工单、变更台账、生产发布单、慢 SQL、会话管理、锁分析、空间占用、数据源、环境、账号、角色、权限组、库映射、巡检报告、项目归属、日志、安全规范、脱敏管理、集成、设置。
2. 切换页面，确认左侧选中项高亮、页头标题与当前页面一致。
3. 用 A-READ 访问仅管理员可见的页面（如 `/manager/account`、`/manager/dbPair`）。
4. 直接输入无权限路由地址。

**API**：
- `POST /api/entry/user/listMyAuth`
- `POST /api/entry/user/listMyAuthCategoryForMenu`

**预期**：菜单只展示当前账号有权限的项；无权限路由被守卫拦回默认页或显示无权限；页面标题不出现“配置”等泛化文案；刷新后选中项仍正确。
**清理**：无。

### TC-BASE-04 我的权限与申请权限（P0）

**前置**：A-DEV 为子账号；A-ROOT 可审批。
**UI**：
1. 进入 `/system/permission`，查看“我的权限”资源树。
2. 进入 `/system/permission?type=apply`，选择资源与权限，填写申请，提交。
3. 用 A-APPR/A-ROOT 打开工单列表中的权限申请工单，审批通过。
4. 回到 A-DEV 刷新“我的权限”，确认资源出现。

**API**：
- 查看：`POST /api/entry/auth/listMyAuthOfRes`、`/api/entry/auth/listMyAuthRes`
- 树：`POST /api/entry/auth/listMyElementsOfLevel`、`/listMyElementOfLeaf`
- 提交：`POST /api/entry/approval/createDataSourceAuthApproval`，body 形如：

```json
{ "authKind": "DataSource", "targetUid": "<申请账号 uid>", "applyAuths": [ /* 页面生成的授权项 */ ] }
```

- 审批：`POST /api/entry/approval/approval`，body `{"ticketId":123,"comment":"同意","rejected":false,"returned":false}`

**预期**：申请生成一张权限工单；审批通过后授权生效；主账号访问 `/system/permission` 会被路由守卫拦回；申请模式与只读模式切换正确。
**清理**：撤回或由管理员回收测试授权；删除测试工单不可行时保留并记录编号。

### TC-BASE-05 个人资料、偏好与 AK/SK（P1）

**前置**：A-DEV 角色包含 `RDP_PRI_USER_AK_SK_R`；重置需要 `RDP_PRI_USER_AK_SK_W`。
**UI**：
1. 进入 `/settings/profile`，修改昵称/手机/邮箱，保存后刷新。
2. 进入 `/settings/preferences`，修改查询结果相关偏好（如每页条数/缓存容量），保存。
3. 在用户中心“安全”区块查看 AK/SK；执行重置并确认旧值失效。
4. 若启用 MFA，执行开启/关闭流程。

**API**：
- `POST /api/entry/user/updateUserName`、`updateUserPhone`、`updateUserEmail`
- `POST /api/entry/user/config/getCurrUserConfigs`、`upsertUserConfigs`
- `POST /api/entry/user/queryUserAkSk`、`resetUserAkSk`
- MFA：`/api/entry/mfa/*`

**预期**：资料修改即时生效；偏好刷新后保持；AK/SK 仅本人可见，重置后旧 AK 调 OpenAPI 返回 498；MFA 开关二次确认。
**清理**：记录新 AK/SK 到本人密码管理器，测试结束后按需再轮换；不写入本文档。

### TC-BASE-06 初始化引导（P1，仅新环境）

**前置**：仅首次部署或升级窗口执行；已 `Ready` 的环境只做跳转验证。
**UI**：
1. 访问 `/#/initialization`，确认当前模式（初始化/升级）与步骤。
2. Ready 环境下应自动跳首页。
3. 新环境按“数据库配置 → 安全配置 → 连通性（可选）→ 确认 → 执行”推进；每一步必填校验、测试连接、日志流。
4. 执行完成后等待重启并重新登录。

**API**：
- `POST /api/entry/dmGlobalSettings`
- `POST /api/entry/init/defaultConfig`
- `POST /api/entry/init/testDb`
- `POST /api/entry/init/previewScripts`
- `POST /api/entry/init/applyConfig`
- WebSocket：`/api/entry/init/ws/install-log`

**预期**：测试连接失败时不能下一步；执行日志实时输出；成功后系统进入 Ready；升级模式跳过数据库/安全步骤。
**清理**：无；新环境保留。

### TC-BASE-07 登录失效与会话超时（P1）

**前置**：任意账号已登录。
**UI**：
1. 在浏览器 DevTools 中清除登录 Cookie（或在另一窗口退出）。
2. 回到原页面点击任意查询/刷新。
3. 观察是否统一跳登录页，是否有重复弹窗。

**API**：调用任意 `/api/entry/**` 接口，应返回未认证/权限失败，而不是 500。
**预期**：不出现白屏；不泄露堆栈；登录后回到原页面或默认页。
**清理**：重新登录。

### TC-BASE-08 多租户隔离（P0）

**前置**：A-ROOT（租户甲）与 A-TENANT-B（租户乙）；两边各有工单/数据源。
**UI**：
1. 用租户乙账号访问租户甲的工单详情 URL、发布单详情 URL、台账。
2. 用租户乙账号在数据源列表搜索租户甲的数据源。
3. 用租户乙账号调用 OpenAPI 查询租户甲的 ticketId/releaseId。

**API**：
- `POST /api/entry/approval/queryApprovalBaseInfo`
- `POST /api/entry/govrelease/detail`
- OpenAPI：`/api/open/dbchange/tickets/detail`、`/releases/detail`

**预期**：跨租户一律 not-found/空列表；不泄露标题、SQL、账号、数据源信息；不出现“权限不足”以外的对象存在性提示。
**清理**：无。

---

## 2. 数据源、环境与查询机器

### TC-DS-01 环境 CRUD 与配置（P0）

**前置**：A-ROOT。
**UI**：
1. 进入 `/#/env`，新建环境，填写名称、描述、流程类型/模板。
2. 在环境中绑定安全规范、脱敏规则集、审批模板；设置语句限制/是否允许新建 schema。
3. 编辑环境并保存；切换“允许全部语句/允许新建 schema”开关；删除一个无数据源引用的测试环境。
4. 尝试删除仍被数据源引用的环境；关闭某类工单开关后确认对应工单入口不可用。

**API**：
- `POST /api/entry/envparam/listEnvParamForSec`（环境列表）
- `POST /api/entry/dsenv/add`
- `POST /api/entry/dsenv/update`
- `POST /api/entry/dsenv/delete`
- `POST /api/entry/dsenv/listSpec`
- `POST /api/entry/envparam/bindEnvParam`、`unbindEnvParam`

**预期**：环境列表刷新后数据一致；绑定/解绑立即影响该环境下数据源的规则与审批；被引用环境删除被拒绝并提示原因。
**清理**：删除测试环境；恢复被修改的绑定。

### TC-DS-02 新增数据源并测试连接（P0）

**前置**：A-ROOT；准备 MySQL 8.0 测试实例与只读/读写账号。
**UI**：
1. 进入 `/#/datasource`，点击新增。
2. 选择数据源类型 MySQL，填写实例名、网络地址、账号、密码、环境。
3. 点击“测试连接”，确认成功。
4. 保存，回到列表确认状态为正常/已创建。
5. 用错误密码、错误端口各测试一次。
6. 用只有 `RDP_DS_MANAGE`、没有 `DM_QUERY_CONSOLE` 的账号测试列表“测试”按钮。

**API**：
- `POST /api/entry/datasource/testConnect`（列表测试，按 `dataSourceId`）
- `POST /api/entry/datasource/connectDs`（新增页测试，按完整表单）
- `POST /api/entry/datasource/addDs`
- `POST /api/entry/datasource/listByCondition`
- `POST /api/entry/datasource/fetchDsConfig`（按 `dsId` 回显配置，编辑/详情用）

**预期**：正确配置测试成功并可查询；错误配置有具体错误（认证失败/超时/网络不可达），不得保存为可用；列表不显示明文密码；驱动未就绪时新增按钮禁用，无 `DM_QUERY_CONSOLE` 的账号测试被拒而不是静默失败。
**清理**：删除测试数据源或保留供后续用例使用，记录实例 ID。

### TC-DS-03 数据源编辑、凭据轮换与 SSL/SSH（P1）

**前置**：TC-DS-02 的数据源。
**UI**：
1. 编辑备注/名称。
2. 轮换数据库密码，保存后重新测试连接。
3. 如环境支持，配置 SSL/SSH 隧道/Kerberos 并测试。
4. 观察编辑弹窗中密码字段是否回显。

**API**：
- `POST /api/entry/datasource/fetchDsConfig`
- `POST /api/entry/datasource/fetchBindInfo`
- `POST /api/entry/datasource/updateDs`（编辑走 `updateDs`，新增才走 `addDs`）
- `POST /api/entry/datasource/uploadCertificate`（证书，multipart）
- `POST /api/entry/sshConfig/list`、`create`、`update`、`delete`、`testConnection`

**预期**：密码不回显（占位提示“不展示当前密码”）；轮换后旧密码立即失效；SSL/SSH 配置错误时测试失败并提示；修改审计日志不含明文凭据。
**清理**：恢复测试密码或删除数据源。

### TC-DS-04 数据源备注与删除（P1）

**前置**：测试数据源。
**UI**：
1. 修改实例备注并保存，刷新列表确认。
2. 删除数据源：输入与实例名完全一致才能确认；取消一次、确认一次。
3. 若存在关联工单/库映射，确认删除被拒绝或给出明确提示。
4. 确认当前页面没有数据源启停入口；不可用性通过删除/权限/环境控制验证。

**API**：
- `POST /api/entry/datasource/updateDsDesc`
- `POST /api/entry/datasource/delete`

**预期**：备注即时生效；删除二次确认严格匹配实例名；有引用时受保护；历史工单仍可查看。
**清理**：彻底删除测试数据源。

### TC-DS-05 数据源授权（单账号与批量）（P0）

**前置**：A-ROOT、A-DEV、A-READ；测试数据源。
**UI**：
1. 进入 `/manager/account`，选择 A-DEV，点击“授权”。
2. 在授权树勾选测试数据源的查询/执行权限，保存。
3. 用 A-DEV 登录，确认数据源可见、可查询；用 A-READ 确认不可见。
4. 进入批量授权页，选择多个账号批量授予/回收。

**API**：
- `POST /api/entry/auth/fetchAuthTreeDef`
- `POST /api/entry/auth/listUserAuthOfRes`
- `POST /api/entry/auth/modifyUserAuth`
- `POST /api/entry/auth/batchModifyUserAuth`
- `POST /api/entry/auth/listMyAuthOfRes`

**预期**：授权后一分钟内生效（或刷新后生效）；无权限账号看不到数据源；批量授权返回成功条数；回收后立即失效。
**清理**：回收测试授权。

### TC-DS-06 查询机器（Worker）管理（P1）

**前置**：A-ROOT；至少一台测试机器。
**UI**：
1. 进入 `/#/data-access/cluster`，查看机器列表与在线状态。
2. 新增/安装机器（按页面引导），观察在线状态。
3. 对测试机器执行下线、上线、删除、修改备注。

**API**：
- `POST /api/entry/cluster/listByCondition`、`create`、`delete`、`updateDesc`、`queryById`
- `POST /api/entry/worker/listWorkers`
- `POST /api/entry/worker/createInitialWorker`
- `POST /api/entry/worker/waitToOffline`、`waitToOnline`
- `POST /api/entry/worker/updateWorkerDesc`、`deleteWorker`、`clientCoreConfig`

**预期**：在线状态与实际进程一致；下线后不再接新任务；删除前有确认；正在执行任务的机器不可直接删除；启动/停止按钮受状态与 `DM_WORKER_MANAGE` 控制。
**已知缺口**：阿里云 ECS 安装/卸载/更新接口（`/api/entry/aliyun/ecs/*`）在当前仓库没有对应 Controller，相关按钮可能 404，按已知限制记录，不作为主流程阻塞。
**清理**：恢复机器在线；删除测试机器。

### TC-DS-07 表结构浏览、新建表与编辑表（P1）

**前置**：TC-DS-02 数据源；SQL 工作台可用。
**UI**：
1. 在 SQL 工作台左侧展开“环境 → 数据源 → 库 → 表”。
2. 查看表结构/列/索引/DDL。
3. 右键新建表，填写列、主键、索引、注释，生成 SQL 并执行。
4. 对测试表做加列/改列/加索引，保存并确认结构刷新。
5. 验证无权限账号看不到表或无法编辑。

**API**：
- `POST /api/entry/browse/listLevels`、`listLeaf`、`rdbObjectDetail`
- `POST /api/entry/editor/table/editorDef`、`initEditor`、`generateScript`
- `POST /api/entry/editor/table/scriptExecute`
- `POST /api/entry/browse/actions/generateScript`

**预期**：树层级与库中对象一致；生成的 DDL 可执行；结构刷新后列/索引正确；无权限时入口隐藏或请求被拒。
**清理**：`DROP TABLE codex_reg_*`。

---

## 3. SQL 工作台

### TC-SQL-01 基础查询与结果集（P0）

**前置**：A-DEV 对测试数据源有查询权限；测试表有数据。
**UI**：
1. 进入 `/#/sql`，选择环境/数据源/库。
2. 输入 `SELECT * FROM codex_reg_20261201_01;`，执行。
3. 查看结果表格：列名、类型、行数、耗时、消息。
4. 分页/滚动；复制单元格；调整列宽。
5. 执行一条语法错误 SQL，查看错误消息。

**API**：
- `POST /api/entry/query/createSession`
- `POST /api/entry/query/fetchResultPage`（服务端分页）
- `POST /api/entry/query/fetchResultData`（大字段分段）
- 查询执行走 WebSocket `/api/entry/ws/channel`（`RequestQuery`）；接口测试建议用 OpenAPI `POST /api/open/query/syncQuery` 验证同一查询

**预期**：结果行数与库中一致；错误 SQL 显示具体错误位置/消息，不泄露连接串或密码；结果区不出现横向溢出遮挡。
**清理**：无。

### TC-SQL-02 多语句、选中执行与停止（P0）

**前置**：测试表。
**UI**：
1. 输入多条语句（SELECT/INSERT/SELECT），全选执行，确认按顺序返回多个结果块。
2. 只选中其中一条执行，确认只执行选中语句。
3. 执行 `SELECT SLEEP(30);`，点击“中断执行”，确认状态停止且可继续执行其他语句。
4. 多标签页同时执行不同查询；打开到 20 个页签后再打开第 21 个，确认有上限提示。
5. 刷新页面，确认页签与编辑器文本恢复。

**API**：`/api/entry/query/closeSession`、`closeResultWindow`；OpenAPI 不保证可中断，仅做超时验证。
**预期**：多语句按顺序展示；选中执行不误执行其他语句；停止后按钮恢复、会话可复用；多标签互不影响。
**清理**：关闭结果窗口；确认无残留会话。

### TC-SQL-03 执行计划与能力位（P1）

**前置**：测试表。
**UI**：
1. 输入 SELECT，点击“执行计划”，查看计划结果标签页。
2. 对不支持 EXPLAIN 的数据源/语句，确认“执行计划”按钮不出现或有友好提示。
3. 确认当前版本不显示“格式”按钮（`isSupportFormat` 恒为 false，格式化实现为空），不要按可用功能测试。

**API**：OpenAPI `query/syncQuery` 的 `queryType=RequestPlan`；工作台内部走 WebSocket `/api/entry/ws/channel` 的 `RequestPlan` 消息。
**预期**：计划结果与数据库 EXPLAIN 一致；不支持时有提示而非报错崩溃；格式化缺失按已知限制记录。
**清理**：无。

### TC-SQL-04 结果导出与下载（P1）

**前置**：查询返回至少 100 行。
**UI**：
1. 执行查询，点击导出/下载，分别选择单行、当前页、全部。
2. 打开导出文件，核对列、行数、中文/特殊字符。
3. 导出包含脱敏列的查询结果。
4. 输入包含非法文件名字符的导出名称，确认被拒绝或清洗。

**API**：`POST /api/entry/query/exportResult`、`downloadResult`。
**预期**：三种范围行数正确；文件可打开、列与结果一致；脱敏列导出仍为脱敏值；非法文件名有明确处理；大数据量有进度/超时提示。
**清理**：删除下载文件。

### TC-SQL-05 事务与自动提交（P1）

**前置**：测试表；数据源支持事务。
**UI**：
1. 关闭自动提交（页面事务开关）。
2. 执行 `INSERT`，在同一会话查询可见。
3. 执行回滚，确认插入未落库。
4. 重新插入并提交，确认落库。
5. 恢复自动提交。

**API**：查询会话参数中的 `rdbAutoCommit`；无独立事务端点时以 UI 行为为准。
**预期**：回滚后数据不存在；提交后数据存在；会话关闭/断开时未提交事务回滚；不同标签会话隔离。
**清理**：删除测试数据。

### TC-SQL-06 安全规则拦截与脱敏（P0）

**前置**：环境已绑定安全规范与脱敏规则；测试表含手机号/身份证列。
**UI**：
1. 执行命中 `FAILURE` 规则的语句，确认被拒绝并显示规则名称/原因。
2. 执行命中 `SUGGEST`（提示）的语句，确认提示后可选择继续/强制查询。
3. 查询脱敏列，确认结果掩码；尝试通过函数/别名绕过。
4. 对有豁免权限的账号查看原值。

**API**：`/api/open/query/syncQuery`（`queryForce=false` 时规则生效）；控制台查询接口同规则链。
**预期**：拦截级别与规则配置一致；脱敏在结果集、导出、复制等出口一致；绕过尝试被拒绝或仍脱敏；豁免行为留审计。
**清理**：恢复规则配置。

### TC-SQL-07 新建表/编辑表入口与工单联动（P1）

**前置**：测试数据源；A-DEV 有建表/变更权限或需走工单。
**UI**：
1. 在工作台新建表，生成 DDL 后选择“直接执行”或“提交工单”（以页面权限为准）。
2. 若无直接执行权限，确认自动带入工单创建页，SQL 与库映射正确。
3. 从表右键菜单执行“生成 SELECT/INSERT/UPDATE/DELETE 脚本”。

**API**：`/api/entry/editor/table/generateScript`、`/api/entry/browse/actions/generateScript`、`/api/entry/dbChangeV2/submit`。
**预期**：无权限时不会绕过工单直接执行；带入工单的 SQL 与编辑器一致；生成脚本语法正确。
**清理**：删除测试表/关闭测试工单。

### TC-SQL-08 无权限与失效数据源（P1）

**前置**：A-NOAUTH；已停用的测试数据源。
**UI**：
1. A-NOAUTH 打开工作台，确认看不到测试数据源/库/表。
2. 直接构造查询请求（DevTools 修改 dsId）尝试执行。
3. 选择已停用数据源执行查询。

**API**：`POST /api/entry/query/createSession`，伪造 `dsId`。
**预期**：接口拒绝并返回权限/状态错误；不返回任何数据；不泄露库表结构。
**清理**：无。

---

## 4. 安全规范与脱敏

### TC-SEC-01 安全规范与规则集 CRUD（P0）

**前置**：A-ROOT；`/data-access/rules`。
**UI**：
1. 新建安全规范，填写名称/描述。
2. 新建规则或从内置规则选择，配置参数与级别（`FAILURE` 阻断 / `SUGGEST` 提示，以当前页面提供的级别为准）。
3. 保存并回到列表；编辑、复制、删除测试规范；对规范执行启用/停用。
4. 尝试删除被环境绑定的规范；确认出现 `force` 二次确认弹窗，取消后状态回滚，确认后强制生效。

**API**：
- `POST /api/entry/security/rules/specList`、`specCreate`、`specUpdateInfo`、`specDelete`、`specDetail`、`specConfig`
- `POST /api/entry/security/rules/ruleList`、`ruleSave`、`ruleDetail`、`ruleDelete`
- `POST /api/entry/security/rules/specSaveRule(s)`

**预期**：规范/规则保存后列表与详情一致；级别修改影响查询拦截；被引用对象返回 `referer` 并触发 force 流程；强制删除后绑定关系按预期清理。
**清理**：删除测试规范/规则，恢复环境绑定。

### TC-SEC-02 环境绑定与拦截级别（P0）

**前置**：TC-SEC-01 的规范；测试环境/数据源。
**UI**：
1. 在环境配置中绑定测试规范与脱敏规则集。
2. 分别用 `FAILURE`（阻断）与 `SUGGEST`（提示）规则测试查询。
3. 解绑规范，再执行同一语句，确认不再拦截。
4. 修改规则参数（如空 WHERE、UPDATE/DELETE 必须带 LIMIT、禁止 DDL/DCL），验证生效。注意“影响行数上限”属于 DML 分批/风险阈值，不是安全规则项。

**API**：`POST /api/entry/dsenv/update`、`/api/entry/envparam/bindEnvParam`；查询走工作台/`query/syncQuery`。
**预期**：绑定后立即生效（或按缓存 TTL）；`FAILURE` 阻断、`SUGGEST` 提示行为正确；解绑后恢复；不影响其他环境。
**清理**：恢复环境原绑定。

### TC-SEC-03 脱敏规则与列范围（P0）

**前置**：测试表含敏感列；`/data-access/desens`。
**UI**：
1. 新建脱敏规则，选择模式（`VALUE` 值脱敏 / `ROW` 整行脱敏）与算法（`ORIGINAL` / `HALF_MASK` / `FULL_MASK`，以页面提供为准），配置参数。
2. 将规则应用到测试表的指定列/范围。
3. 查询该列，确认掩码结果；全掩码应为 `******`，半掩码按起止位置保留。
4. 配置非法参数（如半掩码起止倒置）或未知算法，确认 fail-closed（回退全掩码）而不是明文透出。
5. 删除规则/范围，确认查询恢复原值。

**API**：
- `POST /api/entry/security/rules/ruleSave`
- `POST /api/entry/security/range/specSaveRange`、`specFetchRange`、`specDeleteRange`
- `POST /api/entry/security/support/ruleSettingDef`

**预期**：脱敏只作用于配置的列/范围；未知算法/非法参数不回退明文；删除后恢复；结果集、导出、复制出口一致。
**清理**：删除测试脱敏规则与范围。

### TC-SEC-04 脱敏豁免与审计（P1）

**前置**：具备敏感数据豁免权限的账号与无权限账号各一。
**UI**：
1. 无权限账号查看敏感列，确认掩码。
2. 有权限账号执行豁免查看，确认原值。
3. 管理员进入日志/审计，确认留下敏感数据查看记录。

**API**：查询接口 + `POST /api/entry/audit/queryAll`（按 `SENSITIVE_ORIGINAL_VIEW` 等类型筛选）。
**预期**：豁免有显式入口与审计；无权限账号无法通过参数绕过；审计不含原值。
**清理**：无（审计只增）。

### TC-SEC-05 规则变更生效与缓存（P1）

**前置**：已绑定规则的环境。
**UI**：
1. 修改规则级别/参数并保存。
2. 不重启，立即执行测试语句，确认新规则生效。
3. 解绑/重新绑定，确认缓存刷新。

**API**：规则保存接口 + 查询接口。
**预期**：变更在合理时间内生效；不出现旧规则继续拦截/放行；多节点行为一致。
**清理**：恢复规则。

### TC-SEC-06 SQL 日志与规则命中（P1）

**前置**：执行过被拦截和放行的查询。
**UI**：进入 `/manager/logs/sql`，按时间/数据源/账号筛选，查看规则命中与指纹。
**API**：`POST /api/entry/audit/sqlAudit/queryAll`、`/api/entry/audit/sqlAudit/listDs`、`/operateUser`。
**预期**：日志包含 SQL 指纹、执行结果、规则命中；不记录明文密码；分页与筛选正确。
**清理**：无。

---

## 5. 工单（PRE_DDL / PROD_DML）

### 5.1 前置数据

- 已在 `/manager/dbPair` 登记一对预发/生产测试库，归属同一项目组，状态启用。
- 已在 `/manager/projectOwnership` 建立测试项目与项目组。
- A-DEV 具备 `RDP_WORKER_ORDER_REQUEST`；A-APPR 具备审批权限；A-EXEC 具备执行权限。
- 审批通道为 Internal 时，A-APPR 能在控制台审批；External 时准备钉钉测试审批人。

### TC-TK-01 PRE_DDL 全链路（P0）

**前置**：库映射启用；预发测试库可写；执行节点在线。
**UI**：
1. 进入 `/#/ticket_create`，切换到“治理工单”。
2. 类型选“预发变更”。
3. 选择项目/项目组与“SQL 变更映射库”。
4. 输入标题、变更说明。
5. 在对应库的编辑框输入：

```sql
CREATE TABLE codex_reg_20261201_01 (
  id BIGINT NOT NULL AUTO_INCREMENT,
  name VARCHAR(64) NOT NULL DEFAULT '',
  PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
```

6. 点击“预检”，确认通过。
7. 点击“提交”，记录工单号。
8. 打开工单详情，等待自动审批、确认与执行完成；查看每个语句组的执行状态与详情。
9. 进入变更台账，确认该工单出现在台账且未合并。

**API**：
```js
await call('/api/entry/dbChangeV2/availablePairs', { projectId: 1, projectGroupId: 11, side: 'PRE' });
await call('/api/entry/dbChangeV2/check', { ticketType: 'PRE_DDL', groups: [{ pairId: 1, sqlContent: '...' }] });
const r = await call('/api/entry/dbChangeV2/submit', {
  projectGroupId: 11, ticketType: 'PRE_DDL', ticketTitle: '回归 PRE_DDL',
  description: '回归测试', groups: [{ pairId: 1, sqlContent: '...' }]
});
await call('/api/entry/dbChangeV2/groupList', { ticketId: r.data.ticketId });
```
提交后轮询 `groupList` 或从台账确认状态。

**预期**：预检通过；提交返回 `PRECHECK_PENDING`；后台预检通过后自动审批/执行；工单最终 `FINISHED`；台账可见；预发库表结构正确。
**清理**：预发库 `DROP TABLE codex_reg_20261201_01;`（若后续发布单还要用，等发布完成后清理）。

### TC-TK-02 PROD_DML（VIA_RELEASE）进入台账（P0）

**前置**：生产测试库有 `codex_reg_20261201_01` 且有数据。
**UI**：
1. 创建治理工单，类型“生产库 DML”。
2. 处理方式选“仅进入变更台账”。
3. 选择映射库，输入：

```sql
UPDATE codex_reg_20261201_01 SET remark = 'via_release' WHERE id = 1;
```

4. 预检并提交。
5. 工单详情应显示“待发布”提示；台账出现该工单，生产库数据尚未变化。

**API**：
```js
await call('/api/entry/dbChangeV2/submit', {
  projectGroupId: 11, ticketType: 'PROD_DML', approvalMode: 'VIA_RELEASE',
  ticketTitle: '回归 PROD_DML VIA_RELEASE', description: '回归测试',
  groups: [{ pairId: 1, sqlContent: "UPDATE ... WHERE id = 1;" }]
});
```
**预期**：预检通过后工单状态 `WAIT_RELEASE`；台账可选中；生产库未执行；不能直接审批执行。
**清理**：随发布单执行后恢复数据，或移出台账后手工恢复。

### TC-TK-03 PROD_DML（DIRECT）直接审批执行（P0）

**前置**：环境已配置 External 审批且申请人有钉钉身份，或使用 Internal 审批；A-APPR/A-EXEC 可用。
**UI**：
1. 创建 PROD_DML 工单，处理方式选“直接创建审批流”。
2. 提交并等待预检通过。
3. 审批人在工单详情点击“审批”，同意。
4. 执行人在工单详情点击“执行”，确认执行。
5. 查看执行结果与目标库数据。

**API**：
- 提交同上，`approvalMode: "DIRECT"`。
- 审批：`POST /api/entry/approval/approval` `{"ticketId":...,"comment":"同意","rejected":false,"returned":false}`
- 执行确认：`POST /api/entry/approval/confirm`

**预期**：预检通过后生成审批流程；审批通过后可执行；执行成功后工单 `FINISHED`；生产数据符合 SQL。
**清理**：恢复测试数据。

### TC-TK-04 预检失败与重试/修订（P0）

**前置**：A-DEV；测试表。
**UI**：
1. 分别提交以下 SQL，确认预检失败：
   - 全角分号/全角空格；
   - `SET @x = 1;`；
   - PROD_DML 中混入 `CREATE TABLE`；
   - 空 SQL 或只有注释；
   - 存储过程 `CREATE PROCEDURE`。
2. 打开状态为“预检失败”的工单详情，确认失败原因。
3. 对可重试的失败点击“重试”，确认回到预检中。
4. 点击“重新提交”，修改 SQL 后提交，确认工单重新预检。
5. 用 A-READ 打开同一工单，确认无修改入口。

**API**：
```js
await call('/api/entry/dbChangeV2/retryChecks', { ticketId: 123 });
await call('/api/entry/dbChangeV2/resubmit', {
  ticketId: 123, groups: [{ groupId: 456, sqlContent: "SELECT 1;" }], reason: '修正'
});
```
**预期**：失败原因具体到规则/行；`retryChecks` 复用原 SQL；`resubmit` 更新 SQL 并回到 `PRECHECK_PENDING`；无权限账号不能修改。
**清理**：关闭/完成测试工单。

### TC-TK-05 执行失败、退回修改与续跑（P0）

**前置**：PRE_DDL 工单；构造一条会失败的语句（如表不存在）与一条成功语句。
**UI**：
1. 提交 PRE_DDL，等待执行失败（`EXEC_FAIL` 或组状态 FAILED）。
2. 审批人/管理员在工单详情点击“退回修改”，填写原因。
3. 工单进入“退回修改”，仅 FAILED 组可编辑，SUCCESS 组只读。
4. 修改 FAILED 组 SQL，填写修订说明，重新提交。
5. 确认从失败点续跑，已成功语句不重放。

**API**：
- `POST /api/entry/dbChangeV2/returnTicket` `{"ticketId":123,"reason":"..."}`
- `POST /api/entry/dbChangeV2/resubmit`，执行失败修订时传 `expectedRevision`、`resumeFromUnitId`、`replacementSql`
- `POST /api/entry/dbChangeV2/retryGroup` `{"groupId":456}`

**预期**：退回后状态与可编辑范围正确；修订后版本递增；续跑不重复执行成功语句；最终成功或明确失败。
**清理**：清理测试表；关闭工单。

### TC-TK-06 审批拒绝、关闭与取消（P1）

**前置**：待审批工单。
**UI**：
1. 审批人点击“审批”，选择拒绝，填写意见。
2. 工单状态变为已拒绝，申请人不能执行。
3. 对另一张工单由申请人/管理员关闭。
4. 尝试对已完成工单执行关闭/修改，确认被拒绝。

**API**：`POST /api/entry/approval/approval`（`rejected=true`）、`POST /api/entry/approval/close`、`POST /api/entry/approval/cancel`。
**预期**：拒绝/关闭后不可继续执行；状态与时间线一致；已完成工单状态锁定。
**清理**：无。

### TC-TK-07 工单管理员强制处理（P1）

**前置**：A-ROOT；处于执行失败/执行中/退回修改的测试工单。
**UI**：
1. 打开工单详情，确认主账号可见“管理员强制处理”区块，普通账号不可见。
2. 对未成功的语句组执行“强制标记成功/失败/重试”，填写原因。
3. 对整单执行“强制完成/强制取消”。
4. 查看事件时间线中的 `TICKET_ADMIN_REPAIR`。

**API**：
```js
await call('/api/entry/dbChangeV2/adminRepair', { groupId: 456, action: 'RETRY', reason: '回归测试' });
await call('/api/entry/dbChangeV2/adminRepair', { ticketId: 123, action: 'DONE', reason: '回归测试' });
```
**预期**：强制操作后状态按正常规则推导；原因必填；事件留痕；普通账号调用返回权限错误。
**清理**：完成/取消测试工单。

### TC-TK-08 工单权限与可见性（P0）

**前置**：A-DEV 提交的工单；A-READ、A-TENANT-B。
**UI**：
1. A-READ 查看工单列表与详情，确认只读、无审批/执行/修改按钮。
2. A-TENANT-B 访问 A-DEV 工单 URL。
3. 非申请人尝试撤回/修订。
4. 无权限账号访问 `/ticket_create`。

**API**：`POST /api/entry/approval/queryApprovalBaseInfo`、`POST /api/entry/dbChangeV2/groupList`。
**预期**：跨租户 not-found；只读无写入口；后端对越权请求返回明确错误；页面不因按钮缺失而报错。
**清理**：无。

### TC-TK-09 工单列表、筛选与复制（P1）

**前置**：存在多种状态/类型的工单。
**UI**：
1. 在 `/#/ticket` 按状态、时间、类型筛选；翻页。
2. 点击“复制工单”，确认带入类型、项目、库映射、变更说明，标题与 SQL 为空。
3. 提交复制出的工单，确认是新工单。
4. 空列表/无结果筛选的展示。

**API**：`POST /api/entry/approval/listBasic`，以及页面抓包的列表参数。
**预期**：筛选结果正确；复制不复制标题/SQL；空状态有提示；分页边界正确。
**清理**：关闭复制的测试工单。

### TC-TK-10 提交幂等与并发（P1）

**前置**：同一 SQL、同一 `submissionKey`。
**UI**：
1. 双击提交按钮。
2. 网络慢时重复点击。
3. 用相同 `submissionKey` 提交相同内容与不同内容各一次。

**API**：
```js
await call('/api/entry/dbChangeV2/submit', { submissionKey: 'codex_reg_20261201_key', ... });
```
**预期**：双击只生成一张工单；相同 key+相同内容幂等；相同 key+不同内容被拒；列表无重复。
**清理**：关闭重复/测试工单。

### TC-TK-11 库映射与服务校验（P1）

**前置**：停用/删除测试库映射；跨项目组库映射。
**UI**：
1. 选择已停用映射，确认不可选或提交被拒。
2. 选择不属于当前项目组的映射，确认被拒。
3. 不选映射库直接提交。
4. 映射库对应数据源离线时提交/执行。

**API**：`POST /api/entry/dbChangeV2/availablePairs`、`submit`。
**预期**：不可用映射不出现在候选或被后端拒绝；错误信息具体；离线数据源不会静默成功。
**清理**：恢复映射状态。

### TC-TK-12 普通（标准）工单冒烟（P2，若未隐藏入口）

**前置**：`hideStandardTicketEntry` 关闭，普通工单入口可见。
**UI**：
1. 在创建页切换到“普通工单”，按原有流程提交一条查询/变更工单。
2. 审批、执行、查看结果。
3. 打开治理设置隐藏普通入口，确认入口消失；恢复设置。

**API**：`POST /api/entry/approval/create`、`/approval`、`/confirm`。
**预期**：普通工单主流程可用；隐藏开关生效且不破坏治理工单；恢复后入口回来。
**清理**：关闭测试工单；恢复设置。

---

## 6. 变更台账与项目归属

### TC-LG-01 台账列表、筛选与详情（P0）

**前置**：存在已完成 PRE_DDL 与待发布 PROD_DML。
**UI**：
1. 进入 `/#/dbChange/ledger`，确认两种工单都出现。
2. 按项目/项目组、未分配、数据库、工单类型筛选。
3. 点击台账详情，查看语句组、SQL、预检结果、执行状态。
4. 横向滚动，确认操作列固定在右侧。

**API**：
```js
await call('/api/entry/govledger/list', { projectId: 1, projectGroupId: 11, unassignedOnly: false });
await call('/api/entry/govledger/detail', { ticketId: 123 });
```
**预期**：台账是实时投影，满足条件的工单出现；筛选组合正确；详情与工单组状态一致；已合并工单不可再选。
**清理**：无。

### TC-LG-02 管理员移出与恢复（P0）

**前置**：A-ROOT；台账中有测试工单。
**UI**：
1. 台账行点击“移出台账”，填写原因，确认。
2. 工单从列表消失；打开“已移出”弹窗，按近一周/近一月/近半年/全部筛选。
3. 对移出工单点击“恢复”。
4. 普通账号确认看不到移出/恢复按钮。
5. 用被移出工单尝试转发布单（UI 或 API）。

**API**：
```js
await call('/api/entry/govledger/exclude', { ticketId: 123, reason: '回归测试' });
await call('/api/entry/govledger/exclusions', { range: 'WEEK' });
await call('/api/entry/govledger/restore', { ticketId: 123, reason: '恢复' });
```
**预期**：移出后列表与合并闸门同时生效；恢复后重新可合并；原因必填；非管理员被拒；已合并工单不能移出。
**清理**：恢复测试工单。

### TC-LG-03 转发布单（AUTO）（P0）

**前置**：台账中有 2 张同项目组合格工单；A-DEV 可操作。
**UI**：
1. 勾选 2 张工单，点击“创建生产发布单”。
2. 查看选中数、目标生产库、执行模式。
3. 选择“全自动依次执行完毕”，填写标题与变更说明，确认创建。
4. 跳转发布单详情，确认状态“待审批”、来源工单与 SQL 快照正确。

**API**：
```js
await call('/api/entry/govrelease/create', {
  ticketIds: [123, 124], title: '回归发布单', changeDesc: '回归测试', executionMode: 'AUTO'
});
```
**预期**：创建成功返回 releaseId；发布单状态 `APPROVING`；来源工单标记已合并；SQL 快照 hash 生成；台账中不可再次合并。
**清理**：取消测试发布单，恢复源工单。

### TC-LG-04 转发布单（PER_TICKET_CONFIRM）（P1）

**前置**：同上。
**UI**：
1. 创建发布单时选择“按源工单逐单确认执行”。
2. 审批通过后，发布单执行第一张工单后暂停，等待确认。
3. 每次确认只推进一张源工单。

**API**：创建时 `executionMode: "PER_TICKET_CONFIRM"`；执行确认走审批/执行接口。
**预期**：每单执行后暂停；确认后继续下一单；最终全部完成；暂停提示明确。
**清理**：取消或完成发布单。

### TC-LG-05 转发布单准入负例（P0）

**前置**：准备跨项目组、已合并、已移出、未完成、PROD_DML DIRECT 的工单。
**UI**：
1. 同时勾选跨项目组工单，确认创建被拒并提示具体工单。
2. 勾选已合并工单（若可选），确认被拒。
3. 通过 API 对已移出/未完成工单创建发布单。

**API**：`POST /api/entry/govrelease/create`，分别传不合格 ticketIds。
**预期**：整单创建失败，不产生半成品；错误信息包含 ticketId 与原因；无数据写入。
**清理**：无。

### TC-LG-06 项目归属修正（P1）

**前置**：台账工单未分配或归属错误；A-ROOT。
**UI**：
1. 台账行点击“修正归属”，选择项目/项目组，保存。
2. 刷新后归属更新。
3. 未分配筛选下不再出现该工单。

**API**：`POST /api/entry/govledger/ownership`，body 以页面抓包为准（ticketId + projectGroupId）。
**预期**：归属立即生效；影响台账筛选、发布单同项目组校验；普通账号无修正入口。
**清理**：恢复原归属。

### TC-LG-07 项目/项目组字典维护（P1）

**前置**：A-ROOT；`/manager/projectOwnership`。
**UI**：
1. 新增项目，再新增项目组并关联项目。
2. 编辑名称/编码/启用状态；停用项目组。
3. 在提单页选择停用项目组，确认不可用。
4. 无项目时确认“新增项目组”按钮禁用。

**API**：
- `POST /api/entry/ownership/list`
- `POST /api/entry/ownership/project/save`
- `POST /api/entry/ownership/group/save`

**预期**：字典 CRUD 正确；停用项不能用于新工单/发布单；无删除入口；非主账号/维护者不可见。
**清理**：删除或停用测试项目组（页面无删除时保留并记录）。

---

## 7. 生产发布单

### TC-RL-01 发布单审批、确认执行与完成（P0）

**前置**：TC-LG-03 创建的发布单；A-APPR/A-EXEC。
**UI**：
1. 打开发布单详情，记录发布单号、来源工单、语句组、冻结计划。
2. 审批人打开发布单对应的审批工单（`approvalId`），点击“审批”并同意。
3. 审批通过后，执行人在审批工单点击“执行”（确认执行）。
4. 发布单状态变为“执行中”，观察每组/每语句状态。
5. 完成后状态“执行完毕”；生产库结构与数据符合快照 SQL。

**API**：
- `POST /api/entry/govrelease/detail` `{"releaseId":500}`
- `POST /api/entry/approval/approval`、`/api/entry/approval/confirm`
- `POST /api/entry/govrelease/list` `{"finished":false,"days":7,"page":1,"size":20}`

**预期**：审批前不能执行；确认后自动推进；成功后发布单 `DONE`；来源 PROD_DML 工单写为 `FINISHED`；审批单状态锁定。
**清理**：恢复生产测试库数据；发布单保留或取消。

### TC-RL-02 混合发布单与执行单元（P0）

**前置**：一张 PRE_DDL（含 DDL+DML）与一张 PROD_DML 合并；MySQL 数据源。
**UI**：
1. 创建混合发布单，确认语句按源工单创建时间排序，DDL 组在前。
2. 审批并执行。
3. 展开语句组，查看最小执行单元、执行状态、耗时、影响行数。
4. 对 SELECT 语句确认结果回显。

**API**：`POST /api/entry/govrelease/detail`，检查 `stmtGroups[].stmts[].execution.units`。
**预期**：DDL/DML 顺序符合约定；执行单元状态与结果一致；SELECT 结果可见；不支持路由的语句有明确提示。
**清理**：恢复数据。

### TC-RL-03 整单退回与重提（P1）

**前置**：待审批/已审批未执行的发布单。
**UI**：
1. 发布单详情点击“退回”，填写原因。
2. 状态变为“整单退回”，来源工单回到可合并状态。
3. 点击“重新提交”，选择来源工单，重新生成待审批发布单。
4. 确认旧发布单不可再执行。

**API**：
```js
await call('/api/entry/govrelease/return', { releaseId: 500, reason: '回归测试' });
await call('/api/entry/govrelease/resubmit', { releaseId: 500, ticketIds: [123], title: '重提', changeDesc: '回归' });
```
**预期**：退回后状态 `RETURNED`；源工单恢复可合并；重提生成新快照或复用合格快照；旧单终态锁定。
**清理**：取消/完成重提单。

### TC-RL-04 语句失败：重试/修订/退回（P0）

**前置**：发布单执行中有一条会失败的语句。
**UI**：
1. 执行失败后查看失败语句卡片与错误详情。
2. 点击“重试”，确认从未成功单元继续。
3. 点击“重新编辑”，修改生产 SQL，提交修订，再重新提交执行。
4. 点击“退回修改”，确认语句进入 `REVISION`，后续处理路径正确。
5. 确认已成功语句不重跑。

**API**：
```js
await call('/api/entry/govrelease/retryStmt', { stmtId: 1 });
await call('/api/entry/govrelease/reviseStmt', {
  stmtId: 1, expectedRevision: 1, reason: '修正',
  unitChanges: [{ unitId: 'u1', sql: 'UPDATE ... WHERE id = 1;', delete: false }]
});
await call('/api/entry/govrelease/returnStmt', { stmtId: 1, reason: '退回' });
```
**预期**：重试不重跑成功单元；修订校验版本号，旧版本提交被拒；退回仅对可退回语句生效；状态与事件一致。
**清理**：取消/完成发布单。

### TC-RL-05 发布单管理员强制处理（P1）

**前置**：A-ROOT；执行失败/执行中/暂停的发布单。
**UI**：
1. 确认管理员区块可见，普通账号不可见。
2. 对单条语句执行“强制标记成功/失败/重试”，填写原因。
3. 对整单执行“强制重试/强制完成/强制取消”。
4. 查看事件与执行单元核实记录。

**API**：
```js
await call('/api/entry/govrelease/adminRepair', { stmtId: 1, action: 'SUCCESS', reason: '回归' });
await call('/api/entry/govrelease/adminRepair', { releaseId: 500, action: 'DONE', reason: '回归' });
```
**预期**：状态由语句结果推导；运行中任务被作废；原因必填；强制取消后源工单恢复可合并；审计留痕。
**清理**：完成/取消发布单。

### TC-RL-06 发布单取消与强制恢复（P1）

**前置**：待审批/执行异常发布单。
**UI**：
1. 对待审批单执行取消，确认状态“已取消”，源工单恢复。
2. 对卡住的“执行中”单执行“强制恢复”（forceRecover）。
3. 确认不会重复执行已成功单元。

**API**：`POST /api/entry/govrelease/cancel` `{"releaseId":500}`、`/govrelease/forceRecover`。
**预期**：取消后语句快照/冻结计划清理；源工单可重新合并；forceRecover 只恢复可恢复状态；不产生重复执行。
**清理**：无。

### TC-RL-07 门禁 Override（P2，按环境配置）

**前置**：具备 `GOV_SCHEMA_GATE_OVERRIDE`；构造 `UNVERIFIABLE` 门禁失败。
**UI**：
1. 失败语句卡片出现“门禁 Override”按钮，门禁类型可选 `PRECHECK` / `DIFF`。
2. 填写理由、过期时间（≤7 天）、作用范围（语句/整单），授权。
3. 重新执行，确认一次性消费。
4. 在 override 列表撤回/查看状态。

**API**：
```js
await call('/api/entry/govrelease/overrideGrant', {
  releaseId: 500, stmtId: 1, gateType: 'PRECHECK', reason: '回归', expireAt: 1765000000000
});
await call('/api/entry/govrelease/overrideList', { releaseId: 500 });
await call('/api/entry/govrelease/overrideRevoke', { id: 1 });
```
**预期**：无标签用户不可见/不可调用；理由必填；过期时间校验；`PLAN_DRIFT` 不可 override；消费后状态 `CONSUMED`。
**清理**：撤回未消费授权；完成发布单。

### TC-RL-08 路由 Override（P2，按环境配置）

**前置**：具备 `GOV_ROUTE_OVERRIDE`；发布单含 DML_BATCH 段。
**UI**：
1. 确认 DML_BATCH 阻断横幅与 route override 入口。
2. 填写理由与过期时间，授权后重试。
3. 确认与门禁 override 列表完全隔离。

**API**：`POST /api/entry/govrelease/routeOverrideGrant`、`routeOverrideList`。
**预期**：仅带冻结计划的失败语句可授权；风险提示可见；消费记录正确；两套 override 互不串用。
**清理**：撤回/完成。

### TC-RL-09 快照 hash 与冻结计划一致性（P1）

**前置**：发布单已创建。
**UI**：
1. 详情页核对语句 hash 与计划 hash 存在。
2. 刷新后 hash 不变。
3. 若具备测试环境数据库权限，篡改 `dm_prod_release_stmt` 的 SQL 后触发执行，确认被拒绝并记录 `PLAN_DRIFT`/hash 校验失败。

**API**：`POST /api/entry/govrelease/detail` 对比 `hash`/`planHash`。
**预期**：hash 防篡改；执行前校验失败拒绝执行；错误进入事件流。
**清理**：恢复被篡改数据（仅隔离环境）。

### TC-RL-10 发布单权限与隔离（P0）

**前置**：A-READ、A-DEV、A-ROOT；发布单。
**UI**：
1. A-READ 查看发布单列表/详情，确认无执行/退回/强制处理按钮。
2. 非申请人普通账号尝试执行修订后的发布单。
3. 发布单操作后确认源工单状态不被误改（除 VIA_RELEASE 成功写回）。
4. 访问其他租户发布单 URL。

**API**：`POST /api/entry/govrelease/execute`、`return`、`cancel`。
**预期**：越权返回明确错误；跨租户 not-found；源工单与发布单隔离；终态锁定。
**清理**：无。

### TC-RL-11 发布单列表 Tab 与筛选（P1）

**前置**：存在未完结与已完结发布单。
**UI**：
1. 切换“未完结/已完结”Tab。
2. 按状态、时间筛选；翻页。
3. 确认 `PARTIAL_FAILED` 留在未完结，`RETURNED/DONE/REJECTED/CANCELLED` 在已完结。

**API**：`POST /api/entry/govrelease/list`，传 `finished`、`status`、`days`。
**预期**：分区正确；切换 Tab 后状态筛选收敛；空列表有提示。
**清理**：无。

### TC-RL-12 发布单公共链接（P1）

**前置**：公网静态站点已按部署文档挂载并指向快照目录；创建发布单后响应含 `releaseLink`。
**UI**：
1. 打开 `https://<公网域名>/public/release/<token>.html`，确认无需登录可查看只读信息。
2. 篡改 token，确认返回 404；访问 `/public/release/` 与 `/api/` 路径，确认均为 404。
3. 在开发者工具 Network 中确认只加载该 HTML，没有 XHR/fetch 与外部资源。
4. 检查页面不展示连接凭据、账号密码、SELECT 结果行。
5. 推动状态到下一关键节点后刷新，确认内容与生成时间更新。

**API**：创建发布单接口返回的 `releaseLink`；不调用任何公网详情接口。
**预期**：纯静态、只读、脱敏；非法 token 不泄露数据；无写操作；移动端布局可用；关键节点刷新，非实时。
**清理**：删除测试 token 文件与记录。

---

## 8. 结构巡检与对齐 SQL

### TC-PT-01 手动巡检（P0）

**前置**：A-ROOT/具备 `GOV_DB_PAIR_MANAGE`；至少一对启用的库映射。
**UI**：
1. 进入 `/manager/schemaPatrol`，点击“启动巡检”，选择全部库映射或单个映射。
2. 观察运行状态与耗时；刷新列表。
3. 巡检完成后打开详情，查看差异表数量与明细。
4. 再次巡检，确认新记录生成。

**API**：
```js
await call('/api/entry/govPatrol/runNow', { pairId: null });
await call('/api/entry/govPatrol/runs', { page: 1, size: 20 });
await call('/api/entry/govPatrol/runDetail', { runId: 1, page: 1, size: 50 });
```
**预期**：巡检任务创建成功；状态从运行中到完成；差异类型（ONLY_PROD/ONLY_PRE/MISMATCH）与两侧结构一致；重复巡检不覆盖历史。
**清理**：无。

### TC-PT-02 差异明细与导出（P1）

**前置**：TC-PT-01 完成且有差异。
**UI**：
1. 详情页按差异类型、表名筛选。
2. 查看列/索引/主键差异解释。
3. 导出巡检结果。
4. 无差异时确认空状态。

**API**：`/api/entry/govPatrol/runDetail`。
**预期**：明细与导出内容一致；解释字段可读；空状态不报错。
**清理**：删除导出文件。

### TC-PT-03 生成对齐 SQL（P0，重点回归）

**前置**：预发与生产测试库存在三类差异；生产侧表含 `AUTO_INCREMENT` 主键。
**UI**：
1. 在巡检详情点击“生成对齐 SQL”，选择整轮或单个库映射。
2. 检查脚本顺序：CREATE → ALTER → DROP。
3. 对“仅生产有”的表，确认 `CREATE TABLE` 含 `PRIMARY KEY`、唯一键、索引、外键、表选项。
4. 对“结构不一致”的表，确认 ALTER 顺序：DROP FK → DROP INDEX → DROP PK → DROP COLUMN → ADD/MODIFY COLUMN → ADD PK → ADD UNIQUE/INDEX → ADD CONSTRAINT。
5. 复制/下载脚本，在预发测试库执行，确认 MySQL 1075 不再出现，结构与生产一致。
6. 构造含函数索引的表，确认脚本跳过该索引并计入不支持清单。

**API**：
```js
await call('/api/entry/govPatrol/alignSql', { runId: 1, pairId: null });
```
**预期**：脚本可执行；`AUTO_INCREMENT` 列有键；函数索引不导致 500/JSON 序列化错误；不支持项有清单；执行后重新巡检差异归零或仅剩预期项。
**清理**：删除测试表/恢复结构。

### TC-PT-04 停止巡检与边界（P1）

**前置**：巡检任务运行中。
**UI**：
1. 点击“停止”，确认任务停止、状态正确。
2. 对已完成任务再次停止，确认友好提示。
3. 无库映射/无表时启动巡检，确认空结果。

**API**：`POST /api/entry/govPatrol/stop` `{"runId":1}`。
**预期**：停止指令生效；不产生半截异常数据；边界场景不崩溃。
**清理**：无。

### TC-PT-05 巡检权限（P1）

**前置**：无 `GOV_DB_PAIR_MANAGE` 的账号。
**UI**：访问 `/manager/schemaPatrol`，确认菜单不可见/路由被拦；调用接口确认被拒。
**API**：`POST /api/entry/govPatrol/runNow`。
**预期**：无权限不可见且不可调用；不泄露库结构。
**清理**：无。

---

## 9. 诊断运维

### TC-DI-01 慢 SQL（P1）

**前置**：测试数据源；A-DEV 可读。
**UI**：
1. 进入 `/#/slowSql`，选择实例与时间范围（默认近 7 天）。
2. 查看 Top SQL、耗时、执行次数、建议。
3. 切换排序字段/升降序；翻页。
4. 对无数据的时间段确认空状态。

**API**：
```js
await call('/api/entry/slowSql/listInstances', {});
await call('/api/entry/slowSql/listTopSqls', { dsId: 23, startTime: '2026-11-24 00:00:00', endTime: '2026-12-01 23:59:59', sortBy: 'QueryTime', orderBy: 'desc', limit: 20, offset: 0 });
await call('/api/entry/slowSql/sqlAdvice', { dsId: 23, sql: 'SELECT ...', schema: 'test_db' });
```
**预期**：数据与数据库慢日志一致；时间跨度超过 7 天自动截断并提示；排序字段映射正确；优化建议可读（无建议显示“无需优化”）；页面无导出/终止能力。
**清理**：无。

### TC-DI-02 会话管理与终止（P0）

**前置**：测试数据源存在可终止会话（如 `SELECT SLEEP(300)`）。
**UI**：
1. 进入 `/#/session`，选择实例，加载会话列表。
2. 找到测试会话，点击终止，二次确认。
3. 查看终止结果与列表刷新。
4. 尝试终止系统/高权限会话，确认保护提示（`killable=false` 时按钮置灰并显示原因）。
5. 无权限账号查看/终止；确认只有主账号/维护者显示“终止”，且后端要求操作密码并写审计。

**API**：
```js
await call('/api/entry/session/listInstances', {});
await call('/api/entry/session/list', { dsId: 23 });
await call('/api/entry/session/kill', { dsId: 23, sessionId: 12345 });
```
**预期**：终止后会话消失、SQL 报中断；保护矩阵生效；无权限不可见或拒绝；不误杀其他会话。
**清理**：确认无残留连接。

### TC-DI-03 锁分析（P1）

**前置**：构造两会话锁等待。
**UI**：
1. 进入 `/#/lockAnalysis`，选择实例。
2. 查看锁等待链、运行中事务、最近死锁。
3. 刷新页面，确认状态更新。

**API**：
```js
await call('/api/entry/lockAnalysis/listInstances', {});
await call('/api/entry/lockAnalysis/overview', { dsId: 23 });
```
**预期**：等待链方向正确；阻塞者/等待者可区分；无锁时空状态；PostgreSQL 不显示“最近死锁”块；单块失败只降级该块；超过 60 秒的事务高亮；刷新不报错。
**清理**：回滚测试事务。

### TC-DI-04 空间占用（P1）

**前置**：测试实例有多个库/表。
**UI**：
1. 进入 `/#/space`，查看实例摘要。
2. 下钻库/Schema → 表，按大小排序。
3. 对比数据库实际统计值。

**API**：
```js
await call('/api/entry/space/listInstances', {});
await call('/api/entry/space/databases', { dsId: 23 });
await call('/api/entry/space/tables', { dsId: 23, db: 'test_db' });
```
**预期**：容量数据合理且可下钻；空库/无表不报错；大数据量不卡死。
**清理**：无。

### TC-DI-05 无锁结构变更设置（P1）

**前置**：A-ROOT；`/system/ghost`（菜单“无锁结构变更”）。
**UI**：
1. 进入设置页，查看 Ghost 与 DML 两个配置块：`ghostAutoRoute`、`ghostSizeThresholdMb`（1~1048576）、`ghostRowThreshold`（1~100000000000）、`ghostDefaultOptions` JSON；`dmlBatchAutoRoute`、`dmlRowThreshold`（1~1000000000）、`dmlBatchSize`（1000~50000）、`dmlBatchIntervalMs`（0~60000）、`dmlLagThresholdSec`（1~3600）、`dmlBatchTimeoutSec`（10~3600）。
2. 修改参数并保存，刷新页面确认持久化。
3. 输入非法 JSON、越界值，确认 `optionsJsonInvalid`/校验提示且不静默丢弃。
4. 验证 Ghost JSON 内的 `dmlBatchSize` 与顶层 DML `dmlBatchSize` 互不覆盖。
5. 分别对 Ghost/DML 执行“恢复默认”，确认写空串回退后端默认而不是写入前端默认值。

**API**：
- `POST /api/entry/user/config/getCurrUserConfigs`
- `POST /api/entry/user/config/upsertUserConfigs`

**预期**：两个配置块独立保存且互不覆盖；非法值被拒绝；保存是逐 KV upsert，部分失败有明细；不是管理员不可访问；恢复默认后行为正常。
**清理**：恢复原配置。

### TC-DI-06 SQL 执行管理（P1）

**前置**：A-ROOT/维护者；`/system/sqlExecution`。
**UI**：
1. 查看各执行节点的并发配置与当前负载。
2. 修改每节点最大线程数并保存；观察是否即时生效。
3. 查看数据源负载/执行队列。
4. 输入超范围值，确认校验。

**API**：
- `POST /api/entry/sqlExecution/overview`
- `POST /api/entry/sqlExecution/configure`
- `POST /api/entry/sqlExecution/databaseLoad`

**预期**：配置保存成功且有范围校验；新值在下一轮调度生效；运行中任务不被中断；非授权账号不可见。
**清理**：恢复原并发配置。

### TC-DI-07 诊断权限与时间窗口（P1）

**前置**：A-NOAUTH、A-READ。
**UI**：无权限账号访问四个诊断页；只读账号查看但不终止会话。
**API**：`session/kill`、`slowSql/listTopSqls`。
**预期**：无权限数据源不可选；只读不能终止；默认 7 天窗口；越权请求被拒。
**清理**：无。

---

## 10. 账号、角色、权限组与库映射

### TC-AC-01 子账号管理（P0）

**前置**：A-ROOT；`/manager/account`。
**UI**：
1. 新增子账号：账号、姓名、角色、手机/邮箱、初始密码；保存。
2. 编辑姓名/角色/状态；停用再启用；解锁。
3. 在编辑弹窗中修改密码（当前版本通过 `updateSubAccount` 提交密码字段）。
4. 删除测试子账号。
5. 账号/手机/邮箱重复时提交。

**API**：
```js
await call('/api/entry/user/manager/ctrlAddSubAccount', {});
await call('/api/entry/user/manager/listSubAccounts', { page: 1, size: 20 });
await call('/api/entry/user/manager/addSubAccount', { /* 页面抓包字段 */ });
await call('/api/entry/user/manager/updateSubAccount', { /* 变化字段 */ });
await call('/api/entry/user/manager/deleteSubAccount', { uid: '<uid>' });
```
**预期**：新增后可用新账号登录；停用后不能登录；重复校验生效；密码不回显；删除后授权回收。
**清理**：删除测试子账号。

### TC-AC-02 角色与权限标签（P0）

**前置**：A-ROOT；`/manager/role`。
**UI**：
1. 新建角色，勾选权限树（含必选只读节点），保存。
2. 查看内置角色不可编辑/删除。
3. 编辑自定义角色，增加/移除权限，保存。
4. 未选任何权限时提交。
5. 删除自定义角色。

**API**：
```js
await call('/api/entry/role/listRole', { page: 1, size: 20 });
await call('/api/entry/role/listRoleAuthLabelTree', {});
await call('/api/entry/role/createRole', { roleName: 'codex_reg_role', authLabelList: ['RDP_WORKER_ORDER_REQUEST'] });
await call('/api/entry/role/updateRole', { roleId: 1, roleName: 'codex_reg_role', authLabelList: [...] });
await call('/api/entry/role/deleteRole', { roleId: 1 });
```
**预期**：权限树保存后立即生效；内置角色受限；必选节点不可取消；删除后关联账号权限变化符合预期。
**清理**：删除测试角色，恢复账号角色。

### TC-AC-03 权限组（P0）

**前置**：A-ROOT；`/manager/permGroup`。
**UI**：
1. 新建权限组（编码/名称/部门映射）。
2. 进入详情：基本信息、成员、资源权限三个 Tab。
3. 添加/移除成员。
4. 给组授予数据源权限、回收权限。
5. 停用/启用/删除测试组。

**API**：
```js
await call('/api/entry/permGroup/list', { page: 1, size: 20 });
await call('/api/entry/permGroup/create', { groupCode: 'codex_reg', groupName: '回归组', dingDeptIds: [] });
await call('/api/entry/permGroup/memberAdd', { groupId: 1, uids: ['<uid>'] });
await call('/api/entry/permGroup/resourceGrant', { groupId: 1, authKind: 'DataSource', resId: 23, resPaths: ['/'], authLabels: ['QUERY'] });
```
**预期**：成员/资源授权正确；停用组后成员不再获得新授权；资源回收立即生效；无权限按钮隐藏。
**清理**：删除测试组，回收授权。

### TC-AC-04 批量授权与权限申请闭环（P1）

**前置**：多个测试子账号；权限申请工单。
**UI**：
1. 进入批量授权页，选择多个账号。
2. 进入权限树，批量授予/回收资源权限。
3. 回到账号列表确认各账号权限。
4. 发起权限申请 → 审批 → 我的权限可见。

**API**：`/api/entry/auth/batchModifyUserAuth`、`/api/entry/approval/createDataSourceAuthApproval`、`/approval`。
**预期**：批量操作原子性合理（部分失败有明细）；返回成功条数；申请审批闭环；越权拒绝。
**清理**：回收授权；关闭工单。

### TC-AC-05 库映射（P0）

**前置**：A-ROOT；`/manager/dbPair`。
**UI**：
1. 新建库映射：预发数据源/库、生产数据源/库、归属项目组、备注。
2. 编辑归属/状态/备注；确认编辑态数据源/库名不可改。
3. 停用映射，确认提单页不可选；重新启用。
4. 删除测试映射。
5. 库名候选加载失败时手动输入。

**API**：
```js
await call('/api/entry/dbPair/list', { page: 1, size: 20 });
await call('/api/entry/dbPair/create', { /* 页面抓包字段 */ });
await call('/api/entry/dbPair/update', { /* 页面抓包字段 */ });
await call('/api/entry/dbPair/delete', { id: 1 });
```
**预期**：映射唯一性/必填校验；停用影响提单与台账；删除有引用保护；无权限按钮隐藏。
**清理**：删除测试映射。

### TC-AC-06 权限显隐矩阵（P0）

**前置**：五种角色账号。
**UI**：逐页检查新增/编辑/删除/审批/执行/强制处理/移出台账/override 按钮的显隐。
**API**：用无权限账号直接调用对应写接口。
**预期**：前端隐藏与后端拒绝一致；不依赖前端隐藏作为安全边界。
**清理**：无。

---

## 11. CI/CD

### TC-CICD-01 发布流创建与启停（P1）

**前置**：A-ROOT/具备 `DM_CICD_FLOW_MANAGE`；Git 仓库可访问。
**UI**：
1. 进入 `/#/cicd`，点击“创建项目”，选择“单发布流”或“编排”。
2. 填写基本信息、目标数据源/库、脚本路径、默认分支、触发方式。
3. 保存后查看详情；启用/停用；归档/恢复；删除测试流。
4. 有子流/运行中任务时验证禁用/删除保护。

**API**：
```js
await call('/api/entry/cicd/flow/list', {});
await call('/api/entry/cicd/flow/create', { /* 页面抓包字段 */ });
await call('/api/entry/cicd/flow/update', { /* 页面抓包字段 */ });
await call('/api/entry/cicd/flow/switch', { flowId: 1, enabled: true });
await call('/api/entry/cicd/flow/archive', { flowId: 1 });
await call('/api/entry/cicd/flow/delete', { flowId: 1 });
```
**预期**：创建后详情字段正确；启停/归档保护生效；删除有确认；子流生命周期由父流管理。
**清理**：删除/归档测试流。

### TC-CICD-02 手动触发与变更记录（P1）

**前置**：TC-CICD-01 的流；测试分支有 SQL 变更。
**UI**：
1. 在流详情点击“触发发布流”，选择分支/环境，确认。
2. 进入“变更记录”查看状态、SQL diff、工单联动。
3. 点击变更记录进入详情，查看执行阶段。
4. 构造失败（SQL 语法错误/目标库不可用），确认失败状态可重试。

**API**：
- `POST /api/entry/cicd/flow/triggerChange`
- `POST /api/entry/cicd/change/changeList`、`changeDetail`、`changeSqlPreview`

**预期**：触发后生成变更记录；状态推进正确；diff 与仓库一致；失败有原因；可重试/关闭。
**清理**：归档测试流；关闭测试工单。

### TC-CICD-03 Webhook/回调配置（P2）

**前置**：发布流；可访问的回调地址。
**UI**：
1. 在流详情配置 Webhook URL/密码/触发 token。
2. 复制 Webhook URL，用测试请求触发（GitLab/GitHub 测试推送）。
3. 配置回调地址与通知方式，触发一次变更，确认回调收到结果。
4. 配置错误地址/密码，确认失败提示。

**API**：`/api/entry/cicd/flow/callbackConfig`、`triggerConfig`、`triggerSnapshot`。
**预期**：Webhook 触发成功生成变更；回调负载包含状态；错误配置可见失败；token 不回显。
**清理**：清除测试 Webhook/回调配置。

---

## 12. 集成

### TC-INT-01 IM / Webhook（P1）

**前置**：A-ROOT；测试钉钉/飞书/企业微信机器人。
**UI**：
1. 进入 `/integrations/im`，新增 IM 配置，填写 Webhook 与签名。
2. 点击测试，确认测试群收到消息。
3. 编辑、停用、删除；配置错误 URL 测试。
4. 在环境/CI/CD 中选择该 IM 作为通知渠道。

**API**：
- `POST /api/entry/devops/im/list`、`add`、`update`、`delete`、`test`
- `POST /api/entry/devops/im/defList`

**预期**：测试消息可达；错误配置提示具体；新增不强制先测试成功；只改显示名时 webhook/secret 不清空；签名/密钥不回显；删除被变更流程引用的 IM 时后端拒绝且前端无 force 重试。
**清理**：删除测试 IM 配置。

### TC-INT-02 Git Ops（P1）

**前置**：A-ROOT；GitLab/GitHub 测试仓库与 token。
**UI**：
1. 进入 `/integrations/git`，新增 SCM 配置，测试连接。
2. 编辑、删除；配置错误仓库/token。
3. 在 CI/CD 发布流中选择该仓库。

**API**：`/api/entry/devops/scm/list`、`add`、`update`、`delete`、`test`、`defList`。
**预期**：新增 SCM 先测试连接，失败不入库；GitLab `http://` 未勾选“已知晓明文传输”被拒；测试返回项目数与服务版本；token 不回显；编辑失败可 force 重试；删除后关联发布流不可用并提示。
**清理**：删除测试 SCM。

### TC-INT-03 审批桥接设置（P1）

**前置**：测试审批通道（Internal/External）；钉钉桥接测试服务。
**UI**：
1. 进入 `/integrations/approval`，确认页面是“钉钉桥接设置”，配置桥接地址、公网地址、超时（1000~60000 ms）、出站开关、OA 台账 Secret/AK。
2. 只修改一个非密钥项并保存，确认只提交脏值；密钥字段保持空白，不覆盖已存值。
3. 输入非 https 公网地址或超时越界，确认校验拦截。
4. 测试“恢复默认”，确认 7 个 KV 被清空并回退后端默认。
5. 在环境配置中绑定 External 审批模板；提交一张测试工单，确认桥接发起外部审批。
6. 在发布单/工单详情查看出站状态与错误；“重新发起”后确认新流程 ID。

**API**：
- `POST /api/entry/user/config/getCurrUserConfigs`
- `POST /api/entry/user/config/upsertUserConfigs`
- `/api/entry/approval/listTemplates`、`addTemplate`、`removeTemplate`、`refreshTemplates`（模板绑定在环境配置）
- `/api/entry/approval/reissueFlow`
- 桥接回调接口见 `tests/governance/dingtalk_bridge.md`

**预期**：脏值保存；密钥不回显且不被空值覆盖；公网地址/超时校验生效；恢复默认回退后端默认；External 工单进入待审批；出站失败可见并可重发；回传后状态正确；Internal 通道不受桥接影响。

**排障**：若“重新发起”返回 `HTTP 503` 且桥接错误为 `Post "http://<ip>:8222/api/open/dbchange/releases/detail": ... connection refused`，表示**桥接侧配置的 OpenCDM API 地址不可达**，不是控制台缺陷。处理：在 autoOps 所在主机/容器执行 `curl -sS http://<控制台地址>:8222/healthcheck`；确认控制台端口对桥接侧开放（Docker 需发布到 `0.0.0.0`，WSL/虚拟机需端口转发）；把 autoOps 的 OpenCDM API 基地址改为该可达地址并重载配置，再点“重新发起”。
**清理**：恢复桥接与审批通道配置；关闭测试工单。

### TC-INT-04 SSO / OIDC / LDAP（P1，按环境）

**前置**：测试 IdP；A-ROOT。
**UI**：
1. 进入 `/integrations/sso`，新增对应类型配置（OIDC/LDAP/AD）。
2. 保存并测试连接/回调。
3. 退出后用 SSO 登录；首次登录完成账号补全。
4. 停用 SSO，确认本地登录仍可用（按配置）。

**API**：
- `POST /api/entry/user/config/getCurrUserConfigs`
- `POST /api/entry/user/config/upsertUserConfigs`
- `POST /api/entry/dmGlobalSettings`（查看 `loginDef`）
- `POST /api/entry/requestJumpUrl`
- 登录：`POST /login`、`POST /loginMfaValid`

**预期**：SSO 配置生效；编辑时密码留空保留旧密钥；保存 SSO 后 `PASSWORD` 仍在 `accountAuthType` 中，本地登录不被移除；首次登录自动注册/补全；错误配置不影响本地登录。
**清理**：删除测试 SSO 配置。

### TC-INT-05 通知与消息（P2）

**前置**：IM 配置；工单/发布单状态变化。
**UI**：
1. 提交工单、审批、执行失败、发布完成，分别观察 IM 消息。
2. 订阅/取消订阅某项目消息。
3. 检查消息内容不包含敏感数据。

**API**：状态流转接口 + IM 配置接口。
**预期**：关键事件按配置发送；内容与状态一致；无敏感凭据；取消订阅后不再发送。
**清理**：恢复订阅配置。

---

## 13. 日志与审计

### TC-LOG-01 操作日志（P0）

**前置**：A-ROOT/具备 `RDP_OP_AUDIT_READ`；已产生新增/修改/删除/授权操作。
**UI**：
1. 进入 `/manager/logs`，按时间、账号、资源类型、操作类型筛选。
2. 打开详情，查看操作对象、结果、链路字段；确认无明文凭据。
3. 导出日志，核对列与筛选结果。
4. 按工单/发布单/指纹筛选。

**API**：
```js
await call('/api/entry/audit/queryAll', { /* 页面抓取筛选字段 */ });
await call('/api/entry/audit/detail', { id: 1 });
await call('/api/entry/audit/export', { /* 同筛选 */ });
await call('/api/entry/audit/queryListCondition', {});
```
**预期**：默认查询最近 1 天；按用户/资源/审计类型/安全级别/通道/工单/发布单/指纹筛选正确；详情可打开；导出为异步任务且需要 `RDP_OP_AUDIT_EXPORT`；导出列以当前实现为准；敏感值脱敏；无权限不可访问。
**清理**：删除导出文件。

### TC-LOG-02 SQL 日志（P1）

**前置**：执行过查询/工单。
**UI**：
1. 进入 `/manager/logs/sql`，按数据源、账号、时间筛选。
2. 查看 SQL 指纹、执行结果、规则命中。
3. 分页与详情。

**API**：`/api/entry/audit/sqlAudit/queryAll`、`listDs`、`operateUser`。
**预期**：默认最近 1 天；按数据源/操作人/发起方/状态筛选正确；改写 SQL 有 diff；指纹稳定；无密码；分页正确；保留天数范围 1~60 天，读取失败时回退默认值而不阻断页面。
**清理**：无。

### TC-LOG-03 审计保留期与清理（P2）

**前置**：A-ROOT；可修改 retention 配置的环境。
**UI**：
1. 查看当前保留期配置。
2. 临时改小保留期，等待清理任务（或手动触发），观察旧日志清理。
3. 恢复默认值。

**API**：配置 KV 接口（页面抓包）+ `audit/queryAll`。
**预期**：清理只删过期数据；不影响新日志；恢复配置后行为正常。
**清理**：恢复 retain 配置。

### TC-LOG-04 审计导出与权限（P1）

**前置**：只读账号/无审计权限账号。
**UI**：访问日志页与导出按钮，确认不可见或被拒。
**API**：`POST /api/entry/audit/export`。
**预期**：无权限拒绝；导出文件可打开；不泄露其他租户日志。
**清理**：删除导出文件。

---

## 14. OpenAPI

> 所有 OpenAPI 用例使用 §0.6 的 `oapi.py`。签名失败时 HTTP 499/498/497；业务失败 HTTP 200 + `code="0"`。
> 测试账号需具备数据源授权；跨租户用例使用 A-TENANT-B 的 AK/SK。

### TC-OA-01 签名与认证（P0）

**前置**：A-DEV 的 AK/SK；`dmEnableMCP` 状态已知。
**API**：
1. 正确签名调用 `/api/open/dbchange/ownership/list` → `code="1"`。
2. 缺少一个公共参数 → HTTP 499。
3. 错误 SK → HTTP 497。
4. 不存在/禁用 AK → HTTP 498。
5. 时间戳偏差 >5 分钟 → HTTP 497。
6. BodyDigest 与 body 不一致 → HTTP 497。

**预期**：错误码与文档一致；响应体为 `{}`；不泄露账号是否存在之外的信息。
**清理**：无。

### TC-OA-02 同步查询（P0）

**前置**：A-DEV 对测试数据源有查询权限。
**API**：
```python
call("/api/open/query/syncQuery", {
  "levels": ["1", "23", "test_db"],
  "queryType": "RequestQuery",
  "queryString": "SELECT 1;",
  "queryForce": False
})
```
再验证 `RequestPlan`、多条语句、SQL 错误、超时、无权限数据源。
**预期**：结果集字段完整；规则/脱敏生效；错误在 `msgList`；无权限拒绝；HTTP 200 + `code` 正确。
**清理**：无。

### TC-OA-03 数据源浏览（P0）

**API**：
1. `POST /api/open/datasource/dsSettings`（空 body）
2. `POST /api/open/datasource/listDs` `{}`
3. `POST /api/open/datasource/detailDs` `{"dataSourceId":23}`
4. `POST /api/open/datasource/listLevels` `{"levels":[]}` → 环境；`{"levels":["1"]}` → 数据源；逐级下钻。
5. `POST /api/open/datasource/listLeaf` `{"levels":["1","23"],"leafType":"RdbTable"}`

**预期**：只返回有权限的数据源；层级 `objName/objId/objType` 可继续下钻；无权限/不存在返回空或 null；MCP 关闭时返回 `AI_MCP_DISABLE_ERROR`。
**清理**：无。

### TC-OA-04 工单查询（P0）

**API**：
1. `POST /api/open/dbchange/tickets` `{"dbName":"test_db","page":1,"size":20}`
2. `POST /api/open/dbchange/tickets/statements` `{"ticketId":123}`
3. `POST /api/open/dbchange/tickets/detail` `{"ticketId":123}`

**预期**：按数据源授权过滤；字段完整（ticketId/type/status/execStatus 等）；语句组与预检结果正确；跨租户 `data:null`。
**清理**：无。

### TC-OA-05 台账与预览链接（P1）

**API**：
1. `POST /api/open/dbchange/ledger/list` `{"ticketType":"PRE_DDL","promoted":false,"pageNum":1,"pageSize":20}`
2. `POST /api/open/dbchange/ledger/preview` `{"ticketIds":[123,124]}`

**预期**：台账按租户可见；排除表生效；预览返回原始对象（非信封）含 `riskLevel` 与 `ticketLink`；链接 3 天有效、匿名只读。
**清理**：无。

### TC-OA-06 发布单详情与创建（P0）

**API**：
1. `POST /api/open/dbchange/releases/detail` `{"releaseId":500}`
2. `POST /api/open/dbchange/releases/create`：

```json
{
  "ticketIds": [123, 124],
  "title": "OpenAPI 回归发布",
  "changeDesc": "回归测试",
  "executionMode": "AUTO"
}
```

**预期**：创建成功返回 `releaseId/releaseNo/ticketId`；准入校验与 UI 一致；重复 ID 去重；跨项目组/已移出/未完成拒绝且 `msg` 具体；发布单进入 `APPROVING`；External 直连场景提示不会自动发起外部审批。
**清理**：取消测试发布单。

### TC-OA-07 提交、重提与重试检查（P0）

**API**：
```python
call("/api/open/dbchange/tickets/submit", {
  "ownerAccount": "zhangsan", "ticketType": "PROD_DML", "approvalMode": "VIA_RELEASE",
  "ticketTitle": "OpenAPI 回归", "description": "回归测试",
  "projectGroupId": 11,
  "groups": [{"pairId": 1, "sqlContent": "UPDATE codex_reg_20261201_01 SET remark='api' WHERE id=1;"}]
})
```
再验证：
- `PRE_DDL + VIA_RELEASE` 被拒；
- `PROD_DML + DIRECT` 缺钉钉身份/未开外部审批被拒；
- `ownerAccount` 非本租户被拒；
- `projectGroupId` 停用/不存在被拒；
- `submissionKey` 幂等；
- `tickets/resubmit`（首次失败与执行失败两种形态）；
- `tickets/retryChecks` 仅 `PRECHECK_FAILED` 可用。

**预期**：提交只代表受理，返回 `PRECHECK_PENDING`；错误信息具体；重提/重试前置状态严格；跨租户拒绝。
**清理**：关闭测试工单。

### TC-OA-08 项目归属字典（P1）

**API**：`POST /api/open/dbchange/ownership/list`（空 body）。
**预期**：返回 projects/groups；停用项 `enabled=false`；提交工单时只能用启用项。
**清理**：无。

### TC-OA-09 权限边界与租户隔离（P0）

**API**：
1. A-NOAUTH 调用 `listDs`、`syncQuery`、`tickets` → 空/拒绝。
2. A-TENANT-B 用本租户 AK 查询租户甲的 ticket/release → `data:null`。
3. 用租户甲 AK 对租户乙数据源提交工单 → 拒绝。
4. 台账/发布单详情按租户可见，不按数据源过滤。

**预期**：与文档 §5 权限边界一致；不泄露对象存在性；错误信息不包含敏感字段。
**清理**：无。

### TC-OA-10 MCP 开关（P2）

**前置**：根账号偏好 `dmEnableMCP` 可切换。
**API**：关闭后调用 `datasource/*` → `AI_MCP_DISABLE_ERROR`；开启后恢复。
**预期**：开关即时生效；错误码正确；不影响非 MCP 接口。
**清理**：恢复开关。

---

## 15. 公共链接

### TC-PUB-01 工单汇总只读页（P1）

**前置**：通过 OpenAPI `ledger/preview` 获取 `ticketLink`（`/public/release/<16位token>.html`）。
**UI**：
1. 未登录浏览器打开链接，确认展示风险等级、过期时间、工单 SQL 与状态。
2. Network 中确认只加载该 HTML，无 API 请求与外部资源；修改 token 返回 404。
3. 检查页面无编辑/审批入口。

**API**：无（纯静态页，公网不提供 `/api/entry/public/tickets/*`）。
**预期**：匿名只读；非法/过期 token 返回 404；不泄露账号/连接信息；窄屏无横向溢出。
**清理**：删除测试快照文件与链接记录。

### TC-PUB-02 发布单只读页（P1）

**前置**：发布单创建响应中的 `releaseLink`（`/public/release/<token>.html`）。
**UI**：
1. 打开链接，查看状态、来源工单、按库 SQL、执行单元、事件。
2. 在 `PER_TICKET_CONFIRM + PAUSED` 时确认暂停提示。
3. 非法 token / 目录路径 / `/api/` 路径均为 404；构造过期后等待清理任务。
4. 移动端宽度。

**API**：无（纯静态页）；内容在创建、审批、执行等关键节点重写。
**预期**：只读、脱敏；刷新读取最近一次快照而非实时请求；无横向溢出。
**清理**：无。

---

## 16. 异常、边界与并发

### TC-NFR-01 网络异常与恢复（P1）

**UI**：
1. 查询/提交过程中断网，观察 loading、错误提示、重试。
2. 恢复网络后刷新，确认状态与服务端一致。
3. 后端 500/超时（可由测试环境注入）时，不显示“成功”。

**预期**：不误报成功；不产生重复工单；错误可恢复；有 requestId 便于排查。
**清理**：恢复网络。

### TC-NFR-02 双击与重复提交（P1）

**UI**：工单提交、发布单创建、审批、会话终止、巡检启动各双击一次。
**预期**：只产生一次操作；按钮 loading/禁用；重复请求幂等或被拒。
**清理**：清理重复数据。

### TC-NFR-03 分页与空数据边界（P1）

**UI**：工单/台账/发布单/日志/诊断页分别验证 0 条、1 条、每页边界、最后一页、越界页码。
**预期**：空状态有提示；分页不重复/不丢数据；越界回到合理页或空列表；表格不溢出。
**清理**：无。

### TC-NFR-04 超长与特殊字符（P1）

**UI**：
1. 工单标题 480 字符、变更说明 2048 字符、移出原因 1024、强制处理原因 500，分别验证边界与超限。
2. 输入中文、emoji、单引号、`<script>`、`%`、换行。
3. 长 SQL（数万字符）粘贴与预检。

**API**：提交接口验证后端长度校验。
**预期**：前端限制与后端校验一致；超限有提示；特殊字符正确转义显示；不触发 XSS；长 SQL 不卡死页面。
**清理**：清理测试工单。

### TC-NFR-05 并发审批/执行（P2）

**UI**：两个审批人同时审批同一工单；两个执行人同时确认；两个管理员同时强制处理。
**预期**：只有一次生效；另一方收到状态已变化提示；不出现双执行/双写。
**清理**：无。

### TC-NFR-06 响应式与主题（P2）

**UI**：在 1440×900、1024×768、390×844 下检查列表、详情、弹窗、SQL 编辑器；切换明暗主题。
**预期**：无遮挡、无页面级横向溢出；操作按钮可达；主题下文字对比度可读。
**清理**：恢复窗口与主题。

### TC-NFR-07 刷新、前进后退与多标签（P1）

**UI**：在工单详情/发布单详情执行中刷新、前进后退、复制标签页打开同一单。
**预期**：状态最终一致；轮询/自动刷新不重复叠加；关闭标签后无残留请求。
**清理**：关闭多余标签。

---

## 17. 已知限制与验收口径

以下为当前实现的明确边界，测试时按“已知限制”记录，不作为缺陷（除非与需求冲突）：

1. **函数索引**：MySQL 8 函数索引（functional key part）无法用列名表达，结构读取会跳过该索引；生成的对齐 SQL 不包含函数索引，需 DBA 手工补建。
2. **结构巡检范围**：仅支持 MySQL 族；含生成列（`GENERATED`）的表不自动生成 DDL；分区、触发器、视图、存储过程不在比对范围；非 MySQL 族不支持自动生成。
3. **External 审批直连**：普通账号通过 OpenAPI 直接创建发布单时不会自动发起外部审批，发布单可能停在 `APPROVING`；应由审批桥接创建或改用 Internal 通道。
4. **发布单与源工单隔离**：发布单操作不修改源工单；唯一写回是 VIA_RELEASE 生产 DML 全部成功后置为 `FINISHED`；已 `FINISHED` 的治理工单审批状态锁定。
5. **gh-ost 前提**：大表 DDL 需有主键/唯一键，且不能走 SSH/SSL 直连；不满足时转普通 ALTER，可能长时间锁表；大表加索引应使用 `ALTER TABLE ... ADD INDEX`。
6. **DML 分批**：仅单表 + WHERE + 无 `ORDER BY/LIMIT/CTE/PARTITION/索引提示` 的语句可分批；无键大表 DML 直接拒绝（`DML_NO_KEY`）；分批任务运行中没有取消接口，需先在异步任务中停止。
7. **执行单元**：仅 MySQL 支持 v2 执行单元；存储过程、会话控制、事务冲突等结构会被拒绝；已成功单元在重试/修订中不会重跑。
8. **回滚**：平台提供回滚 SQL 模板/补偿建议，但不保证自动回滚；恢复类型标注为推断值，“未演练”是常态，不能视为已验证。
9. **普通工单**：`hideStandardTicketEntry` 开启时普通工单入口隐藏；关闭后普通工单与治理工单并存。
10. **审计保留期**：导出列数与保留期以当前部署配置为准；部分安全审计行为只在数据库出口可见。
11. **公共链接**：工单汇总链接默认 3 天有效；发布单公共页为只读快照，不是实时审批入口。
12. **数据库方言**：v2 执行单元、大 DML 分批、gh-ost 等能力有数据库版本/类型前提，测试前确认目标库版本。

---

## 18. 清理与收尾

1. 删除所有 `codex_reg_*` 测试表；确认预发/生产测试库无残留。可先查询再删除：

```sql
SELECT table_name FROM information_schema.tables
WHERE table_schema = DATABASE() AND table_name LIKE 'codex_reg_%';

DROP TABLE IF EXISTS codex_reg_20261201_01;
```
2. 取消/完成所有测试工单与发布单；确认无 `EXECUTING/APPROVING/PAUSED` 残留。
3. 移除测试数据源、库映射、项目/项目组、权限组、角色、子账号、IM/Git/SSO 配置；或明确保留并记录。
4. 回收测试授权与临时角色；恢复环境的安全规范/脱敏/审批绑定。
5. 停止测试巡检任务；确认无运行中的 gh-ost/分批任务。
6. 关闭测试会话与结果窗口；删除导出文件与下载文件。
7. 清除环境变量中的 AK/SK；如测试中重置过 AK/SK，确认调用方已换新。
8. 汇总 PASS/FAIL/SKIP，附失败用例的 requestId、日志时间段与截图路径；不要附任何凭据。

---

## 19. 本版本专项回归（2026-12-03 上线包）

> 本章只覆盖本次上线包的新增/修复点，作为 §1~§18 的补充；通用主链路仍按前文章节执行。
> 先执行本章 P0，再按 §0.7 最小验收集展开。所有写入类用例只允许使用 `codex_reg_*` 测试表和隔离数据源。

### TC-REL-01 启动装配与过滤器隔离（P0）

**目的**：确认 OpenAPI 与 MCP 的请求体缓存过滤器各自注册，console 可正常启动。
**前置**：按本次构建产物重新部署 console；MCP 开关状态已知。
**步骤（部署/API）**：
1. 按部署方式重新构建并启动 console（后端工作目录 `backend/`）。
2. 检查启动日志：不应出现 `required a single bean, but 2 were found`、`APPLICATION FAILED TO START`、`Unable to start web server`。
3. 调用 `POST /api/open/datasource/dsSettings`（空 body，需 AK/SK）→ `code="1"`。
4. 若 `dmEnableMCP=true`：调用 `POST /api/mcp/clouddm` 的 `initialize` 与 `tools/list` → 正常返回；若关闭则记录 SKIP 并说明原因。
**预期**：启动成功；`/api/open` 与 `/api/mcp` 均可读取请求体并完成验签；两个过滤器互不影响。
**清理**：无。

### TC-REL-02 OpenAPI/MCP 请求体上限（P0）

**目的**：验证 10MB 应用层限制与 413 行为。
**前置**：测试环境可直连 console 或经 nginx（`client_max_body_size 64m`）。
**API**（用 §0.6 的签名脚本，body 为 `{"pad":"x..."}`）：
1. `/api/open/dbchange/ownership/list`，body 约 9.9MB → 通过签名层并返回业务响应。
2. 同接口，body 10MB+1 字节 → HTTP 413，响应体 `{}`，不进入业务逻辑。
3. 若 MCP 开启，对 `/api/mcp/clouddm` 重复 1/2 → 同样受 10MB 上限约束。
4. 经 nginx 调用第 2 步 → 仍应是应用返回的 413（检查响应头/体，排除 nginx 自身的 HTML 错误页）。
**预期**：10MB 以内放行；超过即 413；不产生业务数据；请求体超限不触发 OOM。
**清理**：无。

### TC-REL-03 SQL 审计执行结果记录（P0）

**目的**：确认控制台、OpenAPI、工单执行三条路径都记录 SQL 文本与执行结果；查询只记录成功/失败和总条数，不记录全量结果。
**前置**：测试数据源可写；`dm_exec_sql_audit` 可读。
**步骤**：
1. 控制台执行 `SELECT id, name FROM codex_reg_... ORDER BY id LIMIT 25;`。
2. 控制台执行 `UPDATE codex_reg_... SET remark='audit' WHERE id=1;`。
3. OpenAPI `syncQuery` 执行同样的 SELECT。
4. 创建并执行一条包含 DML 的测试工单（或使用既有发布单执行链）。
5. 查询审计表：

```sql
SELECT id, requester, status, affect_line, query_id, LEFT(exec_sql, 120) AS sql_head
FROM dm_exec_sql_audit
ORDER BY id DESC LIMIT 20;
```

**预期**：
- 每条 SQL 都有审计行，`exec_sql` 保存 SQL 文本；
- SELECT 行 `status=SUCCESS` 且 `affect_line` 等于实际返回总条数（示例 25，不是分页 30 或 0）；
- DML 行 `affect_line` 等于影响行数；
- 执行失败时 `status=FAILURE` 且有错误信息；
- 审计表不含结果集行内容；完成后不存在长期 `PENDING` 孤儿行（RPC/会话失败场景按已知限制记录）。
**清理**：删除/还原测试数据；恢复 remark。

### TC-REL-04 WebSocket 断开与重连（P0）

**目的**：确认客户端断开只记 WARN、不刷 ERROR 堆栈，且前端自动重连。
**前置**：控制台已登录；`alone.log` 可读。
**步骤（UI）**：
1. 打开 `/sql`，确认 `WS_SYS_STATUS` 正常，并执行一次查询。
2. 关闭标签页/刷新页面（或 DevTools 切离线 5 秒再恢复）。
3. 观察日志与页面：
   - 日志出现 `WS[...]:TRANSPORT_CLOSED`（WARN），不出现带 `EOFException` 堆栈的 `TRANSPORT_ERROR`（ERROR）；
   - 新页面/恢复网络后 3 秒内 WebSocket 重连，查询工作台可继续执行。
4. 断开期间发起长查询，恢复后确认查询会话仍可用；结果丢失按当前实现记录，不作为本次缺陷。
**预期**：断开是正常生命周期；日志级别正确；重连自动完成；无 `WS_RES_ERROR` 回写死连接。
**清理**：无。

### TC-REL-05 结构巡检函数索引（P0，MySQL 8.0.13+）

**目的**：确认函数索引不再导致 schema patrol 读取失败或误报漂移。
**前置**：预发/生产成对的 MySQL 8 测试库；测试表存在。
**步骤**：
1. 在预发库执行 `CREATE INDEX idx_lower_name ON codex_reg_... ((LOWER(name)));`（如已存在则跳过）。
2. 执行：

```sql
SELECT TABLE_SCHEMA, TABLE_NAME, INDEX_NAME, EXPRESSION
FROM information_schema.STATISTICS
WHERE COLUMN_NAME IS NULL;
```

3. 触发 `/manager/schemaPatrol` 手动巡检，覆盖该表。
4. 检查日志与差异结果。
**预期**：
- 日志不再出现 `JsonMappingException: Null key for a Map not allowed in JSON`；
- 该表正常参与比对，不被当作“不存在”；
- 函数索引 key part 被跳过，不生成错误的普通索引对齐 SQL；
- 两侧结构一致时无漂移；单侧有函数索引时差异描述可解释，不产生破坏性对齐 SQL。
**清理**：按测试需要保留或 `DROP INDEX idx_lower_name ON codex_reg_...;`。

### TC-REL-06 代理层行为（P1，按实际部署）

**目的**：确认 nginx 不会吞掉后端 JSON 错误、不会提前 504、不会掐断 WS。
**前置**：nginx 配置已按上线版本调整（`proxy_intercept_errors off`、`proxy_read_timeout`/`proxy_send_timeout` 足够、WS location 3600s）。
**步骤**：
1. 用错误签名调用 OpenAPI → 应返回后端 `497` + `{}`，不是 nginx HTML。
2. 构造 503（初始化/升级模式）→ 应返回后端 JSON 信封，不是 nginx 错误页。
3. `syncQuery` 执行 `SELECT SLEEP(55);` → 应在约 54 秒收到后端 `Query timeout(54 sec)` 信封，不是 nginx 504。
4. 保持 `/sql` 页面 10 分钟不操作 → WebSocket 不应被代理断开。
5. 通过 nginx 发送 10MB+1 的 OpenAPI body → 应看到应用 413（而非 nginx 1MB 413）。
**预期**：错误响应与超时语义由后端决定；WS 空闲不被代理回收；请求体上限与配置一致。
**清理**：无。

### TC-REL-07 工单 SQL 长度边界（P1）

**目的**：确认工单表单没有查询入口的 2MB 字符限制，实际瓶颈与部署配置一致。
**前置**：隔离测试环境；nginx `client_max_body_size 64m`。
**步骤**：
1. 在工单编辑器粘贴约 3MB 的测试 SQL（可由多条注释/小语句组成，避免真实执行）。
2. 提交并观察：不应返回 413；应进入预检并以业务错误（语法/规则/超时）说明问题。
3. 若需要验证 64MB 边界，仅在隔离环境执行一次，禁止在生产触发。
**预期**：工单入口不受 `syncQuery` 的 2MB 字符限制；超大脚本以业务错误或预检失败呈现，不出现网关 413（除非超过 nginx 配置）。
**清理**：关闭测试工单；不提交执行。

### TC-REL-08 执行单元与 SELECT 结果回显（P1）

**目的**：覆盖本次执行单元与 SELECT 结果回显能力。
**前置**：MySQL 测试库；发布单执行链可用。
**步骤**：
1. 创建一个包含 SELECT 与 DML 的测试发布单（或工单），走审批/确认/执行。
2. 打开发布单详情与执行单元结果。
3. 对照 `dm_exec_sql_audit` 与执行明细。
**预期**：SELECT 单元结果按当前设计回显（成功/行数/摘要）；DML 影响行数正确；已成功单元重试不重跑；执行明细与审计一致。
**清理**：完成/取消测试发布单。

### TC-REL-09 OpenAPI 文档一致性抽查（P1）

**目的**：确认两份文档的路径、字段、错误语义与当前实现一致。
**API**：按 `docs/reference/openapi-reference.cn.md` 与 `docs/reference/openapi-user-guide.cn.md` 的示例，抽查：
- `ownership/list`、`tickets/detail`、`ledger/list`（GET/POST）、`ledger/preview`、`releases/confirm`、`releases/execute`、`execution/verify`、`execution/recover`（后两者在无真实失联任务时 SKIP 并说明）；
- `syncQuery` 的 54 秒、固定自动提交、结果条数上限；
- 认证错误码 497/498/499 与 10MB/413。
**预期**：文档中的方法、路径、必填字段、响应信封与实际一致；发现不一致按文档缺陷记录并修正文档。
**清理**：无。

---

## 附录 A：状态字典

### A.1 工单状态

| 状态 | 含义 |
|---|---|
| `PRE_INIT_WAIT` / `PRE_INIT_RUN` | 预发初始化等待/执行中 |
| `WAIT_APPROVAL` | 待审批 |
| `WAIT_CONFIRM` | 待确认执行 |
| `WAIT_EXEC` / `EXECUTING` / `RUNNING` | 等待执行/执行中 |
| `WAIT_RELEASE` | 待发布（PROD_DML VIA_RELEASE） |
| `FINISHED` | 已完成 |
| `EXEC_FAIL` | 执行异常 |
| `REVISION` | 退回修改 |
| `PRECHECK_PENDING` / `PRECHECK_FAILED` | 预检中/预检失败 |
| `CLOSED` / `REJECTED` / `CANCELLED` | 已关闭/已拒绝/已取消 |

### A.2 发布单状态

| 状态 | 含义 |
|---|---|
| `APPROVING` | 待审批 |
| `APPROVED` | 已审批待执行 |
| `MODIFIED_WAIT_EXEC` | 修订后待执行 |
| `EXECUTING` | 执行中 |
| `PAUSING` / `PAUSED` | 正在暂停/已暂停（逐单确认模式） |
| `REVISING` | 执行退回修改 |
| `DONE` | 执行完毕 |
| `PARTIAL_FAILED` | 执行异常（可重试） |
| `RETURNED` | 整单退回（等重提） |
| `REJECTED` / `CANCELLED` | 已拒绝/已取消 |

### A.3 语句/组执行状态

`PENDING` 待执行、`EXECUTING` 执行中、`SUCCESS` 执行成功、`FAILED` 执行失败、`REVISION` 退回修改、`SKIPPED_VERIFIED` 人工确认已生效。

## 附录 B：关键错误码与提示

| 场景 | 关键码/提示 | 处理 |
|---|---|---|
| OpenAPI 缺参数 | HTTP 499 | 补齐 6 个公共参数 |
| OpenAPI AK 无效 | HTTP 498 | 检查账号状态/AK |
| OpenAPI 签名错误 | HTTP 497 | 检查 SK、BodyDigest、时间戳、编码 |
| 台账移出非候选 | `LEDGER_EXCLUDE_NOT_CANDIDATE` | 确认工单当前在台账且未合并 |
| 恢复无有效行 | `LEDGER_EXCLUDE_NOT_EXCLUDED` | 确认已移出 |
| 移出工单被合并 | `GOV_RELEASE_TICKET_EXCLUDED` | 先恢复再合并 |
| 已完成工单被改状态 | `GOV_TICKET_FINISHED_LOCKED` | 终态锁定，属预期 |
| 大 DML 无键 | `DML_NO_KEY` / 无可用主键提示 | 补主键/唯一键或分批 |
| 全角字符 | 行列位置提示 | 改半角 |
| 执行计划结构不支持 | 事务/会话/存储过程提示 | 按 SQL 约束改写 |
| MCP 关闭 | `AI_MCP_DISABLE_ERROR` | 开启 `dmEnableMCP` |

## 附录 C：现有深度文档索引

| 文档 | 用途 |
|---|---|
| `docs/reference/openapi-user-guide.cn.md` | OpenAPI 字段、签名、权限边界、SQL 约束 |
| `docs/reference/openapi-reference.cn.md` | 字段级接口契约 |
| `docs/governance/rollout-runbook.md` | 治理 v2 灰度、台账、发布单、管理员强制处理 |
| `docs/governance/sql-execution-unit-implementation.md` | 执行单元与修订规则 |
| `tests/governance/dingtalk_bridge.md` | 钉钉审批桥接联调 |
| `tests/governance/prod-verification.md` | 真库验证 Chain One/Two、安全底线、DENY 矩阵 |
| `tests/dml/lockfree_dml.md` | DML 分批测试契约 |
| `tests/ghost/lockfree_ddl.md` | gh-ost 测试契约 |
| `tests/uat/e1~e9` | 安全加固与验收专项用例 |
| `tests/frontend/` | 各页面可重复浏览器流程 |

## 附录 D：建议执行顺序（一天）

| 时段 | 内容 |
|---|---|
| 上午 1 | BASE-01~08、DS-01~07、SQL-01~08（冒烟与核心可用性） |
| 上午 2 | SEC-01~06、TK-01~04（规则与工单主链路） |
| 下午 1 | TK-05~12、LG-01~07、RL-01~06（修订、台账、发布单主链路） |
| 下午 2 | RL-07~12、PT-01~05、DI-01~07（门禁、巡检、诊断） |
| 下午 3 | AC-01~06、CICD-01~03、INT-01~05、LOG-01~04（管理面） |
| 下午 4 | OA-01~10、PUB-01~02、NFR-01~07、清理与汇总 |

> P0 用例必须全部 PASS；P1 允许带已知限制通过；P2 可按环境裁剪。任何 P0 FAIL 需在交付说明中列明影响范围与规避方式。