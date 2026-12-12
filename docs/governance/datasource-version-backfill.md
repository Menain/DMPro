# 数据源版本自动回填

## 背景

无锁 DML 分批（`DML_BATCH`）在工单预检和发布单元判定时有一道数据源版本门：MySQL 主版本必须 ≥ 8，PostgreSQL 主版本必须 ≥ 15。版本取自 `dm_ds.version`。

历史创建/编辑流程没有把连接测试返回的版本写回 `dm_ds.version`，导致 UI 创建的数据源普遍是空串。空串无法解析主版本，版本门直接返回 false——**不路由、不报错、没有日志**，工单和发布单都会按普通语句整条执行。gh-ost 路由没有版本门，所以会出现“gh-ost 能路由、DML 分批不触发”的不对称现象。

## 修复后的行为

### 新建 / 编辑数据源

- `DmDsWebServiceImpl.addDs` / `updateDs` 在保存前检查版本：
  - 已有版本：跳过，不增加任何连接；
  - 版本为空：调用一次连接测试（`DmDsService.testConnect`）取得服务端版本，写入提交的 `configMap`，随数据源一起落库到 `dm_ds.version`；
  - 探测失败：只记录 WARN，保存流程照常继续，不阻塞创建/编辑。

### 存量数据源

- 首次工单预检或发布单元判定调用 `DmlBatchServiceImpl.isBatchRouteSupportedDs` 时，如果版本为空，会实时连接数据源探测版本：
  - 成功：写回 `dm_ds.version`，本次判定直接使用探测到的版本；
  - 失败：记录 WARN，本次保持直连，下次判定再试；
  - 即使版本落库失败（例如只读预览事务），本次判定仍使用探测到的版本，不丢路由。
- 版本非空但不可解析（如 `unknown`）仍按保守策略**不路由**，并输出 WARN。
- 只对 MySQL / PostgreSQL 探测；其他数据源不发起连接、不输出版本告警。

## 日志

```text
[DmlBatch] backfilled data source version, dsId=2, version=8.0.32
[DmlBatch] detect data source version failed, dsId=2: ...
[DmlBatch] persist data source version failed, dsId=2: ...
[DmlBatch] data source 2 version 'unknown' is not parsable; DML batch routing stays disabled
[version detection failed on save] data source version detection failed on save, dsType=MySQL, host=...
```

## 验证

```bash
cd backend && ./gradlew :cgdm-console:test \
  --tests "com.clougence.clouddm.console.web.service.dmlbatch.DmlBatchServiceProbeTest" \
  --tests "com.clougence.clouddm.console.web.service.govticket.impl.DmlBatchRoutePrecheckTest"
```

部署后：

1. 新建或编辑一次数据源，确认 `dm_ds.version` 写入了实际版本；
2. 对存量数据源直接提交一张新工单，预检时自动回填；
3. `precheck_result` 中出现 `dmlBatchRoutes[].route=DML_BATCH` 和 `segments[].type=DML_BATCH` 即表示路由成功；
4. 若要立即人工回填，可执行 `UPDATE dm_ds SET version='8.0.32' WHERE id=<dsId>;`（版本以 `SELECT VERSION()` 为准）。

## 边界

- 版本门仍然存在：MySQL < 8、PG < 15、非 MySQL/PG 数据源继续直连，不生成分批任务。
- 自动探测只发生在版本为空时；版本已存在时不增加连接开销。
- 发布单和工单各自判定；已 FINISHED / DONE 的单据不会因回填而重算，需要新建工单或发布单。
- 无数据库迁移。