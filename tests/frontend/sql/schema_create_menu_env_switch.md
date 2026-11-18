# 环境开关控制 SQL 工作台右键「新建schema」菜单

## Purpose

验证数据源环境级开关 `allow_create_schema`(EnvParamKeys.ALLOW_CREATE_SCHEMA,默认关闭)对 SQL 工作台对象树右键菜单「新建schema」入口的显隐控制:

- 环境管理页可启用/关闭该开关并持久化(走既有 bindEnvParam/unbindEnvParam 通道)。
- 开关启用的环境:该环境下数据源在对象树 **实例节点** 与 **schema 节点** 右键均出现「新建schema」,点击后原流程(命名弹窗 → 生成 DDL)不变。
- 开关未启用/未配置:右键菜单无「新建schema」项,其余菜单项零变化。
- 主要防止的回归:菜单误显示(默认关闭语义被破坏)、开关切换后菜单不生效、其余右键菜单项被误伤、dsEnvId 为空数据源报错。

## Scope

- 页面与路由:`/system/env`(环境管理,`frontend/src/views/system/env.vue`)、`/sql`(SQL 工作台,`frontend/src/views/sql/index.vue` + `components/DataSourceTree.vue`)。
- 入口:环境管理表格「允许新建schema」列 a-switch;工作台对象树节点右键菜单(`onContextmenu`)。
- 关联接口与状态:
  - `POST /api/entry/envparam/listEnvParamForSec` → 行数据 `DmEnvParamOpenVO.allowCreateSchema`;
  - `POST /api/entry/envparam/bindEnvParam`(paramKey=`allow_create_schema`, paramValue=`true`)/ `unbindEnvParam`;
  - `POST /api/entry/browse/listLevels`(levels=[envId] 时 INSTANCE 节点 `objAttr.allowCreateSchema` 由后端聚合;levels=[envId, dsId] 的 detailLevels 刷新路径同样带出);
  - 前端判定:`DataSourceTree.vue#isSchemaCreateAllowed()`(attr.dsEnvId 非空且 attr.allowCreateSchema === true)。
- 关联源码:`backend .../sdk/model/env/EnvParamKeys.java`、`.../envparam/DmEnvParamServiceImpl.java`、`.../browse/BrowseServiceImpl.java`;`frontend/src/views/system/env.vue`、`frontend/src/views/sql/components/DataSourceTree.vue`、`frontend/src/locales/{zh,en}.json`。
- 不覆盖:后端 DDL 执行拦截(明示范围外,手敲 `CREATE SCHEMA/DATABASE` 不受本开关影响,仍走既有安全规则/工单);其他右键菜单项的显隐逻辑;实时推送(开关生效以重新加载树数据/重新进入工作台为准,不要求 websocket 推送)。

## Preconditions

- 服务地址:本地联调环境,前端 dev server 或安装包部署,后端 `http://localhost:8222` 可达。
- 账号角色与权限:
  - 环境管理操作需具备 `RDP_ENV_MANAGE` 权限的账号(主账号或维护者);
  - SQL 工作台需具备查询控制台权限(`DM_QUERY_CONSOLE`)且对测试数据源有浏览/查询授权。
- 稳定初始状态:
  - 至少存在两个环境:ENV-A(绑定至少 1 个可连通数据源 DS-A)、ENV-B(绑定至少 1 个数据源 DS-B,用于「未启用」对照);
  - ENV-A、ENV-B 的「允许新建schema」开关初始均为关闭(未启用状态)。
- 允许的数据写入范围:仅环境参数表(dm_sys_env_param)的 `allow_create_schema` 键;不执行任何真实 DDL(生成 SQL 弹窗到「生成SQL语句」为止,不点「立即执行」/不提交工单)。

## Test Data

| 编号  | 数据说明                       | 构造方式                                   | 唯一标识            | 清理方式                     |
|-----|----------------------------|----------------------------------------|-----------------|--------------------------|
| D01 | ENV-A(启用组环境)              | 复用既有环境,或使用「新建环境」创建 `codex_scm_env_a_<时间戳>` | 环境名称            | 新建的环境在 Cleanup 删除;复用环境仅恢复开关为关闭 |
| D02 | DS-A(ENV-A 下可连通数据源)        | 复用既有数据源                                | 实例名/备注          | 无需清理(不修改)              |
| D03 | ENV-B(未启用对照环境)+ DS-B      | 复用既有环境与其下数据源                           | 环境名称            | 无需清理(不修改)              |
| D04 | schema 名称(生成 DDL 弹窗输入)     | 弹窗内输入 `codex_scm_<时间戳>`                | 该名称             | 不执行 DDL,无需清理;关闭弹窗即可    |

真实边界:`allow_create_schema` 的 value 语义为字符串 `"true"`(忽略大小写)才判启用,与既有 `dm_allow_all_statements` 解析一致(后端 `StringUtils.equalsIgnoreCase("true", value)`);未配置/空值/其他值一律按关闭。开关关闭动作走 unbind(删除参数行),不是写 `"false"`。

## Suites

### SCM-SMOKE-01 环境管理页开关可见且默认关闭

- 风险/目的:P0,入口可见性与默认关闭语义(R1/R2)。
- 初始路由与状态:`/system/env`,以有 `RDP_ENV_MANAGE` 权限账号登录。
- 测试数据:D01、D03。
- 准备方法:确认 ENV-A/ENV-B 均未启用过该开关(若历史遗留为开启,先关闭恢复初始态)。
- Chrome 操作:
    1. 进入环境管理页,等待表格加载。
    2. 观察表格列头与 ENV-A/ENV-B 行的「允许新建schema」列。
- 预期结果:
    1. 表格出现「允许新建schema」列(en 语言为 "Allow Schema Creation"),位于「控制台只读」列之后,含 a-switch 开关与状态文案。
    2. ENV-A/ENV-B 行开关均为关闭态,状态文案显示「未启用」(error 色样式),与「控制台只读」列控件样式一致,无布局溢出/错位。
- 恢复/清理:无。

### SCM-MAIN-01 启用开关后实例节点与 schema 节点均出现「新建schema」

- 风险/目的:P0,核心正向链路(R2/R3,验收标准 1)。
- 初始路由与状态:SCM-SMOKE-01 之后;`/system/env`。
- 测试数据:D01、D02、D04。
- 准备方法:无额外准备。
- Chrome 操作:
    1. 在 ENV-A 行打开「允许新建schema」开关。
    2. 观察成功提示;刷新页面,确认开关状态持久为「已启用」。
    3. 导航进入 SQL 工作台(`/sql`),等待对象树加载,展开 ENV-A → DS-A。
    4. 右键 DS-A 实例节点,记录菜单项全集。
    5. 展开 DS-A 下任一 schema 节点,右键该 schema 节点,记录菜单项全集。
    6. 在实例节点菜单点击「新建schema」。
- 预期结果:
    1. 步骤 1 后出现成功提示(zh:「环境{ENV-A名} 允许新建schema开启」),开关保持开启,状态文案「已启用」。
    2. 刷新后开关仍为开启(持久化成功,走 bindEnvParam 通道)。
    3. 步骤 4/5 的右键菜单中均包含「新建schema」项,且原有其余菜单项(打开控制台、复制名称、刷新、新建表、重命名/删除 schema 等,按该 ds 类型能力)全部保留、顺序与分隔线正常。
    4. 步骤 6 弹出生成 DDL 弹窗(命名输入 + 高级配置折叠面板);输入 D04 名称后「生成SQL语句」按钮可点击,生成 `CREATE SCHEMA` 语句预览;点「关闭」退出,不执行。
- 恢复/清理:关闭弹窗;开关状态保留给 SCM-MAIN-02 复用。

### SCM-MAIN-02 关闭开关后重新进入工作台菜单项消失

- 风险/目的:P0,关闭链路与生效语义(R4,验收标准 2「开关关闭后重新右键即消失」)。
- 初始路由与状态:SCM-MAIN-01 之后(ENV-A 开关为开启,工作台已验证出现菜单项)。
- 测试数据:D01、D02。
- 准备方法:无。
- Chrome 操作:
    1. 返回 `/system/env`,关闭 ENV-A 行「允许新建schema」开关,确认提示(zh:「环境{ENV-A名} 允许新建schema关闭」)。
    2. 导航回 `/sql`(页面重挂载,树重新加载),展开 ENV-A → DS-A。
    3. 右键实例节点;再右键其下 schema 节点。
    4. 在工作台对实例节点执行右键「刷新」,再次右键实例节点与 schema 节点。
- 预期结果:
    1. 步骤 3 两类节点菜单均 **无**「新建schema」项;其余菜单项与 SCM-MAIN-01 步骤 4/5 记录一致(数量 = 原数量 - 1),分隔线无双线/悬空异常。
    2. 步骤 4 刷新后(实例节点 attr 走 detailLevels 重建)菜单仍无「新建schema」项——验证刷新路径不丢开关聚合字段。
- 恢复/清理:无(ENV-A 已恢复关闭态)。

### SCM-MAIN-03 未启用/未配置环境的数据源不受影响

- 风险/目的:P0,默认关闭与对照组(R1/R7,验收标准 2)。
- 初始路由与状态:`/sql`,ENV-A 开关关闭(SCM-MAIN-02 之后),ENV-B 从未配置过该开关。
- 测试数据:D03。
- 准备方法:可在 `/system/env` 确认 ENV-B 行开关为「未启用」。
- Chrome 操作:
    1. 工作台展开 ENV-B → DS-B,右键实例节点与其下 schema 节点。
    2. 记录两类菜单项全集,与 DS-A(SCM-MAIN-02 步骤 3 记录)对比。
- 预期结果:
    1. ENV-B 两类节点菜单均无「新建schema」项。
    2. 除「新建schema」外,DS-B 菜单项与其数据源类型能力集一致(与同类型 DS-A 的菜单全集相同),无误伤。
- 恢复/清理:无。

### SCM-STATE-01 开关切换幂等与失败回滚

- 风险/目的:P1,状态一致性(bind 重复开启→update 路径;网络失败→开关回滚)。
- 初始路由与状态:`/system/env`。
- 测试数据:D01。
- 准备方法:Chrome DevTools 将网络置为 offline(或使用 DevTools 请求拦截模拟 bindEnvParam 返回失败)仅在步骤 3 使用。
- Chrome 操作:
    1. ENV-A 行开启开关(第一次 bind=insert),刷新页面确认持久。
    2. 再关闭、再开启(第二次 bind=update 路径),每次刷新页面确认状态与最后操作一致。
    3. 断网/拦截失败状态下切换开关一次。
    4. 恢复网络,重新切换一次并刷新验证。
- 预期结果:
    1. 步骤 1/2 每次刷新后开关状态与操作一致,无重复行导致的异常(参数表按 envId+configKey 唯一)。
    2. 步骤 3 出现失败提示(zh:「环境 {ENV-A名} 允许新建schema开关更新失败。」),开关自动回滚到操作前状态。
    3. 步骤 4 恢复正常,状态持久。
- 恢复/清理:恢复网络;将 ENV-A 开关置回关闭。

### SCM-PERMISSION-01 无环境管理权限账号只读

- 风险/目的:P1,权限边界(既有 RDP_ENV_MANAGE 语义零变化)。
- 初始路由与状态:以无 `RDP_ENV_MANAGE` 权限的子账号登录,进入 `/system/env`。
- 测试数据:D01。
- 准备方法:确认该子账号对 DS-A 有工作台查询权限(用于第 2 步)。
- Chrome 操作:
    1. 观察「允许新建schema」列开关是否可操作,以及「操作」列(编辑/删除)是否隐藏。
    2. 该账号进入 `/sql`,右键 DS-A 实例节点。
- 预期结果:
    1. 无权限账号行为与「控制台只读」列一致(页面既有权限模式;若列对其隐藏/禁用则新列同样隐藏/禁用,不出现越权可写控件)。
    2. 工作台菜单按 ENV-A 当前开关状态显示(关闭→无「新建schema」),不报错。
- 恢复/清理:切回管理账号。

### SCM-LIFECYCLE-01 多标签页/长时间停留后开关状态

- 风险/目的:P2,生命周期(不要求实时推送的边界确认)。
- 初始路由与状态:两个标签页:T1=`/system/env`(管理账号),T2=`/sql`(同账号)。
- 测试数据:D01、D02。
- 准备方法:先确认 ENV-A 开关关闭,T2 树已加载。
- Chrome 操作:
    1. T1 开启 ENV-A 开关。
    2. T2 不刷新,直接右键 DS-A 实例节点。
    3. T2 刷新页面(或导航离开再回到 `/sql`),重新右键实例节点与 schema 节点。
- 预期结果:
    1. 步骤 2:已加载的树数据不实时推送,菜单可能仍无「新建schema」(可接受,记录实际行为;不得报错)。
    2. 步骤 3:重挂载后菜单出现「新建schema」,两类节点一致——「重新打开右键菜单即生效」以树重新加载为准。
- 恢复/清理:T1 关闭 ENV-A 开关。

### SCM-BOUNDARY-01 不适用说明

- value 边界(空值/非 "true" 字符串)无法通过 UI 构造(UI 只写 `"true"` 或 unbind 删行),由后端解析规则保证(与 `dm_allow_all_statements` 同一 `equalsIgnoreCase("true", …)` 消费代码),标记不适用;替代验证为后端既有测试回归 + Code Review。
- 极限/并发(大量环境、深层树)对本开关无新增风险面:开关为环境级单布尔,树结构不变,标记不适用。

## Cleanup

1. 将 ENV-A(及测试中动过的其他环境)「允许新建schema」开关恢复为关闭(初始态)。
2. 删除测试期间新建的环境(如 `codex_scm_env_a_<时间戳>`);复用环境不删除。
3. 关闭遗留的生成 DDL 弹窗/工作台标签页,恢复 DevTools 网络设置为在线。
4. 确认无遗留 `allow_create_schema` 参数行处于测试开启状态(环境管理页开关全部为「未启用」即达成)。

## Skip Conditions

- 无 `RDP_ENV_MANAGE` 权限测试账号时,SCM-PERMISSION-01 可 SKIP,以代码走查(env.vue 既有 myAuth 权限模式对新列同样生效)作为替代验证,并在结果中记录覆盖缺口。
- 无法模拟 bind/unbind 失败(无 DevTools 拦截条件)时,SCM-STATE-01 步骤 3 可 SKIP,失败回滚逻辑以与 `handleAllowAllStatementsChange` 同构代码走查替代。
- ENV-B 或无环境数据源在测试租户不存在时,SCM-MAIN-03 的对应子场景 SKIP 并记录;「未启用环境不显示」子场景不可跳过(可用 ENV-A 关闭态覆盖)。
- 所有场景均不得在生产环境执行开关写操作。
