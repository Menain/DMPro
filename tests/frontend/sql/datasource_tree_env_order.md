# 数据查询页数据源树：环境排序与默认展开

## Purpose

验证数据查询页左侧数据源树的环境节点按固定业务顺序排列（OnlyReadPROD → PRE → POC → TEST → DEV，其余环境排在后面），并且每个环境节点首次进入时默认展开、环境下的实例直接可见。防止环境回到创建时间倒序、实例需要逐个手点展开、刷新后展开状态丢失等回归。

## Scope

- 页面与路由：`/#/sql`（SQL 工作台左侧数据源树）。
- 关联接口：`/console/api/browse/listLevels`（空 `levels` 返回环境列表，带 `levels` 返回下一层实例 / 库 / 模式）。
- 关联状态：树节点的 `expandedKeys`、localStorage key `clouddm_datasource_expanded_keys`、`hasStoredExpandedKeys`。
- 关联源码：
    - `backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/service/impl/RdpDsEnvServiceImpl.java`（`listDsEnv` 排序）
    - `backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/browse/BrowseController.java`（环境分支过滤保序）
    - `frontend/src/views/sql/components/DataSourceTree.vue`（`expandAllEnvironments` / `handleSetData`）
    - `frontend/src/views/sql/index.vue`（`getDataSourceData`、`listLevels`）
- 不覆盖：环境创建 / 编辑 / 删除流程、数据源授权范围、树节点的右键菜单与拖拽。

## Preconditions

- 本地 `DmAloneLauncher` 已启动，访问地址 `http://127.0.0.1:8222/`；前端用 `npm run serve:dm`，API 代理指向本地后端。
- Chrome 已登录具备数据查询权限的测试账号，且该账号至少对以下环境中的一个实例有数据源授权：
  `OnlyReadPROD`、`PRE`、`POC`、`TEST`、`DEV`，另加一个不在该清单内的自定义环境（例如 `UAT`）。
- 浏览器 localStorage 中 `clouddm_datasource_expanded_keys` 事先清空（DevTools → Application → Local Storage），用于验证「无展开记忆」的默认行为。

## Test Data

| 编号    | 数据说明                     | 构造方式                                                    | 唯一标识                     | 清理方式              |
|-------|--------------------------|---------------------------------------------------------|--------------------------|-------------------|
| SDT01 | 五个标准环境各一个有权限的实例          | 在「系统管理 → 环境管理」按需创建环境，在「数据源管理」把实例挂到对应环境并授权给测试账号 | `codex_sdt_<环境名>`         | 删除测试数据源，必要时删除测试环境 |
| SDT02 | 一个清单外自定义环境（如 `UAT`）及其实例 | 同上                                                      | `codex_sdt_uat`            | 同上                |
| SDT03 | 环境名大小写变体（如 `dev`、`Test`）  | 环境管理页创建环境名使用不同大小写                                       | `codex_sdt_case_<变体>`    | 删除测试环境            |

真实边界（环境名匹配为忽略大小写的前缀之外完全相等匹配；无排序字段）以 `RdpDsEnvServiceImpl.precedenceOf` 为准，不按经验推断。

## Suites

### SDT-ORDER-01 环境节点按固定业务顺序显示

- 风险/目的：P0，防止环境顺序回到 `gmt_create DESC`。
- 初始路由与状态：进入 `/#/sql`，树为初始状态。
- 测试数据：SDT01、SDT02。
- 准备方法：确保五个标准环境与 `UAT` 都已创建且测试账号各有至少一个可读实例。
- Chrome 操作：
    1. 观察左侧数据源树根层节点。
- 预期结果：
    1. 根层依次出现 `OnlyReadPROD`、`PRE`、`POC`、`TEST`、`DEV`；
    2. `UAT` 等清单外环境排在 `DEV` 之后；
    3. 顺序与这些环境的创建时间无关（把 `DEV` 建成最后创建的环境，仍排在 `UAT` 之前）。
- 恢复/清理：无。

### SDT-ORDER-02 环境名大小写不影响排序

- 风险/目的：P1，防止改名后顺序错位。
- 初始路由与状态：`/#/sql`。
- 测试数据：SDT03。
- Chrome 操作：把 `DEV` 环境改名为 `dev`，保存后刷新 `/#/sql`。
- 预期结果：`dev` 仍出现在 `TEST` 之后、`UAT` 之前；点击环境节点能正常展开实例。
- 恢复/清理：把环境名改回 `DEV`。

### SDT-EXPAND-01 无展开记忆时所有环境默认展开

- 风险/目的：P0，防止只有第一个环境展开、其余需要手点。
- 初始路由与状态：清空 `clouddm_datasource_expanded_keys` 后刷新 `/#/sql`。
- 测试数据：SDT01、SDT02。
- Chrome 操作：
    1. 刷新页面并等待树加载完成（约 2 秒）。
    2. 不进行任何点击，直接观察各环境节点下方。
- 预期结果：
    1. 每个环境节点都处于展开态（箭头朝下）；
    2. 每个环境节点下直接列出实例名，不需要点击展开；
    3. 实例加载失败或未授权的环境显示为空列表，不出现一直转圈的空占位。
- 恢复/清理：无。

### SDT-EXPAND-02 有展开记忆时环境仍全部展开

- 风险/目的：P1，防止恢复记忆的分支把环境折叠回去。
- 初始路由与状态：手动展开 `PRE` 下某个库 → 刷新页面。
- 测试数据：SDT01。
- Chrome 操作：
    1. 展开 `PRE` → 某个实例 → 某个库，确认该库保持展开。
    2. 刷新 `/#/sql`。
- 预期结果：
    1. 所有环境节点仍然展开、实例可见；
    2. `PRE` 下刚才展开的库仍保持展开（记忆生效）；
    3. 浏览器 console 无 `Failed to restore datasource tree state` 报错。
- 恢复/清理：无。

### SDT-STATE-01 搜索与刷新后的展开一致性

- 风险/目的：P1，防止筛选或刷新后环境被折叠、实例消失。
- 初始路由与状态：`/#/sql`，树全部环境展开。
- 测试数据：SDT01。
- Chrome 操作：
    1. 在树搜索框输入某一个实例名。
    2. 清空搜索框。
    3. 点击树工具栏的刷新按钮。
- 预期结果：
    1. 搜索结果中命中的实例可见且父环境处于展开态；
    2. 清空搜索后所有环境重新展开、实例可见；
    3. 刷新后环境顺序与默认展开行为保持一致，实例列表数据重新拉取而非显示旧缓存。
- 恢复/清理：无。

### SDT-FAILURE-01 单个环境实例加载失败不影响其余环境

- 风险/目的：P2，防止一个环境报错导致整棵树空白。
- 初始路由与状态：`/#/sql`，断开后端或让其中一个环境的实例查询失败（如把数据源连接断开）。
- 测试数据：SDT01。
- Chrome 操作：刷新页面，观察树。
- 预期结果：
    1. 其余环境仍正常展开并显示实例；
    2. 失败环境显示为空或错误提示，不阻塞其他环境渲染。
- 恢复/清理：恢复数据源连接。

## Cleanup

1. 删除 `codex_sdt_*` 测试数据源、测试环境与对应授权。
2. 清空 `clouddm_datasource_expanded_keys`，恢复刷新前的展开状态。
3. 恢复环境的原始名称大小写。

## Skip Conditions

- 环境管理页无法创建自定义环境时，SDT02 / SDT03 可标记 SKIP，但必须记录「清单外环境排序」与「大小写匹配」两项覆盖缺口。
- 无法构造「单个环境实例加载失败」时，SDT-FAILURE-01 可标记 SKIP，替代验证为后端日志确认 `listLevels` 单次失败不抛出全局异常。
- 未执行、失败或环境阻塞的场景不得标记为通过。
