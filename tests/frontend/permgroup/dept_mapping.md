# 权限组钉钉部门绑定 + SSO 默认权限组配置

## Purpose

验证权限组与钉钉部门的绑定维护（创建/编辑表单的 tags 下拉、字典「名称 (ID)」展示、手填未知 ID 兼容、绑定回显、清空语义）与 SSO 设置页 OIDC 区块的「默认权限组」下拉可存可清。重点防止的回归：绑定保存后不落库或不回显、手填 ID 被前端下拉拒绝、编辑清空后详情仍显示旧绑定、默认权限组清空后仍生效（配置值未置空）、无权限组管理权限的账号打开 SSO 表单触发全局错误弹框、字典下拉出现「名称 (ID)」乱码或裸 ID 丢失。

首次建号自动加组的端到端链路（OIDC 回调 → 补全建号 → 命中绑定组/默认组 → dm_auth_res 展开）依赖能下发部门 claim 的测试 IdP，本文档只覆盖其配置管理面，链路本身见 Skip Conditions。

## Scope

- 页面与路由：权限组列表 `/#/manager/permGroup`（创建弹窗）、权限组详情 `/#/manager/permGroup/:groupId`（基本信息 + 编辑弹窗）、SSO 设置 `/#/integrations/sso/create` 与 `/#/integrations/sso/OIDC/edit`。
- 入口：列表页「创建权限组」按钮；详情页「编辑」按钮；SSO 页「添加」OIDC 或既有 OIDC 卡片进入编辑。
- 关联接口与状态：`/api/entry/permGroup/create|update|detail|list`（FO 新增 `dingDeptIds`，VO 新增 `dingDepts[{deptId,deptName}]`）、`/api/entry/permGroup/deptDictList`（新只读端点，返回 `[{deptId,deptName,lastSeen}]`，last_seen 倒序）、`rdpUserConfigGetCurrUserConfigs` / `rdpUserConfigUpsertUserConfigs`（新 key `oidcDeptDefaultPermGroupId`，存 dm_perm_group.id 字符串，空串=关闭兜底）。
- 关联源码：`frontend/src/views/system/permGroup/{index.vue,detail.vue,deptUtils.js}`、`frontend/src/views/system/sso/{constant.js,form.vue}`、`frontend/src/services/http/api/permGroup.js`；后端 `PermissionGroupController.deptDictList`、`PermGroupServiceImpl.replaceDeptBindings/loadDeptBindings`、`RootUserConfig.oidcDeptDefaultPermGroupId`。
- 不覆盖：OIDC 真实建号自动加组与字典被动沉淀（见 Skip Conditions）；权限组成员/资源授权展开语义（既有权限组流程）；`upsertUserConfigs` 白名单与 HIGH 审计的后端内部机制（后端套件覆盖）。

## Preconditions

- 本地 `DmAloneLauncher` 已启动，访问地址 `http://127.0.0.1:8222/`。
- Chrome 已登录主账号（或持有 `RDP_PERM_GROUP_MANAGE` + `RDP_PRI_USER_KV_CONF_W` 的子账号）。
- 至少存在一个 ACTIVE 权限组（供默认权限组下拉选择；可临时创建）。
- 部门字典表允许为空（环境从未有带部门 claim 的 OIDC 登录）——此时字典下拉无选项、全靠手填 ID，属正常状态，不是缺陷。
- 允许的数据写入范围：仅创建/修改/删除 `codex_dept_` 前缀的权限组，以及 `oidcDeptDefaultPermGroupId` 单个配置项。

## Test Data

| 编号 | 数据说明 | 构造方式 | 唯一标识 | 清理方式 |
|------|---------|---------|---------|---------|
| D01 | 绑定测试权限组 | 权限组页创建，组编码/名称 `codex_dept_<ts>` | `codex_dept_<ts>` | 列表页删除该组 |
| D02 | 手填部门 ID（字典必不存在） | tags 下拉键入 `9001001` 回车 | `9001001` | 随 D01 删除 |
| D03 | 字典部门（如有） | 从下拉选择显示为「名称 (ID)」的选项 | 字典 deptId | 随 D01 删除 |
| D04 | 列宽边界部门 ID | 键入 64 位数字串（后端 `dept_id varchar(64)`，FO `@Size(max=64)`）；再备 65 位串验证拒绝 | 64/65 位串 | 随 D01 删除 |
| D05 | 默认权限组配置值 | SSO OIDC 表单下拉选 D01 组 | 组 id 字符串 | 恢复原值（原为空则清空保存） |

边界依据：`UpdatePermGroupFO/CreatePermGroupFO.dingDeptIds` 为 `@Size(max=100)` 列表、元素 `@Size(max=64)`（后端校验，超限返回错误提示）；`dingDeptIds` 传 `null`=绑定不动、传 `[]`=清空（design §6 契约，前端表单恒传数组）。

## Suites

### DEPT-SMOKE-01 创建表单部门字段可达

- 风险/目的：P0，创建弹窗出现「钉钉部门」tags 下拉且可交互。
- 初始路由与状态：`/#/manager/permGroup`，已登录。
- 测试数据：无。
- 准备方法：无。
- Chrome 操作：
    1. 点击「创建权限组」。
    2. 确认表单含 组编码/组名称/描述/钉钉部门 四项，「钉钉部门」为可多选可输入的 tags 下拉。
    3. 点开下拉，观察选项（字典为空时无选项，属正常）。
    4. 关闭弹窗。
- 预期结果：
    1. 弹窗打开无报错。
    2. 「钉钉部门」字段可见，label 走 i18n（中文环境显示「钉钉部门」，非 key 原文）。
    3. 字典非空时选项显示「名称 (ID)」，字典缺失名称时裸显 ID；字典为空时无选项且无错误弹框。
    4. 弹窗关闭，列表无变化。
- 恢复/清理：无。

### DEPT-MAIN-01 创建带绑定 + 详情回显

- 风险/目的：P0，绑定随创建落库并在详情回显（含手填 ID 兼容）。
- 初始路由与状态：`/#/manager/permGroup`。
- 测试数据：D01、D02、D03（如有）。
- 准备方法：无。
- Chrome 操作：
    1. 创建组 `codex_dept_<ts>`，「钉钉部门」键入 `9001001` 回车，再从下拉选择一个字典部门（如有）。
    2. 提交，确认成功提示、弹窗关闭、列表出现新组。
    3. 进入该组详情「基本信息」，查看「钉钉部门」项。
    4. 刷新页面后再次查看。
- 预期结果：
    1. tags 下拉同时容纳手填 ID 与字典选项。
    2. 创建成功。
    3. 「钉钉部门」显示手填 `9001001`（裸 ID）与字典部门「名称 (ID)」，逗号分隔。
    4. 刷新后回显不变（已落库）。
- 恢复/清理：保留至 DEPT-MAIN-02，最终随 Cleanup 删除。

### DEPT-MAIN-02 编辑增删改绑定

- 风险/目的：P0，编辑弹窗回显、删除、追加绑定并持久化。
- 初始路由与状态：D01 组详情页（DEPT-MAIN-01 之后）。
- 测试数据：D01、D02。
- 准备方法：完成 DEPT-MAIN-01。
- Chrome 操作：
    1. 点击「编辑」，确认「钉钉部门」回显既有绑定（手填 ID 以 tag 形式出现）。
    2. 删除 `9001001` tag，保存。
    3. 查看详情基本信息。
    4. 再次编辑，键入 `9002002` 回车，保存，查看详情。
- 预期结果：
    1. 回显与详情一致。
    2. 保存成功提示。
    3. `9001001` 不再显示；其余绑定保留。
    4. `9002002` 出现（裸 ID），刷新后仍在。
- 恢复/清理：随 Cleanup 删除组。

### DEPT-MAIN-03 SSO 默认权限组可存可清

- 风险/目的：P0，`oidcDeptDefaultPermGroupId` 经 upsertUserConfigs 白名单保存、回显、清空。
- 初始路由与状态：`/#/integrations/sso`（OIDC 已启用则进编辑，未启用走创建表单并只验证字段本身，不实际启用 OIDC）。
- 测试数据：D05。
- 准备方法：记录当前「默认权限组」值（通常为空）。
- Chrome 操作：
    1. 打开 OIDC 表单，确认字段区含「默认权限组」下拉（位于角色映射之后）。
    2. 展开下拉，确认选项来自权限组列表，显示组名 + 组编码。
    3. 选择 D01 组，保存（编辑态）；创建态则只选择后不提交启用，改走已启用 OIDC 的编辑页提交。
    4. 重新进入 OIDC 编辑页，确认回显所选组名。
    5. 点击 clearable 清空，保存，重新进入。
- 预期结果：
    1. 字段可见，label 为「默认权限组」（en：Default Permission Group）。
    2. 选项与权限组列表一致；无 `RDP_PERM_GROUP_MANAGE` 权限的账号不发 `permGroup/list` 请求（见 DEPT-PERMISSION-01）。
    3. 保存成功（`upsertUserConfigs` 无白名单拒绝报错）。
    4. 回显所选组（值=组 id 字符串，显示=组名）。
    5. 清空保存后回显为空（配置值为空串=兜底关闭）。
- 恢复/清理：恢复为准备方法记录的原值。

### DEPT-BOUNDARY-01 手填 ID 边界：64 位可存 / 65 位拒绝 / 空格与重复

- 风险/目的：P1，列宽与规整口径（trim、去重、@Size 校验）。
- 初始路由与状态：D01 组编辑弹窗。
- 测试数据：D04。
- 准备方法：完成 DEPT-MAIN-01。
- Chrome 操作：
    1. 键入 64 位数字串回车，保存。
    2. 再次编辑，键入 65 位数字串回车，保存。
    3. 再次编辑，键入 ` 9003003 `（带空格）回车，再键入 `9003003` 回车，保存后查看详情。
- 预期结果：
    1. 保存成功，详情回显 64 位串。
    2. 后端校验错误提示出现（HTTP 400/业务报错），弹窗不关闭、既有绑定不被破坏。
    3. 保存成功且 `9003003` 只出现一次（前端 trim+去重或后端 normalize 生效）。
- 恢复/清理：编辑移除本场景加入的 ID。

### DEPT-BOUNDARY-02 清空全部绑定

- 风险/目的：P1，`dingDeptIds=[]` 清空语义与详情空态。
- 初始路由与状态：D01 组编辑弹窗（存在至少 1 条绑定）。
- 测试数据：D01。
- 准备方法：无。
- Chrome 操作：
    1. 删除全部部门 tag，保存。
    2. 查看详情基本信息，刷新再看。
- 预期结果：
    1. 保存成功。
    2. 「钉钉部门」显示 `-`，刷新后仍为 `-`。
- 恢复/清理：无（保持清空即可）。

### DEPT-PERMISSION-01 无权限账号行为

- 风险/目的：P1，接口权限面与 SSO 页降级。
- 初始路由与状态：以无 `RDP_PERM_GROUP_MANAGE` 但有 `RDP_PRI_USER_KV_CONF_W` 的账号登录（如无此账号见 Skip Conditions）。
- 测试数据：无。
- 准备方法：创建/借用只读子账号。
- Chrome 操作：
    1. 直接访问 `/#/manager/permGroup`，确认路由拦截或按钮不可见。
    2. 打开 SSO OIDC 编辑页，观察 network 与页面。
- 预期结果：
    1. 无「创建权限组」入口（`myAuth` 门控）。
    2. 不发出 `permGroup/list` 请求，无全局错误弹框；「默认权限组」下拉无选项但已存值以裸 id 字符串显示，保存其他字段不受影响。
- 恢复/清理：切回主账号。

### DEPT-REPEAT-01 创建弹窗双击提交

- 风险/目的：P2，防重复建组。
- 初始路由与状态：创建弹窗，填写 `codex_dept_dup_<ts>` + 手填 ID。
- 测试数据：同 D01 构造。
- 准备方法：无。
- Chrome 操作：
    1. 快速双击「确定」。
- 预期结果：
    1. 按钮进入 loading，仅创建一个组（列表只出现一行 `codex_dept_dup_<ts>`），绑定不重复（uk_group_dept 兜底）。
- 恢复/清理：删除该组。

### DEPT-LIFECYCLE-01 刷新与路由切换状态保持

- 风险/目的：P2，详情页刷新/前进后退后绑定与 Tab 状态正确。
- 初始路由与状态：D01 组详情页（有绑定）。
- 测试数据：D01。
- 准备方法：无。
- Chrome 操作：
    1. 刷新页面。
    2. 切到「成员」Tab 再切回「基本信息」。
    3. 返回列表再进入详情。
- 预期结果：
    1. 绑定回显不变。
    2. Tab 切换不丢数据、不重复请求报错。
    3. 详情与列表数据一致。
- 恢复/清理：无。

### DEPT-STATE-01 列表接口与详情一致性

- 风险/目的：P2，`permGroup/list` 的 `dingDepts` 与 `detail` 一致（同一批量装配口径）。
- 初始路由与状态：列表页 + devtools network。
- 测试数据：D01。
- 准备方法：无。
- Chrome 操作：
    1. 刷新列表页，检查 `list` 响应中 D01 组的 `dingDepts`。
    2. 进入详情，检查 `detail` 响应的 `dingDepts`。
- 预期结果：
    1. 两处 `deptId/deptName` 集合一致（字典缺失名称时两处均为 null）。
    2. 页面无 JS 报错。
- 恢复/清理：无。

## Cleanup

1. 删除本流程创建的全部 `codex_dept_*` 权限组（列表页删除入口）。
2. 将 `oidcDeptDefaultPermGroupId` 恢复为测试前记录的原值（原为空则清空保存）。
3. 关闭测试打开的多余标签页，切回常用账号。

## Skip Conditions

- **真实 OIDC 建号自动加组链路**（回调 → 补全表单 → 建号 → 命中绑定组/默认组 → 组成员与 dm_auth_res 展开即时生效、审计行 SYSTEM_AUTO）：需要能下发 `dingtalk_dept_ids`/`dingtalk_dept_names` claim 的测试 IdP（Logto）与全新未绑定账号，本地环境不具备 → **留联调执行**。替代验证：后端 `DeptPermGroupAutoGrantTest`（21 用例）钉死解析容错与匹配语义（并集/默认组回退/禁用组跳过/无 claim 短路/失败不抛出）；联调时以 SQL 核对 dm_perm_group_member/dm_auth_res/dm_mon_op_audit 落库。
- **部门字典被动沉淀**（OIDC 登录 upsert、重复登录不增行、名称覆盖、-1/空串不入表）：依赖同一测试 IdP → 同上留联调；替代验证为 `upsertDictOnLogin` 单测用例。联调前字典下拉恒为空属预期，DEPT-MAIN-01 的 D03 步骤相应跳过并记录。
- **DEPT-PERMISSION-01**：环境无法构造「有 KV 配置写权限但无权限组管理权限」的账号时 SKIP，记录缺口（接口层权限由后端 `@RequestAuth(RDP_PERM_GROUP_MANAGE)` 静态保证）。
- 不适用的 Extreme 场景（万级绑定）：`dingDeptIds` 列表上限 100（FO @Size），超限已被 DEPT-BOUNDARY-01 的拒绝路径覆盖，无需构造大数据量。
