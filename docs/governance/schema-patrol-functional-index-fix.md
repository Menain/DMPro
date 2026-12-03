# Schema Patrol 函数索引报错修复（2026-12-03）

## 现象

`alone.log` 在 ERROR 级别持续出现：

```
detailLevel error.msg:JsonMappingException: Null key for a Map not allowed in JSON
  ... DefaultRdbMetaService.fetchSelectObject:152
  ... MetaRServiceProvider.fetchSelectObject:171
  ... SchemaPatrolServiceImpl.fetchTable:693
```

触发链路：schema patrol（结构巡检）→ `realTimeFetchSelectObject` → MySQL 插件读取 `INFORMATION_SCHEMA.STATISTICS`。

## 根因

MySQL 8.0.13+ 的**函数索引**（`CREATE INDEX ... ((lower(col)))`）在 `INFORMATION_SCHEMA.STATISTICS` 中：

- `COLUMN_NAME` 为 **NULL**；
- 表达式在 `EXPRESSION` 列。

MySQL 插件 `MyMetaProviderUtils` 用列名作为 key 组装 `HashMap` 后再 `JsonUtils.toJson`（`storageType` / `subPart` / `subOrder` / `subSort` 等）。Jackson 默认不允许 Map 的 key 为 null，于是抛 `JsonMappingException`，导致该表元数据获取失败。

此外，`fetchPrimaryUnique` 的 join 条件只按 `CONSTRAINT_NAME = INDEX_NAME` 关联，`TABLE_CONSTRAINTS` 中与函数索引同名的约束行可能把 `COLUMN_NAME = NULL` 的行送进主键/唯一键处理路径。

对巡检的实际影响：

- `SchemaPatrolServiceImpl.fetchTable` 捕获异常后返回 `null`，该表被当作“不存在”；
- 如果 pre/prod 只有一侧有函数索引，另一侧正常返回 → 指纹不一致，**误报结构漂移并生成对齐 DDL**；
- 两侧都失败时该表被静默跳过，同时每张表每轮产生两条 ERROR 日志。

## 修复

`dsc-common-mysql`：

1. `MyMetaProviderUtils.convertIndex`：`COLUMN_NAME` 为空时跳过该 key part（普通/唯一索引路径）。
2. `MyMetaProviderUtils.mapToUkExt`：`COLUMN_NAME` 为空时跳过（唯一键路径）。
3. `MyMetaProviderUtils.mapToPkExt`：`COLUMN_NAME` 为空时跳过（主键路径；正常主键不会出现函数 key part，但 MySQL 兼容系可能返回，做防御）。
4. `MyTableEditorUiDataSpi`：表编辑器回填索引/主键列时跳过空列名，避免同样以 null 作为 JSON map key。

> 1、2 两处保护此前已存在于工作区（未提交），本次补齐 3、4 并补单测；**当前 pre-prod 运行的构建不包含这些保护**，需要重新构建/部署后才能消除该 ERROR。

## 验证

- 新增 `MyMetaProviderUtilsFunctionalIndexTest`（3 例）：`convertIndex` / `mapToPkExt` / `mapToUkExt` 在 `COLUMN_NAME = NULL` 时跳过且不抛异常。
- `./gradlew :dsc-common-mysql:test` 通过。
- `./gradlew :dsc-common-mysql:compileJava` 通过。

## 部署后确认

在目标 MySQL 实例执行：

```sql
SELECT TABLE_SCHEMA, TABLE_NAME, INDEX_NAME, EXPRESSION
FROM information_schema.STATISTICS
WHERE COLUMN_NAME IS NULL;
```

返回的表就是本轮巡检报错的表。重新部署后重跑 schema patrol，对应表应能正常参与比对，ERROR 日志消失。