# 系统功能、权限与日志审计第二轮复核

> 复核日期：2026-12-02。方法：按「页面入口 → Controller → Service → Mapper → 审计落点」逐条走读，并与既有 `full-project-code-review-findings.md`（F-01~F-528）去重。
> 编号约定：`S-xx` 为本轮新增确认项；既有项只引用 F 编号，不重复展开。
> 结论边界：全部结论来自静态代码链，未连接远端环境、未执行构建；标注「条件性」的条目依赖部署/配置/账号组合。

---

## 0. 结论摘要

本轮共确认 **新增问题 23 项**（P0 3 项、P1 11 项、P2 8 项、P3 1 项），并复核出 **既有高危问题仍在 15 项**。最需要在上线前处理的是：

1. **审批/工单族跨租户 IDOR（S-01、S-02）**：任意主账号可确认执行、取消、关闭、读取其他主账号的工单；创建工单可绕过数据源归属，把 SQL 落到其他租户的数据源。这是本轮最严重的问题。
2. **子账号可重置主账号密码（S-03）**：`checkOperateOtherUserAuth` 对「子账号 → 自己的主账号」放行，而密码重置服务不校验目标账号类型；持有 `RDP_USER_MANAGE` 的子账号可用自己的登录密码重置主账号密码。
3. **联系方式修改无二次认证（S-04）**：修改手机号/邮箱的接口只要求登录态，不要求密码或验证码；结合 JWT 可被脚本读取（F-03），会话一旦泄露即可改绑联系方式。
4. **治理读面跨租户（S-05、S-06）**：变更台账明细返回全租户 SQL；结构巡检的启动/停止/详情只校验角色标签，不校验租户或库对归属。
5. **日志审计盲区（S-08~S-11、S-19~S-23）**：安全规则/脱敏规则、MFA 设置、审批与发布单状态迁移、台账排除、项目字典、库对、巡检、IM/SCM/SSH/CI-CD 配置、OpenAPI 数据源写操作均无 `dm_mon_op_audit` 记录；审计导出本身也不留痕。
6. **应用日志自身在泄露凭据（S-19）**：CSRF 失败日志输出 JWT 与 CSRF token，Provider 日志输出 AK，多处 `log.info` 输出完整 SQL 明文。
7. **登录/MFA/SSO 审计缺口（S-20）**：不存在的用户名登录失败、MFA 验证失败、SSO 成功/失败/登出均不产生审计。

另：功能回归手册（`tests/uat/full-regression.md`）存在一批未覆盖功能，见 §4；其中数据编辑 DATA 页签当前取数链路会直接报错（既有 F-51），Faker、工作台异步任务、对象属性、驱动管理、自动执行调度面板、工单附件、OpenAPI 命令面、MCP 工具调用均无主手册用例。

---

## 1. 新增确认问题

### S-01 [P0] 审批确认/执行/取消/关闭/详情跨租户 IDOR

- 入口：`backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/approval/ApprovalController.java:119-133`（confirm）、`:155-174`（cancel/close）、`:326-342`（detail/preview）。
- 执行链：
  - `ApprovalController.confirmTicket` 只要求 `RDP_WORKER_ORDER_EXECUTE`，随后 `ApprovalControlServiceImpl.confirmTicket(puid, ticketId, fo)` 用 `checkTicket(ticketId)` 查单；`checkTicket` → `approvalMapper.queryById`，而 `DmApprovalMapper.xml:359-368` 的 WHERE 只有 `id = #{id} AND deleted = false`，**没有 `primary_uid`**。
  - 非发布单分支没有 `puid.equals(ticket.getPrimaryUid())` 检查（只有 `DM_PROD_RELEASE` 分支在 `:1237` 做了该检查）。
  - `checkOperationEnableWithResult`（`:2033-2051`）对任何 `PRIMARY_ACCOUNT` 直接 `return true`，不比较工单所属主账号；随后 `prepareExecJobAsync`/`createExecJob` 直接按 `bindDsId` 全局取数源并派发执行。
  - `/approval/cancel`、`/approval/close` 同样只 `checkTicket(ticketId)`；`queryTicketDetail`、`previewSqlFile` 也不校验 `primaryUid`。
- 影响：租户 B 的主账号（或其拥有 EXECUTE 标签的子账号）可枚举自增 `ticketId`，对租户 A 处于 `WAIT_CONFIRM` 的工单执行 SQL（任意 DDL/DML），或取消/关闭/读取他人审批单与 SQL 文本。属于租户隔离完全失效。
- 建议：`checkTicket` 改为接收 `puid` 并在 SQL 增加 `primary_uid = #{puid}`；所有执行控制入口（confirm/stop/retry/end/skip/continue/cancel/close/detail/preview）统一走带租户条件的查询；`checkOperationEnableWithResult` 在选择主账号快速通过前先校验 `ticket.primaryUid == 当前 puid`。
- 待补验证：`RuleCheckPreInitHandler`/`BehaviorPreInitHandler`/`DmlExplainPreInitHandler` 是否还有隐藏的归属校验（本轮未发现）。

### S-02 [P0] 创建 SQL 工单不校验数据源归属，可把 SQL 落到其他租户数据源

- 入口：`ApprovalController.java:108-117` → `ApprovalControlServiceImpl.createSqlTicketInTransaction`（`:1044-1055`）。
- 执行链：
  - `checkLevels(fo)` 只校验层级数量；`dmDsConfigService.parseLevels(fo.getDbLevels())` 的 `DmDsConfigServiceImpl.java:290-320` 用 `dsMapper.selectById(dsId)` 全局读取数据源，不校验 `puid`/`dsDO.getUid()`。
  - `createSqlTicketInTransaction` 用 `querySqlTicketInfoParam(puid, dsDO.getDsEnvId())`；`DmEnvParamServiceImpl.java:290-293` 在配置为空时返回 `innerTicket()`（`openTicket=true`）而非拒绝。
  - 攻击者可传「自己的 envId + 受害租户的 dsId」：`envMapper.queryByEnvID(puid, ownEnvId)` 返回自己的环境，`ticket.setEnvName(envDO.getEnvName())` 正常；`ticket.setBindDsId(dsDO.getId())` 写入受害数据源。后续 `createExecJob` 按 `bindDsId` 全局执行。
- 影响：任一可提交工单的账号（含子账号）可在本租户内走完审批，最终在租户 B 的数据源上执行任意 SQL/DDL。
- 建议：`parseLevels` 后强制 `objectCacheDao.ownDataSource(puid, dsId)` + `checkDsAuth`；环境参数查不到时拒绝，不返回 `innerTicket()` 默认放行；`bindDsId` 落库及执行前各校验一次归属。
- 回归：新增「跨租户 dsId + 本租户 envId 创建工单必须拒绝」负例。

### S-03 [P0] 子账号持有 `RDP_USER_MANAGE` 时可重置主账号密码

- 入口：`backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpUserController.java:315-339`（resetSubAccountPwd）、`RdpUserManagerController.java:87-127`（manager resetPasswd）。
- 执行链：
  - `RdpUserController.resetSubAccountPwd` → `checkOperateUserAuth` → `DmAuthServiceForBizImpl.checkOperateOtherUserAuth`（`:226-264`）。
  - 当目标账号是 `PRIMARY_ACCOUNT` 且登录人是 `SUB_ACCOUNT` 时，只有 `loginUser.getParentId() != targetUser.getId()` 才拒绝；若目标正是自己的父主账号，则**放行**。
  - `RdpUserServiceImpl.resetSubAccountPwd`（`:575-593`）随后按 `fo.getSubAccountUid()` 直接 `updatePasswdById`，不校验目标是否为子账号；只校验操作人自己的登录密码。
  - `RdpUserManagerController.resetPasswd` 同样复用该校验；主账号分支允许按手机号定位任意主账号，但「主账号 → 主账号」会被拒绝，因此主要可利用面是子账号 → 自己的主账号。
- 影响：任何被授予 `RDP_USER_MANAGE` 的子账号，可用自己的密码把主账号密码改掉，进而接管整个租户。
- 建议：`checkOperateOtherUserAuth` 明确区分「读/写」语义，写操作禁止子账号操作任何 `PRIMARY_ACCOUNT`；`resetSubAccountPwd` 增加目标 `AccountType.SUB_ACCOUNT` 断言；`resetPasswd` 的目标解析与目标更新使用同一对象，并校验目标不是当前租户主账号（除非调用者就是该主账号）。

### S-04 [P1] 修改手机号/邮箱/用户名无二次认证

- 入口：`RdpUserController.java:341-363`（updateUserPhone）、`:365-391`（updateUserEmail）、`:393-407`（updateUserName），均为 `@RequestAuth(strategy = Ignore)`。
- 执行链：请求体只有新手机号/邮箱（`UpdateUserPhoneFO` 仅 `phone` + `confirmMfaInvalid`），服务 `RdpUserServiceImpl.updateUserPhone:284-320` / `updateUserEmail:324-357` 直接更新 `console_user`，不校验密码、短信/邮箱验证码或 MFA。前端 `frontend/src/views/system/UserCenter.vue:564-620` 的内联编辑直接调用这三个接口。
- 影响：持有有效会话（含被 XSS 读取的 JWT，见 F-03）即可改绑联系方式；在存在「按手机号重置/找回」能力的部署中可进一步接管账号。
- 建议：写接口至少要求当前密码或一次性验证码；`updateUserName` 若参与 LDAP 绑定寻址，必须禁止直接修改或要求重新认证；`Ignore` 仅保留查询类接口。
- 关联：F-72（再次验密契约缺陷）只覆盖 `WithPwd` 路径，本项是「无再次验密」的另一条路径。

### S-05 [P1] 变更台账读接口全局可见，返回全量 SQL

- 入口：`backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/GovLedgerController.java:55-106`。
- 执行链：`/govledger/list`、`/govledger/detail`、`/govledger/exclusions` 均为 `RefAnyOnes`（任意登录账号）；`GovLedgerServiceImpl.list`（`:124-133`）不使用 `puid` 过滤 `dm_ticket_db_stmt`；`detail`（`:584-604`）按 `ticketId` 直接返回 `sqlContent`、`precheckResult`、`execDetail`。写操作 `exclude/restore/correctOwnership` 反而做了 `puid.equals(ticket.getPrimaryUid())` 校验。
- 影响：任一租户的普通子账号可枚举 `ticketId` 读取其他租户的完整变更 SQL、预检结果与执行详情；在单租户内也会突破数据源级权限。
- 口径：`docs/governance/openapi-orchestration.md:397` 记录「控制台台账无租户过滤」为既有 D6 决策；但该决策与当前多主账号部署形态冲突，建议在推广前重新裁决。若确认保留全局可见，至少限制为 `RefPrimaryOrMaintainer` 或新增台账只读角色。
- 建议：`list/detail/exclusions` 增加 `puid` 条件；OpenAPI 侧已有 `primaryUid == caller puid` 隔离，控制台应对齐。

### S-06 [P1] 结构巡检接口只校验角色标签，不校验租户/库对归属

- 入口：`backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/GovSchemaPatrolController.java:70-113`。
- 执行链：`/govPatrol/runs`、`runDetail`、`alignSql`、`runNow`、`stop` 均为 `@RequestAuth(GOV_DB_PAIR_MANAGE)`（`RefRoleSet`，主账号直接放行）；`SchemaPatrolServiceImpl.listRuns`（`:261-272`）、`runDetail`（`:272+`）、`startRun`（`:182-206`）、`stopRun`（`:238+`）均不接收 `puid`；`listEnabledPairs()`（`:662-666`）全局查询所有 `ENABLED` 库对。
- 影响：任一持有 `GOV_DB_PAIR_MANAGE` 的子账号（或任意主账号）可列出/启动/停止全平台巡检，读取其他租户库对的表结构与差异；`runNow(pairId)` 可对任意库对触发采集。
- 建议：库对若为全局配置，巡检至少限制为全局 maintainer；若库对将按租户隔离，`startRun/listRuns/runDetail/stopRun` 全部增加 `puid` 归属过滤。

### S-07 [P1] 自动执行任务的跳过/继续/终止只要求 READ 权限

- 入口：`ApprovalController.java:206-268`。
- 执行链：`/skipAutoExecTask`、`/continueAutoExecTask`、`/endAutoExecJob` 均标注 `@RequestAuth(level = HIGH, value = RDP_WORKER_ORDER_READ)`；三个方法都会改变执行任务状态（跳过失败步骤、取消跳过、终止作业）。同文件的 `/stopAutoExecJob`、`/retryAutoExecJob` 却要求 `RDP_WORKER_ORDER_EXECUTE`。
- 影响：只有「工单只读」权限的审计/观察账号可以跳过失败步骤或终止正在执行的作业，破坏执行状态与审批语义。
- 建议：三个写接口统一改为 `RDP_WORKER_ORDER_EXECUTE`；补充「只读账号调用应 406」的回归用例。

### S-08 [P1] OpenAPI 数据源写操作与审批命令不进入统一操作审计

- 入口：`backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/openapi/DataSourceApi.java:292-341`（deleteds / updatedatasourcedesc / updateaccountandpassword / querydsconfig / upsertdsconfig）；`DbChangeOpenApi.java:229-305`（approve/reject/cancel/return/execute）。
- 执行链：`RdpDsOpenApiServiceImpl` 无任何 `RdpOpAuditService` 调用；OpenAPI 控制器只用 `log.info` 写应用日志，审批命令仅写 `dm_db_change_event`/审批事件，不写 `dm_mon_op_audit`。控制台同名操作（`DmDsController.delete/updateDs/addDs`）是有审计的。
- 影响：通过 AK/SK 删除数据源、轮换数据库账号密码、改配置、审批/执行工单，在统一操作审计页面不可见；审计只依赖易被清理的应用日志，无法满足“同一操作无论入口都留痕”的合规要求。
- 建议：在 `RdpDsOpenApiServiceImpl` 与 `GovOpenApiServiceImpl` 的命令入口补 `AuditType`（复用 `DELETE_DATA_SOURCE`、`UPDATE_DS_ACCOUNT_PASSWD`、`UPDATE_DATA_SOURCE_CONFIG` 等），并增加 `via=OPENAPI` 字段；补充“控制台操作与 OpenAPI 操作在审计中都可检索”的用例。

### S-09 [P1] 安全规则/脱敏规则变更完全无操作审计

- 入口：`backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/security/DmSecRulesController.java:137-401`、`DmSecRangeController.java:111-165`。
- 执行链：`CheckRulesServiceImpl` 及安全规则 Controller 均无 `RdpOpAuditService` 调用；`AuditType` 中也没有 `SEC_RULES_*` 类型。创建/修改/删除规范、规则集、脱敏规则、环境绑定与拦截级别均不留痕。
- 影响：脱敏规则是数据出口的核心控制；规则被改为“放行/不脱敏”后无法追溯是谁在何时修改。属于审计体系的结构性缺口。
- 建议：新增 `SEC_RULES_CREATE/UPDATE/DELETE`、`SEC_RULES_BINDING_UPDATE` 等审计类型，写入规范 ID、环境 ID、变更前后摘要（不含敏感值）；回归新增“修改脱敏规则后审计可查”。

### S-10 [P1] 治理配置与集成配置变更无操作审计

- 覆盖范围（均确认无 `logAndAddOperationAudit`）：
  - 台账排除/恢复/归属修正：`GovLedgerController` + `GovLedgerServiceImpl`；
  - 项目/项目组字典：`ProjectOwnershipController.java:19-34` + `ProjectOwnershipService.java:35-75`；
  - 库对 CRUD：`DbPairServiceImpl`；
  - 结构巡检启动/停止：`SchemaPatrolServiceImpl`；
  - IM/SCM/SSH/变更流配置：`DmImController`/`DmImServiceImpl`、`DmScmController`/`DmScmServiceImpl`、`SshConfigController`/`SshConfigServiceImpl`、`DmChangeFlowServiceImpl`；
  - CI/CD 发布流配置：`DmChangeFlowController`；
  - MFA 设置管理：`DmUserMfaController.java:51-89`（开启/确认/重置/关闭均无审计）；
  - 集群/Worker 上下线：`ClusterController.java:61-81`、`WorkerController.java:76-127`；
  - 环境参数：`DmEnvParamController.java:86-96`；
  - 数据源证书上传：`DmDsController.java:176-182`；
  - DML 分批暂停/停止：`DmlBatchController.java:60-81`（注释明确不写 op-audit）。
- 影响：这些配置直接决定“哪些工单进入台账、哪些库对允许发布、告警发到哪里、CI/CD 能否触发”。当前只能靠应用日志，统一审计页无法回答“谁改了治理规则”。
- 建议：至少为台账排除/恢复、项目字典、库对启停、IM/SCM 凭据变更补 HIGH 级审计；审计对象只记录 ID/名称/变更摘要，不记录 webhook/token 明文。

### S-11 [P1] 审计导出与审计清理自身不留痕

- 入口：`backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpOpAuditController.java:112-120`；保留期清理 `AuditServiceImpl.java:236-266`。
- 执行链：`exportAuditLog` 只设置 `puid/requesterUid` 并写文件，不调用 `logAndAddOperationAudit`；定时 `deleteOpAuditBefore/deleteSqlAuditBefore` 直接批量删除，不写“删除区间/条数/执行者”的审计行。
- 影响：批量导出审计日志（潜在的数据外带）与审计记录被清理这两类高敏感动作都不可追溯；清理任务异常也只能靠应用日志发现。
- 建议：导出前写 `AUDIT_EXPORT`（记录筛选条件、条数、exportId）；清理前后写 `AUDIT_RETENTION_DELETE`（记录 uid、截止时间、删除条数），并保留不可删除的清理摘要。

### S-12 [P2] 发布单公开临时链接读取时不校验过期时间

- 入口：`backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/component/bridge/ReleasePublicLinkService.java:188-200`。
- 执行链：`releaseId == 0` 的临时 token 分支调用 `publicTokenMapper.queryByHash(hash)`，`DmReleasePublicTokenMapper.xml:39-50` 只按 `token_hash` 查询，没有 `expire_at > NOW()`；服务层也未判断 `expire_at`。过期仅靠每日 `deleteExpired` 清理。
- 影响：过期链接在清理任务执行前（最长约 24 小时，任务失败则更久）仍可读取发布单详情。
- 建议：查询增加 `expire_at > NOW()`，服务层再显式判断一次；清理任务不作为唯一防线。

### S-13 [P2] 新增数据源的审计租户归属写成 ROOT

- 入口：`DmDsController.java:184-196`。
- 执行链：`addDs` 成功后调用 `logAndAddOperationAudit(AuthDal.ROOT_USER_UID, uid, ...)`，第一个参数（puid）固定为 ROOT；同文件 `delete`/`updateDs`/`updateDsDesc` 均使用请求 `puid`。
- 影响：租户自己的操作审计查询（按 `puid` 过滤）看不到“新增数据源”记录，记录被归到 Root 租户；多租户下审计归属错误。
- 建议：改为 `request.getAttribute(RdpUserService.PUID)`；补一条“新增数据源后本租户审计可查”的用例。

### S-14 [P2] 数据源配置读取未使用既有审计类型

- 入口：`DmDsController.java:142-174`（fetchDsConfig）；`AuditType.QUERY_DATA_SOURCE_CONFIG` 已在 `RdpOpAuditServiceImpl` 白名单中，但全仓库无写入点。
- 影响：读取完整数据源配置（含连接串、账号等非 secret 字段）不可追溯；该审计类型形同虚设。
- 建议：`fetchDsConfig` 在 `dsId > 0` 分支写 `QUERY_DATA_SOURCE_CONFIG`，对象记录 dsId/instanceId，不记录配置值。

### S-15 [P2] OpenAPI 同步查询在鉴权前创建物理数据库会话

- 入口：`backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/openapi/QueryApi.java:91-97`；`QueryServiceImpl.createSession:144-193`。
- 执行链：`syncQuery` 先 `queryEditorService.createSession(uid, levels, ...)`，`createSession` 直接 `fetchDsConfigFromExists` 并调用 worker 建连，没有 `ownDataSource(puid, dsId)`；之后 `offerQueryRequest` 才在 `checkQueryRelationAuth/checkDsAuth` 校验租户。
- 影响：持有 AK/SK 的调用方可传入其他租户 dsId，触发跨租户连接尝试、session 行写入及数据源状态扰动（查询本身会被后续鉴权拦截）。
- 建议：与 `QueryEditorController.createSession` 对齐，建会话前校验 `ownDataSource`；或把归属校验下沉到 `QueryServiceImpl.createSession`。

### S-16 [P2] 慢 SQL 之外，诊断类读接口仍只校验租户不校验数据源授权

- 入口：`SessionManageController.java:69-83`、`SessionManageServiceImpl.java:146-196`；`LockAnalysisController`、`SpaceController`。
- 现状：`listInstances/list` 为 `Ignore`，`list` 只 `requireOwnedSupportedDs(puid, dsId)`，不校验当前用户对该数据源是否有任何 `DM_DAUTH_*`；同租户内无数据源授权的子账号可看会话、进程 SQL、锁与空间。
- 口径：既有 F-255 已记录“会话、锁、空间接口只校验租户归属，子账号可诊断并终止未授权数据源”，本项为同一根因的读接口补充，不再单列新编号。

### S-17 [P2] CI/CD 触发 token 走 URL 且非恒定时间比较

- 入口：`DmChangeFlowWebhookController.java:194-231`。
- 现状：`/cicd/webhook/trigger` 为 `GET`，`token` 放在 query；`StringUtils.equals(token, flow.getTriggerToken())` 非恒定时间；错误信息区分 `flow not found` / `token invalid` / `trigger disabled`，可枚举 flow。
- 影响：token 进入访问日志/代理日志；时间侧信道在远程场景利用难度高，但不符合凭据比较基线。
- 建议：改为 POST + Header 携带 token，使用常量时间比较；对外错误统一为 `invalid request`。

### S-18 [P3] 验证码发送接口为“假成功”桩实现

- 入口：`backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/controller/RdpVerifyController.java:43-59`。
- 现状：`/verify/sendCode`、`/sendCodeInLoginState`、`/sendCodeByAccount` 均直接返回 `buildSuccess()`，不发送任何验证码；当前前端未调用。
- 影响：若后续接入找回密码/改绑流程，会出现“提示已发送、实际收不到”的假成功；也可能被误认为已有短信/邮件验证能力。
- 建议：未实现前返回明确“not supported”；或在接口层删除，避免误用。

### S-19 [P1] 应用日志输出 JWT/CSRF token、AK 与 SQL 明文

- 入口：
  - `JwtManager.java:217-222`：CSRF 校验失败时把 `jwt.getToken()` 与请求头中的 CSRF token 拼进 `log.error`。当前 CSRF 默认关闭，一旦开启即会把完整 bearer 凭证写入日志。
  - `AbstractBasicProvider.java:52`：worker 归属校验失败时输出 `identity.getAccessKey()`；`ConsoleStatusRServiceProvider.java:103` 同类。
  - `ActionServiceImpl.java:418`：`log.info("execute sql is: " + requestDTO.getQueryBody())`；`AutoExecServiceImpl.java:857` 在发布失败日志中输出 `stmt.getSqlContent()`；`AuditServiceImpl.java:133` 把含 SQL 的 `LogInfo.toString()` 以 INFO 输出。
- 影响：应用日志通常被集中采集、跨系统转发，访问控制弱于审计库；日志读取者可直接复用会话/AK，或从 SQL 明文中获取手机号、身份证、密钥字面量。
- 建议：删除 token/AK/SQL 原文输出，统一记录长度、前后 4 位或 fingerprint；SQL 原文只落 `dm_exec_sql_audit`；对 logback 增加 token/AK 关键字过滤器并做一次历史日志清理。
- 关联：F-05 已记录 CSRF 失败日志拼接 token；本项补充 AK 与 SQL 明文两类出口。

### S-20 [P1] 登录/MFA/SSO 安全事件审计缺口

- 入口：`LoginServiceImpl.java:102-130`、`DmHomeController.java:156-179`、`CallbackController.java:268-271,313-329,396`。
- 执行链：
  - 本地登录账号不存在时 `loginFailedNotLimit(null, e)` 返回的 `LoginMO` 没有 `puid/uid`；`commonLoginResult` 仅在 `puid` 与 `uid` 都非空时写 `LOGIN_FAIL`（`:173-176`），因此**不存在的用户名爆破不留审计**。
  - `loginMfaValid` 失败返回的 `LoginMO` 通常只有错误信息，没有 uid/puid，同样不写 `LOGIN_FAIL`；既有 F-395 只覆盖了 MFA 第二阶段失败，本项确认整条失败路径都无审计。
  - SSO/OIDC 成功登录只签发 JWT，没有 `LOGIN_SUCCESS`；回调异常重定向路径、SSO 登出也没有审计。
- 影响：无法检测用户名枚举、MFA 爆破、SSO 回调异常；与“登录、登出、MFA 必须留痕”的基线冲突。
- 建议：允许 `LOGIN_FAIL` 在 uid 为空时以 `puid=null` 落库，记录尝试账号（可脱敏）、IP、UA、失败原因；MFA 失败、SSO 成功/失败/登出全部补审计。

### S-21 [P1] 审批与发布单生命周期未进入统一操作审计

- 入口：`ApprovalController.java:108-268`；`ApprovalControlServiceImpl.java`（全类仅 `ROLLBACK_MATERIAL` 审计）；`GovReleaseController.java:91-241`；`ProdReleaseServiceImpl.java:2815-2827`。
- 执行链：
  - 工单 create/confirm/approval/cancel/close/reissue/retry/skip/continue/stop/end 均无 `logAndAddOperationAudit`；skip/stop/end 等直接改变执行状态。
  - 发布单 create/execute/forceRecover/adminRepair/retryStmt/returnStmt/reviseStmt/return/resubmit/cancel 只写 `dm_db_change_event`，该表有 `operatorUid` 但没有来源 IP/requestId，也不进入操作审计查询与导出。
  - 只有 schema gate override / route override 的授权、撤销、消费做了 HIGH 级审计。
- 影响：审批链最关键的状态迁移只能靠业务时间线推断，无法在统一审计页证明“谁、从哪个 IP、在何时”执行了强制恢复、管理员修复、跳过步骤等高风险动作。
- 建议：为所有状态迁移写操作审计，`obj` 记录 ticketId/releaseId/stmtId/fromStatus/toStatus/action/reason/result；`forceRecover`、`adminRepair`、`execute` 提升为 HIGH 并告警；`dm_db_change_event` 保留为业务时间线，不替代操作审计。

### S-22 [P2] SQL 审计保留策略与内容契约缺陷

- 入口：`AuditServiceImpl.java:270-301`；`DmExecSqlAuditMapper.xml:166-188`；`DmConvertUtils.java:182-214`；`SqlAuditController.java:65-96`；`ConsoleQueryService.java:333,504,1010`。
- 缺陷：
  1. `deleteSqlAuditBefore` 在用户配置行缺失时只 `warn` 并跳过本轮，代码里的默认 30 天不生效；配置 `0` 被 clamp 成 1 天，语义从“关闭”变成“只保留 1 天”。
  2. 删除 SQL 为 `#{date} > end_time`，`end_time IS NULL` 的异常中断记录永不清理；租户范围依赖 `dm_auth_user` 父子 join，已删除用户的历史 SQL 也不再命中。
  3. `convertToSqlAuditVO` 原样返回 `execSql/originalSql/message`，SQL 审计页直接展示明文；Controller 只有 queryAll/listDs/operateUser，没有导出接口。
  4. OpenAPI `syncQuery` 经 `ConsoleQueryApi` 进入 `ConsoleQueryService`，统一标记 `Requester.CONSOLE`，审计行无法区分 OpenAPI 来源与 AK。
- 影响：新部署/配置丢失时 SQL 审计可能永不清理或过度删除；已删账号与异常记录永久残留；有 `DM_SQL_AUDIT` 读权限即可看到明文敏感字面量；渠道统计与追责失真。
- 建议：缺配置时使用 `RootUserConfig` 默认 30 并明确 `0=关闭`；删除条件改为 `(end_time IS NOT NULL AND date > end_time) OR (end_time IS NULL AND date > create_time)`，范围按 `owner_uid` 直接过滤；列表/详情对字面量做掩码；新增受 `DM_SQL_AUDIT_EXPORT` 控制的异步导出并自审计；OpenAPI 查询传 `Requester.OPENAPI` 与 AK 标识。

### S-23 [P2] 公开链接与 Webhook 访问无留痕

- 入口：`ReleasePublicLinkService.java:188-224`、`TicketSelectionPublicLinkService.java:89-104`、`PublicReleaseController.java:25-37`、`PublicTicketSelectionController.java:21-27`、`DmChangeFlowWebhookController.java:77-90`。
- 现状：公开详情接口 token 无效、发布单不存在、审批不存在时直接抛异常，无日志；成功访问也不记录。Webhook 成功不记录，仅失败 `log.error`。
- 影响：匿名 token 被枚举/滥用、Webhook 被伪造调用都无法发现；公开链接是数据外泄的常见通道。
- 建议：记录 token 指纹（不记原文）、releaseId/ticketId/flowId、IP、UA、结果；成功与失败都记，失败接入风控告警。

---

## 2. 既有高危问题复核（仍在）

以下问题本轮重新走读代码后仍存在，修复时直接引用原编号：

| 编号 | 问题 | 本轮复核要点 |
|---|---|---|
| F-01 | 告警事件列表跨用户/跨租户 | `RdpAlertEventController.java:55-64` 仍把 uid 传 `null`；Mapper 的 uid 条件被跳过 |
| F-02 | 慢 SQL 跨租户 | `SlowSqlController.java:37-52` 仍全部 `Ignore`；`SlowSqlServiceImpl.listInstances:75` 无 puid |
| F-03 | JWT 可被前端脚本读取 | `DmHomeController.fillResponseJwtToken` 仍 `httpOnly=false` |
| F-05 | CSRF 开启即全站失败 | `JwtManager.verifyCsrfToken` 仍从未给 `csrfToken` 赋值 |
| F-10 | 无对象 SQL 绕过数据源权限 | `ConsoleQueryService.checkQueryRelationAuth` 仍只校验有对象关系的语句 |
| F-11 | 改密/重置不失效旧 JWT | `RdpUserServiceImpl.resetPassword:502-532` 仍只更新密码哈希 |
| F-16 | 自动执行日志跨租户 | 仍按 ticketId 查询，未校验工单归属 |
| F-20 | CICD 只读接口返回触发凭证 | 仍返回完整 trigger token/webhook 密码 |
| F-25 | 权限组跨租户加成员 | `PermGroupServiceImpl.addMembers:198-228` 仍只校验用户存在 |
| F-255 | 诊断接口只校验租户 | 见 S-16 |
| F-289 | SSH 配置无租户维度 | 仍全表按 clusterId/主键操作 |
| F-362 | IM 只读列表返回完整 webhook | `DmConvertUtils.convertToDevopsImVO` 仍直接回显 `webhook` |
| F-465 | WebSocket 任意 Origin | `WebSoMetadata` 仍 `setAllowedOrigins("*")` |
| F-502 | 全局库对 PRE_DDL 可被其他主账号发起 | 与 S-06 同一“库对全局、租户不校验”根因 |
| F-513 | Root 数据源全集被每个主账号枚举 | 授权列表仍按全局 Root 集合枚举 |

---

## 3. 日志与审计缺口汇总

按“操作 → 是否进入 `dm_mon_op_audit`”归类：

| 操作域 | 现状 | 缺口 |
|---|---|---|
| 登录/登出/登录失败 | 有（`LOGIN_SUCCESS/FAIL/LOGOUT`） | 不存在的用户名、MFA 验证失败、SSO 成功/失败/登出均不写审计（S-20、F-395）；权限拒绝（401/406/498/499）无安全事件审计 |
| 数据源新增/修改/删除/改密 | 控制台有 | `addDs` 的 puid 写成 Root（S-13）；OpenAPI 同操作无审计（S-08）；配置读取未用 `QUERY_DATA_SOURCE_CONFIG`（S-14） |
| 查询/结果导出/下载 | 有 | 部分下载失败仍记成功（F-405）；导出失败产物可下载边界见 F-403 |
| 工单/发布单治理 | 有 `SUBMIT/PROMOTE/OVERRIDE/DML_BATCH/GHOST` 等 | create/confirm/approval/cancel/close/reissue/retry/skip/stop/end、发布单 create/execute/forceRecover/adminRepair 等状态迁移均无操作审计，只落业务事件表（S-21）；台账排除/恢复/归属修正无审计（S-10） |
| 安全规则/脱敏 | **无** | 规范、规则集、脱敏规则、环境绑定全部无审计（S-09） |
| MFA 设置 | **无** | 开启/确认/重置/关闭全部无审计（S-10） |
| SQL 审计 | 有查询/详情 | 保留策略缺失配置不清理、`0` 变 1 天、`end_time NULL`/已删用户永不清理；明文展示；无导出；OpenAPI 查询标为 CONSOLE（S-22） |
| 公开链接/Webhook | **无** | 成功与失败访问均不记录（S-23） |
| 应用日志 | 非审计，但承载敏感信息 | CSRF 失败日志输出 JWT/CSRF token、Provider 日志输出 AK、多处 INFO 输出完整 SQL（S-19） |
| 权限/角色/权限组 | 部分有 | 权限组跨租户成员（F-25）；角色变更审计取名称空指针（F-237） |
| 项目字典/库对/巡检 | **无** | S-10 |
| IM/SCM/CI-CD 配置 | **无** | S-10；IM webhook 回显（F-362）；SCM SSRF（F-290） |
| OpenAPI 命令面 | **无**（仅应用日志） | S-08 |
| 审计导出/清理 | **无自审计** | S-11 |

补充：`RdpOpAuditServiceImpl` 采用白名单 `isExistsLogSet`，新增审计类型时必须同步枚举、白名单、资源名和三语文案，否则会被静默丢弃；本轮新增建议项在落地时要按该四点注册。

已确认相对完善、无需重复登记的点：

- 操作审计的查询/分页/计数/删除均带 `owner_uid = puid`，详情有 Java 侧 `ownerUid` 校验，租户隔离成立。
- SQL 审计列表通过 `dm_auth_user` 父子 join 做租户过滤；工单/发布执行经 `prepareAudit` 落 `dm_exec_sql_audit`。
- 审计导出做了 `exportId` 正则、路径规范化、临时文件 `finally` 清理，导出列刻意排除 `log_info`。
- release override 授权/撤销/route 消费、会话 kill、数据源增改、子账号/角色等已有审计；用户配置更新排除了 secret 的 old/new 值。

---

## 4. 功能遗漏与半成品

### 4.1 回归手册未覆盖的功能（建议补 TC）

| 功能 | 入口 | 现状 | 建议 |
|---|---|---|---|
| 数据编辑 DATA 页签（浏览/筛选/编辑/保存） | `frontend/src/views/sql/components/LuckySheetDataView.vue`；`DataEditorController` | 主手册无用例；取数链路 `EditorConvertUtils.java:89` 无条件抛 `UnsupportedOperationException`（F-51），`DsDataEditorServiceImpl.java:309/379` 会捕获后返回错误 | 先修 F-51；补 DATA 页签打开、分页、筛选、编辑保存、只读环境、脱敏、并发冲突用例 |
| Faker 生成/压测 | `FakerController`；`TableList.vue:578-883` | 主手册无用例；授权与终态问题见 F-57/F-58/F-132/F-287/F-478 | 补生成、列规则、预览、执行、暂停/恢复/取消、日志轮询、权限与脱敏用例 |
| 工作台异步任务面板（DockTask） | `DockTaskController`；`sql/index.vue:1578-1662` | 主手册只覆盖工单续跑 | 补 list/cancel/pause/resume/retry、WS 进度、刷新恢复、终态 |
| 对象属性（表/列/索引） | `PropertyController`；`TableList.vue:2878-2889` | 无用例；PG 部分对象走 `UnsupportedOperationException`（`DsObjPropertyServiceImpl.java:138/198`） | 补 MySQL/PG 属性读取与不支持类型的友好降级 |
| 驱动管理（检查/下载） | `DmDsController.java:126-136` | TC-DS-02 只验证“未就绪禁用” | 补 check/download 成功/失败/重试、跨集群拒绝（F-482） |
| 查询机器子页/客户端下载/核心配置 | `cluster/workerList.vue` | TC-DS-06 只覆盖列表与上下线 | 补子页、客户端 URL、健康状态、删除最后一个 Worker |
| 初始化 Ready 后写接口/升级模式 | `InitController` | TC-BASE-06 只覆盖新环境主流程 | 补 Ready 后普通用户访问初始化写接口拒绝、升级模式、日志 WS 重连（F-67/F-68） |
| 密码策略/改密/操作密码/MFA 全生命周期 | `RdpUserController`、`DmUserMfaController` | TC-BASE-05 只覆盖资料/偏好/AK-SK/MFA 开关 | 补密码上下界、旧密码错误、改密后旧会话、操作密码、MFA 登录挑战/重置/失效恢复（F-221~F-224/F-393/F-396/F-481） |
| CSRF/SSO state | `JwtManager`、`CallbackController` | 无用例 | 补 CSRF 开关两态、缺 Cookie/header、错误值；SSO state 浏览器绑定（F-05/F-74） |
| 自动执行调度面板 | `ticketDetail.vue:428-508,1132-1234,2381-2453` | TC-TK-03 只覆盖审批/确认执行 | 补立即/定时、任务 SQL、执行日志、skip/continue/stop/retry/end 与权限（S-07） |
| 工单附件上传/预览 | `ResourceController`；`ticket.vue:128,315,353,395` | 无用例 | 补大小上限、非法类型、预览一致性、附件权限与清理 |
| Ghost/DML 分批工单内面板 | `GhostGroupPanel.vue`、`DmlBatchGroupPanel.vue` | 主手册只有设置页，e5 承载执行链 | 主手册加最小冒烟与 e5 交叉引用 |
| CI/CD 入站 webhook/trigger | `DmChangeFlowWebhookController.java:74-90,194-231` | TC-CICD-03 只覆盖配置 | 补合法/非法 token、GitLab/GitHub 事件、重复事件、错误 flow、trigger token 日志泄露（S-17） |
| OpenAPI 命令面 | `DbChangeOpenApi.java:229-305` | 主手册 §14 只覆盖查询/读端点/submit | 补 approve/reject/cancel/return/execute/resubmit/retryChecks、releases/return/resubmit，以及租户隔离与拒绝审计 |
| MCP tools/list 与 tools/call | `McpToolsController.java:111` | TC-OA-10 只验证开关 | 补 initialize/ping/tools/list/tools/call、关闭后拒绝、参数 schema 一致性（F-89/F-90） |
| 消息中心/告警事件 | `RdpAlertEventController`、`AlertConfigController` | 前端无入口，主手册未覆盖 | 确认产品是否保留；保留则补前端入口与列表/未读/告警开关，不做则标注未实现 |
| 版本检查/健康检查 | `VersionPromptController`、`DmHomeController.java:125` | 无用例 | 补有新版本/无新版本、忽略后保持、健康检查三态 |
| 无入口路由 | `/system`、`/system/user/config` | 路由存在但无菜单/参数为空 | 确认保留或清理 |

### 4.2 已确认的半成品/不一致

- 数据编辑 ResultSet 转换直接抛错（F-51），DATA 页签取数不可用。
- PostgreSQL 部分对象属性走 `UnsupportedOperationException`（`DsObjPropertyServiceImpl.java:138/198`），前端需友好降级。
- 表编辑器列上移/下移不生成列位置变更（F-185）。
- `DmChangeController.java:158-204` 的变更审批/重试/关闭后端接口无前端调用；需确认废弃或补 UI。
- 验证码发送接口为桩（S-18）。

---

## 5. 回归手册补充建议

优先在 `tests/uat/full-regression.md` 增加以下负例/越权用例，均为本轮确认的代码路径，不需要真库即可用两个主账号 + 子账号完成：

1. **TC-AC-07 跨租户工单 IDOR（P0）**：租户 B 主账号对租户 A 的 `WAIT_CONFIRM` 工单调用 confirm/cancel/close/detail，全部应 4xx；用子账号（仅有 EXECUTE/READ 标签）重复。
2. **TC-TK-13 创建工单数据源归属（P0）**：用本租户 envId + 他租户 dsId 调 `/approval/create`，应拒绝；用本租户 dsId 正常通过。
3. **TC-AC-08 子账号重置主账号密码（P0）**：给子账号 `RDP_USER_MANAGE`，调用 resetSubAccountPwd 指向主账号 uid，应拒绝；指向同租户其他子账号按产品语义确认。
4. **TC-BASE-09 联系方式改绑二次认证（P1）**：仅登录态调用 updateUserPhone/Email，应要求密码或验证码；改绑后旧会话应失效。
5. **TC-LG-08 台账跨租户读（P1）**：租户 B 任意子账号调 `/govledger/list`、`/govledger/detail` 指向租户 A 的 ticketId，应拒绝或仅返回本租户；若保留 D6 全局可见，用例改为“仅 maintainer 可见”。
6. **TC-PT-06 巡检跨租户/跨库对（P1）**：子账号持 `GOV_DB_PAIR_MANAGE` 调 runNow/stop/runDetail 指向其他租户库对，应拒绝。
7. **TC-TK-14 自动执行只读权限（P1）**：仅 `RDP_WORKER_ORDER_READ` 的账号调用 skip/continue/end，应 406。
8. **TC-LOG-05 审计覆盖矩阵（P1）**：修改安全规则、台账排除、项目字典、库对、IM/SCM、OpenAPI 删数据源/改密后，在操作审计页按操作人/时间可查。
9. **TC-LOG-06 审计导出自审计（P1）**：执行审计导出后，审计页出现 `AUDIT_EXPORT` 记录。
10. **TC-PUB-03 公开链接过期（P2）**：构造已过期临时 token，读取应失败，不依赖清理任务。
11. **TC-DS-08 数据源新增审计归属（P2）**：租户 A 新增数据源后，在租户 A 审计页可查，Root 租户不应“代持”。
12. **TC-OA-11 OpenAPI 写操作审计（P1）**：OpenAPI 删除数据源/改密后，控制台审计页可见。
13. **TC-LOG-07 登录安全事件审计（P1）**：不存在用户名、错误密码、MFA 验证失败、SSO 成功/失败/登出分别执行后，审计页应出现对应记录（不存在用户至少记录尝试账号/IP）。
14. **TC-LOG-08 应用日志脱敏（P1）**：开启 CSRF 后触发失败、制造 worker 归属不匹配、执行带字面量的 SQL，检查日志文件不得出现 JWT、CSRF token、AK 或 SQL 原文。
15. **TC-LOG-09 SQL 审计保留（P2）**：删除保留期配置行后重启清理任务，应按默认 30 天清理；配置 `0` 时按产品语义关闭而非只保留 1 天；构造 `end_time IS NULL` 与已删账号记录，验证可按规则清理。

---

## 6. 建议修复顺序

**上线前必须（P0）**

1. S-01 审批族 `checkTicket` 增加 `puid`；confirm/cancel/close/detail/preview 全链路租户校验。
2. S-02 创建工单强制数据源归属校验；环境参数缺失时拒绝。
3. S-03 禁止子账号写主账号；`resetSubAccountPwd` 校验目标类型。
4. F-02 慢 SQL 全链路按 `puid` + 数据源授权过滤。
5. F-01 告警事件按当前用户/租户过滤。
6. F-25 权限组成员校验 `parentId`。
7. S-04 联系方式/用户名改绑增加二次认证。
8. S-05 台账读接口按租户过滤（或重新裁决 D6 并限制 maintainer）。
9. S-06 巡检按库对归属/全局 maintainer 限制。
10. F-255/S-16 诊断读接口补数据源级授权。

**上线前尽量（P1）**

- S-07 自动执行写接口权限标签纠正。
- S-08 OpenAPI 写操作补审计；S-09/S-10/S-21 治理、安全、MFA、审批/发布单状态迁移补审计；S-11 审计导出/清理自审计。
- S-19 清除应用日志中的 JWT/CSRF token、AK、SQL 明文，并加日志过滤。
- S-20 补登录失败、MFA 失败、SSO 成功/失败/登出审计。
- F-03/F-05/F-11：JWT HttpOnly/SameSite、CSRF 修复、改密/重置后失效旧会话。
- F-10 无对象 SQL 的数据源级授权。
- S-12 公开链接读取校验过期。
- S-22/S-23 SQL 审计保留与内容修复、公开链接/Webhook 访问留痕。

**功能验收前（P1/P2）**

- 修 F-51 数据编辑取数；补 §4.1 的 TC（优先数据编辑、Faker、异步任务、自动执行面板、OpenAPI 命令面、MCP）。
- S-13/S-14 审计归属与配置读取审计。
- S-15 OpenAPI 建会话前授权。
- S-17 trigger token 传输与比较。
- S-18 验证码桩接口收敛。

---

## 7. 与既有文档的关系

- 2026-12-02 已按「单租户部署」前提完成第一批权限修复，范围与代码位置见 §8；本文件其余条目仍为登记状态。
- 修复时应同步更新 `tests/uat/full-regression.md` 的负例与 `docs/governance/full-project-code-review-findings.md` 的状态。
- 既有 F 编号保持不变；本文件只补新增项与覆盖缺口，避免与 500+ 条既有清单重复计数。
- 涉及产品语义的三项需先裁决，不宜直接按“缺陷”修：
  1. 控制台台账全局可见（D6，S-05）；
  2. 项目字典/库对是否全局（S-06/S-10）；
  3. 审批结论是否需要进入 `dm_mon_op_audit`（当前只在审批事件表）。

---

## 8. 单租户部署裁定与第一批修复（2026-12-02，已实施）

### 8.1 范围裁定

本部署**只有一个租户**，所有账号的 `puid` 相同；OIDC 自动开户账号固定为 `Developers` 角色（标签：`RDP_WORKER_ORDER_READ/REQUEST`、`DM_QUERY_CONSOLE/EXPORT`、`DM_OBJECT_MANAGER`、`DM_CICD_FLOW_READ/OPERATE`），不会获得 `RDP_USER_*`、`RDP_ROLE_*`、`RDP_DS_*`、`RDP_PRI_USER_AK_SK_*`、`RDP_WORKER_ORDER_APPROVE/EXECUTE`。

因此：

- **租户边界（`puid`）在单租户下恒真**，只补 `puid` 校验不能解决问题；真正需要修的是 **owner/审批人边界** 与 **数据源授权边界**。
- 跨租户条目（S-01 的跨租户读、S-02 的跨租户建单、S-05/S-06 的跨租户部分）在本部署下**关闭**；`puid` 过滤仍保留在代码中，未来多租户部署时自动生效。
- 管理员类提权（S-03、`updateUserRole` 自升 `Manager`、角色标签放大）在 OIDC 仅 `Developers` 的前提下**不可达**；若将来给任何人分配 `DBA`，这些条目立即复活，修复前不要分配。

### 8.2 本批已修复

| 编号 | 问题 | 修复位置 | 行为 |
|---|---|---|---|
| D-01 | 任意 `Developers` 用户可按 id 取消/关闭他人非发布类工单（含跨租户） | `ApprovalFlowServiceImpl.cancelTicket/closeTicket` 新增 `checkTicketOperator`；`ApprovalFlowService.cancelTicket` 增加 `uid` 参数；`ApprovalController` 传入当前用户 | 仅 owner、主账户、maintainer、工单审批人可取消/关闭；其余返回「没有审批权限」。发布类票据仍由原有 `DM_PROD_RELEASE` 守卫拒绝 |
| D-02 | 有任意数据源授权的子账号可 `skip/continue/end` 他人的执行任务 | `ApprovalControlServiceImpl.checkOperationEnableWithResult` | `queryApproPerson` 结果必须包含 `DM_DAUTH_TICKET` 标签才视为可操作；只读查询授权不再具备执行控制权 |
| D-05 | 对无数据源权限的 DS 提单/预检 | `ApprovalControlServiceImpl.createSqlTicketInTransaction`、`GovSubmissionService.acceptSubmit` 新增 `checkDsAccess` | 提单前校验调用者对目标 DS 至少有一条有效授权（主账户/全局授权按既有规则放行）。V2 的租户归属校验保持不变 |
| D-07 | 慢 SQL 接口无数据源授权校验 | `SlowSqlController` | `listInstances` 按调用者授权过滤；`listTopSqls/sqlAdvice` 校验 `dsId`，未授权返回「需要具备 DM_DAUTH_QUERY 权限」 |

涉及文件：

- `backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/component/approval/ApprovalFlowService.java`
- `backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/component/approval/impl/ApprovalFlowServiceImpl.java`
- `backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/approval/ApprovalController.java`
- `backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/service/approval/ApprovalControlServiceImpl.java`
- `backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/service/govticket/GovSubmissionService.java`
- `backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/controller/slowsql/SlowSqlController.java`

### 8.3 未改动的条目及原因

- **`innerTicket()` 回落**：原计划「配置缺失应拒绝」，复核确认该回落是产品设计——环境从未配置工单参数时默认走内部审批（`openTicket=true`）；只有显式配置为关闭（`openTicket=false`）才拒绝建单。改成拒绝会使新建环境无法提工单，因此不改。单租户下它也不构成跨租户绕过。
- **跨租户读接口**（`queryTicketDetail`、`queryTicketBaseInfo`、`previewSqlFile`、`queryExecJobInfo`、`queryExecLog`）：单租户下等价于「同租户全员可读」，与既定「工单/发布单只读开放」一致，本批不改；多租户部署前需补 `puid`。
- **管理员类提权**（S-03 子账号接管主账户、`updateUserRole` 自升、角色标签放大、OpenAPI 任意 AK/SK）：仅在拥有 `RDP_USER_MANAGE`/`RDP_ROLE_MANAGE`、`RDP_PRI_USER_AK_SK_*` 的角色下可达，OIDC `Developers` 不具备。建议在分配 `DBA` 角色或开放 AK/SK 读取前先修 §2 对应条目。

### 8.4 验证

已运行（仅相关单测，未执行构建）：

```
./gradlew :cgdm-console:test \
  --tests com.clougence.clouddm.console.web.service.govticket.GovSubmissionServiceTest \
  --tests com.clougence.clouddm.console.web.component.bridge.DingBridgeCancelNotifyTest \
  --tests com.clougence.clouddm.console.web.component.approval.impl.ApprovalFlowServiceImplTest \
  --tests com.clougence.clouddm.console.web.service.govticket.impl.GovTicketV2SubmitModeTest \
  --tests com.clougence.clouddm.console.web.service.approval.ApprovalControlSkipContinueTest
```

新增用例：`GovSubmissionServiceTest.datasourceWithoutAnyAuthorizationIsRejectedBeforePersistence`（无 DS 授权时拒绝建单，不落库、不建任务）。

### 8.5 仍未覆盖（建议后续）

- `ApprovalFlowServiceImpl.closeTicket` 的 CI/CD 调用方若以非 owner 管理员身份操作他人变更流程，将被新校验拒绝；当前产品路径由变更 owner 操作，暂不影响。若需管理员代操作，应在 CI/CD 入口先校验 `change.ownerUid` 后再以 owner 上下文关闭。
- 慢 SQL 两个查询接口的控制器级校验尚未补自动化用例（服务层单测保持不变）。
---

## 9. 第二批功能/设计复核处置（2026-12-02）

本节记录第二轮「除安全漏洞外的功能与使用缺陷」清单的处置结论。编号沿用当时的 1～9；P3 为同批小问题。

### 9.1 已修复

| 编号 | 问题 | 处置 |
|---|---|---|
| 1 | PRE_DDL 自动推进被前 20 条无关工单饿死 | `DmApprovalMapper` 新增 `listPreDdlWaitApprovalTicketIdList()`：把 `appro_biz='DM_CHANGE'`、`ticket_status='WAIT_APPROVAL'`、`JSON_EXTRACT(ticket_info,'$.ticketType')='PRE_DDL'`、`deleted=false`、`gmt_modified <= NOW()-5s` 全部下推到 SQL，仍保留 `ORDER BY gmt_modified ASC LIMIT 20`。`GovAutoAdvanceServiceImpl.advancePreTickets()` 改用该查询。原 `listUnFinishTicketIdList()` 保持不变，`ApprovalTaskScheduler` 的审批清扫仍使用宽口径。JSON 列用 `CASE WHEN JSON_VALID(...)` 包裹，避免历史空值/非法 JSON 报错 |
| 5 | 无权限账号能看到审批/执行按钮 | `ApprovalControlServiceImpl` 的 `canApproval` / `canExecute` 不再只判断「在审批人列表」：主账号或 maintainer 直接放行；子账号还要求角色具备 `RDP_WORKER_ORDER_APPROVE`（审批）/ `RDP_WORKER_ORDER_EXECUTE`（执行）。与 `/approval/approval`、`/approval/confirm` 控制器校验保持一致，不再出现「看得到按钮、点了 403」 |
| 7 | 发布单号随机 4 位，撞号即失败 | `ProdReleaseServiceImpl.createRelease` 改为最多 5 次重试：每次生成新号，先 `queryByReleaseNo` 预查，再捕获插入时的 `DuplicateKeyException`；前 4 次记 `warn`，第 5 次失败记 `error`（含最后一次候选号与异常），随后抛 `ErrorMessageException("GOV_RELEASE_NO_CONFLICT")`。常量 `MAX_RELEASE_NO_ATTEMPTS=5`。标题在首次成功插入时才生成，避免失败重试写入错误标题 |
| P3-a | 删除数据源不检查在途工单/发布单 | `DmDsWebServiceImpl.delDataSource` 在清理配置与授权前检查 `countActiveByBindDsId`（未完结工单）与 `countActiveByProdDsId`（未完结发布单语句），命中则拒绝并提示「该数据源仍被未完结的工单或发布单引用」 |
| P3-b | 删除子账号不检查在途工单 | `RdpUserServiceImpl.deleteSubAccount` 用 `countActiveByOwnerUid` 检查该账号名下未完结工单，命中则拒绝 |
| P3-c | 前端状态映射缺 `WAIT_RELEASE` / `REVISION` | `frontend/src/const/index.js` 的 `TICKET_STATUS`、`TICKET_STATUS_COLOR` 补齐两项及颜色 |
| P3-d | 数据源创建提示缺 i18n key | `zh.json` / `en.json` 补 `shu-ju-yuan-zheng-zai-chuang-jian-zhong` |
| P3-e | `ticket.vue` 使用 Vue 2 的 `beforeDestroy` | 改为 `beforeUnmount`，resize 监听在 Vue 3 下能正常移除 |

涉及文件：

- `backend/clouddm-platform/cgdm-dao/src/main/java/com/clougence/clouddm/platform/dal/mapper/approval/DmApprovalMapper.java`
- `backend/clouddm-platform/cgdm-dao/src/main/resources/mybatis/mapper/DmApprovalMapper.xml`
- `backend/clouddm-platform/cgdm-dao/src/main/java/com/clougence/clouddm/platform/dal/mapper/prodrelease/DmProdReleaseStmtMapper.java`
- `backend/clouddm-platform/cgdm-dao/src/main/resources/mybatis/mapper/DmProdReleaseStmtMapper.xml`
- `backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/service/governance/impl/GovAutoAdvanceServiceImpl.java`
- `backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/service/approval/ApprovalControlServiceImpl.java`
- `backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/service/governance/impl/ProdReleaseServiceImpl.java`
- `backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/service/datasource/DmDsWebServiceImpl.java`
- `backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/rdp/service/impl/RdpUserServiceImpl.java`
- `backend/clouddm-platform/cgdm-console/src/main/java/com/clougence/clouddm/console/web/global/i18n/I18nDmMsgKeys.java` 及 `msg*.properties`
- `frontend/src/const/index.js`
- `frontend/src/locales/zh.json`、`frontend/src/locales/en.json`
- `frontend/src/views/ticket/ticket.vue`

### 9.2 复核后不修改

- **2 内部审批发布单「执行」只确认、不启动执行**：当前内部发布设计就是「提交 → 审批 → 人工确认 → 执行」，确认与执行分离是刻意行为，接受现状。外部渠道 `executeApprovalCommand` 链路不受影响。
- **3 经典工单退回修改后永久停在 REVISION**：经典（非 v2）工单不再使用，不投入修复。
- **4 多库发布单只按第一个生产库计算审批人**：实际只由管理员创建与审批，不存在「B 库 DBA 看不到」的实际场景，接受现状。
- **6 台账/发布单列表不分页、OpenAPI 分页字段未生效**：控制台变更台账定位为临时列表，符合条件的数据量有限，接受不分页；发布单列表与 OpenAPI 字段保持现状。
- **8 External 重提 / 发布单修订保留原审批**：允许「退回修改后再提交无需重新审批」是既定产品设计，接受。

### 9.3 定时执行场景说明（原第 9 项）

第 9 项说的是 **工单确认弹窗里的「定时执行」（`SPECIFY_TIME`）**，与 PRE_DDL 自动推进无关：

- `AutoExecServiceImpl.createGroupJob` 对 `SPECIFY_TIME` 创建 `dm_exec_auto_job`（`INIT`），`schedule_time` 为用户选择的时间；v2 的 `PROD_DML` 分组任务与旧版自动执行任务都走这条路径（分段组会拒绝定时执行）。
- `AutoExecScheduleService.init()` 每 5 秒扫描一次 `schedule_time <= NOW()-5s` 的 `INIT` 任务并派发，因此调度本身有约 5 秒的粒度误差。
- 扫描 SQL 没有「过期多久就不再执行」的上限：服务在 2:00 停机、10:00 恢复，2:00 的定时任务会在 10:00 立即补跑，而不是失败或转人工确认。这是当前唯一需要在推广前决定是否加阈值的行为。
- 对照：PRE_DDL 自动推进是 `GovPipelineScheduler` 每秒扫描 PRE_DDL + WAIT_APPROVAL，由 SYSTEM 自动审批/确认/派发，与用户选择的执行时间无关。
- 外部接口与 SYSTEM 路径不经过定时调度：`GovOpenApiServiceImpl.buildAutoExecConfigForTicket`（外部 `execute` 命令）和 `GovAutoAdvanceServiceImpl.buildAutoExecConfig`（PRE_DDL 自动确认）都硬编码 `AutoExecType.IMMEDIATE`、`execTime=null`。定时执行只可能来自 Console 工单详情「执行」弹窗中管理员手动选择的 `SPECIFY_TIME`；不选该选项时，`#9` 的错过窗口补跑风险不会发生。

**处置（2026-12-02）：全局下线定时执行。** 确认 PROD_DML 等治理执行只由外部接口或管理员即时触发，定时执行已无业务需求，因此：

- 前端确认弹窗只保留「立即执行 / 手动完成」，移除 `SPECIFY_TIME` 选项、执行时间选择器及相关提示文案与样式；相关 i18n key 一并删除。
- 后端 `confirmTicket` 与 `confirmTicketBySystem` 在 `WAIT_EXEC` 分支同步拒绝 `SPECIFY_TIME`，返回 `GOV_TICKET_SCHEDULE_EXECUTION_DISABLED`（「定时执行已下线，请选择立即执行或手动完成」）；`REFUSE` 携带历史 `SPECIFY_TIME` 配置时不拦截。
- 存量 `dm_exec_auto_job` 中已经创建的 `SPECIFY_TIME` 任务保持原样，调度器继续按原逻辑补跑；本次不做数据迁移，新任务不再产生定时执行。
- `AutoExecType.SPECIFY_TIME` 与 `AutoExecServiceImpl` 的定时创建能力保留，仅作为存量任务的兼容路径。

### 9.4 本批未处理的 P3

- **OIDC 用户缺少 `dingtalkUserId` 会挡住 External DIRECT PROD_DML 提交**：这是「钉钉审批需要申请人身份」的业务约束，不是代码缺陷。保持 `GOV_RELEASE_DING_IDENTITY_REQUIRED`；若 IdP 无法返回该字段，需要在开户/绑定流程补映射，而不是放宽校验。
- **`VersionPromptServiceImpl.check()` 恒返回无新版本**：版本更新提示涉及发布渠道与版本元数据，当前内部发布不做在线检查，保留空实现。
- **`/healthcheck` 只探元数据库**：健康检查语义为「Console 主进程可服务」，Worker/Sidecar 状态由数据源与 Worker 管理页展示；未扩大口径，避免探活失败触发整体摘流。

### 9.5 验证

已运行（仅相关单测，未执行构建）：

```
./gradlew :cgdm-console:test \
  --tests com.clougence.clouddm.console.web.component.approval.ApprovalTicketListQueryTest \
  --tests com.clougence.clouddm.console.web.component.approval.ApprovalSyncIdempotencyTest \
  --tests com.clougence.clouddm.console.web.service.govticket.impl.GovTicketV2SubmitModeTest \
  --tests com.clougence.clouddm.console.web.service.governance.impl.GovAutoAdvanceServiceTest \
  --tests com.clougence.clouddm.console.web.service.governance.impl.GovAutoAdvanceResolveChangeTypeTest \
  --tests com.clougence.clouddm.console.web.service.governance.impl.ProdReleaseServiceImplTest \
  --tests com.clougence.clouddm.console.web.service.approval.ScheduledExecutionDisabledTest \
  --tests com.clougence.clouddm.console.web.service.approval.ProdDmlConfirmV2DispatchTest \
  --tests com.clougence.clouddm.console.web.component.execute.impl.AutoExecGroupJobExecConfigTest
```

结果：`BUILD SUCCESSFUL`。

前端校验：`npx eslint src/views/ticket/ticketDetail.vue src/const/index.js src/views/ticket/ticket.vue` 通过（仅 Browserslist 提示）。`npm run check-i18n` 只检查暂存文件，本批未暂存，未实际覆盖；已人工核对 `zh.json` / `en.json` 同步，并用 `json.load` 校验两份文件格式。

已知无关失败：`DingBridgeFlowTriggerTest` 的 5 个 createRelease 用例因工作区另一处未提交改动（`ProdReleaseServiceImpl` 新增 `ledgerExclusionMapper` 台账排除）未在测试桩中注入而抛 NPE，与本节改动无关。

## 10. 第二轮安全与一致性修复（2026-12-03）

按用户裁决落地以下修复，未提交、未构建、未重启进程：

### 10.1 P0

- **初始化接口收口**：`InitController` 增加 `@Profile("init")`，正常 console/alone 启动不再扫描并暴露初始化接口。
- **初始化密钥脱敏**：`SysInitDefService` 将 `spring.datasource.password`、`jwt.secret` 等非空密钥回显为 `********`；`SysInitService` 在测试连接、持久化、配置解析时识别哨兵值并回退到既有配置，避免把掩码写回。

### 10.2 P1

- **四眼原则**：`ApprovalFlowServiceImpl` 与 `GovOpenApiServiceImpl.approveTicket` 拒绝工单创建人审批自己的工单（`GOV_APPROVAL_SELF_APPROVAL_FORBIDDEN`）。
- **发布单修订权限**：`ProdReleaseServiceImpl.reviseReleaseStmt` 仅允许发布单创建人修订，跨用户合并后与来源工单创建人无关。
- **公开链接**：`ReleasePublicLinkService` 公开视图剔除执行单元 `result`（SELECT 列/行），仅保留 SQL 与执行状态；临时 token 读取校验 `expire_at`，过期即拒绝。
- **查询会话数据源一致性**：`ConsoleQueryService.specialCheck` 校验会话 `datasourceId` 与当前请求一致，并按数据源校验 `DM_DAUTH_QUERY`，防止复用会话跨数据源执行。
- **Faker/数据/表编辑器权限**：相关接口从 `DM_QUERY_CONSOLE` 收紧为 `DM_DS_MANAGE`。
- **注入修复**：PostgreSQL ctid、gp_segment_id 白名单校验；Greenplum `search_path` schema 引号转义。
- **MCP SSRF**：MCP 内部转发不再信任客户端 `Host` 头，固定使用本地 `server.port`。
- **OpenAPI/MCP 签名硬切（7 参数）**：待签集合在线上 5 参数外加入服务端从真实请求推导的 `HttpMethod`/`Path`，签名不能换方法或路径重放；`SignatureNonce` 在 ±5 分钟窗口内按 `AK+nonce` 去重（`SignatureNonceGuard`，单节点内存，多节点需替换共享存储）；签名比较改为常量时间。MCP 入站签名与 OpenAPI 对齐（Timestamp + BodyDigest + 方法/路径），并为 `/api/mcp/*` 注册请求体缓存过滤器。文档 `docs/reference/openapi-user-guide.cn.md`、`openapi-reference.cn.md`、`project-capabilities-and-integration.cn.md`、`openapi-orchestration.md`、`openapi-dingtalk.md` 同步更新。
- **台账明细页下线**：删除 `dbChange/ledger/detail` 路由与页面，台账行直接跳转对应工单；台账只作为「待合并发布单」队列，已合并记录不再展示，语义写入 `docs/new/数据库管理规范.md`。

### 10.3 自动推进与失败恢复

- **PRE_DDL WAIT_CONFIRM 补偿**：新增 `listPreDdlWaitConfirmTicketIdList`，`GovAutoAdvanceServiceImpl` 在 WAIT_APPROVAL 循环后补偿 WAIT_CONFIRM；仅处理已有 `SYSTEM_APPROVE` 且无 `SYSTEM_CONFIRM` 的内部工单，避免误触外部审批。
- **派发失败留痕**：系统/外部重提派发失败时，语句组置 `FAILED` 并写入 `SYSTEM_DISPATCH_FAILED` 事件，交由人工 `retryGroup` 恢复，不做自动重派以避免重复执行。
- **调度健壮性**：`ApprovalTaskScheduler` 的 WAIT_CONFIRM/RUNNING/EXEC_PAUSE/FAILED 分支增加异常捕获；`ChangeApprovalHandler.runningCheck` 对缺失工单/旧任务空值做保护。

### 10.4 前端

- 发布单详情：重试/退回/管理员恢复按钮限定主账号或维护者；修订按钮仅发布单创建人；补 `REVISION` 组状态展示。
- 发布单列表改为服务端分页（`/govrelease/list` 返回 `DmPageVO`），不再固定取前 100 条。
- 工单审批提交增加防重复提交；`stageContext` 与流程进度解析增加 JSON 异常保护。

### 10.5 本批未处理

- **F-77 钉钉 STARTING 崩溃恢复**：现有表没有 STARTING 租约时间字段，直接清扫可能重复创建远端审批；需先补持久化 attempt/lease 时间并定义「查询远端后补发/回填」的对账规则，本批不动。
- **多节点 nonce 去重**：当前为单节点内存实现，多控制台部署需迁移到 Redis/DB 共享存储。

### 10.6 验证（2026-12-03）

- 后端编译：`:cgdm-dao:compileJava`、`:boot-initialization:compileJava`、`:cgdm-console:compileJava`、`:cgdm-console:compileTestJava` 通过。
- 后端单测：`:cgdm-console:test` 全量 `2321 tests completed`，全部通过。过程中同步修正了两处与当前实现不一致的测试桩：
  - 治理/桥接测试未注入 `ledgerExclusionMapper`（工作区既有改动所需）导致 NPE，已在相关测试中补 mock；
  - `GovReleaseControllerAuthTest` 与 `GovReleaseReturnPermissionTest` 对 `returnRelease` 权限注解的预期互相矛盾，按方法体内业务校验的既有设计统一为 `RefAnyOnes`。
- 前端：改动文件 `npx eslint` 通过；`npm run check-i18n` 通过。`npm run test:unit` 存在与本次无关的 Jest 环境失败（`view-ui-plus/dist/locale/*` ESM 语法无法在 Jest 中加载，导致 i18n 依赖链用例失败）。
- 未执行构建、未重启进程、未提交。
