# CloudDM 项目功能与逻辑设计审核报告

## 1. 审核结论

本次基于项目源码、调用链、MyBatis Mapper、服务层和控制器实现进行了静态审核。项目整体分层和业务覆盖较完整，但发现若干需要优先处理的安全与逻辑风险：

- 环境删除流程存在跨租户资源存在性及实例信息泄露风险。
- 删除不存在或并发删除的环境时，控制器可能触发 `NullPointerException`。
- Redis 解析器对一批已经被语法解析器接受的合法命令直接抛出 `UnsupportedOperationException`。
- MyBatis 中存在 `${...}` 直接拼接 SQL 的实现，当前部分调用虽依赖内部参数，但存在注入和后续维护风险。
- 工单调度部分存在异常后仅记录日志、缺少明确重试/退避/终态处理的风险。
- 账号迁移脚本和环境排序等实现还需要补充升级及边界测试。

建议优先修复高风险项，再补充数据库、多租户、Redis 解析和调度恢复相关的自动化测试。

---

## 2. 高风险问题

### 2.1 环境删除流程可能泄露跨租户资源信息

**位置：**

- `backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/service/impl/RdpDsEnvServiceImpl.java:103`
- 方法：`RdpDsEnvServiceImpl.deleteDsEnv`

关键代码：

```java
List<DmDsDO> bindDsList = datasourceDal.dsMapper().listByDsEnvId(dsEnvId);
```

该查询仅使用 `dsEnvId`，没有附带 `puid` 或其他租户条件。之后真正删除环境时才使用了租户条件：

```java
return this.systemDal.envMapper().deleteDsEnv(dsEnvId, puid);
```

攻击者或普通用户提交一个不属于自己的环境 ID 时，系统可能先查询到该环境绑定的数据源，并在错误信息中返回实例 ID：

```java
JsonUtils.toJson(instanceIdList)
```

虽然最终删除 SQL 带有 `owner_uid = puid`，不一定能够直接删除其他租户的环境，但会造成跨租户资源存在性和实例标识泄露。

**建议：**

1. 先使用 `puid + dsEnvId` 校验环境归属。
2. 查询绑定数据源时也必须使用 `puid + dsEnvId` 条件。
3. 对不存在、不属于当前用户的资源统一返回业务异常，不返回跨租户资源信息。
4. 增加跨租户删除和错误信息泄露测试。

---

### 2.2 删除不存在的环境会触发空指针

**位置：**

`backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/env/EnvController.java:128-140`

关键代码：

```java
DmSysEnvDO rdpDsEnvDO = rdpDsEnvService.queryByUserAndId(puid, uid, dsEnvId);
int affectRows = rdpDsEnvService.deleteDsEnv(puid, uid, dsEnvId);

this.rdpOpAuditService.logAndAddOperationAudit(
    ...,
    rdpDsEnvDO.getEnvName()
);
```

当环境不存在、环境已被并发删除，或者环境不属于当前用户时，`queryByUserAndId` 可能返回 `null`。随后调用 `rdpDsEnvDO.getEnvName()` 会抛出 `NullPointerException`，最终表现为 500 错误。

**建议：**

- 在进入删除逻辑后明确校验 `rdpDsEnvDO == null`，转换为国际化业务异常。
- 根据删除影响行数判断删除结果。
- 更理想的方式是在事务内完成资源归属校验、绑定检查和删除，减少查询与删除之间的竞态窗口。
- 为不存在、越权、并发删除分别补充测试。

---

### 2.3 Redis 解析器对合法命令直接抛出异常

**位置：**

`backend/clouddm-plugins/clouddm-sql/sql-redis/src/main/java/com/clougence/sql/redis/parser/DefaultRedisParserVisitor.java:5317-5379`

例如：

```java
@Override
public T visitCmdClientCaching(CmdClientCachingContext ctx) {
    throw new UnsupportedOperationException(); // TODO
}
```

目前至少存在以下未实现分支：

- `CLIENT CACHING`
- `CLIENT GETNAME`
- `CLIENT GETREDIR`
- `CLIENT ID`
- `CLIENT INFO`
- `CLIENT KILL`
- `CLIENT KILL ... BY ...`

这些命令已经能够通过 Redis grammar 的语法解析，但 visitor 阶段会直接抛出 `UnsupportedOperationException`。如果该解析器用于 SQL 审核、安全分析或工单预检查，单条合法但未实现的命令可能导致整次请求失败。

**可能影响：**

- SQL 审核接口返回 500。
- 工单预检查失败。
- 安全规则分析中断。
- 批量语句因其中一条命令失败而整体失败。

**建议：**

1. 如果命令不支持分析，返回明确的“不支持分析”结果，而不是直接抛出未处理异常。
2. 如果必须抛异常，应转换为统一的业务异常，并保证接口返回可理解的错误信息。
3. 对“支持解析但不支持语义分析”的命令建立明确契约。
4. 增加每种未实现命令的回归测试，确认不会产生 500 或破坏其他语句处理。

---

## 3. 中风险问题

### 3.1 MyBatis 使用 `${limit}` 直接拼接 SQL

**位置：**

- `backend/clouddm-platform/cgdm-dao/src/main/resources/mybatis/mapper/DmChangeMapper.xml:118`
- `backend/clouddm-platform/cgdm-dao/src/main/resources/mybatis/mapper/DmChangeTransferMapper.xml:66`

当前实现：

```xml
LIMIT ${limit}
```

对应 Java 接口参数为 `int`，所以当前调用链中不一定能够直接形成 SQL 注入。但 `${}` 属于 SQL 文本替换，不是参数绑定，存在以下风险：

- 后续调用者很容易将参数改为 `String`。
- Mapper 层没有限制 `limit` 的取值范围。
- 零、负数或极大值可能导致数据库错误或调度任务读取过多数据。
- 调度查询的性能和稳定性依赖所有调用方都正确传入整数。

**建议：**

- 优先改为 `#{limit}`。
- 如果数据库方言不支持绑定 `LIMIT`，在服务层将值限制在明确范围，例如 `1..500`，并确保只传入经过校验的整数。
- 对调度查询增加稳定的二级排序，避免同一时间点数据顺序不确定。

---

### 3.2 `${puid}` 直接拼接 SQL

**位置：**

`backend/clouddm-platform/cgdm-dao/src/main/resources/mybatis/mapper/DmSysEnvMapper.xml:53`

当前实现：

```xml
a.owner_uid = ${puid}
```

对应 mapper 方法：

```java
List<DmSysEnvDO> queryListByParameterKey(
    @Param("puid") String puid,
    @Param("paramKey") String paramKey
);
```

`puid` 当前通常来自认证上下文，因此不能仅凭此处断定当前链路已经可直接利用。但 `${puid}` 仍然是危险的文本替换写法，后续被其他接口复用时可能形成 SQL 注入。

**建议直接改为：**

```xml
a.owner_uid = #{puid}
```

同时建议全仓库继续排查 `${...}`，除非确实需要动态 SQL 文本替换，否则统一改为 `#{...}`。必须保留 `${...}` 的场景应使用严格白名单或数值校验。

---

### 3.3 初始化迁移脚本通过字符串拼接生成 SQL

**位置：**

`backend/clouddm-boot/boot-initialization/src/main/java/com/clougence/clouddm/init/component/scripts/V202606050001__dm_auth_user_account.java:27-39`

当前实现先转义账号：

```java
String adminAccount = InitSeedConstants.escapeSqlLiteral(
    InitSeedConstants.resolveAdminAccount()
);
```

然后通过 `String.format` 拼接 SQL：

```java
String.format("""
    UPDATE dm_auth_user SET account = '%s'
    WHERE uid = '9999999999999999'
      AND (account IS NULL OR account = '')
""", adminAccount)
```

目前由于存在 `escapeSqlLiteral`，不能直接认定为 SQL 注入漏洞。但该实现仍存在：

- 转义逻辑覆盖不完整时破坏 migration 的风险。
- 不同数据库方言对字符串转义规则不一致的风险。
- 管理员账号包含特殊字符时迁移失败的风险。
- DDL、数据迁移、旧字段删除集中在一个 migration 中，失败恢复复杂。

**建议：**

1. 复核 `escapeSqlLiteral` 对单引号、反斜杠、换行和数据库方言的覆盖情况。
2. 为特殊字符账号、空账号、重复账号补充迁移测试。
3. 尽量使用迁移框架提供的参数化执行能力，避免 SQL 字符串拼接。
4. 将破坏性 DDL 与数据迁移拆分，明确每一步的升级前置条件和失败恢复策略。
5. 不修改已经发布的历史 migration；如果需要修复，应新增后续 migration。

---

## 4. 其他逻辑和设计风险

### 4.1 环境排序缺少明确的稳定二级规则

**位置：**

`backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/service/impl/RdpDsEnvServiceImpl.java:61-69`

当前代码仅按预定义环境名称计算优先级：

```java
sorted.sort(Comparator.comparingInt(env -> precedenceOf(env.getEnvName())));
```

预定义环境之外的所有环境优先级相同，并依赖数据库返回顺序保持相对顺序。Mapper 当前使用 `gmt_create DESC`，但如果创建时间相同，数据库返回顺序可能不稳定。

这不一定是严重缺陷，但如果前端或业务流程依赖环境顺序进行选择，建议明确增加 `id` 作为二级排序，并在代码中明确同名环境的处理规则。

---

### 4.2 调度任务部分异常只记录日志，可能导致工单长期卡住

**位置：**

`backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/component/approval/schedule/ApprovalTaskScheduler.java:249-341`

例如：

```java
case WAIT_EXEC: {
    try {
        this.taskProcessor.processWaitExec(afterCheck);
    } catch (Exception e) {
        log.error(...);
    }
    break;
}
```

如果 `processWaitExec` 持续抛异常，当前代码只记录日志，不一定会改变工单状态、增加重试次数或设置退避时间。可能造成：

- 工单长时间停留在 `WAIT_EXEC`。
- 调度器重复提交同一任务。
- 每秒或每轮持续产生错误日志。
- 线程池和数据库被无效重试消耗。

**建议：**

为每种状态和异常类型明确：

- 可重试异常。
- 不可重试异常。
- 最大重试次数。
- 重试退避时间。
- 最终失败状态。
- 面向用户展示的失败原因。

同时补充数据库异常、远程服务超时、线程池满、进程重启后的恢复测试。

---

## 5. 建议的修复优先级

### P0：优先修复

1. 修复 `DmSysEnvMapper.xml` 中 `${puid}` 的 SQL 文本拼接。
2. 修复环境删除流程中的跨租户查询问题。
3. 修复删除不存在环境时的 `NullPointerException`。
4. 确保 Redis 未实现命令不会导致整个业务接口返回未处理异常。

### P1：尽快处理

1. 全仓排查 MyBatis `${...}`，逐项确认是否可以改为 `#{...}`。
2. 为工单调度增加重试次数、退避和最终失败状态。
3. 为 `limit` 等调度参数增加上限和合法性校验。
4. 为 migration 增加特殊字符和已有数据兼容测试。

### P2：完善设计

1. 明确环境排序的二级排序规则。
2. 增加跨租户、并发删除、任务重启恢复和批量失败场景测试。
3. 建立 Redis 命令支持矩阵，区分“语法支持”“AST 支持”和“安全分析支持”。
4. 对所有业务异常统一使用可国际化、可追踪的错误码和错误信息。

---

## 6. 建议补充的测试场景

### 多租户与权限

- 用户 A 删除用户 B 的环境 ID。
- 用户 A 删除不存在的环境 ID。
- 环境被并发删除时再次删除。
- 环境属于当前租户但绑定了数据源。
- 错误响应中不包含其他租户的实例 ID 或名称。

### SQL 与 Mapper

- `puid` 包含特殊字符时查询行为正确。
- `limit` 为零、负数、边界值和超大值时行为正确。
- 全部动态 SQL 参数都经过绑定或白名单校验。

### Redis 解析

- 每个 `CLIENT` 未实现命令都能返回可控结果。
- 单条不支持分析的命令不会破坏同批次其他命令。
- 语法错误、语法支持但语义不支持、完整支持三类结果可区分。

### 调度与恢复

- 远程审批服务超时。
- 数据库临时不可用。
- 线程池队列满。
- 任务执行进程重启。
- 重试达到上限。
- 多个 Console 实例同时调度同一工单。

### 数据库升级

- 新安装数据库执行 migration。
- 从旧版本升级到当前版本。
- 管理员账号为空或包含特殊字符。
- 已有账号、重复账号和历史字段为空的用户数据。
- migration 中途失败后的重试和恢复。

---

## 7. 本次审核范围与限制

本报告基于源码静态检查、调用链分析、MyBatis Mapper 检查和相关测试文件检索生成。

本次未完成以下运行时验证：

1. 未能读取 Git 工作树差异。当前仓库位于 WSL 路径，内置 Git 通过 Windows Git 访问时受到 `safe.directory` 和 UNC 路径限制。
2. 未运行 Gradle、前端构建或测试命令。执行环境的 Shell/PowerShell 沙箱启动失败，因此本报告不是完整的构建或集成测试结论。
3. 未连接真实 MySQL、Redis 或第三方审批服务，无法确认 migration、调度和多租户行为在运行环境中的最终表现。

因此，本报告确认的是源码层面已经发现的缺陷和高风险实现，不能替代完整的集成测试、安全测试和升级演练。

---

## 8. 总结

项目整体架构和功能范围较完整，但当前最需要关注的是多租户边界、动态 SQL、错误状态收敛和解析器未实现分支。

建议先完成 P0 项修复，并以多租户安全测试、Redis 命令回归测试、调度故障恢复测试和数据库升级演练作为后续验收标准。
