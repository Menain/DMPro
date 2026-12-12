---
name: dbms-ai-sql
version: 1.0.8
description: 通过 DBMS OpenAPI 读取真实表结构与数据，按本项目可执行规范生成 MySQL / PostgreSQL 变更 SQL，并按环境权限直接执行或提交 PRE_DDL / PROD_DML 工单。凡涉及本项目的 SQL 查询、变更脚本编写、数据库结构确认、上线变更、数据订正、线上排障，都应先使用本 skill，不要凭记忆或代码里的 schema 臆测数据库。
---

# DBMS AI SQL

让 AI 直接对接本项目的数据库治理通道：**先查真实库 → 再生成 SQL → 按环境权限执行或提工单**。产出必须能在 DBMS 里直接执行或直接作为工单内容提交，不能是"看起来对"的示例 SQL。

本文件包含签名算法、接口清单、SQL 规范与工单字段；可执行客户端是同目录的 `dbms.py`。本 skill 由 DBMS 平台直接分发（`/api/skill/*`），可通过 `dbms.py` 自助检查与更新，不依赖外部市场。

## 使用前自检（必须）

每次会话第一次使用本 skill 前，先确认版本，再开始任何查询或工单操作：

1. `python3 dbms.py version`：查看本地版本；
2. `python3 dbms.py check-update`：对比服务端最新版本；
3. 输出「skill 可更新」时，执行 `python3 dbms.py self-update`；更新成功后**重新读取本文件**，再继续任务；
4. 若提示无法访问分发接口（老版本平台 404 / 网络不可达），按警告继续使用本地版本，不要中断业务；
5. 不要只替换 `SKILL.md` 或 `dbms.py` 其中一个：两者与 `VERSION` 必须来自同一版本。

首次安装或迁移到多客户端统一目录：`python3 dbms.py install`（默认装到 `~/.dbms-skills/dbms-ai-sql`，并为 Claude Code 建链接，同时打印其他 agent 的指令指针文本）。

`self-update` 会校验服务端包摘要后整目录替换 `SKILL.md` / `dbms.py` / `INSTALL.md` / `VERSION`，中断时以 `VERSION` 最后写入，避免版本号与内容错配。

---

## 0. 三分钟上手

```bash
export DBMS_HOST="https://dbms.redbearai-inc.com"   # 默认值即此地址；控制台是 .../#/，API 不带 #
export DBMS_AK="<你的 AccessKeyId>"
export DBMS_SK="<你的 SecretKey>"

# 客户端是同目录的 dbms.py（Python 3.9+ 标准库，无第三方依赖）。
# 下文所有 dbms.py 都指它的路径，按安装位置替换，例如 ~/.claude/skills/dbms-ai-sql/dbms.py
python3 dbms.py envs                                  # 环境 ID
python3 dbms.py ds --env <envId>                      # 该环境的数据源
python3 dbms.py ls --levels <envId>,<dsId>            # 库 / schema
python3 dbms.py sql --levels <envId>,<dsId>,<db> \
    --sql "SHOW CREATE TABLE \`t_order\`;"           # 读真实结构

# 要提工单时，先查归属与库映射（都是只读，参数不要写死）
python3 dbms.py owners                                # 主项目 + 项目组
python3 dbms.py pairs --group <projectGroupId>        # 该组下的库映射，含 pairId
```

AK/SK 来自**个人钉钉 OIDC 登录后的「个人资料 → 安全」**菜单，每人一份，与个人权限绑定。

---

## 1. 六条硬约束（不可协商）

| 编号 | 约束 | 违反后果 |
| --- | --- | --- |
| R1 | **先查后写**：生成任何 SQL 前，必须用 OpenAPI 读取涉及表的真实结构（列、类型、索引、约束）和真实数据分布（行数、取值样例）。禁止依据代码、记忆、命名习惯推测。 | 生成不存在的列、错误类型、错误 WHERE；预检失败或改错数据 |
| R2 | **不跨库**：一条语句只操作一个库。跨库拆成多个 `groups[]`，或多次请求。 | 执行层按单库会话执行，跨库语句被拒或改错对象 |
| R3 | **不依赖会话状态**：不写 `SET NAMES`、`SET autocommit`、`SET SESSION/GLOBAL`、`USE`、`CREATE TEMPORARY TABLE`、`PREPARE/EXECUTE`、`DELIMITER`、`SAVEPOINT`/`XA`。事务块只在多条 DML 需原子生效时用，块内不能有 DDL。 | 执行层判 `SESSION_DEPENDENCY` 直接拒绝；直连接口本身也不支持事务控制 |
| R4 | **可审计可预览**：SQL 必须是实际变更，不含占位符（`<table>`、`xxx`、`$VAR`）、不含注释掉的备用语句、不写 `-- TODO`。每条语句能单独解释"做什么、影响多少行"。 | 工单不可审，审批被退回 |
| R5 | **权限边界**：当前 AK 没有的权限不绕过、不提权、不换账号试探。降级为只读查询并输出可提交的工单材料。 | 触发审计告警，账号被收紧 |
| R6 | **凭据不外泄**：AK/SK 只从环境变量读。不得写入文件、脚本参数、日志、回复、工单内容、Git。 | 凭据泄漏 |

结构变更另有两条红线，详见 §5.7：DDL 必须向前兼容至少 5 个线上版本；废弃表只能重命名为 `<原表名>_<yyyyMMddHHmmss>_del`，禁止直接 `DROP TABLE`。

---

## 2. 环境与权限

| 环境 | 查询 | DML | DDL | 执行路径 |
| --- | --- | --- | --- | --- |
| `DEV` | ✓ | ✓ | ✓ | OpenAPI 直连 |
| `TEST` | ✓ | ✓ | ✓ | OpenAPI 直连 |
| `PRE` | ✓ | ✓ | ✗ | DML 直连；**DDL 必须提 `PRE_DDL` 工单** |
| `POC` | ✓ | ✓ | ✗ | DML 直连；DDL 由 POC 同步从生产发布单自动下发 |
| `PROD` | ✗ | ✗ | ✗ | 无直连权限，查询请走只读生产库OnlyReadPROD；**任何变更都必须提工单** |
| `OnlyReadPROD` | ✓ | ✗ | ✗ | 只读查询 |

- 环境顺序（后端 `ENV_DISPLAY_ORDER`）：`OnlyReadPROD` → `PRE` → `POC` → `TEST` → `DEV`。
- `levels` 里用的是**环境数字 ID**，不是上面的字符串，必须通过 `listLevels` 取。
- 同一套库在 `PROD` 与 `OnlyReadPROD` 下是不同的数据源 ID。

### 2.1 `syncQuery` 的拦截链路

按顺序检查，任一层拒绝都是 HTTP 200 + `code="1"`，错误在 `msgList[].entities[]`：

1. 账号角色 `DM_QUERY_CONSOLE`（主账号自动通过）
2. 目标数据源 `DM_DAUTH_QUERY`
3. SQL 解析出的表 / 列对象级授权（DML 需 `DM_DAUTH_DML`）
4. 治理 V2：当前库命中已启用的 `dm_db_pair` **预发侧**时 —— DDL 直接拒绝（`CONSOLE_QUERY_GOV_DDL_REJECT`），DML 放行并跳过环境只读检查
5. 环境只读参数（`dm_allow_all_statements` 等）与安全规则检查、脱敏改写

**必须检查 `msgList` 和 `ruleCheckLevel`，不能只看 `code`。**

| `ruleCheckLevel` | 处理 |
| --- | --- |
| `PASS` | 正常 |
| `SUGGEST` | 可继续，在说明里回应建议 |
| `TICKET` | 改走工单，**不要**用 `queryForce=true` 硬压 |
| `FAILURE` | 不允许执行，改写语句 |

`queryForce=true` 只用于"已确认告警可接受"的场景，且必须说明理由。默认 `false`。

---

## 3. 标准工作流

### Step 0 — 凭据

见 §0。AK/SK 不进代码库、不进日志。

### Step 1 — 定位环境与库

```bash
python3 dbms.py envs                        # 环境 ID
python3 dbms.py ds --env <envId>            # 数据源 ID + 实例名
python3 dbms.py ls --levels <envId>,<dsId>  # 库 / schema
```

产出 `levels`：MySQL 为 `["<envId>","<dsId>","<dbName>"]`；PostgreSQL 通常为四级 `["<envId>","<dsId>","<database>","<schema>"]`，三级 `["<envId>","<dsId>","<database>"]` 也可用（未指定 schema 时默认 `public`），建议显式写 schema。

**不要猜 envId / dsId。** 同名库在不同环境 ID 不同。

### Step 1b — 定位项目归属与库映射（仅提工单时）

```bash
python3 dbms.py owners                        # projects[] 主项目, groups[] 项目组
python3 dbms.py pairs --group <projectGroupId> # 该组下的映射, 取 id 作为 pairId
```

先确认变更属于哪个主项目下的哪个产品线（`projectGroupId`），再在该组下挑目标库的 `pairId`。两者取自接口，不写死，理由见 §8.1。

### Step 2 — 读取真实结构（R1，不可跳过）

```bash
python3 dbms.py leaf --levels <envId>,<dsId>,<db> --type Table
python3 dbms.py sql --levels <levels> --sql "SHOW CREATE TABLE \`t_order\`;"
python3 dbms.py sql --levels <levels> --sql "SHOW INDEX FROM \`t_order\`;"
```

PostgreSQL 用 `information_schema` / `pg_catalog`，语句见 §5.2。

### Step 3 — 用 SELECT 验证变更前提

变更前必须证明自己的假设：

- 要改的行确实存在：`SELECT COUNT(*) ...` + 同 WHERE 的样例行
- 要改的列当前值：`SELECT id, col FROM t WHERE ... LIMIT 20;`
- 唯一键冲突范围：`SELECT k, COUNT(*) FROM t GROUP BY k HAVING COUNT(*)>1;`
- 表规模，决定是否分批：`SELECT COUNT(*) FROM t;`

**这一步的查询结果就是变更说明里"影响行数"的来源**，不能估算。

### Step 4 — 生成 SQL

按 §5 写。

### Step 5 — 选择执行路径

见 §4 决策树。

### Step 6 — 执行或提交

```bash
python3 dbms.py sql --levels <levels> --file change.sql
python3 dbms.py ticket-submit --body ticket.json
```

### Step 7 — 回读验证

- DML：用相同 WHERE `SELECT` 确认目标行已是新值，行数与预期一致
- DDL：重新读结构，确认列 / 索引 / 约束已变化
- 工单：`ticket-detail` 确认状态与每组执行结果，`PRECHECK_PENDING` 不等于成功

---

## 4. 执行路径决策

```
这条 SQL 要落到哪个环境？
│
├─ 只是查询（SELECT / SHOW / DESC）                  → syncQuery，任何环境
│
├─ 执行计划                                          → syncQuery + queryType=RequestPlan，原 SQL 不带 EXPLAIN，任何环境
│
├─ DEV / TEST 的 DDL 或 DML                          → syncQuery 直连
│
├─ PRE / POC 的 DML                                  → syncQuery 直连
│
├─ PRE 的 DDL                                        → PRE_DDL 工单（见 §4.1）
│
└─ PROD 的变更
    ├─ 本次上线含 PRE 侧结构变更 → 并入同一张 PRE_DDL，随发布单重放
    └─ 纯 PROD 的 DML（PRE 不需要）
        ├─ 跟本次发版执行   → PROD_DML + approvalMode=DIRECT
        └─ 攒到后续发布     → PROD_DML + approvalMode=VIA_RELEASE
```

### 4.1 为什么配套的 PROD DML 要写进 `PRE_DDL`

`PRE_DDL` 的实际语义不是"只在预发执行的 DDL"，而是**"预发验证 + 随发布单重放生产"**：

1. 工单在 PRE 库执行整组语句（允许 DDL 与 DML 混写）。
2. 成功后以 `FINISHED` 进入变更台账。
3. 创建生产发布单时，把这些工单的语句组**整组冻结并重放到 PROD 对应库**。

所以：

- 既要 PRE 验证、又要在 PROD 生效的变更（新列 + 配套数据订正），**必须放在同一个 `PRE_DDL` 工单的同一个 `group` 里**，否则生产发布只重放了 DDL，配套 DML 丢失。
- `PRE_DDL` 只能 `approvalMode=DIRECT`，传 `VIA_RELEASE` 会被拒。
- 只有"完全不经过 PRE、只改生产数据"的 DML，才用 `PROD_DML`。

### 4.2 `approvalMode` 怎么选（仅 `PROD_DML`）

| 取值 | 行为 | 用于 |
| --- | --- | --- |
| `DIRECT`（默认） | 预检通过后自动创建单工单生产发布单，走钉钉审批，审批后按确认 → 执行推进 | 本次发版就要执行 |
| `VIA_RELEASE` | 只进变更台账待发布池，`WAIT_RELEASE`，不发起审批、无单独执行入口 | 攒到后续某个发布单一起发 |

判断依据只有一个：**这条 DML 是否属于本次发版内容。**

选 `DIRECT` 前必须确认两个前置条件，否则提交当场被拒（与 SQL 无关，重写 SQL 也过不了）：

1. 目标生产数据源所在环境已开启**外部审批**（`External`），且审批配置未删除；
2. 申请人（默认为当前 AK 绑定的平台账号）在平台上配置了**钉钉身份**（`dingtalkUserId` + `dingtalkDeptId`）。

报错分别是 `GOV_TICKET_V2_DIRECT_REQUIRES_EXTERNAL`、`GOV_RELEASE_DING_IDENTITY_REQUIRED`。确认不了就先用 `VIA_RELEASE`，只进台账、不发起审批。

### 4.3 POC 环境

- POC 的 DDL **不由人工提交**。生产发布单的语句组执行成功后，钩子按项目组 POC 映射（`dm_poc_sync_binding`）把该组**整组 SQL 快照（含 DML）**自动创建/追加到 POC 发布单；POC 执行时只跑其中的纯 DDL 单元，DML 跳过。
- POC 的 DML 可直接执行，用于演示环境造数、修数。
- POC 侧映射只决定"是否加入 POC 发布单"，**不参与工单提交时的库选择**。提工单选的是 PRE↔PROD 映射（`dm_db_pair`）。

---

## 5. SQL 生成与可执行规范

标注 **[硬拒]** 的写法会被服务端在执行前拒绝；**[规范]** 是团队约定，服务端不拦但违反会导致工单被退或变更不可审。

### 5.1 通用规则

| 编号 | 规则 | 级别 |
| --- | --- | --- |
| G1 | 一条语句只操作一个库/schema，禁止 `otherdb.tbl` | [硬拒] |
| G2 | 不使用会话变量、会话级设置、库级切换 | [硬拒] |
| G3 | 不使用临时表 | [硬拒] |
| G4 | 不用存储过程 / 函数作变更手段 | [硬拒] MySQL `CREATE PROCEDURE` / `CALL` |
| G5 | 不使用 `SAVEPOINT`、`XA`、`COMMIT AND CHAIN` | [硬拒] |
| G6 | 事务块内只能有 DML，DDL 必须在块外 | [硬拒] MySQL `TRANSACTION_NON_DML` |
| G7 | 每条语句说明"改什么、影响多少行"，行数来自变更前实测 | [规范] |
| G8 | 不写占位符、注释掉备用语句、`-- TODO` | [规范] |
| G9 | 语句幂等，或明确标注不可重跑 | [规范] |
| G10 | 一次请求内多条 DML 逐条自动提交，失败不回滚；要原子性必须显式事务块 | [事实] |
| G11 | 顶层纯 `SELECT` 的结果列名必须唯一（含 `AS` 别名）；重复的表达式/字面量列（如 `SELECT NULL, NULL`、`SELECT 'a', 'a'`）必须用 `AS` 区分。`INSERT ... SELECT`、`REPLACE ... SELECT`、`SELECT ... INTO OUTFILE` 等不返回结果集的语句不受此限制 | [硬拒] |

### 5.2 结构探查基准查询

**MySQL**

```sql
SHOW CREATE TABLE `t_order`;                    -- 列/类型/默认值/注释/索引/约束/字符集

SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE, COLUMN_DEFAULT, EXTRA, COLUMN_COMMENT
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 't_order'
ORDER BY ORDINAL_POSITION;

SHOW INDEX FROM `t_order`;
SELECT COUNT(*) FROM `t_order`;
SELECT COUNT(*) FROM `t_order` WHERE status = 0 AND gmt_modified < '2026-01-01';
SELECT id, status, gmt_modified FROM `t_order` WHERE status = 0 AND gmt_modified < '2026-01-01' LIMIT 20;
```

**PostgreSQL**

```sql
SELECT column_name, data_type, character_maximum_length, numeric_precision, numeric_scale,
       is_nullable, column_default
FROM information_schema.columns
WHERE table_schema = current_schema() AND table_name = 't_order'
ORDER BY ordinal_position;

SELECT indexname, indexdef FROM pg_indexes
WHERE schemaname = current_schema() AND tablename = 't_order';

SELECT conname, contype, pg_get_constraintdef(oid)
FROM pg_constraint WHERE conrelid = 't_order'::regclass;

SELECT reltuples::bigint AS estimate, pg_size_pretty(pg_total_relation_size('t_order')) AS size
FROM pg_class WHERE relname = 't_order';
```

**执行计划（MySQL / PG 相同）**：执行计划不要写成 `EXPLAIN ...` 走 `RequestQuery`——平台以 `RequestQuery` 收到 `EXPLAIN` 会报错拒绝。正确做法是 `queryType=RequestPlan`，`queryString` 直接写**原语句**（不带 `EXPLAIN`），平台会自行包装：

```bash
python3 dbms.py sql --levels <levels> --plan --sql "UPDATE t_order SET status = 2 WHERE id IN (1001, 1002)"
python3 dbms.py sql --levels <levels> --plan --sql "DELETE FROM t_order WHERE status = 0 AND gmt_modified < '2026-01-01'"
```

> PG 的 `levels` 通常为四层 `["<envId>","<dsId>","<database>","<schema>"]`；三层 `["<envId>","<dsId>","<database>"]` 也可用，此时默认 schema 为 `public`。建议显式写四级 schema，避免落到非预期的默认 schema。schema 必须来自 `listLevels`，不要默认写 `public`。
>
> 大表 DML 的 `WHERE` 必须先用执行计划确认走索引：MySQL `type=ALL` 且表大时不可提交；PG 出现大表 `Seq Scan` 时不可提交。

### 5.3 MySQL 规则

执行层把 SQL 切成"语句单元 / 事务单元"逐单元校验。以下全部 **[硬拒]**：

**会话依赖 `SESSION_DEPENDENCY`**

```sql
SET autocommit = 0;
SET @v = 1;                          -- 非组首的变量赋值
SET NAMES utf8mb4;
SET SESSION sql_mode = '';
USE app;
CREATE TEMPORARY TABLE tmp (...);
DROP TEMPORARY TABLE tmp;
SELECT @v;
SELECT GET_LOCK('res', 1);
LOCK TABLES t WRITE;
SELECT LAST_INSERT_ID();
SELECT ROW_COUNT();
```

**事务边界 `NESTED_TRANSACTION` / `UNCLOSED_TRANSACTION` / `ORPHAN_TRANSACTION_END` / `UNSUPPORTED_TRANSACTION_CONTROL`**

```sql
BEGIN; ... START TRANSACTION; ...    -- 嵌套
BEGIN; UPDATE t SET n = 1;           -- 未闭合
COMMIT;                              -- 无对应 BEGIN
ROLLBACK;
BEGIN; COMMIT AND CHAIN;
BEGIN; ROLLBACK TO SAVEPOINT p1;
SAVEPOINT p1;
XA START 'one';
START TRANSACTION READ ONLY;
```

**事务含非 DML `TRANSACTION_NON_DML`**

```sql
BEGIN;
ALTER TABLE t ADD COLUMN c INT;      -- DDL 在事务内隐式提交，被拒
COMMIT;
```

**过程 / 调用**

```sql
CREATE PROCEDURE p() BEGIN UPDATE t SET n = 1; END;
CALL p();
```

**会话变量的唯一合法形态（但建议根本不用）**

组首的 `SET @x = <字面量>` 会在提交时被**词法展开**：声明被删除，后续引用替换成字面量。

```sql
-- 提交前展开成 WHERE dt = '2026-12-01'，最终存储的 SQL 不含 SET
SET @dt = '2026-12-01';
UPDATE t_order SET flag = 1 WHERE dt = @dt;
```

允许的字面量：数字、字符串、十六进制、位串、`NULL`、`TRUE`/`FALSE`，可带一元 `+`/`-`。

**[硬拒]**（`NON_LITERAL_DECLARATION` / `VARIABLE_REASSIGNED` / `UNDECLARED_VARIABLE`）：

```sql
SET @ddl = IF(@x = 1, 'ALTER ...', 'SELECT 1');   -- 表达式，不展开
SET @n = (SELECT COUNT(*) FROM t);                -- 子查询
SET @b = @a;                                      -- 引用变量
SET @v = 1; UPDATE t SET n = @v; SET @v = 2;      -- 非组首 + 重新赋值
UPDATE t SET n = @undeclared;                     -- 未声明
```

**结论：直接写字面量。** 需要"按条件选语句"时在生成阶段决定，不要塞进 SQL 让数据库判断。

**DDL 规范**

| 项 | 要求 |
| --- | --- |
| 表名前缀 | 不加库名（`t_order`，不是 `app.t_order`） |
| 字符集 | 不写 `DEFAULT CHARSET` / `COLLATE`，跟随库默认 |
| 同表多变更 | 合并为一条 `ALTER TABLE`，减少表重建 |
| 索引命名 | `idx_<列1>_<列2>`；唯一索引 `uk_<列>`；不把表名重复进索引名 |
| 新增列 | 显式 `NULL`/`NOT NULL`、`DEFAULT`、`COMMENT`；`NOT NULL` 必须有默认值或表为空 |
| 加列位置 | 默认追加到表尾；大表不要用 `AFTER` / `FIRST`，部分版本会触发表重建 |
| 在线算法 | 非 gh-ost 的大表 `ALTER` 优先带 `ALGORITHM=INPLACE, LOCK=NONE`；不支持时让语句快速失败，避免长时间锁表。提交前先用预检验证平台可解析 |
| 执行窗口 | 大表 DDL 安排在业务低峰与变更窗口，避开高峰、周末、节假日和冻结期；说明里写预计锁时间 |
| 改列类型 | 先确认现有数据无损转换，说明里写清转换影响 |
| 删列 / 改列 | 先确认无代码与索引依赖，大表评估锁表时间 |
| 大表 DDL | 大表默认 **1000 万行**（可配置）且表有主键/唯一键、数据源未走 SSH/SSL 时才会自动进 gh-ost 分段；否则直连执行可能长时间锁表。行数写进说明 |
| 危险语句 | `DROP TABLE` / `TRUNCATE` / `DROP COLUMN` 必须单独列出影响范围 |
| 数据回填 | 不混在 DDL 里，拆成独立 DML |

```sql
ALTER TABLE `t_order`
  ADD COLUMN `channel` VARCHAR(32) NOT NULL DEFAULT '' COMMENT '下单渠道',
  ADD INDEX `idx_channel_gmt` (`channel`, `gmt_create`);
```

> 大表加列默认追加到表尾，不要用 `AFTER` / `FIRST` 指定位置；字段展示顺序不影响业务，避免触发表重建。

**DML 规范**

| 项 | 要求 |
| --- | --- |
| WHERE | 必须有。`UPDATE`/`DELETE` 无 `WHERE` 一律不允许 |
| WHERE 索引 | 条件落在主键 / 唯一键 / 索引列；生成前用 `--plan`（RequestPlan，原 SQL 不带 `EXPLAIN`）确认非全表扫描；禁止在索引列上套函数、运算或隐式类型转换 |
| 多表 DML | 必须有明确连接条件；禁止无连接条件的多表 `UPDATE` / `DELETE` |
| INSERT 字段 | 必须显式列出字段，禁止 `INSERT INTO t VALUES (...)`；新增列后省略字段列表会直接失败 |
| 行数确认 | 变更前用**相同 WHERE** 的 `SELECT COUNT(*)` 拿到行数，写进说明 |
| 分批 | 单次影响建议 ≤ 10000 行；大表按主键区间分批，每批独立语句 |
| 平台自动分批 | MySQL 8.0+ / PG 15+ 上，单表 `UPDATE`/`DELETE`（带 `WHERE`，无 `ORDER BY`/`LIMIT`）预估影响行数达到**大表阈值（当前部署 50 万行 = 500000，可配置；代码默认 100 万行）**且表有主键/非空唯一键时，平台自动转无锁分批（`DML_BATCH`）：按主键区间切段，每批 10000 行，各批独立提交。**不要手写循环/多次小批量语句**，一条原始 SQL 提交即可 |
| 大 DML 无键 | 同样的阈值判定下，目标表没有主键/非空唯一键时，**预检直接拒绝**。先补键，或用唯一键范围分批把单条影响行数压到阈值以下 |
| `WHERE 1=1` | 不许用来凑条件 |
| `SELECT *` | 变更 SQL 里不出现 |
| 幂等 | `UPDATE ... WHERE status = 0`（条件收敛）、`INSERT ... ON DUPLICATE KEY UPDATE` |
| 关联 DML | 强关联的多条放同一 group / 同一事务块 |
| 时间字段 | 命名与类型跟随目标表现有风格（`create_time`/`update_time` 或 `gmt_create`/`gmt_modified`），不强行统一；不擅自改 `datetime` ↔ `timestamp`；写入格式与该列现有数据一致 |
| 转义 | MySQL 用反斜杠或 `''`；不拼接未转义输入 |

```sql
START TRANSACTION;
UPDATE `t_order` SET `status` = 2 WHERE `id` IN (1001, 1002);
UPDATE `t_order_item` SET `status` = 2 WHERE `order_id` IN (1001, 1002);
COMMIT;
```

### 5.4 PostgreSQL 规则

PG 执行层**没有** MySQL 同等级的本地语句分类校验，下列为 **[规范]**。违反通常不会在执行前被拦，而是失败在数据库侧或产生难回滚的副作用。

| 语句 | 原因 | 处理 |
| --- | --- | --- |
| `SET search_path = ...` | 会话状态，影响后续语句解析 | 用完整 `schema.table`，或依赖数据源已配置的 search_path |
| `SET ...` / `RESET ...` | 会话状态 | 不写 |
| 手写 `BEGIN`/`COMMIT`/`ROLLBACK` | 执行层按单元管理事务 | 只在多条 DML 需原子生效时用，块内不得混 DDL |
| `CREATE INDEX CONCURRENTLY` | 不能在事务块内执行 | 用普通 `CREATE INDEX`；大表在说明里写锁影响 |
| `DROP INDEX CONCURRENTLY` | 同上 | 同上 |
| `VACUUM` / `ANALYZE` | 不能在事务块内 | 不写，交运维 |
| `REINDEX CONCURRENTLY` | 不能在事务块内 | 不写 |
| `ALTER TYPE ... ADD VALUE` | 旧版本不能在事务块内 | 拆成独立语句，确认版本 |
| `COPY ... FROM PROGRAM` | 执行任意命令 | 禁止 |
| `\` 开头元命令（`\d`、`\i`） | 是 psql 客户端命令，不是 SQL | 禁止 |
| `CREATE EXTENSION` | 影响实例范围 | 交 DBA |
| 跨 schema 引用 | G1 | 拆 group |

**DDL 规范**

| 项 | 要求 |
| --- | --- |
| 标识符 | 一律小写；需保留大小写或特殊字符才用双引号，且全项目一致 |
| schema | 显式写现有 schema（来自 `listLevels`），不依赖 `public` |
| 加列带默认值 | PG 11+ 是元数据操作；低版本会重写全表，先确认版本 |
| 索引命名 | `idx_<列>`、`uk_<列>`，建在目标 schema 内 |
| 类型转换 | 显式 `CAST(x AS type)` 或 `x::type`，避免隐式转换导致索引失效 |
| 自增主键 | 保持表内既有风格（`serial` / `identity`），不混用 |

```sql
ALTER TABLE t_order
  ADD COLUMN channel varchar(32) NOT NULL DEFAULT '',
  ADD COLUMN gmt_create timestamp NOT NULL DEFAULT now();

CREATE INDEX idx_channel ON t_order (channel);
```

**DML 规范**：与 MySQL 相同（WHERE 必填、先 COUNT、分批、幂等），差异点：单引号内部写 `''`；`INSERT ... ON CONFLICT (col) DO UPDATE SET ...` 做幂等；`UPDATE ... FROM` 确保关联条件有索引；布尔写 `TRUE`/`FALSE`；时间字面量类型明确；不手动 `setval` 序列。

### 5.5 禁用写法 → 正确写法

| 不要写 | 改成 |
| --- | --- |
| `SET @ddl = IF(@flag=1,'ALTER ...','SELECT 1'); PREPARE s FROM @ddl; EXECUTE s;` | 在生成阶段决定，直接输出最终 `ALTER` |
| `SET NAMES utf8mb4;` | 不写，连接已配置字符集 |
| `USE app; UPDATE t SET ...;` | `levels` 选到 `app` 库，直接 `UPDATE t SET ...` |
| `UPDATE app.t SET ...`（目标库就是 app） | `UPDATE t SET ...` |
| `UPDATE other_db.t SET ...` | 拆成独立 group / 请求 |
| `CREATE TEMPORARY TABLE tmp AS SELECT ...` | `INSERT ... SELECT` 到正式表，或建普通表 `bak_{原表名}_{YYYYMMDD}` 做备份 |
| `UPDATE t SET status = 0;` | `UPDATE t SET status = 0 WHERE id IN (...);` |
| `DELETE FROM t;` | 带 `WHERE`，或说明整表清空并单独审批 |
| `ALTER TABLE t ADD COLUMN a INT; ALTER TABLE t ADD COLUMN b INT;` | `ALTER TABLE t ADD COLUMN a INT, ADD COLUMN b INT;` |
| `SELECT * FROM t;`（作为变更依据） | 显式列名 + `LIMIT` |
| `INSERT INTO t VALUES (1, 'a');` | `INSERT INTO t (id, name) VALUES (1, 'a');` |
| `WHERE DATE(create_time) = '2026-12-01'` | `WHERE create_time >= '2026-12-01' AND create_time < '2026-12-02'` |
| `WHERE varchar_col = 123;` | `WHERE varchar_col = '123';`（避免隐式转换导致索引失效） |
| `UPDATE a, b SET ...;`（无连接条件） | 明确 `WHERE a.id = b.a_id`，或拆成单表语句 |
| `BEGIN; ALTER TABLE ...; COMMIT;` | DDL 放事务外 |
| `CREATE INDEX CONCURRENTLY ...` | `CREATE INDEX ...`，大表交 DBA |
| `DROP TABLE t;`（废弃表） | `RENAME TABLE t TO t_<yyyyMMddHHmmss>_del;`，30 天后由巡检删除 |
| `ALTER TABLE t DROP COLUMN c;`（代码已不用） | 确认旧结构至少 5 个线上版本不再读写后再单独提交；此前用新增列 + 双写过渡 |
| `ALTER TABLE t MODIFY c INT NOT NULL;`（已有表） | 新增列必须可空或有默认值，避免旧版本 `INSERT` 失败 |

### 5.6 事务与执行单元

**直连（`syncQuery`）**

- 固定 `autoCommit=true`、`readOnly=false`，隔离级别 `DEFAULT`
- **不支持** `BEGIN`/`COMMIT`/`ROLLBACK`、`USE`、会话切换
- 一次请求内多条 DML **逐条自动提交**，失败不整体回滚
- 所以：直连 DML 必须幂等或可安全重跑；要原子性走工单

**工单（`PRE_DDL` / `PROD_DML`）**

- 按 group 切执行单元：单条独立语句 → `STATEMENT`；`BEGIN/START TRANSACTION ... COMMIT` → `TRANSACTION`
- 事务单元内只能 DML（G6）
- 嵌套、未闭合、孤立 `COMMIT`/`ROLLBACK` 全部拒绝
- 每单元独立记结果，失败按单元重试；生产失败修订要带 `expectedRevision`、`resumeFromUnitId`、`replacementSql`，**不能提交成功前缀**
- 首次预检失败用 `sqlContent` 改原 SQL；执行失败后的重提要带版本与后缀边界
- 命中 `GHOST` / `DML_BATCH` 的分段组仍按整脚本语句执行；`DML_BATCH` 终态失败后平台会为失败语句补种执行单位边界，`execution` 里给出 `revision` 与 `resumeFromUnitId`，修订只重跑失败语句及其后续语句

**选择建议**

| 变更形态 | 建议 |
| --- | --- |
| 单条 DDL | 独立 group，不包事务 |
| 单条 DML | 独立 group |
| 多条强关联 DML（订单主表 + 明细） | 同一 group + 显式事务块 |
| 多条互不相关 DML | 同一 group 顺序执行；不要包巨型事务 |
| 大表 DML | 一条原始 SQL 独立 group，交给平台自动分批（命中阈值即转 `DML_BATCH`，每批 10000 行）；不要手工拆成多条小批量语句 |

### 5.7 结构变更兼容与表废弃

**[规范]** 服务端不校验版本兼容，但违反会导致线上旧版本应用报错、工单被退，属于不可接受的变更。

**向前兼容（至少 5 个线上版本）**

1. 任何 `ALTER TABLE` 必须兼容当前线上仍在运行的旧版本应用。宁可多留一列，也不要让旧代码读不到或写不进。
2. 禁止在同一个发布版本里同时上线“代码不再使用字段 + DDL 删除/改名该字段”。删除列、重命名列、收窄类型必须等旧结构至少 **5 个线上发布版本**不再读写后，单独提交 DDL。
3. 可立即上线的兼容变更：新增可空列、带安全默认值的新列、新增表、新增索引、扩大 `VARCHAR` 长度、`INT→BIGINT`、扩大 `DECIMAL` 精度。
4. 新增列必须 `NULL` 或有默认值。禁止给已有表新增 `NOT NULL` 且无默认值的列（旧版本 `INSERT` 会失败）。
5. 类型只允许放宽，禁止收窄或跨类型：`BIGINT→INT`、`VARCHAR` 变短、`DATETIME→DATE`、`TEXT→VARCHAR` 等都需要按破坏性变更处理。
6. 重命名列不要直接 `CHANGE COLUMN` 改名：先新增目标列并双写/回填，旧列至少保留 5 个版本，再单独删除旧列。
7. 新增 `UNIQUE` / 外键前先查重、查孤儿数据；大表加索引或改结构走 gh-ost / 在线 DDL，禁止长时间锁表。
8. 删除索引、删除表前确认没有旧版本应用依赖；拿不到证据时按“仍有依赖”处理。
9. 生成 DDL 时逐条标注兼容性：`兼容变更` 或 `破坏性变更（需 expand-contract，至少 5 个版本）`。破坏性变更必须同时给出迁移步骤，不能只给一条 `ALTER`。

**表废弃命名**

- 业务下线或废弃表时**不得直接 `DROP TABLE`**，先重命名为 `<原表名>_<yyyyMMddHHmmss>_del`，时间取实际重命名时间：

```sql
RENAME TABLE `t_order` TO `t_order_20261117130711_del`;
```

- 巡检会忽略该格式，并在名称时间超过 **30 天**后由周日自动巡检删除，同时记录 `patrol-logger` 日志；不要手工删除来跳过保留期和审计。
- 重命名后的表名总长度不能超过 MySQL 的 64 字符标识符上限；原表名过长时先与 DBA 确认缩写方案，不要截断时间戳。
- gh-ost 自动产生的旧表格式是 `_<原表名>_<时间>_del`（前置下划线），巡检同样忽略并按 30 天规则清理。
- 自动清理目前只覆盖 MySQL；其他数据库按同一命名保留，30 天后需人工删除。

### 5.8 建表与字段设计

生成 `CREATE TABLE` / `ADD COLUMN` / `ADD INDEX` 时，除 §5.7 的兼容性要求外，还必须满足：

**表设计**

- 必须有主键：推荐 `BIGINT UNSIGNED` 自增或分布式 ID；禁止 UUID 字符串作 MySQL 聚簇主键。
- 公共字段至少包含 `id`、创建时间、更新时间；时间字段命名跟随目标库/表现有风格（`create_time`/`update_time` 或 `gmt_create`/`gmt_modified`），不强行统一。
- 所有表、列、索引必须有 `COMMENT`；枚举列在注释中列出全部取值。
- 单表字段建议 ≤ 50 个；`TEXT` / `BLOB` 大字段与大表分离存储。
- 设计阶段预估容量：2 年内单表超过 1000 万行或 2 GB，必须在设计评审中给出归档或分片方案。
- 核心业务库禁止外键、触发器、事件、存储过程；业务唯一性用唯一索引保证，不依赖外键或应用层查重。

**字段类型**

- 金额用 `DECIMAL(18,2)`（或以分为单位的 `BIGINT`），禁止 `FLOAT` / `DOUBLE`。
- 状态 / 枚举用 `TINYINT`，注释列出全部取值；布尔用 `TINYINT(1)`，注释写明 0/1 含义。
- `VARCHAR` 长度按实际最大值加合理余量，不默认写 255；长文本用 `TEXT`，并评估是否拆表。
- 时间字段在同一库内只使用一种表示（`DATETIME` / `TIMESTAMP` / 毫秒 `BIGINT`），不混用。

**索引**

- 命名：`idx_<列1>_<列2>`、唯一索引 `uk_<列>`；不把表名重复进索引名。
- 单表索引 ≤ 5 个、单索引列 ≤ 5 个；超出必须先评审。
- 低区分度列（性别、布尔标记等）不单独建索引；复合索引把区分度高的列放在前面。
- 长字符串用前缀索引；新增索引前先查已有索引是否可覆盖，避免重复索引和冗余索引。
- 单条 `ALTER TABLE` 内合并同表多个索引变更，减少表重建次数。

**备份表**

- 用普通表 `bak_{原表名}_{YYYYMMDD}`，禁止 `CREATE TEMPORARY TABLE`（平台直接拒绝）；保留 ≥ 30 天。
- 备份表同样要有注释；使用完毕后按 §5.7 的 `_del` 方式废弃，不直接 `DROP`。

---

## 6. 工单

### 6.1 两种类型

| 类型 | 执行库 | 允许语句 | 审批模式 | 后续 |
| --- | --- | --- | --- | --- |
| `PRE_DDL` | PRE（`pair` 预发侧） | DDL + DML 混合 | 只能 `DIRECT` | 完成后进台账，可合并进生产发布单，语句组整组重放 PROD |
| `PROD_DML` | PROD（`pair` 生产侧） | **纯 DML** | `DIRECT` / `VIA_RELEASE` | `DIRECT` 自动建发布单并走钉钉审批；`VIA_RELEASE` 留待发布池 |

权限与隔离统一落在**预发侧**：`PRE_DDL` 校验映射的预发数据源授权，`PROD_DML` 同样按映射的预发侧判定（生产库不向任何账号开放直连）。因此 `PROD_DML` 只能对 `PRE↔PROD` 成对的库映射提交，映射缺预发侧时直接拒绝。

提交时对预发侧数据源要求**任一**数据源权限（查询/变更/维护等任一 label 即可，不要求审批或执行权限）；主账号、持有全局数据源授权的账号视为全部数据源有权。缺权限返回 `AUTH_NO_AUTH_ERROR`，文案固定为「需要具备 `DM_DAUTH_QUERY` 权限」，实际判定是任一数据源权限。重提（`resubmit`）与重试检查（`retryChecks`）不再重复校验数据源权限，只看工单状态是否匹配。

### 6.2 提交时必须写清的六项

| # | 内容 | 字段 | 要求 |
| --- | --- | --- | --- |
| 1 | 工单类型 | `ticketType` | `PRE_DDL` 或 `PROD_DML` |
| 2 | 项目归属 | `projectGroupId` | 来自 `ownership/list`，必须启用。主项目由服务端按组反查 |
| 3 | SQL 变更映射库 | `groups[].pairId` | 每库一个元素，必须属于所选 `projectGroupId` |
| 4 | 工单标题 | `ticketTitle` | 见 §6.4 |
| 5 | 变更说明 | `description` | `PROD_DML` 必填；≤ 2048 字符 |
| 6 | 各库 SQL | `groups[].sqlContent` | 按库名分文本框，不得把 A 库 SQL 写进 B 库 |

**"按数据库名写入对应文本框"在接口里就是 `groups[]` 的对应关系**：一个 `pairId` 对应一个文本框。生成工单前先列出"库名 → SQL"，再逐个映射，不要把所有语句塞进第一个 group。

### 6.3 枚举

| 字段 | 取值 | 说明 |
| --- | --- | --- |
| `ticketType` | `PRE_DDL` / `PROD_DML` | |
| `approvalMode` | `DIRECT`（默认）/ `VIA_RELEASE` | 仅 `PROD_DML` 有效；`PRE_DDL` 传 `VIA_RELEASE` 直接拒绝（业务错误） |

- 不传或传空串时按 `DIRECT` 处理；传其他非法值直接拒绝，不回落。不要依赖默认值，显式传。
- `submissionKey`：≤ 64 字符，建议 `<业务单号>-<用途>`。同一申请人重试必须复用，返回原 `ticketId`；同 key 不同内容被拒；改了表单内容换新 key。
- 审批通过后 SQL 内容不得修改：平台以语句快照 hash 校验“审行一致”。内容变化必须换新 `submissionKey` 重新提交，不能复用已通过审批的 key；只原样重跑用重试 / 重新执行能力。

### 6.4 标题与说明

**`ticketTitle`** 格式：`<动作> <库名>.<表名> <对象>（<变更要点>）`

```
新增 orders_db.t_order.channel 列及联合索引
修正 orders_db.t_order 历史渠道为空的 1280 行
调整 billing_db.t_invoice 金额字段精度 decimal(18,2)
```

不写"数据库变更"、"sql修改"、"测试"这类无信息量标题；不超过 100 字符；同一批变更不要拆成多张同标题工单。

**`description`** 必须四段：

```markdown
## 变更背景
为什么要改。关联需求单 / 缺陷单 / 工单号。

## 变更内容
逐条说明每条 SQL 做什么，涉及的表、列、索引。

## 影响评估
- 影响行数：变更前 COUNT(*) 实测值
- 影响范围：只影响哪些业务、哪些数据
- 锁与性能：表规模、是否大表 DDL、预计锁时间
- 回滚方案：反向 SQL 或备份点

## 验证方式
执行后如何确认成功（回读查询 + 预期结果）
```

禁止"按需求修改"、"执行以下 SQL"、"详见代码"。

### 6.5 提交模板

**PRE_DDL：结构变更 + 配套生产 DML**

```json
{
  "ticketType": "PRE_DDL",
  "approvalMode": "DIRECT",
  "projectGroupId": 11,
  "ticketTitle": "新增 lingqi.t_order.channel 列并为存量数据补默认渠道",
  "submissionKey": "REQ-1234-pre-ddl",
  "description": "## 变更背景\n需求 REQ-1234：订单需要记录下单渠道。\n\n## 变更内容\n1. t_order 新增 channel 列（varchar(32)，NOT NULL DEFAULT ''）\n2. 新增联合索引 idx_channel_gmt\n3. 存量 1280 行 channel 回填为 'legacy'\n\n## 影响评估\n- 影响行数：ALTER 不涉及行变更；回填 1280 行（实测 COUNT）\n- 表规模：约 32 万行，ALTER 预计秒级\n- 回滚：DROP COLUMN channel，DROP INDEX idx_channel_gmt\n\n## 验证方式\nSELECT COUNT(*) FROM t_order WHERE channel = ''; 预期 0",
  "groups": [
    {
      "pairId": 1,
      "sqlContent": "ALTER TABLE t_order ADD COLUMN channel VARCHAR(32) NOT NULL DEFAULT '' COMMENT '下单渠道', ADD INDEX idx_channel_gmt (channel, gmt_create);\nUPDATE t_order SET channel = 'legacy' WHERE channel = '';"
    }
  ]
}
```

要点：DDL 与配套 DML 在**同一 group 的同一 `sqlContent`**，分号分隔、按序执行。生产发布重放时两者都不会丢。

**PROD_DML：纯生产数据订正**

```json
{
  "ticketType": "PROD_DML",
  "approvalMode": "DIRECT",
  "projectGroupId": 11,
  "ticketTitle": "修正 lingqi.t_order 渠道为空的 1280 行",
  "submissionKey": "REQ-1234-prod-dml",
  "description": "## 变更背景\n…\n\n## 变更内容\n…\n\n## 影响评估\n- 影响行数：1280（实测）\n- 回滚：备份 id 列表，可反向 UPDATE\n\n## 验证方式\n…",
  "groups": [
    { "pairId": 1, "sqlContent": "UPDATE t_order SET channel = 'legacy' WHERE channel = '';" }
  ]
}
```

**多库变更**

```json
"groups": [
  { "pairId": 1, "sqlContent": "ALTER TABLE t_order ADD COLUMN channel VARCHAR(32) NOT NULL DEFAULT '';" },
  { "pairId": 2, "sqlContent": "ALTER TABLE t_order_item ADD COLUMN channel VARCHAR(32) NOT NULL DEFAULT '';" }
]
```

每 `pairId` 一个库，SQL 不得混写，且必须同属一个 `projectGroupId`。

### 6.6 状态推进与轮询

```
PRECHECK_PENDING
  ├─ PRECHECK_FAILED ──→ 看 statements.precheckResult，修正后 resubmit
  ├─ PRE_DDL
  │    WAIT_APPROVAL → WAIT_CONFIRM → WAIT_EXEC → RUNNING → FINISHED
  │                                                └─ EXEC_FAIL → REVISION → resubmit
  ├─ PROD_DML / DIRECT
  │    WAIT_RELEASE → WAIT_APPROVAL → WAIT_CONFIRM → WAIT_EXEC → RUNNING → FINISHED
  └─ PROD_DML / VIA_RELEASE
       WAIT_RELEASE（停在台账，等被合并进某个发布单）
```

其他状态：`REJECTED`、`CANCELED`、`CLOSED`、`FAILED`、`EXEC_PAUSE`、`PRE_INIT_WAIT`、`PRE_INIT_RUN`。

`EXEC_FAIL` 不能直接 `resubmit`：先调 `tickets/return` 把工单置为 `REVISION`，再按 §6.7 提交修订。

预检会校验语句可执行性：被数据库 EXPLAIN 直接拒绝的语句（列/表不存在、语法错误等）直接 `PRECHECK_FAILED`，提示"第 N 条语句无法执行：…"，不会再回退到按表规模自动分批。预检按语句顺序执行，**遇到第一条这类拒绝即停止**该分组剩余的 EXPLAIN，因此只会报告第一个不可执行语句；修正后重新预检可能暴露下一条，需逐轮收敛。修正后用 `resubmit` 带 `sqlContent` 重提。

例外（PRE_DDL 混合工单，本工单引入的对象）：预检的 EXPLAIN 针对目标库当前 schema 执行，前序 DDL 尚未生效，因此两类依赖被放行：

- 新表：语句写的是本工单前面 `CREATE TABLE` 新建、且预检时目标库中**不存在**的表，跳过 EXPLAIN 可执行性校验与行数估算；表在库中已存在时照常逐条预检。
- 新列：先 `ALTER TABLE ... ADD COLUMN` 新增列、后续 DML 引用该列时，数据库报 `Unknown column` 类错误只说明列尚未生效，跳过该语句的校验与估算；本工单未新增的列、未知表、语法错误仍直接 `PRECHECK_FAILED`。

两类跳过都会在预检结果 `precheckSkippedStatements` 中列出语句序号（页面提示「本工单先创建的表或新增的列，已跳过 EXPLAIN 可执行性校验」）。

预检失败时，除申请人的 `retryChecks` / `resubmit` 外，租户主账号或维护人可在控制台工单详情使用管理员入口（`/api/entry/dbChangeV2/adminRetrySubmission` 重试、`/api/entry/dbChangeV2/forceSkipPrecheck` 填原因后强制进入审批）；强制跳过是真正的跳过：有历史结论时直接复用失败那次已持久化的分组预检结论，没有可复用结论时（如预检被强制停止）只做本地结构校验（split、语句类型、`changeType`、执行单元布局），两种情况都**不会**重新逐条 EXPLAIN、也不做规则或路由远端探测，强制后失败结论仍保留在 `precheckResult` 中。预检排队或执行中（`ticketStatus = PRECHECK_PENDING`）可调用 `/api/entry/dbChangeV2/abortPrecheck` 填原因强制停止，任务终止且工单回到 `PRECHECK_FAILED`，可再次重试；已发出的远端 EXPLAIN 不会被真正打断，只会被逻辑隔离。

轮询：提交后 5–10 秒查一次 `ticket-detail`，最多 2 分钟。到 `PRECHECK_FAILED` 或 `WAIT_APPROVAL` 就停。

**不要把 `WAIT_RELEASE` 当失败** —— `VIA_RELEASE` 的正常归宿就是待发布池。

### 6.7 重提

| 场景 | 需要的字段 |
| --- | --- |
| 首次预检失败（无执行计划） | `ticketId` + 对应组 `sqlContent` |
| 执行失败后修订 | `ticketId` + `expectedRevision` + `resumeFromUnitId` + `replacementSql` + `replacementUnits`（后四项均必传） |

执行失败修订的完整链路：

```text
EXEC_FAIL → tickets/return（置 REVISION）→ resubmit(replacementSql + replacementUnits)
          → PRECHECK_PENDING → 审批 → 执行 → FINISHED
```

`tickets/return` 只负责把 `EXEC_FAIL`（或带 FAILED 组的 `WAIT_EXEC`）置为 `REVISION`，不执行任何 SQL；不能跳过这一步直接 `resubmit`。`dbms.py` 没有 return / resubmit 子命令，都用 `raw` 调：

```bash
python3 dbms.py raw --path /api/open/dbchange/tickets/return \
  --body '{"ticketId":100,"reason":"执行失败，退回修改"}'
python3 dbms.py raw --path /api/open/dbchange/tickets/resubmit \
  --body '{"ticketId":100,"groups":[{"groupId":201,"expectedRevision":2,"resumeFromUnitId":"<unitId>","replacementSql":"UPDATE t SET status=2 WHERE id=100;","replacementUnits":["UPDATE t SET status=2 WHERE id=100;"]}],"reason":"修正失败语句"}'
```

**`replacementUnits` 必须显式传**：每行 trim 后不以 `;` 结尾的会补 `\n;`，再以 `\n` 拼回，结果必须与 `replacementSql` 完全一致。`replacementSql` 非空而 `replacementUnits` 缺失时，服务端直接拒绝（`GOV_REVISION_UNITS_REQUIRED`），不会再把它当成"剩余语句全部无需执行"。只有确认剩余语句全部放弃时才显式传空数组 `[]`：组被整组移除并记录 `WHOLE_GROUP_REMOVED`，替换 SQL 不会执行；若这是最后一个组，工单直接 `FINISHED`，之后无法再修订。

其他可选字段：`reason`（修订说明）、`rollBackSql`（为空时系统生成模板）。

- 一次只提交一个失败数据库组；全部修订完才推进
- **成功前缀不可改**：只能从 `resumeFromUnitId` 起往后改，`resumeFromUnitId` 之前的单元已经执行成功
- 不能把第一个库的 SQL 当整单内容
- 生产失败修订后需新的发布审批；PRE 来源的修订部分要在 PRE 再验证
- `expectedRevision` / `resumeFromUnitId` 从 `tickets/statements` 的 `groups[].execution` 读
- 修订里不能引入新会话变量/声明（`@x`），声明属于不可变的成功前缀
- 每行恰好一个最小执行单位；`replacementUnits` 拼接结果与 `replacementSql` 不一致会直接拒绝
- 只覆盖模型 2 的执行单位；没有可靠执行单位边界的历史工单，服务端直接拒绝整库修订。`DML_BATCH` 失败的分段组会自动补种单位边界，可直接按 `execution.resumeFromUnitId` 修订
- `DML_BATCH` 已提交批次（`batchesDone > 0`）或结局未裁决（`unresolvedIntent`）时拒绝整条修订，分别报 `GOV_TICKET_V2_DML_BATCH_REVISION_UNSAFE` / `GOV_TICKET_V2_DML_BATCH_RESOLUTION_REQUIRED`：这两类组的 `execution` 仍会返回（含 `revision`/`resumeFromUnitId`），但 `resubmit` 在受理阶段就同步返回上述错误码，不会退化成泛化的执行状态错误。先核对数据库实际状态，走重试/裁决或新建工单，不要重复执行已提交的行
- 只想"原样再跑一次预检"用 `retryChecks`，不要用 `resubmit`：前者复用上次受理的 SQL 与修订边界，不重建工单

### 6.8 常见退回原因

| 原因 | 规避 |
| --- | --- |
| 变更说明缺失或只有一句 | §6.4 四段模板 |
| 行数写"约"、"可能"、"若干" | 用实测 `COUNT(*)` |
| 没有回滚方案 | 结构变更写反向 DDL；数据变更写备份或反向 UPDATE |
| 多库 SQL 混在一个 group | 一库一 group |
| `PROD_DML` 含 DDL | 改提 `PRE_DDL` |
| 配套 DML 没和 DDL 放一起 | 并进同一个 `PRE_DDL` group |
| `pairId` 与 `projectGroupId` 不匹配 | 按 §8 对齐 |
| 标题无信息量 | §6.4 格式 |

### 6.9 影响等级（riskLevel）速查

工单/发布单提交后平台自动定级，四级：`LOW` 低、`MEDIUM` 中、`HIGH` 高、`CRITICAL` 极高。定级不影响准入，只用于展示和外部审批透出；生成 SQL 时可按下面规则预判并提前在变更说明里写清影响。

最终等级 = `max(语句类型, 预检命中, 预估行数)`，多语句/多库取最高：

| 维度 | 规则 |
| --- | --- |
| 语句类型 · 极高 | `DROP TABLE`、`DROP SCHEMA/CATALOG`、`TRUNCATE TABLE`、`DROP USER`、`REVOKE` |
| 语句类型 · 高 | `GRANT`、`CREATE/ALTER USER`、`DROP VIEW/INDEX/TRIGGER`、`DROP COLUMN`、`ALTER COLUMN`（改类型），以及其他 `DROP_` 对象 |
| 语句类型 · 中 | `ALTER TABLE`、`CREATE INDEX`、`RENAME TABLE/COLUMN/SCHEMA`、`TRUNCATE PARTITION`、`MERGE`、`ADD COLUMN`、`COMMENT`、`ADMIN` 维护类、显式 `BEGIN/COMMIT` |
| 语句类型 · 低 | `SELECT`、`INSERT`、`CREATE TABLE`、`CREATE VIEW`、`DESC/SHOW` 元数据读取 |
| `UPDATE`/`DELETE` | 无 `WHERE` 规则命中（`FAILURE`）→ 极高；多表 DML 规则命中 → 中；其余 → 低 |
| 预检命中 | 规则 `FAILURE` → 高；`TICKET` → 中；`SUGGEST`/`PASS` → 低 |
| 预估行数 | `≤1000` 低；`1001~100000` 中；`100001~1000000` 高；`>1000000` 极高（阈值按环境配置，边界严格大于） |

注意：

- `ALTER TABLE` 本身只到中；`DROP COLUMN`、改列类型才是高。
- 带显式 `BEGIN/COMMIT` 的工单至少为中。
- DDL 和部分 PG DML 没有行数估算，行数维度不升级，等级只由语句类型和预检决定。
- 发布单取来源工单等级的最高级；多库工单的行数按库累加。
- 完整判定表见 [SQL 影响等级判定口径](../../docs/governance/sql-risk-level-matrix.md)。

---

## 7. 接口手册

Base URL：`https://dbms.redbearai-inc.com`

> `dbms.py` 的 `DEFAULT_HOST` 默认就是该地址；部署在其他域名时设置 `DBMS_HOST` 环境变量覆盖即可，不需要改脚本。
> 控制台页面是 `https://dbms.redbearai-inc.com/#/`，`#/` 是前端 hash 路由。**接口不带 hash**。

### 7.1 签名（7 参数，硬切，无兼容）

**随请求发送的 5 个公共参数 + `Signature`**（query 或 header，二选一）

| 参数 | 值 |
| --- | --- |
| `AccessKeyId` | 你的 AccessKeyId |
| `SignatureMethod` | 固定 `HmacSHA1` |
| `SignatureNonce` | 每次唯一，建议 UUID |
| `Timestamp` | **epoch 毫秒**（UTC），偏差超 ±5 分钟拒绝 |
| `BodyDigest` | 实际发送 body 字节的 SHA-256 **小写十六进制** |
| `Signature` | 见下 |

空 body 固定摘要：`e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855`

**待签名字符串**

参与签名共 **7 个**：上面 5 个（不含 `Signature`）+ `HttpMethod` + `Path`。

`HttpMethod` / `Path` **不随请求发送**，只参与签名；服务端从真实请求重新推导，所以签名不能换方法或路径重放。

```
1. 按参数名字典序排序，对 key 和 value 分别 percent-encode
2. 用 & 连接
   AccessKeyId=..&BodyDigest=..&HttpMethod=POST&Path=%2Fapi%2Fopen%2F..&SignatureMethod=HmacSHA1&SignatureNonce=..&Timestamp=..
3. 把整串再做一次同样的 percent-encode，得到 stringToSign
4. Signature = Base64( HMAC-SHA1( stringToSign 的 UTF-8 字节, SecretKey 的 UTF-8 字节 ) )
```

percent-encode：`URLEncoder.encode(v,"UTF-8")` → `+`→`%20` → `*`→`%2A` → `%7E`→`~`。Python 等价 `quote(v, safe="")`（不产生 `+`、`*`，且不转义 `~`）。

**关键坑**

- `BodyDigest` 必须基于**实际发送的字节**。JSON 空格、键顺序、unicode 转义差异都会导致摘要不符 → 497
- `Path` 是不含 query 的路径
- `Timestamp` 是毫秒不是秒
- `SignatureNonce` 每次必须不同，否则判重放

### 7.2 响应信封

```json
{ "code": "1", "msg": "request success", "requestId": "…", "data": {} }
```

- `code="1"` 成功；其他为业务错误码（`"1001"` 通用业务错误、`"10001"` 系统异常、`"0"` 参数校验失败/查询超时等），失败时看 `msg`；`data` 失败时可能为 `null`
- 排查问题时提供 `requestId`
- 认证层失败时 **HTTP 状态码即错误码，body 为 `{}`**：497 签名错误（含 `HttpMethod`/`Path` 与签名不一致、`BodyDigest` 不符、`Timestamp` 偏移超 ±5 分钟、nonce 重放）/ 498 `AccessKeyId` 不存在 / 499 公共参数缺失

### 7.3 接口清单

| 分组 | 接口 | 用途 | 写 |
| --- | --- | --- | --- |
| 元数据 | `POST /api/open/datasource/dsSettings` | 数据源类型特性（层级数、限定符、大小写） | 否 |
| 元数据 | `POST /api/open/datasource/listLevels` | 环境 → 数据源 → 库 → 表 逐级浏览 | 否 |
| 元数据 | `POST /api/open/datasource/listLeaf` | 某层级下的叶对象 | 否 |
| 元数据 | `POST /api/open/datasource/listDs` | 有权限的数据源 | 否 |
| 元数据 | `POST /api/open/datasource/detailDs` | 数据源详情 | 否 |
| 查询 | `POST /api/open/query/syncQuery` | 同步执行 SQL | **是** |
| 工单 | `POST /api/open/dbchange/ownership/list` | 项目 / 项目组字典 | 否 |
| 工单 | `POST /api/open/dbchange/pairs` | 库映射（取 `pairId`） | 否 |
| 工单 | `POST /api/open/dbchange/tickets/submit` | 提交工单 | **是** |
| 工单 | `POST /api/open/dbchange/tickets` | 按库名查工单列表 | 否 |
| 工单 | `POST /api/open/dbchange/tickets/detail` | 工单详情 | 否 |
| 工单 | `POST /api/open/dbchange/tickets/statements` | 语句组与预检结果 | 否 |
| 工单 | `POST /api/open/dbchange/tickets/return` | 执行失败后退回修订（`EXEC_FAIL` → `REVISION`） | **是** |
| 工单 | `POST /api/open/dbchange/tickets/resubmit` | 重提 | **是** |
| 工单 | `POST /api/open/dbchange/tickets/retryChecks` | 预检失败后原样重试后台检查 | **是** |
| 工单 | `POST /api/open/dbchange/ledger/list` | 可合并台账 | 否 |
| 工单 | `POST /api/open/dbchange/ownership/correct` | 纠正台账候选工单的项目归属 | **是** |
| POC | `POST /api/open/pocsync/releases`、`release/stmts`、`patrol/runs`、`patrol/items` | 查看 POC 发布单内容与巡检结果（只读，不限权限） | 否 |

台账转发布单（`releases/create-with-approval`，会发起审批流程，与页面「转发布单」一致）普通账号也能调，但通常由发布负责人操作，本文不展开；由该入口创建、尚未执行的发布单可用 `releases/cancel-with-approval` 撤销（创建人/主账号/维护者）。

**请求体上限 10 MB**：所有 `/api/open/*` 请求在过滤器层限制 10 MB，超过直接返回 HTTP 413（body `{}`，在认证之前拦截）。`syncQuery` 的 `queryString` 另有 2 MB 字符上限。

### 7.4 接口明细

#### `POST /api/open/datasource/dsSettings` — 数据源类型特性

无请求体（BodyDigest 用空串摘要）。响应 `DmConsoleSettingsVO[]`：`dsType`、`caseType`、`leftQualifier`/`rightQualifier`、`levels`（层级名列表）、`leafExpand`。用来确认某种数据源的 `levels` 有几级（MySQL 三级；PG 四或三级，三级默认 schema 为 `public`），以及标识符包裹符。

#### `POST /api/open/datasource/listLevels` — 层级浏览

请求：`{ "levels": ["1","23"], "refreshCache": false }`

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `levels` | string[] | 是 | 路径，可为空数组 |
| `refreshCache` | boolean | 否 | 强制刷新元数据缓存 |

空数组 → 环境；1 个元素（环境 ID）→ 该环境数据源；≥2 → 逐级下钻。

响应 `BrowseLevelsVO[]`：`objName`（作为下一级 `levels` 取值）、`objId`、`objAlias`、`objType`（`Env`/`Instance`/`RdbCatalog`/`RdbSchema`/`RdbTable`/…）、`objAttr`。

下钻 ≥2 级需要 `DM_DAUTH_QUERY`，权限不足返回错误信封而非空数组。

#### `POST /api/open/datasource/listLeaf` — 叶对象

请求：`{ "levels": ["1","23","orders_db"], "leafType": "TABLE", "refreshCache": false }`

`leafType` 必须传 `UmiTypes.typeName`（大小写不敏感）：`TABLE` / `VIEW` / `TRIGGER` / `FUNC` / `PROC` 等。**`FUNC`、`PROC` 不是 `Function`、`Procedure`**；传 `RdbTable` 这类非枚举值返回 `code="10001"`（`unsupported leafType`）。**MySQL 族只支持这 5 种**；`SEQUENCE` / `KEY` / `MATERIALIZED` / `SYNONYM` 等执行期报错 `UnsupportedOperationException`（`code="10001"`）。

响应同 `BrowseLevelsVO[]`。**不返回列结构**，列结构用 `syncQuery` 查。

#### `POST /api/open/datasource/listDs` — 数据源列表

请求（全可选，多条件为「与」）：`dataSourceId`、`dataSourceType`（`MySQL`/`PostgreSQL`/…，拼写严格）、`instanceIdLike`、`instanceDescLike`、`hostLike`。

响应 `DmApiDataSourceVO[]`：`envId`、`envName`、`dataSourceId`、`dataSourceType`、`instanceId`、`instanceDesc`、`host`、`version`。

#### `POST /api/open/datasource/detailDs` — 数据源详情

请求：`{ "dataSourceId": 23 }`。响应含 `id`、`dataSourceType`、`host`、`instanceId`、`instanceDesc`、`version`、`owner`、`accountName`、`lifeCycleState`。

`data=null` 表示无权限；`code="10302"` 不存在。

#### `POST /api/open/query/syncQuery` — 同步查询与执行

```json
{
  "levels": ["1", "23", "orders_db"],
  "queryType": "RequestQuery",
  "queryString": "SELECT id, status FROM orders WHERE id = 100;",
  "queryForce": false
}
```

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `levels` | string[] | 是 | `["<环境ID>","<数据源ID>","<Catalog>","<Schema>"]`；MySQL 三级，PG 四或三级（三级默认 schema 为 `public`） |
| `queryType` | string | 是 | `RequestQuery`（执行）/ `RequestPlan`（执行计划）。`RequestPlan` 的 `queryString` 写原语句、不带 `EXPLAIN`；`RequestQuery` 发送字面 `EXPLAIN` 会被平台拒绝并提示改用 `RequestPlan` |
| `queryString` | string | 是 | SQL，可多条（分号分隔），上限 **2 MB 字符** |
| `queryForce` | boolean | 否 | 规则告警后是否强制执行，默认 `false` |

响应 `DmApiQueryResultVO` 关键字段：`script`（实际执行，可能经脱敏改写）、`original`、`rewriteTags`、`ruleCheckLevel`、`ruleCheckList`、`columnList` / `columnType`、`rows`、`fetchCount`、`msgList`。`rows` 每行为 `{"rowId": ..., "data": [{"value", "mask", "error"}]}`，按 `columnList` 顺序取 `data[i].value`；`mask=true` 为脱敏占位，`error=true` 表示该单元格取值出错。

**必须看 `msgList` 与 `ruleCheckLevel`。** 权限、授权、治理、规则拒绝，以及 **SQL 语法错误、库/表不存在、连接失败**等执行期失败，都是 HTTP 200 + `code="1"`，错误在 `msgList[].entities[]`（`level=Error`）。只有 HTTP 等待超时、执行被中断才返回 `code="0"`。

限制：

- **单条语句 30 秒超时**：控制台交互查询默认给每条语句设置 30 秒 `Statement` timeout，`SELECT SLEEP(55)` 这类慢语句约 30 秒就会被驱动取消，不会等到 54 秒
- **HTTP 等待上限 54 秒**：只有 worker 在 54 秒内没有回终态时才返回 `code="0"` + `Query timeout(54 sec) in DBMS`；该分支**不取消**后台执行。正常慢语句会先被 30 秒语句超时终止，仍返回 `code="1"`
- 因此 `code="1"` 不等于成功：必须看 `msgList`。超时取消后可能只剩 `Waiting for receive result` 的 Info，既不能当作成功，也不能证明语句未执行——以数据库实际状态为准
- 固定 `autoCommit=true`、`readOnly=false`，不支持 `BEGIN`/`COMMIT`/`ROLLBACK`、`USE`
- 默认最多 **3000 行 / 200 MB**，超限截断给 `Warn`
- 多语句只返回最后一组的 `columnList`；`rows` 是各结果集拼接
- 大结果集自己 `LIMIT` / 分页

#### `POST /api/open/dbchange/ownership/list` — 项目归属字典

请求体可为空或 `{}`；`BodyDigest` 必须按实际发送的字节计算（空 body 用空串摘要）。响应：

```json
{
  "projects": [{ "id": 1, "code": "LINGQI", "name": "灵启项目", "enabled": true }],
  "groups":   [{ "id": 11, "projectId": 1, "code": "PRODUCT_A", "name": "产品线名称", "enabled": true }]
}
```

只能选 `enabled=true`，且组 `projectId` 对得上。ID 与名称以返回为准，不要照抄示例。

#### `POST /api/open/dbchange/pairs` — 库映射（取 `pairId`）

**功能**：按项目组查可用的 PRE ↔ PROD 库映射。只读，与提交时的校验使用同一段逻辑，**查得到的就能提交**。

请求：

```json
{ "projectGroupId": 11, "projectId": 1, "side": null }
```

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `projectGroupId` | long | 是 | 来自 `ownership/list` 的 `groups[].id` |
| `projectId` | long | 否 | 交叉校验用；省略则由服务端按组反查。与组不匹配会报 `OWNERSHIP_FILTER_CONFLICT` |
| `side` | string | 否 | `PRE` / `PROD` / 不传（两侧都要）。传 `PRE` 会排除未配置预发端的映射 |

响应 `DbPairVO[]`：

| 字段 | 说明 |
| --- | --- |
| `id` | **`pairId`**，填到 `groups[].pairId` |
| `preDsId` / `preDbName` / `preEnvName` | PRE 侧数据源与库名 |
| `prodDsId` / `prodDbName` / `prodEnvName` / `prodEnvId` | PROD 侧数据源与库名 |
| `status` / `remark` | 映射状态与备注 |
| `projectId` / `projectName` / `projectGroupId` / `projectGroupName` | 归属快照 |

过滤规则：仅有权限的数据源、仅启用映射、归属匹配、`side=PRE` 时要求预发端完整。返回空数组通常意味着归属选错或映射未配置预发端，不是权限问题。

**不要缓存结果写进文档或代码。** 映射删除重建后 `pairId` 会换号，写死的号可能指向另一套库。

#### `POST /api/open/dbchange/tickets/submit` — 提交工单

请求字段见 §6.2–6.5。响应：

```json
{ "ticketId": 100, "bizId": "…", "ticketStatus": "PRECHECK_PENDING", "ticketType": "PROD_DML" }
```

**HTTP 成功 + `PRECHECK_PENDING` 只表示受理**，必须轮询到稳定态。

#### `POST /api/open/dbchange/tickets` — 按库名查工单

```json
{ "dbName": "orders_db", "ticketType": "PROD_DML", "executedOnly": false, "page": 1, "size": 20 }
```

`dbName` 必填，匹配映射 pre 或 prod 侧库名。`ticketType` 精确匹配，非法值返回空集。可选 `projectId` / `projectGroupId` / `unassignedOnly`，分页前过滤。

响应 `OpenDbChangeTicketVO[]`：`ticketId`、`ticketType`、`approvalMode`、`ticketStatus`、`title`、`dbNames`、`sqlSummary`、`execStatus`、`executedAt`、`promoted`、`releaseId`/`releaseNo`/`releaseStatus`、两级归属快照。

#### `POST /api/open/dbchange/tickets/detail` — 工单详情

请求 `{ "ticketId": 100 }`。响应含基础信息、`description`、`statusMessage`、`approType`、`ownerUserName`、`processList`（`APPROVAL`/`CONFIRM`/`EXECUTION` 三阶段 + `activities`）、`events`（事件流水）、`releaseId`/`releaseNo`。

已脱敏，不含 AK/SK 与内部异常栈。

#### `POST /api/open/dbchange/tickets/statements` — 语句组明细

请求 `{ "ticketId": 100 }`。工单不存在或不是治理 V2 工单时 `data` 为 `null`；治理 V2 工单没有语句组时 `groups` 为空数组。响应 `groups[]`：

| 字段 | 说明 |
| --- | --- |
| `groupId` | 组 ID，`resubmit` 定位用 |
| `pairId` / `dsId` / `dbName` | 映射、执行侧数据源、库名 |
| `sqlContent` | SQL 全文 |
| `precheckResult` | 预检结果（JSON 字符串） |
| `execStatus` | `PENDING`/`EXECUTING`/`SUCCESS`/`FAILED` |
| `execDetail` | 执行明细 / 错误 |
| `execution` | 执行单位视图，含 `revision`、`units[]`；修订时从这里读 `expectedRevision` 与 `resumeFromUnitId`。`DML_BATCH` 执行失败的分段组也会补种边界并返回该字段 |

**排查"预检为什么失败""执行为什么失败"的第一入口。**

#### `POST /api/open/dbchange/tickets/return` — 退回修订

请求 `{"ticketId": 100, "reason": "..."}`。前置状态 `EXEC_FAIL`，或 `WAIT_EXEC` 且至少一个语句组 `FAILED`；语句已合并进生产发布单时返回 `GOV_TICKET_V2_ALREADY_MERGED`。开放接口只校验工单归属，不强制调用者是申请人。

成功只把工单置为 `REVISION` 并通知申请人，不执行任何 SQL。随后用 `tickets/resubmit` 提交修订。

#### `POST /api/open/dbchange/tickets/resubmit` — 重提

请求 `{"ticketId": 100, "groups": [...], "reason": "...", "rollBackSql": "..."}`，前置状态 `REVISION` 或 `PRECHECK_FAILED`。成功仅代表后台检查已受理，返回 `PRECHECK_PENDING`。字段与边界见 §6.7。

执行失败修订时每个组必须同时带 `replacementSql` 与 `replacementUnits`；`replacementSql` 非空而缺少 `replacementUnits` 会被直接拒绝（`GOV_REVISION_UNITS_REQUIRED`）。

#### `POST /api/open/dbchange/tickets/retryChecks` — 重试后台检查

请求 `{"ticketId": 100}`，前置状态 `PRECHECK_FAILED`。复用最近一次受理的 SQL 与修订边界，不重建工单；成功返回普通信封（无 `data`），工单回到 `PRECHECK_PENDING`。**只改 SQL 时用 `resubmit`，`retryChecks` 不会修改任何语句。**

#### `POST /api/open/dbchange/ledger/list` — 变更台账

请求（字段均可选，也支持 GET 查询参数）：`ticketType`、`promoted`（`false` 仅未合并、`true` 仅已合并）、`projectId` / `projectGroupId` / `unassignedOnly`、**`pageNum` / `pageSize`**（默认 1 / 20，注意不是 `page`/`size`）。

每行含 `ticketId`、`ticketTitle`、`ticketType`、`approvalMode`、`execStatus`（`SUCCESS` = 已执行 `PRE_DDL`；`PENDING` = 进池 `PROD_DML`）、`sqlSummary`、`preDbs`、`prodDbs`、`promoted`、`releaseNo`/`releaseStatus`、`ghostRouted`/`dmlBatchRouted`、两级归属快照。不含完整 SQL 与凭据，也不返回 `total`。

用于确认"我的 `PRE_DDL` 是否已进入可发布状态"。`promoted=false` 的 `ticketId` 可作为 `releases/create-with-approval` 的候选（用户建单）。`dbms.py` 没有 ledger 子命令，用 `raw` 调：`python3 dbms.py raw --path /api/open/dbchange/ledger/list --body '{"promoted":false,"pageNum":1,"pageSize":20}'`。

#### `POST /api/open/dbchange/ownership/correct` — 纠正项目归属

归属在工单创建时冻结；本接口只用于补录/纠正**台账候选**工单，不改变审批中、执行中或已合并发布单的归属。

请求：`{"ticketId": 100, "currentProjectGroupId": 11, "projectGroupId": 12}`。`currentProjectGroupId` 是乐观并发校验（与库中不一致返回 `OWNERSHIP_CHANGED`），历史未归属可为 `null`；`projectGroupId` 必须来自 `ownership/list` 且启用。

可纠正条件：

- `PRE_DDL`：工单 `FINISHED` 且所有语句组 `execStatus=SUCCESS`；
- `PROD_DML`：工单 `WAIT_RELEASE` 且所有语句组 `execStatus=PENDING`；
- 语句未被任何生产发布单引用。

权限：AK 必须是工单发起人、主账号或维护者。错误：`OWNERSHIP_NOT_LEDGER`、`OWNERSHIP_MERGED`、`OWNERSHIP_CHANGED`、`OWNERSHIP_FORBIDDEN`。成功后写 `dm_gov_ownership_audit` 审计，响应无 `data`。`dbms.py` 用 `raw` 调：`python3 dbms.py raw --path /api/open/dbchange/ownership/correct --body '{"ticketId":100,"currentProjectGroupId":11,"projectGroupId":12}'`。

#### `POST /api/open/dbchange/releases/cancel-with-approval` — 撤销发布单

撤销通过 `releases/create-with-approval` 创建、仍在审批中的发布单：本地置 `CANCELLED` 的同时通知钉桥撤销钉钉流程。请求 `{"releaseId": 500, "reason": "需求取消"}`。**权限**：创建人、主账号或维护者；前置状态 `APPROVING`/`APPROVED` 且无执行记录。`dbms.py` 用 `raw` 调：`python3 dbms.py raw --path /api/open/dbchange/releases/cancel-with-approval --body '{"releaseId":500,"reason":"需求取消"}'`。

#### POC 发布单 — 只提供查询

POC 发布单由生产语句执行钩子按项目组自动创建/追加，**执行入口不通过本 skill 提供**；这里只读查询发布单内容与巡检结果。POC 发布单在收集阶段保存的是**生产发布单整组语句快照**：`pocsync/release/stmts` 的 `sqlContent` 包含该组里的 DML，不是只筛 DDL 后的文本。执行时按语句单元拆分，只有纯 DDL 单元真正执行；DML 单元记 `SKIPPED / DML`，DDL+DML 混合单元记 `SKIPPED / MIXED_STATEMENT`，其它非 DDL 记 `SKIPPED / NOT_DDL`，`status=SUCCESS` 不代表 DML 被重放。执行失败的单元只能由管理员在控制台修改或删除（修改后发布单自动续跑），也支持管理员暂停 / 继续执行。POC DDL 不受控制台 30 秒超时限制，按 `pocSyncStatementTimeoutSeconds`（默认 1800 秒）执行；超时表现为 `Statement cancelled due to timeout or client request`。

查询接口不限权限，**`data` 均为数组**，按数组取第一条，不要按对象解析：

- `pocsync/releases`（`projectGroupId` / `statusScope` / `limit`）：发布单列表
- `pocsync/release/stmts`（`releaseId` / `limit`）：每行含 `pocReleaseId`、`releaseId`、`releaseStmtId`、`sourceTicketId`、`prodDbName`、`prodDsId`、`status`、`executedAt`、`sqlContent`（整组 SQL 全文）
- `pocsync/patrol/runs`（`page` / `limit`）、`pocsync/patrol/items`（`runId` / `bindingId` / `page` / `limit` ≤ 200）

POC 目标数据源不一定出现在 `datasource/listDs` 中；要直连核对 POC 库结构，需要 POC 环境的数据源权限或在控制台查看。

---

## 8. 项目归属与库映射

`projectId` / `projectGroupId` / `pairId` 都是数字，**一律现查，不写死**。

```bash
python3 dbms.py owners                          # 主项目 + 项目组
python3 dbms.py pairs --group <projectGroupId>  # 该组下的库映射，含 pairId
```

### 8.1 必须现查的参数

| 参数 | 从哪来 | 用在哪 | 会变吗 |
| --- | --- | --- | --- |
| `projectId` | `owners` → `projects[].id` | `pairs` 的交叉校验（可省略） | 会增减 |
| `projectGroupId` | `owners` → `groups[].id`（启用且 `projectId` 对得上） | 提交工单、查 `pairs` | 会增减 |
| `pairId` | `pairs` → `id` | `groups[].pairId` | 映射删除重建会换号 |
| `envId` | `listLevels([])` | `levels` | 环境重建会变 |
| `dsId` | `listLevels([envId])` | `levels` | 数据源重建会变 |
| 库名 / schema | `listLevels([envId, dsId])` | `levels`、工单说明 | 会改名 |

**为什么不能写死**：`pairId` 删除后重建会换号，旧号可能指向另一套库。写死的后果不是报错，而是"合法但不该用"的 ID 提交成功、改错库——这是静默错误，比失败更危险。

### 8.2 项目归属对照

业务上说的项目 ↔ 控制台里的主项目名称：

| 业务口径 | 主项目名称 `projectName` |
| --- | --- |
| 记忆科学项目 | `MemoryBear` |
| 灵启项目 | `灵启中台` |

`projectGroupId` 不在这里写死，用 `dbms.py owners` 取 `groups[].id`，并核对 `groups[].projectId` 与对应主项目的 `id` 一致。

一个主项目下可能有多个项目组（产品线）。工单只认 `projectGroupId`，所以**先确认这次变更属于哪个产品线**；只填错组、不填错项目，工单会被退回到正确的组。

### 8.3 已知库映射（说明性，不作为提交依据）

| 业务项目 | PRE 库名 | PROD 库名 |
| --- | --- | --- |
| 灵启 | `redbear-lingqi-pre` | `redbear-lingqi-prod` |

- `pairId` 用 `dbms.py pairs --group <projectGroupId>` 取，不要从这张表推。
- `PRE_DDL` 跑在 PRE 侧，`PROD_DML` 跑在 PROD 侧，同一个 `pairId` 按类型自动决定，不需要分别为两侧选择。
- 同一 `pairId` 只能属于一个 `projectGroupId`。
- `pairs` 的过滤条件与提交校验一致（启用、归属匹配、PRE 侧已配置），**所以查得到的就一定能提交**；查不到通常是归属选错或映射未配置预发端。

### 8.4 POC ↔ PROD（不用于提工单）

| 业务项目 | POC 库名 | PROD 库名 |
| --- | --- | --- |
| 灵启 | `redbear-lingqi-poc` | `redbear-lingqi-prod` |

只决定"生产 DDL 成功后是否下发 POC"，**不参与工单提交的库选择**。POC 的 DML 直接用 `syncQuery`，POC 的 DDL 由生产发布单自动下发。

### 8.5 环境与数据源 ID

`envId` / `dsId` 会随实例重建变化，**不要硬编码**，每次会话现取：

```bash
python3 dbms.py envs
python3 dbms.py ds --env <envId>
```

---

## 9. 交付前自检

输出任何 SQL 或调用任何写接口前，逐条确认：

- [ ] 表结构来自本次会话的真实查询，不是记忆或代码推断
- [ ] 每个列名、类型、长度、可空性都与真实结构一致
- [ ] `WHERE` 有对应验证查询，且说明了影响行数
- [ ] 没有 `SET ...`、`USE`、临时表、`DELIMITER`、`SAVEPOINT`/`XA`
- [ ] 没有跨库引用
- [ ] 没有占位符、注释掉的旧语句、`-- TODO`
- [ ] 语句可重跑，或说明了不可重跑的原因
- [ ] `envId` / `dsId` / 库名来自接口返回，且与 `pairId` 归属一致
- [ ] 同表多条 ALTER 已合并；索引命名符合 `idx_` / `uk_`
- [ ] `INSERT` 已显式列出字段，没有省略字段列表的 `VALUES`
- [ ] DML 的 `WHERE` 已用 `--plan`（RequestPlan）确认命中索引，无列上函数、隐式转换、无连接多表
- [ ] 新建表 / 新增列符合主键、注释、金额 / 状态 / 时间类型与索引数量规范
- [ ] 大表 DDL 已走 gh-ost 或在线算法，并安排在低峰 / 变更窗口
- [ ] 危险语句（`DROP` / `TRUNCATE` / 批量 `DELETE`）单独列了影响范围
- [ ] 每条 DDL 已标注 `兼容变更` 或 `破坏性变更（需 expand-contract，至少 5 个版本）`
- [ ] 废弃表没有直接 `DROP`，而是重命名为 `<原表名>_<yyyyMMddHHmmss>_del`
- [ ] 凭据没有出现在输出里

## 10. 常见失败

| 现象 | 原因 | 处理 |
| --- | --- | --- |
| HTTP 497/498/499，body `{}` | 497 签名错误（`BodyDigest` 与实际字节不一致、`Path` 写错、`Timestamp` 非毫秒或超 ±5 分钟）；498 `AccessKeyId` 不存在；499 公共参数缺失 | 按 §7.1 重新签，发送同一份字节 |
| `code="1"`，`msgList[].entities[].level=Error` | 权限、规则、治理拦截，或 SQL/对象/连接错误 | 读 `msgList` 原文；SQL 报错也是 `code="1"`，不能只看 `code` |
| `code="0"` + `Query timeout(54 sec)` | HTTP 等待 54 秒仍无终态（worker 卡住或离线） | 缩小范围/分批；该分支不会取消后台查询 |
| `code="1"` 但只有 `Waiting for receive result` Info、没有结果 | 单条语句触发 30 秒 Statement timeout 被取消，或长查询仍在后台执行 | 不要当作成功；按数据库实际状态确认，缩小范围或改异步/工单 |
| `unsupported leafType: xxx`（`code="10001"`） | `leafType` 传了非 `UmiTypes` 码 | 用 `TABLE`/`VIEW`/`FUNC`/`PROC` 等枚举码 |
| `CONSOLE_QUERY_GOV_DDL_REJECT` | 在治理预发库直连执行 DDL | 改走 `PRE_DDL` |
| `ruleCheckLevel=TICKET` | 命中规则需工单 | 改走工单，不要 `queryForce=true` |
| 提交后变 `PRECHECK_FAILED` | 后台语法/风险评估未通过 | `statements` 看 `precheckResult`，修正后 `resubmit`；只想原样重跑用 `retryChecks` |
| 修订重提报 `GOV_REVISION_UNITS_REQUIRED` | 只传了 `replacementSql`，没有传 `replacementUnits` | 补传与 `replacementSql` 完全一致的 `replacementUnits`；只有确实放弃剩余语句时才传 `[]` |
| 修订报 `GOV_TICKET_V2_DML_BATCH_REVISION_UNSAFE` | 该组分批执行已提交部分批次，整条语句重跑会重复执行已提交的行 | 先核对数据库实际状态；用剩余内容新建工单，或走重试/裁决流程，不要按整条语句修订 |
| 修订报 `GOV_TICKET_V2_DML_BATCH_RESOLUTION_REQUIRED` | `DML_BATCH` 结局未裁决（窗口崩溃，`unresolvedIntent`） | 先由管理员完成裁决（重跑或跳过该批），再修订 |
| 旧版本下修订重提后工单直接 `FINISHED`，替换 SQL 却没执行 | 当时缺失的 `replacementUnits` 被当作空数组，整组按"剩余语句无需执行"移除并记录 `WHOLE_GROUP_REMOVED` | 新版本已改为直接拒绝；已 `FINISHED` 的历史工单只能新建工单重做 |
| 提交报 `AUTH_NO_AUTH_ERROR`（文案：需要具备 DM_DAUTH_QUERY 权限） | 对库映射预发侧数据源没有任何数据源权限 | 让管理员在「数据源 → 权限」授予任一权限；不要换账号试探 |
| 提交报 `GOV_TICKET_V2_DIRECT_REQUIRES_EXTERNAL` | `PROD_DML + DIRECT` 但目标环境未开启外部审批（External） | 改 `VIA_RELEASE`，或请管理员开启外部审批 |
| 提交报 `GOV_RELEASE_DING_IDENTITY_REQUIRED` | 申请人没有钉钉 `userId` / `deptId` | 先补钉钉身份，或改 `VIA_RELEASE` |
| 报「返回结果中禁止有同名字段，请使用 as 区分」 | 顶层纯 `SELECT` 的结果列解析出重名（常见于 `SELECT NULL, NULL`、`SELECT 'a', 'a'` 这类无别名表达式） | 给重复列加 `AS`；`INSERT ... SELECT`、`REPLACE ... SELECT` 等不返回结果集的语句不会触发该报错 |
| HTTP 413，body `{}` | 请求体超过 10 MB | 拆分请求；`syncQuery` 注意 `queryString` 另有 2 MB 上限 |
| `pairId` 不属于 `projectGroupId` | 归属与映射不匹配 | 按 §8 重新选 |
| 生产发布只重放了 DDL | 配套 DML 没进同一个 `PRE_DDL` group | 补提 `PROD_DML`，或重做 `PRE_DDL` |

---

## 附录：签名客户端

客户端源码见同目录 `dbms.py`，只依赖 Python 3.9+ 标准库，凭据只从环境变量读。**不要把脚本内容复制回本文档**；分发时整个 `dbms-ai-sql/` 目录一起给，只拿到 Markdown 时向分享人索取 `dbms.py`，不要自行重写签名逻辑。

常用子命令（完整参数见 `python3 dbms.py --help`）：

| 子命令 | 用途 | 关键参数 |
| --- | --- | --- |
| `envs` | 列出环境 | — |
| `ds` | 列出数据源 | `--env <envId>` |
| `ls` | 逐级浏览库 / schema | `--levels 1,23[,db]` |
| `leaf` | 列出表 / 视图等叶对象 | `--levels ... --type Table` |
| `sql` | 同步执行查询或 DML | `--levels ... --sql "..."` 或 `--file change.sql`；`--plan` 取执行计划，`--force` 在规则告警后强制执行 |
| `owners` | 主项目 / 项目组字典 | — |
| `pairs` | 项目组下的库映射与 `pairId` | `--group <projectGroupId>`，可选 `--side PRE` / `--side PROD` |
| `tickets` | 按库名查工单 | `--db <dbName>`，可选 `--type PRE_DDL` / `--type PROD_DML` |
| `ticket-detail` | 工单详情 | `--id <ticketId>` |
| `ticket-statements` | 工单语句组与预检结果 | `--id <ticketId>` |
| `ticket-submit` | 提交工单 | `--body ticket.json` 或 `--json '{...}'` |
| `raw` | 调用任意 `/api/open` 路径 | `--path /api/open/... --body '{...}'` |

全局 `--json` 输出原始 JSON，便于管道处理。
