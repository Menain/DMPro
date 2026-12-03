# 全项目审查发现

> 关联台账：full-project-code-review.md；基线：32255e1c。仅记录已由代码执行链确认的问题；不代表审查完成。
> 第二轮复核（2026-12-02）新增项见 `second-pass-system-review-2026-12-02.md`（S-01~S-23），本文件不重复编号。

## F-01 [P1] 告警事件列表缺少用户范围过滤

- 入口：backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpAlertEventController.java:55-69。端点的 AuthStrategy.Ignore 仍要求登录，但对登录子账号不检查角色标签；处理器读取当前 uid 后却将 null 传给 listAlertEventLogs。
- 执行链：RdpAlertEventLogServiceImpl.listAlertEventLogs() 原样传递 uid；backend/clouddm-platform/cgdm-dao/src/main/resources/mybatis/mapper/DmMonAlertEventLogMapper.xml:58-61 仅在 uid 非 null 时追加过滤。因此此处会返回全表告警记录。
- 暴露字段：AlertEventLogVO 包含 content、errMsg、ip、时间、状态、媒体类型。告警可按接收人 uid 写入，故该接口可跨用户读取告警内容。
- 边界：需要有效登录；不是匿名访问。问题是普通已登录子账号可以读取不属于自己的 uid 行。
- 建议：依据产品语义按当前 uid 或主账号范围过滤；全局事件另设最小必要权限。新增跨主账号、同主账号子账号、uid 为空系统事件的授权测试。
- 本轮未修改源代码、未运行测试；应作为全项目审查期间待修复项。

## F-02 [P1] 慢 SQL 接口缺少数据源授权/租户过滤

- 入口：SlowSqlController 三个接口均为 AuthStrategy.Ignore（仅需登录，不检查子账号角色标签）；listInstances、listTopSqls、sqlAdvice 均未将当前 uid/puid 传入服务层。
- 执行链：SlowSqlServiceImpl.listInstances() 从全库配置 KV 取所有 Tencent instance mapping 并批量读取数据源，返回 dsId/name/host/region/cloudInstanceId；resolveCloudMapping(dsId) 仅按传入 ID 读映射，不校验数据源所属主账号或资源授权。
- 影响：任意已登录子账号可枚举其他账号的云实例标识；若获知/枚举 dsId，还可用平台级腾讯云凭据读取该实例慢 SQL（响应含 sqlText）及优化建议，构成跨租户数据泄露。
- 建议：统一先按当前 puid 校验 datasource 所属，再按当前用户的数据资源权限校验；列表仅返回用户可见数据源。增加跨租户 ID 猜测/列表枚举和无权限拒绝测试。
- 依据：SlowSqlController.java:35-52；SlowSqlServiceImpl.java:74-123、125-179、228-247；SlowSqlInstanceVO.java。
- 口径：cloud-integration.md 明确规定“所有已登录账号可访问”，故这里不把缺少角色标签视为 bug；确认项是缺少 tenant/puid 数据源边界。若产品的部署隔离保证单租户，跨租户影响不成立；需结合 SaaS/多租户部署确认风险。

## F-03 [P1 安全设计风险] 主会话 JWT 可被前端脚本读取

- 入口：DmHomeController.fillResponseJwtToken() 及 CallbackController 登录回调使用 `RdpWebUtils.newCookie(dm_jwt_token, ..., false, ...)`；`false` 被 `RdpWebUtils.newCookie()` 直接设置为 `HttpOnly=false`。
- 用途：frontend/src/services/socket.js 使用 js-cookie 读取同一 JWT 并建立 WebSocket。当前 WebSocket 没有使用独立、短时、限权的凭证，所以主会话 Cookie 被设计成脚本可读。
- 风险：一旦前端存在任意脚本执行/XSS，攻击者可读出可重放的主登录 JWT；JWT 有效期可配置且没有单点撤销/轮换证据。普通 HTTP API使用 cookie 自动携带，WebSocket 会话又通过 cookie 值鉴权。
- 分类：安全设计风险，不是确认的可远程利用 XSS；其成立前提是攻击者已能在同源脚本执行。需要评估用独立短时 WebSocket ticket 替代主 JWT 暴露，并核验 CSP、Cookie Secure/SameSite 和代理 TLS 配置。
- 依据：`DmHomeController.java:245-248`、`CallbackController.java:336`、`RdpWebUtils.java:183-188`、`frontend/src/services/socket.js:13,30-35`。

## F-04 [P2] 慢 SQL offset 未执行契约下界校验

- 契约：`.trellis/spec/backend/cloud-integration.md` 规定 `offset >= 0`。
- 执行：`SlowSqlServiceImpl.listTopSqls()` 将负 offset 原样传给 Tencent DBbrain 请求；`SlowSqlTopQueryFO` 无 Bean Validation，Controller 也未使用 `@Valid`。该输入可能导致上游错误或非预期分页行为，而不是稳定的本地契约错误。
- 建议：在服务边界拒绝负 offset；补充负数、null/default、边界分页的单测。本项是输入契约与错误处理缺陷，影响范围小于权限问题。
- 依据：`SlowSqlController.java:42-45`、`SlowSqlServiceImpl.java:125-160`、`SlowSqlTopQueryFO.java`。

## F-05 [P2 条件性配置缺陷] CSRF 校验开启后所有受保护请求均会失败

- 触发条件：配置 `clougence.rdp.console.csrf=true`（当前默认 false）。
- 执行链：`JwtManager.verifyCsrfToken()` 从未把 Cookie/header/request parameter 的值赋给 `csrfToken`；分支错误地覆盖了入参 `jwtToken`，随后却因 `csrfToken` 仍为空而固定返回 false。因此启用该配置后，所有进入 JWT 校验的登录请求都会被判为 CSRF 失败。
- 额外风险：失败日志拼接了 JWT token 本身，配置开启时会把 bearer 凭证写入日志。
- 建议：修复 token 变量与比较对象，定义正确的双提交/绑定策略，并测试 Cookie、header、缺失值、错误值和 CSRF 开关两种状态；日志不得输出任何 token。
- 依据：`JwtManager.java:216`、`313-331`；默认值见 `ConsoleConfig.java:73`。

## F-06 [P2] 查询会话创建失败会遗留执行会话行

- 执行链：`QueryServiceImpl.createSession()` 先插入 `dm_exec_session` 行，再调用 worker `createSession()` 和 `getStatus()`；catch 中仅调用 `dsService.handleException()` 后重新抛出，没有删除数据库行，也没有在“worker 已创建但后续 getStatus 失败”时关闭远端 session。
- 当前 `DmExecSessionMapper` 未提供过期/按 owner-worker 清理入口；查询代码中的删除仅出现在显式 close 或复用同 sessionId 的路径。因此连接中断、worker 创建失败/超时可能留下伪活跃 session 记录；远端成功而状态拉取失败时还可能遗留真实连接，后续 UI/恢复状态会误判。
- 建议：会话创建阶段使用补偿清理；远端创建结果不确定时按 sessionId 对账/关闭；增加插入后失败、远端成功后 getStatus 失败、重试幂等测试，并评估启动/worker 重连时的孤儿清理。
- 依据：`QueryServiceImpl.java:144-192`、`DmExecSessionMapper.xml`。

## F-07 [P2 安全信息暴露] Open API 查询异常响应返回完整堆栈

- 执行链：`QueryApi.syncQuery()` 在任意异常分支将 root cause 的完整 stack trace 序列化并直接放进 API 响应错误文本。Open API 调用方可获得内部类名、实现路径/调用链及异常细节；数据库/驱动异常信息还可能携带主机、schema 或查询上下文。
- 建议：响应只返回稳定错误码与 requestId/errorKey；完整异常仅进入受控服务端日志，并对异常消息做敏感值清理；测试断言外部响应不含 stack trace。
- 依据：`QueryApi.java:118-132`。

## F-08 [P2 条件性资源泄漏] 查询/转换中断会使 Pending 结果文件永久避开容量回收

- 结果文件创建时状态为 `Pending`；正常结果接收完成后由 `FinishReceive` 更新为 `Ready`，取消时更新为 `Failed`；导出任务的终态依赖 worker 通知。
- 清理器仅将过容量的 `Ready`/`Failed` 文件列为删除候选。worker/连接在生成文件后、终态消息送达前崩溃或断连，文件可能实际存在但 DB 状态一直 `Pending`；worker 恢复后该文件仍被跳过，容量控制不能回收，反复故障时可持续占用磁盘。只有“文件已不存在”的 stale Pending 行会被清理。
- 建议：为 Pending 建立可恢复/超时终态（核对 worker 任务是否仍活跃后再清除），并测 worker 断连、状态通知丢失、回连后的 DB 状态/物理文件对账。
- 依据：`ConsoleQueryService.java:792-803,881-888`、`RemoteFileServiceImpl.java:147-199`、`NotifyRServiceProvider.java:38-62`。当前未找到 RemoteFileService 专项测试。

## F-09 [P2 生命周期缺陷] 结果缓存清理线程在服务停止时不关闭

- `RemoteFileServiceImpl.init()` 创建单线程 `ScheduledThreadPoolExecutor` 并每分钟调度清理；对应 `stop()` 为空，关闭应用上下文时不会取消任务或 shutdown executor。
- 线程虽为 daemon，仍会在模块热重载/上下文销毁后继续持有服务实例并尝试访问 DAO/RSocket 依赖，可能形成线程/classloader 泄漏以及关闭过程中的后台异常。
- 建议：停止调度并等待/取消正在运行的任务；增加初始化-停止-重复初始化生命周期测试。
- 依据：`RemoteFileServiceImpl.java:71-83`。

## F-10 [P1] 查询入口可绕过数据源级权限执行无对象 SQL

> 后续独立入口见 F-514：WebSocket 的 TxStatus/SwitchCtx 可不提交 SQL 文本而直接创建手工事务会话；F-10 仍专指 RequestQuery 的 relation-free SQL 缺数据源级授权，不混算非 SQL 建连。

- 执行链：QueryApi.syncQuery() 接受调用方提交的 levels，转换为固定自动提交的 WsQueryFO；DsQueryEditorServiceImpl.createSession 此时仅生成 sessionId，不立即连接。WebSocket 查询也由请求中的 levels 进入 ConsoleQueryService.createQueryCtx()。DmDsConfigServiceImpl.parseLevels() 仅按 dsId 读取数据源并校验生命周期，不检查 puid/uid 是否有权使用该数据源；会话在分析与现有门禁后、准备执行时创建。
- 查询执行的数据资源校验在 specialCheck() 调用 checkQueryRelationAuth()，但该方法只遍历解析出的 relations；relations/request 为空时直接返回通过。SELECT 1、SELECT CURRENT_USER 等无对象引用语句没有 data-source-level fallback check。故仅拥有查询控制台/Open API 角色、但没有该数据源资源授权的账号，可指定 dsId 尝试执行这类 SQL；是否返回结果仍取决于目标 Worker、驱动、数据库凭据及其他规则。当前 QueryApi.syncQuery 经 DmConvertUtils.convertToWsQueryFO 固定 rdbAutoCommit=true，不能把它描述为请求可选择非自动提交并在预检前创建持久事务会话。
- 影响：越过数据源资源授权边界，至少能探测/占用未授权连接；对允许无表 SQL 的数据库账号，可能读取会话/服务器信息或调用不依赖显式表关系的函数。不是所有表查询都能绕过：有 relations 的语句仍会进行对象级授权。
- 建议：在任何连接/会话创建前强制校验数据源 owner 和最小数据源权限；对象级权限作为其后的细粒度校验。增加 WebSocket 与 Open API 的未授权 dsId + SELECT 1、自动提交与 WebSocket 手工事务矩阵，确认拒绝请求不会创建 worker 会话。当前 Open API syncQuery 不提供手工事务模式，不能用该入口测试不存在的模式。
- 依据：`QueryApi.java:88-105`、`ConsoleQueryService.java:912-940,653-654`、`DmDsConfigServiceImpl.java:290-317`、`DmAuthServiceForBizImpl.java:120-147,288-325`。当前未找到覆盖 relation-free query 数据源权限的测试。

## F-11 [P2 条件性会话撤销风险] 改密/管理员重置不会使既有 JWT 失效

- 密码更新 SQL 只更新 `password` 与 `last_date_update_pwd`，不轮换用户 `access_key`；JWT 校验只比较 token 中的 access key 与当前用户记录，并不检查密码更新时间或 token version。
- 用户自行改密时，接口只清除当前浏览器 Cookie；其他设备/被窃取的 JWT 仍可继续使用到过期。管理员重置子账号密码也没有清理被重置账号的其他活跃会话。
- 分类：是否属于缺陷取决于安全策略是否要求改密/重置后全端下线；如果有该要求，当前实现不满足。建议提供用户级 token-version/revocation 或轮换 access key，并覆盖自助改密、管理员重置、现存 JWT 的预期行为。
- 依据：`DmAuthUserMapper.xml` 的 `updatePasswdById`、`RdpUserServiceImpl.java:543-605`、`RdpUserController.java:294-333`、`JwtManager.java:238-246`。

## F-12 [P2] 查询任务执行器拒绝提交后会话队列永久卡在执行中

- 触发条件：worker 对应数据源执行器的线程和有界队列都已满，`ThreadPoolExecutor.AbortPolicy` 拒绝新的任务。执行器确实使用有界 `LinkedBlockingQueue` 与 `AbortPolicy`，过载时该条件可发生。
- 执行链：`SessionAgent.submitQueries()` 先把 batch 加入 `activeQueue` 并设置 `statusMap.executing=true`，再将 `running` 从 false 改为 true 并调用 `asyncExecQuery()`；拒绝异常被 catch 后仅返回失败，没有从队列移除 batch、恢复 running=false 或 executing=false。后续提交看到 running 仍为 true，不会再调度 worker，队列持续滞留，状态也保持执行中，需要显式关闭或其他外部恢复。
- 影响：高负载瞬间执行器拒绝时，查询调用虽收到失败，之后该会话提交的查询仍无法启动；会话占用和 UI 状态持续，batch 队列/结果审计终态不完整。后续复核 `tryIdle():140-149` 要求 executing=false，因此纠正早先“可能由 idle 回收”的表述：本路径不能依赖正常 idle 超时自动恢复。
- 建议：使入队与调度具备失败补偿（恢复 running/status 并保证后续提交可重新调度，或明确将该 batch 终结）；并测试队列满拒绝、拒绝后立即重提、关闭时拒绝等边界，断言队列、状态和审计终态一致。
- 依据：`SessionAgent.java:193-231`；`ExecutesManager.java:40-53`。

## F-13 [P2 条件性并发/日志串扰] 脱敏与规则检查共享全局非线程安全日志列表

- 触发条件：规则脚本调用内置 `print`，且同一 worker 存在并发规则检查/并行结果行处理。
- 执行链：`FuncLoggerUtils.outputLog` 是静态 `ArrayList`；`print()` 对其追加。脱敏 `SecValueProcessServiceProvider.processRow()` 会对每个值运行 checker；其调用链在结果页与 XLSX/SQL 导出中使用 `parallelStream()`，不同线程可同时追加。每次 `SecSensitiveChecker.doChecker()` 又在 finally 对同一个全局列表 `clear()`，并在返回时复制列表。并发时可能丢失/串行错乱日志、复制时抛 `ConcurrentModificationException`，或把另一个检查的 `print` 输出混进当前 `SecResult.logger`；规则 `print` 若输出字段值，则可能跨并行行/请求暴露该文本。
- 影响范围：主要影响规则调试日志与检查结果稳定性；本轮没有证据表明该列表直接改变脱敏算法输出，故不把它描述成已确认的明文数据返回旁路。
- 建议：把日志收集器限制在单次 checker 调用上下文（例如显式上下文/线程隔离），避免静态共享并发写/清空；对并行脱敏、两个并发 checker、含敏感内容的 `print` 做压力和隔离测试。
- 依据：`FuncLoggerUtils.java:25-30`、`SecSensitiveChecker.java:57-76`、`SecValueProcessServiceProvider.java:90-145`、`ResultSetRServiceProvider.java:323-349`、`MsExcelFileFormatConvert.java:200-229`、`SqlFileFormatConvert.java` 的批量 `parallelStream` 脱敏路径。

## F-14 [P3] 结果分页/长字段读取参数缺少非负校验

- 入口：`QueryEditorController.fetchResultPage()` 与 `fetchResultData()` 的 FO 均无 Bean Validation 约束；Controller 仅对 pageSize/fetchSize 做上界 `Math.min`，未拒绝负数。`@Valid` 因 DTO 无约束不起作用。
- 执行结果：负 `offsetRow` 传入 `ResultFileReader.nextRow(long)` 后循环零次，因此从首行读；负 pageSize 在分页循环读取第一行后即满足 `readRows >= pageSize`，会返回一行而非稳定拒绝；负行/列号也可能从文件头开始读，负字符 offset 在字符串读取处被当作零跳过。结果可能与调用方分页/单元格定位意图不一致。
- 影响：主要是接口契约与边界行为不正确；结果文件仍先经过 `checkResultFile()` 所有权校验，本项不构成跨用户读取旁路。
- 建议：对行/列/字符偏移和分页大小设定明确的非负/正数约束，再做合理上界与溢出检查；覆盖负数、零、上界、超过上界和超大 long 值。
- 依据：`FetchResultPageFO.java`、`FetchResultDataFO.java`、`QueryEditorController.java:386-416`、`ResultFileReader.java:108-121,186-198,244-262`。

## F-15 [P2 生命周期缺陷] 结果文件转换线程池没有停止逻辑

- 执行链：`ResultSetRServiceProvider.init()` 创建 2-20 线程、有界队列为 200 的 `ThreadPoolExecutor` 执行文件转换；对应 `stop()` 为空。服务/插件上下文停止时不会 shutdown executor，也不会处理尚未开始的转换任务或完成通知。
- 影响：daemon 线程不会单独阻止 JVM 退出，但在模块热重载、Spring 上下文关闭/重建期间，线程池可继续持有 provider 与类加载器、继续读写文件并调用 notify 服务；可能产生线程/classloader 泄漏、旧任务与新上下文并行及导出终态缺失。
- 建议：定义停止策略（拒绝新任务、等待/取消运行任务、对未执行项发失败终态），确保线程池可在重复初始化/停止周期中正确释放；测试正常完成、排队任务及关闭竞争。
- 依据：`ResultSetRServiceProvider.java:67-91`。

## F-16 [P1] 自动执行日志接口未校验工单/任务所属租户

- 入口：`ApprovalController.queryExecLog()` 仅要求 `RDP_WORKER_ORDER_READ`，虽接收 `HttpServletRequest`，但没有读取当前 `puid/uid`；调用的 `ApprovalControlService.queryExecLog(fo)` 也不接收身份参数。
- 执行链：服务按客户端给的 `jobId` 直接调用 `autoJobMapper.selectById()`；JOB 日志再按其 `bizId` 查询。TASK 分支则独立按客户端给的 `taskId` 查询任务并按其 `bizId` 取日志，既没有校验该 task 属于传入 job，也没有任何 owner/puid 对照。Mapper 的查询键均是 ID/bizId，不包含 owner 条件。
- 影响：具有工单读取角色的登录账号只要得到/枚举其他租户的 jobId 或 taskId，即可读取执行日志内容；日志内容由自动执行过程写入，可能含 SQL 执行结果/数据库错误及环境信息。TASK 分支还允许把 jobId 与另一个任务的 taskId 拼接，跨 job 取日志。
- 建议：把当前 puid/uid 传入服务，先通过带 owner 过滤的工单查询验证可见性，再验证 taskId 属于已验证 job；拒绝不存在/跨租户/错配 ID。补充跨主账号、同主账号无权用户、job-task 错配的 API 授权测试。
- 依据：`ApprovalController.java:380-384`、`ApprovalControlServiceImpl.java:1908-1934`、`DmQueryExecLogFO.java`、`DmExecAutoJobMapper.xml`、`DmExecAutoTaskMapper.xml`、`DmMonBizLogMapper.xml`。本轮未运行动态利用测试。

## F-17 [P2 生命周期缺陷] 自动执行扫描器与分发线程池停止时不释放

- 执行链：`AutoExecScheduleService.init()` 创建固定线程池、scheduled executor，并启动 `scanPendingJob` / `updateOverOutJob` 定时任务；`stop()` 为空。即使统一生命周期在上下文关闭时调用 stop，调度仍不会取消、线程池也不会 shutdown。
- 影响：控制台应用上下文关闭/重建或模块重载时，旧扫描任务可继续查询 DAO、提交 `dispatchJob`，与新实例并发；executor/thread 持有旧 Spring bean 与 classloader，产生资源泄漏和重复外部副作用风险。常规 JVM 退出时线程是 daemon，问题主要出现在可重载/测试上下文/优雅关闭路径，不等同于必然阻止进程退出。
- 并发保护现状：job 扫描的多节点重复发现由 `claimJobForPackaging` 的 `INIT → PACKAGING` 条件更新和后续行锁保护；因此本项不指称多节点扫描必然重复派发。缺口是进程生命周期关闭不完整。
- 建议：停止定时任务、拒绝新 dispatch 并优雅关闭/等待工作线程；覆盖初始化-停止-再次初始化、排队任务期间关闭以及多实例竞争场景。
- 依据：`AutoExecScheduleService.java:58-78,90-120`、`DmExecAutoJobMapper.xml` 的 `claimJobForPackaging`。
- 后续补充通用 AsyncTask 调度：`AsyncTaskServiceImpl.java:69-91,129-175` 创建 dispatcher 和 ScheduleExecutor，stop 同样为空，既不结束轮询也不关闭执行器。该框架承载分批 DML 等任务，不能仅修 AutoExecScheduleService 就认为所有执行框架已支持优雅停止。单独新增实例可能与旧上下文并存，具体副作用仍受任务状态 CAS 和 handler 自身约束；未运行上下文重载。

## F-18 [P1 条件性并发状态竞争] 并发审批决定可覆盖彼此的终态/执行状态

- 触发条件：同一工单的两名有效审批人几乎同时提交相反决定（例如一个通过、一个拒绝），或用户端重复并发提交审批请求。
- 执行链：`ApprovalFlowServiceImpl.approvalTicket()` 在事务中以普通 `queryById()` 读取工单并检查 `WAIT_APPROVAL`，再查审批人列表；没有对 ticket/process/person 做 `FOR UPDATE` 或版本/CAS 更新。批准分支调用 handler 将状态设为 `WAIT_CONFIRM`/`WAIT_EXEC`，拒绝分支调用终态更新；最终 `DmApprovalMapper.updateStatusByEnum` 仅按 `id` 更新，不包含期望旧状态条件。审批人列表是在处理结束时才删除，两个并发事务可在删除提交前都通过校验。
- 影响：两个事务可能都执行各自决定的副作用，随后由最后提交者无条件覆盖 ticket 状态。例如拒绝事务已把工单置为 `REJECTED`，批准事务仍可能将其改回 `WAIT_CONFIRM`/`WAIT_EXEC`，使后续确认/执行链与审批决定不一致；生产变更审批下属于高风险状态完整性问题。此为代码证明的竞争窗口，本轮未用数据库并发测试复现。
- 建议：对审批动作串行化（ticket 行锁/明确的审批版本）并以旧状态为条件做唯一状态转移；只有成功赢得转移的事务执行 handler 副作用。增加并发 approve-vs-reject、双 approve、approve-vs-cancel 的真实事务测试，断言唯一决定与唯一副作用。
- 依据：`ApprovalFlowServiceImpl.java:167-232`、`DmApprovalMapper.xml:103-117`、各 `ApprovalHandler.approvalApproved()` 状态更新。本轮未运行并发测试。

## F-19 [P2 生命周期缺陷] 审批轮询 dispatcher 启动后没有停止/线程池回收

- 执行链：`ApprovalStarter.init()` 启动后台初始化线程，之后调用 `ApprovalTaskScheduler.start()`；该方法创建固定线程池并启动无限 `while (true)` 的 daemon dispatcher。`ApprovalStarter.stop()` 为空，`ApprovalTaskScheduler` 没有 stop/shutdown 实现，也没有保存中断/关闭状态。循环的异常捕获还会继续运行，不会因上下文关闭自动退出。
- 影响：控制台 Spring 上下文重建/热重载后，旧 dispatcher 仍可持续访问旧 DAO/bean 并提交审批任务；旧 executor 和 classloader 被线程引用，可能泄漏并产生重复审批 Provider 调用。普通进程退出路径 daemon 不会单独阻止 JVM 退出，问题集中在可重载上下文和生命周期测试。
- 建议：提供明确停止信号，中断并 join dispatcher，关闭 worker executor，阻止停止后继续提交；初始化失败/重复 start 也需定义安全行为。测试上下文 close 后无残留线程/Provider 调用。
- 依据：`ApprovalStarter.java:54-77`、`ApprovalTaskScheduler.java:80-104,237-241`。

## F-20 [P1] CICD 只读接口返回可直接调用的触发凭证与 webhook 密码

- 入口：`DmChangeFlowController.flowGitOpsList()` 只要求 `DM_CICD_FLOW_READ`，按当前主账号过滤 flow 后将 `DmChangeFlowDO` 转换为 `ChangeFlowGitOpsVO`。
- 返回内容：`DmConvertUtils.convertToChangeFlowGitOpsVO()` 将 `scmBindWebhookPwd` 写入 `webHookPwd`、将 `triggerToken` 写入 `triggerToken`，并由 `generateCicdTriggerUrl()` 把 trigger token 拼入可直接访问的 URL。另一个 flow 详情转换也直接返回 triggerToken/URL。
- 影响：具有只读 flow 权限、但不具有 flow 管理权限的成员可获取共享密钥；启用 trigger 时可直接调用匿名 `/cicd/webhook/trigger` 发起变更建议，且 webhook 密码可能用于伪造 SCM webhook。即使当前 trigger 被关闭，凭证明文仍超出只读权限的必要数据范围。此结论以 `DM_CICD_FLOW_READ` 和 `DM_CICD_FLOW_MANAGE` 是可分别授予的权限为前提（角色常量与路由使用明确区分）。
- 建议：只读 VO 不返回 secret/token 原文；凭证仅在管理授权下单独获取或只返回配置状态/掩码，且生成的触发 URL 仅对 manage 权限返回。增加 read-only vs manage API 权限测试，确保只读响应 JSON 不含 hook password、signing token、trigger token 或含 token 的 URL。
- 依据：`DmChangeFlowController.java:278-311`、`DmConvertUtils.java:1911-1975,2048-2062`、`DmChangeFlowWebhookController.java:190-217`。

## F-21 [P1 条件性安全风险] CICD 完成回调允许向任意 HTTP(S) URL 发起服务端请求

- 入口：具有 `DM_CICD_FLOW_MANAGE` 权限的用户可用 `configGitOpsCallback()` 配置 URL；校验仅判断字符串以 `http://` 或 `https://` 开头，未限制 host、解析后的 IP、端口、redirect 或内网/loopback/link-local 地址。
- 执行链：变更完成时 `ChangeActionForFinish.doAction()` 对启用的 callback 调用 `CallUtils.get/post()`；`CallUtils` 使用默认 OkHttp redirect 行为，直接请求所存 URL。故 callback URL 可指向平台内网/本机服务，或经重定向到内部地址。
- 风险边界：需 flow 管理权限，且影响取决于控制台主机的网络可达性；本轮未请求任何外部/内部服务。回调没有把响应体返回给配置者，但盲 SSRF 仍可触发内部 HTTP endpoint 的副作用/探测，并可能跟随重定向。
- 建议：仅允许明确配置的可信回调域名/目的地址；每次解析并在连接层阻断私有、loopback、link-local、metadata 地址，禁用/重新校验重定向，并限制协议/端口/响应大小/超时；为 SSRF 过滤做 DNS rebinding 与重定向测试。
- 依据：`DmChangeFlowServiceImpl.java:1146-1171`、`ChangeActionForFinish.java:75-110`、`CallUtils.java:47-70`。

## F-22 [P2 资源释放缺陷] CICD 完成回调未关闭 OkHttp Response

- 执行链：`CallUtils.get/post()` 返回 `okhttp3.Response`；`ChangeActionForFinish.doCallBack()` 只调用 `res.isSuccessful()`、`res.code()`、`res.message()`，没有 try-with-resources/`close()`，也没有在 `CallUtils` 内消费/关闭 response body。
- 影响：回调响应体/底层连接未按 OkHttp 生命周期显式释放；多次变更回调可能占用连接池资源，具体泄漏表现受 OkHttp 版本/GC 影响。回调对端可返回大响应体，本路径也没有显式读取上限。
- 建议：在调用侧使用 try-with-resources 关闭 Response，或改成只返回必要元数据的封装并在工具层保证关闭；限定响应体读取/丢弃策略，覆盖成功、非 2xx、连接中断的重复回调资源测试。
- 依据：`CallUtils.java:58-70`、`ChangeActionForFinish.java:98-122`。

## F-23 [P1 条件性升级完整性风险] override 唯一索引冲突被迁移器忽略并记为成功

- 触发条件：升级前 `dm_gov_route_override` 或 `dm_gov_schema_gate_override` 存在重复的 active key（包括过期但尚未被请求路径收敛为 EXPIRED 的 active 行）。
- 执行链：`V202610130004__override_active_unique` 先创建生成列，再添加两张表的唯一索引；MySQL 1062 duplicate-key 在 `AbstractUpgradeJavaMigration.safeExecute()` 的全局忽略码列表内。Flyway Java migration 因而继续执行并可将整个版本记为 SUCCESS，但对应 UNIQUE 可能没有创建。此后服务层 check-then-insert 存在并发窗口，原本由数据库唯一约束保护的“最多一个活动授权”不再有最终并发保障。
- 证据与边界：迁移源码注释已明确记录该情形、需要的 duplicate census 以及清理并重放/手工补索引步骤；因此这是已知的条件性部署风险，不是说每个数据库升级都失败。当前未连接数据库，未确认实际生产数据是否重复或索引是否存在。
- 建议：升级前必须执行脚本注释中的全量 census 并阻止带重复数据的迁移；升级后独立校验 `information_schema.statistics` 确认两个唯一索引存在，不能只看 Flyway SUCCESS。对重复数据清理和补索引流程做演练，并考虑让关键唯一索引创建失败时使迁移失败而非被全局忽略。
- 依据：`AbstractUpgradeJavaMigration.java:27-51`、`V202610130004__override_active_unique.java`、`GovRouteOverrideServiceImpl.java:104-128`、`SchemaGateOverrideServiceImpl.java` 的唯一冲突处理。

## F-24 [P2 条件性授权竞态] 治理 override 消费 CAS 未在原子更新中复核过期时间

- 触发条件：服务已 SELECT 出未过期 override 后，线程/DB 锁等待使其在 CAS UPDATE 执行时已超过 `expire_at`。
- 执行链：route/schema gate mapper 的 `findConsumable*` 先过滤 `expire_at > now`；随后 `consumeCas` 只校验 route `status='PENDING'` 或 gate `consumed=0 AND revoked=0`，不包含 `expire_at > consumeTime`。两者之间没有锁定候选行的查询保证。若延迟跨越过期点，CAS 仍会成功，调用方将该已过期授权应用于当前发布 gate/route。
- 影响：授权过期语义在竞争/长等待下不是原子保证；需要精确到请求已开始还是授权消费时有效的产品规则确认，但当前实现明显以“消费时有效”为意图（service 的过期筛选和单次 CAS 设计）。现有 service 单测 mock 掉 mapper，只验证调用时传入了 fresh `now` 和消费状态变更；不能证明 SQL CAS 重新校验过期时间。本轮未做真实库并发复现。
- 建议：把 expiry 条件加入 CAS（与一次 `now` 参数比较），并根据策略将 DB 端时间或调用端统一时间作为唯一判定源；做“候选未过期、CAS 前过期”的 mapper 集成测试，断言更新 0 且发布仍 fail-closed。
- 依据：`DmGovRouteOverrideMapper.xml` 的 `findConsumable/consumeCas`、`DmGovSchemaGateOverrideMapper.xml` 的两种 `findConsumable` 与 `consumeCas`、`GovRouteOverrideServiceImpl.java:138-148`、`SchemaGateOverrideServiceImpl.java` 的 `findAndConsume()`。

## F-25 [P1 跨租户授权边界缺失] 权限组可将主账号资源授权扩展给任意租户的用户

- 入口：权限组管理接口要求 `RDP_PERM_GROUP_MANAGE`，服务确认权限组属于当前主账号，并确认目标数据源属于当前主账号；但 `PermGroupServiceImpl.addMembers()` 对成员 UID 仅调用全局 `queryByUid()` 并检查非空，没有校验该用户是当前主账号创建的子账号。
- 执行结果：成员记录写入指定 `groupId`，权限组展开逻辑随后以该外部 UID 为 `dm_auth_res.owner_uid` 插入数据源授权，并创建 grant ledger。`queryByUid` SQL 只按全局 UID 查询；用户 DO 的归属通过 `parentId` 表示，而服务没有对照当前 primary 用户 ID/子账号列表。因而一个有权限管理能力的主账号可以把本租户数据源的授权写入另一租户账号。
- 影响：确认存在跨租户授权写入。该授权是否可进一步建立连接并读取数据，还取决于后续数据源归属校验和连接执行链；因此不把“必然读到另一租户数据”作为静态审查结论。即便后续阻断连接，此处仍产生越权授权状态、错误权限展示及潜在后续路径绕过风险。
- 建议：新增成员时批量校验每个用户的主账号归属（`parentId == 当前 primary user id`，或复用严格按主账号过滤的子账号查询）；校验必须在任何 member/auth_res 写入前完成。补充跨租户 UID、同租户子账号、主账号自身、禁用账号和混合 UID 请求测试，并确认事务失败后无部分 member/grant/auth_res。
- 依据：`PermGroupServiceImpl.java` 的 `addMembers()`、`buildAuthResDO()`；`DmAuthUserMapper.xml` 的 `queryByUid` 与 `querySubByPrimaryId`；`DmAuthUserDO.java` 的 `parentId`；现有 `PermGroupServiceImplTest.addMembers_*` 只覆盖用户存在/不存在和扩权展开，未覆盖 owner 归属。本轮未运行动态测试。

## F-26 [P2 功能过滤失效] 按用户名查询审计日志实际返回整个租户的日志

- 入口：`RdpOpAuditController.queryByUserName()` 收到非空用户名，并构造当前主账号及子账号 UID 列表；但该 UID 列表没有传给服务。`RdpOpAuditServiceImpl.findAuditByUserName()` 虽校验 `userName` 非空，却不使用该值，实际调用的 `queryByUidsJoinUrlAuth()` 只按 `owner_uid = puid` 及日期/等级/类型等过滤。
- 影响：按用户名的审计筛选接口忽略用户名条件，返回该租户下匹配其他过滤条件的整页审计日志。不会越过 `owner_uid` 租户边界，但造成结果不符合用户筛选意图，并可能把无关员工的操作细节展示给查询人。
- 建议：将用户名解析为当前租户内 UID 集合并以 UID 条件查询，或在 mapper 中按规范化用户名/UID 实现明确的筛选；对已存在/不存在用户名、大小写/重名、跨租户同名和普通租户隔离做 API+SQL 映射测试。
- 依据：`RdpOpAuditController.java:85-99`、`RdpOpAuditServiceImpl.java:201-214`、`DmMonOpAuditMapper.xml` 的 `queryByUidsJoinUrlAuth`（无 username/uid 条件）。本轮未运行接口测试。

## F-27 [P2 条件性资源泄漏/拒绝服务] 诊断操作超时后 worker 可无界存活且不释放会话

- 触发条件：调用 `SessionManageServiceImpl` 的 operation-level timeout 路径时，诊断 SQL 已提交且 worker 仍报告 `isExecuting=true`；远端执行未自然结束。该路径用于会话列表和 kill 的诊断调用。
- 执行链：`OpsDiagnosticExecutor` 用 `Executors.newCachedThreadPool()` 执行整段操作；超时仅调用 `Future.cancel(true)` 并向请求方抛出 `DiagTimeoutException`。被取消任务内部的 `QueryServiceImpl.syncExecuteQuery()` 在 `isExecuting()` 为 true 时持续轮询，调用 `ThreadUtils.sleep(500)`；实际匹配 sleep(Number) 重载，中断时返回 false，但调用方忽略返回值，循环也不检查中断，所以不能由此退出。session 的释放位于 `runBody()` 的 `finally`，而 operation-level 模式的 `runBody()` 正在被取消的工作线程里执行，只有循环/任务真正退出才释放。重复慢/卡住的 worker 操作可能留下轮询线程和远端 session；cached pool 没有最大线程数，后续请求可继续创建线程。
- 测试缺口：`OpsDiagnosticExecutorTest` 对超时用可中断 `Thread.sleep()` 模拟阻塞，create-session 超时测试明确验证“不关闭”；per-statement 超时因包装层不同会在调用线程 finally 关闭。没有覆盖 operation-level 查询进入持续 `isExecuting=true`、忽略中断、请求超时后线程仍活跃/资源释放或并发超时资源上限。
- 建议：使同步执行轮询支持中断/绝对 deadline，并在超时时通过有界执行器/显式 worker 取消或关闭远端查询与 session；关闭失败需有可观测的最终清理机制。补充忽略中断、远端仍执行、多次并发超时和容器关闭测试，断言线程数量有界、session 终结且超时后无继续轮询。
- 依据：`OpsDiagnosticExecutor.java:75-79,112-118,157-171`、`DiagSession.java:56-62`、`QueryServiceImpl.java:326-329`、`ThreadUtils.java:48-58`、`SessionManageServiceImpl.java:250-255`、`OpsDiagnosticExecutorTest.java:246-285`。未运行动态测试。
- 后续扩展：`SqlRowEstimator.java:88-104,259-297` 同样使用 cached pool→syncExecuteQuery，5 秒超时仅 cancel(true)，rollback/close 位于被取消任务的 finally；worker 一直报告 executing 时，单条预检返回未知但查询线程与会话未释放，连续多条/多次预检可累积资源。已有 @PreDestroy.shutdownNow 不保证忽略中断任务退出；也不能将正常 DB Statement 超时说成不存在，只是它不同于 5 秒操作 deadline。补充验收超时后线程/远端会话实际收敛、连续超时容量上限、停机及 JDBC/worker 永久阻塞。修正上文 sleep 重载定位为 `ThreadUtils.java:63-73`；根因结论不变，未新建重复编号。

## F-28 [P2 功能缺陷] worker 告警开关调用了未映射的 MyBatis statement

- 入口：`AlertConfigController.onOffWorkerAlert()` 调用 `AlertConfigServiceImpl.onOffWorkerAlert()`，后者直接调用 `DmMonAlertConfigDetailMapper.updateSwitchByWorker(...)`。
- 执行结果：该 mapper 是自定义接口方法，没有 MyBatis 注解；对应的 `DmMonAlertConfigDetailMapper.xml` 中不存在 `updateSwitchByWorker` statement（仅存在 `updateByIdAndUid`、`updateByWorkerId` 等）。该方法无法通过 MyBatis statement ID 绑定，调用会抛出 `BindingException: Invalid bound statement`，worker 告警开关更新失败。
- 测试缺口：仓库测试中未发现 `onOffWorkerAlert` 或 `updateSwitchByWorker` 覆盖。
- 建议：补齐与接口参数契约一致的 XML statement（并落实 `uid` 与 `workerId` 所有权/目标范围约束），或将调用改为已映射且语义等价的更新方式；增加 mapper statement 绑定及 SQL 参数/影响行数验证。
- 依据：`AlertConfigServiceImpl.java:54-56`、`DmMonAlertConfigDetailMapper.java:41`、`DmMonAlertConfigDetailMapper.xml` 全文件（无对应 statement）。本轮未运行 MyBatis 集成测试。

## F-29 [P2 并发缺陷] 数据源连接计数 map 清理与并发获取竞争，可突破连接上限

- 触发条件：某数据源最后一个被跟踪连接关闭，同时另一线程已经读取旧计数器/上限并正申请新连接。
- 执行链：获取路径在 `synchronized(this)` 内递增计数；关闭回调 `doClose()` 不使用同一把锁，先递减并在观察到 `counter <= 0` 后分别从两个 map 无条件 remove。存在如下交错：close 将计数减至 0 并判断完成 → 新请求已取到旧 counter，进入同步块并递增至 1 → close 仍按先前判断删除 map 项。活跃连接随后不再由 map 中计数器代表；后续请求初始化新的计数器，可再次使用完整上限。旧连接之后关闭还会无条件删除新一代 map 项，进一步造成多代计数器失联。
- 影响：在并发建连/关闭边界，`online/exportMaxConnections` 不再是可靠上限，可能对同一 datasource 放行超过配置数的并发 JDBC 连接，增加 DB 连接耗尽风险。
- 测试缺口：当前仓库没有 `cgdm-sidecar` 的 `src/test`，未找到 `AbstractDsResourceManager` 连接计数相关测试；没有覆盖 close-to-zero 与 acquire 交错、旧回调误删新计数器。
- 建议：使计数增减与零值回收对每个 datasource 原子化（按同一锁/compute 原子操作，并以 counter 身份条件移除）；设计可控制交错的并发测试，断言任意时刻活跃资源数不超过上限且新旧计数器不会互相删除。
- 依据：`AbstractDsResourceManager.java` 的 `requestResource()` 计数更新和 `doClose()`；本轮静态推演并未运行并发复现。

## F-30 [P2 条件性资源计数泄漏] 数据源插件缺失时在回滚连接计数前抛错

- 触发条件：`requestResource()` 已递增 datasource 计数后，`PluginManager.findDsPlugin(dsConfig.getDataSourceType())` 返回 null。插件加载单个插件失败会被 `PluginLoadHelper.activatePlugin()` 捕获并继续，整体仍会 `markReady()`，因此运行期间存在某类型 plugin metadata 缺失的可达状态。
- 执行链：资源计数在查找 `DsPluginInfo` 之前递增；pluginInfo 的 null 检查与 `UnsupportedOperationException` 位于后续 `try { ... } catch { counter.decrementAndGet(); }` 之外，异常路径不会回减，也没有建立 `DsObject` close listener。重复请求会持续占用逻辑额度，达到配置上限后即使没有真实 JDBC 连接也会拒绝后续请求。
- 影响：该数据源类型插件缺失/加载失败时，连接服务报错之外，还可能把 datasource 的计数槽泄漏至上限；有资源请求 limit 时表现为后续错误转成“usage reached”并持续不可用。
- 建议：把插件可用性校验移到计数预留之前，或确保计数预留后的所有异常路径统一回滚；测试插件缺失、driverFactory 创建失败、JDBC factory 失败三类路径的计数恢复，并核对 startup readiness 对缺失的必需插件给出可见状态。
- 依据：`AbstractDsResourceManager.java` 的计数递增、pluginInfo null 分支与 catch 边界；`PluginLoadHelper.java` 的 `activatePlugin()` 捕获插件加载异常并继续、`loadPlugins()` 随后置 ready。本轮未运行服务测试。

## F-31 [P2 事务状态/审计不一致] JDBC commit/rollback 异常被吞后仍发出成功终态通知

- 触发条件：数据库连接在提交或回滚时返回 `SQLException`/其他异常（例如连接中断、服务器拒绝/结果不确定）。
- 执行链：`DefaultRdbSession.commit()` 和 `rollback()` 捕获所有 `Exception` 后只记录日志、不向调用方传播；失败时也不会把 `rdbHasUnCommitted` 置为 false。随后 `SessionAgent.commit()/rollback()` 无法区分 JDBC 成败，仍分别调用 `notifyService.confirmSession()` / `rollbackSession()`。console 的 commit/rollback API 因 provider 未收到异常而正常返回，WebSocket 也已先写出“commit/rollback”提示及最终 Done；sidecar 的异步 SQL 审计通知因此可能把失败/结果不确定的事务标为已提交或已回滚。
- 影响：用户收到成功反馈但数据库未确认该事务终态；操作审计/SQL 执行通知可能与实际数据库状态相反。commit 结果不确定时还可能诱发误重试，造成重复业务操作。连接健康状态及之后的 session 处理也因异常被吞而无法按失败路径决策。
- 建议：事务控制失败必须向 RPC/API 传播并明确状态为失败或结果未知；只有 JDBC 操作成功后再发送终态通知。结果不确定时保留可核对的单独状态，不伪报提交/回滚成功。测试 commit/rollback 异常、通知不应发送、状态刷新及 RPC 错误传播。
- 依据：`DefaultRdbSession.java` 的 `commit()/rollback()`；`SessionAgent.java:396-413`；`SessionRServiceProvider.java:161-171`；`ConsoleQueryService.java` 的 `txCommit/txRollback` 先输出提示再调用 commit/rollback。本轮未运行 JDBC 故障注入测试。
- 2026-10-16 扩展影响（同根因，不另编号）：AutoExecJob.jobWrap 调用 SessionAgent.commit 后排队 TRANSACTION_FINISH 并返回 SUCCESS，run 随后发送 JOB_FINISH；若 JDBC commit 抛错被 DefaultRdbSession 吞掉且后续状态刷新/恢复 autoCommit 未再抛错，发布/工单仍可能收到成功终态。反向 rollback 异常被吞后 finally 恢复 autoCommit=true 也可能改变事务实际结果。需把 F-31 的回归扩展到自动执行与生产发布，验证提交拒绝/结果未知绝不作为确认成功；不声称所有断线都必然误报。依据：AutoExecJob.java:140-157,259-300。

## F-32 [P1 条件性 SQL 注入] PostgreSQL/Greenplum schema 切换将请求值拼入 SQL 标识符

- 入口：查询 WebSocket 请求的 `levels` 由 `DmDsConfigServiceImpl.parseLevels()` 按数据源类型取 schema 层级值；该值没有做 SQL 标识符转义。`ConsoleQueryService.createQueryCtx()` 将其传为默认 schema，切换 schema 时 PostgreSQL 和 Greenplum 分别进入 `PgHooks.setCurrentSchema()` / `GpHooks.setCurrentSchema()`。
- 执行：两个 hook 都通过普通 `Statement.executeUpdate()` 执行 `set search_path = "` + `schemaName` + `"`。schema 值若含双引号和语句分隔符，可闭合标识符并拼入后续 SQL。Greenplum 插件显式依赖 pgjdbc，且 PostgreSQL 的普通 Statement 查询执行实现支持复合 SQL；该隐式 SQL 不经过用户 SQL 的解析、预检或审核流程。
- 边界：攻击者需能访问查询入口并选择目标数据源；注入 SQL 的效果受该 datasource 数据库账号权限约束。仓库声明了多个 pgjdbc 版本（PostgreSQL 42.7.10，Greenplum 42.2.9），本轮未用各实际驱动版本与数据库实例动态验证，故列为条件性风险，而非已动态复现利用。
- 建议：不要拼接标识符 SQL；使用 JDBC `Connection.setSchema()`（先核验对各产品 search_path 语义是否等价），或先严格校验 schema 层级再按产品标识符规则双引号转义（内部 `"` 必须变为 `""`）。补充包含引号、分号、注释、Unicode 及超长值的测试，断言只能切换到单一合法 schema、绝不执行附加语句；同时确认预检/审计能覆盖 schema 切换相关副作用。
- 依据：`PgHooks.java:67-74`、`GpHooks.java:66-73`、`DmDsConfigServiceImpl.java:290-320`、`ConsoleQueryService.java:912-940,1022-1042,1117-1121`、`ds-greenplum/build.gradle`（pgjdbc 42.2.9）和 `dsc-common-postgres/.../drivers.xml`（42.7.10）；pgjdbc [`PgStatement`](https://github.com/pgjdbc/pgjdbc/blob/master/pgjdbc/src/main/java/org/postgresql/jdbc/PgStatement.java) / [`QueryExecutor`](https://github.com/pgjdbc/pgjdbc/blob/master/pgjdbc/src/main/java/org/postgresql/core/QueryExecutor.java)。

## F-33 [P2 条件性结果完整性缺陷] WebSocket 超限丢弃查询结果消息且前端无缺口检测

- 触发条件：单条序列化结果消息超过 4 MiB，或客户端发送变慢时待发送消息总缓冲超过 4 MiB。
- 执行链：`WsChannelStore.acceptChannel()` 用 Spring `ConcurrentWebSocketSessionDecorator`，sendTimeLimit=10 秒、bufferSizeLimit=4 MiB，策略为 `OverflowStrategy.DROP`。Spring 7.0.7 对 DROP 的处理是从缓冲队列丢弃最旧消息；结果的 `ResultSetMeta` 与 `ResultSet` 都经 `WsUtils.writeToSocket()` 同步送出，后者只捕获异常并打日志，DROP 路径不抛发送失败。`BuildResMsgUtils.buildResult()` 把整批 `rowSet` 放入单个消息，因此大批/大字段结果可触发单消息超限，慢客户端可触发队列超限。
- 前端影响：`SqlViewer.onmessage()` 收到 `ResultSetMeta` 才创建结果容器；后续 `ResultSet` 查找该容器后直接解构使用。消息丢失时没有序号/缺口/重传机制，结果可能被静默截断或跳批；若丢失 meta，处理异常只记前端日志，收到后续 Done 仍会结束运行态。后端记录“send done”也不能证明消息已交付。
- 测试缺口：未发现 `WsChannelStore` / `WsUtils` 相关测试；未验证单条 >4 MiB 结果、慢收客户端超过缓冲上限、首批 meta 丢失及执行 Done 时结果缺口的端到端行为。
- 建议：查询结果通道不应使用静默丢旧消息策略；对 result protocol 使用可观测的可靠背压/分块/确认机制，或超限时显式终止本次查询并将结果标记为不完整，前端不得把缺少消息的响应呈现为完整成功。补充超大字段、超大 batch、慢网络、meta/data/done 边界测试。
- 依据：`WsChannelStore.java:55-61`、`WsUtils.java:40-64`、`BuildResMsgUtils.java:93-120`、`SqlViewer.vue:598-660,671-759,761-764,963-965`；Spring Framework 7.0.7 [`ConcurrentWebSocketSessionDecorator`](https://github.com/spring-projects/spring-framework/blob/v7.0.7/spring-websocket/src/main/java/org/springframework/web/socket/handler/ConcurrentWebSocketSessionDecorator.java) 的 `DROP` 溢出分支。

## F-34 [P2 条件性功能缺陷] Oracle/DB2 schema 切换未保留 quoted identifier 大小写

- 触发条件：Oracle 用户/schema 或 DB2 schema 是以 quoted/delimited identifier 创建的混合大小写（或包含需引用字符）名称。
- 执行链：Oracle `OraMetaProviderDm` 从 `ALL_USERS.USERNAME` 读取并原样返回 schema 名；DB2 的 zos/i provider 从系统目录读取 `SCHEMANAME` 并原样返回。`parseLevels()` 保留该字符串，但 `OraHooks.setCurrentSchema()` 拼接 `alter session set current_schema = ` + schemaName，`Db2Hooks.setCurrentSchema()` 拼接 `set schema ` + schemaName，没有方言引号/大小写处理。
- 影响：Oracle、DB2 普通未引用标识符会按各自规则折叠大小写；对 `"MixedCase"` 这类真实目录名称，切换 SQL 会尝试 `MIXEDCASE` 或变成无法解析的语法，导致数据源树选中 schema 与会话实际 schema 不一致/切换失败。不是本审查已确认的任意 SQL 注入，风险边界限于合法 quoted identifier 名称。
- 建议：按产品规则正确引用 identifier，或使用 DB2 `SET SCHEMA` 支持的值参数/字符串常量形式并正确转义；不要对 metadata 返回值做未经验证的大小写变换。测试普通大写名、混合大小写 quoted schema、空格/关键字名称，断言 getCurrentSchema 与选择值一致且查询落在目标 schema。
- 测试缺口：未发现 Oracle/DB2 `setCurrentSchema` 专项测试；本轮未连接对应数据库验证 quoted schema。
- 依据：`OraHooks.java:84-89`、`OraMetaProviderDm.java:74-79,125-130`、`OraMetaProviderUtils.java:55-64`、`Db2Hooks.java:59-64`、`Db2ForZosMetaProvider.java:70-76`、`Db2MetaProviderForAs400.java:83-90`、`Db2MetaProviderUtils.java:150-159`；Oracle quoted identifiers 大小写敏感[官方说明](https://docs.oracle.com/en/database/oracle/oracle-database/19/sqlrf/Database-Object-Names-and-Qualifiers.html)，Db2 `SET SCHEMA` 接受 ordinary/delimited identifier 且两者规则不同[官方说明](https://www.ibm.com/docs/en/db2-for-zos/12.0.0?topic=statements-set-schema)。

## F-35 [P2 条件性状态一致性缺陷] 查询取消竞态可能把部分结果作为成功结果发给前端

- 触发条件：取消发生在结果集读取期间，数据库 kill 返回与主线程消费下一行交错；主线程观察到取消信号后停止读取，而取消线程在最终完成检查前已清除信号。
- 执行链：`DefaultRdbSession.cancel()` 将 `rdbCancelSignal` 置 true，调用 `killCurrentQuery()` 后在 `finally` 立即置回 false。结果读取循环 `while (rs.next() && !rdbCancelSignal.get())` 因观察到 true 而退出，随后仍以 `rb.finishRecord(true)` 完成该结果；外层“query has been cancelled”消息又只在 `rdbCancelSignal` 仍为 true 时发送。两个线程存在明确竞态窗口，若 signal 已复位，部分 `rowSet` 会被标成功且没有取消错误。
- 前端影响：`SqlViewer.onmessage()` 处理 ResultSet 时不检查对象的 success/终止状态；取消完成只清 `stopping`，不会把已有 ResultSet 标为 partial/cancelled。因此被截断结果可能呈现为普通成功查询结果，使用者无法区分自然结束和取消截断。
- 测试缺口：未发现覆盖 `DefaultRdbSession.cancel()` 与 `receiveResultRows()` 交错时序的测试；没有通过可控 latch/mock JDBC 验证 signal 置位、kill 返回、下一行读取、最终终态的排列，也没有前端 partial 标记断言。
- 建议：把取消状态作为本次 query 不可提前清除的终态/原子状态，直到执行与接收线程均结束；被取消的 ResultSet 必须显式标为 partial/cancelled，取消消息不能依赖可能被重置的共享布尔值。补充 cancel-before-fetch、cancel-between-rows、kill返回前/后、数据库取消异常和 cancel-after-query-finished 的并发测试。
- 依据：`DefaultRdbSession.java:204-223,304-318,496-595`、`ConsoleQueryService.java:1192-1213`、`SqlViewer.vue:671-764`。本轮静态推演，未运行并发测试或数据库取消场景。

## F-36 [P2 条件性结果缓存完整性缺陷] 结果缓存 flush 失败后仍可能上报成功

- 触发条件：启用结果缓存时，结果文件在最终 `flush()` 阶段发生磁盘满、I/O 错误或底层文件系统异常，且此前缓冲数据尚未全部持久化。
- 执行链：`ImplResultSetRowsBuild.finishRecord(true)` 先调用 `ResultStorage.finish()`，随后继续 `super.finishRecord(true)` 通知监听器成功。`ResultStorage.finish()` 捕获 flush 的所有异常，只写日志，finally 关闭流但不向上层传播；因此 row builder 无法把结果文件标为失败，也不会撤销关联文件记录。WebSocket 可能已将 ResultSet 数据发给前端，而分页/大字段读取依赖该缓存文件，产生页面即时数据与后续缓存读取不一致。
- 影响：文件尾部/最后一页/元数据可能缺失，用户看到缓存文件存在且结果成功，但后续分页、长字段读取或导出失败/数据不完整。是否会由具体 FileResultSetOutputStream 在 close 时再次报错并暴露，需按实现和文件系统故障注入确认。
- 建议：缓存持久化失败应传播到 ResultBuild 成功状态，标记文件记录失败/删除不完整缓存，并让前端获得明确的“不完整/不可分页”状态；测试写入中途失败、最终 flush 失败、close 失败、缓存文件存在但尾部损坏等路径。
- 依据：`ResultStorage.java:88-125`、`ImplResultSetRowsBuild.java:260-291`、`ImplResultSetMetaBuild.java:118-126`。本轮仅静态跟踪，未做磁盘故障注入。

## F-37 [P2 查询终态缺陷] 结果轮询任务异常/会话消失时不保证通知 Done

- 触发条件：SQL 已进入异步执行和结果轮询阶段后，结果拉取、结果处理、文件状态更新或 WebSocket consumer 抛出异常；或轮询时数据库 session 记录已被关闭/清理。
- 执行链：`asyncQueryWaitResult()` 直接调用 `getSessionInfo()`、`fetchQueryResult()` 并逐项处理结果，没有顶层异常/终态收敛；sessionInfo 为 null 时仅记录日志后返回 `ExitCode.finish()`，不发送 Done、不重置 QueryCtx、不关闭/标记相关缓存文件。其他异常冒泡到 `QueryTaskExecutor.TaskWorker.run()`，其 catch 只记录日志，轮询任务就此丢弃且不会重排。
- 影响：数据库执行可能已完成，但前端收不到 Done，查询仍显示执行中/无法继续操作；后台上下文和文件状态可能遗留为 Receive/Pending。该路径不需要 SQL 执行本身失败，只要结果轮询期间某个外部步骤失败即可触发。
- 建议：为每个 query/batch 建立单一终态收敛路径（成功、SQL 失败、取消、session 丢失、轮询基础设施异常），确保状态释放、审计/缓存状态处理及 Done/可重连状态一致；对 `fetchQueryResult`、file mapper、consumer 抛错和 session 被关闭的时序做注入测试，断言任务不会静默丢失。
- 依据：`ConsoleQueryService.java:761-789,896-909`、`QueryTaskExecutor.java:130-148`、`ConsoleQueryService.java:511`。本轮静态执行链审查，未运行异常注入或浏览器复现。

## F-38 [P2 条件性容量控制缺陷] 查询队列上限是非原子检查且底层队列无界

- 触发条件：并发 WebSocket 请求在队列接近配置上限时同时检查并提交。
- 执行链：`requestQuery()` 先读 `queryExecutor.getQueueSize()` 并与 `consoleQueryQueueSize` 比较，通过后才单独 `submitTask()`；`QueryTaskExecutor` 实际使用 `ConcurrentLinkedQueue`，该队列无容量限制，size 检查与 add 之间没有原子预留/回滚。
- 影响：并发突发可使实际排队任务数超过配置上限，SQL 解析、鉴权、预检等准备任务积压并占用内存，扩大控制台延迟。队列上限只能作为近似拒绝提示，不能构成容量保护。
- 建议：将容量约束放在队列原子入队操作（有界队列/permit）并使拒绝路径立即返回明确终态；测试多个并发提交跨越上限时最大队列深度不超限且所有请求有终态反馈。此为条件性并发风险，本轮未做压力复现。
- 依据：`ConsoleQueryService.java:279-288,296-308`、`QueryTaskExecutor.java:44-46,59,115-118`。

## F-39 [P2 生命周期缺陷] 查询任务 executor 关闭时未停止其 HashedWheelTimer

- 执行链：`QueryTaskExecutor` 构造时创建 `HashedWheelTimer`，结果轮询通过 `newTimeout()` 排期；`close()` 只停止/等待 workerThreads，不调用 `timer.stop()`。同仓其他资源管理器的 `stop()` 明确停止 HashedWheelTimer。
- 影响：服务关闭或上下文重建后，timer worker 和待执行 timeout 可能继续存活；timeout 回调还会向已停止的 executor `submitTask()`，而 submitTask 没有 closed 检查，造成线程/任务残留或关闭后任务堆积。线程工厂为 daemon 可降低进程退出风险，但不消除生命周期泄漏。
- 建议：close 时先停止 timer 并处理未执行 timeout，再关闭 worker；拒绝 close 后提交。验证反复创建/关闭 executor 后 timer 线程及 pending timeout 均归零。
- 依据：`QueryTaskExecutor.java:44-46,61-95,115-118,130-143`、`ConsoleQueryService.java:130-138`、`OnlineDsResourceManagerImpl.java:60-68`。本轮静态检查，未做线程生命周期测试。
- 同类实现扩展：`ScheduleExecutor.java:46-57,62-96,116-129` 的 close 也没有 timer.stop，延迟回调仍可入队；submitTask 没有关闭后拒绝。当前 AsyncTaskServiceImpl.stop 甚至未调用 close（见 F-17 补充），两层都需处理。未重复编号，未把此处 timer 与 QueryTaskExecutor 实例混为同一个。

- 2026-10-21 企业微信客户端扩展：WechatClient 两个构造器创建默认 HashedWheelTimer；登录客户端 getAccessToken 首次成功取到令牌后调用 timer.newTimeout 安排缓存清理，启动 worker。close 只调用 WechatClientKiller.close(httpClient)，没有 timer.stop。WechatLoginProviderSpi.stop 移除并关闭 client 后，这个 worker 仍以 STARTED 状态循环；超时任务清空不使其退出。默认 Executors.defaultThreadFactory 创建非 daemon 线程，区别于本项查询 executor 的 daemon 配置。反复启用、登录取 token、禁用可逐代留下线程，常规 JVM 优雅退出也可能受阻（不含强制进程终止）。
- 范围与验收：仅构造 timer 不启动线程；企微审批专用构造器 httpClient=null，不能凭创建 timer 就断言审批实例已有活线程。本补充闭合登录 authLogin→getUserTicket/getUserInfo→getAccessToken 的正常路径。关闭应停止/回收本实例 timer，并阻止在途取 token 在关闭后再排期；验收首次成功取 token 后 close、超时任务已执行后 close、反复启停、未登录即关闭和关闭/取 token 并发，线程与待执行任务均收敛。证据：WechatClient.java:61-86,111-150；WechatLoginProviderSpi.java:107-115,170-183；WechatApi.java:getUserTicket/getUserInfo；HashedWheelTimer.java:106-108,248,303-393,410-434。仅静态检查，未登录、取令牌或运行线程测试。

## F-40 [P1 条件性治理绕过] 预发数据库 gate 只拒绝 DDL，其他有副作用语句也跳过只读拦截

- 触发条件：当前数据库命中启用的 pre-prod DB pair，且用户提交的 SQL 被方言 parser 分类为已知非 DDL、非 `UNKNOWN` 类型（例如 `CALL_PROG_OBJ`、`BLOCK`、`PROGRAM_CONTROL`、`SESSION_SETTING_WRITE`、`SYSTEM_SETTING_WRITE`、`DATA_IMPORT`、`SWITCH_USER` / `SWITCH_ROLE` 等）。
- 执行链：`specialCheck()` 对 pair 命中时只检查 `isDdlType(type)` 并拒绝 DDL；未知/空类型会拒绝，但其他枚举类型均继续。后续现有 `DM_ALLOW_ALL_STATEMENTS` 行为检查又被 `if (!govPairHit)` 整体跳过。代码注释及 V2 语义描述为 DDL 拒绝、DML 放行并豁免 env-read-only，但实现没有把放行范围限制为 DML（以及明确允许的只读语句）。因此存储过程/程序块/会话设置/导入等已知副作用操作有机会穿过本次 gate。
- 影响：预发变更治理的拦截边界可以被非 DDL、非普通 DML 操作绕开；具体 SQL 是否能生效仍受解析插件分类、后续 relation auth 和数据源账号权限影响。此项为代码路径已确认、需要按具体方言分类和账号权限确认可利用面的条件性治理风险。
- 建议：将 pair 命中后的 allowlist 明确限制为 `SELECT` 与有治理策略的 DML 类型；所有其他语句类型默认拒绝，或逐类定义/测试行为。对 CALL/存储过程、匿名块、session/system setting、import/export、switch user/role、admin/unsafe 分类逐个验证，不要仅用 `isDdlType()` 判断副作用。
- 测试缺口：未发现覆盖 governed pair 命中时所有 `SplitQueryType` 的 allow/deny 矩阵；本轮未连接数据库或对各 dialect parser 做动态分类验证。
- 方言证据：MySQL parser 明确把 `CALL` 分类为 `CALL_PROG_OBJ`、`DO` 分类为 `BLOCK`，`LOAD DATA/XML` 分类为 `DATA_IMPORT`；PostgreSQL parser 将 `CALL` 分类为 `CALL_PROG_OBJ`，`COPY FROM` 为 `DATA_IMPORT`，`PROGRAM`、`LOAD`、`EXPLAIN ANALYZE` 为 `UNSAFE`，`set_config()` 为 `SESSION_SETTING_WRITE`。这些类型不属于 `isDdlType()` 的前缀白名单，也不等于 `UNKNOWN`，所以 governed-pair 检查本身不拒绝。后续规则引擎若配置为拒绝可能另行阻断，但这是另一层配置，不能替代 gate allowlist。
- 依据：`ConsoleQueryService.java:550-603,605-633`；`SplitQueryType.java`；`GovStmtSplitServiceImpl.java:127-143`；`MySplitVisitor.java:773-819,1084-1086`、`MySplitAnalysisSpi.java:100-117`；`PgSplitVisitor.java:812-861,884-892,936,1077-1103`。静态逻辑可确认这些非 DDL 类型无专门拒绝分支；未运行 dialect parser 矩阵。`sql-mysql`/`sql-postgres` tests 中未找到 split/type behavior matrix tests。

## F-41 [P1 条件性脱敏绕过] 长字段读取按单列重算 row-mode 脱敏

- 触发条件：查询结果启用脱敏，命中 `SensitiveMode.Row` 规则，且该行因其他列命中规则而需要将整行按 rowAlgorithm 脱敏；用户随后通过长字段读取接口单独读取同一行的另一个列。
- 执行链：结果缓存按原始值写入（`ImplResultSetRowsBuild.receiveRow()` 写 `RowStorage`，之后 `finishRecord()` 才 `doMask()`）。分页读取会读整行所有列后统一调用 `doMask()`；但 `resultDataRead()` 只从缓存取被请求的一列，并构造仅含该单元格的 `singleRow` 与仅含单列 metadata 的数组，再调用相同 `doMask()`。`SecValueProcessServiceProvider.processRow()` 的 `SensitiveMode.Row` 逻辑把整行各列的建议算法聚合到 `rowAlgorithm`，并将最强算法应用到整行所有列。单列重算看不到其他列触发的规则，因此有机会把整页中被 row-mode 掩盖的同一单元格以原值返回。
- 影响：通过长字段/LOB 读取端点可拿到本应因同行其他敏感字段而整体掩盖的列值；分页显示与长字段详情脱敏结果不一致。是否可泄露取决于企业配置是否使用 row-mode 规则以及被读的目标单元格是否因此被整行算法变换。
- 建议：长字段读取必须沿用整行脱敏决策，先读取并处理该行所有列，再仅返回目标列的处理后值；或把每行/每列最终脱敏决策安全地随缓存保存。补充“敏感列触发 row mask、读取同一行另一列长字段”的端到端断言，覆盖 page、LOB、导出一致性。
- 测试缺口：本轮未发现覆盖 row-mode 长字段读取的专项测试；未运行脱敏规则插件/数据库联调。
- 依据：`ImplResultSetRowsBuild.java:115-159,264-291`、`ResultSetRServiceProvider.java:245-298`、`SecValueProcessServiceProvider.java:90-165`。静态执行逻辑可确认输入列集从整行缩减为单列；具体规则配置触发需动态验证。

## F-42 [P1 条件性治理绕过] 预发配对匹配默认库而不是 SQL 的实际目标

- 复核日期：2026-10-16；补录此前因 patch 校验失败未落盘的结论。
- 执行链：`ConsoleQueryService.specialCheck()` 从请求 levels 的 Schema/Catalog（或会话默认值）构造 currentDbName，再调用 `DbPairServiceImpl.findEnabledByPreDs()`；查询键仅为 preDsId、preDbName、ENABLED。虽然每条 QueryRequest 已携带 relations，配对拦截未使用实际目标 relation。
- 触发例：MySQL 同一数据源可访问 ordinary_db 与 paired_pre_db，当前选中 ordinary_db，提交显式引用 paired_pre_db.t 的 DDL。默认库未命中配对，专门的预发 DDL 拒绝分支不执行。需要用户拥有该对象操作权限、环境/规则未另行拒绝、数据库账号允许跨库访问；不是声称绕过所有权限检查。
- 影响：受治理目标是否需要工单取决于编辑器当前默认库，而不是实际修改对象。PostgreSQL 同数据库跨 schema 情形需结合项目 pair 命名语义进一步验证，不能套用 MySQL 跨数据库结论。
- 建议：按解析出的实际变更目标匹配治理范围，针对多目标、无法解析目标另设明确拒绝策略。验证默认库不配对/目标库配对、默认库配对/目标库不配对、多语句与多目标组合。
- 依据：`ConsoleQueryService.java:553-603,653-655`；`service/dbpair/impl/DbPairServiceImpl.java:391-401`；`QueryAnalysisServiceImpl.analysisResources()`。静态确认匹配边界，未执行跨库 DDL。

## F-43 [P1 确认脱敏边界缺陷] 下载接口允许直接下载存有原始值的内部结果缓存

- 前提：用户有 DM_QUERY_CONSOLE、DM_QUERY_EXPORT 权限，能够查询并取得自己的缓存结果 ID；开启结果缓存且文件仍存在。无需获得敏感原文权限，也不需要读取其他用户的文件。
- 执行链：`downloadResult()` 校验角色、文件归属和长度后直接调用 fetchFileData，未拒绝 innerFormat=true / fileFormat=ResultSet。原始查询缓存正是以 innerFormat=true 记录，uniqueId 为返回给调用方的 resultId。`queryUserFileByUniqueId()` 和 mapper 均不限制格式；RemoteFileService → ResultSetRServiceProvider.fileRead → SidecarFileServiceImpl.fileRead 使用 RandomAccessFile 返回字节，不调用 ValueProcessService。
- 原始值证据：`ImplResultSetRowsBuild.receiveRow()` 先将 JDBC 值写入 RowStorage；finishRecord 之后才对发送数据执行 doMask。FileResultSetOutputStream 直接写 RandomAccessFile，没有把缓存变成脱敏值。二进制结果格式不构成保密边界。
- 影响：有普通导出权限但只能查看脱敏结果的员工，可将自己的原始 resultId 提交给下载接口取得脱敏前结果缓存，绕过 JSON/XLSX/SQL 转换器的掩码处理。归属校验存在，不能将此项描述成任意文件或跨用户下载。
- 建议：普通下载只接受经过受控转换的导出记录，拒绝内部原始缓存，并要求 Ready 终态；原文下载若属于业务能力，应有独立授权和审计。不要只按 ID 前缀或前端按钮控制。
- 静态回归用例：无敏感原文权限、有导出权限的用户查询敏感列；原始 resultId 下载必须拒绝，已完成的脱敏导出 ID 下载应成功；另检查 Pending/Failed 导出不能下载成完整产物。未发送实际下载请求；在后端 *Test.java 中检索 downloadResult 未找到对应测试。
- 依据：`QueryEditorController.java:317-381`；`DsQueryEditorServiceImpl.java:245-255,303-345`；`DmAuthServiceForBizImpl.java:166-180`；`DmExecFileMapper.xml:39-47`；`ConsoleQueryService.java:790-805`；`ImplResultSetRowsBuild.java:111-153,274-286`；`ResultSetRServiceProvider.java:169-191`；`SidecarFileServiceImpl.java:174-197`。

## F-44 [P2 条件性状态竞态] 导出先派发后建档，快速完成/拒绝通知可丢失

- 执行链：`resultSetFileSaveAs()` 先调用 submitFileConvert，再插入 Pending 的 DmExecFileDO。worker 的 convertFile 先 execute 异步转换，再返回 URI；快速任务可以在 console 插入记录前通知完成/失败。NotifyRServiceProvider 仅 UPDATE unique_id，不检查影响行数、不保存可补偿的通知；因此先到的终态更新为 0 行，随后插入 Pending，终态不再重放。
- 队列拒绝路径更直接：convertFile 捕获 RejectedExecutionException 后先 notifyConvertFailed，随后返回 null；console 仍尝试以 null URI 建立 Pending 记录并构建响应。具体报错由持久化约束/URI 构建决定，但该路径无法得到正确的已建档 Failed 任务。
- 影响：小结果快速导出成功或快速失败时数据库可能长期停在 Pending；可与 F-08 的 Pending 回收遗漏叠加。此项根因是建档与派发顺序，独立于 worker 崩溃或断网。
- 建议：先持久化唯一导出任务再派发，派发拒绝更新该记录为 Failed，通知幂等更新并核查任务存在；不把 null URI 当成已接受任务。验证同步早到的完成/失败回调、执行器拒绝和重复通知。
- 依据：`DsQueryEditorServiceImpl.java:259-290`；`ResultSetRServiceProvider.java:97-120`；`NotifyRServiceProvider.java:45-71`；`DmExecFileMapper.xml:updateStatusByUniqueId`。静态并发时序推演，未运行故障注入；检索相关后端测试未找到这些回调时序用例。

## F-45 [P2 确认资源释放缺陷] 结果文件输入/输出流 close 不关闭 RandomAccessFile

- 执行链：cg-com-results-file 的 FileResultSetInputStream/FileResultSetOutputStream 分别创建私有 RandomAccessFile，两个子类均未重写 close。输入基类 ResultSetInputStream.close() 只调用 endOfFile() 更新游标；输出基类 ResultSetOutputStream.close() 只调用 closeRow()/flush()，未关闭底层描述符。cg-utils/io/result 下的同名实现也存在同样问题。
- 活跃调用：sidecar ResultStorage.finish/free 使用 IOUtils.closeQuietly(outputStream)，实际只触发上述基类 close；分页、长字段和转换通过 ResultFileReader.close() → resultInput.close()，同样未释放文件句柄。try-with-resources 不能弥补实现遗漏。
- 影响：频繁查询缓存、分页或导出可累积文件描述符，直到 JDK 对象清理机制介入；高吞吐/低 GC 频率下可能触发 Too many open files。Linux 删除仍打开的缓存文件后也可能延迟磁盘空间释放。不能声称句柄永远不可回收；确认的是没有确定性关闭。
- 建议：子类在 finally 中关闭持有的 RandomAccessFile，确保 flush/初始化异常也有释放路径；校验关闭幂等性及异常传播。测试关闭前后 fd 数量、循环读写/分页、flush/构造失败、删除文件后空间回收，不能仅断言数据可读写。
- 依据：`cg-com-results-file/.../FileResultSetInputStream.java:24-73`、`FileResultSetOutputStream.java:23-94`、`ResultSetInputStream.java:79-81`、`ResultSetOutputStream.java:72-75`、`ResultFileReader.java:73-75`；`ResultStorage.java:94-115`；cg-utils 下同名实现。只读检查，未运行句柄压力测试。

## F-46 [P2 确认导出正确性缺陷] JSON 手工转义顺序破坏字符串，属性名未转义

- 执行链：JsonRowData.escapeSpecialChar 先给换行、引号等添加反斜杠，最后又替换所有反斜杠，将刚生成的转义符再次转义。换行会在 JSON 解析后变为字面量反斜杠+n，双引号会因前面的反斜杠被再次转义而破坏字符串边界。属性名直接拼接 columnOption.columnName，未处理引号、反斜杠、控制字符；剩余 U+0000~U+001F 控制字符也未完整覆盖。
- 影响：合法查询结果（含换行文本、双引号文本、特殊字符别名/导出列名）导出后可能无法解析或值不再等于原值，转换流程却正常完成。
- 建议：使用项目已有 JSON serializer/streaming generator 编码 key/value，显式 UTF-8；校验导出后标准 JSON parser 可读取且字符串逐字符一致。用例包含引号、反斜杠、实际换行、字面量反斜杠+n、控制字符、Unicode 和自定义列名。
- 依据：`plus-file-convert/.../json/JsonRowData.java:39-78`；`JsonFileFormatConvert.java:155-159`。静态字符变换推演，未运行转换测试；该插件 src/test 文件检索未返回测试文件。

## F-47 [P2 确认脱敏导出格式缺陷] JSON 数字/布尔列脱敏后仍按原类型裸写

- 执行链：JsonFileFormatConvert 根据缓存原始类型设置 JsonRowData.asString，数字/布尔为 false；doMask 只替换 rowData 字符串，不同步修改 asString。随后 toJsonString 对这些列不加引号。
- 触发：整数/小数/布尔列或包含它们的整行命中 FULL_MASK/HALF_MASK，值变为星号字符串；输出形如对象中数字字段对应裸写的 ******，不再是合法 JSON。SQL 转换器在值被掩码后会改成字符串类型，JSON 转换器遗漏此转换。
- 建议：保留掩码后的值类型信息，将被掩码的数字/布尔作为字符串交给 serializer；未变换的数字/布尔仍保留类型。验证整数、decimal、boolean、null 与 row-mode 整行掩码的 JSON 合法性。
- 依据：`JsonFileFormatConvert.java:121-133,162-176,182-207`；`JsonRowData.java:49-56`；对照 `SqlFileFormatConvert.java:289-297`。静态确认数据类型标记未同步，未运行导出。

## F-48 [P1 确认策略入口不一致] 数据编辑保存绕过环境只读与 SQL 审核规则

- 条件：员工有指定表 DM_DAUTH_DML 与 DM_QUERY_CONSOLE 权限，数据库账号可写；平台环境配置为仅查询，或规则要求该 DML 拒绝/走工单。数据库连接本身 readOnly 与平台环境只读是不同配置，若数据库侧独立禁止写则会额外阻断。
- 执行链：DataEditorController.saveData 校验数据源租户和 targetName 的 DML 权限，然后 DsDataEditorServiceImpl.saveData 从请求数据生成 SQL，经 doExecuteDml → QueryServiceImpl.syncExecuteQuery → SessionRServiceProvider.asyncExecuteQuery → SessionAgent 执行。此链没有读取 DM_ALLOW_ALL_STATEMENTS、没有执行 SecRulesEngine 的查询审核，也不进入 ConsoleQueryService.specialCheck。rulesService 在该服务中用于读取脱敏配置，不等于 SQL 审核。
- 影响：同一用户和同一表，在 SQL 控制台会被环境只读或 FAILURE/TICKET 规则挡住的修改，可以经数据编辑保存入口提交。表权限校验存在，问题是缺少跨入口统一执行策略，不能描述成无权限用户可任意写库。
- 建议：将生成后的 DML 接入统一的执行前策略与审核服务；明确数据编辑的受控例外，并由后端验证。验证 MySQL/PG 在只读环境、规则 FAILURE/TICKET、正常允许 DML 三种配置下两个入口行为一致；直接调用 API 也必须受约束。
- 依据：`DataEditorController.java:121-151`；`DsDataEditorServiceImpl.java:222-282,397-461`；`QueryServiceImpl.java:299-334`；`SessionRServiceProvider.java:106-114`；`SessionAgent.java:282-315`；对照 `ConsoleQueryService.java:615-685`。未执行实际写库或规则联调。

## F-49 [P1 条件性资源权限绕过] 数据编辑筛选 SQL 未解析实际引用对象

- 执行链：fetchData/fetchCount 控制器只校验 levels+targetName 的查询权限；condition（以及 fetchData 的 orderBy）由调用方提供，DsFamilyDataEditorSpi 直接拼接到 SQL。后端将生成请求类型直接指定为 SELECT，未做 QueryAnalysisService 行为解析与 checkQueryRelationAuth，随后调用 syncExecuteQuery。MySQL/PG 数据编辑实现复用该拼接逻辑。
- 可达风险：筛选条件内的子查询可以在数据库侧访问另一张未获平台授权、但共享数据库账号可读的表；条件也可引用函数，实际能力受账号限制。2026-10-16 深入转换链后修正：当前结果转换器无条件抛错（F-51），因此不能声称 fetchCount 已正常返回计数形成数据泄露；已确认的是未授权引用到达数据库执行，数据回显/时间或错误侧信道需另证。修复 F-51 后需同时防止计数/结果泄露，不能仅恢复展示。
- 边界：提供 SQL 筛选表达式本身可以是产品功能；缺陷是只验证名义目标表而不验证完整 SQL 的资源关系。查询结果脱敏不能修补计数/布尔条件对其他表的访问。
- 建议：服务端解析完整生成 SQL，验证所有引用资源并限制为批准的查询行为；或使用结构化过滤器且不允许任意子查询/函数。测试只有 A 表查询权限、B 表无权限但 DB 账号可读时，condition/orderBy 中引用 B 必须被后端拒绝。
- 依据：`DataEditorController.java:69-96`；`SelectCountFO.condition`；`DsDataEditorServiceImpl.java:165-193,290-327,329-390`；`DsFamilyDataEditorSpi.java:101-126`；`QueryServiceImpl.java:299-334`。静态链路确认，未执行子查询验证；实际可读范围取决于 DB 账号。

## F-50 [P1 确认 SQL 拼接缺陷] PostgreSQL 数据编辑 ctid 条件未转义或参数化

- 执行链：ExecuteSqlFO.changeRow.whereData → convertRenewDataFO2DTO 原样传递 Map → buildDML → PgDataEditorSpi.buildWhere，直接拼接 `ctid = '`、data.get(ctid)、结束引号。没有 tid 格式验证，也未设置绑定参数；PG hook 的 prepareStatement 接收的已是完整拼接 SQL，不能消除已发生的注入。
- 影响：有目标表 DML 权限的用户可修改请求中的 ctid，闭合字符串并扩展谓词，原本单行更新/删除变为多行操作。该结论不依赖 pgjdbc 是否接受多条语句；服务的 doExecuteDml 也未对影响行数超过 1 做拒绝/回滚。
- 建议：ctid 使用绑定参数及显式 tid 类型转换，校验结构；单行编辑要在事务中核对影响行数，零行应作为并发冲突处理。针对 PG 分区/继承表还需核对行标识范围，不能假设 ctid 跨物理表唯一。
- 验证：合法 ctid、引号/布尔表达式/注释输入、已变更的旧 ctid、匹配多行的请求，断言仅允许目标行且注入请求被拒绝。未发送修改请求，未运行 DB 测试。
- 依据：`EditorConvertUtils.java:136-155`；`DsDataEditorServiceImpl.java:233-236,397-461,517-552`；`PgDataEditorSpi.java:60-61`；`PgHooks.java:123-126`。SQL 值拼接和前后端输入通路已静态确认。

## F-51 [P1 确认功能阻断] 数据编辑 ResultSet 转换无条件抛错

- 执行链：`EditorConvertUtils.convertToEditorResultSet(ResultSet)` 在设置部分属性后无条件抛出 UnsupportedOperationException，元数据/行值转换被注释。doFetchData 和 doFetchCount 对正常返回的 ResultSet 均调用此方法，catch 将其转成失败；fetchData/fetchCount 上层因此报错。前端 SQL 页面实际注册 LuckySheetDataView，其取数调用正是 dmEditorDataFetchData，不能视为仅遗留死代码。
- 影响：正常数据编辑列表、计数和取末页被阻断；MySQL 更新后的 reload 也不能完成转换。数据库操作可能已执行，结果展示失败不能当成 SQL 没有运行。
- 建议：根据当前 ResultSetMeta/ResultSet 协议恢复统一结果装配，而不是仅删除 throw；保证列顺序、空结果、掩码值和分页完整性。验证 MySQL/PG 普通列表、空表、COUNT、末页以及写后重读。
- 依据：`EditorConvertUtils.java:70-89`；`DsDataEditorServiceImpl.java:96-159,165-193,290-327,329-391`；`frontend/src/views/sql/index.vue:158,198,229`；`LuckySheetDataView.vue:790`。静态确定性缺陷，未运行页面或数据库。

## F-52 [P2 确认前后端契约缺陷] 批量保存把业务失败当作可继续成功处理

- 执行链：DataEditorController 对 result.success=false 仍返回外层 buildSuccess，错误在 res.data.success。LuckySheetDataView.handleRun 进入 if(res.success) 后再次检查 if(!res.success)，该失败分支不可能成立，未检查 res.data.success；失败行仍进入 create/update/deleteList，后续行继续提交。catch 也只清 loading，未将 error 置 true，最终 !error 会清除 tab.isEditing。HTTP 公共封装不把嵌套 data.success 提升到外层。
- 影响：重复键/约束错误等业务失败不阻止后续保存；失败删除可能被前端从本地列表移除，失败新增/修改的空 resultSet 可能被当作已保存数据处理。提示列表虽可展示 data.success=false，也不能修复实际提交与编辑状态错误。F-51 阻断初次加载时普通 UI 流程可能先失败，本项应在恢复加载后一起验收，不能仅测直接 API。
- 建议：按明确的业务成功字段更新本地成功集合；业务失败和网络结果未知分别处理，保留未执行/失败行的编辑数据，停止策略与页面提示一致。回归至少三行：首行成功、第二行约束失败、第三行未执行，以及保存请求断网。
- 依据：`DataEditorController.java:139-149`；`LuckySheetDataView.vue:383-468,485-499`；`frontend/src/services/http/request.js` response/request 返回路径。静态分支确认，未浏览器复现。

## F-53 [P2 确认数据保真缺陷] HTTP 公共预处理 trim 数据内容和字段名

- 执行链：request.js 的 transformRequest 对每个普通请求字段执行 trimObj；utils.js 递归对字符串 value.trim() 且将对象键 key.trim()，没有针对数据库原值、newData、whereData、列名的豁免。数据编辑 saveData/generateDml 通过该公共封装发送 changeRow。
- 影响：保存带首尾空格/换行的合法文本会静默改变内容；whereData 旧值被修改会导致不匹配或错误定位；带空格的合法 quoted column name 会被改名甚至与另一个键碰撞。该问题独立于后端 SQL 转义，不应由 HTTP 基础层替业务统一裁剪。
- 建议：只在具体表单允许规范化的字段上 trim，传输层保留 SQL、数据值与标识符。验证前后空格、全空格、换行文本、带空格列名、两个 trim 后相同的键，以及 whereData/newData 原样传输。
- 依据：`frontend/src/services/http/request.js:51-78`；`frontend/src/services/http/utils.js:42-95`；`LuckySheetDataView.vue:405-410`；`frontend/src/services/http/index.js`。静态数据变换确认，未发送请求。

## F-54 [P1 确认鉴权对象脱节] 表结构执行按 table 授权，却直接执行独立 sqlList

- 执行链：TableEditorController.scriptExecute 校验数据源归属及 fo.table 的 DDL 权限；EditorExecFO.sqlList 为独立客户端字符串列表。DsTableEditorServiceImpl.tableEditorSave 原样逐条放入 QueryRequest.queryBody，类型硬编码 UNKNOWN，经 syncExecuteQuery 执行；没有重新生成已批准脚本、没有绑定生成结果、没有解析真实资源或核验语句类别。
- 影响：有 A 表 DDL 权限的员工可提交 table=A，而 sqlList 引用 B 表或使用 DML 等其他类型。该 SQL 到达数据源连接执行，实际效果受数据库账号权限限制；服务即使因结果类型不匹配返回失败，也不能撤销先发生的执行。不是无登录或跨数据源租户访问。
- 建议：对实际脚本做全量分句/行为鉴权与策略检查；或仅执行服务端根据受控编辑内容重新生成并绑定的变更，逐个核对所有目标和操作类型。UNKNOWN 不应在用户执行入口直接放行。
- 回归：只有 A 表 DDL 权限、无 B 表权限/无 DML 权限；分别提交目标不一致脚本、其他操作类型、合法 A 表 DDL，验证前两者在建立执行任务前拒绝。未执行任何 SQL。
- 依据：`TableEditorController.java:119-131`；`EditorExecFO.table/sqlList`；`DsTableEditorServiceImpl.java:215-253`；`QueryServiceImpl.syncExecuteQuery` 和前轮已查的 worker 执行链。

## F-55 [P1 确认治理入口遗漏] 表结构保存和对象右键操作未接入配对预发 DDL 拦截

- 执行链：表结构 scriptExecute 经 tableEditorSave 直接调用 syncExecuteQuery；对象 doAction 经 ActionServiceImpl.generateSql（服务端模板生成）→executeSql→syncExecuteQuery。两者都不经过 ConsoleQueryService.specialCheck，也没有独立 DbPairService 检查、环境只读或 SQL 审核 gate。对象动作含 TABLE_DROP、TABLE_TRUNCATE、重命名等。
- 影响：即便当前数据库正确命中预发配对、用户 SQL 也仅操作本人有 DDL 权限的对象，SQL 控制台拒绝并要求走工单的操作仍可经上述入口执行。这与 F-42 的跨库目标遗漏、F-54 的目标伪报不同，不需要改变目标或注入 SQL。底层账号/连接 readOnly 可另行阻断。
- 建议：所有交互式执行入口共用执行前治理策略，明确授权的工单 worker 与交互编辑的区别；不能只隐藏前端按钮。MySQL/PG 验证同一账号对配对预发库的控制台 DDL、结构保存、右键 drop/truncate 都进入一致的工单规则；非治理范围按真实权限允许。
- 依据：`TableEditorController.java:119-131`；`DsTableEditorServiceImpl.java:215-261`；`ActionController.doAction()`；`ActionServiceImpl.init()/doAction()/executeSql()`；`GenerateSqlDataAuthEnum.MENU_BROWSE_TABLE_TRUNCATE`。已静态追到共用执行器，未触发实际对象操作。

## F-56 [P2 确认前后端字段遗漏] 表结构保存未发送后端鉴权所需 table

- 执行链：StructView 的 generateScript 请求包含当前编辑表名；但 handleRun 构造保存 data 时只有 levels，再填 sqlList，没有 table。后端 scriptExecute 用 fo.table 构造资源路径；null 被 buildResourcePath 的空值过滤移除，实际检查退化为所在 schema/database 路径。queryByPathLike 仅返回该路径祖先/自身授权，表级授权不会匹配其父路径。
- 影响：仅被授予某张表 DDL 权限的子账号可以生成该表变更脚本，但从结构编辑页保存时被拒绝；拥有 schema/global 权限的账号不受此影响。此为正常 UI 契约缺陷，与 F-54 攻击者主动构造 table 不同。
- 建议：编辑已有表时提交真实原表名并以后端解析的实际目标再鉴权；新建表语义单独明确，不能通过扩大用户到 schema 权限来掩盖问题。验证表级授权、schema 级授权、无授权及重命名流程。
- 依据：`frontend/src/views/sql/components/StructView.vue:485,537-569`；`TableEditorController.java:127-128`；`RdpAuthUtils.java:114-118`；`DmDsUtils.java:132-137`；`DmAuthServiceForBizImpl.checkDsAuth()`；`DmAuthResMapper.xml:71-88`。静态契约确认，未做浏览器/权限联调。

## F-57 [P1 确认授权缺失] 模拟数据 execute 未校验目标数据源归属和表写权限

- 入口：FakerController.initFaker 有数据源归属及表 DM_DAUTH_DML 检查，但 execute 只有 DM_QUERY_CONSOLE 角色检查，随后直接调用 FakerService.execute(uid, fo)；preview 也未复用目标数据源/表权限检查。初始化检查不能保护可独立调用的执行接口。
- 执行链：createToolCtx 根据客户端 levels 查出 dsDO，按该数据源本身的 uid 查询配置/集群，没有比较请求者 puid/uid；ToolsService.createSession 将工具会话归到调用者后发往指定集群。FakerTools.init 经 ConfigService.fetchDsConfig(dsId) 获取连接配置，START 启动引擎，WriteWorker 通过 session.executeQuery 中的 JDBC executeBatch/commit 实际执行 INSERT/UPDATE/DELETE。插件没有请求者对象权限检查。
- 影响：具备查询控制台角色的用户可以绕过页面初始化，给未授权数据源/表提交模拟数据写任务；跨租户数据源也缺少归属阻断。实际需要知道有效 levels/表结构、插件及 worker 可用且数据库账号可写。不声称获取任意凭证或绕过数据库自身权限。
- 建议：在 execute/preview 的服务边界统一检查请求者租户与每张配置表的权限，禁止把 dsDO.getUid() 当作请求者身份；同时明确生产/只读环境是否允许模拟写入，接入执行策略。验证同租户未授权表、他租户数据源、多表中夹带未授权表、合法用户及只读环境。
- 依据：`FakerController.initFaker/preview/execute`；`FakerServiceImpl.createToolCtx/execute`；`ToolsServiceImpl.createSession`；`DmDsConfigServiceImpl.parseLevels/fetchDsConfigFromExists`；`ConfigRServiceProvider.fetchDsConfig`；`FakerTools.java:73-104,159-174`；`WriteWorker.java:137-168,194-245`。静态追至 JDBC，未创建工具任务或写入数据。

## F-58 [P1 确认对象级越权] 模拟任务配置读取及暂停/恢复/取消缺少任务归属校验

- 配置读取：fetchUiConfig → fetchFoConfigByToolsSession(uid, sessionId)，uid 未使用；queryAsyncTaskByBizId → mapper.queryByBiz 仅按 biz_id/biz_type 查找并返回原始 FakerConfigFO，没有用户条件。
- 暂停/恢复：toolsService.invoke 会先按 uid 查询会话，不匹配时返回 null 而非拒绝；FakerService.pause/resume 忽略此返回值，继续按全局 bizId 查任务并调用 scheduleService.pauseTask/resumeTask。调度器只按任务 ID 更新/中断，没有用户校验。异步 handler 保存的 taskConfig.userId 来自原任务，故后续执行使用原任务用户，而不是越权请求者。
- 取消/关闭同根路径：FakerController.close 先调用 FakerService.close(uid, sessionId)，ToolsServiceImpl.closeSession 按 uid+sessionId 查不到他人会话时静默 return；Controller 仍调用 AsyncTaskServiceServiceImpl.cancelTask(sessionId, FAKER, ...)，后者按全局 bizId/bizType 查任务并将其 ID 交给 AsyncTaskServiceImpl.cancelTask，不复核调用者。故仅知道他人 toolSessionId 的有权登录用户可直接取消其非终态 Faker 任务，即使无法关闭他人的 Worker 工具会话；任务 DB 状态可变为 CANCEL，而原工具写线程是否继续取决于通用取消回调与下次轮询，不能称已可靠停止数据库写入。
- 影响：有控制台角色且知道其他用户 toolSessionId 的调用方可以读取配置；对于状态满足条件的其他用户任务，可以影响其调度暂停/恢复/取消。ID 随机性降低可猜测性，但不替代归属检查。未证明所有运行状态都会立即暂停或停止底层写线程。
- 建议：工具会话和异步任务归属在变更前统一校验，not-found/非本人应拒绝；所有按 bizId 的管理接口带 uid/tenant 范围。验证 A 用户操作 B 用户配置、暂停、恢复、关闭/取消均不改变 DB 状态/不发 worker 命令，A 操作本人仍成功。取消结果须与实际写线程终态对账。
- 依据：FakerController.java:126-176；FakerServiceImpl.java:317-340；ToolsServiceImpl.java:140-165；AsyncTaskServiceServiceImpl.java:142-168；DmExecAsyncTaskMapper.xml:118-127；AsyncTaskServiceImpl.pauseTask/resumeTask/cancelTask；FakerAsyncTask.executeTask。静态确认，未调用他人任务。

## F-59 [P1 条件性事务完整性缺陷] 模拟写入批次失败被吞，事务模式仍可能提交部分数据

- 执行链：WriteWorker.doEvent 捕获 BatchUpdateException 后仅记录失败/计数，不重新抛出，外层 doBatch 的 ignoreError 策略因此收不到这类异常；doWorker 随后正常 con.commit()。同时 doWorker 无 rollback 分支，finally 无条件 con.setAutoCommit(true)，其他异常下也不能保证回滚已执行写入。
- 影响：用户启用 transaction 且关闭 ignoreErrors 时，批内重复键/约束失败仍可能被忽略。在 MySQL InnoDB 等单语句失败不必使整个事务回滚的路径，批内成功语句会提交，违背事务批次失败应回滚的预期。PG 错误后的事务状态及驱动批重写行为不同，不能声称同样部分提交，但仍需处理失败传播、回滚和统计一致性。
- 建议：批处理错误先按明确策略传播并 rollback；只有已确认允许提交的批次才 commit。恢复 autoCommit 前必须完成事务终态处理；提交前的 executeBatch 计数不能当作已持久化成功数。
- 验证：MySQL/PG 各测试批次中间重复键、非忽略错误、明确忽略错误、commit 断线；核对实际行数、任务失败/完成状态和成功计数。注意 MySQL rewriteBatchedStatements/PG reWriteBatchedInserts 开关差异。
- 依据：`plus-faker/.../engine/WriteWorker.java:148-165,183-190,229-244`。异常传播与无 rollback 已静态确认，未做数据库事务故障注入。

## F-60 [P2 条件性恢复竞态] 模拟任务先启动新线程再进入 RUNNING

- 执行链：FakerEngine.resume 将 PAUSE CAS 为 WAITING_RESUME，调用 waitThreadStart 启动 producer/writer/logger 后，才 set RUNNING。三种 worker 的 testContinue 都调用 isExitSignal，而后者对除 RUNNING 外的任何状态返回 true。先获得执行机会的 worker 会在 WAITING_RESUME 阶段退出；其 finally.stop(false) 在该中间态无法转移状态，调用方随后仍可返回恢复成功并置 RUNNING。
- 影响：恢复后可能没有足够的生产/写入线程，任务停滞；若退出清理与 RUNNING 发布交错，还可能立即转为 COMPLETE，未完成目标却被上层视为完成。触发取决于线程与连接建立时序，不是每次恢复必现。
- 建议：为恢复建立明确的启动屏障，在 worker 检查退出条件前发布可运行状态，并在启动失败时收敛失败状态；不能将 WAITING_RESUME 当作正常退出条件。验证暂停后快速连接、逐个线程放行、全部线程提前运行、启动失败和并发关闭。
- 依据：`FakerEngine.java:79-80,117-138,141-174`；ProducerWorker/WriteWorker/LogWorker 的 testContinue 和 finally。未运行并发测试；插件测试中未检索到 pause/resume 专项用例。

## F-61 [P2 确认数量约束缺陷] FULL 模式整批执行可超过目标行数

- 执行链：FakerTools 把每表 total 存入 acceptTotal；FakerTable.buildInsert 只拒绝 total==0，不将生成批次裁剪至剩余额度。ConditionForFull.testIgnore 对每条待 addBatch 的事件仅比较已记录成功数；这一计数直到 executeBatch 结束才更新。一次批内检查全部看到旧值，因此临近目标时仍提交整批。多 writer 又没有统一额度预留。
- 触发例：单表目标 1 行、单 writer、正常批次生成多条 INSERT，所有条目在成功计数仍为 0 时通过检查，整批写入超过 1 行；不依赖线程竞争即可发生。多线程会扩大超额。
- 建议：按每表剩余数量原子分配写入额度，按已确认提交的记录数结算；失败回退额度需要遵循事务实际结果。验证 total=1、小于批大小、非整批倍数、并发 writer、失败重试及取消。
- 依据：`ConditionForFull.testContinue/testIgnore`；`FakerTools.createCondition`；`FakerTable.java:159-166`；`FakerRepository.java:81-108`；`WriteWorker.java:199-244`；`FakerMonitor.java:152-162`。静态时序推演，未写入验证。

## F-62 [P2 确认事件丢弃] writer 只执行队列批次前 200 项，尾部未处理

- 执行链：FakerRepository.generator 将 randomOpsCountPerTrans 次生成的列表直接合并为一个 events；默认配置每次最多约 50 条、每事务最多约 10 次操作，允许总长度超过 200。EventQueue.tryPoll 移除整份列表；WriteWorker.doEvent 用 Math.min(batch.size(), MAX_BATCH=200) 限定循环，结束后没有对尾部继续分批或重新入队。
- 影响：已生成的随机/序列数据被静默丢弃，不能保持生成数与提交数对应；FULL 模式可能通过再次生成达到目标，但不会补回原有事件，INCREMENT 模式同样丢弃尾部。不能将此结论直接等同于最终一定少于目标行数，F-61 是另一问题。
- 建议：消费整批并按上限循环分段，或在生产端限制单个队列批次，保证每个事件只有明确的成功/失败/取消结果。验证 199/200/201、500 条事件和中途失败时的事件守恒。
- 依据：`FakerRepository.java:81-93`；`FakerEngineConfig.java:93-97,113-122`；`EventQueue.tryPoll()`；`WriteWorker.java:194-245`。未执行压力/数据库测试。

## F-63 [P1 条件性错误写入] 合并批次中不同 SQL 模板被当作首条模板执行

- 执行链：FakerRepository.generator 多次调用 generatorOps，将同表同操作类型的多批 BoundQuery 合并；InsertAction.getInsertCols 和 UpdateAction.getSetColumns/getWhereColumns 在随机列策略下每次调用可能选不同列。WriteWorker.doEvent 虽逐事件读取 sqlString，却仅 i==0 时 prepareStatement；后续条目不比较 SQL 模板，只按自身 args 重新绑定到第一条 SQL。
- 影响：不同模板参数数量相同时，后续值可能写进第一模板的错误列/匹配错误条件；参数数量不同时可报越界或残留前一项参数。已有“单次 generatorAction 使用相同模板”的约束不能证明多次合并后仍同模板。默认 FullCol/固定条件路径不一定触发，风险限定于实际启用的随机列/模板变化策略。
- 建议：按 SQL 模板与参数布局分组并分别 prepare，或在模板变化时 flush 当前 batch，不能只按表名/操作类型复用。构造两个等参数数但列不同的 INSERT/UPDATE，再构造参数数不同的模板，验证最终值与每个 BoundQuery 一致。
- 依据：`FakerRepository.java:81-108`；`InsertAction.generatorAction/getInsertCols/buildAction`；`UpdateAction.generatorAction/getSetColumns/getWhereColumns`；`WriteWorker.java:201-223`。静态链路确认模板变化可能，未运行随机生成/写入测试。

## F-64 [P2 确认构建参数契约缺陷] package.sh 的 --mirrors 被下层 Docker 脚本拒绝

- 执行链：package.sh 帮助及参数解析声明 --mirrors，并在 run_docker_build 将它传给 build-docker.sh；后者 case 仅接受 --platform 和 help，其余参数一律 unknown argument / exit 1，没有镜像源选择实现。
- 影响：文档化的 `--docker arm64 --mirrors`（以及其他架构加该选项）在真正构建前必然失败。没有运行该命令，以避免触发构建/清理。
- 建议：同步实现参数传递和 Dockerfile 源选择，或明确移除不支持的选项/文档；用不调用 Docker 的参数解析检查和隔离环境构建验证，覆盖有无 --mirrors 与两个架构。
- 依据：`package/package.sh:35-44,90,133`；`package/docker/build-docker.sh:31-39`。只读确定性分支检查。

## F-65 [P2 条件性平台缺陷] ARM64 镜像携带的 gh-ost 仍为 x86-64

- 证据：pkg/alone 与 pkg/sidecar 的 tgz 任务均从同一个 plus-online-ddl/gh-ost/linux/gh-ost 复制二进制；只读检查 ELF 头前 20 字节确认 e_machine=0x003e（x86-64），不是 AArch64。Docker 构建为 amd64/arm64 使用同一 tgz，不替换工具二进制。GhostExecutor 只检查文件存在/可执行，然后 ProcessBuilder 启动。
- 影响：原生 ARM64 部署且未额外配置 x86 模拟器或替换工具时，在线无锁变更启动会因架构不兼容失败；Java 服务能启动不等于 gh-ost 能运行。不可推断已配置 binfmt 的环境必然失败。
- 建议：按目标架构打包/校验 gh-ost，或明确将该能力限制为支持架构并在能力检测时告知；在原生 AMD64 与 ARM64 环境分别执行版本探测及隔离库变更验收。
- 依据：`package/pkg/alone/build.gradle` 和 `package/pkg/sidecar/build.gradle` tools/gh-ost 打包段；`package/docker/build-docker.sh:stage_build_contexts/build_service_image`；`GhostExecutor.java:107-108,198-222`；二进制 ELF 头只读输出。未执行二进制或创建镜像。

## F-66 [P1 条件性可用性缺陷] console/alone Java 退出后容器仍靠 tail 保持运行

- 执行链：console/alone entrypoint 调用 startup.sh 后前台 tail -f 日志；startup.sh → catalina.sh do_start 将 JVM 后台启动并立即返回。额外 watcher 只在 restart flag 存在时重启，无标记的崩溃不重启。Dockerfile 未定义 HEALTHCHECK，提供的 K8s manifest 未定义 liveness/readiness probe。
- 影响：JVM 启动失败或运行时退出、日志文件仍存在时，tail 继续运行，容器退出重启策略不会触发；服务实际不可用但容器仍运行，K8s 没有就绪探针还可能继续路由请求。sidecar 有独立 checker，不能直接把本项同样套到 sidecar。
- 建议：主 JVM/受控 supervisor 的退出与容器退出码关联，补充就绪/存活探针并区分初始化、重启请求与崩溃；停止时向 JVM 转发信号、等待退出，alone 再有序停止内嵌 MySQL。验证启动错误、JVM 意外退出、正常升级重启和 SIGTERM。
- 依据：`package/docker/shared/console/init.sh` 与 `shared/alone/init.sh` 末尾；`package/pkg/bin/startup.sh`；`catalina.sh:210-221,254-270`；console/alone Dockerfile 和 docker/k8s 模板。只读检查，无进程终止或容器操作。

## F-67 [P1 确认初始化授权边界缺陷] 正常运行模式仍注册初始化写接口且普通登录用户可进入

- 注册证据：alone/console 的 FullAppConfig 都扫描 com.clougence.clouddm.init，仅排除 InitApplication 本类与 init.boot 包，没有排除 InitController；InitController 无 @Profile/条件注册/运行状态保护，applyConfig 使用 AuthStrategy.Ignore。
- 鉴权语义：正式模式 JwtManager 仍要求有效 JWT、用户存在且未禁用、accessKey 有效；但通过登录检查后 testAuth 对 Ignore 直接返回 true，不要求管理员角色。不能把正式模式误报为匿名可调用。
- 写入链：applyConfig 未在服务端核验系统必须处于 Initial/Upgrade；默认 install 分支写配置、检查现有数据库、运行迁移；只要提供非空管理员 account/email/password，就调用 updateAdminUser，不受 bootstrapAdmin 是否为 true 限制。该方法按固定管理员 UID 更新已有管理员密码、账号并启用本地登录，之后申请重启。
- 影响：正常运行中普通已登录账号可进入初始化配置/管理员重设流程；数据库连接、配置目录权限或迁移异常可能阻断具体请求，但不存在管理员授权边界。InitApplication 模式甚至未加载正式 JWT 配置，而启动器在待升级/DB 连接失败时也进入该模式，进一步扩大维护窗口风险。
- 建议：初始化控制器只在受控安装模式注册；已安装实例的升级/修复需独立管理员认证或一次性本地维护凭据。服务层校验安装状态和允许动作，禁止以 install 分支无条件重置现有管理员。
- 验证：正式模式普通登录用户与匿名请求均不能进入 applyConfig；安装完成后不再注册/允许 bootstrap 写；待升级和数据库短暂不可达时不能打开无保护管理员重设入口。只做静态检查，未调用接口、更改账户或重启。
- 依据：两个 `boot/.../config/FullAppConfig.java` ComponentScan；`InitController.applyConfig`；`JwtManager.java:106-125,194-245,270`；`SysInitService.java:178-190,242-299,440-490`；两个 launcher 的 Ready/其他状态分支；InitApplication 的 component scan。

## F-68 [P1 确认敏感配置返回] defaultConfig 返回运行时数据库密码与 JWT secret

- 执行链：InitController.defaultConfig 调用 SysInitDefService.loadInitFieldDefs；后者加载运行时 classpath 配置（发行包 app.conf 将 conf 放入 classpath），按 init-fields.json 的键读取当前值并原样赋给 InitFieldDef.defaultValue。schema 包括数据库密码和 jwt.secret；inputType=password 只影响 UI，不改变 JSON 序列化，模型没有脱敏处理。
- 可访问范围：受 F-67 的注册/角色策略影响，正式模式普通有效登录账号可调用；初始化模式不加载该 JWT 拦截链。未读取用户实际运行凭证，证据仅为源码加载/返回路径，不在审查文件复制密钥。
- 影响：数据库连接密码与签名密钥可通过配置定义接口暴露给不具备系统管理权限的用户；并非仅返回空白安装模板。即使后续限制写入接口，配置读接口也必须独立修正。
- 建议：不向客户端回传现有 secret/password；使用已配置标记和仅写更新语义，限制配置定义/修改接口的模式与权限。验证返回对象里没有明文默认值，保留旧值/明确替换/清空三种操作有清晰协议。
- 依据：`SysInitDefService.loadInitFieldDefs/loadDefaultConfigProperties/loadRuntimeProperties`；`config/init-fields.json`；`InitFieldDef`；`package/pkg/alone/app.conf`、`console/app.conf`；`ResourcesUtils.java:80-94`。静态确认，未发送取配置请求。

## F-69 [P2 确认配置保真缺陷] 初始化直接拼接 properties 值，未做格式编码

- 执行链：replaceConfigLines 将请求值直接写为 key + '=' + newValue，Files.write 使用 UTF-8；重读 ResourcesUtils.getProperty 使用 Properties.load(InputStream)。反斜杠在 properties 中有转义语义，换行可引入新配置行，非 ASCII 原样 UTF-8 字节又会按 Properties InputStream 的 ISO-8859-1 规则解读。
- 影响：包含反斜杠/非 ASCII 的合法数据库密码可能测试连接成功但持久化后改变；带换行的输入可突破单字段边界形成额外配置项。写文件还在数据库检查/迁移前发生，失败不会恢复旧文件。无需声称能注入任意有效 Spring 配置；确认的是格式编码与输入边界缺失。
- 建议：统一属性读写编码/转义，对单行字段拒绝 CR/LF；先验证候选配置，成功后原子替换并保留可恢复旧配置。测试反斜杠、Unicode、首尾空格、CR/LF、既有配置写失败/DB 验证失败与重启后的值一致性。
- 依据：`SysInitService.replaceConfigLines`（338-381 附近）及 applyInitConfig/upgradeSystem 调用顺序；`ResourcesUtils.java:80-87`。静态格式语义推演，未写实际运行配置。

## F-70 [P1 条件性认证绕过] LDAP 用户空密码未在 bind 前拒绝

- 执行链：LoginFO.password 无非空约束；LoginServiceImpl.loginByProvider 将 Sm2Utils.decrypt 的返回值直接传给 provider。decrypt 对空串返回空串；LDAP/AD 共用 BaseLoginProviderSpi.authLogin，先以服务账号查用户并映射资料，再把用户 DN 和 password 放入 simple bind 环境，以 InitialDirContext 创建成功判断认证成功，没有先拒绝空密码。ConfigHelper 检查的是服务账号配置密码，不能覆盖用户输入密码。
- 触发前提：目录服务/JNDI 对非空 DN + 空密码允许 unauthenticated/anonymous bind，且服务账号可查询该用户。若服务器明确拒绝此绑定，风险被服务器策略阻断，不能宣称所有 LDAP/AD 部署必然可利用。平台本地禁用/锁定和 MFA 在后续仍可能阻断最终登录。
- 影响：匿名 bind 成功可能被当成此前搜索到的用户通过口令验证，破坏密码认证步骤。
- 建议：在 LDAP/AD 认证入口独立拒绝 null/空密码，并保留目录端禁止 unauthenticated bind 的配置要求；不能依赖前端必填校验。验证空字符串、缺失密码、合法密码、错误密码，以及允许/禁止匿名 bind 两种目录策略；若启用 MFA 还应验证它不会掩盖密码步骤的缺陷。
- 依据：`LoginFO.password`；`LoginServiceImpl.java:208-223`；`Sm2Utils.decrypt`；`BaseLoginProviderSpi.java:64-95,134-142`。静态输入路径确认，未连接目录服务或尝试登录。

## F-71 [P1 条件性凭证传输风险] LDAP/AD 固定使用非 TLS simple bind

- 执行链：LoginProviderSpiForLdap.loginCtx 直接拼接 ldap://host:port；AD extractLdapUrl 对默认主机及 NetBIOS 路由也固定 ldap://。环境使用 SECURITY_AUTHENTICATION=simple；BaseLoginProviderSpi 搜索使用服务账号密码，authenticate 使用最终用户密码。该插件未设置 SSL security protocol，也未建立 StartTLS；仅把端口改成 636 不会把 ldap:// 变成 TLS。
- 影响：直接连接目录服务器时服务账号和用户口令通过未加密 LDAP 传输，可被可观察链路的主体获取；要求 TLS/signing 的企业目录也可能拒绝连接。部署方若额外使用受控 TLS 隧道等保护，需要单独评估，不能将其保护归于本插件。浏览器到应用的 SM2 加密不保护应用到目录服务器这段链路。
- 建议：提供 LDAPS 或显式 StartTLS 配置，验证证书与主机名，TLS 失败不回退明文；测试可信/不可信证书、错误主机名、过期证书及服务端强制加密策略。
- 依据：`LoginProviderSpiForLdap.java:113-132`；`LoginProviderSpiForAd.java:114-151`；`BaseLoginProviderSpi.authenticate/search/findSingleSearchResult`。未抓包或连接实际目录，确认为源码固定明文协议的条件性风险。

## F-72 [P1 确认再次验密契约缺陷] LDAP 查无用户被联系方式修改流程当作密码验证成功

- 执行链：RdpUserServiceImpl.checkPassword 对外部账号使用 userDO.username（显示名称）作为 loginAccount，而不是 bindAccount/稳定外部身份。username 可由当前登录用户通过 updateUserName 修改。LDAP/AD 共用 BaseLoginProviderSpi 在 queryUser 返回 null 时返回 LoginResponse(null, true)，没有执行 authenticate；checkPassword 仅返回 !isSuccess，未检查 loginUser 非空，也未验证返回身份属于当前用户。邮箱/手机号修改在返回 false 时继续更新。
- 影响：已持有 LDAP/AD 账号有效会话的调用方，在显示名称不对应目录账号时，无需通过当前目录密码验证即可修改自己的联系方式。此结论不依赖允许匿名 bind，区别于 F-70；也不是未登录修改任意用户。普通 loginByProvider 明确拒绝 loginUser==null，因此本项不扩张到正常登录入口。
- 建议：再次验密使用受信任的外部绑定身份，要求 success 且用户非空、稳定身份匹配；显示名称不参与认证寻址。不存在/被删除/改名账号均失败关闭。验证显示名不同于登录名、修改显示名、目录账号删除、错误密码、返回其他身份以及正常本人密码。
- 依据：`RdpUserController.java:393-407,456-501`；`RdpUserServiceImpl.java:361-369,382-391,423-468`；`BaseLoginProviderSpi.java:79-89`；对照 `LoginServiceImpl.loginByProvider` 的 loginData==null 判断。未调用修改接口或连接 LDAP。

## F-73 [P2 确认一次性凭据消费缺陷] SSO state/临时 token 先查询后删除且读取不校验过期

- 执行链：CsrfTokenServiceImpl.pullToken 先 queryByToken，再 deleteByToken，直接返回先前读取对象；无事务行锁/CAS、无删除行数判断。两个请求可同时读到同一对象，再分别删除并都获得 token 内容。查询 mapper 仅按 token，不检查时间；5 分钟有效期只靠每分钟清理 gmt_modified 实现，清理延迟/失败时过期记录仍可读取。
- 使用点：CallbackController.auth 消费 state；LoginServiceImpl.loginByProvider 消费临时 token 获取 provider accessToken。OAuth code 本身可能一次性，不能据此声称并发 state 消费必然完成两次登录；但临时 token 的本地一次性和到期约束已不成立。
- 建议：按时间条件与使用状态原子消费，只允许一个调用者取得有效凭据；清理任务仅做存储回收。明确 state 与注册临时 token 的用途和有效期。验证并发两次读取、到期未清理、清理失败、重复回调及失败恢复时凭据不能被意外复活。
- 依据：`CsrfTokenServiceImpl.java:50-74`；`DmAuthCsrfTokenMapper.xml:queryByToken/deleteByToken/deleteBeforeTime`；`CallbackController.auth`；`LoginServiceImpl.java:216-223`。静态并发/过期路径推演，未调用回调或运行并发测试。

## F-74 [P1 条件性登录 CSRF] SSO state 未绑定发起浏览器

- 执行链：DmHomeController.requestJumpUrl 生成随机 state 并仅保存 jumpUrl；DmAuthCsrfTokenDO 没有浏览器会话关联。CallbackController.auth 只按请求 state 从全局表取记录，不对 cookie/浏览器会话做绑定核验，之后交换 code 并给当前响应浏览器设置登录 cookie。
- 触发前提：攻击者有可用 SSO 身份，能在回调消费前取得自己流程的有效 code/state，并诱导另一浏览器访问该回调。目标账号若需要 MFA，仍进入 MFA，不声称绕过第二因素。
- 影响：另一浏览器可能被登录到攻击者的账号（login CSRF/会话替换）；不是把攻击者登录到受害者账号。随机性和一次性不能替代对发起浏览器的绑定。
- 建议：state 与发起浏览器的临时会话及 provider/用途绑定、短期原子消费；授权码流程结合 PKCE。验证浏览器 A 发起、B 回调必须失败，A 正常回调成功，过期/重复回调拒绝。
- 依据：`DmHomeController.java:203-237`；`DmAuthCsrfTokenDO`；`CsrfTokenServiceImpl.storeJumpUrl/pullToken`；`CallbackController.java:137-173,195-258,329-345`。静态确认缺少浏览器关联，未发起外部登录或回调。

## F-75 [P2 确认验证路径不一致] OIDC 已保存 ID Token 复用分支不重新验证

- 执行链：OidcLoginProviderSpi.authLogin 在 accessToken 为空时调用 fetchIdToken（会验证签名/issuer）；非空时直接调用 fetchUserInfo，后者仅 JWT.decode。平台注册补充流程从临时 token 表取已保存 ID Token 后进入该分支，返回后可能签发新的平台会话。
- 影响：ID Token 在首次验证后过期，仍可在本地注册临时 token 可用期间被复用。与 F-73 清理依赖叠加时可延长窗口。LoginFO.accessToken 有 JsonIgnore，未发现外部可直接提交任意 ID Token 的入口，因此不报告任意伪造 token 登录。
- 建议：在唯一认证边界统一验证所有 ID Token，包括签名、issuer、audience、必需时效字段与本次流程关联；不要只在授权码交换中校验。验证已存 token 过期、错误 issuer/audience、签名错误以及正常注册补充。
- 依据：`OidcLoginProviderSpi.java:152-164`；`OidcApi.java:165-170,185-190`；`LoginServiceImpl.java:216-223,235-265`；`LoginFO.accessToken`。未调用 IdP，未生成/提交伪造凭据。

## F-76 [P2 确认轮换兼容缺陷] OIDC JWKS 只在启动加载，新签名 key 无刷新路径

- 执行链：OidcClient 构造时调用 initWellKnown，加载 JWKS 到 OidcIdTokenVerifier 的 HashMap；verify 根据 kid 查表，RSA/EC 分支直接访问 jwk.getPublicKey。未找到定时刷新、缓存到期或未知 kid 时重新拉取逻辑；provider start 对已启动 client 直接返回，不重新初始化。
- 影响：IdP 正常轮换到新 kid 后，新登录被拒绝，直到 provider 被停止重启/应用重建客户端；未知 kid 在当前实现表现为空对象异常，而不是触发有界刷新。验证器还只接收 use=sig 的 JWK，对省略该可选字段的签名公钥兼容性需另测。
- 建议：实现有超时与限流的 JWKS 刷新，未知 kid 有界刷新一次；轮换过渡期保留适当旧 key，拒绝仍未知的 key。测试旧/新 key 并存、新 kid 首次出现、JWKS 服务失败和并发未知 kid。
- 依据：`OidcClient.java:35-39`；`OidcApi.initWellKnown`；`OidcIdTokenVerifier.java:43-74`；`OidcLoginProviderSpi.start`。静态生命周期检查，未测试真实 key 轮换。

## F-77 [P1 条件性恢复缺陷] 钉钉桥接 STARTING 持久化后崩溃无法自动或手动恢复

- 执行链：DingBridgeOutboundService.doCreateAttempt 的阶段①在 REQUIRES_NEW 事务提交 STARTING，阶段②调用桥接 HTTP，阶段③回写 STARTED/FAILED。进程在阶段①提交后、阶段③完成前退出，不会执行 catch 的尽力失败回写。retryFailedOutbounds 的 mapper 只选择 FAILED，reissueFlow 对 STARTING 一律拒绝；未找到 STARTING 租约超时回收、启动恢复或对账路径。claim 还主动保持 gmt_modified 不变，不能据该字段可靠识别发送开始时间。
- 影响：若崩溃发生在 HTTP 请求发出前，审批流程未创建且本地一直显示发起中；若桥接已创建但结果丢失，则状态不明，需要查询桥接后恢复。外部桥接可能有主动拉取能力，但不构成本仓 outbound 状态机的已实现恢复证明。
- 建议：独立持久化 attempt/lease 时间和标识；过期 STARTING 先按业务幂等键查询桥接，再决定补发或回填。保留多 console 防并发约束，不能简单无条件改回 FAILED。
- 验证：在 claim 提交后、发送前、桥接成功后、本地回写前逐点中断并重启，证明流程不丢且不重复；手动恢复应能核对未知状态而不是永久拒绝。现有 reissue_starting_throwsInFlight 测试仅覆盖活跃在途拒绝，不覆盖进程已死。
- 依据：`DingBridgeOutboundService.doCreateAttempt/prepareAndClaim/retryFailedOutbounds/reissueFlow`；`DmApprovalMapper.xml:173-239,279-296`；`DingBridgeSweepRetryTest.reissue_starting_throwsInFlight`。静态崩溃窗口推演，未杀进程或发送桥接请求。

## F-78 [P2 确认响应契约缺陷] 桥接创建流程缺少 flowId 仍记 STARTED

- 执行链：DingBridgeClient.toFlowResult 对任意可反序列化的 2xx JSON 对象返回 ok，即便 flowId 为 null/空白；doCreateAttempt 无条件 markOutboundStarted，只在非空时回填 identity。BridgeCreateResponse 文档约定创建返回 flowId，但没有校验必需字段。
- 影响：桥接误返回空对象/不匹配响应时，本地进入 STARTED、停止重试且拒绝手动重发；identity 为空时 notifyCancelFlow 又直接跳过撤销。不能把 HTTP 2xx 等同于已创建可追踪审批实例。
- 建议：区分 create/cancel 响应契约；create 必须带有效 flowId 或通过查询确认实例，缺失视为协议失败/结果未知并提供对账恢复。cancel 的 404 幂等成功可保留。
- 测试证据：DingBridgeOutboundServiceTest.success_blankFlowId_noIdentityWrite 当前明确断言空 flowId 仍 markOutboundStarted，属于测试固化缺陷，不是完全没有测试。应补空对象、空白 flowId、合法重复响应和取消路径的语义断言。
- 依据：`DingBridgeClient.toFlowResult`；`BridgeCreateResponse`；`DingBridgeOutboundService.doCreateAttempt/notifyCancelFlow/reissueFlow`；`DingBridgeOutboundServiceTest.java:455-463`。未调用桥接服务。

## F-79 [P1 条件性命令替换风险] Open API 签名未绑定 HTTP 方法和接口路径

- 执行链：OpenApiSessionManager 仅把 SignatureMethod、SignatureNonce、AccessKeyId、Timestamp、BodyDigest 放入签名输入，OpenApiSigner 未包含请求方法/URI/业务 query 参数。DbChangeOpenApi 的 approve/reject/cancel 使用同一 DbChangeTicketCommandFO，操作含义由 URL 决定。
- 影响：能够获得有效签名请求的主体在时间窗内保持 body/签名字段不变而改目标接口，验签依然通过；例如同一待审批 External 工单的拒绝命令可被换到批准路径。状态/租户/轮次检查不阻止同一目标在合法状态下的操作替换。前提是获得请求或能在签名后改变路由，不是凭空伪造签名；HTTPS 降低链路窃取风险但不补齐签名语义。
- 建议：签名规范绑定规范化方法、路径、完整业务参数与 body digest，并处理代理路径/编码歧义；新旧签名协议迁移有明确拒绝规则。验证同 body 换 approve/reject/cancel、改方法/业务 query 参数均失败，正常原请求通过。
- 依据：`OpenApiSessionManager.java:101-112`；`OpenApiSigner.composeStringToSign`；`DbChangeOpenApi.ticketApprove/ticketReject/ticketCancel`；`GovOpenApiServiceImpl.java:334-352`。已有 OpenApiSignerTest 覆盖 body/时间篡改，不含路径绑定。未发送签名命令。

## F-80 [P1 确认禁用检查遗漏] 已禁用账号仍可通过 AK/SK 认证

- 执行链：OpenApiSessionManager 获取用户后只检查非 null，验签成功就写 UID/PUID 属性并放行；RdpUserServiceImpl.getUserByAk→queryByAccessKey 只按 access_key 查询，无 disable 条件。父账号也只读取 UID，没有禁用检查。子账号禁用的更新路径没有同时轮换 AK/SK。
- 影响：仍持有有效 AK/SK 的禁用账号可以通过 API 身份验证；已核对的 approve/reject/cancel 服务链只校验工单归属、状态、通道/轮次，没有补查调用用户禁用状态。禁用网页登录不等于撤销 API 访问。不是声称能越过工单租户校验。
- 建议：认证层统一检查调用账号及所属主账号状态，配套凭据撤销/缓存失效；禁用后直接拒绝，不能要求运维额外记得重置密钥。验证禁用子账号、禁用主账号、重新启用及密钥轮换。
- 依据：`OpenApiSessionManager.preHandle`；`RdpUserServiceImpl.java:1012-1018,875-884`；`DmAuthUserMapper.xml:355-362`；`GovOpenApiServiceImpl.resolveTicketForCommand`。静态确认，未使用实际凭据。
- MCP 扩展：McpSessionManager 同样仅检查 getUserByAk 返回非 null，没有检查用户/主账号禁用状态，复用同一缺陷根因；MCP 默认开关为 false，启用后才进入工具逻辑，且当前 tools/call 的内部转发另受 F-89 阻断。不能把认证通过直接描述为数据库操作成功。

## F-81 [P1 条件性拒绝服务风险] Open API 在鉴权前无界缓存请求体

- 执行链：最高优先级 OpenApiBodyCachingFilter 在拦截器验签前创建 CachedBodyHttpServletRequest；构造函数调用 request.getInputStream().readAllBytes()，没有计数上限、流式 digest 或 Content-Length/实际读取限制。匿名/无签名请求也先走该逻辑。
- 影响：直连服务或代理未设置足够严格 JSON body 限制时，大请求/并发请求可先占用大量堆内存，再因认证失败被拒绝。已看到的 multipart.max-request-size 只约束 multipart，不能视为普通 JSON readAllBytes 的上限。未做内存/网络压力复现。
- 建议：缓存前检查声明长度，并在实际读取时实施硬上限（覆盖 chunked/伪报长度），超限返回 413；摘要与缓存按受控大小处理。验证无鉴权大 JSON、chunked 超限、并发请求和合法最大 SQL 请求。
- 依据：`WebConfigurer.dmOpenApiBodyCachingFilterRegistration`；`OpenApiBodyCachingFilter.doFilter`；`CachedBodyHttpServletRequest` 构造函数。部署代理的实际限制未知，故列条件性风险。

## F-82 [P1 条件性执行恢复缺陷] 确认状态提交与内存任务派发之间存在不可恢复窗口

- 执行链：confirmTicketBySystem（外部 execute 命令使用）先在 TransactionTemplate 内锁工单、将 WAIT_CONFIRM 改成 WAIT_EXEC，再 submitControlTask 到本地 ThreadPoolExecutor。人工 confirmTicket 顺序相同。队列拒绝有 restoreExecutionConfirmation，但进程在状态提交后、任务入队/运行前退出时不经过补偿；待执行 Runnable 与 config/jobBizId 仅存在内存。
- 扫描复核：WAIT_EXEC 扫描调用 handler.executeTicket；ChangeApprovalHandler 无 legacy job 时仅尝试 V2 终态聚合，PENDING groups 不满足 allTerminal 就返回；ProdReleaseApprovalHandler 只调用 recoverReleaseCompletionIfDue，而 release 尚为 APPROVED 时该方法直接返回。GovPipelineScheduler 仅推进 PRE_DDL 且 WAIT_APPROVAL 的单据，不补该 External PROD_DML/生产发布确认窗口。
- 影响：工单停 WAIT_EXEC 但任务根本未创建；外部 execute 再试因要求 WAIT_CONFIRM 被拒绝。手工运维修改状态或其他业务改道不等于自动恢复已实现。不声称已在执行的数据库任务被重复运行。
- 建议：确认与可恢复的执行意图/outbox 在同事务持久化，调度器从持久记录领取；或为 WAIT_EXEC 缺任务建立有锁、带租约与配置快照的恢复流程，核实无已派发副作用后再创建。
- 回归：确认提交后立即退出、排队但未运行时重启、多 console 领取、队列拒绝、任务已派发但回写丢失；断言最终有且只有一套任务或明确可恢复失败。现有测试覆盖拒绝提交/组派发，但未见进程重启持久化验证。
- 依据：`ApprovalControlServiceImpl.java:1207-1220,1399-1418,1434-1487`；`ApprovalTaskScheduler.java:202-222`；`ApprovalTaskProcessor.processWaitExec`；`ChangeApprovalHandler.java:101-145`；`ProdReleaseApprovalHandler.executeTicket`；`AutoExecServiceImpl.java:843-853`；`GovAutoAdvanceServiceImpl.advanceOneTicket`。只读崩溃时序推演。

## F-83 [P2 确认失败汇总缺陷] 生产串行链失败后下游 PENDING 阻止发布进入失败态

- 触发：同一生产库有至少两条按 seq 串行的发布条目，前一条执行失败，或启动时首条被 hash/plan/schema gate 拒绝；后续条目尚为 PENDING，其他数据库链也已无运行任务。
- 执行链：advanceReleaseChainUnderLock 在 stmtSuccess=false 时不派发下一条，随后要求所有 stmt 为 SUCCESS/FAILED 才聚合；PENDING 后继使 allTerminal=false。startExecution 的首条 gate 拒绝后只 continue，尾部 aggregateIfAllTerminal 同样受阻。WAIT_EXEC 的 recoverReleaseCompletionIfDue 也要求 allTerminal，重驱逻辑明确跳过有 FAILED 前序的链。
- 影响：发布已停止推进却长期保持 EXECUTING，审批单无法通过该汇总进入 EXEC_FAIL；需人工重试/退回才能继续，不能把这个状态描述为仍有 SQL 正在运行。不是丢失已执行 SQL 的成功记录。
- 建议：区分正在执行、被失败前序阻塞和未开始；当所有库链均已成功或被失败阻断且无运行体时汇总 PARTIAL_FAILED，保留后继未执行状态供恢复，禁止为凑 allTerminal 伪标执行失败。
- 测试证据：AutoExecReleaseJobCompletionTest.handleReleaseJobCompletion_failure_doesNotChain 已构造 PENDING 后继，但只断言不继续派发；someFailed_aggregatesToPartialFailed 使用全部终态，未覆盖阻塞后继的总态。需覆盖首条 gate 拒绝/中途 SQL 失败、单库/多库并行及重试后恢复。
- 依据：`AutoExecServiceImpl.java:746-779,843-894`、redriveStalledReleaseChains；`ProdReleaseServiceImpl.java:399-452,455-476`；上述测试。静态状态推演，未运行生产任务。

## F-84 [P1 条件性执行顺序缺陷] 手动重试可直接派发同库后继 PENDING 条目

- 执行链：GovReleaseController.retryStmt（主账号/维护员入口）→retryReleaseStmt，允许发布 EXECUTING/PARTIAL_FAILED，允许条目 FAILED、EXECUTING 或 PENDING；对 PENDING 仅检查该条目自己的未完成 job，未查询同库前序是否 SUCCESS 或是否已有其他 EXECUTING 条目，随后通过 hash/plan/schema gate 并直接创建/启动任务。下层 createReleaseStmtJob 与 dispatchFirstReleaseSegment 也没有同库前序守卫。
- 影响：有此操作权限的用户对尚未轮到的 seq=2 调重试，即使 seq=1 仍在运行或已失败，也可能提前/并发执行 seq=2，破坏发布同库串行语义。预检可拒绝部分结构依赖，但不能证明所有 DML 业务顺序无关；构造均能通过 schema gate 的更新即可体现风险。不是未授权用户执行。
- 建议：在 release 行锁保护下核验同库所有前序成功且无其他运行体；仅允许当前恢复点重试。结合实时 job/segment 状态防止人工请求与回调自动派发竞争。
- 验证：seq=1 EXECUTING/FAILED/PENDING 时重试 seq=2 均拒绝，seq=1 SUCCESS 且链无活跃任务时才允许；多库之间保持可并行，重复点击与回调竞争不生成重复任务。
- 依据：`GovReleaseController.java:113-119`；`ProdReleaseServiceImpl.java:490-605`；`AutoExecServiceImpl.createReleaseStmtJob`；`ReleaseSegmentService.java:137-159`；对照 redriveStalledReleaseChains 的 predecessorsAllSuccess 守卫。静态路径确认，未调用重试接口。

## F-85 [P1 条件性 worker 越权] 作业上报与心跳未核验作业所属 worker

- 执行链：ExecJobRServiceProvider.reportMessage/reportActiveJobs 仅调用 checkAccessKey 确认身份中的 worker 和账号有归属关系，未比较目标 job.worker_seq_number 与上报者 WSN。消息按 jobId/queryId 更新状态，心跳 mapper 按 id IN 列表更新时间，无 WSN 条件。相对地，startJob 的 SQL 和 readPackage 明确核验了 worker_seq_number。
- 影响：可调用该 RPC 的有效 worker 若被攻陷或发送错误任务 ID，可对其他 worker 的活跃作业伪报完成/失败、刷新心跳掩盖失联；JOB_FINISH 可进一步触发发布链推进。身份和传输层认证仍存在，不是普通网页用户或匿名互联网请求可直接调用。
- 建议：上报入口逐消息解析所属 job并绑定认证连接/身份 WSN；task-only queryId 应先回溯 job 再验证；心跳更新也带所属 worker 条件。附件删除需确认与作业绑定。
- 验证：worker A 对 worker B 的 job/task/heartbeat/attachment 上报零副作用；A 对自己的有效状态转移正常；混合列表中的越权项不得被执行。现有 ExecJobRServiceProviderTest 主要反射调用内部 handler，覆盖重复终态及 task→job 关系，但未覆盖 RPC 的 worker→job 关系。
- 依据：`ExecJobRServiceProvider.java:72-115,138-146,213-286,290-338`；`AbstractBasicProvider.checkAccessKey`；`DmExecAutoJobMapper.xml:114-139`；`ExecJobRServiceProviderTest`。静态边界确认，未发送 RPC。
- 后续扩展到 SQL 审计入口：`SqlAuditRServiceProvider.java:53-70` 同样仅验证身份，不绑定 queryId/sessionId。`AuditServiceImpl.java:137-188` 对 SQL_START 直接按 queryId 修改 sessionId/workSeqNumber，对 SQL_END 按 queryId 更新结果，对 COMMIT/ROLLBACK 按 sessionId 批量改状态；`DmExecSqlAuditMapper.xml:98-164` 无上报 WSN/租户/原 session 条件。可调用 RPC 的有效 worker 在获知其他对象 ID 后，可伪造其待执行/执行中 SQL 的状态和会话关联，或确认/回滚其他会话的 WAIT_CONFIRM 审计；状态谓词仍限制可更新的行，不能描述为任意改写所有终态。SUCCESS 消息还可能触发目标数据源的元数据缓存回调。补充验收 worker A 对 B 的 START/END/COMMIT/ROLLBACK 零副作用，混合批次与未知 ID 明确拒绝。未发送审计 RPC，本根因不另编号。

## F-86 [P1 条件性事务/资源滞留] 自动执行消息上报无限重试阻止暂停和连接释放

- 执行链：AutoExecJob.sendMessage(immediately=true) 在 while(true) 内 reportMessage，异常仅 sleep(5000) 后重试，既不检查 pauseRequested，也无期限/持久重试队列；ThreadUtils.sleep(Number) 捕获中断返回 false，但调用处忽略返回值。taskStart 在每条 SQL 前同步发送，会附带此前待发送的 TASK_WAIT_CONFIRM 等消息；jobWrap 的事务包裹整个执行循环。
- 影响：console 持续断连/拒绝消息时，执行线程停在报告循环。事务模式若前一条 SQL 已完成但未 commit，连接/锁会随之长期占用；暂停只设置标记，在两条语句之间 session.isExecuting=false 时不触发 cancel，无法退出该报告循环。run 的 finally 关闭会话和 manager 的 map.remove 只有返回后才执行。终态报告失败也会占住线程/连接。
- 建议：把可靠上报与数据库会话生命周期分离，明确持久消息重试、报告结果未知和暂停的退出策略；到达操作级超时应安全结束/回滚仍可确定的事务并释放资源，不能简单重跑已提交 SQL。
- 验证：多语句事务第 1 条后上报失败、最终提交后终态报告失败、暂停/关闭、RPC 恢复、永久拒绝消息；核对锁/连接/线程归零与任务结果不重复。当前 sidecar 未发现 src/test 目录，本轮未做断网或 JDBC 测试。
- 依据：`AutoExecJob.java:259-300,333,426-440` 与 pause/run finally；`AutoExecJobManagerImpl.submit/stop`；`ThreadUtils.java:62-75`。静态循环与资源范围确认。

## F-87 [P1 条件性执行误报] 查询前置 hook 或多结果推进失败未通过结果协议上报

- 执行链：AbstractDsSession.executeQuery 在同一 try 内调用 beforeQueryRequest/execQuery/afterQueryRequest；catch 仅调用 throwQueryRequest 和 triggerFailed，triggerFailed 只清 executing 标记并记日志，不抛出异常、不创建 Error ResultMessage。PgSession.beforeQueryRequest 在事务内调用 setSavepoint，若这里失败，execQuery 根本没有运行，因而没有其内层 Error 消息兜底。PgSession.throwQueryRequest 仅尝试回滚已有保存点。
- 下游：SessionAgent.executeQuery 调用正常返回后仍走 finishAndContinue，After phase 不携带失败；AutoExecJob.jobRunItem 只用 ResultMessage.Error 判断失败，未要求收到成功执行证据。因此 setSavepoint 失败时可能把未执行的 SQL 标为 WAIT_CONFIRM/FINISH。最后是否整单报成功还取决于 commit/后续操作；F-31 可扩大其影响，不重复作为同一根因。
- 2026-10-24 PG 事务重试交错补充：正常执行中的 SQL 异常由 DefaultRdbSession.execQuery 生成 Error ResultMessage，PgSession.throwQueryRequest 随后尝试 rollback(inTxRequestSavepoint)，但 SQLException 被忽略并清掉保存点引用。如果这次回滚失败且连接仍处于不可继续的事务状态，AutoExecJob.jobRunItem 的 RETRY 会提交同一请求；重试前置 setSavepoint 再抛时，恰落入本项无 Error ResultMessage 的缺口。首次 SQL 错误本身已被任务消费并触发重试，不能说“第一轮错误从未上报”；危险在后续轮次不带错误却被当成成功。是否最终任务误报还受 Agent 队列、重试策略、事务提交和连接状态约束，需可控 JDBC/PG 故障注入，未真库复现。保存点成功释放时 releaseSavepoint 的异常同样被忽略，但没有证据表明它必然使后续语句错误，暂不并入同一误报结论。
- 2026-10-24 多结果推进扩展（同一错误结果缺口，不另编号）：RdbSessionSpi.createQueryRequest 默认 fetchMoreResult=true。DefaultRdbSession.handleRs 已完成首个 ResultSet/更新计数后，循环直接调用 Statement.getMoreResults() 和 getUpdateCount()；这两处 SQLException 不在首结果的 catch/ResultMessageBuild 内。异常向外到 AbstractDsSession.executeQuery 的统一 catch，只调用 throwQueryRequest/triggerFailed，不补 Error ResultMessage；SessionAgent.failedAndContinue 也只发 After phase。AutoExecJob.jobRunItem 仅检查 ResultMessage.Error，故在存储过程或多结果执行中若第一结果成功、推进后续结果时连接/驱动报错，可能把不完整执行标记为成功。初次 executeStatement 抛错已有 Error ResultMessage，不能扩大为所有 JDBC 错误被吞；实际可复现性取决于目标数据库/驱动是否在推进阶段报错，未连库验证。回归应为 MySQL 8.0/8.4 与 PG 15/16 注入 getMoreResults/getUpdateCount 异常，比较单结果、首结果成功后错误、后续结果错误、自动任务与在线查询的终态、审计和 JDBC 关闭次数。依据：RdbSessionSpi.java:65-78；DefaultRdbSession.java:278-319,430-463；AbstractDsSession.java:137-179；SessionAgent.java:282-353；AutoExecJob.java:333-369。
- 建议：统一为全部执行阶段的异常生成明确失败终态/向调用方传播，避免只在 JDBC executeStatement 内覆盖错误；清执行标记应在 finally，且错误上报必须先于 After/Done。
- 回归：可控 JDBC 在 setSavepoint 抛错，断言语句未执行、任务失败且无成功审计；同时验证 before/after hook 异常、保存点回滚失败和正常语句错误不会重复发终态。
- 依据：`AbstractDsSession.java:137-179`；`PgSession.java:45-49,72-87`；`SessionAgent.java:282-353`；`AutoExecJob.java:333-369`。静态错误传播确认，未做 JDBC 注入。

## F-88 [P1 条件性事务完整性缺陷] MySQL 整事务回滚后仅重试当前语句

- 前提：启用事务并选择 RETRY（或 SKIP），多条 InnoDB DML 在后续语句遇到使整个事务回滚的死锁；连接仍可用。不是所有 SQL 错误都回滚整个事务，普通单语句错误不应混为一谈。
- 执行链：AutoExecJob.jobWrap 只在组开始关闭 autoCommit，jobRunItem 在每条内部循环中对所有错误统一重试当前 QueryRequest，未识别 SQLState/错误类型、未恢复已回滚的前序语句。MySession 无整事务失败恢复 hook；错误消息在 worker 被转成普通 IllegalStateException。若当前语句后来成功，继续后续 SQL 并 commit，先前成功语句的 TASK_WAIT_CONFIRM 随 TRANSACTION_FINISH 被统一改 FINISH。
- 影响：事务前半段已被数据库回滚，但平台只重试后半段并报告组成功，数据库结果不等于原始事务计划。SKIP 对整事务回滚错误同样不能安全当作仅跳过单条。默认 ErrorStrategy.NONE 的生产发布路径不因本项自动受影响；已确认人工确认的普通/组作业可投递 RETRY 配置。
- 建议：保留结构化 SQLState/错误码并区分单语句失败、整个事务回滚、结果未知；整事务失败应明确失败或按幂等设计重试整个事务，不能沿用单条重试/跳过。
- 验证：MySQL 两会话构造死锁使多语句任务成为牺牲者，核对前序 DML、最终数据库内容和任务状态；对比普通重复键/锁等待超时策略。PG 保存点正常回滚路径单独验收，不把其机制套到 MySQL。未执行并发事务。
- 依据：`AutoExecJob.java:250-300,322-390`；`MySession.beforeQueryRequest`；`AutoExecServiceImpl.createJob/createGroupJob`；`DmExecAutoTaskMapper.xml:76-85`。静态策略与数据库事务语义分析，未真库复现。

## F-89 [P1 确认协议兼容缺陷] MCP 工具调用转发仍使用被 Open API 拒绝的旧签名

- 执行链：McpToolsController.handleToolCall 使用 OpenApiHttpClient.doJsonPost 请求已注册工具的 Open API 地址。客户端 genCommonParams 仅签 AccessKeyId/SignatureMethod/SignatureNonce，不提供 Timestamp/BodyDigest；OpenApiSessionManager 要求两者均非空，缺失即返回 499，且无旧协议兼容分支。
- 影响：开启 MCP 后 initialize/ping/tools/list 可以成功，但 tools/call 转发到本版本正常 Open API 入口时被拒绝，随后包装成 MCP Internal error。外层能列出工具不能证明工具可实际调用。若反向代理/HTTP 路由先失败，会先表现为另一连接错误，不改变签名契约不兼容事实。
- 建议：内部客户端与服务端共用当前签名协议，以实际发送字节计算摘要并包含时间戳及修复 F-79 后的请求语义；禁止为修复调用而重新放开旧签名。验证 initialize→tools/list→只读 tools/call 的完整链，以及摘要/时间篡改拒绝。
- 依据：`McpToolsController.java:158-179`；`OpenApiHttpClient.java:58-71,89-101`；`OpenApiSessionManager.java:69-112`；`DmControllerUrlPrefix`。静态输入契约确定，未发 MCP/Open API 请求。

## F-90 [P1 条件性凭据重放风险] MCP 认证沿用无时间与请求体绑定的三参数签名

- 执行链：McpSessionManager 验签只包含 AccessKeyId、SignatureMethod、SignatureNonce；无时间戳校验、无 nonce 去重、无请求体摘要。MCP method/tool name/arguments 全在请求体，因此改变它们不会改变入口验签结果。
- 影响：持有一次有效 MCP 签名请求的主体，在密钥未轮换前可以重复通过入口认证，并替换 MCP 请求内容；不能声称现版本因此已可执行任意数据库操作，因为 tools/call 还受 F-89 及目标服务权限检查约束。修复 F-89 时若遗漏此入口，将使重放后的请求继续转发。MCP 默认关闭与传输 TLS 是额外部署限制，不提供协议级一次性/请求完整性。
- 建议：统一 MCP 与 Open API 的身份认证、账号状态、请求体/方法/路径绑定和时间窗口，按协议实现 nonce 防重放；测试同凭据变更 tools/call 参数、过期、重复 nonce、密钥轮换及禁用账号。
- 依据：`McpSessionManager.java:45-107`；`McpToolsController.handle`；`McpRequest`；`RootUserConfig.dmEnableMCP`。静态验证范围确认，未生成或复用实际凭据。

## F-91 [P1 确认凭据使用边界缺陷] SSH 只读测试可将已保存密码用于请求指定的新目的地址

- 入口：SshConfigController.testConnection 仅要求 DM_SSH_CHANNEL_READ，接受 sshConfigId 与可覆盖连接参数的 config；校验没有将请求主机、安全配置与已保存记录绑定。正常详情接口确实仅返回 passwordConfigured 等标志，不直接返回密码。
- 执行链：prepareTestConfig 读取已有配置，convertToSshConfigForTest 使用提交的 host/port/username/conFeatures，同时对未提交的 password 回填存储密码。调用者可将严格主机校验设为 false；worker 随后把该密码交给新目的主机的 SSH 认证。代理配置也可覆盖 host/port 并回填旧代理密码，HTTP/SOCKS5 代理认证存在同类目的地址绑定问题。
- 条件与影响：需要登录且具有 SSH 读取权限、有效配置 ID、其中保存可用密码，并有 worker 可达的受控 SSH/代理服务器。接收端可取得提交给它的认证密码；SSH 传输加密不防范目的服务器自身。不是匿名攻击，也不声称公钥认证会把私钥内容发送给服务器。前端只读状态虽不提供编辑控件，但服务端直接请求仍可覆盖。
- 建议：只读测试仅允许服务端加载的完整原配置；覆盖目的地址/认证安全参数必须经过独立授权，不能自动继承旧目的地址的秘密。将 SSH 主机、代理目的地址与凭据使用授权一起约束，不以详情隐藏字段代替凭据使用控制。
- 回归验收：只读角色可测原配置，覆盖主机、端口、代理、校验策略时均在发起网络前拒绝；有写权限的合法新配置可测；未提交密码不得用于未经授权的新目的地址。使用专用测试密码与受控服务器验证，不使用生产凭据。
- 依据：`SshConfigController.java:108-121,140-156`；`SshConfigServiceImpl.java:160-200`；`DmConvertUtils.java:1065-1090,1123-1235`；`SshConnectionManager.java:73-89,107-153`；`frontend/src/views/sshConfig/index.vue:449-459`。仅静态调用链确认，未连接 SSH 或获取实际密码。

## F-92 [P1 条件性主机信任缺陷] 严格校验缺少指纹时先携带凭据连接再自动信任

- 执行链：prepareTestConfig 与 buildStorageConfig 在 strict=true 且 knownHosts 为空时自动 probeKnownHosts；worker 探测调用 openSession(config,false,true)，强制 StrictHostKeyChecking=no，仍装载真实密码/私钥并完成 session.connect，之后才读取服务器 hostKey。返回指纹直接用于后续连接或保存，不要求可信来源校验或显式确认。
- 影响：首次连接/缺少指纹时，能替换 SSH 目标或控制链路的主体可让密码在验证主机身份前被使用，并使其主机密钥被自动信任。并非所有已固定正确指纹的严格连接都绕过校验；公钥认证不等同私钥明文外传。该问题即使操作人有写权限且提交合法目标也存在，与 F-91 的只读参数覆盖不同。
- 权限副作用：只读 testConnection 请求在 config==null 时会 updateById 持久化自动探测的 knownHosts，因而 READ 操作可以修改信任配置；单独的 probeKnownHosts 接口要求 WRITE 并未覆盖这条间接路径。
- 建议：严格模式没有受信任指纹应失败关闭；如需首次信任引导，应在发送用户认证凭据前获取候选指纹，经独立可信渠道或明确授权确认后保存。只读测试不得更新信任存储。
- 回归验收：缺指纹、指纹匹配、指纹不匹配、首次目标被替换、只读测试、合法密钥轮换分别验证；缺/错指纹时服务器不得收到密码认证，数据库不得产生未经授权的 knownHosts 更新。
- 依据：`SshConfigServiceImpl.java:185-197,298-307`；`SshRServiceProvider.java:51-66`；`SshConnectionManager.java:56-93`。静态机制及条件性威胁确认，未进行中间人测试。

## F-93 [P2 确认认证模式契约缺陷] SSH 切换认证类型后旧凭据保留且仍参与认证

- 执行链：前端 handleAuthTypeChange 清空本地秘密字段并置 touched，但 buildPayload 只提交所选认证类型对应字段。保存服务对未提交的旧密码/私钥/口令全部保留；worker 仅校验 authType 非空，不按 PASSWORD/PRIVATE_KEY 分支选择凭据，也未限定 PreferredAuthentications，而是同时 addIdentity 与 setPassword。
- 影响：原密码配置改为私钥配置后，若私钥认证被拒绝而服务器仍允许密码，连接可回退到旧密码成功，界面选择和真实认证方式不一致；反向切换同样可能继续使用旧私钥。已保存的无效旧私钥还会在密码模式下被加载，在密码认证之前导致连接失败。不是声称 SSH 服务端会接受错误密码，而是所选认证方式没有被实现。
- 建议：服务端按 authType 明确装载允许的凭据并限定认证方式；切换时清理不再适用的存储字段，前后端定义一致的“未修改/清空”语义。不要仅依赖前端隐藏输入框。
- 回归验收：PASSWORD→PRIVATE_KEY、PRIVATE_KEY→PASSWORD 双向切换；旧密码可用但新私钥错误时私钥模式必须失败；密码模式不得读取无效旧私钥；检查服务器认证日志与持久化字段，不以测试连接返回成功作为唯一依据。
- 依据：`frontend/src/views/sshConfig/index.vue:554-605`；`SshConfigServiceImpl.java:253-275`；`DmConvertUtils.java:1176-1178`；`SshConnectionManager.java:56-89,241-253`。未连接服务器或执行 UI 测试。

## F-94 [P2 条件性资源耗尽] 远程 SSH 私钥加载无响应大小和总耗时限制

- 执行链：openSession 在建立 SSH 会话前调用 resolvePrivateKey；http(s) 地址通过 URL.openStream→readAllBytes 完整读入堆内存，无体积上限、总下载截止时间或业务取消检查。只读测试可提交 privateKeyData URL，且即使 authType=PASSWORD 也会先走该加载路径。URL目标由Worker侧直接解析和访问，没有看到来源域名/IP/重定向限制，因此该路径同时具备由Worker网络身份发起任意HTTP(S) GET的条件性SSRF/内网探测边界；响应即使最终不是合法私钥，请求副作用和网络探测已经发生。
- 影响：可达地址持续返回大响应时，worker 在校验私钥格式前持续分配内存；缓慢持续返回数据也可能长时间占用调用线程。SSH connectTimeoutMs 在下载之后才使用，不能约束此阶段。
- 已核实部署保护：`package/pkg/bin/setenv.sh:24` 设置 JVM 默认连接 10 秒、读 30 秒超时，因此不将发行包一概描述为“网络无超时”；该超时仍不限制总大小或持续传输的总时长，直接 IDE/其他启动方式是否继承参数需单独确认。try-with-resources 能在方法退出后关闭流，但不能替代读取边界。
- 建议：优先受控密钥存储/上传；如保留远程加载，限定来源、响应字节数、连接/读取/总时限，并支持取消，按认证类型决定是否加载；解析并阻断loopback、RFC1918、link-local、云元数据地址及重定向后的非允许目的，不能只依赖URL前缀。
- 回归验收：正常小密钥、超大 Content-Length、无长度分块响应、慢速持续响应、读取超时/取消；另测loopback/私网/link-local/元数据地址、DNS解析到内网、跨域重定向和允许域名；确认在给定内存和时间预算内失败并释放流/线程，禁止发起不允许目的请求。未发网络请求或进行内存压力测试。
- 依据：`SshConnectionManager.java:59-62,84-89,214-238`；`SshConfigController.testConnection`；`package/pkg/bin/setenv.sh:24`。

## F-95 [P2 确认失败清理缺陷] SSH known_hosts 临时文件仅在连接成功后删除

- 执行链：openSession 在 session.connect 之前 writeKnownHosts 创建临时文件，删除仅放在 connect 成功之后，不在 finally 中。主机密钥不匹配、认证失败、连接超时及代理配置异常等均跳过删除；writeKnownHosts 创建文件后写入失败也无清理。
- 影响：存在已保存 knownHosts 时，反复失败的连接/测试会不断遗留 clouddm-ssh-known-hosts-*.txt，占用临时目录文件数和空间。文件存的是主机公钥，不将其描述为私钥泄露。若连接成功后删除文件自身抛错，已连接 Session 尚未返回，调用方 finally 无法取得并关闭它，另有条件性连接泄漏。
- 已确认其他路径：SshRServiceProvider 会关闭成功返回的 session；SshTunnelManager 端口转发失败会断开 SSH；SessionManagerImpl 注册数据库会话关闭监听以关闭隧道。这些防护不能清理 openSession 未成功返回的资源。
- 建议：以统一 try/finally 管理临时文件，保证任意失败分支关闭尚未移交的 Session；临时文件清理异常不要遮蔽连接原始错误或遗失已连接对象。
- 回归验收：错误指纹、错误密码、超时、非法代理、文件写失败、连接成功后删除失败；逐次核对临时文件与会话/线程计数回到基线，正常成功路径保持可用。
- 依据：`SshConnectionManager.java:65-93,155-179`；`SshRServiceProvider.java:51-96`；`SshTunnelManager.java:34-50`；`SessionManagerImpl.java:145-188`。仅静态异常路径确认，未创建测试连接或临时文件。

## F-96 [P1 条件性连接/事务滞留] 会话关闭前的取消或审计异常阻断底层资源释放

- 执行链：SessionManagerImpl.closeSessionById 先 remove 会话并递减 counter，再调用 SessionAgent.close。后者依次 cancel、未提交时 rollbackSession（写本地审计）、resultBuilder.finished、session.close，没有 finally 保证最后一步；取消连接失败或审计缓存 IOException 会直接跳出，管理器仅记录异常。
- 影响：MySQL/PG 会话有未提交事务且本地审计磁盘写入失败时，底层 JDBC 连接没有关闭，事务/锁可能继续占用；已从 sessionMap 移除，后续按 ID 重试与 idle 清理无法再取得它。存在 SSH 隧道时，隧道关闭依赖底层会话的 close listener，也不会触发。驱动/DB 超时可能最终释放，但不是平台确定性清理。取消失败即使不涉及审计也可进入相同路径。
- 已确认边界：DefaultRdbSession.close 自身有 finally→doClose，DsObject.close 有 CAS；问题在上层没有调用到它们，不是底层缺少所有清理。此前 F-95 仅指 SSH 建连过程中未移交资源，与本项运行会话关闭不同。
- 建议：审计/取消失败不能跳过资源释放；通过 finally 保证底层 close，并保留明确的关闭失败状态/重试所有权，事务结果不确定时不得伪报已回滚。
- 回归验收：MySQL/PG 各准备未提交写入，注入审计缓存写失败、取消连接失败及重复 close；断言 JDBC/隧道/事务锁释放、计数与真实会话一致，审计明确失败或未知而非吞错成功。
- 依据：`SessionManagerImpl.java:223-239,243-270`；`SessionAgent.java:235-251,361-367`；`SidecarSqlNotifyServiceImpl.java:85-90,226-243`；`DefaultRdbSession.java:204-249,346-348`；`DsObject.java:82-109`。静态异常链确认，未故障注入或操作数据库。

## F-97 [P2 条件性并发计数缺陷] 同一会话并发关闭重复扣减全局额度

- 执行链：SessionManagerImpl.closeSessionById 对 ConcurrentHashMap 依次 containsKey→get→remove，再无条件 counter.decrementAndGet；没有使用 remove 返回值确认当前调用者取得关闭所有权。两个关闭请求（或人工关闭与 idle 清理）可同时 get 到同一 agent，再分别 remove/递减。
- 影响：底层 DsObject CAS 能避免重复物理关闭，却不能撤销重复扣减，counter 小于真实会话数甚至为负；createSession 使用 counter.incrementAndGet()>maxSessionCount 限流，可因此突破 worker 全局会话上限。数据源级连接上限是独立约束，本项不声称必然同时突破所有数据库额度。
- 建议：以原子 remove 取得唯一关闭所有权，只有实际移除者释放全局额度；结合 F-96 定义失败关闭资源的计数归属。不同于 F-29 的每数据源 counter map 代际回收竞态。
- 回归验收：用屏障使两个关闭线程在 remove 前均读到同一会话；人工/idle/底层 listener 三种入口交错，断言仅扣一次，下一轮并发建连始终遵守 maxSessionCount。
- 依据：`SessionManagerImpl.java:145-151,174,223-270`；`SessionRServiceProvider.java:98-102`；`DsObject.java:82-109`。静态可达交错，未运行并发测试。

## F-98 [P2 条件性查询停滞] 消费者判空与 running 复位之间漏掉新批次调度

- 执行链：SessionAgent.doQuery 调 getOrNextBatch，该方法在 activeQueue 锁中发现空队列后返回 null；doQuery 随后在锁外 running.set(false)。新 submitQueries 可在两步之间取得 activeQueue 锁入队，将 executing=true，但 running 仍为 true，CAS(false,true) 失败而不启动消费者；旧消费者随即置 false 并退出。
- 影响：新提交返回 success=true，却没有消费者运行，队列和 executing 状态滞留。若没有下一次新提交/外部干预，该批次不会执行；tryIdle 因 executing=true 不会正常回收。无需执行器拒绝或网络故障，与 F-12 的拒绝后未复位独立。
- 建议：队列判空与消费者所有权释放采用同一同步协议，释放后复查队列或显式保证有且只有一个消费者；不能单靠 AtomicBoolean 分散读写。
- 回归验收：在消费者空队列返回与 running=false 之间暂停线程，提交新批次后放行；不再发送额外请求也必须执行并终结，核对不重复执行、FIFO 和正确 idle 状态。
- 依据：`SessionAgent.java:193-231,254-286,140-149`。静态并发推演，未执行 SQL。

## F-99 [P1 条件性审计恢复缺陷] worker 注册改为 ERROR 后拒绝有效终态补报但仍确认消费

- 前提：SQL_START 已被 console 持久化并确认，之后断连/重启造成 SQL_END 或事务确认只留在 worker 本地队列；worker 再次注册并触发 notifyRegister，然后补报。不是所有 RSocket 短暂 resume 都必然重新注册，本项限定经过该注册路径。
- 执行链：DmServerSideRegistry.register 调用 AuditServiceImpl.notifyRegister；updateErrorSql 将该 worker 的 RUNNING/WAIT_CONFIRM 改 ERROR。随后 completeByQueryId 只接受 PENDING/RUNNING，confirmSession/rollbackSession 只接受 WAIT_CONFIRM，无法修正这些 ERROR。更新 0 行被直接视为正常返回，reportSqlAudit 正常返回，worker confirmPendingReport 推进 offset 并可截断缓存。
- 影响：真实成功/失败/已提交/已回滚的补报证据被消费，审计永久保留 ERROR。尤其 SQL_START 已确认且本地清空时，没有重新上报 START 将 ERROR 转回 RUNNING 的机会；不能用 markRunningByQueryId 允许 ERROR 证明此场景可恢复。SUCCESS 事件还会触发行为回调，即使审计行未更新，进一步形成两侧状态差异。
- 建议：区分连接失联/进程代际与实际执行终态；通过受认证的 worker、execution attempt 和事件顺序接受合法迟到结果，拒绝旧尝试覆盖新结果。对拒绝补报返回可识别处置，不把 0 行更新等同可靠持久化，不简单放开所有 ERROR 覆盖。
- 回归验收：START 已确认后断网、END 本地持久化后重启、WAIT_CONFIRM 后 COMMIT/ROLLBACK 补报、旧 attempt 与新 attempt 乱序；恢复后审计与真实 DB 结果一致，未知结果诚实保留且不丢证据。
- 依据：`DmServerSideRegistry.java:68-83`；`AuditServiceImpl.java:137-188,202-205`；`DmExecSqlAuditMapper.xml:98-164`；`SqlAuditRServiceProvider.java:53-70`；`SidecarSqlNotifyServiceImpl.java:213-223,275-286`。静态跨组件状态推演，未重连/重启服务。

## F-100 [P2 条件性审计队列损坏] 审计记录部分追加失败后仍向残缺帧尾继续写入

- 执行链：SidecarSqlNotifyServiceImpl.cache 按当前文件末尾先写 4 字节长度，再写内容；IOException 仅抛异常，没有回滚到本条追加前的文件边界，也没有将队列置不可写。磁盘空间等问题恢复后，新事件仍追加到残缺记录后。
- 影响：若长度头已写完而 JSON 内容只写了一部分，后续记录头/内容会被解释为前一条 JSON 的剩余内容。loadPendingReport 要么一直等待长度满足，要么解析拼接的无效 JSON 抛错，后续正常事件被堵在损坏帧后；recoverCache 只按长度扫描，不验证 JSON 完整性，重启也不保证可修复。仅在末尾残缺且未再追加时，现有启动截断逻辑可以恢复，不能扩展为全部写失败均安全。
- 建议：保存追加起点，失败时可靠截断/回滚或封存坏段并停止继续追加；采用可校验的完整记录边界和恢复协议，坏帧处置需要保留证据与告警。force 失败的结果不确定与部分 write 分别处理。
- 回归验收：长度头后、中途内容写入、force 阶段分别故障；恢复磁盘后继续写入并重启，确认后续事件不丢、不永久阻塞、不把两条记录拼成一条。
- 依据：`SidecarSqlNotifyServiceImpl.java:226-272,291-323`。静态文件格式/错误路径确认，未写测试文件或制造磁盘故障。

## F-101 [P2 条件性停止失效] 审计上报持续失败时 stop 无法退出线程并关闭缓存文件

- 执行链：stop 只将 running=false 并 interrupt；loopSchedule 只有 doReport 成功返回后才检查 running。若存在 pendingReport 且 RPC 持续失败，异常分支只记录日志并 sleep，再无条件重试；ThreadUtils.sleep 吞掉 InterruptedException。doReport 自身 while(true) 也不检查停止标记。
- 影响：console 不可达、认证永久拒绝等情况下停止服务组件，后台线程仍重试，缓存 FileChannel 的 finally 关闭不能执行。持续成功但始终有积压时也可能延迟停止。完整 OS 进程退出会回收资源，但不能代替组件正常停机契约。
- 建议：在重试/批次边界检查停止状态，用有截止时间的 drain 策略；未确认事件保留在磁盘供下次恢复，随后确定性关闭文件并等待线程退出。不能为了停止直接确认未送达事件。
- 回归验收：有积压时 RPC 永久失败、单次超时、持续入队、sleep 中断和正常清空五种停止场景；有限时间内线程退出、文件句柄释放，重启后未确认事件仍可补报。
- 依据：`SidecarSqlNotifyServiceImpl.java:175-223`；`ThreadUtils.java:63-73`。未运行停机或网络故障测试。

## F-102 [P2 确认事务后缓存失效遗漏] PostgreSQL 事务内 DDL 提交后不触发元数据回填

- 执行链：SidecarSqlNotifyServiceImpl.finishForQuery 对非自动提交会话上报 WAIT_CONFIRM；SqlAuditRServiceProvider 仅对 SQL_END/SUCCESS 调用 BehaviorCallBackService.onSuccess。显式 commit 或 false→true 自动提交切换只发 COMMIT，AuditServiceImpl 仅 confirmSession 更新 WAIT_CONFIRM→SUCCESS，不调用行为回调，也没有遍历待确认 DDL。queryWaitConfirmBySessionId 虽已定义，当前源码没有调用。
- 影响：开启 consoleMetadataCache（定义默认 true）且已有表列表/结构缓存时，PG 事务中 CREATE/ALTER/DROP TABLE 成功并提交，后续普通列表/表结构读取仍可使用旧缓存；ETable 缓存还用于生成对象脚本。手动 refreshCache=true 或关闭缓存可绕过，当前清理为每 5 小时删除超过 10 天的缓存，并非提交后的及时刷新。不是断言所有页面永远不能刷新，也不把 MySQL 隐式 DDL 提交等同 PG 事务性 DDL。
- 建议：事务确认时捕获本次事务实际成功的 DDL 集合，提交成功后可靠触发对应缓存失效；使用提交/可见性时间或明确版本，不能只复用语句完成时间，否则事务未提交期间另一个连接读入的旧缓存可能被时间条件保留。ROLLBACK 不得按成功变更触发回填；重复确认须幂等。
- 回归验收：PG 关闭 autoCommit，预热 TableList/TableDetail/ETable，分别执行 CREATE/ALTER/DROP 后 COMMIT，默认读取应反映新结构；ROLLBACK 仍见旧结构；覆盖 DDL 后提交前另一连接读缓存、切回 autoCommit、重复/延迟 COMMIT。MySQL 按真实隐式提交语义单列验证。
- 依据：`SidecarSqlNotifyServiceImpl.java:75-90,103-109`；`SessionAgent.java:396-426`；`SqlAuditRServiceProvider.java:63-70`；`AuditServiceImpl.java:137-145`；`DmExecSqlAuditMapper.xml:133-153,198-208`；`AbstractBehaviorCallBackHandler.java:57-62`；`DsSchemaServiceImpl.java:117-132,148-151`；`LocalDsSchemaService.java:151-180,299-306`；`MetaDataServiceImpl.java:103-125`。静态完整链确认，未运行事务或 UI。

## F-103 [P2 条件性查询终态缺失] SQL_START 审计写盘失败跳出消费循环且不恢复队列状态

- 执行链：SessionAgent.doQuery 先 pollRequest、发 Before、调用 beginForQuery，再进入包含 executeQuery 的 try/catch。beginForQuery 同步 cache，IOException 被包装为 IllegalStateException；因此写审计失败直接离开 doQuery，未进入 failedAndContinue、未恢复 running/executing、未安排后续消费或输出批次终态。
- 影响：本条 SQL 尚未到数据库执行，但用户已收到受理/开始状态，最终失败/Done 丢失；running 保持 true，使随后提交的批次也无法触发消费者，tryIdle 因 executing=true 不会回收。磁盘恢复本身不能恢复该会话队列，需外部关闭/恢复。与 F-12 的调度拒绝及 F-98 的空队列交错触发点不同；与 F-96 的关闭失败分别处理。
- 建议：将 SQL_START 持久化纳入消费状态机的异常边界，审计无法保存时应拒绝执行并明确失败终态，随后释放消费者所有权或明确终结会话；不能吞审计错误后继续无审计执行。
- 回归验收：审计头部/正文/force 写入失败和关闭文件句柄，确认数据库执行次数为 0、当前批次有明确终态、后续批次按既定恢复策略处理，running/executing 不永久残留；恢复磁盘后核对审计与执行次数。
- 依据：`SessionAgent.java:193-231,282-315,335-353,140-149`；`SidecarSqlNotifyServiceImpl.java:148-157,226-243`；`ExecutesManager.java:44-52`。静态异常传播确认，未做写盘故障测试。

## F-104 [P2 条件性缓存清理停摆] 元数据清理任务一次数据库异常后不再周期运行

- 执行链：MetaDataServiceImpl.init 用 scheduleWithFixedDelay 注册 deleteTimeoutLog；任务内部直接查询并循环 deleteBeforeDate，没有 catch。DAO 在临时连接失败/锁等待等情况下抛运行时异常，会使 ScheduledThreadPoolExecutor 抑制该周期任务后续执行；未保存 Future 检查失败，也没有重新调度。
- 影响：一次瞬时异常后，10 天保留期清理不再运行；getListCache/getDetailCache/queryCache 读取时均不校验缓存时间，因此旧缓存不会仅因超过保留期而被拒用，文件/表记录治理与元数据时效进一步失效。手动刷新特定对象仍可覆盖该对象，不能据此说整个元数据服务停止。
- 建议：捕获并记录每轮失败，后续轮次继续，提供最近成功时间/失败告警；若保留期承担有效期语义，还需读取侧明确到期策略。与 SQL 审计保留任务已有分段 catch 的保护保持一致。
- 回归验收：第一次 deleteBeforeDate 抛异常、下一轮恢复，必须继续清理；部分批次成功后失败能够续扫；过期缓存读行为与约定一致。另见 stop() 为空的生命周期缺口，留待统一停机检查，不将其当作本项已经验证通过。
- 依据：`MetaDataServiceImpl.java:65-92,103-125`；`DmDsMetaDataMapper.xml:67-88`；对照 `AuditServiceImpl.deleteTimeoutLog` 的异常隔离。静态 JDK 调度契约分析，未启动调度器/数据库。

## F-105 [P1 确认证书轮换缺陷] worker 延迟加载的 TLS 材料缓存不随配置版本更新

- 执行链：正常 fetchDsConfigFromExists 排除 lazy 配置，sslCaData/sslClientCertData/sslClientKeyData 均标为 lazy。SslConfigManager 在本地已有有效 SslFile 时不再请求该字段，缓存键仅为 instanceId:configName，cacheAndReturn 双参数重载永不过期；configVersion 未进入键或有效性判断。保存数据源虽触发 onDsUpdate 递增 configVersion，但通知实现仅同步数据库配置，没有失效 worker 缓存。
- 影响：同一运行 worker 首次加载证书后，管理员轮换 CA/客户端证书/私钥，新建连接仍可继续使用旧材料，直到进程/组件清缓存、缓存文件失效或显式携带新内容。新 CA 不被采用可造成轮换后的连接失败；旧信任锚仍有效时又可能继续信任应移除的 CA。密码字段不是 lazy，修改密码同时换 keystore 时还可能把新密码与旧文件配对。
- 测试与正式连接差异：DmDsWebServiceImpl.testConnect 合并完整配置，DmDsServiceImpl 为测试建立随机 instanceId，并携带证书内容；因此编辑页测试新证书成功不能证明正式 instanceId 的缓存已刷新。已有内容哈希分支能处理显式传入新材料，不解决正常 lazy 分支永不拉取的问题。
- 建议：以配置版本/材料摘要作为延迟缓存身份或在保存后可靠失效所有相关 worker；一组 CA/客户端证书/私钥/口令应使用一致配置快照。版本变更时不能无条件回退旧证书，明确已建立连接与新建连接的轮换策略。
- 回归验收：MySQL TRUSTSTORE/KEYSTORE_TRUSTSTORE、PG CA/CLIENT_CERT 分别先建连预热，再只保存新证书并新建正式连接，不重启 worker；验证 CA 移除、新增、客户端证书/私钥/口令同时替换、多 worker、测试连接成功而正式连接仍用旧证书的反例。
- 依据：`DataSourceConfig.java:103-128`；`DmDsConfigServiceImpl.java:333-336,382-399,414-415`；`SslConfigManager.java:75-148,162-184`；`LocalCacheComponent.java:72-79,179-183`；`DmDataSourceNotify.java:63-71`；`DmDsWebServiceImpl.java:397-411`；`DmDsServiceImpl.java:218-231`。静态配置生命周期确认，未读取实际证书或进行 TLS 连接。

## F-106 [P2 确认组合配置缺陷] SSH 隧道改写 host 导致严格 TLS 校验错误的服务器名称

- 前提：启用 SSH 代理及检查数据库主机名的 TLS 模式，数据库证书合法且 SAN 仅包含真实数据库主机名，不包含 127.0.0.1。MySQL KEYSTORE_TRUSTSTORE/CLIENT_CERT 使用 VERIFY_IDENTITY，PG CLIENT_CERT 使用 verify-full。
- 执行链：SessionManagerImpl 在创建数据库 session 前打开隧道；SshTunnelManager 把 dsConfig.host 原地改成 127.0.0.1:临时端口。两种 config.asDriverProperties 都从这一 host 生成驱动地址，JDBC URL builder 随后使用该地址；所查路径没有单独保留原始 TLS server name/校验目标。
- 影响：TCP 经 SSH 可达且证书链可信，TLS 主机名验证仍因比对 127.0.0.1 而失败，造成 SSH+严格 TLS 组合不可用。只校验 CA 或不校验证书的模式不受这个主机名冲突影响，但不能通过降级到它们宣称严格模式已支持；证书包含回环地址的特殊情况也不属于该前提。
- 建议：区分物理连接目的地址与证书验证的逻辑服务器身份，在驱动支持的安全连接机制中保留真实数据库名称；若暂不支持组合，应配置期明确拒绝，禁止自动关闭 hostname verification。
- 回归验收：MySQL/PG 各比较直连与 SSH 隧道下相同正确域名证书，均应通过；错误域名、未知 CA、过期证书必须拒绝；确认连接实际经过隧道而非因保留原 URL 绕开 SSH。
- 依据：`SessionManagerImpl.java:160-169`；`SshTunnelManager.java:34-43,71-77`；`MyConfig.java:asDriverProperties,mySslMode`；`PgConfig.java:70-80,107-119`；`MySqlDsFactory.java:126-141`；`PostgresqlDsFactory.java:153-172`。静态参数链与 JDBC 严格校验语义确认，未执行 TLS 握手。

## F-107 [P1 确认超时配置失效] PostgreSQL 与 MySQL 工厂以非字符串属性传递部分超时，驱动忽略配置

- 执行链：PgConfig 把 connectTimeoutMs/soTimeoutSec 转为字符串内部配置；PostgresqlDsFactory 又将 loginTimeout/connectTimeout/socketTimeout 通过 props.put 写成 Long 对象。实际本地 PostgreSQL JDBC 42.7.10 的 Driver.connect 只遍历 Properties.stringPropertyNames 并复制 getProperty 结果；JDK 的 stringPropertyNames 排除值非 String 的条目，故三个数字配置不进入驱动的有效配置。PGProperty.getOrDefault 本身也使用 getProperty。
- 影响：常规 PG 数据源配置的连接/读取超时不生效。没有 URL 或其他来源覆盖时，所查驱动回退 connectTimeout=10 秒、socketTimeout=0、loginTimeout=0，而 PgConfig 声明默认值为连接 5000ms、读取 10 秒。socketTimeout=0 表示不设置读取超时，失联/无响应时会话可能长时间占用。SQL Statement 超时及操作系统网络超时是独立保护，不能据此说所有操作一定无限阻塞，也不能把本项误写为正常连接全部失败。
- 2026-10-24 MySQL 对照扩展：MyConfig.asDriverProperties 把 soTimeoutSec（默认 10）作为字符串传给 MySqlDsFactory；工厂移除内部键后用 props.put("socketTimeout", Long.parseLong(soTimeoutSec) * 1000) 将毫秒数放成 Long。以当前 Connector/J 9.6.0 的公开 ConnectionUrl.getConnectionUrlInstance 对纯内存 Properties 做对照：socketTimeout=10000L 解析后的 HostInfo.exposeAsProperties 不含 socketTimeout，而 setProperty("socketTimeout", "10000") 可保留该键。connectTimeout 在 MySqlDsFactory 中本来是 String，解析样本保留了 5000；不能把 MySQL 连接超时也概括为本次类型错误。默认 MySQL 读取 socketTimeout 的目标 10 秒未传进解析后属性；真实无响应连接的等待时长及驱动/操作系统其他超时机制未测，不宣称每条查询必然无限阻塞。与 PG 同为 Properties 值类型违背驱动契约，归入原编号。
- 建议：驱动 Properties 一律使用字符串配置，明确毫秒→秒的取整和范围语义；特别避免修复 PG 类型后将 1~999ms 向下取整为 0 而变成无限等待。核对复用两个 factory 的方言插件，MySQL 的 socketTimeout 仍按驱动毫秒单位传递。
- 回归验收：PG 与 MySQL 分别覆盖 500ms/5000ms、自定义秒级 socketTimeout、显式 0 与空配置的属性映射；受控不可达地址和连接后停止响应验证真实等待边界，核 Statement 超时与 socket 超时互不混淆；URL 覆盖和驱动版本变化分别验收。MySQL 当前 connectTimeout 的字符串传递应保持有效。
- 依据：`PostgresqlDsFactory.java:73-80,95-100`；`PgConfig.java:57-62,77-78`；本地 `backend/data/alone/drivers/PostgreSQL JDBC/42.7.10/postgresql-42.7.10.jar` 的 Driver.connect、PGProperty.getOrDefault/defaults、ConnectionFactoryImpl.tryConnect，以及 JDK Properties.enumerateStringProperties 的 javap 只读字节码检查。没有调用驱动 connect、运行测试或连接数据库；其他版本需按实际安装版本补验。

- 2026-10-24 MySQL 补充依据：MyConfig.java:52-65,74-82；MySqlDsFactory.java:55-81,88-90；当前 Connector/J 9.6.0 的 ConnectionUrl.getConnectionUrlInstance/HostInfo.exposeAsProperties 纯内存解析对照。没有调用 Driver.connect、运行平台测试或连接数据库；其他安装版本需另验。

## F-108 [P1 确认凭据目的地址/对象授权缺陷] 编辑页 connectDs 可继承未授权数据源密码并覆盖连接目标

- 入口：DmDsController.connectDs 要求 DM_DS_MANAGE，仅校验请求 clusterId 属于当前 puid；没有对可选 fo.dsId 调用 ownDataSource 或 RDP_DAUTH_DS_MANAGER。对照 updateDs 与另一个 testConnect 接口，后两者均有数据源归属及对象管理授权检查。
- 执行链：DmDsWebServiceImpl.testConnect 在 dsId>0 时 mergeExistingConfig；fetchFullDsConfigFromExists 按 ID 加载全部配置并解密，collectConfigs(...,true) 保留秘密，随后以请求 configMap 覆盖。未提交 password 会保留存储密码，host/sslMode/sshProxyEnabled 等却可被覆盖；DmDsServiceImpl.testConnect 用这一合并配置实际调用 worker 驱动建连。
- 影响：具备功能级数据源管理权限但没有目标数据源管理权限的用户，在获知有效 dsId 且拥有可用集群时，可让 worker 使用目标保存凭据连接请求指定的可达服务器。PG 可将 TLS 设为 DISABLED（或不校验身份的 TRUST），受控服务端要求 cleartext password 认证时 JDBC 会提交该密码，即使随后获取版本失败也不能撤销已经发送的认证数据。MySQL 同样存在凭据被代用/目标可替换的边界缺口，但此处不推断所有 MySQL 认证插件都会发送明文密码。不是匿名接口，不等同直接返回全部证书/私钥字节。
- 建议：在解密/合并之前校验目标数据源归属及对象管理权限；继承保存凭据时绑定授权目的地址和 TLS 身份，变更目标需明确新凭据或独立的凭据使用授权。仅补 dsId 权限不能自动解决已授权编辑者被允许把不可读密码发送到任意地址的策略问题，应明确产品权限语义。
- 回归验收：同租户无目标管理权限、跨租户 dsId、合法本目标测试、新建数据源测试、覆盖 host/port/TLS/SSH 的请求；拒绝必须发生于网络前。用专用测试凭据及受控 PG 服务验证目的地址绑定；确认原有已授权数据源测试仍可用。
- 依据：`DmDsController.java:199-208,274-288,314-325`；`DmDsWebServiceImpl.java:405-418,482-501,525-533`；`DmDsConfigServiceImpl.java:375-399,418-433`；`DmDsConfigHelper.java:54-80,117-121`；`DmDsServiceImpl.java:218-246`；`PgConfig.pgSslMode`。PG 42.7.10 ConnectionFactoryImpl 的 AuthenticationReqPassword 分支另经 javap 只读确认。未发送接口请求、获取生产凭据或搭建认证服务器。

## F-109 [P1 确认对象级越权] 工单及 CICD SQL 预览未校验调用者与目标对象归属

- 工单入口：ApprovalController.previewApprovalSql 仅要求 RDP_WORKER_ORDER_READ 和行范围合法，未读取当前 uid/puid；ApprovalControlServiceImpl.previewSqlFile→ApprovalServiceImpl.consumeSqlFile 按任意 approvalId 查询。INLINE 读 rawSql，ATTACHMENT 按该工单查询 CONFIRMED 附件并恢复内容，均无调用者可见性判断。
- CICD 入口：DmChangeController.changeSqlPreview 仅要求 DM_CICD_FLOW_READ；DmChangeServiceImpl.previewChangeSql 按 changeId 查对象，再用查到的 change.ownerUid 读取 SQL/SQL_BASELINE 或 REVIEW。mapper 虽有 owner_uid 条件，但 owner 来自目标对象而非请求者，不能提供租户隔离。分页参数校验不替代授权。
- 相邻详情：queryQueryApprovalDetail 虽把 puid/fo.uid 传入服务，queryTicketDetail 的完整方法未使用二者做鉴权；checkTicket 只检查 ID 存在，可返回目标回滚 SQL、分析结果和附件元信息。与 F-16 的执行日志入口同属读取授权漏洞族，本项集中记录 SQL/详情内容出口。
- 影响：具有对应功能读取权限的登录账号，获知其他租户的有效工单/变更 ID 后可读取原始 SQL、差异或回滚材料，可能包含数据字面值。逐页请求可扩大读取范围；单行预览有截断，不能据此声称所有长行全文均可由预览完整取出。不是匿名接口，也不是已验证所有工单写操作均可越权。
- 建议：使用当前身份先验证工单/变更/流水线可见性，再允许读取文件和派生材料；不能依赖页面先调用已鉴权的基本信息接口。共享的内部文件读取不应独自推断用户权限，由入口明确传递并验证授权上下文。
- 回归验收：不同租户及同租户不可见工单，INLINE/ATTACHMENT/CICD 内容与 diff/回滚详情逐入口拒绝；允许的提交人、审批人和管理员按真实产品策略正常读取；拒绝前不恢复或返回目标文件。
- 依据：`ApprovalController.java:323-341`；`ApprovalControlServiceImpl.java:741-807,1194-1203,2038-2044`；`ApprovalServiceImpl.java:58-82`；`DmApprovalMapper.xml:332-341`；`DmChangeController.java:165-172`；`DmChangeServiceImpl.java:219-280`；`DmChangeMapper.xml:68-75`；`DmChangeItemMapper.xml:87-103`。静态链确认，未访问任何实际 SQL 文件内容或调用预览 API。

## F-110 [P1 确认附件绑定缺陷] worker 任务包下载和完成删除未绑定作业的实际附件

- 下载链：ExecJobRServiceProvider.readPackage 校验 job 正处于 EXECUTING 且属于当前 worker，随后将独立 attachmentId 传入 AutoExecServiceImpl.read；后者只用 job.uid 调 consumeEditing，验证附件是该用户的有效 EDITING 文件，未校验 SQL_FILE_TASK 类型、jobId 对应文件名或已派发的任务包 ID。
- 影响边界：有效 worker 在有本人作业时，可读取同一 job.uid 名下其他有效 EDITING 附件，包括上传中的 SQL/证书或其他任务包，前提是获知附件 ID；该下载路径的 owner 检查仍阻止不同 uid 的附件，不能写成跨任意用户读取。worker 正常实现会校验包大小/摘要，但不约束恶意 RPC 调用者取得返回字节。
- 删除链：reportMessage 的 JOB_FINISH 先调用 jobFinish，再独立按 message.attachmentId 调 deleteRecord。jobFinish 对不存在/已终态作业直接 return，并不阻止外层删除；deleteRecord 不验证 owner、类型、approval/job 绑定，CONFIRMED 行也可被删除。有效 worker 的伪造/错配消息因而可删除无关附件记录（EDITING 文件还会删除磁盘内容），使其他工单材料或任务包不可再正常读取。数据库外部备份不属于该接口的恢复保障。
- 建议：服务端持久绑定 job、派发 attempt、附件 ID/类型/owner，下载和删除均从绑定关系解析；终态幂等结果必须决定是否允许清理，附件清理条件更新与业务事务一致。补 F-85 的 worker→job 校验后仍不能省略 job→attachment 校验。
- 回归验收：正确 worker/job 搭配其他同用户附件、其他类型附件、其他用户附件、已确认工单附件全部拒绝；不存在/已完成 job 的 JOB_FINISH 不可删除任意附件；合法包可分块读取，重复完成仅幂等清理自己的包。
- 依据：`ExecJobRServiceProvider.java:85-94,139-143,249-255`；`AutoExecServiceImpl.java:1494-1495,1576-1580,1593-1629`；`LocalFileServiceImpl.java:334-345,395-407`；`AutoExecJob.java:205-211`。仅静态权限与状态链确认，未下载或删除附件。

## F-111 [P2 条件性文件竞态] CICD SQL 缓存并发恢复共用可截断临时文件

- 执行链：ChangeSqlServiceImpl.consumeSqlFile 在缓存不存在时无锁调用 prepareSqlFile；所有请求使用 target+'.tmp'，以 CREATE/TRUNCATE_EXISTING 打开，写完后移动到 target，finally 再删除同一个临时路径。两请求可同时通过不存在判断，并互相截断/覆盖同一 staging。
- 影响：一个请求移动临时文件后，另一个仍持有该文件句柄继续写，在 Linux 上最终缓存可能在发布后仍被改写；第二个 move 还可能找不到临时文件而报错。不同交错可导致预览/创建审批失败或短暂消费不完整缓存。两者读取相同内容也不能消除“先发布后截断/继续写”的窗口，不声称每次并发都必然改变最终 SQL。该共享读取同时被 ChangeActionForApproval 创建工单调用，非仅 UI 闪烁。
- 建议：每请求独立 staging，按变更/内容版本协调缓存发布，并只清理自己拥有的文件；消费者只能看到完成且与当前版本一致的内容。对照 ApprovalServiceImpl 的 createTempFile 与 LocalFileServiceImpl 的恢复锁，不能将 ATOMIC_MOVE 等同整个构建过程原子。
- 回归验收：清空缓存后两个预览、预览与创建审批并发，在打开/截断/写中/移动各点控制交错；两者读取内容与存储 REVIEW 摘要一致，不报临时文件丢失，不把未写完 SQL 锁入工单；覆盖 Linux 与 Windows 文件语义。
- 依据：`ChangeSqlServiceImpl.java:33-74`；`CicdSqlFileUtils.cacheFile`；`ChangeActionForApproval.java:91-109`；`ChangeFlowDalImpl.java:128-152`。读取 CicdSqlFileUtilsTest 仅见 UTF-8/BOM/大小验证，不覆盖并发恢复；未运行测试或修改缓存。

## F-112 [P2 确认内容版本不一致] 工单重提后 INLINE SQL 预览继续复用旧缓存

- 执行链：v2 工单建立为 INLINE；resubmit 更新组 sqlContent 和 dm_approval.rawSql，但未失效 SQL 文件缓存。ApprovalServiceImpl.consumeSqlFile 缓存路径仅包含创建日期和固定 bizId，prepareSqlFile 见文件存在直接返回，不比较 SQL 摘要/修改版本。因此重提前曾预览生成过缓存时，重提后的预览和依赖它的下载仍返回旧文本。
- 前端叠加：ticketDetail 重提成功调用 getTicketDetail，但 ticketSqlContentInitialized 未重置；该方法只在首次初始化时加载 SQL 内容，当前页面即使后台缓存被独立刷新也可能保留旧显示。重新打开页面只能解决浏览器层，不能解决服务端旧文件。
- 影响边界：分组详情可显示新 SQL，通用 SQL 区/复制下载仍是旧 SQL，审批人员看到不同版本。v2 createGroupJob 明确读取 group.sqlContent，不能从预览陈旧推断它必然执行旧 SQL；外部表单等其他 consumeSqlFile 消费者需按具体可达流程另验。当前文件清理一小时后可能移除旧缓存，但不是修改后立即一致。
- 建议：缓存按内容版本/摘要命名或在事务成功后可靠失效，并处理并发旧读回填；页面重提后同步重置 SQL 内容分页状态。显示、复制、下载及审批表单应绑定同一明确版本。
- 回归验收：先预览 A→失败返回 REVISION→同一工单重提 B→当前页面刷新/重新打开/复制/下载均为 B；包含多组时明确通用 SQL 区实际代表哪组，不伪装全量；并发预览与提交不能重新缓存 A。执行任务文本另与新组内容核对。
- 依据：`GovTicketV2ServiceImpl.java:327-329,1387-1412,1441,1497`；`ApprovalServiceImpl.java:58-98`；`ticketDetail.vue:1935-1963,2340-2373,2496-2511`；`AutoExecServiceImpl.java:375`。静态跨层版本链确认，未修改或重提工单。

## F-113 [P2 确认下载保真缺陷] 工单复制/下载将截断预览内容当作完整 SQL

- 执行链：ticketDetail.loadFullTicketSql 逐页请求 previewSqlFile，拼接返回 content；handleCopyTicketSql 复制该文本，handleDownloadTicketSql 直接创建 .sql Blob。后端 SqlFilePreviewReader 用 readLine 读取，超过 65536 字符的单行只返回前缀并附加省略号，没有提供完整内容或供客户端判断的截断标志。
- 影响：合法长行 INSERT、JSON/文本字面量等可在普通上传 20MiB 限制内超过单行阈值，用户点击下载后获得丢失尾部、插入省略号的 SQL；复制到其他环境可能语法错误或丢数据。readLine→join 也会归一化换行并丢掉末尾换行，不能用此出口做原始文件摘要核验。不是说预览本身必须不设上限，而是无损导出错误地复用有损预览。
- 建议：提供经过相同对象授权的原文流式下载/完整复制接口，预览保持有界并明确截断；下载绑定工单内容版本且保留字节或清晰声明文本规范化。不得简单移除预览上限令大文件全部进入响应内存。
- 回归验收：65535/65536/65537 字符行、长 INSERT、CRLF/LF、末尾换行、跨 1000 行分页以及中文/补充字符；下载与源文件摘要一致（若明确文本规范化则按约定比较），复制无省略号替代原 SQL。
- 依据：`SqlFilePreviewReader.java:16,35-57`；`ApprovalControlServiceImpl.java:1194-1203`；`ticketDetail.vue:2236-2281`。静态契约确认，未下载或执行 SQL。

## F-114 [P2 条件性排队失败] 作业心跳保持有效但未下载任务包一小时过期

- 执行链：console 派发前 create 把 SQL_FILE_TASK 包保存为 EDITING。worker submit 先放 map 再进入线程池队列，activeJobReport 对 map 全部 ID（包括排队项）每 10 秒上报；console 只更新 job.last_report_time。LocalFileService 统一按附件 gmtModified 一小时过期，后台清理无 job 状态条件；附件续期仅在实际 read 后发生。
- 触发与影响：前序作业长时间占用 worker 线程，后续首次任务排队超过一小时且 worker 无匹配本地包。心跳避免 WAIT_EXEC 进入 5 分钟超时重派，原包却已过期（即使物理文件尚未清理，requireEditingFile 也拒绝）。队列释放后 startJob 成功变 EXECUTING，下载同一旧 attachmentId 三次均失败，最终报告 JOB_PREPARE_FAILED；SQL 未执行，却需要人工恢复。已有匹配本地缓存时会跳过下载，不属于此前提。
- 建议：任务包采用与作业/派发 attempt 绑定的租约或持久生命周期，排队心跳同步维护有效包，清理仅回收终态/失去有效租约的包；过期后受控重新取包而不是盲重放 SQL。客户端暂存上传和已派发执行材料不应共享无差别一小时 TTL。
- 回归验收：可控时钟模拟排队 59/61 分钟、无本地包与可复用包、心跳持续/中断、清理线程交错；排队有效作业在释放线程后能读取正确包且只执行一次，取消/终态材料可回收。
- 依据：`AutoExecServiceImpl.java:1414-1463,1576-1580,1593-1624`；`AutoExecJobManagerImpl.java:60-74,95-117`；`DmExecAutoJobMapper.xml:114-138,175-184`；`LocalFileServiceImpl.java:48,65-75,410-428`；`AutoExecJob.java:100-119,180-231`。静态时间/状态链确认，未等待一小时或执行任务。

## F-115 [P1 条件性并发覆盖] 同一工单并发重提可重复通过 REVISION 检查并覆盖新版本

- 执行链：resubmit/resubmitOpenCommand 虽有事务，resubmitInternal 开始使用普通 queryById，检查 REVISION 后读取组集合并进行预检；没有工单行锁/版本令牌。修订记录以 MAX(version)+1 插入，历史迁移仅普通 idx_ticket_stmt，无版本唯一约束；updateSqlForRevision 只按 group.id 更新，工单 updateStatusByEnum 也只按 ticket.id 更新，均不复核旧状态/版本。
- 交错：同一所有者从两个标签提交 A/B，两事务先读到 REVISION 和同一 FAILED 组、同一旧 SQL/最大版本；A 更新提交后 B 等待的行锁释放，B 继续按先前快照更新，无条件覆盖 A。记录可出现重复 version、都保存原旧文本而遗漏 A 的中间版本；事务仅让单次写入原子，不等于两个请求的业务检查互斥。
- 执行影响边界：External 重提会派发组任务；旧快照的第二次重提还可能替换第一次创建的任务。createGroupJob 对已存在的组任务调用 doDeleteJob，没有“已派发不得删除”的状态守卫；若第一次任务已经启动，这增加了执行记录与 SQL 版本不一致的条件性风险。并发预检/数据库锁及实际调度会影响交错，不声称每次双击都重复执行 SQL。已能确定的最小影响是覆盖新 SQL 与修订历史不可靠。
- 建议：建立按工单版本的重提排他/CAS，提交更新前在锁内重读 REVISION 与组状态，拒绝失效请求；慢预检可在锁外做但提交必须核对相同内容版本。修订版本唯一约束作为后备保护，并确保任务替换只允许安全终态/未派发状态。修复通过新增 migration，不能改历史 migration。
- 回归验收：两个相同/不同 SQL 重提、同组/不同组并发、重提与执行推进/关闭交错；仅一个合法版本转移成功，失败方无修订/事件/任务副作用；版本单调且旧文本完整，正在执行的任务不可被后来的旧请求删除。
- 依据：`GovTicketV2Controller.java:159-165`；`GovTicketV2ServiceImpl.java:1290-1397,1428,1497,1568-1588`；`DmTicketStmtRevisionMapper.xml:41-55`；`V202609140001__ticket_stmt_revision.java:38-51`；`DmTicketDbStmtMapper.xml:68-78`；`DmApprovalMapper.xml:103-116`；`AutoExecServiceImpl.java:292-297,1344-1350`。静态并发推演，未进行并发提交；已读 External 重提测试的单请求 mock 断言，不能替代事务并发测试。

## F-116 [P2 确认风险汇总漏组] 部分失败组重提后风险摘要不包含本轮仍会执行的其他失败组

- 执行链：resubmit 的 groups 只要求非空且每个指定组是 FAILED，不要求覆盖全部失败组。prechecks 仅从请求修改组构建；assessRiskFromPrechecks 与 resubmitTotalRows 只遍历 prechecks，再覆盖 ticketInfo.riskLevel/impactScope/impactScopeText 和预计行数。External 分支随后遍历 allGroups，PENDING 与 FAILED 全部派发，未修改的 FAILED 组也被重试。
- 影响：A/B 都失败时只修改低风险 A，旧 B 仍会执行，但 B 的语句类型、规则命中、预估影响行数不进入新的工单风险摘要；风险等级可降低、语句数/行数可少报。此结论不依赖“已成功组是否应纳入累计风险”的产品口径，因为遗漏的是本轮待执行组。不是说 B 绕过了首次预检或必然绕过执行 gate，而是展示/持久化的风险与实际重试范围不一致。
- 建议：先确定本轮执行组集合，再按修改组的新预检与其他待执行组的有效预检/重新预检共同计算风险；区分本轮与累计历史风险，未知估算明确披露。不要仅以 first/modified groups 的摘要代表整个执行集合。
- 回归验收：两个及以上失败组，重提其子集，未修改组分别为高行数/高风险规则/估算未知；新风险至少反映全部本轮派发组，修改组与旧组均可溯源；成功组不重放、部分组重提仍符合现有交互。
- 依据：`GovTicketV2ResubmitFO.java:38-42`；`GovTicketV2ServiceImpl.java:1338-1370,1470-1489,1568-1585,3312-3364`；`RiskAssessmentService.java:61-71`；`RiskAssessor.java:83-112,266-305`。静态集合/汇总契约确认，未重提工单或改变风险配置。

## F-117 [P1 确认分类信号丢失] 复合 SQL 类型被压成首项，风险与恢复分级漏掉破坏性子操作

- 执行链：MySQL/Pg SplitVisitor 用 LinkedHashSet 先收父节点类型再遍历子节点，ALTER TABLE DROP COLUMN 可得到 ALTER_TABLE、DROP_COLUMN；AbstractSplitAnalysisSpi 保留完整集合。GovTicketV2ServiceImpl.runPrecheck 却用 types.iterator().next() 写入单值 StmtPreview.type，buildPrecheckResultJson 也只存这一值。assessRiskFromPrechecks 重建单元素集合，recoveryGroupFromResult/groupFromPrecheckJson 同样从该单值推断恢复类型。
- 影响：删列/改列的 HIGH 类型维度被 ALTER_TABLE 的 MEDIUM 替代；若其他规则或影响行数没有提升等级，最终风险会低报。RecoveryTypeInferrer 对 DROP_COLUMN 的 IRREVERSIBLE 优先分支也无法命中，可能降为 BACKUP_TEMPLATE/COMPENSATION_SQL/UNSPECIFIED 等；该缺陷同时影响初次提交与采用该摘要的重提/详情。不等于 SQL 规则引擎或类型纯度检查也只看首项，不能宣称所有安全门禁被绕过；界面的“未演练”标识仍存在，但不能纠正恢复类别错误。
- 建议：展示主类型可单独保留，风险/恢复等决策与持久化必须传完整的逐语句类型集合；按全部子操作取最高风险与最严格恢复类别。迁移旧摘要时以原始 SQL 重分析或明确标为信息不足，不凭旧主类型猜测无破坏性操作。
- 回归验收：MySQL/PG 的 ALTER TABLE DROP COLUMN、ALTER/MODIFY COLUMN 类型变更、多子句 ALTER、分区删除/截断；从真实 parser→预检 VO→持久 JSON→风险/恢复→详情全链断言完整信号，不只直接给评分函数喂 DROP_COLUMN。纯 ADD COLUMN 对照不应误报为删列。
- 依据：`MySplitVisitor.java:62-109,464-473,924-926,1558-1559`；`PgSplitVisitor.java:56-108,116-125,371-407`；`AbstractSplitAnalysisSpi.java:189-199`；`QueryAnalysisServiceImpl.java:109-113`；`GovTicketV2ServiceImpl.java:1984-1989,2734-2744,3197-3204,3326-3338`；`RiskAssessor.java:149-162`；`RecoveryTypeInferrer.java:179-188,213-223,254-271`。RiskAssessorTest:133-138 与 RecoveryTypeInferTest:133-138 直接构造类型，不能证明生产转换链通过。未运行解析测试或 SQL。

## F-118 [P2 确认影响范围字段错误] 风险摘要将数据库名作为“涉及表”输出

- 执行链：runPrecheck 将配对目标库名写入 GroupResult.dbName；assessRiskFromPrechecks 的 tables 列表却直接追加 gr.dbName，没有提取 SQL 行为关系中的表对象。RiskAssessor 原样写入 ImpactScope.tables，并生成“涉及表 ...”文案；ticketDetail 展示 impactScopeText，生产发布聚合也复用源工单的影响范围。
- 影响：同库操作 accounts 或 audit_log 可能展示相同“涉及表 dbname”，丢失真正对象范围；跨库引用更无法由默认库名表达。字段及文案明确承诺表而不是库，属于事实映射错误，不只是措辞风格。当前未证明此数组参与资源授权，故不把它扩大为表权限绕过。
- 建议：从已解析的行为/资源关系提取受影响表并保留数据源/库/schema 上下文，区分读依赖与写目标；解析未知时明确范围未知。若只需要库级范围，应使用独立 databases 字段及对应文案，不伪填 tables。
- 回归验收：同库不同表、单语句多表、跨库/跨 schema、MySQL/PG 引号标识符、未知资源与多数据源同名表；摘要及发布聚合准确表示对象范围且不混淆。
- 依据：`GovTicketV2ServiceImpl.java:1925,3356-3364`；`RiskAssessor.java:308-311,379-381`；`ImpactScope.java:31-37,59,63-72`；`ticketDetail.vue:849,2364`；`ProdReleaseServiceImpl.java:323-324,990-991,1532`。静态字段传播确认，未打开页面或生成工单。

## F-119 [P1 确认预分析风险回写失真] 从旧汇总类型重建逐语句信息，附件 DDL 类型未进入最终评级

- 执行链：旧 createSqlTicket 仅对 INLINE 重分 SQL 生成初始 ImpactScope；ATTACHMENT 分支初始 stmtTypes 为空、v1CheckResult 为空。后续 Behavior/RuleCheck handler 将真实结果写入各自分析状态，但 DmlExplainPreInitHandler.writeBackFinalRiskLevel 没有消费这些结果，只从 ticketInfo 中旧 ImpactScope.stmtTypes/hitRules 重建评级输入。其类型列表本来是 ImpactScope.addStmtType 去重后的类型集合，却被当成“每个类型一条 SQL”传给 RiskAssessor。
- 影响一：附件只含 DROP TABLE 等 DDL 且真实规则检查没有阻断时，EXPLAIN 过滤后没有 DML 估算，风险回写使用空类型/空规则/null 行数，得到 LOW、stmtCount=0；真实解析出的破坏性类型未参与最终风险。行为/安全规则检查仍实际运行，本项不等于跳过预检或证明危险 SQL 必然获准执行。
- 影响二：INLINE 的 10 条 UPDATE 初始 stmtCount=10、stmtTypes=[UPDATE]，最终回写重建为 1 条，覆盖正确的语句数；一条带多个类型的复合语句则可能被拆算为多条。风险类型最大值有时仍正确，但影响范围统计不再代表 SQL 数量。与 v2 首类型丢失 F-117 是不同转换位置。
- 建议：最终回写使用本轮真实、逐语句的类型与规则分析产物，或重新分析受控原文；仅更新行数不能以去重汇总重建逐条结构。保留实际语句数和类型集合的不同维度，附件分析信息缺失时明确未知而非输出 LOW/0。
- 回归验收：同一 SQL 的 INLINE/ATTACHMENT 两种提交得到一致最终风险；文件仅含 DROP TABLE、多个相同 UPDATE、混合 DDL/DML、单条复合 ALTER，核对类型最高风险、精确语句数、规则命中与预计行数。覆盖预分析失败/部分跳过，不把缺失信息伪装完整分析。
- 依据：`ApprovalControlServiceImpl.java:1043-1071,1087-1103`；`BehaviorPreInitHandler.java:68-97`；`RuleCheckPreInitHandler.java:51-76`；`DmlExplainPreInitHandler.java:120-125,161-232,304-308`；`ImpactScope.java:75-84`；`RiskAssessor.java:83-112,278-305`。已读 DmlExplainPreInitHandlerTest，当前用单个预构造 UPDATE 测未知行数，不验证附件风险或多条同类型计数；未运行测试或提交文件。

## F-120 [P1 条件性重复修改] 分批 DML 重试前未撤销零副作用标记，重试提交后的崩溃可被判成安全重跑

- 执行链：批次收到普通 DB 错误后将 intent.retryPending=true 持久化，表示上次尝试已知失败。下一 tick 允许该 intent 继续，复用它写新 startedAt/lo，却不把 retryPending 清为 false/null，然后再次执行 DML。若这次数据库已提交而 done 尚未持久化进程就退出，存储中仍是旧 cursor+retryPending=true。
- 影响：恢复 tick 的 intent 判定和 TicketSegmentService.isUnresolvedIntent 都把该形态排除于 UNRESOLVED。若任务恢复进入执行，将自动再次处理旧游标后的行；若 sweep 先转失败，summary 也缺少必须人工核对的 unresolvedIntent，后续普通重试可继承旧游标而不要求结果未知裁决。对非幂等 UPDATE（例如更新非键列计数值且 WHERE 仍满足）可能重复加减。不是每次重试都危险，触发是“已知失败→重试发出→已提交→done 前崩溃”。
- 建议：每次新的写尝试之前，先可靠持久化本次 in-flight intent，清除上一尝试的安全重试标记；只有收到并确认本次零副作用失败后才重新设 retryPending。seq 可保持，但应区分 attempt 与批次，恢复不能拿上一 attempt 的结论证明本次未提交。
- 回归验收：先制造可安全重试错误，再让重试成功提交，并在 done 写前强制结束进程；恢复与 sweep 两路径均必须标 UNKNOWN/UNRESOLVED，禁止无裁决重放。再验证重试前未发出、重试再次确认失败、正常 done 成功三种边界，数据实际增量必须一致。
- 依据：`DmlBatchAsyncTask.java:179-188,414-426,479-531,537-557`；`TicketSegmentService.java:903-905,938-939,982-986`；`DmlBatchServiceImpl.java:555-567`。现有 DmlBatchAsyncTaskTest:504-524 只测 retryPending→成功，532-552 只测不带 retryPending 的崩溃，未覆盖二者串联窗口。仅静态状态推演，未故障注入。

## F-121 [P1 确认分批键稳定性遗漏] UPDATE 可修改正在用作游标的键列，已处理行可能再次进入后续批次

- 执行链：MySQL/Pg analyzeDmlForBatch 会收集 setColumns 和 selfReferencingSet；预检探测单列 PK/NOT NULL UK 后直接冻结 batchKey，没有检查选中键是否位于 setColumns。selfReferencingSet 仅决定 idempotent 标记，不拒绝分批。执行以旧键值 MAX 得 hi，原 UPDATE 原样保留 SET，再以执行前 hi 推进 cursor，下一批按当前表 key>cursor 查找。
- 影响：当 UPDATE 把键增大到当前 hi 之后且原 WHERE 仍为真，刚修改的行会再次被选中；例如在键空间无冲突的前提下对 active=1 行执行 key=key+大偏移量，分批循环可能反复修改同一行，直至冲突/溢出/人工停止，而非原语句每行一次。这是执行器自身移动游标键造成，区别于明确接受的并发业务数据漂移；MySQL/PG 均存在。底层安全规则若拒绝改键会额外阻断，但路由与执行器没有建立该必要不变量。
- 建议：选键时排除所有被 SET 修改的列，只有另一个满足稳定性/唯一性要求的键可用才允许该分批策略；否则明确拒绝路由或采用审批允许的替代执行方式，不能静默按不稳定键分批。执行前复核冻结键与 SQL 的一致性；触发器隐式改键需作为独立能力约束。
- 回归验收：两种数据库分别测试显式修改 PK、修改被选 UK、存在未修改备用键、多列赋值、别名/引号大小写、键递增后 WHERE 仍匹配；验证每个原目标只修改一次且任务能终止。
- 依据：`MyRewriteSpi.java:278-303,343-404`；`PgRewriteSpi.java:261-280,319-370`；`DmlBatchServiceImpl.java:294-303`；`GovTicketV2ServiceImpl.java:2461-2501`；`DmlBatchAsyncTask.java:429-483,538-546`。setColumns 在相关路由源码没有消费者；已有形状测试只断言字段收集，未执行真库分批。

## F-122 [P1 确认游标保真缺陷] 字符串分批键被 trim，空串/空白合法键被当成无效或首批标记

- 执行链：键探测允许 MySQL CHAR/VARCHAR、PG character varying 等；DmlBatchLiterals.renderLiteral 对所有类型先 rawValue.trim，再进行 STRING 转义，空结果直接 null；isBlankCursor 又以空白判断代替仅 null 的未开始状态。数据库 MAX 返回原始键值，范围 SQL 使用被 trim 后的字面量，而 done 保存原始 hiRaw。
- 影响：合法前后空白键值在字面量层改变，真实边界与比较边界不同。例：PG varchar 键在 C 排序下仅剩 'a '，边界 hi='a ' 被渲染成 'a'，UPDATE/DELETE 的 key<='a' 不命中；cursor 保存 'a '，下一轮 key>'a' 又选回同一行，0 影响行不会终止，形成重复空批次。其他排序/键集可能出现范围扩大或遗漏；空串、全空白键则在有记录时直接失败，并非表已耗尽。MySQL 的尾空格语义依 collation/type 而异，不将 PG 例子一概套用，但前导空白保真同样必须保证。
- 建议：STRING 路径逐字保留原值并正确转义，使用独立状态/null 表示首批，允许数据库支持的空串键；数值/时间的规范化不能共用到字符串。检查 lower/upper/cursor 全链保持同一比较语义。
- 回归验收：PG C 排序 varchar 与 MySQL 典型 PAD/NO PAD 排序，覆盖空串、全空白、前后空格、制表符、单引号、反斜杠；至少跨两批，校验行集合守恒、游标单调、不会无限空批次，暂停恢复后结果相同。
- 依据：`DmlBatchLiterals.java:88-105,126-129`；`DmlBatchServiceImpl.java:405-422`；`DmlBatchAsyncTask.java:355-366,442-461,538-546`；My/Pg boundary/range rewrite。DmlBatchLiteralsTest:154-155 甚至把空白 STRING 判 null 固定为预期，不能视为真实键域正确性证明。仅静态类型/比较语义分析，未运行真库。

## F-123 [P1 确认内部值截断] 分批边界读取使用展示前缀而非完整数据库键值

- 执行链：DmlBatchAsyncTask 用 DiagSession.executeSingleValue(boundarySql) 获取 MAX(key)；该方法走 execute(sql,0)，默认 displayChars 由 DmDsUtils.fillRequestConfig 设为系统展示长度（配置定义默认 250，缺配置 fallback 256）。即使 cacheResult=false，ImplResultSetMetaBuild 仍创建带 displayChars 的 ResultStorage→RowStorage，字符串 getValue 只返回该长度前缀并另存 moreSize；DiagResultUtils.extractRows 只读取 getValue，executeSingleValue 不检查截断元数据。
- 影响：长 VARCHAR 唯一键/主键被允许分批，超过展示长度时 MAX 返回前缀。范围 DML 与 done.cursor 都使用该前缀，真实边界行可能不命中，下一次 boundary 再次选中该行而返回相同前缀，形成无限空批次；在其他键分布/排序下也可能造成范围错误。调低全局列展示长度还可能截断数值/时间型字符串表示，影响本应与 UI 设置无关的执行正确性。本项发生在传输展示层，与 F-122 的 trim 是独立根因。
- 已确认边界：RdbSessionSpi.createQueryRequest 默认 usingValueProcess=false，该内部诊断构造未启用脱敏，故本轮不声称游标已被脱敏替换；确认的是展示截断。cacheResult=false 只是不落结果缓存文件，并不提供完整值传输。
- 建议：为内部控制值提供受限但无损的类型化读取协议，保留完整值及明确的超限失败，不使用 UI 样本字段控制 SQL 范围；边界值被裁剪/错误/未完整取得时必须在 DML 前拒绝。仅提高全局展示长度不构成正确修复。
- 回归验收：MySQL/PG 长字符串键长度分别为展示阈值-1/等于/大于，共前缀不同后缀，跨两批和暂停恢复；改变 UI 展示长度不改变执行集合。数字、时间型键在较小展示阈值下仍完整或明确失败，cursor 不得停滞且不得提交错误范围。
- 依据：`DmlBatchAsyncTask.java:429-460,538-546`；`DiagSession.java:55-72,81-92`；`OpsDiagnosticExecutor.java:164-174`；`DmDsUtils.java:232-235`；`RootUserConfig.java:277-278`；`ImplResultSetMetaBuild.java:115-133`；`ResultStorage.java:77-81`；`RowStorage.java:488-503,272-278`；`DiagResultUtils.java:67-76`；`RdbSessionSpi.java:65-78`。现有 OpsDiagnosticExecutorTest 只断言 displayChars 透传及短单值，不覆盖完整 worker 存储转换链；未运行测试或 SQL。

## F-124 [P1 条件性部分写入重放] MySQL 分批未验证事务引擎，却将普通数据库错误统一视为零副作用

- 执行链：分批数据源门槛是 MySQL major>=8，表探测仅取 table_rows、键列/类型/可空性，没有检查目标 ENGINE。DmlBatchAsyncTask 使用 autoCommit=true；只要错误文本不命中 isCommLinkError，就设置 retryPending=true 并自动重试，注释断言服务器已原子回滚整条语句。
- 影响：MyISAM 等非事务目标在批内某行发生重复键/数据错误时，前面成功修改的行可能保留；重试仍从旧 cursor 执行同一范围，非幂等赋值会对已成功行再次作用。即便最终重试耗尽，已产生的部分写入也与“零副作用”分类不符。InnoDB 写入非事务表的触发器副作用也需单独约束；本轮不扩展为 PostgreSQL 普通事务表均有相同问题。
- 条件：部署中确实存在允许执行的非事务表/相关副作用。组织规范要求 InnoDB，但 `docs/new/数据库管理规范.md:551` 明确保留运维批准的特殊场景；源码未强制验证，不能以默认规范替代运行时安全前提。数据库账号/自定义规则若拒绝该类操作，会额外阻断。
- 建议：把自动重试所依赖的事务原子性作为显式能力门槛，检查目标引擎并明确触发器/外部副作用约束；不能证明本次零副作用时进入未知结果处置，不自动把普通错误归为可重放。非事务表如不支持，应在路由前明确拒绝该执行策略。
- 回归验收：MySQL InnoDB 与经批准的 MyISAM 对照，批内前半成功后触发后半错误，验证实际已写行、计数变化、retryPending/UNRESOLVED、恢复裁决一致；另测事务表触发器写非事务表，不能仅 mock 一条错误字符串就认定回滚完成。
- 依据：`DmlBatchServiceImpl.java:100-124,175-194,264-271`；`DmlBatchAsyncTask.java:384-392,496-531,747-761`；`DefaultRdbSession.java:296-301`。DmlBatchAsyncTaskTest:455-470,996-1023 只测错误消息到分类的映射，不证明数据库语句原子性。静态前提审查与引擎语义推演，未创建/修改非事务表。

## F-125 [P1 确认目标库传递错误] MySQL 分批无前缀 SQL 使用数据源默认库而非工单目标库

- 执行链：DmlBatchAsyncTask 按 cfg.dbName 构造解析 levels，但执行用 DiagOpts 仅设置 catalog，没有 levelsParam/schema。OpsDiagnosticExecutor 从原数据源默认配置创建 sessionContext，随后仅覆盖 rdbCatalog；QueryService 将其映射 defaultCatalog，MyConfig 却只有 defaultSchema，JDBC URL 及 MyHooks.configSession 均按 defaultSchema/rdbSchema 选库，忽略 rdbCatalog。
- 探测与执行差异：DmlBatchService 的 MySQL 键/行数查询明确以工单 dbName 过滤 information_schema；MyRewriteSpi 对无前缀 SQL 保留原 tableText，并不补目标库前缀。因此探测目标 B.t，实际 boundary 与范围 UPDATE/DELETE 可能落默认 A.t。
- 条件与影响：数据源默认库 A 与工单目标库 B 不同，SQL 无库前缀，A/B 都存在兼容的同名表，底层数据库账号可写 A。可错误修改 A 而 B 未改；A 没表/未选默认库/账号拒绝时表现为失败，不是每个任务都会错写。显式 B.t 或默认库刚好等于 B 会掩盖问题。PG 的 catalog 用来选择数据库是正确方向，本项不据此声称 PG 同样选错数据库。
- 建议：构建实际会话时按方言传递目标 catalog/schema，MySQL 必须将目标库绑定到 rdbSchema/defaultSchema，或生成经验证的限定对象名；在执行前核对实际 DATABASE()/current_database/current_schema 与冻结目标，探测和写入必须同一解析上下文。
- 回归验收：同一 MySQL 数据源默认 A、工单 B，两库各建同名表和可区分数据，分别无前缀/显式前缀/默认库为空/默认库变更，确认只改变 B；PG 单独验证目标数据库与 schema。测试不能仅断言 DiagOpts.catalog 被设置。
- 依据：`DmlBatchAsyncTask.java:337-353,384-392`；`OpsDiagnosticExecutor.java:126-142`；`RdbSessionSpi.java:37-60`；`QueryServiceImpl.java:180,195-206`；`DsConfigField.java`；`MyConfig.java:43-45,65-75`；`MyHooks.java:57-76`；`MySqlDsFactory.java:132-139`；`MyRewriteSpi.java:353-374,381-404`；`DmlBatchServiceImpl.java:257-271`。DmlBatchAsyncTaskTest:803-810 只断言 catalog，不验证 MySQL 最终 USE/URL。静态全链确认，未运行写库。

## F-126 [P1 条件性游标解释错误] 字符串键转义固定假设 SQL 模式，未绑定执行会话实际配置

- 执行链：DmlBatchLiterals 的 MySQL STRING 固定反斜杠翻倍+单引号翻倍，PG STRING 只翻倍单引号。renderLiteral 仅有 postgres 布尔参数，无 sql_mode/standard_conforming_strings 信息；分批 session 初始化没有强制这两项语义，也没有模式不匹配时拒绝。MySQL parser 虽读取 SQL_MODE，生成边界字面量没有使用该信息。
- 条件与影响：MySQL 启用 NO_BACKSLASH_ESCAPES 时，一个真实反斜杠会在范围 SQL 中变成两个；PG 关闭 standard_conforming_strings 时，原始反斜杠序列可被解释为转义字符。键的比较值因此改变，可造成批范围错误、遗漏/重复或语法失败；包含反斜杠紧邻引号的组合还需专项边界验证，不在未验证前声称可执行任意注入 SQL。默认模式下既有转义可能正确，本项限定非默认但合法会话设置和相应键值。
- 建议：优先把边界作为类型化绑定参数传递，若必须生成 SQL，则明确固定并验证每个执行会话的字符串解释模式，或使用与当前模式一致的方言字面量编码。预检连接的模式不等于未来每个 batch 连接模式，不能只读一次配置便假设恒定。
- 回归验收：MySQL NO_BACKSLASH_ESCAPES on/off、PG standard_conforming_strings on/off，键含反斜杠、n/t、反斜杠+引号及多字节字符；boundary/range/done/recovery 全链比较值保持一致，不扩大谓词，模式变化时明确处理。
- 依据：`DmlBatchLiterals.java:88-123`；`DmlBatchAsyncTask.java:355-366,450-461`；`MyMetaService.java:49-65`；`OpsDiagnosticExecutor.java:126-142`；`MyHooks.configSession`；`PgHooks.java:51-59`。现有字面量测试固定默认模式预期，未涉及会话模式矩阵；未改变任何数据库配置或执行测试。

## F-127 [P1 条件性恢复漏批] done 写失败后补偿保存已前移游标，却仍要求跳过未知批次

- 执行链：DmlBatchAsyncTask 在 persistConfig(done) 前先修改内存 cp：cursor=hi、batchesDone++、intent=null。done 更新抛异常后转 UNKNOWN_FAILED，但没有恢复旧 cp；该分支 persistConfigQuietly 再次写同一已推进的 cp，并输出 unresolvedIntent=true。若第二次保存成功，存储游标已经越过已完成批次；summary 因 intent=null 将 intentSeq 记为 batchesDone+1，而错误文本指向原 seq。
- 具体窗口：批次 N 已提交→第一次 done 保存失败→UNKNOWN 补偿保存成功→终态写回成功。用户核对 N 已执行后选择 SKIP_BATCH；resume 继承已推进的 cursor，再让 runSkipTick 从这个游标重找上界，跳过的是尚未执行的 N+1 批。若补偿保存也失败，则仍可能保留旧游标，两种状态不能用同一个“跳过未知批次”语义处理。
- 影响：人工裁决对象、summary 批号和实际恢复范围不一致，可造成未执行行被跳过；不依赖重复 SQL 或用户误选。该路径与 F-120 的旧 retryPending 导致重放不同，本项是已前移游标和未决标记组合导致漏批。
- 建议：构造独立候选 done 状态，明确区分写库已提交、检查点更新未知和检查点已补偿确认；只有持久化成功后才发布对应内存状态。若补偿已确认 done，则不能继续要求对同一批做 SKIP；若仍未知，保持原批次坐标并让裁决与其绑定。
- 回归验收：intent 保存成功、DML 成功、done 第一次失败、后续补偿成功/失败两种分支；逐一执行 RERUN/SKIP，断言不会多跳一批、seq/lo/hi 与裁决界面一致，且可恢复时仅处理应处理范围。
- 依据：`DmlBatchAsyncTask.java:230-240,537-557,673-718,773-797,825-845`；`TicketSegmentService.java:348-389,401-426`。现有 DmlBatchAsyncTaskTest:590-602,652-663 模拟后续持续抛错，只断言失败消息/状态，没有覆盖第三次补偿保存成功后再恢复。仅静态故障序列分析，未执行故障注入。

## F-128 [P1 条件性历史重放] 已执行分批任务的检查点缺失或损坏时，恢复静默退回初始游标

- 执行链：TicketSegmentService.extractDmlBatchDoneCheckpoint 对旧 task 不存在、configData 解析失败、checkpoint 缺失及读取异常均返回 null；调用方继续 resetSegmentForRerun 并派发。DmlBatchService.seedCheckpoint 对 null/empty 返回全新 checkpoint，cursor=null。UNRESOLVED 裁决只看原段 summary；缺任务的 sweep 以 null summary 判 FAILED，普通失败段检查点损坏也不会因此新增未决标记。
- 条件与影响：旧任务曾完成若干批后失败，随后检查点记录丢失/损坏或读取暂时异常。具备合法重试权限的用户发起普通重试时，系统可能从第一批重新执行，非幂等 UPDATE 会重放已提交批次。即使原段有 UNRESOLVED 并提供单批裁决，失去完整 cursor 后从头重跑仍超出“处理那个未知批次”的范围。当前未证明常规后台清理会必然删掉这些记录，因此限定为检查点不可用的故障恢复场景。
- 已有保护边界：seedCheckpoint 对非空且不可解析的 inheritedCheckpoint 会抛错，但上游已经把旧 configData 解析失败转换成 null，所以这个校验无法阻止实际缺失路径。未开始过的 PENDING/runtime-null 任务可以安全新建，与已经绑定 taskId 并执行过的 FAILED 段必须区分。
- 建议：执行历史存在时检查点缺失应失败关闭，要求找回可信进度或进入显式全量重放风险核对，不将缺失当作零进度。对读取瞬时故障返回可重试错误；原始游标/批次证据应有满足恢复要求的保留策略。
- 回归验收：完成至少两批后失败，再分别模拟 task 缺失、configData 损坏、checkpoint 缺失、读取异常；普通重试不得从头执行。另验证真正未派发的 PENDING 任务仍可初始化，以及持久有效 checkpoint 可正常继承。
- 依据：`TicketSegmentService.java:294-312,348-430,875-905`；`DmlBatchServiceImpl.java:555-567,613-622`。TicketSegmentServiceDmlBatchTest:743-772 明确把缺 task/坏配置后 fresh cursor 固定为成功预期，应纠正此测试目标而非用它证明恢复安全。未删除/损坏实际任务记录或重跑 SQL。

## F-129 [P1 确认暂停屏障缺失] AsyncTask 提前发布 PAUSE/CANCEL，旧执行尚未结束即可恢复新实例

- 执行链：AsyncTaskServiceImpl.cancelSchedule 先 RUNNING→PAUSING/CANCELING，再设置 interrupted 并 f.cancel。CgFutureObj.cancel 仅置 completed/cancelled、同步触发 cancel/final listeners，没有等待或停止执行线程；回调立即写 PAUSE/CANCEL 并从 scheduleTaskMap 移除。ScheduleExecutor.TaskWorker 已在执行的 task.run 继续到返回，之后才检查 future.isDone。
- 恢复交错：DmlBatchControlService.resume 看到 PAUSE 即允许 resumeTask→WAIT_START→新 prototype 执行，旧批次仍在 boundary/DML/检查点阶段。新实例可能把旧实例正在执行的 intent 判为崩溃 UNRESOLVED；旧实例随后又写 done/终态，导致无实际崩溃却进入失败/裁决、checkpoint 被不同实例覆盖。若新实例在旧实例持久化 intent 前启动，还存在两个实例从同一旧 cursor 发出范围 DML 的窗口。不能以 map 已移除证明旧执行已结束。
- 取消交错：状态 CANCEL 也可在批次仍执行时被 sweep 当终态处理，之后人工重试没有旧实例存活屏障。延迟队列中的旧 TaskWorker 未被移除，且 run 入口不先检查 future.isDone，仍可能执行旧 handler 的暂停/取消分支并写状态。此处不以此泛化为所有取消必然重复 SQL。
- Faker Dock 补充：DockTaskController.cancelTask 只对当前 uid 的任务开放，故不是 F-58 的跨用户入口；但 RUNNING Faker 任务走通用 cancelSchedule 后会先经 Future callback 发布 CANCEL，不同步关闭 Worker 工具会话。FakerAsyncTask 只有其 executeTask 再次运行、先通过 hasInstance/tailStatus 且状态尚非 COMPLETE，才检查 isInterrupted 并调用 fakerService.close。若取消发生在一次 tick 已通过中断检查之后、它仍在 updateProcessAndMessage 或 notify 阶段，Future 已完成，TaskWorker 返回后不会再按 Delay 排下一次 tick，工具会话及写线程可继续运行；若下一 tick 先观察到 COMPLETE，也在中断检查前直接 finishTask 而不关闭。普通已排定且尚未运行的 tick 仍可能进入中断分支完成关闭，不能笼统称每次 Dock 取消都会留下工具会话。此处补充通用提前终态在 Faker 上的具体副作用，与 F-478 的正常 COMPLETE 后会话留存共享清理需求。
- 建议：PAUSING/CANCELING 保持到当前执行体和资源真正退出，只有执行拥有者在批次边界确认后才能发布 PAUSE/CANCEL并释放运行所有权。恢复须验证原执行代际已结束，checkpoint/终态写入绑定 attempt；取消延迟任务并阻止已取消旧实例继续执行业务写回。
- 回归验收：在 intent 前、DML 中、done 前及延迟等待阶段暂停后立即恢复/停止后重试；同一批次最多一个执行拥有者，正常暂停不被误判崩溃，旧实例不覆盖新实例 checkpoint。Faker 另固定“中断检查后、delayTask 前”与“延迟 tick 已排定、状态先 COMPLETE”两个窗口从 Dock 取消，断言任务 CANCEL 只有在 Worker 工具会话和写线程已实际停止后发布；覆盖跨 console 恢复与回调失败，MySQL/PG 均验证真实写入次数。
- 依据：`AsyncTaskServiceImpl.java:206-223,260-274,326-348,420-429`；`CgFutureObj.java:167-199`；`ScheduleExecutor.java:143-167`；`AsyncTask.java:43-62`；`DmlBatchControlService.java:129-140`；`DmlBatchAsyncTask.java:155-187,537-551,773-780`。DmlBatchControlServiceTest 使用 mock AsyncTaskService 只验委托，不证明框架等待当前批次完成。静态交错确认，未暂停/恢复实际任务。

## F-130 [P2 条件性调度停滞] ScheduleExecutor 只唤醒已 WAITING 线程，队列判空到 park 之间可漏通知

- 执行链：worker poll 返回 null 后检查 tasks.isEmpty，再 LockSupport.park；submitTask（包括 timer 延迟回调）入队后 wakeUp 只对 getState()==WAITING 的线程 unpark。若提交发生在最后一个可用 worker 判空之后、真正 park 之前，该线程仍 RUNNABLE，唤醒被跳过，随后进入无限期 park。
- 影响：没有其他可用消费者或后续提交时，已接收任务留在队列里不执行，数据库可能已记为 RUNNING。单工作线程配置可直接形成此窗口；多线程只有全部可消费线程处于对应空闲交错或其他线程长时占用时才持续停滞。dispatcher 扫描 WAIT_START 并不会重新提交已 RUNNING 的队列项，不能依赖它自动修复。
- 建议：使用 BlockingQueue 等队列等待原语，或让 unpark 的 permit 机制覆盖尚未 park 的消费者，不依赖线程状态瞬时快照作唤醒条件；关停路径与此协议保持一致。
- 回归验收：屏障停住唯一 worker 于 empty→park 窗口后入队，再放行且不提交第二任务，首任务仍必须执行；覆盖 timer 延迟入队、全空闲多线程、部分线程长时阻塞与关闭，验证无漏调度/重复执行。
- 依据：`ScheduleExecutor.java:98-140`；`AsyncTaskServiceImpl.java:156,195-223`；`DmExecAsyncTaskMapper.xml:103-115`。未找到相应 ScheduleExecutor 专项源码测试，未运行并发实验。

## F-131 [P2 条件性终态丢失] AsyncTask 终态写库失败被 Future listener 吞掉，运行实例仍被移除

- 执行链：CgFutureObj.completed/failed/cancel 先将 Future 置完成，再触发业务 listener；AsyncTaskServiceImpl listener 调 updateStatusTo 保存 COMPLETE/FAILURE/PAUSE/CANCEL。若数据库此时抛错，triggerListener catch(Exception) 直接忽略，随后 final listener 仍移除 scheduleTaskMap；Future 已完成不会重试终态提交。
- 影响：一次瞬时数据库失败可以留下无执行实例的 RUNNING/PAUSING/CANCELING 行；queryWaitTask 仅扫描 WAIT_START，pauseTask 对 RUNNING 且无本地实例还会提示“可能运行于其他 console”。进程重启将残留 RUNNING 重置 WAIT_START，不是补报原终态，通用 handler 可能再次执行其业务；具体是否重放副作用取决于 handler，不声称所有 handler 必然重复写库。分批/gh-ost 有自己的链状态补偿，也不代表通用任务行终态会自动修正。
- 建议：将待持久化终态与执行完成分开管理，可靠重试终态写回并暴露失败；只有持久化或可靠转存补偿后才释放管理所有权。重启优先恢复结果证据，而不是把未知执行结果直接当作待运行。
- 回归验收：业务正常完成、失败、暂停和取消四路径各注入一次终态 update 异常，数据库恢复后应收敛且不再执行已完成业务；核对 map、Future、DB 状态和事件一致，重启恢复不丢原始结果。
- 依据：`CgFutureObj.java:118-139,143-164,167-199,202-209`；`AsyncTaskServiceImpl.java:208-219,226-274,354-373`；`DmExecAsyncTaskMapper.xml:55-65,103-115`。FutureTest 仅测正常完成监听次数，未覆盖状态写失败；未注入数据库故障或运行任务。

## F-132 [P2 确认模拟任务终态误报] Faker 会话消失直接按完成处理，未区分执行中断

- 执行链：FakerAsyncTask 每 tick 先检查 hasInstanceById；返回 false 就 finishTask(null)，首 tick 仅先写一条不存在提示。框架 completed 回调随后写 COMPLETE，默认消息为 Finish。hasInstanceById→ToolsService.hasSession→worker 内存 sessionMap，只证明会话是否存在，没有读取持久成功结果。
- 影响：worker 重启导致会话丢失、工具会话被关闭等情况下，未达到目标数量的模拟任务也可被标 COMPLETE；此前可能已提交部分生成/更新/删除数据，状态不能证明全量完成。网络请求直接抛错走的是其他失败路径，本项限定能够返回 false 的会话消失场景。首 tick 的不存在提示还会被默认 Finish 覆盖；正常收到 FakerRunStatus.COMPLETE 是另一条有依据的完成路径。
- 建议：丢失会话且无可信成功证据时标失败/结果未知，并保留可核对的最后进度，不能据不存在推断完成；显式用户终止与自然成功分别记录。恢复不得未经核对重新生成全部数据。
- 回归验收：正常完成、运行中 worker 重启并重连、未完成时关闭会话、网络异常、任务 tracker 首 tick 前会话消失；最终状态和实际生成数量一致，部分成功诚实披露，不伪报 COMPLETE。
- 依据：`FakerAsyncTask.java:46-63`；`FakerServiceImpl.java:239-240`；`ToolsServiceImpl.java:84-91`；`ToolsRServiceProvider.java:45-46`；`ToolSessionManagerImpl.java:46,78-80`；`AsyncTaskServiceImpl.java:242-250`。静态终态链确认，未重启 worker 或生成模拟数据。

## F-133 [P1 条件性孤立迁移] gh-ost 启动线程未与 close 协调，关闭返回后仍可能启动进程

- 执行链：GhostTools.start 创建 daemon runner 并立即返回，runner 之后才执行 GhostExecutor.startBlocking→ProcessBuilder.start→this.process=process。GhostTools.close 只在 executor.isAlive=true 时写 panic/等待退出；进程引用尚为 null 时直接 clean，未设置永久 closed/cancelSpawn 标记，也未 join runner。spawnRejected 只防重复 start，不感知 close。
- 交错：START 已返回但 runner 尚未 spawn，console 建档失败触发 closeQuietly 或用户关闭会话；worker 移除 sessionMap，close 见无进程返回并清标志。runner 随后仍可创建 gh-ost，并继续用原配置执行迁移，平台却已释放会话/容量且没有可靠控制句柄。若 spawn 已发生但 process 引用尚未发布，也有同类窗口。
- 已有保护边界：进程正常被引用后 close 有 panic→等待15秒→强杀，startBlocking finally 也尝试杀掉存活进程；问题是尚未发布的启动无法被这些检查覆盖。已有 ToolObject closed CAS 不会通知已捕获 exec 引用的 runner 停止，不能替代启动/关闭状态机。
- 建议：将启动预约、进程发布与关闭放入同一生命周期协议；close 先永久禁止后续 spawn，再等待正在启动的 runner 移交/退出，确保所有产生的进程都被拥有和清理。关闭失败不能提前释放迁移并发额度并宣称成功。
- 回归验收：在 runner 开始前、ProcessBuilder.start 前后、process 字段赋值前设置屏障，START 后立即 close 或模拟 AsyncTask 建档失败；close 返回后无进程继续启动/写库，重复关闭/启动明确拒绝，进程和会话额度归零。
- 依据：`GhostTools.java:258-270,282-309`；`GhostExecutor.java:192-225,380-402`；`GhostServiceImpl.java:660-670`；`ToolSessionManagerImpl.java:131-144`；`ToolObject.close`。GhostToolsTest:475-495 先等完成、549-574 不启动进程即 close，均未覆盖启动/关闭交错。未启动外部工具或操作会话。

## F-134 [P1 条件性发布误成功] gh-ost ABORTED 的追踪任务 COMPLETE 被发布补偿扫描当成迁移成功

- 执行链：GhostAsyncTask 收到 ABORTED 时调用 writeBackTerminal(success=false)，但随后仍 finishTask，框架保存 AsyncTaskStatus.COMPLETE；正常失败回调本应将发布段置 FAILED。若 onReleaseGhostTerminal 抛异常，writeBackTerminal 只记日志，释放会话并继续 finishTask。ReleaseSegmentService 的补偿扫描见 task.status=COMPLETE，直接 advanceUnderLock(success=true)，不检查已捕获的 cfg.lastStatus=ABORTED 或 task 结果消息。
- 条件与影响：release-bound gh-ost 实际终止，失败回调未写回/事务失败，而任务完成状态随后成功持久化。扫描可把未完成迁移标成成功并推进后续段/发布汇总。正常失败回调成功时段已终态，扫描不走该分支，因此不是所有 stop 都误成功；若控制取消先把 task 置 CANCEL，也会走失败分支。关键是 ABORTED→COMPLETE 加丢失失败回调这一合法窗口。
- 对照：工单 TicketSegmentService/GhostGroupCompletionService 对终态但回调丢失采用失败处理；发布实现虽注释称 mirror，实际新增 COMPLETE→success 推断并不成立。追踪任务结束不等于外部迁移成功。
- 建议：持久化独立的工具终态/结果证据并由补偿复用；只有明确 COMPLETED 及对应执行绑定才判成功，ABORTED/FAILED/未知不得从 AsyncTask.COMPLETE 推断为成功。正常回调和补偿使用同一结果解释规则。
- 回归验收：release-bound COMPLETED/ABORTED/FAILED 三态分别注入回调失败，然后让 AsyncTask 终态落库并执行 sweep；仅 COMPLETED 可推进成功。验证 ABORTED 先失败回调异常、后 COMPLETE 保存成功的窗口，以及 CANCEL 竞争与重复 sweep。
- 依据：`GhostAsyncTask.java:96-110,182-189`；`GhostServiceImpl.java:884-917`；`AsyncTaskServiceImpl.java:242-250`；`ReleaseSegmentService.java:603-645,648-680`；对照 `TicketSegmentService.java:1049-1069`。GhostAsyncTaskTicketHookTest:129-138 明确 ABORTED 使用 Finish，release 测试只覆盖 COMPLETED/FAILED 的正常回调；未执行真实迁移或补偿扫描。

## F-135 [P1 确认恢复证据不足] gh-ost 重试仅凭同名列存在就认定 ADD COLUMN 已成功

- 执行链：GhostResumeProbe.parseSingleAddColumn 只返回表名/列名，丢弃列定义；GhostServiceImpl.probeAddColumnLanded 查询 information_schema.columns COUNT，cnt>0 返回 true。TicketSegmentService.resumeGroupUnderLock 对此直接 advanceUnderLock(success=true)，可推进后继段或聚合完成，不比较目标列类型、长度、默认值、可空性、位置或其他 ADD 属性。
- 条件与影响：计划 ADD c INT NOT NULL，但迁移失败后其他操作创建了同名 c VARCHAR(64)，或目标原本已有不符合定义的同名列导致迁移失败；合法重试会把该段当作已落地，目标结构与冻结 SQL 不一致。普通预检若先拒绝重复列可阻断后一种情况，但不能覆盖首次预检之后外部结构变化。存在列不证明本次目标效果已满足。
- 现有快照边界：重试前 captureIfMissing 只是保存首次/补缺失前置结构，已 CAPTURED 直接返回，不承担目标列定义比较；工单行锁也不能阻止数据库外部 DDL。此项与 F-134 的 tracker 状态误读不同，是主动数据库探测本身证据不足。
- 建议：只在能够证明冻结 ADD COLUMN 的全部目标定义一致时接受幂等成功；无法可靠解析/比较时保持未知或失败并要求核对，不把同名对象自动当成迁移成功。必要时结合前置快照与执行代际证据。
- 回归验收：同名正确列、错误类型/长度/default/nullability/顺序、预先存在列、失败后人工添加同名列、复杂定义无法判断；只有确证达到目标才成功推进，否则不能启动依赖新结构的后继 SQL。
- 依据：`GhostResumeProbe.Target/parseSingleAddColumn`；`GhostServiceImpl.java:348-392`；`TicketSegmentService.java:323-346`；`SchemaSnapshotServiceImpl.java:140-147`。GhostServiceImplTest:1722-1731 只给 COUNT=1 即期待成功，TicketSegmentServiceTest:686-722 mock true 后期待推进，未验证列定义。未查询真实表或执行重试。

## F-136 [P2 条件性日志读取放大] gh-ost 每页日志全量加载，长期迁移轮询消耗随日志增长

- 执行链：GhostExecutor.pumpOutput 持续追加 main.log；GhostTools.tailLog 每次调用先逐行读完整文件到 LinkedList，再选取约25行返回，既没有总读取/内存上限，也没有按 offset 的增量读取。工单 GhostGroupPanel 在非终态跟随模式定时调用该接口，同一份不断增长的日志反复被加载。
- 影响：长时间/verbose 迁移的日志越大，每次普通查看的 I/O、堆分配和 GC 成本越高；多个查看者进一步放大 worker 压力。返回页面只有25行并不限制服务端消耗；正常数十行测试不会揭示此问题。此项不声称默认每次轮询都会 OOM。
- 建议：最新页采用有界尾部读取或环形缓冲，历史页使用稳定字节偏移/索引与上限，限制单行和单次解析预算并明确轮转语义；不能只截返回列表而保留全文件加载。
- 回归验收：小日志、百万行日志、超长单行、并发查看、正在追加/轮转、终态最后一页；同页大小请求内存有界，尾部读取不随全历史长度线性膨胀，日志无重复/漏页。
- 依据：`GhostTools.java:219-249`；`GhostExecutor.java:277-305`；`GhostGroupPanel.vue:217-230,252-273`。GhostToolsTest:514-537 仅40行分页测试；未生成大日志或运行压力测试。

## F-137 [P2 条件性容量泄漏] gh-ost 终态关闭会话失败后没有可靠清理重试

- 执行链：GhostAsyncTask 先 writeBackTerminal 推进工单/发布段状态，再 releaseChainSession，随后 finish/failedTask；releaseSessionQuietly→closeQuietly 捕获 RPC RuntimeException 仅日志。若关闭请求未到 worker，ToolsService.closeSession 也不会删除 console 会话行，worker sessionMap 和工具计数仍保留。追踪任务终止后不再轮询，工单 sweep 只探测 EXECUTING 组，release probe 只探测 EXECUTING stmt，已成功写回的终态对象不再触发释放补偿。
- 影响：一次清理 RPC 故障可留下已经结束迁移的工具会话，占用 gh-ost 并发额度；当前每 worker 对 GHOST 的上限为2，累计两次残留就可能阻止后续迁移。ToolSessionManager 的定时清理代码未启用，不能依赖 idle 回收。管理员显式 close/重启可能释放，但不是自动收敛。若 RPC 已实际关闭 worker、只丢返回，则不会泄漏 worker 槽，需区分。
- 建议：将终态资源清理作为可持久重试的独立阶段，保留 sessionId/owner/worker，成功确认关闭才结清；扫描包含待清理的终态任务，并保持业务终态不被清理错误回滚。
- 回归验收：终态回调成功，关闭 RPC 首次未送达/丢返回/worker 重连三类故障；不人工干预最终会话与工具计数归零，连续多次迁移不因残留达到2槽上限。
- 依据：`GhostAsyncTask.java:96-110,216-225`；`GhostServiceImpl.java:1050-1054,1570-1575`；`ToolsServiceImpl.java:140-152`；`ChangeApprovalHandler.java:178-182`；`ReleaseSegmentService.java:604-607`；`ToolSessionManagerImpl.java:49-68`；`AbstractToolsResourceManager.java:60-75,83-94`；`DmToolConfigServiceImpl.java:47-54`。GhostAsyncTaskTicketHookTest:174-182 只保证清理异常不阻断任务，未验证后续清理；未调用关闭接口。

## F-138 [P2 条件性删除记录覆盖] gh-ost 状态采集整体回写旧配置，可清除已保存的旧表删除标志

- 执行链：tailStatus/tailLog 先 requireTenantTask 取得 task.configData，再请求 worker；captureSessionState 基于该旧对象修改 lastStatus/oldTableName，并通过 persistTaskConfig 整体覆盖 config_data。dropOldTable 独立读取配置，执行 DROP 后写 oldTableDropped/oldTableDropUid/oldTableDropTime，同一 JSON 无版本 CAS/字段级合并。
- 交错：轮询 A 在任务仍 RUNNING 时读取 oldTableDropped 空的快照并阻塞于 RPC；tracker 完成迁移并持久化终态；用户 B 合法删除旧表并保存 dropped=true；A 随后取得 COMPLETED 响应，与自己的旧 lastStatus 不同，触发整体写回，把 B 的删除字段恢复为空。即使轮询为表面读取入口，也会改变持久状态。
- 影响：界面/任务记录可重新显示旧表未删除并丢失删除人/时间，重复删除请求可能再次到达数据库并报表不存在；已独立写入的操作审计未必丢失，不能称所有审计被抹除，也不据此声称必然误删其他表。lastStatus 本身也可能因响应乱序回退。
- 建议：对采集状态与不可逆用户动作分离持久字段，或锁内重读+版本条件更新，只更新本次拥有的字段；终态单向推进，oldTableDropped=true 不可被旧采样覆盖。
- 回归验收：阻塞旧状态 RPC，完成迁移并删除旧表后再返回旧请求，删除标志/操作者/时间必须保留；交错 tailLog/tailStatus 与多客户端采样，终态不回退。
- 依据：`GhostServiceImpl.java:842-864,869-917,1095-1106,1141-1144,1525-1534`；`GhostAsyncTaskConfig.java:46-54`。GhostServiceImplTest:696-725、896-919 分别验证单次状态采集和删除，未覆盖交错。仅静态并发推演，未删除实际旧表。

## F-139 [P1 确认结构比较遗漏] PostgreSQL 列类型和索引方法未进入结构指纹，可将不同结构判为一致

- 执行链：PgMetaProviderUtils.convertColumn 将类型写入 sqlType 与 PostgreAttributeNames.DATA_TYPE/COLUMN_TYPE；属性键包含数据库方言命名空间，AttributeUmiData 按完整 key 精确读取，不会自动映射到 MySQL。SchemaFingerprintUtils.blockColumn 却只读取 MyUmiAttributeNames.DATA_TYPE/COLUMN_TYPE，既不读 PG 属性也不读 sqlType。canonicalJson 同样复用 blockColumn，不能提供第二层类型校验。
- 另一个同根实例：PG convertIndex 将 btree/hash 等访问方法放在 PostgreAttributeNames.INDEX_TYPE，而通用 idx.type 只有 Normal/Unique；canonicalIdx 只比较名称、通用 type 和列清单，没有读取访问方法及排序/opclass 属性。后续追完整 RPC 链发现当前治理调用的 loadSelectObject 根本未加载索引（F-155）；因此此处索引方法遗漏是完整对象传入规范化函数时仍存在的第二层缺口，不再将 convertIndex 误作当前治理请求必经路径。列类型遗漏的实际调用链不受此修正影响。
- 条件与影响：独占表走完整结构差异门禁时，如果其他已纳入字段相同，无默认值的 json/jsonb 类型差异，或同名同列普通索引的 btree/hash 差异，可产生相同指纹及 canonicalJson。ReleaseSchemaDiffServiceImpl 据此返回 PASS；这不是 hash 碰撞，而是哈希输入遗漏真实结构。长度、精度、可空性等仍参与比较，不声称全部 PG 类型变更都会漏报。shared_flag=1 的既定跳过策略与本项不同。
- 建议：按真实 MySQL/PG 元数据模型构建方言感知的规范化结构，纳入类型身份、生成/identity、collation、索引访问方法及其他明确要求比较的语义；无法取得必要属性时返回不可验证。指纹格式需版本化并明确已有冻结快照的升级策略，不直接把旧格式与新格式混比，也不能改历史 migration。
- 回归验收：使用实际 PG provider 产出的对象串联快照冻结与生产 diff；分别覆盖 json/jsonb、数组/标量、生成列/identity、同名 btree/hash、索引排序及 opclass。只改变关键属性应 BLOCK；完全一致应 PASS；MySQL 类型/长度/默认值与既定 ENGINE/comment WARN 策略不能退化。
- 依据：`SchemaFingerprintUtils.java:200-255,277-284`；`PgMetaProviderUtils.java:589-649,668-676,699-739`；`PostgreAttributeNames.java:28-29,45-46`、`MyUmiAttributeNames`、`AbstractAttributeNames.getCodeKey`、`AttributeUmiData.getAttribute`；`SchemaSnapshotServiceImpl.java:164-174`；`ReleaseSchemaDiffServiceImpl.java:221-241`。已读 SchemaFingerprintUtilsTest，类型夹具及类型变更断言均使用 MySQL 属性，不能证明 PG 类型比较通过；未运行测试或查询真库。

## F-140 [P1 条件性门禁降级] 采集失败的快照不被传播，生产门禁将全部缺失误认旧版或漏查部分表

- 2026-10-19 方案对照补充：C4 design §2 明确采用“整单零快照≈legacy”近似，父 PRD O-C4-1 与 C4 check 第 9 点已登记“新单全量捕获失败”误判。因此全缺失分支归类为已知设计残余风险，而非未按方案实现；本项其余“单 stmt 部分缺失”与“一次性放行无消费状态”应分别核对，不能因全缺失风险已接受就一并排除。风险接受记录也不等于真实部署已验证安全。
- 执行链：SchemaSnapshotServiceImpl 捕获实时元数据异常后写 FAILED 行并返回，V2GroupDispatch/TicketSegmentService 随后仍创建并启动预发任务。预发 SQL 可以在瞬时故障恢复后成功。发布 collectSourceEntries 不校验快照完整性，读取快照异常还转换为空集合；propagateSnapshots 只复制 CAPTURED，丢弃 FAILED。
- 全缺失：新建发布单若所有表均为 FAILED/无行，发布侧整单零快照。ReleaseSchemaDiffServiceImpl 以 queryByReleaseId 为空推断“legacy release”，返回 PASS+SNAPSHOT_MISSING_LEGACY，不检查版本/采集结果，也没有落库的一次性消费标记。该分支在默认 fail-closed=true 下同样通过，不需要显式 override。
- 部分缺失：同一 stmt 有 t1 CAPTURED、t2 FAILED，传播后只剩 t1；diff 只遍历已有行，不核对预期表集合，t2 的结构漂移不参与比较。另一 stmt 有快照时，本 stmt 完全零行的路径确实会 UNVERIFIABLE；这个已有保护不覆盖“整单全空”和“单 stmt 部分缺失”。
- 影响边界：常规租户、预发成功、审批、SQL hash/plan 与前置对象存在性检查仍存在，本项不是跳过所有门禁。但这些检查不证明预发前与生产结构一致，例如两侧同名表均存在而已有列类型不同，ADD COLUMN 的存在性预检不能替代缺失的结构比较。不能把明知失败的证据作为历史兼容放行。
- 建议：冻结并传播预期对象集合、采集状态、来源/格式版本；合并或执行前要求每个应比较对象都有可信的预发前基线。现代工单采集失败/读取失败必须明确不可验证；历史兼容依据显式版本/迁移标识及可审计授权，而不是空行推断。预发已执行后不得直接用当前结构补拍并冒充 pre-before。
- 回归验收：新工单全部 FAILED、部分 FAILED、快照查询瞬时异常、真正旧版无快照、其他 stmt 有快照但当前缺失分别串联预发完成→创建发布→审批→执行；现代缺失场景必须拒绝结构门禁或走显式授权，不能落 legacy PASS。核对 MySQL/PG 两类 provider 的失败恢复及重试，验证已有完整快照路径不变。
- 依据：`SchemaSnapshotServiceImpl.java:127-136,205-228`；`V2GroupDispatch.java:121-125`；`TicketSegmentService.java:180-187`；`ProdReleaseServiceImpl.java:1623-1629,1647-1678`；`ReleaseSchemaDiffServiceImpl.java:118-134,159-173`。SchemaSnapshotServiceImplTest:249 起断言采集失败不抛；ReleaseSchemaDiffServiceImplTest:194-225 只用整单是否空行区分 legacy/new，没有证明来源失败与历史版本可区分。仅静态链路确认，未制造故障、执行 SQL 或发布。

## F-141 [P2 确认顺序预检模型不完整] CREATE/RENAME 只改变表存在性，后续列检查误判合法 SQL

- 执行链：evaluateCreateTable 只调用 delta.applyCreateTable，不解析或保存建表列；evaluateRenameTable/ALTER RENAME 只变更新旧表名的 created/dropped 集合，不迁移 liveCache 和列/索引增量。getLiveTable 对 isCreated(table) 直接返回 liveCache.get(table)，新表缓存为 null；checkColumnExists 将其视为列不存在，而不是结构未知。
- 最小场景：MySQL/PG 同一组原始 SQL 为 CREATE TABLE t1 (id int); CREATE INDEX idx ON t1 (id);，数据库中初始没有 t1，按顺序执行合法，但生产预检第二条会 BLOCK“id missing”。MySQL RENAME TABLE old_t TO new_t 或 PG ALTER TABLE old_t RENAME TO new_t 后，CREATE INDEX idx ON new_t (id) 也丢失 old_t 已有的 id 信息。
- 相反方向：CREATE TABLE t1 (id int); ALTER TABLE t1 ADD COLUMN id int; 中已声明的 id 同样没有进入模型，预检可错误通过重复加列。独立语句或 ADD COLUMN 后引用新增列已有专门增量记录，不属于此缺口。IF NOT EXISTS 对实际已存在表也无条件标 created，未先加载该表时后续已有列检查可同样误报。
- 建议：顺序模型必须携带建表后的对象定义及 rename 的完整身份迁移，DROP/重建清理旧增量；IF NOT EXISTS 区分真实 no-op 与创建。解析不了定义时明确结构未知并按既定不可验证策略处理，不能用 null 断言不存在。
- 回归验收：MySQL/PG 分别验证 CREATE→CREATE INDEX、CREATE→DROP COLUMN、重复 ADD 已声明列、RENAME→CREATE INDEX、ADD→RENAME→引用新增列、IF NOT EXISTS 已存在表→索引、DROP→重建后不继承旧列/索引。合法序列不得误阻断，重复定义不得被当作已验证通过。
- 依据：`ReleaseSchemaPrecheckServiceImpl.java:386-399,437-450,481-505,610-623,788-796,826-835`；`SchemaDeltaModel.java:80-123`。现有测试 delta_createTableThenAddColumn_passes:559-571 仅验证添加一个不同的新列，rule_renameTable_valid_passes:415-423 只测单条 rename，没有验证后继语句引用原有结构；未运行测试或数据库序列。

## F-142 [P2 确认快照范围过期] SQL 重提沿用 stmtId，已移除对象的旧快照仍传播到发布门禁

- 执行链：GovTicketV2ServiceImpl.resubmit 保存旧 SQL revision 后在同一 group/stmtId 上改写 sql_content、precheck_result 并清空 exec_segments，没有同步当前版本的快照范围。captureIfMissing 只遍历新 SQL 对象补缺，原 CAPTURED 行不变。schema mapper 按 stmtId 返回全部历史对象，没有 SQL hash/revision 条件；ProdReleaseServiceImpl 复制全部 CAPTURED 行而不核对当前 SQL 涉及对象，diff 随后逐行比较。
- 最小场景：原组操作 a，采集 a 成功，但 SQL 执行失败；合法修订改为仅操作 b，预发成功后合并发布。旧 a 快照仍与新 b 快照一起冻结；即使生产 b 完全满足新 SQL，生产 a 与旧预发 a 不同或不存在，仍会使本次仅涉及 b 的发布 BLOCK。此场景不要求并发重提，与 F-115 的并发版本覆盖不同。
- 边界：first-capture-wins 对同一执行计划保留原始基线有合理用途，不能简单把所有快照覆盖成重试时状态；问题是缺少“历史证据”与“当前版本应参与门禁的对象集合”的分离。旧快照参与 computeSharedTables 还会污染共享对象计数，具体端到端影响需单独核验，不据此推断任意越权执行。
- 建议：快照与冻结 SQL 版本/对象身份关联，保留旧证据但门禁只使用本版本要求的可信基线；重提改变目标时明确旧版已发生副作用的处理，不能把删除旧快照等同回滚数据库。新增目标须在对应执行前采集。
- 回归验收：失败后 a→b、a+b→b、同表 SQL 修订、多次重提又引用 a、已有部分执行副作用等序列；当前门禁范围与冻结 SQL 一致，历史证据仍可追溯。MySQL/PG 均验证无关 a 的结构变化不阻断只涉及 b 的发布。
- 依据：`GovTicketV2ServiceImpl.java:1373-1412`；`SchemaSnapshotServiceImpl.java:98-103,127-147`；`DmTicketStmtSchemaMapper.xml:38-58,69-80`；`ProdReleaseServiceImpl.java:1623-1629,1660-1675,1761-1770`；`ReleaseSchemaDiffServiceImpl.java:159-173,202-218`。GovTicketV2ResubmitExternalTest:184 使用 mock SchemaSnapshotService，不能证明真实快照集合随修订收敛。未重提真实工单或修改数据库记录。

## F-143 [P2 确认备份对象失真] 自动备份模板丢弃限定名，PG 自动加引号还改变裸标识符语义

- 执行链：RollbackSqlGenerator.extractTableName→lastComponent 删除所有引号并只保留最后一个点后的文本，再 quoteIdent 包装为 MySQL 反引号或 PG 双引号。generateDmlRollback 将该简化名称直接用于 SELECT 源表；GroupInput.targetLabel 只是多组注释，不会补回对象限定或切换上下文。
- 例子：UPDATE archive.orders SET status=1 WHERE id=42 在默认 schema/database 中执行时，模板却从未限定的 orders 备份；默认位置有同名表可备份错对象，没有则报错。PG UPDATE Orders ... 的裸 Orders 实际折叠为 orders，模板 FROM "Orders" 则查大小写敏感的另一个名字；PG 表名 "audit.log" 内部的点也被当分隔符截为 log。
- 影响边界：生成结果保存为 roll_back_sql，明确是需人工确认的 BACKUP_TEMPLATE，所查路径没有自动执行备份或声称备份已经完成。本项是提供给用户的可执行备份语句对象错误，不声称后台已经误备份/自动恢复了生产数据。模板提醒不能使错误对象等价于原 SQL 目标。
- 建议：通过方言解析保留完整对象身份及 quoted/unquoted 语义，按实际上下文解析后分别引用 catalog/schema/table；无法可靠提取时输出明确的不完整建议，不生成指向简化同名表的 SQL。源表与备份落点分别明确，不混用展示 label 作为执行上下文。
- 回归验收：MySQL 跨库同名表、PG 跨 schema 同名表/裸大写/带引号大小写/引号内点/转义引号；模板的源对象必须与原 DML 完全相同。人工确认模式和恢复类型标识保持诚实，不把模板存在当备份成功。
- 依据：`RollbackSqlGenerator.java:277-298,345-352,375-404`；`GovTicketV2ServiceImpl.java:330-352,3090-3094`；`ApprovalControlServiceImpl.java:1150-1156`。RollbackSqlGeneratorTest:148 的 qualifiedTableName 反而固定“仅最后分量”的预期，PG 测试:243 仅验证小写裸表双引号输出；未运行生成器/SQL或读取实际数据。

## F-144 [P2 确认备份条件提取错误] 自动模板把第一个 WHERE 当外层条件，未保留别名与 PG RETURNING 边界

- 执行链：extractWhereClause 用 P_WHERE.matcher.find 获取原文第一个 WHERE 后的全部文本，只删除尾部分号；没有词法引号/注释/括号层级处理。generateDmlRollback 直接拼到 SELECT 源表之后，且没有原 UPDATE/DELETE 的别名或 FROM 关系。P_JOIN 仅关键字正则，不能证明提取的是单表外层谓词。
- 最小例子：UPDATE t SET v=(SELECT max(x) FROM s WHERE flag=1) WHERE id=42 会提取 flag=1) WHERE id=42，生成语法错误的备份 SELECT。UPDATE t AS a SET v=1 WHERE a.id=42 生成 FROM t WHERE a.id=42，别名 a 未定义；PG DELETE FROM t WHERE id=42 RETURNING id 会把 RETURNING id 也带入 CREATE TABLE AS SELECT。字符串字面量中的 WHERE 还可能提前截取。
- 影响边界：本项只确认保存/展示的模板不正确，可能让人工变更前备份步骤失败；没有自动执行链，不能写成平台已丢失数据。原 SQL 可被正常 parser 拆分/预检，不代表这个独立的正则模板生成器解析正确。
- 建议：复用方言解析器定位实际修改目标、外层谓词、别名及必要源关系；复杂 UPDATE FROM/多表/子查询无法可靠表达时明确降级为待人工完成的方案。不能把语法无效片段标注为“WHERE 条件保留”的完整模板。
- 回归验收：MySQL/PG 单表简单 WHERE 保持正确；增加 SET 子查询含 WHERE、字符串/注释含 WHERE、表别名、PG RETURNING/UPDATE FROM、DELETE USING、MySQL ORDER BY/LIMIT，确认生成语句可解析且备份范围符合原修改对象。测试应校验完整语义，不仅 contains(WHERE...)。
- 依据：`RollbackSqlGenerator.java:94-97,285-298,355-372`；`RollbackSqlGeneratorTest.java:48-75,243-252`。当前已读测试主要验证简单条件字符串与 JOIN 降级，未证明上述边界正确；静态推导，无 SQL/测试执行。

## F-145 [P2 确认备份模板命名冲突] 同组多条同表 DML 生成相同备份表名，第二条备份不能正常创建

- 执行链：generateForGroup 在循环外生成分钟级 timestamp，每条 generateDmlRollback 都使用 table + _bak_ + timestamp；声明的语句 index 只用于展示分类，没有进入备份对象名，也没有按源表合并多个备份条件。
- 最小场景：UPDATE t SET v=1 WHERE id=1; DELETE FROM t WHERE id=2; 会输出两条同名 CREATE TABLE t_bak_时间 AS SELECT，条件分别为 id=1 和 id=2。用户按模板顺序执行，第二条因表已存在而失败，不能获得这两条变更所需的完整备份集合。不同工单同分钟、同表生成也可能冲突，但本项不依赖并发或时钟巧合：同组共用 timestamp 是确定的。
- 边界：生成器不自动执行 SQL；没有 DROP/覆盖旧备份逻辑，不声称它会直接删除第一份备份。风险是模板无法整体执行及后续数据缺少预期备份。简单增加 IF NOT EXISTS 会静默跳过第二份数据，不是正确修复。
- 建议：给备份对象建立稳定且唯一的工单/组/语句身份，并遵守 MySQL/PG 标识符长度限制；或按明确的执行前快照策略合并同表受影响范围。重复生成/执行时必须验证已有备份归属及完整性，不默认为可复用。
- 回归验收：同表两条/多条 UPDATE/DELETE、重叠与不重叠条件、多组同名表、不同工单同分钟、长表名和重试；整份模板中备份对象无冲突且各变更的备份范围完整。
- 依据：`RollbackSqlGenerator.java:81,203-229,277-298`；RollbackSqlGeneratorTest:133 多语句测试使用不同表 t1/t2，没有覆盖同表命名冲突。仅静态检查，未创建备份表。

## F-146 [P1 确认巡检失败误报一致] 单表元数据读取异常被转换成不存在，两侧失败可报告 DONE 无差异

- 执行链：patrolPair 先取得两侧表清单，对 common 表逐个 fetchTable；fetchTable 捕获实时读取异常只记日志并返回 null，fingerprintOf(null) 返回 NON_EXISTENT_FINGERPRINT。两侧读取同一表均失败时两个指纹相等，不生成差异项；compared 仍递增，result.partial 未设置，executeRun 最终可保存 DONE、unexplained=0、error=null。
- 条件：清单读取成功，之后 worker/RPC/权限/连接发生故障使详细结构读取失败；不要求表真实消失。单侧失败则会把真实的读取失败记录成结构 MISMATCH/缺失，且可被已有发布解释分类隐藏在非 UNEXPLAINED 项中。listLeaf 自身抛错会走 PARTIAL，这个正确分支不能覆盖被 fetchTable 吞掉的异常。
- 影响：巡检报告不能区分“两侧一致”与“两侧均不可读”，使监控提供错误的完成/一致性证据；不是生产发布门禁自动放行的同一代码路径。F-139 的 PG 指纹字段缺失也被此巡检复用，但属于另一已记录根因。
- 建议：将对象不存在、元数据不可读取和成功结构分成明确结果；读取失败必须形成未验证项及 PARTIAL/FAILED 汇总，不参与正常指纹相等判断。保留目标/失败阶段并提供可控重试，不能仅依赖服务日志解释成功报告。
- 回归验收：两侧清单成功后分别单侧/双侧实时读取异常、真正单侧消失、两侧正常一致、列表读取异常；只有成功取得证据才允许报一致，错误结果及汇总状态与明细相符。MySQL/PG 均覆盖。
- 依据：`SchemaPatrolServiceImpl.java:325-335,345-360,473-486,627-644`。SchemaPatrolServiceImplTest:548-559 只在 listLeaf 抛错验证 PARTIAL，450 起的一致测试给双方正常结构，没有覆盖实时 fetch 异常；未运行巡检/RPC/故障注入。

## F-147 [P2 确认巡检对象身份合并] 表名一律忽略大小写，漏掉 PG 和大小写敏感 MySQL 的独立对象

- 执行链：两侧清单都转成 String.CASE_INSENSITIVE_ORDER 的 TreeSet，onlyPre/onlyProd/common 同样使用该比较器；同侧两个仅大小写不同的名字在此被合并。后续以 common 中保留的一个名字到两侧读取，解释上下文 TreeMapCI 也合并大小写不同对象。
- 最小场景：PG 两侧都有 orders 和带引号的 Orders，清单顺序使 orders 被保留，orders 结构相同而 Orders 结构不同；巡检只比较 orders，漏掉 Orders 的漂移。MySQL lower_case_table_names=0 时同类对象可存在，也受影响；大小写不敏感配置不能据此判为必然错误。若两侧分别仅有不同大小写表，还会错误划入 common，再用同一个拼写读取错误对象。
- 建议：按目标方言及实际标识符大小写规则建立对象身份；PG 元数据返回的名字应作为已解析的精确名字比较，不再统一折叠。解释关联与元数据读取必须使用同一身份策略。
- 回归验收：PG 同 schema 的 orders/Orders 分别匹配、仅单侧存在、不同定义、不同清单顺序；MySQL lower_case_table_names=0/1/2 支持环境分别验证。任何独立对象不得因排序去重被漏查，工单/发布解释不得串到另一个大小写对象。
- 依据：`SchemaPatrolServiceImpl.java:422-438,473-474,523-524,720-724`；PG 实际详情查询 `PgMetaProviderDm.java:50-58` 按 pg_class.relname 匹配名字。已读 SchemaPatrolServiceImplTest 的 onlyPre/onlyProd/equal/mismatch 路径，未见上述大小写双对象矩阵；未连接数据库。

## F-148 [P2 条件性巡检状态竞态] 非原子启动可产生多个 RUNNING，单一 activeRunId 导致停止假成功

- 执行链：startRun 先 queryRunning、后 insertRun，没有锁/CAS；迁移表仅有普通 status 索引，没有唯一运行槽。两个请求同时查到空即可都插入。单线程 executor 只保证执行串行，不保证建档互斥；每次提交前 activeRunId.set(newId)，后提交的 B 会覆盖正在运行 A 的标记。
- 交错：A 正在扫描，B 已排队且覆盖 activeRunId；用户 stopRun(A) 发现本地标记不是 A，便把 A 当孤儿直接写 CANCELLED 并返回 STOPPED，没有设置 A 的取消信号。A 仍继续元数据 RPC，结束后 updateStatus 无旧状态条件，又覆盖为 DONE/PARTIAL。同进程并发点击或自动 tick 与手动启动即可触发，不要求多实例。
- 多实例扩展边界：启动清理把数据库里所有 RUNNING 直接视为上一进程孤儿；如部署多个共享控制库的 console，另一个实例启动/stop 同样可能误判仍存活的执行。该影响以多实例部署为前提；单进程竞态已经足以证明本项，不依赖部署推测。
- 建议：通过数据库运行槽/锁及 owner/attempt 标记原子领取，只有确认执行归属与失效证据才能回收孤儿。取消请求应持久化并由执行拥有者确认，终态带合法前置状态及代际条件；队列状态与实际执行状态分开记录。
- 回归验收：屏障让两次 queryRunning 同时读空、AUTO+MANUAL 并发、A 运行/B 排队后停止 A、终态写回与取消竞争；至多一个有效运行拥有者，STOPPED 后不能继续扫描或回写 DONE。共享库多 console 另验滚动启动及跨实例取消。
- 依据：`SchemaPatrolServiceImpl.java:149-158,176-226,232-249,360,373-380`；`DmGovSchemaPatrolRunMapper.xml` 的 queryRunning/insertRun/updateStatus；`V202609130002__schema_drift_patrol.java`。现有 startRun_collisionReturnsMinusOne 只模拟已存在行，stopRun_orphanRunning 只设本地标记缺失，不验证活跃拥有者/并发认领；未运行线程实验或启动实例。

## F-149 [P2 确认分页契约缺陷] 巡检接口丢失总数，页面无法访问第 21 条及之后的历史记录

- 执行链：SchemaPatrolServiceImpl.listRuns 使用 IPage 查询，却只将 getRecords 转成 List 返回；controller buildSuccess(List) 及 ResWebData 没有 total 字段。前端 loadRuns 取 res.total || runs.length，pageSize=20，分页控件仅在 total>pageSize 时显示。HTTP 封装没有补查总数。
- 影响：数据库超过20条巡检记录时第一页最多20条，total 被当作20，翻页入口始终不出现。默认保留30轮已足以触发，不是仅极端配置问题；后台 API 可通过 page 参数取后续页，不等于页面可达。
- 建议：统一返回 records/total/page/size 的分页契约，前端使用真实 total；排序增加稳定次序以覆盖同秒记录。不要用当前页长度估计总记录数。
- 回归验收：0/1/19/20/21/30条记录、最后一页、刷新/保留清理后当前页失效；可以从 UI 访问所有保留记录，页数及条目一致。
- 依据：`SchemaPatrolServiceImpl.java:255-262`；`GovSchemaPatrolController.java:62-66`；`ResWebData`、`ResWebDataUtils.buildSuccess`；`frontend/src/views/system/schemaPatrol/index.vue:52-54,115-117,153-158`。仅静态契约核对，未打开页面或构造巡检数据。

## F-150 [P2 条件性详情错位] 巡检详情旧请求可覆盖用户后来打开的新记录

- 执行链：handleViewDetail 每次打开先设置 detailRun=row，再异步请求；响应回来无 requestId/当前 runId/弹窗代际检查，直接覆盖 detailRun/detailItems。关闭弹窗也没有取消请求或使旧响应失效。
- 交错：打开 A，响应较慢；关闭后打开 B，B 先返回并展示；随后 A 返回覆盖 B。用户仍在这次 B 的查看流程里，却看到 A 的状态/差异，导出按钮也使用被覆盖后的 detailRun/detailItems。不是表格只显示错一个标题，而是报告内容和导出来源都随旧响应切换。
- 建议：详情请求绑定所选 runId 和递增请求代际，仅当前打开的请求可更新状态；关闭时作废，必要时取消网络请求。失败应显式标识未加载，避免把空数组当无差异证据。
- 回归验收：A慢B快、A快B慢、关闭后响应、B失败A迟到、快速重复开关及导出；始终只显示/导出当前选择的巡检结果，旧响应无副作用。
- 依据：`frontend/src/views/system/schemaPatrol/index.vue:60-69,207-219` 及 handleExportDetail。当前仅静态异步交错分析，未进行浏览器/慢网络复现。

## F-151 [P2 确认恢复能力标识失真] DML 提交被评级为事务回滚，但人工确认允许非事务执行且评级不更新

- 执行链：RecoveryTypeInferrer 仅凭 merged changeType=DML 且无 GHOST/DML_BATCH、无更高优先级信号即返回 TRANSACTION；v2 提交将该等级持久化。前端人工确认的 enableTransactional 默认 false，普通未分段组允许切换。ApprovalControlServiceImpl.dispatchV2GroupsOnConfirm 原样传递此值，AutoExecServiceImpl 将其写入 jobConfig；worker AutoExecJob 只在 isEnableTransactional=true 时关闭 autoCommit 并进行组级 rollback。
- 最小场景：v2 PROD_DML DIRECT 普通组，无用户手填补偿材料，自动模板生成，提交评级为 TRANSACTION；授权执行人通过人工确认选择默认事务关闭。多条 DML 前一条成功、后一条失败，前一条可已提交，详情仍显示持久的“事务回滚”绿色标签。queryTicketDetail 优先读取原 recoveryType，不按实际任务配置重算；当前 GovExecutionGuardServiceImpl 的活跃入口为 PASS，也不强制开启事务。
- 边界：自动推进根据 DML 设置事务 true 的路径存在，但不能支撑“所有 DML 必然事务执行”的推断。未演练标记 recoveryVerified=false 有展示，不等于它能修正事务是否启用这一已知事实。此项不要求 MySQL 非事务引擎，也不涉及 F-88 的死锁重试；MySQL InnoDB/PG 普通自动提交均有部分成功语义。
- 建议：分离提交时预估恢复方式与执行时有效能力，确认/派发时根据冻结的实际事务配置和支持条件更新或展示实际等级；若产品要求 DML 必须事务，则服务端明确强制并同步 UI，而不能同时允许关闭却保留保证性标签。已提交数据不能用事后的组 rollback 描述。
- 回归验收：v2 DML DIRECT 人工确认 true/false、自动推进、定时、重试、多个组不同配置；详情及导出与实际执行方式一致，关闭事务后失败不得标成可回滚全部修改。检查纯模板/手填补偿/分批/gh-ost 的等级不被误覆盖。
- 依据：`RecoveryTypeInferrer.java:254-267`；`GovTicketV2ServiceImpl.java:330-352`；`ApprovalControlServiceImpl.java:798-806,1246-1260,1667-1713`；`AutoExecServiceImpl.java:321-327`；`AutoExecJob.java:253-296`；`ticketDetail.vue:574-575,904-917,2210-2226`；zh.json 的 recovery-type-transaction。ProdDmlConfirmV2DispatchTest:264-301 明确验证 false/true 原样传递，尚未和评级断言组合；未执行工单或 SQL。

## F-152 [P1 条件性环境隔离失效] 配对允许预发与生产为同一目标，PRE_DDL 自动执行可先于生产审批修改该目标

- 执行链：DbPairServiceImpl.pairCreate 只检查生产端必填、预发端同时填或同时空，没有比较两端身份；前端两端使用同一 dsList，也没有排除相同数据源/库。数据库 uk_pre/uk_prod 分别保证各自唯一，不能禁止同一行 pre/prod 相等。v2 PRE_DDL 从 pair.preDsId/preDbName 填入执行组；GovAutoAdvanceServiceImpl 按 DM_CHANGE、PRE_DDL、WAIT_APPROVAL 直接 SYSTEM 自动审批/确认，createGroupJob 使用组中目标派发。
- 条件与影响：具备 GOV_DB_PAIR_MANAGE 的管理者误建或主动建同一 dsId+dbName 为两端的映射，用户按正常权限提交可通过规则检查的 PRE_DDL。预发自动执行就会修改该生产目标，无需等后续发布单的生产审批。规则校验及底层数据库权限仍有效，本项不是未登录任意写库；它是缺少环境隔离不变量，使一次配置错误破坏核心审批顺序。
- 边界：明确相同 dsId+dbName 已足以证明问题；不同数据源指向同一物理库的别名情况还需连接身份核验，不把所有同实例不同库都判为非法。此项不依赖跨租户权限语义。
- 建议：创建时拒绝预发/生产同一目标，并在 PRE 自动执行前复验目标隔离及环境角色；对数据源别名明确可验证的实例/库身份策略。已有冲突配置应识别并禁止自动推进，不能只补前端筛选。
- 回归验收：相同 dsId+dbName 必须拒绝；同实例不同隔离库、不同实例同库名、合法 MySQL/PG 配对、别名指向同物理库分别验证。配置冲突时不得自动发出预发修改；正常配对保留预发成功→生产审批→生产执行顺序。
- 依据：`DbPairServiceImpl.java:105-133`；`DbPairCreateFO`；`V202609110001__db_pair_admin.java:32-46`；`GovTicketV2ServiceImpl.java:398-409,2956-2967`；`GovAutoAdvanceServiceImpl.java:116-145,149-178,208-216`；`AutoExecServiceImpl.java:299-308`；`frontend/src/views/system/dbPair/index.vue:128-180,419-434`。GovAutoAdvanceServiceTest 验证 PRE_DDL 自动推进，但没有证明两端身份隔离；未创建映射/工单或执行 SQL。

## F-153 [P2 确认引用生命周期缺陷] 配对可被直接删除，已执行预发工单失去生产发布所需关联

- 执行链：pairDelete 只查配对存在、删服务关联、物理删配对，不检查 dm_ticket_db_stmt 的 pair_id 引用；初始 schema 没有对应 FK。工单保存 pairId 及当前执行侧 dsId/dbName，生成发布单仍必须按旧 pairId 查询 ENABLED 配对取得生产目标。删除后 collectSourceEntries 抛 GOV_RELEASE_PAIR_NOT_FOUND。
- 最小场景：预发工单已成功但尚未合并发布，管理员从配对页面删除它；旧工单仍在，但无法再创建生产发布。重新创建相同映射获得新自增 ID，旧工单不自动绑定新 ID；重提协议冻结 pairId，也不能通过正常 SQL 修订修复关联。若预发已产生非幂等副作用，重新提单重跑不是安全的通用恢复。
- 边界：已建发布单拥有冻结的生产目标，不能据本项声称它一定被重定向；停用后重启用也不同于物理删除。需要区分“禁止新使用”与“删除仍被历史/待处理对象引用的身份”。
- 建议：对未完成工单、待发布成功工单等引用拒绝删除，或采用保留身份的归档/软删除与明确的冻结目标规则；并发创建引用与删除须共享一致性屏障。若支持迁移关联，必须显式授权、重新校验并留审计，不静默按同名映射替换。
- 回归验收：无引用删除、待审批/执行中/已成功待发布、失败待重提、已冻结发布及历史终态，分别验证处理策略；删除与提交并发不产生悬空关联。MySQL/PG 预发已执行的场景无需重跑即可保持证据与目标可追溯。
- 依据：`DbPairServiceImpl.java:157-163`；`V202609110002__gov_ticket_v2.java:36-53`；`GovTicketV2ServiceImpl.java:398-409,1357-1368`；`GovTicketV2ResubmitFO.GroupInput`；`ProdReleaseServiceImpl.java:1606-1610`；`frontend/src/views/system/dbPair/index.vue:68-75,459-466`。未找到 pairDelete 的生产引用保护或对应测试证据，未删除实际配对。

## F-154 [P2 确认合法配置兼容缺陷] 仅生产库映射被巡检扫描，空预发 ID 拆箱造成每轮 PARTIAL

- 执行链：pairCreate 明确允许 preDsId/preDbName 同时为空，数据库字段可空，availablePairs(PRE) 专门过滤而 PROD 可使用。SchemaPatrolServiceImpl.listEnabledPairs 却只筛 ENABLED；指定 pairId 同样不检查预发端。patrolPair 第一段执行 long preDsId=pair.getPreDsId()，在仅生产映射上发生空值拆箱异常；executeRun 捕获并标 partial，继续统计该 pair 已处理。
- 影响：合法存在仅生产映射的部署，每次全量巡检都报告 PARTIAL/异常，即使所有可比较的双端映射均成功。此处不是未知脏数据或极低概率 null，而是明确支持的配置形态。不能把它表现为 worker/数据库故障。
- 建议：巡检作用域只包含具备两端的映射，或明确记录“不适用/跳过”且从完整性分母区分；指定仅生产映射时给出明确业务结果。保持仅生产映射支持 PROD_DML 的契约，不为修巡检反向禁止合法配置。
- 回归验收：全部双端、双端与仅生产混合、全为仅生产、指定仅生产 pair、disabled pair；无空值异常，完成状态与实际可比较范围一致，真正读取故障仍报告失败/部分完成。
- 依据：`DbPairServiceImpl.java:110-115,403-418`；`DmDbPairDO.preDsId` 为 Long；`SchemaPatrolServiceImpl.java:184-204,320-343,390-396,598-602`；zh.json 的 yu-sheng-chan-ku-ming-ke-kong 明示仅生产映射。现有 SchemaPatrolServiceImplTest.buildPair 均设置两端，未证明仅生产形态可巡检；未运行任务。

## F-155 [P1 确认元数据完整性契约错误] 治理快照/门禁/巡检使用只含列的查询对象接口，主键及各类索引外键未加载

- 实际链：DsSchemaServiceImpl.realTimeFetchSelectObject→RemoteDsSchemaService→MetaRServiceProvider.fetchSelectObject→MyUmiServiceDm/PgUmiServiceDm.fetchSelectObject→AbstractMetadataProvider.loadSelectObject。末端只读取表基本信息与 fetchTableColumns，直接 setColumns 返回，没有调用 fetchPrimaryUnique/fetchIndexes/fetchForeignKeys；两方言 convertTable 也不装配这些对象。与同类 loadTables 的完整结构装配明确不同。
- 影响一：SchemaSnapshotServiceImpl、ReleaseSchemaDiffServiceImpl、SchemaPatrolServiceImpl 均使用该轻量接口。规范化函数虽然包含 primaryKey/uniqueKeys/indices/foreignKeys 字段，但两侧实际值均空；仅改变普通索引、唯一键/外键等而其他纳入字段不变时，快照与生产 diff、巡检无法发现。主键变化可能同时改变 nullable 等字段而被间接发现，不声称所有主键变化都不可见。
- 影响二：ReleaseSchemaPrecheckServiceImpl.checkIndexExists 读取同一不完整对象，会把已经存在的索引当作不存在。MySQL ALTER TABLE t DROP INDEX idx 在 idx 确实存在时可被错误 BLOCK；新增重名索引反而可能通过存在性预检，随后到真实数据库失败。PG CREATE INDEX 的重复名检查同样缺有效证据，PG DROP INDEX 无 ON 已有明确降级，不混为同一错误分支。
- 建议：治理场景使用明示完整度的结构加载接口，可靠装配比较所需的键/索引/约束；轻量查询对象接口保留查询用途，不把字段未加载解释为真实不存在。任一必需结构部分获取失败应返回不可验证，而不是空集合成功。
- 回归验收：串联真实 MySQL/PG provider→RPC→快照/diff/预检/巡检，验证普通索引增删、唯一键、FK列映射/动作、保持 NOT NULL 不变的主键变更；一致结构通过，漂移阻断或报告差异，已有索引正常 DROP 不误报。不得只 mock 带齐索引的 RdbTable 验上层比较。
- 依据：`RemoteDsSchemaService.java:112-121`；`MetaRServiceProvider.java:169-176`；`MyUmiServiceDm.java:56-58`；`PgUmiServiceDm.fetchSelectObject`；`AbstractMetadataProvider.java:236-281`；`MyMetaProviderUtils.java:164-222`；`PgMetaProviderUtils.java:545-578`；`ReleaseSchemaPrecheckServiceImpl.java:799-818,826-852`。该预检测试:613-631 手动 setIndices 后 mock 轻量接口，不能证明真实链上提供索引。F-139 索引方法部分已补充真实链路修正；未运行测试或查询数据库。

## F-156 [P2 确认 PostgreSQL 对象详情遗漏] 无参数函数/过程因参数列表为空而被整体丢弃

- 执行链：PgMetaProviderDm.loadFunctions/loadProcedures 成功读取 pg_proc 对象后，只在 fetchParams 返回非空列表时才 result.addAll；零参数例程的 proargtypes/proargnames/proargmodes 都没有可展开参数，参数查询返回零行，已取得的对象不加入结果。PgUmiServiceDm.detailLeaf 对空列表返回 null，BrowseServiceImpl 随后返回空详情，属性编辑 loadPropertyData 则报对象不存在。
- 可达性：对象列表 procSqlBuilderByType 明确 UNION ALL proargtypes='' 的零参数例程，所以会出现“列表可见、点击详情却为空/不存在”的不一致；详情按一个 leaf OID 加载，不会因同批其他有参例程偶然填充参数集合而掩盖。普通无参、标量返回函数与无参 procedure 即可触发。
- 建议：对象是否存在由对象查询决定，参数为空应保存空参数列表并保留对象/返回类型；只有对象查询无行才返回不存在。参数读取失败与合法零参数分开处理。
- 回归验收：PG 无参函数、无参过程、一个/多个 IN 参数、OUT/INOUT、同名重载，列表→详情→属性页身份与参数一致；零参数不能消失。MySQL 无参过程另已核对无条件添加对象，函数返回值行机制与 PG 不同，不能按同一个空参数推断误报 MySQL。
- 依据：`PgMetaProviderDm.java:328-334,619-641,663-706`；`PgUmiServiceDm.detailLeaf` 的 Function/Procedure 分支；`BrowseServiceImpl.java:229-252`；`DsObjPropertyServiceImpl.java:150-177`。当前 PG common 模块无 src/test 目录，未据此声称全仓没有集成测试；未创建或调用任何数据库例程。

## F-157 [P2 确认 PG 参数类型错配] 例程详情将输入类型数组与全参数名字/模式并列展开

- 执行链：PgMetaProviderDm.fetchParams 同一 SELECT 使用 unnest(proargtypes)、unnest(proargnames)、unnest(proargmodes)。PG 的 proargtypes 只含 IN/INOUT/VARIADIC 输入类型，而名字和模式包含 OUT/TABLE 等全部参数；存在 OUT 时数组不是同一位置域。convertParams 直接将该结果的名称、类型、模式装配，详情按 ordinal 排序后原样输出。
- 最小场景：一个 IN integer、一个 OUT text 的函数，类型数组只有 integer，名字/模式有两项；OUT 行类型为 null，而不是 text。OUT 参数位于后续输入参数之前时还可能把该输入类型拼给 OUT；RETURNS TABLE 输出列也有同类缺失。全 IN 的参数则不因此发生错位。
- 影响：例程浏览元数据中的参数类型/模式不可信，可能导致用户依据错误签名准备调用。当前只确认元数据与详情失真，不声称平台已自动发出错误函数调用。与 F-156 的零参数对象整体丢失是不同根因。
- 建议：按同一个带序号的全参数类型数组解析（有 proallargtypes 时使用它，否则使用 proargtypes），以 ordinality 映射名字/模式，缺省模式按 PG 契约识别 IN；返回类型与 OUT/TABLE 参数分别保留语义。
- 回归验收：无参、全 IN、IN+OUT、OUT 在前、INOUT、VARIADIC、RETURNS TABLE 与同名重载；每个参数名称/位置/类型/模式与 pg_proc 定义一致，不产生错位或伪空类型。
- 依据：`PgMetaProviderDm.java:688-706`；`PgMetaProviderUtils.java:843-873`；`DmConvertUtils.java:491-530`；`BrowseServiceImpl.java:235-252`。未运行参数查询或创建例程；当前检索未取得这组 provider 参数矩阵测试证据。

## F-158 [P1 条件性索引语义改变] PG 部分索引的谓词被丢弃，结构编辑重建可变成全表索引

- 执行链：PgMetaProviderDm.CONST_PUI 已查询 pg_get_expr(indpred,indrelid) AS predicate，但普通索引 convertIndex 的 INDEX_WHERE 赋值被注释，唯一索引 mapToUkExt 也未保存 predicate。EditorHelperDm 将这些属性复制到 EIndex；结构编辑修改索引时 TableEditorImpl 生成 DROP→CREATE，PgCreateUtils.buildIndex 只在 INDEX_WHERE 非空时拼 WHERE。原谓词未进入模型，就不会出现在重建脚本里。
- 条件与影响：用户打开有部分索引的 PG 表并修改该索引的列/属性等触发重建，未手动补回原谓词，生成脚本会将其变为无条件索引。部分唯一索引可能因此施加全表唯一约束，或在范围外已有重复值时创建失败；若用户以非事务方式执行 DROP 后 CREATE 失败，原索引也可能已被删除。普通部分索引会扩大索引范围/维护成本。不是只读打开页面就会自动修改数据库。
- 边界：这是完整表结构编辑路径，区别于 F-155 的治理轻量接口没有索引；即便修复治理加载，本项 provider→editor 的信息丢失仍存在。UI 有部分索引属性字段不代表已读取原值。
- 建议：完整保存/回填谓词并在 diff/rebuild 保真；不支持的复杂索引应明确只读或要求确认完整定义，不能静默按不完整模型重建。重建的失败与事务策略应明确披露。
- 回归验收：普通及唯一部分索引，保持谓词只改列/名称/属性，生成脚本仍含等价原谓词；WHERE外重复值不得意外触发全表唯一规则；另测显式修改/清除谓词、创建失败和事务/非事务差异。
- 依据：`PgMetaProviderDm.java:117-140`；`PgMetaProviderUtils.java:171-305,755-756`；`EditorHelperDm.java:119-127,147-160`；`TableEditorImpl.java:254-273`；`PgEditorProvider.java:485-528`；`PgCreateUtils.java:287-290`；`DsTableEditorServiceImpl.java:149-178`。已读 PgTableEditorUiDataSpi，未见补采谓词的路径；未生成/执行实际 DDL。

## F-159 [P2 确认 PG INCLUDE 身份丢失] 索引包含列被当成键列，展示及重建改变索引/唯一性定义

- 执行链：CONST_PUI 连接索引关系的全部 pg_attribute，以 attnum 读取 pg_get_indexdef；没有读取 indnkeyatts 来区分键列与 INCLUDE 非键列。convertIndex、mapToUkExt、mapToPkExt 对每行统一 addColumn。EditorHelperDm 原样传递 columnList，PgCreateUtils.buildIndex/buildPrimaryKey 把列表全部放入键括号，没有独立 INCLUDE 子句。
- 最小场景：CREATE UNIQUE INDEX ux ON t (id) INCLUDE (payload)，元数据会将 id、payload 都列作唯一键列。用户修改并重建该索引时可生成 UNIQUE(id,payload)，弱化原本仅 id 唯一的约束。普通索引也会把覆盖列变成排序键；带 INCLUDE 的 PK 元数据同样被扩展，相关编辑影响需按具体动作验收。
- 边界：部分索引谓词丢失属于 F-158，本项是键/包含列角色丢失；不能通过保留 WHERE 修复。当前没有据此推断 DML_BATCH 必然选错键，其独立键探测需要单独核验。
- 建议：元数据及编辑模型明确分开 key columns/include columns，索引比较、显示、重建和唯一键使用者遵循该区别；不支持 INCLUDE 的操作应明确拒绝保真编辑。
- 回归验收：普通/唯一/主键 INCLUDE，多个键与包含列、nullable 包含列、只改索引名或列属性；读出角色正确，重建后唯一性仍只由键列决定。测试须来自真实 provider 输出，而非仅构造 EIndex。
- 依据：`PgMetaProviderDm.java:109-140`；`PgMetaProviderUtils.java:195,308-321,697`；`EditorHelperDm.java:119-127,147-160`；`PgCreateUtils.java:204-217,240-291`。仅静态 SQL和模型链核对，未执行 CREATE INDEX 或数据唯一性实验。

## F-160 [P2 确认 PG 索引标识符失真] 列名读取去引号而生成不引用，可重建到错误列或生成无效 SQL

- 执行链：PgMetaProviderDm.CONST_PUI 对 pg_get_indexdef 的单列结果 TRIM BOTH 双引号；普通列的大小写/空格名字失去 SQL 引用。convertIndex 保存该列文本，经 EditorHelperDm 进入 EIndex.columnList。PgCreateUtils.fmtColumn 对非前缀列直接 append(column)，没有调用 dialect.fmtName 或区分标识符与表达式；新建索引选择特殊列名也走此生成器。
- 最小场景：原索引引用 "Camel"，重建变为裸 Camel，PG 解析为 camel；同表有 camel 时可索引另一列，没有则报错。"Order ID" 等名字变成未引用的含空格文本，SQL 无法正确解析。表名/索引名的 fmtName 调用不能修复索引括号中的列名。
- 边界：表达式索引不能简单把整段表达式加双引号，修复需明确区分标识符与表达式。只读加载不改变数据库；用户确认生成脚本后才产生上述错误。
- 建议：元数据保留每个索引项的角色与规范表达式，普通列按 PG 引用规则生成，表达式使用解析后的表达式；不要先破坏引用再尝试猜测还原。
- 回归验收：小写列、同表 Camel/camel、空格/保留字/引号列名、表达式/前缀形式，读→改→生成后的引用对象必须相同；支持特殊列的新建索引也应输出合法 SQL。
- 依据：`PgMetaProviderDm.java:109-110`；`PgMetaProviderUtils.java:680-699`；`EditorHelperDm.java:147-160`；`PgCreateUtils.java:332-385`；`TableEditorImpl.java:254-282`。仅静态生成链检查，未执行 DDL 或浏览器操作。

## F-161 [P2 确认主键初始延迟状态丢失] PG DEFERRABLE INITIALLY IMMEDIATE 主键重建被改为初始延迟

- 执行链：PG 查询同时获得 condeferrable 和 condeferred 对应的 INITIALLY，但 mapToPkExt 只存 PK_CONSTRAINT_DELAY，PK_CONSTRAINT_INITIAL 赋值被注释。表编辑界面也只提供可延迟选项。PgEditorProvider.createPKOption 和 PgCreateUtils.buildPrimaryKey 将 DEFERRABLE 一律输出 INITIALLY DEFERRED，没有保留初始立即状态。
- 最小场景：原主键 DEFERRABLE INITIALLY IMMEDIATE，用户修改主键列或名称触发 TableEditorImpl 的 DROP→CREATE；重建 SQL 将默认检查时机改为事务末尾。显式 SET CONSTRAINTS 能控制延迟不代表默认行为可任意改变；应用可能依赖语句结束时即收到唯一约束错误。
- 边界：本项不以“没有显式 DEFERRABLE 关键字就必然语法错误”为结论，确认的是原 INITIALLY IMMEDIATE 信息已丢失且输出 DEFERRED。NOT DEFERRABLE 与原本 INITIALLY DEFERRED 的场景需分别回归，不能混作同一变化。
- 建议：可延迟性与初始检查时机独立建模、读取、展示和生成；未修改的属性应保真，unsupported 状态不能自动替换为不同语义。
- 回归验收：NOT DEFERRABLE、DEFERRABLE INITIALLY IMMEDIATE、DEFERRABLE INITIALLY DEFERRED 三种主键，只改名称/列及复制建表后保持原属性；在事务内重复键及 SET CONSTRAINTS 场景核对实际检查时点。
- 依据：`PgMetaProviderDm.java:115-124`；`PgMetaProviderUtils.java:308-326`；`PgTableEditorUiPanelFactory.java:248-266`；`PgEditorProvider.java:532-581`；`PgCreateUtils.java:204-237`；`TableEditorImpl.java:231-240`。未取得相关属性保真专项测试证据，未运行事务实验。

## F-162 [P2 确认 PG 物化视图详情缺分支] 列表和通用浏览入口支持 Materialized，provider 详情直接抛 Unsupported

- 执行链：PgDsBrowseSpi 将 Materialized 放入 schema 对象组；PgUmiServiceDm.listLeaf→selectMaterialized 查询 relkind=m，convertTableName 明确返回 Materialized。BrowseController.rdbObjectDetail 接受该 targetType，BrowseServiceImpl 也包含 Materialized 转表详情分支；但 PgUmiServiceDm.detailLeaf 的 switch 没有 Materialized，直接走 default UnsupportedOperationException。
- 影响：在无已有详情缓存或刷新时，合法 PG 物化视图的详情请求失败，不能取得通用浏览结构信息。loadColumns 单独支持 Materialized，因此不能声称查询物化视图数据或所有列补全能力都失效；列表可见也不证明详情已实现。
- 建议：补齐与类型一致的完整详情 provider，并明确物化视图的定义、列、索引等支持范围；暂不支持的操作应与浏览能力声明一致，而非列出对象后对标准详情请求报通用不支持。
- 回归验收：PG 普通表/视图/物化视图列表→详情→刷新，缓存有无均一致；空物化视图、带索引、特殊名字、已删除对象、权限拒绝分别验证，并保留 loadColumns 和查询的正确行为。
- 依据：`PgDsBrowseSpi.java:38`；`PgUmiServiceDm.java:60-78,86-126`；`PgMetaProviderDm.java:278-299`；`PgMetaProviderUtils.java:61-81`；`BrowseController.java:194-210`；`BrowseServiceImpl.java:229-246`。仅静态接口路径确认，未打开页面或执行刷新/数据库请求。

## F-163 [P2 条件性旧元数据复活] 无版本写回可覆盖刷新结果，DDL 失效时间条件不能阻止迟到旧响应

- 执行链：RemoteDsSchemaService 从 worker 获取 list/detail/ETable 后无条件 putCache；MetaDataServiceImpl 不接收请求开始版本，mapper ON DUPLICATE KEY UPDATE 直接替换 context 并以 NOW 更新 gmt_modified。DDL 回调按 audit.endTime 删除更早修改的缓存，没有失效代际或墓碑。
- 交错：A 读取旧结构后响应或写库延迟；DDL 完成并删除旧缓存，B 刷新新结构成功；A 随后把旧结构写回，覆盖 B。即使 DDL 回调晚到，因为 A 的缓存写入时间已晚于 SQL endTime，时间谓词也可把它当新缓存保留。数据库提交时间与结构实际读取时间不是同一概念。
- 影响与边界：浏览、补全和表编辑可重新使用旧列/索引并据此生成错误 diff，直到再次刷新或缓存清理。实时治理接口直接 RPC，不从这份 detail/ETable 缓存读取，不能据本项断言生产结构门禁必然使用缓存旧值。与 F-102 未发送失效回调、F-104 清理任务停摆不同，本项在回调正常到达时仍可发生。
- 建议：请求绑定对象失效代际/配置版本，写回仅接受仍有效的读取；DDL 失效与并发刷新使用同一版本协议，不能只比较缓存写入的墙钟时间。
- 回归验收：阻塞旧 RPC 回包或缓存写入，完成 DDL 和新刷新后再释放；缓存不得回退。覆盖 list/detail/ETable、回调先后顺序、多 console，MySQL/PG 均验证返回结构版本。
- 依据：`RemoteDsSchemaService.java:173-194,212-245,415-429`；`MetaDataServiceImpl.java:56-92`；`DmDsMetaDataMapper.xml:38-64`；`AbstractBehaviorCallBackHandler.java:57-62`；`AlterTableBehaviorCallBackHandler.backfill`。未找到该元数据链并发写回专项断言，未进行故障注入/DDL。

## F-164 [P2 确认负向刷新未失效] 表编辑刷新返回不存在时，旧 ETable 缓存仍能被后续读取命中

- 执行链：LocalDsSchemaService.loadTableEditor(refresh=true) 跳过缓存，RemoteDsSchemaService.loadTableEditor 收到 null 直接返回，不删除或替换旧 ETable 行。下一次 refresh=false 仍从同一键返回原非空 JSON，DsSchemaServiceImpl 直接命中，不再访问 worker。
- 场景：缓存过表 t，表在平台外被删除（没有平台 DDL 回调）；用户显式刷新，真实查询确认不存在并提示错误；重新进入或生成脚本的普通读取又得到旧表。若同名表随后重建，旧模型也可能被当作它的当前结构。正常平台 DDL 回调及时删除缓存时不触发本项。
- 建议：成功确认对象不存在应明确失效旧缓存或写入有期限的不存在结果；读取失败不能当成对象不存在。与 F-163 一起处理迟到响应，避免刚删除的缓存又被旧请求写回。
- 回归验收：缓存存在→外部删表→刷新确认不存在→普通读取/重新建表→再次读取；不得恢复旧结构。对网络失败、权限失败与确实不存在分别验收。
- 依据：`RemoteDsSchemaService.java:420-428`；`LocalDsSchemaService.java:299-306`；`DsSchemaServiceImpl.java:362-367`；`EditorHelperDm.java:63-74`；`DsTableEditorServiceImpl.java:269-276`。仅静态路径分析，未删除表或刷新真实对象。

## F-165 [P2 确认缓存对象键冲突] 元数据路径直接拼接斜杠，PG 合法特殊对象名可命中另一对象结构

- 执行链：MetaDataServiceImpl.getDetailPath 将 catalog/schema/objName 通过 DmDsUtils.buildResourcePath 用 / 连接，未编码分量；normalizeResourcePath 还裁剪整个路径首尾空白/斜杠。缓存唯一键为 ds_id/path/type，查询按同样路径，不核对返回 JSON 的对象身份。
- 最小场景：同一 PG 数据源/catalog d 下，schema "a/b" 的表 c，与 schema a 的表 "b/c"，都生成 /d/a/b/c（同为 TableDetail 或 ETable）；先缓存一个再读取另一个可直接返回前者。表 t 与 "t/" 的末尾斜杠规范化也会合并。均为 PG 可引用的合法标识符，不依赖 SQL 注入。
- 影响边界：对象详情/编辑结构错配，生成脚本可能基于另一对象；此处只证明元数据身份冲突，没有证明资源权限路径的同类编码可构成端到端越权，授权问题需另查。MySQL 名称限制不同，不直接套用斜杠例子。
- 建议：使用明确分字段键或无歧义分量编码，保留原标识符字节与层级，读取校验对象身份。缓存迁移/失效和 DDL 回调路径必须同步，不能只修改一侧编码。
- 回归验收：PG 含斜杠/末尾斜杠/空格的引用名、不同层级拼接碰撞、普通名字，各自 list/detail/ETable 独立缓存，刷新一个不返回另一个结构。
- 依据：`MetaDataServiceImpl.java:76-100`；`DmDsUtils.java:110-137`；`DmDsMetaDataMapper.xml:75-87`；`V202605070040__information_cache.java:27-42`。未读取实际缓存或创建特殊名字对象，未将数据库 collation 大小写问题混入本结论。

## F-166 [P2 确认配置版本遗漏] 数据源改连接目标后仍可命中原服务器的元数据缓存

- 执行链：updateDs 在同一 dsId 上允许更新 host/cluster/账号及配置，persistUpdateDs 调 onDsUpdate；实际 DmDataSourceNotify 递增 configVersion 并同步凭据/host，没有清理元数据。LocalDsSchemaService 仍按 dsId/catalog/schema/type/name 读取；MetaDataServiceImpl 与 mapper 的键不含 configVersion，也不比较当前配置版本。
- 场景：数据源原指向 A，缓存 db.t 的列/索引；管理员将其改为 B，B 有同名 db.t 但结构不同。普通浏览/表编辑读取直接返回 A 的缓存，不调用新连接；随后执行则按新配置连接 B。无需并发或迟到响应，配置已成功提交也可出现此不一致。
- 边界：存在配置版本通知不能证明所有缓存跟随失效；worker 连接/证书缓存另有独立机制，本项只覆盖 console 元数据。实时治理查询不走此缓存，不将影响泛化到该接口。
- 建议：缓存身份绑定数据源配置代际，配置提交后可靠失效旧代际并阻止旧请求回填；或采用有明确一致性保证的整数据源失效。区分描述等非目标变更与连接身份变更，但不能漏 host/port/catalog/账号可见范围变化。
- 回归验收：A→B、端口/cluster/默认数据库/账号权限变化，两端同名异结构；配置成功后普通列表/详情/脚本生成均不得采用旧目标结构。覆盖刷新前后及多 console，和 F-163 旧响应交错组合验证。
- 依据：`DmDsWebServiceImpl.java:352-401`；`DmDataSourceNotify.java:63-71` 及 syncConf；`LocalDsSchemaService.java:122-180,299-306`；`MetaDataServiceImpl.java:56-100`；`DmDsMetaDataMapper.queryCache/insertOrUpdate`。已核对 onDsUpdate 实现，没有元数据清理调用；未更改实际连接配置或连接服务器。

## F-167 [P2 确认重命名失效遗漏] 回调在展开行为关系前过滤掉 RENAME，旧名与列表缓存保留

- 执行链：SqlAuditRServiceProvider 在 SQL_END/SUCCESS 调 onSuccess；BehaviorCallBackServiceImpl 只保留 CREATE/ALTER/DROP 顶层行为。PG rename visitor 明确产出 RENAME(source,target)，MySQL assembler 也合成 RENAME。BehaviorRelations 本来可把 RENAME/MOVE 展开成旧对象 DROP、新对象 CREATE，但回调过滤先发生，展开逻辑没有机会处理。
- 最小场景：缓存表 old_t 列表、详情/ETable 后，在平台执行 MySQL RENAME TABLE old_t TO new_t 或 PG 自动提交 ALTER TABLE old_t RENAME TO new_t；SQL 成功并收到回调，纯 RENAME 关系被全部过滤，缓存仍显示 old_t，缺 new_t，旧表详情仍可命中。这里用自动提交 PG 避开 F-102 的事务提交不触发回调问题，证明即使回调正常也遗漏。
- 建议：先按变更语义展开再决定需失效的动作，或显式处理 RENAME/MOVE 的双端与父列表；跨 schema 的旧/新父级、表编辑缓存及同名已有缓存一并处理，并沿用版本保护避免 F-163 旧请求复活。
- 回归验收：MySQL/PG 表重命名、跨 schema 移动、列重命名等已支持行为分别核对真实 parser 产物→审计→回调→缓存；旧名消失、新名可见、父列表和详情一致。普通 CREATE/ALTER/DROP 的失效不得退化。
- 依据：`BehaviorCallBackServiceImpl.java:38-39,56-70`；`BehaviorRelations.java:145-151`；`AbstractBehaviorCallBackHandler.affectedPaths`；`PgBehaviorParserVisitor.java:305-311`；`MyBehaviorRelationAssembler.java:69-82,518-530`；`SqlAuditRServiceProvider.java:63-69`。只读源码确认，未执行重命名或动态测试。

## F-168 [P1 条件性约束丢失] MySQL ADD/MODIFY 列不输出 nullability，修改普通非空列可移除 NOT NULL

- 执行链：MyEditorProvider.addColumn/columnChange 使用仅生成类型的 MyTypeUtils.buildColumnType(MainVersion,EColumn)，两处 NULL/NOT NULL 输出分支均被注释；后续只补字符集、unsigned、默认值、自增、on update 和注释，没有补 nullability。TableEditorImpl 对类型/注释等变化调用 columnChange，columnComment 也委托此方法。
- 最小场景：非主键、非自增的 VARCHAR NOT NULL 列，只修改注释或长度，生成 MODIFY COLUMN ... VARCHAR(...) COMMENT ...，不包含 NOT NULL。MySQL MODIFY 需要重新声明保留的列属性，此脚本可把列改为可空；新加列时勾选非空也不会反映到 ADD SQL。选择普通 VARCHAR 避免主键/自增/历史 TIMESTAMP 隐式规则影响。
- 边界：MyCreateUtils 的整表 CREATE 分支确实输出 nullable，columnRename 使用另一完整类型方法也带 nullability；不能泛化为所有 MySQL 建表/重命名均丢非空。风险发生于用户确认执行生成的 ADD/MODIFY 脚本。
- 建议：统一生成完整列定义，确保 ADD/MODIFY 对 nullable 的显式表达与目标模型一致；修改注释等不相关属性必须保留原约束。
- 回归验收：普通列 NOT NULL→只改注释/长度、nullable true↔false、新增非空列、主键/自增/时间列分别验证；生成 SQL 与执行后的 information_schema.IS_NULLABLE 一致，未改属性保真。
- 依据：`MyEditorProvider.java:239-284,333-405,409-413`；`MyTypeUtils.java:37-52`；`MyCreateUtils.java:199-208`；`TableEditorImpl.java:199-217`；`MyMetaService.java:80`。未运行 DDL 或新增测试，未取得该 provider nullability 回归证据。

## F-169 [P2 确认默认字符串被改写] MySQL 新增/重命名列将含字面量的 SQL 片段整体转大写

- 执行链：addColumn 对 buildDefault(...) 结果调用 toUpperCase；columnRename 对完整 buildColumnType(EColumn,TriggerContext) 调用 toUpperCase，这个重载包含 DEFAULT 字符串。buildDefault 对 VARCHAR/CHAR 返回 default '原值'，字面量随关键字一起被改写。
- 最小场景：新增 VARCHAR DEFAULT 'pending' 生成 DEFAULT 'PENDING'；将已有 DEFAULT 'Abc' 的列仅重命名，也生成 DEFAULT 'ABC'。纯重命名时 TableEditorImpl 不再走其他属性修改分支来还原默认值，后续省略该列的 INSERT 会存入不同字符串。
- 边界：MODIFY 的 defaultValue 追加没有统一大写，整表 CREATE 的普通 VARCHAR 默认值也独立输出，不属于此最小路径；ENUM/SET 类型内部字面量同样受类型 toUpperCase 影响，但其值列表还有额外解析问题，需独立核验。
- 建议：SQL 关键字在构建时使用既定大小写，不对含标识符/表达式/字面量的已组装字符串整体变换；保留默认字符串精确内容。
- 回归验收：ADD/纯 rename/rename+其他修改，默认值小写、混合大小写、Unicode、引号与表达式内字符串；生成和实际省略列插入结果保持原值，普通 CREATE/MODIFY 路径也回归。
- 依据：`MyEditorProvider.java:282-284,318-329`；`MyTypeUtils.java:42-52,172-176`；`TableEditorImpl.java:199-217`。仅静态 SQL构建检查，未插入数据或执行变更。

## F-170 [P2 确认默认表达式丢失] MySQL 数值默认表达式只保留标记、不保存文本，编辑及指纹缺少真实定义

- 执行链：MyMetaProviderUtils.parseDefault 对数值类型进入 parseDefaultNumber；检测到首尾括号的表达式时只 setDefaultValueIsFunc(true)，未调用 setDefaultValue(dataDefault)。新 RdbColumn 的 defaultValue 因此仍为 null。EditorHelperDm 原样复制到 EColumn，而 MyTypeUtils.buildDefault 在 defaultValue==null 时直接不输出 DEFAULT。
- 影响：MySQL 8.0 支持的数值表达式默认值，若 information_schema.COLUMN_DEFAULT 以括号表达式返回，浏览/编辑不能保留表达式；修改该列其他属性后可能移除 DEFAULT。结构指纹也只看到 defaultValue空、defaultValueIsFunc=true，其他字段相同的两个不同默认表达式会产生相同输入，漏掉这类漂移。日期 parseDefaultTime 同时保存标记与文本，不存在这一具体遗漏。
- 建议：默认值文本与表达式标记一起保留，识别使用真实方言/版本元数据，不能把“已识别表达式”当作“不需要保存内容”；未知类型明确降级，不静默生成删默认值的 DDL。
- 回归验收：实际 MySQL 8.0 provider 返回的括号数值表达式、常量、null 默认、时间表达式，读→编辑→生成保持定义；两个不同数值表达式的结构比较必须发现变化。先核对真库返回形态，再用准确夹具断言，不只检查 isFunc=true。
- 依据：`MyMetaProviderUtils.java:325-328,858-875`；`EditorHelperDm.java:95-105`；`MyTypeUtils.java:99-125`；`SchemaFingerprintUtils.java:238-239`。条件限定 COLUMN_DEFAULT 为该函数识别的括号表达式，未查询真库或运行测试。

## F-171 [P1 确认生成列定义丢失] MySQL 生成列表达式和存储方式未读取，建表脚本退化为普通列

- 执行链：MyMetaProviderDm.COLUMNS 不查询 GENERATION_EXPRESSION；convertColumn 只从 EXTRA contains(GENERATED) 保存布尔属性，没有保存表达式及 VIRTUAL/STORED。EditorHelperDm 将其作为普通类型列装配，MyTypeUtils/MyCreateUtils 没有生成 AS(expression) 或存储方式。generateObjectScript 通过该 ETable 生成 CREATE，因而没有原生成列语义。
- 最小场景：MySQL 表 b INT GENERATED ALWAYS AS (a+1) STORED，生成的建表脚本把 b 写成普通 INT，没有 AS(a+1)。用于新建副本后 b 不再随 a 自动计算；结构编辑该列也可能生成缺少生成定义的 MODIFY，具体数据库版本可能拒绝或发生允许的转换，不能一概称必然成功。
- 门禁影响：SchemaFingerprintUtils 未读取 GENERATED 标志，且表达式根本未采集；仅表达式 a+1→a+2、其他字段相同时，快照/生产差异/巡检无法据这些数据区分。不是仅 UI 缺一个高级编辑字段。EXTRA 的 DEFAULT_GENERATED 同样命中 contains，但本项不据此声称其他模块已把默认表达式误当自增。
- 建议：按 MySQL 版本读取生成表达式与存储方式并完整传递到生成、编辑和指纹；不支持保真操作时明确拒绝生成可执行替代定义。
- 回归验收：VIRTUAL/STORED、不同表达式同类型、生成列索引、普通表达式默认值、仅改注释、复制建表；生成定义和新表计算行为保真，表达式漂移必须可见。
- 依据：`MyMetaProviderDm.java:48-49`；`MyMetaProviderUtils.java:379-404`；`EditorHelperDm.java:81-105`；`MyCreateUtils.java:175-257`；`MyTypeUtils.buildColumnType/buildOptions`；`DsSchemaServiceImpl.java:136-159`；`SchemaFingerprintUtils.java:214-255`。未执行建表或测试。

## F-172 [P2 确认 ENUM/SET 转换损坏] MySQL 将 SQL 成员列表序列化成 JSON，生成时却按逗号拆文本再加引号

- 执行链：convertColumn 对 COLUMN_TYPE 括号内容 split(',')，保留原 SQL 成员引号，再将字符串列表 JsonUtils.toJson 保存为 DEFAULT_ENUMSET_COLLATION。MyTypeUtils 取该属性时只去首尾方括号、再 split(',')，没有 JSON 解码或 SQL 字面值解析，最后对每个片段再包单引号。generateObjectScript 可直接读取原 ETable，完全不经过 UI 重新输入来纠正该格式。
- 最小场景：原 ENUM('red','blue') 的属性是包含 SQL 单引号成员的 JSON 数组，重建将 JSON 双引号/原 SQL 引号继续混入新字面量，不能还原原定义。ENUM('a,b','c') 更在读取阶段就将一个合法成员拆开；包含括号的成员还受非贪婪括号正则截断影响。SET 成员自身不能含逗号，不能拿 ENUM 的合法逗号例子套到 SET；两者都受 JSON/引号错误影响。
- 影响：生成建表/列修改可能语法失败或成员值改变；既有列仅改其他属性也可能带入错误类型定义。F-169 的整体大写另会改变成员大小写，但不是本项引号/分隔解析问题的原因。
- 建议：内部使用真正的成员值数组，读取以 SQL 词法规则解析，序列化/反序列化使用同一格式；生成时逐值按 SQL_MODE 正确引用，不能对 JSON 字符串简单 split。
- 回归验收：简单 ENUM/SET、ENUM 逗号/括号、单引号/反斜杠、空值、Unicode、顺序和大小写；原元数据→生成建表/修改→重新读取保持成员集合及顺序一致，不能只验证脚本含 ENUM。
- 依据：`MyMetaProviderUtils.java:54,338-352`；`MyTypeUtils.java:233-239,469-495`；`MyTableEditorUiPanelFactory.java:192-198`；`DsSchemaServiceImpl.java:148-153`。已查通用 UI 属性透传及 MyTableEditorUiDataSpi，没有修复直接脚本生成链的转换；未执行生成器或 SQL。

## F-173 [P2 确认列注释未转义] MySQL ADD/MODIFY/CHANGE 直接拼注释，合法单引号导致生成 SQL 失效

- 执行链：MyEditorProvider.addColumn、columnRename、columnChange 直接 COMMENT ' + getComment() + '；columnComment 委托 columnChange。TableEditorUiDataUtils 将输入注释原样写入 EColumn，没有 SQL 字面量转义。对照 MyCreateUtils 的整表 CREATE 明确调用 MySqlDialect.fmtComment，说明已有转义基础设施但 ALTER 路径遗漏。
- 最小场景：注释 owner's id 会形成未正确闭合的 COMMENT 字符串；已有这种合法注释的列即使仅改名/长度，也会生成错误 SQL。含反斜杠的注释在默认 MySQL 模式下还可能被重新解释。
- 影响边界：用户执行生成脚本时失败或注释内容失真；本项未证明可跨越平台权限边界的任意 SQL 注入，不扩大为已确认提权。原注释中出现特殊字符不是非法业务输入。
- 建议：ALTER 与 CREATE 使用同一符合实际 SQL_MODE 的字面量引用逻辑，覆盖从用户输入和数据库元数据回读的两种来源。
- 回归验收：新增列、改注释、只重命名/改长度，注释单引号、反斜杠、换行及 Unicode；生成可执行且回读值完全一致，默认及 NO_BACKSLASH_ESCAPES 模式分别验证。
- 依据：`MyEditorProvider.java:298-300,325-327,399-413`；`MyCreateUtils.java:254-256`；`MySqlDialect.java:45-50`；`TableEditorUiDataUtils.java:169-170`。未运行 DDL/注入实验或改测试。

## F-174 [P2 确认函数索引元数据缺失] MySQL 8 函数索引只读 COLUMN_NAME，表达式项被丢弃

- 执行链：fetchIndexes 从 INFORMATION_SCHEMA.STATISTICS 只选择 COLUMN_NAME，没有读取 EXPRESSION；convertIndex 对每行直接 addColumn(columnName)。MySQL 函数索引项的 COLUMN_NAME 为 NULL，RdbIndex.addColumn 对空值直接返回。纯表达式索引的 columnList 因而保持 null，混合索引也无法保留表达式项。
- 影响：无法忠实表示原索引定义；后续 convertIndexList 合并、DmConvertUtils.convertToBrowseIndexMO 的 toArray/stream、EditorHelperDm 装配均假设存在列清单，纯表达式索引可使表详情/编辑加载失败。属性 JSON 中 null key 的序列化若更早拒绝，也只会提前失败，不能恢复缺失表达式。当前不将其说成所有函数索引都必然在同一行抛错。
- 建议：索引项明确区分普通列与表达式，按版本读取 EXPRESSION 并保留位置；不能当作空列跳过。若编辑暂不支持，明确返回只读能力限制，而不是让整表结构读取异常。
- 回归验收：MySQL 8.0.13+ 单表达式、多表达式、普通列+表达式及唯一函数索引，列表→完整详情→编辑/脚本生成保留各项或明确拒绝，正常列不能受连带影响。
- 依据：`MyMetaProviderDm.java:361-379`；`MyMetaProviderUtils.java:458-476,496-503`；`RdbIndex.addColumn`；`DmConvertUtils.java:595-611`；`EditorHelperDm.java:147-160`。仅静态读取和消费链核对，未创建函数索引或运行测试。

## F-175 [P2 确认降序属性丢失] MySQL 索引方向已查询但未保存，重建降序/混合方向索引退回默认升序

- 执行链：convertIndex 把 STATISTICS.COLLATION 的 A/D 转成 ASC/DESC 并组装 subOrderJson，但 setAttribute(SUB_ORDER) 被注释；多列合并、PK/UK 的方向保存以及 MyTableEditorUiDataSpi 的方向回填/写回也被注释。MyEditorProvider/MyCreateUtils 仅在 SUB_ORDER 存在时输出方向，正常加载的模型没有该属性。
- 场景：MySQL 8 索引 (a DESC,b ASC)，用户修改该索引名称/其他属性触发 TableEditorImpl DROP→CREATE，或者生成整表建表脚本，输出未指定方向，变为 (a ASC,b ASC)。这改变索引定义和可支持的排序计划；单列索引可反向扫描并不证明混合方向索引等价。
- 建议：保存并完整传递每个索引项方向，UI未修改时保留原值，生成按实际数据库版本处理；不支持版本应明确告知，而不是静默删除。
- 回归验收：全 ASC、全 DESC、混合方向、前缀索引、多列 PK/UK，读→改名/属性→重建后的 STATISTICS.COLLATION 与原定义一致；实际 MySQL 8 排序计划作为动态验收，不能只看脚本包含索引名。
- 依据：`MyMetaProviderUtils.java:478-489,514-521,696-706,756-766`；`MyTableEditorUiDataSpi.java:73-80`；`MyEditorProvider.java:423-426,473-482`；`MyCreateUtils.java:323-326,400-408`；`TableEditorImpl.java:254-273`。未执行重建或 EXPLAIN。

## F-176 [P2 确认可见性属性丢失] MySQL 不可见索引未读取可见性，复制/编辑重建后变成可见

- 执行链：MySQL STATISTICS 普通索引及 PK/UK 查询均未选择 IS_VISIBLE，转换/编辑模型没有保存该属性；MyEditorProvider.createIndex 和 MyCreateUtils.buildIndex 也没有输出 INVISIBLE。创建索引默认可见，因此从已有不可见索引生成的新建/重建脚本不能保留原状态。
- 影响：用不可见索引做优化器验证/安全下线的场景中，用户仅改索引名或其他属性触发重建后，索引可能意外重新参与优化器选路。仅打开页面不会自动改变可见性，也不声称所有计划必然变慢；确认的是实际定义与用户未改的属性不一致。
- 建议：按 MySQL 8 能力读取、展示并输出可见性；尚未支持时禁止不保真的重建或显式披露需要人工补全。对 PK 等不允许 INVISIBLE 的对象使用数据库契约校验。
- 回归验收：普通/唯一可见与不可见索引、只改名/注释/列、整表脚本生成，读取与重建后的 IS_VISIBLE 一致；旧版本数据源不得因引用不存在的元数据列而整体失败。
- 依据：`MyMetaProviderDm.java:362-366,413-418`；`MyMetaProviderUtils.convertIndex/mapToUkExt`；`MyEditorProvider.java:417-497`；`MyCreateUtils.java:318-427`。检索当前 MySQL common editor 未见 IS_VISIBLE/INVISIBLE 支持，未据此断言其他方言均不支持；未连接数据库。

## F-177 [P2 确认全文索引分词器改变] MySQL 8 FULLTEXT 重建固定追加 NGRAM，不保留原 parser

- 执行链：MyMetaProviderUtils 对 FULLTEXT 只标 INDEX_WAY=FullText，未记录实际 parser；MyEditorProvider.createIndex 与 MyCreateUtils.buildIndex 在 MySQL_5_7.isLt(mainVersion) 时追加 WITH PARSER NGRAM。已核对 MainVersion.isLt 是源版本小于目标，因此正常 MySQL 8 进入该分支，不是版本比较方向误读。
- 场景：原表使用默认内建分词器的命名 FULLTEXT 索引，生成整表 CREATE 或修改索引触发 DROP→CREATE，会被改用 ngram；即使用户没有选择更换 parser，也改变 MATCH...AGAINST 的分词/匹配行为。新建 FULLTEXT 也由代码替用户固定选择 parser。具体查询结果差异需结合词项和模式验收，不称所有检索都失效。
- 建议：保留原分词器身份，默认 parser 应保持默认，仅在用户明确选择且目标版本支持时生成 WITH PARSER；不支持读取时明确限制保真重建。
- 回归验收：MySQL 8 默认 parser/ngram/可用自定义 parser 的读取、复制、改名/改属性重建；定义一致，英文词/中文及布尔查询的结果语义不因无关编辑改变。5.7 与未知版本分别验证能力边界。
- 依据：`MyMetaProviderUtils.java:445-448`；`MyEditorProvider.java:437-444,485`；`MyCreateUtils.java:369-375,426`；`MainVersion.java:88-102`；`MySQLMainVersion`。未运行 CREATE/MATCH 或修改索引。

## F-178 [P1 条件性列类型收缩] MySQL BINARY/VARBINARY 长度未进入编辑模型，脚本改变原长度或类型

- 执行链：convertColumn 只在 CHAR/VARCHAR 分支 setCharLength，没有为 BINARY/VARBINARY 设置 charLength 或 byteLength；CHARACTERS_MAX_LENGTH/BYTES_MAX_LENGTH 仅保存到属性 map。EditorHelperDm 只从两个 typed length 字段选 EColumn.length，fillAttr 只是复制属性，不修复 typed length。MyTypeUtils 的 BINARY(length=null) 输出裸 binary（MySQL 默认长度1），VARBINARY(length=null) 输出 blob，均不回退原 COLUMN_TYPE。
- 最小场景：原 BINARY(16) 或 VARBINARY(128)，通过现有表生成 CREATE 脚本，会得到 BINARY 或 BLOB；只改列名/注释等走完整定义生成时也存在相同风险。BINARY(16) 收缩到1可能被严格模式拒绝，允许执行/新建副本时长度语义改变；不声称所有模式都会静默截断数据。VARBINARY→BLOB 还可影响索引和默认值约束。
- 边界：MySQL 普通字符 CHAR/VARCHAR 有 typed charLength，不属于本项；原始 COLUMN_TYPE 仍参与治理指纹，不能因为编辑长度丢失便声称该指纹也把 BINARY(16)/(32) 当相同。
- 建议：按字段类型正确填充规范长度并在编辑/生成中使用，保留属性与 typed 字段的一致性；未知长度不得静默降级成另一类型或默认更小长度。
- 回归验收：BINARY(1/16/255)、VARBINARY(1/128及合法上界)、有索引/默认值，读取→CREATE/rename/comment/类型编辑后长度、类型保持；严格/非严格模式的失败与数据结果分别验证。
- 依据：`MyMetaProviderUtils.java:329-360,374-377`；`RdbColumn.java:49-50`；`EditorHelperDm.java:87-105`；`EditorSource.fillAttr`；`MyTypeUtils.java:405-413`；`DsSchemaServiceImpl.generateObjectScript`。仅静态模型与 SQL 生成路径分析，未创建副本、修改列或执行测试。

## F-179 [P2 条件性预览版本错位] 生成 SQL 期间表单变更后，旧响应仍清除过期标记并允许执行

- 执行链：StructView.generateSql 从当前表单生成 tableSchema 后发送请求；等待期间只有按钮 loading，表单组件未因 createSQLLoading 禁用。formData watcher 若已有 sqlString 会标 sqlStale=true，但生成响应返回后无条件赋值 sqls/sqlString 并设置 sqlStale=false，没有比较发送时的表单版本/摘要。首次生成时 sqlString 为空，watcher 连过期标记也不设置。
- 交错：表单版本 A 点击生成，等待时修改为 B；A 的响应返回后仍作为有效预览。立即执行和提交工单入口只检查 sqlStale，因已被重置为 false，允许使用 A 的 SQL。页面预览显示的是 A 的文本，不能声称后端偷偷执行未显示的 SQL；缺陷是其与当前表单 B 不一致却不再提示过期。
- 建议：生成请求绑定表单版本/摘要，响应只在对应版本仍有效时清除过期；多请求返回乱序时只接受当前代际。生成中禁改可作为交互策略，但不能代替响应关联校验。
- 回归验收：首次生成中修改、已有预览重新生成中修改、切换编辑面板、多次请求乱序、取消变更后迟到响应；旧 SQL 不得被标为当前有效，执行/工单必须对应用户确认的同一版本。MySQL/PG 共用该前端链。
- 依据：`StructView.vue:138-148,474-514,537-540,664-667,728-748,768-772`；TableEditorColumnsPanel/FormPanel 未接收 createSQLLoading 禁用标记。静态异步分析，未做浏览器慢网络复现。

## F-180 [P1 条件性失败后继续执行] 表结构逐条执行忽略接口层失败，仍可派发后续 DDL

- 执行链：StructView.handleRun 逐条发送 sqlList=[sql]，只在 res.success=true 且 res.data[0].success=false 时设置 error=true。公共 request.js 对业务失败返回 res，对若干传输失败路径最终返回 err；service 包装没有再抛错。res.success=false/undefined 时 handleRun 既不记录该 SQL 的失败/未知，也不停止循环。
- 场景：第一条 DDL 请求以业务错误返回，或网络/服务故障被请求层转换为错误对象，下一条仍被发送；可能执行依赖前置结果的 DROP/CREATE/ALTER，产生超出当前已知成功范围的部分变更。网络错误还可能发生在数据库已执行但响应丢失之后，不能把第一条简单当作未执行。F-56 的 table 字段缺失在仅表权限账号上会提前拒绝，具有 schema/全局权限的正常页面路径仍可到达本项。
- 状态影响：该失败不进入 executeInfo，needFetchNewData 可保持 true；关闭结果窗口可继续刷新/重置表单，无法提供完整逐条证据。真正抛出的异常则因 handleRun 缺 finally，可能留下 executeSQLLoading=true；不是所有网络错误都会抛异常，两种返回契约分别处理。
- 建议：统一区分 API成功、SQL成功、明确失败、结果未知；任一非确认成功都停止后续派发并记录其余未执行项，finally 收敛 loading。已提交/未知的语句不能自动从头重放，刷新与重试须基于核对后的实际结构。后端批量接口也应明确失败停止契约，不能仅依赖 UI 循环。
- 回归验收：多条脚本第一/中间条 SQL失败、业务失败、HTTP失败、超时/响应丢失、会话关闭报错；后续请求计数为零，执行记录区分成功/失败/未知/未执行，loading可恢复，部分成功不会被误认为全部完成。MySQL/PG分别核对实际提交边界。
- 依据：`StructView.vue:537-598`；`frontend/src/services/http/request.js:165-224,225-291`；`frontend/src/services/http/index.js`；`DsTableEditorServiceImpl.java:229-253`。现有 tests/frontend/sql/table_editor_dameng_defaults.md 明确不覆盖立即执行，不能证明此错误矩阵通过；未执行任何 DDL、HTTP或浏览器动作。

## F-181 [P2 确认初始化失败状态错误] 表结构读取失败仍设置已初始化，并把空/default 表单作为原始结构

- 执行链：getSchema 成功后 initData 将各明细面板清为空数组；随后 initSchemaEditor 收到 res.success=false 直接 return，不向外传播失败。getSchemaAndInitData 无返回值检查，继续 originalFormData=当前表单、tab.init=true，清空 SQL 和权限信息。请求层将业务错误作为正常返回值，所以外层 catch 不会介入。
- 场景：打开已有表，表单定义接口成功、真实表结构读取因权限/元数据失败返回业务错误；界面进入已初始化状态，明细为空/默认值，而非明确未加载。执行后的重新初始化若失败，也会丢掉当前编辑表单并把默认内容当基线。getSchema 本身返回业务失败时也可能继续后续流程。
- 边界：列数/必填校验可能阻止直接生成脚本，不能把空表单状态直接推导成自动 DROP 全表字段；确认缺陷是加载失败却发布成功初始化状态，真实基线缺失且不能可靠继续编辑。
- 建议：定义获取与对象读取都成功才提交整组初始化状态；失败保留原编辑内容并明确未加载/可重试，不重置基线、SQL或已确认执行结果。初始化使用请求代际以避免旧结果覆盖。
- 回归验收：首次/执行后重载，定义成功+结构失败、定义失败、网络返回错误对象、恢复重试；失败时 tab.init 不得代表成功，用户编辑不被清空成可信基线，恢复后才更新 originalFormData。
- 依据：`StructView.vue:261-340`；`frontend/src/views/sql/index.vue:887-918`；`frontend/src/services/http/request.js:165-224,225-291`。静态状态分析，未做浏览器故障测试。

## F-182 [P2 确认部分成功后重放] 表结构执行失败保留原脚本为有效，再次执行从已成功的第一条开始

- 执行链：handleRun 每次从 this.sqls 全量生成本地 sqlList 并清空 executeInfo；SQL业务失败时仅 error=true、needFetchNewData=false，没有记录可恢复的成功进度或将 sqlStale 设为 true。关闭结果框因此跳过结构刷新，保留同一 sqls；executeSQLLoading 结束后按钮仍可用，下次从头开始。
- 最小场景：索引修改由 TableEditorImpl 生成 DROP旧索引→CREATE新定义。第一条成功，第二条因临时资源/约束原因失败；正常关闭结果框后再次执行，先重发 DROP，因索引已不存在而失败，后面的 CREATE 被跳过。即使第二条失败原因已消除，界面上的原脚本也无法直接恢复到目标状态。MySQL DDL 已提交可明确形成此状态；PG在实际自动提交/独立请求提交配置下同样需验收。
- 边界：不是后台自动重试，也不声称所有成功 DDL 重放都会再次产生数据副作用；问题是 UI 将部分执行过的脚本继续当作可直接执行计划，同时覆盖前次 executeInfo。F-180 是同一次循环遇接口失败还继续，本项是正常 SQL失败停止后用户再次执行，两者不同。
- 建议：发生任何已执行或未知结果后使原计划失效，保留逐条结果并读取真实结构重新计算剩余变更，或使用明确绑定版本/执行坐标的恢复方案；禁止无提示地从头重放旧计划。
- 回归验收：DROP成功/CREATE失败、ADD成功/后条失败、rename后失败、首条即失败、结果未知；关闭/重进/再次执行不盲目重放已成功语句，原始执行证据保留，重新计算后能达成用户目标而不重复副作用。
- 依据：`StructView.vue:537-598,766-772`；`TableEditorImpl.java:254-273`；`MyEditorProvider.java:500-508`；`PgEditorProvider.java:493-498`；`DsTableEditorServiceImpl.java:223-261`（页面每次单条请求各自建/关会话）。静态序列分析，未实际删建索引或执行重试。

## F-183 [P1 条件性并发变更丢失] 表结构生成未绑定用户打开时的基线，其他人新增列可被生成为删除

- 执行链：StructView.generateSql 只发送当前完整 tableSchema、表名和 levels，不发送 originalFormData/结构版本。EditorGenFO 也没有原始基线。tableEditorGenerate 重新读取当前共享 ETable 作为 source，再将旧表单映射到它的 clone；formUiData 用表单列列表整体替换 target.columnList。TableEditorImpl 对 source 有、target 没有的列直接生成 DROP COLUMN。
- 交错：A 打开 t(id)，B 新增 c 并刷新该表编辑数据，使共享缓存成为 t(id,c)；A 只修改 id 的注释，仍提交只含 id 的表单。生成器把 c 视为 A 要删除的列，输出 DROP COLUMN c。关闭缓存、直接读取新结构时同样可发生，因此不是 F-163/F-166 的旧缓存问题，而是缺少用户基线/三方比较。
- 影响边界：预览会显示生成的 DROP，执行仍需用户确认和已有权限；并非无交互自动删列。但工具把用户未见过的并发新增列解释成删除意图，执行后可能丢失该列数据。同名字段属性被其他人修改，也可能被旧表单覆盖。仅增加一次刷新不能解决缺少原始基线的问题。
- 建议：保留打开时的结构版本/完整基线，生成时比较基线、用户修改和当前结构，遇冲突要求显式处理；生成计划也绑定执行时应满足的结构前提。不得把完整旧表单当作无条件覆盖当前数据库的目标。
- 回归验收：A/B 两用户或两标签，B 新增/修改/删除列或索引后 A 仅改无关注释；不生成未由 A 明确请求的破坏性回退。覆盖缓存开启/关闭、生成后再次变更、MySQL/PG，并确认真正主动删除仍正确生成。
- 依据：`StructView.vue:474-488`；`EditorGenFO`；`TableEditorUiData`；`DsTableEditorServiceImpl.java:155-178`；`TableEditorUiDataUtils.java:123-128,202`；`TableEditorImpl.java:181-197`；`RemoteDsSchemaService.java:415-428`。仅静态并发推演，未执行两个用户会话或 DROP COLUMN。

## F-184 [P2 条件性编辑状态丢失] 执行窗口未到终态即可关闭并重置表单，旧执行循环仍继续

- 执行链：handleRun 每条响应后即显示结果弹窗，而后续语句仍使用方法内 sqlList 继续执行。弹窗关闭按钮没有 executeSQLLoading 禁用条件，handleCloseExecuteInfoModal 也不检查是否仍在执行；只要此前没有 SQL失败，便按 needFetchNewData=true 修改页签身份并 getSchemaAndInitData，清空 sqls/sqlString、重置表单与 originalFormData。清空组件字段不会停止旧方法局部数组中的后续执行。
- 交错：第一条成功，第二条请求仍在执行；用户关闭结果框，初始化读取到部分完成的结构并替换用户目标表单。随后第二条失败，旧循环设置 needFetchNewData=false 并重开结果框；再次关闭跳过刷新，目标编辑内容/原计划已在提前关闭时清空，无法按原目标恢复。即使后续成功，也会出现执行未结束时将中间结构认作编辑基线的窗口。
- 边界：关闭按钮不等于取消数据库操作，不能要求它自动中断 SQL；问题是缺少“隐藏执行窗口”和“执行完毕后重载”的状态区分。F-182 的正常终态失败保留旧脚本与本项提前清空是不同路径。
- 建议：关闭只隐藏报告，不重置执行上下文；由唯一执行拥有者在终态后决定如何刷新，保留原目标和逐条结果。若不支持后台继续，应禁止执行中关闭并明确反馈，仍需防止迟到响应覆盖新编辑代际。
- 回归验收：第一条成功/第二条阻塞时关闭，随后分别成功、SQL失败、网络结果未知；原编辑目标及执行证据不丢失，不把中间状态发布为完成基线。覆盖页签切换与关闭后重新打开，不能派发第二套并行旧计划。
- 依据：`StructView.vue:543-598,789-811,261-277`；`CCModal.vue` 的自定义 footer/on-cancel 透传。静态异步状态分析，未运行浏览器或 SQL。

## F-185 [P2 确认列位置操作未实现] 已有表上下移动列不生成位置变更，移动主键列却可能重建主键

- 执行链：TableEditorColumnsPanel 对已有表也开放 moveSelected，改变 rows 顺序并调用 syncPrimaryColumnOrder。完整表单顺序传到 targetColumnList；TableEditorImpl 虽能检测列表顺序不同，但随后按 source/name 匹配列，只对字段属性变化生成 rename/change，并无位置比较或 MySQL FIRST/AFTER 动作。纯普通列换序最终没有 SQL，前端提示结构未修改。
- 相邻副作用：移动复合主键列还会按行顺序重排 primaryKey.columns；后台可据主键列列表变化生成 DROP/CREATE PK，但普通列顺序仍不变。用户以为移动物理列，实际可能改变主键索引顺序，影响索引用途。新建表按目标数组生成列顺序，是另一条有效路径，不纳入“全部换序失效”。
- 建议：已有表列位置修改按数据库能力实现完整定义及位置子句；PG不支持直接换序时明确限制，而非开放无效操作。列布局顺序与复合主键键序应独立编辑，不能隐式耦合。
- 回归验收：MySQL已有表普通列上下移、新增列插入中间、复合PK列移动，新建表换序；PG已有表明确能力边界。验证 ORDINAL_POSITION 和 PK键序分别符合用户明确操作，不产生无关索引重建。
- 依据：`TableEditorColumnsPanel.vue:14-15,373-378,858-875`；`TableEditorUiDataUtils.java:123-202`；`TableEditorImpl.java:181-240`；`EditorUtils.java:51-63`；`MyEditorProvider.addColumn/columnChange`。未执行浏览器或 ALTER。

## F-186 [P2 确认建表脚本不完整] MySQL/PostgreSQL 原表外键已读取，但生成 CREATE 脚本不输出约束

- 执行链：完整 loadTables 获取 FK，EditorHelperDm 将其加入 ETable.foreignKeys；ActionServiceImpl.generateObjectScript→DsSchemaServiceImpl→diffActions(create=true) 调 MyCreateUtils.buildCreate。该方法输出列、PK、索引后直接结束，foreignKeys 段只有注释，没有外键 SQL或遗漏提示。
- 影响：用平台生成脚本复制带外键的 MySQL 表，会得到缺少引用约束及 ON DELETE/UPDATE 规则的结构，不能作为原表完整定义；原表本身不因生成动作被修改，不声称自动删除已有 FK。
- 能力边界：已核对 MySQL UiPanel 的外键面板继承空实现，不能把空的 createForeignKey/dropForeignKey helper 直接报告为用户可点击外键编辑失败。本项限定实际开放的对象建表脚本生成路径。
- 建议：生成器完整输出 FK 及依赖顺序；如产品有意只生成局部定义，必须明确标注排除内容、提供获取完整定义的路径，不能静默当完整建表脚本。
- 回归验收：单列/复合FK、自引用、跨库引用、各种引用动作的源表→生成→隔离库重建，约束与行为一致；父表尚未创建时依赖说明清晰。
- 依据：`MyMetaProviderDm.fetchForeignKeys`；`EditorHelperDm.java:130-143`；`ActionServiceImpl.java:270-278`；`DsSchemaServiceImpl.java:136-159`；`TableEditorImpl.java:81-84`；`MyCreateUtils.java:75-96`。静态路径确认，未复制或创建数据库对象。
- PostgreSQL 扩展：PgMetaProviderDm:553-581 同样完整装配 FK，但 PgCreateUtils.buildCreate:44-129 仅生成列、PK、注释和索引，不遍历 foreignKeys；PgEditorProvider:615-626 的 FK 操作也为空，且 PG UiPanel 同样未覆盖基类空外键面板。故对象脚本缺外键的确认范围扩至 PG，不重复编号，也不声称存在已开放的外键编辑 UI。PG 回归须增加跨 schema、自引用、复合 FK 和引用动作的脚本保真。

## F-187 [P2 确认 CHECK 约束保真缺口] MySQL/PG 完整结构读取和建表脚本均遗漏 CHECK，差异比较也未纳入

- 执行链：AbstractMetadataProvider.loadTables 虽调用 fetchTableConstraints，但其默认实现返回空 Map；当前 MyMetaProviderDm/PgMetaProviderDm 均未覆盖该方法。RdbTable 与 EditorHelperDm 本来支持 checkConstraints，却没有实际采集数据。双方言 MyCreateUtils/PgCreateUtils 的建表流程也未输出 ETable.constraints 中的 CHECK。
- 最小场景：MySQL 8.0.16+ 或 PG 已有 CHECK(amount >= 0) 的普通表，平台生成的建表脚本缺少该约束；按脚本建立的副本不再具有相同的行值校验。原表自身不会因只读生成动作被改变，直接执行用户自行编写的 CHECK SQL 不受此问题等价限制。
- 门禁边界：SchemaFingerprintUtils.canonicalJson/blockJson 也没有 checkConstraints 字段，因此只改变 CHECK 表达式/有无、其他纳入字段相同时，结构比较缺少证据。这个缺口即使修 F-155 改用完整 loadTables 仍存在：需要同时补 provider 与规范化字段。当前不将其描述为绕过所有发布审批，仅指 CHECK 语义未被结构等价检查覆盖。
- 建议：按数据库版本采集 CHECK 名称/表达式及执行或验证状态，传到展示、脚本和结构比较；不支持保真时明确披露遗漏或拒绝以“完整定义”交付。MySQL 较老版本不执行 CHECK 的语义不能套到 8.0.16+，PG NOT VALID 等状态也不能简单等同无约束。
- 回归验收：单/多列 CHECK、多个约束、约束增删和表达式变化、MySQL ENFORCED/NOT ENFORCED、PG NOT VALID，源表→读取→建表脚本→隔离重建保持校验规则与状态；差异门禁能识别关键变化或明确报告不可验证。
- 依据：`AbstractMetadataProvider.java:249-256,385-387`；双方言 provider 未覆盖 fetchTableConstraints；`EditorHelperDm.java:198-209`；`MyCreateUtils.buildCreate`；`PgCreateUtils.java:44-129`；`SchemaFingerprintUtils.java:78-129,153-195`。现有预检 ADD CHECK 测试只确保不把 CHECK 当列名误拦，不能证明采集/生成/指纹正确。未查询真库、创建约束或运行测试。

## F-188 [P1 确认 PG 自动生成规则遗漏] CREATE 脚本不调用生成列/identity 构造逻辑，输出普通列

- 执行链：PgMetaProviderUtils.convertColumn 读取 identity_generation、generation_expression 和相关序列选项，保存到 VIRTUAL_TYPE 等属性。EditorHelperDm 将属性复制到 EColumn；PgCreateUtils.buildColumn→PgTypeUtils.buildColumnMsg→buildDefault2Create 的 Virtual Type 分派被注释，实际只看 defaultValue。identity/生成列在 information_schema 中的 column_default 为 null，最终不输出生成规则。buildVirtualType/buildIdentityColumn 方法虽存在，当前 CREATE 调用链不调用。
- 最小场景：PG id INTEGER GENERATED ALWAYS AS IDENTITY 生成成普通 INTEGER NOT NULL，没有 identity；插入省略 id 将不再生成值。PG b INTEGER GENERATED ALWAYS AS (a+1) STORED 生成成普通 INTEGER，没有计算表达式。BY DEFAULT、序列步长/起点等同样不能通过当前建表路径保真。
- 边界：UI 的新增 Virtual Type 选项注册也被注释，不能仅凭辅助方法存在声称用户可直接选择该模式；实际可达路径是已有数据库对象的建表脚本生成。不同于 F-171 的 MySQL 表达式根本未采集，本项是 PG 已采集但生成入口未消费。只读生成不改变原表。
- 建议：生成时按元数据里的普通默认值/identity/生成列分别输出，并保持模式、表达式和序列选项；暂不支持时明确拒绝交付不完整替代定义。不要把恢复注释代码当作完整修复，还需校验版本支持和属性值格式。
- 回归验收：PG ALWAYS/BY DEFAULT identity、非默认 increment/start/min/max/cache/cycle、STORED 表达式列，源对象→生成→隔离库创建→省略列插入/修改依赖列，生成行为一致；普通列、serial 与用户自定义 nextval 单独回归。
- 依据：`PgMetaProviderDm.java:86-89`；`PgMetaProviderUtils.java:606-637`；`EditorHelperDm.java:95-105`；`PgCreateUtils.java:61-84,195-201`；`PgTypeUtils.java:37-43,73-131,669-709`；`PgTableEditorUiPanelFactory.java:216-228`。仅静态链路检查，未创建 identity 或执行插入。

## F-189 [P2 确认列注释编辑无效] PG columnChange 将新注释与自身比较，永远不生成注释变更

- 执行链：EColumn.testChangedExcept 检测到注释变化后，TableEditorImpl 调 PgEditorProvider.columnChange；该方法的注释分支判断为 !Objects.equals(newInfo.getComment(), newInfo.getComment())，永远为 false。只改注释且无其他差异时返回空 SQL，前端会提示表结构未修改；同时改类型等属性时只生成其他变更，注释被遗漏。
- 边界：PgEditorProvider.columnComment 独立方法有正确构造，但正常结构 diff 的该路径并不调用它；新建/新增列的注释也有其他有效路径，不能说 PG 所有注释功能都失败。
- 建议：比较旧列与新列注释，复用统一的名称及字面量转义构造，明确删除注释时 NULL/空串语义；已有未调用 helper 的存在不能替代正常调用链验证。
- 回归验收：只改注释、清空注释、rename+注释、类型+注释、相同注释不生成重复语句，以及特殊引号/名字；预览和执行后的注释与用户目标一致。
- 依据：`EColumn.java:175-176`；`TableEditorImpl.java:199-217`；`PgEditorProvider.java:331-340,473-481`；`StructView.generateSql` 的空 SQL 提示。未运行测试或 COMMENT SQL。

## F-190 [P2 确认 serial 默认定义重复] PG 已有自增列生成 serial 类型后又追加原 nextval DEFAULT

- 执行链：safeToPostgresTypes 对默认表达式含 nextval 的整数列改标为 SERIAL/BIGSERIAL/SMALLSERIAL；convertColumn 同时保留 column_default 并将 nextval 标为函数。EditorHelperDm 原样带到 EColumn。PgTypeUtils.buildColumnType 输出 serial，buildColumnMsg 又调用 buildDefault2Create→buildDefault，其 isFunc 分支先于 SERIAL 特殊处理直接返回 DEFAULT nextval(...)。
- 最小场景：已有 id serial 的对象建表脚本生成 id serial NOT NULL DEFAULT nextval('t_id_seq'::regclass)。serial 展开本身带默认值，再显式声明 DEFAULT 会产生重复默认定义错误，不能作为可直接重建脚本。用户自定义共享序列的整数默认也被仅凭文本归类为 serial，尚未证明序列所有权等价。
- 边界：只确认该读取→生成链输出重复默认；不把它描述成已经成功创建并共享了原序列。无默认值、用户直接新建 serial 的路径不必触发。
- 建议：明确选择 serial 简写或整数+显式序列/默认值两种互斥表示；保留原序列身份、所有权及创建依赖，不能仅凭 nextval 文本认定可自动转换为独立 serial。
- 回归验收：smallserial/serial/bigserial、整数引用自定义/共享序列、限定schema和特殊序列名；脚本可创建且默认声明唯一，序列归属/独立性与声明的复制策略一致。
- 依据：`PgMetaProviderUtils.java:424-464,606-611`；`EditorHelperDm.java:84-105`；`PgTypeUtils.java:37-43,124-145,236-244`；`PgCreateUtils.java:61-78,195-201`。静态链确认，未执行生成脚本或查询序列。

## F-191 [P2 确认 PG 默认值二次引用] 元数据 SQL 表达式被当成原始字面值再次加引号

- 执行链：PgMetaProviderDm 直接读取 information_schema.columns.column_default（SQL表达式），convertColumn 不解码文本，只按有限 isFunc 规则打标。普通带类型转换的字符串表达式不匹配该规则；EditorHelperDm 仍原样传递。PgTypeUtils.buildDefault 对 TEXT/VARCHAR/日期/JSON/UUID 等类型再次转义并加单引号，混淆 SQL 表达式和未引用原始值。
- 最小场景：TEXT DEFAULT 'pending' 的元数据通常为 'pending'::text，生成变成 DEFAULT '''pending''::text'，实际默认文本包含引号和 ::text，不再是 pending。UUID/日期等带 cast 的常量被同样包装后可能因格式无效而创建失败。函数默认如 gen_random_uuid() 未命中现有白名单时也会被当作 UUID 文本，而非函数调用。
- 边界：NOW()/CURRENT_TIMESTAMP/nextval 等特判表达式有独立路径，不声称所有 PG 默认值都会失败。该问题可在对象脚本生成直接发生，不依赖用户重新编辑默认值或前端处理。
- 建议：模型明确区分数据库规范 SQL 默认表达式与用户输入的原始常量；元数据默认表达式应保真传递或经方言 AST处理，不使用函数名白名单推断是否需要引用。
- 回归验收：PG text/varchar、空串、日期、UUID/JSON/JSONB、函数默认、cast及嵌套表达式，源表→生成→隔离重建后省略列插入的值/调用行为一致，脚本合法。需用真实元数据形态验证而非只构造无引号的默认字符串夹具。
- 依据：`PgMetaProviderDm.java:86,98`；`PgMetaProviderUtils.java:457-464,606-611`；`EditorHelperDm.java:95-103`；`PgTypeUtils.java:140-197`；`DsSchemaServiceImpl.java:148-159`。仅静态语义分析，未插入数据、创建表或运行测试。

## F-192 [P2 确认 domain 身份丢失] PG domain 列按基础类型读取并生成，复制结构不再引用原 domain

- 执行链：PgMetaProviderDm.COLUMNS_BASIS 对 typtype=d 将 type_name 替换为 format_type(typbasetype)，只保留原 type_oid；safeToPostgresTypes 在原 domain OID 不属于内建类型时，按已被替换的 type_name 匹配基础类型。convertColumn 又将该基础名写入 DATA_TYPE/COLUMN_TYPE，没有保存原 domain 的限定名称。EditorHelperDm 使用 sqlType.codeKey，PgTypeUtils 输出基础类型。
- 最小场景：CREATE DOMAIN positive_int AS integer CHECK(VALUE>0)，表列使用 positive_int；生成对象建表脚本时该列变为 integer，不再由 domain 执行正数约束。普通基础类型上的 domain 足以触发，不要求 enum/domain嵌套。继承的 NOT NULL 有单独读取，但不能替代 domain 的类型身份及其他约束。
- 边界：生成脚本不会修改原表；如果用户用脚本建副本或显式修改该列，则可能失去原 domain 语义。F-187 的表级 CHECK 采集遗漏与 domain 约束不同，不把补表级约束当成恢复 domain 身份。
- 建议：保留真实限定类型名/OID、domain身份及基础类型用于显示/值处理的独立字段；生成应引用原 domain，并明确外部类型依赖。若不能创建依赖，不得静默改成基础类型。
- 回归验收：整数/文本 domain、带 CHECK/DEFAULT/NOT NULL、不同schema同名domain、domain与基础类型同表；读取→生成→隔离重建保持类型身份和校验。域类型变化的结构比较单独校验，不只比较基础长度。
- 依据：`PgMetaProviderDm.java:72-86`；`PgMetaProviderUtils.java:424-441,614-619`；`EditorHelperDm.java:81-105`；`PgTypeUtils.java:225-251`。仅静态调用链及PG类型语义分析，未创建domain或执行SQL。

## F-193 [P2 确认自定义类型读取阻断] PG 普通 enum/composite 列无法匹配内建枚举时，整表元数据加载失败

- 执行链：safeToPostgresTypes 先按静态 OID查找，再调用 PostgresTypes.valueOfCode(type_name)；后者在名称不匹配内建枚举时直接抛 UnsupportedOperationException，不返回 null。convertColumn 的每列 catch 将其包装为 SQLException 并退出整个方法，因此后面的 columnTypeMappingToJdbcType 对 typtype=e/c 的 VARCHAR/STRUCT 兼容分支来不及运行。
- 最小场景：含用户创建 enum status_enum 或 composite address_type 的表，动态OID及名字不在静态类型表中，任一该类型列就可阻断完整表详情、列加载和轻量 fetchSelectObject。不是只有该列显示未知类型；也不是所有扩展类型均失败，部分内建/geometry等已有名称映射。
- 影响边界：结构浏览/编辑及元数据依赖功能受影响，治理读取异常按现有规则成为 UNVERIFIABLE；不要把这条失败关闭路径描述为放行。巡检的吞异常误报另见 F-146。直接 JDBC 查询值的路径须单独核对，不据此断言该表的所有 SELECT 都不能执行。
- 建议：可浏览的未知/自定义类型保留真实类型身份和通用JDBC分类；编辑能力不支持时仅限制对应操作，不能因一个合法列类型让整表元数据失败。确保枚举匹配失败和后续通用类型处理契约一致。
- 回归验收：内建类型、普通enum/composite、自定义类型数组、domain、受支持扩展类型；整表结构读取保留所有列与限定类型名，不能静默丢列。发布门禁要么有可信比较，要么明确不可验证，不能降成假一致。
- 依据：`PostgresTypes.java:216-242`；`PgMetaProviderUtils.java:424-441,467-488,588-589,651-655`；`PgMetaProviderDm.java:496-528,736-737`；`PgUmiServiceDm.java:55-58,98-101,116-124`。未运行provider测试/真库请求，未将静态fallback方法的存在当作实际执行成功。

## F-194 [P2 确认 PG 负 scale 被改写] numeric 生成器将合法负数 scale 截为0，改变数据舍入语义

- 执行链：PG provider 将 numeric_scale 存入 RdbColumn，EditorHelperDm 原样传入 EColumn；PgTypeUtils 的 NUMERIC 与 NUMERIC_ARRAY 分支都对 numericScale 调 between(scale,0,1000)。NumberUtils.between 明确将小于下界的值替换为下界，不是仅校验。
- 场景：PG15+ 的 numeric(2,-3) 允许向千位舍入，生成 CREATE/列类型定义时变成 numeric(2,0)，变为个位尺度且范围不同。已有对象脚本生成直接使用元数据，不能通过前端限制负数来修复。
- 边界：旧版PG不支持负scale，必须按实际版本区分；本项限定支持该定义的PG15+。结构指纹仍读取原 numericScale，不能据生成错误断言指纹也必然遗漏这个变化。
- 建议：按版本采用真实precision/scale范围，合法参数原样保留，非法输入明确拒绝，不静默截断。类型生成与 USING 转换使用一致定义。
- 回归验收：PG15+负/零/正scale、scale大于precision、numeric数组及无修饰numeric，元数据→生成→隔离重建的类型与舍入行为一致；旧版明确拒绝不支持形态。
- 依据：`PgTypeUtils.java:257-267,442-452`；`NumberUtils.java:466-476`；`PgMetaProviderUtils.java:604-605`；`EditorHelperDm.java:91-103`。仅静态语义检查，未创建numeric列或插入数据。

## F-195 [P2 确认 PG 时间类型转换语法错误] ALTER 的 USING cast 将精度追加在时区短语后

- 执行链：PgEditorProvider.columnChange 先用 PgTypeUtils.buildColumnType 生成目标类型，再单独用 findDataType 生成 USING 的 cast类型。前者正确输出 timestamp(3) with time zone；后者直接将 dbType（如 timestamp with time zone）与 (3) 拼接，变成 timestamp with time zone(3)。time及without time zone枚举同样受影响。
- 最小场景：已有 timestamp(6) with time zone 列改精度为3，生成 ALTER COLUMN ... TYPE timestamp(3) with time zone USING ...::timestamp with time zone(3)。PG要求精度位于 timestamp/time 后、时区说明前，后半段不合法，正常精度修改无法执行。
- 边界：时间列普通 CREATE使用正确构造函数；没有类型/精度变化时不进入 USING 分支。数组findDataType提前返回dbType，不能把本语法错误无条件扩展到数组。
- 建议：目标类型与cast类型共用正确的方言类型渲染，区分类型修饰符与COLLATE等外部子句，避免两套字符串拼装规则。
- 回归验收：time/timestamp × with/without time zone × 精度0/3/6，改精度/改类型生成的TYPE和USING都可解析，实际结果符合目标精度；纯注释/普通CREATE/数组类型另回归。
- 依据：`PgEditorProvider.java:277-290,444-453`；`PgTypeUtils.java:291-306,783-793`；`PostgresTypes.java:56-59`；项目 PG grammar `PgSqlParser.g4:3765` 的 constdatetime 为类型→修饰符→时区。未执行SQL或parser测试。

## F-196 [P2 确认分区结构遗漏] MySQL/PG 分区表建表脚本不保留分区定义，结构指纹也未覆盖

- MySQL链：fetchTablePartition 查询 INFORMATION_SCHEMA.PARTITIONS，convertPartitions 保存分区项及部分属性，EditorHelperDm 向 ETable 传递分区；但 MyCreateUtils.buildCreate/buildTableCreateOption 完整流程没有消费 partition，也没有输出 PARTITION BY/分区边界。
- PG链：对象列表包含 relkind=p 的分区父表并映射为 Table；详情查询只保留 relkind及pg_inherits父表名，没有采集声明式分区键/策略/边界，fetchTablePartition 沿用空实现。PgCreateUtils 依据 relpersistence选择普通/临时/unlogged TABLE，没有 PARTITION BY 或 PARTITION OF 生成分支。
- 影响：用户用平台对象建表脚本复制分区父表，会建立普通表而非等价分区表；PG子分区也缺失声明式归属和边界。数据路由、边界检查、分区维护与裁剪行为不能被保留。仅生成脚本不改变原表，不声称所有直接提交分区DDL的执行能力失效。
- 比较边界：SchemaFingerprintUtils的规范化结构未纳入partition/PG relkind及边界；其他纳入字段相同时，分区布局变化不影响指纹。需要明确门禁覆盖边界，不能用当前指纹证明完整分区等价。F-155修完整结构接口也不能独自修复未采集/未比较的分区属性。
- 建议：按方言分别建模分区策略、键/表达式、边界和父子关系，生成与比较保持一致；暂不支持时明确拒绝提供无警告的等价重建脚本，或标注不可验证。
- 回归验收：MySQL RANGE/LIST/HASH/KEY及子分区；PG RANGE/LIST/HASH父表、叶分区、DEFAULT分区及多层结构。源对象→脚本→隔离重建核对分区目录与行路由，差异门禁能识别关键变化或明确降级。
- 依据：`MyMetaProviderDm.java:446-459`；`MyMetaProviderUtils.java:922-949`；`EditorHelperDm.java:164-197`；`MyCreateUtils.java:52-173`；`PgMetaProviderDm.java:50-58,270-271`；`PgMetaProviderUtils.java:545-575`；`AbstractMetadataProvider.java:381-382`；`PgCreateUtils.java:44-129,147-192`；`SchemaFingerprintUtils.canonicalJson/blockJson`。静态调用链确认，未创建/复制分区表或运行测试。

## F-197 [P2 确认继承关系格式不一致] PG 普通继承表直接生成脚本时遗漏 INHERITS

- 执行链：PgMetaProviderDm 查询 STRING_AGG(inhparent::regclass::text, ',') AS parent_table，convertTable 原样存入 INHERITED_FROM，EditorHelperDm.fillAttr 传给 ETable。PgCreateUtils.buildTableCreateOption 只有属性以 [ 开头、] 结尾才输出 INHERITS；正常单父表值如 public.parent 不满足此条件。
- 可达性：DsSchemaServiceImpl.generateObjectScript 直接 loadTableEditor→restore→diffActions(create=true)，没有经过 PgTableEditorUiDataSpi.fillUiData 把父表名转换成数组的界面路径。因此直接对象脚本会漏掉真实继承关系，不能用UI中的数组转换证明该路径正确。
- 影响：复制普通继承子表时生成独立表，继承关系及父表查询包含子表等语义改变；读取的继承列可能仍被展开成列，但不等于保留继承关系。本项限定普通INHERITS，声明式分区的PARTITION OF不能用INHERITS替代，另见F-196。
- 建议：内部模型使用统一的结构化父对象清单，元数据、UI与脚本消费者按同一契约处理，并分别引用schema/name；不依赖展示字符串是否带方括号判断是否有继承。
- 回归验收：单/多父表、跨schema、引用名中的逗号或方括号，直接生成与UI往返生成结果一致；隔离重建后父子关系正确，不遗漏也不错误替换成分区归属。
- 依据：`PgMetaProviderDm.java:53-55`；`PgMetaProviderUtils.java:563`；`EditorHelperDm.java:212-214`；`PgCreateUtils.java:149-166`；`PgTableEditorUiDataSpi.java:199-205`；`DsSchemaServiceImpl.java:148-159`。未执行继承DDL或浏览器操作。

## F-198 [P1 条件性多行误修改] PostgreSQL 数据编辑仅用 ctid 定位，分区/继承父表可匹配多个物理表中的行

- 执行链：PgDataEditorSpi.buildSelect 添加 ctid 隐藏字段，configTableHeader 将其设为 whereKey；buildWhere 无条件只返回 ctid 等值条件，没有主键优先分支，也没有 tableoid。通用 buildUpdate/buildDelete 使用传入目标表名，不加 ONLY 或物理子表限定；保存端按请求的父表身份重新构造 tableMeta，未查询并拒绝分区/继承形态。
- 最小场景：PG 分区父表 t 的两个物理叶分区各有一行 ctid=(0,1)，用户目标是其中一行；生成 UPDATE t SET ... WHERE ctid='(0,1)' 或 DELETE FROM t WHERE ctid='(0,1)' 会在多个分区匹配。普通继承父表也有相同物理地址作用域问题。使用合法 ctid 即可触发，无需 F-50 的引号注入；存在逻辑主键也不能保护这条统一 ctid 分支。
- 消费端：doExecuteDml 接收 ResultCount，或将 RETURNING 行数转成 updateCount，没有对单行编辑的0/1/>1结果建立提交前校验。返回结果转换/展示出错不能撤销先前数据库副作用，不以页面报错证明未执行。
- 可达性边界：当前 F-51 阻断普通数据编辑首次取数，因此不能报告已完成“从页面选一行到误改多行”的动态复现。保存/生成API独立接收合法定位数据，授权用户具备父表DML权限、知道有效ctid并有可写数据库账号时，此执行链仍可达；修复F-51后必须同步阻断此风险。
- 建议：优先用经服务端验证的稳定逻辑键；物理定位需联合 tableoid/ctid并绑定来源表及执行权限，明确并发更新导致ctid变化的冲突语义。单行变更在可回滚事务内校验影响行数，结果未知时不得盲目重放。
- 回归验收：PG普通表、声明式分区父表/叶表、传统继承父表，两个物理表相同ctid、跨分区更新、并发更新/删除和合法PK；单行操作只能影响明确选定行，0行报告冲突，>1行不得提交。分开覆盖注入防护与物理定位作用域，不以一种测试替代另一种。
- 依据：`PgDataEditorSpi.java:60-69,99-107`；`PgDataEditorUtils.java:58-76`；`DsFamilyDataEditorSpi.java:81-108`；`DsDataEditorServiceImpl.java:222-252,419-455,517-538`；`EditorConvertUtils.java:203-243`；`DataEditorController.java:123-137`。静态SQL语义与API链确认，未查询ctid、修改数据、运行测试或浏览器。

## F-199 [P2 确认零行编辑误成功] PG 旧 ctid 更新未命中仍返回保存成功，没有并发冲突结果

- 执行链：PgDataEditorSpi 仅用 ctid 构造 UPDATE，beforeExecute 追加 RETURNING；doExecuteDml 将返回行数写入 ResultCount，并无条件标 success=true，或沿用 JDBC 成功的更新计数。没有检查 updateCount==0。PG afterExecute 返回 Reload.success；saveData 最终设置 DTO.success=true，空行集合变为 refresh=true，保存DTO甚至不携带影响行数供前端判断。
- 场景：读到某行后另一会话更新该行使 ctid 改变，或删除该行；原用户提交旧ctid的修改，数据库正常执行但未命中任何行。接口仍报告成功，而用户的修改没有应用。DELETE零行是否可视为幂等成功可另定产品契约，但UPDATE旧行定位失败不能等同目标值已保存。
- 边界：F-51仍阻断当前普通页面首次取数，确认范围为独立保存API和修复取数后的必测路径，非已完成浏览器复现。MySQL UPDATE计数还有matched/changed rows语义，不能把全部零行一律套成同样冲突；本项以PG旧ctid未命中为明确例子。
- 建议：为单行编辑定义成功/并发冲突/结果未知状态，使用稳定键与版本或其他可靠并发校验；无匹配行保留用户编辑并要求刷新核对，不清除为已保存。
- 回归验收：PG更新前被他人修改/删除、同值更新、正常命中、事务回滚与响应丢失，只有确认命中并完成目标操作才报告保存成功；零行不可被刷新标志掩盖。
- 依据：`PgDataEditorSpi.java:60-61,111-120`；`DsDataEditorServiceImpl.java:419-455,252-279`；`EditorConvertUtils.java:48-67`；`DataEditorExecuteResultDTO`；`LuckySheetDataView.vue:412-468`。静态状态链确认，未修改任何数据库行。

## F-200 [P2 确认保存与回读状态混淆] 数据编辑写入后重新查询失败，仍返回 success=true

- 执行链：通用 DsFamilyDataEditorSpi.afterExecute 为 UPDATE/部分 INSERT 返回 Reload.reload；saveData 仅在执行reload之前检查 !enable && !result.success，随后 doFetchData 返回失败 EditorResultSet 时不再判断，直接转换并设置DTO.success=true。错误消息被携带，同时结果为空触发refresh=true。MySQL插件继承此reload实现，UPDATE路径 checkAndFillRefresh=false，会正常进入回读。
- 影响：写入可能已成功提交，但回填SQL错误/网络异常/结果转换失败时，响应把写入确认与刷新失败混在同一个成功标记中，调用方无法知道哪些字段、主键或生成值尚未核对。当前F-51的ResultSet转换异常本身就能使回读失败；修复F-51后网络/权限等故障仍存在。本项不是把回读失败等同写入失败，也不建议用户直接重放已提交修改。
- 建议：分别表达writeOutcome与reloadOutcome，写入成功但回读失败返回明确的部分完成状态和可重试只读刷新；失败回读不可提供伪造的空行作为完整保存结果，不自动重发DML。
- 回归验收：MySQL UPDATE提交成功后回读网络失败/权限失败/转换失败、回读成功无行、正常回读，保存记录准确区分写入与刷新，重复刷新只读不重放写入。其它使用Reload.reload的方言同样纳入契约回归。
- 依据：`DsFamilyDataEditorSpi.java:143-162`；`MyDataEditorSpi`（继承afterExecute）；`Reload.java:success/reload`；`DsDataEditorServiceImpl.java:252-279,368-393,554-556`；`EditorConvertUtils.java:93-125`。只读分析，无SQL/网络故障注入。

## F-201 [P2 确认插入值语义混淆] 数据编辑将显式 NULL 与使用 DEFAULT 合并，无法向有默认值的列插入 NULL

- 执行链：LuckySheetDataView 的“设置为NULL”将单元格 v 设为 null，新行生成请求将该值原样放进 newData。ChangeRowFO 只有字符串值Map，没有 NULL/DEFAULT/未提供的模式；DsFamilyDataEditorSpi.buildInsert 对 recordData.get()==null 且列有默认值时统一输出 DEFAULT，不区分显式键值为null与未提供。MySQL/PG均复用此逻辑。
- 最小场景：可空列 status DEFAULT 'pending'，新行中明确设置status为NULL，生成INSERT却使用DEFAULT，保存结果为pending而不是NULL。已有行UPDATE的null分支则输出SET status=NULL；同一交互在新增和修改时含义不同。页面还将有默认值列的null统一画成<DEFAULT>，不能表达真实NULL与默认占位的区别。
- 可达性边界：F-51目前阻断普通编辑页初次取数，本项已确认独立生成/保存API的数据转换和UI请求构造，未宣称完整页面动态复现。底层数据库允许显式NULL，不是数据库能力限制。
- 建议：协议明确区分未提供、默认值、SQL NULL、普通值和空串，生成器按用户选择处理；不能用hasDefault决定显式null的含义。
- 回归验收：MySQL/PG可空且带非空默认值列，新增/修改分别选择NULL、DEFAULT、空串、普通值、未编辑；预览和实际存储一致，真实NULL显示不伪装成默认值。
- 依据：`LuckySheetDataView.vue:224-240,625-641,990-1001`；`ChangeRowFO`；`EditorConvertUtils.java:136-153,203-216`；`DsFamilyDataEditorSpi.java:47-77`。静态链检查，未插入数据或运行浏览器。

## F-202 [P2 确认 PG 默认行语法缺失] 全部列被跳过时生成 INSERT INTO t () VALUES () 而非 DEFAULT VALUES

- 执行链：PG identity列被配置为autoincrement/insertReadOnly，PgDataEditorSpi.insertIgnore跳过这些列；通用buildInsert即使index保持0也固定拼接带括号的列和值列表。PG没有覆盖buildInsert的空列分支，beforeExecute只继续追加RETURNING。
- 最小场景：仅含id INTEGER GENERATED ALWAYS AS IDENTITY的表，请求newData={id:null}，Map非空被判为INSERT，id因只读被跳过，最终生成INSERT INTO t () VALUES () RETURNING ...。PG需要DEFAULT VALUES，当前SQL无法插入合法默认行。所有列均为自动生成/插入只读的组合也有同类情况。
- 边界：MySQL允许空列清单默认行语法，不把相同字符串误报为双方言均非法。F-51的当前页面加载阻断仍需先修，保存/生成API可独立触发此构造路径。
- 建议：零个显式写入列时使用方言提供的默认行语法；同时确保空Map请求也能明确表达插入操作，而不依赖非空Map猜测DML类型。
- 回归验收：PG单identity列、identity+生成列、存在普通默认列、非空显式列、完全无输入值请求；正确产生DEFAULT VALUES或相应列值INSERT，RETURNING可保留实际生成值。MySQL默认行路径另验不退化。
- 依据：`PgDataEditorUtils.java:35-45`；`PgDataEditorSpi.java:42-45,111-114`；`DsFamilyDataEditorSpi.java:47-77`；`EditorConvertUtils.java:144-151`；项目PG grammar `PgSqlParser.g4:2973-2979`。未运行SQL/parser或修改测试。

## F-203 [P1 确认数据值与SQL混用] 数值单元格直接拼为表达式，保存入口未校验额外引用资源

- 执行链：saveData 按客户端 columnList 重建类型/只读属性，未重读可信列定义；MySQL/PG 普通数值类型的 templateOfSet/Insert 委托 DsFamilyDataEditorUtils，fmtDataValue 对非字符串/时间/数组原样返回 value，没有数值解析。生成结果放入 queryBody，queryArgs为空。DataEditorController 只校验targetName的DML权限，syncExecuteQuery/worker链不重新分析实际表达式引用资源。
- 最小场景：有A表DML权限、没有B表查询权限，数据库连接账号却可读B；A数值列的新值提交为读取B并返回数值的标量子查询，生成UPDATE A SET n=(子查询) WHERE ...。该单条SQL可在数据库中求值，无需堆叠语句或ctid注入。可将结果写入A，是否能够通过其他出口读回须另按权限核对，不把执行可达直接等同任意数据回显。客户端还可改columnType使值进入原样拼接分支。
- 边界：底层数据库权限仍约束可访问资源，保存入口也有登录/租户/目标表权限保护；本项是额外资源绕过平台级检查，不是匿名写库。F-51阻断普通编辑页初次读取，但独立保存API仍可提交合法目标元数据及定位值，不能把页面失败视为服务端防护。F-49的查询condition额外资源与F-50的ctid拼接是不同入口。
- 建议：写入值使用类型化绑定参数，列类型/只读/定位规则来自服务端可信定义；若确实支持表达式输入，须单独声明模式并解析全部引用与副作用后授权，普通值不能默认按表达式执行。
- 回归验收：MySQL/PG数字常量、科学计数法、边界数值、表达式/子查询/非法数字、伪造columnType；普通值模式下非数值拒绝或作为绑定值失败，额外资源未授权时零数据库副作用。无需使用真实敏感表即可在隔离测试表验证。
- 依据：`DataEditorController.java:123-137`；`DsDataEditorServiceImpl.java:230-250,403-419`；`EditorConvertUtils.java:203-243`；`DsFamilyDataEditorUtils.java:29-59`；`MyDataEditorUtils.java:151-152`；`PgDataEditorUtils.java:223-224`；`QueryServiceImpl.java:299-334`；`SessionAgent.java:193-232,282-315`。仅静态审查，未发送构造请求或运行注入测试。

## F-204 [P2 确认 MySQL 文本值转义不完整] 数据编辑未处理反斜杠，默认SQL模式下保存内容可变化

- 执行链：MySQL普通文本INSERT/SET/WHERE走DsFamilyDataEditorUtils.fmtDataValue，字符串只将单引号翻倍，不转义反斜杠。QueryRequest传入完整SQL文本、无绑定参数；使用PreparedStatement执行完整文本不能补偿已丢失的值/语法边界。所查会话初始化未强制NO_BACKSLASH_ESCAPES。
- 最小场景：默认MySQL模式下，用户输入包含字面量反斜杠+n或反斜杠+t的文本，生成SQL保留该序列，数据库将其解释为换行/制表符。用于WHERE旧值定位时也可能不再匹配原值。单引号与反斜杠组合有额外语法风险，但本项仅按可证明的值保真问题记录，不重复扩大为未验证的提权结论。
- 边界：NO_BACKSLASH_ESCAPES启用时语义不同，PG默认standard_conforming_strings也不能直接套用该例子；F-53是HTTP trim改值，本项发生在SQL编码层，修trim不消除此问题。
- 建议：按真实类型绑定参数，避免手工SQL字面量编码；必须生成可复制SQL时按方言/实际模式转义，并确保预览与执行使用同一值语义。
- 回归验收：MySQL默认/NO_BACKSLASH_ESCAPES模式，文本含反斜杠、n/t、引号、换行、Unicode，INSERT/UPDATE/WHERE逐字符保真；普通单引号路径及PG对应模式分别回归。F-51修复后增加真实页面往返。
- 依据：`DsFamilyDataEditorUtils.java:29-59`；`MyDataEditorUtils.templateOfInsert/templateOfSet/templateOfWhere`；`DsDataEditorServiceImpl.java:403-405`；`MyHooks.java:190-200`。未执行SQL或读取实际数据，未新增测试。

## F-205 [P2 确认原文权限粒度错误] 数据编辑敏感原文鉴权遗漏目标表名，表级授权不能生效

- 执行链：DataEditorController.fetchData 用 levels.dbLevels+targetName 检查 QUERY；但 DsDataEditorServiceImpl.doFetchData 虽有 table 参数，判断 DM_DAUTH_SENSITIVE 时仅使用 levels.asResPath()。DsLevels.asResPath 只拼 dbLevels，不包含表；mapper queryByPathLike 只取请求路径自身及祖先的授权，表级授权不会匹配父schema路径。
- 条件与影响：子账号有目标表QUERY及该表SENSITIVE权限，无全局/schema级SENSITIVE，且脱敏规则命中；本应获得该表原值，却被判 sensitiveAuthorized=false，request.usingValueProcess=true。worker脱敏只消费此开关/列配置，不再补查用户表级授权，因此不能靠下层纠正。原文豁免审计也只在错误判定为true时产生。
- 边界：数据源owner、全局/schema级授权仍可通过，不能描述成所有原文授权失效。F-51当前阻断正常编辑页返回结果，已确认的是鉴权开关错误和修复取数后的功能风险，未动态展示掩码结果；这不是越权泄露，而是合法细粒度权限无法落实。
- 建议：敏感原文判断使用与本次实际目标一致的完整资源路径，并在审计中保留相同对象粒度；包含额外资源的表达式/筛选仍需独立授权，不能因一个表的原文权限豁免其他表。
- 回归验收：MySQL/PG表级、schema级、全局、owner、无SENSITIVE五类权限，以及同schema另一表未授权；验证查询/脱敏开关、原文审计和实际返回一致，不要求用户通过扩大授权修复功能。
- 依据：`DataEditorController.java:74-79`；`DsDataEditorServiceImpl.java:329-364`；`DsLevels.asResPath`；`DmAuthServiceForBizImpl.java:288-328`；`DmAuthResMapper.xml:71-89`；`ImplResultSetRowsBuild.java:307-331`；`SecValueProcessServiceProvider.processRow`。仅静态授权链检查，未读取原文或操作权限。

## F-206 [P1 条件性审计不可追溯] SQL审计依赖当前账号归属，删除账号及SYSTEM执行记录不可查询或清理

- 执行链：RdpUserServiceImpl.deleteSubAccount 调 BaseMapper.deleteById 删除 dm_auth_user，实体没有逻辑删除字段；notifyUser 的当前实现为空，没有保存历史归属。SQL审计写入保存操作者uid/userName，却不保存独立的租户owner。DmExecSqlAuditMapper.sqlAuditCondition 必须通过当前dm_auth_user及parent_id查到属于puid的uid，page/count共用该条件。
- 最小场景：某子账号执行SQL产生审计，管理员合法删除该子账号，原审计尚在保留期内；账号行不再存在，租户管理员查询所有记录或指定原uid都不会命中这些SQL审计。记录物理上仍可存在，不能把本项描述为已经删除历史SQL。操作审计是另一张带owner_uid的表，不据此称所有审计都消失。
- 保留策略影响：deleteAuditBeforeDate 使用同一当前账号关联过滤，因此已删子账号的旧SQL审计也不再被原租户的过期清理命中，形成界面不可见但仍占库的残留。时间未到期的记录不可查询与已到期记录无法治理，是同一缺少稳定归属的根因。
- SYSTEM路径补充：GovAutoAdvanceServiceImpl向V2GroupDispatch传入SYSTEM_OPERATOR（字符串SYSTEM），未标记分组的legacy launcher将其直接写入job.uid；打包时prepareAudit原样保存job.uid。getUserByUid没有SYSTEM身份转换，找不到用户也允许写入；正常账号UID由16位数字生成。因此该路径产生的SYSTEM审计即使已成功结束，也不属于当前用户表中的任何正常租户账号，page/count及保留删除都无法命中。限定为该自动执行链的SQL审计，不把工单事件/操作审计一并声称缺失。
- SYSTEM验收与修复边界：事件必须独立保存可信租户归属与SYSTEM操作者，至少覆盖两个租户的自动预发及人工执行对照；不能简单将uid=SYSTEM加入所有租户的查询OR分支，否则会引入跨租户泄露。补充依据：GovAutoAdvanceServiceImpl.java:66,208-216；V2GroupDispatch.java:105-124；AutoExecServiceImpl.java:310-317,1556-1559；RdpUserServiceImpl.java:155-161；NamingDaoImpl.java:110-117；AuditServiceImpl.java:89-125。
- 建议：在审计事件写入时冻结租户/操作者身份，查询和保留清理按稳定事件归属执行；账号删除不改变历史事件可追溯性。旧记录迁移须有可信归属证据，不能为找回记录取消租户过滤或按名字猜测归属。
- 回归验收：子账号正常/禁用/删除、删除后同名重建、审计未到期/已到期；管理员在授权范围内始终可查保留期内原事件，到期记录按原租户策略处理，不跨租户泄露。验证SQL审计和操作审计各自契约，不用一种表的测试代替另一种。
- 依据：`RdpUserManagerController.java:198-225`；`RdpUserServiceImpl.java:944-954`；`DmAuthUserDO`、`DmAuthUserMapper extends BaseMapper`；`RdpNotifyServiceImpl.notifyUser`；`AuditServiceImpl.java:104-124,249-252,271-300`；`DmExecSqlAuditMapper.xml:59-76,166-186,246-268`；`SqlAuditServiceImpl.java:58-60`。AuditRetentionTest:303-313仅mock mapper校验时间阈值，未验证删除账号后的真实SQL作用域；未删除账号或读取真实审计。

## F-207 [P2 确认异常审计保留缺口] RUNNING审计被改为ERROR但无end_time，永远不匹配保留期清理

- 执行链：SQL_START把end_time设为NULL；worker重新注册时notifyRegister调用updateErrorSql，仅把RUNNING/WAIT_CONFIRM改为ERROR，不补充结束或失效时间。deleteAuditBeforeDate只用截止时间大于end_time判断过期，NULL比较不会为真。原始建表允许end_time为空，后续ACK迁移也没有补齐该语义。
- 最小场景：正常在籍账号、保留配置存在、START已确认、尚无END，worker重新注册后该行成为ERROR且end_time=NULL；任务不重试、不再产生新的有效START时，无论超过多少个保留周期都不会删除。即使补报END，当前completeByQueryId也不接受ERROR（终态证据丢失另见F-99）。本项无需账号删除或SYSTEM参与，与F-206归属过滤问题独立。
- 边界：已有end_time的WAIT_CONFIRM被改ERROR不必然触发本问题；未结束的真实RUNNING不应仅按创建时间粗暴删除。未知执行结果也不能为了便于清理伪造成功/失败的数据库完成时间。
- 建议：为失效/结果未知事件明确可审计的收尾时间与保留策略，区别真实SQL结束时间；在安全收敛终态之后按相应生命周期时间清理，保留必要的未知结果与后续补报证据。
- 回归验收：在籍用户的RUNNING→ERROR且end_time为空、有结束时间的ERROR、正常SUCCESS/FAILURE、仍在运行与待事务确认、断网补报及重复注册；验证到期/未到期边界和保留配置均生效，不误删活跃事件，不伪造执行结论。需要实际mapper条件验证，现有AuditRetentionTest:303-313的mock阈值断言不覆盖NULL语义。
- 依据：`AuditServiceImpl.java:164-188,202-204,271-300`；`DmExecSqlAuditMapper.xml:98-130,155-186`；`V202605070039__sql_audit.java:29-34`；`V202607270001__sql_audit_ack.java:39-68`。仅桌面检查，未运行SQL或清理任何审计数据。

## F-208 [P2 确认打包失败审计未收尾] 自动任务在派发前失败，已准备的SQL审计仍长期PENDING

- 执行链：AutoExecScheduleService线程池调用dispatchJob；dispatchJob/create没有外层事务，create逐条调用另一个服务上@Transactional(REQUIRED)的prepareAudit，已成功返回的审计各自提交。prepareAudit之后还有JSON/ZIP写入及附件注册；任一步骤失败会删除临时包并抛错。dispatchJob捕获后标job FAILED并触发工单/分组失败流程，未按queryId收尾已准备的审计；调度扫描只取INIT，不会自动把FAILED重新打包。
- 最小场景：使用仍在籍的人工执行账号，合法SQL已经prepareAudit成功，随后任务包写入或addAsEditing失败，用户不再重试。此时worker尚未接收任务，无SQL_START/END可补报；任务/工单已经失败，SQL审计却继续PENDING。不是数据库SQL执行失败，更不是已经执行成功；若以后显式重试原queryId并成功，可能再推进状态，不能断言任何情况下都无法恢复。
- 影响：查询审计无法区分真正待派发与已放弃的准备记录；end_time仍为空，又触发F-207所述保留判定缺口。doDeleteJob只删task/job，也没有利用删除前的queryId进行审计协调，不能依赖删除任务自然消除残留。
- 建议：将准备审计与任务/执行attempt关联；明确未派发失败/取消的状态，并在打包异常、派发放弃及删除任务时幂等收尾。不能把未执行事件记成SQL执行失败或成功，也不能为整理审计重放SQL；真实已派发/结果未知的分支须采用独立恢复规则。
- 回归验收：首条prepare前失败、首条提交后包写失败、多条中途失败、附件注册失败、成功准备后放弃派发，以及原任务重试与新attempt；已准备记录均能关联到任务终态，未派发情况下数据库执行次数为0，审计不永久显示待执行，正常执行记录不被错误覆盖。
- 依据：`AutoExecScheduleService.java:104-115`；`AutoExecServiceImpl.java:1344-1351,1353-1354,1414-1428,1467-1468,1530-1559,1574-1588`；`AuditServiceImpl.java:76-125`；`DmExecAutoJobMapper.xml:70-79,248-258`。仅静态事务/调用链审查，未注入磁盘故障、未运行任务或新增测试。

## F-209 [P2 确认审计页响应乱序] SQL审计旧查询覆盖新筛选/页码的结果

- 执行链：SqlLog.handlePageChange、操作人选择触发的handleRefresh均可发起handleSearch；分页及操作人控件没有被refreshLoading禁用。handleSearch的每个成功回调均直接覆盖logData/total并清除loading，没有请求序号、已提交筛选快照或过期响应检查。HTTP层仅在data.cancelPending存在时尝试取消，当前请求未设置；通用取消键还包含请求body，不能据此推断不同页/筛选的请求自动互斥。
- 最小场景：第二页请求A尚未完成，用户点击第三页发请求B；B先返回并显示第三页数据，A随后返回覆盖列表，页码仍为3但显示第二页。快速切换操作人同理，可在B操作者筛选下显示A操作者记录；这是同一授权租户范围内的展示错配，不是跨租户权限绕过。旧请求先完成时也可能过早关闭新请求的loading。
- 建议：只允许当前请求版本更新数据、总数、错误及loading；将表格绑定到已提交查询条件，定义新请求失败时旧数据的保留/过期标记规则。取消请求可减少消耗，但不能代替响应版本校验。
- 回归验收：翻页2→3、操作人A→B、页大小变化与连续刷新，分别安排新先旧后/旧先新后/其中一次失败；最终数据与当前已提交条件和页码一致，旧响应不覆盖新结果，旧请求结束不清除新请求loading。需浏览器或受控异步组件验证，未执行动态复现。
- 依据：`frontend/src/views/system/SqlLog.vue:44,119-129,410-418,476-505`；`frontend/src/services/http/index.js:6-12`；`frontend/src/services/http/request.js:93-97`；`frontend/src/services/http/cancelRequest.js:9-44,47-72`。后端page/count仍应用租户条件，不把前端乱序当作后端漏过滤。

## F-210 [P2 确认审计分页边界缺失] 缺失分页对象、负页大小与offset溢出进入空指针或非法SQL路径

- 执行链：SqlAuditController.queryAll虽有@Valid，但SqlAuditFO.pageData没有非空/级联约束，PageData的int字段也没有范围约束；controller直接解引用pageData。pageUserAllAudit仅将pageSize=0改为20、超过60截为60，未拒绝负数；pageNumber小于1修为1，但offset以int乘法计算。mapper将两者直接绑定LIMIT/OFFSET。
- 最小场景：已登录且具有DM_SQL_AUDIT权限的API请求省略pageData，进入空指针；pageSize=-1进入负LIMIT；pageSize=60、pageNumber=2147483647时offset溢出为-120，进入负OFFSET。后两者均非合法MySQL分页参数。前端正常分页控件不主动产生这些值，本项限定为接口输入契约与错误处理缺陷，不宣称常规翻页必失败或存在SQL注入。
- 建议：在真实接口边界明确分页对象默认/必填契约、页大小正数及上限，使用安全运算并校验offset范围；非法输入在DAO前返回可理解的参数错误，不能靠数据库异常或整数回绕决定行为。PageData.MAX_PAGE_SIZE常量未参与该接口限制，不应按其20推断实际上限。
- 回归验收：pageData缺失/null/空对象，pageSize=-1/0/1/60/61，pageNumber负数/0/1及乘法溢出边界；确认约定默认值与60上限一致，非法请求不进入mapper，合法空页与参数错误可区分。保留现有租户隔离验证。
- 依据：`SqlAuditController.java:64-70`；`SqlAuditFO.java:26-35`；`PageData.java:23-34`；`SqlAuditServiceImpl.java:44-60`；`DmExecSqlAuditMapper.xml:246-257`。仅静态校验，未调用API或执行非法SQL。

## F-211 [P1 确认导出路径边界缺失] 操作审计exportId直接进入文件路径，可越出导出目录写入及删除

- 执行链：export入口要求RDP_OP_AUDIT_EXPORT并从会话覆盖puid/requesterUid，但ExportOpAuditFO.exportId没有格式约束。服务对非空exportId原样采用，拼成exportDir下的exportId.resultset及exportId+转换器扩展名。ResultFileWriter以append=false打开，底层RandomAccessFile将已有文件setLength(0)；finally无论准备/转换是否成功均deleteIfExists两个计算路径，没有规范化后检查目录归属。
- 触发与影响：有导出权限的用户提交包含父目录段的exportId，若目标父目录存在且服务进程有相应权限，可越过export目录覆盖/删除同名且后缀匹配的文件。甚至准备阶段失败，finally仍可能删除已经存在的目标输出文件。文件扩展名由.resultset或已安装转换器决定，写入内容为平台生成的审计文件；不夸大成任意字节写入、任意扩展名删除、匿名攻击或已证实代码执行。
- 建议：客户端关联ID不能充当存储路径；由服务端独立分配不可碰撞的临时目录/文件，限定规范化路径和链接边界，清理仅作用于当前请求实际创建并拥有的文件。入口可另对关联ID限定格式与长度。
- 回归验收：父目录段、目录分隔符、绝对路径形式、长ID、正常ID、目标已存在、准备/转换异常；在隔离临时目录中验证目录外无创建/覆盖/删除，未成功创建的文件不被清理，正常导出权限与下载不退化。
- 依据：`RdpOpAuditController.java:121-128`；`ExportOpAuditFO.java:27-35`；`RdpOpAuditServiceImpl.java:589-629,766-773`；`ResultFileWriter.java:34-50`；组件包`FileResultSetOutputStream.java:38-55`。仅静态检查，未发送构造请求、创建或删除文件。

## F-212 [P1 条件性导出串扰] 相同exportId共用全局临时文件，跨请求覆盖、误删并可能串出其他租户审计

- 执行链：所有请求均写appDataHome/export目录，文件名只取客户端exportId和格式，不包含租户/requesterUid，也没有服务端唯一分配或互斥。prepareAuditResultFile非追加打开同一路径会截断，转换器再按该路径读取，下载同样按路径读取；任一请求结束都会删除共享路径。
- 最小竞争：A已准备完resultset、尚未打开转换读取，B使用同一exportId完成自身准备并先停在转换前；A随后读取的就是B写入的结果集。即使两次mapper查询分别正确使用各自puid，仍可能将B租户审计转换并返回给A。同租户重复请求也可导致文件损坏、下载失败或提前删除；具体结果取决于交错时序。普通页面生成时间+随机ID降低偶然碰撞，但API允许重用指定ID；跨租户定向场景需知道/复用对方ID并制造时序，不声称随机正常导出必然泄露。
- 边界：本项即使exportId仅含合法字母数字仍存在，不能只修F-211路径穿越就认为已修复；不是SQL查询缺少owner_uid。已有F-45底层close资源缺陷需联动处理，但共享路径问题不依赖句柄泄漏才能发生。
- 建议：物理文件按服务端请求实例隔离，客户端ID只用于关联进度；若支持幂等重试，应验证租户和请求内容并复用受控任务，而非并发重写同名文件。清理只删除本次实例拥有的文件。
- 回归验收：同租户/不同租户相同ID、相同/不同格式、重复重试、A转换时B写入、A下载时B清理，以及单请求失败；内容与所属租户、请求筛选严格一致，互不覆盖/删除。仅使用隔离的合成审计数据验证，不用真实敏感日志。
- 依据：`RdpOpAuditServiceImpl.java:600-628,640-645,741-747`；`ResultFileWriter.java:49`；组件包`FileResultSetOutputStream.java:47-54`；`JsonFileFormatConvert.java:79-96`；`OperationLog.vue:581-600`。静态并发路径确认，未执行竞争或下载日志。

## F-213 [P2 条件性导出完整性缺陷] 操作审计以动态OFFSET逐批读取，无导出快照时并发写入/清理导致重复或遗漏

- 执行链：prepareAuditResultFile每批1000条调用pageByCondition，再以已取行数累加offset。服务/导出方法没有贯穿读取的事务快照，也没有冻结上界或游标；mapper按operate_date DESC,id排序。导出期间新记录或保留任务删除会改变后续批次的行位置。
- 最小场景：清空时间范围导出超过1000条，首批返回后在排序前端插入一条新审计；下一批OFFSET1000会再次取到原首批尾记录，而新增记录未进入文件。相反，若前面已读取行在下一批前被清理，offset跳过相应数量的尚未读取行。默认页面带时间上界会排除部分新事件，但允许清空时间范围，且时间过滤不等于跨批次一致快照，不能作为通用防护。
- 影响：返回DONE只说明文件流程完成，不能证明导出集合完整且无重复；用于审计留档时同一次导出可能混合不同时间的数据集合。记录数量限制只能限制行数，不能消除重复遗漏。
- 建议：先明确导出时点契约，再采用一致性快照/冻结事件集合或带稳定边界的游标读取；同时协调保留清理，不能仅加id排序或只将offset改游标就承诺已删除事件仍能完整导出。
- 回归验收：多于两批合成日志、相同operate_date、导出中插入/清理、固定及清空时间范围、指定maxRows；按约定快照逐条核对唯一ID与数量，不仅验证文件存在或DONE。
- 依据：`RdpOpAuditServiceImpl.java:69-71,589-629,632-669`；`DmMonOpAuditMapper.xml:226-237,253-260`；`OperationLog.vue:589-594,636-643`。仅桌面审查，未插入、清理或导出审计。

## F-214 [P1 确认认证凭据回显] LDAP/AD等认证秘密未标记为secret，普通已登录角色可经配置API读取

- 执行链：RootUserConfig的ldapPassword/adPassword没有isSecret=true，注解默认false；dingLoginConfigSk、feishuLoginAppSecret、wechatLoginSecret、oidcLoginClientSecret也有相同定义遗漏。UserConfigService按此标记决定加密与VO转换，RdpConvertUtils对非secret直接设置configValue。getCurrUserConfigs/getUserSpecifiedConfs均使用RefAnyOnes，JwtManager在角色存在时直接通过，不要求RDP_PRI_USER_KV_CONF_R，并按会话puid读取主账号配置。
- 最小场景：主账号已配置LDAP绑定账号密码、字段未列入配置黑名单；其普通子账号有合法角色和登录会话，即使没有配置读权限，也可经上述API获得ldapPassword的实际配置值。该值并非密码占位符：ConfigHelper直接赋给BaseConfig，LDAP插件再放入Context.SECURITY_CREDENTIALS用于绑定。AD路径同样读取adPassword。
- 边界：仍有登录/角色及puid租户范围，不是匿名或任意租户读取。部署可以通过userConfigBlacklist屏蔽对应字段，默认定义为空，不能当成默认保护；真正已标记secret且未开启secretEcho的字段当前转换不会回显，腾讯云SecretId的显式secretEcho设计不与密码泄露混同。上述结论不需要读取实际配置内容，本轮没有访问凭据。
- 建议：将真实认证秘密纳入统一秘密字段策略，管理读取也仅回传已配置状态；将通用公开运行参数与管理员配置接口分离，按字段及权限落实读取边界。新增迁移处理已存明文，插件读取需同步解密契约，不能只改isSecret导致插件拿密文登录；历史日志/审计是否落明文须进一步检查并按证据治理。
- 回归验收：无配置读权限子账号、有读权限管理员、写权限管理员、跨租户、黑名单开启/关闭；两个读取接口均不返回真实密码/Secret，保存留空/替换/清除语义明确，新增和迁移配置均可被插件正确使用。使用测试哨兵值核对数据库存储、响应及日志，不使用真实凭据。
- 依据：`RootUserConfig.java:74-75,103-104,122-150`；`UserConfigDef.isSecret`；`UserConfigServiceImpl.queryUserConfigVosWithNewEntries/queryWithNewEntriesAndSpecifiedConfs/updateConfig/insertConfig`；`RdpConvertUtils.java:344-359`；`RdpUserConfigController.java:67-88`；`JwtManager.java:133-139`；`ConsoleConfig.java:82-83`；LDAP插件`ConfigHelper.java:101-117`、`LoginProviderSpiForLdap.java:118-130`。只读源码审查，未调用配置API。

## F-215 [P1 条件性认证中断] 配置事务内先停后启登录Provider，启动失败回滚数据却不恢复旧服务

- 执行链：upsertConfigValue在@Transactional(rollbackFor=Throwable)内先写配置，再同步遍历notifyServices。LoginStarter对已启用的相关Provider执行stop→start；LDAP.stop直接移除configMap/contextMap，start重新读取当前事务内配置并调用checkLdapConfig，校验失败抛出ThirdPartyApiException。异常向上传播使数据库配置回滚，但没有恢复原Provider状态的补偿。
- 最小场景：已正常启用LDAP且插件已启动，root配置管理员经保存API将ldapHost改为空，accountAuthType仍含LDAP。该key不在数值白名单，进入重启分支；stop移除旧运行态后start因host为空失败，保存报错、数据库恢复旧host，但后续loginCtx发现configMap缺少owner而报服务已关闭。其他登录方式/已有会话未必失效，不能说整个平台必然锁死；重新保存合法配置或重启可能恢复，但不能依赖用户手工发现并恢复。
- 2026-10-24 飞书登录补充：同一 LoginStarter.restartModifiedProviders→restartProvider 的 stop→start 顺序适用于飞书。FeishuLoginProviderSpi.stop 先从 clientMap 移除并关闭旧客户端，start 再从配置读取 feishuLoginApiTimeoutSec 并直接 Integer.parseInt。RootUserConfig 给该键默认值 5，但 getSpecifiedConfigs/fetchSettings 只返回已存配置，Provider 不读取注解默认值；配置写入仅 trim，该键未列入数值范围校验。因而已启用且正常运行时，管理员通过配置 API 写入非数字超时值，会在旧实例关闭后使 start 抛 NumberFormatException；配置事务回滚，运行态却没有自动恢复。属于本项同一事务/副作用根因的另一可达 Provider，不另编号。若前端表单阻止非法输入，直接 API 调用仍可触发；不据此推断所有默认安装都缺少该配置行。
- 飞书补充依据：LoginStarter.java:97-155；FeishuLoginProviderSpi.java:71-128；RootUserConfig.java:131-132；ConfigServiceImpl.java:54-74；UserConfigServiceImpl.java:148-193,265-284；WhiteListServiceForBasic.java:45-75,285-295；frontend/src/views/system/sso/constant.js:88。仅静态路径确认，未调用配置 API 或外部登录。
- 边界：这是合法管理入口的失败恢复缺陷，前端必填校验不能替代API与插件事务边界。无需假设notifyServices的未声明顺序：仅LoginStarter内部的先停后校验就能造成此问题。其他Provider是否同样受影响还需按各实现逐项确认。
- 建议：副作用前完成新配置预检，构建可用的新Provider后原子切换并释放旧实例；数据库提交、运行态生效、失败补偿和重试应有明确状态。仅把通知移到提交后仍不能自动解决启动失败，需要保留旧可用实例或可靠恢复方案。
- 回归验收：正常LDAP更新、必填字段非法、Provider启动异常、数据库提交失败及重复保存；飞书已启用时从合法超时值改为非数字/空值、缺失配置行、正常数字变更分别验证。失败时旧配置与旧登录能力保持一致，不能出现数据库仍启用而Provider已被移除。并发更新、多登录方式及服务重启分别核对，禁止用生产身份源做故障注入。
- 依据：`UserConfigServiceImpl.java:148-169`；`LoginStarter.java:77-115,139-155`；LDAP插件`LoginProviderSpiForLdap.java:68-98,113-119`、`ConfigHelper.java:160-180`；`ConfigServiceImpl.java:54-60`经`getSpecifiedConfigs`读取同事务配置；`WhiteListServiceForBasic.java:285-295`及范围定义。仅静态事务与插件状态检查，未修改认证配置或尝试登录。

## F-216 [P1 确认配置审计秘密泄露] 配置名/新旧值结构绕过键名脱敏，认证秘密进入应用日志与审计详情

- 执行链：UserConfigService.updateConfig对非secret字段把旧值/新值放入UpsertUserConfigLO，insertConfig放入新值；对象结构为configName、oldConfigValue、configValue、needCreate。Controller保存成功后把整个列表直接交给logAndAddOperationAudit，后者先完整JSON写应用日志，再截断并存log_info，没有统一写入脱敏。F-214中的ldapPassword等字段未标secret，因而真实值进入该链。
- 读取缺口：queryAuditDetail调用sanitizeLogInfoJson，但sanitizeNode仅检查JSON键名；configName本身不是敏感键，字符串值ldapPassword不会参与分类，oldConfigValue/configValue也不匹配敏感片段。随后标签翻译保留值，前端getLogDetail直接展示。即使未来修复F-214阻止新写入，已存此结构的历史审计仍不能被当前读侧脱敏保护。
- 最小场景：管理员成功更新已配置的LDAP绑定密码（或在未启用Provider时保存该配置），新旧值被记录；同租户具备RDP_OP_AUDIT_READ的审计查看者可读取详情中的值，服务端应用日志也包含原文。详情仍校验owner_uid，不是跨租户或匿名读取；已正确标secret的配置不会由当前LO写入值，不能说所有Secret均沿此路径泄露。操作审计导出不含log_info，本项不扩展为导出详情泄露。
- 建议：写审计前按配置语义构造安全对象，只记录秘密字段是否修改/清除而不保存原值；读侧识别configName对应的新旧值结构并覆盖历史记录。保持业务对象与审计副本分离，应用日志必须使用同一安全副本。历史存储与日志治理需可信范围和授权，不能仅修UI或新增字段标记就认为旧记录安全。
- 回归验收：配置新增/替换/清除、secret标记与遗留漏标、列表/嵌套结构；测试哨兵值不得出现在应用日志、log_info和详情响应，新旧非敏感值仍可追溯。原有AuditDetailQueryTest只覆盖敏感JSON键与嵌套Map/List，未覆盖configName作为值的表示方式；需补这一契约的验证。
- 依据：`UserConfigServiceImpl.java:194-208,224-234`；`UpsertUserConfigLO.java:27-33`；`RdpUserConfigController.java:101-104`；`RdpOpAuditServiceImpl.java:299-318,360-375,398-414`；`AuditSanitizeUtils.java:62-83,153-169`；`OperationLog.vue:497-504,700-715`；`AuditDetailQueryTest.java:89-114,163-177`。只读检查，未读取真实日志或配置值。

## F-217 [P1 条件性历史秘密回显] 审计JSON解析失败时原文返回，截断的历史凭据绕过详情脱敏

- 执行链：logOperation对超过65535字符的JSON直接截前65530字符再加省略号，可能形成不完整JSON。sanitizeLogInfoJson解析或再序列化异常时直接返回输入；translateDetailLabels解析失败也原样返回；前端getLogDetail解析失败显示原文，并提供复制原文按钮。
- 最小条件：保留的历史/未净化审计体在截断点前已有明文凭据，且尾部截断使JSON不可解析；即使凭据键为当前isSensitiveKey可识别的password，也不会进行遍历屏蔽，有租户审计读权限者可取得原值。项目测试明确模拟历史数据源配置含明文以及截断文本，但分别测试，未覆盖两者组合。未检查生产历史数据，不声称部署中必然存在该类记录。
- 边界：已在写入前充分净化的记录即使截断也不会凭空产生原始秘密；本项是读侧历史兜底的fail-open，与F-216完整JSON中的语义结构漏判独立。当前租户隔离有效，不能描述成任意日志文件读取。
- 建议：对无法可靠解析/净化的历史内容返回明确的不可安全展示状态和安全元信息，不向普通详情接口回传原文；写入前完成结构化脱敏并采用保持格式有效的截断策略。不得仅对不完整文本做宽松正则替换后便保证秘密已全部去除。
- 回归验收：完整敏感JSON、敏感字段在截断点前/跨截断点、无敏感字段的损坏JSON、嵌套/转义/超长字符串；响应和页面复制均不得回传不能证明安全的原文，同时保留事件ID、归属及明确的内容不可展示原因。现有AuditDetailQueryTest.detail_unparsableBody_passesThroughUnchanged恰好固化原文透传行为，不代表安全验收。
- 依据：`RdpOpAuditServiceImpl.java:307-312,371-375,381-395`；`AuditSanitizeUtils.java:133-150`；`OperationLog.vue:113-131,497-504`；`AuditDetailQueryTest.java:89-114,142-151,181-184`。静态条件风险确认，未访问真实历史审计、执行测试或修改净化实现。

## F-218 [已合并至 F-71，不计独立缺陷] LDAP/AD固定使用明文simple bind，缺少LDAPS/StartTLS路径

- 去重说明：本项与F-71为同一根因，下面保留复核证据与验收补充以维持已有引用；修复、优先级和缺陷计数均以F-71为准。

- 执行链：LDAP.loginCtx固定拼接ldap://host:port，AD的默认host和NetBIOS路由也固定使用ldap://；环境设置SECURITY_AUTHENTICATION=simple和服务绑定凭据，没有SSL协议或StartTLS协商。BaseLoginProviderSpi先用该环境查询目录，再复制环境并替换为用户DN和用户提交密码进行simple bind。
- 影响：直接连接远端目录且网络没有外部加密通道时，服务绑定密码与用户登录密码都经未加密LDAP链路传输。前端到Console的SM2处理不保护Console到目录服务器这一跳。目录端若要求加密simple bind则认证失败；仅把端口改成636不会将硬编码ldap://变为LDAPS。
- 边界：若部署使用可信本地TLS代理或网络隧道，外部通道可降低链路风险，不能声称任何部署都已被窃听；本项确认的是插件没有提供直接安全连接能力，不是已观察到实际凭据泄露。LDAP过滤器已对特殊字符转义，不能把传输问题混同为过滤器注入。
- 建议：明确支持LDAPS或强制成功的StartTLS，验证服务器证书和主机名，禁止TLS失败后降级simple bind；配置信任链及连接模式应与绑定账号/用户认证使用同一安全策略，连接和读取超时分别设置。
- 回归验收：LDAP/AD正常TLS、证书过期/不受信/主机名不匹配、StartTLS拒绝、仅允许安全绑定的目录、NetBIOS路由及显式不安全模式策略；失败时不发送未加密绑定密码，不自动降级。仅可在隔离目录服务用测试凭据验证。
- 依据：`LoginProviderSpiForLdap.java:118-130`；`LoginProviderSpiForAd.java:114-150`；`BaseLoginProviderSpi.java:134-150,161-173`；`LoginServiceImpl.java:212-223`。仅静态协议检查，未连接目录、抓包或读取凭据。

## F-219 [已合并至 F-70，不计独立缺陷] LDAP/AD未拒绝空密码，连接建立成功可能被误判为用户认证成功

- 去重说明：本项与F-70为同一根因，下面保留复核证据与验收补充以维持已有引用；修复、优先级和缺陷计数均以F-70为准。

- 执行链：LoginFO.password没有非空约束；LoginService.login只统一校验账号，local分支有密码检查，但provider分支将Sm2Utils.decrypt结果直接传入插件。Sm2Utils对空白密文返回空字符串。BaseLoginProviderSpi在服务账号查到用户后，将空字符串设为该用户DN的SECURITY_CREDENTIALS，仅以new InitialDirContext未抛异常判断认证成功，没有拒绝空密码或核实绑定后的认证身份。
- 条件场景：LDAP目录允许空密码的未认证绑定，或JNDI以空凭据建立可用匿名上下文；查询用户本身由另一个有凭据的服务账号完成，因此用户资料仍然存在。随后空密码上下文构造不报错，插件返回该用户的成功LoginResponse。已绑定的平台账号继续通过checkAccountStatus/loginDone；未启用MFA时可形成登录成功，启用MFA时仍需第二因素，不能描述成同时绕过MFA。
- 边界：拒绝空密码绑定的目录会返回认证失败；AD也走同一未校验代码，但不据此声称常规AD配置必然接受匿名登录。null密码可能先因Hashtable不允许null而失败，与明确空字符串场景区分。不存在目录用户、平台禁用/锁定和MFA的现有守卫仍有效。
- 建议：在LDAP/AD密码认证真实服务端边界、解密后拒绝空密码，且不把“建立连接”泛化为任意机制下的身份已验证。不要给OAuth等不使用密码的Provider统一加必填，而应依据认证方式约束；不得通过trim改变合法非空密码内容。
- 回归验收：空字符串、加密空文本、null、仅空白输入的明确策略、错误及正确密码，目录分别允许/拒绝未认证绑定；空密码应在目录查询/绑定前明确拒绝。已绑定账号、首次注册、禁用/锁定和MFA分别验证，匿名上下文不得转换为目标用户身份。
- 依据：`LoginFO.java`的password字段；`Sm2Utils.decrypt`空值分支；`DmHomeController.java:120-124`；`LoginServiceImpl.java:91-104,154-157,212-235,273-307`；`BaseLoginProviderSpi.java:78-95,134-141`。静态条件风险确认，未发送空密码请求或进行认证绕过测试。

## F-220 [P1 条件性身份继承风险] LDAP按可复用登录名绑定，同名新目录用户可继承旧平台账号权限

- 执行链：LDAP.mapUser仅设置account/bindAccount等字段，不设置UserData.externalUID；读取objectSid的结果被写入userName后又覆盖，并未作为身份标识保存。RdpConvertUtils把externalUID映射为unionId；为空时queryProviderBindUser退回queryByBindInfo，只按bind_account+bind_type查询。命中已有平台用户后仅更新accessToken，后续按该旧用户的状态、角色与MFA登录，没有核实当前目录对象与原绑定对象是否同一身份。
- 最小场景：LDAP对象A曾以登录属性值alice绑定平台用户U，U保留历史角色/资源授权；目录删除A后，新对象B复用alice且可使用自己的正确密码登录，平台U尚未禁用/解绑。插件认证B成功，但按alice找到U并作为U登录；LDAP当前映射默认角色即使更低，也不会替换已命中的U。这里不需要空密码、SQL注入或修改平台数据库。目录改名还可能导致原对象匹配不到旧绑定，需要重新注册，属于同一不稳定身份键问题。
- 边界：需要登录名被复用、旧平台绑定保留有效且目录认证成功；旧U禁用/锁定或需MFA时后续守卫仍会阻断或增加验证，不能宣称绕过这些机制。AD插件明确设置objectGUID为externalUID，不能把LDAP缺陷直接推广到AD。当前LDAP认证仅面向配置的root身份源，不据此推断任意租户互串。
- 建议：以身份源标识和目录不可变对象ID建立绑定，例如经确认支持的entryUUID等；登录名仅作可变展示/寻址字段。同名新对象不能自动获得旧绑定，历史无稳定ID的记录需要可信核验迁移或显式重新绑定，不能首次遇到同名即静默认领。支持目录改名时保留原稳定对象的授权，删除重建则视为新身份。
- 回归验收：同一对象改名、删除重建同名、切换目录源但同名、旧绑定禁用/锁定/MFA、旧绑定有高权限但当前默认角色较低，以及AD objectGUID正常绑定对照；旧对象授权不得因名字相同交给新对象，正常未变身份保持可登录。
- 依据：`LoginProviderSpiForLdap.java:165-205`；`LoginProviderSpiForAd.java:235-250`；`RdpConvertUtils.java:563-580`；`LoginServiceImpl.java:234-275,410-417`；`DmAuthUserMapper.xml:314-334`；`RdpUserServiceImpl.java:711-727`。仅桌面检查，未创建/删除目录账号、变更权限或尝试登录。

## F-221 [P1 条件性登录状态绕过] MFA挑战未绑定认证版本，账号锁定或AK轮换后仍可用旧挑战签发新会话

- 执行链：第一因素成功后createChallenge仅保存uid/actionType/loginType/tokenHash/retryCount/expireTime，不保存凭据或认证版本；挑战有效期120秒。loginMfaValid核验有效挑战、次数及当前MFA码后消费挑战，重新读取用户并直接genJwtToken，没有调用checkAccountStatus或比较第一因素通过时的身份版本。validMFA仅检查用户存在、useMfa与ACTIVE密钥，不检查loginLocked。
- 锁定场景：已获得未到期挑战、尚未完成MFA时，管理员通过updateSubAccount将账号loginLocked=true。提交正确MFA码仍会签发新JWT；JwtManager逐请求检查disable及accessKey，但不检查loginLocked，因此该会话可继续按原权限访问。正常新发起的密码登录则会被checkAccountStatus拒绝，形成两阶段登录不一致。并非无密码或无MFA登录，前提是已有第一因素成功挑战及有效第二因素。
- 轮换场景：主账号有未完成挑战时，通过合法resetUserAkSk轮换AK/SK，旧JWT会因AK不匹配被拒绝；挑战没有同步撤销，完成后genJwtToken读取并写入最新accessKey，从而将轮换前的第一因素证明转换成轮换后的新会话。改密对已签发JWT失效的独立问题见F-11，本项聚焦尚未完成认证的挑战与新令牌签发。
- 边界：禁用账号虽然仍可能得到成功登录响应/令牌，但JwtManager后续会拒绝，不能声称禁用用户可正常访问；删除账号或MFA密钥失效也有额外检查。challenge自身有到期、原子计数及删除消费保护，不是无限有效或可重复消费，同一挑战的CAS不能替代身份版本检查。
- 建议：完成MFA前重新验证完整登录资格，并把挑战与第一因素认证版本绑定；锁定/凭据轮换等撤销操作应使旧挑战失效，校验与消费/签发需防止并发窗口。不要仅在前端隐藏MFA界面，或用当前AK签新JWT而忽略旧认证上下文。
- 回归验收：取得挑战后管理员锁定、禁用、删除、改密、轮换AK及重置/关闭MFA；在120秒内外分别提交正确/错误码，撤销后的旧挑战不可签发可用新会话。覆盖撤销与consume/签发交错、两次并发消费、正常挑战和锁定期结束后重新认证，分别核对登录响应、审计及后续受保护接口。
- 依据：`LoginServiceImpl.java:127-150,281-307,314-344`；`LoginMFAServiceImpl.java:122-138`；`MfaChallengeServiceImpl.java:90-139`；`DmAuthMfaChallengeDO`及`DmAuthMfaChallengeMapper.xml`；`RdpUserService.MFA_TOKEN_EXPIRE_SEC`；`RdpUserServiceImpl.java:491-496,874-884`；`RdpUserController.java:522-534`；`JwtServiceImpl.java:158-177`；`JwtManager.java:225-244`。仅静态调用链和状态交错分析，未生成令牌、轮换凭据、锁定用户或调用登录接口。

## F-222 [P1 条件性MFA绑定竞争] 验证密钥与激活更新未原子绑定，并发生成可激活未验证的新密钥

- 执行链：initMFA对现有非ACTIVE记录无锁读取，生成新密钥并按id覆盖；confirmFMA同样普通查询，解密快照中的mfaKey验证验证码，随后updateStatusById只按id改ACTIVE，再将用户use_mfa=true。事务不含行锁、版本比较或被验证密钥条件；确认FO也只有验证码，没有绑定本次设置的标识。
- 最小交错：已有INACTIVE密钥A，确认请求C读取A并验证A的正确验证码；另一初始化请求G在C更新前将同一行改为INACTIVE密钥B并提交；C的无条件状态更新随后激活B并返回成功。用户用A二维码确认却被绑定到B，A后续验证码失败，B没有通过本次确认的持有证明。两标签页/重复生成请求即可构成，无需匿名访问或已泄露账号。
- 重置分支：confirmFMA(reset=true)读取待重置A后，另一次resetMFA可以写入待重置B；旧确认仍把快照A覆盖为生效密钥并清空reset字段，丢弃较新的B。与初始化激活未验证B的结果不同，但均为确认未绑定设置版本。关闭/失效与确认交错还需纳入同一状态一致性验收。
- 边界：当前入口按登录UID操作本人设置，不是任意用户MFA重置；本项关注正常并发下持有证明与最终密钥不一致。初次记录尚不存在时的并发insert唯一性另行核对，不借此假设已有记录竞争需要重复行。数据库gmt_modified有ON UPDATE，不能据mapper未显式赋值误报设置立即过期。
- 建议：设置生成、确认、重置、关闭共享明确的设置版本/状态原子转换，确认只能激活其实际验证过的密钥；更新行数必须验证，旧确认返回已失效而非成功。可通过一致的行锁或带版本/预期密钥的CAS实现，不能仅靠页面loading防跨标签/多实例竞争。
- 回归验收：在确认读取后、验证码通过后、最终写入前分别交错重新生成/重置/关闭/失效；最终ACTIVE密钥必须对应本次有效确认，旧请求不能覆盖新设置，失败时use_mfa与密钥状态一致。覆盖双标签、重复确认、超时后重发和正常初始化/重置。仅可用合成密钥与隔离测试账号。
- 依据：`LoginMFAServiceImpl.java:59-86,96-113,142-181`；`DmAuthMFAMapper.xml:32-79`及mapper的void更新返回值；`ConfirmInitMfaSettingsFO`；`DmUserMfaController.initMfaSetting/confirmInitMfaSetting/resetMfaSetting/confirmResetMfaSetting`；`UserCenter.vue:432-456,485-504`；`V202605070027__mfa.java`时间列定义。静态事务交错确认，未生成真实MFA密钥、执行并发请求或修改业务代码。

## F-223 [P2 条件性MFA初始化阻断] 首次并发初始化可插入同用户多条配置，后续单行查询及用户列表失败

- 执行链：initMFA普通查询用户和MFA行，未开启MFA且查询为空时直接insert新行；没有用户行锁或按用户的原子占位。原始建表uid/user_id均为普通KEY，主键只有自增id；后续重命名和账号类型迁移没有增加用户唯一约束。两个首次请求都查到空后可分别提交不同密钥的INACTIVE记录，事务本身不保证不存在记录的唯一性。
- 影响：DmAuthMFAMapper.queryByUid返回单个DmAuthMFADO，XML按uid查询无LIMIT；同uid两行会触发MyBatis单结果数量异常，不是自动择一。确认、重新初始化、关闭等先查询该行的流程因此失败；queryLoginUser也无条件查询MFA，管理员列表所用的listSubAccounts(String, ListSubAccountsFO)逐个fillMfaInfo，同一坏用户可使包含该用户的返回列表失败。首次初始化尚未启用use_mfa，不能据此说密码认证本身必然失败，但登录后用户信息加载和MFA设置会受影响。
- 边界：只影响产生重复配置的账号及读取其信息的流程，不是任意用户身份互串；与F-222已存在单行的密钥版本竞争是不同根因，单独修确认CAS不会补上数据库唯一性。用户现有生产库是否人工添加额外约束未读取，本结论以仓库迁移定义为准。
- 建议：数据库建立明确的一用户一配置约束，初始化同时按用户串行化或采用可解释的唯一键冲突处理，返回一致的设置实例；新增迁移前处理存量重复时不得随机保留某个未知密钥，应采用明确的重新绑定恢复策略。不能用LIMIT1掩盖重复行并让不同流程选择不同密钥。
- 回归验收：首次两请求/多实例同时生成、事务失败重试、重复点击与已有单行重新生成；最终只有一条用户配置，确认和关闭可继续，queryLoginUser及管理员列表不因重复行失败。针对历史重复数据验证安全修复及用户恢复流程；不改历史migration。
- 依据：`LoginMFAServiceImpl.java:59-86,143-151,186-209,248-250`；`V202605070027__mfa.java:29-41`；`V202605270001__dm_auth_tables.java`；`V202606080001__dm_auth_mfa_account_type.java`；`DmAuthMFAMapper.java:29`、`DmAuthMFAMapper.xml:32-39`；`RdpUserController.java:118-151`；`RdpUserServiceImpl.java:615-631`。仅静态并发/约束审查，未生成密钥、插入记录或运行测试。

## F-224 [P2 确认MFA失效语义缺陷] 失效未撤销旧设置，通用修改时间刷新可让过期待重置密钥重新被确认

- 执行链：invalidateMFAIfAccountChanged仅把ACTIVE改INVALID，不清除mfaKey/resetMfaKey；initMFA对已有行仅更新mfaKey/status/accountType，也不清除旧reset字段。confirmFMA不校验当前状态：非reset分支只要求mfaKey存在，reset分支只要求resetMfaKey存在，两者均用整行gmt_modified作为10分钟设置期限依据。该字段由数据库ON UPDATE自动刷新，资料变更失效或新初始化都能刷新旧待重置设置的有效期判断。
- 顺序场景一：原MFA因关联邮箱/手机/账号修改被置INVALID；用户在失效后10分钟内直接提交旧密钥的当前验证码到confirmInitMfaSetting，不重新生成设置，也能将旧密钥改回ACTIVE。正常页面要求重新启用并生成新设置，但服务端没有这一前置状态要求。
- 顺序场景二：此前生成待重置密钥R后未确认，超过10分钟本应拒绝；随后关联字段变更触发INVALID并刷新gmt_modified。持有R的用户通过自己的有效会话调用confirmResetMfaSetting，提交R的当前TOTP，旧R仍可成为生效密钥。即使之后已init生成新设置N，旧reset字段仍在且时间再次刷新，也可用R替换N。此处是旧设置/密钥复活，不是过期TOTP数字仍有效；验证码仍须通过当前时间窗校验。
- 边界：全流程需要当前用户有效会话及对应旧密钥生成的正确验证码，不是匿名操作或任意账号绑定；不依赖F-222并发窗口或F-223重复记录。正常成功确认reset会清空reset字段，故限定未确认而保留的旧reset。单纯同一有效密钥重复确认不单独计问题，本项关注明确失效/过期设置被重新激活。
- 建议：把设置创建时间/到期时间与普通记录更新时间分离；确认绑定到明确设置实例、预期状态和用途。失效、重新初始化、关闭等操作应撤销不再有效的待重置设置；INVALID不能直接通过初始化确认变ACTIVE，除非存在明确且单独授权的旧密钥恢复流程。
- 回归验收：待重置设置过期后资料变更、INVALID后直接旧码确认、新初始化后提交旧reset码、正常生成/确认及取消后重新开始；旧设置不得因无关更新时间变化恢复有效，已明确失效密钥不能跳过重新绑定。校验错误码、状态、最终生效密钥和页面恢复提示一致。
- 依据：`LoginMFAServiceImpl.java:59-86,96-113,143-181,226-245,258-270`；`DmAuthMFAMapper.xml:41-79`；`V202605070027__mfa.java:29-38`；`DmUserMfaController.java:58-78`；`RdpUserServiceImpl.java:303-311,340-348,839-841`；`frontend/src/locales/zh.json:3525-3532`及`UserCenter.vue:432-456,485-504`。仅静态顺序推演，未修改账号资料、生成密钥或调用确认接口。

## F-225 [P1 条件性认证保护降级] 管理员修改子账号未统一事务，资料更新失败仍保留已提交的MFA失效

- 执行链：RdpUserManagerController.updateSubAccount调用的RdpUserServiceImpl.updateSubAccount没有方法/类级事务；先调用独立Bean上的invalidateMFAIfAccountChanged，其@Transactional(REQUIRED)在无外层事务时自行提交INVALID，再执行userMapper.updateById保存用户资料。后一个更新抛错或进程在两步之间退出，不会回滚已经提交的MFA状态。
- 最小场景：已启用且ACTIVE的MFA关联邮箱，管理员合法修改该子账号邮箱并确认MFA失效；失效写入成功后，保存用户资料遇到连接/SQL失败。邮箱仍为旧值、接口报错，但MFA已INVALID。后续loginDone遇到isInvalidMFA=true会签普通JWT并标mfaInvalid，原本需要第二因素的登录进入失效恢复分支；不只是一个展示状态与资料不同步的问题。原密码验证、账号禁用/锁定仍生效，不描述成无凭据登录。
- 边界：正常成功修改并确认失效是当前产品流程，本项针对失败操作仍改变认证保护。updateUserPhone/updateUserEmail有外层REQUIRED事务，可与失效调用共同回滚，不将此缺陷泛化到所有资料修改入口。管理员入口已有checkOperateUserAuth，未将本项报告为越权修改他人账号。
- 建议：将目标用户资料更新与相关MFA状态变更纳入同一业务事务及一致性边界；失败必须同时恢复旧资料与旧MFA状态，成功才产生相应变更审计。并发修改还需避免覆盖其他请求的认证状态，不能仅补异常提示而保留已提交的INVALID。
- 回归验收：MFA失效更新后注入用户UPDATE失败、提交失败和进程中断，验证两表均为原状态或均为已提交新状态；失败后用原账号登录仍要求原MFA。另验无关联字段变化、用户未启用MFA、未确认失效、正常成功，以及本人修改联系方式的事务回滚不退化。
- 依据：`RdpUserManagerController.java:164-182`；`RdpUserServiceImpl.java:776-777,839-884`及类声明；`LoginMFAServiceImpl.java:224-245`；`LoginServiceImpl.java:298-307`；对照`RdpUserServiceImpl.java:282-311,322-348`。仅静态事务与故障窗口检查，未修改用户、触发数据库失败或尝试登录。

## F-226 [P2 确认邮箱唯一性契约不一致] 子账号邮箱保存只查主账号，重复邮箱使登录选择错误身份

- 执行链：个人updateUserEmail和updateUserEmailWithPwd在邮箱变化时均只调用queryPrimaryByEmail，SQL只匹配PRIMARY_ACCOUNT；不检查其他子账号。实际保存按uid更新email。表结构email+parent_id为普通索引，没有唯一性保护。与之相对，个人checkProfileDuplicate和管理员checkSubAccountUniqueOnSave会检查同租户子账号邮箱，预检与实际保存契约不同。
- 最小场景：同租户本地账号A/B有不同密码，A通过自己的保存接口将邮箱改为B现用邮箱（该邮箱未被主账号占用），保存可成功。邮箱登录时AuthDal先查account、再查email、最后查phone；email查询没有租户/账号消歧条件并LIMIT1，仅返回A/B之一，再对该用户验密。未被选中的另一人用自己正确密码也会失败，失败次数被计入被选中账号，重复尝试还可能锁定错误账号。未声称仅知道邮箱就能绕过密码或MFA。
- 页面边界：UserCenter保存前确实调用checkProfileDuplicate，正常串行页面修改可拦已有同租户重复；本项限定直接保存API，及独立预检后数据发生变化的窗口，不能把前端预检当作最终写入保护，也不能说常规页面任何修改都无查重。WithPwd入口虽未定位到当前页面调用，服务端仍映射且存在相同缺陷；主要证据不依赖该旧入口。
- 建议：所有最终保存路径统一身份字段唯一性规则，并以约束/并发控制保证落库；还须明确邮箱登录的范围，因为登录查询是全局选择，而部分创建/预检仅要求租户内唯一。遇到歧义应要求使用唯一账号或明确租户，不能LIMIT1猜测用户。实际找回密码按账号及验证流程另行核对，不据此宣称邮件找回可接管账号。
- 回归验收：个人API与页面、管理员修改、直接/带密码保存、同租户重复、跨租户同邮箱规则、两请求查重后并发保存、INTERNAL与allow_local账号；最终身份寻址不得歧义，合法邮箱登录验密/失败计数必须归正确账号，错误邮箱更新不得改变数据或MFA状态。
- 依据：`RdpUserServiceImpl.java:324-348,448-468,657-687`；`RdpUserController.java:365-390,411-434,481-501`；`AuthDalImpl.java:87-102`；`DmAuthUserMapper.xml:132-141,167-176,700-713`；`LoginServiceImpl.java:111-123,177-179,347-360`；`V202605070001__init_sql.java:74-80`及`V202606050001__dm_auth_user_account.java`；`UserCenter.vue:536-556,584-601`。仅静态契约检查，未修改邮箱、尝试登录、锁定用户或调用API。

## F-227 [P2 确认重置目标契约错位] 主账号邮箱重置在入口按手机号鉴权，服务却按邮箱选择实际更新对象

- 执行链：RdpUserManagerController.resetPasswd对PRIMARY_ACCOUNT始终调用queryPrimaryByPhone(fo.phone)，对该用户执行checkOperateUserAuth；随后把原FO传给resetPassword。服务在EMAIL_VERIFY_CODE分支重新按fo.email查主账号并updatePasswdById，不要求等于入口鉴权的uid。ResetPasswdFO允许email模式不填phone，phone的Pattern对null不拒绝。
- 确认影响：有权限调用该管理员API时，提交PRIMARY_ACCOUNT+EMAIL_VERIFY_CODE+有效邮箱和新密码但不填手机号，会先因queryPrimaryByPhone(null)查不到账号而返回不存在，服务中明确定义的邮箱分支无法按其自身输入契约使用。若同时填写phone/email，它们也没有绑定为同一已授权对象；存在多个主账号数据时有鉴权对象与更新对象不同的条件性安全风险，但本轮未证明当前产品可正常创建多个主账号，故不将其标成已证实的跨租户接管。
- 边界：该入口要求有效会话及RDP_USER_MANAGE，不是公开的忘记密码接口；verifyType的名字不能证明实际发送/校验验证码，此FO也没有验证码字段。当前前端未定位到resetPasswd调用，不宣称普通用户找回页面必然失败；这是仍被注册的后端管理接口契约缺陷。子账号分支两层均按account查询，与本项主账号手机号/邮箱分歧区分。
- 建议：只解析一次目标身份，完成归属及权限检查后以可信uid/id传入更新服务；拒绝互相矛盾的目标字段。若该入口已废弃，应明确移除路由及协议，不保留语义不一致的管理入口。若保留邮箱选择，前置查找和校验必须与实际更新完全一致。
- 回归验收：邮箱模式不填phone、手机号模式、phone/email指向相同或不同对象、缺失对应字段、无管理权限及不属于可管理范围；只允许更新同一个已鉴权目标。多主账号场景若部署支持须额外验证跨租户输入零写入。密码复杂度、禁用检查和既有会话撤销另按真实契约回归。
- 依据：`RdpUserManagerController.java:87-125,282-294`；`RdpUserServiceImpl.java:503-533`；`ResetPasswdFO`；`DmAuthUserMapper.xml:109-118,132-141,630-637`；`DmAuthServiceForBizImpl.java:223-260`。仅静态接口/授权对象核对，未重置密码、调用API或读取账号实际联系方式。

## F-228 [P2 确认密码有效期未刷新] 编辑子账号保存新密码仍保留旧修改日期，新密码可能立即过期

- 执行链：子账号编辑页面buildUpdateAccountPayload在密码不等于占位符时提交加密新密码，Controller解密后调用updateSubAccount。服务验证密码策略后仅setPassword，再以BaseMapper.updateById保存旧用户实体，没有更新lastDateUpdatePwd。该日期列没有ON UPDATE属性，实体也无自动填充标记。登录checkByPassword按该字段+accountPwdExpireDays检查过期，且先于实际密码匹配。
- 最小场景：启用正数密码有效期、某本地子账号lastDateUpdatePwd已经超过期限；管理员通过当前子账号编辑页面设置合法新密码并收到成功，用户仍因旧日期被拒绝登录。若旧日期尚未到期，新密码也只剩旧期限，不从本次修改重新计时。lastDateUpdatePwd为空时登录会补写日期，不能描述为所有账号每次改密都立即过期。
- 对照：专用updatePasswdById会同时写password和last_date_update_pwd=NOW()，自助改密及独立重置走该路径；当前编辑入口绕过了它。queryLoginUser也按同一旧日期返回剩余天数并可能清Cookie，进一步体现状态不一致。与F-11既有JWT撤销、F-225资料/MFA事务问题分别处理。
- 建议：统一所有本地密码更改的持久化契约，新哈希和修改时间应同一次原子更新；未修改密码时不能刷新日期，避免普通资料编辑延长旧密码寿命。外部账号启用本地密码时也应明确开始计时的规则。
- 回归验收：过期/未过期/空日期子账号编辑改密，accountPwdExpireDays启用/关闭、INTERNAL与允许本地登录的外部账号；新密码保存后日期与剩余有效期正确、旧密码失效，纯资料编辑和未变密码不刷新期限。独立重置与自助改密路径一致。
- 依据：`frontend/src/views/system/subaccount/index.vue:470-521`；`RdpUserManagerController.java:164-175`；`RdpUserServiceImpl.java:809-819,861-884`；`DmAuthUserMapper extends BaseMapper`；`DmAuthUserDO.java:72`；`V202605070004__user_last_reset_pwd.java:27`；`LoginServiceImpl.java:159-179`；`RdpUserController.java:144-177`；`DmAuthUserMapper.xml:630-637`。只读静态审查，未修改密码或登录实际账号。

## F-229 [P1 条件性认证状态回退] 子账号局部编辑整体写回旧实体，可覆盖并发改密、MFA和权限更新

- 执行链：前端buildUpdateAccountPayload仅提交变动字段，但后端updateSubAccount先queryByUid取完整用户行，修改指定字段后把整个oldUser交给BaseMapper.updateById。查询包含password、role_id、disable、login_locked、use_mfa等；实体没有版本字段或只更新脏字段的契约，非空字符串和基本类型属性均可进入通用更新。无行锁/版本比较，未在保存前重新合并其他请求已提交的字段。
- 最小交错一：管理员仅改显示名，请求A读到旧密码哈希H1；用户通过自助改密请求B成功提交H2；A随后写回完整实体，password仍为H1，新密码被撤回，旧密码恢复。该例不依赖管理员请求携带password，且与F-228单请求未刷新密码日期是不同根因。
- 最小交错二：A读到use_mfa=false后，用户完成MFA绑定，B把MFA行设ACTIVE并将use_mfa=true提交；A写回旧实体把开关恢复false，MFA行仍ACTIVE。后续loginDone依据useMfa=false直接走非MFA签发分支，出现用户已完成开启但认证保护被无关资料编辑撤销。另一个管理员刚提交的disable/roleId变更也可被同类旧字段覆盖。
- 边界：需要两个操作在后端读取与写入间交错；只是页面长期停留后发送局部请求、而服务端读取发生在其他操作完成之后，并不必然复现。管理员入口权限和目标归属检查仍有效，本项不是低权限任意写用户字段，也不能仅靠加外层事务就消除丢失更新。
- 建议：按实际请求意图定向更新，密码/MFA/锁定等认证字段由专门转换维护；涉及多字段约束时使用版本CAS或统一用户行锁，所有参与写入者遵守同一规则。拒绝冲突并提供明确刷新/重试语义，不能整体覆盖认证字段后仍报告普通资料更新成功。
- 回归验收：显示名更新与自助改密、MFA确认/关闭、账号禁用、角色降权、登录失败计数交错；无关编辑不得改变另一操作已提交的认证事实。核对数据库两表一致性、旧新密码、下一次登录是否要求MFA及有效权限，覆盖冲突拒绝和正常非冲突更新。
- 依据：`RdpUserServiceImpl.java:776-800,848-884,536-570`；`DmAuthUserMapper.java:30`；`DmAuthUserMapper.xml:5-91,346-353,630-637,753-759`；`DmAuthUserDO`；`LoginMFAServiceImpl.java:173-181`；`LoginServiceImpl.java:298-307`；`frontend/src/views/system/subaccount/index.vue:470-498`。静态并发与MyBatis-Plus更新契约检查，未运行数据库竞争、改密或MFA操作。

## F-230 [P1 条件性登录锁定失效] 失败计数按旧快照赋值，并发漏计且迟到失败可清除新锁定

- 执行链：loginByLocal先读取用户并检查状态，再验密；失败后loginFailed用该旧对象的loginFailCount+1判断阈值并更新。updateLoginLimitInfo只按id将计数、时间、login_locked赋为传入值，没有数据库原子累加、旧版本条件或当前锁定保护。默认阈值5，但阈值判断发生在旧内存对象上。
- 最小交错一：多个错误密码请求同时读取count=0、未锁定，各自失败后都写count=1/locked=false，实际多次失败只计一次。最小交错二：请求A读取count=0后延迟，其他失败请求已累计到阈值并写locked=true，A随后仍按旧快照执行未超限分支，把count改为1并写locked=false。此时即使A提交的密码也是错误的，也能清除刚产生的锁定；管理员在A读取后设置loginLocked同样可能被覆盖。
- 影响与边界：应用级失败次数阈值不能可靠执行，可能允许超过预期的猜测尝试；并不是任意密码会被接受。实际网络并发、部署侧限流等会影响触发概率，本轮没有检查真实网关配置或实施密码猜测。正常串行失败仍可触发锁定；不将此问题误报为完全不存在失败限制。F-229是管理员整实体写回，本项即使没有任何资料编辑也存在。
- 建议：按用户原子推进失败计数和锁定状态，失败写入不得主动清除已有有效锁定；将到期解锁、成功认证清零和管理员锁定区分为有条件的状态转换。处理验密期间的撤销/锁定竞争，多实例共享同一一致性规则，不能仅靠单进程synchronized解决。
- 回归验收：并发多次错误密码、旧失败晚于新锁定、管理员锁定与在途失败/成功交错、到期解锁竞争、正常串行成功清零及多console；累计次数和锁定结果符合策略，错误尝试不能解除有效锁定，正确密码仍需遵守最终登录资格检查。只在隔离账号以受控时序验证，不对真实账号做爆破。
- 依据：`DmHomeController.java:120-124`；`LoginServiceImpl.java:111-150,281-284,347-360,465-470`；`DmAuthUserMapper.xml:619-627`；`ConsoleConfig.java:74-79`；`RdpUserServiceImpl.java:877-884`。仅静态并发状态分析，未发送登录请求、修改锁定状态或运行测试。

## F-231 [P1 条件性操作密码绕过] 操作令牌与登录JWT未区分用途，也不绑定当前用户

- 执行链：genJwtToken和genOpPwdToken都使用同一algorithm/issuer，未设置可校验的不同用途。verifyOpToken从dm_op_pwd_token Cookie/header/parameter取值后直接调用通用verifyJwtToken，只校验签名、issuer及JWT时间。JwtManager在checkOpPassword=true且oppassword开启时，先检查当前用户已设置操作密码，再仅判断opJwt非null；没有比对opJwt的用户ID，也没有要求它具备操作密码验证用途。
- 最小场景：账号已正常登录、已设置操作密码，并具有目标接口角色及资源权限；将其有效普通登录JWT作为操作凭证提交，可通过操作密码检查而不曾完成opPasswdVerify。其他用户的有效操作令牌也不因ID不匹配被拒绝。无须知道服务端签名密钥或伪造JWT，缺陷在合法令牌的跨用途/跨主体接受。
- 影响与边界：会话kill、查询工作台的标记入口、资源授权修改等使用checkOpPassword的额外验证不能可靠生效；具体业务角色、租户/资源鉴权仍在，不能描述成取得本不具备的功能权限。全局oppassword默认false，只有启用该保护时体现绕过；当前用户未设置操作密码仍会被前置分支拦截。操作令牌正常期限30分钟，但普通登录JWT被接受时实际按其自身exp判断，不会重新施加操作验证的时效边界。
- 建议：令牌明确区分用途/受众，操作验证凭证绑定当前认证主体和必要的会话/认证版本；校验用户一致、用途正确、时效及撤销状态。普通登录JWT必须不能替代操作证明，过期或其他用户的有效令牌一律拒绝；改操作密码/退出登录后的撤销策略也应明确。
- 回归验收：正确本人操作令牌、普通登录JWT、其他用户操作令牌、错误用途/签名/issuer、过期令牌、仅主会话无操作证明、操作密码未设置、全局开关关闭；覆盖Cookie/header/parameter取值路径，确认拒绝时业务零副作用，同时保留原角色和资源权限约束。
- 依据：`JwtServiceImpl.java:63-67,119-149,158-186`；`JwtManager.java:252-270`；`JwtService.opPwdToken`；`RdpUserController.java:540-580`；`SessionManageController.java:83-92`；`RdpResAuthController.java:144-173`；`RequestAuth.checkOpPassword`；`ConsoleConfig.java:84-85`；`RdpUserService.OP_PASSWD_TOEKN_EXPIRE_MS`。仅静态凭证边界检查，未读取/生成JWT、发送替代令牌或操作业务接口。

## F-232 [P2 确认操作密码协议阻断] 页面提交明文而后端解密，设置FO又将密文限制为8～32字符

- 执行链：setOpPasswordMixin保存时原样提交opForm.opPassword，虽然引入encryptMixin但没有调用passwordEncrypt；enterOpPwdMixin验证同样提交输入值。RdpUserController.resetOpPasswd/opPasswdVerify都调用Sm2Utils.decrypt，期待SM2十六进制密文。公共HTTP层没有为这些字段补加密，CCPasswordInput也只是透传输入。
- 设置端双重冲突：ResetOpPasswdFO对传输字段施加@Size(min=8,max=32)，@Valid在controller解密之前执行。普通合法长度明文虽能通过Size，却在Hex.decode或SM2解密失败；即使只修前端调用SM2加密，正常密文本身含椭圆曲线点和摘要，长度远超32，会先被Bean Validation拒绝。因此不能单改前端就恢复设置功能。
- 可达入口与边界：HTTP 498触发setOpPasswordModal、499触发验证弹窗，home已注册这些事件且挂载对应mixins，非未使用代码。全局操作密码默认关闭；开启后未设置用户的正常设置链路受阻，已有密码用户的页面验证也有明文/密文不匹配。当前验证输入组件的v-model兼容性还有独立待查点，不以其是否成功回填掩盖设置接口的确定矛盾。F-231令牌用途绕过属于另一安全根因，不能当成此功能的可接受替代流程。
- 建议：统一设置和验证的传输编码契约，在解密后验证明文长度/策略，传输层另做合理密文尺寸限制；前端一致使用既有加密方法并避免重复加密。格式错误应明确返回参数错误，不暴露密码内容或密码学堆栈。
- 回归验收：真实设置/修改/验证弹窗、8和32字符边界及范围外、Unicode、普通密码含非十六进制字符、合法/损坏SM2密文；设置后可完成验证并重试原操作，HTTP 498/499恢复链闭环。不能只测service直接收明文而跳过FO与controller。
- 依据：`frontend/src/mixins/modal/setOpPasswordMixin.js:36-44`；`enterOpPwdMixin.js:12-19`；`encryptMixin.passwordEncrypt`；`CCPasswordInput.vue`；`frontend/src/views/home/index.vue:174-177,207`；`frontend/src/services/http/request.js:238-242`；`ResetOpPasswdFO`；`RdpUserController.java:272-280,540-549`；`Sm2Utils.java:69-91`。仅静态前后端协议审查，未设置/验证真实密码、运行浏览器或发送密文。

## F-233 [P2 条件性SSO登录中断] 用户信息接口无视登录方式，本地密码过期会清除刚建立的外部登录会话

- 执行链：外部Provider成功后loginByProvider只检查平台账号状态并进入loginDone，JWT记录本次loginType；queryLoginUser虽然读出该类型，fillPasswordValidDays却仅检查子账号及lastDateUpdatePwd，并统一按本地accountPwdExpireDays计算。结果小于0时logout(response)写空值、MaxAge=0的主会话Cookie，没有按本次认证方式或allowLocal分流。
- 可达场景：LDAP/其他外部子账号曾被管理员允许本地登录并设置密码，在密码有效期启用时进行过本地登录，因而生成lastDateUpdatePwd；之后本地密码过期，用户改用仍有效的目录认证。Provider成功、Cookie已写入，但登录页随即getUserInfo→queryLoginUser清除它，后续权限请求失去会话。若管理员后来关闭allowLocal，旧日期仍保留，同样可能发生；纯外部账号从未留下密码日期时不触发。
- 影响与边界：外部认证成功却在页面初始化时退出/无法完成加载，本地密码策略错误影响另一种认证方式；不是外部身份源拒绝或MFA错误。该logout只清Cookie，不撤销JWT本体，直接以header使用令牌的行为不能据此宣称同样被强制失效。与F-228编辑新密码不刷新时间不同，本项即使日期准确也可能发生。
- 建议：密码期限按真正使用的认证方式与本地凭据启用状态执行；用户信息接口不应隐式推翻已通过的另一种认证流程。若产品要求统一账号生命周期，应建独立策略并在认证阶段一致拒绝，而非复用本地密码日期。返回的剩余天数也应标明仅适用于本地密码。
- 回归验收：外部账号从未/曾经本地登录、allowLocal开/关、本地密码过期/未过期、本次PASSWORD/LDAP/其他SSO、MFA完成后取用户信息；有效外部认证可完成页面初始化，本地过期密码仍按策略拒绝。检查queryLoginUser响应Cookie及其后的权限请求，而非只断言登录接口success。
- 依据：`RdpUserController.java:142-177,443-453`；`LoginServiceImpl.java:159-173,269-307`；`RdpUserServiceImpl.java:800-830,861-864`；`DmAuthUserMapper.xml:735-741`；`DmHomeController.java:134-149`；`frontend/src/views/login/index.vue:421-434,462-464`；`frontend/src/store/actions.js:46-57`；`frontend/src/App.vue:198-201`。仅静态流程检查，未登录SSO、修改密码策略或读取实际Cookie。

## F-234 [P2 确认角色重名] 修改角色未查租户内重名，按名称的外部登录角色映射出现歧义

- 执行链：createRole按ownerUid+roleName查重，updateRole仅检查非空、内置名、归属与innerTag，不检查同租户其他角色名；mapper按id直接更新。角色表只有id主键及owner_uid普通索引，没有owner+name唯一约束。页面名称规则也只要求非空。
- 场景：同租户自定义角色A/B权限不同，管理员将A改名为B，保存成功；ConfigService.findRoleByName按名字返回两条，LDAP/AD的角色映射直接取roles.get(0)。若root身份源配置该名字，首次外部用户注册可绑定到非预期角色，实际选择无显式排序/歧义拒绝；已有平台账号按roleId绑定，不会仅因重名自动换角色。
- 2026-10-24 Provider 覆盖补充：FeishuLoginProviderSpi.authLogin 与 WechatLoginProviderSpi.authLogin 同样调用 findRoleByName 后取 roles.get(0)，LoginServiceImpl 首次注册把该 roleId 经 addProviderUser→RdpUserServiceImpl.addSubAccountForBind 写入。故本项首次注册的歧义范围还包括飞书和企业微信；不是新增根因，也不能据此推断已有账号会自动换角色。两种 Provider 的正常用户资料路径分别写入 unionId/userid，不能把 LDAP F-220 的身份键复用问题套用到这里。
- 钉钉同根补充：DingLoginProviderSpi.authLogin 也从 findRoleByName 的结果中直接取 roles.get(0)，并把 roleId 放入首次注册的 UserData；其正常用户资料以 unionId 作为 externalUID/bindAccount。钉钉与飞书、企微共用“同名多角色时任取首条”的首次注册风险，已有绑定用户不会因本次查名而自动换角色。当前仅核源码，未调用外部 Provider 或注册账号。
- 补充依据：FeishuLoginProviderSpi.java:185-196；WechatLoginProviderSpi.java:185-196；FeishuApi.java:getUserInfo；WechatApi.java:getUserInfo；LoginServiceImpl.java:233-275,394-407；RdpUserServiceImpl.java:694-727。仅静态核对，未运行首次注册或角色重名试验。
- 边界：要求角色管理权限，不是普通员工自行提权；跨租户同名有owner过滤，不混同为跨租户映射。创建也有并发查重窗口，但无需依赖并发即可由改名触发本项。
- 建议：明确租户内名称规范化和唯一性，在创建/修改最终写入层统一保证；按名映射遇到多条必须拒绝并提示修复，不能任取第一条。历史重复处理不能随意合并不同权限角色。
- 回归验收：A改成B、保持自身名、不同租户同名、大小写/空白规则、创建与改名并发、LDAP/AD/钉钉/飞书/企业微信首次注册；重复请求拒绝且原权限不变，映射只能指向唯一预期角色。
- 依据：`RdpRoleServiceImpl.java:162-184,213-254`；`DmAuthRoleMapper.xml:39-60`；`V202605070001__init_sql.java:84-95`及角色表重命名迁移；`ConfigServiceImpl.java:84-89`；`LoginProviderSpiForLdap.java:197-220`；`LoginProviderSpiForAd.java:294-299`；`RdpUserServiceImpl.java:724`；`RoleEditorPage.vue:129-137,449-479`。仅静态检查，未改角色或注册用户。

## F-235 [P2 确认角色名称契约不一致] 自定义角色改名不更新别名，页面保留旧名并可再次提交覆盖新名

- 执行链：createRole把roleName同时赋给role_name和alias_name；updateRole SQL只更新role_name及权限。自定义角色VO保留原aliasName，列表显示aliasName优先，RoleEditorPage.fetchRoleDetail也用aliasName填roleForm.roleName，保存时再提交这个字段。
- 最小场景：创建A后改为B，数据库成为role_name=B、alias_name=A；刷新列表仍显示A，重新进入编辑页也显示A。此时只改权限再保存，会把role_name从B覆盖回A，破坏已按B配置的名称映射。无需并发、缓存失效或非法请求。子账号角色选择项同样消费aliasName，显示也落后于真实名称。
- 建议：先明确自定义角色名称/别名是否同义；同义则改名同步持久化，若不同则页面分别表达并提交真实字段，不能用别名回填实际名称。内置角色国际化别名应保留独立规则。
- 回归验收：自定义A→B后列表、详情、再次编辑和子账号选择一致；只改权限不得撤回角色名，按名称的身份源映射保持预期，内置角色显示和不可改规则不退化。
- 依据：`RdpRoleServiceImpl.java:177-182,252-254`；`DmAuthRoleMapper.xml:50-60`；`RdpConvertUtils.java:158-167`；`frontend/src/views/system/role/index.vue:30`；`RoleEditorPage.vue:169-182,460-477`；`frontend/src/views/system/subaccount/index.vue:718`。静态前后端契约确认，未操作页面、角色或权限。

## F-236 [P2 条件性角色引用损坏] 删除角色与分配账号没有共享原子约束，可留下指向已删除角色的用户

- 执行链：deleteRole先查询角色归属/内置标记，再listByRoleId检查使用情况，最后按id删除，未与分配操作共享锁或引用约束。账号创建的addSubAccountCheck、账号修改的role检查均为普通读取，之后独立insert/update用户role_id。仓库用户/角色表没有相应外键，角色分配方通过检查不代表删除时仍无引用。
- 最小交错：A删除自定义角色R，已查询无人引用；B在R仍存在时通过分配校验并把某用户role_id改为R；A随后删除R并返回成功。反向在B通过存在性检查后先删除、B再写入也会产生悬空引用。创建账号即使有事务，普通SELECT也未与删除建立互斥。
- 影响：普通子账号的JwtManager.testAuth查不到角色时拒绝RefRoleSet及RefAnyOnes请求，导致用户信息/功能访问受阻，需管理员另行修正角色。Ignore策略和主账号/maintainer有不同分支，不声称全部HTTP请求都无法调用，也不描述成默认得到更高权限。
- 建议：删除和所有角色分配入口共享一致性屏障，例如同一角色行锁与事务协议，或可靠的引用约束/状态转换；仅删除端加NOT EXISTS仍需防后续分配写入，单侧加事务不足。历史悬空引用应明确修复，不静默赋予默认高权限。
- 回归验收：创建/改角色/外部注册与删除交错，两种先后顺序、多实例、已有引用和内置角色；最终角色删除成功则不存在有效用户引用，分配成功则角色必须存在。冲突应明确拒绝且无半完成账号，正常删除与重分配保持可用。
- 依据：`RdpRoleServiceImpl.java:188-209`；`RdpUserServiceImpl.java:634-648,736-767,776-799,865-884`；`DmAuthUserMapper.xml:385-392`；`V202605070001__init_sql.java:48,74-95`及后续角色/用户迁移；`JwtManager.java:106-145`。静态并发引用分析，未创建账号、删除角色或执行数据库测试。

## F-237 [P2 确认删除重试响应错误] 已不存在角色被服务视为幂等成功，控制器审计取名称却空指针

- 执行链：RdpRoleController.deleteRole先fetchRoleById存入rdpRoleDO；该方法对不存在ID返回null。deleteRole服务同样查不到时返回buildSuccess(true)，Controller判断success后调用rdpRoleDO.getRoleName作为审计参数，尚未进入审计方法就抛空指针。
- 场景：第一次删除已成功但响应丢失后重试，或者两个浏览器中一处已删、另一处仍有旧列表；第二次请求会报错，不能维持服务层声明的幂等成功语义。前端仅在success时刷新列表，旧条目可能继续显示。不是角色被重新创建或审计落库失败导致删除回滚。
- 建议：由删除服务返回明确结果及必要审计快照，区分本次删除/原已不存在；幂等无变化路径不得解引用不存在对象，也不伪造一次新的实际删除事件。
- 回归验收：存在角色正常删除、同ID重复删除、响应丢失重试、多标签旧列表、并发删除；重复请求得到明确幂等结果或约定的不存在响应，无空指针，页面能够恢复到真实列表，审计不重复宣称发生删除。
- 依据：`RdpRoleController.java:130-140`；`RdpRoleServiceImpl.java:149-158,189-193`；`frontend/src/views/system/role/index.vue:149-157`。只读静态路径检查，未删除角色或运行浏览器/API。

## F-238 [P1 条件性资源授权错配] PG合法对象名含斜杠时授权路径碰撞，不同对象共享同一权限判断

- 执行链：授权写入RdpConvertUtils.fillResPath调用RdpAuthUtils.genResPathByList→DmDsUtils.buildResourcePath，原始分量直接以/连接而不编码；请求端DataEditorController.saveData使用相同函数拼dbLevels+targetName。checkDsAuth按res_id/owner_uid/kind_type/res_path候选查询并做字符串前缀比较，不再比较levelOne/Two/Three等原始分量。
- 最小场景：同一PG数据源和catalog d中，schema "a/b"的表c（A），与schema a的表"b/c"（B），都变为/d/a/b/c/。管理员只授予子账号A的有效DML权限；该用户以B的真实levels/targetName调用saveData，查询授权行及Java前缀检查均能匹配A。执行端从原始levelsParam和targetName分别构造RdbTable，方言按独立schema/table生成SQL并交给syncExecuteQuery，实际可指向B，而不是被授权的A。普通值INSERT即可说明目标错配，不依赖ctid或值表达式注入。
- 边界：仍需登录、DM_QUERY_CONSOLE权限、同租户数据源和底层数据库账号能写B；不是跨租户或匿名访问。PG引用标识符允许斜杠，MySQL名称限制不同，不直接套用。F-51阻断当前普通编辑页取数，但保存API能独立提交目标列模型，页面故障不是服务端授权屏障。仅静态确认，未创建对象或写入数据。
- 与既有记录关系：F-165记录同一公共拼接方法造成元数据缓存身份冲突，曾明确未证明授权影响；本项补齐授权写入→检查→实际执行链，按独立资源授权修复/验收项记录，修复公共编码时应统一处理，不重复统计缓存影响。路径末尾/空白规范化还有其他碰撞可能，本项只采用已明确的层级分量斜杠示例。
- 建议：权限对象使用无歧义的分量编码或结构化身份，匹配祖先关系时基于层级而非原始字符串；所有授权写入、查询、撤销、执行检查及存量迁移一致升级。旧碰撞行需结合可信原始level字段核实，不能把同一路径所有对象都授予权限；仅转义SQL LIKE元字符不能修复该碰撞。
- 回归验收：PG A/B碰撞对象各自不同权限，独立保存/生成/查询及撤销路径，含斜杠/尾斜杠/空格的合法名称与普通名称对照；只授权A时B不得执行任何DML。修复F-51后再做完整编辑页面回归，缓存F-165同时验证对象隔离。
- 依据：`RdpConvertUtils.java:430-477`；`RdpAuthUtils.java:110-117`；`DmDsUtils.java:111-137`；`DmAuthResMapper.xml:71-89`；`DmAuthServiceForBizImpl.java:110-115,288-328`；`DataEditorController.java:121-137`；`DsDataEditorServiceImpl.java:222-252,397-419`；`EditorConvertUtils.java:136-153,203-243`；`DsFamilyDataEditorSpi.java:47-77`。只读静态审查，未运行SQL、保存请求或权限变更。

## F-239 [P2 确认授权来源混合] 批量个人授权合并进权限组派生行，组变更会误删或覆盖个人权限

- 执行链：batchModifyUserAuth的GRANT分支调用mergeGrantedAuth，以资源/用户/路径查现有行，仅按startTime/endTime相等选择第一行，不排除PERM_GROUP标记或grant ledger关联。找到后合并标签并原地updateById，保留组来源标记和同一authResId；没有创建独立个人授权行。权限组展开原本明确直接insert避免混合，但个人批量入口破坏了这个约束。
- 最小场景：用户U仅有组G授予某表的永久QUERY行，管理员再批量给U个人授予同表永久DML；双方期限均null，个人DML被合并进组行。之后移出U或停用G，revokeForMember/revokeAllForGroup按ledger.authResId删整行，个人DML也消失；编辑组资源则会以组标签覆盖整行，丢弃个人追加标签。来源标记还会让普通个人撤销将混合行视为不可编辑。
- 边界：需要管理员授权能力并通过目标用户/数据源归属校验，不是普通用户自助扩权。若已有独立个人行且恰好被选中，或期限不同，不必触发该合并；选行无来源过滤才是根因。直接授权确实应生效，不把本次合法加权称为越权。
- 建议：授权来源作为明确身份维度保存，个人合并只针对个人来源；组派生行仅由组生命周期维护。有效权限可取多来源并集，但撤销/更新必须只作用于所属来源。历史混合行需结合审计恢复来源，不能猜测哪些标签属于个人。
- 回归验收：组授权在先/个人授权在先、相同/不同期限、同路径多组、多次批量GRANT、组资源修改/停用/移出成员；组撤销后独立个人权限保留，个人撤销不改变组配置，来源展示与实际行为一致。
- 依据：`RdpResAuthController.java:160-173`；`DmAuthServiceForManageImpl.java:297-323,424-447,613-617`；`PermGroupServiceImpl.java:285-312,360-390,429-448`；`frontend/src/views/system/subaccount/auth/authDm.vue:871-885`。DmAuthServiceForManageTouchpointTest覆盖普通路径删除/追加/REVOKE的组行拒绝，但未覆盖批量GRANT合并组行；仅静态阅读，未执行授权或测试。

## F-240 [P2 确认全局组授权保护遗漏] 个人全局撤权直接删除组派生授权，留下配置与展开记录不一致

- 执行链：deleteDataAuth和revokeGrantedAuth遇到resId=0、resPath=/时直接deleteGlobalByUser后返回，跳过非全局路径的assertNotPermGroupGranted。该SQL仅按用户/kind/全局资源过滤，不区分来源；PermGroupService支持相同全局资源并在resDesc中记录PERM_GROUP，另有grant ledger。个人撤权不更新组资源、成员或ledger。
- 最小场景：ACTIVE组G给成员U全局QUERY授权，管理员经个人删除或批量REVOKE提交全局资源；组生成的dm_auth_res行被删，组仍显示ACTIVE且保留原成员/资源，ledger却引用已删除ID。实际hasGlobalAuth查不到该行，U失去组授予权限。之后仅修改组资源时同步循环遇到不存在authRes直接跳过，不能靠这一步自动恢复。
- 边界：重新激活组的updateGroupStatus(ACTIVE)会cleanOrphanGrantRecords并重新展开，可恢复权限，故不称不可恢复或永久丢失。若管理员意图临时排除某成员，当前也没有保存显式排除规则，重新展开会再次授予；不能把删除派生行当成可靠的组授权例外。保护遗漏限全局分支，非全局撤销已有组标记检查。
- 建议：个人全局撤销按来源过滤，或与非全局一致明确拒绝修改组派生权限；若支持成员例外，应有独立策略与审计。组配置、成员、展开行和ledger必须遵守统一维护规则，不能仅删缓存式派生行却保持有效授权配置。
- 回归验收：仅组全局授权、仅个人全局授权、两者共存、多组共存；个人删除/批量撤销不得无声明地删除组授权，组修改、重新激活和成员重加后行为一致。验证实际鉴权及ledger完整性，不只检查接口success。
- 依据：`DmAuthServiceForManageImpl.java:379-390,450-474`；`DmAuthResMapper.xml:262-272`；`PermGroupServiceImpl.java:119-140,298-313,360-378,389-420,461-474`；`RdpResAuthController.java:144-173`。现有touchpoint测试使用具体DS_ID路径，未覆盖全局短路分支。仅桌面检查，未撤销用户权限或修改权限组。

## F-241 [P2 确认组授权续期缺口] 过期派生行被清理后，延长组资源期限不恢复原成员权限

- 执行链：授权清理任务调用deleteByEndTimeExceed，仅删除已到期dm_auth_res行，不删除组资源/成员/展开ledger。grantResource命中已有组资源时保存新期限，再按ledger查authRes；查不到就跳过，不补建授权。即使只调用expandSingleRow也会因旧ledger存在直接返回，当前续期路径既不清孤儿ledger也不补齐成员展开。
- 场景：ACTIVE组的临时授权过期且已被清理，管理员将同一资源续期或改永久，接口返回成功、资源列表显示新期限，但原成员仍没有对应权限。新加入的成员会按新配置正常展开，可能导致同组新旧成员实际权限不同。若续期发生在清理之前、派生行仍在，则更新可恢复，不能称所有续期均失败。
- 边界：重新ACTIVE会cleanOrphanGrantRecords并全量展开，是已存在的恢复路径；不称永久丢失。与F-240个人撤权误删组行不同，本项由正常授权过期清理即可触发，不要求错误个人操作。
- 建议：ACTIVE组资源更新时以当前成员集合协调ledger与派生行，补齐缺失并保持幂等；与清理任务并发需防止刚续期行被旧清理结果误删。INACTIVE组修改配置不得提前授予权限，不能无条件补展开。
- 回归验收：清理前/后续期、改永久、部分成员派生行缺失、新旧成员、重复续期、INACTIVE状态及清理交错；接口成功后当前有效组授权应实际生效，ledger与派生行一致，个人授权不受影响。
- 依据：`DmAuthServiceForManageImpl.java:81-92`；`DmAuthResMapper.xml:284-289`；`PermGroupServiceImpl.java:119-140,178-208,253-330,360-378,461-474`；`PermissionGroupController.java:154-162`；`PermGroupResourceTab.vue:474-500`。PermGroupServiceImplTest:408-472验证的是重新启用时清孤儿，且用空成员/资源隔离测试，不能证明续期恢复；未执行测试或授权清理。

## F-242 [P1 确认撤权对象归属遗漏] 权限组资源撤销只校验groupId，独立资源ID可指向其他组

- 执行链：resourceRevoke要求RDP_PERM_GROUP_MANAGE；revokeResources先requireGroupOwnedBy(puid,fo.groupId)，随后遍历独立groupResourceIds直接revokeForResource和deleteById。没有读取资源并检查resource.groupId等于已鉴权groupId。ledger查询只按group_resource_id，实际删除派生authRes、ledger和资源行也只使用这些ID，无已授权组范围条件。
- 最小场景：调用方可管理组A，提交groupId=A但资源ID属于组B；归属检查通过A，随后B资源及其成员派生授权被删除。B属于另一租户且调用方知道其资源ID时，代码同样没有阻断该越界撤权。需有效登录、组管理权限及有效目标ID，不是匿名或任意读取敏感数据。审计仍按请求A记录资源对象，进一步偏离实际变更B。
- 边界：正常前端通常提交当前组列表中的ID，但不构成服务端约束；本项是撤销对象未绑定授权容器，与F-25添加跨租户成员的不同入口/根因分开。事务只能保证被选中的删除一起提交，不能补上归属校验。
- 建议：批量解析并验证所有资源属于已授权组后再变更，删除和ledger查询也绑定groupId；混合合法/越界ID请求应整体拒绝、零副作用。重复删除/不存在ID另定义幂等规则，不能用忽略未知对象掩盖跨组资源。
- 回归验收：本组资源、同租户另一组资源、跨租户资源、合法与越界混合批次、重复/不存在ID；未授权目标无authRes/ledger/resource变化，审计对象与实际删除对象一致。仅隔离合成组数据验证，禁止真实越权撤权实验。
- 依据：`PermissionGroupController.java:165-173`；`PermGroupResourceRevokeFO`；`PermGroupServiceImpl.java:333-341,452-458,527-535`；`DmPermGroupGrantRecordMapper.xml:34-40`；`DmPermGroupResourceMapper extends BaseMapper`。现有PermGroupServiceImplTest:346-361仅验证给定ID被删除，没有资源归属断言。仅静态审查，未提交构造请求或删除权限。

## F-243 [P1 条件性权限组停用失效] 新增成员按旧ACTIVE快照展开，停用提交后仍可写入有效授权

- 执行链：addMembers事务开始通过requireGroupOwnedBy普通selectById读取组状态，后续只使用该内存group判断ACTIVE并expandSingleRow。updateGroupStatus(INACTIVE)独立事务先查询当前ledger逐行删除授权，再写组状态；双方没有共同组行锁或代际校验。派生授权鉴权只看dm_auth_res标签、路径和有效期，不联查组当前status。
- 最小交错：ACTIVE组G已有永久资源、尚无成员；请求A添加成员U，读到G=ACTIVE和资源后暂停；请求B停用G，ledger为空，写INACTIVE并提交；A恢复后插入成员及该资源的authRes/ledger并提交。两请求均成功，G却为INACTIVE且U获得新有效权限。该场景不涉及删除现有授权行的锁竞争，不依赖重复ledger或唯一键冲突。新资源授权使用旧group状态的分支也应纳入同一并发协议。
- 影响与边界：管理员停用不再可靠撤销组授权，后续请求可能继续使用本应停止的权限。仍需合法组管理操作及有效资源/用户，底层角色与数据库权限继续约束；不是匿名或跨租户授权。永久授权不会被到期清理自动回收，重新停用可再次清理，因此不称不可恢复。
- 建议：组状态变化、成员/资源变化及展开/回收共享一致的组级事务锁或版本协议；在最终写入前基于权威状态决定是否产生授权。仅在鉴权端补组状态检查可降低暴露，但仍需保持派生行和ledger一致，避免再次启用时读取残留。单个方法@Transactional或唯一键不等于跨操作串行化。
- 回归验收：新增成员/新资源读ACTIVE后停用提交，再继续展开；停用清理过程中新增；多个console和反向启用竞争；停用完成的最终状态不得存在仍有效的组派生授权，个人/其他组权限保持独立。测试应控制读写交错并验证实际鉴权，不只mock固定ledger列表。
- 依据：`PermGroupServiceImpl.java:119-140,178-208,327-328,360-378,429-436,527-535`；`V202609070001__db_change_governance.java:32-88`；`DmPermGroupGrantRecordMapper.listByGroupId`；`DmAuthServiceForBizImpl.java:288-328`及`DmAuthResDO.isEffective`；`PermGroupServiceImplTest.java:367-402`仅验证串行停用/启用结果。静态并发推演，未变更组状态或运行权限测试。
- 后续扩展（成员/资源同时新增）：初始ACTIVE组没有成员或资源，A新增成员先查资源为空；B新增资源、在A提交成员前查成员为空；随后两者提交，成员和资源均存在但交叉授权/ledger缺失。普通SELECT不锁空集合，两边写不同表，现有唯一键不能补生成。再次添加已存在成员会因DuplicateKeyException跳过展开，编辑已存在资源仅遍历ledger（为空），两者都不补齐；重新ACTIVE可按当前成员×资源重建。新增回归必须验证最终组合完整性，而不只是两接口success。依据：PermGroupServiceImpl.java:178-208,285-328,353-357；现有grantResource_insertsResourceAndExpands测试实际使用空成员集合，仅断言资源插入，不能证明此交错被处理。
- 后续扩展（组删除与在途成员添加）：A已读ACTIVE及旧资源列表、尚未写成员，B完成deleteGroup并提交后A再插入成员和授权；schema没有组引用外键，A也不重查组存在，可能留下已删除组的孤儿成员/ledger及有效authRes。删除端的范围DELETE锁在提交后释放，不能阻止提交后才发生的插入。资源检查仍针对原数据源，派生行仍可供鉴权消费；组已不存在时不能直接用重新停用恢复，需明确孤儿回收。该交错与停用问题共享缺少生命周期一致性屏障的根因，合并本项而不另编号。依据：PermGroupServiceImpl.java:106-116,178-208,360-378,527-535及组表迁移定义。这里只确认底层服务状态交错，删除API响应另受F-244影响，不声称两个HTTP请求都必然success。

## F-244 [P2 确认删除结果与审计断裂] 权限组删除提交后审计重新取名称空指针，接口报错且无删除审计

- 执行链：PermissionGroupController.delete先调用独立事务的deleteGroup，成功返回时组及资源/成员/派生授权已提交删除；随后调用不带oldName的logAndAddOperationAudit重载。该重载先getResourceName，PERM_GROUP分支selectById得到null后直接getGroupName；异常发生在logOperation的try/catch之前，既不会写删除审计，也不能走Controller最后的成功返回。控制器无外层事务，不会因审计异常恢复已删除数据。
- 最小场景：正常删除一个存在且属于当前租户的组，无需并发或数据库故障，即进入删除已提交、响应失败的路径。前端仅在res.success时刷新列表，因此可能暂时保留旧条目；重试会被requireGroupOwnedBy以不存在拒绝。不能将错误响应解读为删除未执行，也不能称历史全部审计丢失，本项限定这次删除事件未写入。
- 与既有记录关系：F-237是已不存在角色的删除重试空指针，正常首次角色删除会预先保存旧名称；本项是权限组首次正常删除也会触发，具体修复点和验收不同，单独记录。
- 建议：删除前冻结可信审计身份/名称，或由删除服务返回删除快照，使用已有支持oldName的审计入口；业务与删除事件应采用可证明的一致性机制。响应需准确表达实际提交状态，不能靠吞审计异常伪装审计已完成；重复请求另定义幂等契约。
- 回归验收：空组、有成员/资源组正常删除，删除事务失败、审计保存失败、响应丢失重试及多标签旧列表；数据库变化、接口结果、列表刷新与审计事件一致，正常首次删除不得空指针，失败重试不重复宣称实际删除。
- 依据：`PermissionGroupController.java:93-101`；`PermGroupServiceImpl.java:106-116,429-436,527-535`；`RdpOpAuditServiceImpl.java:234-243,266-268,347-350`；`frontend/src/views/system/permGroup/index.vue:214-220`；`PermGroupServiceImplTest.java:607-621`仅直接测试删除服务，不覆盖controller随后审计。仅静态检查，未删除权限组、操作审计或运行测试。

## F-245 [P2 确认有效权限展示不完整] 资源权限查询只取首条全局授权，遗漏其他有效来源及具体对象授权

- 执行链：listUserAuthByRes查询具体resId时先firstGlobalAuth，只要存在任意有效全局行，就构造该行标签/期限的单条根路径授权并立即返回，不再查其他全局行或具体资源行。实际鉴权hasGlobalAuth却对所有有效全局行anyMatch，checkDsAuth在全局未命中目标标签时还继续检查具体资源授权，读权限列表与执行判断不同。
- 最小场景一：子账号通过两个权限组分别取得全局QUERY与全局SENSITIVE，组展开按来源独立插行；查看具体数据源权限只返回其中首条，至少一类实际权限漏显。最小场景二：单条全局QUERY加某表单独DML，资源查询仍只返回QUERY，遗漏实际有效的表DML。无需并发或脏数据。
- 页面影响：管理员authDm.vue通过listUserAuthOfRes读取目标资源权限，将返回dsAuthKinds并集用于权限树勾选和期限显示；个人Permission.vue也消费同一服务。列表可能显示权限未授予，而执行端实际允许，影响权限核查与撤权判断。现阶段未证明由该显示遗漏必然触发额外写入/越权，不把它扩大成执行端自动扩权。全局资源resId=0查询会返回全部全局行，不能称所有授权查询均丢行。
- 建议：资源有效权限查询合并所有适用来源，保留各标签的作用范围、来源与有效期，避免简单以首条期限代表全部授权；与执行鉴权共用明确的权限计算规则。展示集合与可编辑的直接授权应区分，不能把继承权限误当成单一可修改授权。
- 回归验收：多组全局授权、全局+表级授权、不同标签不同有效期、一来源到期/撤销、无全局授权与主账号对照；查看具体资源时展示应解释实际允许的全部权限，来源到期不影响其他仍有效来源，前端勾选和期限不与执行判断矛盾。
- 依据：`DmAuthServiceForManageImpl.java:548-594`；`DmAuthServiceForBizImpl.java:288-328`；`DmAuthResMapper.xml:listEffectiveGlobalByUser`；`PermGroupServiceImpl.java:360-405`；`RdpResAuthController.java:96-121,179-203`；`frontend/src/views/system/subaccount/auth/authDm.vue:2216-2267`；`frontend/src/views/system/Permission.vue:1440-1489`。仅静态前后端与授权消费对照，未变更权限或执行SQL。

## F-246 [P1 条件性元数据越权] 浏览授权将合法名称中的LIKE通配符当路径匹配，可读取另一对象结构

- 执行链：queryByPathLike使用请求路径LIKE CONCAT(res_path,'%')，授权路径中的_和%没有转义。checkBrowseResPath仅过滤返回行的权限标签，不做字面路径复核；getAllowBrowseInfo对有效parentAndSelfAuth非空就返回allAllow=true，也没有字面复核。BrowseController.listLeaf使用二者后返回真实目标schema的对象列表；rdbObjectDetail更直接以checkBrowseAuth通过后读取真实目标结构。
- 最小场景：同一PG数据源/catalog d中存在schema team_a与teamXa，仅授予子账号team_a的有效QUERY。请求teamXa的列表或其中表详情时，/d/teamXa/... LIKE /d/team_a/%匹配，_被解释为任意一个字符；授权候选被当成真实祖先，返回未授权teamXa的对象名/结构。MySQL两个合法库名也可形成同类下划线模式，底层连接需有读取元数据能力。该例无需斜杠特殊名或SQL注入。
- 边界：仍需登录、DM_QUERY_CONSOLE与同租户数据源检查，不是跨租户数据源浏览。普通SQL执行checkDsAuth在候选查询后另做Java字面前缀检查，因此本项不直接证明另一对象行数据查询或DML也被允许。F-238是路径编码碰撞，本项是LIKE通配语义与缺少复核，修其中一个不自动修另一个。
- 建议：候选路径查询按字面名称转义LIKE元字符，且最终授权统一按结构化层级/无歧义身份判断；浏览入口不能把数据库模式匹配命中直接视为真实祖先。前后两个方向的LIKE查询都需明确转义规则。
- 回归验收：team_a/teamXa、含百分号及转义字符名称、普通名称、schema/库级与表级授权；列表和详情均不得返回未授权对象结构，授权对象正常可见；同时回归执行鉴权、F-238路径编码及MySQL/PG各自标识符规则。
- 依据：`DmAuthResMapper.xml:71-101`；`DmAuthServiceForBizImpl.java:92-95,181-198,307-324`；`DmResAuthServiceImpl.java:169-189`；`BrowseController.java:115-130,167-190,193-210`；`BrowseServiceImpl.java:215-222,229-264`；`DmConvertUtils.convertToBrowseTableMO`。仅静态授权链检查，未创建特殊名称对象、读取实际元数据或发起越权请求。

## F-247 [P2 确认浏览授权时效遗漏] 对象详情接受尚未生效或已过期但未清理的授权

- 执行链：checkBrowseResPath的具体资源候选查询没有时间谓词，Java仅检查标签，不调用isEffective。rdbObjectDetail仅以checkBrowseAuth为对象权限门禁，之后直接detailLeaf并转换返回，没有getAllowBrowseInfo的后续过滤。具体对象执行检查checkDsAuth则有isEffective，两入口语义不同。
- 最小场景：用户有目标表QUERY授权但startTime在未来，或endTime已过且行仍存在；持有工作台角色并知道同租户dsId/levels/targetName，直接请求rdbObjectDetail仍可通过浏览鉴权并取得结构。未来授权不会被过期清理移除；已过期记录在初始120分钟延迟/每10分钟清理间隔等窗口内也会残留。无需另一条有效授权，因为详情入口没有listResByUser前置过滤。
- 边界：listLeaf/listLevels随后有getAllowBrowseInfo.isEffective过滤，不能把所有对象列表都说成过期仍完整返回；执行SQL/DML另有有效期校验，本项仅确认元数据详情访问。不是新增授权、永久延寿或读取行数据的证明。
- 建议：浏览入口统一在授权使用时检查开始/结束时间，回收任务仅负责存储清理；列表、详情、可用状态、执行检查采用一致时效规则。避免仅在UI隐藏未来/过期对象而保留详情API访问。
- 回归验收：开始前/开始边界/有效期内/结束边界/结束后且未清理、清理失败，分别核对MySQL/PG对象详情、列表和执行；未生效/过期具体授权不得读取结构，正常有效授权及合法全局授权保持可用。
- 依据：`DmAuthServiceForBizImpl.java:181-198`；`DmAuthResMapper.xml:71-101`；`BrowseController.java:193-210`；`BrowseServiceImpl.java:229-264`；对照`DmResAuthServiceImpl.java:180-189`、`DmAuthServiceForBizImpl.java:309-324`；`DmAuthServiceForManageImpl.java:81-92`。只读静态时效核对，未更改系统时间、配置授权或调用详情接口。

## F-248 [P1 确认列补全授权遗漏] 指定表的SQL列补全直接读取元数据，未检查该表查询权限

- 执行链：WsChannelStore从已认证连接填充用户身份，ConsoleLanguageService只检查DM_QUERY_CONSOLE角色；createLanguageCtx按请求levels加载数据源配置，没有对象资源校验。MySQL/PG注册的QualifiedColumnCompletionStrategy直接调用columnItems，按SQL表引用/别名解析目标后调用MetaService.fetchTableColumns。ConsoleMetaServiceImpl收到uid但未使用，直接realTimeFetchSelectObject并返回列；RemoteDsSchemaService经worker元数据会话读取，未传入可供worker重新鉴别的用户资源权限。
- 最小场景：子账号具有工作台角色，只被授权同库的A表，未获B表QUERY；已知B表名后在SQL文本中引用B并请求别名后的列补全。该策略直接读取B列名并构造CompletionItem.label/insertText返回，不先调用已有权限过滤的cachedObjectNames。两表可以是普通名称，不依赖F-238路径碰撞或F-246通配符。要求目标表存在、插件/worker可用且数据库连接账号能读其元数据。
- 影响与边界：已证明列名及对应补全提示的泄露，不是表数据SELECT成功或DML授权绕过；未授权表被手工写入SQL后仍应受独立执行检查。列补全不必先在对象名补全列表选中表。parseLevels也不校验数据源归属，跨数据源/租户边界应纳入修复验收，但本项最小结论仅需同租户未授权表即可成立。运行时插件缺失/读取失败可能降级为空列表，不能当成授权保护。
- 建议：对直接面向用户的列补全在读取前统一校验数据源归属及目标对象有效权限，并以解析后的真实对象身份授权；与内部SQL血缘/治理元数据读取调用区分可信用途，避免盲目给共享工具加权限校验破坏系统任务。拒绝时不泄露列名，也不为未授权目标建立元数据连接。
- 回归验收：MySQL/PG已授权/未授权/已过期/未生效表，直接输入表名和别名补全、对象名未出现在列表、不同数据源及跨租户请求；只有授权对象返回列，角色检查、请求限流和错误降级保持有效。复核真实WebSocket到插件回包，不能仅mock MetaService返回列后测试补全文本。
- 依据：`WsChannelStore.java:91-98`；`ConsoleLanguageService.java:93-120,164-204,275-283`；`DmDsConfigServiceImpl.java:290-319`；`DsLanguageService.complete/invoke`；`MyLanguageSpi.complete`、`PgLanguageSpi`；`MyCompletionStrategyCenter/PgCompletionStrategyCenter.register`；`CompletionStrategyCenter.complete`；`QualifiedColumnCompletionStrategy.java:21-28`；`AbstractColumnCompletionStrategy.java:36-60`；`ConsoleMetaServiceImpl.java:65-83`；`DsSchemaServiceImpl.java:70-71`；`RemoteDsSchemaService.java:112-120`；`MetaRServiceProvider.java:169-175`。仅静态调用链检查，未发送补全请求、读取真实列或连接数据库。

## F-249 [P1 确认语言服务容量绕过] SQL拆分请求不计并发并进入无界共享队列

- 执行链：所有语言请求通过WebSocket认证身份并检查`DM_QUERY_CONSOLE`角色，也统一执行SQL文本大小校验；但`COMPLETE`、`VALIDATE`在提交前调用`acquireOrThrow`，`SPLIT`直接`submitSplit`，完全跳过全局和单用户计数。`ConsoleLanguageTaskExecutor`使用无容量上限的`ConcurrentLinkedQueue`和固定10个线程，`submitTask`永远入队，没有拒绝、按用户配额、同会话旧请求替换或过期淘汰。
- 可达场景：任一具备查询工作台角色的登录用户可在同一WebSocket持续提交`SPLIT`请求；每个请求可携带不超过当前`languageMaxRequestKiloByte`配置的SQL（系统允许配置64～16384 KiB），并在队列中保留请求文本等待解析。即使管理员把全局并发设为50、单用户并发设为1～3，拆分请求也不受这些值约束，可占满10个解析线程并持续扩大队列，拖慢同一队列中的补全、校验及其他用户请求，最终造成堆内存或CPU压力。
- 客户端与断连边界：正常编辑器在内容变化后500ms防抖发送拆分，模型版本检查只阻止旧结果覆盖页面，不取消服务端工作。`requestWebSocket`的5秒超时只删除浏览器`pendingRequests`；WebSocket断开也只拒绝本地Promise，服务端已入队任务继续执行，结果最多在`wsDirectChannel`发现通道不存在后丢弃。正常UI降低了单标签请求频率，但服务端安全边界不能依赖该前端节流，协议客户端可直接重复发送。
- 影响与限定：需要有效登录、工作台角色及可解析的数据源上下文，不是匿名DoS；单次请求仍受文本大小校验，底层WebSocket/容器可能另有消息大小限制，但代码中没有能替代语言服务配额的队列总量约束。拆分主要执行本地词法/语法解析，不证明数据库连接耗尽；已确认的是应用堆、解析线程和共享语言服务可用性风险。
- 建议：让`SPLIT`与补全/校验共享同一套全局、用户和队列容量预算，使用有界执行器及明确拒绝结果；按用户、会话、编辑器模型版本合并或淘汰尚未开始的旧拆分请求。客户端超时/断连应传播取消或至少令排队任务在执行前检查请求仍有效。配置文案和指标需分别暴露运行中、排队数、拒绝/过期数，避免“最大并发”配置名掩盖无界积压。
- 回归验收：单用户和多用户同时发送`SPLIT/VALIDATE/COMPLETE`，覆盖配置最小/最大值、接近大小上限、5秒超时、断连、同文档快速改版和服务停止；任何请求类型都不能使队列无界增长，单用户不能挤占全部容量，过期请求不继续消耗解析预算，拒绝时前端降级仍可编辑。压力测试应使用隔离环境和合成SQL，观测堆、队列、线程、延迟和恢复，不对生产服务做洪泛实验。
- 依据：`WsChannelStore.java:91-98`；`ConsoleLanguageService.java:93-140,220-269,275-313`；`ConsoleLanguageTaskExecutor.java:30-50,88-122`；`RootUserConfig.java:282-287`；`WhiteListServiceForBasic.java:60`、`WhiteListServiceForFull.java:55`；`frontend/src/components/editor/index.vue:164-171,570-629,1064-1094`；`frontend/src/services/socket.js:23-24,157-167,188-213,260-285`；`DsLanguageService.java:108-145`；`SplitStrategyCenter.java:36-58`。检索未发现语言服务队列/并发专项测试；仅桌面检查，未发送批量请求、运行压力测试、启动服务或读取运行指标。

## F-250 [P2 确认补全SQL失真] MySQL/PG特殊标识符直接裸插入，PG大小写不同对象还会被合并

- 执行链：对象补全把元数据名称原样写入`label`和`insertText`，函数仅追加`()`；列补全同样把`RdbColumn.name`原样写入。补全方言接口只有识别/去引号能力，没有按方言生成可执行标识符的契约，尽管既有`AbstractDialect.fmtName(true,...)`能正确承担引用。PostgreSQL元数据从`pg_class.relname`和`pg_attribute.attname`原样读取，转换到`MetaObj/MetaCol`时不改变大小写。
- 最小场景：PG存在通过引号创建的表或列`"AccountID"`，选择补全后编辑器插入裸`AccountID`；PostgreSQL把它折叠为`accountid`，若只有前者则执行报不存在，若同时存在小写对象则SQL指向另一个对象。MySQL/PG名称含空格、关键字或引号时也需要各自反引号/双引号及内部转义，当前补全均直接插入原名，可能生成非法SQL或错误对象引用。
- 合并放大：后端`normalizeItems`用`kind + lower(label) + lower(insertText)`去重，PG合法并存的`accountid`与`"AccountID"`候选会折叠为一项并保留先出现者；前端又用`kind + label.toUpperCase()`二次合并。即使后端补齐正确引用文本，前端仅按显示标签仍可能覆盖其中一个候选。对象、列和函数/过程都受同一大小写身份假设影响。
- 影响与边界：用户选中提示可得到语法失败或引用错误对象的SQL；真正执行仍经过独立解析、权限、规则和确认链，不能据此称平台自动执行了错误变更。普通全小写PG名称和无需引用的常规MySQL名称不受影响；MySQL表名大小写还受部署参数影响，但空格/关键字等特殊名无需该前提。
- 测试盲区：现有补全脚本运行器把期望数组转换为纯`label`列表，实际也只序列化`CompletionItem.label`比较；资源文件中写出的`insertText`、`kind`和`icon`均未被断言。PG样例只有普通小写名称，不能发现引用和大小写身份问题。
- 建议：补全SPI返回显示名与方言化插入文本两个明确字段，按对象原始身份决定是否引用并正确转义内部引用符；去重键必须遵循目标数据库标识符等价规则，PG元数据原名按精确身份区分。前端合并使用后端稳定身份或`kind + insertText + scope`，不能统一大写label。函数重载还需保留签名/作用域，避免修复名称后仍合并重载项。
- 回归验收：PG裸小写、`"AccountID"`与`accountid`并存、关键字、空格、内嵌双引号、不同schema同名；MySQL关键字、空格、内嵌反引号及`lower_case_table_names`支持组合。分别验证表、视图、列、函数/过程候选的label、insertText、去重和选择后实际解析对象；测试必须断言完整`CompletionItem`，不能只比label。
- 依据：`ObjectCompletionStrategy.java:50-70,119-123`；`AbstractColumnCompletionStrategy.java:41-59`；`CompletionStrategyCenter.java:50-71`；`CompletionDialect.java:18-23`；`PostgreDialect.java:42-65`；`MySqlDialect.java:36-42,65-77`；`AbstractDialect.java:112-129`；`PgMetaProviderUtils.java:61-80,580-588`；`ConsoleMetaServiceImpl.java:110-129`；`frontend/src/components/editor/index.vue:1202-1230`；`CompletionTestRunner.java:44-76,92-100`；`tests/ds-test/.../completion/postgres/basic.txt`。仅静态核对，未创建特殊标识符、接受补全或执行SQL。

## F-251 [P2 确认限定名补全错位] 跨库/跨schema表引用丢弃限定层级，按当前作用域读取同名表列

- 执行链：补全分析器能把表引用拆成`catalog/schema/table/alias`并保存到`CompletionTableRef`；但其`tableName()`只返回最后一段table。`AbstractColumnCompletionStrategy.parseTableRefs`随后仅保存这个值，调用`fetchTableColumns`时仍传请求最初的`levelsParam`。真实元数据服务按这些当前catalog/schema levels和裸tableName读取对象，SQL文本中的显式限定层级不再参与查询。
- 最小场景：当前PG schema为`public`，`public.orders`与`archive.orders`列集合不同；输入`SELECT a.| FROM archive.orders a`时，分析器已识别`schema=archive, table=orders`，但最终读取`public.orders`列并作为`a.`候选返回。MySQL当前库与显式`other_db.orders`同名时同理。当前作用域没有同名表时则取不到对象，补全中心捕获运行时异常并降级为空列表。
- 影响与边界：补全候选可能遗漏真实列、展示另一个对象列并在选择后生成无效SQL；若同名列都存在，提示看似成功但仍不能证明来自目标对象。该问题本身不是跨schema数据读取授权绕过：当前实现反而按当前levels取元数据；F-248另行覆盖列元数据缺少用户资源鉴权，修复授权时必须使用完整真实对象身份，不能沿用这里的裸表名。
- 测试盲区：`VirtualMetaService.fetchTableColumns`本身支持解析传入的点分限定名，但生产策略从未把`CompletionTableRef`的完整层级传给它；现有MySQL/PG基础补全脚本只覆盖当前作用域裸表名。因此mock具备能力不能证明调用方传参正确。
- 建议：列补全以结构化对象身份传递catalog/schema/table及每段quoted语义，不再重新拼接不透明字符串；显式层级覆盖当前levels，未指定层级才按会话默认值解析。元数据读取、权限校验、候选label和insertText必须消费同一个已解析身份。
- 回归验收：MySQL当前库/其他库同名和仅其他库存在；PG当前schema/其他schema同名、search_path多schema、带引号点号/大小写名称；覆盖裸表、完整限定名、别名、多表join和不存在对象。返回列只能来自SQL实际目标，授权检查也绑定同一完整身份。
- 依据：`CompletionAnalyzer.java:299-327,388-477`；`CompletionTableRef.java:13-22`；`AbstractColumnCompletionStrategy.java:35-46,72-93`；`ConsoleMetaServiceImpl.java:65-83`；`PgMetaProviderDm.java:463-487,490-528`；`VirtualMetaService.java:89-101,141-155`；MySQL/PG `language/completion/basic.txt`现有样例。仅桌面检查，未读取真实跨库/schema元数据或发送补全请求。

## F-252 [P2 确认权限诊断漏报] 编辑器表权限语义校验把“无可见对象/查询失败”解释为无需校验

- 执行链：MySQL和PG校验中心在语法检查后注册`TablePermissionValidateStrategy`。正常WebSocket请求不设置`options.allowedTables`，策略主要调用受权限过滤的`MetaService.cachedObjectNames`取得当前作用域可见对象。若结果为空，`knownTables`返回空集合；循环仅在`knownTables`非空时报告“Unknown or inaccessible”，随后又因`allowedTables`为空直接继续，所以引用任意表都无权限诊断。元数据/授权查询抛`RuntimeException`时也被捕获成同一个空集合，故瞬时故障同样静默无提示。
- 最小场景一：子账号有工作台角色但在当前库/schema没有任何表QUERY授权，输入`SELECT * FROM secret_table`；授权过滤返回空对象列表，编辑器不显示原本设计的不可访问表错误。最小场景二：用户有部分可见对象，但元数据缓存/RPC/权限读取异常，异常被吞后所有表诊断消失。服务端仍将响应标记成功并返回空diagnostics，而非UNKNOWN或服务错误。
- 对象身份问题：行为分析给出完整`objectPath`，策略只按`/`拆分并取最后一个非空节点，再统一小写比较；catalog/schema被丢弃，PG quoted大小写也被折叠。当前schema存在已授权`t`时，SQL引用另一schema同名`t`可被误判为已知可访问；与F-251的列补全作用域错位属于不同消费者，但修复都需要结构化身份。
- 影响与边界：这是编辑器红线/语义提示漏报，执行按钮不读取Monaco marker，实际查询仍走独立SQL分析和权限门禁；不能称该策略本身放行执行或实现了工单预检。反过来，当至少有一个可见对象且元数据正常时，未知裸表可被提示，现有语法错误也仍会优先返回。
- 客户端输入边界：`allowedTables`来自反序列化请求options，当前前端不发送；即使协议客户端自行声明允许表，也只影响自己的诊断结果，不能当授权依据。修复不能简单信任该客户端字段，应由服务端权威权限计算生成可访问对象集合及状态。
- 建议：元数据结果采用`SUCCESS_EMPTY/FAILED/UNAVAILABLE`等可区分状态；成功空集合意味着所有解析到的表均不可访问，失败则返回明确UNKNOWN/服务诊断，不能等价PASS。比较键包含数据源、catalog/schema、对象类型、精确名称及方言quoted语义，并直接复用权威资源授权判断。若定位为纯提示，名称和文案也应避免让用户误认为它是执行前安全门禁。
- 回归验收：零授权、单表授权、全局授权、未来/过期授权、元数据空库、RPC异常、权限服务异常；MySQL跨库同名、PG跨schema同名和quoted大小写；分别验证编辑器diagnostics与真实执行门禁。失败/不可判定必须可见且不得显示为PASS，恢复后诊断可自动收敛；语法错误优先级保持。
- 依据：`MyValidateStrategyCenter.java:25-30`；`PgValidateStrategyCenter.java:25-30`；`ValidateStrategyCenter.java:32-66`；`TablePermissionValidateStrategy.java:42-71,74-128,130-178`；`AbstractRequest.java:46-50`；`ConsoleLanguageService.java:190-217,290-298`；`ConsoleMetaServiceImpl.java:87-107`；`frontend/src/components/editor/index.vue:173-229,304-317`；`SqlViewer.vue:343-428`。检索未发现语言validate专项测试资源；仅桌面检查，未修改授权、触发RPC故障、发送校验或执行SQL。

## F-253 [P2 确认异步诊断串页] 旧校验错误响应可清空新版本或新页签的SQL诊断

- 执行链：`validateSql`在请求开始时保存当前Monaco model和`versionId`，但只在全部SQL片段处理完成后才检查model是否销毁或版本是否变化。某个片段收到`success != true`或`resultType=Message`时，会在版本检查之前直接调用`applyBackendDiagnostics([])`并返回；该方法也不接收请求发出时的model，而是重新读取`this.monacoEditor.getModel()`并清空这个当前模型的marker。页签切换由同一组件实例的`currentTab.key` watcher调用`init()`重建编辑器，因此旧请求晚到时可操作新页签模型。
- 最小场景一：错误SQL发出校验请求后，用户继续输入并由较新的请求产生诊断；旧请求随后返回限流、插件异常等失败状态，直接清空当前新版本诊断。最小场景二：页签A请求在途时切换到含错误SQL的页签B，A的失败/Message响应晚到，清除B的诊断。正常成功响应最终会经过旧model销毁/版本变化检查，问题集中在提前返回的错误分支；网络异常`catch`仅继续循环，本身不立即清marker。
- 影响与边界：页面可能暂时把当前错误SQL显示成没有红线，直到下一次校验恢复；语言服务错误提示仍可能显示，但提示与当前页签不一定对应。Monaco marker不参与运行按钮门禁，实际执行还有独立权限、规则和确认链，因此不把该竞态描述成绕过SQL执行预检或审批。
- 建议：为每次校验生成包含tab/model URI、model实例、version和请求代次的不可变上下文；任何成功、失败、Message、异常和清空动作在提交UI前都验证上下文仍是当前请求。`applyBackendDiagnostics`显式接收目标model且只允许当前代次写入；切换/销毁页签时取消或失效全部旧请求。错误提示也应绑定请求上下文，避免旧页签错误覆盖当前提示。
- 回归验收：同一页签快速修改形成成功/失败交错，A/B页签快速切换，旧请求在新诊断前后返回，模型销毁、WebSocket超时、限流和服务Message；最终marker及错误提示只能来自当前页签当前版本，旧响应不清空也不覆盖新状态。扩展现有`SSS-REPEAT-01`和`SSS-LIFECYCLE-01`，明确注入失败响应而非只验证成功切分结果。
- 依据：`frontend/src/components/editor/index.vue:173-229,304-317,1120-1139,1540-1546`；`frontend/src/services/socket.js:260-285`；`tests/frontend/sql/sql_statement_selection.md:88-112`。仅静态异步时序检查，未操作页签、注入延迟/失败响应或运行浏览器测试。

## F-254 [P2 确认语言协议无终态] 上下文解析和请求反序列化异常只写日志，客户端等待超时

- 执行链：`WsChannelStore`已把WebSocket消息解析为`WsLanguageFO`并填入认证用户、channel和requestId后调用语言服务；`offerLanguageRequest`却在自身`try/catch`之外先执行`createLanguageCtx(fo)`和`parseRequest(fo,ctx,request)`。前者调用`parseLevels`，当levels为null、少于两段、超过插件层级定义或数据源/插件异常时可抛出；后者读取languageType、按其请求类反序列化并强制转换，也可能抛出。异常一路回到`WsChannel.handleMessage`的通用catch后只记录日志，不通过`WS_RES_LANGUAGE`向原requestId发送失败结果。
- 最小场景：已登录且具有工作台角色的客户端发送带有效requestId但缺失/过短levels的语言请求；服务端在`createLanguageCtx`中抛异常，连接未必关闭，也没有该requestId的响应。正常前端的`requestWebSocket`只能在默认5秒计时结束后删除pending项并报超时。页面或插件升级期间层级协议错位、已删数据源及构造异常请求都可触发，不要求匿名访问或数据库连接成功。
- 边界：认证和角色检查仍先执行，SQL文本大小检查也存在；正常页面通常生成合法levels，故这是错误反馈、可观测性和协议完整性缺陷，不直接构成SQL越权。更早发生、尚未可靠解析出requestId的非法JSON不能保证按请求回包；本项要求的是已经取得可关联requestId后的路径。修复时还需注意若未来调整到计数获取之后，所有失败分支必须恰好释放一次。
- 建议：把上下文构造、类型分派、反序列化、容量获取和任务提交纳入统一终态边界；一旦能取得requestId，每个请求恰好返回一个成功、业务失败或协议失败终态。为非法levels、未知/空languageType和字段类型错误返回稳定错误码，日志保留用户、channel、requestId和异常栈但不回显敏感SQL。客户端可保留超时兜底，但不能以超时替代服务端错误协议。
- 回归验收：null/空/一段/过长levels、已删数据源、缺插件、空/未知languageType、COMPLETE/VALIDATE/SPLIT请求体字段类型错误及正常请求；每个已识别requestId在超时前只收到一个终态，连接可继续处理后续正常请求，计数无泄漏/负数，日志可按requestId定位且响应不泄露内部异常。
- 依据：`WsChannelStore.java:69-102`；`ConsoleLanguageService.java:93-140,164-217`；`DmDsConfigServiceImpl.java:290-329`；`WsChannel.java:146-169`；`frontend/src/services/socket.js:260-285`。仅桌面协议检查，未发送畸形WebSocket请求、删除数据源、制造插件异常或等待真实超时。

## F-255 [P1 确认诊断对象授权遗漏] 会话、锁和空间接口只校验租户归属，子账号可诊断并终止未授权数据源

- 执行链：会话、锁分析、空间统计控制器分别只要求`DM_SESSION_READ/KILL`、`DM_LOCK_READ`、`DM_SPACE_READ`角色标签；这些标签均为`usedOfRole=true`的普通角色权限，可配置到自定义角色。三个服务的`listInstances`都按`puid`调用`listByOwner`并完全不使用传入的当前`uid`，详情入口的`requireOwnedSupportedDs`也只按`puid + dsId`验证租户、生命周期和方言白名单。随后诊断器直接使用平台保存的数据源凭据连接数据库，没有调用现有`DmResAuthService.listResByUser(uid,DataSource)`或目标资源权限检查。
- 最小场景：同一主账号下有数据源A/B，子账号U只有A的QUERY对象授权，但其自定义角色含`DM_SESSION_READ`。U的实例下拉仍返回A/B，提交B的dsId可读取B当前会话的数据库用户、来源主机、库名和活动SQL；若角色再含`DM_SESSION_KILL`并通过操作密码检查，可调用kill终止B上任一未被保护矩阵排除的会话。`DM_LOCK_READ`会同样暴露B的等待/阻塞SQL、事务和最近死锁内容，`DM_SPACE_READ`会返回B的库/schema/表名称及容量统计。
- 影响与边界：限制在同一`puid`租户，跨租户dsId会按不存在拒绝；还需要管理员为角色授予相应诊断标签，kill另受操作密码、系统/复制/平台自身保护及数据库账号权限限制，不是普通无权限用户或匿名访问。但角色授权和数据对象授权是平台两套独立维度，当前实现让一个功能标签隐式扩大为租户内全数据源读取/写操作，且会话复测文档明确期望实例列表为“当前账号权限∩白名单”。
- 建议：先明确并固化诊断标签的作用域契约。若应遵循对象授权，实例列表与每个详情/kill入口都用当前uid过滤并服务端复核有效数据源权限；会话/锁中的SQL文本至少要求目标数据源可见，kill应要求独立的诊断操作权限与目标数据源授权。若产品确实定义为租户级运维总权，则角色页面、二次确认和文档必须明确“可查看/终止本租户全部数据源”，并限制只有不可下放的系统角色可持有，不能作为看似普通的自定义角色标签。
- 回归验收：主账号、内置DBA/Admin、自定义角色分别组合无数据授权、仅A授权、A过期/未来授权、全局授权；实例列表、直接构造B的list/overview/databases/tables/kill请求均遵循同一契约。MySQL/PG分别验证活动SQL、锁事务、空间元数据和kill；越界请求不得建立worker数据库会话，kill不得产生数据库副作用或成功审计。
- 依据：`SessionManageController.java:67-92`；`SessionManageServiceImpl.java:143-178,196-227,455-468`；`LockAnalysisController.java:62-79`；`LockAnalysisServiceImpl.java:160-202,521-534`；`SpaceController.java:63-88`；`SpaceServiceImpl.java:139-181,193-212,329-343`；`SecRoleAuthLabel.java:247-260`；对照`DmResAuthServiceImpl.java:65-114`、`BrowseController.java:91-121`、`DsQueryEditorServiceImpl.java:195-218`；`tests/frontend/session/session_manage.md:17,68`。仅静态权限链检查，未配置角色、读取诊断数据或终止会话。

## F-256 [P2 确认诊断快照回退] 同一目标的并发刷新无请求代次，旧会话/锁/空间结果可覆盖新快照

- 执行链：会话页`loadSessions`只冻结并复核`dsId`，锁分析页`loadOverview`同样只复核`dsId`；手动刷新、10秒自动轮询及会话kill后的刷新可对同一实例并发，任一响应只要实例未切换就直接覆盖全部状态，没有请求序号、取消或“最后发起请求胜出”规则。空间页的数据库列表只复核dsId，表列表只复核dsId+dbName，同一目标快速重复刷新也存在相同顺序问题；其loading布尔值还会由先返回的请求提前清除。
- 最小场景：会话快照A先发出并读到待终止会话，kill成功后快照B发出并先返回已删除状态；A随后晚到，页面重新显示已被终止的旧会话，用户再次操作只会收到不存在错误。锁分析中旧等待/事务/partialErrors可覆盖已经解除后的新状态；空间统计中旧库表容量或旧库清单可覆盖较新结果。跨数据源/数据库切换已有键比较保护，本项只针对键相同的多请求乱序。
- 影响与边界：这是页面展示与操作依据陈旧，不改变服务端最终数据库状态，也不绕过后端kill重查、权限或保护矩阵；下一次成功刷新可恢复。正常网络和10秒间隔降低会话/锁请求重叠概率，但慢查询接近或超过轮询周期、手动刷新以及kill后立即刷新均是产品内置可达路径。空间页无自动轮询，需用户快速重复刷新或网络重排。
- 建议：每个数据集合维护单调请求代次或AbortController，只有当前目标最新一次发起的请求能提交数据和loading状态；kill成功后的强制刷新应使此前所有列表请求失效。若产品希望按完成顺序展示，应至少携带服务端snapshot时间并拒绝倒退。自动轮询在前一请求未完成时可跳过或取消，避免并发堆积。
- 回归验收：同一MySQL/PG实例注入A慢/B快及A快/B慢响应，覆盖手动刷新+自动轮询、kill成功刷新、锁解除、partialErrors恢复；空间页覆盖库/表同键重复刷新及库消失。最终界面只保留最新请求或最新snapshot，旧响应不回退数据、提示、分页和loading；跨实例/库已有丢弃行为不退化。
- 依据：`frontend/src/views/session/index.vue:343-385,427-445`；`frontend/src/views/lockAnalysis/index.vue:341-400`；`frontend/src/views/space/index.vue:345-428`；`tests/frontend/session/session_manage.md`、`tests/frontend/lock/lock_analysis.md`、`tests/frontend/space/space_usage.md`。仅静态异步时序检查，未注入网络延迟、运行自动轮询、kill或浏览器复测。

## F-257 [P2 确认PG锁分析自污染] 活动事务查询把本次诊断短会话自身作为业务事务返回

- 执行链：PostgreSQL锁分析通过一个新建短会话执行`SQL_PG_LOCK_WAITS`后，再执行`SQL_PG_TRX`。后者查询整个`pg_stat_activity`，条件只有`xact_start IS NOT NULL AND backend_type='client backend'`，没有排除`pg_backend_pid()`。PostgreSQL执行这条SELECT时，本诊断backend正处在当前事务中，`xact_start`非空，且普通JDBC连接的backend_type正是`client backend`，因此查询结果必然包含自身；映射和前端没有再过滤。
- 可见结果：即使目标实例没有用户长事务，PG事务表也至少可能出现一行threadPid为诊断连接PID、state为active、query文本就是查询`pg_stat_activity`的内部诊断SQL、duration接近0。自动刷新每次创建新session，伪事务PID还会变化；这会污染事务数量、列表和用户对当前数据库活动的判断，但该连接在请求结束后仍会由finally关闭，不是永久事务泄漏。
- 边界：MySQL分支查询`information_schema.innodb_trx`时，普通只读诊断SELECT通常不会以同样方式形成InnoDB事务行，本项限定PostgreSQL。已有PG测试直接用预制结果验证映射与SQL分派，没有真实执行SQL，因此无法发现查询自身被数据库返回。
- 建议：SQL显式加入`a.pid <> pg_backend_pid()`，并明确是否还要排除平台其他短会话或只展示超过阈值/特定state的事务；若产品展示的是“所有当前事务”而非“长事务”，页面名称和阈值提示需一致。诊断自身过滤应在服务端查询层完成，不能依赖前端识别SQL文本。
- 回归验收：PG空闲实例、单个真实idle in transaction、长查询、自动刷新和并发多个诊断请求；结果不包含各自`pg_backend_pid()`，真实事务PID/state/query/duration保持准确。MySQL事务列表不退化，短会话最终均释放。
- 依据：`LockAnalysisServiceImpl.java:131-139,190-202,242-252,338-355`；`OpsDiagnosticExecutor.java:105-147`；`LockAnalysisServiceImplTest.java:253-271,349-392`。PostgreSQL 15文档定义当前查询作为事务首条语句时`xact_start=query_start`；仅桌面检查，未连接PG或执行诊断SQL。

## F-258 [P2 条件性PG空间功能阻断] 任一非模板库无CONNECT权限会让整个实例库容量快照失败

- 执行链：PG库级空间SQL扫描全部`pg_database`非模板库，并对每行无条件调用`pg_database_size(d.oid)`；服务注释和测试断言却认为该函数可从任意连接无目标库权限调用。PostgreSQL 15实际要求调用者对指定数据库具有CONNECT权限，或属于`pg_read_all_stats`。只要实例存在一个已撤销PUBLIC CONNECT且数据源账号也未单独获权的非模板库，函数抛权限错误，单条SELECT整体失败；`executeStatement`随后把整个`/databases`请求转为错误，没有返回其他可访问库。
- 最小场景：实例有正常可见库`app`和隔离库`finance`，对PUBLIC撤销`finance`的CONNECT，平台数据源账号只能连接默认库且无`pg_read_all_stats`。空间页选择该实例后，虽然`app`容量可合法读取，列表仍整体报错，无法进入任何库的表级钻取。默认PUBLIC通常拥有CONNECT，因此需要显式收紧权限的部署才触发；云数据库和隔离实例中该配置并不异常。
- 影响与边界：这是PG空间统计可用性/部分结果契约问题，不是绕过CONNECT进入目标库；表级接口连接指定数据库时仍应在无CONNECT时拒绝。F-255另行覆盖平台当前uid对象授权，本项是数据库账号自身对实例内各库权限不齐时的方言兼容问题。
- 建议：库级SQL先用`has_database_privilege(d.oid,'CONNECT')`或账号是否具统计角色决定可测范围，并设计明确的部分结果：可读取库返回精确容量，无权限库标记unavailable/permission reason或按产品约定隐藏；不能让一库失败抹掉全部快照。若产品要求实例级统计账号必须有`pg_read_all_stats`，连接测试/配置页应预检并给出可执行授权指引。
- 回归验收：PG默认PUBLIC CONNECT、单库撤权、多库混合、账号获单库CONNECT、`pg_read_all_stats`、目标库随后撤权；库级列表对可访问项稳定返回且明确表达不可访问项，表级连接仍严格受CONNECT控制。测试需要真实PG权限矩阵，不能只mock预制ResultList或检查SQL字符串。
- 依据：`SpaceServiceImpl.java:69-79,109-115,168-186,269-282`；`SpaceServiceImplTest.java:263-294,446-469`；`tests/frontend/space/space_usage.md:20,68-72,124`；PostgreSQL 15 `pg_database_size(name|oid)`官方契约要求目标库CONNECT或`pg_read_all_stats`。仅静态代码与官方契约核对，未修改PG权限或执行容量查询。

## F-259 [P1 确认审计可靠性缺口] 公共操作审计吞掉落库失败，高风险动作仍返回成功且无可查询记录

- 执行链：约60余个生产调用点通过`logAndAddOperationAudit`写账号、权限、数据源、治理和运维操作。公共`logOperation`把用户查询、审计对象构造、JSON处理和`addOperationAudit`全部包在`try/catch`中；底层insert异常先被包装成`RuntimeException`，随即又在外层只记应用日志并吞掉，四个公开重载均返回void且不给调用者失败结果。部分调用处注释还明确依赖“audit never throws”。
- 最小场景：会话kill已在数据库成功终止目标连接，controller随后写`KILL_DB_SESSION`；此时平台运行库短暂不可写或审计insert失败，公共sink仅写错误日志，controller继续返回success。审计页没有该不可逆动作记录。相同根因覆盖权限组/个人授权、账号与MFA相关管理、数据源配置、生产治理override、gh-ost和分批拒绝等调用，实际影响取决于每个动作是在业务事务内、事务后还是外部副作用后调用。
- 边界与去重：应用日志可能保留一条错误及部分JSON，但它不是按租户可查询、可保留和可验真的操作审计；不能当合规补偿。`getResourceName`在进入`logOperation`前抛空指针造成接口报错的F-237/F-244是另一边界，本项针对进入公共sink后的静默丢失。SQL执行审计使用另一套worker通知/缓存机制，F-206～F-208等问题不并入本项。
- 影响：管理员和审计人员无法证明高风险动作是否发生、由谁发起及作用对象；调用方和自动化也无法感知审计缺失并进入补偿。对先发生的数据库kill、外部工具或已提交业务事务，仅把异常重新抛给用户会制造“动作已成功但响应失败”的二次不一致，不能作为完整修复。
- 建议：按动作类型建立可靠审计契约。与平台库同事务的变更使用同事务outbox/审计行保证原子提交；外部副作用先持久化意图和唯一操作ID，再执行并以幂等终态更新，失败可重试并暴露`AUDIT_PENDING/FAILED`告警。审计sink不得无观测吞错，需有重试队列、死信、指标和管理员告警；敏感对象在写应用日志前继续执行统一脱敏。对于登录失败等高频事件可定义独立降级策略，但不能无差别套用到高风险写操作。
- 回归验收：对会话kill、权限授予/撤销、账号禁用/MFA、数据源配置、生产override、gh-ost控制各注入用户查询失败、资源名读取失败、JSON序列化失败和审计insert失败；验证业务副作用、接口状态、可查询审计/outbox、重试和告警遵循各自契约，重试不重复业务动作或审计行。平台重启、数据库短暂不可用和死信恢复后审计最终收敛，敏感字段不进入错误日志。
- 依据：`RdpOpAuditServiceImpl.java:186-199,233-322`；`SessionManageController.java:83-92`；`PermissionGroupController.java:70-173`；`RdpResAuthController.java:144-173`；`RdpUserController`与`RdpUserManagerController`各操作审计调用；`GhostController.java:160-176`；`GovRouteOverrideServiceImpl.java:160-178,229-249`；`DmlBatchRejectTrailService.java:95-125`。检索未发现审计insert失败后的可靠补偿测试；仅桌面检查，未注入平台库故障或执行任何高风险动作。

## F-260 [P2 确认慢SQL排序失效] 表格监听错误事件且采用错误参数契约，服务端全量排序不会触发

- 执行链：慢SQL页给View UI Plus `Table`绑定`@change="handleTableChange"`，处理器又按Ant Design Table的`pagination, filters, sorter`三参数读取`sorter.field/order`。当前依赖`view-ui-plus 1.3.19`的Table声明并发出的排序事件只有`on-sort-change`，载荷为单个`{ column, key, order }`；同仓会话、锁和空间页面也均按该真实契约监听。点击慢SQL列头不会调用`handleTableChange`，因此`sortBy/orderBy`不更新，也不会重新请求DBbrain。
- 可见结果：列配置使用`sorter: true`，组件仍可能只对当前页已有数组做本地排序，使用户误以为功能生效；但后端分页查询继续沿用默认`ExecTimes DESC`，翻页或重新查询后全局顺序与列头状态不一致。`defaultSortOrder: 'descend'`也是另一套组件取值，View UI Plus实际排序状态使用`asc/desc/normal`，进一步不能证明默认箭头与服务端参数一致。
- 边界：默认执行次数降序查询本身仍可工作，分页、过滤接口也不因此失效；缺陷集中在用户主动切换执行次数、总耗时、锁等待、扫描行数和返回行数排序。现有复测文档只要求观察行序变化，若当前页本地排序恰好变化，无法发现Network请求未发出及跨页全局顺序错误。
- 建议：改用`@on-sort-change`及单参数`{ key, order }`契约；服务端排序列应配置为`sortable: 'custom'`，避免当前页本地排序与远端全量排序同时发生。将`key`映射到后端白名单，明确`normal`时回退默认排序，并让列头状态与`sortBy/orderBy`保持单一来源。
- 回归验收：逐一切换五个可排序列的升序、降序和取消排序，断言每次请求的`sortBy/orderBy`、当前页顺序、跨页边界及返回页面后的箭头一致；同时验证快速连续点击的旧响应不会覆盖最终排序（与F-261共同验收）。浏览器测试必须检查Network参数和至少两页全局顺序，不能只看第一页行发生变化。
- 依据：`frontend/src/views/slowSql/index.vue:55-64,182-205,284-303`；`frontend/node_modules/view-ui-plus/src/components/table/table.vue:167,1174-1190`；对照`frontend/src/views/session/index.vue:71`、`lockAnalysis/index.vue:51`、`space/index.vue:73,101`；`tests/frontend/sql/slow_sql_access.md:48-58`。仅静态组件契约检查，未点击列头、发起DBbrain请求或运行浏览器测试。

## F-261 [P2 确认慢SQL上下文串用] 切换实例保留旧行，优化建议会把旧实例SQL提交给新实例

- 执行链：`handleDsChange`只清空快捷时间，不清空`topSqlRows/totalCount`、不关闭建议弹窗，也不使在途请求失效。列表响应提交前没有校验请求发出时的dsId、时间窗、过滤、页码和排序仍是当前上下文；返回行VO也不携带来源dsId。`handleAdvice(row)`最终使用点击时的`this.selectedDsId`，却从所点击的旧row读取`sqlTemplate/schema`，同样没有请求代次或目标复核。
- 最小场景：先查询实例A得到慢SQL行，随后下拉切换到实例B；A的旧列表仍显示，用户无需重新查询即可点击其中一行的“优化建议”。请求由此携带`dsId=B`和来自A的SQL模板/schema发送给后端及B映射的DBbrain实例，得到无关建议、上游错误或把A的查询文本置于错误的云实例分析上下文。若A列表请求在切换后才返回，同样会重新填充旧行；连续点击两行或切换实例时，较早建议响应也能覆盖较新的弹窗内容。
- 影响与边界：这不是F-02记录的后端租户/数据源授权缺失；即使A、B均为当前租户合法实例，页面也会把来源与目标拼错。上游是否保存或如何处理不匹配SQL取决于DBbrain契约，不能据此断言跨租户泄密；已确认的是请求目标错误、建议结果不可信，以及SQL模板被发送到非其来源的实例上下文。单一实例、不切换且请求严格串行时不触发。
- 建议：实例变化时原子清空列表、总数、分页和建议状态，并取消或失效全部旧列表/建议请求；每次请求冻结完整查询快照并分配单调代次，只有当前代次可提交数据/loading。列表行或页面快照需保留可信来源dsId，建议请求使用该冻结来源并在发送前确认仍与当前上下文一致；弹窗按单次建议请求隔离状态，避免全表按钮共用一个loading造成误导。
- 回归验收：A查询完成后切B、A请求在切B前后晚到、B查询先返回而A后返回、A/B往返切换，以及同一实例快速改变时间/过滤/页码/排序；旧行必须立即不可操作且旧响应不得恢复。连续点击两行并注入前慢后快/前快后慢响应，弹窗只能显示最后一次当前上下文建议；Network断言每个建议的dsId、SQL和schema来自同一冻结快照，loading也不能由旧请求提前清除。
- 依据：`frontend/src/views/slowSql/index.vue:158-175,219-230,256-330`；`SlowSqlTopRowVO.java:9-37`；`tests/frontend/sql/slow_sql_access.md:46-69`。仅静态状态与异步时序检查，未切换真实实例、发送SQL模板、调用DBbrain或运行浏览器测试。

## F-262 [P1 条件性脱敏绕过] 大小写不同的结果列标签按名称取值，敏感值可用非敏感列元数据再次输出

- 执行链：查询分析会拒绝血缘结果中完全相同的列名，但用普通`HashSet<String>`判重，大小写不同的`x`/`X`可同时进入`QueryRequest.columnList`。worker又把JDBC结果元数据按显示列名放入大小写敏感的`LinkedHashMap`，随后每一列不是按`ColMetaData.index`取值，而是把显示名传给`ResultSet.getXxx(String)`。当前MySQL Connector/J的列标签索引是`CASE_INSENSITIVE_ORDER`，PostgreSQL JDBC默认`disableColumnSanitiser=false`时也把标签小写后建索引；两个标签最终都解析到第一个匹配位置。
- 最小场景：查询返回第一列敏感字段并别名为`x`，第二列普通字段别名为`X`。血缘和worker元数据保留两个位置，但行读取实际得到`[第一列值, 第一列值]`。脱敏服务再按位置使用`x`的敏感来源元数据和`X`的普通来源元数据：前一副本被掩码，后一副本按非敏感列规则保留原文，于是同一敏感值可在第二列泄露。反向排列可能造成错误过度脱敏或错误值展示；即使没有脱敏规则，结果值也与数据库真实第二列不一致。
- 边界：精确同名标签会在正常SQL分析路径被现有错误“请使用as区分”阻断，本项要求大小写不同但驱动按标签不区分大小写的合法结果。PG双引号别名可明确保留大小写；MySQL结果别名也由驱动按不区分大小写索引。若查询不经过平台分析、血缘插件缺失或解析降级，普通同名结果还可能触发更宽问题，修复验收不能只依赖分析器拒绝。具有敏感原文权限的用户本就不启用value process，不构成额外泄露对象；风险针对需要脱敏的账号。
- 其他结果路径：实时结果的列头、行数组和缓存元数据都基于压缩/名称索引后的序列，错误会进入页面与结果文件；缓存分页重新脱敏时又把元数据数组按列名放回Map，仍有同类身份折叠。前端将行数组按`columnList`组装对象，不能恢复已经在worker读错的第二列。
- 建议：结果管道从JDBC边界到页面/缓存统一使用稳定列位置或独立columnId，读取必须调用`ResultSet.getXxx(int index)`；显示标签仅用于展示，不能作为取值、脱敏、缓存或列配置身份。判重和列配置需按数据库/驱动真实标签语义统一规范化，或允许重复显示名但以位置绑定完整来源元数据。脱敏必须fail closed：元数据数量、行值数量、配置数量或位置身份不一致时拒绝返回，不能猜测匹配。
- 回归验收：MySQL/PG分别覆盖`x/x`、`x/X`、PG双引号大小写、两个表同名列、表达式别名和三列碰撞；排列敏感→普通、普通→敏感、两列均敏感及用户具有/不具有原文权限。断言列数、每个位置真实值、来源元数据、实时掩码、PAGINATED缓存读取、导出和长字段读取完全一致；任何碰撞不得产生未掩码副本。测试需使用真实驱动ResultSet或等价行为，不能用按名称返回独立值的理想化mock。
- 依据：`QueryAnalysisServiceImpl.java:324-347,409-435`；`DefaultRdbSession.java:496-518,598-606`；`ImplResultSetMetaBuild.java:101-134`；`ImplResultSetRowsBuild.java:70-84,111-143,307-329`；`RowStorage.java:83-137`；`SecValueProcessServiceProvider.java:90-147`；`ResultSetRServiceProvider.java:323-354`；当前依赖MySQL Connector/J 9.6.0 `DefaultColumnDefinition.buildIndexMapping/findColumn`及PostgreSQL JDBC 42.7.10 `PgResultSet.createColumnNameIndexMap/findColumnIndex`。仅静态源码与依赖字节码核对，未读取真实敏感数据、连接数据库或执行查询。

## F-263 [P1 条件性结果未知/重复执行] Open API 同步查询超时只结束HTTP等待，已提交批次仍在后台继续执行

- 执行链：`QueryApi.syncQuery()`把请求转换为固定`autoCommit=true`、`ReceiveMode.PAGE_FULL`的控制台查询，调用`offerQueryRequest()`后仅对本地`CgFuture`等待54秒。`TimeoutException`和`InterruptedException`分支直接返回错误信封，没有调用`cancelQuery`/`closeSession`，也没有把超时状态传播给`ConsoleQueryService`。异步准备、worker批次执行和结果轮询均不依赖该HTTP future，`applyMessageResult()`只在future已经完成时丢弃消息；一次`get(timeout)`超时本身不会完成future，所以后台仍继续收集结果，直至正常终态才关闭自动提交session。
- 可达场景：接口明确允许分号分隔的多条SQL，并复用控制台每条语句30秒的Statement timeout，而54秒只是整个HTTP等待上限。前两条慢语句可占满等待窗口，排在后面的`INSERT/UPDATE/DELETE`仍留在worker同一批次队列中；调用方已收到“Query timeout”后，这些语句仍会开始并以auto-commit提交。即使只有一条语句，排队、解析、规则检查和结果读取也不受54秒统一deadline约束，超时响应不能证明数据库操作已停止。
- 影响与边界：这是“调用结果未知”而不是每次超时都泄漏session；正常后台终态会由`waitResultDown()`关闭会话，Statement自身也通常受30秒执行超时约束。但API没有返回可查询的operation/query ID，也没有幂等键或恢复接口，自动化在超时后按常规策略重试整段SQL，可能重复已经提交的前序DML，并与仍在执行的旧批次并发。文档已明确记载“超时返回错误信封，不中断服务端会话”，因此这是当前公开契约的高风险能力缺口，不是仅靠客户端误用才触发。
- 额外终态：请求线程被中断时同样不取消后台操作，catch也没有恢复线程中断标志；若后台结果轮询再进入F-37的异常丢任务路径，会话只能依赖worker idle回收，默认约300秒，console session行也未见由worker idle事件反向删除。该组合风险不作为本项必然结果。
- 建议：为Open API建立请求级绝对deadline和持久operation ID；超时/断连时停止接收新语句、取消当前语句并关闭自动提交session，同时明确返回`CANCELLED`、`FAILED`或`OUTCOME_UNKNOWN`，不能把本地future超时等同执行超时。写操作要求调用方幂等键并持久化请求摘要/终态，重复请求返回同一结果或拒绝冲突；若产品只定位查询接口，则在服务端只允许只读语句并拒绝DML/DDL/副作用类型。取消失败或提交结果未知必须可查询、可告警、可人工核对。
- 回归验收：MySQL/PG分别覆盖单条慢SELECT、慢结果读取、`慢SELECT;慢SELECT;INSERT`、前序DML已提交后超时、54秒边界前后、HTTP断连/线程中断和超时后相同幂等键重试；断言响应终态与worker/JDBC状态一致，超时后不启动后续语句，不残留session/console行/结果缓存，重复请求不重复写。再注入cancel失败、worker离线和commit结果未知，验证不会伪报确定失败或允许盲目重放。
- 依据：`QueryApi.java:72-119,132-200`；`DmConvertUtils.java:2285-2299`；`ConsoleQueryService.java:290-308,416-540,691-697,736-909`；`QueryTaskExecutor.java:115-148`；`SessionAgent.java:193-232,278-354`；`DmDsUtils.java:189-205,209-236`；`DefaultRdbSession.java:256-319`；`docs/reference/openapi-reference.cn.md:596-640`。仅静态生命周期和时序推演，未发送Open API请求、执行SQL、等待54秒或连接数据库。

## F-264 [P1 确认结果正确性缺陷] Open API 将多个结果集行混入一个数组，却只保留最后一组列定义

- 执行链：公开文档和SQL分析器允许一次`syncQuery`提交分号分隔的多条SQL；worker为每个SELECT产生独立`ResultSetMeta(resultId,columnList,columnType)`和一个或多个同resultId的`ResultSet`。但`DmApiQueryResultVO`只有单值`resultId/columnList/columnType/script/original/receiveMode/cacheFile/fetchCount`和一个`rows`列表。聚合器收到每个`QueryScript`和`ResultSetMeta`时覆盖这些单值字段，收到所有`ResultSet`时却对同一个`rows`持续`addAll`，没有按resultId/queryId分组，也不在切换meta时清行。
- 最小场景：提交`SELECT 1 AS a; SELECT 2 AS b`。第一组meta写`columnList=[a]`并追加值1，第二组meta覆盖成`columnList=[b]`并追加值2；最终响应表现为最后结果集的列`b`，但rows同时含第一组和第二组数据。若两组列数/类型不同，调用方会按错误schema解释前序行；`fetchCount`、`receiveCost`、`script`、`resultId`和缓存文件也仅代表最后一条/最后一个结果，而不是整个混合数组。
- 影响与边界：单个SELECT只有一个结果集时不触发；单条存储过程/驱动语句若返回多个结果集也可能进入同类边界，具体取决于当前`handleRs`遍历行为。DML update-count当前只形成文本消息，没有结构化逐语句结果，因此混合SELECT/DML也无法可靠对应每条SQL状态。错误不会被行对象自身修复：`ResultSetRow`只含rowId和data，不携带resultId/queryId，且不同结果集rowId都可从0重新开始。
- 建议：响应改为`statements[]/results[]`，每项携带稳定queryId、语句序号、原始/改写SQL、执行状态、错误、updateCount，以及`resultSets[]`中的resultId、列定义、rows/缓存引用；顶层只表达整个批次终态，禁止跨结果集混行。若暂不支持多结果，应在分析后明确拒绝多语句和多结果过程，不能文档允许后静默压扁。
- 回归验收：MySQL/PG覆盖两条不同列名SELECT、不同列数/类型、SELECT+DML+DML+SELECT、首条失败后后续执行、PAGINATED缓存结果、同语句多个JDBC结果、每组多页和空结果；逐项断言语句序号、queryId/resultId、列和值、计数、错误和缓存引用不串组。MCP调用与直接Open API必须得到同一结构化语义，不能靠解析本地化`msgList`恢复边界。
- 依据：`docs/reference/openapi-reference.cn.md:596-635`；`DmApiQueryResultVO.java:31-55`；`QueryApi.java:132-200`；`ConsoleQueryService.java:779-896`；`BuildResMsgUtils.java:93-129,157-186`；`WsResultSetMetaMsg.java:30-41`；`WsResultSetMsg.java:30-35`；`ResultSetRow.java:31-34`。静态消息序列与聚合逻辑可确定，未发送多语句请求或执行数据库查询。

## F-265 [P1 确认自动化终态误判] Open API 对规则拒绝和SQL执行失败仍返回成功信封且没有稳定失败字段

- 执行链：控制台查询协议用`MessageLevel.Error`表达语法分析、权限/规则、队列、建连和数据库执行错误，随后仍发送普通`Done`。`QueryApi.applyMessageResult()`遇到Done只完成future，不记录批次成功/失败；Message只作为`WsInfoResMsg`追加到`msgList`。`syncQuery()`只要在54秒内收到Done，就无条件调用`ResWebDataUtils.buildSuccess(r)`，得到`code="1", msg="request success"`。`DmApiQueryResultVO`没有`success/status/errorCode/failedStatement`字段。
- 最小场景：提交数据库会拒绝的SQL、无对象权限SQL、规则级FAILURE且未force、语法错误，或在查询队列已满时调用。以上路径均会产生Error消息+Done而不是让future异常完成，HTTP响应因此仍是成功信封；调用方若按公共`ResWebData.isSuccess()`或顶层code判断，会把“未执行/执行失败”当成成功。多语句中部分SQL失败时还缺逐语句状态，与F-264的结果身份压扁叠加后更难判断哪些副作用发生。
- 契约与MCP影响：Open API文档把超时、转换异常和非法queryType列为`code="0"`错误，但没有说明SQL业务失败需解析`msgList.entities[*].level`；消息文本还可能本地化，不能充当稳定机器错误码。当前MCP转发另受F-89签名不兼容阻断；该问题修复后，`ToolCallResult.fromText()`仍只把整个HTTP JSON包装成普通text content，没有`isError`字段或业务code解析，模型工具调用也会收到协议层成功结果。
- 边界：规则提示需要用户决定是否force时，可以把“需要确认”设计成非失败状态，但必须有稳定的`NEEDS_CONFIRMATION`终态；普通Info/Warn不应使整批失败。不能简单地“只要msgList非空就失败”，因为其中包含执行计数和阶段信息。需要由执行状态机产生结构化终态，而不是控制器按文案猜测。
- 建议：future完成值携带结构化批次状态，至少区分`SUCCEEDED/FAILED/REJECTED/NEEDS_CONFIRMATION/CANCELLED/OUTCOME_UNKNOWN`，并携带稳定错误码、失败语句序号/queryId及部分执行标志；顶层HTTP/业务信封与该终态采用一致规则。多语句按F-264返回逐语句状态。MCP adapter解析业务响应，将失败映射为标准tool error/`isError=true`，保留可读详情但不依赖本地化文本。
- 回归验收：MySQL/PG分别覆盖语法错误、对象权限拒绝、规则FAILURE/SUGGEST、队列满、建连失败、Statement错误、首条成功第二条失败、全部成功、Warn/Info、取消和结果未知；断言顶层code、批次状态、逐语句状态和副作用一致。MCP与直接Open API使用同一判定，自动化只在明确成功时推进，失败不因Done到达而转成功。
- 依据：`ConsoleQueryService.java:233-308,428-490,779-910`；`QueryApi.java:94-119,132-200`；`DmApiQueryResultVO.java:31-55`；`ResWebData.java:29-55`；`ResWebDataUtils.java:22-47`；`BuildResMsgUtils.java:147-153,189-219`；`docs/reference/openapi-reference.cn.md:596-640`；`McpToolsController.java:160-179`；`ToolCallResult.java:25-50`。仅静态协议和分支检查，未发送失败SQL或MCP请求。

## F-266 [P2 确认存储生命周期缺陷] 删除Worker后结果文件记录和可能仍在磁盘上的原始缓存永久退出回收范围

- 执行链：结果文件只在`file_uri`中以`wsn://<worker-seq-number>/...`关联Worker，没有worker外键或独立生命周期状态。`RemoteFileServiceImpl`每分钟分页加载全部`dm_exec_file`，却只对当前`conn_status=CONNECTED`的WSN调用文件存在性检查、Delete处理和容量淘汰；不在连接集合中的分组直接`continue`。普通断线后使用同一WSN重连可重新进入清理，暂时跳过本身不是本项根因。
- 永久删除场景：`WorkerServiceImpl.deleteWorker()`只删除`dm_sys_worker`行和告警配置，没有清理、迁移或冻结该WSN对应的`dm_exec_file`。新建Worker会生成新的随机WSN，已删除WSN又因缺少Worker元数据不能重新通过RSocket认证，所以这些记录不再可能进入`clearWorkerFiles()`。每轮清理仍会全表扫描和分组它们，但不会删除缺失文件行、处理已标Delete行或计入任何连接Worker的容量预算。
- 影响与边界：如果卸载机器时同时可靠删除整个数据目录，物理文件可随机器消失，但平台元数据仍永久积压；如果只删除平台Worker记录、保留主机/卷或卸载未清目录，原始结果缓存会留在磁盘且失去平台删除通道，容量上限也不再覆盖它。结果缓存存储的是脱敏前原始值（见F-43），因此这不仅是表膨胀，还涉及删除/保留策略无法证明执行。普通临时断线会恢复清理，`stop()`为空的线程生命周期问题由F-09覆盖，不在本项重复计数。
- 建议：Worker删除应进入可恢复的退役状态，先停止新任务、对账会话/任务/结果文件，再对可达Worker执行受控物理清理并原子处理元数据；不可达时持久化待清理/保留例外并告警，不能直接丢失WSN身份。清理器应独立处理不存在Worker的孤儿记录，并为物理文件不可达、确认已销毁和待人工处置定义不同终态。容量与保留统计必须包含离线/退役存储，避免只统计在线节点。
- 回归验收：Worker正常断线后同WSN重连、离线后删除、主机可达/不可达、物理文件存在/缺失、Pending/Ready/Failed/Delete、删除中途失败和重复删除；断言元数据与物理文件最终一致，敏感缓存不会因删除元数据而失去追踪，孤儿不再被每分钟永久跳过。删除前有活动查询/导出时必须先拒绝或安全收敛，不能误删仍在写入的文件。
- 依据：`RemoteFileServiceImpl.java:85-117,119-145,147-255`；`WorkerServiceImpl.java:89-113,147-169`；`NamingDaoImpl.java:73-81`；`DmServerSideRegistry.java:88-103`；`DmExecFileDO.java:31-63`；`DmExecFileMapper.xml:23-45,74-84,125-140`；`V202605070041__export.java:27-43`。仅静态生命周期推演，未删除Worker、文件或数据库记录。

## F-267 [P1 确认跨租户凭据读取] 任意已接入Worker可按数据源ID调用配置RPC并取得解密后的数据库密码

- 执行链：Worker到Console的`MainRequestDispatcher`完全按请求包中的`apiFullMethodName`查找并反射调用所有`@RSocketApiClass`实现；握手只证明连接提交了一组有效AK/SK和存在的WSN，分派器没有将已认证连接身份绑定到方法授权。`ConfigRService.fetchDsConfig(long dsId)`没有`WorkerIdentity`参数，`ConfigRServiceProvider.fetchDsConfig()`也不调用`checkAccessKey`、不校验Worker所属租户/集群与目标数据源归属，直接按客户端给定ID调用`fetchDsConfigFromExists`。
- 敏感返回：`fetchDsConfigFromExists`按主键读取数据源及配置，`decryptValue`会把`@ConfigDef(isSecret=true)`字段解密后放入返回对象；基础配置明确包括数据库`password`，并可包括SSL口令等非lazy秘密。调用方无需等待Console派发某个作业，只要能运行一个已合法接入的Worker并构造RPC方法名及dsId，就可主动读取其他租户或其他集群数据源的连接主机、用户名和明文密码。目标ID需要获知或猜测，且网络层仍需有效Worker凭据；不是匿名互联网接口。
- 扩展边界：同一Provider的`fetchDsConfig(instanceId,names)`和`fetchSshConfig(id)`也没有调用者身份/归属参数，可能返回解密配置或SSH凭据；本项最低确认结论只需`fetchDsConfig(dsId)`中的数据库密码即可成立。Worker按设计需要获得被调度数据源的秘密，但“需要某个配置”不能等价为“可读取平台内任意ID”，尤其在共享Console多租户部署中。
- 建议：RPC层从已认证RSocket连接生成不可伪造的调用主体，不接受请求体自报身份作为授权依据；配置接口以该主体和实际任务/集群授权为条件，只返回本次执行所需的最小字段。数据源、SSH、工具和系统设置RPC统一做owner/cluster/lease校验，敏感响应使用短时任务绑定能力令牌并记录不含秘密的访问审计。禁止通过通用反射路由调用未显式声明为Worker可调用的方法。
- 回归验收：租户A Worker读取A集群已授权数据源成功；读取A其他未授权集群、租户B数据源、SSH配置和不存在ID均拒绝且不返回任何配置片段。覆盖直接构造方法名、篡改请求体`WorkerIdentity`、合法任务过期后重放、Worker删除/AK轮换、混合租户共享Console；日志、异常和审计均不得包含返回秘密。测试使用哨兵凭据，不连接真实数据库。
- 依据：`WorkerRSocketClient.java:136-178`；`DmClientSender.java:69-101,140-157`；`RSocketApiManager.java:40-69,79-104`；`MainRequestDispatcher.java:82-128`；`ConfigRService.java:30-43`；`ConfigRServiceProvider.java:71-121`；`DmDsConfigServiceImpl.java:333-336,382-399,418-439`；`DataSourceConfig.java:53-68,93-129`。现有RSocket客户端/服务端测试未见该配置RPC租户授权矩阵；仅静态检查，未请求或读取任何实际配置。

## F-268 [P1 条件性Worker身份冒用] RSocket握手分别验证AK/SK与WSN存在但不校验二者归属，可注册到其他租户Worker路由

- 执行链：`DmServerSideRegistry.checkAuth()`先按AK验证SK，再独立按WSN确认Worker行存在；没有比较`worker.uid`与`user.uid`。它只在目标行是CONNECTED且本Console内存map已经有同WSN时拒绝。目标Worker为DISCONNECTED，或Console刚重启而数据库仍是CONNECTED、内存map尚空时，另一租户持有自己合法AK/SK的Worker可提交受害WSN通过握手。随后`register()`把攻击连接写入以受害WSN为key的`workerRequesterMap`并调用所有`notifyRegister`。
- 确认副作用：仅完成冒名注册就会按受害WSN把其EXECUTING/PAUSING自动作业改为PAUSE、WAIT_EXEC改回INIT，并把RUNNING/WAIT_CONFIRM SQL审计改为ERROR；这些更新不再核验握手用户。若受害Worker数据库状态仍为CONNECTED（例如Console重启后的窗口），Console选择Worker和指定WSN发送都只查数据库状态及该map，会把原应发往受害Worker的查询、作业和含数据源配置的请求发送给冒名连接，并拒绝真正Worker后续注册。若目标已是DISCONNECTED，Console正常任务路由暂不会选中它，风险至少仍包含注册通知导致的状态破坏和可用性影响。
- 下行/上行边界：冒名Worker随后主动上报心跳/状态时，多数Provider的`AbstractBasicProvider.checkAccessKey`会正确比较WSN owner和AK owner，因此不能据此宣称它能长期维持CONNECTED或伪造所有作业上报；F-267的配置Provider没有该检查，是独立且可叠加的风险。WSN为61位随机串，通常需从部署配置、日志、作业材料或主机侧获知，不应描述为轻易遍历；但它是路由标识，不是秘密认证因子。
- 建议：握手认证必须原子确认AK所属主账号与WSN owner一致，并检查账号禁用/撤销版本；成功后在连接上下文固化唯一Worker主体。注册、请求分派、响应回传和断连清理均使用该服务端主体，禁止再次信任payload中的WSN/AK。`notifyRegister`只在经过所有权验证且连接代次成功切换后执行，并以连接epoch防止旧连接关闭把新连接注销。
- 回归验收：同租户正确AK+WSN成功，其他租户合法AK+受害WSN、正确AK+不存在WSN、禁用/轮换AK、目标DISCONNECTED、Console重启后DB仍CONNECTED以及旧连接重连竞争均拒绝冒用且零状态副作用。验证真正Worker路由不被替换、作业/审计状态不变、旧连接关闭不会移除新代次；测试只用隔离合成Worker与任务，不接触生产Worker。
- 依据：`DmConsoleSAInterceptor.java:44-63`；`DmServerSideRegistry.java:68-115`；`ConnSetupProcessor.java:50-81`；`DmServerSender.java:78-114,148-187,214-245`；`AbstractBasicProvider.java:35-57`；`AutoExecScheduleService.java:124-129`；`AuditServiceImpl.java:202-205`；`DmExecAutoJobMapper.xml:195-225`；`DmExecSqlAuditMapper.xml:155-164`。静态认证、路由和状态副作用链确认，未伪造Worker连接或变更任务状态。

## F-269 [P1 条件性凭据日志泄露] Worker注册后置失败会把包含SK的完整RSocket握手JSON写入应用日志

- 执行链：Worker以`ConnAuthDTO`作为RSocket setup data，其中直接包含AK、SK、WSN、IP和Console地址。SocketAcceptor前置认证成功后，`ConnSetupProcessor.channelConnect()`再次解析同一JSON并执行register；其catch把原始`authInfoJson`完整拼入错误日志。`ConnAuthDTO`没有对SK做日志屏蔽，字符串来自网络原文，不受对象序列化忽略注解保护。
- 触发与影响：需要凭据已通过前置检查、随后在注册阶段发生异常，例如Worker行在认证与register之间被删除、数据库更新失败或任一`notifyRegister`抛错。此时完整长期Worker SK进入应用日志，拥有日志读取权限的人可与AK/WSN一起重放Worker身份；是否进一步接管路由仍受F-268所述归属与连接状态约束。非法密码通常会在前置拦截器被拒绝而不到达该catch，因此不把每次认证失败都描述为必然泄漏。
- 建议：永不记录原始认证payload；解析后只记录服务端生成的连接事件ID、脱敏WSN尾部、来源地址和稳定错误码。为所有认证DTO实现统一的秘密安全日志表示，并检查异常管理/告警sink不会序列化请求体。Worker凭据应支持轮换、撤销和短期派生证明，检测到历史日志暴露时可有范围可控的处置流程。
- 回归验收：注册数据库失败、notify失败、Worker删除竞态、JSON字段异常及普通成功；日志、告警事件、异常持久化和追踪系统中均不得出现哨兵SK/完整AK，仍能凭requestId定位失败。完成日志留存范围检查和测试凭据轮换，不使用生产SK做故障注入。
- 依据：`GlobalConfUtils.java:142-194`；`WorkerRSocketClient.java:149-178`；`ConnAuthDTO.java:28-46`；`DmConsoleSAInterceptor.java:44-63`；`ConnSetupProcessor.java:50-87`；`DmServerSideRegistry.java:68-84`。仅静态错误路径检查，未制造注册故障或读取运行日志。

## F-270 [P1 条件性连接代次错乱] 同一WSN并发注册与旧连接关闭可删除当前新路由并误标Worker离线

- 执行链：连接前置`checkAuth()`与后续`register()`是两个独立阶段，拒绝重复连接依赖“数据库状态为CONNECTED且内存map已有WSN”这一非原子快照。Worker当前DISCONNECTED时，两个并发/重放连接都可通过检查；两次register均用`workerRequesterMap.put(wsn,requester)`覆盖同一个key。每个连接随后各自安装`onClose().doFinally(unRegister(wsn))`，但注销只带WSN，不带requester或连接代次。
- 最小交错：A/B同时通过DISCONNECTED检查，A先put，B后put成为当前路由；A随后关闭，`unRegister`无条件把数据库状态改DISCONNECTED并`remove(wsn)`，实际移除的是仍存活的B。B仍可维持TCP/RSocket连接并继续主动发请求，但Console找不到其requester，指定/集群下行RPC失败；B关闭时还会重复注销。无需跨租户或恶意客户端，合法Worker重连/旧resume与新连接竞争即可触发。
- 注册失败补偿：`register()`在Spring事务内先更新数据库、再put内存map、再调用注册通知；任一通知抛错会回滚数据库，但ConcurrentHashMap不受事务回滚。异常发生在`ConnSetupProcessor`安装onClose回调之前，因此失败连接的requester可能留在map中且没有对应注销回调。此后重复认证的拒绝条件取决于已回滚的数据库状态，路由和持久状态继续分裂。
- 影响与边界：心跳每5秒可能把合法新连接的数据库状态重新改CONNECTED，但无法自动恢复已被旧连接删除的map映射；只能再次重连/重启恢复。F-268是不同owner可冒名建立主体，本项即使owner完全正确也成立，根因是连接代次与副作用非原子。不能把所有短暂断线都归因于该竞态，需并发注册、旧连接迟到关闭或注册后置失败窗口。
- 建议：为每次认证成功生成服务端connectionId/epoch，并以WSN为key原子compare-and-set注册；旧连接关闭只在`remove(wsn,ownRequester/epoch)`成功时更新持久状态。注册通知应在连接主体与代次提交成功后幂等执行，失败时显式撤销本次map项和连接，不能依赖数据库事务回滚内存。数据库连接状态应携带epoch或由当前map/心跳代次条件更新，拒绝迟到连接覆盖新状态。
- 回归验收：DISCONNECTED下双连接同时通过、旧resume晚到、新连接注册后旧连接关闭、register数据库失败、第一/第二个notify失败、心跳与注销交错、Console重启；最终只保留最新合法连接，旧连接关闭零影响，失败注册无map/状态/通知残留。指定WSN和集群路由、心跳、作业恢复通知均按同一epoch验证。
- 依据：`DmConsoleSAInterceptor.java:44-63`；`ConnSetupProcessor.java:50-81`；`ServerSideRegistry.java:30-46`；`DmServerSideRegistry.java:68-84,88-135`；`ConsoleStatusRServiceProvider.java:50-60,95-109`；`ReportService.java:41-68`。现有`TestServerSideRegistry`同样只按WSN put/remove，未覆盖生产连接代次与失败补偿；仅静态并发推演，未建立竞争连接。

## F-271 [P2 条件性RPC终态延迟] 公共RSocket执行池拒绝任务时发送端忽略即时错误并固定等待60秒

- 执行链：`MainRequestDispatcher`使用core=10、max=100、队列容量=1的`ThreadPoolExecutor`和`AbortPolicy`。达到100个执行中+1个排队任务后，`executorService.execute`抛`RejectedExecutionException`；`submitToAsyncWorkerPool`只有finally没有catch，异常发生在构造并调用`sendAsyncResultBack`之前，因此不会产生协议设计的异步业务回包。
- 发送端行为：Console和Worker都先在`MainAsyncRequestManager`登记Future，再以`retrieveMono(...).subscribe()`发送；该订阅没有成功/错误回调，也没有把RSocket即时错误完成到登记的Future。随后当前线程调用`future.get(60s)`，只能等待固定超时，届时才移除Future并返回普通超时错误。一次明确的本地队列拒绝因此被放大为60秒阻塞；并发拒绝会占住调用方线程并拖慢查询、文件、心跳、状态上报及配置RPC等所有复用该传输层的能力。
- 边界：需要接收端公共池达到饱和，不是正常低并发必现；池可扩到100线程，单元素队列并不等于第12个请求就拒绝。RSocket底层是否额外记录未处理订阅错误不改变调用Future没有终态的事实。查询Worker自身执行器拒绝后的会话卡住由F-12覆盖，本项发生在更外层公共RPC分派，修复点不同。
- 建议：将接收端拒绝转换成包含原requestId的结构化异步/同步错误，或让发送端把`retrieveMono`的onError原子完成同一Future；任一路径必须恰好一次清理Future。公共池增加按路由/租户隔离、明确容量和快速失败指标，避免低价值慢RPC占满后拖死心跳/取消等控制面；重试只对幂等方法启用并携带deadline。
- 回归验收：精确占满100执行+1排队后提交第102个请求，Console→Worker及Worker→Console均在限定短时间内收到`OVERLOADED`而非60秒超时；Future map立即归零，无重复回包或未处理Reactor错误。覆盖任务刚完成与拒绝竞争、接收端抛业务异常、网络断开、心跳/取消等高优先级路由、幂等和非幂等调用的重试差异。
- 依据：`MainRequestDispatcher.java:56-80,82-143,206-223`；`MainAsyncRequestManager.java:52-73,79-110`；`DmClientSender.java:69-107,124-137`；`DmServerSender.java:76-123,148-212`。未找到公共Dispatcher饱和/拒绝专项测试；仅静态容量和终态链检查，未进行压力或超时测试。

## F-272 [P2 确认服务生命周期缺陷] Console RSocket停止不释放监听端口、分派线程池和静态API注册表

- 监听生命周期：`ConsoleRSocketServer.start()`对`RSocketServer.bind(...).subscribe()`后不保存返回的Disposable或绑定成功后的CloseableChannel；`stop()`只调用`RSocketStopListener.doAfterStop()`，生产使用的`DmServerStopListener`仅打印日志。Spring的`@PreDestroy`虽然调用了该stop，但没有关闭监听端口、现有channel或Netty资源，也没有等待关闭完成。
- 执行资源：Console与Worker各自创建`MainRequestDispatcher`，内部`ThreadPoolExecutor`没有close/stop入口，也未由服务停止路径shutdown；一旦执行过RPC，其core线程可继续持有旧Provider、request manager和ApplicationContext。`MainAsyncRequestManager`也没有停止时完成/失败并清空仍在等待的Future，旧调用只能各自等60秒或依赖进程退出。
- 重建阻断：`RSocketApiManager.workerApiMap/methodObjMap`是静态集合，服务停止不清理；同JVM新ApplicationContext再次`scanAllApiAndRegister`时，旧method对象仍被引用，且每个同名方法因map已存在直接抛“Register duplicated name method”。即使端口问题被外部规避，模块热重载/上下文重建仍不能干净启动。完整JVM进程退出由OS回收资源，故本项不声称每次容器重启都永久占端口；缺陷针对上下文关闭、测试复用和进程内重载，也会让优雅停机期间旧服务继续接收请求。
- 建议：保存并管理server bind句柄，停止时先拒绝新连接/请求，再关闭channel、当前requester、分派池和未完成Future，最后等待有界终止；API注册表改为ApplicationContext作用域或提供按实例清理，不持有旧Bean。启动只有在bind成功后才报告ready，停止后验证端口释放和线程归零；不要依赖daemon线程或JVM退出替代组件生命周期。
- 回归验收：同JVM执行start→有流量→stop→同端口start至少两轮；停止后新连接拒绝、旧连接有明确终态、端口立即可重绑、Dispatcher线程/Future/API Bean引用归零，第二轮不会重复注册。覆盖bind失败、停止与在途RPC、60秒调用、重复stop、从未start就stop及Spring上下文刷新。
- 依据：`ConsoleRSocketServer.java:77-105`；`RSocketServerServiceImpl.java:42-60`；`DmServerStopListener.java:26-31`；`MainRequestDispatcher.java:56-80,206-223`；`MainAsyncRequestManager.java:52-73`；`RSocketApiManager.java:33-38,79-100`；`ConsoleRSocketConfig.java:82-106`。仅静态生命周期检查，未占用端口、刷新上下文或检查运行线程。

## F-273 [P1 条件性设计信任边界风险] 租户级 AK/SK 授权未区分 External 审批与执行的服务主体

- 2026-10-19 方案校正：`.trellis/tasks/09-16-gov-open-command-api/prd.md` D1 明确选择“租户级授权、无自然人守卫”，design §6/§8/§9 也明确开放命令跳过自然人权限校验。以下代码事实与该决策一致，不再归类为实现漏做审批角色校验；风险保留为部署与凭证发放条件下的最小权限设计问题。没有核实实际网关限制和凭证发放策略，不能直接宣称所有普通员工都能调用。旧标题“确认外部审批授权缺失”由本说明替代。
- 产品/文档契约把`/api/open/dbchange`命令面描述为“服务账号”使用，但平台Open API账号模型允许主账号和子账号都持有独立AK/SK；认证拦截器只根据AK找到用户、解密SK验签、校验时间/BodyDigest，然后写入该用户的`uid/puid`，没有服务账号类型、专用审批角色、审批人绑定或命令能力范围检查。`@RequestAuth(Ignore)`在Open API路径下也不会补充角色判断。
- 执行链：`GovOpenApiServiceImpl.approveTicket/rejectTicket/cancelTicket`只调用`resolveTicketForCommand(puid,ticketId)`，随后把调用方提交的可选`approver/comment/externalFlowId/externalRound`作为元数据传给`ApprovalProviderServiceImpl.applyExternalApprovalResult`。后者对命令主体只检查工单终态、`WAIT_APPROVAL`和`ApprovalType.External`，再做可选flow/round一致性；没有检查AK所属用户是否是审批人、外部审批系统绑定的服务主体，或是否拥有独立的External审批权限。`executeTicket`同样只校验租户、`WAIT_CONFIRM`和External通道后调用系统确认。
- 条件场景：若普通子账号 U 获发有效 AK/SK，且能访问命令入口，同租户 External 工单满足状态及当前 flow/round 守卫时，U 无需自然人审批角色即可调用 approve/execute（reject/cancel 同理）。这属于当前租户级授权的预期行为；若公司的权限政策要求只有指定审批服务可以调用，则形成政策与设计的差距。不能把任意/空 approver 描述为无视严格 flow/round 校验的通用绕过。跨租户隔离仍存在，F-79 的路径未签名和 F-80 的禁用账号认证遗漏为独立问题。
- 影响：任一泄露、误配或普通员工持有的同租户AK/SK都可替代真实审批人完成生产变更审批/执行，审计只会记录该AK所属账号为operator和请求体自报的审批人名称，不能证明真实审批主体。Flow/round守卫只能防止部分旧流程/轮次错配，不能把普通账号变成受限审批账号。
- 建议：为External命令建立服务主体/应用身份与最小权限模型，至少区分读、提交、审批、执行、撤回能力；服务端依据已认证主体和工单绑定的外部流程/审批策略核验，不能信任请求体的`approver`字段。审批通过与执行应分别授权，生产发布还应支持审批人/服务主体白名单、双人审批或外部回调签名主体绑定。权限变更、AK轮换和禁用应立即撤销命令能力，并保留拒绝审计。
- 验证与决策：先核实 AK/SK 发放、网关命令入口限制和服务账号使用边界，记录租户级授权是否满足公司的职责分离政策。按现契约回归跨租户、禁用/轮换凭证、状态、通道、flow/round 与 operator 留痕；不能用“同租户普通账号必须拒绝”作为既有 D1 的实现验收标准。若用户决定收紧为服务主体最小权限模型，再增加普通主/子账号、只读凭证、审批/执行分权与绑定服务账号矩阵，要求非授权主体零状态副作用；该方案变更需单独裁决，本次审查不实施。
- 依据：`OpenApiSessionManager.java:61-149`；`DbChangeOpenApi.java:148-242`；`GovOpenApiServiceImpl.java:331-352,383-425,514-531`；`ApprovalProviderServiceImpl.java:448-524`；`docs/reference/openapi-reference.cn.md:43-48,384-444`；`docs/governance/openapi-orchestration.md:141-168`；`ExternalCommandTest.java:134-183,305-325`。现有测试覆盖状态/通道/flow/round和租户语义，未见普通账号与专用服务账号的能力矩阵；仅静态检查，未调用审批/执行接口或变更工单。

## F-274 [P2 确认前端状态一致性缺陷] 工单详情自动刷新与手动刷新没有请求代次，旧响应可覆盖新状态

- 执行链：`ticketDetail.vue`在`refreshTicketAutomatically()`中调用`getTicketDetail('auto')`，用户手动刷新、审批/执行/重试/退回等操作也调用同一个`getTicketDetail()`。这些调用没有请求序号、AbortController或当前状态快照；`getTicketDetail()`收到成功响应后直接写`ticketDetail`，随后还会串行加载SQL详情、自动执行任务、`groupList`和发布摘要。`loadV2GroupList()`同样只用组件字段写入，没有校验它属于哪一次详情请求。
- 最小交错：自动刷新A已经发出且服务端较慢，用户点击刷新或操作成功后发出B；B先返回并显示新状态（例如`WAIT_CONFIRM`→`WAIT_EXEC`或`EXEC_FAIL`→`REVISION`），A随后返回旧快照并直接覆盖`ticketDetail`，再用旧工单上下文继续加载组列表/发布摘要。页面按钮、段状态、审批/执行可见性和下一次自动刷新判断会短暂回退到旧状态；下一次轮询可能恢复，但用户在窗口内可看到过期执行依据并进行错误操作。
- 现有保护不足：`this.loading`只在非auto请求中设置，自动刷新期间为false，不能阻止手动请求与旧自动请求重叠；`ticketAutoRefreshTimer`只控制下一次定时器，不取消已经发出的请求。工单复测文档`TD-REPEAT-01`明确要求“旧请求不会把终态覆盖为旧状态”，但当前组件没有对应的代次判断。该问题限于页面状态和操作依据，不等同后端状态被回滚，后端接口仍有自身状态机和权限检查。
- 另一个异常终态约束：详情成功后对`stageContext`直接`JSON.parse`，且多条后续加载没有统一`try/finally`收敛组件状态；损坏的历史上下文或嵌套请求异常可能使手动`loading`/局部状态停在中间态。修复请求代次时应同时定义异常响应不覆盖当前数据、loading按当前代次释放和组件卸载后的迟到响应处理。
- 建议：每次详情刷新生成单调requestEpoch并把epoch与ticketId/路由绑定；只有当前epoch可写主详情、SQL、任务、groupList和releaseSummary，旧响应直接丢弃。手动操作成功后递增epoch并取消或失效旧请求，自动轮询按当前状态重新排程；统一`finally`释放当前epoch的loading，解析失败返回可展示的局部错误而不破坏已有快照。
- 回归验收：A慢/B快、A快/B慢的自动+手动刷新，审批/执行/重试/退回后立即刷新，组列表与发布摘要比主详情更慢，切换路由/关闭页面后迟到响应；最终只显示最后一次请求对应的同一ticket状态，旧响应不回退按钮、步骤、分段、任务和loading，网络错误/坏`stageContext`也能收敛。覆盖未终态自动轮询与终态停止，避免引入新的重复轮询。
- 依据：`frontend/src/views/ticket/ticketDetail.vue:1373-1387,1980-2012,2289-2385,2387-2410`；`tests/frontend/ticket/ticket_detail.md:210-217`。仅静态前端时序检查，未运行浏览器、注入延迟、推进真实工单或发送控制请求。

## F-275 [P1 确认数据源新增校验错配] 数据源新增入口用Root UID校验用户集群，集群绑定命名空间与资源容器模型不一致

> 后续复核见 F-512：当前新增路径固定写 Root owner，而 Web/Open API 的多个管理入口要求调用者 puid 与 dm_ds.uid 相同；此前在本项中列为“需进一步核对”的保存后可管理性，现已有静态执行链证据。F-275 仍专指新增前集群校验错配，不与 F-512 的保存后入口断点混算。

- 口径限定：代码中的`DmAuthServiceForBizImpl`/`DmResAuthServiceImpl`明确把Root数据源作为平台资源容器，主账号/全局数据授权按该模型读取；本项确认的是新增入口对`clusterId`使用Root owner与页面返回的当前puid集群不一致，不把Root持有数据源本身单独判为缺陷。最终修复须先明确Root数据源容器与用户集群的绑定协议。

- 集群创建服务把集群归属设置为当前主账号puid，集群所有权检查也按该owner执行；但数据源新增控制器在有clusterId时硬编码使用Root UID调用ownCluster。若产品规定普通租户集群由租户自己持有，该绑定会被错误拒绝；同一控制器的连接测试和更新路径却使用当前puid，形成路径不一致。
- 数据源持久化服务把新数据源放入Root资源容器，随后按创建者追加资源授权；这可能是现有平台资源容器设计，而不是单独的归属错误。真正需要确认的是：Root容器中的数据源是否允许绑定租户集群，以及ownCluster是否也应按同一容器/租户协议校验。若两者协议不一致，创建响应、列表、权限与Worker绑定会分裂。
- 最小场景：主账号P创建自己的集群C，按页面新增MySQL或PostgreSQL数据源并选择C。请求在ownCluster(Root,C)处被拒绝；若部署存在Root可见的C或绕过该校验继续，需进一步核对数据源仍在Root容器时P是否能正常列表、编辑、删除、环境/权限绑定和ownDataSource。所有需绑定Worker集群的数据源类型均应覆盖；无集群特殊形态另测。
- 建议：明确Root数据源容器、租户集群和绑定关系的权威命名空间，新增入口的校验、持久化、列表和授权必须使用同一协议；若租户集群可绑定Root资源，则ownCluster应校验“当前租户可绑定”而非简单Root owner；若资源必须同租户，则服务层应统一写入/校验当前puid。创建失败不能留下半成品。
- 回归验收：先固定Root资源容器与租户集群的预期协议，再覆盖主账号创建自己的集群后新增MySQL、PostgreSQL及其他支持类型数据源；主账号/子账号创建、无集群/Root集群、跨租户clusterId、环境切换、连接测试与正式保存；断言成功后列表、ownDataSource、权限授权、Worker配置下发和审计归属一致，跨租户拒绝且无半成品。不要只断言dm_ds.uid必须等于当前puid，需按确定的容器模型验证。
- 依据：`ClusterServiceImpl.java:66-82,104-116`；`DmDsController.java:184-208,274-295`；`ObjectCacheDaoImpl.java:386-412`；`DmDsWebServiceImpl.java:306-349`；`DmDsDO.java:34-58`；`DmDsMapper.xml:35-58,179-205`。仅静态执行链检查，未创建数据源、集群或连接MySQL/PostgreSQL。

## F-276 [P2 确认数据源列表旧响应覆盖新筛选] 搜索/刷新/删除后重载没有请求代次，迟到结果可展示错误数据源集合

- `DataSource.vue.getDataSourceList()`每次调用都发起`dmDataSourceListByCondition`，成功后无条件覆盖`dataSourceData/pagingData/total/showData`；没有请求序号、筛选快照、取消标记或当前组件上下文校验。搜索、回车、刷新、分页和删除/修改/改密后的重载都可并发进入该方法。
- 最小交错：条件A请求较慢，用户改为条件B并搜索，B先返回后A迟到写回，页面搜索框仍为B但列表变成A；用户可依据错误行执行编辑、删除、测试连接或改密。删除后的旧响应还可能短暂复现已删除数据。
- `refreshLoading`只是视觉状态，HTTP取消机制只有请求显式设置`cancelPending`时才生效，而数据源列表调用没有设置。该问题与工单详情F-274、慢SQL实例切换F-261属于不同页面和状态键。
- 2026-10-24 集群页同根补充：ClusterHeader 的搜索/回车会把当前条件交给 Cluster.vue.handleRefresh；getClusterList 每次请求成功都无条件覆盖 resourceData/total/showData，且用当时页面的 page/size 重新切片，没有响应代次或请求参数一致性判断。条件 A 的慢响应可在条件 B 先返回后覆写当前列表；新增/删除/修改描述后的重载也可能被旧列表响应覆盖。子组件 created 会发一次列表请求，父组件 mounted 的 init 又发一次同条件请求，增加重复在途机会，但同条件重复本身不构成错筛选。与数据源页同为“旧请求覆盖新列表”的根因，补入本项而不新增编号；集群末页删除后的页码失效另见 F-449。
- 集群补充回归：条件 A 慢/B 快、相反顺序、搜索中删除/改名、初始双请求，以及切换搜索类型后迟到响应；最终列表、总数、loading 与最新条件一致，不复现已删除集群。证据：frontend/src/components/function/cluster/ClusterHeader.vue:54-92；frontend/src/views/worker/Cluster.vue:145-151,244-252,267-307,339-349；ClusterController.java:91-99；ClusterServiceImpl.java:listByCondition。仅静态时序核对，未运行浏览器或接口。
- 建议：列表请求使用单调epoch并绑定搜索参数、页大小和组件生命周期；只有当前epoch可写列表、总数和loading，或对同一列表请求显式取消前序请求。成功删除/修改后先使旧epoch失效，再按当前筛选重新加载。
- 回归验收：A慢/B快、A快/B慢、类型/名称/地址筛选快速切换、回车与按钮重复搜索、分页/改页大小、删除/改名/改密后迟到列表、离开页面后响应；最终集合、搜索条件、分页、loading和行操作属于同一请求代次，旧响应不复现已删除数据。
- 依据：`frontend/src/views/dataSource/DataSource.vue:674-684,802-847,877-925,950-952,1011-1018,1038-1045`；`frontend/src/components/function/addDataSource/DataSourceHeader.vue:94-139`；`frontend/src/services/http/cancelRequest.js:41-67`。仅静态前端时序检查，未运行浏览器、注入网络延迟、删除/修改真实数据源或执行接口。

## F-277 [P1 条件性启动补偿缺陷] Faker先启动工具会话再持久化异步任务，建档失败后写入会话失去控制句柄

- 执行链：`FakerServiceImpl.execute()`先调用`toolsService.createSession()`，再调用`toolsService.invoke(..., START, ...)`启动Faker引擎，随后才构造`AsyncTaskConfig`并调用`AsyncTaskServiceService.submitTask()`。`submitTask()`内部先事务写入`dm_exec_async_task`，提交后再触发全局异步事件并调用`activateTask()`；这些后续步骤也不在`execute()`的补偿范围内。
- 最小交错：Worker会话已创建并收到START后，任务插入因数据库、唯一键或序列化失败而回滚，或者任务行已提交但事件分发/activateTask抛错。Controller向调用方返回失败或没有可用任务状态，但Worker中的Faker仍可能运行；由于sessionId只在execute成功返回后交给前端，调用方可能无法通过正常pause/resume/close入口取得句柄。即使任务行存在于INIT，未激活也可能无人调度，留下运行会话与持久任务状态分裂。
- 边界：这不是F-59的批内BatchUpdateException或F-60的暂停恢复竞态，也不是F-58已有的任务归属查询缺陷；根因是外部写入副作用发生在持久任务意图/句柄之前。正常所有步骤成功时由FakerAsyncTask轮询并将任务状态收敛，但 COMPLETE 分支并不关闭工具会话；正常完成后的会话容量留存另见 F-478，不能把任务状态收敛误写为资源也已释放。
- 建议：先持久化带唯一operation/session ID的任务意图，再创建/启动工具会话；或在当前顺序上对任务建档、事件派发和激活失败统一执行`closeSession`/失败终态补偿，并让启动请求返回可查询的operation ID。任务激活应有可靠的outbox/重试，已START但未建档的会话需启动扫描和人工对账，不能依赖用户拿到sessionId后自行关闭。
- 回归验收：createSession失败、START失败、任务insert失败、事件触发失败、activateTask失败、HTTP响应丢失、重复execute及正常完成；断言任一失败后无仍运行的Worker会话，任务/会话/前端状态一致，重试不重复写入，正常路径仍能暂停、恢复、终止和完成。覆盖MySQL/PostgreSQL数据源及FULL/INCREMENT模式，使用隔离测试数据。
- 依据：`FakerServiceImpl.java:194-235`；`AsyncTaskServiceServiceImpl.java:56-104`；`FakerAsyncTask.java:45-88`；`FakerController.java:117-124,137-166`；`ToolsServiceImpl.java`的会话生命周期实现。仅静态时序推演，未启动Faker、写入数据库或注入任务/Worker故障。

## F-278 [P2 条件性Open API数据源管理授权缺口] 数据源管理命令只校验资源 owner，未校验当前签名账号类型或管理权限

> 下文“P 拥有 D”的场景仅适用于 dm_ds.uid 确为 P 的历史/导入数据；当前新增路径固定写 Root，通常不能满足该前提。应先做实际可达性与产品 owner 契约验证。

- 入口：`DataSourceApi`下的`/deleteds`、`/updatedatasourcedesc`、`/updateaccountandpassword`、`/querydsconfig`、`/upsertdsconfig`均使用`RequestAuth.AuthStrategy.Ignore`，方法只从请求取`puid`并委托`RdpDsOpenApiServiceImpl`；后者统一调用`cacheDao.ownDataSource(puid, dsId)`，或在`listDsKvConfs`后继续按puid读写配置。没有读取当前`uid`对应的`DmAuthUserDO.accountType`、Open API专用权限、数据源管理标签或主账号绑定关系。
- 认证链`OpenApiSessionManager`按AK查出实际用户，把主账号的uid设为puid；对子账号则把父账号uid设为puid，但仍把子账号自己的uid放入请求。它没有禁止子账号使用Open API，也没有给这些数据源管理端点增加“仅PRIMARY_ACCOUNT/服务账号”的能力检查。控制器注释“api user must be an primary”只是注释，不是执行条件。
- 条件性场景：若存在 dm_ds.uid=P 的历史/导入数据源 D，子账号 U 属于 P 且有合法 AK/SK，却没有 D 的管理角色或仅有读取/查询资源授权，U 签名调用删除、改描述、改数据库账号密码、读取配置或写入非只读配置；ownDataSource(P,D) 通过后即进入相应业务服务。此时影响是同租户高权限数据源配置/凭证/生命周期被子账号越权修改，不是跨租户绕过；当前 Root 持有的新数据源不满足该前提，真实数据库副作用仍受平台记录与数据库账号有效性影响。
- 与已有项区分：F-273关注External工单审批/执行命令没有服务主体授权；本项是数据源管理 API 的主账号边界缺失。控制台Web入口已有角色与`uid`资源权限检查，不能替代Open API独立认证后的能力校验。
- 可达性修正（2026-10-24）：当前唯一数据源新增调用 DmDsWebServiceImpl.persistAddDs 把 dm_ds.uid/owner 固定为 Root；ObjectCacheDaoImpl.ownDataSource 严格比较该 uid 与 Open API 当前 puid。普通主账号及其子账号对这种新建行不能通过管理端点的 owner 检查，故上面的 P 拥有 D 示例不能泛化为当前普通租户新建数据源上的已确认越权。仅在历史/外部导入行以 P 为 owner、Root 身份签名调用或产品另有使 puid 等于资源 owner 的形态下，缺少当前 uid 能力检查才实际可达。若所有现行数据源均归 Root 且普通账号无法用 Root AK，管理端点还存在可用性/契约问题；需隔离环境核实数据来源和账号模型。保留编号但降为条件性，不把子账号删除写成已复现事实。
- 建议：先明确 Root 资源容器与 Open API 租户身份的契约，确保正常有权用户可管理其数据源；然后按当前 uid 执行账号类型、角色/数据源管理标签和对象授权检查。删除、改密、配置写入至少要求管理权限，敏感凭证变更应增加高风险审计/幂等操作ID。若产品只允许主账号，服务层强制检查PRIMARY_ACCOUNT，不能依赖调用方约定。
- 回归验收：主账号/子账号/服务账号分别测试读列表、详情、读配置、改描述、改账号密码、删数据源、改KV配置；子账号只有QUERY/READ、拥有数据源但无MANAGE、跨主账号数据源、禁用账号、重放签名请求均应按契约拒绝且无DB/Worker/凭证副作用；主账号合法操作仍成功并写完整审计。覆盖MySQL/PostgreSQL数据源与配置含密码、证书、只读/可写KV。
- 依据：`OpenApiSessionManager.java:143-159`；`DataSourceApi.java:291-350`；`RdpDsOpenApiServiceImpl.java:105-186`；`ObjectCacheDaoImpl.java:387-401`。仅静态认证与执行链检查，未调用Open API、修改数据源或读取凭证。

## F-279 [P1 确认异步任务依赖唤醒SQL错误] 顺序子任务完成后查询不存在的列，后继任务永久停留在BLOCK

- 迁移表`dm_exec_async_task`定义的依赖列是`depend_on_biz_id`和`depend_on_biz_type`；`DmExecAsyncTaskMapper.queryDepends`却使用`biz_depend_on_id`和`biz_depend_on_type`。这是SQL列名不一致，不依赖特定业务参数或数据库数据。
- 执行链：`AsyncTaskServiceImpl.taskFutureCallBackOnCompleted()`先把当前任务写为COMPLETE，随后无条件调用`wakeUpDependTask()`；该方法执行`queryDepends`读取后继任务。MySQL会在查询时返回未知列错误，回调链又处于Future listener中，异常可能被通用监听器吞掉或只记日志；`batchResumeFromBlock`不会执行。
- 最小场景：任一`AsyncTaskConfig`带串行`subTask`，第一任务正常完成，第二任务先被调度为BLOCK。第一任务完成后，第二任务仍为BLOCK，且不会被重新置为WAIT_START；DML批处理、自动任务或其他使用依赖任务的流程可停滞。并行任务没有该依赖查询路径，不应把所有异步任务都描述为必然失败。
- 建议：按当前实际表结构修正mapper并在启动/迁移校验中验证关键SQL；依赖唤醒失败必须有可观测终态、重试或补偿扫描，不能只依赖日志。顺序任务应以唯一业务键和状态CAS恢复，避免重复唤醒/重复执行。
- 回归验收：单个依赖、多个依赖、串行/并行混合、依赖失败/取消/重试、控制台重启后BLOCK恢复；MySQL执行真实mapper，确认完成父任务后所有后继任务只被唤醒一次并最终有终态，mapper异常时任务进入可告警的失败/待修复状态。
- 依据：`V202605070032__team_sql.java:43-73`；`DmExecAsyncTaskMapper.xml:136-145`；`AsyncTaskServiceImpl.java:247-274`。仅静态迁移与mapper对照，未运行SQL、异步任务或测试。

## F-280 [P2 条件性异步任务原子性缺陷] storeTask的@Transactional被同类自调用绕过，多子任务插入可留下半成品

- `AsyncTaskServiceServiceImpl.submitTask()`通过`this.storeTask(uid, config)`调用同一类的`@Transactional`方法；Spring代理不会拦截该自调用，因此多条`dm_exec_async_task`插入不在声明的单一事务中。
- 最小交错：根任务和前一个子任务已插入并提交，后续子任务因唯一键、字段长度、数据库连接或序列化/mapper错误插入失败；调用方收到异常，但已写入的根/前置任务仍可被激活、扫描或出现在Dock。依赖任务又可能因F-279停留BLOCK，造成没有对应完整流程的孤儿任务。
- 影响边界：单任务插入成功路径不表现为部分列表；数据库支持事务也不能修复代理绕过。F-277关注Faker已启动外部会话后任务建档失败，本项是通用任务批量建档的内部原子性缺失。
- 建议：把事务方法放到独立Bean或通过代理调用，并校验所有插入结果；失败时不发布事件、不激活已插入任务，或按唯一operationId可靠清理/标记整组任务。
- 回归验收：根任务、串行/并行多子任务、第二/中间/最后插入失败、唯一键冲突、响应丢失和重试；断言数据库没有半组可运行任务，事件与WAIT_START激活集合一致，重试幂等。
- 依据：`AsyncTaskServiceServiceImpl.java:56-88`。仅静态Spring事务代理与调用链检查，未注入数据库故障或运行任务。

## F-281 [P2 条件性异步激活缺陷] 任务逐条激活且不检查影响行数，部分激活失败后没有可靠补偿

- `submitTask()`在`storeTask()`提交后逐条触发事件，再由`activateTask()`逐条执行`INIT → WAIT_START`；激活SQL返回值被忽略，循环和最后的`trigger()`没有围绕整组operation建立事务、重试或outbox。延迟激活还在独立定时回调中执行。
- 最小交错：根任务或前几个子任务已激活，随后某次数据库更新异常/影响行数为0/定时回调抛错；剩余任务仍为INIT，已经激活的任务可能开始执行，而调用方没有可靠的整组状态。事件已经先发给全部任务，事件视图与数据库可进一步分裂。
- 影响边界：正常数据库可用时所有更新成功不触发；F-277是Faker启动早于任务意图的外部副作用，本项是任务已建档后激活阶段的通用部分成功。
- 建议：持久化operation/批次状态并采用可靠激活队列或事务outbox；每条CAS更新必须检查结果，失败时补偿未激活任务并暴露整组失败/待恢复状态，事件只在权威状态可见后发布。
- 回归验收：立即/延迟激活、根任务和多子任务中途失败、重启/重复触发/跨Console扫描；断言每个任务最终为可执行、明确取消或可恢复待激活，不存在长期INIT孤儿，也不出现事件已RUNNING但数据库仍INIT。
- 依据：`AsyncTaskServiceServiceImpl.java:56-104`；`DmExecAsyncTaskMapper.xml:252-262`。仅静态异步时序检查，未注入DAO故障或启动服务。

## F-282 [P2 确认Faker日志分页与读取边界缺陷] tailLog重复返回游标行并每次完整加载日志文件

- Worker返回首页时`startLine=0`从文件尾部读取最多25行并把`endLine`固定为25；下一页以25为`startLine`，正数分支使用`i >= startLine && i <= endLine`，因此会重复第25行且最多返回26行。文件不足25行时仍返回25作为游标，后续请求可能从不存在的行号开始，客户端无法用`endLine`得到稳定的“下一行”。负数startLine也没有校验。
- 每次tail请求先用`BufferedReader`把整个日志文件读入`LinkedList`，再选取约25行；日志持续增长时，轮询会反复产生与全文件大小成正比的IO和内存峰值，缺少文件大小、单行长度、总读取耗时或请求频率上限。
- 影响边界：这是Faker日志读取/分页的可靠性与资源风险，不等同Ghost日志的同类实现；正常小日志可能不明显，长时间FULL/INCREMENT任务、并发轮询或异常大单行时可放大。
- 建议：定义0基/1基游标和exclusive end语义，返回实际最后一行并在EOF稳定收敛；使用文件指针/增量offset或有界环形尾读，不把全文件载入内存，限制单行/总响应大小并处理日志轮转。
- 回归验收：0/1/24/25/26/大文件、日志增长、EOF、空文件、负数、超大行、并发tail和网络重试；断言无重复/漏行、响应最多25行、内存/IO受上限控制，MySQL/PostgreSQL两类Faker任务的轮询都可最终停止。
- 依据：`FakerTools.java:237-316`；`FakerTailRequestDTO.java`；`FakerTailResponseDTO.java`。仅静态实现检查，未创建日志文件或运行Faker。

## F-283 [P2 条件性信息暴露] Faker日志接口返回Worker绝对日志路径和主机地址

- `FakerTools.createTailInfo()`无论日志是否存在都把`File.getAbsolutePath()`写入`logFile`，并把`HostUtil.getHostIp()`写入`logHost`；`FakerServiceImpl.tailLog()`原样复制到面向控制台用户的`FakerLogVO`。
- 具备查询控制台角色且能查看本人/可达任务日志的用户可获得Worker文件系统布局、部署主机IP和日志存储细节。这些字段不是展示日志内容所必需；在多Worker/容器、共享网络或日志服务场景中可辅助主机枚举与路径探测。
- 建议：外部VO只返回不透明日志句柄/逻辑节点名和受控下载能力；绝对路径、真实IP仅进入受控服务端日志且脱敏，按当前任务/租户授权校验。若前端没有消费这两个字段，应删除协议字段。
- 回归验收：日志存在/不存在/无权限/读取失败、主账号/子账号、不同Worker和容器路径；响应不得含绝对本地路径、内网IP或凭证，日志查看功能仍能正常分页和终态展示。
- 依据：`FakerTools.java:199-216,244-316`；`FakerServiceImpl.java:253-306`；`FakerLogVO.java`。仅静态响应字段检查，未读取真实日志或调用接口。

## F-286 [P2 确认Faker配置输入约束缺失] 表行数、嵌套列配置和操作比例可提交非法值，比例全零会使生产线程反复异常

- `FakerConfigFO`仅对levels、线程数、type、time和顶层tableConfigs做`@NotNull`；`FakerTableFO.total`是无约束的primitive int，`columnConfigs`没有`@Valid`/非空约束，`FakerColumnFO`的seedType/name约束不会因为缺少级联校验而可靠执行。插入、更新、删除比例只有`@NotNull`，没有非负、上限或总和大于0校验。
- 最小场景：直接提交INCREMENT配置`insertRatio=0, updateRatio=0, deleteRatio=0`，`FakerTools.parseOpsRatio()`生成全零配置；`RandomRatio`不加入任何边界，`FakerEngineConfig.randomOps()`返回null，`FakerRepository.generator(..., null)`在`generatorOps`处触发`Objects.requireNonNull(opsType)`。ProducerWorker捕获异常后继续循环，可能持续占用生产线程而没有有效写入；任务轮询仍可能保持RUNNING。
- FULL模式提交`total=0`/负数或空列列表时，服务端已有页面层检查但没有统一API级约束；`statusProgressMax`可为0/负数，进度计算可能除零或永远无法达到目标，配置错误直到启动后才暴露。比例超出合理范围也会使某一操作压倒其他操作，且无明确契约。
- 影响边界：需要直接构造合法JSON绕过正常页面控件，后端数据库账号不必越权；这不是F-61的并发超额写入，也不是F-59的事务失败，而是任务启动前输入未闭合导致的空转/错误终态风险。
- 建议：使用嵌套`@Valid`并为table total、columnConfigs、seed配置和每个比例定义非负/上限规则；按FULL/INCREMENT分别校验字段，要求比例总和大于0并明确是否必须等于100，拒绝零/负目标。配置转换前再次做业务校验，错误应在创建工具会话和异步任务前返回。
- 回归验收：FULL/INCREMENT的0、负数、超大值、空表/空列、未知seed、比例全零/单项100/总和不足或超过100、合法边界；断言无Worker会话、无异步任务和无数据库写入副作用，合法MySQL/PostgreSQL配置仍能预览、启动、暂停、恢复和完成。
- 依据：`FakerConfigFO.java:28-80`；`FakerTableFO.java:28-50`；`FakerColumnFO.java:28-50`；`FakerController.java:105-124,137-166`；`FakerTools.java:141-156`；`FakerEngineConfig.java:126-128`；`FakerRepository.java:99-108`；`ProducerWorker.java:119-137`。仅静态输入、转换和线程异常链检查，未提交非法配置或运行Faker。

## F-287 [P2 条件性Faker轮询异常收敛缺陷] 空状态响应会使异步任务失败且不关闭工具会话，首次日志失败回退还可能再次空指针

- `FakerServiceImpl.tailStatus()`在Worker返回空结果时返回`null`；`FakerAsyncTask.executeTask()`随后直接调用`statusDTO.getStatus()`，没有把空状态解释为可重试、失败未知或会话终态。`ScheduleExecutor`捕获该异常并完成Future失败，通用回调通常把任务置为PAUSE（非fast-fail），但没有调用`fakerService.close()`，Worker中的Faker引擎/数据库写线程可能继续运行或失去任务调度。
- 日志异常路径也有二次失败窗口：`FakerServiceImpl.tailLog()`远程读取失败后若本地session仍存在，就读取`sessionDO.getAttach()`并直接解引用反序列化结果；首次tail尚未成功写入attach、附件为空或损坏时，原始Worker错误会被新的空指针覆盖，调用方得不到稳定的失败VO和最后可信进度。
- 最小场景：Faker会话已创建并运行，Worker临时断连/返回空状态；或第一次tailLog在attach初始化前超时。任务行与工具会话随后可能分别处于PAUSE/RUNNING、无任务/有写线程，日志接口响应也不稳定。该项与F-132的“会话不存在误报COMPLETE”、F-277的启动建档顺序独立。
- 建议：状态协议定义空/未知为显式`UNKNOWN`并保留最后快照，按有限重试和最终失败/结果未知收敛；任务终态与工具会话关闭必须有补偿。日志回退只在附件存在且校验成功时使用，否则返回结构化失败和空安全的统计字段，不能在catch中再次抛异常。
- 回归验收：空状态、Worker超时/断连、状态JSON损坏、第一次tail失败且attach为空/损坏、后续恢复、正常完成；断言任务与工具会话最终一致，无后台写入孤儿，日志接口始终返回可解析终态且不覆盖最后可信计数。
- 依据：`FakerServiceImpl.java:295-316`；`FakerAsyncTask.java:45-63,90-104`；`ToolsServiceImpl.java`会话附件读写链；`DmExecSessionMapper.xml:89-98`。仅静态异常链检查，未断开Worker、运行Faker或注入日志/状态故障。

## F-288 [P2 条件性终态事件缺口；2026-10-20 修正] Release GHOST 补偿未补齐语句终态事件，链推进与汇总实际存在

- 修正记录：撤回原“补偿不驱动发布链/聚合”的判断。完整调用方 AutoExecServiceImpl.recoverReleaseCompletionIfDue 在 probe 正常返回后会锁定复读、redriveStalledReleaseChains，并在全终态时 aggregateReleaseCompletion；不需要假设另一个独立扫描器。这部分不能继续作为 P1 缺陷计数。
- 保留的窄范围差异：正常 onReleaseGhostTerminal 在 stmtTerminal 时调用 appendStmtTerminalEvent，写 RELEASE_STMT_SUCCESS/FAILED；probe 的 current==null 分支只更新 stmt，探测到 GHOST 任务终态后调用 advanceUnderLock 的分支也没有补相同事件。外层 redrive/aggregate 不为刚修复的前驱补语句终态事件，最终 RELEASE_DONE 不能替代逐条语句的结果事件。
- 条件限定：当前真实事务调用还受 F-335 的外层 stmt 锁与内层新事务冲突阻断，因此不宣称正常线上已成功补回状态但遗漏事件。这里保留的是补偿可提交（例如修复事务边界后）仍需补齐的事件契约；current==null 是针对既存不一致数据的兜底，不再把同一原子事务内 segment 已提交、stmt 未提交说成必然合法窗口。
- 建议：修复 F-335 时统一正常回调与补偿的幂等终态事件写入；保留已有外层后继推进和聚合，不额外重复派发。按实际状态转换/稳定事件标识保证重复 sweep 和并发回调不会重复记账。
- 回归验收：回调写回失败、成功/失败终态补偿、既存全段终态但 stmt EXECUTING、后继存在/不存在、重复 sweep 与并发回调；断言 stmt、release、后继派发与语句终态事件一致。F-134 的 ABORTED 成功误判另行验证，不混为本项。
- 依据：ReleaseSegmentService.java:452-477,520-549,603-680；AutoExecServiceImpl.java:841-969；GhostAsyncTask.java:166-189。仅静态检查；本次修订依据完整调用链纠正早期局部判断，未运行任务或注入故障。

## F-289 [P1 确认SSH配置资源授权缺失] SSH配置列表、详情、修改、删除和测试不校验集群/租户归属

- `SshConfigController`的读写端点只要求`DM_SSH_CHANNEL_READ/WRITE`角色；`SshConfigServiceImpl.list()`直接按请求`clusterId`调用mapper，`detail()`/`requireConfig()`按配置ID读取，`create/update/delete()`和`testConnection/probeKnownHosts()`均没有把当前`uid/puid`用于资源归属校验。`uid`虽被传入create/update/delete，但服务实现没有消费它。
- `DmSshConfigMapper.xml`的`queryList/queryById/deleteById`均不包含owner、当前主账号或可访问集群条件；`dm_ssh_config`本身也只保存`cluster_id`，服务未先通过集群授权检查。因此具有SSH频道角色的用户只要知道/枚举配置ID或集群ID，就能读取/修改/删除其他租户或其他集群的SSH配置，并可触发Worker对该配置的连接测试、known-host探测或代理连接。
- 敏感影响：配置实体包含密码、私钥、私钥口令和代理密码，MyBatis type handler虽负责加密存储，但服务读取后会转换为运行态`SshConfig`并发送给Worker；跨资源读取/测试不仅是元数据泄露，还可能对外部SSH主机产生连接和探测副作用。详情VO是否掩码不能修复修改、测试和Worker下发路径。
- 与数据源资源授权问题区分：F-278是Open API数据源管理没有账号能力边界；本项是控制台SSH资源本身没有cluster/tenant归属校验，影响同租户不同集群和跨租户配置。
- 建议：为SSH配置建立明确owner/puid或通过集群反查授权；所有读写/测试/known-host操作先验证当前用户对目标集群和配置的最小权限，服务层不能信任前端传入clusterId/workerSeqNumber。删除、更新和测试应使用带owner条件的查询/CAS，跨租户和不存在资源统一拒绝并审计。
- 回归验收：主账号、子账号、不同集群、跨租户、READ/WRITE角色分别覆盖list/detail/create/update/delete/test/probe；未知/伪造clusterId、configId、workerSeqNumber不得读取秘密、修改记录、删除记录或向Worker发请求；合法MySQL/PostgreSQL绑定SSH连接仍可测试，失败不泄露密钥。
- 依据：`SshConfigController.java:48-156`；`SshConfigServiceImpl.java:47-130,220-342`；`DmSshConfigMapper.xml:42-100`；`DmSshConfigDO.java:35-68`。仅静态控制器、服务、mapper和敏感字段链检查，未调用SSH接口、读取凭据或连接Worker。

## F-290 [P1 确认SCM自定义地址SSRF/令牌外发] GitLab服务地址可指向任意HTTP(S)主机，平台会携带用户访问令牌发起API请求

- 配置入口：`DmScmServiceImpl.normalizeAndValidateUrl()`对GitLab只校验scheme、host、用户信息/query/fragment及`/api/v4`后缀，没有限制允许域名、解析后IP、端口、loopback、RFC1918、link-local、云元数据地址或DNS重绑定。`addScm()`/`testScmByConfig()`随后调用Provider的`fetchRepoList`/`fetchServerVersion`。
- 执行链：`GitlabApiClient.apiRoot(serviceUrl)`把用户地址拼成`/api/v4`，`buildRequest()`将保存/提交的`accessToken`放入`PRIVATE-TOKEN`请求头；平台服务端向该地址发起项目、版本、分支和仓库树请求。攻击者只需具备SCM管理权限，或能诱导管理员保存/测试一个自定义GitLab地址，就能让平台把长期SCM令牌发送到受控内部/外部主机。
- 边界：这是与F-21完成回调URL SSRF不同的出站面和凭据外发路径；GitHub/Gitee固定服务实现不自动归入本项，风险重点是允许自定义GitLab URL的路径。请求失败不撤销已发送的Token，且服务端对目标主机的网络可达性决定实际影响。
- 建议：采用受信GitLab域名/实例注册表，或对每次解析和连接实施私网、loopback、link-local、metadata、非允许端口及DNS重绑定防护；禁止向重定向/解析后的非允许地址发送令牌。连接测试使用短时最小权限凭据或先做无凭据健康检查，保存前验证目标归属并审计最终主机。
- 回归验收：合法GitLab域名、自定义受信实例、localhost、127.0.0.1、IPv6 loopback、RFC1918/link-local/metadata地址、DNS解析漂移、不同端口、重定向和HTTPS证书错误；拒绝场景不得产生带`PRIVATE-TOKEN`的请求，合法场景仓库/分支/版本查询正常。
- 依据：`DmScmServiceImpl.java:108-119,223-229,273-300`；`GitlabApiClient.java:81-82,367-383,410-420`；`ScmUtils.java:57-69`；`DmScmController.java:148-178`。仅静态URL校验、HTTP请求构造与Token链检查，未调用SCM或发送外部请求。

## F-291 [P1 确认Kubernetes清单硬编码默认凭据] k8s-cluster.yml直接写入MySQL root、数据库密码和应用JWT秘密

- `package/docker/k8s-cluster.yml`的MySQL StatefulSet把`MYSQL_ROOT_PASSWORD`固定为`123456`；Console Deployment又把`DB_USERNAME=root`、`DB_PASSWORD=123456`和`APP_WEB_JWT=ljgefdgjosdighjeroigh`直接写入Deployment环境变量。该清单是可直接`kubectl apply`的部署产物，不是仅文档注释或占位符。相同/更宽的默认秘密还出现在`docker-cluster.yml`、`docker-alone.yml`、`k8s-alone.yml`及`alone/console.Dockerfile ENV`中，Docker镜像层本身也可能携带JWT/DB默认值。
- 任何能读取仓库、镜像构建上下文、GitOps清单或Kubernetes Deployment对象的主体都可取得默认数据库root凭据和JWT签名材料；若用户未在部署前替换，服务启动即以公开默认秘密运行。JWT秘密还可能与已有token/跨环境复用，数据库root则扩大数据库破坏范围。
- 影响边界：清单文件本身不证明当前生产集群已经使用这些值，也不把开发环境示例自动描述为已泄露生产；但生成文件的注释只要求替换镜像前缀/标签，没有要求注入Secret或阻止默认值落地，因此部署流程容易把默认凭据直接带入环境。
- 建议：清单只引用Kubernetes Secret/ExternalSecret或部署时必填的不可回显变量，禁止root账号作为应用连接账号；安装前校验秘密非空且非默认值，按环境独立轮换DB/JWT/Worker密钥，避免把敏感值写入Git、镜像层和日志。
- 回归验收：静态扫描清单/渲染产物/镜像层无默认密码和JWT；Secret缺失时部署明确失败，注入不同环境Secret后Console/MySQL均使用对应值，旧JWT在轮换后失效，数据库账号遵循最小权限。
- 依据：`package/docker/k8s-cluster.yml:64-67,132-159`；`package/docker/docker-cluster.yml:12-38`；`package/docker/docker-alone.yml:16-26`；`package/docker/k8s-alone.yml:102-121`；`package/docker/alone.Dockerfile:24-31`；`package/docker/console.Dockerfile:17`。只读检查部署清单/Dockerfile，未应用Kubernetes资源、读取集群Secret或连接数据库。

## F-284 [P2 确认前端路由权限契约错配] 数据源新增页面按READ放行，但初始化和保存接口要求MANAGE

- `frontend/src/router/system.js`把`/datasource/add`的`meta.requiredAuth`设置为`RDP_DS_READ`；全局路由守卫因此允许只有数据源读取权限的账号进入新增/编辑页面。页面的新增按钮虽然通过`RDP_DS_MANAGE`隐藏，但`AddDataSource`和`DataSourceInfo`仍会在进入时加载绑定信息/配置，保存或连接测试最终调用需要管理权限的后端接口。
- 后端契约不一致：`DmDsController.fetchDsConfig`、`addDs`、`updateDs`、`connectDs`分别要求`DM_DS_MANAGE`或`RDP_DS_MANAGE`；因此READ账号可以进入一个必然部分请求被拒、表单可能空白/错误的页面。编辑模式同样受影响，且直接URL绕过侧边栏时更稳定复现。
- 影响边界：不是后端越权，后端管理接口仍会拒绝；问题是前端路由守卫、页面初始化和后端权限契约不一致，导致误导性入口、重复请求/错误提示和无法完成的编辑流程。`DataSource.vue`列表本身按管理权限隐藏操作，不能修复直接路由。
- 建议：新增/编辑路由要求与后端实际能力一致（至少`RDP_DS_MANAGE`，并按产品区分主账号/数据源管理角色）；页面初始化前再校验当前权限，未授权直接返回列表并保留稳定提示。同步检查桌面端和旧别名路由，不能只改侧边栏显示。
- 回归验收：READ-only、MANAGE、主账号/子账号分别直接访问新增、编辑、列表；READ账号不发起管理级初始化/保存请求且被重定向，MANAGE账号MySQL/PostgreSQL新增、编辑、连接测试正常，后端拒绝不会留下半成品或错误loading。
- 依据：`frontend/src/router/system.js:235-245`；`frontend/src/router/index.js:267-281`；`frontend/src/views/dataSource/AddDataSource.vue:250-350`；`frontend/src/components/function/addDataSource/DataSourceInfo.vue:240-310`；`DmDsController.java:145-208`。仅静态前后端契约检查，未运行浏览器或接口。

## F-285 [P2 确认前端CICD路由/操作权限错配] Flow详情与配置路由未声明READ/MANAGE权限，页面也未按当前权限切换只读态

- `frontend/src/router/index.js`的`cicd/:id`和`cicd/:id/config`没有`meta.requiredAuth`；全局守卫不会在直接URL进入前拉取/检查`DM_CICD_FLOW_READ`。页面加载会调用`flow/detail`、`gitOpsList`、`fetchImConfig`等后端受保护接口，未授权用户得到空白/错误页而不是稳定重定向。
- 更重要的是`flowDetail.vue`的`flowReadOnly`只由工单流状态DELETE/ARCHIVE决定，没有结合`myAuth`。正常ACTIVE flow对只有`DM_CICD_FLOW_READ`的用户仍展示父流程配置、IM/回调/触发等操作入口；保存方法直接调用`parentConfig`、`pushImConfig`、`triggerConfig`、`callbackConfig`等MANAGE接口。后端仍会拒绝越权写入，因此本项不是后端授权绕过，而是页面权限状态与后端能力契约不一致。
- 影响：只读用户可看到并点击管理操作，产生403/错误提示、重复请求和不一致的loading/弹窗；直接访问无READ账号的详情/配置路由也没有前端门禁。菜单隐藏不能替代路由守卫，现有`flowReadOnly`也不能表达账号权限。
- 建议：详情路由要求`DM_CICD_FLOW_READ`，配置/管理入口要求`DM_CICD_FLOW_MANAGE`；在组件中以`myAuth`计算`canManageFlow`，所有配置按钮、父流程、IM、SCM、触发/回调操作统一隐藏或禁用，初始化失败按权限错误收敛状态。后端权限继续保留。
- 回归验收：无权限、READ-only、MANAGE、归档/删除状态分别直接访问详情和配置URL；只读用户只可查看且不发管理请求，MANAGE用户配置/触发正常，后端拒绝/网络错误后按钮与loading可恢复。
- 依据：`frontend/src/router/index.js:82-94`；`frontend/src/views/cicd/flowDetail.vue:647-656,839,1018-1020,984-996,1225-1248,1658-1695`；`DmChangeFlowController.java:205-245,252-277,314-399`。仅静态前后端契约检查，未运行浏览器或CICD接口。

## F-292 [P1 条件性初始化出站连接] /init/testDb 与 /init/previewScripts 以原始 JDBC URL 建连，驱动查询参数原样透传

- 入口与鉴权：`InitController.testDb`/`previewScripts` 均标注 `@RequestAuth(strategy = Ignore)`。按 F-67 已确认的语义，正式模式下仍要求有效登录但不要求管理员角色；初始化模式（`InitApplication`、待升级、数据库不可达）下不加载正式 JWT 拦截链，即匿名可达。本项与 F-67 根因不同：F-67 是控制器注册与授权边界，本项是出站连接目标与驱动参数完全由请求体决定。
- testDb 执行链：`SysInitService.testDbConnection()` → `inspectDatabase(jdbcUrl, username, password, verifyTargetConnection=true)`。第一步使用 `buildServerJdbcUrl()`，而 `normalizeJdbcUrlForPersistence()` 会截断第一个 `?` 之后的全部内容，因此服务器级连接不带查询参数；但当 `databaseExists && charsetValid` 成立时，`SysInitService.java:616` 会用**未经规范化的原始 jdbcUrl** 再次建连，查询参数被完整保留。攻击者控制假 MySQL 服务端即可让前置条件成立。
- previewScripts 执行链：`previewExecutionScripts()` → `DmFlywayInit.listUpgradeRequiredScriptNames(jdbcUrl, username, password, schema)` → `buildFlyway(jdbcUrl,...)` → `DmDalConfig.createDriverDataSource(jdbcUrl,...)`，把请求体 URL 原样写入 `DsConfigKeys.CUSTOM_URL`。该路径**没有任何前置条件**，也不裁剪参数，是更直接的入口。
- 校验缺失：`boot-initialization` 模块没有 JDBC URL 前缀白名单、主机/端口限制或驱动参数黑名单；`InitDBStatusDetector.getDatabaseName()` 只按最后一个 `/` 与第一个 `?` 切分，不校验字符。`DmDalConfig.createDriverConnection/createDriverDataSource` 也不做 URL 审查。
- 影响一（SSRF 与内网探测）：可让服务端向任意 `host:port` 发起 MySQL 握手。`testDb` 的响应会回传 `databaseExists/charsetValid/databaseCharset/empty/installed`，且 `message` 直接拼接驱动异常 `e.getMessage()`（`SysInitService.java:110`），因此不是纯盲探：可用于判定内网主机是否运行 MySQL、目标库是否存在与字符集，并可能泄露服务端出口地址。`previewScripts` 的 `catch` 吞掉异常并回退到全量脚本列表，失败对调用方静默，便于反复探测。
- 影响二（恶意服务端可利用的客户端特性）：发行包内置 MySQL Connector/J 8.4.0（`package/pkg/builtin-drivers/bundle/MySQL Connector J/8.4.0/mysql-connector-j-8.4.0.jar`）。8.4.0 默认关闭 `allowLoadLocalInfile`、`allowUrlInLocalInfile`、`autoDeserialize`，但这三者都可以由 URL 查询参数显式打开；`SysInitService.java:616` 与 Flyway 预览路径都保留参数，因此攻击者控制的假 MySQL 服务端有机会触发 `LOAD DATA LOCAL` 读取 CloudDM 服务端本地文件，或让驱动对服务端返回的数据执行反序列化。本项只确认"危险参数可被重新开启且未被过滤"，未在运行环境验证具体文件读取或反序列化利用链是否成立，也不声称可达远程代码执行。
- 建议：按 F-67 把初始化接口注册与授权收敛到受控安装模式；在此之外独立加固出站连接——强制 `jdbc:mysql://` 前缀白名单并解析主机，统一使用 `normalizeJdbcUrlForPersistence()` 之后的 URL 建连（取消 `SysInitService.java:616` 的原始 URL 连接与 `DmFlywayInit.buildFlyway(jdbcUrl,...)` 的原始透传），并在 `DmDalConfig.createDriverDataSource` 中显式设置 `allowLoadLocalInfile=false`、`allowUrlInLocalInfile=false`、`autoDeserialize=false`、`allowLoadLocalInfileInPath=`（空）等安全属性且不允许被 URL 覆盖；对外错误消息改为错误码加服务端日志，不回传驱动原始异常文本。
- 回归验收：内网地址、loopback、云 metadata 地址、不存在主机、非 MySQL 端口，以及带 `autoDeserialize`/`allowLoadLocalInfile`/`allowUrlInLocalInfile`/`queryInterceptors` 参数的 URL、带反斜杠与非 ASCII 的 URL、超长 URL；断言只允许白名单前缀、参数被剥离或强制为安全值、假 MySQL 服务端无法触发本地文件读取或反序列化、错误响应不含驱动原文与内网地址；正式模式下未授权账号对这两个接口完全不可调用。
- 依据：`InitController.java:44-88`；`SysInitService.java:96-113,152-172,565-620,675-683,725-736`；`DmFlywayInit.java:104-106,134-158`；`DmDalConfig.java:95-112`；`InitDBStatusDetector.java:160-167`；`package/pkg/builtin-drivers/bundle/MySQL Connector J/8.4.0/`。仅静态执行链检查，未调用接口、未建立数据库连接、未部署假 MySQL 服务端。

## F-293 [P2 条件性初始化SQL注入] updateAdminUser 把从请求 JDBC URL 解析出的库名拼进 SQL 字面量

- 位置：`SysInitService.java:449-455`，`checkStmt.executeQuery("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='" + dbName + "' AND table_name='dm_auth_user'")`，其中 `dbName = InitDBStatusDetector.getDatabaseName(jdbcUrl)`。
- 输入来源：`applyConfig` 请求体的 `spring.datasource.jdbcurl`。`getDatabaseName()` 只按最后一个 `/` 与第一个 `?` 切分，不做字符白名单，因此库名可以包含单引号、反斜杠、空格与注释符。
- 对比同模块的正确写法：`inspectDatabase()` 的三条 information_schema 查询使用 `stmt.setString(1, databaseName)`；`InitDBStatusDetector.hasUpdateHistoryTable()` 使用两个绑定参数；紧邻其后的 `SELECT id, email FROM dm_auth_user WHERE uid = ?` 也是 PreparedStatement；`createDatabase()` 至少调用了 `escapeMysqlIdentifier()`。全模块仅这一处是字符串拼接，属明显遗漏而非设计取舍。
- 影响：拼接发生在管理员账号重置流程内，使用的是初始化配置里的数据库账号（安装场景通常为高权限账号），因此一旦 F-67 的授权边界被绕过（正式模式任意已登录账号，或初始化/待升级模式匿名），即可在目标数据库上通过字符串字面量 breakout 执行任意 SQL。可利用性依赖 F-67，本项独立根因是缺少参数化，两者需分别修复。
- 建议：改为 PreparedStatement 绑定 `table_schema` 与 `table_name`；同时对 `getDatabaseName()` 的结果做 MySQL 标识符白名单校验（长度上限、字符集、拒绝引号/反斜杠/分号/注释符），在初始化入口统一拒绝非法库名，避免同一个值在 `CREATE DATABASE`、Flyway `defaultSchema` 与日志中产生二次问题。
- 回归验收：库名含 `'`、`"`、反引号、`\`、空格、`;`、`--`、`/*`、超长与 Unicode；断言非法库名在建连前被明确拒绝，合法库名下 `dm_auth_user` 存在与不存在两条分支行为与现状一致，管理员重置结果不变，升级模式不受影响。
- 依据：`SysInitService.java:242-299,441-470,560-563`；`InitDBStatusDetector.java:150-167`；`InitController.java:82-95`；F-67 的注册与授权结论。仅静态检查，未执行 applyConfig、未连接数据库、未修改任何账号。

## F-294 [P3 当前不可达的桩实现] GitHub SCM provider 全部方法为假实现且 SPI 注册被注释，一旦启用会静默降级

- 现状（不可达）：`GithubPlugin.loadPlugin()` 只绑定 i18n 与图标 SPI，`dsPlugin.addService(new GithubDevopsScmProviderSpi())` 被注释，且这是全仓唯一被注释掉的 `addService` 调用。`DmScmServiceImpl.init()` 按 `PluginManager.findSpi(ScmProviderSpi.class, scmType.getProviderType().name())` 是否为 null 过滤可选 SCM 类型，因此 `ScmType.Github` 当前不会出现在可选列表；`ChangeActionForInit.checkoutSource()` 对 SPI 缺失也会走 `CICD_CHANGE_SCM_UNAVAILABLE_ERROR` 分支。本项当前不可达，不记为可利用缺陷。
- 桩实现内容（`GithubDevopsScmProviderSpi`）：`fetchRepoList()` 忽略 `accessToken` 与 `filter`，硬编码返回两个 clougence 仓库；`fetchBranchList()` 返回空列表；`validateScriptPath()` 返回空 `ScmPathValidation`（等价于恒通过）；`fetchServerVersion()` 返回 null；`readEvent()` 直接 `throw new UnsupportedOperationException()`；`downloadToLocal()` 只有 `// TODO` 与 `System.out.println`，不创建目录、不下载内容且正常返回。
- 若启用（取消一行注释）的后果：`checkoutSource()` 在 `downloadToLocal()` 无异常返回后无条件 `return true`；`initSqlItem()` 先 `deleteByChangeItemType(..., ChangeItemType.SQL)` 删除既有 SQL 变更项，再 `FileUtils.walkDown(scriptPath, ...)`——`FileUtils.walk()` 对不存在目录只是 `list()` 返回 null 得到空列表，不抛异常；于是 `changeList` 为空，`diffAlgorithm()` 返回空串，`initDiffSql()` 走 else 分支把变更置为 `ChangeStatus.CLOSED` 并发送 `CICD_CHANGE_SCM_NO_CHANGE`。即每次 push 都会被判为"无变更"并正常关闭，而配置期的仓库列表与脚本路径校验还全部给出成功假象。
- 附带问题：`readEvent()` 抛裸 `UnsupportedOperationException` 不符合本仓"插件执行过程中抛出的异常使用 ThirdPartyApiException"的约定，webhook 侧表现为 500 而非可读错误；`System.out.println` 出现在插件生产代码中，绕过 `@Slf4j`；插件带 i18n 与 `scm-icon.svg`，前端 `frontend/src/views/cicd/utils.js` 也保留 `Github: 'GitHub'` 显示名映射，容易被误认为已支持的 provider。
- 建议：要么删除 `plus-provider-github` 模块与前端显示名映射，要么补齐真实实现。在补齐前保留注册关闭，并把桩方法改为显式抛出 `ThirdPartyApiException`（"该 SCM 类型尚未实现"）而不是返回假成功值，避免任何一次误启用变成静默无变更。同时给 `checkoutSource()`/`initSqlItem()` 增加"下载后 checkout 目录不存在或零 SQL 文件"的显式失败分支，使任何 provider 的空下载都不会被解释为"无变更"，这一加固对 Gitee/GitLab 的空归档、错误 scriptPath 与归档根目录异常同样有效。
- 回归验收：Gitee/GitLab 正常 flow 不受影响；构造返回空归档或不存在目录的 provider，断言变更以明确错误失败而不是 CLOSED/无变更；GitHub 类型不出现在可选列表，直接以 `scmType=Github` 创建 SCM 配置被拒绝；webhook 对未实现 provider 返回可读错误而非 500 堆栈。
- 依据：`GithubPlugin.java:25-34`；`GithubDevopsScmProviderSpi.java:28-92`；`DmScmServiceImpl.java:56-72`；`ChangeActionForInit.java:117-176,178-205,207-252,270-294`；`ChangeActionForInitSnapshot.java:110-163`；`FileUtils.java:787-812`；`ScmType.java:28-40`；`frontend/src/views/cicd/utils.js:52-67`。仅静态检查，未安装插件、未启用 SPI 注册、未运行 CICD flow。
## F-295 [P1 条件性升级完整性风险] 多子句 ALTER 与语句级错误码忽略组合，部分应用的迁移被静默记为成功

- 机制：`AbstractUpgradeJavaMigration.safeExecute()`（`:51-58`）以**整条语句**为粒度吞掉 `IGNORABLE_ERROR_CODES = {1050, 1054, 1060, 1061, 1062, 1072, 1091, 1146}`（`:31`）。MySQL 8.0 的 InnoDB 原子 DDL 下，一条多子句 `ALTER TABLE` 中任一子句失败会使整条语句回滚并只返回**一个**错误码。因此当数据库处于混合状态时，一个"已应用/已不存在"的子句会让**同语句内其余所有子句被一并跳过**，而 Flyway 仍把该版本记为 SUCCESS；由于 Flyway 不会重跑成功版本，缺失的列/索引会永久留存且没有任何信号。
- 与 F-23 的边界：F-23 记录的是 1062 使 `V202610130004` 的唯一索引未创建，属该机制的单个实例；本项记录的是**语句粒度忽略 × 多子句 ALTER** 这一更广的组合缺陷，覆盖 1060/1061/1091/1054/1146 与 5 个脚本、涉及 `dm_ds`、`dm_change_flow`、`dm_change`、`dm_worker`、`dm_auth_user` 等核心表。两者需分别修复：F-23 需升级前 census 与升级后索引校验，本项需拆分语句并收紧忽略策略。
- 实例一（影响最大）`V202606150001__dm_ssh_config.afterMigrate()`：`dm_ds` 的单条 ALTER 含 18 个 `DROP COLUMN` 加 1 个 `DROP INDEX idx_parent_ds_id`（`:87-108`），`dm_ds_config_kv_4dm` 含 9 个 `DROP COLUMN`（`:111-121`），`dm_sys_user_conf` 含 7 个以上 `DROP COLUMN`（`:123-132`），全部经 `for (String sql : scripts) safeExecute(connection, sql)` 执行（`:137-139`）。只要其中任一列或索引已不存在即触发 1091，整条语句被跳过，其余旧列全部残留；而此时 `DataSourceConfigUnifyMigrator` 已经跑完、DO 与 mapper 也不再引用这些列，结果是遗留孤儿列（可能含 NOT NULL 无默认值，破坏后续 INSERT）、含明文凭据的旧列未按计划清除，以及 schema 与代码契约长期不一致。
- 实例二 `V202608060002__complete_consolidated_upgrade`：`ALTER TABLE dm_change_flow ADD COLUMN flow_type ..., ADD COLUMN ref_parent_flow_id ..., ADD KEY idx_flow_parent ...`（`:29-34`）与 `ALTER TABLE dm_change ADD COLUMN ref_batch_id ..., ADD COLUMN ref_parent_change_id ..., ADD KEY idx_change_batch_lock ..., ADD KEY idx_change_parent ...`（`:40-46`）。若 `flow_type` 或 `ref_batch_id` 已存在则报 1060，父流程/级联批次所依赖的 `ref_parent_flow_id`、`ref_parent_change_id` 与两个索引都不会创建；内置变更流与级联批次功能随后在运行期以 unknown column 失败。该脚本名为 consolidated upgrade，本就要面对混合状态，正是最容易触发的场景。
- 实例三 `V202605130001__worker_liveness_unify`：第一条 ALTER 含 3 个 `ADD COLUMN`（`:27-30`），第二条含 2 个 `ADD KEY` 且**依赖第一条新增的列**（`:32-34`）。第一条因 1060 被跳过后，第二条会以 1054 unknown column 失败并同样被吞，形成级联静默跳过：`conn_status`/`last_heartbeat_report_ms`/`last_heartbeat_ping_ms` 与 `idx_cluster_conn_status`/`idx_conn_hb` 全部缺失，Worker 存活与心跳查询退化为全表扫描或直接报错。
- 实例四/五：`V202605070017__init_saas_v2`（`:27-29`，2 个 `ADD COLUMN`）与 `V202606050001__dm_auth_user_account`（`:29-32`，3 个 `MODIFY COLUMN`，涉及 username/email/phone 的字符集与可空性收敛）。后者一旦部分跳过，`dm_auth_user` 会留下 collation 不一致的列，进而影响唯一性与比较语义。
- 反证（说明这是遗漏而非设计）：仓库内已存在正确写法且与之并存。`V202610130003__audit_chain_columns` 把 6 个 `ADD COLUMN` 与 3 个 `ADD KEY` 拆成 9 条单子句 ALTER；`V202610090001__dm_approval_outbound_bridge:49-55` 每个 `ADD COLUMN` 独立一条；`V202608060002` **自身**在 `:92-114` 也把每个 `DROP COLUMN` 拆成独立语句；`V202606050001:42-56` 同样逐条 DROP。即同一文件内两种写法并存，多子句形式属不一致。
- 次要问题：`safeExecute` 使用 `System.out.println` 输出被跳过的完整 SQL（`:56`），绕过 `@Slf4j`，既不符合本仓日志约定，也会把种子/数据迁移的 SQL 原文（可能含账号、邮箱等值）写入 stdout；被跳过的语句没有任何持久化审计，运维无法从 `flyway_schema_history` 或日志中判断哪些子句实际未生效。
- 建议：(1) 把这 5 个脚本中的多子句 ALTER 全部拆成单子句语句（历史 migration 不可改写，因此对已发布版本应新增一个"结构补齐校验/修复"migration 或在升级后校验阶段处理，不得就地修改历史脚本）；(2) 收紧忽略策略——只对**明确幂等的单子句 DDL** 忽略对应错误码，`DROP COLUMN`/`DROP INDEX` 的 1091 与 `INSERT` 的 1062 不应默认静默；(3) 在 `doUpgradeAndValidate()` 之后增加结构断言，按 `information_schema.columns`/`statistics` 校验关键列与索引确实存在，缺失即让升级失败而不是仅看 Flyway SUCCESS；(4) 把跳过事件改为 `log.warn` 并结构化记录脚本版本、语句与被忽略错误码，便于升级后排障。
- 回归验收：构造四类数据库状态——全新库、已部分应用（其中一列/一索引已存在或已删除）、由 consolidated baseline 建出的最新结构库、上次升级中途被 kill 的混合库；分别执行升级，断言每条子句的最终生效结果、`information_schema` 中列与索引齐全、结构断言在缺失时让升级失败并给出可读原因；覆盖 `dm_ds` 旧列确实被清除、`dm_change_flow.ref_parent_flow_id`/`dm_change.ref_parent_change_id`/`dm_worker.conn_status` 及其索引存在、`dm_auth_user` 三列 collation 一致；同时验证重复执行升级不会产生副作用。
- 依据：`AbstractUpgradeJavaMigration.java:31,36-42,51-58`；`V202606150001__dm_ssh_config.java:82-139`；`V202608060002__complete_consolidated_upgrade.java:26-46,92-114,119-121`；`V202605130001__worker_liveness_unify.java:25-35`；`V202605070017__init_saas_v2.java:25-30`；`V202606050001__dm_auth_user_account.java:27-56`；对照 `V202610130003__audit_chain_columns.java`、`V202610090001__dm_approval_outbound_bridge.java:49-55`；`DmFlywayInit.java:96-102`。仅静态检查迁移源码与错误码策略，未连接数据库、未执行任何 migration、未修改历史脚本。

## F-296 [P2 确认死代码遗留高危语句形态] 5 个零调用 mapper 方法未清理，其中含全仓唯一一条无 WHERE 的 UPDATE

- 判定方法：对 `cgdm-dao` 全部 67 个 mapper XML 的 607 条语句做静态解析（展开 `<include>` 后检查租户列与 WHERE 形态），再对候选方法在 `backend/` 全量（含 `src/test`）以固定字符串检索调用点。下列 5 个方法均**只有接口声明与 XML 语句、零调用方**。
- 团队自身标准已有先例：`DmMonOpAuditMapper.xml:105-106` 留有注释「C8 M1 (M1.4): the clearData dead method (still pointing at the pre-rename table operation_audit, zero callers repository-wide) was REMOVED.」，即同一 mapper 里已按"指向旧表名 + 全仓零调用"的标准删除过一个死方法。本项记录的是该轮清理未覆盖的同类残留，且残留形态更危险。
- 残留一（最危险）`DmDsTagMapper.updateForDesktop`：XML 为 `UPDATE data_source_tag SET gmt_modified = NOW(), uid = #{uid}`，**完全没有 WHERE 子句**，是全仓 607 条语句中唯一一条无 WHERE 的 UPDATE/DELETE。它引用的表名 `data_source_tag` 在全仓（迁移脚本、其他 mapper、SQL、打包、文档）**只出现在这一条语句里**，同 mapper 其余语句一律使用 `dm_ds_tag`，没有任何迁移创建过 `data_source_tag`。若被误接线：在当前库上以 1146 失败；在仍保留桌面端时代旧表的库上则**无条件把全表每一行的 uid 改写为同一个用户**，属跨用户数据破坏且无范围约束。违反本仓「没用到的字段、方法、分支、返回值要删掉」。
- 残留二 `DmMonOpAuditMapper.queryByConditionJoinUrlAuth`：`WHERE 1 = 1` 之后全部是可选 `<if>`（startId/dateStart/dateEnd/securityLevel），**没有任何租户谓词**——`owner_uid`、`puid`、`uid` 三者皆无。一旦接线即返回全部租户的操作审计行（含 SQL 文本、资源标识、操作者）。这与同 mapper 中在用的 `pageByCondition`/`countByCondition`/`queryByCondition` 直接矛盾：它们经 `operationAuditCondition` 片段强制携带 `owner_uid = ?`，并由 `AuditChainColumnTest.operationAuditCondition_allChainParamsNull_sqlShapeUnchanged()` 断言"keeps the mandatory tenant predicate"。
- 残留三 `DmMonOpAuditMapper.queryByUidJoinUrlAuth`：仅按 `uid` 过滤单个用户，无 `owner_uid`/puid 租户作用域；对照在用的 `queryByUidsJoinUrlAuth`（`RdpOpAuditServiceImpl.java:213` 以 puid 调用）是正确形态。
- 残留四 `DmExecSqlAuditMapper.queryByCondition`：方法签名**根本没有 puid 参数**，XML 中 `uid` 过滤又包在 `<if test="uid != null and uid != ''">` 里，因此 uid 为空即无作用域。对照在用的 `pageByCondition`/`countByCondition`（`SqlAuditServiceImpl.java:59-60`）走 `sqlAuditCondition` 片段，强制 `AND uid IN (SELECT scoped_user.uid ... WHERE scoped_user.uid = #{puid} OR primary_user.uid = #{puid})`。该表是 SQL 执行审计，内容含 SQL 原文。
- 残留五 `DmDsMapper.queryCurrentDsTypes`：`SELECT data_source_type FROM dm_ds`，无 WHERE、无 DISTINCT、无租户过滤，是全表跨租户扫描；返回类型 `Set<DataSourceType>` 只在内存去重，不减少传输行数。
- 当前可达性：以上 5 个方法**当前均不可达**，因此不记为可利用越权。风险在于它们与在用方法同名或近名（`queryByCondition` 在 4 个 mapper 中各有一个语义不同的版本），后续做导出、留存清理或报表功能时极易被误选，而误选后不会有任何编译期或测试期信号——`AuditChainColumnTest:355` 的语句名数组里出现的 `queryByCondition` 指向的是 `DmMonOpAuditMapper` 版本，容易被误读为 SQL 审计版本也已被覆盖。
- 建议：按 `clearData` 的既有先例删除这 5 个方法与对应 XML 语句；确需保留能力时重建为带强制租户谓词的形式（`owner_uid`/`puid` 走 `<sql>` 公共片段而非 `<if>` 可选条件），并给 `updateForDesktop` 这类写语句补 WHERE 与影响行数断言。可加一条静态守卫测试：扫描全部 mapper XML，断言不存在无 WHERE 的 UPDATE/DELETE、且每条语句都命中租户列白名单或显式登记为全局语句。
- 回归验收：删除后全量编译与既有 mapper 测试通过；`data_source_tag` 在全仓无残留引用；新增守卫测试对无 WHERE 写语句、无租户谓词的审计查询能失败报警；对照 `AuditChainColumnTest` 的 `owner_uid = ?` 断言仍成立；`DmDsTagMapper` 的 `updateByDsAndUser`/`deleteByDsAndUser`（均按 `data_source_id + uid` 双条件）行为不变。
- 依据：`DmDsTagMapper.java:38`、`DmDsTagMapper.xml:82-88`；`DmMonOpAuditMapper.java:39,53`、`DmMonOpAuditMapper.xml:105-106,108-129,131-160`；`DmExecSqlAuditMapper.java:46`、`DmExecSqlAuditMapper.xml:59-96,210-244`；`DmDsMapper.java:103`、`DmDsMapper.xml:350-355`；`SqlAuditServiceImpl.java:59-60`；`RdpOpAuditServiceImpl.java:213,472`；`AuditChainColumnTest.java:346-362`。仅静态解析与全仓固定字符串检索，未执行 SQL、未连接数据库、未修改任何源码。

## F-297 [验证缺口已排除] MyBatis 命名参数解析依赖的 -parameters 已全局开启，255 个无 @Param 多参方法不构成缺陷

- 排查起因：`cgdm-dao` 中有 255 个 mapper 方法参数个数 ≥2 且至少一个参数缺少 `@Param`，而 XML 以 `#{uid}` 等**名称**引用参数。`buildSrc` 的 `com.clougence.java-conventions.gradle` 只设置 `options.release = 17`，未添加 `-parameters`；若该标志缺失，javac 会把参数名编译为 `arg0/arg1/...`，MyBatis `ParamNameResolver`（`useActualParamName` 默认 true）将无法解析名称，运行期抛 BindingException。
- 结论：**该假设不成立，不是缺陷**。根工程 `backend/build.gradle:1-8` 的 `subprojects` 块对所有子工程统一注入 `-parameters`（`if (!options.compilerArgs.contains('-parameters')) { options.compilerArgs << '-parameters' }`）并设置 UTF-8 编码。
- 权威证据：对已编译产物 `cgdm-dao/build/classes/java/main` 执行 `javap -v -p` 检查 `DmExecSqlAuditMapper`：`javap -p` 列出 11 个声明方法，`javap -v` 输出中 `MethodParameters` 属性出现 12 处（不少于声明方法数，即各方法均携带该属性），且 `queryByCondition(String, Long, Requester, SqlStatus, Date, Date, long, int)` 的真实参数名已被保留，证明编译期标志实际生效，命名参数解析可用。
- 记录理由：该形态在仓内规模很大（255 个方法），若不显式留下排除结论，后续审查极易重复提出并误判为 P1 运行期故障。审查纪律补充：判定构建期编译器标志时，必须同时检查根工程 `subprojects/allprojects` 块与 `buildSrc` 约定插件，不能只看其一；且不得以被 `head` 截断的 grep 结果作为"全仓无匹配"的依据（本次首轮排查正是因截断而得出错误结论，已由 javap 与根 build.gradle 复核纠正）。
- 依据：`backend/build.gradle:1-8`；`backend/buildSrc/src/main/groovy/com.clougence.java-conventions.gradle:76-78`；`javap -v -p` 对 `cgdm-dao/build/classes/java/main/.../execution/DmExecSqlAuditMapper.class` 的 MethodParameters 输出；`cgdm-dao` mapper 接口参数注解统计。仅静态检查与只读反编译，未运行构建、未执行测试、未修改源码。

## F-298 [P1 确认回滚材料生成缺陷] RollbackSqlGenerator 的文本级解析产生同名冲突、错表备份与非法 SQL，且均以成功语义上报

- 定位与影响面：`RollbackSqlGenerator` 是平台"回滚能力"的实际生成器，接在真实写入路径上——`GovTicketV2ServiceImpl.java:341`（提交）、`:1453`（重提交）、`:3240`，以及 `ApprovalControlServiceImpl.java:1156`（审批流，携带真实 `dsType`）。生成文本与其 `perStmtTypes` 分类会落入治理工单/审批记录，并经 `RecoveryTypeInferrer.java:317-366` 汇总为 `RecoveryType`。因此下列缺陷不是内部工具问题，而是直接削弱已交付的核心功能，且失败是静默的：每条都返回正常文本并附带肯定性 note（如"变更前备份表模板（WHERE 条件保留）"），同时把 `RecoveryType.BACKUP_TEMPLATE` 写入分类，使治理侧认为已具备备份材料。头部注释"执行前请人工确认"是唯一缓解，但长脚本中的人工复核很难发现下述问题。
- 缺陷一（确定性、最易触发）备份表名冲突：`generateForGroup()` 在循环外只计算一次 `timestamp = LocalDateTime.now().format(TS_FMT)`，而 `TS_FMT` 为 `yyyyMMddHHmm`（**分钟精度**）；`generateDmlRollback()` 用 `backupTable = table + "_bak_" + timestamp` 生成表名。因此同一脚本中对**同一张表**的两条以上 UPDATE/DELETE 会得到完全相同的备份表名，生成的脚本第二条 `CREATE TABLE` 必然以 MySQL 1050（表已存在）失败。`generateForStatement` 已经维护了逐语句的 `index++` 并写入 `StmtRecovery(groupOrdinal, index, ...)`，但该 index 未参与表名构造——修复所需信息已在手边却未使用。`generateCombined` 下每个 group 各自计算 timestamp，同一分钟内两个 group 命中同名表也会冲突。
- 缺陷二 表名误提取：`extractTableName()` 按固定顺序遍历 `List.of(P_UPDATE, P_DELETE, P_INSERT, P_DROP, P_TRUNCATE, P_ALTER)` 并使用 `m.find()`（非锚定到语句起始）。`generateForStatement()` 明明已经用 `upper.startsWith(...)` 判定了语句类型，却没有把该类型传给提取器。于是 `DELETE FROM t WHERE msg='UPDATE orders'` 会先命中 `P_UPDATE`，从字符串字面量里提取出 `orders`，生成 ``CREATE TABLE `orders_bak_...` AS SELECT * FROM `orders` WHERE msg='UPDATE orders';``——**备份了完全无关的表，真正的目标表 t 没有任何备份**。注释、`ORDER BY` 表达式或其他字面量中出现 DML 关键字都会触发同一问题。
- 缺陷三 WHERE 错位产生非法 SQL：`P_WHERE = \bWHERE\b\s+(.*)`（DOTALL）配合 `find()` 只取**第一个** WHERE，不区分顶层与子查询。`UPDATE t SET a=(SELECT max(b) FROM u WHERE u.id=t.id) WHERE t.x=1` 会把 `u.id=t.id) WHERE t.x=1` 当作 WHERE 文本，生成 ``CREATE TABLE `t_bak_...` AS SELECT * FROM `t` WHERE u.id=t.id) WHERE t.x=1;``——括号不配对且出现两个 WHERE，是必然执行失败的非法 SQL，而 note 仍声称"WHERE 条件保留"。SET 子句中的相关标量子查询是常见写法。
- 缺陷四 逗号语法多表 DML 漏判：`multiTable` 仅由 `P_JOIN`（`JOIN|INNER|LEFT|RIGHT|OUTER|CROSS|NATURAL|STRAIGHT_JOIN|USING`）判定，不含逗号语法。MySQL 的 `UPDATE t1, t2 SET t1.a=1, t2.b=2 WHERE t1.id=t2.id` 不含任何 JOIN 关键字，因此被判为单表；`extractTableName` 只返回 `t1`，生成 ``CREATE TABLE `t1_bak_...` AS SELECT * FROM `t1` WHERE t1.id=t2.id;``——引用了不在作用域内的 `t2`，SQL 非法，且 t2 的变更完全没有备份。反向误判也存在（字面量含 `USING`/`INNER` 会退化为全表备份），但那是安全方向，仅影响 note 语义。
- 缺陷五 `splitStatements()` 的词法覆盖不足：该方法只识别 `'`、`"` 与 `--` 行注释，未处理 (a) MySQL `#` 行注释——注释里的撇号（如 `# it's ok`）会翻转 `inSingle`，使其后**所有**分号都被视为字面量内字符，导致多条语句被合并成一条；(b) `/* ... */` 块注释——其中的分号会错误切断语句；(c) MySQL 反斜杠转义 `\'`（默认未开启 `NO_BACKSLASH_ESCAPES`）——转义引号被当作字面量结束，后续分号误切；(d) PostgreSQL 美元引用 `$$ ... $$` 与 `E'...'` 转义串。切分错误会直接改变逐语句回滚材料的边界与条数，进而影响 `StmtRecovery` 的 index 与 `RecoveryTypeInferrer` 的按序配对（该处依赖 `entries.sort(comparingInt(getIndex))` 与语句序对齐）。
- 缺陷六 备份表标识符长度未校验：后缀 `_bak_` 加 12 位时间戳共 17 字符，MySQL 标识符上限 64，因此表名 ≥48 字符时 `CREATE TABLE` 以 1059 失败。生成期没有任何长度检查或截断策略。
- 验证缺口：`RollbackSqlGeneratorTest`（367 行、29 个用例）覆盖了有/无 WHERE、JOIN 退化、INSERT/DROP/TRUNCATE/ALTER 模板、多语句、限定名取末段、空白与垃圾输入、PG 双引号形态、combined 分组编号等正常路径，质量较好；但上述六项**均无对应用例**。特别是 `multiStatement_generatesPerStatementSegments` 刻意使用 t1/t2/t3 三张**不同**的表，因此完全绕过了缺陷一；`delete_multiTableJoin_degradesToFullTableBackup` 使用 JOIN 关键字，绕过了缺陷四的逗号语法。
- 建议：(1) 备份表名纳入语句序号并加长度校验，形如 `<table>_bak_<yyyyMMddHHmmss>_<index>`，超长按确定性规则截断并保留可辨识后缀，生成后对同批表名做唯一性断言；(2) `extractTableName` 接收已由 `startsWith` 判定的语句类型，只匹配对应模式并锚定到语句起始（`lookingAt` 或先剥离前导注释），不再全串 `find()`；(3) WHERE 提取改为带括号深度计数的扫描，只接受深度 0 的顶层 WHERE，遇到子查询前置 WHERE 时显式退化为全表备份并把 note 改为"WHERE 无法可靠提取"，不得声称"WHERE 条件保留"；(4) `multiTable` 判定补充逗号语法（表引用列表中出现逗号即视为多表）并对无法可靠判定的形态一律退化为全表备份；(5) `splitStatements` 补齐 `#`、`/* */`、反斜杠转义与 PG 美元引用，或在无法可靠切分时整体退化为"需人工编写"而不是产出可能错切的材料；(6) 任何退化与解析失败都应体现在 `RecoveryType` 与 note 上，避免把不可用材料上报为 `BACKUP_TEMPLATE`。更根本的方向是复用仓内已有的 ANTLR/DSL 解析能力替代文本正则（若设计 D7 明确要求文本级实现，则至少补齐上述边界并以用例锁定）。
- 回归验收：同一脚本内对同一张表的多条 UPDATE/DELETE（2 条、5 条、跨分钟边界）生成的备份表名互不相同且均可执行；`DELETE FROM t WHERE msg='UPDATE orders'`、注释中含 DML 关键字、`ORDER BY` 含关键字等用例提取到正确目标表；SET 子句含相关标量子查询的 UPDATE 不产生非法 SQL 且 note 如实描述退化；`UPDATE t1, t2 SET ...` 逗号多表被判为多表并退化；含 `#` 注释（带撇号）、`/* ; */` 块注释、`\'` 转义、PG `$$...$$` 的脚本切分条数正确；表名 48/63/64/65 字符边界的标识符长度处理明确；MySQL 与 PostgreSQL 两种方言下以上用例均通过，且 `RecoveryTypeInferrer` 的逐语句配对在退化场景下仍与语句序一致。
- 依据：`RollbackSqlGenerator.java:80-97`（HEADER_COMMENT、TS_FMT 与全部正则常量 P_UPDATE/P_DELETE/P_INSERT/P_DROP/P_TRUNCATE/P_ALTER/P_WHERE/P_JOIN）、`:203-236`（generateForGroup 与循环外一次性 timestamp 计算）、`:246-270`（generateForStatement 的 startsWith 类型分派）、`:277-298`（generateDmlRollback 与 backupTable 构造）、`:345-388`（extractTableName 固定顺序 find、extractWhereClause 取首个 WHERE、lastComponent）、`:403-405`（quoteIdent）、`:426-471`（splitStatements）；`GovTicketV2ServiceImpl.java:341,1453,3240`；`ApprovalControlServiceImpl.java:1156`；`RecoveryTypeInferrer.java:317-366`；`RollbackSqlGeneratorTest.java:132-153`。仅静态执行链推演与用例比对，未运行测试、未连接数据库、未执行任何生成的回滚 SQL。

## F-299 [P2 条件性终态标记丢失] DML 分批取消分支漏判窗口崩溃，可绕过人工裁决守卫造成静默重放双写

- 结论（确认缺陷，触发条件窄）：`DmlBatchAsyncTask.executeTask` 的取消分支在冻结段 summary 时只判定"SKIP 裁决未消费"，漏判"窗口崩溃"（`intent != null` 且 `retryPending != TRUE`），而同一方法 step 2 的重启恢复与 sweep 侧全部三处终态都使用完整析取。两侧对同一份契约实现不一致；一旦取消分支抢先于 step 2 执行，`unresolvedIntent` 标记永久丢失，`retryGroup` 的人工裁决守卫被绕过，已提交的批次会被静默重放。
- 契约原文：`TicketSegmentService.isUnresolvedSummary`（`:512-523`）的 javadoc 声明该标记是 "the authoritative carrier every UNRESOLVED terminal writes: the task tick's writeBackTerminal, the sweep dead-judge and the sweep FAILURE/CANCEL replay all freeze unresolvedIntent + intentSeq"。取消分支正是 task tick 的 writeBackTerminal 之一，未满足该声明。
- 两侧对照（同一文件内五个终态的第三个实参）：取消分支 `:162-164` 传 `skipVerdictPending(cfg)`，只有 SKIP 一项；step 2 `:179-190` 条件为 `cp.getIntent() != null && !Boolean.TRUE.equals(cp.getIntent().getRetryPending())`，终态传 `true`；UNKNOWN_FAILED `:230-241` 硬编码 `true`；SAFE_FAILED `:213-228` 先 `cp.setIntent(null)`（零影响已证）再传 `skipVerdictPending(cfg)`，正确；COMPLETED `:205-212` 传 `false`，正确（`:444` 已清 intent）。sweep 侧 `TicketSegmentService:903`（FAILURE/CANCEL 终态重放）与 `:938-939`（心跳死判）均为 `isUnresolvedIntent(cp) || isSkipVerdictPending(cfg)`。
- 触发链（必须先由进程崩溃把窗口崩溃形态写进 carrier）：intent 在 `:415-426` 于批次语句执行之前落盘，此时 `retryPending` 未置位即为 ¬TRUE；直到 `:546-561` 的 done 写入才清除。因此"批已提交、done 未写"的窗口覆盖边界 SELECT + 批次语句 + 提交的全过程。进程在该窗口内死亡后 DB 行为 RUNNING；console 重启时 `DmExecAsyncTaskMapper.xml:55-65`（`resetAsyncTaskStatus`）把本机 RUNNING 改成 WAIT_START 重新派发。若运维在"派发器已置 RUNNING 且实例已入 `scheduleTaskMap`"之后、"worker 执行到 `:156` 的 `isCancel()`"之前点击停止：`DmlBatchControlService.stop`（`:148-171`）放行（`:154-160` 只拒 WAIT_START / PAUSING / CANCELING / 终态），`cancelSchedule` 置 CANCELING 并 `setInterrupted(CANCEL)`（`AsyncTaskServiceImpl:326-347`），worker 随后在 `:156` 读到取消，走 `:162-164`，summary 无 `unresolvedIntent`。
- 竞态窗口宽度（不夸大）：`:134` 到 `:156` 之间只有 `parseTaskConfig`（JSON 解析）、`queryAsyncTaskByBizId`（一次 console-DB 往返）与 `ensureEstimatedRows`；后者经核实为纯内存赋值（`:919-923`，不做 COUNT），故窗口为毫秒级。future 仍在队列、worker 尚未取走时 `f.cancel()` 会使 executeTask 根本不执行，DB 落 CANCEL，由 sweep `:899-911` 用正确析取补写标记并告警，不构成缺陷。
- 无补偿路径：`writeBackTerminal`（`:806-818`）经 `DmlBatchCompletionService.onBatchTerminal` 走 CAS 推进段终态；sweep 探针只处理仍为 EXECUTING 的段（`:900-902` 注释自述 "unreachable here because the segment is still EXECUTING"），段一旦推进即无法再纠正。取消分支也不调用 `persistConfigQuietly`、不清 intent，carrier 上的崩溃痕迹随之失去唯一读者。
- 影响：守卫 `:357` 读不到标记 → `retryGroup` 不再要求 RERUN_BATCH/SKIP_BATCH 裁决 → `:374` 的 `extractDmlBatchDoneCheckpoint` 按设计只继承 cursor、剥离 intent（`:401` javadoc 自述 "The intent side is deliberately NOT inherited"）→ 新任务从 cursor=lo 重新推导同一 (lo, hi] 批次并重执行。对非幂等 UPDATE（如 `SET cnt = cnt + 1`）即静默双写，且 summary、告警与审计三处都显示为一次正常的用户终止加人工重跑。这正是 option C 设计要防的后果。
- 定级说明：后果为 P1 级（生产数据静默双写 + 人工裁决守卫失效），但触发需要"进程在提交-记账窗口内崩溃"叠加"毫秒级竞态内点击停止"，故记为 P2 条件性缺陷。
- 修复建议：取消分支与 step 2 使用同一判定，即第三实参改为窗口崩溃判定与 `skipVerdictPending(cfg)` 的析取；窗口崩溃判定直接复用 `TicketSegmentService.isUnresolvedIntent(cp)`（已是 public static，测试亦直接调用），不要在 `DmlBatchAsyncTask` 内再写一份同义逻辑。更稳妥的做法是把 step 1 与 step 2 的先后顺序调换：窗口崩溃是既成事实，应先取证并写 UNRESOLVED 终态，再响应取消/暂停控制指令。同时把 `:158-161` 的注释从"一项"补齐为"两项"。
- 回归验收：构造 carrier 为 `intent{seq=N, retryPending=null}` + `cursor=lo` 且 `pendingResolution` 为空的任务，置 `interrupted=CANCEL` 后调用 executeTask，断言段 summary 含 `unresolvedIntent=true` 与 `intentSeq=N`、`registerDmlUnresolvedAlert` 被触发；随后 retryGroup 不带 resolution 必须以 `GOV_TICKET_V2_DML_BATCH_RESOLUTION_REQUIRED` 拒绝，带 SKIP_BATCH 时首个 tick 走 `runSkipTick` 而非重执行批次。反向断言：`intent=null` 或 `retryPending=true` 时取消仍写不含标记的 summary，不得过度冻结（否则正常的批次边界终止会被无谓地要求人工裁决）。
- 依据：`DmlBatchAsyncTask.java:129,134,153,155-168,169-177,179-190,205-212,213-228,230-241,243-251,283-302,305-319,415-426,444,500-561,806-818,825-855,860-863,919-923`；`TicketSegmentService.java:348-378,401,512-523,899-911,903,917-924,938-939,983-987,996-1000,1013`；`DmlBatchControlService.java:53-70,105-126,148-171`；`AsyncTaskServiceImpl.java:71-74,262,326-350,376-406,409-417,421-428`；`AsyncTask.java:44,50-56,73-77`；`DmExecAsyncTaskMapper.xml:55-65,67-77,79-89`。仅静态执行链推演，未运行测试、未连接数据库、未触发任何真实取消或重放。

## F-300 [P3 确认死代码] DML 分批 RETRY_EXHAUSTED 分支与 exhausted 工厂零调用，真实重试耗尽走 SAFE_FAILED

- 结论：`TickResult.exhausted(long, String)`（`:298`）在全仓 main 与 test 中零调用点；`TickOutcome.RETRY_EXHAUSTED`（`:129`）只出现在枚举声明与 `case RETRY_EXHAUSTED`（`:243-251`）两处，该 case 不可达。
- 真实路径：重试耗尽判定在 `:524` `if (retryCount > params.getMaxBatchRetries())` → `throw new TickFailure(false, ...)`（`:525-528`）→ `TickFailure.toResult()`（`:317-319`，`unknown ? TickResult.unknown : TickResult.safe`）→ `TickResult.safe` → `case SAFE_FAILED`（`:213-228`）：清 intent、写 `summary(cp, detail, skipVerdictPending(cfg))`、`failedTaskDoNotPause`。语义正确——DB 级错误由语句原子性证明零写入影响（`:512-514` 注释），故按 SAFE 处理并允许 retryGroup 从 cursor 直接续跑，无需人工裁决。
- 重试有上界：`maxBatchRetries` 是编译期常量（`DmlBatchEffectiveParams.java:33,53`，设计 §7.2 刻意不做 KV），不存在无限重试；审查结论中不得把该区域描述为"重试无上限"。
- 隐患：死分支内 `:248` 硬编码 `summary(cp, result.detail, false)`。若后人把某个会留下未决 intent 的路径改接到 `TickResult.exhausted`，这个 `false` 会直接复制 F-299 的标记丢失后果，而编译与现有测试都不会报警。
- 违反仓库规则：AGENTS.md"没用到的字段、方法、分支、返回值要删掉"。
- 修复建议：删除 `TickResult.exhausted`、`TickOutcome.RETRY_EXHAUSTED` 与 `case RETRY_EXHAUSTED` 整块。若确需保留"耗尽"语义用于日志或文案区分，改为在 SAFE_FAILED 分支内依据 detail 或新增布尔字段区分，不保留不可达的 switch case。
- 回归验收：删除后 `:524` 抛出的耗尽路径仍落 SAFE_FAILED（断言段 status=FAILED、summary 不含 `unresolvedIntent`、intent 被清空、retryGroup 无需 resolution 即可续跑）；全仓 grep `RETRY_EXHAUSTED` 与 `exhausted(` 无残留。
- 依据：`DmlBatchAsyncTask.java:129,213-228,243-251,283-302,298,305-319,512-531`；`DmlBatchEffectiveParams.java:33,53`；全仓 grep（含 test 目录）确认零调用。仅静态检查，未运行测试。

## F-301 [P3 条件性可观测性缺口] 窗口崩溃批次可随 PAUSE 无限期静默滞留，不触发 UNRESOLVED 告警

- 结论：暂停分支（`:169-177`）同样排在 step 2 之前，且只写 carrier 心跳（`lastStatus=PAUSED`）、不写任何段终态；而 sweep 对 PAUSE 是 `TicketSegmentService:922-924` `return; // controlled pause — healthy regardless of heartbeat age`，即不做心跳死判。两者叠加使一个已发生窗口崩溃的批次能以 PAUSE 状态无限期滞留，期间既不冻结 `unresolvedIntent`，也不触发 `registerDmlUnresolvedAlert`（`:1013` 起，只在终态写入路径内被调用：`:689`、`:910`、`:1133`）。
- 触发链：进程在提交-记账窗口内崩溃 → 重启 RUNNING→WAIT_START（`DmExecAsyncTaskMapper.xml:55-65`）→ 派发为 RUNNING → 运维在 `:156` 之前的毫秒级窗口点击暂停（`DmlBatchControlService.pause:105-126` 放行 RUNNING/BLOCK）→ 暂停分支返回，DB 落 PAUSE → sweep 永久视为健康。
- 不构成数据正确性缺陷（最终一致）：运维点恢复 → `resumeTask` PAUSE→WAIT_START（`AsyncTaskServiceImpl:421-428`）→ 新 tick 的 step 2 命中 → UNRESOLVED + 标记 + 告警；运维点停止 → `cancelTask` 对 PAUSE 直接改 DB 为 CANCEL 而不进 executeTask（`:376-406`）→ sweep `:899-911` 用正确析取补写标记并告警。两条出口都收敛。
- 风险：滞留期间无人知晓有一批结果未知的 DML 已提交，工单在界面上只呈现为"已暂停"；若该工单长期无人处理，运维对生产数据真实状态的认知与实际脱节，与 N2 设计"窗口崩溃必须让人知道"的意图相悖。
- 修复建议：与 F-299 同源——把窗口崩溃判定提到 step 1 之前统一处理（先取证后响应控制指令）；或在暂停分支内检测到 `isUnresolvedIntent(cp)` 时补一次告警注册（需先确认 `registerDmlUnresolvedAlert` 在非终态下调用是幂等且安全的，其 exactly-once 目前依赖段 CAS 上游）。
- 回归验收：carrier 为窗口崩溃形态的任务在 isPause 分支返回后，一个 sweep 周期内产生可观测信号（告警或 summary 标记之一）；恢复与停止两条出口仍分别落 UNRESOLVED 终态与 sweep 补写终态，且告警不重复推送。
- 依据：`DmlBatchAsyncTask.java:155-190,169-177,179-190`；`TicketSegmentService.java:899-911,917-924,938-939,1013,1133`；`DmlBatchControlService.java:105-126`；`AsyncTaskServiceImpl.java:376-406,421-428`；`DmExecAsyncTaskMapper.xml:55-65,79-89`。仅静态执行链推演，未运行测试、未连接数据库。

## F-302 [P1 条件性发布链回写缺口] /ghost/stop 的确定性回写只认工单绑定，发布绑定形态无任何主回写，终止可被判成功

- 结论（确认缺陷，与 F-134 同族但根因不同）：`GhostServiceImpl.stop` 的"主回写"守卫是 `cfg.getTicketId() != null && cfg.getGroupId() != null`（`:1020`），只覆盖工单绑定形态。ADR-013 M2 的发布绑定形态（`releaseStmtId != null`，与工单对互斥，见 `GhostServiceImpl:644-648` 注释与 `GhostAsyncTask.isTicketBound/isReleaseBound:193-201`）走不到任何回写；而 `GhostAsyncTask` 的 `isInterrupted()` 分支按设计**刻意不回写**（`:115-138` 注释："a Stop/Close termination is written back deterministically by the console stop endpoint ... with the sweep liveness probe as the backstop"）。于是发布形态的用户终止只剩两个竞态出口和一个会把 COMPLETE 推断为成功的兜底扫描。
- 三条出口的逐条推演（发布绑定 + 用户点 /ghost/stop）：
  - 出口 A（正确，竞态）：`invokeControl(STOP)` 置 panic 后，轮询在 1 秒 tick（`:147`）内读到工具状态 ABORTED。`isToolTerminal` 判定在 `:96`，**先于** `:115` 的 `isInterrupted()`，故走 `:107-110`：`success = STATUS_COMPLETED.equals(status)` 为 false → `writeBackTerminal(false, ...)` → `onReleaseGhostTerminal` → 段 FAILED。但 `stop()` 自身注释即承认"The dock CANCEL below usually wins the race against the poller, so the ABORTED tool-status hook may never fire"（`:1016-1019`），panic 生效需要时间，此出口不可依赖。
  - 出口 B（正确，竞态）：`cancelTask`（`:1030`）→ `cancelSchedule` 置 CANCELING + `setInterrupted(CANCEL)` + `f.cancel()`（`AsyncTaskServiceImpl:326-347`），且 f.cancel 抢先落库 → DB 终态 CANCEL → 发布补偿扫描 `ReleaseSegmentService:667-671` 走 FAILURE/CANCEL 分支 → 段 FAILED。
  - 出口 C（错误）：worker 已进入 tick 且工具状态仍非终态 → `:115` `isInterrupted()` 命中 → `:130-131` 只释放会话、不回写 → `:136` `finishTask(null)` 抢先落库 → DB 终态 **COMPLETE** → 发布补偿扫描 `ReleaseSegmentService:660-666` `if (status == AsyncTaskStatus.COMPLETE)` → `advanceUnderLock(..., true, ...)` → 段判**成功**并推进后继发布语句与汇总。用户主动终止的生产迁移被记为成功，影子表残留、目标表结构未变更。
- 与 F-134 的关系：F-134 描述的是补偿扫描"由 AsyncTask.COMPLETE 推断迁移成功"这一错误推断，其触发条件写作"ABORTED→COMPLETE 加丢失失败回调"，即需要 `onReleaseGhostTerminal` 抛异常或事务失败。本项说明该前置条件对发布形态**并不必要**：`stop()` 根本没有尝试回写，任务钩子也按设计不回写，因此只要出口 C 的 finishTask 抢跑即可触发同一后果。F-134 的实际触发概率因此显著高于其台账描述；修复 F-134 的错误推断仍是根治手段，但补齐本项的主回写覆盖是同等必要的第二道防线。
- 工单形态为何不受影响（对照，负结果）：同一竞态下工单形态有 `:1020-1027` 的确定性主回写先落 FAILED，且 `TicketSegmentService.probeGhostSegmentUnderLock:1057-1061` 对**任何**终态任务一律判 FAILED（"ghost completion writeback lost"），不区分 COMPLETE/CANCEL/FAILURE，是 fail-closed 的。发布侧 `ReleaseSegmentService:660-671` 单独给 COMPLETE 开了成功推断分支，两侧语义不一致，与其自称的 mirror 契约相悖。
- 可达性已核实（不是理论路径）：`GhostController` 的 `/ghost/stop`（`:130-139`）与 `/ghost/close`（`:141-149`）都只带 `@RequestAuth(DM_GHOST_EXEC)`，服务层唯一校验是 `requireTenantTask`（`GhostServiceImpl:1476-1483`，仅校验 `resolveTenantUids(puid).contains(task.getUid())`），**无任何绑定形态限制**；`/ghost/tasks`（`:1165-1172`）按 `uid in tenantUids` 列举全部 gh-ost 任务且不过滤形态，发布任务 `submitTask(uid, config)` 用的正是租户 uid（`:661`）并 `setShowInDock(true)`（`:655`），因此发布绑定的迁移在列表与 dock 中均可见、可被终止。发布链侧另有 `cancelRelease`，但其语义是 RETURNED → CANCELLED 的执行前取消（`ProdReleaseServiceImpl:1049-1090`），不能中止在飞迁移，故不存在替代的发布侧终止入口。
- 修复建议：把 `:1020` 的守卫改为按形态路由，直接复用 `GhostAsyncTask.writeBackTerminal` 已有的互斥分派语义——工单绑定调 `onGhostTerminal`，发布绑定调 `releaseSegmentService.onReleaseGhostTerminal(cfg.getReleaseStmtId(), cfg.getSegmentIndex(), false, "terminated by user (panic flag)")`，两者皆空则跳过，两者皆有则告警跳过；并保持 never-throw（回写失败不得阻断 stop 本身）。同时按 F-134 的建议修掉 `ReleaseSegmentService:660-666` 的 COMPLETE→成功推断，改为与工单侧一致的 fail-closed（终态但段仍 EXECUTING 一律 FAILED），除非能读到独立的工具终态证据表明 COMPLETED。
- 回归验收：发布绑定任务分别构造三种时序——(1) 工具先落 ABORTED、(2) f.cancel 先落 CANCEL、(3) finishTask 先落 COMPLETE——断言三种情况下发布段与 `dm_prod_release_stmt.exec_status` 均为 FAILED、后继发布语句未被派发、`RELEASE_STMT_FAILED` 事件恰好一条、sidecar GHOST 槽位被释放；再叠加 `onReleaseGhostTerminal` 抛异常的注入，断言补偿扫描仍判 FAILED。工单绑定形态的既有用例（`GhostAsyncTaskTicketHookTest`、`GhostGroupCompletionServiceTest`、`GhostDispatchTest`）必须零回归。
- 依据：`GhostServiceImpl.java:634-661,644-648,1012-1032,1015,1016-1019,1020-1027,1030,1035-1041,1165-1172,1476-1483`；`GhostAsyncTask.java:66-90,68,78-88,93-113,96,107-110,115-138,130-131,136,147,166-192,193-201`；`GhostController.java:110-149,130-139,136-137,141-149,146`；`ReleaseSegmentService.java:452,649-680,660-666,667-671,870`；`TicketSegmentService.java:1049-1070,1057-1061`；`AsyncTaskServiceImpl.java:326-350,376-406`；`ProdReleaseServiceImpl.java:1049-1090`。仅静态执行链推演，未运行测试、未连接 sidecar 或数据库、未启动任何真实 gh-ost 迁移。

## F-303 [P3 确认审计与形态守卫缺口] /ghost/close 可关闭工单/发布绑定的在飞迁移会话且完全不入审计

- 结论：`GhostServiceImpl.close`（`:1035-1041`）对任意通过租户校验的会话执行 `toolsService.closeSession` + `cancelTask`，无绑定形态守卫；控制器侧注释明确"session release is housekeeping, not in the R10 audit set"（`GhostController:146`），因此**不产生任何审计记录**。对照 `/ghost/stop` 以 `SecurityLevel.HIGH` + `AuditType.GHOST_STOP` 入审计，理由正是"terminating a live migration is a high-impact decision (shadow table left behind)"（`:136-137`）。两者对链式绑定形态的实际影响同级（都会中止在飞迁移并可能留下影子表），审计待遇却不同。
- 数据正确性经核实**不受影响**（负结果，避免夸大）：`close` 会真正关闭会话，轮询下一 tick 在 `:68` `hasSession` 为 false，且该分支位于 `:115` `isInterrupted()` **之前**，故链式绑定形态命中 `:78-88` 的 R3 分支——`lastStatus` 非 FAILED 时判 "ghost session lost before a terminal status (result unknown)" 并 `writeBackTerminal(false, ...)`，工单侧段 FAILED、发布侧 `onReleaseGhostTerminal(false)`。若 `f.cancel()` 抢先使 tick 不再执行，DB 落 CANCEL，工单侧 `TicketSegmentService:1057-1061` 与发布侧 `ReleaseSegmentService:667-671` 均判 FAILED。两条路径都 fail-closed，因此本项不按正确性缺陷定级。
- 风险：治理链拥有生命周期的迁移会话可被一个自认为"仅做清理"的入口终止，且事后无操作人、无时间、无会话标识的审计痕迹；影子表残留与迁移中止的归因只能靠 sidecar 日志。与 F-302 叠加时，发布形态的实际判定仍取决于 `close` 与轮询的时序，但即便判定正确，也缺失可追溯性。
- 修复建议：`close` 增加形态守卫——链式绑定（`isChainBound`）会话拒绝直接 close 并要求走 `/ghost/stop`（返回明确的国际化错误），或允许但补齐回写与审计；若产品上确需保留清理能力，至少对链式绑定形态按 `SecurityLevel.HIGH` 入审计（新增 AuditType 或复用 GHOST_STOP），并在关闭前落一条包含 ticketId/groupId 或 releaseStmtId/segmentIndex 的治理事件。
- 回归验收：对工单绑定与发布绑定会话调用 `/ghost/close`，断言要么被拒绝并返回可读错误、要么产生一条 HIGH 级审计且段最终为 FAILED；standalone 形态的既有 close 行为（保留会话日志取证、由 close 释放槽位）零回归；`GhostServiceImplTest` 中 standalone close 相关用例不需修改。
- 依据：`GhostServiceImpl.java:1035-1041,1476-1483`；`GhostController.java:130-139,136-137,141-149,146`；`GhostAsyncTask.java:66-90,68,78-88,115-138`；`TicketSegmentService.java:1057-1061`；`ReleaseSegmentService.java:660-671`。仅静态执行链推演，未运行测试、未调用任何接口、未连接 sidecar。

## F-304 [P1 条件性孤儿迁移] worker 关闭不清理工具会话，在飞 gh-ost 子进程成为孤儿并可能独立完成生产 cut-over

- 结论（确认缺陷）：sidecar 关闭路径上不存在任何销毁 gh-ost 子进程的代码。`ToolSessionManagerImpl.init()` 与 `stop()` 的方法体**整体被注释掉**（`:50-70`，含定时清理线程 `checkAndClearSession`），因此 `stop()` 既不遍历 `sessionMap` 关闭会话，也不触发 `GhostTools.close()` 的 panic→等待→强杀序列。全仓 sidecar 与 plus-online-ddl 插件中 `addShutdownHook`、`@PreDestroy`、`ContextClosedEvent` 命中均为 0；`destroyForcibly` 只有三处调用点，全部依赖显式 close 或 `startBlocking` 自身的 finally。
- 两条关闭路径都失效（已逐条核实）：
  - 正常 JVM 关闭信号：`DmWorkerLauncher.doStart:91-92` 把 `UnifiedPostConstructUtils.doDestroyConstruct(spring)` 放在 `ShutdownHook.joinShutdown()` 返回后的主线程，而 hook 本身不等待清理完成（详 F-509）；即使主线程取得执行机会，`ToolSessionManagerImpl.stop()` 的方法体仍为空注释，不会关闭 gh-ost 会话。`initSpring:75` 还显式关闭 Spring 自身的 shutdown hook。
  - 显式停止命令：`DmWorkerLauncher.doStop:95-98` 直接 `System.exit(1)`，注释自述"Delegating shutdown to catalina.sh stop/kill flow"，无任何会话清理。
- `startBlocking` 的 finally（`GhostExecutor:251-254`，`if (process.isAlive()) process.destroyForcibly()`）不能兜底：它运行在 `GhostTools.start:291-307` 创建的**守护线程**上（`runner.setDaemon(true)`），JVM 退出时守护线程被直接终止，不保证执行 finally；`System.exit(1)` 路径同理。
- 后果链：worker 重启/升级/OOM/被 kill 时，正在运行的 gh-ost 进程继续以原配置对生产库执行迁移，**包括 cut-over 换表**，而平台侧已失去全部控制句柄——无会话、无追踪任务、无并发额度记账、无 panic 标志可写。worker 重连后 `sessionMap` 为空，console 的 `hasSession` 返回 false，工单侧 `TicketSegmentService:1067-1069` 与发布侧 `ReleaseSegmentService:677-680` 均判 "ghost session lost (result unknown)" → 段 FAILED。于是出现最危险的组合：**平台报失败，而孤儿进程可能随后成功完成 cut-over**，生产表结构实际已变更但工单记录为失败。
- 二次损害：段 FAILED 后运维按正常流程 retryGroup/retry，会在孤儿 gh-ost 仍存活时启动第二个 gh-ost。代码自身已警告该后果——`GhostServiceImpl:664-668`："a user retry could double-launch a second gh-ost over the live one (initiallyDropGhostTable makes them delete each other's shadow table)"。由于 `initiallyDropGhostTable` 默认 true（`GhostOptionsDTO:54`、`GhostPluginConfig:79-81`），两个进程会互删对方的 `_t_gho`/`_t_ghc`，迁移在 cut-over 阶段失败并可能留下半成品影子表与残留旧表。
- 与 F-133 的区分：F-133 是"显式 close 与异步 spawn 交错"，其前提是有人调用了 close；本项是**根本没有任何 close 被调用**（关闭钩子为空实现），触发条件是 worker 进程终止这一常规运维动作（升级、重启、扩缩容），不需要竞态。两者修复位置不同：F-133 需要启动/关闭状态机，本项需要在 `ToolSessionManagerImpl.stop()` 内实现会话遍历关闭，并为 gh-ost 子进程增加独立于线程存活的销毁保证。
- 修复建议：(1) 实现 `ToolSessionManagerImpl.stop()`——逆序遍历 `sessionMap` 逐个 `toolSession.close()`，每个 close 独立 try/catch，全部完成后再清空 map；(2) `GhostExecutor` 在 spawn 成功后注册 JVM shutdown hook（或用 `Process.onExit()` + 一个非守护的看门狗）执行 panic 标志写入 + `destroyForcibly`，使进程销毁不依赖守护线程的 finally；(3) `doStop` 不要直接 `System.exit(1)`，改为先走 `doDestroyConstruct` 再退出；(4) console 侧在判定 "session lost" 为 FAILED 时，增加对目标库残留 `_t_gho`/`_t_ghc` 与旧表的探测证据（复用已有的 oldTable 捕获通道），把"孤儿可能仍在运行"如实呈现给运维，并在 retry 前强制要求确认无存活 gh-ost，避免二次损害。
- 回归验收：启动一个长迁移后分别以优雅关闭与 `System.exit` 两条路径终止 worker，断言 gh-ost 进程在关闭后不存在（`ps` 级别验证）、panic 标志被写入或被清理、`sessionMap` 清空；worker 重连后 console 判段 FAILED，且 retry 入口在检测到目标库存在残留影子表时拒绝或要求显式确认。既有 `GhostExecutorTest`/`GhostToolsTest` 零回归。
- 依据：`ToolSessionManagerImpl.java:42-76,50-58,59-70,104-106,131-144`；`DmWorkerLauncher.java:72-80,75,82-93,91-92,95-98`；`UnifiedPostConstructUtils.java:40-50`；`GhostExecutor.java:192-256,251-254,311-360,380-402`；`GhostTools.java:257-270,283-310,291-307`；`GhostServiceImpl.java:660-670,664-668`；`GhostOptionsDTO.java:54`；`GhostPluginConfig.java:79-81`；`TicketSegmentService.java:1049-1070,1067-1069`；`ReleaseSegmentService.java:649-680,677-680`。全仓 grep 确认 sidecar 与 plus-online-ddl 内无 `addShutdownHook`/`@PreDestroy`/`ContextClosedEvent`。仅静态执行链推演，未启动 gh-ost、未终止任何 worker 进程、未连接 sidecar 或数据库。

## F-305 [P2 条件性无停滞检测] gh-ost 迁移全链无停滞判定，卡死的迁移让工单段无限期 EXECUTING 并永久占用每 worker 仅 2 个的并发额度

- 结论：gh-ost 执行链上没有任何一处对"会话仍活着但迁移不再推进"做判定，四处证据：工单侧 sweep `TicketSegmentService:1064-1066` 仅 `if (hasSession(...)) return; // healthy`，无时效阈值，而同文件 DML 分支有 `dmlBatchStaleThresholdMillis`（`:1038-1047`，timeout + 2×max(interval,10s) + 60s）；发布侧 sweep `ReleaseSegmentService:674-676` 同形；追踪任务 `GhostAsyncTask:147` `delayTask(1, TimeUnit.SECONDS)` 无限轮询，无最大轮次、无启动时刻、无进度趋势比较；执行器 `GhostExecutor.startBlocking:192-256` 阻塞在 `pumpOutput` + `process.waitFor()`（`:229-230`）无总时长上限，且 `GhostProgressState` 全类无任何时间戳字段（grep `System.currentTimeMillis|lastTick|updatedAt` 命中 0），停滞在数据模型上不可表达。
- 容量放大已核实：sidecar 额度计数按 `toolName` 单键聚合、与数据源和租户无关（`AbstractToolsResourceManager:35-36,60-67`，`resourceCounter`/`resourceLimited` 的 key 是 `dsConfig.getToolName()`），GHOST 上限取自 `DmToolConfigServiceImpl:47-54` 的硬编码 2，槽位只在 `toolsObj.addCloseListener(() -> doClose(toolName, counter))`（`:72`）即会话关闭时归还；`doClose` 仅在计数归零时移除 map 条目（`:83-95`）。因此**单 worker 上两个卡死的迁移即可阻塞该 worker 上所有数据源的在线 DDL**，且不归零就永不重置。
- 与 F-137 的区分：F-137 是"会话已终态但关闭 RPC 失败导致槽位泄漏"；本项是"会话确实活着、迁移却永不推进"——前者清理失败，后者根本不存在触发清理的判定点。两者共用 cap=2 的放大效应，根因与修复位置不同。
- 触发场景（均为真实运维形态）：`--max-load`/`--critical-load` 长期越界导致持续 throttle；复制延迟长期高于阈值；cut-over 反复拿不到锁而无限重试；目标表上有长事务持有元数据锁。这些情况下 gh-ost 进程健康存活、`hasSession` 恒真、进度长时间不变。
- 影响：工单段无限期停在 EXECUTING，工单永不终态，审批链与发布链随之挂起；无告警（`registerDmlUnresolvedAlert` 只服务 DML_BATCH，GHOST 分支无对应机制）；运维只能人工翻 `/ghost/tasks` 或 dock 才能发现。
- 说明（避免夸大）：gh-ost 大表迁移合法运行数小时到数天，因此**不应**加硬性总时长上限；缺的是"停滞"判定而非"超时"判定。原始素材其实已具备——`AsyncTask.updateMessage`/`updateProcess` 每秒落库并刷新 `gmt_modified` 与 `process_value`（`DmExecAsyncTaskMapper.xml:314-322`），只是没有任何代码消费它做趋势判断。
- 修复建议：在 `GhostProgressState` 增加进度最后变化时间戳（或在 console 侧用已落库的 `process_value` 做周期比较），sweep 的 GHOST 分支在 `hasSession` 为真时追加停滞判定——例如进度在可配置阈值内无变化且工具状态非 userPaused 则写一条告警事件（**不直接判 FAILED**，避免误杀合法长迁移），并在工单/发布详情暴露"已停滞 N 小时"的显式信号。同时给额度耗尽一个可辨识出口：当前 `requestResource` 抛 `IndexOutOfBoundsException("the tool 'GHOST' usage reached 2/2")`，经 `translateGhostFailure:1276-1278` 落到通用 `GHOST_TOOL_FAILED` 文案，运维难以判断是容量问题。
- 回归验收：构造会话存活但进度连续 N 个探测周期不变的段，断言产生一条停滞告警事件且段状态不被改为 FAILED；构造进度持续推进的长迁移，断言零告警；构造 userPaused 会话，断言不判停滞；两个会话占满额度后第三次 launch 返回可辨识的容量错误码与文案。
- 依据：`TicketSegmentService.java:1038-1047,1049-1070,1064-1066,1067-1069`；`ReleaseSegmentService.java:649-680,674-676,677-680`；`GhostAsyncTask.java:93-147,147`；`GhostExecutor.java:192-256,229-230`；`GhostProgressState.java:68-81`（字段全表，无时间戳）；`AbstractToolsResourceManager.java:33-98,35-36,60-67,63,72,83-95`；`OnlineToolsResourceManagerImpl.java:33-68,53-55`；`DmToolConfigServiceImpl.java:40-58,47-54`；`DmExecAsyncTaskMapper.xml:314-322`；`GhostServiceImpl.java:1276-1278`。仅静态执行链推演，未运行测试、未启动 gh-ost、未连接 sidecar。

## F-306 [P3 确认状态消息被覆盖] gh-ost 追踪任务中断分支的终止原因被随后的进度回写无条件覆盖

- 结论：`GhostAsyncTask` 的 `isInterrupted()` 分支先写 `updateMessage("interrupt by Pause")`（`:124`）或 `updateMessage("interrupt by Stop/Close")`（`:130`），随后在 `:134` 无条件调用 `updateProcessAndMessage(statusDTO)`，而该方法第一件事就是 `this.updateMessage(statusDTO.getMessage())`（`:229-243`，仅在 `statusDTO == null` 时提前返回）。因此只要本轮取到了工具状态（正常路径必然如此——`:93` 刚取过且已通过 `:96` 的终态判定），终止原因消息立即被工具上一轮 RUNNING 阶段的文案覆盖。
- 落库与出站均已覆盖：`AsyncTask.updateMessage:79-83` 直接 `updateStatusMessage` 写库并同步内存 `taskDO.statusMsg`，随后 `:135` 的 `notifyAsyncEvent()` 推送的正是被覆盖后的值，因此 dock 与全局事件两条出站路径都看不到终止原因。
- 影响：任务以 `finishTask(null)` 结束（`:136`，result 为 null），最终 `statusMsg` 停留在迁移进行中的文案（含进度、lag、ETA），dock 呈现为"任务已结束但消息还在跑"。与 F-302（发布形态无回写）、F-303（close 不入审计）叠加后，一次发布链 gh-ost 终止在三处都不留可读痕迹。
- 仅当 `statusDTO == null` 时消息才幸存，而该情形意味着 `tailStatus` 返回空（会话已消失），通常先在 `:68` 的 `hasSession` 分支返回，属边缘路径。
- 修复建议：把 `:134` 的 `updateProcessAndMessage(statusDTO)` 移到 if/else 之前，或为中断分支拆出只更新进度不更新消息的方法，或把终止原因拼接进最终消息；同时 `finishTask(null)` 宜传入终止原因作为任务 result。
- 回归验收：构造 statusDTO 非空且状态为 RUNNING 的任务，分别置 PAUSE 与 CANCEL 中断标记后调用 executeTask，断言 `updateStatusMessage` 最后一次写入的文本包含中断原因、`finishTask` 的 result 非空；`GhostAsyncTaskTicketHookTest` 既有断言零回归。
- 依据：`GhostAsyncTask.java:68,93,96,115-138,124,130,134,136,229-243`；`AsyncTask.java:79-83`。仅静态执行链推演，未运行测试。

## F-307 [P3 确认插件异常类型违规] gh-ost 标志文件 I/O 失败抛 IllegalArgumentException，使 console 端 stop 在回写与取消之前整体中止

- 结论：`GhostExecutor` 的 `pause()`/`resume()`/`stop()` 在标志文件创建或删除失败时抛 `IllegalArgumentException`（`:324,341,358`），而 AGENTS.md 明确要求"在插件执行过程中抛出的异常使用 ThirdPartyApiException 类型抛出"，本插件自身也已定义 `GhostToolException` 并在其余全部路径一致使用（`:194,200,204,222,246,412,420,428` 与 `GhostTools:285,314`）。三处 flag-file 路径与 `GhostTools.invoke` 对未定义 methodKey 抛的 `IllegalStateException`（`:190`）是仅有的例外。
- 执行链后果（不只是风格问题）：`GhostTools.invoke(STOP)`（`:183-186`）直接调 `executor.stop()`，异常经 RPC 回到 console 的 `invokeTool`（`GhostServiceImpl:1080-1088`）→ `translateGhostFailure`；消息中无 `GHOST_[A-Z_]+` 码，落到通用 `GHOST_TOOL_FAILED`（`:1276-1278`）。而 `GhostServiceImpl.stop` 的顺序是 `invokeControl(STOP)`（`:1015`）→ 回写（`:1020-1027`）→ `cancelTask`（`:1030`），异常在第一步抛出会使后两步全部不执行：**gh-ost 继续运行、追踪任务继续轮询、段状态不变**，用户只看到一条通用失败文案；且因为 panic 标志没写成，重试 stop 会重复走同一条失败路径。
- 触发条件（含一条可复现竞态）：`GhostTools.start:283-310` 在守护线程上异步执行 `startBlocking`，并**立即返回** success；而 `initFileDir()` 只在 `startBlocking:197` 内调用。因此 START 返回后、runner 线程尚未执行到 `:197` 之前，`invoke(STOP)`/`invoke(PAUSE)` 会通过 `requireExecutor()`（只校验 `executor != null`，该字段在 init 阶段即已赋值，`:312-316`）并对一个**父目录尚不存在**的路径调用 `createNewFile()`，抛 IOException → `IllegalArgumentException`。其余触发形态为 `fileDir` 不可写（磁盘满、权限变更、目录被外部清理）。
- 修复建议：三处改为 `throw new GhostToolException(CODE_EXEC_FAILED, ...)`（或新增 CODE_CONTROL_FAILED），`GhostTools:190` 同改；`GhostExecutor.stop()/pause()` 内部先确保 `initFileDir()` 已执行（幂等，代价仅一次 exists 判断），消除上述竞态；console 端 `stop` 把 `invokeControl` 失败降级为"记录 + 继续执行回写与 cancelTask"——终止意图已由用户表达，panic 标志写不进去不应阻断状态收敛（`cancelTask` 与 sweep 仍能把段判 FAILED）。
- 回归验收：注入标志文件创建失败，断言 `/ghost/stop` 仍完成回写与 cancelTask、段最终 FAILED、返回文案含可辨识的 GHOST_ 错误码；在 START 返回后 0 毫秒内调用 stop/pause（runner 线程加屏障）断言不抛 IOException 派生异常；正常路径下 pause/resume/stop 行为零回归（`GhostExecutorTest`、`GhostToolsTest` 既有用例）。
- 依据：`GhostExecutor.java:192-197,194,200,204,222,246,311-326,324,328-343,341,345-360,358,380-402,406-414,412,418-428`；`GhostTools.java:170-192,183-186,190,257-270,283-310,312-316`；`GhostServiceImpl.java:1012-1032,1015,1020-1027,1030,1073-1088,1080-1088,1276-1278`。仅静态检查，未运行测试、未注入真实 I/O 故障。

## F-308 [P2 确认功能缺口] 列级血缘脱敏只有 MySQL 接入，PostgreSQL 及多数数据源静默退化为粗粒度脱敏，已有血缘实现成为死代码

- 结论：查询分析器仅在 `lineageSpi` 非空时构造列级 provenance（`QueryAnalysisServiceImpl.java:238-239,324-348`）。MySQL 引擎 `MySqlEngineSpi.lineageAnalysisSpi()` 返回缓存的真实 `MyLineageAnalysisSpi`（`:137-141`），但 PostgreSQL 引擎 `PgSqlEngineSpi.lineageAnalysisSpi()` 无条件返回 `LineageAnalysisSpi.EMPTY`（`:95-97`）；ClickHouse、TiDB、StarRocks、Gauss、Dameng、MaxCompute 等引擎同样把 lineage SPI 设为 EMPTY 或直接返回 EMPTY。
- 退化执行链：`LineageAnalysisSpi.EMPTY`（SDK 定义 `:25`）返回空列列表；查询分析仍把空 `LinkedHashMap` 写入 request（`QueryAnalysisServiceImpl.java:330-347`），随后 `configMasking`（`:351-388`）把空 columnList 当作无 provenance，进入 `configMaskingWithoutProvenance`（`:388`），只按所有 READ 资源路径是否全部拥有 `DM_DAUTH_SENSITIVE` 做整条查询的 all-or-nothing 豁免。没有全量敏感授权时默认仍会脱敏，故本项不是已证明的明文泄露；但 PostgreSQL 没有列级来源判断、列级授权豁免和表达式传播能力，实际覆盖与 MySQL 不一致。
- 用户可见影响：对 PostgreSQL（以及所有 EMPTY 引擎），一个查询中只要有一条 READ 路径未获得敏感原文权限，整条结果按粗粒度规则处理，用户对其他列的合法细粒度豁免也无法表达；反过来，所有路径满足整条查询豁免条件时，整条结果一并返回原文，无法在列级限制。该行为应明确标注为能力限制或补齐对应方言的 lineage，而不是通过 EMPTY 静默降级。
- 死代码证据：`TiLineageAnalysisSpi`、`McLineageAnalysisSpi`、`ChLineageAnalysisSpi`、`SrLineageAnalysisSpi`、`GaussLineageAnalysisSpi`、`DmLineageAnalysisSpi` 共约 1163 行，在全仓 Java 源码（含测试、排除各自定义文件）中无其他引用；对应引擎仍返回 EMPTY。实现存在但未注册，既误导维护者也让相关方言的预期能力无法验证。
- 修复建议：(1) PostgreSQL 优先接入与 MySQL 等价的 lineage resolver，并补齐 PostgreSQL 方言表达式、CTE、JOIN、函数、窗口和 `SELECT *` 的来源测试；(2) 对暂不支持 lineage 的引擎在产品契约中明确“粗粒度脱敏”并在结果/日志中可观测，不要伪装成完整列级覆盖；(3) 删除未接入的死实现，或在对应 `SqlEngineSpi` 中正式注册，避免两套事实来源。
- 回归验收：MySQL 与 PostgreSQL 对同一组 `SELECT`、别名、表达式、CTE、JOIN、窗口函数和多表结果分别验证列级来源；PG 无 lineage 时至少验证粗粒度路径的默认脱敏、全量授权豁免和混合授权的确定性；每个声称支持 lineage 的实现均有真实 SPI 注册与测试，`grep` 不再发现“实现存在但引擎返回 EMPTY”的组合。
- 依据：`QueryAnalysisServiceImpl.java:238-248,324-348,351-388,409-439`；`LineageAnalysisSpi.java:25`；`MySqlEngineSpi.java:137-141`；`PgSqlEngineSpi.java:95-97`；`TiSqlEngineSpi.java:47`、`McSqlEngineSpi.java:47`、`ChSqlEngineSpi.java:47`、`SrSqlEngineSpi.java:47`、`GaussSqlEngineSpi.java:47`、`DmSqlEngineSpi.java:46`；六个未被引用的 `*LineageAnalysisSpi.java` 实现。仅静态检查，未运行 MySQL/PostgreSQL 查询或实际脱敏链路。

## F-309 [P2 条件性安全默认缺陷] provenance 来源为空或顶层列解析未命中时，列级脱敏默认值为 false，可能把未知来源当成明文豁免

- 结论：`ColumnConfig.usingValueProcess` 是 primitive boolean，默认值为 `false`（`ColumnConfig.java:32`）。`configMaskingWithProvenance` 在全局 `sourceNames` 为空时直接返回（`QueryAnalysisServiceImpl.java:415-417`）；在逐列处理时，仅当 `configSources` 非空才设置 `config.setUsingValueProcess(...)`（`:422-429`）。因此一个列的来源为空时，该列保持 Java 默认 false。
- 出站执行链：`SecValueProcessServiceProvider.processRow` 先取请求级 `query.isUsingValueProcess()`，但只要 result-set 列名在 `resultConfig` 中命中 `ColumnConfig`，就用 `colConfig.isUsingValueProcess()` 覆盖（`:111-116`）；false 会跳过 `doCheck`，最终算法仍为 `SEN_ORIGINAL`，原值直接返回。未知算法字符串本身已在 `doAlgorithm`（`:224-243`）fail-closed 到 FULL_MASK，本项不是该分支问题。
- 解析器侧的同源风险：`RelationScope.findColumn` 在顶层 `UNRESOLVED_SCOPE` 链上找不到列时，因 `unresolvedAllowed=true` 返回 `new ResolvedColumn(column, List.of())`（`RelationScope.java:33-51`），而不是抛出解析错误；`LineageResolver.resolveValues` 会把这个空来源继续产出（`:189-206`）。于是“无法解析”与“合法常量/无列引用表达式”都被表达成同一份空 sources 数据，脱敏层无法区分未知来源和安全无敏感来源。
- 触发边界与定级纪律：纯常量列（如 `SELECT 1`）没有敏感来源，明文是正确的；MySQL 当前 `MyLineageCstVisitor.collectExpressionValues` 会递归收集表达式中的列引用（`:341-380`），因此 `CONCAT(phone, '-')` 这一常见包装形态已排除，不应据此宣称必现泄露。当前需关注的条件面是顶层来源未命中、方言/解析器边缘形态或实时元数据列集合与实际结果不一致；这些形态一旦返回合法结果，就会落入 false 豁免。故记为 P2 条件性安全缺陷，而非无条件确认泄露。
- 已排除的较宽触发：曾假设“元数据未采集导致整表来源为空”。实际 `ConsoleMetaServiceImpl.fetchTableColumns` 通过 `realTimeFetchSelectObject` 获取表定义（`:65-67`），表不存在时抛 `DS_TABLE_NOT_EXIST_ERROR`（`:69`），不是返回空列，因此该具体路径会失败而不会直接明文返回。
- 修复建议：将列级默认改为 fail-closed——在进入 provenance 分支时为每个列显式设定“来源未知需处理”，来源为空只能在明确确认该列为常量/无敏感来源时豁免；或新增 `UNKNOWN_SOURCE` 状态，与 `NO_SOURCE` 分离。`RelationScope` 对顶层未解析列应抛错或返回未知标记，不应与常量列共用 `List.of()`。同时使 `ColumnConfig` 的缺省值与查询级安全默认一致，避免“漏设字段”被解释为“不脱敏”。
- 回归验收：覆盖纯常量、函数包裹敏感列、未知函数、别名/限定符边界、CTE/相关子查询、缺列和实时元数据变更；断言常量可明文、可解析敏感来源必脱敏、未知来源拒绝或按敏感处理，且任何 `ColumnConfig` 未显式设置时不会把请求级 true 降为 false。
- 依据：`ColumnConfig.java:32`；`QueryAnalysisServiceImpl.java:409-439,415-429`；`SecValueProcessServiceProvider.java:90-116`；`RelationScope.java:33-51`；`LineageResolver.java:189-206`；`MyLineageCstVisitor.java:341-380`；`ConsoleMetaServiceImpl.java:65-84`。仅静态执行链推演，未运行 SQL、未连接数据源、未执行真实脱敏。

## F-310 [P3 条件性配置可用性缺陷] 敏感规则绑定的环境记录缺失时，脱敏配置 RPC 直接 NPE，导致该数据源查询全部失败

- 结论：`ConfigRServiceProvider.fetchSensitiveConfigByDs` 在规则有效且存在敏感规则时调用 `cacheDao.queryByEnvId(rules.getEnvId())`，随后无 null 检查直接读取 `envCache.getEnvNumId()`/`getEnvName()`（`:125-140`）。`ObjectCacheDaoImpl.queryByEnvId` 在环境行不存在时合法返回 null；因此当环境被删除、迁移遗留脏 envId 或缓存对应记录缺失时，脱敏配置 RPC 抛 NullPointerException。
- 影响链：sidecar 的 `SecValueProcessServiceProvider.begin` 通过 ConfigService 获取该配置（`:62-84`，且方法使用 `@SneakyThrows`），RPC NPE 会在每次查询开始阶段失败；这是 fail-closed 的可用性故障，不是已证明的明文泄露，但会让仍绑定该规则的数据源无法查询，错误信息也缺少明确的“环境配置缺失”语义。
- 对照：`ObjectCacheDaoImpl.queryByEnvId` 的返回值确实可以为空；`FetchRangeUtils` 对同类返回做了显式缺失处理，而 `ConfigRServiceProvider` 没有。环境删除与规则/数据源解绑并非同一事务时，该条件可由正常运维操作产生。
- 修复建议：在 RPC 入口显式检查 `envCache == null`，抛带数据源/环境上下文的国际化业务异常或将规则视为不可用并按既定脱敏绑定状态拒绝；同时删除 `SecValueProcessServiceProvider.begin` 的 `@SneakyThrows`，使用明确的 try/catch 和带上下文日志，避免 NPE 被包装成无语义的远端失败。
- 回归验收：规则有效且环境存在时正常返回；环境删除、envId 不存在、缓存 miss 后 DB 也不存在三种情况下均返回稳定的业务错误，不出现 NPE；敏感绑定损坏时查询不返回任何原始数据，且审计/日志能定位 dsId、envId 和 owner。
- 依据：`ConfigRServiceProvider.java:125-140`；`ObjectCacheDaoImpl.java:305-319`；`FetchRangeUtils.java:112-120`；`SecValueProcessServiceProvider.java:61-84`。仅静态检查，未删除环境、未调用配置 RPC、未运行查询。

## F-311 [P2 确认功能缺陷] 飞书/微信/钉钉外部账号退出没有真正执行 Provider 登出

- 执行链：`DmHomeController.logout` 对所有非主账号、非 Internal 账号先清理平台 JWT Cookie，然后在 `isLogoutUsingJump` 为真时调用 `LoginServiceImpl.logoutJumpUrl`（`:160-178`）。该方法创建临时 token 并调用对应 `LoginProviderSpi.logoutJumpUrl`。但 `DingLoginProviderSpi`、`FeishuLoginProviderSpi`、`WechatLoginProviderSpi` 的实现均直接 `return ""`（各自 `:162-166`），没有生成外部登出 URL，也没有调用 Provider 的撤销/登出接口。
- 影响：这三类账号只退出 open-cdm 本地会话，外部身份源的浏览器会话仍然存活；用户下一次通过外部登录入口可能无需重新认证就再次进入平台。更直接的行为问题是 `DmHomeController` 将空字符串交给 `redirectOrDone`，GET 退出的重定向结果依赖 Servlet 容器对空 Location 的处理，可能出现空重定向/错误，而不是明确回到登录页。OIDC 有 `getLogoutJumpUrl` 和回调消费路径，不应与这三个 Provider 混同。
- 边界：本项是外部登出功能未实现/行为不一致，不声称能绕过平台 JWT 的逐请求禁用校验，也不等同 F-11/F-196 的 JWT 撤销问题；如果企业明确接受“仅本地退出”，应删除 `isLogoutUsingJump` 对这些 Provider 的跳转声明或给出清晰契约，而不是返回空 URL。
- 修复建议：各 Provider 明确实现可用的远端登出协议（或返回稳定的本地登录页 URL并标记不支持远端会话失效）；`LoginServiceImpl` 对空/非法跳转值统一回退本地登录页，不得让空字符串进入 `sendRedirect`。同时确认回调 state 与临时 token 的用途绑定、一次性消费和过期策略，不能只清平台 Cookie。
- 回归验收：DingTalk/Feishu/WeCom 登录后退出分别验证远端会话是否失效、平台 Cookie 是否清理、GET/POST 退出响应是否稳定；Provider 不支持远端登出时验证明确回退而非空重定向；OIDC 正常远端退出、回调缺 state、重复回调和网络失败均不影响本地退出收敛。仅静态检查，未连接外部身份源或浏览器验证。
- 依据：`DmHomeController.java:160-178`；`LoginServiceImpl.java:477-520`；`DingLoginProviderSpi.java:156-164`；`FeishuLoginProviderSpi.java:159-167`；`WechatLoginProviderSpi.java:159-167`；`CallbackController.java:348-364`。未调用外部认证服务。

## F-312 [P1 条件性设计残余风险] Open API 的 nonce 去重外置，普通 SQL 执行仍需端到端防重放证据

- 2026-10-19 方案校正：`.trellis/tasks/09-16-gov-open-command-api/prd.md` §5 明确把 nonce 去重基建列为非目标，design §11 明确维持现状并交给网关、以状态守卫兜底。因此本项不是漏实现已约定需求，而是该责任划分在普通 SQL 查询/写入入口上的残余风险。网关限流不等于 nonce 原子去重；本轮未验证部署网关是否真正实现去重。审批命令的状态守卫也不能自动证明 QueryApi 幂等。
- 执行链：OpenApiSessionManager 只将 SignatureNonce 放入签名集合；签名、Timestamp 的正负五分钟窗口和 BodyDigest 校验通过后直接生成新的 request ID 并放行，没有消费或保存 nonce。getUserByAk 每次直接查数据库，也没有请求去重职责。QueryApi.syncQuery 每次调用都会新建 session 并 offerQueryRequest；requestId 仅用于日志，没有作为幂等键。
- 触发与影响：具备有效身份、目标资源权限且通过 SQL 规则的调用方重复发送同一已签名请求，或有效请求被捕获后在窗口内重放，会再次执行普通查询批次。若批次含可通过既有规则的非幂等 DML，可能重复写入；MySQL/PG 均经过该公共入口。不是匿名伪造，也不声称所有审批命令都会重复执行：审批状态/CAS 可独立拦截部分重复命令。
- 区分：F-79 是修改路径后的命令替换；F-90 是 MCP 无时间和请求体绑定；F-263 是 HTTP 超时后服务端仍执行。本项保持路径、body、时间和签名全部不变，在没有超时的情况下也能再次通过 Open API 认证。
- 建议：先明确并验证去重责任方；若由网关承担，需证明所有入口都经过该网关且原子消费 (AK, nonce)、多实例一致、保存期覆盖时间戳剩余可接受窗口。若这些条件不能保证，再裁决是否由应用承担。允许重试的写操作还需持久业务幂等键、请求摘要和结果查询，nonce 去重不等于业务幂等。
- 联调验证：在最终部署边界验证同请求顺序重放、并发重放、跨 Console 实例重放、未来时间戳窗口、过期、密钥轮换以及绕过网关直达入口；MySQL/PG 分别核对重复写请求实际执行次数。若采用防重放上线门槛，则重复写请求最多进入执行一次，使用新 nonce 的合法业务重试按另行确定的业务幂等契约处理。仅测试应用不去重不足以认定违背本期设计，仅声称网关限流也不足以通过端到端安全验收。
- 依据：OpenApiSessionManager.java:68-149,164-165；OpenApiSigner.java:125-150；RdpUserServiceImpl.java:1012-1018；QueryApi.java:72-105。OpenApiSignerTest.java:56-189 仅覆盖纯签名/摘要/时间函数，未覆盖拦截器重复请求。仅静态检查，未生成凭据或发送请求。

## F-313 [P1 条件性转发目标信任缺陷] MCP 使用请求 Host 决定携带签名与工具参数的 HTTP 出站目的地

- 执行链：McpSessionManager 将 request.getServerName() + getServerPort() 保存为 MCP_API_REQUEST_API_HOST；McpToolsController.handleToolCall 直接把它传给 OpenApiHttpClient。genFullUrl 固定拼成 http:// + host + 已注册工具路径，随后 POST 工具 arguments，并在 URL 中附带 AK、nonce 和旧协议签名。没有使用服务端固定内部地址或校验 Host 白名单。
- 条件：MCP 已开启、入口签名有效，且部署允许客户端控制到达应用的 Host（例如直接访问应用端口、代理透传任意 Host）。若可信网关严格校验并固定 Host，目标可控性会受限。本轮未读取实际部署的网关配置，不宣称所有环境均可利用。
- 影响：应用会向请求选择的主机/端口发出 HTTP POST，工具参数和新生成签名随之外发；目的路径仍受工具注册表限制，SK 本身不会发送。F-89 只使本版本 Open API 拒绝旧签名，不能阻止出站请求发出，不能作为此风险的保护措施。外层 HTTPS 也不会改变内部客户端硬编码 HTTP；TLS 终止代理把 serverPort 暴露为 443 时还可能向 TLS 端口发送明文 HTTP 而调用失败。
- 建议：内部转发地址由受信服务配置提供，或以保留鉴权上下文的本地服务调用替代 HTTP 回环；禁止从入站 Host 推导凭据使用目的地，明确 HTTPS、端口和 context path，限制跨目的地址重定向。
- 回归验收：启用 MCP 后在隔离环境使用受控接收端检查任意 Host/端口被拒绝且零出站；覆盖固定代理 Host、TLS 终止、非默认端口和 context path，正常工具调用只到预期服务；不使用生产凭据。
- 依据：McpSessionManager.java:101-107；McpToolsController.java:140-146,160-179；OpenApiHttpClient.java:58-71,84-101；WebConfigurer.java:130-135。检索自有 backend/package 未发现对应 Host 白名单或请求目标归一化实现；仅静态审查，未发网络探测。

## F-314 [P2 确认MCP协议缺陷] 请求 ID 类型被改写且初始化通知错误地产生 JSON-RPC 响应

- 数字 ID：McpProtocolBase.id 为 Object，接收 JSON 数字后没有丢失原始类型；但 initialize/ping/tools/list 以及 default/catch 分支调用 String.valueOf(id)，响应将数字 1 变成字符串 "1"。McpResponse/McpErrorResponse 原样保存传入值，因此按 ID 类型关联请求的客户端无法匹配响应；tools/call 成功分支反而保留原类型，协议行为不一致。
- 通知：McpClientMethod 已声明 notifications/initialized 和 notifications/cancelled，但 handle 的 switch 没有对应分支。合法无 id 初始化通知进入 default，返回 METHOD_NOT_FOUND 且 id 为字符串 "null"。JSON-RPC 通知本不应返回响应；该错误可能使严格客户端初始化失败。取消通知也没有取消任务的执行路径，但不把所有查询都必须支持取消作为本项前提。
- 建议：响应使用原始 id，不做字符串转换；在分派前区分 request 与 notification，初始化通知正常接收并按 Streamable HTTP 契约返回无 JSON-RPC body 的接受响应；不支持的通知也不伪造请求响应。
- 回归验收：数字/字符串 ID 的 initialize、ping、tools/list、tools/call 成功/失败均保持类型和值；无 id 的 initialized/cancelled 通知无 JSON-RPC 响应，初始化完整流程可进入工具调用。仅修复 F-89 不足以满足本项。
- 依据：McpProtocolBase.java:29-33；McpRequest.java:28-35；McpClientMethod.java:20-37；McpToolsController.java:126-156,178-179；McpResponse.java:34-36；McpErrorResponse.java:29-31。静态契约推演，未启动 MCP 客户端。

## F-315 [P2 确认配置失效] MCP 内部 HTTP 客户端忽略配置的 Open API 超时

- 执行链：ConsoleConfig 注入 clougence.clouddm.console.openapi.timeout（默认 120），McpToolsController 将其传入 OpenApiHttpClient 构造器，构造器仅存字段。doJsonPost 每次 new OkHttpClient()，没有把 openApiTimeout 应用到 connect/read/call timeout；字段在其余实现中无读取。
- 影响：运维调整该配置不会改变实际等待行为。正常上游慢查询还可能按 OkHttp 默认读超时提前失败，而 QueryApi 可等待 54 秒且超时/断连不会取消后台执行（F-263）。当前回到本版本 API 的工具调用先受 F-89 阻断，不能宣称所有调用已观察到超时；修复签名后该独立问题仍存在。
- 建议：明确该配置单位及覆盖的超时阶段，应用到共享 HTTP 客户端；将 HTTP 等待与查询截止时间/结果未知契约协调，客户端超时不应被描述为数据库已停止执行。
- 回归验收：配置两个不同超时值，受控延迟响应下等待阈值随配置变化；覆盖建连慢、读响应慢、完整调用截止时间以及超时后任务查询，确保不因盲目重试重复写。
- 依据：ConsoleConfig.java:70-71；McpToolsController.java:174-176；OpenApiHttpClient.java:43,51-55,58-81。全仓引用检索确认 openApiTimeout 仅保存未应用。仅静态检查，未等待超时或执行查询。

## F-316 [P2 确认工具发现契约缺陷] 无参数 dsSettings 工具的 inputSchema 被设为 null

- 执行链：DataSourceApi.dsSettings 标记 @McpTool，但参数只有 HttpServletRequest，没有 @RequestBody。McpToolsController.findRequestBodyParam 返回 null，initTools 仍将该工具加入工具列表；ToolsListResult.ToolDesc 的 input == null 分支把 inputSchema 设为 null。该字段没有生成空对象 schema 的分支。
- 影响：MCP 工具定义要求 inputSchema 为对象 schema，即使没有业务参数也应提供 type=object、properties={}。严格校验 tools/list 的客户端会拒绝该工具定义，部分客户端可能拒绝整批工具列表。若全局 JSON 序列化忽略 null，字段会缺失而不是变成合法 schema，因此仍不满足契约。具体客户端是拒绝整批还是单工具待集成验证，不声称所有客户端必然失败。
- 区分：发生在工具发现阶段，不需要 tools/call，也不依赖 F-89 的转发签名问题。与 F-314 的 JSON-RPC id/通知问题独立。
- 建议：无入参工具始终返回合法的空 object schema；逐项验证所有已注册工具的 name、inputSchema 顶层类型和 required 引用有效性。
- 回归验收：开启 MCP 后读取完整 tools/list，21 个当前注解工具全部通过标准工具描述校验，dsSettings.inputSchema 为对象且 properties 为空；无 arguments 和 arguments={} 的无参工具调用按同一契约处理。未发送 MCP 请求或运行校验器。
- 依据：DataSourceApi.java:99-102；McpToolsController.java:196-222,226-232；ToolsListResult.java:64-79。仅静态检查；未发现覆盖该链的专门测试引用。

## F-317 [P2 确认工具输入契约错配] MCP 公布的枚举、必填约束和重提说明与接口实际接受内容不一致

- 查询枚举：JsonSchemaElementUtils 对 enum 无条件枚举全部常量；DmApiDsQueryFO.queryType 使用含 8 个值的 WsQueryType，但 QueryApi.syncQuery 仅接受 RequestQuery、RequestPlan，其他 6 个值直接抛 IllegalArgumentException。因此 tools/list 明确允许 CancelQuery/TxCommit/TxRollback 等实际不可调用的选项；中文/英文说明虽只描述两种操作，不能修正机器读取的 enum。
- 发布退回：DbChangeReleaseReturnFO.reason 只有 @NotBlank，没有 @McpField；生成器 isRequired 仅看 @McpField，默认 false，得到 required=[]。按该 schema 合法的 {releaseId:...} 在 Controller @Valid 阶段会因缺 reason 被拒绝；releaseId/releaseNo 至少一个的业务条件也没有出现在 schema 中，只存在工具说明及 service 检查。后端仍拒绝非法请求，本项不是校验绕过。
- 工单重提：DbChangeTicketResubmitFO.groups 复用 F_GROUPS_DESC，该说明明确要求 pairId+sqlContent；实际嵌套对象 schema 与后端要求 groupId+sqlContent，pair 集合在 REVISION 中冻结。生成器对 List<GroupInput> 的嵌套属性生成是正确的，错误来自复用提交说明，使工具描述与结构互相矛盾；中文、默认和英文资源均存在同类说明。
- 影响边界：自动化依照 schema 或说明构造的请求可能在服务端被拒绝，无法完成取消/事务操作或退回/重提流程。F-89 当前会先阻断正常回环 tools/call，但这些声明缺陷在 tools/list 中已经存在，修复签名后仍需处理。
- 建议：按实际操作约束生成工具输入 schema，查询工具使用仅含两种合法操作的入参；将 Bean Validation 必填约束与 MCP 元数据统一或校验二者一致，发布退回表达至少一个定位字段；提交和重提分开说明 pairId/groupId，禁止共用含错误字段语义的描述。
- 回归验收：遍历工具 schema 允许的 queryType，确认全部被对应 API 接受且无额外值；发布退回缺 reason、缺两个定位字段均在 schema/API 层一致拒绝；提交要求 pairId、重提要求 groupId，各语言说明与实际 payload 一致。MySQL/PG 查询和执行计划均纳入工具链回归，不把 WebSocket 事务指令误作该 API 能力。
- 依据：JsonSchemaElementUtils.java:49-53,100-113,146-151,261-269；DmApiDsQueryFO.java:34-44；WsQueryType.java:21-30；QueryApi.java:79-85；DbChangeReleaseReturnFO.java:28-35；DbChangeOpenApi.java:130-145；GovOpenApiServiceImpl.java:306-328；DbChangeTicketResubmitFO.java:49-72；mcp.properties/mcp_zh_CN.properties/mcp_en_US.properties:107。仅静态核对，未运行模型客户端、接口或数据库。

## F-318 [P2 条件性设计边界风险] 整单级 Schema 豁免不绑定审批轮次，退回重提后可被新发布内容消费

- 已确认代码事实：SchemaGateOverrideServiceImpl.grant 只校验租户、gateType、理由、有效期及可选 stmt 归属，不校验发布状态，也不绑定 approvalId、轮次、SQL 集合或 planHash。整单级授权 stmtId=NULL；消费查询只按 releaseId/gateType 和未消费、未撤销、未过期过滤。ProdReleaseServiceImpl.returnRelease 删除 stmt/schema/segment，resubmitReleaseInternal 在相同 releaseId 下允许增删来源工单、重建语句及审批单，两条路径均未使旧整单级授权失效。
- 条件场景：具备 GOV_SCHEMA_GATE_OVERRIDE 的账号通过受保护的 grant API，在 APPROVING/APPROVED 时授予整单级 DIFF 豁免；随后发布单退回，申请人换入其他合法来源工单并重提，正常重新审批后在授权有效期内执行。新语句触发 DIFF BLOCK/UNVERIFIABLE，旧授权仍能被消费，使用旧理由/授予人放行新的发布内容。无需并发、改库或绕过租户鉴权；但必须存在合法授予且尚未消费的整单级授权。
- 边界：前端当前入口只在 FAILED 语句处显示，常规失败重试不等于整单退回（returnRelease 只接受 APPROVING/APPROVED）；不能声称所有 UI 授权都会经过此场景。API 没有相同状态限制，使上述顺序可达。stmt 级及 route override 绑定旧 stmtId，新建 stmt 不复用旧行，因此不能把该跨内容风险泛化到这两类。文本/plan hash 和新审批仍正常执行，本项仅是 Schema 风险接受范围的继承。
- 方案归类：ADR-011 Decision 3 和 C4 design §4 明确支持 release 级授权，但未定义退回重提后是否继承；表结构也未承诺轮次字段。因此先记为需要裁决的设计边界风险，不宣称违背已明确的“重提自动撤销”条款。若整单授权仅针对授予时的发布内容，现实现无法保证；若刻意允许跨轮次，应明确告知授予人并留下新内容再次确认依据。
- 建议：优先将授权绑定不可变发布修订/审批标识或执行集摘要；退回/重提时将旧有效授权失效并保留历史审计。授予与退回并发必须有相同锁序或版本 CAS，单加一条批量撤销仍可能漏掉迟到授权。若仅允许执行失败后授权，也需服务端状态守卫，不能依赖按钮显隐。
- 验证缺口与验收：现有 SchemaGateOverrideServiceTest 使用 mock mapper，覆盖租户/参数、stmt 优先、release 回退、CAS 败、now 参数及显示状态，没有证明退回重提的授权边界。按选定契约覆盖 PRECHECK/DIFF、整单/语句级、相同/新增/移除来源、API 早期授予、授予与退回竞争、过期/撤销/已消费；MySQL/PG 目标分别核对新的 gate 拒绝是否仍可被旧授权释放，文本/plan hash 漂移始终不可豁免。
- 依据：SchemaGateOverrideServiceImpl.java:53-115,150-180；DmGovSchemaGateOverrideMapper.xml:62-91；GovReleaseController.java:167-179；ProdReleaseServiceImpl.java:717-746,820-850,931-986,1867-1876；releaseDetail.vue:188,506-510,623-662；SchemaGateOverrideServiceTest.java:185-199,343-415；ADR-011 Decision 3。仅静态确认数据流与条件，无真实授权、退回、审批或 SQL 执行。

## F-319 [P1 条件性审批隔离缺陷] 发布单连续重提的新审批轮次恒为 2，第三轮起无法区分上一轮的迟到命令

- 已确认生成链：ProdReleaseServiceImpl.resubmitReleaseInternal 每次调用 createSqlTicket 建立新的 dm_approval 行，再对这个新 ticketId 调用 resetForNewApprovalRound。ApprovalControlServiceImpl 创建 new DmApprovalDO 并 insert，未继承旧 approvalRound；迁移列 DEFAULT 1，clearOutboundForNewRound 仅对新行执行 approval_round=approval_round+1。因此同一 release 的正常连续审批轮次是 1→2→2→2，而非跨重提递增。全量主代码检索未找到其他 setApprovalRound 或从旧审批行迁移轮次的路径。
- 与需求冲突：ADR-012 Decision 3/5、C5 R3/R4/R5/A3 和 openapi-orchestration §10.2.1 以 round 区分稳定 (RELEASE,releaseId) 下的新旧审批，尤其要求在 appro_identity 尚未回填时拒绝旧轮回调。当前只对第一次重提（1→2）有效，第二次重提以后 token 重复，削弱了新增轮次守卫的核心用途；不是 eventId 去重未实现的问题（ADR-012 Decision 6 已明确延期 eventId）。
- 条件触发：同一 release 已经历两次退回重提，新审批 A3 到达 WAIT_APPROVAL、appro_identity 仍为空；上一轮 F2 的迟到命令被外部桥接按稳定 releaseId 解析到当前 approvalId=A3，并携带真实旧 flowId=F2、externalRound=2。A3 的本地 round 也是 2，flow 守卫因本地 identity 空跳过，round 比较相等，随后反写 F2 并执行 approve/reject/cancel 状态迁移。这正是 ADR 要防护的桥接错配/残留回调边界，但不是所有正常桥接都必然发生。
- 保护边界：若桥接始终固定使用 F2 原始 ticketId，则原单已取消，END_STATUS 会拒绝；若 A3 已回填不同的新 flowId，则 FLOW_ID_MISMATCH 会拒绝。开启 strict 只要求入站带 flow/round，F2 的这两个字段均存在且 round 碰撞，本地 identity 为空时仍不能靠 strict 排除本场景。SQL/目标库类型不影响该公共审批链，MySQL/PG 发布均适用。
- 测试缺口：ResubmitOutboundResetTest 只验证对 mock 新 ticketId=700 调用 reset→trigger 的顺序，以及 XML 包含 +1；不运行连续创建和轮次持久化。DingBridgeOutboundServiceTest.payload_contextCarriesApprovalRound 手工 setApprovalRound(3)，证明透传、不证明生成。ExternalCommandTest 验证 1≠2 拒绝及 2=2 放行，没有第二次重提到空 identity 的生命周期用例。不能用这些测试通过或 C5 归档证明旧轮隔离已完整闭环。
- 建议：在 release 行锁保护下，以稳定发布身份持久化单调轮次或不可复用的审批实例 token；新审批行应赋前一轮+1（或绑定唯一实例 token），再提交、出站，不能对每次新建的默认值独立 +1。轮次持久化失败应阻断该次重提，不与可降级的外部通知失败混在同一容错块；兼容现有 round=2 历史行时需显式迁移/换 token 策略。
- 回归验收：同一 release 连续至少三次退回重提，核对新审批 ID、持久轮次和出站 context；首次与每次重提不同且不回退。覆盖旧轮回调到旧 ID/新 ID、新 identity 空/已回填、strict 开/关、重复 create 重试不增长轮次、并发重提只有一次生效、事务回滚不发布新 token；旧轮命令必须无 process/identity/handler 状态副作用并有拒绝审计。需平台元库真实事务及隔离的桥接桩验证，本轮未执行。
- 依据：ProdReleaseServiceImpl.java:825,976-1008；ApprovalControlServiceImpl.java:1118-1172,1190-1193；V202610110002__dm_approval_round.java:44-46；DmApprovalDO.java:37,103；DmApprovalMapper.xml:264-276；DingBridgeOutboundService.java:325-326,599-635；ApprovalProviderServiceImpl.java:448-524,552-560；ResubmitOutboundResetTest.java:253-314；DingBridgeOutboundServiceTest.java:351-385；ExternalCommandTest.java:273-315。仅静态调用链与测试断言核对，无实际重提/回调/数据库执行。

## F-320 [P2 条件性状态一致性缺陷] 确认派发失败保留运行任务后仍恢复 WAIT_CONFIRM，可开放关闭入口并被迟到完成回写覆盖

- 执行链：dispatchV2GroupsOnConfirm 逐组建档启动，末尾 markExecutionDispatched 也处于异常清理范围；deleteJobIfNotDispatched 在 job 行锁下只删除 PREPARING/INIT，已 PACKAGING/运行的任务返回 false 并保留。该保护本身正确，避免删除运行任务与重复执行。但 cleanup 的“仍存活/清理失败”结果没有返回外层，manual/SYSTEM prepare catch 均调用 restoreExecutionConfirmation；只要 ticket 仍为 WAIT_EXEC，就重置确认/执行进度并写 WAIT_CONFIRM，不检查存活 job/group/segment。
- 可达场景：v2 PROD_DML 普通组已被调度器认领，随后另一个组建档失败，或末尾 markExecutionDispatched 失败。已派发任务继续运行，工单却显示待确认。更窄的终态覆盖场景：单组或所有组均已派发后 markExecutionDispatched 抛错，清理未删除运行任务，restore 落 WAIT_CONFIRM；具有工单操作权限的用户调用 close，此状态通过 closeTicket 守卫并写 CLOSED；之后尚未终结的普通 group job 正常上报完成/失败，handleV2JobCompletion 只核对 ticket 非空，不拒绝已关闭状态，所有组终态时 completeExecution/failExecution 无旧状态谓词，可把 CLOSED 改为 FINISHED/EXEC_FAIL。
- 影响与边界：这是存活执行与可操作工单状态不一致、终态被异步回写改写的组合缺陷，不声称第一次确认就必然重复 SQL。re-confirm 的 group 过滤会跳过 EXECUTING/SUCCESS，已有保护不能忽略；也不能以“保留运行任务是有意设计”证明恢复成可关闭的 WAIT_CONFIRM 安全。本项证据针对普通 AUTOEXEC v2 组，未将相同结论无条件泛化到 GHOST/DML_BATCH 的独立回写守卫。MySQL/PG 共用该编排链，平台库故障/慢路径触发条件需隔离验证。
- 方案关系：09-17-lockfree-dml design §2.2 规定失败恢复；implement 的补充裁决 (g) 刻意保留已启动执行体。这不是建议撤销 survive 保护，而是要求恢复策略与它一致。现有 ProdDmlConfirmV2DispatchTest.manualConfirm_cleanupSkipsDispatchedJob_groupRowNotReset 明确断言存活 job 不删除且工单恢复 WAIT_CONFIRM，未覆盖随后 close/普通 job 完成回写的组合。dispatchMarkFails 用例只 mock 可删除=true，不能证明存活形态安全。
- 建议：汇总并持久记录清理结果，在存在已认领、正在运行或结果未知执行体时保持可表达“部分派发/恢复中”的状态；不能重置进度为未执行。close/refuse/manual-finish 等终态动作在服务端检查执行体并定义停止/对账流程。普通完成回写需限定可接受的工单状态和 attempt，终态后允许记录数据库事实但不静默改写用户终结决定。所有未派发任务确已清理时才恢复 WAIT_CONFIRM。
- 回归验收：建档失败、start 失败、末尾标记失败分别组合全可删/部分已认领/清理异常；任务完成早于/晚于 restore、close、re-confirm；普通组单组/多组，MySQL/PG 目标分别核对任务、进度、工单最终状态。运行中不得显示可当作未执行处理的待确认状态；关闭后的迟到结果按明确契约收敛、不再无条件覆写 CLOSED，不重放 SUCCESS 或仍运行组。仅静态审查，未注入故障或执行关闭。
- 依据：ApprovalControlServiceImpl.java:1355-1375,1490-1546,1661-1780；AutoExecServiceImpl.java:1224-1277,1307-1342；ApprovalFlowServiceImpl.java:102-121,408-426；ApprovalStateServiceImpl.java:57-81,265-315,374-375；DmApprovalMapper.xml:103-117；ExecJobRServiceProvider.java:249-288；ApprovalController.java:164-173；ChangeApprovalHandler.java:330-340；ProdDmlConfirmV2DispatchTest.java:404-450。

## F-321 [P1 条件性取消失效] 普通 v2 工单取消后，未派发的定时 job 仍可到点执行 SQL

- 可达顺序（不依赖极短竞态）：v2 PROD_DML 非分段普通组选择 SPECIFY_TIME 并确认，createGroupJob 持久化未来 scheduleTime，startJob 将 PREPARING 改为 INIT；到期前通过 /approval/cancel 取消工单。ApprovalFlowServiceImpl.cancelTicket 只用 checkInProgress 排除 REJECTED/FINISHED/CLOSED/CANCELED，允许 WAIT_EXEC；cancelAllProcess 对 EXECUTION 分支明确 do nothing，仅关闭 process 行，finalizeApproval 将工单写 CANCELED。普通 v2 DM_CHANGE 的 approvalCanceled 不终止 job，未关联 CICD change 的工单在 updateChange 前段直接返回。
- 继续执行链：AutoExecScheduleService 按 job INIT 和 schedule_time 到期扫描；claimJobForPackaging 仅校验 job INIT，不联查工单。dispatchJob 的 group 分支取得 guardTicket 后只调用 GovExecutionGuardService.checkByJob，该实际实现无条件 PASS，没有 WAIT_EXEC/终态检查。create 打包与派发事务只验证 job PACKAGING，之后向 worker 发真实执行请求。因此取消不会清除或冻结这些 INIT job，正常满足 SQL/权限检查时仍会首次执行。工单已取消不能使已入队任务自动失去执行资格。
- 源码与方案差异：governance-contracts.md 的现行顶部迁移说明称“guard 瘦身为直通，状态复验移至 dispatchJob 三分支”；实际 release 分支有 release EXECUTING 检查，group/legacy 分支却依赖已直通的 guard。问题不是要求恢复已废弃的旧六门，而是现行派发入口遗漏工单状态约束。即使 cancel 产品语义只允许审批阶段撤回，服务端也未拒绝 WAIT_EXEC，不能用 UI 隐藏按钮作为保障。
- 与已有项区分：F-320 是准备失败后已有 live job 与 WAIT_CONFIRM/关闭回写冲突；本项无需准备异常、无需已有 SQL 运行，在定时任务等待窗口正常取消也可出现。F-82 是缺任务无法恢复，本项是已有任务未因取消停止。普通 legacy dependOnBizId 分支有同形直通风险，但本项的完整场景和主要证据限定普通 v2 组；分段定时已由 assertScheduleSupportedForSegments 拒绝，不把 GHOST/DML_BATCH 定时当作可达前提。MySQL/PG 使用相同调度入口。
- 建议：为取消与领取建立统一的持久状态/attempt 协议和锁顺序；取消未派发任务应原子失效其执行意图，派发时复验所属工单及组的当前可执行状态。已经认领/在飞执行不得仅写 CANCELED，应区分停止请求、停止确认与结果未知。缺失工单/组不应默认继续。不能只增加一次普通 SELECT 状态检查而留下检查后取消、随后发 RPC 的窗口。
- 测试缺口：DispatchJobGuardTest 全类仅验证抢占返回 0 及 mock guard 返回 DENY 后的清理，未使用实际直通 guard，也未设置取消工单状态；ProdDmlConfirmV2DispatchTest 只验证 SPECIFY_TIME 参数投影，ProdDmlScheduleGuardTest 主要验证分段拒绝/普通组允许。没有由这些断言证明“定时确认→取消→到点调度”安全。
- 回归验收：普通 v2 组 MySQL/PG 各覆盖定时 INIT 取消、队列内取消、PACKAGING 取消、RPC 发出前后取消、多组部分派发与重启扫描。取消在领取前提交时数据库执行次数必须为 0、job 不再被扫描；领取先赢时必须返回如实的停止/结果待确认状态并保留审计，不能虚报未执行。并发 confirm/cancel、双取消、多 console 抢占和旧 attempt 回调均不能重启被取消意图。本轮仅静态检查，未发取消或执行请求。
- 依据：ApprovalController.java:154-162；ApprovalFlowServiceImpl.java:148-165,319-365,408-426；ChangeApprovalHandler.java:330-340；ApprovalControlServiceImpl.java:1683-1720,1797-1821；AutoExecServiceImpl.java:279-340,1283-1295,1354-1464；GovExecutionGuardServiceImpl.java:47-54；AutoExecScheduleService.java:88-115；DmExecAutoJobMapper.xml:152-162,247-258；DispatchJobGuardTest.java:104-158；ProdDmlConfirmV2DispatchTest.java:280-289。

## F-322 [P1 条件性跨轮次状态污染] 打包超时重新领取后，旧打包线程可把新一轮在飞任务标为失败

- 恢复机制：AutoExecScheduleService 每分钟将 last_report_time 早于五分钟前的 PACKAGING/WAIT_EXEC 重置为 INIT；claimJobForPackaging 仅以 jobId/status=INIT 领取并更新心跳，没有生成打包 owner/attempt token。heartbeatPackaging 也只检查同一 jobId 当前为 PACKAGING，最终派发事务只检查 PACKAGING。taskInQueueSet 只在本 Console 内去重，不能阻止另一 Console 接管。
- 最小交错：Console A 已开始打包，在某条语句处理或进程暂停期间超过五分钟没有心跳；Console B 扫描重置并重新领取，完成打包后置 WAIT_EXEC，worker 开始 EXECUTING。在 B 尚未终态时 A 恢复，进入下一条任务的 heartbeatPackaging，因当前已不是 PACKAGING 返回 0，A 抛出打包失败异常。dispatchJob 的 catch 随后调用 markJobFailedIfActive(jobId)，该 SQL 允许覆盖 WAIT_EXEC/EXECUTING 等所有非终态，把 B 的有效执行改为 FAILED，并触发所属组/发布/工单失败回写。无需恶意 worker 或人工重复确认。
- 后果与边界：旧打包异常清理没有停止 B 的 worker；B 正常完成后 jobFinish 调用 finishJobIfActive，因 FAILED 已是终态返回 0，成功汇总被忽略。可出现数据库执行成功而平台报失败。这里只确认跨轮次误失败及完成丢失，不声称必然重复执行 SQL；误失败后人工重试的重放风险需结合任务进度及事务提交点另核。前提是多 Console 可接管、旧线程仍能恢复及超过阈值的心跳间断；单节点本地队列未释放时不直接套用此序列。MySQL/PG 共用此调度协议。
- 根因与区分：按 jobId 的终态幂等不能鉴别某次打包是否仍有权修改任务。A 若恢复时 B 仍处 PACKAGING，旧 heartbeat 还可更新新轮心跳，但不据此扩大为已证明双派发。F-85 是 worker 主体校验；本项由合法旧 Console 异常触发。F-208 是失败审计未收尾；本项是旧失败覆盖另一轮真实执行。F-17 的 stop 缺陷不是本场景必要条件。
- 建议：领取时持久化不可复用 attempt/owner；心跳、打包完成、派发及失败补偿均按 token 和预期状态 CAS。失权旧线程只能清理自己拥有的资源，不能失败当前 job/父对象；任务包和临时文件也应绑定尝试。worker 回报代次隔离须一并核对，不能仅延长五分钟阈值。
- 文件层补核：create(jobId) 固定使用 temporary/exec/<jobId>.tasks.zip.tmp，入口先删除再创建，异常清理也删除同一路径；addAsEditing 按 SQL_FILE_TASK 类型与 <jobId>.tasks.zip 文件名替换旧 EDITING 包。若双 Console 共享同一 app.data/temporary，A 停顿超时、B 重领后，B 可删除 A 正写的 staging 路径；A 后续 catch 也可能删除 B 当前同名文件，使 B 的 Files.size 或附件入库失败。这是代次缺失在文件资源上的条件性表现，不另立编号；单 Console 的 taskInQueueSet 阻止正常本地重复入队，独立临时目录不发生同路径覆盖。Linux 已打开文件描述符与路径可能分离，Windows 文件占用语义不同，均须在目标文件系统验证。Worker 下载包时校验大小和 MD5，成功后原子替换，不能据此直接推断会执行错误 SQL。当前部署模板只配置单 Console，共享目录不是默认前提。
- 回归验收：双 Console 用屏障暂停 A，真实元库完成超时重置与 B 领取，在 B 的 PACKAGING、WAIT_EXEC、EXECUTING、FINISH 各节点恢复 A，分别注入旧心跳失败/旧分析异常/旧打包完成。A 对新尝试和父对象更新必须为 0，B 完成被准确收敛；分别用共享/独立临时目录核同名 staging 创建、写入、异常清理、附件替换及 Worker 大小/MD5 拒收；覆盖旧节点退出、未失权短暂停顿及 MySQL/PG 事务/非事务任务。
- 测试/方案边界：完整读 DispatchJobGuardTest，仅 claim=0 与 mock guard DENY 两例，不覆盖领取成功→超时失权→再次领取→旧线程异常；未找到测试直接引用 heartbeatPackaging/updateOverOutJob。历史 phase7 PRD R3 的重调度门禁要求不等于代次隔离证据，也不要求恢复现已废弃旧六门。
- 依据：AutoExecScheduleService.java:65-70,79-85,104-119；DmExecAutoJobMapper.xml:78-105,152-185；AutoExecServiceImpl.java:1354-1357,1414-1428,1431-1452,1494-1501,1574-1588；LocalFileServiceImpl.java:193-214；GlobalConfUtils.java:59-74；AutoExecJob.java:180-231；ExecJobRServiceProvider.java:249-265；DispatchJobGuardTest.java:96-159。仅静态检查，未运行故障注入或测试。

## F-323 [P2 条件性启动确认丢失] startJob 已落库但响应超时，Worker 放弃运行后任务持续 EXECUTING，暂停亦无法收敛

- 执行链：AutoExecJobManagerImpl 的执行线程先同步调用 ExecJobRService.startJob，只有返回 true 才 task.run。Console 的事务先按 jobId+WSN+WAIT_EXEC 将 job 写 EXECUTING，再返回 true；公共 RPC dispatcher 在方法调用后才构造并发送异步结果。DmClientSender 只等待 60 秒，超时移除等待项并返回错误，DmClientRSocketApiProxy 将错误抛出。manager catch 仅记日志，finally 从本地 map 移除 job，没有结果查询、启动补偿或失败上报。
- 可达场景：合法任务 startJob 已提交成功，业务回报因延迟/丢失未在 60 秒内被 Worker 收到，连接自身无需断开。Worker 捕获异常且不调用 task.run，因此此场景 SQL 尚未执行；本地任务移除后 activeJobReport 也不再包含该 ID，数据库仍为 EXECUTING。迟到的 true 不会重新进入已结束的 Runnable。
- 恢复缺口：updateOverOutJob 只重置 PACKAGING/WAIT_EXEC，不处理 EXECUTING；queryErrorJob 只存在 mapper 声明，未见业务调用。工单 AUTOEXEC 段的 probeAutoexecSegmentUnderLock 明确把 EXECUTING/PAUSING 等当 in-flight healthy，不按心跳检查实际运行体。重连 notifyRegister 会将 EXECUTING/PAUSING 改 PAUSE，但连接一直正常的丢回报场景不会自行触发注册；不能把重启 Worker 作为已有可靠恢复协议。
- 手动暂停也不能收尾：stopJob 向 Worker 发 pauseJob；manager map 中已无 task 时静默返回成功，不发 JOB_PAUSE。Console 随后写 PAUSING；再次停止看到 PAUSING 直接返回，retryJob 只允许 PAUSE/FAILED。因此标准暂停/重试路径不能解除这个孤儿状态。此项是无执行体但状态持续活跃，不是已经执行的长 SQL 应被五分钟强杀。
- 与已有项区分：F-82 发生在确认后尚未建 job；本项已有 job，发生在 Worker 启动握手。F-271 是 RPC 接收池拒绝且方法未执行；本项要求方法已成功提交，但业务结果未及时到达。F-322 是打包跨轮次覆盖，不是本项必要前提。MySQL/PG 使用相同握手。
- 建议：建立带 attempt/Worker 进程身份的幂等启动握手与结果查询，区分已接受启动、已开始执行、结果未知。Worker 超时不能只丢弃句柄，Console 应能按同一尝试与 Worker 对账并记录告警/可恢复状态。暂停不存在任务时应返回明确的未运行/未知响应，经过身份与执行证据核对后收敛，而不是空成功。不能简单把所有 EXECUTING 超时置 INIT，避免对真实在飞 SQL 盲目重放。
- 回归验收：在 startJob 事务提交后延迟业务回报超过 60 秒（保持连接正常）、丢回报、请求到达前超时、提交失败、重复启动确认及晚到回包；断言每个尝试有可查询结果、真实未启动能安全恢复、真实已运行不重复启动。孤儿状态执行暂停/重试不应无限 PAUSING；同时覆盖正常长 SQL、Worker 重连/重启、事务/非事务和 MySQL/PG。
- 测试证据：完整读 ExecJobRServiceProviderTest，现有用例反射调用失败/完成/暂停 handler 并 mock 终态 CAS，未覆盖 startJob RPC 的提交与回报边界。已读 manager 没有补偿状态机；未执行真实延迟、断网、暂停或任何测试。
- 依据：AutoExecJobManagerImpl.java:66-77,88-120；ExecJobRServiceProvider.java:70-82；DmExecAutoJobMapper.xml:126-138,175-184,195-206；DmClientSender.java:69-107,124-137；DmClientRSocketApiProxy.java:49-64；MainRequestDispatcher.java:112-127；AutoExecScheduleService.java:125-129；TicketSegmentService.java:1072-1097；AutoExecServiceImpl.java:1794-1808,1864-1887；AutoExecRServiceProvider.java:42-55。

## F-324 [P1 条件性停止失效] 存活 Worker 重连被直接标 PAUSE，结束工单不停止真实执行体

- 入口条件：保留的单任务工单（按 depend_on_biz_id 查询 job）已经下载任务包并执行，Worker JVM 与数据库连接存活，仅 Console 通道中断后成功重建。WorkerRSocketClient 使用 reconnect 重建连接，普通连接异常继续重试；只有 RejectedSetupException 分支触发停止监听器。重连本身没有调用 AutoExecJob.pause 或清空执行 manager。此项不以 Worker 进程重启为前提。
- 状态错配：新的 CONN_SETUP 调用 DmServerSideRegistry.register，再调用 AutoExecScheduleService.notifyRegister；updateWorkerErrorJob 无活体核对地将该 WSN 的 EXECUTING/PAUSING 改为 PAUSE、normal=0。它没有发送 pause RPC，也没有等待正在执行的 SQL/事务结束。AutoExecJob 仍只消费本地 pauseRequested，并在已下载任务包内继续迭代；连接恢复后的 reportMessage 成功不会设置暂停标志。
- 可达结束链：同租户有操作权限的用户调用 /approval/endAutoExecJob；queryExecJobInfo 和 checkJobOperationEnable 不拒绝 normal=false。AutoExecServiceImpl.endJob 只要求 PAUSE/FAILED，直接写 TERMINATION、取消未完成 task 记录和执行活动，无 Worker 停止/对账请求。上层随后关闭执行 process 和工单。查询 VO 也在 PAUSE 时设 canEnd/canRestart，不因 normal=false 禁止操作；异常提示不能充当服务端停稳证据。
- 后果：在结束请求提交后，旧 Worker 仍可完成当前 SQL，甚至启动包内后续 SQL。任务级 TASK_START/FINISH 只按 queryId 和局部状态写回，不拒绝父 job TERMINATION；单任务 TASK_START 还调用 markExecutionRunning，将已 CLOSED 工单重新写 RUNNING。最终 JOB_FINISH 又被 job 终态 CAS 忽略，可能同时出现继续写库、任务明细重新活跃、工单状态不收敛。无需第二个 Worker，也无需先发生打包或确认失败。
- 边界与已有项：本项完整接口路径限定单任务/legacy 工单，不以 v2 多组能够被 queryByDependOnBizId 唯一解析为假设；注册层状态错配适用于同调度器任务，但各 v2 恢复入口另审。F-99 是 SQL 审计的注册后补报丢失；F-129 是 AsyncTask 执行器自己的暂停屏障；F-321 是尚未派发的定时任务取消；本项是存活 AutoExecJob 被注册通知虚标暂停后，结束操作未停止已经运行的任务。
- 重试旁路需保留但不夸大：retryJob 同样接受 PAUSE 并将 EXECUTING/WAIT_CONFIRM task 重置 WAIT_EXEC；本 Worker map.putIfAbsent 会拒绝同 jobId 的重复实例，故不能直接断言点重试必然双执行。跨 Worker 重新选址与旧消息交错仍应独立验证。
- 建议：区分连接代次与 Worker 进程/执行代次，注册后先上报活跃执行体并对账；失联状态记为恢复中/结果未知，而非等价于已确认 PAUSE。结束必须先确认停止屏障和事务结果，再落终态；无法确认时明确反馈未知且禁止盲目重试。task 回报与工单回写也应校验当前执行代次及父对象终态，避免迟到消息重新激活关闭状态。
- 回归验收：同 JVM、同 WSN、数据库连接不掉线，执行多语句事务/非事务任务时只重建 Console 连接；重注册后分别暂停、结束、重试，覆盖当前 SQL 执行中及两条 SQL 之间。只有确认停止后才能返回确定结束，结束确认后不得启动后续语句，实际已提交部分如实保留；迟到 START/FINISH 不重开工单。与真正 Worker 重启、拒绝握手、正常用户暂停及不同 Worker 接管做区分，MySQL/PG 均覆盖。
- 验证缺口：主代码检索未见注册通知调用 Worker 暂停/活体清单对账；未找到测试直接引用 notifyRegister/updateWorkerErrorJob。未运行重连或数据库测试。
- 依据：WorkerRSocketClient.java:133-177,196-205；ConnSetupProcessor.java:50-80；DmServerSideRegistry.java:68-78；AutoExecScheduleService.java:124-129；DmExecAutoJobMapper.xml:195-205；AutoExecJob.java:259-300,304-386,407-440；ApprovalController.java:256-267,442-445；ApprovalControlServiceImpl.java:1843-1858,1878-1897,1987-2010,2038-2044；AutoExecServiceImpl.java:1740-1764,1777-1807；DmExecAutoTaskMapper.xml:108-147；ExecJobRServiceProvider.java:249-265,301-360；ApprovalStateServiceImpl.java:229-235。

## F-325 [P2 确认本地缓存回收缺口] 远程 Worker 失败任务包在最终结束或换节点后没有回收路径

- 生命周期：AutoExecJob 将完整 QueryRequest 包下载到 Worker 的 app.data/temporary/exec/<jobId>.tasks.zip，MD5 与大小匹配时复用。run 的 completed 仅在 SUCCESS 且 JOB_FINISH 上报返回后设 true；finally 只有 completed=true 才删除任务包。失败、暂停、建会话失败等路径保留文件。保留以便重试本身合理，缺的是最终弃用后的回收。
- 确认可达：远程 Worker A 已下载包，SQL 失败后用户最终结束单任务工单，endJob 只改 job/task/审批状态，不删除远端包；doDeleteJob 同样只删除两类数据库记录。若重试派给另一 Worker B 并在 B 成功，只删除 B 的本地文件，A 不会再被调用。A 即使正常重启，Launcher 只准备持久 app.data 目录和启动组件，没有执行该目录清理。
- 现有清理不能覆盖：Console LocalFileService 每十分钟清理过期 EDITING 附件，处理的是 Console 本地同名文件；其 exec 目录独立扫描只匹配 *.tmp。RemoteFileService 的容量扫描从 dm_exec_file 加载结果文件，AutoExecJob 任务包未登记进此表；虽有 deleteTemp 方法，但主代码检索仅找到声明和实现，没有调用方。Sidecar 没有针对 exec/*.tasks.zip 的 TTL/容量扫描；AutoExecRService 只有 dispatch/pause 两个方法。
- 影响与限定：持续产生失败后放弃或跨 Worker 恢复的任务，可使原 Worker 磁盘占用持续增长；包内包含执行 SQL/参数，亦形成未受控的敏感内容留存。不是匿名下载漏洞，也不是声明所有成功任务都泄漏。同 Worker 后续成功能删除同名包；Console/Worker 共享 app.data 的单机形态可能受到 Console 清理影响，所以完整场景限定独立远程 Worker 文件系统。*.downloading 的正常异常 finally 会清理，不与完整缓存泄漏混算。
- 建议：为 Worker 缓存建立 job/attempt/hash 与最后使用时间索引，终态/放弃/迁移节点后可靠通知或定期对账回收；设置容量边界、失败重试保留期和告警，清理前排除活动下载、打开读取和仍有效的重试引用。清理失败需可重试，不能只靠一次成功 finally；不建议粗暴删除整个临时目录。
- 回归验收：远程 A 下载后分别 SQL 失败、建会话失败、暂停后结束、job 删除、改派 B 成功、A 重启及本地删除失败；到达约定期限后无人引用文件回收、活动文件不误删、容量计数准确。同 A 成功重试与 hash 不匹配重新下载仍正确；MySQL/PG 包含哨兵敏感参数的任务均验证文件生命周期，不在日志打印包内容。
- 方案/测试边界：lockfree-dml PRD R20/design 明确本迭代不改 sidecar/打包器，故本项是全仓既有能力缺口，不定性为该迭代漏交付。全仓测试文件检索未找到 tasks.zip/prepareTaskPackage/deleteTaskFile 覆盖证据；未运行测试或检查用户实际磁盘缓存。
- 依据：AutoExecJob.java:89-173,180-231,398-407；AutoExecServiceImpl.java:1344-1350,1777-1791,1890-1904；LocalFileServiceImpl.java:62-112,193-198,431-445；RemoteFileServiceImpl.java:119-144,282-285；AutoExecRService.java:26-31；GlobalConfUtils.java:63-85；DmWorkerLauncher.java:41-45,82-98,101-105。

## F-326 [P2 确认净化出口遗漏] SQL 审计净化未覆盖独立的查询结果消息，WebSocket/Open API 仍返回已知格式的数据原值

- 方案差异：C6 design §7 明确认为 AuditServiceImpl 消息净化后，ConsoleQueryService 的前端错误回显会自动跟随。当前实现的审计和查询结果是独立通道，这个前提不成立；不是未知错误格式原样保留的已裁决范围。
- 源头与传递：MySession/PgSession 继承 DefaultRdbSession，其 SQL 执行异常将 ex.getMessage() 传入 ResultMessageBuild.receiveMessage，随后 finishRecord(true) 推送 MessageLevel.Error。ImplResultMessageBuild 直接 setMessage；SessionAgent.watchResult 将结果加入 resultCache，watchAudit 另行发送审计。SessionRServiceProvider.lastResultList 返回 agent.popList，QueryServiceImpl.fetchQueryResult 仅更新会话状态并返回结果，没有从审计表读净化消息。
- 用户出口：ConsoleQueryService 的 !r.isSuccess 分支直接传 r.getMessage；正常 Message 分支也直接传 rm.getMessage。BuildResMsgUtils.buildConsoleMsg 直接赋 WsInfoEntity.message；QueryApi.applyMessageResult 将这些消息原样加入 msgList。AuditServiceImpl.recodeSql 只净化审计 DTO 到数据库 message/日志的副本，没有回写这条 RPC 结果队列。
- 可达场景与边界：已获准执行的 SQL 引发标准 MySQL Duplicate entry 或 PG Key (col)=(value) 冲突错误，结果消息仍带 value，即使同次审计 message 已净化。值可能是调用者本次提交的值，也可能来自数据库侧 SELECT/触发器计算等，不能把每一次冲突都描述为窃取未知值。本项确认用户面未满足已知错误值净化，不声称匿名越权或所有 DB 错误可完整脱敏；原有查询/写权限仍须通过。
- 建议：在明确的用户结果出口对 DB 错误消息应用同一净化策略，覆盖 Error Message 与失败 Result 两条分支，并让 WebSocket/Open API 共用；保留错误码、SQLState、列名和键名。内部错误分类应使用结构化字段或原始内部副本，不让展示净化破坏重试/事务判断。不要依赖异步审计回写来改变用户结果。
- 回归验收：MySQL/PG 标准冲突消息同时流经真实结果构造→SessionAgent→RPC→ConsoleQueryService→WebSocket/Open API，用户消息及审计均不含测试哨兵值，列名/键名和错误语义保留。覆盖 Message success=true/level=Error、失败 Result、审计写入失败或延迟；用户结果净化不得依赖审计成功。未知格式/嵌套括号/引号仍按明确选定的现行策略验证，不能用纯函数测试替代出口测试。
- 测试/范围：完整读取 DbErrorSanitizerTest，只测试纯函数及 DML_BATCH UNRESOLVED 包装文本，不能证明查询出口接入。主代码 sanitizer 引用仅见 AuditServiceImpl、DmlBatchAsyncTask 和工具本身；未找到 ConsoleQuery/BuildResMsg 专项测试文件。本轮没有运行数据库或测试。
- 依据：C6 design §7；DefaultRdbSession.java:296-301；ImplResultMessageBuild.java:46-56；SessionAgent.java:87-119,490-500；SessionRServiceProvider.java:130-141；QueryServiceImpl.java:358-368；ConsoleQueryService.java:779-787,845-860；BuildResMsgUtils.java:189-200；QueryApi.java:97,178-190；AuditServiceImpl.java:157-170；DbErrorSanitizerTest.java:23-163。

- 2026-10-20 自动执行出口扩展：AutoExecJob 从 ResultMessage.Error 直接取 message，最终失败通过 taskFailMessage 原样发送；ExecJobRServiceProvider.taskFailed 将其写入 AUTO_EXEC_TASK 的 biz_log。ApprovalControlServiceImpl.queryExecLog 读取该任务 bizId 的日志，将 content 原样赋给 DmBizLogVO，经 ApprovalController /autoExecLog 返回。即使 SQL 审计副本已净化，已知格式的冲突值仍能通过工单日志展示。这是同一错误出口遗漏，不另编号。不要求删除内部取证原文，应在普通用户日志投影净化，原始证据另受授权控制。F-16 已记录该接口的租户/任务归属校验缺陷，不重复报告；本条仅读取自己工单也可触发。
- 自动执行验收补充：MySQL/PG 标准冲突经真实 Worker 错误→最终失败 RPC→biz_log→autoExecLog 链检查哨兵值；覆盖直接失败与重试耗尽，审计成功/失败不应影响用户投影净化。SKIP 分支没有发送此 TASK_FAILED，不能声称所有错误策略都走同一日志落点；内部取证保真与用户消息净化分开验证。证据：AutoExecJob.java:343-388；AutoExecMessageDTO.java:52-58；ExecJobRServiceProvider.java:313-328；DmMonBizLogMapper.xml:queryListByBizId；ApprovalControlServiceImpl.java:1909-1934；ApprovalController.java:380-384。

## F-327 [P2 确认审计覆盖缺口] 混合列授权返回部分原文时，不产生敏感原文查看专用审计

- 执行链：configMaskingWithProvenance 按列剔除已有有效 DM_DAUTH_SENSITIVE 授权的来源；某列所有来源均获授权时，将该列 usingValueProcess 置 false。随后只有全部 sourceNames 都获授权的 allMatch 分支才调用 auditSensitiveOriginalView。混合结果中存在任何未授权来源，该分支不进入，但前面已豁免的列并不会恢复脱敏。
- 下游确认：SecValueProcessServiceProvider.processRow 用列开关覆盖查询总开关，并将列算法初始化为 ORIGINAL；在 VALUE 模式、没有 ROW 级算法覆盖的普通场景，获授权列直接保持原值，其他命中规则的列继续掩码。主代码中 SENSITIVE_ORIGINAL_VIEW 写入由 MaskingAuditUtils 集中完成，调用方仅查询两处分支与数据编辑器；未找到混合列结果的下游补记。
- 最小场景：MySQL 查询两列敏感数据 A/B，用户拥有查询权限及 A 的有效原文授权、没有 B 的原文授权；有效 VALUE 规则要求两列脱敏。结果为 A 原文、B 掩码，但不产生本次 SENSITIVE_ORIGINAL_VIEW 事件。用户并未越权读取 A；问题是合法原文查看未按该专用事件留痕，审计无法完整筛查这类访问。普通 SQL 执行审计可能存在，不能描述成完全无任何日志。
- 方案对照：C6 PRD 的总体目标是原值直出独立授权并形成审计；implement Step 3 明确仅实现 WithProvenance 全命中，因此本项是方案选取审计落点不完整，不冒称遗漏了一个明确要求的部分列分支。C8 追加审计字段/通道也不能补回从未产生的事件。PG 当前未接入列级血缘（F-308），不能声称当前 PG 同样已走此混合分支；接入后需同步验证。
- 建议：按一次查询聚合记录实际原文豁免列/来源，只要至少一列因敏感授权豁免就生成专用事件，不依赖整条查询 allMatch；保留全量/部分豁免类型、策略快照和资源数量，不记录数据值。区分授权决策事件与成功交付事件，避免把预分析误称为已读取；不以逐行记录造成审计风暴。
- 回归验收：MySQL 覆盖两列全授权、全不授权、A 授权/B 不授权、反向混合、单列多个来源和表达式；VALUE 与 ROW 模式分开验证。断言真实返回掩码与审计对象一致，混合豁免不能静默漏记，未授权列不误标为已豁免；事件不含哨兵值，数量按查询而非行数增长。PG 当前验证无血缘粗粒度行为，接入 lineage 后执行同一矩阵。
- 测试边界：SecRulesServiceImplTest 的 13 项主要覆盖新旧绑定/三态，并不调用查询列级豁免或事件落点；测试源码对 SENSITIVE_ORIGINAL_VIEW 的命中是 AuditChainColumnTest 通用审计字段验证，不能替代该执行链。仅静态阅读，没有运行测试或实际查询。
- 依据：QueryAnalysisServiceImpl.java:409-440,506-510；DmResAuthServiceImpl.java:125-129；DmAuthResMapper.xml:71-86；SecValueProcessServiceProvider.java:90-146；MaskingAuditUtils.java:71-95；C6 prd R4/A4、design §5、implement Step 3。

## F-328 [P2 条件性设计披露风险，非实现遗漏] 跳过批次的原始键边界随普通工单组接口返回，不受顶层 cursor 哈希保护

- 已确认事实：runSkipTick 从 checkpoint 取 loRaw、从目标库边界查询取 hiRaw，将二者写入 SkipRecord。正常终态 summary 和 sweep 的 dmlBatchSummary 都原样放入 cp.getSkips()；advanceUnderLock/persistRuntime 把摘要序列化到 exec_segments。groupList 将该列原样赋给 GovTicketV2GroupVO.execSegments，并经 /dbChangeV2/groupList 返回。字段是否在页面渲染不改变 HTTP 响应中包含原值的事实。
- 明确方案例外：C6 implement Step 4/Step 5 与现行 lockfree-dml.md §4.4 明文要求 skips 证据保留 RAW，DmlBatchLiterals 注释也排除 SKIP evidence。因此不能报告为“忘了净化 skippedBatches”或未交付 C6；本项记录的是保留原值与普通详情可见范围组合的残余设计风险，需产品/安全方确认。顶层 cursor 和 statusMsg 的哈希实现确实存在，不等于整个摘要不含数据值。
- 风险条件：分批键本身承载敏感值（例如邮箱/业务标识唯一键），合法执行人工 SKIP 后，能读取该工单组详情的用户并不一定拥有该键的原文查看资格。controller 使用 RefAnyOnes，groupList 在租户归属验证后原样输出，没有在该投影检查敏感原文授权或单独的取证权限。此处不把同租户访问扩展成跨租户/匿名读取，也不假定所有键都敏感、所有工单都触发过 SKIP。
- 功能边界：checkpoint 原值用于恢复，biz_log 原值用于受控排障，均有合法需要；风险不是要求删除这些功能证据，而是将同一证据副本交给普通用户响应。MySQL/PG 共用该任务/摘要/组返回链；触发需要实际产生 SkipRecord，并非每次查询或分批任务都会暴露。
- 建议裁决：明确“工单详情查看”是否同时授予键原值取证权限。若不等价，保留内部 checkpoint/biz_log 原值，普通详情对 skippedBatches 的 lo/hi 单独投影为句柄；原值仅通过有授权且留痕的取证入口提供。不要原地修改用于续跑的 checkpoint，也不要只在 Vue 隐藏字段。若明确允许原值，应在脱敏覆盖与验收说明中写出此例外及可见人群。
- 验证矩阵：MySQL/PG 的敏感字符串键、普通数字键，首次/非首次跳过、多次跳过、正常终态和 sweep 重放、同租户不同原文权限、跨租户拒绝。检查原始接口 JSON 而非仅页面文字；用户投影净化与 checkpoint 恢复保真同时验证。TicketSegmentServiceDmlBatchTest.dmlBatchSummary_skipsFrozen_additiveKey 只断言键存在/不存在，没有覆盖边界值披露与接口权限。本轮未执行测试或请求。
- 依据：DmlBatchAsyncTask.java:676-724,825-850；DmlBatchCheckpoint.java:121-131；TicketSegmentService.java:701-729,950-979,1180-1183；GovTicketV2ServiceImpl.java:1649-1655,1681-1692；GovTicketV2Controller.java:141-147；GovTicketV2GroupVO.java:61-78；C6 implement Step 4/5；.trellis/spec/backend/lockfree-dml.md:186。

## F-329 [P1 条件性脱敏绕过，执行链已确认] 查询后策略绑定失效，缓存分页与长字段读取把 DANGLING 当作无策略返回原值

- 最小生命周期：普通用户无敏感原文权限，在有效脱敏策略下执行查询并取得仍有效的缓存 resultId（usingValueProcess=true）；管理员随后 force 禁用或删除绑定策略，绑定键保留且无有效旧策略回退。用户无需重新查询，读取自己的缓存下一页或展开字段即可到达此链。当前新查询在分析期会被 DANGLING 拒绝，但缓存读取不走该分析。
- 配置变化可通过正常 API 达成：DmSecRulesController.specConfig/specDelete 在已绑定且 force=true 时允许执行；CheckRulesServiceImpl.configStatus 只更新 enable，deleteSpec 删除规则范围/引用/策略但不解除环境绑定。resolveBoundSpec 对 disabled/missing 返回 DANGLING；两链无规则时返回 valid=false 且承载 DANGLING 的 shell。这不是依赖数据库损坏或用户自己拥有策略管理权限的场景。
- 失守链：fetchResultPage/fetchResultData 校验角色、文件归属与文件大小后，经 DsQueryEditorServiceImpl→RemoteFileServiceImpl→Worker resultPageRead/resultDataRead；只读取缓存里的 QueryRequest，没有当前三态拒绝。doMask 调用 processSpi.begin→SidecarConfigServiceImpl→ConfigRServiceProvider.fetchSensitiveConfigByDs；后者只检查 isValid/senRuleList，把 DANGLING 壳返回成 null。插件 begin 将 conf=null 写成 SEN_KEY_SKIP=true，processRow 直接返回原始 rowData。分页随后 success=true；单元格也 success=true。
- 原值来源：ImplResultSetRowsBuild.receiveRow 在脱敏前将 JDBC 值提交 RowStorage，finishRecord 之后才 doMask；缓存并不是已脱敏快照。即使文件总开关 true、脱敏插件存在、没有列级原文豁免，仍会因当前失效配置被折叠为 null 而明文输出。MySQL/PG 均走该公共读取/配置链。
- 边界与去重：原有文件归属检查存在，不是跨用户文件读取；需要管理员先造成失效绑定，普通用户不能据此自行禁用策略。有效旧策略回退、NOT_BOUND 明确不启用、有效零规则策略不属于本场景。F-41 是单列缺少整行上下文；F-43 是二进制下载完全不调用脱敏；本项在正常调用 doMask 后仍失守，不要求导出权限或 ROW 模式。
- 方案关系：C6 design §3 明确把拒绝放在 Console 分析期，并保持 sidecar conf=null 行为不变；代码符合该局部安排，但安排没有覆盖缓存二次读取及策略变化的生命周期。应按 fail-closed 总目标补齐执行边界，不能把它误写成已有明确缓存三态要求却忘实现，也不能以查询提交时曾验证有效为所有未来读取背书。
- 建议：在实际读取所依赖的配置解析边界区分 NOT_BOUND/VALID/DANGLING，失效态明确拒绝或使用仍受控的可信策略快照，不能折叠为无策略。Console 若新增前置校验，还需处理校验后配置变化的窗口；RPC 层共享拒绝可以避免重复解析时空窗。按读取请求聚合拒绝审计，保留合法未启用与原文授权语义，不逐行制造事件。
- 回归验收：MySQL/PG 各在已缓存脱敏结果后 force 禁用、force 删除、恢复绑定、有效旧策略回退；分别读分页/单元格，断言 DANGLING 时不返回任何原始哨兵值且有明确错误。覆盖请求发出前后改变策略、插件不存在、策略 RPC 失败，以及 NOT_BOUND/有效零规则/root 原文快照的既有契约。先验证缓存真实原值与读侧处理，不能只 mock 已掩码 rowData；普通用户仅具查询权限也必须受保护。
- 测试/未扩展范围：console 测试源码检索未找到 fetchSensitiveConfigByDs/resultPageRead/resultDataRead 的直接覆盖；SecRulesServiceImplTest 只证明 disabled→DANGLING，不证明 RPC 保留该语义。自动执行与各导出转换器仍需逐个核对，不将本次缓存证据直接冒充所有出口完成。仅静态检查，未实际禁用策略、读结果或运行测试。
- 2026-10-20 导出扩展复核：FileConvertPlugin 实际注册 JSON/XLSX/SQL 三种转换器；exportResult 检查 DM_QUERY_EXPORT 与文件归属后，经 resultSetFileSaveAs/submitFileConvert 派发，未进行三态重验。三者从缓存取 QueryRequest 并调用同一 ValueProcessService，因此转换开始前发生上述 DANGLING 会输出原值，具有普通导出权限即可触发，无需二进制缓存下载。JSON 每行 begin，XLSX 每写出批 begin，SQL 每 INSERT 批 begin；转换期间失效可使先前批掩码、后续批原文，并正常走完成通知。场景选择字符串敏感列/默认全列，避免混入 F-47 数字 JSON 格式错误和 F-330 部分列 XLSX 失败。此为同一 null-collapse 根因的出口扩展，不新增重复编号。
- 导出验收补充：三格式分别覆盖开始前、队列等待期间、第一行/批写出后失效；完整文件不得含原文哨兵或形成部分泄露的可下载产物。保留 NOT_BOUND/有效回退契约，失效后的失败文件与完成状态应一致。证据：QueryEditorController.java:291-314；DsQueryEditorServiceImpl.java:259-285；RemoteFileServiceImpl.java:262；ResultSetRServiceProvider.java:99-111,122-140；FileConvertPlugin.loadPlugin；JsonFileFormatConvert.java:104-176；MsExcelFileFormatConvert.java:164-226；SqlFileFormatConvert.java:183-215,278-300。自动执行与授权撤销仍未在本条扩展中核完。
- 依据：QueryEditorController.java:384-417；DsQueryEditorServiceImpl.java:350-375；DmAuthServiceForBizImpl.java:166-178；RemoteFileServiceImpl.java:306-327；ResultSetRServiceProvider.java:196-241,245-304,323-354；ConfigRServiceProvider.java:125-139；SidecarConfigServiceImpl.java:63-64；SecValueProcessServiceProvider.java:62-92；SecRulesServiceImpl.java:102-109,129-168,229-245；DmSecRulesController.java:151-205；CheckRulesServiceImpl.java:356-370；DmSecSpecMapper.xml:102-112；ImplResultSetRowsBuild.java:111-153,274-286。

## F-330 [P2 确认导出功能缺陷] XLSX 使用筛选后的表头索引全部源列，取消勾选任意列会在非空结果上越界失败

- 用户入口：Result.vue 的通用导出弹窗提供每列 export 复选框，保留完整 insertOption.columns 数组，仅切换布尔值；confirmExportOption 原样把 columns 与所选格式提交 exportResult。XlsxOption 对应接收完整列配置，插件已实际注册，非仅未使用的内部辅助函数。
- 根因：MsExcelFileFormatConvert.doExportToExcel 先根据 isExport 过滤 meta，构造仅包含选中列显示名的 header；读取每一行时却按 c < meta.size() 遍历所有源列，并调用 meta.get(header.get(c))。源列数 N、勾选数 M<N 时，第一条实际导出行到 c=M 必然 header.get 越界。例：三列 a/b/c，取消 c，header 长度 2 但读取循环执行 3 次。问题不依赖脱敏、数据内容或方言。
- 影响与限定：合法的部分列 XLSX 导出无法完成，worker catch 后发转换失败通知；不能简单宣称必然永久 Pending，通知早到的竞态由 F-44 单列。全列导出不触发此特定越界；零行/offset 超过数据范围时可能只有表头，不证明部分列读取可用。列重命名还导致展示名被误用于源 meta 查找，但 ResultFileReader 对部分类型容忍 null，本轮不泛化成所有重命名必然 NPE。
- 建议：源元数据/读取索引用完整且稳定的源列序列，输出表头用独立投影；整行脱敏后再选出输出列，以保留 ROW 模式依赖。显示名只负责表头，不能作为源字段身份。同步检查单元格注释的源列→输出列映射，避免修复主循环后注释错位。
- 回归验收：MySQL/PG 各三列非空结果，全选、取消首/中/末列、仅一列、全不选、列重命名、同名显示名、空结果、offset/limit 与跨 500 行批次；断言文件可打开、表头/值/注释逐列一致，未选列不输出但仍参与整行脱敏决策。全不选按明确契约空导出或前置拒绝，不应异步越界。导出状态与失败产物处理应明确。
- 方案/测试边界：属于全仓既有导出能力，不是 C6 新增要求；plus-file-convert 文件检索未见测试类，本轮也未运行转换或浏览器。与 F-46/F-47 的 JSON 格式问题、F-329 配置失效绕过独立。
- 依据：Result.vue:357-375,1457-1476,1576-1589；XlsxOption.java:27-37；MsExcelFileFormatConvert.java:79-96,104-150,184-199,260-273；ResultSetRServiceProvider.java:99-111；MsExcelCellWriteHandler.java:afterCellDataConverted。

## F-331 [P2 确认配置失效] 自动执行打包未加载 taskMax 配置，后台结果读取限制固定使用兜底值

- 根因：DmDsUtils.fillRequestConfig 请求的配置键只有 defaultColumnDisplayChars 和四个 onlineMax 键，却对所有 requester 调用 fetchResultLimit。TICKET/CHANGE 不属于 online，后者读取四个 taskMax 键，必然缺失并使用兜底：3000 行、结果集 200 MB、单列 4 MB、单元素 1 MB。不是配置尚未保存的偶发现象；ConfigServiceImpl 仅转换请求结果，UserConfigServiceImpl.getSpecifiedConfigs 又按请求名称归一化，不会额外补回未请求的 taskMax 键。
- 真实调用链：AutoExecServiceImpl 打包阶段先创建 requester=TICKET 的模板并调用 fillRequestConfig，再把模板 resultConf 克隆给每条任务并序列化入包；Worker AutoExecJob 提交该 request，DefaultRdbSession 从中读取行数/大小限制，达到上限后发 Warn 并停止结果读取。ImplResultSetMetaBuild 也把列/元素限制传给取值器、把结果集/列限制传给存储，即使 cacheResult=false 仍初始化存储。MySQL/PG 共用这条链。
- 契约差异：RootUserConfig 声明 taskMaxRecordCount 默认 -1（不限制）、taskMaxResultSetMegaByte 默认 1024，但本链实际得到 3000/200；管理员将上限收紧或调大也都无效。低于兜底的资源限制不能生效，大于兜底或无限制的配置则仍被提前截断。不要把此次配置问题等同所有后台调用方：已确认的是经 fillRequestConfig 的自动执行打包链，直接自行提供完整配置 map 的调用需分别检查。
- 影响限定：限制的是 JDBC 结果读取，不是 SQL 的 DML 影响行数，不能声称 UPDATE/DELETE 最多执行 3000 行。AutoExecJob 只消费影响行数和 Error 消息，丢弃普通结果集；本轮不能据此宣称用户下载文件被截断或后台结果行直接泄露。任务资源配置失效本身已确认，与 F-123 的 displayChars 截断边界查询不是同一根因。
- 建议：按请求类型加载实际需要的配置，混合列表同时覆盖在线与后台键；保留 -1 不限制语义，统一配置声明与缺省策略。打包后配置采用快照还是执行时刷新需明确，但不能在打包当时就漏读已生效设置。不要通过让配置 provider 无条件返回所有键来掩盖调用方遗漏。
- 回归验收：在线/后台各设刻意不同的四项值，覆盖默认、-1、比兜底小/大；经真实配置筛选→fillRequestConfig→任务包反序列化断言全部字段，再验证 MySQL/PG 的结果读取边界及列/元素处理。任务结果限制不得改变 DML 影响行数语义；混合 requester 列表互不串用配置。测试替身必须按传入名称返回配置，不能把未请求 taskMax 键预塞 map 从而掩盖缺陷。
- 方案/测试边界：属于既有自动执行配置契约，非 C6 新增能力；.trellis 对 taskMax 的检索未发现专项验收。console 测试源码未找到 taskMax 的直接覆盖，fillRequestConfig 的已有命中涉及诊断 displayChars，不能证明任务限制有效。仅静态检查，未执行测试、SQL、任务打包或服务。
- 依据：DmDsUtils.java:189-245；RootUserConfig.java:307-314；ConfigServiceImpl.java:54-70；UserConfigServiceImpl.java:265-285；AutoExecServiceImpl.java:1481-1492,1546-1559；Requester.java:isOnline；AutoExecJob.java:335-356；DefaultRdbSession.java:496-508,560-572；ImplResultSetMetaBuild.java:60-61,115-128。

## F-332 [P2 条件性权限生命周期风险] 原文授权到期或撤销后，旧查询缓存仍按查询时的豁免开关返回原值

- 已确认行为：查询分析时有效的 DM_DAUTH_SENSITIVE 授权会将整个 QueryRequest.usingValueProcess 设为 false；带血缘的混合授权还会将已豁免列的开关置 false 并剔除其 sourceNames。ImplResultSetMetaBuild 将完整 QueryRequest 序列化进缓存元数据。缓存分页/长字段读取直接取该 queryInfo，doMask 在总开关 false 时返回，不再询问当前原文授权。
- 可达生命周期：普通用户保持 DM_QUERY_CONSOLE 与查询权限，先用短期原文授权取得有效缓存；授权自然到期，或管理员仅撤销该原文标签。DmAuthResDO.isEffective 按当前时间判断，新的 MySQL 列级分析通过 listAuthByUser 会排除失效授权，但旧缓存读取只检查文件所属租户/用户、文件存在及 worker 在线，仍返回原值。到期清理只删除授权记录，不改缓存 queryInfo；不是要求用户自行禁用脱敏策略，也不要求有导出权限。
- 方案边界：C6 design §1 和 desensitization-rules.md §1/§4 明确保留“豁免查询的文件 false，按原值读取”的语义，没有规定授权到期是否追溯缓存。因此此项登记为设计风险/待裁决，不冒称实现违反了明确的实时撤销要求。若企业把原文授权有效期理解为所有后续服务端交付的截止时间，当前机制不满足；若明确允许查询结果快照继续读取，则需把有效期与缓存保留例外告知授权人。
- 影响限定：已交付到浏览器或下载的内容无法通过撤权追回；本项关注撤权后才向服务端请求的未读页/未展开字段。缓存仍存在且账号保留查询入口角色是前提，不宣称可无限期读取或跨用户读取。MySQL/PG 共用缓存层；MySQL 的授权到期→新查询重新脱敏对照链已闭合，PG 需按无血缘的全资源授权模式验证，不套用 MySQL 列级能力（F-308）。
- 与 F-329 区分：本项的策略可以始终有效，读取因旧授权 false 开关在配置 RPC 之前短路；F-329 则是总开关 true 时 DANGLING 被折叠为 null。修复后者不会自动解决前者。混合列还存在已过滤来源不可直接还原的问题，仅把总开关重新置 true 不足以正确重算授权。
- 建议裁决：明确缓存属于可持续读取的授权快照，还是每次交付受当前权限约束。若采用实时撤销，读取边界需重验当前权限，保留不可变原始血缘与豁免原因/授权版本供重算，或失效旧缓存要求重新查询；自然到期也要生效，不能只挂管理员撤销回调。已生成导出文件的可下载权限与存活期另行明确。
- 验收与缺口：分别验证手动撤销/自然到期、全列/混合列、分页/长字段、撤销时正在读取、重新授权、普通查询权限保留/一并撤销，以及缓存清理前后。明确断言选定策略，不把旧快照原值当作无条件正确或错误。现有测试检索未找到缓存读取与原文授权过期的组合覆盖；仅静态审查，未改授权或读取数据。
- 依据：QueryAnalysisServiceImpl.java:388-440；DmResAuthServiceImpl.java:125-129；DmAuthResDO.java:isEffective；ConsoleQueryService.java:324-339；ImplResultSetMetaBuild.java:140-145；QueryEditorController.java:384-416；DmAuthServiceForBizImpl.java:166-178；DsQueryEditorServiceImpl.java:350-375；RemoteFileServiceImpl.java:306-327；ResultSetRServiceProvider.java:219-234,276-293,323-325；SecValueProcessServiceProvider.java:101-130；DmAuthServiceForManageImpl.java:81-92,450-478。

## F-333 [P1 条件性重复执行风险] GHOST 启动后的落库异常被归为能力失败，可在原迁移仍运行时自动改派 DIRECT

- 根因：ReleaseSegmentService.dispatchReleaseGhostSegment 的 try 同时包住 executeForRelease、记录 sessionId/taskId 的 persistRuntime、stmt EXECUTING 写回。任何 RuntimeException 都进入 LAUNCH_FAILED 分支并尝试消费路由 override，成功后立即创建/启动同一段的 AUTOEXEC 直发作业，未先停止或确认原 GHOST 执行体终态。能力不满足与“已启动但控制面记录失败”被混为一类。
- 最小故障窗口：已有合法可消费的路由 override，能力检查通过，executeForRelease 正常返回且远端迁移已运行；随后 persistRuntime 或 updateExecStatus 的单次平台库语句失败，但事务仍可继续、后续数据库操作恢复。catch 消费 override，dispatchDirectSegmentJob 记录 jobBizId 并直发原 stmtIndex 的 ALTER。该路径没有调用 releaseSessionQuietly/STOP；可能同时存在迁移与直接 ALTER，造成锁争用、重复变更尝试及平台状态与实际执行体不一致。并非每次数据库异常都可提交：连接持续断开或事务已 rollback-only 时，DIRECT 作业可能回滚，此情形不声称必然双执行。
- 第二个已确认暴露点：GhostServiceImpl.doExecute 在 START 和 submitTask 成功之后还调用 queryAsyncTaskByBizId（实际 mapper 查询）组装返回 VO；该查询失败位于 submitTask 的清理 catch 之外，会向上抛出且不 close。上层同样会按 LAUNCH_FAILED 尝试直发。START 不是事务内假动作：GhostTools.start 启动独立 runner，GhostExecutor 通过 ProcessBuilder 启动进程，平台数据库事务无法撤回远端进程。
- 补偿边界：submitTask 本身失败时已有 closeQuietly，不能报告整个启动链完全没有清理。这里选择启动成功后的查询/落库窗口，不依赖 F-133 的 close/start 竞态。上层 catch 本身也没有记录或确认原执行已停止；有 jobBizId 后 onReleaseGhostTerminal 明确忽略 GHOST 回调，原迁移正常完成不会再纠正这一段的 DIRECT 驱动判定。
- 方案对照：C7 D4/D8 允许能力不支持时显式审批直发，授权接受的是 DIRECT 的锁风险，不等于授权同时运行两个执行器。实现注释把 launch failure 扩为同一分支，但没有定义“确定未启动”与“启动结果未知/已启动”分类。此项是异常时序缺陷，不要求删除合法的能力 override。范围为支持 gh-ost 的 MySQL 发布路径；PostgreSQL 不运行 GHOST，不泛化为同型双进程风险。
- 建议：缩小可自动降级的异常范围，仅确定未启动的能力失败可走 DIRECT；启动成功或结果未知后，持久化/回读失败应进入待对账状态，保留稳定 session/attempt 标识。先可靠确认旧执行未产生副作用或已受控终止，再决定是否重派，不能仅依赖 best-effort close 或本地事务回滚。回调应按执行 attempt 匹配，避免异常恢复后旧执行覆盖新状态。
- 回归验收：能力拒绝未启动、START 成功后的 task 回读失败、首次 runtime 写失败、stmt 状态写失败、RPC 回包丢失、关闭失败/超时、平台库短暂恢复与持续故障；各有/无 override，核对远端进程数、目标表效果、段绑定及审计。同一段有存活或结果未知的 GHOST 时不得启动 DIRECT；真正未启动的能力失败仍可合法一次性降级。仅测试返回异常不够，须先证明远端已接收启动。
- 测试证据：ReleaseSegmentDispatchTest 的 override 用例覆盖能力失败且 executeForRelease 从未调用；GhostServiceImplTest.execute_submitTaskFailure_releasesTheStartedSession 覆盖 submitTask 抛错后的 close 调用，未覆盖其后的 queryAsyncTaskByBizId 与 manifest/stmt 写失败组合。未执行测试、启动进程或连接数据库。
- 依据：ReleaseSegmentService.java:257-305,319-330,452-469,724-725；GhostServiceImpl.java:570-572,618-678；AsyncTaskServiceServiceImpl.java:142-143；GhostTools.java:282-309；GhostExecutor.java:192-225；GovRouteOverrideServiceImpl.java:156-177；AutoExecServiceImpl.java:593-645；ReleaseSegmentDispatchTest.java:525-548；GhostServiceImplTest.java:1423-1439；C7 design D4/D8。

## F-334 [P1 条件性执行代次隔离缺陷] 发布 GHOST 重试遗漏活跃任务检查，旧追踪任务可将新执行段回写为失败

- 入口缺口：GovReleaseController.retryStmt 要求主账号/维护员，服务核验租户及目标库工单权限；但 retryReleaseStmt 允许 stmt=EXECUTING/PENDING，只检查 dm_exec_auto_job 是否有未完成作业，没有查 GHOST AsyncTask/session。首段即 GHOST 的发布条目没有 AUTOEXEC job，仍运行的迁移可以通过此守卫。hash/plan/precheck/diff 均通过时，prepareRetry 对所有非 SUCCESS 段关闭旧会话并清空绑定，再派发新 GHOST。不是匿名入口，也不是声称所有 schema gate 都能通过。
- 旧任务没有失效：prepareRetry→releaseSessionQuietly→closeQuietly→ToolsServiceImpl.closeSession 只关闭远端工具会话并删除 dm_exec_session，不调用 cancelTask，也未使旧追踪任务的配置或 future 失效。GhostAsyncTask 正常非终态每秒 delayTask，ScheduleExecutor 在 Delay 时继续调度。旧 session 消失后，旧任务的 isChainBound 分支会调用 writeBackTerminal(false)，再结束自身。
- 回调身份不足：GhostAsyncTask 向 onReleaseGhostTerminal 只传 releaseStmtId、segmentIndex、success、detail；其配置本有 sessionId，却没有传入。接收端锁住 release 后只检查当前段 EXECUTING、type=GHOST、jobBizId 为空，并不比较 taskId/sessionId/attempt。相同段重试后又符合这三个条件，注释所称 stale task of a rebuilt segment 防护实际上只挡住尚未重开的终态，挡不住重建后的同段。
- 最小交错：①首段 GHOST A 已运行、追踪任务仍 Delay；②有权限用户通过 retryStmt API，门禁通过，关闭 A 会话成功，启动新 GHOST B 并提交新绑定；③A 的旧追踪任务再运行，hasSession(A)=false，发同一 stmt/seg 的失败回调；④服务读取 B 对应的 EXECUTING 段，将其及 stmt 写成 FAILED，并进入发布链终态汇总；B 仍可在远端继续。B 后续成功回调又会因段不再 EXECUTING 被跳过，造成实际迁移成功而平台失败。此场景不要求 close 失败、两个进程同时存活或数据库篡改。
- 边界与去重：前端本轮检索到重试按钮仅在 FAILED 时展示，因此正常界面不直接提供运行中重试；API 的 EXECUTING 分支仍真实可达，不能以按钮隐藏作为服务端守卫。若旧任务在新绑定提交前回调，可能落入旧态/等待锁或死锁路径，不宣称每次重试必现；选择旧任务在新事务提交后下一次轮询即可闭合。F-84 是不同条目的同库执行顺序；F-333 是启动后异常→DIRECT 双执行器风险；本项是同段 GHOST→GHOST 的代次污染，根因独立。
- 方案对照：C7 D9 要求从失败段续跑、SUCCESS 不重放；implement M2.8 刻意复用既有 stmt 守卫，父任务 O-C7-4 已登记旧快照双 retry 竞态，但未提供 GHOST 活跃检查或回调代次校验。工单侧 TicketSegmentService.assertNoActiveBody 已检查每段的非终态 GHOST/DML_BATCH AsyncTask，可作为能力对照，不把工单侧已有保护误报为同样缺失。范围为 MySQL GHOST 发布链；PostgreSQL 不走此执行器。
- 建议：重试先在统一锁/版本边界核验当前实际执行体，不把“没有 AUTOEXEC job”等同无在飞任务；运行中 GHOST 应拒绝普通重试或进入明确停止/对账流程。回调必须携带并匹配当前 sessionId/taskId/attempt，旧任务只收尾自己的资源，不改变新段状态。取消旧追踪任务只能减少触发概率，不能代替接收端代次校验；已在飞回调仍需拒绝。锁序与既有 O-C7-4 一起核对。
- 回归验收：首段/中间段 GHOST、运行中直接调用 API、失败后正常重试、A 旧任务在 B 提交前后观察 session-missing、旧 FAILED/ABORTED/COMPLETED 回调、关闭成功/失败、B 最终成功/失败；断言旧 attempt 零状态/事件/后继派发副作用，只允许当前 attempt 推进。现有 AUTOEXEC jobBizId 匹配保护需保持；已 SUCCESS 段不可重放。采用可控调度及测试 MySQL/隔离 Worker，不能以单个回调重复调用测试代替跨重建测试。
- 测试证据：ReleaseSegmentDispatchTest.onReleaseGhostTerminal_casSkip_replayedHookNoAdvance 仅构造当前 SUCCESS；prepareRetry 用例仅构造 FAILED+PENDING 并验证 close 调用，未与旧任务再调度串联。GhostAsyncTaskTicketHookTest.sessionMissing_releaseBoundUnknown_judgedFailed_r3Mirror 确认会发失败回调，但接收端为 mock，未验证当前绑定已替换。仅静态阅读，没有执行 API、重试、测试或迁移。
- 依据：GovReleaseController.java:113-119；ProdReleaseServiceImpl.java:490-598；ReleaseSegmentService.java:137-158,452-477,520-549,565-586,729-741,844-860；GhostServiceImpl.java:1043-1059,1570-1575；ToolsServiceImpl.java:84-91,140-152；GhostAsyncTask.java:66-147,166-189；ScheduleExecutor.java:116-128,143-166；TicketSegmentService.java:447-486；ReleaseSegmentDispatchTest.java:365-435；GhostAsyncTaskTicketHookTest.java:322-328；C7 design D9/implement M2.8；父任务 O-C7-4。

## F-335 [P1 确认补偿事务锁冲突] Release sweep 外层锁住 stmt，内层 REQUIRES_NEW 更新同一行而无法完成修复

- 真实事务边界：ProdReleaseApprovalHandler.executeTicket 与 AutoExecServiceImpl.recoverReleaseCompletionIfDue 均为 REQUIRED；后者先 selectByIdForUpdate 锁 release，再 queryByReleaseIdForUpdate 锁该 release 的 stmt 行。随后经注入的独立 ReleaseSegmentService bean 调用 REQUIRES_NEW 的 probeReleaseSegmentUnderLock。DmDalConfig 使用 DataSourceTransactionManager，MyBatis 工厂绑定同一数据源；不是类内调用导致注解失效的情况。
- 根因：REQUIRES_NEW 挂起外层事务但不释放其 InnoDB 行锁。内层虽然避免重新锁 release，却会更新外层已锁住的 dm_prod_release_stmt：全段终态分支直接 updateExecStatus；GHOST COMPLETE 的最后一段、FAILURE/CANCEL、任务缺失或会话丢失分支也最终更新该行。外层同步等待内层返回，内层等待外层释放 stmt 锁，正常只能由锁等待/事务超时等异常打断；不冒称数据库必定识别为死锁，也不固定超时秒数。
- 最小可达场景：最后 GHOST 实际完成，但正常 terminal hook 写回抛错；GhostAsyncTask 捕获记录异常后仍可完成追踪任务，留下 task COMPLETE、segment/stmt EXECUTING。下一轮 WAIT_EXEC sweep 进入终态修复，内层先写 segment，再更新 stmt 时等待外层锁。超时后内层回滚，外层捕获异常记“下轮重试”，后续扫描重复同一锁冲突，不能靠重试自行收敛。无需人为制造半提交的 segment/stmt 数据。
- 影响边界：需要写 stmt 的补偿无法完成，发布单/审批可能持续执行中，等待期间 release 与 stmt 锁还会延迟同发布单的正常回调或重试。活跃任务且会话正常的只读探测、legacy 空 manifest，以及全部 stmt 已终态后的外层聚合不属于该写锁冲突。直接触发例是 MySQL GHOST；这是平台元数据库事务问题，不宣称 PostgreSQL 存在 GHOST 执行器。
- 方案对照：C7 implement M2.7 明确以 REQUIRES_NEW 获取新读视图，并强调不重取 release 锁；漏算的是外层同时持有的 stmt 锁。方案标注的 fresh 复读与 redrive 确实存在，因此同步修正 F-288；不能把本项根因错归为“没有写链推进代码”。
- 建议：统一修复写入的事务与锁所有权，禁止内层新事务写外层持有锁的行。可在同一事务采用一致的锁序及当前读；或在锁外探测后重新锁定、核验当前 attempt/版本再落库。不能只机械改 REQUIRED 而忽略原本需要解决的 RR 旧快照、并发回调及重复派发问题；远端副作用也不能当作本地回滚可撤销。
- 回归验收：使用真实 Spring 代理和隔离 MySQL 元数据库验证 COMPLETE/FAILURE/CANCEL、任务缺失、会话消失、全段终态但 stmt EXECUTING、活跃任务 no-op；并发 sweep/回调/重试，断言无自阻塞超时、当前代次至多一次推进、语句与发布/审批最终一致、正常锁竞争后可收敛。目标库 MySQL/PG 的非 GHOST 分支也应保留兼容验证，但不把 mock 方法调用当作事务验证。
- 测试缺口：AutoExecReleaseJobCompletionTest 直接 new 服务并 mock mapper，默认 manifest 为空；已有 sweep 测试主要覆盖全终态聚合。ReleaseSegmentDispatchTest 同样直接 new，probe 用例覆盖 job 驱动 GHOST 的跳过，未执行真实嵌套事务写回。历史测试通过数不能证明这个锁边界正确。本轮未运行测试、SQL、服务、RPC 或故障注入。
- 依据：ProdReleaseApprovalHandler.java:210-221；AutoExecServiceImpl.java:146-151,841-894；ReleaseSegmentService.java:520-549,590-680,688-695；DmProdReleaseStmtMapper.xml:65-75,118-126；DmDalConfig.java:61-62,190-203；V202609110003__prod_release.java:57-78；GhostAsyncTask.java:100-147,166-189；AutoExecReleaseJobCompletionTest.java:77-133,553-625；ReleaseSegmentDispatchTest.java:116-124,570-584；C7 implement M2.7。

## F-336 [P1 条件性并发重试覆盖] 发布重试在旧快照校验后无条件重置执行段，可覆盖另一请求的新 GHOST 绑定并再次启动

- 方案归属：父任务已登记 O-C7-4（陈旧 RR 快照双 retry，前 M2 既有风险，M2 新增 GHOST 会话 orphan），C7 implement M2.10 check 明确留待后续加固。本项是该遗留项的当前源码证据与可达交错，不冒称新发现了方案未知的问题，也不把迭代接受视为全平台已满足并发安全。
- 根因：retryReleaseStmt 先普通查询 stmt/release 并基于其状态校验；release=EXECUTING 时不会经过 PARTIAL_FAILED→EXECUTING 的状态 CAS。stmt=FAILED 时甚至不进入未完成 AUTOEXEC job 检查。通过各 gate 后 updateExecStatus 按 id 无条件写 PENDING，prepareRetry 再按普通读的 manifest 重置非 SUCCESS 段，updateRuntime 也仅 WHERE id，没有当前状态/代次条件。只有随后 dispatchFirstReleaseSegment 才获取 release 行锁，此时重置已经发生。
- 最小交错（MySQL 元库 REPEATABLE READ）：同一发布单一条语句失败、另一库组仍运行，release 合法保持 EXECUTING。失败条目的首段是 GHOST，之前能力拒绝而未建立 session/job。两名有权限操作者/两个页面同时重试 A/B，均读到 FAILED 并完成 hash/plan/precheck/diff；A 先写 PENDING、派发新会话 S1 并提交。B 在 A 提交后继续无条件写 PENDING（此前等待 stmt 锁也不会重做状态校验），其 RR manifest 仍是旧 FAILED 且 sessionId 空，于是清空当前实际 S1 绑定，再获取 release 锁、读取自身刚写的 PENDING、启动 S2 并提交 S2 绑定。无需关闭失败、回调失败、数据库脏写或非法权限。
- 锁为何不能兜底：排队获得行锁不等于重新做业务条件检查；UPDATE WHERE id 会覆盖等待期间提交的新状态。B 的新事务可见自己的 PENDING 写入，因此后置 dispatch 守卫会通过；segment 普通读仍可取旧快照。plan_hash 按设计不含 runtime，执行状态/会话变化不会触发计划漂移。也不能仅把普通读缓存清空当成解决 RR 读视图。
- 已闭合影响：S1 不会由 B 的 prepareRetry 清理（B 看到的是空的旧 sessionId），但 manifest 被 S2 替换，同段有两个独立启动请求/追踪任务且权威绑定仅剩后者。GhostService 每次生成独立 UUID，工具 START 的 compareAndSet 只保护同一 session，不保护同 releaseStmt/segment。若工具容量与能力允许第二次启动，可形成并存迁移/影子表竞争；不宣称两次 ALTER 必然都成功或会话永不清理。后续旧回调污染继续由 F-334 跟踪。
- 边界：此例刻意取初始 release=EXECUTING，不能套到两个请求均读 PARTIAL_FAILED 的情形，其状态转换 CAS 可能挡住一个请求；也不宣称 AUTOEXEC 必定双派发，其作业唯一键及调度时机需要独立验证。确认的 GHOST 执行体风险适用 MySQL，PostgreSQL 不运行 GHOST。共同重试协议的状态原子性仍应覆盖 MySQL/PG 发布条目。
- 建议：在统一 release→stmt→segment 锁顺序下读取当前状态、校验实际执行体并原子取得重试权，然后才做重置/清理/派发；或以版本/attempt CAS 实现等价协议。失败请求不能清除当前有效绑定；接收回调的代次校验仍必须保留。耗时 gate 放锁外时，返回后需校验执行状态与计划版本没有变化，不得直接使用旧检查结论覆盖新运行态。
- 回归验收：真实 Spring 事务与 MySQL 元库 RR，控制两个请求都完成读取/gate 后再交错推进，覆盖初始 EXECUTING 与 PARTIAL_FAILED、首段/中段 GHOST、旧 session 空/非空、第一次启动中/已结束、并发终态回调；第二请求须拒绝或幂等关联第一次执行，不得重置其 runtime。核对启动次数、会话/追踪任务、manifest 绑定和旧 attempt 回调副作用。另对 MySQL/PG AUTOEXEC 验证唯一键冲突、作业替换及远端已经执行后的行为，不能据本例直接判定它们全部通过或失败。
- 测试缺口：ProdReleaseServiceImplTest 直接 new 服务，retry 用例 mock 状态、段服务和自动执行，只断言一次请求可重建；ReleaseSegmentDispatchTest 的 prepareRetry 用例也未模拟双事务旧快照。没有真实并发隔离证据。本轮未调用重试、执行 SQL、启动迁移或运行测试。
- 依据：GovReleaseController.java:113-119；ProdReleaseServiceImpl.java:489-605,1828-1846；ReleaseSegmentService.java:136-158,257-290,565-586,724-737；DmProdReleaseStmtMapper.xml:118-126；DmProdReleaseStmtSegmentMapper.xml:62-71,104-119；ReleasePlanHashUtils.java:hash；GhostServiceImpl.java:584-678；ToolsServiceImpl.java:99-136；GhostTools.java:282-309；ProdReleaseServiceImplTest.java:105,1059-1079；父任务 prd.md O-C7-4 / C7 implement.md M2.10 check。

### F-336 补充：与其他库组完成回调的锁顺序相反（2026-10-21）

- 同一根因的独立交错，不新增编号：retryReleaseStmt 在初始 release=EXECUTING 时先 updateExecStatus(stmtA,PENDING) 获得 A 行锁，再由 dispatchFirstReleaseSegment 获取 release 行锁；正常 handleReleaseJobCompletion 先锁 release，完成 stmtB 后通过 queryByReleaseIdForUpdate 锁同 release 的所有 stmt，包括 A。
- 最小场景：发布单按设计并行执行两个不同数据库组；A 已失败且带 manifest，B 仍执行，其库内没有待推进后继。重试 R 先锁住 A；B 的正常完成回调 C 获取 release 锁并写 B 终态，聚合时等待 A；R 到达段派发又等待 C 持有的 release。形成 R(stmtA)→release 与 C(release)→stmtA 的锁循环，InnoDB 可选择其中一个事务回滚；无需双重重试、GHOST 旧回调、元数据损坏或同库乱序。A 为此前能力拒绝、没有旧 session/job 的首段 GHOST 即可闭合，避免借助旧作业清理的其他锁推导。
- 与旧快照问题区别：这一锁循环本身不依赖 RR 旧读视图，只需要相反的取锁顺序；把普通查询改为 READ COMMITTED 不能修复它。初始 PARTIAL_FAILED 分支已有 release 状态 UPDATE，不能不加区分套用本例；首次 startExecution 的 APPROVED→EXECUTING 同样先写 release，不属于本例。
- 失败恢复边界：若 R 成为牺牲者，其事务回滚，人工重试请求报错；若 C 回滚，Worker AutoExecJob.sendMessage 在异常后保留 messageList 并每 5 秒重报，因此不能称终态必然永久丢失。此处确认的是合法并行生命周期之间可发生本可避免的死锁/操作失败与延迟，不宣称 SQL 被本次死锁重新执行或自动形成重复提交。F-86 的无限重报资源滞留另行跟踪。
- 修复/验收补充：重试、回调、扫描与终态聚合需统一 release→stmt→segment/job 的实际锁协议，进入关键区后重验状态/代次。真实双事务测试控制 R 写 A 后暂停、C 锁 release 后聚合，再放行 R，证明消除锁循环并正确完成一次重试和 B 终态；覆盖 R/C 各成为牺牲者时的回滚与消息重报，避免测试仅验证方法调用顺序。MySQL/PG 目标数据库共用发布聚合层，GHOST 触发实例只适用 MySQL；PG/混合发布的回调边界需要保持回归。
- 现有 AutoExecReleaseJobCompletionTest.handleReleaseJobCompletion_locksReleaseBeforeStmtWrite 通过 Mockito InOrder 验证单个回调的锁顺序，确实证明该方法先 release 后 stmt，但未加入相反顺序的 retry 事务，不能据此声称跨入口无死锁。
- 补充依据：ProdReleaseServiceImpl.java:365-377,489-605；ReleaseSegmentService.java:136-158；AutoExecServiceImpl.java:684-734,746-778；DmProdReleaseStmtMapper.xml:65-75,118-126；ExecJobRServiceProvider.java:105-106,249-265；AutoExecJob.java:426-441；AutoExecReleaseJobCompletionTest.java:493-521。仅静态交错分析，未制造死锁、执行重试或运行测试。

## F-337 [P2 确认告警失败结果丢弃] IM 业务拒绝返回 success=false，告警层不检查也不记录该失败

- 真实协议：DingTalkMsgSendSpi 调用 client.execute 后，非零 errcode 走 MsgSendResult.failed(messageId, errmsg)，不是抛异常。ImSenderServiceImpl 原样返回该结果，sendRecord/sendDone 当前均为 TODO 空方法。AlertPushService.doSend 只调用 sendMessage 并忽略返回值，其失败日志仅在 catch 中产生。因此钉钉返回业务错误的合法协议分支不会留下该层发送失败日志或持久发送结果。
- 可达场景：租户启用机器人及 alertPushEnable，GHOST 风险或 DML_BATCH_UNRESOLVED 告警触发；签名不匹配、机器人策略拒绝或限流以非零业务 errcode 返回时，消息未送达，但该次失败被当作普通返回吞掉。网络异常另有 ImSenderServiceImpl 的 error 日志，不能误称所有发送失败均无日志。
- 影响：需要人工核对的未决批次可能只有平台段失败/summary 证据，没有预期 IM 提醒，也没有可定位到 messengerId/scene/ticketId 的业务拒绝证据；重复 sweep 在组已终态后不再沿原分支补发。本项不声称失败状态被改为成功，也不声称 pushAlert=true 本应表示已送达——其契约明确只是 accepted。
- 方案边界：ghost-online-ddl.md §6 的 afterCommit/direct-send/三层降级明确是 best-effort，不要求通知失败回滚业务。缺口是已定义的 MsgSendResult 失败协议没有被消费，导致降级缺少可观测性；可靠投递/outbox/重试属于需要另外明确 SLA 的增强项，不把它们全部当成本期漏实现。
- 建议：消费失败结果并记录安全的结构化投递状态，至少保留 scene、ticketId、messengerId、messageId 与净化后的错误信息，继续隔离每个机器人失败且不回滚业务；若告警承担上线运维保障，应另定义有限重试和人工补发。不得将 webhook token/secret 直接带入失败日志。
- 回归验收：真实适配器或等价协议桩返回业务拒绝而非 throw、抛出传输异常、成功、一个机器人失败另一个成功、开关关闭/无机器人；拒绝必须可观测且不污染业务终态。DML 未决状态保留、重复补偿不重复告警的原有语义需保留。
- 测试缺口：AlertPushServiceTest 默认返回 success，sendException 用例模拟 throw，并没有检查 MsgSendResult.failed 的处理；afterCommit 测试手动执行同步回调，不验证投递结果。仅静态阅读，未向钉钉或其他渠道发送消息。
- 依据：AlertPushService.java:82-109,251-285；ImSenderServiceImpl.java:117-146；DingTalkMsgSendSpi.java:100-105；MsgSendResult.java；TicketSegmentService.java:875-911,1013-1034；ChangeApprovalHandler.java:178-194；AlertPushServiceTest.java:123-155,178-200；.trellis/spec/backend/ghost-online-ddl.md:214-216。

## F-338 [P2 条件性慢通知放大锁占用] 工单补偿内层 afterCommit 同步发送 IM，外层审批锁仍未释放

- 调用链：ChangeApprovalHandler.executeTicket 在 REQUIRED 外层锁定 approval 行，调用 REQUIRES_NEW 的 TicketSegmentService.repairGroupUnderLock。DML_BATCH 终态补偿存在 unresolvedIntent 时注册 AlertPushService；内层提交后的 afterCommit 直接 doSend，后者串行遍历机器人，经 ImSenderServiceImpl→DingTalkMsgSendSpi→client.execute 同步执行 HTTP，没有独立队列或线程切换。
- 根因与影响：afterCommit 仅表示内层数据已提交，不表示外层事务已结束。Spring 仍须完成该回调才能从内层代理返回并恢复外层；外层 approval 行锁一直保留。配置正常但网络/通知渠道响应缓慢时，通知时长会被加到审批锁持有时间上，同工单其他组终态回调及需要相同锁的操作被迫等待；多个机器人串行发送会累加等待。严重时等待方可能超时，是否达到超时取决于 SDK/数据库配置，不宣称无限等待或固定秒数。
- 与 F-335 区分：这里不是内层更新外层锁行导致自阻塞，IM 最终返回后正常可恢复；内层失败判定已经提交，不会因机器人业务拒绝自动回滚。普通最外层事务的 afterCommit 也同步拖延请求返回，但其自身数据库锁通常已释放，不能照搬“所有 afterCommit 都持锁”。审批扫描发生在 worker pool，未证明阻塞 dispatcher 主线程，不夸大为全平台停摆。
- 方案对照：ghost-online-ddl.md §6 明确选择 direct-send 并以 try/catch 保证不抛异常；“never blocks submission”若指业务不中止，不能当作延迟隔离保证。此项登记实际锁范围下的运行风险，需为人工告警与执行控制面分别定义延迟预算，不要求凭一句注释推翻全部设计。
- 建议：afterCommit 仅投递独立、有界的通知工作项，不在仍持父事务锁的线程执行外部 I/O；可靠提醒可采用事务内 outbox 和独立投递器。队列拒绝/进程退出/业务拒绝要有可观测恢复，不为保留告警而退回同步发送；与 F-337 的失败结果处理一起验收。不能简单提前发通知而破坏 rollback 不推送的约束。
- 回归验收：真实嵌套 Spring 事务＋隔离 MySQL 元库＋受控慢 IM 桩，在补偿进入 afterCommit 时，让另一线程获取同一 approval 锁；改进后锁释放不能依赖 IM 放行，告警应仅在业务提交后投递。覆盖多个机器人、慢连接/读超时、发送失败、回滚不推送、投递器容量不足及正常终态，核对组/审批最终一致。通知公共层不依赖 MySQL/PG 目标方言，但本次嵌套链证据限定为工单 DML_BATCH 补偿，不扩称 PG 使用 GHOST。
- 测试缺口：AlertPushServiceTest 只 initSynchronization 并手动调用 afterCommit，未创建真实父/子事务、行锁或慢渠道；其通过不能证明控制面不受通知延迟影响。仅静态检查，未运行并发事务、HTTP、服务或测试。
- 依据：ChangeApprovalHandler.java:99-147,178-194；TicketSegmentService.java:808-809,875-911,1002-1034；AlertPushService.java:94-102,251-285；ImSenderServiceImpl.java:117-137；DingTalkMsgSendSpi.java:100；ApprovalTaskScheduler.java:175-193,299-304；AlertPushServiceTest.java:178-191；.trellis/spec/backend/ghost-online-ddl.md:214-216。

## F-339 [P2 确认重提估算旧值残留] 新 SQL 全部不可估算时不清空预计行数，详情保留上一版 SQL 的数值

- 写入链：resubmitInternal 创建局部 ticketUpdate，resubmitTotalRows 从 null 开始，仅累计本次预检有值的结果；全部未知时不调用 setExpectedAffectedRows，随后 approvalMapper.updateById(ticketUpdate)。DmApprovalDO.expectedAffectedRows 未声明可写 null 的策略，当前 MyBatis-Plus 默认 NOT_NULL 更新省略该列，旧值仍在。相反，ticketInfo.impactScope/impactScopeText 会按新预检更新，形成两套版本的数据。
- 最小场景：单个组首次 SQL 得到非空估算（包括真 0），执行失败后退回 REVISION，所有者将该组修订为新 SQL，规则检查通过但估算不可得。MySQL 可由本轮 EXPLAIN 超时/失败触发；PostgreSQL 可从字面量 INSERT 的已知行数修订成 UPDATE/DELETE（PgExplainPlanSpi 不支持该类原生估算），保持同一 PROD_DML 类型和库配对即可。重提进入 WAIT_APPROVAL/WAIT_EXEC/WAIT_RELEASE，不重新进入 PRE_INIT 估算阶段；旧数值不会由该阶段自动清除。
- 读侧证据：ApprovalControlServiceImpl 直接把 approvalDO.expectedAffectedRows 放进详情 VO，再独立把新 impactScope.rowsEstimated 放进 VO；因此可得到 expectedAffectedRows=旧值 且 rowsEstimated=false。此项只需单组，不依赖 F-116 的部分失败组重提漏汇总，也无需并发或持久化故障。
- 审批出口边界：QueryApprovalHandler 把同一列传给 QueryForm.affectCount；DingApiUtils 在非 null 时输出预计影响行数。若该轮实际生成/预览表单，旧数值会继续流入表单；不宣称 External 重提必然新建钉钉审批，其流程明确保留原审批直接执行。已确认的最小用户出口是详情接口，前端本轮未做浏览器验证。
- 方案对照：C3 PG UNKNOWN design §3 要求未知以 NULL 保留，PRE_INIT 使用无条件 updateExpectedAffectedRows 可以正确写 null；design §1 对 v2“totalRows null 不 set”的判断适用于新建 INSERT，却不能覆盖重提 UPDATE 的清空语义。这里不要求改变 null 对 RiskLevel 的评分（方案 b 明确保留），也不将有部分已知行数时的既定求和规则另报为缺陷。
- 建议：对本轮负责重算的列显式覆盖，包括写 NULL；可复用 updateExpectedAffectedRows 的明确赋值语义并放在相同事务。不要全局放开所有 null 字段的 updateById，以免清掉审批轮次、出站状态和其他未修改字段。与 F-116 一并明确本轮执行组集合，但即使只有一组，已知→未知也必须清空旧值。
- 回归验收：已有值 N→未知、0→未知、未知→0、未知→N，以及部分已知的既定聚合规则；MySQL 覆盖估算阶段失败后其他检查仍通过，PG 覆盖 INSERT→UPDATE/DELETE；核对同一 revision 的数据库列、precheck_result、risk scope、详情 VO 和实际适用的审批表单。真实 mapper 更新必须断言 NULL 落库，不能仅断言捕获的 ticketUpdate getter 为 null。
- 测试缺口：对 govticket 重提测试检索未发现 expectedAffectedRows 的已知→未知覆盖；C3 PRE_INIT 的 null 更新测试使用不同 mapper 路径，不能证明 resubmit 的 updateById 会清空旧值。未运行测试、SQL、接口、审批或浏览器。
- 依据：GovTicketV2ServiceImpl.java:1319-1368,1415-1432,1475-1497,2050-2062；SqlRowEstimator.java:170-185,208-222；PgExplainPlanSpi.java:supportByQueryType/analyze；DmApprovalDO.java:73-74；DmDalConfig.java:196-203；DmApprovalMapper.xml:155-162；ApprovalControlServiceImpl.java:771-790；QueryApprovalHandler.java:318；DingApiUtils.java:61-62；ApprovalTaskProcessor.java:200-220；C3 design §1/§3/§8。

## F-340 [P2 确认修订状态可被在飞回调覆盖] 其他组仍执行时允许退回，正常完成汇总可将 REVISION 改回 EXEC_FAIL

- 入口：returnTicketInternal 允许 ticketStatus=EXEC_FAIL 或 WAIT_EXEC，只要求至少一个 FAILED 组、未合并、正确工单类型与对象授权，没有要求其余组已终态，也不检查/停止在飞作业。退回仅更新审批状态为 REVISION，组状态和作业原样保留。v2 执行期间 taskStart 特意不将工单改 RUNNING，因此 WAIT_EXEC 确实包含其他组正在执行的正常窗口，不只是聚合遗漏。
- 最小顺序：同一 v2 工单有两个普通 AUTOEXEC 组 A/B；A 失败，B 仍执行，工单保持 WAIT_EXEC。有权限用户调用退回成功并开始编辑 A；B 随后正常完成，jobFinish→handleV2JobCompletion 读取已提交的 REVISION 工单，未校验父状态，写 B=SUCCESS；A=FAILED/B=SUCCESS 满足全终态，调用 failExecution。后者最终经 updateStatusByEnum 按 id 无条件把工单改成 EXEC_FAIL。用户再提交修订时，被 resubmitInternal 的 ticketStatus==REVISION 守卫拒绝。该交错无需并发改库、旧快照、重复消息或故障注入。
- 方案差距：09-13 return-revise design §1 把 WAIT_EXEC+FAILED 称作“聚合竞态窗口态”并容错允许，但没有区分“所有组已终态而父状态尚未汇总”与“部分组仍在飞”。实现忠实采用了这组守卫，问题在于该条件不足以建立稳定的修订窗口；不是没有照着方案编码。REVISION 被定义为不由调度器推进的非终态，但这里是仍活跃的回调主动覆盖，扫描忽略该状态并不能保护它。
- 范围：确认影响是退回成功后修订状态被撤销、编辑提交失败以及修订期间仍有旧执行活动；不声称未提交的浏览器文本一定丢失，也不推断所有重提绕过审批或 B 的 SQL 发生重复执行。使用普通 AUTOEXEC 即可触发，MySQL/PG 共用该平台层。GHOST/DML 回调的同类行为需结合各自父状态守卫另验，不用本例替代。
- 去重：F-115 是两个重提请求同时通过 REVISION 的版本竞争；F-320 是确认派发失败后恢复 WAIT_CONFIRM 的状态冲突；本项是单次合法退回与仍在飞的正常组回调之间缺少修订屏障，根因和入口不同。
- 建议：在同一工单锁/版本边界确认真实执行体已停止、所有应等待组已终态，再允许整单退回；保留 WAIT_EXEC 容错时至少明确它只接受全组终态的聚合遗漏。如果产品必须允许边执行边修订，应单独建模组级修订/执行代次，回调可保存旧组结果但不得覆盖父修订状态。只在回调遇到 REVISION 时完全丢弃结果会丢失真实执行证据，不是完整修复。
- 回归验收：A=FAILED，B 分别为 EXECUTING/PENDING/PAUSE 所代表的有效作业、SUCCESS/FAILED；退回与 B 成功/失败回调按先后及并发交错，退回→编辑→提交全过程状态稳定。全组已终态的 WAIT_EXEC 兜底应按选定规则可退回；仍在飞时拒绝或进入明确等待阶段。核对租户/owner/DBA 权限不变、成功组不重放、旧执行结果保留、新修订只提交一次。采用真实事务与可控回调，MySQL/PG AUTOEXEC 分别覆盖。
- 测试缺口：GovTicketV2ReturnReviseTest 的成功退回用例构造 EXEC_FAIL+单 FAILED 组；AutoExecV2JobCompletionTest 覆盖全终态失败汇总和非全终态不推进，但未与 REVISION 退回串联。当前静态证据不等于动态验收；未运行退回、SQL、服务、测试或浏览器。
- 依据：GovTicketV2Controller.java:150-165；GovTicketV2ServiceImpl.java:1199-1286,1319-1335；ExecJobRServiceProvider.java:249-265,331-361；AutoExecServiceImpl.java:1225-1277；ApprovalStateServiceImpl.java:55-59,285-316,374-376；DmApprovalMapper.xml:103-116；ApprovalStatus.java:50-54；GovTicketV2ReturnReviseTest.java:307-325；AutoExecV2JobCompletionTest.java:87-132；.trellis/tasks/archive/2026-09/09-13-gov-ticket-return-revise/design.md §1。

## F-341 [P1 条件性旧审批复用] 存量直连 OA 工单修改 SQL 后重提保留旧实例，可用旧通过结果批准新内容

- 可达范围：ApprovalProviderServiceImpl 的 DEPRECATED_DIRECT_CHANNELS 仅在 getTicketTypes 将钉钉/飞书/企业微信选项置 enable=false，注释与 10-09 bridge design §6 明确保留存量环境的提交、调度、Stream 和 getLastInfo。checkEnableApproval/checkApprovalAndReturnTemplate 仍按既有启用配置和模板检查，没有禁止这些存量运行路径。因此不是仅凭不可达旧代码报告；本项具体闭合钉钉直连路径，要求其仍配置启用且可读取旧实例。
- 重提缺口：PROD_DML DIRECT 工单执行失败退回 REVISION 后，resubmitInternal 更新组 SQL/预检、父状态 WAIT_APPROVAL、审批人员和 APPROVAL process INIT，却没有清空或更换 approIdentity/approvalUrl，也未创建新 OA 实例。replacePersons 只改人员表，updateProcessStatus 只改 process，均不会间接更新实例身份。External 是明确排除的另一路径，不把其沿用审批裁决混入本项。
- 最小顺序：钉钉实例 I 审批通过 SQL-A，平台执行失败；所有者合法退回并将 SQL 改为通过预检的 SQL-B，再重提。父单重回 WAIT_APPROVAL 但 approIdentity 仍为 I。ApprovalTaskProcessor.processWaitApproval 只在 identity 为空时 createApproval，所以不创建新实例；详情请求 refreshCache=true 可直接刷新，也可等到配置允许的轮询时机。DingApprovalProviderSpi.getLastInfo(I) 返回旧实例 COMPLETED/AGREE，refreshApprovalStatus→applyExternalApprovalResult(meta=null) 不校验内容版本/新审批轮次，调用 ChangeApprovalHandler.approvalApproved，将新 SQL-B 的工单置 WAIT_CONFIRM。
- 已确认影响：新内容没有经过新一轮 OA 审核就重新取得“审批通过、等待执行确认”状态，旧审批单仍只展示 SQL-A。没有跳过 SQL-B 的预检，也不宣称刷新本身直接执行 SQL；后续确认/执行权限仍存在。即使需要人工确认，也不能替代承诺的 OA 内容审批。无需伪造外部回调、盗取桥接凭据或两请求并发，正常读取旧实例即可。
- 方案对照：重提注释明确 Internal/DingTalk 回 WAIT_APPROVAL，09-13 return-revise 保留生产 DML 重审语义；09-14 修补本地 person/process 但未处理外部 identity。10-09 显示层废弃并不关闭存量运行链。External 重提保留原审批直接 WAIT_EXEC 的 D5 是单独的明确设计，不在本项要求下改变；发布审批轮次恒 2 的 F-319 也属于不同载体/根因。
- 建议：按渠道建立显式的新审批轮次，绑定不可变 SQL/revision 摘要；对于需要重审的直连渠道，保留旧实例为历史证据并生成新实例，拒绝旧实例对新轮次的终态迁移。不能只把 APPROVAL process 改 INIT；也不能只清 identity 而不处理已在飞 refresh/callback 携带旧结果的竞争。若决定终止存量直连，必须有受控迁移与服务端限制，不以隐藏下拉项代替。
- 回归验收：存量直连钉钉 SQL-A 审批通过→执行失败→退回→SQL-B 重提，旧 I 的主动刷新/轮询/迟到回调均不得批准 B；新实例包含 B 并在批准后才到 WAIT_CONFIRM。覆盖重提事务回滚、新实例创建失败、连续多轮和刷新与重提并发。其他仍支持的直连 provider 按同合同验证；External D5 和 Internal 重建审批人的既有语义保持。MySQL/PG 目标均受公共审批层影响。
- 测试缺口：GovTicketV2ReturnReviseTest 660-698 只验证人员重建与 process INIT，没有接真实 provider 刷新；存量渠道的显示层弃用不能证明重提轮次隔离。未运行测试、创建审批、查询钉钉、调用 API 或执行 SQL。
- 依据：ApprovalProviderServiceImpl.java:76-85,236-245,281-292,382-416,449-468,575-580,828-846；GovTicketV2ServiceImpl.java:1415-1432,1497,1596-1618；ApprovalPersonService.java:replacePersons；ApprovalStateServiceImpl.java:99-108；ApprovalTaskProcessor.java:200-220；ApprovalControlServiceImpl.java:380-399,1941-1957；ChangeApprovalHandler.java:273-300,311-312；DingApprovalProviderSpi.java:177-185,249-259；GovTicketV2ReturnReviseTest.java:660-698；10-09 bridge design.md:111-112,140；09-13/09-14 return-revise 方案。

## F-342 [P1 条件性审批状态回退] 直连 OA 重复/迟到完成刷新可将执行中的工单重新写成 WAIT_CONFIRM

- 实际入口：已配置的钉钉直连 Stream 在 BPMS_INSTANCE_CHANGE 时不按事件代次/本地阶段去重，直接 refreshTicket→queryByApproIdentity→refreshApprovalStatus。查询按实例/type/deleted 定位，不限制 ticket_status；ownerUid 为空时省略租户过滤，但本项不依赖跨租户或 ID 碰撞。refreshApprovalStatus 只排除 isEndStatus 与 External，不排除 WAIT_EXEC/RUNNING/EXEC_FAIL/REVISION。
- 根因：远端状态取回后 applyExternalApprovalResult(meta=null) 跳过仅为命令分支设置的 WAIT_APPROVAL/round 等守卫；COMPLETED 分支再次写 APPROVAL=FINISH，再调用 ChangeApprovalHandler.approvalApproved 无条件写 WAIT_CONFIRM。即使 apply 方法取得当前 ticket 行锁，meta=null 分支也不根据当前阶段拒绝回退；SQL updateStatusByEnum 仅 WHERE id，锁不会自动补上业务状态条件。
- 最小交错：直连 OA 首次完成事件使工单 WAIT_APPROVAL→WAIT_CONFIRM；合法确认后作业已派发，工单 WAIT_EXEC（v2）或 RUNNING（传统执行）。同实例重复/迟到实例事件再次刷新到真实 COMPLETED，非终态检查放行，将父工单改回 WAIT_CONFIRM。也可由两个在 WAIT_APPROVAL 发起的详情/轮询刷新，其中一个远端回包晚于人工确认产生同型效果；不需要用户在执行态主动请求详情强刷，不假设无认证伪造回调。
- 影响与边界：真实执行体没有被停止，父状态却回到待确认，详情由该状态重新给有权限用户 canExecute/canClose，并且调度不再按 WAIT_EXEC 走组补偿。正常任务完成回调仍可能最终纠正父状态，因此不声称必然永久卡死。重新确认是否重复 SQL 取决于后续作业/段守卫，本项不把状态回退直接等同已证实双执行；已确认是执行生命周期和可操作状态错配。
- 终态并发变体：首次 isEndStatus 检查在远端 HTTP 前；若读取非终态后等待期间工单变为 FINISHED/CLOSED，meta=null 处没有锁内重验，晚返回仍可改回 WAIT_CONFIRM。读取时已经终态的普通刷新确实会早退，不报告为完全没有终态保护。
- 方案/测试纠偏：phase9 research/03-callback-chains.md 将“重复写 WAIT_CONFIRM”作为同值幂等，并据此声明安全；ApprovalSyncIdempotencyTest.repeatedApprovalApproved_writesWaitConfirmTwice_idempotentSameValue 只调用两次 handler 并验证两次写同一个常量，未在两次之间推进工单。幂等只在当前状态仍是 WAIT_CONFIRM 时成立，不能推出确认后/终态后的重复回调安全。后续 promotion 条件更新也不保护 dm_approval 父行。
- 与 F-341 区分：F-341 要求修改 SQL/新修订，缺少新外部审批身份；本项同一 SQL、同一审批实例即可发生，要求刷新迁移有当前状态/代次 CAS。External 命令已有 WAIT_APPROVAL 守卫，不将问题泛化到该分支。范围为仍运行的直连 OA，具体入口已闭合钉钉；MySQL/PG 共用父工单状态层。
- 建议：在提交状态转换的统一事务边界重验审批实例、内容版本及当前阶段，只有合法 WAIT_APPROVAL→批准/拒绝的迁移才能触发 handler；已批准进入后续阶段的重复结果应无状态副作用。远端查询在锁外进行时，落库需再次校验而不是复用查询前判断。可同步记录重复/过期结果用于排查，不能依赖消息系统恰好一次送达。
- 回归验收：同实例两次完成之间分别插入确认派发、真实运行、执行失败、修订、完成/关闭；再覆盖远端查询期间状态变化。后续阶段不回退，重复结果不重置审批完成时间、不开放错误操作；旧结果仍可追溯。正常首次审批、External 命令拒绝及各 provider 正常结果映射保留；使用真实状态存储/受控 provider 桩，不能仅统计 handler 调用次数。
- 依据：DingApprovalStreamHandler.java:61-77,95-133；DingApprovalProviderSpi.java:88-108,177-185,249-259；DmApprovalMapper.xml:103-116,489-505；ApprovalProviderServiceImpl.java:148-156,382-416,449-480,575-580；ChangeApprovalHandler.java:311-312；ApprovalControlServiceImpl.java:380-399,474-493；ApprovalTaskProcessor.java:299-301；ApprovalSyncIdempotencyTest.java:45-60,108-125；phase9 research/03-callback-chains.md 幂等性分析。仅静态检查，未发送回调、查询外部 OA 或执行任务。

## F-343 [P2 确认活动取消回调不幂等] 已删除或尚未记录的任务收到 CLOSE 时空指针，钉钉返回 LATER 重投

- 执行链：DingApprovalStreamHandler 把任务事件 type=CANCEL 转成 ApprovalActivityStatus.CLOSE，再调用 updateActivity。服务在已存在的审批活动行 context 中按 taskId 找 originTask；若 originTask==null 且新状态 CLOSE，新增分支不成立，随即进入 else-if 的 canUpdate(originTask.getStatus(), ...) 求值，确定空指针。此例假设工单、process、activity 行均合法存在，不依赖其他空节点异常。
- 最小重复场景：活动 context 含 task T=RUNNING；第一次 CLOSE 通过 canUpdate(RUNNING,CLOSE)，从列表移除 T 并提交；相同取消再次送达，originTask 为 null，第二次无法成功确认消费。首次取消已提交但 ACK 丢失等重复投递形态即可触发，不需要人为改库。取消早于任务开始事件到达、或实例同步已把取消任务排除，也会落到同一分支。
- 重投边界：Stream listener 捕获 Exception 后返回 EventAckStatus.LATER，且此 catch 没有记录异常栈；handler 此前有事件内容 info 日志，不能说完全无日志。每次重投若 T 仍缺失则再次失败，不通过单纯等待自愈；实际重投次数/退避/是否达到供应商上限由 SDK/服务端决定，不能说必然无限重投或阻塞整个 Stream。
- 功能影响：活动级取消无法幂等确认，产生重复投递与排查盲点。独立的实例完成同步仍可能推进父工单，因此不把它等同于整单审批必然卡死。该问题不依赖 MySQL/PG 目标方言；已验证入口是仍运行的直连钉钉，External 桥接命令不是此活动事件协议。
- 方案/测试边界：phase9 R2 要求重复回调幂等，已有 ApprovalSyncIdempotencyTest 主要验证实例级 approvalApproved，不触达 updateActivity。主测试源码对 updateActivity/ApprovalActivityStatus.CLOSE/DingActivityType.CANCEL 的检索未见对应覆盖；不能用实例级两次调用通过代表任务取消协议已验收。
- 建议：缺失任务的 CLOSE 明确按幂等终态消费，不解引用空 originTask；同时保留取消的稳定身份/顺序证据或采用权威对账，避免只加 return 后又被迟到 RUNNING 重新添加。错误分类应区分可重试基础设施故障与确定性已处理/过期事件；日志保留事件标识及安全上下文，不依赖输出完整 payload。
- 回归验收：RUNNING→CLOSE→重复 CLOSE、CLOSE 先于 RUNNING、同步先删除取消任务再收到 CLOSE、取消事务回滚后重投、多个审批人同 activityId 但不同 taskId、已有 COMPLETED/REFUSE 的事件。重复取消成功确认且列表不被迟到旧事件复活，其他审批人状态不变；传输/数据库真实暂态失败仍允许重试。先用协议桩及真实持久状态验证，不向生产钉钉发送测试事件。
- 依据：ApprovalProviderServiceImpl.java:159-211；ApprovalActivityStatus.java:NEW/RUNNING/CLOSE/canUpdate；DmApprovalProcessActivityMapper.xml:31-42,128-139；DingApprovalStreamHandler.java:67-74,135-183；DingApprovalProviderSpi.java:190-193；DingTaskCallbackRO.java；phase9 prd.md R2；ApprovalSyncIdempotencyTest.java:108-125。仅静态检查，未运行测试或发起回调。

## F-344 [P2 确认取消活动同步遗漏] 全量刷新不清理已取消且缺席的活动，详情可在父单关闭后仍显示审批中

- 同步链：DingApprovalProviderSpi.getLastInfo 先跳过 status=CANCELED 的 task，再为 activityId 建立列表/map 项。如果某活动只有被取消的任务，该 activityId 整项缺席，不是返回空列表。ApprovalProviderServiceImpl.refreshApprovalStatus 只遍历 lastInfo.map 实际存在的键 updateContext，没有清理缺席活动或消费删除标记。
- 最小场景：本地已记录 A 活动的 T=RUNNING；远端取消 T，但任务取消回调没有成功送达。后续实例同步正常返回，T 被过滤且 A 没有其他任务，A 不在 map 中，本地旧 context 不会被更新，重复刷新同样不能修复。即使父实例 CANCELED/TERMINATED，公共处理也只关闭 process/工单，不修改该 context。
- 详情证据：ApprovalControlServiceImpl 对直连渠道 CLOSED（非 FAIL）审批步骤仍调用 convertApprovalActivities；RdpConvertUtils 在 context 非空时直接按 task.status 生成 RUNNING，不根据父 CLOSED 状态纠正。因此可能同时返回父单已取消与子活动审批中。父单终态后 refreshApprovalStatus 早退，该同步路径也不再修复历史明细。
- 边界：确认的是活动明细与同步收敛错误，不是实例取消失败或 SQL 被执行。同一 activity 仍有未取消任务时 map 项存在，整体覆盖可能清除旧 T，不能泛化为所有取消。同样不依赖 F-343 的重复 CLOSE 异常；本例不需要收到 CLOSE。MySQL/PG 方言无关，具体已核入口为存量直连钉钉。
- 方案对照：phase9 R2 把 getLastInfo 作为回调丢失的兜底，父实例状态能同步不代表子活动能对账。完整快照的缺席项需要明确语义；部分失败响应不得直接当空集合清库。
- 建议：协议区分完整快照/部分结果/取消标记，对同实例同轮次的活动执行对账，或显式输出取消/空列表；保留历史证据，避免旧 RUNNING。与增量回调统一版本顺序，不能盲目删除预创建的未来节点。
- 验收：单任务取消、同活动多人部分取消、整活动取消、父实例继续运行/最终取消、取消回调丢失、重复同步、部分响应失败；context 与详情均收敛，未来节点保留。已终态工单错误需有明确对账策略。现有同步测试主要检查实例状态；插件 getLastInfo 测试仅见注释示例，未发现取消过滤→清理→详情组合覆盖。
- 依据：DingApprovalProviderSpi.java:185-196,243-259；ApprovalProviderServiceImpl.java:382-416,564-573；ApprovalControlServiceImpl.java:517-533,716-722；RdpConvertUtils.java:706-770；ChangeApprovalHandler.java:330-342；DmApprovalProcessActivityMapper.xml:31-42；ApprovalInstanceInfo.java；phase9 prd.md R2 / research/03-callback-chains.md。未运行测试、外部 API、SQL 或浏览器。

## F-345 [P2 条件性活动状态回退] 较早的全量审批快照可覆盖已提交的实时完成回调

- 两条写入协议不一致：updateActivity 先锁 activity 行、读取当前 context，并用 ApprovalActivityStatus.canUpdate 阻止 COMPLETED/REFUSE 等终态退回 RUNNING；refreshApprovalStatus 则拿 lastInfo.map 逐项无条件 updateContext，既不比较当前任务状态，也没有快照版本/采集时间条件。mapper 的 WHERE 仅 process_id+activity_id。父 ticket 锁是在这些 context UPDATE 之后的 applyExternalApprovalResult 才取得，且增量 updateActivity 不以父锁为入口。
- 最小交错：本地 task T=RUNNING。刷新 A 的 getApprovalDetail 取得远端 T=RUNNING 快照；DingApprovalProviderSpi 随后还要逐个调用 getUserInfoByUid 组装姓名，在此期间审批人完成 T，独立 Stream 任务回调 B 写 T=COMPLETED、finishTime、remark 并提交/ACK SUCCESS。A 继续组装原 result 的 RUNNING DTO（不是重新查询 task），回到平台把整个活动 context 覆盖为旧列表。B 已提交的完成记录被旧状态替换，不需要数据库损坏或两个写入同时不加锁。
- 锁边界：A 真正 UPDATE 时会取得行锁，但只在 B 提交后排队执行陈旧赋值，不能补偿缺少版本/状态判断。B 的 canUpdate 只保护增量路径，A 不经过它。以实例仍 RUNNING、另有审批任务未结束的快照即可构造，父状态迁移 default 分支无动作，不依赖 F-342 的父单 WAIT_CONFIRM 回退。
- 用户出口：RdpConvertUtils 对 context 中 RUNNING 生成审批中活动，不再输出该任务原本的完成时间/意见。后续成功的新快照或重复完成回调可能恢复，但已 ACK 的消息不保证再次送达；不能称永久数据丢失或实际 OA 决策被撤销。MySQL/PG 目标方言无关，具体可达实现为存量钉钉全量刷新与 Stream 并行。
- 与 F-344 区分：F-344 不更新缺席活动，本项活动始终存在但被陈旧值覆盖。与 F-343 取消空指针、F-342 父状态回退分别记录，不能只修其中一条就宣布整个同步协议安全。
- 建议：建立按实例/轮次/任务身份的单调对账协议；完整快照落库时比较采集版本与当前已提交事件，或在锁内合并保留可靠终态和更新证据。仅在远端读取完之后加行锁仍有旧快照窗口；在整个外部 HTTP 期间持锁也有阻塞代价，不能未经权衡当作唯一修复。需要允许的撤回/重新审批应使用新 task/round 或显式合法转换，不一律以终态优先吞掉真实变更。
- 回归验收：受控 provider 桩在 getApprovalDetail 返回旧快照后暂停姓名查询，期间提交实时 COMPLETED/REFUSE/CLOSE，然后释放刷新；断言新状态/时间/意见不回退，已取消任务不复活。覆盖逆序、两次全量刷新回包乱序、同活动多个 task、不同轮次、未提交增量回滚、部分远端错误，保留真正新快照的正常同步。
- 测试缺口：审批相关测试检索未见 updateActivity 与全量 updateContext 的受控交错；ApprovalSyncIdempotencyTest 验证实例级 handler，不涉及该合并协议。仅静态推演，未发起真实回调、HTTP、SQL、测试或浏览器操作。
- 依据：ApprovalProviderServiceImpl.java:159-211,382-416,449-480；DingApprovalProviderSpi.java:184-205,212-245；ApprovalActivityStatus.java:canUpdate；DmApprovalProcessActivityMapper.xml:31-42,128-139；DingApprovalStreamHandler.java:66-72,135-180；RdpConvertUtils.java:729-770；ApprovalControlServiceImpl.java:517-533,716-722；phase9 prd.md R2 / research/03-callback-chains.md 同步兜底。

## F-346 [P2 条件性 Provider 半启动残留] 钉钉 Stream 启动失败后 API 缓存未清理，status 仍报告运行且直接 start 跳过

- 根因：DingApprovalProviderSpi.start 在 synchronized 内先 new DingClient 并 clientMap.put(ownerUid)，再创建局部 DingApprovalStreamHandler 并 start，成功后才存 streamHandlerMap。Stream 构建或 start 抛异常时无 catch 清理；DingApprovalStreamHandler.start 只有恢复线程 contextClassLoader 的 finally，没有关闭已构建的 client。
- 失败状态：API clientMap 已有项、streamHandlerMap 没有项；status 使用两张 map 的 OR，报告 running=true；后续直接 start 同样按 OR 判断 already started 并正常返回，不尝试修复 Stream。ApprovalStarter 启动循环捕获记录异常后继续，没有对该 provider 的周期恢复。条件是 Stream 同步启动抛错，不把 SDK 异步断线/自动重连与此异常混同。
- 影响与边界：Provider 可能只剩 API 部分而实时审批事件通道未建立，状态查询不能反映降级；若 SDK 在抛错前分配后台资源，局部 handler 未缓存也未 close，存在条件性资源残留，未实测 SDK 的具体分配时点。定时 getLastInfo 仍可能可用，不宣称所有审批功能失效。
- 已有恢复：配置变更的 restartProvider 先 stop 再 start，会清理 clientMap，进程重启也可重建，因此不是永久不可恢复。stop 无法从 map 找到那次启动失败的局部 handler，若它有资源残留仍需由失败路径负责。直连渠道弃用是显示层策略，10-09 design 明确保留存量运行，本项仍在审查范围。
- 建议：成功前仅持有局部资源，全部启动成功后统一发布；失败时关闭本次创建的 Stream/API 对象并保持可重试状态。状态区分 API 已就绪与事件通道健康；start/stop 使用一致的生命周期同步协议，不能用任一 map 存在表示全部运行。
- 回归验收：Stream builder 抛错、client.start 抛错、启动成功、同 owner 再次 start、显式 stop→start、禁用、并发启停；失败后状态不假报完整运行，第二次合法启动可恢复，资源只清理本次代次。采用离线 SDK 桩，真实网络/SDK 资源验证另行隔离进行。MySQL/PG 目标均共用该审批 Provider。
- 测试缺口：DingTalkApiTest 为 @Ignore 的手工外部集成探针，未覆盖部分启动与缓存一致性；未找到 ApprovalStarter/钉钉 Provider 的相应离线异常链测试。未启动 SDK、调用钉钉或运行测试。
- 依据：DingApprovalProviderSpi.java:69-135；DingApprovalStreamHandler.java:58-94；DingClient.java:构造器/close；ApprovalStarter.java:63-80,106-131；10-09 bridge design.md:111-112。

## F-347 [P1 条件性凭据暴露风险] 已跟踪的钉钉手工测试包含硬编码应用秘密及访问令牌打印

- 确认事实：Git 跟踪的 plus-provider-dingtalk/src/test/.../DingTalkApiTest.java 定义了非空应用标识、长字符串秘密和 agentId，并在另一个 AuthClientCredential 构造点使用同一秘密；手工 test 调用 getApiToken 后直接 System.out.println。文件注释称手工真实凭据探针，类级 @Ignore 阻止普通测试执行，但不会隐藏源码秘密。此记录不复制任何值。
- 风险条件：若这些凭据仍有效，能读取仓库/历史或该文件分发副本的人可能获得应用访问能力；若解除 Ignore 手工运行，返回的令牌会进入终端/IDE/可能保存的日志。未调用外部平台验证有效性、权限或归属，不宣称已发生滥用，也不声称当前 CI 自动执行了该测试。
- 与部署默认凭据 F-291 区分：本项为外部钉钉应用凭据出现在测试源码，不是数据库/JWT 默认配置；测试目录通常不进入生产包也不能消除源码传播风险。
- 建议：由凭据所有者核实并在有效时立即撤销/轮换；手工测试改为受控外部注入，删除令牌原值打印，增加提交前秘密扫描。只改当前文件不能追回 Git 历史及已分发副本；历史处置需明确授权，本轮不删除文件、不重写历史或轮换账号。
- 验收：当前测试源码和未来提交无硬编码真实秘密，手工运行输出不含 token；旧凭据失效证据由所有者提供，历史及日志处置范围可追溯。有效性未知时保留待裁决，不把删除字符串等同风险彻底关闭。
- 依据：DingTalkApiTest.java:28-76；git ls-files 确认该路径受版本控制；plus-provider-dingtalk/build.gradle 的测试依赖。仅静态读取，未使用其中凭据或访问外部服务。

- 2026-10-21 同类补充：Git 同样跟踪 plus-provider-feishu/src/test/java/com/clougence/rdp/feishu/FeishuCloseTest.java；其 :28,31 两个 FeishuClient 构造点包含相同的非空应用标识及长字符串秘密。该类是 main 手工关闭探针，不是常规 JUnit 自动执行测试；不能套用钉钉类级 Ignore 或 token 打印的事实。未确认凭据有效性/归属，不复制值、不验活；按本项统一要求所有者核实、必要时轮换与清理历史传播。FeiShuTest 的 probe 占位符不计入本证据。

- 2026-10-21 企业微信同类补充：Git 跟踪的 plus-provider-wechat/src/test/java/com/clougence/rdp/wechat/WechatTest.java:99-100 工厂方法含非空企业/应用标识及长字符串 secret；类注释称真实企业凭据的手工探针，类级 @Disabled 不消除源码传播风险。只记录路径和存在性，不复制凭据，不确认有效性/归属，不将钉钉 token 打印事实套到此文件。纳入同一所有者核实与必要轮换范围，本轮不修改测试或外部账号。

## F-348 [P2 条件性远端审批孤立] 实例创建成功后节点预测失败，已生成实例 ID 丢失且本地工单被标失败

- 顺序：DingApprovalProviderSpi.createApprovalInstance 先 approvalApi.createInstance（真实 startProcessInstanceWithOptions 写调用），得到 approvalIdentity；随后 getApprovalActivityList 再发独立 processForecastWithOptions，并在两步均成功后才返回结果。预测接口失败会直接抛出，方法没有以已知 ID 取消远端实例或持久化待对账记录。
- 最小场景：存量直连钉钉配置有效，创建实例 I 成功并已返回 ID；紧接的流程预测因网络错误/配额拒绝抛 ThirdPartyApiException。ChangeApprovalHandler.createApproval 捕获异常，写父单 FAILED 并调用 approvalFailed；对于无 CICD 关联的治理工单，该 handler 后续 updateChange 直接返回，不取消 I。updateThirdApprovalInfo 位于 SPI 完整返回之后，因此 approIdentity 仍为空。此例不依赖创建请求回包丢失或不确定是否创建，远端成功已经明确。
- 恢复缺口：I 的 Stream 事件按 approIdentity 查询本地行，查不到则记日志并正常返回，监听器随后 ACK SUCCESS；cancelApprovalInst 也只在本地 approIdentity 非空时调用取消，不能清理这个孤立实例。审批人员可能仍看到待办，但平台无法把其决定关联到已失败工单。进程/本地事务回滚不会撤回远端创建；同类后置本地 activity/identity 写失败也应列入验证，但不作为本例必须条件。
- 范围：ProdReleaseApprovalHandler 使用同一 SPI 及先建活动后登记身份顺序，也需纳入回归；具体已闭合的失败后行为是普通治理 DM_CHANGE。不是 F-77 的 External bridge STARTING 恢复问题，直连 SDK 不使用桥接的分阶段出站状态。新 External 桥接不在本项范围。MySQL/PG 目标共用该审批层。
- 边界：不声称孤立审批通过会执行 SQL，当前更直接结果是回调无法关联；也不声称每次会自动重复创建（FAILED 会停止正常等待审批扫描）。用户另行提单或崩溃后重扫是否重复，需要分别核对，不能把孤立实例直接写成已确认双执行。
- 建议：将无副作用的预测/必要校验尽量前置；远端创建后保留稳定本地请求标识与已知实例 ID，即便后续步骤失败也能对账/补建活动或受控取消。明确区分“创建失败”“创建成功但登记未完成”“创建结果未知”。取消本身失败应保留可恢复记录，不能只 best-effort 后丢掉 ID。
- 回归验收：创建失败未生成实例、创建成功后预测拒绝/超时、activity INSERT 失败、identity UPDATE/提交失败、进程退出、早到回调、取消失败与恢复；已成功实例必须可追踪且最多对应一个有效审批轮次，失败不可留无人管理待办。既有正常模板和 External 桥接保持。使用隔离 provider 桩/元库，不接生产审批。
- 测试缺口：ProdReleaseApprovalHandlerCreateApprovalTest 成功用例直接 mock 完整结果，异常用例 mock SPI 抛错并断言无 identity 写入，未区分抛错前是否已创建远端实例；不能证明无孤立资源。未运行测试、SDK、外部调用或 SQL。
- 依据：DingApprovalProviderSpi.java:143-173；DingApi.java:99-138,193-226；DingClient.java:callApi 异常分类；ChangeApprovalHandler.java:270-300,336-342；ProdReleaseApprovalHandler.java:128-150；ApprovalProviderServiceImpl.java:148-156,363-379；DingApprovalStreamHandler.java:66-72；ProdReleaseApprovalHandlerCreateApprovalTest.java:109-179；10-09 bridge design 存量直连保留约束。

## F-349 [P1 条件性调度启动阻塞] 飞书首次连接同步无限重试，使公共审批调度器迟迟无法启动

- 调用顺序：ApprovalStarter.init 在单个 daemon 线程里遍历全部主账号与 SUPPORT_LIST，同步调用 startProviderIfEnabled；循环全部结束后才 taskScheduler.start。飞书 start 在 synchronized 块内调用 FeishuClient.start(true)，后者同步 WsClient.start→connect→getConnUrl HTTP。并非把重连交给独立调度器后立即返回。
- 最小故障：一个已启用的存量飞书审批配置，在 Console 启动时无法访问连接地址发现端点（DNS/连接异常），且尚未取得服务器重连配置。WsClient 默认 reconnectCount=-1；首次非 ClientException 失败进入 reconnect，while(true) 调 tryConnect、失败后 sleep 120 秒继续。没有总截止时间，网络长期失败时不返回。ApprovalStarter 的 catch 只有异常抛出后才起作用，不能隔离这条内部重试循环。
- 影响：后续租户/Provider 未被初始化，公共 ApprovalTaskScheduler 的线程池与 dispatcher 也尚未创建；trySchedule 在 executor/taskInQueueSet 为空时直接 false。此进程依赖该调度器的等待审批创建、预初始化任务派发、等待执行补偿及桥接出站补偿扫描都可能停滞，不限于飞书工单。Spring init 自身是异步返回，因此服务表面可启动，不等同整个 JVM 启动阻塞。其他已运行 Console 实例可能分担，不能不问部署形态就声称全公司全部停摆。
- 条件限定：凭据等 ClientException 会直接抛出并被外层捕获，不是本例；成功取得 WebSocket URL 后的异步握手失败也不必然阻塞初始调用。选首次地址发现的持续网络/ServerException 可闭合默认无限路径。网络恢复后调用可能返回并继续启动，不宣称永久不可恢复。
- 方案与生命周期：10-09 design §7 只废弃新配置下拉，明确保留旧飞书运行链。将通用审批 scheduler 启动放在外部 Provider 完整就绪之后，使外部依赖故障扩大到其他审批方式。与 F-19 关闭时不回收线程、F-346 钉钉半启动状态不同，本项是启动阶段缺少依赖故障隔离。
- 建议：公共调度设施独立启动；每个 Provider 在独立、有界、可取消的生命周期任务中连接/重连，健康状态明确区分未连接、重试中、可用和永久配置错误。不能只捕获 start 抛错或增大 HTTP timeout；也不要通过全局 shutdown 阻断正常其他 Provider。
- 回归验收：隔离桩让飞书地址发现持续 IOException/503，验证其他租户/渠道及内部审批调度仍可工作；覆盖凭据拒绝、恢复联网、配置禁用、应用关闭、中途切换配置、多个 Provider 同时故障。确认重试有边界且关闭可取消、恢复后仅一条连接/调度实例。MySQL/PG 业务任务均需验证公共调度可用性，不连接生产审批服务。
- 测试缺口：FeishuCloseTest 仅见直接 start/等待/close 的手工流程，未覆盖地址发现失败与公共 scheduler 启动；未检索到对应 ApprovalStarter 离线故障测试。本轮未运行任何测试、网络请求、服务或 SQL。
- 依据：ApprovalStarter.java:54-80,118-131；ApprovalFlowService.java:36-39；FeishuApprovalProviderSpi.java:81-104；FeishuClient.java:68-101；WsClient.java:85-110,149-184,209-264；ApprovalTaskScheduler.java:79-90,176-180；FeishuCloseTest.java:29-39；10-09 bridge design.md:109-114。

## F-350 [P2 条件性事件误确认] 飞书启停窗口的空处理器吞掉审批事件，传输层仍返回成功

- 启动顺序：FeishuClient 构造时把两个审批事件回调设为 FeishuEventHandler.EMPTY；FeishuApprovalProviderSpi.start 先调用 client.start(true)，内部建立 WebSocket 并启用 EventDispatcher，再把 client 放入 map，最后 streamHandler.start 才安装业务 instance/task handler。WsClient.connect 调 newWebSocket 后返回，不等待后续业务 handler 安装；异步 onMessage 会在 executor 上处理帧。
- 最小交错：已有存量飞书工单，在 Console 启动或配置重启时服务端投递实例完成事件；WS 已连接但安装 handler 的线程尚未运行到 streamHandler.start。EventDispatcher 找到已注册的 approval_instance 回调，它再调用仍为 EMPTY 的字段，正常返回但没有 refreshTicket/本地写入。handleDataFrame 默认 Response(200)，仅异常才改 500，因此会确认这个没有被业务处理的事件。无需无效事件、恶意 payload 或连接故障。
- 停止窗口：Provider.stop 先关闭 streamHandler，把两个回调重新设 EMPTY，再关闭 client/WS。若此时已有事件在线程队列中并在 WS 真正关闭前执行，也可能空处理后成功确认。不是声称所有排队事件都会如此，必须满足执行与 ACK 发生在连接仍可发送时。
- 影响：审批状态的实时推进丢失，供应商收到成功后不保证重投；定期 getLastInfo 可补回当前状态，但受配置控制（缺省值分支为 24 小时，<=0 关闭主动同步），不能当作立即可靠消费。详情强刷或其他事件也可能修复，因此不声称整单必然永久卡死。MySQL/PG 公共审批路径受影响，具体为仍支持的飞书直连，不是 External 命令接口。
- 方案与去重：10-09 design §7 明确保留存量直连行为，本项不能因新下拉不可选而排除。F-349 是 start 同步重试阻塞公共调度，本项即便网络完全正常也存在启停顺序窗口。不是 doWithoutValidation 的网络验签问题。
- 建议：在允许连接接收事件之前完成业务回调安装，建立明确 ready/closing 门闩；未就绪消息应有界暂存或返回可重试结果，不得 ACK 成功。停止时先停止新接收、处理/可靠交接已接收事件，再解绑 handler。初始化字段的线程可见性也要纳入生命周期协议，不能仅靠缩短两句代码的间隔。
- 回归验收：控制 WS 打开后、业务 handler 安装前的线程切换，投递有效 approval_instance 与非 PENDING approval_task；停止时在 EMPTY 替换与 socket 关闭之间投递/释放队列任务。没有实际处理的消息不得成功确认；就绪后恰好处理，队列有界，关闭无孤立工作。验证同步开/关下的恢复及正常启动、配置切换，使用离线 WS/provider 桩。
- 测试缺口：现有 FeishuCloseTest 仅手工 start/等待/close；测试检索未发现 FeishuApprovalStreamHandler/FeishuEventHandler/handleDataFrame 的启停交错覆盖。未运行测试、启动 WS、访问外部服务或执行 SQL。
- 依据：FeishuApprovalProviderSpi.java:81-117；FeishuClient.java:48-60,68-123；FeishuApprovalStreamHandler.java:46-58,66-89；FeishuEventHandler.java:20-27；WsClient.java:252-264,302-347；WsListener.java:44-58；ApprovalTaskProcessor.java:222-242；10-09 bridge design.md:109-114。

## F-351 [P2 条件性分片组装竞态] 飞书同一事件分片并行读改缓存，可漏片或重复派发完整事件

- 执行模型：WsListener.onMessage 将每帧独立提交 WsClient.executor（固定线程池，CPU×2+1）；handleDataFrame 在 sum>1 时调用 combine。即使 socket 回调有序，executor 任务仍可并发。combine 对同一 msgId 使用 getIfPresent→new byte[sum][]→put，缓存线程安全不保证复合操作原子；共享数组写入与完整性扫描也无互斥。
- 漏片交错：合法两片 seq=0/1 同时读到缓存为空，各自创建数组并只填自己的槽位，先后 put 同一 msgId；后一次替换前一次数组，两调用均 return null。原始两片都已收到但缓存仅保留一片，业务未调用，也不发整消息 ACK，外部重投才可能补齐；过期后缓存被清除。不是网络真的丢帧。
- 双派发交错：三片消息的 seq=0 已缓存；seq=1/2 两线程取得同一数组，均先赋值后扫描，可能都观察到全槽非空，各自返回完整 payload。没有原子完成领取标记，两个线程均调用 EventDispatcher。完成后未移除或封存数组；同 ID 重投片段在缓存存活期也可再次拼出整消息。核心缺口是一次组装过程内部可双领取，区别于供应商正常重复投递。
- 范围：需要有效多分片事件及相应交错，不影响 sum=1 的组装路径；实际发生取决于事件大小/飞书分片策略，未取得真实分片样本。重投或后续同步可能恢复，不称永久丢失。重复处理可到 FeishuApprovalStreamHandler.refreshTicket，但不宣称因此 SQL 必然重复执行。
- 建议：按连接/消息身份维护有界组装状态，原子初始化、串行更新槽位、完整消息只领取一次；记录处理/ACK 结果并定义失败重投语义，不能仅删除缓存后让迟到片段创建第二次任务。保留大小/片数/超时限制及连接代次隔离。
- 验收：两首片同时 miss、最后两片并发、乱序、重复片、处理失败重投、ACK 丢失、过期、重连同 ID；所有片已到时可组装，单次组装只有一个业务调用，失败仍可恢复且资源有界。覆盖单片对照。现有测试检索未见 combine/Pbbp2/WsListener 并发覆盖；仅静态推演，没有发送真实帧或运行测试。
- 依据：WsClient.java:59-60,94,302-372；WsListener.java:55-58；FeishuApprovalStreamHandler.java:66-89；FeishuClient.java:72-101；plus-provider-feishu/build.gradle。MySQL/PG 目标方言无关，适用于存量飞书主动事件通道。

## F-352 [P2 条件性重连失活] 飞书异步握手失败被重连标志吞掉，后续不再安排连接尝试

- 执行链：WsClient.reconnect 先设 isReconnecting=true；tryConnect 只要 connect 正常返回就报告 true 并退出重试循环。connect 调用 OkHttpClient.newWebSocket 发起异步握手，不保存其返回句柄、不等待 onOpen；conn 仅在 WsListener.onOpen 赋值。因此 tryConnect=true 并不证明连接已建立。
- 最小交错：初次地址发现失败或已建立连接断开后进入 reconnect；本次地址发现恢复并返回合法 URL，异步 WS 握手快速失败（例如连接拒绝或没有特殊永久错误头的 503）。在重连调用线程执行 finally 清除 isReconnecting 之前，另一回调线程先进入 onFailure，看到标志仍为 true 就直接 return。随后调用线程把已提交握手视为成功退出，清除标志；最终 conn=null、isReconnecting=false，失败没有留下待重试信号。线程调度可以把这一窗口放大，不要求非法输入或供应商永久配置错误。
- 自恢复缺口：pingLoop 只在 conn!=null 时发 ping，空连接只睡眠，不触发 reconnect；本次已终结的失败握手也不会再给 onOpen。WsClient.start 被 inited 的 CAS 挡住；Provider.status 仅看两个缓存，仍可显示 running，直接再次 Provider.start 亦因缓存存在跳过。显式 stop→start/配置重启可恢复，不声称绝对永久失效。
- 范围与排除：仅当失败回调落在重连标志清除前，正常的较晚 onFailure 会启动下一次重连；ClientException 的永久拒绝分支另论。与 F-349 地址发现同步无限循环不同，本项地址发现已经成功且调用已返回，主要后果是该飞书实时事件通道停止恢复，不是公共 scheduler 必然阻塞。定期 getLastInfo/详情刷新仍可能补回审批状态；不直接推导 SQL 重复执行或所有工单永久卡死。MySQL/PG 均共用此通道，10-09 bridge design §7 明确保留存量直连。
- 建议：将连接中、已打开、失败、关闭纳入单一有代次的状态机；以 onOpen 为成功边界，失败回调必须在当前尝试上记录失败并驱动有界退避，不能把“已有重连线程”当成已经接管该异步失败。禁用/停止时取消当前尝试及待重试任务；状态查询区分 client 已创建与连接健康。
- 回归验收：离线桩在 newWebSocket 返回前、返回后但 finally 前、finally 后分别触发失败；再覆盖 onOpen 成功、网络恢复、永久拒绝、禁用与关闭。每次可重试失败都应产生后续单一尝试，关闭后不得继续重试；不允许 conn=null 且无待恢复任务但状态宣称健康。保留没有竞态的成功/晚失败对照，避免只测同步 connect 抛错。
- 测试缺口与依据：该插件测试目录只有 FeishuCloseTest 手工 main 和 FeiShuTest OpenAPI 探针，未覆盖 WS 异步握手交错。WsClient.java:97-131,149-219,253-264；WsListener.java:44-46,74-113；FeishuApprovalProviderSpi.java:81-104,121-126；FeishuClientKiller.java:97-112。静态推演，未运行测试、SDK、服务、网络请求或 SQL。

## F-353 [P2 确认关闭协议缺陷] 飞书收到服务端关闭帧不回应关闭握手，清理与重连回调无法按正常路径到达

- 项目路径：WsListener.onClosing 仅调用 super.onClosing，既不回复 webSocket.close，也不推进连接状态；disconnect/reconnect 只在 onClosed 或非永久失败 onFailure 中执行。此处不能假设父类自动处理关闭握手。
- SDK 证据：build.gradle 指定 oapi-sdk:2.7.1；对本机 Gradle 缓存对应 jar 进行 javap -c -p 只读反汇编，确认 WebSocketListener.onClosing 只有 return。RealWebSocket.onReadClose 保存 receivedCloseCode 后调用 onClosing；仅在客户端已 enqueuedClose 且队列为空的分支取得 streams 并调用 onClosed。另一条 onClosed 在 writeOneFrame 写出本地 Close 时触发。服务器先关闭而客户端尚未 close 时，两条路径均无本地 Close 可推进。不是依据其他版本 OkHttp 推测。
- 最小场景：正常已连接、客户端尚未请求关闭，服务端发有效 Close（如维护/连接轮换）。SDK 接收该帧后 loopReader 因 receivedCloseCode 已设置而正常退出；RealWebSocket$1.onResponse 对正常退出不调用 failWebSocket 或自动 close。业务 onClosing 什么也不做，conn 仍非空，onClosed 不能自然到达，事件读取已停止而正常重连未启动。无需并发交错或非法帧。
- 心跳与影响边界：WsClient 使用默认 new OkHttpClient，SDK Builder 的 pingInterval=0，initReaderAndWriter 不安排协议级 PingRunnable。自有 pingLoop 是二进制业务 PING，忽略 send 布尔结果；PONG 分支仅更新配置，没有失联截止时间。若远端/中间设备随后断开导致写异常，onFailure 仍可能恢复；若仍接受写入但不再发业务事件，缺少有界恢复保证。因此确认的是关闭协议缺失及实时通道中断/延迟风险，不声称每次正常关闭都会永久泄漏或永不重连。定期审批查询亦可能补回状态。
- 与既有项区分：F-352 是建立新连接时失败信号丢失，本项发生在已建立连接收到正常关闭帧；不依赖 isReconnecting 竞态。10-09 bridge design §7 保留旧飞书直连，适用于 MySQL/PG 的公共审批通道。
- 建议：onClosing 对回调所属 socket 完成协议允许的关闭应答，并在明确连接代次与 stopping 状态下推进清理/有界重连；为未完成关闭设取消期限。不要简单在 onClosing/onClosed 两处无条件启动重连，以免引入双连接与旧回调误清新连接。心跳需要可验证的接收时效和失败处理，不能把 send 入队当作对端存活。
- 回归验收：离线 WS 桩发送服务端先行 Close，验证收到客户端关闭应答、旧资源释放、只启动一次新连接；覆盖客户端先行关闭、同时关闭、关闭应答超时、发送失败、配置禁用/应用停止、正常 PING/PONG。收到 Close 后不得继续宣称连接健康，也不得在停止场景自动重开；恢复时限应由本地策略保证而非依赖远端额外制造 I/O 异常。
- 测试缺口与依据：手工 FeishuCloseTest 只主动关闭客户端，没有服务端 Close 场景。WsListener.java:60-72；WsClient.java:91,115-131,284-300；plus-provider-feishu/build.gradle；本地 oapi-sdk-2.7.1.jar 中 WebSocketListener.onClosing、RealWebSocket.onReadClose/loopReader/writeOneFrame/initReaderAndWriter、RealWebSocket$1.onResponse、OkHttpClient$Builder 构造器。仅读取源代码与现有 jar 字节码，未执行插件/测试、发起网络连接或生成产物。

## F-354 [P2 条件性停止失效] 飞书关闭不取消已进入的重连循环，停止后仍可继续地址发现请求

- 生命周期链：已运行 Provider 的 WsListener.onFailure 在回调线程直接调用 reconnect；后者在原线程睡眠、同步 getConnUrl 并循环。FeishuClientKiller.close 虽然确实设置 autoReconnect=false/inited=false、disconnect、shutdownNow 与 cancelAll，但 reconnect 的循环及 connect 都不检查这两个标志，sleep 吞掉 InterruptedException 而不退出。关闭只阻止尚未进入的正常入口，不能取消已经进入的重连任务。
- 可达交错：连接断开后回调线程已进入重连，正处于 jitter 或地址发现失败后的退避睡眠；此时用户禁用/重启 Provider。stop 从两个 map 移除并关闭对象，清理线程池和当前请求后返回。旧回调被 shutdownNow 中断时，sleep 忽略中断，或正常睡眠结束后，仍执行 tryConnect→getConnUrl。选择地址发现继续 IOException/503，tryConnect 捕获为 false 后仍继续；有限重试配置会继续剩余次数，负数配置可长期持续。不要求正常启动一定取得负数配置，也不将每次关闭都称为永久无限循环。
- SDK 清理不能代替取消协议：对实际 oapi-sdk:2.7.1 jar 只读反汇编，RealCall.execute 在调用者线程直接执行 interceptor chain，Dispatcher.executed 只登记 runningSyncCalls，不检查异步 executor 是否关闭。cancelAll 仅遍历当时的 readyAsync/runningAsync/runningSync 请求，没有阻止后续新同步请求的永久关闭标志。因此 shutdownNow/cancelAll/evictAll 不能保证旧任务不再发起 getConnUrl；即使重建 WS 因 executor 已关闭而失败，之前的地址发现请求仍已发生。
- 影响与边界：Provider.status 因 map 已移除可显示停止，但旧线程仍保留 client、配置与重试日志，继续尝试外部访问；再次启用会创建新对象，旧尝试未可靠回收。长期残留取决于重试配置及故障持续时间；永久 ClientException 或其他退出条件可能结束旧任务。此项不证明关闭后一定建立成功的新 WS、不证明执行 SQL/创建审批，也不把所有池资源都说成没有清理。
- 与已有项区分：F-349 是首次启动重试阻塞公共 scheduler；本项用已经正常启动、对象已进入 Provider map 的实例，关闭入口可实际拿到该 client，缺口是停止协议不终止在途重试。F-352/F-353 是连接恢复失活，本项是反方向的停止后仍工作。10-09 bridge design §7 的存量生命周期仍适用，MySQL/PG 无方言差异。
- 建议：重连任务必须有明确 owner、可取消句柄和停止状态；每次退避结束、发起地址发现/握手前检查同一生命周期代次，保留并响应中断。关闭先关闭新任务入口、取消在途尝试，再有界等待任务退出并清理资源；不能仅关闭 HTTP executor，也不应在停止时把旧对象重新加入缓存。
- 回归验收：离线桩分别阻塞在 jitter、退避睡眠、地址发现请求与握手期间，然后禁用/重启；stop 返回后的旧代次不能再发起请求，已有请求应取消/有界退出。覆盖有限/无限重试配置、持续 IOException/503、恢复联网、永久拒绝、重复 stop、新旧配置切换；验证线程/请求计数收敛，新代次独立工作。避免仅测连接正常时 close 或只断言 map 为空。
- 测试缺口与依据：现有 FeishuCloseTest 的 main 仅 start/等待/close，未构造在途重试；FeiShuTest 是 OpenAPI 探针。WsListener.java:74-113；WsClient.java:149-219,222-264,423-429；FeishuClientKiller.java:97-144；FeishuClient.java:103-108；FeishuApprovalProviderSpi.java:108-126；SDK RealCall.execute、Dispatcher.executed/cancelAll。仅源码/字节码静态核对，未运行测试、线程故障注入、SDK 或网络请求。

## F-355 [P2 条件性审批同步与错误分类缺陷] Provider 内层异常包装使外层特化处理不可达

- 确认异常链：FeishuApi.getUserInfoById 在 client.callApi 外 catch(CallApiException)，计划对 code=41012 返回离职用户占位名称。但 lambda 中 checkSuccess 抛出的 CallApiException 首先被 FeishuClient.callApi 捕获；handleCallApiException 对 41012 落入 default 并抛 ThirdPartyApiException（OTHER），没有向外重新抛出 CallApiException。两类分别继承 RuntimeException，外层 catch 不匹配，预定降级分支不可达。
- 业务影响：FeishuApprovalProviderSpi.getLastInfo 已成功取得实例详情和审批状态后，仍遍历全部非 TRANSFERRED task，并为每个非空 userId 同步查姓名。任一历史任务用户查询返回上述错误，整个 getLastInfo 在 return 前失败；ApprovalProviderServiceImpl.refreshApprovalStatus 无法拿到 lastInfo，更不会应用已取得的终态。OTHER 异常继续向外抛，回调刷新失败；定期同步也走同一入口，因此相同远端数据/错误持续时不能靠周期重试修复。
- 条件与边界：需要仍待同步的存量飞书工单，且任务用户名查询实际返回该错误；未确认当前租户是否存在此类历史用户，也不宣称所有离职用户都会返回同一码。已被本地判为终态的工单在 refresh 入口提前退出，不受这次同步阻断影响。远端审批事实未被撤销，此问题是本地同步不能推进；不声称 SQL 已执行或重复执行。
- 同类证据：FeishuApi.getTemplates 在 callApi 外 catch(CallApiException) 的模板错误定制分支同样被内层包装截断；1390002 已有内层模板错误映射，不能声称此码完全未处理，仅外层定制提示/其他码分流失效。本项以姓名降级失效及审批同步阻断为主要风险，不另计同根编号。
- 建议：在统一转换之前处理预期的用户不存在响应，或建立保留供应商错误码的明确异常契约后按类型处理。将已验证的审批事实与非关键姓名补全解耦，保留 task/userId 与可追溯的名称缺失标记；不能把权限拒绝、无效审批数据等所有错误一概吞掉，也不能把失败误判为审批通过。
- 回归验收：实例详情成功且状态 APPROVED/REJECTED，历史任务姓名查询返回预定不存在码；验证占位显示生效、审批事实正确同步。覆盖正常用户、多个任务仅一人不存在、用户接口权限拒绝/网络失败、终态本地提前返回、重复回调及定期同步。测试必须跨过真实 callApi 转换层，不能直接 mock getUserInfoById 返回占位字符串；另核模板错误的最终分类与提示。
- 依据与验证缺口：FeishuApi.java:63-88,173-201；FeishuClient.java:120-176；CallApiException.java:21-30；ThirdPartyApiException.java:23-78；FeishuApprovalProviderSpi.java:169-219；ApprovalProviderServiceImpl.java:382-419；FeishuApprovalStreamHandler.java:66-89；ApprovalTaskProcessor.java:221-242。插件现有两个手工/网络探针未覆盖上述异常转换组合。适用 MySQL/PG 公共审批，.trellis 10-09 bridge design §7 保留存量直连；仅静态审查，未查询实际用户或远端审批。

- 2026-10-21 企业微信同根补充：WechatApi.getUserNameById 在 retryCall 外捕获 WeComException，试图对 60111 返回离职占位；WechatClient.retryCall 已捕获该异常并在 default 包装为 ThirdPartyApiException，故降级不可达。WechatApprovalProviderSpi.getLastInfo 在取得实例状态后，对已接受/拒绝节点的首个 subNode 查姓名，失败会阻止整个 ApprovalInstanceInfo 返回。要求实际返回 60111、相关节点被选入且本地工单非终态；不宣称所有离职用户均受影响。
- 企微同根附带影响：getUserIdByPhone 的 46004、getInstanceDetail 的 301026 和 getTemplate 的 301025 外层特化捕获也被 retryCall 提前包装截断；其中模板不存在的 APPROVAL_TEMPLATE_NOT_EXISTS 分类不能通过该外层分支产生，而是通用 OTHER。修复需覆盖真实 retryCall→外层处理组合，并分别保留网络、配置、权限和不存在错误语义，不只 mock 最终 API 方法。证据：WechatApi.java 的上述四个方法；WechatClient.java:retryCall；WechatApprovalProviderSpi.java:getLastInfo；WechatApprovalCallbackSpi.java:handle。已跟踪测试中未检索到 getUserNameById/retryCall 组合覆盖；未运行测试或查询企微账号。
- 钉钉同根补充：DingApi.createInstance、getApprovalDetail、getApprovalActivities、cancelApproval 都在 DingClient.retryCall 外用 catch(TeaException) 特化模板不存在、实例不存在或“提交后 15 秒内不可撤销”等错误；但 DingClient.callApi 在 lambda 抛 TeaException 时先捕获并包装为 ThirdPartyApiException，外层 TeaException 分支无法命中。于是对应条件不会得到预期的 APPROVAL_TEMPLATE_NOT_EXISTS、实例不存在或撤销时间窗分类，外层仅重抛包装后的通用异常。getApprovalDetail 正常成功路径仍可返回真实结果，本补充不把分类错误直接推断为所有审批同步失败；实例不存在/撤销失败如何影响工单收敛需按调用方状态机另验。DingApi.getDingUidByPhone 不在此 TeaException 包装链，不混算。证据：DingApi.java:99-149,152-183,193-226,268-297；DingClient.java:134-189；ThirdPartyApiException.java；存量直连启用条件见 F-348。回归用受控 Ding SDK 桩分别返回 processCodeError、processInstanceIdError、aflowProcessInstStatusException 15 秒内与已终结、普通 403/500，跨 retryCall 核最终类型、提示与取消/同步状态；未请求真实钉钉服务。

## F-356 [P2 条件性共享订阅误解除] 修改单个环境审批配置会退订仍被其他环境或在途工单使用的飞书模板

- 调用链：有 DM_DS_MANAGE 权限的环境参数 bind/unbind 进入 DmEnvParamServiceImpl；AUTH_TICKET_INFO、SQL_TICKET_INFO、CHANGE_TICKET_INFO 的 beforeValue 只要存在，就调用对应 SPI.useTemplate(ownerUid, oldTemplate, null)，没有比较其他环境/参数或在途实例。飞书实现直接 unSubscribeTemplate；SDK 请求只含 approvalCode，通过 owner 对应的应用 client 发出，不包含 envId、配置键或实例 ID，无法表达“仅取消本环境引用”。
- 最小正常场景：同一 owner 的环境 A/B 已配置同一飞书模板 T，T 的应用订阅有效。管理员解除 A 的审批参数，调用成功便退订 T，再删除 A 参数；B 的参数未改，但应用对 T 的订阅已经被解除。无需并发、网络失败、恶意输入或跨租户。同一环境的不同审批用途共享 T 也存在同样问题。
- 在途场景：即便 T 没有其他配置引用，A 从 T 改用 U 时，原来用 T 创建且尚未终态的审批仍需要事件更新。代码直接退订 T 后订阅 U，没有等待旧实例结束，也没有为这些实例保留订阅。模板列表 removeAndRefresh 同样会退订，未见对现有配置/在途引用的检查；仅隐藏模板选项不应被等同于所有消费已结束。
- 同链失败恢复：环境参数更新为 T→U 时，processTicketEnvParam 先调用飞书退订 T，再订阅 U，最后才更新元库；该服务没有补偿把已发生的远端退订与元库写入绑定。若 U 订阅返回非忽略的业务错误或网络异常，方法在写库前抛出，元库仍引用 T，但远端 T 已被退订。即使没有其他环境共享 T，也会使现存配置的回调订阅失效；调用者重试前持续不一致。若订阅成功但后续 Mapper 写入失败，也可能形成元库仍指向 T、远端已切到 U 的相反错配。此为 F-356 的同一远端订阅生命周期缺陷，不另编号；具体回调中断取决于飞书投递/轮询时序。
- 影响与恢复：在飞书按该模板订阅投递事件的通道中，B 或旧实例的后续实时状态更新可能停止；不是远端审批被取消，也不是所有审批永久失效。定期 getLastInfo 或手动刷新可补回（定期同步可禁用、缺省间隔分支为 24h）；再次绑定/显式订阅 T 可恢复。具体外部投递时序未实测，已入队事件不保证立即消失；确认缺陷是本地单引用操作直接撤销共享远端订阅。MySQL/PG 共用这条审批配置链。
- 建议：按应用身份和模板维护订阅需求，合并全部环境/用途配置与尚需事件的实例引用；仅在确实不再需要时退订，或者采用明确的保留订阅策略。配置变更与远端操作应有可重试对账，避免只做进程内计数；对旧值等于新值的无效变更不应先退订再订阅。
- 回归验收：A/B 共享 T、同环境多用途共享 T、单环境 T→U 且 T 仍有在途实例、移除模板列表但配置仍引用、最后引用释放、重复保存与并发绑定/解绑；另注入退订 T 成功而订阅 U 失败、远端两步均成功而元库更新失败。断言一个引用解除不产生全局 unsubscribe，仍需实时同步的实例可继续收事件，失败后元库配置与远端订阅可对账恢复；最终无人使用时按保留策略处理。使用离线 SPI/SDK 桩与远端契约集成测试分层验证，不仅断言参数表变化。
- 依据与缺口：DmEnvParamController.java:86-103；DmEnvParamServiceImpl.java:66-133；FeishuApprovalProviderSpi.java:233-240；FeishuApi.java:256-305；ApprovalProviderServiceImpl.java:907-945；ApprovalTaskProcessor.java:221-242；本地 oapi-sdk:2.7.1 UnsubscribeApprovalReq 字段；.trellis 10-09 bridge design §7。git grep 在已跟踪 *Test.java 中未找到 useTemplate/unbindEnvParam/subscribeTemplate 覆盖；未执行测试、网络调用或 SQL。

## F-357 [P1 确认审批内容错配] 飞书多条授权明细复用可变控件，审批表单全部显示最后一条而执行授予原始全部权限

- 根因：FeishuApiUtils.getAuthFormParams 对每个 ApplyAuth 新建 rowData，但循环使用同一个 widget.getChildren() 中的 FeishuWidget；child.setValue 后直接 rowData.add(child)，没有为每行创建独立控件。所有行持有同一批 child 引用，最后统一 JsonUtils.toJson(widgets) 时，这批对象已经被最后一个 ApplyAuth 覆盖。资源、路径、时间和权限标签都会重复最后一行的值。FeishuWidget 是普通可变 POJO，列表新增不会复制元素。
- 正常可达：createAuthTicket 只按环境拆单，同环境的多条申请仍保留在一个 tfo；AuthApprovalHandler.getAuthForm 为每条创建独立 ApplyAuth，原始内容直到进入飞书表单转换前都是正确的。使用包含授权明细表控件的飞书模板，一单至少两条且值不同即可触发，无需并发、非法输入、网络失败或 SDK 特殊响应。单条申请不受此引用覆盖影响。
- 最小例：同环境申请 A 的较大权限及 B 的较小权限，顺序 A/B；最终发送给飞书的明细是 B/B，而不是 A/B。FeishuApprovalProviderSpi 把该 JSON 直接交给 createInstance，因此错误进入远端审批内容，不限于本地预览。
- 执行错配：本地 DmAuthApprovalDO.applyAuthInfo 保存原始 fo，不使用飞书控件列表；审批通过后 AuthApprovalHandler 把状态置 WAIT_EXEC，executeTicket 读取原始 fo 并调用 appendUserAuth，后者逐条转换并插入全部申请。因此审批人如果依据飞书表单作决定，可能未看到 A 的真实资源/权限/期限，却批准了包含 A 的原始范围。不是声称系统无需审批便授权，也不声称已发生恶意利用；本地详情仍可能展示正确原单，但不消除远端审批依据错误。
- 建议：每条授权明细基于模板结构构造独立值对象，避免共享可变子控件；提交前验证发送的行数和逐行资源身份、路径、权限、期限与冻结申请一致。不能只复制 rowData 列表或在表单生成后修改原始授权数据来让二者碰巧相同。
- 回归验收：两行/三行使用不同资源、路径、权限和期限，序列化后逐行与原申请比对；交换顺序不得改变其他行，模板 children 不应带上最后一行的业务值，单条对照正常。再串联同环境多条提单→远端表单载荷→审批通过→授权落库，核对审批可见范围与执行范围一致；跨环境分单也需保持各自独立。MySQL/PG 数据源授权均覆盖，无需真实外部审批即可先验证载荷。
- 依据与缺口：FeishuApiUtils.java:102-156（核心 :115-148）；FeishuWidget.java:29-58；FeishuApprovalProviderSpi.java:139-149；FeishuApi.java:135-145；ApprovalControlServiceImpl.java:868-931；AuthApprovalHandler.java:82-99,155-178,199-232,241-244；DmAuthServiceForManageImpl.java:244-251；.trellis 10-09 bridge design §7。已跟踪 *Test.java 未检索到 FeishuApiUtils/getAuthFormParams 覆盖。仅静态读取及对象引用推演，未执行测试、授权、SQL 或外部调用。

## F-358 [P2 条件性审批记录丢失] 企业微信多审批人节点只保存首个子节点，并以节点整体结果代替个人结果

- 执行链：WechatApprovalProviderSpi.getLastInfo 遍历 ProcessNodeDetail，仅接受整体状态 ACCEPTED/REJECTED，然后只取 getSubNodeList().get(0)，读取其 userid/speech/sptime 生成一条 ApprovalActivity；个人 spYj 未读取，剩余 subNode 被丢弃。ApprovalProviderServiceImpl 将该列表写入活动 context，RdpConvertUtils 逐条生成显示姓名、结果、意见和时间的详情 VO，后续不会补齐丢掉的人员。
- 依赖契约证据：本地实际 wecom-objects:1.2.9 jar 的 ProcessNodeDetail 含 apvRel 与 List<ProcessSubNode>；ApvRel 支持 ALL/OR/SEQ；每个 ProcessSubNode 有独立 userid、speech、spYj、sptime。不是仅凭 List 类型推测多审批人，也没有假设第一条恒为实际决策者。
- 最小场景：同节点会签 A/B，两人均同意且各有意见和完成时间，节点整体 ACCEPTED。平台只记录 A，B 的审批事实在本地详情缺失；周期重新查询仍只保存第一条，无法修复。不同子节点意见不一致时，以整体节点结果赋给首人还可能错误归属决策；此扩展需要实际排序/节点状态组合，不作为会签漏人的必要前提，也不假定 sptime 必为空。
- 范围与影响：需要企微模板存在多个子审批人；单人节点不触发人员丢失。父审批状态另由 instanceDetail.spStatus 映射，本项不证明审批通过/拒绝结果本身错误，也不宣称 SQL 被重复执行或越权。确认的是平台审批活动记录不完整、可能错误归属，影响审计追溯。MySQL/PG 公共审批均适用，存量企微通道在 .trellis 10-09 bridge design §7 保留。
- 建议：按真实子节点逐项转换个人状态、意见和时间，区分节点聚合结论与个人决策；没有独立动作的参与人不能伪造完成时间/结果。为节点和子任务建立稳定身份，不能所有任务共用 DEFAULT_TASK_ID；保留会签、或签、依次审批及转交语义。
- 回归验收：两人/三人会签全部完成；一人完成而节点仍审批中；或签由非首人决定；多人拒绝/转交/退回；列表顺序变化及重复同步。逐人记录与远端事实一致、不漏掉已完成意见、不把节点结论归给未决策人，父状态维持正确。先用离线 SDK DTO 桩核对投影，再以授权隔离环境验证真实多审批人返回契约。
- 依据与缺口：WechatApprovalProviderSpi.java:233-294（核心 :268-287）；ApprovalProviderServiceImpl.java:394-410；RdpConvertUtils.java:731-769；本地 SDK ProcessNodeDetail/ProcessSubNode/ApvRel/ProcessNodeStatus 的字段和枚举。已跟踪 *Test.java 未检索到 ProcessSubNode/getSubNodeList 覆盖；仅源码与现有 jar 元数据检查，未执行测试、SDK 或外部请求。

## F-359 [P2 确认消息编码缺陷] 企业微信机器人正文直接拼入 JSON，多行通知不能正确编码

- 根因：WechatMsgSendSpi.createRequest 的 TEMPLATE 将 {{CONTENT}} 放在 JSON 字符串引号内；仅剥除 <b> 标签后直接替换 msgContent.body，没有序列化或字符串转义。真实换行在 JSON 字符串内非法，双引号破坏边界，反斜杠可能形成非预期转义。RequestBody.create 只编码字符串，不会修复 JSON。
- 正常可达：GovReturnNotifyService 构建退回通知时主动拼接换行、标题、来源、原因和链接，经 ImSenderServiceImpl 原样交给 Provider。启用企微机器人且触发通知时，正常多行消息就会生成非法载荷；无需恶意输入。单行无特殊字符的对照不误报。
- 影响：请求不满足 JSON 契约，无法可靠送达预期消息；供应商具体响应码未实测。退回业务按现有降级继续，不应回滚。F-337 忽略失败结果进一步隐藏故障，但修复观测性不能替代本项编码修复；与 JSON 导出 F-46 是不同消费者。
- 建议：用结构化对象和项目 JSON 序列化器生成 msgtype/text/content，保留正文换行与字符；展示标签处理与传输编码分离，不通过删除引号或换行规避。
- 验收：离线对实际请求体做标准 JSON 解析，text.content 与原正文逐字符一致；覆盖换行、CRLF、引号、反斜杠、制表符、中文/emoji、占位符样式文本及单行对照。串联退回/告警的发送结果与失败隔离，外部集成只在授权隔离机器人验证。
- 依据：WechatMsgSendSpi.java:TEMPLATE/createRequest/sendMessage；GovReturnNotifyService.java:95-104,111-145；ImSenderServiceImpl.java:58-67,117-144；AlertPushService.java:251-278；.trellis/tasks/archive/2026-09/09-13-gov-ticket-return-revise/research/auth-frontend-notify.md Q14 的消息内容及失败隔离约束。已跟踪企微测试未检索到该请求构造覆盖；MySQL/PG 共用通知层。仅静态核对，未运行测试、发送消息或访问 webhook。

- 2026-10-21 配置测试的验证边界补充：DmImServiceImpl.testImByConfig 使用 DEVOPS_IM_TEST_MESSAGE，当前中文/英文均为不含换行/引号的单行固定文本，仅有被 Provider 剥除的 b 标签。因此“配置测试通过→真实多行退回通知失败”是可达组合，测试按钮不覆盖本项编码风险。该方法确实检查 res.isSuccess 并抛错，不能把 F-337 的返回结果忽略套用到配置测试入口。应增加实际多行载荷校验，而不是只验证 webhook 连通。依据：DmImServiceImpl.java:151-187；cgdm-console/src/main/resources/i18n/msg*.properties:DEVOPS_IM_TEST_MESSAGE。

## F-360 [P2 确认配置破坏] 机器人编辑页不回显密钥，却在普通保存时将空密钥覆盖到数据库

- 前后端链：DmConvertUtils.convertToDevopsImVO 不返回 secret，编辑页 fetchImDetail 固定 secret=''。handleImSave 不区分是否修改密钥，始终提交当前非空 webhookUrl 与 newSecret；DmImServiceImpl.updateImById 只检查 URL 非空就调用 mapper，SQL 无条件 SET secret=#{newSecret}。只改显示名也会保存空密钥。
- 可达场景：已配置签名密钥的钉钉/飞书机器人，打开编辑页修改名称、不重新输入密钥后保存。若没有启用的 CICD 引用，普通保存即成功；若存在引用，force=false 被拒后用户选择忽略并继续，force=true 仍提交同一空密钥。不是密钥读取保护本身有错，而是缺少“未修改/替换/清除”三态契约。
- 影响：数据库原密钥被清除。2026-10-21 补查公共请求转换：frontend/src/services/http/request.js 的 transformRequest 会把表单空字符串转为 null，实际页面保存写入 SQL NULL（历史建表 secret TEXT NULL，后续表改名不改此约束）。钉钉 blank 判断及飞书 secret!=null 判断随后都跳过加签；远端仍要求原密钥签名时消息会被拒绝。直接 API 传空字符串时飞书才是以空串加签，不能把它套作当前 UI 路径。无签名配置的机器人不受同一故障影响；入口有 DM_IM_MANAGE 且查询/更新按 owner 限定。
- 建议：保留不返回秘密的策略，明确密钥更新意图；未修改时不写该字段，显式替换/清除需独立语义与 UI 提示。不要以把旧密钥回显到浏览器作为必需修复。名称变更不应误触凭据替换。
- 验收：带密钥机器人仅改名、无修改保存、更新密钥、显式清除、改 URL 保留/替换密钥、force 前后两次提交、API 缺省字段/空字段；落库符合用户意图，签名使用正确密钥。读权限不泄露秘密，管理权限和租户边界保持。
- 依据：frontend/src/views/im/form.vue:fetchImDetail/handleImSave；DmConvertUtils.java:1891-1909；DmImController.java:update；DmImServiceImpl.java:updateImById；DmSysMessengerMapper.xml:89-100；DingTalkMsgSendSpi.java:sendMessage；FeishuMsgSendSpi.java:createRequest。未检索到对应前后端组合测试，未运行浏览器/测试或修改真实配置。

## F-361 [P2 确认测试对象错配] 编辑机器人时测试请求被替换为旧配置，页面错误地为待保存配置显示通过

- 链路：编辑页 handleImTest 提交当前表单（含修改后的 webhookUrl/secret）并带 imId；DmImController.test 只要 imId 非空，就用数据库读取的 imType/display/webhook/secret 全部覆盖请求，再调用 testImByConfig。页面按返回 success 设置“测试通过”，没有说明实际测的是旧配置。
- 最小场景：旧 webhook/密钥有效，在编辑页输入另一个无效 URL 或错误新密钥，点击测试；后端仍向旧机器人发送，成功后页面显示通过。反向旧配置失效、新配置已修复时，测试仍会失败。新增页 imId=null 确实测试表单新值，不能泛称测试接口永远忽略参数。
- 影响：管理员无法验证待保存的配置，可能依据错误测试结果提交不可用配置；测试消息也被发送到旧目的地。与 F-359 消息格式覆盖不足、F-360 空密钥保存独立，修复其中之一不能消除本项。
- 建议：明确分离“测试已保存配置”和“测试编辑草稿”的接口语义；编辑测试按经过租户检查的草稿构造候选配置，只有明确未修改的秘密允许从原配置补全，不得覆盖用户已填写的地址/密钥。结果与草稿版本绑定，后续修改使原测试结果失效。
- 验收：旧有效/新无效、旧无效/新有效、仅更换密钥、仅更换 URL、秘密保持/清除、快速修改期间迟到响应、新增页及列表已保存配置测试；桩断言实际目标与签名材料来自选定版本，未保存草稿不落库，跨租户 imId 拒绝。
- 依据：frontend/src/views/im/form.vue:handleImTest；frontend/src/services/http/api/devops.js:14；DmImController.java:test；DevopsImAddFO.java；DmImServiceImpl.java:testImByConfig。仅静态读取，未发送测试消息、打开浏览器或执行测试。

- 2026-10-21 测试结果版本补充：同页修改字段不重置 isCorrect，异步测试返回也无草稿版本比较。新增页即使没有 imId 旧配置覆盖，先测有效草稿 A、等待时改成 B，A 的迟到成功仍把 B 页面标为通过；成功后再修改也保留标记。是本项“测试结果必须绑定配置版本”的另一入口，修复后端覆盖不足以解决。测试按钮 loading 不会禁用表单输入，不能作为交错保护；无需发送多个并发测试。验收增加 A 测试中改 B 与 A 成功后改 B，B 未验证时不得沿用 A 结果。

## F-362 [P1 条件性凭据越权披露] IM 只读列表返回完整机器人 webhook，读取权限可获得外部发送凭据

- 执行链：DmImController.list 仅要求 DM_IM_READ，按当前 puid 查机器人后经 DmConvertUtils.convertToDevopsImVO 原样 setWebhookUrl(scmDO.getWebhook()) 返回；DevopsImVO 没有脱敏序列化，前端列表也直接展示 webhookUrl。secret 不回传并不意味着 webhook 安全，URL 查询参数或路径自身可包含发送能力凭据。
- 权限证据：SecRoleAuthLabel 分别定义 DM_IM_READ 与 DM_IM_MANAGE，后者 include 前者，反向不成立；add/update/delete/test 要求 MANAGE。具有 READ 而无 MANAGE 的同租户成员可以读取这些地址，即使平台拒绝其 test 请求，也无法阻止其在平台外使用已获得的 URL。不是匿名读取或跨租户问题，mapper 的 owner 过滤存在。
- 可用性边界：钉钉适配器从 webhook 的 access_token 提取机器人凭据，secret 为可选；企微适配器直接向完整 webhook 发请求。若远端没有额外签名、来源 IP 或其他阻断，获得 URL 可用于机器人消息发送，造成冒名通知/垃圾消息风险；远端强校验可能限制可用性。未读取生产机器人配置、不验活、不宣称所有 URL 均可直接使用，也不声称仅凭 webhook 能执行平台 SQL。
- 与既有项区分：F-20 是 CICD 触发 token/SCM webhook 密码暴露；本项是独立的 IM_READ 接口披露机器人出站凭据。F-360 是修改时清空秘密，修复本项不能通过回显 secret 解决编辑保持问题。
- 建议：普通列表返回不含凭据的地址摘要/配置状态，只在明确必要且有管理授权的路径处理完整配置；优先支持保留原 webhook 的编辑语义，使改名无需客户端回传秘密 URL。签名密钥继续不回显。仅在 UI 打码但 API 返回原值不满足修复。
- 验收：READ-only、MANAGE、无权限、不同租户角色分别检查原始响应；READ 中不得包含查询 token、key 或路径秘密，管理操作仍有权限校验。列表/搜索/改名/保留旧地址/显式替换/配置测试应正常；以合成 webhook 做断言，不发送真实消息。若确认现有地址已扩散，由所有者评估轮换，审查不擅自变更凭据。
- 依据：DmImController.java:87-103 及管理接口注解；DmConvertUtils.java:1891-1909；DevopsImVO.java；DmSysMessengerMapper.xml:queryMessengerByOwnerAndType；SecRoleAuthLabel.java:191-194；frontend/src/views/im/index.vue:imColumns；DingTalkMsgSendSpi.java:sendMessage；WechatMsgSendSpi.java:createRequest。未检索到相关 VO/列表权限组合测试；仅静态审查，未调用接口或外部服务。

### F-285 同类扩展：IM 路由与操作缺少 READ/MANAGE 区分（2026-10-21）

- frontend/src/router/system.js 的 /integrations/im、/create、/:imId/edit 无 requiredAuth；父 Home/System 也无该守卫条件。router/index.js 仅在 meta.requiredAuth 存在时拉取并检查权限，errorQueueModal 的另一 beforeEach 只清错误队列，不补授权。侧栏按 CAT_DM_IM 分类过滤不能替代直接路由检查。
- im/index.vue 的新增、编辑、测试、删除没有权限条件；form.vue 保存与测试也不检查当前角色。READ-only 用户能进入表单并触发 MANAGE API，后端 DmImController 仍正确拒绝。作为既有前端权限契约同类项补充，不把按钮可见算作后端越权，也不与 F-362 的响应泄露混为一个根因。
- 验收扩展：READ-only 仅查看，无权限直接访问列表/表单被稳定拒绝，MANAGE 正常操作；权限改变/请求拒绝后状态收敛。列表 require READ、编辑/新增 require MANAGE，按钮使用相同能力判断。证据：router/system.js:55-69；router/index.js:245-295；utils/buildSidebarMenu.js:91-94；utils/errorQueueModal.js:6-9；views/im/index.vue/form.vue；DmImController 的管理注解。未运行浏览器。

## F-363 [P2 条件性 SCM 配置竞态] 并发修改地址和令牌可保存未经联合验证的 URL/token 组合

- 执行链：DmScmServiceImpl.updateScmById 的事务内先普通 queryByOwnerAndId 读取 current，随后依据该快照调用 Provider 验证仓库/分支，再按 urlChanged/tokenChanged 分别 UPDATE。查询无行锁，更新 WHERE 只有 owner_uid/id，没有配置版本或旧值比较，提交前也不重验 current。
- 最小交错：初始 U1/T1，同租户两个合法管理请求 A/B 均读取该状态；A 改为 U2/T2 并在 U2 验证 T2，B 保持 U1、换为 T3 并在 U1 验证 T3。A 先提交地址和令牌；B 后续仅执行 token 更新（其快照判断 urlChanged=false），得到 U2/T3。没有一次请求验证 U2/T3，B 对旧 U1 分支的检查也不能证明新 U2 可用。选择无活动 flow 即可闭合，不依赖强制选项或网络故障；UI 带相同显示名时多一次更新只会串行化写入，无法刷新此前的决策快照。
- 影响：双方均可能返回成功，后续仓库查询/下载使用混合配置失败；若地址发生变化，原本只针对 U1 验证的 T3 还会被后续请求送往 U2。不是跨租户/匿名写入，也不要求 U2 为恶意服务器。实际凭据是否具有敏感额外权限未验证，不将此项扩大成已确认凭据窃取。
- 已有保护不够：单个请求有事务，URL 变化可禁用受影响 flow，token-only 会检查活动分支；这些不能保护两次验证与写入之间的配置版本。不能通过延长 HTTP 超时或仅对 UPDATE 加锁修复。一般数据库写锁会串行提交，但不会让 B 的旧 urlChanged 判定自动更新。
- 建议：把 URL、token、Provider 身份作为同一版本化配置，远端验证结果绑定读到的版本，提交时 CAS 检查；版本冲突明确重试/重新验证，不能悄悄把旧验证结果用于新组合。避免为了持锁把慢 HTTP 无界放入关键区，并检查绑定/启用 flow 与版本变更的协调。
- 验收：双事务控制 A/B 在读取、远端验证和落库之间交错，覆盖 URL+token 对 token-only、URL-only、同字段覆盖、失败回滚及活动 flow。最终保存的组合必须被实际验证，或其中一请求明确冲突；测试用两套离线 Provider/事务桩，不发送真实令牌。
- 依据：DmScmController.java:update；DmScmServiceImpl.java:141-194；DmGitOpsScmMapper.xml:52-62,73-109；DmScmServiceImplTest.java:shouldKeepBlankTokenAndDisableAffectedFlowsOnlyForForcedUrlChange。现有测试 mock mapper、单次调用服务，不覆盖真实事务交错。仅读代码，未运行测试或连接 GitLab。

## F-364 [P2 条件性跨节点调度阻塞] CICD 初始化事务跨下载持行锁，其他 Console 在扫描线程同步领取时等待该锁

- 实际事务：ChangeActionForInit.doAction 标注 REQUIRED，由 ChangeScheduleServiceImpl 从 applicationContext 获取 bean 后调用；开头 doCommonAction 通过 assignReadyChange UPDATE 变更行，随后发送 IM、目录查询、下载解压和写 SQL 快照均在同一事务内。该行锁直到整个动作返回才释放，watchdog 对 schedule_time/version 的更新也在此事务内，其他连接不能读取这些未提交续约。
- 最小多节点场景：Console A 已提交初次领取，进入初始化事务并锁住变更 C，GitLab 目录预检/下载持续超过扫描资格的 5 秒。Console B 的普通 SELECT 仍可读到旧已提交的 READY 和 schedule_time，C 满足扫描条件；B 本地 taskInQueueSet 不含 C，于单线程扫描任务中同步执行 assignReadyChange。该 UPDATE 等待 A 的行锁，不能因为 version 最终不匹配就提前宣称立即返回 0。
- 影响：B 当前 scanPendingJob 的后续变更及 queryReadyTransfers 不能继续，且同一单线程 scheduled executor 上的下轮扫描/孤立收据清理也推迟。A 提交后 B 可返回 0 继续；锁等待超时则抛到整轮 catch，中断本轮剩余扫描。不是永久死锁，不证明任务被双执行，也不称所有节点/所有调度器都停摆；单节点通过本地 inQueueSet 通常跳过本实例正在处理的 C。
- 边界：平台元库 MySQL 的更新行锁与一致性读即可产生，MySQL/PG 目标库均共用 CICD 层。GitLab 单次读超时 60 秒，而扫描资格 5 秒；合法大目录、多页预检或慢下载可进入窗口，无需恶意服务端。不同的 ChangeActionForInitSnapshot 未标同一事务，不能把本项锁行为直接套到它。
- 建议：领取/续约与外部 I/O 解耦为短事务，显式标记执行 owner/attempt，持久化阶段结果前重验所有权；扫描领取不能在已被执行体长时间持锁的行上阻塞，可使用符合部署元库版本的跳锁/非阻塞领取策略。不能简单移除事务而不补代次隔离，否则可能把当前锁保护变成双执行风险。
- 验收：两个真实元库连接/Console，A 成功锁行后用离线 provider 阻塞 10 秒以上，B 同轮存在其他可执行变更与转移；验证扫描不因 C 阻塞，只有唯一 owner 推进。覆盖下载恢复/失败/取消、A 崩溃、锁等待超时、同节点对照与续约可见性。只 mock 单次 mapper 返回值不能验证。
- 依据：ChangeScheduleServiceImpl.java:85-99,113-138,173-221；AbstractChangeAction.java:doCommonAction；ChangeActionForInit.java:78-115,158-177；DmChangeMapper.xml:104-120,166-177；GitlabPlugin.java:34；GitlabArchiveService.java:downloadToLocal。未检索到调度器/初始化动作对应真实并发测试；仅静态事务推演，未持锁、下载或运行服务。

## F-365 [P1 条件性基线破坏] CICD 快照初始化先删后逐条写且无事务，读取失败留下部分基线

- 可达入口：DmChangeFlowController.triggerSnapshot 及创建流程的 Snapshot 策略生成 INIT_SNAPSHOT/READY 变更；调度器通过 actionMap 调 ChangeActionForInitSnapshot.doAction。该类、父类、ChangeAction 接口及调度调用均无覆盖动作的事务注解；与普通 ChangeActionForInit 的 REQUIRED 不同。未发现为该 action 配置额外名称匹配事务代理。
- 最小失败：已有正确基线，重新初始化快照的固定提交包含 001.sql（有效 UTF-8）和 002.sql（非法 UTF-8 字节）。下载可正常完成，initSqlItem 先 deleteItemByFlowId 清空旧基线，再读文件并逐条插入；001 成功后 CicdSqlFileUtils.readUtf8 对 002 抛 IOException。无外层事务使已完成的删除/插入不能随异常回滚，表内只剩 001；若首文件即失败则基线为空。无需并发或异常数据库行为，非法编码本来就被实现明确拒绝。
- 恢复不足：调度 catch 只记录失败、增加 try_times，达到阈值后标 FAILED；不恢复旧基线。再次拉取同一不可变提交会在相同文件失败，不能用存在自动重试证明最终恢复。后续显式修复提交并重新快照可能重建，因此不称永久不可恢复。数据库中途写失败亦需同类验收，但不是本例必要条件。
- 下游影响：ChangeActionForInit.initDiffSql 按 flow 直接读取 dm_change_flow_item；diffAlgorithm 对缺失名称的文件把完整 SQL 当作新文件内容。下一次正常变更可能把已在旧基线中的脚本再次纳入待审差异。是否执行仍取决于后续审批/确认，本项不宣称快照失败立即执行或必然双写。快照记录创建时 lockStatus=true，queryUnlockedChange 只筛 lock_status=0，不能把该查询视为失败快照后的全局基线安全门禁。MySQL/PG 共用此基线层。
- 建议：先下载并完整校验全部候选文件，保持旧基线可用；再在短事务中原子替换基线并提交快照终态，或使用带版本的暂存快照及原子切换。落库失败保留旧版本，读差异绑定完整已发布版本；不能只给整个下载过程加长事务，避免复制 F-364 的持锁问题。
- 验收：已有两文件基线，新快照首个/中间/末个文件非法编码、插入失败、终态更新失败及进程退出；失败后旧基线逐行不变，成功后一次性切换全部候选。并发差异读取不得观察空/部分版本；固定错误提交重试不会持续破坏旧数据。单测读取函数抛错不足以证明数据库回滚，需真实事务或版本切换验证。
- 依据：ChangeActionForInitSnapshot.java:43-103；ChangeAction.java；AbstractChangeAction.java；ChangeScheduleServiceImpl.java:doChange；DmChangeFlowController.java:485-525；DmChangeFlowServiceImpl.java:666-689；DmChangeFlowItemMapper.xml:queryItemByFlowId/deleteItemByFlowId；CicdSqlFileUtils.java:readUtf8；ChangeActionForInit.java:212-294；DmChangeMapper.xml:255-268。已有 CicdSqlFileUtilsTest 覆盖非法 UTF-8/大小拒绝，但未检索到快照 action 失败原子性测试。未运行测试、数据库操作或外部请求。

## F-366 [P1 条件性快照串扰] 在途快照不阻止再次触发，不同变更共用 GitLab 临时 ZIP 可读到另一提交的内容

- 可达入口：flowTriggerSnapshot 仅通过 queryUnlockedChange 检查当前流程，SQL 只筛 lock_status=0；新 INIT_SNAPSHOT/READY 行却立刻 setLockStatus(true)。因此第一次请求提交、尚未完成时，第二次顺序请求也不受其阻止。每次直接 insert 新 change，不经过 trigger receipt 去重；dm_change 的 owner/flow/commit 索引为普通索引，receipt 唯一键在另一表，不能保护该直接插入路径。
- 并行证据：ChangeScheduleServiceImpl.taskInQueueSet 按 changeId 去重，线程池至少 3 个 worker；两个快照拥有不同 ID，各自通过 version 条件领取，可以在同一 Console 并行。不是多节点共享磁盘才有的问题，也不依赖 F-364 的长事务接管；快照 action 本身没有覆盖执行的事务。
- 文件身份冲突：ChangeActionForInitSnapshot 给两次下载的 tempPath 都是 getCicdTempSpace(...)/flowUid，不含 changeId/commit/attempt。GitlabArchiveService 固定写 tempPath/gitlab-repository.zip，FileOutputStream 会截断原文件，extractArchive 随后按路径重新打开，finally 删除整个 tempPath。checkoutPath 即使按 commit 区分，也不能隔离输入 ZIP。
- 最小内容错配：分支在两次触发间推进，快照 A 钉住提交 CA、B 钉住 CB。A 下载 CA 完成后在打开 ZIP 前暂停；B 将同一 ZIP 覆盖为合法 CB 归档并在解压前暂停。A 随后打开的是 CB，移除归档顶层目录时不校验其与 CA 的关系，将 CB 文件解压进 A 的 CA checkoutPath，并据此写基线。A 的记录仍标 CA；固定请求 sha 并不能证明落地文件仍来自那次响应。A finally 清理还会令 B 之后打开 ZIP 失败。交错不要求损坏或恶意 ZIP。
- 范围与影响：同流程同时存在至少两个下载，发生覆盖/清理交错；相同 commit 也可相互截断/删除导致失败，不一定错内容。已确认的是快照身份与内容可能错配及文件生命周期相互干扰，后续 SQL 是否被错误执行仍需审批/差异/执行链条件，不能宣称必然双执行。MySQL/PG 共用 CICD，具体 ZIP 路径已闭合 GitLab，其他 provider 不直接套用。
- 建议：每次 change/attempt 分配独立临时与 checkout 目录，清理仅处理本次拥有的文件；基线发布需流程级序列/版本校验。触发门禁应明确包含在途快照，不把 lock_status=true 当作快照已结束；检查与创建需同一并发协议。仅拒绝按钮双击或只改 ZIP 文件名不能替代完整生命周期隔离。
- 验收：连续两次触发同 commit、两 commit；在 A 下载完成/B 覆盖/A 打开、A 清理/B 打开、写基线时交错，核对记录 commit 与文件内容一致、互不删除、最终基线来自一个完整合法版本。单 Console 多线程及多 Console 分别验证；合成归档/离线 provider，勿连接生产 GitLab。与 F-365 文件校验失败后的原子替换组合回归。
- 依据：DmChangeFlowController.java:484-524；DmChangeMapper.xml:255-268；V202606120001__remove_project_to_change_flow.java:120-146；V202607210001__gitlab_cicd_source.java:collectScript；ChangeScheduleServiceImpl.java:83-87,173-200；ChangeActionForInitSnapshot.java:54-55,115-139；DmChangeFlowServiceImpl.java:1318-1335；GitlabArchiveService.java:94-109,234-250,removeArchiveRoot。未检索到重复快照/共享下载目录测试；仅静态交错推演，没有触发快照、写业务文件或运行测试。

## F-367 [P1 条件性待执行 SQL 错配] CICD 多处插入差异逆序拼接且不保留块边界，可重排或注释掉语句

- 根因：ChangeActionForInit.diffKeepLastAppend 取得 Patch.getDeltas 后 reverse，从末尾向前收集 INSERT，直到遇到其他 delta；每个块内用换行 join，但块与块之间直接 builder.append，没有恢复正序或插入分隔。实际 java-diff-utils:4.15 字节码确认 getDeltas 按 source.position 升序排序，reverse 后的顺序不是原文件语句顺序。
- 最小输入：旧文件含两个不同锚定行（例如 SELECT 10;、SELECT 20;），新文件在第一锚定行前新增 CREATE TABLE t(id INT);，在两锚定行之间新增 INSERT INTO t VALUES (1); -- seed。两段均为 INSERT delta，原文件新增顺序是 CREATE→INSERT；当前拼接为 INSERT ... -- seedCREATE TABLE ...，后一个 CREATE 被前一行注释吞掉。即使没有注释，仍是 INSERT→CREATE，破坏依赖顺序。无需网络/并发或原文件语法错误，整个新文件原本可以是合法 SQL。
- 语义边界：方法名/注释表明可能希望只支持末尾追加，但当前没有验证旧内容必须是新内容前缀，也没有拒绝中间插入；而是接受多处 INSERT 并生成错误 SQL。若产品只允许 EOF 追加，应显式拒绝这种输入，不能静默重排。单一末尾 INSERT 块不触发本项；修改/删除忽略是否符合预期另需契约确认，不纳入本项结论。
- 下游闭合：diffAlgorithm 为该字符串加源文件注释，initDiffSql 存为 ChangeItemType.REVIEW；ChangeSqlServiceImpl.prepareSqlFile 读取 REVIEW 生成 SQL 文件，ChangeActionForApproval.consumeSqlFile 将该文件交给审批创建。不是单纯 diff 展示错误。后续审批/预检可能拒绝依赖失败，但不能可靠识别合法行注释吞掉语句的语义丢失；不宣称已在生产执行或每次都导致 SQL 错误。
- 建议：首先明确追加契约；只支持尾追加时验证基线前缀且拒绝修改/中间插入，否则按目标文件位置保留原序收集支持的差异。输出块必须有安全行边界，避免注释/标识符拼接；拒绝不支持输入应在生成可审批 SQL 前发生。不要用简单 reverse 修补掩盖追加协议未定义。
- 验收：单末尾追加、两处/三处插入、插入块以行注释结束、空白/CRLF、CREATE→INSERT 依赖、修改与删除混合；断言结果顺序及语句数量，或明确拒绝。检查实际 REVIEW、缓存 SQL 文件与审批提交内容，而非只测差异块数量；MySQL/PG 共用该提取逻辑。现有已跟踪测试未检索到 diffKeepLastAppend/diffAlgorithm 覆盖。
- 依据：ChangeActionForInit.java:212-248,270-324；ChangeSqlServiceImpl.java:consumeSqlFile/prepareSqlFile；ChangeActionForApproval.java:doAction；cgdm-console/build.gradle 的 java-diff-utils:4.15；本地 jar Patch.getDeltas/lambda$getDeltas$0。仅源码与字节码静态分析，未执行 diff 算法、测试、SQL 或外部调用。

## F-368 [P1 条件性建单不一致] CICD 审批创建事务被自调用绕过，半成品工单与关联失败后的重复建单无法原子收敛

- 事务事实：ChangeActionForApproval.doAction 没有事务，调用 changeSqlService.consumeSqlFile 的 lambda 内是 this.createApproval；createApproval 虽标 REQUIRED，仍是本实例自调用。ChangeSqlServiceImpl.consumeSqlFile 不开启事务，DmDalConfig 使用默认代理式 EnableTransactionManagement，未见 AspectJ 织入/同路径其他事务入口。因此注解不会把该创建序列包为同一个事务。
- 半成品场景：createApproval 先 insert PRE_INIT_WAIT 工单，再调用 localFileService.addAsLocked，最后 createProcess。addAsLocked 自身有事务但仅覆盖附件；若缓存文件在校验/打开时失败，或附件写入异常，先前工单已提交不会回滚，动作 catch 仅把 CICD change 标 FAILED。工单仍缺附件/阶段；preparePreInit 对有 PRE_INIT feature 而无 EXPLAIN 阶段会抛错，不能自行补全。createProcess 自身事务同样不能回滚外层已经提交的工单。
- 重复建单场景：工单、附件、阶段都成功后，doAction 在创建 try/catch 之外删除旧 TICKET item、插入新关联，再更新 change=WAIT。若关联插入或 WAIT 更新抛出瞬态数据库异常，异常进入调度 catch 增加重试计数，change 可仍处 APPROVAL/READY；下轮调用不按 changeId 查询并复用已建工单，而生成新 bizId 再建一份。选择第一次失败、未达重试阈值即可。旧工单有完整附件/阶段且没有被取消，可能继续独立审批；本项不宣称没有后续审批便执行 SQL。
- 已有反向保护边界：ChangeApprovalHandler.updateChange 会核对当前 TICKET item 中 ticketId，避免旧工单随意回写最新 change，这是真实保护；但它不会删除/取消旧工单，也不保证同一 change 只有一份可审批工单。关联被覆盖后旧工单仍可能存在，不能以这条核验代替建单幂等。
- 建议：通过实际代理调用的事务服务原子提交工单、附件、阶段、change 关联与 WAIT 状态，或用明确的创建状态/唯一业务键保证重试返回同一已建结果；文件准备在外、数据库登记在短事务内。通知等外部副作用应独立，事务提交不确定时先按业务键对账。只把 createApproval 改成外部调用而不把 TICKET/WAIT 纳入一致性协议，仍留后置失败重复建单窗口。
- 验收：工单插入后附件失败、附件成功后阶段失败、关联 delete/insert 失败、WAIT 写失败、提交后调用方丢结果、重复/并发调度；原子失败不得留下可见半工单，同一 change 合法重试不新增第二份可执行审批。核对旧工单回调及人工取消、MySQL/PG CICD 目标、附件内容与关联一致。使用 Spring 代理和真实元库事务验证，自调用方法的纯 Mockito 测试不足。
- 依据：ChangeActionForApproval.java:78-131,145-207；ChangeSqlServiceImpl.java:consumeSqlFile；LocalFileServiceImpl.java:226-268；ApprovalFlowServiceImpl.java:createProcess；ApprovalTaskProcessor.java:preparePreInit；ChangeScheduleServiceImpl.java:203-224；ChangeApprovalHandler.java:336-356；DmDalConfig.java:61。现有 RecoveryTypeInferTest 仅提及该建单恢复类型，未检索到实际 action 失败原子性/幂等测试。仅静态事务与错误路径分析，未创建工单、运行测试或 SQL。

### F-368 补充：5 秒领取窗口后的旧执行体可覆盖新工单关联（2026-10-22）

- 无需数据库异常的交错：Console A 完成 submitTask 与 doCommonAction 两次版本领取，读取 version=v 后、创建工单前停顿；APPROVAL action 没有持续续约或覆盖执行的事务，元库行仍 READY。超过扫描资格 5 秒且 B 下一轮扫描到来，另一 Console B 可按已提交 v 再次领取并进入动作。每个节点的 taskInQueueSet 只保护本进程。
- B 先完整创建工单 TB、写 TICKET item→TB、把 change 写 WAIT；A 恢复后没有重验当前状态/owner/版本，仍创建 TA，再按 owner/changeId/itemType 无条件 delete TICKET 并 insert→TA。A 最后的 updateStatusTo 使用旧 v，返回 0，但返回值被忽略。change 可保持 B 的 WAIT 状态，关联却被迟到 A 改为 TA；TB 没有被撤销。不是 UPDATE CAS 本身失效，而是 CAS 前已提交副作用且失败未收敛。
- 对反向保护的限定：updateChange 的 ticketId 核验只信当前关联，迟到 A 改写关联后，原先正确的 TB 回调反而被跳过，TA 成为可回写者。这不等于旧回调可以无条件越过核验，而是被核验的关联本身缺少执行代次保护。后续 SQL 执行仍需要各工单审批条件，不直接判定双执行。
- 与 F-364 不同：INIT 的长事务行锁可挡领取；APPROVAL 无覆盖事务，不能沿用该保护。本补充只需跨 Console 暂停/慢 I/O 超过领取窗口，不依赖异常服务器、进程重启或共享文件竞态。
- 修复/验收补充：对工单创建及 TICKET 关联一起实施唯一业务身份/owner fencing，CAS 返回 0 必须阻止或补偿此前结果。双 Console 屏障控制 A 在建单前暂停、B 到 WAIT、A 再恢复，断言 TB 关联不被覆盖、没有第二个可审批工单；覆盖 A 在附件/阶段/关联前后暂停。依据：ChangeScheduleServiceImpl.java:113-139,173-193；AbstractChangeAction.java:doCommonAction；ChangeActionForApproval.java:78-131；DmChangeMapper.xml:104-120,166-204；DmChangeItemMapper.xml:124-134；ChangeApprovalHandler.java:336-356。仅静态推演，未运行并发测试。

## F-369 [P1 条件性终态回退] CICD 旧任务异常使用当前版本补写失败，可把接管后成功的快照改成 FAILED

- 根因：ChangeScheduleServiceImpl.doChange 的 catch 不保留失败执行体的 owner/version，而重新 queryChangeById，使用当前版本 increTryTimes，再在旧 change.tryTimes 达阈值时以当前版本+1 写 FAILED。两个 mapper 仅校验 id/version，不限制 READY、步骤或终态；失败次数更新结果也未检查。重新读取版本让旧异常取得新代次的写入资格。
- 最小交错：INIT_SNAPSHOT 某次领取时 tryTimes 已达配置阈值（现实现先增加再按领取前次数比较，因此该次仍可开始），A 在无外层事务的下载阶段停顿超过 5 秒资格窗口；B 重新领取同一 change，完成下载/基线写入并提交 FINISH、lock_status=1。A 恢复后下一次 watchdog 的旧版本 UPDATE 返回 0，GitLab 下载器按约定抛 download interrupted。A 的 catch 却读取 B 的最新版本，增加 try_times 并将已 FINISH 改 FAILED。两节点使用各自本地临时目录即可，不依赖 F-366 共享文件冲突。
- 未达阈值时也会污染 B 的失败计数、remark 和 schedule_time，但不必然改状态；本项终态回退明确要求旧领取次数满足阈值。普通 INIT 的长事务行锁另见 F-364，不能把本例无事务接管前提套到所有 action。新任务成功并不撤销 A 的迟到异常，代码中没有终态再检查。
- 影响：已成功提交的快照/基线与 change=FAILED 不一致，故障归因和人工恢复依据错误；不证明已写基线被该 catch 回滚，更不代表 SQL 自动再次执行。若 B 仍运行，失败计数更新还可能使 B 的后续旧版本写失败，需纳入回归。MySQL/PG CICD 共用此调度层。
- 建议：失败上报必须绑定实际 attempt/领取版本，失去所有权后只记诊断，不更新新代次业务行；终态迁移采用状态与 owner 联合 CAS，计数与阈值判断在同一受控更新中完成。不能通过读取最新 version 重试旧失败写，也不能只在异常文本中区分 watchdog 错误。
- 验收：A 暂停、B 分别处 READY/WAIT/FINISH/FAILED、A 迟到失败，覆盖旧次数低于/等于阈值、失败计数 CAS=0、B 正常完成、同节点无接管对照。旧异常不得修改新状态/计数/关联；真实两连接与离线下载屏障验证，不能仅 mock 当前版本并期待更新成功。
- 依据：ChangeScheduleServiceImpl.java:113-139,173-235；ChangeActionForInitSnapshot.java:doAction/initSqlItem/watchdog；GitlabArchiveService.java:copyArchiveResponse；DmChangeMapper.xml:104-120,166-204,lockChangeById；RootUserConfig.java:233-234。未检索到调度失败代次/终态组合测试；仅静态交错分析，未运行服务、测试、SQL 或外部请求。







## F-370 [已合并 F-44；2026-10-23 复核] 查询结果导出通知早于建档

- 执行链：QueryEditorController.exportResult:293,309 调用 DsQueryEditorServiceImpl.resultSetFileSaveAs:259。实现先同步调用 RemoteFileService.submitFileConvert:273 进入 ResultSetRServiceProvider.convertFile:97，该方法把任务排入本地线程池（init:83-88，2-20 线程、队列 200）后立即返回 URI，任务线程随后经 notifyRService 反向推送。console 收到 submitFileConvert 返回之后才插入 Pending 状态行（DsQueryEditorServiceImpl:276-286）。通知与插入之间没有任何 happens-before：NotifyRServiceProvider.notifyConvertFinish:60-62、notifyConvertFailed:45-47 直接 updateStatusByUniqueId（DmExecFileMapper.xml:48-58），行不存在时静默更新 0 行且不重试。
- 最小场景：小结果集转换可在毫秒级完成，finish 通知先于 console 线程收到 RPC 返回并完成 insert 到达；失败通知同理。推送事件同样可能早于前端拿到 trackId，界面是否丢弃需继续核对前端；若随后 insert 成功，状态会停留 Pending。
- 影响与边界：行停留 Pending 且物理文件存在时，清理任务的 fileSize<0 删除分支不成立（RemoteFileServiceImpl:153-159），容量驱逐候选只收 Ready/Failed（:194-200），该导出文件持续占用 worker 容量；这补充了既有 F-08 的资源后果。前端是否可凭 trackId 直接下载该文件需另查，不能声称用户必然拿不到文件。
- 与既有项关系：本项与 F-44 是同一竞态，保留原文仅供追溯，不计作新增独立缺陷；清理影响归入 F-08。
- 建议：先插入 Pending 行再 submitFileConvert，提交失败时将行置 Failed；通知侧对未知 exportId 做有限重试或补偿，不用睡眠掩盖竞态。
- 回归验收：用屏障或替身让 finish/fail 通知先于插入到达，断言行最终 Ready/Failed 且导出文件进入清理候选；反复小结果导出不产生永久 Pending 孤儿；容量水位场景下孤儿不挤压正常缓存回收。
- 依据：QueryEditorController.java:292-316；DsQueryEditorServiceImpl.java:259-295；ResultSetRServiceProvider.java:83-120,123-146；NotifyRServiceProvider.java:44-77；DmExecFileMapper.xml:48-58；RemoteFileServiceImpl.java:146-200。仅静态分析，未实际运行导出验证时序。

## F-371 [已合并 F-44；2026-10-23 复核] 导出转换线程池拒绝返回 null

- 执行链：ResultSetRServiceProvider.convertFile:114-119 捕获 RejectedExecutionException 后先发 notifyConvertFailed 再返回 null。DsQueryEditorServiceImpl.resultSetFileSaveAs:271-286 不判空，尝试以 fileUri=null、status=Pending 插入导出行。但 dm_exec_file.file_uri 是 NOT NULL，正常元库会在此抛持久化异常；控制器的 createFileUri(null) 不会到达。上一版关于“成功落库并报 COMM_BAD_ARG_ERROR”的结论错误，现撤回。
- 通知次序：拒绝分支的 notifyConvertFailed 在函数返回 null 之前发出，行尚未插入时状态更新为 0 行；其后 NULL-uri insert 受 NOT NULL 拒绝。不能声称产生永久 NULL-uri 垃圾行。
- 触发条件与影响：需单 worker 转换池打满（20 运行+200 排队）；应用把明确的“线程池拒绝”作为无效 URI 插库，向调用方返回元库约束异常，未给出可重试的系统繁忙提示。不会因此产生 NULL-uri 垃圾行。
- 与既有项关系：F-44 已明确记录拒绝返回 null，故此处只纠正错误影响描述，不计新增独立缺陷。
- 建议：提交拒绝作为明确的失败状态处理，返回可重试的系统繁忙提示；如采用先插行再派发，要给该行补写 Failed 并纳入现有清理策略。
- 回归验收：打满池触发拒绝，断言接口返回稍后重试文案，DB 不遗留 Pending 任务；若先建档，文件 URI 必须合法且 Failed 任务可回收。
- 依据：ResultSetRServiceProvider.java:97-120；DsQueryEditorServiceImpl.java:259-295；DmExecFileMapper.java:27；V202605070041__export.java:34；V202605270002__dm_domain_table_rename.java:63。仅静态分析，未实际触发池拒绝。

## F-372 [P2 确认模拟更新/删除目标不匹配] 生成器未使用现有行加载器，默认随机 WHERE 值使操作大多零行生效

- 执行链：FakerTools.init 给 FakerEngineConfig 安装 PrecociousDataLoaderFactory，默认 RandomMode.RandomQuery；DefaultDataLoaderFactory.loadForRandomQuery 原本能查询目标表已有行。但 UpdateAction.buildAction 与 DeleteAction.buildAction 只对 WHERE 列调用 FakerColumn.generatorData，生成随机值，既未调用 dataLoader.loadSomeData，也未使用 FakerColumn.readData。AbstractAction.retryLoad 无调用点。预览同样 FakerTable.buildPreview 随机生成 oldValue，不取真实现有行。
- 最小场景：MySQL/PG 目标表已有一条主键 id=1 的记录，增量模式 UPDATE/DELETE 比例非零、WHERE 策略默认 KeyCol；主键种子生成一个未存在的 id。SQL 正常执行但受影响行数为 0。若生成碰巧与现有键相同仍可命中，本项不宣称每条 DML 必然零行。
- 用户可见后果：WriteWorker.doEvent 用 executeBatch().length 作为 events，而 JDBC 批量结果数组会为“成功执行但影响 0 行”的语句保留元素；FakerMonitor.recordMonitor 将 events 计入 succeedCounter 和 affectRowsCounter，因此日志中的成功 UPDATE/DELETE 条数可增加，实际目标表未变化。对少量已存在记录、宽随机主键空间尤其明显。INSERT 路径不受此特定问题影响。
- 与既有项区分：F-59 是异常批次/事务部分提交，F-60~63 是恢复/额度/队列/模板问题，F-286 是输入配置约束；本项是正常增量执行时 WHERE 来源与成功计数错误。
- 建议：增量 UPDATE/DELETE 按实际表行键提取并绑定，明确随机抽样与防止更新到错误行的事务边界；若产品允许随机 WHERE 作为压测，应将统计区分“执行成功”和“实际影响行数”，避免宣称更新/删除了数据。
- 回归验收：MySQL/PG 先插入固定键集，再执行增量 UPDATE/DELETE，断言所选键来自现存集合、受影响行数与表数据变化一致；随机种子完全不命中时，成功执行条数与实际更新/删除行数分开显示。覆盖 KeyCol/RandomKeyCol/FullCol/RandomCol、空表、复合键与并发删除。
- 依据：FakerTools.java:74-91；FakerEngineConfig.java:91；DefaultDataLoaderFactory.java:37-73,75-92；UpdateAction.java:124-172；DeleteAction.java:124-164；AbstractAction.java:51-68；TypeProcessor.java:69-77；WriteWorker.java:196-244；FakerMonitor.java:152-168。仅静态执行链分析，未连接数据库或运行测试。

## F-373 [P2 确认凭据轮换失效] 腾讯云 SecretKey 更新后慢 SQL 继续复用旧 SDK client

- 执行链：SlowSqlServiceImpl.listTopSqls/sqlAdvice 每次都从系统配置读取并解密当前 SecretId/SecretKey，再调用 DbbrainClientProvider.getClient。Provider 的缓存键仅为 `region + "|" + secretId`，`computeIfAbsent` 首次用旧 SecretKey 构造 DbbrainClient；后续仅更新 SecretKey、保持 SecretId 与地域不变时，仍返回旧 client。`clearCache` 是 protected 且生产代码无调用点，配置保存链路也无失效通知。
- 最小场景：首次用凭据 (ID=A, Key=K1) 成功查询，管理员把同一 SecretId 的 SecretKey 更新为 K2 并撤销 K1，下一次请求读到 K2 却命中缓存 `(region,A)`，实际仍用 K1 签名，直到进程重启或 SecretId/地域变化。多 Console 部署时各实例旧 client 分别滞留。若 K1 尚有效，查询仍能成功但无法证明已经完成凭据轮换。
- 影响与边界：慢 SQL 列表和优化建议在常见的同 ID 换 Key 场景下持续云鉴权失败，系统配置已显示新值也无法恢复；不涉及 SecretKey 写入响应或日志。若新凭据改了 SecretId，本缺陷不触发。
- 与既有项区分：F-02 是调用者的数据源/租户授权缺失，F-04 是 offset 输入校验；本项是系统级云凭据的客户端缓存生命周期。
- 建议：缓存标识包含 SecretKey 的不可逆指纹，或配置更新时跨 Console 主动淘汰对应 client；同时限制旧 client 缓存留存，避免每轮轮换无限增长。不要把 SecretKey 明文直接拼进 map key。
- 回归验收：同 region/SecretId 下先用 K1 再改 K2，断言第二次 SDK 调用使用 K2；覆盖旧 Key 撤销、两个 Console 节点、SecretId 和地域变化及并发请求；不在日志输出 Key。现有 SlowSqlServiceTest 把 Provider 整体 mock，无法覆盖缓存行为。
- 依据：SlowSqlServiceImpl.java:143-146,190-193,249-262；DbbrainClientProvider.java:22-40；SystemDalImpl.java:123-128；RootUserConfig.java:447-450。仅静态分析，未更新真实凭据或调用云接口。

## F-374 [P2 确认列表契约缺陷] 缺少腾讯云地域的数据源仍出现在慢 SQL 实例选择器

- 执行链：SlowSqlServiceImpl.listInstances 分别读 instance ID 与 region 配置，但只在 `dsIdToInstanceId` 非空时继续，遍历实例 ID 行时不要求 `dsIdToRegion` 对应键存在；仍把 `region=null` 的 VO 返回给前端。listTopSqls/sqlAdvice 的 resolveCloudMapping 则要求实例 ID 和地域均非空，缺地域时抛 SLOW_SQL_DS_NO_CLOUD_MAPPING。
- 最小场景：某数据源只保存了腾讯云实例 ID、未填地域（两字段为非必填配置）；实例下拉显示它，用户选中并查询后固定报“无云映射”，无法完成该条目允许的操作。PRD R3 明确“未填云实例 ID/Region 的数据源在慢 SQL 页面实例下拉中不出现”。
- 影响与边界：这是当前租户内的不可用条目与错误引导，不是 F-02 的跨租户读取；实例 ID 和地域都有效时不触发。现有 `listInstances_returnsOnlyConfiguredDs` 仅覆盖两字段都存在，没有缺地域用例。
- 建议：构造下拉列表时按 dsId 取两字段交集，并校验非空；保留查询入口的双字段校验作为服务端兜底。
- 回归验收：仅实例 ID、仅地域、两者为空、两者齐全四组数据源；列表只包含最后一组，直接请求不完整映射仍返回明确业务错误。多账号隔离另由 F-02 验收。
- 依据：SlowSqlServiceImpl.java:75-121,222-246；SlowSqlServiceTest.java:303-330；.trellis/tasks/archive/2026-09/09-16-tencent-slow-sql/prd.md:R3。仅静态检查，未运行页面或云调用。

## F-375 [P2 确认分页丢失与重复] 告警事件按时间倒序、同秒 ID 升序排序，却只以 ID 小于游标翻页

- 执行链：RdpAlertEventController.listAlertEvents 将 startId/pageSize 原样传给 RdpAlertEventLogServiceImpl；DmMonAlertEventLogMapper.queryPageAlertEventLogs 以 `gmt_create DESC, id`（同秒 ID 升序）排序，下一页却固定追加 `id < #{startId}`。表中 gmt_create 为无小数精度的 DATETIME，默认 CURRENT_TIMESTAMP；同秒多条告警十分容易出现同时间戳。
- 最小场景：同秒插入 id=10/11/12，pageSize=2；首屏按排序返回 10、11，前端按最后一项传 startId=11，下一页条件 `id<11` 又返回 10、漏掉 12。跨秒或非严格单调写入时间也会使 ID 与时间排序不一致，单一 ID 游标无法覆盖复合排序。
- 影响与边界：授权范围即使修复 F-01，合法用户仍可能在告警页看见重复记录、漏掉较新的事件。前端是否实际接线该端点需另核对；服务端分页 API 的错误独立存在。若所有查询恰好只有一条事件，或调用方不翻页，则不触发。
- 与既有项区分：F-01 是 uid=null 导致跨用户读取；本项是排序/游标契约不一致，不因加租户过滤自动修复。
- 建议：统一用 `(gmt_create, id)` 复合游标，排序为时间倒序、ID 倒序，下一页条件为 `gmt_create < lastTime OR (gmt_create = lastTime AND id < lastId)`；或若业务要严格 ID 分页，则 ORDER BY id DESC 并固定同一过滤快照语义。
- 回归验收：同秒 3 条、跨秒乱序时间、并发新插入、pageSize=1/2/10，完整翻页无重复无遗漏；同时验证 F-01 的租户/用户范围，不能仅按全表数据测排序。
- 依据：RdpAlertEventController.java:56-65；RdpAlertEventLogServiceImpl.java:36-52；DmMonAlertEventLogMapper.xml:29-69；V202605070001__init_sql.java:279-292；ListAlertEventsFO.java:29-46。仅静态 SQL 时序分析，未执行数据库查询。

## F-376 [P2 条件性连接泄漏] MySQL/PG 建连后初始化失败没有关闭 JDBC 连接

- 执行链：`MySqlDsFactory.create` 在 `Driver.connect` 成功后调用 `setAutoCommit`、可选的 `set global max_allowed_packet`，再将连接装入 `DsObject`；`PostgresqlDsFactory.create` 同样先建连，再执行可选会话设置及 `setAutoCommit`。两者的 `catch (Exception)` 仅记录并重抛，没有关闭局部变量中的连接。此时 `AbstractDsResourceManager` 尚未收到 `DsObject`，`RdbSessionFactory.createSession` 的 `newSession` 失败关闭保护也尚未生效。
- 触发条件与影响：连接建立成功，但其后 `setAutoCommit` 或可选设置抛异常；例如 MySQL 账号缺少 `SET GLOBAL` 权限、目标 PG 拒绝会话参数，或连接在初始化时断开。每次重试都可能留下一条未由本层归还的物理连接，直到驱动/服务器超时；不能把驱动自身在异常时是否自动关闭当作已验证事实。PG 对部分 `SQLException` 会记录后继续，故主要泄漏条件是未被内部吞掉的异常。
- 建议：建连后立即进入明确的所有权范围；在返回 `DsObject` 前的任一失败分支关闭原始连接，并保留原异常。避免靠调用层关闭一个从未返回的对象。
- 回归验收：MySQL/PG 分别在 `setAutoCommit` 抛错、可选设置失败、正常建连三组条件下，记录 JDBC `close` 次数与服务端连接数；失败时恰好释放一次，成功时交由 `DsObject` 生命周期释放。MySQL `max_allowed_packet` 权限不足为可操作故障注入，但是否支持参数绑定还需实际驱动验证。
- 依据：`MySqlDsFactory.java:88-119`；`PostgresqlDsFactory.java:101-146`；`RdbSessionFactory.java:59-69`；`DsObject.java:38-43,79-107`。仅静态审查，未连接数据库或执行故障注入。

## F-377 [P2 条件性取消状态缺陷] MySQL 取消在执行线程结束前清除 executing 状态且吞掉中止失败

- 执行链：`MySession.killCurrentQuery` 在取消线程中调用 `abortInternal`，随后 `finally` 无条件 `markExecutingFinish()` 并关闭 `DsObject`；而 `AbstractDsSession.executeQuery` 的真实执行与结果接收仍在另一线程，只有完成/失败收敛时才应清除 `executing`。`SessionAgent.cancel` 等待 200 ms 后通过该路径取消。若驱动中止连接返回时结果线程仍在异常处理或结果接收，底层 `isExecuting()` 已是 false；执行线程最后的 `triggerCompleted` / `triggerFailed` 发现标志为 false，只记录“无 SQL 执行”的警告并跳过正常状态清除。取消调用者还可能在旧线程结束前观察到底层会话空闲。
- 边界：MySQL 工厂直接由 Connector/J `Driver.connect` 建连，正常实现类型与 `ConnectionImpl` 强转相符；本项不把强转本身列为必现异常。`abortInternal` 抛 `SQLException` 时只记不带堆栈的日志仍会执行同样的提前清状态/关闭，取消是否真实到达数据库无法由该方法的正常返回确认。`SessionAgent` 自身还有 `statusMap.isExecuting` 守卫，不能仅凭底层标志提前清除就断言普通 API 一定能并发插入新查询；直接会话使用者及状态更新时间差需专项验证。部分结果被标成功且取消提示丢失的竞态已由 F-35 覆盖，不重复计算。
- 建议：取消线程只发出取消请求并保留执行占用；由实际执行线程在可靠终态收敛后清除 executing。连接需要关闭时先禁止新任务进入，并使取消失败显式可见。会话关闭和新任务入队应共用明确状态机。
- 回归验收：用可控 JDBC 屏障让 `abortInternal` 返回而执行线程仍未退出；断言底层会话及 `SessionAgent.statusMap` 不提前对外宣告可用，旧执行体只产生一次终态。注入 `abortInternal` 的 `SQLException`，取消调用必须报告失败或待确认，且关闭后不能误报数据库语句已停止；覆盖重复取消、结果读取中取消及连接是否真正终止。
- 依据：`MySession.java:91-100`；`DefaultRdbSession.java:204-223,257-318`；`AbstractDsSession.java:85-100,137-180`；`SessionAgent.java:238-251,282-315,373-399`。仅静态交错分析，未运行并发测试。

## F-378 [P2 条件性查询失败] 结果文件达到配置字节上限时溢出异常类型不匹配，无法按设计截断并告警

- 执行链：在线查询默认启用结果缓存时，`DmDsUtils.fetchResultLimit` 给结果文件设置字节上限；`ImplResultSetMetaBuild.receiveMeta` 把该值传入 `ResultStorage`，后者使用 `cg-com-results-file` 的 `FileResultSetOutputStream`。文件写入超过上限时抛 `com.clougence.clouddm.component.resultfile.ResultSetOverflowException`。但 `ImplResultSetRowsBuild.receiveRow` 导入并识别的是另一个包的 `com.clougence.utils.io.result.ResultSetOverflowException`。两者是独立的 `IOException` 子类，所以 `instanceof` 不成立，转成普通 `SQLException("Value fetcher error")`，也不会进入其外层的溢出 catch/set `fetcherOverflow=true`。在 `ResultStorage.nextRsRow` 或 `RowStorage.commit` 直接抛出时同样绕开该 catch。
- 结果：`DefaultRdbSession.receiveResultRows` 的 `rb.fetcherOverflow()` 检查收不到真实文件上限信号，预期的“maximum number of receive size limit ... other rows will be skipped”警告路径不可由该写入异常触发；异常进入 `handleRs` 的 Error 消息。2026-10-23 后续复核更正：旧文“当前结果/缓存进入失败清理”没有执行链支持，予以撤回。行 builder 未执行失败 finish，`FinishReceive` 仍以成功发送并将缓存写 Ready，具体见 F-380。仅在启用缓存且文件触及上限时成立；不缓存的结果路径不经过此文件上限。
- 与既有项区分：F-33 是 WebSocket 静默丢消息，F-36 是最终 flush 失败仍报成功；此处是正常配置上限触发时异常类型不一致，导致截断策略失效。
- 建议：统一结果文件模块与 worker 所用的溢出异常契约，或在存储边界将实际异常映射成明确的“达到结果上限”状态；失败行应按行级协议丢弃/回滚，保留可用的已完成页与准确行数，并向前端明确提示截断。不要仅放宽 catch 到全部 `IOException`，以免磁盘故障误报为配置上限。
- 回归验收：MySQL/PG 在缓存模式下分别令上限落在元数据、行头、首行字段、后续行字段、`closeRow` 与 flush；断言达到配置上限时按明确的截断或失败契约处理，不留下损坏的成功缓存，UI 行数与可读行一致。另覆盖无缓存、仅达到行数上限、真实磁盘 I/O 异常，不能混同三类错误。
- 依据：`DmDsUtils.java:185-202,221-234`；`ImplResultSetMetaBuild.java:103-129`；`ResultStorage.java:60-81`；`FileResultSetOutputStream.java:70-75`；两个 `ResultSetOverflowException.java`；`ImplResultSetRowsBuild.java:42,111-158`；`DefaultRdbSession.java:375-385,505-573`。仅静态路径核对，未运行数据库或文件上限故障注入。

## F-379 [P2 确认结果覆盖] 关闭结果缓存后 PAGE_FULL 分批消息在页面互相覆盖，只保留最后一批

- 可达条件：系统配置 `onlineResultCacheCapacityMegaByte=0` 为声明范围内的合法值；`ConsoleQueryService.isUsingCacheResult` 返回 false，未指定 receiveMode 的普通查询取 `PAGE_FULL`。`QueryServiceImpl` 调用 `DmDsUtils.fillRequestConfig`，在线查询 `fetchPageSize=30`。MySQL/PG 共用的 `DefaultRdbSession.receiveResultRows` 在 PAGE_FULL 下每满 30 行执行 `finishAndContinue`，同一 resultId 发出多个 ResultSet，最后发送余数批。
- 前端：`SqlViewer.vue` 对 PAGE_FULL 的每条 ResultSet 使用当前批 `rowSet` 重新赋值 total/data/rowSet/dataArr/showData，没有追加之前的批。例如合法查询返回 31 行，先显示前 30 行，随后被第 31 行替换，total=1；60 行则仅保留后 30 行，最后的空批被提前 return 忽略。没有 WebSocket 丢包也会发生，与 F-33 不同；默认缓存开启的 PAGINATED 路径不受本项影响。
- 建议：定义同一 resultId 分批结果的追加契约，PAGE_FULL 聚合全部批次再做前端分页，total 取累计可用行数；或者后端为该模式按约定只发完整结果，但需保留合理内存上限。
- 回归验收：MySQL/PG 缓存容量=0，分别查询 0/1/29/30/31/60/61/100 行唯一序号，确认每行恰好显示一次，total 和翻页内容正确；多语句、多 resultId、取消与失败时不串组。缓存开启作为对照。
- 依据：`RootUserConfig.java:295-296`；`ConsoleQueryService.java:330-340,1395-1397`；`QueryServiceImpl.java:288,316`；`DmDsUtils.java:191-197`；`DefaultRdbSession.java:529-537,586-590`；`ImplResultSetRowsBuild.java:228-239`；`BuildResMsgUtils.java:114-122`；`SqlViewer.vue:671-678,749-757`。只读静态消息序列推演，未运行浏览器/SQL；所检索前端测试未找到该模式分批用例，不等同全仓无测试。

## F-380 [P2 确认失败缓存状态错误] 结果接收中途失败仍发送成功 FinishReceive，将不完整缓存标为 Ready

- 执行链：缓存元数据成功输出后 Console 插入 Pending 文件记录。若随后 `rs.next`、列读取或文件写入抛错，`receiveResultRows` 在正常末尾之前退出，没有 finally/catch 对局部行 builder 调用 `finishRecord(false)`。`handleRs` 只创建另一条 Error Message，未持有原行 builder 去释放其 ResultStorage；`DefaultResultBuilder.finished` 也仅改布尔标志、不收集或关闭已建 storage。
- 终态误写：`execQuery` 包裹 `handleRs` 的 finally 无条件创建 `FinishReceive` 并 `finishRecord(true)`。Console 遇到失败结果只发错误消息并 continue，随后照常将该 queryId 下文件更新为 Ready。因此同时存在用户看到查询错误、缓存却被登记可用的状态；已接收页或未完成文件可能被后续分页/导出读取。是否读到半行、缺失末页或解析失败取决于实际故障位置，不宣称每次都同样损坏。
- 与既有项区分：F-36 是成功收尾时 flush 异常被吞；F-08 是 Pending 不进入容量回收；本项是行读取阶段失败但尾部阶段仍成功，文件反而进入 Ready。F-378 的文件上限异常是其中一个触发来源，普通 JDBC 读取失败也能触发。
- 建议：行结果/存储建立后使用统一失败收敛，异常时释放或明确保留为不可用的部分缓存；FinishReceive 应携带真实成功/失败状态，Console 不得仅按阶段名称把所有结果写 Ready。多结果场景需绑定 resultId，避免一组失败误更改另一组的状态。
- 回归验收：MySQL/PG 在元数据已登记、首行前、第一批后、最后一行及多个结果集之间注入读取失败；文件状态必须 Failed/明确 Partial，不能 Ready，句柄有确定释放路径。验证分页、导出拒绝不完整产物，以及正确收到 Error 和 Done；正常成功及明确截断需独立验收。
- 依据：`DefaultRdbSession.java:280-295,375-385,435-448,505-590`；`ImplResultSetRowsBuild.java:274-303`；`DefaultResultBuilder.java:49-56`；`ConsoleQueryService.java:785-807,879-888`。仅静态异常与终态路径检查，未故障注入；不得把本记录当成已完成清理修复。

## F-381 [P2 确认缓存读取保真缺陷] 二进制 SQL NULL 在分页/单元格缓存读取时变成空字符串

- 执行链：MySQL binary/varbinary/blob 与 PG bytea 经 Bytes fetcher→RowStorage.addBytes 写缓存；该写入及实时结果分支明确区分 null 和空数组，`writeBytes` 为 null 写独立的 NULL header。`ResultFileReader.readAsString` 的 Bytes 分支却不检查 `header.isNull()`，直接 readStream→copyLarge→空 ByteArrayOutputStream→bytes2hex，NULL 的零字节正文被转换为 `""`。相邻 String 分支有 NULL 判断，基础输入流的 readBytes 也保留 null，错误位于实际分页使用的 readAsString 包装层。
- 可达结果：默认 PAGINATED 查询中，首屏直接推送的 NULL 仍为 null；从缓存加载的后续页以及单独调用 resultDataRead 时，同类型 NULL 变为空字符串，与真正空字节数组无法区分。以未命中脱敏规则的普通二进制列即可触发，不涉及权限绕过。只确认这些缓存读取出口，不据此推论所有导出器均受影响。
- 建议：Bytes 分支按文件 NULL 标志返回 null，仅对非 NULL 数据进行十六进制编码；保留空数组为 `""`，并统一首屏、分页和单元格读的值及长度语义。
- 回归验收：MySQL VARBINARY/BLOB、PG bytea，各构造 NULL、空数组、0x00、普通二进制与长二进制，放在第 1/30/31 行，比较实时结果、缓存翻页和单元格读取；NULL 与空值必须始终可区分。覆盖列首/中/末位置及有效脱敏策略对照。
- 依据：`MyColReader.java:86-106`；`PgColReader.java:243-244`；`RowStorage.java:367-437`；`ResultSetOutputStream.java:532-545,730-751`；`ResultSetInputStream.java:getDataHeader/readStream/readBytes`；`ResultFileReader.java:283-294`；`ResultSetRServiceProvider.java:196-239,245-315`；`HexadecimalUtils.java:29-35`。cg-utils 的 ResultSetTest 测的是另一包的基础流，不覆盖组件 ResultFileReader.readAsString；未运行测试或数据库。

## F-382 [P2 确认复制截断] 单元格复制误用缓存完整标志，普通长字符串仅复制展示前缀并提示成功

- 协议语义：`ResultSetValue.complete` 注释及写入端表示值在缓存文件中是否完整，`moreSize` 表示展示值之后还有多少内容。`RowStorage.addString(String)` 对普通字符串先完整写入缓存，再按 displayChars 截展示值；无读取裁剪时返回 `complete=true`、`moreSize>0`。缓存分页读同样从 DATA_CROPPED_TAG 决定 complete，不因展示长度不足改为 false。
- 前端执行链：结果表单元格复制按钮（Result.vue:213）调用 `Result.handleCellCopy`，只有 `!cellMeta.complete && !error && !mask && moreSize>0` 才进入 fetchFullCellText。正常完整缓存的长值因 complete=true 跳过补取，直接 XEClipboard.copy(展示前缀) 并提示复制成功。例：显示长度为 D，合法 varchar/text 值长度 D+1，未脱敏且完整缓存，剪贴板少最后一字符；无需网络故障、超大字段或无缓存配置。MySQL/PG 共用此结果 UI。
- 建议：以 moreSize 与缓存可读性决定是否补取，complete 用于说明源缓存本身是否已裁剪；不要把源缓存完整等同于本次展示完整。源已裁剪时需明确提示“仅能复制已保留内容”，禁止成功提示掩盖缺失。后续分块停止条件也应以剩余量/显式 EOF 为准，而不是 complete。
- 回归验收：显示阈值 D-1/D/D+1、超过单次 fetchSize 的长文本、中文/emoji、首屏与缓存分页、脱敏值、源缓存被裁剪和读取失败；逐字符核对剪贴板。二进制还需独立验证 hex 字符数与字节 offset 契约，不把文本修复当作二进制已通过。
- 依据：`ResultSetValue.java:28-43`；`RowStorage.java:472-504`；`ResultFileReader.java:readAsString`；`Result.vue:1000-1019,1033-1097,1099-1138`。仅静态数据与条件分支分析，未操作剪贴板、浏览器或数据库。

## F-383 [P2 确认二进制详情缺字节] 十六进制展示字符数被当作字节偏移续读

- 执行链：MySQL BLOB/VARBINARY 与 PG bytea 通过 Bytes fetcher 进入 `RowStorage.addBytes`，前 D 个字节用 `bytes2hex` 变成 2D 个展示字符；`moreSize` 仍按剩余字节数计算。结果表点击详情经 `Result.handleCellDetail` 把该展示字符串及剩余量传给 home 弹窗；弹窗自动调用 `handleLoadMoreCellData`，用 `cellDetailContent.length` 作为 offset。后端 `ResultFileReader.readAsString` 的 Bytes 分支把 offset 原样交给 `IOUtils.copyLarge(InputStream, ..., inputOffset, ...)`，单位是原始字节。
- 例子：系统配置的默认 displayChars=250，600 字节的未脱敏二进制值首屏是 500 位 hex；弹窗 offset=500，后端从第 500 字节读取，因此第 250..499 字节遗漏，最终显示 350 字节对应的 hex 却标记 moreSize=0。若原值只有 300 字节，跳过 500 字节可能在 `skipFully` 处失败并显示加载错误。仅当值超过展示长度且有可读缓存时触发；NULL/空数组的保真问题另见 F-381。
- 边界：前端的单元格复制路径也用 `content.length` 作 offset，但它通常先被 F-382 的 `!complete` 守卫挡住；本项直接由详情弹窗自动补取触发，不依赖复制路径。文本字符串使用 Reader 的字符偏移，不适用此字节/hex 倍数问题；STREAM 行号另待验证。
- 建议：把二进制续读偏移统一为已展示的原始字节数，前端按类型明确换算 hex 字符数，或让后端接口声明并接受独立的字节位置；收到每块后按实际读取字节数递增，避免以格式化文本长度推导。
- 回归验收：MySQL VARBINARY/BLOB 与 PG bytea，在 displayChars D 下覆盖 D-1/D/D+1、介于 D 与 2D、超过 2D 及多块结果；详情与完整源 bytes2hex 逐字符相同，不跳段、不报错、moreSize=0 时字节数确实等于 totalSize。另用长 UTF-8 文本作单位对照，验证脱敏列仍不可补取原值。
- 依据：`RootUserConfig.java:277-278`；`MyColReader.java:86-106`；`PgColReader.java:243-244`；`RowStorage.java:382-406,427-435`；`Result.vue:1148-1166`；`home/index.vue:179-204,276-329`；`ResultSetRServiceProvider.java:245-278`；`ResultFileReader.java:283-293`；`IOUtils.java:1621-1648`。静态执行链审查，未打开浏览器、运行数据库或实读缓存。

## F-384 [P2 条件性详情串值] 关闭后重新打开单元格详情，在途旧响应可追加到新单元格

- 执行链：结果表双击或点击详情按钮，经事件总线调用 `home/index.vue` 的 `showCellDetailModal` 回调；回调设置当前 `selectedCellDetail` 与 `cellDetailContent`，当 `moreSize>0` 时立即发起 `handleLoadMoreCellData()`。该方法只在请求前复制 resultId/rowNumber/colNumber、设置布尔 `cellDetailLoading`；收到响应后无弹窗打开状态、请求身份或内容代次检查，直接把旧 `value` 追加到共享 `cellDetailContent`，并改写当前 `selectedCellDetail.moreSize/totalSize` 和 `hasMoreData`。
- 最小交错：打开长字段 A 触发慢读取→点击“关闭”，`handleCloseCellDetailModal` 清空内容、把 `cellDetailLoading` 置 false，但不取消或使 A 的 Promise 失效→打开另一个单元格 B（有无长字段均可）→A 返回成功；A 的值被追加到 B 的展示框。如果 B 也发起读取，A/B 返回顺序不同还会互相追加，旧 finally 可提前把新请求的 loading 置 false。B 的“复制”按钮直接复制这份混合内容。用户只需要同一页面内连续查看两个字段，不依赖跨账号或缺少服务器授权。
- 边界：关闭时不打开 B，旧响应也会修改已关闭弹窗的内部状态，但可见串值需要随后重新打开；直接关闭并离开页面的未挂载组件更新后果需浏览器验证。旧结果属于同一用户已有查询，当前证据不支持跨用户数据泄露表述。F-383 是二进制偏移单位错配，本项适用于普通文本长字段并与之独立。
- 建议：给每次详情打开/关闭分配请求代次，响应提交前同时核对代次及 resultId/行列身份；关闭时取消在途请求或至少令结果失效。`cellDetailLoading` 也只能由当前代次请求清除，复制按钮在加载中/失败后应准确说明当前内容是否完整。
- 回归验收：用可控延迟分别安排 A 先返/B 后返、B 先返/A 后返、A 在关闭后但 B 打开前返、A 失败/B 成功、连续三次切换；覆盖首屏自动加载与“加载更多”手动请求。任一旧响应对新弹窗内容、剩余量、loading、复制文本均零影响；关闭后旧响应不再复活显示状态。已有 `tests/frontend/sql/query_result_grid.md` 只覆盖结果表格与结果页签切换，未包含此弹窗异步代次场景。
- 依据：`Result.vue:208-216,1148-1166`；`home/index.vue:48-63,179-205,251-338`；`DataResultDataVO.java:25-27`。仅静态异步交错分析，未执行浏览器/网络延迟测试。

## F-385 [P2 条件性结果页错配] 快速翻页时旧页响应可覆盖当前页数据

- 执行链：`Result.changePage` 在 PAGINATED 模式先把 `tab.page` 设为请求页；未命中缓存时异步请求 `dmQueryFetchResultPage`。成功响应只按发起时的 `page` 写入 `pageCache`/`rowSetCache`，随后无条件把 `tab.showData` 设为该页数据，未核对当前 `tab.page`。分页组件的页码由 `selectedTab.page` 驱动，表格显示来自 `showData`。后端分页接口按 resultId/offsetRow/pageSize 读取缓存并返回行集，不携带前端页面请求代次。
- 最小交错：第 2 页请求 A 尚未返回，用户切到第 3 页发 B；B 先返回显示第 3 页，A 随后返回把表格改成第 2 页数据，页码仍为 3。即便第 3 页已在本地缓存，点击它立即显示正确数据，迟到的 A 仍能覆盖。失败分支也不恢复之前页码或相应数据，当前页可能继续显示旧页内容。由同一结果集内快速操作触发，不涉及跨用户授权。
- 影响：用户会把当前页码与不属于该页的行对应起来，复制、查看详情、行操作可能选中错误数据；其中缓存行元数据取 `rowSetCache[tab.page]`，与 `showData` 的页不一致时尤其需要验证。与 F-379 的 PAGE_FULL 多批覆盖不同，本项发生在默认缓存开启的 PAGINATED 模式。
- 建议：异步页结果提交时验证 resultId、当前页和请求代次；迟到页可以入页缓存，但只允许当前页更新 `showData`。加载与失败状态也绑定当前请求，失败后保持页码和表格数据对应。
- 回归验收：MySQL/PG 查询至少 91 行，控制第 2/3/4 页请求先后返、缓存命中与未命中交错、其中一页失败、切换结果页签及关闭结果集；最终页码、行、原始 `rowSetCache` 元数据与复制/详情内容都属于同一页。`tests/frontend/sql/query_result_grid.md` 仅覆盖结果页签切换，未给分页请求乱序断言。仅静态请求时序审查，未做浏览器延迟复现。
- 依据：`Result.vue:107-118,1301-1366`；`QueryEditorController.java:384-399`；`SqlViewer.vue:602-635,702-715`。业务源码未改。

## F-386 [P2 确认只读角色详情入口缺失] 角色列表查看按钮误要求管理权限

- 契约：角色权限标签独立定义 `RDP_ROLE_READ` 与 `RDP_ROLE_MANAGE`，后者包含前者。`/manager/role` 和 `/manager/role/:roleId/view` 路由都要求 READ；后端 `/listRole`、`/fetchRole` 同样要求 READ，详情页 `isView` 时不展示提交按钮且权限树不可编辑。具备 READ、未具备 MANAGE 的角色是有效的只读场景。
- 前端缺口：`role/index.vue` 的“查看”按钮却使用 `v-if="myAuth.includes('RDP_ROLE_MANAGE')"`，与编辑、删除同级限制。只读用户能看到角色名称列表，却没有进入角色权限详情的可见操作；直接输入 `/manager/role/<id>/view` 可按现有路由和后端授权访问，说明不是产品不提供该能力。
- 影响与边界：合法只读管理员无法从界面检查角色的权限配置，可能妨碍权限复核；没有证据表明其能通过页面修改角色，后端写接口仍使用 HIGH+MANAGE。`CAT_RDP_ROLE` 菜单可见性与列表 READ 入口不改变本项。
- 建议：列表“查看”按钮按 READ 显示；编辑/创建/删除继续按 MANAGE。保持查看页只读，并核对直接路由、内置角色及无权限访问。
- 回归验收：分别使用只有 READ、具有 MANAGE、两者都无的账号；READ 能从列表进入详情、查看实际权限且没有保存/勾选能力；MANAGE 保持编辑；无 READ 时后端列表/详情拒绝，前端路由守卫重定向。验证角色详情接口的 owner 校验，多租户角色 ID 不得被读。所检索 `tests/frontend` 未找到角色详情只读专项流程，未运行浏览器或接口。
- 依据：`SecRoleAuthLabel.java:68-72`；`router/system.js:148-169`；`RdpRoleController.java:85-113,115-153`；`role/index.vue:21,34-52,143-147`；`RoleEditorPage.vue:1-20,55-78,137-162`。仅静态审查，未修改角色、权限或业务源码。

## F-387 [P2 条件性前端权限残留] 退出未清空权限数组，路由守卫可沿用旧账号权限

- 状态链：`AppUserActions.logout` 在服务端退出成功后只关闭 WebSocket、`commit(UPDATE_USERINFO)` 并跳转登录页。`UPDATE_USERINFO(undefined)` 清空 userInfo，但不会清 `myAuth`、`myCatLog` 或菜单状态，且随即以残留权限重新构建菜单。路由 `fetchMyAuthIfNeeded` 以 `myAuth.length>0` 作为唯一已加载判据，旧账号有权限时直接跳过新的 `/listMyAuth` 请求；`beforeEach` 依据该旧数组判断带 requiredAuth 的页面可否进入。
- 可达交错：账号 A 有 `RDP_ROLE_READ`，在同一 SPA 中正常退出，旧 `myAuth` 保留；用户/脚本在登录页期间导航到 `/manager/role`，前端路由守卫允许加载页面，页面的接口请求仍由后端鉴权拒绝。若账号 B 随后正常登录，`getUserInfo` 中的权限请求成功会覆盖旧数组；如果 B 的 `/listMyAuth` 返回业务失败、而用户信息成功，action 不清旧数组且继续加载菜单/全局设置，B 界面可能暂时显示 A 的入口。不能据此前端状态宣称 B 获得了 A 的后端权限。
- 影响：旧账号的菜单和可到达页面短时暴露，权限请求失败时跨账号导航可持续错配；受控接口仍必须由后端拒绝。`myAuth` 为空时守卫确会重新请求，不属于此场景。OIDC 退出走浏览器链接，通常整页跳转，不能直接把同一 SPA 残留结论套给该入口。
- 建议：退出时原子清除 userInfo、myAuth、myCatLog、菜单与默认跳转，并清空仍在运行的会话相关 UI 状态；重新登录时先标记新身份权限未加载，只有对应用户的权限请求成功后才开放路由。权限请求失败应进入可重试的明确状态，不沿用之前身份的数组。
- 回归验收：同页 A 退出→直接输入受保护路由；A/B 依次登录，B 权限成功/失败/网络超时；权限被管理员撤销后重新登录；空权限账号与 OIDC 整页跳转作对照。核对菜单、路由、页面残留内容及后端 401/403，旧身份不可作为新身份授权证据。仅静态时序核对，未登录真实账号或执行浏览器。
- 补充入口：普通 /logout 后端接口清除 JWT Cookie，前端 POST 收到成功后仅清 userInfo；公共 HTTP 层在业务码 10005 的确认回调及 HTTP 401 时仅跳转登录页，也不清 Vuex 权限/菜单。因此会话过期或被拒的同页导航同样需要纳入状态清理回归。/callback/logout 是另一条回调路由，不能混同于普通退出；本项仍不构成后端鉴权绕过。
- 依据：`AppUserActions.vue:34-39,88-108`；`store/mutations.js:38-52,96-99`；`store/actions.js:46-68`；`router/index.js:8-29,271-289`；`services/http/request.js:169-238`；`DmHomeController.java:160-186`；`CallbackController.java:348-366`；`RdpUserController.java:180-188`。

## F-388 [P2 确认前端密钥明文展示] 偏好设置将腾讯云 SecretKey 当普通文本字段输入

- 执行链：`RootUserConfig` 将 `tencentCloudSecretKey` 定义为 `isSecret=true`，`RdpConvertUtils.convertToUserConfigVO` 对该字段不回显已保存的值；但偏好设置的 `preferenceConfig.js` 把该字段声明为 `widget: 'text'`，`PreferenceSettingField` 的默认分支使用普通 `Input`，只有 `widget: 'password'` 才使用密码型输入。因此新建或替换 SecretKey 时，输入中的字符直接显示于界面；页面缓存的草稿值在切换/保存之前也保留在前端状态中。
- 影响与边界：这属于肩窥、屏幕共享或录屏中的密钥暴露面，不是后端接口回显已存密钥，也不证明网络/日志泄露。`tencentCloudSecretId` 被定义为 `secretEcho=true` 的标识凭据，与不回显的 SecretKey 语义不同；本项只针对 SecretKey。
- 建议：该字段使用现有密码输入组件，并按后端的 `secret/configured` 元数据表达“已配置、留空保持、输入替换”；保存后立即丢弃明文草稿，切换标签或离开页面时也清除未保存的秘密。核对浏览器自动填充和复制/显示开关策略。
- 回归验收：未配置、新增、已配置但只改其他字段、替换密钥、取消编辑、标签切换及保存失败；输入时默认遮掩，不把已存 SecretKey 回显到页面或接口响应；留空保持旧值，替换后用哨兵值确认消费端使用新值。不同权限账号分别核对读、写及 HIGH 操作门禁。尚未做浏览器或真实腾讯云联调。
- 依据：`frontend/src/views/system/preferenceConfig.js:391-410`；`frontend/src/views/system/PreferenceSettingField.vue:28-38`；`frontend/src/views/system/Preference.vue:324-352,372-405`；`RootUserConfig.java:447-450`；`RdpConvertUtils.java:344-365`。`tests/frontend` 未检索到此字段的专项复测流程。

## F-389 [P2 条件性设置保存阻断] 密码过期天数的后端空默认值被前端解析成无效数字

- 执行链：`RootUserConfig.accountPwdExpireDays` 的注解没有设置 `defaultValue`，`UserConfigDef.defaultValue` 默认为 `""`。`UserConfigServiceImpl` 对未持久化的已定义配置仍返回 VO，其中 `configValue` 是该空字符串。偏好设置的 `parseConfigValue` 仅在值为 null/undefined 时才使用字段的 `defaultValue: 0`；拿到 `""` 时数字分支直接返回 null。`formRules` 对每个数字字段要求 `typeof value === 'number'` 且为整数，`saveActiveTab` 在发送任何更改前调用整个表单的 `validate`。
- 可达条件与影响：主账号的该配置尚未写入，或已有配置值为空字符串；账号设置页显示空数字框。用户只改“强密码策略”或“最短密码长度”后保存，空的过期天数会使整表验证失败，其他修改也不能提交。本地 View UI Plus 1.3.19 的 `Form.validate` 遍历全部已注册字段，`FormItem.validate` 使用当前 model 值调用规则；`InputNumber` 的挂载/值监听不会把 null 自动替换为 0。若部署已有非空值，则不触发；不能据此说所有安装均无法保存。直接 API 保存其他键不受前端表单阻断。
- 建议：明确“空/未设置”和 0（不限制）的契约，将该字段的服务端默认值与 UI 默认值统一，或者在加载时把明确的空默认值归一化为 0；不应依靠其他字段的变更触发隐式写入过期策略。服务端仍需保留独立校验与审计。
- 回归验收：新主账号/升级后缺配置行/已有空行/0/正整数，分别只改强度、只改最小长度、只改过期天数；保存成功与页面加载值应符合相同默认语义。源码和本地依赖已闭合校验逻辑，仍需浏览器验证实际交互和错误提示；未调用配置写接口。`tests/frontend` 的定向检索未见该首配场景。
- 依据：`RootUserConfig.java:47-48`；`UserConfigDef.java:37-41`；`UserConfigServiceImpl.java:107-145,352-395`；`RdpConvertUtils.java:344-375`；`frontend/src/views/system/preferenceConfig.js:22-33`；`frontend/src/views/system/Preference.vue:122-160,262-284,307-335,362-369`；本地依赖 `view-ui-plus@1.3.19/src/components/form/form.vue:92-121`、`form-item.vue:172-207`、`input-number.vue:280-299,355-369`。

## F-390 [P2 条件性前端状态错配] 配置保存期间直接切换 URL 页签，成功回调刷新了新页签而非提交页签

- 执行链：`saveActiveTab` 在发请求前捕获旧页签的 `state` 和待更新键，却没有捕获/冻结页签名；请求成功后调用 `loadTab(this.activeTab, true)`。普通标签按钮通过 `tabs.disabled` 阻止保存期间点击，但 `beforeRouteUpdate` 不检查 `saving`，直接修改 URL 查询参数仍可切换。路由守卫在旧页签仍为 dirty 时弹出丢弃确认，用户确认后 `resetTabDraft(oldTab)` 并把 `activeTab` 改为新页签。
- 最小时序：账号页更改一个合法配置并点保存；响应未返回时通过地址栏或其他程序化路由导航到 `?tab=query`，确认丢弃；旧保存返回 success。成功回调刷新当前 query 页签，未强制重读 account。再次返回 account 时其 `loaded=true`，`loadTab(account)` 直接跳过，页面保持丢弃时的旧值，尽管服务端可能已持久化新值。刷新整页或强制重载可恢复显示；本项不声称数据库写入丢失。
- 影响：保存成功提示与随后显示的旧配置矛盾，用户可能误以为未保存而重复调整；对安全策略开关尤需避免误判。直接 URL 切换是条件，正常标签按钮保存中确实被禁用。若保存失败，服务端状态按其真实结果另论。
- 建议：保存请求绑定不可变的提交页签和配置版本；成功后刷新/失效提交页签缓存，不依赖返回时的 `activeTab`。在保存中对路由页签切换给出一致阻断或明确允许切换但标识后台保存结果，丢弃提示也要区分“未提交草稿”和“正在提交”。
- 回归验收：在保存前、请求中、服务端提交后响应前分别用按钮、地址栏与程序化路由切换；确认/取消丢弃及请求成功/失败/超时；回到原页签时展示值与服务端一致，成功提示对应正确页签，重复提交不产生意外覆盖。仅静态时序确认，未做浏览器竞态测试。
- 依据：`frontend/src/views/system/Preference.vue:100-105,172-188,211-225,227-242,298-339,362-405`；`frontend/src/components/layout/AppPageTabs.vue:38-55`。与 F-389 的空默认值校验、F-215 的后端运行态回滚问题不同。

## F-391 [P1 条件性配置校验反转] full 模式拒绝合法范围内的数值配置，却允许越界数值

- 执行链：`WhiteListServiceImpl.onFeatured` 在 `clouddm.mode.featured=full` 时选中 `WhiteListServiceForFull`。其 `checkUserConfigNumber` 对已登记范围返回 `value < min || value > max`，即越界为 true；`DmUserConfigNotify.notifyUserConfig` 则以返回 false 为校验失败并抛异常。`UserConfigServiceImpl.upsertConfigValue` 先写配置，再在同一事务内同步调用通知，异常触发回滚。`basic` 实现返回 `min <= value && value <= max`，与通知契约一致。
- 最小场景：启用 full 模式后，管理员经合法配置写接口把 `defaultColumnDisplayChars` 设为 250（登记范围 10～500），通知返回 false，整个保存回滚；改为 9 或 501 则返回 true，配置可提交。前端自身限制正常输入范围，故越界接受可由直接 API/其他调用者触发；合法值被拒即使走普通偏好设置页面也可达。未登记范围的键仍直接返回 true，本项只覆盖 full 模式表内的数值键。默认模式为 basic，不应把此结论泛化为所有安装。
- 影响：full 模式下查询结果限制、语言服务上限、审批预检上限、无锁变更阈值等已登记的合法调参无法保存，越界值反而可进入运行配置。实际下游是否另有 clamp/解析失败/安全门禁因键而异，不能统一宣称越界必然导致 SQL 越权或服务崩溃。修复必须与各消费端的安全上下限共同验证。
- 建议：让 full 与 basic 的范围判断共享同一“区间内为 true”契约；在写入副作用前按配置定义统一验证，明确未登记键与不可解析值的行为。避免仅在前端限制，因为后端接口可被直接调用。
- 回归验收：basic/full 两模式，对至少 `defaultColumnDisplayChars`、`onlineMaxRecordCount`、`languageMaxRequestKiloByte` 和一项无锁变更阈值测试 min-1/min/中间/max/max+1、非数值；范围内保存成功、范围外原子拒绝且原值/通知状态不变。核对 MySQL/PG 共用配置的实际消费边界；使用独立测试库或桩，不修改生产配置。本轮仅静态确认，未执行写入或测试。
- 依据：`ConsoleConfig.java:61-62`；`WhiteListServiceImpl.java:50-81,149-152`；`WhiteListServiceForBasic.java:284-297`；`WhiteListServiceForFull.java:43-68,143-156`；`DmUserConfigNotify.java:42-50`；`UserConfigServiceImpl.java:148-169`；`RdpUserConfigController.java:91-105`。定向检索未见覆盖 full 模式该布尔契约的测试。

## F-392 [P2 确认配置接口假成功] 未识别的配置键被静默跳过，混合请求发生未告知的部分写入

- 执行链：`RdpUserConfigController.upsertUserConfigs` 只拒绝两个 Map 同时为空。`UserConfigServiceImpl.upsertConfigValue` 按请求遍历每个键；`upsertOneConfig` 在当前主/子账号的 `fetchUserDefinedDefaultConfig` 中找不到同名配置时直接 `return`，既不添加 `UserConfigMO`，也不记录错误。遍历完空/部分列表后仍运行通知并正常返回；控制器随后记录操作审计并返回成功。`updateConfigs` 与 `needCreateConfigs` 名称也仅影响遍历顺序，实际是根据数据库是否有旧行选择 insert/update，本项不把二者弄反当缺陷。
- 最小场景：具有 HIGH 与配置写权限的调用者直接 POST 一个拼错的键，例如 `defaultColumnDisplayChar`；请求 Map 非空，但服务忽略它、没有配置写入，接口仍成功。把该键与一个合法键同时提交时，合法键可提交，拼错键被静默丢弃，响应仍为完整成功。前端偏好设置只发内置键，一般页面流程不触发；后端接口、自动化客户端、升级后的前后端版本差异可达。不是任意键可以落库，恰恰相反是静默不落库。
- 影响：管理员或自动化误以为配置生效；若被忽略的是安全策略开关或限制值，实际继续沿用旧值/默认值。审计的变更列表仅含被处理键，不能作为“客户端所有请求项均已保存”的证明。当前无证据说明该接口允许跨租户写入，仍按会话 puid 保存。
- 建议：写入前对全部键按账号类型、注册定义和写权限做一次整体校验，任何未知/不适用键明确拒绝并给出键名（敏感值不得写错误或日志）；或明确提供部分成功协议，逐键返回接受/拒绝结果并使审计对应实际写入。配置管理写操作宜采用原子拒绝，避免调用者在部分提交后盲目重试。
- 回归验收：全合法、全未知、混合合法/未知、主账号键提交给子账号、同一键在两个 Map 中、重试与升级版本差异；结果码、持久化值、通知副作用和审计均与报告的逐键结果一致。MySQL 元库的事务路径与 MySQL/PG 目标功能配置消费均需覆盖；本轮仅静态审查，未调用写接口。
- 依据：`RdpUserConfigController.java:91-105`；`UpsertUserConfigFO.java:24-32`；`UserConfigServiceImpl.java:148-192`；`DmUserConfigNotify.java:42-50`。定向检索未见未知键/混合键的服务测试。

## F-393 [P1 条件性密码策略失控] 最短密码长度只在前端限 1～128，后端允许直接写入极端整数

- 写入链：偏好页为 `accountPwdMinLength` 设置数字控件及 1～128 校验；`RootUserConfig` 注册该键并给默认值 8。配置写接口仅要求 HIGH + `RDP_PRI_USER_KV_CONF_W`，`UserConfigServiceImpl.upsertOneConfig` 对注册键只 trim，按旧行是否存在写入。事务中的 `DmUserConfigNotify` 调用范围检查，但 basic/full 两种 `userConfigRange` 都没有登记此键，故 `checkUserConfigNumber` 对它直接返回 true。前端限制不能约束直接 API 客户端。
- 消费链：`RdpUserServiceImpl.getPwdPolicy` 从固定 root 系统配置读取该整数，仅用 `Math.max(1, minLengthConfig)` 限制下界，无 128 上界；`validateByPolicy` 对密码长度不足即拒绝。仅当写入的是实际被 `fetchSystemConf` 读取的 root 配置时，策略才会生效；其他主账号保存同名键是否生效须单独核对，不能将其作为此场景的前提。
- 最小场景：具有该配置写权限的 root 管理调用者直接把 `accountPwdMinLength` 设为 0 或负数，运行时降为 1；强度策略关闭时单字符密码可通过长度和强度检查。写入 `2147483647` 则几乎所有正常新密码被拒，造成创建、重置、修改密码不可用。已经持有的会话与已有密码不会因此立即撤销；并非普通员工无权限绕过。非数字文本被 `fetchSystemConf` 的转换层记录警告并返回 null，回落默认长度，不应与极端整数的行为混同。
- 建议：后端写入边界对该键验证 1～128，与 UI 和消费端共享配置定义；消费者也设置可信上下界/配置失效策略，避免数据库已有坏值或其他写入通道绕过。修复后核对已持久化越界值和多 Console 实例生效情况。
- 回归验收：在 basic/full 模式下，用有权限的管理接口分别提交 -1、0、1、8、128、129、最大 int、非数值；读取配置、创建/重置/自助改密及强度开关组合。越界值应原子拒绝且旧策略不变，合法值按约束执行；无权限和其他租户不得修改 root 策略。勿在生产身份源故障注入。本轮静态确认，未更改密码或配置。
- 依据：`frontend/src/views/system/preferenceConfig.js:41-49`；`frontend/src/views/system/Preference.vue:122-160`；`RootUserConfig.java:51-52`；`RdpUserConfigController.java:91-105`；`UserConfigServiceImpl.java:148-190`；`WhiteListServiceForBasic.java:50-74,284-297`；`WhiteListServiceForFull.java:44-69,143-156`；`DmUserConfigNotify.java:42-50`；`RdpUserServiceImpl.java:193-244`；`SystemDalImpl.java:123-139,167-198`。定向检索未见该键的后端边界测试。

## F-394 [P2 条件性密码有效期提前启动] 首次错误登录也会写入空的密码更新日期

- 执行链：`LoginServiceImpl.loginByLocal` 对已启用的本地账号先调用 `checkByPassword`，失败才进入 `loginFailed`。`checkByPassword` 对子账号且系统 `accountPwdExpireDays>0` 时，如 `lastDateUpdatePwd` 为空，立即执行 `updateLastUpdatePwdTimeById`；真正的 SM2 解密及密码比对位于其后。mapper 无额外成功条件，直接把列设为 `NOW()`。该服务和入口未见包围这段检查/失败计数的事务；失败分支返回错误对象，不会回滚先前写入。后续密码更新的另一 mapper `updatePasswdById` 会正确更新时间，本项仅针对原日期为空的补填路径。
- 最小场景：已有本地子账号的 `last_date_update_pwd` 为空，root 配置启用正数有效期。有人提交非空错误密码；密码验证失败、登录失败计数增加，但日期已被设为当前时间。之后账号持有人首次正确登录，其密码有效期从前一次失败尝试开始，而非从成功认证或真实改密开始。若该账号直到期限后才尝试正确登录，会被过期检查拒绝。对日期原本非空、主账号或未启用有效期的情况不成立；不声称攻击者可反复刷新日期——一旦非空，后续失败不会再写此列。
- 影响：未认证请求改变密码有效期状态，可能使存量/迁移账号比预期更早遇到过期。错误密码不能直接取得会话；是否可据此造成可感知服务阻断取决于账号是否确有空日期及管理员设置的天数。与 F-228（管理员改密后旧日期未刷新）、F-230（失败计数并发覆盖）独立。
- 建议：将空日期补填移到密码验证及 MFA/登录成功后的明确阶段，或在启用策略/迁移时为存量账号确定一次性的可信起算时间；把“凭据修改日”和“首次受策略约束日”语义分开。避免在错误密码路径产生持久写入。
- 回归验收：空/非空日期、错误/正确密码、MFA未完成/成功、过期策略关闭/启用、并发首次登录；错误尝试不能改密码有效期起点，成功及真实改密按规定更新。用测试账号和隔离数据库，不在生产账号做失败登录注入。本轮只读静态推演，未发起登录。
- 依据：`LoginServiceImpl.java:111-124,154-180,347-370`；`DmAuthUserMapper.xml:630-637,735-742`；`SystemDalImpl.java:123-139`。需补真实数据库事务/登录测试验证。

## F-395 [P2 确认登录审计缺口] MFA 第二阶段验证码失败不产生 LOGIN_FAIL 操作审计

- 执行链：`DmHomeController.loginMfaValid` 直接调用 `LoginServiceImpl.loginMfaValid`，只有返回 `LoginMO` 才进入 `commonLoginResult`。该服务在挑战令牌校验失败、尝试次数获取失败、验证码错误或消费失败时均抛 `ErrorMessageException`，不会返回失败 `LoginMO`；`commonLoginResult` 中的 `LOGIN_FAIL` 审计仅覆盖返回失败对象的分支。`GlobalExceptionHandler` 对该异常仅记录应用错误日志/异常监控并构造错误响应，不补写具 UID、owner 与来源 IP 的登录失败操作审计。
- 最小场景：子账号第一因素密码正确取得有效的 MFA 挑战，随后提交一次错误验证码。`acquireAttempt` 原子增加该挑战的 `retry_count`，`validMFA` 返回 false 后抛错，API 失败但操作审计无 `LOGIN_FAIL` 行。连续错误达到挑战的三次限制会拒绝继续尝试；本项不声称没有重试限制，也不把第一阶段“待 MFA”误记为已成功登录。密码第一因素失败仍走既有 `loginFailed`/`commonLoginResult` 审计分支。
- 影响：按操作审计查看的账号登录失败次数与第二因素实际尝试不一致，管理员无法从该审计流追溯有身份关联的 MFA 猜测/挑战耗尽。异常日志或 Sentry 可能保留技术错误，但不等同于按租户可查询的认证审计。未知/无效挑战令牌在识别用户之前失败，不能要求把它伪归属给某 UID；应另定义匿名安全事件口径。
- 建议：MFA 第二阶段在可信挑战解析出 UID 后，对验证码错误、次数耗尽和消费竞争记录不含验证码/挑战令牌的结构化认证失败事件；记录挑战 ID 摘要、阶段、来源 IP、原因和请求关联 ID，成功仍只在最终签发令牌后记 `LOGIN_SUCCESS`。审计写入失败策略与 F-259 的公共 sink 可靠性问题协同治理。
- 回归验收：正确/错误验证码、同一挑战连续三次错误、过期/伪造令牌、并发消费与 MFA 密钥失效；验证失败响应、原子重试计数、登录操作审计及应用日志中均不出现验证码/令牌原文，成功只记录一次最终登录。隔离测试账号执行，未对真实账号发起验证码请求。
- 依据：`DmHomeController.java:127-153`；`LoginServiceImpl.java:281-344`；`MfaChallengeServiceImpl.java:106-141`；`DmAuthMfaChallengeMapper.xml:39-55`；`GlobalExceptionHandler.java:76-99`。仅静态审查；需联调审计、限次与响应矩阵。

## F-396 [P1 条件性MFA限次绕过] 三次重试只绑定单个挑战，重复正确密码登录可不断重建尝试预算

- 执行链：本地 `/login` 在密码正确后进入 `loginDone`，先把账号 `loginFailCount` 设为 0、`loginLocked` 设为 false，再为需 MFA 的账号调用 `createChallenge`。每次调用无条件插入新的 challenge，`retryCount=0`，有效期 120 秒；未见查询并复用、按 UID 限量或撤销旧未完成挑战。`/loginMfaValid` 的 `acquireAttempt` 只按单个 challenge 的 ID/hash/action 做 `retry_count < 3` 原子更新；错误码不会增加账号登录失败计数。挑战用尽后，另一次正确密码登录即可得到新 token 和新的三次尝试预算。
- 最小场景：攻击者已知目标子账号的正确本地密码，但不知道 TOTP。对挑战 A 试三次错误码后，重新调用 /login 得到挑战 B，再试三次；B 与 A 的计数独立。即使账号在之前有失败计数，正确密码请求会清零。已知第一因素是前提，不是匿名无密码猜测；TOTP 是否能在真实部署被暴力猜中取决于验证码熵、时间窗口、请求速率和外围限流，不能由此宣称必然接管账号。
- 边界：每个 challenge 的三次限制、到期和原子消费当前仍生效；不存在同一挑战无限重试。仓库中所查登录 controller、service 和 challenge mapper 未见跨挑战账号级预算；部署侧网关/WAF 的限速策略未核实，静态审查不能排除外部防护。F-395 是 MFA 失败操作审计缺口，修复审计本身不自动限制重建挑战。
- 建议：按账号/身份源、来源和时间窗维护跨挑战的 MFA 失败预算；正确密码但未完成 MFA 不应清除认证失败保护，直到第二因素成功后才重置相关计数。新挑战应按明确策略撤销或合并旧挑战，所有 Console 节点共享原子状态并有冷却/解锁和告警规则。避免把账号锁定设计成仅可通过重发第一因素绕开。
- 回归验收：同一挑战 1/2/3 次错误、用尽后重新正确密码登录、新旧挑战并存、连续错误跨多个挑战、MFA 成功后重置、账号锁定/解锁、多节点并发，以及外部身份源登录。断言全局预算与单挑战预算同时执行，旧挑战不可恢复额度；使用隔离账号和受控速率，不对生产账号爆破。未运行登录或验证码尝试。
- 依据：`DmHomeController.java:120-132`；`LoginServiceImpl.java:111-124,281-345,347-370`；`MfaChallengeServiceImpl.java:83-140`；`MfaChallengeService.java:22-30`；`DmAuthMfaChallengeMapper.xml:30-69`；`DmAuthUserMapper.xml:619-627`。仅静态路径确认，外围限流待实测。

## F-397 [P1 确认 SQL 导出字面量未转义] MySQL/PostgreSQL INSERT 脚本对普通文本单引号不保真

- 执行链：结果页 SQL 导出向 `dmQueryExportResult` 提交 `application/sql` 与目标数据源类型；`FileConvertPlugin` 注册 `SqlFileFormatConvert`。转换器从结果文件 `readAsString` 读取原文本值，脱敏处理后按类型调用 `SqlValueHandler`。MySQL 和 PostgreSQL 均未在 handler 映射中，使用 `DefaultValueHandler`；其 `addQuotation` 仅拼接 `"'" + str + "'"`，不转义内部单引号、反斜杠等。结果文件读取器的 String 分支按字符流直接取值，不预先做 SQL 字面量转义。
- 最小场景：MySQL 或 PostgreSQL 查询结果的文本列值为 `O'Reilly`，选择 SQL 导出后写成 `'O'Reilly'`，不是目标方言合法且等值的单一字符串字面量；生成的 INSERT 可能语法失败或与后续文本拼成不同语义。即使无脱敏策略、只有一列一行也可触发。MySQL 默认反斜杠转义模式下，含字面 `\n`/`\t` 的值也可能被目标库重新解释，需按会话 SQL_MODE 验证；PG 普通字符串的反斜杠解释取决于 standard_conforming_strings，本项已确定的共同缺陷是单引号。
- 影响与边界：这是可复制/回放 SQL 文件的正确性和数据保真缺陷，不是用户直接经该路径执行生产 SQL；实际执行仍受后续权限、审批和数据库账号约束。脱敏后的替换文本若含单引号也受同一编码缺口影响；掩码是否正确另见既有脱敏项。SQL 文件头还写入原查询文本，是否可能破坏块注释须单独核对，不与本项合并成未验证结论。
- 建议：对每个目标方言使用其字面量编码器或参数化数据迁移机制，明确 MySQL 的 SQL_MODE 与 PostgreSQL 的标准字符串模式；生成阶段对文本、日期、bytea/BLOB、控制字符及 Unicode 做往返验证。避免仅替换单引号而遗漏反斜杠/二进制/编码语义。
- 回归验收：MySQL 8 默认/NO_BACKSLASH_ESCAPES 与 PostgreSQL 各创建含单引号、双引号、反斜杠、换行、NUL、Unicode、NULL 和空串的测试数据，导出后在隔离同方言库执行并逐值比对；覆盖合并/非合并 INSERT、选列、脱敏替换值及多批次。文件不能仅以“存在且可下载”算成功。未运行数据库或实际导出。
- 依据：`frontend/src/views/sql/components/Result.vue:247-270,1458-1515`；`FileConvertPlugin.java:40-46`；`SqlFileFormatConvert.java:123-185,213-241`；`DefaultValueHandler.java:21-47`；`ResultFileReader.java:180-186,242-279`。plus-file-convert 未见本项往返测试，结论为静态执行链确认。

## F-398 [P1 确认 SQL 二进制导出错误] BLOB/VARBINARY/bytea 被写成无方言标记的裸十六进制字符

- 执行链：MySQL BLOB/VARBINARY 和 PostgreSQL bytea 的缓存类型是 `EntityType.Bytes`。`ResultFileReader.readAsString` 将字节经 `HexadecimalUtils.bytes2hex` 转为纯十六进制字符，例如 `00FF`，并未加 SQL 类型前缀或引号。`SqlFileFormatConvert` 保留原始 dataType 并交给 `DefaultValueHandler`；MySQL/PG 未注册专属 handler，`EntityType.Bytes` 不在加引号分支，走 default 原样写入 `INSERT ... VALUES (00FF)`。该过程不依据目标方言构造可解析的 byte literal。
- 最小场景：只有一列非空二进制值 `0x00FF` 的结果行导出 SQL，生成 `(00FF)`。MySQL 常规二进制字面量需要 `0x00FF` 或等价语法；PG bytea 需要其可识别的字节字面量/解码表达式。裸 `00FF` 至少不是可靠且等值的跨方言 bytes 表达，可能解析失败或被当成其他表达式。单字节纯数字序列更危险：可作为数值通过但不是原字节序列。这里不依赖 F-397 的文本单引号问题。
- NULL 边界：已有 F-381 记录 ResultFileReader 的 Bytes NULL 被变为空字符串；该出口还会把它当非 null 传给 handler，生成空表达式，而非 SQL NULL。该根因不在本项重复编号；修复二进制非 NULL 编码时必须同时回归 NULL/空数组区分。
- 影响：导出的 MySQL/PG INSERT 文件无法可靠回放原二进制数据；权限、脱敏和是否执行目标库仍由各自链路控制，不能把导出错误宣称为自动写入或越权。掩码后的 Bytes 类型若改成 String，仍应按文本安全编码，不能拿裸十六进制规则兜底。
- 建议：基于目标方言显式编码 byte literal；MySQL 使用经验证的 `0x...` 或 `X'...'`，PG 使用经验证的 bytea 解码/参数方式。对二进制类型、NULL、空数组和非空值保留不同语义；不要把十六进制展示字符串直接当 SQL 表达式。
- 回归验收：MySQL 8 的 VARBINARY/BLOB 与 PostgreSQL bytea，分别包含 NULL、空、`00`、`00FF`、可打印 ASCII、长二进制与掩码替换；导出后在隔离目标库执行并逐字节比对，包含选列、合并 INSERT、多批次。未运行实际数据库或导出。
- 依据：`ResultFileReader.java:283-294`；`HexadecimalUtils.java:29-45`；`SqlFileFormatConvert.java:166-179,213-238`；`DefaultValueHandler.java:27-45`；`SqlRowData.java:31-48`；`FileConvertPlugin.java:40-46`。静态类型/序列化链确认；需方言往返测试。

## F-399 [P2 条件性导出脚本边界破坏] SQL 文件头直接嵌入源查询，查询中的块注释结束符可提前关闭头部

- 执行链：控制台分析把解析后的 SQL 放入 `QueryRequest.queryBody`，查询执行与结果缓存沿用该字段。`SqlFileFormatConvert.doExportToSql` 在文件开头写 `/*`、时间信息、`SQL Command  : ` 加未编码的 `query.getQueryBody()`，最后再写 `*/`。代码没有处理源查询中合法的 `*/` 字符序列，也没有把原查询按安全的逐行注释格式输出。
- 最小场景：用户查询的一个字符串常量含 `*/`，查询本身可以是合法 SELECT 并正常产生结果；生成文件头却在该字符处结束块注释，随后原查询余下内容与固定的尾部 `*/` 暴露为脚本正文。人工回放时文件可能语法失败，或在特定构造下执行导出 INSERT 之外的文本；后者还取决于源 SQL、目标方言和人工执行方式，不能宣称平台自动执行了额外语句。
- 边界与去重：本项不依赖行数据的文本/二进制字面量，分别于 F-397/F-398。SQL 工作台对源查询的解析、权限及实际执行仍在原链路发生；问题是导出产物在另一环境被作为脚本解释时注释边界改变。查询文本本来会被文件头收录，不能单凭这一事实称秘密泄露。
- 建议：文件头不要用不可信 SQL 拼进块注释；采用确定性的逐行注释并按目标方言处理换行，或安全编码查询摘要与元数据，不把可执行原文写入回放脚本。生成后以目标 SQL 词法器验证文件头始终为注释。
- 回归验收：MySQL/PG 的源查询在字符串、标识符与原注释中含 `*/`、换行、分号及 Unicode，导出后在隔离库解析/执行，只允许预期 INSERT，行值与源结果一致；正常查询头部保留可读审计信息。未运行实际导出或脚本回放。
- 依据：`QueryAnalysisServiceImpl.java:263-277,283-302`；`ConsoleQueryService.java:342-367`；`QueryRequest.java:34-48`；`SqlFileFormatConvert.java:123-153,213-239`。静态产物构造确认，实际方言解析仍需回归。

## F-400 [P2 确认单页导出缺行] PAGE_FULL 显示每页 50 行，通用导出只截取该页前 30 行

- 前端入口：结果页的分页组件对非 PAGINATED 模式设置 `page-size=50`；普通“导出”按钮打开通用导出弹窗，用户可选“单页导出”和 JSON/XLSX/SQL 格式。`confirmExportOption` 在 `PAGE_FULL` 分支计算 `offset=(page-1)*50`，却把 `limit` 固定为 30。三个文件转换器都按传入 `offset/limit` 读取，并在 `writeCnt>=limit` 时停止；因此显示完整 50 行的某页只会导出前 30 行。`PAGINATED` 的页面大小与导出限制均为 30，不属该场景。
- 最小场景：PAGE_FULL 结果至少 50 行，页面第 1 页显示 1～50 行；选择“单页导出”，产物只含 1～30 行。第 2 页若存在完整 50 行，则只含 51～80 行，81～100 行遗漏。不限目标数据库，MySQL/PG 均共享此结果页与转换器。空页/尾页不足 30 行时可能表面正常，不能据此验证完整页。
- 范围核对：SQL 专用弹窗的 `resetInsertOption` 同样在 PAGE_FULL 单页分支写 30，单行 offset 还写 30；但当前仓库定向检索未找到把 `showSqlExportOptionModal` 设为 true 的入口，不把该专用弹窗当作本项的已可达证据。通用导出弹窗会直接调用 `confirmExportOption`，足以证明缺行。
- 建议：导出范围从当前结果模式的统一 pageSize 计算 offset/limit，不在两个弹窗各自硬编码；将展示行区间与导出行区间绑定同一冻结快照。若仅想导出前 30 行，UI 必须明确标注而非“单页”。
- 回归验收：PAGE_FULL 的第 1/2/末页各准备 29/30/31/50/51/100 行，并与 PAGINATED 30 行对照；JSON/XLSX/SQL 的导出记录 ID 集合必须与当页显示的 ID 集合一致。测试单行/全部范围和切页后请求时序，避免旧页状态参与导出。浏览器/真实文件未执行。
- 依据：`frontend/src/views/sql/components/Result.vue:111-118,1374-1402,1532-1589`；`JsonFileFormatConvert.java:108-138`；`MsExcelFileFormatConvert.java:121-155`；`SqlFileFormatConvert.java:155-192`。仅静态前后端契约确认。

## F-401 [P2 确认流式单页导出错位] STREAM 显示最新 30 行，单页导出却取最早 30 行

- 前端状态链：`SqlViewer` 为 STREAM 结果累计 `streamData`，当累计行数超过 30 时令 `showData=streamData.slice(-30)`，结果表渲染 `showData`；STREAM 没有分页控件，但通用导出弹窗仍提供“单页导出”。`Result.confirmExportOption` 的 STREAM 单页分支固定 `offset=0, limit=30`，而同方法的 STREAM 单行分支已经计算 `startIndex=max(0,streamData.length-30)`。JSON/XLSX/SQL 转换器从结果文件按 offset/limit 读取，不知道 UI 的尾窗范围。
- 最小场景：流式查询累计 60 行，屏幕表格显示第 31～60 行；点击普通导出、选择“单页”，文件取第 1～30 行。用户可能把产物当作当前可见样本处理。累计不超过 30 行时起点均为 0，此缺陷不显现；全量导出本来应取所有缓存行，不属此场景。
- 边界：单行导出使用尾窗起点的映射，当前只确认单页错位；STREAM 结果文件是否保存全部 60 行及中途取消/缓存不完整的状态须在隔离运行中验证，不据此宣称所有流式任务都能导出完整历史。与 F-400 的 PAGE_FULL 页大小 50/limit 30 不同，此处即使 limit 正确为 30，起点仍错。
- 建议：对 STREAM 单页使用导出确认时的可见窗口起点与长度（`max(0,totalRows-30)`，并冻结同一结果版本）；若产品不支持流式当前窗口导出，应隐藏“单页”选项或明确改为“最早 30 行”。避免仅从不断增长的 `streamData` 在请求迟到后重算而导出非用户所见窗口。
- 回归验收：累计 1/29/30/31/60/61 行，继续流入期间打开弹窗与确认、取消/终态后确认；逐 ID 比较屏幕可见集合与 JSON/XLSX/SQL 产物，单行/全部范围作对照。MySQL/PG 共用该前端逻辑。未运行浏览器或实际导出。
- 依据：`frontend/src/views/sql/components/SqlViewer.vue:636-646,717-746`；`Result.vue:187-191,335-345,1536-1569`；`JsonFileFormatConvert.java:107-138`；`MsExcelFileFormatConvert.java:121-155`；`SqlFileFormatConvert.java:155-192`。静态契约确认。

## F-402 [P2 确认 XLSX 导出 NULL 不保真] SQL NULL 被写成文本，二进制 NULL 与空字节混淆

- 执行链：XLSX 转换器逐列调用 ResultFileReader.readAsString，再由 readResultColumnValue 无条件执行 prefix + value.getValue()。Java 字符串拼接把 null 变成字面文本 null；二进制列还加 0x 前缀。ResultFileReader 对多数标量/文本 SQL NULL 返回 null，因而最终写入的不是空白单元格或可辨认的 NULL 标记，而是文本 null。对 Bytes NULL，读取器本身未保留 NULL 标记、返回空十六进制文本（既有 F-381）；转换器加前缀后写为 0x，与空 byte array 同形。
- 最小场景：全列导出一行 MySQL/PG 结果，其中一个 VARCHAR 或整数为 SQL NULL，XLSX 单元格显示字符串 null，无法与数据库中真实文本 null 区分。bytea/BLOB 为 NULL 或空字节时都可能显示 0x。全列选择避免 F-330 的部分列越界；普通 NULL 错误独立于 F-381，二进制 NULL 是该既有读取缺陷在 XLSX 出口的叠加效果。
- 影响与边界：导出文件已丢失 SQL NULL 与文本值、二进制空值的区分，不能可靠用于人工核对或回写。Excel 本身没有 SQL NULL 类型，因此需要明确空白/显式标记/元数据的产品契约；本项不把任何特定表示强加给实现。脱敏是否改变 NULL 还需联调，但无脱敏规则的最小场景已成立。
- 建议：在拼前缀前检查值的 NULL 状态，按约定写空白或可区分且可逆的标记；结果文件读取接口应对 Bytes 保留 NULL 标志。列值格式化、批量掩码和单元格注释都不能再将 SQL NULL 与真实文本 null、空字节混同。
- 回归验收：MySQL VARCHAR/INT/BLOB 与 PostgreSQL text/int/bytea 分别覆盖 SQL NULL、文本 null、空字符串、空 byte array、0x00；全列/选列及启用/未启用脱敏，读取生成的 XLSX 比对单元格内容、类型与注释。现有 F-330 的部分列问题须先修或以全列路径隔离验证。本轮仅静态代码检查，未生成或打开工作簿。
- 依据：MsExcelFileFormatConvert.java:134-149,240-257；ResultFileReader.java:178-205,242-295；RowDataHelper.java:26-101；ResultSetOutputStream.java:532-544。F-381、F-330 分别覆盖上游 Bytes NULL 与部分列失败，不重复编号其根因。

## F-403 [P1 条件性失败产物可下载] 导出转换失败后，非空部分文件仍可经下载接口取得

- 执行链：worker 的 convertFile 在 doConvertFile 抛异常后只发 notifyConvertFailed，没有删除 dstFile。JSON/XLSX/SQL 转换器均在目标路径直接创建输出流并边处理边写；异常发生在创建以后时会留下非空未完成文件。通知把元数据行状态设为 Failed，但 QueryEditorController.downloadResult 只检查 DM_QUERY_EXPORT、文件归属及物理大小 > 0，未要求 FileStatus.Ready；queryUserFileByUniqueId 与 checkResultFile 也都不检查终态。随后直接使用 fileUri 读取并返回文件字节。
- 最小场景：有合法查询与导出权限的用户选择 XLSX 部分列导出、结果至少一行。既有 F-330 会在首行读取时抛索引异常，而 XLSX 在此之前已经创建文件并写入表头；若表头/缓冲在异常关闭后形成非空文件，任务标 Failed，调用者仍可把失败的 exportId 提交 downloadResult 下载。更一般的中途读取、脱敏或写入异常也可在已写数据后留下残缺 JSON/SQL/XLSX。是否每一种异常均留下非空字节须按格式实测，本项前提明确为物理文件非空。
- 影响与边界：前端正常失败提示不主动提供下载按钮，直接 API 客户端仍可调用；拥有原导出权限及自身文件 ID 是前提，不是跨用户任意文件读取。下载所得可能是非法格式、缺行或未完成的敏感产物，状态 Failed 与可获取文件不一致。F-44 涉通知早于建档的终态竞态，与这里即使通知成功且元数据已是 Failed 仍可下载不同；F-43 涉原始 resultset 脱敏绕过，不混同本项。
- 建议：转换写入同目录临时文件，仅在成功完成、关闭和校验后原子发布到可下载路径；失败时清理临时文件并保留失败原因。下载入口在归属与权限之外要求明确的 Ready 状态，并在文件打开前与失败/删除终态保持一致；不要仅依赖前端隐藏按钮。并发下载与状态切换要以不可变已发布产物为准。
- 回归验收：对 JSON/XLSX/SQL 在创建前、创建后首行、中途多批、结束前注入异常；逐一核对 FileStatus、WebSocket 通知、物理文件和直接 downloadResult。Failed/Pending/Delete 必须不可下载，Ready 文件内容完整且与记录行数一致；重复请求、清理任务和跨用户/跨租户归属检查不回退。MySQL 与 PostgreSQL 结果各覆盖一组。本轮仅静态审查，未实际生成文件或调用下载 API。
- 依据：ResultSetRServiceProvider.java:97-140；NotifyRServiceProvider.java:45-75；DsQueryEditorServiceImpl.java:259-286,245-256,317-332；QueryEditorController.java:318-361；DmAuthServiceForBizImpl.java:166-180；MsExcelFileFormatConvert.java:85-99,104-151；JsonFileFormatConvert.java:81-138；SqlFileFormatConvert.java:97-118。

## F-404 [P2 确认导出完成信号过早] 前端把进度 100% 当可下载，XLSX 在 finish 前就发布 100%

- 执行链：三个转换器在方法尾调用 report.reportProcess(..., writeCnt, writeCnt)，然后才执行最后的 flush/finish 和流关闭；XLSX 更是在 ExcelWriter.finish() 之前上报。worker 把回调发给 NotifyRServiceProvider.notifyConvertProgress，按 current/to 计算 percent=100 并广播 PROGRESS。Result.vue 不看事件状态或服务端 FileStatus，只要 percent===100 就显示“下载”并允许 openDownloadFileNameModal；下载接口也不要求 Ready（F-403）。真正的 notifyConvertFinish/Ready 要等转换方法返回以后才发生。
- 最小时序：XLSX 的行批写入结束，进度回调 100% 已到达浏览器，但 writer.finish 仍在生成 OOXML 尾部或稍后抛错；页面此时出现下载按钮，用户可请求一个未完成的物理文件。JSON/SQL 的终次进度也早于 flush/close，但其可见竞态窗口通常更短；不能因此断言每次下载都会损坏。若最后 finish 抛错，后续 FAILED 事件会把百分比重置为 0，却无法追回此前已下载的字节。
- 边界：F-403 是服务端对已 Failed 的非空产物不设下载状态门禁，本项是在任务尚未 Ready 时由正常前端路径主动提供下载；两者有独立触发时点。早期按行上报的四舍五入百分比在进度未终结时也可能达到 100，应纳入同一门禁验收。进度 100 本身不能代表文件可读或状态 Ready。
- 建议：进度事件不充当终态；仅在 FINISHED 且服务端文件状态 Ready 后显示下载。转换器应在文件关闭、内容校验及原子发布后才发完成通知，任何进度百分比上限在完成前小于 100；下载接口仍需独立拒绝 Pending/Failed/Delete。
- 回归验收：控制 XLSX writer.finish 的慢写/抛错，JSON/SQL 末尾 flush/close 的慢写/抛错，在 99/100/FINISHED/FAILED 各点点击下载并直接调用 API；只有最终 Ready 且文件完整可读时允许。对多行进度四舍五入到 100 的情况作单独断言；MySQL/PG 结果各测一组。本轮未运行浏览器、文件转换或故障注入。
- 依据：MsExcelFileFormatConvert.java:172-181；JsonFileFormatConvert.java:146-151；SqlFileFormatConvert.java:200-208；ResultSetRServiceProvider.java:99-108,135-140；NotifyRServiceProvider.java:60-93；frontend/src/views/sql/components/Result.vue:159-180,677-692；QueryEditorController.java:318-359。

## F-405 [P2 条件性下载假成功] 文件在分块下载中缩短时，接口仍记录 100% 和成功审计

- 执行链：downloadResult 在开始时读取一次 fileSize 并设置 Content-Length，之后每块经 worker 的 RandomAccessFile 重新打开文件按 offset 读取。SidecarFileServiceImpl.fileRead 在 EOF 返回 null，控制器循环遇到 null 直接 break，没有断言 readOffset==初始 fileSize；跳出后仍调用 updateAccessTimeByUniqueId 写入 download 100%，并记录 DOWNLOAD_QUERY_RESULT 操作审计。没有固定文件快照、租约或校验和。
- 可达交错：容量清理任务可在下载期间处理一个已超过两分钟保护期的 Ready 文件。它先读候选元数据并检查 heartbeat/gmtModified；下载随后刷新 heartbeat，但清理任务在重查与物理删除之间没有再次与下载互斥，仍可能 deleteFile。下载下一块读到已删除文件时 worker 返回失败而 HTTP 已开始，未必走本项的 null 分支；若物理文件在读取间缩短但仍存在，fileRead 在旧 offset 返回 null，本项的“100%+成功审计”分支确定可达。清理路径是否会在具体时序产生 EOF null 取决于删除/打开顺序，不把所有删除竞争都描述成假成功。
- 影响与边界：客户端可能得到短于 Content-Length 的响应，部分 HTTP 栈会报截断；平台自身却没有验证传输字节数，内部元数据与操作审计显示已下载完毕。该项需要文件在下载期间发生缩短（例如清理、外部存储变动或未完成产物）；静态代码不能证明普通稳定 Ready 文件会短读。若文件直接消失，worker 返回失败并由异常路径处理，不应混同。
- 建议：只对不可变且 Ready 的已发布文件提供下载；下载时保持文件快照/租约或持有一次稳定读取句柄。任何 readOffset<预期长度的 EOF 都应视为失败，不写 100%/成功审计；清理与活跃下载之间用租约或原子状态转换协调。审计需区分开始、完成和传输中断，并记录实际字节数。
- 回归验收：对 >256 KiB 文件在首块后缩短但保持存在、直接删除、慢速客户端与容量清理交错；断言响应、Content-Length、已发送字节、FileStatus、heartbeat 和审计一致。稳定完整文件对照验证，MySQL/PG 导出产物均覆盖。仅静态时序审查，未运行下载或删除。
- 依据：QueryEditorController.java:318-377；SidecarFileServiceImpl.java:174-195；ResultSetRServiceProvider.java:169-194；RemoteFileServiceImpl.java:82-113,147-245；DmExecFileMapper.xml:86-100。

## F-406 [P1 条件性预检低估] 多条 DML 仅部分行数估算成功时，汇总被标为完整估算并参与风险定级

- 执行链：SqlRowEstimator.estimate 逐条调用 estimateOneStatement，失败/不支持/超时返回 null；循环只累加非 null 的 stmtRows，并以 anyEstimated 表示“至少一条成功”，最后直接把它作为 EstimationResult.rowsEstimated。GovTicketV2ServiceImpl.runPrecheck 将该标志及部分总数写入 GroupResult；提交/重提时 assessRiskFromPrechecks 又只要 group.estimatedRows 非 null 就累加，完全不检查 rowsEstimated。GroupResult 字段注释却明确写“任一语句失败/不支持时 false”；.trellis 的 D3 降级契约也按单语句未知处理。
- 最小场景：同一组两条 MySQL DML，A 为可识别的一行字面 INSERT，估算为 1；B 是 EXPLAIN 不支持、失败或超时的可能大范围 UPDATE。估算器返回 estimatedRows=1、rowsEstimated=true，预检及持久化风险把 1 当作整个组的行数证据。即使 B 的其他规则没有命中，行数维度不会因为未知而提示缺失；如果 B 真正影响大量行，等级可能被压低。是否最终批准/执行仍受其他规则、权限和审批门禁约束，不能说必然低等级直达生产。
- 范围与区分：单组所有语句都未知时返回 null/false，单条成功时也正确；组内问题只在“至少一条成功且至少一条未知”。跨多个数据库组还有同根因聚合：assessRiskFromPrechecks 只要任一组 estimatedRows 非 null 就使用部分和，忽略其他组 rowsEstimated=false，即使每组内部各自正确标未知，总工单风险仍可把部分行数作为全量输入。perStatement 中保留了 B 的 null，可供 DML 分批路由回退使用，但该列表没有进入 GroupResult 的汇总展示，也没有阻止不完整总数用于风险定级。既有 F-339 是重提时旧行数未清，F-27 是超时资源泄漏，本项是正常返回对象的完整性标志与风险输入不一致。
- 建议：将“任意成功”和“全量成功”分成两个语义字段；只有全部相关 DML 均有估算时才把 rowsEstimated 置 true，并将部分和明确标注为下界（若需展示），不能当完整总量传给风险行数维度。若保留部分估算，风险评级应对未知语句采取独立的待人工核对/保守策略，且逐条未知原因可审计；不改变设计允许降级提交的决定。
- 回归验收：MySQL/PG 各覆盖多条全成功、全未知、成功+失败/超时/不支持、成功为 0 + 未知、顺序互换与不同表；再覆盖两个组分别有值/未知、两组部分未知及其顺序互换。断言 GroupResult、持久化 precheck_result、expected_affected_rows、riskLevel/impactScope 与页面提示都区分完整总数和部分下界。确认 DML 分批路由继续按 perStatement 的 null 走自己的回退，不因修复汇总而退化。使用隔离 DB/桩；本轮未运行 SQL、预检或审批。
- 依据：SqlRowEstimator.java:160-185,187-228,394-407；GovTicketV2CheckVO.java:47-51；GovTicketV2ServiceImpl.java:2050-2061,3350-3365,350-377,1475-1497；RiskAssessor.java:97-107；.trellis/tasks/09-17-sql-precheck-risk-levels/design.md:49-56。现有 RiskAssessorTest 的 null/0 用例不覆盖同组部分未知，定向检索未见对应 EstimationResult 混合场景测试。

## F-407 [P3 确认编辑器方言错配] v2 PostgreSQL 工单的 SQL 与回滚编辑器固定使用 MySQL 语言配置

- 执行链：GovTicketV2Create.vue 对每个所选 pair 的主 SQL TicketEditor、以及回滚 SQL TicketEditor 都固定传 data-source-type=MySQL。TicketEditor 将该 prop 作为 dsType 交给 resolveSqlEditorLanguage/getLanguage；getLanguage 对 MySQL 返回 mysql、对 PostgreSQL 返回 pgsql。配对 availablePairs 仅按启用状态及 PRE 端是否完整过滤，没有限制生产/预发数据源类型；DbPairVO 只带数据源 ID/名称/环境，不带 DataSourceType，页面无法从该列表得到每组的真实方言。
- 最小场景：有合法 PostgreSQL PROD_DML 配对的用户进入 v2 创建页，编辑 PostgreSQL UPDATE/DELETE 及回滚 SQL。Monaco 以 MySQL 语言模式而非 PostgreSQL 模式高亮；页面多组混合 MySQL/PG 时全部仍为 MySQL。当前 TicketEditor 调用 resolveSqlEditorLanguage 时没有传入额外语言能力，因此不把插件关键字资源的加载作为本项触发条件。该组件的语言 prop 只影响编辑器配置，本项不宣称后端 SQL 会被改写成 MySQL 或错误执行；执行解析与目标数据源由后端另行决定。
- 建议：配对 VO 暴露经过服务端确认的 PRE/PROD 数据源类型，主 SQL 编辑器按当前组目标 side 设置，回滚编辑器按其实际目标方言设置；多组方言不同时需明确一个回滚脚本是否可跨方言共用，不能盲目套首组类型。配对变化时让 Monaco model 语言同步切换，不清空草稿。
- 回归验收：MySQL 单组、PostgreSQL 单组、两种方言混合组以及切换/移除 pair；确认编辑器 languageId、关键字/注释/引号高亮与后端真正使用的 SQL 方言一致，草稿及预检/提交文本不变。回滚脚本目标不明确的混合组应有产品约束或提示。仅静态源码审查，未运行浏览器或 Monaco。
- 依据：frontend/src/views/ticket/components/GovTicketV2Create.vue:51-64,119-127,455-465,575-584；frontend/src/components/editor/TicketEditor.vue:10-40,68-81；frontend/src/utils/tools.js:8-19；DbPairServiceImpl.java:403-421；DbPairVO.java:27-47。

## F-408 [P2 确认预检展示失效] v2 工单 SQL 改动后仍展示旧预检通过与执行计划

- 执行链：GovTicketV2Create.handleCheck 将当前各 TicketEditor 的 SQL 发给 dbChangeV2Check，成功后把响应直接存入 checkResult；页面按 pairId 渲染 PASS/FAIL、语句、规则、GHOST/DML_BATCH 路由及分段计划。TicketEditor 使用 Monaco 保存编辑内容，但未 emit 内容变化；创建页只在 handleTypeChange 和 handleRemovePair 中清空 checkResult，selectedPairIds 的 watcher 也只维护 groupSqlMap。handleSubmit 直接读取编辑器当前 SQL 发给 submit，未将屏幕上展示的 checkResult 与当前文本/选择做版本绑定。
- 最小场景：选一个合法配对，输入 SQL A 并预检通过，页面显示 PASS 和 A 的执行计划；在编辑器把 A 改为 SQL B，不再点击预检。旧 PASS/计划持续显示；点提交时发送 B。服务端 submit 会对 B 重新跑权威预检，若 B 不合规则会拒绝，所以本项不是预检门禁绕过。若 B 也通过，页面此前展示的路由、风险和规则仍可能与最终提交的 B 不一致；新添配对时旧组结果也仍可显示。
- 异步边界：预检请求发出后继续编辑或移除配对，迟到成功响应仍直接覆盖 checkResult，没有请求快照/代次校验；页面可能在当前草稿上重新显示旧 SQL 的结果。重复点击被 checkLoading 挡住，但不能阻止编辑或选择变化。切换 ticketType 会立即清空一次，迟到响应仍可把旧类型的结果写回（渲染按 pairId，需有重合 ID 才显示到新选择）。
- 影响：提交人看到的 PASS、规则提示及“将分批/无锁变更”的执行形态预览不能证明当前草稿即将按该计划执行，容易形成错误人工确认。后端重新预检是有效的安全边界；最终落库结果须以 submit 的服务器结果为准。
- 建议：对预检请求冻结 ticketType、pairId 顺序及每组 SQL 摘要/版本；任一编辑、配对或类型变化立即将展示标记为过期，迟到响应仅在快照仍匹配时提交。若产品要求提交前必须让用户看过最终路由计划，提交应绑定一次服务端签发的预检版本或在权威重检结果变化时要求再次确认；不能只靠前端旧 PASS。
- 回归验收：A 预检通过→改成 B、A 预检中改 B、A 请求中移除/新增 pair、快速切换类型及重新预检；旧响应不得恢复有效 PASS，提交 B 时服务端仍重检并拒绝违规 SQL，最终展示/确认的计划与落库版本一致。覆盖 MySQL/PG 和混合组。仅静态审查，未运行浏览器或提交工单。
- 依据：frontend/src/views/ticket/components/GovTicketV2Create.vue:30-32,88-101,166-181,185-204,240-317,472-562；frontend/src/components/editor/TicketEditor.vue:42-69,95-116；GovTicketV2ServiceImpl.java:217-232,239-265。tests/frontend/governance/proddml_via_release.md 的预检→提交顺序测试未覆盖编辑后失效或迟到响应。

## F-409 [P1 条件性重复执行] v2 提交允许同一配对重复作为多个组，确认后分别派发相同目标 SQL

- 执行链：GovTicketV2SubmitFO.groups 只要求非空，GroupInput 只校验 sqlContent 非空，pairId 没有唯一性约束；GovTicketV2ServiceImpl.submit 对请求的每项分别 runPrecheck 并生成 GroupPrecheck，随后逐项 insert dm_ticket_db_stmt。元库表只对 ticket_id 建普通索引，没有 (ticket_id,pair_id) 唯一约束。ApprovalControlServiceImpl.dispatchV2GroupsOnConfirm 按 queryByTicketId 返回的每一行逐项派发；AutoExecServiceImpl.createGroupJob 的幂等键为各自 group.id，而非 pairId 或 SQL 指纹，所以重复配对形成两个不同执行体。
- 最小场景：具有 v2 工单提交权限的直接 API/自动化客户端向 submit 传两项相同 pairId 和相同合法 SQL，例如对同一生产库表的 INSERT。两项均可预检并分别落组；工单确认时分别创建/启动 job。同一 INSERT 第二次可能触发唯一键失败，若语句本身可重复则可能实际修改两次。事务开关、语句内容与数据库约束决定最终结果，不能断言每次都会双倍提交。普通创建页的多选控件通常只生成唯一 ID，本项限定直接请求或客户端协议错配。
- 边界：同一配对包含两组不同 SQL 是否属产品允许的分组模型尚需确认；当前源码/迁移注释称“一个映射库一行”，但即使允许重复目标，UI 与审批详情也应明确展示有序多次执行并要求用户确认，不能把其当成同一目标的单组。pairId 为空会在 primitive long 入参拆箱时失败，未发现持久化副作用，不与本项混同。与已有任务级重复回调/重试缺陷不同，本项在首次合法确认前便由请求结构创建两个执行组。
- 建议：若产品契约为每配对一组，在入库前原子校验 pairId 非空且全局唯一，并在元库对 (ticket_id,pair_id) 建最终唯一约束；历史重复行须先清点，数据库变更待 Flyway 流程恢复审查时实施。若允许重复配对，协议应引入明确组顺序与独立组标识、展示重复目标和执行次数，并避免用户以为只是一个映射库。这里仅提出后续修复方向，不改迁移或业务代码。
- 回归验收：单组、两个不同 pair、同 pair 相同/不同 SQL、MySQL/PG、DIRECT/VIA_RELEASE、预检/提交/确认及重提；拒绝策略下无工单/组/任务副作用，允许策略下审批展示与实际执行次数严格一致。使用隔离库，不在生产执行重复 DML。本轮仅静态审查，未调用提交或执行。
- 依据：GovTicketV2SubmitFO.java:42-67；GovTicketV2ServiceImpl.java:240-255,397-413；V202609110002__gov_ticket_v2.java:26,36-53（仅读当前历史定义，未修改或全面审查 Flyway）；DmTicketDbStmtMapper.xml:24-43；ApprovalControlServiceImpl.java:1667-1743；AutoExecServiceImpl.java:279-338；frontend/src/views/ticket/components/GovTicketV2Create.vue:45-64,275-287。

## F-410 [P1 条件性类型门禁缺口] v2 PROD_DML 只拒绝 DDL，已知非 DML 语句可按 DML 工单提交并执行

- 执行链：runPrecheck 对每条 SplitScript 只设置 stmtIsDdl/stmtIsDml；不属于两类的已知类型不拒绝。全组 changeType 若无 DDL 便落 DML（即使 hasDml=false）；PROD_DML 纯度检查仅在 hasDdl=true 时 FAIL。Step 3 的规则分析在规则插件未就绪、未配置规则或当前数据源无适用规则时返回空结果；此处不另行检查语句类型。提交时虽权威重跑同一 runPrecheck，仍采用相同分类逻辑。普通组 AutoExecServiceImpl 再按原 SQL 拆分并将每条文本建为执行任务，不对类型做 DML allowlist。
- 最小场景：具备 RDP_WORKER_ORDER_REQUEST 的调用者使用合法 PROD_DML 映射，直接 API 提交 MySQL CALL 或 PostgreSQL CALL/COPY FROM 等可被方言 parser 分类为 CALL_PROG_OBJ/DATA_IMPORT 的语句；这些类型既非 GovStmtSplitServiceImpl.isDmlType，也非 isDdlType。若数据源规则插件/规则没有另行拒绝、且底层数据库账号允许，该组可通过预检、进入生产审批，审批/确认后按普通自动执行任务运行。CALL 可在过程体中修改数据，COPY FROM 可导入数据；实际目标行为还取决于过程定义、文件/权限和数据库账号，不声称任意非 DML 语句都必然成功写库。
- 边界：这不是无需审批直接写生产；PROD_DML 的提交角色、配对状态、审批及执行权限仍在。风险在于“PROD_DML 只含 DML”的工单契约和基于 DML 分类的风险/回滚判断可被已知其他语句规避。同一 runPrecheck 还用于 PRE_DDL：其允许 DDL/DML 混合，却也不拒绝其他类型；一旦合法 PRE 配对的工单进入 WAIT_APPROVAL，GovAutoAdvanceServiceImpl 仅凭 ticketType=PRE_DDL 自动审批、自动确认并按组派发，不再按语句类型复验。因此在规则/底层账号允许时，CALL/导入等还可能经 PRE 工单自动执行；是否触及生产目标另受 F-152 的配对隔离条件约束，不在此泛化。F-40 是查询控制台配对预发 gate 的同类 allowlist 缺口，入口与执行链不同，不能把 F-40 的修复当成本项已修。
- 建议：runPrecheck 按每条语句的完整类型集合要求非空且全部属于 ticketType 的允许类型；PROD_DML 只接受明确的 INSERT/UPDATE/DELETE/MERGE，任何 CALL、导入、会话设置、UNSAFE、UNKNOWN 或混合类型均在规则引擎之前确定性拒绝。PRE_DDL 另明确 DDL/DML 的可执行集合，不能因未知类型默认归 DML。提交重检与 /check 使用相同服务端门禁。
- 回归验收：MySQL/PG 对纯 DML、DDL、CALL、DO/匿名块、COPY/LOAD、会话设置、SELECT、UNKNOWN、空类型以及单语句多类型集合做 PROD_DML 与 PRE_DDL 的 /check、/submit、自动推进矩阵；无规则插件、规则禁用/启用各测一组。非允许类型不得落工单、任务或触发远端执行；合法 DML 审批链和合法 PRE 自动推进不退化。使用隔离库与受控存储过程，未对生产执行。
- 依据：GovTicketV2ServiceImpl.java:1887-2050,240-255；GovStmtSplitServiceImpl.java:93-148（可对照该类的严格拒绝实现）；QueryAnalysisServiceImpl.java:117-149；SecRulesEngineImpl.java:63-92；GovAutoAdvanceServiceImpl.java:116-217；AutoExecServiceImpl.java:375-425；MySplitVisitor.java:773-819,1084-1086；PgSplitVisitor.java:812-861。设计见 .trellis/tasks/archive/2026-09/09-11-gov-ticket-v2/prd.md:8-16。静态执行链确认，未运行 parser/工单/数据库。

## F-411 [P2 确认部分保存] IM 机器人更新先持久化名称，后校验 webhook，失败请求仍留下名称修改

- 执行链：DmImController.update 先按当前 puid 查询机器人，再在无事务包装下调用 DmImServiceImpl.updateImById。服务方法先对非空 newDisplay 执行 updateDisplayByOwnerAndId，之后才对非空 newWebhookUrl 检查 http/https 前缀；不合法时抛 ErrorMessageException。两条 Mapper UPDATE 独立按 id 与 owner_uid 写库，服务/控制器均无 @Transactional，前一条已完成的写入不会因后一条校验异常撤销。
- 最小场景：持有 DM_IM_MANAGE 的同租户调用者对现有机器人直接 POST /devops/im/update，提交合法非空新名称和非法非空 webhook（如 ftp://...）。接口报“webhook URL 不支持”，但再次读取会看到新名称。若合法 URL 的第二条 Mapper 更新发生数据库错误，同样可能只保存名称。单独改名、未提供 URL 不涉及该交错；前端表单若提前拦截非法 URL，仍不能代替服务端 API 原子性。
- 影响与区分：失败响应不代表配置未变，管理员或自动化重试可能基于错误状态继续操作。此项是同一更新请求的原子性/校验顺序缺陷；F-360 的旧密钥被空值覆盖属于成功保存时的字段意图缺陷，F-361 属测试对象错配，互不替代。没有发现跨租户写入，Mapper 本身带 owner_uid 条件。
- 建议：在任何写入前完成全部输入校验，并使名称与 URL/密钥更新处于同一数据库事务；更适合合并为一次条件 UPDATE，同时明确 F-360 所需的秘密字段三态。只把异常改成成功响应不能修复部分保存。
- 回归验收：同一请求中名称+非法 URL、名称+合法 URL、仅名称、仅 URL、第二条写入故障和跨 owner ID；断言失败时两字段均保持原值，成功时两字段一致更新且只影响目标 owner。MySQL 元库隔离测试即可，消息供应商和目标 MySQL/PG 数据源不参与此路径。仅静态审查，未发接口请求或运行测试。
- 依据：DmImController.java:133-155；DmImServiceImpl.java:140-152；DmSysMessengerMapper.xml:80-100；DevopsImUpdateFO.java:24-32；前端 form.vue:219-247。定向检索 cgdm-console 测试未见 updateImById 用例；未改业务源码。

## F-412 [P2 条件性任意 HTML 缓存文件写入] 远端版本键未经路径约束即作为本地缓存文件名

- 执行链：VersionPromptController.detail 调 VersionPromptServiceImpl.detail；版本差异与发布说明从配置的 HTTPS 升级服务读取。loadRemoteRelease 将远端 ResMapData.data 的所有键/正文放进 detailMap，storeCache 对每个返回键调用 cacheReleaseNodeFile(version)，后者直接 new File(cacheDir, version + ".html")；没有校验版本键为单一文件名，也没有将解析后的路径限定在 cacheDir。FileUtils.write 在目标不存在时创建父目录，存在时覆写。loadLocalRelease 同样以差异接口提供的版本字符串组装路径并读取已有文件。
- 条件与最小场景：升级服务配置指向不可信/被接管端，或其 HTTPS 响应被上游错误数据污染；返回发布说明 map 键含 ../，例如 ../../outside，便把正文写到 releaseinfo 之外的可写路径（后缀固定为 .html）。即使差异列表只有正常版本，发布说明 map 中额外的恶意键也会被 storeCache 遍历写入；不需要该键存在于请求列表。实际可覆盖位置受进程文件权限、目录结构和 .html 后缀限制。不宣称普通登录用户可直接控制该远端响应，也不宣称可覆盖任意扩展名或执行代码。
- 影响：远端发布内容从显示数据越界成应用主机文件写入/覆写；若可写位置被其他组件读取，还可能放大为持久内容投毒。前端 home/index.vue 使用 v-html 渲染返回正文，远端 HTML 信任与 CSP/脚本执行需要另做浏览器验证，此项最低确认结论仅为服务端缓存路径越界。check() 固定返回 false，因此不会自动弹窗；用户手动点“检查版本”仍会调用 detail，不影响该入口可达。
- 建议：只接受严格版本号格式或将版本键哈希化为安全文件名；缓存读写均用规范化 Path 并验证位于专用目录内，且只存储本次请求/差异列表明确允许的版本键。远端正文应按展示需求做 HTML 清理、长度限制和可信源策略；缓存更新应采用临时文件与原子替换。
- 回归验收：离线桩提供正常版本、../、绝对路径、嵌套分隔符、超长版本、map 额外键以及发布说明接口异常；核对专用缓存目录之外无文件变化，合法版本可读取，异常响应不污染已有缓存。检查前端 HTML 安全策略时用隔离浏览器，不调用真实升级服务。仅静态执行链确认，未发送网络请求或写目标文件。
- 依据：VersionPromptController.java:43-55；VersionPromptServiceImpl.java:51-56,65-73,89-105,123-149,156-189；FileUtils.java:265-268,530-547；frontend/src/views/home/index.vue:17,29,74-77,233-250。定向检索 cgdm-console 测试未见 VersionPromptServiceImpl 专项用例。

## F-413 [P2 确认资源泄漏] 未登录请求获取受保护插件资源时，控制器在打开流后直接返回 401

- 执行链：ResourceController.fetch 以 Ignore 策略允许请求进入，先构造 ResourceRequest 再调用 resourceService.getResource。DefaultPluginResourceModel.load 对 isCache=true 的资源从缓存文件 Files.newInputStream，或首次从插件资源流复制到缓存后再 Files.newInputStream；随后 ResourceController 才判断 resourceData.loginRequired 与 isLoggedIn。不满足登录时直接 ResponseEntity.status(401).build()，未关闭刚打开的 InputStream，也未交给响应体由 Spring 关闭。
- 可达资源：MySQL 的 MyEditorResourceSpi.findResource 对 editor/keywords 返回 ClasspathResourceObject(..., true, true)，即缓存且需登录；其他数据库关键词资源也有相同构造。无会话 GET /resource/fetch?resource=editor/MySQL@keywords（实际模块名按注册名解析）可多次触发 401 分支。首个请求可能创建缓存，其后每个请求仍打开新文件流；插件未加载或路由名不匹配时会返回 404，不触发本项。具体文件描述符耗尽速度受 JVM/系统资源回收影响，不声称一次请求必然耗尽。
- 影响：拒绝访问路径缺少确定性资源释放，重复匿名请求可能累积文件描述符或插件流，影响 Console 正常资源、日志及数据库连接。资源内容没有通过 401 返回给请求方，本项不报未授权读取。对于非缓存的需登录 ResourceObject，同样会在判断前打开流；现有确认样例以 MySQL 关键词缓存流为准。
- 建议：在打开资源流前完成登录要求判断，或将资源元数据探测与打开流分离；所有拒绝、无效 Content-Type、异常响应分支均用 try/finally 关闭已取得的流，正常 200 路径由响应流生命周期接管。不能以依赖 GC 回收作为释放策略。
- 回归验收：无会话和有效会话分别反复请求 MySQL/PG 需登录关键词资源、首次缓存不存在/已存在、插件返回非缓存流、无效资源、MIME 解析异常；计数流 close 次数及进程文件描述符，401/错误分支无泄漏，200 可完整读取并最终关闭。离线插件桩/本地缓存测试，不需连接目标数据库。仅静态审查，未发 HTTP 请求。
- 依据：ResourceController.java:65-91；JwtManager.java:72-98；PluginResourceServiceImpl.java:27-37；DefaultPluginResourceModel.java:84-110；ClasspathResourceObject.java:25-63；MyEditorResourceSpi.java:42-56；PgEditorResourceSpi.java:49-56；ResourceRoute.java:35-72。未运行服务、压力测试或修改源码。

## F-414 [P3 确认预览定位错误] SQL 附件单行空白页被误判为越界并跳转到文件最后一页

- 执行链：ResourceController.previewSqlFile 校验 FO 的 lineCount 最小为 1，UploadService4SqlFileImpl.preview 通过 LocalFileService.consumeEditing 按 UID 读取文件，SqlFilePreviewReader.readLines 统计 returnedLines 与 totalLines 并拼接 content。read 在 content.isEmpty() 且 totalLines>0 时认定请求超出文件范围，改为最后一页读取；但当请求页恰好只有一个合法空行时，returnedLines=1、content="" 也满足该条件。判断没有使用 returnedLines 或 requestedStartLine 与 totalLines 的关系。
- 最小场景：UTF-8 SQL 文件第一行为真正空行，后面至少有一行 SQL；合法请求 startLine=1,lineCount=1。首次 readLines 返回 totalLines>=2、returnedLines=1、content 空，随后 lastPageStart=totalLines，最终响应 startLine 变成最后一行并返回其 SQL，用户请求的第 1 行不可见。前端附件模式以可视行数作 lineCount，并在收到响应后用返回 startLine 改写滚动位置；普通足够高的编辑器一次读多行时不会因单个空行触发，故影响限定单行页或类似只返回单个空行的页面。
- 影响：预览位置与实际文件行号错配，滚动/定位可能突然跳末尾；没有证据表明存储的附件内容或最终执行 SQL 被修改。已有 F-113 是长行截断的复制/下载保真问题，本项是空页与越界状态混淆。
- 建议：仅在 returnedLines==0 且请求起始行超过 totalLines 时回退到末页；空白内容不能代表没有返回行。返回值保留准确 startLine/totalLines/eof。
- 回归验收：首行、中间和末尾空行；lineCount=1 与多行；有效空白页、起点刚好越界和远超末尾；含 CRLF/LF 的上传预览。断言空白页仍返回请求的起始行，越界请求才回退，前端滚动条与 Monaco 行号一致。MySQL/PG SQL 文本共用预览器，离线临时附件即可测试；本轮未运行接口、浏览器或测试。
- 依据：ResourceController.java:154-160；SqlFilePreviewFO.java:16-22；UploadService4SqlFileImpl.java:78-89；SqlFilePreviewReader.java:21-32,35-58；frontend/src/views/ticket/ticket.vue:48-66,197-199,389-416。定向检索 cgdm-console 测试未见 SqlFilePreviewReader 专项用例。

## F-415 [P2 确认配置完整性缺口] 数据源新增/更新接受不存在的环境 ID，旧版 SQL 工单创建随后空指针失败

- 保存链：DsConfigSubmitFO.envId 为可空 Long，没有归属/存在性校验；DmDsController.addDs 检查可选 clusterId，updateDs 检查 dsId 归属和可选 clusterId，但两者都不校验 fo.envId。DmDsWebServiceImpl.resolveSubmitEntity 将其设为 dsEnvId；persistAddDs 直接插入，persistUpdateDs 直接写回 updateDO.dsEnvId。DmDsConfigServiceImpl.fetchDsConfigFromNotExist/genDsConfig 仅转换数据源连接配置，不检查环境对象。已读 dm_ds 表定义的 ds_env_id 可空，未见指向环境表的外键；当前列表的环境名称也是另按 ownerUid+envIds 查询填充，不会替代写入前验证。
- 最小场景：有数据源管理权限的直接 API/自动化调用者对合法 MySQL 或 PostgreSQL 连接配置提交一个不存在的正数 envId。若其他连接字段满足插件要求，数据源仍可保存并持有该 ID；既有数据源也可通过 updateDs 被移入不存在环境。随后旧版 SQL 工单 createSqlTicketInTransaction 经 parseLevels 取该数据源，queryByEnvID(puid, dsDO.dsEnvId) 得到 null。无显式工单环境参数时 querySqlTicketInfoParam 默认返回内部审批配置，流程继续，最终 ticket.setEnvName(envDO.getEnvName()) 抛 NullPointerException；此前若规则/权限/连接检查先失败则不会到该行。工单事务会回滚，不能据此声称已提交或执行 SQL。
- 边界与影响：正常 UI 只提供可选环境列表，通常不会提交任意 ID；问题位于服务端直接请求和配置变更后的数据一致性。这里没有证明可借他人环境 ID 读取或执行其数据源，也不把默认单主账号部署泛化为跨租户越权。除工单外，依赖有效环境元数据的页面、规则和分组可能出现不可用或语义错配，需分别验证，不列为已确认结果。
- 正常并发扩展：RdpDsEnvServiceImpl.deleteDsEnv 先以 listByDsEnvId 检查无数据源，再删环境行；数据源 addDs/updateDs 没有查询并锁定该环境，元库表也未见环境外键。管理员删除当前无绑定的环境，与另一个管理员将数据源绑定到该环境并发时，删除事务先查到空、保存随后落库、删除再提交，可产生同样的孤儿 dsEnvId；不需要直接提交伪造 ID。具体隔离级别和时序需隔离 MySQL 用屏障实测，静态代码确认缺少共同的串行化约束。与 F-416 的“无数据源环境删除后参数残留”不同，本项是数据源环境引用完整性。
- 建议：新增/更新时以当前主账号验证 envId 非空且存在，并确保环境与数据源 owner 一致；若产品允许无环境数据源，则显式定义该状态可使用的功能边界，避免在工单链无条件解引用。迁移历史脏数据前先清点引用；数据库约束属于后续 Flyway 范围，本轮不审迁移实施。
- 回归验收：MySQL/PG 新增和更新分别使用当前账号有效 envId、不存在 ID、其他账号 ID（隔离多主账号部署）和 null；另用屏障交错环境删除与绑定新增/更新。失败场景不落库/不改变旧绑定，成功场景列表、预检、旧版工单与 v2 工单均引用同一环境；并发结束不得留下已删除环境的有效数据源引用。已有脏数据时返回明确业务错误，工单事务无部分副作用。使用隔离元库/目标库，不在生产创建数据源或工单；本轮未运行接口或数据库。
- 依据：DsConfigSubmitFO.java:26-38；DmDsController.java:181-197,271-298；DmDsWebServiceImpl.java:305-349,351-401,482-502,536-551；DmDsConfigServiceImpl.java:444-457,594-607；ApprovalControlServiceImpl.java:1007-1028,1130-1135；DmSysEnvMapper.xml:130-139；DmDsDO.java:35-65。仅读当前历史建表定义的 ds_env_id 可空性，未审 Flyway 迁移流程。

## F-416 [P2 确认环境配置残留] 删除无数据源的环境不会清理其审批/规则参数及外部模板订阅

- 删除链：EnvController.delete 在当前 puid 下查询环境后调用 RdpDsEnvServiceImpl.deleteDsEnv；服务只用 listByDsEnvId 检查是否有绑定数据源，随后直接通过 DmSysEnvMapper.deleteDsEnv 删除环境行。没有在同一事务清理 dm_sys_env_param 的 env_id 参数行，也没有调用 DmEnvParamServiceImpl.unbindEnvParam/processTicketEnvParam。参数表当前定义仅自身主键、无环境外键；其 mapper 的 queryByUid 仍可读孤儿行，但 listEnvParamOpen 先遍历现存环境再挂参数，所以普通环境配置列表不再显示这些行。
- 最小正常场景：当前租户创建环境 E，配置 SQL/变更/授权审批参数为飞书模板 T 或绑定安全规则，但未绑定任何数据源；管理员删除 E，绑定数据源检查通过，环境行被删除。E 的参数仍留在元库；飞书 useTemplate 的退订只在显式 bind/unbind 参数时触发，删除环境不会执行，故 T 的外部订阅可能继续占用并接收该模板事件。若 T 仍被其他环境或在途实例使用，不能为了清理 E 而全局退订；F-356 已记录共享订阅引用计数缺口，本项是环境删除根本没有进入参数/订阅清理链。
- 影响与边界：确认的是元库孤儿配置和远端订阅生命周期失配，不声称现存环境列表会直接展示残留配置，也不声称删除 E 会取消远端审批实例。重新创建同名环境通常获得新 ID，旧参数不会自然重新绑定；真实飞书事件投递和租户成本影响需离线/授权集成验证。若环境已有数据源，当前服务会拒绝删除，本项限定无数据源环境。
- 建议：环境删除时在租户边界内清点参数、规则和外部模板引用，先确定共享/在途订阅策略，再以可重试对账流程协调远端订阅和元库删除；本地环境/参数删除应事务化。避免简单逐条 unsubscribe 破坏其他环境，须与 F-356 的引用契约统一。
- 回归验收：无参数环境、仅普通规则参数、单独外部审批模板、两个环境共享 T、T 有在途审批、删除时远端失败/元库失败、重复删除及并发绑定参数；断言本地不留孤儿行、其他环境不失订阅、需要保留的在途回调仍可同步。MySQL 元库隔离测试及飞书 SPI 桩；不连接真实生产审批。本轮仅静态只读审查。
- 依据：EnvController.java:127-141；RdpDsEnvServiceImpl.java:70-82；DmSysEnvMapper.xml:97-105；DmSysEnvParamMapper.xml:77-89；DmEnvParamServiceImpl.java:81-133,153-217；FeishuApprovalProviderSpi.java:233-243。当前历史参数表定义见 V202605070007__dm_order.java:104-116（仅核结构，未审 Flyway 流程）。

## F-417 [P2 条件性同名环境重复] 环境新增/改名仅先查同名，没有元库唯一约束

- 执行链：EnvController.add/update 要求 RDP_ENV_MANAGE；RdpDsEnvServiceImpl.addEnvDs 在事务内先 queryByEnvName(puid,name)，为空后 insert；updateDsEnv 先按 owner/id 查原行、再按 owner/name 查目标名，未命中后 updateDsEnv。查询没有锁定名称范围，当前 dm_sys_env 表的 owner_uid 只是普通索引、env_name 没有 (owner_uid,env_name) 唯一约束。MyBatis queryByEnvName 以 LIMIT 1 返回，重复名称一旦形成会只选其中一行。
- 最小并发场景：两个有权限的管理请求同时为同一主账号新增名称 E，均在另一事务插入前读到无 E，然后分别插入成功；或者两个不同现存环境并发改名为 E，均在更新前通过同名检查。最终一个主账号下存在两个 E，列表、按名选择和后续人工配置关联可产生歧义。实际交错需隔离 MySQL 双事务屏障验证；普通串行重复请求会被应用层检查拒绝，不把它写成单请求必现。
- 影响与边界：环境 ID 仍不同，当前已读数据源绑定主要按 ID，不宣称直接执行错误目标数据库；但依赖名称选择/展示/导入的流程可能选错对象，需进一步逐入口确认。此项是同名唯一性竞争，与 F-415 的无效环境 ID 及 F-416 的删除残留不同。
- 建议：在明确大小写/空格归一化的名称契约后，以元库 (owner_uid, normalized_name) 唯一约束作为最终保障，服务层把重复键映射为既有业务错误；历史重复名称先清点和决定合并策略。结构变更属于后续 Flyway 改造，本轮不实施或审查迁移流程。
- 回归验收：同主账号双新增同名、不同环境并发改名同名、大小写/前后空格、不同主账号同名、正常串行新增/更新；断言同主账号最多一个规范化名称，失败请求无半更新，其他主账号可按产品规则独立命名。使用隔离 MySQL 元库并发测试，未运行任何写接口。
- 依据：EnvController.java:95-125；RdpDsEnvServiceImpl.java:61-69,84-108；DmSysEnvMapper.xml:112-139；当前结构定义 V202605070001__init_sql.java:360-370（仅读唯一性现状），后续相关脚本定向检索未见为该表新增唯一索引。仅静态检查。

## F-418 [P3 确认前后端权限错配] 环境页向仅有环境权限的用户显示不可成功保存的规则和审批配置操作

- 契约：/env 侧栏由 CAT_RDP_ENV 控制，前端 env.vue 仅给新增/编辑/删除环境按钮加 RDP_ENV_MANAGE 判断；查询规则集、脱敏规则集、三类审批模板的“配置/禁用”按钮和 SQL 限制开关没有按 DM_DS_MANAGE 隐藏或禁用。它们分别调用 envparam/bindEnvParam、unbindEnvParam；后端 DmEnvParamController 两个写入口均要求 DM_DS_MANAGE。角色定义中 RDP_ENV_MANAGE 只包含 RDP_ENV_READ，DM_DS_MANAGE 位于独立的 CAT_DM_DS 且只包含 DM_DS_READ，没有从前者到后者的声明式包含关系。
- 最小场景：子账号被授予 RDP_ENV_READ 或 RDP_ENV_MANAGE，但没有 DM_DS_MANAGE；可进入环境页并看到配置按钮/开关。点击后请求被后端拒绝，前端只能回滚或显示通用失败。具有两类权限的主账号/DBA 用户不触发此问题；后端鉴权仍有效，本项不报权限绕过。
- 影响：页面暗示该角色可配置安全规则、审批流程和环境 SQL 执行策略，但实际操作失败；只读人员也能打开编辑弹窗，增加误操作与支持成本。按实际产品授权模型若确实要求 DM_DS_MANAGE，页面应让这些控件只对该权限可见；若希望 RDP_ENV_MANAGE 独立管理环境参数，则需由产品明确并同步后端授权，不应仅前端放开。
- 回归验收：RDP_ENV_READ、RDP_ENV_MANAGE、DM_DS_MANAGE、两者兼有和无环境分类权限的子账号各进入 /env；对规则、脱敏、工单模板及 SQL 限制分别核可见性/可操作性，并断言直接 API 请求仍由服务端正确拒绝。仅静态前后端检查，未登录浏览器、修改角色或发送配置请求。
- 依据：frontend/src/utils/buildSidebarMenu.js:27-35；frontend/src/router/system.js:225-233；frontend/src/views/system/env.vue:35-229,392-423,665-691,700-801,932-974；DmEnvParamController.java:86-109；SecRoleAuthLabel.java:44-50,159-160。未改前端源码或测试文档。

## F-419 [P3 确认搜索无效] 环境页搜索框传入名称，但列表接口忽略该条件且前端不再筛选

- 执行链：frontend/src/views/system/env.vue 的搜索框绑定 envSearch，查询按钮/回车调用 listEnv('init')；listEnv 把 {envName: envSearch} 作为参数传给 dmEnvParamListEnvParamForSec。后端 DmEnvParamController.listEnvParamForSec 无请求 FO/搜索参数，只按会话 puid、uid 调 listEnvParamOpen；该服务从 envMapper.queryListByUid(puid) 取得所有环境，逐个构造 VO。前端收到后直接把 res.data 赋给 envList、total 并 slice 分页，未按 envSearch 过滤。
- 最小场景：当前租户至少有两个名称不同的环境；在搜索框输入只匹配其中一个名称并点击查询，返回列表和总数仍为全部环境。清空搜索同样返回全部，所以只有含过滤文本时显现；不会改变任何配置，也不涉及租户越权，后端仍按 puid 查询。
- 建议：明确按包含匹配还是前缀匹配的产品契约。可由服务端接受显式查询 FO 并在 owner 过滤下筛选，也可在当前全量加载模型里对 envList 做前端过滤，但分页 total 必须基于同一过滤集合；不能仅把请求字段传过去当作已生效。
- 回归验收：空查询、唯一命中、无命中、大小写/Unicode、前后空格、多页边界；查询后列表与总数一致，删除/新增返回列表时保留或清除筛选按产品契约确定。只读浏览器测试及隔离数据；本轮未运行页面或接口。
- 依据：frontend/src/views/system/env.vue:7-19,545-571；frontend/src/services/http/api/envParam.js:1-7；DmEnvParamController.java:76-84；DmEnvParamServiceImpl.java:138-169；DmSysEnvMapper.xml:56-65。与 F-418 权限展示错配独立。

## F-420 [P1 条件性持久化脚本注入] 审批配置确认弹窗将环境名/模板名直接拼为 HTML

- 输入到渲染：EnvController.add/update 接收 AddDsEnvFO/UpdateDsEnvFO.envName，仅 @NotBlank，没有 HTML 安全约束；RdpDsEnvServiceImpl 原样写入 dm_sys_env。环境参数列表把 envDO.envName 回传前端。frontend/src/views/system/env.vue 的 handleBindTicket 将 this.currentEnv.envName 与 data.templateName 直接插入含 b/br 标签的 title 字符串，再作为 this.$Modal.confirm 的 content。安装的 View UI Plus 1.3.19 源码 confirm.js 用 h('div',{innerHTML:this.body}) 渲染 content，没有转义或清理。因此合法长度内的 HTML 属性事件等输入会被浏览器按标记解析；普通表格中的 Vue 插值是转义的，不受同一 sink 影响。
- 最小条件场景：具有 RDP_ENV_MANAGE 的用户创建或改名环境为含短 HTML 事件属性的名称；具备 DM_DS_MANAGE 的另一用户在该环境配置 SQL/变更/权限工单审批，选择模板/禁用并点确认，弹窗渲染时事件可在该用户同源页面执行。两权限在角色定义中没有包含关系，因此可构造低一类环境管理者影响更高权限审批配置者的角色组合。模板名若由外部 Provider 返回并进入 templateList，也走同一拼接；其输入控制边界需另核，不作为本项最低确认条件。实际浏览器事件执行与 CSP 需隔离验证，不宣称已在真实页面复现。
- 影响与边界：这是授权用户可存储内容触发的条件性同源脚本执行，不是匿名任意请求；攻击者需有环境管理权限，受害者需打开特定审批配置确认弹窗。项目其他 XSS/主 JWT 可读风险见已有相关条目，但本项不以窃取凭据为必然结果。后端权限拒绝不会阻止弹窗在发送 bindEnvParam 请求前渲染恶意 HTML。
- 建议：将动态环境名/模板名作为文本节点交给安全的 render/VNode，固定强调标签用静态结构；若必须接受 HTML，采用严格白名单清理并避免事件属性/危险 URL。不要依赖对环境名禁止尖括号作为唯一安全边界，其他入口也须保留正确文本/富文本契约。
- 回归验收：普通名称、含 < > & 引号、短事件属性、模板名带 HTML、不同 RDP_ENV_MANAGE/DM_DS_MANAGE 角色组合；隔离浏览器中确认弹窗显示字面文本、无任意事件执行，提交的环境 ID/审批配置不变。并检查 CSP 策略及安全日志；不对生产注入测试载荷。本轮仅静态源码及本地依赖检查，未运行浏览器、创建环境或修改源码。
- 依据：AddDsEnvFO.java:25-37；UpdateDsEnvFO.java:26-38；EnvController.java:95-125；RdpDsEnvServiceImpl.java:61-69,84-108；DmEnvParamServiceImpl.java:138-155；frontend/src/views/system/env.vue:930-970；frontend/node_modules/view-ui-plus/src/components/modal/confirm.js:55-66（本地安装版本）；SecRoleAuthLabel.java:44-50,159-160。

## F-421 [P1 条件性审批配置不确定] 首次并发绑定同一环境参数可插入重复业务键，读取无确定顺序

- 写入链：DmEnvParamServiceImpl.bindEnvParam 先用 queryByParamKey(ownerUid,paramKey,envId) 查一行；没有查到就调用 processTicketEnvParam，再以 BaseMapper.insert 插入。服务无事务/互斥锁。当前 dm_sys_env_param 结构只有 id 主键，没有 (primary_uid,env_id,config_key) 唯一约束；Mapper 的 queryByParamKey 使用 LIMIT 1 但没有 ORDER BY，queryByUid 用于 listEnvParamOpen 时也没有指定顺序。
- 最小交错：同主账号同环境的两个有 DM_DS_MANAGE 权限管理员，首次分别把 SQL_TICKET_INFO 绑定为外部模板 T/U；两个请求都在对方插入前读到无配置，各自调用外部 useTemplate（飞书为 subscribe）并插入一行，均可能返回成功。此后按键查询只任取一行作为实际审批配置，环境页遍历两行并反复覆盖 VO 的 sqlTicketInfo，最终显示项依赖查询顺序。页面展示的 T/U 与真正提单读取的 T/U 不保证一致。若规则或 DM_ALLOW_ALL_STATEMENTS 键发生同类并发，最终策略也会不稳定；具体后果需按每个消费入口核实。
- 边界与区分：串行首次绑定在第二次查询时通常走更新，不触发重复插入；若两个请求都改已有行，则是后写覆盖而非本项。F-356 是解绑共享飞书模板造成全局退订，本项是业务键不唯一并可能同时订阅两个模板；不能用解决订阅引用计数替代元库唯一性。没有证据证明审批会绕过，风险在于实际模板与管理员确认展示不确定。
- 建议：先清点/合并历史重复键，再以元库复合唯一约束及原子 upsert 保证每个租户环境键唯一；需要外部副作用的审批模板变更应在确定胜出的持久化版本后做可重试对账，并在响应中返回生效版本。结构迁移属于后续 Flyway 工作，本轮不实施。
- 回归验收：同环境同键双首次 T/U、同键重复 T、不同环境/不同主账号同键、已有行双更新、绑定与解绑并发、远端订阅失败及元库写失败；每个业务键最终恰一条且前端展示、预检/提单使用和远端订阅需求一致。隔离 MySQL 元库与飞书 SPI 桩做双事务屏障测试，目标 MySQL/PG 工单分别检查配置消费；本轮未运行接口、审批或数据库。
- 依据：DmEnvParamServiceImpl.java:65-104,135-187,250-268；DmSysEnvParamMapper.xml:35-60,77-86；DmEnvParamController.java:86-104；当前表定义 V202605070007__dm_order.java:104-116（仅核唯一性现状）；FeishuApprovalProviderSpi.java:233-243。仅静态检查。

## F-422 [P2 确认租户环境页阻断] 规则集参数写入不验数字，列表读取直接解析导致全量失败

- 执行链：DmEnvParamController.bindEnvParam 仅要求 DM_DS_MANAGE 和 @Valid DmBindEnvParamFO；FO 对 paramKey/paramValue 只做 @NotBlank，envId 为 primitive long。DmEnvParamServiceImpl.bindEnvParam 对非审批键不做值结构校验，直接插入或更新 dm_sys_env_param。listEnvParamOpen 按 puid 拉取所有参数和环境，对 DM_BIND_CHECK_SPEC、DM_BIND_SENSITIVE_SPEC 调 processCheckSpec/processSensitiveSpec；两者在任何缺失规则降级前直接 Long.parseLong(configValue)，未捕获 NumberFormatException。控制器一次返回整个列表，没有逐环境错误隔离。
- 最小场景：有 DM_DS_MANAGE 的直接 API/自动化客户端对一个当前租户环境提交 paramKey=check_spec_id 或 sensitive_spec_id，paramValue=非数字非空字符串。写入可成功；之后任一同租户用户打开 /env，listEnvParamForSec 遍历到该环境即抛异常，整个环境列表/配置页加载失败。正常 UI 从规则集列表选择数值 ID，通常不会产生此值；该问题也可由历史脏数据或错误导入触发。是否另有统一异常处理把它映射成 500/业务错误需运行确认，但当前方法无法返回完整环境 VO 已由代码确定。
- 影响与边界：具有配置写权限的人可使该主账号的环境配置入口不可用；不是普通无权用户可调用写接口，也没有证据表明查询 SQL 必然绕过脱敏或规则。缺失/已删除但仍为数字的规则 ID 会被列表标 invalid，属于已有降级分支，不与非数字解析异常混同。
- 建议：写入边界对已知 paramKey 做类型/范围/对象归属校验，并对未知键采用明确策略；读取历史坏值时返回可定位的 invalid 配置状态或受控错误，不让一条坏参数阻断整个租户列表。规则执行端也应明确坏配置 fail-closed 与审计语义，不能只修页面。
- 回归验收：QUERY/SENSITIVE 键的合法 ID、无效但数字 ID、非数字、负数、超出 long、空值；绑定、重复更新、列表、预检和脱敏配置分别断言稳定错误/降级且租户其他环境可查看。MySQL/PG 数据源环境共用此元库配置；使用隔离元库，未运行写接口或数据库。
- 依据：DmBindEnvParamFO.java:26-37；DmEnvParamController.java:76-103；DmEnvParamServiceImpl.java:65-89,135-187,189-224；frontend/src/views/system/env.vue:545-571,700-801；DmSysEnvParamMapper.xml:46-60,77-86。仅静态检查。
- 2026-10-24 执行侧扩展（同一坏值根因，不另编号）：SecRulesServiceImpl.resolveBoundSpec 对 abc 这种非数字值返回 DANGLING，查询分析期的脱敏配置会拒绝该状态；但 NumberUtils.isNumber 是宽泛的数值语法判断，也接受小数、指数、十六进制及超 long 范围的数字形式，随后 Long.parseLong 仍抛 NumberFormatException。故不能把“所有坏值均优雅 fail-closed”当成既成结论。SQL 规则检查侧 SecRulesEngineImpl.openQueryCheck 在规则无效或 queryRuleList 为空时返回 Disabled；对只有 check_spec_id 坏值且脱敏链未绑定的情况，规则检查是否被静默跳过应结合该数据源的分析/执行入口与产品策略做隔离回归。普通页面阻断结论不变；未运行服务或数据库。

## F-423 [P2 确认安全配置状态误示] 已禁用但仍绑定的规则集在环境页继续显示已启用

- 执行链：DmSecRulesController.specConfig 在绑定存在且 force=true 时允许禁用规则集；CheckRulesServiceImpl.configStatus 只更新 enable，不解除环境绑定。DmEnvParamServiceImpl.processCheckSpec/processSensitiveSpec 查询规则集后只检查对象非 null，便返回 openSec=true、默认 invalid=false，完全不读 specDO.enable。DmSecSpecMapper.queryByIdAndUid 也没有 enable 过滤。环境页 env.vue 对 openSec=true 且 invalid=false 显示“已启用”，只有不存在的 ID 才显示失效。
- 最小正常场景：将有效 SENSITIVE 规则集 S 绑定到环境 E，随后通过规则管理确认强制禁用 S，再刷新环境页。S 的记录仍存在，页面仍显示脱敏已启用；而执行侧 SecRulesServiceImpl.resolveBoundSpec 明确把 !specDO.isEnable() 认定为 DANGLING。没有有效旧规则回退时，普通非 root 新查询的 configMasking 会拒绝；有有效旧规则回退时，实际采用的可能是旧规则而非页面所示 S。QUERY 规则集的同款展示也忽略 enable，但其后续执行语义需单独测试，不声称所有此类请求都会放行。
- 影响与边界：管理员从环境页无法识别已禁用策略，看到的是虚假的安全生效状态，并且页面提供的是“禁用”操作而非失效配置重选入口。该缺陷不等于脱敏全面失效或权限绕过；F-329 另行覆盖缓存读侧 DANGLING 被折叠为空策略的问题。这里没有依赖恶意输入、并发或数据库脏数据。
- 建议：环境展示区分绑定、启用、失效及实际回退生效策略，至少让被禁用规则集标为失效并提供重选/修复操作。列表解析和执行侧应共用一致的有效性契约，但不要把合法零规则策略或明确未绑定误判为异常。
- 回归验收：QUERY/SENSITIVE 分别测试正常启用、绑定后强制禁用、重新启用、删除、有效旧规则回退、无回退及合法零规则；刷新环境页核对状态、名称与可操作入口，再对 MySQL/PG 新查询核对实际拒绝或生效策略。单独测试缓存读取的既有 F-329，不以页面正确替代出口安全验收。仅静态审查，未修改规则配置、执行 SQL 或运行浏览器。
- 依据：DmSecRulesController.java:151-178；CheckRulesServiceImpl.java:356-361；DmEnvParamServiceImpl.java:189-224；DmSecSpecMapper.xml:44-54；DmEnvParamSecDesVO.java:28-36；frontend/src/views/system/env.vue:35-100,703-732；SecRulesServiceImpl.java:229-245；QueryAnalysisServiceImpl.java:351-370。

## F-424 [P2 确认规则类型契约缺口] 环境可绑定错误类型规则集，执行解析仍认定有效并可能停止脱敏

- 契约与入口：.trellis/spec/backend/desensitization-rules.md §2–3 明确规则集按 QUERY/SENSITIVE 分型，新 sensitive_spec_id 应指向启用的 SENSITIVE 规则集，同时保留旧 check_spec_id 的混合规则回退。规则条目保存的 saveSpecRules 会验证规则与规则集的 kind 一致，但环境 bindEnvParam 只校验参数非空、直接保存 ID，不核规则集的 kind。普通 env.vue 通过 ruleKind 筛选下拉列表，直接 API/自动化客户端仍能错绑。
- 最小场景：管理员具有 DM_DS_MANAGE，把同租户已启用的纯 QUERY 规则集 Q 的 ID 写入环境 sensitive_spec_id（可覆盖原有效脱敏绑定）。SecRulesServiceImpl.resolveBoundSpec 只核 ID、owner、存在及 enable，返回 VALID(Q)，完全不比较 paramKey 与 Q.ruleKind。后续 senSpec 非 null，因此只从 Q 取 SENSITIVE referer，不再尝试旧 check_spec_id 的回退；纯 QUERY 集合取不到脱敏条目。新查询 configMasking 的 DANGLING 拒绝不会触发，hasSensitiveRules=false；worker 获取的 SensitiveConfig 为 null，begin 置 SEN_KEY_SKIP，processRow 原样返回数据。条件为查询本身授权通过、其他规则不阻断、插件及目标连接可用，不能声称任意 SQL 都执行成功。
- 2026-10-24 前端可达性补充：不必直接构造 API 请求。env.vue 的 handleSwitchSpecChange 在等待 listSpec 时立即更新共享 currentEnv/currentSpecKind；弹窗在请求返回前尚未打开，用户可先点击环境 A 的 QUERY“配置”，再点击环境 B 的 SENSITIVE“配置”。B 请求先返回时弹窗显示 SENSITIVE 列表，A 的 QUERY 响应迟到又无条件覆盖共享 specList、specData.check_spec_id 并维持弹窗打开；currentEnv/currentSpecKind 仍是 B/SENSITIVE。此时确认调用 handleBindSpec 按当前 B 的 sensitive_spec_id 参数键发送 A 的 QUERY specId。searchSpec 的 SQL 确实按 rule_kind 过滤，绑定服务却没有再次校验 kind；因此这是 F-424 错型绑定的普通页面并发入口，而非只限手工 API。若同一环境先点 SENSITIVE 后点 QUERY，也可形成反向错绑；需要两次列表请求重排且两个规则列表各有可选启用项。单次正常顺序打开不触发。建议与服务端类型约束同时增加弹窗请求代次/环境与 kind 快照，迟到响应不得更换当前候选；回归在 HTTP 桩中重排两类列表响应，检查弹窗标题、候选类型、提交 envId/paramKey/specId 一致。未做浏览器动态验证。
- 反向与引用检查：把 SENSITIVE 集合写到 check_spec_id 时，QUERY 规则列表可以为空，openQueryCheck 返回 Disabled；querySpecBindingEnvs 又仅按集合自身 kind 选择一个参数键，可能漏掉错绑在另一键上的真实引用，禁用/删除前不提示这类使用环境。这些都是绑定类型未建立约束的下游影响，归在本项，不另编号。
- 影响与边界：错误配置可被接口接受，环境页显示已启用而普通查询未按期望脱敏；不是无权用户的权限绕过，拥有 DM_DS_MANAGE 的管理员原本也能显式解绑策略。核心问题是配置契约和 fail-closed 语义不一致，使错误绑定被视为有效的零规则策略。与合法 SENSITIVE 集合零 referer 的明确不回退契约不同，也与 F-329 的 DANGLING 缓存出口问题不同：此处在新查询分析前就已错误标为 VALID。
- 建议：写入时校验环境参数键与规则集 kind，并核 owner/存在/启用；读取历史错误绑定时标明不兼容，按明确策略拒绝或走兼容回退，不能当作合法零规则集。不要机械禁止旧 check_spec_id 中已有混合 referer，保留设计认可的遗留回退。占用检查要能识别历史错误绑定，避免清理时遗漏。
- 回归验收：同租户 QUERY→sensitive_spec_id、SENSITIVE→check_spec_id、正确双绑定、仅脱敏绑定、旧混合规则回退、合法零 referer、错绑覆盖已有绑定、不同 owner ID；MySQL/PG 普通查询无原文豁免时核敏感哨兵值、环境显示和生效策略一致，错误保存不改变既有策略。已有错绑数据的查询、禁用/删除占用提示也必须覆盖。现有 SecRulesServiceImplTest 有双键和三态矩阵，但本次所读测试未验证错误 kind 拒绝；未运行测试或接口。
- 依据：DmEnvParamController.java:86-95；DmBindEnvParamFO.java:28-37；DmEnvParamServiceImpl.java:65-89；CheckRulesServiceImpl.java:419-429,949-958；SecRulesServiceImpl.java:128-168,229-245；QueryAnalysisServiceImpl.java:248-250,351-377；SecRulesEngineImpl.java:79-82；ConfigRServiceProvider.java:125-129；SecValueProcessServiceProvider.java:61-79,90-93；frontend/src/views/system/env.vue:703-715,777-785。静态执行链确认，未连接真实数据库或注入配置。

## F-425 [P1 条件性安全配置误删] 删除规则绑定把 ruleId 当作 refId，并未以目标规则集约束删除

- 入口与身份：DmSecRulesController.specDeleteRule 要求 DM_SECRULES_MANAGE，先核请求 specId 属于当前 puid，再对这个集合做环境占用/force 检查；但没有校验 fo.rule.refId、ruleId、ruleKind 与这个集合的对应关系。CheckRulesServiceImpl.deleteSpecRules 虽接收 specId，方法体完全不使用它：先按 r.refId 删除 dm_sec_range，随后以 r.ruleId 调 refererMapper.deleteById。后者 SQL 是 owner_uid + dm_sec_referer.id，不是 ref_rule。
- 最小合法 ID 场景：集合 S 的规则定义 D.id=7、绑定 R.id=42、R.ref_rule=7。请求携带 specId=S、refId=42、ruleId=7（与查询 VO 的字段语义一致），服务删除 R 的范围，却尝试删除绑定 id=7。如果同 owner 没有 id=7，则 R 本身保留，接口仍返回成功；如果 id=7 是另一集合 T 的绑定，则它被误删，且 T 的环境占用检查从未执行。规则定义和绑定使用独立主键，多个集合绑定同一规则时不可能始终保持两种 ID 相等。
- 下游影响：S 的范围已消失但绑定还在，范围匹配型规则可能停止命中；T 的绑定被删则不再出现在 resolveSecRefererList，可能去掉正在使用的查询限制或脱敏规则。具体数据影响取决于规则脚本、其他规则和配置，不能声称每次都泄露明文。事务只保证两条错误目标删除一起提交，不能修复 ID 语义。owner_uid 条件仍在，本项不是跨租户删除。
- 可达范围：当前前端 src 定向检索未发现 specDeleteRule 的调用，不能描述成当前页面按钮必现；后端 POST 管理接口仍注册，直接 API 客户端可调用。具备规则管理权限者原本可以合法变更规则，本项关注一次删除意外修改其他集合及绕过其使用确认，不宣称新增管理权限。
- 建议：服务先按 owner + specId + refId 解析实际绑定，核 ruleId/kind 一致，再以已验证的同一个 refId 删除范围和绑定；删除条件保留 specId 范围，影响检查基于实际待删集合。不存在/不匹配对象应拒绝且不产生任何部分写入。若该接口已不再需要，应明确移除暴露而非保留失效实现。
- 回归验收：ruleId!=refId、碰撞到另一集合的 refId、无碰撞、不同 kind、伪造 specId/refId 组合、被绑定集合 force=false/true、跨 owner、重复删除及两次写入间故障；核目标绑定和范围一起移除、其他集合完全不变。MySQL/PG 目标数据源分别验证查询/脱敏有效策略，元库事务隔离执行。定向检索 console 测试未见该方法/接口覆盖；本轮没有发送删除请求、运行数据库或测试。
- 依据：DmSecRulesController.java:255-283；CheckRulesServiceImpl.java:480-487；DmSecRefererMapper.xml:143-150；DmSecRangeMapper.xml:103-110；SpecDeleteRuleFO.java:26-32；SpecRulesFO.java:34-40；DmConvertUtils.java:1462,1475；DmSecRefererDO.java:39-58；SecRulesServiceImpl.java:258-279。

## F-426 [P2 确认范围对象关联缺失] 范围修改/删除检查集合 A，却可改变集合 B 的范围

- 执行链：DmSecRangeController.specSaveRange/specDeleteRange 按 fo.specId 查询当前 owner 的集合，并据此查询绑定环境、决定是否要求 force。saveRange 验证的是 fo.specId + fo.ruleId + kind 对应的启用 referer，但更新时另以 fo.rangeId selectById，未验证读出的 refSpec/refId 与已验证对象相同；deleteRange 也只按 rangeId 查存在，不比较 refSpec。两个 Mapper 的写条件都是 owner_uid + rangeId，没有 ref_spec/ref_id 条件。
- 最小场景：同租户有未使用集合 A 和正在被环境使用的集合 B，B 有范围 R。管理 API 请求携带 specId=A、rangeId=R、force=false；删除直接移除 B.R，更新再提供 A 中有效启用规则即可改写 B.R 的范围属性。A 无绑定环境，控制器不要求确认，实际受影响 B 的环境不出现在提示。更新 SQL 不修改 ref_spec/ref_id，范围依然挂在 B，并非移动到 A。同集合内不同规则之间的 rangeId 混用也未拒绝。
- 影响与边界：有 DM_SECRULES_MANAGE 的用户可因请求对象不一致而误改其他规则适用范围，绕过实际受影响集合的使用确认。普通页面从当前范围行组装 IDs，常规请求通常一致；直接客户端/陈旧错误上下文是最低触发条件。owner_uid 写过滤仍有效，不将 selectById 无 owner 单独称作跨租户写入；跨 owner ID 还可能零行修改却报成功，属于错误契约附带问题。
- 与 F-425 区分：本项使用正确的 rangeId 但没有校验对象关联；F-425 是规则绑定删除误把 ruleId 用为 refId。仅修正 F-425 的 ID 取值不能修复两个范围端点。
- 建议：读取范围后以 owner + specId + referer 身份核对，再基于实际对象检查环境占用；写入条件保持同样对象范围，并检查影响行数。删除、更新都要拒绝不匹配对象，不接受请求 specId 作为未经关联验证的影响确认依据。
- 回归验收：A 未用/B 已用、同集合不同规则、正确组合 force=false/true、不存在/异主 rangeId、范围被并发删除、零影响行、重复请求；核实际集合与确认列表一致、其他范围不变。MySQL/PG 查询及脱敏范围分别核行为。定向搜索 console 测试未见 saveRange/deleteRange 覆盖，未运行接口或数据库。
- 依据：DmSecRangeController.java:111-164；CheckRulesServiceImpl.java:857-875,928-945；DmSecRangeMapper.xml:67-91；SpecSaveRangeFO.java:34-53；RangeDeleteFO.java:26-32；frontend/src/views/security/spec/ruleRange.vue:187-226,269-283。

## F-427 [P2 确认规则范围扩大] 全部/后缀/包含匹配仅检查父路径字符串前缀，未限定层级边界

- 执行链：FetchRangeUtils.toLevelPrefixByColumn 生成 /envId/dsId/[catalog/]schema/table，没有结尾分隔符；DmConvertUtils.convertToCheckerRange 原样传给 worker。Utils.testRangeIncludeDomain 的 chooseAll 分支直接 startsWith(targetPath, scopePrefix)；SUFFIX/INCLUDE 也用同一无边界 startsWith 判父范围，再截取余下字符串判断节点。没有验证紧接 prefix 的字符为 /。
- 最小同库场景：MySQL 数据源 10、环境 1、schema d 下有普通表 t 与 t2；配置列级规则范围为 t 的全部列，其 prefix=/1/10/d/t。读取 t2.c 时 targetPath=/1/10/d/t2/c 仍以该 prefix 开始，错误命中。PostgreSQL 多一级 catalog 的 /1/10/db/public/t 与 /1/10/db/public/t2/c 同理。对于 SUFFIX 的列节点 c 或 INCLUDE 的片段 c，余下的 2/c 同样满足后缀/包含。无需特殊字符、脏数据或跨租户条件。
- 下游与影响：AbstractCheckerSpiProvider.testSkipByRange 将错误命中视为在范围内，SecSensitiveChecker 会执行原本只用于 t 的规则，可能额外遮蔽 t2 的值；QUERY 规则共享匹配器，也可能额外检查/阻断配置之外对象。规则脚本仍须满足其自身条件，不能把“范围命中”直接描述成必然拦截或泄露。其他层级中前缀相近的 dsId/schema 也应测试；本项不以未经验证的跨数据源路径作为最低样例。
- 边界：EXACT 当前比较完整拼接路径，本项不把普通 EXACT 节点匹配报为有问题；PREFIX 明确允许最后节点前缀匹配，也不应简单全部改成相等。缺口在父级路径是否属于同一层级，修复时保留最后节点的匹配模式语义。与授权路径特殊斜杠碰撞的既有发现不同，本例只用普通 t/t2 名称。
- 建议：父范围按结构化层级比较，或在已规范化编码的路径上校验完整分隔符边界；仅对当前节点应用 PREFIX/SUFFIX/INCLUDE。统一处理根路径 /，不能无条件追加 / 导致根双斜杠。页面显示的全部范围必须与实际匹配对象一致。
- 回归验收：MySQL/PG 的 t/t2、d/d2、ID 1/10，同父/异父同列名；chooseAll、EXACT、PREFIX、SUFFIX、INCLUDE，以及根环境、catalog/schema 层级；分别断言范围判定、脱敏值和 QUERY 检查结果。现有 RangeTestCase 仅含 Environment+EXACT+chooseAll=false 的 SELECT/INSERT 样例，不能证明父路径边界覆盖。仅静态逻辑推演，未运行匹配器、数据库或浏览器。
- 依据：FetchRangeUtils.java:438-474；DmConvertUtils.java:1704-1711；Utils.java:97-199,204-241,262-277；AbstractCheckerSpiProvider.java:99-112；SecSensitiveChecker.java:48-57；SecValueProcessServiceProvider.java:149-169,182-216；RdbValueDomain.java:54-65；RangeTestCase.java:30-78。

## F-428 [P2 确认全部范围无法首建] 非精确匹配选“全部”仍要求隐藏的末级输入非空

- 前端链路：ruleRange.vue 对当前 scopeItemList 的每一层均生成 required=true 规则；非 EXACT 的最后一层提供“全部”复选框，勾选后隐藏该层输入框，但 FormItem 的 prop、规则和 rangeForm[scope.key] 未随 chooseAll 改变。新建弹窗把 rangeForm 重置为 EMPTY_RANGE，末级值为空；handleAddRange 调用 rangeForm.validate，只有 valid 才发送 specSaveRange。因此对可选的非精确模式/范围，新建时直接选“全部”仍因空的隐藏字段校验失败，保存请求不会发送。
- 边界：若用户先输入末级文本再勾“全部”，旧值可能留在模型里，表单因此通过；发送时 nodes 仍取旧值或空值。worker 的 chooseAll=true 会跳过节点比较，故本项主要是正常首建交互被阻断及表单语义不稳定，不声称旧文本一定改变最终匹配。EXACT 模式没有这个复选框，不属于最小场景。后端 saveRange 对 chooseAll 有存储支持，说明不是刻意禁止“全部”功能。
- 建议：按 chooseAll 动态切换末级字段验证，构造请求时明确将 nodes 设为与全部模式契约一致的空列表；服务端也验证模式和 nodes/父层级。不要依赖填写无意义旧文本通过隐藏字段校验。
- 回归验收：新建与编辑的非精确 Environment/Instance/Column（以配置允许的 scope 为准），空输入直接勾全部、先输入后勾全部、取消全部、切换模式、错误恢复；断言请求是否发出、保存后列表及 MySQL/PG 范围命中。普通 EXACT 保持必选校验。仅源码与本地 View UI Plus 表单实现静态检查，未运行浏览器。
- 依据：ruleRange.vue:6-19,228-284,288-354,444-503,936-1003；View UI Plus form.vue:94-119、form-item.vue:161-210（本地安装版本）；CheckRulesServiceImpl.java:108-137,157-186；CheckRulesServiceImpl.saveRange:857-936；Utils.java:202-207。

## F-429 [P2 条件性候选错位] 快速切换范围父节点时旧请求可回填当前候选列表

- 请求链：ruleRange.vue.handleGetList 在环境/实例/库/schema/表变化时清空下级 rangeForm 字段并异步请求候选；handleSelectOpenChange 也可为同一层级刷新。handleListIns、handleListCatalogOrSchema、handleListTableOrView、handleListColumn 收到成功响应后只比较 scope.key===type，就把 res.data 写入当前 this.scopeItemList 中对应项并标 loaded，没有比较发请求时的 environment/instance/levels/targetName 与当前表单，也没有请求代次或取消。多个请求可同时在途。
- 最小交错：选择环境 A 发起实例列表请求 A，随后改选环境 B 并发起请求 B；B 先返回并显示 B 的实例，A 后返回再把实例候选改成 A 的列表。当前表单仍显示 B；用户可能选择 A 的实例，形成 B 环境+ A 实例的错误组合。schema/表/列切换亦有同类交错。后端 listIns 以 puid/uid 查询，listLevels/listLeaf/listColumn 也另有 ownDataSource 校验，不能由前端错位直接推断跨租户读取；保存入口是否最终拒绝不一致环境/实例要与 F-426 的写入校验一起回归。
- 建议：每个候选请求携带不可变父路径及代次，仅当当前父节点和代次仍匹配时回填；切换父节点时立即清掉旧候选和 loaded 状态。刷新/失败路径不能让旧候选继续被选中。
- 回归验收：环境 A→B、实例 A→B、schema/表/列快速切换，新先旧后与旧先新后、请求失败/重试、弹窗关闭再开；最终候选仅属于当前父路径，loading/loaded 与当前请求一致，错误组合不能提交。MySQL/PG 分别覆盖 catalog/schema 层级。仅静态检查，未运行浏览器或接口。
- 依据：ruleRange.vue:507-599,613-748,752-836；DmSecRangeController.java:180-300。

## F-430 [P1 条件性存储型脚本注入] 规则集名称未经转义进入范围强制确认弹窗的 v-html

- 输入链：SpecCreateFO.specName、SpecUpdateInfoFO.newName 仅 @NotBlank；specCreate/specUpdateInfo 要求 DM_SECRULES_MANAGE，CheckRulesServiceImpl.createSpec/updateSpec 原样保存名称。已绑定环境的规则集执行 specSaveRange/specDeleteRange 且 force=false 时，DmSecRangeController 使用 CHECKRULES_SPEC_INUSE_MESSAGE 的 HTML 模板，把 specDO.name 作为 MessageFormat 参数拼进 <b>{0}</b>，返回 vo.message。ruleRange.vue 将此 message 设为 forceRuleModalText，并在强制确认弹窗用 v-html 渲染；未见该链任何 HTML 清理或转义。
- 最小条件：拥有规则管理权限的调用者创建/改名规则集为含短 HTML 事件属性的名称，规则集已被环境绑定；另一具有规则管理权限的配置人员在该集合范围页保存/删除范围，首次非 force 请求返回影响提示，弹窗把名称解析为 HTML。正常 Vue 插值显示名称会转义，与这个 sink 不同。实际事件执行与 CSP 仍需隔离浏览器验证，不在真实环境注入。
- 影响与边界：条件性同源脚本执行，攻击者必须能管理规则集，受害者须打开该集合的特定确认弹窗；不宣称匿名或低权限用户可直接触发，也不把账号提权/凭据窃取当作必然结果。F-420 是环境名进入另一审批确认组件，本项是规则名经后端本地化富文本进入 v-html，输入与触发路径独立。
- 建议：消息模板只保留静态格式，动态名称作为文本节点渲染；如需兼容其他富文本提示，按严格白名单清理并转义所有插值。审查同一 CHECKRULES_SPEC_INUSE_MESSAGE 在其他规则管理页的展示 sink，避免只修本弹窗。
- 回归验收：普通名称、尖括号/引号/Unicode、短事件属性、创建与改名、已绑定/未绑定、force=false/true；隔离浏览器中确认字面显示且无事件执行，环境影响列表保持正确。未运行浏览器、接口或数据库。
- 依据：SpecCreateFO.java:30-39；SpecUpdateInfoFO.java:29-38；DmSecRulesController.java:137-148,210-218；CheckRulesServiceImpl.java:283-295,350-352；DmSecRangeController.java:116-135,144-163；msg_zh_CN.properties:308；ruleRange.vue:187-249,1007-1014；I18nUtils.java:413-422。
- 同根因出口扩展：同一 CHECKRULES_SPEC_INUSE_MESSAGE 还被 DmSecRulesController.specConfig、specDelete、specSaveRule 以及 CheckRulesServiceImpl.saveSpecRules 返回；frontend/src/views/security/spec/index.vue:64、specDetail.vue:202、rule/index.vue:195 也以 v-html 显示相应影响确认文案。这些页面对规则集名称的 HTML 信任问题应一并修复和回归，不能只修 ruleRange.vue。rule/index.vue 的普通“删除规则模板”提示来自另一个 CHECKRULES_RULE_INUSE_MESSAGE，其输入为规则模板名称，需另核写入边界，不自动归入本项已确认触发。

## F-431 [P2 条件性使用影响确认遗漏] 已绑定规则集首次启用规则条目不提示受影响环境

- 单条入口：DmSecRulesController.specSaveRule 只有当当前 referer 存在且 refDO.isEnable() 为 true，才查询 querySpecBindingEnvs 并在 force=false 时返回受影响环境要求确认。对已存在但禁用的条目启用，或规则集刚创建后第一次为某条规则启用，前置条件为 false，直接调用 CheckRulesServiceImpl.saveSpecRules 写 enable=true。规则集的创建会为新集合初始化规则条目且设 enable=false；环境绑定可以在规则条目启用前完成，因此这是正常配置顺序可达的场景。
- 批量入口：CheckRulesServiceImpl.saveSpecRules(ownerUid, SpecSaveRulesFO) 也仅对当前 referer.isEnable() 的条目检查环境占用。rule/index.vue 的“应用到安全规则”构造 enable=true 的批量 payload，若目标规则集已绑定环境但原条目禁用，仍可在 force=false 时直接启用并返回成功，不展示影响列表。实际有不同类型规则集的混选会被后续 kind 校验拒绝；本项选择同 kind 的有效条目。
- 影响与边界：启用后 SecRulesServiceImpl.resolveSecRefererList 会把该条目纳入规则集，MySQL/PG 的下一次预检或脱敏处理可能发生变化。不是 SQL 门禁必然失守；此处是产品已对“修改使用中的规则”提供确认机制，但启用方向的同等影响未进入确认。若产品刻意只对关闭/修改既有启用项确认，应明确写入契约，否则 UI 中“强制启用”分支与后端行为也不一致。
- 建议：依据本次操作对已绑定环境生效规则集合的实际变化决定是否确认，至少覆盖 disabled→enabled、首次新增 enabled、enabled→disabled 及规则参数修改。批量先汇总所有受影响集合/环境，再在统一确认后事务写入，避免只显示首个集合。
- 回归验收：规则集先绑定再启用内置/自定义规则、先启用再绑定、单条和批量、启用/禁用/修改参数、force=false/true、无绑定环境、不同 owner、MySQL/PG QUERY 与 SENSITIVE 规则；确认返回影响环境与真正生效范围一致，未确认不落库。仅静态审查，未变更规则或运行测试。
- 依据：DmSecRulesController.java:222-246；CheckRulesServiceImpl.java:295-345,373-470；SecRulesServiceImpl.java:258-265；frontend/src/views/security/spec/specDetail.vue:439-480；frontend/src/views/security/rule/index.vue:491-527。
- 2026-10-24 批量影响展示补充（同一“确认的对象集不等于实际变更对象集”根因）：saveSpecRules(fo) 对 specIds×rules 逐一遍历，遇到第一个当前已启用且已绑定环境的条目，在 force=false 时立刻返回该集合的 message/referer；前端批量弹窗只展示这份列表，确认后用同一完整 specIds/rules 仅改 force=true 再调用，服务端跳过所有确认阻断，事务内写入全部集合。因此选择两个均已使用的集合 A/B，弹窗可只列 A 的环境，却同时改动 B；B 若原条目禁用，连遍历时的提示条件都不满足。单条入口的 F-431 不覆盖这种“部分披露后扩大提交”，批量回归必须比较所有待变更集合的真实环境并集与确认清单，且确认期间集合/绑定变化要重校验。依据：CheckRulesServiceImpl.java:385-419；rule/index.vue:504-526。

## F-432 [P1 条件性存储型脚本注入] 规则模板名称未经转义进入更新/删除确认弹窗

- 输入与持久化：RuleSaveFO.ruleName 仅 @NotBlank；DmSecRulesController.ruleSave 由 DM_SECRULES_MANAGE 保护，新增时 CheckRulesServiceImpl.createRule 将名称原样写入 QUERY/SENSITIVE 规则表，更新时 updateRule 也直接保存。DmConvertUtils.tryRuleI18nMessage 只对 i18n:: 前缀作字典查询，普通名称原样返回，没有 HTML 编码。
- 触发与渲染：某模板已被规则集引用后，另一具有规则管理权限的人员更新或删除该模板。DmSecRulesController.ruleSave/ruleDelete 取得旧名称，调用 CHECKRULES_RULE_INUSE_MESSAGE，消息模板包含 <b>{0}</b>，I18nUtils 使用 MessageFormat 把未转义名称插入并返回。frontend/src/views/security/rule/ruleDetail.vue 的更新确认及 rule/index.vue 的删除确认将返回消息交给 v-html。若名称含短 HTML 事件属性，浏览器会将其作为标记解析；实际事件是否执行及 CSP 影响未在隔离浏览器验证。
- 边界与去重：触发者需可管理规则模板，受害者也需进入相关规则管理弹窗；不是匿名访问，也不声称必然窃取凭据。F-430 的输入是规则集名称、模板是 CHECKRULES_SPEC_INUSE_MESSAGE、触发的是规则集/范围影响提示；本项是规则模板名称和另一批管理入口，单独编号以免修复时漏掉。两者可共用安全渲染方案。未见普通列表插值同样不安全的证据。
- 建议：把动态模板名称作为文本节点，固定加粗部分用静态元素；若保留后端富文本消息，必须对参数作合适的 HTML 编码并限制允许的标记。统一核查所有 CHECKRULES_RULE_INUSE_MESSAGE 的展示出口。
- 回归验收：QUERY/SENSITIVE 自定义模板新增、改名、已被规则集引用时更新/删除，分别测试普通名称、尖括号、引号、Unicode、短事件属性；隔离浏览器确认字面显示且无事件执行，正常影响列表、force 和取消流程不变。未连接生产或运行浏览器。
- 依据：RuleSaveFO.java:38-49；DmSecRulesController.java:313-392；CheckRulesServiceImpl.java:627-708；DmConvertUtils.java:1428-1434；msg_zh_CN.properties:327；I18nUtils.java:413-422；frontend/src/views/security/rule/index.vue:155-164,414-435；rule/ruleDetail.vue:180-214,299-311。

## F-433 [P2 确认通用查询规则无法保存] 页面允许对象类型留空，服务端支持性检查直接解引用

- 契约：frontend/src/views/security/rule/ruleDetail.vue 把 QUERY 的 targetType 标为 required:false，选择器提示“对象类型可选”，空值为默认值；.trellis/spec/backend/desensitization-rules.md 的高风险 QUERY 规则说明 DCL/admin 类型用通用 target，让 DSL 依据 sqlType 判定。SecRulesEngineImpl 也把 target=null 的规则加入各目标组，说明运行侧有通用目标语义。
- 执行链：RuleSaveFO 仅要求 ruleKind/ruleName/ruleType/content，对 targetType 无 @NotNull；CheckRulesServiceImpl.createRule/updateRule 对 QUERY 的非空 dsRange 调 checkQueryRuleSupport。该方法对每个选中方言调用 fo.getTargetType().getType()，没有 null 分支，尚未执行 insert/update 就抛 NullPointerException。MySQL 的 MySecRulesSupportSpi 与 PG 的 PgSecRulesSupportSpi 均报告 isSupport=true 且有 supportModel；故有效 MySQL/PG dsRange 可以到达该分支。普通前端空字符串的 JSON 枚举反序列化是否先产生 400，取决于请求转换；直接 API 发送 null 可稳定到达服务端解引用，前端用户操作还需浏览器核验。
- 影响：管理员不能通过管理 API 创建或更新通用 QUERY 规则；已有通用规则脚本的后续编辑也可能无法保存。请求在写库前失败，不据此称已有规则被部分改写或 SQL 执行门禁被绕过。MySQL/PG 高风险内置规则的初始化链不由本 API 新建，不能说已存在规则失效。
- 建议：明确通用目标的 API 表示方式；若 null 代表通用，支持性检查应以全方言通用规则能力和 DSL sqlType 约束校验，而非对每个 supportModel 做具体目标包含检查。前端提交 null/省略字段与后端 FO 保持一致，非法组合返回业务错误。
- 回归验收：MySQL、PG 单选与双选，targetType=null/省略/空串、具体受支持与不支持目标；新增/更新正常落库且通用规则在目标类型上按脚本触发，失败不改变旧规则。保留无 dsRange 拒绝与规则 kind 分离。仅静态检查，未运行 API、数据库或浏览器。
- 依据：ruleDetail.vue:45-70,169-175,265-270；RuleSaveFO.java:38-53；CheckRulesServiceImpl.java:627-687,737-747；MySecRulesSupportSpi.java:27-50；PgSecRulesSupportSpi.java:27-50；SecRulesEngineImpl.java:102-116；.trellis/spec/backend/desensitization-rules.md:124-132。

## F-435 [P2 条件性锁等待漏报] PostgreSQL 预备事务阻塞者被活动会话内连接过滤

- 触发条件：目标 PostgreSQL 允许两阶段提交（max_prepared_transactions > 0），且一个 PREPARE TRANSACTION 后仍持锁的事务阻塞普通会话。PostgreSQL 官方 pg_blocking_pids 文档说明，预备事务持有冲突锁时以 PID 0 表示该阻塞者；它不是 pg_stat_activity 中的普通活动后端。
- 执行链：SQL_PG_LOCK_WAITS 从被阻塞的 pg_stat_activity blocked 展开 pg_blocking_pids(blocked.pid)，随后 JOIN pg_stat_activity blocking ON blocking.pid = bp.pid。当 bp.pid=0 时内连接无匹配，整条等待关系消失；mapLockWaits 收到空结果，前端锁等待表展示“无锁等待”，也无 partialErrors 提示。若另有普通后端同时阻塞，仍可能显示那些关系，不能称全部锁等待消失。
- 边界与去重：只涉及 PostgreSQL 的预备事务阻塞场景；默认未启用两阶段提交的实例不触发。不同于已有 F-257 的诊断会话自列，也不同于 F-27 的超时释放问题。.trellis 设计 SQL 本身使用相同内连接；现有单测用 mock 结果验证 SQL 分发，未执行真实 PostgreSQL、未覆盖 PID 0。此前撤回的 F-434 属另一候选结论，因此本项使用 F-435 保留审计顺序。
- 建议：保留 pg_blocking_pids 展开的行，对活动会话信息改为可缺省关联，并为 PID 0 明示“预备事务阻塞者”；如需事务标识和排查线索，再受控关联 pg_prepared_xacts，不能把缺失的活动 SQL 当作无阻塞。重新核对查询权限和行数上限。
- 回归验收：仅在隔离 PostgreSQL 环境启用两阶段提交，创建持冲突锁的预备事务及普通等待会话，断言锁等待行、阻塞者标识、前端空态和错误态正确；覆盖普通后端阻塞、多个阻塞者、权限不足、查询超时。测试结束明确 ROLLBACK PREPARED 并确认无残留，绝不在生产库制造锁等待。本轮仅静态推演，未做数据库或浏览器复现。
- 依据：LockAnalysisServiceImpl.java:114-125,246-250,334-358；frontend/src/views/lockAnalysis/index.vue:39-53,349-376；.trellis/tasks/archive/2026-09/09-17-lock-deadlock-analysis/design.md:99-117；LockAnalysisServiceImplTest.java:190-215,250-261；PostgreSQL 官方文档：https://www.postgresql.org/docs/current/functions-info.html（pg_blocking_pids）。

## F-436 [P2 条件性指标失真] PostgreSQL 锁等待时长从查询开始而非等待开始计算

- 执行链：锁分析页的列名为“等待时长(秒)”/“Wait (s)”，MySQL SQL 用 innodb_trx.trx_wait_started 计算；PG 的 SQL_PG_LOCK_WAITS 却计算 now() - blocked.query_start。PostgreSQL 的 query_start 是当前 SQL 开始时间，不能保证等于请求锁的时刻；例如 SQL 先扫描或执行其他工作，数分钟后才请求冲突锁，页面会把先前执行时间一并计入等待。排序也按这个虚高数值，可能误导锁处置优先级。
- 证据边界：PG 15 的 pg_locks.waitstart 才表示开始等待该锁的时间；官方说明极短时间内即使 granted=false 仍可能暂为 null。当前 SQL 已 LEFT JOIN 未授予的 pg_locks 行，却没有使用 waitstart。普通简单 UPDATE 一开始就争锁时两种时间接近，现有 mock 单测仅断言预制的 300 秒被映射，不能发现 SQL 口径错误。这不是锁关系漏报 F-435；本项不声称所有 PG 等待都被高估。
- 建议：以当前未授予锁的 waitstart 计算等待秒数，明确 waitstart 暂空时的 null/短暂 0 表示；若一个会话有多条未授予锁记录，要按产品定义逐锁展示或聚合，避免时间与锁对象错配。保持 MySQL 与 PG 列语义一致。
- 回归验收：隔离 PG 15 中构造“SQL 已执行一段时间后才争锁”及立即争锁两类场景，对比 pg_locks.waitstart 和页面秒数；覆盖 waitstart 暂空、多等待锁、多阻塞者、自动刷新排序。MySQL 按 trx_wait_started 的既有口径不退化。仅静态检查和官方字段定义核对，未执行目标 SQL。
- 依据：LockAnalysisServiceImpl.java:94-105,114-125；frontend/src/views/lockAnalysis/index.vue:226-257；frontend/src/locales/zh.json:4812、en.json:4830；.trellis/tasks/archive/2026-09/09-17-lock-deadlock-analysis/design.md:76,106；LockAnalysisServiceImplTest.java:357-375；PostgreSQL 15 官方文档：https://www.postgresql.org/docs/15/view-pg-locks.html（waitstart）。

## F-437 [P1 单机模式启动缺口] 嵌入式 worker 未启动 RSocket 客户端却已启动心跳

- 启动链：DmAloneLauncher.startApp 先执行 EmbeddedWorkerBootstrap.init、DmAlonePluginLoader.loadPlugin，再分别执行 console 与 worker 的 UnifiedPostConstruct，之后直接打印“Alone All Context Inited”并进入等待。DmAlonePluginLoader.init 已启动 ReportService 的心跳/指标任务；embeddedWorker 只执行 worker 包内 UnifiedPostConstruct。RSocketClientServiceImpl 是普通 Service，不实现 UnifiedPostConstruct；全仓生产调用点仅 DmWorkerLauncher.doStart 显式调用它的 init，而该方法才调用 WorkerRSocketClient.start。
- 可见后果：WorkerRSocketClient.start 负责创建 requesterMono 并建立连接。单机模式未调用时，心跳及其他经 DmClientSender/ClientSideRegistry 发出的 RSocket 请求调用 getWorkingRequester，访问尚为 null 的 requesterMono；心跳任务 catch 后只写错误日志，不会建立连接或把 worker 切为 ONLINE。EmbeddedWorkerBootstrap 已将元库 worker 连接状态重置为 NEW、状态置 WAIT_TO_ONLINE，因此单机启动可处于 Web/插件 ready 而嵌入式 worker 不连接、查询/诊断等依赖 worker 的功能不可用的状态。
- 边界：限定 DmAloneLauncher 的 full/embedded 启动；独立 DmWorkerLauncher 有明确 RSocket 初始化。尚未运行单机服务复现，不能断言用户当前部署一定采用此入口，也不能据此称已发生生产故障。worker 包内的通用初始化即便成功，也不等于 RSocket 客户端已启动；其异常还会在 daemon 初始化线程被捕获并仅记日志，需一并核对健康门禁。与 F-29 插件缺失导致连接资源计数泄漏不同。
- 建议：单机启动在 worker 配置已写入且必需服务就绪后显式初始化 RSocketClientServiceImpl，并把连接/首个心跳或 worker 在线状态纳入对外 ready 语义；启动失败应使整体失败或明确降级，不只记录后台日志。停止时对称调用 RSocket/ReportService 停止并核对线程释放。
- 回归验收：隔离单机 full 模式从空/已有 worker 元库启动，等待 worker 从 NEW/WAIT_TO_ONLINE 到 CONNECTED/ONLINE，执行 MySQL 与 PostgreSQL 的最小查询及诊断，验证断线重连、认证失败、console 端口不可达、worker 通用初始化异常、重复启动与正常停止；对照独立 console+worker 模式不退化。检查心跳失败日志和进程/页面健康状态一致。仅静态调用图确认，未运行服务或数据库。
- 依据：DmAloneLauncher.java:81-109；EmbeddedWorkerBootstrap.java:71-91,175-202；DmAlonePluginLoader.java:56-71；DmWorkerLauncher.java:81-86；RSocketClientServiceImpl.java:43-55；WorkerRSocketClient.java:96-106,121-144；ReportService.java:52-80；TaskHeartbeatReport.java:45-76；UnifiedPostConstructUtils.java:29-46,61-79。

## F-438 [P1 条件性现有 worker 状态改写] 单机启动按创建时间复用任意最新 worker

- 条件：在已有集群/worker 元数据的实例上以 DmAloneLauncher full 模式启动（例如迁移部署形态或保留旧元库重新部署）。这不要求 CI/CD 流程发生变更，也不要求当前单机 worker 已能成功建立 RSocket 连接。
- 执行链：EmbeddedWorkerBootstrap.ensureCluster 调用 listByOwnerUid 并取 clusters.get(0)；ClusterServiceImpl 委托 DmSysClusterMapper.listByCondition，按 gmt_create DESC 排序，没有单机专用标记过滤。ensureWorker 对所选集群调用 listWorkers 并直接取 workers.get(0)；DmSysWorkerMapper.listByCluster 同样按 gmt_create DESC，未过滤 lifeCycleState、deployStatus、workerSeqNumber、scheduleIp 或嵌入式身份。随后 normalizeWorker 可改写 uid、clusterId、scheduleIp 缺省值、workerState=WAIT_TO_ONLINE，resetWorkerStatus 无条件把该行 connStatus 改为 NEW 并清空两项 heartbeat 时间；applyEmbeddedWorkerConfig 又把这条记录的 WSN 与主账号密钥放入本进程 worker 配置。
- 影响：若最新记录属于独立运行的 worker，单机启动会误把它当成本地 worker 重置在线/心跳元数据，后续若修复 F-437 的客户端启动，还会以同一 WSN 接入，形成身份冲突。若最新记录已删除/正在卸载，也会被复用而非创建有效嵌入式 worker。现有独立 worker 的下一次心跳可能把 connStatus 改回 CONNECTED，因此不声称其必然永久离线；在心跳间隔和状态重置期间仍会产生错误的运维/调度依据。
- 建议：为嵌入式 worker 建立稳定且唯一的身份标识，按主账号/部署形态/本机标识精确查找并校验生命周期；不存在时创建，存在时仅更新该记录。不得从“最新集群/最新 worker”推断本机归属，更不能重用独立 worker 的 WSN。启动及重试需处理并发创建唯一性。
- 回归验收：隔离元库构造多集群、多 worker、独立 worker 最近创建、已删除/卸载 worker 最新、单机重启及部署形态切换；核启动前后所有非嵌入式记录的 WSN、workerState、connStatus、心跳时间和调度归属不变，单机 worker 身份稳定且不与独立 worker 重号。并发两次启动不得创建重复身份或改写他人记录。仅静态执行链确认，未启动服务或改数据库。
- 依据：EmbeddedWorkerBootstrap.java:98-127,130-203；ClusterServiceImpl.java:114-117；WorkerServiceImpl.java:225-228,325-347；DmSysClusterMapper.xml:59-84；DmSysWorkerMapper.xml:117-127；DmSysWorkerDO.java:35-84；DmAloneLauncher.java:81-90。

## F-439 [P2 条件性取消假成功] PostgreSQL 后端取消返回 false 仍上报取消完成

- 执行链：控制台取消请求经 ConsoleQueryService.cancelQuery→QueryServiceImpl.cancelQuery→SessionRServiceProvider.cancelAllQuery→SessionAgent.cancel→DefaultRdbSession.cancel/killCurrentQuery，最终调用 PgHooks.killProcess。该 hook 对 pg_cancel_backend(pid) 的单行结果仅取为字符串 res，不判断 true/false；没有抛异常就返回。上层因而继续发送 CONSOLE_QUERY_CANCEL_MESSAGE 和 CancelDone。
- 条件与影响：PostgreSQL 15 的 pg_cancel_backend 返回 boolean，false 表示未成功发送取消信号；例如目标 backend 已结束或 PID 已失效的竞态。若结果为 false 而原查询仍在运行（需隔离环境构造/验证），前端已得到取消完成，但数据库操作未被取消；若查询恰好自然结束，则只是误报取消成功，不能据此断言写入一定继续。pg_cancel_backend 返回 true 也只表示信号已发送，不保证执行线程或事务已经终止。异常分支会尝试 pg_terminate_backend，但同样未校验返回布尔值；它是更强的会话终止操作，需单独确认产品是否允许在普通取消失败后自动升级，本项不把每次异常都认定为实际终止。
- 边界与去重：限定 PostgreSQL 及复用 PgHooks 的方言；MySQL 使用自身取消路径。F-35 是取消信号提前清除造成部分结果成功的并发协议问题，本项是数据库函数明确失败值被忽略，二者可叠加。现有 dsc-common-postgres 测试未见 killProcess/布尔结果专项覆盖，尚未运行 PG 真库或前端复现。
- 建议：解析并检查取消函数返回值；false 应返回确定的未取消/结果未知状态，不能发送已完成确认。区分“信号已发”“执行已终止”“事务已回滚”，必要时等待或查询目标 query/batch 终态。自动升级 terminate 应有独立权限、策略和明确提示，并校验其返回值。
- 回归验收：隔离 PG 15 覆盖 true、false、权限错误、连接/网络异常、目标 PID 已退出、取消与自然完成交错、取消后慢 SQL 仍运行，以及 terminate true/false；核前端消息、worker batch 终态、事务与后续语句是否一致。MySQL 正常取消不退化；不在生产库制造长事务或执行 terminate。本轮仅静态路径和官方返回类型核对。
- 依据：PgHooks.java:149-164；DefaultRdbSession.java:188-230；SessionAgent.java:236-253；SessionRServiceProvider.java:145-150；QueryServiceImpl.java:262-271；ConsoleQueryService.java:1192-1213；PostgreSQL 15 官方文档：https://www.postgresql.org/docs/15/functions-admin.html（pg_cancel_backend 返回 boolean）。

## F-441 [P2 条件性受理后丢批次] worker 闲置回收与新查询提交的标记检查不原子

- 执行链：SessionAgent.submitQueries 在进入 synchronized(activeQueue) 之前检查 volatile recycling；SessionManagerImpl 的每 5 秒清理线程调用 tryIdle，在 activeQueue 锁内判断超时且 statusMap.executing=false 后设置 recycling=true，随后锁外调用 closeSessionById。提交端检查和入队之间没有与 tryIdle 共享的原子状态转换。
- 最小交错：会话刚达到闲置阈值，提交线程读到 recycling=false 后暂停；清理线程持有 activeQueue 锁确认 executing=false 并置 recycling=true；提交线程恢复后入队、设置 executing=true、调度 doQuery，并返回 success=true。清理线程随后从 sessionMap 移除该 agent 并调用 close。关闭会取消批次、结束 resultBuilder、关闭底层 session；查询线程与关闭的先后次序可能让批次未执行、被取消或执行/结果收尾失败。console 已收到成功受理而后续按 sessionId 拉取结果可能只得到空列表/失去会话，不能把每次交错都等同于数据库写入成功或无结果通知。
- 边界与去重：需闲置阈值边界与精确并发交错；常规无竞争提交在 statusMap.executing=true 后会阻止 tryIdle。F-98 是消费者空队列与 running 释放之间漏调度；本项是回收标志与入队不原子。F-97（本轮撤回的重复编号 F-440）是并发关闭计数，不覆盖受理后回收。F-96 的关闭异常还可能叠加，但不是本项必要条件。未运行并发或数据库复现。
- 建议：在同一锁/状态机内原子地决定“接受并标执行中”与“进入不可再提交的回收态”；回收取得关闭权后，任何新提交必须确定性拒绝，已成功受理的批次必须得到明确终态，不能先返回 success 再静默移除。清理线程关闭前后与 console 会话行也要对账。
- 回归验收：用屏障分别暂停在 recycling 检查后、tryIdle 设置标记前后、入队后和 closeSessionById 前后；覆盖空批次、单/多 SQL、MySQL/PG 慢查询、取消及重复提交。断言受理成功的批次要么完成并可查询终态，要么有明确取消/失败；回收获胜时提交失败且不执行 SQL，不留孤儿连接、审计或 Pending 结果。仅静态时序推演。
- 依据：SessionAgent.java:140-150,193-232,255-286,282-367；SessionManagerImpl.java:225-270；SessionRServiceProvider.java:98-113,131-140；QueryServiceImpl.java:273-293。

## F-442 [P2 条件性撤销假失败] 桥接取消接口 2xx 空响应被按创建响应体校验

- 契约：.trellis 的 10-09 钉钉审批桥接设计 §2.2 明确规定 POST /flows/cancel 的任意 2xx 为成功、404/已撤销也视为幂等成功；创建接口的 2xx 则需解析包含 flowId 的 JSON。HTTP 204 No Content 是符合取消契约的正常响应，具体桥接服务当前是否返回 204 尚未连接验证。
- 执行链：DingBridgeClient.cancelFlow 调用 post(..., notFoundIsOk=true)，但 DingBridgeClient.toFlowResult 对 404 特判后，将所有 2xx（创建与取消共用）交给 JsonUtils.toObj(body, BridgeCreateResponse.class)。对于 204 的空 body，返回 null 或解析异常，均映射为 BridgeFlowResult.failure(..., false)，没有“取消 2xx 无需响应体”的分支。DingBridgeOutboundService.doCancelAttempt 因此记录 flows/cancel failed，并在新事务里推送 DING_BRIDGE_OUTBOUND_FAILED 告警；本地取消已在原事务提交，不会被撤回。取消不做自动重试，所以该错误不是重复撤销，而是正常撤销被误报为失败。
- 边界与去重：需要 External 审批行已有 flowId、出站开关开启且桥接返回无 body 的 2xx。若桥接返回可解析的创建式 JSON，当前客户端会认成功；404 特判也正常。F-78 涉 flows/create 的 2xx 缺少必需 flowId，本项是 flows/cancel 不应要求 flowId/JSON，两个响应契约不同。没有证据表明当前钉钉实例实际未撤销或平台工单状态回滚。
- 建议：按操作类型分开 2xx 响应判定：cancel 的 2xx 直接成功，404 保持幂等成功；create 继续要求合法 JSON 且非空 flowId。网络超时/5xx 仍按既定尽力而为告警语义处理。
- 回归验收：离线 HTTP 桩分别返回 cancel 200 空 body、204 无 body、200 任意文本/JSON、404、400、500 与超时，断言 2xx/404 不产生失败告警且本地取消状态不变；create 200 空 body/空 flowId 必须失败，合法 flowId 成功。再用隔离桥接服务核对真实取消响应格式和单次告警行为，不接生产钉钉实例。本轮仅静态检查，未运行网络或测试。
- 依据：DingBridgeClient.java:78-84,88-156；DingBridgeOutboundService.java:552-595；DingBridgeOutboundServiceTest.java:533-561；.trellis/tasks/10-09-dingtalk-approval-bridge/design.md:48-56；docs/governance/openapi-orchestration.md:537-552。

## F-443 [P1 条件性远端僵尸审批] 桥接创建在途时本地撤销因尚无 flowId 跳过通知

- 最小交错：External 工单/发布单的出站创建已在阶段①将 dm_approval.outbound_status 提交为 STARTING，阶段② POST /flows/create 在途，远端尚未返回 flowId；此时操作者合法撤销/关闭工单或退回发布单。ApprovalFlowServiceImpl、ProdReleaseServiceImpl 完成本地终态转换后调用 notifyCancelFlow；它读取的 appro_identity 仍为空，即按“从未发起成功”分支立即返回 false，连 afterCommit 撤销通知都不登记。随后桥接完成创建并返回 flowId，创建阶段③不重查 ticketStatus，markOutboundStarted 和 updateOutboundFlowIdIfEmpty 的 SQL 也只以 id/identity 空值为条件，仍把终态审批行写为 STARTED 并回填新 flowId。没有因该迟到回填自动触发的撤销/对账；发布单若后来从 RETURNED 再被人工取消，会获得一次通知机会，不改变退回后未再操作期间的风险。
- 影响与边界：本地工单仍是 CANCELED/CLOSED/RETURNED，不推断它会因迟到创建结果重新变为可审批或直接执行生产；入站命令有状态守卫可拒绝终态操作。但桥接/钉钉侧可能留有仍活着的审批实例，向审批人展示过期任务、产生噪音，并让本地 outbound_status 与终态工单不一致。需要创建已获 CAS、HTTP 在途且人工终止先提交的时间交错；在创建尚未开始前终态由 prepareAndClaim 的 isEndStatus 守卫跳过，flowId 已回填后人工终止则会发送取消，不属于本项。F-77 是 STARTING 崩溃后无法恢复；本项无进程崩溃，属于正常并发撤销与成功回写竞争。F-442 是取消 2xx 被误报失败，只有真正发出取消请求时才适用。
- 建议：把终止意图持久化并与创建回写同一审批行状态/轮次协调；在成功获得 flowId 后发现本地终态时，必须可靠触发幂等撤销/对账，不能仅在人工终止时以空 identity 判断“从未发起”。对于远端创建结果不确定的超时也应有可查询的待对账状态，不应盲目重试或静默放弃。多 console 下仍需保持单个轮次的 CAS 与回写代次约束。
- 回归验收：隔离桥接桩延迟 flows/create，在 claim 前、HTTP 发出后/返回前、flowId 回填后分别提交工单取消/关闭与发布单退回；另测退回后再次取消的补偿机会。核远端最终无活动审批实例、撤销请求按幂等键处理、local ticketStatus 不倒退、outbound 状态与身份可对账。覆盖创建成功、失败、超时后实际成功以及多 console 并发。平台元库按当前 MySQL 部署验证；MySQL/PG 目标数据源的 SQL 执行不属于此桥接时序，不把它写成已覆盖的方言验证。不在生产钉钉发审批。本轮仅静态时序推演，未运行服务或外部请求。
- 依据：DingBridgeOutboundService.java:154-224,402-465,480-512,552-595；DmApprovalMapper.xml:173-248；ApprovalFlowServiceImpl.java:102-166；ProdReleaseServiceImpl.java:770-791,1075-1092；DingBridgeCancelNotifyTest.java:124-137（仅测静态空 flowId 跳过）；.trellis/tasks/10-09-dingtalk-approval-bridge/design.md:34-56。

## F-444 [P2 确认错误响应契约缺陷] 飞书登录授权码/用户资料接口失败码未检查即解引用 data

- 执行链：FeishuLoginProviderSpi.authLogin 调用 FeishuApi.getUserAccessToken，再调用 getUserInfo。两处分别调用飞书 OIDC access_token 和 user_info API 后直接使用 resp.getData().getAccessToken()、data.getUnionId()，未像该类审批接口那样先检查 BaseResponse.success()/code。当前依赖的 oapi-sdk 2.7.1 的 OidcAccessToken.create、UserInfo.get 把 HTTP 响应反序列化成对应 BaseResponse 后原样返回；BaseResponse.success() 仅判断 code==0，不会在 getData 时自动抛业务错误。若飞书返回可解析的非零 code 且无 data，平台在解引用处抛 NullPointerException，FeishuClient.callApi 将其包装为 FEISHU_UNKNOWN_CALL_API_ERROR，而不是保留第三方失败码/消息。
- 用户可见影响：CallbackController.auth 的 SSO 回调已先消费 state，然后把 ThirdPartyApiException 翻译为通用登录失败页。若过期/无效授权码、无效或失效 user access token 得到可解析的非零 code 且无 data，失败会失去准确原因，用户需重新发起登录；不会因空 data 被当作成功身份，也不据此推断能绕过账号状态或 MFA。若飞书某错误响应仍携带非空 data，具体结果取决于字段，需以隔离响应样本核对；本项确认的是未检查 code 的平台契约缺口。
- 建议：两个认证 API 在取 data 前检查 success 与必需字段，按有限的认证/配置/限流/网络错误分类转换成 ThirdPartyApiException；对用户只显示稳定、安全的提示，原始错误码与 requestId 进受控日志。不要直接把第三方完整响应或 token 暴露给前端。
- 回归验收：离线 SDK/HTTP 桩分别返回正常 code=0+完整 data、非零 code+无 data、code=0+缺字段、格式错误、超时；覆盖授权码交换与 user_info 两段、首次注册与已绑定登录。失败不得创建平台账号/JWT，回调提示应区分可重试与需重新授权，state 只能按既定一次性契约消费。未请求真实飞书服务或运行测试。
- 依据：FeishuApi.java:224-255；FeishuLoginProviderSpi.java:168-199；FeishuClient.java:120-153；CallbackController.java:135-225；本地 Gradle 缓存 oapi-sdk-2.7.1.jar 的 BaseResponse.success/getData、OidcAccessToken.create、UserInfo.get、UnmarshalRespUtil.unmarshalResp 字节码。现有 FeiShuTest 为禁用的网络探针，未覆盖此失败矩阵。

## F-445 [P2 条件性指标口径错误] PostgreSQL 空闲会话的“时长”按上条查询开始时间计算

- 执行链：SessionManageServiceImpl.SQL_PG_PROCESSLIST 把 EXTRACT(EPOCH FROM (now() - query_start)) 映射成通用 DbSessionVO.time；会话页统一显示“时长(秒)”，并据此排序、按最小时长过滤。PostgreSQL 的 query_start 对非 active 会话仍是最近一条查询的开始时刻，而 state_change 才是进入当前 idle/idle in transaction 状态的时刻。一个查询运行很久后刚转为空闲的连接，会显示很大的“时长”，但实际空闲时长很短；这会把刚结束长查询的连接排成长期空闲对象。当前 SQL 对 active 查询的执行时长口径可成立，本项仅针对非 active 状态及统一列语义。
- 边界与去重：.trellis 的 PG 扩展设计沿用相同 SQL，现有 SessionManageServiceImplTest 用预制结果断言 time 映射，未执行真实 PG 状态切换或比较 query_start/state_change。F-436 涉锁等待开始时刻，不是会话页的空闲时长；F-256 涉并发刷新旧快照覆盖，不是当前快照指标本身。不能从静态源码断言生产上已有错误运维操作，也不把 backend_type 的后台进程 null 值当本项。
- 建议：明确列名和各状态的时间语义；若要显示“当前状态持续时长”，PG 按 state_change 计算；若要显示“当前/最近 SQL 自开始经过时间”，对 idle 明确标记为最近查询且不要用于空闲会话处置。MySQL SHOW FULL PROCESSLIST 的 Time 也按当前命令/状态口径核对，避免跨方言同列不同义。
- 回归验收：隔离 PG 15 建立先运行较久再刚转 idle 的连接、idle in transaction 连接、持续 active 查询，分别对照 pg_stat_activity.query_start/state_change 与 UI 数值、升降序和最小时长过滤；MySQL 用 Sleep/Query 对照 Time 列。只在测试库创建连接和长查询，结束时关闭连接/回滚事务。本轮未启动数据库或浏览器，属源码和字段语义静态推演。
- 依据：SessionManageServiceImpl.java:104-112,180-191,299-320；frontend/src/views/session/index.vue:28-32,249-275,307-319；frontend/src/locales/zh.json:4795；.trellis/tasks/archive/2026-09/09-17-session-management/design.md:245-258；SessionManageServiceImplTest.java:460-489；PostgreSQL 15 官方文档 https://www.postgresql.org/docs/15/monitoring-stats.html 的 pg_stat_activity query_start、state_change 字段定义（本轮只读核对）。

## F-446 [P2 确认只读操作入口误导] 集群列表对仅有查看权限的用户仍展示描述编辑入口

- 权限契约：DM_WORKER_READ 与 DM_WORKER_MANAGE 是独立标签，MANAGE 包含 READ；ClusterController.listByCondition 要求 READ，updateDesc 要求 MANAGE。具有 READ、没有 MANAGE 的角色可读取集群列表，但不能修改描述，后端边界仍有效。
- 前端链：Cluster.vue 删除按钮、ClusterHeader.vue 新增按钮都用 hasManageAuth 隐藏；集群描述单元格的编辑图标却无该判断。只读账号点击图标会打开可输入的“修改集群描述”弹窗并可点确定；handleConfirmEditDesc 发出 dmClusterUpdateDesc，后端返回权限错误。页面在请求前就关闭弹窗，草稿也未作为可恢复编辑状态保留。误导用户以为有编辑能力，并产生无意义权限错误；不构成后端越权或实际修改。
- 2026-10-24 Worker 子页补充：workerList.vue 的“机器名称/描述”编辑图标同样无 DM_WORKER_MANAGE 判断，READ-only 用户可打开编辑弹窗并提交 dmWorkerUpdateWorkerDesc；WorkerController.updateWorkerDesc 要求 MANAGE 且 ownWorker 重查归属，因此不会越权写入。此为同一只读页面操作契约问题，保留 F-446 编号；页面新增/启动/停止/删除等按钮已经有 MANAGE 判断，不扩大到所有操作。
- 2026-10-24 数据源列表同类补充：DataSource.vue 的主名称旁编辑图标有 RDP_DS_MANAGE/RDP_ALL_DATASOURCE_MANAGE 判断，但 instanceDesc 列的第二个编辑图标无权限条件，直接调用 handleEditDataSourceDesc 打开可写弹窗并由 handleConfirmEditDesc 发送 updateDsDesc。DmDsController.updateDsDesc 要求 DM_DS_MANAGE 且复核 ownDataSource/对象管理授权，所以 READ-only 用户会被后端拒绝，不能写入；但页面会误导其可编辑。当前 Root owner 行还受 F-512 阻断，即使 MANAGE 用户也可能失败，两者分别验收。证据：frontend/src/views/dataSource/DataSource.vue:95-103,149-160,905-925,941-949；DmDsController.java:298-312。未运行浏览器或 HTTP。
- Worker 子页补充依据：frontend/src/views/system/cluster/workerList.vue:77-83,238-249,420-437；WorkerController.java:78-90；ObjectCacheDaoImpl.java:429-440。仅静态核对，未调用修改接口。
- 建议：描述编辑入口与提交按钮都按 DM_WORKER_MANAGE 控制，保持只读文本可见；保存失败时保留草稿并明确显示失败，成功后才退出编辑态。避免仅靠前端隐藏作为安全措施，后端鉴权需保留。
- 回归验收：独立 READ、MANAGE、无权限三种角色登录/直连路由，核集群与 Worker 列表可见性、两处描述编辑图标与弹窗、直接调用 updateDesc/updateWorkerDesc 的后端权限错误、保存失败与成功后的草稿/列表状态。已有 tests/frontend/ 未见集群/Worker 页专门流程文档，若后续修改该用户可见行为，应按仓库规则建立可复用 Chrome 流程。本轮未开浏览器、未调用写接口或修改权限。
- 依据：frontend/src/views/worker/Cluster.vue:13-27,191-193,333-350；frontend/src/components/function/cluster/ClusterHeader.vue:36-40,69-72；frontend/src/router/system.js:246-250；ClusterController.java:80-97；SecRoleAuthLabel.java:170-174。仅静态前后端检查。

## F-447 [P1 确认敏感凭据暴露] Worker 查看权限可读取主账号明文 RSocket AK/SK

- 入口与主体：WorkerController.clientCoreConfig 只要求 HIGH + DM_WORKER_READ，按请求会话的 puid 校验 worker 属于该主账号，再调用 getClientDeployCoreConfig(workerId, puid)。JwtManager 对子账号按角色标签授权并把父账号 UID 设为 PUID；HIGH 标记本身不是 DM_WORKER_MANAGE，也未在此端点要求操作密码。故被授予 Worker 查看、未授管理权限的同主账号子账号可以调用该端点；跨主账号 workerId 会被 ownWorker 拒绝。
- 敏感返回：WorkerServiceImpl.getClientDeployCoreConfig 按传入 puid 读取主账号用户，取其 accessKey 并解密 secretKey，放入 WorkerDeployConfigVO.userAkValue/userSkValue，连同 WSN 与 Console RSocket 地址、端口一起返回。workerList.vue 在只读页面也向 SELF_MAINTENANCE 行展示“查看配置文件”，并把上述值原样显示及提供复制。该对密钥的读取并不要求管理 Worker、部署新 Worker 或取得主账号的配置管理权限。
- 安全边界：这组 AK/SK 确实用于 RSocket 握手；DmServerSideRegistry.checkAuth 以 AK 查用户并校验 SK，同时另查 WSN。已连接同 WSN 的重复注册还受其连接态守卫限制，且网络可达性、目标 Worker 状态等影响后续操作；因此本项确认的是低权限读取长期 Worker 认证秘密，不直接断言任意已在线 Worker 会被接管。F-267 是已持合法 Worker 通道读取任意数据源配置，F-268 是 AK/SK 与 WSN 归属未绑定，二者可叠加，但来源与修复边界不同。现有 WorkerVO 列表也返回 WSN，不能把 WSN 视为独立秘密因子。
- 建议：部署凭据只给明确的管理/部署权限，并使用一次性、限定 Worker 与有效期的下发凭据；查看权限只返回非秘密状态。对现有长期 AK/SK 评估已访问主体与轮换方案，避免审计/日志/剪贴板二次传播。RSocket 侧同时落实连接身份与 WSN 归属验证，不能只靠提升 HTTP 权限修复整个链。
- 回归验收：同租户 READ-only、MANAGE、无标签、跨租户及主账号测试，分别验证列表、Worker 详情、配置端点及页面：READ-only 不得取得 userSkValue/等效秘密，MANAGE 也应走受控部署授权，跨租户保持拒绝；已发凭据轮换后旧连接/重连按设计失效。使用隔离哨兵 AK/SK，不连接生产 Worker、不在测试输出中打印密钥。本轮仅静态审查，未发 HTTP/RSocket 请求。
- 依据：WorkerController.java:65-74,144-156；WorkerServiceImpl.java:325-347；WorkerDeployConfigVO.java:25-43；ObjectCacheDaoImpl.java:429-440；JwtManager.java:106-145,270-285；SecRoleAuthLabel.java:170-174；frontend/src/views/system/cluster/workerList.vue:127-134,209-229,517-605；DmServerSideRegistry.java:88-103；F-267/F-268 既有记录。

## F-448 [P2 确认列表状态错配] Worker 搜索后刷新丢失筛选且页码可落在空页

- 执行链：workerList.vue 的 handleQuery 按 search 在 allWorkerList 上本地过滤，把结果写入 workerList/total，并调用 handlePageSizeChange 回到第 1 页。getWorkerList 在新增、改名、启停、删除等操作后，以及页面初始化时重新取全量列表，却直接把 res.data 同时赋给 allWorkerList 与 workerList、把 total 设为全量长度，没有重用当前 search，也没有校正当前 pageNum，最后只按旧页码切片。
- 可见场景一：搜索词仍显示在输入框，改名或启停成功后触发 getWorkerList，表格却恢复展示所有 Worker；用户看到“搜索条件与结果不符”。可见场景二：当前在较后页，删除末页若干 Worker 后全量长度减少到不足该页，接口成功且 total 更新，但 showWorkerList 为空，直到手动切回有效页。二者均为页面状态，不表示后端删除/更新失败，也不绕过 Worker 权限。
- 边界与去重：已有 F-276 是数据源列表不同请求乱序导致旧响应覆盖新筛选；本项即使只有一个顺序完成的刷新也会发生，因为刷新代码忽略当前筛选并沿用旧页码。Worker 搜索的异步重复请求乱序需另测，不在本项确认范围。
- 建议：将服务端全量结果作为唯一原始集合，当前 search、分页和 total 从它派生；每次刷新与操作完成后重算过滤集合，并把页码限制到有效范围。搜索输入变化/提交策略要一致，不能显示一个条件却渲染另一集合。多次请求时再增加代次约束。
- 回归验收：先搜索到少量 Worker，分别改名、启动/停止、新增、删除、取消新增后刷新，断言输入条件、结果和总数始终一致；在末页删除到页数减少，断言自动回到最后有效页或第一页而非空页。覆盖无结果、清空搜索、不同页大小、READ-only 与 MANAGE；隔离浏览器/HTTP 桩，不对生产 Worker 做启停或删除。本轮未运行页面或接口。
- 依据：frontend/src/views/system/cluster/workerList.vue:23-33,462-468,475-516,520-595；WorkerController.java:62-76；tests/frontend/ 目前未见 Worker 列表专门复测流程。仅静态状态链检查。

## F-449 [P2 确认分页空页] 集群末页删除后列表重载不校正旧页码

- 执行链：Cluster.vue 的本地 Page 由 page/size/total 控制；getClusterList 在删除成功后按当前 searchData 拉取新列表并更新 total，但只有传入 searchType 时才把 page 重置为 1。handleConfirmDeleteCluster 调用 getClusterList(this.searchData)，没有传 searchType；成功回调直接按旧 page 对缩短后的 resourceData 切片。
- 最小场景：假设每页 20 条，共 21 个集群，用户在第 2 页删除唯一一条且该集群没有 Worker（后端允许删除）。列表重载返回 20 条，total=20、父组件 page 仍为 2、showData=[]；剩余 20 条实际存在，但页面呈空表。当前 view-ui-plus Page 组件的 total watcher 只钳位内部 currentPage，不向父组件 emit update:modelValue/on-change；父组件仍按旧 page 切片，分页控件可显示第 1 页而表格空白。搜索条件保持不变即可触发，不要求并发请求乱序；直接修改描述使当前条件不再匹配、剩余数缩至前一页时也可能出现相同现象。最终浏览器呈现仍需隔离复测。
- 边界与去重：F-448 是 Worker 列表刷新丢筛选及页码问题；本项发生在集群列表的不同组件和服务端筛选链，保留独立编号以覆盖集群删除/改名入口。F-276 在此页的扩展是旧响应乱序覆盖；本项单次顺序刷新也成立。后端会按集群归属和空 Worker 条件拒绝不合法删除，不据此称已删除非空集群。
- 建议：每次集群列表结果提交后根据新 total/size 校正 page，再切 showData；搜索新条件时回到第 1 页。删除成功后的列表请求也应使旧在途请求失效，避免与 F-276 叠加。
- 回归验收：隔离租户准备 21 个可删除空集群，末页删除后应展示仍有数据的有效页；覆盖搜索结果末页删除、描述修改后不再匹配、页大小改变、空列表、接口失败及 A/B 响应重排。禁止在生产集群删除或为测试创建大量生产 Worker。本轮仅静态检查，未调用删除接口或浏览器。
- 依据：frontend/src/views/worker/Cluster.vue:49-62,267-274,299-313,323-337,339-349；frontend/node_modules/view-ui-plus/src/components/page/page.vue 的 total/modelValue watcher；ClusterController.java:70-79,91-99；ClusterServiceImpl.java:83-96,105-113；frontend/src/components/function/cluster/ClusterHeader.vue:75-79。与 F-276/F-448 去重核对。

## F-450 [P2 确认详情状态回退] SSH 配置详情迟到响应可覆盖新选择或新建草稿

- 执行链：sshConfig/index.vue 的 selectRow 和 selectInitialConfig 都调用异步 loadDetail(id, editable)。loadDetail 等待 dmSshConfigDetail 返回后，只检查 res.success，随即无条件设置 selectedId、detail、form、secretTouched、testResult 和 isEditing；没有请求代次、当前所选 ID、clusterId 或编辑代次校验。handleCreate 则同步清空选择并初始化可编辑表单，也不使在途详情请求失效。
- 最小交错：点击配置 A，详情请求尚未返回；随后点击 B，B 先返回并显示；A 迟到后把选中行和表单改回 A，后续测试/编辑/删除将按 A 的 ID 构造请求。另一条交错是 A 请求在途时用户点击“新建”并输入草稿，A 返回后把新建表单替换成 A 的只读详情，草稿丢失。切换嵌入式 clusterId 时 resetSelection 也不取消旧详情，旧请求可在新集群上下文下回填旧配置；跨租户实际读写另受 F-289 的服务端授权问题影响，本项不新增跨租户结论。
- 2026-10-24 同一页面异步结果补充：handleModalTest 发出 A 的测试请求后，用户可切到 B；B 的 loadDetail 清空测试标记，但 A 迟到时 showTestResult 仍无条件写入当前页面，B 可能显示 A 的绿色成功或错误提示。这只证明 UI 标记错配，不代表 B 的 SSH 连接实际通过。handleUpdateKnownHostsAndRetry 同样在发出 A 的指纹探测后不冻结表单对象；若 B 已载入并进入编辑态，A 的响应直接赋给 this.form.knownHosts（此时是 B 的表单），再调用 handleModalTest 以当前 B 的 ID/表单测试。若用户随后保存 B，可能把 A 的候选指纹写进 B 的配置；是否成功保存取决于后续操作，不声称迟到响应本身已写数据库。
- 2026-10-24 保存回填补充：handleSave 先从 A 表单构造 payload 并发出 create/update，成功后 await loadList，再用响应 data 或当时的 this.form.id 解析回填 ID，随后 loadDetail 或 resetSelection，没有验证请求期间的表单代次。update 接口返回成功空 data：若用户期间切到新建草稿，当前 form.id 为空，A 更新成功后的回调走 resetSelection，直接丢弃新草稿；若期间切到 B，回调按 B 的 ID 重新加载并覆盖 B 的在途编辑。create 返回新 ID 时亦可把后来选中的 B 改回新建的 A。这里服务端写入仍针对发送时的 A payload，不据此说 A 更新了 B 的数据库行；问题在成功回调的页面归属。
- 边界与去重：需要详情响应重排或网络慢；单个顺序请求正常。F-256 是会话/锁/空间诊断同目标快照回退，F-276 是列表搜索结果重排；本项影响 SSH 详情选择与用户草稿，修复需要在详情层而不仅是列表请求代次。后端是否执行后续删除仍要用户再次确认，不能把此交错直接写成已经误删。
- 建议：每次选择、切集群、开始新建/复制/编辑时更新单调代次；详情响应只可在代次和目标仍匹配、未进入新编辑态时写入。取消在途请求可降低负载，但不能替代响应提交守卫。保存/测试的迟到结果也应绑定表单版本。
- 回归验收：隔离 HTTP 桩对 A/B 详情做 A 慢 B 快和相反顺序；A 在途时开始新建并输入草稿、切换 clusterId、取消编辑、复制配置；另将 A 的 testConnection 成功/失败和 probeKnownHosts 响应延迟到已切换并编辑 B 之后，断言 B 不显示 A 的测试结论、B 表单不混入 A 的指纹、不会自动用 B 参数重试 A 的结果，保存 B 不携带 A 指纹。延迟 A 的 create/update 响应及后续 loadList，让用户切换 B 或新建 C，验证成功回调不回填错误 ID、不清 C 草稿；服务端仍只按 A 的 payload 写入。最终选中项/表单/编辑态与最后一次用户意图一致。直接跨租户 ID 仍应按 F-289 单独验证。未运行浏览器或接口。
- 依据：frontend/src/views/sshConfig/index.vue:326-426,441-522；frontend/src/components/form/SshTunnel/SshTunnelField.vue:38-48,145-160；SshConfigController.java:59-99,108-137（update 成功返回空 data）；SshConfigServiceImpl.java:70-108,160-200,220-239；tests/frontend/ 未见 SSH 配置专门复测流程。仅静态异步时序核对。

## F-451 [P1 条件性安全策略错位] 环境 SQL 限制开关可并发发送相反操作，后到请求覆盖用户最后选择

- 前端执行链：env.vue 的 SQL 限制开关直接双向绑定 row.allowAllStatements；每次 change 立即根据当时布尔值调用 bindEnvParam(true) 或 unbindEnvParam，没有每行 pending 禁用、请求代次或完成后服务端重读。成功只提示，不对照当前开关；失败分支按该请求旧方向回写固定布尔值，catch 则翻转当前布尔值，也未检查期间是否发生第二次切换。
- 最小交错：环境原来未启用，用户快速点“启用”发请求 A，再点“禁用”发请求 B，页面最后显示禁用。若 B 的删除先到服务端、A 的绑定后到，B 可删除零行并返回成功，A 随后插入 true；两次请求都成功，元库最终启用而页面显示禁用。更需要安全回归的是反向：原来启用，用户先点禁用发 A、再点启用发 B；B 的绑定先成功，A 的删除后成功，页面最后显示启用而元库已无 true 参数。迟到的失败处理也可能把页面改回与用户最后选择相反的状态。服务端 bindEnvParam/unbindEnvParam 按 envId+key 操作，没有客户端版本/目标状态条件；现有重复键风险 F-421 可叠加，但本交错不依赖重复插入。
- 影响与边界：这里的 true 虽名为 dm_allow_all_statements，ConsoleQueryService 当前消费实现却在 true 时对非 READ 行为返回 CONSOLE_QUERY_ONLY_QUERY_MESSAGE；即 true 对普通查询通道是更严格的只读限制，不是放宽。页面显示“已启用”但元库最终无 true 参数的反向交错，可能使该环境普通 SQL 查询不再受这道只读门禁；单条 SQL 仍受其他权限、预检和数据源约束，不能宣称任意员工可执行任意 SQL。需要同一开关在前一请求完成前再次操作及网络/服务端重排；正常顺序完成不触发。F-418 是无 DM_DS_MANAGE 的角色看到不可用控件，本项要求具备该权限且两个写请求都能进入服务端。F-421 是同一键并发首次绑定产生重复行，本项是相反操作最终值与用户最后意图不一致。
- 建议：在单行操作完成前禁用开关，或用单一幂等“设置为目标布尔值”接口携带版本/CAS；响应只能更新对应代次，失败时从服务端重读而非翻转当前值。多管理员并发时还应定义冲突与审计语义，不能仅以浏览器本地序列化替代服务端版本控制。
- 回归验收：隔离环境用 HTTP 桩/屏障覆盖 false→true→false、true→false→true 的请求到达顺序与一成一败、两次成功、超时后服务端实际提交；断言页面、元库参数、执行门禁与最后获胜版本一致，权限不足仍由后端拒绝。MySQL/PG 目标数据源分别做只读预检对照，不在生产环境放宽 SQL 策略。本轮仅静态时序推演，未调用配置接口或执行 SQL。
- 依据：frontend/src/views/system/env.vue:210-214,663-701；DmEnvParamController.java:86-109；DmEnvParamServiceImpl.java:64-101；DmSysEnvParamMapper.xml:25-47；ConsoleQueryService.java:615-633（true 时拒绝非 READ）；F-418/F-421 既有记录。

## F-452 [P2 确认删除目标错位] 环境审批模板删除按钮可能删除当前选中项而非点击项

- 前端执行链：环境页审批模板下拉列表为飞书/企业微信模板显示逐项删除图标，点击任一项只向 removeTemplate(index) 传数组下标。确认后先执行 templateList.splice(index, 1) 移除点击项，却调用无参数的 handleRemoveTemplate()；后者发送的 templateId 是 ticketDataSelected.templateId（下拉框当前选中项），不是刚被点击的模板 ID。两者不同且当前选中项有值时，页面先隐藏 A、服务端实际删除 B；刷新后 A 会回来而 B 消失。若当前选中 ID 为空，后端拒绝空模板 ID，但 A 仍已从本地列表移除，失败分支不恢复列表。
- 后端与边界：ApprovalController.removeTemplate 要求非空 templateId，按会话 PUID 与所传类型交给 ApprovalProviderServiceImpl.removeTemplateById；飞书/企业微信的 removeAndRefresh 按该 ID 从对应主账号配置列表删除并刷新，不会知道前端原先点击的数组项。需当前选中项与点击项不同，或当前未选中；点击的正好是已选项且请求成功时目标一致。服务端按当前主账号处理，不能据此称跨租户删除。模板被环境引用时是否另有阻断/同步影响需隔离验证，不在本项断言。
- 建议：删除确认时保存点击项的 templateIdentity 和审批类型，请求明确使用它；请求成功后再更新本地列表或重拉，失败时保留原列表。删除正在被环境使用的模板应由后端按产品契约给出明确约束或失效提示。
- 回归验收：隔离账号准备同类型 A/B 两个模板，分别测试未选中、选中 A 删除 A、选中 A 删除 B、删除后刷新、接口拒绝/超时、确认框打开后切换审批类型；断言请求 ID 与确认项一致，成功前不改列表，失败不丢项，并核环境中已绑定模板的状态。飞书/企业微信分别覆盖，不触碰生产审批模板。本轮仅静态核对，未调用删除接口或运行浏览器。
- 依据：frontend/src/views/system/env.vue:301-322,903-929；ApprovalController.java:430-440；ApprovalProviderServiceImpl.java:906-949。

## F-453 [P2 条件性连接配置静默失效] PostgreSQL 会话参数设置失败后仍返回可用连接

- 执行链：PgConfigSpi 将数据源配置中的 clientTimeZone 写入 PgConfig，asDriverProperties 传入 CLIENT_TIME_ZONE。PostgresqlDsFactory.create 在 Driver.connect 成功后执行 SET TIME ZONE；该 Statement 的 SQLException 仅记错误日志而继续执行后续 setAutoCommit 并返回 DsObject。相同模式也用于可选的 client_encoding 与 intervalstyle 设置。调用层的 requestResource/createSession 因此收到“成功连接”，无法获知要求的会话参数未生效。
- 最小触发与影响：例如配置了 PostgreSQL 不接受的时区名，连接本身成功但 SET TIME ZONE 失败；查询会在服务器/驱动默认时区下继续，时间戳展示、导出或时间条件解释可能与用户配置不一致。若服务端拒绝其他 SET 或连接恰在初始化时断开，具体后续结果取决于 setAutoCommit/下一条查询是否也报错，不把所有情况都说成成功执行。PgConfig 当前只暴露 clientTimeZone；client_encoding 和 intervalstyle 需其他调用者显式提供相应 DsConfigKeys，不能误说普通 PG 页面均可配置后二者。F-376 涉未吞掉的异常导致物理连接泄漏，本项恰是异常被吞后错误地交付连接，根因与可见结果不同。
- 建议：把用户要求的会话初始化视为建连契约；任一 SET 失败时关闭原始连接并带上下文返回错误，或者明确把可忽略项从配置契约中移除。先校验可接受值，再用正确的参数/标识符处理，避免简单字符串过滤把合法配置静默跳过；不得在未经验证时标记测试连接成功。
- 回归验收：隔离 PG 15/16 分别以有效时区、无效时区、拒绝 SET 的账号/代理、建连后断开测试；成功连接需用 SHOW TIME ZONE 或当前会话查询验证值，失败不得返回 DsObject 且物理连接恰好关闭一次。若支持 client_encoding/intervalstyle，分别对有效/无效值做同样矩阵；MySQL 的 clientTimeZone 走驱动属性而非此 SET 路径，单独核驱动实际值。现有测试检索未命中该初始化失败矩阵，本轮没有运行数据库、服务或测试。
- 依据：PgConfigSpi.java:42-56；PgConfig.java:74-92；PostgresqlDsFactory.java:58-62,94-145；RdbSessionFactory.java:56-69；F-376。

## F-454 [P3 已知连接能力边界] MySQL/PostgreSQL 常规数据源地址不接受 IPv6 字面量

- 执行链：数据源动态表单为 host 提供独立 address/port 字段，前端 NetworkAddressField 默认把二者拼成 address:port；后端 DmDsConfigUiDataFactory.addressKvData 同样把两字段写为 DataSourceConfig.host。MyConfig/PgConfig.asDriverProperties 将 host 交给工厂，MySqlDsFactory/PostgresqlDsFactory.buildJdbcUrl 都直接 host.split(":")，仅接受切成 1 或 2 段的结果。IPv6 字面地址本身含多个冒号，形如 ::1、[::1]、[::1]:5432 经此路径均切出多段，抛 unsupported host format，无法到达 JDBC 驱动。编辑页的 splitHostPort 只对单冒号拆分，也没有把 IPv6 格式转为可用 JDBC URL。
- 定性与边界：源码证实常规 UI/配置路径不支持 IPv6 字面地址，但所读 .trellis/配置契约未找到必须支持 IPv6 的要求，故先列“能力边界/验收决策”，不直接认定违反已承诺功能。可解析到 IPv6 的 DNS 名称、另建 SSH 隧道或内部显式 CUSTOM_URL 的调用不属于上述字面地址路径；它们是否可成功还受驱动、DNS/TLS/隧道约束，未动态验证。只针对原生 MySQL/PostgreSQL，不据相似代码泛化所有插件。
- 建议：若产品需要 IPv6，明确 host/port 结构化协议及方括号规则，URL builder 不应按裸冒号切分；同时核 UI 初始化、保存/编辑回显、SSH+TLS 原始主机名及日志。若明确只支持 IPv4/域名，表单和服务端应给出早期、可理解的校验错误，并在部署文档写明。
- 回归验收：隔离 MySQL/PG 分别测试 IPv4、域名、裸 IPv6、方括号 IPv6、显式端口及默认端口、SSH 与 TLS 组合；断言受支持输入生成合法 URL 并能测试连接，不支持输入在保存/测试前给出明确错误。使用本地测试实例，不对生产数据源改地址。本轮仅静态审查，未运行连接或浏览器。
- 依据：NetworkAddressField.vue:151-173；DmDsConfigUiDataFactory.java:136-152；DmDsConfigUiPanelFactory.java:168-182,223-232；MyConfig.java:69-91；PgConfig.java:74-98；MySqlDsFactory.java:126-142；PostgresqlDsFactory.java:153-173。

## F-455 [P2 条件性 JDBC URL 参数混入] PostgreSQL 默认数据库名未编码即可覆盖连接属性

- 执行链：PostgreSQL 的 defaultCatalog 是普通数据源配置字符串。DmDsWebServiceImpl.resolveConfigMap 经 UiDataFactory.otherData/putField 原样保留该字段，PgConfig.asDriverProperties 将其作为 DEFAULT_DATABASE 传到 PostgresqlDsFactory.buildJdbcUrl；后者直接格式化为 jdbc:postgresql://host:port/defaultCatalog，没有对路径段做 URL 编码。工厂同时将配置 SSL 模式放在 Properties 中再调用当前 pgjdbc 42.7.10 Driver.connect(url, props)。
- 驱动语义只读核实：用仓库当前依赖的 pgjdbc 42.7.10 公共 Driver.parseURL 对纯内存参数作检查，不建立连接、不读证书。给 props 设 sslmode=verify-full、sslrootcert=/tmp/ca.pem、user=test，解析 jdbc:postgresql://localhost:5432/app?sslmode=disable 后返回的 PGDBNAME=app、sslmode=disable；即 URL 查询参数覆盖 Properties 中的严格 SSL 模式。若 defaultCatalog 本意是含问号的真实数据库名，实际会连接到问号前的另一个库；若输入附带驱动参数，则连接属性与界面配置不一致。是否能连上、是否造成数据读写或 TLS 降级，取决于目标库存在、账号权限、服务器策略及网络，尚未做真实握手验证。数据源管理者本来可选 SSL 模式，故不把此项写成无权限用户绕过配置；核心是字段边界破坏和连接目标/实际选项错位。
- 边界与去重：需 defaultCatalog 含 JDBC URL 保留字符且进入普通 PG 数据源路径。当前 PgConfig 没有暴露 CUSTOM_URL，不能把它当作此处普通 UI 的安全替代。F-454 是 host 的 IPv6 冒号解析边界；F-106 是 SSH+严格 TLS 的主机名不匹配；F-107 是超时属性类型，两者都不是数据库名注入 URL 查询参数。2026-10-24 MySQL 对照：MyConfig.defaultSchema 也直接拼 URL；当前 Connector/J 9.6.0 的 ConnectionUrl.getConnectionUrlInstance 对 jdbc:mysql://localhost:3306/app?sslMode=DISABLED 加显式 Properties(sslMode=VERIFY_IDENTITY) 的纯内存解析返回 database=app，但主机属性 sslMode 仍为 VERIFY_IDENTITY。带 ?user=other 的库名同样截为 app；因此 MySQL 有库名截断/URL 参数混入的配置边界，却不能按 PG 结果声称 URL 可覆盖显式 SSL 模式。未运行真实连接，其他驱动参数的优先级也不由这一例穷尽。
- 建议：构造 JDBC URL 时对数据库路径段使用驱动支持的编码/结构化 API，并对端口做数值范围校验；连接后核实际 catalog、SSL 状态与用户请求一致，特别是测试连接与保存后使用同一解析路径。对于合法含问号等特殊字符的库名，须确保可无歧义表示；若不支持，写入边界明确拒绝。
- 回归验收：离线 PG JDBC parser 矩阵覆盖普通名、空名、含问号/井号/百分号/斜杠的合法名称、URL 参数样式、Unicode 与编码异常，断言 PGDBNAME 与请求值一致且 sslmode 等显式安全属性不可被库名覆盖；隔离 PG 15/16 用不同数据库和 TLS 配置核真实 current_database()、连接加密状态及测试/持久连接一致性。MySQL 需扩大 Connector/J 矩阵并在隔离实例核 SELECT DATABASE()、显式 SSL 属性及用户/超时等实际配置，防止仅凭一个解析样本认为所有选项安全。不在生产数据源试探特殊名称。本轮未连接数据库或运行平台测试。
- 依据：PgConfig.java:46-52,74-98；MyConfig.java:38-46,69-91；DmDsWebServiceImpl.java:482-499；DmDsConfigUiDataFactory.java:298-331；PostgresqlDsFactory.java:42-100,153-173；MySqlDsFactory.java:40-92,126-142；本地 pgjdbc-42.7.10.jar 的 Driver.parseURL 和 Connector/J 9.6.0 的 ConnectionUrl.getConnectionUrlInstance 公共方法只读内存调用结果。

## F-456 [P2 确认缓存生命周期错误] DAO 对象缓存驱逐条件反向且环境缓存不参与清理

- 执行链：ObjectCacheDaoImpl.init 启动每 60 秒运行一次的 dal-cache-cleaner；对 user、worker、cluster、data source 四种缓存逐条判断 addTime.plusHours(1).isAfter(LocalDateTime.now()) 时收集并移除。对应 CacheEntry 的 addTime 在 new 时设为当前时间，所以条目未满一小时恰好会在下一次扫描中被删除；真正超过一小时的条目则不满足条件，会被保留。queryByDsId 等缓存未命中时重新读 DAO 并创建新条目，重复此循环。idEnvCache 虽有 queryByEnvId 写入，却完全没有定时扫描或 removeEnvCache 分支。
- 可见后果与边界：正常连续使用下，四类缓存有效时间至多约一分钟而非预期的一小时，增加元库查询与对象重建；环境缓存可在同一进程长期保留旧环境名/owner 或已删除行。早期驱逐本身不是权限绕过；对数据源/集群/Worker 的其他显式失效调用检索未命中，但必须沿各具体业务读取和更新链再判断是否造成跨租户授权错误，不在此项直接宣称。环境被删除后，queryByEnvId 可继续返回先前缓存的旧对象，具体下游效果需按消费者分支验证。定时线程 stop() 为空的进程内生命周期问题与驱逐条件不同，尚未在本项扩展为已验证资源泄漏。
- 2026-10-24 下游路径补充：RdpDsEnvServiceImpl.updateDsEnv 只更新环境表、无 idEnvCache 失效；此前已缓存该 envId 的同进程 Console 在 SecRulesEngineImpl.createSession 后会把旧 envCache.envName 写入 CheckerData。plus-sec-rules 的 Utils.checkRangeIncludeDomain 对 Environment 范围的 PREFIX/SUFFIX/INCLUDE 使用 domain.envName；AbstractCheckerSpiProvider.testSkipByRange 据此决定是否跳过规则。因此管理员改名后，名称模式的范围规则可能仍按旧环境名命中或漏命中；EXACT 使用环境 ID，不受此旧名称路径影响。需已缓存环境、改名后在同一进程执行受该名称范围约束的规则；规则具体是阻断/警告/脱敏取决于配置，不把所有规则一概写成失效。FetchRangeUtils 的环境范围展示也会读旧缓存名；环境删除后 EXACT 范围验证可把旧缓存对象误判为仍存在，但是否导致实际 SQL 执行还受数据源绑定与其他检查，未据此宣称已绕过。建议在改名/删除事务提交后清理环境缓存，并对规则域的名称与 ID 做一致性回归。
- 2026-10-24 集群路由补充：DmDsWebServiceImpl.persistUpdateDs 将新的 bindClusterId 写入 dm_ds，并调用 DmDataSourceNotify.onDsUpdate；通知递增 configVersion/同步凭据与 host，却没有清除 ObjectCacheDaoImpl.idDsCache。若该 dsId 在更新前已被 queryByDsId 缓存，QueryServiceImpl.createSession 用旧 DsCacheEntry.clusterId 构造 RSocketSendDTO、记录 session.clusterId/wsn，然后才按 dsId 读取新配置并向旧集群 createSession。RemoteDsSchemaService.genClusterSendDTO 与 DmDsConfigServiceImpl.fetchSqlParserParameters 也取同一旧 clusterId。因清理条件反向，正常预热条目可能在下一个 60 秒清理 tick 被驱逐，此窗口受时间影响；若清理未运行则更久。旧集群可能拒绝、无 Worker 或尝试用新配置连接，不能仅由路由代码断言跨租户数据泄露或查询成功；但保存返回成功后立即查询/取元数据不按新绑定路由是确定的状态不一致。需 updateDs 确实变更 clusterId 且旧缓存已预热。建议事务提交后按 dsId 失效本机及其他 Console 缓存，并在建会话时将权威 dsDO 与路由集群同一版本核对。
- 2026-10-24 环境/掩码补充：同一 persistUpdateDs 还可更新 dsEnvId，却不清 DsCacheEntry.envId。SecRulesServiceImpl.resolveCheckerRules 从旧 envId 读取 check_spec_id/sensitive_spec_id，QueryAnalysisServiceImpl 的普通查询预分析及 ConfigRServiceProvider.fetchSensitiveConfigByDs 的 Worker 配置 RPC 都依赖这份规则结果；SecRulesEngineImpl 也从旧 envId 取环境名称构造规则域。因此预热数据源缓存后，从有脱敏规则的环境 A 改绑到无绑定的 B，可能仍按 A 的策略处理；反向从无绑定 A 改绑到有脱敏规则 B，则在缓存窗口内可能仍得到 NOT_BOUND/空敏感规则而不启用 B 的脱敏。当前 configMasking 只对 DANGLING 拒绝，NOT_BOUND 是明示的可继续查询并记录观察，不把它误称为 fail-closed。实际是否出现原文字段还要满足普通查询授权、MASKING 特性启用、非 root、具体列命中、Worker 可达及其他规则不阻断；本轮未动态验证。修复需把数据源绑定更新与规则/掩码读取建立同一版本可见性，不能仅刷新 UI 环境列表。
- 建议：将过期判断改为当前时间不早于 addTime+TTL，并纳入环境缓存；缓存的权限/归属字段在对象更新、删除后还需明确同步失效或按权威数据库重查。保存 ScheduledExecutorService 并在 stop 时有界关闭。TTL、最大容量与多实例一致性需统一确定，不能只修比较符就把环境缓存或变更失效视为完成。
- 回归验收：可控时钟/手动调度模拟加入后 1 分钟、59 分钟、60 分钟、61 分钟，分别核 user/worker/cluster/ds/env 的命中及 DAO 查询次数；更新名称、owner/绑定、删除后检查旧缓存不再影响页面/权限/Worker 路由。并发 miss、定时清理与请求交错，以及多 console 实例分别测；停止 ApplicationContext 后清理线程应终止。当前没有运行定时器或测试，结论基于源码时间比较与调用链。
- 依据：ObjectCacheDaoImpl.java:67-143,256-319,405-427,445-473；UserCacheEntry.java:35-49；DsCacheEntry.java:35-47；ClusterCacheEntry.java:28-36；RdpDsEnvServiceImpl.java:83-108；SecRulesEngineImpl.java:66-82,117-128；SecRulesCheckSession4Batch.java:99-116；SecRulesServiceImpl.java:101-145；QueryAnalysisServiceImpl.java:242-263,350-379；ConfigRServiceProvider.java:124-140；plus-sec-rules/Utils.java:97-126,195-230；AbstractCheckerSpiProvider.java:98-110；FetchRangeUtils.java:103-119,149-165；DmDsWebServiceImpl.java:373-401；DmDataSourceNotify.java:63-69,101-106；QueryServiceImpl.java:143-181；RemoteDsSchemaService.java:73-83；DmDsConfigServiceImpl.java:353-365；ObjectCacheDaoImpl 在 cgdm-dao/src/test 中未检索到专项测试。

## F-457 [P2 确认数据源只读契约错位] MySQL readOnly 配置未落实到数据库会话

- 执行链：DataSourceConfig.readOnly 是可保存的普通 OPTIONS 字段；RdbSessionSpi.createSessionContext 将它写入 SessionContextDTO.rdbReadOnly，DsQueryEditorServiceImpl 的手工事务创建也从该配置设置 rdbReadOnly，QueryEditorController 则把配置值显示为只读默认值。MySQL 的 MyHooks.configSession 在设 schema、autocommit、隔离级别时将 setReadOnly 调用注释掉，MyHooks.setReadOnly 本身抛 UnsupportedOperationException；MySupportSpi.supportChangeReadOnly 返回 No，所以后续状态切换功能也不会将它设到连接。DefaultRdbSession.initSession 读取的 MyHooks.isReadOnly 是服务器全局 read_only 变量，而非当前会话/数据源配置。因此在可写 MySQL 主库上保存 readOnly=true 时，页面默认值可显示 true，而实际 JDBC 会话仍允许数据库账号权限范围内的写入，状态回读可能是 false。
- 边界与去重：这只确认数据源连接层的只读配置未生效，不等于普通用户能绕过平台 SQL 预检、对象 DML 权限、环境门禁或数据库账号权限。MySupportSpi 已把“交互中切换只读”标为不支持，但该标记不能使可保存的初始 readOnly=true 变成已执行。PgHooks.configSession 则在 PG 路径调用 Connection.setReadOnly；其数据库/驱动实际只读保证仍需隔离测试。F-451 是环境 dm_allow_all_statements 开关并发状态错位，本项是不同配置层。
- 建议：明确 MySQL readOnly 字段的产品含义。若要求连接层只读，应在创建事务/会话前通过驱动或数据库可验证的机制设置，失败时拒绝建立“只读”会话；若当前 MySQL 不支持，则不要提供可保存且显示为生效的只读配置。状态展示应分清“配置请求值”“驱动会话值”“服务器全局 read_only”，不能用服务器全局变量冒充本次连接设置。
- 回归验收：隔离 MySQL 8.0/8.4 的可写主库与只读副本、可写/只读数据库账号，分别配置 readOnly=false/true，核页面默认值、SessionContextDTO、JDBC 会话状态及受控临时表 INSERT/UPDATE 是否按契约一致；再对照 PG 15/16 的 readOnly=true/false、自动提交与手工事务。平台预检和数据库账户保护各自单独覆盖，不在生产库试写。本轮仅静态审查，未启动服务、连接数据库或执行写入。
- 依据：DataSourceConfig.java:72-85；RdbSessionSpi.java:38-67；DsQueryEditorServiceImpl.java:151-164；QueryEditorController.java:168-200；MyHooks.java:54-82,167-179；MySupportSpi.java:58-61；DefaultRdbSession.java:70-92；PgHooks.java:49-59,93-109；ConsoleQueryService.java:615-633,1273-1337。

## F-458 [P2 条件性大结果集内存风险] PostgreSQL 默认自动提交查询的 fetchSize=200 不启用驱动游标

- 执行链：PgHooks.executeStatement/explainStatement 为 PreparedStatement 设置 fetchSize(200)，但 DataSourceConfig.autoCommit 默认 true，RdbSessionSpi.createSessionContext 与 PgHooks.configSession 将其下发为 JDBC autoCommit=true；普通 SQL 工作台自动提交会话也维持该状态。当前依赖 pgjdbc 42.7.10 的 PgStatement.executeInternal 字节码只有在 fetchSize>0、结果不可滚动、连接 getAutoCommit()==false 且非 holdable 时才设置 cursor fetch 标志；autoCommit=true 直接跳过这一分支。DefaultRdbSession.receiveResultRows 中 3000 行/结果字节限制是在得到 ResultSet 后逐行 next() 才判断，不能约束驱动首次接收数据库结果时占用的内存与等待时间。
- 条件与影响：对未在 SQL 层附加 LIMIT 且数据库返回远大于平台展示限制的 SELECT，Worker 可能在展示 3000 行前先接收/缓冲大量行，造成高峰内存、GC 或超时；具体峰值取决于驱动协议、列大小、网络与结果规模，尚未做内存压测。手工事务 autoCommit=false 且其他游标条件满足时 fetchSize 可起作用，不说 PG 所有查询都不流式；MySQL 的 Integer.MIN_VALUE 流式设置走不同驱动语义，不把本项套到 MySQL。Statement.queryTimeout=30 秒和平台返回上限是其他保护，但不等于客户端接收大小上限。若业务 SQL 已有足够小的 LIMIT，风险不触发。
- 建议：对 PostgreSQL 大结果集使用明确的短事务/游标生命周期，并处理自动提交、结果提前关闭、取消、错误、普通查询与导出任务的事务语义；或在发送前通过受控 SQL 重写/服务端限制使数据库最多返回限额+1 行。不能仅把 fetchSize 数字调小，也不能在共享会话中为流式查询随意关闭 autoCommit 而改变用户事务预期。
- 回归验收：隔离 PG 15/16 用 10 万行以上含宽文本/二进制的 SELECT，在 autoCommit=true/false、在线/任务、正常/取消/超时、LIMIT 有无、不同 fetchSize 下测 Worker 峰值内存、首次结果延迟、服务器游标/事务状态与连接释放；结果展示仍遵守行数/字节限制且不会把用户事务悄悄提交/回滚。MySQL 8 单独核自身流式和限额。仅静态源码及当前驱动字节码检查，未执行查询或压测。
- 依据：PgHooks.java:49-59,112-134；RdbSessionSpi.java:38-67；DataSourceConfig.java:76-82；DefaultRdbSession.java:284-300,496-579；DmDsUtils.java:188-204,219-233；当前 pgjdbc 42.7.10 的 PgStatement.executeInternal 字节码 getAutoCommit 分支（只读 javap）。

## F-459 [P2 确认主账号下载契约错位] 同租户子账号结果文件通过授权检查后在下载服务被过滤并触发空指针

- 执行链：QueryEditorController.downloadResult 先要求 DM_QUERY_EXPORT，再调用 checkResultFile；DmAuthServiceForBizImpl.checkRoleAuth 对 puid==uid 的主账号直接放行，checkResultFile 对 ownerUid==puid 且 puid==uid 也明确允许主账号读取该主账号下文件。随后 downloadResult 取得物理文件大小后，调用 DsQueryEditorServiceImpl.queryUserFileByUniqueId；该方法仅在 fileDO.userId==uid 时返回文件行，否则返回 null，未保留主账号例外。Controller 随即对 fileDO.getFileUri() 解引用，导致 NullPointerException/HTTP 失败。子账号本人下载可正常通过这一步；跨主账号在前置检查被拒绝。
- 最小条件与影响：子账号已生成可读、非空的结果/导出文件，主账号知道 resultId 且 Worker 在线；主账号具有查询控制台入口（角色导出检查自动通过）。下载失败而非返回明确权限错误，且不遵守前置 checkResultFile 的授权语义。exportResult 路径只走前置检查与文件大小，然后 resultSetFileSaveAs 直接按 ID 取行，所以同一主账号对子账号源结果的“导出”与“直接下载”表现不一致；具体转换能否完成还受格式、掩码和 Worker 状态约束。本项不是跨用户任意读取漏洞，也不覆盖 F-43 的原始结果文件脱敏边界或 F-403 的失败文件状态门禁。
- 建议：统一文件可见性/归属的单一服务判断，在取文件行时复用 checkResultFile 的主账号与本人契约，或者若产品本意不允许主账号查看子账号文件，则收紧前置检查及导出/分页等全部入口；不可一处放行、一处返回 null。Controller 不应对可能为空的文件行无条件解引用，错误应为明确的业务状态。
- 回归验收：同一主账号的主账号与创建者子账号、另一子账号、跨主账号，分别持查询/导出角色和有效/失效文件 ID 调 fetchResultPage、exportResult、downloadResult；预期权限矩阵须在各入口一致，拒绝不泄漏文件 URI，允许者下载字节/审计正确，文件已删除/Failed/Worker 断线单独验收。使用隔离结果文件，不下载生产明文缓存。仅静态代码检查，未调用 HTTP、Worker 或浏览器。
- 依据：QueryEditorController.java:293-377；DmAuthServiceForBizImpl.java:166-179,202-217；DsQueryEditorServiceImpl.java:245-299,317-350；DmExecFileMapper.xml:36-46；F-43/F-403 既有记录。

## F-460 [P2 条件性异步导出失败] 关闭源结果页会抢先删除仍在排队的导出源文件

- 最小交错：用户从结果页提交格式转换，ResultSetRServiceProvider.convertFile 只是把读取源文件的 lambda 放入最多 20 线程/有界队列后立即返回导出 URI；此时导出任务尚未开始。用户关闭该结果标签，Result.vue.handleCloseResultTab 对源 resultId 调 closeResultWindow，并清空 exportState。Console 将 dm_exec_file 源记录无状态条件地标为 Delete。RemoteFileServiceImpl 的每分钟清理对 Delete 文件优先尝试物理删除，不受后续 Ready/Failed 容量淘汰所用的两分钟活跃保护与容量阈值限制。若清理先于队列任务 doConvertFile 的 existsFile 检查，源文件已不存在，转换走失败通知；被清空的标签也失去本地下载进度/trackId。
- 边界：需要导出任务排队或延迟启动，并在清理 tick 前关闭源标签；转换已经读完源文件的正常路径不受此交错影响。已打开文件的转换与物理删除是否互相阻断取决于文件系统和转换器读法，本项不宣称所有正在运行的导出都会失败。源文件 ID 与导出文件 ID 不同，问题不是关闭标签直接把导出文件状态改成 Delete。F-44 是通知早于导出建档，F-403/F-404 是产物状态/进度门禁，本项是源文件生命周期与仍待执行的任务未绑定。
- 建议：为导出任务建立源文件租约/引用，任务终态后才能回收源文件；关闭结果页只结束 UI 展示，不应立即删除被活跃导出引用的源。源记录删除与异步任务 claim/读取应有原子或可恢复的协同，不能只延长定时清理间隔。UI 若允许关闭正在导出的页，应提供独立持久的导出任务入口/trackId。
- 回归验收：隔离 Worker 将转换线程池全部占满、提交导出后关闭源结果标签，触发一次清理再释放队列；应能完成导出或明确阻止关闭并保持可恢复任务状态。另测转换已打开源、刚结束、转换失败、清理重试、多 Console、Worker 断线，以及普通未导出的结果关闭后可按策略清理。只用测试文件，不触碰生产结果缓存。本轮仅静态时序审查，未运行转换或清理任务。
- 依据：frontend/src/views/sql/components/Result.vue:792-847,1510-1524；QueryEditorController.java:273-286,293-315；DsQueryEditorServiceImpl.java:263-299；ResultSetRServiceProvider.java:97-139；RemoteFileServiceImpl.java:60-96,147-188,247-255；DmExecFileMapper.xml:48-62。

## F-461 [P2 确认展示契约错误] 旧工单 DML EXPLAIN 有不支持语句时，部分估算被展示为完整影响行数

- 执行链：DmlExplainPreInitHandler.executeOne4Unsupported 把不能原生 EXPLAIN、又没有字面量插入行数的 DML 结果标为 UNSUPPORTED，estimatedAffectedRows 保持 null；failedExplainCount 只在真实失败分支增加，跳过计数只在超大小/数量上限分支增加。ticketDetail.vue 的 dmlExplainDetailText 从非 null 的逐条估算求和，却仅在 skipped>0 或 failed>0 时选择“预计影响 N 行以上”文案；UNSUPPORTED 不参与此判定，所以混合结果会选择“预计影响 N 行”。
- 最小场景：旧工单含可估算的一行 INSERT VALUES 和无法原生估算的 PostgreSQL UPDATE。前者产生 1，后者为 UNSUPPORTED/null，跳过/失败计数均为 0；摘要显示“共 2 条 SQL，预计影响 1 行”，而不是至少 1 行且另一条未知。需要预分析活动已完成并有逐条结果；明细仍能看到不支持状态，不代表服务端一定按 1 行批准或执行生产。
- 区分：F-406 针对 v2 预检将部分和当完整风险输入，F-119 针对旧工单风险回写重建失真；本项只确认旧工单页面摘要的完整性标注错误。旧工单聚合函数对部分 null 求和已由 DmlExplainPreInitHandlerTest.partialNulls_sumNonNullPart 固定，不能把摘要文案当成准确行数证明。
- 建议：摘要按实际结果集合判断是否所有 DML 都有行数估算，把 UNSUPPORTED、无结果和其他 null 估算显式计入未知；只要有未知，非空部分和必须标作下界并显示未知条数。风险输入完整性应与 F-406/F-119 分别整改，不靠前端修文案解决。
- 回归验收：MySQL/PG 的全成功、全未知、成功+UNSUPPORTED、成功+FAILED、成功+超限跳过、SUCCESS 但估算 null，以及多目标/多语句组合；对照逐条状态、汇总文案、预计影响行数和风险字段，不允许部分和显示为完整值。浏览器级复测和翻译文案检查尚未执行，本轮仅静态审查。
- 依据：DmlExplainPreInitHandler.java:308-337,465-483,495-551；DmlExplainPreInitHandlerTest.java:115-143；frontend/src/views/ticket/ticketDetail.vue:1719-1730,1835-1868；frontend/src/locales/zh.json:4324-4332。

## F-462 [P1 条件性会话植入] URL JWT 与现有 Cookie 身份不一致时，续签把 Cookie 改成 URL 身份

- 执行链：JwtServiceImpl.verify 从查询参数、请求头、Cookie 中依次选 JWT，查询参数优先。JwtManager.preHandle 用选出的 JWT uid 加载账号并鉴权；在设置请求用户之前调用 refreshCookiePeriodOfValidity，之后调用 refreshJwtTokenPeriodOfValidity(request,response,userDO)。后者只读取请求 Cookie，却用刚才由优先级更高的 URL JWT 选出的 userDO 生成新 JWT，写回同名 Cookie。没有断言两个凭证属于同一 uid，也没有限定续签仅在实际使用 Cookie 鉴权时进行。
- 最小条件场景：浏览器已有用户 B 的有效 dm_jwt_token Cookie，又向 /api/entry/version/check 等受保护、无请求体的 POST 发送 dm_jwt_token=用户 A 的有效 JWT 查询参数；请求 Cookie 同时到达。服务端按 A 鉴权、响应为原 Cookie 名称设置 A 的新 JWT，浏览器接受后后续请求变成 A 的会话。攻击者必须持有可用的 A 凭证，并诱导 B 在 Cookie 会随请求发送的条件下发起该请求；不是未登录者无凭据提升权限。攻击者可借自己的低权限账号把受害浏览器切到该账号，属于会话植入/登录混淆；B 若在切换后输入敏感操作，后续影响依赖具体页面与交互。
- 边界：多数控制台接口仅允许 POST；普通跨站 GET 链接及默认 SameSite=Lax 的跨站表单不一定携带 B 的 Cookie。同站来源、受控同站子域、代理 Cookie 策略或其他可同时携带 Cookie 的请求才满足交错。没有运行浏览器/真实 HTTP，因此跨站可利用性依赖部署域、浏览器策略与 CSP。与 F-03 的主 JWT 脚本可读、F-11 的凭证撤销、F-231 的操作令牌用途混同不同，本项是多来源登录凭证优先级与续签对象不一致。
- 建议：登录会话只从一种明确定义的来源认证；若允许 header/URL token，严禁用该身份续签已有 Cookie，或在两种凭证同时存在且 uid 不一致时拒绝请求。不要在 URL 中承载长期主会话 JWT。按浏览器 SameSite/Domain/Path 组合明确安全契约。
- 回归验收：用户 A/B 两套隔离测试身份，对 URL/header/Cookie 三来源的单独、同 uid、不同 uid、过期/无效组合发无副作用受保护请求；断言请求身份、Set-Cookie、后续会话均一致。分别测同站 POST、跨站 POST、无 Cookie、用户禁用和 AK 轮换；不能把伪造 Request 对象的单测当成浏览器可达性证明。未发起任何真实账号请求或修改业务代码。
- 依据：JwtServiceImpl.java:70-115,132-170；JwtManager.java:173-197,230-275；VersionPromptController.java:35-50；WebConfigurer.java:127-135；RdpWebUtils.java:182-210。

## F-463 [P1 条件性已建立连接撤销失效] 账号禁用、退出或 JWT 到期后 WebSocket 仍可提交查询请求

- 执行链：WebSoInterceptor.beforeHandshake 只在建立连接时运行 JwtManager.preHandle，并把 uid/puid/角色写入 WebSocket attributes。WsChannel.afterConnectionEstablished 接受连接后，handleMessage 每次都调用 acceptChannel，再由 WsChannelStore.handleMessage 用握手时保存的 uid/puid 填充 WsQueryFO/WsLanguageFO，并派发查询/语言请求；没有再次校验 JWT、账号禁用状态、AK 版本或服务端会话撤销。ConsoleQueryService.offerQueryRequest 重查 DM_QUERY_CONSOLE 角色标签，但 DmAuthServiceForBizImpl.checkRoleAuth 主账号直接返回 true，子账号查当前角色而不看 user.disable；QueryServiceImpl 的 sessionId 按 uid 查询但不检查禁用状态。已经存在的查询 session 可继续使用。
- 最小条件场景：用户在合法登录并建立查询 WebSocket/执行会话后，管理员禁用该账号；已有 socket 未断开，客户端继续发送 RequestQuery 或 TxCommit 等消息。握手不会重新发生；主账号继续过角色检查，子账号只要角色标签未被移除也继续过该检查，然后沿原 uid 的会话进入查询路径。JWT 自然到期或另一个设备发起退出同理不会主动关闭此连接；正常本机前端退出会调用 closeWebSocket，故本项针对其他设备、非标准客户端、未关闭的旧连接及管理员禁用。
- 边界：已有连接、已知且属于该 uid 的 sessionId、对应权限/数据源与底层 DB 账号仍有效是必要条件；不是匿名新建连接或跨用户借用 sessionId。角色标签被撤销时查询/语言请求会被当前服务检查拒绝，但禁用状态与已授权主账号不受该检查覆盖。账号删除、Worker 断线、session 关闭等可能另行阻断。F-11 是未到期 HTTP JWT 在改密后的撤销问题，F-80 是 AK/SK API 禁用检查，F-462 是凭证来源混同；本项是 WebSocket 握手后状态不复核。
- 建议：为 socket 建立可撤销的服务端会话/认证版本，禁用、退出、AK 轮换时广播或按消息检查并关闭对应连接；消息执行前复核当前账号有效性，不仅依赖角色标签。多 Console 实例需传播撤销事件，且不能只依赖前端主动 close。查询中任务和已建立数据库 session 的取消/关闭策略需明确定义。
- 回归验收：隔离测试中建立 WebSocket 和查询会话，随后禁用主/子账号、移除角色、轮换 AK、让 JWT 到期、从另一设备退出；在同一连接上分别发查询、语言、事务提交/回滚，并观测拒绝响应、连接关闭、Worker 会话与审计。另测新握手被拒绝、重复连接、多 Console 节点和正常前端退出。未启动服务或执行 SQL；仅静态调用链确认条件性风险。
- 依据：WebSoInterceptor.java:51-81；WsChannel.java:77-166；WsChannelStore.java:67-103；ConsoleQueryService.java:141-154,179-235；DmAuthServiceForBizImpl.java:202-221；QueryServiceImpl.java:245-318；DmHomeController.java:161-180；frontend/src/components/layout/AppUserActions.vue:101-108。

## F-464 [P2 条件性生命周期泄漏] WebSocket 事件监听器在 Console 停止后仍留在进程级总线

- 执行链：WsChannel.init 向 DmGlobalEventBus 注册查询结果、语言结果、查询导出、审计导出、异步任务、驱动下载六个监听器，lambda 均捕获当前 WsChannel 实例。DmGlobalEventBus.add*EventListen 把监听器交给 Dami.bus().listen；WsChannel.stop 为空。UnifiedPostConstructUtils 在 Console 退出时确实调用 stop，但它无法解绑监听器。当前 dami-0.56.jar 的 Dami.bus 是静态单例；DamiBusImpl.listen 把监听器添加到 TopicRouterDefault 的 pipelineMap，TopicListenPipeline.add 每次追加到 ArrayList，未按主题/监听器去重；DamiBus API 明确有 unlisten 方法。
- 条件与影响：同一 JVM/类加载器内重建 Console Spring 上下文或重复调用 init 时，旧监听器仍持有旧 WsChannel 及其 editorApi/连接映射引用，新实例又注册一组。后续同一事件会同时投给新旧实例：旧实例通常找不到新连接而 Drop/额外处理，旧连接未正常清理时还可能收到重复消息；内存与旧依赖无法释放。常规整 JVM 退出会清掉静态总线，不等于每次进程停止都永久泄漏。插件类加载器是否共享 Dami 需在真实重载路径验证，不把热重载影响写成无条件发生。
- 建议：注册时保留每个 TopicListener 的确切引用，在 stop 中按 topic+listener 成对 unlisten，并关闭现存 WebSocket；初始化应防重复。避免无条件 unlisten(topic) 移除其他模块订阅者。若产品不支持同 JVM 重建上下文，也应明确生命周期约束并保证测试/容器优雅停止不保留旧监听器。
- 回归验收：同 JVM 连续 init→stop→init，给每个主题发送一条事件，断言只有新实例消费一次；旧实例可被回收、旧 socket 已关闭；并发发送/解绑、初始化中途失败、重复 stop 不抛错。当前只读核对源码与本地 dami-0.56.jar 字节码，未启动 Console 或发送事件。
- 依据：WsChannel.java:55-80,166-196；DmGlobalEventBus.java:32-103；UnifiedPostConstructUtils.java:40-51；DmConsoleLauncher.java:88-97；dami-0.56.jar 的 Dami、DamiBusImpl、TopicRouterDefault、TopicListenPipeline 字节码。

## F-465 [P1 条件性跨来源 WebSocket 请求] 握手允许任意 Origin，Cookie 可用时第三方页面可使用受害者会话

- 执行链：WebSoMetadata.registryWebSocket 对 /api/entry/ws/channel 调用 setAllowedOrigins("*")，WebSoInterceptor.beforeHandshake 只调用 JwtManager.preHandle，没有独立的 Origin allowlist。JwtServiceImpl.verify 在没有 URL/header JWT 时接受浏览器随握手发送的 dm_jwt_token Cookie。握手成功后 WsChannelStore.handleMessage 按握手用户身份接收 WS_REQ_QUERY 与 WS_REQ_LANGUAGE，并通过同一 WebSocket 返回结果；浏览器 WebSocket API 不受普通 fetch CORS 的读响应限制。后续 SQL 仍经角色、数据源/对象规则与底层数据库账号约束，不能说任意 SQL 都放行。
- 触发条件：受害者已登录，攻击者页面的 WebSocket 握手实际携带目标站 Cookie。现代浏览器默认 SameSite=Lax 通常不把 Cookie 带给跨站 WebSocket 握手，故普通不同站点网页不能据此宣称可利用；受控的同站不同源子域、显式 SameSite=None 的代理/部署配置，或其他会携带 Cookie 的浏览器环境才构成可达条件。代码中的 RdpWebUtils.newCookie 未设置 SameSite，实际 Set-Cookie 还可能受代理改写，需以部署响应与浏览器实测为准。即便没有已知 query sessionId，语言请求也能进入 createLanguageCtx；读取何种数据取决于数据源标识、请求类型及后续服务校验。不能把开放 Origin 单独等同于已验证跨站数据泄露。
- 建议：WebSocket 握手按可信前端来源做精确 allowlist，结合 Host/反向代理配置和 Cookie SameSite 策略；跨来源合法客户端应使用独立、短时、限权、不可由环境 Cookie 自动授予的 WS ticket。Origin 校验须覆盖握手前的实际部署入口，并保留服务端逐消息权限检查。
- 回归验收：隔离环境在同源、同站不同源、跨站三种页面来源分别验证握手携带 Cookie 与否、Origin 放行/拒绝、WS_REQ_ECHO/语言/查询回显；覆盖无 Cookie、无效/过期 JWT、合法独立凭证、反向代理 SameSite/Domain/Path 组合及 MySQL/PG 两类查询。不得向生产账号发起诱导请求。本轮仅静态审查，未运行浏览器或 SQL。
- 依据：WebSoMetadata.java:63-67；WebSoInterceptor.java:51-81；JwtServiceImpl.java:70-91；JwtManager.java:175-240；WsChannelStore.java:67-103；ConsoleLanguageService.java:89-108,164-187；RdpWebUtils.java:182-210。

## F-466 [P2 条件性停机阻塞] 查询 executor 关闭时对不响应中断的在途任务无界等待

- 执行链：ConsoleQueryService 作为 UnifiedPostConstruct，在 stop 中同步调用 QueryTaskExecutor.close；后者把 runTag 置 false、循环 interrupt/unpark 所有 worker，但只有全部线程状态为 TERMINATED 才退出。超过 3 秒只是重置日志计时并继续等待，没有硬截止或降级返回。worker 执行 QueryTask.doQuery，查询准备和结果轮询可进入元库、Worker RPC/网络等阻塞调用；Java interrupt 不保证这些外部 I/O 立即终止。DmConsoleLauncher/DmAloneLauncher 在统一停止流程中串行调用每个 stop，因此一个卡住的 QueryTaskExecutor.close 会阻断后续 bean 停止。
- 条件与影响：停机时恰有工作线程卡在不响应中断且无有效超时的调用。即使多数正常 RPC 有超时，也应测慢连接/超时失效/底层故障路径；本轮未证明某个具体 RPC 永久阻塞，故不声称常规停机总会挂住。线程是 daemon，强制杀 JVM 可结束它，但无法保证既定的优雅关闭、后续组件释放和重启时间上界。F-39 是 HashedWheelTimer 未停止且关闭后仍能排队；本项是 worker 无界等待，二者需要分别处理。
- 建议：关闭先拒绝新任务、取消排期并通知在途任务，worker 等待设置可观察的整体期限；到期记录未收敛的 query/session 与线程，继续执行其他资源的关闭或采取明确的失败退出策略。数据库/Worker RPC 还应具备独立的连接/读取/执行超时，不能只靠 Thread.interrupt。
- 回归验收：隔离任务桩分别模拟正常结束、可中断等待、不响应中断的 I/O、RPC 超时失效，以及 10 个 worker 中 1 个/全部卡住；断言 stop 在约定上限内返回或明确失败，后续 UnifiedPostConstruct.stop 仍可按策略运行，未完成 query/session 的终态可对账。不得用生产数据库做阻塞注入。本轮仅静态调用链检查，未启动服务或执行测试。
- 依据：QueryTaskExecutor.java:44-105,130-148；ConsoleQueryService.java:98-139,235-308,761-789；UnifiedPostConstructUtils.java:44-51；DmConsoleLauncher.java:88-97；DmAloneLauncher.java:83-99。

## F-467 [P2 条件性测试连接假失败] 保存清理临时证书与并发测试连接争用同一上传引用

- 执行链：AddDataSource.vue 的“测试连接”和“保存”按钮分别只看 testConnectionLoading/addDatasourceLoading，均可在另一请求未完成时继续点击；两者通过 DataSourceInfo.buildDsSubmitPayload 提交同一草稿的 configMap，其中新上传证书字段是 format://upload:id 引用。服务端 testConnect 与 addDs/updateDs 分别执行 resolveConfigMap→DmDsConfigUiDataFactory.sshSslData→UploadService4CertificateImpl.readCertificateData→LocalFileServiceImpl.consumeEditing。保存成功后 addDs/updateDs 调 deleteCertificates，consumeEditing 后 deleteRecord 删除同一 EDITING 附件及物理文件。测试请求在保存清理之后才解析该引用时，consumeEditing 找不到记录；testConnect 的 resolveConfigMap 位于其连接 try/catch 之外，故可能成为 HTTP 错误/前端 catch 提示，而不是 ConnectDsResultVO.success=false。保存的持久配置已在清理前读入证书，不因此必然损坏。
- 最小交错：用户选 MySQL 或 PostgreSQL TLS 模式并上传新的 CA/客户端证书，点测试后立即点保存；保存请求先到服务端并完成证书解析、持久化及附件删除，测试请求随后进入 readCertificateData。两按钮的 loading 状态独立，页面没有冻结草稿/上传引用或序列化两个操作。若测试先完成证书读取，就不触发本项；无新上传附件、只用已保存证书的编辑也不触发。
- 影响边界：这是临时附件生命周期和并发请求的契约缺陷，用户可能同时看到“保存成功”与“测试连接报错”，误判新配置不可用；真实 Worker 连接仍取决于已保存配置、证书加载和缓存版本（F-105）。现有测试连接与保存路径总体差异已有进度台账，本项只记录可确定的同一附件删除交错，不把所有测试/保存不一致归于它。
- 建议：前端在任一操作进行时禁止另一操作或使用同一不可变草稿快照；服务端对证书上传附件建立短期租约/可重复读取语义，成功保存不能让已受理的测试请求失去输入。若测试在保存完成后再到达，应返回可解释的“草稿已提交/请重测已保存配置”，不能伪装成目标数据库连通性失败。
- 回归验收：隔离上传证书，分别控制测试解析在保存清理前、清理后、读文件中三种时序；覆盖新增/编辑、CA/双向 TLS、MySQL/PG、保存失败回滚、重复点击及页面跳转。核两个响应、最终持久证书材料、Worker 新建连接、附件行与物理文件清理。不得使用生产证书或数据库；本轮仅静态时序审查，未运行浏览器/HTTP/数据库测试。
- 依据：frontend/src/views/dataSource/AddDataSource.vue:67-89,312-376；frontend/src/components/function/addDataSource/DataSourceInfo.vue:740-760,825-837；DmDsWebServiceImpl.java:300-310,350-369,405-416,482-509,514-523；DmDsConfigUiDataFactory.java:187-304；UploadService4CertificateImpl.java:104-153；LocalFileServiceImpl.java:334-347,395-431。

## F-468 [已撤销，不计独立缺陷] 数据编辑页签的 IndexedDB 留存尚未被证明

- 原先把 storeActiveTab 调用 TabManager.setTabData 理解为表结果必然落盘，这一结论过强。LuckySheetDataView 确实把结果放入 tab.rawTableData；但 storeActiveTab 传的是 Vue 响应式 currentTab，未转换为普通对象，也未等待/处理 setTabData 返回的 Promise。当前 Dexie 4.0.11 的 Table.add 把对象直接传给 core.mutate；标准结构化克隆对 Proxy 抛 DataCloneError。本轮用本地 Vue reactive({currentTab:{rawTableData:{resultSet:[...]}}}) 的纯内存 structuredClone 对照得到 DataCloneError，进一步削弱“必然落盘”结论；但 Dexie 更新路径是否做了额外转换、旧数据行或浏览器差异，仍需实际浏览器检查。不能把 IndexedDB 中已有原始结果当成已确认事实。
- 可直接确认的另一件事是 storeQueryTabs 把含 SQL 文本的页签草稿按 uid 写入 localStorage，而前端退出未清除此键；这可能是明确的草稿恢复设计，现阶段没有产品保留期/退出语义证据，不将其独立定性为缺陷。正常单页签关闭会请求删除 IndexedDB 行；当前 UI 未找到“关闭全部”入口，不能引用其未删除分支作为正常场景。
- 后续隔离浏览器需在 MySQL/PG 数据编辑读取后切页签/离开/退出，检查 IndexedDB 实际写入成功或 DataCloneError、是否存在旧版本持久行、localStorage 草稿保留语义及无处理 Promise 拒绝；如确认写入失败，评估页签恢复契约；如确认结果落盘，再评估本地数据留存。未运行浏览器或真实数据库。本条保留编号说明撤销缘由，不计缺陷总数。
- 依据：frontend/src/views/sql/components/LuckySheetDataView.vue:790-803；frontend/src/views/sql/index.vue:289-301,1008-1028,1091-1114,1132-1184,1335-1386；frontend/src/views/sql/tabManager.js:1-49；frontend/src/utils/sql.js:1-10；frontend/src/components/layout/AppUserActions.vue:97-108；本地 node_modules/dexie/dist/dexie.js 的 Table.add。

## F-469 [P2 确认页面生命周期泄漏] SQL 页离开后仍保留 visibilitychange 监听并刷新旧页签

- 执行链：frontend/src/views/sql/index.vue 的 mounted 给 document.addEventListener('visibilitychange', 匿名箭头回调)，回调在页面可见时调用 this.handleGetDsSetting()。beforeUnmount 只解绑四个应用事件总线主题，没有 removeEventListener，也没有保存这个匿名回调的引用。document 持有闭包及旧组件实例；每次进入 SQL 页再离开都会追加一个旧监听器。
- 可见后果：若旧组件 currentTab.dsId 仍有值且 msgFromWs=false，切回浏览器标签会由旧实例调用 dmQueryFetchDsStatusConf；请求成功时还会修改旧页签支持/连接状态，有 sessionId 则尝试发 RECOVER_STATUS WebSocket 消息。多个旧实例导致重复请求；退出登录后旧实例仍可能以当前浏览器 Cookie 发旧数据源 ID 的请求，后端鉴权是否拒绝仍由实际账号/资源权限决定，本项不宣称越权读取。document 对旧组件及其中页签/可能的结果缓存保持引用也造成内存无法随路由卸载释放。
- 边界：需要页面实际 mount、离开并在以后发生 visibilitychange；若 currentTab 没有 dsId 或 msgFromWs=true，请求分支不触发，但闭包仍滞留。普通应用事件总线监听在 beforeUnmount 中被解绑，不能把它们并入本项；本项只针对原生 document 监听。
- 建议：保存稳定的 visibilitychange 回调引用并在 beforeUnmount 成对 removeEventListener；回调内只对当前活跃组件执行刷新。切换账号时旧组件请求应无机会发出，异步响应也需以当前页签身份复核。
- 回归验收：隔离浏览器反复进入/离开 SQL 页 3 次，切换浏览器可见状态，监视事件监听数量、状态 API 和 WebSocket RECOVER_STATUS 发送次数；卸载后应为零，单个当前页面只发一次。再覆盖退出/新账号登录、旧页签有 sessionId、msgFromWs=true、请求在卸载时返回；不使用生产数据库。本轮只读静态审查，未运行浏览器。
- 依据：frontend/src/views/sql/index.vue:295-305,312-315,1503-1544,1690-1695；frontend/src/components/layout/AppUserActions.vue:101-108。

## F-470 [P1 数据编辑草稿丢失] DATA 页签切换无确认即清空未提交变更追踪

- 执行链：handleChangeTab 对当前 DATA 页签先以 dataViewIsEditing 计算并写入 isEditing，但随后不论结果都调用 data-view.handleEmptyUpdate()。后者直接清空 addRows、deleteRows，并将每个 updateCellList[rowIndex] 置空；handleChangeTab 继续改 currentTab。模板按 currentTab.type === DATA 使用 v-if，离开 DATA 时 LuckySheetDataView 卸载并销毁表格。关闭单个页签有未提交确认，但普通切换没有。
- 后果与边界：这些数组是 dataViewIsEditing、表格 isEditing 和 handleSubmit 生成新增/删除候选的依据，切换后原 DATA 页签被判为无待提交增删改；返回时重新挂载的 handleGetTableData(..., mounted=true) 还跳过编辑确认。至少增删改追踪与待提交语义确定丢失；表格可见单元格值是否被旧 tab.options 意外保留取决于 Luckysheet 对 options 的引用/复制，不能仅凭静态代码断言每个显示值都丢失。若在途 SQL 生成/提交与切换重叠，还需单独验证异步响应绑定页签，不在本条断言数据库写入结果。
- 当前可达性限定：F-51 的 ResultSet 转换无条件抛错会先阻断普通数据编辑初次取数，故本条是该阻断修复后会暴露的确定性前端路径，不声称现版本已经通过正常页面完成了编辑复现。另 handleChangeTab 先把 isEditing 设为 true，随后清空追踪；角标可能暂时仍显示 true，下一次按追踪重算才会变 false，不能把角标立即消失作为必现后果。
- 最小条件：打开 MySQL/PG 数据编辑页签，新增一行、标记删除一行或修改单元格后，不点击提交，点击另一个页签，再回到原页签；检查未提交提示、addRows/deleteRows/updateCellList、表格内容和生成 SQL。只要初始 rawTableData.resultSet 正常，切换路径就会执行清空；不是仅在关闭页签时发生。
- 建议：页签切换前统一按未提交状态决定阻止、确认丢弃或完整保留草稿；不能先清追踪再尝试恢复。若选择保留，需同时保留 Luckysheet 当前单元格、行标记与原始定位键，并在重建后验证一致；若选择丢弃，则确认后明确刷新原始结果及 isEditing，避免视觉数据与待提交标记分离。异步请求需绑定发起页签和代次。
- 回归验收：MySQL 8.0/8.4、PostgreSQL 15/16 的隔离库各覆盖新增、删除、更新、组合操作，切换 DATA→QUERY/STRUCT/DATA→返回，确认/取消丢弃、关闭、路由离开与刷新；断言未确认不丢草稿，确认丢弃后视图/生成 SQL/编辑标志一致，提交成功/失败和在途切换不会写错目标。当前仅静态源码检查，未运行浏览器或数据库测试。
- 依据：frontend/src/views/sql/index.vue:110-160,1330-1359,1430-1475；frontend/src/views/sql/components/LuckySheetDataView.vue:118-134,319-345,626-690,771-790,938-947,1079-1085,1245-1247；frontend/src/mixins/sqlMixin.js:16-34。

## F-471 [P1 批量关页签跳过未提交保护] “关闭其他标签”直接删除 DATA/STRUCT 草稿及查询会话

- 执行链：页签右键菜单当前唯一可见操作“关闭其他标签”进入 handleTabAction(DELETE_OTHER_ALL)。它直接收集其他页签，调用 closesSession，批量 deleteTabData，然后把 tabs 改为只含被右键页签，并写 localStorage。这里没有调用 handleCloseTab 对 DATA/STRUCT 未提交编辑的确认，也不逐个检查 dataViewIsEditing/structViewIsEditing；普通关闭叉号才有该提示。
- 影响与边界：用户在一个 DATA 或 STRUCT 页签留下未提交编辑，再右键另一页签执行“关闭其他标签”，会丢掉被关闭页签的活动草稿与恢复入口。关闭会话请求未 await，且没有失败恢复；若是 QUERY 页签上未提交数据库事务，会话关闭的事务处理取决于后端，不在本项断言提交或回滚。若只存在一个页签或所有其他页签均无草稿，不发生未提交编辑损失。DATA 页签本地 IndexedDB 是否成功保存仍有 F-468 的验证缺口，不能假设它能恢复。
- 当前可达性限定：DATA 的普通初次取数受 F-51 阻断，故该类型草稿场景须在修复 F-51 后复测；STRUCT 草稿及 QUERY 会话关闭不依赖该转换路径。
- 建议：批量关闭与单页签关闭共用同一未提交检查与确认策略，确认前不得删页签、会话或本地持久记录；确认后批量动作应原子地更新当前页签选择和本地记录，明确会话关闭失败时的可见状态与重试语义。QUERY 未提交事务需有独立、明确的关闭提示/回滚契约。
- 回归验收：隔离环境分别在其他 DATA 页签新增/删/改、STRUCT 表结构编辑、QUERY 有草稿/有未提交事务时右键“关闭其他标签”，覆盖确认、取消、请求失败、重复点击和 3+ 页签；取消后页签/草稿/会话均保持，确认后清理准确且不删被保留页签。MySQL/PG 分别核对事务与会话最终状态。仅静态源码检查，未运行浏览器、服务或数据库。
- 依据：frontend/src/views/sql/index.vue:330-347,1283-1328,1330-1386；frontend/src/mixins/sqlMixin.js:16-35。

## F-472 [P1 条件性表格渲染异常] 关闭非当前页签会删除当前 DATA 表格的全局元数据

- 执行链：removeTab(key) 循环找到待关闭页签时，删除的是 window.luckysheetData[this.active]，不是 window.luckysheetData[key]。当前 DATA 页签的 LuckySheetDataView 在首次取数或挂载时将列元数据放到 window.luckysheetData[this.tab.key]，列标题渲染、排序直接读取 window.luckysheetData[activeKey].column。关闭另一个页签后，removeTab 即使仍以当前 DATA 页签为 active，也会调用 handleChangeTab(this.active)；key 未变，不触发 LuckySheetDataView 的 tab.key watcher 重新取数/重建元数据，组件继续挂载。
- 最小条件与影响：两个页签 A、B，B 是当前 DATA 表格、A 在 B 左侧；点击 A 的关闭叉号。removeTab 删除 B 的列元数据，剩余 B 仍为 active，后续 B 的表头重绘或排序会访问 undefined.column，导致表格交互异常。若随后主动刷新 B 的数据，正常取数会重建元数据，故不宣称永久损坏。关闭当前 DATA 页签或切换到另一个 DATA 页签时是否被挂载逻辑掩盖需分别验证。与 F-470 的未提交草稿清空不同，本项即使没有编辑也可触发。
- 当前可达性限定：正常 DATA 初次取数目前受 F-51 阻断；本项在 F-51 修复、缓存表格可恢复，或以隔离桩提供成功结果后才能通过实际表格交互验证，不宣称当前页面已动态复现该异常。
- 建议：按实际删除的 key 清理其元数据；如果关闭非当前页签，保持当前组件与 active 状态不变，不无条件再次 handleChangeTab。所有全局表格映射应按组件 mount/unmount 或页签生命周期成对管理，避免误删仍在使用的键。
- 回归验收：在隔离 MySQL/PG 数据编辑页签分别测试关闭左/右侧非当前 QUERY、STRUCT、DATA 页签，关闭当前 DATA 页签及只剩一页签；每次对保留表格执行表头重绘、排序、编辑、刷新，检查浏览器异常和元数据键与活跃页签一致。未运行浏览器/数据库，结论来自当前源码执行链。
- 依据：frontend/src/views/sql/index.vue:1357-1386；frontend/src/views/sql/components/LuckySheetDataView.vue:267,319-328,779-829,1059-1069。

## F-473 [P2 条件性数据编辑错页] 筛选/排序取数无请求代次，旧响应可覆盖新表格与分页元数据

- 执行链：LuckySheetDataView 的 WHERE、ORDER BY 输入框可连续按回车触发 handleGetTableData；查询按钮只受组件本地 loading 禁用，而取数方法设置的是父组件 setLoading，并未给本地 loading 赋值。每次 getData 从当前 tab 读取 condition/orderBy/offset/pageSize 发请求，响应成功后无请求序号或查询快照复核，直接覆盖同一 tab 的 rawTableData、whereKeyList、offset/pageSize、updateCellList 与 Luckysheet celldata。先发 A、后发 B，只要 B 先返回、A 后返回，最终输入框是 B 条件而表格与分页属于 A。
- 边界：同一授权表内的结果/操作依据错配，不等于跨租户泄露。每次 getData 在请求前还调用 handleEmptyUpdate；有未提交编辑时 handleGetTableData 会弹确认，须分别测确认/取消，不能把无编辑与有编辑交错混算。当前 F-51 阻断普通初次取数，需在其修复后或用隔离成功响应桩动态复现，本项不是现版本浏览器已验证行为。其他列表的旧响应问题已有 F-261/F-274/F-276，本项是独立的数据编辑表格/保存上下文。
- 建议：每次取数冻结表标识、条件、排序、分页和请求代次；仅当前代次且仍对应当前页签的响应可提交表格、元数据及 loading/错误。未提交编辑确认应先确定丢弃策略，再清变更追踪；失败不能留下“新条件输入+旧结果但无过期提示”的可编辑状态。
- 回归验收：隔离 MySQL/PG 表以受控延迟交错 A/B WHERE、ORDER BY、分页、刷新与失败/取消，覆盖 A慢B快及相反顺序；最终输入条件、列/行、offset、总数、行定位键和生成 DML 均属同一已提交快照。再测离开页签、组件卸载后旧响应与未提交编辑确认。未运行浏览器/数据库或注入响应。
- 依据：frontend/src/views/sql/components/LuckySheetDataView.vue:110-135,771-947,1255-1354；frontend/src/views/sql/index.vue:158-163,986-988,1450-1475。

## F-474 [P1 同类表结构页签状态串用] STRUCT→STRUCT 切换不按页签身份初始化并沿用旧 SQL 预览

- 执行链：SQL 页面只用 currentTab.type === STRUCT 的 v-if 挂载一个 StructView，没有用 currentTab.key/tabId 作为组件 key。切换两个 STRUCT 页签时组件实例继续存在，prop tab 指向新对象；StructView 唯一初始化 watcher 监听 tab.editorType，且仅当 !tab.init 且 editorType 的值变化时调用 getSchemaAndInitData。两个 EDIT_TABLE 页签的 editorType 相同，切换不会触发该 watcher；组件局部 activePanel、sqls、sqlString、sqlStale、permission 也没有按页签身份重置。
- 可见后果：从已打开的“编辑表 A”直接新开“编辑表 B”或切到尚未初始化的同类型 B，B 的 tab.init=false，表单工作区 v-if 不显示，定义/结构读取均不会启动。若 B 曾初始化过，组件会显示 B 的表单，但组件级 SQL 预览、权限标记和面板选择先沿用 A 的值；tab.formData watcher 在 B 已初始化且旧 sqlString 非空时会把 sqlStale 置 true，故不能断言旧脚本此时仍可直接点击执行。若 B 未初始化，主工作区本来就不显示。由 QUERY/DATA 切回 STRUCT 会重新挂载，首次 watcher 可以正常初始化，本项限定同类型 STRUCT 之间直接切换。
- 在途初始化交错：A 的 getSchema 已发出、尚未返回时切到同为 EDIT_TABLE 的 B；A 的定义响应返回后，getSchema 通过当前 this.tab 写入 B.schemaDef 并 initData(B)，接着 initSchemaEditor 又从当前 B 读取目标去请求 B 的表结构，最后把 B 标为 init=true。若 A/B 所属数据源或方言不同，B 的表结构可能被 A 的定义 schema 解释；即使同方言，完成状态也来自跨页签混合请求。只有 A/B 的 editorType 相同且切换时组件保持挂载才是此交错，不推断每次都会造成 SQL 执行。
- 建议：以稳定 tabId/key 隔离 StructView 实例或让 watcher 监听页签身份并在切换时安全取消旧请求、初始化新页签；SQL 预览、生成权限、执行报告及 loading 要绑定生成时的页签与表单版本。切换期间不得让旧脚本在新 levels 下使用；已有页签草稿应保留而不是重新初始化覆盖。
- 回归验收：隔离 MySQL/PG 下建立 A/B 同为 EDIT_TABLE、A/B 同为 CREATE_TABLE 及 EDIT_TABLE→CREATE_TABLE；分别测试 B 首开、B 已初始化、A 有有效预览/无预览/正在生成、A/B 不同数据源或表。切换后 B 应显示自身表单与预览，旧请求不能覆写；立即执行和提交工单只允许 B 当前确认的脚本与 B 目标上下文一致。还要覆盖 QUERY→STRUCT 的正常重挂载。只读静态审查，未运行浏览器或 SQL。
- 依据：frontend/src/views/sql/index.vue:147-159,735-940,1430-1475；frontend/src/views/sql/components/StructView.vue:35-61,125-150,261-285,474-514,537-576,706-772。

## F-475 [P2 条件性查询会话遗留] 重开已有手动事务 QUERY 页签生成新 sessionId，却不关闭旧会话

- 执行链：handleAddTab 发现已有相同 key 的 QUERY 页签时，直接再次调用 createSession(this.currentTab)，后者调用后端 createSession，并用新返回的 sessionId 覆盖该页签原值。DsQueryEditorServiceImpl 在 autoCommit=false 时每次生成新的 UUID 并创建真实 Worker 会话。后端 QueryServiceImpl 只在相同 sessionId 已存在时关旧会话，不知道前端此前页签 ID。前端此分支没有先对旧 sessionId 调用 closesSession。关闭页签时也只读取当前新 ID，因此旧 ID 不再可由该页签显式关闭。
- 条件与影响：用户通过数据源树再次打开同一逻辑手动事务 QUERY 页签（key 相同）。旧会话若已有未提交事务，可继续占用 JDBC 连接/锁直到 Worker idle 清理或其他外部清理；即使尚未执行 SQL，也占用会话容量。自动提交模式打开页签只分配 UUID；实际查询会按需创建 Worker 会话，但 ConsoleQueryService 的正常完成路径通过 processAsyncQueryReturn/waitResultDown 关闭它，因此不能把正常已完成的自动提交查询算作稳定遗留。仅旧查询仍在途或关闭失败的交错需要另验。Worker 每 5 秒检查 idle，实际超时取决于数据源 maxIdleTimeSec；不宣称永久滞留，也不假定旧事务会提交。
- 建议：已有页签复用时不要无条件重建会话；确需重建时，先明确旧事务处理（提交/回滚确认），以可追踪的旧 ID 关闭或可靠补偿，再发布新 ID。创建失败时保留旧页签和旧会话身份；并发重开需序列化，避免较早响应覆盖较新的 ID。
- 回归验收：隔离 MySQL/PG 分别设置自动提交开/关；自动提交执行前/执行中/完成后再次打开，手动事务已有未提交锁、首次重建失败、旧会话关闭失败、连续双击重开、关闭页签；核 Worker 会话数、旧 ID/新 ID、数据库锁及事务回滚、前端显示与审计。仅静态源码检查，未建连接或执行 SQL。
- 依据：frontend/src/views/sql/index.vue:735-763,1388-1411；QueryEditorController.java:116-128；DsQueryEditorServiceImpl.java:138-163；ConsoleQueryService.java:461-465,690-697,735-750；QueryServiceImpl.java:144-191；SessionManagerImpl.java:73-82,129-141,243-263。

## F-476 [P2 条件性 Faker 关闭未收敛] START 刚返回即 CLOSE 时，未进入 run 的 worker 使等待退出抛空指针

- 执行链：FakerEngine.start 将状态设为 RUNNING，waitThreadStart 先把 producer/writer/logger 对象加入 workers，再逐个 Thread.start；各 worker 的 workThread/logThread 只在 run 开头赋值。START RPC 在 thread.start 调用完即可返回，不等待每个线程进入 run。另一请求或任务取消随即关闭会话时，FakerTools.close 调 engine.stop(true)，FakerEngine.waitThreadExit 先 shutdown 各 hook，随后循环调用 isTerminated；ProducerWorker/WriteWorker/LogWorker 的 isTerminated 直接对可能仍为 null 的线程字段调用 getState，抛 NullPointerException。
- 影响与边界：需要启动与关闭紧邻且至少一个新线程尚未进入 run；普通已启动稳定运行的线程不满足此空值条件。ToolObject.close 捕获并只记录 target.close 异常，仍通知 listener、置 closed 并移除 target；ToolSessionManagerImpl.closeSessionById 更早把会话从 map 移除。因此调用方可能观察到会话已关，而 FakerTools.close 的等待退出和后续日志清理未完成；迟到的 worker 通常会看到 COMPLETE 而退出，但未被本次关闭确认，不能直接称其永久运行或必然继续写库。取消与进程停机时应分别验证线程/连接实际收敛。
- 建议：在启动屏障内原子发布 worker 线程引用和启动状态，关闭端按同一生命周期协议处理尚未启动、启动中、已退出线程；等待退出使用有界 join/可观测终态，不能把 null 当作异常跳出清理。工具会话移除/资源关闭的成功语义须与引擎收敛一致。
- 回归验收：隔离测试用可控 ThreadFactory 将一个或全部线程停在 start→run 前，分别在 START 返回后、部分线程进入 run、全部线程运行时执行 CLOSE/取消/暂停；断言无空指针、每个 worker 退出、JDBC 会话释放、日志按配置清理、会话和异步任务终态一致。MySQL/PG 分别覆盖真实连接建立慢与写入中取消；不在生产库做竞态注入。仅静态源码检查，未运行线程调度或数据库测试。
- 依据：FakerEngine.java:83-96,139-193；ProducerWorker.java:71-113；WriteWorker.java:78-126；LogWorker.java:57-89；FakerTools.java:181-195；ToolObject.java:65-85；ToolSessionManagerImpl.java:122-140；AbstractToolSession.java:117-131。

## F-477 [P1 条件性 Faker 失败误报完成] 生成/写入线程建连失败可将引擎置 COMPLETE，任务按成功终结

- 执行链：ProducerWorker 和 WriteWorker 在 run 内创建数据库 Session；创建失败进入外层 catch，记录异常并重新抛 RuntimeException，但 finally 无条件调用 FakerEngine.stop(false)。stop(false) 在 RUNNING 时立即 CAS 到 COMPLETE、通知其他 worker 退出，不保存失败原因或目标完成证据。Thread 的 uncaughtExceptionHandler 再调用 stop(false)，但状态已是 COMPLETE。FakerTools.tailStatus 只将 engine.getStatus=COMPLETE 翻译成“Generator Task finish”，FakerAsyncTask 在下次 tick 看到 COMPLETE 即 finishTask，通用回调写异步任务 COMPLETE。普通 doWorker 内的非中断异常被捕获后继续循环，本项不把任一 SQL 失败直接等同线程退出。
- 最小场景：START 已返回，某个 producer/writer 创建 MySQL/PG Session 时因数据库不可达、账号失效或连接额度失败；该 worker 抛异常并触发 finally.stop(false)，其余 worker 被停止，写入可能为零或仅部分完成，工具会话仍存在，异步任务随后可被标为成功。若故障发生在首次 tailStatus 前，任务直接走 COMPLETE 分支；若已在跑，下一 tick 仍如此。与 F-132 的“工具会话不存在即完成”、F-59 的 BatchUpdateException 被吞及 F-60 的恢复竞态不同，本条是引擎内部真实失败被编码为成功状态。
- 边界：并非所有单次 SQL 错误都会使线程退出；doWorker 内异常被捕获并可继续，具体是否最终 COMPLETE 取决于 worker 退出/stop 交错。不能仅凭线程日志断言数据库事务是否已提交。FakerMonitor 的失败计数是进度信息，当前任务完成判定不检查它或目标数量。
- 建议：引擎区分自然达标、用户停止、启动/连接失败及写入失败；不可恢复 worker 异常以 FAILURE/UNKNOWN 终态传播到工具状态和异步任务，保留原始原因、已提交计数及补偿/重试语义。只有所有目标满足且相关线程收敛后才能发布成功 COMPLETE，不能用 stop(false) 同时表达失败和成功。
- 回归验收：隔离 MySQL 8/PG 15/16，在 producer、writer 的 Session 创建前/后分别注入连接拒绝、认证失败、连接额度、执行不可恢复异常及部分写入后故障；核任务终态非成功、错误原因可见、进度与实际行数一致，取消/暂停和自然达标仍分别正确。未运行数据库或线程故障注入；仅静态执行链确认。
- 依据：ProducerWorker.java:88-119；WriteWorker.java:104-134；FakerEngine.java:91-99,140-168；FakerTools.java:300-328；FakerAsyncTask.java:45-72；AsyncTaskServiceImpl.java:241-252。

## F-478 [P1 正常完成后工具会话留存] Faker 任务标 COMPLETE 时不关闭 Worker 工具会话或释放槽位

- 执行链：FakerEngine 自然达标后通过 worker finally 的 stop(false) 把引擎状态置 COMPLETE。FakerAsyncTask.executeTask 在 tailStatus 返回 COMPLETE 时仅调用 finishTask(null) 并返回；ScheduleExecutor 将 Future completed，AsyncTaskServiceImpl 只把任务行置 COMPLETE，没有调用 FakerService.close/ToolsService.closeSession。ToolSessionManagerImpl 的 sessionMap 仍持有 DefaultToolSession/FakerTools，getSessionCount 仍计入 maxToolsCount；其定时清理代码被注释，stop 也没有遍历关闭。FakerTools.close 只有显式关闭会话时才运行并按 keepLog 策略清日志。
- 后果与边界：即使生成/写入工作线程已结束，完成的工具会话和相关对象仍占用 Worker 的工具会话槽，连续正常完成任务可触及 maxToolsCount 并使新任务 createSession 失败。完成后的 JDBC 工作会话由 worker try-with-resources 关闭，不能将本项误写为每个成功任务都持有数据库连接/锁。用户手动点击关闭、Worker 进程退出会另行影响生命周期；当前代码没有自动 idle 清理。Console 元库 dm_exec_session 行与日志材料也可能留存，具体保留策略须按产品契约和实际清理路径核对，不在此断言永久磁盘泄漏。
- 前端核对：TableList 的生成弹窗在 COMPLETE 时只显示普通“关闭”按钮，调用 handleCloseModal 重置本地状态，不调用 dmFakerClose；“终止”按钮只对未完成态显示。因此正常用户完成后点击“关闭”并不会走显式工具会话释放。管理员直接调用 close API 或 Worker 进程退出仍是另行清理途径。
- 建议：在可信终态写入后可靠关闭工具会话，并保留供页面查询的终态快照/最后日志；关闭失败需可重试、对账和告警，不能先丢句柄。区分“任务完成”“会话释放”“日志保留”三个状态，用户查看历史不应依赖活会话长期存在。
- 回归验收：隔离 MySQL/PG 分别连续完成大于 maxToolsCount 个 FULL/INCREMENT 任务，核每次任务终态、Worker sessionMap 大小、元库 session 行、后续任务可创建、日志读取及 keepLog=true/false 保留策略；再注入关闭 RPC 失败、结果回包丢失及用户同时手动关闭，保证不重复生成、不丢历史证据。仅静态源码审查，未运行 Faker 或数据库测试。
- 依据：FakerAsyncTask.java:45-64；ScheduleExecutor.java:143-166；AsyncTaskServiceImpl.java:241-257；FakerEngine.java:135-190；ToolSessionManagerImpl.java:48-68,80-84,101-143；FakerTools.java:181-199；ToolsServiceImpl.java:140-155；frontend/src/views/sql/components/TableList.vue:914-928,2659-2677,2752-2778。

## F-479 [P2 条件性清理线程生命周期泄漏] SSO 临时令牌清理线程在 Console stop 后仍无限运行

- 执行链：CsrfTokenServiceImpl.init 以 ThreadUtils.runDaemonThread 启动 cleanerToken；线程每轮调用 csrfTokenMapper.deleteBeforeTime，finally 等待 60 秒，然后继续 while(true)。stop 方法为空，没有运行标志、interrupt 或 join。Console 的 UnifiedPostConstructUtils.doDestroyConstruct 会调用 stop，但旧线程不受影响；线程仍持有原 CsrfTokenServiceImpl 及 AuthDal。重新建立同 JVM Spring 上下文时新实例再启动一条线程，旧/新线程都对同一临时令牌表周期清理。
- 条件和边界：需要同一 JVM/类加载器内重建 Console 上下文或反复 init 新实例；正常整 JVM 退出会结束 daemon，不能称每次进程退出后永久泄漏。旧线程可能继续使用已关闭数据源而反复记错，也可能与新线程重复删除；删除以到期时间为条件，不能据此断言会误删未到期令牌。F-73 是 pullToken 不原子且不检过期，与本项的线程停止缺口不同。
- 建议：用可停止的调度器/运行标志管理清理任务，stop 成对取消、interrupt 并有界等待；重建前确认旧实例不再访问 DAO。临时凭据仍需在读取时自行校验有效期，不能以修复线程停止替代 F-73。
- 回归验收：同 JVM 执行 init→stop→init、stop 前/后数据库短暂失败、清理中 stop 和重复 stop，检查旧线程退出、只保留一个有效清理器、DAO 请求次数与到期记录清理正确；再测独立 JVM 正常停止。仅静态源码检查，未启动 Console 或数据库。
- 依据：CsrfTokenServiceImpl.java:31-74；ThreadUtils.java:190-197；UnifiedPostConstructUtils.java:36-51；DmConsoleLauncher.java:88-97。

## F-480 [P1 条件性钉钉应用令牌失效后不可恢复] cacheToken 无到期时间，SDK 过期异常绕过唯一清缓存分支

- 执行链：DingClient.getToken 首次调用 getApiToken 后把字符串存入 volatile cacheToken；没有保存 expiresIn、到期时间或定时刷新。retryCall 的 callApi 将缓存 token 传给 DingApi 的流程模板、创建/查询/撤销审批、电话/用户查询等请求。只有 catch(Exception) 的错误消息包含特定中文“不合法的access_token”时才置 cacheToken=null 并递归重试；SDK 抛出的 TeaException、ApiException 会先落入前面的专用 catch，转成 ThirdPartyApiException 后直接抛出，清缓存分支不可达。后续调用 getToken 仍返回同一旧值。
- 条件与影响：钉钉应用 access token 自然到期/服务端撤销，且下游 SDK 以 TeaException 或 ApiException 报失效时，可持续拒绝依赖应用 token 的审批读写及组织查询，直到 Provider/client 重启或其他恰好进入普通异常中文匹配分支。不同 SDK/接口的具体失效码和错误类型需用受控响应确认；普通 RuntimeException 若保留完全匹配文本仍可能触发已有刷新，不能说所有失效响应都无法恢复。DingLoginProviderSpi 的授权码换用户 access token 和通过该用户 token 取资料不走此 cacheToken；本项不指它们会直接失败。
- 建议：按 token 响应的有效期提前有界刷新；收到稳定错误码的无效 token 时原子清除并最多重试一次。区分 token 失效、权限不足、配额及网络错误，不能按自由文本或把所有 403 都当失效；并发刷新避免旧失败响应清除新 token。
- 回归验收：受控 SDK 桩依次返回成功 token、到期后的 TeaException/ApiException/普通 RuntimeException，以及权限拒绝/额度拒绝/网络超时；断言真正过期会重新取 token 并恢复，非过期错误不无限重试。覆盖两个并发请求、旧响应晚到和客户端停启；钉钉存量直连审批的创建/详情/取消与组织查询分别核对，MySQL/PG 目标库共用审批层。未访问真实钉钉或执行审批。
- 依据：DingClient.java:48,120-186,195-209；DingApi.java:69-75,99-149,165-183,193-226,243-275；DingApiRO.java:43-50；DingLoginProviderSpi.java:168-199。

## F-481 [P1 条件性MFA恢复权限边界缺失] MFA失效登录直接签发完整会话，重新绑定仅靠页面引导

- 执行链：已启用MFA的账号在密钥行缺失或状态非ACTIVE时，LoginMFAServiceImpl.isInvalidMFA返回true；LoginServiceImpl.loginDone在第一因素通过后直接调用genJwtToken并设置mfaInvalid，不创建MFA挑战。DmHomeController.commonLoginResult只检查needMore/needMfa就写入普通登录Cookie。JWT不含MFA恢复/受限用途声明，JwtManager逐请求核验用户、disable、accessKey和角色，未检查MFA状态；前端登录页虽显示“去处理”，也提供“稍后处理”进入主页。
- 条件与影响：账号的MFA状态确实变为INVALID或密钥行缺失，且攻击者已掌握有效第一因素（密码或可用外部身份），就能获得与正常完成MFA相同的普通会话，按该账号原有权限访问功能，直到状态恢复或会话失效。不是无凭据登录，也不表示可越过业务角色/数据源权限。若产品有意允许MFA丢失后的自助恢复，当前实现仍缺少服务端将恢复会话限制在重新绑定/退出等必要接口的边界。F-225是管理员资料更新失败导致意外失效的事务问题；本项即使是合法资料变更造成的预期失效也存在。
- 建议：明确恢复策略。优先使用短期、受限的恢复凭证，仅允许核验身份、重新绑定/关闭MFA和退出；敏感操作应要求已完成MFA或额外独立核验。恢复成功后撤销受限会话并重新签发正式会话；密钥行异常缺失应按故障/高风险状态处理，避免自动降级。前后端提示和服务端授权必须一致。
- 回归验收：隔离账号覆盖ACTIVE、INVALID、密钥行缺失、useMfa=false及全局MFA禁用；分别经密码和外部身份登录，检查Cookie/JWT用途、普通查询/导出/审批/权限管理接口是否被服务端限制、重新绑定所需接口可达、恢复后令牌轮换及旧恢复令牌失效。另覆盖F-225的更新失败窗口和F-229的并发状态回退；不对真实用户执行失效或登录测试。
- 依据：LoginMFAServiceImpl.java:215-223；LoginServiceImpl.java:295-307；DmHomeController.java:133-149；JwtServiceImpl.java:158-177；JwtManager.java:225-255；frontend/src/views/login/index.vue:118-134,420-434,474-484；frontend/src/router/index.js:271-290。仅静态执行链确认，未生成令牌、登录或调用受保护接口。

## F-482 [P1 条件性跨租户Worker配置操作] 驱动状态检查与下载未校验请求集群归属

- 入口：DmDsController.checkDriverStatus/downloadDriver 只要求可分配的角色标签 RDP_DS_MANAGE，直接把请求体 clusterId 交给 DmDriverServiceImpl；与同控制器 connectDs/updateDs 的 ownCluster(puid, clusterId) 不同，未核当前主账号对目标集群的所有权。CheckDriverVersionFO 对非空值仅校验最小值1，也没有授权信息。
- 执行链：checkDriverStatus 按 clusterId 从 dm_sys_worker 查询所有 CONNECTED Worker，逐个调用 refreshDriverVersion，响应携带 workerWsn 和可用状态；downloadDriver 异步运行 DmDriverDownloadTask，以同一未校验 clusterId 查 Worker。若目标驱动未准备好，任务可向这些 Worker 调用 deleteDriverResource、transferDriverResource 和 refreshDriverVersion，更新其驱动资源文件/运行准备状态。Worker RPC 信任 Console 调度，不会按原 HTTP 用户复核集群归属。
- 条件与影响：用户有 RDP_DS_MANAGE 标签、知道另一租户有效 clusterId、选用 Console 存在的 driverFamily/version，且对方集群有在线 Worker。状态入口可探测其他集群 Worker/驱动状态；下载入口在驱动待准备或需传输时可改变对方 Worker 驱动文件并消耗远端资源，可能与对方连接/驱动使用竞争。已准备的 Worker 可跳过传输，不能说每次调用都会删除文件；也不推断可上传任意字节或直接读取数据库凭据。
- 建议：两个入口均先用当前 puid 对 clusterId 做与 connectDs 相同的归属验证，并把授权对象传入异步任务或在入队前固定已校验的集群身份；服务层对非 HTTP 调用者明确可信边界。驱动全局下载与集群下发最好分别建幂等/互斥键，避免不同 uid 对同驱动并发重置。
- 回归验收：隔离两个主账号各建集群和在线 Worker，拥有同角色的A请求B集群的状态/下载须在任何 PluginManager 重置、Worker RPC或进度事件之前被拒绝；A自有集群正常成功。覆盖缺失/0/负值 clusterId、无在线 Worker、已有/缺失驱动、两用户同驱动并发、失败重试与进度归属；检查远端文件和运行连接不受拒绝请求影响。未发送下载请求、连接 Worker 或运行测试。
- 依据：DmDsController.java:125-138,200-208,275-290；CheckDriverVersionFO.java:23-32；DmDriverServiceImpl.java:79-145,322-337；DmDriverDownloadTask.java:84-113,220-307,309-315；DmSysWorkerMapper.xml:183-194；DriversRServiceProvider.java:45-55,75-114；ObjectCacheDaoImpl.java:400-411；SecRoleAuthLabel.java:108-112。静态调用链确认，未执行远端变更。

## F-483 [P2 条件性共享驱动下载竞争] 任务去重按用户/集群隔离，共享版本目录却无互斥

- 执行链：DmDriverServiceImpl.downloadDriver 用 uid、clusterId、driverFamily、driverVersion 组成 runningTasks 键，不同用户或不同集群对同一驱动版本可以同时入队。每个 DmDriverDownloadTask.run 起始都获取 PluginManager 中的同一个 DriverVersion 并调用 resetDriverVersion；AbstractDriverLoader.resetDriverVersion 对非用户管理的资源会删除该版本的共享可写目录并清空资源准备状态，随后 prepareDriverVersion 在该目录解析、下载并写 files.idx。驱动加载器此段没有按版本串行化。
- 最小交错：A 重置并开始准备共享驱动版本，B 对另一集群启动相同版本下载并删除同一目录/清除同一对象状态，A 继续写文件或向自己集群同步读取。A 可遇到文件消失、准备状态回退或传输失败，B 也可能读到交错的文件/索引。具体损坏与下载器、文件系统时序有关；不声称每次并发必然失败。对 file 类型资源 reset 会保留用户管理文件，但仍清状态，不能把所有驱动都描述成删目录。与 F-482 的跨集群授权缺失独立：两位用户各对自己集群执行也可触发。
- 建议：按实际共享资源身份（driverFamily+driverVersion+本地驱动根目录）串行化 Console 侧准备/重置，集群 Worker 下发可在版本准备完成后分别执行。若多 Console 共享同一目录或 Worker 被多个 Console 管理，需跨进程互斥或原子版本化目录切换；同一 Worker 的删除/传输同样按版本互斥。避免仅改 per-uid runningTasks 键却留下共享文件写入竞态。
- 回归验收：受控本地驱动目录、两个合法用户/集群并发同版本下载，阻塞A在重置后/写索引前启动B；确认最终 files.idx、所有文件哈希、准备状态、两个集群 Worker 状态均一致。覆盖同集群不同用户、不同集群同用户、不同版本、file资源、下载失败重试、双Console共享目录和进程中断；已存在 resolveTransferFiles 文件索引测试不覆盖此并发场景。本轮未下载驱动或触碰实际目录。
- 依据：DmDriverServiceImpl.java:119-140,259-269；DmDriverDownloadTask.java:66-100,120-163,271-307；AbstractDriverLoader.java:201-214,387-435；VerDef.java:380-393；DmDriverDownloadTaskTest.java:38-62。仅静态并发交错推演。

## F-484 [P2 确认数据源状态缓存不一致] 认证失败持久化为NoAuthentication，本机缓存固定为ConnectionFailed

- 执行链：DmDsServiceImpl.handleException把MySQL/PG等方言识别出的认证失败传给updateDsStatusIfNecessary(dsConfig, NoAuthentication)。方法在当前状态不同于目标时，把本机statusCache固定写为ConnectionFailed，却通过DmDsMapper.updateStatusByDataSourceId把数据库status写为NoAuthentication，并调用每个onDsUpdate；后者会递增配置版本并同步配置。
- 最小顺序：数据源原状态Normal，第一次密码认证失败后，持久化为NoAuthentication，但处理请求的Console缓存为ConnectionFailed。第二次相同认证失败时，fetchDsStatus只读本机缓存，ConnectionFailed仍不同于NoAuthentication，重复更新同一数据库状态、重复递增配置版本及通知。只要失败持续，此Console可对每次请求重复执行这些写/通知；其他Console或重启后若从数据库读取NoAuthentication则不一定重复。后续连接成功的resetStatus可把两端改回Normal，本项不声称永久错误或凭据泄露。
- 编辑后的反向错位：persistUpdateDs把dm_ds.status直接设Normal并调用onDsUpdate，但没有清除DmDsServiceImpl.statusCache。若此前本机因网络失败缓存ConnectionFailed，管理员保存新连接配置后元库状态为Normal、缓存仍为ConnectionFailed；随后新目标仍发生ConnectionRefused时，updateDsStatusIfNecessary看到缓存已等于目标而跳过写库，元库/列表继续显示Normal。此交错不依赖前述Authentication分类，属于同一缓存与持久状态不同步根因，合并本项。
- 条件与影响：方言异常分类命中Authentication、对应数据源仍存在、至少连续两次从同一Console处理失败；MySQL与PG的DetermineExceptionSpi均配置了密码认证失败文本。会产生无意义的元库写入/配置版本增长和通知放大，状态判断也不再反映持久状态。网络连接失败目标本身就是ConnectionFailed，不触发此错位。
- 建议：在数据库状态写入成功后将缓存设置为实际newStatus；若写库/通知失败，明确缓存失效或回滚策略，避免先更新缓存再失败造成另一种错位。多Console同时更新时考虑条件更新和跨节点失效，不以本地缓存当作唯一权威状态。
- 回归验收：隔离MySQL 8与PG 15/16，模拟第一次及连续多次同一密码错误、网络不可达、失败状态下编辑保存（新目标仍失败/已恢复）、恢复成功、两个Console交替请求、数据库UPDATE失败及onDsUpdate失败；断言持久status与本机缓存决策一致，未变化的状态不重复提升configVersion或广播，真实状态变化只通知一次。未连接数据库或发起认证尝试。
- 依据：DmDsServiceImpl.java:269-342；DmDsWebServiceImpl.java:376-401；DmDsMapper.xml:423-429；DmDataSourceNotify.java:62-72；MyDetermineExceptionSpi.java:26-42；PgDetermineExceptionSpi.java:25-41；RemoteDsSchemaService.java:111-120；QueryServiceImpl.java:179-190。仅静态顺序分析。

## F-485 [P2 条件性驱动就绪假阳性] 集群没有在线Worker时状态检查仍可返回available=true

- 执行链：DmDriverServiceImpl.checkDriverStatus先检查Console本地版本；queryConnectedByClusterId返回空列表时直接将available设为consoleAvailable并返回，未确认目标集群可执行连接。DmDriverDownloadTask.checkDriverStatus同样在空Worker时把本地就绪当作最终就绪，run可能发布COMPLETED/available=true。测试连接的DmDsServiceImpl.validateDriverReadyBeforeTestConnect会因available=true放行，但之后getVersion仍须向目标集群Worker请求；无在线Worker时下层按CLUSTER_HAVE_NO_WORKS_ERROR拒绝。
- 影响与边界：Console已有准备好的驱动、请求集群暂时没有CONNECTED Worker，状态接口会报告驱动可用，而真实测试连接/查询不能执行。前端手动点击“检查/下载”会先用runningCount阻止无Worker操作，但自动refreshDriverStatus直接调状态接口并把available映射为AVAILABLE、向父组件emit driverReady；runningCount自身可能滞后。即便页面拦住某些交互，服务端API契约仍自相矛盾。不能据此说无Worker仍可执行数据库SQL。
- 建议：明确区分Console本地驱动准备、每个目标Worker驱动准备及集群在线容量；若这个状态接口表示可用于目标集群，则空在线Worker应返回不可用/明确无Worker原因，测试连接前保留独立无Worker错误。下载任务应将“本地准备完成但尚未同步Worker”标为待同步，而非集群可用。
- 回归验收：MySQL/PG各选一个驱动，覆盖0/1/多在线Worker、本地已准备/未准备、Worker下线与状态查询交错、下载中途掉线/重连、前端自动刷新与手动按钮；返回available、进度终态、driverReady、测试连接和实际查询的含义一致。未启动Worker、浏览器或数据库。
- 依据：DmDriverServiceImpl.java:70-115；DmDriverDownloadTask.java:68-89,155-194,199-205；DmDsServiceImpl.java:234-266；QueryServiceImpl.java:77-84；DriverSelectionField.vue:133-136,309-313,328-345,448-492,504-509。仅静态执行链确认。

## F-486 [P2 确认驱动下载终态反转] 准备失败回调发布FAILED后任务继续发送进度和COMPLETED

- 执行链：AbstractDriverLoader.prepareDriverVersion在资源 analysis/resolve/索引写入异常时捕获异常，调用 progress.onError 后直接 return，不向调用者抛错；FileResourcePreparer.resolve遇到路径不存在/不可读时也会调用onError后正常return，外层prepareDriverVersion随后还会调用onComplete。DmDriverDownloadTask 的 onError 发布 FAILED；prepareDriverVersion 返回后，ensurePreparedResources 不检查该资源是否真的 prepared，继续 markCompletedResourceFiles 并发布 PREPARING/100%，随后 run 继续发布 SYNCING、尝试向 Worker 同步并最终发布 COMPLETED，available 由末尾状态检查决定。DmDriverServiceImpl 外层 catch 因无异常不再发布 FAILED。
- 最小场景：file资源路径在准备阶段不存在或不可读，或其他资源分析/下载抛错且 onError 正常返回；同一任务可出现 FAILED→PREPARING/100%→SYNCING→COMPLETED(false)，file路径分支在FAILED之后还可能先多发一次资源onComplete。前端 DriverSelectionField 对 FAILED 显示错误，但之后的非终态事件会覆盖错误状态，COMPLETED 又触发刷新。最终通常仍因不可用而显示 UNAVAILABLE，不能说数据库连接会被错误允许；问题是失败原因/终态被较晚进度抹掉，操作可能误以为执行到正常完成阶段。若后续同步读取又抛出未被内部捕获的异常，外层可能再次发布 FAILED，不适用固定终态。
- 建议：资源准备失败必须作为任务失败向上传播，停止本次同步并只发布一次失败终态；任务状态加单调转移/尝试ID，前端忽略同一尝试终态后的旧进度。异常细节应留在失败事件/可查询任务记录中，不因后续检查被清空。
- 回归验收：受控 file 资源路径不存在/不可读，并用 ResourcePreparer 桩分别在 analysis、resolve、写 files.idx 抛错，验证事件序列只出现单一FAILED终态、不触发 Worker删除/传输；再测部分资源成功、第二资源失败、正常全部完成、失败重试、旧事件晚到及前端状态/错误详情。现有驱动测试仅有文件索引和资源加载用例，未见此跨层终态专项；未运行测试或实际下载。
- 依据：AbstractDriverLoader.java:387-431；FileResourcePreparer.java:88-128；DmDriverDownloadTask.java:68-89,98-150,269-307；DmDriverServiceImpl.java:119-137；DriverSelectionField.vue:577-637。仅静态调用链确认。

## F-487 [P2 条件性数据源配置丢失更新] 编辑草稿无版本约束，非目标字段会覆盖其他管理员已保存配置

- 执行链：DataSourceInfo 编辑页把服务端配置转换为 addDsUiForm；getAddDsConfigMap 对除空 Password、已配置证书占位之外的所有表单字段组装 configMap，buildDsSubmitPayload 再带当前 clusterId/envId/instanceDesc。DmDsController.updateDs 只验证当前用户的数据源/集群授权；DmDsWebServiceImpl.persistUpdateDs 按 dsId 取旧行，mergeExistingConfig 用请求 map 覆盖当前完整配置，再将 host、账号、TLS 等基础/扩展项通过 updateById/upsertDsConfigs 写回。更新无 gmt_modified/configVersion 条件比较，也没有客户端草稿版本字段；onDsUpdate 在保存过程中才递增 configVersion，不能拒绝陈旧请求。
- 最小顺序：管理员A/B均打开同一 MySQL/PG 数据源，初始 host=H1、TLS模式=T1。A将 host 改H2并保存成功；B仍在旧页面仅改 TLS=T2，提交的整表单仍含 host=H1。服务按B的完整表单更新 host=H1、TLS=T2，A刚确认的连接目标被回退；两个请求均可正常返回成功。反向 A 只改 TLS、B 只改主机亦同。对于空 Password，前端会省略，后端合并时会读取当时持久秘密；不能把普通顺序的空密码草稿直接写成必然清除秘密。并发事务在旧配置读/写交错时仍需隔离验证。
- 影响与边界：需要同一数据源两个有管理权限的编辑会话或同一用户的陈旧标签页，不是无授权配置修改；回退后的实际连接由数据库账号、Worker缓存及会话路由决定。非密码字段包括连接地址/端口、TLS模式、默认库和集群/环境选择，具体旧值是否提交以当前可见表单字段为准。与 F-166/F-105 保存后缓存不失效不同，本项是持久配置本身被陈旧草稿回写。
- 建议：加载编辑配置时返回不可伪造的配置代次；更新以当前代次CAS校验并在冲突时拒绝、展示差异/要求刷新。若改为PATCH意图更新，也须为基础字段与配置KV提供同一事务的版本边界，明确密码/证书未修改语义；不要靠前端按钮loading替代跨页面/多人冲突控制。
- 回归验收：隔离两个浏览器/管理员对同一MySQL 8和PG数据源分别改 host、port、TLS、默认库、集群、环境、账号、密码/证书；覆盖顺序陈旧保存与事务交错、同字段与不同字段、保存失败/重试及单编辑正常成功。冲突时不回退先前提交值，响应明确提示，数据库 dm_ds 与配置KV、configVersion、Worker新建连接与审计一致。未运行浏览器、元库或目标库。
- 依据：DataSourceInfo.vue:405-452,778-835；DmDsController.java:274-296；DmDsWebServiceImpl.java:351-401,525-533；DmDsConfigServiceImpl.java:469-522；DmDsMapper.java:30；DmDsDO.java:35-63；DmDsConfigKv4DmMapper.xml:82-90；DmDataSourceNotify.java:62-72。仅静态顺序推演。

## F-488 [P1 条件性删除后事务仍可提交] 删除数据源未撤销已有手动事务会话

- 执行链：DmDsWebServiceImpl.delDataSource 在事务中清资源授权、将 dm_ds.life_cycle_state 改 DELETED、删除配置KV并发 onDsDelete；当前通知实现只再次清资源授权。该路径不按 dsId 查找/关闭 dm_exec_session，也未向 Worker 发取消、回滚或关闭。普通新查询经 ConsoleQueryService.createQueryCtx→DmDsConfigServiceImpl.parseLevels 会拒绝 DELETED/DELETING，所以本项不声称删除后可提交新的 SQL。
- 最小顺序：用户在删除前已对目标 MySQL/PG 数据源建立 autoCommit=false 的查询会话，执行一条 DML 且尚未提交；管理员删除该数据源并收到成功。该用户仍持有 sessionId，WebSocket 的 TxCommit 分支通过当前角色检查、按 uid/sessionId 找到旧会话、检查 Worker 在线及未执行后直接调用 QueryServiceImpl.commitSession；Worker SessionRServiceProvider 仅按 sessionId 找 SessionAgent 并调用底层 JDBC commit，未复核数据源生命周期或已清的资源授权。因此只要旧 Worker 会话未超时/断线，删除成功后仍可能使删除前的未提交 DML 持久化。TxRollback 同样可操作旧会话，但回滚通常是期望的清理能力，不作为问题本身。
- 影响与边界：需要删除前已建立且有未提交事务、用户仍有 DM_QUERY_CONSOLE 角色、Worker/数据库连接存活。若删除同时撤销的是用户角色或 Worker 被关闭，当前路径可被阻断；清数据源资源授权本身不在 TxCommit 分支重验。删除是否按产品语义要求等待、拒绝、取消或回滚在途事务须明确；若产品允许既有事务完成，也应让删除响应说明仍有待完成写入并保持可审计/可管理，而不能把 DELETED 当成已无后续写入。
- 建议：定义删除与在途事务的明确一致性屏障；可先置 DELETING 拒绝新执行、列举会话/作业，等待有界完成或显式取消并回滚，再转 DELETED。提交时核会话所属数据源的当前生命周期/撤销代次，但不能在数据库已提交后才发现状态变化；对正在提交的交错要用可审计结果未知状态。允许管理员选择保留事务时，显示剩余会话并保留必要配置/管理能力到收敛。
- 回归验收：隔离 MySQL 8 与 PG 15/16 各开手动事务，分别在未执行、DML未提交、COMMIT在途、查询在途和已提交状态删除；核删除响应、平台会话行、Worker JDBC 连接、锁、真实数据及审计终态。删除后普通新查询应继续拒绝；旧事务的提交/回滚应符合确定产品策略。覆盖 Worker断连/重连、超时回收与多Console。未执行删除、SQL或真实连接。
- 依据：DmDsWebServiceImpl.java:554-565；DmDataSourceNotify.java:95-98；DmDsConfigServiceImpl.java:289-301；ConsoleQueryService.java:144-215,912-918,1219-1252；QueryServiceImpl.java:114-135,234-255；DmExecSessionMapper.xml:35-45；SessionRServiceProvider.java:105-112,153-174；SessionAgent.java:396-414。仅静态顺序分析。

## F-489 [P1 条件性驱动文件完整性缺失] 分块传输失败或保留型短文件重传可被误认就绪

- 执行链：Console 的 DmDriverDownloadTask.resolveTransferFiles 包含已准备的 file 类型资源文件及 files.idx；当目标 Worker 任一驱动资源未准备时，syncFilesToWorkers 把全部传输文件发给目标 Worker。Worker 的 deleteDriverResource 调用 AbstractDriverLoader.resetDriverVersion；只要该版本含任一 file 类型资源，重置保留整个可写版本目录。transferDriverResource 用 RandomAccessFile('rw') seek(offset)→write(content)，没有在offset=0或完成时设置新长度，也不传预期总长/摘要。后续 refreshDriverVersion 对 file 资源主要检查文件是否存在，不校验内容长度/哈希。
- 条件与最小顺序一（截断传输）：任意需要同步的文件有多于一个分块；目标Worker已接收前缀块，后一块的RPC在写入前失败，Console的syncFileToWorkers捕获该Worker异常并继续后续文件，包括最后的files.idx。Worker目录里存在仅含前缀的文件，refreshDriverVersion从索引恢复FileDef后主要按路径存在认定准备完成，任务末尾可能COMPLETED/available=true。若错误发生在首块且此前无同名文件，则路径不存在，通常会保持不可用；若files.idx本身失败，结果也需按索引恢复分支分别验证。
- 条件与最小顺序二（旧尾部）：目标 Worker 版本目录已留同名旧文件 A（长度大于当前 Console 的新文件 B），但 files.idx 缺失或同版本另一个资源未准备，使 resolveWorkersNeedTransfer 将该 Worker 纳入同步。reset保留旧 A，按offset覆盖较短 B 后旧尾部仍留在文件中；files.idx 随后可成功传输，Worker按路径存在认定准备完成，状态可能available=true。若目标 Worker 本来全部准备好，当前任务会跳过传输；非file版本重置会删除目录，此旧尾部子场景不适用，截断传输子场景仍适用。
- 影响与边界：新下载文件的实际字节可与Console文件及文件索引表示不符，驱动加载可能失败或继续用旧/混合内容；具体JAR/TLS资源行为取决于文件类型和加载时机。默认MySQL Connector/J与PostgreSQL JDBC清单使用maven资源，分块中断子场景覆盖它们的较大JAR；旧尾部子场景需同版本存在file类型资源，不直接套到这两个默认清单。不意味着任意用户能通过HTTP选择字节或跨租户操作，入口授权缺陷另见F-482。
- 建议：把驱动文件同步作为带预期长度和摘要的版本化传输；写临时文件、校验长度/哈希后原子替换，再更新files.idx与prepared状态。若保持分块协议，offset=0先精确截断/创建独占暂存目标，拒绝缺块、乱序或旧attempt的块，最终校验后发布。file资源保留策略要与明确的新内容替换区分。
- 回归验收：先用普通会删目录的多块文件注入第二块/末块传输失败但让files.idx成功，核Worker不得把仅含前缀的文件标记就绪；再在受控Worker版本目录放长旧file资源，Console持短新文件，分别使files.idx缺失和同版本另一资源未准备后同步。两组均核最终字节、长度/哈希、文件索引、available状态和驱动实际加载。覆盖短变长、长变短、零字节、传输中断重试、重复offset及并发同版本下载；失败重试不得凭旧文件存在跳过修复。未创建或修改实际驱动文件、未运行Worker。
- 依据：DmDriverDownloadTask.java:199-253,269-307,471-503；DriversRServiceProvider.java:86-123；AbstractDriverLoader.java:201-214；VerDef.java:355-393；FileResourcePreparer.java:35-130；AbstractResourcePreparer.java:42-58；MavenResourcePreparer.java:60-165；dsc-common-mysql/dsc-common-postgres的drivers.xml；DefaultDriverLoaderFunctionalTest.java:146-165。静态字节写入语义与分支分析。

## F-490 [P2 条件性驱动下载资源耗尽] 无界线程池按用户/集群/版本去重，跨键并发无配额与停止

- 执行链：DmDsController.downloadDriver允许具备RDP_DS_MANAGE标签的用户反复提交驱动族/版本/集群。DmDriverServiceImpl构造Executors.newCachedThreadPool，runningTasks键由uid、clusterId、family、version组成；只有完全相同的键才拒绝新任务。不同用户、集群或版本各自排入新线程，任务在本地reset/prepare并可能下载依赖文件、再逐Worker逐文件分块RPC传输；没有全局/每租户/每集群并发上限、队列容量、下载字节/总时长预算。服务类也没有destroy/stop关闭downloadExecutor；daemon线程不会阻止整JVM退出，但同JVM上下文重建或长时阻塞期间仍可持有旧DAO/RPC对象。
- 条件与影响：需要多个可接受的任务键及耗时的驱动准备/传输；有效driverFamily/version由PluginManager查找，不是任意字符串就能触发网络下载，目标集群在线Worker数量影响负载。用户有管理标签，F-482的归属校验缺失还可扩大目标集群，但本项即使请求各自合法集群也可能占用过量线程、网络和磁盘，拖慢正常数据源连接/驱动管理。没有压测，不能断言当前默认驱动目录的确切最大并发量或必然耗尽。
- 建议：先统一按family+version保护共享本地准备（F-483），然后对每租户/集群Worker同步设置有界并发和排队容量；按任务标识提供可查询终态、超时/取消与进程退出清理。启动、停止和拒绝入队时保证runningTasks状态及事件收敛；跨Console共享目录仍需分布式互斥或版本化发布。
- 回归验收：使用离线驱动仓库/受控RPC桩，多个合法管理账号、多个集群和版本同时请求慢下载；核线程数、队列长度、内存/磁盘/网络限额、拒绝提示与进度终态，并覆盖重复同键、不同键、任务中途异常、服务上下文stop→init、Worker慢连接/断连及取消。不得访问生产驱动仓库或Worker；本轮未启动下载任务。
- 依据：DmDsController.java:132-138；CheckDriverVersionFO.java:23-34；DmDriverServiceImpl.java:59-69,119-138,259-269；DmDriverDownloadTask.java:68-89,92-150,199-231,269-307；ThreadUtils.java:114-131。仅静态资源边界分析。

## F-491 [P2 条件性驱动路径契约错位] 绝对路径file资源下发到Worker目录，索引却仍引用Console原路径

- 执行链：FileResourcePreparer.analysis 对file资源的绝对路径或file: URI生成 FileDef.absolutePath=Console源绝对路径、relativePath=文件名；AbstractResourcePreparer.updateFilesIndex 经 FilesIndexEntry.fromFileDef 将不在版本目录下的该文件记为 absolute 原路径。DmDriverDownloadTask.resolveTransferFiles 将该文件及最后的files.idx加入列表，syncFileToWorkers 用 relativePath=文件名调用Worker。DriversRServiceProvider.transferDriverResource只在Worker的driverDir/文件名写内容；收到索引后，FilesIndexEntry.toFileDef 对absolute项仍设原绝对路径，FileResourcePreparer/AbstractResourcePreparer刷新主要检查该原路径是否存在，没有把索引重定位到刚下发的driverDir文件。
- 条件与影响：Console的file资源确实配置为绝对路径、目标Worker需要同步且两台机器文件系统路径不相同。正常分机Worker上原绝对路径不存在时，尽管内容已传输到版本目录，驱动仍显示未准备，重复下载也不会修复路径契约。若Worker原绝对路径恰好存在旧文件，则可能依赖该旧文件并报告准备完成，而刚传的文件仍未作为资源使用；不能仅凭路径存在认定字节相同。Console和Worker在同机共享相同绝对路径时可能正常，不把所有file资源都判失败。相对路径资源的索引会指向Worker版本目录，不受这个子问题影响。默认MySQL/PG JDBC清单均为maven资源，本条不直接适用其默认版本；包含file资源的驱动清单或定制版本才满足前提。
- 建议：对需跨Worker传输的file资源，在下发清单中用相对版本目录路径及内容摘要标识目标文件，Worker确认收到并校验后原子安装索引；对明确要求机器本地绝对路径的资源则不要假装下发成功，应按每Worker本地路径逐个校验/提示配置要求。不可把Console绝对路径原样带到远端索引并同时把内容存到另一个位置。
- 回归验收：隔离Console/Worker各用不同根目录与不同绝对路径，上传或配置file类型驱动；核传输文件落点、files.idx absolute/relative条目、Worker实际FileDef.absolutePath、ready标志和JDBC驱动加载。覆盖Worker无原路径、有同路径旧文件、同机共享路径、相对路径、file: URI及重试/重启；不得使用生产驱动目录。未运行驱动同步或创建文件。
- 依据：FileResourcePreparer.java:45-84；AbstractResourcePreparer.java:75-120；FilesIndexEntry.java:39-55,107-124；VerDef.java:355-376；DmDriverDownloadTask.java:269-303,471-505；DriversRServiceProvider.java:97-124；DefaultDriverLoaderFunctionalTest.java:146-165。仅静态路径契约分析。

## F-492 [P2 PostgreSQL 对象属性接口失败] 表属性定义走到未实现的插件方法并触发空指针

- 入口与权限：PropertyController.propertiesDef 要求 DM_QUERY_CONSOLE，解析 levels 并校验当前主账号拥有数据源，再把客户端 type=Table 传给 DsObjPropertyServiceImpl.loadPropertyDef；不是匿名访问或跨租户绕过。该服务按数据源类型/对象类型/语言缓存表单，未命中时调用 DsSchemaServiceImpl.fetchTablePropertyUiPanel，LocalDsSchemaService 对此返回 null，于是走远端 DefinitionRServiceProvider→DefinitionManagerImpl。
- 根因：PostgreSQL 插件注册 PgDefService，且 PgDefService 实现 TableEditorUiDefService，但类中仅覆写表编辑面板 fetchTableEditorUiPanel，没有覆写表属性面板 fetchTablePropertyUiPanel。AbstractDefService 的对应保护方法默认返回 null；其 final 表属性方法紧接着对 uiPanel 调用 initI18n，Worker 端即抛 NullPointerException，经 RPC 包装后返回 Console。有效 PostgreSQL 数据源且 Worker/插件/连接正常时，这个 API 不能返回表属性定义。MySQL 的 MyDefService 有对应覆写，不能泛化为 MySQL 同样失败。上一轮将异常位置误写为 Console 缓存 put，现按源码更正。
- 前端与菜单边界：TableList.vue 的 MENU_BROWSE_PROPERTY 分支确实调用 propertiesDef 后再调用 getProperties；但 PgDsBrowseSpi 对 PostgreSQL 的 RdbTable、RdbView、RdbMaterialized、RDBTrigger、RDBFunction、RDBProcedure、RdbSequence 菜单均过滤掉该项，TableList.onContextmenu 对 TABLE 类型也再次过滤。因此这是一条已登录且具权限者直接请求 API 可触发的错误路径，不是当前 PostgreSQL 表右键菜单可复现故障；不能以存在前端调用就声称菜单可达。它不等同于表结构编辑或 SQL 查询不可用。其他方言的属性菜单/实现是否匹配仍需逐项核。
- 建议：若产品要提供 PostgreSQL 表属性，增加相应 PropertyUiPanel 实现并按同一插件机制初始化；若不支持，则服务端在调用前返回明确的“不支持”能力结果，前端据能力隐藏入口，不让默认 null 变成通用内部异常。检查同类插件默认 null 返回值与 UI 能力声明是否一致。
- 回归验收：隔离 PostgreSQL 与 MySQL 数据源分别直接请求 propertiesDef(type=Table)，核 PostgreSQL 可返回非空可渲染字段或明确不支持响应，MySQL 仍返回现有字段；插件不可用、连接失败、无权限数据源分别给稳定错误，不能以 NPE 冒充不支持。前端须确认 PostgreSQL 右键菜单仍不错误暴露不支持项；若未来接入，则补浏览器级表属性打开/切换数据源验证。静态搜索未找到对应 Controller/Service 的专项测试；未运行服务、数据库或浏览器。
- 依据：PropertyController.java:59-77；DsObjPropertyServiceImpl.java:60-145；DsSchemaServiceImpl.java:353-359；LocalDsSchemaService.java:294-296；RemoteDsSchemaService.java:345-349；DefinitionRServiceProvider.java:217-225；DefinitionManagerImpl.java:187-195；AbstractDefService.java:162-170,374-376；PgDsPlugin.java:94-104；PgDefService.java:42-62；MyDefService.java:56-59；PgDsBrowseSpi.java:52-86；AbstractDsBrowseSpi.java:101-105；TableList.vue:2600-2638,2865-2890。仅静态执行链分析。

## F-494 [P3 限域撤销不一致] 重置主账号 AK/SK 后旧 JWT 仍被插件资源接口视为已登录

- 正常认证边界：普通受保护 API 在 JwtManager 中除验签与用户状态外，还核 JWT 的 ACCESSKEY claim 等于 dm_auth_user 当前 access_key。RdpUserController.resetUserAkSk 成功后经 RdpUserServiceImpl 重置主账号的 access_key/secret_key，正常旧 JWT 随即不能通过该比较，控制器还清当前响应的登录 Cookie。
- 特殊资源路径：JwtManager 把 /resource/fetch 列入免校验 URL；ResourceController.resolveLoginContext 仅调用 JwtService.verify 验签/有效期、按 JWT id 查用户并检查未禁用，没有核当前 access_key。于是主账号重置 AK/SK 后、旧 JWT 自身尚未过期且用户仍启用时，携该 token 请求标记 loginRequired 的插件资源仍得到 loggedIn=true，资源内容返回 200。MySQL/PG editor/keywords 是当前明确可达的资源实例。
- 影响边界：已检查的需登录资源是内置静态关键词表，不是数据源内容、审批单或用户私有数据；本项不宣称旧 JWT 可继续调用普通业务 API，也不等同于 F-11 的“改密不轮换 access_key”。如未来新增承载用户/租户数据的 ResourceSpi，影响会随资源语义扩大。旧 JWT 必须仍在签名有效期内，重置后发给当前浏览器的清 Cookie 不会撤销别处持有的 token。
- 建议：免拦截资源若要判断 loggedIn，应复用受保护 API 的身份验证与 access_key/撤销版本校验；或只提供明确公开的静态资源，需登录资源走正常 JWT 拦截。先授权再开流可与既有 F-413 同时修复。资源 SPI 应明确区分公开静态资源与用户相关资源。
- 回归验收：隔离环境创建合法主账号会话，保存旧 JWT，执行 resetUserAkSk 后分别请求普通 API、MySQL/PG editor/keywords、公开 favicon/logo；旧 JWT 前两者均须拒绝，公开资源仍可读，新 JWT 可读需登录资源。另覆盖用户禁用、token 过期、被篡改及子账号旧 token；断言不仅是 HTTP 状态，还要核资源字节没有发出。未执行重置、HTTP 请求或读取真实凭据。
- 依据：JwtManager.java:72-98,191-200,226-263；JwtServiceImpl.java:69-88,133-147；ResourceController.java:58-91,120-141；RdpUserController.java:522-535；RdpUserServiceImpl.java:490-496；DmAuthUserMapper.xml:715-724；MyEditorResourceSpi.java:49-56；PgEditorResourceSpi.java:49-56。仅静态认证契约分析。

## F-495 [P2 条件性上传容量风险] SQL 文件仅限制单次大小，未限制用户未确认附件的累计占用

- 入口与现有防护：ResourceController.sqlfile/upload 要求已登录用户；UploadService4SqlFileImpl 检查非空 .sql 文件、按用户配置把单文件限制在 1–20 MiB，并在流式拷贝时再次计数且校验 UTF-8。默认 Spring multipart 上限为每文件/每请求 64 MiB。上述限制只管单请求，不能当作累计配额。
- 执行链：每次合法上传在随机 staging 文件完成拷贝后调用 LocalFileServiceImpl.addAsEditing，插入一个新的 SQL_FILE/EDITING 记录并把文件移到按附件 ID 命名的本地路径。SQL_FILE 分支不会替换用户此前上传的同名文件，也没有按 ownerUid/租户统计现存 EDITING 数量或总 file_size 的检查。LocalFileServiceImpl 清理器每十分钟扫描一次，仅删除修改时间超过一小时的 EDITING 行与文件；一小时内重复上传的文件会同时存在。
- 条件与影响：持有有效登录的用户/脚本以不同请求连续上传接近 20 MiB 的合法 UTF-8 SQL 文件，可在清理 TTL 窗口内累计占用 Console 本地 app.data/temporary/upload 空间和附件元数据。实际耗尽是否可达取决于外部网关限速、磁盘空间、上传速率及运行时配额；本轮未在代码中确认统一 per-user/per-tenant 累计配额，也未做压测。不是匿名接口，也不声称单个请求能越过 20 MiB 上限；攻击者若本来能正常申请附件，其上传权限边界未被绕过。
- 建议：对 SQL_FILE/EDITING 建立用户及租户累计字节数和数量预算，上传前预留额度、持久化后核实并在确认/删除/过期时释放；并发请求需要原子配额而非先查再写。对磁盘设置独立分区/水位与监控、请求速率和入站并发限制，清理器应在容量压力下安全收敛未使用文件。合法大工单的配置上限需与公司使用场景一起确定。
- 回归验收：隔离小容量文件系统与测试元库，单文件上限内/外、同用户多次上传、两用户/两租户并发、同名重复上传、达到数量/字节额度、确认锁定、失败回滚、过期清理与重启后恢复；断言额度拒绝前不落持久附件，失败不占额度，成功提交的附件不被误删，磁盘水位与数据库行数有界。MySQL/PG 工单共用该上传路径，但此项不依赖目标库方言。未上传文件或运行压力测试。
- 依据：ResourceController.java:145-153；UploadService4SqlFileImpl.java:43-69,91-112；AbstractUploadService.java:25-77；UserConfigServiceImpl.java:323-326；default_alone.properties:15-17；default_console.properties:15-17；LocalFileServiceImpl.java:56-85,170-214,440-457；DmSysAttachmentMapper.xml:52-83。静态容量边界分析。

## F-496 [P1 条件性配置撤销延迟] SSH 配置更新或删除后 Worker 仍可用旧缓存开新隧道

- 保存与撤销链：SshConfigController 的 update/delete 分别调用 SshConfigServiceImpl.update/delete；服务使用 SSH 配置 ID 更新/删除元库记录，没有向 Worker 发送缓存失效或配置版本通知。此链还存在 F-289 的租户/集群归属缺失，但本项即使合法所有者操作自己的配置也成立。
- Worker 消费：数据源新建会话时，SessionManagerImpl 对启用 SSH 的配置调用 SshTunnelManager.open，继而 SshConnectionManager.openTunnelSession(id)。resolveConfig 以 ssh-config:<id> 为键在 Worker LocalCacheComponent 缓存完整 SshConfig 五分钟，命中时不再向 Console 调 ConfigRService.fetchSshConfig。LocalCacheComponent 的 MemoryEntry 只有到期读时删除或 Worker stop 时全局 clearMemory，Console 更新/删除不触发它。
- 最小交错：Worker 先为数据源 D 开过 SSH 隧道，缓存配置 C；管理员在 Console 修改 C 的 host/knownHosts/密码或删除 C，元库操作成功；在 C 的原缓存未过期且 Worker 未重启的窗口内，D 再建立一个数据库会话，Worker 直接用旧 C 新开隧道，可能继续向旧主机发送旧凭据。删除后的前端列表/详情已不再显示 C，但已缓存 Worker 仍可开新连接；缓存到期后 fetchSshConfig(id) 才会因记录不存在失败。现存隧道/数据库 session 是否应被强制断开是另一个产品策略，不以它们继续存在证明本项；本项仅指变更提交后新建的隧道。
- 影响边界：需要目标 Worker 曾缓存该 ID、当前数据源仍引用并启用它、网络及凭据对旧目的地仍有效。更新为新目标后可能表现为连接到错误数据库跳板或使用已撤销旧密码；具体数据库操作仍受后续 DB 账号和权限约束。五分钟是每次缓存填充后的 TTL，不因命中续期；不能写成永久缓存。多 Worker 各有独立窗口；无缓存的 Worker 会立刻读取新配置或在删除后失败。F-91 是只读测试把旧秘密用于新目的地，F-92 是首次指纹信任，本项是合法配置变更传播失败。
- 建议：持久化配置版本并在数据源新建隧道前按版本校验，或向相关 Worker 发布可靠失效事件；删除应让后续 openTunnelSession 对该 ID fail-closed。若事件可能丢失，应以短时版本化缓存/服务端再验证作兜底；已存在连接的停止/排空策略需明确。不能仅缩短 TTL 代替撤销语义。
- 回归验收：隔离 Console、两个 Worker 和受控 SSH 主机，先填充缓存，再分别更新 host、密码、knownHosts 与删除配置；在立即、TTL 临界、到期后建新 MySQL/PG 会话，检查实际 SSH 目标及使用的凭据、Worker 缓存版本和数据库会话状态。旧值提交后不得再用于新隧道；无缓存节点、Worker 重启、事件丢失、并发更新/删除均要覆盖。使用哨兵凭据，不连接生产跳板。未启动 Worker/SSH 或执行测试。
- 依据：SshConfigController.java:79-105；SshConfigServiceImpl.java:79-98,120-128,245-251；SessionManagerImpl.java:148-166；SshTunnelManager.java:31-48；SshConnectionManager.java:48-54,96-105；SidecarCacheServiceImpl.java:35-54；LocalCacheComponent.java:37-84,131-149；ConfigRServiceProvider.java:115-117。静态缓存和调用链分析。

## F-497 [P2 条件性工单提交失败] v2 预检结果无长度预算，超过 TEXT 容量时预检可通过而提交回滚

- 入口与执行链：/dbChangeV2/check 和 /submit 的 GroupInput 仅要求 sqlContent 非空；runPrecheck 对拆出的每条语句保存最多 500 个 Java 字符的预览，buildPrecheckResultJson 再把每条预览及规则信息写入同一 JSON。若有 GHOST/DML_BATCH 路由，segments 还保存被路由语句的完整 SQL、表及批次键等字段。/check 直接返回组结果，不检验该 JSON 能否存库；/submit 虽重跑权威预检，但随后才构建 JSON 并将其插入 dm_ticket_db_stmt.precheck_result。当前表定义该列为 MySQL TEXT（最大约 64 KiB 字节），而同表 sql_content 为 LONGTEXT，服务端未见对语句条数、SQL 字节数或 precheck_result 序列化字节数的上限校验。
- 可达条件与影响：目标方言解析和安全规则允许一组足够多的合法语句时，例如约 150 条、每条预览接近 500 个 ASCII 字符，预览数组本身即可超过 TEXT 容量；实际阈值还受 JSON 开销、UTF-8 非 ASCII 字符和规则消息影响。/check 可能显示 PASS，但 /submit 在插入组时得到数据库列长度错误并回滚整单，用户看到的是存储错误而非明确的工单容量/条数校验。单条较长且被路由的 SQL 因 segments 保存全文，也可能更早触发。规则若先拒绝该具体 SQL，则此场景不成立；不能据此声称任意长 SQL 都能预检 PASS。事务回滚保护了已插入的工单行，不报告部分落库。
- 修复方向：明确每组 SQL、语句数、预检载体的独立字节预算，在 /check 和 /submit 使用同一可预测的校验结果；预览与告警可有界摘要，执行权威的路由计划必须完整、不可静默截断。若产品需要更大计划，需扩展字段容量或独立存储并同步评估读取、审批展示与历史兼容；数据库变更留到 Flyway 流程恢复后实施，本轮不改迁移。
- 回归验收：隔离 MySQL 元库，以 MySQL/PG 目标方言各造合法多语句 SQL 和单条长路由语句，检查序列化后 65535 字节边界上下、ASCII/中文/转义字符及多个组；/check 与 /submit 对容量限制应给一致的业务错误或都可成功持久化，成功时全文 SQL/分段计划往返一致，失败时无工单、组、任务或审批副作用。现有定向测试仅覆盖页面长 SQL 展示和分段路由，不证明数据库 TEXT 边界通过；本轮未运行接口、数据库或测试。
- 依据：GovTicketV2Controller.java:91-116；GovTicketV2CheckFO.java:27-45；GovTicketV2SubmitFO.java:28-67；GovTicketV2ServiceImpl.java:217-255,398-410,1984-1991,2730-2744,2857-2898；DmTicketDbStmtMapper.xml:12-27；V202609110002__gov_ticket_v2.java:35-52（仅核当前列定义，不审迁移流程）；.trellis/tasks/archive/2026-09/09-11-gov-ticket-v2/design.md:27-30,45-57。静态容量契约分析。

## F-498 [P2 条件性敏感日志残留] DML_BATCH 自动重试把未经净化的数据库错误写入应用 WARN 日志

- 执行链：DmlBatchAsyncTask.runBatchTick 从 DiagResultUtils.firstFailureMessage 取得 ResultList 内的原始数据库错误，先用 isCommLinkError 排除结果未知的通信错误；对其余 DB 错误，持久化的 intent.lastBatchError 与重试耗尽的用户文案均调用 DbErrorSanitizer.sanitize，但未耗尽、准备 RETRY_WAIT 时的 log.warn 最后一个参数仍是原始 dbError。该 warn 是服务器应用日志，不是经过审计净化的 SQL 审计 message。
- 条件与边界：MySQL Duplicate entry 或 PostgreSQL Key (col)=(value) 等已知格式可能回显真实键值；当一个分批 UPDATE/DELETE 在目标库出现此类非通信错误、maxBatchRetries 尚未耗尽且 WARN 日志采集开启时，原值写入 Console 日志。实际能否通过某个具体分批 SQL 产生冲突取决于目标表约束和 SQL，不能声称所有失败均泄露，也不等于普通工单 API 直接返回了原值。日志读者/收集系统是否比原值取证权限更宽需要部署侧确认；即使访问受限，保存期和跨租户汇聚仍需纳入敏感数据治理。已设计允许的受控 batchForensics/biz_log 原始边界证据另见 F-328，本项限定这个非取证用途的应用 WARN 出口；F-326 是查询/自动执行用户结果与工单日志的净化缺口，不覆盖此源头。
- 建议：错误分类保持原文仅在内存内使用，向应用日志输出净化后的值、稳定错误码和 task/seq；如需原始证据，使用有租户归属、独立权限、限期保留及访问审计的受控取证存储，不混入通用 WARN 流。对 DbErrorSanitizer 未覆盖的未知格式另定残余风险策略，不能把当前有限模式匹配说成通用脱敏。
- 回归验收：隔离 MySQL/PG 目标库分别制造标准唯一键冲突及普通非敏感错误，设置 maxBatchRetries>0，捕获 Console WARN、任务 configData/statusMsg、失败详情与 SQL 审计；标准冲突哨兵值不得出现在普通日志或用户投影，错误码、键名和重试次数仍准确。另测通信错误走 UNKNOWN、重试耗尽路径、日志采集与权限/保留期。当前 DbErrorSanitizerTest 只覆盖纯函数及包装文本，未验证此 WARN 调用；未执行 SQL 或日志采集测试。
- 依据：DmlBatchAsyncTask.java:486-530；DiagResultUtils.java:84-100；DbErrorSanitizer.java:23-33,61-105；DbErrorSanitizerTest.java:64-112；.trellis/tasks/archive/2026-10/10-11-masking-fail-closed/design.md:55-67。仅静态出口审查。

## F-499 [P1 条件性假失联] 异步任务 JSON 前缀匹配先 LIMIT 200，再精确校验，活跃 GHOST/DML_BATCH 可被误判丢失

- 执行链：DmlBatchServiceImpl.findTaskForTicketGroup 与 GhostServiceImpl 同名方法均先对 config_data 用 LIKE 匹配紧凑 JSON 中的 ticketId/groupId（有段号时另匹配 segmentIndex），按 task.id 降序截取最新 200 条，然后在 Java 中反序列化并精确比较。这些 LIKE 片段没有在数字后要求逗号或右花括号，因此查询 ticketId=1、groupId=1、segmentIndex=1 时，ticketId=1000、groupId=1000、segmentIndex=1 等不同绑定同样进入 SQL 结果。精确比较只能剔除已经进入这 200 条的误命中；若真实旧任务排在第 201 条之后，就会返回 null。源码注释称“substring over-inclusion harmless”，仅在误命中不挤掉真命中时成立。
- 最小规模条件：一个长时间运行的早期目标任务，例如绑定 (ticketId=1,groupId=1,segmentIndex=1)，其后创建至少 200 个同 bizType、数字 ID 同时带此前缀的不同工单/组任务，例如 (1000..1199,1000..1199,1)。这些任务不必同时运行或属于同一租户；查询只按 bizType 和 JSON LIKE 限制，不按状态/租户过滤。具体 ID 序列需元库已有相应增长及合法工单创建，不能说默认小部署立即可复现。DmlBatchServiceProbeTest 只 mock 两行且返回真命中在前，未覆盖 LIMIT 截断；GhostServiceImplTest 同样未证明该边界。
- 影响：TicketSegmentService 的 EXECUTING DML_BATCH/GHOST sweep 在 lookup=null 时直接把当前段及组判 FAILED，即使目标 task 仍 RUNNING；分段 GHOST 的 failSegmentUnderLock 还会按 runtime 记录的 sessionId 尝试关闭实际可能仍活跃的工具会话，不只是误改状态。DmlBatchControlService 暂停/恢复/停止会报 TASK_NOT_FOUND。DML_BATCH 回调随后看到段非 EXECUTING 而跳过，目标数据库写入与工单状态可能分离。M1 无分段 GHOST 的 GhostGroupCompletionService sweep 同样会假判丢失；其 retryGhostGroup 还用同一 lookup 判断旧任务是否活跃，误返回 null 时无法阻止新迁移启动，须结合实际终态和会话能力隔离验证，不宣称第二次 gh-ost 必然成功。分段重试另有按 runtime.taskId 的活跃检查，不能泛化为所有分段立即双派发。
- 建议：以持久化的 taskId/bizId 或有索引的独立 binding 列做精确查找；历史 M1 记录若无直接 ID，则在数据库使用 JSON 数值精确谓词并按绑定/状态确定唯一任务，不在宽泛 LIKE 结果上先截断。短期若仍扫描，至少以边界完整匹配过滤并分页直到找到权威绑定，而非固定取 200。对同一绑定的多代任务还应校验当前 attempt/taskId，不只取最新。
- 回归验收：隔离 MySQL 元库构造真任务 id 较旧、200 条以上数字前缀误命中且更新较新，分别验证 GHOST 与 DML_BATCH lookup、sweep、暂停/停止和重试；真任务 RUNNING 时不得写 FAILED、不得启动第二执行体。对照无误命中、误命中不足 200、segmentIndex=null/非 null、不同租户及任务终态。MySQL/PG 目标均可触发平台层 DML_BATCH 问题；GHOST 只适用 MySQL。未运行任务或修改数据库。
- 依据：DmlBatchServiceImpl.java:90-91,578-611；GhostServiceImpl.java:147,396-434；TicketSegmentService.java:875-885,1048-1061,1099-1130；DmlBatchControlService.java:191-200；GhostGroupCompletionService.java:184-193；GovTicketV2ServiceImpl.java:1018-1030；DmlBatchServiceProbeTest.java:854-900；GhostServiceImplTest.java:1295-1355；.trellis/spec/backend/lockfree-dml.md:191,323。静态查询顺序与状态机分析。

## F-500 [P2 确认配置引用校验缺口] 数据库配对可保存不存在/已删除的数据源与无效服务关联

- 入口：DbPairController 的 /dbPair/create、/dbPair/update 要求 GOV_DB_PAIR_MANAGE；普通创建页的数据源下拉取 useVisibility=true 列表，但直接 API 请求不受该前端候选限制。DbPairServiceImpl.pairCreate 只检查生产侧必填、预发侧同时填或同时空，随即把客户端给出的 preDsId/prodDsId 插入 dm_db_pair，没有读取目标数据源、检查生命周期、当前操作者的数据源授权或库名是否为该目标可用对象。pairUpdate 的 serviceIds 更新与 create 共用 replaceServices；该方法删除旧关联后直接插入去重后的每个 serviceId，不验证服务是否存在。现有 dm_db_pair、dm_db_pair_service 表定义有唯一键但没有这些引用的外键。
- 可观察影响：有配对管理权限者提交一个不存在的 prodDsId 和合法非空库名，配对创建可成功；toDbPairVO 对查不到的数据源仅留空名称，availablePairs 仍把 ENABLED 行列为生产工单可选项，直到 runPrecheck 再返回 datasource not found。预发侧不存在或已删除时同理会污染 PRE 候选；已删除行即使 queryDsIdentityById 仍能读到，也会在后续 parseLevels 被拒。提交无效 serviceIds 可留下悬空关联，toDbPairVO 只展示查到的服务，而 serviceDelete 的 countByServiceId/重绑统计又依赖关联行，形成“数据库关联存在、页面不可见”的不一致。对 serviceId 的具体显示/统计后果需按各入口核对，不声称无效服务可使 SQL 绕过审批。
- 普通页面入口补核：创建弹窗先选数据源 A、选其库名 a，再把同侧数据源切换为 B，handlePreDsChange/handleProdDsChange 只清空 preDbCandidates/prodDbCandidates，没有清除 pairFormData.preDbName/prodDbName；AutoComplete 的旧值仍在表单，提交原样发送 B 的 ID 与 a。若 B 上并无 a，后端仍可保存这对组合。预发端清空数据源时旧库名也未清，pairCreate 的半空校验会拒绝保存，属于可见失败而非无效配对入库。候选请求 A 迟到覆盖 B 的候选同样缺请求代次/当前 DS 校验，但候选展示错位本身不会自动改已输入值，需浏览器验证用户再选择的路径；不另编号。
- 并发补核：serviceDelete 先读 countByServiceId=0 再按 ID 删服务，replaceServices 可并发删除旧关联并插入同 serviceId；两者仅分别写服务行/关联行，没有共享服务行锁，现有表定义也没有外键。删除事务查到零引用后，与另一事务插入关联并提交交错，可留下刚创建就悬空的 serviceId；这与直接提交不存在 serviceId 同属引用完整性缺口，不另立编号。尚未在 MySQL RR 元库做事务屏障复现，不把所有删除都描述为失败。
- 范围与去重：.trellis 明确当前配对表无租户列、availablePairs 全员可见；DmDsWebServiceImpl.persistAddDs 还将 dm_ds.uid/owner 固定为平台 ROOT 用户，不能用这两列当作当前主账号归属。因此本项不把全局配对列表或数据源 ROOT 归属直接报成跨租户执行；多主账号共享元库时的实际可执行范围须以资源授权关系、预检、Worker/数据库账号和产品隔离契约另验。F-152 是同一行 PRE/PROD 指向相同物理目标，本项是引用对象根本未校验；F-153 是已存在配对被删除后发布链断裂，均不重复。
- 建议：创建前按可信数据源授权关系与允许的目标状态读取两侧 DS，验证库名/方言支持与预发/生产隔离条件；服务关联先核完整 serviceIds 集合存在，再在同一事务内替换，检查受影响行数。若全局共享配对为产品有意设计，应明确谁能创建、停用及使用配对，不能仅靠 dm_ds.uid=ROOT 表达授权；若不是，应建立明确的租户归属并在读写端强制过滤。存量悬空引用先盘点后治理，必要结构变更待 Flyway 流程恢复时另行实施。
- 回归验收：隔离 MySQL 元库验证有效 MySQL/PG 双端配对、仅生产配对、缺失/DELETED/DELETING DS、其他主账号 DS（多主账号部署才有意义）、不存在 serviceId、混合有效+无效 serviceIds、并发服务删除；页面再测 A/a→B 切换后保存、A 候选请求晚于 B 返回、关闭重开弹窗，检查当前 DS/库名/候选一致。失败不落配对或改变旧关联，成功列表与 /check 使用同一可信目标。对有效库名是否必须在创建时存在由产品契约裁定，不据此阻止计划内新建库。当前仅静态检查，无接口/元库/目标库/浏览器测试。
- 依据：DbPairController.java:68-100；DbPairCreateFO.java:28-46；DbPairServiceImpl.java:103-163,250-267,300-365,403-421；DmDsMapper.xml:124-131；GovTicketV2ServiceImpl.java:1919-1938；DmDsConfigServiceImpl.java:290-321；frontend/src/views/system/dbPair/index.vue:129-180,390-455,572-610；V202609110001__db_pair_admin.java:30-70（仅核当前表定义，不审迁移流程）；.trellis/spec/backend/governance-contracts.md:342-380,504。静态配置与消费链分析。

## F-501 [P1 条件性停用失效] 配对编辑提交旧状态，可把管理员已停用的映射重新启用

- 可达交错：管理员 A、B 各自打开同一配对编辑弹窗，均读到 status=ENABLED。A 将其改为 DISABLED 并保存成功。B 只修改备注或服务关联，页面仍把打开时的 status=ENABLED 连同 remark/serviceIds 整组提交。pairUpdate 虽重新按 ID 读当前行，却把请求中的 ENABLED 覆盖进去，updateById 没有按旧状态/版本做条件判断；随后 replaceServices 还会整组删除重建服务关联。无需两个数据库事务真正同时执行，旧页面在 A 保存后再提交即可。
- 影响与边界：已停用的配对可在 B 收到“保存成功”后重新进入 availablePairs，后续 runPrecheck 也因 status=ENABLED 放行该配对；B 并未明确选择“重新启用”。这会撤销管理员的治理停用决定，但不等于工单绕过 SQL 规则、审批或目标库权限。两人若有意先后改同一字段，后写覆盖是另一种产品冲突语义；本项限于编辑未改动字段随表单快照一起回写。备注和 serviceIds 也可发生同型旧值覆盖，但优先级较低，归同根因。
- 建议：表单只发送用户实际修改的字段，服务端仅更新这些字段；对配对停用/启用等高影响状态使用显式动作或加载版本 CAS，冲突时返回当前值让用户重新确认。服务关联的全量替换也应带加载版本或差异意图，避免旧标签页回滚另一管理员的绑定。不得只在前端隐藏旧状态而保留无条件全字段写回。
- 回归验收：隔离 MySQL 元库、两个有权限编辑会话，分别测试 A 停用→B 仅改备注、A 停用→B 仅改服务、A 改服务→B 改备注、双方明确改状态、删除/停用与旧弹窗提交；后保存者不得无意恢复状态或覆盖未改字段。核 /dbPair/list、availablePairs、v2 /check 对最终状态一致；MySQL/PG 目标各建立配对，但无需在生产执行 SQL。此轮未运行浏览器、接口或数据库。
- 依据：frontend/src/views/system/dbPair/index.vue:403-448；DbPairUpdateFO.java:25-38；DbPairServiceImpl.java:136-155,250-267；DmDbPairDO.java:29-55；GovTicketV2ServiceImpl.java:1919-1923；DbPairServiceImpl.java:403-421。静态双会话时序分析。

## F-502 [P1 条件性目标授权边界] 全局配对的 PRE_DDL 工单可由其他主账号发起并由 SYSTEM 派发

- 设计前提：规划允许配对全员可见，采用“在表即被治理”的方案，提交侧只要求 RDP_WORKER_ORDER_REQUEST，不要求 DM_DAUTH_TICKET；所以“能看到配对”本身不是缺陷。若部署仅有单一业务主账号，跨主账号场景不成立。
- 可执行链：多主账号共用元库时，账号 B 的有发起权限用户可选账号 A 配置的 ENABLED 配对。/check 和 /submit 的角色门禁不检查目标对象授权；runPrecheck 按配对读取 DS identity/config、解析、规则检查和行数估计，无 B 对目标 DS 或环境的归属/对象授权校验。parseLevels 只核 DS 存在和生命周期。submit 虽重跑权威预检，仍沿用相同边界；queryByEnvID(B, dsEnvId) 查不到环境时，envName 置空而继续建单。规则引擎按 DS owner 取规则，不是 B 的资源授权检查；无规则特性或有效规则时规则流可为空。
- PRE_DDL 随后由 GovAutoAdvanceServiceImpl 在 WAIT_APPROVAL 以 SYSTEM 自动审批、确认并逐组派发；GovExecutionGuardServiceImpl 的 checkByTicket/checkByJob 均无条件 PASS。普通 AUTOEXEC 组按 group.dsId 获取完整连接配置，Worker 按 dsId 建会话执行，不复核 B 对目标的权限。因此在配对指向 A 的有效 MySQL/PG 数据源、SQL 通过方言/规则/DB 账号检查、自动推进与 Worker 可用时，B 可触发 A 目标上的 PRE_DDL SQL。具体执行效果仍受数据库账号、规则、连接和环境配置约束，本轮未动态验证。PROD_DML 仍有审批/确认，不把本项扩写成“生产无审批执行”。
- 建议：明确全局配对是否构成组织级目标授权委托；若是，应将此授权（包括 PRE 自动执行）写成可审核的产品契约。若主账号是租户隔离边界，应在配对可用集合、预检/提交与执行前基于可信主账号—目标 DS/环境关系约束，处理现存跨账号配对。不能简单将 DM_DAUTH_TICKET 加回提交侧：它合并审批/执行语义，规划正为普通员工提单而移除。也不能仅靠前端列表或 dm_ds.uid/owner 判断租户归属，新增 DS 当前固定为平台 ROOT。
- 回归验收：隔离双主账号 MySQL 元库，建立 A 的 MySQL、PG 替身目标及配对，B 仅有发起角色无目标授权；分别核 availablePairs、/check、/submit、PRE SYSTEM 推进、Worker 建连/执行和审计，断言选定的隔离/委托语义一致。再覆盖同主账号不同子账号、有/无 DS 授权、停用配对、规则无效/拒绝、DB 账号只读、目标断连、PROD_DML 审批及多组混合目标。仅用可回滚哨兵表，不向生产执行。
- 依据：.trellis/tasks/archive/2026-09/09-11-gov-ticket-v2/research/04-permission-split.md:163-179；.trellis/spec/backend/governance-contracts.md:504；DbPairServiceImpl.java:403-421；GovTicketV2Controller.java:90-105；GovTicketV2ServiceImpl.java:239-264,310-327,1887-2045；DmSysEnvMapper.xml:130-140；DmDsConfigServiceImpl.java:289-312；QueryAnalysisServiceImpl.java:117-147；SecRulesEngineImpl.java:63-83；GovAutoAdvanceServiceImpl.java:130-216；GovExecutionGuardServiceImpl.java:43-57；AutoExecServiceImpl.java:299-328；ConfigRServiceProvider.java:75-79；AutoExecJob.java:129-138。静态跨层授权链分析，未启动服务、Worker 或数据库。

## F-503 [P3 条件性告警分页缺陷] 同秒多条事件的排序方向与 ID 游标相反，分页会漏读、重复

- 入口与数据精度：/alert/event/list 接受 startId 和 pageSize，返回每条告警的 id/gmtCreate；当前元库表的 gmt_create 为 MySQL datetime，未声明小数秒精度，表中可能存在同秒多行。RdpAlertEventLogServiceImpl.save 具备逐接收人插入能力，但在本仓当前调用点检索中未找到业务链调用该 save 方法；因此不声称日常告警当前一定写入这张表。缺陷触发需已有同秒记录、外部导入或后续接入写入。
- 执行链：DmMonAlertEventLogMapper.xml 对结果按 gmt_create DESC、id ASC 排序，但下一页用 id < startId 过滤。假设同一秒的告警 ID 为 1、2、3、4，pageSize=2，则首页返回 1、2，客户端以末行 id=2 续页时，id<2 又返回 1，而 3、4 在本次快照后续页永远无法按该游标读到。若跨时间戳出现写入提交与 ID 分配顺序倒置，仅凭单个 ID 也不能表达按时间排序的下一页位置。
- 影响与边界：表中有满足条件的行且调用方按常规末行游标遍历时会看到重复或缺口；F-01 的跨用户泄露是另一缺陷，本项即使把 uid 过滤修好也存在。仓库中未找到当前前端页面调用该接口，也未找到当前业务写入调用，故不声称现有页面或生产日常告警已实际漏读；API 的 startId/pageSize 契约和 Mapper 足以证明条件成立时的分页错误。空表、单次查询不翻页、或每个时间戳仅一行且 ID/时间严格同向时不触发。
- 建议：用与游标完全一致的稳定顺序，例如 id DESC 并以 id<lastId 翻页；若业务必须以 gmt_create 排序，则用 (gmt_create,id) 复合游标，比较谓词和两个排序方向严格一致。不要仅改 id 排序方向却仍把时间放在主排序键且用单 ID 游标。若要展示 totalCount，也应单独确定是否属于契约；当前 VO 字段未赋值，但不与本项混为一因。
- 回归验收：隔离 MySQL 元库准备同秒 4 条以上告警记录，分别取 pageSize=1/2/3，逐页使用末行游标，断言每条恰好出现一次且顺序稳定；覆盖不同秒、写入前后、同事件多接收人、过滤时间/status/uid、有/无新增行及最大页边界。先确认该日志表在目标部署的实际写入来源；修复 F-01 后再以双用户验证权限过滤和分页组合。若前端消费 totalCount，另核其计算契约。未写入元库或调用 API。
- 依据：RdpAlertEventController.java:55-74；ListAlertEventsFO.java:28-43；RdpAlertEventLogServiceImpl.java:40-51,55-73；DmMonAlertEventLogMapper.xml:29-65；DmMonAlertEventLogDO.java:30-53；AlertEventLogVO.java:49-57；V202605070001__init_sql.java:279-291（只用当前列定义作契约证据，不审 Flyway 流程）。静态分页顺序分析。

## F-504 [P1 条件性治理告警失效] 飞书、企业微信机器人拼接未经 JSON 转义的多行告警正文

- 入口：AlertPushService 的四种治理场景（大表非无锁变更、无键大 DML 拒绝、分批结果未知、钉钉审批桥接失败）均用换行拼接多段消息，然后按租户已启用的 Messenger 调通用 ImSenderService。此处是工单治理告警调用链，不审 CI/CD 流程本身。钉钉机器人使用 SDK 的 Text 对象，本项不推断其存在相同 JSON 拼接问题。
- 发送链：FeishuMsgSendSpi.createRequest 将 message.body 直接拼入内层 text JSON 字符串，作为 RequestContent.content 的值，再序列化外层对象；外层 JSON 即使合法，content 的内层 JSON 仍含未转义的换行、引号、反斜杠。WechatMsgSendSpi.createRequest 也把 body 直接替换进完整 JSON 模板，连外层 HTTP 请求体都可能不合法。上述告警 buildMessage 固定插入换行，不依赖用户刻意输入特殊字符；表名、SQL 摘要、上游错误含引号时会进一步触发。
- 影响与边界：配置飞书或企业微信机器人且该治理告警触发时，请求可能被机器人按非法 JSON 拒绝，告警无法送达。实际 HTTP 状态、平台错误码和每个 provider 的容错行为仍需隔离替身 webhook 验证；不能声称钉钉同样失败，也不能把此归到 UI 显示问题。即使只发送普通单行文本，文本含双引号或反斜杠也有同型问题。
- 建议：使用结构化对象分别序列化飞书的内层 text content 与外层请求、企业微信的 msgtype/text 结构，不以手工 replace 拼 JSON；不要先把正文当 JSON 字符串再重复序列化。对失败响应仍须按 F-505 核送达状态。
- 回归验收：替身 webhook 捕获字节，对两个 provider 分别发送治理场景实际多行文案、中文、双引号、反斜杠、控制字符、SQL 摘要和空文本，分别解析 HTTP 外层与飞书 content 内层 JSON，断言原文 round-trip 相同；模拟机器人成功/业务失败/非 2xx/超时，并用钉钉正常消息作对照。未向真实机器人发消息。
- 依据：AlertPushService.java:126-223,251-285；FeishuMsgSendSpi.java:58-90；WechatMsgSendSpi.java:49-76；DingTalkMsgSendSpi.java:73-108；FeishuPlugin.java:37-53；WechatPlugin.java:38-57；DmSysMessengerMapper.xml:33-45；ImType.java:28-41；MsgContent.java；.trellis/spec/backend/ghost-online-ddl.md:214。静态序列化分析。

## F-505 [P2 确认告警送达盲区] 机器人返回失败值时告警层丢弃结果且无失败留痕

- 结果契约：DingTalkMsgSendSpi 对 errcode 非零、FeishuMsgSendSpi 对 code 非零、WechatMsgSendSpi 对 errcode 非零均返回 MsgSendResult.failed，而不一定抛异常。ImSenderServiceImpl 对插件异常也转换为 failed 并返回；sendRecord/sendDone 目前是 TODO 空实现。
- 消费链：AlertPushService.doSend 对每个 Messenger 调 imSenderService.sendMessage 但完全忽略返回的 success/message，只在抛异常时写 WARN。即时发送时，机器人明确拒绝、网络异常已被 ImSenderServiceImpl 包装为 failed，外层仍返回 true；事务内调用更早于真正发送（afterCommit 注册时）返回 true。没有持久化的每目标送达状态、重试或统一失败告警。DML_LARGE_TABLE_NO_KEY 的拒绝审计把该返回写为 alertPushed，但规划明确定义它为“accepted”而非“delivered”；不能把 true 本身误报为违反已定义审计字段语义。
- 影响与边界：管理员无法从普通告警日志与治理事件区分机器人确认成功、明确拒绝、配置为空以及发送器捕获异常；高风险的分批结果未知和审批桥接失败告警可能静默丢失。确有一个受控应用 ERROR 日志路径记录发送器抛出的异常，但机器人返回业务失败时没有该日志；不能声称所有失败毫无日志。业务流程不因告警失败回滚是既定降级策略，本项不是要求改变工单状态。
- 建议：每个机器人独立记录 messageId/scene/ticketId/messengerId/attempt 和最终成功、明确失败、异常、未配置状态；对失败值做净化后的 WARN/指标及有界重试或死信，避免阻塞业务事务。afterCommit 仅代表已安排，不能代表已送达；保持现有 alertPushed 的 accepted 语义或另增 deliveryStatus，避免历史字段重定义。
- 回归验收：三个 provider 分别模拟 HTTP 成功、HTTP 成功但业务错误码、抛异常、超时；验证多机器人部分成功、单机器人失败、事务提交/回滚、开关关闭和无 Messenger 时各自的投递记录/指标/审计口径，不重复发送已确认成功者。现有 AlertPushServiceTest 只 mock 成功返回或抛异常，没有 failed 返回断言；未调用真实机器人或运行测试。
- 依据：AlertPushService.java:82-108,251-287；ImSenderServiceImpl.java:117-147；MsgSendResult.java:25-48；DingTalkMsgSendSpi.java:94-103；FeishuMsgSendSpi.java:58-65；WechatMsgSendSpi.java:49-58；DmlBatchRejectTrailService.java:78-109；DmlBatchRejectAuditObj.java:25-55；AlertPushServiceTest.java:70-92,140-180；.trellis/spec/backend/lockfree-dml.md:289-296。静态结果契约分析。

## F-506 [P2 条件性会话资源泄漏] JDBC 会话已创建后，上层代理初始化失败只关 SSH 隧道、不关会话

- 执行链：Worker SessionManagerImpl.createSession 在 factory.createSession 返回后，先给底层 session 注册隧道/管理器关闭监听，再组装 SessionSupport、查 ValueProcessService 并构造 SessionAgent，最后 put 进 sessionMap。该区间若有 Throwable，外层 catch 只递减全局 counter、关闭 tunnel、记录异常并重抛，没有关闭已创建的 session。SessionAgent 构造函数同步取 rm.getExecutor(session.getDsConfig())；例如 RM 就绪检查后与停止交错，executor 失效可在 map 注册前抛错。updateStatus 的普通 Exception 被它自己捕获并记录，不把此路径误列为同一抛错触发。
- 已有防护与边界：MySQL/PG 的 RdbSessionFactory 只在它自己的 newSession 抛异常时关闭 DsObject；本项是 factory 已成功返回后的上层失败，工厂 catch 已退出。底层 DefaultRdbSession 的 JDBC 关闭由 session.close 或 DsObject.close 触发，但外层 catch 不调用；已安装的关闭监听也只有底层连接实际 close 才运行。因此未移交的 JDBC 连接可能继续占用数据库会话/事务和数据源级连接额度，SSH 隧道被单独关掉会产生半清理。需发生 factory 返回后、map 注册前异常；普通成功路径不触发，不把所有建连失败都描述为泄漏。F-06 是 Console 元库会话行与远端状态不一致，F-96 是已注册会话关闭异常，本项是 Worker 创建中途资源所有权丢失。
- 建议：在成功发布 sessionMap 所有权前，用局部 session 变量在 catch/finally 中保证关闭（并避免 tunnel 双关产生误报）；只有代理及监听完成且原子登记成功才转移资源所有权。异常清理不能覆盖原始错误，关闭失败需监控。与 F-507 的同 ID 原子登记一起处理。
- 回归验收：隔离 MySQL/PG 替身目标与可计数 RM，分别在 factory 成功后、ValueProcessService 查找、rm.getExecutor、map 注册前注入异常，并核 RM 停止与建连交错；断言 JDBC/SSH/计数归零且 sessionMap 无行。对照 updateStatus 普通 Exception 的自捕获、factory 内部失败与正常成功/关闭，避免重复关资源。当前无 cgdm-sidecar/src/test，未做故障注入或连接数据库。
- 依据：SessionManagerImpl.java:145-204；SessionAgent.java:62-92；OnlineDsResourceManagerImpl.java:55-81；TaskDsResourceManagerImpl.java:55-81；RdbSessionFactory.java:44-76；MySessionFactory.java:33-43；PgSessionFactory.java:33-43；DefaultRdbSession.java:50-88,223-242。静态所有权与异常路径分析。

## F-507 [P2 条件性会话覆盖] 同一 sessionId 并发创建先检查后覆盖，旧 JDBC 连接失去关闭句柄

- 执行链：SessionManagerImpl.createSession 在慢建连之前用 sessionMap.containsKey(newSessionId) 拒绝已存在 ID，但两条并发创建可同时看到不存在；各自递增全局 counter、打开 JDBC、构造 SessionAgent，最后均用无条件 sessionMap.put(newSessionId, agent)。后完成者覆盖先完成者，不关闭被覆盖代理或其底层连接。closeSessionById、idle 清理和按 ID 查询此后都只能取得新代理；旧连接/隧道可能仍存活，counter 却计了两次。若旧底层连接日后自行关闭，按相同 ID 的监听还可能调用 closeSessionById 关闭新代理并重复扣计数。
- 可达条件：大多数普通调用方生成随机 UUID，偶然同 ID 概率可忽略；需要相同 ID 的请求重试或调用方复用，且两次请求在初始 containsKey 检查时重叠。Worker 的 SessionRServiceProvider 将传入 context.sessionId 原样转给管理器，没有串行或幂等键；Console QueryServiceImpl 的同 ID 处理先查/关闭旧元库行，也没有阻止两个相同 ID 创建过程交错。是否可由普通浏览器操作稳定触发未证明，不能把它写为常规查询必现。
- 建议：对 sessionId 做原子占位/创建状态机或按 ID 串行创建；只在成功占有该 ID 后打开资源，发布用 putIfAbsent/CAS 并关闭输家的会话，不以无条件 put 覆盖。关闭监听要与会话对象身份关联，不能仅按字符串 ID 关闭新一代对象；全局 counter 仅按实际所有权归还。F-97 是并发关闭重复扣减，本项是创建阶段 ID 占用和代际错误。
- 回归验收：屏障使同 ID 两个创建请求都通过 containsKey，分别控制先/后建连与 put 顺序，覆盖 MySQL/PG、有/无 SSH、一个创建失败、成功后旧连接自然断开、并发 close 与 Worker 重连；最终仅一条可寻址会话，输家 JDBC/隧道已关闭，counter 等于真实会话数，旧 listener 不得关闭赢家。未运行并发或数据库测试。
- 依据：SessionManagerImpl.java:125-185,223-240；SessionRServiceProvider.java:72-101；QueryServiceImpl.java:149-191；DefaultRdbSession.java:50-62；AbstractDsSession.java:65-67,182-185。静态并发时序分析。

## F-508 [P2 条件性停机终态缺口] Worker 优雅停止只停闲置扫描，不排空或关闭在途 MySQL/PG 会话

- 停机链：DmWorkerLauncher.doStart 在 ShutdownHook.joinShutdown 返回后才由主线程调用 UnifiedPostConstructUtils.doDestroyConstruct；F-509 说明 JVM 关机钩子不等待这一调用完成。即便主线程得到运行时间，后者也只是逐个调用 UnifiedPostConstruct.stop。SessionManagerImpl.stop 只将 inited 改为 false、interrupt SessionManager-Cleaner，没有遍历 sessionMap，也不调用 SessionAgent.cancel/close 或等待已受理查询的执行结果。OnlineDsResourceManagerImpl/TaskDsResourceManagerImpl.stop 会停止 timer 并 shutdown 执行器，但没有以每个会话为单位收集事务、通知和完成证据；stop 顺序按 @UnifiedPostConstructOrder 的数值逆序；同值组件的相对顺序还需在目标装配中确认。
- 影响与边界：优雅停止时若 MySQL/PG 会话仍在执行、持有未提交事务或有待发送结果，平台不会主动逐会话走 SessionAgent.close 的取消、rollbackSession、resultBuilder.finished 和底层 JDBC/SSH 关闭链；停止返回前缺可验证的“已排空/结果未知”协议。JVM 最终退出后操作系统通常会关闭 TCP socket，数据库也通常检测断连并回滚未提交事务，因此不能报告进程退出后 JDBC 连接永久泄漏或 DML 一定继续执行。已提交部分、审计/结果终态和 Console 元库会话行是否收敛，取决于退出时序和远端恢复路径；需要隔离部署验证。F-304 是独立 gh-ost 子进程可在 Worker 退出后继续存活，本项不重复其后果。
- 建议：将 Worker 停机设计为先拒绝新会话/新任务，再给在途查询有界完成窗口；超时逐会话取消并关闭，明确事务结果及审计/结果通知的最终状态，最后才关闭执行器和 RSocket。Console 对无法确认的会话/任务标记结果未知并提供对账，不能把 Worker 不在线直接等同于数据库执行失败。确认 stop 顺序与异步线程池的依赖关系。
- 回归验收：隔离 MySQL/PG 各建立只读长查询、未提交写事务、多语句自动执行与空闲会话，在优雅停止、直接 System.exit、强杀、网络断开四种场景分别核 JDBC 后端会话、事务锁、审计 START/END、ResultList Done、Console dm_exec_session 与工单/任务状态。优雅停止必须在约定时间内排空或显式给出未知状态，重新启动后可对账；不在生产库制造长事务或停 Worker。当前仅静态审查，未启动/终止进程或数据库。
- 依据：DmWorkerLauncher.java:72-98；ShutdownHook.java:30-49；UnifiedPostConstructUtils.java:40-63；SessionManagerImpl.java:70-105,223-270；SessionAgent.java:236-251,361-369；OnlineDsResourceManagerImpl.java:55-81；TaskDsResourceManagerImpl.java:55-81；QueryServiceImpl.java:212-230；F-304。静态停机生命周期分析。

## F-509 [P1 条件性全局停机竞态] ShutdownHook 只唤醒主线程，JVM 不等待其后的组件 stop 完成

- 执行链：ShutdownHook.joinShutdown 在主线程注册一个 JVM shutdown hook 后阻塞在 BasicFuture.get。收到 SIGTERM/Runtime.exit 时，hook.run 仅 future.completed 并立即返回；BasicFuture.completed 在自身 monitor 中置 completed/notifyAll，没有 join 主线程或执行清理。主线程被唤醒后才调用 UnifiedPostConstructUtils.doDestroyConstruct；但 JVM 只等待 shutdown hooks 完成，不等待被唤醒的普通主线程。因此 hook 一返回，JVM 就可以在某个组件 stop 尚未开始或执行中结束进程。SpringApplication 又显式 setRegisterShutdownHook(false)，无 Spring 关闭钩子兜底。
- 影响与边界：Worker、Console、Alone 的正式启动路径均采用该共享机制；若接收正常进程终止信号，日志中“某组件 stopped”是否出现取决于线程调度，不能将代码列出的 stop 调用视为确定完成。Worker 的 JDBC 会话排空本就缺失（F-508），gh-ost 子进程清理缺失（F-304）；即使这些组件以后补 stop，该全局竞态仍可能跳过它们。Console 的审计通知刷盘、队列、RSocket 等各组件具体后果须逐项核，不能把所有状态都直接判为已丢失。System.exit 直接停止入口与强杀本来就不提供优雅保证，本项聚焦正常 JVM shutdown hook 路径。
- 建议：把有序、有界的 doDestroyConstruct 和必要的 Spring context.close 放在 JVM shutdown hook 自身，或让 hook.run 等待主线程完成清理（需避免主线程/钩子互等死锁）；停机阶段先拒绝新请求，再按依赖顺序排空 Worker/Console，最后允许 hook 返回。每个 stop 失败应记录并继续收敛其他组件，超过总期限明确报未知/非优雅退出。
- 回归验收：隔离启动 Worker、Console、Alone，在多个 UnifiedPostConstruct.stop 内设置可控阻塞/计数，发送正常 SIGTERM，断言进程不会在 stop 完成或明确超时前退出，所有组件恰好尝试一次且顺序符合依赖；再对照启动失败、组件 stop 抛异常、System.exit/强杀。停机后核 MySQL/PG 会话、消息队列、审计刷盘、任务状态及 gh-ost 子进程。未发任何停止信号或运行进程。
- 依据：ShutdownHook.java:26-45；BasicFuture.java:58-80,101-116；DmWorkerLauncher.java:72-98；DmConsoleLauncher.java:83-108；DmAloneLauncher.java:80-97；UnifiedPostConstructUtils.java:40-65；F-304/F-508。静态 JVM 停机时序分析。

## F-510 [P1 条件性私钥留存风险] Worker 将客户端 TLS 私钥写入安装目录，轮换和停止不清理旧文件

- 写入链：MySQL/PG 使用 RdbSessionFactory.configSSL→AbstractDsResourceManager.fetchSslConfig→SslConfigManager.fetch。CLIENT_CERT 模式读取 sslClientKeyData 并 Base64 解码；localFile 以材料 SHA-256 前 12 位生成 client-key-<hash>.<format>，经 FileResourceManager.cacheFile 写入 GlobalConfUtils.getPluginDir("files")/<instanceId>/。该目录属于安装位置，不是按会话创建的临时文件。KEYSTORE_TRUSTSTORE 的 client-keystore 也可能含私钥材料，依其实际格式而定；本项至少由 CLIENT_CERT 明确成立。
- 生命周期与权限：LocalCacheComponent.cacheFile 以 FileUtils.openOutputStream/New FileOutputStream 写文件，代码没有显式 owner-only 权限或原子受限创建；最终权限继承宿主进程 umask/目录 ACL。新材料 hash 不同会形成新文件，旧 client-key 文件不会因轮换、数据源删除、会话关闭或 cache.clearFiles 自动删除；clearFiles 仅清内存 fileCache，当前没有调用点。Worker 重启还会从同一磁盘路径复用材料。Docker sidecar 镜像/入口没有为该 files 目录配置专用权限或生命周期清理，实际宿主/卷权限仍取决于部署。
- 影响与边界：若 Worker 安装目录或备份/持久卷对非预期主体可读，旧版和当前客户端私钥可在轮换后继续被读取；即便 OS 权限足够严格，也有超过证书撤销窗口的敏感材料留存和磁盘累积。没有读取实际私钥、检查目标机 ACL/umask 或证明现实部署已被非授权者访问；不能声称默认 Docker root 内文件对外直接开放。F-105 是新连接继续使用旧缓存材料，本项是磁盘私钥文件的权限/保留期问题，需分别修复。
- 建议：将私钥材料放在专用私有目录并在创建前强制 0700/0600 或等效 ACL，使用安全临时文件/原子写入；仅在仍被活动连接引用时保留旧版本，轮换与数据源删除后按引用/宽限期可靠清除，停机/重启做残留对账。避免在日志、备份和镜像层扩散私钥；若驱动可接受内存材料，优先减少落盘。
- 回归验收：隔离 Linux/Windows Worker 分别验证 CLIENT_CERT 的 MySQL/PG 建连、私钥文件实际权限、安装目录/卷/备份可见性、轮换 2 次后的旧文件清理、数据源删除、建连失败、并发旧新连接及重启后对账；对 KEYSTORE_TRUSTSTORE 检查是否含私钥及相同生命周期。只用测试证书/私钥，未读取生产材料或修改文件。
- 依据：RdbSessionFactory.java:61-69,80-110；AbstractDsResourceManager.java:115-120；SslConfigManager.java:51-72,120-149；FileResourceManager.java:31-38；LocalCacheComponent.java:81-113；FileUtils.java:504-554；GlobalConfUtils.java:98-111；package/docker/sidecar.Dockerfile:20-37；package/docker/shared/sidecar/init.sh:1-90。静态敏感文件生命周期分析。

## F-511 [P2 条件性删除后配置回填] 已授权的旧更新请求可在数据源删除后重新写入配置 KV

> 2026-10-24 可达性收窄：F-512 证实当前 Java 新增路径固定 dm_ds.uid=Root，而普通主账号 Web 更新/删除均先执行 ownDataSource(puid, dsId)。因此下述双管理员交错不能直接套用到这种 Root 行；仅在两请求均能通过 owner/对象授权的 Root 身份、历史/导入的主账号 owner 行或另有授权形态下成立。服务端事务缺生命周期屏障的代码结论不变，普通租户当前新增行应优先按 F-512 验收。

- 最小顺序：同一 MySQL/PG 数据源的两个管理员请求并行。更新请求先在 DmDsController.updateDs 通过 ownDataSource 与 RDP_DAUTH_DS_MANAGER 校验，随后暂停；删除请求清授权、把 dm_ds 行标记 DELETED 并删除全部配置 KV，事务提交；更新请求恢复，进入自己的事务。persistUpdateDs 用 selectById 读取仍保留的 DELETED 行，只验证 ID 存在与方言相同，不检查 lifeCycleState，然后 updateById 更新 host/账号/密码等字段、upsertDsConfigs 重新插入配置 KV，返回成功。DmDsConfigServiceImpl.upsertDsConfig 通过 ObjectCacheDao 的 DS identity 获取方言，不检查生命周期，若输入配置有有效的非空扩展字段即可重新建行。
- 影响与边界：删除动作并未被“复活”——updateDO 没有设置 lifeCycleState，MyBatis 更新仍保留 DELETED，新普通查询的 parseLevels 会拒绝。问题是删除后仍成功写入元库连接秘密/SSL 等配置并留下与已删除对象不一致的 KV；删除审计与随后的更新审计都可报成功。若更新请求在删除清授权之后才做控制器校验，通常会被拒；触发窗口要求其先通过校验。具体字段是否回填取决于本次 configMap、配置定义、已有缓存和事务隔离，不声称任意空请求都能重建所有 KV。F-488 是旧手动事务会话继续提交数据库 DML，F-487 是活跃对象的陈旧草稿覆盖；本项是删除与持久配置更新缺少共同生命周期屏障。
- 建议：更新和删除在服务事务内以相同 DS 行锁或生命周期 CAS 串行，更新仅允许明确的活跃状态；删除先转 DELETING 并拒绝新配置写，清 KV 与最终 DELETED 在同一所有权协议下完成。updateById 与 upsertDsConfigs 的受影响行数/状态应一起确认，冲突时返回明确业务错误而非成功审计。
- 回归验收：隔离 MySQL 元库用屏障分别暂停在更新的控制器授权之后、persistUpdateDs 读取之前、updateById 之前和 KV upsert 前，与删除事务交错；检查最终 lifeCycleState、基础秘密、KV 数量、授权、两端响应和审计。另测删除先于授权、同一事务顺序更新、两个更新与删除、MySQL/PG 目标配置及新会话拒绝；失败时不得在已删除对象上留下新配置。未运行 API、事务屏障或数据库。
- 依据：DmDsController.java:255-295；DmDsWebServiceImpl.java:351-401,554-565；DmDsConfigServiceImpl.java:469-530；DmDataSourceNotify.java:95-98；DmDsMapper.xml:396-404；DmDsConfigKv4DmMapper.xml:82-111；DmDsServiceImpl.java:81-96；ObjectCacheDaoImpl.java:256-275,387-400。静态并发事务与生命周期分析。

## F-512 [P1 确认数据源管理入口不可达] 新增数据源固定 Root owner，Web/Open API 管理入口却以调用者 puid 比较 owner

- 路径：DmDsWebServiceImpl.persistAddDs 将新行 dm_ds.uid/owner 都固定为 Root；DmAuthServiceForBizImpl.listDsAuth 对普通主账号从 Root 数据源列表生成授权，因此同一主账号的 Open API listDs 可以列出该行。DataSourceApi 的 detailDs 等浏览入口通过平台授权浏览，但五个管理入口委托 RdpDsOpenApiServiceImpl，先调用 ObjectCacheDaoImpl.ownDataSource(puid, dsId)。该方法把缓存的 dm_ds.uid 与请求 puid 严格比较，没有 Root 资源容器例外。普通主账号 puid 不等于 Root，于是当前新增路径产生的数据源不能经这五个管理端点删除、改描述、改账号密码、读/写 KV；即便拥有主账号 AK 和数据源管理角色也一样。
- Web 扩展：DmDsController.fetchDsConfig(编辑)、updateDs、delete、updateDsDesc、testConnect(已保存对象)也都先调用同一 ownDataSource(puid, dsId)，而非只在 Open API 上失败。普通主账号对当前新增的 Root 行同样不能从这些 Web 入口进入编辑/删除/改描述/保存后测试。新增前使用草稿的 connectDs 不走已保存对象归属，不受此断点影响；主账号实际能否完成新增仍受 F-275 集群校验约束。其他查询/执行入口不因这一条直接判不可用，应分别检查。
- 页面可达性补核：DataSource.vue 的列表来自 dmDataSourceListByCondition，主账号授权集合由 listDsAuth 对 Root 非 DELETED 行生成；行操作在 canManageDataSource 成立时显示编辑、删除、测试按钮。编辑携该行 dsId 路由到 /datasource/add，进入 fetchDsConfig 前就被 owner 比较拒绝；删除/测试直接带同一 ID 调用对应接口。因此“列表可见但无法管理”不是仅 API 层的理论组合。Web 列表的 enableQuery 来自 listByOwnerAndIds(puid) 额外投影，可能为 false；该显示标志不解除行操作入口，也不证明 SQL 执行可达。页面和接口仍需隔离浏览器/HTTP 动态复现。
- 查询与浏览边界补核：BrowseController.listLevels 的对象层及 detailLevels/listLeaf 等入口，QueryEditorController.createSession(手工事务)和 availableDataSource(queryByOwnerAndId) 对普通 puid 的 Root 行分别被 ownDataSource 或 owner 查询阻断；带表关系的普通 SQL 在 DmAuthServiceForBizImpl.checkDsAuth 中也因 Root != puid 拒绝。WebSocket/Open API 自动提交查询不经过这些 HTTP 入口的 owner 检查；ConsoleQueryService.createQueryCtx 按 dsId 取配置，relation-free SQL 的 checkQueryRelationAuth 可为空并通过，随后建会话，已由 F-10 覆盖。故不能把本项概括成“所有数据源操作/连接都不可达”，也不能把 F-10 概括为任意表 SQL 可执行。成功建连仍需目标 Worker/驱动/DB 凭据及其他规则满足。
- 浏览树首层补核：BrowseController.listLevels 对环境层先以 fetchDsConfigByIds(puid, dsIds) 求可见环境；数据源层 BrowseServiceImpl.listDs 更先执行 listByUidAndEnvId(puid, envId)，后续再按 owner 过滤。因此 Root 行可能出现在数据源管理列表，却不会从普通主账号的查询浏览树列出。即使请求者从管理列表取得 ID、手工构造 levels，对象层 ownDataSource 仍拒绝；但 F-10 的无关系 SQL 是独立直达入口。
- 与 F-278 区分：F-278 的“子账号凭 AK 对主账号自有行执行管理命令”只在行 owner 等于主账号的特殊/历史数据形态可达；本项是当前正常新增数据源的可用性与同一资源在浏览/管理入口的 owner 契约分裂，不是子账号越权。与 F-275 的集群 Root 校验错配也不同。不能凭此宣称所有历史数据源都不可管理，或整个控制台 Web 均不可用。
- 建议：明确 Root 持有、租户可见、用户可管理三者的权威授权模型，让列表/详情/管理命令使用同一模型；管理入口验证当前 uid 的数据源管理能力及目标归属，不以直接比较 dm_ds.uid 与 puid 代替。不要简单放行所有 Root 行，否则会扩大跨租户管理能力。
- 回归验收：隔离环境用普通主账号、子账号与 Root/服务账号分别创建和查看 MySQL/PG 数据源，按对象 READ/MANAGE 授权覆盖 Web 编辑/删除/改描述/已保存测试连接及五个 Open API 管理端点；断言正常有权主账号可管理自己可管理的数据源、无权/跨租户/仅 READ 拒绝，列表与详情返回的 ID 在管理 API 中符合同一契约。再核历史非 Root owner 行、删除后生命周期与审计。未调用 API、写数据库或运行测试。
- 依据：DmDsWebServiceImpl.java:316-342；DmAuthServiceForBizImpl.java:330-365；DmDsMapper.xml:75-88；RdpDsOpenApiServiceImpl.java:58-115,115-190；ObjectCacheDaoImpl.java:256-275,387-401；DataSourceApi.java:291-350；docs/reference/openapi-reference.cn.md:641-645,714-770。仅静态执行链确认。

## F-513 [P1 条件性跨主账号元数据可见] Root 数据源全集被每个主账号授权列表直接枚举

- 条件：同一 Console/MySQL 元库中存在至少两个普通主账号 P/Q，各自新增的数据源最终保存在 Root 容器；产品/部署把主账号当独立租户，未明确授权它们共享全部数据源元数据。若部署实际只有一个主账号，或所有 Root 数据源本就明示为全员共享，本项的跨租户定性不成立，仍须解释 F-512 的管理契约。
- 执行链：DmDsWebServiceImpl.persistAddDs 把新行 uid/owner 写为 Root；DmAuthServiceForBizImpl.listDsAuth 对任意 PRIMARY_ACCOUNT 不按创建者/账号过滤，直接 listByUserWithGmtOrder(Root) 得到所有非 DELETED 行并生成授权；RdpDsOpenApiServiceImpl.listDs(puid) 取该授权集合再由不按 puid 过滤的 listByCondition 返回 ApiDataSourceVO。控制台 DmDsController.listByCondition(uid,puid) 也用同一授权集合与全局 listByCondition，生成 DmSimpleDsVO，包含 ID、实例名/标识、host、账号名、类型、环境ID等。后者的 fetchDsConfigByIds(puid, ids) 仅给 enableQuery 计算额外投影，不从主列表移除外账号行。因此 P 可静态推导为枚举 Q 新建行的连接元数据，不必知道 Q 的 dsId。
- 边界：这条链确认的是元数据列表范围；不等于可读取 Q 的保存密码/证书、可修改 Q 行或执行 Q 的 SQL。管理入口受 F-512 的 owner 比较阻断；查询/执行路径另有解析和资源授权，应独立审查。此前全局数据库配对的“全员可见”设计只适用于 pair 台账，不能自动当作数据源秘密和实例元数据也应全员可见的证明。
- 执行边界复核：普通主账号 P 对 Q 的 Root 行，浏览对象、显式事务会话和有表关系 SQL 在 owner/对象授权链上受阻；但自动提交的无关系 SQL 可能沿 F-10 的已有缺口触发 Worker 建连。因此“跨账号 SQL 一概不可能”也不成立；具体 SQL 与 DB 账号返回范围、函数副作用、审计及租户策略须隔离环境核验，F-513 本身仍只确认条件性元数据可见。
- 查询树对照：与管理列表使用 Root 授权集合不同，BrowseServiceImpl.listDs 在数据源层按 puid 查询 dm_ds.uid，并再次用 fetchDsConfigByIds(puid, ids) 过滤；普通主账号的环境/数据源查询树通常不展示 Root 行，手工构造对象层请求亦被 ownDataSource 拒绝。此 UI 不可达性不替代 WebSocket/Open API 后端直达鉴权，参见 F-10。
- 建议：产品先明确 Root 容器在多主账号部署中的共享含义。若主账号需隔离，给数据源建立不可由展示字段推断的权威租户归属/授权关系，并在授权列表、Web/Open API 列表、详情、查询与管理入口一致执行；历史 Root 行迁移与未归属对象需有明确处置策略。若产品要全局共享，页面/API 应清楚标示共享范围与管理者，避免把 puid owner 校验当作租户隔离保证。
- 回归验收：隔离元库建 P/Q 两主账号及各自子账号，在 MySQL/PG 替身目标新建专用数据源；比较 Web/Open API 列表、按 ID 详情、对象浏览、连接测试、SQL 查询及管理动作的允许集合，不读取真实密码。按产品隔离契约断言 Q 元数据不得出现在 P 的列表/响应，或在显式共享授权下才可见。包含历史非 Root 行、环境、全局数据授权、已删除与缓存刷新；当前未运行多账号环境或 HTTP。
- 依据：DmDsWebServiceImpl.java:316-342,104-135；DmAuthServiceForBizImpl.java:331-365；DmDsMapper.xml:75-88,252-290；RdpDsOpenApiServiceImpl.java:58-99；DmDsController.java:213-252；DmConvertUtils.java:1029-1048；ObjectCacheDaoImpl.java:256-275；.trellis/tasks/archive/2026-09/09-11-gov-ticket-v2/prd.md:47（仅证明 pair 全员可见，不证明数据源同语义）。静态列表与身份链分析。

## F-514 [P1 确认 WebSocket 非 SQL 建连授权缺口] TxStatus/SwitchCtx 可在未授权数据源上创建手工事务会话

- 入口：WsChannelStore.handleMessage 对 WS_REQ_QUERY 从已认证 WebSocket 属性重写 uid/puid，但把客户端提交的 sessionId、queryType、levels、rdbAutoCommit、rdbReadOnly、rdbIsolation 交给 ConsoleQueryService.offerQueryRequest。该服务只先检查 DM_QUERY_CONSOLE 功能角色与 sessionId 非空，按类型直接派发，不统一校验目标数据源 owner/最小资源权限。前端 SqlViewer.handleSetTx 发 TxStatus，sql/index.vue 切换上下文发 SwitchCtx；直接构造 WebSocket 消息同样可达。
- TxStatus 最小条件：有效登录账号有查询控制台角色、知道目标未删除 dsId、提供合法 levels 与新的 sessionId，并设置 rdbAutoCommit=false。txStatus→createQueryCtx 按 dsId 读取配置；queryService.hasSession=false 后直接将事务参数写入 context，再调用 QueryServiceImpl.createSession。后者先建 dm_exec_session 行并向 Worker createSession/getStatus，没有调用 ownDataSource、checkResAuth 或 SQL 关系分析。SwitchCtx 在无会话且非自动提交时亦调用 switchCtxForNewSession→createQueryCtx→createSession，可产生同类副作用；其 Catalog/Schema 是否有效、实际切换结果取决于方言和目标库。
- 影响与边界：即使没有任何 SQL 文本、尚未走 F-10 的 relation-free SQL 检查，也可尝试使用未授权数据源凭据建立持久手工事务会话、消耗 Worker/数据库连接额度并获取状态；是否连接成功受 Worker/驱动/网络/数据库凭据及方言会话初始化约束。之后带表 SQL 仍受对象授权，不能据此声称可直接读取目标表或绕过生产工单审批。QueryApi.syncQuery 当前固定自动提交，不提供这条 TxStatus/SwitchCtx 路径；问题限 WebSocket 查询通道。F-06 另覆盖建连失败遗留会话行，F-10 是无对象 SQL 的门禁缺口，本项是无 SQL 操作提前建连。
- 额度补核：普通 RequestQuery 在 asyncQueryPrepare 前调用 hasMoreSessionQuota(curUid) 并检查查询队列；TxStatus 和 SwitchCtx 在 offerQueryRequest 中绕过该分支，QueryServiceImpl.createSession 自身没有 per-user quota 检查。重复使用不同 sessionId 的这些非 SQL 操作可在 Console 侧超过 maxTxSessionQuota 并继续尝试占用目标数据源/Worker 连接；Worker 自身的上限是独立边界，不能称无限建连。需在隔离环境按用户额度 N/N+1、同 ID 重放和失败遗留会话行做容量验证。
- 建议：在 WebSocket 分派之前，使用服务端身份与目标 dsId 做生命周期、租户/委托及最小数据源授权；会话重用/切换时验证 sessionId 归属、目标数据源和当前授权仍一致。TxStatus、SwitchCtx 与 RequestQuery 应共享同一数据源门禁，拒绝时不得先写会话行或向 Worker 建连；后续数据库关系授权仍保留。
- 回归验收：隔离 MySQL/PG，主账号、子账号、跨主账号和 Root 容器分别用已授权/未授权 dsId 发 TxStatus(autoCommit=false)、SwitchCtx(无会话/已有会话)、RequestQuery(SELECT 1/表查询)；在 Console/Worker/目标库核会话行、连接计数、事务状态、审计和拒绝响应。覆盖新 sessionId、旧 sessionId 重放、未知/DELETED dsId、无 Worker、建连失败及重连，拒绝前不得触网；不要在真实生产库创建测试事务。现有 cgdm-console/src/test 中未检索到 SwitchCtx/TxStatus 的专项测试；未运行服务、WebSocket、数据库或测试。
- 依据：WsChannelStore.java:77-96；WsQueryFO.java:30-54；ConsoleQueryService.java:135-225,1008-1050,1155-1171,1258-1310；DmDsConfigServiceImpl.java:290-317；QueryServiceImpl.java:141-199；frontend/src/views/sql/components/SqlViewer.vue:326-342；frontend/src/views/sql/index.vue:648-665。静态身份/状态/建连链分析。

## F-515 [P1 确认会话目标错绑] 已有 sessionId 配合另一数据源 levels，使 SQL 按 B 授权/审计却在 A 的连接执行

- 最小场景：同一已登录用户 U 先合法建立并保留数据源 A 的非自动提交会话 S；随后经查询 WebSocket 发送 RequestQuery，sessionId=S，但 levels 指向另一个同方言数据源 B，SQL 文本为两侧都可解析的语句。U 对 B 的 SQL 具有平台对象授权并通过 B 的规则/环境门禁，但对 A 的对应表没有 DML/查询授权，或者 A 为更高环境；数据库账号 A 实际拥有对应 SQL 权限。若 A/B 方言不同，分析或驱动可能先失败，不能把所有组合都描述为成功执行。
- 执行链：ConsoleQueryService.createQueryCtx 从本次 levels 按 B 读 dsConfig、SQL engine、SessionSpi，并以 U+S 找到已有会话时只取其事务 context/status，没有比较 sessionInfo.datasourceId 与 B.id。prepareQueryRequests 和 specialCheck 按 B 的配置/levels/relations 做解析、对象授权和规则检查；prepareAudit 也写 dsId=B。asyncQueryPrepare 见 hasSession(U,S)=true 后不新建会话，直接走 QueryServiceImpl.asyncExecuteQuery；后者按 U+S 取旧 dm_exec_session（dsId=A、WSN=A），把 QueryRequest.dsId 改写为 A，再发到 A 的 Worker。SessionRServiceProvider 按 sessionId 找 SessionAgent 并交给其底层 A JDBC session 执行，没有对预检目标 B 作绑定核验。控制台审计的初始数据源标记与实际连接目标于是可能不一致，结果/掩码策略亦须以隔离样本核验，当前不宣称一定泄露明文。
- 审计字段补核：AuditServiceImpl.prepareAudit 查询 B 的数据源 identity 并插入 ds_id=B、dsDesc=B；Worker 后续 SQL_START 按 queryId 给该行补 sessionId=S、WSN=A，completeByQueryId 只更新终态/结果字段，不校正 ds_id。故若 A 上 SQL 实际执行，持久审计可同时呈现 B 的目标标签与 A 的会话/Worker 标识。受异步回调到达和状态谓词约束，不说每次都必然写成 SUCCESS；但审计归属基础字段不会在该链自动转 A。
- 脱敏链补核：QueryAnalysisServiceImpl 在请求 B 的 dsId/levels 上读取敏感规则并设置 QueryRequest.usingValueProcess、列来源及逐列处理标记；ConsoleQueryService 复制这些判断。QueryServiceImpl.asyncExecuteQuery 随后用旧会话 A 的 dsId 改写 QueryRequest，再发给 A 的 Worker。Worker 的 ImplResultSetRowsBuild.doMask 和 ResultSetRServiceProvider.doMask 在 usingValueProcess=false 时直接跳过；为 true 时 plus-sec-rules 的 SecValueProcessServiceProvider.begin 按改写后的 dsId=A 拉取规则，但仍消费请求中来自 B 分析的 columnList/sourceNames。若 B 的敏感授权/来源判断导致整条或某列豁免，而 A 对实际返回值要求脱敏，可能错误放行；具体还需 A/B 同方言、SQL 在 A 成功、对应敏感规则/列/用户授权及结果处理路径成立。当前没有运行样本，不能声称已泄露或所有错绑都会跳过脱敏。修复应以真实会话目标 A 为唯一解析/授权/掩码身份，不能只在 Worker 换规则 ID。
- 二次结果出口补核：fetchResultPage/fetchResultData 根据已建结果文件的 fileUri/WSN 路由到 Worker，页面 HTTP 入口先做 resultId 的用户/主账号权限；exportResult 也以该结果文件及 Worker 提交转换。所查路径没有在分页/长字段/转换时重新把请求目标 B 与旧会话 A 比较，因此它们不能修正首次执行时的目标/掩码错绑；具体缓存页和格式转换是否还放大明文风险取决于文件中存的值、Worker 再处理与格式，不在本轮静态证据下断言所有出口都泄露。F-43/F-403 等结果文件本身的边界独立保留；F-466 是停机阻塞，与结果权限无关。
- 边界：sessionId 仍按当前 uid 查询，不能借此劫持另一用户的会话；需要 U 已有 A 会话且其数据库凭据对实际 SQL 有效。若 B 本身与 A 相同，正常流程不受本项；A/B 不同而 SQL 被 B 的规则/权限拒绝，也不会到派发。此问题不同于 F-10/F-514 的未授权建连：A 会话可由合法授权建立，之后通过 B 的门禁把未获 A 平台授权的操作送往 A。亦不同于 F-54 的表编辑目标伪报；这是查询会话与请求目标错绑。
- 可达性收窄：当前新增行固定 Root owner，普通主账号的 Web 手工事务入口通常被 F-512 的 owner 校验阻断；但 F-514 的 WebSocket TxStatus 本身可建 A 会话。对普通 Root 行，B 的有表 SQL 也可能在 checkDsAuth 因 Root != puid 先被拒；完整“B 表权限通过、A 表权限不足仍写 A”需构造能分别授权的历史非 Root owner 行或产品明确支持的委托/隔离形态，且 U 在 A 建立会话后可撤销 A 授权。若 U 持有对 A/B 都生效的全局权限，单凭它不能证明 A 的对象授权绕过；B 规则与 A 规则不同仍可形成目标错绑。即使有表 SQL 被拒，同方言 A/B 的无对象 SQL 仍可体现旧连接 A 与本次配置/审计 B 错位，但它另受 F-10 的授权缺口影响，不应把两项后果相加成默认生产写入。
- 相同目标错绑还波及非 SQL 操作：已有 A 会话而请求 levels 指向 B 时，SwitchCtx 的能力判断/展示 context 从 B 构造，实际 changeCatalog/changeSchema 按 U+S 操作 A 会话；TxStatus 的支持能力判断也来自 B，setIsolation/setReadOnly 或切回 autoCommit 的 commit/close 却由 QueryServiceImpl 按旧 A 会话执行。TxCommit/TxRollback 分支不读取 levels，仅按 U+S 操作原会话，不能把它们单独说成“B 目标授权绕过”；删除后仍可提交由 F-488 覆盖。换目标时旧会话未被先验证或隔离，是 F-515 的共同根因。
- 建议：会话复用时在分析前比较数据库持久行、Worker 代理与本次 levels 的 dsId/方言/主账号和授权版本；目标变化必须显式关闭旧会话或创建新会话，并按真实执行目标重新做对象授权、规则、审计与脱敏策略。QueryServiceImpl.asyncExecuteQuery 在派发前再次拒绝 sessionDO.datasourceId 与不可变请求目标不一致，不能仅将 QueryRequest.dsId 覆写成旧值。
- 回归验收：隔离 MySQL/PG 替身库，用同用户 A/B、同表名不同数据/权限、预发/生产等级差异创建 S；先 A 会话后 B levels（及反向），覆盖 RequestQuery/RequestPlan、自动/非自动提交、SwitchCtx、同 ds 换 catalog/schema、旧会话断线重连、规则拒绝与审计。断言任何 SQL 的授权目标、实际 JDBC 地址/库、审计 dsId、掩码策略和结果均一致；错目标在执行前拒绝且不污染旧事务。另核用户 U/V 同 sessionId 归属隔离与 A/B 不同方言。未运行 WebSocket、Worker、MySQL/PG 或测试。
- 依据：ConsoleQueryService.java:912-977,429-510,650-675；QueryServiceImpl.java:141-199,273-296；SessionRServiceProvider.java:106-114；SessionAgent.java:290-310；AuditServiceImpl.java:78-120；DmDsUtils.java:209-235；DmExecSessionMapper.xml 的 queryBySessionId(uid,sessionId)。静态目标/会话/审计链分析。

## F-516 [P2 确认 WebSocket 控制操作缺终态] SwitchCtx 空会话静默返回，TxStatus/切换失败可能无 Done

- 执行链：查询页 AddTab/createSession 在 autoCommit=true 时只从 /query/createSession 得到随机 sessionId，DsQueryEditorServiceImpl.createSession 不建立 Worker 会话；此时用户在首次 SQL 执行前选择另一 Schema/Catalog，sql/index.vue.handleChangeSchema 带该 sessionId、SwitchCtx、rdbAutoCommit=true 发 WebSocket。ConsoleQueryService.offerQueryRequest 通过角色/sessionId 检查后调用 switchCtx；hasSession=false 时仅在 !rdbAutoCommit 分支创建会话，随后无条件 return，没有 buildDone、buildStatus、提示或错误。页面已更新当前节点/标题并清 message.show，但无法从服务端确认实际会话上下文；如果调用方按 Done 收敛请求/状态，便会悬置。前端该 handleChangeSchema 本身没有设置 tab.running=true，因此不能单凭此处断言页面永久加载或不能再执行 SQL。
- 边界：这不是 F-514 的非自动提交未授权建连；这里自动提交没有建连，问题是 WebSocket 请求终态缺失和 UI/服务端确认契约。已有会话或非自动提交分支走不同路径；对当前页面先切库再执行，后续查询可能按最新 levels 建新会话，不能声称一定连错库。该情况也可能由 Worker 会话超时/关闭后再切换触发，需以实际 UI 恢复行为验证。
- 异常路径扩展（同一终态根因）：TxStatus 与 SwitchCtx 仅在 createQueryCtx 抛 ErrorMessageException 时自行发送 Error+Done；TxStatus 之后的 hasSession/getAndUpdateStatus/createSession/setIsolation/setReadOnly/commit/close，以及 SwitchCtx 中的 hasSession/getAndUpdateStatus/changeCatalog/changeSchema 等调用没有统一 try/finally。后段 I/O 或数据库异常若向外抛，会被 WsChannel.handleMessage 的顶层 catch 只记录日志，不按本次 sessionId/channelKey 回错误或 Done。SwitchCtxForNewSession 只捕获 ErrorMessageException，其他运行时异常仍逃逸；且 closeSession 在其 try 之前，失败时可能已关旧会话。F-06 另记录建连失败可残留元库会话行，本项关注调用者无终态与前端状态同步，不重复报资源残留。
- 建议：SwitchCtx 的每条分支都发明确的状态/Done 或可识别的 no-op 完成，区分“仅本地选择已更新、下次建连生效”和“已向 Worker 切换”；前端按相同契约收敛 loading/消息与上下文。拒绝时保持旧节点并提示，避免先改 UI 再静默失败。
- 回归验收：MySQL/PG 空会话 autoCommit=true/false、已存在/过期会话，首次打开页切换库或 Schema、切换后立即 SELECT 当前库、连续快速切换；对 TxStatus/SwitchCtx 分别注入 hasSession、Worker createSession/getStatus、setIsolation/setReadOnly、changeCatalog/changeSchema、closeSession 故障。每次 WebSocket 请求恰有一个可识别终态，失败后 UI 目标/事务状态与后续 JDBC catalog/schema 一致，旧会话若已关闭应明确告知并可恢复。未启动浏览器、Worker、数据库或测试。
- 依据：DsQueryEditorServiceImpl.java:138-161；frontend/src/views/sql/index.vue:618-665,918-933,1388-1412；ConsoleQueryService.java:143-215,1008-1051；SqlViewer.vue:761-764。静态前后端消息链分析。

## F-517 [P2 确认模拟数据最大长度缺失] 字符串与字节生成永远取不到配置的上限

- 执行链：MySQL/PG 默认 TPC 为字符、二进制列设置 minLength/maxLength，界面将 maxLength 标为“最大长度”；DslTypeProcessorFactory 将其写入种子配置，FakerTable.apply 创建生成器，InsertAction 的单条/批量插入都经 FakerColumn.generatorData 取值。StringSeedFactory 与 BytesSeedFactory 调用 RandomUtils.nextInt(minLength, maxLength)，后者第二参数为不包含的上界。只要 maxLength > minLength，就不会生成恰好 maxLength 长度的值；两值相等时该工具会返回该值，不会抛异常。ArraySeedFactory 已用 maxSize + 1 处理同类边界。
- 影响：默认 MySQL CHAR/VARCHAR/BINARY/VARBINARY/BLOB 和 PG 字符/bytea 模拟数据在该边界上覆盖不足；若依赖最大长度测试列约束、索引/编码或应用校验，将出现假阴性。不能说所有行插入失败，也不能把元数据缺失时的默认 BytesSeedConfig(0,0) 等同于默认 MySQL/PG TPC 路径。
- 建议与验收：将配置上界按包含语义处理，并验证整数溢出及 min/max 约束。隔离 MySQL/PG 分别用长度 1、2、N 的字符/二进制列，固定随机源或多次生成断言最大长度可达、生成值不越界，覆盖 UI 自定义 min=max、批量/非批量和 PG bytea。StringSeedFactoryTest 仅有版权头，BytesSeedFactoryTest 的测试被注释；未运行随机或真库测试。
- 依据：StringSeedFactory.java:70；BytesSeedFactory.java:56；RandomUtils.java:127-135；ArraySeedFactory.java:65；mysql-widely.tpc:93-112；postgresql-widely.tpc:75-81,174-178；DslTypeProcessorFactory.java:275-298；FakerTable.java:130-149；InsertAction.java:124-157；faker-seed-ui.properties:7-8,19-20。静态审查。

## F-518 [P2 确认模拟随机插入策略边界错误] 无可省略列时生成失败，部分候选列始终不会省略

- 可达入口：FakerUiPanelFactory 暴露 RandomCol/RandomKeyCol 插入策略，FakerRecursiveTask 将其写入 FakerTable；InsertAction.getInsertCols 对两者均调用 generatorByRandom。FakerColumn 在有数据库默认值或可空时标记 canBeCut；当前未找到其 doNotCut/canBeCut 方法在生产代码的调用点，不能把页面配置改变此标记当作已确认路径。
- 执行链：generatorByRandom 首先计算 RandomUtils.nextInt(0, canCutColumns.size() - 1)。若所有待插入列均为非空且无默认值，可省略列数为 0，实参变成 (0,-1)，RandomUtils 的范围断言直接抛 IllegalArgumentException，尚未生成 SQL；同一表默认 FullCol 策略不会走这条分支。可省略列为 1 或 2 时 maxCut 总是 0，不会随机省略；为 N>=3 时 maxCut 最多 N-2，实际挑列又调用 nextInt(0,maxCut)，故只会从预先洗牌数组的前 maxCut 个位置选。该 shuffle 在 InsertAction 构造时只执行一次，同一 Action 后续生成期间尾部至少两列始终不被省略；究竟允许省略 N-1 列还是要求保留至少两列，需明确产品契约。末尾空结果补救分支在当前 maxCut 上限下似不可达，不将其索引范围单独报为现行后果。
- 影响与边界：此问题只在显式选择随机插入列策略且相应表结构/配置满足上述条件时触发；不能扩写为默认模拟数据插入普遍失败。F-63 覆盖的是多次生成后不同 SQL 模板合并到同一 PreparedStatement，根因及修复层不同。
- 建议与验收：对可省略列数 0/1/2/N 明确最少保留列的规则，抽样上界按包含语义处理并从完整候选集合选取；MySQL/PG 分别构造全 NOT NULL 无默认列、单可空列、两可空列和多可空列，固定随机种子验证生成成功、列省略频率、必填列永不省略、SQL 参数与列对齐，含 batchInsert 与多批合并。未执行数据库或随机试验。
- 依据：FakerUiPanelFactory.java:67-77,290-297；FakerRecursiveTask.java:96-101；FakerColumn.java:72；InsertAction.java:58-107；RandomUtils.java:127-135。静态审查。

## F-519 [P1 条件性随机数越界] 全负数区间的模拟数值生成低于配置最小值

- 执行链：NumberSeedFactory 的 minMax 数值策略对整数调用 RandomUtils.nextBigInteger，对带小数的值调用 nextDecimal，后者按 scale 放大后也调用 nextBigInteger；DateSeedFactory 的随机日期和间隔亦调用同一工具。RandomUtils.nextBigInteger 当 min/max 均为负数时以 signum=-1，令 offset=abs(min)、bigRange=abs(min)+abs(max)，最终返回 -after-offset。以 [-10,-5] 为例，算法可返回 -10 到 -25，而非 [-10,-5]；超出最小值的结果并非低概率边界，而是该分支固有错误。
- 可达性与边界：MySQL/PG 的 extreme TPC 有全负数浮点区间，但带 precision 的类型在 NumberSeedFactory 中会优先走 precision 分支，未必实际使用该 minMax；不能据 TPC 条目直接断言默认 extreme 浮点已越界。明确的种子调用前提是自定义 TPC/内部配置为 minMax 提供全负范围且未指定 precision，或自定义日期 Interval 配置 minInterval/maxInterval 均为负数。FakerUiPanelFactory.fetchSeedOption 当前将 Date 选项注释，故不能声称普通页面可直接配置日期 Interval。普通数字 UI 的 min/max 会经 ConfigConvertYamlUtils 合成为 minMax，但 NumberSeedConfig.setMinMax(String) 对负号拆分时先报错，详见 F-520；因此该 UI 负数路径目前不能作为 F-519 的实际生成证据。widely TPC 的普通整数区间从 0 起，不受此条件影响。
- 影响：若此配置可提交并进入生成路径，生成值会违反用户声明区间，可能触发下游 DB CHECK、应用断言、类型范围截断或写入错误测试数据；是否被底层数据库接受取决于列类型和约束。此问题位于共用 RandomUtils，须评估其他调用者，不能仅改 Faker UI。
- 建议与验收：用统一的 [min,max] 偏移映射重写随机整数范围逻辑，覆盖全负、跨零、全正、单点和大整数，确保单调边界且分布可接受；MySQL/PG 以隔离自定义 TPC 生成全负整数/小数，日期 Interval 通过内部配置/专项测试构造负向区间，断言所有值落在配置范围内，核写入、预览、批量/单条一致。数字 UI 负数路径先需修复 F-520 的解析错误。未运行随机/真库测试。
- 依据：RandomUtils.java:185-218,253-258；NumberSeedFactory.java:45-70,82-101；DateSeedFactory.java:254-279；mysql-extreme.tpc:59-74；postgresql-extreme.tpc:66-78。静态算术推导。

## F-520 [P2 确认模拟数字负数配置解析失败] 页面 min/max 的负号与范围分隔符冲突

- 执行链：NumberSeedUiFactory 提供最小值/最大值输入；TableList.vue 将选中列的 seedConfig 提交；ConfigConvertYamlUtils.fillFakerColumn 在任一 min/max 非空时把两值拼接成 min + "-" + max 的 minMax 字符串；FakerColumnDTO 进入 YAML 后，FakerFactory.createFakerColumn 的列属性循环通过 NumberSeedConfig.setMinMax(String) 写入。该 setter 直接按 "-" 拆分并取前两段构造 BigDecimal。若 min=-10、max=-5，字符串为 "-10--5"，首段为空，BigDecimal 解析失败；即使只有 max 为负，构造的 "0--5" 也会取到空段。失败发生在 FakerTable.apply/插入前，不能声称产生了越界数据。
- 边界：正数 min/max 的 "1-10" 可由该拆分方式解析；问题限负值及可能的科学计数法负指数等含连字符表示。底层 TPC 的 range(...) 参数是另一条解析路径，不应与此 UI YAML 字符串混同。F-519 是真正进入 nextBigInteger 后的数学错误，两者都需修复才能覆盖负范围测试。
- 建议与验收：在 Console 转换及种子配置间传结构化 min/max 或无歧义的范围格式，并在预览/执行前做 min<=max、数值类型/精度校验。MySQL/PG 各覆盖负负、负正、零负、正正、单边缺省、相等、非法格式、科学计数法，验证预览与异步执行同结果/同错误位置，不写入错误值。未发 HTTP 或执行数据库。
- 依据：NumberSeedUiFactory.java:48-63；TableList.vue:1925-1945；ConfigConvertYamlUtils.java:100-127；FakerColumnDTO.java:40；FakerFactory.java:235-251；NumberSeedConfig.java:56-62。静态配置执行链。

## F-521 [P2 确认模拟时间负值错位] 随机 MySQL TIME 的负小数秒按正纳秒重建

- 执行链：MySQL extreme TPC 的 TIME 配置为 -838:59:59.000000 至 +838:59:59.000000，seedType=time 对应 MySqlTimeSeedFactory，继承 DateSeedFactory.seedRandom。MySqlTimeSeedFactory.passerDateTime 将时长映射到 1970-01-01 基点前后；DateSeedFactory.nextNanoTime 把随机负 epoch 纳秒除以 10^9，取商与负余数后对余数取 abs，再调用 LocalDateTime.ofEpochSecond(商, 正纳秒)。例如随机值为基点前 0.5 秒时，商为 0、余数为 -0.5 秒，重建为基点后 0.5 秒；基点前 1.5 秒重建为基点前 0.5 秒。故负小数秒值发生变号或向零偏移，后续 MySqlTimeSeedFactory.convertType 只能格式化已错位的时间。
- 另一个同路径边界：nextNanoTime 对负 epoch 秒且有纳秒的上下界使用 秒*10^9-纳秒，而 Java Instant 的真实纳秒基准是 秒*10^9+纳秒；自定义负小数边界可能先被扩张。默认 extreme TIME 的负起点小数为 0，不能据此断言该默认起点本身已被扩张。F-519 是 nextBigInteger 的全负区间问题；默认 TIME 跨零，不能用 F-519 代替本项。
- 影响与验收：模拟负 TIME 可能变成正 TIME 或数值偏移，不能用于验证 MySQL 负时长边界。以隔离生成器/数据库覆盖 -00:00:00.500000、-00:00:01.500000、零、正值、范围两端、跨零随机样本及自定义负小数边界；将生成字符串按微秒转整数断言符号/范围，核预览、单条与批量插入。PG 不使用 MySqlTimeSeedFactory，但若自行配置 1970 年前日期，也应单独检查 DateSeedFactory.nextNanoTime。当前仅静态推导，未运行数据库。
- 依据：mysql-extreme.tpc:109-115；SeedType.java:64-73；MySqlTimeSeedFactory.java:43-82；DateSeedFactory.java:136-150,221-243。静态时间算术分析。

## F-522 [P2 确认模拟 MySQL TIME 小数位错位] 输出时去掉纳秒前导零

- 执行链：MySqlTimeSeedFactory.convertType 把 LocalDateTime.getNano()（固定 9 位含义的整数）直接转为十进制文本，trimEnd 去尾零后拼接为 TIME 的小数部分；负值分支又连续去尾零两次。若真实纳秒为 1,000,000，即 .001000 秒，文本先是 "1000000"，去尾零成为 "1"，输出 .1 秒；100,000,000 纳秒也成为 "1"，这两个值被映射为同一字符串。MySQL widely/extreme 的 TIME 均走此 formatter，widely 虽默认 precision=0，极端策略按列精度 0～6 配置，页面也可自定义精度。该问题在正时长上即可触发，不依赖 F-521 的负 epoch 路径。
- 建议与验收：按 9 位零填充纳秒，再依据列小数精度截取/去末尾可省略零，负值应先保留符号再格式化绝对时长。MySQL TIME(0/1/3/6) 分别用 .1、.01、.001、.000001、.123456 秒及相应负值验证生成文本、预览、JDBC 写入和读回值一致；并与 F-521 的跨零随机范围验收联合执行。PostgreSQL 时间种子不经过此 formatter。未运行测试或真库。
- 依据：MySqlTimeSeedFactory.java:81-126；mysql-widely.tpc:77-83；mysql-extreme.tpc:109-115；DateSeedFactory.java:283-289。静态格式化分析。

## F-523 [P2 确认 MySQL ENUM/SET 模拟值缺失] 默认字典为空且页面未提供枚举项配置

- 执行链：MySQL widely/extreme TPC 的 [enum]/[set] 均设 seedType=enums、dict=[]；PublicSpiRegistry.ppFuncDict 将该空列表写入 EnumSeedConfig，EnumSeedFactory 在无候选项时返回 null，可空列也只是给字典加入 null。FakerUiPanelFactory.fetchSeedOption 将 Enums 选项注释，EnumSeedUiFactory 本身不提供字典字段；所查页面路径不会从 MySQL 元数据的 ENUM/SET 定义提取合法值。FakerFactory/FakerTable.apply 建种子后，默认 FullCol 插入仍会为该列生成参数，不会因为字典空而自动忽略该列。
- 影响与边界：对严格 SQL 模式的 NOT NULL ENUM/SET 列，生成的显式 NULL 插入失败；即使列有默认值，显式绑定 NULL 通常也不会触发默认值，需与“省略该列”区分。可空列则只得到 NULL，无法覆盖实际枚举值。用户通过自定义 TPC/配置提供 dict、忽略该列或改用其他种子时，后果需按具体设置核验，不能说所有 MySQL ENUM/SET 表都无法模拟。PostgreSQL 自定义 enum 的元数据读取本身已有 F-193 的独立缺口，本项不直接外推到 PG。
- 建议与验收：从驱动/元数据可靠提取 MySQL ENUM/SET 候选值，或者为列配置提供可验证的字典输入；空字典且列不可空时应在预览/启动前明确拒绝或采用经产品确认的策略。隔离 MySQL 8 严格/非严格模式，覆盖可空/非空/默认值、单值/多值 SET、特殊字符及用户覆盖字典，核预览、单条/批量执行、影响行和错误提示。未运行数据库或 UI。
- 依据：mysql-widely.tpc:114-118；mysql-extreme.tpc:147-151；PublicSpiRegistry.java:273-287；EnumSeedFactory.java:42-60；EnumSeedUiFactory.java:22-32；FakerUiPanelFactory.java:275-286；FakerRecursiveTask.java:96-101；InsertAction.java:57-69,124-157。静态路径分析。

## F-524 [P2 确认模拟日志翻页失败状态残留] 网络异常后加载标志不释放且页起点提前改变

- 执行链：TableList.vue.handleShowLog 在调用 dmFakerTailLog 前按 step=+25/-25/0 设置 logNextLoading/logPreLoading/logLoading，并立即把 genDataModal.startLine 改为目标值；await 完成后才清对应标志和处理响应，没有 try/finally 或失败时恢复旧 startLine。HTTP response interceptor 对网络断开/超时返回 rejected Promise，故请求异常时函数直接退出，标志保持 true。下一页请求失败后，上一页与刷新按钮因 logNextLoading=true 被禁用，下一页按钮本身却不检查该标志，仍可继续发请求；起点已前移，展示仍是旧日志。其他两个按钮失败时各有不同的禁用组合，不能一概称三个按钮都永久不可用。
- 影响与边界：失败后用户可通过部分剩余按钮或关闭重开模态框恢复，故不是不可恢复的任务状态；但当前页码/日志内容不一致且重试路径受限。HTTP 正常返回 success=false 时标志会清除，但起点仍已改变，属于同一先改状态的契约问题。它独立于 F-282 的服务端日志分页重叠和全文件载入。
- 建议与验收：请求成功后再提交 startLine/endRow，加载标志在 finally 中释放；失败保留旧日志/页码并显示可重试错误。浏览器或组件隔离测试覆盖下一页、上一页、刷新各自的网络拒绝、超时、HTTP 业务失败及随后重试，断言按钮、页码、日志与任务状态一致。当前未运行浏览器/HTTP。
- 依据：TableList.vue:864-885,2677-2721；frontend/src/services/http/request.js:112-125。静态前端错误路径分析。

## F-525 [P2 确认历史 SQL 审计不可查询] 删除子账号后，按现存用户表定租户范围的审计列表漏掉其旧记录

- 最小场景：主账号 P 下子账号 U 曾执行 SQL，dm_exec_sql_audit 留下 uid=U 的记录；有 RDP_USER_MANAGE 的管理员经 RdpUserManagerController 的正常归属/对象授权检查后删除 U。RdpUserServiceImpl.deleteSubAccount 物理删除 dm_auth_user 行，并未清 dm_exec_sql_audit。SqlAuditController.queryAll 仍以 P 的 puid 调 SqlAuditServiceImpl.pageUserAllAudit；分页和总数均 include 同一个 sqlAuditCondition，以 dm_auth_user 的当前行推导“P 本人或其子账号”的 uid 集合。U 行被删除后不在子查询中，即使请求 userUid=U、dsId 或时间范围包含该条历史记录，也无法通过该条件；返回的列表与 count 同时漏掉旧审计。
- 边界：本项是审计记录仍在库但通过当前租户审计查询入口不可见，不等于审计行被删除、可跨租户读或所有历史用户都受影响。普通主账号/未删除子账号不触发；若有独立归档查询入口还需核，但当前 SqlAuditController 未提供。Operation audit mapper 自身保存 owner_uid 并按该字段过滤，与 SQL 审计依赖现存用户关系不同。SQL 审计保留期限及账号删除时产品期望需要明确，不能以“账号删除”默认推定记录可丢。
- 建议与验收：在写 SQL 审计时固化租户/主账号归属，或维护不可变 UID→租户历史映射，列表按保存时归属过滤；补齐历史行迁移/无法判定归属的保守处理，防止 UID 重用导致错归属。隔离 MySQL 元库与 MySQL/PG 目标，先让子账号产生 SELECT/DML 审计，再删除账号，验证 P 可查旧 SQL、其他主账号不可查、count 与分页一致，覆盖按 UID/数据源/时间筛选、角色撤销、恢复/重建同名账号及审计留存。未删除用户或运行数据库。
- 依据：SqlAuditController.java:62-70；SqlAuditServiceImpl.java:45-61；DmExecSqlAuditMapper.xml:59-96,245-268；DmExecSqlAuditDO.java:32-66；RdpUserManagerController.java:199-226；RdpUserServiceImpl.java:945-955；DmMonOpAuditMapper.xml:65-67。静态身份与持久化查询链。

## F-526 [P2 条件性插件资源缓存竞态] 首次并发读取可能返回未写完的文件或 500

- 执行链：每次 /resource/fetch 与 /favicon.ico 请求经 PluginResourceManager.findResource 生成一个新的 DefaultPluginResourceModel，但相同 category/module/path 指向同一 cachePath。load() 对可缓存资源先用 Files.exists 判断，缺失时直接 Files.copy(插件流, cachePath)，无资源键级互斥、临时文件或原子发布。第一请求正在复制时，目标文件已可见；第二请求可能在 exists=true 后 Files.newInputStream 读取未写完的缓存，响应为截断内容。若两个请求都在文件创建前观察到不存在，后一个 Files.copy 默认不替换既有目标，可抛 FileAlreadyExistsException，控制器将 IOException 映射为 500。精确交错需用可控慢流验证，不能称每次冷启动都会出错。
- 影响与边界：MySQL/PG editor/keywords 与站点 favicon/logo 等内置资源均使用 isCache=true；关键词资源还需登录，F-413 的未登录流泄漏是另一问题。正常完整缓存后读取不受首次写入竞态；当前内置资源体量小，窗口可能很窄，不能把静态推导写成已在线上观察到损坏。首次复制若中途 IOException，已产生的部分文件还可能被后续 exists 分支当完整缓存，此失败恢复同根。
- 建议与验收：在同一资源键上串行首次填充，先写私有临时文件并校验长度/摘要后原子替换，再对外开放读取；失败清理仅清本次临时文件，避免保留半文件。隔离 Console 使用受控慢/中断 ResourceSpi，并发请求同一 MySQL/PG 关键词及 favicon，分别在复制前、中、失败后、重试时核 HTTP 状态、完整字节、缓存内容和流关闭；不接目标数据库或外部插件。
- 依据：PluginResourceManager.java:44-59,108-116；DefaultPluginResourceModel.java:91-110；ResourceController.java:67-91；FaviconController.java:49-73；MyEditorResourceSpi.java:49-56；PgEditorResourceSpi.java:49-56；WebsiteResourceSpi.java:33-56。静态并发/文件发布路径。

## F-527 [P2 条件性集群删除留下数据源悬空绑定] 删除只检查 Worker，不检查仍引用集群的数据源

- 最小前提：某集群 C 当前没有 dm_sys_worker 行，但存在未删除数据源 D 的 bind_cluster_id=C。可由先建空集群再保存/迁入数据源、历史/导入状态或清理流程形成；当前 addDs/updateDs 入口只对提交的 clusterId 做 owner 检查，保存层将其写入绑定字段，未见“集群必须已有 Worker”门禁。普通主账号新建数据源固定 Root owner/Root 集群校验的可达性受 F-275/F-512 限制；Root 账号或历史绑定形态须在隔离环境验证，不把普通租户默认新增视为已成功。
- 执行链：ClusterController.delete 先 ownCluster(puid,C)；ClusterServiceImpl.deleteCluster 只以 workerMapper.queryByCluster(C) 非空阻止删除，空 Worker 时直接 deleteById(C)，没有查询 dm_ds。DmDsMapper.listByClusterId 可查 D，却只在 WorkerServiceImpl.deleteWorker 的“最后一个 Worker”门禁被使用；ClusterServiceImpl 不复用它。当前 dm_ds 的 bind_cluster_id 为普通 bigint 字段，未在所查表定义见集群外键，故删除可能成功并留下 D 指向不存在的 C。
- 后果与边界：D 在删除前因 C 无已连接 Worker，本来就可能显示 NotWorker，不能说删除动作首次造成 SQL 中断；删除后配置引用悬空，旧集群已不能通过正常管理页补 Worker，需管理员把 D 显式迁到有效集群或清理。若数据库部署额外加外键、删除被底层拒绝，则 HTTP/事务结果需实测，本项条件不成立。与 F-449 的删除后前端分页空页、F-275 的数据源创建归属校验错配是不同根因。
- 建议与验收：集群删除前在同一事务/锁约束下检查未删除数据源、SSH 配置及其他集群引用，拒绝并列出需迁移资源；迁移/删除与集群删除并发应有数据库约束或 CAS 保证。隔离 MySQL 元库配置空集群绑定 MySQL/PG 替身数据源，验证删除拒绝、绑定关系不变；再迁出 D 后删除成功。覆盖无 Worker/末 Worker 删除、DELETED 数据源、历史悬空行、并发绑定与删除、列表/Worker 分配/测试连接/审计。未运行数据库或删除集群。
- 依据：ClusterController.java:71-80；ClusterServiceImpl.java:84-95；WorkerServiceImpl.java:149-166；DmDsWebServiceImpl.java:315-347,379-400,536-552,589-591；DmDsMapper.xml:208-216；DsQueryEditorServiceImpl.java:227-235；当前 dm_ds 定义 V202605070030__init_sql.java:32-44（仅核表结构，不审 Flyway 流程）。静态引用与删除链。

## F-528 [P1 条件性 Worker 下线意图丢失] 心跳状态回报可覆盖较新的管理员停机请求

- 最小交错：Worker 心跳先从 Console 取得 WAIT_TO_ONLINE（或 ABNORMAL），准备 reportStatus(ONLINE)；该 RPC 在 Console 的 ConsoleStatusRServiceProvider.reportStatus 读到旧状态 WAIT_TO_ONLINE 后暂停。管理员经 /worker/waitToOffline 已通过 ownWorker 和 DM_WORKER_MANAGE，将同一行改为 WAIT_TO_OFFLINE。迟到的 reportStatus 仍按先前读取值判断允许 ONLINE，并由 WorkerServiceImpl.updateStatus 调用 DmSysWorkerMapper.updateWorkerState，仅 WHERE id，无预期旧状态/版本条件，覆盖为 ONLINE。Worker 此轮收到的仍是旧 WAIT_TO_ONLINE，走在线分支；下次心跳见 ONLINE，继续运行而非收到下线指令。
- 边界：需要可控并发时序，非每次点击停机都失效。另一方向 reportStatus(OFFLINE) 读取旧 WAIT_TO_OFFLINE 后管理员重新发 waitToOnline，也可能覆盖重启意图；但 Worker 收到过 WAIT_TO_OFFLINE 时会调用 ReportUtils.existSystem，即使元库状态被写回 ONLINE，它仍可能退出，不能仅凭数据库状态断言实际已重启。无关的跨租户 Worker 身份/路由问题另见 F-268/F-270，本项用合法 Worker 和合法管理员也可触发。
- 建议与验收：状态迁移使用按 workerId+预期状态/版本的 CAS，检查影响行数；心跳上报携观察代次，旧代次不得覆盖新管理命令。在线/下线操作应暴露受理与完成两个状态，失败时可重试而不静默成功。隔离 Console/Worker 和 MySQL 元库用屏障分别卡在 reportStatus 读后写前、管理员读后写前，覆盖上线→下线、下线→上线、重复上报、断线重连与超时；断言最终状态与最新管理意图、Worker 真实存活和调度可用性一致。未运行并发或 Worker。
- 依据：WorkerController.java:117-134；WorkerServiceImpl.java:188-217,251-257；ConsoleStatusRServiceProvider.java:64-93；DmSysWorkerMapper.xml:273-280；TaskHeartbeatReport.java:58-83；ReportUtils.java:54-60。静态状态机/竞态推导。

