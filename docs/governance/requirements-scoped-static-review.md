# 当前版本需求限定的静态审查整合

审查基线：32255e1c。范围以 project-handover-index.md 和上一轮需求追踪表为准；仓库未找到 REVIEW_SCOPE.md，用户已确认上述替代范围。本文将发散型 full-project-code-review.md 及其 findings 与本期 Trellis PRD、设计、ADR 和代码重新对照，是后续完善方案的问题输入，不是 UAT 结果。旧台账的“确认”、任务的“已完成”和现有测试数量均不能替代本次证据。只读核对，未执行测试或服务。

下列九项中，D-01 至 D-05 延续上一轮需求审查，D-06 至 D-09 是本次从发散型台账抽出后重新核对的增量。文件路径均相对仓库根目录；行号以当前基线为准。

| 编号 | 台账 | 需求／现有场景 | 类别 |
|---|---|---|---|
| D-01 | F-117 | C10 恢复分级 | 需求不符合 |
| D-02 | F-319 | C5 发布审批轮次 | 需求不符合 |
| D-03 | F-26 | C8 审计按用户检索 | 实现缺陷 |
| D-04 | F-211 | C8 审计导出 | 实现缺陷 |
| D-05 | F-80 | 09-16 开放 API 账号停用 | 实现缺陷 |
| D-06 | F-118 | 工单风险影响范围 | 实现缺陷 |
| D-07 | F-119 | 旧工单 PRE_INIT 风险回写 | 实现缺陷 |
| D-08 | F-125 | 已支持的 MySQL 分批 DML | 实现缺陷 |
| D-09 | F-89 | 09-16 MCP 工具调用与开放 API 签名 | 需求不符合 |

## D-01 复合 DDL 子类型丢失

- 类别／依据：需求不符合。Trellis 归档 10-14-recovery-type-grading/prd.md R2/A1 要用逐语句类型推断恢复类别，DROP_COLUMN 属 IRREVERSIBLE。
- 代码：backend/clouddm-plugins/clouddm-sql/sql-mysql/src/main/java/com/clougence/sql/mysql/parser/MySplitVisitor.java:34,62-109,924-925,1557-1559；backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/service/govticket/impl/GovTicketV2ServiceImpl.java:1969-1986,2729-2744,3191-3203,3312-3338；backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/component/governance/RecoveryTypeInferrer.java:213-223；backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/component/governance/RiskAssessor.java:142-155。
- 触发／调用链：MySQL ALTER TABLE … DROP COLUMN 解析出有序的 ALTER_TABLE 和 DROP_COLUMN → v2 submit 重跑预检 → StmtPreview.type 只取集合首项 → 预检 JSON、提交时风险及恢复分级消费该单值 → 工单行和详情投影缺少 DROP_COLUMN。
- 预期／实际／影响：应标不可逆，风险类型维度应含删列 HIGH；实际恢复分级不能命中该分支，可能落入 BACKUP_TEMPLATE 等档位，逐语句说明错误。其他规则或行数维度仍可能抬高最终风险，不能称 HIGH 总是不可达。
- 上游保护：提交只对预检 FAIL 阻断；规则引擎可能拒绝个别 SQL，却不能还原丢失的类型。读时再推断也读同一单值。
- 最小修复方向：决策和持久化载体保留完整逐语句类型集合，展示主类型可另作投影；用真实 parser 至详情全链核验。

## D-02 连续重提复用审批轮次 2

- 类别／依据：需求不符合。docs/adr/ADR-012.md Decision 3 及 C5 PRD 要求旧轮次回调被拒，尤其在 flowId 尚未回填的空窗。
- 代码：backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/service/governance/impl/ProdReleaseServiceImpl.java:717-739,820-841,977-1008,1013-1018；backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/service/approval/ApprovalControlServiceImpl.java:1117-1119,1172；backend/clouddm-boot/boot-initialization/src/main/java/com/clougence/clouddm/init/component/scripts/V202610110002__dm_approval_round.java:43-47；DmApprovalMapper.xml:264-276；backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/component/bridge/DingBridgeOutboundService.java:325-326,629-635；backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/component/approval/impl/ApprovalProviderServiceImpl.java:477-523。
- 触发／调用链：同一发布单两次退回与重提 → 每次 resubmitRelease 新建默认 round=1 的审批行 → reset 对新行加一 → 第二、第三轮均为 2，出站亦传 2 → 前一轮迟到命令若被桥接按稳定发布单映射至当前 ticketId，且 appro_identity 尚空，入站比较两侧 round 2。
- 预期／实际／影响：第三轮应为 3，旧 round 2 应触发 ROUND_MISMATCH；实际值相等，flowId 空窗也不触发 mismatch，旧流程可能决定当前轮审批。
- 上游保护：指向旧审批 ID 的命令会被旧行终态拒绝；新行已有不同 flowId 时也会拒绝。但这两种保护均不覆盖稳定业务 ID 映射加身份空窗；strict 只拒缺字段，不能纠正重复数值。
- 最小修复方向：从上一审批行或稳定发布单轮次载体计算新轮次，跨新建审批行严格递增；覆盖至少三轮迟到回调。

## D-03 按用户名查审计忽略用户名

- 类别／依据：实现缺陷。tests/uat/traceability-matrix.md 的 F-5 检索口径及现有 queryByUserName 接口均要求按用户筛选。
- 代码：backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpOpAuditController.java:84-99；backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/service/impl/RdpOpAuditServiceImpl.java:200-230；DmMonOpAuditMapper.xml:163-193。
- 触发／调用链：有 RDP_OP_AUDIT_READ 权限的请求传非空 userName → 控制器传给服务 → 服务只判非空 → mapper 只按 owner_uid 和其他可选条件查 → 返回整租户匹配页。
- 预期／实际／影响：应只返回指定用户的审计；实际可混入租户内其他用户记录，筛选结果错误。租户边界仍在，不能称跨租户泄漏。
- 上游保护：控制器构造的子账号 UID 列表未传入；读取权限和 owner_uid 条件均不能替代用户名过滤。
- 最小修复方向：在当前租户内解析目标 UID 并传给 mapper 过滤，分别核验无匹配和同名情形。

## D-04 审计导出临时文件越目录

- 类别／依据：实现缺陷。既有导出行为约束是授权请求只在应用 export 目录生成临时文件。
- 代码：backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/model/fo/ExportOpAuditFO.java:28-47；backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpOpAuditController.java:121-128；backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/service/impl/RdpOpAuditServiceImpl.java:589-628,632-640；backend/clouddm-platform/cgdm-components/cg-com-results-file/src/main/java/com/clougence/clouddm/component/resultfile/ResultFileWriter.java:34-50。
- 触发／调用链：有 RDP_OP_AUDIT_EXPORT 权限者提交含 ../ 的 exportId → 控制器仅覆盖 puid/requesterUid → 服务将 ID 直接拼入 resultFile/exportFile → 写入、转换、finally 删除。
- 预期／实际／影响：文件应限于 export 目录；实际可写入或删除目录外可访问的 .resultset 或导出格式后缀路径。影响受后缀与进程文件权限限制，并非任意文件写删。
- 上游保护：表单未限制 ID，导出权限不等于路径授权；异常处理仍对相同越界路径执行删除。
- 最小修复方向：服务端生成临时 ID，或限制字符并校验规范化后的路径留在 export 目录内。

## D-05 禁用账号仍可用 AK/SK 认证

- 类别／依据：实现缺陷。backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/service/login/LoginServiceImpl.java:127-134 对禁用账号拒绝普通登录；tests/uat/e9-openapi.md E9-D01 将服务账号禁用列为回收动作。
- 代码：backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/service/impl/RdpUserServiceImpl.java:991-1001,1011-1017；backend/clouddm-platform/cgdm-dao/src/main/java/com/clougence/clouddm/platform/dal/model/auth/DmAuthUserDO.java:62；DmAuthUserMapper.xml:355-362；backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/component/openapi/OpenApiSessionManager.java:92-98,110-149；backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/openapi/DbChangeOpenApi.java:150-165。
- 触发／调用链：账号禁用但持有人仍有旧 AK/SK → 开放 API 拦截器按 AK 查用户 → mapper 只按 access_key 查询 → 签名通过并设置 UID/PUID → 命令继续处理。
- 预期／实际／影响：停用后不能再以该账号调用开放 API；实际仍能通过认证，进入其原有租户、权限和状态允许的命令路径。不能声称越过这些业务守卫。
- 上游保护：签名只证明密钥持有，租户和状态守卫不检查 disable；网页登录的禁用检查不在此调用链。
- 最小修复方向：统一 AK 认证入口拒绝调用账号及所属主账号停用状态，核对 MCP 的同根消费点。

## D-06 “涉及表”实际填入库名

- 类别／依据：实现缺陷。ImpactScope.tables 字段、RiskAssessor 的“涉及表”文案和内部数据库平台计划 §2/§3 的影响范围说明均指表对象，不能把代码现状反推成产品要求显示库名。
- 代码：backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/service/govticket/impl/GovTicketV2ServiceImpl.java:1925,3312-3364（关键 3356-3359）；backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/component/governance/ImpactScope.java:31-37,59-72；backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/component/governance/RiskAssessor.java:308-311,379-381。
- 触发／调用链：v2 工单预检将配对库名写到 GroupResult.dbName → assessRiskFromPrechecks 把它放入 tables → RiskAssessor 生成“涉及表 …”摘要 → 工单详情和发布风险摘要读取。
- 预期／实际／影响：同库不同目标表应显示各自对象，或明确未知；实际两者都可显示同一库名，给审批人错误的对象范围。本轮未证明该字段参与授权，不能扩大为权限绕过。
- 上游保护：库名不是 SQL 目标表；后续评分与展示原样传播 tables，不再校验。
- 最小修复方向：填入能证明的变更目标表，解析不可得时标注未知，不以库名占位。

## D-07 旧工单附件 SQL 的最终风险回写缺真实类型

- 类别／依据：实现缺陷。旧工单 PRE_INIT 的既有行为是根据实际 SQL 分析和估算结果写回最终风险；这与 v2 的 D-01 是不同转换位置。
- 代码：backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/service/approval/ApprovalControlServiceImpl.java:1043-1071,1084-1103,1182-1187；backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/component/approval/handler/DmlExplainPreInitHandler.java:120-125,161-232,304-323；backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/component/governance/ImpactScope.java:75-84；backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/component/governance/RiskAssessor.java:85-104。
- 触发／调用链：ATTACHMENT 创建时不生成初始 stmtTypes → PRE_INIT 实际分析附件内容 → writeBackFinalRiskLevel 不消费该分析产物，而从旧 ImpactScope.stmtTypes 重建 → 覆盖 ticketInfo。INLINE 多条同类语句也因 ImpactScope.addStmtType 去重而失去原语句数。
- 预期／实际／影响：附件中的 DDL 类型和语句数应进入最终风险；若仅含 DROP TABLE 的附件未被独立规则阻断，实际可能被回写成 LOW 且 stmtCount=0；多条同类 INLINE 语句可能被算成一条。
- 上游保护：规则检查可能拒绝部分 SQL，但不能保证所有允许附件的最终风险准确；EXPLAIN 只处理 DML，异常捕获也不补回结构信号。
- 最小修复方向：最终回写消费本轮真实逐语句类型及规则结果，保留实际语句数；信号不可得时标未知。

## D-08 MySQL 分批执行未绑定工单目标库

- 类别／依据：实现缺陷。.trellis/spec/backend/lockfree-dml.md §2/§3 的既有工单侧 DML_BATCH 执行要求探测和写入指向同一工单目标库。本项不要求实现已延期的发布侧批执行器 O-C7-1。
- 代码：backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/service/dmlbatch/asyntask/DmlBatchAsyncTask.java:337-353,369-392；backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/component/opsdiag/OpsDiagnosticExecutor.java:126-142；backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/component/execute/impl/QueryServiceImpl.java:195-207；backend/clouddm-plugins/clouddm-ds/ds-mysql/src/main/java/com/clougence/clouddm/ds/mysql/dsconf/MyConfig.java:43-45,65-75；backend/clouddm-plugins/clouddm-ds/dsc-common-mysql/src/main/java/com/clougence/clouddm/dsfamily/mysql/execute/MyHooks.java:57-78；backend/clouddm-plugins/clouddm-sql/sql-mysql/src/main/java/com/clougence/sql/mysql/editor/rewrite/MyRewriteSpi.java:344-355,380-404。
- 触发／调用链：MySQL 数据源默认库 A，工单库 B，无前缀 UPDATE/DELETE t，A/B 都有同名兼容表且账号可写 A → 探测与改写用 B → 执行 DiagOpts 只设 catalog(B)，未设 levelsParam/schema → 会话仍用默认 schema A → 无前缀表名在 A 解析。
- 预期／实际／影响：边界读取及批次写入应针对 B.t；实际可读写 A.t，B 未变。A 无表或无权时表现为失败；显式 B.t 或默认库等于 B 会掩盖问题。PG 不据此推断有同样错误。
- 上游保护：显式前缀校验不覆盖无前缀 SQL；catalog(B) 进入 DEFAULT_DATABASE，而 MySQL 配置及 USE 路径采用 DEFAULT_SCHEMA/rdbSchema；同名表写成功不会触发异常处理。
- 最小修复方向：把已冻结目标 B 传给 MySQL 会话真正的 schema/默认库载体，让探测、边界查询与写入共用同一解析上下文；以 A/B 同名表核验。

## D-09 MCP 转发仍使用旧 Open API 签名

- 类别／依据：需求不符合。09-16-gov-open-command-api/prd.md R8/A5 硬切五参数签名，缺 Timestamp/BodyDigest 的旧签名应拒绝；其 design §5 将命令端点注册为 MCP 工具。
- 代码：backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/openapi/McpToolsController.java:160-179；backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/component/openapi/OpenApiHttpClient.java:58-71,89-101；backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/component/openapi/OpenApiSessionManager.java:68-112，关键 85-89。
- 触发／调用链：配置启用 MCP，调用已注册 tools/call → McpToolsController 经 OpenApiHttpClient 向本机开放 API 转发 → 客户端只签 AK/方法/nonce → 服务端在业务控制器之前因缺 Timestamp 和 BodyDigest 拒绝 → MCP 返回错误。
- 预期／实际／影响：工具可按本期签名契约调用目标命令；实际能列出工具却不能完成调用。若路由先失败会先见连接错误，但签名不兼容仍存在。
- 上游保护：MCP 外层认证不补内部转发签名；开放 API 的硬切校验正是拒绝原因，后续租户和业务状态守卫尚未执行。默认关闭仅限制触发条件。
- 最小修复方向：内部客户端对实际发送 body 求摘要、附时间戳并按当前五参数签名；保持服务端拒绝旧协议。

## 未列为正式问题的候选

| 候选 | 本次判断 |
|---|---|
| F-43 原始结果缓存下载 | C6 PRD R1 与 desensitization-rules.md 明确接受 downloadResult 原始二进制直读、导出权限和属主校验。仅凭台账不能当作本期漏实现。 |
| F-140 整单零快照误判 legacy | C4 design 和父任务 O-C4-1 接受“整单零行≈legacy”的近似并登记联调观察；已接受限制本身不是缺陷。单 stmt 部分缺失与独立 precheck 的关系仍待核。 |
| F-298 回滚模板同名／文本解析 | 同表多句的分钟级备份名相同从代码可见，但 C10 把模板定位为人工确认、需补全，且 MySQL 文本逐字节不变是红线。PG 新模板的可执行性边界需再确认；不把六项整体认定为本期违反。 |
| F-329 策略变更后旧缓存 | C6 规格把 DANGLING 拒绝限定在分析期。旧结果缓存是否按新策略重检缺产品／缓存生命周期依据，待确认。 |
| F-216 配置秘密审计 | 上轮核对配置更新 LO 后尚未证实台账所称明文从此路径入审计；待具体键值、转换与输出证据。 |
| F-78、F-443 桥接时序 | 桥接 A1–A9 尚待真实联调；空 flowId 响应及创建／撤销交错的远端行为未确认。 |
| O-C7-1 发布侧 DML_BATCH 执行器 | ADR-013 接受本期阻断并留后续任务；D-08 是已支持的工单侧分批链。 |
| F-24、F-334/336、F-406 等条件项 | 仍缺足够的可达条件、事务交错或影响闭环，不直接吸纳台账标签。 |

## 覆盖与验证界限

本次覆盖工单预检／风险／恢复写入、旧工单 PRE_INIT、发布重提与审批回调、MySQL 分批会话、审计查询／导出、Open API 认证及 MCP 内部转发的必要调用链。未逐条复审发散台账全部项目，未执行 UAT 115 条或 R 级 91 条断言。现有 RecoveryTypeInferTest、RiskAssessorTest、ResubmitOutboundResetTest、ExternalCommandTest、DmlBatchAsyncTaskTest、AuditDetailQueryTest、OpenApiSignerTest 的存在不等于上述边界已验收。

真库选库及 SQL 结果、迁移首启、桥接迟到命令映射、MCP HTTP 转发、导出文件权限／后缀结果和浏览器表现仍需运行验证。本文没有把这些外部结果预写为 PASS，也没有修改业务代码或测试。
