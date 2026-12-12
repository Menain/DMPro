# 平台监控

管理员入口：管理 → 平台监控（`/#/manager/monitor`）。仅主账号与维护管理员可见，页面每 30 秒自动刷新一次，也可手动刷新。

后端接口：`POST /api/entry/platformMonitor/overview`（`AuthStrategy.RefPrimaryOrMaintainer`），所有统计按当前主账号（`puid`）隔离，多租户部署不会看到其他租户的数据。

## 指标口径

### 数据源

- 总数、正常数、异常数：统计当前主账号下的全部数据源（`dm_ds`），状态为 `Normal` 计入正常，其余（连接失败、无权限、已删除等）计入异常。
- 按类型：按数据源类型名称汇总数量。

### 活跃连接

- 当前存在会话的连接数：统计 `dm_exec_session` 中属于当前主账号数据源的会话，按数据源类型汇总。
- 这是平台侧工具会话（工作台、执行器等）的数量，不代表数据库实例的 `Threads_connected`；实例级连接请使用「SQL 执行管理」中的手动采样。

### 登录

- 今日登录用户：`dm_mon_op_audit` 中当天 `LOGIN_SUCCESS` 记录的去重 `uid` 数。
- 今日登录次数、登录失败次数：当天 `LOGIN_SUCCESS`、`LOGIN_FAIL` 的记录数。

### 当前执行

| 指标 | 来源与条件 |
|------|-----------|
| 执行中工单 | `dm_approval` 中 `ticket_status = RUNNING` 且未删除的工单数 |
| 待执行工单 | `dm_approval` 中 `ticket_status = WAIT_EXEC` 且未删除的工单数 |
| 执行中发布单 | `dm_prod_release` 中 `status = EXECUTING` 的发布单数 |
| 发布单执行语句 | `dm_prod_release_stmt` 中 `exec_status = EXECUTING` 的语句数 |
| 工单执行语句 | `dm_ticket_db_stmt` 中 `exec_status = EXECUTING` 的语句数 |
| 工作台执行语句 | `dm_exec_sql_audit` 中 `status = RUNNING` 的语句数 |
| 执行中语句合计 | 以上三类正在执行的语句数之和 |

页面同时列出执行中发布单的单号与标题，便于快速定位。

### 今日 SQL 执行量

- 范围：`dm_exec_sql_audit` 中 `operate_time` 落在当天、状态为 `SUCCESS / FAILURE / ERROR / ROLLBACK` 的语句；`RUNNING`、`PENDING` 等未结束状态不计入。
- 类型分类：优先读取语句的 `behaviors` 语义分析结果。
    - DDL：`CREATE / ALTER / DROP / RENAME`。
    - DML：`INSERT / UPDATE / DELETE / MERGE / REPLACE / IMPORT`。
    - QUERY：`READ`。
    - 其余语义或缺少 `behaviors` 的历史数据，按 SQL 首个关键字兜底归类（`CREATE/ALTER/DROP/RENAME/TRUNCATE`、`INSERT/UPDATE/DELETE/MERGE/REPLACE`、`SELECT/SHOW/DESC/DESCRIBE/EXPLAIN/WITH`），无法识别归为 OTHER。
- 环境分类：通过 `dm_ds.ds_env_id` 关联 `dm_sys_env.env_name`；未绑定环境的数据源归入「未设置环境」。
- 成功 / 失败：状态为 `SUCCESS` 计入成功，其余结束状态计入失败。

### 今日新建

- 今日新建工单：`dm_approval` 中当天创建且未删除的工单数。
- 今日新建发布单：`dm_prod_release` 中当天创建的发布单数。

## 使用边界

- 所有数值是请求时的快照，不是实时推送；页面刷新间隔内产生的变化在下次刷新后体现。
- 今日 SQL 明细按当前主账号的数据源范围读取后在内存汇总，没有数据库侧的分组聚合与分页；单日语句量非常大时，页面响应会相应变慢。
- 登录统计依赖操作审计数据；审计保留策略清理历史记录后，历史趋势不再可回溯，本页面只展示当天数据。
- 本页面只读，不提供阈值告警、历史趋势图或导出能力。